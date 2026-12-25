package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.util.MacWindowTest;
import dev.fzkc.fzhud.util.Os;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.settings.GameSettings;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.PixelFormat;

import java.lang.reflect.Field;

/**
 * The game's window on a Mac.
 * <p>
 * The game always starts in its window. Its fullscreen can show nothing but a white screen on a Mac, and the game
 * remembers fullscreen in options.txt ("fullscreen:true"), so after one F11 every start was white. Both ways into
 * fullscreen at the start are refused there (see MixinMinecraft): "--fullscreen" from a launcher, and the remembered
 * setting, which the game applies at the very end of its start. F11 while playing is left as the game does it.
 * <p>
 * And the finished window is left alone. OptiFine up to HD U M5 switches "can be resized" off and on again once the
 * window is there: at the start, and after leaving fullscreen. Only Windows needs that (OptiFine's own M6 does it only
 * there). macOS lets nothing but the main thread change a window, the game runs on another one, and a new macOS ends the
 * whole game for it: "NSWindow geometry should only be modified on the main thread", from LWJGL's nSetResizable. A Mac's
 * window can be resized from the beginning, so OptiFine's note "I have looked at the window" is set before it looks.
 * No code of OptiFine is changed.
 * <p>
 * The moment in which a new window is handed to OpenGL has its own class, MacNewWindow.
 */
public final class MacWindow {
    private MacWindow() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-Mac");
    private static volatile boolean started;

    /** True on a Mac while the game is still starting: it must not go fullscreen yet. */
    public static boolean refuseFullscreen() {
        return Os.MAC && !started;
    }

    /** The game has started (the end of Minecraft.startGame, or the first tick, whichever comes first). */
    public static void started() {
        started = true;
    }

    /** Just before and just after a call in which a new window is made. */
    public static void beforeNewWindow() {
        if (GUARD) MacNewWindow.before();
    }

    public static void afterNewWindow() {
        if (GUARD) MacNewWindow.after();
    }

    // ---- OptiFine and the finished window

    /** Tests: -Dfzclient.macwindow=true does this part on other systems too, =false leaves it out on a Mac. */
    private static final String TEST = System.getProperty("fzclient.macwindow", "");
    private static final boolean GUARD = TEST.isEmpty() ? Os.MAC : Boolean.parseBoolean(TEST);
    private static final boolean WATCH = "macwin".equals(System.getProperty("fzclient.uitest"));

    /** OptiFine's notes: window looked at, fullscreen looked at, samples per pixel. Null: no OptiFine, nothing to do. */
    private static Field windowDone, fullDone, level;
    /** The option for the samples (Antialiasing), and the options it is in. */
    private static Field option;
    private static GameSettings settings;
    /** Above 0: the window has this many samples per pixel already, and OptiFine does not know it yet. */
    private static int samples;

    /** Just before the game's OpenGlHelper.initializeTextures: OptiFine looks at the window in there. */
    public static void beforeOptiFine(GameSettings gameSettings) {
        settings = gameSettings;
        if (GUARD) leaveAlone();
        if (WATCH) MacWindowTest.watch();
    }

    private static void leaveAlone() {
        Class<?> config;
        try {
            config = Class.forName("Config", false, MacWindow.class.getClassLoader());
        } catch (Throwable t) {
            return;   // no OptiFine: nobody else changes the window
        }
        try {
            fullDone = field(config, "fullscreenModeChecked");
            windowDone = field(config, "desktopModeChecked");
            windowDone.setBoolean(null, true);
            LOG.info("OptiFine leaves the finished window alone");
        } catch (Throwable t) {
            LOG.warn("OptiFine may still change the window: " + t);
        }
        // with Antialiasing OptiFine makes the window again and changes the new one at once: made here instead
        try {
            option = GameSettings.class.getField("ofAaLevel");
            level = field(config, "antialiasingLevel");
            int n = option.getInt(settings);
            if (n <= 0) return;
            if (windowWithSamples(n)) LOG.info("window with antialiasing " + n + "x");
            option.setInt(settings, 0);
            samples = n;
        } catch (Throwable t) {
            LOG.warn("OptiFine may still change the window for its antialiasing: " + t);
        }
    }

    /**
     * OptiFine asks whether the game is in fullscreen (Minecraft.isFullScreen) when it is past its step for the samples:
     * from here on it has to know them, its shader packs are off with them.
     */
    public static void tellSamples() {
        if (samples == 0) return;
        int n = samples;
        samples = 0;
        try {
            option.setInt(settings, n);
            level.setInt(null, n);
        } catch (Throwable t) {
            LOG.warn("antialiasing " + n + "x: " + t);
        }
    }

    /** Just after initializeTextures: the rest of what OptiFine does together with changing the window. */
    public static void afterOptiFine() {
        tellSamples();
        if (windowDone == null) return;
        try {
            Display.setVSyncEnabled(settings.enableVsync);
            Display.update();
            GlStateManager.enableTexture2D();
        } catch (Throwable t) {
            LOG.warn("first picture: " + t);
        }
    }

    /**
     * OptiFine asks whether the game is in fullscreen, and it is not: next it looks at the window. After fullscreen (F11)
     * that is a new one, which it would change again.
     */
    public static void inWindow() {
        if (windowDone == null) return;
        try {
            windowDone.setBoolean(null, true);
            fullDone.setBoolean(null, false);   // OptiFine looks at the next fullscreen again (its own resolution)
        } catch (Throwable t) {
            windowDone = null;
            LOG.warn("OptiFine may change the window after fullscreen: " + t);
        }
    }

    /**
     * ... and it is in fullscreen: OptiFine looks at that once, and makes one more window when the player has chosen a
     * resolution of his own for it. When it asks again, that window is there.
     */
    public static void inFullscreen() {
        if (windowDone == null) return;
        try {
            if (fullDone.getBoolean(null)) afterNewWindow();
            else beforeNewWindow();
        } catch (Throwable t) {
            // that window goes on without help
        }
    }

    /** The same window once more, with n samples per pixel. False: the graphics card has no such mode, it is without. */
    private static boolean windowWithSamples(int n) throws LWJGLException {
        DisplayMode mode = Display.getDisplayMode();
        Display.destroy();
        Display.setDisplayMode(mode);
        beforeNewWindow();
        try {
            Display.create(new PixelFormat().withDepthBits(24).withSamples(n));
            return true;
        } catch (LWJGLException e) {
            LOG.warn("no window with antialiasing " + n + "x: " + e);
            Display.setDisplayMode(mode);
            Display.create(new PixelFormat().withDepthBits(24));
            return false;
        } finally {
            afterNewWindow();
        }
    }

    private static Field field(Class<?> c, String name) throws NoSuchFieldException {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
