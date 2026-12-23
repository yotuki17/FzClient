package dev.fzkc.fzhud.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hypixel only gives all-time totals. To show today's / this week's / this month's numbers, FzClient keeps
 * snapshots of the counters of every player it has looked up (on this PC only) and subtracts the one from
 * before the period started.
 */
public final class History {
    private History() {}

    private static final long KEEP_MS = 40L * 24 * 3600_000L, STEP_MS = 30 * 60_000L;
    private static final int MAX_PLAYERS = 3000;

    private static final class Snap {
        final long t;
        final Map<String, Long> c;

        Snap(long t, Map<String, Long> c) {
            this.t = t;
            this.c = c;
        }
    }

    private static final class Player {
        String name;
        final List<Snap> snaps = new ArrayList<>();
    }

    private static final Map<String, Player> PLAYERS = new HashMap<>();
    private static volatile boolean loaded, dirty;
    private static long savedAt;
    /** Held while the file is written; the lock of the class (which the game's thread needs) never is. */
    private static final Object FILE = new Object();
    private static boolean readAhead;

    public enum Period {
        TOTAL("total", "全期間"), DAILY("daily", "過去24時間"), WEEKLY("weekly", "過去7日"), MONTHLY("monthly", "過去30日");

        public final String key, label;

        Period(String key, String label) {
            this.key = key;
            this.label = label;
        }

        public static Period byName(String s) {
            if (s == null) return null;
            switch (s.toLowerCase(java.util.Locale.ROOT)) {
                case "total": case "all": case "overall": return TOTAL;
                case "daily": case "day": case "today": case "24h": return DAILY;   // not "d": that is Duels
                case "weekly": case "week": case "w": return WEEKLY;
                case "monthly": case "month": case "m": return MONTHLY;
                default: return null;
            }
        }

        /** When this period started: the last 24 hours / 7 days / 30 days (like Aurora). */
        long start() {
            long day = 24 * 3600_000L, now = System.currentTimeMillis();
            switch (this) {
                case DAILY: return now - day;
                case WEEKLY: return now - 7 * day;
                case MONTHLY: return now - 30 * day;
                default: return 0;
            }
        }
    }

    /** One game's starting values for a period. */
    public static final class Base {
        /** The values, named as in {@link PlayerData} ("bw.w"), with the Bed Wars experience when it was recorded. */
        public final Map<String, Long> counters;
        /** When the snapshot they come from was taken: the numbers really start there, not at the period's start. */
        public final long since;
        /** The recording began after the period's start: these are not its full numbers. */
        public final boolean partial;
        /** Some numbers are missing in that snapshot and start at a later one, from this time; 0 for none. */
        public final long late;

        Base(Map<String, Long> counters, long since, boolean partial, long late) {
            this.counters = counters;
            this.since = since;
            this.partial = partial;
            this.late = late;
        }
    }

    /** The same on the history's own thread: a whole lobby at once (its copies of numbers, its calendar) takes a while. */
    static void recordLater(PlayerData d) {
        if (Modules.statsHistory.get()) IO.execute(() -> record(d));
    }

    static synchronized void record(PlayerData d) {
        if (!Modules.statsHistory.get()) return;
        load();
        String key = d.id.toString().replace("-", "");
        Player p = PLAYERS.get(key);
        if (p == null) {
            p = new Player();
            PLAYERS.put(key, p);
        }
        p.name = d.name;
        long now = System.currentTimeMillis();
        // the time the numbers are from (a service's copy can be hours old; dataAt is the fetch time otherwise)
        long t = d.dataAt > 0 ? Math.min(d.dataAt, now) : now;
        Map<String, Long> c = new HashMap<>();
        // only the overall game counters (per-mode ones would make the file many times bigger; the network exp is
        // not a period stat and would only add a new snapshot each time it grows)
        for (Map.Entry<String, Long> e : d.counters.entrySet()) {
            if (e.getKey().indexOf('@') < 0 && !e.getKey().startsWith("net.")) c.put(e.getKey(), e.getValue());
        }
        int n = p.snaps.size();
        Snap last = n == 0 ? null : p.snaps.get(n - 1);
        if (last != null && t < last.t) return;   // older than what is stored already
        if (last != null && t - last.t < STEP_MS && sameDay(last.t, t)
                && n >= 2 && sameDay(p.snaps.get(n - 2).t, t) && last.c.keySet().containsAll(c.keySet())) {
            // a recent snapshot from today that is not today's first one: just refresh it
            p.snaps.set(n - 1, new Snap(t, c));
        } else if (last == null || !last.c.equals(c) || t - last.t >= STEP_MS) {
            p.snaps.add(new Snap(t, c));
        }
        prune(p, now);
        dirty = true;
    }

    /**
     * Starting values of one game for {@code period}, or null when the game was never recorded. They come from the
     * last snapshot before the start that has this game (some sources know only some games), else from the first one
     * after it. {@code now}: the game's counters of today; one the snapshot does not have starts where it first appears.
     */
    static synchronized Base base(UUID id, Period period, Game game, Map<String, Long> now) {
        load();
        Player p = PLAYERS.get(id.toString().replace("-", ""));
        if (p == null) return null;
        long start = period.start();
        int from = -1;
        for (int i = 0; i < p.snaps.size(); i++) {
            Snap s = p.snaps.get(i);
            if (s.t > start && from >= 0) break;
            for (String k : now.keySet()) {
                if (!game.states.contains(k) && s.c.containsKey(game.key + "." + k)) {
                    from = i;
                    break;
                }
            }
        }
        if (from < 0) return null;
        Snap first = p.snaps.get(from);
        Map<String, Long> out = new HashMap<>();
        long late = 0;
        for (String k : now.keySet()) {
            String key = game.key + "." + k;
            Long v = first.c.get(key);
            // (a level or a streak of another time would not fit the rest)
            for (int i = from + 1; v == null && !game.states.contains(k) && i < p.snaps.size(); i++) {
                v = p.snaps.get(i).c.get(key);
                if (v != null) late = Math.max(late, p.snaps.get(i).t);
            }
            if (v != null) out.put(key, v);
        }
        Long exp = first.c.get(PlayerData.BW_EXP);
        if (exp != null) out.put(PlayerData.BW_EXP, exp);
        return new Base(out, first.t, first.t > start, late);
    }

    /** DevTest: a made-up snapshot from {@code ago} ms ago with these counters (null: forgets the player again). */
    public static synchronized void devPut(UUID id, long ago, Map<String, Long> counters) {
        load();
        PLAYERS.remove(id.toString().replace("-", ""));
        if (counters != null) devAdd(id, ago, counters);
    }

    /** DevTest: one more snapshot, newer than the others. */
    public static synchronized void devAdd(UUID id, long ago, Map<String, Long> counters) {
        Player p = PLAYERS.computeIfAbsent(id.toString().replace("-", ""), k -> new Player());
        p.name = "dev";
        p.snaps.add(new Snap(System.currentTimeMillis() - ago, new HashMap<>(counters)));
    }

    /** Called every few seconds: writes the file when something changed (at most once a minute). */
    static void tick() {
        if (!readAhead && Modules.statsHistory.get()) {   // the file can be big: read it at the title screen, not at the first look-up
            readAhead = true;
            IO.execute(() -> {
                synchronized (History.class) {
                    load();
                }
            });
        }
        long now = System.currentTimeMillis();
        if (!dirty || now - savedAt < 60_000L) return;
        savedAt = now;
        IO.execute(History::save);
    }

    private static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FzClient-StatsHistory");
        t.setDaemon(true);
        return t;
    });

    /** The game closes: what this thread still has to record first. */
    static void close() {
        try {
            IO.submit(() -> { }).get(3, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception late) {
            // without it then
        }
        save();
    }

    /** Not on the game's thread while playing. */
    static void save() {
        synchronized (FILE) {
            Map<String, Player> copy;
            synchronized (History.class) {
                if (!loaded || !dirty) return;
                dirty = false;
                copy = new HashMap<>(PLAYERS.size() * 2);
                for (Map.Entry<String, Player> e : PLAYERS.entrySet()) {
                    Player p = new Player();
                    p.name = e.getValue().name;
                    p.snaps.addAll(e.getValue().snaps);   // (a snapshot itself never changes)
                    copy.put(e.getKey(), p);
                }
            }
            if (!write(copy)) dirty = true;   // tried again a minute later
        }
    }

    private static boolean write(Map<String, Player> all) {
        JsonObject root = new JsonObject();
        root.addProperty("v", 1);
        JsonObject players = new JsonObject();
        for (Map.Entry<String, Player> e : all.entrySet()) {
            JsonObject p = new JsonObject();
            p.addProperty("n", e.getValue().name);
            JsonArray snaps = new JsonArray();
            for (Snap s : e.getValue().snaps) {
                JsonArray a = new JsonArray();
                a.add(new com.google.gson.JsonPrimitive(s.t));
                JsonObject c = new JsonObject();
                for (Map.Entry<String, Long> ce : s.c.entrySet()) c.addProperty(ce.getKey(), ce.getValue());
                a.add(c);
                snaps.add(a);
            }
            p.add("s", snaps);
            players.add(e.getKey(), p);
        }
        root.add("players", players);
        File f = file(), tmp = new File(f.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(root.toString());
        } catch (Exception e) {
            return false;
        }
        try {
            dev.fzkc.fzhud.util.FileJobs.replace(tmp, f);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        File f = file();
        if (!f.isFile()) return;
        try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            JsonObject players = new JsonParser().parse(r).getAsJsonObject().getAsJsonObject("players");
            for (Map.Entry<String, JsonElement> e : players.entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                Player p = new Player();
                p.name = o.has("n") ? o.get("n").getAsString() : "?";
                for (JsonElement se : o.getAsJsonArray("s")) {
                    JsonArray a = se.getAsJsonArray();
                    Map<String, Long> c = new HashMap<>();
                    for (Map.Entry<String, JsonElement> ce : a.get(1).getAsJsonObject().entrySet()) {
                        c.put(ce.getKey(), ce.getValue().getAsLong());
                    }
                    p.snaps.add(new Snap(a.get(0).getAsLong(), c));
                }
                PLAYERS.put(e.getKey(), p);
            }
        } catch (Exception ignored) {
            // a broken file: start over (it only holds numbers we can fetch again)
        }
    }

    private static void prune(Player p, long now) {
        // keep the last snapshot older than the window, so a month can still be measured from it
        while (p.snaps.size() > 1 && now - p.snaps.get(1).t > KEEP_MS) p.snaps.remove(0);
        // older than two days: only the first and last snapshot of each day
        for (int i = p.snaps.size() - 2; i >= 1; i--) {
            Snap s = p.snaps.get(i);
            if (now - s.t < 2L * 24 * 3600_000L) continue;
            if (sameDay(p.snaps.get(i - 1).t, s.t) && sameDay(p.snaps.get(i + 1).t, s.t)) p.snaps.remove(i);
        }
        if (PLAYERS.size() > MAX_PLAYERS) {
            String oldest = null;
            long ot = Long.MAX_VALUE;
            for (Map.Entry<String, Player> e : PLAYERS.entrySet()) {
                List<Snap> s = e.getValue().snaps;
                long t = s.isEmpty() ? 0 : s.get(s.size() - 1).t;
                if (t < ot) {
                    ot = t;
                    oldest = e.getKey();
                }
            }
            if (oldest != null) PLAYERS.remove(oldest);
        }
    }

    private static boolean sameDay(long a, long b) {
        Calendar x = Calendar.getInstance(), y = Calendar.getInstance();
        x.setTimeInMillis(a);
        y.setTimeInMillis(b);
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }

    private static File file() {
        return new File(new File(Minecraft.getMinecraft().mcDataDir, "config"), "fzclient-stats-history.json");
    }
}
