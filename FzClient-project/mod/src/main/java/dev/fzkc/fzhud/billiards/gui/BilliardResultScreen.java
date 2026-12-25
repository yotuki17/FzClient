package dev.fzkc.fzhud.billiards.gui;

import dev.fzkc.fzhud.billiards.client.BilliardSession;
import dev.fzkc.fzhud.gui.Ui;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.gui.GuiScreen;

/** The end of a match: who won, how many shots, and Rematch / Quit. Opened by itself when nothing else is open. */
public class BilliardResultScreen extends BilliardScreen {
    public BilliardResultScreen(GuiScreen parent) {
        super(parent);
    }

    @Override
    protected void draw(int mx, int my, float pt, float o) {
        float W = Math.min(vw - 40, 260), H = 150;
        float px = (vw - W) / 2f, py = Ui.menuY(vh, H);
        if (Ui.decor()) Ui.panel(px, py, W, H, o);
        else Ui.bigCard(px, py, W, H, 0f, o);
        int color = BilliardSession.resultWin ? 0xFFFFD45A : 0xFFB0B8C0;
        R.textScaledCentered(BilliardSession.resultTitle, px + W / 2f, py + 16, 2.4f, R.alpha(color, o));
        float y = py + 46;
        if (!BilliardSession.resultSub.isEmpty()) {
            R.textCentered(Ui.trim(BilliardSession.resultSub, W - 20), px + W / 2f, y, R.alpha(Ui.text, o));
            y += 12;
        }
        if (BilliardSession.game != null) {
            R.textCentered(Lang.f("{0} 打", BilliardSession.game.getShotCount()), px + W / 2f, y, R.alpha(Ui.MUTED, o));
            y += 12;
        }
        int[] sc = BilliardSession.scoreNow();
        if (sc != null) R.textCentered(Lang.f("このセッションの勝敗 {0}-{1}", sc[0], sc[1]), px + W / 2f, y, R.alpha(Ui.MUTED, o));
        float bw = (W - 40) / 2f, by = py + H - 32;
        boolean canAgain = BilliardSession.game != null && (BilliardSession.mode != BilliardSession.Mode.ONLINE
                || BilliardSession.room != null && BilliardSession.room.hasGuest());
        button("again", px + 14, by, bw, 20, "もう一度", true, canAgain, mx, my, o, () -> {
            BilliardSession.again();
            mc.displayGuiScreen(null);
        });
        button("quit", px + W - 14 - bw, by, bw, 20, "終了", false, true, mx, my, o, () -> {
            BilliardSession.quit();
            mc.displayGuiScreen(null);
        });
    }
}
