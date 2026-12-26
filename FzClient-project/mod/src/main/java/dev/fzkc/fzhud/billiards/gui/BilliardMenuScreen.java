package dev.fzkc.fzhud.billiards.gui;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.billiards.client.BilliardGate;
import dev.fzkc.fzhud.billiards.client.BilliardSession;
import dev.fzkc.fzhud.billiards.net.BilliardNet;
import dev.fzkc.fzhud.gui.Decoration;
import dev.fzkc.fzhud.gui.Ui;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The billiards menu (/fz billiards or the key): practice against the CPU, make a room, join one by its code, and
 * the invites that came in. In a room it hands over to {@link BilliardRoomScreen}. Outside a lobby everything is
 * shown but nothing can be pressed ("ロビーでのみ遊べます").
 */
public class BilliardMenuScreen extends BilliardScreen {
    private static final String[] LEVELS = {"弱い", "普通", "強い"};
    /** Found by NativeIme (it looks for GuiTextField fields). */
    private final GuiTextField codeField;
    private String status = "";
    private int statusColor = Ui.MUTED;
    private boolean busy;

    public BilliardMenuScreen(GuiScreen parent) {
        super(parent);
        codeField = new GuiTextField(0, net.minecraft.client.Minecraft.getMinecraft().fontRendererObj, 0, 0, 80, 16);
        codeField.setMaxStringLength(16);
    }

    @Override
    public void initGui() {
        super.initGui();
        BilliardSession.menuOpened();
    }

    private float W() { return Ui.menuW(vw, 540); }
    private float H() { return Ui.menuH(vh, 300); }
    private float px() { return Ui.menuX(vw, W()); }
    private float py() { return Ui.menuY(vh, H()); }

    @Override
    protected void unfocusAll() {
        codeField.setFocused(false);
    }

    @Override
    protected void draw(int mx, int my, float pt, float o) {
        if (BilliardSession.room != null) {   // in a room (made here, joined, or from an invite): the room page
            mc.displayGuiScreen(new BilliardRoomScreen(parent));
            return;
        }
        float px = px(), py = py(), W = W(), H = H();
        Ui.panel(px, py, W, H, o);
        header(px, py, W, "ビリヤード", Lang.t("FzClient同士でロビーでビリヤード（ゲーム中は自動で一時停止）"), mx, my, o);
        boolean allowed = BilliardGate.allowed();
        boolean online = allowed && BilliardGate.onlineAllowed() && !BilliardNet.MAIN.offline;
        float x0 = px + 16, iw = W - 32, top = py + 60;
        if (!allowed) {
            String why = Modules.billiardsEnabled() ? "ロビーでのみ遊べます" : "ビリヤードはオフです（設定 → Billiards）";
            R.text(Lang.t(why), x0, top, R.alpha(Ui.readable(RED), o));
            top += 14;
        } else if (!status.isEmpty()) {
            R.text(Ui.trim(status, iw), x0, top, R.alpha(Ui.readable(statusColor), o));
            top += 14;
        }
        float gap = 10, cw = (iw - gap * 2) / 3f, ch = py + H - 34 - top;

        // ---- CPU and practice
        float cx = x0, cy = top;
        Ui.card(cx, cy, cw, ch, 0f, 0f, o);
        section("CPUと練習", cx + 8, cy + 8, cw - 16, o);
        R.text(Ui.trim(Lang.t("CPU 対戦（8 ボール）"), cw - 16), cx + 8, cy + 24, R.alpha(Ui.MUTED, o));
        R.text(Lang.t("CPUの強さ"), cx + 8, cy + 42, R.alpha(Ui.text, o));
        float chipW = (cw - 16 - 8) / 3f;
        int level = Modules.billiardsCpuLevel.get();
        for (int i = 0; i < 3; i++) {
            final int lv = i;
            button("lv" + i, cx + 8 + i * (chipW + 4), cy + 54, chipW, 16, LEVELS[i], level == i, allowed, mx, my, o,
                    () -> Modules.billiardsCpuLevel.index = lv);
        }
        button("cpu", cx + 8, cy + 78, cw - 16, 20, "スタート", true, allowed, mx, my, o, () -> {
            BilliardSession.startCpu(false);
            mc.displayGuiScreen(null);
        });
        button("practice", cx + 8, cy + 104, cw - 16, 18, "練習モード", false, allowed, mx, my, o, () -> {
            BilliardSession.startCpu(true);
            mc.displayGuiScreen(null);
        });
        R.text(Ui.trim(Lang.t("台の近くで右クリック長押し"), cw - 16), cx + 8, cy + ch - 22, R.alpha(Ui.MUTED, o));
        R.text(Ui.trim(Lang.t("ホイールで強さ・離して打つ"), cw - 16), cx + 8, cy + ch - 11, R.alpha(Ui.MUTED, o));

        // ---- online: make a room, or join one by its code
        cx += cw + gap;
        Ui.card(cx, cy, cw, ch, 0f, 0f, o);
        section("オンライン対戦", cx + 8, cy + 8, cw - 16, o);
        button("create", cx + 8, cy + 24, cw - 16, 20, "部屋を作る", true, online && !busy, mx, my, o, this::create);
        R.text(Lang.t("コードで参加"), cx + 8, cy + 54, R.alpha(Ui.text, o));
        field(codeField, "4 文字のコード", cx + 8, cy + 66, cw - 16 - 50, online, o);
        button("join", cx + cw - 8 - 46, cy + 66, 46, 16, "参加", false, online && !busy && codeField.getText().length() == 4, mx, my, o, this::join);
        String note = null;
        if (allowed && !BilliardGate.onlineAllowed()) note = "Hypixel のロビーで遊べます";
        else if (allowed && BilliardNet.MAIN.offline) note = "オンライン対戦にはMicrosoftアカウントが必要です";
        if (note != null) {
            List<String> lines = R.font().listFormattedStringToWidth(Lang.t(note), (int) (cw - 16));
            for (int i = 0; i < lines.size() && i < 3; i++) R.text(lines.get(i), cx + 8, cy + 90 + i * 10, R.alpha(Ui.readable(YELLOW), o));
        } else {
            List<String> lines = R.font().listFormattedStringToWidth(Lang.t("部屋を作って、コードを伝えるか FzClient の人を招待しよう"), (int) (cw - 16));
            for (int i = 0; i < lines.size() && i < 3; i++) R.text(lines.get(i), cx + 8, cy + 90 + i * 10, R.alpha(Ui.MUTED, o));
        }

        // ---- invites
        cx += cw + gap;
        Ui.card(cx, cy, cw, ch, 0f, 0f, o);
        List<BilliardSession.Invite> list;
        synchronized (BilliardSession.invites) {
            list = new ArrayList<BilliardSession.Invite>(BilliardSession.invites);
        }
        section(Lang.t("招待") + (list.isEmpty() ? "" : " " + list.size()), cx + 8, cy + 8, cw - 16, o);
        float ly = cy + 24;
        if (list.isEmpty()) R.text(Ui.trim(Lang.t("招待はありません"), cw - 16), cx + 8, ly + 2, R.alpha(Ui.MUTED, o));
        for (int i = 0; i < list.size() && ly + 36 < cy + ch; i++) {
            final BilliardSession.Invite inv = list.get(i);
            R.rounded(cx + 6, ly, cw - 12, 34, Ui.rad(4f), R.alpha(0x22FFFFFF, o));
            R.text(Ui.trim(inv.name, cw - 24), cx + 12, ly + 4, R.alpha(Ui.text, o));
            float bw = (cw - 12 - 18) / 2f;
            button("acc" + inv.from, cx + 12, ly + 16, bw, 14, "参加", true, online && !busy, mx, my, o, () -> accept(inv));
            button("dec" + inv.from, cx + 18 + bw, ly + 16, bw, 14, "断る", false, true, mx, my, o, () -> BilliardSession.decline(inv));
            ly += 38;
        }

        // ---- footer: receive invites, this session's score
        float fy = py + H - 24;
        R.rect(x0, fy - 4, iw, 1, R.alpha(Ui.LINE, o));
        boolean inv = Modules.billiardsInvites.get();
        Ui.toggle(x0, fy + 1, anim("invites").update(inv ? 1 : 0), o);
        String il = Lang.t("招待を受け取る");
        R.text(il, x0 + 30, fy + 3, R.alpha(Ui.text, o));
        hits.add(new Hit(x0, fy - 2, 30 + R.width(il), 16, () -> {
            Modules.billiardsInvites.value = !Modules.billiardsInvites.value;
            BilliardSession.invitesChanged(Modules.billiardsInvites.value);
        }));
        int[] sc = BilliardSession.scoreNow();
        if (sc != null) {
            String s = Lang.f("このセッションの勝敗 {0}-{1}", sc[0], sc[1]);
            R.text(s, x0 + iw - R.width(s), fy + 3, R.alpha(Ui.MUTED, o));
        }
        Decoration.corner(vw, vh, o);
    }

    private void say(String s, int color) {
        status = s == null ? "" : s;
        statusColor = color;
    }

    private void create() {
        busy = true;
        say(Lang.t("処理中…"), Ui.MUTED);
        BilliardSession.createRoom(e -> {
            busy = false;
            String t = errorText(e, false);
            say(t == null ? "" : t, RED);
        });
    }

    private void join() {
        String code = codeField.getText();
        if (code.length() != 4) return;
        busy = true;
        say(Lang.t("処理中…"), Ui.MUTED);
        BilliardSession.joinRoom(code, e -> {
            busy = false;
            String t = errorText(e, false);
            say(t == null ? "" : t, RED);
        });
    }

    private void accept(BilliardSession.Invite inv) {
        busy = true;
        BilliardSession.joinRoom(inv.code, e -> {
            busy = false;
            String t = errorText(e, false);
            if (t != null) {
                say(t, RED);
                BilliardSession.dropInvite(inv);
            }
        });
    }

    @Override
    protected void key(char c, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(parent);
            return;
        }
        if (!codeField.isFocused()) return;
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            join();
            return;
        }
        codeField.textboxKeyTyped(c, keyCode);
        // codes are capital letters and digits: typed small or pasted with spaces, it still works
        String t = codeField.getText(), u = t.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (u.length() > 4) u = u.substring(0, 4);
        if (!u.equals(t)) {
            int cur = Math.min(u.length(), codeField.getCursorPosition());
            codeField.setText(u);
            codeField.setCursorPosition(cur);
        }
    }
}
