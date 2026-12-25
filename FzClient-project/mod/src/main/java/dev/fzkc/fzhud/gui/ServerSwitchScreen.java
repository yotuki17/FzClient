package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.render.Anim;
import dev.fzkc.fzhud.render.Icons;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.ChatAllowedCharacters;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.List;

/**
 * "サーバーを移動" from the Esc menu: the saved servers (the game's own multiplayer list) and a box for an address.
 * A click picks a row, a second click on it (or the button, or Enter) leaves this server and connects there, the
 * same way the game's own "Disconnect" and the multiplayer list would, one after the other. The server you are on
 * is marked and cannot be picked.
 */
public class ServerSwitchScreen extends FzScreen {
    private static final float ROW = 26, GAP = 4;
    private static final int ADDR_MAX = 128;

    private final GuiScreen parent;
    private final Anim open = new Anim(0f, 12f);
    private final List<ServerData> servers = new ArrayList<>();
    private float scroll;
    private int picked = -1;
    private long pickedAt;
    private String addr = "";
    private int cursor;
    private boolean typing;

    public ServerSwitchScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @Override
    public void initGui() {
        super.initGui();
        Keyboard.enableRepeatEvents(true);
        servers.clear();
        try {
            ServerList list = new ServerList(mc);
            list.loadServerList();
            for (int i = 0; i < list.countServers(); i++) {
                ServerData sd = list.getServerData(i);
                if (sd != null && sd.serverIP != null && !sd.serverIP.trim().isEmpty()) servers.add(sd);
            }
        } catch (Throwable ignored) {
            // no servers.dat yet: only the address box
        }
    }

    // ------------------------------------------------------------------ layout

    private float W() { return Ui.menuW(vw, 420); }
    private float H() { return Ui.menuH(vh, 320); }
    private float px() { return Ui.menuX(vw, W()); }
    private float py() { return Ui.menuY(vh, H()); }
    private float lx() { return px() + 16; }
    private float ly() { return py() + 52; }
    private float lw() { return W() - 32; }
    /** The list ends above the address row. */
    private float lh() { return H() - 52 - 16 - 20 - 12; }
    private float[] row(int i) { return new float[]{lx(), ly() + i * (ROW + GAP) - scroll, lw(), ROW}; }
    private float maxScroll() { return Math.max(0, servers.size() * (ROW + GAP) - GAP - lh()); }

    private float[] closeBtn() { float w = R.width(Lang.t("閉じる")) + 18; return new float[]{px() + W() - w - 14, py() + 14, w, 18}; }
    private float[] goBtn() {
        float w = R.width(Lang.t("移動する")) + 22;
        return new float[]{px() + W() - 16 - w, py() + H() - 16 - 20, w, 20};
    }
    private float[] addrBox() {
        float[] g = goBtn();
        return new float[]{lx(), g[1], g[0] - 6 - lx(), 20};
    }

    private static String current() {
        ServerData sd = net.minecraft.client.Minecraft.getMinecraft().getCurrentServerData();
        return sd == null || sd.serverIP == null ? null : sd.serverIP.trim();
    }

    /** Same server: the address without a default port, case ignored. */
    static boolean same(String a, String b) {
        if (a == null || b == null) return false;
        return norm(a).equals(norm(b));
    }

    private static String norm(String s) {
        s = s.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(":25565")) s = s.substring(0, s.length() - 6);
        return s;
    }

    /** What the button would connect to, or null. */
    private String target() {
        String a = addr.trim();
        if (typing && !a.isEmpty()) return a;
        if (picked >= 0 && picked < servers.size()) return servers.get(picked).serverIP;
        return a.isEmpty() ? null : a;
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void render(int mx, int my, float pt) {
        float o = open.update(1f);
        Ui.backdrop(vw, vh, o);
        Ui.panel(px(), py(), W(), H(), o);
        R.textScaled(Lang.t("サーバーを移動"), px() + 16, py() + 14, 1.6f, R.alpha(Ui.text, o));
        String cur = current();
        String sub = cur == null ? Lang.t("保存したサーバーか、アドレスを選んでね")
                : Lang.t("今のサーバー") + ": " + cur;
        R.text(Ui.trim(sub, W() - 32 - closeBtn()[2]), px() + 16, py() + 34, R.alpha(Ui.MUTED, o));
        float[] cb = closeBtn();
        Ui.button(cb[0], cb[1], cb[2], cb[3], Lang.t("閉じる"), Ui.within(mx, my, cb[0], cb[1], cb[2], cb[3]) ? 1 : 0, o);

        scroll = Math.max(0, Math.min(maxScroll(), scroll));
        if (servers.isEmpty()) {
            R.textCentered(Lang.t("保存したサーバーはありません"), lx() + lw() / 2, ly() + lh() / 2 - 4, R.alpha(Ui.MUTED, o));
        }
        Ui.scissor(lx() - 2, ly() - 2, lw() + 4, lh() + 4);
        for (int i = 0; i < servers.size(); i++) {
            float[] r = row(i);
            if (r[1] + r[3] < ly() - 2 || r[1] > ly() + lh() + 2) continue;
            ServerData sd = servers.get(i);
            boolean here = same(sd.serverIP, cur);
            boolean hov = !here && my >= ly() && my < ly() + lh() && Ui.within(mx, my, r[0], r[1], r[2], r[3]);
            boolean sel = i == picked && (!typing || addr.trim().isEmpty());   // the same rule as target()
            Ui.card(r[0], r[1], r[2], r[3], hov ? 1f : sel ? .6f : 0f, sel ? 1f : -1f, here ? o * .55f : o);
            Icons.draw("server", r[0] + 8, r[1] + (r[3] - 12) / 2f, 12, R.alpha(sel ? Ui.accent : Ui.text, here ? o * .55f : o));
            float tx = r[0] + 26;
            String tag = here ? Lang.t("接続中") : sel ? Lang.t("もう一度クリックで移動") : null;
            float tagW = tag == null ? 0 : R.width(tag) + 12;
            String name = sd.serverName == null || sd.serverName.trim().isEmpty() ? sd.serverIP : sd.serverName;
            R.text(Ui.trim(name, r[2] - 34 - tagW), tx, r[1] + 4, R.alpha(Ui.text, here ? o * .6f : o));
            R.text(Ui.trim(sd.serverIP, r[2] - 34 - tagW), tx, r[1] + 14, R.alpha(Ui.MUTED, here ? o * .6f : o));
            if (tag != null) R.text(tag, r[0] + r[2] - 8 - R.width(tag), r[1] + (r[3] - 8) / 2f, R.alpha(here ? Ui.MUTED : Ui.accent, o));
        }
        Ui.endScissor();
        float ms = maxScroll();
        if (ms > 0) {
            float bh = Math.max(16, lh() * lh() / (lh() + ms)), by = ly() + (lh() - bh) * (scroll / ms);
            R.rect(px() + W() - 9, by, 2, bh, R.alpha(Ui.textA(0x60), o));
        }

        float[] ab = addrBox(), gb = goBtn();
        Ui.textBox(ab[0], ab[1], ab[2], ab[3], addr, Lang.t("アドレスを入力 (例: mc.hypixel.net)"), typing, cursor, o);
        String t = target();
        boolean can = t != null && !same(t, cur);
        float go = can ? (Ui.within(mx, my, gb[0], gb[1], gb[2], gb[3]) ? 1 : 0) : 0;
        Ui.primaryButton(gb[0], gb[1], gb[2], gb[3], Lang.t("移動する"), go, can ? o : o * .4f);
    }

    // ------------------------------------------------------------------ input

    @Override
    protected void click(int mx, int my, int button) {
        if (button != 0) return;
        float[] cb = closeBtn(), ab = addrBox(), gb = goBtn();
        if (Ui.inside(mx, my, cb[0], cb[1], cb[2], cb[3])) { mc.displayGuiScreen(parent); return; }
        if (Ui.inside(mx, my, gb[0], gb[1], gb[2], gb[3])) { go(target()); return; }
        if (Ui.inside(mx, my, ab[0], ab[1], ab[2], ab[3])) {
            typing = true;
            cursor = Ui.cursorFromX(addr, ab[0], ab[2], cursor, mx);
            return;
        }
        typing = false;
        if (my < ly() || my >= ly() + lh()) return;
        String cur = current();
        for (int i = 0; i < servers.size(); i++) {
            float[] r = row(i);
            if (!Ui.inside(mx, my, r[0], r[1], r[2], r[3])) continue;
            if (same(servers.get(i).serverIP, cur)) return;   // already here
            long now = System.currentTimeMillis();
            if (picked == i && now - pickedAt < 3000) { go(servers.get(i).serverIP, servers.get(i)); return; }
            picked = i;
            pickedAt = now;
            return;
        }
    }

    @Override
    protected void scroll(int mx, int my, int amount) {
        scroll = Math.max(0, Math.min(maxScroll(), scroll + amount * 30));
    }

    @Override
    protected void key(char c, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            if (typing) typing = false;
            else mc.displayGuiScreen(parent);
            return;
        }
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) { go(target()); return; }
        if (!typing) {
            if (keyCode == Keyboard.KEY_DOWN || keyCode == Keyboard.KEY_UP) movePick(keyCode == Keyboard.KEY_DOWN ? 1 : -1);
            return;
        }
        if (GuiScreen.isKeyComboCtrlV(keyCode)) {
            String clip = GuiScreen.getClipboardString();
            if (clip != null) insert(clip.replaceAll("\\s+", ""));
            return;
        }
        if (keyCode == Keyboard.KEY_BACK) {
            if (cursor > 0) { addr = addr.substring(0, cursor - 1) + addr.substring(cursor); cursor--; picked = -1; }
        } else if (keyCode == Keyboard.KEY_DELETE) {
            if (cursor < addr.length()) { addr = addr.substring(0, cursor) + addr.substring(cursor + 1); picked = -1; }
        } else if (keyCode == Keyboard.KEY_LEFT) cursor = Math.max(0, cursor - 1);
        else if (keyCode == Keyboard.KEY_RIGHT) cursor = Math.min(addr.length(), cursor + 1);
        else if (keyCode == Keyboard.KEY_HOME) cursor = 0;
        else if (keyCode == Keyboard.KEY_END) cursor = addr.length();
        else if (c > ' ' && c < 127 && ChatAllowedCharacters.isAllowedCharacter(c)) insert(String.valueOf(c));
    }

    private void insert(String s) {
        StringBuilder ok = new StringBuilder();
        for (char ch : s.toCharArray()) if (ch > ' ' && ch < 127 && ChatAllowedCharacters.isAllowedCharacter(ch)) ok.append(ch);
        int room = ADDR_MAX - addr.length();
        String add = ok.length() > room ? ok.substring(0, Math.max(0, room)) : ok.toString();
        addr = addr.substring(0, cursor) + add + addr.substring(cursor);
        if (!add.isEmpty()) picked = -1;   // typing replaces the picked row
        cursor += add.length();
    }

    private void movePick(int d) {
        String cur = current();
        int i = picked;
        for (int n = 0; n < servers.size(); n++) {
            i = i < 0 ? (d > 0 ? 0 : servers.size() - 1) : (i + d + servers.size()) % servers.size();
            if (!same(servers.get(i).serverIP, cur)) { picked = i; pickedAt = 0; return; }
        }
    }

    // ------------------------------------------------------------------ connecting

    private void go(String ip) {
        if (ip == null) return;
        ServerData saved = null;
        if (!typing || addr.trim().isEmpty()) {
            if (picked >= 0 && picked < servers.size() && servers.get(picked).serverIP.equals(ip)) saved = servers.get(picked);
        }
        go(ip, saved);
    }

    private void go(String ip, ServerData saved) {
        if (ip == null || ip.trim().isEmpty() || same(ip, current())) { UiSound.playCancel(); return; }
        ServerData sd = saved != null ? saved : new ServerData(net.minecraft.client.resources.I18n.format("selectServer.defaultName"), ip.trim(), false);
        switchTo(mc, sd);
    }

    /** Leaves the world the way the Esc menu's own button does, then connects like the multiplayer list. */
    static void switchTo(net.minecraft.client.Minecraft mc, ServerData sd) {
        WorldClient w = mc.theWorld;
        if (w != null) {
            w.sendQuittingDisconnectingPacket();
            mc.loadWorld(null);
        }
        dev.fzkc.fzhud.feature.Utilities.connectingTo(sd);
        // the same way the multiplayer list (and Reconnect) connect, so Forge gets its say
        net.minecraftforge.fml.client.FMLClientHandler.instance().connectToServer(new GuiMultiplayer(new GuiMainMenu()), sd);
    }
}
