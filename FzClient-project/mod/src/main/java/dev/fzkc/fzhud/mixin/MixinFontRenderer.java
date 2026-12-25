package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.FontCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optimization "文字の描画を使い回す" (see FontCache). The game draws a text in renderStringAtPos, letter by letter
 * from the pen position; here that drawing is recorded once (with the pen at 0,0) and replayed moved to where the
 * pen is. The game's own memory of the colour and the bound texture is put right after each replay, because a
 * display list changes them behind its back.
 * <p>
 * Name Hider (see NameHider): a text with your name in it is drawn, and measured, with the other name.
 * <p>
 * And a bug of the game: nothing was seen after a full-width bracket (see fzhud$rightHalf).
 */
@Mixin(FontRenderer.class)
public abstract class MixinFontRenderer implements dev.fzkc.fzhud.util.FontPages.Source {
    @Shadow protected float posX;
    @Shadow protected float posY;
    @Shadow private float red;
    @Shadow private float blue;
    @Shadow private float green;
    @Shadow private float alpha;
    @Shadow private boolean unicodeFlag;
    @Shadow private int textColor;
    @Shadow private boolean randomStyle;
    @Shadow private boolean boldStyle;
    @Shadow private boolean italicStyle;
    @Shadow private boolean underlineStyle;
    @Shadow private boolean strikethroughStyle;
    @Shadow protected byte[] glyphWidth;

    @Shadow private void renderStringAtPos(String text, boolean shadow) {}
    @Shadow private ResourceLocation getUnicodePageLocation(int page) { return null; }
    @Shadow(remap = false) protected abstract void bindTexture(ResourceLocation location);

    @Unique private final FontCache fzhud$cache = new FontCache();
    /** Texts in the world while a shader pack is on (see fzhud$cachedShader). */
    @Unique private final FontCache fzhud$world = new FontCache();
    /** The text whose letter pictures are being looked at, or recorded. */
    @Unique private FontCache.Entry fzhud$watched;
    @Unique private boolean fzhud$recording;
    @Unique private boolean fzhud$inside;
    @Unique private boolean fzhud$renamed;
    /** Not a colour: shows whether the text that is being recorded sets one. */
    @Unique private static final int FZHUD$NONE = Integer.MIN_VALUE;
    /** Parts of fzhud$styles(): random letters; lines through or under the text. */
    @Unique private static final int FZHUD$RANDOM = 1, FZHUD$LINES = 2 | 4;

    /**
     * The styles that are on. The game switches them off once before it draws a text's shadow, not again before the text
     * itself: what "a \u00a7lb" leaves on makes its "a" bold too. The same text without a shadow looks different then.
     */
    @Unique
    private int fzhud$styles() {
        return (randomStyle ? 1 : 0) | (strikethroughStyle ? 2 : 0) | (underlineStyle ? 4 : 0) | (boldStyle ? 8 : 0) | (italicStyle ? 16 : 0);
    }

    @Unique
    private void fzhud$setStyles(int s) {
        randomStyle = (s & 1) != 0;
        strikethroughStyle = (s & 2) != 0;
        underlineStyle = (s & 4) != 0;
        boldStyle = (s & 8) != 0;
        italicStyle = (s & 16) != 0;
    }

    @Inject(require = 0, method = "renderStringAtPos", at = @At("HEAD"), cancellable = true)
    private void fzhud$cached(String text, boolean shadow, CallbackInfo ci) {
        if (fzhud$inside || text == null || text.isEmpty()) return;
        if (!fzhud$renamed) {
            String shown = dev.fzkc.fzhud.feature.NameHider.apply(text);
            if (shown != text) {
                // Name Hider: draw the text with the other name instead (what is kept below is that text then)
                fzhud$renamed = true;
                try {
                    renderStringAtPos(shown, shadow);
                } finally {
                    fzhud$renamed = false;
                }
                ci.cancel();
                return;
            }
        }
        if (!FontCache.on()) return;
        if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) return;   // the loading screen draws on its own thread
        if (FontCache.glowing()) return;
        int style = fzhud$styles();
        if ((style & FZHUD$RANDOM) != 0) return;
        if (FontCache.shadersWorld()) {   // OptiFine shaders
            if (fzhud$cachedShader(text, shadow, style)) ci.cancel();
            return;
        }
        FontCache c = fzhud$cache;
        FontCache.Entry e = c.find(text, shadow, unicodeFlag, style, red, green, blue, alpha);
        float x = posX, y = posY;
        if (e != null && e.list != 0) {
            GL11.glPushMatrix();
            GL11.glTranslatef(x, y, 0f);
            GL11.glCallList(e.list);
            GL11.glPopMatrix();
            posX = x + e.width;
            if (e.coloured) textColor = e.color;
            fzhud$setStyles(e.after);
            GlStateManager.resetColor();
            if (e.tex >= 0) GlStateManager.bindTexture(e.tex);
            ci.cancel();
            return;
        }
        if (e == null) {
            // first time: drawn the normal way (that also loads the letter pictures it needs)
            if (text.indexOf("\u00a7k") < 0 && text.indexOf("\u00a7K") < 0) c.note(text, shadow, unicodeFlag, style, red, green, blue, alpha);
            return;
        }
        // second time: record it. Not while someone else is recording a list of their own.
        if (GL11.glGetInteger(GL11.GL_LIST_INDEX) != 0) return;
        int list = GL11.glGenLists(1);
        if (list == 0) return;
        int before = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GlStateManager.bindTexture(0);   // so the font's own bind is part of the recording
        GL11.glPushMatrix();
        GL11.glTranslatef(x, y, 0f);
        posX = 0f;
        posY = 0f;
        int color = textColor;
        textColor = FZHUD$NONE;
        GL11.glNewList(list, GL11.GL_COMPILE_AND_EXECUTE);
        fzhud$inside = true;
        try {
            renderStringAtPos(text, shadow);
        } finally {
            fzhud$inside = false;
            GL11.glEndList();
            GL11.glPopMatrix();
        }
        fzhud$keepColor(e, color);
        float w = posX;
        posX = x + w;
        posY = y;
        int after = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        if (after == 0) {
            GlStateManager.bindTexture(before);
            e.tex = -1;
        } else {
            e.tex = after;
        }
        GlStateManager.resetColor();
        e.width = w;
        e.list = list;
        ci.cancel();
    }

    /** After a recording: the colour the text leaves behind, or the one from before when it has no colour code; and the styles. */
    @Unique
    private void fzhud$keepColor(FontCache.Entry e, int before) {
        e.coloured = textColor != FZHUD$NONE;
        if (e.coloured) e.color = textColor;
        else textColor = before;
        e.after = fzhud$styles();
    }

    /**
     * A text in the world with a shader pack. Binding a texture there also binds its normal and specular pictures and
     * sets shader values, for every letter. So the bind stays outside of the recording: only texts whose letters are
     * all in one picture are kept (not unicode ones that use several, nor lines through or under the text, which
     * change the shader program), the picture is bound once the normal way, and the list holds the letters alone.
     * True = drawn.
     */
    @Unique
    private boolean fzhud$cachedShader(String text, boolean shadow, int style) {
        if ((style & FZHUD$LINES) != 0) return false;
        FontCache c = fzhud$world;
        FontCache.Entry e = c.find(text, shadow, unicodeFlag, style, red, green, blue, alpha);
        if (e != null && e.refused) return false;
        float x = posX, y = posY;
        if (e != null && e.list != 0) {
            bindTexture(e.picture);
            GL11.glPushMatrix();
            GL11.glTranslatef(x, y, 0f);
            GL11.glCallList(e.list);
            GL11.glPopMatrix();
            posX = x + e.width;
            if (e.coloured) textColor = e.color;
            fzhud$setStyles(e.after);
            GlStateManager.resetColor();
            return true;
        }
        if (e == null) {
            if (!FontCache.plainStyle(text)) return false;
            e = c.note(text, shadow, unicodeFlag, style, red, green, blue, alpha);
            if (e == null) return false;
            // first time: drawn the normal way while the pictures it uses are noted
            fzhud$watched = e;
            fzhud$inside = true;
            try {
                renderStringAtPos(text, shadow);
            } finally {
                fzhud$inside = false;
                fzhud$watched = null;
            }
            if (e.picture == null) e.refused = true;   // only spaces
            return true;
        }
        if (GL11.glGetInteger(GL11.GL_LIST_INDEX) != 0) return false;
        int list = GL11.glGenLists(1);
        if (list == 0) return false;
        bindTexture(e.picture);
        GL11.glPushMatrix();
        GL11.glTranslatef(x, y, 0f);
        posX = 0f;
        posY = 0f;
        int color = textColor;
        textColor = FZHUD$NONE;
        GL11.glNewList(list, GL11.GL_COMPILE_AND_EXECUTE);
        fzhud$watched = e;
        fzhud$inside = fzhud$recording = true;
        try {
            renderStringAtPos(text, shadow);
        } finally {
            fzhud$inside = fzhud$recording = false;
            fzhud$watched = null;
            GL11.glEndList();
            GL11.glPopMatrix();
        }
        fzhud$keepColor(e, color);
        e.width = posX;
        posX = x + e.width;
        posY = y;
        GlStateManager.resetColor();
        if (e.refused) GL11.glDeleteLists(list, 1);
        else e.list = list;
        return true;
    }

    /**
     * The size of a unicode letter is one byte: the first column of its picture * 16 + the last one (0 to 15). The game
     * gets the first one with ">>> 4", and the byte has a sign: for the 50 letters that begin in the right half of their
     * picture, "（", "［", "｛" and "｜" among them, that is a number of 268 million. The pen went half as far to the left, so
     * nothing after such a letter was seen, and without OptiFine the text also measured wrong. (Later versions of the
     * game read the byte without its sign.) Column 7 is the last one that comes out right, and the columns between it and
     * the real first one are empty: so these letters begin there. That puts half a pixel to 3.5 pixels in front of them (1
     * for "（"), and it is right for all code that uses the sizes, also OptiFine's and that of other mods.
     */
    @Inject(require = 0, method = "readGlyphSizes", at = @At("RETURN"))
    private void fzhud$rightHalf(CallbackInfo ci) {
        byte[] sizes = glyphWidth;
        for (int i = 0; i < sizes.length; i++) if (sizes[i] < 0) sizes[i] = (byte) (0x70 | sizes[i] & 15);
    }

    @Override
    public ResourceLocation fzhud$page(int page) { return getUnicodePageLocation(page); }

    /** Performance "日本語などの文字の画像を先に用意する" (see FontPages). */
    @Inject(require = 0, method = "loadGlyphTexture", at = @At("HEAD"))
    private void fzhud$readAhead(int page, CallbackInfo ci) {
        if (Minecraft.getMinecraft().isCallingFromMinecraftThread()) dev.fzkc.fzhud.util.FontPages.use(page, this);
    }

    /** (Forge's method) Which letter pictures a text uses; while recording, the one bound already is not bound again. */
    @Inject(require = 0, method = "bindTexture", at = @At("HEAD"), cancellable = true, remap = false)
    private void fzhud$letterPicture(ResourceLocation picture, CallbackInfo ci) {
        FontCache.Entry e = fzhud$watched;
        if (e == null) return;
        if (e.picture == null) e.picture = picture;
        else if (!e.picture.equals(picture)) e.refused = true;
        else if (fzhud$recording) ci.cancel();
    }

    /** Name Hider: the width is that of the text as it is drawn. */
    @ModifyVariable(require = 0, method = "getStringWidth", at = @At("HEAD"), argsOnly = true)
    private String fzhud$hiddenNameWidth(String text) {
        return dev.fzkc.fzhud.feature.NameHider.apply(text);
    }

    @Inject(require = 0, method = "onResourceManagerReload", at = @At("HEAD"))
    private void fzhud$reload(IResourceManager manager, CallbackInfo ci) {
        if (Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            fzhud$cache.clear();
            fzhud$world.clear();
            dev.fzkc.fzhud.util.FontPages.reload();
        }
    }
}
