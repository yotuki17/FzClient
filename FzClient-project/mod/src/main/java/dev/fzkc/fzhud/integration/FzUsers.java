package dev.fzkc.fzhud.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetworkPlayerInfo;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who else plays with FzClient: a tiny shared list on the FzClient users server (a Cloudflare Worker, see
 * fzusers/worker.js). Only Minecraft UUIDs and "last seen" times are stored there.
 * <ul>
 *   <li>"hello" every 5 minutes while the game runs: you are using FzClient (switchable in FzClient Branding);</li>
 *   <li>"check" for the players in your tab list (each UUID at most every 2 minutes): the ones using FzClient
 *       get the FzClient logo next to their name tag and in the tab list.</li>
 * </ul>
 * Everything runs on one background thread; the game only reads the finished set.
 */
public final class FzUsers {
    private FzUsers() {}

    /** The Worker's address (workers.dev). Empty = feature off. */
    static final String ENDPOINT = System.getProperty("fzclient.endpoint", "https://fzclient-users.fuzuki-yozakura.workers.dev");
    public static final String ENDPOINT_URL = ENDPOINT;

    private static final Set<UUID> users = Collections.synchronizedSet(new HashSet<UUID>());
    private static final Map<UUID, Long> checkedAt = new HashMap<UUID, Long>();
    private static volatile List<UUID> lobby = new ArrayList<UUID>();
    private static Thread thread;
    private static long helloAt;
    private static boolean saidHello;
    /** What the server last confirmed for /profile (null = not yet this session), and when to try again. */
    private static Boolean profileSent;
    private static long profileRetryAt;
    /** The account the above belong to: switching accounts in the game starts them over. */
    private static UUID sentFor;
    /**
     * Tester or above (a level role in FzClient's Discord server): "serverId|token" from the last /profile answer, the
     * token being "fzt1.uuid.expiry.nonce.signature", or null. A plain "tester": true is not enough, only the server's
     * signature counts, and only on the answer to our own request (nonce = the serverId we sent).
     */
    private static volatile String testerToken;
    /** When /profile last went through: a tester asks again every 12 hours, so the 2-day token never runs out. */
    private static long profileOkAt;
    /** The token last checked and what came out (checking the signature every frame would be wasteful). */
    private static volatile String checkedToken;
    private static volatile boolean checkedOk;
    private static volatile long checkedUntil;
    private static volatile UUID checkedFor;

    /** The users server's public key for tester tokens (X.509, base64). Its private key is the worker's TESTER_KEY. */
    private static final String TESTER_PUB = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAvQvWdOZrQ3554N+gm6LFFmbFqG0YRUIOo18yGZ+Wa1Kd89WqojOljiQlGjDZkrJ4N0JBHApgvaGYVxuyIFH/WqX+lq/zgd/Wuu6VLedfpaczYWBibcpqXgBgEtqGfA7pDamlilba7MhOFZDxGLEkVXRfLDUQcujMaG/8HGUiAMWyNl0uOG9rVBauI8UmSvhMdk3njvX7IbtnW/yqTSYArCaDkDRWE5WXYbG3iNKlEHHiLmGuBFt28ailrvRydLTdqW6GcTQCEfqWLWrhEEfnJj1hJaeMDoVMx4HpSn8b0D05DGix8UuuirFxopIgRJpMmqz9COTv1P8NB2ndBojo2wIDAQAB";

    /**
     * Tester-only features (Watchlist, /where) check this: a token signed by the users server, for the account you are
     * playing as, not expired. False until the server has answered.
     */
    public static boolean tester() {
        String t = testerToken;
        if (t == null) return false;
        UUID me = currentId();
        if (me == null) return false;
        if (!t.equals(checkedToken) || !me.equals(checkedFor)) {
            checkedOk = false;
            checkedUntil = 0;
            int bar = t.indexOf('|');
            String nonce = bar < 0 ? "" : t.substring(0, bar);
            String[] p = t.substring(bar + 1).split("\\.");
            if (p.length == 5 && "fzt1".equals(p[0]) && p[1].equals(hex(me)) && !nonce.isEmpty() && p[3].equals(nonce)) {
                try {
                    long exp = Long.parseLong(p[2]) * 1000L;
                    java.security.PublicKey key = java.security.KeyFactory.getInstance("RSA").generatePublic(
                            new java.security.spec.X509EncodedKeySpec(java.util.Base64.getDecoder().decode(TESTER_PUB)));
                    java.security.Signature s = java.security.Signature.getInstance("SHA256withRSA");
                    s.initVerify(key);
                    s.update((p[0] + "." + p[1] + "." + p[2] + "." + p[3]).getBytes(StandardCharsets.UTF_8));
                    if (s.verify(java.util.Base64.getDecoder().decode(p[4]))) {
                        checkedOk = true;
                        checkedUntil = exp;
                    }
                } catch (Throwable ignored) {
                    // malformed: not a tester
                }
            }
            checkedFor = me;
            checkedToken = t;
        }
        return checkedOk && System.currentTimeMillis() < checkedUntil;
    }

    private static UUID currentId() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc.getSession() != null && mc.getSession().getProfile() != null ? mc.getSession().getProfile().getId() : null;
    }

    /** True when this player was seen using FzClient (your own player is always true). */
    public static boolean uses(UUID id) {
        if (id == null) return false;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null && id.equals(mc.thePlayer.getUniqueID())) return true;
        return Modules.fzUsersOthers.get() && users.contains(id);
    }

    /** Like uses(), but also when the FzClient logo for others is turned off (cosmetics still need to know). */
    public static boolean isUser(UUID id) {
        if (id == null) return false;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null && id.equals(mc.thePlayer.getUniqueID())) return true;
        return users.contains(id);
    }

    /** Whether others are checked at all: for the logo, or for showing their cosmetics. */
    private static boolean checkOthers() {
        return Modules.fzUsersOthers.get() || (Modules.cosmetics.enabled && Modules.cosOthers.get());
    }

    /** The players seen using FzClient (from the last checks of your tab list). */
    public static List<UUID> known() {
        synchronized (users) {
            return new ArrayList<UUID>(users);
        }
    }

    /** Client tick: hands the current tab list to the background thread and starts it once. */
    private static int listTicks;

    public static void tick() {
        if (ENDPOINT.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        // the list is sent every 5 seconds: gathering it twice a second is plenty
        if (++listTicks % 10 == 0 && mc.getNetHandler() != null && mc.thePlayer != null && checkOthers()) {
            List<UUID> ids = new ArrayList<UUID>();
            for (NetworkPlayerInfo info : mc.getNetHandler().getPlayerInfoMap()) {
                if (info.getGameProfile() != null && info.getGameProfile().getId() != null) ids.add(info.getGameProfile().getId());
            }
            lobby = ids;
        }
        if (thread == null) {
            thread = new Thread(FzUsers::loop, "FzClient-Users");
            thread.setDaemon(true);
            thread.start();
        }
    }

    private static void loop() {
        while (true) {
            try {
                Thread.sleep(5000L);
                long now = System.currentTimeMillis();
                Minecraft mc = Minecraft.getMinecraft();
                UUID me = mc.getSession() != null && mc.getSession().getProfile() != null ? mc.getSession().getProfile().getId() : null;

                if (me != null && !me.equals(sentFor)) {   // another account now (FzClient's account switcher)
                    sentFor = me;
                    testerToken = null;
                    profileOkAt = 0;
                    profileSent = null;
                    profileRetryAt = 0;
                    helloAt = 0;
                    saidHello = false;
                }

                // "I am using FzClient" (or, after the switch was turned off, "forget me")
                if (me != null) {
                    if (Modules.fzUsersShowMe.get()) {
                        if (now - helloAt > 5 * 60 * 1000L) {
                            post("/hello", one(me));
                            helloAt = now;
                            saidHello = true;
                        }
                    } else if (saidHello) {
                        post("/bye", one(me));
                        saidHello = false;
                        helloAt = 0;
                    }
                }

                // proven, once per start and whenever the switch changes: "using FzClient since" for the Discord
                // bot's /fzclient, and whether others may see it (hidden when the switch is off)
                if (me != null && now >= profileRetryAt) {
                    boolean show = Modules.fzUsersShowMe.get();
                    boolean refresh = testerToken != null && now - profileOkAt > 12 * 60 * 60 * 1000L;   // keep the tester token fresh
                    if (profileSent == null || profileSent != show || refresh) {
                        profileRetryAt = now + 10 * 60 * 1000L;
                        if (sendProfile(show)) {
                            profileSent = show;
                            profileOkAt = now;
                            profileRetryAt = 0;
                        }
                    }
                }

                // who in this lobby uses FzClient
                if (!checkOthers()) continue;
                List<UUID> ask = new ArrayList<UUID>();
                for (UUID id : lobby) {
                    Long t = checkedAt.get(id);
                    if (t == null || now - t > 2 * 60 * 1000L) ask.add(id);
                    if (ask.size() >= 300) break;
                }
                if (ask.isEmpty()) continue;
                JsonArray arr = new JsonArray();
                for (UUID id : ask) arr.add(new JsonPrimitive(hex(id)));
                JsonObject body = new JsonObject();
                body.add("uuids", arr);
                JsonObject r = post("/check", body);
                if (r == null || !r.has("users")) continue;
                Set<String> on = new HashSet<String>();
                for (JsonElement e : r.getAsJsonArray("users")) on.add(e.getAsString());
                for (UUID id : ask) {
                    checkedAt.put(id, now);
                    if (on.contains(hex(id))) users.add(id);
                    else users.remove(id);
                }
                if (checkedAt.size() > 5000) checkedAt.clear();
            } catch (InterruptedException e) {
                return;
            } catch (Throwable ignored) {
                // offline / server down: keep what we know and try again later
            }
        }
    }

    private static JsonObject one(UUID id) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", hex(id));
        return o;
    }

    private static String hex(UUID id) {
        return id.toString().replace("-", "");
    }

    /** POST JSON to the FzClient users server; the answer as JSON (null when it is not JSON). */
    /** POST /profile, proven with a Mojang session join like the cosmetics (offline accounts: nothing to prove). */
    private static boolean sendProfile(boolean show) {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            com.mojang.authlib.GameProfile profile = mc.getSession().getProfile();
            String token = mc.getSession().getToken();
            if (profile == null || profile.getId() == null || token == null || token.length() < 20) return true;
            String serverId = new java.math.BigInteger(130, new java.security.SecureRandom()).toString(16);
            mc.getSessionService().joinServer(profile, token, serverId);
            JsonObject body = new JsonObject();
            body.addProperty("name", profile.getName());
            body.addProperty("serverId", serverId);
            body.addProperty("show", show);
            long asked = System.currentTimeMillis();
            JsonObject r = post("/profile", body);
            // linked to Discord (cosmetics need it): the answer of a newer server, nothing said = nothing changes
            if (r != null && r.has("linked")) dev.fzkc.fzhud.cosmetic.Cosmetics.answer(profile.getId(), r.get("linked").getAsBoolean(), asked);
            // tester-only features: only the signed token counts (checked in tester())
            if (r != null && r.has("ok")) {
                testerToken = r.has("tester_token") && r.get("tester_token").isJsonPrimitive()
                        ? serverId + "|" + r.get("tester_token").getAsString() : null;
            }
            return r != null && r.has("ok");
        } catch (Throwable e) {
            return false;
        }
    }

    public static JsonObject post(String path, JsonObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(ENDPOINT + path).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("User-Agent", "FzClient/" + dev.fzkc.fzhud.feature.Branding.VERSION);
        OutputStream out = c.getOutputStream();
        try {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        if (in == null) return null;
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
            String text = new String(buf.toByteArray(), StandardCharsets.UTF_8).trim();
            return text.startsWith("{") ? new JsonParser().parse(text).getAsJsonObject() : null;
        } finally {
            in.close();
            c.disconnect();
        }
    }
}
