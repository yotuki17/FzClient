package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.render.R;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainerCreative;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

/**
 * The FzClient badge and logo text in the corner of the menus. Every screen draws it through here, so the UI page
 * ("ロゴ" section) controls all of them at once: where it shows, the colour (badge and text) and the size.
 * <ul>
 *   <li>{@link #corner}: FzClient's own menus (already drawing in virtual pixels).</li>
 *   <li>{@link #draw}: Minecraft's own screens (pause menu, inventory, creative), from FzHud's DrawScreenEvent.Post.
 *       Add a screen class to applies() to show it on more of them.</li>
 *   <li>{@link #over}: any other GuiScreen in normal GUI coordinates (e.g. the HUD editor).</li>
 * </ul>
 */
public final class Decoration {
    private Decoration() {}

    private static final ResourceLocation SPLASH = new ResourceLocation("fzclient", "textures/splash_text.png");   // 288x94

    /** How far the light style's plate reaches above the logo. */
    private static final float PLATE = 3;

    private static GuiScreen last;
    private static long openedAt;

    /** Minecraft's own screens that get the logo (only when "すべての画面" is chosen). */
    public static boolean applies(GuiScreen gui) {
        return gui instanceof GuiIngameMenu || gui instanceof GuiInventory || gui instanceof GuiContainerCreative;
    }

    private static boolean inFzMenus() { return Modules.uiLogoPlace.get() <= 1; }

    private static boolean everywhere() { return Modules.uiLogoPlace.get() == 0; }

    /**
     * FzClient menu: draws in the current (virtual) coordinates of a screen vw x vh. In the light style the logo lies
     * half on the cream panel, half on the game: there it gets a plate of its own.
     */
    public static void corner(float vw, float vh, float alpha) {
        if (!inFzMenus()) return;
        int c = R.solid(Modules.uiLogoColor.get());
        if (Ui.light()) {
            float[] l = cornerRect(vw, vh);
            Ui.plate(l[0] - 5, l[1] - PLATE, l[2] + 8, l[3] + PLATE + 2, alpha);
            if (Ui.luma(c) > 0.55f) c = Ui.INK;
        }
        paint(vw, vh, c, alpha);
    }

    /** Where {@link #corner} draws (x, y, w, h), so a screen can keep clear of it; null when it does not. */
    static float[] cornerRect(float vw, float vh) {
        if (!inFzMenus()) return null;
        float s = Modules.uiLogoSize.get() / 100f;
        return new float[]{Ui.menuOnRight() ? 10 : vw - 124 * s, vh - 35 * s, 118 * s, 30 * s};
    }

    /** Where a part of a menu (x, w wide) that would reach down to {@code bottom} has to end so the logo does not lie on it. */
    static float clear(float x, float w, float bottom, float vw, float vh) {
        float[] l = cornerRect(vw, vh);
        if (l == null || l[0] >= x + w || l[0] + l[2] <= x) return bottom;
        return Math.min(bottom, l[1] - 2 - (Ui.light() ? PLATE + 1 : 0));
    }

    /** Minecraft's own screens. */
    public static void draw(GuiScreen gui) {
        if (gui == null || !applies(gui) || !everywhere()) return;
        if (gui != last) {   // fade in when the screen opens
            last = gui;
            openedAt = System.currentTimeMillis();
        }
        float o = Math.min(1f, (System.currentTimeMillis() - openedAt) / 250f);
        scaled(gui, o, 0f);
    }

    /**
     * Another FzClient screen that draws in normal GUI coordinates and has a bar at its bottom (barX, barW wide,
     * barTop): the logo stands on the bar when it would lie over it.
     */
    public static void over(GuiScreen gui, float barX, float barW, float barTop, float alpha) {
        if (!inFzMenus()) return;
        float k = unit();
        float[] l = cornerRect(gui.width / k, gui.height / k);
        boolean hits = l[0] * k < barX + barW && (l[0] + l[2]) * k > barX && (l[1] + l[3]) * k > barTop;
        scaled(gui, alpha, hits ? (l[1] + l[3] + 1) * k - barTop : 0f);
    }

    /** GUI pixels per "virtual pixel" of the FzClient menus. */
    private static float unit() {
        Minecraft mc = Minecraft.getMinecraft();
        int phys = Math.max(1, (int) Math.floor(Math.min(mc.displayWidth / 640f, mc.displayHeight / 360f)));
        return phys / (float) Ui.scaleFactor();
    }

    /** Draws in "virtual pixels" (same size as in the FzClient menus, whatever the GUI scale setting), {@code up} GUI pixels higher. */
    private static void scaled(GuiScreen gui, float o, float up) {
        float k = unit();

        // the inventory leaves lighting / depth on after drawing; remember the state and put it back
        boolean light = GL11.glIsEnabled(GL11.GL_LIGHTING);
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        GlStateManager.disableLighting();
        GlStateManager.disableDepth();
        GlStateManager.enableTexture2D();
        GlStateManager.pushMatrix();
        GlStateManager.translate(0f, -up, 0f);
        GlStateManager.scale(k, k, 1f);
        paint(gui.width / k, gui.height / k, R.solid(Modules.uiLogoColor.get()), o);
        GlStateManager.popMatrix();
        GlStateManager.color(1f, 1f, 1f, 1f);
        if (!blend) GlStateManager.disableBlend();
        if (depth) GlStateManager.enableDepth();
        if (light) GlStateManager.enableLighting();
    }

    /** Badge + text, bottom-right (bottom-left while the menus sit on the right). */
    private static void paint(float vw, float vh, int c, float alpha) {
        float s = Modules.uiLogoSize.get() / 100f;
        float badge = 24 * s, gap = 4 * s;
        float logoW = 90 * s, logoH = logoW * 94f / 288f;
        // badge, a small gap, then the text; together 118 px wide at 100 %
        float x = Ui.menuOnRight() ? 10 : vw - 124 * s;
        float y = vh - 35 * s;
        Minecraft mc = Minecraft.getMinecraft();
        // the badge sits on the text's line (the script letters fill about the middle of their image)
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.color(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f, alpha);
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y + (logoH - badge) / 2f, 0);
        dev.fzkc.fzhud.util.Badge.draw(badge);
        GlStateManager.popMatrix();
        GlStateManager.color(1f, 1f, 1f, 1f);
        image(mc, SPLASH, x + badge + gap, y, logoW, logoH, c, alpha);
    }

    private static void image(Minecraft mc, ResourceLocation tex, float x, float y, float w, float h, int c, float alpha) {
        mc.getTextureManager().bindTexture(tex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.color(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f, alpha);
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, 0);
        GlStateManager.scale(w / 256f, h / 256f, 1f);
        Gui.drawModalRectWithCustomSizedTexture(0, 0, 0, 0, 256, 256, 256, 256);
        GlStateManager.popMatrix();
        GlStateManager.color(1f, 1f, 1f, 1f);
    }
}
