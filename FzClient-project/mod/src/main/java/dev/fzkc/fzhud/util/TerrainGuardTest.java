package dev.fzkc.fzhud.util;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumWorldBlockLayer;
import net.minecraft.util.MathHelper;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * Dev check (-Dfzclient.uitest=terrainguard): the two reasons for "OpenGL Error: 1281" in chat (see TerrainGuard).
 * - Leaves nobody can see (a closed stone box, "Trees: Smart", Render Regions): 12 s in view without a line in chat. The
 *   leaves are there as soon as a side is opened, and the stone again when it is closed.
 * - The moment in between: the leaves are gone from the buffer already, and the piece still says that it has some. They
 *   are back as soon as the piece is built again.
 * - The chunk objects of a world that is gone take no more data, those of the new one do.
 * Without OptiFine only the last part has something to look for.
 */
public final class TerrainGuardTest {
    private TerrainGuardTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final int LAYERS = 4;
    private static int fails, empty;
    private static boolean regions;
    private static BlockPos box;
    private static float closed;

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("terrainguard " + (ok ? "PASS " : "FAIL ") + what);
    }

    /** Sets one of OptiFine's options (false = no OptiFine). */
    private static boolean option(Minecraft mc, String name, Object value) {
        try {
            mc.gameSettings.getClass().getField(name).set(mc.gameSettings, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static RenderChunk[] pieces(Minecraft mc) {
        return ReflectionHelper.<ViewFrustum, RenderGlobal>getPrivateValue(RenderGlobal.class, mc.renderGlobal, "viewFrustum", "field_175008_n").renderChunks;
    }

    private static int chatLines(Minecraft mc) {
        List<ChatLine> all = ReflectionHelper.getPrivateValue(GuiNewChat.class, mc.ingameGUI.getChatGUI(), "chatLines", "field_146252_h");
        int n = 0;
        for (ChatLine l : all) if (l.getChatComponent().getUnformattedText().contains("OpenGL")) n++;
        return n;
    }

    /** A stone box (7 x 7 x 10) full of leaves, alone in its piece of terrain. One side can be open. */
    private static void build(Minecraft mc, boolean open) {
        IBlockState stone = Blocks.stone.getDefaultState(), leaves = Blocks.leaves.getDefaultState(), air = Blocks.air.getDefaultState();
        for (int x = 3; x <= 9; x++) for (int y = 4; y <= 10; y++) for (int z = 3; z <= 12; z++) {
            boolean inside = y > 4 && y < 10 && z > 3 && z < 12;
            mc.theWorld.setBlockState(box.add(x, y, z), !inside || x == 9 || x == 3 && !open ? stone : x == 3 ? air : leaves, 2);
        }
    }

    /** Looks at the middle of the side that can be open. */
    private static void aim(Minecraft mc) {
        double dx = box.getX() + 3.5 - mc.thePlayer.posX, dy = box.getY() + 7.5 - mc.thePlayer.posY - mc.thePlayer.getEyeHeight(), dz = box.getZ() + 8 - mc.thePlayer.posZ;
        mc.thePlayer.rotationYaw = mc.thePlayer.prevRotationYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90;
        mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = (float) -Math.toDegrees(Math.atan2(dy, MathHelper.sqrt_double(dx * dx + dz * dz)));
    }

    /** How green the middle of the picture is (a third = grey). */
    private static float green(Minecraft mc) {
        int h = mc.displayHeight, n = h / 60;
        ByteBuffer b = BufferUtils.createByteBuffer(n * n * 4);
        if (OpenGlHelper.isFramebufferEnabled()) mc.getFramebuffer().bindFramebuffer(false);
        GL11.glReadPixels(mc.displayWidth / 2 + h / 90, h / 2 - h / 45, n, n, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, b);   // just beside the crosshair
        long green = 0, all = 1;
        for (int i = 0; i < b.capacity(); i++) {
            int v = b.get(i) & 255;
            if (i % 4 == 1) green += v;
            if (i % 4 != 3) all += v;
        }
        return green / (float) all;
    }

    private static int noError() {
        int first = GL11.glGetError();
        for (int i = 0; i < 8 && GL11.glGetError() != 0; i++) { }
        return first;
    }

    public static void tick(Minecraft mc, int w) {
        try {
            if (w == 1) {
                option(mc, "ofTrees", 4);
                option(mc, "ofShowGlErrors", true);
                regions = option(mc, "ofRenderRegions", true);
                mc.gameSettings.renderDistanceChunks = 8;
                mc.thePlayer.inventory.currentItem = 8;
                mc.renderGlobal.loadRenderers();
                // two pieces to the east, two up: nothing but air there
                box = new BlockPos((MathHelper.floor_double(mc.thePlayer.posX) >> 4) + 2 << 4, ((int) mc.thePlayer.posY >> 4) + 2 << 4, MathHelper.floor_double(mc.thePlayer.posZ) >> 4 << 4);
                LOG.info("terrainguard shaders=" + FontCache.shaderPackOn() + " regions=" + regions + " box in " + box + ", player at " + mc.thePlayer.getPosition());
            }
            if (w == 40) build(mc, false);
            if (w > 1) aim(mc);
            if (w == 60) empty = TerrainGuard.empty;
            if (w == 300) {
                int n = TerrainGuard.empty - empty;
                closed = green(mc);
                check("hidden leaves in view for 12 s: " + n + " times nothing to draw", regions ? n > 0 : n == 0);
                check("no OpenGL line in chat (" + chatLines(mc) + ")", chatLines(mc) == 0);
                DevTest.shot(mc, "terrainguard_1_closed");
            }
            if (w == 302) build(mc, true);
            if (w == 340) empty = TerrainGuard.empty;
            if (w == 360) {
                float g = green(mc);
                check("the open box shows its leaves (green " + closed + " -> " + g + ")", g > closed + 0.04f);
                check("and nothing is left out (" + (TerrainGuard.empty - empty) + ")", TerrainGuard.empty == empty);
                DevTest.shot(mc, "terrainguard_2_open");
            }
            // (some time after a picture: while it is saved, ticks pile up and run without a frame between them)
            if (w == 380 && regions) {
                empty = TerrainGuard.empty;
                // (the leaves are in one of the two, depending on the mipmaps)
                for (RenderChunk c : pieces(mc)) if (c.getPosition().equals(box))
                    for (EnumWorldBlockLayer l : new EnumWorldBlockLayer[] { EnumWorldBlockLayer.CUTOUT_MIPPED, EnumWorldBlockLayer.CUTOUT }) c.getVertexBufferByLayer(l.ordinal()).bufferData(BufferUtils.createByteBuffer(0));
            }
            if (w == 386 && regions) check("emptied, and still marked as something to draw: left out (" + (TerrainGuard.empty - empty) + ")", TerrainGuard.empty > empty);
            if (w == 388) mc.theWorld.markBlockRangeForRenderUpdate(box, box.add(15, 15, 15));
            if (w == 410 && regions) {
                float g = green(mc);
                check("built again: the leaves are back (green " + g + ")", g > closed + 0.04f);
            }
            if (w == 412) build(mc, false);
            if (w == 434) empty = TerrainGuard.empty;
            if (w == 454) {
                float g = green(mc);
                check("closed again: stone (green " + g + ")", Math.abs(g - closed) < 0.01f);
                check("and left out again (" + (TerrainGuard.empty - empty) + ")", regions == TerrainGuard.empty > empty);
                DevTest.shot(mc, "terrainguard_3_closed");
            }
            if (w == 456) {
                int flag = noError();
                check("nothing refused up to here (error " + flag + ")", flag == 0);
                RenderChunk[] old = pieces(mc);
                ByteBuffer data = BufferUtils.createByteBuffer(4 * 56);   // a few corners, with and without a shader pack
                mc.renderGlobal.loadRenderers();
                int before = TerrainGuard.late, n = 0;
                for (int i = 0; i < 200; i++) for (int l = 0; l < LAYERS; l++) { old[i].getVertexBufferByLayer(l).bufferData(data); n++; }
                int err = noError();
                check("the old world's pieces take no data (" + (TerrainGuard.late - before) + " of " + n + " left out, error " + err + ")", TerrainGuard.late - before == n && err == 0);
                before = TerrainGuard.late;
                pieces(mc)[0].getVertexBufferByLayer(0).bufferData(data);
                err = noError();
                check("the new world's pieces do (error " + err + ")", TerrainGuard.late == before && err == 0);
            }
            if (w == 490) empty = TerrainGuard.empty;
            if (w == 524) {
                float g = green(mc);
                String seen = mc.renderGlobal.getDebugInfoRenders();
                int flag = noError();
                check("the new grid is drawn (" + seen + ")", !seen.startsWith("C: 0/") && Math.abs(g - closed) < 0.01f);
                // (OptiFine looks only every 10 s, so the chat alone would not tell)
                check("its hidden leaves are left out too (" + (TerrainGuard.empty - empty) + ", error " + flag + ")", regions == TerrainGuard.empty > empty && flag == 0);
                check("still no OpenGL line in chat", chatLines(mc) == 0);
                DevTest.shot(mc, "terrainguard_4_new");
            }
            if (w == 534) {
                LOG.info("terrainguard done fails=" + fails);
                mc.shutdown();
            }
        } catch (Throwable t) {
            LOG.error("terrainguard FAIL", t);
            mc.shutdown();
        }
    }
}
