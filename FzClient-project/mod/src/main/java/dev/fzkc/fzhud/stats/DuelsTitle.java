package dev.fzkc.fzhud.stats;

import java.util.Map;

/**
 * Hypixel's Duels division titles ("Classic Master III", overall "Godlike II"), worked out from the wins the way
 * Hypixel, 25Karma, Statsify and Urchin do (the API's *_title_prestige fields are only rewritten now and then).
 * Rules as of Duels v1.5.1: per-mode requirements, halved for Bridge, Boxing, NoDebuff, Parkour and Mega Walls,
 * doubled for the overall (all modes) title; Legend and above always bold; level I is not written.
 */
public final class DuelsTitle {
    private DuelsTitle() {}

    public static final int DEFAULT = 0, HALF = 1, OVERALL = 2;

    private static final String[] NAMES = {"Rookie", "Iron", "Gold", "Diamond", "Master", "Legend", "Grandmaster",
            "Godlike", "CELESTIAL", "DIVINE", "ASCENDED"};
    private static final long[] REQ = {50, 100, 250, 500, 1000, 2000, 5000, 10000, 25000, 50000, 100000};
    private static final long[] STEP = {10, 30, 50, 100, 200, 600, 1000, 3000, 5000, 10000, 10000};
    private static final int[] LEVELS = {5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 50};
    private static final String[] COLOUR = {"§8", "§f", "§6", "§3", "§2", "§4§l", "§e§l", "§5§l", "§b§l", "§d§l", "§c§l"};

    private static final String[] ROMAN_ONES = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX"};
    private static final String[] ROMAN_TENS = {"", "X", "XX", "XXX", "XL", "L"};

    /**
     * The coloured title for this many wins on a track ("" below Rookie). modeName is put in front ("Classic"),
     * "" for none (the overall title).
     */
    public static String title(long wins, int track, String modeName) {
        if (wins <= 0) return "";
        long eff = track == HALF ? wins * 2 : track == OVERALL ? wins / 2 : wins;
        int div = -1;
        for (int i = 0; i < REQ.length; i++) if (eff >= REQ[i]) div = i;
        if (div < 0) return "";
        long level = Math.min(LEVELS[div], (eff - REQ[div]) / STEP[div] + 1);
        StringBuilder sb = new StringBuilder(COLOUR[div]);
        if (modeName != null && !modeName.isEmpty()) sb.append(modeName).append(' ');
        sb.append(NAMES[div]);
        if (level > 1) sb.append(' ').append(roman((int) level));
        return sb.toString();
    }

    static String roman(int n) {
        return ROMAN_TENS[Math.min(5, n / 10)] + ROMAN_ONES[n % 10];
    }

    /** {name shown in the title, track} of a FzClient Duels mode, null for modes without a title of their own. */
    private static Object[] modeTrack(Game.Mode m) {
        if (m == null || m.overall()) return null;
        switch (m.key) {
            case "classic": return new Object[]{"Classic", DEFAULT};
            case "uhc": return new Object[]{"UHC", DEFAULT};
            case "op": return new Object[]{"OP", DEFAULT};
            case "sw": return new Object[]{"SkyWars", DEFAULT};
            case "sumo": return new Object[]{"Sumo", DEFAULT};
            case "combo": return new Object[]{"Combo", DEFAULT};
            case "bow": return new Object[]{"Bow", DEFAULT};
            case "blitz": return new Object[]{"Blitz", DEFAULT};
            case "bridge": return new Object[]{"Bridge", HALF};
            case "boxing": return new Object[]{"Boxing", HALF};
            case "nodebuff": return new Object[]{"NoDebuff", HALF};
            case "parkour": return new Object[]{"Parkour", HALF};
            case "mw": return new Object[]{"Mega Walls", HALF};
            default: return null;   // TNT: its title path counts other queues, the overall title is shown instead
        }
    }

    /**
     * A player's title for the nametag: the one of the mode being played when it has one (and they have it), else
     * the overall one; "" when there is none or the wins are not known.
     */
    public static String of(PlayerData d, Game.Mode mode) {
        Object[] t = pick(d, mode);
        return t == null ? "" : title((Long) t[0], (Integer) t[1], (String) t[2]);
    }

    /**
     * {wins into the level of the title {@link #of} gives, what the level costs (0: the highest there is), wins still
     * missing for the next one}, or null without a title. The first two in the track's own wins (see the halved and
     * doubled requirements above), for a bar; the last in real ones.
     */
    static long[] progress(PlayerData d, Game.Mode mode) {
        Object[] t = pick(d, mode);
        if (t == null) return null;
        long wins = (Long) t[0];
        int track = (Integer) t[1];
        long eff = track == HALF ? wins * 2 : track == OVERALL ? wins / 2 : wins;
        int div = 0;
        while (div + 1 < REQ.length && eff >= REQ[div + 1]) div++;
        long level = (eff - REQ[div]) / STEP[div];
        if (div == REQ.length - 1 && level >= LEVELS[div] - 1) return new long[]{0, 0, 0};
        long next = REQ[div] + (level + 1) * STEP[div];
        long real = track == HALF ? (next + 1) / 2 : track == OVERALL ? next * 2 : next;
        return new long[]{eff - (next - STEP[div]), STEP[div], real - wins};
    }

    /** DevTest: "into/cost missing" of a title's level. */
    public static String devProgress(PlayerData d, Game.Mode mode) {
        long[] p = progress(d, mode);
        return p == null ? "none" : p[0] + "/" + p[1] + " " + p[2];
    }

    /** {wins, track, name in front} of the title to show, or null. */
    private static Object[] pick(PlayerData d, Game.Mode mode) {
        Object[] mt = modeTrack(mode);
        if (mt != null) {
            Map<String, Long> c = d.of(Game.DUELS, mode);
            Long w = c.get("w");
            if (w != null) {
                if (!title(w, (Integer) mt[1], (String) mt[0]).isEmpty()) return new Object[]{w, mt[1], mt[0]};
            }
        }
        Long w = d.of(Game.DUELS).get("w");
        return w == null || title(w, OVERALL, "").isEmpty() ? null : new Object[]{w, OVERALL, ""};
    }
}
