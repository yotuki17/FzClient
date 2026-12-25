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
 *   WindowRace plain|hold  (milliseconds to hold)  (busy threads)  (how often fullscreen is switched on and off)
 */
public class WindowRace {
    static volatile boolean done;

    public static void main(String[] a) throws Exception {
        boolean hold = a[0].equals("hold");
        int wait = Integer.parseInt(a[1]), busy = Integer.parseInt(a[2]), toggles = Integer.parseInt(a[3]);
        for (int i = 0; i < busy; i++) busy();
        Sys.getVersion();
        Display.setDisplayMode(new DisplayMode(960, 540));
        Display.setResizable(true);
        Display.setTitle("Minecraft 1.8.9");
        long t0 = System.nanoTime();
        if (hold) hold(wait);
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
    private static void hold(final int wait) throws InterruptedException {
        final Thread game = Thread.currentThread();
        final CountDownLatch held = new CountDownLatch(1);
        Thread t = new Thread("window") {
            @Override public void run() {
                synchronized (GLContext.class) {
                    held.countDown();
                    long end = System.nanoTime() + 15000000000L;
                    while (!done && System.nanoTime() < end) {
                        if (game.getState() == State.BLOCKED && waits(game)) {
                            System.out.println("RACE held");
                            pause(wait);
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
