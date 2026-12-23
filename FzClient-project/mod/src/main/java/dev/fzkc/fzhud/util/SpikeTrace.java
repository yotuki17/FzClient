package dev.fzkc.fzhud.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.RenderChunk;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Dev check (-Dfzclient.spikes=5.5, with any -Dfzclient.uitest): every frame longer than this many ms is written to the
 * log with what the game thread did in it: a client tick in it or not, garbage collection, rebuilt chunks, and where
 * the thread was (a sampler looks every 0.25 ms once a frame has gone on for a third of that time). At the end a list
 * of what the slow frames have in common. HitchWatch is the version for players (from 50 ms on, costs nothing).
 */
public final class SpikeTrace {
    private SpikeTrace() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-Spikes");
    private static final float LIMIT = Float.parseFloat(System.getProperty("fzclient.spikes", "0"));
    private static final long FROM_NS = (long) (LIMIT * 1e6 / 3);
    private static final int MAX_LINES = Integer.getInteger("fzclient.spikelines", 60);

    private static volatile long frameAt;
    private static volatile int frameNo;
    private static Thread main;
    private static long last;
    private static int ticksAt, chunksAt, lines, slow, frames;
    private static long gcCount, gcMs;
    private static final List<Object[]> stacks = new ArrayList<Object[]>();
    /** Over all slow frames: method -> ms above the limit's share it was in. */
    private static final Map<String, float[]> sum = new HashMap<String, float[]>();
    private static final Map<String, int[]> kinds = new HashMap<String, int[]>();

    public static boolean on() { return LIMIT > 0; }

    /** Start of every frame, on the game's thread. */
    public static void frame() {
        if (!on()) return;
        Minecraft mc = Minecraft.getMinecraft();
        long now = System.nanoTime();
        if (main == null) {
            main = Thread.currentThread();
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() { sample(); }
            }, "FzClient-SpikeTrace");
            t.setDaemon(true);
            t.start();
        }
        float ms = last == 0 ? 0 : (now - last) / 1e6f;
        long c = 0, g = 0;
        if (ms > LIMIT || (frameNo & 63) == 0) {
            for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans()) {
                c += Math.max(0, b.getCollectionCount());
                g += Math.max(0, b.getCollectionTime());
            }
        }
        if (mc.theWorld != null) frames++;
        if (ms > LIMIT && mc.theWorld != null) report(ms, Stamp.ticks - ticksAt, g - gcMs, c - gcCount, RenderChunk.renderChunksUpdated - chunksAt);
        if (c != 0) { gcCount = c; gcMs = g; }
        ticksAt = Stamp.ticks;
        chunksAt = RenderChunk.renderChunksUpdated;
        pictures(mc, ms > LIMIT && mc.theWorld != null);
        synchronized (stacks) { stacks.clear(); }
        frameNo++;
        last = System.nanoTime();
        frameAt = last;
    }

    private static Map<?, ?> textures;
    private static final Set<Object> known = new HashSet<Object>();

    /** Which pictures (textures) were loaded since the last frame: each is a read, a decode and an upload. */
    private static void pictures(Minecraft mc, boolean slow) {
        try {
            if (textures == null) {
                for (java.lang.reflect.Field f : net.minecraft.client.renderer.texture.TextureManager.class.getDeclaredFields()) {
                    if (f.getType() != Map.class) continue;
                    f.setAccessible(true);
                    Map<?, ?> m = (Map<?, ?>) f.get(mc.getTextureManager());
                    if (!m.isEmpty() && m.keySet().iterator().next() instanceof net.minecraft.util.ResourceLocation) textures = m;
                }
            }
            if (textures == null || textures.size() == known.size()) return;
            StringBuilder sb = new StringBuilder();
            for (Object k : textures.keySet()) if (known.add(k)) sb.append(' ').append(k);
            if (mc.theWorld != null && sb.length() > 0) LOG.info("new pictures" + (slow ? " in the slow frame:" : ":") + sb);
        } catch (Throwable e) {
            LOG.info("pictures: " + e);
        }
    }

    /** The frame going on now is not counted (a test did something slow in it itself). */
    public static void skip() { last = 0; }

    private static void sample() {
        long next = 0;
        while (true) {
            long now = System.nanoTime(), at = frameAt;
            if (at == 0 || now - at < FROM_NS || now < next) { Thread.yield(); continue; }
            next = now + 250_000L;
            int no = frameNo;
            StackTraceElement[] st = main.getStackTrace();
            synchronized (stacks) {
                if (no == frameNo && stacks.size() < 4000) stacks.add(new Object[]{now, st});
            }
        }
    }

    private static void report(float ms, int ticks, long gc, long gcs, int chunks) {
        slow++;
        List<StackTraceElement[]> l = new ArrayList<StackTraceElement[]>();
        synchronized (stacks) { for (Object[] o : stacks) l.add((StackTraceElement[]) o[1]); }
        Map<String, float[]> n = new HashMap<String, float[]>();   // count, depth sum
        for (StackTraceElement[] st : l) {
            Set<String> seen = new HashSet<String>();
            for (int i = 0; i < st.length; i++) {
                String c = st[i].getClassName();
                String k = c.substring(c.lastIndexOf('.') + 1) + "." + st[i].getMethodName();
                if (!seen.add(k)) continue;
                float[] v = n.get(k);
                if (v == null) n.put(k, v = new float[2]);
                v[0]++;
                v[1] += st.length - i;
            }
        }
        String kind = gcs > 0 ? "gc" : (ticks > 0 ? "tick" : "no tick") + (chunks > 0 ? "+chunks" : "");
        int[] kc = kinds.get(kind);
        if (kc == null) kinds.put(kind, kc = new int[1]);
        kc[0]++;
        List<Map.Entry<String, float[]>> e = sorted(n);
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, float[]> x : e) {
            float share = x.getValue()[0] / Math.max(1, l.size());
            float[] v = sum.get(x.getKey());
            if (v == null) sum.put(x.getKey(), v = new float[2]);
            v[0] += share * ms;
            v[1]++;
            if (share > 0.97f && x.getValue()[1] / x.getValue()[0] < 14) continue;   // the game loop around everything
            if (share < 0.12f || shown >= 14) continue;
            shown++;
            sb.append(" | ").append(Math.round(share * 100)).append("% ").append(x.getKey());
        }
        if (lines++ < MAX_LINES)
            LOG.info(String.format(Locale.ROOT, "%.1f ms %s ticks=%d gc=%d ms chunks=%d samples=%d deepest: %s%s", ms, kind, ticks, gc, chunks, l.size(), deepest(l), sb));
    }

    /** Follows the way most samples went, from the game loop inwards, and names the last few methods of it. */
    private static String deepest(List<StackTraceElement[]> l) {
        List<String> way = new ArrayList<String>();
        List<StackTraceElement[]> now = l;
        for (int d = 0; ; d++) {
            Map<String, List<StackTraceElement[]>> by = new HashMap<String, List<StackTraceElement[]>>();
            String best = null;
            for (StackTraceElement[] st : now) {
                int i = st.length - 1 - d;
                if (i < 0) continue;
                String c = st[i].getClassName(), k = c.substring(c.lastIndexOf('.') + 1) + "." + st[i].getMethodName();
                List<StackTraceElement[]> g = by.get(k);
                if (g == null) by.put(k, g = new ArrayList<StackTraceElement[]>());
                g.add(st);
                if (best == null || g.size() > by.get(best).size()) best = k;
            }
            if (best == null || by.get(best).size() < Math.max(2, l.size() * 0.35f)) break;
            now = by.get(best);
            way.add(best);
        }
        StringBuilder sb = new StringBuilder(now.size() + "/" + l.size());
        for (int i = Math.max(0, way.size() - 6); i < way.size(); i++) sb.append(" > ").append(way.get(i));
        return sb.toString();
    }

    private static List<Map.Entry<String, float[]>> sorted(Map<String, float[]> m) {
        List<Map.Entry<String, float[]>> l = new ArrayList<Map.Entry<String, float[]>>(m.entrySet());
        Collections.sort(l, (a, b) -> {
            int c = Float.compare(b.getValue()[0], a.getValue()[0]);
            return c != 0 ? c : Float.compare(a.getValue()[1] / a.getValue()[0], b.getValue()[1] / b.getValue()[0]);
        });
        return l;
    }

    /** What the slow frames so far have in common; then starts again. */
    public static void summary(String name) {
        if (!on()) return;
        StringBuilder k = new StringBuilder();
        for (Map.Entry<String, int[]> x : kinds.entrySet()) k.append(' ').append(x.getKey()).append('=').append(x.getValue()[0]);
        LOG.info(String.format(Locale.ROOT, "%s: %d of %d frames over %.1f ms:%s", name, slow, frames, LIMIT, k));
        List<Map.Entry<String, float[]>> l = new ArrayList<Map.Entry<String, float[]>>(sum.entrySet());
        Collections.sort(l, (a, b) -> Float.compare(b.getValue()[0], a.getValue()[0]));
        int shown = 0;
        for (Map.Entry<String, float[]> x : l) {
            if (shown++ >= 60) break;
            LOG.info(String.format(Locale.ROOT, "  %7.1f ms in %3d frames  %s", x.getValue()[0], (int) x.getValue()[1], x.getKey()));
        }
        sum.clear();
        kinds.clear();
        slow = frames = lines = 0;
    }
}
