package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.TextureMetadataSection;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Performance "文字や大きな画像を先に用意する" (big pictures: see BigPictures). Letters outside of ASCII are in 256 pictures of 256 letters each.
 * The game reads such a picture from the resource pack at the moment one of its letters is drawn for the first time:
 * with a 1024x1024 font that is a pause of about 50 ms per picture (three pictures' worth of data with a shader pack),
 * and one chat line can need several. Here a thread in the background reads them ahead and keeps them small (one byte
 * per pixel plus the list of colours, compressed), so the first use only has to hand the pixels to the graphics card.
 * The pixels are exactly the same. A picture that is not ready yet is loaded by the game as always.
 */
public final class FontPages {
    private FontPages() {}

    /** The font tells where its pictures are (OptiFine can have them in another place). */
    public interface Source {
        ResourceLocation fzhud$page(int page);
    }

    private static final Logger LOG = LogManager.getLogger("FzClient-FontPages");
    private static final int WAIT_TICKS = 40;

    /** Ready to use, by picture. A picture is taken out when it goes to the graphics card. */
    private static final Map<ResourceLocation, Page> ready = new ConcurrentHashMap<ResourceLocation, Page>();
    /** Pages the font has used already (main thread only): nothing to do for them any more. */
    private static final boolean[] used = new boolean[256];
    private static volatile int generation;
    private static int waited;
    private static boolean started;
    /** For the test: pictures ready, thread finished. */
    static volatile boolean finished;

    static int count() { return ready.size(); }
    static boolean wasUsed(int page) { return used[page]; }

    private static boolean on() { return Modules.optimize.enabled && Modules.optFontPages.get(); }

    /** The resource packs changed: what was read ahead is of the old ones. */
    public static synchronized void reload() {
        generation++;
        ready.clear();
        waited = 0;
        started = finished = false;
        BigPictures.reload();
    }

    /** Every client tick. Starts reading two seconds after the last resource reload. */
    public static void tick(Minecraft mc) {
        BigPictures.tick(mc, on());
        if (started || !on() || ++waited < WAIT_TICKS || !(mc.fontRendererObj instanceof Source)) return;
        started = true;
        final int gen = generation;
        final IResourceManager manager = mc.getResourceManager();
        final int[] list = new int[256];
        int n = 0;
        for (int p : order()) if (!used[p]) list[n++] = p;
        final int count = n;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() { readAll(manager, list, count, gen); }
        }, "FzClient-FontPages");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** Japanese and symbols first, then Chinese characters, the rest of the common scripts, Korean. */
    private static int[] order() {
        int[] first = {0x30, 0xff, 0x26, 0x27, 0x25, 0x20, 0x21, 0x22, 0x00, 0x24, 0x23, 0x2b, 0x32, 0x33, 0x01, 0x03, 0x04};
        int[] all = new int[256];
        boolean[] in = new boolean[256];
        int n = 0;
        for (int p : first) { all[n++] = p; in[p] = true; }
        int[][] ranges = {{0x4e, 0x9f}, {0x02, 0x2f}, {0x31, 0x31}, {0xac, 0xd7}, {0xfe, 0xfe}};
        for (int[] r : ranges) for (int p = r[0]; p <= r[1]; p++) if (!in[p]) { all[n++] = p; in[p] = true; }
        return Arrays.copyOf(all, n);
    }

    private static void readAll(IResourceManager manager, int[] list, int count, int gen) {
        long t0 = System.nanoTime(), bytes = 0;
        int n = 0;
        for (int i = 0; i < count && gen == generation; i++) {
            try {
                // asking the font where the picture is would look through the packs on the game's thread, so the
                // usual place is taken here; OptiFine's own place for it (in a pack made for that) is left to the game
                String name = String.format("font/unicode_page_%02x.png", list[i]);
                if (there(manager, new ResourceLocation("mcpatcher/" + name))) continue;
                ResourceLocation at = new ResourceLocation("textures/" + name);
                Page p = read(manager, at, true);
                if (p == null) continue;
                synchronized (FontPages.class) {
                    if (gen != generation) return;
                    ready.put(at, p);
                }
                n++;
                bytes += p.packed.length;
                Thread.sleep(5);
            } catch (Throwable missingOrOdd) {
                // no such picture in the packs, or one the game itself has to deal with
            }
        }
        if (gen != generation) return;
        finished = true;
        LOG.info("{} letter pictures read ahead in {} ms, {} KB kept", n, (System.nanoTime() - t0) / 1000000L, bytes / 1024);
    }

    /** The font is about to use a page (main thread, called for every letter: must cost nothing once it is loaded). */
    public static void use(int page, Source font) {
        if (page < 0 || page > 255 || used[page]) return;
        used[page] = true;
        if (!on()) return;
        ResourceLocation at = font.fzhud$page(page);
        Page p = ready.remove(at);
        Minecraft mc = Minecraft.getMinecraft();
        if (p == null || mc.getTextureManager().getTexture(at) != null) return;
        mc.getTextureManager().loadTexture(at, new Picture(at, p));
    }

    // ---------------------------------------------------------------- one picture

    static final class Page {
        int w, h;
        boolean blur, clamp;
        int[] colours;
        byte[] packed;
        /** Instead of the two above, for a picture that goes to the graphics card at once. */
        int[] pixels;
    }

    /**
     * Reads a picture. ahead = to be kept: null when it has too many colours or its own normal / specular pictures
     * (those are left to the game).
     */
    static Page read(IResourceManager manager, ResourceLocation at, boolean ahead) throws IOException {
        if (ahead && hasSides(manager, at)) return null;
        IResource res = manager.getResource(at);
        BufferedImage img;
        Page p = new Page();
        InputStream in = res.getInputStream();
        try {
            img = TextureUtil.readBufferedImage(in);
            if (res.hasMetadata()) {
                try {
                    TextureMetadataSection m = res.getMetadata("texture");
                    if (m != null) {
                        p.blur = m.getTextureBlur();
                        p.clamp = m.getTextureClamp();
                    }
                } catch (RuntimeException badMetadata) {
                    // the game ignores it too
                }
            }
        } finally {
            in.close();
        }
        if (img == null) throw new IOException("not a picture: " + at);
        p.w = img.getWidth();
        p.h = img.getHeight();
        int[] px = img.getRGB(0, 0, p.w, p.h, null, 0, p.w);
        if (ahead) return pack(p, px) ? p : null;
        p.pixels = px;
        return p;
    }

    /** Whether the pack has normal or specular pictures of its own for this one (only shader packs look at them). */
    static boolean hasSides(IResourceManager manager, ResourceLocation at) {
        return exists(manager, at, "_n") || exists(manager, at, "_s");
    }

    private static boolean exists(IResourceManager manager, ResourceLocation at, String suffix) {
        String path = at.getResourcePath();
        if (!path.endsWith(".png")) return false;
        return there(manager, new ResourceLocation(at.getResourceDomain(), path.substring(0, path.length() - 4) + suffix + ".png"));
    }

    static boolean there(IResourceManager manager, ResourceLocation at) {
        try {
            manager.getResource(at).getInputStream().close();
            return true;
        } catch (IOException none) {
            return false;
        }
    }

    private static boolean pack(Page p, int[] px) {
        int[] keys = new int[1024], vals = new int[1024];   // open addressing; value 0 = free, else index + 1
        int[] colours = new int[256];
        int n = 0, last = 0, lastIndex = -1;
        byte[] idx = new byte[px.length];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            if (lastIndex < 0 || c != last) {
                int s = (c * 0x9E3779B9) >>> 22;
                while (vals[s] != 0 && keys[s] != c) s = (s + 1) & 1023;
                if (vals[s] == 0) {
                    if (n == 256) return false;
                    keys[s] = c;
                    colours[n] = c;
                    vals[s] = ++n;
                }
                last = c;
                lastIndex = vals[s] - 1;
            }
            idx[i] = (byte) lastIndex;
        }
        Deflater d = new Deflater(Deflater.BEST_SPEED);
        try {
            d.setInput(idx);
            d.finish();
            byte[] out = new byte[Math.max(1024, idx.length / 8)];
            int len = 0;
            while (!d.finished()) {
                if (len == out.length) out = Arrays.copyOf(out, out.length * 2);
                len += d.deflate(out, len, out.length - len);
            }
            p.packed = Arrays.copyOf(out, len);
        } finally {
            d.end();
        }
        p.colours = Arrays.copyOf(colours, n);
        return true;
    }

    static int[] pixels(Page p) throws IOException {
        if (p.pixels != null) return p.pixels;
        byte[] idx = new byte[p.w * p.h];
        Inflater f = new Inflater();
        try {
            f.setInput(p.packed);
            int at = 0;
            while (at < idx.length) {
                int got = f.inflate(idx, at, idx.length - at);
                if (got <= 0) throw new IOException("letter picture cut short");
                at += got;
            }
        } catch (java.util.zip.DataFormatException e) {
            throw new IOException(e);
        } finally {
            f.end();
        }
        int[] px = new int[idx.length], c = p.colours;
        for (int i = 0; i < px.length; i++) px[i] = c[idx[i] & 255];
        return px;
    }

    /** The texture of a picture read ahead; after a resource reload it is loaded like any other. */
    static final class Picture extends SimpleTexture {   // (OptiFine asks for that class, see FontCache.glowing)
        private Page first;

        Picture(ResourceLocation at, Page first) {
            super(at);
            this.first = first;
        }

        @Override
        public void loadTexture(IResourceManager manager) throws IOException {
            Page p = first;
            first = null;
            if (p == null) {
                super.loadTexture(manager);
                return;
            }
            deleteGlTexture();
            int[] px = pixels(p);
            int id = getGlTextureId();
            TextureUtil.allocateTexture(id, p.w, p.h);
            GlStateManager.bindTexture(id);
            TextureUtil.uploadTextureMipmap(new int[][]{px}, p.w, p.h, 0, 0, p.blur, p.clamp);
            glowing(textureLocation, this);
            if (FontCache.shaderPackOn() && !flatSides(this, textureLocation)) super.loadTexture(manager);
        }
    }

    private static java.lang.reflect.Method glowActive, glowLoad;
    private static boolean glowLooked;

    /** OptiFine looks for the glowing version of a picture (a pack with such) at the end of its loading: here too. */
    private static void glowing(ResourceLocation at, SimpleTexture t) {
        try {
            if (!glowLooked) {
                glowLooked = true;
                Class<?> c = Class.forName("net.optifine.EmissiveTextures");
                java.lang.reflect.Method active = c.getMethod("isActive");
                glowLoad = c.getMethod("loadTexture", ResourceLocation.class, SimpleTexture.class);
                glowActive = active;
            }
            if (glowActive == null || !Boolean.TRUE.equals(glowActive.invoke(null))) return;
            glowLoad.invoke(null, at, t);
            GlStateManager.bindTexture(t.getGlTextureId());
        } catch (Throwable noOptiFine) {
            // or one without this
        }
    }

    /**
     * With a shader pack every texture has a normal and a specular picture beside it. Without pictures of its own in
     * the pack both are one flat colour all over (OptiFine's defaults), so one pixel of it is enough instead of as
     * much memory again for each. Leaves the texture itself bound. False = it did not work, the game has to load it.
     */
    static boolean flatSides(AbstractTexture t, ResourceLocation at) {
        boolean ok = true;
        try {
            Object three = AbstractTexture.class.getMethod("getMultiTexID").invoke(t);
            one(three.getClass().getField("norm").getInt(three), 0xFF7F7FFF);
            one(three.getClass().getField("spec").getInt(three), 0);
        } catch (Throwable noOptiFine) {
            LOG.warn("no flat normal picture for {}", at, noOptiFine);
            ok = false;
        }
        GlStateManager.bindTexture(t.getGlTextureId());
        return ok;
    }

    private static void one(int id, int colour) {
        TextureUtil.allocateTexture(id, 1, 1);
        TextureUtil.uploadTexture(id, new int[]{colour}, 1, 1);
    }
}
