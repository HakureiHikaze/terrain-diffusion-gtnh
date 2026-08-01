package com.gtnewhorizons.terraindiffusion.pipeline;

import com.gtnewhorizons.terraindiffusion.config.TDConfig;

/**
 * Level-aware logger printing to stdout/stderr.
 *
 * <p>GTNH's runtime classpath does not expose slf4j, and bundling it into the mod jar
 * does not work either (LaunchClassLoader parent-delegates the {@code org.slf4j} package).
 * This helper mirrors the slf4j call style ({@code {}} placeholders) without the dependency.
 *
 * <p>Levels: DEBUG (0) &lt; INFO (1) &lt; WARN (2) &lt; ERROR (3). The active level is read
 * from {@code log.level} in the config; the JVM property {@code -Dterrain.diffusion.debug}
 * forces DEBUG level.
 */
public final class TdLog {

    public static final int LEVEL_DEBUG = 0;
    public static final int LEVEL_INFO = 1;
    public static final int LEVEL_WARN = 2;
    public static final int LEVEL_ERROR = 3;

    private static final int ACTIVE_LEVEL;

    static {
        int level = TDConfig.logLevelOrdinal();
        if (System.getProperty("terrain.diffusion.debug") != null) {
            level = LEVEL_DEBUG;
        }
        ACTIVE_LEVEL = level;
    }

    private TdLog() {
    }

    public static void debug(String fmt, Object... args) {
        if (ACTIVE_LEVEL <= LEVEL_DEBUG) {
            out("[DEBUG] ", fmt, args);
        }
    }

    public static void info(String fmt, Object... args) {
        if (ACTIVE_LEVEL <= LEVEL_INFO) {
            out("", fmt, args);
        }
    }

    public static void warn(String fmt, Object... args) {
        if (ACTIVE_LEVEL <= LEVEL_WARN) {
            out("[WARN] ", fmt, args);
        }
    }

    public static void error(String fmt, Object... args) {
        if (ACTIVE_LEVEL <= LEVEL_ERROR) {
            out("[ERROR] ", fmt, args);
        }
    }

    /** Always prints, regardless of level (for fatal problems). */
    public static void severe(String fmt, Object... args) {
        out("[ERROR] ", fmt, args);
    }

    /** Current active level ordinal. */
    public static int getLevel() {
        return ACTIVE_LEVEL;
    }

    private static void out(String prefix, String fmt, Object... args) {
        System.out.println("[TerrainDiffusion] " + prefix + format(fmt, args));
    }

    private static String format(String fmt, Object... args) {
        if (args == null || args.length == 0) {
            return fmt;
        }
        StringBuilder sb = new StringBuilder(fmt.length() + 32);
        int argIndex = 0;
        int last = 0;
        int idx;
        while ((idx = fmt.indexOf("{}", last)) >= 0 && argIndex < args.length) {
            sb.append(fmt, last, idx);
            Object arg = args[argIndex++];
            sb.append(arg == null ? "null" : arg.toString());
            last = idx + 2;
        }
        sb.append(fmt, last, fmt.length());
        for (int i = argIndex; i < args.length; i++) {
            Object arg = args[i];
            if (arg instanceof Throwable) {
                ((Throwable) arg).printStackTrace(System.err);
            } else {
                sb.append(" ").append(arg);
            }
        }
        return sb.toString();
    }
}
