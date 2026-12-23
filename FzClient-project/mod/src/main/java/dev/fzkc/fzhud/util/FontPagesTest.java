package dev.fzkc.fzhud.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.IntBuffer;

/**
 * Dev check (-Dfzclient.uitest=fontpages): letter pictures read ahead (FontPages) must be the ones the game loads
 * itself (every pixel, the filters, with a shader pack the normal and specular pictures), and be there much faster.
 */
public final class FontPagesTest {
    private FontPagesTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int fails, step, since;

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("fontpages " + (ok ? "PASS " : "FAIL ") + what);
    }

    private static int[] pixels(int id, int[] size) {
        GlStateManager.bindTexture(id);
        size[0] = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        size[1] = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        size[2] = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
        size[3] = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER);
        size[4] = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S);
        int n = size[0] * size[1];
        IntBuffer b = BufferUtils.createIntBuffer(Math.max(1, n));
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, b);
        int[] px = new int[n];
        b.get(px);
        return px;
    }

    private static int side(AbstractTexture t, String field) throws Exception {
        Object m = AbstractTexture.class.getMethod("getMultiTexID").invoke(t);
        return m.getClass().getField(field).getInt(m);
    }

    private static long load(AbstractTexture t, Minecraft mc) throws Exception {
        GL11.glFinish();
        long t0 = System.nanoTime();
        t.loadTexture(mc.getResourceManager());
        GL11.glFinish();
        return System.nanoTime() - t0;
    }

    private static ITextureObject drawn(Minecraft mc, char c) {
        mc.fontRendererObj.drawStringWithShadow(String.valueOf(c), 5, 5, 0xFFFFFF);
        return mc.getTextureManager().getTexture(((FontPages.Source) mc.fontRendererObj).fzhud$page(c >> 8));
    }

    public static void tick(Minecraft mc, int w) {
        try {
            since++;
            if (step == 0 && (FontPages.finished || since > 1200)) {
                step = 1;
                since = 0;
                check("read ahead: " + FontPages.count() + " pictures", FontPages.count() > 100);
                boolean shaders = FontCache.shaderPackOn();
                long game = 0, ours = 0;
                int n = 0;
                for (int p : new int[]{0x30, 0x00, 0x27, 0x4e, 0x5b, 0x67, 0x90, 0xac, 0xff}) {
                    ResourceLocation at = ((FontPages.Source) mc.fontRendererObj).fzhud$page(p);
                    FontPages.Page page = FontPages.read(mc.getResourceManager(), at, true);
                    if (page == null) { check("page " + Integer.toHexString(p) + " kept", false); continue; }
                    AbstractTexture a = new SimpleTexture(at), b = new FontPages.Picture(at, page);
                    long ta = load(a, mc), tb = load(b, mc);
                    game += ta;
                    ours += tb;
                    n++;
                    int[] sa = new int[5], sb = new int[5];
                    int[] pa = pixels(a.getGlTextureId(), sa), pb = pixels(b.getGlTextureId(), sb);
                    boolean same = java.util.Arrays.equals(pa, pb) && java.util.Arrays.equals(sa, sb);
                    if (shaders) for (String f : new String[]{"norm", "spec"}) {
                        int[] na = pixels(side(a, f), sa), nb = pixels(side(b, f), sb);
                        for (int v : na) if (v != nb[0]) { same = false; break; }
                    }
                    load(b, mc);   // again, as after a resource reload
                    same &= java.util.Arrays.equals(pa, pixels(b.getGlTextureId(), sb));
                    check(String.format("page %02x %dx%d the same, %.1f ms -> %.1f ms", p, page.w, page.h, ta / 1e6, tb / 1e6), same);
                    a.deleteGlTexture();
                    b.deleteGlTexture();
                }
                LOG.info(String.format("fontpages shaders=%s average per picture: %.1f ms -> %.1f ms", shaders, game / 1e6 / n, ours / 1e6 / n));
                char fresh = 0;
                for (int p = 0x50; p < 0x9e && fresh == 0; p++) if (!FontPages.wasUsed(p)) fresh = (char) (p << 8 | 0x10);
                check("first use takes the picture read ahead", drawn(mc, fresh) instanceof FontPages.Picture);
                mc.refreshResources();
                check("resource reload throws the old ones away", FontPages.count() == 0 && !FontPages.finished);
                check("a picture in use is there after the reload", drawn(mc, fresh) instanceof FontPages.Picture);
                dev.fzkc.fzhud.Modules.optFontPages.value = false;
                check("switched off: the game loads it itself", drawn(mc, '\u9f9f').getClass() == SimpleTexture.class);
                dev.fzkc.fzhud.Modules.optFontPages.value = true;
                int err = GL11.glGetError();
                check("no GL error (" + err + ")", err == 0);
            } else if (step == 1 && (FontPages.finished || since > 1200)) {
                step = 2;
                check("read again after the reload: " + FontPages.count(), FontPages.count() > 100);
                LOG.info("fontpages done fails=" + fails);
                mc.shutdown();
            }
        } catch (Throwable t) {
            LOG.error("fontpages FAIL", t);
            mc.shutdown();
        }
    }
}
