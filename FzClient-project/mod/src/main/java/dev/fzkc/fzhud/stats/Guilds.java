package dev.fzkc.fzhud.stats;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.minecraft.util.EnumChatFormatting;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.StringReader;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The guild of a player opened in the /pv window, from the official Hypixel API (only with your Hypixel key). Never
 * asked for lists of players: a guild answer is big, and it is one more request per player.
 */
public final class Guilds {
    private Guilds() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-Guild");

    public static final class Guild {
        public final String name;
        /** Without brackets, or null. */
        public final String tag;
        /** Colour code of the tag ("§e"), grey when the guild has none. */
        public final String color;
        /** The player's rank in the guild. */
        public final String rank;
        /** Guild experience the player earned in the last seven days. */
        public final long gexp;

        Guild(String name, String tag, String color, String rank, long gexp) {
            this.name = name;
            this.tag = tag;
            this.color = color;
            this.rank = rank;
            this.gexp = gexp;
        }
    }

    private static final class Entry {
        /** The last answer (null: no guild, or nothing known yet). */
        volatile Guild guild;
        /** When it was answered / last failed. */
        volatile long at, failedAt;
        volatile boolean loading;
    }

    private static final long FRESH_MS = 10 * 60_000L, RETRY_MS = 60_000L;
    private static final Map<UUID, Entry> CACHE = new ConcurrentHashMap<>();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FzClient-Guild");
        t.setDaemon(true);
        return t;
    });
    /** The limit was reached or the key was refused: nothing is asked until this time. */
    private static volatile long pausedUntil;
    /** The key that pause is about: another one may ask at once. */
    private static volatile String pausedKey;

    private static boolean paused(String key) { return System.currentTimeMillis() < pausedUntil && key.equals(pausedKey); }

    private static void pause(String key, long ms) {
        pausedKey = key;
        pausedUntil = System.currentTimeMillis() + ms;
    }

    /** /refresh: no pause any more, and a failed lookup may be asked again. */
    static void refresh() {
        pausedUntil = 0;
        for (Entry e : CACHE.values()) e.failedAt = 0;
    }

    /** The guild if known, null otherwise; never asks. */
    public static Guild get(UUID id) {
        Entry e = id == null ? null : CACHE.get(id);
        return e == null ? null : e.guild;
    }

    /**
     * /pv opened this player: asks in the background unless the answer (also "no guild") is under 10 minutes old.
     * again = the refresh button, which asks now; only a limit or a refused key still holds it back.
     */
    public static void ask(UUID id, boolean again) {
        long now = System.currentTimeMillis();
        if (StatsApi.devOffline || paused(StatsApi.hypixelKey()) || !StatsApi.pvHypixel(again)) return;
        evict(id, now);
        Entry e = CACHE.computeIfAbsent(id, k -> new Entry());
        synchronized (e) {
            if (e.loading || !again && (now - e.at < FRESH_MS || now - e.failedAt < RETRY_MS)) return;
            e.loading = true;
        }
        POOL.execute(() -> load(id, e));
    }

    /** Drops the old answers of other players; this one's stays on screen until the new one is here (or fails). */
    private static void evict(UUID keep, long now) {
        CACHE.entrySet().removeIf(x -> !x.getKey().equals(keep) && !x.getValue().loading
                && now - Math.max(x.getValue().at, x.getValue().failedAt) > FRESH_MS);
    }

    private static void load(UUID id, Entry e) {
        String key = StatsApi.hypixelKey();
        try {
            if (paused(key)) return;
            String hex = id.toString().replace("-", "");
            e.guild = parse(Http.get("Hypixel", "https://api.hypixel.net/v2/guild?player=" + hex, "API-Key",
                    key), hex);
            e.at = System.currentTimeMillis();
        } catch (Exception ex) {
            // quiet: the window simply has no guild card
            e.failedAt = System.currentTimeMillis();
            if (ex instanceof Http.Status) {
                int code = ((Http.Status) ex).code;
                LOG.info("guild: HTTP {}", code);
                if (code == 429) pause(key, 60_000L);
                else if (code == 403) pause(key, 10 * 60_000L);
            }
        } finally {
            e.loading = false;
        }
    }

    /**
     * The player's guild out of an answer, null when they have none. Read value by value: the answer lists up to 125
     * members with their experience of each day, of which only one is wanted.
     */
    static Guild parse(String body, String hex) throws IOException {
        JsonReader r = new JsonReader(new StringReader(body));
        Guild g = null;
        r.beginObject();
        while (r.hasNext()) {
            String k = r.nextName();
            if ("guild".equals(k) && r.peek() == JsonToken.BEGIN_OBJECT) g = guild(r, hex);
            else if ("success".equals(k) && r.peek() == JsonToken.BOOLEAN) {
                if (!r.nextBoolean()) throw new IOException("Hypixel: no guild answer");
            } else r.skipValue();
        }
        r.endObject();
        return g;
    }

    private static Guild guild(JsonReader r, String hex) throws IOException {
        String name = null, tag = null, color = null, rank = null;
        long gexp = 0;
        boolean member = false;
        r.beginObject();
        while (r.hasNext()) {
            String k = r.nextName();
            JsonToken t = r.peek();
            if ("name".equals(k) && t == JsonToken.STRING) name = clean(r.nextString());
            else if ("tag".equals(k) && t == JsonToken.STRING) tag = clean(r.nextString());
            else if ("tagColor".equals(k) && t == JsonToken.STRING) color = r.nextString();
            else if ("members".equals(k) && t == JsonToken.BEGIN_ARRAY) {
                r.beginArray();
                while (r.hasNext()) {
                    if (member || r.peek() != JsonToken.BEGIN_OBJECT) {
                        r.skipValue();
                        continue;
                    }
                    String uuid = null, mr = null;
                    long sum = 0;
                    r.beginObject();
                    while (r.hasNext()) {
                        String mk = r.nextName();
                        JsonToken mt = r.peek();
                        if ("uuid".equals(mk) && mt == JsonToken.STRING) uuid = r.nextString();
                        else if ("rank".equals(mk) && mt == JsonToken.STRING) mr = r.nextString();
                        else if ("expHistory".equals(mk) && mt == JsonToken.BEGIN_OBJECT) {
                            r.beginObject();
                            while (r.hasNext()) {
                                r.nextName();
                                if (r.peek() == JsonToken.NUMBER) sum += (long) r.nextDouble();
                                else r.skipValue();
                            }
                            r.endObject();
                        } else r.skipValue();
                    }
                    r.endObject();
                    if (uuid != null && uuid.replace("-", "").equalsIgnoreCase(hex)) {
                        member = true;
                        rank = mr;
                        gexp = sum;
                    }
                }
                r.endArray();
            } else r.skipValue();
        }
        r.endObject();
        if (name == null || !member) return null;
        // the master's rank is written differently in older guilds
        if (rank == null) rank = "Member";
        else if (rank.replace(" ", "").replace("_", "").equalsIgnoreCase("guildmaster")) rank = "Guild Master";
        else rank = clean(rank);
        String c = "§7";
        if (color != null) {
            try {
                c = EnumChatFormatting.valueOf(color).toString();
            } catch (IllegalArgumentException ignored) {
            }
        }
        return new Guild(name, tag == null || tag.isEmpty() ? null : tag, c, rank, gexp);
    }

    private static String clean(String s) { return s.replace("§", "").trim(); }

    /** DevTest: an answer read the way a real one is. */
    public static Guild devParse(String body, String hex) throws IOException { return parse(body, hex); }

    /** DevTest: a made-up guild (null = none) for this player, without asking anyone. */
    public static void devPut(UUID id, Guild g) {
        Entry e = CACHE.computeIfAbsent(id, k -> new Entry());
        e.guild = g;
        e.at = System.currentTimeMillis();
    }

    /** DevTest: "kept/dropped" of two old answers when the first one's player is asked for again. */
    public static String devEvict(UUID kept, UUID other) {
        for (UUID id : new UUID[]{kept, other}) {
            devPut(id, new Guild("g", null, "§7", "r", 1));
            CACHE.get(id).at = System.currentTimeMillis() - FRESH_MS - 1000;
        }
        evict(kept, System.currentTimeMillis());
        String s = (get(kept) != null ? "kept" : "lost") + " " + (get(other) != null ? "kept" : "dropped");
        CACHE.remove(kept);
        return s;
    }

    /** DevTest: is asking held back for the refused key, for another one, and after /refresh? */
    public static String devPause() {
        pause("old", 60_000L);
        String s = paused("old") + " " + paused("new");
        refresh();
        return s + " " + paused("old");
    }
}
