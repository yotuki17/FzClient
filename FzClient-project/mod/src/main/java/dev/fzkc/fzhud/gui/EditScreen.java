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
 * Left-drag: move (snaps to the screen's edges and centre, and to other elements' edges and centres, with guide
 * lines)   Right-click: on/off   Wheel: resize   Middle-click: open its settings
 * Arrow keys: move the selected element 1 px (Shift: 10 px)   R twice: reset positions and sizes   Esc: back
 * Switched off elements are not drawn (only their frame, so they can be found and switched on again).
 */
public class EditScreen extends GuiScreen {
    private static final float SNAP = 4f;
    /** How long the first R press waits for the second one. */
    private static final long RESET_CONFIRM_MS = 2000;

    private final GuiScreen parent;
    private final Anim open = new Anim(0f, 12f);
    private final Anim hMods = new Anim(0f, 14f);
    private final Anim resetHint = new Anim(0f, 12f);
    /** MODS sits at the left end of the help bar at the bottom. */
    private static final float MODS_W = 52, MODS_H = 20, BAR_H = 26;
    private static final String HELP = "ドラッグ: 移動  右クリック: ON/OFF  ホイール: 大きさ  ホイールクリック: 設定";
    private static final String HELP2 = "R を2回: 位置と大きさをリセット   矢印キー: 1px 動かす・Shift で 10px   Esc: 戻る";
    /** A left press on MODS: opens it on release, unless the mouse moves first (then the element under it is dragged). */
    private boolean modsPress;
    private HudElement underMods;
    private int pressX, pressY;
    private HudElement dragging;
    /** The element the arrow keys move: the last one clicked. */
    private HudElement selected;
    private float offX, offY;
    /** Guide lines while dragging (NaN = none): where the line is and how far it reaches. */
    private float guideX = Float.NaN, guideX0, guideX1, guideY = Float.NaN, guideY0, guideY1;
    /** When R was pressed once (a second press within RESET_CONFIRM_MS resets), and when the reset happened. */
    private long resetArmedAt, resetDoneAt;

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
        List<HudElement> out = new java.util.ArrayList<HudElement>(FzHud.elements.size());
        for (HudElement e : FzHud.elements) if (!dev.fzkc.fzhud.Modules.hiddenInMenu(e)) out.add(e);   // tester-only HUD
        return out;
    }

    @Override
    public void initGui() {
        Glass.leave();   // the HUD behind the editor stays sharp
        Keyboard.enableRepeatEvents(true);   // holding an arrow key keeps moving
    }

    private boolean resetArmed() {
        return resetArmedAt != 0 && System.currentTimeMillis() - resetArmedAt < RESET_CONFIRM_MS;
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        Ui.refresh();
        float o = open.update(1f);
        R.rect(0, 0, width, height, R.alpha(0x88000000, o));

        if (dragging != null) {
            int line = R.alpha(Ui.accent, o * 0.7f);
            if (!Float.isNaN(guideX)) R.rect(guideX - 0.5f, guideX0, 1, guideX1 - guideX0, line);
            if (!Float.isNaN(guideY)) R.rect(guideY0, guideY - 0.5f, guideY1 - guideY0, 1, line);
        }

        boolean overMods = dragging == null && onMods(mouseX, mouseY);
        HudElement hovered = overMods ? null : topAt(mouseX, mouseY);
        for (HudElement e : elements()) {
            float x = e.screenX(width), y = e.screenY(height);
            float h = e.hover.update(e == hovered || e == dragging || e == selected ? 1f : 0f);

            // switched off: nothing at all; only under the mouse a frame shows, so it can be switched on again
            float frame = e.enabled ? 1f : h;
            if (e.enabled) R.rounded(x - 2, y - 2, e.scaledW() + 4, e.scaledH() + 4, 4f, R.alpha(Ui.accentA(0x33), o * (0.4f + 0.6f * h)));
            R.roundedOutline(x - 2, y - 2, e.scaledW() + 4, e.scaledH() + 4, 4f, e == selected ? 1.5f : 1f,
                    R.alpha(e == selected ? Ui.accent : R.lerpColor(0x667FD8DC, 0xFFFFFFFF, h), o * frame));

            // drawn by the launcher's overlay (Discord VC, FzClient VC): dimmed here, with a note where it is moved
            String note = e.launcherNote();
            if (e.enabled) {
                GlStateManager.pushMatrix();
                GlStateManager.translate(x, y, 0f);
                GlStateManager.scale(e.scale(), e.scale(), 1f);
                e.draw(note != null ? o * 0.45f : o, true);
                GlStateManager.popMatrix();
            }
            if (note != null && (e.enabled || h > 0.05f)) {
                float nw = R.width(note) * 0.75f + 8f, ny = y + e.scaledH() + 4;
                if (ny + 10 > height) ny = y - 24;
                R.rounded(x, ny, nw, 10f, 3f, R.alpha(0xD00B1214, o));
                R.textScaled(note, x + 4f, ny + 2f, 0.75f, R.alpha(0xFFFFAA55, o));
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

        // "press R again" after the first R, "reset" for a moment after the second
        boolean armed = resetArmed();
        boolean done = resetDoneAt != 0 && System.currentTimeMillis() - resetDoneAt < 1500;
        float rh = resetHint.update(armed || done ? 1f : 0f);
        if (rh > 0.01f) {
            String msg = done ? "位置と大きさをリセットしました"
                    : "もう一度 R を押すと、すべての位置と大きさをリセットします・ほかのキーでやめる";
            float tw = R.width(msg) + 20, th = 18, tx = width / 2f - tw / 2f, ty = 8;
            R.rounded(tx, ty, tw, th, 5f, R.alpha(0xE00B1214, o * rh));
            R.roundedOutline(tx, ty, tw, th, 5f, 1f, R.alpha(done ? Ui.accent : 0xFFFFAA55, o * rh));
            if (armed) {
                // how much of the 2 seconds is left
                float left = 1f - (System.currentTimeMillis() - resetArmedAt) / (float) RESET_CONFIRM_MS;
                R.rect(tx + 4, ty + th - 2.5f, (tw - 8) * Math.max(0f, left), 1, R.alpha(0xFFFFAA55, o * rh));
            }
            R.textCentered(msg, width / 2f, ty + 5, R.alpha(R.TEXT, o * rh));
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
        if (button == 0) selected = e != null && e.movable() ? e : null;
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

    // ---------------------------------------------------------------- snapping while dragging

    /** The best snap found so far on one axis: the new position, the guide line (NaN = none) and its reach. */
    private float snapPos, snapLine, snapLine0, snapLine1, snapDist;

    /**
     * Tries one snap: the dragged element's point at {@code off} (0 = left / top edge, size / 2 = centre, size =
     * right / bottom edge) onto {@code line}. The guide line reaches from {@code from} to {@code to}.
     */
    private void trySnap(float pos, float off, float line, boolean guide, float from, float to) {
        float d = Math.abs(pos + off - line);
        if (d >= snapDist) return;
        snapDist = d;
        snapPos = line - off;
        snapLine = guide ? line : Float.NaN;
        snapLine0 = from;
        snapLine1 = to;
    }

    /** Snaps one axis: the screen's edges (no line) and centre, then every other element's edges and centre. */
    private float snapAxis(float pos, float size, boolean horizontal) {
        float screen = horizontal ? width : height;
        snapDist = SNAP;
        snapPos = pos;
        snapLine = Float.NaN;
        trySnap(pos, 0, 0, false, 0, 0);
        trySnap(pos, size, screen, false, 0, 0);
        trySnap(pos, size / 2f, screen / 2f, true, 0, horizontal ? height : width);
        // the dragged element across the other axis, for the reach of the guide lines
        float myA = horizontal ? dragging.screenY(height) : dragging.screenX(width);
        float myB = myA + (horizontal ? dragging.scaledH() : dragging.scaledW());
        for (HudElement e : elements()) {
            if (e == dragging || !e.enabled) continue;
            float s = horizontal ? e.screenX(width) : e.screenY(height);
            float l = horizontal ? e.scaledW() : e.scaledH();
            float a = horizontal ? e.screenY(height) : e.screenX(width);
            float b = a + (horizontal ? e.scaledH() : e.scaledW());
            float from = Math.min(a, myA) - 4, to = Math.max(b, myB) + 4;
            // edges onto edges (side by side or lined up), centre onto centre
            trySnap(pos, 0, s, true, from, to);
            trySnap(pos, 0, s + l, true, from, to);
            trySnap(pos, size, s, true, from, to);
            trySnap(pos, size, s + l, true, from, to);
            trySnap(pos, size / 2f, s + l / 2f, true, from, to);
        }
        return snapPos;
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int button, long time) {
        if (modsPress) {
            // pressed on MODS and moved: drag the element under the button instead (so nothing is stuck there)
            if (underMods == null || Math.abs(mouseX - pressX) + Math.abs(mouseY - pressY) < 4) return;
            modsPress = false;
            dragging = underMods;
            selected = underMods;
            offX = pressX - dragging.screenX(width);
            offY = pressY - dragging.screenY(height);
        }
        if (dragging == null) return;
        float w = dragging.scaledW(), h = dragging.scaledH();
        float x = snapAxis(mouseX - offX, w, true);
        guideX = snapLine;
        guideX0 = snapLine0;
        guideX1 = snapLine1;
        float y = snapAxis(mouseY - offY, h, false);
        guideY = snapLine;
        guideY0 = snapLine0;
        guideY1 = snapLine1;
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
        guideX = guideY = Float.NaN;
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

    /** Dev check: act as if Shift were held. */
    public static boolean testShift;

    @Override
    protected void keyTyped(char c, int key) throws IOException {
        if (key == Keyboard.KEY_R) {
            if (Keyboard.isRepeatEvent()) return;   // holding R is not pressing it twice
            if (resetArmed()) {
                for (HudElement e : elements()) {
                    e.resetPosition();
                    e.scaleSetting.reset();
                }
                resetArmedAt = 0;
                resetDoneAt = System.currentTimeMillis();
            } else {
                resetArmedAt = System.currentTimeMillis();
                resetDoneAt = 0;
            }
            return;
        }
        resetArmedAt = 0;   // any other key: no reset
        if (key == Keyboard.KEY_LEFT || key == Keyboard.KEY_RIGHT || key == Keyboard.KEY_UP || key == Keyboard.KEY_DOWN) {
            nudge(key);
            return;
        }
        if (key == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(parent);
            return;
        }
        super.keyTyped(c, key);
    }

    /** Arrow keys: the selected element (else the one under the mouse) 1 px, with Shift 10 px. */
    private void nudge(int key) {
        HudElement e = selected;
        if (e == null && mc != null) {
            int mx = Mouse.getX() * width / mc.displayWidth;
            int my = height - Mouse.getY() * height / mc.displayHeight - 1;
            e = topAt(mx, my);
        }
        if (e == null || !e.movable()) return;
        selected = e;
        float step = isShiftKeyDown() || testShift ? 10f : 1f;
        float dx = key == Keyboard.KEY_LEFT ? -step : key == Keyboard.KEY_RIGHT ? step : 0;
        float dy = key == Keyboard.KEY_UP ? -step : key == Keyboard.KEY_DOWN ? step : 0;
        e.setScreenPos(e.screenX(width) + dx, e.screenY(height) + dy, width, height);
    }

    // ---- dev check (DevTest "hudedit2"): the same input as the mouse and keys give
    public void testPress(int x, int y) throws IOException { mouseClicked(x, y, 0); }
    public void testMove(int x, int y) { mouseClickMove(x, y, 0, 0L); }
    public void testRelease(int x, int y) { mouseReleased(x, y, 0); }
    public void testKey(int key) throws IOException { keyTyped((char) 0, key); }
    public HudElement testSelected() { return selected; }

    /** The HUD editor for a screen that wants one: the editor it was opened from (Right Shift), else a new one. */
    public static void openFrom(net.minecraft.client.Minecraft mc, GuiScreen from, GuiScreen parentOfFrom) {
        if (parentOfFrom instanceof EditScreen) mc.displayGuiScreen(parentOfFrom);
        else if (parentOfFrom instanceof ModsScreen && ((ModsScreen) parentOfFrom).editor() != null) mc.displayGuiScreen(((ModsScreen) parentOfFrom).editor());
        else if (mc.theWorld != null) mc.displayGuiScreen(new EditScreen(from));
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
        Config.save();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
