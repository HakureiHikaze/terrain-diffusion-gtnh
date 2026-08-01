package com.gtnewhorizons.terraindiffusion.pipeline;

/**
 * Minimal logger that prints to stdout/stderr.
 *
 * <p>GTNH's runtime classpath does not expose slf4j, and bundling it into the mod jar
 * does not work either (LaunchClassLoader parent-delegates the {@code org.slf4j} package).
 * This helper mirrors the slf4j call style ({@code {}} placeholders) without the dependency.
 */
public final class TdLog {

    private static final boolean DEBUG = System.getProperty("terrain.diffusion.debug") != null;

    private TdLog() {
    }

    public static void info(String fmt, Object... args) {
        System.out.println("[TerrainDiffusion] " + format(fmt, args));
    }

    public static void warn(String fmt, Object... args) {
        System.out.println("[TerrainDiffusion][WARN] " + format(fmt, args));
    }

    public static void error(String fmt, Object... args) {
        System.out.println("[TerrainDiffusion][ERROR] " + format(fmt, args));
    }

    public static void debug(String fmt, Object... args) {
        if (DEBUG) {
            System.out.println("[TerrainDiffusion][DEBUG] " + format(fmt, args));
        }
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
