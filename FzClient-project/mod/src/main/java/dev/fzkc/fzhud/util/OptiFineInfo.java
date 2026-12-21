package dev.fzkc.fzhud.util;

import net.minecraft.world.World;
import org.apache.logging.log4j.LogManager;

import java.lang.reflect.Method;

/**
 * Read-only questions to OptiFine (when it is installed), asked by reflection through its public methods. Nothing of
 * OptiFine is changed. Without OptiFine every answer is "no".
 * <p>
 * isShaders() is asked once per frame (from FzHud's render tick) and kept, so the sky and colour hooks, which run
 * several times per frame, only read a field.
 */
public final class OptiFineInfo {
    private OptiFineInfo() {}

    private static boolean looked;
    private static Method isShaders, isCustomSky, hasSkyLayers, isFastRender;
    private static boolean shaders;

    private static void look() {
        if (looked) return;
        looked = true;
        try {
            Class<?> cfg = Class.forName("Config");
            isShaders = cfg.getMethod("isShaders");
            try { isCustomSky = cfg.getMethod("isCustomSky"); } catch (Throwable ignored) {}
            try { isFastRender = cfg.getMethod("isFastRender"); } catch (Throwable ignored) {}
        } catch (Throwable t) {
            isShaders = null; // no OptiFine
        }
        try {
            Class<?> sky;
            try {
                sky = Class.forName("net.optifine.CustomSky");
            } catch (ClassNotFoundException old) {
                sky = Class.forName("CustomSky");   // older OptiFine builds kept it in the default package
            }
            hasSkyLayers = sky.getMethod("hasSkyLayers", World.class);
        } catch (Throwable t) {
            hasSkyLayers = null;
        }
        LogManager.getLogger("FzClient").info("OptiFineInfo optifine=" + (isShaders != null) + " hasSkyLayers=" + (hasSkyLayers != null));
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

    /** A resource pack gives this world its own sky layers (OptiFine Custom Sky). */
    public static boolean customSkyLayers(World w) {
        look();
        if (hasSkyLayers == null) return false;
        if (isCustomSky != null && !call(isCustomSky)) return false;
        try {
            return (Boolean) hasSkyLayers.invoke(null, w);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isFastRender() {
        look();
        return isFastRender != null && call(isFastRender);
    }

    public static boolean hasSkyLayersMethod() {
        look();
        return hasSkyLayers != null;
    }

    private static boolean call(Method m) {
        try {
            return (Boolean) m.invoke(null);
        } catch (Throwable t) {
            return false;
        }
    }
}
