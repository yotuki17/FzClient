package dev.fzkc.fzhud.stats;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.Modules;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bed Wars winstreaks of players who hide theirs from the Hypixel API, estimated by Aurora (Bordic's public
 * winstreak tracker, no key). Only asked for when the Hypixel numbers have no streak, and in the overlay only for
 * players above the star / FKDR floor in the settings; /pv always asks. One answer is kept for the rest of the game
 * (and at least a few minutes); the requests go out one at a time, at most one every 1.2 s.
 * The estimate is put into the counters as "wse" and shown with a "~" in front ({@link Game#ws}).
 */
public final class WsEstimate {
    private WsEstimate() {}

    private static final long KEEP_MS = 3 * 60_000L, RETRY_MS = 90_000L, GAP_MS = 1200L;
    private static final int MAX_QUEUED = 24;

    private static final class Entry {
        /** "overall", "eight_one", "four_four" ... -> streak; empty when Aurora knows nothing; null before the answer. */
        volatile Map<String, Long> values;
        /** Aurora says its overall number is checked (it saw the real one), not only worked out from games. */
        volatile boolean accurate;
        volatile long at, failedAt;
        volatile int game = Integer.MIN_VALUE;
        volatile boolean loading;
    }

    private static final Map<UUID, Entry> CACHE = new ConcurrentHashMap<>();
    private static final AtomicInteger queued = new AtomicInteger();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FzClient-WsEstimate");
        t.setDaemon(true);
        return t;
    });
    private static volatile long lastRequest;
    private static final org.apache.logging.log4j.Logger LOG = org.apache.logging.log4j.LogManager.getLogger("FzClient-Stats");

    /** DevTest: answers by UUID instead of asking Aurora (null = ask for real). */
    public static volatile Map<UUID, String> devAnswers;
    /** DevTest: how many requests were sent (or answered from devAnswers). */
    public static final AtomicInteger devRequests = new AtomicInteger();

    public static boolean on() {
        return Modules.stats.enabled && Modules.statsWsEstimate.get();
    }

    /**
     * The counters with the estimate added as "wse" when the Hypixel numbers have no streak (else {@code c} itself).
     * force: /pv (no star / FKDR floor). Asks Aurora in the background when there is no answer for this game yet.
     */
    public static Map<String, Long> with(PlayerData d, Game g, Game.Mode m, Map<String, Long> c, boolean force) {
        if (g != Game.BEDWARS || d == null || d.nicked || c == null || c.isEmpty() || c.get("ws") != null || !on()) return c;
        if (!force && !worth(d)) return c;
        Entry e = request(d.id);
        Long v = value(e, m);
        if (v == null) return c;
        Map<String, Long> out = new HashMap<>(c);
        out.put("wse", v);
        return Collections.unmodifiableMap(out);
    }

    /** Above the floor set in the settings (the overall Bed Wars star and FKDR). */
    static boolean worth(PlayerData d) {
        Map<String, Long> bw = d.of(Game.BEDWARS);
        Long star = bw.get("star"), fk = bw.get("fk"), fd = bw.get("fd");
        if (star == null || star < Modules.statsWsMinStar.get()) return false;
        double fkdr = (fk == null ? 0 : fk) / (double) Math.max(1, fd == null ? 0 : fd);
        return fkdr + 1e-9 >= Modules.statsWsMinFkdr.get();
    }

    /** /pv: ask now (when not known for this game yet). */
    public static void prefetch(UUID id) {
        if (on() && id != null && id.version() == 4) request(id);
    }

    /** True while the answer for this player is still on its way. */
    public static boolean loading(UUID id) {
        Entry e = id == null ? null : CACHE.get(id);
        return e != null && e.loading;
    }

    /** The estimate known for this player and mode (null: none / not yet), without asking. */
    public static Long peek(UUID id, Game.Mode m) {
        Entry e = id == null ? null : CACHE.get(id);
        return e == null ? null : value(e, m);
    }

    /** DevTest: how many streaks the answer for this player held (-1: no answer yet). */
    public static int devKnown(UUID id) {
        Entry e = id == null ? null : CACHE.get(id);
        Map<String, Long> v = e == null ? null : e.values;
        return v == null ? -1 : v.size();
    }

    /** DevTest: forget everything (also answers still loading are dropped from the cache). */
    public static void devReset() {
        CACHE.clear();
        devRequests.set(0);
    }

    public static void clear() {
        CACHE.values().removeIf(e -> !e.loading);
    }

    private static Long value(Entry e, Game.Mode m) {
        Map<String, Long> v = e.values;
        if (v == null || v.isEmpty()) return null;
        String k = "overall";
        if (m != null && !m.overall() && m.prefixes.length > 0) {
            k = m.prefixes[0].endsWith("_") ? m.prefixes[0].substring(0, m.prefixes[0].length() - 1) : m.prefixes[0];
        }
        Long n = v.get(k);
        if (n == null) return null;
        // Aurora answers 0 for what it does not know: only a checked overall 0 is a real 0
        if (n <= 0 && !("overall".equals(k) && e.accurate)) return null;
        return n;
    }

    private static Entry request(UUID id) {
        Entry e = CACHE.computeIfAbsent(id, k -> new Entry());
        long now = System.currentTimeMillis();
        int game = GamePhase.game();
        boolean fresh = e.values != null && (e.game == game || now - e.at < KEEP_MS);
        if (fresh || e.loading || now - e.failedAt < RETRY_MS || queued.get() >= MAX_QUEUED) return e;
        e.loading = true;
        queued.incrementAndGet();
        POOL.execute(() -> {
            try {
                load(id, e, game);
            } finally {
                e.loading = false;
                queued.decrementAndGet();
                Sessions.version++;   // the /pv window builds its cards again
            }
        });
        return e;
    }

    private static void load(UUID id, Entry e, int game) {
        String hex = id.toString().replace("-", "");
        try {
            Map<UUID, String> dev = devAnswers;
            String body;
            if (dev != null) {
                body = dev.get(id);
                if (body == null) throw new java.io.IOException("Aurora: no answer (test)");
            } else {
                long wait = lastRequest + GAP_MS - System.currentTimeMillis();
                if (wait > 0) Thread.sleep(wait);
                lastRequest = System.currentTimeMillis();
                body = Http.get("Aurora", "https://api.bordic.xyz/v2/player/winstreak?player=" + hex, null, null);
            }
            devRequests.incrementAndGet();
            JsonObject o = new JsonParser().parse(body).getAsJsonObject();
            Map<String, Long> out = new HashMap<>();
            JsonElement ok = o.get("success");
            if (ok == null || !ok.isJsonPrimitive() || ok.getAsBoolean()) {
                for (Map.Entry<String, JsonElement> f : o.entrySet()) {
                    String k = f.getKey();
                    JsonElement v = f.getValue();
                    if (!k.endsWith("_winstreak") || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) continue;
                    out.put(k.substring(0, k.length() - "_winstreak".length()), (long) v.getAsDouble());
                }
                JsonElement acc = o.get("overall_accurate");
                e.accurate = acc != null && acc.isJsonPrimitive() && acc.getAsBoolean();
            }
            e.values = out;
            e.at = System.currentTimeMillis();
            e.game = game;
            e.failedAt = 0;
        } catch (Http.Status s) {
            if (s.code == 404) {   // a player Aurora does not track
                e.values = new HashMap<>();
                e.at = System.currentTimeMillis();
                e.game = game;
            } else {
                e.failedAt = System.currentTimeMillis();
                LOG.info("winstreak estimate: {}", s.getMessage());
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            e.failedAt = System.currentTimeMillis();
            LOG.info("winstreak estimate: {}", String.valueOf(ex.getMessage()));
        }
    }
}
