package dev.fzkc.fzhud.util;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.Config;
import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Dev check (-Dfzclient.uitest=splitmig): Chat and Overlay split into Translate, Chat Alerts, Recruit Pickup, Discord
 * Relay and Cheat Detection. With -Dfzclient.splitfile=1 the test game was started with an old-style config (made by
 * the test script, the real one is backed up and put back after): the values written under "chat" / "playerstats"
 * must have arrived in the new modules, with Chat's OFF carried over. Then, in memory only: Config.migrateSplit on
 * hand-made JSON, preset codes from before the split (FZ2 and FZ1), new codes (marker, nothing personal), and which
 * module switches each feature now. Nothing goes to the network.
 */
public final class SplitMigrationTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int pass, fail;

    private SplitMigrationTest() {}

    private static void check(String what, boolean ok, Object got) {
        if (ok) pass++; else fail++;
        LOG.info("splitmig " + (ok ? "PASS " : "FAIL ") + what + " (got " + got + ")");
    }

    public static void tick(Minecraft mc, int w) {
        if (w != 40) return;
        // presets() loads old codes (Chat OFF reaches Translate, Chat Alerts, ...): put every module back afterwards,
        // or the test game would keep them OFF and later checks (hychat's translator) would see that
        java.util.Map<dev.fzkc.fzhud.config.Module, Boolean> on = new java.util.HashMap<dev.fzkc.fzhud.config.Module, Boolean>();
        java.util.Map<dev.fzkc.fzhud.config.Setting, com.google.gson.JsonElement> vals = new java.util.HashMap<dev.fzkc.fzhud.config.Setting, com.google.gson.JsonElement>();
        java.util.List<dev.fzkc.fzhud.config.Module> all = new java.util.ArrayList<dev.fzkc.fzhud.config.Module>(Modules.FEATURES);
        all.addAll(dev.fzkc.fzhud.FzHud.elements);
        for (dev.fzkc.fzhud.config.Module m : all) {
            on.put(m, m.enabled);
            for (dev.fzkc.fzhud.config.Setting s : m.settings) vals.put(s, s.save());
        }
        try {
            if ("1".equals(System.getProperty("fzclient.splitfile"))) fromFile();
            migrateJson();
            presets();
            gates();
        } catch (Throwable t) {
            LOG.error("splitmig FAIL (exception)", t);
            fail++;
        } finally {
            for (java.util.Map.Entry<dev.fzkc.fzhud.config.Module, Boolean> e : on.entrySet()) e.getKey().enabled = e.getValue();
            for (java.util.Map.Entry<dev.fzkc.fzhud.config.Setting, com.google.gson.JsonElement> e : vals.entrySet()) e.getKey().load(e.getValue());
            Config.save();
        }
        LOG.info("splitmig result: " + pass + " pass, " + fail + " fail");
        mc.shutdown();
    }

    /** The values the test script wrote in the old places (see the script): loaded at start into the new modules. */
    private static void fromFile() {
        check("file: Chat stays OFF", !Modules.chat.enabled, Modules.chat.enabled);
        check("file: Translate OFF like Chat", !Modules.translate.enabled, Modules.translate.enabled);
        check("file: Chat Alerts OFF like Chat", !Modules.chatAlerts.enabled, Modules.chatAlerts.enabled);
        check("file: Recruit Pickup OFF like Chat", !Modules.recruit.enabled, Modules.recruit.enabled);
        check("file: Discord Relay OFF like Chat", !Modules.relay.enabled, Modules.relay.enabled);
        check("file: Cheat Detection ON like Overlay", Modules.cheatDetect.enabled, Modules.cheatDetect.enabled);
        check("file: trmode 1", Modules.trMode.index == 1, Modules.trMode.index);
        check("file: trtarget 3", Modules.trTarget.index == 3, Modules.trTarget.index);
        check("file: romaji off", !Modules.romajiOn.get(), Modules.romajiOn.get());
        check("file: relay url", "https://example.invalid/hook".equals(Modules.relayUrl.get()), Modules.relayUrl.get().length() + " chars");
        check("file: relay switch", Modules.relayOn.get(), Modules.relayOn.get());
        check("file: recruit switch", Modules.recruitOn.get(), Modules.recruitOn.get());
        check("file: recruit words", "bw".equals(Modules.recruitWords.get()), Modules.recruitWords.get());
        check("file: mention words", "fuzu".equals(Modules.chatMentionWords.get()), Modules.chatMentionWords.get());
        check("file: void sound 2", Modules.bwVoidSound.index == 2, Modules.bwVoidSound.index);
        check("file: popup time 30", Math.abs(Modules.chatPopupTime.get() - 30) < 1e-6, Modules.chatPopupTime.get());
        check("file: cheat threshold 20", Math.abs(Modules.cheatThreshold.get() - 20) < 1e-6, Modules.cheatThreshold.get());
        check("file: cheat sound", Modules.cheatSound.get(), Modules.cheatSound.get());
        check("file: chat setting kept (timestamps)", Modules.chatTimestamps.get(), Modules.chatTimestamps.get());
        // nothing sends while the module is off
        check("file: relay not active (module off)", !Modules.partyRelayEnabled(), Modules.partyRelayEnabled());
        check("file: recruit not active (module off)", !Modules.recruitEnabled(), Modules.recruitEnabled());
    }

    private static JsonObject json(String s) {
        return new JsonParser().parse(s).getAsJsonObject();
    }

    private static void migrateJson() {
        JsonObject mods = json("{\"chat\":{\"enabled\":false,\"settings\":{\"trmode\":1,\"relayurl\":\"x\",\"recruit\":true,"
                + "\"mentionwords\":\"a\",\"smooth\":false,\"unknownkey\":5}},\"playerstats\":{\"enabled\":true,\"settings\":{\"cheatthreshold\":20,\"tab\":false}}}");
        Config.migrateSplit(mods);
        JsonObject tr = mods.getAsJsonObject("translate");
        check("json: translate made", tr != null, mods.entrySet().size());
        check("json: translate OFF", tr != null && !tr.get("enabled").getAsBoolean(), tr);
        check("json: trmode carried", tr != null && tr.getAsJsonObject("settings").get("trmode").getAsInt() == 1, tr);
        check("json: relay url carried", "x".equals(mods.getAsJsonObject("relay").getAsJsonObject("settings").get("relayurl").getAsString()), mods.get("relay"));
        check("json: recruit carried", mods.getAsJsonObject("recruit").getAsJsonObject("settings").get("recruit").getAsBoolean(), mods.get("recruit"));
        check("json: mention words to alerts", "a".equals(mods.getAsJsonObject("chatalerts").getAsJsonObject("settings").get("mentionwords").getAsString()), mods.get("chatalerts"));
        check("json: chat-only key not copied", !tr.getAsJsonObject("settings").has("smooth") && !tr.getAsJsonObject("settings").has("unknownkey"), tr);
        JsonObject cd = mods.getAsJsonObject("cheatdetect");
        check("json: cheat threshold carried, ON", cd.get("enabled").getAsBoolean() && cd.getAsJsonObject("settings").get("cheatthreshold").getAsInt() == 20
                && !cd.getAsJsonObject("settings").has("tab"), cd);
        check("json: old chat left alone", mods.getAsJsonObject("chat").getAsJsonObject("settings").has("trmode"), mods.get("chat"));
        String once = mods.toString();
        // a second start: the new modules exist, nothing changes (even when the old values differ now)
        mods.getAsJsonObject("chat").getAsJsonObject("settings").addProperty("trmode", 0);
        String before2 = mods.toString();
        Config.migrateSplit(mods);
        check("json: second run changes nothing", mods.toString().equals(before2) && !once.equals(before2), "same=" + mods.toString().equals(before2));
        JsonObject none = json("{\"fullbright\":{\"enabled\":true}}");
        Config.migrateSplit(none);
        check("json: no chat, no new modules", none.entrySet().size() == 1, none.entrySet().size());
        JsonObject broken = json("{\"chat\":5,\"playerstats\":{\"enabled\":\"maybe\",\"settings\":[]}}");
        Config.migrateSplit(broken);
        check("json: broken file does not throw", !broken.has("translate") && broken.has("cheatdetect"), broken);
    }

    // ------------------------------------------------------------------ preset codes

    private static void header(ByteArrayOutputStream out, String id, int type) {
        int v = Presets.hash21(id) << 3 | type;
        out.write(v >>> 16);
        out.write(v >>> 8);
        out.write(v);
    }

    /** An FZ2 code by hand, as a version from before the split would write it (no marker, old ids). */
    private static String legacyCode(boolean marker) {
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int n = 0;
        if (marker) { header(e, Presets.SPLIT_MARK, 0); n++; }
        header(e, "m:chat", 1); n++;                                  // Chat OFF
        header(e, "chat.trmode", 4); e.write(1); n++;                 // trmode = 1
        header(e, "chat.recruit", 2); n++;                            // recruit switch on
        header(e, "chat.timestamps", 2); n++;                         // a setting that stayed in Chat
        header(e, "playerstats.cheatthreshold", 4); e.write(19); n++; // 1 + 19 * 1 = 20
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(n);
        byte[] b = e.toByteArray();
        body.write(b, 0, b.length);
        body.write(0);   // no HUD positions
        byte[] raw = body.toByteArray();
        byte[] out = new byte[raw.length + 1];
        out[0] = 0x02;
        System.arraycopy(raw, 0, out, 1, raw.length);
        return Presets.PREFIX2 + Base64.getUrlEncoder().withoutPadding().encodeToString(out);
    }

    private static Object path(JsonObject root, String... keys) {
        JsonObject o = root;
        for (int i = 0; i < keys.length - 1; i++) {
            if (o == null || !o.has(keys[i]) || !o.get(keys[i]).isJsonObject()) return null;
            o = o.getAsJsonObject(keys[i]);
        }
        return o != null && o.has(keys[keys.length - 1]) ? o.get(keys[keys.length - 1]).getAsString() : null;
    }

    /** Every entry hash in an FZ2 code (to see what it holds without knowing the setting). */
    private static Set<Integer> hashes(String code) throws Exception {
        byte[] d = Base64.getUrlDecoder().decode(code.substring(Presets.PREFIX2.length()));
        byte[] body;
        if ((d[0] & 0xFF) == 0x82) {
            java.util.zip.Inflater inf = new java.util.zip.Inflater(true);
            inf.setInput(d, 1, d.length - 1);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            while (!inf.finished()) {
                int k = inf.inflate(buf);
                if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                o.write(buf, 0, k);
            }
            body = o.toByteArray();
        } else {
            body = java.util.Arrays.copyOfRange(d, 1, d.length);
        }
        int[] at = {0};
        int count = varint(body, at);
        Set<Integer> out = new HashSet<Integer>();
        for (int i = 0; i < count; i++) {
            int h = (body[at[0]] & 0xFF) << 16 | (body[at[0] + 1] & 0xFF) << 8 | (body[at[0] + 2] & 0xFF);
            at[0] += 3;
            out.add(h >>> 3);
            int type = h & 7;
            if (type == 4) varint(body, at);
            else if (type == 5) at[0] += 3;
            else if (type == 7) {
                int len = varint(body, at);   // read first: "at[0] += varint(...)" would add to the old position
                at[0] += len;
            }
        }
        return out;
    }

    private static int varint(byte[] b, int[] at) {
        int v = 0, shift = 0;
        while (true) {
            int x = b[at[0]++] & 0xFF;
            v |= (x & 0x7F) << shift;
            if ((x & 0x80) == 0) return v;
            shift += 7;
        }
    }

    private static void presets() throws Exception {
        JsonObject old = Presets.parse(legacyCode(false));
        check("code: legacy parses", old != null, old);
        check("code: chat.trmode -> translate", "1".equals(path(old, "m", "translate", "s", "trmode")), old);
        check("code: chat.recruit -> recruit", "true".equals(path(old, "m", "recruit", "s", "recruit")), old);
        check("code: chat.timestamps stays chat", "true".equals(path(old, "m", "chat", "s", "timestamps")), old);
        check("code: cheat threshold -> cheatdetect", "20.0".equals(path(old, "m", "cheatdetect", "s", "cheatthreshold")), path(old, "m", "cheatdetect", "s", "cheatthreshold"));
        check("code: Chat OFF -> split modules OFF", "false".equals(path(old, "m", "translate", "e")) && "false".equals(path(old, "m", "chatalerts", "e"))
                && "false".equals(path(old, "m", "recruit", "e")) && "false".equals(path(old, "m", "relay", "e")), old);
        check("code: Overlay not off -> cheatdetect untouched", path(old, "m", "cheatdetect", "e") == null, path(old, "m", "cheatdetect", "e"));
        JsonObject nw = Presets.parse(legacyCode(true));
        check("code: with marker, Chat OFF is Chat only", path(nw, "m", "translate", "e") == null && "false".equals(path(nw, "m", "chat", "e")), nw);

        // FZ1 (JSON) codes are all from before the split
        byte[] js = "{\"v\":1,\"m\":{\"chat\":{\"e\":false,\"s\":{\"trmode\":1,\"partysound\":false}},\"playerstats\":{\"s\":{\"cheatsound\":true}}}}".getBytes(StandardCharsets.UTF_8);
        java.util.zip.Deflater def = new java.util.zip.Deflater(9, true);
        def.setInput(js);
        def.finish();
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        while (!def.finished()) z.write(buf, 0, def.deflate(buf));
        JsonObject fz1 = Presets.parse(Presets.PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(z.toByteArray()));
        check("code: FZ1 trmode -> translate", "1".equals(path(fz1, "m", "translate", "s", "trmode")), fz1);
        check("code: FZ1 partysound -> chatalerts, OFF", "false".equals(path(fz1, "m", "chatalerts", "s", "partysound")) && "false".equals(path(fz1, "m", "chatalerts", "e")), fz1);
        check("code: FZ1 cheatsound -> cheatdetect", "true".equals(path(fz1, "m", "cheatdetect", "s", "cheatsound")), fz1);

        // a new code: the marker, and none of the personal things
        String keepUrl = Modules.relayUrl.value, keepKey = Modules.trDeeplKey.value, keepWords = Modules.chatMentionWords.value;
        boolean keepRelay = Modules.relayOn.value, keepRelayMod = Modules.relay.enabled;
        Modules.relayUrl.value = "https://example.invalid/secret";
        Modules.relayOn.value = true;
        Modules.relay.enabled = false;
        Modules.trDeeplKey.value = "deepl-test-key";
        Modules.chatMentionWords.value = "myname";
        String code = Presets.export();
        Set<Integer> hs = hashes(code);
        check("export: has the split marker", hs.contains(Presets.hash21(Presets.SPLIT_MARK)), hs.size() + " entries");
        check("export: no webhook URL", !hs.contains(Presets.hash21("relay.relayurl")) && !hs.contains(Presets.hash21("chat.relayurl")), "");
        check("export: no relay switch / module", !hs.contains(Presets.hash21("relay.relay")) && !hs.contains(Presets.hash21("m:relay")), "");
        check("export: no DeepL key", !hs.contains(Presets.hash21("translate.deeplkey")), "");
        check("export: no mention words", !hs.contains(Presets.hash21("chatalerts.mentionwords")), "");
        check("export: text has no secret", !code.contains("secret") && !new String(Base64.getUrlDecoder().decode(code.substring(4)), StandardCharsets.ISO_8859_1).contains("example.invalid"), "");
        JsonObject back = Presets.parse(code);
        check("export: round trip keeps the marker meaning (no forced OFF)", back != null && (path(back, "m", "translate", "e") == null || Objects.equals(path(back, "m", "translate", "e"), String.valueOf(Modules.translate.enabled))), back == null ? null : back.get("m"));
        // loading an old code keeps your own relay and key
        Presets.apply(old);
        check("apply: relay URL kept", "https://example.invalid/secret".equals(Modules.relayUrl.value), "");
        check("apply: relay switch kept", Modules.relayOn.value && !Modules.relay.enabled, Modules.relayOn.value + "/" + Modules.relay.enabled);
        check("apply: DeepL key kept", "deepl-test-key".equals(Modules.trDeeplKey.value), "");
        check("apply: old code's trmode", Modules.trMode.index == 1, Modules.trMode.index);
        check("apply: old code's Chat OFF reaches Translate", !Modules.translate.enabled && !Modules.chatAlerts.enabled, Modules.translate.enabled);
        Modules.relayUrl.value = keepUrl;
        Modules.trDeeplKey.value = keepKey;
        Modules.chatMentionWords.value = keepWords;
        Modules.relayOn.value = keepRelay;
        Modules.relay.enabled = keepRelayMod;
    }

    // ------------------------------------------------------------------ which switch turns what off

    private static boolean call(Class<?> c, String name) throws Exception {
        java.lang.reflect.Method m = c.getDeclaredMethod(name);
        m.setAccessible(true);
        return (Boolean) m.invoke(null);
    }

    private static void gates() throws Exception {
        boolean c = Modules.chat.enabled, t = Modules.translate.enabled, a = Modules.chatAlerts.enabled, d = Modules.cheatDetect.enabled,
                s = Modules.stats.enabled, ro = Modules.romajiOn.value, tr = Modules.translatorOn.value, co = Modules.cheatOn.value;
        Modules.romajiOn.value = true;
        Modules.translatorOn.value = true;
        Modules.cheatOn.value = true;
        Modules.chat.enabled = false;
        Modules.translate.enabled = true;
        check("gate: Chat OFF, Translate ON -> romaji on", call(dev.fzkc.fzhud.chat.Romaji.class, "on"), "");
        check("gate: Chat OFF, Translate ON -> translator on", Modules.translatorEnabled(), "");
        Modules.translate.enabled = false;
        check("gate: Translate OFF -> romaji off", !call(dev.fzkc.fzhud.chat.Romaji.class, "on"), "");
        check("gate: Translate OFF -> translator off", !Modules.translatorEnabled(), "");
        Modules.stats.enabled = false;
        Modules.cheatDetect.enabled = true;
        check("gate: Overlay OFF, Cheat Detection ON -> detecting", call(dev.fzkc.fzhud.anticheat.AntiCheat.class, "featureOn"), "");
        Modules.stats.enabled = true;
        Modules.cheatDetect.enabled = false;
        check("gate: Cheat Detection OFF -> not detecting", !call(dev.fzkc.fzhud.anticheat.AntiCheat.class, "featureOn"), "");
        inviteGates();
        Modules.chat.enabled = c;
        Modules.translate.enabled = t;
        Modules.chatAlerts.enabled = a;
        Modules.cheatDetect.enabled = d;
        Modules.stats.enabled = s;
        Modules.romajiOn.value = ro;
        Modules.translatorOn.value = tr;
        Modules.cheatOn.value = co;
    }

    private static Object field(Class<?> c, String name) throws Exception {
        java.lang.reflect.Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    private static void setField(Class<?> c, String name, Object v) throws Exception {
        java.lang.reflect.Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, v);
    }

    /** Requests queued for the invite stats line, and party popups waiting or shown; both emptied. */
    private static int[] drainInvite() throws Exception {
        java.util.Collection<?> req = (java.util.Collection<?>) field(dev.fzkc.fzhud.stats.ChatStats.class, "REQUESTS");
        java.util.Collection<?> wait = (java.util.Collection<?>) field(dev.fzkc.fzhud.chat.RequestPopup.class, "waiting");
        int[] n = {req.size(), wait.size() + (field(dev.fzkc.fzhud.chat.RequestPopup.class, "active") != null ? 1 : 0)};
        req.clear();
        wait.clear();
        setField(dev.fzkc.fzhud.chat.RequestPopup.class, "active", null);
        return n;
    }

    /**
     * The Overlay's invite stats line has its own switch and must not need Chat Alerts ON; the invite sound and popup
     * belong to Chat Alerts. Stats.onHypixel is made to answer yes for this world only (put back after), and the
     * queued name is taken out again before ChatStats would look it up.
     */
    private static void inviteGates() throws Exception {
        Minecraft mc = Minecraft.getMinecraft();
        boolean inv = Modules.statsChatInvite.value, pp = Modules.chatPopupParty.value, snd = Modules.chatInviteSound.value;
        drainInvite();
        String ip = mc.getCurrentServerData() == null ? null : mc.getCurrentServerData().serverIP;
        String brand = mc.thePlayer == null ? null : mc.thePlayer.getClientBrand();
        setField(dev.fzkc.fzhud.stats.Stats.class, "hyIp", ip);
        setField(dev.fzkc.fzhud.stats.Stats.class, "hyBrand", brand);
        setField(dev.fzkc.fzhud.stats.Stats.class, "hyAnswer", true);
        dev.fzkc.fzhud.chat.BedwarsAlerts bw = new dev.fzkc.fzhud.chat.BedwarsAlerts();
        String msg = "§9§m-----------------------------------------------------\n§6[MVP§c++§6] Alex §ehas invited you to join their party!\n"
                + "§eYou have 60 seconds to accept. §6Click here to join!\n§9§m-----------------------------------------------------";
        try {
            Modules.chatPopupParty.value = true;
            Modules.chatInviteSound.value = false;
            Modules.statsChatInvite.value = true;
            Modules.stats.enabled = true;

            Modules.chatAlerts.enabled = false;
            bw.onChat(new net.minecraftforge.client.event.ClientChatReceivedEvent((byte) 0, new net.minecraft.util.ChatComponentText(msg)));
            int[] n = drainInvite();
            check("gate: Chat Alerts OFF, Overlay invite line ON -> stats line still asked", n[0] == 1, n[0]);
            check("gate: Chat Alerts OFF -> no invite popup", n[1] == 0, n[1]);

            Modules.chatAlerts.enabled = true;
            bw.onChat(new net.minecraftforge.client.event.ClientChatReceivedEvent((byte) 0, new net.minecraft.util.ChatComponentText(msg)));
            n = drainInvite();
            check("gate: both ON -> stats line and popup", n[0] == 1 && n[1] == 1, n[0] + "/" + n[1]);

            Modules.statsChatInvite.value = false;
            bw.onChat(new net.minecraftforge.client.event.ClientChatReceivedEvent((byte) 0, new net.minecraft.util.ChatComponentText(msg)));
            n = drainInvite();
            check("gate: invite line switch OFF -> no stats line, popup stays", n[0] == 0 && n[1] == 1, n[0] + "/" + n[1]);

            Modules.statsChatInvite.value = true;
            Modules.stats.enabled = false;
            bw.onChat(new net.minecraftforge.client.event.ClientChatReceivedEvent((byte) 0, new net.minecraft.util.ChatComponentText(msg)));
            n = drainInvite();
            check("gate: Overlay OFF -> no stats line", n[0] == 0 && n[1] == 1, n[0] + "/" + n[1]);

            Modules.chatAlerts.enabled = false;
            bw.onChat(new net.minecraftforge.client.event.ClientChatReceivedEvent((byte) 0, new net.minecraft.util.ChatComponentText(msg)));
            n = drainInvite();
            check("gate: both OFF -> nothing", n[0] == 0 && n[1] == 0, n[0] + "/" + n[1]);
        } finally {
            drainInvite();
            setField(dev.fzkc.fzhud.stats.Stats.class, "hyIp", new String("\u0000recheck"));   // next call works it out again
            setField(dev.fzkc.fzhud.stats.Stats.class, "hyAnswer", false);
            Modules.statsChatInvite.value = inv;
            Modules.chatPopupParty.value = pp;
            Modules.chatInviteSound.value = snd;
        }
    }
}
