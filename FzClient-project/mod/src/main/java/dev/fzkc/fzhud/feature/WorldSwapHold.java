package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Fast World Swap "shaderhold": with an OptiFine shader pack that has its own folder per dimension (BSL and most
 * big packs), OptiFine throws its shaders away whenever the world's dimension changes and compiles them all again
 * on the next frame that draws the world (1-2 s with a big pack, the game stands still meanwhile).
 * <p>
 * A server move on Hypixel (a proxy) first sends you into a stand-in world of another dimension and then into the
 * real one. If one frame draws the stand-in world, the shaders are compiled for it and then once more for the real
 * world: two stalls instead of one. So after a Respawn into another dimension the world is not drawn (the last
 * picture stays, as behind the game's own "Downloading terrain" screen) until the server places you in it
 * (position packet) or the next Respawn comes, at most {@link #MAX_MS}. Only while a shader pack is on: without one
 * nothing is reloaded and the world is drawn as before.
 * <p>
 * Only OptiFine's public "shader pack loaded" flag is read; nothing of OptiFine is changed.
 */
public final class WorldSwapHold {
    /** One instance for the tick event. */
    public WorldSwapHold() {}

    /** Longest hold: vanilla itself shows the terrain screen until the position packet, this is only a safety net. */
    public static final long MAX_MS = 3000L;

    private static boolean holding;
    private static long since;
    private static int dimBefore = Integer.MIN_VALUE;
    /** Held moves so far (for the dev check). */
    public static int holds;
    /** Why the last hold ended (for the dev check). */
    public static String released = "";

    private static java.lang.reflect.Field packLoaded;
    private static boolean noOptiFine;

    private static boolean shaders() {
        if (noOptiFine) return false;
        try {
            if (packLoaded == null) packLoaded = Class.forName("net.optifine.shaders.Shaders").getField("shaderPackLoaded");
            return packLoaded.getBoolean(null);
        } catch (Throwable t) {
            noOptiFine = true;
            return false;
        }
    }

    /** Start of a Respawn packet on the game thread. */
    public static void beforeRespawn(Minecraft mc) {
        dimBefore = mc.thePlayer == null ? Integer.MIN_VALUE : mc.thePlayer.dimension;
    }

    /** End of a Respawn packet on the game thread (the new world is already set). */
    public static void afterRespawn(Minecraft mc, int dim) {
        if (holding) {   // the next Respawn: this is the world we stay in
            release(mc, "respawn");
            return;
        }
        if (dim == dimBefore || !Modules.noLoading.enabled || !Modules.noLoadingShaderHold.get() || !shaders()) return;
        holding = true;
        holds++;
        since = System.currentTimeMillis();
        mc.skipRenderWorld = true;
    }

    /** The server placed the player (S08): this world is the real one. */
    public static void positioned(Minecraft mc) {
        if (holding) release(mc, "position");
    }

    public static boolean holding() { return holding; }

    private static void release(Minecraft mc, String why) {
        released = why;
        holding = false;
        mc.skipRenderWorld = false;
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (!holding || event.phase != TickEvent.Phase.START) return;
        Minecraft mc = Minecraft.getMinecraft();
        // a menu opened (the game then draws again by itself), left the server, or nothing came in time
        String why = mc.theWorld == null ? "no world" : mc.currentScreen != null ? "menu" : System.currentTimeMillis() - since > MAX_MS ? "time"
                : !Modules.noLoading.enabled || !Modules.noLoadingShaderHold.get() ? "off" : null;
        if (why != null) release(mc, why);
    }
}
