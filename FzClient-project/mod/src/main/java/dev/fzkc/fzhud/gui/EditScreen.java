package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.Config;
import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.hud.HudElement;
import dev.fzkc.fzhud.render.Anim;
import dev.fzkc.fzhud.render.R;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.IOException;
import java.util.List;

/**
 * HUD layout editor, also what Right Shift opens (like Lunar / Feather): the HUD to arrange, and a MODS button in
 * the middle that opens the settings.
 * Left-drag: move   Right-click: on/off   Wheel: resize   Middle-click: open its settings
 * R: reset positions   Esc: back (closes when opened with Right Shift)
 * Switched off elements are not drawn (only their frame, so they can be found and switched on again).
 */
public class EditScreen extends GuiScreen {
    private static final float SNAP = 4f;

    private final GuiScreen parent;
    private final Anim open = new Anim(0f, 12f);
    private final Anim hMods = new Anim(0f, 14f);
    /** MODS sits at the left end of the help bar at the bottom. */
    private static final float MODS_W = 52, MODS_H = 20, BAR_H = 26;
    private static final String HELP = "ドラッグ: 移動  右クリック: ON/OFF  ホイール: 大きさ  ホイールクリック: 設定";
    private static final String HELP2 = "R: 位置をリセット   Esc: 戻る";
    /** A left press on MODS: opens it on release, unless the mouse moves first (then the element under it is dragged). */
    private boolean modsPress;
    private HudElement underMods;
    private int pressX, pressY;
    private HudElement dragging;
    private float offX, offY;
    private boolean snapX, snapY;

    public EditScreen(GuiScreen parent) {
        this.parent = parent;
    }

    private float helpRaw() { return Math.max(R.width(HELP), R.width(HELP2)); }
    /** The help text shrinks on narrow screens so the whole bar (and MODS) stays on screen. */
    private float helpScale() { return Math.max(0.5f, Math.min(1f, (width - 8 - (3 + MODS_W + 9 + 8)) / helpRaw())); }
    private float helpW() { return helpRaw() * helpScale(); }
    private float barW() { return 3 + MODS_W + 9 + helpW() + 8; }
    private float barX() { return width / 2f - barW() / 2f; }
    private float barY() { return height - BAR_H - 5; }
    private float modsX() { return barX() + 3; }
    private float modsY() { return barY() + (BAR_H - MODS_H) / 2f; }
    private boolean onMods(int mx, int my) { return Ui.inside(mx, my, modsX(), modsY(), MODS_W, MODS_H); }

    private List<HudElement> elements() {
        return FzHud.elements;
    }

    @Override
    public void initGui() {
        Glass.leave();   // the HUD behind the editor stays sharp
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        Ui.refresh();
        float o = open.update(1f);
        R.rect(0, 0, width, height, R.alpha(0x88000000, o));

        if (dragging != null) {
            if (snapX) R.rect(width / 2f - 0.5f, 0, 1, height, R.alpha(Ui.accent, o * 0.7f));
            if (snapY) R.rect(0, height / 2f - 0.5f, width, 1, R.alpha(Ui.accent, o * 0.7f));
        }

        boolean overMods = dragging == null && onMods(mouseX, mouseY);
        HudElement hovered = overMods ? null : topAt(mouseX, mouseY);
        for (HudElement e : elements()) {
            float x = e.screenX(width), y = e.screenY(height);
            float h = e.hover.update(e == hovered || e == dragging ? 1f : 0f);

            // switched off: nothing at all; only under the mouse a frame shows, so it can be switched on again
            float frame = e.enabled ? 1f : h;
            if (e.enabled) R.rounded(x - 2, y - 2, e.scaledW() + 4, e.scaledH() + 4, 4f, R.alpha(Ui.accentA(0x33), o * (0.4f + 0.6f * h)));
            R.roundedOutline(x - 2, y - 2, e.scaledW() + 4, e.scaledH() + 4, 4f, 1f,
                    R.alpha(R.lerpColor(0x667FD8DC, 0xFFFFFFFF, h), o * frame));

            if (e.enabled) {
                GlStateManager.pushMatrix();
                GlStateManager.translate(x, y, 0f);
                GlStateManager.scale(e.scale(), e.scale(), 1f);
                e.draw(o, true);
                GlStateManager.popMatrix();
            }

            if (h > 0.05f) {
                String label = e.name + (e.enabled ? "" : " (OFF)") + String.format("  x%.2f", e.scale());
                float ly = y - 12 < 0 ? y + e.scaledH() + 4 : y - 12;
                R.text(label, x, ly, R.alpha(R.TEXT, o * h));
            }
        }

        // the help bar at the bottom, MODS at its left end (hidden while dragging, so nothing is in the way)
        if (dragging == null) {
            float bx = barX(), by = barY(), bw = barW();
            boolean glass = Glass.on();
            if (glass) Glass.surface(bx, by, bw, BAR_H, 10f, o, 0f, 0f, 0.8f);
            else R.rounded(bx, by, bw, BAR_H, 5f, R.alpha(0xCC0B1214, o));
            float hm = hMods.update(overMods ? 1f : 0f);
            float mx = modsX(), my = modsY();
            R.rounded(mx, my, MODS_W, MODS_H, glass ? 7f : 3f, R.alpha(R.lerpColor(Ui.accentA(0x2A), Ui.accentA(0x66), hm), o));
            R.roundedOutline(mx, my, MODS_W, MODS_H, glass ? 7f : 3f, 1f, R.alpha(R.lerpColor(Ui.accentA(0x80), Ui.accent, hm), o));
            R.textScaledCentered("MODS", mx + MODS_W / 2f, my + 5f, 1.25f, R.alpha(R.lerpColor(Ui.accent, 0xFFFFFFFF, hm), o));
            float sep = mx + MODS_W + 4.5f;
            R.rect(sep, by + 5, 1, BAR_H - 10, R.alpha(0x30FFFFFF, o));
            float tc = mx + MODS_W + 9 + helpW() / 2f;
            float k = helpScale();
            if (k >= 1f) {
                R.textCentered(HELP, tc, by + 4, R.alpha(R.TEXT, o));
                R.textCentered(HELP2, tc, by + 14, R.alpha(R.MUTED, o));
            } else {
                R.textScaledCentered(HELP, tc, by + 13 - 9 * k, k, R.alpha(R.TEXT, o));
                R.textScaledCentered(HELP2, tc, by + 14, k, R.alpha(R.MUTED, o));
            }
        }
        super.drawScreen(mouseX, mouseY, partialTicks);

        Decoration.over(this, o);
    }

    private HudElement topAt(int mx, int my) {
        List<HudElement> list = elements();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).contains(mx, my, width, height)) return list.get(i);
        }
        return null;
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int button) throws IOException {
        if (onMods(mouseX, mouseY)) {
            // left: MODS (on release); right / middle on the button do nothing to what may lie under it
            if (button == 0) {
                modsPress = true;
                HudElement under = topAt(mouseX, mouseY);
                underMods = under != null && under.movable() ? under : null;
                pressX = mouseX;
                pressY = mouseY;
            }
            return;
        }
        HudElement e = topAt(mouseX, mouseY);
        if (e != null) {
            if (button == 0 && e.movable()) {
                dragging = e;
                offX = mouseX - e.screenX(width);
                offY = mouseY - e.screenY(height);
            } else if (button == 1) {
                e.enabled = !e.enabled;
            } else if (button == 2) {
                mc.displayGuiScreen(new SettingsScreen(e, this));
            }
        }
        super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int button, long time) {
        if (modsPress) {
            // pressed on MODS and moved: drag the element under the button instead (so nothing is stuck there)
            if (underMods == null || Math.abs(mouseX - pressX) + Math.abs(mouseY - pressY) < 4) return;
            modsPress = false;
            dragging = underMods;
            offX = pressX - dragging.screenX(width);
            offY = pressY - dragging.screenY(height);
        }
        if (dragging == null) return;
        float w = dragging.scaledW(), h = dragging.scaledH();
        float x = mouseX - offX, y = mouseY - offY;
        if (Math.abs(x) < SNAP) x = 0;
        if (Math.abs(x + w - width) < SNAP) x = width - w;
        if (Math.abs(y) < SNAP) y = 0;
        if (Math.abs(y + h - height) < SNAP) y = height - h;
        snapX = Math.abs(x + w / 2f - width / 2f) < SNAP;
        if (snapX) x = width / 2f - w / 2f;
        snapY = Math.abs(y + h / 2f - height / 2f) < SNAP;
        if (snapY) y = height / 2f - h / 2f;
        dragging.setScreenPos(x, y, width, height);
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        if (modsPress) {
            modsPress = false;
            if (onMods(mouseX, mouseY)) {
                mc.displayGuiScreen(new ModsScreen(this));
                return;
            }
        }
        dragging = null;
        snapX = snapY = false;
        super.mouseReleased(mouseX, mouseY, state);
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel == 0) return;
        int mx = Mouse.getEventX() * width / mc.displayWidth;
        int my = height - Mouse.getEventY() * height / mc.displayHeight - 1;
        HudElement e = dragging == null && onMods(mx, my) ? null : topAt(mx, my);   // the wheel on MODS sizes nothing under it
        if (e != null) {
            float cxBefore = e.screenX(width) + e.scaledW() / 2f;
            float y = e.screenY(height);
            e.scaleSetting.set(e.scale() + (wheel > 0 ? 0.05 : -0.05));
            if (e.movable()) e.setScreenPos(cxBefore - e.scaledW() / 2f, y, width, height);
        }
    }

    @Override
    protected void keyTyped(char c, int key) throws IOException {
        if (key == Keyboard.KEY_R) {
            for (HudElement e : elements()) {
                e.resetPosition();
                e.scaleSetting.reset();
            }
            return;
        }
        if (key == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(parent);
            return;
        }
        super.keyTyped(c, key);
    }

    /** The HUD editor for a screen that wants one: the editor it was opened from (Right Shift), else a new one. */
    public static void openFrom(net.minecraft.client.Minecraft mc, GuiScreen from, GuiScreen parentOfFrom) {
        if (parentOfFrom instanceof EditScreen) mc.displayGuiScreen(parentOfFrom);
        else if (parentOfFrom instanceof ModsScreen && ((ModsScreen) parentOfFrom).editor() != null) mc.displayGuiScreen(((ModsScreen) parentOfFrom).editor());
        else if (mc.theWorld != null) mc.displayGuiScreen(new EditScreen(from));
    }

    @Override
    public void onGuiClosed() {
        Config.save();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
