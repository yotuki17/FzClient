package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.renderer.OpenGlHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GLContext;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Performance "ワールドを移動したときの準備を速くする". For every new world the game makes a grid of chunk drawing
 * objects (33 x 33 x 16 of them at render distance 16). Each one asks the graphics driver four times for the name of a
 * new buffer and once for a matrix. NVIDIA's driver works on a second thread as long as no shader pack is used, and
 * every such question waits for that thread: 0.15 to 0.3 s at each change of lobby or game. The answers are the same
 * without the waiting: all names are asked for at once, and the matrix (always the same one) only the first time.
 */
public final class ChunkGrid {
    private ChunkGrid() {}

    /** Names for the grid being made; what is left lies between position and limit. Main thread only. */
    private static IntBuffer names;
    /** The matrix as the driver gave it the first time. */
    private static float[] matrix;

    private static boolean on() { return Modules.optimize.enabled && Modules.optChunkGrid.get(); }

    /** The grid is about to be made and will need this many buffers. */
    public static void begin(int buffers) {
        end();
        if (buffers <= 0 || !on() || !OpenGlHelper.useVbo() || !GLContext.getCapabilities().OpenGL15) return;
        IntBuffer b = BufferUtils.createIntBuffer(buffers);
        GL15.glGenBuffers(b);
        names = b;
    }

    /** The name for one more buffer. */
    public static int next() {
        IntBuffer b = names;
        return b != null && b.hasRemaining() ? b.get() : OpenGlHelper.glGenBuffers();
    }

    /** The grid is there: names nobody took are given back. */
    public static void end() {
        IntBuffer b = names;
        names = null;
        if (b != null && b.hasRemaining()) GL15.glDeleteBuffers(b);
    }

    /** Fills in the matrix of a chunk (false = not known yet, the game has to ask for it). */
    public static boolean fill(FloatBuffer to) {
        float[] m = matrix;
        if (m == null || !on()) return false;
        for (int i = 0; i < 16; i++) to.put(i, m[i]);
        return true;
    }

    /** The game has just asked for the matrix: kept, when it is the one it has to be (a tiny bit larger around the middle). */
    public static void learn(FloatBuffer from) {
        if (matrix != null) return;
        float[] m = new float[16];
        for (int i = 0; i < 16; i++) {
            m[i] = from.get(i);
            if (!(Math.abs(m[i] - (i % 5 == 0 ? 1 : 0)) < 1e-4f)) return;
        }
        matrix = m;
    }

    /** For the test. */
    static int left() { return names == null ? 0 : names.remaining(); }
    static float[] matrix() { return matrix; }
}
