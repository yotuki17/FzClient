package dev.fzkc.fzhud.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.feature.LauncherLink;
import dev.fzkc.fzhud.hud.DiscordVcHud;
import dev.fzkc.fzhud.hud.FzVcHud;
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
 * Dev check (-Dfzclient.uitest=hudlink): a tiny fake launcher (a ServerSocket inside the test) that the mod connects
 * to. Checks hello / state / dvc, then says it draws the VC HUDs ("hud") and checks that the game hides them, that a
 * change goes out again and that nothing goes out while nothing changes, then drops the connection and checks they
 * come back. Pictures: screenshots/hudlink_*.png. Made-up people only (Fuzuki_flan17, Steve).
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
    private static int pass, fail;

    private static void check(String what, boolean ok) {
        if (ok) pass++;
        else fail++;
        LOG.info("hudlink " + (ok ? "PASS " : "FAIL ") + what);
    }

    private static FzVcHud fzVc() {
        for (HudElement e : FzHud.elements) if (e instanceof FzVcHud) return (FzVcHud) e;
        return null;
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

    static void tick(Minecraft mc, int w) {
        DiscordVcHud dvc = DiscordVcHud.instance;
        FzVcHud fz = fzVc();
        if (w == 20) {
            dvc.enabled = true;
            if (fz != null) fz.enabled = true;
            voice(false);
            startServer();
        }
        if (w == 80) {
            List<JsonObject> l = drain();
            check("connected", LauncherLink.connected() && connections == 1);
            JsonObject hello = first(l, "hello");
            check("hello first with hud:1", !l.isEmpty() && "hello".equals(l.get(0).get("t").getAsString())
                    && hello != null && hello.has("hud") && hello.get("hud").getAsInt() == 1);
            check("hello token", hello != null && token.equals(hello.get("token").getAsString()));
            JsonObject st = first(l, "state");
            check("state has active/fs/excl (excl false: windowed)", st != null && st.has("active") && st.has("fs")
                    && st.has("excl") && !st.get("excl").getAsBoolean());
            JsonObject d = last(l, "dvc");
            LOG.info("hudlink dvc " + d);
            check("dvc sent after connecting", d != null);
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
                JsonObject o = d.getAsJsonObject("opts");
                check("opts", o != null && o.has("avatar") && o.has("names") && o.has("users") && o.has("max") && o.has("self")
                        && o.has("header") && o.has("opacity") && o.has("pill"));
                check("no token in dvc", !d.toString().toLowerCase().contains("token"));
            }
            // FzClient VC: a room, as the launcher sends it
            sendToMod("{\"t\":\"vc\",\"enabled\":true,\"me\":{\"uuid\":\"u1\",\"name\":\"Fuzuki_flan17\"},\"room\":{\"id\":\"r1\","
                    + "\"title\":\"テスト部屋\",\"owner\":{\"uuid\":\"u1\",\"name\":\"Fuzuki_flan17\"},\"members\":[{\"uuid\":\"u1\","
                    + "\"name\":\"Fuzuki_flan17\"},{\"uuid\":\"u2\",\"name\":\"Steve\"}]},\"talking\":[\"u2\"]}");
        }
        if (w == 100) {
            check("old launcher (no hud yet): game draws Discord VC", dvc.active() && !LauncherLink.drawsDvc() && dvc.movable());
            check("old launcher (no hud yet): game draws FzClient VC", fz != null && fz.active() && !LauncherLink.drawsVc());
            shot(mc, "hudlink_before");
        }
        if (w == 110) {
            drain();
            sendToMod("{\"t\":\"hud\",\"dvc\":true,\"vc\":true,\"toast\":true}");
        }
        if (w == 125) {
            List<JsonObject> l = drain();
            check("dvc sent again after hud", count(l, "dvc") == 1);
            check("launcher draws: flags", LauncherLink.drawsDvc() && LauncherLink.drawsVc() && LauncherLink.drawsToasts());
            check("Discord VC hidden in game", !dvc.active() && !dvc.movable() && dvc.launcherNote() != null);
            check("FzClient VC hidden in game", fz != null && !fz.active() && !fz.movable() && fz.launcherNote() != null);
        }
        if (w == 140) shot(mc, "hudlink_hidden");
        if (w == 145) drain();
        if (w == 165) {
            check("nothing sent while nothing changed (1 s)", count(drain(), "dvc") == 0);
            voice(true);   // now I talk and Steve does not
        }
        if (w == 170) {
            List<JsonObject> l = drain();
            JsonObject d = last(l, "dvc");
            check("one dvc for the change", count(l, "dvc") == 1);
            check("change sent: me talking, Steve not", d != null
                    && d.getAsJsonArray("members").get(0).getAsJsonObject().get("talking").getAsBoolean()
                    && !d.getAsJsonArray("members").get(1).getAsJsonObject().get("talking").getAsBoolean());
        }
        if (w == 175) mc.displayGuiScreen(new dev.fzkc.fzhud.gui.EditScreen(null));
        if (w == 195) shot(mc, "hudlink_editor");
        if (w == 200) mc.displayGuiScreen(new dev.fzkc.fzhud.gui.SettingsScreen(dvc, null));
        if (w == 220) shot(mc, "hudlink_settings");
        if (w == 225) {
            mc.displayGuiScreen(null);
            drain();
            // the launcher goes away
            try { client.close(); } catch (Exception ignored) { }
        }
        if (w == 240) {
            check("connection gone: flags false", !LauncherLink.drawsDvc() && !LauncherLink.drawsVc() && !LauncherLink.drawsToasts());
            check("connection gone: Discord VC drawn by the game again", dvc.active() && dvc.movable() && dvc.launcherNote() == null);
            check("connection gone: FzClient VC movable again", fz != null && fz.movable() && fz.launcherNote() == null);
            shot(mc, "hudlink_after");
        }
        if (w == 330) {
            List<JsonObject> l = drain();
            check("reconnected", connections == 2 && LauncherLink.connected());
            check("reconnect: hello, state, dvc", first(l, "hello") != null && first(l, "state") != null && first(l, "dvc") != null);
            check("reconnect without hud: game keeps drawing", dvc.active());
            // the HUD switched off: on false
            dvc.enabled = false;
        }
        if (w == 340) {
            JsonObject d = last(drain(), "dvc");
            check("HUD off: dvc on false, no members", d != null && !d.get("on").getAsBoolean() && d.getAsJsonArray("members").size() == 0);
            LOG.info("hudlink RESULT pass=" + pass + " fail=" + fail);
            try { server.close(); } catch (Exception ignored) { }
            mc.shutdown();
        }
    }
}
