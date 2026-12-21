package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.S3BPacketScoreboardObjective;
import net.minecraft.scoreboard.IScoreObjectiveCriteria;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.ServerConfigurationManager;
import net.minecraft.world.Teleporter;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Dev check (-Dfzclient.uitest=worldhitch): how long the game stalls when the server moves you to another world,
 * the way a Hypixel transfer does (a Respawn into another dimension and straight back, so the client builds a new
 * world twice). The singleplayer server moves the player 0 -> -1 -> 0 every 4 s; each switch is measured as the
 * longest frame in the 3 s after it. Groups switch suspects on and off (item cache, the terrain screen, every
 * FzClient module), and "split" leaves the in-between world up for a few ticks so it gets drawn (with a shader pack
 * that has its own nether folder this is what makes OptiFine reload its shaders twice). A sampler thread records
 * where the game thread was during the slow frames. At the end the Hypixel scoreboard error flood (40 "remove"
 * packets for objectives the client never had) is timed with the fix off and on.
 */
public final class WorldHitchTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    /** -Dfzclient.whplan=base,split,... picks the switches (default: every group). */
    private static final String[] PLAN = System.getProperty("fzclient.whplan", "base,base,base,noitemcache,noitemcache,noitemcache,"
            + "terrain,terrain,terrain,fzoff,fzoff,fzoff,split,split,split,base,base").split(",");
    private static final int FIRST = 60, EVERY = 80, WINDOW = 60, SPLIT_TICKS = 4;
    private static final float SLOW_MS = 50f;

    private static String name;
    private static int at = -1, idx = -1;
    private static long lastFrame;
    private static Object lastWorld;
    private static boolean measuring;
    private static float maxFrame, stallMs, maxTickGap, tickStall;
    private static long lastTick;
    private static final StringBuilder releases = new StringBuilder();
    private static int frames, slow, worldChanges, uninits;
    private static Boolean shaderInit;
    private static final Map<String, List<float[]>> results = new HashMap<String, List<float[]>>();
    private static final Map<String, Map<String, Integer>> chains = new HashMap<String, Map<String, Integer>>();
    private static final Map<String, Map<String, Integer>> fzFrames = new HashMap<String, Map<String, Integer>>();
    private static final Map<Module, Boolean> savedEnabled = new HashMap<Module, Boolean>();
    private static Sampler sampler;
    private static Boolean itemCacheWas, holdWas;
    private static int holdsAt;
    private static volatile long npeStart, npeEnd;

    private WorldHitchTest() {}

    // ---------------------------------------------------------------- frames

    public static void frame(TickEvent.RenderTickEvent e) {
        if (e.phase != TickEvent.Phase.START) return;
        Minecraft mc = Minecraft.getMinecraft();
        long now = System.nanoTime();
        float ms = lastFrame == 0 ? 0 : (now - lastFrame) / 1e6f;
        lastFrame = now;
        if (mc.theWorld != lastWorld) {
            lastWorld = mc.theWorld;
            if (measuring) worldChanges++;
        }
        Boolean init = shaderInit();
        if (init != null) {
            if (measuring && shaderInit != null && shaderInit && !init) uninits++;
            shaderInit = init;
        }
        if (sampler != null) {
            List<StackTraceElement[]> got = sampler.drain();
            if (measuring && ms > SLOW_MS) for (StackTraceElement[] st : got) note(st);
        }
        if (!measuring) return;
        frames++;
        if (ms > maxFrame) maxFrame = ms;
        if (ms > SLOW_MS) slow++;
        if (ms > 16.7f) stallMs += ms - 16.7f;
    }

    /** OptiFine's own "shaders are set up" flag, read only (null without OptiFine or without a shader pack). */
    private static Boolean shaderInit() {
        try {
            Class<?> c = Class.forName("net.optifine.shaders.Shaders");
            if (!c.getField("shaderPackLoaded").getBoolean(null)) return null;
            return c.getField("isShaderPackInitialized").getBoolean(null);
        } catch (Throwable t) { return null; }
    }

    private static void note(StackTraceElement[] st) {
        String group = PLAN[idx];
        // the call chain below the game loop: which part of the frame the time went to
        int loop = -1;
        for (int i = st.length - 1; i >= 0; i--) {
            if (st[i].getClassName().equals("net.minecraft.client.Minecraft") && (st[i].getMethodName().equals("func_71411_J") || st[i].getMethodName().equals("runGameLoop"))) { loop = i; break; }
        }
        // inside a packet handler: start at the handler, so the chain shows what the handler spent its time on
        for (int i = loop - 1; i >= 0; i--) if (st[i].getClassName().endsWith("NetHandlerPlayClient")) { loop = i + 1; break; }
        StringBuilder b = new StringBuilder();
        for (int i = loop - 1, n = 0; i >= 0 && n < 6; i--) {
            String c = st[i].getClassName();
            if (c.startsWith("java.") || c.startsWith("sun.") || c.startsWith("com.google")) continue;
            if (b.length() > 0) b.append(" > ");
            b.append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(st[i].getMethodName());
            n++;
        }
        if (st.length > 0) b.append("  [top ").append(st[0].getClassName().substring(st[0].getClassName().lastIndexOf('.') + 1)).append('.').append(st[0].getMethodName()).append(']');
        add(chains, group, b.toString());
        for (StackTraceElement el : st) {
            String c = el.getClassName();
            if (c.startsWith("dev.fzkc") && !c.contains("WorldHitchTest") && !c.contains("DevTest")) {
                add(fzFrames, group, c.substring(c.lastIndexOf('.') + 1) + "." + el.getMethodName());
                break;
            }
        }
    }

    private static void add(Map<String, Map<String, Integer>> m, String group, String key) {
        Map<String, Integer> g = m.get(group);
        if (g == null) m.put(group, g = new HashMap<String, Integer>());
        Integer v = g.get(key);
        g.put(key, v == null ? 1 : v + 1);
    }

    // ---------------------------------------------------------------- client tick

    public static void tick(Minecraft mc, int w) {
        final MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;
        // the game thread's longest stand-still, also while the world is not drawn (no render ticks then)
        long nowTick = System.nanoTime();
        if (measuring && lastTick != 0) {
            float gapMs = (nowTick - lastTick) / 1e6f;
            maxTickGap = Math.max(maxTickGap, gapMs);
            if (gapMs > 50f) tickStall += gapMs - 50f;
        }
        lastTick = nowTick;
        if (!dev.fzkc.fzhud.feature.WorldSwapHold.released.isEmpty()) {
            if (measuring) releases.append(releases.length() > 0 ? "," : "").append(dev.fzkc.fzhud.feature.WorldSwapHold.released);
            dev.fzkc.fzhud.feature.WorldSwapHold.released = "";
        }
        if (w == 20) {
            name = mc.thePlayer.getName();
            server.addScheduledTask(() -> {
                EntityPlayerMP p = server.getConfigurationManager().getPlayerByUsername(name);
                if (p == null) return;
                p.setGameType(net.minecraft.world.WorldSettings.GameType.CREATIVE);
                p.capabilities.isFlying = true;
                p.sendPlayerAbilities();
            });
            sampler = new Sampler(Thread.currentThread());
            sampler.start();
            LOG.info("worldhitch start, shaders " + (shaderInit() == null ? "off" : "on"));
        }
        int k = (w - FIRST) / EVERY;
        int r = (w - FIRST) % EVERY;
        if (w >= FIRST && k < PLAN.length) {
            if (r == 0) {
                end(mc);
                idx = k;
                setup(PLAN[k]);
                maxFrame = stallMs = maxTickGap = tickStall = 0;
                releases.setLength(0);
                frames = slow = worldChanges = uninits = 0;
                measuring = true;
                sampler.armed = true;
                holdsAt = dev.fzkc.fzhud.feature.WorldSwapHold.holds;
                if (bungee(PLAN[k])) fakeRespawn(mc, server, -1);   // the proxy's stand-in world: only the client hears of it
                else bounce(server, !"split".equals(PLAN[k]));
            }
            if (r == SPLIT_TICKS && ("split".equals(PLAN[k]) || bungee(PLAN[k]))) back(server);
            if (r == WINDOW) end(mc);
        }
        int done = FIRST + PLAN.length * EVERY;
        if (w == done) {
            end(mc);
            restore();
            sampler.armed = false;
            summary();
        }
        if (w == done + 10) npeFlood(mc, false);
        if (w == done + 50) npeFlood(mc, true);
        if (w == done + 70) {
            // what one rebuild of the chunk renderers costs (the game does it for every new world)
            float[] t = new float[3];
            for (int i = 0; i < 3; i++) {
                long a = System.nanoTime();
                mc.renderGlobal.loadRenderers();
                t[i] = (System.nanoTime() - a) / 1e6f;
            }
            LOG.info(String.format(Locale.ROOT, "worldhitch RESULT loadRenderers: %.1f / %.1f / %.1f ms (render distance %d)",
                    t[0], t[1], t[2], mc.gameSettings.renderDistanceChunks));
        }
        if (w == done + 90) {
            LOG.info("worldhitch RESULT done");
            mc.shutdown();
        }
    }

    private static void end(Minecraft mc) {
        if (!measuring) return;
        measuring = false;
        sampler.armed = false;
        String g = PLAN[idx];
        List<float[]> l = results.get(g);
        if (l == null) results.put(g, l = new ArrayList<float[]>());
        l.add(new float[]{maxFrame, stallMs, slow, frames, worldChanges, uninits, maxTickGap, tickStall});
        LOG.info(String.format(Locale.ROOT, "worldhitch RESULT switch %d %s: longest frame %.1f ms, stall %.0f ms, frames>50ms %d, frames %d, world changes %d, shader reloads %d, held %d (released by %s), longest tick gap %.1f ms, ticks late in all %.0f ms",
                idx + 1, g, maxFrame, stallMs, slow, frames, worldChanges, uninits, dev.fzkc.fzhud.feature.WorldSwapHold.holds - holdsAt, releases.length() == 0 ? "-" : releases, maxTickGap, tickStall));
        restore();
    }

    private static void setup(String g) {
        savedEnabled.clear();
        itemCacheWas = Modules.optItemCache.value;
        if ("noitemcache".equals(g)) Modules.optItemCache.value = false;
        if ("terrain".equals(g)) save(Modules.noLoading, false);
        if ("fzoff".equals(g)) for (Module m : Modules.FEATURES) save(m, false);
        holdWas = Modules.noLoadingShaderHold.value;
        if ("nohold".equals(g)) Modules.noLoadingShaderHold.value = false;
    }

    private static void save(Module m, boolean on) {
        if (!savedEnabled.containsKey(m)) savedEnabled.put(m, m.enabled);
        m.enabled = on;
    }

    private static void restore() {
        if (itemCacheWas != null) Modules.optItemCache.value = itemCacheWas;
        itemCacheWas = null;
        if (holdWas != null) Modules.noLoadingShaderHold.value = holdWas;
        holdWas = null;
        for (Map.Entry<Module, Boolean> e : savedEnabled.entrySet()) e.getKey().enabled = e.getValue();
        savedEnabled.clear();
    }

    // ---------------------------------------------------------------- the move

    /** Puts the player where the old world had him (scaled), no portal search or building. */
    private static final class NoPortal extends Teleporter {
        NoPortal(WorldServer w) { super(w); }
        @Override public void placeInPortal(Entity e, float yaw) { }
        @Override public boolean placeInExistingPortal(Entity e, float yaw) { return true; }
        @Override public boolean makePortal(Entity e) { return true; }
        @Override public void removeStalePortalLocations(long t) { }
    }

    private static void bounce(final MinecraftServer server, final boolean straightBack) {
        server.addScheduledTask(() -> {
            ServerConfigurationManager cm = server.getConfigurationManager();
            EntityPlayerMP p = cm.getPlayerByUsername(name);
            if (p == null) return;
            cm.transferPlayerToDimension(p, -1, new NoPortal(server.worldServerForDimension(-1)));
            if (straightBack) cm.transferPlayerToDimension(p, 0, new NoPortal(server.worldServerForDimension(0)));
        });
    }

    /** "bungee" / "nohold": the move a proxy makes (stand-in world without a position, then the real one). */
    private static boolean bungee(String g) { return "bungee".equals(g) || "nohold".equals(g); }

    /** A Respawn only the client gets, handed over from another thread like a real packet. */
    private static void fakeRespawn(final Minecraft mc, final MinecraftServer server, final int dim) {
        final NetHandlerPlayClient nh = mc.getNetHandler();
        final net.minecraft.network.play.server.S07PacketRespawn p = new net.minecraft.network.play.server.S07PacketRespawn(dim,
                mc.theWorld.getDifficulty(), mc.theWorld.getWorldInfo().getTerrainType(), mc.playerController.getCurrentGameType());
        server.addScheduledTask(() -> {
            // a proxy's old server is gone by now: this one must not answer the stand-in player's moves with a
            // position (it would end the stand-in early). Not moved yet = its moves are ignored until it is back.
            EntityPlayerMP pl = server.getConfigurationManager().getPlayerByUsername(name);
            if (pl != null) {
                try {
                    java.lang.reflect.Field f = net.minecraftforge.fml.relauncher.ReflectionHelper.findField(net.minecraft.network.NetHandlerPlayServer.class, "hasMoved", "field_147380_r");
                    f.setBoolean(pl.playerNetServerHandler, false);
                } catch (Throwable t) { LOG.info("worldhitch hasMoved " + t); }
            }
            new Thread(() -> {
                try { p.processPacket(nh); } catch (Throwable ignored) { /* ThreadQuickExitException: queued for the game thread */ }
            }, "FzClient-WorldHitchNet").start();
        });
    }

    /** The real world again (also when the server still has the player there: it then sends everything anew). */
    private static void back(final MinecraftServer server) {
        server.addScheduledTask(() -> {
            ServerConfigurationManager cm = server.getConfigurationManager();
            EntityPlayerMP p = cm.getPlayerByUsername(name);
            if (p != null) cm.transferPlayerToDimension(p, 0, new NoPortal(server.worldServerForDimension(0)));
        });
    }

    // ---------------------------------------------------------------- the scoreboard error flood

    /**
     * The way the packets really come: the network thread hands each one to the game thread (checkThreadAndEnqueue),
     * and the game thread's task runner logs the exception with its whole stack.
     */
    private static void npeFlood(final Minecraft mc, final boolean fix) {
        final NetHandlerPlayClient nh = mc.getNetHandler();
        Boolean was = fixSetting(fix);
        if (was == null && fix) { LOG.info("worldhitch RESULT scoreboard fix: no such setting"); return; }
        Thread t = new Thread(() -> {
            mc.addScheduledTask(() -> { npeStart = System.nanoTime(); });
            for (int i = 0; i < 40; i++) {
                S3BPacketScoreboardObjective p = new S3BPacketScoreboardObjective(new ScoreObjective(new Scoreboard(), "fzgone" + i, IScoreObjectiveCriteria.DUMMY), 1);
                try { p.processPacket(nh); } catch (Throwable ignored) { /* ThreadQuickExitException: queued for the game thread */ }
            }
            mc.addScheduledTask(() -> {
                npeEnd = System.nanoTime();
                LOG.info(String.format(Locale.ROOT, "worldhitch RESULT scoreboard flood (40 packets), fix %s: %.1f ms on the game thread",
                        fix ? "on" : "off", (npeEnd - npeStart) / 1e6));
            });
        }, "FzClient-WorldHitchNet");
        t.start();
    }

    /** Sets the scoreboard fix if this build has it; the old value, null without the setting. */
    private static Boolean fixSetting(boolean on) {
        try {
            Object s = Modules.class.getField("fixScoreboard").get(null);
            java.lang.reflect.Field f = s.getClass().getField("value");
            boolean old = f.getBoolean(s);
            f.setBoolean(s, on);
            return old;
        } catch (Throwable t) { return null; }
    }

    // ---------------------------------------------------------------- report

    private static void summary() {
        List<String> groups = new ArrayList<String>();
        for (String g : PLAN) if (!groups.contains(g)) groups.add(g);
        for (String g : groups) {
            List<float[]> l = results.get(g);
            if (l == null) continue;
            float max = 0, sumMax = 0, sumStall = 0;
            int ch = 0, un = 0;
            float gap = 0, late = 0;
            for (float[] a : l) { max = Math.max(max, a[0]); sumMax += a[0]; sumStall += a[1]; ch += (int) a[4]; un += (int) a[5]; gap += a[6]; late += a[7]; }
            LOG.info(String.format(Locale.ROOT, "worldhitch RESULT group %s: %d switches, longest frame avg %.1f ms (max %.1f), stall avg %.0f ms, world changes %d, shader reloads %d, longest tick gap avg %.1f ms, ticks late avg %.0f ms",
                    g, l.size(), sumMax / l.size(), max, sumStall / l.size(), ch, un, gap / l.size(), late / l.size()));
            top(g, "where", chains.get(g), 8);
            top(g, "fz", fzFrames.get(g), 6);
        }
    }

    private static void top(String g, String what, Map<String, Integer> m, int n) {
        if (m == null) { LOG.info("worldhitch " + g + " " + what + ": no samples"); return; }
        List<Map.Entry<String, Integer>> l = new ArrayList<Map.Entry<String, Integer>>(m.entrySet());
        Collections.sort(l, (a, b) -> b.getValue() - a.getValue());
        int total = 0;
        for (Map.Entry<String, Integer> e : l) total += e.getValue();
        LOG.info("worldhitch " + g + " " + what + " samples in slow frames: " + total);
        for (int i = 0; i < Math.min(n, l.size()); i++) LOG.info("worldhitch " + g + " " + what + "   " + l.get(i).getValue() + "  " + l.get(i).getKey());
    }

    /** Stack samples of the game thread every 2 ms while armed. */
    private static final class Sampler extends Thread {
        private final Thread target;
        volatile boolean armed;
        private final ConcurrentLinkedQueue<StackTraceElement[]> q = new ConcurrentLinkedQueue<StackTraceElement[]>();

        Sampler(Thread target) {
            super("FzClient-WorldHitchSampler");
            this.target = target;
            setDaemon(true);
        }

        List<StackTraceElement[]> drain() {
            List<StackTraceElement[]> l = new ArrayList<StackTraceElement[]>();
            StackTraceElement[] s;
            while ((s = q.poll()) != null) l.add(s);
            return l;
        }

        @Override public void run() {
            while (true) {
                if (!armed) { try { Thread.sleep(5); } catch (InterruptedException e) { return; } }
                else { long until = System.nanoTime() + 1_000_000L; while (System.nanoTime() < until) { /* spin: Windows sleeps in 15 ms steps */ } }
                if (armed) q.add(target.getStackTrace());
                else q.clear();
            }
        }
    }
}
