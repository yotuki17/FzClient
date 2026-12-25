package dev.fzkc.fzhud.billiards.gui;

import dev.fzkc.fzhud.billiards.client.BilliardSession;
import dev.fzkc.fzhud.gui.Decoration;
import dev.fzkc.fzhud.gui.Ui;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.gui.GuiScreen;

/** The billiards key during a match: resume, move the table here, re-rack, resign, or put the table away. */
public class BilliardPauseScreen extends BilliardScreen {
    private boolean confirmResign, confirmLeave;

    public BilliardPauseScreen(GuiScreen parent) {
        super(parent);
    }

    @Override
    protected void draw(int mx, int my, float pt, float o) {
        if (BilliardSession.game == null) {
            mc.displayGuiScreen(parent);
            return;
        }
        float W = Math.min(vw - 40, 240), H = 222;
        float px = (vw - W) / 2f, py = Ui.menuY(vh, H);
        Ui.panel(px, py, W, H, o);
        String mode = BilliardSession.mode == BilliardSession.Mode.ONLINE ? Lang.t("8 ボール対戦")
                : BilliardSession.mode == BilliardSession.Mode.CPU ? Lang.t("CPU 対戦（8 ボール）") : Lang.t("練習モード");
        header(px, py, W, "ビリヤード", mode, mx, my, o);
        float x = px + 16, w = W - 32, y = py + 62;
        boolean online = BilliardSession.mode == BilliardSession.Mode.ONLINE;
        boolean playing = BilliardSession.inMatch();
        button("resume", x, y, w, 20, "再開", true, true, mx, my, o, () -> mc.displayGuiScreen(null));
        y += 26;
        button("move", x, y, w, 20, "テーブルを目の前に移動", false, true, mx, my, o, () -> {
            BilliardSession.placeTable();
            mc.displayGuiScreen(null);
        });
        y += 26;
        button("rerack", x, y, w, 20, "ラックし直す", false, !online, mx, my, o, () -> {
            BilliardSession.rerack();
            mc.displayGuiScreen(null);
        });
        y += 26;
        boolean canResign = playing && BilliardSession.mode != BilliardSession.Mode.PRACTICE;
        button("resign", x, y, w, 20, confirmResign ? "もう一度押すと投了" : "投了", false, canResign, mx, my, o, () -> {
            if (!confirmResign) {
                confirmResign = true;
                return;
            }
            BilliardSession.giveUp();
            if (mc.currentScreen == this) mc.displayGuiScreen(null);
        });
        y += 26;
        boolean leaveResigns = online && playing;   // leaving a running match counts as resigning: ask twice
        button("quit", x, y, w, 20, online ? (confirmLeave ? "もう一度押すと退出（投了）" : "部屋を出る") : "終了", false, true, mx, my, o, () -> {
            if (leaveResigns && !confirmLeave) {
                confirmLeave = true;
                return;
            }
            BilliardSession.quit();
            mc.displayGuiScreen(null);
        });
        y += 28;
        int[] sc = BilliardSession.scoreNow();
        if (sc != null) R.textCentered(Lang.f("このセッションの勝敗 {0}-{1}", sc[0], sc[1]), px + W / 2f, y, R.alpha(Ui.MUTED, o));
        Decoration.corner(vw, vh, o);
    }
}
