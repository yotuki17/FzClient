package dev.fzkc.fzhud.stats;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.EnumChatFormatting;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** One player's stats as last fetched: rank, and every game's counters ("bw.fk" = Bed Wars final kills). */
public final class PlayerData {
    public final UUID id;
    public final String name;
    /** "§b[MVP§c+§b] " or "" for players without a rank. */
    public final String rankPrefix;
    /** Colour code of the rank ("§b"), "§7" without a rank. */
    public final String rankColor;
    /** Hypixel has no such player: almost always a nick. */
    public final boolean nicked;
    /** Which service answered ("Hypixel" or "Bordic"). Bordic only knows Bed Wars and Duels. */
    public final String source;
    public final Map<String, Long> counters;
    public final long fetchedAt;
    /** When the service took this copy from Hypixel (Bordic keeps copies), else when we fetched it. */
    public volatile long dataAt;

    PlayerData(UUID id, String name, String rankPrefix, String rankColor, boolean nicked, String source,
               Map<String, Long> counters) {
        this.id = id;
        this.name = name;
        this.rankPrefix = rankPrefix;
        this.rankColor = rankColor;
        this.nicked = nicked;
        this.source = source;
        this.counters = Collections.unmodifiableMap(counters);
        this.fetchedAt = System.currentTimeMillis();
        this.dataAt = fetchedAt;
    }

    /** One game's (or mode's) counters, worked out once: the tab list asks for them many times a second. */
    private final Map<Object, Map<String, Long>> slices = new java.util.concurrent.ConcurrentHashMap<>();

    public Map<String, Long> of(Game g) {
        Map<String, Long> s = slices.get(g);
        if (s == null) {
            s = java.util.Collections.unmodifiableMap(g.slice(counters));
            slices.put(g, s);
        }
        return s;
    }

    public Map<String, Long> of(Game g, Game.Mode m) {
        if (m == null || m.overall()) return of(g);
        String k = g.name() + "|" + m.key;
        Map<String, Long> s = slices.get(k);
        if (s == null) {
            s = java.util.Collections.unmodifiableMap(g.slice(counters, m));
            slices.put(k, s);
        }
        return s;
    }

    /** Made-up numbers for every game and mode, for the developer check of the /pv window (see DevTest). */
    public static PlayerData sample(UUID id, String name) {
        Map<String, Long> c = new HashMap<>();
        put(c, "bw", "star", 523, "fk", 8432, "fd", 1720, "w", 2150, "l", 1010, "bb", 4120, "bl", 1302,
                "k", 15230, "d", 12011, "ws", 7);
        put(c, "duels", "w", 4210, "l", 2051, "k", 5120, "d", 2533, "ws", 12, "bws", 43);
        put(c, "tnttag", "w", 37, "k", 812, "d", 655);
        put(c, "bowspleef", "w", 54, "l", 120, "t", 3021);
        put(c, "mm", "w", 610, "g", 1530, "k", 2210, "d", 905, "dw", 120, "mw", 210, "bk", 330);
        c.put(BW_EXP, 2_539_140L);      // 523 stars and 2,140 of 5,000
        c.put(NET_EXP, 23_109_790L);    // level 133.51
        for (Game g : Game.values()) {
            Game.Mode[] ms = g.modes();
            double parts = 0;   // the modes together make about the whole
            for (int i = 1; i < ms.length; i++) parts += 1.0 / i;
            for (int i = 1; i < ms.length; i++) {
                for (int f = 0; f < g.fields.length; f += 2) {
                    String k = g.fields[f];
                    Long v = c.get(g.key + "." + k);
                    if (v == null) continue;
                    long mv = "star".equals(k) ? v : g.states.contains(k) ? v / (i + 1)
                            : Math.round(v / (i * parts) * (0.88 + 0.02 * ((i * 7 + f * 3) % 10)));
                    c.put(g.modeKey(ms[i]) + k, mv);
                }
            }
        }
        return new PlayerData(id, name, "§6[MVP§c++§6] ", "§6", false, "Sample", c);
    }

    /** The same with a long rank, a four-digit star and big numbers (does everything still fit?). */
    public static PlayerData sampleWide(UUID id, String name) {
        Map<String, Long> c = new HashMap<>();
        for (Map.Entry<String, Long> e : sample(id, name).counters.entrySet()) c.put(e.getKey(), e.getValue() * 11);
        for (Map.Entry<String, Long> e : c.entrySet()) if (e.getKey().endsWith(".star")) e.setValue(2144L);
        c.put(BW_EXP, 21 * 487_000L + 7_000 + 40 * 5_000 + 4_990);
        c.put(NET_EXP, 98_000_000L);
        return new PlayerData(id, name, "§c[§fYOUTUBE§c] ", "§c", false, "Sample", c);
    }

    /** DevTest: a player with exactly these counters ("bw.star", "duels@classic.w"...), or a nick. */
    public static PlayerData dev(UUID id, String name, boolean nicked, Map<String, Long> counters) {
        return new PlayerData(id, name, "", "§7", nicked, "Sample", new HashMap<>(counters));
    }

    /** DevTest: a stats answer ({"player": {...}}) read the way a real one is (Slim, then parse). */
    public static PlayerData devParse(UUID id, String body) throws java.io.IOException {
        return parse(id, "?", Slim.parse(body).getAsJsonObject("player"), "Sample");
    }

    private static void put(Map<String, Long> c, String game, Object... kv) {
        for (int i = 0; i + 1 < kv.length; i += 2) c.put(game + "." + kv[i], ((Number) kv[i + 1]).longValue());
    }

    /** Coloured "[MVP+] Name". */
    public String display() { return rankPrefix + rankColor + name; }

    static PlayerData nick(UUID id, String name, String source) {
        return new PlayerData(id, name, "", "§7", true, source, new HashMap<String, Long>());
    }

    /** Hypixel network experience (all games), kept with the counters so it is cached the same way. */
    public static final String NET_EXP = "net.exp";

    /** The player's Hypixel network experience, null when the source did not give it. */
    public Long networkExp() { return counters.get(NET_EXP); }

    /**
     * Bed Wars experience (the level with its progress). Its key is outside of every game's, so the overlay and the
     * chat do not see it; the history keeps it, for the stars gained in a period.
     */
    public static final String BW_EXP = "xp.bw";

    /** The player's Bed Wars experience, null when the source did not give it. */
    public Long bedwarsExp() { return counters.get(BW_EXP); }

    /** Hypixel's network level for this much experience (1 at 0 exp, 2 at 10,000; 2,500 more for each level). */
    public static double networkLevel(long exp) {
        return 1.0 + (-8750.0 + Math.sqrt(8750.0 * 8750.0 + 5000.0 * Math.max(0, exp))) / 2500.0;
    }

    /**
     * Reads networkExp. Very old accounts also carry "networkLevel" from the old level system: their networkExp
     * counts from there, so the exp of those levels is added the way Hypixel's own leveling code does.
     */
    private static void readNetwork(JsonObject player, Map<String, Long> out) {
        Long exp = Game.num(player, "networkExp");
        if (exp == null) return;
        Long old = legacyLevel(player, exp);
        if (old != null) {
            long lv = old + 1;   // the exp needed for a full level lv (Hypixel's getTotalExpToFullLevel)
            exp += (1250L * (lv - 2) + 10000L) * (lv - 1);
        }
        out.put(NET_EXP, Math.max(0, exp));
    }

    /**
     * The old system's level, or null when there is none or the field is not one: a cache that writes its own
     * computed level there (with decimals, or the very level networkExp gives) must not be added on top.
     */
    private static Long legacyLevel(JsonObject player, long exp) {
        JsonElement el = player.get("networkLevel");
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return null;
        double v = el.getAsDouble();
        if (v < 1 || v != Math.rint(v)) return null;
        if (Math.abs(v - networkLevel(exp)) < 1) return null;   // the current level, computed by the source
        return (long) v;
    }

    static PlayerData parse(UUID id, String fallbackName, JsonObject player, String source) {
        String name = str(player, "displayname");
        if (name == null) name = fallbackName;
        Map<String, Long> counters = new HashMap<>();
        for (Game g : Game.values()) {
            g.read(player, counters);
            g.readModes(player, counters);
        }
        readNetwork(player, counters);
        Long xp = Game.num(Game.obj(Game.obj(player, "stats"), "Bedwars"), "Experience");
        if (xp != null) counters.put(BW_EXP, Math.max(0, xp));
        String[] rank = rank(player);
        return new PlayerData(id, name, rank[0], rank[1], false, source, counters);
    }

    /** {prefix, colour} the way Hypixel shows the rank in chat. */
    private static String[] rank(JsonObject p) {
        String custom = str(p, "prefix");
        if (custom != null && custom.length() > 2) {
            String c = custom.charAt(0) == '§' ? custom.substring(0, 2) : "§f";
            return new String[]{custom + " ", c};
        }
        String staff = str(p, "rank");
        if (staff != null) {
            switch (staff) {
                case "ADMIN": return new String[]{"§c[ADMIN] ", "§c"};
                case "GAME_MASTER": return new String[]{"§2[GM] ", "§2"};
                case "YOUTUBER": return new String[]{"§c[§fYOUTUBE§c] ", "§c"};
                case "STAFF": return new String[]{"§c[§6ዞ§c] ", "§c"};
                default: break;
            }
        }
        String plus = color(str(p, "rankPlusColor"), "§c");
        if ("SUPERSTAR".equals(str(p, "monthlyPackageRank"))) {
            String m = color(str(p, "monthlyRankColor"), "§6");
            return new String[]{m + "[MVP" + plus + "++" + m + "] ", m};
        }
        String pkg = str(p, "newPackageRank");
        if (pkg == null || "NONE".equals(pkg)) pkg = str(p, "packageRank");
        if (pkg == null) return new String[]{"", "§7"};
        switch (pkg) {
            case "MVP_PLUS": return new String[]{"§b[MVP" + plus + "+§b] ", "§b"};
            case "MVP": return new String[]{"§b[MVP] ", "§b"};
            case "VIP_PLUS": return new String[]{"§a[VIP§6+§a] ", "§a"};
            case "VIP": return new String[]{"§a[VIP] ", "§a"};
            default: return new String[]{"", "§7"};
        }
    }

    private static String color(String name, String def) {
        if (name == null) return def;
        try {
            return EnumChatFormatting.valueOf(name).toString();
        } catch (IllegalArgumentException e) {
            return def;
        }
    }

    static String str(JsonObject o, String k) {
        if (o == null) return null;
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }
}
