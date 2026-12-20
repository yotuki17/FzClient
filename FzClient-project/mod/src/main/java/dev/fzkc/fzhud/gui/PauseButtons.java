package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.render.Icons;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.input.Mouse;

import java.io.File;
import java.util.List;

/**
 * The game menu (Esc) keeps the game's own buttons as they are. FzClient sits in the free space on the right:
 * a "FzClient" heading, a row each for Settings & mods, Cosmetics, Voice chat, Gallery and Switch server (an icon and a colour
 * each, a short note on the right), and the three newest screenshots under them (a click opens it in the
 * gallery). In a window too narrow for that, the five are small square icon buttons instead.
 * <p>
 * Drawn after the menu in the FzClient screens' own scale (like {@link FzScreen}), clicks taken before the game
 * sees them.
 */
public class PauseButtons {
    /** Row: icon, title, note, colour. */
    private static final String[][] ROWS = {
            {"clientsettings", "設定と MOD", "FzClient の機能"},
            {"cosmetics", "コスメ", "マントやオーラ"},
            {"fzvc", "ボイスチャット", "部屋で話す"},
            {"screenshot", "ギャラリー", "スクリーンショット"},
            {"server", "サーバーを移動", "別のサーバーへ"},
    };
    private static final int[] COLORS = {0xFF4FD1C5, 0xFFE05CC8, 0xFF4CC870, 0xFFE8C04A, 0xFF5B9BF0};
    /** Sizes in the game's menu units (a game button is 200 x 20, 24 apart), turned into FzClient units below. */
    private static final float G_ROW = 20, G_STEP = 24, G_MAX_W = 200, G_MIN_W = 130, HEAD = 14;
    private static float rowH() { return G_ROW / k; }
    private static float step() { return G_STEP / k; }
    private static float gap() { return (G_STEP - G_ROW) / k; }

    /** Hover animation per row (and the thumbnails after them). */
    private final float[] hover = new float[ROWS.length + 3];
    private long lastFrame;

    // ------------------------------------------------------------------ layout (FzClient scale)

    private static float k;
    private static int vw, vh;

    private static void scale(GuiScreen gui) {
        Minecraft mc = Minecraft.getMinecraft();
        int sf = Ui.scaleFactor();
        int phys = Math.max(1, (int) Math.floor(Math.min(mc.displayWidth / 640f, mc.displayHeight / 360f)));
        k = phys / (float) sf;
        vw = (int) (gui.width / k);
        vh = (int) (gui.height / k);
    }

    /** Left edge and top of the panel, its width (compact = icon buttons only). */
    private static float x0(GuiScreen gui) { return (gui.width / 2f + 100 + 12) / k; }
    /** Rows line up with the game's buttons (the first one at height/4 + 8). */
    private static float y0(GuiScreen gui) { return (gui.height / 4f + 8) / k - HEAD; }
    private static float width(GuiScreen gui) { return Math.min(G_MAX_W / k, vw - x0(gui) - 8 / k); }
    private static boolean compact(GuiScreen gui) { return width(gui) < G_MIN_W / k; }

    private static float[] row(GuiScreen gui, int i) {
        if (compact(gui)) return new float[]{(gui.width / 2f + 100 + 4) / k, y0(gui) + HEAD + i * step(), rowH(), rowH()};
        return new float[]{x0(gui), y0(gui) + HEAD + i * step(), width(gui), rowH()};
    }

    private static float[] thumb(GuiScreen gui, int i) {
        float g = gap(), w = width(gui), tw = (w - g * 2) / 3f, th = tw * 9f / 16f;
        float y = y0(gui) + HEAD + ROWS.length * step();
        return new float[]{x0(gui) + i * (tw + g), y, tw, th};
    }

    // ------------------------------------------------------------------ drawing

    @SubscribeEvent
    public void onDraw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (!(event.gui instanceof GuiIngameMenu)) return;
        GuiScreen gui = event.gui;
        scale(gui);
        float oldK = Ui.k;
        Ui.k = k;
        Ui.refresh();
        int mx = (int) (event.mouseX / k), my = (int) (event.mouseY / k);
        long now = System.currentTimeMillis();
        float dt = lastFrame == 0 ? 0 : Math.min(.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        GlStateManager.pushMatrix();
        GlStateManager.scale(k, k, 1f);
        R.noShadow = Ui.light();
        try {
            if (compact(gui)) drawCompact(gui, mx, my, dt);
            else drawPanel(gui, mx, my, dt);
        } finally {
            R.noShadow = false;
            GlStateManager.popMatrix();
            GlStateManager.color(1f, 1f, 1f, 1f);
            Ui.k = oldK;
        }
    }

    private float ease(int i, boolean on, float dt) {
        hover[i] += ((on ? 1f : 0f) - hover[i]) * Math.min(1f, dt * 14f);
        return hover[i];
    }

    private void drawPanel(GuiScreen gui, int mx, int my, float dt) {
        float x = x0(gui), y = y0(gui), w = width(gui);
        // heading: FzClient and a line running to the right
        String head = "FzClient";
        R.text(head, x + 2, y + 2, Ui.accent);
        float hw = R.width(head) + 8;
        R.rect(x + hw, y + 6, w - hw, 1, Ui.accentA(0x70));
        for (int i = 0; i < ROWS.length; i++) {
            float[] r = row(gui, i);
            float h = ease(i, Ui.within(mx, my, r[0], r[1], r[2], r[3]), dt);
            int col = COLORS[i];
            float is = Math.min(12, r[3] - 8);
            Ui.card(r[0], r[1], r[2], r[3], h, -1f, 1f);
            R.rect(r[0] + 3, r[1] + r[3] * .25f, 2, r[3] * .5f, col);
            Icons.draw(ROWS[i][0], r[0] + 10, r[1] + (r[3] - is) / 2f, is, col);
            String title = Lang.t(ROWS[i][1]);
            float tx = r[0] + 16 + is;
            R.text(title, tx + h * 2, r[1] + (r[3] - 8) / 2f, Ui.light() ? Ui.buttonText() : R.lerpColor(Ui.text, col, .25f + h * .35f));
            // the note on the right, cut with "…" when it does not fit
            String note = Lang.t(ROWS[i][2]);
            float room = r[2] - (tx - r[0]) - R.width(title) - 22;
            if (room > 24) {
                note = fit(note, room);
                R.text(note, r[0] + r[2] - 10 - R.width(note), r[1] + (r[3] - 8) / 2f, Ui.textA(0x90));
            }
        }
        // the newest screenshots
        List<File> shots = Shots.newest(3);
        for (int i = 0; i < 3; i++) {
            float[] t = thumb(gui, i);
            if (t[1] + t[3] > vh - 4) break;
            boolean has = i < shots.size();
            float h = ease(ROWS.length + i, has && Ui.within(mx, my, t[0], t[1], t[2], t[3]), dt);
            R.rounded(t[0], t[1], t[2], t[3], Ui.rad(5f), Ui.panelShade(.04f, 0xB0));
            if (!has) continue;
            Shots.Pic p = Shots.get(shots.get(i), Shots.THUMB);
            Ui.scissor(t[0], t[1], t[2], t[3]);
            Shots.drawCover(p, t[0], t[1], t[2], t[3], 1f);
            Ui.endScissor();
            R.roundedOutline(t[0], t[1], t[2], t[3], Ui.rad(5f), 1f, R.alpha(R.lerpColor(0x40FFFFFF, Ui.accent, h), 1f));
        }
    }

    private void drawCompact(GuiScreen gui, int mx, int my, float dt) {
        for (int i = 0; i < ROWS.length; i++) {
            float[] r = row(gui, i);
            float h = ease(i, Ui.within(mx, my, r[0], r[1], r[2], r[3]), dt);
            Ui.card(r[0], r[1], r[2], r[3], h, -1f, 1f);
            float is = Math.min(14, r[3] - 6);
            Icons.draw(ROWS[i][0], r[0] + (r[2] - is) / 2f, r[1] + (r[3] - is) / 2f, is, COLORS[i]);
        }
    }

    private static String fit(String s, float room) {
        if (R.width(s) <= room) return s;
        while (s.length() > 1 && R.width(s + "…") > room) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    // ------------------------------------------------------------------ clicks

    @SubscribeEvent
    public void onMouse(GuiScreenEvent.MouseInputEvent.Pre event) {
        if (!(event.gui instanceof GuiIngameMenu)) return;
        if (Mouse.getEventButton() != 0 || !Mouse.getEventButtonState()) return;
        GuiScreen gui = event.gui;
        Minecraft mc = Minecraft.getMinecraft();
        scale(gui);
        int gx = Mouse.getEventX() * gui.width / mc.displayWidth;
        int gy = gui.height - Mouse.getEventY() * gui.height / mc.displayHeight - 1;
        int mx = (int) (gx / k), my = (int) (gy / k);
        for (int i = 0; i < ROWS.length; i++) {
            float[] r = row(gui, i);
            if (Ui.inside(mx, my, r[0], r[1], r[2], r[3])) {
                UiSound.click();
                open(gui, i, null);
                event.setCanceled(true);
                return;
            }
        }
        if (compact(gui)) return;
        List<File> shots = Shots.newest(3);
        for (int i = 0; i < shots.size(); i++) {
            float[] t = thumb(gui, i);
            if (t[1] + t[3] > vh - 4) break;   // not drawn (no room), so not clickable either
            if (Ui.inside(mx, my, t[0], t[1], t[2], t[3])) {
                UiSound.click();
                open(gui, 3, shots.get(i));   // the gallery
                event.setCanceled(true);
                return;
            }
        }
    }

    private static void open(GuiScreen gui, int i, File shot) {
        Minecraft mc = Minecraft.getMinecraft();
        if (i == 0) mc.displayGuiScreen(new ModsScreen(gui));
        else if (i == 1) mc.displayGuiScreen(new CosmeticsScreen(gui));
        else if (i == 2) mc.displayGuiScreen(new VcScreen(gui));
        else if (i == 3) mc.displayGuiScreen(new GalleryScreen(gui, shot));
        else mc.displayGuiScreen(new ServerSwitchScreen(gui));
    }
}
