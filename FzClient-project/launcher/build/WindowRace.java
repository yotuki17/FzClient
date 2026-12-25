import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.concurrent.CountDownLatch;
import org.lwjgl.Sys;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.opengl.PixelFormat;

/**
 * CI only (.github/workflows/mac-race.yml), never part of anything that ships.
 * Makes a window on a Mac with the same calls as Minecraft 1.8.9, draws a few pictures into it and ends.
 *   WindowRace plain|hold|quiet  (milliseconds to hold)  (busy threads)  (how often fullscreen is switched on and off)
 * plain: as the game does it. hold: a fixed pause before OpenGL gets the new window. quiet: until the main thread rests.
 */
public class WindowRace {
    static volatile boolean done;

    public static void main(String[] a) throws Exception {
        int wait = Integer.parseInt(a[1]), busy = Integer.parseInt(a[2]), toggles = Integer.parseInt(a[3]);
        for (int i = 0; i < busy; i++) busy();
        Sys.getVersion();
        Display.setDisplayMode(new DisplayMode(960, 540));
        Display.setResizable(true);
        Display.setTitle("Minecraft 1.8.9");
        long t0 = System.nanoTime();
        if (!a[0].equals("plain")) hold(wait, a[0].equals("quiet"));
        try {
            Display.create(new PixelFormat().withDepthBits(24));
        } finally {
            done = true;
        }
        long t1 = System.nanoTime();
        System.out.println("RACE created " + (t1 - t0) / 1000000 + " ms");
        frames(30);
        for (int i = 0; i < toggles; i++) {
            Display.setDisplayMode(Display.getDesktopDisplayMode());
            Display.setFullscreen(true);
            frames(30);
            Display.setDisplayMode(new DisplayMode(960, 540));
            Display.setFullscreen(false);
            frames(30);
        }
        System.out.println("RACE ok");
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }

    private static void frames(int n) throws Exception {
        for (int i = 0; i < n; i++) {
            GL11.glClearColor(i / 40f, 0.2f, 0.4f, 1f);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            Display.update();
            Thread.sleep(8);
        }
    }

    private static void busy() {
        Thread t = new Thread("busy") {
            @Override public void run() {
                double x = 1;
                while (true) x = Math.sin(x) + 1.1;
            }
        };
        t.setDaemon(true);
        t.start();
    }

    /**
     * LWJGL makes the window on the main thread and gives it to OpenGL from this one straight after, while macOS is
     * still busy showing it. Between the two it needs the lock of GLContext (loadOpenGLLibrary): whoever has that lock
     * decides when it goes on.
     */
    private static void hold(final int wait, final boolean quiet) throws InterruptedException {
        final Thread game = Thread.currentThread();
        final CountDownLatch held = new CountDownLatch(1);
        Thread t = new Thread("window") {
            @Override public void run() {
                synchronized (GLContext.class) {
                    held.countDown();
                    long end = System.nanoTime() + 15000000000L;
                    while (!done && System.nanoTime() < end) {
                        if (game.getState() == State.BLOCKED && waits(game)) {
                            if (quiet) rest(); else busyness(wait);
                            return;
                        }
                        pause(2);
                    }
                }
            }
        };
        t.setDaemon(true);
        t.start();
        held.await();
    }

    /** Waits until the main thread has done nothing for 100 ms (at least 150 ms, at most 2 s). */
    private static void rest() {
        ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        long id = appKit(bean), start = System.nanoTime(), since = start, last = cpu(bean, id);
        while (true) {
            pause(10);
            long now = System.nanoTime(), c = cpu(bean, id);
            if (c - last > 300000) {
                last = c;
                since = now;
            }
            if (now - start > 2000000000L || now - start > 150000000L && now - since > 100000000L) break;
        }
        System.out.println("RACE rested after " + (System.nanoTime() - start) / 1000000 + " ms, thread " + id);
    }

    /** The fixed pause, and how much the main thread works in it. */
    private static void busyness(int wait) {
        ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        long id = appKit(bean), start = System.nanoTime(), last = cpu(bean, id);
        StringBuilder s = new StringBuilder();
        while (System.nanoTime() - start < wait * 1000000L) {
            pause(20);
            long c = cpu(bean, id);
            s.append(' ').append((c - last) / 100000 / 10.0);
            last = c;
        }
        System.out.println("RACE held, main thread " + id + " worked each 20 ms:" + s);
    }

    private static long appKit(ThreadMXBean bean) {
        for (long id : bean.getAllThreadIds()) {
            ThreadInfo t = bean.getThreadInfo(id);
            if (t != null && t.getThreadName().startsWith("AppKit")) return id;
        }
        return -1;
    }

    private static long cpu(ThreadMXBean bean, long id) {
        try {
            return id < 0 ? 0 : bean.getThreadCpuTime(id);
        } catch (UnsupportedOperationException e) {
            return 0;
        }
    }

    private static boolean waits(Thread game) {
        StackTraceElement[] at = game.getStackTrace();
        return at.length > 0 && at[0].getMethodName().equals("loadOpenGLLibrary");
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            // go on
        }
    }
}
