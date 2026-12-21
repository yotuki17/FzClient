package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.feature.ColorGrading;
import dev.fzkc.fzhud.feature.CustomSky;
import dev.fzkc.fzhud.gui.SettingsScreen;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Dev check (-Dfzclient.uitest=looktune): Color Grading and Custom Sky.
 * <ul>
 * <li>default phase: builds a small colourful scene on a floating platform (grass, trees, water, wool, sand, clay),
 *     then takes pictures of every sky and grading preset (and both together) at noon, sunset and night, a menu over
 *     the world, F1, and the settings pages in Japanese and English. Checks with the saved pictures that the HUD and
 *     the menu keep their colours and the world changes; checks that every hook ran; the Nether is left alone.</li>
 * <li>-Dfzclient.lookphase=fps: frame times with both off, grading on, sky on, both on (3 blocks each, interleaved).</li>
 * <li>-Dfzclient.lookphase=shaders (start the test game with a shader pack): both modules switch themselves off.</li>
 * </ul>
 * Settings are only changed in memory and put back to off at the end.
 */
public final class LookTuneTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final String PHASE = System.getProperty("fzclient.lookphase", "shots");
    private static final int CX = 5000, CY = 100, CZ = 5000;

    private interface Step { void run(Minecraft mc); }

    private static final List<Integer> at = new ArrayList<Integer>();
    private static final List<Step> steps = new ArrayList<Step>();
    private static boolean planned;
    private static int idx, start = -1, fails;
    private static float yaw, pitch;
    private static Boolean fbWas;
    private static int langWas = -1;
    private static final List<String> checks = new ArrayList<String>();

    // fps measuring
    private static boolean measuring;
    private static long lastFrame;
    private static final float[] frameMs = new float[200000];
    private static int frameN;
    private static final List<String> fpsLines = new ArrayList<String>();
    private static final double[][] fpsSum = new double[4][3];

    private LookTuneTest() {}

    public static void frame(TickEvent.RenderTickEvent e) {
        if (e.phase != TickEvent.Phase.START) return;
        long now = System.nanoTime();
        if (measuring && lastFrame != 0 && frameN < frameMs.length) frameMs[frameN++] = (now - lastFrame) / 1e6f;
        lastFrame = now;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null && start >= 0) {   // the camera stays where the test put it
            mc.thePlayer.rotationYaw = mc.thePlayer.prevRotationYaw = yaw;
            mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = pitch;
            mc.thePlayer.rotationYawHead = mc.thePlayer.prevRotationYawHead = yaw;
        }
    }

    private static void at(int tick, Step s) {
        at.add(tick);
        steps.add(s);
    }

    public static void tick(Minecraft mc, int w) {
        if (start < 0) start = w;
        int t = w - start;
        if (!planned) {
            planned = true;
            if ("fps".equals(PHASE)) planFps();
            else if ("shaders".equals(PHASE)) planShaders();
            else planShots();
        }
        while (idx < steps.size() && at.get(idx) <= t) {
            try {
                steps.get(idx).run(mc);
            } catch (Throwable ex) {
                LOG.error("looktune step " + idx + " failed", ex);
                fails++;
            }
            idx++;
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void shot(Minecraft mc, String name) {
        net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOG.info("shot " + name);
    }

    private static void server(final java.util.function.Consumer<MinecraftServer> job) {
        final MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;
        server.addScheduledTask(new Runnable() {
            public void run() {
                job.accept(server);
            }
        });
    }

    private static void setTime(Minecraft mc, final long time) {
        server(s -> {
            for (WorldServer ws : s.worldServers) {
                ws.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
                ws.setWorldTime(time);
                ws.getWorldInfo().setRaining(false);
                ws.getWorldInfo().setThundering(false);
                ws.getWorldInfo().setRainTime(1000000);
                ws.getWorldInfo().setThunderTime(1000000);
            }
        });
        if (mc.theWorld != null) {
            mc.theWorld.setWorldTime(time);
            mc.theWorld.setRainStrength(0f);
            mc.theWorld.setThunderStrength(0f);
        }
    }

    /** sky preset (-1 = module off), grading preset (-1 = module off). */
    private static void set(int sky, int grade) {
        Modules.customSky.enabled = sky >= 0;
        if (sky >= 0) Modules.skyPreset.index = sky;
        Modules.colorGrade.enabled = grade >= 0;
        if (grade >= 0) Modules.gradePreset.index = grade;
        CustomSky.tick();   // the values now, not at the next tick
    }

    private static void allOff() {
        Modules.customSky.enabled = false;
        Modules.colorGrade.enabled = false;
        Modules.skyPreset.reset();
        Modules.gradePreset.reset();
        Modules.timeChanger.enabled = false;
    }

    private static void check(boolean ok, String what) {
        String line = (ok ? "PASS " : "FAIL ") + what;
        checks.add(line);
        LOG.info("looktune " + line);
        if (!ok) fails++;
    }

    private static void setup(Minecraft mc) {
        Modules.bgFps.enabled = false;   // the test window is usually not in front
        Modules.timeChanger.enabled = false;
        Modules.motionBlur.enabled = false;
        if (fbWas == null) fbWas = Modules.fullbright.enabled;
        if (langWas < 0) langWas = Modules.langChoice.index;
        Modules.fullbright.enabled = false;   // real nights (the test config has it on; put back at the end)
        mc.gameSettings.limitFramerate = 260;
        mc.gameSettings.enableVsync = false;
        mc.gameSettings.hideGUI = false;
        mc.gameSettings.showDebugInfo = false;
        mc.gameSettings.thirdPersonView = 0;
        mc.displayGuiScreen(null);
        allOff();
        final String name = mc.thePlayer.getName();
        server(s -> {
            WorldServer w = s.worldServerForDimension(0);
            build(w);
            EntityPlayerMP p = s.getConfigurationManager().getPlayerByUsername(name);
            if (p == null) return;
            if (p.dimension != 0) s.getConfigurationManager().transferPlayerToDimension(p, 0, new NoPortal(s.worldServerForDimension(0)));   // a save left in the Nether
            p.extinguish();
            p.setGameType(net.minecraft.world.WorldSettings.GameType.SURVIVAL);
            p.capabilities.disableDamage = true;   // the Nether check must not end in a death
            p.sendPlayerAbilities();
            p.setHealth(p.getMaxHealth());
            p.getFoodStats().addStats(20, 20f);
            p.playerNetServerHandler.setPlayerLocation(CX + 0.5, CY, CZ + 0.5, 0f, 0f);
            p.inventory.setInventorySlotContents(0, new ItemStack(Items.diamond_sword));
            p.inventory.setInventorySlotContents(1, new ItemStack(Blocks.wool, 48, 14));
            p.inventory.setInventorySlotContents(2, new ItemStack(Items.iron_ingot, 23));
            p.inventory.setInventorySlotContents(3, new ItemStack(Items.ender_pearl, 2));
            p.inventory.setInventorySlotContents(4, new ItemStack(Items.golden_apple, 5));
            p.inventory.setInventorySlotContents(5, new ItemStack(Items.bow));
            p.inventory.currentItem = 0;
            p.inventoryContainer.detectAndSendChanges();
        });
    }

    /** A small colourful place on a floating platform (so every test run looks at the same thing). */
    private static void build(WorldServer w) {
        int R = 34;
        IBlockState grass = Blocks.grass.getDefaultState(), dirt = Blocks.dirt.getDefaultState();
        for (int x = -R; x <= R; x++) {
            for (int z = -R; z <= R; z++) {
                w.setBlockState(new BlockPos(CX + x, CY - 1, CZ + z), grass, 2);
                w.setBlockState(new BlockPos(CX + x, CY - 2, CZ + z), dirt, 2);
                for (int y = 0; y < 6; y++) w.setBlockState(new BlockPos(CX + x, CY + y, CZ + z), Blocks.air.getDefaultState(), 2);
            }
        }
        // water pool and sand edge, south
        for (int x = 2; x <= 9; x++) for (int z = 6; z <= 13; z++) {
            boolean edge = x == 2 || x == 9 || z == 6 || z == 13;
            w.setBlockState(new BlockPos(CX + x, CY - 1, CZ + z), edge ? Blocks.sand.getDefaultState() : Blocks.water.getDefaultState(), 2);
        }
        // wool rainbow wall, south
        for (int i = 0; i < 16; i++) {
            for (int y = 0; y < 3; y++) {
                w.setBlockState(new BlockPos(CX - 8 + i, CY + y, CZ + 22), Blocks.wool.getStateFromMeta(i), 2);
            }
        }
        // stained clay steps, south-east
        for (int i = 0; i < 8; i++) {
            for (int y = 0; y <= i / 2; y++) w.setBlockState(new BlockPos(CX + 12 + i, CY + y, CZ + 16), Blocks.stained_hardened_clay.getStateFromMeta(i * 2), 2);
        }
        // stone and a glass box, west
        for (int z = -4; z <= 4; z++) for (int y = 0; y < 2; y++) w.setBlockState(new BlockPos(CX - 14, CY + y, CZ + z), Blocks.stone.getDefaultState(), 2);
        for (int z = -1; z <= 1; z++) w.setBlockState(new BlockPos(CX - 14, CY + 2, CZ + z), Blocks.glass.getDefaultState(), 2);
        // trees
        int[][] trees = {{-6, 12}, {14, 26}, {-18, 8}, {-20, -10}, {-26, 4}, {6, 30}};
        for (int[] t : trees) tree(w, CX + t[0], CZ + t[1]);
        // a bed and a chest (Bed Wars colours)
        w.setBlockState(new BlockPos(CX + 4, CY, CZ + 3), Blocks.chest.getDefaultState(), 2);
        w.setBlockState(new BlockPos(CX - 3, CY, CZ + 4), Blocks.gold_block.getDefaultState(), 2);
        w.setBlockState(new BlockPos(CX - 4, CY, CZ + 4), Blocks.diamond_block.getDefaultState(), 2);
        w.setBlockState(new BlockPos(CX - 5, CY, CZ + 4), Blocks.emerald_block.getDefaultState(), 2);
        w.setBlockState(new BlockPos(CX - 11, CY, CZ - 2), Blocks.end_stone.getDefaultState(), 2);
        w.setBlockState(new BlockPos(CX - 11, CY, CZ + 2), Blocks.obsidian.getDefaultState(), 2);
        w.setBlockState(new BlockPos(CX - 10, CY, CZ), Blocks.torch.getDefaultState(), 2);
    }

    private static void tree(WorldServer w, int x, int z) {
        for (int y = 0; y < 5; y++) w.setBlockState(new BlockPos(x, CY + y, z), Blocks.log.getDefaultState(), 2);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int y = 3; y <= 6; y++) {
            if (Math.abs(dx) + Math.abs(dz) > (y >= 5 ? 1 : 3)) continue;
            BlockPos p = new BlockPos(x + dx, CY + y, z + dz);
            if (w.isAirBlock(p)) w.setBlockState(p, Blocks.leaves.getDefaultState(), 2);
        }
    }

    // ------------------------------------------------------------------ pictures

    private static final String[] SKY = {"vanilla", "clear", "sunset", "night", "purple"};
    private static final String[] GRADE = {"std", "crisp", "vivid", "cine", "warm", "cool"};

    private static void planShots() {
        at(0, LookTuneTest::setup);
        at(1, mc -> { yaw = 0f; pitch = -8f; });
        final long[] times = {6000, 12800, 18000};
        final String[] timeName = {"noon", "sunset", "night"};
        final float[][] view = {{0f, -6f}, {90f, -4f}, {0f, -22f}};
        int t = 100;   // the chunks and the scene arrive
        for (int ti = 0; ti < times.length; ti++) {
            final int i = ti;
            at(t, mc -> {
                yaw = view[i][0];
                pitch = view[i][1];
                setTime(mc, times[i]);
                set(-1, -1);
            });
            t += 40;
            List<int[]> configs = new ArrayList<int[]>();
            configs.add(new int[]{-1, -1});
            for (int s = 1; s < SKY.length; s++) configs.add(new int[]{s, -1});
            for (int g = 1; g < GRADE.length; g++) configs.add(new int[]{-1, g});
            configs.add(new int[]{1, 1});   // the pair a Bed Wars player would likely use
            configs.add(new int[]{i == 1 ? 2 : i == 2 ? 3 : 1, 2});
            for (final int[] c : configs) {
                at(t, mc -> set(c[0], c[1]));
                final String n = "lt_" + timeName[i] + "_" + (c[0] < 0 ? "skyoff" : "sky" + SKY[c[0]]) + "_" + (c[1] < 0 ? "gradeoff" : GRADE[c[1]]);
                t += 10;
                at(t, mc -> shot(mc, n));
                t += 2;
            }
            if (i == 2) {
                at(t, mc -> LOG.info("looktune stars (night preset) builtStars=" + CustomSky.builtStars() + " vertices=" + CustomSky.lastStarVertices + " fill " + CustomSky.lastStarNanos / 1000 + " us"));
            }
        }
        // noon again: menu over the world, F1, neutral preset
        at(t, mc -> {
            yaw = 0f;
            pitch = -6f;
            setTime(mc, 6000);
            set(-1, -1);
            mc.displayGuiScreen(new GuiInventory(mc.thePlayer));
        });
        t += 30;
        at(t, mc -> shot(mc, "lt_menu_off"));
        t += 2;
        at(t, mc -> set(1, 1));
        t += 10;
        at(t, mc -> shot(mc, "lt_menu_on"));
        t += 2;
        at(t, mc -> {
            mc.displayGuiScreen(null);
            mc.gameSettings.hideGUI = true;
        });
        t += 10;
        final int[] drawnAt = new int[1];
        at(t, mc -> {
            shot(mc, "lt_f1_on");
            drawnAt[0] = ColorGrading.drawn;
        });
        t += 10;
        at(t, mc -> {
            check(ColorGrading.drawn > drawnAt[0], "F1 (hidden HUD): grading still drawn (" + (ColorGrading.drawn - drawnAt[0]) + " frames)");
            mc.gameSettings.hideGUI = false;
            set(-1, 0);   // 標準: neutral, nothing is drawn
            drawnAt[0] = ColorGrading.drawn;
        });
        t += 20;
        at(t, mc -> check(ColorGrading.drawn == drawnAt[0], "neutral preset draws nothing (" + (ColorGrading.drawn - drawnAt[0]) + " frames)"));
        // the settings pages, both languages
        final String[][] pages = {{"colorgrade", "0"}, {"colorgrade", "1"}, {"customsky", "0"}, {"customsky", "1"}, {"customsky", "2"}};
        for (int li = 0; li < 2; li++) {
            final int lang = li;
            for (final String[] pg : pages) {
                at(t, mc -> {
                    Modules.langChoice.index = lang;
                    set(1, 1);
                    SettingsScreen s = SettingsScreen.devOpen(pg[0], null);
                    if (s == null) { check(false, "settings page " + pg[0]); return; }
                    s.devPage(Integer.parseInt(pg[1]));
                    mc.displayGuiScreen(s);
                });
                t += 14;
                final String n = "lt_settings_" + (lang == 0 ? "ja" : "en") + "_" + pg[0] + "_p" + pg[1];
                at(t, mc -> shot(mc, n));
                t += 2;
            }
        }
        at(t, mc -> {
            Modules.langChoice.index = 0;
            mc.displayGuiScreen(null);
        });
        t += 4;
        // custom stars off again: the game's own stars are built back
        at(t, mc -> set(-1, -1));
        t += 10;
        at(t, mc -> check(CustomSky.builtStars().isEmpty(), "module off: the game's own stars are back (builds=" + CustomSky.starBuilds + ")"));
        // hooks: every one must have run (with OptiFine loaded)
        at(t + 1, mc -> {
            check(ColorGrading.gameHookCalls > 0, "grading main hook (profiler gui) ran " + ColorGrading.gameHookCalls);
            check(ColorGrading.fallbackDrawn == 0, "grading backup hook never needed (" + ColorGrading.fallbackDrawn + ")");
            check(!ColorGrading.isBroken(), "grading program built");
            check(CustomSky.skyCalls > 0, "sky colour hook " + CustomSky.skyCalls);
            check(CustomSky.fogCalls > 0, "fog colour hook " + CustomSky.fogCalls);
            check(CustomSky.cloudCalls > 0, "cloud colour hook " + CustomSky.cloudCalls);
            check(CustomSky.starCalls > 0, "star brightness hook " + CustomSky.starCalls);
            check(CustomSky.sunsetCalls > 0, "sunset hook " + CustomSky.sunsetCalls);
            check(CustomSky.renderStarsCalls > 0, "own stars built " + CustomSky.renderStarsCalls + " (last " + CustomSky.lastStarVertices + " vertices)");
            check(CustomSky.sunMoonCalls > 0, "sun / moon size hook " + CustomSky.sunMoonCalls);
            LOG.info("looktune optifine hasSkyLayers method=" + OptiFineInfo.hasSkyLayersMethod() + " layers=" + OptiFineInfo.customSkyLayers(mc.theWorld)
                    + " fastRender=" + OptiFineInfo.isFastRender() + " shaders=" + OptiFineInfo.isShaders());
        });
        t += 4;
        // the Nether: overworld-only leaves it alone
        final int[] before = new int[3];
        at(t, mc -> {
            set(1, -1);
            final String name = mc.thePlayer.getName();
            server(s -> {
                EntityPlayerMP p = s.getConfigurationManager().getPlayerByUsername(name);
                if (p != null) s.getConfigurationManager().transferPlayerToDimension(p, -1, new NoPortal(s.worldServerForDimension(-1)));
            });
        });
        t += 80;
        at(t, mc -> {
            before[0] = CustomSky.fogCalls;
            before[1] = CustomSky.skyCalls;
            before[2] = CustomSky.sunsetCalls;
            LOG.info("looktune in dimension " + mc.theWorld.provider.getDimensionId() + ", star fill on the world change " + CustomSky.lastStarNanos / 1000 + " us (calls " + CustomSky.renderStarsCalls + ")");
        });
        t += 40;
        at(t, mc -> {
            shot(mc, "lt_nether_skyon");
            check(mc.theWorld.provider.getDimensionId() == -1 && CustomSky.fogCalls == before[0] && CustomSky.skyCalls == before[1],
                    "Nether untouched (dim " + mc.theWorld.provider.getDimensionId() + ", fog +" + (CustomSky.fogCalls - before[0]) + ", sky +" + (CustomSky.skyCalls - before[1]) + ")");
        });
        t += 4;
        at(t, mc -> {   // back to the overworld, so the save is not left in the Nether
            final String name = mc.thePlayer.getName();
            server(s -> {
                EntityPlayerMP p = s.getConfigurationManager().getPlayerByUsername(name);
                if (p == null) return;
                s.getConfigurationManager().transferPlayerToDimension(p, 0, new NoPortal(s.worldServerForDimension(0)));
                p.extinguish();
                p.setHealth(p.getMaxHealth());
                p.capabilities.disableDamage = false;
                p.sendPlayerAbilities();
                p.playerNetServerHandler.setPlayerLocation(CX + 0.5, CY, CZ + 0.5, 0f, 0f);
            });
        });
        t += 40;
        at(t, mc -> {
            allOff();
            if (fbWas != null) Modules.fullbright.enabled = fbWas;
            if (langWas >= 0) Modules.langChoice.index = langWas;
            dev.fzkc.fzhud.Config.save();   // closing a settings page saved the test values: put the saved file back
            pixelChecks(mc);
            LOG.info("looktune done fails=" + fails);
            mc.shutdown();
        });
    }

    private static final class NoPortal extends net.minecraft.world.Teleporter {
        NoPortal(WorldServer w) { super(w); }
        @Override public void placeInPortal(net.minecraft.entity.Entity e, float yaw) { e.setLocationAndAngles(0.5, 70, 0.5, yaw, 0f); }
        @Override public boolean placeInExistingPortal(net.minecraft.entity.Entity e, float yaw) { return true; }
        @Override public boolean makePortal(net.minecraft.entity.Entity e) { return true; }
        @Override public void removeStalePortalLocations(long t) { }
    }

    // ------------------------------------------------------------------ picture checks

    private static BufferedImage load(Minecraft mc, String name) {
        try {
            return ImageIO.read(new File(new File(mc.mcDataDir, "screenshots"), name + ".png"));
        } catch (Exception e) {
            return null;
        }
    }

    /** Mean absolute difference per channel (0..255) in a box given as fractions of the picture. */
    private static double diff(BufferedImage a, BufferedImage b, double x0, double y0, double x1, double y1) {
        if (a == null || b == null || a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) return -1;
        int w = a.getWidth(), h = a.getHeight();
        long sum = 0, n = 0;
        for (int y = (int) (y0 * h); y < (int) (y1 * h); y++) {
            for (int x = (int) (x0 * w); x < (int) (x1 * w); x++) {
                int p = a.getRGB(x, y), q = b.getRGB(x, y);
                sum += Math.abs(((p >> 16) & 255) - ((q >> 16) & 255)) + Math.abs(((p >> 8) & 255) - ((q >> 8) & 255)) + Math.abs((p & 255) - (q & 255));
                n += 3;
            }
        }
        return n == 0 ? -1 : sum / (double) n;
    }

    /** Pixel box (in GUI units of the 1.8 HUD) turned into fractions: the hotbar item in slot i. */
    private static double[] slot(Minecraft mc, int i) {
        net.minecraft.client.gui.ScaledResolution sr = new net.minecraft.client.gui.ScaledResolution(mc);
        double sw = sr.getScaledWidth(), sh = sr.getScaledHeight();
        double x = sw / 2 - 91 + 3 + i * 20 + 4, y = sh - 16 - 3 + 4;
        return new double[]{x / sw, y / sh, (x + 8) / sw, (y + 8) / sh};
    }

    private static void pixelChecks(Minecraft mc) {
        String[] times = {"noon", "sunset", "night"};
        for (String tn : times) {
            BufferedImage off = load(mc, "lt_" + tn + "_skyoff_gradeoff");
            for (int g = 1; g < GRADE.length; g++) {
                BufferedImage on = load(mc, "lt_" + tn + "_skyoff_" + GRADE[g]);
                double world = diff(off, on, 0, 0, 1, 0.7);
                // slot 1 holds a wool block: an opaque icon (the sword in slot 0 lets the world show between its pixels)
                double[] s1 = slot(mc, 1);
                double hud1 = diff(off, on, s1[0], s1[1], s1[2], s1[3]);
                check(world > 1.0, tn + " " + GRADE[g] + ": world changes (mean diff " + fmt(world) + ")");
                check(hud1 >= 0 && hud1 < 0.5, tn + " " + GRADE[g] + ": hotbar item keeps its colours (diff " + fmt(hud1) + ")");
            }
            for (int s = 1; s < SKY.length; s++) {
                BufferedImage on = load(mc, "lt_" + tn + "_sky" + SKY[s] + "_gradeoff");
                double sky = diff(off, on, 0, 0, 1, 0.3);
                check(sky > 1.0, tn + " sky " + SKY[s] + ": sky changes (mean diff " + fmt(sky) + ")");
            }
        }
        BufferedImage mOff = load(mc, "lt_menu_off"), mOn = load(mc, "lt_menu_on");
        net.minecraft.client.gui.ScaledResolution sr = new net.minecraft.client.gui.ScaledResolution(mc);
        double sw = sr.getScaledWidth(), sh = sr.getScaledHeight();
        double left = sw / 2 - 88, top = sh / 2 - 83;
        // plain grey of the inventory panel, right of the player picture, above the slots
        double gui = diff(mOff, mOn, (left + 100) / sw, (top + 60) / sh, (left + 168) / sw, (top + 78) / sh);
        double behind = diff(mOff, mOn, 0, 0, (left - 10) / sw, 0.5);
        check(gui >= 0 && gui < 0.5, "menu: the inventory panel keeps its colours (diff " + fmt(gui) + ")");
        check(behind > 1.0, "menu: the world behind it is graded (diff " + fmt(behind) + ")");
        LOG.info("looktune checks: " + checks.size() + ", fails " + fails);
    }

    private static String fmt(double d) {
        return String.format(Locale.ROOT, "%.2f", d);
    }

    // ------------------------------------------------------------------ fps

    private static final String[] FPS_NAMES = {"off", "grade_crisp", "sky_clear", "both"};

    private static void planFps() {
        at(0, LookTuneTest::setup);
        at(100, mc -> {
            yaw = 0f;
            pitch = -6f;
            setTime(mc, 6000);
        });
        int t = 160;
        for (int rep = 0; rep < 3; rep++) {
            for (int c = 0; c < 4; c++) {
                final int cfg = c, r = rep;
                at(t, mc -> {
                    if (cfg == 0) set(-1, -1);
                    else if (cfg == 1) set(-1, 1);
                    else if (cfg == 2) set(1, -1);
                    else set(1, 1);
                });
                t += 20;
                at(t, mc -> {
                    frameN = 0;
                    lastFrame = 0;
                    measuring = true;
                });
                t += 100;
                at(t, mc -> {
                    measuring = false;
                    report(FPS_NAMES[cfg], r);
                });
            }
        }
        at(t + 2, mc -> {
            for (int c = 0; c < 4; c++) {
                LOG.info(String.format(Locale.ROOT, "looktune fps summary %s: avg %.4f ms (%.0f fps), 1%%low %.0f fps, p99 %.3f ms (mean of 3)",
                        FPS_NAMES[c], fpsSum[c][0] / 3, 1000.0 / (fpsSum[c][0] / 3), fpsSum[c][1] / 3, fpsSum[c][2] / 3));
            }
            LOG.info(String.format(Locale.ROOT, "looktune fps cost: grading +%.4f ms, sky +%.4f ms, both +%.4f ms",
                    (fpsSum[1][0] - fpsSum[0][0]) / 3, (fpsSum[2][0] - fpsSum[0][0]) / 3, (fpsSum[3][0] - fpsSum[0][0]) / 3));
            allOff();
            if (fbWas != null) Modules.fullbright.enabled = fbWas;
            if (langWas >= 0) Modules.langChoice.index = langWas;
            dev.fzkc.fzhud.Config.save();   // closing a settings page saved the test values: put the saved file back
            LOG.info("looktune done fails=" + fails);
            mc.shutdown();
        });
    }

    private static void report(String name, int rep) {
        int n = frameN;
        if (n < 10) {
            LOG.info("looktune fps " + name + " rep " + rep + ": too few frames " + n);
            return;
        }
        float[] a = Arrays.copyOf(frameMs, n);
        double sum = 0;
        for (float f : a) sum += f;
        Arrays.sort(a);
        double avg = sum / n;
        int k = Math.max(1, n / 100);
        double worst = 0;
        for (int i = n - k; i < n; i++) worst += a[i];
        worst /= k;
        double p99 = a[Math.min(n - 1, (int) (n * 0.99))];
        fpsSum[Arrays.asList(FPS_NAMES).indexOf(name)][0] += avg;
        fpsSum[Arrays.asList(FPS_NAMES).indexOf(name)][1] += 1000.0 / worst;
        fpsSum[Arrays.asList(FPS_NAMES).indexOf(name)][2] += p99;
        LOG.info(String.format(Locale.ROOT, "looktune fps %s rep %d: frames %d, avg %.4f ms (%.0f fps), median %.4f ms, p99 %.3f ms, 1%%low %.0f fps",
                name, rep, n, avg, 1000.0 / avg, a[n / 2], p99, 1000.0 / worst));
    }

    // ------------------------------------------------------------------ shaders

    private static void planShaders() {
        at(0, LookTuneTest::setup);
        final int[] before = new int[4];
        at(100, mc -> {
            yaw = 0f;
            pitch = -6f;
            setTime(mc, 6000);
            set(1, 1);
        });
        at(200, mc -> {
            before[0] = ColorGrading.drawn;
            before[1] = CustomSky.skyCalls;
            before[2] = CustomSky.fogCalls;
            before[3] = CustomSky.sunsetCalls;
            LOG.info("looktune shaders=" + OptiFineInfo.isShaders());
        });
        at(260, mc -> shot(mc, "lt_shaders_modules_on"));
        at(262, mc -> set(-1, -1));
        at(280, mc -> shot(mc, "lt_shaders_modules_off"));
        at(282, mc -> {
            check(OptiFineInfo.isShaders(), "a shader pack is on in this run");
            check(ColorGrading.drawn == before[0], "shaders: grading drew nothing (+" + (ColorGrading.drawn - before[0]) + ")");
            check(CustomSky.skyCalls == before[1] && CustomSky.fogCalls == before[2], "shaders: sky hooks changed nothing (sky +" + (CustomSky.skyCalls - before[1]) + ", fog +" + (CustomSky.fogCalls - before[2]) + ")");
            check(CustomSky.builtStars().isEmpty(), "shaders: the game's own stars");
            allOff();
            if (fbWas != null) Modules.fullbright.enabled = fbWas;
            if (langWas >= 0) Modules.langChoice.index = langWas;
            dev.fzkc.fzhud.Config.save();   // closing a settings page saved the test values: put the saved file back
            LOG.info("looktune done fails=" + fails);
            mc.shutdown();
        });
    }
}
