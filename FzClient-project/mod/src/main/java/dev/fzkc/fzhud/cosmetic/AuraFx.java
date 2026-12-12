package dev.fzkc.fzhud.cosmetic;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Auras: FzClient's own little particles (hearts, flames, sparkles...) drawn as crisp pixel sprites after the world.
 * They do not go through Minecraft's particle system, so shader packs, the particle setting and other mods
 * cannot hide or darken them: they always look the same, at full brightness.
 * The same emitter also feeds the 2D preview on the Cosmetics screen.
 */
public final class AuraFx {
    static final ResourceLocation ATLAS = new ResourceLocation("fzclient", "textures/cosmetics/aura.png");
    static final int HEART = 0, DOT = 1, SPARK = 2, NOTE = 3, SNOW = 4, FLAME = 5, PETAL = 6, STAR = 7,
            ORB = 13, PUFF = 14, DROP = 15, CRIT = 18, CONFETTI = 19, SMOKE = 20;
    /** Cells in the atlas (one row of 16x16 sprites; not all are used yet). */
    public static final int CELLS = 32;
    /** The rune glyphs: cells 8..12, then 16..17. */
    private static final int[] RUNE = {8, 9, 10, 11, 12, 16, 17};
    /** Alpha modes: fade in and out at the ends, always fully there (made again every tick), or fading all along. */
    static final byte NORMAL = 0, STEADY = 1, FADE = 2;
    private static final int MAX = 900;

    /** One sprite. Positions are in blocks (world space, or relative to the feet in the preview). */
    public static final class P {
        double x, y, z, px, py, pz, vx, vy, vz;
        int age, life, sprite, color;
        float size, sway;
        boolean add;
        // optional extras (0 = off): growth over the life, velocity kept each tick, gravity, up-and-down bob,
        // turning around (ox, oz) by spin radians a tick, a second colour to pulse towards (0 = no pulse, so pure
        // black cannot be a pulse target), alpha mode and cap
        // tilt2d: in the flat 2D preview, how much of z shows as height (so a ring on the ground reads as a ring)
        float grow, drag, grav, bob, spin, tilt2d;
        double ox, oz;
        int color2, maxA = 255;
        byte mode;

        P(double x, double y, double z, double vx, double vy, double vz, int life, float size, int color, int sprite, boolean add) {
            this.x = this.px = x;
            this.y = this.py = y;
            this.z = this.pz = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.life = life;
            this.size = size;
            this.color = color;
            this.sprite = sprite;
            this.add = add;
        }
    }

    private static final List<P> world = new ArrayList<P>();
    private static int tick;

    public AuraFx() {}

    // ------------------------------------------------------------------ emitting

    private static int hue(float h) {
        return java.awt.Color.HSBtoRGB(h, 0.85f, 1f) & 0xFFFFFF;
    }

    private static final int[] FIRE = {0xFFE066, 0xFFA63C, 0xFF6A2A};

    /** One tick of an aura around the feet at (x, y, z). Crisp pixel sprites, like Minecraft's own particles. */
    public static void emit(List<P> out, String aura, double x, double y, double z, int t, Random r) {
        emit(out, aura, x, y, z, x, y, z, t, r);
    }

    /** A sprite that stays with the player: lives one tick and moves from where the feet were (lx, ly, lz) to where they are. */
    private static P stuck(List<P> out, double x, double y, double z, double lx, double ly, double lz,
                           double ox, double oy, double oz, double pox, double poy, double poz, float size, int color, int sprite, boolean add) {
        P p = new P(x + ox, y + oy, z + oz, 0, 0, 0, 1, size, color, sprite, add);
        p.px = lx + pox;
        p.py = ly + poy;
        p.pz = lz + poz;
        p.mode = STEADY;
        out.add(p);
        return p;
    }

    private static final int[][] TOTEM = {{0x5CF06A, 0x9CFF5A, 0x3EE65A}, {0xFFE04A, 0xF5C02E, 0xFFF08A}};
    private static final int[] CRIT_COLS = {0xFFF6C8, 0xFFFFFF, 0xFFE08A}, CRIT_MAGIC = {0x6FA8FF, 0xA8CCFF};
    private static final int[] XP_COLS = {0xD6FF3C, 0xB0FF3A, 0xEFFF5A};
    private static final int[] SMOKE_LIGHT = {0xA8A8AE, 0xBEBEC4}, SMOKE_DARK = {0x48484E, 0x5A5A60};
    private static final int[] ENCHANT_PALE = {0xE6DCFF, 0xC9B4FF}, ENCHANT_PURPLE = {0xA77CFF, 0x8A5CFF};
    /** The rain cloud: puffs {x, y, z, size, colour}, the darker underside first so the light top covers it. */
    private static final double[][] CLOUD = {
            {0, -.06, 0, .2, 0x9AA0AA}, {-.21, -.03, .05, .15, 0xA6ACB5}, {.21, -.03, -.05, .15, 0xA6ACB5},
            {.05, -.04, .19, .14, 0xA6ACB5}, {-.05, -.04, -.19, .14, 0xA6ACB5},
            {-.11, .07, 0, .16, 0xE2E6EC}, {.12, .08, .04, .15, 0xEDF0F4}, {0, .13, -.07, .13, 0xF7F9FB}};

    /** Same, also knowing where the feet were one tick ago (for sprites that stay with the player). */
    public static void emit(List<P> out, String aura, double x, double y, double z, double lx, double ly, double lz, int t, Random r) {
        if ("enchant".equals(aura)) {
            // runes like an enchanting table's: they appear around you and drift in towards you, fading
            if (r.nextInt(3) != 0) {
                double a = r.nextDouble() * Math.PI * 2, d = 1.0 + r.nextDouble() * .4, h = .2 + r.nextDouble() * 1.7;
                int life = 28 + r.nextInt(10);
                double in = (d - .3) / life;
                // pale lavender with a good share of purple, so they still read against a bright daytime sky
                int c = r.nextInt(3) == 0 ? ENCHANT_PURPLE[r.nextInt(2)] : ENCHANT_PALE[r.nextInt(2)];
                P p = new P(x + Math.cos(a) * d, y + h, z + Math.sin(a) * d, -Math.cos(a) * in, -.008, -Math.sin(a) * in,
                        life, .085f, c, RUNE[r.nextInt(RUNE.length)], false);
                p.mode = FADE;
                out.add(p);
            }
            return;
        }
        if ("runes".equals(aura)) {
            // a circle of runes at your feet, slowly turning
            double w = .035, R = .8;
            int n = 8;
            for (int k = 0; k < n * 2; k++) {
                double a = t * w + k * Math.PI / n, b = a - w;
                boolean rune = k % 2 == 0;
                stuck(out, x, y, z, lx, ly, lz, Math.cos(a) * R, .1, Math.sin(a) * R, Math.cos(b) * R, .1, Math.sin(b) * R,
                        rune ? .09f : .045f, rune ? (k % 4 == 0 ? 0x5CF2E6 : 0x9CFFF4) : 0x3FD8CE, rune ? RUNE[(k / 2) % RUNE.length] : DOT, false)
                        .tilt2d = .3f;
            }
            // an inner ring of small dots turning the other way, so it reads as a drawn circle
            double ri = .55;
            for (int k = 0; k < 10; k++) {
                double a = -t * w + k * Math.PI / 5, b = a + w;
                stuck(out, x, y, z, lx, ly, lz, Math.cos(a) * ri, .1, Math.sin(a) * ri, Math.cos(b) * ri, .1, Math.sin(b) * ri,
                        .035f, 0x3FD8CE, DOT, false).tilt2d = .3f;
            }
            if (t % 3 == 0) {
                double a = r.nextDouble() * Math.PI * 2;
                out.add(new P(x + Math.cos(a) * R, y + .15, z + Math.sin(a) * R, 0, .03 + r.nextDouble() * .015, 0,
                        22, .06f, r.nextBoolean() ? 0x6FF5E6 : 0xCFFFFA, SPARK, true));
            }
            return;
        }
        if ("crit".equals(aura)) {
            // critical-hit stars bursting from your chest in quick puffs, then slowing and dropping
            int k = t % 20;
            if (k == 0 || k == 4) {
                int n = k == 0 ? 9 : 5;
                for (int i = 0; i < n; i++) {
                    double a = r.nextDouble() * Math.PI * 2, sp = .07 + r.nextDouble() * .07;
                    int c = r.nextInt(4) == 0 ? CRIT_MAGIC[r.nextInt(2)] : CRIT_COLS[r.nextInt(3)];
                    P p = new P(x + Math.cos(a) * .25, y + 1.2 + r.nextDouble() * .45, z + Math.sin(a) * .25,
                            Math.cos(a) * sp, -.02 + r.nextDouble() * .1, Math.sin(a) * sp, 16 + r.nextInt(8),
                            .07f + r.nextFloat() * .03f, c, CRIT, false);
                    p.drag = .82f;
                    p.grav = .006f;
                    out.add(p);
                }
            }
            return;
        }
        if ("xp".equals(aura)) {
            // experience orbs bobbing up around you, pulsing between green and yellow
            if (t % 3 == 0) {
                double a = r.nextDouble() * Math.PI * 2, d = .45 + r.nextDouble() * .4;
                P p = new P(x + Math.cos(a) * d, y + .1 + r.nextDouble() * 1.4, z + Math.sin(a) * d, 0, .012, 0,
                        46, .065f + r.nextFloat() * .02f, XP_COLS[r.nextInt(XP_COLS.length)], ORB, false);
                p.color2 = 0x58E62E;
                p.bob = .025f;   // about .1 block up and down
                out.add(p);
            }
            return;
        }
        if ("totem".equals(aura)) {
            // green and yellow confetti spiralling up around you, with a burst now and then.
            // (each piece turns around the spot where it was made, so when you walk the spiral trails a little behind)
            for (int k = 0; k < 2; k++) {
                double a = t * .25 + k * Math.PI + r.nextDouble() * .3, d = .55 + r.nextDouble() * .12;
                P p = new P(x + Math.cos(a) * d, y + .05, z + Math.sin(a) * d, 0, .05 + r.nextDouble() * .02, 0,
                        30, .13f + r.nextFloat() * .04f, TOTEM[k][r.nextInt(3)], CONFETTI, false);
                p.spin = .2f;
                p.ox = x;
                p.oz = z;
                out.add(p);
            }
            if (t % 80 == 0) {
                for (int i = 0; i < 18; i++) {
                    double a = r.nextDouble() * Math.PI * 2, sp = .06 + r.nextDouble() * .08;
                    P p = new P(x, y + 1.1, z, Math.cos(a) * sp, .05 + r.nextDouble() * .12, Math.sin(a) * sp,
                            30 + r.nextInt(12), .13f + r.nextFloat() * .04f, TOTEM[i % 2][r.nextInt(3)], CONFETTI, false);
                    p.drag = .9f;
                    p.grav = .006f;
                    p.sway = .01f;
                    out.add(p);
                }
            }
            return;
        }
        if ("raincloud".equals(aura)) {
            // a little cloud over your head, raining on you
            double h = 2.45 + Math.sin(t * .07) * .03, ph = 2.45 + Math.sin((t - 1) * .07) * .03;
            for (double[] c : CLOUD) {
                stuck(out, x, y, z, lx, ly, lz, c[0], h + c[1], c[2], c[0], ph + c[1], c[2], (float) c[3], (int) c[4], PUFF, false);
            }
            for (int k = 0; k < 2; k++) {   // spread wide enough that many fall beside the head, not only into it
                out.add(new P(x + (r.nextDouble() - .5) * .8, y + h - .12, z + (r.nextDouble() - .5) * .8, 0, -.13, 0,
                        17, .1f, r.nextBoolean() ? 0xB0D8FF : 0xE6F3FF, DROP, false));
            }
            if (r.nextInt(70) == 0) {
                double dx = (r.nextDouble() - .5) * .3, dz = (r.nextDouble() - .5) * .3;
                for (int k = 0; k < 4; k++) {
                    out.add(new P(x + dx + (k % 2 == 0 ? .04 : -.04), y + h - .15 - k * .1, z + dz, 0, 0, 0,
                            5, .07f, k % 2 == 0 ? 0xFFF27A : 0xFFFFFF, SPARK, true));
                }
            }
            return;
        }
        if ("smoke".equals(aura)) {
            // soft dark smoke rising and spreading, now and then an ember
            if (t % 2 == 0) {
                // outside the body (which would hide it), light and dark puffs in turn so it reads on any background,
                // spreading out a little and growing as it rises
                int[] cols = (t / 2) % 2 == 0 ? SMOKE_LIGHT : SMOKE_DARK;
                double a = r.nextDouble() * Math.PI * 2, d = .45 + r.nextDouble() * .3;
                P p = new P(x + Math.cos(a) * d, y + .1 + r.nextDouble() * .5, z + Math.sin(a) * d,
                        Math.cos(a) * .006, .028 + r.nextDouble() * .012, Math.sin(a) * .006,
                        44, .1f + r.nextFloat() * .04f, cols[r.nextInt(2)], SMOKE, false);
                p.sway = .006f;
                p.grow = 1.3f;
                p.mode = FADE;
                p.maxA = 235;
                out.add(p);
            }
            if (t % 5 == 0) {
                double a = r.nextDouble() * Math.PI * 2, d = .4 + r.nextDouble() * .25;
                P p = new P(x + Math.cos(a) * d, y + .15 + r.nextDouble() * .3, z + Math.sin(a) * d, 0, .045, 0,
                        26, .06f, FIRE[r.nextInt(FIRE.length)], DOT, true);
                p.sway = .01f;
                out.add(p);
            }
            return;
        }
        if ("hearts".equals(aura)) {
            if (t % 7 == 0) out.add(new P(x + (r.nextDouble() - .5) * .7, y + 1.75 + r.nextDouble() * .25, z + (r.nextDouble() - .5) * .7,
                    0, .022, 0, 26, .17f, 0xFF4F7E, HEART, false));
        } else if ("flame".equals(aura)) {
            double a = t * .35;
            out.add(new P(x + Math.cos(a) * .45, y + .05, z + Math.sin(a) * .45, 0, .03 + r.nextDouble() * .01, 0,
                    14, .13f, FIRE[r.nextInt(FIRE.length)], FLAME, false));
            if (t % 3 == 0) out.add(new P(x + (r.nextDouble() - .5) * .9, y + .1, z + (r.nextDouble() - .5) * .9, 0, .05, 0,
                    18, .05f, 0xFF7A2A, DOT, false));
        } else if ("magic".equals(aura)) {
            if (t % 2 == 0) {
                double a = r.nextDouble() * Math.PI * 2, d = .25 + r.nextDouble() * .3;
                int[] cols = {0xB07CFF, 0x5CE1E6, 0xFFFFFF};
                out.add(new P(x + Math.cos(a) * d, y + .2 + r.nextDouble() * 1.7, z + Math.sin(a) * d,
                        0, .006, 0, 20, .11f, cols[r.nextInt(cols.length)], SPARK, false));
            }
        } else if ("notes".equals(aura)) {
            if (t % 8 == 0) {
                P p = new P(x + (r.nextDouble() - .5) * .8, y + 2.0, z + (r.nextDouble() - .5) * .8, 0, .02, 0,
                        34, .16f, hue(r.nextInt(12) / 12f), NOTE, false);
                p.sway = .01f;
                out.add(p);
            }
        } else if ("snow".equals(aura)) {
            if (t % 3 == 0) {
                P p = new P(x + (r.nextDouble() - .5) * 1.5, y + 2.3, z + (r.nextDouble() - .5) * 1.5, 0, -.022, 0,
                        50, .09f, 0xEEF6FF, SNOW, false);
                p.sway = .005f;
                out.add(p);
            }
        } else if ("stars".equals(aura)) {
            // little stars circling the head
            if (t % 2 == 0) {
                double a = t * .18 + (t % 4 == 0 ? Math.PI : 0);
                int[] cols = {0xFFE36B, 0xFFF6C2, 0xFFC93C};
                out.add(new P(x + Math.cos(a) * .5, y + 1.95 + Math.sin(t * .11) * .08, z + Math.sin(a) * .5, 0, .002, 0,
                        16, .1f, cols[r.nextInt(cols.length)], STAR, false));
            }
        } else if ("petals".equals(aura)) {
            if (t % 4 == 0) {
                int[] cols = {0xFFB7D5, 0xFF8FBF, 0xFFE3EE};
                P p = new P(x + (r.nextDouble() - .5) * 1.4, y + 2.2, z + (r.nextDouble() - .5) * 1.4, 0, -.018, 0,
                        60, .1f, cols[r.nextInt(cols.length)], PETAL, false);
                p.sway = .012f;
                out.add(p);
            }
        } else if ("bubbles".equals(aura)) {
            if (t % 3 == 0) {
                P p = new P(x + (r.nextDouble() - .5) * .9, y + .1, z + (r.nextDouble() - .5) * .9, 0, .028 + r.nextDouble() * .01, 0,
                        40, .05f + r.nextFloat() * .04f, r.nextBoolean() ? 0x9FE6FF : 0xD8F6FF, DOT, false);
                p.sway = .008f;
                out.add(p);
            }
        } else if ("souls".equals(aura)) {
            // blue soul fire spiralling up
            double a = t * .4;
            double h = (t * .05) % 1.9;
            int[] cols = {0x63E6FF, 0x2FB8FF, 0xB8F4FF};
            out.add(new P(x + Math.cos(a) * .45, y + h, z + Math.sin(a) * .45, 0, .01, 0,
                    16, .1f, cols[r.nextInt(cols.length)], FLAME, false));
            out.add(new P(x + Math.cos(a + Math.PI) * .45, y + h, z + Math.sin(a + Math.PI) * .45, 0, .01, 0,
                    16, .1f, cols[r.nextInt(cols.length)], FLAME, false));
        } else if ("ender".equals(aura)) {
            // purple sparks drawn in toward you from all around, like an End portal
            if (t % 2 == 0) {
                double a = r.nextDouble() * Math.PI * 2, d = .9 + r.nextDouble() * .3, h = r.nextDouble() * 1.8;
                int[] cols = {0xC27BFF, 0x8A3CFF, 0xE8C8FF};
                out.add(new P(x + Math.cos(a) * d, y + h, z + Math.sin(a) * d, -Math.cos(a) * d / 22, .004, -Math.sin(a) * d / 22,
                        20, .09f, cols[r.nextInt(cols.length)], SPARK, true));
            }
        } else if ("fireflies".equals(aura)) {
            // glowing dots drifting slowly around you
            if (t % 5 == 0) {
                double a = r.nextDouble() * Math.PI * 2, d = .4 + r.nextDouble() * .7;
                P p = new P(x + Math.cos(a) * d, y + .3 + r.nextDouble() * 1.6, z + Math.sin(a) * d,
                        (r.nextDouble() - .5) * .02, (r.nextDouble() - .5) * .01, (r.nextDouble() - .5) * .02,
                        45, .06f, r.nextBoolean() ? 0xD8FF6A : 0xFFE36B, DOT, true);
                p.sway = .006f;
                out.add(p);
            }
        } else if ("leaves".equals(aura)) {
            // autumn leaves falling around you
            if (t % 4 == 0) {
                int[] cols = {0xE0782A, 0xC9461E, 0xE8B33A, 0x8DB33A};
                P p = new P(x + (r.nextDouble() - .5) * 1.5, y + 2.3, z + (r.nextDouble() - .5) * 1.5, 0, -.02, 0,
                        60, .11f, cols[r.nextInt(cols.length)], PETAL, false);
                p.sway = .016f;
                out.add(p);
            }
        } else if ("electric".equals(aura)) {
            // short electric crackles on the body
            if (t % 3 == 0) {
                double a = r.nextDouble() * Math.PI * 2, h = .2 + r.nextDouble() * 1.6;
                double dx = (r.nextDouble() - .5) * .12, dy = (r.nextDouble() - .5) * .16, dz = (r.nextDouble() - .5) * .12;
                for (int k = 0; k < 4; k++) {
                    out.add(new P(x + Math.cos(a) * .38 + dx * k, y + h + dy * k, z + Math.sin(a) * .38 + dz * k, 0, 0, 0,
                            4 + k, .07f, k % 2 == 0 ? 0x7FE8FF : 0xFFFFFF, SPARK, true));
                }
            }
        } else if ("galaxy".equals(aura)) {
            // two rings of stars turning around the waist, opposite ways
            if (t % 2 == 0) {
                int[] cols = {0x8A7CFF, 0x5CC8FF, 0xFF8AE0, 0xFFFFFF};
                double a = t * .16;
                out.add(new P(x + Math.cos(a) * .7, y + .95 + Math.sin(a * 2) * .1, z + Math.sin(a) * .7, 0, 0, 0,
                        22, .08f, cols[r.nextInt(cols.length)], STAR, true));
                out.add(new P(x + Math.cos(-a + 1) * .55, y + 1.25, z + Math.sin(-a + 1) * .55, 0, 0, 0,
                        18, .05f, cols[r.nextInt(cols.length)], DOT, true));
            }
        } else if ("love".equals(aura)) {
            // hearts circling you
            if (t % 3 == 0) {
                double a = t * .14;
                out.add(new P(x + Math.cos(a) * .6, y + 1.1 + Math.sin(t * .07) * .25, z + Math.sin(a) * .6, 0, .004, 0,
                        24, .12f, t % 2 == 0 ? 0xFF4F7E : 0xFF8FB5, HEART, false));
            }
        } else if ("shadow".equals(aura)) {
            // dark smoke rising from your feet
            if (t % 2 == 0) {
                int[] cols = {0x1A1024, 0x2D1B3D, 0x47305C};
                P p = new P(x + (r.nextDouble() - .5) * .8, y + .05, z + (r.nextDouble() - .5) * .8, 0, .025 + r.nextDouble() * .01, 0,
                        34, .09f + r.nextFloat() * .05f, cols[r.nextInt(cols.length)], DOT, false);
                p.sway = .006f;
                out.add(p);
            }
        } else if ("emerald".equals(aura)) {
            // green sparkles rising in a ring
            if (t % 2 == 0) {
                double a = t * .5 + r.nextDouble();
                int[] cols = {0x3CFF7A, 0x9CFFB8, 0x17C95A};
                out.add(new P(x + Math.cos(a) * .5, y + .1, z + Math.sin(a) * .5, 0, .045, 0,
                        30, .09f, cols[r.nextInt(cols.length)], SPARK, false));
            }
        } else if ("twinkle".equals(aura)) {
            // pink and violet stars blinking on and off all around you
            if (t % 2 == 0) {
                double a = r.nextDouble() * Math.PI * 2, d = .35 + r.nextDouble() * .45;
                int[] cols = {0xE07CF0, 0xC9A6FF, 0xFFD6F6};
                out.add(new P(x + Math.cos(a) * d, y + .15 + r.nextDouble() * 1.9, z + Math.sin(a) * d, 0, 0, 0,
                        14, .07f + r.nextFloat() * .06f, cols[r.nextInt(cols.length)], STAR, true));
            }
        } else if ("blizzard".equals(aura)) {
            // snow whirling up around you
            for (int k = 0; k < 2; k++) {
                double a = t * .45 + k * Math.PI + r.nextDouble() * .4, h = (t * .06 + k * .9) % 2.1;
                P p = new P(x + Math.cos(a) * .6, y + h, z + Math.sin(a) * .6, -Math.sin(a) * .03, .012, Math.cos(a) * .03,
                        24, .06f + r.nextFloat() * .03f, r.nextBoolean() ? 0xFFFFFF : 0xCFEFFF, SNOW, false);
                out.add(p);
            }
        } else if ("sakura".equals(aura)) {
            // cherry petals swirling around you as they fall
            if (t % 2 == 0) {
                double a = t * .22 + r.nextDouble() * .5;
                int[] cols = {0xFFB7D5, 0xFF9EC8, 0xFFE3EE};
                P p = new P(x + Math.cos(a) * .75, y + 2.2, z + Math.sin(a) * .75, -Math.sin(a) * .02, -.02, Math.cos(a) * .02,
                        70, .09f, cols[r.nextInt(cols.length)], PETAL, false);
                p.sway = .01f;
                out.add(p);
            }
        } else if ("lava".equals(aura)) {
            // embers bubbling up from your feet and dropping back
            if (t % 2 == 0) {
                double a = r.nextDouble() * Math.PI * 2, d = r.nextDouble() * .5;
                out.add(new P(x + Math.cos(a) * d, y + .05, z + Math.sin(a) * d, (r.nextDouble() - .5) * .02, .07 + r.nextDouble() * .03,
                        (r.nextDouble() - .5) * .02, 26, .06f + r.nextFloat() * .04f, FIRE[r.nextInt(FIRE.length)], DOT, false));
            }
        } else if ("rainbow".equals(aura)) {
            double a = t * .3;
            double h = (t * .045) % 1.9;
            out.add(new P(x + Math.cos(a) * .55, y + h, z + Math.sin(a) * .55, 0, 0, 0,
                    20, .06f, hue((t * .025f) % 1f), DOT, false));
        }
    }

    /** Moves every sprite one tick and drops the old ones. */
    public static void update(List<P> list) {
        // the live ones are moved down in place and the end cut once (no array shift per removed sprite)
        int n = list.size(), keep = 0;
        for (int i = 0; i < n; i++) {
            P p = list.get(i);
            p.px = p.x;
            p.py = p.y;
            p.pz = p.z;
            if (p.spin != 0) {
                double dx = p.x - p.ox, dz = p.z - p.oz, c = Math.cos(p.spin), s = Math.sin(p.spin);
                p.x = p.ox + dx * c - dz * s;
                p.z = p.oz + dx * s + dz * c;
            }
            if (p.drag != 0) {
                p.vx *= p.drag;
                p.vy *= p.drag;
                p.vz *= p.drag;
            }
            p.vy -= p.grav;
            p.x += p.vx + (p.sway != 0 ? Math.sin((p.age + p.color) * .2) * p.sway : 0);
            p.y += p.vy + (p.bob != 0 ? Math.cos(p.age * .25) * p.bob : 0);
            p.z += p.vz;
            if (++p.age >= p.life) continue;
            if (keep != i) list.set(keep, p);
            keep++;
        }
        if (keep < n) list.subList(keep, n).clear();
        if (list.size() > MAX) list.subList(0, list.size() - MAX).clear();   // the oldest go, in one step
    }

    // ------------------------------------------------------------------ world

    /** The world the particles belong to (they are dropped when it changes). */
    private static Object lastWorld;

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null) {
            world.clear();
            lastWorld = null;
            return;
        }
        if (mc.theWorld != lastWorld) {   // new lobby: the old one's particles go
            world.clear();
            lastWorld = mc.theWorld;
        }
        if (mc.isGamePaused()) return;
        tick++;
        update(world);
        Entity view = mc.getRenderViewEntity();
        if (view == null) return;
        java.util.List<EntityPlayer> all = mc.theWorld.playerEntities;
        for (int i = 0; i < all.size(); i++) {
            EntityPlayer p = all.get(i);
            Equip e = Cosmetics.of(p);
            if (e == null || e.aura.isEmpty()) continue;
            if (p == view && mc.gameSettings.thirdPersonView == 0) continue;   // never in your own view
            if (p.getDistanceSqToEntity(view) > 48 * 48) continue;
            emit(world, e.aura, p.posX, p.posY, p.posZ, p.lastTickPosX, p.lastTickPosY, p.lastTickPosZ, tick + p.getEntityId(), p.getRNG());
        }
    }

    @SubscribeEvent
    public void onRender(RenderWorldLastEvent event) {
        if (world.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        Entity v = mc.getRenderViewEntity();
        if (v == null) return;
        float pt = event.partialTicks;
        double cx = v.lastTickPosX + (v.posX - v.lastTickPosX) * pt;
        double cy = v.lastTickPosY + (v.posY - v.lastTickPosY) * pt;
        double cz = v.lastTickPosZ + (v.posZ - v.lastTickPosZ) * pt;
        float rx = ActiveRenderInfo.getRotationX(), rz = ActiveRenderInfo.getRotationZ();
        float ryz = ActiveRenderInfo.getRotationYZ(), rxy = ActiveRenderInfo.getRotationXY(), rxz = ActiveRenderInfo.getRotationXZ();

        begin(mc);
        for (int pass = 0; pass < 2; pass++) {
            boolean add = pass == 1;
            if (add) GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
            else GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
            WorldRenderer w = Tessellator.getInstance().getWorldRenderer();
            w.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
            for (P p : world) {
                if (p.add != add) continue;
                double x = p.px + (p.x - p.px) * pt - cx, y = p.py + (p.y - p.py) * pt - cy, z = p.pz + (p.z - p.pz) * pt - cz;
                float s = p.size * scaleOf(p, pt);
                int a = alphaOf(p, pt);
                float u0 = p.sprite / (float) CELLS, u1 = (p.sprite + 1) / (float) CELLS;
                int col = p.color2 == 0 ? p.color : colorOf(p, pt);
                int r = (col >> 16) & 255, g = (col >> 8) & 255, b = col & 255;
                w.pos(x - rx * s - rxy * s, y - rxz * s, z - rz * s - ryz * s).tex(u1, 1).color(r, g, b, a).endVertex();
                w.pos(x - rx * s + rxy * s, y + rxz * s, z - rz * s + ryz * s).tex(u1, 0).color(r, g, b, a).endVertex();
                w.pos(x + rx * s + rxy * s, y + rxz * s, z + rz * s + ryz * s).tex(u0, 0).color(r, g, b, a).endVertex();
                w.pos(x + rx * s - rxy * s, y - rxz * s, z + rz * s - ryz * s).tex(u0, 1).color(r, g, b, a).endVertex();
            }
            Tessellator.getInstance().draw();
        }
        end();
    }

    // ------------------------------------------------------------------ 2D (Cosmetics screen preview)

    /**
     * Draws sprites whose positions are relative to the feet, around a point on the screen.
     * px = screen pixels per block.
     */
    public static void draw2D(List<P> list, float footX, float footY, float px, float pt) {
        if (list.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        mc.getTextureManager().bindTexture(ATLAS);
        GlStateManager.enableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.disableAlpha();
        for (int pass = 0; pass < 2; pass++) {
            boolean add = pass == 1;
            if (add) GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
            else GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
            WorldRenderer w = Tessellator.getInstance().getWorldRenderer();
            w.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
            for (P p : list) {
                if (p.add != add) continue;
                double x = footX + (p.px + (p.x - p.px) * pt) * px;
                double y = footY - (p.py + (p.y - p.py) * pt) * px;
                // a flat ring seen a little from above; lifted so its near half stays above the feet line
                // (and off the label under the preview)
                if (p.tilt2d != 0) y -= ((p.pz + (p.z - p.pz) * pt) + .85) * p.tilt2d * px;
                float s = p.size * scaleOf(p, pt) * px;
                int a = alphaOf(p, pt);
                float u0 = p.sprite / (float) CELLS, u1 = (p.sprite + 1) / (float) CELLS;
                int col = p.color2 == 0 ? p.color : colorOf(p, pt);
                int r = (col >> 16) & 255, g = (col >> 8) & 255, b = col & 255;
                w.pos(x - s, y + s, 0).tex(u0, 1).color(r, g, b, a).endVertex();
                w.pos(x + s, y + s, 0).tex(u1, 1).color(r, g, b, a).endVertex();
                w.pos(x + s, y - s, 0).tex(u1, 0).color(r, g, b, a).endVertex();
                w.pos(x - s, y - s, 0).tex(u0, 0).color(r, g, b, a).endVertex();
            }
            Tessellator.getInstance().draw();
        }
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.enableAlpha();
        GlStateManager.color(1f, 1f, 1f, 1f);
    }

    // ------------------------------------------------------------------ shared

    /**
     * Opacity, up to maxA. NORMAL fades in quickly and out over the last quarter, STEADY is always fully there
     * (one-tick sprites made again every tick), FADE fades in quickly and then out all along its life.
     */
    private static int alphaOf(P p, float pt) {
        if (p.mode == STEADY) return p.maxA;
        float t = (p.age + pt) / p.life;
        float out = p.mode == FADE ? Math.min(1f, t / .15f) * (1f - t * t)   // fades in quickly, then out all along
                : t > .75f ? 1f - (t - .75f) / .25f : t < .1f ? t / .1f : 1f;   // fades in and out, no popping
        return Math.max(0, Math.min(255, (int) (p.maxA * out)));
    }

    /** Pulses between the two colours. */
    private static int colorOf(P p, float pt) {
        float m = (float) (Math.sin((p.age + pt) * .25 + p.size * 40) + 1) * .5f;
        int a = p.color, b = p.color2;
        int r = (int) (((a >> 16) & 255) * (1 - m) + ((b >> 16) & 255) * m);
        int g = (int) (((a >> 8) & 255) * (1 - m) + ((b >> 8) & 255) * m);
        int bl = (int) ((a & 255) * (1 - m) + (b & 255) * m);
        return (r << 16) | (g << 8) | bl;
    }

    /** Flames get a little smaller as they rise, smoke grows; the rest keep their size. */
    private static float scaleOf(P p, float pt) {
        if (p.grow != 0) return 1f + (p.age + pt) / p.life * p.grow;
        if (p.sprite != FLAME) return 1f;   // (soul fire uses the flame sprite too)
        float t = (p.age + pt) / p.life;
        return 1f - t * .5f;
    }

    private static void begin(Minecraft mc) {
        GlStateManager.pushMatrix();
        mc.entityRenderer.enableLightmap();
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);   // full brightness
        mc.getTextureManager().bindTexture(ATLAS);
        GlStateManager.enableTexture2D();
        GlStateManager.disableLighting();
        GlStateManager.disableCull();
        GlStateManager.enableBlend();
        GlStateManager.disableAlpha();
        GlStateManager.enableDepth();
        GlStateManager.depthMask(false);   // sprites never hide each other
        GlStateManager.color(1f, 1f, 1f, 1f);
    }

    private static void end() {
        GlStateManager.depthMask(true);
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.disableBlend();
        GlStateManager.enableAlpha();
        GlStateManager.enableCull();
        Minecraft.getMinecraft().entityRenderer.disableLightmap();
        GlStateManager.popMatrix();
    }
}
