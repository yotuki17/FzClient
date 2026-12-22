package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.feature.ColorGrading;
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
 * Dev check (-Dfzclient.uitest=looktune): Color Grading.
 * <ul>
 * <li>default phase: builds a small colourful scene on a floating platform (grass, trees, water, wool, sand, clay),
 *     then takes pictures of every grading preset at noon, sunset and night, a menu over
 *     the world, F1, and the settings pages in Japanese and English. Checks with the saved pictures that the HUD and
 *     the menu keep their colours and the world changes; checks that every hook ran.</li>
 * <li>-Dfzclient.lookphase=fps: frame times with grading off and on (3 blocks each, interleaved).</li>
 * <li>-Dfzclient.lookphase=shaders (start the test game with a shader pack): grading switches itself off; a trip to the Nether and back is timed (shader reload).</li>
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

    /** grading preset (-1 = module off). */
    private static void set(int grade) {
        Modules.colorGrade.enabled = grade >= 0;
        if (grade >= 0) Modules.gradePreset.index = grade;
    }

    private static void allOff() {
        Modules.colorGrade.enabled = false;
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
        Modules.optBgFps.value = false;   // the test window is usually not in front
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
                set(-1);
            });
            t += 40;
            for (int gi = -1; gi < GRADE.length; gi++) {
                if (gi == 0) continue;   // 標準 draws nothing (checked below)
                final int g = gi;
                at(t, mc -> set(g));
                final String n = "lt_" + timeName[i] + "_" + (g < 0 ? "gradeoff" : GRADE[g]);
                t += 10;
                at(t, mc -> shot(mc, n));
                t += 2;
            }
        }
        // noon again: menu over the world, F1, neutral preset
        at(t, mc -> {
            yaw = 0f;
            pitch = -6f;
            setTime(mc, 6000);
            set(-1);
            mc.displayGuiScreen(new GuiInventory(mc.thePlayer));
        });
        t += 30;
        at(t, mc -> shot(mc, "lt_menu_off"));
        t += 2;
        at(t, mc -> set(1));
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
            set(0);   // 標準: neutral, nothing is drawn
            drawnAt[0] = ColorGrading.drawn;
        });
        t += 20;
        at(t, mc -> check(ColorGrading.drawn == drawnAt[0], "neutral preset draws nothing (" + (ColorGrading.drawn - drawnAt[0]) + " frames)"));
        // the settings pages, both languages
        final String[][] pages = {{"colorgrade", "0"}, {"colorgrade", "1"}};
        for (int li = 0; li < 2; li++) {
            final int lang = li;
            for (final String[] pg : pages) {
                at(t, mc -> {
                    Modules.langChoice.index = lang;
                    set(1);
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
            check(SettingsScreen.devOpen("customsky", null) == null, "Custom Sky is gone from the settings");
            mc.displayGuiScreen(null);
        });
        t += 4;
        // hooks: every one must have run (with OptiFine loaded)
        at(t + 1, mc -> {
            check(ColorGrading.gameHookCalls > 0, "grading main hook (profiler gui) ran " + ColorGrading.gameHookCalls);
            check(ColorGrading.fallbackDrawn == 0, "grading backup hook never needed (" + ColorGrading.fallbackDrawn + ")");
            check(!ColorGrading.isBroken(), "grading program built");
            LOG.info("looktune optifine fastRender=" + OptiFineInfo.isFastRender() + " shaders=" + OptiFineInfo.isShaders());
        });
        t += 10;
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
            BufferedImage off = load(mc, "lt_" + tn + "_gradeoff");
            for (int g = 1; g < GRADE.length; g++) {
                BufferedImage on = load(mc, "lt_" + tn + "_" + GRADE[g]);
                double world = diff(off, on, 0, 0, 1, 0.7);
                // slot 1 holds a wool block: an opaque icon (the sword in slot 0 lets the world show between its pixels)
                double[] s1 = slot(mc, 1);
                double hud1 = diff(off, on, s1[0], s1[1], s1[2], s1[3]);
                check(world > 1.0, tn + " " + GRADE[g] + ": world changes (mean diff " + fmt(world) + ")");
                check(hud1 >= 0 && hud1 < 0.5, tn + " " + GRADE[g] + ": hotbar item keeps its colours (diff " + fmt(hud1) + ")");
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

    private static final String[] FPS_NAMES = {"off", "grade_crisp"};

    private static void planFps() {
        at(0, LookTuneTest::setup);
        at(100, mc -> {
            yaw = 0f;
            pitch = -6f;
            setTime(mc, 6000);
        });
        int t = 160;
        for (int rep = 0; rep < 3; rep++) {
            for (int c = 0; c < FPS_NAMES.length; c++) {
                final int cfg = c, r = rep;
                at(t, mc -> set(cfg == 0 ? -1 : 1));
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
            for (int c = 0; c < FPS_NAMES.length; c++) {
                LOG.info(String.format(Locale.ROOT, "looktune fps summary %s: avg %.4f ms (%.0f fps), 1%%low %.0f fps, p99 %.3f ms (mean of 3)",
                        FPS_NAMES[c], fpsSum[c][0] / 3, 1000.0 / (fpsSum[c][0] / 3), fpsSum[c][1] / 3, fpsSum[c][2] / 3));
            }
            LOG.info(String.format(Locale.ROOT, "looktune fps cost: grading +%.4f ms", (fpsSum[1][0] - fpsSum[0][0]) / 3));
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
        int slot = Arrays.asList(FPS_NAMES).indexOf(name);
        if (slot >= 0) {
            fpsSum[slot][0] += avg;
            fpsSum[slot][1] += 1000.0 / worst;
            fpsSum[slot][2] += p99;
        }
        LOG.info(String.format(Locale.ROOT, "looktune fps %s rep %d: frames %d, avg %.4f ms (%.0f fps), median %.4f ms, p99 %.3f ms, 1%%low %.0f fps, max %.1f ms",
                name, rep, n, avg, 1000.0 / avg, a[n / 2], p99, 1000.0 / worst, a[n - 1]));
    }

    // ------------------------------------------------------------------ shaders

    private static void travel(Minecraft mc, final int dim) {
        final String name = mc.thePlayer.getName();
        server(s -> {
            EntityPlayerMP p = s.getConfigurationManager().getPlayerByUsername(name);
            if (p == null || p.dimension == dim) return;
            s.getConfigurationManager().transferPlayerToDimension(p, dim, new NoPortal(s.worldServerForDimension(dim)));
            p.extinguish();
            p.setHealth(p.getMaxHealth());
            if (dim == 0) p.playerNetServerHandler.setPlayerLocation(CX + 0.5, CY, CZ + 0.5, 0f, 0f);
        });
    }

    /**
     * With a shader pack on: grading switches itself off, the frame rate in the overworld, and the longest frame of
     * each trip to another dimension and back (a pack with a folder per dimension makes OptiFine rebuild every shader
     * on such a trip; Hypixel's limbo is the End).
     */
    private static void planShaders() {
        at(0, LookTuneTest::setup);
        final int[] before = new int[1];
        at(100, mc -> {
            yaw = 0f;
            pitch = -6f;
            setTime(mc, 6000);
            set(1);
        });
        at(200, mc -> {
            before[0] = ColorGrading.drawn;
            LOG.info("looktune shaders=" + OptiFineInfo.isShaders());
        });
        at(260, mc -> shot(mc, "lt_shaders_grade_on"));
        at(262, mc -> {
            check(OptiFineInfo.isShaders(), "a shader pack is on in this run");
            check(ColorGrading.drawn == before[0], "shaders: grading drew nothing (+" + (ColorGrading.drawn - before[0]) + ")");
            set(-1);
        });
        int t = 280;
        for (int rep = 0; rep < 3; rep++) {   // the overworld frame rate
            final int r = rep;
            at(t, mc -> { frameN = 0; lastFrame = 0; measuring = true; });
            t += 100;
            at(t, mc -> { measuring = false; report("shader_overworld", r); });
            t += 5;
        }
        final int[] trips = {1, -1, 1};   // the End (limbo), the Nether, the End again
        for (int i = 0; i < trips.length; i++) {
            final int dim = trips[i], n = i;
            at(t, mc -> { frameN = 0; lastFrame = 0; measuring = true; travel(mc, dim); });
            t += 120;
            at(t, mc -> {
                LOG.info("looktune trip " + n + " now in dimension " + mc.theWorld.provider.getDimensionId());
                travel(mc, 0);
            });
            t += 120;
            at(t, mc -> {
                measuring = false;
                report("shader_trip" + n + "_dim" + dim, 0);
                check(mc.theWorld.provider.getDimensionId() == 0, "trip " + n + " came back to the overworld");
            });
            t += 5;
        }
        at(t, mc -> shot(mc, "lt_shaders_back"));
        at(t + 2, mc -> {
            check(OptiFineInfo.isShaders(), "shaders still on after the trips");
            allOff();
            if (fbWas != null) Modules.fullbright.enabled = fbWas;
            if (langWas >= 0) Modules.langChoice.index = langWas;
            dev.fzkc.fzhud.Config.save();
            LOG.info("looktune done fails=" + fails);
            mc.shutdown();
        });
    }
}
