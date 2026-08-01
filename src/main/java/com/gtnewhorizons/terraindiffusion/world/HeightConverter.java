package com.gtnewhorizons.terraindiffusion.world;

import com.gtnewhorizons.terraindiffusion.config.TDConfig;

/**
 * Converts AI elevation (meters) into Minecraft Y, compressed to fit a 0-255 world.
 *
 * <p>GTNH's 1.7.10 overworld is hard-capped at Y=255. To keep lowlands gentle and
 * match the upstream mod's feel (30 m/block at scale 1), elevation below 1800 m maps
 * linearly ({@code y = 63 + m/30}); higher peaks are sqrt-compressed so they never
 * exceed the build limit. Ocean depths use the upstream's sqrt profile
 * ({@code y = 63 - sqrt(|m|+10) + sqrt(10)}), which is gentler near the coast and
 * avoids the cliff-like look a pure sqrt land curve produces.
 *
 * <p>{@code world.vertical_scale} scales the whole deviation-from-sea-level profile.
 */
public final class HeightConverter {

    public static final int SEA_LEVEL = 63;
    public static final int MIN_Y = 1;
    public static final int MAX_Y = 250;

    /** Elevation (m) where the linear lowland mapping switches to sqrt peak compression. */
    private static final float LINEAR_CAP_M = 1800f;
    private static final float LINEAR_M_PER_BLOCK = 30f;
    private static final float PEAK_COEFF = 1.2f;

    private HeightConverter() {
    }

    public static int metersToMinecraftY(float meters) {
        float scale = TDConfig.verticalScale();
        float y;
        if (meters >= 0f) {
            if (meters <= LINEAR_CAP_M) {
                y = SEA_LEVEL + scale * meters / LINEAR_M_PER_BLOCK;
            } else {
                y = SEA_LEVEL + scale * LINEAR_CAP_M / LINEAR_M_PER_BLOCK
                        + scale * (float) Math.sqrt((meters - LINEAR_CAP_M) * PEAK_COEFF);
            }
        } else {
            // Upstream ocean profile: gentle near sea level, no infinite slope.
            float m = -meters;
            y = SEA_LEVEL + scale * (-(float) Math.sqrt(m + 10f) + (float) Math.sqrt(10f));
        }
        return clamp((int) Math.floor(y));
    }

    /** Max generated Y for the configured profile; used to bound chunk column heights. */
    public static int getMaxGeneratedY() {
        return MAX_Y;
    }

    private static int clamp(int y) {
        return Math.max(MIN_Y, Math.min(MAX_Y, y));
    }
}
