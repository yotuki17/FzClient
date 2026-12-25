package dev.fzkc.fzhud.render;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import org.apache.logging.log4j.LogManager;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * The drawings of the "夜桜" menu style (moon, branches, blossoms ...): one sheet with many pieces. A piece is only a mask
 * that says how solid each point is; its colour comes from the menu colours when it is drawn, so the same sheet fits
 * every accent colour. A drawing with several colours is three pieces of the same size on top of each other
 * (name_shade = the dark ground, name_bloom = the light parts, name_heart = the second colour), see {@link Art}.
 * <p>
 * Reading the sheet and making its smaller sizes happens on a thread of its own, so opening a menu never waits for it;
 * until it is there the menus have no ornaments, then they fade in ({@link #fade}).
 */
public final class Ornaments {
    private Ornaments() {}

    /** One piece of the sheet: its place there (0..1), its natural size and the point it is held by, in the menus' virtual pixels. */
    public static final class Piece {
        final float u0, v0, u1, v1;
        public final float w, h, ox, oy;

        Piece(float u0, float v0, float u1, float v1, float w, float h, float ox, float oy) {
            this.u0 = u0;
            this.v0 = v0;
            this.u1 = u1;
            this.v1 = v1;
            this.w = w;
            this.h = h;
            this.ox = ox;
            this.oy = oy;
        }
    }

    /** The colours of the layers (ARGB, their alpha is ignored); set by the menu style once per frame. */
    public static int shade = 0xFF17262C, bloom = 0xFFD5F7F9, heart = 0xFFF8A6D5;

    /** A drawing in up to three layers. */
    public static final class Art {
        private final Piece dark, light, second;

        Art(Piece dark, Piece light, Piece second) {
            this.dark = dark;
            this.light = light;
            this.second = second;
        }

        /** Held at (x, y); see {@link Ornaments#draw(Piece, float, float, float, float, boolean, boolean, int)}. */
        public void draw(float x, float y, float scale, float turn, boolean flipX, boolean flipY, float alpha) {
            Ornaments.draw(dark, x, y, scale, turn, flipX, flipY, R.alpha(shade, alpha));
            Ornaments.draw(light, x, y, scale, turn, flipX, flipY, R.alpha(bloom, alpha));
            Ornaments.draw(second, x, y, scale, turn, flipX, flipY, R.alpha(heart, alpha));
        }

        public void draw(float x, float y, float scale, float alpha) {
            draw(x, y, scale, 0f, false, false, alpha);
        }
    }

    private static final String SHEET = "/assets/fzclient/textures/gui/yozakura.png", LIST = "/assets/fzclient/textures/gui/yozakura.txt";
    /** The pieces keep 8 free pixels around them, so three smaller sizes are safe from bleeding into each other. */
    private static final int LEVELS = 4;

    private static final int NEW = 0, READING = 1, READ = 2, READY = 3, FAILED = 4;
    private static volatile int state = NEW;
    private static volatile byte[][] levels;
    private static int width, height, texture;
    private static final Map<String, Piece> pieces = new HashMap<String, Piece>();
    private static final Map<String, Art> arts = new HashMap<String, Art>();
    private static long since;

    /** True when pieces can be drawn. The first call starts reading the sheet. Client thread only. */
    public static boolean ready() {
        int s = state;
        if (s == READY) return true;
        if (s == NEW) {
            state = READING;
            Thread t = new Thread("FzClient-Ornaments") {
                @Override public void run() { read(); }
            };
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY + 1);
            t.start();
        } else if (s == READ) {
            upload();
        }
        return state == READY;
    }

    /** 0..1, rising for a moment after the sheet has arrived (0 = nothing to draw yet). */
    public static float fade() {
        return ready() ? Math.min(1f, (System.currentTimeMillis() - since) / 250f) : 0f;
    }

    /** A piece by its name in the list, or null. */
    public static Piece get(String name) {
        return pieces.get(name);
    }

    /** A drawing by its name; layers that the sheet does not have are left out. Only once {@link #ready} says so. */
    public static Art art(String name) {
        Art a = arts.get(name);
        if (a == null) arts.put(name, a = new Art(pieces.get(name + "_shade"), pieces.get(name + "_bloom"), pieces.get(name + "_heart")));
        return a;
    }

    private static void read() {
        try {
            BufferedImage img;
            try (InputStream in = Ornaments.class.getResourceAsStream(SHEET)) { img = ImageIO.read(in); }
            int w = img.getWidth(), h = img.getHeight();
            if (Integer.bitCount(w) != 1 || Integer.bitCount(h) != 1) throw new IllegalStateException("sheet size " + w + "x" + h);
            // the raw grey values (getRGB would bend them through a colour profile)
            Raster raster = img.getRaster();
            byte[] px = new byte[w * h];
            int[] row = new int[w];
            for (int y = 0; y < h; y++) {
                raster.getSamples(0, y, w, 1, 0, row);
                for (int x = 0; x < w; x++) px[y * w + x] = (byte) row[x];
            }
            Map<String, Piece> found = new HashMap<String, Piece>();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(Ornaments.class.getResourceAsStream(LIST), "UTF-8"))) {
                // name x y w h (sheet pixels) scale (sheet pixels per virtual pixel) ox oy (the holding point, virtual pixels)
                for (String line; (line = r.readLine()) != null; ) {
                    String[] p = line.trim().split("\\s+");
                    if (p.length < 8 || p[0].startsWith("#")) continue;
                    float x = Float.parseFloat(p[1]), y = Float.parseFloat(p[2]), pw = Float.parseFloat(p[3]), ph = Float.parseFloat(p[4]);
                    float s = Float.parseFloat(p[5]);
                    found.put(p[0], new Piece(x / w, y / h, (x + pw) / w, (y + ph) / h, pw / s, ph / s,
                            Float.parseFloat(p[6]), Float.parseFloat(p[7])));
                }
            }
            byte[][] all = new byte[LEVELS][];
            all[0] = px;
            for (int l = 1; l < LEVELS; l++) all[l] = half(all[l - 1], w >> l - 1, h >> l - 1);
            pieces.putAll(found);
            width = w;
            height = h;
            levels = all;
            state = READ;
        } catch (Throwable t) {
            state = FAILED;
            LogManager.getLogger("FzClient").warn("Menu ornaments: " + t);
        }
    }

    private static byte[] half(byte[] src, int w, int h) {
        int nw = w / 2, nh = h / 2;
        byte[] out = new byte[nw * nh];
        for (int y = 0; y < nh; y++) {
            int a = y * 2 * w, b = a + w;
            for (int x = 0; x < nw; x++) {
                int k = x * 2;
                out[y * nw + x] = (byte) ((src[a + k] & 255) + (src[a + k + 1] & 255) + (src[b + k] & 255) + (src[b + k + 1] & 255) + 2 >> 2);
            }
        }
        return out;
    }

    private static void upload() {
        try {
            byte[][] all = levels;
            levels = null;
            int id = TextureUtil.glGenTextures();
            GlStateManager.bindTexture(id);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            ByteBuffer buf = BufferUtils.createByteBuffer(all[0].length);
            for (int l = 0; l < LEVELS; l++) {
                buf.clear();
                buf.put(all[l]).flip();
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, l, GL11.GL_ALPHA8, width >> l, height >> l, 0, GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE, buf);
            }
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, LEVELS - 1);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            texture = id;
            since = System.currentTimeMillis();
            state = READY;
        } catch (Throwable t) {
            state = FAILED;
            LogManager.getLogger("FzClient").warn("Menu ornaments: " + t);
        }
    }

    // ------------------------------------------------------------------ drawing: begin(), any number of draw(...), end()

    public static void begin() {
        GlStateManager.enableBlend();
        GlStateManager.enableTexture2D();
        GlStateManager.disableAlpha();
        GlStateManager.disableCull();   // mirrored pieces go round the other way
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.bindTexture(texture);
        // the red flash of a hurt player or mob leaves GL_COMBINE behind: a sheet that is only alpha would be black with it
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        GL11.glBegin(GL11.GL_QUADS);
    }

    public static void end() {
        GL11.glEnd();
        GlStateManager.enableCull();
        GlStateManager.enableAlpha();
        GlStateManager.resetColor();
        GlStateManager.color(1f, 1f, 1f, 1f);
    }

    /**
     * A piece in its natural size times {@code scale}, its holding point on (x, y): first mirrored there (left and right
     * with {@code flipX}, top and bottom with {@code flipY}), then turned by {@code turn} (radians, clockwise). Its colour's alpha is the strength.
     */
    public static void draw(Piece p, float x, float y, float scale, float turn, boolean flipX, boolean flipY, int argb) {
        if (p == null || argb >>> 24 == 0) return;
        color(argb);
        float l = -p.ox * scale, t = -p.oy * scale, r = l + p.w * scale, b = t + p.h * scale;
        if (flipX) {
            l = -l;
            r = -r;
        }
        if (flipY) {
            t = -t;
            b = -b;
        }
        float c = turn == 0f ? 1f : (float) Math.cos(turn), s = turn == 0f ? 0f : (float) Math.sin(turn);
        GL11.glTexCoord2f(p.u0, p.v0);
        GL11.glVertex2f(x + l * c - t * s, y + l * s + t * c);
        GL11.glTexCoord2f(p.u0, p.v1);
        GL11.glVertex2f(x + l * c - b * s, y + l * s + b * c);
        GL11.glTexCoord2f(p.u1, p.v1);
        GL11.glVertex2f(x + r * c - b * s, y + r * s + b * c);
        GL11.glTexCoord2f(p.u1, p.v0);
        GL11.glVertex2f(x + r * c - t * s, y + r * s + t * c);
    }

    /** Like the one above, upright and only the part of it inside a box (its left, top, right and bottom). */
    public static void slice(Piece p, float x, float y, float scale, float x0, float y0, float x1, float y1, int argb) {
        if (p == null || argb >>> 24 == 0) return;
        float left = x - p.ox * scale, top = y - p.oy * scale, w = p.w * scale, h = p.h * scale;
        float l = Math.max(left, x0), t = Math.max(top, y0), r = Math.min(left + w, x1), b = Math.min(top + h, y1);
        if (r <= l || b <= t) return;
        float u0 = p.u0 + (p.u1 - p.u0) * (l - left) / w, u1 = p.u0 + (p.u1 - p.u0) * (r - left) / w;
        float v0 = p.v0 + (p.v1 - p.v0) * (t - top) / h, v1 = p.v0 + (p.v1 - p.v0) * (b - top) / h;
        color(argb);
        GL11.glTexCoord2f(u0, v0);
        GL11.glVertex2f(l, t);
        GL11.glTexCoord2f(u0, v1);
        GL11.glVertex2f(l, b);
        GL11.glTexCoord2f(u1, v1);
        GL11.glVertex2f(r, b);
        GL11.glTexCoord2f(u1, v0);
        GL11.glVertex2f(r, t);
    }

    private static void color(int argb) {
        GL11.glColor4f((argb >> 16 & 255) / 255f, (argb >> 8 & 255) / 255f, (argb & 255) / 255f, (argb >>> 24) / 255f);
    }
}
