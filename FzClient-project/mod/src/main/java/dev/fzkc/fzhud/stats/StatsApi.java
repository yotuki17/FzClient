package dev.fzkc.fzhud.stats;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.util.Lang;
import dev.fzkc.fzhud.Modules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Fetches player stats in the background and keeps them for a while.
 * Sources (chosen in the Overlay settings, one for games and one for lobbies): the official Hypixel API (key,
 * every game), Urchin's copy of it (Coral key with the Hypixel or Player Data permission), Bedlify's cache of it (no key) or Bordic's public cache (no key, Bed Wars / Duels / SkyWars).
 * When the chosen one cannot answer, Bordic does. Many players at once go to Bordic in one request.
 */
public final class StatsApi {
    private StatsApi() {}

    private static final long FRESH_MS = 10 * 60_000L, RETRY_MS = 90_000L;
    private static final int MAX_QUEUED = 40;

    private static final class Entry {
        volatile PlayerData data;
        volatile long failedAt;
        volatile String error;
        volatile boolean loading;
        /** The data came from a quiet fetch (Levelhead in a lobby): not in the history yet, no key top-up asked. */
        volatile boolean quiet;
    }

    private static final Map<UUID, Entry> CACHE = new ConcurrentHashMap<>();
    private static final AtomicInteger queued = new AtomicInteger();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "FzClient-Stats");
        t.setDaemon(true);
        return t;
    });
    /** Hypixel answered 429 (or the key is wrong): stay on Bordic until this time. */
    private static volatile long hypixelPausedUntil;
    private static volatile String hypixelProblem;

    /** Where stats come from (the order of the choices in the settings). */
    enum Source {
        HYPIXEL("Hypixel"), BORDIC("Bordic"), BEDLIFY("Bedlify"), URCHIN("Urchin");
        final String label;

        Source(String label) { this.label = label; }

        /** How complete the data is: Hypixel, Bedlify and Urchin know every game, Bordic only a few. */
        int rank() { return this == BORDIC ? 0 : 1; }

        static int rankOf(String label) { return "Bordic".equals(label) ? 0 : 1; }
    }

    /** Bedlify did not answer: use Bordic until this time. */
    private static volatile long bedlifyPausedUntil;

    /** The source chosen for where you are now (lobby or game). */
    static Source chosen(boolean forCommand) {
        int i = !forCommand && Stats.lobby ? Modules.statsLobbySource.get() : Modules.statsSource.get();
        Source[] all = Source.values();
        return all[Math.max(0, Math.min(all.length - 1, i))];
    }

    /** The source that will really be asked (the chosen one, unless it has no key or is paused). */
    static Source effective(boolean forCommand) {
        Source s = chosen(forCommand);
        long now = System.currentTimeMillis();
        if (s == Source.HYPIXEL && !useHypixel()) return Source.BORDIC;
        if (s == Source.BEDLIFY && now < bedlifyPausedUntil) return Source.BORDIC;
        if (s == Source.URCHIN && !useUrchin()) return Source.BORDIC;
        return s;
    }

    /** True when the cached copy should be replaced: too old, or from a weaker source than the one in use now. */
    private static boolean stale(PlayerData d, long now) {
        if (d == null || d.fetchedAt < refreshedAt) return true;
        // a fresh copy fetched with a key because Bordic's was old: kept for the same 30 minutes
        long fresh = !"Bordic".equals(d.source) && effective(false) == Source.BORDIC ? BORDIC_MAX_AGE : FRESH_MS;
        if (now - d.fetchedAt > fresh) return true;
        return Source.rankOf(d.source) < effective(false).rank() && now - d.fetchedAt > 60_000L;
    }

    /** Cached stats (can be a few minutes old) or null; asks for them in the background when missing or old. */
    public static PlayerData get(UUID id, String name) {
        Entry e = CACHE.computeIfAbsent(id, k -> new Entry());
        long now = System.currentTimeMillis();
        PlayerData d = e.data;
        boolean old = stale(d, now);
        if (!old) promote(id, name, e);
        if (old && !e.loading && now - e.failedAt > RETRY_MS && queued.get() < MAX_QUEUED) {
            e.loading = true;
            queued.incrementAndGet();
            POOL.execute(() -> {
                try {
                    load(id, name, e, effective(false));
                } finally {
                    e.loading = false;
                    queued.decrementAndGet();
                }
            });
        }
        return d;
    }

    /** Fetches now (unless the cached copy is under a minute old) and hands the result to the game thread. */
    public static void fetch(UUID id, String name, Consumer<PlayerData> done, Consumer<String> failed) {
        Entry e = CACHE.computeIfAbsent(id, k -> new Entry());
        PlayerData d = e.data;
        Source src = effective(true);
        if (d != null && System.currentTimeMillis() - d.fetchedAt < 60_000L && Source.rankOf(d.source) >= src.rank()) {
            done.accept(d);
            return;
        }
        POOL.execute(() -> {
            load(id, name, e, src);
            PlayerData r = e.data;   // a failed refresh keeps the older copy, which is still worth showing
            String err = e.error;
            net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(() -> {
                if (r != null) done.accept(r);
                else failed.accept(err == null ? "?" : err);
            });
        });
    }

    /** /pv: a copy fetched fresh this recently is shown again (several clicks on the chat buttons, one request). */
    private static final long PV_REUSE_MS = 30_000L, PV_FORCE_MS = 3_000L;
    /** When each player was last fetched fresh for /pv. */
    private static final Map<UUID, Long> pvAt = new ConcurrentHashMap<>();
    private static final org.apache.logging.log4j.Logger LOG = org.apache.logging.log4j.LogManager.getLogger("FzClient-Stats");
    /** DevTest: every request fails as if offline. */
    public static volatile boolean devOffline;
    /** DevTest: how many /pv refreshes were sent. */
    public static final AtomicInteger devPvLoads = new AtomicInteger();

    /** DevTest: puts made-up stats into the cache (with devOffline nothing else is fetched). */
    public static void devPut(PlayerData d) {
        CACHE.computeIfAbsent(d.id, k -> new Entry()).data = d;
    }

    /** DevTest: the next /pv of this player is not served from the last refresh or failure. */
    public static void devForget(UUID id) {
        pvAt.remove(id);
        pvFail.remove(id);
    }

    /**
     * /pv: fetches this one player again now, past the cache (and past Bordic's or Bedlify's copy when a key is set
     * and "Bordic fresh" is on). The answer goes into the cache, so the overlay shows it too. On the game thread,
     * done gets the data and null, or, when the refresh failed, the older cached copy and why; failed is called only
     * when there is nothing to show.
     */
    public static void fetchFresh(UUID id, String name, java.util.function.BiConsumer<PlayerData, String> done, Consumer<String> failed) {
        fetchFresh(id, name, false, done, failed);
    }

    /** force: the refresh button, which does not take the copy of the last 30 seconds (only of the last 3). */
    public static void fetchFresh(UUID id, String name, boolean force, java.util.function.BiConsumer<PlayerData, String> done, Consumer<String> failed) {
        Entry e = CACHE.computeIfAbsent(id, k -> new Entry());
        long now = System.currentTimeMillis();
        PlayerData d = e.data;
        Long last = pvAt.get(id);
        if (d != null && last != null && now - last < (force ? PV_FORCE_MS : PV_REUSE_MS)) {
            LOG.info("pv refresh {}: reused ({} ms old, {})", name, now - d.fetchedAt, d.source);
            done.accept(d, null);
            return;
        }
        String[] lastFail = pvFail.get(id);
        if (d != null && lastFail != null && now - Long.parseLong(lastFail[0]) < PV_FAIL_MS) {
            // failed a moment ago: the older copy again, no new request
            LOG.info("pv refresh {}: failed recently, not asked again ({})", name, lastFail[1]);
            done.accept(d, lastFail[1]);
            return;
        }
        Pending p = new Pending(done, failed);
        synchronized (pvPending) {
            List<Pending> waiting = pvPending.get(id);
            if (waiting != null) {
                // already being fetched for /pv: answered together, one request
                waiting.add(p);
                LOG.info("pv refresh {}: joined the request in flight", name);
                return;
            }
            waiting = new ArrayList<>();
            waiting.add(p);
            pvPending.put(id, waiting);
        }
        Source src = freshSource(now, force);
        // a key is set for commands but paused (wrong key): Bordic's copy is then not what was asked for
        boolean keyWanted = src == Source.HYPIXEL || src == Source.URCHIN
                || chosen(true) == Source.HYPIXEL && !hypixelKey().isEmpty();
        POOL.execute(() -> {
            devPvLoads.incrementAndGet();
            PlayerData before = e.data;
            // fetched into its own entry, so a load of the overlay at the same time cannot mix with this answer
            Entry mine = new Entry();
            mine.data = before;
            boolean claimed = !e.loading;   // keeps the overlay from asking for this player at the same time
            if (claimed) e.loading = true;
            PlayerData r = null;
            String err = null;
            boolean ok = false;
            try {
                load(id, name, mine, src, true);
                r = mine.data;
                err = mine.error;
                if (r != before && r != null) {
                    e.data = r;   // the tab list and overlay get it too
                    e.error = null;
                }
                // a key was asked but its answer did not come (Bordic's copy came instead, or it was older than the
                // one already shown, which then stayed): not refreshed
                boolean keyFailed = keyWanted && r != null && (r == before || "Bordic".equals(r.source));
                if (keyFailed && err == null) {
                    String hp = hypixelProblem();
                    err = hp != null ? Lang.t(hp) : (src == Source.BORDIC ? Source.HYPIXEL : src).label + ": no answer";
                }
                // a new copy, or Bordic's answer was older than the one already shown (nothing newer exists then)
                ok = r != null && !keyFailed && (r != before || err == null && mine.failedAt > 0);
                if (!ok && r == null) {
                    e.failedAt = mine.failedAt;
                    e.error = err;
                }
            } catch (RuntimeException ex) {
                err = String.valueOf(ex.getMessage());
            } finally {
                if (claimed) e.loading = false;
                if (ok) {
                    pvAt.put(id, System.currentTimeMillis());
                    pvFail.remove(id);
                } else {
                    pvFail.put(id, new String[]{String.valueOf(System.currentTimeMillis()), err == null ? "?" : err});
                }
                List<Pending> all;
                synchronized (pvPending) {
                    all = pvPending.remove(id);
                }
                LOG.info("pv refresh {}: {} via {} ({}), {} waiting", name, ok ? "ok" : "failed", src.label,
                        ok ? r.source : err, all == null ? 0 : all.size());
                PlayerData show = r;
                String why = ok ? null : err == null ? "?" : err;
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(() -> {
                    if (all == null) return;
                    for (Pending q : all) {
                        if (show != null) q.done.accept(show, why);   // when not refreshed: the older copy, with why
                        else q.failed.accept(why);
                    }
                });
            }
        });
    }

    /** /pv: after a failed refresh, the older copy is shown again this long without a new request. */
    private static final long PV_FAIL_MS = 5_000L;
    /** When each player's /pv refresh last failed, and why. */
    private static final Map<UUID, String[]> pvFail = new ConcurrentHashMap<>();
    /** /pv refreshes in flight; another /pv for the same player waits for the same answer. */
    private static final Map<UUID, List<Pending>> pvPending = new java.util.HashMap<>();

    private static final class Pending {
        final java.util.function.BiConsumer<PlayerData, String> done;
        final Consumer<String> failed;

        Pending(java.util.function.BiConsumer<PlayerData, String> done, Consumer<String> failed) {
            this.done = done;
            this.failed = failed;
        }
    }

    /** Where /pv asks: the source for commands, or a key instead of a cache when "Bordic fresh" allows it. */
    private static Source freshSource(long now, boolean force) {
        if (chosen(true) == Source.HYPIXEL && pvHypixel(force)) return Source.HYPIXEL;
        Source s = effective(true);
        if ((s == Source.BORDIC || s == Source.BEDLIFY) && Modules.statsBordicFresh.get()) {
            Source k = pvHypixel(force) ? Source.HYPIXEL : useUrchin() ? Source.URCHIN : null;
            // shares the 30 a minute of the Bordic top-ups, well inside the key's limit
            if (k != null && topUpBudget(now)) return k;
        }
        return s;
    }

    /** Prefetch a whole list (tab list) in as few requests as possible. */
    public static void prefetch(List<UUID> ids, List<String> names) {
        prefetch(ids, names, false);
    }

    /**
     * Quiet prefetch (Levelhead in a lobby, players you may never meet): Bordic batches only, no key top-ups, nothing
     * written to the history. The copy is taken over normally (history, top-up) once a normal prefetch/get asks for it.
     */
    public static void prefetchQuiet(List<UUID> ids, List<String> names) {
        prefetch(ids, names, true);
    }

    /** A quiet copy wanted by a normal caller: record it in the history and ask for a fresh copy like accept would. */
    private static void promote(UUID id, String name, Entry e) {
        if (!e.quiet) return;
        e.quiet = false;
        PlayerData d = e.data;
        if (d == null || d.nicked) return;
        if ("Bordic".equals(d.source)) topUp(id, name, e, d);
        History.recordLater(d);   // (this runs on the game's thread, for a whole tab list at once)
    }

    /** Quiet fetches keep any copy up to 10 minutes, whatever source it came from (no rank upgrades). */
    private static boolean quietStale(PlayerData d, long now) {
        return d == null || d.fetchedAt < refreshedAt || now - d.fetchedAt > FRESH_MS;
    }

    /** DevTest: the last prefetch call (how many players, quiet or not) and how many calls there were. */
    public static volatile boolean devLastQuiet;
    public static volatile int devLastSize;
    public static final AtomicInteger devPrefetches = new AtomicInteger();

    private static void prefetch(List<UUID> ids, List<String> names, boolean quiet) {
        devLastQuiet = quiet;
        devLastSize = ids.size();
        devPrefetches.incrementAndGet();
        long now = System.currentTimeMillis();
        List<UUID> need = new ArrayList<>();
        List<String> needNames = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            Entry e = CACHE.computeIfAbsent(ids.get(i), k -> new Entry());
            PlayerData d = e.data;
            boolean old = quiet ? quietStale(d, now) : stale(d, now);
            if (!old && !quiet) promote(ids.get(i), names.get(i), e);
            if (old && !e.loading && now - e.failedAt > RETRY_MS) {
                e.loading = true;
                need.add(ids.get(i));
                needNames.add(names.get(i));
            }
        }
        if (need.isEmpty()) return;
        Source src = quiet ? Source.BORDIC : effective(false);
        if (src != Source.BORDIC) {
            // one request per player; the pool keeps it to two at a time
            for (int i = 0; i < need.size(); i++) {
                UUID id = need.get(i);
                String nm = needNames.get(i);
                Entry e = CACHE.get(id);
                if (queued.get() >= MAX_QUEUED) {
                    e.loading = false;
                    continue;
                }
                queued.incrementAndGet();
                POOL.execute(() -> {
                    try {
                        load(id, nm, e, src);
                    } finally {
                        e.loading = false;
                        queued.decrementAndGet();
                    }
                });
            }
            return;
        }
        for (int from = 0; from < need.size(); from += 50) {
            List<UUID> part = new ArrayList<>(need.subList(from, Math.min(need.size(), from + 50)));
            List<String> partNames = new ArrayList<>(needNames.subList(from, Math.min(need.size(), from + 50)));
            POOL.execute(() -> loadBatch(part, partNames, quiet));
        }
    }

    public static void clear() { CACHE.clear(); }

    /** Quiet copies (and failed lookups) untouched this long are dropped: strangers passing by in a lobby. */
    private static final long QUIET_KEEP_MS = 30 * 60_000L;

    /**
     * Drops quiet copies nobody asked for normally (Levelhead's nearby players in lobbies) and failed lookups that
     * have not been fetched or retried for 30 minutes, so hours in a busy lobby do not keep every passer-by.
     * Players still nearby are fetched again every 10 minutes (quietStale), so they are never dropped.
     */
    public static void evictQuiet() {
        long now = System.currentTimeMillis();
        CACHE.values().removeIf(e -> {
            if (e.loading) return false;
            PlayerData d = e.data;
            if (d != null && !e.quiet) return false;
            long last = Math.max(d == null ? 0 : d.fetchedAt, e.failedAt);
            return last > 0 && now - last > QUIET_KEEP_MS;
        });
    }

    /** Everything fetched before this time is old (/refresh). */
    private static volatile long refreshedAt;

    /** /refresh: forget errors and pauses and fetch everyone again (the old numbers stay shown until then). */
    public static void refresh() {
        refreshedAt = System.currentTimeMillis();
        hypixelPausedUntil = 0;
        hypixelReserveUntil = 0;
        hypixelRefused = false;
        hypixelProblem = null;
        bedlifyPausedUntil = 0;
        urchinPausedUntil = 0;
        urchinProblem = null;
        Guilds.refresh();
        WsEstimate.clear();
        toppedAt.clear();
        for (Entry e : CACHE.values()) {
            e.failedAt = 0;
            e.error = null;
        }
        NAMES.values().removeIf(v -> v == NONE);
    }

    /** Cached stats without asking for anything. */
    public static PlayerData peek(UUID id) {
        Entry e = CACHE.get(id);
        return e == null ? null : e.data;
    }

    /** True while a lookup for this player is still running. */
    public static boolean pending(UUID id) {
        Entry e = CACHE.get(id);
        return e != null && e.loading;
    }

    // ------------------------------------------------------------------ name -> UUID (Mojang), kept for the session

    private static final UUID NONE = new UUID(0, 0);
    private static final Map<String, UUID> NAMES = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> NAME_LOADING = new ConcurrentHashMap<>();
    /** Names whose lookup failed (not "unknown"), and when. */
    private static final Map<String, Long> NAME_FAILED = new ConcurrentHashMap<>();
    private static final String[] NAME_URLS = {
            "https://api.minecraftservices.com/minecraft/profile/lookup/name/",
            "https://api.mojang.com/users/profiles/minecraft/",
    };

    /**
     * The UUID for a name: from the tab list, else from Mojang (in the background; null until it is known).
     * {@link #nameUnknown} tells a name Mojang does not know apart from one still loading.
     */
    public static UUID uuidOf(String name) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (mc.thePlayer != null && mc.thePlayer.sendQueue != null) {
            net.minecraft.client.network.NetworkPlayerInfo i = mc.thePlayer.sendQueue.getPlayerInfo(name);
            if (i != null && i.getGameProfile().getId() != null) return i.getGameProfile().getId();
        }
        String k = name.toLowerCase(java.util.Locale.ROOT);
        UUID id = NAMES.get(k);
        if (id != null) return id == NONE ? null : id;
        Long failedAt = NAME_FAILED.get(k);
        if (failedAt != null && System.currentTimeMillis() - failedAt < 15_000L) return null;
        if (NAME_LOADING.putIfAbsent(k, Boolean.TRUE) == null) {
            POOL.execute(() -> {
                try {
                    UUID found = lookupNameOrThrow(name);
                    NAMES.put(k, found == null ? NONE : found);
                } catch (java.io.IOException failed) {
                    // Mojang is busy or said "slow down": not a nick. Asked again in a while
                    NAME_FAILED.put(k, System.currentTimeMillis());
                } finally {
                    NAME_LOADING.remove(k);
                }
            });
        }
        return null;
    }

    public static boolean nameUnknown(String name) {
        return NAMES.get(name.toLowerCase(java.util.Locale.ROOT)) == NONE;
    }

    /** Name -> UUID from Mojang right now (call off the game thread). */
    static UUID lookupName(String name) {
        try {
            return lookupNameOrThrow(name);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The same, telling "Mojang does not know this name" (null) apart from "the lookup failed" (exception).
     * A UUID already known in this session is used; Mojang's second address is asked when the first one fails.
     */
    static UUID lookupNameOrThrow(String name) throws java.io.IOException {
        UUID known = NAMES.get(name.toLowerCase(java.util.Locale.ROOT));
        if (known != null && known != NONE) return known;
        java.io.IOException last = null;
        for (String url : NAME_URLS) {
            try {
                String body = Http.get("Mojang", url + name, null, null);
                String id = PlayerData.str(new JsonParser().parse(body).getAsJsonObject(), "id");
                if (id == null || id.length() != 32) return null;
                UUID found = UUID.fromString(id.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5"));
                NAMES.put(name.toLowerCase(java.util.Locale.ROOT), found);
                return found;
            } catch (Http.Status s) {
                if (s.code == 404 || s.code == 204) return null;   // no such name
                last = s;
            } catch (java.io.IOException e) {
                last = e;
            } catch (RuntimeException e) {
                last = new java.io.IOException("Mojang: " + e);
            }
        }
        throw last;
    }

    /** Why the Hypixel key is not being used right now, or null. */
    public static String hypixelProblem() { return hypixelProblem != null ? hypixelProblem : urchinProblem; }

    /** Urchin (Coral key) said no or is rate limited: Bordic until this time. */
    private static volatile long urchinPausedUntil;
    private static volatile String urchinProblem;

    static boolean useUrchin() {
        return !Sessions.urchinKey().isEmpty() && System.currentTimeMillis() > urchinPausedUntil;
    }

    /**
     * The Hypixel player data through Urchin: /v3/hypixel/player (needs the key's "Hypixel" permission), else
     * /v3/player/profile (needs "Player Data"). A normal personal key may have neither; then Bordic for 30 minutes.
     * max_cache_age lets Urchin answer from its own copy, which saves Hypixel requests and works when Hypixel is down.
     */
    /** Urchin turned down max_cache_age=1m once: /pv asks with 10m for the rest of the session. */
    private static volatile boolean urchinNo1m;

    private static JsonObject urchinPlayer(String hex, boolean fresh) throws Exception {
        String key = Sessions.urchinKey();
        fresh = fresh && !urchinNo1m;
        String age = fresh ? "1m" : "10m";   // /pv: a copy at most a minute old
        boolean denied = false;
        try {
            String body = Http.get("Urchin", "https://api.urchin.gg/v3/hypixel/player?player=" + hex + "&max_cache_age=" + age, "X-API-Key", key);
            return Slim.parse(body);   // {"player": {...}} unchanged
        } catch (Http.Status st) {
            if (fresh && st.code >= 400 && st.code < 500 && st.code != 401 && st.code != 403 && st.code != 404 && st.code != 429) {
                urchinNo1m = true;   // "1m" not accepted: 10m from now on (this session)
                return urchinPlayer(hex, false);
            }
            if (st.code == 401 || st.code == 403) denied = true;
            else if (st.code != 404) throw st;
        }
        try {
            String body = Http.get("Urchin", "https://api.urchin.gg/v3/player/profile?player=" + hex + "&max_cache_age=" + age, "X-API-Key", key);
            JsonObject o = Slim.parse(body);
            JsonObject wrap = new JsonObject();
            JsonElement h = o.get("hypixel");
            if (h != null && h.isJsonObject()) {
                JsonObject hy = h.getAsJsonObject();
                JsonElement inner = hy.get("player");   // in case it is the whole Hypixel answer
                wrap.add("player", inner != null && inner.isJsonObject() ? inner : hy);
            }
            return wrap;   // no "player": not on Hypixel / nicked
        } catch (Http.Status st) {
            if (denied && (st.code == 401 || st.code == 403)) {
                urchinProblem = st.code == 401 ? "Urchin: API キーが違います" : "Urchin: このキーでは統計を取れません（Bordic を使います）";
                urchinPausedUntil = System.currentTimeMillis() + 30 * 60_000L;
            }
            throw st;
        }
    }

    static String hypixelKey() { return Modules.statsHypixelKey.get().trim(); }

    static boolean useHypixel() {
        long now = System.currentTimeMillis();
        return !hypixelKey().isEmpty() && now > hypixelPausedUntil && now > hypixelReserveUntil;
    }

    /**
     * /pv asks the key even while the tab list and overlay are held back by the limit: it is one request, asked for
     * by hand. Only a key Hypixel refused is left alone (until its pause is over, or the refresh button is pressed).
     */
    static boolean pvHypixel(boolean force) {
        return !hypixelKey().isEmpty() && (force || !hypixelRefused || System.currentTimeMillis() > hypixelPausedUntil);
    }

    /** The last pause came from a refused key (403), not from the limit. */
    private static volatile boolean hypixelRefused;
    /** The key has few requests left: the background lookups use Bordic until this time, so /pv still gets through. */
    private static volatile long hypixelReserveUntil;

    /** Hypixel's answer says how many requests are left and in how many seconds the count starts again (-1: not said). */
    static void onHypixelRate(int limit, int remaining, int reset) {
        if (remaining < 0 || reset < 0) return;
        int keep = limit > 0 ? Math.max(3, Math.min(30, limit / 10)) : 30;
        long now = System.currentTimeMillis();
        if (remaining > keep) return;
        if (now > hypixelReserveUntil) LOG.info("Hypixel key: {} of {} requests left, background lookups wait {} s", remaining, limit, reset);
        hypixelReserveUntil = now + Math.min(reset + 1, 300) * 1000L;
    }

    /** DevTest: background lookups and /pv may use the key now ("bg pv"). */
    public static String devKeyUse(int limit, int remaining, int reset) {
        hypixelReserveUntil = 0;
        onHypixelRate(limit, remaining, reset);
        boolean held = System.currentTimeMillis() <= hypixelReserveUntil;
        hypixelReserveUntil = 0;
        return held ? "held" : "free";
    }

    // ------------------------------------------------------------------ loading

    private static void load(UUID id, String name, Entry e, Source src) {
        load(id, name, e, src, false);
    }

    /** fresh: for /pv, ask Urchin for a newer copy than usual. */
    private static void load(UUID id, String name, Entry e, Source src, boolean fresh) {
        if (devOffline) {
            e.failedAt = System.currentTimeMillis();
            e.error = "offline (test)";
            return;
        }
        String hex = id.toString().replace("-", "");
        if (src == Source.HYPIXEL && (fresh || useHypixel())) {
            try {
                String body = Http.get("Hypixel", "https://api.hypixel.net/v2/player?uuid=" + hex, "API-Key", hypixelKey());
                accept(id, name, e, Slim.parse(body), "Hypixel");
                hypixelProblem = null;
                hypixelRefused = false;
                return;
            } catch (Http.Status s) {
                LOG.info("Hypixel key: HTTP {}{}", s.code, fresh ? " (/pv)" : "");
                if (s.code == 403) {
                    hypixelRefused = true;
                    hypixelProblem = "Hypixel API キーが無効です（期限切れかも）";
                    hypixelPausedUntil = System.currentTimeMillis() + 10 * 60_000L;
                } else if (s.code == 429) {
                    hypixelRefused = false;
                    hypixelProblem = "Hypixel API の回数制限に達しました";
                    hypixelPausedUntil = System.currentTimeMillis() + 60_000L;
                }
            } catch (Exception ignored) {
                // fall through to Bordic
            }
            if (fresh && Modules.statsBordicFresh.get()) src = Source.URCHIN;   // /pv: the other key before Bordic's older copy
        }
        if (src == Source.URCHIN && useUrchin()) {
            try {
                accept(id, name, e, urchinPlayer(hex, fresh), "Urchin");
                urchinProblem = null;
                return;
            } catch (Http.Status s) {
                if (s.code == 429) {
                    urchinProblem = "Urchin: 回数制限";
                    urchinPausedUntil = System.currentTimeMillis() + 60_000L;
                }
            } catch (Exception ignored) {
                // fall through to Bordic
            }
        }
        if (src == Source.BEDLIFY && System.currentTimeMillis() > bedlifyPausedUntil) {
            try {
                String body = Http.get("Bedlify", "https://api.bedlify.xyz/v1/player/cache?uuid=" + hex, null, null);
                JsonObject o = Slim.parse(body);
                if (!o.has("player") && o.has("stats")) {
                    // answered with the player object itself
                    JsonObject wrap = new JsonObject();
                    wrap.add("player", o);
                    o = wrap;
                }
                accept(id, name, e, o, "Bedlify");
                return;
            } catch (Exception ignored) {
                // Bedlify is down or slow: Bordic for a while
                bedlifyPausedUntil = System.currentTimeMillis() + 5 * 60_000L;
            }
        }
        try {
            // the batch form (POST) even for one player: the GET answer is kept by Cloudflare for up to a day on top
            // of Bordic's own copy, so it could show stats days old
            String body = Http.post("Bordic", "https://api.bordic.xyz/v3/cache/hypixel", "{\"uuids\":[\"" + hex + "\"]}", null, null);
            JsonElement one = Slim.parse(body).get(hex);
            if (one == null || !one.isJsonObject()) throw new java.io.IOException("Bordic: no data");
            // /pv already asked a key when it could: no second key request from here
            accept(id, name, e, one.getAsJsonObject(), "Bordic", !fresh);
        } catch (Exception ex) {
            e.failedAt = System.currentTimeMillis();
            e.error = ex.getMessage();
        }
    }

    private static void loadBatch(List<UUID> ids, List<String> names, boolean quiet) {
        try {
            StringBuilder sb = new StringBuilder("{\"uuids\":[");
            for (int i = 0; i < ids.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append('"').append(ids.get(i).toString().replace("-", "")).append('"');
            }
            sb.append("]}");
            String body = Http.post("Bordic", "https://api.bordic.xyz/v3/cache/hypixel", sb.toString(), null, null);
            JsonObject all = Slim.parse(body);
            for (int i = 0; i < ids.size(); i++) {
                UUID id = ids.get(i);
                Entry e = CACHE.get(id);
                JsonElement one = all.get(id.toString().replace("-", ""));
                if (one != null && one.isJsonObject()) accept(id, names.get(i), e, one.getAsJsonObject(), "Bordic", !quiet, quiet);
                else {
                    e.failedAt = System.currentTimeMillis();
                    e.error = "no data";
                }
            }
        } catch (Exception ex) {
            for (UUID id : ids) {
                Entry e = CACHE.get(id);
                e.failedAt = System.currentTimeMillis();
                e.error = ex.getMessage();
            }
        } finally {
            for (UUID id : ids) CACHE.get(id).loading = false;
        }
    }

    private static void accept(UUID id, String name, Entry e, JsonObject response, String source) {
        accept(id, name, e, response, source, true, false);
    }

    private static void accept(UUID id, String name, Entry e, JsonObject response, String source, boolean mayTopUp) {
        accept(id, name, e, response, source, mayTopUp, false);
    }

    private static void accept(UUID id, String name, Entry e, JsonObject response, String source, boolean mayTopUp,
                               boolean quiet) {
        JsonElement ok = response.get("success");
        if (ok != null && ok.isJsonPrimitive() && !ok.getAsBoolean()) {
            e.failedAt = System.currentTimeMillis();
            e.error = source + ": " + PlayerData.str(response, "cause");
            return;
        }
        JsonElement p = response.get("player");
        PlayerData d = p == null || !p.isJsonObject()
                ? PlayerData.nick(id, name, source)
                : PlayerData.parse(id, name, p.getAsJsonObject(), source);
        JsonElement at = response.get("lastUpdated");
        if (at != null && at.isJsonPrimitive()) {
            try {
                long t = at.getAsLong();
                if (t > 0 && t <= System.currentTimeMillis()) d.dataAt = t;   // how old the service's copy is
            } catch (Exception ignored) {
            }
        }
        if ("Bordic".equals(source) && !d.nicked) {
            PlayerData old = e.data;
            if (mayTopUp) topUp(id, name, e, d);   // a key user gets a fresh copy fetched either way
            if (old != null && !old.nicked && old.dataAt > d.dataAt) {
                // Bordic answered with an older copy than the one shown: keep showing the newer numbers
                // (failedAt holds the next Bordic request back for a while)
                e.failedAt = System.currentTimeMillis();
                e.error = null;
                return;
            }
        }
        e.data = d;
        e.error = null;
        e.quiet = quiet;
        if (!d.nicked && !quiet) History.record(d);
    }

    // ------------------------------------------------------------------ Bordic's copy too old: ask again with a key

    /** Bordic keeps its copies up to a day; older than this, the player is fetched again with a key. */
    private static final long BORDIC_MAX_AGE = 30 * 60_000L;
    /** When each player was last fetched again that way (once per 30 minutes each). */
    private static final Map<UUID, Long> toppedAt = new ConcurrentHashMap<>();
    /** Times of the last such requests: at most 30 a minute, well inside a personal Hypixel key's 300 per 5 minutes. */
    private static final java.util.ArrayDeque<Long> topUps = new java.util.ArrayDeque<>();

    private static synchronized boolean topUpBudget(long now) {
        while (!topUps.isEmpty() && now - topUps.peekFirst() > 60_000L) topUps.pollFirst();
        if (topUps.size() >= 30) return false;
        topUps.addLast(now);
        return true;
    }

    /**
     * Bordic answered with a copy older than 30 minutes: fetch this player again through the Hypixel API key, else
     * the Urchin (Coral) key, when one is set. True when that request was sent.
     */
    private static boolean topUp(UUID id, String name, Entry e, PlayerData d) {
        if (!Modules.statsBordicFresh.get()) return false;
        long now = System.currentTimeMillis();
        if (now - d.dataAt < BORDIC_MAX_AGE) return false;
        Source s = useHypixel() ? Source.HYPIXEL : useUrchin() ? Source.URCHIN : null;
        if (s == null) return false;
        Long last = toppedAt.get(id);
        if (last != null && now - last < BORDIC_MAX_AGE) return false;
        if (queued.get() >= MAX_QUEUED || !topUpBudget(now)) return false;
        toppedAt.put(id, now);
        queued.incrementAndGet();
        POOL.execute(() -> {
            try {
                load(id, name, e, s);
            } finally {
                queued.decrementAndGet();
            }
        });
        return true;
    }
}
