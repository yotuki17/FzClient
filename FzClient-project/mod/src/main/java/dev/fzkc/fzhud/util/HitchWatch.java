package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

/**
 * Hitch recorder (Performance → "カクつきの原因をログに記録する"): finds out where the game was when a frame took long
 * (a lobby that freezes for a moment), and writes it to the log with the tag FzClient-Hitch.
 * <p>
 * The client thread only stamps the start of every frame (one nanoTime and a few field writes, nothing allocated).
 * A daemon thread wakes every 5 ms; once the current frame has gone on for 60 ms it takes the client thread's stack
 * every 5 ms until the frame is over. A frame of at least the threshold (default 100 ms) is then logged as one small
 * group of lines: how long, where the game was (world change, menu, players), garbage collection during it, how much
 * of it the client thread was actually busy, and the hottest stack frames. At most one group a second; the rest are
 * counted and summed up in one line. Waiting on purpose (the FPS caps) does not count as a hitch.
 */
public final class HitchWatch {
    private HitchWatch() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-Hitch");
    private static final long WAKE_NS = 5_000_000L;
    private static final long SAMPLE_FROM_NS = 60_000_000L;
    private static final long LOG_EVERY_NS = 1_000_000_000L;
    private static final int TOP = 8, PER_SAMPLE = 6, FAST_SAMPLES = 200, MAX_SAMPLES = 2000;

    // ---------------------------------------------------------------- written by the client thread

    /** Start of the frame that is going on now (System.nanoTime, 0 = no frame yet). */
    private static volatile long frameStart;
    /** When a wait on purpose began (an FPS cap), 0 = not waiting. */
    private static volatile long idleSince;
    /** Time spent waiting on purpose in the frame going on now. */
    private static volatile long idleNs;
    /** A frame that was slow, handed to the watch thread (which clears it). */
    private static volatile Slow pending;

    // client thread only
    private static Thread client;
    private static long lastStart;
    private static Object lastWorld, lastGui;
    private static ThreadMXBean threads;
    /** The watch thread (for the dev test's cost numbers). */
    static volatile Thread watch;

    // ---------------------------------------------------------------- for the dev test (read anywhere)

    /** Groups logged so far, slow frames left out by the once-a-second limit, and the newest group's text. */
    public static volatile int logged, suppressed;
    public static volatile String lastText = "";
    public static volatile float lastMs;
    /** Watch thread wake-ups and the time spent working in them (for the dev test's cost numbers). */
    static volatile long wakes, workNs;

    /** On while Performance and its "hitchlog" switch are on. */
    public static boolean on() {
        return Modules.optimize.enabled && Modules.optHitchLog.get();
    }

    private static long thresholdNs() {
        return (long) (Modules.optHitchMs.get() * 1_000_000.0);
    }

    /** Start of every frame (RenderTickEvent START), on the client thread. */
    public static void frame() {
        long now = System.nanoTime();
        if (client == null) start();
        long s = lastStart, idle = idleNs;
        Minecraft mc = Minecraft.getMinecraft();
        if (s != 0 && now - s - idle >= thresholdNs() && on()) pending = slow(mc, s, now, idle);   // rare: may allocate
        lastWorld = mc.theWorld;
        lastGui = mc.currentScreen;
        lastStart = now;
        if (pictures != 0) {
            pictures = 0;
            picturesNs = longestNs = 0;
            longest = null;
        }
        idleNs = 0;
        frameStart = now;   // last: the watch thread reads this before pending
    }

    // pictures loaded in this frame (client thread)
    private static int pictures;
    private static long picturesNs, longestNs, pictureFrom;
    private static Object longest;

    /** A picture is about to be read from the resource packs (or another kind of texture to be set up). */
    public static void pictureStart() {
        pictureFrom = System.nanoTime();
    }

    public static void pictureEnd(Object at) {
        long t = System.nanoTime() - pictureFrom;
        pictures++;
        picturesNs += t;
        if (t > longestNs) {
            longestNs = t;
            longest = at;
        }
    }

    /** A wait on purpose (FPS cap) begins on the client thread: it is not counted as a hitch. */
    public static void idleStart() {
        idleSince = System.nanoTime();
    }

    /** ... and ends. */
    public static void idleEnd() {
        long t = idleSince;
        if (t == 0) return;
        idleNs += System.nanoTime() - t;
        idleSince = 0;
    }

    private static void start() {
        client = Thread.currentThread();
        try {
            ThreadMXBean t = ManagementFactory.getThreadMXBean();
            if (t.isCurrentThreadCpuTimeSupported() && t.isThreadCpuTimeEnabled()) threads = t;
        } catch (Throwable ignored) { }
        Thread w = new Thread(new Watch(client, threads), "FzClient-HitchWatch");
        w.setDaemon(true);   // never keeps the game alive
        w.setPriority(Thread.MAX_PRIORITY);
        w.start();
        watch = w;
    }

    /** What the client thread knows at the end of a slow frame. */
    private static final class Slow {
        long start, end, idle, cpuEnd = -1;
        String world, gui, where, pictures;
        int dim, players, entities;
        boolean shaders;
    }

    private static Slow slow(Minecraft mc, long s, long now, long idle) {
        Slow r = new Slow();
        r.start = s;
        r.end = now;
        r.idle = idle;
        if (threads != null) {
            try { r.cpuEnd = threads.getCurrentThreadCpuTime(); } catch (Throwable ignored) { }
        }
        WorldClient w = mc.theWorld;
        r.world = w == lastWorld ? "same" : lastWorld == null ? "joined" : w == null ? "left" : "changed";
        r.dim = w != null ? w.provider.getDimensionId() : 0;
        r.players = w != null ? w.playerEntities.size() : 0;
        r.entities = w != null ? w.loadedEntityList.size() : 0;
        Object g = mc.currentScreen;
        String was = name(lastGui), now2 = name(g);
        r.gui = g == lastGui || was.equals(now2) ? now2 : was + "->" + now2;
        r.where = w == null ? "menu" : mc.isSingleplayer() ? "sp" : "mp";
        r.shaders = OptiFineInfo.isShaders();
        if (picturesNs > 5_000_000L) {
            r.pictures = String.format(Locale.ROOT, "%d in %.0f ms, longest %.0f ms %s", pictures, picturesNs / 1e6, longestNs / 1e6, longest);
        }
        return r;
    }

    private static String name(Object o) {
        return o == null ? "none" : o.getClass().getSimpleName();
    }

    // ---------------------------------------------------------------- the watch thread

    private static final class Watch implements Runnable {
        private final Thread client;
        private final ThreadMXBean threads;
        private final GarbageCollectorMXBean[] gcs;

        // the frame being watched
        private long seen, gcBase, gcCountBase, gcLast, gcCountLast;
        private long sampledFrame, sampleAt, cpuAtSample = -1;
        private int samples, syncSamples;
        private final Map<StackTraceElement, int[]> hot = new HashMap<StackTraceElement, int[]>();   // count, depth sum
        private final Map<StackTraceElement, int[]> fz = new HashMap<StackTraceElement, int[]>();
        private final StackTraceElement[] once = new StackTraceElement[PER_SAMPLE + 2];

        // logging
        private long lastLog;
        private int total, held;
        private float heldMax;
        private String heldTop;
        private final long[] recent = new long[64];
        private int recentAt;

        Watch(Thread client, ThreadMXBean threads) {
            this.client = client;
            this.threads = threads;
            List<GarbageCollectorMXBean> l = ManagementFactory.getGarbageCollectorMXBeans();
            gcs = l.toArray(new GarbageCollectorMXBean[l.size()]);
            gcLast = gcTime();
            gcCountLast = gcCount();
        }

        @Override
        public void run() {
            try {
                loop();
            } catch (Throwable t) {
                LOG.warn("hitch watch stopped: " + t);
            }
        }

        private void loop() {
            while (client.isAlive()) {
                if (!on()) {
                    pending = null;
                    seen = 0;
                    reset(0);
                    flush(System.nanoTime(), true);
                    gcLast = gcTime();   // so the first frame after switching on again does not get all GC since then
                    gcCountLast = gcCount();
                    LockSupport.parkNanos(250_000_000L);
                    continue;
                }
                LockSupport.parkNanos(samples >= FAST_SAMPLES ? 4 * WAKE_NS : WAKE_NS);
                long now = System.nanoTime();
                long gc = gcTime(), gcN = gcCount();
                long fs = frameStart;   // before pending: the client thread writes pending first
                Slow r = pending;
                if (r != null) {
                    pending = null;
                    report(r, gc - gcBase, gcN - gcCountBase, r.start == sampledFrame, now);
                }
                if (fs != seen) {
                    // a new frame: GC counts from the last look, which was before this frame began
                    seen = fs;
                    gcBase = gcLast;
                    gcCountBase = gcCountLast;
                    reset(0);
                }
                gcLast = gc;
                gcCountLast = gcN;
                if (fs != 0) {
                    long since = idleSince;
                    long busy = now - fs - idleNs - (since != 0 && since >= fs ? now - since : 0);
                    long from = Math.min(SAMPLE_FROM_NS, thresholdNs() * 6 / 10);
                    if (busy > from && samples < MAX_SAMPLES) sample(fs, now);
                }
                flush(now, false);
                wakes++;
                workNs += System.nanoTime() - now;
            }
        }

        private long gcTime() {
            long t = 0;
            for (GarbageCollectorMXBean b : gcs) {
                long v = b.getCollectionTime();
                if (v > 0) t += v;
            }
            return t;
        }

        private long gcCount() {
            long t = 0;
            for (GarbageCollectorMXBean b : gcs) {
                long v = b.getCollectionCount();
                if (v > 0) t += v;
            }
            return t;
        }

        private void reset(long frame) {
            sampledFrame = frame;
            samples = 0;
            syncSamples = 0;
            cpuAtSample = -1;
            if (!hot.isEmpty()) hot.clear();
            if (!fz.isEmpty()) fz.clear();
        }

        private void sample(long frame, long now) {
            if (sampledFrame != frame) {
                reset(frame);
                sampleAt = now;
                if (threads != null) {
                    try { cpuAtSample = threads.getThreadCpuTime(client.getId()); } catch (Throwable ignored) { }
                }
            }
            StackTraceElement[] st = client.getStackTrace();
            if (st.length == 0) return;
            // Display.sync (an FPS cap waiting on purpose; Thread.sleep / yield on top of it): not a sample at all
            for (int i = 0; i < st.length && i < 4; i++) {
                if (st[i].getClassName().startsWith("org.lwjgl.opengl.Sync")) {
                    syncSamples++;
                    return;
                }
            }
            samples++;
            int n = 0, picked = 0;
            boolean fzSeen = false;
            for (int i = 0; i < st.length && picked < PER_SAMPLE; i++) {
                StackTraceElement e = st[i];
                String c = e.getClassName();
                boolean ours = c.startsWith("dev.fzkc.") || e.getMethodName().contains("fzhud$");   // our mixin hooks too
                if (ours && !fzSeen) {
                    fzSeen = true;
                    count(fz, e, i);
                }
                if (i > 0 && !ours && !wanted(c)) continue;   // the very top frame is always kept, whatever it is
                if (seenIn(once, n, e)) continue;
                once[n++] = e;
                picked++;
                count(hot, e, i);
            }
        }

        private static boolean wanted(String c) {
            return c.startsWith("net.minecraft.") || c.startsWith("net.optifine.") || c.startsWith("optifine.")
                    || c.startsWith("shadersmod.") || c.startsWith("net.minecraftforge.") || c.startsWith("org.lwjgl.");
        }

        private static boolean seenIn(StackTraceElement[] a, int n, StackTraceElement e) {
            for (int i = 0; i < n; i++) if (a[i].equals(e)) return true;
            return false;
        }

        private static void count(Map<StackTraceElement, int[]> m, StackTraceElement e, int depth) {
            int[] c = m.get(e);
            if (c == null) m.put(e, c = new int[2]);
            c[0]++;
            c[1] += depth;
        }

        private void report(Slow r, long gcMs, long gcCount, boolean sampled, long now) {
            int s = sampled ? samples : 0;
            long busy = r.end - r.start - r.idle - (sampled ? syncSamples * WAKE_NS : 0);
            if (busy < thresholdNs()) return;   // mostly an FPS cap waiting after all
            float ms = (r.end - r.start) / 1e6f;
            total++;
            recent[recentAt++ % recent.length] = r.end;
            int lastMin = 0;
            for (long t : recent) if (t != 0 && now - t < 60_000_000_000L) lastMin++;

            List<Map.Entry<StackTraceElement, int[]>> top = sorted(sampled ? hot : Collections.<StackTraceElement, int[]>emptyMap());
            StringBuilder frames = new StringBuilder();
            for (int i = 0; i < top.size() && i < TOP; i++) {
                Map.Entry<StackTraceElement, int[]> e = top.get(i);
                if (i > 0) frames.append(" | ");
                frames.append(Math.round(100f * e.getValue()[0] / s)).append("% ").append(shortName(e.getKey()));
            }
            String fzTop = null;
            List<Map.Entry<StackTraceElement, int[]>> f = sorted(sampled ? fz : Collections.<StackTraceElement, int[]>emptyMap());
            if (!f.isEmpty()) fzTop = Math.round(100f * f.get(0).getValue()[0] / s) + "% " + shortName(f.get(0).getKey());

            String cpu = "?";
            int busyPct = -1;
            if (sampled && cpuAtSample >= 0 && r.cpuEnd >= 0 && r.end > sampleAt) {
                busyPct = (int) Math.min(100, Math.round(100.0 * (r.cpuEnd - cpuAtSample) / (r.end - sampleAt)));
                cpu = busyPct + "%";
            }
            // a first guess at the kind of stall, for reading many lines quickly
            String hint = gcMs * 2 >= ms ? "gc" : !"same".equals(r.world) ? "world" : busyPct >= 0 && busyPct < 30 ? "wait" : "cpu";
            String head = String.format(Locale.ROOT,
                    "hitch %.0f ms (#%d, %d in the last minute) hint=%s | %s world=%s dim=%d gui=%s players=%d entities=%d"
                            + " shaders=%s | gc=%d ms (%d) | client busy=%s | samples=%d",
                    ms, total, lastMin, hint, r.where, r.world, r.dim, r.gui, r.players, r.entities, r.shaders ? "on" : "off",
                    gcMs, gcCount, cpu, s);
            String body = "  top: " + (frames.length() == 0 ? "(no samples)" : frames.toString())
                    + (fzTop != null ? "\n  fz: " + fzTop : "") + (r.pictures != null ? "\n  pictures: " + r.pictures : "");

            if (lastLog != 0 && r.end - lastLog < LOG_EVERY_NS) {
                held++;
                suppressed++;
                if (ms > heldMax) {
                    heldMax = ms;
                    heldTop = top.isEmpty() ? "?" : shortName(top.get(0).getKey());
                }
                return;
            }
            flush(now, true);
            lastLog = r.end;
            lastText = head + "\n" + body;
            lastMs = ms;
            LOG.info(head);
            LOG.info(body.substring(2).replace("\n  ", " || "));
            logged++;
        }

        /** The slow frames held back by the once-a-second limit, in one line. */
        private void flush(long now, boolean force) {
            if (held == 0 || (!force && now - lastLog < LOG_EVERY_NS)) return;
            LOG.info(String.format(Locale.ROOT, "+%d more hitch%s within a second of the last one (longest %.0f ms, top %s)",
                    held, held == 1 ? "" : "es", heldMax, heldTop));
            held = 0;
            heldMax = 0;
            heldTop = null;
        }

        private static List<Map.Entry<StackTraceElement, int[]>> sorted(Map<StackTraceElement, int[]> m) {
            List<Map.Entry<StackTraceElement, int[]>> l = new ArrayList<Map.Entry<StackTraceElement, int[]>>(m.entrySet());
            Collections.sort(l, new Comparator<Map.Entry<StackTraceElement, int[]>>() {
                @Override
                public int compare(Map.Entry<StackTraceElement, int[]> a, Map.Entry<StackTraceElement, int[]> b) {
                    int[] x = a.getValue(), y = b.getValue();
                    if (x[0] != y[0]) return y[0] - x[0];
                    // as often: the one nearer the top of the stack (where the time is really spent) first
                    return Float.compare((float) x[1] / x[0], (float) y[1] / y[0]);
                }
            });
            return l;
        }

        private static String shortName(StackTraceElement e) {
            String c = e.getClassName();
            int dot = c.lastIndexOf('.');
            String s = (dot >= 0 ? c.substring(dot + 1) : c) + "." + e.getMethodName();
            return e.getLineNumber() > 0 ? s + ":" + e.getLineNumber() : e.isNativeMethod() ? s + " (native)" : s;
        }
    }
}
