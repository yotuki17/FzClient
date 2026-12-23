package dev.fzkc.fzhud.cosmetic;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Capes that move: twinkling stars, fireflies, snow, shooting stars, the user-drawn ghost, and pixel-art scenes
 * (galaxy, neon city, aurora, moon, sakura, sea, volcano, lanterns, storm, koi pond, FzClient glitch).
 * <p>
 * Each one is a picture (textures/cosmetics/cape_ID.png, the usual 64x32 cape layout at any multiple, made by
 * the cape generator) plus the moving parts drawn over its outside face here. Next to the faces the picture keeps
 * a sky mask (at u = 24, v = 1 in 64x32 units, the same size as a face): white where the background is, so stars
 * and smoke go behind the moon, the clouds and the trees.
 * <p>
 * One texture per cape, shared by everyone wearing it, redrawn at most 20 times a second and only while it is
 * drawn somewhere (a cape nobody shows costs nothing). Everything here runs on the render thread, except for reading
 * the picture the first time: opening the Cosmetics page needs all of them at once, and that was a pause of 0.15 s.
 */
public final class AnimatedCapes {
    private AnimatedCapes() {}

    /** The ids of the animated capes (also in Equip.CAPES). */
    static final String[] IDS = {"starry", "fireflies", "snow", "meteor", "fzclient", "galaxy", "neon", "aurora", "midnight", "sakura", "ocean", "ember", "lantern", "storm", "koi", "ghost", "royal"};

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
        volatile boolean read;    // the picture is here (base, sky and the stars are filled in)
        volatile boolean failed;
        boolean fullUpload;    // last upload was a whole (anaglyph) one: the next normal one is whole too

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
     * The texture of an animated cape, brought up to date (null when id is not one, its picture is missing, or it is
     * still being read: a moment the first time).
     * Called while drawing: the cape layer, the Cosmetics page tiles and the previews.
     */
    public static ResourceLocation texture(String id) {
        if (id == null || !has(id)) return null;
        Cape c = capes.get(id);
        if (c == null) {
            c = new Cape(id);
            capes.put(id, c);
            readLater(c);
        }
        if (c.failed) return null;
        if (c.rl == null) {
            // one new cape per frame: its first upload is the whole picture
            if (!c.read || newIn == dev.fzkc.fzhud.util.FrameStats.number()) return null;
            newIn = dev.fzkc.fzhud.util.FrameStats.number();
            if (!upload(c)) return null;
        }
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

    private static long newIn = -1;
    private static java.util.concurrent.ThreadPoolExecutor reader;

    /** Whether this cape will not be drawn at all (its picture is missing or odd). */
    static boolean failed(String id) {
        Cape c = capes.get(id);
        return c != null && c.failed;
    }

    private static void readLater(final Cape c) {
        if (reader == null) {
            reader = new java.util.concurrent.ThreadPoolExecutor(1, 1, 10, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<Runnable>(), r -> {
                Thread t = new Thread(r, "FzClient-Capes");
                t.setDaemon(true);
                return t;
            });
            reader.allowCoreThreadTimeOut(true);
        }
        reader.execute(() -> read(c));
    }

    /** Not on the render thread. */
    private static void read(Cape c) {
        for (int left = 10; ; left--) {
            try {
                load(c);
                return;
            } catch (Exception notThere) {
                // while the resource packs are being exchanged there is nothing for a moment: that is not the cape's end
                if (left > 0) try {
                    Thread.sleep(200);
                    continue;
                } catch (InterruptedException e) {
                    // the game closes
                }
            } catch (Throwable odd) {
                // no cape
            }
            c.failed = true;
            return;
        }
    }

    /** The picture and what is worked out from it. */
    private static void load(Cape c) throws Exception {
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
            c.read = true;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
        }
    }

    /** Its texture, with the whole picture in it. */
    private static boolean upload(Cape c) {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            c.tex = new DynamicTexture(c.w, c.w / 2);
            System.arraycopy(c.base, 0, c.tex.getTextureData(), 0, c.base.length);
            c.tex.updateDynamicTexture();
            c.fullUpload = mc.gameSettings != null && mc.gameSettings.anaglyph;
            c.rl = mc.getTextureManager().getDynamicTextureLocation("fzclient_cape_" + c.id, c.tex);
            return true;
        } catch (Throwable t) {
            c.failed = true;
            return false;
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
            uploadFace(c);
            return;
        }
        int[] data = c.tex.getTextureData();
        // only the outside face is ever drawn over: put back just its rows (the rest stays as loaded)
        int fw = c.fw(), fh = c.fh();
        for (int y = c.s; y < c.s + fh; y++) System.arraycopy(c.base, y * c.w + c.s, data, y * c.w + c.s, fw);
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
        else if ("ghost".equals(c.id)) ghost(t);
        else if ("royal".equals(c.id)) royal(t);
        uploadFace(c);
        px = null;
        cur = null;
    }

    /** The outside face, packed row by row (reused: one face at a time, on the render thread). */
    private static IntBuffer faceBuf;

    /**
     * Uploads only the outside face (the one part that changes) instead of the whole texture. Same format and the
     * same texture settings as DynamicTexture.updateDynamicTexture (TextureUtil.uploadTexture): BGRA,
     * UNSIGNED_INT_8_8_8_8_REV, level 0, nearest filtering, repeat. The face is packed into its own buffer, so the
     * GL unpack state (row length, skips) is never touched.
     */
    private static void uploadFace(Cape c) {
        Minecraft mc = Minecraft.getMinecraft();
        boolean anaglyph = mc.gameSettings != null && mc.gameSettings.anaglyph;
        if (anaglyph || c.fullUpload) {   // 3D anaglyph recolours the whole picture on upload (and back after it)
            c.tex.updateDynamicTexture();
            c.fullUpload = anaglyph;
            return;
        }
        int fw = c.fw(), fh = c.fh(), n = fw * fh;
        if (faceBuf == null || faceBuf.capacity() < n) faceBuf = GLAllocation.createDirectIntBuffer(n);
        int[] data = c.tex.getTextureData();
        faceBuf.clear();
        for (int y = c.s; y < c.s + fh; y++) faceBuf.put(data, y * c.w + c.s, fw);
        faceBuf.flip();
        GlStateManager.bindTexture(c.tex.getGlTextureId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, c.s, c.s, fw, fh, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, faceBuf);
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

    // ------------------------------------------------------------------ FzClient brand cape (glitch)

    // Everything here is drawn on the picture's logical grid (80 x 128, one block = fw / 80 texture pixels) with
    // hard palette colours: calm static flicker most of the time, a short glitch burst every 2-4 s.
    private static final int FZCLIENT_LW = 80, FZCLIENT_LH = 128;
    private static final int fzclientBG0 = 0x07080b, fzclientBG1 = 0x0b0d11;
    private static final int fzclientG1 = 0x1a1d23, fzclientG2 = 0x2b2f37, fzclientG3 = 0x474c56, fzclientG4 = 0x8b919b;
    private static final int fzclientW = 0xf4fbfa, fzclientRed = 0xe83a52, fzclientRedD = 0x7c1f30;
    private static final int fzclientCyan = 0x3fe3ff, fzclientCyanD = 0x1d6f86, fzclientScan = 0x5d6570;
    private static final int[] fzclientStatic = {0x1a1d23, 0x2b2f37, 0x2b2f37, 0x474c56, 0x474c56, 0x8b919b};
    // prepared once per texture size: the bright pixels of the mark (bird + wordmark) as logical coordinates
    private static int fzclientFw = -1, fzclientB = 1;
    private static int[] fzclientMark;
    private static boolean[] fzclientIsMark;
    private static final int[] fzclientShift = new int[FZCLIENT_LH];

    private static int fzclientH(int a, int b) {
        int v = a * 374761393 + b * 668265263 + 0x5bd1e995;
        v = (v ^ (v >>> 13)) * 1274126177;
        return (v ^ (v >>> 16)) & 0x7fffffff;
    }

    /** Fills one logical pixel (a block of texture pixels) with a palette colour. */
    private static void fzclientPx(int lx, int ly, int rgb) {
        if (lx < 0 || ly < 0 || lx >= FZCLIENT_LW || ly >= FZCLIENT_LH) return;
        int b = fzclientB, row = (cur.s + ly * b) * cur.w + cur.s + lx * b;
        for (int y = 0; y < b; y++) {
            int i = row + y * cur.w;
            for (int x = 0; x < b; x++) px[i + x] = 0xFF000000 | rgb;
        }
    }

    private static int fzclientBase(int lx, int ly) {
        return cur.base[(cur.s + ly * fzclientB) * cur.w + cur.s + lx * fzclientB] & 0xFFFFFF;
    }

    private static int fzclientGet(int lx, int ly) {
        return px[(cur.s + ly * fzclientB) * cur.w + cur.s + lx * fzclientB] & 0xFFFFFF;
    }

    private static boolean fzclientSky(int lx, int ly) {
        return cur.sky[ly * fzclientB * cur.fw() + lx * fzclientB];
    }

    /** Dark background (base, scanline, grain): what the split copies and the static may land on. */
    private static boolean fzclientDark(int c) {
        return ((c >> 8) & 255) < 0x40 && (c & 255) < 0x50 && ((c >> 16) & 255) < 0x40;
    }

    private static void fzclientPrepare() {
        int fw = cur.fw();
        fzclientB = Math.max(1, fw / FZCLIENT_LW);
        fzclientIsMark = new boolean[FZCLIENT_LW * FZCLIENT_LH];
        int n = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (int ly = 0; ly < FZCLIENT_LH; ly++) for (int lx = 0; lx < FZCLIENT_LW; lx++) {
                int c = fzclientBase(lx, ly);
                boolean m = ((c >> 8) & 255) >= 0x5a && ly > 30 && ly < 76;   // teal / white of bird and wordmark
                if (!m) continue;
                if (pass == 0) { n++; fzclientIsMark[ly * FZCLIENT_LW + lx] = true; }
                else fzclientMark[--n] = ly * FZCLIENT_LW + lx;
            }
            if (pass == 0) fzclientMark = new int[n];
        }
        fzclientFw = fw;
    }

    /** Re-draws one logical row from the picture, slid sideways by dx logical pixels. */
    private static void fzclientSlide(int ly, int dx) {
        for (int lx = 0; lx < FZCLIENT_LW; lx++) {
            int sx = lx - dx;
            int c = sx < 0 || sx >= FZCLIENT_LW ? ((ly & 1) == 1 ? fzclientBG1 : fzclientBG0) : fzclientBase(sx, ly);
            fzclientPx(lx, ly, c);
        }
    }

    private static void fzclient(double t) {
        if (fzclientFw != cur.fw()) fzclientPrepare();
        int f = (int) Math.floor(t * 20 + 1e-6);       // frame number (20 per second; epsilon keeps 0.05 s steps distinct)

        // the burst schedule: one per 3 s cycle, starting somewhere in it, 0.25-0.5 s long
        int cyc = (int) Math.floor(t / 3.0);
        double start = cyc * 3.0 + (fzclientH(cyc, 1) % 1000) / 1000.0 * 1.4;
        double len = .25 + (fzclientH(cyc, 2) % 1000) / 1000.0 * .25;
        boolean burst = t >= start && t < start + len;
        int g = (int) Math.floor((t - start) * 20 + 1e-6);   // frame within the burst

        // calm: a slow rolling band where the grain is one step brighter (whole rows, stepped)
        int band = (int) Math.floor((t % 7.0) / 7.0 * (FZCLIENT_LH + 8)) - 4;
        for (int ly = band; ly < band + 3; ly++) {
            if (ly < 0 || ly >= FZCLIENT_LH) continue;
            for (int lx = 0; lx < FZCLIENT_LW; lx++) {
                int c = fzclientBase(lx, ly);
                if (c == fzclientG1) fzclientPx(lx, ly, fzclientG2);
                else if (c == fzclientG2) fzclientPx(lx, ly, fzclientG3);
            }
        }

        // slices: during a burst a few bands of the mark slide sideways (and now and then a lone 1-frame twitch)
        java.util.Arrays.fill(fzclientShift, 0);
        boolean any = false;
        if (burst) {
            int bands = 2 + fzclientH(f, 3) % 3;
            int whole = fzclientH(f, 4) % 4 == 0 ? (fzclientH(f, 5) % 2 == 0 ? -1 : 1) : 0;
            for (int ly = 34; ly < 76; ly++) fzclientShift[ly] = whole;
            for (int k = 0; k < bands; k++) {
                int y0 = 34 + fzclientH(f, 10 + k) % 40, hgt = 1 + fzclientH(f, 20 + k) % 5;
                int dx = 1 + fzclientH(f, 30 + k) % 4;
                if (fzclientH(f, 40 + k) % 2 == 0) dx = -dx;
                for (int ly = y0; ly < y0 + hgt && ly < 76; ly++) fzclientShift[ly] = dx;
            }
            // the wordmark stays legible: at most one thin band of it twitches, by a single pixel
            for (int ly = 62; ly < 76; ly++) fzclientShift[ly] = 0;
            if (fzclientH(f, 45) % 3 == 0) {
                int y0 = 63 + fzclientH(f, 46) % 6, dx = fzclientH(f, 47) % 2 == 0 ? 1 : -1;
                fzclientShift[y0] = dx;
                fzclientShift[y0 + 1] = dx;
            }
            any = true;
        } else if (fzclientH(f, 50) % 37 == 0) {
            int y0 = 36 + fzclientH(f, 51) % 36;
            fzclientShift[y0] = fzclientH(f, 52) % 2 == 0 ? 1 : -1;
            fzclientShift[y0 + 1] = fzclientShift[y0];
            any = true;
        }
        if (any) for (int ly = 30; ly < 78; ly++) if (fzclientShift[ly] != 0) fzclientSlide(ly, fzclientShift[ly]);

        // static: a few grey pixels flicker on the background; many more, plus tear dashes, in a burst
        int n = burst ? 140 : 18;
        for (int k = 0; k < n; k++) {
            int slow = k < 6 && !burst ? f >> 2 : f;    // a few linger for 4 frames
            int hh = fzclientH(slow, 100 + k);
            int lx = hh % FZCLIENT_LW, ly = (hh / FZCLIENT_LW) % FZCLIENT_LH;
            if (!fzclientSky(lx, ly) || fzclientShift[ly] != 0 || (!burst && ly >= 86 && hh % 10 < 3)) continue;
            fzclientPx(lx, ly, fzclientStatic[fzclientH(slow, 300 + k) % fzclientStatic.length]);
        }
        if (burst) {
            int tears = 2 + fzclientH(f, 60) % 3;
            for (int k = 0; k < tears; k++) {
                int ly = fzclientH(f, 61 + k) % FZCLIENT_LH, x0 = fzclientH(f, 71 + k) % FZCLIENT_LW;
                int tl = 4 + fzclientH(f, 81 + k) % 10, c = k == 0 ? fzclientG4 : fzclientG3;
                for (int lx = x0; lx < x0 + tl && lx < FZCLIENT_LW; lx++)
                    if (fzclientDark(fzclientGet(lx, ly))) fzclientPx(lx, ly, c);
            }

            // red / cyan channel split: offset copies of the mark, only where the background shows
            if (fzclientH(f, 90) % 5 != 0) {
                int offB = 1 + fzclientH(f, 91) % 3;
                boolean swap = fzclientH(f, 92) % 3 == 0;
                int left = swap ? fzclientCyan : fzclientRed, right = swap ? fzclientRed : fzclientCyan;
                int leftD = swap ? fzclientCyanD : fzclientRedD, rightD = swap ? fzclientRedD : fzclientCyanD;
                boolean wordSplit = (f & 1) == 0;
                for (int j = 0; j < fzclientMark.length; j++) {
                    int m = fzclientMark[j], ly = m / FZCLIENT_LW, lx = m % FZCLIENT_LW + fzclientShift[ly];
                    boolean word = ly >= 62;   // wordmark: one dim copy on one side only, every other frame, so it stays legible
                    if (word && !wordSplit) continue;
                    int off = word ? 1 : offB, a = lx - off, b = lx + off;
                    if (!word && a >= 0 && fzclientDark(fzclientGet(a, ly))) fzclientPx(a, ly, (ly & 1) == 0 ? left : leftD);
                    if (b < FZCLIENT_LW && fzclientDark(fzclientGet(b, ly))) fzclientPx(b, ly, word || (ly & 1) == 1 ? rightD : right);
                }
            }

            // a bright scanline sweeping down the whole face over the burst, one dim row behind it
            double p = (t - start) / len;
            int sy = (int) Math.floor(p * (FZCLIENT_LH + 2)) - 1;
            for (int lx = 5; lx < FZCLIENT_LW - 5; lx++) {     // stops short of the corner brackets
                if (sy >= 0 && sy < FZCLIENT_LH) {
                    int c = fzclientGet(lx, sy);
                    if (fzclientDark(c)) fzclientPx(lx, sy, fzclientScan);
                    else if (c != fzclientRed && c != fzclientRedD && c != fzclientCyan && c != fzclientCyanD)
                        fzclientPx(lx, sy, fzclientW);       // the split copies keep their colour
                }
                if (sy - 1 >= 0 && sy - 1 < FZCLIENT_LH && fzclientDark(fzclientGet(lx, sy - 1)))
                    fzclientPx(lx, sy - 1, fzclientG2);
            }
        }
    }

    // galaxy: pixel art on a logical 80 x 128 grid, only palette colours (the same as the picture's), stepped motion.
    // Stars twinkle in palette steps, cross stars flare, a sparkle pops up now and then, light bands sweep over the
    // nebulae and spin out along the galaxy's arms (palette cycling: a pixel goes one tone up its own ramp).
    private static final int galaxyS0 = 0x0b0820, galaxyS1 = 0x130d30, galaxyS2 = 0x1d1446;
    private static final int galaxyST1 = 0x5c5c9e, galaxyST2 = 0xa8baff, galaxyST3 = 0xfff6e0;
    /** Ramps (dark to light): magenta nebula, blue nebula, galaxy. A shimmering pixel moves one step up its ramp. */
    private static final int[][] galaxyRamps = {
            {0x341a58, 0x5a2474, 0x8a338e, 0xc2569e, 0xe486b8},
            {0x1c2766, 0x2c4596, 0x4a70c2, 0x7aa0e0, 0x7aa0e0},
            {0x4a3a9c, 0x7a78d6, 0xb8a6ee, 0xeec4e8, 0xffe6c4, 0xfffaf0}};
    /** Big cross stars (logical x, y), the same as in the picture. */
    private static final int[][] galaxyBig = {{9, 9}, {31, 4}, {74, 36}, {5, 64}, {73, 110}, {47, 101}, {20, 81}, {57, 6}, {36, 72}};
    private static final double galaxyGX = 40, galaxyGY = 46, galaxyGA = -0.5, galaxyGQ = 0.48, galaxyTW = 2.15;

    private static Cape galaxyFor;
    private static int galaxyB;                       // texture pixels per logical pixel
    // shimmering pixels: logical index ly*80+lx, ramp, level in the ramp, band coordinate
    private static int[] galaxyShPos, galaxyShRamp, galaxyShLvl, galaxyShPh;
    private static int galaxyShN;
    // little stars: logical index, level 1..3, colour when off (a neighbour's), phase and pace
    private static int[] galaxyStPos, galaxyStLvl, galaxyStOff;
    private static float[] galaxyStPh, galaxyStRate;
    private static int galaxyStN;

    private static int galaxyBaseAt(int lx, int ly) {
        return cur.base[(cur.s + ly * galaxyB) * cur.w + cur.s + lx * galaxyB] & 0xFFFFFF;
    }

    private static boolean galaxySkyAt(int lx, int ly) {
        return lx >= 0 && ly >= 0 && lx < 80 && ly < 128 && cur.sky[ly * galaxyB * cur.fw() + lx * galaxyB];
    }

    /** One logical pixel (a galaxyB x galaxyB block) in a flat palette colour, only on the sky. */
    private static void galaxyPx(int lx, int ly, int rgb) {
        if (!galaxySkyAt(lx, ly)) return;
        int b = galaxyB, c = 0xFF000000 | rgb;
        int i0 = (cur.s + ly * b) * cur.w + cur.s + lx * b;
        for (int y = 0; y < b; y++) {
            int i = i0 + y * cur.w;
            for (int x = 0; x < b; x++) px[i + x] = c;
        }
    }

    private static boolean galaxyDark(int rgb) { return rgb == galaxyS0 || rgb == galaxyS1 || rgb == galaxyS2; }

    private static void galaxyInit() {
        galaxyFor = cur;
        galaxyB = Math.max(1, cur.fw() / 80);
        int ns = 0, nt = 0;
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1) {
                galaxyShPos = new int[ns]; galaxyShRamp = new int[ns]; galaxyShLvl = new int[ns]; galaxyShPh = new int[ns];
                galaxyStPos = new int[nt]; galaxyStLvl = new int[nt]; galaxyStOff = new int[nt];
                galaxyStPh = new float[nt]; galaxyStRate = new float[nt];
                galaxyShN = ns; galaxyStN = nt; ns = 0; nt = 0;
            }
            for (int ly = 0; ly < 128; ly++) {
                for (int lx = 0; lx < 80; lx++) {
                    if (!galaxySkyAt(lx, ly)) continue;
                    int c = galaxyBaseAt(lx, ly);
                    if (c == galaxyST1 || c == galaxyST2 || c == galaxyST3) {
                        boolean big = false;
                        for (int[] g : galaxyBig) if (Math.abs(lx - g[0]) + Math.abs(ly - g[1]) <= 1) big = true;
                        if (big) continue;
                        if (pass == 1) {
                            galaxyStPos[nt] = ly * 80 + lx;
                            galaxyStLvl[nt] = c == galaxyST1 ? 1 : c == galaxyST2 ? 2 : 3;
                            int off = lx > 0 ? galaxyBaseAt(lx - 1, ly) : galaxyBaseAt(lx + 1, ly);
                            galaxyStOff[nt] = (off == galaxyST1 || off == galaxyST2 || off == galaxyST3) ? galaxyS1 : off;
                            galaxyStPh[nt] = (float) (rnd(lx, ly) * Math.PI * 2);
                            galaxyStRate[nt] = (float) (1.2 + rnd(ly, lx) * 2.4);
                        }
                        nt++;
                        continue;
                    }
                    int ramp = -1, lvl = 0;
                    for (int r = 0; r < 3 && ramp < 0; r++) {
                        int top = r == 2 ? 4 : r == 1 ? 3 : 4;   // only the colours the picture uses
                        for (int k = 0; k < top; k++) if (galaxyRamps[r][k] == c) { ramp = r; lvl = k; break; }
                    }
                    if (ramp < 0) continue;
                    if (pass == 1) {
                        int ph;
                        if (ramp == 2) {   // along the spiral: the band runs out along the arms
                            double dx = lx + .5 - galaxyGX, dy = ly + .5 - galaxyGY;
                            double ca = Math.cos(galaxyGA), sa = Math.sin(galaxyGA);
                            double u = (dx * ca + dy * sa) / 2, v = (-dx * sa + dy * ca) / galaxyGQ / 2;
                            double r = Math.hypot(u, v), th = Math.atan2(v, u);
                            double sp = th - galaxyTW * Math.log(r + .6);
                            double a = sp / Math.PI;                 // one arm per 1.0
                            ph = (int) Math.floor((a - Math.floor(a)) * 40) + (r < 3.4 ? 1000 : 0);
                        } else {           // a wide sweep whose front is ragged in 3x3 clumps
                            ph = lx + ly + (int) (rnd(lx / 3 + 50, ly / 3 + 20) * 9);
                        }
                        galaxyShPos[ns] = ly * 80 + lx;
                        galaxyShRamp[ns] = ramp;
                        galaxyShLvl[ns] = lvl;
                        galaxyShPh[ns] = ph;
                    }
                    ns++;
                }
            }
        }
    }

    private static void galaxy(double t) {
        if (galaxyFor != cur) galaxyInit();

        // ---- nebula bands and the galaxy's arms: one tone up while a band passes
        int neb = (int) Math.floor(t * 10), arm = (int) Math.floor(t * 8);
        boolean corePulse = ((int) Math.floor(t * 4) % 23) == 0;
        for (int i = 0; i < galaxyShN; i++) {
            int ph = galaxyShPh[i], ramp = galaxyShRamp[i], up;
            int lx = galaxyShPos[i] % 80, ly = galaxyShPos[i] / 80;
            if (ramp == 2) {
                if (ph >= 1000) { up = corePulse ? 1 : 0; }
                else {
                    int k = ((ph - arm) % 40 + 40) % 40;
                    up = k < 3 ? 1 : (k == 3 && ((lx + ly) & 1) == 0) ? 1 : 0;
                }
            } else {
                // the cloud's edge tone stays put; brighter lumps stay lit a little longer than the rest
                int k = ((ph - neb) % 240 + 240) % 240, lv = galaxyShLvl[i];
                up = lv >= 1 && (k < 5 || (k < 8 && lv >= 2)) ? 1 : 0;
            }
            if (up == 0) continue;
            galaxyPx(lx, ly, galaxyRamps[ramp][galaxyShLvl[i] + 1]);
        }

        // ---- little stars: up or down one palette step, now and then
        for (int i = 0; i < galaxyStN; i++) {
            double s = Math.sin(t * galaxyStRate[i] + galaxyStPh[i]);
            int lvl = galaxyStLvl[i];
            if (s > .8) lvl++;
            else if (s < -.75) lvl--;
            if (lvl == galaxyStLvl[i]) continue;
            int lx = galaxyStPos[i] % 80, ly = galaxyStPos[i] / 80;
            if (lvl <= 0) { galaxyPx(lx, ly, galaxyStOff[i]); continue; }
            galaxyPx(lx, ly, lvl == 1 ? galaxyST1 : lvl == 2 ? galaxyST2 : galaxyST3);
            if (lvl > 3 && s > .95) {   // the brightest ones get a tiny cross for a moment
                galaxyPx(lx - 1, ly, galaxyST1); galaxyPx(lx + 1, ly, galaxyST1);
                galaxyPx(lx, ly - 1, galaxyST1); galaxyPx(lx, ly + 1, galaxyST1);
            }
        }

        // ---- cross stars: rest, flare (longer arms), dim
        for (int i = 0; i < galaxyBig.length; i++) {
            int gx = galaxyBig[i][0], gy = galaxyBig[i][1];
            // one shared 6.3 s cycle with the stars spread evenly (in a shuffled order) over it,
            // so at most one is at full flare at a time
            double ph0 = ((i * 4) % galaxyBig.length) / (double) galaxyBig.length;
            int f = (int) Math.floor(((t / 6.3 + ph0) % 1.0) * 32);   // 32 steps per cycle
            if (f == 14 || f == 17) {         // half flare
                galaxyPx(gx - 1, gy, galaxyST3); galaxyPx(gx + 1, gy, galaxyST3);
                galaxyPx(gx, gy - 1, galaxyST3); galaxyPx(gx, gy + 1, galaxyST3);
                galaxyPx(gx - 2, gy, galaxyST1); galaxyPx(gx + 2, gy, galaxyST1);
                galaxyPx(gx, gy - 2, galaxyST1); galaxyPx(gx, gy + 2, galaxyST1);
            } else if (f == 15 || f == 16) {  // full flare
                galaxyPx(gx - 1, gy, galaxyST3); galaxyPx(gx + 1, gy, galaxyST3);
                galaxyPx(gx, gy - 1, galaxyST3); galaxyPx(gx, gy + 1, galaxyST3);
                galaxyPx(gx - 2, gy, galaxyST2); galaxyPx(gx + 2, gy, galaxyST2);
                galaxyPx(gx, gy - 2, galaxyST2); galaxyPx(gx, gy + 2, galaxyST2);
                galaxyPx(gx - 3, gy, galaxyST1); galaxyPx(gx + 3, gy, galaxyST1);
                galaxyPx(gx, gy - 3, galaxyST1); galaxyPx(gx, gy + 3, galaxyST1);
                galaxyPx(gx - 1, gy - 1, galaxyST1); galaxyPx(gx + 1, gy - 1, galaxyST1);
                galaxyPx(gx - 1, gy + 1, galaxyST1); galaxyPx(gx + 1, gy + 1, galaxyST1);
            } else if (f >= 26) {             // resting dim
                galaxyPx(gx, gy, galaxyST2);
                galaxyPx(gx - 1, gy, galaxyST1); galaxyPx(gx + 1, gy, galaxyST1);
                galaxyPx(gx, gy - 1, galaxyST1); galaxyPx(gx, gy + 1, galaxyST1);
            }
        }

        // ---- an occasional sparkle on dark sky: a 7-step sprite
        for (int lane = 0; lane < 2; lane++) {
            double per = lane == 0 ? 1.7 : 2.3;
            double tt = t / per + lane * .37;
            int slot = (int) Math.floor(tt);
            int f = (int) Math.floor((tt - slot) * 12);   // steps 0..6 show, the rest is a pause
            if (f > 6) continue;
            int sx = -1, sy = -1;
            for (int k = 0; k < 8 && sx < 0; k++) {   // a spot of plain dark sky
                int x = 3 + (int) (rnd(slot * 3 + lane, k) * 74), y = 3 + (int) (rnd(k, slot * 5 + lane) * 120);
                if (galaxySkyAt(x, y) && galaxyDark(galaxyBaseAt(x, y))) { sx = x; sy = y; }
            }
            if (sx < 0) continue;
            int r = f <= 3 ? f : 6 - f;                  // 0 1 2 3 2 1 0
            int core = r == 0 ? galaxyST1 : r == 1 ? galaxyST2 : galaxyST3;
            galaxyPx(sx, sy, core);
            if (r >= 1) {
                int a1 = r == 1 ? galaxyST1 : galaxyST2;
                galaxyPx(sx - 1, sy, a1); galaxyPx(sx + 1, sy, a1); galaxyPx(sx, sy - 1, a1); galaxyPx(sx, sy + 1, a1);
            }
            if (r >= 2) {
                int a2 = r == 2 ? galaxyST1 : galaxyST2;
                galaxyPx(sx - 2, sy, a2); galaxyPx(sx + 2, sy, a2); galaxyPx(sx, sy - 2, a2); galaxyPx(sx, sy + 2, a2);
            }
            if (r >= 3) {
                galaxyPx(sx - 3, sy, galaxyST1); galaxyPx(sx + 3, sy, galaxyST1);
                galaxyPx(sx, sy - 3, galaxyST1); galaxyPx(sx, sy + 3, galaxyST1);
            }
        }
    }

    // ------------------------------------------------------------------ neon (synthwave city, pixel art)
    // Drawn on the picture's 80 x 128 logical grid (one logical pixel = a block of texture pixels), flat palette
    // colours only: tubes switch between off / dim / lit in whole steps, the sun's stripes slide a row at a time.

    private static final int NEON_S0 = 0x0b0420, NEON_S1 = 0x1a0838, NEON_S2 = 0x2e0c4e, NEON_S3 = 0x4c1460, NEON_S4 = 0x74206e;
    private static final int NEON_SY = 0xffe27a, NEON_SO = 0xffa24a, NEON_SP = 0xff5a6e, NEON_SD = 0xd02c6c;
    private static final int NEON_MID = 0x1e0a34, NEON_MOR = 0x12061e;
    private static final int NEON_C0 = 0x2a6a7a, NEON_C1 = 0x2ee6f0, NEON_C2 = 0xd0ffff;
    private static final int NEON_K0 = 0x7a2a6a, NEON_K1 = 0xff3fae, NEON_K2 = 0xffd0f0;
    private static final int NEON_V0 = 0x5a3a8a, NEON_V1 = 0xb05cff, NEON_V2 = 0xeed8ff;
    private static final int NEON_GRID = 0xc02ab0, NEON_GRID0 = 0x5a1a6a, NEON_HOR = 0xff6ad8, NEON_RAIN = 0xc8b8ff;
    private static final int NEON_HZ = 92, NEON_RT = 61, NEON_SUNEND = 67;
    private static final int[][] NEON_STARS = {{22, 6}, {31, 12}, {46, 4}, {55, 10}, {60, 20}, {26, 24}, {50, 26}, {37, 17},
            {70, 8}, {76, 19}, {4, 7}, {12, 2}, {42, 31}, {58, 33}, {20, 33}, {66, 24}};
    /** 2x1 city windows that switch on and off: left pixel x, y, lit colour. */
    private static final int[][] NEON_WIN = {{27, 79, NEON_SY}, {40, 84, NEON_K1}, {49, 82, NEON_SY}, {35, 80, NEON_C1}, {53, 87, NEON_SY}};
    private static final String[] NEON_HEART = {
            ".XXX...XXX.",
            "X...X.X...X",
            "X....X....X",
            "X.........X",
            "X.........X",
            ".X.......X.",
            "..X.....X..",
            "...X...X...",
            "....X.X....",
            ".....X.....",
    };
    /** Heart sign: its tube, the lit glass beside it, a one-step ring on the plate (packed lx | ly << 8). */
    private static int[] neonHeartCore, neonHeartSide, neonHeartRing;
    /** Floor rows 92..127: the static vertical grid lines. */
    private static boolean[] neonVGrid;

    private static boolean neonHeartAt(int x, int y) {
        x -= 66; y -= 42;
        return x >= 0 && x < 11 && y >= 0 && y < 10 && NEON_HEART[y].charAt(x) == 'X';
    }

    private static void neonInit() {
        int[] core = new int[200], side = new int[200], ring = new int[200];
        int nc = 0, ns = 0, nr = 0;
        for (int y = 41; y <= 52; y++) {
            for (int x = 65; x <= 77; x++) {
                if (neonHeartAt(x, y)) { core[nc++] = x | y << 8; continue; }
                boolean n1 = neonHeartAt(x - 1, y) || neonHeartAt(x + 1, y) || neonHeartAt(x, y - 1) || neonHeartAt(x, y + 1);
                if (n1) { side[ns++] = x | y << 8; continue; }
                boolean n2 = neonHeartAt(x - 2, y) || neonHeartAt(x + 2, y) || neonHeartAt(x, y - 2) || neonHeartAt(x, y + 2)
                        || neonHeartAt(x - 1, y - 1) || neonHeartAt(x + 1, y - 1) || neonHeartAt(x - 1, y + 1) || neonHeartAt(x + 1, y + 1);
                if (n2) ring[nr++] = x | y << 8;
            }
        }
        neonHeartCore = java.util.Arrays.copyOf(core, nc);
        neonHeartSide = java.util.Arrays.copyOf(side, ns);
        neonHeartRing = java.util.Arrays.copyOf(ring, nr);
        boolean[] vg = new boolean[80 * 36];
        for (int ly = NEON_HZ + 8; ly < 128; ly++) {
            int dyy = ly - NEON_HZ;
            for (int k = -6; k <= 6; k++) {
                if (k != 0 && dyy < 12 + 3 * Math.max(0, Math.abs(k) - 3)) continue;
                double xa = 39.5 + k * 18.0 * (dyy - 1) / 35.0, xb = 39.5 + k * 18.0 * dyy / 35.0;
                int a = (int) Math.round(Math.min(xa, xb)), b = (int) Math.round(Math.max(xa, xb));
                if (k != 0 && b > a) b--;
                for (int x = Math.max(0, a); x <= Math.min(79, b); x++) vg[dyy * 80 + x] = true;
            }
        }
        neonVGrid = vg;
    }

    /** Fills one logical pixel of the outside face with a palette colour. */
    private static void neonPx(int lx, int ly, int rgb) {
        if (lx < 0 || ly < 0 || lx >= 80 || ly >= 128) return;
        int fw = cur.fw(), fh = cur.fh();
        int x0 = lx * fw / 80, x1 = (lx + 1) * fw / 80, y0 = ly * fh / 128, y1 = (ly + 1) * fh / 128;
        int c = 0xFF000000 | rgb;
        for (int y = y0; y < y1; y++) {
            int row = (cur.s + y) * cur.w + cur.s;
            for (int x = x0; x < x1; x++) px[row + x] = c;
        }
    }

    /** Whether a logical pixel is open sky in the picture's mask. */
    private static boolean neonSky(int lx, int ly) {
        if (lx < 0 || ly < 0 || lx >= 80 || ly >= 128) return false;
        int fw = cur.fw();
        return cur.sky[(ly * cur.fh() / 128) * fw + lx * fw / 80];
    }

    private static boolean neonInSun(int lx, int ly) {
        int dx = lx - 40, dy = ly - 58;
        return ly <= NEON_SUNEND && (dx * 2 + 1) * (dx * 2 + 1) + (dy * 2 + 1) * (dy * 2 + 1) < 4 * 441;
    }

    private static int neonBand(int i) {
        return i <= 0 ? NEON_S0 : i == 1 ? NEON_S1 : i == 2 ? NEON_S2 : i == 3 ? NEON_S3 : NEON_S4;
    }

    private static int neonSkyIdx(int lx, int ly) {
        int i = 0;
        for (int k = 0; k < 4; k++) {
            int b = k == 0 ? 20 : k == 1 ? 40 : k == 2 ? 58 : 76;
            if (ly >= b) i = k + 1;
            else {
                int d = b - ly;
                if (k < 2 && d == 1 && (lx + ly) % 2 == 0) i = k + 1;
                else if (k < 2 && d == 2 && lx % 4 == (ly % 2) * 2) i = k + 1;
                break;
            }
        }
        return i;
    }

    private static int neonSunCol(int ly) {
        return ly < 47 ? NEON_SY : ly < 56 ? NEON_SO : ly < 62 ? NEON_SP : NEON_SD;
    }

    /** A tube switch state now: 0 off, 1 dim, 2 lit. */
    private static int neonState(double t, int which) {
        long fr = (long) Math.floor(t * 20);
        double cyc, ph, o;
        switch (which) {
            case 0:   // cyan: steady, now and then a buzzing flicker
                cyc = Math.floor(t / 6.0); ph = t - cyc * 6.0; o = .3 + rnd(cyc, 11) * 4.6;
                if (rnd(cyc, 12) < .8 && ph > o && ph < o + .8) return rnd(fr / 2, 13) < .5 ? 0 : rnd(fr, 14) < .5 ? 1 : 2;
                return 2;
            case 1:   // pink trim, upper
                cyc = Math.floor(t / 7.0); ph = t - cyc * 7.0; o = rnd(cyc, 21) * 6;
                if (rnd(cyc, 22) < .6 && ph > o && ph < o + .5) return rnd(fr, 23) < .5 ? 0 : 2;
                return 2;
            case 2:   // pink trim, lower: a bad tube that sometimes hangs dim
                cyc = Math.floor(t / 5.0); ph = t - cyc * 5.0; o = rnd(cyc, 31) * 3;
                if (rnd(cyc, 32) < .5 && ph > o && ph < o + 1.6) return ph < o + .3 ? (rnd(fr, 33) < .5 ? 0 : 2) : 1;
                return 2;
            case 3:   // heart sign: buzzes on, glows, goes out, rests
                ph = t % 5.0;
                if (ph < .7) return rnd(fr, 41) < .45 ? 0 : rnd(fr, 42) < .5 ? 1 : 2;
                if (ph < 3.9) return 2;
                if (ph < 4.05) return 1;
                return 0;
            default:  // violet: lit, a rare short dip
                cyc = Math.floor(t / 4.0); ph = t - cyc * 4.0; o = rnd(cyc, 51) * 3.5;
                if (rnd(cyc, 52) < .4 && ph > o && ph < o + .25) return 1;
                return 2;
        }
    }

    /** A straight tube along a row (horiz) or column, from a to b at position p: dim = one tone, lit = core + side glass. */
    private static void neonTube(boolean horiz, int p, int a, int b, int st, int c1, int c2) {
        if (st == 0) return;
        for (int i = a; i <= b; i++) {
            if (st == 1) { neonPx(horiz ? i : p, horiz ? p : i, c1); continue; }
            if (horiz) { neonPx(i, p - 1, c1); neonPx(i, p + 1, c1); neonPx(i, p, c2); }
            else { neonPx(p - 1, i, c1); neonPx(p + 1, i, c1); neonPx(p, i, c2); }
        }
    }

    /** Neon city: the sun's stripes slide down, stars twinkle, the tubes flicker, the grid scrolls, rain falls. */
    private static void neon(double t) {
        if (neonVGrid == null) neonInit();
        // the sun: stripes in its lower half slide down a row at a time (each row all sun or all sky)
        int off = (int) Math.floor(t * 4) % 6;
        for (int ly = 37; ly <= NEON_SUNEND; ly++) {
            int gapTh = ly >= 50 ? 1 + (ly - 50) / 6 : 0;
            boolean gap = gapTh > 0 && ((ly - 50 - off) % 6 + 6) % 6 < gapTh;
            int sc = neonSunCol(ly);
            for (int lx = 19; lx < 62; lx++) {
                if (!neonInSun(lx, ly) || !neonSky(lx, ly)) continue;
                neonPx(lx, ly, gap ? neonBand(neonSkyIdx(lx, ly)) : sc);
            }
        }
        // stars: palette steps, two of them flash into a little cross
        for (int i = 0; i < NEON_STARS.length; i++) {
            int sx = NEON_STARS[i][0], sy = NEON_STARS[i][1];
            if (!neonSky(sx, sy)) continue;
            double r = rnd(Math.floor(t * 2.5 + rnd(i, 61) * 40), i + 62);
            if (r < .3) neonPx(sx, sy, neonBand(neonSkyIdx(sx, sy)));
            else if (r < .8) continue;   // as painted
            else if (r < .93 || (i != 2 && i != 8)) neonPx(sx, sy, NEON_RAIN);
            else {
                neonPx(sx - 1, sy, NEON_V0); neonPx(sx + 1, sy, NEON_V0);
                neonPx(sx, sy - 1, NEON_V0); neonPx(sx, sy + 1, NEON_V0);
                neonPx(sx, sy, NEON_V2);
            }
        }
        // a few 2x1 city windows switching on and off
        for (int i = 0; i < NEON_WIN.length; i++) {
            boolean on = rnd(Math.floor(t * .7 + i * .37), i + 70) > .4;
            int c = on ? NEON_WIN[i][2] : NEON_MID;
            neonPx(NEON_WIN[i][0], NEON_WIN[i][1], c);
            neonPx(NEON_WIN[i][0] + 1, NEON_WIN[i][1], c);
        }
        if (t % 1.6 < .35) neonPx(8, 4, NEON_SP);       // antenna lights
        if ((t + .8) % 1.6 < .35) neonPx(47, 54, NEON_SY);

        // ---- rain: short streaks falling a whole pixel at a time, behind the sun and the city
        for (int i = 0; i < 9; i++) {
            double sp = 40 + rnd(i, 81) * 20, len = 130;
            double pos = t * sp + rnd(i, 83) * len;
            double cyc = Math.floor(pos / len);
            int y = (int) Math.floor(pos - cyc * len) - 10;
            int x = (int) (rnd(cyc, i + 84) * 80);
            for (int k = 0; k < 2; k++) {
                int yy = y - k;
                if (yy < NEON_HZ && neonSky(x, yy) && !neonInSun(x, yy)) neonPx(x, yy, NEON_RAIN);
            }
        }

        int sc = neonState(t, 0), sk1 = neonState(t, 1), sk2 = neonState(t, 2), sh = neonState(t, 3), sv = neonState(t, 4);
        // ---- the floor, redrawn whole: dark ground, sun reflection bars, tube reflections, scrolling grid
        int step = (int) Math.floor(t * 6);
        for (int ly = NEON_HZ + 1; ly < 128; ly++)
            for (int lx = 0; lx < 80; lx++) neonPx(lx, ly, lx <= 16 || lx >= NEON_RT ? NEON_MOR : NEON_S1);
        int sw = (step / 3) % 2;                          // the reflection breathes a pixel wider and back
        for (int lx = 40 - 7 - sw; lx <= 40 + 7 + sw; lx++) neonPx(lx, 94, NEON_SO);
        for (int lx = 40 - 4 - sw; lx <= 40 + 4 + sw; lx++) neonPx(lx, 96, NEON_SP);
        for (int lx = 40 - 2; lx <= 40 + 2; lx++) neonPx(lx, 98, NEON_SD);
        for (int ly = 101; ly <= 125; ly++) {             // tube reflections, broken by ripples
            int k = ly + step;
            if (k % 4 == 0) continue;
            boolean wob = (k / 4) % 2 == 1;
            if (sc > 0 && k % 4 != 1) neonPx(14 + (wob ? 1 : 0), ly, sc == 2 ? NEON_C1 : NEON_C0);
            if (sv > 0 && k % 4 != 3) neonPx(63 - (wob ? 1 : 0), ly, sv == 2 ? NEON_V1 : NEON_V0);
        }
        for (int ly = NEON_HZ + 8; ly < 128; ly++) {
            int row = (ly - NEON_HZ) * 80, gc = ly - NEON_HZ <= 14 ? NEON_GRID0 : NEON_GRID;
            for (int lx = 0; lx < 80; lx++) if (neonVGrid[row + lx]) neonPx(lx, ly, gc);
        }
        for (int lx = 0; lx < 80; lx++) neonPx(lx, 99, NEON_GRID0);   // far line
        double phase = (t * .5) % 1.0;
        for (int i = 1; i < 12; i++) {                    // grid lines coming towards us
            double dl = 30.0 / (i - phase);
            int yl = NEON_HZ + (int) Math.round(dl);
            if (yl < 101) continue;
            int gc = dl < 12 ? NEON_GRID0 : NEON_GRID;
            for (int lx = 0; lx < 80; lx++) {
                neonPx(lx, yl, gc);
                if (dl > 18) neonPx(lx, yl + 1, gc);
            }
        }
        for (int lx = 0; lx < 80; lx++) neonPx(lx, NEON_HZ, NEON_HOR);

        // ---- the tubes
        neonTube(false, 14, 18, 90, sc, NEON_C1, NEON_C2);
        neonTube(true, 22, 0, 11, sk1, NEON_K1, NEON_K2);
        neonTube(true, 25, 0, 11, sk2, NEON_K1, NEON_K2);
        neonTube(true, 33, 64, 79, sv, NEON_V1, NEON_V2);
        neonTube(false, 63, 33, 90, sv, NEON_V1, NEON_V2);
        if (sh == 2) {
            for (int p : neonHeartRing) neonPx(p & 255, p >> 8, NEON_K0);
            for (int p : neonHeartSide) neonPx(p & 255, p >> 8, NEON_K1);
            for (int p : neonHeartCore) neonPx(p & 255, p >> 8, NEON_K2);
        } else if (sh == 1) {
            for (int p : neonHeartCore) neonPx(p & 255, p >> 8, NEON_K1);
        }
    }

    // ------------------------------------------------------------------ aurora

    // Pixel art on an 80 x 128 logical grid (1 logical pixel = 2x2 texture pixels at 1024x512), palette colours only.
    private static final int AURORA_SKY0 = 0x0a0d22, AURORA_SKY1 = 0x10173a, AURORA_SKY2 = 0x172452, AURORA_SKY3 = 0x1f3263;
    private static final int AURORA_STAR = 0xf2f6ff, AURORA_STARD = 0x7f8fc4;
    private static final int AURORA_AU0 = 0x1b5e5c, AURORA_AU1 = 0x2aa37a, AURORA_AU2 = 0x67e8a0, AURORA_AU3 = 0xd2ffe0;
    private static final int AURORA_AUV = 0x3b2a78, AURORA_AUP = 0xa8467e, AURORA_REF0 = 0x173c5a, AURORA_REF1 = 0x22706c;
    private static final int AURORA_ICED = 0x0f1834, AURORA_ICE = 0x182850, AURORA_ICEL = 0x3a5a90;
    private static final int AURORA_LAKE = 91, AURORA_HOR = 90, AURORA_SHORE = 112, AURORA_NSTAR = 26;
    private static final int[] AURORA_TW = {1, 1, 2, 1, 0, 0, 1, 0, -1, 0};   // twinkle steps: -1 off, 0 dim, 1 bright, 2 cross
    private static final int[][] AURORA_FS = {{12, 59}, {47, 66}, {71, 55}};   // feature stars (4-point crosses)
    private static final int[] auroraSX = new int[AURORA_NSTAR], auroraSY = new int[AURORA_NSTAR];
    /** Per column: ray lengths of the near / far curtain, pink-tip flag, and the dither clusters along the 3 sky seams. */
    private static final int[] auroraRA = new int[80], auroraRB = new int[80], auroraCL = new int[240];
    private static final boolean[] auroraPK = new boolean[80];
    /** Per logical column, this frame: lower edges, levels (0..3) and gap flags of the near and far curtains. */
    private static final int[] auroraEA = new int[80], auroraLA = new int[80], auroraEB = new int[80], auroraLB = new int[80];
    private static final boolean[] auroraGA = new boolean[80], auroraGB = new boolean[80];
    static {
        int seed = 1234567;
        for (int i = 0; i < AURORA_NSTAR; i++) {
            seed = seed * 1103515245 + 12345; auroraSX[i] = 2 + ((seed >>> 8) % 76 + 76) % 76;
            seed = seed * 1103515245 + 12345; auroraSY[i] = 2 + ((seed >>> 8) % 70 + 70) % 70;
        }
        for (int lx = 0; lx < 80; lx++) {
            int h = auroraH(lx, 77);
            auroraRA[lx] = h % 9 < 2 ? 4 + (h >>> 4) % 6 : h % 9 < 4 ? 1 + (h >>> 4) % 2 : 0;
            int g = auroraH(lx, 91);
            auroraRB[lx] = g % 6 == 0 ? 2 + (g >>> 4) % 3 : 0;
            auroraPK[lx] = auroraH(lx, 19) % 5 < 2;
        }
        for (int i = 0; i < 3; i++) {
            int lx = auroraH(i, 3) % 9;
            while (lx < 80) {
                int len = 2 + auroraH(lx, i + 50) % 5, kind = 1 + auroraH(lx, i + 60) % 2;
                for (int k = 0; k < len && lx + k < 80; k++) auroraCL[i * 80 + lx + k] = (k == 0 || k == len - 1) ? 1 : kind;
                lx += len + 7 + auroraH(lx, i + 70) % 14;
            }
        }
    }

    private static int auroraH(int a, int b) {
        int h = a * 374761393 + b * 668265263; h = (h ^ (h >>> 13)) * 1274126177; return (h ^ (h >>> 16)) & 0x7fffffff;
    }

    /** Fills logical pixel (lx, ly) with rgb if it is background (sky / open ice). */
    private static void auroraPx(int lx, int ly, int rgb) {
        int k = cur.fw() / 80, fw = cur.fw();
        if (lx < 0 || ly < 0 || lx >= 80 || ly >= 128) return;
        int x0 = lx * k, y0 = ly * k;
        if (!cur.sky[y0 * fw + x0]) return;
        int c = 0xFF000000 | rgb;
        for (int dy = 0; dy < k; dy++) {
            int row = (cur.s + y0 + dy) * cur.w + cur.s + x0;
            for (int dx = 0; dx < k; dx++) px[row + dx] = c;
        }
    }

    private static int auroraLevel(double v) { return v > 1.0 ? 3 : v > 0.2 ? 2 : v > -0.6 ? 1 : 0; }

    private static int auroraSkyBg(int lx, int ly) {
        int i = ly < 28 ? 0 : ly < 52 ? 1 : ly < 74 ? 2 : 3;
        int b = i == 0 ? 28 : i == 1 ? 52 : 74;
        int col = i == 0 ? AURORA_SKY0 : i == 1 ? AURORA_SKY1 : i == 2 ? AURORA_SKY2 : AURORA_SKY3;
        if (i < 3) {
            int next = i == 0 ? AURORA_SKY1 : i == 1 ? AURORA_SKY2 : AURORA_SKY3;
            int d = b - ly, h = auroraCL[i * 80 + lx];
            if (d == 1 && h == 1 && ((lx + ly) & 1) == 0) col = next;
            else if (d == 1 && h == 2) col = next;
            else if (d == 2 && h == 2 && ((lx + ly) & 1) == 0) col = next;
        }
        return col;
    }

    /** The curtains' colour at logical (lx, ly) this frame, or -1. */
    private static int auroraCurtain(int lx, int ly) {
        if (!auroraGA[lx]) {
            int lv = auroraLA[lx], d = auroraEA[lx] - ly, L = 3 + 2 * lv;
            if (d == -1) { if (lv == 3 && auroraPK[lx]) return AURORA_AUP; }
            else if (d == 0) return lv >= 2 ? AURORA_AU3 : lv == 1 ? AURORA_AU2 : AURORA_AU1;
            else if (d == 1) return lv >= 1 ? AURORA_AU2 : AURORA_AU1;
            else if (d >= 2 && d <= L / 2 + 1) return AURORA_AU1;
            else if (d > 1 && d <= L) return AURORA_AU0;
            else if (d > L) {
                int rl = auroraRA[lx] * (lv + 1) / 4;
                if (d <= L + rl) return (d == L + rl && rl >= 3) ? AURORA_AUV : d <= L + rl / 3 ? AURORA_AU1 : AURORA_AU0;
            }
        }
        if (auroraGB[lx]) return -1;
        int lb = auroraLB[lx], e = auroraEB[lx] - ly, M = 2 + lb;
        if (e == 0) return lb >= 2 ? AURORA_AU2 : AURORA_AU1;
        if (e == 1) return lb >= 1 ? AURORA_AU1 : AURORA_AU0;
        if (e >= 2 && e <= M) return AURORA_AU0;
        int rl = auroraRB[lx] * (lb + 1) / 2;
        if (e > M && e <= M + rl) return e == M + rl ? AURORA_AUV : AURORA_AU0;
        return -1;
    }

    /**
     * Northern lights as pixel art: two ribbon curtains whose lower edges sway in whole pixels, whose columns step
     * through depths and palette tones (the ripple) and which break into slowly drifting gaps; a few uneven rays,
     * stars twinkling in palette steps, feature crosses, and the lights mirrored on the lake with shimmering rows.
     */
    private static void aurora(double t) {
        for (int lx = 0; lx < 80; lx++) {
            auroraEA[lx] = (int) Math.round(44 + 2.5 * Math.sin(lx * .085 + t * .4) + 1.2 * Math.sin(lx * .19 - t * .65 + 1) - (lx - 40) * .12);
            auroraLA[lx] = auroraLevel(Math.sin(lx * .62 + t * 1.8) + .6 * Math.sin(lx * .27 - t * 1.1));
            auroraGA[lx] = Math.sin(lx * .11 + t * .25 + 1.3) + .4 * Math.sin(lx * .29 - t * .4) < -1.1;
            auroraEB[lx] = (int) Math.round(23 + 2 * Math.sin(lx * .07 - t * .3 + 2) + Math.sin(lx * .17 + t * .5) + (lx - 40) * .1);
            auroraLB[lx] = auroraLevel(Math.sin(lx * .5 - t * 1.4 + 3) + .6 * Math.sin(lx * .31 + t * .8));
            auroraGB[lx] = Math.sin(lx * .13 - t * .2 + 4) + .4 * Math.sin(lx * .37 + t * .3) < -0.95;
        }
        // the sky
        for (int ly = 0; ly < AURORA_LAKE; ly++) {
            for (int lx = 0; lx < 80; lx++) {
                int c = auroraCurtain(lx, ly);
                auroraPx(lx, ly, c >= 0 ? c : auroraSkyBg(lx, ly));
            }
        }
        // stars, where no curtain is in front
        for (int i = 0; i < AURORA_NSTAR; i++) {
            int sx = auroraSX[i], sy = auroraSY[i];
            int step = AURORA_TW[(int) (Math.floor(t * (2 + i % 3) + i * 3.7)) % AURORA_TW.length];
            if (i % 4 != 0 && step == 2) step = 1;
            if (step < 0 || auroraCurtain(sx, sy) >= 0) continue;
            auroraPx(sx, sy, step == 0 ? AURORA_STARD : AURORA_STAR);
            if (step == 2) {
                if (sx > 0 && auroraCurtain(sx - 1, sy) < 0) auroraPx(sx - 1, sy, AURORA_STARD);
                if (sx < 79 && auroraCurtain(sx + 1, sy) < 0) auroraPx(sx + 1, sy, AURORA_STARD);
                if (sy > 0 && auroraCurtain(sx, sy - 1) < 0) auroraPx(sx, sy - 1, AURORA_STARD);
                if (auroraCurtain(sx, sy + 1) < 0) auroraPx(sx, sy + 1, AURORA_STARD);
            }
        }
        // feature stars: 4-point crosses stepping small / big / dim
        for (int k = 0; k < AURORA_FS.length; k++) {
            int sx = AURORA_FS[k][0], sy = AURORA_FS[k][1];
            int ph = ((int) Math.floor(t * 1.3) + k * 2) % 5;
            auroraPx(sx, sy, ph == 4 ? AURORA_STARD : AURORA_STAR);
            if (ph == 4) continue;
            int a1 = ph >= 2 ? AURORA_STAR : AURORA_STARD;
            auroraPx(sx - 1, sy, a1); auroraPx(sx + 1, sy, a1); auroraPx(sx, sy - 1, a1); auroraPx(sx, sy + 1, a1);
            if (ph >= 2) {
                auroraPx(sx - 2, sy, AURORA_STARD); auroraPx(sx + 2, sy, AURORA_STARD);
                auroraPx(sx, sy - 2, AURORA_STARD); auroraPx(sx, sy + 2, AURORA_STARD);
            }
        }
        // the lake: mirror image squeezed 3x, rows shifting a pixel, glints on the water lines
        int f = (int) Math.floor(t * 5), gf = (int) Math.floor(t * 3);
        for (int ly = AURORA_LAKE; ly < AURORA_SHORE; ly++) {
            int ph = (ly + f) & 3, sh = ph == 0 ? 1 : ph == 2 ? -1 : 0;
            int src = AURORA_HOR - (ly - AURORA_HOR) * 3;
            boolean line = ly % 3 == 2;
            for (int lx = 0; lx < 80; lx++) {
                int sx = lx + sh;
                if (sx < 0) sx = 0; else if (sx > 79) sx = 79;
                int c = auroraCurtain(sx, src);
                int base = line ? AURORA_ICED : AURORA_ICE;
                int g = (lx * 3 + ly * 7 + gf * (ly % 2 == 0 ? 1 : -1)) % 29;
                if (g < 0) g += 29;
                if (ly % 3 == 0 && g < 2) base = AURORA_ICEL;
                int o;
                if (c == AURORA_AU3 || c == AURORA_AU2) o = line ? AURORA_REF0 : AURORA_AU1;
                else if (c == AURORA_AU1) o = line ? base : AURORA_REF1;
                else if (c == AURORA_AU0) o = line ? base : AURORA_REF0;
                else o = base;
                auroraPx(lx, ly, o);
            }
        }
    }

    // ------------------------------------------------------------------ midnight

    // Pixel art on an 80 x 128 grid (one grid pixel = a square block of texture pixels), palette colours only.
    private static final int midnightW = 80, midnightH = 128, midnightHZ = 74;
    private static final double midnightMX = 40, midnightMY = 28, midnightMR = 12.5;
    private static final int midnightSTAR0 = 0xf2f0ff, midnightSTAR1 = 0x9aa6dc, midnightSTAR2 = 0x56659e;
    private static final int midnightREF0 = 0xfbf5e0, midnightREF1 = 0xb4c0e8, midnightREF2 = 0x6a80bc;
    /** Cloud tones: moonlit top, body, shadowed underside, outline; the top on the moon's disc. */
    private static final int midnightCLH = 0x7084c0, midnightCLB = 0x56659e, midnightCLS = 0x26336a,
            midnightCLO = 0x161d3c, midnightSILVER = 0xb4c0e8;
    /** Stars: x, y, bright (1) or small (0); the same list as the picture. */
    private static final int[] midnightSTARS = {
            9, 9, 1, 67, 7, 1, 20, 23, 1, 71, 37, 1, 57, 55, 1, 31, 49, 1,
            3, 24, 0, 16, 4, 0, 30, 6, 0, 47, 3, 0, 61, 15, 0, 76, 21, 0, 63, 29, 0, 75, 52, 0,
            23, 40, 0, 50, 49, 0, 67, 62, 0, 44, 58, 0, 12, 31, 0, 78, 5, 0, 37, 2, 0, 4, 47, 0, 24, 13, 0,
            55, 7, 0, 8, 16, 0, 36, 59, 0,
    };
    /** Cloud sprites: h = moonlit top, b = body, s = shadowed underside. The outline is added around them. */
    private static final String[][] midnightSPR = {
            {
                    "         hhhh          ",
                    "   hhh hhbbbbhh        ",
                    "  hbbbhbbbbbbbbhhhh    ",
                    " hbbbbbbbbbbbbbbbbbhh  ",
                    "hbbbbbbbbbbbbbbbbbbbbh ",
                    "bbbbbbbbbbbbbbbbbbbbbbh",
                    "sbbbbbbbbbbbbbbbbbbbbbs",
                    " sssssbbbbbbbbbbssssss ",
                    "      ssssssssss       ",
            },
            {
                    "   hhh      ",
                    " hhbbbhhh   ",
                    "hbbbbbbbbhh ",
                    " sssssssssss",
            },
            {
                    "   hhhh        ",
                    " hhbbbbhhhh    ",
                    "sssssssssssss  ",
            },
            {
                    "     hhh          ",
                    "   hhbbbhh hhh    ",
                    "  hbbbbbbbhbbbhh  ",
                    " hbbbbbbbbbbbbbbh ",
                    "hbbbbbbbbbbbbbbbbh",
                    "sbbbbbbbbbbbbbbbss",
                    " sssssbbbbbbssss  ",
                    "      ssssss      ",
            },
    };
    /** Clouds: sprite, row, speed (grid pixels a second), start offset, gap after it. */
    private static final double[][] midnightCLOUDS = {
            {0, 29, 0.55, 40, 34}, {1, 9, 0.35, 10, 40}, {2, 47, 0.8, 60, 26}, {3, 54, 0.65, 5, 46}, {2, 20, 0.45, 70, 52},
    };
    private static byte[][] midnightSpr;          // sprites (one pixel border added) as 0 empty, 1 h, 2 b, 3 s, 4 outline
    private static int[] midnightSprW;
    private static int[] midnightBase;            // the picture per grid pixel
    private static boolean[] midnightSky;         // per grid pixel: background
    private static boolean[] midnightMoon;        // per grid pixel: on the moon's disc
    private static boolean[] midnightCloudOk;     // where clouds may go: the sky above the sea and the moon
    private static int[] midnightRef;             // grid pixels of the moon's path: y * 80 + x
    private static int[] midnightRefRow;          // index into midnightRef where each path row starts (rows HZ+1..121)
    private static int midnightK;
    private static int[] midnightBaseOf;          // which picture the tables were built from

    private static int midnightHash(int a, int b) {
        int h = a * 374761393 + b * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (h ^ (h >>> 16)) & 0x7fffffff;
    }

    /** Fills one grid pixel with a palette colour. */
    private static void midnightPx(int lx, int ly, int rgb) {
        if (lx < 0 || ly < 0 || lx >= midnightW || ly >= midnightH) return;
        int k = midnightK, w = cur.w, i0 = (cur.s + ly * k) * w + cur.s + lx * k, c = 0xFF000000 | rgb;
        for (int j = 0; j < k; j++) {
            int i = i0 + j * w;
            for (int q = 0; q < k; q++) px[i + q] = c;
        }
    }

    private static void midnightSkyPx(int lx, int ly, int rgb) {
        if (lx < 0 || ly < 0 || lx >= midnightW || ly >= midnightH || !midnightSky[ly * midnightW + lx]) return;
        midnightPx(lx, ly, rgb);
    }

    private static void midnightInit() {
        int k = Math.max(1, cur.fw() / midnightW);
        midnightK = k;
        int n = midnightW * midnightH;
        midnightBase = new int[n];
        midnightSky = new boolean[n];
        midnightMoon = new boolean[n];
        midnightCloudOk = new boolean[n];
        int fw = cur.fw();
        for (int y = 0; y < midnightH; y++) for (int x = 0; x < midnightW; x++) {
            int i = y * midnightW + x, fx = x * k + k / 2, fy = y * k + k / 2;
            midnightBase[i] = cur.base[(cur.s + y * k) * cur.w + cur.s + x * k] & 0xFFFFFF;
            midnightSky[i] = cur.sky[fy * fw + fx];
            midnightMoon[i] = Math.hypot(x + .5 - midnightMX, y + .5 - midnightMY) < midnightMR;
            midnightCloudOk[i] = y < midnightHZ - 2 && (midnightSky[i] || midnightMoon[i]);
        }
        // sprites with a one-pixel border; empty border cells next to the sides or bottom become outline
        midnightSpr = new byte[midnightSPR.length][];
        midnightSprW = new int[midnightSPR.length];
        for (int s = 0; s < midnightSPR.length; s++) {
            String[] rows = midnightSPR[s];
            int sw = rows[0].length() + 2, sh = rows.length + 2;
            byte[] b = new byte[sw * sh];
            for (int y = 0; y < rows.length; y++) for (int x = 0; x < rows[0].length(); x++) {
                char ch = x < rows[y].length() ? rows[y].charAt(x) : ' ';
                b[(y + 1) * sw + x + 1] = (byte) (ch == 'h' ? 1 : ch == 'b' ? 2 : ch == 's' ? 3 : 0);
            }
            byte[] o = b.clone();
            for (int y = 0; y < sh; y++) for (int x = 0; x < sw; x++) {
                if (b[y * sw + x] != 0) continue;
                boolean side = (x > 0 && b[y * sw + x - 1] > 1) || (x < sw - 1 && b[y * sw + x + 1] > 1)
                        || (y > 0 && b[(y - 1) * sw + x] != 0);
                if (side) o[y * sw + x] = 4;
            }
            midnightSpr[s] = o;
            midnightSprW[s] = sw;
        }
        // the moon's path on the water: the widening wedge of the picture with its side dashes, a little wider
        int[] tmp = new int[n];
        midnightRefRow = new int[122 - midnightHZ + 1];
        int m = 0;
        for (int y = midnightHZ + 1; y <= 121; y++) {
            midnightRefRow[y - midnightHZ - 1] = m;
            double hw = 1.5 + (y - midnightHZ - 1) * .27 + 4;
            for (int x = (int) Math.floor(midnightMX - hw); x <= (int) (midnightMX + hw); x++) {
                if (x < 0 || x >= midnightW || !midnightSky[y * midnightW + x]) continue;
                tmp[m++] = y * midnightW + x;
            }
        }
        midnightRefRow[122 - midnightHZ] = m;
        midnightRef = new int[m];
        System.arraycopy(tmp, 0, midnightRef, 0, m);
        midnightBaseOf = cur.base;
    }

    private static void midnight(double t) {
        if (midnightBaseOf != cur.base || midnightK != Math.max(1, cur.fw() / midnightW)) midnightInit();
        midnightWater(t);
        midnightStars(t);
        midnightClouds(t);
    }

    /** Stars twinkle in palette steps: a bright flash with long arms now and then, a dim moment, else as drawn. */
    private static void midnightStars(double t) {
        for (int i = 0; i < midnightSTARS.length; i += 3) {
            int x = midnightSTARS[i], y = midnightSTARS[i + 1], big = midnightSTARS[i + 2], h = midnightHash(x, y);
            double period = 2.6 + (h % 1000) / 1000.0 * 3.2;
            double v = t / period + (h >>> 10) % 1000 / 1000.0;
            v -= Math.floor(v);
            if (big == 1) {
                if (v < .10) {            // flash: long thin arms
                    midnightSkyPx(x, y, midnightSTAR0);
                    midnightSkyPx(x - 1, y, midnightSTAR1); midnightSkyPx(x + 1, y, midnightSTAR1);
                    midnightSkyPx(x, y - 1, midnightSTAR1); midnightSkyPx(x, y + 1, midnightSTAR1);
                    midnightSkyPx(x - 2, y, midnightSTAR2); midnightSkyPx(x + 2, y, midnightSTAR2);
                    midnightSkyPx(x, y - 2, midnightSTAR2); midnightSkyPx(x, y + 2, midnightSTAR2);
                } else if (v > .55 && v < .68) {   // dim: no arms
                    int bg = midnightBase[y * midnightW + x - 2];
                    midnightSkyPx(x - 1, y, bg); midnightSkyPx(x + 1, y, bg);
                    midnightSkyPx(x, y - 1, bg); midnightSkyPx(x, y + 1, bg);
                    midnightSkyPx(x, y, midnightSTAR1);
                }
            } else {
                if (v < .08) {
                    midnightSkyPx(x, y, midnightSTAR0);
                    if (v > .02 && v < .06) {
                        midnightSkyPx(x - 1, y, midnightSTAR2); midnightSkyPx(x + 1, y, midnightSTAR2);
                        midnightSkyPx(x, y - 1, midnightSTAR2); midnightSkyPx(x, y + 1, midnightSTAR2);
                    }
                } else if (v > .45 && v < .62) midnightSkyPx(x, y, midnightSTAR2);
            }
        }
    }

    /** The moon's path: each row of dashes rocks a pixel left and right on its own beat, and a few glints pop. */
    private static void midnightWater(double t) {
        int step = (int) Math.floor(t * 2.5);
        for (int y = midnightHZ + 1; y <= 121; y++) {
            int r = y - midnightHZ - 1, a = midnightRefRow[r], b = midnightRefRow[r + 1];
            if (a == b) continue;
            int ph = (step + midnightHash(y, 17) % 4) & 3;
            int sh = ph == 1 ? 1 : ph == 3 ? -1 : 0;
            if (y - midnightHZ < 4) sh = 0;   // calm near the horizon
            if (sh == 0) continue;
            for (int i = a; i < b; i++) {
                int g = midnightRef[i], src = g - sh;
                int sx = src % midnightW;
                if (sx < 0 || sx >= midnightW || !midnightSky[src]) continue;
                midnightPx(g % midnightW, y, midnightBase[src]);
            }
        }
        // glints: a short bright dash on a dark row between the path's rows, on for a moment, then gone
        for (int k = 0; k < 4; k++) {
            int h = midnightHash(k, 99);
            double period = 1.1 + (h % 100) / 100.0 * 0.9;
            double u = t / period + (h >>> 8) % 100 / 100.0;
            int cyc = (int) Math.floor(u);
            u -= cyc;
            if (u > .3) continue;
            int hh = midnightHash(k * 31 + cyc, 7);
            int y = midnightHZ + 7 + 2 * (hh % ((121 - midnightHZ - 8) / 2));
            double hw = 1.5 + (y - midnightHZ - 1) * .27;
            int x = (int) Math.floor(midnightMX - hw + (hh >>> 9) % 1000 / 1000.0 * (2 * hw));
            if (!midnightSky[y * midnightW + x] || !midnightSky[y * midnightW + x + 1]) continue;
            if (u < .1 || u > .2) midnightPx(x, y, midnightREF2);
            else { midnightPx(x, y, midnightREF0); midnightPx(x + 1, y, midnightREF1); }
        }
    }

    /** Pixel clouds drifting right in whole grid pixels; behind the trees, a silver lining on the moon. */
    private static void midnightClouds(double t) {
        for (double[] c : midnightCLOUDS) {
            int s = (int) c[0], row = (int) c[1] - 1;
            byte[] spr = midnightSpr[s];
            int sw = midnightSprW[s], sh = spr.length / sw;
            int loop = midnightW + sw + (int) c[4];
            int x0 = (int) Math.floor(t * c[2] + c[3]) % loop - sw;
            for (int y = 0; y < sh; y++) {
                int ly = row + y;
                if (ly < 0) continue;
                for (int x = 0; x < sw; x++) {
                    int v = spr[y * sw + x];
                    if (v == 0) continue;
                    int lx = x0 + x;
                    if (lx < 0 || lx >= midnightW) continue;
                    int g = ly * midnightW + lx;
                    if (!midnightCloudOk[g]) continue;
                    int col = v == 1 ? (midnightMoon[g] ? midnightSILVER : midnightCLH)
                            : v == 2 ? midnightCLB : v == 3 ? midnightCLS : midnightCLO;
                    midnightPx(lx, ly, col);
                }
            }
        }
    }

    // ------------------------------------------------------------------ sakura

    // the picture's palette (pixel art on an 80 x 128 grid: every logical pixel is 2x2 texture pixels at S = 16)
    private static final int SAKURA_S2 = 0x6e3f84, SAKURA_S3 = 0xa04f8a, SAKURA_S4 = 0xd2687f, SAKURA_S7 = 0xffe0a0,
            SAKURA_SUN = 0xfff6d8, SAKURA_P1 = 0xd96a9a, SAKURA_P2 = 0xf3a0bf, SAKURA_P3 = 0xffd6e4,
            SAKURA_F1 = 0xffa944, SAKURA_F2 = 0xffe28a, SAKURA_L1 = 0x5f5a74, SAKURA_S5 = 0xef8f74,
            SAKURA_S0 = 0x2b1d4e, SAKURA_S1 = 0x45306e;
    private static final int[][] SAKURA_STARS = {{72, 5}, {77, 15}, {68, 22}, {66, 3}};
    // ripple rings (dx, dy pairs), growing
    private static final int[] SAKURA_R1 = {-1, -1, 0, -1, 1, -1, -2, 0, 2, 0, -1, 1, 0, 1, 1, 1};
    private static final int[] SAKURA_R2 = {-2, -2, -1, -2, 0, -2, 1, -2, 2, -2, -3, -1, 3, -1, -4, 0, 4, 0, -3, 1, 3, 1,
            -2, 2, -1, 2, 0, 2, 1, 2, 2, 2};
    private static final int[] SAKURA_R3 = {-3, -2, -1, -2, 1, -2, 3, -2, -5, -1, 5, -1, -6, 0, 6, 0, -5, 1, 5, 1,
            -3, 2, -1, 2, 1, 2, 3, 2};

    /** Fills logical pixel (lx, ly) of the 80 x 128 grid with a palette colour. */
    private static void sakuraPx(int lx, int ly, int rgb) {
        if (lx < 0 || ly < 0 || lx >= 80 || ly >= 128) return;
        int k = cur.fw() / 80, x0 = lx * k, y0 = ly * k;
        for (int y = y0; y < y0 + k; y++) {
            int row = (cur.s + y) * cur.w + cur.s;
            for (int x = x0; x < x0 + k; x++) px[row + x] = 0xFF000000 | rgb;
        }
    }

    /** Whether logical pixel (lx, ly) is open water (below the horizon, nothing in front). */
    private static boolean sakuraWater(int lx, int ly) {
        if (lx < 0 || ly < 93 || lx >= 80 || ly >= 128) return false;
        int k = cur.fw() / 80;
        return cur.sky[(ly * k) * cur.fw() + lx * k];
    }

    /** The water band one palette step brighter than the colour under (lx, ly); -1 on the sun's road. */
    private static int sakuraLighter(int lx, int ly) {
        int k = cur.fw() / 80;
        int c = cur.base[(cur.s + ly * k) * cur.w + cur.s + lx * k] & 0xFFFFFF;
        if (c == SAKURA_S0) return SAKURA_S1;
        if (c == SAKURA_S1) return SAKURA_S2;
        if (c == SAKURA_S2) return SAKURA_S3;
        if (c == SAKURA_S3) return SAKURA_S4;
        if (c == SAKURA_S4) return SAKURA_S5;
        return -1;
    }

    /** A ripple ring, each pixel one step brighter than the water it sits on. */
    private static void sakuraRing(int[] ring, int cx, int cy) {
        for (int j = 0; j < ring.length; j += 2) {
            int x = cx + ring[j], y = cy + ring[j + 1];
            if (!sakuraWater(x, y)) continue;
            int c = sakuraLighter(x, y);
            if (c >= 0) sakuraPx(x, y, c);
        }
    }

    /**
     * Sakura Torii: petals fall from the tree, flutter and sway, land on the water with a ripple and float away;
     * the sun's road glints, the stone lantern flickers, a few stars blink. All in whole logical pixels and
     * palette colours.
     */
    private static void sakura(double t) {
        // stars blinking (palette steps)
        int[][] stars = SAKURA_STARS;
        for (int i = 0; i < stars.length; i++) {
            double s = (t / (1.7 + i * .6) + i * .37) % 1.0;
            if (s < .12) sakuraPx(stars[i][0], stars[i][1], SAKURA_S2);
            else if (s > .55 && s < .7) sakuraPx(stars[i][0], stars[i][1], 0xffffff);
        }
        // the big star: arms show now and then
        double bs = (t / 3.1) % 1.0;
        if (bs < .3) {
            int arm = bs < .1 || bs > .2 ? SAKURA_S3 : SAKURA_P2;
            sakuraPx(72, 4, arm); sakuraPx(72, 6, arm); sakuraPx(71, 5, arm); sakuraPx(73, 5, arm);
            sakuraPx(72, 5, 0xffffff);
        }

        // glints on the sun's road: four glints, each one lasts 1.2 s, staggered so only one moves every 0.3 s
        for (int j = 0; j < 4; j++) {
            long gs = (long) Math.floor(t / 1.2 + j * .25);
            int ry = 1 + (int) (rnd(gs, j * 3 + 1) * 30);
            int y = 92 + ry;
            double hw = 10 - ry * .12;
            int x = 46 + (int) Math.round((rnd(gs, j * 3 + 2) * 2 - 1) * (hw - 1));
            if (!sakuraWater(x, y)) continue;
            sakuraPx(x, y, SAKURA_SUN);
            if (j == 0) { sakuraPx(x - 1, y, SAKURA_S7); sakuraPx(x + 1, y, SAKURA_S7); }
        }

        // lantern flicker: the window steps between bright, warm and dim
        long ls = (long) Math.floor(t / .13);
        double f = rnd(ls, 7);
        int inner = f < .62 ? SAKURA_F2 : (f < .9 ? SAKURA_F1 : SAKURA_S5);
        int outer = f < .62 ? SAKURA_F1 : (f < .9 ? SAKURA_S5 : SAKURA_F1);
        for (int y = 94; y <= 98; y++) {
            for (int x = 68; x <= 73; x++) {
                boolean in = x >= 69 && x <= 72 && y >= 95 && y <= 97;
                sakuraPx(x, y, in ? inner : outer);
            }
        }
        if (f < .3) {   // a bright moment lights the stone around the window
            sakuraPx(67, 96, SAKURA_S5); sakuraPx(74, 96, SAKURA_S5);
            sakuraPx(70, 93, SAKURA_S5); sakuraPx(71, 93, SAKURA_S5);
            sakuraPx(70, 99, SAKURA_S5); sakuraPx(71, 99, SAKURA_S5);
        }

        // petals
        for (int i = 0; i < 13; i++) {
            double period = 9 + rnd(i, 1) * 5;
            double tt = t + rnd(i, 2) * period;
            long cyc = (long) Math.floor(tt / period);
            double s = tt - cyc * period;            // seconds into this petal's life
            double x0 = rnd(cyc, i * 5 + 1) * 46, y0 = 34 + rnd(cyc, i * 5 + 2) * 14;
            double speed = 7 + rnd(cyc, i * 5 + 3) * 4, wind = 1.5 + rnd(cyc, i * 5 + 4) * 2.5;
            double landY = 97 + rnd(cyc, i * 5 + 5) * 29;
            double fall = (landY - y0) / speed;
            double sw = 1.6 + rnd(i, 3) * .8, amp = 2 + rnd(i, 4) * 1.5;
            if (s < fall) {
                double ph = s * Math.PI * 2 / sw + i;
                int x = (int) Math.floor(x0 + wind * s + Math.sin(ph) * amp);
                int y = (int) Math.floor(y0 + speed * s);
                // flutter sprite from the sway: flat, edge-on, tilted
                int fr = (int) Math.floor((Math.cos(ph) + 1) * 1.5);   // 0..3
                if (fr == 0) { sakuraPx(x, y, SAKURA_P3); sakuraPx(x + 1, y, SAKURA_P2); }
                else if (fr == 1) { sakuraPx(x, y, SAKURA_P3); sakuraPx(x, y + 1, SAKURA_P2); }
                else if (fr == 2) sakuraPx(x, y, SAKURA_P3);
                else { sakuraPx(x, y, SAKURA_P2); sakuraPx(x + 1, y - 1, SAKURA_P3); }
            } else {
                double phEnd = fall * Math.PI * 2 / sw + i;
                int lx = (int) Math.floor(x0 + wind * fall + Math.sin(phEnd) * amp);
                int ly = (int) Math.floor(landY);
                double on = s - fall;
                boolean water = sakuraWater(lx, ly);
                if (water) {
                    int st = (int) (on / .4);
                    if (st == 0) sakuraRing(SAKURA_R1, lx, ly);
                    else if (st == 1) sakuraRing(SAKURA_R2, lx, ly);
                    else if (st == 2) sakuraRing(SAKURA_R3, lx, ly);
                    int dx = (int) (on / 1.4);              // floats away slowly
                    if (sakuraWater(lx + dx, ly)) {
                        sakuraPx(lx + dx, ly, SAKURA_P2);
                        if (sakuraWater(lx + dx + 1, ly)) sakuraPx(lx + dx + 1, ly, SAKURA_P3);
                    }
                } else if (ly < 128 && on < 2.5) {
                    sakuraPx(lx, ly, SAKURA_P1);            // came down on the bank or the rock
                }
            }
        }
    }

    // ------------------------------------------------------------------ ocean (pixel art)

    /*
     * Deep sea, drawn as pixel art: the outside face is a grid of 80 x 128 cells (2x2 texture pixels each at the
     * usual size), every cell one colour from the palette below. Each frame redraws the background cells (water,
     * far rocks, kelp, the turtle, fish, bubbles); the reef in front stays as the picture has it.
     */
    private static final int OCEAN_W = 80, OCEAN_H = 128;
    private static final int[] OCEAN_WATER = {0xb4f0e8, 0x6fd3d6, 0x3fb0c8, 0x2a8db5, 0x206e9e, 0x1a5384, 0x153d68, 0x0b2240};
    private static final int OCEAN_O = 0x0e1e30, OCEAN_FOAM = 0xe6fbff;
    private static final int OCEAN_K1 = 0x1f5a3e, OCEAN_K2 = 0x3f8f4e, OCEAN_K3 = 0x8bd06a;
    private static final int OCEAN_T1 = 0x5a3a22, OCEAN_T2 = 0x9a6a34, OCEAN_T3 = 0xd4a050, OCEAN_HI = 0xe6d3a0;
    private static final int OCEAN_Y1 = 0xf08a30, OCEAN_Y2 = 0xffd448;
    /** Water bands: the row where each next (deeper) tone starts. */
    private static final int[] OCEAN_BANDS = {14, 28, 46, 66, 88};
    /** The surface line, repeating every 12 cells. */
    private static final int[] OCEAN_WAVE = {0, 0, 0, 1, 1, 2, 2, 2, 1, 1, 0, 0};
    /** Light rays from the sun at the upper right: centre and half width (in x + 0.35 y), length in rows, shimmer speed. */
    private static final int[] OCEAN_RAY_C = {18, 44, 70}, OCEAN_RAY_HW = {3, 2, 3}, OCEAN_RAY_LEN = {56, 42, 50};
    private static final double[] OCEAN_RAY_SP = {0.9, 1.4, 1.1};
    /** Kelp: x, top row, sway phase. They grow from row 124, behind the reef. */
    private static final int[][] OCEAN_KELP = {{4, 76, 0}, {31, 84, 17}, {47, 74, 31}, {72, 72, 44}};
    /** Fish school: offsets from the leader. */
    private static final int[] OCEAN_FISH_X = {0, 8, 9, 16, 17, 25}, OCEAN_FISH_Y = {0, -3, 3, -5, 2, -1};
    private static final String[][] OCEAN_FISH = {
            {".YYY.y", "YeYYyy", ".yyy.y"},
            {".YYY..", "YeYYyy", ".yyyy."}};
    /** Bubble sources (on the reef). */
    private static final int[][] OCEAN_BUB = {{38, 108}, {60, 96}, {47, 110}};

    /** The sea turtle seen from above, left half (mirrored for the right): body, then three flipper strokes. */
    private static final String[] OCEAN_TBODY = {
            "..............oooo",
            ".............okKKK",
            ".............okeKK",
            ".............okKKK",
            "..............okkk",
            "...............okk",
            "............oooooo",
            "..........oommmdmm",
            ".........omHHHdSSS",
            "........omHHSSdSSS",
            "........odHSSSdSSS",
            ".......omSdddddSSS",
            ".......omdSSSSdSSS",
            ".......odSSSSSdddd",
            ".......omSSSSSdSSS",
            ".......omSSSSSdSSS",
            "........omSddddSSS",
            "........omdSSSdSSS",
            ".........odSSSdddd",
            ".........omSSSdSSS",
            "..........omSddSSS",
            "..........omdSdSSS",
            "...........odSdSSS",
            "............omdSSS",
            ".............oomdm",
            "...............oom",
            "...............okk",
            "................ok"};
    private static final String[] OCEAN_TREAR = {
            ".........oo.......",
            "........okkoo.....",
            "........okKkko....",
            ".........okkkoo...",
            "..........oooo...."};
    private static final String[][] OCEAN_TFLIP = {
            {"oo................", "okoo..............", "okKkoo............", ".okKKkoo..........", "..okKKKkoo........",
                    "...okKKKkkoo......", "....ookKKkkkoo....", "......ookkkkkko...", "........oooooooo.."},
            {"...ooooo..........", ".ooKKKKkoooo......", "okKKKkkkkkkko.....", "okkkkkkkkkko......", ".oookkkkoooo......",
                    "....oooo.........."},
            {"........oooo......", "......ookKKko.....", ".....okKKkkko.....", "....okKKkkoo......", "...okKkkoo........",
                    "..okkkoo..........", "..okko............", ".okko.............", ".oko..............", "oko...............",
                    "oo................"}};
    private static final int[] OCEAN_TFLIP_ROW = {1, 7, 9};
    private static final int OCEAN_TW = 36, OCEAN_TH = 28, OCEAN_TX = 22, OCEAN_TY = 41;

    private static int[] oceanBuf;          // this frame's cells
    private static byte[] oceanTone;        // per cell: its water tone, -1 = in front of the background (not drawn)
    private static int[][] oceanTurtle;     // paddle frames (up, out, back), OCEAN_TW x OCEAN_TH, -1 = clear
    private static final int[] oceanRayEnd = new int[3];
    private static final byte[] oceanRowTone = new byte[OCEAN_H];   // plain band tone of each row (no dither)
    private static int oceanFw = -1, oceanK = 2;

    /** The plain water tone of a cell: bands (dithered where they meet) and the far rocks. */
    private static int oceanWaterTone(int lx, int ly) {
        int far = 98 - (int) Math.round(5 * Math.sin(lx * .11 + .5)) - (int) Math.round(2 * Math.sin(lx * .31 + 2));
        if (ly >= far) return 7;
        int tn = 1;
        for (int b : OCEAN_BANDS) {
            if (ly >= b) tn++;
            else {
                int d = b - ly;
                if (d == 1 && ((lx + ly) & 1) == 0) tn++;
                else if (d == 2 && (lx & 3) == (ly & 1) * 2) tn++;
                break;
            }
        }
        return tn;
    }

    private static int oceanColour(char ch, boolean right) {
        switch (ch) {
            case 'o': case 'e': return OCEAN_O;
            case 'K': return right ? OCEAN_K2 : OCEAN_K3;
            case 'k': return OCEAN_K2;
            case 'S': return OCEAN_T3;
            case 's': case 'm': return OCEAN_T2;
            case 'd': return OCEAN_T1;
            case 'H': return right ? OCEAN_T3 : OCEAN_HI;
            case 'Y': return OCEAN_Y2;
            case 'y': return OCEAN_Y1;
            default: return -1;
        }
    }

    /** Puts a half-sprite (mirrored to both sides) into a turtle frame, from row r0. */
    private static void oceanLayer(int[] f, String[] rows, int r0) {
        for (int r = 0; r < rows.length; r++) {
            String s = rows[r];
            for (int c = 0; c < 18; c++) {
                char ch = s.charAt(c);
                if (ch == '.') continue;
                f[(r0 + r) * OCEAN_TW + c] = oceanColour(ch, false);
                f[(r0 + r) * OCEAN_TW + OCEAN_TW - 1 - c] = oceanColour(ch, true);
            }
        }
    }

    private static void oceanInit() {
        int fw = cur.fw();
        oceanK = Math.max(1, fw / OCEAN_W);
        oceanBuf = new int[OCEAN_W * OCEAN_H];
        oceanTone = new byte[OCEAN_W * OCEAN_H];
        for (int ly = 0; ly < OCEAN_H; ly++) {
            int tn = 1;
            for (int b : OCEAN_BANDS) if (ly >= b) tn++;
            oceanRowTone[ly] = (byte) tn;
        }
        for (int ly = 0; ly < OCEAN_H; ly++) {
            for (int lx = 0; lx < OCEAN_W; lx++) {
                int x = Math.min(fw - 1, lx * oceanK + oceanK / 2), y = Math.min(cur.fh() - 1, ly * oceanK + oceanK / 2);
                oceanTone[ly * OCEAN_W + lx] = (byte) (cur.sky[y * fw + x] ? oceanWaterTone(lx, ly) : -1);
            }
        }
        oceanTurtle = new int[3][OCEAN_TW * OCEAN_TH];
        for (int f = 0; f < 3; f++) {
            java.util.Arrays.fill(oceanTurtle[f], -1);
            oceanLayer(oceanTurtle[f], OCEAN_TFLIP[f], OCEAN_TFLIP_ROW[f]);
            oceanLayer(oceanTurtle[f], OCEAN_TREAR, 20);
            oceanLayer(oceanTurtle[f], OCEAN_TBODY, 0);
        }
        oceanFw = fw;
    }

    /** One cell of the background (only where nothing of the reef is in front). */
    private static void oceanPx(int lx, int ly, int rgb) {
        if (lx < 0 || ly < 0 || lx >= OCEAN_W || ly >= OCEAN_H) return;
        int i = ly * OCEAN_W + lx;
        if (oceanTone[i] >= 0) oceanBuf[i] = rgb;
    }

    /** One row of a kelp strand: 3 cells wide at the foot, 2 in the middle, 1 at the tip, 2-cell leaves alternating. */
    private static void oceanKelpRow(int x, int y, int s, int h, int top) {
        oceanPx(x, y, OCEAN_K2);
        if (s < h * 3 / 4) oceanPx(x + 1, y, OCEAN_K1);
        if (s < h / 4) oceanPx(x - 1, y, OCEAN_K3);
        if (s % 7 == 4 && y > top + 3) {
            if (((s / 7) & 1) == 0) {
                oceanPx(x - 5, y - 2, OCEAN_K3); oceanPx(x - 4, y - 2, OCEAN_K3);
                oceanPx(x - 4, y - 1, OCEAN_K2); oceanPx(x - 3, y - 1, OCEAN_K3); oceanPx(x - 2, y - 1, OCEAN_K3);
                oceanPx(x - 3, y, OCEAN_K1); oceanPx(x - 2, y, OCEAN_K2); oceanPx(x - 1, y, OCEAN_K2);
            } else {
                oceanPx(x + 5, y - 2, OCEAN_K3); oceanPx(x + 6, y - 2, OCEAN_K3);
                oceanPx(x + 3, y - 1, OCEAN_K3); oceanPx(x + 4, y - 1, OCEAN_K3); oceanPx(x + 5, y - 1, OCEAN_K2);
                oceanPx(x + 2, y, OCEAN_K2); oceanPx(x + 3, y, OCEAN_K2); oceanPx(x + 4, y, OCEAN_K1);
            }
        }
        if (y == top) oceanPx(x, y - 1, OCEAN_K3);
    }

    /** Sea turtle over a coral reef: it paddles and bobs, kelp sways, fish pass, bubbles rise, rays shimmer. */
    private static void ocean(double t) {
        if (oceanFw != cur.fw()) oceanInit();
        int[] buf = oceanBuf;
        byte[] tone = oceanTone;
        // ray lengths grow and shrink in steps of 3 rows (the shimmer)
        for (int k = 0; k < 3; k++)
            oceanRayEnd[k] = 7 + OCEAN_RAY_LEN[k] + 3 * (int) Math.round(2 * Math.sin(t * OCEAN_RAY_SP[k] + k * 2.1));
        int ws = (int) (t * 3);
        // water, the surface line, light rays: a solid strip one tone lighter than the plain band (band dither is
        // replaced inside a ray, so the two never stack), with a checker only over its last 4 rows
        for (int ly = 0; ly < OCEAN_H; ly++) {
            int u = ly * 7 / 20;
            for (int lx = 0; lx < OCEAN_W; lx++) {
                int i = ly * OCEAN_W + lx;
                int tn = tone[i];
                if (tn < 0) continue;
                if (ly < 7) tn = ly < 3 + OCEAN_WAVE[(lx + ws) % 12] ? 0 : 1;
                else if (tn < 7) {
                    for (int k = 0; k < 3; k++) {
                        if (Math.abs(lx + u - OCEAN_RAY_C[k]) > OCEAN_RAY_HW[k]) continue;
                        int end = oceanRayEnd[k];
                        if (ly < end - 4) tn = oceanRowTone[ly] - 1;
                        else if (ly < end && ((lx + ly) & 1) == 0) tn = oceanRowTone[ly] - 1;
                        break;
                    }
                }
                buf[i] = OCEAN_WATER[tn];
            }
        }
        // glints on the surface
        for (int k = 0; k < 6; k++) {
            if ((((int) (t * 2.5)) + k) % 3 == 0) continue;
            int gx = (k * 17 + ((int) (t * 1.5)) * 5 + k * k * 3) % OCEAN_W, gy = 1 + k % 3;
            oceanPx(gx, gy, OCEAN_FOAM);
            oceanPx(gx + 1, gy, OCEAN_FOAM);
        }
        // a small school of fish crossing right to left
        int lead = 84 - (int) ((t % 15) * 8);
        for (int j = 0; j < OCEAN_FISH_X.length; j++) {
            int fx = lead + OCEAN_FISH_X[j];
            if (fx > OCEAN_W || fx < -6) continue;
            int fy = 25 + OCEAN_FISH_Y[j] + (Math.sin(t * 3 + j * 1.3) > 0 ? 0 : 1);
            String[] spr = OCEAN_FISH[(((int) (t * 5)) + j) & 1];
            for (int r = 0; r < 3; r++) for (int c = 0; c < 6; c++) {
                int col = oceanColour(spr[r].charAt(c), false);
                if (col >= 0) oceanPx(fx + c, fy + r, col);
            }
        }
        // kelp swaying, whole cells at a time
        for (int[] kp : OCEAN_KELP) {
            int top = kp[1], h = 124 - top;
            double ph = kp[2] * .1;
            for (int y = 124; y >= top; y--) {
                int s = 124 - y;
                double f = s / (double) h;
                int x = kp[0] + (int) Math.round(3 * f * Math.sin(t * 1.2 + ph + f * 2.2));
                oceanKelpRow(x, y, s, h, top);
            }
        }
        // bubbles rising from the reef, growing as they go
        for (int i = 0; i < 9; i++) {
            int[] src = OCEAN_BUB[i % 3];
            double p = 3.5 + rnd(i, 7) * 2, a = t / p + rnd(i, 8);
            a -= Math.floor(a);
            int by = src[1] - (int) (a * (src[1] - 3));
            if (by < 7) continue;
            int bx = src[0] + (int) Math.round(Math.sin(t * 2.3 + i * 1.9));
            if (a < .3) oceanPx(bx, by, OCEAN_FOAM);
            else if (a < .65) {
                oceanPx(bx, by - 1, OCEAN_WATER[0]); oceanPx(bx - 1, by, OCEAN_WATER[0]);
                oceanPx(bx + 1, by, OCEAN_WATER[0]); oceanPx(bx, by + 1, OCEAN_WATER[0]);
            } else {
                oceanPx(bx, by - 1, OCEAN_WATER[0]); oceanPx(bx + 1, by - 1, OCEAN_WATER[0]);
                oceanPx(bx - 1, by, OCEAN_WATER[0]); oceanPx(bx + 2, by, OCEAN_WATER[0]);
                oceanPx(bx - 1, by + 1, OCEAN_WATER[0]); oceanPx(bx + 2, by + 1, OCEAN_WATER[0]);
                oceanPx(bx, by + 2, OCEAN_WATER[0]); oceanPx(bx + 1, by + 2, OCEAN_WATER[0]);
                oceanPx(bx, by, OCEAN_FOAM);
            }
        }
        // the turtle: up, out, back, out; bobbing a cell
        int[] tf = oceanTurtle[OCEAN_STROKE[((int) (t / .3)) & 3]];
        int ty = OCEAN_TY + (Math.sin(t * 1.3) > 0 ? 0 : 1);
        for (int r = 0; r < OCEAN_TH; r++) for (int c = 0; c < OCEAN_TW; c++) {
            int col = tf[r * OCEAN_TW + c];
            if (col >= 0) oceanPx(OCEAN_TX + c, ty + r, col);
        }
        // into the texture, each cell a k x k block
        int k = oceanK, w = cur.w, s0 = cur.s;
        for (int ly = 0; ly < OCEAN_H; ly++) {
            for (int lx = 0; lx < OCEAN_W; lx++) {
                int i = ly * OCEAN_W + lx;
                if (tone[i] < 0) continue;
                int c = 0xFF000000 | buf[i];
                for (int dy = 0; dy < k; dy++) {
                    int row = (s0 + ly * k + dy) * w + s0 + lx * k;
                    for (int dx = 0; dx < k; dx++) px[row + dx] = c;
                }
            }
        }
    }
    private static final int[] OCEAN_STROKE = {0, 1, 2, 1};

    // ------------------------------------------------------------------ ember (volcano, pixel art)

    /** The ember picture's palette (the same constants as its generator): lava, smoke, stars. */
    private static final int EMBER_L0 = 0x5a1010, EMBER_L1 = 0xa81e12, EMBER_L2 = 0xe2501a, EMBER_L3 = 0xff9628,
            EMBER_L4 = 0xffd45e, EMBER_L5 = 0xfff6c8;
    private static final int EMBER_K0 = 0x231a2a, EMBER_K1 = 0x3a2c3a, EMBER_K2 = 0x5a4652, EMBER_KL = 0x6c3430;
    private static final int EMBER_STAR = 0xe8d8b8, EMBER_STAR_D = 0x6e5a70;
    private static final int[] EMBER_LAVA = {EMBER_L0, EMBER_L1, EMBER_L2, EMBER_L3, EMBER_L4, EMBER_L5};
    /** River colour cycle: index (ly + lx / 8 - step) & 7, so the bright bands run downhill. */
    private static final int[] EMBER_SEQ = {EMBER_L1, EMBER_L2, EMBER_L2, EMBER_L3, EMBER_L4, EMBER_L3, EMBER_L2, EMBER_L1};
    /** Crack pulse added to a seam's level, in steps. */
    private static final int[] EMBER_PULSE = {0, 0, 0, 0, 1, 1, 2, 1, 1, 0, 0, 0, -1, -1, -1, 0};
    /** Logical pixels (packed lx | ly << 8 | level << 16) of the rivers, the cracks, the crater and the stars. */
    private static int[] emberRiv, emberCrk, emberCra, emberStars;
    private static int emberB;
    private static Cape emberFor;

    /** Fills one logical pixel (emberB x emberB texture pixels) of the outside face with a palette colour. */
    private static void emberPx(int lx, int ly, int rgb) {
        int b = emberB;
        if (lx < 0 || ly < 0 || lx * b >= cur.fw() || ly * b >= cur.fh()) return;
        int i = (cur.s + ly * b) * cur.w + cur.s + lx * b, c = 0xFF000000 | rgb;
        for (int y = 0; y < b; y++, i += cur.w) for (int x = 0; x < b; x++) px[i + x] = c;
    }

    private static int emberBase(int lx, int ly) {
        return cur.base[(cur.s + ly * emberB) * cur.w + cur.s + lx * emberB] & 0xFFFFFF;
    }

    private static boolean emberSky(int lx, int ly) {
        if (lx < 0 || ly < 0 || lx * emberB >= cur.fw() || ly * emberB >= cur.fh()) return false;
        return cur.sky[ly * emberB * cur.fw() + lx * emberB];
    }

    private static int emberLevel(int rgb) {
        for (int i = 0; i < EMBER_LAVA.length; i++) if (EMBER_LAVA[i] == rgb) return i;
        return -1;
    }

    private static void emberLoad() {
        Cape c = cur;
        emberB = Math.max(1, c.fw() / 80);
        int gw = c.fw() / emberB, gh = c.fh() / emberB;
        int[] riv = new int[gw * gh], crk = new int[gw * gh], cra = new int[64], st = new int[256];
        int nr = 0, nc = 0, na = 0, ns = 0;
        for (int ly = 0; ly < gh; ly++) {
            for (int lx = 0; lx < gw; lx++) {
                int rgb = emberBase(lx, ly), lv = emberLevel(rgb), p = lx | ly << 8;
                if (rgb == EMBER_STAR || rgb == EMBER_STAR_D) {
                    if (ns < st.length && emberSky(lx, ly)) st[ns++] = p | (rgb == EMBER_STAR ? 1 << 16 : 0);
                } else if (lv >= 1 && ly >= 52 && ly <= 55) {
                    if (na < cra.length) cra[na++] = p | lv << 16;
                } else if (lv >= 1 && lv <= 4 && ly > 55 && ly < 102) {
                    riv[nr++] = p;
                } else if (lv >= 1 && lv <= 3 && ly >= 102) {
                    crk[nc++] = p | lv << 16;
                }
            }
        }
        emberRiv = java.util.Arrays.copyOf(riv, nr);
        emberCrk = java.util.Arrays.copyOf(crk, nc);
        emberCra = java.util.Arrays.copyOf(cra, na);
        emberStars = java.util.Arrays.copyOf(st, ns);
        emberFor = c;
    }

    /**
     * Ember: a volcano at night, as pixel art on an 80 x 128 grid. The lava rivers cycle their colour bands
     * downhill, the cracks in the ground pulse in steps, the crater pool flickers, stars twinkle, single-pixel
     * embers rise and cool through the lava colours, and every few seconds the crater erupts: a flash, a few
     * lava bombs on stepped arcs and a puff of smoke.
     */
    private static void ember(double t) {
        if (emberFor != cur) emberLoad();
        // rivers: palette cycling
        int step = (int) Math.floor(t * 7);
        for (int p : emberRiv) {
            int lx = p & 255, ly = (p >> 8) & 255;
            emberPx(lx, ly, EMBER_SEQ[(ly + lx / 8 - step) & 7]);
        }
        // cracks: a stepped pulse sweeping across the plates
        double ct = t * 5;
        for (int p : emberCrk) {
            int lx = p & 255, ly = (p >> 8) & 255, lv = p >> 16;
            int q = (int) Math.floor(ct - ly * .45 + (lx / 9) * 2.3 + (lx / 9 % 3) * 1.7);
            lv += EMBER_PULSE[q & 15];
            emberPx(lx, ly, EMBER_LAVA[lv < 0 ? 0 : lv > 4 ? 4 : lv]);
        }
        // the eruption clock
        double ep = 6.5, eq = t / ep, ec = Math.floor(eq), bt = (eq - ec) * ep;
        boolean flash = bt < .35;
        // crater pool: flickers a step down now and then, a step up during the flash
        int fs = (int) Math.floor(t * 8);
        for (int p : emberCra) {
            int lx = p & 255, ly = (p >> 8) & 255, lv = p >> 16;
            if (flash) lv++;
            else if (rnd(lx * 3 + ly, fs) < .28) lv--;
            emberPx(lx, ly, EMBER_LAVA[lv < 1 ? 1 : lv > 5 ? 5 : lv]);
        }
        // stars: twinkle in palette steps
        int ts = (int) Math.floor(t * 3);
        for (int p : emberStars) {
            int lx = p & 255, ly = (p >> 8) & 255;
            double r = rnd(lx, ly);
            int ph = (int) ((ts + (int) (r * 40)) % 23);
            if ((p >> 16) == 1) { if (ph == 0 || ph == 1) emberPx(lx, ly, EMBER_STAR_D); }
            else if (ph == 11) emberPx(lx, ly, EMBER_STAR);
        }
        // eruption: a puff of smoke (behind everything in front of the sky) and lava bombs
        if (bt < 2.6) {
            int r = bt < .5 ? 2 : bt < 1.2 ? 3 : 4;
            int cx = 40 + (int) Math.floor(bt * 3), cy = 49 - (int) Math.floor(bt * 9);
            int lit = bt < .9 ? EMBER_K2 : bt < 1.8 ? EMBER_K1 : EMBER_K0;
            int dark = bt < .9 ? EMBER_KL : bt < 1.8 ? EMBER_K0 : -1;
            if (bt < 2.3) {
                for (int dy = -r; dy <= r; dy++) {
                    for (int dx = -r; dx <= r; dx++) {
                        if (dx * dx + dy * dy > r * r + r / 2) continue;
                        int lx = cx + dx, ly = cy + dy;
                        if (!emberSky(lx, ly)) continue;
                        int col = dx + dy * 2 < 0 ? lit : dark;
                        if (col >= 0) emberPx(lx, ly, col);
                    }
                }
            }
            int nb = 4 + (int) (rnd(ec, 9) * 3);
            for (int j = 0; j < nb && bt < 2.0; j++) {
                double vx = (rnd(ec, j) - .5) * 34, vy = -(30 + rnd(j, ec) * 18);
                int x = 40 + (int) Math.floor(vx * bt), y = 53 + (int) Math.floor(vy * bt + 26 * bt * bt);
                if (y > 100) continue;
                double pt = Math.max(0, bt - .07);
                int x2 = 40 + (int) Math.floor(vx * pt), y2 = 53 + (int) Math.floor(vy * pt + 26 * pt * pt);
                if (x2 != x || y2 != y) emberPx(x2, y2, bt < 1 ? EMBER_L2 : EMBER_L1);
                emberPx(x, y, bt < .6 ? EMBER_L5 : bt < 1.2 ? EMBER_L4 : EMBER_L3);
            }
        }
        // embers: single pixels rising, cooling yellow -> red, then gone
        for (int i = 0; i < 18; i++) {
            double period = 2.4 + rnd(i, 1) * 2.6, q = t / period + rnd(i, 2);
            double cyc = Math.floor(q), a = q - cyc;
            boolean crater = i < 10;
            double x0, y0, hgt, lean;
            if (crater) {
                x0 = 36 + rnd(i, cyc) * 9; y0 = 52;
                hgt = 22 + rnd(cyc, i) * 34; lean = 3 + rnd(i + 7, cyc) * 12;
            } else {
                x0 = 2 + rnd(i, cyc) * 76; y0 = 104 + rnd(cyc, i + 3) * 20;
                hgt = 4 + rnd(cyc, i) * 9; lean = (rnd(i + 5, cyc) - .5) * 5;
            }
            double sway = Math.sin(t * (1.3 + rnd(i, 4)) + i * 2.1) * 1.2 * a;
            int x = (int) Math.floor(x0 + lean * a + sway), y = (int) Math.floor(y0 - hgt * a);
            int k = (int) (a * 5);
            int col = k == 0 ? EMBER_L5 : k == 1 ? EMBER_L4 : k == 2 ? EMBER_L3 : k == 3 ? EMBER_L2 : EMBER_L1;
            emberPx(x, y, col);
        }
    }


    // ------------------------------------------------------------------ sky lanterns (pixel art)
    // Drawn on the picture's 80 x 128 grid of flat "logical" pixels (2x2 texture pixels at 1024x512), with the
    // picture's palette only: everything moves in whole logical pixels, flames flicker between palette colours.

    /** The water line of the lantern cape (logical row). */
    private static final int lanternWL = 86;
    private static final int lanternO = 0x5a1e16, lanternCap = 0x3a1410, lantern1 = 0xa8402a, lantern2 = 0xdc6a34,
            lantern3 = 0xf8a44a, lantern4 = 0xffe08a, lanternF = 0xfff8e0, lanternStar = 0xe8dcff,
            lanternStarDim = 0x8a80b8, lanternRip = 0xbe5e5a, lanternRipLit = 0xe8925a;
    // sprites: c dark cap, o outline, 1-3 paper from dark to lit, 4 glowing paper, f flame
    private static final String[] lanternBig = {
            "ccccccc",
            "o11111o",
            "o12221o",
            "o12321o",
            "o23332o",
            "o23432o",
            ".o343o.",
            ".o4f4o.",
            "..ofo.."};
    private static final String[] lanternMid = {
            "ccccc",
            "o121o",
            "o232o",
            "o343o",
            ".ofo."};
    private static final String[] lanternSmall = {
            "c1c",
            "2f2"};
    private static final String[] lanternTiny = {"2", "f"};
    private static final String[] lanternDot = {"f"};
    /** The near lanterns that hover: centre x, top y (logical), 0 big / 1 middle, phase. */
    private static final int[][] lanternNear = {{42, 38, 0, 0}, {24, 52, 1, 3}, {60, 28, 1, 7}};
    /** Stars of the picture that now and then open into a little cross. */
    private static final int[][] lanternStars = {{6, 6}, {28, 4}, {47, 9}, {12, 27}, {77, 20}, {33, 11}, {17, 14}};
    /** Glints on the lake's ripple lines: x, row. */
    private static final int[][] lanternGlints = {{36, 92}, {26, 97}, {50, 97}, {38, 103}};

    private static void lantern(double t) {
        // stars
        for (int i = 0; i < lanternStars.length; i++) {
            int s = lanternHash((int) Math.floor(t * .8 + i * .37), i * 7 + 1) % 7;
            int x = lanternStars[i][0], y = lanternStars[i][1];
            if (s == 0) {
                lanternPx(x, y, lanternStar, true);
                lanternPx(x - 1, y, lanternStarDim, true);
                lanternPx(x + 1, y, lanternStarDim, true);
                lanternPx(x, y - 1, lanternStarDim, true);
                lanternPx(x, y + 1, lanternStarDim, true);
            } else if (s == 1) lanternPx(x, y, lanternStar, true);
        }
        // glints sliding along the ripple lines
        for (int i = 0; i < lanternGlints.length; i++) {
            int s = lanternHash((int) Math.floor(t * 1.5 + i * .53), i * 13 + 2) % 4;
            if (s == 0) continue;
            int x = lanternGlints[i][0] + s, y = lanternGlints[i][1];
            int c = y < 99 ? lanternRipLit : lanternRip;
            lanternPx(x, y, c, true);
            lanternPx(x + 1, y, c, true);
        }
        // the far lanterns: a calm few rising from behind the far hills, smaller as they go up, gone into the dusk
        for (int i = 0; i < 6; i++) {
            double per = 48;
            double k = t / per + i / 6.0 + rnd(i, 12) * .08;
            k -= Math.floor(k);
            if (k > .7) continue;
            int y = 84 - (int) Math.floor(k * 86);
            int x = 28 + ((i * 5) % 6) * 4 + (int) (rnd(i, 13) * 3)
                    + (int) Math.round((rnd(i, 14) - .5) * 22 * k + Math.sin(t * (.3 + rnd(i, 15) * .2) + i * 2.3) * 1.2);
            String[] spr = k < .22 ? lanternSmall : k < .5 ? lanternTiny : lanternDot;
            int lvl = k > .62 ? -2 : k > .54 ? -1 : lanternLevel(t, i + 10);
            if (y > 62 && lanternVisible(x, y + 1)) lanternReflect(x, y, 1, 2, t, i + 20);
            lanternSprite(spr, x, y, lvl);
        }
        // the near lanterns: hover and bob a pixel or two
        for (int i = 0; i < lanternNear.length; i++) {
            int[] q = lanternNear[i];
            int x = q[0] + (int) Math.round(Math.sin(t * .27 + q[3]) * 1.2);
            int y = q[1] + (int) Math.round(Math.sin(t * .55 + q[3] * 1.7) * 1.6);
            String[] spr = q[2] == 0 ? lanternBig : lanternMid;
            int lvl = lanternLevel(t, i);
            lanternReflect(x, y, q[2] == 0 ? 3 : 2, q[2] == 0 ? 6 : 4, t, i);
            lanternSprite(spr, x, y, lvl);
        }
    }

    /** Flame brightness 0..2 for a few frames at a time; mostly 1. */
    private static int lanternLevel(double t, int i) {
        int h = lanternHash((int) Math.floor(t * 7 + i * .41), i * 31 + 9) % 6;
        return h == 0 ? 0 : h == 1 ? 2 : 1;
    }

    private static int lanternHash(int a, int b) {
        int h = a * 374761393 + b * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (h ^ (h >>> 16)) & 0x7fffffff;
    }

    /** Fills logical pixel (lx, ly) of the outside face (80 x 128) with rgb; onlySky: not over what is in front. */
    private static void lanternPx(int lx, int ly, int rgb, boolean onlySky) {
        int p = cur.fw() / 80;
        if (lx < 0 || ly < 0 || lx >= 80 || ly >= 128 || p < 1) return;
        int x0 = lx * p, y0 = ly * p, fw = cur.fw();
        if (onlySky && !cur.sky[y0 * fw + x0]) return;
        for (int y = y0; y < y0 + p; y++) {
            int i = (cur.s + y) * cur.w + cur.s + x0;
            for (int x = 0; x < p; x++) px[i + x] = 0xFF000000 | rgb;
        }
    }

    private static int lanternColour(char ch, int lvl) {
        switch (ch) {
            case 'c': return lanternCap;
            case 'o': return lanternO;
            case '1': return lantern1;
            case '2': return lantern2;
            case '3': return lvl < 0 ? lantern2 : lantern3;
            case '4': return lvl == 0 ? lantern3 : lantern4;
            case 'f': return lvl == -2 ? lantern1 : lvl == -1 ? lantern2 : lvl == 0 ? lantern4 : lvl == 1 ? lanternF : lantern4;
            default: return -1;
        }
    }

    /** Draws a sprite with its top row at ly, centred on column cx. */
    private static void lanternSprite(String[] spr, int cx, int ly, int lvl) {
        int x0 = cx - spr[0].length() / 2;
        for (int r = 0; r < spr.length; r++) {
            String row = spr[r];
            for (int c = 0; c < row.length(); c++) {
                int rgb = lanternColour(row.charAt(c), lvl);
                if (rgb >= 0) lanternPx(x0 + c, ly + r, rgb, true);
            }
        }
    }

    /** The lantern's light on the lake: a short broken column of dashes below its mirror point that shimmers. */
    private static void lanternReflect(int cx, int ly, int w, int len, double t, int i) {
        int r0 = lanternWL + 1 + (lanternWL - ly) / 3;
        int st = (int) Math.floor(t * 4 + i * .3);
        for (int k = 0; k < len; k++) {
            int y = r0 + k * 2;
            if (y <= lanternWL || y >= 128) continue;
            int dw = Math.max(1, w - (k * 2 >= len ? 1 : 0));
            int j = (lanternHash(y * 3 + i, st) % 3 == 0) ? ((st & 1) == 0 ? 1 : -1) : 0;
            int c = k * 3 < len ? lantern3 : k * 3 < len * 2 ? lantern2 : lantern1;
            int x0 = cx + j - dw / 2;
            for (int x = 0; x < dw; x++) lanternPx(x0 + x, y, c, true);
        }
    }

    /** Whether logical pixel (lx, ly) shows the open sky (not behind a hill or pine). */
    private static boolean lanternVisible(int lx, int ly) {
        int p = cur.fw() / 80;
        if (lx < 0 || ly < 0 || lx >= 80 || ly >= 128 || p < 1) return false;
        return cur.sky[ly * p * cur.fw() + lx * p];
    }

    // ------------------------------------------------------------------ thunderstorm (pixel art, 80 x 128 grid)

    // palette ramps (same colours as the picture); the flash steps colours up their ramp
    private static final int[] STORM_NAVY = {0x101119, 0x1e2133, 0x2b2f46, 0x3d4260, 0x5f6584, 0x8d93b8, 0xc8cdea};
    private static final int[] STORM_SEA = {0x0a161b, 0x112328, 0x1a3337, 0x2a4b4d, 0x5e8784, 0xb3cfc8};
    private static final int[] STORM_ROCK = {0x191a24, 0x2c2e3d, 0x4a4d63, 0x5f6584};
    private static final int STORM_BOLT = 0xffffff, STORM_BOLTE = 0xffe066, STORM_BOLTD = 0x2b2f46;
    private static final int STORM_RAIN = 0x5f6584, STORM_RAIN2 = 0x8d93b8, STORM_RAINF = 0x3d4260, STORM_SPLASH = 0x5e8784;
    private static final int STORM_BEAM = 0xfff1b0, STORM_BEAM2 = 0xc9b46a, STORM_LAMP = 0xe0a640, STORM_LAMP2 = 0xfff1b0;
    private static final int STORM_GW = 80, STORM_GH = 128, STORM_HOR = 84, STORM_CX = 50, STORM_CY = 49;
    private static final double STORM_PERIOD = 4.2;

    /** Per logical pixel: the picture's colour, and its colour under a strong and a weak lightning flash. */
    private static int[] stormBase, stormF1, stormF2;
    private static boolean[] stormSkyL;
    private static int[] stormFor;
    private static int stormB = 2;

    // rain drops: column, phase, speed (logical px/s), landing row, length
    private static final int STORM_DROPS = 60;
    private static final int[] stormRx = new int[STORM_DROPS], stormRend = new int[STORM_DROPS], stormRlen = new int[STORM_DROPS];
    private static final double[] stormRph = new double[STORM_DROPS], stormRsp = new double[STORM_DROPS];
    // the current bolt (logical points) and its fork
    private static final int STORM_BN = 24, STORM_FN = 10;
    private static final int[] stormBx = new int[STORM_BN], stormBy = new int[STORM_BN], stormFx = new int[STORM_FN], stormFy = new int[STORM_FN];
    private static int stormBn, stormFn;
    private static long stormCycle = Long.MIN_VALUE;

    static {
        for (int i = 0; i < STORM_DROPS; i++) {
            // two densities: a heavy curtain under the left cloud, a light drizzle everywhere else
            boolean curtain = i < 34;
            stormRx[i] = curtain ? 2 + stormHash(i, 11) % 40 : stormHash(i, 11) % 80;
            stormRph[i] = (stormHash(i, 12) % 1000) / 1000.0;
            boolean near = i % 5 == 0;
            stormRsp[i] = near ? 150 : 100 + stormHash(i, 13) % 20;
            stormRend[i] = 88 + stormHash(i, 14) % 39;
            stormRlen[i] = near ? 5 : curtain ? 4 : 3;
        }
    }

    private static int stormHash(int a, int b) {
        int h = a * 374761393 + b * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (h ^ (h >>> 16)) & 0x7fffffff;
    }

    /** One logical pixel = a b x b block of texture pixels, one flat palette colour. */
    private static void stormPx(int lx, int ly, int rgb) {
        if (lx < 0 || ly < 0 || lx >= STORM_GW || ly >= STORM_GH) return;
        int b = stormB, s = cur.s, w = cur.w, c = 0xFF000000 | rgb;
        int i = (s + ly * b) * w + s + lx * b;
        for (int dy = 0; dy < b; dy++, i += w) for (int dx = 0; dx < b; dx++) px[i + dx] = c;
    }

    private static boolean stormSky(int lx, int ly) {
        return lx >= 0 && ly >= 0 && lx < STORM_GW && ly < STORM_GH && stormSkyL[ly * STORM_GW + lx];
    }

    /** The lighthouse and its gallery (the rain and the beam leave it alone). */
    private static boolean stormTower(int lx, int ly) {
        int dx = lx - STORM_CX;
        if (ly < 39 || ly > 95) return false;
        if (ly <= 52) return dx >= -5 && dx < 5;
        if (ly <= 55) return dx >= -6 && dx < 6;
        return dx >= -5 && dx < 5;
    }

    private static int stormStep(int c, int up) {
        int[][] ramps = {STORM_NAVY, STORM_SEA, STORM_ROCK};
        int[] ups = {up == 2 ? 2 : 1, 1, up == 2 ? 1 : 0};
        for (int r = 0; r < ramps.length; r++) {
            int[] p = ramps[r];
            for (int k = 0; k < p.length; k++) if (p[k] == c) return p[Math.min(p.length - 1, k + ups[r])];
        }
        return c;
    }

    private static void stormPrepare() {
        if (stormFor == cur.base && stormBase != null) return;
        stormB = Math.max(1, cur.fw() / STORM_GW);
        int n = STORM_GW * STORM_GH, b = stormB, fw = cur.fw();
        stormBase = new int[n];
        stormF1 = new int[n];
        stormF2 = new int[n];
        stormSkyL = new boolean[n];
        for (int ly = 0; ly < STORM_GH; ly++) for (int lx = 0; lx < STORM_GW; lx++) {
            int i = ly * STORM_GW + lx;
            int c = cur.base[(cur.s + ly * b) * cur.w + cur.s + lx * b] & 0xFFFFFF;
            stormBase[i] = c;
            stormF1[i] = stormStep(c, 2);
            stormF2[i] = stormStep(c, 1);
            stormSkyL[i] = cur.sky[(ly * b) * fw + lx * b];
        }
        stormFor = cur.base;
    }

    /** A new jagged bolt: from the cloud underside down to the horizon in whole-pixel zigzags, plus a long fork. */
    private static void stormMakeBolt(long cyc) {
        int seed = (int) cyc;
        int x = 8 + stormHash(seed, 1) % 28, y = 35;
        while (y < STORM_HOR && !stormSky(x, y)) y++;
        y--;
        stormBn = 0;
        stormBx[stormBn] = x; stormBy[stormBn++] = y;
        while (y < STORM_HOR && stormBn < STORM_BN) {
            int h = stormHash(seed, 100 + stormBn);
            y = Math.min(STORM_HOR, y + 3 + h % 4);
            int dx = 2 + (h >> 4) % 4;
            x += ((h >> 8) & 1) == 0 ? dx : -dx;
            if (x < 3) x = 3 + dx; if (x > 40) x = 40 - dx;
            stormBx[stormBn] = x; stormBy[stormBn++] = y;
        }
        int k = Math.max(0, Math.min(stormBn - 3, 2 + stormHash(seed, 2) % 2));
        int fx = stormBx[k], fy = stormBy[k], dir = stormBx[k + 1] + stormBx[k + 2] > 2 * fx ? -1 : 1;
        stormFn = 0;
        stormFx[stormFn] = fx; stormFy[stormFn++] = fy;
        for (int j = 0; j < 6 && stormFn < STORM_FN; j++) {
            int h = stormHash(seed, 200 + j);
            fy += 2 + h % 3;
            fx += dir * (j == 3 ? 0 : 1 + (h >> 3) % 3);
            stormFx[stormFn] = fx; stormFy[stormFn++] = fy;
        }
    }

    /** A bolt segment as a staircase: white core, a saturated yellow edge on the right, a dark edge on the left. */
    private static void stormSeg(int x0, int y0, int x1, int y1, boolean edges) {
        int dy = y1 - y0, prev = x0;
        for (int pass = 0; pass < 2; pass++) {
            prev = x0;
            for (int y = y0; y <= y1; y++) {
                int x = dy == 0 ? x1 : x0 + (int) Math.round((x1 - x0) * (y - y0) / (double) dy);
                int a = Math.min(prev, x), z = Math.max(prev, x);
                for (int xx = a; xx <= z; xx++) {
                    if (y >= STORM_HOR) continue;
                    if (pass == 0) {
                        if (!edges) continue;
                        if (stormSky(z + 1, y)) stormPx(z + 1, y, STORM_BOLTE);
                        if (stormSky(a - 1, y)) stormPx(a - 1, y, STORM_BOLTD);
                    } else if (stormSky(xx, y)) stormPx(xx, y, STORM_BOLT);
                }
                prev = x;
            }
        }
    }

    private static void storm(double t) {
        stormPrepare();
        // ---- lightning timing: strike at the start of each period, a double flicker
        long cyc = (long) Math.floor(t / STORM_PERIOD);
        double ph = t - cyc * STORM_PERIOD;
        int flash = 0;          // 0 none, 1 weak, 2 strong
        boolean bolt = false;
        if (ph < .10) { flash = 2; bolt = true; }
        else if (ph < .16) flash = 1;
        else if (ph < .32) { flash = 2; bolt = true; }
        else if (ph < .50) flash = 1;
        if (bolt && cyc != stormCycle) { stormCycle = cyc; stormMakeBolt(cyc); }
        if (flash > 0) {
            int[] f = flash == 2 ? stormF1 : stormF2;
            for (int i = 0, n = STORM_GW * STORM_GH; i < n; i++)
                if (f[i] != stormBase[i]) stormPx(i % STORM_GW, i / STORM_GW, f[i]);
        }

        // ---- lighthouse beam: a crisp stepped wedge of two flat tones, turning once per 5 s
        double a = t * 2 * Math.PI / 5.0;
        double ca = Math.cos(a), sa = Math.sin(a);
        int len = (int) Math.floor(Math.abs(ca) * 60);
        int sgn = ca >= 0 ? 1 : -1;
        boolean front = sa > 0;
        for (int d = 5; d <= len; d++) {
            int lx = STORM_CX + (sgn > 0 ? d - 1 : -d);
            if (lx < 0 || lx >= STORM_GW) break;
            int half = 1 + d / 9;                       // widens in whole-pixel steps
            boolean tip = d > len - 2;                  // 2 px checker fringe at the very tip only
            for (int dy = -half; dy <= half; dy++) {
                int ly = STORM_CY + dy;
                if (stormTower(lx, ly)) continue;
                if (!front && !stormSky(lx, ly)) continue;
                boolean core = Math.abs(dy) < half;
                if (tip) { if (((lx + ly) & 1) == 0) stormPx(lx, ly, STORM_BEAM2); }
                else stormPx(lx, ly, core ? STORM_BEAM : STORM_BEAM2);
            }
        }
        // lamp: solid bright while the light faces us, with a one-pixel hard halo when it points straight out
        boolean facing = front && Math.abs(ca) < .45;
        for (int ly = 48; ly <= 51; ly++) for (int dx = -3; dx <= 2; dx++)
            stormPx(STORM_CX + dx, ly, front || (ly == 49 || ly == 50) ? STORM_LAMP2 : STORM_LAMP);
        if (facing) {
            for (int ly = 46; ly <= 53; ly++) for (int dx = -5; dx <= 4; dx++) {
                int lx = STORM_CX + dx;
                if (stormTower(lx, ly) || !stormSky(lx, ly)) continue;
                if (stormTower(lx - 1, ly) || stormTower(lx + 1, ly)) stormPx(lx, ly, STORM_BEAM2);
            }
        }

        // ---- bolt
        if (bolt) {
            for (int k = 1; k < stormFn; k++) stormSeg(stormFx[k - 1], stormFy[k - 1], stormFx[k], stormFy[k], true);
            for (int k = 1; k < stormBn; k++) stormSeg(stormBx[k - 1], stormBy[k - 1], stormBx[k], stormBy[k], true);
            int ex = stormBx[stormBn - 1];   // its broken reflection on the sea
            for (int ly = STORM_HOR; ly < STORM_HOR + 10; ly += 2) {
                int c = ly < STORM_HOR + 5 ? STORM_BOLT : STORM_BOLTE;
                stormPx(ex + ((ly >> 1) & 1) - 1, ly, c);
                stormPx(ex + ((ly >> 1) & 1), ly, c);
            }
        }

        // ---- rain: streaks slanting with the wind (1 px left per 3 rows), a splash where each lands
        for (int i = 0; i < STORM_DROPS; i++) {
            int end = stormRend[i], ln = stormRlen[i];
            double span = end + 8 + 6;
            double pos = (stormRph[i] * span + t * stormRsp[i]) % span;
            int y = (int) Math.floor(pos) - 8;
            int col = flash == 2 ? STORM_RAINF : (ln == 5 ? STORM_RAIN2 : STORM_RAIN);   // dark streaks against the flash
            if (y <= end) {
                for (int k = 0; k < ln; k++) {
                    int yy = y - k;
                    if (yy < 0 || yy > end) continue;
                    int xx = Math.floorMod(stormRx[i] - yy / 3, STORM_GW);
                    if (stormTower(xx, yy) || (yy < STORM_HOR && !stormSky(xx, yy))) continue;
                    stormPx(xx, yy, col);
                }
            } else if (y <= end + 3) {
                int xx = Math.floorMod(stormRx[i] - end / 3, STORM_GW);
                if (!stormTower(xx, end)) {
                    stormPx(xx - 1, end - 1, STORM_SPLASH);
                    stormPx(xx + 1, end - 1, STORM_SPLASH);
                }
            }
        }
    }

    // ------------------------------------------------------------------ koi pond (pixel art)

    // Everything here is drawn on the picture's logical grid: 80 x 128 cells over the outside face, each cell one
    // flat palette colour (koiPx fills the whole block of texture pixels).
    private static final int KOI_W0 = 0x0d2b36, KOI_W1 = 0x143f47, KOI_W2 = 0x1d5752, KOI_SH = 0x071a22, KOI_RL = 0x5d9c8a;
    private static final int KOI_GL = 0xd8f0e0;                              // glint
    private static final int KOI_WH = 0xf4efe2, KOI_WS = 0xc2baa6;           // white, its shade
    private static final int KOI_RD = 0xdc461e, KOI_RS = 0x962c16;           // hi red, its shade
    private static final int KOI_GO = 0xf2a634, KOI_GS = 0xb46a1c, KOI_GH = 0xffdc7c;   // ogon gold, shade, sheen
    private static final int KOI_SU = 0x1c1c24;                              // sumi (black)
    private static final int KOI_FN = 0x6e9f92;                              // fins (pale, watery)

    /** Koi: loop centre x, y, radii x, y, wobble x, y, speed (rad/s, sign = direction), phase, length, half width (cells), kind. */
    private static final double[][] KOI_FISH = {
            {38, 62, 15, 20, 1.4, 1.4, .15, 0, 19, 3.0, 0},
            {38, 62, 14, 19, 1.2, 1.6, .15, 2.1, 18, 2.9, 1},
            {38, 62, 16, 21, 1.4, 1.2, .15, 4.2, 18, 2.9, 2},
            {56, 104, 10, 8, .6, .6, -.26, 1, 12, 2.0, 0},
    };
    /** Body markings per kind: three lengthwise bands (left, middle, right), head first. W white, R red, G gold, H sheen, K sumi. */
    private static final String[][] KOI_PAT = {
            {"WRRRWWRRW", "WRRRRWRRW", "WRRWWRRRW"},   // kohaku
            {"GGGGGGGGG", "GHHGHHGGG", "GGGGGGGGG"},   // ogon
            {"WKRRWKKRW", "WKRRKKRRW", "WRRWWRKKW"},   // sanke
            {"WWRRWWRRW", "WRRRWRRRW", "WRRWWWRWW"},   // little kohaku
    };
    private static final int KOI_B = 48;   // the local box a koi is laid out in, cells
    private static final int[][] koiCol = new int[KOI_FISH.length][KOI_B * KOI_B];   // 0 = nothing, else colour
    private static final boolean[][] koiShd = new boolean[KOI_FISH.length][KOI_B * KOI_B];
    private static final int[] koiOX = new int[KOI_FISH.length], koiOY = new int[KOI_FISH.length];
    private static final double[] koiSX = new double[13], koiSY = new double[13];
    private static double koiHX, koiHY;
    private static int koiK;

    /** Fills one cell with a palette colour, only over the water (behind the pads, the lotus and the rocks). */
    private static void koiPx(int lx, int ly, int rgb) {
        int k = koiK;
        if (lx < 0 || ly < 0 || lx >= 80 || ly >= 128) return;
        int fx = lx * k, fy = ly * k;
        if (!cur.sky[fy * cur.fw() + fx]) return;
        int c = 0xFF000000 | rgb;
        for (int j = 0; j < k; j++) {
            int row = (cur.s + fy + j) * cur.w + cur.s + fx;
            for (int i = 0; i < k; i++) px[row + i] = c;
        }
    }

    /** The picture's colour of a cell (rgb). */
    private static int koiBase(int lx, int ly) {
        if (lx < 0 || ly < 0 || lx >= 80 || ly >= 128) return 0;
        return cur.base[(cur.s + ly * koiK) * cur.w + cur.s + lx * koiK] & 0xFFFFFF;
    }

    /** One palette step lighter water. */
    private static int koiLighter(int c) {
        return c == KOI_W0 ? KOI_W1 : c == KOI_W1 ? KOI_W2 : c == KOI_SH ? KOI_W0 : KOI_RL;
    }

    private static void koiPos(double[] f, double th) {
        koiHX = f[0] + f[2] * Math.cos(th) + f[4] * Math.sin(2 * th + f[7]);
        koiHY = f[1] + f[3] * Math.sin(th) + f[5] * Math.sin(3 * th + f[7] * .7);
    }

    private static int koiShade(int c) {
        return c == KOI_WH ? KOI_WS : c == KOI_RD ? KOI_RS : c == KOI_GO || c == KOI_GH ? KOI_GS : c == KOI_FN ? KOI_RL : c;
    }

    /** Lays koi i out in its box: whole-cell head position, one of 24 headings, one of 4 tail frames. */
    private static void koiLayout(int i, double t) {
        double[] f = KOI_FISH[i];
        double th = f[6] * t + f[7];
        koiPos(f, th - Math.signum(f[6]) * .08);
        double bx = koiHX, by = koiHY;
        koiPos(f, th);
        double step = Math.PI * 2 / 24;
        double ang = Math.round(Math.atan2(koiHY - by, koiHX - bx) / step) * step;
        int hx = (int) Math.floor(koiHX), hy = (int) Math.floor(koiHY);
        int frame = (int) Math.floor(t * 6 + i * 1.7) & 3;
        double dx = Math.cos(ang), dy = Math.sin(ang), L = f[8], hw = f[9];
        for (int j = 0; j <= 12; j++) {
            double s = j / 12.0, off = 1.7 * s * s * Math.sin(frame * Math.PI / 2 - s * 3.2);
            koiSX[j] = hx + .5 - dx * s * L - dy * off;
            koiSY[j] = hy + .5 - dy * s * L + dx * off;
        }
        int ox = hx - KOI_B / 2, oy = hy - KOI_B / 2;
        koiOX[i] = ox;
        koiOY[i] = oy;
        int[] col = koiCol[i];
        boolean[] shd = koiShd[i];
        java.util.Arrays.fill(col, 0);
        String[] pat = KOI_PAT[(int) f[10]];
        double fl = (frame & 1) == 0 ? 1.4 : 2.2;   // pectoral fins: out, in
        int x0 = KOI_B / 2 - (int) L - 4, x1 = KOI_B / 2 + (int) L + 4;
        for (int y = x0; y <= x1; y++) {
            for (int x = x0; x <= x1; x++) {
                double cx = ox + x + .5, cy = oy + y + .5;
                double best = 1e9, bs = 0, bv = 0;
                for (int j = 0; j < 12; j++) {
                    double ax = koiSX[j], ay = koiSY[j], ex = koiSX[j + 1] - ax, ey = koiSY[j + 1] - ay;
                    double ll = ex * ex + ey * ey, u = ((cx - ax) * ex + (cy - ay) * ey) / ll;
                    if (u < 0) u = 0;
                    if (u > 1) { if (j == 11) continue; u = 1; }
                    double qx = cx - ax - ex * u, qy = cy - ay - ey * u, d2 = qx * qx + qy * qy;
                    if (d2 < best) { best = d2; bs = (j + u) / 12; bv = (ex * qy - ey * qx) / Math.sqrt(ll); }
                }
                double d = Math.sqrt(best);
                double w = bs < .12 ? hw * (.62 + .38 * bs / .12) : bs < .42 ? hw : hw * (1 - (bs - .42) / .43 * .74);
                int c = 0;
                if (bs <= .85 && d <= w) {
                    int band = bv < -w / 3 ? 0 : bv > w / 3 ? 2 : 1;
                    int idx = Math.min(8, (int) (bs / .85 * 9));
                    char m = pat[band].charAt(idx);
                    c = m == 'W' ? KOI_WH : m == 'R' ? KOI_RD : m == 'G' ? KOI_GO : m == 'H' ? KOI_GH : KOI_SU;
                } else if (bs > .8 && bs < .999) {
                    double wf = .5 + (bs - .8) / .2 * 2.5;
                    if (d <= wf && !(bs > .94 && d < (bs - .94) * 22)) c = KOI_FN;   // tail fin, forked
                } else if (bs > .18 && bs < .36 && d > w && d - w <= fl * Math.sin(Math.PI * (bs - .18) / .18)) {
                    c = KOI_FN;   // pectoral fins
                }
                col[y * KOI_B + x] = c;
            }
        }
        // shading: the lower right edge of the body goes one tone darker
        for (int y = 1; y < KOI_B - 1; y++) for (int x = 1; x < KOI_B - 1; x++) {
            int c = col[y * KOI_B + x];
            shd[y * KOI_B + x] = c != 0 && c != KOI_FN && (col[y * KOI_B + x + 1] == 0 || col[(y + 1) * KOI_B + x] == 0
                    || col[(y + 1) * KOI_B + x] == KOI_FN || col[y * KOI_B + x + 1] == KOI_FN);
        }
        // eyes
        double ex = hx + .5 - dx * L * .08, ey = hy + .5 - dy * L * .08, r = hw * .62;
        int e1x = (int) Math.floor(ex - dy * r) - ox, e1y = (int) Math.floor(ey + dx * r) - oy;
        int e2x = (int) Math.floor(ex + dy * r) - ox, e2y = (int) Math.floor(ey - dx * r) - oy;
        if (e1x >= 0 && e1y >= 0 && e1x < KOI_B && e1y < KOI_B && col[e1y * KOI_B + e1x] != 0) col[e1y * KOI_B + e1x] = KOI_SU;
        if (e2x >= 0 && e2y >= 0 && e2x < KOI_B && e2y < KOI_B && col[e2y * KOI_B + e2x] != 0) col[e2y * KOI_B + e2x] = KOI_SU;
    }

    /** A ring of whole cells, radius r, one palette step lighter than the water (sparse = every other cell). */
    private static void koiRing(int cx, int cy, int r, int rgb, boolean sparse) {
        for (int y = -r - 1; y <= r + 1; y++) {
            for (int x = -r - 1; x <= r + 1; x++) {
                if ((int) Math.round(Math.sqrt(x * x + y * y)) != r) continue;
                if (sparse && ((x + y) & 1) != 0) continue;
                int lx = cx + x, ly = cy + y;
                if (koiOcc(lx, ly)) continue;   // the ring runs under the fish, not over it
                koiPx(lx, ly, rgb != 0 ? rgb : koiLighter(koiBase(lx, ly)));
            }
        }
    }

    /** True when a koi (as laid out this frame) covers the cell. */
    private static boolean koiOcc(int lx, int ly) {
        for (int i = 0; i < KOI_FISH.length; i++) {
            int x = lx - koiOX[i], y = ly - koiOY[i];
            if (x >= 0 && y >= 0 && x < KOI_B && y < KOI_B && koiCol[i][y * KOI_B + x] != 0) return true;
        }
        return false;
    }

    private static final int[][] KOI_GLINTS = {{31, 50}, {44, 76}, {13, 64}, {37, 98}, {41, 30}, {59, 92}, {25, 80}};

    private static void koi(double t) {
        koiK = cur.fw() / 80;
        if (koiK < 1) return;
        int n = KOI_FISH.length;
        for (int i = 0; i < n; i++) koiLayout(i, t);
        // shadows on the bottom, all first, so no shadow lies on a fish
        for (int i = 0; i < n; i++) {
            int[] col = koiCol[i];
            for (int y = 0; y < KOI_B - 2; y++) for (int x = 0; x < KOI_B - 1; x++) {
                if (col[y * KOI_B + x] != 0 && col[(y + 2) * KOI_B + x + 1] == 0) koiPx(koiOX[i] + x + 1, koiOY[i] + y + 2, KOI_SH);
            }
        }
        // the fish, the little one first (it is deeper)
        for (int ii = n - 1; ii >= 0; ii--) {
            int[] col = koiCol[ii];
            boolean[] shd = koiShd[ii];
            for (int y = 0; y < KOI_B; y++) for (int x = 0; x < KOI_B; x++) {
                int c = col[y * KOI_B + x];
                if (c == 0) continue;
                int lx = koiOX[ii] + x, ly = koiOY[ii] + y;
                if (c == KOI_FN) { koiPx(lx, ly, koiBase(lx, ly) == KOI_SH ? KOI_RL : KOI_FN); continue; }
                if (shd[y * KOI_B + x] || koiBase(lx, ly) == KOI_SH) c = koiShade(c);
                koiPx(lx, ly, c);
            }
        }
        // rings: one where a koi noses the surface now and then, and a few from nowhere
        for (int i = 0; i < n; i++) {
            double per = 8 + i * 1.3, t0 = Math.floor((t + i * 2.9) / per) * per - i * 2.9, age = t - t0;
            int r = (int) (age * 2.4) + 1;
            if (r > 6) continue;
            double[] f = KOI_FISH[i];
            // centred just ahead of the nose at the moment it broke the surface
            koiPos(f, f[6] * t0 + f[7] - Math.signum(f[6]) * .08);
            double bx = koiHX, by = koiHY;
            koiPos(f, f[6] * t0 + f[7]);
            double ddx = koiHX - bx, ddy = koiHY - by, dl = Math.sqrt(ddx * ddx + ddy * ddy) + 1e-9;
            koiRing((int) Math.floor(koiHX + ddx / dl * 2.5), (int) Math.floor(koiHY + ddy / dl * 2.5), r,
                    r <= 2 ? KOI_GL : r <= 4 ? KOI_RL : 0, r >= 5);
        }
        for (int j = 0; j < 2; j++) {
            double per = 3.4 + j * 1.1, cyc = Math.floor((t + j * 1.7) / per), age = t + j * 1.7 - cyc * per;
            int r = (int) (age * 2.2);
            if (r < 1 || r > 5) continue;
            double h1 = Math.sin(cyc * 12.9898 + j * 78.233) * 43758.5453, h2 = Math.sin(cyc * 39.346 + j * 11.135) * 24634.6345;
            h1 -= Math.floor(h1);
            h2 -= Math.floor(h2);
            int cx = 10 + (int) (h1 * 60), cy = 12 + (int) (h2 * 104);
            if (!cur.sky[cy * koiK * cur.fw() + cx * koiK]) continue;
            koiRing(cx, cy, r, r <= 2 ? KOI_RL : 0, r >= 4);
        }
        // glints: a cell, then a little cross, then a cell again
        for (int g = 0; g < KOI_GLINTS.length; g++) {
            double per = 2.6 + g * .37;
            int st = (int) Math.floor(((t + g * 1.13) % per) * 6);
            int gx = KOI_GLINTS[g][0], gy = KOI_GLINTS[g][1];
            if (st == 0 || st == 3) koiPx(gx, gy, KOI_RL);
            else if (st == 1 || st == 2) {
                koiPx(gx, gy, KOI_GL);
                koiPx(gx - 1, gy, KOI_RL);
                koiPx(gx + 1, gy, KOI_RL);
                koiPx(gx, gy - 1, KOI_RL);
                koiPx(gx, gy + 1, KOI_RL);
            }
        }
    }
    // ------------------------------------------------------------------ ghost (drawn by a user)

    /** The ghost cape's background without the ghost, and which face pixels are the ghost (read once). */
    private static int[] ghostBg;
    private static boolean[] ghostIn;
    /** The falling leaves' colours (from the drawing). */
    private static final int[] GHOST_LEAF = {0xd38e15, 0xffa90d, 0xcc7d2b, 0xc3851a};

    /**
     * Ghost (drawn by a user, 40 x 64 art pixels): the ghost floats up and down by a couple of art pixels, and autumn
     * leaves drift down behind it. Everything moves in whole art pixels, so the drawing stays sharp.
     */
    private static void ghost(double t) {
        Cape c = cur;
        int fw = c.fw(), fh = c.fh(), s = c.s, w = c.w, a = fw / 40;
        if (ghostBg == null || ghostBg.length != fw * fh) {
            ghostBg = new int[fw * fh];
            ghostIn = new boolean[fw * fh];
            for (int y = 0; y < fh; y++) {
                for (int x = 0; x < fw; x++) {
                    ghostBg[y * fw + x] = c.base[(s + y) * w + 36 * s + x];
                    ghostIn[y * fw + x] = !c.sky[y * fw + x];
                }
            }
        }
        // the background alone
        for (int y = 0; y < fh; y++) System.arraycopy(ghostBg, y * fw, px, (s + y) * w + s, fw);
        // leaves drifting down, swaying a little (art pixels)
        for (int i = 0; i < 4; i++) {
            double period = 7 + rnd(i, 21) * 4, k = (t / period + rnd(i, 22)) % 1.0;
            int ly = (int) Math.floor(k * 72) - 4;
            int lx = (int) Math.round(2 + rnd(i, 23) * 34 + Math.sin(t * (0.9 + rnd(i, 24) * 0.6) + i * 2) * 2.5);
            int col = GHOST_LEAF[i % GHOST_LEAF.length];
            // a small leaf (like the ones in the drawing) that turns over as it falls
            int d = Math.sin(t * 2.2 + i) > 0 ? 1 : -1;
            ghostCell(lx, ly, col);
            ghostCell(lx + d, ly, col);
            ghostCell(lx + 2 * d, ly + 1, col);
            ghostCell(lx, ly + 1, col);
            ghostCell(lx + d, ly + 1, col);
            ghostCell(lx - d, ly - 1, col);
        }
        // the ghost on top, up one art pixel for part of each slow float
        double f = Math.sin(t * Math.PI * 2 / 3.2);
        int dy = f > 0.55 ? -2 * a : f > -0.25 ? -a : 0;
        for (int y = 0; y < fh; y++) {
            int ty = y + dy;
            if (ty < 0 || ty >= fh) continue;
            for (int x = 0; x < fw; x++) {
                if (ghostIn[y * fw + x]) px[(s + ty) * w + s + x] = c.base[(s + y) * w + s + x];
            }
        }
    }

    /** One art pixel of the ghost cape (a 4 x 4 block at 1024x512), cut at the face's edges. */
    private static void ghostCell(int ax, int ay, int rgb) {
        Cape c = cur;
        int a = c.fw() / 40;
        if (ax < 0 || ay < 0 || ax >= 40 || ay >= 64) return;
        for (int y = ay * a; y < ay * a + a; y++) {
            int row = (c.s + y) * c.w + c.s;
            for (int x = ax * a; x < ax * a + a; x++) px[row + x] = 0xFF000000 | rgb;
        }
    }

    // ------------------------------------------------------------------ royal (pixel art, 80 x 128 grid)
    // Wine velvet, a gold frame, a gold lattice and a crowned shield are in the picture. Drawn here on its 80 x 128
    // grid of flat logical pixels with the picture's palette only: a glint runs round the frame, a light sweeps over
    // the crest now and then, the gems and pearls twinkle in turn and a lattice stud winks here and there.

    /** The picture's gold ramp, dark to light (a glint lifts gold a step or two up it). */
    private static final int[] royalG = {0x3a1f08, 0x6e4212, 0xa8701e, 0xd8a436, 0xf4d470, 0xfff6c8};
    private static final int royalWhite = 0xffffff;
    /** The frame's bottom row (the fringe hangs below it) and the length of the path round the frame. */
    private static final int royalFB = 119, royalL = 400;
    /** Highlights of the gems and pearls, in the order they twinkle: x, y (logical). */
    private static final int[][] royalGems = {{39, 27}, {5, 5}, {39, 14}, {77, 58}, {72, 112}, {33, 27}, {39, 116},
            {30, 18}, {5, 112}, {45, 27}, {2, 58}, {48, 18}, {72, 5}, {39, 1}};
    /** Packed logical pixels (x | y << 8 | gold level << 16) of the frame and the crest, and the lattice studs. */
    private static int[] royalTrim, royalTrimP, royalCrest, royalCrestKey, royalStuds;
    private static int royalCrestMin, royalCrestMax;
    private static int[] royalBaseOf;

    /** Gold level 0..5 of a picture colour, -1 if it is not gold. */
    private static int royalLevel(int rgb) {
        rgb &= 0xFFFFFF;
        for (int i = 0; i < royalG.length; i++) if (royalG[i] == rgb) return i;
        return -1;
    }

    /** Reads the picture once: which logical pixels are the frame's and the crest's gold, and where the studs are. */
    private static void royalInit() {
        Cape c = cur;
        int k = c.fw() / 80, fw = c.fw();
        int[] trim = new int[80 * 128], trimP = new int[80 * 128], crest = new int[80 * 128], key = new int[80 * 128],
                studs = new int[256];
        int nt = 0, nc = 0, ns = 0, kmin = 9999, kmax = -9999;
        for (int y = 0; y < 128; y++) {
            for (int x = 0; x < 80; x++) {
                int lv = royalLevel(c.base[(c.s + y * k) * c.w + c.s + x * k]);
                if (lv < 1) continue;
                boolean front = !c.sky[y * k * fw + x * k];
                int p = x | y << 8 | lv << 16;
                if (front) {
                    crest[nc] = p;
                    key[nc] = x + y;
                    kmin = Math.min(kmin, x + y);
                    kmax = Math.max(kmax, x + y);
                    nc++;
                    continue;
                }
                if (y > royalFB) continue;
                int dt = y, db = royalFB - y, dl = x, dr = 79 - x;
                int d = Math.min(Math.min(dt, db), Math.min(dl, dr));
                int cx = x < 40 ? 6 : 73, cy = y < 60 ? 6 : royalFB - 6;
                if (d <= 8 || Math.abs(x - cx) + Math.abs(y - cy) <= 8) {
                    int pos = (d == dt ? x : d == dr ? 80 + y : d == db ? 200 + (79 - x) : 280 + (royalFB - y)) + Math.min(d, 9);
                    trim[nt] = p;
                    trimP[nt] = pos;
                    nt++;
                } else if (lv == 4 && ns < studs.length) {
                    // a lattice stud: its crossing lies on both diagonals of the lattice (see the picture's Scene)
                    int a = x - 39;
                    if (Math.floorMod(a + y, 16) == 8 && Math.floorMod(a - y, 16) == 8) studs[ns++] = x | y << 8;
                }
            }
        }
        royalTrim = java.util.Arrays.copyOf(trim, nt);
        royalTrimP = java.util.Arrays.copyOf(trimP, nt);
        royalCrest = java.util.Arrays.copyOf(crest, nc);
        royalCrestKey = java.util.Arrays.copyOf(key, nc);
        royalStuds = java.util.Arrays.copyOf(studs, ns);
        royalCrestMin = kmin;
        royalCrestMax = kmax;
        royalBaseOf = c.base;
    }

    private static void royal(double t) {
        if (royalBaseOf != cur.base || cur.fw() / 80 < 1) royalInit();
        // ---- two glints running round the frame, opposite each other: gold lifted one step, the head two
        double head = (t / 16.0 % 1.0) * royalL;
        for (int h = 0; h < 2; h++) {
            int hd = (int) Math.floor(head + h * royalL / 2);
            for (int i = 0; i < royalTrim.length; i++) {
                int d = Math.floorMod(hd - royalTrimP[i], royalL);
                if (d >= 6) continue;
                int p = royalTrim[i], lv0 = p >> 16;
                if (d >= 2 && lv0 < 3) continue;   // the tail lifts only the raised rope, the notches stay dark
                int lv = lv0 + (d < 2 ? 2 : 1);
                royalPx(p & 255, (p >> 8) & 255, royalG[Math.min(5, lv)]);
            }
        }
        // ---- a slow light sweeping diagonally over the crest every 8 seconds
        double ct = t % 8.0;
        if (ct < 2.4 && royalCrest.length > 0) {
            int span = royalCrestMax - royalCrestMin + 10;
            int hk = royalCrestMin - 5 + (int) Math.floor(ct / 2.4 * span);
            for (int i = 0; i < royalCrest.length; i++) {
                int d = hk - royalCrestKey[i];
                if (d < 0 || d > 7) continue;
                int p = royalCrest[i], lv = (p >> 16) + (d < 2 ? 2 : 1);
                royalPx(p & 255, (p >> 8) & 255, royalG[Math.min(5, lv)]);
            }
        }
        // ---- the gems and pearls twinkle in turn: white glint, then a small cross that opens and closes
        double gt = t % (royalGems.length * 0.75);
        int gi = (int) Math.floor(gt / 0.75);
        int f = (int) Math.floor((gt - gi * 0.75) * 20);
        if (f < 10) {
            int x = royalGems[gi][0], y = royalGems[gi][1];
            int stage = f < 2 || f > 7 ? 0 : f < 4 || f > 5 ? 1 : 2;
            royalTwinkle(x, y, stage, royalWhite, royalG[5], royalG[4]);
        }
        // ---- now and then a stud of the lattice winks
        for (int j = 0; j < 2 && royalStuds.length > 0; j++) {
            double u = t / 1.7 + j * 0.5;
            int slot = (int) Math.floor(u);
            int sf = (int) Math.floor((u - slot) * 34);
            if (sf >= 8) continue;
            int q = royalStuds[royalHash(slot, j * 7 + 3) % royalStuds.length];
            royalTwinkle(q & 255, q >> 8, sf < 2 || sf > 5 ? 0 : 1, royalG[5], royalG[4], royalG[4]);
        }
    }

    /** A twinkle at (x, y): stage 0 the centre only, 1 with short arms, 2 with longer arms. */
    private static void royalTwinkle(int x, int y, int stage, int centre, int arm, int tip) {
        royalPx(x, y, centre);
        if (stage < 1) return;
        royalPx(x - 1, y, arm);
        royalPx(x + 1, y, arm);
        royalPx(x, y - 1, arm);
        royalPx(x, y + 1, arm);
        if (stage < 2) return;
        royalPx(x - 2, y, tip);
        royalPx(x + 2, y, tip);
        royalPx(x, y - 2, tip);
        royalPx(x, y + 2, tip);
    }

    private static int royalHash(int a, int b) {
        int h = a * 374761393 + b * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (h ^ (h >>> 16)) & 0x7fffffff;
    }

    /** Fills logical pixel (lx, ly) of the outside face (80 x 128) with rgb. */
    private static void royalPx(int lx, int ly, int rgb) {
        int k = cur.fw() / 80;
        if (lx < 0 || ly < 0 || lx >= 80 || ly >= 128 || k < 1) return;
        int x0 = lx * k, y0 = ly * k;
        for (int y = y0; y < y0 + k; y++) {
            int i = (cur.s + y) * cur.w + cur.s + x0;
            for (int x = 0; x < k; x++) px[i + x] = 0xFF000000 | rgb;
        }
    }
}
