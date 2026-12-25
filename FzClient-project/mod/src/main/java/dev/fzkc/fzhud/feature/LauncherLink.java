package dev.fzkc.fzhud.feature;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.Config;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.config.BoolSetting;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.util.FrameStats;
import dev.fzkc.fzhud.util.Lang;
import dev.fzkc.fzhud.util.Tracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.Display;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The connection to the launcher, which now draws the overlay (Alt+X) in a window of its own over the game and
 * records the game itself. Nothing of that depends on the server or the screen the game shows any more.
 *
 * The launcher listens on 127.0.0.1 and passes -Dfzclient.link=port:token. This side tells it:
 *  - the keys: Alt+X (overlay), record, save the last seconds (they only reach us while the game has the focus)
 *  - whether the game has the focus
 *  - while the overlay is open: the numbers (FPS, 1% low, frame times, CPU, memory, ping...) and the quick switches
 *  - FzClient VC: the clicks in the VC screen and push to talk (the launcher does the voice and sends its state, {@link Vc})
 * and it can switch those and show a line in the chat ("saved"). One JSON object per line both ways.
 */
public final class LauncherLink {
    private LauncherLink() {}

    /** Alt and this key open the overlay (the names stay those of the old keys, so changed keys are kept). */
    public static final KeyBinding KEY_OVERLAY = new KeyBinding("オーバーレイ（Alt と一緒に押す）", Keyboard.KEY_X, "FzClient");
    public static final KeyBinding KEY_RECORD = new KeyBinding("録画 開始 / 停止", 0, "FzClient");
    public static final KeyBinding KEY_SAVE = new KeyBinding("録画 直前を保存", 0, "FzClient");
    /** FzClient VC: held = the launcher sends my voice (when VC talks by key; it decides that itself). */
    public static final KeyBinding KEY_PTT = new KeyBinding("VC 押して話す", Keyboard.KEY_V, "FzClient");

    private static final String ADDRESS = dev.fzkc.fzhud.boot.LaunchGuard.launchValue("link");
    private static final LinkedBlockingQueue<String> out = new LinkedBlockingQueue<>(256);
    private static volatile boolean connected;
    /** The overlay is open: send the numbers, and don't let the game pause because it lost the focus. */
    private static volatile boolean watching;
    private static boolean pauseSetting, pauseSaved;
    private static boolean lastActive, lastFs, lastExcl;
    /** The push-to-talk state the launcher was last told. */
    private static boolean pttSent;
    private static int ticks;
    private static boolean started;

    public static boolean connected() { return connected; }

    public static boolean watching() { return watching; }

    /**
     * The launcher's HUD over the game ({"t":"hud"}). The game draws no VC list of its own any more: Discord VC and
     * FzClient VC are only the launcher's widgets. What matters here:
     *  - dvcWant: the launcher shows the Discord VC widget, so the game reads Discord's voice state for it (only then
     *    is the connection to the Discord app opened, see {@link #wantsDvc()}). A launcher from before that field
     *    (2.0.3) only says "dvc", true by default: taken only when the old Discord VC HUD was switched on.
     *  - toast: the launcher shows the recording notices (else they come to the chat).
     * All false until the launcher says otherwise, and again when the connection ends.
     */
    private static volatile boolean dvcWant, hudToast;
    /** The Discord VC state goes out again (after connecting, after "hud"). */
    private static volatile boolean dvcForce;
    /** The last Discord VC state sent (its hash) and when it was last looked at. */
    private static long dvcSent, dvcCheckedAt, dvcAskedAt;

    /** The launcher wants the Discord VC state (its widget is on): the only reason to talk to the Discord app. */
    public static boolean wantsDvc() { return dvcWant && connected; }

    /** The launcher is there and says its Discord VC widget is off now (switching it off and on retries a halted login). */
    public static boolean dvcSwitchedOff() { return connected && !dvcWant; }

    /** The old Discord VC HUD was switched on in the config of before 2.0.4 (kept while the launcher has not taken it). */
    private static boolean legacyDvcOn() {
        try {
            JsonObject l = legacy;
            return l != null && l.has("dvc") && l.get("dvc").isJsonObject() && l.getAsJsonObject("dvc").has("on")
                    && l.getAsJsonObject("dvc").get("on").getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    /** The launcher shows the recording notices itself now. */
    public static boolean drawsToasts() { return hudToast && connected; }

    /**
     * The Discord VC HUD's options and the two VC HUDs' on / off from a config of before 2.0.4, when the game drew
     * them ({"dvc":{"on","opts"},"vc":{"on"}}), or null. Sent to the launcher once ({"t":"legacy"}), which takes them
     * as its own if it has none yet; kept in the config until the launcher said it has them ({"t":"legacy","done"}).
     */
    private static volatile JsonObject legacy;
    private static volatile boolean legacySent;

    public static void setLegacy(JsonObject o) { legacy = o; }

    public static JsonObject legacy() { return legacy; }

    /** Dev check only: the address of a made-up launcher (port:token), used from the next attempt on. */
    private static volatile String devAddress;

    /** Dev check only (-Dfzclient.uitest): connect to a fake launcher inside the test instead. */
    public static void devConnect(String address) {
        if (dev.fzkc.fzhud.util.DevTest.MODE == null) return;
        devAddress = address;
        if (!running) {
            started = true;
            Thread t = new Thread(LauncherLink::run, "FzClient-Launcher");
            t.setDaemon(true);
            t.start();
        }
    }

    private static volatile boolean running;

    /** Started once from the mod's init. */
    public static void start() {
        if (started || ADDRESS.isEmpty()) return;
        started = true;
        Thread t = new Thread(LauncherLink::run, "FzClient-Launcher");
        t.setDaemon(true);
        t.start();
    }

    private static void run() {
        running = true;
        try {
            loop();
        } finally {
            running = false;
        }
    }

    private static void loop() {
        for (int attempt = 0; attempt < 30; attempt++) {
            String address = devAddress != null ? devAddress : ADDRESS;
            String[] a = address.split(":", 2);
            int port;
            try { port = Integer.parseInt(a[0]); } catch (Exception e) { return; }
            String token = a.length > 1 ? a[1] : "";
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", port), 2000);
                s.setTcpNoDelay(true);
                OutputStream os = s.getOutputStream();
                JsonObject hello = new JsonObject();
                hello.addProperty("t", "hello");
                hello.addProperty("token", token);
                // 2: draws no VC HUD itself, reads Discord only when asked ("dvcWant"); 1 (2.0.3) hid them on "hud"
                hello.addProperty("hud", 2);
                os.write((hello + "\n").getBytes(StandardCharsets.UTF_8));
                os.flush();
                out.clear();   // before connected: a dvc the game thread offers from now on must stay
                attempt = 0;
                dvcForce = true;   // the Discord VC state once after connecting
                connected = true;
                send(state());
                legacySent = false;
                sendLegacy();
                Thread writer = new Thread(() -> {
                    try {
                        while (!s.isClosed()) {
                            String line = out.poll(1, TimeUnit.SECONDS);
                            if (line == null) continue;
                            os.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                            os.flush();
                        }
                    } catch (Exception ignored) { }
                    try { s.close(); } catch (Exception ignored) { }
                }, "FzClient-LauncherOut");
                writer.setDaemon(true);
                writer.start();
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while ((line = in.readLine()) != null) {
                    final String l = line;
                    Minecraft.getMinecraft().addScheduledTask(() -> receive(l));
                }
            } catch (Exception ignored) {
            } finally {
                connected = false;
                watching = false;
                dvcWant = false;   // the launcher is gone: nobody shows Discord VC (DiscordVoice lets go of Discord)
                hudToast = false;
                Minecraft.getMinecraft().addScheduledTask(() -> {
                    restorePause();
                    Vc.clear();
                    pttSent = false;   // a new connection starts with the key up
                });
            }
            try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
        }
    }

    private static void send(JsonObject o) {
        if (connected) out.offer(o.toString());
    }

    private static JsonObject msg(String type) {
        JsonObject o = new JsonObject();
        o.addProperty("t", type);
        return o;
    }

    private static JsonObject state() {
        JsonObject o = msg("state");
        o.addProperty("active", Display.isActive());
        o.addProperty("fs", Minecraft.getMinecraft().isFullScreen());
        // real (exclusive) fullscreen only: FzClient's borderless fullscreen is a window, the launcher can draw over it
        o.addProperty("excl", Display.isFullscreen());
        return o;
    }

    // ---------------------------------------------------------------- from the launcher

    private static void receive(String line) {
        JsonObject o;
        try { o = new JsonParser().parse(line).getAsJsonObject(); } catch (Exception e) { return; }
        String t = o.has("t") ? o.get("t").getAsString() : "";
        Minecraft mc = Minecraft.getMinecraft();
        switch (t) {
            case "watch":
                watching = o.get("on").getAsBoolean();
                if (watching) {
                    // the overlay window takes the focus: no pause menu for that
                    if (!pauseSaved) { pauseSetting = mc.gameSettings.pauseOnLostFocus; pauseSaved = true; }
                    mc.gameSettings.pauseOnLostFocus = false;
                    send(stats());
                } else {
                    restorePause();
                }
                break;
            case "set": {
                int i = o.get("i").getAsInt();
                if (i >= 0 && i < SWITCHES.length) {
                    SWITCHES[i].set(o.get("on").getAsBoolean());
                    Config.save();
                    send(stats());
                }
                break;
            }
            case "bind": {
                // a key chosen in the overlay: the same key binding as in Controls (saved in options.txt), and the
                // Ctrl / Shift / Alt that go with it (FzClient's settings)
                String id = o.get("k").getAsString();
                KeyBinding kb = binding(id);
                int code = o.get("code").getAsInt();
                if (kb != null && code >= -100 && code < 256) {
                    mc.gameSettings.setOptionKeyBinding(kb, code);
                    KeyBinding.resetKeyBindingArrayAndHash();
                    int m = o.has("mods") ? o.get("mods").getAsInt() & 7 : modsOf(id).get();
                    // the overlay without Ctrl or Alt would open while typing: it keeps Alt then
                    if ("overlay".equals(id) && (m & 5) == 0) m |= 4;
                    modsOf(id).index = code == 0 ? modsOf(id).def : m;
                    Config.save();
                    send(stats());
                }
                break;
            }
            case "hud":      // what the launcher shows from now on
                // a launcher of 2.0.3 has no dvcWant and says dvc:true by default: taken only for someone who had the
                // old Discord VC HUD switched on (it started off), so nobody else gets a Discord login unasked
                dvcWant = o.has("dvcWant") ? bool(o, "dvcWant") : bool(o, "dvc") && legacyDvcOn();
                hudToast = bool(o, "toast");
                dvcForce = true;
                break;
            case "legacy":   // the launcher has the old HUD settings now (or its own ones): no need to keep them
                if (bool(o, "done") && legacy != null) {
                    legacy = null;
                    Config.save();
                }
                break;
            case "menu":
                mc.displayGuiScreen(new dev.fzkc.fzhud.gui.ModsScreen(mc.currentScreen));
                break;
            case "vc":       // FzClient VC: the whole state (the VC screen and the HUD show it)
                Vc.receive(o);
                break;
            case "recent":   // the newest screenshots / clips (the title menu)
                dev.fzkc.fzhud.util.RecentShots.fromLauncher(o);
                break;
            case "chat":
                if (mc.thePlayer != null) chat(mc, o);
                else if (bool(o, "keep")) keptChat = o;   // a notice said only once: shown when a world is loaded
                break;
            default:
        }
    }

    /** A chat line from the launcher marked "keep" that came while no world was loaded (only the newest). */
    private static JsonObject keptChat;

    private static void chat(Minecraft mc, JsonObject o) {
        try {
            boolean bad = o.has("error") && o.get("error").getAsBoolean();
            mc.thePlayer.addChatMessage(new ChatComponentText(EnumChatFormatting.AQUA + "[FzClient] "
                    + (bad ? EnumChatFormatting.RED : EnumChatFormatting.YELLOW) + Lang.t(o.get("text").getAsString())
                    + (o.has("arg") ? o.get("arg").getAsString() : "")));
        } catch (Exception ignored) { }
    }

    private static void restorePause() {
        if (!pauseSaved) return;
        pauseSaved = false;
        Minecraft.getMinecraft().gameSettings.pauseOnLostFocus = pauseSetting;
    }

    // ---------------------------------------------------------------- every client tick / frame

    /** Client tick: the numbers 4 times a second while the overlay is open (the keys: {@link #gameKey}). */
    public static void tick(Minecraft mc) {
        // the key bindings only hold the keys (Controls, options.txt); presses are matched with their Ctrl / Shift /
        // Alt in gameKey, so nothing piles up here
        while (KEY_OVERLAY.isPressed()) { }
        while (KEY_RECORD.isPressed()) { }
        while (KEY_SAVE.isPressed()) { }
        while (KEY_PTT.isPressed()) { }
        ptt(mc);
        if (keptChat != null && mc.thePlayer != null) {
            JsonObject k = keptChat;
            keptChat = null;
            chat(mc, k);
        }
        if (watching && ++ticks % 5 == 0) send(stats());
    }

    /** Every frame: the focus (the launcher listens for its keys only while the game has it). */
    public static void frame() {
        boolean active = Display.isActive(), fs = Minecraft.getMinecraft().isFullScreen(), excl = Display.isFullscreen();
        if (active != lastActive || fs != lastFs || excl != lastExcl) {
            lastActive = active;
            lastFs = fs;
            lastExcl = excl;
            send(state());
        }
        dvc();
        // push to talk also every frame: at 20 ticks a second the first word could be cut by up to 50 ms
        ptt(Minecraft.getMinecraft());
        if (watching) FrameStats.sampleCpu();
    }

    /** The old HUD settings to the launcher, once per connection while they are kept. */
    private static void sendLegacy() {
        JsonObject l = legacy;
        if (l == null || legacySent) return;
        legacySent = true;
        JsonObject o = msg("legacy");
        for (java.util.Map.Entry<String, com.google.gson.JsonElement> e : l.entrySet()) o.add(e.getKey(), e.getValue());
        send(o);
    }

    /**
     * The Discord VC state for the launcher's widget: looked at no more than every 50 ms, and built and sent only
     * when its hash changed (or after connecting / "hud"). Only names, pictures and voice states go out: never a
     * Discord login. The launcher filters and lays it out with its own options.
     */
    private static void dvc() {
        if (!connected) return;
        long now = System.nanoTime();
        if (now - dvcCheckedAt < 50_000_000L) return;
        dvcCheckedAt = now;
        boolean on = dvcOn();
        // the server profile pictures: asked for once a second (the ask has its own 3 s throttle), so a throttled or
        // failed ask is tried again without a state change
        if (on && now - dvcAskedAt >= 1_000_000_000L) {
            dvcAskedAt = now;
            dev.fzkc.fzhud.integration.DiscordVoice.askGuildAvatars();
        }
        long h = on ? dev.fzkc.fzhud.integration.DiscordVoice.stateHash() * 31 + 5 : 7;
        if (legacy != null) h = h * 31 + 1;
        if (!dvcForce && h == dvcSent) return;
        dvcForce = false;
        dvcSent = h;
        send(dvcMessage(on));
    }

    /** The launcher wants Discord VC and a voice channel is joined. */
    private static boolean dvcOn() {
        return wantsDvc() && dev.fzkc.fzhud.integration.DiscordVoice.connected()
                && dev.fzkc.fzhud.integration.DiscordVoice.channel() != null;
    }

    /**
     * {"t":"dvc","on","channel","me","members":[...] (at most 25, unfiltered)}. While old HUD settings are kept, also
     * their "opts" (a launcher of 2.0.3 lays the list out with them; a newer one takes them once, see "legacy").
     */
    static JsonObject dvcMessage(boolean on) {
        JsonObject o = msg("dvc");
        o.addProperty("on", on);
        String channel = on ? dev.fzkc.fzhud.integration.DiscordVoice.channel() : null;
        String me = on ? dev.fzkc.fzhud.integration.DiscordVoice.selfId() : "";
        o.addProperty("channel", channel == null ? "" : channel);
        o.addProperty("me", me == null ? "" : me);
        JsonArray members = new JsonArray();
        JsonObject l = legacy;
        JsonObject lo = l != null && l.has("dvc") && l.get("dvc").isJsonObject() && l.getAsJsonObject("dvc").has("opts")
                && l.getAsJsonObject("dvc").get("opts").isJsonObject() ? l.getAsJsonObject("dvc").getAsJsonObject("opts") : null;
        if (on) {
            // LIVE / the camera: the launcher's options say whether they are shown (a 2.0.3 launcher: the old ones)
            boolean liveOn = lo == null || !lo.has("live") || bool(lo, "live"), camOn = lo == null || !lo.has("camera") || bool(lo, "camera");
            boolean selfLive = dev.fzkc.fzhud.integration.DiscordVoice.selfScreen();
            boolean selfCam = dev.fzkc.fzhud.integration.DiscordVoice.selfVideo();
            for (dev.fzkc.fzhud.integration.DiscordVoice.Member m : dev.fzkc.fzhud.integration.DiscordVoice.snapshot()) {
                if (members.size() >= 25) break;
                boolean self = me != null && !me.isEmpty() && me.equals(m.id);
                JsonObject j = new JsonObject();
                j.addProperty("id", m.id);
                j.addProperty("name", m.name == null ? "" : m.name);
                j.addProperty("avatar", dev.fzkc.fzhud.integration.DiscordVoice.avatarUrl(m));
                j.addProperty("talking", m.speaking);
                j.addProperty("mute", m.mute);
                j.addProperty("deaf", m.deaf);
                // known for oneself only (Discord tells nothing like it about the others)
                j.addProperty("live", liveOn && (m.stream || self && selfLive));
                j.addProperty("camera", camOn && (m.video || self && selfCam));
                members.add(j);
            }
        }
        o.add("members", members);
        if (lo != null) o.add("opts", lo);
        return o;
    }

    private static boolean bool(JsonObject o, String k) {
        try { return o.has(k) && o.get(k).getAsBoolean(); } catch (Exception e) { return false; }
    }

    /**
     * Push to talk, sent only when it changes. It only counts in the game itself: a screen opening (chat, where V is
     * a letter) or the game losing the focus lets go of it, so the launcher never keeps sending a voice by mistake.
     * Read straight from the keyboard / mouse, since key bindings are cleared and refilled around screens.
     */
    private static void ptt(Minecraft mc) {
        if (!connected) { pttSent = false; return; }
        int code = KEY_PTT.getKeyCode();
        boolean down = false;
        if (code != 0 && mc.currentScreen == null && Display.isActive()) {
            try {
                down = code < 0 ? org.lwjgl.input.Mouse.isButtonDown(code + 100) : Keyboard.isKeyDown(code);
            } catch (Exception ignored) { }   // a key code out of range: never held
        }
        if (down == pttSent) return;
        pttSent = down;
        JsonObject o = msg("key");
        o.addProperty("k", "ptt");
        o.addProperty("down", down);
        send(o);
    }

    private static final String[] IDS = {"overlay", "record", "save"};

    /**
     * A key or mouse button pressed in the game (no screen open; Minecraft's key code, mouse buttons -100 + n).
     * Of our keys on that code, the one whose Ctrl / Shift / Alt are all held and that asks for the most of them
     * wins: R for recording and Alt+R for saving work side by side. A key without any of them fires whatever else
     * is held (Ctrl is often sprint, Shift sneak).
     */
    public static void gameKey(int code) {
        String id = match(code, mods());
        if (id != null) key(id);
    }

    /**
     * Our key while a screen is open (key bindings only work in the game itself). True = it was ours. A held key
     * repeating (chat, signs) is still ours but does not fire again.
     */
    public static boolean screenKey(int code, boolean controlsScreen, boolean repeat) {
        if (controlsScreen) return false;   // binding a key in the controls: the key belongs to that
        int held = mods();
        String id = match(code, held);
        // in a screen only with Ctrl or Alt: a plain key (or Shift + key) is typing there
        if (id == null || (matchNeed & 5) == 0) return false;
        if (!repeat) key(id);
        return true;
    }

    /** The Ctrl / Shift / Alt the last match asked for. */
    private static int matchNeed;

    /** Both keys of each of our actions count (Controls: key 1 with the overlay's own modifiers, and key 2). */
    private static String match(int code, int held) {
        if (code == 0) return null;
        String best = null;
        int bestBits = -1;
        for (String id : IDS) {
            KeyBinding kb = binding(id);
            for (int s = 0; s < 2; s++) {
                if (KeyCombos.key(kb, s) != code) continue;
                int need = s == 0 ? modsOf(id).get() | KeyCombos.mods(kb, 0) : KeyCombos.mods(kb, 1);
                if ((held & need) != need) continue;
                int bits = Integer.bitCount(need);
                if (bits > bestBits) { best = id; bestBits = bits; matchNeed = need; }
            }
        }
        return best;
    }

    /** Ctrl 1, Shift 2, Alt 4 (held now). */
    private static int mods() {
        int m = 0;
        if (Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL)) m |= 1;
        if (Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT)) m |= 2;
        if (Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU)) m |= 4;
        return m;
    }

    private static dev.fzkc.fzhud.config.ChoiceSetting modsOf(String id) {
        return "overlay".equals(id) ? Modules.keyModsOverlay : "record".equals(id) ? Modules.keyModsRecord : Modules.keyModsSave;
    }

    /** The overlay's name in the controls, with the modifiers it has now. */
    public static String overlayName() {
        String m = modsName(Modules.keyModsOverlay.get());
        return m.isEmpty() ? Lang.t("オーバーレイ") : Lang.f("オーバーレイ（{0} と一緒に押す）", m.substring(0, m.length() - 3));
    }

    /** "Ctrl + Alt + " for a key's modifiers. */
    private static String modsName(int m) {
        return ((m & 1) != 0 ? "Ctrl + " : "") + ((m & 2) != 0 ? "Shift + " : "") + ((m & 4) != 0 ? "Alt + " : "");
    }

    /** The newest n screenshots / clips, with their small pictures (the answer comes as "recent"). */
    public static void askRecent(int n) {
        JsonObject o = msg("recent");
        o.addProperty("n", n);
        send(o);
    }

    /** The overlay with its gallery, that screenshot / clip shown big (null: just the gallery). */
    public static void openGallery(String file) {
        JsonObject o = msg("gallery");
        if (file != null) o.addProperty("file", file);
        send(o);
    }

    // ---------------------------------------------------------------- FzClient VC (the launcher does the rest)

    private static JsonObject vc(String action) {
        JsonObject o = msg("vc");
        o.addProperty("a", action);
        return o;
    }

    /** The VC screen opened: the launcher sends the state now and on every change while it stays open. */
    public static void vcOpen() { send(vc("open")); }

    public static void vcClose() { send(vc("close")); }

    /** Turn VC on or off (a launcher setting, off at first). */
    public static void vcEnable(boolean on) {
        JsonObject o = vc("enable");
        o.addProperty("on", on);
        send(o);
    }

    public static void vcCreate(String title, boolean pub) {
        JsonObject o = vc("create");
        o.addProperty("title", title);
        o.addProperty("public", pub);
        send(o);
    }

    /** A room code is an invite: straight in. */
    public static void vcJoin(String code) {
        JsonObject o = vc("join");
        o.addProperty("code", code);
        send(o);
    }

    /** Ask the owner of a public room to let me in. */
    public static void vcRequest(String room) {
        JsonObject o = vc("request");
        o.addProperty("room", room);
        send(o);
    }

    /** Drop my request (the pending one, or the denied one still shown). */
    public static void vcCancel() { send(vc("cancel")); }

    /** Owner: let someone in (true) or not. */
    public static void vcAnswer(String uuid, boolean ok) {
        JsonObject o = vc("answer");
        o.addProperty("uuid", uuid);
        o.addProperty("ok", ok);
        send(o);
    }

    public static void vcKick(String uuid) {
        JsonObject o = vc("kick");
        o.addProperty("uuid", uuid);
        send(o);
    }

    public static void vcLeave() { send(vc("leave")); }

    /** Fetch the public room list again. */
    public static void vcRooms() { send(vc("rooms")); }

    /** My own microphone. */
    public static void vcMute(boolean on) {
        JsonObject o = vc("mute");
        o.addProperty("on", on);
        send(o);
    }

    /** Silence one person for me only. */
    public static void vcPeerMute(String uuid, boolean mute) {
        JsonObject o = vc("peer");
        o.addProperty("uuid", uuid);
        o.addProperty("mute", mute);
        send(o);
    }

    /** How loud I hear one person, 0-200 %, for me only. */
    public static void vcPeerVolume(String uuid, int volume) {
        JsonObject o = vc("peer");
        o.addProperty("uuid", uuid);
        o.addProperty("volume", Math.max(0, Math.min(200, volume)));
        send(o);
    }

    private static void key(String which) {
        JsonObject o = msg("key");
        o.addProperty("k", which);
        send(o);
    }

    // ---------------------------------------------------------------- what the overlay shows

    /** A whole module or one of its settings (greyed out while its module, or the switch it sits under, is off). */
    private static final class Switch {
        final String label;
        final Module module;
        final BoolSetting setting;
        final Module owner;
        /** The switch this one only matters under (Performance's "draw less"), or null. */
        final BoolSetting parent;

        Switch(String label, Module module) { this(label, module, null, null, null); }
        Switch(String label, BoolSetting setting, Module owner) { this(label, null, setting, owner, null); }
        Switch(String label, BoolSetting setting, Module owner, BoolSetting parent) { this(label, null, setting, owner, parent); }
        private Switch(String label, Module module, BoolSetting setting, Module owner, BoolSetting parent) {
            this.label = label; this.module = module; this.setting = setting; this.owner = owner; this.parent = parent;
        }

        boolean on() { return module != null ? module.enabled : setting.value; }
        void set(boolean on) { if (module != null) module.enabled = on; else setting.value = on; }
        boolean live() { return (owner == null || owner.enabled) && (parent == null || parent.value); }
    }

    /** The switches that change the FPS most. */
    private static final Switch[] SWITCHES = {
            new Switch("Performance（軽量化）", Modules.optimize),
            new Switch("描く量を減らす（遠く・壁の向こう）", Modules.perfReduce, Modules.optimize),
            new Switch("壁の向こうのモブ・アイテムを描かない", Modules.perfCull, Modules.optimize, Modules.perfReduce),
            new Switch("雨・雪を描かない", Modules.perfNoWeather, Modules.optimize, Modules.perfReduce),
            new Switch("雲を描かない", Modules.perfNoClouds, Modules.optimize, Modules.perfReduce),
            new Switch("ホログラム（浮いている文字）を軽く描く", Modules.optHolograms, Modules.optimize),
            new Switch("エンチャントの光沢を描かない", Modules.optNoGlint, Modules.optimize),
            new Switch("モーションブラー", Modules.motionBlur),
            new Switch("Particles（殴った時の粒子を増やす）", Modules.particles),
    };

    private static KeyBinding binding(String id) {
        return "overlay".equals(id) ? KEY_OVERLAY : "record".equals(id) ? KEY_RECORD : "save".equals(id) ? KEY_SAVE : null;
    }

    private static JsonObject stats() {
        Minecraft mc = Minecraft.getMinecraft();
        JsonObject o = msg("stats");
        o.addProperty("fps", Math.round(FrameStats.fps()));
        o.addProperty("low", Math.round(FrameStats.low1()));
        o.addProperty("cores", FrameStats.gameCores());
        o.addProperty("sys", FrameStats.systemLoad());
        Runtime rt = Runtime.getRuntime();
        o.addProperty("mem", (rt.totalMemory() - rt.freeMemory()) / 1048576L);
        o.addProperty("memMax", rt.maxMemory() / 1048576L);
        boolean world = mc.theWorld != null;
        o.addProperty("ping", world ? Tracker.ping() : "-");
        o.addProperty("entities", world && mc.renderGlobal != null ? shortEntities(mc.renderGlobal.getDebugInfoEntities()) : "-");
        o.addProperty("particles", world && mc.effectRenderer != null ? mc.effectRenderer.getStatistics() : "-");
        // frame times, newest first (the graph)
        JsonArray frames = new JsonArray();
        int n = Math.min(FrameStats.count(), 240);
        for (int i = 0; i < n; i++) frames.add(new com.google.gson.JsonPrimitive(Math.round(FrameStats.ago(i) * 10) / 10f));
        o.add("frames", frames);
        JsonArray sw = new JsonArray();
        for (Switch s : SWITCHES) {
            JsonObject j = new JsonObject();
            j.addProperty("label", Lang.t(s.label));
            j.addProperty("on", s.on());
            j.addProperty("live", s.live());
            j.addProperty("sub", s.setting != null);
            sw.add(j);
        }
        o.add("switches", sw);
        JsonArray keys = new JsonArray();
        for (String id : IDS) {
            KeyBinding kb = binding(id);
            int m = modsOf(id).get();
            JsonObject j = new JsonObject();
            j.addProperty("id", id);
            j.addProperty("code", kb.getKeyCode());
            j.addProperty("mods", m);
            j.addProperty("name", kb.getKeyCode() == 0 ? "" : modsName(m) + net.minecraft.client.settings.GameSettings.getKeyDisplayString(kb.getKeyCode()));
            keys.add(j);
        }
        o.add("keys", keys);
        return o;
    }

    /** "E: 12/340, B: 5, I: 0" -> "12 / 340". */
    private static String shortEntities(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("E: (\\d+)/(\\d+)").matcher(s == null ? "" : s);
        return m.find() ? m.group(1) + " / " + m.group(2) : "-";
    }
}
