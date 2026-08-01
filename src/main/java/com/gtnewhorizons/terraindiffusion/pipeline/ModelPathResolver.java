package com.gtnewhorizons.terraindiffusion.pipeline;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.gtnewhorizons.terraindiffusion.config.TDConfig;

/**
 * Resolves model asset paths from a fixed local directory.
 *
 * <p>Deliberately no download / SHA-256 validation: the player places the model
 * files in the configured directory themselves (default:
 * {@code <gameDir>/terrain-diffusion-models}).
 */
public final class ModelPathResolver {

    public static final String CONFIG_FILE = "world_pipeline_config.json";
    public static final String COARSE_MODEL = "coarse_model.onnx";
    public static final String BASE_MODEL = "base_model.onnx";
    public static final String DECODER_MODEL = "decoder_model.onnx";

    private ModelPathResolver() {
    }

    /** Directory holding all model assets. */
    public static Path modelDir() {
        return TDConfig.modelDir();
    }

    /** Absolute path of an asset inside the model directory. */
    public static Path resolve(String fileName) {
        return modelDir().resolve(fileName);
    }

    /**
     * Checks that all required assets are present. Throws {@link IllegalStateException}
     * with a helpful message listing what is missing.
     */
    public static void ensureAssetsReady() {
        Path dir = modelDir();
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new IllegalStateException("[TerrainDiffusion] cannot create model directory " + dir, e);
        }

        String[] required = { CONFIG_FILE, COARSE_MODEL, BASE_MODEL, DECODER_MODEL };
        for (String file : required) {
            if (!Files.exists(dir.resolve(file))) {
                throw new IllegalStateException("[TerrainDiffusion] missing model asset '" + file
                        + "' in " + dir + ". Download the terrain-diffusion-30m-onnx model files into this"
                        + " directory (see the mod README).");
            }
        }
    }
}
