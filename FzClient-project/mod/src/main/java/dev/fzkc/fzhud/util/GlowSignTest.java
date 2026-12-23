package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.IntBuffer;

/**
 * Dev check (-Dfzclient.uitest=glowsign, with a resource pack that has a glowing picture for signs): OptiFine draws
 * such a sign a second time, fully lit, with an empty picture in place of every one that does not glow. The text on it
 * must look the same with the text cache and the letter pictures read ahead as without them.
 */
public final class GlowSignTest {
    private GlowSignTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static String[] lines;
    /** A picture of 256 letters that nothing has used before. */
    private static int page = -1;
    private static int fails, at0;
    private static int[] ours, game;
    private static BlockPos sign;

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("glowsign " + (ok ? "PASS " : "FAIL ") + what);
    }

    /** The last frame. */
    private static int[] picture(Minecraft mc, String name) {
        int w = mc.displayWidth, h = mc.displayHeight;
        if (OpenGlHelper.isFramebufferEnabled()) mc.getFramebuffer().bindFramebuffer(false);
        IntBuffer b = BufferUtils.createIntBuffer(w * h);
        GL11.glReadPixels(0, 0, w, h, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, b);
        int[] px = new int[w * h];
        b.get(px);
        for (int i = 0; i < px.length; i++) px[i] &= 0xFFFFFF;
        DevTest.shot(mc, "glowsign_" + name);
        return px;
    }

    private static int differ(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) n++;
        return n;
    }

    private static boolean near(int a, int b) {
        for (int s = 0; s <= 16; s += 8) if (Math.abs((a >> s & 255) - (b >> s & 255)) > 3) return false;
        return true;
    }

    /** The two pictures differ here only because the edge of a letter falls right between two pixels: each has the other's colour next to it. */
    private static boolean edge(int i, int w) {
        boolean a = false, b = false;
        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            int j = i + dy * w + dx;
            if (j == i || j < 0 || j >= ours.length) continue;
            if (near(game[j], ours[i])) a = true;
            if (near(ours[j], game[i])) b = true;
        }
        return a && b;
    }

    /** The parts that are lit: their average brightness. */
    private static double light(int[] a, int[] without) {
        long sum = 0;
        int n = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != without[i]) {
            sum += (a[i] >> 16 & 255) + (a[i] >> 8 & 255) + (a[i] & 255);
            n++;
        }
        return n == 0 ? 0 : sum / 3.0 / n;
    }

    /** Where there are letters: how far "ours" is from the game's, against how far the letters stand out (0 = the same). */
    private static double apart(int[] ours, int[] game, int[] none) {
        long d = 0, all = 0;
        for (int i = 0; i < game.length; i++) {
            int out = 0, off = 0;
            for (int s = 0; s <= 16; s += 8) {
                out += Math.abs((game[i] >> s & 255) - (none[i] >> s & 255));
                off += Math.abs((game[i] >> s & 255) - (ours[i] >> s & 255));
            }
            if (out < 60) continue;   // (a shader pack's picture is never quite still)
            all += out;
            d += off;
            letters++;
        }
        return all == 0 ? 1 : (double) d / all;
    }

    private static int letters;

    private static void text(Minecraft mc, boolean on) {
        TileEntity te = mc.theWorld.getTileEntity(sign);
        for (int l = 0; l < 4; l++) ((TileEntitySign) te).signText[l] = new ChatComponentText(on ? lines[l] : "");
    }

    public static void tick(Minecraft mc, int w) {
        try {
            if (w == 1) {
                mc.gameSettings.hideGUI = true;
                mc.gameSettings.gammaSetting = 1f;   // a dark room, but the text can be seen
                mc.thePlayer.rotationYaw = 0;
                mc.thePlayer.rotationPitch = 10;
                mc.thePlayer.capabilities.allowFlying = mc.thePlayer.capabilities.isFlying = true;
                BlockPos p = new BlockPos(mc.thePlayer);
                for (int x = -3; x <= 3; x++) for (int y = -2; y <= 4; y++) for (int z = -3; z <= 4; z++) {
                    boolean wall = Math.abs(x) == 3 || y == -2 || y == 4 || z == -3 || z == 4;
                    mc.theWorld.setBlockState(p.add(x, y, z), (wall ? Blocks.stone : Blocks.air).getDefaultState());
                }
                sign = p.add(0, 0, 2);
                // (a shader pack does not care for the brightness setting: a lamp behind the player)
                if (FontCache.shaderPackOn()) mc.theWorld.setBlockState(p.add(0, 1, -3), Blocks.glowstone.getDefaultState());
            }
            if (at0 == 0) {
                if (w < 60 || !FontPages.finished && w < 1200) return;
                at0 = w;
                for (int p = 0x50; p < 0x9e && page < 0; p++) if (!FontPages.wasUsed(p)) page = p;
                String four = "" + (char) (page << 8 | 0x10) + (char) (page << 8 | 0x11) + (char) (page << 8 | 0x12) + (char) (page << 8 | 0x13);
                lines = new String[]{"Glow ABC 123", four, "\u00a7cRed \u00a7l" + four, ""};
                mc.theWorld.setBlockState(sign, Blocks.standing_sign.getStateFromMeta(8));
                text(mc, true);
                Modules.optFont.value = Modules.optFontPages.value = true;
            }
            int t = w - at0;
            if (t == 60) {
                ITextureObject board = mc.getTextureManager().getTexture(new ResourceLocation("textures/entity/sign.png"));
                check("the pack has a glowing sign", board != null && board.getClass().getField("locationEmissive").get(board) != null);
                check("letters read ahead are in use", mc.getTextureManager().getTexture(((FontPages.Source) mc.fontRendererObj).fzhud$page(page)) instanceof FontPages.Picture);
                ours = picture(mc, "ours");
                // the game's own way: no text cache, its own letter pictures
                Modules.optFont.value = Modules.optFontPages.value = false;
                for (int p = 0; p < 256; p++) {
                    ResourceLocation l = ((FontPages.Source) mc.fontRendererObj).fzhud$page(p);
                    if (mc.getTextureManager().getTexture(l) != null) mc.getTextureManager().deleteTexture(l);
                }
            }
            if (t == 120) {
                ITextureObject own = mc.getTextureManager().getTexture(((FontPages.Source) mc.fontRendererObj).fzhud$page(page));
                check("the game's own letter pictures are in use", own != null && own.getClass() == SimpleTexture.class);
                game = picture(mc, "game");
                text(mc, false);
            }
            if (t == 180) {
                int[] none = picture(mc, "none");
                int a = differ(ours, none), b = differ(game, none), d = differ(ours, game);
                LOG.info(String.format("glowsign letters: %d pixels, brightness %.0f; the game's: %d pixels, brightness %.0f", a, light(ours, none), b, light(game, none)));
                check("the game's text is there (" + b + " pixels)", b > 500);
                check("ours is there (" + a + " pixels)", a > 500);
                if (FontCache.shaderPackOn()) {
                    double off = apart(ours, game, none);
                    check(String.format("the same letters (%d pixels, %.0f %% apart)", letters, off * 100), letters > 500 && off < 0.2);
                } else {
                    int odd = 0, said = 0, wide = mc.displayWidth;
                    for (int i = 0; i < ours.length; i++) if (ours[i] != game[i]) {
                        boolean e = edge(i, wide);
                        if (!e) odd++;
                        if (said++ < 6) LOG.info(String.format("glowsign pixel %d,%d: ours %06x, the game's %06x, without the text %06x%s", i % wide, i / wide, ours[i], game[i], none[i], e ? " (a letter's edge)" : ""));
                    }
                    check("the same picture (" + d + " pixels differ, " + odd + " of them not at a letter's edge)", d <= 3 && odd == 0);
                }
                LOG.info("glowsign done fails=" + fails);
                mc.shutdown();
            }
        } catch (Throwable t) {
            LOG.error("glowsign FAIL", t);
            mc.shutdown();
        }
    }
}
