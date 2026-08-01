package com.gtnewhorizons.terraindiffusion.rwgbridge;

import java.util.HashMap;
import java.util.Map;

import rwg.biomes.realistic.RealisticBiomeBase;
import rwg.support.Support;

import com.gtnewhorizons.terraindiffusion.config.TDConfig;
import com.gtnewhorizons.terraindiffusion.pipeline.TDBiome;

/**
 * Maps AI biome semantics to RWG {@link RealisticBiomeBase} slots.
 *
 * <p>Each {@link TDBiome} maps to an ordered pool of slot names. The pool is
 * configurable via {@code biome.<NAME>} (comma separated). Supported slot names:
 * <ul>
 * <li>named RWG slots ({@code desert}, {@code savanna}, {@code taigaHills}, ...), or</li>
 * <li>{@code bop:SNOW|COLD|HOT|WET} which picks a Biomes-O'-Plenty backed slot from
 * RWG's support lists when BOP is loaded.</li>
 * </ul>
 * A slot is chosen deterministically per 256-block tile so AI regions stay coherent.
 */
public final class RwgBiomeResolver {

    private static final Map<TDBiome, String[]> DEFAULT_MAP = new HashMap<>();

    static {
        DEFAULT_MAP.put(TDBiome.PLAINS, new String[] { "woodhills", "mesaPlains" });
        DEFAULT_MAP.put(TDBiome.SNOWY_PLAINS, new String[] { "tundraPlains", "snowRivers" });
        DEFAULT_MAP.put(TDBiome.DESERT, new String[] { "desert", "desertMountains", "duneValley" });
        DEFAULT_MAP.put(TDBiome.SWAMP, new String[] { "bop:WET", "oasis", "canyonForest" });
        DEFAULT_MAP.put(TDBiome.FOREST, new String[] { "woodmountains", "woodhills", "bop:COLD" });
        DEFAULT_MAP.put(TDBiome.TAIGA, new String[] { "taigaHills", "taigaPlains", "redwood" });
        DEFAULT_MAP.put(TDBiome.SNOWY_TAIGA, new String[] { "snowHills", "taigaHills", "bop:SNOW" });
        DEFAULT_MAP.put(TDBiome.SAVANNA, new String[] { "savanna", "savannaForest", "bop:HOT" });
        DEFAULT_MAP.put(TDBiome.WINDSWEPT_HILLS, new String[] { "stoneMountains", "woodmountains" });
        DEFAULT_MAP.put(TDBiome.JUNGLE, new String[] { "jungleHills", "bop:WET", "redwoodJungle" });
        DEFAULT_MAP.put(TDBiome.BADLANDS, new String[] { "mesa", "canyon", "mesaPlains" });
        DEFAULT_MAP.put(TDBiome.MEADOW, new String[] { "woodhills", "tundraPlains" });
        DEFAULT_MAP.put(TDBiome.GROVE, new String[] { "redwood", "darkRedwood", "bop:COLD" });
        DEFAULT_MAP.put(TDBiome.SNOWY_SLOPES, new String[] { "snowHills", "taigaHills" });
        DEFAULT_MAP.put(TDBiome.FROZEN_PEAKS, new String[] { "snowHills", "polar" });
        DEFAULT_MAP.put(TDBiome.STONY_PEAKS, new String[] { "stoneMountains", "woodmountains" });
        DEFAULT_MAP.put(TDBiome.WARM_OCEAN, new String[] { "ocean", "islandTropical" });
        DEFAULT_MAP.put(TDBiome.OCEAN, new String[] { "ocean", "islandTropical" });
        DEFAULT_MAP.put(TDBiome.COLD_OCEAN, new String[] { "ocean", "coastIce" });
        DEFAULT_MAP.put(TDBiome.FROZEN_OCEAN, new String[] { "ocean", "coastIce" });
        DEFAULT_MAP.put(TDBiome.FOREST_SPARSE, new String[] { "woodhills", "mesaPlains" });
        DEFAULT_MAP.put(TDBiome.TAIGA_SPARSE, new String[] { "taigaHills", "redwood" });
        DEFAULT_MAP.put(TDBiome.SNOWY_TAIGA_SPARSE, new String[] { "taigaPlains", "snowHills" });
    }

    /** Resolve a biome for a block column, deterministic per 256-block tile. */
    public RealisticBiomeBase resolve(TDBiome biome, int blockX, int blockZ) {
        String[] pool = configuredPool(biome);
        if (pool == null) {
            return fallback(biome);
        }
        // Use the FIRST resolvable slot for each AI biome, deterministically and coherently.
        // A per-tile hash pick (as originally used) made adjacent 256-block tiles choose
        // different RWG slots for the same AI biome, producing a visible checkerboard.
        for (String name : pool) {
            RealisticBiomeBase slot = resolveSlot(name.trim());
            if (slot != null) {
                return slot;
            }
        }
        return fallback(biome);
    }

    private String[] configuredPool(TDBiome biome) {
        String configured = TDConfig.getProperty("biome." + biome.name(), null);
        if (configured != null && !configured.trim().isEmpty()) {
            return configured.trim().split(",");
        }
        return DEFAULT_MAP.get(biome);
    }

    private RealisticBiomeBase resolveSlot(String name) {
        String trimmed = name.trim();
        if (trimmed.startsWith("bop:")) {
            return resolveBop(trimmed.substring(4).trim());
        }
        return namedSlot(trimmed);
    }

    private RealisticBiomeBase resolveBop(String category) {
        java.util.List<RealisticBiomeBase> list;
        if ("SNOW".equalsIgnoreCase(category)) {
            list = Support.biomes_snow;
        } else if ("COLD".equalsIgnoreCase(category)) {
            list = Support.biomes_cold;
        } else if ("WET".equalsIgnoreCase(category)) {
            list = Support.biomes_wet;
        } else {
            list = Support.biomes_hot;
        }
        if (list == null || list.isEmpty()) {
            return null;
        }
        // Deterministic: first BOP-backed slot in the support list (coherent across tiles).
        return list.get(0);
    }

    /** Resolution for one of RWG's named built-in slots. */
    private RealisticBiomeBase namedSlot(String name) {
        switch (name) {
            case "ocean": return RealisticBiomeBase.ocean;
            case "islandTropical": return RealisticBiomeBase.islandTropical;
            case "polar": return RealisticBiomeBase.polar;
            case "snowHills": return RealisticBiomeBase.snowHills;
            case "snowRivers": return RealisticBiomeBase.snowRivers;
            case "snowLakes": return RealisticBiomeBase.snowLakes;
            case "redwoodSnow": return RealisticBiomeBase.redwoodSnow;
            case "tundraHills": return RealisticBiomeBase.tundraHills;
            case "tundraPlains": return RealisticBiomeBase.tundraPlains;
            case "taigaHills": return RealisticBiomeBase.taigaHills;
            case "taigaPlains": return RealisticBiomeBase.taigaPlains;
            case "redwood": return RealisticBiomeBase.redwood;
            case "darkRedwood": return RealisticBiomeBase.darkRedwood;
            case "darkRedwoodPlains": return RealisticBiomeBase.darkRedwoodPlains;
            case "woodhills": return RealisticBiomeBase.woodhills;
            case "woodmountains": return RealisticBiomeBase.woodmountains;
            case "duneValleyForest": return RealisticBiomeBase.duneValleyForest;
            case "savanna": return RealisticBiomeBase.savanna;
            case "savannaForest": return RealisticBiomeBase.savannaForest;
            case "savannaDunes": return RealisticBiomeBase.savannaDunes;
            case "stoneMountains": return RealisticBiomeBase.stoneMountains;
            case "stoneMountainsCactus": return RealisticBiomeBase.stoneMountainsCactus;
            case "hotForest": return RealisticBiomeBase.hotForest;
            case "hotRedwood": return RealisticBiomeBase.hotRedwood;
            case "canyonForest": return RealisticBiomeBase.canyonForest;
            case "mesaPlains": return RealisticBiomeBase.mesaPlains;
            case "desert": return RealisticBiomeBase.desert;
            case "desertMountains": return RealisticBiomeBase.desertMountains;
            case "duneValley": return RealisticBiomeBase.duneValley;
            case "oasis": return RealisticBiomeBase.oasis;
            case "redDesertMountains": return RealisticBiomeBase.redDesertMountains;
            case "redDesertOasis": return RealisticBiomeBase.redDesertOasis;
            case "canyon": return RealisticBiomeBase.canyon;
            case "mesa": return RealisticBiomeBase.mesa;
            case "rainForestHigh": return RealisticBiomeBase.rainForestHigh;
            case "jungleHills": return RealisticBiomeBase.jungleHills;
            case "jungleCanyon": return RealisticBiomeBase.jungleCanyon;
            case "redwoodJungle": return RealisticBiomeBase.redwoodJungle;
            case "coastIce": return RealisticBiomeBase.coastIce;
            case "coastColdSlope": return RealisticBiomeBase.coastColdSlope;
            case "coastColdCliff": return RealisticBiomeBase.coastColdCliff;
            case "coastDunes": return RealisticBiomeBase.coastDunes;
            case "coastMangrove": return RealisticBiomeBase.coastMangrove;
            case "coastOasis": return RealisticBiomeBase.coastOasis;
            default:
                return null;
        }
    }

    private RealisticBiomeBase fallback(TDBiome biome) {
        switch (biome) {
            case WARM_OCEAN:
            case OCEAN:
            case COLD_OCEAN:
            case FROZEN_OCEAN:
                return RealisticBiomeBase.ocean;
            default:
                return RealisticBiomeBase.taigaPlains;
        }
    }
}
