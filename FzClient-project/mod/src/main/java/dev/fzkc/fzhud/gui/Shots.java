package dev.fzkc.fzhud.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The game's screenshots (the screenshots folder) for the Esc menu and the gallery: the list, newest first, and
 * small pictures of them. Pictures are read and shrunk on a background thread; only the upload to the graphics
 * card happens on the render thread. A limited number of pictures is kept (the oldest used ones are freed).
 */
public final class Shots {
    private Shots() {}

    /** One picture size: thumbnails (tiles) and the large view. */
    public static final int THUMB = 320, LARGE = 1600;
    private static final int KEEP = 72;
    /** Large pictures are big (up to 1600 px), so only a few are kept. */
    private static final int KEEP_LARGE = 3;
    private static final String LARGE_SUFFIX = "|" + LARGE;

    public static final class Pic {
        public ResourceLocation rl;
        public int w, h;
        DynamicTexture tex;
    }

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FzClient-Shots");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    /** Read on the background thread, waiting for the render thread to upload. */
    private static final ConcurrentLinkedQueue<Object[]> ready = new ConcurrentLinkedQueue<Object[]>();
    /** key (path|modified|size) -> picture; access order, so the least recently used is first. */
    private static final LinkedHashMap<String, Pic> pics = new LinkedHashMap<String, Pic>(16, .75f, true);
    /** The large pictures (key ends with |LARGE); access order, kept apart so they do not pile up. */
    private static final LinkedHashMap<String, Pic> bigs = new LinkedHashMap<String, Pic>(4, .75f, true);
    private static final Map<String, Boolean> pending = new HashMap<String, Boolean>();

    private static File[] list;
    private static long listedAt;

    public static File dir() {
        return new File(Minecraft.getMinecraft().mcDataDir, "screenshots");
    }

    /** The screenshots, newest first (looked at again at most every 2 s). */
    public static File[] all() {
        long now = System.currentTimeMillis();
        if (list == null || now - listedAt > 2000L) {
            listedAt = now;
            File[] f = dir().listFiles((d, n) -> {
                String l = n.toLowerCase();
                return l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg");
            });
            if (f == null) f = new File[0];
            Arrays.sort(f, Comparator.comparingLong(File::lastModified).reversed());
            list = f;
        }
        return list;
    }

    /** Forget the list (a screenshot was deleted). */
    public static void relist() {
        list = null;
    }

    /** The picture of a screenshot at this size, or null while it is still being read (asks for it). */
    public static Pic get(File f, int size) {
        uploadReady();
        String key = f.getPath() + "|" + f.lastModified() + "|" + size;
        Pic p = mapFor(key).get(key);
        if (p != null) return p;
        if (pending.containsKey(key)) return null;
        pending.put(key, Boolean.TRUE);
        IO.submit(() -> {
            BufferedImage img = null;
            try {
                BufferedImage src = ImageIO.read(f);
                if (src != null) img = shrink(src, size);
            } catch (Throwable ignored) {
                // unreadable: stays empty
            }
            ready.add(new Object[]{key, img});
        });
        return null;
    }

    private static BufferedImage shrink(BufferedImage src, int size) {
        int w = src.getWidth(), h = src.getHeight();
        float s = Math.min(1f, size / (float) Math.max(w, h));
        int tw = Math.max(1, Math.round(w * s)), th = Math.max(1, Math.round(h * s));
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, tw, th, null);
        g.dispose();
        return out;
    }

    /** Uploads what the background thread has read (render thread). */
    private static void uploadReady() {
        Object[] r;
        while ((r = ready.poll()) != null) {
            String key = (String) r[0];
            // a large picture nobody waits for any more (freeLarge ran while it was read): drop it
            if (pending.remove(key) == null && key.endsWith(LARGE_SUFFIX)) continue;
            BufferedImage img = (BufferedImage) r[1];
            Pic p = new Pic();
            if (img != null) {
                p.tex = new DynamicTexture(img);
                p.rl = Minecraft.getMinecraft().getTextureManager().getDynamicTextureLocation("fzclient_shot", p.tex);
                p.w = img.getWidth();
                p.h = img.getHeight();
            }
            mapFor(key).put(key, p);
        }
        // free the least recently used ones
        evict(pics, KEEP);
        evict(bigs, KEEP_LARGE);
    }

    private static LinkedHashMap<String, Pic> mapFor(String key) {
        return key.endsWith(LARGE_SUFFIX) ? bigs : pics;
    }

    private static void evict(LinkedHashMap<String, Pic> m, int keep) {
        while (m.size() > keep) {
            String oldest = m.keySet().iterator().next();
            Pic p = m.remove(oldest);
            if (p != null && p.rl != null) Minecraft.getMinecraft().getTextureManager().deleteTexture(p.rl);
        }
    }

    /** Frees every large picture (the gallery was closed). Ones still being read are dropped when they arrive. */
    public static void freeLarge() {
        for (Pic p : bigs.values()) {
            if (p != null && p.rl != null) Minecraft.getMinecraft().getTextureManager().deleteTexture(p.rl);
        }
        bigs.clear();
        pending.keySet().removeIf(k -> k.endsWith(LARGE_SUFFIX));
    }

    /** The newest n screenshots. */
    public static List<File> newest(int n) {
        File[] f = all();
        List<File> out = new ArrayList<File>();
        for (int i = 0; i < f.length && i < n; i++) out.add(f[i]);
        return out;
    }

    /** Opens a file or folder with what Windows / macOS uses for it. */
    public static void open(File f) {
        try {
            org.lwjgl.Sys.openURL(f.toURI().toString());
        } catch (Throwable t) {
            try { java.awt.Desktop.getDesktop().open(f); } catch (Throwable ignored) { }
        }
    }

    /** Draws a picture into (x, y, w, h), cropped to fill it (centre kept), with rounded look left to the caller. */
    public static void drawCover(Pic p, float x, float y, float w, float h, float alpha) {
        if (p == null || p.rl == null) return;
        float ar = p.w / (float) p.h, br = w / h;
        float u0 = 0, v0 = 0, u1 = 1, v1 = 1;
        if (ar > br) { float k = br / ar; u0 = (1 - k) / 2; u1 = 1 - u0; }
        else { float k = ar / br; v0 = (1 - k) / 2; v1 = 1 - v0; }
        quad(p, x, y, w, h, u0, v0, u1, v1, alpha);
    }

    /** Draws a whole picture fitted inside (x, y, w, h). Returns {x, y, w, h} where it went. */
    public static float[] drawFit(Pic p, float x, float y, float w, float h, float alpha) {
        if (p == null || p.rl == null) return null;
        float s = Math.min(w / p.w, h / p.h);
        float dw = p.w * s, dh = p.h * s, dx = x + (w - dw) / 2, dy = y + (h - dh) / 2;
        quad(p, dx, dy, dw, dh, 0, 0, 1, 1, alpha);
        return new float[]{dx, dy, dw, dh};
    }

    private static void quad(Pic p, float x, float y, float w, float h, float u0, float v0, float u1, float v1, float alpha) {
        Minecraft.getMinecraft().getTextureManager().bindTexture(p.rl);
        net.minecraft.client.renderer.GlStateManager.enableTexture2D();
        net.minecraft.client.renderer.GlStateManager.enableBlend();
        net.minecraft.client.renderer.GlStateManager.color(1f, 1f, 1f, alpha);
        net.minecraft.client.renderer.Tessellator t = net.minecraft.client.renderer.Tessellator.getInstance();
        net.minecraft.client.renderer.WorldRenderer r = t.getWorldRenderer();
        r.begin(org.lwjgl.opengl.GL11.GL_QUADS, net.minecraft.client.renderer.vertex.DefaultVertexFormats.POSITION_TEX);
        r.pos(x, y + h, 0).tex(u0, v1).endVertex();
        r.pos(x + w, y + h, 0).tex(u1, v1).endVertex();
        r.pos(x + w, y, 0).tex(u1, v0).endVertex();
        r.pos(x, y, 0).tex(u0, v0).endVertex();
        t.draw();
        net.minecraft.client.renderer.GlStateManager.color(1f, 1f, 1f, 1f);
    }
}
