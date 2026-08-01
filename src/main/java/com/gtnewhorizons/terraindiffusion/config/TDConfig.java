package com.gtnewhorizons.terraindiffusion.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import cpw.mods.fml.common.Loader;

/**
 * Flat properties config, kept close to the upstream mod's layout.
 *
 * <p>Reads {@code config/terrain-diffusion.properties}; ships defaults as a
 * classpath resource with the same name. Models are read from a fixed local
 * directory (no download / hash validation).
 */
public final class TDConfig {

    public static final String FILE_NAME = "terrain-diffusion.properties";

    private static final String RESOURCE_PATH = "/" + FILE_NAME;

    private static final Properties PROPERTIES = new Properties();

    static {
        loadDefaults();
        Path configPath = resolveConfigPath();
        if (configPath != null) {
            loadOverrides(configPath);
        }
    }

    private TDConfig() {
    }

    /** Inference device: "cpu", "gpu" or "auto" (try GPU then fall back to CPU). */
    public static String inferenceDevice() {
        return readString("inference.device", "auto");
    }

    /** Logging level: DEBUG, INFO, WARN or ERROR (case-insensitive). Default INFO. */
    public static String logLevel() {
        return readString("log.level", "INFO").toUpperCase();
    }

    /** Level ordinal used by TdLog: 0=DEBUG, 1=INFO, 2=WARN, 3=ERROR. */
    public static int logLevelOrdinal() {
        String level = logLevel();
        switch (level) {
            case "DEBUG":
                return 0;
            case "INFO":
                return 1;
            case "WARN":
            case "WARNING":
                return 2;
            case "ERROR":
            case "SEVERE":
                return 3;
            default:
                return 1;
        }
    }

    /** True when per-chunk debug terrain stats should be logged. */
    public static boolean debugTerrain() {
        return logLevelOrdinal() <= 0 || readBoolean("log.terrain_stats", false);
    }

    /** Offload inactive models from VRAM between pipeline stages. */
    public static boolean offloadModels() {
        return readBoolean("inference.offload_models", true);
    }

    /** Directory holding the model assets (coarse/base/decoder .onnx + world_pipeline_config.json). */
    public static Path modelDir() {
        String configured = PROPERTIES.getProperty("model.dir");
        if (configured != null && !configured.trim().isEmpty()) {
            return Loader.instance().getConfigDir().toPath().resolve(configured.trim());
        }
        // Config dir is <gameDir>/config, so its parent is the game directory (works on both sides).
        return Loader.instance().getConfigDir().getParentFile().toPath().resolve("terrain-diffusion-models");
    }

    /** Region side length in blocks. Must be a positive power of two (128, 256, 512, ...). */
    public static int tileSize() {
        int configured = readInt("tile_size", 256);
        if (configured <= 0 || (configured & (configured - 1)) != 0) {
            System.err.println("[TerrainDiffusion] invalid tile_size: " + configured + ", using 256");
            return 256;
        }
        return configured;
    }

    /** Vertical exaggeration of the AI elevation profile. 1.0 = defaults. */
    public static float verticalScale() {
        float v = readFloat("world.vertical_scale", 1.0f);
        if (v <= 0f) {
            System.err.println("[TerrainDiffusion] invalid world.vertical_scale: " + v + ", using 1.0");
            return 1.0f;
        }
        return v;
    }

    /** Whether to activate the RWG AI bridge on world load. */
    public static boolean rwgEnabled() {
        return readBoolean("rwg.enabled", true);
    }

    /** Initial coarse-pixel region size for the spawn land search. */
    public static int spawnSearchInitialSize() {
        return readInt("spawn_search.initial_size", 16);
    }

    /** Maximum coarse-pixel region size for the spawn land search. */
    public static int spawnSearchMaxSize() {
        return readInt("spawn_search.max_size", 128);
    }

    /** Per-biome spawn validation toggle (defaults to true). */
    public static boolean validateModel() {
        return readBoolean("validate_model", true);
    }

    /** Raw property lookup (used by the biome mapping table, keys like {@code biome.PLAINS}). */
    public static String getProperty(String key, String defaultValue) {
        return readString(key, defaultValue);
    }

    private static void loadDefaults() {
        try (InputStream in = TDConfig.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in != null) {
                PROPERTIES.load(in);
                return;
            }
        } catch (IOException e) {
            System.err.println("[TerrainDiffusion] failed to load default config resource: " + e.getMessage());
        }
        PROPERTIES.setProperty("inference.device", "auto");
        PROPERTIES.setProperty("rwg.enabled", "true");
        PROPERTIES.setProperty("tile_size", "256");
        PROPERTIES.setProperty("world.vertical_scale", "1.0");
    }

    private static Path resolveConfigPath() {
        try {
            return Loader.instance().getConfigDir().toPath().resolve(FILE_NAME);
        } catch (RuntimeException e) {
            System.err.println("[TerrainDiffusion] config dir unavailable: " + e.getMessage());
            return null;
        }
    }

    private static void loadOverrides(Path configPath) {
        try {
            Files.createDirectories(configPath.getParent());
            if (Files.exists(configPath)) {
                try (InputStream in = Files.newInputStream(configPath)) {
                    Properties overrides = new Properties();
                    overrides.load(in);
                    PROPERTIES.putAll(overrides);
                }
            } else {
                writeConfig(configPath);
            }
        } catch (IOException e) {
            System.err.println("[TerrainDiffusion] failed to read config file: " + e.getMessage());
        }
    }

    private static void writeConfig(Path configPath) {
        try (InputStream defaultStream = TDConfig.class.getResourceAsStream(RESOURCE_PATH)) {
            if (defaultStream != null) {
                try (OutputStream out = Files.newOutputStream(configPath)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = defaultStream.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
                return;
            }
        } catch (IOException e) {
            System.err.println("[TerrainDiffusion] failed to write default config: " + e.getMessage());
        }
    }

    private static String readString(String key, String defaultValue) {
        String value = PROPERTIES.getProperty(key);
        return value != null ? value.trim() : defaultValue;
    }

    private static boolean readBoolean(String key, boolean defaultValue) {
        String value = PROPERTIES.getProperty(key);
        return value != null ? Boolean.parseBoolean(value.trim()) : defaultValue;
    }

    private static int readInt(String key, int defaultValue) {
        String value = PROPERTIES.getProperty(key);
        if (value == null) return defaultValue;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            System.err.println("[TerrainDiffusion] invalid int for " + key + ": " + value);
            return defaultValue;
        }
    }

    private static float readFloat(String key, float defaultValue) {
        String value = PROPERTIES.getProperty(key);
        if (value == null) return defaultValue;
        try {
            return Float.parseFloat(value.trim());
        } catch (NumberFormatException e) {
            System.err.println("[TerrainDiffusion] invalid float for " + key + ": " + value);
            return defaultValue;
        }
    }
}
