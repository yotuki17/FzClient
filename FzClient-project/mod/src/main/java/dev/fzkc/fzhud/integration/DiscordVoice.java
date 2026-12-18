package dev.fzkc.fzhud.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.event.ClickEvent;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.EnumChatFormatting;

import java.awt.Desktop;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Who is in your Discord voice channel and who is talking, read from the Discord app on your PC (its local RPC
 * pipe, like the Rich Presence in DiscordRpc). Nothing goes through any server of ours.
 *
 * The list itself is drawn by the launcher over the game (its "Discord VC" widget): the connection to the Discord app
 * is only opened while the launcher asks for it ({@link dev.fzkc.fzhud.feature.LauncherLink#wantsDvc()}), so nothing
 * talks to Discord while nobody shows the widget.
 *
 * Login (first time only):
 *   1. your browser opens Discord's authorization page for FzClient's Discord application (its ID comes from the
 *      FzClient server, the secret never leaves it),
 *   2. after you press "Authorize" Discord sends the browser to http://localhost/?code=...; a tiny local web server
 *      (only reachable from this PC, only while logging in) picks the code up - or, if port 80 is busy, you paste
 *      the address into the chat with /fzvc <address>,
 *   3. the code is exchanged for an access token, which is kept in config/fzclient_discord_vc.json,
 *   4. the Discord app is told to use that token over its local pipe.
 *
 * "Redirects" of the Discord application must contain exactly: http://localhost
 *
 * Every step writes a "[FzClient] Discord VC: ..." line to the game log, so a failure says why.
 */
public final class DiscordVoice {
    private DiscordVoice() {}

    /** One person in the voice channel. */
    public static final class Member {
        public final String id;
        public volatile String name;
        public volatile boolean mute, deaf, speaking, stream, video;
        /** The avatar picture's hash (null = Discord's default picture). */
        public volatile String avatar;

        public Member(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    /** Has to be listed under OAuth2 > Redirects in the Discord application, letter for letter. */
    private static final String REDIRECT = "http://localhost";
    /** Same as the link made in the Discord developer portal (voice, plus video / screen share for later). */
    private static final String SCOPES = "rpc%20rpc.voice.read%20rpc.voice.write%20rpc.video.read%20rpc.screenshare.read";
    private static final JsonObject POISON = new JsonObject();
    /** Dev check: talk to a fake Discord on this pipe name (+ "0") instead of the real one, without logging in. */
    private static final String TEST_PIPE = System.getProperty("fzclient.vctest");

    private static final Object LOCK = new Object();
    private static final Map<String, Member> members = new LinkedHashMap<String, Member>();
    /** Who is talking right now, also for people not (yet) in the list: kept when the list is read again. */
    private static final java.util.Set<String> talking = new java.util.HashSet<String>();
    private static volatile String channelName;
    private static volatile String selfId = "";
    private static volatile boolean connected;
    private static volatile int generation;
    private static volatile String runningFor = "";
    /** Credentials the login gave up on: not retried until the launcher's Discord VC is switched off and on again. */
    private static volatile String halted = "";
    private static volatile String manualCode;
    private static Thread worker;
    private static long nextCheck;
    private static volatile String lastLog = "";

    private static volatile int stalls;

    /** Discord did not answer in time: give up on this connection and start a new one (or stop after 3 tries). */
    private static void stalled(String what) {
        notice(dev.fzkc.fzhud.util.Lang.f("Discordから返事がありません（{0}）。Discordアプリを再起動してから、もう一度お試しください", dev.fzkc.fzhud.util.Lang.t(what)));
        generation++; // the stuck connection ends as soon as it wakes up
        if (++stalls >= 3) {
            halted = runningFor;
            notice(dev.fzkc.fzhud.util.Lang.t("返事がないので止めます。Discordを再起動して、ランチャーの Discord VC 表示を一度オフにしてからオンにしてください"));
        } else {
            runningFor = "stalled"; // the next tick sees different credentials and starts a new connection
            halted = "";
        }
    }

    /** The login did not work (denied, timed out, token refused). */
    private static final class AuthRejected extends Exception {
        AuthRejected(String msg) { super(msg); }
    }

    /** Discord said the code / refresh token is no good (invalid_grant / invalid_client): a new login is needed. */
    private static final class TokenRejected extends Exception {
        TokenRejected(String msg) { super(msg); }
    }

    // ---- what the HUD reads ----------------------------------------------------------------------

    public static List<Member> snapshot() {
        synchronized (LOCK) {
            return new ArrayList<Member>(members.values());
        }
    }

    public static String channel() { return channelName; }

    // ---- server profile pictures ---------------------------------------------------------------------
    // Discord's local connection only gives the normal picture. FzClient's server asks Discord (as its bot) for the
    // server profile picture, which works only in servers the bot is in; elsewhere the normal one stays.

    /** The server of the voice channel (null = none / a direct call). */
    private static volatile String guildId;
    /** "guild/user" -> server picture hash ("" = none). */
    private static final Map<String, String> GUILD_AV = new java.util.concurrent.ConcurrentHashMap<String, String>();
    private static volatile long guildAsked;
    private static volatile boolean guildAsking;

    public static String guild() { return guildId; }

    /** This person's server profile picture hash, or null (none, not known yet, or not in a server the bot is in). */
    public static String guildAvatar(String userId) {
        String g = guildId;
        if (g == null || userId == null) return null;
        String h = GUILD_AV.get(g + "/" + userId);
        return h == null || h.isEmpty() ? null : h;
    }

    /** Asks FzClient's server for the pictures not known yet (at most every 3 s, called while the HUD draws). */
    public static void askGuildAvatars() {
        final String g = guildId;
        long now = System.currentTimeMillis();
        if (g == null || guildAsking || now - guildAsked < 3000L || TEST_PIPE != null) return;
        final JsonArray ids = new JsonArray();
        synchronized (LOCK) {
            for (String id : members.keySet()) if (!GUILD_AV.containsKey(g + "/" + id) && ids.size() < 12) ids.add(new com.google.gson.JsonPrimitive(id));
        }
        if (ids.size() == 0) return;
        guildAsked = now;
        guildAsking = true;
        Thread t = new Thread(() -> {
            try {
                JsonObject b = new JsonObject();
                b.addProperty("guild", g);
                b.add("ids", ids);
                JsonObject r = FzUsers.post("/dvc/avatars", b);
                JsonObject av = obj(r, "avatars");
                if (av != null) {
                    boolean any = false;
                    for (Map.Entry<String, JsonElement> e : av.entrySet()) {
                        String h = e.getValue().isJsonPrimitive() ? e.getValue().getAsString() : "";
                        GUILD_AV.put(g + "/" + e.getKey(), h.matches("(a_)?[0-9a-f]{32}") ? h : "");
                        guildAvVersion++;
                        any = true;
                    }
                    // a server without FzClient's bot answers nothing: the normal pictures stay, asked again in 10 min
                    if (!any) guildAsked = System.currentTimeMillis() + 600000L;
                    if (GUILD_AV.size() > 2000) { GUILD_AV.clear(); guildAvVersion++; }
                }
            } catch (Throwable e) {
                guildAsked = System.currentTimeMillis() + 30000L;   // the server is busy / away: later
            } finally {
                guildAsking = false;
            }
        }, "FzClient-DiscordGuildAvatars");
        t.setDaemon(true);
        t.start();
    }

    public static boolean connected() { return connected; }

    public static String selfId() { return selfId; }

    /**
     * Your own camera / screen share (Go Live). Discord tells these only about yourself (VIDEO_STATE_UPDATE /
     * SCREENSHARE_STATE_UPDATE); for the others it sends nothing like it.
     */
    private static volatile boolean selfVideo, selfScreen;

    public static boolean selfVideo() { return selfVideo; }

    public static boolean selfScreen() { return selfScreen; }

    // ---- for the launcher's overlay (LauncherLink sends it on when it changes) ------------------------

    /** Counts the server profile pictures learned, so a new one changes {@link #stateHash()}. */
    private static volatile int guildAvVersion;

    /**
     * A number that changes whenever anything the HUD shows changes (people, their state, names, pictures, the
     * channel). Cheap enough to call often: no objects made.
     */
    public static long stateHash() {
        long h = 17;
        h = h * 31 + (connected ? 1 : 2);
        h = h * 31 + hash(channelName);
        h = h * 31 + hash(selfId);
        h = h * 31 + hash(guildId);
        h = h * 31 + guildAvVersion;
        h = h * 31 + (selfVideo ? 3 : 4) + (selfScreen ? 8 : 16);
        synchronized (LOCK) {
            for (Member m : members.values()) {
                h = h * 31 + hash(m.id);
                h = h * 31 + hash(m.name);
                h = h * 31 + hash(m.avatar);
                h = h * 31 + (m.mute ? 1 : 0) + (m.deaf ? 2 : 0) + (m.speaking ? 4 : 0) + (m.stream ? 8 : 0) + (m.video ? 16 : 0);
            }
        }
        return h;
    }

    private static int hash(String s) { return s == null ? 0 : s.hashCode(); }

    private static final java.util.regex.Pattern AV_ID = java.util.regex.Pattern.compile("\\d{1,20}");
    private static final java.util.regex.Pattern AV_GUILD = java.util.regex.Pattern.compile("\\d{17,20}");
    private static final java.util.regex.Pattern AV_HASH = java.util.regex.Pattern.compile("(a_)?[0-9a-f]{32}");

    /**
     * The picture's address on Discord's CDN (the server profile picture when known, else the normal one, else
     * Discord's default picture), or "" for an id that is not Discord's.
     */
    public static String avatarUrl(Member m) {
        if (m == null || m.id == null || !AV_ID.matcher(m.id).matches()) return "";
        String g = guildId, gh = guildAvatar(m.id);
        if (g != null && gh != null && AV_GUILD.matcher(g).matches() && AV_HASH.matcher(gh).matches()) {
            return "https://cdn.discordapp.com/guilds/" + g + "/users/" + m.id + "/avatars/" + gh + ".png?size=64";
        }
        String a = m.avatar;
        if (a != null && AV_HASH.matcher(a).matches()) return "https://cdn.discordapp.com/avatars/" + m.id + "/" + a + ".png?size=64";
        long n;
        try { n = (Long.parseLong(m.id) >> 22) % 6; } catch (Exception e) { n = 0; }
        return "https://cdn.discordapp.com/embed/avatars/" + n + ".png";
    }

    /**
     * Dev check only (-Dfzclient.uitest): a made-up voice channel without Discord. members: "id:name" each;
     * talking: the ids talking now. Null channel = left it.
     */
    public static void devSet(String channel, String me, String[] list, java.util.Set<String> talkingIds) {
        if (dev.fzkc.fzhud.util.DevTest.MODE == null) return;
        synchronized (LOCK) {
            members.clear();
            talking.clear();
            if (channel != null) {
                for (String s : list) {
                    String[] p = s.split(":", 2);
                    Member m = new Member(p[0], p[1]);
                    m.speaking = talkingIds.contains(p[0]);
                    if (m.speaking) talking.add(p[0]);
                    members.put(p[0], m);
                }
            }
        }
        channelName = channel;
        selfId = channel == null ? "" : me;
        connected = channel != null;
    }

    // ---- controls (Minecraft keys) ---------------------------------------------------------------

    /** Key presses waiting to be sent: "mute" (microphone) or "deaf" (sound). The connection's thread sends them. */
    private static final java.util.concurrent.ConcurrentLinkedQueue<String> actions = new java.util.concurrent.ConcurrentLinkedQueue<String>();
    /** The connection can send key presses (it can look whether Discord said something without waiting for it). */
    private static volatile boolean canControl;
    /** The login has the rpc.voice.write scope (older logins don't: they need /fzvc reset once). */
    private static volatile boolean canWrite = true;

    /** Toggles your own mute ("mute") or deafen ("deaf") in Discord. Needs the login with the rpc.voice.write scope. */
    public static void toggle(String what) {
        if (!connected) {
            hint(dev.fzkc.fzhud.util.Lang.t("Discord VC: つながっていません（Alt+X →「配置」で Discord VC をオンにしてください）"));
            return;
        }
        if (!canControl) {
            hint(dev.fzkc.fzhud.util.Lang.t("Discord VC: この環境ではキーで操作できません"));
            return;
        }
        if (!canWrite) {
            hint(dev.fzkc.fzhud.util.Lang.t("Discord VC: キー操作には /fzvc reset でログインし直してください"));
            return;
        }
        if (actions.size() < 4) actions.add(what);
    }

    /** A short line above the hotbar. */
    private static void hint(final String text) {
        final Minecraft mc = Minecraft.getMinecraft();
        mc.addScheduledTask(() -> {
            if (mc.ingameGUI != null) mc.ingameGUI.setRecordPlaying(text, false);
        });
    }

    // ---- client tick -----------------------------------------------------------------------------

    /** When the launcher last wanted the Discord VC state (0 = never this run). */
    private static long wantedAt;
    /** How long the connection stays after the launcher stopped asking (a reconnect, F11 with an older launcher). */
    private static final long LINGER_MS = 10000L;
    /** Dev check only: how often a connection to the Discord app was started, and a "wanted" without a launcher. */
    public static volatile int devStarts;
    public static volatile boolean devWant;
    /** Dev check only: never start a connection (the made-up state of devSet stays), however it is wanted. */
    public static volatile boolean devFake;
    /** The launcher said "off" after the login was halted (only "on" again then clears the halt). */
    private static boolean offSinceHalt;
    /** Dev check only: stands for the launcher saying "off" while halted (devWant has no launcher). */
    public static volatile boolean devHaltOff;

    /** Dev check only: halts the current key as a failed login does, so the off / on retry can be checked. */
    public static void devHalt() { halted = runningFor; generation++; }

    /** Dev check only: the login is halted now. */
    public static boolean devHalted() { return !halted.isEmpty(); }

    /** Dev check only: a connection to the Discord app is kept going now (started, or waiting to try again). */
    public static boolean devRunning() { return !runningFor.isEmpty(); }

    /** The connection to the Discord app is wanted now (the launcher's widget is on, or was a moment ago). */
    public static boolean wanted() {
        return wantedAt > 0 && System.currentTimeMillis() - wantedAt < LINGER_MS;
    }

    /** Starts / restarts / stops the connection when the launcher starts / stops asking for it. */
    public static void tick() {
        long now = System.currentTimeMillis();
        boolean want = dev.fzkc.fzhud.feature.LauncherLink.wantsDvc() || devWant && dev.fzkc.fzhud.util.DevTest.MODE != null;
        if (want) wantedAt = now;
        // a halted login: the launcher's Discord VC switched off and on again tries once more, even within the
        // linger (where the key stays the same)
        if (halted.isEmpty()) offSinceHalt = false;
        else if (dev.fzkc.fzhud.feature.LauncherLink.dvcSwitchedOff() || devHaltOff) offSinceHalt = true;
        else if (want && offSinceHalt) {
            offSinceHalt = false;
            devHaltOff = false;
            halted = "";
            stalls = 0;
            nextCheck = 0;
        }
        if (now < nextCheck) return;
        nextCheck = now + 2000L;

        String cid = "", secret = "";
        boolean on = wanted() && System.getProperty("os.name", "").toLowerCase().startsWith("windows");
        if (System.getProperty("fzclient.discordipc") != null && TEST_PIPE == null) on = false;   // a test: never the real Discord
        if (devFake) on = false;
        if (on) cid = TEST_PIPE != null ? "1" : sharedId();
        String key = cid.isEmpty() ? "" : cid;

        if (key.equals(runningFor)) {
            if (!key.isEmpty() && !key.equals(halted) && (worker == null || !worker.isAlive())) start(cid, secret, key);
            return;
        }
        // switched on / off or the credentials changed: drop the old connection, begin again
        generation++;
        clear();
        runningFor = key;
        halted = "";
        if (!key.isEmpty()) start(cid, secret, key);
    }

    private static volatile String sharedId;
    private static volatile boolean idLoading;
    private static volatile long idFailedAt;

    /** FzClient's Discord application ID, from the FzClient server ("" until it is known). */
    private static String sharedId() {
        String id = sharedId;
        if (id != null) return id;
        if (!idLoading && System.currentTimeMillis() - idFailedAt > 60000L) {
            idLoading = true;
            Thread t = new Thread(() -> {
                try {
                    JsonObject r = FzUsers.post("/dvc/id", new JsonObject());
                    String v = r == null ? null : str(r, "id");
                    if (v != null && v.matches("\\d{17,20}")) sharedId = v;
                    else idFailedAt = System.currentTimeMillis();
                } catch (Exception e) {
                    idFailedAt = System.currentTimeMillis();
                } finally {
                    idLoading = false;
                }
            }, "FzClient-DiscordVC-Id");
            t.setDaemon(true);
            t.start();
        }
        return "";
    }

    private static void start(final String cid, final String secret, final String key) {
        devStarts++;
        final int gen = generation;
        worker = new Thread(() -> run(gen, cid, secret, key), "FzClient-DiscordVC");
        worker.setDaemon(true);
        worker.start();
    }

    private static void clear() {
        synchronized (LOCK) {
            members.clear();
            talking.clear();
        }
        channelName = null;
        guildId = null;
        selfId = "";
        selfVideo = false;
        selfScreen = false;
        connected = false;
    }

    private static void log(String msg) {
        if (msg.equals(lastLog)) return;
        lastLog = msg;
    }

    private static void chat(final net.minecraft.util.IChatComponent c) {
        final Minecraft mc = Minecraft.getMinecraft();
        mc.addScheduledTask(() -> {
            if (mc.ingameGUI != null) mc.ingameGUI.getChatGUI().printChatMessage(c);
        });
    }

    private static void notice(String msg) {
        if (msg.equals(lastLog)) return; // the same message again and again would flood the chat
        log(msg);
        chat(new ChatComponentText(EnumChatFormatting.AQUA + "[FzClient] " + EnumChatFormatting.GRAY + "Discord VC: " + msg));
    }

    // ---- worker ----------------------------------------------------------------------------------

    private static void run(int gen, String cid, String secret, String key) {
        int rejected = 0;
        while (gen == generation) {
            Session s = new Session(gen, cid, secret);
            try {
                s.run();
            } catch (InterruptedException e) {
                return;
            } catch (AuthRejected e) {
                if (gen != generation) return;
                notice(dev.fzkc.fzhud.util.Lang.t("認証できませんでした: ") + e.getMessage());
                if (++rejected >= 2) {
                    notice(dev.fzkc.fzhud.util.Lang.t("認証がうまくいかないので止めます。ランチャーの Discord VC 表示を一度オフにしてからオンにしてください"));
                    halted = key;
                    return;
                }
            } catch (Throwable t) {
                if (gen != generation) return; // abandoned on purpose
                notice(dev.fzkc.fzhud.util.Lang.t("接続が切れました。15秒後にやり直します: ") + t);
            } finally {
                if (gen == generation) {   // a stale session waking up late must not clear the new one's flags
                    connected = false;
                    canControl = false;
                }
                s.abandon();
            }
            try {
                for (int i = 0; i < 15 && gen == generation; i++) Thread.sleep(1000L);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** One connection to the Discord app. */
    private static final class Session {
        final int gen;
        final String cid, secret;
        RandomAccessFile pipe;
        /** What the connection is waiting for and until when (0 = not waiting); the watchdog reads these. */
        volatile long waitUntil;
        volatile String waitFor = "";
        String subscribed;
        boolean needResync;
        /** The pipe's handle for peeking (0 = can't: plain blocking reads, no keys). */
        long peekHandle;
        final com.sun.jna.ptr.IntByReference peekCount = new com.sun.jna.ptr.IntByReference();

        Session(int gen, String cid, String secret) {
            this.gen = gen;
            this.cid = cid;
            this.secret = secret;
        }

        boolean alive() { return gen == generation; }

        /** The pipe is not closed here on purpose: closing a pipe another thread is blocked reading can hang. */
        void abandon() {
            RandomAccessFile p = pipe;
            pipe = null;
            // abandon() runs on the session's own thread once run() has returned, so no read is waiting on the pipe;
            // without the peek loop (blocking reads) it stays open as before, closing could hang there
            if (p != null && peekHandle != 0L) {
                try {
                    p.close();
                } catch (Exception ignored) {
                }
            }
        }

        void run() throws Exception {
            // 1) an access token (from the file, refreshed, or through the browser)
            JsonObject token;
            if (TEST_PIPE != null) {
                token = new JsonObject();
                token.addProperty("access_token", "test");
            } else {
                token = obtainToken();
            }

            // 2) talk to the Discord app
            pipe = openPipe();
            peekHandle = Peek.handle(pipe);
            if (alive()) canControl = peekHandle != 0L;
            if (pipe == null) {
                notice(dev.fzkc.fzhud.util.Lang.t("Discordのデスクトップアプリが見つかりません（開いているか、通常の権限で起動しているか確認してください）"));
                return;
            }
            startWatchdog();

            JsonObject hello = new JsonObject();
            hello.addProperty("v", 1);
            hello.addProperty("client_id", cid);
            write(0, hello.toString());
            waiting("最初のあいさつ", 10000L);
            while (true) { // READY (or an error when the Client ID is wrong)
                JsonObject f = readFrame(pipe);
                if (!alive()) throw new InterruptedException();
                if ("READY".equals(str(f, "evt"))) break;
                if ("ERROR".equals(str(f, "evt"))) throw new IllegalStateException(dev.fzkc.fzhud.util.Lang.t("Client ID が正しくないようです: ") + f);
            }
            waiting(null, 0L);

            // 3) hand the token to the Discord app
            JsonObject a = new JsonObject();
            a.addProperty("access_token", token.get("access_token").getAsString());
            JsonObject r = request("AUTHENTICATE", null, a, 15000);
            if ("ERROR".equals(str(r, "evt"))) {
                deleteToken(); // next try logs in again
                throw new AuthRejected(dev.fzkc.fzhud.util.Lang.t("Discordがトークンを受け付けません: ") + errorText(r));
            }
            JsonObject user = obj(obj(r, "data"), "user");
            com.google.gson.JsonElement scopes = obj(r, "data") == null ? null : obj(r, "data").get("scopes");
            canWrite = scopes == null || !scopes.isJsonArray() || scopes.toString().contains("rpc.voice.write");
            String id = str(user, "id");
            selfId = id == null ? "" : id;
            actions.clear();   // presses from before this connection are stale
            connected = true;
            stalls = 0;
            notice(dev.fzkc.fzhud.util.Lang.t("つながりました"));

            request("SUBSCRIBE", "VOICE_CHANNEL_SELECT", null, 10000);
            // your own camera and screen share; an older login without these scopes just gets an error back (ignored)
            selfVideo = false;
            selfScreen = false;
            request("SUBSCRIBE", "VIDEO_STATE_UPDATE", null, 10000);
            request("SUBSCRIBE", "SCREENSHARE_STATE_UPDATE", null, 10000);
            needResync = true;

            while (alive()) {
                // a move noticed while reading the channel is handled now, before waiting for Discord again
                while (needResync && alive()) {
                    needResync = false;
                    resync();
                }
                JsonObject f = nextFrame(); // waits until Discord reports something (sending key presses meanwhile)
                if (!alive()) break;
                if (f != null) handle(f);
            }
        }

        // ---- login ----

        JsonObject obtainToken() throws Exception {
            JsonObject tok = loadToken(cid);
            if (tok != null) {
                long expires = tok.get("expires_at").getAsLong();
                if (expires - System.currentTimeMillis() / 1000L >= 120L) return tok; // still good
                if (tok.has("refresh_token")) {
                    // only a refused refresh token needs the browser again; a network error, 429 or 5xx is thrown
                    // on, so the session tries again later with the same (still good) refresh token
                    try {
                        Map<String, String> p = new LinkedHashMap<String, String>();
                        p.put("grant_type", "refresh_token");
                        p.put("refresh_token", tok.get("refresh_token").getAsString());
                        JsonObject fresh = tokenRequest(p);
                        saveToken(cid, fresh);
                        return fresh;
                    } catch (TokenRejected e) {
                        log("トークンの更新に失敗しました。ブラウザでもう一度許可します: " + e.getMessage());
                    }
                }
            }
            return browserLogin();
        }

        /** Opens the browser on Discord's authorization page and waits for the code that comes back. */
        JsonObject browserLogin() throws Exception {
            String state = UUID.randomUUID().toString().replace("-", "");
            manualCode = null;
            CodeServer server = new CodeServer(state);
            boolean listening = server.start();

            String url = "https://discord.com/oauth2/authorize?client_id=" + URLEncoder.encode(cid, "UTF-8")
                    + "&response_type=code&redirect_uri=" + URLEncoder.encode(REDIRECT, "UTF-8")
                    + "&scope=" + SCOPES + "&state=" + state;
            try {
                dev.fzkc.fzhud.util.Os.openUrl(url);
            } catch (Throwable t) {
                log("ブラウザを開けませんでした: " + t);
            }
            notice(listening
                    ? dev.fzkc.fzhud.util.Lang.t("ブラウザにDiscordの許可画面が出ます。「認証」を押してください（3分以内）。開かないときは下のリンクを押してください")
                    : dev.fzkc.fzhud.util.Lang.t("ブラウザで許可したあと、アドレス欄のURLを /fzvc の後ろに貼ってください（ポート80が使えませんでした）"));
            ChatComponentText link = new ChatComponentText(EnumChatFormatting.AQUA + dev.fzkc.fzhud.util.Lang.t("[許可画面を開く]"));
            link.setChatStyle(new ChatStyle().setChatClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url)));
            chat(link);

            String code = null;
            try {
                long end = System.currentTimeMillis() + 180000L;
                while (System.currentTimeMillis() < end) {
                    if (!alive()) throw new InterruptedException();
                    if (server.error != null) throw new AuthRejected(dev.fzkc.fzhud.util.Lang.f("許可が拒否されました ({0})", server.error));
                    code = server.code;
                    if (code == null && manualCode != null) {
                        code = manualCode;
                        manualCode = null;
                    }
                    if (code != null) break;
                    Thread.sleep(300L);
                }
            } finally {
                server.stop();
            }
            if (code == null) throw new AuthRejected(dev.fzkc.fzhud.util.Lang.t("3分以内に許可されませんでした"));

            Map<String, String> p = new LinkedHashMap<String, String>();
            p.put("grant_type", "authorization_code");
            p.put("code", code);
            p.put("redirect_uri", REDIRECT);
            JsonObject tok;
            try {
                tok = tokenRequest(p);
            } catch (IllegalStateException | TokenRejected e) {
                throw new AuthRejected(e.getMessage());
            }
            saveToken(cid, tok);
            notice(dev.fzkc.fzhud.util.Lang.t("許可されました"));
            return tok;
        }

        /** Exchange a code (or refresh token) for an access token. */
        JsonObject tokenRequest(Map<String, String> params) throws Exception {
            // FzClient's server adds the application's secret (it never comes to the game) and asks Discord
            JsonObject body = new JsonObject();
            for (Map.Entry<String, String> e : params.entrySet()) {
                if (!"redirect_uri".equals(e.getKey())) body.addProperty(e.getKey(), e.getValue());
            }
            HttpURLConnection c = (HttpURLConnection) new URL(FzUsers.ENDPOINT_URL + "/dvc/token").openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("User-Agent", "FzClient/1.0 (voice hud)");
            OutputStream out = c.getOutputStream();
            try {
                out.write(body.toString().getBytes(UTF8));
            } finally {
                out.close();
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : readAll(in);
            if (code != 200) {
                String msg = dev.fzkc.fzhud.util.Lang.f("トークンの取得に失敗 (HTTP {0}): ", code)
                        + (text.length() > 200 ? text.substring(0, 200) : text);
                if (code == 400 || code == 401) {
                    String err = null;
                    try {
                        JsonElement el = new JsonParser().parse(text);
                        if (el != null && el.isJsonObject()) err = str(el.getAsJsonObject(), "error");
                    } catch (Exception ignored) {
                        // not JSON: not a refusal we can be sure of
                    }
                    if ("invalid_grant".equals(err) || "invalid_client".equals(err)) throw new TokenRejected(msg);
                }
                throw new IllegalStateException(msg);
            }
            JsonObject t = new JsonParser().parse(text).getAsJsonObject();
            long expiresIn = t.has("expires_in") ? t.get("expires_in").getAsLong() : 604800L;
            t.addProperty("expires_at", System.currentTimeMillis() / 1000L + expiresIn);
            return t;
        }

        // ---- the voice channel ----

        /**
         * Reads the channel you are in again (joined / left / moved). Discord's voice events don't say which channel
         * they are about, so the old channel's are unsubscribed first: otherwise the people of the channel you left
         * keep coming back into the list.
         */
        void resync() throws Exception {
            JsonObject ch = selectedChannel();
            String id = ch == null ? null : str(ch, "id");
            if (id == null ? subscribed != null : !id.equals(subscribed)) {
                if (subscribed != null) {
                    String old = subscribed;
                    subscribed = null;
                    voiceEvents("UNSUBSCRIBE", old);
                    synchronized (LOCK) {
                        talking.clear();   // the old channel's "stopped talking" won't come any more
                    }
                }
                if (id != null) {
                    voiceEvents("SUBSCRIBE", id);
                    subscribed = id;
                    // read again now that only this channel's events come: nothing from the old one, nothing missed
                    ch = selectedChannel();
                    if (ch == null || !id.equals(str(ch, "id"))) {
                        needResync = true;   // moved again meanwhile
                        return;
                    }
                }
            }
            synchronized (LOCK) {
                members.clear();
            }
            if (ch == null) {
                channelName = null;
                guildId = null;
                log("今はボイスチャンネルに入っていません");
                return;
            }
            channelName = str(ch, "name");
            String gid = str(ch, "guild_id");
            if (gid != null && !gid.matches("\\d{17,20}")) gid = null;
            if (gid == null || !gid.equals(guildId)) guildAsked = 0;   // another server: ask at once
            guildId = gid;
            JsonElement vs = ch.get("voice_states");
            if (vs != null && vs.isJsonArray()) {
                JsonArray arr = vs.getAsJsonArray();
                for (int i = 0; i < arr.size(); i++) {
                    if (arr.get(i).isJsonObject()) putMember(arr.get(i).getAsJsonObject());
                }
            }
            log("ボイスチャンネル「" + channelName + "」を表示します");
        }

        /** The voice channel you are in (null = none). */
        JsonObject selectedChannel() throws Exception {
            JsonObject r = request("GET_SELECTED_VOICE_CHANNEL", null, null, 10000);
            JsonElement data = r.get("data");
            if ("ERROR".equals(str(r, "evt")) || data == null || !data.isJsonObject()) return null;
            return data.getAsJsonObject();
        }

        /** SUBSCRIBE / UNSUBSCRIBE the voice events of one channel. */
        void voiceEvents(String cmd, String channel) throws Exception {
            for (String evt : new String[]{"VOICE_STATE_CREATE", "VOICE_STATE_UPDATE", "VOICE_STATE_DELETE",
                    "SPEAKING_START", "SPEAKING_STOP"}) {
                JsonObject a = new JsonObject();
                a.addProperty("channel_id", channel);
                request(cmd, evt, a, 10000);
            }
        }

        void handle(JsonObject f) {
            if (!"DISPATCH".equals(str(f, "cmd"))) return;
            String evt = str(f, "evt");
            if (evt == null) return;
            JsonObject d = obj(f, "data");
            if (d == null) d = new JsonObject();
            switch (evt) {
                case "VOICE_STATE_CREATE":
                case "VOICE_STATE_UPDATE":
                    putMember(d);
                    break;
                case "VOICE_STATE_DELETE": {
                    String id = str(obj(d, "user"), "id");
                    if (id != null) {
                        synchronized (LOCK) {
                            members.remove(id);
                        }
                    }
                    break;
                }
                case "SPEAKING_START":
                    setSpeaking(str(d, "user_id"), true);
                    break;
                case "SPEAKING_STOP":
                    setSpeaking(str(d, "user_id"), false);
                    break;
                case "VIDEO_STATE_UPDATE":
                    selfVideo = bool(d, "active");
                    break;
                case "SCREENSHARE_STATE_UPDATE":
                    selfScreen = bool(d, "active");
                    break;
                case "VOICE_CHANNEL_SELECT":
                    needResync = true; // joined / left / moved: read the channel again
                    break;
                default:
                    break;
            }
        }

        // ---- key presses ----

        /**
         * The next thing Discord reports, or null after a key press was sent (look again). One thread does all the
         * pipe work (see startWatchdog), so instead of a read that blocks until Discord speaks, the pipe is peeked at
         * every 25 ms and a key press goes out in between.
         */
        JsonObject nextFrame() throws Exception {
            if (peekHandle == 0L) return readFrame(pipe);   // can't peek: wait as before (keys then can't be used)
            while (alive()) {
                String a = actions.poll();
                if (a != null) {
                    control(a);
                    return null;
                }
                JsonObject f = poll();
                if (f != null) return f;
                Thread.sleep(25L);
            }
            return null;
        }

        /** One frame if Discord has sent one, else null right away (a ping is answered and gives null too). */
        JsonObject poll() throws Exception {
            int n = Peek.available(peekHandle, peekCount);
            if (n < 0) throw new IllegalStateException("Discord closed the connection");
            if (n < 8) return null;   // nothing, or not even a whole header yet
            waiting("Discordの応答", 10000L);   // the frame has started: the rest is a moment away
            try {
                return readOne(pipe, this);
            } finally {
                waiting(null, 0L);
            }
        }

        /**
         * A command for a key press. Unlike request() a slow answer only drops this press: it never counts as a
         * stall (that would end the connection, and after three, the HUD).
         */
        JsonObject controlRequest(String cmd, JsonObject args) throws Exception {
            String nonce = UUID.randomUUID().toString();
            JsonObject c = new JsonObject();
            c.addProperty("cmd", cmd);
            c.add("args", args == null ? new JsonObject() : args);
            c.addProperty("nonce", nonce);
            write(1, c.toString());
            long until = System.currentTimeMillis() + 8000L;
            while (alive() && System.currentTimeMillis() < until) {
                JsonObject f = poll();
                if (f == null) {
                    Thread.sleep(15L);
                } else if (nonce.equals(str(f, "nonce"))) {
                    return f;
                } else if (alive()) {
                    handle(f);
                }
            }
            return null;
        }

        /** Flips your mute / deafen: reads the current state first, then sets the opposite. */
        void control(String what) throws Exception {
            JsonObject r = controlRequest("GET_VOICE_SETTINGS", null);
            if (r == null || "ERROR".equals(str(r, "evt"))) {
                controlFailed(r);
                return;
            }
            boolean now = bool(obj(r, "data"), what);
            JsonObject a = new JsonObject();
            a.addProperty(what, !now);
            r = controlRequest("SET_VOICE_SETTINGS", a);
            if (r == null || "ERROR".equals(str(r, "evt"))) {
                controlFailed(r);
                return;
            }
            // the answer holds the settings after the change: mute and deafen are linked in Discord (deafen mutes
            // too, unmuting undeafens), so show what really happened
            JsonObject s = obj(r, "data");
            boolean mute = s != null && s.has("mute") ? bool(s, "mute") : ("mute".equals(what) ? !now : false);
            boolean deaf = s != null && s.has("deaf") ? bool(s, "deaf") : ("deaf".equals(what) ? !now : false);
            hint("Discord: " + dev.fzkc.fzhud.util.Lang.t("ミュート") + " " + onOff(mute) + EnumChatFormatting.RESET
                    + "  " + dev.fzkc.fzhud.util.Lang.t("スピーカーミュート") + " " + onOff(deaf));
        }

        String onOff(boolean on) {
            return on ? EnumChatFormatting.RED + "ON" : EnumChatFormatting.GREEN + "OFF";
        }

        void controlFailed(JsonObject r) {
            if (r == null) {
                hint(dev.fzkc.fzhud.util.Lang.t("Discord VC: Discordから返事がありませんでした"));
                return;
            }
            // 4006 = the login lacks the permission (logged in before the rpc.voice.write scope was asked for)
            if ("4006".equals(str(obj(r, "data"), "code"))) {
                canWrite = false;
                hint(dev.fzkc.fzhud.util.Lang.t("Discord VC: キー操作には /fzvc reset でログインし直してください"));
            } else {
                hint(dev.fzkc.fzhud.util.Lang.t("Discord VC: 操作できませんでした: ") + errorText(r));
            }
        }

        // ---- pipe plumbing ----

        void waiting(String what, long ms) {
            waitFor = what == null ? "" : what;
            waitUntil = ms > 0 ? System.currentTimeMillis() + ms : 0L;
        }

        /**
         * A pipe can't be read and written from two threads at once on Windows (a waiting read blocks every write on
         * the same handle), so everything runs on one thread with plain blocking reads. This thread only watches the
         * clock: if Discord doesn't answer in time it says so and the connection is started again.
         */
        void startWatchdog() {
            Thread t = new Thread(() -> {
                try {
                    while (alive() && pipe != null) {
                        Thread.sleep(1000L);
                        long until = waitUntil;
                        if (until != 0L && System.currentTimeMillis() > until) {
                            stalled(waitFor);
                            return;
                        }
                    }
                } catch (InterruptedException ignored) {
                }
            }, "FzClient-DiscordVC-Watchdog");
            t.setDaemon(true);
            t.start();
        }

        void write(int op, String json) throws Exception {
            byte[] data = json.getBytes(UTF8);
            byte[] frame = new byte[8 + data.length];
            le(frame, 0, op);
            le(frame, 4, data.length);
            System.arraycopy(data, 0, frame, 8, data.length);
            pipe.write(frame);
        }

        /** Sends a command and waits for its answer; events that arrive meanwhile are handled. */
        JsonObject request(String cmd, String evt, JsonObject args, long timeoutMs) throws Exception {
            String nonce = UUID.randomUUID().toString();
            JsonObject c = new JsonObject();
            c.addProperty("cmd", cmd);
            if (evt != null) c.addProperty("evt", evt);
            c.add("args", args == null ? new JsonObject() : args);
            c.addProperty("nonce", nonce);
            write(1, c.toString());
            waiting(cmd, timeoutMs);
            try {
                while (alive()) {
                    JsonObject f = readFrame(pipe);
                    if (nonce.equals(str(f, "nonce"))) return f;
                    if (alive()) handle(f);
                }
            } finally {
                waiting(null, 0L);
            }
            throw new IllegalStateException("stopped");
        }
    }

    // ---- the little web server that catches the code ---------------------------------------------

    /** Listens on http://localhost (port 80, this PC only) for Discord's redirect, for a few minutes at most. */
    private static final class CodeServer {
        /** The one listening now (an older login that was abandoned may still hold port 80). */
        private static volatile CodeServer ACTIVE;

        /** Frees port 80 from a login that is still waiting (e.g. /fzvc reset during the browser step). */
        static void stopActive() {
            CodeServer a = ACTIVE;
            if (a != null) a.stop();
        }

        final String state;
        volatile HttpServer server;
        volatile String code, error;

        CodeServer(String state) { this.state = state; }

        boolean start() {
            stopActive();
            try {
                // the port can take a moment to be free after the old server stopped
                for (int attempt = 0; ; attempt++) {
                    try {
                        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 80), 0);
                        break;
                    } catch (java.net.BindException be) {
                        if (attempt >= 4) throw be;
                        Thread.sleep(300L);
                    }
                }
                ACTIVE = this;
                server.createContext("/", new HttpHandler() {
                    @Override
                    public void handle(HttpExchange ex) throws IOException {
                        Map<String, String> q = query(ex.getRequestURI().getRawQuery());
                        String page;
                        if (state.equals(q.get("state")) && q.get("code") != null) {
                            code = q.get("code");
                            page = dev.fzkc.fzhud.util.Lang.t("認証できました。Minecraftに戻ってください。このタブは閉じて大丈夫です。");
                        } else if (state.equals(q.get("state")) && q.get("error") != null) {
                            error = q.get("error");
                            page = dev.fzkc.fzhud.util.Lang.t("許可されませんでした。このタブは閉じて大丈夫です。");
                        } else if (q.get("code") != null) {
                            // a code arrived, but not from the page FzClient opened (no / wrong "state")
                            log("codeは届きましたが state が合いません。ゲームが開いた許可画面からやり直すか、/fzvc でURLを渡してください");
                            page = dev.fzkc.fzhud.util.Lang.t("コードは届きましたが、FzClientが開いた許可画面からの認証ではないようです。")
                                    + dev.fzkc.fzhud.util.Lang.t("ゲームのチャットに出る [許可画面を開く] からもう一度お試しください。")
                                    + dev.fzkc.fzhud.util.Lang.t("（手動で渡すなら、このページのアドレスを、チャットで /fzvc の後ろに貼ってください）");
                        } else {
                            page = dev.fzkc.fzhud.util.Lang.t("FzClient: 認証の待ち受け中です。");
                        }
                        byte[] body = ("<html><head><meta charset=\"utf-8\"><title>FzClient</title></head><body>"
                                + page + "</body></html>").getBytes(UTF8);
                        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                        ex.sendResponseHeaders(200, body.length);
                        OutputStream out = ex.getResponseBody();
                        try {
                            out.write(body);
                        } finally {
                            out.close();
                        }
                    }
                });
                server.start();
                return true;
            } catch (Throwable t) {
                log("ポート80で待ち受けできません（ほかのソフトが使っているかも）: " + t);
                stop();
                return false;
            }
        }

        synchronized void stop() {
            if (ACTIVE == this) ACTIVE = null;
            HttpServer s = server;
            server = null;
            if (s != null) {
                try {
                    s.stop(0);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        if (raw == null) return m;
        for (String part : raw.split("&")) {
            int eq = part.indexOf('=');
            try {
                String k = URLDecoder.decode(eq < 0 ? part : part.substring(0, eq), "UTF-8");
                String v = eq < 0 ? "" : URLDecoder.decode(part.substring(eq + 1), "UTF-8");
                m.put(k, v);
            } catch (Exception ignored) {
            }
        }
        return m;
    }

    // ---- /fzvc -----------------------------------------------------------------------------------

    /** /fzvc <address from the browser>  hands over the code by hand;  /fzvc reset  forgets the saved login. */
    public static class CodeCommand extends CommandBase {
        @Override public String getCommandName() { return "fzvc"; }

        @Override public String getCommandUsage(ICommandSender sender) { return dev.fzkc.fzhud.util.Lang.t("/fzvc <ブラウザのURL> | /fzvc reset"); }

        @Override public int getRequiredPermissionLevel() { return 0; }

        @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

        @Override
        public void processCommand(ICommandSender sender, String[] args) {
            if (args.length == 0) {
                chat(new ChatComponentText(EnumChatFormatting.AQUA + "[FzClient] " + EnumChatFormatting.GRAY
                        + dev.fzkc.fzhud.util.Lang.t("使い方: /fzvc <ブラウザのアドレス欄のURL>   または   /fzvc reset（保存した認証を消してやり直す）")));
                return;
            }
            if ("reset".equalsIgnoreCase(args[0])) {
                tokenFile().delete();
                CodeServer.stopActive(); // a browser login still waiting would keep port 80 from the new one
                runningFor = "reset"; // the next tick sees different credentials and starts over
                halted = "";
                notice(dev.fzkc.fzhud.util.Lang.t("保存した認証を消しました。つなぎ直します"));
                return;
            }
            String s = args[0].trim();
            int i = s.indexOf("code=");
            if (i >= 0) {
                s = s.substring(i + 5);
                int amp = s.indexOf('&');
                if (amp >= 0) s = s.substring(0, amp);
            }
            manualCode = s;
            chat(new ChatComponentText(EnumChatFormatting.AQUA + "[FzClient] " + EnumChatFormatting.GRAY
                    + dev.fzkc.fzhud.util.Lang.t("コードを受け取りました。続きを進めます")));
        }
    }

    // ---- members ---------------------------------------------------------------------------------

    private static void putMember(JsonObject o) {
        JsonObject user = obj(o, "user");
        String id = str(user, "id");
        if (id == null) return;
        String name = str(o, "nick");
        if (name == null) name = str(user, "global_name");
        if (name == null) name = str(user, "username");
        if (name == null) name = id;
        JsonObject vs = obj(o, "voice_state");
        boolean mute = bool(o, "mute") || bool(vs, "mute") || bool(vs, "self_mute");
        boolean deaf = bool(vs, "deaf") || bool(vs, "self_deaf");
        // Discord only sometimes tells whether someone streams (Go Live) here; shown when it does
        boolean stream = bool(vs, "self_stream") || bool(o, "self_stream");
        boolean video = bool(vs, "self_video") || bool(o, "self_video");
        String avatar = str(user, "avatar");
        synchronized (LOCK) {
            Member m = members.get(id);
            if (m == null) {
                m = new Member(id, name);
                members.put(id, m);
            }
            m.name = name;
            m.mute = mute;
            m.deaf = deaf;
            m.stream = stream;
            m.video = video;
            m.avatar = avatar;
            m.speaking = talking.contains(id);
        }
    }

    private static void setSpeaking(String id, boolean on) {
        if (id == null) return;
        synchronized (LOCK) {
            if (on) talking.add(id);
            else talking.remove(id);
            Member m = members.get(id);
            if (m != null) m.speaking = on;
        }
    }

    // ---- looking into the pipe without waiting -----------------------------------------------------

    /** PeekNamedPipe (kernel32 through JNA) on the handle inside a RandomAccessFile. */
    private static final class Peek {
        private interface K32 extends com.sun.jna.win32.StdCallLibrary {
            boolean PeekNamedPipe(com.sun.jna.Pointer pipe, com.sun.jna.Pointer buf, int size, com.sun.jna.Pointer read,
                                  com.sun.jna.ptr.IntByReference avail, com.sun.jna.Pointer left);
        }

        private static K32 k32;
        private static java.lang.reflect.Field handleField;
        private static boolean tried;

        /** The pipe's Windows handle, or 0 when it can't be peeked at. */
        static synchronized long handle(RandomAccessFile f) {
            try {
                if (!tried) {
                    tried = true;
                    k32 = (K32) com.sun.jna.Native.loadLibrary("kernel32", K32.class);
                    handleField = java.io.FileDescriptor.class.getDeclaredField("handle");
                    handleField.setAccessible(true);
                }
                if (k32 == null || handleField == null || f == null) return 0L;
                long h = handleField.getLong(f.getFD());
                return h == -1L ? 0L : h;
            } catch (Throwable t) {
                return 0L;
            }
        }

        /** Bytes waiting to be read, or -1 when the pipe is broken (Discord closed it). */
        static int available(long h, com.sun.jna.ptr.IntByReference n) {
            return k32.PeekNamedPipe(com.sun.jna.Pointer.createConstant(h), null, 0, null, n, null) ? n.getValue() : -1;
        }
    }

    // ---- token file ------------------------------------------------------------------------------

    private static File tokenFile() {
        File dir = new File(Minecraft.getMinecraft().mcDataDir, "config");
        dir.mkdirs();
        return new File(dir, "fzclient_discord_vc.json");
    }

    private static void deleteToken() {
        tokenFile().delete();
    }

    private static JsonObject loadToken(String cid) {
        File f = tokenFile();
        if (!f.exists()) return null;
        try {
            InputStream in = new FileInputStream(f);
            try {
                JsonObject o = new JsonParser().parse(readAll(in)).getAsJsonObject();
                if (!cid.equals(str(o, "client_id")) || !o.has("access_token") || !o.has("expires_at")) return null;
                return o;
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static void saveToken(String cid, JsonObject t) {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("client_id", cid);
            o.addProperty("access_token", t.get("access_token").getAsString());
            if (t.has("refresh_token")) o.addProperty("refresh_token", t.get("refresh_token").getAsString());
            o.addProperty("expires_at", t.get("expires_at").getAsLong());
            OutputStream out = new FileOutputStream(tokenFile());
            try {
                out.write(o.toString().getBytes(UTF8));
            } finally {
                out.close();
            }
        } catch (Exception e) {
            log("トークンを保存できませんでした: " + e);
        }
    }

    // ---- small helpers ---------------------------------------------------------------------------

    private static String str(JsonObject o, String k) {
        JsonElement e = o == null ? null : o.get(k);
        return e == null || !e.isJsonPrimitive() ? null : e.getAsString();
    }

    private static boolean bool(JsonObject o, String k) {
        JsonElement e = o == null ? null : o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsBoolean();
    }

    private static JsonObject obj(JsonObject o, String k) {
        JsonElement e = o == null ? null : o.get(k);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static String errorText(JsonObject r) {
        JsonObject d = obj(r, "data");
        String m = str(d, "message");
        String c = str(d, "code");
        return (c == null ? "" : c + " ") + (m == null ? "" : m);
    }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), UTF8);
    }

    private static RandomAccessFile openPipe() {
        if (TEST_PIPE != null) {
            try {
                return new RandomAccessFile("\\\\.\\pipe\\" + TEST_PIPE + "0", "rw");
            } catch (Exception e) {
                System.err.println("[FzClient] Discord VC test pipe: " + e);
                return null;
            }
        }
        for (int i = 0; i < 10; i++) {
            try {
                return new RandomAccessFile("\\\\.\\pipe\\discord-ipc-" + i, "rw");
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** One frame; a ping gets its pong and gives null (readFrame would wait for the next frame instead). */
    private static JsonObject readOne(RandomAccessFile pipe, Session s) throws Exception {
        byte[] head = new byte[8];
        pipe.readFully(head);
        int op = (head[0] & 0xFF) | (head[1] & 0xFF) << 8 | (head[2] & 0xFF) << 16 | (head[3] & 0xFF) << 24;
        int len = (head[4] & 0xFF) | (head[5] & 0xFF) << 8 | (head[6] & 0xFF) << 16 | (head[7] & 0xFF) << 24;
        if (len < 0 || len > 1 << 20) throw new IllegalStateException("bad frame");
        byte[] body = new byte[len];
        pipe.readFully(body);
        String text = new String(body, UTF8);
        if (op == 2) throw new IllegalStateException("closed by Discord: " + text);
        if (op == 3) {
            s.write(4, text);
            return null;
        }
        return new JsonParser().parse(text).getAsJsonObject();
    }

    private static JsonObject readFrame(RandomAccessFile pipe) throws Exception {
        while (true) {
            byte[] head = new byte[8];
            pipe.readFully(head);
            int op = (head[0] & 0xFF) | (head[1] & 0xFF) << 8 | (head[2] & 0xFF) << 16 | (head[3] & 0xFF) << 24;
            int len = (head[4] & 0xFF) | (head[5] & 0xFF) << 8 | (head[6] & 0xFF) << 16 | (head[7] & 0xFF) << 24;
            if (len < 0 || len > 1 << 20) throw new IllegalStateException("bad frame");
            byte[] body = new byte[len];
            pipe.readFully(body);
            String text = new String(body, UTF8);
            if (op == 2) throw new IllegalStateException("closed by Discord: " + text);
            if (op == 3) continue; // ping: nothing to do
            return new JsonParser().parse(text).getAsJsonObject();
        }
    }

    private static void le(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16);
        b[off + 3] = (byte) (v >>> 24);
    }
}
