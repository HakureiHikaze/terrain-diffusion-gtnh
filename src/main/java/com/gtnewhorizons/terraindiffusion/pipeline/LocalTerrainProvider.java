package com.gtnewhorizons.terraindiffusion.pipeline;

import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicLong;

import com.gtnewhorizons.terraindiffusion.config.TDConfig;
import com.gtnewhorizons.terraindiffusion.infinitetensor.FloatTensor;
import com.gtnewhorizons.terraindiffusion.world.HeightConverter;

/**
 * Provides terrain heightmap and biome data from the local WorldPipeline.
 *
 * <p>GTNH worlds run at native model resolution (scale = 1, one block per native
 * pixel). Elevation is produced in meters; the RWG bridge converts it to a
 * clamped Minecraft Y via {@link HeightConverter}.
 *
 * <p>Pipeline calls are serialized on a single daemon thread because
 * {@code MemoryTileStore} is not thread-safe. Tile generation can take
 * 10-30 seconds; results are LRU-cached so only the first chunk inside a tile
 * pays the cost.
 */
public final class LocalTerrainProvider {

    private static volatile LocalTerrainProvider INSTANCE;
    private static long instanceSeed;
    private static final Object INIT_LOCK = new Object();

    private final WorldPipeline pipeline;

    private static final int MAX_CACHE_SIZE = 64;
    private static final int MAX_CACHE_SIZE_HEADROOM = 8;
    private static final Map<CacheKey, CacheEntry> CACHE = new ConcurrentHashMap<>();
    private static final AtomicLong CACHE_CLOCK = new AtomicLong();
    private static final Map<CacheKey, Future<HeightmapData>> PENDING = new ConcurrentHashMap<>();

    private static final ExecutorService INFERENCE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "terrain-diffusion-inference");
        t.setDaemon(true);
        return t;
    });

    private LocalTerrainProvider(long seed, PipelineModels models) {
        this.pipeline = new WorldPipeline(seed, models);
    }

    public static final class HeightmapData {
        /** Elevation in meters, row-major [localZ][localX]. */
        public final short[][] heightmap;
        /** Semantic biome keys, row-major [localZ][localX]. */
        public final TDBiome[][] biomes;
        public final int width;
        public final int height;

        public HeightmapData(short[][] heightmap, TDBiome[][] biomes, int width, int height) {
            this.heightmap = heightmap;
            this.biomes = biomes;
            this.width = width;
            this.height = height;
        }
    }

    /** Seed is the 64-bit world seed. Later worlds with a new seed rebuild the pipeline. */
    public static synchronized void init(long seed) {
        PipelineModels.awaitLoad();
        PipelineModels models = PipelineModels.getInstance();
        if (models == null) {
            throw new IllegalStateException("PipelineModels failed to load");
        }
        if (INSTANCE == null) {
            INSTANCE = new LocalTerrainProvider(seed, models);
            instanceSeed = seed;
        } else if (instanceSeed != seed) {
            INSTANCE.pipeline.setSeed(seed);
            instanceSeed = seed;
            CACHE.clear();
            PENDING.clear();
        }
    }

    public static LocalTerrainProvider getInstance() {
        if (INSTANCE != null) return INSTANCE;
        synchronized (INIT_LOCK) {
            if (INSTANCE != null) return INSTANCE;
            PipelineModels.awaitLoad();
            PipelineModels models = PipelineModels.getInstance();
            if (models == null) {
                throw new IllegalStateException("PipelineModels failed to load");
            }
            INSTANCE = new LocalTerrainProvider(0L, models);
            instanceSeed = 0L;
        }
        return INSTANCE;
    }

    public static void clearCache() {
        CACHE.clear();
        PENDING.clear();
    }

    /** Current world seed used by the pipeline. */
    public static long getSeed() {
        return instanceSeed;
    }

    /**
     * Run elevation and climate inference on the inference thread.
     *
     * @return float[2]: [0] = elev meters (H*W), [1] = climate (5*H*W, or null)
     */
    public static float[][] getPipelineData(int i1, int j1, int i2, int j2, boolean withClimate) throws Exception {
        return submitToInferenceThread(() -> getInstance().pipeline.get(i1, j1, i2, j2, withClimate));
    }

    /**
     * Fetch a coarse tensor slice on the inference thread.
     * Coordinates are in coarse index units (1 unit = 256 native pixels).
     *
     * @return FloatTensor with shape [7, ci1-ci0, cj1-cj0]
     */
    public static FloatTensor getPipelineCoarse(int ci0, int cj0, int ci1, int cj1) throws Exception {
        return submitToInferenceThread(() -> getInstance().pipeline.getCoarseSlice(ci0, cj0, ci1, cj1));
    }

    private static <T> T submitToInferenceThread(Callable<T> task) throws Exception {
        return INFERENCE_EXECUTOR.submit(task).get();
    }

    /**
     * Fetch heightmap for a block-coordinate region (i = Z, j = X). Blocks the
     * calling thread until the tile is ready.
     */
    /**
     * Non-blocking read of a previously cached heightmap tile, or null if not cached.
     * Used for block-level biome/height queries outside of chunk generation, so they
     * never trigger a new inference on the calling thread.
     */
    public HeightmapData getCachedHeightmap(int i1, int j1, int i2, int j2) {
        CacheKey key = new CacheKey(i1, j1, i2, j2);
        CacheEntry cached = CACHE.get(key);
        if (cached != null) {
            cached.lastAccessed.set(CACHE_CLOCK.incrementAndGet());
            return cached.data;
        }
        return null;
    }

    /** Bounds of the tile that contains the given block column (i = Z, j = X). */
    public static int[] tileBoundsForBlock(int blockX, int blockZ) {
        int tileSize = TDConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(tileSize);
        int tileX = blockX >> shift;
        int tileZ = blockZ >> shift;
        int j1 = tileX << shift;
        int i1 = tileZ << shift;
        return new int[] { i1, j1, i1 + tileSize, j1 + tileSize };
    }

    public HeightmapData fetchHeightmap(int i1, int j1, int i2, int j2) {
        CacheKey key = new CacheKey(i1, j1, i2, j2);
        CacheEntry cached = CACHE.get(key);
        if (cached != null) {
            cached.lastAccessed.set(CACHE_CLOCK.incrementAndGet());
            return cached.data;
        }
        return genHeightmap(key, i1, j1, i2, j2);
    }

    private HeightmapData genHeightmap(CacheKey key, int i1, int j1, int i2, int j2) {
        FutureTask<HeightmapData> task = new FutureTask<>(() -> {
            HeightmapData data = handle1x(i1, j1, i2, j2);
            CACHE.put(key, new CacheEntry(data, new AtomicLong(CACHE_CLOCK.incrementAndGet())));
            evictLruTo(MAX_CACHE_SIZE);
            PENDING.remove(key);
            return data;
        });
        Future<HeightmapData> existing = PENDING.putIfAbsent(key, task);
        FutureTask<HeightmapData> toRun = (existing == null) ? task : (FutureTask<HeightmapData>) existing;
        if (existing == null) {
            INFERENCE_EXECUTOR.submit(toRun);
        }
        try {
            return toRun.get();
        } catch (Exception e) {
            PENDING.remove(key);
            throw new RuntimeException("Terrain tile failed: " + key, e);
        }
    }

    private static void evictLruTo(int maxSize) {
        int headroomHalf = MAX_CACHE_SIZE_HEADROOM / 2;
        if (CACHE.size() > maxSize + headroomHalf) {
            CACHE.entrySet().stream()
                    .sorted(Comparator.comparingLong(e -> e.getValue().lastAccessed.get()))
                    .limit(MAX_CACHE_SIZE_HEADROOM)
                    .map(Map.Entry::getKey)
                    .forEach(CACHE::remove);
        }
    }

    /** Scale 1: block coords == native pixel coords. */
    private HeightmapData handle1x(int i1, int j1, int i2, int j2) {
        int H = i2 - i1, W = j2 - j1;
        long start = System.currentTimeMillis();

        float[] elevPadded = pipeline.get(i1 - 1, j1 - 1, i2 + 1, j2 + 1, false)[0];
        float[][] out = pipeline.get(i1, j1, i2, j2, true);
        float[] elevFlat = out[0];
        float[] climate = out[1];

        float nativeResolution = WorldPipelineModelConfig.nativeResolution();
        TDBiome[] biomeFlat = BiomeClassifier.classify(elevFlat, climate, i1, j1, elevPadded, H, W, nativeResolution);
        HeightmapData data = buildHeightmapData(elevFlat, biomeFlat, H, W);
        long elapsed = System.currentTimeMillis() - start;

        logTerrainStats(i1, j1, i2, j2, elevFlat, biomeFlat, climate, elapsed, nativeResolution);
        return data;
    }

    /**
     * Logs one line per fetched tile with the raw pipeline stats needed to diagnose
     * terrain problems (e.g. an all-ocean world). The elevation is in meters.
     */
    private static void logTerrainStats(int i1, int j1, int i2, int j2,
            float[] elevFlat, TDBiome[] biomeFlat, float[] climate, long elapsed, float nativeResolution) {
        float min = Float.POSITIVE_INFINITY, max = Float.NEGATIVE_INFINITY, sum = 0;
        int land = 0;
        int[] biomeCounts = new int[TDBiome.values().length];
        for (int i = 0; i < elevFlat.length; i++) {
            float e = elevFlat[i];
            if (e < min) min = e;
            if (e > max) max = e;
            sum += e;
            if (e > 0) land++;
            biomeCounts[biomeFlat[i].ordinal()]++;
        }
        float mean = sum / elevFlat.length;
        float landPct = 100f * land / elevFlat.length;

        // Climate stats (channels: [0]=temp C, [2]=precip mm/yr), on land pixels only.
        String climateStr = "n/a";
        if (climate != null && climate.length >= 4 * elevFlat.length) {
            int n = elevFlat.length;
            float tMin = Float.POSITIVE_INFINITY, tMax = Float.NEGATIVE_INFINITY, tSum = 0;
            float pMin = Float.POSITIVE_INFINITY, pMax = Float.NEGATIVE_INFINITY, pSum = 0;
            int landPx = 0;
            for (int i = 0; i < n; i++) {
                if (elevFlat[i] <= 0f) continue;
                float t = climate[i];
                float p = climate[2 * n + i];
                if (t < tMin) tMin = t;
                if (t > tMax) tMax = t;
                if (p < pMin) pMin = p;
                if (p > pMax) pMax = p;
                tSum += t;
                pSum += p;
                landPx++;
            }
            if (landPx > 0) {
                climateStr = "temp[" + fmt(tMin) + ".." + fmt(tMax) + "] avg=" + fmt(tSum / landPx)
                        + " precip[" + fmt(pMin) + ".." + fmt(pMax) + "] avg=" + fmt(pSum / landPx);
            }
        }

        StringBuilder sb = new StringBuilder(160);
        for (TDBiome b : TDBiome.values()) {
            int n = biomeCounts[b.ordinal()];
            if (n > 0) {
                sb.append(' ').append(b.name()).append('=').append(n);
            }
        }

        // Convert a representative meter value to MC Y so the log is human-readable.
        String yRef = "n/a";
        if (min < 0 && max > 0) {
            yRef = String.valueOf(HeightConverter.metersToMinecraftY((min + max) / 2f));
        }

        TdLog.info("TERRAIN tile z[{}..{}] x[{}..{}] ({}, native={}m/px, {}ms): elevM min={} max={} mean={} land={}% refY={} climate={} | biomeCounts:{}",
                i1, i2, j1, j2, "scale1", nativeResolution, elapsed,
                fmt(min), fmt(max), fmt(mean), fmt(landPct), yRef, climateStr, sb.toString());
    }

    private static String fmt(float v) {
        return String.format("%.1f", v);
    }

    private static HeightmapData buildHeightmapData(float[] elevFlat, TDBiome[] biomeFlat, int H, int W) {
        short[][] heightmap = new short[H][W];
        TDBiome[][] biomes = new TDBiome[H][W];
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                float e = elevFlat[r * W + c];
                heightmap[r][c] = (short) Math.max(-32768, Math.min(32767, (int) Math.floor(e)));
                biomes[r][c] = biomeFlat[r * W + c];
            }
        }
        return new HeightmapData(heightmap, biomes, W, H);
    }

    private static final class CacheKey {
        final int i1, j1, i2, j2;

        CacheKey(int i1, int j1, int i2, int j2) {
            this.i1 = i1;
            this.j1 = j1;
            this.i2 = i2;
            this.j2 = j2;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof CacheKey)) return false;
            CacheKey other = (CacheKey) o;
            return i1 == other.i1 && j1 == other.j1 && i2 == other.i2 && j2 == other.j2;
        }

        @Override
        public int hashCode() {
            return Objects.hash(i1, j1, i2, j2);
        }

        @Override
        public String toString() {
            return "[" + i1 + "," + j1 + "]-[" + i2 + "," + j2 + "]";
        }
    }

    private static final class CacheEntry {
        final HeightmapData data;
        final AtomicLong lastAccessed;

        CacheEntry(HeightmapData data, AtomicLong lastAccessed) {
            this.data = data;
            this.lastAccessed = lastAccessed;
        }
    }
}
