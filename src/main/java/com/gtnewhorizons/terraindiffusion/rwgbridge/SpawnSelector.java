package com.gtnewhorizons.terraindiffusion.rwgbridge;

import com.gtnewhorizons.terraindiffusion.config.TDConfig;
import com.gtnewhorizons.terraindiffusion.infinitetensor.FloatTensor;
import com.gtnewhorizons.terraindiffusion.pipeline.LocalTerrainProvider;
import com.gtnewhorizons.terraindiffusion.pipeline.LocalTerrainProvider.HeightmapData;
import com.gtnewhorizons.terraindiffusion.pipeline.WorldPipelineModelConfig;
import com.gtnewhorizons.terraindiffusion.world.HeightConverter;

/**
 * Finds a suitable land spawn near the world origin by querying the coarse
 * elevation map. The search starts at a configurable NxN coarse region and expands
 * until a pixel that is itself above sea level and fully surrounded by 8
 * above-sea-level neighbours is found.
 */
public final class SpawnSelector {

    /** Coarse pixels to native pixels: 1 coarse unit = 32 * latentCompression native pixels. */
    private static final int COARSE_TO_NATIVE = 32 * WorldPipelineModelConfig.latentCompression();

    private SpawnSelector() {
    }

    /** @return block coordinates {x, y, z} of a land spawn, or null. */
    public static int[] findSpawnBlock() {
        int initialSize = TDConfig.spawnSearchInitialSize();
        int maxSize = TDConfig.spawnSearchMaxSize();

        for (int regionSize = initialSize; regionSize <= maxSize; regionSize += 8) {
            int halfSize = regionSize / 2;
            int ci0 = -halfSize;
            int cj0 = -halfSize;
            int ci1 = halfSize;
            int cj1 = halfSize;

            System.out.println("[TerrainDiffusion] querying coarse map for spawn, region " + regionSize + "x"
                    + regionSize);
            FloatTensor coarse;
            try {
                coarse = LocalTerrainProvider.getPipelineCoarse(ci0, cj0, ci1, cj1);
            } catch (Exception e) {
                System.err.println("[TerrainDiffusion] coarse spawn query failed at size " + regionSize + ": "
                        + e.getMessage());
                continue;
            }

            int H = ci1 - ci0;
            int W = cj1 - cj0;
            int[] candidate = findNearestLandPixel(coarse, H, W, ci0, cj0);
            if (candidate != null) {
                System.out.println("[TerrainDiffusion] found land spawn at " + candidate[0] + ", " + candidate[1] + ", "
                        + candidate[2] + " (coarse region " + regionSize + "x" + regionSize + ")");
                return candidate;
            }
        }
        System.out.println("[TerrainDiffusion] no land spawn found, falling back to origin");
        return fallbackToOrigin();
    }

    private static int[] findNearestLandPixel(FloatTensor coarse, int H, int W, int ci0, int cj0) {
        int centerRow = H / 2;
        int centerCol = W / 2;
        int maxDist = Math.max(H, W);
        for (int dist = 0; dist <= maxDist; dist++) {
            for (int dr = -dist; dr <= dist; dr++) {
                for (int dc = -dist; dc <= dist; dc++) {
                    if (Math.abs(dr) != dist && Math.abs(dc) != dist) {
                        continue;
                    }
                    int row = centerRow + dr;
                    int col = centerCol + dc;
                    if (row < 1 || row >= H - 1 || col < 1 || col >= W - 1) {
                        continue;
                    }
                    if (isFullyOnLand(coarse, row, col, H, W)) {
                        int ci = ci0 + row;
                        int cj = cj0 + col;
                        int blockX = cj * COARSE_TO_NATIVE;
                        int blockZ = ci * COARSE_TO_NATIVE;
                        int blockY = heightmapY(blockX, blockZ);
                        return new int[] { blockX, blockY, blockZ };
                    }
                }
            }
        }
        return null;
    }

    private static boolean isFullyOnLand(FloatTensor coarse, int row, int col, int H, int W) {
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                if (!isLand(coarse, row + dr, col + dc, H, W)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isLand(FloatTensor coarse, int row, int col, int H, int W) {
        int pixelCount = H * W;
        int px = row * W + col;
        float weight = coarse.data[6 * pixelCount + px];
        if (weight <= 1e-6f) {
            return false;
        }
        return coarse.data[px] / weight > 0f;
    }

    /** Y of a block column, clamped to at least sea level. */
    private static int heightmapY(int blockX, int blockZ) {
        int[] bounds = LocalTerrainProvider.tileBoundsForBlock(blockX, blockZ);
        HeightmapData data = LocalTerrainProvider.getInstance().fetchHeightmap(bounds[0], bounds[1], bounds[2], bounds[3]);
        int meters = data.heightmap[blockZ - bounds[0]][blockX - bounds[1]];
        return Math.max(HeightConverter.metersToMinecraftY(meters), HeightConverter.SEA_LEVEL);
    }

    private static int[] fallbackToOrigin() {
        int y = heightmapY(0, 0);
        return new int[] { 0, y, 0 };
    }
}
