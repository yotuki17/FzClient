package dev.fzkc.fzhud.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.Config;
import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.feature.LauncherLink;
import dev.fzkc.fzhud.feature.Vc;
import dev.fzkc.fzhud.hud.HudElement;
import dev.fzkc.fzhud.integration.DiscordVoice;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ScreenShotHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Dev check (-Dfzclient.uitest=hudlink, with -Dfzclient.vctest=<a pipe that does not exist>): a tiny fake launcher
 * (a ServerSocket inside the test) that the mod connects to. The game draws no VC HUD of its own any more; checked:
 *  - no Discord VC / FzClient VC element is left (HUD list, editor, mod settings), the old config keys loaded fine
 *  - hello says hud:2; the old HUD settings go to the launcher once ("legacy") and are dropped on its "done"
 *  - no connection to the Discord app until the launcher asks for it (dvcWant), one once it does, none after it
 *    stops asking (a moment later)
 *  - the Discord VC state (raw, the launcher filters it) goes out on a change only
 *  - the launcher going away: nothing drawn, no crash, it connects again
 * Pictures: screenshots/hudlink_*.png. Made-up people only (Fuzuki_flan17, Steve).
 */
final class HudLinkTest {
    private HudLinkTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final String ME = "100000000000000001", OTHER = "100000000000000002";
    private static final String[] PEOPLE = {ME + ":Fuzuki_flan17", OTHER + ":Steve"};

    private static ServerSocket server;
    private static volatile Socket client;
    private static volatile int connections;
    private static final LinkedBlockingQueue<String> lines = new LinkedBlockingQueue<>();
    private static String token;
    private static int pass, fail, startsAtStop;
    private static dev.fzkc.fzhud.gui.ModsScreen mods;

    private static void check(String what, boolean ok) {
        if (ok) pass++;
        else fail++;
        LOG.info("hudlink " + (ok ? "PASS " : "FAIL ") + what);
    }

    /** Everything the mod sent since the last call. */
    private static List<JsonObject> drain() {
        List<String> raw = new ArrayList<>();
        lines.drainTo(raw);
        List<JsonObject> out = new ArrayList<>();
        for (String l : raw) {
            try { out.add(new JsonParser().parse(l).getAsJsonObject()); } catch (Exception e) { LOG.info("hudlink bad line " + l); }
        }
        return out;
    }

    private static JsonObject first(List<JsonObject> l, String t) {
        for (JsonObject o : l) if (t.equals(o.get("t").getAsString())) return o;
        return null;
    }

    private static JsonObject last(List<JsonObject> l, String t) {
        JsonObject r = null;
        for (JsonObject o : l) if (t.equals(o.get("t").getAsString())) r = o;
        return r;
    }

    private static int count(List<JsonObject> l, String t) {
        int n = 0;
        for (JsonObject o : l) if (t.equals(o.get("t").getAsString())) n++;
        return n;
    }

    private static void sendToMod(String json) {
        Socket s = client;
        if (s == null) { LOG.info("hudlink no connection to send on"); return; }
        try {
            OutputStream os = s.getOutputStream();
            os.write((json + "\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
        } catch (Exception e) {
            LOG.info("hudlink send failed " + e);
        }
    }

    private static void startServer() {
        try {
            server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        } catch (Exception e) {
            LOG.info("hudlink no server socket " + e);
            return;
        }
        byte[] b = new byte[16];
        new java.security.SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        token = sb.toString();
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    client = s;
                    connections++;
                    LOG.info("hudlink fake launcher: connection " + connections);
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                    String l;
                    while ((l = in.readLine()) != null) lines.add(l);
                } catch (Exception ignored) { }
            }
        }, "FzClient-FakeLauncher");
        t.setDaemon(true);
        t.start();
        LauncherLink.devConnect(server.getLocalPort() + ":" + token);
    }

    private static void voice(boolean meTalking) {
        DiscordVoice.devSet("テスト", ME, PEOPLE, new HashSet<>(Arrays.asList(meTalking ? ME : OTHER)));
    }

    private static void shot(Minecraft mc, String name) {
        ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOG.info("hudlink shot " + name);
    }

    /** No element, module or settings page of the old VC HUDs is left. */
    private static boolean noVcHud() {
        for (HudElement e : FzHud.elements) if ("discordvc".equals(e.id) || "fzvc".equals(e.id)) return false;
        for (Module m : dev.fzkc.fzhud.Modules.FEATURES) if ("discordvc".equals(m.id) || "fzvc".equals(m.id)) return false;
        return true;
    }

    private static String configText() {
        try {
            return new String(java.nio.file.Files.readAllBytes(Config.readFile().toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    static void tick(Minecraft mc, int w) {
        if (w == 5) {
            LOG.info("hudlink legacy from the test game's own config: " + LauncherLink.legacy());
            check("no VC HUD element / module left", noVcHud());
            check("no Discord connection at the start", DiscordVoice.devStarts == 0 && !DiscordVoice.wanted());
            // the old saved keys as the launcher gets them (odd values left out)
            JsonObject modules = new JsonParser().parse("{\"discordvc\":{\"enabled\":true,\"settings\":{\"avatar\":1,\"names\":2,"
                    + "\"maxusers\":12.0,\"self\":false,\"live\":\"x\",\"camera\":false,\"opacity\":0.6,\"pillalpha\":0.5,\"scale\":1.5}},"
                    + "\"fzvc\":{\"enabled\":false,\"settings\":{\"talkonly\":true}}}").getAsJsonObject();
            JsonObject l = Config.legacyHud(new JsonObject(), modules);
            LOG.info("hudlink legacyHud " + l);
            JsonObject lo = l == null ? null : l.getAsJsonObject("dvc").getAsJsonObject("opts");
            check("legacy: Discord VC on + options", l != null && l.getAsJsonObject("dvc").get("on").getAsBoolean()
                    && lo.get("avatar").getAsInt() == 1 && lo.get("names").getAsInt() == 2 && lo.get("max").getAsDouble() == 12
                    && !lo.get("self").getAsBoolean() && !lo.get("camera").getAsBoolean() && lo.get("pill").getAsDouble() == 0.5
                    && lo.get("opacity").getAsDouble() == 0.6);
            check("legacy: odd / unknown values left out", lo != null && !lo.has("live") && !lo.has("scale") && !lo.has("maxusers"));
            check("legacy: FzClient VC off", l != null && !l.getAsJsonObject("vc").get("on").getAsBoolean());
            check("legacy: none without old keys", Config.legacyHud(new JsonObject(), new JsonObject()) == null);
            JsonObject kept = new JsonObject();
            kept.add("legacyHud", l);
            check("legacy: kept copy wins", Config.legacyHud(kept, new JsonObject()) == l);
            check("legacy: broken old keys never throw", Config.legacyHud(new JsonObject(),
                    new JsonParser().parse("{\"discordvc\":{\"enabled\":\"yes\",\"settings\":[1]},\"fzvc\":7}").getAsJsonObject()) != null);
            LauncherLink.setLegacy(l);
        }
        if (w == 20) {
            voice(false);
            startServer();
        }
        if (w == 80) {
            List<JsonObject> l = drain();
            check("connected", LauncherLink.connected() && connections == 1);
            JsonObject hello = first(l, "hello");
            check("hello first with hud:2", !l.isEmpty() && "hello".equals(l.get(0).get("t").getAsString())
                    && hello != null && hello.has("hud") && hello.get("hud").getAsInt() == 2);
            check("hello token", hello != null && token.equals(hello.get("token").getAsString()));
            JsonObject st = first(l, "state");
            check("state has active/fs/excl (excl false: windowed)", st != null && st.has("active") && st.has("fs")
                    && st.has("excl") && !st.get("excl").getAsBoolean());
            JsonObject lg = first(l, "legacy");
            LOG.info("hudlink legacy sent " + lg);
            check("old HUD settings sent once", count(l, "legacy") == 1 && lg != null && lg.getAsJsonObject("dvc").get("on").getAsBoolean()
                    && lg.getAsJsonObject("dvc").getAsJsonObject("opts").get("avatar").getAsInt() == 1);
            JsonObject d = last(l, "dvc");
            LOG.info("hudlink dvc " + d);
            check("dvc after connecting: off (nobody asked), no members, old opts for an older launcher", d != null
                    && !d.get("on").getAsBoolean() && d.getAsJsonArray("members").size() == 0 && d.has("opts"));
            check("no hud yet (as an older launcher): no Discord connection", !LauncherLink.wantsDvc() && !DiscordVoice.wanted()
                    && DiscordVoice.devStarts == 0);
            // FzClient VC: a room, as the launcher sends it (the game keeps it for its VC screen only)
            sendToMod("{\"t\":\"vc\",\"enabled\":true,\"me\":{\"uuid\":\"u1\",\"name\":\"Fuzuki_flan17\"},\"room\":{\"id\":\"r1\","
                    + "\"title\":\"テスト部屋\",\"owner\":{\"uuid\":\"u1\",\"name\":\"Fuzuki_flan17\"},\"members\":[{\"uuid\":\"u1\","
                    + "\"name\":\"Fuzuki_flan17\"},{\"uuid\":\"u2\",\"name\":\"Steve\"}]},\"talking\":[\"u2\"]}");
        }
        if (w == 100) {
            check("in a FzClient VC room and a Discord channel, nothing of it in the game's HUD", Vc.inRoom() && noVcHud());
            shot(mc, "hudlink_nohud");
        }
        if (w == 110) {
            drain();
            // the launcher with Discord VC switched off
            sendToMod("{\"t\":\"hud\",\"dvc\":false,\"vc\":true,\"toast\":true,\"dvcWant\":false}");
        }
        if (w == 140) {
            check("Discord VC off in the launcher: no Discord connection", !LauncherLink.wantsDvc() && !DiscordVoice.wanted()
                    && DiscordVoice.devStarts == 0 && !DiscordVoice.devRunning());
            check("toasts flag", LauncherLink.drawsToasts());
            sendToMod("{\"t\":\"legacy\",\"done\":true}");
        }
        if (w == 150) {
            check("legacy done: dropped", LauncherLink.legacy() == null);
            check("legacy done: not in the config file", !configText().contains("legacyHud") && !configText().contains("\"discordvc\"")
                    && !configText().contains("\"fzvc\""));
            drain();
            // a launcher of 2.0.3: no dvcWant, dvc:true by default (its Discord VC chip on)
            sendToMod("{\"t\":\"hud\",\"dvc\":true,\"vc\":true,\"toast\":true}");
        }
        if (w == 170) {
            check("2.0.3 launcher's dvc:true, old Discord VC HUD not on any more: no Discord connection", !LauncherLink.wantsDvc()
                    && DiscordVoice.devStarts == 0);
            sendToMod("{\"t\":\"hud\",\"dvc\":true,\"vc\":true,\"toast\":true,\"dvcWant\":true}");
        }
        if (w == 232) {
            LOG.info("hudlink starts=" + DiscordVoice.devStarts + " running=" + DiscordVoice.devRunning());
            check("Discord VC on: the connection to the Discord app is started", LauncherLink.wantsDvc() && DiscordVoice.wanted()
                    && DiscordVoice.devStarts >= 1 && DiscordVoice.devRunning());
            JsonObject d = last(drain(), "dvc");
            check("legacy done: no opts any more", d == null || !d.has("opts"));
            // the login gives up (as after 2 refusals): halted until Discord VC is switched off and on
            DiscordVoice.devHalt();
            startsAtStop = DiscordVoice.devStarts;
        }
        if (w == 280) {
            check("halted: not started again by itself", DiscordVoice.devHalted() && DiscordVoice.devStarts == startsAtStop);
            sendToMod("{\"t\":\"hud\",\"dvc\":true,\"vc\":true,\"toast\":true,\"dvcWant\":false}");
        }
        if (w == 290) sendToMod("{\"t\":\"hud\",\"dvc\":true,\"vc\":true,\"toast\":true,\"dvcWant\":true}");
        if (w == 320) {
            LOG.info("hudlink after off/on starts=" + DiscordVoice.devStarts + " halted=" + DiscordVoice.devHalted());
            check("halted: off and on again within the linger tries again", !DiscordVoice.devHalted()
                    && DiscordVoice.devStarts > startsAtStop);
            sendToMod("{\"t\":\"hud\",\"dvc\":true,\"vc\":true,\"toast\":true,\"dvcWant\":false}");
        }
        if (w == 340) check("switched off: kept for a moment (no reconnect churn)", !LauncherLink.wantsDvc() && DiscordVoice.wanted());
        if (w == 570) {
            startsAtStop = DiscordVoice.devStarts;
            check("switched off: the connection to the Discord app is gone", !DiscordVoice.wanted() && !DiscordVoice.devRunning());
        }
        if (w == 575) {
            check("off: not started again", DiscordVoice.devStarts == startsAtStop);
            // the data path, with the made-up channel (no Discord app in a test)
            DiscordVoice.devFake = true;
            voice(false);
            drain();
            sendToMod("{\"t\":\"hud\",\"dvc\":true,\"vc\":true,\"toast\":true,\"dvcWant\":true}");
        }
        if (w == 602) {
            JsonObject d = last(drain(), "dvc");
            LOG.info("hudlink dvc on " + d);
            check("dvc sent when asked", d != null);
            if (d != null) {
                check("dvc on + channel + me", d.get("on").getAsBoolean() && "テスト".equals(d.get("channel").getAsString())
                        && ME.equals(d.get("me").getAsString()));
                JsonArray m = d.getAsJsonArray("members");
                check("dvc 2 members", m.size() == 2);
                JsonObject a = m.get(0).getAsJsonObject();
                check("member fields", a.has("id") && a.has("name") && a.has("avatar") && a.has("talking") && a.has("mute")
                        && a.has("deaf") && a.has("live") && a.has("camera"));
                check("avatar on Discord's CDN", a.get("avatar").getAsString().startsWith("https://cdn.discordapp.com/"));
                check("Steve talking, me not", m.get(1).getAsJsonObject().get("talking").getAsBoolean() && !a.get("talking").getAsBoolean());
                check("no opts (the launcher has its own)", !d.has("opts"));
                check("no token in dvc", !d.toString().toLowerCase().contains("token"));
            }
            shot(mc, "hudlink_launcherdraws");
        }
        if (w == 605) drain();
        if (w == 625) {
            check("nothing sent while nothing changed (1 s)", count(drain(), "dvc") == 0);
            voice(true);   // now I talk and Steve does not
        }
        if (w == 630) {
            List<JsonObject> l = drain();
            JsonObject d = last(l, "dvc");
            check("one dvc for the change", count(l, "dvc") == 1);
            check("change sent: me talking, Steve not", d != null
                    && d.getAsJsonArray("members").get(0).getAsJsonObject().get("talking").getAsBoolean()
                    && !d.getAsJsonArray("members").get(1).getAsJsonObject().get("talking").getAsBoolean());
        }
        if (w == 635) mc.displayGuiScreen(new dev.fzkc.fzhud.gui.EditScreen(null));
        if (w == 655) shot(mc, "hudlink_editor");
        if (w == 660) {
            dev.fzkc.fzhud.gui.ModsScreen.devShow(1);   // the HUD tab
            mc.displayGuiScreen(mods = new dev.fzkc.fzhud.gui.ModsScreen(null));
        }
        if (w == 680) shot(mc, "hudlink_mods_hud");
        if (w == 682) mods.devScroll(10000);
        if (w == 700) shot(mc, "hudlink_mods_hud_end");
        if (w == 702) {
            dev.fzkc.fzhud.gui.ModsScreen.devShow(0);
            mods.devQuery("VC");
        }
        if (w == 720) shot(mc, "hudlink_mods_search_vc");
        if (w == 722) mods.devQuery("Discord");
        if (w == 740) shot(mc, "hudlink_mods_search_discord");
        if (w == 745) {
            mc.displayGuiScreen(null);
            drain();
            // the launcher goes away
            try { client.close(); } catch (Exception ignored) { }
        }
        if (w == 760) {
            check("connection gone: flags false", !LauncherLink.wantsDvc() && !LauncherLink.drawsToasts() && !LauncherLink.connected());
            check("connection gone: still no VC HUD in the game", noVcHud());
            shot(mc, "hudlink_after");
        }
        if (w == 850) {
            List<JsonObject> l = drain();
            check("reconnected", connections == 2 && LauncherLink.connected());
            check("reconnect: hello, state, dvc", first(l, "hello") != null && first(l, "state") != null && first(l, "dvc") != null);
            check("reconnect: legacy not sent again", count(l, "legacy") == 0);
            JsonObject d = last(l, "dvc");
            check("reconnect without hud: dvc off", d != null && !d.get("on").getAsBoolean() && d.getAsJsonArray("members").size() == 0);
            check("reconnect without hud: not asked", !LauncherLink.wantsDvc());
        }
        if (w == 980) {
            check("reconnected without hud: no Discord wanted (after the moment)", !DiscordVoice.wanted() && !DiscordVoice.devRunning());
            LOG.info("hudlink RESULT pass=" + pass + " fail=" + fail);
            try { server.close(); } catch (Exception ignored) { }
            mc.shutdown();
        }
    }
}
