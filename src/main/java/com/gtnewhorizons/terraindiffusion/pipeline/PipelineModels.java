package com.gtnewhorizons.terraindiffusion.pipeline;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Holds the three ONNX models used by WorldPipeline. Loaded once at mod init
 * and shared across pipeline instances. Load runs on a background thread so
 * the game thread is not blocked during startup.
 */
public final class PipelineModels implements AutoCloseable {

    private static final String COARSE_FILE_NAME = "coarse_model.onnx";
    private static final String BASE_FILE_NAME = "base_model.onnx";
    private static final String DECODER_FILE_NAME = "decoder_model.onnx";

    private static volatile PipelineModels INSTANCE;
    private static volatile CountDownLatch loadDone;
    private static volatile boolean loadStarted;
    private static volatile Throwable loadFailure;

    private final OnnxModel coarseModel;
    private final OnnxModel baseModel;
    private final OnnxModel decoderModel;

    /** Starts loading models on a background thread. Returns immediately. */
    public static synchronized void load() {
        if (INSTANCE != null) return;
        if (loadStarted) return;
        loadStarted = true;
        loadFailure = null;
        loadDone = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            try {
                TdLog.info("Loading terrain-diffusion ML models (background)...");
                long start = System.currentTimeMillis();
                INSTANCE = new PipelineModels();
                long elapsed = System.currentTimeMillis() - start;
                TdLog.info("Terrain-diffusion ML models loaded in {} ms", elapsed);
            } catch (Throwable e) {
                loadFailure = e;
                loadStarted = false;
                TdLog.error("Failed to load terrain-diffusion models", e);
            } finally {
                loadDone.countDown();
            }
        }, "terrain-diffusion-models");
        t.setDaemon(true);
        t.start();
    }

    /** Blocks until models are loaded (or load failed). Starts load if not started. */
    public static void awaitLoad() {
        synchronized (PipelineModels.class) {
            if (INSTANCE != null) return;
            if (!loadStarted) load();
        }
        CountDownLatch latch = loadDone;
        if (latch != null) {
            try {
                if (!latch.await(10, TimeUnit.MINUTES)) {
                    throw new RuntimeException("Timed out waiting for terrain-diffusion models");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Interrupted waiting for terrain-diffusion models", e);
            }
        }
        if (INSTANCE == null) {
            Throwable failureCause = loadFailure;
            if (failureCause != null) {
                throw new IllegalStateException("Failed to load terrain-diffusion models", failureCause);
            }
            throw new IllegalStateException("Terrain-diffusion models did not load");
        }
    }

    public static PipelineModels getInstance() {
        return INSTANCE;
    }

    private PipelineModels() {
        ModelPathResolver.ensureAssetsReady();
        TdLog.info("Model assets dir: {}", ModelPathResolver.modelDir());
        logModelFile(COARSE_FILE_NAME);
        logModelFile(BASE_FILE_NAME);
        logModelFile(DECODER_FILE_NAME);
        logModelFile(ModelPathResolver.CONFIG_FILE);
        logModelFile("pipeline_data.json");
        this.coarseModel = new OnnxModel(ModelPathResolver.resolve(COARSE_FILE_NAME), "coarse");
        this.baseModel = new OnnxModel(ModelPathResolver.resolve(BASE_FILE_NAME), "base");
        this.decoderModel = new OnnxModel(ModelPathResolver.resolve(DECODER_FILE_NAME), "decoder");
    }

    private static void logModelFile(String name) {
        try {
            long bytes = java.nio.file.Files.size(ModelPathResolver.resolve(name));
            TdLog.info("Model asset '{}': {} MB", name, String.format("%.1f", bytes / (1024.0 * 1024.0)));
        } catch (Exception e) {
            TdLog.warn("Model asset '{}' missing: {}", name, e.getMessage());
        }
    }

    public OnnxModel getCoarseModel() { return coarseModel; }
    public OnnxModel getBaseModel() { return baseModel; }
    public OnnxModel getDecoderModel() { return decoderModel; }

    @Override
    public synchronized void close() {
        if (INSTANCE != this) return;
        TdLog.info("Closing terrain-diffusion ML models");
        try {
            coarseModel.close();
            baseModel.close();
            decoderModel.close();
        } finally {
            INSTANCE = null;
            loadStarted = false;
            loadFailure = null;
        }
    }
}
