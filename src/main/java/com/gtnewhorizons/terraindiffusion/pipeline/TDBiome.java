package com.gtnewhorizons.terraindiffusion.pipeline;

/**
 * Semantic biome classes produced by the AI climate classifier.
 *
 * <p>The upstream mod hardcoded Minecraft 1.20 numeric biome IDs here; on 1.7.10
 * those numbers map to entirely different biomes, so this port replaces the IDs
 * with semantic keys and maps each one to GTNH/RWG biome slots elsewhere.
 */
public enum TDBiome {

    PLAINS,
    SNOWY_PLAINS,
    DESERT,
    SWAMP,
    FOREST,
    TAIGA,
    SNOWY_TAIGA,
    SAVANNA,
    WINDSWEPT_HILLS,
    JUNGLE,
    BADLANDS,
    MEADOW,
    GROVE,
    SNOWY_SLOPES,
    FROZEN_PEAKS,
    STONY_PEAKS,
    WARM_OCEAN,
    OCEAN,
    COLD_OCEAN,
    FROZEN_OCEAN,
    FOREST_SPARSE,
    TAIGA_SPARSE,
    SNOWY_TAIGA_SPARSE
}
