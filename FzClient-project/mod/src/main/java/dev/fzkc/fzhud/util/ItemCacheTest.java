package dev.fzkc.fzhud.util;

import com.mojang.authlib.GameProfile;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.feature.ItemCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.RenderItem;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityItemFrame;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityFishHook;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Dev check (-Dfzclient.uitest=itemcache): the item vertex cache (ItemCache) must draw exactly what the game
 * draws without it. A fixed scene with every kind of item drawing (held by players: blocking sword, pulled bow, cast
 * fishing rod; on armour stands, in item frames, dropped on the ground with and without Item Physics, a GUI grid with
 * counts / durability bars / glint, tinted items, built-in models, compass / clock / map), then, inside ONE frame
 * with Minecraft's clock held still, the world + grid is drawn several times: cache off, on (first sight), on (list
 * kept), on (from the buffers), off again. The pictures are compared pixel by pixel (the second "off" is the noise
 * floor) and the GL errors after every pass are counted. Also: lights changed with old lists (night, gamma 0), lists
 * after F3+T, the compass still turning with the cache on.
 * Results: "itemcache set ..." / "itemcache RESULT ..." lines in the log, pictures screenshots/ic_*.png.
 */
public final class ItemCacheTest {
    private ItemCacheTest() {}

    /** Read by MixinTestClock (only applied in this check). */
    public static volatile long frozenTime = Long.MIN_VALUE;

    private static final Logger LOG = LogManager.getLogger("FzClient-ItemCacheTest");
    private static BlockPos c;
    private static final List<EntityOtherPlayerMP> players = new ArrayList<EntityOtherPlayerMP>();
    private static final List<ItemStack> grid = new ArrayList<ItemStack>();
    private static int nextId = -3000, compassCell = -1, clockCell = -1;
    private static String pending;
    private static boolean clearFirst;
    private static int fails, sets;
    private static float yaw = 0;
    private static ByteBuffer lastCompass;
    private static int lastW, lastH;
    private static final List<String> summary = new ArrayList<String>();

    // ------------------------------------------------------------------ ticks

    public static void tick(Minecraft mc, int w) {
        final MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;
        if (w == 20) setup(mc, server);
        if (mc.currentScreen != null && w > 20) mc.displayGuiScreen(null);
        if (c == null) return;
        if (w == 60) spawn(mc);
        pose(mc);
        if (w == 200) { Modules.itemPhysics.enabled = false; run("day_physicsoff", true); }
        if (w == 215) { Modules.itemPhysics.enabled = true; run("day_physicson", false); }
        if (w == 230) {
            // darker: night and gamma 0 (the lists made in daylight must still draw right)
            server.addScheduledTask(() -> server.worldServers[0].setWorldTime(18000));
            mc.gameSettings.gammaSetting = 0f;
        }
        if (w == 260) run("night_oldlists", false);
        if (w == 270) {
            int before = ItemCache.lists();
            mc.refreshResources();   // F3+T
            LOG.info("itemcache reload: lists before=" + before + " after=" + ItemCache.lists() + " models after=" + ItemCache.models());
            if (ItemCache.lists() != 0) { fails++; summary.add("FAIL lists left after reload: " + ItemCache.lists()); }
        }
        if (w == 300) run("after_reload", false);
        if (w == 310) yaw = 90;   // the compass needle must follow (animated texture, never cached)
        if (w == 330) run("turned", false);
        if (w == 338) Modules.optItemCache.value = false;   // turned off: everything kept must be dropped
        if (w == 342) {
            LOG.info("itemcache setting off: kept=" + ItemCache.lists() + " models=" + ItemCache.models());
            if (ItemCache.lists() != 0 || ItemCache.models() != 0) { fails++; summary.add("FAIL copies left with the setting off"); }
            Modules.optItemCache.value = true;
        }
        if (w == 345) {
            LOG.info("itemcache stats " + ItemCache.stats());
            for (String s : summary) LOG.info("itemcache summary " + s);
            LOG.info("itemcache RESULT " + (fails == 0 ? "PASS" : "FAIL") + " sets=" + sets + " fails=" + fails);
            mc.shutdown();
        }
    }

    /** (mode itemshader) A shader pack switched on, off and on again while enchanted items are in view: must not crash. */
    public static void shaderTick(Minecraft mc, int w) {
        final MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;
        if (w == 20) setup(mc, server);
        if (mc.currentScreen != null && w > 20) mc.displayGuiScreen(null);
        if (c == null) return;
        if (w == 60) spawn(mc);
        pose(mc);
        if (w == 140 || w == 260) pack("BSL_v10.1.1_Hypixel.zip");
        if (w == 200) pack("OFF");
        if (w == 190 || w == 250 || w == 320) {
            boolean on = dev.fzkc.fzhud.util.FontCache.shaderPackOn();
            if (on != (w != 250)) fails++;
            LOG.info("itemshader " + (on == (w != 250) ? "PASS" : "FAIL") + " still drawing, shader pack " + (on ? "on" : "off") + ", " + ItemCache.stats());
        }
        if (w == 325) {
            LOG.info("itemshader done fails=" + fails);
            mc.shutdown();
        }
    }

    private static void pack(String name) {
        try {   // what a click on a pack in OptiFine's list does
            Class<?> s = Class.forName("net.optifine.shaders.Shaders");
            s.getMethod("setShaderPack", String.class).invoke(null, name);
            s.getMethod("uninit").invoke(null);
        } catch (Exception e) {
            fails++;
            LOG.info("itemshader FAIL " + e);
        }
    }

    private static void run(String name, boolean clear) {
        pending = name;
        clearFirst = clear;
    }

    private static void setup(Minecraft mc, final MinecraftServer server) {
        Modules.motionBlur.enabled = false;   // blends earlier frames in
        Modules.optBgFps.value = false;
        Modules.borderless.enabled = false;
        Modules.fullbright.enabled = false;
        Modules.timeChanger.enabled = false;
        Modules.optimize.enabled = true;
        Modules.optItemCache.value = true;
        mc.gameSettings.gammaSetting = 1f;
        mc.gameSettings.viewBobbing = false;
        mc.gameSettings.renderDistanceChunks = 4;
        mc.gameSettings.thirdPersonView = 0;
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.hideGUI = false;
        mc.gameSettings.fovSetting = 70f;
        mc.renderGlobal.loadRenderers();
        final String name = mc.thePlayer.getName();
        server.addScheduledTask(() -> {
            EntityPlayerMP p = server.getConfigurationManager().getPlayerByUsername(name);
            if (p == null) return;
            World world = p.worldObj;
            BlockPos s = world.getSpawnPoint();
            BlockPos cc = new BlockPos(s.getX(), 150, s.getZ());
            build(world, cc);
            world.setWorldTime(6000);
            world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            world.getWorldInfo().setRaining(false);
            p.setGameType(net.minecraft.world.WorldSettings.GameType.CREATIVE);
            p.capabilities.isFlying = true;
            p.sendPlayerAbilities();
            p.inventory.mainInventory[0] = citSword();
            p.inventory.currentItem = 0;
            p.inventoryContainer.detectAndSendChanges();
            p.setPositionAndUpdate(cc.getX() + 0.5, cc.getY() + 1.6, cc.getZ() - 3.5);
            c = cc;
        });
    }

    private static void build(World w, BlockPos c) {
        int cx = c.getX(), cy = c.getY(), cz = c.getZ();
        for (int x = -14; x <= 14; x++) for (int z = -10; z <= 14; z++) for (int y = 0; y <= 10; y++) w.setBlockState(new BlockPos(cx + x, cy + y, cz + z), Blocks.air.getDefaultState(), 2);
        for (int x = -14; x <= 14; x++) for (int z = -10; z <= 14; z++) w.setBlockState(new BlockPos(cx + x, cy, cz + z), Blocks.stone.getDefaultState(), 2);
        // the back wall for the item frames
        for (int x = -9; x <= 9; x++) for (int y = 1; y <= 6; y++) w.setBlockState(new BlockPos(cx + x, cy + y, cz + 8), Blocks.planks.getDefaultState(), 2);
        w.setBlockState(new BlockPos(cx + 9, cy + 1, cz + 3), Blocks.wool.getStateFromMeta(14), 2);   // red wool: shows whether the test pack's emissive texture works at all
        // a dark corner on the left: roof and side walls (the same items in shade)
        for (int x = -9; x <= -5; x++) for (int z = 2; z <= 7; z++) w.setBlockState(new BlockPos(cx + x, cy + 4, cz + z), Blocks.stone.getDefaultState(), 2);
        for (int z = 2; z <= 7; z++) for (int y = 1; y <= 3; y++) {
            w.setBlockState(new BlockPos(cx - 10, cy + y, cz + z), Blocks.stone.getDefaultState(), 2);
            w.setBlockState(new BlockPos(cx - 4, cy + y, cz + z), Blocks.stone.getDefaultState(), 2);
        }
    }

    // ------------------------------------------------------------------ stacks

    private static ItemStack citSword() {
        ItemStack s = new ItemStack(Items.diamond_sword);
        s.addEnchantment(Enchantment.sharpness, 2);
        s.setStackDisplayName("fzcit");   // the test resource pack gives it another texture (OptiFine CIT)
        return s;
    }

    private static ItemStack ench(ItemStack s, Enchantment e) { s.addEnchantment(e, 1); return s; }

    private static ItemStack leather(net.minecraft.item.Item item, int color) {
        ItemStack s = new ItemStack(item);
        if (color >= 0) ((ItemArmor) item).setColor(s, color);
        return s;
    }

    private static ItemStack firework() {
        ItemStack s = new ItemStack(Items.firework_charge);
        NBTTagCompound ex = new NBTTagCompound();
        ex.setIntArray("Colors", new int[]{0xE0402A});
        s.setTagInfo("Explosion", ex);
        return s;
    }

    private static List<ItemStack> stacks() {
        List<ItemStack> l = new ArrayList<ItemStack>();
        l.add(citSword());
        ItemStack worn = new ItemStack(Items.diamond_sword);
        worn.setItemDamage(900);
        l.add(worn);
        l.add(new ItemStack(Blocks.wool, 64, 14));
        l.add(new ItemStack(Items.potionitem, 1, 8197));
        l.add(new ItemStack(Items.potionitem, 3, 16420));
        l.add(new ItemStack(Items.spawn_egg, 1, 50));
        l.add(leather(Items.leather_chestplate, 0x3366CC));
        l.add(leather(Items.leather_helmet, -1));
        l.add(new ItemStack(Blocks.grass));
        l.add(new ItemStack(Blocks.leaves, 1, 0));
        compassCell = l.size();
        l.add(new ItemStack(Items.compass));
        clockCell = l.size();
        l.add(new ItemStack(Items.clock));
        l.add(new ItemStack(Items.filled_map, 1, 0));
        l.add(new ItemStack(Items.skull, 1, 3));
        l.add(new ItemStack(Items.banner, 1, 1));
        l.add(new ItemStack(Blocks.chest));
        l.add(new ItemStack(Items.bow));
        l.add(new ItemStack(Items.fishing_rod));
        l.add(new ItemStack(Items.gold_ingot, 5));
        l.add(ench(new ItemStack(Items.book), Enchantment.protection));
        l.add(new ItemStack(Items.golden_apple, 1, 1));
        l.add(ench(new ItemStack(Items.bow), Enchantment.power));
        l.add(new ItemStack(Items.iron_sword));
        l.add(new ItemStack(Blocks.stone, 12));
        l.add(new ItemStack(Blocks.glass_pane));
        l.add(new ItemStack(Blocks.torch));
        l.add(new ItemStack(Blocks.tallgrass, 1, 1));
        l.add(new ItemStack(Blocks.waterlily));
        l.add(firework());
        l.add(new ItemStack(Blocks.ender_chest));
        l.add(leather(Items.leather_boots, 0xAA2299));
        l.add(new ItemStack(Items.ender_pearl, 16));
        l.add(new ItemStack(Blocks.stained_glass, 1, 3));
        l.add(new ItemStack(Items.diamond, 2));
        l.add(ench(new ItemStack(Items.diamond_chestplate), Enchantment.protection));
        l.add(new ItemStack(Blocks.redstone_torch));
        return l;
    }

    // ------------------------------------------------------------------ entities

    private static void spawn(Minecraft mc) {
        grid.clear();
        grid.addAll(stacks());
        World w = mc.theWorld;
        int cx = c.getX(), cy = c.getY(), cz = c.getZ();
        // item frames on the wall
        List<ItemStack> framed = new ArrayList<ItemStack>();
        framed.add(citSword());
        framed.add(new ItemStack(Items.compass));
        framed.add(new ItemStack(Items.filled_map, 1, 0));
        framed.add(new ItemStack(Items.potionitem, 1, 8197));
        framed.add(new ItemStack(Items.clock));
        framed.add(new ItemStack(Items.banner, 1, 4));
        framed.add(new ItemStack(Items.skull, 1, 1));
        framed.add(leather(Items.leather_chestplate, 0x33AA44));
        framed.add(new ItemStack(Items.gold_ingot));
        framed.add(new ItemStack(Blocks.wool, 1, 3));
        framed.add(new ItemStack(Blocks.grass));
        framed.add(ench(new ItemStack(Items.bow), Enchantment.power));
        for (int i = 0; i < framed.size(); i++) {
            int x = cx - 6 + (i % 6) * 2 + (i / 6), y = cy + 2 + (i / 6) * 2;
            EntityItemFrame f = new EntityItemFrame(w, new BlockPos(x, y, cz + 7), EnumFacing.NORTH);
            f.setDisplayedItem(framed.get(i));
            add(mc, f);
        }
        // dropped items in a row (and some in the dark corner)
        List<ItemStack> dropped = stacks();
        for (int i = 0; i < dropped.size(); i++) {
            double x = cx - 7.5 + (i % 12) * 1.3, z = cz + 1.5 + (i / 12) * 1.1;
            EntityItem e = new EntityItem(w, x, cy + 1.2, z, dropped.get(i));
            e.setPickupDelay(32767);
            e.motionX = e.motionY = e.motionZ = 0;
            add(mc, e);
        }
        for (int i = 0; i < 4; i++) {
            EntityItem e = new EntityItem(w, cx - 8.5 + i, cy + 1.2, cz + 5.5, i % 2 == 0 ? citSword() : new ItemStack(Items.gold_ingot, 5));
            e.setPickupDelay(32767);
            e.motionX = e.motionY = e.motionZ = 0;
            add(mc, e);
        }
        // armour stands with things in hand and on the head
        stand(mc, cx - 7.5, cy + 1, cz + 4.5, citSword(), new ItemStack(Blocks.wool, 1, 5));
        stand(mc, cx + 7.5, cy + 1, cz + 4.5, ench(new ItemStack(Items.bow), Enchantment.power), new ItemStack(Blocks.pumpkin));
        stand(mc, cx + 5.5, cy + 1, cz + 6.0, new ItemStack(Items.potionitem, 1, 8197), new ItemStack(Items.skull, 1, 0));
        // players: blocking sword (lit and in the dark corner), pulled bow, cast fishing rod, tinted things in hand
        player(mc, 0, cx - 2.5, cz + 5.0, citSword(), true);
        player(mc, 1, cx - 0.5, cz + 5.0, ench(new ItemStack(Items.bow), Enchantment.power), true);
        EntityOtherPlayerMP fisher = player(mc, 2, cx + 1.5, cz + 5.0, new ItemStack(Items.fishing_rod), false);
        new EntityFishHook(w, fisher.posX, fisher.posY + 1, fisher.posZ - 2, fisher);   // sets fisher.fishEntity: the cast rod model
        player(mc, 3, cx - 7.0, cz + 6.0, citSword(), true);
        player(mc, 4, cx + 3.5, cz + 5.0, leather(Items.leather_chestplate, 0x3366CC), false);
        player(mc, 5, cx + 5.0, cz + 3.0, new ItemStack(Items.compass), false);
        LOG.info("itemcache scene spawned: grid " + grid.size() + ", frames " + framed.size() + ", dropped " + (dropped.size() + 4) + ", players " + players.size());
    }

    private static void stand(Minecraft mc, double x, double y, double z, ItemStack hand, ItemStack head) {
        EntityArmorStand a = new EntityArmorStand(mc.theWorld, x, y, z);
        NBTTagCompound t = new NBTTagCompound();
        a.writeEntityToNBT(t);
        t.setBoolean("ShowArms", true);
        t.setBoolean("NoGravity", true);
        a.readEntityFromNBT(t);
        a.setCurrentItemOrArmor(0, hand);
        a.setCurrentItemOrArmor(4, head);
        a.rotationYaw = a.prevRotationYaw = 180;
        a.renderYawOffset = a.prevRenderYawOffset = 180;
        a.setPosition(x, y, z);
        add(mc, a);
    }

    private static EntityOtherPlayerMP player(Minecraft mc, int i, double x, double z, ItemStack held, boolean using) {
        GameProfile gp = new GameProfile(UUID.nameUUIDFromBytes(("ictest" + i).getBytes()), "ItemTest" + i);
        EntityOtherPlayerMP p = new EntityOtherPlayerMP(mc.theWorld, gp);
        p.setPositionAndRotation(x, c.getY() + 1, z, 180, 0);
        p.setCurrentItemOrArmor(0, held);
        p.setEating(using);   // other players: "eating" = using the held item (blocking / pulling the bow)
        add(mc, p);
        players.add(p);
        return p;
    }

    private static void add(Minecraft mc, Entity e) { mc.theWorld.addEntityToWorld(nextId--, e); }

    /** Keeps the camera and the players still. */
    private static void pose(Minecraft mc) {
        if (mc.thePlayer != null) {
            mc.thePlayer.setPositionAndRotation(c.getX() + 0.5, c.getY() + 1.6, c.getZ() - 3.5, yaw, 12);
            mc.thePlayer.prevRotationYaw = mc.thePlayer.rotationYaw = yaw;
            mc.thePlayer.prevRotationPitch = mc.thePlayer.rotationPitch = 12;
            mc.thePlayer.rotationYawHead = mc.thePlayer.prevRotationYawHead = yaw;
            mc.thePlayer.renderArmYaw = mc.thePlayer.prevRenderArmYaw = yaw;
            mc.thePlayer.renderArmPitch = mc.thePlayer.prevRenderArmPitch = 12;
            mc.thePlayer.motionX = mc.thePlayer.motionY = mc.thePlayer.motionZ = 0;
            mc.thePlayer.inventory.currentItem = 0;
        }
        for (EntityOtherPlayerMP p : players) {
            p.rotationYaw = p.prevRotationYaw = 180;
            p.rotationYawHead = p.prevRotationYawHead = 180;
            p.renderYawOffset = p.prevRenderYawOffset = 180;
            p.limbSwing = p.limbSwingAmount = p.prevLimbSwingAmount = 0;
        }
    }

    // ------------------------------------------------------------------ the compared frame

    /** RenderTickEvent: the sets run at the end of a frame (the frame's own picture is drawn over). */
    public static void frame(TickEvent.RenderTickEvent ev) {
        if (ev.phase != TickEvent.Phase.END || pending == null) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null) return;
        String name = pending;
        pending = null;
        sets++;
        if (clearFirst) ItemCache.clear();
        float pt = ev.renderTickTime;
        int w = mc.displayWidth, h = mc.displayHeight;
        int before = errors();
        long hits0 = ItemCache.hits, made0 = ItemCache.made;
        frozenTime = Minecraft.getSystemTime();
        ByteBuffer off;
        ByteBuffer[] on = new ByteBuffer[3];
        int[] err = new int[5];
        long[] hits = new long[5], made = new long[5];
        ByteBuffer off2;
        try {
            off = pass(mc, pt, false);
            err[0] = errors();
            for (int i = 0; i < 3; i++) {
                long hb = ItemCache.hits, mb = ItemCache.made;
                on[i] = pass(mc, pt, true);
                err[i + 1] = errors();
                hits[i + 1] = ItemCache.hits - hb;
                made[i + 1] = ItemCache.made - mb;
                if (i == 2) shot(mc, "ic_" + name + "_on");
            }
            off2 = pass(mc, pt, false);
            err[4] = errors();
            shot(mc, "ic_" + name + "_off");
        } finally {
            frozenTime = Long.MIN_VALUE;
            ItemCache.suspend = false;
        }
        String noise = compare(name, "off2", off, off2, w, h);
        StringBuilder sb = new StringBuilder("itemcache set " + name + " (" + w + "x" + h + ", physics " + Modules.itemPhysics.enabled + ")");
        sb.append(" | noise off/off2: ").append(noise);
        String[] what = {"on1(first sight)", "on2(list made)", "on3(from lists)"};
        for (int i = 0; i < 3; i++) {
            String r = compare(name, "on" + (i + 1), off, on[i], w, h);
            sb.append(" | ").append(what[i]).append(": ").append(r).append(" hits ").append(hits[i + 1]).append(" made ").append(made[i + 1]);
            if (!r.startsWith("same") && !r.contains("max diff 1,"))   // 1 of 255: the graphics card rounds light from its own buffers differently
                { fails++; summary.add("FAIL " + name + " " + what[i] + ": " + r); }
        }
        int glErr = err[0] + err[1] + err[2] + err[3] + err[4];
        sb.append(" | GL errors before ").append(before).append(", passes ").append(glErr);
        if (glErr != 0) { fails++; summary.add("FAIL " + name + " GL errors " + glErr); }
        if (hits[3] == 0) { fails++; summary.add("FAIL " + name + " nothing drawn from the cache"); }
        sb.append(" | ").append(ItemCache.stats());
        LOG.info(sb.toString());
        summary.add(name + ": " + (sb.indexOf("FAIL") >= 0 ? "" : "") + "on3 hits " + hits[3] + ", noise " + noise);

        // compass: with the cache on, after turning, its picture must have changed (not frozen)
        ByteBuffer comp = cell(mc, on[2], w, h, compassCell);
        if (lastCompass != null && "turned".equals(name)) {
            boolean changed = !comp.equals(lastCompass);
            LOG.info("itemcache compass after turning: " + (changed ? "changed (animates)" : "SAME (frozen?)"));
            summary.add("compass animates with the cache on: " + changed);
            if (!changed) fails++;
        }
        lastCompass = comp;
        lastW = w;
        lastH = h;
    }

    private static ByteBuffer pass(Minecraft mc, float pt, boolean cacheOn) {
        ItemCache.suspend = !cacheOn;
        mc.getFramebuffer().bindFramebuffer(true);
        mc.entityRenderer.renderWorld(pt, System.nanoTime() + 20_000_000L);
        mc.entityRenderer.setupOverlayRendering();
        drawGrid(mc);
        int w = mc.displayWidth, h = mc.displayHeight;
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glReadPixels(0, 0, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        ItemCache.suspend = false;
        return buf;
    }

    private static final int CELL = 18, COLS = 12;

    private static int gridScale(Minecraft mc) { return 2; }

    private static void drawGrid(Minecraft mc) {
        RenderItem ri = mc.getRenderItem();
        GlStateManager.clear(GL11.GL_DEPTH_BUFFER_BIT);
        GlStateManager.pushMatrix();
        GlStateManager.scale(gridScale(mc), gridScale(mc), 1);
        RenderHelper.enableGUIStandardItemLighting();
        GlStateManager.enableRescaleNormal();
        for (int i = 0; i < grid.size(); i++) {
            int x = 4 + (i % COLS) * CELL, y = 4 + (i / COLS) * CELL;
            ri.renderItemAndEffectIntoGUI(grid.get(i), x, y);
            ri.renderItemOverlays(mc.fontRendererObj, grid.get(i), x, y);
        }
        RenderHelper.disableStandardItemLighting();
        GlStateManager.disableRescaleNormal();
        GlStateManager.popMatrix();
    }

    /** The pixels of one grid cell (to see the compass turn). */
    private static ByteBuffer cell(Minecraft mc, ByteBuffer img, int w, int h, int idx) {
        int f = new ScaledResolution(mc).getScaleFactor() * gridScale(mc);
        int x0 = (4 + (idx % COLS) * CELL) * f, y0 = (4 + (idx / COLS) * CELL) * f, s = 16 * f;
        ByteBuffer out = ByteBuffer.allocate(s * s * 4);
        for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) {
            int gx = x0 + x, gy = h - 1 - (y0 + y);
            if (gx >= w || gy < 0) continue;
            int o = (gy * w + gx) * 4;
            for (int k = 0; k < 4; k++) out.put((y * s + x) * 4 + k, img.get(o + k));
        }
        return out;
    }

    private static String compare(String set, String what, ByteBuffer a, ByteBuffer b, int w, int h) {
        int n = 0, max = 0, minX = w, minY = h, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int o = (y * w + x) * 4, d = 0;
            for (int k = 0; k < 3; k++) d = Math.max(d, Math.abs((a.get(o + k) & 255) - (b.get(o + k) & 255)));
            if (d == 0) continue;
            n++;
            max = Math.max(max, d);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, h - 1 - y); maxY = Math.max(maxY, h - 1 - y);
        }
        if (n == 0) return "same (0 px)";
        saveDiff(set + "_" + what, a, b, w, h);
        return n + " px differ, max diff " + max + ", box x" + minX + "-" + maxX + " y" + minY + "-" + maxY;
    }

    private static void saveDiff(String name, ByteBuffer a, ByteBuffer b, int w, int h) {
        try {
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int o = (y * w + x) * 4, d = 0;
                for (int k = 0; k < 3; k++) d = Math.max(d, Math.abs((a.get(o + k) & 255) - (b.get(o + k) & 255)));
                int g = (a.get(o) & 255) / 4;
                img.setRGB(x, h - 1 - y, d == 0 ? (g << 16 | g << 8 | g) : 0xFF0000 | Math.min(255, d * 8) << 8);
            }
            File dir = new File(Minecraft.getMinecraft().mcDataDir, "screenshots");
            dir.mkdirs();
            ImageIO.write(img, "png", new File(dir, "ic_diff_" + name + ".png"));
        } catch (Throwable t) {
            LOG.warn("itemcache: diff picture not saved", t);
        }
    }

    private static int errors() {
        int n = 0;
        for (int e; (e = GL11.glGetError()) != 0 && n < 100; ) {
            n++;
            LOG.warn("itemcache GL error 0x" + Integer.toHexString(e));
        }
        return n;
    }

    private static void shot(Minecraft mc, String name) {
        net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
    }
}
