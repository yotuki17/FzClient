package dev.fzkc.fzhud.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Same switch as FontPages ("文字や大きな画像を先に用意する"). The game reads a picture from the resource pack at the
 * moment it is drawn for the first time. Nobody notices that with small pictures, but packs have them at 1800x1800
 * (inventory, chest) or 2560x2560 (paintings), and then it is a pause of 0.1 to 0.2 s. Here a thread in the background
 * reads the big ones among the pictures that show up while playing, and the game's thread hands them to the graphics
 * card in small pieces, a piece per tick. Then the picture is in the texture manager as if it had been drawn already.
 * The pixels and settings are the same. Small pictures, and whatever is not ready yet, are loaded by the game as always.
 */
public final class BigPictures {
    private BigPictures() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-BigPictures");
    private static final int WAIT_TICKS = 40;
    /** In pixels: from this size on a picture is big (the game's own are 256x256 at most). */
    private static final int BIG = 128 * 1024;
    /** In pixels: how much goes to the graphics card in one tick (1 MB). */
    private static final int PIECE = 256 * 1024;

    /** What shows up while playing, the most likely first (under textures/, without .png). */
    static final String[] LIST = {
            "gui/container/inventory", "gui/container/generic_54", "particle/particles",
            "painting/paintings_kristoffer_zetterstrand", "gui/icons", "gui/widgets",
            "gui/container/crafting_table", "gui/container/furnace", "gui/container/enchanting_table",
            "gui/container/anvil", "gui/container/brewing_stand", "gui/container/hopper", "gui/container/dispenser",
            "gui/container/horse", "gui/container/beacon", "gui/container/villager", "gui/container/stats_icons",
            "gui/container/creative_inventory/tabs", "gui/container/creative_inventory/tab_items",
            "gui/container/creative_inventory/tab_item_search", "gui/container/creative_inventory/tab_inventory",
            "gui/book", "gui/achievement/achievement_background", "gui/demo_background", "gui/options_background",
            "map/map_background", "map/map_icons",
            "environment/clouds", "environment/rain", "environment/snow", "environment/sun", "environment/moon_phases",
            "environment/end_sky", "misc/enchanted_item_glint", "misc/underwater", "misc/pumpkinblur", "misc/vignette",
            "misc/shadow",
            "models/armor/leather_layer_1", "models/armor/leather_layer_2", "models/armor/leather_layer_1_overlay",
            "models/armor/leather_layer_2_overlay", "models/armor/chainmail_layer_1", "models/armor/chainmail_layer_2",
            "models/armor/iron_layer_1", "models/armor/iron_layer_2", "models/armor/gold_layer_1",
            "models/armor/gold_layer_2", "models/armor/diamond_layer_1", "models/armor/diamond_layer_2",
            "entity/steve", "entity/alex", "entity/arrow", "entity/sign", "entity/banner_base",
            "entity/chest/normal", "entity/chest/normal_double", "entity/chest/ender", "entity/chest/trapped",
            "entity/chest/trapped_double", "entity/enchanting_table_book", "entity/beacon_beam",
            "entity/experience_orb", "entity/boat", "entity/minecart", "entity/lead_knot", "entity/armorstand/wood",
            "entity/creeper/creeper", "entity/zombie/zombie", "entity/zombie/zombie_villager", "entity/zombie_pigman",
            "entity/skeleton/skeleton", "entity/skeleton/wither_skeleton", "entity/spider/spider",
            "entity/spider/cave_spider", "entity/spider_eyes", "entity/enderman/enderman",
            "entity/enderman/enderman_eyes", "entity/blaze", "entity/ghast/ghast", "entity/slime/slime",
            "entity/slime/magmacube", "entity/witch", "entity/guardian", "entity/iron_golem", "entity/snowman",
            "entity/silverfish", "entity/squid", "entity/bat", "entity/chicken", "entity/pig/pig", "entity/cow/cow",
            "entity/cow/mooshroom", "entity/sheep/sheep", "entity/sheep/sheep_fur", "entity/villager/villager",
            "entity/wolf/wolf", "entity/wolf/wolf_tame", "entity/rabbit/brown", "entity/rabbit/white",
            "entity/wither/wither", "entity/wither/wither_invulnerable", "entity/enderdragon/dragon",
            "entity/enderdragon/dragon_eyes", "entity/endercrystal/endercrystal", "entity/end_portal"};

    private static volatile int generation;
    private static int waited;
    private static boolean started;
    /** Read, and now on its way to the graphics card (set by the thread, cleared by the game's thread). */
    private static volatile Job job;
    /** For the test: the thread is done, how many pictures it brought in, the longest time a tick needed for a piece. */
    static volatile boolean finished;
    static volatile int brought;
    static long longestNs;

    private static final class Job {
        final ResourceLocation at;
        final FontPages.Page page;
        final int gen;
        Big texture;
        int row;

        Job(ResourceLocation at, FontPages.Page page, int gen) {
            this.at = at;
            this.page = page;
            this.gen = gen;
        }
    }

    /** The texture manager's pictures (mixin/MixinTextureManager). */
    public interface Textures {
        Map<ResourceLocation, ITextureObject> fzhud$pictures();
    }

    /** The game's own kind of texture, except that its first loading has happened already. */
    static final class Big extends SimpleTexture {
        private boolean here;
        /** Somebody wanted to draw it (every bind asks for the number). */
        private boolean drawn;

        Big(ResourceLocation at) { super(at); }

        @Override
        public int getGlTextureId() {
            drawn = true;
            return super.getGlTextureId();
        }

        @Override
        public void loadTexture(IResourceManager manager) throws IOException {
            if (here) here = false;
            else super.loadTexture(manager);   // after a resource reload: like any other
        }
    }

    /**
     * The resource packs are about to change (game's thread). The game loads every picture again that it knows, one
     * after another: so those that nobody has drawn are taken out first, or a reload would take longer than without this
     * class. They are read ahead again afterwards.
     */
    public static void beforeReload() {
        TextureManager textures = Minecraft.getMinecraft().getTextureManager();
        if (!(textures instanceof Textures)) return;   // (null: the game is still starting)
        for (Iterator<ITextureObject> i = ((Textures) textures).fzhud$pictures().values().iterator(); i.hasNext(); ) {
            ITextureObject t = i.next();
            if (!(t instanceof Big) || ((Big) t).drawn) continue;
            ((Big) t).deleteGlTexture();
            i.remove();
        }
    }

    /** The resource packs changed (game's thread): what is on its way is of the old ones. */
    static synchronized void reload() {
        generation++;
        drop();
        waited = brought = 0;
        started = finished = false;
    }

    /** Every client tick. Starts reading two seconds after the last resource reload. */
    static void tick(Minecraft mc, boolean on) {
        Job j = job;
        if (j != null) {
            long t = System.nanoTime();
            if (on && j.gen == generation) send(mc, j);
            else drop();
            longestNs = Math.max(longestNs, System.nanoTime() - t);
            return;
        }
        if (!on || started || ++waited < WAIT_TICKS) return;
        started = true;
        final List<ResourceLocation> todo = new ArrayList<ResourceLocation>();
        for (String name : LIST) {
            ResourceLocation at = new ResourceLocation("textures/" + name + ".png");
            if (mc.getTextureManager().getTexture(at) == null) todo.add(at);
        }
        final IResourceManager manager = mc.getResourceManager();
        final int gen = generation;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() { readAll(manager, todo, gen); }
        }, "FzClient-BigPictures");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void readAll(IResourceManager manager, List<ResourceLocation> todo, int gen) {
        // a pack with glowing parts: OptiFine looks for a second picture while it loads one, so all is left to it
        if (FontPages.there(manager, new ResourceLocation("optifine/emissive.properties"))) todo.clear();
        for (ResourceLocation at : todo) {
            try {
                if (gen != generation) return;
                if (!big(manager, at) || FontPages.hasSides(manager, at)) continue;
                FontPages.Page p = FontPages.read(manager, at, false);
                synchronized (BigPictures.class) {
                    if (gen != generation) return;   // the packs changed while it was read
                    job = new Job(at, p, gen);
                }
                while (job != null && gen == generation) Thread.sleep(10);   // one at a time: they are big in memory too
            } catch (Throwable missingOrOdd) {
                // no such picture in the packs, or one the game itself has to deal with
            }
        }
        if (gen == generation) finished = true;
    }

    /** Looks at the first bytes only. */
    private static boolean big(IResourceManager manager, ResourceLocation at) throws IOException {
        DataInputStream in = new DataInputStream(manager.getResource(at).getInputStream());
        try {
            if (in.readLong() != 0x89504E470D0A1A0AL) return false;
            in.readInt();
            if (in.readInt() != 0x49484452) return false;   // IHDR
            long w = in.readInt(), h = in.readInt();
            return w > 0 && h > 0 && w * h >= BIG;
        } finally {
            in.close();
        }
    }

    /** One more piece to the graphics card. */
    private static void send(Minecraft mc, Job j) {
        TextureManager textures = mc.getTextureManager();
        try {
            if (textures.getTexture(j.at) != null) {   // the game needed it before it was ready
                drop();
                return;
            }
            FontPages.Page p = j.page;
            if (j.texture == null) {
                j.texture = new Big(j.at);
                TextureUtil.allocateTexture(j.texture.getGlTextureId(), p.w, p.h);
            }
            int rows = Math.min(Math.max(1, PIECE / p.w), p.h - j.row);
            GlStateManager.bindTexture(j.texture.getGlTextureId());
            TextureUtil.uploadTextureMipmap(new int[][]{Arrays.copyOfRange(p.pixels, j.row * p.w, (j.row + rows) * p.w)},
                    p.w, rows, 0, j.row, p.blur, p.clamp);
            j.row += rows;
            if (j.row < p.h) return;
            if (FontCache.shaderPackOn() && !FontPages.flatSides(j.texture, j.at)) {
                drop();
                return;
            }
            j.texture.here = true;
            Big done = j.texture;
            j.texture = null;   // it is the texture manager's from here on
            textures.loadTexture(j.at, done);
            done.drawn = false;
            brought++;
            job = null;
        } catch (Throwable t) {
            LOG.warn("left to the game: {}", j.at, t);
            drop();
        }
    }

    private static void drop() {
        Job j = job;
        job = null;
        if (j != null && j.texture != null) j.texture.deleteGlTexture();
    }
}
