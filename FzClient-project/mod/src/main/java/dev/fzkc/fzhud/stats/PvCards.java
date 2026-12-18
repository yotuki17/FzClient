package dev.fzkc.fzhud.stats;

import dev.fzkc.fzhud.util.Lang;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the cards of the /pv window say, worked out once for a player, game, mode and period (the window only draws
 * it). A number the source did not give is left out, and a list that stays empty means its card is left out.
 */
public final class PvCards {
    /** One line of a card: "label: value extra" (texts with colour codes; label and extra may be null). */
    public static final class Item {
        public final String label, value, extra;

        public Item(String label, String value, String extra) {
            this.label = label;
            this.value = value;
            this.extra = extra;
        }
    }

    /** One bar of a chart: its part of the whole (0..1) and the text on it. */
    public static final class Share {
        public final String label, text;
        public final float part;

        Share(String label, float part, String text) {
            this.label = label;
            this.part = part;
            this.text = text;
        }
    }

    /** A over B, with the colours of the game's own tables. */
    private static final class Ratio {
        final String label, a, b;
        final boolean percent;
        final Game.Scale scale;

        Ratio(String label, String a, String b, Game.Scale scale) {
            this.label = label;
            this.a = a;
            this.b = b;
            this.scale = scale;
            this.percent = "勝率".equals(label);
        }

        /** The value, NaN when neither number is known (for a percentage: when one is not). */
        double of(Map<String, Long> c) {
            Long x = c.get(a), y = c.get(b);
            if (x == null && y == null || percent && (x == null || y == null)) return Double.NaN;
            double n = x == null ? 0 : x, m = y == null ? 0 : y;
            return percent ? m == 0 ? 0 : 100 * n / m : n / Math.max(1, m);
        }

        String text(Map<String, Long> c) {
            return percent ? Game.percent(c, a, b) : scale == null ? Game.ratio(c, a, b, PLAIN) : Game.ratio(c, a, b, scale);
        }
    }

    private static final double[] PLAIN = {0.5, 1, 2, 4, 8};
    private static final String PER_GAME = "1試合あたり";
    private static final String[] FOUR_SHORT = {"1s", "2s", "3s", "4s", "4v4"};

    // the header's second line
    /** The star or the Duels title, "" for none. */
    public String line = "";
    /** How far the level is filled (0..1), -1 when the source did not say. */
    public float progress = -1f;
    /** Right of the bar: what the period brought, or how far the level is; null for nothing. */
    public String gained;
    /** Hypixel network level with two decimals, or null. */
    public String level;

    /** The numbers of the period: ratios left, counts right. */
    public final List<Item> ratios = new ArrayList<>(), counts = new ArrayList<>();
    /** Instead of those and the cards under them, for a game with few numbers: a card for each number, or empty. */
    public final List<Item> tiles = new ArrayList<>();
    /** The middle card: "label: title" over bars, or lines ("34% of Wins"). */
    public String midLabel = "試合", midTitle;
    /** The bars stand upright (short labels) instead of lying under each other. */
    public boolean upright;
    public final List<Share> shares = new ArrayList<>();
    public final List<String> parts = new ArrayList<>();
    /** The right card. */
    public String sideTitle;
    public final List<Item> side = new ArrayList<>();
    /** The small cards at the bottom (the guild's comes between them). */
    public final List<Item> left = new ArrayList<>(), right = new ArrayList<>();

    public boolean hasMid() { return !shares.isEmpty() || !parts.isEmpty(); }

    public static PvCards of(PlayerData d, Game g, Game.Mode m, History.Period p, StatsCommand.View v) {
        PvCards c = new PvCards();
        if (d.nicked) return c;
        boolean all = p == History.Period.TOTAL;
        Map<String, Long> now = d.of(g, m), shown = v.message != null || v.shown == null ? null : v.shown;
        c.head(d, g, m, all, v, shown);
        List<Ratio> rs = ratios(g);
        if (shown != null) {
            for (Ratio r : rs) if (!Double.isNaN(r.of(shown))) c.ratios.add(new Item(r.label, r.text(shown), null));
            c.counts(g, shown, all);
            c.middle(d, g, m, all, v, shown);
            // without the chart that says it: how many games
            if (g == Game.DUELS && !c.hasMid() && games(g, shown) != null) c.counts.add(new Item("試合", "§f" + num(games(g, shown)), null));
            c.bottom(d, g, m, all, v, shown);
        }
        c.side(d, g, m, all, rs, now, shown);
        if (shown != null && !c.hasMid() && (c.side.isEmpty() || c.side.size() == 1 && c.ratios.size() + c.counts.size() < 6)) {
            c.tiles.addAll(c.ratios);
            c.tiles.addAll(c.counts);
            // the right card's line loses its title, so its label says it ("通算 WLR", "過去24時間 KDR", "ファイナル/試合")
            for (Item i : c.side) {
                c.tiles.add(new Item(!all ? "通算 " + i.label : PER_GAME.equals(c.sideTitle) ? i.label + "/試合" : c.sideTitle + " " + i.label, i.value, i.extra));
            }
        }
        return c;
    }

    /** The guild's card: name, the player's rank in it, and their guild experience of the last seven days. */
    public static List<Item> guild(Guilds.Guild g) {
        if (g == null) return Collections.emptyList();
        return Arrays.asList(new Item(null, g.color + g.name, null), new Item("階級", g.color + g.rank, null),
                new Item("GEXP", "§2" + num(g.gexp), null));
    }

    // ------------------------------------------------------------------ the header

    private void head(PlayerData d, Game g, Game.Mode m, boolean all, StatsCommand.View v, Map<String, Long> shown) {
        Long net = d.networkExp();
        if (net != null) level = String.format(Locale.US, "%.2f", floor2(PlayerData.networkLevel(net)));
        if (g == Game.BEDWARS) {
            Long star = d.of(g).get("star"), xp = d.bedwarsExp();
            if (star == null) return;
            line = Game.star(star, true);
            if (xp != null) {
                long[] in = levelProgress(xp);
                progress = in[1] / (float) in[2];
                if (all) gained = num(in[1]) + " / " + num(in[2]) + " XP";
            }
            if (all || shown == null) return;
            if (xp != null && v.exp != null) gained = gain(levelOf(xp) - levelOf(Math.max(0, xp - v.exp)), 2);
            else if (shown.get("star+") != null) gained = gain(shown.get("star+"), 0);
        } else if (g == Game.DUELS) {
            line = DuelsTitle.of(d, m);
            long[] in = line.isEmpty() ? null : DuelsTitle.progress(d, m);
            if (in != null) {
                progress = in[1] <= 0 ? 1f : in[0] / (float) in[1];
                if (all && in[2] > 0) gained = Lang.f("次まで {0} 勝", num(in[2]));
            }
            if (!all && !line.isEmpty() && shown != null && shown.get("w") != null) {
                gained = (shown.get("w") > 0 ? "§a+" : "§7+") + Lang.f("{0} 勝", num(shown.get("w")));
            }
        }
    }

    private static String gain(double v, int digits) {
        String s = String.format(Locale.US, "%." + digits + "f", v);
        if (v <= 0 || Double.parseDouble(s) == 0) return "§7+0";
        return "§a+" + s;
    }

    private static String num(long n) { return String.format(Locale.US, "%,d", n); }

    private static double floor2(double v) { return Math.floor(v * 100 + 1e-6) / 100; }

    // ------------------------------------------------------------------ Bed Wars levels

    /** Experience of a whole prestige (100 stars), and what its first four levels cost; the others cost 5,000. */
    private static final long PRESTIGE = 487_000;
    private static final int[] FIRST = {500, 1000, 2000, 3500};

    /** {level, experience into it, what it costs} for a Bed Wars experience. */
    static long[] levelProgress(long exp) {
        exp = Math.max(0, exp);
        long level = exp / PRESTIGE * 100, rest = exp % PRESTIGE;
        for (int cost : FIRST) {
            if (rest < cost) return new long[]{level, rest, cost};
            rest -= cost;
            level++;
        }
        return new long[]{level + rest / 5000, rest % 5000, 5000};
    }

    /** The level with its decimals. */
    static double levelOf(long exp) {
        long[] p = levelProgress(exp);
        return p[0] + p[1] / (double) p[2];
    }

    // ------------------------------------------------------------------ the numbers

    private static List<Ratio> ratios(Game g) {
        switch (g) {
            case BEDWARS:
                return Arrays.asList(new Ratio("WLR", "w", "l", Game.BW_RATIO), new Ratio("FKDR", "fk", "fd", Game.BW_FKDR),
                        new Ratio("KDR", "k", "d", Game.D_RATIO), new Ratio("BBLR", "bb", "bl", Game.BW_RATIO));
            case DUELS:
                return Arrays.asList(new Ratio("WLR", "w", "l", Game.D_RATIO), new Ratio("KDR", "k", "d", Game.D_RATIO));
            case TNT_TAG: return Collections.singletonList(new Ratio("KDR", "k", "d", null));
            case BOW_SPLEEF: return Collections.singletonList(new Ratio("WLR", "w", "l", null));
            case MURDER: return Arrays.asList(new Ratio("勝率", "w", "g", null), new Ratio("KDR", "k", "d", null));
            default: return Collections.emptyList();
        }
    }

    private void counts(Game g, Map<String, Long> c, boolean all) {
        switch (g) {
            case BEDWARS:
                pair("勝ち", c, "w", "l", all ? Game.BW_WINS : null);
                pair("ファイナル", c, "fk", "fd", all ? Game.BW_FINALS : null);
                pair("キル", c, "k", "d", null);
                pair("ベッド", c, "bb", "bl", all ? Game.BW_BEDS : null);
                break;
            case DUELS:
                pair("勝ち", c, "w", "l", all ? Game.D_WINS : null);
                pair("キル", c, "k", "d", all ? Game.D_KILLS : null);
                break;
            case TNT_TAG:
                pair("勝ち", c, "w", null, null);
                pair("タッチ", c, "k", null, null);
                pair("爆発", c, "d", null, null);
                break;
            case BOW_SPLEEF:
                pair("勝ち", c, "w", "l", null);
                pair("撃った矢", c, "t", null, null);
                break;
            case MURDER:
                pair("勝ち", c, "w", null, null);
                pair("試合", c, "g", null, null);
                pair("キル", c, "k", "d", null);
                pair("弓キル", c, "bk", null, null);
                break;
            default: break;
        }
    }

    /** "a / b": the first number white or in its scale's colour (those are made for whole careers), the second grey. */
    private void pair(String label, Map<String, Long> c, String a, String b, Game.Scale scale) {
        if (c.get(a) == null && (b == null || c.get(b) == null)) return;
        counts.add(new Item(label, scale == null ? Game.n(c, a) : Game.n(c, a, scale),
                b == null ? null : "§7/ " + (c.get(b) == null ? "?" : num(c.get(b)))));
    }

    /** Games played, null when the source does not say (a field Hypixel leaves out is 0 when the other one is there). */
    private static Long games(Game g, Map<String, Long> c) {
        if (g == Game.MURDER) return c.get("g");
        if (g == Game.TNT_TAG || c.get("w") == null && c.get("l") == null) return null;
        return val(c, "w") + val(c, "l");
    }

    private static long val(Map<String, Long> c, String k) {
        Long v = c.get(k);
        return v == null ? 0 : v;
    }

    // ------------------------------------------------------------------ the middle card

    private void middle(PlayerData d, Game g, Game.Mode m, boolean all, StatsCommand.View v, Map<String, Long> shown) {
        if (!m.overall()) {
            // how much of everything together this mode is, in the same period
            Map<String, Long> whole = all ? d.of(g) : v.result == null ? null : g.fromDelta(v.result.delta, Game.Mode.OVERALL, d.of(g));
            if (whole == null) return;
            String[] f = g == Game.BEDWARS ? new String[]{"勝ち", "w", "ファイナル", "fk", "キル", "k", "ベッド", "bb"}
                    : new String[]{"勝ち", "w", "負け", "l", "キル", "k", "デス", "d"};
            for (int i = 0; i < f.length; i += 2) {
                Long part = shown.get(f[i + 1]), of = whole.get(f[i + 1]);
                if (part != null && of != null) parts.add(Lang.f("{0}の {1}", Lang.t(f[i]), "§a" + percent(part, of) + "§r"));
            }
            return;
        }
        Long games = games(g, shown);
        if (games == null) return;
        if (g == Game.MURDER) {
            // what the wins were won as; a role never won with is missing in Hypixel's answer
            Long w = shown.get("w"), dw = role(d, shown, "dw"), mw = role(d, shown, "mw");
            if (w == null || dw == null || mw == null || w < dw + mw || w == 0) return;
            midLabel = "勝ち";
            midTitle = num(w);
            roleShare("探偵で勝ち", dw, w);
            roleShare("殺人鬼で勝ち", mw, w);
            roleShare("その他の勝ち", w - dw - mw, w);
            return;
        }
        Game.Mode[] ms = g.modes();
        long[] n = new long[ms.length];
        long sum = 0;
        for (int i = 1; i < ms.length; i++) {
            // the history on this PC has no modes, so a period has them only from Urchin / Aurora
            Map<String, Long> c = all ? d.of(g, ms[i]) : v.result == null ? Collections.<String, Long>emptyMap()
                    : g.fromDelta(v.result.delta, ms[i], Collections.<String, Long>emptyMap());
            Long k = games(g, c);
            n[i] = k == null ? 0 : k;
            sum += n[i];
        }
        if (games > 0 && sum > 0) {
            midTitle = num(games);
            upright = g == Game.BEDWARS;
            if (upright) {
                for (int i = 1; i < ms.length; i++) shares.add(share(FOUR_SHORT[i - 1], n[i], games));
            } else {
                // the modes played most
                List<Integer> order = new ArrayList<>();
                for (int i = 1; i < ms.length; i++) if (n[i] > 0) order.add(i);
                order.sort((x, y) -> Long.compare(n[y], n[x]));
                int some = order.size() > 5 ? 4 : order.size();
                long rest = games;
                for (int i = 0; i < some; i++) {
                    shares.add(share(ms[order.get(i)].label, n[order.get(i)], games));
                    rest -= n[order.get(i)];
                }
                // so the parts add up (also games in modes the source does not list)
                if (rest * 200 >= games) shares.add(share("その他", rest, games));
            }
        }
    }

    private static Share share(String label, long part, long whole) {
        return new Share(label, whole <= 0 ? 0 : Math.min(1f, part / (float) whole), part == 0 ? "" : percent(part, whole));
    }

    private void roleShare(String label, long part, long whole) {
        shares.add(new Share(label, part / (float) whole, num(part)));
    }

    /** Murder Mystery wins in a role: 0 when the player has none at all, null when the period's are not known. */
    private static Long role(PlayerData d, Map<String, Long> shown, String k) {
        Map<String, Long> now = d.of(Game.MURDER);
        return shown.get(k) != null ? shown.get(k) : now.get(k) == null && (now.get("dw") != null || now.get("mw") != null) ? 0L : null;
    }

    /** "94%", with a decimal below ten ("3.1%"); "0%" of nothing. */
    public static String percent(long part, long whole) {
        double p = whole <= 0 ? 0 : Math.min(100, 100.0 * part / whole);
        return p > 0 && p < 9.95 ? String.format(Locale.US, "%.1f%%", p) : Math.round(p) + "%";
    }

    // ------------------------------------------------------------------ the right card

    /**
     * A period: the all-time ratios and what the period changed about them. All time: the big card has those ratios
     * already, so this one shows those of the last 24 hours (how the player is doing now, the question the totals
     * cannot answer); without games or a record of about a day, averages per game, which every source can give.
     */
    private void side(PlayerData d, Game g, Game.Mode m, boolean all, List<Ratio> rs, Map<String, Long> now, Map<String, Long> shown) {
        if (!all) {
            for (Ratio r : rs) {
                if (!Double.isNaN(r.of(now))) side.add(new Item(r.label, r.text(now), shown == null ? null : change(r, now, shown)));
            }
            if (!side.isEmpty()) sideTitle = History.Period.TOTAL.label;
            return;
        }
        if (shown == null) return;
        StatsCommand.View day = StatsCommand.view(d, g, m, History.Period.DAILY);
        // (a history that was last written days ago has no 24 hours either)
        boolean near = day.start <= 0 || System.currentTimeMillis() - day.start < 30 * 3600_000L;
        if (day.message == null && !day.partial && near && day.shown != null
                && val(day.shown, "w") + val(day.shown, "l") + val(day.shown, "d") > 0) {
            for (Ratio r : rs) {
                if (!Double.isNaN(r.of(day.shown))) side.add(new Item(r.label, r.text(day.shown), null));
            }
            sideTitle = History.Period.DAILY.label;
            return;
        }
        Long games = games(g, shown);
        if (games == null || games == 0) return;
        String[] f;
        switch (g) {
            case BEDWARS: f = new String[]{"ファイナル", "fk", "キル", "k", "デス", "d"}; break;
            case BOW_SPLEEF: f = new String[]{"矢", "t"}; break;
            case MURDER: f = new String[]{"キル", "k", "デス", "d", "弓キル", "bk"}; break;
            default: return;
        }
        for (int i = 0; i < f.length; i += 2) {
            if (shown.get(f[i + 1]) != null) side.add(new Item(f[i], "§f" + per(shown.get(f[i + 1]), games), null));
        }
        if (!side.isEmpty()) sideTitle = PER_GAME;
    }

    private static String per(long n, long of) { return String.format(Locale.US, "%.2f", n / (double) Math.max(1, of)); }

    private static String change(Ratio r, Map<String, Long> now, Map<String, Long> delta) {
        double v = change(r.percent, now, delta, r.a, r.b);
        return Double.isNaN(v) ? null : changeText(v, r.percent);
    }

    /** The ratio now minus the ratio before the period (its numbers taken off again); NaN when it cannot be said. */
    static double change(boolean percent, Map<String, Long> now, Map<String, Long> delta, String a, String b) {
        if (delta.get(a) == null || delta.get(b) == null) return Double.NaN;
        double x = val(now, a), y = val(now, b), x0 = Math.max(0, x - delta.get(a)), y0 = Math.max(0, y - delta.get(b));
        if (percent) return (y == 0 ? 0 : 100 * x / y) - (y0 == 0 ? 0 : 100 * x0 / y0);
        return x / Math.max(1, y) - x0 / Math.max(1, y0);
    }

    static String changeText(double v, boolean percent) {
        String s = String.format(Locale.US, percent ? "%.1f" : "%.2f", Math.abs(v));
        if (Double.parseDouble(s) == 0) return "§7+0";
        return (v > 0 ? "§a+" : "§c-") + s;
    }

    // ------------------------------------------------------------------ the small cards

    private void bottom(PlayerData d, Game g, Game.Mode m, boolean all, StatsCommand.View v, Map<String, Long> shown) {
        Map<String, Long> now = WsEstimate.with(d, g, m, d.of(g, m), true);
        Long games = games(g, shown);
        if (all) {
            if (g == Game.BEDWARS) {
                if (now.get("ws") != null || now.get("wse") != null) {
                    left.add(new Item(now.get("ws") == null ? "連勝（推定）" : "連勝", Game.ws(now, Game.BW_WS), null));
                }
                if (now.get("star") != null && now.get("fk") != null) left.add(new Item("Index", Game.index(now), null));
                if (!m.overall() && games != null) left.add(new Item("試合", Game.n(Collections.singletonMap("g", games), "g"), null));
            } else if (g == Game.DUELS) {
                if (now.get("ws") != null) left.add(new Item("連勝", Game.plain(now, "ws", Game.D_WS), null));
                if (now.get("bws") != null) left.add(new Item("最高連勝", Game.plain(now, "bws", Game.D_WS), null));
            }
        } else if (v.start > 0 && (v.end <= 0 || v.end > v.start)) {
            long end = v.end > 0 ? v.end : System.currentTimeMillis();
            boolean live = System.currentTimeMillis() - end < 3 * 60_000L;
            SimpleDateFormat f = new SimpleDateFormat("M/d HH:mm");
            left.add(new Item("開始", "§f" + f.format(new Date(v.start)), null));
            left.add(new Item("終わり", "§f" + (live ? Lang.t("今") : f.format(new Date(end))), null));
            left.add(new Item("長さ", "§f" + duration(end - v.start), null));
        }
        if (g != Game.BEDWARS && g != Game.DUELS) return;
        if (games != null && shown.get("w") != null) {
            Map<String, Long> wr = new java.util.HashMap<>();
            wr.put("w", shown.get("w"));
            wr.put("g", games);
            right.add(new Item("勝率", Game.percent(wr, "w", "g"), null));
        }
        if (g == Game.BEDWARS) {
            // always the player's whole career, whatever the period and mode
            Long star = d.of(g).get("star"), fk = d.of(g).get("fk");
            if (star != null && star > 0 && fk != null) {
                right.add(new Item(all && m.overall() ? "ファイナル/✫" : "通算 ファイナル/✫", "§6" + String.format(Locale.US, "%.1f", fk / (double) star), null));
            }
            // not "clutch" (a win after losing the own bed): Hypixel does not count those, so it cannot be worked out
            if (games != null && games > 0 && shown.get("bb") != null) right.add(new Item("ベッド/試合", "§f" + per(shown.get("bb"), games), null));
        } else if (games != null && games > 0) {
            if (shown.get("k") != null) right.add(new Item("キル/試合", "§f" + per(shown.get("k"), games), null));
            if (shown.get("d") != null) right.add(new Item("デス/試合", "§f" + per(shown.get("d"), games), null));
        }
    }

    /** "2h 34m", "6d 3h". */
    static String duration(long ms) {
        long min = (Math.max(0, ms) + 30_000L) / 60_000L;   // to the nearest minute
        if (min < 60) return min + "m";
        if (min < 48 * 60) return min / 60 + "h " + min % 60 + "m";
        return min / 1440 + "d " + min % 1440 / 60 + "h";
    }

    // ------------------------------------------------------------------ developer check

    /** DevTest: "level into/cost" for an experience. */
    public static String devLevel(long exp) {
        long[] p = levelProgress(exp);
        return p[0] + " " + p[1] + "/" + p[2];
    }

    /** DevTest: the change text for "a of b, of which da and db came in the period". */
    public static String devChange(long a, long b, long da, long db) {
        Map<String, Long> now = new java.util.HashMap<>(), delta = new java.util.HashMap<>();
        now.put("a", a);
        now.put("b", b);
        delta.put("a", da);
        delta.put("b", db);
        return changeText(change(false, now, delta, "a", "b"), false);
    }
}
