package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.util.Os;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GLContext;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * A new window on a Mac: the main thread stands still while OpenGL gets it.
 * <p>
 * LWJGL 2 lets the main thread make the window, but gives it to OpenGL on the game's thread
 * (MacOSXContextImplementation.setView). The main thread answers at once and works on the same view, and every now and
 * then both of them give back the same small object: the whole game ends right there, in objc_release under setView. It
 * happens at the start and with F11 (two new windows on the way into fullscreen, one on the way back).
 * <p>
 * Between the two LWJGL needs a lock: that of GLContext for the first window (loadOpenGLLibrary), that of the context
 * for every later one (ContextGL.makeCurrent). A helper thread takes it, asks the main thread to wait, and gives it
 * back; the main thread goes on when OpenGL has the window. Every wait has an end, so the worst case is a moment's
 * delay. No code of LWJGL is changed.
 */
public final class MacNewWindow extends Thread {
    private static final Logger LOG = LogManager.getLogger("FzClient-Mac");
    /** The helper of the call that makes windows right now. */
    private static MacNewWindow helper;
    /** For the test: windows the main thread stood still for, and those it did not. */
    public static volatile int held, missed;

    private final Thread game = Thread.currentThread();
    /** The lock of the context; null: this is the first window, it has no context yet. */
    private final Object context;
    private final CountDownLatch ready = new CountDownLatch(1);
    private volatile CountDownLatch go;
    private volatile boolean done;

    private MacNewWindow(Object context) {
        super("FzClient-Mac-window");
        this.context = context;
        setDaemon(true);
    }

    /** Just before a call in which LWJGL makes a new window (on the game's thread). */
    static void before() {
        after();
        try {
            helper = new MacNewWindow(Display.isCreated() ? context() : null);
            helper.start();
            helper.ready.await(2, TimeUnit.SECONDS);
        } catch (Throwable t) {
            LOG.warn("a new window without help: " + t);
        }
    }

    /** The window is made, or could not be made. */
    static void after() {
        MacNewWindow h = helper;
        helper = null;
        if (h == null) return;
        h.done = true;
        h.goOn();
    }

    private static Object context() throws ReflectiveOperationException {
        Field f = Class.forName("org.lwjgl.opengl.DrawableGL").getDeclaredField("context");
        f.setAccessible(true);
        return f.get(Display.getDrawable());
    }

    @Override
    public void run() {
        try {
            Executor main = mainThread();
            if (context == null) {
                synchronized (GLContext.class) {
                    ready.countDown();
                    if (waits("loadOpenGLLibrary")) hold(main);
                }
                return;   // after() lets the main thread go on
            }
            ready.countDown();
            // another mod may cancel the game's own way into fullscreen after our hook: then nobody says that it is done
            for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20); !done && System.nanoTime() < end; ) {
                if (!in("nCreateWindow")) {
                    Thread.sleep(1);
                    continue;
                }
                synchronized (context) {
                    if (waits("makeCurrent")) hold(main);
                }
                while (!done && in("makeCurrent")) Thread.sleep(1);
                goOn();
            }
        } catch (Throwable t) {
            LOG.warn("a new window without help: " + t);
        } finally {
            ready.countDown();
            if (done) goOn();
        }
    }

    /** True once the game's thread stands at our lock in this method: the main thread has made the window. */
    private boolean waits(String method) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        for (int elsewhere = 0; !done && elsewhere < 50 && System.nanoTime() < end; Thread.sleep(1)) {
            if (game.getState() != State.BLOCKED) continue;
            if (in(method)) return true;
            elsewhere++;   // it needs our lock for something else (no window could be made): give it back soon
        }
        return false;
    }

    private boolean in(String method) {
        StackTraceElement[] at = game.getStackTrace();
        for (int i = 0; i < at.length && i < 6; i++) if (at[i].getMethodName().equals(method)) return true;
        return false;
    }

    /** The main thread stands still from here until goOn(), at most 1.5 s. */
    private void hold(Executor main) throws InterruptedException {
        final CountDownLatch there = new CountDownLatch(1), l = new CountDownLatch(1);
        go = l;
        main.execute(new Runnable() {
            @Override
            public void run() {
                there.countDown();
                try {
                    if (!l.await(1500, TimeUnit.MILLISECONDS)) LOG.warn("the main thread waited too long for the new window");
                } catch (InterruptedException e) {
                    // it goes on
                }
            }
        });
        if (there.await(1, TimeUnit.SECONDS)) held++;
        else {
            missed++;
            l.countDown();
            LOG.warn("the main thread is busy, the new window goes on without help");
        }
    }

    private void goOn() {
        CountDownLatch l = go;
        if (l != null) l.countDown();
    }

    /** Runs things on the main thread; part of every Java 8 for a Mac. Tests on other systems: a thread plays its part. */
    private static Executor mainThread() throws ReflectiveOperationException {
        if (!Os.MAC) {
            return new Executor() {
                @Override
                public void execute(Runnable r) {
                    new Thread(r, "like the main thread").start();
                }
            };
        }
        Class<?> c = Class.forName("com.apple.concurrent.Dispatch");
        return (Executor) c.getMethod("getNonBlockingMainQueueExecutor").invoke(c.getMethod("getInstance").invoke(null));
    }
}
