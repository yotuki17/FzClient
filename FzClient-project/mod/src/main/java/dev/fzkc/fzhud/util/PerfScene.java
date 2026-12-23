package dev.fzkc.fzhud.util;

import com.mojang.authlib.GameProfile;
import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.config.Module;
import net.minecraft.block.BlockBed;
import net.minecraft.block.BlockDirectional;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemStack;
import net.minecraft.scoreboard.IScoreObjectiveCriteria;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.World;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.management.Notification;
import javax.management.NotificationEmitter;
import javax.management.openmbean.CompositeData;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.util.*;

/**
 * Dev check (-Dfzclient.uitest=perfprof): a reproducible Bed Wars-like scene for frame-time measurements. A floating
 * island (clay / wool / chests / signs / beds) with 16 armoured "players" (client-side, with teams, name tags and tab
 * entries), a sidebar, generator holograms and dropped items; then phases with a fixed camera:
 *   static (scene only) / fight (swings, hurts, particles, TNT, explosions, chat spam) / tab (fight + tab list held) /
 *   pan (fight + the camera turning 360 degrees).
 * Each phase logs frames, average / median / 1% / 0.1% frame times, GC pauses and the main thread's allocations.
 * -Dfzclient.perfvar=<comma list>: def (all FzClient settings back to defaults), hudoff (all HUD elements off),
 * optoff (Optimization module off), noitemcache (only the item vertex cache off), perfon (Performance module on), perfcull (Performance on + occlusion culling),
 * alloff (every FzClient module off), cap240 / cap144 (frame limiter), prof (Minecraft profiler, section breakdown).
 * Nothing is saved: the settings changed here are only in memory.
 */
public final class PerfScene {
    private PerfScene() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-Perf");
    private static final String VAR = "," + System.getProperty("fzclient.perfvar", "") + ",";
    private static final boolean PROF = has("prof");
    private static final boolean SAMPLE = has("sample");
    private static Sampler sampler;
    private static final int PLAYERS = 16, ITEMS = 40;
    // phases (ticks since the world was joined)
    private static final int SETUP = 20, SPAWN = 120;
    private static final String[] NAMES = {"static", "fight", "tab", "pan"};
    private static final int[] FROM = {240, 560, 880, 1100};
    private static final int[] TO = {540, 860, 1080, 1420};
    private static final int END = 1440;

    private static boolean has(String v) { return VAR.contains("," + v + ","); }

    private static BlockPos center;
    private static final List<EntityOtherPlayerMP> players = new ArrayList<EntityOtherPlayerMP>();
    private static final List<EntityArmorStand> holos = new ArrayList<EntityArmorStand>();
    private static final List<double[]> holoPos = new ArrayList<double[]>();
    private static final List<EntityItem> items = new ArrayList<EntityItem>();
    private static int nextId = -1000;
    private static final Random rnd = new Random(1234);
    private static int phaseIdx = -1;
    private static int tickW;

    // per-phase numbers
    private static final List<Float> frames = new ArrayList<Float>();
    private static long last;
    private static long allocAt, gcCountAt, gcTimeAt, chunkUpdates;
    private static volatile long gcMaxPause, gcPauses, gcPauseSum;
    private static com.sun.management.ThreadMXBean threads;
    private static Field mapField;
    private static Map<String, Long> prevProf = new HashMap<String, Long>();
    private static final Map<String, long[]> prof = new HashMap<String, long[]>();
    private static boolean listening;
    private static int profClears;

    // ---------------------------------------------------------------- client tick

    public static void tick(Minecraft mc, int w) {
        tickW = w;
        if (tickStart != 0 && phaseIdx >= 0) tickMs.add((System.nanoTime() - tickStart) / 1e6f);
        tickStart = 0;
        final MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;
        final String name = mc.thePlayer.getName();
        if (w == SETUP) setup(mc, server, name);
        if (mc.currentScreen != null && w > SETUP) mc.displayGuiScreen(null);
        if (w >= SPAWN && center != null) {
            if (w == SPAWN) spawn(mc);
            animate(mc, w);
        }
        if (PROF) {
            mc.gameSettings.showDebugInfo = true;
            mc.gameSettings.showDebugProfilerChart = true;
        }
        int now = -1;
        for (int i = 0; i < NAMES.length; i++) if (w >= FROM[i] && w < TO[i]) now = i;
        if (now != phaseIdx) {
            if (phaseIdx >= 0) report(mc, NAMES[phaseIdx]);
            if (phaseIdx >= 0) shot(mc, "perfprof_" + NAMES[phaseIdx] + ".png");
            phaseIdx = now;
            startPhase();
            SpikeTrace.skip();
        }
        boolean tab = phaseIdx == 2;
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), tab);
        if (w == END) {
            LOG.info("perfprof done");
            mc.shutdown();
        }
    }

    private static void shot(Minecraft mc, String file) {
        net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, file, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
    }

    // ---------------------------------------------------------------- settings and the island

    private static void setup(Minecraft mc, final MinecraftServer server, final String name) {
        if (has("def") || has("alloff") || has("hudoff") || has("optoff") || has("perfon") || has("perfcull")) {
            for (Module m : all()) {
                m.resetSettings();
                if (m.toggleable) m.enabled = m.defaultEnabled;
            }
        }
        if (has("hudoff") || has("alloff")) for (Module m : FzHud.elements) if (m.toggleable) m.enabled = false;
        if (has("alloff")) for (Module m : Modules.FEATURES) if (m.toggleable) m.enabled = false;
        if (has("optoff")) Modules.optimize.enabled = false;
        if (has("perfon") || has("perfcull")) {
            // the old Performance module is Performance's "draw less" switch now (util/Relayout)
            if (has("optoff")) {
                // the old Optimization OFF with Performance ON: the module on, its same-look settings doing nothing
                Modules.optHolograms.value = Modules.optGlErrors.value = Modules.optFont.value = Modules.optSky.value = false;
                Modules.optItemCache.value = Modules.optNoParticles.value = Modules.optNoGlint.value = false;
                Modules.optTileDist.set(64);
                Modules.optParticles.set(4000);
            }
            Modules.optimize.enabled = true;
            Modules.perfReduce.value = true;
        }
        if (has("perfcull")) Modules.perfCull.value = true;
        if (has("noitemcache")) Modules.optItemCache.value = false;   // Optimization "アイテムの描画をキャッシュ" off
        // off-<module id>: that one module off (e.g. off-motionblur, off-skinlayers)
        for (String v : VAR.split(",")) {
            if (!v.startsWith("off-")) continue;
            for (Module m : all()) if (m.id.equals(v.substring(4))) m.enabled = false;
        }
        Modules.optBgFps.value = false;   // the test window is usually not in front
        Modules.borderless.enabled = false;   // a test window must never cover the screen
        mc.thePlayer.inventory.currentItem = 0;
        mc.gameSettings.renderDistanceChunks = Integer.getInteger("fzclient.perfrd", 10);
        mc.gameSettings.limitFramerate = has("cap240") ? 240 : has("cap144") ? 144 : 260;   // 260 = unlimited
        mc.gameSettings.enableVsync = false;
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.hideGUI = false;
        mc.gameSettings.showDebugInfo = false;
        org.lwjgl.opengl.Display.setVSyncEnabled(false);
        mc.renderGlobal.loadRenderers();
        StringBuilder on = new StringBuilder();
        for (Module m : all()) if (m.enabled) on.append(m.id).append(' ');
        LOG.info("perfprof var=" + VAR + " java=" + System.getProperty("java.version") + " limit=" + mc.gameSettings.limitFramerate
                + " rd=" + mc.gameSettings.renderDistanceChunks + " fancy=" + mc.gameSettings.fancyGraphics + " gl=" + org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER)
                + " | modules on: " + on);
        listenGc();
        if (SAMPLE && sampler == null) { sampler = new Sampler(Thread.currentThread()); sampler.start(); }
        if (PROF) net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(new NoDebugText());
        server.addScheduledTask(() -> {
            EntityPlayerMP p = server.getConfigurationManager().getPlayerByUsername(name);
            if (p == null) return;
            World world = p.worldObj;
            BlockPos s = world.getSpawnPoint();
            BlockPos c = new BlockPos(s.getX(), 150, s.getZ());
            build(world, c);
            world.setWorldTime(6000);
            world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            world.getWorldInfo().setRaining(false);
            p.setGameType(net.minecraft.world.WorldSettings.GameType.CREATIVE);
            p.capabilities.isFlying = true;
            p.sendPlayerAbilities();
            ItemStack sword = new ItemStack(Items.diamond_sword);
            sword.addEnchantment(Enchantment.sharpness, 2);
            p.inventory.mainInventory[0] = sword;
            p.inventory.mainInventory[1] = new ItemStack(Blocks.wool, 48, 14);
            p.inventory.mainInventory[2] = new ItemStack(Items.iron_ingot, 23);
            p.inventory.mainInventory[3] = new ItemStack(Items.ender_pearl, 2);
            p.inventory.armorInventory[0] = new ItemStack(Items.diamond_boots);
            p.inventory.armorInventory[1] = new ItemStack(Items.diamond_leggings);
            p.inventory.armorInventory[2] = new ItemStack(Items.leather_chestplate);
            p.inventory.armorInventory[3] = new ItemStack(Items.leather_helmet);
            p.inventory.currentItem = 0;
            p.inventoryContainer.detectAndSendChanges();
            p.setPositionAndUpdate(c.getX() + 0.5, c.getY() + 6, c.getZ() - 22 + 0.5);
            center = c;
        });
    }

    /** With the profiler on (F3 + pie chart) the F3 text itself is not drawn: it would be most of the cost. */
    public static final class NoDebugText {
        @net.minecraftforge.fml.common.eventhandler.SubscribeEvent(priority = net.minecraftforge.fml.common.eventhandler.EventPriority.HIGHEST)
        public void pre(net.minecraftforge.client.event.RenderGameOverlayEvent.Pre e) {
            if (e.type == net.minecraftforge.client.event.RenderGameOverlayEvent.ElementType.DEBUG) e.setCanceled(true);
        }
    }

    private static List<Module> all() {
        List<Module> l = new ArrayList<Module>(Modules.FEATURES);
        l.addAll(FzHud.elements);
        return l;
    }

    private static void set(World w, int x, int y, int z, IBlockState s) { w.setBlockState(new BlockPos(x, y, z), s, 2); }

    private static void build(World w, BlockPos c) {
        int cx = c.getX(), cy = c.getY(), cz = c.getZ();
        // clear the air above, then the main island: hardened clay with a wool / end stone base
        for (int x = -30; x <= 30; x++) for (int z = -30; z <= 30; z++) for (int y = 0; y <= 14; y++) set(w, cx + x, cy + y, cz + z, Blocks.air.getDefaultState());
        for (int x = -20; x <= 20; x++) for (int z = -20; z <= 20; z++) {
            EnumDyeColor col = EnumDyeColor.byMetadata(((x + 20) / 10 + (z + 20) / 10 * 4) % 16);
            set(w, cx + x, cy, cz + z, Blocks.stained_hardened_clay.getStateFromMeta(col.getMetadata()));
            set(w, cx + x, cy - 1, cz + z, Blocks.end_stone.getDefaultState());
        }
        // four small team islands around it
        int[][] isl = {{40, 0}, {-40, 0}, {0, 40}, {0, -40}};
        for (int k = 0; k < isl.length; k++) {
            int ix = cx + isl[k][0], iz = cz + isl[k][1];
            for (int x = -7; x <= 7; x++) for (int z = -7; z <= 7; z++) {
                set(w, ix + x, cy, iz + z, Blocks.wool.getStateFromMeta(new int[]{14, 11, 5, 4}[k]));
                set(w, ix + x, cy - 1, iz + z, Blocks.planks.getDefaultState());
            }
            // a bed under a wool / glass / end stone defense
            BlockPos foot = new BlockPos(ix, cy + 1, iz);
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 3; z++) for (int y = 1; y <= 3; y++) {
                if (Math.abs(x) + Math.abs(z - 0.5) + y > 5) continue;
                set(w, ix + x, cy + y, iz + z, (y == 1 ? Blocks.end_stone : y == 2 ? Blocks.wool : Blocks.glass).getDefaultState());
            }
            w.setBlockState(foot, Blocks.bed.getDefaultState().withProperty(BlockBed.PART, BlockBed.EnumPartType.FOOT).withProperty(BlockDirectional.FACING, EnumFacing.SOUTH), 2);
            w.setBlockState(foot.south(), Blocks.bed.getDefaultState().withProperty(BlockBed.PART, BlockBed.EnumPartType.HEAD).withProperty(BlockDirectional.FACING, EnumFacing.SOUTH), 2);
            for (int i = 0; i < 4; i++) {
                set(w, ix - 6 + i * 4, cy + 1, iz - 6, (i % 2 == 0 ? Blocks.chest : Blocks.ender_chest).getDefaultState());
                BlockPos sp = new BlockPos(ix - 6 + i * 4, cy + 1, iz + 6);
                w.setBlockState(sp, Blocks.standing_sign.getDefaultState(), 2);
                sign(w, sp, "Team " + k, "Upgrade " + i, "Sharpness", "4 Diamonds");
            }
        }
        // middle: chests and signs around the generators (the shop corner of a real map)
        for (int i = 0; i < 8; i++) {
            set(w, cx - 14 + i * 4, cy + 1, cz + 16, (i % 2 == 0 ? Blocks.chest : Blocks.ender_chest).getDefaultState());
            BlockPos sp = new BlockPos(cx - 14 + i * 4, cy + 1, cz + 14);
            w.setBlockState(sp, Blocks.standing_sign.getDefaultState(), 2);
            sign(w, sp, "Item Shop", "Click to", "open", "#" + i);
        }
        // generator pillars (holograms float above them) and a few wool walls players bridged
        for (int g = 0; g < 4; g++) {
            int gx = cx + (g % 2 == 0 ? -10 : 10), gz = cz + (g < 2 ? -4 : 8);
            for (int y = 1; y <= 2; y++) set(w, gx, cy + y, gz, (g < 2 ? Blocks.diamond_block : Blocks.emerald_block).getDefaultState());
        }
        for (int x = -16; x <= 16; x++) for (int y = 1; y <= 3; y++) set(w, cx + x, cy + y, cz + 19, Blocks.wool.getStateFromMeta(Math.abs(x) % 16));
    }

    private static void sign(World w, BlockPos p, String a, String b, String c, String d) {
        TileEntity te = w.getTileEntity(p);
        if (!(te instanceof TileEntitySign)) return;
        TileEntitySign s = (TileEntitySign) te;
        s.signText[0] = new ChatComponentText(a);
        s.signText[1] = new ChatComponentText(b);
        s.signText[2] = new ChatComponentText(c);
        s.signText[3] = new ChatComponentText(d);
        s.markDirty();
        w.markBlockForUpdate(p);
    }

    // ---------------------------------------------------------------- client-side players, holograms, items

    @SuppressWarnings("unchecked")
    private static void spawn(Minecraft mc) {
        Scoreboard sb = mc.theWorld.getScoreboard();
        String[] tn = {"Red", "Blue", "Green", "Yellow"};
        EnumChatFormatting[] tc = {EnumChatFormatting.RED, EnumChatFormatting.BLUE, EnumChatFormatting.GREEN, EnumChatFormatting.YELLOW};
        for (int k = 0; k < 4; k++) {
            ScorePlayerTeam t = sb.getTeam("perf" + k);
            if (t == null) t = sb.createTeam("perf" + k);
            t.setNamePrefix(tc[k] + "" + EnumChatFormatting.BOLD + tn[k].charAt(0) + " " + tc[k]);
            t.setChatFormat(tc[k]);
        }
        ScoreObjective o = sb.getObjective("perfside");
        if (o == null) o = sb.addScoreObjective("perfside", IScoreObjectiveCriteria.DUMMY);
        o.setDisplayName(EnumChatFormatting.YELLOW + "" + EnumChatFormatting.BOLD + "BED WARS");
        sb.setObjectiveInDisplaySlot(1, o);
        String[] lines = {"§712/20/26 §8m123A", " ", "Diamond II in §a0:23", " ", "§cR §fRed: §a✔", "§9B §fBlue: §a✔", "§aG §fGreen: §c✘",
                "§eY §fYellow: §a3", " §r", "Kills: §a4", "Final Kills: §a1", "Beds Broken: §a0", "  ", "§ewww.hypixel.net"};
        for (int i = 0; i < lines.length; i++) sb.getValueFromObjective(lines[i], o).setScorePoints(lines.length - i);

        Map<UUID, NetworkPlayerInfo> infos = null;
        try {
            Field f = field(net.minecraft.client.network.NetHandlerPlayClient.class, "playerInfoMap", "field_147310_i");
            infos = (Map<UUID, NetworkPlayerInfo>) f.get(mc.getNetHandler());
        } catch (Throwable e) {
            LOG.warn("perfprof: no tab entries", e);
        }
        Field loaded = null;
        try { loaded = field(NetworkPlayerInfo.class, "playerTexturesLoaded", "field_178864_d"); } catch (Throwable ignored) { }
        for (int i = 0; i < PLAYERS; i++) {
            String n = "PerfPlayer" + (i < 10 ? "0" : "") + i;
            GameProfile gp = new GameProfile(UUID.nameUUIDFromBytes(("perf" + i).getBytes()), n);
            if (infos != null) {
                NetworkPlayerInfo ni = new NetworkPlayerInfo(gp);
                try { if (loaded != null) loaded.setBoolean(ni, true); } catch (Throwable ignored) { }   // no skin download
                infos.put(gp.getId(), ni);
            }
            sb.addPlayerToTeam(n, "perf" + (i % 4));
            EntityOtherPlayerMP p = new EntityOtherPlayerMP(mc.theWorld, gp);
            double[] pos = playerPos(i, SPAWN);
            p.setPositionAndRotation(pos[0], pos[1], pos[2], (float) pos[3], 0);
            p.setCurrentItemOrArmor(4, new ItemStack(Items.leather_helmet));
            p.setCurrentItemOrArmor(3, new ItemStack(Items.leather_chestplate));
            p.setCurrentItemOrArmor(2, new ItemStack(i % 3 == 0 ? Items.diamond_leggings : Items.iron_leggings));
            p.setCurrentItemOrArmor(1, new ItemStack(i % 3 == 0 ? Items.diamond_boots : Items.iron_boots));
            ItemStack held = new ItemStack(i % 4 == 0 ? Items.diamond_sword : i % 4 == 1 ? Items.iron_sword : i % 4 == 2 ? Items.bow : Items.stone_sword);
            if (i % 2 == 0) held.addEnchantment(i % 4 == 2 ? Enchantment.power : Enchantment.sharpness, 1);
            p.setCurrentItemOrArmor(0, held);
            add(mc, p);
            players.add(p);
        }
        // generator holograms: two lines each, plus the shop NPC names
        String[][] holo = {{"§bDiamond", "§eSpawns in §c23 §eseconds"}, {"§bDiamond", "§eSpawns in §c23 §eseconds"},
                {"§2Emerald", "§eSpawns in §c41 §eseconds"}, {"§2Emerald", "§eSpawns in §c41 §eseconds"}};
        for (int g = 0; g < 4; g++) {
            double gx = center.getX() + (g % 2 == 0 ? -10 : 10) + 0.5, gz = center.getZ() + (g < 2 ? -4 : 8) + 0.5;
            for (int l = 0; l < 3; l++) {
                String t = l == 0 ? "§eTier §cII" : holo[g][l - 1];
                hologram(mc, gx, center.getY() + 4.2 - l * 0.3, gz, t);
            }
        }
        hologram(mc, center.getX() - 6.5, center.getY() + 1.0, center.getZ() + 15.5, "§bITEM SHOP");
        hologram(mc, center.getX() + 6.5, center.getY() + 1.0, center.getZ() + 15.5, "§bTEAM UPGRADES");
        for (int i = 0; i < ITEMS; i++) item(mc, i);
    }

    private static void hologram(Minecraft mc, double x, double y, double z, String text) {
        EntityArmorStand a = new EntityArmorStand(mc.theWorld, x, y, z);
        a.setInvisible(true);
        a.setCustomNameTag(text);
        a.setAlwaysRenderNameTag(true);
        add(mc, a);
        holos.add(a);
        holoPos.add(new double[]{x, y, z});
    }

    private static void item(Minecraft mc, int i) {
        int g = i % 6;
        double x, z;
        ItemStack s;
        if (g < 4) {   // generator piles (iron / gold at the island, diamonds / emeralds at the pillars)
            x = center.getX() + (g % 2 == 0 ? -10 : 10) + 0.5 + rnd.nextGaussian() * 0.8;
            z = center.getZ() + (g < 2 ? -2 : 6) + 0.5 + rnd.nextGaussian() * 0.8;
            s = new ItemStack(g < 2 ? Items.diamond : Items.emerald);
        } else {
            x = center.getX() + rnd.nextGaussian() * 3;
            z = center.getZ() - 8 + rnd.nextGaussian() * 2;
            s = new ItemStack(g == 4 ? Items.iron_ingot : Items.gold_ingot);
        }
        EntityItem e = new EntityItem(mc.theWorld, x, center.getY() + 1.5, z, s);
        e.setPickupDelay(32767);
        add(mc, e);
        items.add(e);
    }

    private static void add(Minecraft mc, Entity e) { mc.theWorld.addEntityToWorld(nextId--, e); }

    /** Where player i is at tick w: two rings strafing in opposite directions around the middle. */
    private static double[] playerPos(int i, int w) {
        double r = i % 2 == 0 ? 7 : 11;
        double a = i * (Math.PI * 2 / PLAYERS) + w * (i % 2 == 0 ? 0.03 : -0.02);
        double x = center.getX() + 0.5 + Math.cos(a) * r, z = center.getZ() + 2.5 + Math.sin(a) * r;
        double yaw = Math.toDegrees(Math.atan2(-(center.getX() + 0.5 - x), center.getZ() + 2.5 - z));
        return new double[]{x, center.getY() + 1 + (i % 5 == 0 ? Math.abs(Math.sin(w * 0.25)) * 1.1 : 0), z, yaw};
    }

    private static void animate(Minecraft mc, int w) {
        boolean fight = phaseIdx >= 1 || w >= FROM[1];
        if (phaseIdx < 0 && w < FROM[0]) fight = false;
        for (int i = 0; i < players.size(); i++) {
            EntityOtherPlayerMP p = players.get(i);
            double[] pos = playerPos(i, w);
            p.setPositionAndRotation2(pos[0], pos[1], pos[2], (float) pos[3], 5, 3, false);
            p.rotationYawHead = (float) pos[3];
            p.setSneaking(i % 7 == 3 && (w / 20) % 2 == 0);
            if (fight) {
                if ((w + i) % 6 == 0) p.swingItem();
                if ((w + i * 3) % 25 == 0) {
                    p.performHurtAnimation();
                    if (i % 4 == 0) mc.theWorld.playSound(p.posX, p.posY, p.posZ, "game.player.hurt", 1f, 1f, false);
                }
            }
        }
        for (int i = 0; i < holos.size(); i++) {
            double[] h = holoPos.get(i);
            EntityArmorStand a = holos.get(i);
            a.setPosition(h[0], h[1], h[2]);
            a.motionX = a.motionY = a.motionZ = 0;
        }
        if (w % 20 == 0) {   // the generators keep dropping: oldest item out, a new one in
            EntityItem old = items.remove(0);
            mc.theWorld.removeEntityFromWorld(old.getEntityId());
            item(mc, w / 20);
        }
        if (!fight) return;
        for (int k = 0; k < 6; k++) {   // hit particles
            EntityOtherPlayerMP p = players.get(rnd.nextInt(players.size()));
            mc.theWorld.spawnParticle(k % 3 == 0 ? EnumParticleTypes.CRIT_MAGIC : EnumParticleTypes.CRIT, p.posX + rnd.nextGaussian() * 0.3, p.posY + 1.2, p.posZ + rnd.nextGaussian() * 0.3,
                    rnd.nextGaussian() * 0.4, 0.2, rnd.nextGaussian() * 0.4);
        }
        if (w % 40 == 0) {
            EntityTNTPrimed t = new EntityTNTPrimed(mc.theWorld, center.getX() + rnd.nextInt(24) - 12, center.getY() + 1, center.getZ() + rnd.nextInt(12) - 4, null);
            add(mc, t);
        }
        if (w % 60 == 30) {
            double x = center.getX() + rnd.nextInt(24) - 12, z = center.getZ() + rnd.nextInt(12) - 4;
            mc.theWorld.spawnParticle(EnumParticleTypes.EXPLOSION_HUGE, x, center.getY() + 1, z, 0, 0, 0);
            mc.theWorld.playSound(x, center.getY() + 1, z, "random.explode", 4f, 1f, false);
            for (int k = 0; k < 3; k++) {
                BlockPos bp = new BlockPos(center.getX() - 16 + rnd.nextInt(33), center.getY() + 1 + rnd.nextInt(3), center.getZ() + 19);
                mc.effectRenderer.addBlockDestroyEffects(bp, Blocks.wool.getDefaultState());
            }
        }
        if (w % 8 == 0) {
            int a = rnd.nextInt(PLAYERS), b = rnd.nextInt(PLAYERS);
            String[] how = {"was killed by", "was knocked into the void by", "was shot by", "was struck down by"};
            mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(EnumChatFormatting.values()[1 + a % 14] + "PerfPlayer" + a
                    + EnumChatFormatting.GRAY + " " + how[w % 4] + " " + EnumChatFormatting.values()[1 + b % 14] + "PerfPlayer" + b + EnumChatFormatting.GRAY + "."
                    + (w % 24 == 0 ? EnumChatFormatting.AQUA + "" + EnumChatFormatting.BOLD + " FINAL KILL!" : "")));
        }
        if (w % 50 == 0) mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText("§7[" + (w % 300) + "✫] §bPerfPlayer" + (w % 16) + "§f: gg wp everyone, rush mid now pls i have 4 diamonds and 23 iron"));
    }

    // ---------------------------------------------------------------- every frame

    /** Start of every frame: the fixed camera, then the frame time. */
    public static void frame(float partial) {
        Minecraft mc = Minecraft.getMinecraft();
        if (center != null && mc.thePlayer != null && tickW >= SPAWN) {
            float t = tickW + partial;
            float yaw = phaseIdx == 3 ? (t - FROM[3]) * 1.2f : 0f;   // pan: 24 degrees a second, 360 in 15 s
            float pitch = phaseIdx == 3 ? 5f : 14f;
            mc.thePlayer.rotationYaw = mc.thePlayer.prevRotationYaw = yaw;
            mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = pitch;
            mc.thePlayer.rotationYawHead = mc.thePlayer.prevRotationYawHead = yaw;
            mc.thePlayer.renderYawOffset = mc.thePlayer.prevRenderYawOffset = yaw;
            mc.thePlayer.motionX = mc.thePlayer.motionY = mc.thePlayer.motionZ = 0;
        }
        long now = System.nanoTime();
        if (phaseIdx < 0) {
            last = 0;
            return;
        }
        float ms = last == 0 ? -1 : (now - last) / 1e6f;
        last = now;
        if (ms < 0) return;
        frames.add(ms);
        if (PROF) profile();
    }

    // ---------------------------------------------------------------- numbers

    private static long alloc() {
        try {
            if (threads == null) threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
            return threads.getThreadAllocatedBytes(Thread.currentThread().getId());
        } catch (Throwable e) {
            return 0;
        }
    }

    private static void listenGc() {
        if (listening) return;
        listening = true;
        for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (!(b instanceof NotificationEmitter)) continue;
            ((NotificationEmitter) b).addNotificationListener((Notification n, Object h) -> {
                try {
                    if (!"com.sun.management.gc.notification".equals(n.getType())) return;
                    com.sun.management.GarbageCollectionNotificationInfo info = com.sun.management.GarbageCollectionNotificationInfo.from((CompositeData) n.getUserData());
                    long d = info.getGcInfo().getDuration();
                    gcPauses++;
                    gcPauseSum += d;
                    if (d > gcMaxPause) gcMaxPause = d;
                } catch (Throwable ignored) { }
            }, null, null);
        }
    }

    private static long[] gc() {
        long c = 0, t = 0;
        for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans()) {
            c += Math.max(0, b.getCollectionCount());
            t += Math.max(0, b.getCollectionTime());
        }
        return new long[]{c, t};
    }

    private static void startPhase() {
        if (SAMPLE) Sampler.reset();
        frames.clear();
        prof.clear();
        prevProf.clear();
        last = 0;
        allocAt = alloc();
        long[] g = gc();
        gcCountAt = g[0];
        gcTimeAt = g[1];
        gcMaxPause = 0;
        gcPauses = 0;
        gcPauseSum = 0;
        chunkUpdates = 0;
        tickMs.clear();
        tickStart = 0;
    }
    /** How long every client tick took in this phase (a frame with a tick in it is that much longer). */
    private static final List<Float> tickMs = new ArrayList<Float>();
    private static long tickStart;

    /** Start of a client tick. */
    static void tickStart() { tickStart = System.nanoTime(); }

    private static void report(Minecraft mc, String name) {
        if (frames.size() < 20) return;
        List<Float> s = new ArrayList<Float>(frames);
        Collections.sort(s);
        int n = s.size();
        double sum = 0;
        for (float f : s) sum += f;
        double med = s.get(n / 2);
        int k1 = Math.max(1, n / 100), k01 = Math.max(1, n / 1000);
        double w1 = 0, w01 = 0;
        for (int i = n - k1; i < n; i++) w1 += s.get(i);
        for (int i = n - k01; i < n; i++) w01 += s.get(i);
        int over2x = 0, over10 = 0, over20 = 0;
        for (float f : s) {
            if (f > med * 2) over2x++;
            if (f > 10) over10++;
            if (f > 20) over20++;
        }
        long[] g = gc();
        double allocMB = (alloc() - allocAt) / 1048576.0;
        LOG.info(String.format(Locale.ROOT, "perfprof %s: frames %d, avg %.3f ms (%.0f fps), median %.3f ms, p99 %.2f ms, 1%%low %.0f fps (worst1%% avg %.2f ms), 0.1%%low %.0f fps (%.2f ms), max %.1f ms, >2x median %d, >10ms %d, >20ms %d"
                        + " | GC %d (%d ms, max pause %d ms, notif %d) | main-thread alloc %.1f MB (%.1f KB/frame, %.0f MB/s) | %s",
                name, n, sum / n, 1000 * n / sum, med, s.get(Math.min(n - 1, (int) (n * 0.99))), 1000 * k1 / w1, w1 / k1, 1000 * k01 / w01, w01 / k01, s.get(n - 1), over2x, over10, over20,
                g[0] - gcCountAt, g[1] - gcTimeAt, gcMaxPause, gcPauses, allocMB, allocMB * 1024 / n, allocMB / (sum / 1000), mc.renderGlobal.getDebugInfoEntities()));
        if (!tickMs.isEmpty()) {
            List<Float> t = new ArrayList<Float>(tickMs);
            java.util.Collections.sort(t);
            float all = 0;
            for (float f : t) all += f;
            int c = t.size();
            LOG.info(String.format(Locale.ROOT, "perfprof %s ticks: %d, avg %.2f ms, median %.2f, p90 %.2f, p99 %.2f, max %.1f ms", name, c, all / c,
                    t.get(c / 2), t.get((int) (c * 0.9)), t.get(Math.min(c - 1, (int) (c * 0.99))), t.get(c - 1)));
        }
        SpikeTrace.summary(name);
        if (PROF) top(name, n);
        if (SAMPLE) Sampler.report(name);
        // counters of the experiment mixins, when that jar is used (merged into the target classes)
        StringBuilder ex = new StringBuilder();
        for (Object[] f : new Object[][]{{net.minecraft.client.renderer.entity.RenderItem.class, "fzexp$hits"}, {net.minecraft.client.renderer.entity.RenderItem.class, "fzexp$made"},
                {net.minecraft.client.renderer.entity.RenderItem.class, "fzexp$skipped"}, {Minecraft.class, "fzexp$calls"}}) {
            try {
                Field fl = ((Class<?>) f[0]).getDeclaredField((String) f[1]);
                fl.setAccessible(true);
                ex.append(' ').append(f[1]).append('=').append(fl.get(null));
            } catch (Throwable ignored) { }
        }
        if (ex.length() > 0) LOG.info("perfprof " + name + " exp:" + ex);
    }

    private static Field field(Class<?> c, String... names) throws NoSuchFieldException {
        for (String nm : names) {
            try {
                Field f = c.getDeclaredField(nm);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(names[0]);
    }

    @SuppressWarnings("unchecked")
    private static void profile() {
        try {
            if (mapField == null) mapField = field(net.minecraft.profiler.Profiler.class, "profilingMap", "field_76324_e");
            Map<String, Long> map = (Map<String, Long>) mapField.get(Minecraft.getMinecraft().mcProfiler);
            // the sums since the last frame start, then emptied (only the sums: the open sections stay as they are)
            if (map.isEmpty()) profClears++;   // a frame the profiler was off
            for (Map.Entry<String, Long> e : map.entrySet()) {
                long d = e.getValue();
                if (d <= 0) continue;
                long[] v = prof.get(e.getKey());
                if (v == null) prof.put(e.getKey(), v = new long[1]);
                v[0] += d;
            }
            map.clear();
        } catch (Throwable ignored) { }
    }

    private static void top(String name, int n) {
        List<Map.Entry<String, long[]>> list = new ArrayList<Map.Entry<String, long[]>>(prof.entrySet());
        Collections.sort(list, (a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        StringBuilder sb = new StringBuilder("perfprof " + name + " profiler (" + profClears + " frames without data), us per frame:");
        profClears = 0;
        int shown = 0;
        for (Map.Entry<String, long[]> e : list) {
            int depth = e.getKey().split("\\.").length;
            if (depth < 2 || depth > 5) continue;
            double us = e.getValue()[0] / 1e3 / Math.max(1, n);
            if (us < 3) continue;
            sb.append(String.format(Locale.ROOT, "%n   %-62s %8.1f", e.getKey(), us));
            if (++shown == 45) break;
        }
        LOG.info(sb.toString());
    }

    /**
     * A plain stack sampler for the game thread (perfvar "sample"): Java Flight Recorder on Java 8 can hardly ever walk
     * this thread's stack (it is mostly inside the OpenGL driver), Thread.getStackTrace always can. Safepoint-biased
     * for Java code, exact for native calls (LWJGL / OpenGL). About one sample per millisecond.
     */
    private static final class Sampler extends Thread {
        private static final Map<String, int[]> self = new HashMap<String, int[]>(), incl = new HashMap<String, int[]>(), buckets = new HashMap<String, int[]>(), glCallers = new HashMap<String, int[]>();
        private static int total;
        private final Thread target;

        Sampler(Thread target) {
            super("FzClient-PerfSampler");
            this.target = target;
            setDaemon(true);
        }

        @Override
        public void run() {
            while (true) {
                try { Thread.sleep(1); } catch (InterruptedException e) { return; }
                if (phaseIdx < 0) continue;
                StackTraceElement[] st = target.getStackTrace();
                if (st.length == 0) continue;
                synchronized (Sampler.class) {
                    total++;
                    String top = st[0].getClassName() + "." + st[0].getMethodName();
                    inc(self, top);
                    Set<String> seen = new HashSet<String>();
                    boolean fz = false, of = false;
                    String fzWhere = null;
                    for (StackTraceElement e : st) {
                        String c = e.getClassName(), m = e.getMethodName();
                        if (c.startsWith("dev.fzkc.fzhud.util.PerfScene") || c.startsWith("dev.fzkc.fzhud.util.DevTest")) continue;
                        String k = c + "." + m;
                        if (seen.add(k)) inc(incl, k);
                        boolean mixin = m.startsWith("handler$") || m.startsWith("redirect$") || m.startsWith("modify") && m.contains("$")
                                || m.startsWith("localvar$") || m.startsWith("constant$") || m.startsWith("wrap") && m.contains("$") || m.startsWith("md") && m.contains("$");
                        if (!fz && (c.startsWith("dev.fzkc.") || mixin)) { fz = true; fzWhere = k; }
                        if (c.startsWith("net.optifine.") || c.startsWith("optifine.") || c.equals("Config") || c.startsWith("shadersmod.")) of = true;
                    }
                    if (fz) { inc(buckets, "fzclient (any frame)"); inc(buckets, "fz@ " + fzWhere); }
                    if (of) inc(buckets, "optifine-own-class (any frame)");
                    if (top.startsWith("org.lwjgl.opengl.GL") || top.startsWith("org.lwjgl.opengl.ARB") || top.startsWith("org.lwjgl.opengl.EXT")) inc(buckets, "top: GL call");
                    if (top.startsWith("org.lwjgl.opengl.GL")) {
                        // which code made the GL call: the first frame outside LWJGL / GlStateManager / the Tessellator
                        for (StackTraceElement e : st) {
                            String c = e.getClassName();
                            if (c.startsWith("org.lwjgl") || c.endsWith("GlStateManager") || c.endsWith("WorldVertexBufferUploader") || c.endsWith(".Tessellator") || c.contains("GlStateManager$")) continue;
                            inc(glCallers, st[0].getMethodName() + " <- " + c + "." + e.getMethodName());
                            break;
                        }
                    }
                    if (top.contains("WindowsContextImplementation.nSwapBuffers") || top.contains("swapBuffers")) inc(buckets, "top: SwapBuffers");
                    if (top.contains("Display.nUpdate") || top.contains("WindowsDisplay.nUpdate")) inc(buckets, "top: window messages");
                    if (top.startsWith("java.lang.Thread.sleep") || top.startsWith("java.lang.Thread.yield")) inc(buckets, "top: sleep/yield (frame limiter)");
                }
            }
        }

        private static void inc(Map<String, int[]> m, String k) {
            int[] v = m.get(k);
            if (v == null) m.put(k, v = new int[1]);
            v[0]++;
        }

        static synchronized void reset() {
            self.clear();
            incl.clear();
            buckets.clear();
            glCallers.clear();
            total = 0;
        }

        static synchronized void report(String name) {
            StringBuilder sb = new StringBuilder("perfprof " + name + " samples " + total);
            list(sb, "buckets", buckets, 40, 0);
            list(sb, "self (top of stack)", self, 40, 0.004);
            list(sb, "GL calls by caller", glCallers, 45, 0.003);
            list(sb, "inclusive", incl, 110, 0.01);
            LOG.info(sb.toString());
        }

        private static void list(StringBuilder sb, String title, Map<String, int[]> m, int max, double min) {
            List<Map.Entry<String, int[]>> l = new ArrayList<Map.Entry<String, int[]>>(m.entrySet());
            Collections.sort(l, (a, b) -> b.getValue()[0] - a.getValue()[0]);
            sb.append(String.format("%n  -- %s", title));
            int shown = 0;
            for (Map.Entry<String, int[]> e : l) {
                double f = e.getValue()[0] / (double) Math.max(1, total);
                if (f < min) break;
                sb.append(String.format(Locale.ROOT, "%n   %6.2f%%  %s", f * 100, e.getKey()));
                if (++shown == max) break;
            }
        }
    }
}
