package com.gtnewhorizons.terraindiffusion.rwgbridge;

import java.util.Arrays;

import rwg.api.ITerrainDiffusionBridge;
import rwg.biomes.realistic.RealisticBiomeBase;

import com.gtnewhorizons.terraindiffusion.pipeline.LocalTerrainProvider;
import com.gtnewhorizons.terraindiffusion.pipeline.LocalTerrainProvider.HeightmapData;
import com.gtnewhorizons.terraindiffusion.pipeline.TDBiome;
import com.gtnewhorizons.terraindiffusion.pipeline.TdLog;
import com.gtnewhorizons.terraindiffusion.world.HeightConverter;

/**
 * Bridges the AI terrain pipeline into RWG.
 *
 * <p>Terrain height comes entirely from the diffusion model; RWG's river carving is
 * disabled (the model already produces drainage). Biome placement comes from the AI
 * climate classifier mapped to RWG slots, so RWG's surface/decoration/ore/structure
 * logic keeps running on top of AI terrain.
 */
public final class TerrainDiffusionBridge implements ITerrainDiffusionBridge {

    public static final TerrainDiffusionBridge INSTANCE = new TerrainDiffusionBridge();

    private final RwgBiomeResolver biomeResolver = new RwgBiomeResolver();

    private TerrainDiffusionBridge() {
    }

    @Override
    public void generateChunkHeights(int chunkX, int chunkZ, RealisticBiomeBase[] biomes, float[] heights,
            float[] riverStrength, float[] mapGenBiomes) {
        int blockX0 = chunkX << 4;
        int blockZ0 = chunkZ << 4;
        int[] bounds = LocalTerrainProvider.tileBoundsForBlock(blockX0, blockZ0);
        HeightmapData data = fetchTile(bounds[0], bounds[1], bounds[2], bounds[3]);
        int i1 = bounds[0];
        int j1 = bounds[1];

        int[] biomeCounts = new int[TDBiome.values().length];
        int hMin = Integer.MAX_VALUE, hMax = Integer.MIN_VALUE, hSum = 0;
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                // Mirror the tile data inside each chunk about the main diagonal
                // (x,z) -> (z,x): column (x,z) shows the tile data of the mirrored
                // column (z,x) within the same chunk, i.e. row index uses x, col uses z.
                TDBiome biome = data.biomes[blockZ0 + x - i1][blockX0 + z - j1];
                int idx = z * 16 + x;
                int y = HeightConverter.metersToMinecraftY(data.heightmap[blockZ0 + x - i1][blockX0 + z - j1]);
                heights[idx] = y;
                riverStrength[idx] = 1.0f; // keep RWG river carving off
                RealisticBiomeBase slot = biomeResolver.resolve(biome, blockX0 + x, blockZ0 + z);
                biomes[idx] = slot;
                biomeCounts[biome.ordinal()]++;
                if (y < hMin) hMin = y;
                if (y > hMax) hMax = y;
                hSum += y;
            }
        }

        // Keep the dominant biome's map structures (ancient ruins, etc.) but skip ocean:
        // the ocean slot's rMapGen spawns volcanoes, which flooded the world. Land biomes
        // keep their map structures.
        Arrays.fill(mapGenBiomes, 0f);
        TDBiome dominant = dominantBiome(biomeCounts);
        RealisticBiomeBase dominantSlot = null;
        if (!isOceanBiome(dominant)) {
            dominantSlot = biomeResolver.resolve(dominant, blockX0 + 8, blockZ0 + 8);
            if (dominantSlot != null) {
                mapGenBiomes[dominantSlot.biomeID] = 1f;
            }
        }

        if (TdLog.getLevel() <= TdLog.LEVEL_DEBUG) {
            StringBuilder sb = new StringBuilder(64);
            for (TDBiome b : TDBiome.values()) {
                int n = biomeCounts[b.ordinal()];
                if (n > 0) {
                    sb.append(' ').append(b.name()).append('=').append(n);
                }
            }
            TdLog.debug("CHUNK ({},{}) block z[{}..{}] x[{}..{}]: Y min={} max={} avg={} dominant={}->slot{} | biomes:{}",
                    chunkX, chunkZ, blockZ0, blockZ0 + 15, blockX0, blockX0 + 15,
                    hMin, hMax, hSum / 256, dominant,
                    dominantSlot != null ? dominantSlot.biomeID : -1, sb.toString());
        }
    }

    @Override
    public RealisticBiomeBase getBiomeAt(int blockX, int blockZ) {
        HeightmapData data = queryCached(blockX, blockZ);
        if (data == null) {
            return biomeResolver.resolve(TDBiome.PLAINS, blockX, blockZ);
        }
        // Same in-chunk main-diagonal mirror as generateChunkHeights: row uses X, col uses Z.
        int bx0 = Math.floorDiv(blockX, 16) << 4;
        int bz0 = Math.floorDiv(blockZ, 16) << 4;
        TDBiome biome = data.biomes[bz0 + blockX - bx0 - lastI1][bx0 + blockZ - bz0 - lastJ1];
        return biomeResolver.resolve(biome, blockX, blockZ);
    }

    @Override
    public float getHeightAt(int blockX, int blockZ) {
        HeightmapData data = queryCached(blockX, blockZ);
        if (data == null) {
            return HeightConverter.SEA_LEVEL;
        }
        int bx0 = Math.floorDiv(blockX, 16) << 4;
        int bz0 = Math.floorDiv(blockZ, 16) << 4;
        return HeightConverter.metersToMinecraftY(data.heightmap[bz0 + blockX - bx0 - lastI1][bx0 + blockZ - bz0 - lastJ1]);
    }

    private HeightmapData fetchTile(int i1, int j1, int i2, int j2) {
        return LocalTerrainProvider.getInstance().fetchHeightmap(i1, j1, i2, j2);
    }

    /**
     * Non-blocking tile lookup for arbitrary block columns. Only returns data already
     * cached by chunk generation, so gameplay-time biome/height queries never stall
     * the server on a new inference.
     */
    private HeightmapData queryCached(int blockX, int blockZ) {
        if (lastData != null && blockX >= lastJ1 && blockX < lastJ2 && blockZ >= lastI1 && blockZ < lastI2) {
            return lastData;
        }
        int[] bounds = LocalTerrainProvider.tileBoundsForBlock(blockX, blockZ);
        HeightmapData data = LocalTerrainProvider.getInstance().getCachedHeightmap(bounds[0], bounds[1], bounds[2], bounds[3]);
        if (data != null) {
            lastData = data;
            lastI1 = bounds[0];
            lastJ1 = bounds[1];
            lastI2 = bounds[2];
            lastJ2 = bounds[3];
        }
        return data;
    }

    private static TDBiome dominantBiome(int[] counts) {
        int best = 0;
        for (int i = 1; i < counts.length; i++) {
            if (counts[i] > counts[best]) {
                best = i;
            }
        }
        return TDBiome.values()[best];
    }

    private static boolean isOceanBiome(TDBiome biome) {
        return biome == TDBiome.OCEAN || biome == TDBiome.WARM_OCEAN
                || biome == TDBiome.COLD_OCEAN || biome == TDBiome.FROZEN_OCEAN;
    }

    // Last cached tile, kept for fast repeated block queries.
    private HeightmapData lastData;
    private int lastI1, lastJ1, lastI2, lastJ2;
}
