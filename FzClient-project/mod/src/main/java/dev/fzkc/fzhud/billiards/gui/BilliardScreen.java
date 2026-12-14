package dev.fzkc.fzhud.billiards.gui;

import dev.fzkc.fzhud.gui.FzScreen;
import dev.fzkc.fzhud.gui.Ui;
import dev.fzkc.fzhud.render.Anim;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Base of the billiards menus: FzClient's own look (Ui / R, so the selected UI style, accent and panel colour
 * apply), and the hit-box pattern of VcScreen: every control drawn in a frame leaves a box with what it does, and
 * a click runs the one under the mouse. The game closes these screens itself when billiards is no longer allowed.
 */
public abstract class BilliardScreen extends FzScreen {
    protected final GuiScreen parent;
    protected final Anim open = new Anim(0f, 12f);
    private final Map<String, Anim> anims = new HashMap<String, Anim>();
    protected final List<Hit> hits = new ArrayList<Hit>();
    protected int lastClickX;

    protected static final int RED = 0xFFFF5A5A, GREEN = 0xFF3BD16F, YELLOW = 0xFFFFC857;

    protected static final class Hit {
        final float x, y, w, h;
        final Runnable run;

        Hit(float x, float y, float w, float h, Runnable run) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.run = run;
        }
    }

    protected BilliardScreen(GuiScreen parent) {
        this.parent = parent;
    }

    protected Anim anim(String k) {
        Anim a = anims.get(k);
        if (a == null) anims.put(k, a = new Anim(0f, 14f));
        return a;
    }

    /** A button; a disabled one is drawn dim and does nothing. */
    protected void button(String key, float x, float y, float w, float h, String label, boolean primary, boolean enabled,
                          int mx, int my, float o, Runnable run) {
        boolean over = enabled && Ui.within(mx, my, x, y, w, h);
        float hv = anim(key).update(over ? 1 : 0);
        float a = enabled ? o : o * 0.4f;
        if (primary) Ui.primaryButton(x, y, w, h, Lang.t(label), hv, a);
        else Ui.button(x, y, w, h, Lang.t(label), hv, a);
        if (enabled) hits.add(new Hit(x, y, w, h, run));
    }

    /** A small accent title with a line after it (as in VcScreen). */
    protected static void section(String title, float x, float y, float w, float o) {
        String t = Lang.t(title);
        R.text(t, x, y, R.alpha(Ui.accent, o));
        float lx = x + R.width(t) + 6;
        if (x + w > lx) R.rect(lx, y + 4, x + w - lx, 1, R.alpha(Ui.LINE, o));
    }

    protected void field(final GuiTextField f, String hint, final float x, final float y, final float w, boolean enabled, float o) {
        Ui.textBox(x, y, w, 16, f.getText(), Lang.t(hint), f.isFocused(), f.getCursorPosition(), enabled ? o : o * 0.4f);
        if (!enabled) {
            f.setFocused(false);
            return;
        }
        hits.add(new Hit(x, y, w, 16, () -> {
            f.setFocused(true);
            f.setCursorPosition(Ui.cursorFromX(f.getText(), x, w, f.getCursorPosition(), lastClickX));
        }));
    }

    /** The header every billiards screen has: big title, a muted line under it, Close on the right. */
    protected void header(float px, float py, float w, String title, String sub, int mx, int my, float o) {
        R.textScaled(Lang.t(title), px + 16, py + 14, 1.6f, R.alpha(Ui.text, o));
        if (sub != null && !sub.isEmpty()) R.text(Ui.trim(sub, w - 120), px + 16, py + 34, R.alpha(Ui.MUTED, o));
        float cw = R.width(Lang.t("閉じる")) + 18;
        button("close", px + w - 12 - cw, py + 12, cw, 18, "閉じる", false, true, mx, my, o, () -> mc.displayGuiScreen(parent));
        R.rect(px + 16, py + 50, w - 32, 1, R.alpha(Ui.LINE, o));
    }

    protected void unfocusAll() {}

    /** A worker answer as a line for the player (null when it went through). */
    public static String errorText(String error, boolean inviting) {
        if (error == null || error.isEmpty()) return null;
        switch (error) {
            case "net": return Lang.t("サーバーにつながりません。少し待ってからもう一度");
            case "account": return Lang.t("オンライン対戦にはMicrosoftアカウントが必要です");
            case "offline": return Lang.t("そのプレイヤーはFzClientでオンラインではありません");
            case "closed": return Lang.t("招待を受け付けていません");
            case "limit": return Lang.t(inviting ? "招待が多すぎます。少し待ってください" : "試しすぎです。少し待ってください");
            case "none": return Lang.t("コードが違います");
            case "full": return Lang.t("部屋が満員です");
            case "self": return Lang.t(inviting ? "自分は招待できません" : "自分の部屋です");
            case "room": return Lang.t("相手がいない部屋のホストだけが招待できます");
            case "alone": return Lang.t("相手を待っています");
            case "place": return Lang.t("ロビーでのみ遊べます");
            case "proof": return Lang.t("アカウントを確認できませんでした。数分後にもう一度");
            case "busy": case "slow": return Lang.t("混み合っています。少し待ってからもう一度");
            default: return Lang.t("うまくいきませんでした") + " (" + error + ")";
        }
    }

    @Override
    public void initGui() {
        super.initGui();
        Keyboard.enableRepeatEvents(true);
    }

    @Override
    protected final void render(int mx, int my, float pt) {
        hits.clear();
        float o = open.update(1f);
        Ui.backdrop(vw, vh, o);
        draw(mx, my, pt, o);
    }

    protected abstract void draw(int mx, int my, float pt, float o);

    @Override
    protected void click(int mx, int my, int button) {
        if (button != 0) return;
        lastClickX = mx;
        unfocusAll();
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (Ui.inside(mx, my, h.x, h.y, h.w, h.h)) {
                h.run.run();
                return;
            }
        }
    }

    @Override
    protected void key(char c, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) mc.displayGuiScreen(parent);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;   // the table keeps rolling (and the other player keeps playing)
    }
}
