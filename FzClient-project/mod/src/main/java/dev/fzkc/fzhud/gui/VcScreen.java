package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.feature.LauncherLink;
import dev.fzkc.fzhud.feature.Vc;
import dev.fzkc.fzhud.render.Anim;
import dev.fzkc.fzhud.render.Icons;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.settings.GameSettings;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * FzClient VC: talk with other FzClient users in rooms (up to 8). The voice, the rooms and the server all live in
 * the launcher; this screen shows what the launcher last said ({@link Vc}) and sends the clicks back. Opened from
 * the title screen and the game menu, like Cosmetics. While it is open the launcher sends every change.
 *
 * Every control drawn in a frame leaves a hit box with what it does, and a click runs the one under the mouse:
 * the page changes shape with the state (off / no room / in a room), so the drawing is the only layout.
 */
public class VcScreen extends FzScreen {
    private final GuiScreen parent;
    private final Anim open = new Anim(0f, 12f);
    private final Map<String, Anim> anims = new HashMap<String, Anim>();
    /** Text boxes: found by NativeIme too (it looks for GuiTextField fields), so Japanese typing works here. */
    private final GuiTextField titleField, codeField;
    private boolean pub;
    private boolean opened, askedRooms;
    /** When the launcher was asked (a launcher from before VC never answers). */
    private long openedAt;
    private float scroll, contentH;
    private long copiedAt;

    private static final class Hit {
        final float x, y, w, h;
        final boolean inList;
        final Runnable run;
        Hit(float x, float y, float w, float h, boolean inList, Runnable run) {
            this.x = x; this.y = y; this.w = w; this.h = h; this.inList = inList; this.run = run;
        }
    }

    private final List<Hit> hits = new ArrayList<Hit>();
    /** The scrolled list's visible area (clicks outside it never reach its rows). */
    private float listTop, listBot;

    public VcScreen(GuiScreen parent) {
        this.parent = parent;
        titleField = new GuiTextField(0, net.minecraft.client.Minecraft.getMinecraft().fontRendererObj, 0, 0, 180, 16);
        titleField.setMaxStringLength(32);
        String name = net.minecraft.client.Minecraft.getMinecraft().getSession() != null
                ? net.minecraft.client.Minecraft.getMinecraft().getSession().getUsername() : "";
        titleField.setText(Lang.f("{0}の部屋", name));
        codeField = new GuiTextField(1, net.minecraft.client.Minecraft.getMinecraft().fontRendererObj, 0, 0, 120, 16);
        // room for a pasted line ("Code: ab12cd"): it is cleaned to the 6 letters/digits as it comes in
        codeField.setMaxStringLength(64);
    }

    @Override
    public void initGui() {
        super.initGui();
        Keyboard.enableRepeatEvents(true);
        if (!opened) {   // initGui comes again on every resize: tell the launcher once
            opened = true;
            openedAt = System.currentTimeMillis();
            LauncherLink.vcOpen();
        }
    }

    @Override
    public void onGuiClosed() {
        super.onGuiClosed();
        opened = false;   // shown again later (from the ESC menu, back from a sub screen): tell the launcher again
        LauncherLink.vcClose();
    }

    private float W() { return Ui.menuW(vw, 560); }
    private float H() { return Ui.menuH(vh, 330); }
    private float px() { return Ui.menuX(vw, W()); }
    private float py() { return (vh - H()) / 2f; }
    private float x0() { return px() + 16; }
    private float iw() { return W() - 32; }
    private float top() { return py() + 70; }
    private float bottom() { return py() + H() - 28; }
    private static final float LW = 190, ROW = 20;
    private float rx() { return x0() + LW + 16; }
    private float rw() { return iw() - LW - 16; }

    private Anim anim(String k) {
        Anim a = anims.get(k);
        if (a == null) anims.put(k, a = new Anim(0f, 14f));
        return a;
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void render(int mx, int my, float pt) {
        hits.clear();
        float o = open.update(1f);
        Ui.backdrop(vw, vh, o);
        Ui.panel(px(), py(), W(), H(), o);
        Vc.State s = LauncherLink.connected() ? Vc.state() : null;

        // header
        R.textScaled("Voice Chat", x0(), py() + 14, 1.6f, R.alpha(Ui.text, o));
        R.text(Lang.t("FzClient ユーザー同士で、部屋に入って話せます (最大 8 人)"), x0(), py() + 34, R.alpha(Ui.MUTED, o));
        float cw = R.width(Lang.t("閉じる")) + 18;
        float cbx = px() + W() - 12 - cw;
        button("close", cbx, py() + 12, cw, 18, "閉じる", false, mx, my, o, false, () -> mc.displayGuiScreen(parent));
        if (s != null && s.enabled && s.room == null) {
            // VC itself (not while in a room: next to Close, a slip would end the room for everyone) can be switched off here again (it stays a launcher setting)
            String l = Lang.t("VC オン");
            float tx = cbx - 12 - 24 - 6 - R.width(l);
            Ui.toggle(tx, py() + 15, anim("enabled").update(1f), o);
            R.text(l, tx + 30, py() + 17, R.alpha(Ui.text, o));
            hits.add(new Hit(tx, py() + 12, 30 + R.width(l), 18, false, () -> LauncherLink.vcEnable(false)));
        }
        R.rect(x0(), py() + 50, iw(), 1, R.alpha(Ui.LINE, o));

        // what the launcher is doing, or what went wrong
        if (s != null && !s.error.isEmpty()) {
            R.text(Ui.trim(Lang.t(s.error), iw() - 60), x0(), py() + 56, R.alpha(0xFFFF5A5A, o));
        }
        if (s != null && s.busy) {
            String b = Lang.t("処理中…");
            R.text(b, x0() + iw() - R.width(b), py() + 56, R.alpha(Ui.MUTED, o));
        }

        if (!LauncherLink.connected() || s == null) {   // no boxes shown: none focused (the IME goes off too)
            titleField.setFocused(false);
            codeField.setFocused(false);
        }
        if (!LauncherLink.connected()) {
            notice("ボイスチャットには FzClient ランチャーが必要です",
                    "FzClient ランチャーからゲームを起動すると、ここで部屋を作ったり参加したりできます", o);
        } else if (s == null && System.currentTimeMillis() - openedAt > 4000L) {
            // the mod updates itself, the launcher only when restarted: an old one does not know VC yet
            notice("ランチャーを更新してください",
                    "ランチャーの「再起動して更新」を押すか、ランチャーを開き直すと使えるようになります", o);
        } else if (s == null) {
            notice("ランチャーとやり取りしています…", "", o);
        } else if (!s.enabled) {
            titleField.setFocused(false);
            codeField.setFocused(false);
            off(mx, my, o);
        } else if (s.room == null) {
            lobby(s, mx, my, o);
        } else {
            // the boxes are not shown here: typing (and Enter) must not reach them
            titleField.setFocused(false);
            codeField.setFocused(false);
            room(s, mx, my, o);
        }

        // the IP note: the voice goes straight between the players, so they see each other's address
        R.rect(x0(), py() + H() - 24, iw(), 1, R.alpha(Ui.LINE, o));
        R.text(Ui.trim(Lang.t("直接つながるため、同じ部屋の人にはあなたの IP アドレスが伝わります"), iw()), x0(), py() + H() - 17, R.alpha(Ui.MUTED, o));

        Decoration.corner(vw, vh, o);
    }

    /** A message in the middle of the page (no launcher, or no state yet). */
    private void notice(String title, String body, float o) {
        float cx = px() + W() / 2f, y = top() + 30;
        Icons.draw("discordvc", cx - 12, y, 24, R.alpha(Ui.accent, o));
        R.textCentered(Lang.t(title), cx, y + 34, R.alpha(Ui.text, o));
        if (!body.isEmpty()) R.textCentered(Ui.trim(Lang.t(body), iw()), cx, y + 48, R.alpha(Ui.MUTED, o));
    }

    /** VC is off (it starts off): what it is and the switch to turn it on. */
    private void off(int mx, int my, float o) {
        float cx = px() + W() / 2f, y = top() + 14;
        Icons.draw("discordvc", cx - 12, y, 24, R.alpha(Ui.accent, o));
        R.textCentered(Lang.t("ボイスチャットはオフです (初期設定ではオフ)"), cx, y + 34, R.alpha(Ui.text, o));
        R.textCentered(Ui.trim(Lang.t("部屋を作るか、コードや公開されている部屋の一覧から参加して話せます"), iw()), cx, y + 50, R.alpha(Ui.MUTED, o));
        R.textCentered(Ui.trim(Lang.t("声はランチャーが送ります。マイクとスピーカーはランチャーの VC ページで選べます"), iw()), cx, y + 62, R.alpha(Ui.MUTED, o));
        String l = Lang.t("ボイスチャットをオンにする");
        float bw = R.width(l) + 30;
        button("enable", cx - bw / 2f, y + 84, bw, 20, l, true, mx, my, o, false, () -> LauncherLink.vcEnable(true));
    }

    // ------------------------------------------------------------------ not in a room

    private void lobby(Vc.State s, int mx, int my, float o) {
        float x = x0(), y = top();
        // create
        section("部屋を作る", x, y, LW, o);
        y += 13;
        field(titleField, "部屋の名前", x, y, LW, o);
        y += 21;
        float t = anim("pub").update(pub ? 1 : 0);
        Ui.toggle(x, y, t, o);
        R.text(Lang.t("公開する (一覧に表示)"), x + 30, y + 2, R.alpha(Ui.text, o));
        hits.add(new Hit(x, y - 2, LW, 16, false, () -> pub = !pub));
        y += 17;
        button("create", x, y, LW, 18, "作成", true, mx, my, o, false, this::create);
        y += 30;

        // join by code
        section("コードで参加", x, y, LW, o);
        y += 13;
        field(codeField, "6 文字のコード", x, y, LW - 60, o);
        button("join", x + LW - 56, y - 1, 56, 18, "参加", true, mx, my, o, false, this::join);
        y += 30;

        // my request to a public room
        if (s.request != null) {
            section("参加申請", x, y, LW, o);
            y += 13;
            R.text(Ui.trim(s.request.title, LW), x, y, R.alpha(Ui.text, o));
            y += 12;
            if (s.request.denied()) {
                R.text(Lang.t("拒否されました"), x, y + 4, R.alpha(0xFFFF5A5A, o));
                button("reqok", x + LW - 56, y, 56, 16, "OK", false, mx, my, o, false, LauncherLink::vcCancel);
            } else {
                R.text(Lang.t("待機中…"), x, y + 4, R.alpha(0xFFFFC857, o));
                button("reqcancel", x + LW - 70, y, 70, 16, "取り消す", false, mx, my, o, false, LauncherLink::vcCancel);
            }
        }

        // public rooms
        float rx = rx(), rw = rw();
        section("公開されている部屋", rx, top(), rw - 50, o);
        button("refresh", rx + rw - 44, top() - 4, 44, 14, "更新", false, mx, my, o, false, LauncherLink::vcRooms);
        if (s.rooms == null && !askedRooms) {   // the list is only fetched when asked for
            askedRooms = true;
            LauncherLink.vcRooms();
        }
        beginList(top() + 14);
        float ly = listTop - scroll;
        if (s.rooms == null) {
            R.text(Lang.t("読み込み中…"), rx, ly + 4, R.alpha(Ui.MUTED, o));
            ly += ROW;
        } else if (s.rooms.isEmpty()) {
            R.text(Lang.t("公開されている部屋はまだありません"), rx, ly + 4, R.alpha(Ui.MUTED, o));
            ly += ROW;
        }
        for (int i = 0; s.rooms != null && i < s.rooms.size(); i++) {
            final Vc.Listed r = s.rooms.get(i);
            float h = 26;
            if (ly + h > listTop && ly < listBot) {
                R.rounded(rx, ly, rw, h - 3, Ui.rad(4f), R.alpha(0x22FFFFFF, o));
                float bw = 64;
                R.text(Ui.trim(r.title, rw - bw - 50), rx + 6, ly + 3, R.alpha(Ui.text, o));
                R.text(Ui.trim(r.owner, rw - bw - 50), rx + 6, ly + 13, R.alpha(Ui.MUTED, o));
                String n = r.count + "/" + Vc.MAX_MEMBERS;
                R.text(n, rx + rw - bw - 10 - R.width(n), ly + 8, R.alpha(r.count >= Vc.MAX_MEMBERS ? 0xFFFF5A5A : Ui.MUTED, o));
                boolean mine = s.request != null && r.id.equals(s.request.room) && !s.request.denied();
                if (mine) R.text(Lang.t("申請中"), rx + rw - bw - 2, ly + 8, R.alpha(0xFFFFC857, o));
                else button("req" + r.id, rx + rw - bw - 4, ly + 3, bw, 16, "参加申請", false, mx, my, o, true, () -> LauncherLink.vcRequest(r.id));
            }
            ly += h;
        }
        endList(ly + scroll - listTop);
    }

    private void create() {
        String title = titleField.getText().trim();
        if (title.isEmpty()) return;
        LauncherLink.vcCreate(title, pub);
    }

    private void join() {
        String code = codeField.getText().trim();
        if (code.length() != 6) return;
        LauncherLink.vcJoin(code);
    }

    // ------------------------------------------------------------------ in a room

    private void room(Vc.State s, int mx, int my, float o) {
        final Vc.Room room = s.room;
        boolean owner = s.owner();
        float x = x0(), y = top();
        R.textScaled(Ui.trim(room.title, LW / 1.3f), x, y, 1.3f, R.alpha(Ui.text, o));
        y += 14;
        R.text(Ui.trim(Lang.t(room.pub ? "公開" : "非公開") + " · HOST: " + room.owner.name, LW), x, y, R.alpha(Ui.MUTED, o));
        y += 16;

        // the code: anyone who has it comes straight in, so it is what you share
        section("招待コード", x, y, LW, o);
        y += 13;
        float codeW = R.measure(room.code) * 1.8f;
        boolean overCode = Ui.within(mx, my, x, y, Math.max(codeW, 60), 16);
        R.textScaled(room.code, x, y, 1.8f, R.alpha(overCode ? R.lerpColor(Ui.accent, 0xFFFFFFFF, 0.3f) : Ui.accent, o));
        hits.add(new Hit(x, y, Math.max(codeW, 60), 16, false, () -> {
            GuiScreen.setClipboardString(room.code);
            copiedAt = System.currentTimeMillis();
        }));
        boolean copied = System.currentTimeMillis() - copiedAt < 1500L;
        R.text(Lang.t(copied ? "コピーしました" : "クリックでコピー"), x + Math.max(codeW, 60) + 8, y + 4,
                R.alpha(copied ? 0xFF3BD16F : Ui.MUTED, o));
        y += 19;
        R.text(Ui.trim(Lang.t("このコードを知っている人はすぐ入れます"), LW), x, y, R.alpha(Ui.MUTED, o));
        y += 18;

        // how I talk, and my microphone
        String key = keyName(LauncherLink.KEY_PTT.getKeyCode());
        String mode = "voice".equals(s.mode) ? Lang.t("声で自動")
                : "toggle".equals(s.mode) ? Lang.f("切り替え ({0})", key) + " · " + (s.talkOn ? "ON" : "OFF")
                : Lang.f("押して話す ({0})", key);
        R.text(Ui.trim(Lang.t("話し方") + ": " + mode, LW), x, y, R.alpha(Ui.text, o));
        y += 14;
        // my microphone: a mic button, red with a slash while muted (as in Discord)
        final boolean muted = s.muted;
        micButton("mute", x, y - 1, 18, muted, mx, my, o, false, () -> LauncherLink.vcMute(!muted));
        R.text(Lang.t(muted ? "マイクはミュート中" : "マイクをミュート"), x + 24, y + 4, R.alpha(muted ? FzVcHudRed() : Ui.text, o));
        hits.add(new Hit(x + 18, y - 2, LW - 18, 18, false, () -> LauncherLink.vcMute(!muted)));
        y += 22;
        button("leave", x, y, LW, 18, owner ? "部屋を閉じる" : "部屋を出る", false, mx, my, o, false, LauncherLink::vcLeave);
        y += 22;
        if (owner) R.text(Ui.trim(Lang.t("オーナーが出ると部屋は閉じます"), LW), x, y, R.alpha(Ui.MUTED, o));

        // members, then the requests waiting for the owner
        float rx = rx(), rw = rw();
        section(Lang.t("メンバー") + " " + room.members.size() + "/" + Vc.MAX_MEMBERS, rx, top(), rw, o);
        beginList(top() + 14);
        float ly = listTop - scroll;
        String me = s.me != null ? s.me.uuid : "";
        for (final Vc.Person p : room.members) {
            if (ly + ROW > listTop && ly < listBot) member(s, p, me, owner, rx, ly, rw, mx, my, o);
            ly += ROW;
        }
        if (owner && !s.requests.isEmpty()) {
            ly += 6;
            if (ly + 13 > listTop && ly < listBot) section(Lang.t("参加申請") + " " + s.requests.size(), rx, ly, rw, o);
            ly += 14;
            for (final Vc.Person p : s.requests) {
                if (ly + ROW > listTop && ly < listBot) {
                    R.rounded(rx, ly, rw, ROW - 3, Ui.rad(4f), R.alpha(0x22FFC857, o));
                    R.text(Ui.trim(p.name, rw - 120), rx + 6, ly + 5, R.alpha(Ui.text, o));
                    button("deny" + p.uuid, rx + rw - 50, ly + 1.5f, 46, 14, "拒否", false, mx, my, o, true, () -> LauncherLink.vcAnswer(p.uuid, false));
                    button("ok" + p.uuid, rx + rw - 100, ly + 1.5f, 46, 14, "承諾", true, mx, my, o, true, () -> LauncherLink.vcAnswer(p.uuid, true));
                }
                ly += ROW;
            }
        }
        endList(ly + scroll - listTop);
    }

    /** One member: talking dot, name, connection, and (for the others) my mute / volume, and kick for the owner. */
    private void member(Vc.State s, final Vc.Person p, String me, boolean owner, float x, float y, float w, int mx, int my, float o) {
        boolean self = !me.isEmpty() && p.uuid.equals(me);
        boolean talking = s.talking.contains(p.uuid);
        final Vc.Peer peer = s.peer(p.uuid);
        R.rounded(x, y, w, ROW - 3, Ui.rad(4f), R.alpha(talking ? 0x2A3BD16F : 0x22FFFFFF, o));
        R.rounded(x + 5, y + 6, 5, 5, 2.5f, R.alpha(talking ? 0xFF3BD16F : 0x60FFFFFF, o));

        // the controls first (right to left), the name gets what is left
        float cx = x + w - 4;
        if (!self) {
            if (owner) {
                cx -= 38;
                button("kick" + p.uuid, cx, y + 1.5f, 38, 14, "キック", false, mx, my, o, true, () -> LauncherLink.vcKick(p.uuid));
                cx -= 6;
            }
            cx -= 14;
            button("vu" + p.uuid, cx, y + 1.5f, 14, 14, "+", false, mx, my, o, true,
                    () -> LauncherLink.vcPeerVolume(p.uuid, Math.min(200, peer.volume + 10)));
            String v = peer.volume + "%";
            cx -= 32;
            R.textCentered(v, cx + 16, y + 5, R.alpha(peer.mute ? Ui.MUTED : Ui.text, o));
            cx -= 14;
            button("vd" + p.uuid, cx, y + 1.5f, 14, 14, "-", false, mx, my, o, true,
                    () -> LauncherLink.vcPeerVolume(p.uuid, Math.max(0, peer.volume - 10)));
            cx -= 4;
            cx -= 14;
            micButton("pm" + p.uuid, cx, y + 1.5f, 14, peer.mute, mx, my, o, true, () -> LauncherLink.vcPeerMute(p.uuid, !peer.mute));
            cx -= 6;
        }

        String tag;
        int tagColor = Ui.MUTED;
        if (self) {
            tag = Lang.t("あなた");
        } else if ("connected".equals(peer.state)) {
            tag = "";
        } else if ("failed".equals(peer.state)) {
            tag = Lang.t("つながりません");
            tagColor = 0xFFFF5A5A;
        } else {
            tag = Lang.t("接続中…");
            tagColor = 0xFFFFC857;
        }
        if (p.uuid.equals(s.room.owner.uuid)) tag = "HOST" + (tag.isEmpty() ? "" : " · " + tag);
        float nameX = x + 15, space = cx - nameX;
        float tagW = tag.isEmpty() ? 0 : Math.min(R.width(tag), space * 0.5f);
        String name = Ui.trim(p.name, space - tagW - 6);
        R.text(name, nameX, y + 5, R.alpha(talking ? 0xFFFFFFFF : Ui.text, o));
        float after = nameX + R.width(name) + 4;
        // muted (me, or someone I silenced): the red mic with a slash right after the name
        if (self ? s.muted : peer.mute) {
            dev.fzkc.fzhud.render.Icons.draw("mic_off", after, y + 3, 10, R.alpha(FzVcHudRed(), o));
            after += 12;
        }
        if (!tag.isEmpty()) R.text(Ui.trim(tag, tagW + 1), after + 2, y + 5, R.alpha(tagColor, o));
    }

    /** Discord's red for "muted". */
    private static int FzVcHudRed() { return 0xFFED4245; }

    /** A square button with a microphone: red with a slash when muted. */
    private void micButton(String key, float x, float y, float size, boolean muted, int mx, int my, float o, boolean inList, Runnable run) {
        boolean over = Ui.within(mx, my, x, y, size, size) && (!inList || my >= listTop && my < listBot);
        float hv = anim(key).update(over ? 1 : 0);
        Ui.button(x, y, size, size, "", hv, o);
        float pad = size * 0.18f;
        dev.fzkc.fzhud.render.Icons.draw(muted ? "mic_off" : "mic", x + pad, y + pad, size - pad * 2,
                R.alpha(muted ? FzVcHudRed() : Ui.text, o));
        hits.add(new Hit(x, y, size, size, inList, run));
    }

    private static String keyName(int code) {
        return code == 0 ? Lang.t("キーなし") : GameSettings.getKeyDisplayString(code);
    }

    // ------------------------------------------------------------------ pieces

    /** A small accent title with a line after it. */
    private static void section(String title, float x, float y, float w, float o) {
        String t = Lang.t(title);
        R.text(t, x, y, R.alpha(Ui.accent, o));
        float lx = x + R.width(t) + 6;
        if (x + w > lx) R.rect(lx, y + 4, x + w - lx, 1, R.alpha(Ui.LINE, o));
    }

    private void button(String key, float x, float y, float w, float h, String label, boolean primary,
                        int mx, int my, float o, boolean inList, Runnable run) {
        boolean over = Ui.within(mx, my, x, y, w, h) && (!inList || my >= listTop && my < listBot);
        float hv = anim(key).update(over ? 1 : 0);
        if (primary) Ui.primaryButton(x, y, w, h, Lang.t(label), hv, o);
        else Ui.button(x, y, w, h, Lang.t(label), hv, o);
        hits.add(new Hit(x, y, w, h, inList, run));
    }

    private void field(final GuiTextField f, String hint, final float x, final float y, final float w, float o) {
        Ui.textBox(x, y, w, 16, f.getText(), Lang.t(hint), f.isFocused(), f.getCursorPosition(), o);
        hits.add(new Hit(x, y, w, 16, false, () -> {
            f.setFocused(true);
            f.setCursorPosition(Ui.cursorFromX(f.getText(), x, w, f.getCursorPosition(), lastClickX));
        }));
    }

    /** The scrolled list on the right: clipped to the space above the footer. */
    private void beginList(float y) {
        listTop = y;
        listBot = bottom();
        Ui.scissor(rx(), listTop, rw(), listBot - listTop);
    }

    private void endList(float h) {
        Ui.endScissor();
        contentH = h;
        float max = Math.max(0, contentH - (listBot - listTop));
        if (scroll > max) scroll = max;
        if (max > 0) {   // a thin bar shows there is more
            float vh = listBot - listTop, bh = Math.max(12, vh * vh / contentH);
            float by = listTop + (vh - bh) * (scroll / max);
            R.rounded(rx() + rw() + 3, by, 2, bh, 1f, R.alpha(Ui.accentA(0x90), open.value));
        }
    }

    // ------------------------------------------------------------------ input

    private int lastClickX;

    @Override
    protected void click(int mx, int my, int button) {
        if (button != 0) return;
        lastClickX = mx;
        titleField.setFocused(false);
        codeField.setFocused(false);
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (h.inList && (my < listTop || my >= listBot)) continue;
            if (Ui.inside(mx, my, h.x, h.y, h.w, h.h)) {
                h.run.run();
                return;
            }
        }
    }

    @Override
    protected void scroll(int mx, int my, int amount) {
        if (Ui.within(mx, my, rx(), listTop, rw() + 8, listBot - listTop)) {
            scroll = Math.max(0, scroll + amount * ROW);   // the top end is clamped while drawing
        }
    }

    @Override
    protected void key(char c, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(parent);
            return;
        }
        boolean enter = keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER;
        // the boxes are only on the room list (VC on, not in a room): the state may have changed since the last frame
        Vc.State s = LauncherLink.connected() ? Vc.state() : null;
        if (s == null || !s.enabled || s.room != null) {
            titleField.setFocused(false);
            codeField.setFocused(false);
            return;
        }
        if (titleField.isFocused()) {
            if (enter) create();
            else titleField.textboxKeyTyped(c, keyCode);
        } else if (codeField.isFocused()) {
            if (enter) {
                join();
                return;
            }
            codeField.textboxKeyTyped(c, keyCode);
            // codes are capital letters and digits: typed small, pasted with spaces, it still works
            String t = codeField.getText(), u = t.toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]", "");
            if (u.startsWith("CODE") && u.length() > 6) u = u.substring(4);   // "Code: AB12CD" pasted whole
            if (u.length() > 6) u = u.substring(0, 6);
            if (!u.equals(t)) {
                int cur = Math.min(u.length(), codeField.getCursorPosition());
                codeField.setText(u);
                codeField.setCursorPosition(cur);
            }
        }
    }
}
