package com.gtnewhorizons.terraindiffusion.world;

import com.gtnewhorizons.terraindiffusion.config.TDConfig;

/**
 * Converts AI elevation (meters) into Minecraft Y, compressed to fit a 0-255 world.
 *
 * <p>GTNH's 1.7.10 overworld is hard-capped at Y=255, so a linear meters-per-block
 * mapping would push realistic peaks far above the build limit. A sqrt profile keeps
 * lowlands vertically expressive while smoothly saturating mountain peaks:
 * Y(m) = 63 + 1.85*sqrt(m) for land, Y(m) = 63 - 0.68*sqrt(-m) for ocean.
 * {@code world.vertical_scale} scales the whole profile.
 */
public final class HeightConverter {

    public static final int SEA_LEVEL = 63;
    public static final int MIN_Y = 1;
    public static final int MAX_Y = 250;

    /** Meters of a 4000m peak reach Y = 63 + 1.85*63.2 = 180; 10000m caps near Y=248. */
    private static final float POS_A = 1.85f;
    private static final float NEG_B = 0.68f;

    private HeightConverter() {
    }

    public static int metersToMinecraftY(float meters) {
        float scale = TDConfig.verticalScale();
        float y;
        if (meters >= 0f) {
            y = SEA_LEVEL + POS_A * scale * (float) Math.sqrt(meters);
        } else {
            y = SEA_LEVEL - NEG_B * scale * (float) Math.sqrt(-meters);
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
