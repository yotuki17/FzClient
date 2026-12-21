package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.config.ColorSetting;
import dev.fzkc.fzhud.mixin.AccessorRenderGlobal;
import dev.fzkc.fzhud.util.OptiFineInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Random;

/**
 * Custom Sky: colours of the sky, the horizon (fog), the sunrise / sunset glow, the clouds and the stars, and the
 * size of the sun and the moon. Done in the game's own sky drawing through small return-value hooks on World
 * (MixinWorldSky) and call redirects in RenderGlobal and EntityRenderer (MixinRenderGlobalSky, MixinEntityRenderer), so there is no extra
 * drawing pass and nothing of ours is worked out again on a world change (OptiFine refills the star buffer then: our
 * star corners are kept and only copied in). Off while OptiFine shaders are on (the pack draws its
 * own sky). A resource pack's OptiFine colour maps still win, because OptiFine reads them after these methods.
 * <p>
 * The values are worked out once per client tick (preset or the user's colours), the hooks only mix numbers.
 */
public final class CustomSky {
    private CustomSky() {}

    private static final Logger LOG = LogManager.getLogger("FzClient");

    /** dayTop, dayHor, nightTop, nightHor, sunset, cloudDay, cloudNight (RGB). */
    private static final int[][] COLORS = {
            null,                                                                    // バニラ (colours unchanged)
            {0x4C8DFF, 0xBFD9FF, 0x070B1C, 0x1A2440, 0xFF8A40, 0xFFFFFF, 0x2A3040}, // 晴天
            {0x5A6FC8, 0xFFC090, 0x140A24, 0x3A1A30, 0xFF7A3C, 0xFFE0C8, 0x40283A}, // 夕焼け
            {0x2A4A9A, 0x8FB0E0, 0x02030A, 0x0A1028, 0xFF7A3A, 0xF0F4FF, 0x1A2030}, // 夜空
            {0x8070E8, 0xE4CCFF, 0x12062A, 0x2A1048, 0xFF6AB4, 0xF4E8FF, 0x30204A}, // 紫
    };
    /** sunset strength %, star brightness %, star count, star size %, sun size %, moon size %. */
    private static final float[][] NUMBERS = {
            {100, 100, 1500, 100, 100, 100},
            {100, 150, 2000, 100, 100, 100},
            {120, 120, 1500, 100, 120, 100},
            {90, 250, 4000, 80, 100, 150},
            {120, 180, 2500, 100, 100, 120},
    };
    public static final int CUSTOM = 5;

    public static final net.minecraft.util.ResourceLocation SUN = new net.minecraft.util.ResourceLocation("textures/environment/sun.png");
    public static final net.minecraft.util.ResourceLocation MOON = new net.minecraft.util.ResourceLocation("textures/environment/moon_phases.png");

    // resolved once per client tick
    private static boolean on;
    private static float strength;
    private static final float[] dayTop = new float[3], dayHor = new float[3], nightTop = new float[3], nightHor = new float[3];
    private static final float[] sunset = new float[3], cloudDay = new float[3], cloudNight = new float[3];
    private static float sunsetPow = 1f, starBright = 1f, sunSize = 1f, moonSize = 1f;
    private static int starCount = 1500;
    private static float starSize = 1f;
    private static World packWorld;
    private static boolean packSky;

    // stars: what the star buffer was last built with ("" = vanilla)
    private static String builtStars = "", wantStars = "";
    private static long lastStarBuild;

    /** Our own array for the sunrise colours (the game's shared one is never changed). */
    private static final float[] SUNSET_OUT = new float[4];

    /** Test counters: each hook that changed something. */
    public static int skyCalls, fogCalls, cloudCalls, starCalls, sunsetCalls, renderStarsCalls, sunMoonCalls, starBuilds, lastStarVertices;
    /** Test: how long the last fill of the star buffer took. */
    public static long lastStarNanos;

    /** Client tick: reads the settings into plain numbers and rebuilds the stars when their settings changed. */
    public static void tick() {
        Minecraft mc = Minecraft.getMinecraft();
        int p = Modules.skyPreset.get();
        on = Modules.customSky.enabled && !OptiFineInfo.isShaders();
        if (p >= 0 && p < CUSTOM) {
            int[] c = COLORS[p];
            float[] n = NUMBERS[p];
            strength = c == null ? 0f : Modules.skyStrength.get() / 100f;
            if (c != null) {
                rgb(c[0], dayTop); rgb(c[1], dayHor); rgb(c[2], nightTop); rgb(c[3], nightHor);
                rgb(c[4], sunset); rgb(c[5], cloudDay); rgb(c[6], cloudNight);
            }
            sunsetPow = n[0] / 100f;
            starBright = n[1] / 100f;
            starCount = (int) n[2];
            starSize = n[3] / 100f;
            sunSize = n[4] / 100f;
            moonSize = n[5] / 100f;
        } else {
            strength = Modules.skyStrength.get() / 100f;
            rgb(Modules.skyDayTop, dayTop); rgb(Modules.skyDayHor, dayHor);
            rgb(Modules.skyNightTop, nightTop); rgb(Modules.skyNightHor, nightHor);
            rgb(Modules.skySunset, sunset);
            rgb(Modules.skyCloudDay, cloudDay); rgb(Modules.skyCloudNight, cloudNight);
            sunsetPow = Modules.skySunsetPow.get() / 100f;
            starBright = Modules.skyStarBright.get() / 100f;
            starCount = Math.round(Modules.skyStarCount.get());
            starSize = Modules.skyStarSize.get() / 100f;
            sunSize = Modules.skySunSize.get() / 100f;
            moonSize = Modules.skyMoonSize.get() / 100f;
        }
        // a resource pack with its own sky layers (OptiFine Custom Sky): asked once per tick, not per frame
        packWorld = mc.theWorld;
        packSky = on && Modules.skyPackWins.get() && mc.theWorld != null && OptiFineInfo.customSkyLayers(mc.theWorld);

        // stars live in one buffer that is built once; build it again only when its settings changed
        wantStars = on && (starCount != 1500 || Math.abs(starSize - 1f) > 1e-3f) ? starCount + "/" + Math.round(starSize * 100) : "";
        if (!wantStars.equals(builtStars) && mc.renderGlobal != null && System.currentTimeMillis() - lastStarBuild > 250) {
            lastStarBuild = System.currentTimeMillis();
            builtStars = wantStars;
            try {
                ((AccessorRenderGlobal) mc.renderGlobal).fzhud$generateStars();
                starBuilds++;
                LOG.info("CustomSky stars rebuilt: " + (wantStars.isEmpty() ? "vanilla" : wantStars));
            } catch (Throwable t) {
                LOG.warn("CustomSky: stars not rebuilt (" + t + ")");
            }
        }
    }

    private static void rgb(int c, float[] out) {
        out[0] = ((c >> 16) & 0xFF) / 255f;
        out[1] = ((c >> 8) & 0xFF) / 255f;
        out[2] = (c & 0xFF) / 255f;
    }

    private static void rgb(ColorSetting s, float[] out) {
        rgb(s.rgb, out);
    }

    /** The custom sky is used for this world now. */
    public static boolean active(World w) {
        if (!on || w == null || !w.isRemote) return false;
        if (Modules.skyOverworld.get() && w.provider.getDimensionId() != 0) return false;
        return !(packSky && w == packWorld);
    }

    /** 1 at day, 0 at night, the same curve the game uses for the sky brightness. */
    private static float day(World w, float pt) {
        float f = MathHelper.cos(w.getCelestialAngle(pt) * (float) Math.PI * 2.0F) * 2.0F + 0.5F;
        return MathHelper.clamp_float(f, 0f, 1f);
    }

    private static final float[] tmp = new float[3];

    private static float[] col(float[] dayC, float[] nightC, float d) {
        tmp[0] = nightC[0] + (dayC[0] - nightC[0]) * d;
        tmp[1] = nightC[1] + (dayC[1] - nightC[1]) * d;
        tmp[2] = nightC[2] + (dayC[2] - nightC[2]) * d;
        return tmp;
    }

    /** Rain, thunder and lightning: greyer and darker, a flash goes towards a pale blue. */
    private static void weather(World w, float pt, float[] c) {
        if (!Modules.skyWeather.get()) return;
        float rain = w.getRainStrength(pt);
        if (rain > 0f) {
            float l = (c[0] * 0.3f + c[1] * 0.59f + c[2] * 0.11f) * 0.6f, k = rain * 0.75f;
            for (int i = 0; i < 3; i++) c[i] = c[i] * (1f - k) + l * k;
        }
        float thunder = w.getThunderStrength(pt);
        if (thunder > 0f) {
            float l = (c[0] * 0.3f + c[1] * 0.59f + c[2] * 0.11f) * 0.2f, k = thunder * 0.75f;
            for (int i = 0; i < 3; i++) c[i] = c[i] * (1f - k) + l * k;
        }
        int bolt = w.getLastLightningBolt();
        if (bolt > 0) {
            float k = MathHelper.clamp_float((bolt - pt) * 0.45f, 0f, 0.45f);
            c[0] = c[0] * (1f - k) + 0.8f * k;
            c[1] = c[1] * (1f - k) + 0.8f * k;
            c[2] = c[2] * (1f - k) + 1.0f * k;
        }
    }

    private static Vec3 blend(Vec3 vanilla, float[] c) {
        float s = strength;
        return new Vec3(vanilla.xCoord + (c[0] - vanilla.xCoord) * s,
                vanilla.yCoord + (c[1] - vanilla.yCoord) * s,
                vanilla.zCoord + (c[2] - vanilla.zCoord) * s);
    }

    // ------------------------------------------------------------------ hooks

    /** Top of the sky dome. */
    public static Vec3 sky(World w, Vec3 vanilla, float pt) {
        if (!active(w) || vanilla == null || strength <= 0f) return null;
        skyCalls++;
        float[] c = col(dayTop, nightTop, day(w, pt));
        weather(w, pt, c);
        return blend(vanilla, c);
    }

    /** Horizon: the fog colour (the game then mixes in the sky, the sunrise, rain, water and so on as usual). */
    public static Vec3 fog(World w, Vec3 vanilla, float pt) {
        if (!active(w) || vanilla == null || strength <= 0f || !Modules.skyFog.get()) return null;
        fogCalls++;
        return blend(vanilla, col(dayHor, nightHor, day(w, pt)));
    }

    public static Vec3 cloud(World w, Vec3 vanilla, float pt) {
        if (!active(w) || vanilla == null || strength <= 0f || !Modules.skyClouds.get()) return null;
        cloudCalls++;
        float[] c = col(cloudDay, cloudNight, day(w, pt));
        weather(w, pt, c);
        return blend(vanilla, c);
    }

    /** Star brightness (0 by day either way). Returns a negative number for "leave it". */
    public static float stars(World w, float vanilla) {
        if (!active(w) || Math.abs(starBright - 1f) < 1e-3f || vanilla <= 0f) return -1f;
        starCalls++;
        return Math.min(1f, vanilla * starBright);
    }

    /** Sunrise / sunset glow (called in place of the game's call); returns the game's own array to leave it. */
    public static float[] sunset(net.minecraft.world.WorldProvider provider, float[] vanilla) {
        if (vanilla == null) return null;
        World w = Minecraft.getMinecraft().theWorld;
        if (w == null || w.provider != provider || !active(w)) return vanilla;
        if (strength <= 0f && Math.abs(sunsetPow - 1f) < 1e-3f) return vanilla;
        sunsetCalls++;
        // vanilla red goes 0.7 (night side) .. 1.0 (day side): deeper and darker towards the night
        float f = MathHelper.clamp_float((vanilla[0] - 0.7f) / 0.3f, 0f, 1f);
        float lum = 0.75f + 0.25f * f, gb = 0.72f + 0.28f * f;
        float s = strength;
        SUNSET_OUT[0] = vanilla[0] + (sunset[0] * lum - vanilla[0]) * s;
        SUNSET_OUT[1] = vanilla[1] + (sunset[1] * lum * gb - vanilla[1]) * s;
        SUNSET_OUT[2] = vanilla[2] + (sunset[2] * lum * gb - vanilla[2]) * s;
        SUNSET_OUT[3] = Math.min(1f, vanilla[3] * sunsetPow);   // over 1 makes the fog mix overshoot into a hard band
        return SUNSET_OUT;
    }

    /** The scale the sky matrix has now for the sun / moon (1 = none). */
    private static float scaleNow = 1f;

    /** Right after the sky binds a texture: the sun and the moon get their size. */
    public static void afterBind(net.minecraft.util.ResourceLocation loc) {
        float want;
        if (SUN.equals(loc)) want = sunSize;
        else if (MOON.equals(loc)) want = moonSize;
        else return;
        sunMoonCalls++;
        if (!active(Minecraft.getMinecraft().theWorld)) want = 1f;
        if (want != scaleNow) {
            float k = want / scaleNow;
            net.minecraft.client.renderer.GlStateManager.scale(k, 1f, k);
            scaleNow = want;
        }
    }

    /** Before the stars: back to the normal size. */
    public static void undoScale() {
        if (scaleNow != 1f) {
            net.minecraft.client.renderer.GlStateManager.scale(1f / scaleNow, 1f, 1f / scaleNow);
            scaleNow = 1f;
        }
    }

    public static void resetScale() {
        scaleNow = 1f;
    }

    /** The star corners last worked out (x, y, z per corner) and for which settings: kept, because OptiFine builds
     *  the star buffer again on every world load, and the sums should not be done again each time. */
    private static float[] starCorners;
    private static String starCornersKey = "";

    /** Our own star field (when count or size differ from the game's). Returns false to let the game build its own. */
    public static boolean buildStars(WorldRenderer wr) {
        String key = wantStars;
        if (key.isEmpty()) return false;
        renderStarsCalls++;
        long t0 = System.nanoTime();
        if (!key.equals(starCornersKey) || starCorners == null) {
            starCorners = starCorners(starCount, starSize);
            starCornersKey = key;
        }
        float[] c = starCorners;
        wr.begin(7, DefaultVertexFormats.POSITION);
        for (int i = 0; i < c.length; i += 3) wr.pos(c[i], c[i + 1], c[i + 2]).endVertex();
        lastStarVertices = wr.getVertexCount();
        lastStarNanos = System.nanoTime() - t0;
        return true;
    }

    private static float[] starCorners(int count, float size) {
        float[] out = new float[count * 12];
        int n = 0;
        Random r = new Random(0x46a5c1L);
        for (int i = 0; i < count; i++) {
            // an even direction on the sphere: three normal numbers, made unit length
            double x = r.nextGaussian(), y = r.nextGaussian(), z = r.nextGaussian();
            double len = Math.sqrt(x * x + y * y + z * z);
            if (len < 1e-4) continue;
            x /= len; y /= len; z /= len;
            // most stars small, a few bigger ones
            double half = (0.15 + r.nextFloat() * r.nextFloat() * 0.14) * size;
            // two directions across the star (both at right angles to the view ray), turned by a random angle
            double ax, ay, az;
            if (Math.abs(y) < 0.9) { ax = -z; ay = 0; az = x; } else { ax = 1; ay = 0; az = 0; }
            double al = Math.sqrt(ax * ax + ay * ay + az * az);
            ax /= al; ay /= al; az /= al;
            double bx = y * az - z * ay, by = z * ax - x * az, bz = x * ay - y * ax;
            double turn = r.nextDouble() * Math.PI * 2.0, cs = Math.cos(turn), sn = Math.sin(turn);
            double ux = (ax * cs + bx * sn) * half, uy = (ay * cs + by * sn) * half, uz = (az * cs + bz * sn) * half;
            double vx = (bx * cs - ax * sn) * half, vy = (by * cs - ay * sn) * half, vz = (bz * cs - az * sn) * half;
            double cx = x * 100.0, cy = y * 100.0, cz = z * 100.0;
            // counter-clockwise as seen from the middle of the sky (u x v points away from the viewer)
            double[] q = {cx - ux - vx, cy - uy - vy, cz - uz - vz, cx - ux + vx, cy - uy + vy, cz - uz + vz,
                    cx + ux + vx, cy + uy + vy, cz + uz + vz, cx + ux - vx, cy + uy - vy, cz + uz - vz};
            for (double d : q) out[n++] = (float) d;
        }
        return n == out.length ? out : java.util.Arrays.copyOf(out, n);
    }

    /** Test helper: what the star buffer is built with now ("" = the game's own). */
    public static String builtStars() {
        return builtStars;
    }
}
