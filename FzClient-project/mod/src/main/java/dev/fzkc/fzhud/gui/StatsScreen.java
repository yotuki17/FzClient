package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.cosmetic.PlayerPreview;
import dev.fzkc.fzhud.cosmetic.SkinCache;
import dev.fzkc.fzhud.render.Anim;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.Guilds;
import dev.fzkc.fzhud.stats.History;
import dev.fzkc.fzhud.stats.PlayerData;
import dev.fzkc.fzhud.stats.PvCards;
import dev.fzkc.fzhud.stats.Sessions;
import dev.fzkc.fzhud.stats.StatsApi;
import dev.fzkc.fzhud.stats.StatsCommand;
import dev.fzkc.fzhud.stats.Tags;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatAllowedCharacters;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * /pv: a player's stats as a set of separate cards.
 * <ul>
 *   <li>Top bar: the games, the mode (a list that opens) and the period. Bottom bar: the name search, refresh, where
 *       the numbers come from and notes; it stops before the FzClient logo.</li>
 *   <li>Header: rank, name and guild tag, the tags; under them the star (or Duels title) with its progress.</li>
 *   <li>Left column: level and skin (drag to turn it), under it the period's times or the streaks.</li>
 *   <li>Right column: the period's numbers; games per mode (or the mode's part of everything) next to the ratios;
 *       guild and averages. What each card says comes from {@link PvCards}; a card with nothing to say is left out
 *       and the others take its room.</li>
 * </ul>
 */
public class StatsScreen extends FzScreen {
    /** Space between the cards, height of the two bars and of the controls in them. */
    private static final float GAP = 7, BAR_H = 22, CTRL_H = 16, CHIP_H = 16;
    /** Inner edge of a card, and width of the open mode list. */
    private static final float PAD = 10, LIST_W = 300;
    private static final int[] CODE_RGB = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
    /**
     * The sixteen text colours as the cards show them (0 = as Minecraft has them). On the dark cards its dark colours
     * (black, dark blue, dark red...) hardly show and are lighter; on the light ones (neo-brutal) the light colours are
     * darker. The steps of a scale stay apart: a dark colour stays below the light one next to it.
     */
    private static final int[] ON_DARK = {0x808080, 0x6A6AD8, 0x2FB84A, 0, 0xD06060, 0xC860C8, 0, 0, 0x808080, 0x7B7BFF, 0, 0, 0, 0, 0, 0},
            ON_LIGHT = {0x16161B, 0x0000AA, 0x0B6E0B, 0x00757C, 0x990000, 0x85008A, 0xB85F00, 0x666A72, 0x55585E, 0x4444D8,
                    0x24902C, 0x008C9E, 0xD03636, 0xC02FC0, 0x96700A, 0x16161B};

    private final Anim open = new Anim(0f, 12f);
    /** 0 -> 1 whenever the cards show something new (they come in one after another). */
    private final Anim enter = new Anim(1f, 9f);
    private final Anim tabX = new Anim(0f, 16f), tabW = new Anim(0f, 16f);     // the chosen game
    private final Anim segX = new Anim(0f, 16f), segW = new Anim(0f, 16f);     // the chosen period
    private final Anim listAnim = new Anim(0f, 16f);                            // the mode list
    private boolean tabSet, segSet, listOpen;
    private final Map<Object, Anim> anims = new HashMap<>();

    private Game game;
    private Game.Mode mode;
    private History.Period period;

    private String name;
    private UUID id;
    private PlayerData data;
    private String error;
    /** What to do about the error. */
    private String errorHint;
    private boolean loading;
    /** Why the stats shown could not be fetched again (an older copy is shown), or null. */
    private String stale;
    /** The refresh button: when it was last pressed, and what came of it (shown in the bottom bar for a few seconds). */
    private long refreshAt, refreshDoneAt;
    private String refreshDone;
    /** Counts lookups, so an older answer that arrives late is ignored. */
    private int request;

    private StatsCommand.View view;
    /** What the cards say for that view. */
    private PvCards cards;
    private Game viewGame;
    private Game.Mode viewMode;
    private History.Period viewPeriod;
    private PlayerData viewData;
    private int viewVersion;

    /** The guild and the player the name line and the guild's card were made for. */
    private Guilds.Guild guild;
    private PlayerData titleData;
    private PvCards titleCards;
    private String title, titleName;
    private List<PvCards.Item> guildItems = Collections.emptyList();

    private String search = "";

    private float yaw = 25f, yawTarget = 25f;
    private boolean turning;
    private int turnX;
    private final long openedAt = System.currentTimeMillis();

    /** Drawn over everything at the end of the frame (a tag's reason), or null. */
    private String tip;
    private int tipX, tipY;

    /** DevTest: shown instead of the player's tags. */
    private List<Tags.Tag> devTags;
    /** DevTest: where the mouse seems to be, or null. */
    private float[] devMouse;

    public StatsScreen(String name, Game game, Game.Mode mode, History.Period period) {
        this.game = game;
        this.mode = mode == null ? Game.Mode.OVERALL : mode;
        this.period = period;
        load(name);
    }

    public StatsScreen(String name, Game game, History.Period period) {
        this(name, game, Game.Mode.OVERALL, period);
    }

    @Override
    public void initGui() {
        super.initGui();
        Keyboard.enableRepeatEvents(true);
    }

    // ---------------------------------------------------------------- loading

    private void load(String who) {
        name = who;
        id = null;
        data = null;
        error = null;
        stale = null;
        refreshDone = null;
        loading = true;
        final int req = ++request;
        UUID known = StatsCommand.uuidInTab(who);
        if (known != null) fetch(req, known, who);
        else {
            new Thread(() -> {
                UUID found = StatsCommand.lookup(who);
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(() -> {
                    if (req != request) return;
                    if (found == null) {
                        loading = false;
                        error = Lang.f("{0} というプレイヤーが見つかりません", who);
                        errorHint = "名前を確認して、もう一度検索してください";
                    } else fetch(req, found, who);
                });
            }, "FzClient-NameLookup").start();
        }
    }

    private void fetch(int req, UUID uuid, String who) {
        fetch(req, uuid, who, false);
    }

    /** The refresh button (and F5): this player again now, past the copy of the last 30 seconds. */
    private void refresh() {
        long now = System.currentTimeMillis();
        if (loading || now - refreshAt < 3_000L) return;
        refreshAt = now;
        if (id == null) {
            load(name);   // the name was not found (or Mojang did not answer)
            return;
        }
        error = null;
        stale = null;
        refreshDone = null;
        loading = true;
        Sessions.again(id);
        fetch(++request, id, name, true);
    }

    private void fetch(int req, UUID uuid, String who, boolean force) {
        id = uuid;
        Tags.get(uuid, who);       // tags and the skin load at the same time as the stats
        SkinCache.get(uuid, who);
        Guilds.ask(uuid, force);   // (does nothing without a Hypixel key)
        // the numbers already known are shown while this player is fetched again ("更新中…" under the name)
        PlayerData cached = StatsApi.peek(uuid);
        if (cached != null) data = cached;
        final long had = data == null ? 0 : data.dataAt;
        StatsApi.fetchFresh(uuid, who, force, (d, why) -> {
            if (req != request) return;
            loading = false;
            if (force && why == null) {
                refreshDone = d.dataAt > had ? "§a" + Lang.t("更新しました") : "§e" + Lang.t("これより新しいデータなし");
                refreshDoneAt = System.currentTimeMillis();
            }
            data = d;
            name = d.name;
            stale = why;
        }, err -> {
            if (req != request) return;
            loading = false;
            error = Lang.t("統計を取得できませんでした: ") + err;
            errorHint = "少し待ってから「更新」か F5 でもう一度";
        });
    }

    private StatsCommand.View view() {
        if (data == null) return null;
        int version = Sessions.version;
        if (view == null || viewData != data || viewGame != game || viewMode != mode || viewPeriod != period
                || viewVersion != version) {
            // the cards come in again for another player, game, mode or period, not for newer numbers of the same
            if (view == null || viewGame != game || viewMode != mode || viewPeriod != period
                    || !viewData.id.equals(data.id)) enter.snap(0f);
            viewVersion = version;
            view = StatsCommand.view(data, game, mode, period);
            cards = PvCards.of(data, game, mode, period, view);
            viewData = data;
            viewGame = game;
            viewMode = mode;
            viewPeriod = period;
        }
        return view;
    }

    /** The texts that hold the guild, made again when it arrives or the player or the cards change. */
    private void titles() {
        Guilds.Guild g = data == null || data.nicked ? null : Guilds.get(id);
        if (title != null && g == guild && titleData == data && titleCards == cards && name.equals(titleName)) return;
        guild = g;
        titleData = data;
        titleCards = cards;
        titleName = name;
        guildItems = PvCards.guild(g);
        title = data == null ? "§f" + name : data.display() + (g == null || g.tag == null ? "" : " " + g.color + "[" + g.tag + "]");
        if (data != null && cards != null && !cards.line.isEmpty() && !cardLine()) {
            // a star without its progress does not fill a line of its own: in front of the name, as in the game's chat
            title = cards.line + "§r " + title + (cards.gained == null ? "" : " " + cards.gained);
        }
    }

    // ---------------------------------------------------------------- layout

    private float W() { return Ui.bareW(vw, 640); }
    private float H() { return Ui.bareH(vh, 370); }
    private float px() { return Ui.menuX(vw, W()); }
    private float py() { return (vh - H()) / 2f; }
    private float ctrlY() { return py() + (BAR_H - CTRL_H) / 2f; }

    /** How much bigger than in the smallest window the cards' texts may be. */
    private float zoom() { return Math.max(1f, Math.min(1.3f, H() / 330f)); }

    /** The bottom bar (x, y, w, h): under the cards, next to the logo when that is in the way. */
    private float[] strip() {
        float x = px(), w = W(), y = cardsBottom() + GAP;
        float[] l = Decoration.cornerRect(vw, vh);
        if (l != null && l[1] < y + BAR_H + 3) {
            if (Ui.menuOnRight()) {
                float nx = Math.max(x, l[0] + l[2] + 8);
                w -= nx - x;
                x = nx;
            } else {
                w = Math.min(w, l[0] - 6 - x);
            }
        }
        return new float[]{x, y, Math.max(120f, w), BAR_H};
    }

    /** Where the cards end: above the bottom bar, and above a logo made bigger than that. */
    private float cardsBottom() {
        float b = py() + H() - BAR_H - GAP;
        float[] l = Decoration.cornerRect(vw, vh);
        if (l != null && l[0] < px() + W() && l[0] + l[2] > px()) b = Math.min(b, l[1] - 4);
        return b;
    }

    /** Width of the left column: a third, so the three small cards at the bottom are equally wide. */
    private float leftW() { return (W() - 2 * GAP) / 3f; }

    /** The header has its second line (the star or the title, with its bar). */
    private boolean cardLine() { return data == null ? loading : cards != null && cards.progress >= 0f; }

    private float headH() { return (cardLine() ? 46 : 29) * (0.5f + 0.5f * zoom()); }

    private float cardsY() { return py() + BAR_H + GAP + headH() + GAP; }

    /** Height of the small cards at the bottom (three lines). */
    private float smallH() { return 12 + 3 * 11 * zoom(); }

    /** The card with the skin (x, y, w, h). */
    private float[] skinRect() {
        float y = cardsY(), h = cardsBottom() - y;
        if (error == null && (data == null || cards != null && !cards.left.isEmpty())) h -= smallH() + GAP;
        return new float[]{px(), y, leftW(), h};
    }

    private boolean overSkin(int mx, int my) {
        float[] s = skinRect();
        return Ui.within(mx, my, s[0], s[1], s[2], s[3]);
    }

    private Anim anim(Object key) {
        Anim a = anims.get(key);
        if (a == null) {
            a = new Anim(0, 14f);
            anims.put(key, a);
        }
        return a;
    }

    /** A game's name on its tab (Murder Mystery in short). */
    private static String tabLabel(Game g) { return g == Game.MURDER ? "Murder" : g.label; }

    /**
     * The games in the top bar (x, w, 1 with its name / 0 only the item): all names when they fit left of the mode and
     * the period, else only the chosen one's, else none.
     */
    private float[][] tabRects() {
        Game[] gs = Game.values();
        float[] m = modeRect();
        float x = px() + 4, room = (m != null ? m[0] : periodSegs()[0][0]) - 7 - x;
        float all = 0;
        for (Game g : gs) all += 24 + R.width(tabLabel(g));
        int names = all <= room ? 2 : (gs.length - 1) * 20 + 26 + R.width(tabLabel(game)) <= room ? 1 : 0;
        // some of the room left over goes to the tabs
        float extra = names == 2 ? Math.min(10f, (room - all) / gs.length) : 0;
        float[][] r = new float[gs.length][];
        for (int i = 0; i < gs.length; i++) {
            boolean named = names == 2 || names == 1 && gs[i] == game;
            float w = named ? 24 + R.width(tabLabel(gs[i])) + extra : 20;
            r[i] = new float[]{x, w, named ? 1 : 0};
            x += w;
        }
        return r;
    }

    private static String periodLabel(History.Period p) {
        boolean en = Lang.english();
        switch (p) {
            case DAILY: return en ? "24h" : "24時間";
            case WEEKLY: return en ? "7d" : "7日";
            case MONTHLY: return en ? "30d" : "30日";
            default: return en ? "All time" : "全期間";
        }
    }

    /** The period switch at the right end of the top bar: x, y, w, h of each part. */
    private float[][] periodSegs() {
        History.Period[] ps = History.Period.values();
        float pad = W() < 520 ? 9 : 13;
        float[][] r = new float[ps.length][];
        float total = 0;
        for (History.Period p : ps) total += R.width(periodLabel(p)) + pad;
        float x = px() + W() - 3 - total;
        for (int i = 0; i < ps.length; i++) {
            float w = R.width(periodLabel(ps[i])) + pad;
            r[i] = new float[]{x, ctrlY(), w, CTRL_H};
            x += w;
        }
        return r;
    }

    /** The mode's name, cut in a small menu. */
    private String modeText() { return Ui.trim(mode.label, W() < 520 ? 54 : 80); }

    /** The button that opens the mode list, left of the periods (x, y, w, h), or null for a game without modes. */
    private float[] modeRect() {
        if (game.modes().length <= 1) return null;
        float w = R.width(modeText()) + 25;
        return new float[]{periodSegs()[0][0] - 6 - w, ctrlY(), w, CTRL_H};
    }

    private int listCols() {
        float w = Math.min(W(), LIST_W) - 16;
        return Math.max(2, Math.min(4, (int) ((w + 4) / 84f)));
    }

    /** The open mode list under its button, or null. */
    private float[] listRect() {
        float[] m = modeRect();
        if (m == null) return null;
        int cols = listCols(), rows = (game.modes().length + cols - 1) / cols;
        float w = Math.min(W(), LIST_W);
        return new float[]{Math.min(m[0], px() + W() - w), py() + BAR_H + 3, w, 16 + rows * CHIP_H + (rows - 1) * 4};
    }

    private float[] chipRect(float[] list, int i) {
        int cols = listCols();
        float w = (list[2] - 16 - (cols - 1) * 4) / cols;
        return new float[]{list[0] + 8 + (i % cols) * (w + 4), list[1] + 8 + (i / cols) * (CHIP_H + 4), w, CHIP_H};
    }

    /** The search box in the bottom bar. */
    private float[] searchRect() {
        float[] s = strip();
        return new float[]{s[0] + 3, s[1] + 3, Math.max(90f, Math.min(150f, s[2] * 0.29f)), CTRL_H};
    }

    /** The refresh button next to it; as wide as its longer text, so it does not jump, or only the sign. */
    private float[] refreshRect() {
        float[] s = searchRect();
        float w = Math.max(R.width(Lang.t("更新")), R.width(Lang.t("更新中…"))) + 14;
        if (strip()[2] < 330) w = CTRL_H + 2;
        return new float[]{s[0] + s[2] + 5, s[1], w, CTRL_H};
    }

    // ---------------------------------------------------------------- colours

    /** Text on a filled accent (the chosen period / mode): dark on a light accent, white on a dark one. */
    private static int onAccent() {
        return darkOnAccent() ? 0xFF0A1418 : 0xFFFFFFFF;
    }

    /** The accent is light, so the text on it is dark (and drawn without Minecraft's shadow, which only smudges it). */
    private static boolean darkOnAccent() {
        return Ui.luma(Ui.accent) > 0.6f;
    }

    /**
     * On the light (neo-brutal) panels Minecraft's light colours (white, yellow, light green...) are unreadable:
     * they are swapped for their darker versions there. Other styles get the text as it is.
     */
    private static String fit(String s) {
        if (!Ui.light() || s == null || s.indexOf('§') < 0) return s;
        char[] c = s.toCharArray();
        for (int i = 0; i + 1 < c.length; i++) {
            if (c[i] != '§') continue;
            switch (Character.toLowerCase(c[i + 1])) {
                case 'f': c[i + 1] = '0'; break;
                case 'e': c[i + 1] = '6'; break;
                case 'a': c[i + 1] = '2'; break;
                case 'b': c[i + 1] = '3'; break;
                case '7': c[i + 1] = '8'; break;
                case 'd': c[i + 1] = '5'; break;
                default: break;
            }
            i++;
        }
        return new String(c);
    }

    /** RGB of the first Minecraft colour code in a text (white without one). */
    private static int rgbOf(String s) {
        if (s != null) {
            for (int i = 0; i + 1 < s.length(); i++) {
                if (s.charAt(i) != '§') continue;
                int k = "0123456789abcdef".indexOf(Character.toLowerCase(s.charAt(i + 1)));
                if (k >= 0) return CODE_RGB[k];
            }
        }
        return 0xFFFFFF;
    }

    /** A value with a colour, so the font does not draw it in the label colour. */
    private static String value(String v) {
        return v == null ? "§8?" : v.startsWith("§") ? v : "§f" + v;
    }

    /** A text taken apart at its colour codes: the pieces (with bold and the like kept), their colours and places. */
    private static final class Pieces {
        final List<String> text = new ArrayList<>();
        final List<Integer> rgb = new ArrayList<>();
    }

    private static final Map<String, Pieces> PIECES = new HashMap<>();
    private static boolean piecesLight;

    private static Pieces pieces(String s) {
        boolean light = Ui.light();
        if (light != piecesLight || PIECES.size() > 512) {
            PIECES.clear();
            piecesLight = light;
        }
        Pieces p = PIECES.get(s);
        if (p != null) return p;
        p = new Pieces();
        int from = 0, color = -1;   // -1: the text colour
        for (int i = 0; i <= s.length(); i++) {
            int k = -2;
            if (i + 1 < s.length() && s.charAt(i) == '§') {
                char c = Character.toLowerCase(s.charAt(i + 1));
                k = c == 'r' ? -1 : "0123456789abcdef".indexOf(c);
                if (k < 0 && c != 'r') k = -2;
            }
            if (i < s.length() && k == -2) continue;
            if (i > from) {
                p.text.add(s.substring(from, i));
                int[] table = light ? ON_LIGHT : ON_DARK;
                p.rgb.add(color < 0 ? -1 : table[color] != 0 ? table[color] : CODE_RGB[color]);
            }
            color = k;
            from = i + 2;
            i++;
        }
        PIECES.put(s, p);
        return p;
    }

    /** Draws a text with colour codes in the cards' colours (see ON_DARK); {@code base} is for what has none. */
    private static void colored(String s, float x, float y, float scale, int base, float a) {
        Pieces p = pieces(s);
        for (int i = 0; i < p.text.size(); i++) {
            String t = p.text.get(i);
            int rgb = p.rgb.get(i);
            R.textScaled(t, x, y, scale, R.alpha(rgb < 0 ? base : 0xFF000000 | rgb, a));
            x += R.width(t) * scale;
        }
    }

    /** Draws a value in its colour (white, or the light cards' ink, without one). */
    private static void valueText(String raw, float x, float y, float scale, float a) {
        colored(value(raw), x, y, scale, Ui.text, a);
    }

    private static List<String> wrap(String s, float w) {
        return R.font().listFormattedStringToWidth(s, Math.max(20, (int) w));
    }

    /** Wrapped as narrow as it can be without needing another line, so the last line is not one lonely word. */
    private static List<String> balanced(String s, float w) {
        List<String> lines = wrap(s, w);
        if (lines.size() < 2) return lines;
        int lo = Math.max(20, (int) (w / 2f)), hi = Math.max(20, (int) w);
        while (lo < hi) {
            int mid = (lo + hi) / 2;
            if (wrap(s, mid).size() <= lines.size()) hi = mid;
            else lo = mid + 1;
        }
        return wrap(s, hi);
    }

    // ---------------------------------------------------------------- drawing

    /** The cards' corners: one modest radius, or the low cards would look like pills next to the tall ones. */
    private static float corner() { return Math.min(8.5f, Ui.rad(8f)); }

    /** The corners {@link #plate} gives a card of this height, by style. */
    private static float corner(float h) {
        switch (Ui.style()) {
            case Ui.GLASS: case Ui.AURORA: return corner();
            case Ui.TERMINAL: return 0f;
            case Ui.BRUTAL: return Ui.rad(4f);
            default: return Math.min(h / 2f, Ui.rad(5f));
        }
    }

    /** A card's body in the chosen style, dense enough to read numbers on (there is no panel behind the cards). */
    private static void plate(float x, float y, float w, float h, float a) {
        // the world shows through the cards: a denser layer under them (more with the glass's blur on, when the
        // glass itself is thinner). The light style's cards are dense enough.
        int style = Ui.style(), under = (int) ((style == Ui.GLASS && Glass.blurActive() ? 0xF4 : 0xD8) * Ui.opacity()) << 24;
        if (style == Ui.GLASS) {
            float r = corner();
            R.rounded(x, y, w, h, r, R.alpha(under | Ui.panelRgb(), a));
            Glass.surface(x, y, w, h, r, a, 0f, 0f, 0.35f, 0.5f);   // a faint edge and little light: the numbers come first
            return;
        }
        if (style == Ui.AURORA) {
            float r = corner();
            R.rounded(x, y, w, h, r, R.alpha(under | Ui.panelRgb(), a));
            R.rounded(x, y, w, h, r, R.alpha(Ui.panelShade(0.05f, 0xD0), a));
            R.roundedOutline(x, y, w, h, r, 1f, R.alpha(0x1EFFFFFF, a));
            return;
        }
        if (style == Ui.TERMINAL) R.rect(x, y, w, h, R.alpha(Math.max(0xD0, (int) (0xF0 * Ui.opacity())) << 24 | 0x030504, a));
        else if (style != Ui.BRUTAL) R.rounded(x, y, w, h, Math.min(h / 2f, Ui.rad(5f)), R.alpha(under | Ui.panelRgb(), a));
        Ui.card(x, y, w, h, 0f, 0f, a);
    }

    @Override
    protected void render(int mx, int my, float pt) {
        float o = open.update(1f);
        if (devMouse != null) {
            mx = (int) devMouse[0];
            my = (int) devMouse[1];
        }
        tip = null;
        Ui.plainGreys();
        Ui.backdrop(vw, vh, o);
        StatsCommand.View v = error == null ? view() : null;
        titles();

        drawBar(mx, my, o);
        drawHeader(mx, my, o);
        drawSkin(mx, my, o);
        drawCards(v, o);
        drawStrip(v, mx, my, o);
        drawList(mx, my, o);
        drawTip(o);

        Decoration.corner(vw, vh, o);
    }

    private void tip(String s, int mx, int my) {
        tip = s;
        tipX = mx;
        tipY = my;
    }

    // ---------------------------------------------------------------- the top bar

    private void drawBar(int mx, int my, float o) {
        plate(px(), py(), W(), BAR_H, o);
        Game[] gs = Game.values();
        float[][] t = tabRects();
        float y = ctrlY();
        boolean light = Ui.light();
        // the mark slides to the chosen game
        float[] on = t[game.ordinal()];
        if (!tabSet) {
            tabX.snap(on[0]);
            tabW.snap(on[1]);
            tabSet = true;
        }
        float sx = tabX.update(on[0]), sw = tabW.update(on[1]);
        R.rounded(sx, y, sw, CTRL_H, Ui.rad(5f), R.alpha(Ui.accentA(light ? 0x30 : 0x34), o));
        R.roundedOutline(sx, y, sw, CTRL_H, Ui.rad(5f), 1f, R.alpha(Ui.accentA(0x90), o));
        for (int i = 0; i < gs.length; i++) {
            float x = t[i][0], w = t[i][1];
            boolean over = !listOpen && Ui.within(mx, my, x, py(), w, BAR_H);
            float hv = anim("tab" + i).update(over && gs[i] != game ? 1 : 0);
            if (hv > 0.01f) R.rounded(x, y, w, CTRL_H, Ui.rad(5f), R.alpha(light ? 0x14000000 : 0x1CFFFFFF, o * hv));
            boolean named = t[i][2] > 0;
            float lw = named ? R.width(tabLabel(gs[i])) + 4 : 0, ix = x + (w - 12 - lw) / 2f;
            if (o > 0.6f) item(icon(gs[i]), ix, y + 2, 12);
            if (named) R.text(tabLabel(gs[i]), ix + 16, y + 4, R.alpha(gs[i] == game ? Ui.text : Ui.textA(0xA8), o));
            else if (over) tip(gs[i].label, mx, my);
        }
        drawFilters(mx, my, o);
    }

    private void drawFilters(int mx, int my, float o) {
        float[] m = modeRect();
        if (m != null) {
            float hv = anim("mode").update(listOpen || Ui.within(mx, my, m[0], m[1], m[2], m[3]) ? 1 : 0);
            Ui.button(m[0], m[1], m[2], m[3], "", hv, o);
            R.text(modeText(), m[0] + 8, m[1] + 4, R.alpha(Ui.buttonText(), o));
            // the arrow turns over while the list is open
            GlStateManager.pushMatrix();
            GlStateManager.translate(m[0] + m[2] - 9.5f, m[1] + m[3] / 2f, 0f);
            GlStateManager.rotate(180f * listAnim.value, 0f, 0f, 1f);
            R.triangleDown(0f, -1.5f, 3f, R.alpha(Ui.MUTED, o));
            GlStateManager.popMatrix();
        }

        // periods: one bar, the chosen part filled (the fill slides); dimmed for a mode that cannot have them
        float[][] p = periodSegs();
        History.Period[] ps = History.Period.values();
        float x = p[0][0], total = p[p.length - 1][0] + p[p.length - 1][2] - x;
        boolean dim = !mode.overall() && (game != Game.BEDWARS || !Sessions.available());
        R.rounded(x, p[0][1], total, CTRL_H, Ui.rad(5f), R.alpha(Ui.light() ? 0xFFE2E7ED : 0x3A000000, o));
        int sel = period.ordinal();
        if (!segSet) {
            segX.snap(p[sel][0]);
            segW.snap(p[sel][2]);
            segSet = true;
        }
        float sx = segX.update(p[sel][0]), sw = segW.update(p[sel][2]);
        R.rounded(sx + 1, p[0][1] + 1, sw - 2, CTRL_H - 2, Ui.rad(4f), R.alpha(dim ? Ui.accentA(0x66) : Ui.accent, o));
        for (int i = 0; i < ps.length; i++) {
            boolean on = i == sel;
            float hv = anim("p" + i).update(!on && !listOpen && Ui.within(mx, my, p[i][0], p[i][1], p[i][2], CTRL_H) ? 1 : 0);
            if (hv > 0.01f) R.rounded(p[i][0] + 1, p[i][1] + 1, p[i][2] - 2, CTRL_H - 2, Ui.rad(4f), R.alpha(Ui.light() ? 0x14000000 : 0x1CFFFFFF, o * hv));
            int col = on ? (dim ? Ui.text : onAccent()) : Ui.textA(dim ? 0x66 : 0xB4);
            boolean ns = R.noShadow;
            R.noShadow = ns || on && !dim && darkOnAccent();
            R.textCentered(periodLabel(ps[i]), p[i][0] + p[i][2] / 2f, p[i][1] + 4, R.alpha(col, o));
            R.noShadow = ns;
        }
    }

    // ---------------------------------------------------------------- the header

    private void drawHeader(int mx, int my, float o) {
        float x = px(), y = py() + BAR_H + GAP, w = W(), h = headH(), z = h / (cardLine() ? 46f : 29f);
        plate(x, y, w, h, o);
        float ix = x + PAD, iw = w - 2 * PAD, mid = y + 14.5f * z;

        // the name takes what the tags leave, the tags at most a good third
        float tagsW = id == null ? 0 : drawTags(mx, my, x + w - PAD, mid, iw * 0.38f, o);
        String shown = title;
        float room = iw - (tagsW > 0 ? tagsW + 10 : 0);
        float s = Math.max(0.9f, Math.min(1.65f * z, room / Math.max(1f, R.width(shown))));
        if (R.width(shown) * s > room) shown = Ui.trim(shown, room / s);
        colored(shown, ix, mid - 4 * s, s, Ui.text, o);
        if (!cardLine()) return;

        float ly = y + 27.5f * z, lm = ly + 5 * z, s2 = 1.4f * z;
        if (data == null) {
            R.rounded(ix, ly + 1, iw, 9 * z, 3f, R.alpha(pulse(), o));
            return;
        }
        // the star or title, the bar in brackets, and what the period brought
        String line = cards.line, gain = cards.gained;
        float lw = R.width(line), gs = 1.15f * z, gw = gain == null ? 0 : R.width(gain) * gs;
        if (lw * s2 > iw * 0.5f) s2 = Math.max(0.8f, iw * 0.5f / lw);
        colored(line, ix, lm - 4 * s2, s2, Ui.text, o);
        float bx = ix + lw * s2 + 8, bw = ix + iw - bx - (gain == null ? 0 : gw + 8);
        boolean bar = cards.progress >= 0f && bw >= 40;
        if (bar) levelBar(bx, ly, bw, 10 * z, cards.progress * enter.value, o);
        if (gain != null) colored(gain, bar ? ix + iw - gw : bx, lm - 4 * gs, gs, Ui.MUTED, o);
    }

    /** "[■■■□□□]": the filled part aqua, also inside the piece it ends in. */
    private static void levelBar(float x, float y, float w, float h, float part, float o) {
        boolean light = Ui.light();
        int frame = R.alpha(light ? 0xFF7A7F88 : 0xFF8A9096, o), full = R.alpha(light ? 0xFF16A7B8 : 0xFF55FFFF, o),
                empty = R.alpha(light ? 0xFFA9B2BD : 0x78C4CCD2, o);
        float t = 1.5f, in = 4.5f;
        int n = Math.max(10, Math.min(40, Math.round((w - 2 * in) / 11f)));
        float step = (w - 2 * in + 1.5f) / n, seg = step - 1.5f, fill = part * n;
        R.batchBegin();
        for (int side = 0; side < 2; side++) {
            float ex = side == 0 ? x : x + w - t, tx = side == 0 ? x + t : x + w - t - 1.5f;
            R.batchRect(ex, y, t, h, frame);
            R.batchRect(tx, y, 1.5f, t, frame);
            R.batchRect(tx, y + h - t, 1.5f, t, frame);
        }
        for (int i = 0; i < n; i++) {
            float sx = x + in + i * step, f = Math.max(0f, Math.min(1f, fill - i)) * seg;
            if (f < seg) R.batchRect(sx + f, y + 1.5f, seg - f, h - 3f, empty);
            if (f > 0f) R.batchRect(sx, y + 1.5f, f, h - 3f, full);
        }
        R.batchEnd();
    }

    /**
     * The tags as coloured chips that end at {@code right} (the reason shows when the mouse is on one). What does not
     * fit goes into a "+2" chip, and failed lookups into a red one, both with their texts in the tooltip.
     * Returns the width used.
     */
    private float drawTags(int mx, int my, float right, float cy, float max, float o) {
        List<Tags.Tag> tags = Tags.withWatchlist(id, name, devTags != null ? devTags : Tags.get(id));
        List<String> problems = Tags.problems(id);
        float y = cy - 6.5f, used = 0;
        if (!problems.isEmpty()) {
            // why a lookup failed (a wrong key, a limit), so a missing tag is not a mystery
            StringBuilder why = new StringBuilder();
            for (String p : problems) why.append(why.length() == 0 ? "§c" : "\n§c").append(Lang.t(p));
            used += chip("§c! " + Lang.t("タグの取得エラー"), 0xFF5555, right, y, max, mx, my, why.toString(), o) + 4;
        }
        if (tags.isEmpty()) {
            if (!problems.isEmpty()) return used - 4;
            boolean any = Tags.watcherOn() || Tags.xadiaOn() || Tags.coralOn();
            String none = Ui.trim(Tags.loading(id) ? "タグを確認中…" : any ? "タグなし" : "タグの確認はオフ", max);
            R.text(none, right - R.width(none), cy - 4, R.alpha(Ui.MUTED, o));
            return R.width(none);
        }
        // which ones fit, keeping room for the "+n" chip
        int n = tags.size(), show = 0;
        String[] text = new String[n];
        float sum = used;
        for (int i = 0; i < n; i++) {
            String t = tags.get(i).text;
            int end = t.indexOf("§r");   // the name only; the reason goes into the tooltip
            text[i] = end > 0 ? t.substring(0, end) : t;
            sum += R.width(text[i]) + 14;
            if (i > 0 && sum > max + 4 - (i < n - 1 ? 26 : 0)) break;
            show = i + 1;
        }
        if (show < n) {
            StringBuilder more = new StringBuilder();
            for (int i = show; i < n; i++) more.append(i == show ? "" : "\n").append(tags.get(i).source).append(": ").append(tags.get(i).text);
            used += chip("§7+" + (n - show), 0xAAAAAA, right - used, y, 30, mx, my, more.toString(), o) + 4;
        }
        for (int i = show - 1; i >= 0; i--) {
            used += chip(text[i], rgbOf(text[i]), right - used, y, Math.max(44, max - used), mx, my,
                    tags.get(i).source + ": " + tags.get(i).text, o) + 4;
        }
        return used - 4;
    }

    /** One chip ending at {@code right}; returns its width. */
    private float chip(String text, int rgb, float right, float y, float max, int mx, int my, String why, float o) {
        String t = Ui.trim(text, max - 10);
        float w = R.width(t) + 10, x = right - w;
        R.rounded(x, y, w, 13, Ui.rad(4f), R.alpha(((Ui.light() ? 0x24 : 0x30) << 24) | rgb, o));
        R.roundedOutline(x, y, w, 13, Ui.rad(4f), 1f, R.alpha(0x70000000 | rgb, o));
        colored(t, x + 5, y + 3, 1f, Ui.text, o);
        if (!listOpen && Ui.within(mx, my, x, y, w, 13)) tip(why, mx, my);
        return w;
    }

    // ---------------------------------------------------------------- the left column

    private void drawSkin(int mx, int my, float o) {
        float[] r = skinRect();
        float x = r[0], y = r[1], w = r[2], h = r[3], cx = x + w / 2f, z = zoom();
        boolean light = Ui.light();
        plate(x, y, w, h, o);
        // a soft glow rising from the floor, inside the card's edge (the outlines of some styles lie half outside)
        float in = Ui.style() == Ui.GLASS || Ui.style() == Ui.TERMINAL ? 1f : light ? 0.75f : 0.5f;
        Glass.fill(x + in, y + h * 0.35f, w - 2 * in, h * 0.65f - in, corner(h) - in, 0, R.alpha(Ui.accentA(light ? 0x08 : 0x0A), o),
                R.alpha(Ui.accentA(light ? 0x26 : 0x2C), o));
        float top = y + 8;
        if (error == null && cards != null && data != null && cards.level != null) {
            String l = Lang.t("レベル") + " §e" + cards.level;
            float s = Math.min(1.3f * z, (w - 14) / R.width(l));
            colored(l, cx - R.width(l) * s / 2f, top, s, Ui.MUTED, o);
            top += 8 * s + 4;
        }
        float foot = y + h - 27;
        yaw += (yawTarget - yaw) * 0.25f;
        SkinCache.Skin sk = id == null ? null : SkinCache.get(id, name);
        if (sk != null && !sk.loading()) {
            float age = (System.currentTimeMillis() - openedAt) / 50f;
            float size = Math.max(22f, Math.min((foot - top - 2) / 2.05f, w / 1.5f));
            // the shadow: a little wider than the arms, whatever the size
            float fw = size * 1.15f, fh = size * 0.11f;
            R.rounded(cx - fw / 2f, foot - fh / 2f, fw, fh, fh / 2f, R.alpha(light ? 0x2A000000 : 0x66000000, o));
            if (o > 0.5f) PlayerPreview.drawSkin(sk.skin, sk.slim, cx, foot, size, yaw, sk.cape, age);
        } else if (error != null && id == null) {
            R.textScaledCentered("?", cx, y + h / 2f - 16f, 4f, R.alpha(Ui.textA(0x38), o));
        } else {
            // the name or the skin is on its way: three dots that light up in turn
            double t = System.currentTimeMillis() / 160.0;
            for (int i = 0; i < 3; i++) {
                float p = 0.5f + 0.5f * (float) Math.sin(t - i * 0.9);
                R.rounded(cx - 11 + i * 8, y + h / 2f - 3, 6, 6, 3f, R.alpha(Ui.textA((int) (0x28 + 0x78 * p)), o));
            }
        }
        if (error != null || data != null && data.nicked) return;   // no numbers, so no mode either
        boolean turn = sk != null && overSkin(mx, my) && !turning && !listOpen;
        String under = turn ? "ドラッグで回転" : "(" + (game.modes().length > 1 ? mode.label : game.label) + ")";
        R.textCentered(Ui.trim(under, w - 8), cx, y + h - 14, R.alpha(Ui.MUTED, o));
    }

    // ---------------------------------------------------------------- the cards

    private void drawCards(StatsCommand.View v, float o) {
        float x = px() + leftW() + GAP, w = W() - leftW() - GAP, y = cardsY(), b = cardsBottom(), z = zoom();
        if (error != null) {
            plate(x, y, w, b - y, o);
            empty(x, y, w, b - y, "§c" + error, Lang.t(errorHint), o);
            return;
        }
        if (v == null) {
            skeleton(x, y, w, b, o);
            return;
        }
        PvCards c = cards;
        float t = enter.update(1f), sh = smallH();
        if (!c.left.isEmpty()) small(c.left, px(), b - sh, leftW(), sh, t, 4, o);
        boolean guild = !guildItems.isEmpty(), right = !c.right.isEmpty();
        if (guild || right) {
            float cw = guild && right ? (w - GAP) / 2f : w;
            if (guild) small(guildItems, x, b - sh, cw, sh, t, 5, o);
            if (right) small(c.right, guild ? x + cw + GAP : x, b - sh, cw, sh, t, 6, o);
            b -= sh + GAP;
        }

        if (!c.tiles.isEmpty()) {
            tiles(c.tiles, x, y, w, b - y, t, o);
            return;
        }

        // the period's numbers (or why there are none) over the two middle cards; as high as their lines need
        boolean mid = c.hasMid(), side = !c.side.isEmpty();
        int rows = Math.max(c.ratios.size(), c.counts.size()), sideRows = mid || c.side.size() < 2 ? c.side.size() : (c.side.size() + 1) / 2;
        float bigH = b - y;
        if (mid) bigH = (bigH - GAP) * (rows >= 4 ? 0.5f : 0.4f);
        else if (side) {
            float lines = (v.message != null ? 4 : rows) + 1f;
            bigH = (bigH - GAP) * lines / (lines + sideRows + 1.6f);
        }
        float in = stagger(t, 1), a = o * in, dy = (1f - in) * 5f;
        plate(x, y + dy, w, bigH, a);
        if (v.message != null) {
            empty(x, y + dy, w, bigH, v.message, null, a);
        } else {
            // both columns in the same size
            float half = w * 0.47f, lx = x + PAD + 2, lw = half - PAD - 8, rw = w - half - PAD, ch = bigH - 14;
            float s = Math.min((rows > 2 && mid ? 1.55f : 1.8f) * z, Math.min(fitScale(c.ratios, lw, ch, rows), fitScale(c.counts, rw, ch, rows)));
            column(c.ratios, lx, y + 7 + dy, lw, ch, rows, s, a);
            column(c.counts, x + half, y + 7 + dy, rw, ch, rows, s, a);
        }
        if (!mid && !side) return;
        float cy = y + bigH + GAP, ch = b - cy, cw = mid && side ? (w - GAP) / 2f : w;
        if (mid) {
            in = stagger(t, 2);
            plate(x, cy + (1f - in) * 5f, cw, ch, o * in);
            middle(c, x + PAD, cy + (1f - in) * 5f, cw - 2 * PAD, ch, in, o * in);
        }
        if (side) {
            in = stagger(t, 3);
            float sx = mid ? x + cw + GAP : x, sy = cy + (1f - in) * 5f, sa = o * in, top = c.sideTitle == null ? 6 : 18;
            plate(sx, sy, cw, ch, sa);
            if (c.sideTitle != null) R.textCentered(c.sideTitle, sx + cw / 2f, sy + 7, R.alpha(Ui.MUTED, sa));
            float ih = ch - top - 6;
            if (sideRows < c.side.size()) {
                // alone in the whole width: two columns, on the lines of the card above
                float half = w * 0.47f, lw = half - PAD - 8, rw = w - half - PAD;
                List<PvCards.Item> l = c.side.subList(0, sideRows), r = c.side.subList(sideRows, c.side.size());
                float s = Math.min(1.55f * z, Math.min(fitScale(l, lw, ih, sideRows), fitScale(r, rw, ih, sideRows)));
                column(l, sx + PAD + 2, sy + top, lw, ih, sideRows, s, sa);
                column(r, sx + half, sy + top, rw, ih, sideRows, s, sa);
            } else {
                float lw = cw - 2 * PAD - 2;
                column(c.side, sx + PAD + 2, sy + top, lw, ih, sideRows, Math.min(1.4f * z, fitScale(c.side, lw, ih, sideRows)), sa);
            }
        }
    }

    /** A game with few numbers: each on a card of its own, in two rows. */
    private void tiles(List<PvCards.Item> list, float x, float y, float w, float h, float t, float o) {
        int n = list.size(), rows = n < 3 ? 1 : n > 6 ? 3 : 2, i = 0;
        float z = zoom(), ch = (h - (rows - 1) * GAP) / rows;
        // one size for all the numbers
        float widest = 1;
        for (PvCards.Item it : list) widest = Math.max(widest, itemW(new PvCards.Item(null, value(it.value), it.extra)));
        int most = (n + rows - 1) / rows;
        float s = Math.min(Math.min(2.6f * z, ((w - (most - 1) * GAP) / most - 2 * PAD) / widest), (ch - 34) / 8f);
        for (int r = 0; r < rows; r++) {
            int cols = (n - i + rows - r - 1) / (rows - r);
            float cw = (w - (cols - 1) * GAP) / cols;
            for (int k = 0; k < cols; k++, i++) {
                float in = stagger(t, i + 1), a = o * in, cx = x + k * (cw + GAP), cy = y + r * (ch + GAP) + (1f - in) * 5f;
                PvCards.Item it = list.get(i);
                plate(cx, cy, cw, ch, a);
                float ls = Math.min(1.2f * z, (cw - 2 * PAD) / R.width(it.label)), ty = cy + (ch - 8 * ls - 7 - 7 * s) / 2f;
                R.textScaledCentered(it.label, cx + cw / 2f, ty, ls, R.alpha(Ui.MUTED, a));
                ty += 8 * ls + 7;
                float vs = R.width(value(it.value)) * s, tx = cx + (cw - vs - (it.extra == null ? 0 : (5 + R.width(it.extra) * TILE_EXTRA) * s)) / 2f;
                valueText(it.value, tx, ty, s, a);
                if (it.extra != null) valueText(it.extra, tx + vs + 5 * s, ty + 7 * s * (1f - TILE_EXTRA), s * TILE_EXTRA, a);
            }
        }
    }

    /** One of the cards at the bottom: up to three centred lines, on the same pitch and in the same size in all of them. */
    private void small(List<PvCards.Item> list, float x, float y, float w, float h, float t, int i, float o) {
        float in = stagger(t, i), a = o * in, pitch = 11 * zoom();
        y += (1f - in) * 5f;
        plate(x, y, w, h, a);
        float ty = y + (h - pitch * list.size()) / 2f;
        for (PvCards.Item it : list) {
            // only a line that is too long gets smaller
            float lw = itemW(it), s = Math.min(1.1f * zoom(), (w - 14) / lw);
            line(it, x + (w - lw * s) / 2f, ty + (pitch - 7 * s) / 2f, s, a);
            ty += pitch;
        }
    }

    /** How far card number i has come in (0..1) when the whole entrance is at t. */
    private static float stagger(float t, int i) {
        return Math.max(0f, Math.min(1f, (t - Math.min(i, 6) * 0.06f) / 0.6f));
    }

    // ---------------------------------------------------------------- lines of "label: value extra"

    /** Size of the smaller second number, compared to the first. */
    private static final float EXTRA = 0.75f, TILE_EXTRA = 0.5f;

    private static float itemW(PvCards.Item i) {
        float w = R.width(i.value);
        if (i.label != null) w += R.width(i.label) + 7;   // ": "
        if (i.extra != null) w += 5 + R.width(i.extra) * EXTRA;
        return w;
    }

    /** The biggest size in which these lines fit into w x h (as {@code rows} lines). */
    private static float fitScale(List<PvCards.Item> list, float w, float h, int rows) {
        float widest = 1;
        for (PvCards.Item i : list) widest = Math.max(widest, itemW(i));
        return Math.min(w / widest, h / Math.max(1, rows) / 10.5f);
    }

    /** The lines from the top to the bottom of w x h, in the middle of it when there are fewer than {@code rows}. */
    private static void column(List<PvCards.Item> list, float x, float y, float w, float h, int rows, float s, float a) {
        if (list.isEmpty()) return;
        float pitch = Math.min(h / rows, 16f * s), ty = y + (h - pitch * list.size()) / 2f + (pitch - 7 * s) / 2f;
        for (PvCards.Item i : list) {
            line(i, x, ty, s, a);
            ty += pitch;
        }
    }

    private static void line(PvCards.Item i, float x, float y, float s, float a) {
        if (i.label != null) {
            float lw = R.width(i.label);
            R.textScaled(i.label, x, y, s, R.alpha(Ui.MUTED, a));
            R.textScaled(":", x + lw * s, y, s, R.alpha(Ui.MUTED, a));
            x += (lw + 7) * s;
        }
        valueText(i.value, x, y, s, a);
        // the small one stands on the same line
        if (i.extra != null) valueText(i.extra, x + (R.width(i.value) + 5) * s, y + 7 * s * (1f - EXTRA), s * EXTRA, a);
    }

    // ---------------------------------------------------------------- the middle card

    private void middle(PvCards c, float x, float y, float w, float h, float in, float a) {
        if (!c.parts.isEmpty()) {
            float widest = 1;
            for (String p : c.parts) widest = Math.max(widest, R.width(p));
            int n = c.parts.size();
            float s = Math.min(1.2f * zoom(), Math.min(w / widest, (h - 12) / n / 10.5f)), pitch = Math.min((h - 12) / n, 17 * s);
            float ty = y + (h - pitch * n) / 2f + (pitch - 7 * s) / 2f;
            for (String p : c.parts) {
                colored(p, x + (w - R.width(p) * s) / 2f, ty, s, Ui.MUTED, a);
                ty += pitch;
            }
            return;
        }
        float tw = R.width(c.midLabel) + 7 + R.width(c.midTitle), hx = x + (w - tw) / 2f;
        R.text(c.midLabel, hx, y + 7, R.alpha(Ui.MUTED, a));
        R.text(":", hx + R.width(c.midLabel), y + 7, R.alpha(Ui.MUTED, a));
        R.text(c.midTitle, hx + R.width(c.midLabel) + 7, y + 7, R.alpha(Ui.text, a));
        float top = y + 19, bottom = y + h - 6;
        int n = c.shares.size();
        if (c.upright) {
            int bar = Ui.accentA(Ui.light() ? 0x70 : 0x66);
            float most = 0.0001f;   // the longest bar fills the card
            for (PvCards.Share s : c.shares) most = Math.max(most, s.part);
            float base = bottom - 10, room = base - top - 10, step = w / n, bw = Math.min(step - 5, 44);
            for (int i = 0; i < n; i++) {
                PvCards.Share s = c.shares.get(i);
                float cx = x + step * (i + 0.5f), bh = Math.max(1.5f, s.part / most * room) * in;
                R.textCentered(s.label, cx, base + 3, R.alpha(Ui.MUTED, a));
                if (s.part <= 0f) continue;   // not played: no bar at all
                R.rect(cx - bw / 2f, base - bh, bw, bh, R.alpha(bar, a));
                R.rect(cx - bw / 2f, base - bh, bw, 1.5f, R.alpha(Ui.accent, a));
                R.textScaledCentered(s.text, cx, base - bh - 9, Math.min(1f, (step - 1) / R.width(s.text)), R.alpha(Ui.text, a));
            }
            return;
        }
        // names too long to stand under a bar: the bars lie next to them, on a track that stands for all the games
        float names = 0, nums = 0;
        for (PvCards.Share s : c.shares) {
            names = Math.max(names, R.width(s.label));
            nums = Math.max(nums, R.width(s.text));
        }
        float ns = Math.min(1f, w * 0.48f / Math.max(1f, names)), pitch = Math.min(16f * zoom(), (bottom - top) / n);
        float ty = top + (bottom - top - pitch * n) / 2f, bx = x + names * ns + 6, bw = x + w - nums - 5 - bx;
        for (PvCards.Share s : c.shares) {
            float cy = ty + pitch / 2f;
            R.textScaled(s.label, x, cy - 4 * ns, ns, R.alpha(Ui.MUTED, a));
            R.rounded(bx, cy - 2.5f, bw, 5, 2f, R.alpha(Ui.light() ? 0xFFE3E8EE : 0x50000000, a));
            R.rounded(bx, cy - 2.5f, Math.max(2f, s.part * bw) * in, 5, 2f, R.alpha(Ui.accentA(0xD8), a));
            R.text(s.text, x + w - R.width(s.text), cy - 4, R.alpha(Ui.text, a));
            ty += pitch;
        }
    }

    // ---------------------------------------------------------------- loading and messages

    private static int pulse() {
        return R.alpha(Ui.light() ? 0x16000000 : 0x1EFFFFFF, 0.55f + 0.45f * (float) Math.sin(System.currentTimeMillis() / 240.0));
    }

    /** The cards with grey bars that pulse while the numbers are on their way. */
    private void skeleton(float x, float y, float w, float b, float o) {
        int bar = R.alpha(pulse(), o);
        float sh = smallH(), half = (w - GAP) / 2f, bh = (b - y - sh - 2 * GAP) / 2f;
        plate(x, y, w, bh, o);
        for (int i = 0; i < 4; i++) {
            float ly = y + 10 + i * (bh - 12) / 4f;
            R.rounded(x + PAD + 2, ly, 70, 8, 3f, bar);
            R.rounded(x + w * 0.47f, ly, 110, 8, 3f, bar);
        }
        for (int c = 0; c < 2; c++) {
            float cx = x + c * (half + GAP), cy = y + bh + GAP;
            plate(cx, cy, half, bh, o);
            for (int i = 0; i < 4; i++) R.rounded(cx + PAD + 2, cy + 10 + i * (bh - 12) / 4f, half * (0.6f - 0.08f * ((i + c) % 3)), 8, 3f, bar);
        }
        for (int c = 0; c < 3; c++) {
            float cx = c == 0 ? px() : x + (c - 1) * (half + GAP), cw = c == 0 ? leftW() : half, cy = b - sh;
            plate(cx, cy, cw, sh, o);
            for (int i = 0; i < 3; i++) {
                float lw = cw * (0.62f - 0.1f * ((i + c) % 2));
                R.rounded(cx + (cw - lw) / 2f, cy + 8 + i * (sh - 10) / 3f, lw, 6, 3f, bar);
            }
        }
    }

    /** A message instead of numbers: a round sign ("!" for problems, "i" otherwise) over the wrapped text. */
    private void empty(float x, float y, float w, float h, String msg, String hint, float o) {
        float cx = x + w / 2f;
        boolean light = Ui.light();
        boolean bad = msg.startsWith("§c"), warn = msg.startsWith("§e");
        int rgb = bad ? (light ? 0xD6455A : 0xFF6B6B) : warn ? (light ? 0xC27C0E : 0xFFC34D) : (Ui.MUTED & 0xFFFFFF);
        // in the middle of the card
        float ww = Math.min(w - 40, 300), r = 11f;
        List<String> lines = balanced(fit(msg), ww), hints = hint == null ? Collections.<String>emptyList() : balanced(hint, ww);
        float all = r * 2 + 12 + lines.size() * 11 + (hints.isEmpty() ? 0 : 4 + hints.size() * 10), iy = y + Math.max(4f, (h - all) / 2f);
        R.rounded(cx - r, iy, r * 2, r * 2, r, R.alpha(0x26000000 | rgb, o));
        R.roundedOutline(cx - r, iy, r * 2, r * 2, r, 1.5f, R.alpha(0xFF000000 | rgb, o));
        R.textScaledCentered(bad || warn ? "!" : "i", cx + 0.5f, iy + r - 5.5f, 1.5f, R.alpha(0xFF000000 | rgb, o));
        float ty = iy + r * 2 + 12;
        for (String line : lines) {
            R.textCentered(line, cx, ty, R.alpha(Ui.text, o));
            ty += 11;
        }
        ty += 4;
        for (String line : hints) {
            R.textCentered(line, cx, ty, R.alpha(Ui.MUTED, o));
            ty += 10;
        }
    }

    // ---------------------------------------------------------------- the bottom bar

    private void drawStrip(StatsCommand.View v, int mx, int my, float o) {
        float[] s = strip(), q = searchRect(), b = refreshRect();
        plate(s[0], s[1], s[2], s[3], o);
        Ui.textBox(q[0], q[1], q[2], q[3], search, Ui.trim(Lang.t("名前を入力して Enter"), q[2] - 28), true, search.length(), o);
        // a magnifier at its right end
        float gx = q[0] + q[2] - 12, gy = q[1] + q[3] / 2f - 1f;
        int ink = R.alpha(Ui.MUTED, o);
        R.roundedOutline(gx - 3.2f, gy - 3.2f, 6.4f, 6.4f, 3.2f, 1.3f, ink);
        GlStateManager.pushMatrix();
        GlStateManager.translate(gx + 2.2f, gy + 2.2f, 0f);
        GlStateManager.rotate(45f, 0f, 0f, 1f);
        R.rect(0f, -0.8f, 4f, 1.6f, ink);
        GlStateManager.popMatrix();

        boolean over = !listOpen && Ui.within(mx, my, b[0], b[1], b[2], b[3]);
        float hv = anim("refresh").update(over && !loading ? 1 : 0);
        Ui.button(b[0], b[1], b[2], b[3], "", hv, loading ? o * 0.6f : o);
        String l = b[2] < 20 ? (loading ? "…" : "↻") : Lang.t(loading ? "更新中…" : "更新");
        R.textCentered(l, b[0] + b[2] / 2f, b[1] + 4, R.alpha(loading ? Ui.MUTED : Ui.buttonText(), o));
        if (over && !loading) tip(Lang.t("最新の統計を取り直す（F5）"), mx, my);

        // where the numbers come from and how old they are (or what came of the refresh), then the notes
        float x = b[0] + b[2] + 8, end = s[0] + s[2] - 8, ty = s[1] + 7;
        String line = status();
        if (line != null) {
            float w = parts(line, x, ty, end, o) - x;
            if (!loading && stale != null && Ui.within(mx, my, x, s[1], w, s[3])) tip(stale, mx, my);   // why it failed
            x += w + 11;
        }
        String full = v == null ? null : foot(v, false), brief = v == null ? null : foot(v, true);
        if (brief == null || end - x < 24) return;
        R.rect(x - 6, ty, 1, 8, R.alpha(Ui.textA(0x50), o));
        parts(brief, x, ty, end, o);
        if (!listOpen && Ui.within(mx, my, x, s[1], end - x, s[3])) tip(full, mx, my);
    }

    /** A muted line whose parts ("a | b") have thin lines between them; returns where it ends. */
    private static float parts(String line, float x, float y, float end, float o) {
        String[] p = line.split(" \\| ");
        for (int i = 0; i < p.length && end - x > 12; i++) {
            if (i > 0) {
                R.rect(x + 5, y, 1, 8, R.alpha(Ui.textA(0x50), o));
                x += 11;
            }
            String t = Ui.trim(fit(p[i]), end - x);
            R.text(t, x, y, R.alpha(Ui.MUTED, o));
            x += R.width(t);
        }
        return x;
    }

    private String status() {
        if (data == null) return loading ? Lang.f("{0} の統計を取得中…", name) : null;
        long mins = (System.currentTimeMillis() - data.dataAt) / 60_000L;
        String age = mins < 1 ? Lang.t("たった今") : mins < 120 ? Lang.f("{0} 分前", mins)
                : mins < 48 * 60 ? Lang.f("{0} 時間前", mins / 60) : Lang.f("{0} 日前", mins / 1440);
        // while refreshing: how old the numbers shown are (the source asked now may differ from theirs)
        if (loading) return age + " | " + Lang.t("更新中…");
        if (stale != null) return age + " | §e" + Lang.t("更新失敗");
        if (refreshDone != null && System.currentTimeMillis() - refreshDoneAt < 4_000L) return refreshDone;
        return data.source + " | " + age;
    }

    /** The view's note (in short: without the times, which a card shows already) and what is wrong with the key. */
    private static String foot(StatsCommand.View v, boolean brief) {
        String foot = brief ? v.shortNote : v.note;
        String hp = StatsApi.hypixelProblem();
        if (hp != null) foot = (foot == null ? "" : foot + "  ") + Lang.t(hp);
        return foot == null || foot.isEmpty() ? null : foot;
    }

    /** The mode list: the modes in a grid on a solid card, over the cards below. */
    private void drawList(int mx, int my, float o) {
        float a = listAnim.update(listOpen ? 1f : 0f);
        float[] r = listRect();
        if (a < 0.02f || r == null) return;
        float al = o * a, yo = (1f - a) * -5f, y = r[1] + yo;
        Glass.shadow(r[0], y, r[2], r[3], Ui.rad(8f), al);
        R.rounded(r[0], y, r[2], r[3], Ui.rad(Ui.decor() ? 9f : 7f), R.alpha(Ui.light() ? Ui.FLAT_CARD : 0xF6000000 | Ui.panelRgb(), al));
        Ui.card(r[0], y, r[2], r[3], 0f, Ui.decor() ? -1f : 0.3f, al);
        Game.Mode[] ms = game.modes();
        for (int i = 0; i < ms.length; i++) {
            float[] c = chipRect(r, i);
            boolean on = ms[i] == mode;
            float hv = anim("ml" + game.key + i).update(Ui.within(mx, my, c[0], c[1], c[2], c[3]) ? 1 : 0);
            int bg = on ? Ui.accent : R.lerpColor(Ui.light() ? 0xFFF0F3F6 : 0x14FFFFFF, Ui.light() ? 0xFFE1E7ED : 0x2CFFFFFF, hv);
            R.rounded(c[0], c[1] + yo, c[2], c[3], Ui.rad(5f), R.alpha(bg, al));
            boolean ns = R.noShadow;
            R.noShadow = ns || on && darkOnAccent();
            R.textCentered(Ui.trim(ms[i].label, c[2] - 6), c[0] + c[2] / 2f, c[1] + yo + 4, R.alpha(on ? onAccent() : Ui.text, al));
            R.noShadow = ns;
        }
    }

    private void drawTip(float o) {
        if (tip == null) return;
        List<String> lines = wrap(fit(tip), 220);
        float w = 0;
        for (String s : lines) w = Math.max(w, R.width(s));
        w += 12;
        float h = lines.size() * 10 + 8;
        float x = Math.min(tipX + 10, vw - w - 4), y = Math.min(tipY + 12, vh - h - 4);
        // the logo is drawn over the screen: the text goes above it
        float[] l = Decoration.cornerRect(vw, vh);
        if (l != null && x < l[0] + l[2] && x + w > l[0] && y < l[1] + l[3] && y + h > l[1]) y = Math.max(4, l[1] - h - 3);
        R.rounded(x, y, w, h, Ui.rad(4f), R.alpha(Ui.light() ? 0xFAFFFFFF : 0xF2081014, o));
        R.roundedOutline(x, y, w, h, Ui.rad(4f), 1f, R.alpha(Ui.light() ? Ui.FLAT_BORDER : Ui.accentA(0x70), o));
        for (int i = 0; i < lines.size(); i++) R.text(lines.get(i), x + 6, y + 5 + i * 10, R.alpha(Ui.text, o));
    }

    // ---------------------------------------------------------------- game icons

    private static ItemStack[] icons;

    /** The item each game's tab shows (the ones Hypixel uses for them, roughly). */
    private static ItemStack icon(Game g) {
        if (icons == null) {
            ItemStack[] s = new ItemStack[Game.values().length];
            for (Game x : Game.values()) {
                switch (x) {
                    case BEDWARS: s[x.ordinal()] = new ItemStack(Items.bed); break;
                    case DUELS: s[x.ordinal()] = new ItemStack(Items.fishing_rod); break;
                    case TNT_TAG: s[x.ordinal()] = new ItemStack(Blocks.tnt); break;
                    case BOW_SPLEEF: s[x.ordinal()] = new ItemStack(Items.bow); break;
                    case MURDER: s[x.ordinal()] = new ItemStack(Items.iron_sword); break;
                    default: s[x.ordinal()] = new ItemStack(Items.paper); break;
                }
            }
            icons = s;
        }
        return icons[g.ordinal()];
    }

    private void item(ItemStack s, float x, float y, float size) {
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, 0f);
        GlStateManager.scale(size / 16f, size / 16f, 1f);
        GlStateManager.enableRescaleNormal();
        GlStateManager.enableDepth();
        RenderHelper.enableGUIStandardItemLighting();
        try {
            mc.getRenderItem().renderItemAndEffectIntoGUI(s, 0, 0);
        } finally {
            RenderHelper.disableStandardItemLighting();
            GlStateManager.disableDepth();
            GlStateManager.disableRescaleNormal();
            GlStateManager.enableBlend();
            GlStateManager.popMatrix();
        }
    }

    // ---------------------------------------------------------------- input

    private void setGame(Game g) {
        if (g == game) return;
        game = g;
        mode = Game.Mode.OVERALL;
        listOpen = false;
    }

    @Override
    protected void click(int mx, int my, int button) {
        if (button != 0) return;
        if (listOpen) {
            // the open list takes the click; a click anywhere else only closes it
            listOpen = false;
            float[] r = listRect();
            if (r != null && Ui.within(mx, my, r[0], r[1], r[2], r[3])) {
                Game.Mode[] ms = game.modes();
                for (int i = 0; i < ms.length; i++) {
                    float[] c = chipRect(r, i);
                    if (Ui.inside(mx, my, c[0], c[1], c[2], c[3])) {
                        mode = ms[i];
                        return;
                    }
                }
                listOpen = true;   // between the chips: stays open
                return;
            }
            float[] m = modeRect();
            if (m != null) Ui.inside(mx, my, m[0], m[1], m[2], m[3]);   // its own button closes it (with the sound)
            return;
        }
        if (overSkin(mx, my)) {
            turning = true;
            turnX = mx;
            return;
        }
        float[] rb = refreshRect();
        if (!loading && Ui.inside(mx, my, rb[0], rb[1], rb[2], rb[3])) {
            refresh();
            return;
        }
        float[] m = modeRect();
        if (m != null && Ui.inside(mx, my, m[0], m[1], m[2], m[3])) {
            listOpen = true;
            return;
        }
        Game[] gs = Game.values();
        float[][] t = tabRects();
        for (int i = 0; i < gs.length; i++) {
            if (Ui.inside(mx, my, t[i][0], py(), t[i][1], BAR_H)) {
                setGame(gs[i]);
                return;
            }
        }
        float[][] p = periodSegs();
        History.Period[] ps = History.Period.values();
        for (int i = 0; i < ps.length; i++) {
            if (Ui.inside(mx, my, p[i][0], p[i][1], p[i][2], p[i][3])) {
                period = ps[i];
                return;
            }
        }
    }

    @Override
    protected void drag(int mx, int my) {
        if (!turning) return;
        yawTarget -= (mx - turnX) * 1.6f;
        turnX = mx;
    }

    @Override
    protected void release(int mx, int my) {
        turning = false;
    }

    @Override
    protected void key(char c, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            if (listOpen) {
                listOpen = false;
                return;
            }
            mc.displayGuiScreen(null);
            return;
        }
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            String s = search.trim();
            if (s.matches("[A-Za-z0-9_]{1,16}")) {
                UiSound.hit();
                search = "";
                listOpen = false;
                load(s);
            }
            return;
        }
        if (keyCode == Keyboard.KEY_F5) {
            refresh();
            return;
        }
        if (keyCode == Keyboard.KEY_BACK) {
            if (!search.isEmpty()) search = search.substring(0, search.length() - 1);
            return;
        }
        if (keyCode == Keyboard.KEY_LEFT || keyCode == Keyboard.KEY_RIGHT) {
            Game[] gs = Game.values();
            setGame(gs[(game.ordinal() + (keyCode == Keyboard.KEY_RIGHT ? 1 : gs.length - 1)) % gs.length]);
            return;
        }
        if (keyCode == Keyboard.KEY_UP || keyCode == Keyboard.KEY_DOWN) {
            History.Period[] ps = History.Period.values();
            period = ps[(period.ordinal() + (keyCode == Keyboard.KEY_DOWN ? 1 : ps.length - 1)) % ps.length];
            return;
        }
        if (keyCode == Keyboard.KEY_TAB) {
            Game.Mode[] ms = game.modes();
            int i = 0;
            while (i < ms.length && ms[i] != mode) i++;
            mode = ms[(i + 1) % ms.length];
            return;
        }
        if (search.length() < 16 && ChatAllowedCharacters.isAllowedCharacter(c) && (Character.isLetterOrDigit(c) || c == '_')) {
            search += c;
        }
    }

    // ---------------------------------------------------------------- developer check

    /** DevTest: shows this data (null = keep what is shown) with these choices, without asking anyone. */
    public void devShow(PlayerData d, Game g, Game.Mode m, History.Period p, boolean list) {
        if (d != null) {
            request++;   // an answer still on its way is ignored
            data = d;
            name = d.name;
            id = d.id;
            loading = false;
            error = null;
            stale = null;
        }
        view = null;
        title = null;
        game = g;
        mode = m == null ? Game.Mode.OVERALL : m;
        period = p;
        listOpen = list;
    }

    public PlayerData devData() { return data; }

    /** DevTest: these tags (pairs of source and text) instead of the player's, null for the real ones again. */
    public void devTags(String... pairs) {
        devTags = pairs == null ? null : Tags.devTags(pairs);
    }

    /** DevTest: presses every control where it is drawn and looks for ones that overlap; "" when all is well. */
    public String devControls() {
        StringBuilder bad = new StringBuilder();
        for (Game g : Game.values()) {
            game = g;
            mode = Game.Mode.OVERALL;
            listOpen = false;
            for (Game to : Game.values()) {
                float[] t = tabRects()[to.ordinal()];
                press(t[0] + t[1] / 2, py() + BAR_H / 2);
                if (game != to) bad.append(" tab ").append(g).append(">").append(to);
                game = g;
            }
            float[][] t = tabRects(), p = periodSegs();
            float[] m = modeRect(), s = strip(), q = searchRect(), r = refreshRect(), l = Decoration.cornerRect(vw, vh);
            float tabsEnd = t[t.length - 1][0] + t[t.length - 1][1];
            if (tabsEnd > (m != null ? m[0] : p[0][0])) bad.append(" tabs run into the mode ").append(g);
            if (t[0][2] + t[g.ordinal()][2] == 0) bad.append(" no name on the tab ").append(g);
            if (q[0] + q[2] > r[0] || r[0] + r[2] + 60 > s[0] + s[2]) bad.append(" bottom bar");
            if (l != null && l[1] < s[1] + s[3] && l[0] < s[0] + s[2] && l[0] + l[2] > s[0]) bad.append(" logo over the bottom bar");
            if (l != null && l[1] < cardsBottom() && l[0] < px() + W() && l[0] + l[2] > px()) bad.append(" logo over the cards");
            for (History.Period to : History.Period.values()) {
                float[] c = p[to.ordinal()];
                press(c[0] + c[2] / 2, c[1] + c[3] / 2);
                if (period != to) bad.append(" period ").append(to);
            }
            if (m == null) continue;
            for (int i = 0; i < g.modes().length; i++) {
                m = modeRect();
                press(m[0] + m[2] / 2, m[1] + m[3] / 2);
                float[] c = chipRect(listRect(), i);
                press(c[0] + c[2] / 2, c[1] + c[3] / 2);
                if (mode != g.modes()[i] || listOpen) bad.append(" mode ").append(g.modes()[i].key);
                if (listRect()[1] + listRect()[3] > vh) bad.append(" list too long");
                m = modeRect();
                t = tabRects();
                if (t[t.length - 1][0] + t[t.length - 1][1] > m[0]) bad.append(" tabs run into ").append(mode.key);
            }
        }
        return bad.toString();
    }

    /** DevTest: the mouse on a tag ("tag"), the skin, the note in the bottom bar... (null: where it really is). */
    public void devHover(String what) {
        float[] s = strip();
        devMouse = what == null ? null : "tag".equals(what) ? new float[]{px() + W() - PAD - 6, py() + BAR_H + GAP + 14}
                : "skin".equals(what) ? new float[]{px() + 40, cardsY() + 40} : new float[]{s[0] + s[2] - 30, s[1] + 10};
    }

    private void press(float x, float y) { click((int) x, (int) y, 0); }

    /** DevTest: presses the refresh button where it is drawn. */
    public void devRefresh() {
        float[] r = refreshRect();
        click((int) (r[0] + r[2] / 2), (int) (r[1] + r[3] / 2), 0);
    }
}
