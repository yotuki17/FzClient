package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLContext;

/**
 * Performance "シェーダー使用中のドライバーの待ちをなくす". With a shader pack the driver is asked for errors
 * (glGetError) for every single entity. NVIDIA's driver works on a second thread by default, and every such question
 * waits until that thread is done: with 1500 armor stands (a decorated Hypixel lobby) that was about 80% of the frame.
 * Synchronous debug output makes the driver work on the game's own thread, where the question costs almost nothing.
 * The driver keeps this until the game is closed, so it is switched on only once a shader pack is really in use.
 */
public final class DriverWait {
    private DriverWait() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DriverWait");
    private static final int DEBUG_OUTPUT = 0x92E0, DEBUG_OUTPUT_SYNCHRONOUS = 0x8242;
    /** Dev switch for measurements: "off" never, "always" also without a shader pack. */
    private static final String DEV = System.getProperty("fzclient.driverwait", "");
    private static boolean done;

    /** End of every frame, on the thread that owns the OpenGL context. */
    public static void frame() {
        if (done || !Modules.optimize.enabled || !Modules.optDriverWait.get()) return;
        if (!"always".equals(DEV) && !dev.fzkc.fzhud.util.FontCache.shaderPackOn()) return;
        done = true;
        if ("off".equals(DEV)) return;
        try {
            String vendor = GL11.glGetString(GL11.GL_VENDOR);
            ContextCapabilities caps = GLContext.getCapabilities();
            if (vendor == null || !vendor.contains("NVIDIA") || !(caps.OpenGL43 || caps.GL_KHR_debug)) {
                LOG.info("not used with this graphics driver ({})", vendor);
                return;
            }
            GL11.glEnable(DEBUG_OUTPUT);
            GL11.glEnable(DEBUG_OUTPUT_SYNCHRONOUS);
            LOG.info("shader pack in use: the driver no longer works on its own thread");
        } catch (Throwable t) {
            LOG.warn("could not change the driver mode", t);
        }
    }
}
