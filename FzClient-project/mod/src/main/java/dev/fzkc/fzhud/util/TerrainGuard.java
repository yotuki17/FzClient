package dev.fzkc.fzhud.util;

import org.apache.logging.log4j.LogManager;

/**
 * No more "OpenGL Error: 1281 (Invalid value)" in chat. With OptiFine's Render Regions many pieces of terrain
 * (16 x 16 x 16 blocks) share one large buffer on the graphics card, and the driver is asked for two things it has to
 * refuse:
 * - A piece that is finished just after you moved to another world is still written to the buffer of the old one, which
 *   was deleted a moment before. Nobody will ever see that piece.
 * - With "Trees: Smart" a piece whose leaves all hide each other says "I have leaves to draw" and holds none. It has no
 *   place in the shared buffer (-1), and every frame with it in view asks for "0 corners from corner -1 on".
 * Both are left out before they get to OptiFine, in the game's own classes (mixin/MixinVertexBuffer takes no data for a
 * piece that is gone, mixin/MixinVboRenderList does not draw a layer that holds nothing). What you see is the same.
 */
public final class TerrainGuard {
    private TerrainGuard() {}

    /** The data of one layer of one piece of terrain (mixin/MixinVertexBuffer). */
    public interface Buffer {
        /** The piece was thrown away: nothing is written for it any more. */
        void fzhud$gone();

        /** It has no buffer of its own (its data goes into a shared one), and the last data was empty: nothing to draw. */
        boolean fzhud$nothing();
    }

    /** How often something was left out (for the test; the first time of each kind is noted in the log). */
    static int late, empty;

    public static void late() {
        if (late++ == 0) LogManager.getLogger("FzClient-Terrain").info("a piece of terrain came after its world was gone: left out");
    }

    public static void empty() {
        if (empty++ == 0) LogManager.getLogger("FzClient-Terrain").info("a piece of terrain has a layer without anything to draw: left out");
    }
}
