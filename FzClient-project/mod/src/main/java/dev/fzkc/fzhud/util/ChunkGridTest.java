package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.client.renderer.vertex.VertexBuffer;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;
import java.util.HashSet;
import java.util.Set;

/**
 * Dev check (-Dfzclient.uitest=chunkgrid): the grid of chunk objects made by ChunkGrid must be the one the game makes
 * (same matrix in every chunk, a buffer name of its own for every layer), and be there much faster. Also pictures of the
 * world drawn with each, and the time of a step into the next chunk.
 */
public final class ChunkGridTest {
    private ChunkGridTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int fails;

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("chunkgrid " + (ok ? "PASS " : "FAIL ") + what);
    }

    private static ViewFrustum grid(Minecraft mc) {
        return ReflectionHelper.getPrivateValue(RenderGlobal.class, mc.renderGlobal, "viewFrustum", "field_175008_n");
    }

    private static int bits(RenderChunk c, int i) {
        FloatBuffer b = ReflectionHelper.getPrivateValue(RenderChunk.class, c, "modelviewMatrix", "field_178597_k");
        return Float.floatToRawIntBits(b.get(i));
    }

    /** Average ms of making the grid anew. */
    private static double make(Minecraft mc, int times) {
        long sum = 0;
        for (int i = 0; i < times + 1; i++) {
            GL11.glFinish();
            long t = System.nanoTime();
            mc.renderGlobal.loadRenderers();
            if (i > 0) sum += System.nanoTime() - t;
        }
        return sum / 1e6 / times;
    }

    /** Average ms of walking into the next chunk (a row of chunk objects moves). */
    private static double step(Minecraft mc, int times) {
        ViewFrustum v = grid(mc);
        double x = mc.thePlayer.posX, z = mc.thePlayer.posZ;
        v.updateChunkPositions(x, z);
        GL11.glFinish();
        long t = System.nanoTime();
        for (int i = 1; i <= times; i++) v.updateChunkPositions(x + 16 * i, z);
        double ms = (System.nanoTime() - t) / 1e6 / times;
        v.updateChunkPositions(x, z);
        return ms;
    }

    private static int[] reference;

    private static void look(Minecraft mc, String who) {
        RenderChunk[] all = grid(mc).renderChunks;
        int odd = 0, none = 0;
        Set<Integer> names = new HashSet<Integer>();
        int n = 0;
        for (RenderChunk c : all) {
            if (reference == null) {
                reference = new int[16];
                for (int i = 0; i < 16; i++) reference[i] = bits(c, i);
            }
            for (int i = 0; i < 16; i++) if (bits(c, i) != reference[i]) { odd++; break; }
            for (int l = 0; l < 4; l++) {
                int id = ReflectionHelper.<Integer, VertexBuffer>getPrivateValue(VertexBuffer.class, c.getVertexBufferByLayer(l), "glBufferId", "field_177365_a");
                if (id == -1) none++;   // OptiFine's render regions: many chunks share one buffer
                else { names.add(id); n++; if (id <= 0) odd++; }
            }
        }
        check(who + ": " + all.length + " chunks, the same matrix in all, " + names.size() + " own buffers (" + none + " shared)", odd == 0 && names.size() == n);
    }

    public static void tick(Minecraft mc, int w) {
        try {
            if (w == 1) {
                mc.gameSettings.renderDistanceChunks = 16;
                mc.thePlayer.rotationPitch = 12;
                mc.thePlayer.inventory.currentItem = 8;   // an empty hand: nothing that glints
            }
            if (w == 160) {
                boolean shaders = FontCache.shaderPackOn();
                Modules.optChunkGrid.value = false;
                double off = make(mc, 5), stepOff = step(mc, 16);
                look(mc, "the game's");
                Modules.optChunkGrid.value = true;
                double on = make(mc, 5), stepOn = step(mc, 16);
                look(mc, "ours");
                check("no names left over", ChunkGrid.left() == 0 && ChunkGrid.matrix() != null);
                LOG.info(String.format("chunkgrid shaders=%s new world %.1f ms -> %.1f ms, step into the next chunk %.2f ms -> %.2f ms", shaders, off, on, stepOff, stepOn));
                int err = GL11.glGetError();
                check("no GL error (" + err + ")", err == 0);
            }
            if (w == 360) DevTest.shot(mc, "chunkgrid_ours");
            if (w == 362) {
                Modules.optChunkGrid.value = false;
                mc.renderGlobal.loadRenderers();
            }
            if (w == 562) DevTest.shot(mc, "chunkgrid_game");
            if (w == 570) {
                LOG.info("chunkgrid done fails=" + fails);
                mc.shutdown();
            }
        } catch (Throwable t) {
            LOG.error("chunkgrid FAIL", t);
            mc.shutdown();
        }
    }
}
