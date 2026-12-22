package dev.fzkc.fzhud.util;

import org.apache.logging.log4j.LogManager;

import java.lang.reflect.Method;

/**
 * Read-only questions to OptiFine (when it is installed), asked by reflection through its public methods. Nothing of
 * OptiFine is changed. Without OptiFine every answer is "no".
 * <p>
 * isShaders() is asked once per frame (from FzHud's render tick) and kept, so hooks that run several times per frame
 * only read a field.
 */
public final class OptiFineInfo {
    private OptiFineInfo() {}

    private static boolean looked;
    private static Method isShaders, isFastRender;
    private static boolean shaders;

    private static void look() {
        if (looked) return;
        looked = true;
        try {
            Class<?> cfg = Class.forName("Config");
            isShaders = cfg.getMethod("isShaders");
            try { isFastRender = cfg.getMethod("isFastRender"); } catch (Throwable ignored) {}
        } catch (Throwable t) {
            isShaders = null; // no OptiFine
        }
        LogManager.getLogger("FzClient").info("OptiFineInfo optifine=" + (isShaders != null));
    }

    /** Called once at the start of every frame. */
    public static void frame() {
        look();
        shaders = isShaders != null && call(isShaders);
    }

    /** OptiFine shaders are on (as of the start of this frame). */
    public static boolean isShaders() {
        return shaders;
    }

    public static boolean isFastRender() {
        look();
        return isFastRender != null && call(isFastRender);
    }

    private static boolean call(Method m) {
        try {
            return (Boolean) m.invoke(null);
        } catch (Throwable t) {
            return false;
        }
    }
}
