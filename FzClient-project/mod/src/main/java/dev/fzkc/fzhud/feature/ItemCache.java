package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.mixin.AccessorTextureMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.entity.RenderItem;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.client.resources.model.IBakedModel;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.World;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.BufferUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.*;

/**
 * Optimization "アイテムの描画をキャッシュ": the vertex bytes of an item model are kept after the first time instead of
 * being built again in the Tessellator every time (a sword in a fight is drawn hundreds of times a second: held,
 * dropped, in the hotbar, its glint twice more; each time every quad is copied, coloured and given its normal again).
 * <p>
 * Only RenderItem.renderModel is replaced, i.e. one vertex batch of quads. The copy holds the exact bytes that batch
 * sends (position, texture coordinates, the per-vertex colour = the tint / glint colour of the quad, the normal) and is
 * drawn with the vertex-array calls the Tessellator makes, from a buffer on the graphics card (see drawStored; some
 * lit pixels come out 1 colour step of 255 different, because the driver reads the byte normals in another way there).
 * Everything else stays live GL state set by the caller: the bound texture, the texture matrix (glint scrolling), the lightmap coordinates (light level /
 * brightness), lighting, blend, the matrices.
 * <p>
 * Safety rules, so the picture is exactly the same as without the cache:
 * <ul>
 * <li>A buffer is found by the quad lists the model returns (their identity), then checked quad by quad against the
 *     quads it was made from; any change makes a new one. The colour (and, for tinted quads, the stack's tint colours
 *     such as leather dye, potion, spawn egg, grass colours, with OptiFine Custom Colors as OptiFine works them out:
 *     its public colour function is called, nothing of OptiFine is changed) is part of the key.</li>
 * <li>Never cached: models that use an animated texture (compass, clock, animated custom item textures: OptiFine's
 *     smart animations only advance a texture the frame something draws it), OptiFine emissive quads,
 *     OptiFine multi-texture mode (Anisotropic Filtering 2x+ / Antialiasing), anaglyph 3D, calls from other threads, vertex formats other than the plain item one.</li>
 * <li>Built-in models (skulls, banners, chests: TileEntityItemStackRenderer) never reach renderModel.</li>
 * <li>All copies are dropped on a resource reload (F3+T, resource packs, the texture atlas being stitched again), a
 *     world change and when the setting is turned off. At most {@link #MAX_LISTS} copies / {@link #MAX_BYTES} bytes
 *     live at once (least recently drawn go first).</li>
 * </ul>
 * Render thread only (renderModel is only ever called there; other threads are passed through untouched).
 */
public final class ItemCache {
    private ItemCache() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-ItemCache");

    /** Implemented by the RenderItem mixin: the original renderModel. */
    public interface Drawer {
        void fzhud$drawModel(IBakedModel model, int color, ItemStack stack);
    }

    static final int MAX_LISTS = 1500, MAX_ENTRIES = 4000, MAX_VARIANTS = 16, MAX_BYTES = 16 << 20;
    private static final EnumFacing[] FACES = EnumFacing.values();

    /** DevTest: draw as if the setting were off, but keep the lists (to compare both ways in one frame). */
    public static boolean suspend;
    /** Counters for checks (never reset in normal play; cheap). */
    public static long hits, made, passed, passedState, passedClass, passedRefused, passedTint;
    public static final Map<String, Integer> refused = new TreeMap<String, Integer>();

    private static final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<Key, Entry>(512, 0.75f, true);
    private static final Key probe = new Key();
    /** Per model class: quad sets seen / quad sets drawn again (models that make new quad lists every call are skipped). */
    private static final Map<Class<?>, int[]> classes = new HashMap<Class<?>, int[]>();
    private static int lists, bytes;
    private static boolean inside;
    private static World world;
    private static Thread renderThread;

    // OptiFine (looked at, never changed): shaders / custom colours / emissive pass state
    private static Method ofShaders, ofCustomColors, ofMultiTexture, ofTriangles;
    /** OptiFine CustomColors.getColorFromItemStack(stack, tintIndex, colour): only called, to know the colour OptiFine gives a quad. */
    private static java.lang.invoke.MethodHandle ofItemColor;
    private static final int[] scratch = new int[8];
    private static Field ofEmissivePass, ofHasEmissive;
    private static boolean shaders, customColors, multiTexture;
    /** The pack has a geometry shader and the driver wants triangles for it: OptiFine changes the quads while drawing. */
    private static boolean triangles;
    private static boolean ofLooked, ofBlind;

    // ------------------------------------------------------------------ the hook

    /**
     * Called at the start of RenderItem.renderModel. True = drawn from the cache (skip the original).
     */
    public static boolean draw(RenderItem self, IBakedModel model, int color, ItemStack stack) {
        if (inside || model == null) return false;
        if (!Modules.optimize.enabled || !Modules.optItemCache.get() || suspend) return false;
        if (Thread.currentThread() != renderThread) return false;
        if ((shaders && (triangles || !shaderReady())) || multiTexture || EntityRenderer.anaglyphEnable) { passed++; passedState++; return false; }
        try {
            if (ofEmissivePass != null && ofEmissivePass.getBoolean(self)) { passed++; passedState++; return false; }   // OptiFine's light-emitting second pass
        } catch (IllegalAccessException e) {
            return false;
        }

        Class<?> cls = model.getClass();
        int[] cs = classes.get(cls);
        if (cs == null) classes.put(cls, cs = new int[2]);
        if (cs[0] > 256 && cs[1] * 8 < cs[0]) { passed++; passedClass++; return false; }   // new quad lists all the time: not worth it

        // the quad lists, in the order renderModel draws them
        Key k = probe;
        for (int i = 0; i < 6; i++) k.l[i] = model.getFaceQuads(FACES[i]);
        k.l[6] = model.getGeneralQuads();
        k.hash();
        Entry e = entries.get(k);
        if (e == null || !e.same(k.l)) {
            if (e != null) remove(e);
            e = newEntry(k);
            if (e != null) cs[0]++;
        }
        Arrays.fill(k.l, null);
        if (e == null || e.refuse != null) { passed++; passedRefused++; return false; }

        // the colour of each quad: the given one, or with -1 and a stack the stack's tint colours, worked out as
        // renderQuads does (Forge gives every layer of a generated item a tint index, so this is most items)
        int nt = 0;
        if (color == -1 && stack != null && e.tintIdx.length > 0) {
            if (customColors && ofItemColor == null) { passed++; passedTint++; return false; }
            nt = e.tintIdx.length;
            if (nt > scratch.length) { passed++; passedTint++; return false; }
            try {
                for (int i = 0; i < nt; i++) {
                    int c = stack.getItem().getColorFromItemStack(stack, e.tintIdx[i]);
                    if (customColors) c = (int) ofItemColor.invokeExact(stack, e.tintIdx[i], c);
                    scratch[i] = c;
                }
            } catch (Throwable t) {
                ofItemColor = null;   // OptiFine changed: tinted items are drawn the normal way from now on
                passed++;
                passedTint++;
                return false;
            }
        }
        int v = e.find(color, scratch, nt);
        if (v < 0) {
            if (!e.seen) { e.seen = true; return false; }   // kept only for models drawn more than once
            if (e.n == 0) cs[1]++;
            make(self, e, model, color, stack, nt == 0 ? null : Arrays.copyOf(scratch, nt));
            return true;   // drawn the normal way while it was copied
        }
        if (e.vbos[v] != 0) drawStored(e.vbos[v], e.counts[v], e.formats[v]);
        else drawBuffer(e.bufs[v], e.counts[v], e.formats[v]);
        hits++;
        return true;
    }

    /** Draws the model the normal way and keeps a copy of the vertex bytes it sent (see {@link #beforeTessellatorDraw}). */
    private static void make(RenderItem self, Entry e, IBakedModel model, int color, ItemStack stack, int[] tints) {
        boolean emissiveBefore = false;
        try {
            if (ofHasEmissive != null) { emissiveBefore = ofHasEmissive.getBoolean(self); ofHasEmissive.setBoolean(self, false); }
        } catch (IllegalAccessException ignored) { }
        capturing = true;
        captured = null;
        capturedWhy = "nodraw";
        inside = true;
        try {
            ((Drawer) self).fzhud$drawModel(model, color, stack);
        } finally {
            inside = false;
            capturing = false;
        }
        boolean emissive = false;
        try {
            if (ofHasEmissive != null) { emissive = ofHasEmissive.getBoolean(self); ofHasEmissive.setBoolean(self, emissiveBefore || emissive); }
        } catch (IllegalAccessException ignored) { }
        if (!emissive && captured != null && ofMultiTexture != null) {
            // multi-texture mode switched on during this frame (options screen): those bytes are per-sprite, don't keep them
            try {
                if ((Boolean) ofMultiTexture.invoke(null)) { captured = null; return; }
            } catch (Throwable t) {
                captured = null;
                return;
            }
        }
        if (emissive || captured == null) {
            // OptiFine draws emissive quads a second time, glowing, when it saw one: never cache those models
            e.refuse = emissive ? "emissive" : capturedWhy;
            e.freeLists();
            count(e.refuse);
            captured = null;
            return;
        }
        e.add(color, tints, captured, capturedCount, capturedFormat);
        lists++;
        bytes += captured.capacity();
        captured = null;
        made++;
        if (lists > MAX_LISTS || bytes > MAX_BYTES) trim();
    }

    /**
     * Called by the RenderItem mixin right before renderModel hands its vertices to the Tessellator: while a model is
     * being kept, the exact bytes that are about to be drawn are copied.
     */
    public static void beforeTessellatorDraw() {
        if (!capturing) return;
        capturing = false;
        WorldRenderer wr = Tessellator.getInstance().getWorldRenderer();
        VertexFormat f = wr.getVertexFormat();
        int count = wr.getVertexCount();
        if (wr.getDrawMode() != GL11.GL_QUADS || f == null || count <= 0) { capturedWhy = "mode"; return; }
        if (!plainFormat(f)) { capturedWhy = "format"; return; }
        int size = count * f.getNextOffset();
        ByteBuffer src = wr.getByteBuffer().duplicate();
        if (src.capacity() < size) { capturedWhy = "format"; return; }
        src.clear();
        src.limit(size);
        ByteBuffer copy = BufferUtils.createByteBuffer(size);   // direct, native order like the Tessellator's
        copy.put(src);
        copy.clear();
        captured = copy;
        capturedCount = count;
        capturedFormat = f;
    }

    /** Only position / colour / texture / normal / padding (what Forge's vertex upload knows how to point at). */
    private static boolean plainFormat(VertexFormat f) {
        for (VertexFormatElement el : f.getElements()) {
            switch (el.getUsage()) {
                case POSITION: case COLOR: case UV: case NORMAL: case PADDING: break;
                default: return false;
            }
            if (el.getUsage() == VertexFormatElement.EnumUsage.NORMAL && el.getElementCount() != 3) return false;
        }
        return true;
    }

    /**
     * Exactly the vertex-array draw the Tessellator makes (Forge's per-element setup and clean-up in the vertex
     * uploader), only from the kept bytes: the GL calls and the data are the same, only the work of building the
     * vertices again is skipped.
     */
    private static void drawBuffer(ByteBuffer buf, int count, VertexFormat f) {
        int stride = f.getNextOffset();
        List<VertexFormatElement> els = f.getElements();
        for (int i = 0, n = els.size(); i < n; i++) {
            VertexFormatElement el = els.get(i);
            int type = el.getType().getGlConstant();
            buf.position(f.getOffset(i));
            switch (el.getUsage()) {
                case POSITION:
                    GL11.glVertexPointer(el.getElementCount(), type, stride, buf);
                    GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY);
                    break;
                case NORMAL:
                    GL11.glNormalPointer(type, stride, buf);
                    GL11.glEnableClientState(GL11.GL_NORMAL_ARRAY);
                    break;
                case COLOR:
                    GL11.glColorPointer(el.getElementCount(), type, stride, buf);
                    GL11.glEnableClientState(GL11.GL_COLOR_ARRAY);
                    break;
                case UV:
                    OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit + el.getIndex());
                    GL11.glTexCoordPointer(el.getElementCount(), type, stride, buf);
                    GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
                    OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
                    break;
                default:
                    break;
            }
        }
        GL11.glDrawArrays(GL11.GL_QUADS, 0, count);
        arraysOff(els);
        buf.clear();
    }

    private static void arraysOff(List<VertexFormatElement> els) {
        for (int i = 0, n = els.size(); i < n; i++) {
            VertexFormatElement el = els.get(i);
            switch (el.getUsage()) {
                case POSITION: GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY); break;
                case NORMAL: GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY); break;
                case COLOR:
                    GL11.glDisableClientState(GL11.GL_COLOR_ARRAY);
                    GlStateManager.resetColor();
                    break;
                case UV:
                    OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit + el.getIndex());
                    GL11.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
                    OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
                    break;
                default:
                    break;
            }
        }
    }

    // ------------------------------------------------------------------ with a shader pack

    /** Bytes of one vertex as OptiFine sends it with a shader pack: the plain ones, then middle of the sprite, tangent, block id. */
    private static final int SHADER_STRIDE = 56;
    private static int[] shaderAttribs;
    private static boolean shaderLooked;

    /** The numbers of the three extra vertex values are known (read from OptiFine, nothing of it is changed). */
    private static boolean shaderReady() {
        if (!shaderLooked) {
            shaderLooked = true;
            if (System.getProperty("fzclient.noshaderitems") == null) {
                try {
                    Class<?> c = Class.forName("net.optifine.shaders.Shaders", false, ItemCache.class.getClassLoader());
                    int[] a = {c.getField("midTexCoordAttrib").getInt(null), c.getField("tangentAttrib").getInt(null), c.getField("entityAttrib").getInt(null)};
                    shaderAttribs = a;
                } catch (Throwable t) {
                    LOG.info("items with a shader pack are drawn the normal way ({})", t.toString());
                }
            }
        }
        return shaderAttribs != null;
    }

    /** 0 = not on the graphics card: {@link #drawBuffer} then. */
    private static int store(ByteBuffer buf) {
        if (!OpenGlHelper.vboSupported) return 0;
        int id = OpenGlHelper.glGenBuffers();
        if (id == 0) return 0;
        OpenGlHelper.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, id);
        OpenGlHelper.glBufferData(OpenGlHelper.GL_ARRAY_BUFFER, buf, GL15.GL_STATIC_DRAW);
        OpenGlHelper.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, 0);
        return id;
    }

    private static void dropStored(int[] vbos, int i) {
        if (vbos[i] != 0) OpenGlHelper.glDeleteBuffers(vbos[i]);
        vbos[i] = 0;
    }

    /**
     * {@link #drawBuffer} with the vertices staying on the graphics card (without a shader pack too: a driver that works on
     * its own thread has to wait for every draw from the game's memory, a third of the frame in a fight). Sending them again for each of
     * 1500 held items was most of the frame in a decorated lobby.
     */
    private static void drawStored(int vbo, int count, VertexFormat f) {
        int stride = f.getNextOffset();
        // (asked here too: in the frame a shader pack is switched on, "shaders" is still off but the vertices are the pack's)
        boolean extra = stride == SHADER_STRIDE && shaderReady();
        List<VertexFormatElement> els = f.getElements();
        OpenGlHelper.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, vbo);
        for (int i = 0, n = els.size(); i < n; i++) {
            VertexFormatElement el = els.get(i);
            int type = el.getType().getGlConstant();
            long at = f.getOffset(i);
            switch (el.getUsage()) {
                case POSITION:
                    GL11.glVertexPointer(el.getElementCount(), type, stride, at);
                    GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY);
                    break;
                case NORMAL:
                    GL11.glNormalPointer(type, stride, at);
                    GL11.glEnableClientState(GL11.GL_NORMAL_ARRAY);
                    break;
                case COLOR:
                    GL11.glColorPointer(el.getElementCount(), type, stride, at);
                    GL11.glEnableClientState(GL11.GL_COLOR_ARRAY);
                    break;
                case UV:
                    OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit + el.getIndex());
                    GL11.glTexCoordPointer(el.getElementCount(), type, stride, at);
                    GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
                    OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
                    break;
                default:
                    break;
            }
        }
        if (extra) {
            GL20.glVertexAttribPointer(shaderAttribs[0], 2, GL11.GL_FLOAT, false, stride, 32L);
            GL20.glVertexAttribPointer(shaderAttribs[1], 4, GL11.GL_SHORT, false, stride, 40L);
            GL20.glVertexAttribPointer(shaderAttribs[2], 3, GL11.GL_SHORT, false, stride, 48L);
            for (int a : shaderAttribs) GL20.glEnableVertexAttribArray(a);
        }
        OpenGlHelper.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, 0);
        GL11.glDrawArrays(GL11.GL_QUADS, 0, count);
        if (extra) for (int a : shaderAttribs) GL20.glDisableVertexAttribArray(a);
        arraysOff(els);
    }

    private static boolean capturing;
    private static ByteBuffer captured;
    private static int capturedCount;
    private static VertexFormat capturedFormat;
    private static String capturedWhy;

    // ------------------------------------------------------------------ entries

    private static Entry newEntry(Key probeKey) {
        Entry e = new Entry();
        int n = 0;
        for (List<BakedQuad> q : probeKey.l) {
            if (q == null) return null;
            n += q.size();
        }
        e.quads = new BakedQuad[n];
        int at = 0, tintMask = 0;
        List<Integer> tintIdx = new ArrayList<Integer>();
        for (List<BakedQuad> q : probeKey.l) {
            for (int i = 0, s = q.size(); i < s; i++) {
                BakedQuad b = q.get(i);
                e.quads[at++] = b;
                if (b.hasTintIndex() && !tintIdx.contains(b.getTintIndex())) tintIdx.add(b.getTintIndex());
            }
        }
        e.tintIdx = new int[tintIdx.size()];
        for (int i = 0; i < e.tintIdx.length; i++) e.tintIdx[i] = tintIdx.get(i);
        e.refuse = animated(e.quads);
        if (e.refuse != null) count(e.refuse);
        Key key = new Key();
        System.arraycopy(probeKey.l, 0, key.l, 0, 7);
        key.h = probeKey.h;
        e.key = key;
        entries.put(key, e);
        if (entries.size() > MAX_ENTRIES) trim();
        return e;
    }

    /** "animated" when a quad shows a texture that the atlas animates (compass, clock, animated resource-pack items). */
    private static String animated(BakedQuad[] quads) {
        List<TextureAtlasSprite> anim;
        try {
            anim = ((AccessorTextureMap) Minecraft.getMinecraft().getTextureMapBlocks()).fzhud$animatedSprites();
        } catch (Throwable t) {
            return "noatlas";
        }
        if (anim == null) return "noatlas";
        for (BakedQuad q : quads) {
            int[] d = q.getVertexData();
            if (d == null || d.length < 24 || d.length % 4 != 0) return "format";
            int st = d.length / 4;
            if (st < 6) return "format";
            float u = 0, v = 0;
            for (int i = 0; i < 4; i++) {
                u += Float.intBitsToFloat(d[i * st + 4]);
                v += Float.intBitsToFloat(d[i * st + 5]);
            }
            u /= 4;
            v /= 4;
            for (int i = 0, s = anim.size(); i < s; i++) {
                TextureAtlasSprite sp = anim.get(i);
                if (u >= sp.getMinU() && u <= sp.getMaxU() && v >= sp.getMinV() && v <= sp.getMaxV()) return "animated";
            }
        }
        return null;
    }

    private static void remove(Entry e) {
        entries.remove(e.key);
        e.freeLists();
    }

    /** Drops the least recently drawn models until well under the limits. */
    private static void trim() {
        Iterator<Entry> it = entries.values().iterator();
        while (it.hasNext() && (lists > MAX_LISTS * 3 / 4 || bytes > MAX_BYTES * 3 / 4 || entries.size() > MAX_ENTRIES * 3 / 4)) {
            Entry e = it.next();
            it.remove();
            e.freeLists();
        }
    }

    /** Frees every list (render thread). */
    public static void clear() {
        if (Thread.currentThread() != renderThread && renderThread != null) {
            pendingClear = true;
            return;
        }
        for (Entry e : entries.values()) e.freeLists();
        entries.clear();
        classes.clear();
        lists = 0;
        bytes = 0;
        pendingClear = false;
    }

    private static volatile boolean pendingClear;

    public static int lists() { return lists; }

    public static int models() { return entries.size(); }

    /** Each frame (render thread, end of the frame). */
    public static void frame() {
        Minecraft mc = Minecraft.getMinecraft();
        if (renderThread == null) renderThread = Thread.currentThread();
        if (!ofLooked) lookAtOptiFine();
        boolean on = Modules.optimize.enabled && Modules.optItemCache.get();
        if (pendingClear || (!on && !entries.isEmpty()) || mc.theWorld != world) {
            world = mc.theWorld;
            clear();
        }
        if (!on) return;
        boolean was = shaders, wasMulti = multiTexture;
        try {
            shaders = ofBlind || (ofShaders != null && (Boolean) ofShaders.invoke(null));
            customColors = ofCustomColors != null && (Boolean) ofCustomColors.invoke(null);
            // OptiFine "multi-texture" mode (Anisotropic Filtering 2x+ or Antialiasing on): items are sent with each
            // sprite's own texture coordinates and drawn sprite by sprite with that sprite's own texture bound, which
            // a plain replay of the bytes can't do: pass through while it is on
            multiTexture = ofBlind || (ofMultiTexture != null && (Boolean) ofMultiTexture.invoke(null));
            triangles = shaders && ofTriangles != null && (Boolean) ofTriangles.invoke(null);
        } catch (Throwable t) {
            shaders = multiTexture = true;   // can't tell: stay out of the way
        }
        // OptiFine rewrites the quads' vertex data when shaders or multi-texture go on or off: start again
        if (was != shaders || wasMulti != multiTexture) clear();
    }

    /** One texture for all items (not the multi-texture mode, where every sprite is a texture with its own filter). */
    static boolean oneTexture() {
        return ofLooked && !multiTexture && !ofBlind && !suspend;
    }

    private static void lookAtOptiFine() {
        ofLooked = true;
        ClassLoader cl = ItemCache.class.getClassLoader();
        try {
            Class<?> c = Class.forName("Config", false, cl);
            ofShaders = c.getMethod("isShaders");
            ofCustomColors = c.getMethod("isCustomColors");
        } catch (Throwable ignored) {
            ofShaders = ofCustomColors = null;   // no OptiFine
        }
        if (ofShaders != null) {
            try {
                ofMultiTexture = Class.forName("Config", false, cl).getMethod("isMultiTexture");
            } catch (Throwable t) {
                ofBlind = true;   // an OptiFine without it: can't tell how it draws items, so never cache
            }
            try {
                ofTriangles = Class.forName("Config", false, cl).getMethod("isQuadsToTriangles");
            } catch (Throwable t) {
                ofTriangles = null;
            }
        }
        try {
            Method m = Class.forName("net.optifine.CustomColors", false, cl).getMethod("getColorFromItemStack", ItemStack.class, int.class, int.class);
            ofItemColor = java.lang.invoke.MethodHandles.publicLookup().unreflect(m);
        } catch (Throwable ignored) {
            ofItemColor = null;   // tinted items then go the normal way while Custom Colors is on
        }
        try {
            Field a = RenderItem.class.getDeclaredField("renderModelEmissive");
            Field b = RenderItem.class.getDeclaredField("renderModelHasEmissive");
            a.setAccessible(true);
            b.setAccessible(true);
            ofEmissivePass = a;
            ofHasEmissive = b;
        } catch (Throwable ignored) {
            ofEmissivePass = ofHasEmissive = null;
        }
        LOG.info("item cache: OptiFine " + (ofShaders != null ? "found" : "not found") + ", emissive hook " + (ofEmissivePass != null)
                + ", custom colours " + (ofItemColor != null));
    }

    private static void count(String why) {
        Integer n = refused.get(why);
        refused.put(why, n == null ? 1 : n + 1);
    }

    /** One line for checks. */
    public static String stats() {
        return "hits=" + hits + " made=" + made + " passed=" + passed + " (state " + passedState + ", class " + passedClass + ", refused " + passedRefused + ", tint " + passedTint + ") kept=" + lists + " bytes=" + bytes + " models=" + entries.size()
                + " shaders=" + shaders + " multiTexture=" + multiTexture + " customColors=" + customColors + " refused=" + refused;
    }

    // ------------------------------------------------------------------ data

    /** The seven quad lists of a model, compared by identity. */
    private static final class Key {
        @SuppressWarnings("unchecked")
        final List<BakedQuad>[] l = new List[7];
        int h;

        void hash() {
            int x = 1;
            for (List<BakedQuad> q : l) x = x * 31 + System.identityHashCode(q);
            h = x;
        }

        @Override
        public int hashCode() { return h; }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Key)) return false;
            Key k = (Key) o;
            if (k.h != h) return false;
            for (int i = 0; i < 7; i++) if (k.l[i] != l[i]) return false;
            return true;
        }
    }

    private static final class Entry {
        Key key;
        BakedQuad[] quads;
        int[] tintIdx;
        String refuse;
        boolean seen;
        int n, next;
        final int[] colors = new int[MAX_VARIANTS];
        final int[][] tints = new int[MAX_VARIANTS][];
        final ByteBuffer[] bufs = new ByteBuffer[MAX_VARIANTS];
        final int[] counts = new int[MAX_VARIANTS];
        /** The same bytes in a buffer on the graphics card (0 = none). */
        final int[] vbos = new int[MAX_VARIANTS];
        final VertexFormat[] formats = new VertexFormat[MAX_VARIANTS];

        /** The lists still hold the same quads, in the same order. */
        boolean same(List<BakedQuad>[] l) {
            int at = 0;
            for (List<BakedQuad> q : l) {
                int s = q.size();
                if (at + s > quads.length) return false;
                for (int i = 0; i < s; i++) if (q.get(i) != quads[at++]) return false;
            }
            return at == quads.length;
        }

        /** The variant for this colour (-1 = none yet). */
        int find(int color, int[] t, int nt) {
            for (int i = 0; i < n; i++) {
                if (colors[i] != color) continue;
                int[] s = tints[i];
                if (s == null ? nt != 0 : s.length != nt) continue;
                boolean same = true;
                for (int j = 0; j < nt && same; j++) same = s[j] == t[j];
                if (same) return i;
            }
            return -1;
        }

        void add(int color, int[] t, ByteBuffer buf, int count, VertexFormat f) {
            int i;
            if (n < MAX_VARIANTS) i = n++;
            else {   // full: the oldest variant goes
                i = next;
                next = (next + 1) % MAX_VARIANTS;
                bytes -= bufs[i].capacity();
                dropStored(vbos, i);
                lists--;
            }
            colors[i] = color;
            tints[i] = t;
            bufs[i] = buf;
            vbos[i] = store(buf);
            counts[i] = count;
            formats[i] = f;
        }

        void freeLists() {
            for (int i = 0; i < n; i++) {
                bytes -= bufs[i].capacity();
                dropStored(vbos, i);
                bufs[i] = null;
                tints[i] = null;
            }
            lists -= n;
            n = 0;
            next = 0;
        }
    }
}
