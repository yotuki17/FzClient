import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.lwjgl.Sys;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.opengl.PixelFormat;

/**
 * CI only (.github/workflows/mac-race.yml), never part of anything that ships.
 * Makes windows on a Mac with the same calls as Minecraft 1.8.9, draws a few pictures into each and ends.
 *   WindowRace plain|park|rest|restpark  loop|toggle  (how often)  (busy threads)
 * plain: as the game does it. rest: OpenGL gets the new window two seconds later (the main thread has nothing to do
 * then: the most crashes). park: the main thread stands still while OpenGL gets it. restpark: both.
 * loop: window made and closed. toggle: fullscreen and back, as F11 does it.
 */
public class WindowRace {
    static int windows;
    static long slowest;

    public static void main(String[] a) throws Exception {
        String mode = a[0];
        boolean toggle = a[1].equals("toggle");
        int count = Integer.parseInt(a[2]), busy = Integer.parseInt(a[3]);
        for (int i = 0; i < busy; i++) busy();
        Sys.getVersion();
        DisplayMode small = new DisplayMode(960, 540);
        Display.setDisplayMode(small);
        Display.setResizable(true);
        Display.setTitle("Minecraft 1.8.9");
        for (int i = 0; i < (toggle ? 1 : count); i++) {
            next();
            Guard g = mode.equals("plain") ? null : new Guard(mode, null);
            if (g != null) g.begin();
            long t = System.nanoTime();
            try {
                Display.create(new PixelFormat().withDepthBits(24));
            } finally {
                if (g != null) g.end();
            }
            took(t);
            frames(4);
            if (!toggle) Display.destroy();
        }
        for (int i = 0; toggle && i < count; i++) {
            for (int full = 1; full >= 0; full--) {
                next();
                Guard g = mode.equals("plain") ? null : new Guard(mode, context());
                if (g != null) g.begin();
                long t = System.nanoTime();
                try {
                    // Minecraft.toggleFullscreen: first the size, then fullscreen (each makes a new window)
                    Display.setDisplayMode(full == 1 ? Display.getDesktopDisplayMode() : small);
                    Display.setFullscreen(full == 1);
                } finally {
                    if (g != null) g.end();
                }
                took(t);
                frames(6);
            }
        }
        System.out.println("RACE ok, slowest " + slowest + " ms, " + Guard.held + " held, " + Guard.missed + " missed, " + Guard.late + " late");
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }

    private static void next() {
        System.out.println("RACE n=" + ++windows);
        System.out.flush();
    }

    private static void took(long t) {
        slowest = Math.max(slowest, (System.nanoTime() - t) / 1000000);
    }

    private static Object context() throws Exception {
        Field f = Class.forName("org.lwjgl.opengl.DrawableGL").getDeclaredField("context");
        f.setAccessible(true);
        return f.get(Display.getDrawable());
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
     * LWJGL lets the main thread make the window and gives it to OpenGL from this one straight after, while macOS is
     * still busy showing it. Between the two it needs a lock: that of GLContext for the first window
     * (loadOpenGLLibrary), that of the context for every later one (makeCurrent). Whoever has it decides when it goes on.
     */
    static final class Guard extends Thread {
        static int held, missed, late;
        private final Thread game = Thread.currentThread();
        private final boolean rest, park;
        private final Object context;
        private final CountDownLatch ready = new CountDownLatch(1);
        private volatile CountDownLatch go;
        private volatile boolean done;

        Guard(String mode, Object context) {
            super("window guard");
            rest = mode.startsWith("rest");
            park = mode.endsWith("park");
            this.context = context;
            setDaemon(true);
        }

        void begin() throws InterruptedException {
            start();
            ready.await();
        }

        void end() throws InterruptedException {
            done = true;
            CountDownLatch l = go;
            if (l != null) l.countDown();
            join(3000);
        }

        @Override public void run() {
            try {
                if (context == null) {
                    synchronized (GLContext.class) {
                        ready.countDown();
                        if (reached("loadOpenGLLibrary")) calm(); else missed++;
                    }
                    return;
                }
                ready.countDown();
                while (!done) {
                    if (!at("nCreateWindow")) {
                        Thread.sleep(1);
                        continue;
                    }
                    synchronized (context) {
                        if (reached("makeCurrent")) calm(); else missed++;
                    }
                    while (!done && at("makeCurrent")) Thread.sleep(1);
                    CountDownLatch l = go;
                    if (l != null) l.countDown();
                }
            } catch (Throwable t) {
                System.out.println("RACE guard: " + t);
            }
        }

        /** The game's thread waits for the lock in this method. */
        private boolean reached(String method) throws InterruptedException {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!done && System.nanoTime() < end) {
                if (game.getState() == State.BLOCKED && at(method)) return true;
                Thread.sleep(1);
            }
            return false;
        }

        private boolean at(String method) {
            StackTraceElement[] at = game.getStackTrace();
            for (int i = 0; i < at.length && i < 6; i++) if (at[i].getMethodName().equals(method)) return true;
            return false;
        }

        private void calm() throws Exception {
            held++;
            if (rest) Thread.sleep(2000);
            Executor main = park ? mainThread() : null;
            if (main == null) return;
            final CountDownLatch parked = new CountDownLatch(1), l = new CountDownLatch(1);
            go = l;
            main.execute(new Runnable() {
                @Override public void run() {
                    parked.countDown();
                    try {
                        if (!l.await(1500, TimeUnit.MILLISECONDS)) late++;
                    } catch (InterruptedException e) {
                        // go on
                    }
                }
            });
            if (!parked.await(3, TimeUnit.SECONDS)) System.out.println("RACE the main thread did not come");
        }

        /** Runs things on the main thread (part of Java 8 on a Mac). */
        private static Executor mainThread() {
            try {
                Class<?> c = Class.forName("com.apple.concurrent.Dispatch");
                Object d = c.getMethod("getInstance").invoke(null);
                return d == null ? null : (Executor) c.getMethod("getNonBlockingMainQueueExecutor").invoke(d);
            } catch (Throwable t) {
                System.out.println("RACE no main queue: " + t);
                return null;
            }
        }
    }
}
