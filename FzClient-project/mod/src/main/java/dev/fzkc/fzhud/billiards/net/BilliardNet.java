package dev.fzkc.fzhud.billiards.net;

import com.google.gson.JsonObject;
import dev.fzkc.fzhud.integration.FzUsers;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The worker's /bl/ routes, off the client thread: one daemon thread works a queue, answers come back on the client
 * thread (addScheduledTask). The billiards session is its own (/bl/hello, proven with a Mojang session join like
 * the cosmetics), so it never touches the launcher's voice chat session.
 */
public final class BilliardNet {
    public static final Logger LOG = LogManager.getLogger("FzClient-Billiards");
    /** The game's own connection. */
    public static final BilliardNet MAIN = new BilliardNet(null, null);
    /** Dev check: proof by serverId "dead" + uuid (only a local test worker with a fake Mojang accepts it). */
    public static volatile boolean devMode = Boolean.getBoolean("fzclient.bildev");

    public interface Done {
        /** r = the answer ({error} for a refusal), null when the worker could not be reached. On the client thread. */
        void done(JsonObject r);
    }

    private static final class Job {
        final String path;
        final JsonObject body;
        final Done done;

        Job(String path, JsonObject body, Done done) {
            this.path = path;
            this.body = body;
            this.done = done;
        }
    }

    /** Test instances play as this name / account instead of the game's session. */
    private final String fixedName;
    private final UUID fixedId;
    private final LinkedBlockingQueue<Job> jobs = new LinkedBlockingQueue<Job>();
    private Thread thread;
    private volatile String sid;
    public volatile String uuid = "", name = "";
    /** No Microsoft account (or the proof failed for good): online play is off. */
    public volatile boolean offline;
    /** Sent with hello: whether others can invite me. */
    public volatile boolean invites = true;
    private volatile long backoffUntil;
    private int fails;
    /** After a refused proof (Mojang or the verifier had a hiccup): no new joinServer before this time. */
    private volatile long proofUntil;
    private static final long PROOF_WAIT_MS = 5 * 60_000L;
    /** Answers go here instead of the client thread (headless tests); null = addScheduledTask. */
    public java.util.concurrent.ConcurrentLinkedQueue<Runnable> inbox;

    public BilliardNet(String fixedName, UUID fixedId) {
        this.fixedName = fixedName;
        this.fixedId = fixedId;
    }

    public boolean hasSession() {
        return sid != null;
    }

    /** Forget the session (a new one is made on the next call). */
    public void reset() {
        sid = null;
        offline = false;
        proofUntil = 0;
        jobs.clear();
    }

    /** Dev check: nothing is sent, the paths are only written down here (the gate test must not reach a worker). */
    public static volatile boolean devNoNet;
    public static final java.util.List<String> devCalls = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());

    public void call(String path, JsonObject body, Done done) {
        if (devNoNet) {
            devCalls.add(path + (body != null && body.has("away") ? " away=" + body.get("away") : ""));
            return;
        }
        synchronized (this) {
            if (thread == null || !thread.isAlive()) {
                thread = new Thread(this::loop, "FzClient-Billiards" + (fixedName == null ? "" : "-" + fixedName));
                thread.setDaemon(true);
                thread.start();
            }
        }
        jobs.add(new Job(path, body == null ? new JsonObject() : body, done));
    }

    private void loop() {
        while (true) {
            Job j;
            try {
                j = jobs.poll(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                return;
            }
            if (j == null) continue;
            JsonObject r = null;
            try {
                long wait = backoffUntil - System.currentTimeMillis();
                if (wait > 0) Thread.sleep(wait);
                r = run(j);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable e) {
                LOG.info("billiards: " + j.path + " failed: " + e);
                r = null;
            }
            if (r == null) {
                fails++;
                backoffUntil = System.currentTimeMillis() + Math.min(15000L, 1000L << Math.min(4, fails));
            } else {
                fails = 0;
                backoffUntil = 0;
            }
            final JsonObject answer = r;
            if (j.done != null) deliver(() -> j.done.done(answer));
        }
    }

    private void deliver(Runnable r) {
        if (inbox != null) inbox.add(r);
        else Minecraft.getMinecraft().addScheduledTask(r);
    }

    private JsonObject run(Job j) throws Exception {
        if (offline) return error("account");
        if (sid == null && !hello()) return failure();
        JsonObject b = copy(j.body);
        b.addProperty("sid", sid);
        JsonObject r = FzUsers.post(j.path, b);
        if (r != null && "auth".equals(str(r, "error"))) {   // the session ran out (or another hello replaced it): once more
            sid = null;
            if (!hello()) return failure();
            b.addProperty("sid", sid);
            r = FzUsers.post(j.path, b);
        }
        return r;
    }

    /** Why hello failed: no account, a refused proof (wait, do not retry joinServer at once), or no answer (null). */
    private JsonObject failure() {
        if (offline) return error("account");
        return System.currentTimeMillis() < proofUntil ? error("proof") : null;
    }

    /** Proves the account to the worker and keeps the new sid. false = not now (or offline: never). */
    private boolean hello() throws Exception {
        if (System.currentTimeMillis() < proofUntil) return false;
        String n;
        String serverId;
        UUID id;
        if (fixedName != null) {
            n = fixedName;
            id = fixedId;
            serverId = "dead" + id.toString().replace("-", "");
        } else {
            Minecraft mc = Minecraft.getMinecraft();
            net.minecraft.util.Session s = mc.getSession();
            com.mojang.authlib.GameProfile profile = s == null ? null : s.getProfile();
            if (profile == null || profile.getId() == null) {
                offline = true;
                return false;
            }
            n = profile.getName();
            id = profile.getId();
            if (devMode) {
                serverId = "dead" + id.toString().replace("-", "");
            } else {
                String token = s.getToken();
                if (token == null || token.length() < 20) {   // offline (cracked) account: nothing can be proven
                    offline = true;
                    return false;
                }
                serverId = new BigInteger(130, new SecureRandom()).toString(16);
                try {
                    mc.getSessionService().joinServer(profile, token, serverId);
                } catch (Exception e) {
                    LOG.info("billiards: joinServer failed (" + e + "), next try in 5 min");
                    proofUntil = System.currentTimeMillis() + PROOF_WAIT_MS;
                    return false;
                }
            }
        }
        JsonObject b = new JsonObject();
        b.addProperty("name", n);
        b.addProperty("serverId", serverId);
        b.addProperty("invites", invites);
        JsonObject r = FzUsers.post("/bl/hello", b);
        if (r == null) return false;
        if (r.has("sid")) {
            sid = r.get("sid").getAsString();
            uuid = str(r, "uuid");
            name = str(r, "name");
            return true;
        }
        if ("proof".equals(str(r, "error"))) {
            LOG.info("billiards: the worker did not accept the proof");
            if (fixedName != null || devMode) offline = true;
            else proofUntil = System.currentTimeMillis() + PROOF_WAIT_MS;
        }
        return false;
    }

    private static JsonObject error(String code) {
        JsonObject o = new JsonObject();
        o.addProperty("error", code);
        return o;
    }

    private static JsonObject copy(JsonObject o) {
        JsonObject c = new JsonObject();
        for (java.util.Map.Entry<String, com.google.gson.JsonElement> e : o.entrySet()) c.add(e.getKey(), e.getValue());
        return c;
    }

    public static String str(JsonObject o, String k) {
        return o != null && o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    public static int num(JsonObject o, String k, int def) {
        try {
            return o != null && o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsInt() : def;
        } catch (RuntimeException e) {
            return def;
        }
    }
}
