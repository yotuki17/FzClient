package dev.fzkc.fzhud.billiards.gui;

import dev.fzkc.fzhud.billiards.client.BilliardGate;
import dev.fzkc.fzhud.billiards.client.BilliardSession;
import dev.fzkc.fzhud.billiards.net.Room;
import dev.fzkc.fzhud.gui.Decoration;
import dev.fzkc.fzhud.gui.Ui;
import dev.fzkc.fzhud.integration.FzUsers;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.network.NetworkPlayerInfo;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * My billiards room: the code to share (click to copy), who is in it, inviting an FzClient player by name (Tab
 * completes names from the tab list that use FzClient), and for the host the Start button once someone is in.
 */
public class BilliardRoomScreen extends BilliardScreen {
    private final GuiTextField nameField;
    private String status = "";
    private int statusColor = Ui.MUTED;
    private long copiedAt;
    private boolean busy;
    private List<String> tabMatches;
    private int tabIndex;

    public BilliardRoomScreen(GuiScreen parent) {
        super(parent);
        nameField = new GuiTextField(0, net.minecraft.client.Minecraft.getMinecraft().fontRendererObj, 0, 0, 120, 16);
        nameField.setMaxStringLength(16);
    }

    @Override
    public void initGui() {
        super.initGui();
        BilliardSession.pollSoon();
    }

    private float W() { return Ui.menuW(vw, 420); }
    private float H() { return Ui.menuH(vh, 270); }
    private float px() { return Ui.menuX(vw, W()); }
    private float py() { return Ui.menuY(vh, H()); }

    @Override
    protected void unfocusAll() {
        nameField.setFocused(false);
    }

    @Override
    protected void draw(int mx, int my, float pt, float o) {
        final Room room = BilliardSession.room;
        if (room == null) {   // left, or the room closed: back to the menu
            mc.displayGuiScreen(new BilliardMenuScreen(parent));
            return;
        }
        float px = px(), py = py(), W = W(), H = H();
        Ui.panel(px, py, W, H, o);
        header(px, py, W, "ビリヤード", Lang.t(room.host() ? "あなたの部屋" : "参加中の部屋"), mx, my, o);
        boolean allowed = BilliardGate.onlineAllowed();
        float x = px + 16, iw = W - 32, y = py + 60;
        if (!allowed) {
            R.text(Lang.t("ロビーでのみ遊べます"), x, y, R.alpha(Ui.readable(RED), o));
        } else if (!status.isEmpty()) {
            R.text(Ui.trim(status, iw), x, y, R.alpha(Ui.readable(statusColor), o));
        }
        y += 16;

        // the code (anyone who has it can come in)
        section("招待コード", x, y, iw, o);
        y += 14;
        R.textScaled(room.code, x, y, 2.2f, R.alpha(Ui.accent, o));
        float codeW = R.measure(room.code) * 2.2f;
        boolean copied = System.currentTimeMillis() - copiedAt < 1500L;
        button("copy", x + codeW + 12, y + 2, 60, 16, copied ? "コピーしました" : "コピー", false, true, mx, my, o, () -> {
            GuiScreen.setClipboardString(room.code);
            copiedAt = System.currentTimeMillis();
        });
        y += 28;

        // the two players
        section("プレイヤー", x, y, iw, o);
        y += 14;
        float half = (iw - 8) / 2f;
        player(x, y, half, room.hostName, 0, room, o);
        if (room.hasGuest()) player(x + half + 8, y, half, room.guestName, 1, room, o);
        else {
            Ui.card(x + half + 8, y, half, 22, 0f, -1f, o);
            String w = Lang.t("相手を待っています") + dots();
            R.text(Ui.trim(w, half - 12), x + half + 14, y + 7, R.alpha(Ui.MUTED, o));
        }
        y += 32;

        // invite by name (host, nobody in yet)
        boolean canInvite = allowed && room.host() && !room.hasGuest() && !"playing".equals(room.status);
        section("プレイヤーを招待", x, y, iw, o);
        y += 14;
        field(nameField, "名前（Tabで補完）", x, y, iw - 70, canInvite, o);
        button("invite", x + iw - 64, y, 64, 16, "招待", true, canInvite && !busy && !nameField.getText().trim().isEmpty(), mx, my, o, this::invite);
        y += 20;
        R.text(Ui.trim(Lang.t("相手の画面に届くまで最大3分かかります"), iw), x, y, R.alpha(Ui.MUTED, o));

        // start / leave
        float by = py + H - 30;
        float bw = (iw - 8) / 2f;
        if (room.host()) {
            boolean can = allowed && room.hasGuest() && !"playing".equals(room.status) && !busy;
            button("start", x, by, bw, 20, "開始", true, can, mx, my, o, this::start);
        } else {
            String s = Lang.t("ホストが開始するのを待っています");
            R.text(Ui.trim(s, bw), x, by + 6, R.alpha(Ui.MUTED, o));
        }
        button("leave", x + bw + 8, by, bw, 20, "部屋を出る", false, true, mx, my, o, () -> {
            BilliardSession.quit();
            mc.displayGuiScreen(new BilliardMenuScreen(parent));
        });
        Decoration.corner(vw, vh, o);
    }

    private static String dots() {
        int n = (int) (System.currentTimeMillis() / 400 % 4);
        return n == 0 ? "" : n == 1 ? "." : n == 2 ? ".." : "...";
    }

    private void player(float x, float y, float w, String name, int side, Room room, float o) {
        Ui.card(x, y, w, 22, 0f, side == room.side ? 0.6f : 0f, o);
        int dot = side == 0 ? 0xFFE04848 : 0xFF4878E0;
        R.rounded(x + 6, y + 8, 6, 6, 3f, R.alpha(dot, o));
        String n = name + (side == room.side ? " (" + Lang.t("あなた") + ")" : "");
        R.text(Ui.trim(n, w - 34), x + 16, y + 7, R.alpha(Ui.text, o));
        if (side != room.side) {
            boolean on = room.online[side] && !room.away[side];
            R.rounded(x + w - 12, y + 8, 6, 6, 3f, R.alpha(on ? GREEN : room.away[side] ? YELLOW : 0x60FFFFFF, o));
        }
    }

    private void say(String s, int color) {
        status = s == null ? "" : s;
        statusColor = color;
    }

    private void invite() {
        final String name = nameField.getText().trim();
        if (name.isEmpty()) return;
        busy = true;
        BilliardSession.invite(name, e -> {
            busy = false;
            String t = errorText(e, true);
            if (t == null) {
                say(Lang.t("招待しました") + ": " + name + " · " + Lang.t("相手の画面に届くまで最大3分かかります"), GREEN);
                nameField.setText("");
            } else {
                say(t, RED);
            }
        });
    }

    private void start() {
        busy = true;
        BilliardSession.startMatch(false, e -> {
            busy = false;
            String t = errorText(e, false);
            if (t != null) say(t, RED);
        });
    }

    /** Names in the tab list of players seen using FzClient (not me) that start with what is typed. */
    private List<String> completions(String prefix) {
        List<String> out = new ArrayList<String>();
        if (mc.getNetHandler() == null) return out;
        String low = prefix.toLowerCase(Locale.ROOT);
        for (NetworkPlayerInfo p : mc.getNetHandler().getPlayerInfoMap()) {
            if (p.getGameProfile() == null || p.getGameProfile().getName() == null) continue;
            String n = p.getGameProfile().getName();
            if (mc.thePlayer != null && n.equals(mc.thePlayer.getName())) continue;
            if (!n.toLowerCase(Locale.ROOT).startsWith(low) || !FzUsers.isUser(p.getGameProfile().getId())) continue;
            out.add(n);
        }
        java.util.Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    @Override
    protected void key(char c, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(parent);
            return;
        }
        if (!nameField.isFocused()) return;
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            invite();
            return;
        }
        if (keyCode == Keyboard.KEY_TAB) {
            if (tabMatches == null) {
                tabMatches = completions(nameField.getText().trim());
                tabIndex = 0;
            }
            if (!tabMatches.isEmpty()) {
                nameField.setText(tabMatches.get(tabIndex % tabMatches.size()));
                tabIndex++;
            }
            return;
        }
        tabMatches = null;
        if (c == ' ') return;
        nameField.textboxKeyTyped(c, keyCode);
    }
}
