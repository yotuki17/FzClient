package dev.fzkc.fzhud.billiards.client;

import dev.fzkc.fzhud.billiards.game.BilliardGame;
import dev.fzkc.fzhud.billiards.game.BilliardText;
import dev.fzkc.fzhud.billiards.gui.BilliardResultScreen;
import dev.fzkc.fzhud.billiards.net.Room;
import dev.fzkc.fzhud.gui.Glass;
import dev.fzkc.fzhud.gui.Ui;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.settings.GameSettings;

/**
 * The billiards panel at the top left, in FzClient's look (the selected UI style, accent and panel colour): mode
 * and shot count, whose turn it is, the 15 balls (pocketed ones faded), both sides with their group and balls
 * left, and the power bar while aiming. Only near the table, only where billiards is allowed, never with F1.
 */
public final class BilliardHud {
    private BilliardHud() {}

    private static final float W = 190;
    /** Frames the HUD was drawn (dev checks). */
    public static int drawn;
    private static final int RED_SIDE = 0xFFE04848, BLUE_SIDE = 0xFF4878E0;

    public static void render(ScaledResolution sr) {
        Minecraft mc = Minecraft.getMinecraft();
        BilliardGame game = BilliardSession.game;
        if (game == null || mc.thePlayer == null || mc.gameSettings.hideGUI || !BilliardGate.allowed()) return;
        if (mc.currentScreen instanceof dev.fzkc.fzhud.billiards.gui.BilliardScreen) return;   // our own screens already say it all
        drawn++;
        Ui.refresh();
        R.noShadow = Ui.light();
        try {
            if (BilliardInput.isNearTable(mc.thePlayer, 10.0)) panel(mc, game);
            resultCard(mc, sr);
        } finally {
            R.noShadow = false;
        }
    }

    private static void panel(Minecraft mc, BilliardGame game) {
        float x = 6, y = 6;
        boolean online = BilliardSession.mode == BilliardSession.Mode.ONLINE;
        boolean practice = game.isPractice();
        float h = 50 + (practice ? 12 : 26) + (BilliardInput.isCharging() ? 30 : 0);
        int[] sc = BilliardSession.scoreNow();
        if (sc != null) h += 11;
        String note = online ? opponentNote() : null;
        if (note != null) h += 11;
        if (Glass.on() && !Ui.decor()) Glass.surface(x, y, W, h, Ui.rad(8f), 1f, 0f, 0f, 0.5f, 0f);
        else if (Ui.style() == Ui.TERMINAL) Ui.bigCard(x, y, W, h, 0f, 1f);   // (its small cards are almost clear, made for a menu's dark panel)
        else Ui.card(x, y, W, h, 0f, Ui.decor() ? -1f : 0f, 1f);   // (a card's step would cut the shots at the top right)
        float ix = x + 8, iw = W - 16, ty = y + 6;

        // title, mode tag, shots
        R.text("§l" + Lang.t("ビリヤード"), ix, ty, Ui.accent);
        String tag = online ? Lang.t("オンライン") : practice ? Lang.t("練習モード") : "CPU";
        float tagX = ix + R.width("§l" + Lang.t("ビリヤード")) + 6;
        float tagW = R.width(tag) + 8;
        R.rounded(tagX, ty - 1, tagW, 10, Ui.rad(3f), Ui.accentA(0x40));
        R.text(tag, tagX + 4, ty, Ui.text);
        String shots = Lang.f("{0} 打", game.getShotCount());
        R.text(shots, ix + iw - R.width(shots), ty, Ui.note());
        ty += 13;

        // whose turn
        String turn = turnText(mc, game);
        R.text(Ui.trim(turn, iw), ix, ty, Ui.accent);
        ty += 13;

        // the 15 balls
        float bs = 9, step = (iw - bs) / 14f;
        for (int n = 1; n <= 15; n++) ball(ix + (n - 1) * step, ty, bs, n, game.isOnTable(n));
        ty += bs + 5;

        // the two sides (or what is left in practice)
        if (practice) {
            int left = 0;
            for (BilliardGame.Ball b : game.getBalls()) if (b.number != 0) left++;
            R.text(Lang.f("残り {0}", left), ix, ty, Ui.text);
            ty += 12;
        } else {
            for (int side = 0; side < 2; side++) {
                side(game, side, ix, ty, iw, online);
                ty += 13;
            }
        }
        if (note != null) {
            R.text(Ui.trim(note, iw), ix, ty, Ui.readable(0xFFFFC857));
            ty += 11;
        }
        if (sc != null) {
            R.text(Lang.f("このセッションの勝敗 {0}-{1}", sc[0], sc[1]), ix, ty, Ui.note());
            ty += 11;
        }

        // power while aiming
        if (BilliardInput.isCharging()) {
            float p = BilliardInput.power();
            float bw = iw - 34;
            R.rounded(ix, ty + 2, bw, 6, Ui.rad(3f), Ui.textA(0x30));
            int fill = p < 0.5f ? Ui.accent : p < 0.85f ? 0xFFFFC857 : 0xFFFF5A5A;
            if (bw * p > 2) R.rounded(ix, ty + 2, bw * p, 6, Ui.rad(3f), fill);
            String pct = Math.round(p * 100) + "%";
            R.text(pct, ix + iw - R.width(pct), ty, Ui.text);
            R.text(Ui.trim(Lang.t("ホイールで強さ・左クリックで中止"), iw), ix, ty + 13, Ui.note());
        }
    }

    private static void ball(float x, float y, float s, int n, boolean onTable) {
        int a = onTable ? 0xFF : 0x4D;
        int c = (a << 24) | BilliardRenderer.baseColor(n);
        R.rounded(x, y, s, s, s / 2f, c);
        if (n == 8 && !Ui.light()) R.roundedOutline(x, y, s, s, s / 2f, 1f, (onTable ? 0x80000000 : 0x28000000) | 0xFFFFFF);   // black on a dark card
        if (BilliardGame.isStripe(n)) {   // the white band of the stripes, as on the balls
            R.rounded(x, y, s, s * 0.3f, Math.min(s / 2f, s * 0.15f), (a << 24) | 0xF4F1E6);
            R.rounded(x, y + s * 0.7f, s, s * 0.3f, Math.min(s / 2f, s * 0.15f), (a << 24) | 0xF4F1E6);
        }
    }

    private static void side(BilliardGame game, int side, float x, float y, float w, boolean online) {
        java.util.List<String> players = game.getPlayers();
        String name = side < players.size() ? players.get(side) : "?";
        R.rounded(x, y + 2, 5, 5, 2.5f, side == 0 ? RED_SIDE : BLUE_SIDE);
        BilliardGame.Group g = game.groupOfTeam(side);
        String left = g == BilliardGame.Group.NONE ? "" : "  " + Lang.f("残り {0}", game.remaining(g));
        String group = BilliardText.t(g.label);
        float gw = R.width(group), rw = gw + R.width(left);
        boolean current = name.equals(game.getCurrentPlayer()) && game.getState() != BilliardGame.State.GAME_OVER;
        R.text(Ui.trim((current ? "▶ " : "") + name, w - rw - 22), x + 9, y, current ? Ui.text : Ui.textA(0xB0));
        R.text(group, x + w - rw, y, Ui.readable(g == BilliardGame.Group.NONE ? 0xFFAAAAAA : g == BilliardGame.Group.SOLID ? 0xFFFFAA00 : 0xFF55FFFF));
        R.text(left, x + w - rw + gw, y, Ui.text);
        Room room = BilliardSession.room;
        if (online && room != null && side != room.side) {
            boolean on = room.online[side] && !room.away[side];
            R.rounded(x + w - rw - 9, y + 2, 5, 5, 2.5f, on ? 0xFF3BD16F : room.away[side] ? 0xFFFFC857 : 0x60FFFFFF);
        }
    }

    private static String opponentNote() {
        Room room = BilliardSession.room;
        if (room == null) return null;
        int other = 1 - room.side;
        if (room.away[other]) return Lang.t("相手はゲーム中（一時停止・最大15分）");
        if (room.hasGuest() && !room.online[other] && room.playing()) return Lang.t("相手の接続を待っています…");
        return null;
    }

    private static String turnText(Minecraft mc, BilliardGame game) {
        if (BilliardSession.onlineOver || game.getState() == BilliardGame.State.GAME_OVER) {
            if (game.getState() == BilliardGame.State.GAME_OVER && game.getWinner() >= 0 && game.getWinner() < game.getPlayers().size() && !game.isPractice()) {
                return Lang.f("{0} の勝ち", game.getPlayers().get(game.getWinner()));
            }
            return Lang.t("ゲーム終了");
        }
        String cpu = BilliardSession.cpuState();
        if (cpu != null) return cpu;
        if (game.getState() == BilliardGame.State.MOVING) return Lang.t("ボールが転がっています");
        String me = BilliardSession.myName();
        boolean mine = game.isPractice() || me.equals(game.getCurrentPlayer());
        if (game.getState() == BilliardGame.State.BALL_IN_HAND) {
            return mine ? Lang.t("あなたの番です") + " · " + Lang.t("手球を置けます") : Lang.f("{0}の番です", game.getCurrentPlayer());
        }
        if (mine) return Lang.t("あなたの番です");
        return Lang.f("{0}の番です", game.getCurrentPlayer());
    }

    /** Gold for "勝ち！", grey for "負け…". */
    public static int resultColor() {
        return Ui.readable(BilliardSession.resultWin ? 0xFFFFD45A : 0xFFB0B8C0);
    }

    /** "勝ち！" / "負け…" in the middle for 8 s, when the result screen could not open (another screen was up). */
    private static void resultCard(Minecraft mc, ScaledResolution sr) {
        long age = System.currentTimeMillis() - BilliardSession.resultAt;
        if (BilliardSession.resultAt == 0 || age > 8000 || mc.currentScreen instanceof BilliardResultScreen) return;
        float o = Math.min(1f, age / 200f) * Math.min(1f, (8000 - age) / 400f);
        if (o <= 0.02f) return;
        float w = 200, h = 64, x = (sr.getScaledWidth() - w) / 2f, y = sr.getScaledHeight() / 4f;
        if (Glass.on()) Glass.surface(x, y, w, h, Ui.rad(14f), o, 0f, 0f, 1f, 0f);
        else Ui.bigCard(x, y, w, h, 0f, o);
        R.textScaledCentered(BilliardSession.resultTitle, x + w / 2f, y + 8, 2f, R.alpha(resultColor(), o));
        if (!BilliardSession.resultSub.isEmpty()) R.textCentered(Ui.trim(BilliardSession.resultSub, w - 12), x + w / 2f, y + 30, R.alpha(Ui.text, o));
        int code = BilliardSession.KEY.getKeyCode();
        String key = code == 0 ? "/fz billiards" : GameSettings.getKeyDisplayString(code);
        R.textCentered(Ui.trim(Lang.f("{0}: もう一度 / 終了", key), w - 12), x + w / 2f, y + 46, R.alpha(Ui.note(), o));
    }
}
