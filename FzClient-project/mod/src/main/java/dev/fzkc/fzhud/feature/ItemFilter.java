package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.ITextureObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GLContext;

/**
 * Part of Performance "アイテムの描画をキャッシュ". For every single item in the world the game switches the filter of the
 * whole block texture (4096 x 4096 with a resource pack) to "no mipmaps" and back again. Changing a texture that is in
 * use is slow for the graphics card: 1500 decorations took 10 ms per frame for that alone. A sampler object says the
 * same thing without touching the texture: bound for the item, unbound afterwards. The picture is the same. Not used in
 * OptiFine's multi-texture mode (Anisotropic Filtering / Antialiasing), where items use other textures than this one.
 */
public final class ItemFilter {
    private ItemFilter() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-ItemFilter");
    private static final boolean OFF = System.getProperty("fzclient.noitemfilter") != null;
    private static Boolean supported;
    private static int sampler, samplerFor = -1;
    private static boolean bound;

    /** Instead of setBlurMipmap(false, false) on the bound block texture. False = do it the normal way. */
    public static boolean begin(ITextureObject atlas) {
        if (OFF || bound || !Modules.optimize.enabled || !Modules.optItemCache.get() || !ItemCache.oneTexture()) return false;
        if (supported == null) supported = GLContext.getCapabilities().OpenGL33;
        if (!supported) return false;
        try {
            int tex = atlas.getGlTextureId();
            if (tex != samplerFor) make(tex);
            GL33.glBindSampler(0, sampler);
            bound = true;
            return true;
        } catch (Throwable t) {
            supported = false;
            LOG.warn("sampler objects do not work here", t);
            return false;
        }
    }

    /** Instead of restoreLastBlurMipmap(). False = begin() was not used, do it the normal way. */
    public static boolean end() {
        if (!bound) return false;
        GL33.glBindSampler(0, 0);
        bound = false;
        return true;
    }

    /** The block texture was made again (resource pack, mipmap / anisotropic setting): copy its settings again. */
    public static void reload() { samplerFor = -1; }

    /** End of every frame: never leave the sampler bound, whatever happened while an item was drawn. */
    public static void frame() { end(); }

    /** Same settings as the block texture, but the plain filter items use. Only once per texture, it waits for the driver. */
    private static void make(int tex) {
        int unit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        if (unit != OpenGlHelper.defaultTexUnit) throw new IllegalStateException("active texture unit " + unit);
        if (sampler == 0) sampler = GL33.glGenSamplers();
        GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        for (int p : new int[]{GL11.GL_TEXTURE_WRAP_S, GL11.GL_TEXTURE_WRAP_T})
            GL33.glSamplerParameteri(sampler, p, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, p));
        GL33.glSamplerParameterf(sampler, GL14.GL_TEXTURE_LOD_BIAS, GL11.glGetTexParameterf(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_LOD_BIAS));
        if (GLContext.getCapabilities().GL_EXT_texture_filter_anisotropic) {
            int aniso = EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT;
            GL33.glSamplerParameterf(sampler, aniso, GL11.glGetTexParameterf(GL11.GL_TEXTURE_2D, aniso));
        }
        samplerFor = tex;
    }
}
