package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.feature.MacNewWindow;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.GameSettings;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.lang.reflect.Field;

/**
 * Dev check (-Dfzclient.uitest=macwin, no world needed): with OptiFine nobody changes the finished window on a Mac (see
 * feature/MacWindow). LWJGL's note "can be resized" is turned off behind its back; whoever switches it afterwards
 * leaves it on. Looked at after the start, with OptiFine's notes as fullscreen leaves them, and on a real Mac after
 * fullscreen and back (-Dfzclient.toggles, 3 times). On other systems with -Dfzclient.macwindow=true. With =false it
 * shows what happens without the guard. Where there is no OptiFine (the test Macs), -Dfzclient.likeoptifine=true plays
 * its part, with a class Config that has its notes; -Dfzclient.ownresolution=true: with a resolution of its own for
 * fullscreen, which is one more window.
 */
public final class MacWindowTest {
    private MacWindowTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final int TOGGLES = Os.MAC ? Integer.getInteger("fzclient.toggles", 3) : 0;
    private static final boolean LIKE_OPTIFINE = Boolean.getBoolean("fzclient.likeoptifine");
    private static Field note;
    private static boolean noted;
    private static int fails;

    /** From now on a switched "can be resized" is noticed. */
    public static void watch() {
        set(false);
        if (LIKE_OPTIFINE) likeOptiFine();
    }

    /** What OptiFine does with the finished window, on the same thread and at the same moment. */
    private static void likeOptiFine() {
        boolean full = Minecraft.getMinecraft().isFullScreen();   // OptiFine asks this first as well
        try {
            if (full) {
                fullscreenNotes();
                if (Boolean.getBoolean("fzclient.ownresolution")) ownResolution();
                return;
            }
            if (optiFine("desktopModeChecked").getBoolean(null)) {
                LOG.info("macwin noted as done: the window is left alone");
                return;
            }
            optiFine("desktopModeChecked").setBoolean(null, true);
            optiFine("fullscreenModeChecked").setBoolean(null, false);
        } catch (ReflectiveOperationException e) {
            LOG.info("macwin no class Config: " + e);
        } catch (LWJGLException e) {
            check("a resolution of its own for fullscreen: " + e, false);
            return;
        }
        LOG.info("macwin the window is changed the way OptiFine does it");
        Display.setResizable(false);
        Display.setResizable(true);
        LOG.info("macwin the game is still there");
    }

    private static int own;

    /** OptiFine's "Fullscreen Mode": another resolution than the screen's. */
    private static void ownResolution() throws LWJGLException {
        DisplayMode now = Display.getDisplayMode();
        for (DisplayMode m : Display.getAvailableDisplayModes()) {
            if (m.getWidth() == now.getWidth() && m.getHeight() == now.getHeight()) continue;
            Display.setDisplayMode(m);
            own = 1;
            LOG.info("macwin its own resolution " + Display.getWidth() + "x" + Display.getHeight());
            return;
        }
        LOG.info("macwin no other resolution on this screen");
    }

    /** OptiFine's notes as its first picture in fullscreen leaves them: back in the window it looks at that again. */
    private static void fullscreenNotes() throws ReflectiveOperationException {
        optiFine("fullscreenModeChecked").setBoolean(null, true);
        optiFine("desktopModeChecked").setBoolean(null, false);
    }

    private static Field optiFine(String name) throws ReflectiveOperationException {
        Field f = Class.forName("Config").getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static void set(boolean v) {
        try {
            if (note == null) {
                note = Display.class.getDeclaredField("window_resizable");
                note.setAccessible(true);
            }
            note.setBoolean(null, v);
        } catch (Exception e) {
            LOG.error("macwin FAIL no look into LWJGL", e);
        }
    }

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("macwin " + (ok ? "PASS " : "FAIL ") + what);
    }

    static void tick(Minecraft mc, int t) throws ReflectiveOperationException {
        if (t == 40) {
            check("nobody changed the window at the start", !Display.isResizable());
            set(true);
            samples(mc);
            helped("the start", 1);
        } else if (t == 45) {
            try {
                fullscreenNotes();
                noted = true;
                watch();
            } catch (ClassNotFoundException e) {
                LOG.info("macwin no OptiFine, no notes");
            }
        } else if (t == 55 && noted) {
            check("nobody changed the window with the notes of fullscreen", !Display.isResizable());
            set(true);
        }
        if (t < 60) return;
        int n = (t - 60) / 160, at = (t - 60) % 160;
        if (n >= TOGGLES) {
            if (at == 20) {
                LOG.info("macwin done, " + fails + " failed");
                mc.shutdown();
            }
            return;
        }
        if (at == 0) {
            mc.toggleFullscreen();
            LOG.info("macwin fullscreen " + (n + 1) + ": " + mc.isFullScreen() + " " + mc.displayWidth + "x" + mc.displayHeight);
        } else if (at == 40) {
            if (LIKE_OPTIFINE) likeOptiFine();
        } else if (at == 80) {
            mc.toggleFullscreen();
            watch();
            LOG.info("macwin window again: " + !mc.isFullScreen() + " " + mc.displayWidth + "x" + mc.displayHeight);
        } else if (at == 140) {
            check("nobody changed the window after fullscreen " + (n + 1), !Display.isResizable());
            set(true);
            helped("fullscreen " + (n + 1) + " and back", 3 + own);   // going there makes the window twice, coming back once
            own = 0;
        }
    }

    private static int before;

    /** The main thread stood still for each of the new windows (feature/MacNewWindow). */
    private static void helped(String what, int windows) {
        int n = MacNewWindow.held - before;
        before = MacNewWindow.held;
        check("the main thread waited for the windows of " + what + ": " + n + " (" + MacNewWindow.missed + " missed)",
                n >= windows && MacNewWindow.missed == 0);
    }

    /** OptiFine's Antialiasing: the option, what OptiFine thinks and what the window really has. */
    private static void samples(Minecraft mc) throws ReflectiveOperationException {
        int option, level;
        try {
            option = GameSettings.class.getField("ofAaLevel").getInt(mc.gameSettings);
            level = (Integer) Class.forName("Config").getMethod("getAntialiasingLevel").invoke(null);
        } catch (ClassNotFoundException | NoSuchFieldException e) {
            LOG.info("macwin no OptiFine");
            return;
        }
        int window = GL11.glGetInteger(GL13.GL_SAMPLES);
        check("antialiasing: option " + option + ", OptiFine " + level + ", window " + window,
                option == level && (level == 0 || window > 0));
    }
}
