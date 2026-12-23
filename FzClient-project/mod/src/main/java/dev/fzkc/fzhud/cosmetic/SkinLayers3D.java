package dev.fzkc.fzhud.cosmetic;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.ThreadDownloadImageData;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.nio.IntBuffer;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3D skin layers: the outer layer of a skin (hat, jacket, sleeves, pants) drawn as little cubes, one per pixel,
 * sitting on top of the body instead of a flat shell. Built once per skin into display lists, so drawing it costs
 * about the same as the flat layer.
 * <ul>
 *   <li>The pixels are those the game keeps of a downloaded skin; of any other skin the texture is read back.</li>
 *   <li>Semi-transparent pixels can stay flat (setting), because see-through cubes look muddy.</li>
 *   <li>The cubes on the edge of a face grow by one pixel sideways so the corners of the layer are closed.</li>
 * </ul>
 */
public final class SkinLayers3D {
    private SkinLayers3D() {}

    /** Part order, the same as {@link #wear(ModelPlayer)}. */
    public static final int HEAD = 0, BODY = 1, RIGHT_ARM = 2, LEFT_ARM = 3, RIGHT_LEG = 4, LEFT_LEG = 5;

    /** The six outer-layer parts of a player model, in part order. */
    public static ModelRenderer[] wear(ModelPlayer m) {
        return new ModelRenderer[]{m.bipedHeadwear, m.bipedBodyWear, m.bipedRightArmwear, m.bipedLeftArmwear, m.bipedRightLegwear, m.bipedLeftLegwear};
    }

    private static final class Mesh {
        final int lists;   // 6 display lists, one per part
        final boolean legacy;   // 64x32 skin: only the hat exists
        long used;   // last drawn (ms)

        Mesh(int lists, boolean legacy) {
            this.lists = lists;
            this.legacy = legacy;
        }
    }

    /**
     * Meshes kept. A full Hypixel lobby has far more than 48 skins in range, and with a smaller cache every frame
     * rebuilt (and threw away) dozens of them: 50-60 ms frames for as long as you looked at the crowd. Meshes not
     * drawn for a minute are let go (evict), so outside crowds the cache stays small.
     */
    private static final int MAX = 192;
    private static final long UNUSED_MS = 60_000L;
    private static final int STALE_PER_SWEEP = 8;
    private static long lastSweep;
    /**
     * New meshes built per frame at most, and only one when it took longer than that. A build compiles thousands of
     * quads; a lobby burst of new skins is spread over a few frames instead of landing in one (the waiting ones show
     * the flat layer meanwhile).
     */
    private static final int BUILDS_PER_FRAME = 2;
    private static final long BUILD_NS = 1_000_000L;
    private static long buildFrame = -1, frameNs;
    private static int builtThisFrame;
    /** DevTest: meshes built and the time spent building them. */
    public static int devBuilds;
    public static long devBuildNs;
    private static final Map<String, Mesh> CACHE = new LinkedHashMap<String, Mesh>(16, .75f, true);
    /** The settings the cached meshes were built with (flat semi-transparent pixels, head and body size). */
    private static String lastShape = "";
    private static boolean lastFlat;
    private static float lastHead, lastBody;
    /** The last skin asked for and its cache key. */
    private static ResourceLocation lastSkin;
    private static boolean lastSlim;
    private static String lastKey;
    /** Skins that could not be read (not uploaded yet): tried again after a moment, not every frame. */
    private static final Map<String, Long> FAILED = new java.util.HashMap<String, Long>();

    /** True when 3D layers should be drawn for this distance (squared, in blocks) from the camera. */
    public static boolean active(boolean self, double distSq) {
        if (!Modules.skinLayers.enabled) return false;
        if (!self && !Modules.skinLayersOthers.get()) return false;
        double r = Modules.skinLayersRange.get();
        return distSq <= r * r;
    }

    /**
     * Draws one part's 3D layer. The part's transform (ModelRenderer.postRender) must already be applied and the
     * skin texture bound. Returns false when it could not (the flat layer should be drawn instead).
     */
    public static boolean draw(ResourceLocation skin, boolean slim, int part, float scale) {
        Mesh m = mesh(skin, slim);
        if (m == null) return false;
        if (m.legacy && part != HEAD) return true;   // a 64x32 skin has no other outer layer
        GlStateManager.pushMatrix();
        GlStateManager.scale(scale, scale, scale);
        GL11.glCallList(m.lists + part);
        GlStateManager.popMatrix();
        return true;
    }

    private static int lastResources;

    private static Mesh mesh(ResourceLocation skin, boolean slim) {
        if (skin == null) return null;
        boolean flat = Modules.skinLayersFlatSemi.get();
        float th = Modules.skinLayersHead.get(), tb = Modules.skinLayersBody.get();
        // compared as values, not as a string built for every part of every player each frame
        // a setting changed, or the resource packs (they can have default skins of their own): build everything again
        if (flat != lastFlat || th != lastHead || tb != lastBody || lastShape.isEmpty() || lastResources != dev.fzkc.fzhud.util.Stamp.resources) {
            clear();
            lastResources = dev.fzkc.fzhud.util.Stamp.resources;
            lastShape = flat + "/" + th + "/" + tb;
            lastFlat = flat;
            lastHead = th;
            lastBody = tb;
        }
        // the six parts of a player ask one after another: the key is made once per player, not once per part
        String key;
        if (skin == lastSkin && slim == lastSlim) {
            key = lastKey;
        } else {
            key = skin.toString() + (slim ? "#slim" : "#wide");
            lastSkin = skin;
            lastSlim = slim;
            lastKey = key;
        }
        Mesh m = CACHE.get(key);
        long now = System.currentTimeMillis();
        if (m != null) {
            m.used = now;
            if (now - lastSweep >= 1000L) evict(now, m);
            return m;
        }
        Long failedAt = FAILED.get(key);
        if (failedAt != null && now - failedAt < 2000L) return null;
        long frame = dev.fzkc.fzhud.util.FrameStats.number();
        if (frame != buildFrame) {
            buildFrame = frame;
            builtThisFrame = 0;
            frameNs = 0;
        }
        if (builtThisFrame >= BUILDS_PER_FRAME || frameNs > BUILD_NS) return null;   // flat this frame, built in one of the next
        builtThisFrame++;
        long t0 = System.nanoTime();
        try {
            m = build(skin, slim, flat, th, tb);
        } catch (Throwable t) {
            m = null;
        }
        t0 = System.nanoTime() - t0;
        frameNs += t0;
        devBuilds++;
        devBuildNs += t0;
        if (m == null) {
            if (FAILED.size() > 256) FAILED.clear();
            FAILED.put(key, now);
            return null;
        }
        FAILED.remove(key);
        m.used = now;
        CACHE.put(key, m);
        evict(now, m);
        return m;
    }

    /**
     * Least recently drawn first: everything over the limit, and up to STALE_PER_SWEEP meshes not drawn for a minute.
     * Also run once a second from the cache hits, so the meshes of a lobby left behind are let go even when nothing
     * new is built (a few at a time, not hundreds of display lists deleted in one frame).
     */
    private static void evict(long now, Mesh keep) {
        lastSweep = now;
        int stale = 0;
        Iterator<Map.Entry<String, Mesh>> it = CACHE.entrySet().iterator();
        while (it.hasNext()) {
            Mesh old = it.next().getValue();
            if (old == keep) break;
            if (CACHE.size() <= MAX) {
                if (now - old.used < UNUSED_MS || stale >= STALE_PER_SWEEP) break;
                stale++;
            }
            it.remove();
            GLAllocation.deleteDisplayLists(old.lists);
        }
    }

    public static void clear() {
        for (Mesh m : CACHE.values()) GLAllocation.deleteDisplayLists(m.lists);
        CACHE.clear();
        FAILED.clear();
    }

    // ------------------------------------------------------------------ building

    /** Box of each part in model pixels (x, y, z, w, h, d) and where its outer layer is on the skin (u, v). */
    private static int[] box(int part, boolean slim) {
        switch (part) {
            case HEAD: return new int[]{-4, -8, -4, 8, 8, 8, 32, 0};
            case BODY: return new int[]{-4, 0, -2, 8, 12, 4, 16, 32};
            case RIGHT_ARM: return slim ? new int[]{-2, -2, -2, 3, 12, 4, 40, 32} : new int[]{-3, -2, -2, 4, 12, 4, 40, 32};
            case LEFT_ARM: return slim ? new int[]{-1, -2, -2, 3, 12, 4, 48, 48} : new int[]{-1, -2, -2, 4, 12, 4, 48, 48};
            case RIGHT_LEG: return new int[]{-2, 0, -2, 4, 12, 4, 0, 32};
            default: return new int[]{-2, 0, -2, 4, 12, 4, 0, 48};
        }
    }

    private static Mesh build(ResourceLocation skin, boolean slim, boolean flatSemi, float th, float tb) {
        TextureManager textures = Minecraft.getMinecraft().getTextureManager();
        textures.bindTexture(skin);
        ITextureObject texture = textures.getTexture(skin);
        if (coming(texture)) return null;
        Skin s = kept(texture);
        if (s == null) s = readBack();
        if (s == null) return null;
        boolean legacy = s.h * 2 <= s.w;

        int lists = GLAllocation.generateDisplayLists(6);
        for (int part = 0; part < 6; part++) {
            GL11.glNewList(lists + part, GL11.GL_COMPILE);
            if (!legacy || part == HEAD) {
                WorldRenderer wr = Tessellator.getInstance().getWorldRenderer();
                wr.begin(GL11.GL_QUADS, DefaultVertexFormats.OLDMODEL_POSITION_TEX_NORMAL);
                part(wr, s, box(part, slim), flatSemi, part == HEAD ? th : tb);
                Tessellator.getInstance().draw();
            }
            GL11.glEndList();
        }
        return new Mesh(lists, legacy);
    }

    private static Field image, uploaded;
    private static boolean looked;

    private static void look() {
        if (looked) return;
        looked = true;
        try {
            image = ReflectionHelper.findField(ThreadDownloadImageData.class, "bufferedImage", "field_110560_d");
            uploaded = ReflectionHelper.findField(ThreadDownloadImageData.class, "textureUploaded", "field_110559_g");
        } catch (Throwable otherGame) {
            // read back then
        }
    }

    /**
     * A skin that is still being downloaded: until it is there, the game has the picture of the default skin under its
     * name (two players with the same new skin: the second one is drawn with it at once). The flat layer then, and
     * another try two seconds later.
     */
    private static boolean coming(ITextureObject texture) {
        if (!(texture instanceof ThreadDownloadImageData)) return false;
        look();
        try {
            return uploaded != null && !uploaded.getBoolean(texture);
        } catch (IllegalAccessException e) {
            return false;
        }
    }

    /**
     * The game keeps the picture of a downloaded skin after handing it to the graphics card. Reading the texture back
     * instead means waiting until the card has finished everything it was told so far: a few ms for every player who
     * comes into view. Null for other textures (the default skins) or when there is no picture.
     */
    private static Skin kept(ITextureObject texture) {
        // (red / cyan 3D glasses change the colours on the way to the card)
        if (!(texture instanceof ThreadDownloadImageData) || Minecraft.getMinecraft().gameSettings.anaglyph) return null;
        try {
            look();
            BufferedImage img = image == null ? null : (BufferedImage) image.get(texture);
            if (img == null) return null;
            int w = img.getWidth(), h = img.getHeight();
            return fits(w, h) ? new Skin(img.getRGB(0, 0, w, h, null, 0, w), w, h) : null;
        } catch (Throwable otherGame) {
            return null;
        }
    }

    /** The pixels of the texture that is bound, or null when it is no skin. */
    private static Skin readBack() {
        int w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        int h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        if (!fits(w, h)) return null;
        IntBuffer buf = BufferUtils.createIntBuffer(w * h);
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, buf);
        int[] px = new int[w * h];
        buf.get(px);
        return new Skin(px, w, h);
    }

    private static boolean fits(int w, int h) { return w >= 64 && h >= 32 && w <= 1024 && h <= 1024; }

    /** DevTest: the skin's pixels both ways (from memory, null when not kept; from the texture) and the ns each took. */
    public static Object[] devPixels(ResourceLocation skin) {
        TextureManager textures = Minecraft.getMinecraft().getTextureManager();
        textures.bindTexture(skin);
        long t0 = System.nanoTime();
        Skin a = kept(textures.getTexture(skin));
        long t1 = System.nanoTime();
        Skin b = readBack();
        long t2 = System.nanoTime();
        return new Object[]{a == null ? null : a.px, b == null ? null : b.px, t1 - t0, t2 - t1};
    }

    private static final class Skin {
        final int[] px;
        final int w, h, k;

        Skin(int[] px, int w, int h) {
            this.px = px;
            this.w = w;
            this.h = h;
            this.k = w / 64;   // HD skins: one cube per 64x64 pixel, sampled from its top-left texel
        }

        /** ARGB of skin pixel (x, y) in 64-wide coordinates. */
        int at(int x, int y) {
            int ix = x * k, iy = y * k;
            if (ix < 0 || iy < 0 || ix >= w || iy >= h) return 0;
            return px[iy * w + ix];
        }

        float u(int x) { return (x + .5f) / 64f; }

        float v(int y) { return (y + .5f) / (h / (float) k); }
    }

    /**
     * The six faces of one part. Each face is a grid of skin pixels; an opaque pixel becomes a cube 1 pixel thick
     * on the outside of the body, a semi-transparent one (when kept flat) a flat square half way out.
     */
    private static void part(WorldRenderer wr, Skin s, int[] b, boolean flatSemi, float t) {
        float flatOut = t / 2f;   // t = how far the cubes stand out, in pixels (setting)
        int x1 = b[0], y1 = b[1], z1 = b[2], W = b[3], H = b[4], D = b[5], u = b[6], v = b[7];
        int x2 = x1 + W, y2 = y1 + H, z2 = z1 + D;
        // face: 0 +X, 1 -X, 2 -Y (top), 3 +Y (bottom), 4 -Z (front), 5 +Z (back)
        int[][] rect = {
                {u + D + W, v + D, D, H}, {u, v + D, D, H}, {u + D, v, W, D}, {u + D + W, v, W, D}, {u + D, v + D, W, H}, {u + D + W + D, v + D, W, H}};
        for (int f = 0; f < 6; f++) {
            int ou = rect[f][0], ov = rect[f][1], cols = rect[f][2], rows = rect[f][3];
            for (int j = 0; j < rows; j++) {
                for (int i = 0; i < cols; i++) {
                    int c = s.at(ou + i, ov + j);
                    int a = c >>> 24;
                    if (a == 0) continue;
                    float tu = s.u(ou + i), tv = s.v(ov + j);
                    // the cell on the body surface: [ax, bx] x [ay, by] x [az, bz] and the outward direction
                    float ax, bx, ay, by, az, bz;
                    int nx = 0, ny = 0, nz = 0;
                    boolean extX = false, extZ = false;
                    switch (f) {
                        case 0: ax = x2; bx = x2; ay = y1 + j; by = ay + 1; az = z1 + i; bz = az + 1; nx = 1; break;
                        case 1: ax = x1; bx = x1; ay = y1 + j; by = ay + 1; az = z2 - 1 - i; bz = az + 1; nx = -1; break;
                        case 2: ax = x1 + i; bx = ax + 1; ay = y1; by = y1; az = z2 - 1 - j; bz = az + 1; ny = -1; extX = true; extZ = true; break;
                        case 3: ax = x1 + i; bx = ax + 1; ay = y2; by = y2; az = z2 - 1 - j; bz = az + 1; ny = 1; extX = true; extZ = true; break;
                        case 4: ax = x1 + i; bx = ax + 1; ay = y1 + j; by = ay + 1; az = z1; bz = z1; nz = -1; extX = true; break;
                        default: ax = x2 - 1 - i; bx = ax + 1; ay = y1 + j; by = ay + 1; az = z2; bz = z2; nz = 1; extX = true; break;
                    }
                    if (flatSemi && a < 255) {
                        flat(wr, ax + nx * flatOut, bx + nx * flatOut, ay + ny * flatOut, by + ny * flatOut,
                                az + nz * flatOut, bz + nz * flatOut, nx, ny, nz, tu, tv);
                        continue;
                    }
                    // push the cell out into a cube t pixels thick
                    if (nx != 0) { if (nx > 0) bx += t; else ax -= t; }
                    if (ny != 0) { if (ny > 0) by += t; else ay -= t; }
                    if (nz != 0) { if (nz > 0) bz += t; else az -= t; }
                    // close the corners: cubes on the edge of the face reach over the edge of the body
                    if (extX) {
                        if (ax <= x1) ax = x1 - t;
                        if (bx >= x2) bx = x2 + t;
                    }
                    if (extZ) {
                        if (az <= z1) az = z1 - t;
                        if (bz >= z2) bz = z2 + t;
                    }
                    cube(wr, ax, bx, ay, by, az, bz, -nx, -ny, -nz, tu, tv);
                }
            }
        }
    }

    /** A cube without the face that lies on the body (direction sx, sy, sz). All faces show the one pixel. */
    private static void cube(WorldRenderer wr, float ax, float bx, float ay, float by, float az, float bz,
                             int sx, int sy, int sz, float u, float v) {
        if (sx != 1) quad(wr, u, v, 1, 0, 0, bx, ay, az, bx, by, az, bx, by, bz, bx, ay, bz);
        if (sx != -1) quad(wr, u, v, -1, 0, 0, ax, ay, bz, ax, by, bz, ax, by, az, ax, ay, az);
        if (sy != 1) quad(wr, u, v, 0, 1, 0, ax, by, az, ax, by, bz, bx, by, bz, bx, by, az);
        if (sy != -1) quad(wr, u, v, 0, -1, 0, ax, ay, bz, ax, ay, az, bx, ay, az, bx, ay, bz);
        if (sz != 1) quad(wr, u, v, 0, 0, 1, bx, ay, bz, bx, by, bz, ax, by, bz, ax, ay, bz);
        if (sz != -1) quad(wr, u, v, 0, 0, -1, ax, ay, az, ax, by, az, bx, by, az, bx, ay, az);
    }

    /** A flat square facing outward (players are drawn without face culling, so one side is enough). */
    private static void flat(WorldRenderer wr, float ax, float bx, float ay, float by, float az, float bz,
                             int nx, int ny, int nz, float u, float v) {
        if (nx != 0) quad(wr, u, v, nx, 0, 0, ax, ay, az, ax, by, az, ax, by, bz, ax, ay, bz);
        else if (ny != 0) quad(wr, u, v, 0, ny, 0, ax, ay, az, ax, ay, bz, bx, ay, bz, bx, ay, az);
        else quad(wr, u, v, 0, 0, nz, ax, ay, az, ax, by, az, bx, by, az, bx, ay, az);
    }

    private static void quad(WorldRenderer wr, float u, float v, float nx, float ny, float nz,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float x2, float y2, float z2, float x3, float y3, float z3) {
        wr.pos(x0, y0, z0).tex(u, v).normal(nx, ny, nz).endVertex();
        wr.pos(x1, y1, z1).tex(u, v).normal(nx, ny, nz).endVertex();
        wr.pos(x2, y2, z2).tex(u, v).normal(nx, ny, nz).endVertex();
        wr.pos(x3, y3, z3).tex(u, v).normal(nx, ny, nz).endVertex();
    }
}
