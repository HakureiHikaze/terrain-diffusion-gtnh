package com.gtnewhorizons.terraindiffusion.pipeline;

/**
 * Rule-based biome classifier port of _classify_biome in minecraft_api.py.
 *
 * <p>Uses fixed-seed FastNoiseLite instances for climate and elevation noise perturbations.
 * Returns semantic {@link TDBiome} keys (the upstream numeric 1.20 biome IDs are dropped).
 */
public final class BiomeClassifier {

    // Fixed-seed noise instances (matching Python's module-level _TEMP_NOISE etc.)
    private static final FastNoiseLite TEMP_NOISE, TEMP_NOISE_FINE;
    private static final FastNoiseLite PRECIP_NOISE;
    private static final FastNoiseLite SNOW_NOISE, SNOW_NOISE_FINE;

    static {
        TEMP_NOISE = makeFnl(12345, 1f / 500f, 3, 2f, 0.5f);
        TEMP_NOISE_FINE = makeFnl(54321, 1f / 128f, 2, 2f, 0.5f);
        PRECIP_NOISE = makeFnl(12345, 1f / 500f, 5, 2f, 0.5f);
        SNOW_NOISE = makeFnl(12345, 1f / 500f, 3, 2f, 0.5f);
        SNOW_NOISE_FINE = makeFnl(54321, 1f / 128f, 2, 2f, 0.5f);
    }

    private static FastNoiseLite makeFnl(int seed, float freq, int oct, float lac, float gain) {
        FastNoiseLite fnl = new FastNoiseLite(seed);
        fnl.SetNoiseType(FastNoiseLite.NoiseType.Perlin);
        fnl.SetFrequency(freq);
        fnl.SetFractalType(FastNoiseLite.FractalType.FBm);
        fnl.SetFractalOctaves(oct);
        fnl.SetFractalLacunarity(lac);
        fnl.SetFractalGain(gain);
        return fnl;
    }

    /**
     * Classify biomes for a grid of pixels.
     *
     * @param elev       elevation in meters, (H, W) row-major
     * @param climate    climate data (5, H, W) row-major or null
     * @param i0         top-left row in world space (for noise sampling)
     * @param j0         top-left col in world space
     * @param elevPadded elevation with 1-pixel padding, (H+2, W+2) row-major
     * @param H          height
     * @param W          width
     * @param pixelSizeM physical size of one pixel in meters
     * @return TDBiome array (H, W) with biome keys
     */
    public static TDBiome[] classify(float[] elev, float[] climate, int i0, int j0,
            float[] elevPadded, int H, int W, float pixelSizeM) {
        TDBiome[] out = new TDBiome[H * W];
        for (int i = 0; i < H * W; i++) {
            out[i] = TDBiome.PLAINS;
        }

        if (climate == null || climate.length < 4 * H * W) {
            return out;
        }

        // Generate Perlin noise perturbations
        float[] tempNoise = new float[H * W];
        float[] precipNoiseFact = new float[H * W];
        float[] snowNoise = new float[H * W];

        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int idx = r * W + c;
                float nx = j0 + c, ny = i0 + r;
                float tnc = TEMP_NOISE.GetNoise(nx, ny);
                float tnf = TEMP_NOISE_FINE.GetNoise(nx, ny);
                tempNoise[idx] = 0.4f * tnc + 0.2f * tnf;

                float pn = PRECIP_NOISE.GetNoise(nx, ny);
                precipNoiseFact[idx] = 1.0f + 0.2f * pn;

                float snc = SNOW_NOISE.GetNoise(nx, ny);
                float snf = SNOW_NOISE_FINE.GetNoise(nx, ny);
                snowNoise[idx] = 3.0f * snc + 2.0f * snf;
            }
        }

        // Compute slope from padded elevation using Sobel (divide by pixelSizeM for ratio)
        float[] slopeRatio = computeSlopeRatio(elevPadded, H, W, pixelSizeM);

        // Process per-pixel
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int idx = r * W + c;
                float elevVal = elev[idx];
                float altM = Math.max(0f, elevVal);
                float slope = slopeRatio[idx];

                // Climate channels: [0]=temp, [1]=t_season, [2]=precip, [3]=p_cv
                float temp = climate[idx] + tempNoise[idx];
                float tSeason = climate[H * W + idx];
                float precip = Math.max(0f, climate[2 * H * W + idx]) * precipNoiseFact[idx];
                float pCV = climate[3 * H * W + idx];

                // Derived climate variables
                float tStd = tSeason / 100f;
                float tEff = Math.max(0f, temp + 0.5f * tStd);
                float pet = Math.max(250f, 250f + 25f * tEff + 0.7f * tEff * tEff);
                float aridity = precip / Math.max(1f, pet);
                float seasonPenalty = 1f - 0.35f * Math.min(1f, pCV / 100f);
                float treeMoisture = aridity * seasonPenalty;

                // Growing season
                float amplitude = tStd * 1.414f;
                float growingSeason;
                if (amplitude < 0.1f) {
                    growingSeason = temp > 5f ? 365f : 0f;
                } else {
                    float x = (5f - temp) / amplitude;
                    if (x <= -1f) {
                        growingSeason = 365f;
                    } else if (x >= 1f) {
                        growingSeason = 0f;
                    } else {
                        growingSeason = 365f
                                * (0.5f - (float) Math.asin(Math.max(-1f, Math.min(1f, x))) / (float) Math.PI);
                    }
                }

                float gsFactor = Math.max(0f, Math.min(1f, (growingSeason - 60f) / (150f - 60f)));
                float effTreeMoisture = treeMoisture * gsFactor;

                // Slope-dependent bare threshold
                float moistureFactor = Math.max(0f, Math.min(1f, (treeMoisture - 0.35f) / 0.45f));
                float bareThreshold = 0.7f + (1.19f - 0.7f) * moistureFactor;

                // Tree coverage classification
                boolean treesNone = effTreeMoisture < 0.2f;
                boolean tooArid = treeMoisture < 0.05f;
                boolean tooCold = growingSeason < 60f;
                boolean barren = tooArid || tooCold;
                boolean treesSparse = !treesNone && effTreeMoisture < 0.5f;
                boolean treesForest = !treesNone && effTreeMoisture >= 0.5f && effTreeMoisture < 0.8f;
                boolean treesDense = !treesNone && effTreeMoisture >= 0.8f && effTreeMoisture < 1.3f;
                boolean treesRainforest = !treesNone && effTreeMoisture >= 1.3f;

                // Slope overrides
                boolean slopeMedium = slope >= 0.62f && slope < bareThreshold;
                boolean slopeBare = slope >= bareThreshold;
                if (slopeMedium) {
                    if (treesForest || treesDense || treesRainforest) {
                        treesSparse = true;
                    }
                    treesForest = false;
                    treesDense = false;
                    treesRainforest = false;
                }
                if (slopeBare) {
                    treesNone = true;
                    treesSparse = false;
                    treesForest = false;
                    treesDense = false;
                    treesRainforest = false;
                }

                // Snow classification
                float snowTemp = temp + snowNoise[idx];
                boolean isSteep = slope > 0.78f;
                boolean hasSnow = snowTemp < 0f && precip > 150f && !isSteep;

                // Elevation/temp bands
                boolean isOcean = elevVal < 0f;
                boolean mountains = altM > 2500f;
                boolean lowland = altM < 200f;
                boolean frozen = temp < -5f;
                boolean cold = temp >= -5f && temp < 5f;
                boolean cool = temp >= 5f && temp < 12f;
                boolean temperate = temp >= 12f && temp < 20f;
                boolean warm = temp >= 20f && temp < 26f;
                boolean hot = temp >= 26f;

                TDBiome biome = TDBiome.PLAINS;

                if (isOcean) {
                    if (frozen) {
                        biome = TDBiome.FROZEN_OCEAN;
                    } else if (cold) {
                        biome = TDBiome.COLD_OCEAN;
                    } else if (warm || hot) {
                        biome = TDBiome.WARM_OCEAN;
                    } else {
                        biome = TDBiome.OCEAN;
                    }
                } else if (mountains) {
                    if (slopeBare) {
                        biome = hasSnow ? TDBiome.FROZEN_PEAKS : TDBiome.STONY_PEAKS;
                    } else if (hasSnow) {
                        if (treesNone) {
                            biome = TDBiome.SNOWY_SLOPES;
                        } else if (treesSparse || treesForest) {
                            biome = TDBiome.SNOWY_TAIGA_SPARSE;
                        } else {
                            biome = TDBiome.SNOWY_TAIGA;
                        }
                    } else if (treesNone) {
                        if (barren) {
                            biome = TDBiome.WINDSWEPT_HILLS;
                        } else if (treeMoisture < 0.35f || precip < 350f) {
                            biome = TDBiome.GROVE;
                        } else {
                            biome = TDBiome.PLAINS;
                        }
                    } else if (treesSparse || treesForest) {
                        biome = TDBiome.TAIGA_SPARSE;
                    } else {
                        biome = TDBiome.TAIGA;
                    }
                } else {
                    // Lowland/midland
                    if (hasSnow && treesNone) {
                        biome = TDBiome.SNOWY_PLAINS;
                    } else if (hasSnow) {
                        biome = (treesSparse || treesForest) ? TDBiome.SNOWY_TAIGA_SPARSE : TDBiome.SNOWY_TAIGA;
                    } else if (treesNone) {
                        if (warm || hot) {
                            biome = TDBiome.DESERT;
                        } else if (barren && !lowland && (cold || cool || temperate)) {
                            biome = TDBiome.GROVE;
                        } else if (treeMoisture < 0.35f || precip < 350f) {
                            biome = TDBiome.GROVE;
                        } else {
                            biome = TDBiome.PLAINS;
                        }
                    } else if (treesSparse || treesForest) {
                        if (hot) {
                            biome = TDBiome.JUNGLE;
                        } else if (warm && treesSparse && !slopeMedium) {
                            biome = TDBiome.SAVANNA;
                        } else if (warm && treesForest) {
                            biome = TDBiome.FOREST_SPARSE;
                        } else if (temperate) {
                            biome = TDBiome.FOREST_SPARSE;
                        } else {
                            biome = TDBiome.TAIGA_SPARSE;
                        }
                    } else if (treesDense) {
                        if (hot) {
                            biome = TDBiome.JUNGLE;
                        } else if (warm && lowland) {
                            biome = TDBiome.SWAMP;
                        } else if (cool || cold) {
                            biome = TDBiome.TAIGA;
                        } else {
                            biome = TDBiome.FOREST;
                        }
                    } else { // rainforest
                        if (hot || (warm && temp >= 18f && tStd < 5f)) {
                            biome = TDBiome.JUNGLE;
                        } else if (lowland) {
                            biome = TDBiome.SWAMP;
                        } else if (cool || cold) {
                            biome = TDBiome.TAIGA;
                        } else {
                            biome = TDBiome.FOREST;
                        }
                    }
                }

                // Bare slope override for lowland/non-mountain cliffs
                if (slopeBare && !isOcean && !mountains) {
                    biome = hasSnow ? TDBiome.FROZEN_PEAKS : TDBiome.STONY_PEAKS;
                }

                out[idx] = biome;
            }
        }
        return out;
    }

    private static float[] computeSlopeRatio(float[] elevPadded, int H, int W, float pixelSizeM) {
        // Sobel kernels / 8 applied to (H+2, W+2) padded array -> (H, W) output
        float[] slope = new float[H * W];
        int PW = W + 2;
        float[] sx = { -1, 0, 1, -2, 0, 2, -1, 0, 1 };
        float[] sy = { -1, -2, -1, 0, 0, 0, 1, 2, 1 };
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                float dx = 0, dy = 0;
                for (int kr = 0; kr < 3; kr++) {
                    for (int kc = 0; kc < 3; kc++) {
                        float v = elevPadded[(r + kr) * PW + (c + kc)];
                        dx += v * sx[kr * 3 + kc];
                        dy += v * sy[kr * 3 + kc];
                    }
                }
                dx /= 8f;
                dy /= 8f;
                slope[r * W + c] = (float) Math.sqrt(dx * dx + dy * dy) / pixelSizeM;
            }
        }
        return slope;
    }
}
