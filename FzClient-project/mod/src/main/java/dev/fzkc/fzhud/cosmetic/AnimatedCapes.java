package dev.fzkc.fzhud.cosmetic;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Capes that move: twinkling stars, fireflies, snow, shooting stars, and the painted scenes (galaxy, neon city,
 * aurora, moon, sakura, sea, volcano, lanterns, storm, koi pond, crystal cave, FzClient moon).
 * <p>
 * Each one is a picture (textures/cosmetics/cape_ID.png, the usual 64x32 cape layout at any multiple, made by
 * the cape generator) plus the moving parts drawn over its outside face here. Next to the faces the picture keeps
 * a sky mask (at u = 24, v = 1 in 64x32 units, the same size as a face): white where the background is, so stars
 * and smoke go behind the moon, the clouds and the trees.
 * <p>
 * One texture per cape, shared by everyone wearing it, redrawn at most 20 times a second and only while it is
 * drawn somewhere (a cape nobody shows costs nothing). Everything here runs on the render thread.
 */
public final class AnimatedCapes {
    private AnimatedCapes() {}

    /** The ids of the animated capes (also in Equip.CAPES). */
    static final String[] IDS = {"starry", "fireflies", "snow", "meteor", "fzclient", "galaxy", "neon", "aurora", "midnight", "sakura", "ocean", "ember", "lantern", "storm", "koi", "crystal"};

    private static final long FRAME_MS = 50L;
    private static final Map<String, Cape> capes = new HashMap<String, Cape>();

    /** One animated cape: the picture, its mask, and the texture it is drawn into. */
    private static final class Cape {
        final String id;
        int w, s;              // texture width, pixels per cape pixel (texture width / 64)
        int[] base;            // the picture as loaded
        boolean[] sky;         // per outside-face pixel: background (true) or something in front of it
        // a drawn picture's own stars (the starry cape): texture index, which star, how much (0..1) of each pixel
        int[] starAt, starOf;
        float[] starW;
        DynamicTexture tex;
        ResourceLocation rl;
        long drawnAt;
        boolean failed;

        Cape(String id) { this.id = id; }

        int fw() { return 10 * s; }
        int fh() { return 16 * s; }
    }

    /** Whether this cape id is one of the animated ones. */
    public static boolean has(String id) {
        for (String s : IDS) if (s.equals(id)) return true;
        return false;
    }

    /**
     * The texture of an animated cape, brought up to date (null when id is not one, or its picture is missing).
     * Called while drawing: the cape layer, the Cosmetics page tiles and the previews.
     */
    public static ResourceLocation texture(String id) {
        if (id == null || !has(id)) return null;
        Cape c = capes.get(id);
        if (c == null) {
            c = new Cape(id);
            capes.put(id, c);
            load(c);
        }
        if (c.failed) return null;
        long now = System.currentTimeMillis();
        if (now - c.drawnAt >= FRAME_MS) {
            c.drawnAt = now;
            try {
                draw(c, (now % 3600000L) / 1000.0);
            } catch (Throwable t) {
                c.failed = true;   // never break player rendering: the cape just stops being drawn
                return null;
            }
        }
        return c.rl;
    }

    private static void load(Cape c) {
        InputStream in = null;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            in = mc.getResourceManager().getResource(new ResourceLocation("fzclient", "textures/cosmetics/cape_" + c.id + ".png")).getInputStream();
            BufferedImage img = ImageIO.read(in);
            int w = img.getWidth(), h = img.getHeight();
            if (w < 64 || w % 64 != 0 || h * 2 != w) throw new IllegalStateException("cape size " + w + "x" + h);
            c.w = w;
            c.s = w / 64;
            c.base = img.getRGB(0, 0, w, h, null, 0, w);
            c.sky = new boolean[c.fw() * c.fh()];
            for (int y = 0; y < c.fh(); y++) {
                for (int x = 0; x < c.fw(); x++) {
                    int m = c.base[(c.s + y) * w + 24 * c.s + x];
                    c.sky[y * c.fw() + x] = ((m >> 8) & 255) > 127;
                }
            }
            if ("starry".equals(c.id)) loadStars(c);
            c.tex = new DynamicTexture(img);
            c.rl = mc.getTextureManager().getDynamicTextureLocation("fzclient_cape_" + c.id, c.tex);
        } catch (Throwable t) {
            c.failed = true;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
        }
    }

    /** The star map of a drawn picture: red = which star (1..255), green = how much the pixel belongs to it. */
    private static void loadStars(Cape c) {
        int n = 0;
        for (int y = 0; y < c.fh(); y++) for (int x = 0; x < c.fw(); x++) if (((c.base[(c.s + y) * c.w + 24 * c.s + x] >> 16) & 255) != 0) n++;
        c.starAt = new int[n];
        c.starOf = new int[n];
        c.starW = new float[n];
        int i = 0;
        for (int y = 0; y < c.fh(); y++) {
            for (int x = 0; x < c.fw(); x++) {
                int m = c.base[(c.s + y) * c.w + 24 * c.s + x];
                int k = (m >> 16) & 255;
                if (k == 0) continue;
                c.starAt[i] = (c.s + y) * c.w + c.s + x;
                c.starOf[i] = k;
                c.starW[i] = ((m >> 8) & 255) / 255f;
                i++;
            }
        }
    }

    // ------------------------------------------------------------------ drawing

    /** The frame being drawn: its pixels and the outside face's place in them. */
    private static int[] px;
    private static Cape cur;

    private static void draw(Cape c, double t) {
        if (c.starAt != null) {   // only its stars change: no copy of the whole picture
            starryMap(c, t);
            c.tex.updateDynamicTexture();
            return;
        }
        int[] data = c.tex.getTextureData();
        System.arraycopy(c.base, 0, data, 0, c.base.length);
        px = data;
        cur = c;
        if ("fireflies".equals(c.id)) fireflies(t);
        else if ("snow".equals(c.id)) snow(t);
        else if ("meteor".equals(c.id)) meteor(t);
        else if ("fzclient".equals(c.id)) fzclient(t);
        else if ("galaxy".equals(c.id)) galaxy(t);
        else if ("neon".equals(c.id)) neon(t);
        else if ("aurora".equals(c.id)) aurora(t);
        else if ("midnight".equals(c.id)) midnight(t);
        else if ("sakura".equals(c.id)) sakura(t);
        else if ("ocean".equals(c.id)) ocean(t);
        else if ("ember".equals(c.id)) ember(t);
        else if ("lantern".equals(c.id)) lantern(t);
        else if ("storm".equals(c.id)) storm(t);
        else if ("koi".equals(c.id)) koi(t);
        else if ("crystal".equals(c.id)) crystal(t);
        c.tex.updateDynamicTexture();
        px = null;
        cur = null;
    }

    /** Units: the outside face is 40 x 64 units whatever the texture size (2 units = 1 cape pixel at 128x64). */
    private static double unit() { return cur.fw() / 40.0; }

    /**
     * Light added on top ("screen"): rgb at strength a (0..1) at face pixel (x, y). onlySky: not over what is in
     * front of the background (the moon, clouds, trees).
     */
    private static void glow(int x, int y, int rgb, double a, boolean onlySky) {
        int fw = cur.fw(), fh = cur.fh();
        if (x < 0 || y < 0 || x >= fw || y >= fh || a <= 0.004) return;
        if (onlySky && !cur.sky[y * fw + x]) return;
        if (a > 1) a = 1;
        int i = (cur.s + y) * cur.w + cur.s + x;
        int d = px[i];
        int r = (d >> 16) & 255, g = (d >> 8) & 255, b = d & 255;
        r += (int) ((255 - r) * (((rgb >> 16) & 255) / 255.0) * a);
        g += (int) ((255 - g) * (((rgb >> 8) & 255) / 255.0) * a);
        b += (int) ((255 - b) * ((rgb & 255) / 255.0) * a);
        px[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Paints rgb over face pixel (x, y) with opacity a. */
    private static void over(int x, int y, int rgb, double a, boolean onlySky) {
        int fw = cur.fw(), fh = cur.fh();
        if (x < 0 || y < 0 || x >= fw || y >= fh || a <= 0.004) return;
        if (onlySky && !cur.sky[y * fw + x]) return;
        if (a > 1) a = 1;
        int i = (cur.s + y) * cur.w + cur.s + x;
        px[i] = 0xFF000000 | mix(px[i], rgb, a);
    }

    static int mix(int c1, int c2, double t) {
        int r = (int) (((c1 >> 16) & 255) * (1 - t) + ((c2 >> 16) & 255) * t);
        int g = (int) (((c1 >> 8) & 255) * (1 - t) + ((c2 >> 8) & 255) * t);
        int b = (int) ((c1 & 255) * (1 - t) + (c2 & 255) * t);
        return (r << 16) | (g << 8) | b;
    }

    /** A soft round light of radius r units at (ux, uy) units. */
    private static void dot(double ux, double uy, double r, int rgb, double a, boolean onlySky) {
        double u = unit(), cx = ux * u, cy = uy * u, rp = Math.max(.6, r * u);
        int x0 = (int) Math.floor(cx - rp * 2), x1 = (int) Math.ceil(cx + rp * 2);
        int y0 = (int) Math.floor(cy - rp * 2), y1 = (int) Math.ceil(cy + rp * 2);
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                double dx = x + .5 - cx, dy = y + .5 - cy;
                glow(x, y, rgb, a * Math.exp(-(dx * dx + dy * dy) / (rp * rp)), onlySky);
            }
        }
    }

    /**
     * A four-pointed sparkle at (ux, uy) units: a bright core and two crossed rays of length len units, brightness b.
     */
    private static void sparkle(double ux, double uy, double len, double b, int ray, int core, boolean onlySky) {
        double u = unit(), cx = ux * u, cy = uy * u, lp = len * u, w = .55 * u;
        int x0 = (int) Math.floor(cx - lp - 1), x1 = (int) Math.ceil(cx + lp + 1);
        int y0 = (int) Math.floor(cy - lp - 1), y1 = (int) Math.ceil(cy + lp + 1);
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                double dx = x + .5 - cx, dy = y + .5 - cy;
                double adx = Math.abs(dx), ady = Math.abs(dy);
                double rays = Math.max(Math.exp(-(dy * dy) / (w * w)) * Math.max(0, 1 - adx / lp),
                        Math.exp(-(dx * dx) / (w * w)) * Math.max(0, 1 - ady / lp));
                double c = Math.exp(-(dx * dx + dy * dy) / (w * w * 2.2));
                double a = Math.max(rays * .85, c) * b;
                if (a <= 0.004) continue;
                glow(x, y, mix(ray, core, Math.min(1, c * 1.2) * b), a, onlySky);
            }
        }
    }

    /** 0..1, a smooth pulse: mostly dim, briefly bright (period p seconds, phase 0..1). */
    private static double twinkle(double t, double p, double phase) {
        double s = .5 + .5 * Math.sin((t / p + phase) * Math.PI * 2);
        return s * s * s;
    }

    /** A steady pseudo-random number 0..1 for (a, b). */
    private static double rnd(double a, double b) {
        double s = Math.sin(a * 12.9898 + b * 78.233) * 43758.5453;
        return s - Math.floor(s);
    }

    // ------------------------------------------------------------------ the capes

    /**
     * Starry night (drawn by a user): its own stars twinkle, each at its own pace. Only the star pixels change, so
     * nothing else of the picture is touched. A star only gets brighter (its own colour, never another one) and
     * back to how it is drawn.
     */
    private static void starryMap(Cape c, double t) {
        int[] data = c.tex.getTextureData();
        for (int i = 0; i < c.starAt.length; i++) {
            int k = c.starOf[i];
            double s = Math.max(0, Math.sin((t / (1.8 + rnd(k, 1) * 1.8) + rnd(k, 2)) * Math.PI * 2));
            double gain = 1 + 1.1 * s * s * c.starW[i];   // up to about twice as bright, then as drawn again
            int base = c.base[c.starAt[i]];
            int r = Math.min(255, (int) (((base >> 16) & 255) * gain));
            int g = Math.min(255, (int) (((base >> 8) & 255) * gain));
            int b = Math.min(255, (int) ((base & 255) * gain));
            data[c.starAt[i]] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }


    /** Fireflies drifting over the forest, each blinking on and off. */
    private static void fireflies(double t) {
        for (int i = 0; i < 12; i++) {
            double bx = 3 + rnd(i, 1) * 34, by = 18 + rnd(i, 2) * 40;
            double x = bx + Math.sin(t * (.3 + rnd(i, 3) * .4) + i) * 3.5;
            double y = by + Math.cos(t * (.25 + rnd(i, 4) * .35) + i * 2) * 2.5;
            double b = Math.max(0, Math.sin(t * (1.1 + rnd(i, 5)) + i * 1.7));
            b = b * b;
            dot(x, y, 2.2, 0x8fd84a, b * .35, false);
            dot(x, y, .6, 0xfaffb0, b, false);
        }
    }

    /** Snow falling over the hills. */
    private static void snow(double t) {
        for (int i = 0; i < 46; i++) {
            double speed = 4 + rnd(i, 1) * 5, size = .35 + rnd(i, 2) * .45;
            double y = ((rnd(i, 3) * 68 + t * speed) % 68) - 2;
            double x = rnd(i, 4) * 40 + Math.sin(t * (.6 + rnd(i, 5)) + i) * 1.3;
            dot(x, y, size, 0xffffff, .55 + size * .5, false);
        }
    }

    /** A sky full of faint stars, a shooting star every few seconds. */
    private static void meteor(double t) {
        for (int i = 0; i < 26; i++) {
            double b = .3 + .6 * twinkle(t, 2 + rnd(i, 1) * 3, rnd(i, 2));
            dot(rnd(i, 3) * 40, rnd(i, 4) * 46, .3 + rnd(i, 5) * .25, i % 4 == 0 ? 0xffe6b0 : 0xcfd8ff, b, true);
        }
        double period = 3.4, cyc = Math.floor(t / period), k = (t - cyc * period) / .9;
        if (k < 1) {
            double sx = 14 + rnd(cyc, 1) * 26, sy = 1 + rnd(cyc, 2) * 18;
            double dx = -.82, dy = .57, len = 30;
            double hx = sx + dx * len * k, hy = sy + dy * len * k;
            double fade = Math.min(1, (1 - k) * 3);
            double u = unit();
            for (int j = 0; j < 40; j++) {   // the tail, fading behind the head
                double f = j / 40.0, tl = 9 * Math.min(1, k * 3);
                double x = hx - dx * tl * f, y = hy - dy * tl * f;
                glow((int) (x * u), (int) (y * u), 0xcfe0ff, (1 - f) * .8 * fade, true);
            }
            dot(hx, hy, .7, 0xffffff, fade, true);
            dot(hx, hy, 2.0, 0x9fb8ff, .35 * fade, true);
        }
    }

    // ------------------------------------------------------------------ FzClient brand cape

    /** The logo mark (logo pixels, 512x512 logo) and where it sits on the face (same numbers as the picture). */
    private static final double[][] fzclientWing = {{161.25, 130.5}, {207, 134}, {277, 192.5}, {291, 182.5},
            {362.5, 164.5}, {276, 235.5}, {238.75, 217}, {254.5, 205.5}};
    private static final double[][] fzclientTail = {{195, 207.5}, {240, 220}, {247, 231}, {191, 240.5}, {213.75, 222}};
    private static final double fzclientMX = 20, fzclientMY = 26, fzclientMR = 14.5;
    // precomputed once per face size: emblem pixels (texture index, sweep coordinate) and moon rim pixels
    private static int fzclientFw = -1;
    private static int[] fzclientEmbAt, fzclientRimAt;
    private static float[] fzclientEmbA, fzclientRimAng, fzclientRimW;

    private static boolean fzclientIn(double[][] p, double x, double y) {
        boolean in = false;
        for (int i = 0, j = p.length - 1; i < p.length; j = i++) {
            double ax = 20.6 + (p[j][0] - 262) * .119, ay = 26.3 + (p[j][1] - 185.5) * .119;
            double bx = 20.6 + (p[i][0] - 262) * .119, by = 26.3 + (p[i][1] - 185.5) * .119;
            if ((ay > y) != (by > y) && x < ax + (y - ay) * (bx - ax) / (by - ay)) in = !in;
        }
        return in;
    }

    private static void fzclientPrepare() {
        int fw = cur.fw(), fh = cur.fh();
        double u = unit();
        int ne = 0, nr = 0;
        int[] ea = new int[fw * fh], ra = new int[fw * fh];
        float[] ev = new float[fw * fh], rg = new float[fw * fh], rw = new float[fw * fh];
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) {
                double ux = (x + .5) / u, uy = (y + .5) / u;
                int i = (cur.s + y) * cur.w + cur.s + x;
                if (uy > 12 && uy < 36 && (fzclientIn(fzclientWing, ux, uy) || fzclientIn(fzclientTail, ux, uy))) {
                    ea[ne] = i;
                    ev[ne++] = (float) (ux * .8 + uy * .6);
                }
                double d = Math.hypot(ux - fzclientMX, (uy - fzclientMY) * 1.1) - fzclientMR;
                if (d > -1.6 && d < .7 && cur.sky[y * fw + x]) {
                    ra[nr] = i;
                    rg[nr] = (float) Math.atan2(uy - fzclientMY, ux - fzclientMX);
                    rw[nr++] = (float) Math.exp(-(d + .35) * (d + .35) / .3);
                }
            }
        }
        fzclientEmbAt = java.util.Arrays.copyOf(ea, ne);
        fzclientEmbA = java.util.Arrays.copyOf(ev, ne);
        fzclientRimAt = java.util.Arrays.copyOf(ra, nr);
        fzclientRimAng = java.util.Arrays.copyOf(rg, nr);
        fzclientRimW = java.util.Arrays.copyOf(rw, nr);
        fzclientFw = fw;
    }

    /** Adds light (screen) of colour rgb at strength a to texture pixel i. */
    private static void fzclientAdd(int i, int rgb, double a) {
        if (a <= .004) return;
        if (a > 1) a = 1;
        int d = px[i];
        int r = (d >> 16) & 255, g = (d >> 8) & 255, b = d & 255;
        r += (int) ((255 - r) * (((rgb >> 16) & 255) / 255.0) * a);
        g += (int) ((255 - g) * (((rgb >> 8) & 255) / 255.0) * a);
        b += (int) ((255 - b) * ((rgb & 255) / 255.0) * a);
        px[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /**
     * FzClient: a soft pale-cyan shimmer crosses the emblem every few seconds, a glint circles the moon's rim,
     * stars twinkle, a few cyan motes rise, and the water's reflection wavers and glitters.
     */
    private static void fzclient(double t) {
        if (fzclientFw != cur.fw()) fzclientPrepare();
        double u = unit();
        int fh = cur.fh();
        // the reflection under the moon wavers: each water row slides a little, sideways, from the picture
        // (open water only: below the ridges, above the rocks, inside the near shores)
        int y0 = (int) (47.2 * u), y1 = Math.min(fh, (int) (57.5 * u)), x0 = (int) (6 * u), x1 = (int) (35 * u);
        for (int y = y0; y < y1; y++) {
            double dy = (y - y0) / u;
            double amp = (.25 + dy * .07) * u;
            int off = (int) Math.round(amp * (Math.sin(y * 1.4 / u - t * 1.6) * .7 + Math.sin(y * .23 + t * .9) * .3));
            if (off == 0) continue;
            int row = (cur.s + y) * cur.w + cur.s;
            System.arraycopy(cur.base, row + x0 + off, px, row + x0, x1 - x0);
        }
        // stars (behind the moon, the ridges and the emblem)
        for (int i = 0; i < 24; i++) {
            double sx = 1 + rnd(i, 31) * 38, sy = 1 + rnd(i, 32) * 34;
            if (Math.hypot(sx - fzclientMX, (sy - fzclientMY) * 1.1) < fzclientMR + 1.2) continue;
            double b = .25 + .7 * twinkle(t, 2.5 + rnd(i, 33) * 3, rnd(i, 34));
            if (i % 6 == 0) sparkle(sx, sy, 1.6, b * .9, 0x3fc7d8, 0xffffff, true);
            else dot(sx, sy, .28 + rnd(i, 35) * .2, i % 3 == 0 ? 0x9ff0f0 : 0xdfe8ff, b * .8, true);
        }
        // a soft glint travelling slowly around the moon's rim, and the whole rim breathing a little
        double ang = t * .55, breathe = .1 + .06 * Math.sin(t * .9);
        for (int k = 0; k < fzclientRimAt.length; k++) {
            double da = Math.abs(fzclientRimAng[k] - ang) % (Math.PI * 2);
            if (da > Math.PI) da = Math.PI * 2 - da;
            double g = da < 1.4 ? Math.exp(-da * da / .25) * .36 + breathe : breathe;
            fzclientAdd(fzclientRimAt[k], 0x8ff4f0, g * fzclientRimW[k]);
        }
        // a few motes rising from behind the ridges, fading in and out
        for (int i = 0; i < 7; i++) {
            double sp = 1.4 + rnd(i, 41) * 1.2, ph = (t * sp / 30 + rnd(i, 42)) % 1;
            double y = 46 - ph * 32, x = 3 + rnd(i, 43) * 34 + Math.sin(t * (.4 + rnd(i, 44) * .4) + i * 2.1) * 1.4;
            double a = Math.sin(ph * Math.PI);
            a *= a;
            boolean big = i % 3 == 0;
            dot(x, y, big ? 2.0 : 1.3, 0x3fc7d8, a * (big ? .45 : .34), true);
            dot(x, y, big ? .75 : .5, 0xd8fffa, a, true);
        }
        // glitter on the water below the moon
        for (int i = 0; i < 10; i++) {
            double gx = 10 + rnd(i, 51) * 20, gy = 48 + rnd(i, 52) * 11;
            double b = twinkle(t, 1.6 + rnd(i, 53) * 1.8, rnd(i, 54)) * (1 - (gy - 48) / 14);
            double len = (1 + rnd(i, 55) * 1.6) * u;
            int y = (int) (gy * u);
            for (int x = (int) (gx * u - len); x <= (int) (gx * u + len); x++) {
                double f = 1 - Math.abs(x - gx * u) / len;
                glow(x, y, 0x9ff0f0, b * f * .7, true);
                glow(x, y + 1, 0x3fc7d8, b * f * .2, true);
            }
        }
        // the shimmer over the emblem: a wide soft pale-cyan band crossing it in about a second, every 7 s
        double period = 7, k = (t % period) / 1.5;
        if (k < 1) {
            double pos = 10 + k * 42;                              // emblem spans about 15..46 on this axis
            double env = Math.sin(k * Math.PI);
            env = Math.sqrt(env);
            for (int j = 0; j < fzclientEmbAt.length; j++) {
                double d = Math.abs(fzclientEmbA[j] - pos);
                if (d > 5) continue;
                double core = 1 - fzclientSmooth(.9, 2.0, d);       // flat core, falls off over ~4-5 px
                double wide = 1 - fzclientSmooth(0, 5, d);
                fzclientAdd(fzclientEmbAt[j], 0xb8f6ff, env * (core * .32 + wide * .12));
            }
        }
    }

    private static double fzclientSmooth(double a, double b, double x) {
        double v = (x - a) / (b - a);
        v = v < 0 ? 0 : v > 1 ? 1 : v;
        return v * v * (3 - 2 * v);
    }

    // galaxy: precomputed per sky pixel (built once per loaded picture); colours pre-multiplied by their weight
    private static Cape galaxyFor;
    private static int[] galaxyIdx;
    private static float[] galaxyNr, galaxyNg, galaxyNb, galaxyAr, galaxyAg, galaxyAb;
    private static int[] galaxyPhN, galaxyPhA;
    private static float[] galaxyBreath, galaxySwell;
    private static int galaxyN;

    private static void galaxyInit() {
        galaxyFor = cur;
        if (galaxyBreath == null) {
            galaxyBreath = new float[4096];
            galaxySwell = new float[4096];
            for (int i = 0; i < 4096; i++) {
                double s = Math.sin(i * Math.PI * 2 / 4096);
                galaxyBreath[i] = (float) ((.5 + .5 * s) * (.5 + .5 * s));
                galaxySwell[i] = (float) (s > 0 ? .65 * s * s : 0);
            }
        }
        int fw = cur.fw(), fh = cur.fh(), n = fw * fh;
        int[] idx = new int[n];
        float[] nr = new float[n], ng = new float[n], nb = new float[n], ar = new float[n], ag = new float[n], ab = new float[n];
        int[] pn = new int[n], pa = new int[n];
        double u = unit(), ca = Math.cos(-0.5), sa = Math.sin(-0.5);
        int m = 0;
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) {
                if (!cur.sky[y * fw + x]) continue;
                int i = (cur.s + y) * cur.w + cur.s + x;
                int b = cur.base[i];
                int rr = (b >> 16) & 255, gg = (b >> 8) & 255, bb = b & 255;
                double ux = (x + .5) / u, uy = (y + .5) / u;
                double dx = ux - 20, dy = uy - 24;
                double gu = dx * ca + dy * sa, gv = (-dx * sa + dy * ca) / 0.5;
                double r = Math.hypot(gu, gv), th = Math.atan2(gv, gu);
                double sp = th - 1.9 * Math.log(r + .6);
                double arm = .5 + .5 * Math.cos(2 * sp);
                double fall = Math.max(0, Math.min(1, (21 - r) / 16)) * Math.max(0, Math.min(1, (r - .5) / 2.5));
                double lum = (rr * .3 + gg * .5 + bb * .2) / 255.0;
                double aw = (Math.pow(arm, 1.7) * fall * Math.max(0, Math.min(1, (lum - .22) / .4)) + Math.exp(-r / 2.5) * .7);
                double sat = (Math.max(rr, bb) - gg) / 150.0;
                double nw = Math.max(0, Math.min(1, sat)) * Math.max(0, 1 - Math.exp(-r / 7) * 1.3);
                if (aw < .07 && nw < .17) continue;
                idx[m] = i;
                int ac = r < 3 ? 0xffd8c0 : mix(0xffa8e0, 0x9aa8ff, Math.min(1, (r - 3) / 12));
                ar[m] = (float) (aw * ((ac >> 16) & 255) / 255);
                ag[m] = (float) (aw * ((ac >> 8) & 255) / 255);
                ab[m] = (float) (aw * (ac & 255) / 255);
                double mx = Math.max(1, Math.max(rr, Math.max(gg, bb))), k = nw * .7 / mx;
                nr[m] = (float) (rr * k);
                ng[m] = (float) (gg * k);
                nb[m] = (float) (bb * k);
                pn[m] = (int) (4096 * 64 + 4096 * ((ux * .1 + uy * .06 + .25 * Math.sin(ux * .23 + uy * .17)))) & 4095;
                pa[m] = (int) (4096 * 64 + (th + 1.9 * Math.log(r + .6)) * 4096 / (Math.PI * 2)) & 4095;
                m++;
            }
        }
        galaxyN = m;
        galaxyIdx = idx; galaxyNr = nr; galaxyNg = ng; galaxyNb = nb; galaxyAr = ar; galaxyAg = ag; galaxyAb = ab;
        galaxyPhN = pn; galaxyPhA = pa;
    }

    /**
     * Galaxy: the nebula glow breathes in slow waves, a bright swell sweeps around the spiral arms, the core
     * pulses, stars twinkle, and now and then one star flares into a sparkle.
     */
    /** Elliptical radius in the galaxy's disc (units), matching Scene.java's geometry. */
    private static double galaxyR(double x, double y) {
        double dx = x - 20, dy = y - 24, ca = Math.cos(-0.5), sa = Math.sin(-0.5);
        return Math.hypot(dx * ca + dy * sa, (-dx * sa + dy * ca) / 0.5);
    }

    private static void galaxy(double t) {
        if (galaxyFor != cur || galaxyIdx == null) galaxyInit();
        double tw = Math.PI * 2;
        int nebT = (int) (t / 7.0 * 4096) & 4095, armT = (int) (t / 10.0 * 4096) & 4095;
        float[] br = galaxyBreath, sw = galaxySwell;
        float base = (float) (.08 + .12 * (.5 + .5 * Math.sin(t * tw / 5.0)));
        int[] idx = galaxyIdx;
        float[] nr = galaxyNr, ng = galaxyNg, nb = galaxyNb, ar = galaxyAr, ag = galaxyAg, ab = galaxyAb;
        int[] pn = galaxyPhN, pa = galaxyPhA;
        int[] p = px;
        for (int k = 0, n = galaxyN; k < n; k++) {
            float bn = br[(nebT - pn[k]) & 4095];
            float sa = base + sw[(pa[k] - armT) & 4095];
            float kr = nr[k] * bn + ar[k] * sa, kg = ng[k] * bn + ag[k] * sa, kb = nb[k] * bn + ab[k] * sa;
            if (kr > 1) kr = 1;
            if (kg > 1) kg = 1;
            if (kb > 1) kb = 1;
            int i = idx[k], d = p[i];
            int r = (d >> 16) & 255, g = (d >> 8) & 255, b = d & 255;
            r += (int) ((255 - r) * kr);
            g += (int) ((255 - g) * kg);
            b += (int) ((255 - b) * kb);
            p[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        // twinkling stars (behind the planet)
        for (int i = 0; i < 28; i++) {
            double x = rnd(i, 11) * 40, y = rnd(i, 12) * 56;
            double b = twinkle(t, 2.2 + rnd(i, 13) * 3.5, rnd(i, 14));
            if (b < .03) continue;
            int col = i % 3 == 0 ? 0xffd6f0 : (i % 3 == 1 ? 0xd0dcff : 0xfff0d8);
            dot(x, y, .3 + rnd(i, 15) * .18, col, b, true);
            if (i % 4 == 0 && b > .3) sparkle(x, y, 1.8 * b, (b - .3) / .7 * .8, col, 0xffffff, true);
        }
        // a rare flare: one star blooms into a bright sparkle and fades away
        double period = 6.5, cyc = Math.floor(t / period), k = (t - cyc * period) / 2.6;
        if (k < 1) {
            double e = Math.sin(Math.PI * k);
            e = e * e;
            double x = 4, y = 50;
            for (int tr = 0; tr < 8; tr++) {   // keep the flare's rays off the galaxy disc
                x = 4 + rnd(cyc + tr * 977, 21) * 32;
                y = 3 + rnd(cyc + tr * 977, 22) * 46;
                if (galaxyR(x, y) > 23) break;
            }
            int col = rnd(cyc, 23) > .5 ? 0xff9ae0 : 0xa8c0ff;
            dot(x, y, 2.4, col, e * .45, true);
            sparkle(x, y, 1.5 + 4.5 * e, e, col, 0xffffff, true);
        }
    }

    // ------------------------------------------------------------------ neon (synthwave city)

    private static final double NEON_HZ = 46, NEON_SX = 20, NEON_SY = 27, NEON_SR = 10.5;
    private static final int[] NEON_COL = {0x2ef2ff, 0xff3fb0, 0xff4fa0, 0xb45cff};
    private static double[][][] neonTubes;
    /** Light of the tubes, lit fully: texture index, packed added rgb, which tube. */
    private static int[] neonIdx, neonAdd;
    private static byte[] neonGrp;
    /** The sun's visible pixels: texture index, face y, coverage. */
    private static int[] neonSunAt, neonSunY;
    private static float[] neonSunA;
    private static Cape neonFor;
    private static final double[] neonLvl = new double[4];

    private static double neonSeg(double x, double y, double[] pl) {
        double best = 1e9;
        for (int i = 0; i + 3 < pl.length; i += 2) {
            double ax = pl[i], ay = pl[i + 1], dx = pl[i + 2] - ax, dy = pl[i + 3] - ay, l2 = dx * dx + dy * dy;
            double k = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / l2));
            double ex = x - ax - dx * k, ey = y - ay - dy * k;
            best = Math.min(best, ex * ex + ey * ey);
        }
        return Math.sqrt(best);
    }

    private static double neonSmooth(double e0, double e1, double v) {
        double k = Math.max(0, Math.min(1, (v - e0) / (e1 - e0)));
        return k * k * (3 - 2 * k);
    }

    private static void neonInit() {
        Cape c = cur;
        double[] heart = new double[2 * 49];
        for (int i = 0; i <= 48; i++) {
            double s = i / 48.0 * Math.PI * 2, k = .19;
            double hx = 16 * Math.pow(Math.sin(s), 3);
            double hy = -(13 * Math.cos(s) - 5 * Math.cos(2 * s) - 2 * Math.cos(3 * s) - Math.cos(4 * s));
            heart[2 * i] = 35.9 + hx * k;
            heart[2 * i + 1] = 25.5 + (hy - 2.5) * k;
        }
        neonTubes = new double[][][]{
                {{7.4, 8.2, 7.4, 44.6}},
                {{0, 11, 6.4, 11}, {0, 12.7, 6.4, 12.7}},
                {heart},
                {{40, 13.4, 32.2, 13.4, 32.2, 44.6}},
        };
        int fw = c.fw(), fh = c.fh();
        double u = fw / 40.0;
        int[] idx = new int[fw * fh * 4], add = new int[fw * fh * 4];
        byte[] grp = new byte[fw * fh * 4];
        int n = 0;
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) {
                double ux = (x + .5) / u, uy = (y + .5) / u;
                for (int g = 0; g < 4; g++) {
                    double d = 1e9;
                    for (double[] pl : neonTubes[g]) d = Math.min(d, neonSeg(ux, uy, pl));
                    double core = d < 1.5 ? Math.exp(-d * d / .1) : 0;
                    double halo = .5 * Math.exp(-d * d / 1.8) + .22 * Math.exp(-d * d / 10);
                    if (g == 2) halo += .38 * Math.exp(-d * d / 5) + .2 * Math.exp(-d * d / 22);   // the heart blooms
                    if (uy > NEON_HZ) {   // wet floor: a stretched, rippled reflection
                        double dz = uy - NEON_HZ;
                        double sy = NEON_HZ - dz / .55, sx = ux + .45 * Math.sin(uy * 3.1);
                        double dr = 1e9;
                        for (double[] pl : neonTubes[g]) dr = Math.min(dr, neonSeg(sx, sy, pl));
                        double rip = .45 + .55 * Math.pow(.5 + .5 * Math.sin(uy * 6.3 + Math.sin(ux * .8) * 2), 2);
                        halo += (.75 * Math.exp(-dr * dr / .35) + .22 * Math.exp(-dr * dr / 6)) * Math.exp(-dz * .07) * rip;
                    }
                    int col = NEON_COL[g];
                    int r = (int) Math.min(255, ((col >> 16) & 255) * (halo + core * .7) + 255 * core * .55);
                    int gg = (int) Math.min(255, ((col >> 8) & 255) * (halo + core * .7) + 255 * core * .55);
                    int b = (int) Math.min(255, (col & 255) * (halo + core * .7) + 255 * core * .55);
                    if (Math.max(r, Math.max(gg, b)) < 7) continue;
                    idx[n] = (c.s + y) * c.w + c.s + x;
                    add[n] = (r << 16) | (gg << 8) | b;
                    grp[n] = (byte) g;
                    n++;
                }
            }
        }
        neonIdx = java.util.Arrays.copyOf(idx, n);
        neonAdd = java.util.Arrays.copyOf(add, n);
        neonGrp = java.util.Arrays.copyOf(grp, n);
        // the sun: pixels inside its disc not hidden by the skyline
        int m = 0;
        int[] sa = new int[fw * fh], sy = new int[fw * fh];
        float[] cv = new float[fw * fh];
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) {
                double ux = (x + .5) / u, uy = (y + .5) / u;
                double d = Math.hypot(ux - NEON_SX, uy - NEON_SY);
                if (d > NEON_SR + .3 || !c.sky[y * fw + x]) continue;
                sa[m] = (c.s + y) * c.w + c.s + x;
                sy[m] = y;
                cv[m] = (float) Math.max(0, Math.min(1, (NEON_SR - d) * u + .5));
                m++;
            }
        }
        neonSunAt = java.util.Arrays.copyOf(sa, m);
        neonSunY = java.util.Arrays.copyOf(sy, m);
        neonSunA = java.util.Arrays.copyOf(cv, m);
        neonFor = c;
    }

    private static int neonSunCol(double y) {
        double v = (y - (NEON_SY - NEON_SR)) / (2 * NEON_SR);
        v = Math.max(0, Math.min(1, v));
        return v < .45 ? mix(0xffd772, 0xff9858, v / .45) : mix(0xff9858, 0xff2f8f, (v - .45) / .55);
    }

    private static int neonGapCol(double y) {
        double v = Math.max(0, Math.min(1, (y - (NEON_SY - NEON_SR)) / (2 * NEON_SR)));
        return mix(0x3a0f55, 0x6a1c6c, v);
    }

    private static boolean neonGap(double y, double shift) {
        double v = y - (NEON_SY - 2.5);
        if (v < 0) return false;
        double p = (v - shift) / 2.6;
        double th = .56 * v / (NEON_SR + 2.5);
        return p - Math.floor(p) < th;
    }

    /** How lit each tube is now (0..1): a hum, rare flickers, the heart sign blinking. */
    private static void neonLevels(double t) {
        long fr = (long) Math.floor(t * 20);
        // cyan: steady, now and then a short buzzing flicker
        double b = .95 + .05 * rnd(fr, 1);
        double cyc = Math.floor(t / 7.0), o = .5 + rnd(cyc, 11) * 5.5, ph = t - cyc * 7.0;
        if (rnd(cyc, 12) < .7 && ph > o && ph < o + .8) b *= rnd(fr, cyc) < .45 ? .35 : .9;
        neonLvl[0] = b;
        // pink trim: steady, a rare dropout
        b = .92 + .08 * rnd(fr, 2);
        cyc = Math.floor(t / 9.0); o = rnd(cyc, 21) * 8; ph = t - cyc * 9.0;
        if (rnd(cyc, 22) < .6 && ph > o && ph < o + .45) b *= rnd(fr, cyc + 5) < .5 ? .2 : .75;
        neonLvl[1] = b;
        // heart sign: buzzes on, glows, fades off, rests
        ph = t % 4.6;
        if (ph < .5) b = rnd(fr, 3) < .5 ? .25 + .3 * (ph / .5) : .7 + .3 * (ph / .5);
        else if (ph < 3.3) b = .94 + .06 * rnd(fr, 4);
        else if (ph < 3.7) b = .06 + .88 * (1 - neonSmooth(3.3, 3.7, ph));
        else b = .06;
        neonLvl[2] = b;
        // violet edge: a slow breath
        neonLvl[3] = .82 + .12 * Math.sin(t * 1.1) + .06 * rnd(fr, 5);
    }

    /** Neon city: the sun's stripes sink, the grid floor glides, the tubes hum and flicker, rain falls. */
    private static void neon(double t) {
        if (neonFor != cur || neonIdx == null) neonInit();
        double u = unit();
        int fw = cur.fw();
        // the sun with stripes sliding down
        double shift = (t * .55) % 2.6;
        int lastY = -1, col = 0;
        for (int i = 0; i < neonSunAt.length; i++) {
            int y = neonSunY[i];
            if (y != lastY) {   // the colour depends only on the row
                lastY = y;
                double g = 0;
                for (int k = 0; k < 4; k++) if (neonGap((y + (k + .5) / 4) / u, shift)) g++;
                double yu = (y + .5) / u;
                col = mix(neonSunCol(yu), neonGapCol(yu), g / 4);
            }
            int at = neonSunAt[i];
            float a = neonSunA[i];
            px[at] = 0xFF000000 | (a >= 1 ? col : mix(cur.base[at], col, a));
        }
        // stars
        for (int i = 0; i < 16; i++) {
            double sx = rnd(i, 31) * 40, sy = 1 + rnd(i, 32) * 15;
            if (Math.hypot(sx - NEON_SX, sy - NEON_SY) < NEON_SR + 2) continue;
            double b = .25 + .6 * twinkle(t, 2.2 + rnd(i, 33) * 3, rnd(i, 34));
            dot(sx, sy, .28, i % 3 == 0 ? 0xffd0f0 : 0xd0e0ff, b, true);
        }
        // grid lines gliding towards us on the floor
        double phase = (t * .32) % 1.0;
        for (int k = 1; k < 30; k++) {
            double z = k - phase;
            double yl = NEON_HZ + 7.0 / z;
            if (yl > 64.5) continue;
            double dz = yl - NEON_HZ;
            if (dz < .35) break;
            double lw = .1 + Math.min(dz, 14) * .012, fade = neonSmooth(.35, 3.5, dz) * .55 * (1 - neonSmooth(58.5, 64.5, yl));
            int y0 = (int) Math.floor((yl - lw * 2.2) * u), y1 = (int) Math.ceil((yl + lw * 2.2) * u);
            for (int y = y0; y <= y1; y++) {
                double dd = Math.abs((y + .5) / u - yl);
                double a = fade * neonSmooth(lw * 2.2, lw * .5, dd);
                if (a <= .01 || y < 0 || y >= cur.fh()) continue;
                int ai = (int) (Math.min(1, a) * 256), row = (cur.s + y) * cur.w + cur.s;
                int ar = 0xff * ai >> 8, ag = 0x4a * ai >> 8, ab = 0xd0 * ai >> 8;
                for (int x = 0; x < fw; x++) {
                    int d = px[row + x];
                    int r = (d >> 16) & 255, g = (d >> 8) & 255, bl = d & 255;
                    r += (255 - r) * ar >> 8; g += (255 - g) * ag >> 8; bl += (255 - bl) * ab >> 8;
                    px[row + x] = 0xFF000000 | (r << 16) | (g << 8) | bl;
                }
            }
        }
        // the tubes and their light
        neonLevels(t);
        int l0 = (int) (neonLvl[0] * 256 / 255.0 * 256), l1 = (int) (neonLvl[1] * 256 / 255.0 * 256);
        int l2 = (int) (neonLvl[2] * 256 / 255.0 * 256), l3 = (int) (neonLvl[3] * 256 / 255.0 * 256);
        for (int i = 0; i < neonIdx.length; i++) {
            int gq = neonGrp[i], b = gq == 0 ? l0 : gq == 1 ? l1 : gq == 2 ? l2 : l3;
            int a = neonAdd[i], at = neonIdx[i], d = px[at];
            int r = (d >> 16) & 255, g = (d >> 8) & 255, bl = d & 255;
            r += (255 - r) * (((a >> 16) & 255) * b >> 8) >> 8;
            g += (255 - g) * (((a >> 8) & 255) * b >> 8) >> 8;
            bl += (255 - bl) * ((a & 255) * b >> 8) >> 8;
            px[at] = 0xFF000000 | (r << 16) | (g << 8) | bl;
        }
        // rain: thin slanted streaks
        for (int i = 0; i < 30; i++) {
            double sp = 26 + rnd(i, 41) * 10;
            double y = ((rnd(i, 42) * 76 + t * sp) % 76) - 6, x = rnd(i, 43) * 46 - 2 - y * .16;
            double len = 3.0 + rnd(i, 44) * 2.0, br = .3 + .2 * rnd(i, 45);
            int steps = (int) (len * u);
            for (int s = 0; s < steps; s++) {
                double f = s / (double) steps;
                double yy = y - f * len, xx = x + f * len * .16;
                glow((int) (xx * u), (int) (yy * u), 0xd8ccff, br * (1 - f), false);
            }
        }
        // splashes on the wet floor: small rings that spread and fade
        for (int i = 0; i < 9; i++) {
            double per = .9 + rnd(i, 51) * .7, tt = t / per + rnd(i, 52);
            double cyc = Math.floor(tt), age = (tt - cyc) * per / .45;
            if (age >= 1) continue;
            double sx = 2 + rnd(cyc, i * 7 + 53) * 36, sy = 48 + rnd(cyc, i * 7 + 54) * 15;
            double pr = (sy - NEON_HZ) / 18;                  // nearer = bigger
            double r = (.3 + 1.6 * age) * (.6 + .7 * pr), a = .85 * (1 - age) * (1 - age);
            if (age < .15) dot(sx, sy - .1, .3, 0xffffff, a * (1 - age / .15) * 1.2, false);
            int n = 18;
            for (int k = 0; k < n; k++) {
                double ang = k * Math.PI * 2 / n;
                glow((int) ((sx + Math.cos(ang) * r) * u), (int) ((sy + Math.sin(ang) * r * .32) * u), 0xe0c8ff, a, false);
            }
        }
    }

    // ------------------------------------------------------------------ aurora

    /** The aurora's light by height above a curtain's lower edge: index (d + AURORA_O) * 4, d in units. r, g, b 0..1. */
    private static float[] auroraLr, auroraLg, auroraLb;
    /** Per column of the face, reused every frame: lower edge (units), brightness, 1 / ray length, for two curtains. */
    private static float[] auroraEa, auroraAa, auroraIa, auroraEb, auroraAb, auroraIb;
    private static final int AURORA_O = 8, AURORA_N = (AURORA_O + 26) * 4;

    private static void auroraInit(int fw) {
        auroraLr = new float[AURORA_N]; auroraLg = new float[AURORA_N]; auroraLb = new float[AURORA_N];
        for (int i = 0; i < AURORA_N; i++) {
            double d = i / 4.0 - AURORA_O;
            int c; double a;
            if (d < 0) {   // under the lower edge: a soft mint glow fading into a faint rose fringe, reaching 0 at d = -8
                c = d > -1.2 ? mix(0xc8ffe4, 0x3ee0a8, -d / 1.2) : mix(0x3ee0a8, 0xd86890, Math.min(1, (-d - 1.2) / 2.5));
                a = .62 * Math.exp(-(d * d) / .9) + .25 * Math.exp(d / 2.6);
                double s = Math.max(0, Math.min(1, (d + AURORA_O) / 6.0));
                a *= s * s * (3 - 2 * s);
            } else {
                if (d < 1.5) c = mix(0xc8ffe4, 0x6dffa8, d / 1.5);
                else if (d < 5) c = mix(0x6dffa8, 0x2ef0a0, (d - 1.5) / 3.5);
                else if (d < 10) c = mix(0x2ef0a0, 0x2cc8e0, (d - 5) / 5);
                else if (d < 16) c = mix(0x2cc8e0, 0x8a5cff, (d - 10) / 6);
                else c = mix(0x8a5cff, 0xc868ff, Math.min(1, (d - 16) / 7));
                a = .35 * Math.exp(-d / 2.0) + .45 * Math.exp(-d / 7.0) + .3 * Math.exp(-Math.pow((d - 12) / 4.5, 2));
                a *= Math.max(0, Math.min(1, (24 - d) / 9));   // fades out at the top of the rays
            }
            auroraLr[i] = (float) (((c >> 16) & 255) / 255.0 * a);
            auroraLg[i] = (float) (((c >> 8) & 255) / 255.0 * a);
            auroraLb[i] = (float) ((c & 255) / 255.0 * a);
        }
        auroraEa = new float[fw]; auroraAa = new float[fw]; auroraIa = new float[fw];
        auroraEb = new float[fw]; auroraAb = new float[fw]; auroraIb = new float[fw];
    }

    /**
     * Northern lights: two curtains (a bright near one, a fainter high one) ripple and drift, rays shimmering along
     * them, green at the ragged lower edge to teal and violet at the top, a faint rose fringe below; their mirror
     * image wavers on the frozen lake, and the stars twinkle. Everything stays behind the peaks, pines and snow.
     */
    private static void aurora(double t) {
        int fw = cur.fw();
        double u = unit();
        if (auroraLr == null || auroraEa.length != fw) auroraInit(fw);
        double ts = t;   // the stars keep their own pace
        t *= 1.3;
        double breathe = .8 + .2 * Math.sin(t * .13);
        double eaMax = -99;
        for (int x = 0; x < fw; x++) {
            double ux = (x + .5) / u;
            // near curtain: several folds of different sizes, so it never echoes the peaks below
            double pa = ux * .17 + t * .2, pb = ux * .41 - t * .31 + 1, pc = ux * .93 + t * .43, pd = ux * .27 + t * .11 + 4;
            double ray = .5 + .5 * Math.sin(ux * 1.9 + 2.2 * Math.sin(ux * .37 + t * .23) + t * .55);
            double ray2 = .5 + .5 * Math.sin(ux * 3.3 - t * .41 + 1.5 * Math.sin(ux * .61 + t * .13));
            double ea = 22 + (ux - 20) * .3 + 2.2 * Math.sin(pa) + 1.9 * Math.sin(pb) + .4 * Math.sin(pc) + 1.4 * Math.sin(pd)
                    + (ray - .5) * .45;   // a ragged lower edge: the rays hang down a little
            double slope = 2.2 * .17 * Math.cos(pa) + 1.9 * .41 * Math.cos(pb) + .4 * .93 * Math.cos(pc) + 1.4 * .27 * Math.cos(pd) + .3;
            double fold = Math.min(1, Math.abs(slope) * .8);       // seen edge-on where it folds: brighter
            double wave = .66 + .34 * Math.sin(ux * .21 - t * .47);   // brightness travelling along the curtain
            auroraEa[x] = (float) ea;
            auroraAa[x] = (float) (breathe * wave * (.62 + .5 * fold) * (.62 + .3 * ray + .22 * ray2));
            auroraIa[x] = (float) (1 / (.7 + .45 * ray + .2 * ray2));
            if (ea > eaMax) eaMax = ea;
            // far curtain: higher, softer, starts teal
            double qa = ux * .12 - t * .17 + 2, qb = ux * .33 + t * .27;
            double eb = 12 - (ux - 20) * .12 + 2.8 * Math.sin(qa) + .9 * Math.sin(qb);
            double rb = .5 + .5 * Math.sin(ux * 1.7 - t * .37 + 1.3 * Math.sin(ux * .29 - t * .19));
            double wb = .5 + .5 * Math.sin(ux * .17 + t * .31 + 2);
            auroraEb[x] = (float) eb;
            auroraAb[x] = (float) (breathe * (.42 + .4 * wb) * (.6 + .5 * rb));
            auroraIb[x] = (float) (1 / (.8 + .4 * rb));
        }
        int horizon = (int) Math.round(44 * u), shore = (int) Math.round(58.8 * u);
        int[] data = px;
        boolean[] sky = cur.sky;
        int base = cur.s * cur.w + cur.s;
        // the sky, down to where the lowest fringe has faded to nothing
        int yEnd = Math.min(horizon, (int) Math.ceil((eaMax + AURORA_O) * u) + 1);
        for (int y = 0; y < yEnd; y++) {
            double uy = (y + .5) / u;
            int row = base + y * cur.w;
            for (int x = 0; x < fw; x++) {
                if (!sky[y * fw + x]) continue;
                data[row + x] = auroraLight(data[row + x], x, uy, 1.0);
            }
        }
        // the lake: the lights mirrored (squeezed), dimmer deeper down, each row wavering sideways
        for (int y = horizon + 1; y < shore; y++) {
            double depth = (y - horizon) / (double) (shore - horizon);
            double uy = 44 - ((y + .5) / u - 44) * 2.1;
            int shift = (int) Math.round(Math.sin(y * 1.3 / u * 4 + t * 1.7) * .45 * u + Math.sin(y * .37 / u * 4 - t * 1.1) * .25 * u);
            double k = .62 * (1 - depth * .5);
            int row = base + y * cur.w;
            for (int x = 0; x < fw; x++) {
                if (!sky[y * fw + x]) continue;
                int xs = x + shift;
                if (xs < 0) xs = 0; else if (xs >= fw) xs = fw - 1;
                data[row + x] = auroraLight(data[row + x], xs, uy, k);
            }
        }
        // stars twinkling between the curtains
        for (int i = 0; i < 14; i++) {
            double sx = 1 + rnd(i, 31) * 38, sy = 1 + rnd(i, 32) * 30;
            double b = twinkle(ts, 2.2 + rnd(i, 33) * 3.4, rnd(i, 34));
            int c = i % 5 == 0 ? 0xffe8c8 : 0xe0eaff;
            if (i % 4 == 0) {
                if (b > .03) sparkle(sx, sy, .7 + b * .9, b * .85, 0x9fc0ff, 0xffffff, true);
            } else {
                dot(sx, sy, .35 + rnd(i, 35) * .2, c, .25 + .7 * b, true);
            }
        }
    }

    /** The two curtains' light added (screen) over colour d at column x, height uy units, strength k. */
    private static int auroraLight(int d, int x, double uy, double k) {
        float r = 0, g = 0, b = 0;
        double ea = auroraEa[x] - uy;
        int ia = (int) (((ea < 0 ? ea : ea * auroraIa[x]) + AURORA_O) * 4);
        if (ia >= 0 && ia < AURORA_N) { float a = auroraAa[x]; r += auroraLr[ia] * a; g += auroraLg[ia] * a; b += auroraLb[ia] * a; }
        double eb = auroraEb[x] - uy;
        if (eb > -6) {
            float fa = auroraAb[x];
            int ib;
            if (eb < 0) { double f = 1 + eb / 6; fa *= (float) (f * f); ib = (AURORA_O + 7) * 4; }
            else ib = (int) ((eb * auroraIb[x] + AURORA_O + 7) * 4);
            if (ib < AURORA_N) { r += auroraLr[ib] * fa; g += auroraLg[ib] * fa; b += auroraLb[ib] * fa; }
        }
        if (r + g + b < .004f) return d;
        r *= k; g *= k; b *= k;
        if (r > 1) r = 1; if (g > 1) g = 1; if (b > 1) b = 1;
        int dr = (d >> 16) & 255, dg = (d >> 8) & 255, db = d & 255;
        dr += (int) ((255 - dr) * r); dg += (int) ((255 - dg) * g); db += (int) ((255 - db) * b);
        return 0xFF000000 | (dr << 16) | (dg << 8) | db;
    }

    // ------------------------------------------------------------------ midnight

    private static final double midnightMX = 20, midnightMY = 15, midnightMR = 6.6, midnightHZ = 37;
    private static int midnightFw, midnightP, midnightY0, midnightRows, midnightMoonN;
    private static final float[] midnightSinT = new float[4096];
    static { for (int i = 0; i < 4096; i++) midnightSinT[i] = (float) Math.sin(i * Math.PI * 2 / 4096); }
    /** A fast sine (table, 4096 steps a turn). */
    private static double midnightSin(double a) { return midnightSinT[((int) (a * (4096 / (Math.PI * 2))) & 4095)]; }
    private static int[] midnightStarPx, midnightStarOf, midnightStarC;
    private static final double[] midnightTw = new double[34];
    private static float[] midnightStarW, midnightStarK, midnightShore, midnightFoamV;
    private static boolean[][] midnightRowUsed;  // per layer and row: any cloud in it
    private static int[][] midnightCloud;      // two cloud layers, (alpha << 24) | rgb, repeating every midnightP pixels
    private static float[] midnightMoonL;      // moonlight per face pixel (1 on the moon)
    private static boolean[] midnightCloudOk;  // where clouds go: the sky and the moon
    private static int[] midnightReflAt;       // face pixels on the moon's path on the water
    private static float[] midnightReflW, midnightReflPh, midnightReflSp, midnightReflRoll;

    /** Value noise repeating every period lattice cells in x. */
    private static double midnightNoise(double x, double y, int period) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
        double fx = x - ix, fy = y - iy;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        int x0 = ((ix % period) + period) % period, x1 = (x0 + 1) % period;
        double a = rnd(x0 + .37, iy + .11), b = rnd(x1 + .37, iy + .11), c = rnd(x0 + .37, iy + 1.11), d = rnd(x1 + .37, iy + 1.11);
        return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy;
    }

    /** Clouds: layer, centre x, base y, width, biggest puff radius, horizontal stretch (the strip repeats every 100 units). */
    private static final double[][] midnightClouds = {
            {1, 10, 22.6, 18, 3.3, 1.15}, {1, 47, 20.4, 12, 2.6, 1.1}, {1, 76, 23.2, 21, 3.4, 1.2}, {1, 93.5, 17.6, 6, 1.7, 1.2},
            {0, 30, 7.2, 12, 1.5, 1.7}, {0, 82, 5.6, 9, 1.3, 1.7},
            {0, 4, 32.2, 10, 1.3, 1.8}, {0, 41, 31.0, 14, 1.5, 1.8}, {0, 69, 32.6, 9, 1.2, 1.8},
    };
    private static double[][] midnightPuffs;   // layer, x, y, r, stretch, base

    private static void midnightMakePuffs() {
        java.util.ArrayList<double[]> l = new java.util.ArrayList<double[]>();
        for (int c = 0; c < midnightClouds.length; c++) {
            double[] q = midnightClouds[c];
            int n = Math.max(3, (int) Math.round(q[3] / (q[0] == 1 ? 2.3 : 2.6)));
            for (int k = 0; k < n; k++) {
                double tt = ((k + .5) / n * 2 - 1) + (rnd(c, k) - .5) * .25;
                double r = q[4] * (.5 + .5 * (1 - tt * tt)) * (.8 + .4 * rnd(c + 7, k));
                double x = q[1] + tt * q[3] / 2;
                double y = q[2] - r * .7 + (rnd(c + 3, k) - .5) * r * .5;
                l.add(new double[]{q[0], x, y, r, q[5], q[2]});
            }
        }
        midnightPuffs = l.toArray(new double[0][]);
    }

    /** Cloud density (above 0 = cloud) of layer 0 (far wisps) or 1 (near puffs) at (ux, uy) units; repeats every 100 units. */
    private static double midnightDensity(int layer, double ux, double uy) {
        double f = -1, base = 0;
        for (double[] q : midnightPuffs) {
            if (q[0] != layer) continue;
            double dx = ux - q[1];
            dx -= Math.floor(dx / 100 + .5) * 100;
            dx /= q[4];
            double dy = uy - q[2];
            if (Math.abs(dy) > q[3] + 1 || Math.abs(dx) > q[3] + 1) continue;
            double v = 1 - Math.sqrt(dx * dx + dy * dy) / q[3];
            if (v > f) { f = v; base = q[5]; }
        }
        if (f <= -1) return -1;
        f += (midnightNoise(ux * .8, uy * .8 + layer * 9, 80) - .5) * (layer == 1 ? .22 : .3);
        f = Math.min(f, (base - uy) * .45 + .05 + (midnightNoise(ux * .35, 3.3 + layer, 35) - .5) * .2);   // flat-ish bottoms
        return f;
    }

    private static double midnightSmooth(double e0, double e1, double v) {
        double k = Math.max(0, Math.min(1, (v - e0) / (e1 - e0)));
        return k * k * (3 - 2 * k);
    }

    private static void midnightInit() {
        int fw = cur.fw(), fh = cur.fh();
        double u = unit();
        midnightP = (int) Math.round(100 * u);
        midnightY0 = (int) (1 * u);
        midnightRows = (int) (35 * u) - midnightY0;
        midnightCloud = new int[2][midnightP * midnightRows];
        if (midnightPuffs == null) midnightMakePuffs();
        for (int L = 0; L < 2; L++) {
            int[] tex = midnightCloud[L];
            for (int j = 0; j < midnightRows; j++) {
                double uy = (midnightY0 + j + .5) / u;
                for (int i = 0; i < midnightP; i++) {
                    double ux = (i + .5) / u;
                    double f = midnightDensity(L, ux, uy);
                    double a = midnightSmooth(0, .1, f) * (L == 0 ? .6 : .97);
                    if (a <= .004) continue;
                    // each puff lit on its top (toward the moon), shaded underneath; light in a few flat steps
                    double lit = Math.max(0, Math.min(1, (f - midnightDensity(L, ux, uy - 1.0)) * 2.6));
                    double sh = Math.max(0, Math.min(1, (f - midnightDensity(L, ux, uy + 1.0)) * 2.2));
                    lit = Math.floor(lit * 3.999) / 3;
                    sh = Math.floor(sh * 2.999) / 2;
                    int col = L == 1 ? 0x2c3a6c : 0x33467c;
                    col = mix(col, 0x9cb0e2, lit * .8);
                    col = mix(col, 0x161e44, sh * .55);
                    tex[j * midnightP + i] = ((int) (a * 255) << 24) | col;
                }
            }
        }
        midnightRowUsed = new boolean[2][midnightRows];
        for (int L = 0; L < 2; L++) for (int j = 0; j < midnightRows; j++) for (int i = 0; i < midnightP; i++) if (midnightCloud[L][j * midnightP + i] != 0) midnightRowUsed[L][j] = true;
        midnightMoonL = new float[fw * fh];
        midnightCloudOk = new boolean[fw * fh];
        midnightMoonN = 0;
        int n = 0;
        for (int y = 0; y < fh; y++) for (int x = 0; x < fw; x++) {
            double ux = (x + .5) / u, uy = (y + .5) / u;
            double md = Math.hypot(ux - midnightMX, uy - midnightMY);
            float l = (float) Math.exp(-Math.max(0, md - midnightMR) / 4.5);
            midnightMoonL[y * fw + x] = l;
            if (md < midnightMR) midnightMoonN++;
            midnightCloudOk[y * fw + x] = uy < midnightHZ && (cur.sky[y * fw + x] || md < midnightMR + .4);
            if (uy > midnightHZ && cur.sky[y * fw + x]) n++;
        }
        int[] at = new int[n];
        float[] wt = new float[n], ph = new float[n], sp = new float[n], ro = new float[n];
        int k = 0;
        for (int y = 0; y < fh; y++) for (int x = 0; x < fw; x++) {
            double ux = (x + .5) / u, uy = (y + .5) / u;
            if (!(uy > midnightHZ && cur.sky[y * fw + x])) continue;
            double s = Math.max(0, Math.min(1, (uy - midnightHZ) / (64 - midnightHZ)));
            double half = 1.6 + s * 10.5, dx = (ux - midnightMX) / half;
            double band = Math.exp(-dx * dx * 2.2);
            if (band < .06) continue;
            int dash = (int) Math.floor(x / (2 + s * 3) + rnd(y, 3) * 7);   // short horizontal dashes flash together
            at[k] = y * fw + x;
            wt[k] = (float) (band * (1 - s * .35));
            ph[k] = (float) (rnd(dash, y * .7) * Math.PI * 2);
            sp[k] = (float) (.8 + rnd(dash, y + 9) * 1.1);
            ro[k] = (float) (uy * 2.1 + Math.sin(ux * .45 + uy * .8) * .9);
            k++;
        }
        midnightReflAt = java.util.Arrays.copyOf(at, k);
        midnightReflW = java.util.Arrays.copyOf(wt, k);
        midnightReflPh = java.util.Arrays.copyOf(ph, k);
        midnightReflSp = java.util.Arrays.copyOf(sp, k);
        midnightReflRoll = java.util.Arrays.copyOf(ro, k);
        // star footprints: per pixel, which star, its round core and (for the big ones) its four-pointed rays
        java.util.ArrayList<float[]> st = new java.util.ArrayList<float[]>();
        for (int i = 0; i < 34; i++) {
            double sx = 1 + rnd(i, 11) * 38, sy = 1 + Math.pow(rnd(i, 12), 1.25) * (midnightHZ - 7);
            if (Math.hypot(sx - midnightMX, sy - midnightMY) < midnightMR + 3) continue;
            double big = rnd(i, 15), rp = Math.max(.6, (.26 + big * .2) * u), lp = 1.7 * u, wd = .55 * u;
            boolean spark = big > .78;
            int col = i % 5 == 0 ? 0xffe9c4 : 0xd8e2ff;
            double cx = sx * u, cy = sy * u, ext = spark ? lp + 1 : rp * 2;
            for (int y = (int) Math.floor(cy - ext); y <= (int) Math.ceil(cy + ext); y++) {
                for (int x = (int) Math.floor(cx - ext); x <= (int) Math.ceil(cx + ext); x++) {
                    if (x < 0 || y < 0 || x >= fw || y >= fh || !cur.sky[y * fw + x]) continue;
                    double dx = x + .5 - cx, dy = y + .5 - cy;
                    double dw = Math.exp(-(dx * dx + dy * dy) / (rp * rp));
                    double kw = 0, core = 0;
                    if (spark) {
                        double rays = Math.max(Math.exp(-(dy * dy) / (wd * wd)) * Math.max(0, 1 - Math.abs(dx) / lp),
                                Math.exp(-(dx * dx) / (wd * wd)) * Math.max(0, 1 - Math.abs(dy) / lp));
                        core = Math.exp(-(dx * dx + dy * dy) / (wd * wd * 2.2));
                        kw = Math.max(rays * .85, core);
                    }
                    if (dw < .01 && kw < .01) continue;
                    int c = kw > dw ? mix(0x8fa6f0, 0xffffff, Math.min(1, core * 1.2)) : col;
                    st.add(new float[]{(cur.s + y) * cur.w + cur.s + x, i, (float) dw, (float) kw, c});
                }
            }
        }
        int ns = st.size();
        midnightStarPx = new int[ns]; midnightStarOf = new int[ns]; midnightStarC = new int[ns];
        midnightStarW = new float[ns]; midnightStarK = new float[ns];
        for (int i = 0; i < ns; i++) {
            float[] e = st.get(i);
            midnightStarPx[i] = (int) e[0]; midnightStarOf[i] = (int) e[1];
            midnightStarW[i] = e[2]; midnightStarK[i] = e[3]; midnightStarC[i] = (int) e[4];   // floats hold 24-bit rgb exactly
        }
        midnightShore = new float[fw];
        midnightFoamV = new float[fw];
        for (int x = 0; x < fw; x++) {
            double ux = (x + .5) / u;
            midnightShore[x] = (float) (60.2 + Math.sin(ux * .28 + 1) * .7 + Math.sin(ux * .9) * .25);
            midnightFoamV[x] = (float) (ux * 1.3);
        }
        midnightFw = fw;
    }

    /**
     * Midnight: a full moon over a calm sea. Stars twinkle, two layers of clouds drift across the moon (their thin
     * edges lit silver near it, the moon's path on the water dimming while it is covered), the path glitters and
     * small waves wash in to the shore.
     */
    private static void midnight(double t) {
        if (midnightFw != cur.fw() || midnightCloud == null) midnightInit();
        int fw = cur.fw(), s = cur.s, w = cur.w;
        double u = unit();
        // stars (the clouds drawn next go over them): precomputed footprints, each star twinkling at its own pace
        for (int k = 0; k < 34; k++) midnightTw[k] = twinkle(t, 2.4 + rnd(k, 13) * 3.2, rnd(k, 14));
        for (int i = 0; i < midnightStarPx.length; i++) {
            int k = midnightStarOf[i];
            double tw = midnightTw[k];
            double a = midnightStarW[i] * (.3 + .7 * tw) + midnightStarK[i] * tw * .85;
            if (a <= .01) continue;
            int pi = midnightStarPx[i], d = px[pi], rgb = midnightStarC[i];
            if (a > 1) a = 1;
            int r = (d >> 16) & 255, g = (d >> 8) & 255, b = d & 255;
            r += (int) ((255 - r) * (((rgb >> 16) & 255) / 255.0) * a);
            g += (int) ((255 - g) * (((rgb >> 8) & 255) / 255.0) * a);
            b += (int) ((255 - b) * ((rgb & 255) / 255.0) * a);
            px[pi] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        // clouds: far wisps slowly, near banks a little faster, both drifting right; each repeats every 100 units
        double occl = 0;
        int P = midnightP;
        for (int L = 0; L < 2; L++) {
            int[] tex = midnightCloud[L];
            double off = (t * (L == 0 ? .3 : .6) * u) % P;
            int o = (int) Math.floor(off), fr = (int) ((off - o) * 256), ifr = 256 - fr;
            for (int j = 0; j < midnightRows; j++) {
                if (!midnightRowUsed[L][j]) continue;
                int y = midnightY0 + j, row = j * P, fi = y * fw, pi = (s + y) * w + s;
                int k = ((-o) % P + P) % P;
                for (int x = 0; x < fw; x++) {
                    int ka = k;
                    k = k + 1 == P ? 0 : k + 1;
                    int a = tex[row + ka], b = tex[row + (ka == 0 ? P - 1 : ka - 1)];
                    if (((a | b) >>> 24) == 0 || !midnightCloudOk[fi + x]) continue;
                    int al = ((a >>> 24) * ifr + (b >>> 24) * fr) >> 8;
                    if (al <= 1) continue;
                    int r = (((a >> 16) & 255) * ifr + ((b >> 16) & 255) * fr) >> 8;
                    int g = (((a >> 8) & 255) * ifr + ((b >> 8) & 255) * fr) >> 8;
                    int bl = ((a & 255) * ifr + (b & 255) * fr) >> 8;
                    double alpha = al / 255.0;
                    float ml = midnightMoonL[fi + x];
                    int col = (r << 16) | (g << 8) | bl;
                    double lit = ml * (.25 + .75 * (1 - alpha) * (1 - alpha));
                    if (lit > .01) col = mix(col, 0xe6eeff, Math.min(1, lit * .95));
                    px[pi + x] = 0xFF000000 | mix(px[pi + x], col, alpha);
                    if (ml >= 1f) occl += alpha;
                }
            }
        }
        occl = Math.min(1, occl / Math.max(1, midnightMoonN) * 1.4);
        // the moon's path on the water: dimmer while the moon is covered, glittering dashes and slow rolling swells
        double dim = 1 - .75 * occl;
        for (int i = 0; i < midnightReflAt.length; i++) {
            int at = midnightReflAt[i], x = at % fw, y = at / fw;
            int pi = (s + y) * w + s + x;
            double wt = midnightReflW[i];
            if (occl > .02) px[pi] = 0xFF000000 | mix(px[pi], 0x0d1a42, wt * occl * .55);
            double sn = midnightSin(t * midnightReflSp[i] + midnightReflPh[i]);
            double fl = 0;
            if (sn > 0) { fl = sn * sn; fl *= fl * .6; }
            double roll = .5 + .5 * midnightSin(midnightReflRoll[i] - t * 1.4);
            double a = wt * dim * (.26 * roll * roll + fl);
            if (a > .01) glow(x, y, 0xeef3ff, a, true);
        }
        // small waves washing in to the shore, fading as they arrive
        for (int x = 0; x < fw; x++) {
            double ux = (x + .5) / u;
            double sh = midnightShore[x];
            for (int q = 0; q < 2; q++) {
                double ph = t / 7.0 + q * .5 + ux * .006;
                ph -= Math.floor(ph);
                double fy = sh - 2.8 + ph * 2.7;
                // the crest grows as it runs in, brightest just before it reaches the sand, then sinks away
                double env = ph < .78 ? ph / .78 : (1 - ph) / .22;
                env = env * env * (3 - 2 * env);
                double a = env * (.55 + .3 * midnightSin(midnightFoamV[x] + q * 2)) * (.6 + .4 * dim);
                int yy = (int) (fy * u);
                over(x, yy - 1, 0x8ea2d8, a * .35, true);
                over(x, yy, 0xdce6ff, a * .95, true);
                over(x, yy + 1, 0xa8b8e6, a * .6, true);
                over(x, yy + 2, 0x5a6ea8, a * .3, true);
            }
        }
    }

    // ------------------------------------------------------------------ sakura

    /** Blossom pixels of the sakura picture (texture index), their place along the wind, and the list's owner. */
    private static int[] sakuraBloom;
    private static int[] sakuraStart;
    private static Cape sakuraOf;
    private static final double[] sakuraGust = new double[96];

    /** Finds the blossom pixels once: in front of the sky and pink (red high, blue above green). */
    private static void sakuraPrepare() {
        int fw = cur.fw(), fh = cur.fh(), n = 0;
        double u = unit();
        int[] tmp = new int[fw * fh];
        float[] key = new float[fw * fh];
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) {
                if (cur.sky[y * fw + x] || y > 32.5 * u) continue;
                int c = cur.base[(cur.s + y) * cur.w + cur.s + x];
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                if (r < 110 || r < g + 30 || b < g + 6) continue;
                double ux = x / u, uy = y / u;
                tmp[n] = (cur.s + y) * cur.w + cur.s + x;
                // along the wind (from the upper left), wobbled so the gust has a soft, uneven front
                key[n] = (float) ((ux + uy * .55 + 9 * Math.sin(ux * .31 + uy * .17) * Math.sin(uy * .23 - ux * .11) + 12) / 70.0);
                n++;
            }
        }
        // bucket the pixels by their place along the wind, so a frame touches only those the gust is on
        int gn = sakuraGust.length;
        int[] cnt = new int[gn + 1];
        int[] kk = new int[n];
        for (int i = 0; i < n; i++) {
            int k = (int) (key[i] * (gn - 1));
            kk[i] = k < 0 ? 0 : k >= gn ? gn - 1 : k;
            cnt[kk[i] + 1]++;
        }
        for (int k = 0; k < gn; k++) cnt[k + 1] += cnt[k];
        sakuraStart = cnt.clone();
        sakuraBloom = new int[n];
        for (int i = 0; i < n; i++) sakuraBloom[cnt[kk[i]]++] = tmp[i];
        sakuraOf = cur;
    }

    /**
     * Sakura over still water: a soft gust of light runs through the blossoms now and then, petals drift down and
     * sway, land on the water with a ripple, a few blossoms glint, the sun's path sparkles, the lantern flickers.
     */
    private static void sakura(double t) {
        if (sakuraOf != cur) sakuraPrepare();
        // the gust: a soft band crossing the tree every 6.5 s, plus a faint second one
        int gn = sakuraGust.length;
        double pos = (t / 6.5) % 1.0 * 1.6 - .3, pos2 = ((t / 6.5) + .5) % 1.0 * 1.6 - .3;
        for (int k = 0; k < gn; k++) {
            double d = k / (gn - 1.0), a = (d - pos) / .13, b = (d - pos2) / .1;
            sakuraGust[k] = .22 * Math.exp(-a * a) + .08 * Math.exp(-b * b);
        }
        for (int k = 0; k < gn; k++) {
            double g = sakuraGust[k];
            if (g < .01) continue;
            for (int i = sakuraStart[k], e = sakuraStart[k + 1]; i < e; i++) {
                int idx = sakuraBloom[i], c = px[idx];
                int r = (c >> 16) & 255, gg = (c >> 8) & 255, bb = c & 255;
                r += (int) ((255 - r) * g); gg += (int) ((196 - gg) * g); bb += (int) ((214 - bb) * g);
                px[idx] = 0xFF000000 | (r << 16) | (gg << 8) | bb;
            }
        }
        // glints on the blossoms: each a slow flash at its own spot, then somewhere else
        for (int i = 0; i < 5; i++) {
            double per = 2.6 + i * .37, ph = t / per + i * .29, cyc = Math.floor(ph), k = ph - cyc;
            double b = Math.sin(k * Math.PI);
            b = b * b * b;
            if (b < .02) continue;
            int at = sakuraBloom[(int) (rnd(cyc, i + 11) * sakuraBloom.length)];
            int fx = at % cur.w - cur.s, fy = at / cur.w - cur.s;
            double u = unit();
            sparkle(fx / u, fy / u, 1.5 + .6 * rnd(cyc, i), b * .9, 0xffc6dc, 0xffffff, false);
        }
        // the sun's path on the water sparkles
        for (int i = 0; i < 12; i++) {
            double y = 49.5 + rnd(i, 21) * 12, spread = 2.2 + (y - 48) * .28;
            double x = 22 + (rnd(i, 22) - .5) * 2 * spread + Math.sin(t * .7 + i) * .4;
            double b = twinkle(t, 1.1 + rnd(i, 23) * 1.4, rnd(i, 24));
            dot(x - .5, y, .3, 0xfff0c8, b * .8, true);
            dot(x + .5, y, .3, 0xfff0c8, b * .8, true);
            dot(x, y, .45, 0xffffff, b * .7, true);
        }
        // the lantern's flame breathes
        double fl = .55 + .25 * Math.sin(t * 3.1) * Math.sin(t * 1.7 + 1) + .1 * Math.sin(t * 7.3);
        dot(36.2, 54.4, 1.7, 0xffb060, fl * .26, false);
        dot(36.2, 54.4, .6, 0xfff0c0, fl * .35, false);
        // the brightest first stars twinkle
        for (int i = 0; i < 3; i++) {
            double sx = i == 0 ? 36.5 : i == 1 ? 38.6 : 34.6, sy = i == 0 ? 3.8 : i == 1 ? 10.5 : 7.6;
            double b = .35 + .65 * twinkle(t, 2.4 + i * .9, i * .37);
            sparkle(sx, sy, 1.1 + .3 * b, b * .85, 0xffe0f0, 0xffffff, true);
        }
        // falling petals
        for (int i = 0; i < 24; i++) {
            double per = 7 + rnd(i, 1) * 5, ph = t / per + rnd(i, 2), cyc = Math.floor(ph), k = ph - cyc;
            double x0 = 1 + rnd(cyc + i * 7, 3) * 36, y0 = 6 + rnd(cyc + i * 7, 4) * 20;
            double yl = 50.5 + rnd(cyc + i * 7, 5) * 12;
            boolean far = i % 3 == 0;
            double size = far ? .55 : .95 + rnd(i, 6) * .4;
            double fall = Math.min(1, k / .82);
            double y = y0 + (yl - y0) * fall;
            // once landed, the drift is frozen at the moment of landing
            double tm = k > .82 ? t - (k - .82) * per : t;
            double wind = Math.sin(tm * .23 + rnd(i, 10) * 1.6) * .5 + .8;
            double x = x0 + wind * 7 * fall + Math.sin(tm * (1 + rnd(i, 7) * .8) + i * 2.1) * 1.4 * Math.min(1, fall * 4);
            boolean water = x > 13.5 + (y - 56) * -.3 && x < 31.5 && sakuraOpen(x, y);   // lands on open water only
            double a = Math.min(1, k / .1);
            if (k > .82) {
                double s = (k - .82) / .18;   // floating, fading; a ripple spreads
                a = water ? 1 - s : Math.max(0, 1 - s * 4);
                if (water && !far) sakuraRipple(x, y, s);
            }
            if (a <= .01) continue;
            double ang = t * (.8 + rnd(i, 8)) + i, flip = Math.cos(t * (1.6 + rnd(i, 9) * 1.2) + i * 1.3);
            if (k > .82) { ang = i; flip = .4; }
            sakuraPetal(x, y, size, ang, flip, a * (far ? .7 : 1), far);
        }
    }

    /** True when the face point (units) and its close neighbours are open sky/water, not foreground. */
    private static boolean sakuraOpen(double ux, double uy) {
        double u = unit();
        int fw = cur.fw(), fh = cur.fh();
        for (int oy = -1; oy <= 1; oy++) {
            for (int ox = -1; ox <= 1; ox++) {
                int x = (int) ((ux + ox * 1.2) * u), y = (int) ((uy + oy * .6) * u);
                if (x < 0 || y < 0 || x >= fw || y >= fh || !cur.sky[y * fw + x]) return false;
            }
        }
        return true;
    }

    /** One petal: an oval with a notch at its tip, turning (ang) and flipping over (flip -1..1). */
    private static void sakuraPetal(double ux, double uy, double len, double ang, double flip, double a, boolean far) {
        double u = unit(), cx = ux * u, cy = uy * u, l = len * u, w = l * Math.max(.28, Math.abs(flip)) * .62;
        double ca = Math.cos(ang), sa = Math.sin(ang);
        int r = (int) Math.ceil(l) + 1;
        int front = flip > 0 ? 0xffd0e0 : 0xf29cbe, edge = 0xc8588a;
        for (int y = (int) (cy - r); y <= cy + r; y++) {
            for (int x = (int) (cx - r); x <= cx + r; x++) {
                double dx = x + .5 - cx, dy = y + .5 - cy;
                double pu = (dx * ca + dy * sa) / l, pv = (-dx * sa + dy * ca) / w;
                double d = pu * pu + pv * pv;
                if (d > 1) continue;
                if (pu > .62 && Math.abs(pv) < .28) continue;   // the notch
                double e = Math.min(1, (1 - d) * 3);
                int c = mix(edge, front, e);
                if (pu < -.1 && pv < 0) c = mix(c, 0xffffff, .35 * e);
                over(x, y, c, a * Math.min(1, (1 - d) * 4), far);
            }
        }
    }

    /** A ripple ring on the water at (ux, uy), s = 0..1 of its life. */
    private static void sakuraRipple(double ux, double uy, double s) {
        double u = unit(), cx = ux * u, cy = uy * u, rx = (.6 + s * 2.6) * u, ry = rx * .32, a = (1 - s) * .45;
        int x0 = (int) (cx - rx - 2), x1 = (int) (cx + rx + 2), y0 = (int) (cy - ry - 2), y1 = (int) (cy + ry + 2);
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                double dx = (x + .5 - cx) / rx, dy = (y + .5 - cy) / ry;
                double d = Math.sqrt(dx * dx + dy * dy), q = (d - 1) * rx / 1.1;
                glow(x, y, 0xffe4ec, a * Math.exp(-q * q), true);
            }
        }
    }

    // ------------------------------------------------------------------ ocean

    private static int[] oceanCau;            // 64x64 tileable caustic network (bright edges), 0..255
    private static final int[] oceanPow = new int[511];
    private static int[] oceanCwSky, oceanCwFg, oceanRwRow;   // per face row: caustic light (water / in front), ray light (x256)
    private static int[] oceanRa;             // per face pixel: which ray bin (angle from the sun above)
    private static int[] oceanGrid, oceanCol; // caustic light at grid points this frame; one row of it, blended
    private static int[] oceanKs, oceanKf;   // one row of light: for water pixels, for pixels in front
    private static final float[] oceanRay = new float[256];
    private static final int[] oceanRayI = new int[256];
    private static int oceanFw = -1, oceanG, oceanGw, oceanGh;
    private static int[] oceanWy;             // per grid column: this frame's wobble (8.8 fixed)
    private static final int[] oceanSurfT = new int[129];   // surface line brightness by distance (1/16 units), x256
    // the turtle: its pixels can bob up and down. Box, which pixels are turtle, the water behind it, the mask without it
    private static boolean[] oceanSkyRef, oceanSkyBg, oceanTm;
    private static int[] oceanTBg;
    private static int oceanTx0, oceanTy0, oceanTw, oceanTh;
    private static int[] oceanTxa, oceanTxb;   // per box row: the columns the turtle can reach there while bobbing

    /** Precomputed once (and again only if the picture size changes). */
    private static void oceanInit() {
        int fw = cur.fw(), fh = cur.fh();
        if (oceanCau == null) {
            int n = 64, g = 7;
            double cs = n / (double) g;
            double[] qx = new double[g * g], qy = new double[g * g];
            for (int j = 0; j < g; j++) for (int i = 0; i < g; i++) {
                qx[j * g + i] = (i + .15 + .7 * rnd(i, j + 50)) * cs;
                qy[j * g + i] = (j + .15 + .7 * rnd(i + 50, j)) * cs;
            }
            int[] cau = new int[n * n];
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
                double d1 = 1e9, d2 = 1e9;
                for (int k = 0; k < g * g; k++) {
                    double dx = x - qx[k], dy = y - qy[k];
                    dx -= n * Math.rint(dx / n);
                    dy -= n * Math.rint(dy / n);
                    double d = Math.sqrt(dx * dx + dy * dy);
                    if (d < d1) { d2 = d1; d1 = d; } else if (d < d2) d2 = d;
                }
                cau[y * n + x] = (int) (255 * Math.exp(-(d2 - d1) / 1.3));
            }
            for (int k = 0; k < 511; k++) oceanPow[k] = (int) (255 * Math.pow(Math.max(0, (k - 95) / 415.0), 1.5));
            oceanCau = cau;
            for (int k = 0; k < 129; k++) {
                double d = (k - 64) / 16.0;
                double a = d < 0 ? .22 + .5 * Math.exp(-d * d / .12) : .8 * Math.exp(-d * d / .1) + .14 * Math.exp(-d / 1.2);
                oceanSurfT[k] = (int) (Math.min(1, a) * 256);
            }
        }
        if (oceanFw != fw) {
            double u = unit();
            int g = Math.max(1, cur.s / 4);
            oceanG = g;
            oceanGw = fw / g + 2;
            oceanGh = fh / g + 2;
            oceanGrid = new int[oceanGw * oceanGh];
            oceanCol = new int[oceanGw];
            oceanWy = new int[oceanGw];
            oceanKs = new int[fw];
            oceanKf = new int[fw];
            oceanCwSky = new int[fh];
            oceanCwFg = new int[fh];
            oceanRwRow = new int[fh];
            for (int y = 0; y < fh; y++) {
                double uy = (y + .5) / u, depth = Math.max(0, Math.min(1, 1 - uy / 64));
                oceanCwSky[y] = (int) (256 * 1.0 * Math.pow(Math.max(0, depth - .1) / .9, 1.4));
                oceanCwFg[y] = (int) (256 * .38 * (.45 + .55 * depth));
                oceanRwRow[y] = (int) (256 * 1.15 * Math.pow(Math.max(0, Math.min(1, 1 - uy / 56)), 1.7));
            }
            int[] ra = new int[fw * fh];
            for (int y = 0; y < fh; y++) for (int x = 0; x < fw; x++) {
                double a = Math.atan2((x + .5) / u - 26, (y + .5) / u + 16);
                ra[y * fw + x] = (int) Math.max(0, Math.min(255, (a + .9) / 1.8 * 255));
            }
            oceanRa = ra;
            oceanFw = fw;
            oceanSkyRef = null;
        }
        if (oceanSkyRef != cur.sky) oceanTurtleInit();
    }

    /** Finds the turtle (the patch of the mask around its shell) and the water to show where it moves away from. */
    private static void oceanTurtleInit() {
        int fw = cur.fw(), fh = cur.fh();
        double u = unit();
        boolean[] sky = cur.sky;
        oceanSkyRef = sky;
        oceanSkyBg = sky.clone();
        oceanTm = null;
        int sx = (int) (19.5 * u), sy = (int) (28.5 * u);
        if (sky[sy * fw + sx]) return;
        int bx0 = (int) (4 * u), bx1 = (int) (37 * u), by0 = (int) (10 * u), by1 = (int) (44 * u);
        boolean[] in = new boolean[fw * fh];
        int[] stack = new int[fw * fh];
        int sp = 0, x0 = fw, x1 = 0, y0 = fh, y1 = 0;
        stack[sp++] = sy * fw + sx;
        in[sy * fw + sx] = true;
        while (sp > 0) {
            int i = stack[--sp], x = i % fw, y = i / fw;
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
            int[] nb = {i - 1, i + 1, i - fw, i + fw};
            for (int k = 0; k < 4; k++) {
                int j = nb[k], jx = j % fw, jy = j / fw;
                if (j < 0 || j >= fw * fh || Math.abs(jx - x) > 1) continue;
                if (jx < bx0 || jx > bx1 || jy < by0 || jy > by1 || in[j] || sky[j]) continue;
                in[j] = true;
                stack[sp++] = j;
            }
        }
        int pad = Math.max(2, cur.s / 4);
        x0 = Math.max(0, x0 - pad); x1 = Math.min(fw - 1, x1 + pad);
        y0 = Math.max(0, y0 - pad); y1 = Math.min(fh - 1, y1 + pad);
        int tw = x1 - x0 + 1, th = y1 - y0 + 1;
        boolean[] tm = new boolean[tw * th];
        int[] bg = new int[tw * th];
        int[] base = cur.base;
        for (int y = 0; y < th; y++) {
            for (int x = 0; x < tw; x++) {
                int fi = (y0 + y) * fw + x0 + x;
                tm[y * tw + x] = in[fi];
                if (in[fi]) oceanSkyBg[fi] = true;
                bg[y * tw + x] = base[(cur.s + y0 + y) * cur.w + cur.s + x0 + x];
            }
            // the water behind: blend across each run of turtle pixels from the water on its left to the water on its right
            int x = 0;
            while (x < tw) {
                if (!tm[y * tw + x]) { x++; continue; }
                int a = x;
                while (x < tw && tm[y * tw + x]) x++;
                int l = a > 0 ? bg[y * tw + a - 1] : (x < tw ? bg[y * tw + x] : 0x15607e);
                int r = x < tw ? bg[y * tw + x] : l;
                for (int k = a; k < x; k++) bg[y * tw + k] = mix(l, r, (k - a + 1) / (double) (x - a + 1));
            }
        }
        int[] xa = new int[th], xb = new int[th];
        for (int y = 0; y < th; y++) {
            xa[y] = tw; xb[y] = -1;
            for (int yy = Math.max(0, y - pad - 1); yy <= Math.min(th - 1, y + pad + 1); yy++)
                for (int x = 0; x < tw; x++) if (tm[yy * tw + x]) { if (x < xa[y]) xa[y] = x; if (x > xb[y]) xb[y] = x; }
        }
        oceanTxa = xa; oceanTxb = xb;
        oceanTm = tm; oceanTBg = bg;
        oceanTx0 = x0; oceanTy0 = y0; oceanTw = tw; oceanTh = th;
    }

    /**
     * Ocean: a sea turtle glides under a sunlit surface. It bobs gently; caustic ripples play over the water, the turtle
     * and the reef; soft god rays sway; the surface line rolls and glints; bubbles rise from the reef and little schools
     * of fish swim past now and then.
     */
    private static void ocean(double t) {
        oceanInit();
        oceanTurtle(t);
        oceanLight(t);
        oceanSurface(t);
        // marine snow: faint specks drifting down through the light
        for (int i = 0; i < 12; i++) {
            double y = (rnd(i, 21) * 70 + t * (.35 + rnd(i, 22) * .4)) % 70 - 3;
            double x = rnd(i, 23) * 40 + Math.sin(t * .4 + i * 1.3) * 1.2;
            double a = .2 * (.5 + .5 * Math.sin(t * .8 + i)) * Math.min(1, Math.min(y - 3, 67 - y) / 6);
            dot(x, y, .3, 0xd8fff8, a, true);
        }
        oceanManta(t);
        oceanSchool(t, 10, 25, 3.0, 14, 1, 6, 3.3, 0x1a5878, .75, 0);
        oceanSchool(t, 4, 100 / 3.0, 3.6, 41.5, -1, 4, 3.4, 0xffd23c, 1, 1);
        oceanBubbles(t);
    }

    /**
     * The turtle drifts up and down by a pixel or two (smoothly, blending between rows). It also moves the turtle in this
     * cape's own mask (cur.sky), so bubbles and fish drawn later go behind it where it is now.
     */
    private static void oceanTurtle(double t) {
        System.arraycopy(oceanSkyBg, 0, cur.sky, 0, oceanSkyBg.length);
        boolean[] tm = oceanTm;
        if (tm == null) return;
        double off = (Math.sin(t * Math.PI * 2 / 7.0) * 1.1 + Math.sin(t * Math.PI * 2 / 3.5 + 1) * .25) * cur.s / 8.0;
        int di = (int) Math.floor(off);
        int fr = (int) ((off - di) * 256);
        int fw = cur.fw(), tw = oceanTw, th = oceanTh, x0 = oceanTx0, y0 = oceanTy0, cw = cur.w, s = cur.s;
        int[] p = px, base = cur.base, bg = oceanTBg;
        boolean[] sky = cur.sky;
        for (int y = 0; y < th; y++) {
            int s0 = y - di, s1 = s0 - 1;   // the rows of the still picture that land here
            boolean r0 = s0 >= 0 && s0 < th, r1 = s1 >= 0 && s1 < th;
            int row = (s + y0 + y) * cw + s + x0;
            for (int x = oceanTxa[y], xe = oceanTxb[y]; x <= xe; x++) {
                int a0 = r0 && tm[s0 * tw + x] ? 256 - fr : 0;
                int a1 = r1 && tm[s1 * tw + x] ? fr : 0;
                int b = bg[y * tw + x];
                if (a0 + a1 == 0) { p[row + x] = 0xFF000000 | b; continue; }
                int c0 = a0 > 0 ? base[(s + y0 + s0) * cw + s + x0 + x] : 0;
                int c1 = a1 > 0 ? base[(s + y0 + s1) * cw + s + x0 + x] : 0;
                int ab = 256 - a0 - a1;
                int r = (((c0 >> 16) & 255) * a0 + ((c1 >> 16) & 255) * a1 + ((b >> 16) & 255) * ab) >> 8;
                int g = (((c0 >> 8) & 255) * a0 + ((c1 >> 8) & 255) * a1 + ((b >> 8) & 255) * ab) >> 8;
                int bl = ((c0 & 255) * a0 + (c1 & 255) * a1 + (b & 255) * ab) >> 8;
                p[row + x] = 0xFF000000 | (r << 16) | (g << 8) | bl;
                if (a0 + a1 >= 128) sky[(y0 + y) * fw + x0 + x] = false;
            }
        }
    }

    /** Caustic ripples and swaying god rays, worked out on a coarse grid and blended smoothly per pixel. */
    private static void oceanLight(double t) {
        int fw = cur.fw(), fh = cur.fh(), g = oceanG, gw = oceanGw, gh = oceanGh;
        float[] ray = oceanRay;
        java.util.Arrays.fill(ray, 0f);
        for (int k = 0; k < 6; k++) {
            double c = -.6 + k * .23 + .07 * Math.sin(t * .21 + k * 1.7) + .03 * Math.sin(t * .53 + k * 2.9);
            double w = .028 + .026 * rnd(k, 7);
            double in = .14 + .16 * (.5 + .5 * Math.sin(t * (.31 + .12 * rnd(k, 8)) + k * 2.1));
            int lo = (int) Math.max(0, (c - 3 * w + .9) / 1.8 * 255), hi = (int) Math.min(255, (c + 3 * w + .9) / 1.8 * 255);
            for (int i = lo; i <= hi; i++) {
                double d = (i / 255.0 * 1.8 - .9 - c) / w;
                ray[i] += (float) (in * Math.exp(-d * d));
            }
        }
        for (int i = 0; i < 256; i++) oceanRayI[i] = (int) (ray[i] * 256);
        // caustic light at the grid points: two drifting, wobbling layers of the network, their bright edges summed
        double tw = t % 3600;
        int axo = (int) ((tw * 2.0 % 64) * 256), ayo = (int) ((tw * 1.3 % 64) * 256);
        int bxo = (int) ((64 - tw * 1.7 % 64) * 256), byo = (int) ((tw * 1.9 % 64) * 256);
        int st = 64 * g, st2 = 51 * g;
        int[] grid = oceanGrid, pow = oceanPow, wy = oceanWy, cau = oceanCau;
        for (int gx = 0; gx < gw; gx++) wy[gx] = (int) (Math.sin(gx * .085 * g + t * .8) * 2.2 * 256);
        for (int gy = 0; gy < gh; gy++) {
            int wxi = (int) (Math.sin(gy * .1 * g + t * 1.0) * 2.4 * 256);
            int fyA = gy * st + ayo, fyB = gy * st2 + byo;
            for (int gx = 0; gx < gw; gx++) {
                int wyi = wy[gx];
                int sx = gx * st + axo + wxi, sy = fyA + wyi;   // bilinear samples of the network, inlined
                int x0 = (sx >> 8) & 63, y0 = (sy >> 8) & 63, x1 = (x0 + 1) & 63, y1 = ((y0 + 1) & 63) << 6, ax = sx & 255, ay = sy & 255;
                y0 <<= 6;
                int a1 = ((cau[y0 + x0] * (256 - ax) + cau[y0 + x1] * ax) * (256 - ay) + (cau[y1 + x0] * (256 - ax) + cau[y1 + x1] * ax) * ay) >> 16;
                sx = fyB - wyi; sy = gx * st2 + bxo - wxi;   // the second layer: transposed, a little larger
                x0 = (sx >> 8) & 63; y0 = (sy >> 8) & 63; x1 = (x0 + 1) & 63; y1 = ((y0 + 1) & 63) << 6; ax = sx & 255; ay = sy & 255;
                y0 <<= 6;
                int a2 = ((cau[y0 + x0] * (256 - ax) + cau[y0 + x1] * ax) * (256 - ay) + (cau[y1 + x0] * (256 - ax) + cau[y1 + x1] * ax) * ay) >> 16;
                grid[gy * gw + gx] = pow[a1 + a2];
            }
        }
        int cw0 = cur.w, gRec = 65536 / (g * g), ncol = fw / g;
        int[] p = px, col = oceanCol, ra = oceanRa, rayI = oceanRayI, cws = oceanCwSky, cwf = oceanCwFg, rwr = oceanRwRow;
        boolean[] sky = cur.sky;
        int[] ks = oceanKs, kf = oceanKf;
        // light is worked out per 2x2 cell (the picture's own pixel-art grid), from a smooth field: no blocks show.
        // A cell whose four pixels match is blended once; otherwise (the moving turtle's rim) pixel by pixel.
        for (int y = 0; y + 1 < fh; y += 2) {
            int gy = y / g, fy = y - gy * g, r0 = gy * gw, r1 = r0 + gw;
            for (int gx = 0; gx < gw; gx++) col[gx] = grid[r0 + gx] * (g - fy) + grid[r1 + gx] * fy;
            int csk = cws[y], cfg = cwf[y], rw = rwr[y];
            for (int gx = 0, x = 0; gx < ncol; gx++) {
                int ca = col[gx], cd = col[gx + 1] - ca;
                for (int fx = 0; fx < g; fx += 2, x += 2) {
                    int cv = ((ca * g + cd * fx) * gRec) >> 16;
                    int a = ((cv * csk) >> 8) + ((rayI[ra[y * fw + x]] * rw) >> 8), b = (cv * cfg) >> 8;
                    ks[x] = a > 210 ? 210 : a;
                    kf[x] = b > 210 ? 210 : b;
                }
            }
            int row = (cur.s + y) * cw0 + cur.s, fi = y * fw;
            for (int x = 0; x + 1 < fw; x += 2) {
                if (ks[x] < 3 && kf[x] < 3) continue;
                int i0 = row + x, i1 = i0 + cw0;
                int d = p[i0];
                if (p[i0 + 1] == d && p[i1] == d && p[i1 + 1] == d && sky[fi + x] == sky[fi + fw + x + 1]) {
                    int kg = sky[fi + x] ? ks[x] : kf[x];
                    if (kg < 3) continue;
                    int kr = (kg * 196) >> 8, kb = (kg * 244) >> 8;
                    int r = (d >> 16) & 255, gr = (d >> 8) & 255, bl = d & 255;
                    r += ((255 - r) * kr) >> 8;
                    gr += ((255 - gr) * kg) >> 8;
                    bl += ((255 - bl) * kb) >> 8;
                    int c = 0xFF000000 | (r << 16) | (gr << 8) | bl;
                    p[i0] = c; p[i0 + 1] = c; p[i1] = c; p[i1 + 1] = c;
                } else {
                    for (int k = 0; k < 4; k++) {
                        int ii = (k < 2 ? i0 : i1) + (k & 1), si = fi + (k < 2 ? 0 : fw) + x + (k & 1);
                        int kg = sky[si] ? ks[x] : kf[x];
                        if (kg < 3) continue;
                        int kr = (kg * 196) >> 8, kb = (kg * 244) >> 8;
                        int e = p[ii];
                        int r = (e >> 16) & 255, gr = (e >> 8) & 255, bl = e & 255;
                        r += ((255 - r) * kr) >> 8;
                        gr += ((255 - gr) * kg) >> 8;
                        bl += ((255 - bl) * kb) >> 8;
                        p[ii] = 0xFF000000 | (r << 16) | (gr << 8) | bl;
                    }
                }
            }
        }
    }

    /** The underside of the surface: a calm rolling bright line with a few glints that come and go. */
    private static void oceanSurface(double t) {
        double u = unit();
        int fw = cur.fw(), fh = cur.fh(), cw0 = cur.w;
        int[] tab = oceanSurfT, p = px;
        for (int x = 0; x < fw; x++) {
            double ux = (x + .5) / u;
            double yl = (2.7 + .45 * Math.sin(ux * .5 + t * 1.1) + .22 * Math.sin(ux * 1.3 - t * 1.6)) * u;
            int yb = Math.min(fh - 1, (int) (yl + 3 * u));
            double k = 16 / u;
            for (int y = 0; y <= yb; y++) {
                int ti = (int) ((y + .5 - yl) * k) + 64;
                int a = tab[ti < 0 ? 0 : ti > 128 ? 128 : ti];
                if (a < 2) continue;
                int i = (cur.s + y) * cw0 + cur.s + x, d = p[i];
                int r = (d >> 16) & 255, g = (d >> 8) & 255, b = d & 255;
                r += ((255 - r) * a * 232) >> 16;
                g += ((255 - g) * a) >> 8;
                b += ((255 - b) * a * 250) >> 16;
                p[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        for (int i = 0; i < 5; i++) {
            double sx = 3 + i * 8.2 + rnd(i, 61) * 3 + Math.sin(t * .2 + i) * 1.5;
            double sy = 2.7 + .45 * Math.sin(sx * .5 + t * 1.1) + .22 * Math.sin(sx * 1.3 - t * 1.6);
            double b = twinkle(t, 2.6 + rnd(i, 62) * 2.2, rnd(i, 63));
            if (b > .03) oceanGlint(sx, sy, b);
        }
    }

    private static int[] oceanGlA, oceanGlC;  // the surface glint sprite: brightness and how white (x256)
    private static int oceanGlR;

    /** A four-pointed glint (like sparkle, from a precomputed sprite) at (ux, uy) units, brightness b. */
    private static void oceanGlint(double ux, double uy, double b) {
        double u = unit();
        if (oceanGlA == null || oceanGlR != (int) Math.ceil(1.9 * u) + 1) {
            int R = (int) Math.ceil(1.9 * u) + 1, n = 2 * R + 1;
            double lp = 1.9 * u, w = .55 * u;
            int[] ga = new int[n * n], gc = new int[n * n];
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
                double dx = x - R, dy = y - R, adx = Math.abs(dx), ady = Math.abs(dy);
                double rays = Math.max(Math.exp(-(dy * dy) / (w * w)) * Math.max(0, 1 - adx / lp),
                        Math.exp(-(dx * dx) / (w * w)) * Math.max(0, 1 - ady / lp));
                double c = Math.exp(-(dx * dx + dy * dy) / (w * w * 2.2));
                ga[y * n + x] = (int) (Math.min(1, Math.max(rays * .85, c)) * 256);
                gc[y * n + x] = (int) (Math.min(1, c * 1.2) * 256);
            }
            oceanGlA = ga; oceanGlC = gc; oceanGlR = R;
        }
        int R = oceanGlR, n = 2 * R + 1, cx = (int) (ux * u), cy = (int) (uy * u), bi = (int) (b * 256);
        int fw = cur.fw(), fh = cur.fh();
        for (int y = 0; y < n; y++) {
            int py = cy - R + y;
            if (py < 0 || py >= fh) continue;
            for (int x = 0; x < n; x++) {
                int qx = cx - R + x;
                if (qx < 0 || qx >= fw) continue;
                int a = (oceanGlA[y * n + x] * bi) >> 8;
                if (a < 2) continue;
                int wc = (oceanGlC[y * n + x] * bi) >> 8;   // ray colour bffcff toward white at the core
                int cr = 191 + ((64 * wc) >> 8), cb = 255, cg = 252 + ((3 * wc) >> 8);
                int i = (cur.s + py) * cur.w + cur.s + qx, d = px[i];
                int r = (d >> 16) & 255, g = (d >> 8) & 255, bl = d & 255;
                r += ((255 - r) * cr * a) >> 16;
                g += ((255 - g) * cg * a) >> 16;
                bl += ((255 - bl) * cb * a) >> 16;
                px[i] = 0xFF000000 | (r << 16) | (g << 8) | bl;
            }
        }
    }

    /** Now and then a manta ray glides far off through the upper water: a soft pale-dark silhouette, wings beating slowly. */
    private static void oceanManta(double t) {
        double per = 58, k = (t + 30) % per, speed = 2.4;
        double fx = -9 + k * speed;                      // distance travelled from the right edge
        if (fx > 50) return;
        double edge = Math.max(0, Math.min(1, (fx + 4) / 9)) * Math.max(0, Math.min(1, (44 - fx) / 9));
        if (edge <= 0) return;
        edge = edge * edge * (3 - 2 * edge);
        double u = unit(), cx = (40 - fx) * u, cy = (8.6 + Math.sin(t * .35) * .8) * u;
        double flap = .8 + .2 * Math.sin(t * 1.6);
        double W = 4.6 * flap * u, L = 3.4 * u;          // half span (up and down the face) and body length
        int x0 = (int) (cx - L - 2), x1 = (int) (cx + L * 2.2 + 2), y0 = (int) (cy - W - 2), y1 = (int) (cy + W + 2);
        for (int py = y0; py <= y1; py++) {
            double ly = py + .5 - cy, v = Math.abs(ly) / W;   // the wing's chord at this row: half length h about c
            double h = v < 1 ? L * .5 * Math.pow(1 - v, .8) + .3 * u : -1e9;
            double c = -v * v * L * .55 + Math.sin(t * 1.6 - v * 2) * v * .25 * u;
            boolean tailRow = Math.abs(ly) < .9 * u, finRow = Math.abs(Math.abs(ly) - .55 * u) < .3 * u;
            int col = ly < -W * .15 ? 0x1f6482 : 0x174f6c;
            for (int qx = x0; qx <= x1; qx++) {
                double lf = cx - (qx + .5);   // forward (it swims to the left)
                double cov = Math.max(0, Math.min(1, (h - Math.abs(lf - c)) * .9 + .5));
                double tl = -lf - L * .45;                         // the tail, a thin whip behind
                if (tailRow && tl > 0 && tl < L * 1.6) cov = Math.max(cov, Math.max(0, .9 - Math.abs(ly - Math.sin(t * 1.3 + tl / u) * .15 * u) * 1.4) * (1 - tl / (L * 1.6)));
                if (finRow && lf > L * .4 && lf < L * .62) cov = Math.max(cov, .8);   // head fins
                if (cov <= .01) continue;
                over(qx, py, col, cov * .62 * edge, true);
            }
        }
    }

    private static final double[][] oceanSrc = {{6.2, 45}, {26.8, 52.5}, {34.2, 50.5}};

    /** Thin streams of bubbles rising from the reef, wobbling, growing as they rise and fading near the top. */
    private static void oceanBubbles(double t) {
        double u = unit();
        for (int i = 0; i < 15; i++) {
            int si = i % oceanSrc.length, j = i / oceanSrc.length;
            double[] s = oceanSrc[si];
            double per = 10 + si * 1.7;
            double f = ((t / per + j / 5.0 + rnd(j, 32 + si) * .12) % 1 + 1) % 1;
            if (si == 1 && j >= 3) continue;
            double y = s[1] - f * (s[1] - 2);
            double x = s[0] + Math.sin(t * (1.7 + rnd(i, 33)) + i * 2.1) * .35 * Math.min(1, f * 5) + f * (si == 0 ? 1.6 : -1.2) * f;
            double r = (.4 + .3 * rnd(i, 35) + f * .45) * u;
            double fade = Math.min(1, f / .06) * Math.min(1, (1 - f) / .15) * .85;
            if (fade <= .01) continue;
            double cx = x * u, cy = y * u;
            int x0 = (int) (cx - r - 2), x1 = (int) (cx + r + 2), y0 = (int) (cy - r - 2), y1 = (int) (cy + r + 2);
            for (int py = y0; py <= y1; py++) {
                for (int qx = x0; qx <= x1; qx++) {
                    double dx = qx + .5 - cx, dy = py + .5 - cy;
                    double d2 = dx * dx + dy * dy;
                    if (d2 > (r + 1.2) * (r + 1.2)) continue;
                    double d = Math.sqrt(d2);
                    double rim = Math.max(0, 1 - Math.abs(d - r) / 1.1);
                    double a = d < r ? .16 + rim * .7 : rim * .7;
                    double hx = dx + r * .4, hy = dy + r * .4;
                    if (hx * hx + hy * hy < r * r * .1 + .3) a = 1;   // the glint, upper left
                    glow(qx, py, 0xdcfffa, a * fade, true);
                }
            }
        }
    }

    /**
     * A school of n fish crossing the face (dir 1 = to the right) at height y units, one pass every per seconds
     * (offset off seconds), len units long. style 0: soft dark silhouettes; 1: bright reef fish. Behind the turtle/reef.
     * They start off the face and fade in at the edges.
     */
    private static void oceanSchool(double t, double off, double per, double speed, double y, int dir, int n, double len,
                                    int col, double alpha, int style) {
        double cyc = Math.floor((t + off) / per), k = (t + off) - cyc * per;
        double travel = 40 + 30;
        if (k * speed > travel + 14) return;
        double lead = -8 + k * speed;               // distance travelled by the school's lead fish from the left
        double yy = y + (rnd(cyc, 41 + style) - .5) * 5;
        double u = unit();
        for (int j = 0; j < n; j++) {
            double back = j * 2.8 + rnd(j, 42 + style) * 1.6;           // how far behind the lead
            double side = (j % 2 == 0 ? 1 : -1) * (j * .8 + rnd(j, 43 + style) * 1.4);
            double fx = lead - back;
            if (fx < -5 || fx > 45) continue;
            double edge = Math.max(0, Math.min(1, (fx + 2) / 7)) * Math.max(0, Math.min(1, (42 - fx) / 7));
            if (edge <= 0) continue;
            double x = dir > 0 ? fx : 40 - fx;
            double fy = yy + side + Math.sin(t * 1.3 + j * 1.9) * .5;
            double l = len * (.8 + .4 * rnd(j, 44 + style));
            oceanFish(x, fy, l, dir, t * 9 + j * 2.3, col, alpha * edge * edge * (3 - 2 * edge), style, u);
        }
    }

    private static void oceanFish(double ux, double uy, double len, int dir, double wag, int col, double alpha, int style, double u) {
        double cx = ux * u, cy = uy * u, a = len * .5 * u, bb = len * .22 * u, tl = len * .4 * u;
        double sw = Math.sin(wag) * .25;
        int x0 = (int) (cx - a - tl - 2), x1 = (int) (cx + a + tl + 2), y0 = (int) (cy - bb - tl * .7 - 2), y1 = (int) (cy + bb + tl * .7 + 2);
        for (int py = y0; py <= y1; py++) {
            for (int qx = x0; qx <= x1; qx++) {
                double lx = (qx + .5 - cx) * dir, ly = py + .5 - cy;   // lx: forward
                double e2 = lx * lx / (a * a) + ly * ly / (bb * bb);
                if (e2 > 2.3 && (-lx - a * .8 <= 0 || -lx - a * .8 >= tl)) continue;
                double e = Math.sqrt(e2);
                double cov = Math.max(0, Math.min(1, (1 - e) * bb * 1.2 + .5));
                // tail: a fan behind the body that swings with the wag
                double tx = -lx - a * .8;                      // how far behind the tail root
                boolean tail = false;
                if (tx > 0 && tx < tl) {
                    double ty = ly - sw * tx;
                    double half = bb * .25 + tx * .75;
                    double notch = tx > tl * .6 ? Math.abs(ty) / half : 1;
                    if (Math.abs(ty) < half && notch > .3) {
                        double tc = Math.min(1, (half - Math.abs(ty)) * 1.2);
                        if (tc > cov) { cov = tc; tail = true; }
                    }
                }
                if (cov <= .01) continue;
                int c = col;
                if (style == 0) {
                    if (ly < -bb * .2 && e < 1) c = mix(col, 0x3a8aa8, .45);          // light on the back
                } else {
                    if (ly < -bb * .25 && e < 1) c = mix(col, 0xfff6c0, .55);         // lit back
                    double st = lx / a;
                    if (st > .05 && st < .3 && e < .95) c = 0x23507a;                 // a blue band
                    if (tail) c = mix(col, 0xff9a30, .55);
                    if (e > .8 && e < 1.15 && !tail) c = mix(c, 0xfff8d0, .6);        // a bright rim
                    if (Math.abs(lx - a * .6) < .9 && Math.abs(ly + bb * .1) < .9) c = 0x101820;  // eye
                }
                over(qx, py, c, cov * alpha, true);
            }
        }
    }

    // ------------------------------------------------------------------ ember (volcano)

    /** The lava pixels of the ember picture: texture index, heat 0..1, wave phase; and a sine table. */
    private static int[] emberIdx;
    private static float[] emberHeat, emberPh;
    private static boolean[] emberFlow;
    private static Cape emberFor;
    private static double[] emberShW;
    private static final double[] emberSinT = new double[4096];
    static { for (int i = 0; i < 4096; i++) emberSinT[i] = Math.sin(i * Math.PI * 2 / 4096); }

    private static double emberSin(double a) {
        return emberSinT[((int) Math.floor(a * (4096 / (Math.PI * 2)))) & 4095];
    }

    private static double emberSmooth(double e0, double e1, double v) {
        double k = (v - e0) / (e1 - e0);
        k = k < 0 ? 0 : k > 1 ? 1 : k;
        return k * k * (3 - 2 * k);
    }

    /** Like dot(), but a cheap polynomial falloff (no exp) cut at 1.8 radii. */
    private static void emberDot(double ux, double uy, double r, int rgb, double a, boolean onlySky) {
        if (a <= 0.004) return;
        double u = unit(), cx = ux * u, cy = uy * u, rp = Math.max(.6, r * u), R = rp * 1.8, R2 = R * R;
        int x0 = (int) Math.floor(cx - R), x1 = (int) Math.ceil(cx + R);
        int y0 = (int) Math.floor(cy - R), y1 = (int) Math.ceil(cy + R);
        for (int y = y0; y <= y1; y++) {
            double dy = y + .5 - cy, dy2 = dy * dy;
            if (dy2 >= R2) continue;
            for (int x = x0; x <= x1; x++) {
                double dx = x + .5 - cx, d2 = dx * dx + dy2;
                if (d2 >= R2) continue;
                double f = 1 - d2 / R2;
                glow(x, y, rgb, a * f * f * f * f, onlySky);
            }
        }
    }

    private static void emberLoad() {
        Cape c = cur;
        int fw = c.fw(), fh = c.fh(), n = 0;
        double u = unit();
        int[] idx = new int[fw * fh];
        float[] heat = new float[fw * fh], ph = new float[fw * fh];
        boolean[] flow = new boolean[fw * fh];
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) {
                if (c.sky[y * fw + x]) continue;
                int i = (c.s + y) * c.w + c.s + x, b = c.base[i];
                int r = (b >> 16) & 255, g = (b >> 8) & 255, bl = b & 255;
                if (r < 115 || r - bl < 70) continue;
                double uy = y / u, ux = x / u;
                idx[n] = i;
                heat[n] = (float) Math.min(1, (r + g * 1.5) / (255 * 2.2));
                boolean f = uy < 52;   // on the volcano: the glow runs downhill; below: the cracks breathe
                flow[n] = f;
                ph[n] = (float) (f ? uy * .55 + rnd(Math.floor(ux), 3) * .4 : ux * .21 + uy * .17 + rnd(Math.floor(ux / 3), Math.floor(uy / 3)) * 2.5);
                n++;
            }
        }
        emberIdx = java.util.Arrays.copyOf(idx, n);
        emberHeat = java.util.Arrays.copyOf(heat, n);
        emberPh = java.util.Arrays.copyOf(ph, n);
        emberFlow = java.util.Arrays.copyOf(flow, n);
        emberFor = c;
    }

    /**
     * Ember: a volcano at night. The lava rivers glow in waves running downhill, the cracks in the rock breathe with
     * heat, the air shimmers over the crater, embers rise and fade, and now and then the crater throws up a few
     * lava bombs.
     */
    private static void ember(double t) {
        if (emberFor != cur) emberLoad();
        int[] base = cur.base;
        // lava: brighter and yellower where the heat wave passes
        for (int k = 0; k < emberIdx.length; k++) {
            double s = emberFlow[k] ? emberSin(emberPh[k] - t * 2.2) : emberSin(emberPh[k] - t * .9) * .6 + emberSin(emberPh[k] * 1.7 + t * .6) * .4;
            s = .5 + .5 * s;
            double h = emberHeat[k], gain, yel;
            if (emberFlow[k]) {   // a sharper crest running downhill: dim trough, bright yellow front
                s = s * s * (3 - 2 * s);
                s *= s;
                gain = .65 + .7 * s;
                yel = 60 * s * (.4 + .6 * h);
            } else {
                gain = .75 + .45 * s;
                yel = 22 * s * h;
            }
            int b = base[emberIdx[k]];
            int r = (int) (((b >> 16) & 255) * gain), g = (int) (((b >> 8) & 255) * gain + yel), bl = (int) ((b & 255) * gain + yel * .25);
            r = r > 255 ? 255 : r; g = g > 255 ? 255 : g; bl = bl > 255 ? 255 : bl;
            px[emberIdx[k]] = 0xFF000000 | (r << 16) | (g << 8) | bl;
        }
        // heat shimmer over the crater: rows of sky pulled sideways
        double u = unit();
        int fw = cur.fw();
        int x0 = (int) (9 * u), x1 = (int) (31 * u), y0 = (int) (6 * u), y1 = (int) (29 * u);
        if (emberShW == null || emberShW.length != fw) {
            emberShW = new double[fw];
            for (int x = 0; x < fw; x++) emberShW[x] = emberSmooth(x0, x0 + 6 * u, x) * emberSmooth(x1, x1 - 6 * u, x);
        }
        for (int y = y0; y < y1; y++) {
            double uy = y / u;
            double amp = 3.0 * u / 4 * emberSmooth(6, 16, uy) * emberSmooth(29.5, 25, uy) * (1 + .6 * emberSmooth(18, 27, uy));
            if (amp < .05) continue;
            double off = amp * (emberSin(uy * 1.3 - t * 4.1) * .65 + emberSin(uy * 2.9 + t * 2.7) * .35);
            int io = (int) Math.floor(off);
            double fr = off - io;
            int row = (cur.s + y) * cur.w + cur.s;
            for (int x = x0; x < x1; x++) {
                if (!cur.sky[y * fw + x]) continue;
                double w = emberShW[x];
                if (w <= 0) continue;
                int sx = x + io;
                if (sx < 0 || sx + 1 >= fw) continue;
                int a = base[row + sx], b = base[row + sx + 1];
                int m = mix(a, b, fr);
                px[row + x] = 0xFF000000 | (w >= 1 ? m : mix(px[row + x], m, w));
            }
        }
        // the crater's glow breathes
        double pulse = .5 + .5 * emberSin(t * 1.1) * .7 + .15 * emberSin(t * 2.9);
        emberDot(20, 28.5, 3.2, 0xff7a2a, .22 * pulse, true);
        // embers rising and fading
        for (int i = 0; i < 36; i++) {
            double period = 3.2 + rnd(i, 1) * 3.2, q = t / period + rnd(i, 2);
            double cyc = Math.floor(q), a = q - cyc;
            boolean crater = i < 20;
            double sx, sy, hgt, lean;
            if (crater) {
                sx = 20 + (rnd(i, cyc) - .5) * 5; sy = 29.5;
                hgt = 16 + rnd(cyc, i) * 18; lean = 2 + rnd(i + 7, cyc) * 7;
            } else {
                sx = 2 + rnd(i, cyc) * 36; sy = 55 + rnd(cyc, i + 3) * 8;   // sparks off the lava field: they stay low
                hgt = 2.5 + rnd(cyc, i) * 3.5; lean = (rnd(i + 5, cyc) - .4) * 2.5;
            }
            double rise = hgt * (1 - Math.pow(1 - a, 1.6));
            double x = sx + lean * a + emberSin(t * (1.1 + rnd(i, 4)) + i * 2.1) * .9 * a;
            double y = sy - rise;
            double b = emberSmooth(0, .1, a) * (1 - emberSmooth(.45, 1, a));
            b *= .78 + .22 * emberSin(t * (7 + rnd(i, 6) * 5) + i * 3);
            int col = a < .4 ? mix(0xfff0a0, 0xff9a30, a / .4) : mix(0xff9a30, 0xd8381a, (a - .4) / .6);
            double size = .3 + rnd(i, 8) * .26;
            emberDot(x, y, size, col, b, false);
            if (size > .38) emberDot(x, y, 1.2, 0xff5a1a, b * .3, false);
        }
        // now and then: lava bombs thrown out of the crater
        double bp = 7.3, bq = t / bp, bc = Math.floor(bq), bt = (bq - bc) * bp;
        if (bt < 1.9) {
            double fl = emberSmooth(0, .06, bt) * (1 - emberSmooth(.08, .7, bt));   // a flash at the crater on launch
            emberDot(20, 29, 5.5, 0xffb050, .45 * fl, true);
            emberDot(20, 29.2, 2.2, 0xfff0c0, .6 * fl, false);
            int nb = 3 + (int) (rnd(bc, 9) * 3);
            for (int j = 0; j < nb; j++) {
                double vx = (rnd(bc, j) - .5) * 14, vy = -(11 + rnd(j, bc) * 6), tt = bt;
                double x = 20 + vx * tt, y = 29 + vy * tt + 9 * tt * tt;
                double b = emberSmooth(0, .12, tt) * (1 - emberSmooth(1.0, 1.85, tt));
                emberDot(x, y, .42, 0xffe9a0, b, false);
                emberDot(x, y, 1.4, 0xff6a1a, b * .3, false);
                for (int k = 1; k <= 4; k++) {   // a short glowing trail
                    double pt = tt - k * .045;
                    if (pt < 0) break;
                    emberDot(20 + vx * pt, 29 + vy * pt + 9 * pt * pt, .3, 0xff8a2a, b * (1 - k / 5.0) * .6, false);
                }
            }
        }
    }

    // ------------------------------------------------------------------ sky lanterns over a lake at dusk

    /** The water line of the lantern cape, in units. */
    private static final double lanternWater = 44;
    /** The near lanterns that hover and bob: x, y, width (units), phase. */
    private static final double[][] lanternNear = {{29.5, 17.5, 2.0, .3}, {11, 28, 2.6, .7}, {21, 21.5, 3.8, 0}};

    /**
     * Sky lanterns: three big ones hover and bob in front, small ones rise from behind the hills and fade into the
     * dusk. Each glows and flickers softly; their light shimmers on the lake.
     */
    private static void lantern(double t) {
        // small lanterns drifting up from the far shore, smaller and fainter as they rise away
        for (int i = 0; i < 16; i++) {
            double per = 26 + rnd(i, 11) * 18;
            double k = t / per + rnd(i, 12);
            k -= Math.floor(k);
            double y = 42.5 - k * 47;
            double x = 2 + rnd(i, 13) * 36 + (rnd(i, 14) - .5) * 10 * k + Math.sin(t * (.25 + rnd(i, 15) * .2) + i * 2.3) * .8;
            double w = (.75 + rnd(i, 16) * .55) * (1 - .45 * k);
            double a = Math.min(1, k / .08) * Math.min(1, (1 - k) / .35);
            if (a <= 0) continue;
            double b = lanternFlicker(t, i + 10);
            lanternReflect(x, y, w, a * .8 * b, t, i);
            lanternHalo(x, y + w * .5, w * 2.0, a * .5 * b);
            lanternBody(x, y, w, b, a);
        }
        for (int i = 0; i < lanternNear.length; i++) {
            double[] q = lanternNear[i];
            double x = q[0] + Math.sin(t * .31 + q[3] * 6.28) * .9;
            double y = q[1] + Math.sin(t * .43 + q[3] * 9.1) * 1.3;
            double b = lanternFlicker(t, i);
            lanternReflect(x, y, q[2], 1.3 * b, t, i + 40);
            lanternHalo(x, y + q[2] * .35, q[2] * 2.1, .75 * b);
            lanternBody(x, y, q[2], b, 1);
        }
        // glints of the afterglow on the water, coming and going
        double u = unit();
        for (int i = 0; i < 9; i++) {
            double gb = twinkle(t, 2.4 + rnd(i, 21) * 2.6, rnd(i, 22));
            double gx = 22 + (rnd(i, 23) - .5) * 22 + Math.sin(t * .4 + i) * .6;
            double gy = lanternWater + 1 + rnd(i, 24) * 12;
            int px0 = (int) (gx * u), py0 = (int) (gy * u);
            int len = 2 + (int) (rnd(i, 25) * 3);
            for (int k = -len; k <= len; k++) glow(px0 + k, py0, 0xffc890, gb * .2 * (1 - Math.abs(k) / (len + 1.0)), true);
        }
    }

    /** 0.8..1, a slow soft flicker of a lantern's flame. */
    private static double lanternFlicker(double t, int i) {
        return .88 + .06 * Math.sin(t * 2.3 + i * 1.9) + .06 * Math.sin(t * 3.7 + i * 4.1) * Math.sin(t * .9 + i);
    }

    /** A soft warm glow of radius r units around (ux, uy). */
    private static void lanternHalo(double ux, double uy, double r, double a) {
        double u = unit(), cx = ux * u, cy = uy * u, rp = r * u, rr = rp * rp;
        int x0 = (int) Math.floor(cx - rp), x1 = (int) Math.ceil(cx + rp);
        int y0 = (int) Math.floor(cy - rp), y1 = (int) Math.ceil(cy + rp);
        for (int y = y0; y <= y1; y++) {
            double dy = y + .5 - cy;
            for (int x = x0; x <= x1; x++) {
                double dx = x + .5 - cx, d = (dx * dx + dy * dy) / rr;
                if (d >= 1) continue;
                double f = (1 - d) * (1 - d) * (1 - d);
                glow(x, y, mix(0xd8602a, 0xffb050, f), a * f, true);
            }
        }
    }

    /** A paper lantern of top width w units centred at (ux, uy): lit from its flame at the bottom. */
    private static void lanternBody(double ux, double uy, double w, double b, double a) {
        double u = unit(), cx = ux * u, hwp = w * .5 * u, hp = w * 1.25 * u, top = uy * u - hp * .5;
        int x0 = (int) Math.floor(cx - hwp - 1), x1 = (int) Math.ceil(cx + hwp + 1);
        int y0 = (int) Math.floor(top - 1), y1 = (int) Math.ceil(top + hp + 1);
        for (int y = y0; y <= y1; y++) {
            double v = (y + .5 - top) / hp;
            if (v < -.2 || v > 1.2) continue;
            double vc = Math.max(0, Math.min(1, v));
            double hw = hwp * (1 - .22 * vc);
            if (vc < .12) hw -= (1 - vc / .12) * (1 - vc / .12) * hwp * .35;   // rounded shoulders
            double dyEdge = Math.min(v * hp, (1 - v) * hp);
            for (int x = x0; x <= x1; x++) {
                double dx = x + .5 - cx;
                double cov = Math.min(hw - Math.abs(dx), dyEdge) + .5;
                if (cov <= 0) continue;
                if (cov > 1) cov = 1;
                double s = Math.abs(dx) / Math.max(.5, hw);
                int c = mix(0xe0602a, 0xffcf78, Math.pow(vc, 1.3));
                c = mix(c, 0xfff2c8, Math.max(0, 1 - s * s) * vc * vc * .75);
                c = mix(c, 0xa83c1e, Math.min(1, s * s * s) * .55);
                if (vc < .14) c = mix(c, 0x8c2e18, .45 * (1 - vc / .14));
                if (vc > .9) c = mix(c, 0xffe8b0, .5);
                c = mix(0x7a2a14, c, b);
                over(x, y, c, cov * a, true);
            }
        }
        if (hp < 12) return;
        // the open bottom: a darker rim of the paper, the wire frame's ribs, and the hot little flame just inside
        int by = (int) Math.floor(top + hp - .5), bw = (int) Math.round(hwp * .78);
        int cxi = (int) Math.floor(cx);
        for (int x = -bw; x <= bw; x++) over(cxi + x, by, 0x6e2410, a * .8 * (1 - .3 * Math.abs(x) / (bw + 1.0)), true);
        for (int s = -1; s <= 1; s += 2) {   // two faint vertical ribs
            int rx = (int) Math.floor(cx + s * hwp * .45);
            for (int y = (int) (top + hp * .2); y < by; y++) over(rx, y, 0xb04a22, a * .18, true);
        }
        double fy = top + hp * .86, fr = Math.max(1.6, hwp * .22);
        for (int y = (int) (fy - fr * 1.6); y <= (int) (fy + fr); y++)
            for (int x = (int) (cx - fr - 1); x <= (int) (cx + fr + 1); x++) {
                double dx = (x + .5 - cx) / fr, dy = (y + .5 - fy) / (y + .5 < fy ? fr * 1.6 : fr);
                double d = dx * dx + dy * dy;
                if (d >= 1) continue;
                over(x, y, mix(0xffd070, 0xffffe8, 1 - d), a * (1 - d) * (.6 + .4 * b), true);
            }
    }

    /** The lantern's light on the lake: a broken, shimmering streak below its mirror point. */
    private static void lanternReflect(double ux, double uy, double w, double a, double t, int i) {
        double ry = lanternWater + (lanternWater - uy) * .5;
        double u = unit(), wl = lanternWater * u + 2;
        double len = (2.0 + w * 1.6) * u, cy = ry * u, fw = cur.fw();
        a *= .45 + .55 * Math.min(1, (lanternWater - uy) / 10);
        int y0 = (int) Math.max(wl, Math.floor(cy - len * .5)), y1 = (int) Math.ceil(cy + len);
        for (int y = y0; y <= y1; y++) {
            double f = (y + .5 - cy) / (y + .5 < cy ? len * .5 : len);
            double fall = 1 - Math.abs(f);
            if (fall <= 0) continue;
            double rip = .6 + .4 * Math.sin(y * .95 - t * 2.4 + i * 1.7);
            double sx = ux * u + Math.sin(y * .21 + t * 1.2 + i) * w * .05 * u + Math.sin(y * .8 - t * 2.1 + i) * .35;
            double hw = w * u * (.22 + .14 * fall) * (.75 + .25 * rip);
            double al = a * fall * fall * rip;
            int x0 = (int) Math.floor(sx - hw - 1), x1 = (int) Math.ceil(sx + hw + 1);
            for (int x = Math.max(0, x0); x <= x1 && x < fw; x++) {
                double e = 1 - Math.abs(x + .5 - sx) / (hw + 1);
                if (e <= 0) continue;
                glow(x, y, 0xffb060, al * e * e, true);
            }
        }
    }

    // ------------------------------------------------------------------ thunderstorm

    /** Per face pixel, how much the lightning flash lights it (precomputed once per picture). */
    private static float[] stormGain;
    private static int[] stormGainFor;
    /** Per face column, how near it is to the bolt (filled each flash frame). */
    private static float[] stormCol;
    /** The current bolt: its points (units), and its fork, made once per strike. */
    private static final int STORM_N = 17, STORM_RN = 5;
    private static final double[] stormBx = new double[STORM_N], stormBy = new double[STORM_N];
    private static final double[] stormRx = new double[STORM_RN], stormRy = new double[STORM_RN];
    private static double stormCyc = -1;
    private static final double STORM_PERIOD = 4.3, STORM_HOR = 44, STORM_LX = 28.5, STORM_LY = 29.7;

    /**
     * Flash lighting per pixel: cloud undersides the most (how close a cloud pixel is to the cloud's lower edge),
     * the open sky and the sea less, and the rock and tower only along edges facing the bolt (the left).
     */
    private static void stormPrepare() {
        int fw = cur.fw(), fh = cur.fh();
        if (stormGainFor == cur.base && stormGain != null && stormGain.length == fw * fh) return;
        stormGain = new float[fw * fh];
        stormCol = new float[fw];
        double u = unit();
        int hor = (int) (STORM_HOR * u);
        for (int x = 0; x < fw; x++) {
            int down = 1000;   // pixels from here down to open sky, scanning bottom-up
            for (int y = fh - 1; y >= 0; y--) {
                boolean sky = cur.sky[y * fw + x];
                down = sky ? 0 : down + 1;
                int c = cur.base[(cur.s + y) * cur.w + cur.s + x];
                double lum = (((c >> 16) & 255) * .3 + ((c >> 8) & 255) * .55 + (c & 255) * .15) / 255.0;
                double w;
                if (y < hor) {
                    if (sky) w = .5 + .6 * lum;
                    else {
                        double belly = Math.exp(-down / (5 * u));
                        w = .25 + 1.1 * lum + 1.0 * belly;
                    }
                } else if (sky) {
                    w = .55 * (1 - (y - hor) / (22.0 * u)) + .1;   // the sea, fading to the front
                } else {
                    // rock and tower: lit rim where the sky is close on the left or above
                    int rim = 0;
                    for (int k = 1; k <= (int) (1.6 * u) && rim == 0; k++) {
                        if (x - k >= 0 && cur.sky[y * fw + x - k]) rim = k;
                        else if (y - k >= 0 && cur.sky[(y - k) * fw + x]) rim = k;
                    }
                    w = rim > 0 ? 1.4 * (1 - (rim - 1) / (1.6 * u)) : .08;
                }
                stormGain[y * fw + x] = (float) Math.max(0, w);
            }
        }
        // soften: blur along rows and down columns, so small gaps in the clouds do not make streaks
        int rb = (int) (2 * u);
        float[] tmp = new float[Math.max(fw, fh)];
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) { double s = 0; int n = 0; for (int k = -rb; k <= rb; k++) { int xx = x + k; if (xx >= 0 && xx < fw) { s += stormGain[y * fw + xx]; n++; } } tmp[x] = (float) (s / n); }
            System.arraycopy(tmp, 0, stormGain, y * fw, fw);
        }
        for (int x = 0; x < fw; x++) {
            for (int y = 0; y < fh; y++) { double s = 0; int n = 0; for (int k = -rb; k <= rb; k++) { int yy = y + k; if (yy >= 0 && yy < fh) { s += stormGain[yy * fw + x]; n++; } } tmp[y] = (float) (s / n); }
            for (int y = 0; y < fh; y++) stormGain[y * fw + x] = tmp[y];
        }
        stormGainFor = cur.base;
    }

    /** A jagged bolt from inside the storm cell down to the sea, new for every strike: kinks alternate side. */
    private static void stormBolt(double cyc) {
        if (cyc == stormCyc) return;
        stormCyc = cyc;
        double x0 = 6 + rnd(cyc, 1) * 12, drift = (rnd(cyc, 2) - .5) * 4;
        double y0 = 21, y1 = STORM_HOR + .2;
        // a few big turns (alternating side, uneven size) with small alternating wiggles between them
        double side = rnd(cyc, 5) < .5 ? -1 : 1;
        double prevM = 0, nextM = side * (1.5 + rnd(cyc, 20) * 2.2);
        int seg = 4;
        for (int j = 0; j < STORM_N; j++) {
            double f = j / (double) (STORM_N - 1);
            int m = j / seg;
            if (j % seg == 0 && j > 0) { prevM = nextM; side = -side; nextM = side * (1.2 + rnd(cyc, 20 + m) * 2.6); }
            double g = (j % seg) / (double) seg;
            double major = prevM + (nextM - prevM) * g;
            if (j == 0) major = 0;
            double wig = (j == 0 || j == STORM_N - 1) ? 0 : ((j & 1) == 0 ? 1 : -1) * (.25 + rnd(cyc, 10 + j) * .75);
            stormBx[j] = x0 + drift * f + major + wig;
            stormBy[j] = y0 + (y1 - y0) * f + (j > 0 && j < STORM_N - 1 ? (rnd(cyc, 30 + j) - .5) * .9 : 0);
        }
        // the fork leaves the trunk below the cloud base and spreads away from it
        int from = 7 + (int) (rnd(cyc, 3) * 3);
        double dir = stormBx[STORM_N - 1] > stormBx[from] ? -1 : 1;
        stormRx[0] = stormBx[from];
        stormRy[0] = stormBy[from];
        for (int j = 1; j < STORM_RN; j++) {
            stormRx[j] = stormRx[j - 1] + dir * (1.2 + rnd(cyc, 50 + j) * 1.4) * (j % 2 == 1 ? 1.3 : .5);
            stormRy[j] = stormRy[j - 1] + 1.3 + rnd(cyc, 60 + j) * 1.2;
        }
    }

    /** One straight antialiased piece of a bolt: a white core of width core (pixels) and a violet glow. */
    private static void stormSeg(double x0, double y0, double x1, double y1, double a, double core, double halo) {
        double u = unit();
        double ax = x0 * u, ay = y0 * u, bx = x1 * u, by = y1 * u;
        double ex = bx - ax, ey = by - ay, ll = ex * ex + ey * ey;
        double rad = halo * 1.5 + core, rad2 = rad * rad;
        int xa = (int) Math.floor(Math.min(ax, bx) - rad), xb = (int) Math.ceil(Math.max(ax, bx) + rad);
        int ya = (int) Math.floor(Math.min(ay, by) - rad), yb = (int) Math.ceil(Math.max(ay, by) + rad);
        for (int y = ya; y <= yb; y++) {
            for (int x = xa; x <= xb; x++) {
                double qx = x + .5 - ax, qy = y + .5 - ay;
                double h = ll > 0 ? Math.max(0, Math.min(1, (qx * ex + qy * ey) / ll)) : 0;
                double dx = qx - ex * h, dy = qy - ey * h, d2 = dx * dx + dy * dy;
                if (d2 > rad2) continue;
                double d = Math.sqrt(d2);
                double c = Math.max(0, Math.min(1, core * .5 + .5 - d));
                double g = Math.exp(-d2 / (halo * halo));
                if (c > .004) glow(x, y, 0xffffff, a * c, true);
                if (g > .02) glow(x, y, 0xa49cff, a * g * .28, true);
            }
        }
    }

    /** Rain, a lighthouse beam sweeping round, and a lightning strike every few seconds. */
    private static void storm(double t) {
        stormPrepare();
        int fw = cur.fw(), fh = cur.fh();
        double u = unit();

        // ---- lightning: when, and how bright (strike, dim, a second pulse, a soft afterglow)
        double cyc = Math.floor(t / STORM_PERIOD);
        double k = t - cyc * STORM_PERIOD - (.3 + rnd(cyc, 7) * 1.4);
        double fl = 0, bolt = 0;
        if (k >= 0 && k < 1.3) {
            double s1 = k < .04 ? k / .04 : Math.exp(-(k - .04) / .08);
            double s2 = .85 * Math.exp(-Math.pow((k - .24) / .06, 2));
            double tail = .3 * Math.exp(-k / .4) * Math.min(1, k / .05);
            fl = Math.min(1, s1 + s2 + tail);
            bolt = Math.min(1, Math.max(s1, s2 * 1.15) * 1.3 + .3 * Math.max(0, 1 - k / .36));
            stormBolt(cyc);
        }

        // ---- the flash lights the scene: the cloud bellies the most, nearest the bolt
        if (fl > .01) {
            double bx = (stormBx[0] + stormBx[STORM_N - 1]) * .5 * u, sig = 18 * u;
            for (int x = 0; x < fw; x++) {
                double dx = (x - bx) / sig;
                stormCol[x] = (float) (.4 + .6 * Math.exp(-dx * dx));
            }
            double str = fl * .85;
            for (int y = 0; y < fh; y++) {
                int row = (cur.s + y) * cur.w + cur.s, gr = y * fw;
                for (int x = 0; x < fw; x++) {
                    double a = str * stormGain[gr + x] * stormCol[x];
                    if (a <= .004) continue;
                    if (a > .72) a = .72;
                    int d = px[row + x];
                    int r = (d >> 16) & 255, g = (d >> 8) & 255, b = d & 255;
                    r += (int) ((222 - r) * a);
                    g += (int) ((220 - g) * a);
                    b += (int) ((255 - b) * a);
                    px[row + x] = 0xFF000000 | (Math.max(0, r) << 16) | (Math.max(0, g) << 8) | Math.max(0, b);
                }
            }
        }

        // ---- the lighthouse beam: a cone sweeping round, behind the clouds and the tower
        double ang = t * Math.PI * 2 / 7.0;
        double cs = Math.cos(ang), sn = Math.sin(ang);
        double len = 30 * Math.abs(cs);
        double beamA = .5 * Math.min(1, Math.abs(cs) * 2.2) * (1 - .25 * fl);
        if (len > 1.5 && beamA > .01) {
            double dir = cs < 0 ? -1 : 1;
            int x0 = (int) Math.floor(STORM_LX * u), x1 = (int) Math.floor((STORM_LX + dir * len) * u);
            if (x1 < x0) { int tt = x0; x0 = x1; x1 = tt; }
            x0 = Math.max(0, x0); x1 = Math.min(fw - 1, x1);
            double tilt = .06 * dir;   // the cone dips a little towards the sea
            for (int x = x0; x <= x1; x++) {
                double dist = Math.abs((x + .5) / u - STORM_LX);
                if (dist < 1.2) continue;
                double along = dist / len;
                double hw = .35 + .17 * dist;
                double cy = STORM_LY + dist * Math.abs(tilt);
                double ai = beamA * Math.pow(1 - along, 1.4) * Math.min(1, (dist - 1.2) / 1.5);
                if (ai <= .004) continue;
                int ya = Math.max(0, (int) ((cy - hw * 1.6) * u)), yb = Math.min(fh - 1, (int) ((cy + hw * 1.6) * u) + 1);
                for (int y = ya; y <= yb; y++) {
                    double v = ((y + .5) / u - cy) / hw;
                    double a = ai * (Math.exp(-v * v * 1.8) * .75 + Math.exp(-v * v * 12) * .35);
                    if (a > .004) glow(x, y, 0xffe0a0, a, true);
                }
            }
        }
        double flare = .25 + .75 * Math.pow(Math.max(0, sn), 6);
        dot(STORM_LX, STORM_LY, 3.2, 0xffc070, .32 * flare, true);
        dot(STORM_LX, STORM_LY, 1.0, 0xfff4d0, .55 * flare, false);
        // the lower window flickers like a lamp inside
        double fk = .55 + .25 * Math.sin(t * 7.3) * Math.sin(t * 2.9 + 1) + .2 * Math.sin(t * 13.1 + 2);
        dot(STORM_LX - .1, 45, .9, 0xffb050, .35 * fk, false);

        // ---- the bolt, its fork, and the strike on the sea
        if (bolt > .01) {
            for (int j = 0; j < STORM_N - 1; j++) {
                double w = 2.0 - j * .06;
                stormSeg(stormBx[j], stormBy[j], stormBx[j + 1], stormBy[j + 1], bolt, w, 2.6 + bolt * 2.5);
            }
            for (int j = 0; j < STORM_RN - 1; j++) {
                double fa = bolt * .85 * (1 - j / (double) STORM_RN);
                stormSeg(stormRx[j], stormRy[j], stormRx[j + 1], stormRy[j + 1], fa, 1.3 - j * .2, 2.0);
            }
            double sx = stormBx[STORM_N - 1];
            dot(sx, STORM_HOR + .1, 3.0, 0xc8d0ff, .55 * bolt, true);   // the splash of light
            dot(sx, STORM_HOR + .1, 1.0, 0xffffff, .8 * bolt, true);
            // its reflection: a wavering streak down the sea
            for (int y = (int) (STORM_HOR * u) + 1; y < (int) ((STORM_HOR + 11) * u); y++) {
                double f = (y / u - STORM_HOR) / 11;
                double wx = sx + Math.sin(y * .9 + t * 3) * (.3 + f * 1.2);
                double a = bolt * .7 * (1 - f) * (1 - f);
                int cx = (int) Math.floor(wx * u);
                double fr = wx * u - cx;
                glow(cx - 1, y, 0xdde4ff, a * (1 - fr) * .7, true);
                glow(cx, y, 0xffffff, a, true);
                glow(cx + 1, y, 0xdde4ff, a * fr * .7 + a * .3, true);
            }
            dot(stormBx[0], 25.5, 6, 0x9a94d0, .3 * bolt, false);   // the cloud base lit from inside
        }

        // ---- rain: thin slanted streaks; near drops longer and brighter in the lower half
        for (int i = 0; i < 70; i++) {
            double near = rnd(i, 1);
            boolean front = i < 14;
            double speed = (front ? 70 : 44) + near * 26, l = front ? 3.8 + near * 1.8 : 1.4 + near * 2.4;
            double y = ((rnd(i, 2) * 80 + t * speed) % 80) - 10;
            double x = ((rnd(i, 3) * 48 - (y + 10) * .28) % 48 + 48) % 48 - 4;
            double a = (front ? .26 + near * .14 : .09 + near * .14) * Math.min(1, (y - 4) / 10) + fl * .25;
            if (front) a *= Math.min(1, Math.max(0, (y - 24) / 12));   // big near drops only low on the cape
            if (a <= .01) continue;
            int n = (int) (l * u);
            for (int s = 0; s < n; s++) {
                double f = s / (double) n;
                double yy = y - l * f, xx = x + l * f * .28;
                glow((int) (xx * u), (int) (yy * u), front ? 0xd0dcec : 0xb4c4dc, a * (1 - f * .8), false);
            }
        }
        // ---- splashes: brief glints on the waves
        for (int i = 0; i < 12; i++) {
            double per = .6 + rnd(i, 21) * .4;
            double c2 = Math.floor(t / per + rnd(i, 22)), ph = t / per + rnd(i, 22) - c2;
            double sx = rnd(c2, 23 + i) * 40, sy = STORM_HOR + 4 + rnd(c2, 40 + i) * 18;
            double a = Math.sin(ph * Math.PI);
            a = a * a * (.25 + (sy - STORM_HOR) / 18 * .35);
            double w = .3 + ph * .9;
            dot(sx - w, sy, .35, 0xdfe8f0, a * .7, true);
            dot(sx + w, sy, .35, 0xdfe8f0, a * .7, true);
            dot(sx, sy - .3 - ph * .5, .3, 0xffffff, a * (1 - ph), true);
        }
    }

    // ------------------------------------------------------------------ koi pond

    /** Koi: centre x, y, radii x, y, wobble x, y, speed (rad/s, sign = direction), phase, length, half width, kind. */
    private static final double[][] KOI_FISH = {
            {18, 31, 10.5, 14, .8, .7, .16, 0, 8.6, 1.5, 0},
            {18, 31, 9.8, 13.3, .6, .8, .16, 2.1, 7.6, 1.3, 1},
            {18, 31, 11.2, 14.6, .7, .6, .16, 4.2, 7.2, 1.25, 2},
            {28.5, 52.5, 5.5, 4.5, .3, .3, -.24, 1, 6.6, 1.15, 3},
    };
    /** Body colour and patch colour of each kind: kohaku, orange ogon, sanke, gold and white. */
    private static final int[][] KOI_COLS = {
            {0xf7f2ea, 0xe2401e}, {0xf4862a, 0xffc66a}, {0xf4efe8, 0xe8501e}, {0xf2c24a, 0xfbf3e2},
    };
    private static final int KOI_N = 8;   // spine points: 0..6 body, 7 the tail fin's end
    private static final double[] koiSX = new double[KOI_N], koiSY = new double[KOI_N];
    private static final double[] koiHit = new double[3];   // distance, along (0..1), signed side

    /** Position on koi f's loop at angle th: into koiHit[0], koiHit[1] (units). Returns the speed d/dth. */
    private static double koiPath(double[] f, double th) {
        koiHit[0] = f[0] + f[2] * Math.cos(th) + f[4] * Math.sin(2 * th + f[7]);
        koiHit[1] = f[1] + f[3] * Math.sin(th) + f[5] * Math.sin(3 * th + f[7] * .7);
        double dx = -f[2] * Math.sin(th) + 2 * f[4] * Math.cos(2 * th + f[7]);
        double dy = f[3] * Math.cos(th) + 3 * f[5] * Math.cos(3 * th + f[7] * .7);
        koiHit[2] = Math.atan2(dy, dx);
        return Math.hypot(dx, dy);
    }

    /** Lays out koi i's spine at time t (pixels), the body wiggling more toward the tail. */
    private static void koiSpine(int i, double t) {
        double[] f = KOI_FISH[i];
        double u = unit(), sg = Math.signum(f[6]);
        double th = f[6] * t + f[7];
        double seg = f[8] / 6;
        for (int k = 0; k < KOI_N; k++) {
            double spd = koiPath(f, th);
            double x = koiHit[0], y = koiHit[1], a = koiHit[2];
            double tx = Math.cos(a) * sg, ty = Math.sin(a) * sg;
            double kk = Math.min(k, 6) / 6.0;
            double wig = (.12 + .5 * Math.pow(kk, 1.5)) * Math.sin(t * 3.2 + i * 1.3 - kk * 4.2);
            koiSX[k] = (x - ty * wig) * u;
            koiSY[k] = (y + tx * wig) * u;
            th -= sg * (k < 6 ? seg : f[8] * .3) / Math.max(spd, .5);
        }
        // the tail fin's end: straight on from the last body segment, swinging at most ~25 degrees
        double a5 = Math.atan2(koiSY[6] - koiSY[5], koiSX[6] - koiSX[5]);
        double a7 = Math.atan2(koiSY[7] - koiSY[6], koiSX[7] - koiSX[6]);
        double da = Math.atan2(Math.sin(a7 - a5), Math.cos(a7 - a5));
        da = Math.max(-.45, Math.min(.45, da)) + .25 * Math.sin(t * 3.2 + i * 1.3 - 5.2);
        double fl = f[8] * .26 * u;
        koiSX[7] = koiSX[6] + Math.cos(a5 + da) * fl;
        koiSY[7] = koiSY[6] + Math.sin(a5 + da) * fl;
    }

    /** Per face pixel, for the koi being drawn: squared distance to its spine (pixels), along 0..1, side (+-). */
    private static float[] koiD2, koiAl, koiSd;
    private static final float KOI_FAR = 1e9f;
    private static double koiFieldR;   // the current koi's half width, pixels

    /**
     * Fills the distance field of the current spine (segments 0..5) over x0..x1, y0..y1, only within m pixels of
     * the spine (the rest stays far): each segment visits just its own box.
     */
    private static void koiField(int x0, int y0, int x1, int y1, double m) {
        int fw = cur.fw();
        if (koiD2 == null || koiD2.length != fw * cur.fh()) {
            koiD2 = new float[fw * cur.fh()];
            koiAl = new float[koiD2.length];
            koiSd = new float[koiD2.length];
        }
        for (int y = y0; y <= y1; y++) java.util.Arrays.fill(koiD2, y * fw + x0, y * fw + x1 + 1, KOI_FAR);
        for (int k = 0; k < 6; k++) {
            double ax = koiSX[k], ay = koiSY[k], dx = koiSX[k + 1] - ax, dy = koiSY[k + 1] - ay;
            double mk = k == 3 || k == 4 ? Math.min(m, koiFieldR + 3.5) : m;   // behind the pectoral fins the body is all there is
            double l2 = Math.max(1e-6, dx * dx + dy * dy);
            int sx0 = Math.max(x0, (int) (Math.min(ax, ax + dx) - mk)), sx1 = Math.min(x1, (int) (Math.max(ax, ax + dx) + mk));
            int sy0 = Math.max(y0, (int) (Math.min(ay, ay + dy) - mk)), sy1 = Math.min(y1, (int) (Math.max(ay, ay + dy) + mk));
            for (int y = sy0; y <= sy1; y++) {
                double py = y + .5 - ay;
                int row = y * fw;
                for (int x = sx0; x <= sx1; x++) {
                    double pxx = x + .5 - ax;
                    double s = (pxx * dx + py * dy) / l2;
                    if (s < 0) s = 0; else if (s > 1) s = 1;
                    double ex = pxx - dx * s, ey = py - dy * s;
                    float d2 = (float) (ex * ex + ey * ey);
                    if (d2 < koiD2[row + x]) {
                        koiD2[row + x] = d2;
                        koiAl[row + x] = (float) ((k + s) / 6);
                        koiSd[row + x] = (dx * ey - dy * ex) >= 0 ? 1f : -1f;
                    }
                }
            }
        }
    }

    /** Body half width (0..1 of the widest) along the body: a round head, full shoulders, a thin tail stalk. */
    private static double koiProf(double a) {
        if (a < .22) { double q = 1 - a / .22; return 1 - .45 * q * q; }
        double q = (a - .22) / .78;
        return 1 - .8 * q * Math.sqrt(q);
    }

    /** Each fish's markings, by (along, across): patches, the red cap, spots, eyes, the sheen; made once. */
    private static int[][] koiTex;
    private static final int KOI_TA = 64, KOI_TV = 33;
    private static final double[] koiNX = new double[6], koiNY = new double[6];

    private static void koiMakeTex() {
        koiTex = new int[KOI_FISH.length][KOI_TA * KOI_TV];
        for (int i = 0; i < KOI_FISH.length; i++) {
            double[] f = KOI_FISH[i];
            int[] cols = KOI_COLS[(int) f[10]];
            for (int a = 0; a < KOI_TA; a++) {
                for (int b = 0; b < KOI_TV; b++) {
                    double al = a / (KOI_TA - 1.0), vn = b / 16.0 - 1;
                    double pat = Math.sin(al * 13 + i * 5) + .7 * Math.sin(al * 7 - vn * 1.8 + i * 3) + .5 * Math.sin(vn * 2.5 + al * 20 + i);
                    int c = mix(cols[0], cols[1], Math.max(0, Math.min(1, (pat - .2) / .35)));
                    if (f[10] == 0 && al < .14) c = mix(c, cols[1], .9 * Math.max(0, Math.min(1, (1 - Math.abs(vn) * 1.1) * 2)));   // red cap
                    if (f[10] == 2 && al > .25 && al < .8) {   // sanke: a few ink spots
                        double sp = Math.sin(al * 19 + 1) * Math.cos(vn * 2.2 - al * 6);
                        c = mix(c, 0x1a1414, .85 * Math.max(0, Math.min(1, (sp - .55) / .1)));
                    }
                    c = mix(c, 0x2a120c, vn * vn * vn * vn * .35);
                    c = mix(c, 0xffffff, Math.exp(-(vn + .25) * (vn + .25) / .03) * .25 * (1 - al));
                    if (al < .1 && al > .04 && Math.abs(Math.abs(vn) - .62) < .2) c = mix(c, 0x101010, .7);   // eyes
                    koiTex[i][a * KOI_TV + b] = c;
                }
            }
        }
    }

    private static void koiDraw(int i, double t, double depth) {
        double[] f = KOI_FISH[i];
        int[] cols = KOI_COLS[(int) f[10]];
        int[] tex = koiTex[i];
        double u = unit(), R = f[9] * u;
        koiSpine(i, t);
        double murk = .03 + .27 * depth;
        double so = (1.9 - depth * 1.1) * u;                          // shadow on the bottom, closer when deep
        double soft = .9 - depth * .45;                               // edge sharpness
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE;
        for (int k = 0; k < KOI_N; k++) {
            x0 = Math.min(x0, (int) koiSX[k]); x1 = Math.max(x1, (int) koiSX[k]);
            y0 = Math.min(y0, (int) koiSY[k]); y1 = Math.max(y1, (int) koiSY[k]);
        }
        for (int k = 0; k < 6; k++) {
            double ax = koiSX[k + 1] - koiSX[k], ay = koiSY[k + 1] - koiSY[k], l = Math.max(1e-6, Math.hypot(ax, ay));
            koiNX[k] = -ay / l;
            koiNY[k] = ax / l;
        }
        int m = (int) (R * 1.7) + 3;
        x0 -= m; y0 -= m; x1 += m + (int) so; y1 += m + (int) so;
        int fw = cur.fw(), fh = cur.fh();
        if (x0 < 0) x0 = 0; if (y0 < 0) y0 = 0; if (x1 >= fw) x1 = fw - 1; if (y1 >= fh) y1 = fh - 1;
        if (x0 > x1 || y0 > y1) return;
        double fdx = koiSX[7] - koiSX[6], fdy = koiSY[7] - koiSY[6], fl2 = Math.max(1e-6, fdx * fdx + fdy * fdy);
        double flap = .8 + .25 * Math.sin(t * 2.6 + i);
        koiFieldR = R;
        koiField(x0, y0, x1, y1, m);
        int so2 = (int) Math.round(so);
        double sa = .32 + .18 * depth;
        float koiSr2 = (float) ((R + 2.5) * (R + 2.5));
        int fc = mix(cols[0], 0xfff4e4, .4);
        koiVisCalc();
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                if (!cur.sky[y * fw + x]) continue;
                int idx = (cur.s + y) * cur.w + cur.s + x;
                // shadow: the body's field, shifted
                int sx = x - so2, sy = y - so2;
                if (sx >= x0 && sy >= y0) {
                    float sd2 = koiD2[sy * fw + sx];
                    if (sd2 < koiSr2) {
                        double aS = (R * koiProf(koiAl[sy * fw + sx]) + 2.5 - Math.sqrt(sd2)) * .2;
                        if (aS > 0) px[idx] = 0xFF000000 | mix(px[idx], 0x010a0e, Math.min(1, aS) * sa);
                    }
                }
                // body
                float d2 = koiD2[y * fw + x];
                if (d2 >= KOI_FAR) continue;
                double d = Math.sqrt(d2), al = koiAl[y * fw + x], side = koiSd[y * fw + x];
                double r = R * koiProf(al);
                double aB = (r - d) * soft + .5;
                if (aB < 1) {
                    double cx = x + .5, cy = y + .5;
                    // tail fin: a forked fan, see-through
                    double s = ((cx - koiSX[6]) * fdx + (cy - koiSY[6]) * fdy) / fl2;
                    double aF = 0;
                    if (s > 0 && s < 1.05) {
                        double vx = cx - koiSX[6] - fdx * s, vy = cy - koiSY[6] - fdy * s, v = Math.sqrt(vx * vx + vy * vy);
                        double wf = R * (.2 + 1.0 * s);
                        double fork = s > .6 ? (s - .6) * R * 1.4 - v : -1;
                        aF = Math.min((wf - v) * .9 + .5, 1 - fork * .9) * (s > .9 ? (1.05 - s) / .15 : 1);
                    }
                    // pectoral fins, flapping
                    if (al > .16 && al < .44) {
                        double q = (al - .16) / .28;
                        double ext = R * 4.2 * q * (1 - q) * flap;
                        aF = Math.max(aF, Math.min((r + ext - d) * .9 + .5, 1) * (1 - q * .4));
                    }
                    aF = Math.min(1, aF) * (s > 0 && al > .9 ? (koiVis[6] + koiVis[7]) * .5 : koiVisAt(al));
                    if (aF > 0) px[idx] = 0xFF000000 | mix(px[idx], mix(fc, px[idx] & 0xFFFFFF, murk), aF * .62);
                }
                if (aB <= 0) continue;
                double vn = Math.min(1, d / Math.max(r, .5)) * side;   // -1..1 across the back
                int c = tex[(int) (al * (KOI_TA - 1) + .5) * KOI_TV + (int) ((vn + 1) * 16 + .5)];
                // round body: light from the upper left
                int k = Math.min(5, (int) (al * 6));
                double lit = -(koiNX[k] + koiNY[k]) * vn * .7071;
                c = lit > 0 ? mix(c, 0xffffff, lit * .22) : mix(c, 0x2a120c, -lit * .4);
                double e = r - d;
                if (e < 1.3) c = mix(c, 0x3a160c, .5 * (1 - e / 1.3));   // a crisp dark rim
                c = mix(c, px[idx] & 0xFFFFFF, murk);
                px[idx] = 0xFF000000 | mix(px[idx], c, Math.min(1, aB));
            }
        }
    }

    /** How much of each spine point of the current koi is out in open water (0 = under a pad or rock), softened. */
    private static final double[] koiVis = new double[KOI_N];

    private static void koiVisCalc() {
        int fw = cur.fw(), fh = cur.fh();
        for (int k = 0; k < KOI_N; k++) {
            int cx = (int) koiSX[k], cy = (int) koiSY[k], n = 0, v = 0;
            for (int dy = -3; dy <= 3; dy += 3) {
                for (int dx = -3; dx <= 3; dx += 3) {
                    int x = cx + dx, y = cy + dy;
                    n++;
                    if (x < 0 || y < 0 || x >= fw || y >= fh || cur.sky[y * fw + x]) v++;
                }
            }
            koiVis[k] = v / (double) n;
        }
    }

    private static double koiVisAt(double al) {
        double p = al * 6;
        int k = Math.min(5, (int) p);
        double q = p - k, v = koiVis[k] + (koiVis[k + 1] - koiVis[k]) * q;
        return v * v;
    }

    /** 0 near the surface, 1 down deep. */
    private static double koiDepth(int i, double t) {
        return .5 + .5 * Math.sin(t * .11 + i * 1.9);
    }

    private static final int[] koiOrder = new int[4];
    private static final double[] koiDep = new double[4];

    /** A ripple ring of radius R units at (ux, uy), strength a: a bright crest, a dark trough inside, a second ring. */
    private static void koiRing(double ux, double uy, double R, double a) {
        double u = unit(), cx = ux * u, cy = uy * u, rp = R * u, w = .5 * u, r2 = rp * .62;
        double out = rp + 2 * w, in = Math.max(0, r2 - 2 * w);
        int fw = cur.fw(), fh = cur.fh();
        int x0 = Math.max(0, (int) (cx - out)), x1 = Math.min(fw - 1, (int) (cx + out));
        int y0 = Math.max(0, (int) (cy - out)), y1 = Math.min(fh - 1, (int) (cy + out));
        double out2 = out * out, in2 = in * in, iw = 1 / w;
        for (int y = y0; y <= y1; y++) {
            double dy = y + .5 - cy;
            for (int x = x0; x <= x1; x++) {
                double dx = x + .5 - cx, dd = dx * dx + dy * dy;
                if (dd > out2 || dd < in2 || !cur.sky[y * fw + x]) continue;
                double d = Math.sqrt(dd);
                double e1 = (d - rp) * iw, e2 = (d - r2) * iw, e3 = (d - rp + 1.6 * w) * iw;
                double g = koiBump(e1) + .55 * koiBump(e2);
                double lit = .75 + .25 * (-dx - dy) / Math.max(d, 1);   // brighter on the upper left
                int i = (cur.s + y) * cur.w + cur.s + x;
                int c = px[i];
                double tr = koiBump(e3) * a * .35;
                if (tr > 0) c = mix(c, 0x03141a, tr);
                double gl = a * g * lit;
                if (gl > 0) {
                    int r0 = (c >> 16) & 255, g0 = (c >> 8) & 255, b0 = c & 255;
                    r0 += (int) ((255 - r0) * .72 * gl); g0 += (int) ((255 - g0) * .9 * gl); b0 += (int) ((255 - b0) * .86 * gl);
                    c = (Math.min(255, r0) << 16) | (Math.min(255, g0) << 8) | Math.min(255, b0);
                }
                px[i] = 0xFF000000 | c;
            }
        }
    }

    /** A soft bump, about exp(-e*e), zero beyond |e| = 2. */
    private static double koiBump(double e) {
        double q = 1 - e * e * .25;
        return q > 0 ? q * q * q : 0;
    }

    /** A small four-pointed glint at (ux, uy) units: rays len units long, brightness b (cheap: only the rays). */
    private static void koiGlint(double ux, double uy, double len, double b) {
        double u = unit();
        int cx = (int) (ux * u), cy = (int) (uy * u), L = (int) (len * u);
        for (int k = -L; k <= L; k++) {
            double q = 1 - Math.abs(k) / (double) L;
            double a = b * q * q * .9;
            int col = k == 0 ? 0xffffff : 0xa8dcec;
            glow(cx + k, cy, col, a, true);
            glow(cx, cy + k, col, k == 0 ? 0 : a, true);
            glow(cx + k, cy - 1, 0x9fd8e8, a * .3, true);
            glow(cx + k, cy + 1, 0x9fd8e8, a * .3, true);
            if (k != 0) { glow(cx - 1, cy + k, 0x9fd8e8, a * .3, true); glow(cx + 1, cy + k, 0x9fd8e8, a * .3, true); }
        }
        for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) glow(cx + x, cy + y, 0xffffff, b * .5 * koiBump((x * x + y * y) * .6), true);
    }

    /** Koi pond: koi circling under the lily pads, ripples now and then, glints of light on the water. */
    private static void koi(double t) {
        if (koiTex == null) koiMakeTex();
        // glints first, so fish pass over them
        for (int j = 0; j < 6; j++) {
            double p = 3.5 + rnd(j, 7) * 2.5, ph = t / p + rnd(j, 8), cyc = Math.floor(ph), k = ph - cyc;
            double s = Math.sin(Math.PI * k);
            double b = s * s * s * s;
            if (b < .01) continue;
            double gx = 4 + rnd(j + cyc * 7, 1) * 32, gy = 6 + rnd(j + cyc * 7, 2) * 52;
            int gpx = (int) (gx * unit()), gpy = (int) (gy * unit());
            if (gpx >= cur.fw() || gpy >= cur.fh() || !cur.sky[gpy * cur.fw() + gpx]) continue;
            koiGlint(gx, gy, 1.3 + b * .9, b);
        }
        // deepest koi first, so a crossing reads as one passing under another
        int n = KOI_FISH.length;
        for (int i = 0; i < n; i++) { koiOrder[i] = i; koiDep[i] = koiDepth(i, t); }
        for (int i = 1; i < n; i++) {
            for (int j = i; j > 0 && koiDep[koiOrder[j]] > koiDep[koiOrder[j - 1]]; j--) {
                int s = koiOrder[j]; koiOrder[j] = koiOrder[j - 1]; koiOrder[j - 1] = s;
            }
        }
        for (int j = 0; j < n; j++) koiDraw(koiOrder[j], t, koiDep[koiOrder[j]]);
        // a ripple where a koi nosed the surface, and drops of rain-like rings now and then
        for (int i = 0; i < KOI_FISH.length; i++) {
            double per = 7 + i * 1.3, t0 = Math.floor((t + i * 2.1) / per) * per - i * 2.1, k = (t - t0) / 2.6;
            if (k >= 1 || k < 0) continue;
            koiPath(KOI_FISH[i], KOI_FISH[i][6] * t0 + KOI_FISH[i][7]);
            koiRing(koiHit[0], koiHit[1], 1 + 6.5 * k, (1 - k) * (1 - k) * .95 * Math.min(1, k * 8));
        }
        double per = 3.7, cyc = Math.floor(t / per), k = (t - cyc * per) / 3.0;
        if (k < 1) koiRing(5 + rnd(cyc, 3) * 30, 6 + rnd(cyc, 4) * 52, .6 + 5 * k, (1 - k) * (1 - k) * .8 * Math.min(1, k * 8));
    }

    // ------------------------------------------------------------------ crystal cave

    /** The crystals of the picture (same table as its generator): x, y, angle, length, half width, type, layer. */
    private static final double[][] crystalDefs = {
            {12.5, 44, -.35, 7, 1.3, 1, 0}, {29, 41, .5, 6, 1.2, 0, 0},
            {6.5, 7.5, Math.PI - .35, 8.5, 1.8, 1, 1}, {10, 7, Math.PI + .15, 5.5, 1.2, 0, 1},
            {38.5, 22, -1.2, 8.5, 1.8, 0, 1}, {38.5, 27, -.85, 5.5, 1.2, 1, 1}, {1.5, 33, 1.15, 6, 1.4, 0, 1},
            {17.2, 56, -.2, 17, 2.4, 1, 2}, {23.2, 56, .2, 19, 2.6, 0, 2}, {14.5, 57.5, -.55, 18, 3.0, 0, 2},
            {26, 57.5, .5, 19, 3.1, 1, 2}, {20, 58, -.04, 31, 4.2, 0, 2}, {10.5, 58.5, -.95, 9, 1.9, 1, 2},
            {29.5, 58.5, .95, 10, 2.1, 0, 2}, {2.5, 64, .5, 10, 2.3, 0, 3}, {38, 64, -.55, 8.5, 2.0, 1, 3},
    };
    /** Crystals the glints may sit on (indices into crystalDefs). */
    private static final int[] crystalGlint = {11, 11, 8, 9, 10, 7, 12, 13, 2, 4, 14};
    private static final int[] crystalHue = {0xb27cff, 0x7cd2ff}, crystalSpark = {0xd9b8ff, 0xb8ecff};
    // from the picture's mask: crystal pixels (texture index, crystal id, glow weight 0..256, place along it 0..1)
    // and halo pixels around them (texture index, crystal id, strength 0..256)
    private static int[] crystalFor, crystalAt, crystalOf, crystalW, crystalHAt, crystalHOf, crystalHW;
    private static int[] crystalU;
    private static final int[] crystalKA = new int[17], crystalKB = new int[17], crystalKH = new int[17],
            crystalKR = new int[17], crystalKG = new int[17], crystalKBl = new int[17];

    private static void crystalLoad() {
        Cape c = cur;
        int fw = c.fw(), fh = c.fh(), n = 0, h = 0;
        for (int pass = 0; pass < 2; pass++) {
            n = 0; h = 0;
            for (int y = 0; y < fh; y++) {
                for (int x = 0; x < fw; x++) {
                    int m = c.base[(c.s + y) * c.w + 24 * c.s + x];
                    int id = (m >> 16) & 255, g = (m >> 8) & 255, b = m & 255;
                    if (id == 0 || id > 16) continue;
                    int at = (c.s + y) * c.w + c.s + x;
                    if (g > 127) {
                        if (pass == 1) { crystalHAt[h] = at; crystalHOf[h] = id; crystalHW[h] = b; }
                        h++;
                    } else {
                        if (pass == 1) { crystalAt[n] = at; crystalOf[n] = id; crystalW[n] = (g - 1) * 256 / 126; crystalU[n] = b; }
                        n++;
                    }
                }
            }
            if (pass == 0) {
                crystalAt = new int[n]; crystalOf = new int[n]; crystalW = new int[n]; crystalU = new int[n];
                crystalHAt = new int[h]; crystalHOf = new int[h]; crystalHW = new int[h];
            }
        }
        crystalFor = c.base;
    }

    /**
     * Crystal cave: every crystal breathes light at its own pace, a soft gleam climbs each one now and then, glints
     * flash on their edges and tips, and tiny motes drift up through the cave behind them.
     */
    private static void crystal(double t) {
        if (crystalFor != cur.base) crystalLoad();
        int[] ka = crystalKA, kb = crystalKB, kh = crystalKH, kr = crystalKR, kg = crystalKG, kbl = crystalKBl;
        for (int k = 1; k <= 16; k++) {
            double p = .5 + .5 * Math.sin((t / (2.8 + rnd(k, 7) * 3.4) + rnd(k, 8)) * Math.PI * 2);
            p = p * p * (3 - 2 * p);
            double w = t / (5 + rnd(k, 9) * 5) + rnd(k, 10);
            ka[k] = (int) ((.16 + .36 * p) * 256);
            kh[k] = (int) ((.14 + .34 * p) * 256);
            kb[k] = (int) (((w - Math.floor(w)) * 2.2 - .6) * 255);
            int hue = crystalHue[(int) crystalDefs[k - 1][5]];
            kr[k] = (hue >> 16) & 255; kg[k] = (hue >> 8) & 255; kbl[k] = hue & 255;
        }
        crystalPixels();
        crystalHalos();
        crystalMotes(t);
        crystalGlints(t);
    }

    private static void crystalPixels() {
        int[] ka = crystalKA, kb = crystalKB, kr = crystalKR, kg = crystalKG, kbl = crystalKBl;
        int[] p = px, at = crystalAt, of = crystalOf, cw = crystalW, cu = crystalU;
        // the crystals themselves: brighter in their own colour, a gleam climbing each now and then
        for (int i = 0; i < at.length; i++) {
            int k = of[i];
            int d = (cu[i] - kb[k]) * 4, band = 0;
            if (d > -255 && d < 255) { int q = (65025 - d * d) >> 8; band = q * q >> 8; }
            int a = cw[i] * (ka[k] + (92 * band >> 8)) >> 8;
            int j = at[i], o = p[j];
            int r = (o >> 16) & 255, g = (o >> 8) & 255, b = o & 255;
            r += r * a >> 9; g += g * a >> 9; b += b * a >> 9;
            if (r > 255) r = 255; if (g > 255) g = 255; if (b > 255) b = 255;
            r += (255 - r) * kr[k] * a >> 17;
            g += (255 - g) * kg[k] * a >> 17;
            b += (255 - b) * kbl[k] * a >> 17;
            p[j] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }

    private static void crystalHalos() {
        int[] p = px, kh = crystalKH, kr = crystalKR, kg = crystalKG, kbl = crystalKBl;
        // their halos on the cave behind
        int[] hat = crystalHAt, hof = crystalHOf, hwt = crystalHW;
        for (int i = 0; i < hat.length; i++) {
            int k = hof[i];
            int a = hwt[i] * kh[k] >> 7;
            int j = hat[i], o = p[j];
            int r = (o >> 16) & 255, g = (o >> 8) & 255, b = o & 255;
            r += (255 - r) * kr[k] * a >> 17;
            g += (255 - g) * kg[k] * a >> 17;
            b += (255 - b) * kbl[k] * a >> 17;
            p[j] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }

    private static void crystalMotes(double t) {
        // motes drifting up behind the crystals, fading in and out
        for (int i = 0; i < 13; i++) {
            double per = 7 + rnd(i, 21) * 5, ph = t / per + rnd(i, 22), cyc = Math.floor(ph), k = ph - cyc;
            double x = 7 + rnd(cyc, i + 23) * 26 + Math.sin(t * (.5 + rnd(i, 24) * .5) + i) * 1.2;
            double y = 52 - rnd(cyc, i + 25) * (i < 6 ? 22 : 40) - k * 12;
            double a = Math.sin(k * Math.PI);
            a = a * a * (.6 + .4 * Math.sin(t * 3.1 + i * 2.3));
            int hue = crystalSpark[i & 1];
            double big = i % 3 == 0 ? 1 : 0;
            dot(x, y, .62 + .3 * big, hue, a, true);
            glow((int) (x * unit()), (int) (y * unit()), 0xffffff, a * .8, true);
        }
    }

    private static void crystalGlints(double t) {
        // glints on the edges and tips, each one flashing and gone before it moves elsewhere
        for (int i = 0; i < 6; i++) {
            double per = 2.2 + rnd(i, 31) * 2.4, ph = t / per + rnd(i, 32), cyc = Math.floor(ph), k = (ph - cyc) / .45;
            if (k >= 1) continue;
            double b = Math.sin(k * Math.PI);
            b = b * b * b;
            double[] q = crystalDefs[crystalGlint[(int) (rnd(cyc, i + 33) * crystalGlint.length)]];
            double ang = q[2], ca = Math.cos(ang), sa = Math.sin(ang), dx = Math.sin(ang), dy = -Math.cos(ang);
            double L = q[3], w = q[4], tl = w * 1.5;
            double u, v;
            if (rnd(cyc, i + 34) < .35) { u = L - .3; v = 0; }
            else {
                u = L * (.3 + rnd(cyc, i + 35) * .62);
                double hw = u > L - tl ? w * (L - u) / tl : w;
                double lit = -(ca * -.55 + sa * -.83);
                v = (lit > 0 ? -1 : 1) * hw * (rnd(cyc, i + 36) < .5 ? .36 : .95);
            }
            double x = q[0] + dx * u + ca * v, y = q[1] + dy * u + sa * v;
            sparkle(x, y, 1.4 + 1.6 * b, b, crystalSpark[(int) q[5]], 0xffffff, false);
        }
    }
}
