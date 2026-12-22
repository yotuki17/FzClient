package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Dev check (-Dfzclient.uitest=hitchwatch): the hitch recorder (HitchWatch). Stalls the client thread on purpose in
 * a singleplayer world (a 150 ms sleep, a 300 ms busy loop, a stall with a garbage collection) and checks that each
 * is logged once with the stalling method among the top frames; that normal frames, a short stall, a wait marked as
 * an FPS cap, a stall under a raised threshold and a stall with the switch off are not logged; and that two stalls
 * close together give one group plus one held back.
 */
public final class HitchWatchTest {
    private HitchWatchTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int fails, base, heldBase;
    private static boolean enabledWas, logWas;
    private static float msWas;
    private static volatile long sink;

    public static void tick(Minecraft mc, int w) {
        switch (w) {
            case 80: System.gc(); break;   // the world's first garbage collection now, not in the quiet window
            case 100:
                enabledWas = Modules.optimize.enabled;
                logWas = Modules.optHitchLog.get();
                msWas = Modules.optHitchMs.get();
                Modules.optimize.enabled = true;
                Modules.optHitchLog.value = true;
                Modules.optHitchMs.set(100);
                costStart();
                mark();
                break;
            case 200: quiet("normal frames"); costEnd(); mark(); break;   // 5 s of ordinary play

            case 210: stallSleep(150); break;
            case 240: logged("sleep 150 ms", "HitchWatchTest.stallSleep", 150, 400); break;

            case 270: stallBusy(300); break;
            case 300: logged("busy 300 ms", "HitchWatchTest.stallBusy", 300, 600); break;

            case 330: stallGc(); break;
            case 360: {
                boolean ok = logged("stall with a GC", "HitchWatchTest.stallGc", 100, 3000);
                String t = HitchWatch.lastText;
                int i = t.indexOf("gc=");
                boolean gc = i >= 0 && !t.startsWith("gc=0 ", i);
                check(ok && gc, "the GC during the stall is in the line", t.substring(Math.max(0, i), Math.min(t.length(), i + 20)));
                break;
            }

            case 390: stallSleep(60); break;
            case 420: quiet("60 ms stall (under 100 ms)"); break;

            case 430:
                HitchWatch.idleStart();   // like the FPS caps
                stallSleep(250);
                HitchWatch.idleEnd();
                break;
            case 460: quiet("250 ms wait marked as an FPS cap"); break;

            case 470: Modules.optHitchMs.set(200); stallSleep(150); break;
            case 500: quiet("150 ms stall with the threshold at 200 ms"); Modules.optHitchMs.set(100); break;

            case 510: Modules.optHitchLog.value = false; stallSleep(150); break;
            case 540: quiet("150 ms stall with the switch off"); Modules.optHitchLog.value = true; break;

            // two stalls well within a second: one group, the other held back and summed up later
            case 560: heldBase = HitchWatch.suppressed; stallSleep(150); break;
            case 561: stallSleep(160); break;
            case 600: {
                int n = HitchWatch.logged - base, held = HitchWatch.suppressed - heldBase;
                check(n == 1 && held == 1, "two stalls in a second: 1 logged + 1 held back", n + " logged, " + held + " held");
                mark();
                break;
            }
            case 660: quiet("normal frames after the stalls"); break;

            case 670:
                Modules.optimize.enabled = enabledWas;
                Modules.optHitchLog.value = logWas;
                Modules.optHitchMs.set(msWas);
                LOG.info("hitchwatch done fails=" + fails);
                mc.shutdown();
                break;
            default:
        }
    }

    // ---------------------------------------------------------------- the stalls (named, so they show in the stack)

    private static void stallSleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    private static void stallBusy(long ms) {
        long end = System.nanoTime() + ms * 1_000_000L, x = 1;
        while (System.nanoTime() < end) {
            for (int i = 0; i < 1000; i++) x = x * 6364136223846793005L + 1442695040888963407L;
        }
        sink = x;
    }

    private static void stallGc() {
        System.gc();
        stallSleep(110);
    }

    // ---------------------------------------------------------------- what the recorder costs while nothing is slow

    private static long watchCpu0, watchAlloc0, at0, wakes0, work0;
    private static int logged0;

    private static void costStart() {
        Thread t = HitchWatch.watch;
        java.lang.management.ThreadMXBean m = java.lang.management.ManagementFactory.getThreadMXBean();
        at0 = System.nanoTime();
        wakes0 = HitchWatch.wakes;
        work0 = HitchWatch.workNs;
        logged0 = HitchWatch.logged + HitchWatch.suppressed;
        watchCpu0 = t == null ? -1 : m.getThreadCpuTime(t.getId());
        watchAlloc0 = t == null || !(m instanceof com.sun.management.ThreadMXBean) ? -1
                : ((com.sun.management.ThreadMXBean) m).getThreadAllocatedBytes(t.getId());
    }

    private static void costEnd() {
        Thread t = HitchWatch.watch;
        java.lang.management.ThreadMXBean m = java.lang.management.ManagementFactory.getThreadMXBean();
        double secs = (System.nanoTime() - at0) / 1e9;
        long cpu = t == null || watchCpu0 < 0 ? -1 : m.getThreadCpuTime(t.getId()) - watchCpu0;
        long alloc = t == null || watchAlloc0 < 0 ? -1
                : ((com.sun.management.ThreadMXBean) m).getThreadAllocatedBytes(t.getId()) - watchAlloc0;
        long wakes = HitchWatch.wakes - wakes0, work = HitchWatch.workNs - work0;
        boolean clean = HitchWatch.logged + HitchWatch.suppressed == logged0;   // no slow frame was sampled meanwhile
        LOG.info(String.format(java.util.Locale.ROOT, "hitchwatch cost: watch thread %.0f wake-ups/s, %.2f us of work each"
                        + " (%.4f%% of one core), thread CPU %.1f ms in %.1f s (Windows counts in 15.6 ms steps), %.1f bytes allocated per wake-up%s",
                wakes / secs, work / 1e3 / Math.max(1, wakes), work / 1e7 / secs, cpu / 1e6, secs, alloc / (double) Math.max(1, wakes),
                clean ? "" : " (a slow frame was sampled in this window)"));
        if (clean) check(alloc < wakes * 8, "the watch thread allocates (almost) nothing while frames are fast", alloc + " bytes in " + wakes + " wake-ups");
        check(t != null && t.isDaemon(), "the watch thread is a daemon", String.valueOf(t != null && t.isDaemon()));

        // the client thread's part: HitchWatch.frame() on a fast frame
        com.sun.management.ThreadMXBean s = (com.sun.management.ThreadMXBean) m;
        for (int i = 0; i < 20000; i++) HitchWatch.frame();   // warm up
        long a = s.getThreadAllocatedBytes(Thread.currentThread().getId()), t0 = System.nanoTime();
        int n = 200000;
        for (int i = 0; i < n; i++) HitchWatch.frame();
        long ns = System.nanoTime() - t0, bytes = s.getThreadAllocatedBytes(Thread.currentThread().getId()) - a;
        LOG.info(String.format(java.util.Locale.ROOT, "hitchwatch cost: frame() %.1f ns per frame, %.3f bytes per frame", ns / (double) n, bytes / (double) n));
        check(bytes < n / 10, "frame() allocates nothing on a fast frame", bytes + " bytes in " + n + " calls");
    }

    // ---------------------------------------------------------------- checks

    private static long markAt;

    private static void mark() {
        base = HitchWatch.logged;
        markAt = System.nanoTime();
    }

    /**
     * Nothing logged since the last check, unless a frame really was slow on its own (a garbage collection of the
     * dev game, say): that one may be logged, but never one of this test's stalls that should not be.
     */
    private static void quiet(String what) {
        int n = HitchWatch.logged - base;
        float window = (System.nanoTime() - markAt) / 1e6f, sum = 0, max = 0;
        for (int i = 0; i < FrameStats.count() && sum < window; i++) {
            float f = FrameStats.ago(i);
            sum += f;
            max = Math.max(max, f);
        }
        String t = HitchWatch.lastText.replace('\n', ' ');
        boolean real = n > 0 && max >= 90f && !t.contains("HitchWatchTest");
        check(n == 0 || real, what + ": nothing logged", n == 0 ? "0" : n + (real ? " real slow frame(s) of the game itself, longest "
                + Math.round(max) + " ms, allowed: " : " (") + t + (real ? "" : ")"));
        mark();
    }

    private static boolean logged(String what, String frame, float minMs, float maxMs) {
        int n = HitchWatch.logged - base;
        String t = HitchWatch.lastText;
        int top = t.indexOf("top:");
        String frames = top >= 0 ? t.substring(top) : "";
        float ms = HitchWatch.lastMs;
        boolean ok = n == 1 && ms >= minMs && ms < maxMs && frames.contains(frame);
        check(ok, what + ": logged once, " + frame + " in the top frames", n + " logged, " + ms + " ms, " + frames.replace('\n', ' '));
        mark();
        return ok;
    }

    private static void check(boolean ok, String what, String got) {
        if (!ok) fails++;
        LOG.info("hitchwatch " + (ok ? "ok   " : "FAIL ") + what + " -> " + got);
    }
}
