package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.render.Anim;
import dev.fzkc.fzhud.render.Icons;
import dev.fzkc.fzhud.render.R;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.util.ChatAllowedCharacters;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Sidebar with categories + searchable grid of feature cards. */
public class ModsScreen extends FzScreen {
    /** Label of the extra tab for the client's own settings (see Modules.CLIENT_SETTINGS). */
    static final String CLIENT_LABEL = "Client Settings";
    private static final String[] CATS;
    /** Index of that tab in CATS (the last one). */
    private static final int CLIENT_CAT;
    static {
        Module.Category[] cs = Module.Category.values();
        CATS = new String[cs.length + 2];
        CATS[0] = "すべて";
        for (int i = 0; i < cs.length; i++) CATS[i + 1] = cs[i].label;
        CLIENT_CAT = cs.length + 1;
        CATS[CLIENT_CAT] = CLIENT_LABEL;
    }

    /** Category name shown for a module (client settings have their own). */
    static String categoryLabel(Module m) {
        return Modules.isClientSetting(m) ? CLIENT_LABEL : m.category.label;
    }

    private static String catIcon(int i) {
        return i == CLIENT_CAT ? "menu_options" : Icons.category(i);
    }
    private static int cat = 0;
    private static final float SW = 130;
    /** Card height / gap from the UI page. */
    private static float CARD_H() { return dev.fzkc.fzhud.Modules.uiCardHeight.get(); }
    private static float GAP() { return dev.fzkc.fzhud.Modules.uiCardGap.get(); }
    private static final float SEARCH_H = 20;
    private static final int MAX_QUERY = 24;

    private final GuiScreen parent;
    private final Anim open = new Anim(0f, 12f);
    private final Anim scroll = new Anim(0f, 16f);
    private float scrollTarget;
    private String query = "";
    /** Caret position in the search text (0..query.length()). */
    private int cursor;
    private final Map<Object, Anim> anims = new HashMap<Object, Anim>();

    /** Dev check (SettingsLookTest cleanup): no tooltip under the mouse, so pictures show every card. */
    public static boolean devNoTip;

    /** Dev check (DevTest "mods"): which category the next screen opens on. */
    public static void devShow(int category) {
        cat = category;
    }

    /** Dev check: type into the search box / scroll the cards. */
    public void devQuery(String q) {
        query = q;
        cursor = q.length();
        scrollTarget = 0;
    }

    public void devScroll(float to) { scrollTarget = to; }

    /** The HUD editor: back to the one this was opened from (Right Shift), or a new one. */
    private void editHud() {
        EditScreen.openFrom(mc, this, parent);
    }

    /** The HUD editor this was opened from (Right Shift's MODS), or null. */
    public EditScreen editor() {
        return parent instanceof EditScreen ? (EditScreen) parent : null;
    }

    public ModsScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @Override
    public void initGui() {
        super.initGui();
        Keyboard.enableRepeatEvents(true);
        if (cat == CLIENT_CAT) cat = 0;   // Client Settings is its own page now
    }

    private float W() { return Ui.menuW(vw, 640); }
    private float H() { return Ui.menuH(vh, 340); }
    private float px() { return Ui.menuX(vw, W()); }
    private float py() { return Ui.menuY(vh, H()); }
    /** Left edge of the sidebar (left or right side of the panel, see the UI page). */
    private float sx() { return Ui.sidebarRight() ? px() + W() - SW : px(); }
    private boolean top() { return Ui.sidebarTop(); }
    private float x0() { return top() || Ui.sidebarRight() ? px() + 14 : px() + SW + 14; }
    private float cw() { return top() ? W() - 28 : W() - SW - 28; }
    /** Top layout: row 1 = logo + search, row 2 = category tabs + buttons, then the cards. */
    private float y0() { return top() ? py() + 74 : py() + 44; }
    /** The cards end 8 px above the panel's bottom, or above the corner logo when that stands there. */
    private float ch() { return Decoration.clear(x0(), cw(), py() + H() - 8, vw, vh) - y0(); }
    private int cols() {
        int c = dev.fzkc.fzhud.Modules.uiColumns.get();   // 0 = auto, else 1..4
        if (c > 0) return Math.max(1, Math.min(c, (int) Math.max(1, cw() / 90f)));
        return cw() >= (Ui.decor() ? 400 : 440) ? 3 : 2;   // the clouds take a little of the width
    }
    private float cardW() { return (cw() - (cols() - 1) * GAP()) / cols(); }

    private Anim anim(Object key, float init) {
        Anim a = anims.get(key);
        if (a == null) {
            a = new Anim(init, 14f);
            anims.put(key, a);
        }
        return a;
    }

    private static List<Module> allCache;
    private static int allCacheSource = -1;
    /** Tester status the list was built with (tester-only modules appear once the server has answered). */
    private static boolean allCacheTester;
    /** Goes up each time the list is rebuilt, so the cards and counts made from it are made again. */
    private static int allVersion;

    /** Every module, grouped by category. The set never changes after startup, so it is built once. */
    static List<Module> all() {
        int source = FzHud.elements.size() + Modules.FEATURES.size();
        boolean tester = dev.fzkc.fzhud.integration.FzUsers.tester();
        if (allCache == null || allCacheSource != source || allCacheTester != tester) {
            List<Module> all = new ArrayList<Module>();
            for (Module e : FzHud.elements) if (!Modules.hiddenInMenu(e)) all.add(e);
            for (Module m : Modules.FEATURES) if (!Modules.hiddenInMenu(m)) all.add(m);   // Hitreg: always on, nothing to show
            sortByCategory(all);
            allCache = all;
            allCacheSource = source;
            allCacheTester = tester;
            allVersion++;
            counts = null;
        }
        return allCache;
    }

    /** Same category next to each other (stable: keeps the order inside a category). */
    static void sortByCategory(List<Module> list) {
        java.util.Collections.sort(list, new java.util.Comparator<Module>() {
            @Override public int compare(Module a, Module b) { return a.category.ordinal() - b.category.ordinal(); }
        });
    }

    /**
     * Client settings only show up in their own tab ("すべて" leaves them out, except while searching, so a search
     * still finds e.g. Language).
     */
    private static boolean inCat(Module m, int c, boolean searching) {
        boolean client = Modules.isClientSetting(m);
        if (c == CLIENT_CAT) return client;
        if (c == 0) return !client || searching;
        return !client && m.category.ordinal() == c - 1;
    }

    private List<Module> visibleCache;
    private String visibleKey;

    /** Cards for the current category / search, rebuilt only when those change (not every frame). */
    private List<Module> visible() {
        all();   // rebuilt first if the module set changed
        String key = cat + "|" + query + "|" + dev.fzkc.fzhud.util.Lang.english() + "|" + allVersion;
        if (visibleCache != null && key.equals(visibleKey)) return visibleCache;
        visibleKey = key;
        String q = query.trim().toLowerCase();
        List<Module> out = new ArrayList<Module>();
        visibleCache = out;
        searchHit.clear();
        for (Module m : all()) {
            if (!inCat(m, cat, !q.isEmpty())) continue;
            if (!q.isEmpty() && !m.name.toLowerCase().contains(q) && !m.description.toLowerCase().contains(q)
                    && !dev.fzkc.fzhud.util.Lang.t(m.description).toLowerCase().contains(q)
                    && !m.keywordHit(q)) {   // old names and other clients' names ("Optimization", "Name Hider")
                // not in the name or description: maybe one of its settings is meant ("deepl", "翻訳先")
                dev.fzkc.fzhud.config.Setting hit = settingHit(m, q);
                if (hit == null) continue;
                searchHit.put(m, hit);
            } else if (!q.isEmpty() && m.keywordTarget(q) != null && !m.name.toLowerCase().contains(q)) {
                searchHit.put(m, m.keywordTarget(q));   // "Unfocused FPS" opens Performance on its FPS page
            }
            out.add(m);
        }
        return out;
    }

    /** Cards found through one of their settings, and that setting (shown on the card, opened by 設定). */
    private final Map<Module, dev.fzkc.fzhud.config.Setting> searchHit = new HashMap<Module, dev.fzkc.fzhud.config.Setting>();

    /** The first setting of a module whose label (in either language) has the search text, or null. */
    private static dev.fzkc.fzhud.config.Setting settingHit(Module m, String q) {
        dev.fzkc.fzhud.config.Setting header = null;
        for (dev.fzkc.fzhud.config.Setting s : m.settings) {
            if (s instanceof dev.fzkc.fzhud.config.PageSetting || s instanceof dev.fzkc.fzhud.config.ModuleHeaderSetting) continue;
            if (!s.label.toLowerCase().contains(q) && !dev.fzkc.fzhud.util.Lang.t(s.label).toLowerCase().contains(q)) continue;
            if (!(s instanceof dev.fzkc.fzhud.config.HeaderSetting)) return s;
            if (header == null) header = s;
        }
        return header;
    }

    private static int[] counts;

    private static int count(int c) {
        List<Module> list = all();   // first: a rebuild (tester status changed) clears counts
        int[] n = counts;
        if (n == null) {
            n = new int[CATS.length];
            for (Module m : list) for (int i = 0; i < CATS.length; i++) if (inCat(m, i, false)) n[i]++;
            counts = n;
        }
        return n[c];
    }

    /** Rows get closer together in a short window so the last one stays above the Presets button. */
    private float catStep() { return Math.max(14, Math.min(25, (presetBtnY() - 4 - (py() + 56)) / CLIENT_CAT)); }

    private float catY(int i) { return py() + 56 + i * catStep(); }

    /** Bottom edge of the sidebar's buttons: higher when the corner logo stands under them. */
    private float btnBottom() { return Decoration.clear(sx(), SW, py() + H() - 14, vw, vh); }

    private float editBtnY() { return btnBottom() - 48; }

    private float closeBtnY() { return btnBottom() - 20; }

    private float presetBtnY() { return btnBottom() - 74; }

    // ---- where things are: {x, y, w, h}, for the sidebar and for the top-tabs layout

    private static final float TAB_Y = 40, TAB_H = 22;

    /** How much each tab shows so the row fits: 0 = icon + name + count, 1 = name + count, 2 = name only. */
    private int tabDetail() {
        for (int d = 0; d < 2; d++) {
            float need = 0;
            for (int i = 0; i < CLIENT_CAT; i++) need += tabW(i, d) + 4;
            if (need + actionsW() + 12 <= cw()) return d;
        }
        return 2;
    }

    /** Below 1 when even names only do not fit: the tabs and their text shrink so the row never runs under the buttons. */
    private float tabScale() {
        if (tabDetail() < 2) return 1;
        float need = 0;
        for (int i = 0; i < CLIENT_CAT; i++) need += tabW(i, 2);
        float room = cw() - actionsW() - 12 - 4 * CLIENT_CAT;
        return need <= room ? 1 : Math.max(0.5f, room / need);
    }

    private float tabW(int i, int detail) {
        float w = R.width(dev.fzkc.fzhud.util.Lang.t(CATS[i])) + 14;
        if (detail == 0) w += 16;
        if (detail <= 1) w += 8 + R.width(String.valueOf(count(i)));
        return w;
    }

    private float[] catRect(int i) {
        if (!top()) return new float[]{sx() + 8, catY(i), SW - 16, Math.min(23, catStep() - 2)};
        int d = tabDetail();
        float s = tabScale();
        float x = x0();
        for (int j = 0; j < i; j++) x += tabW(j, d) * s + 4;
        return new float[]{x, py() + TAB_Y, tabW(i, d) * s, TAB_H};
    }

    private String editLabel() {
        return mc.theWorld != null ? "HUD編集" : top() ? "HUD編集" : "HUD編集はワールド内で";
    }

    private float actionW(String label) { return R.width(dev.fzkc.fzhud.util.Lang.t(label)) + 18; }

    private float actionsW() {
        return actionW("プリセット・共有コード") + actionW("HUD編集") + actionW("閉じる") + 12;
    }

    /** 0 = presets, 1 = edit HUD, 2 = close */
    private float[] actionRect(int k) {
        if (!top()) {
            if (k == 0) return new float[]{sx() + 12, presetBtnY(), SW - 24, 20};
            if (k == 1) return new float[]{sx() + 12, editBtnY(), SW - 24, 22};
            return new float[]{sx() + 12, closeBtnY(), SW - 24, 20};
        }
        float wClose = actionW("閉じる"), wEdit = actionW("HUD編集"), wPreset = actionW("プリセット・共有コード");
        float right = x0() + cw(), y = py() + TAB_Y + 1;
        if (k == 2) return new float[]{right - wClose, y, wClose, 20};
        if (k == 1) return new float[]{right - wClose - 6 - wEdit, y, wEdit, 20};
        return new float[]{right - wClose - 6 - wEdit - 6 - wPreset, y, wPreset, 20};
    }

    private boolean in(int mx, int my, float[] r) { return Ui.inside(mx, my, r[0], r[1], r[2], r[3]); }

    /** The search box gets narrower in a small menu so the top bar still fits. */
    private float searchW() { return Math.max(90, Math.min(170, cw() - 300)); }
    private float searchX() { return x0() + cw() - searchW(); }
    private float langX() { return searchX() - 6 - Ui.langW(); }
    /** Slim "Client Settings" button left of the language switch. */
    private float clientW() { return R.width(CLIENT_LABEL) + 18; }
    private float clientX() { return langX() - 6 - clientW(); }
    /** Same row and height as the language switch and the search box. */
    private float clientY() { return py() + 12; }

    @Override
    protected void render(int mx, int my, float pt) {
        float o = open.update(1f);
        Ui.backdrop(vw, vh, o);
        // ---- categories: sidebar, or a row of tabs along the top
        Ui.panel(px(), py(), W(), H(), sx(), top() ? 0 : SW, o);
        if (!top()) {
            Ui.title(sx() + 10, py() + 4, 100, R.alpha(Ui.accent, o));
            R.text("Mods & Settings", sx() + 15, py() + 41, R.alpha(Ui.MUTED, o));
        } else {
            Ui.title(x0() - 2, py() + 6, 66, R.alpha(Ui.accent, o));
        }
        int detail = top() ? tabDetail() : 0;
        boolean icons = detail == 0;
        // categories only: Client Settings is the slim button in the top bar
        for (int i = 0; i < CLIENT_CAT; i++) {
            float[] r = catRect(i);
            boolean sel = i == cat;
            float h = anim("cat" + i, 0).update(sel ? 1 : in(mx, my, r) ? 0.4f : 0);
            Ui.category(r[0], r[1], r[2], r[3], h, sel, top(), o);
            float in = Ui.decor() && !top() ? 2 : 0;   // the chosen one has a round end there
            float tx = r[0] + (top() ? 7 : 9) + in;
            if (icons) {
                Icons.draw(catIcon(i), tx, r[1] + (r[3] - 12) / 2f, 12, R.alpha(sel ? Ui.accent : 0xFF9DB4B8, o));
                tx += top() ? 16 : 17;
            }
            float ts = top() ? tabScale() : 1;
            if (ts < 1) R.textScaled(CATS[i], r[0] + 7 * ts, r[1] + (r[3] - 8 * ts) / 2f, ts, R.alpha(sel ? Ui.text : Ui.textA(0xC0), o));
            else R.text(CATS[i], tx, r[1] + (r[3] - 8) / 2f, R.alpha(sel ? Ui.text : Ui.textA(0xC0), o));
            if (detail <= 1) {
                String cs = String.valueOf(count(i));
                R.text(cs, r[0] + r[2] - (top() ? 7 : 8) - in - R.width(cs), r[1] + (r[3] - 8) / 2f, R.alpha(Ui.MUTED, o));
            }
        }
        float[] pr = actionRect(0), er = actionRect(1), cr = actionRect(2);
        Ui.button(pr[0], pr[1], pr[2], pr[3], "プリセット・共有コード", anim("preset", 0).update(in(mx, my, pr) ? 1 : 0), o);
        Ui.primaryButton(er[0], er[1], er[2], er[3], editLabel(), anim("edit", 0).update(in(mx, my, er) ? 1 : 0), mc.theWorld != null || !top() ? o : o * 0.5f);
        Ui.button(cr[0], cr[1], cr[2], cr[3], "閉じる", anim("close", 0).update(in(mx, my, cr) ? 1 : 0), o);

        // ---- top bar
        if (!top()) {
            Icons.draw(catIcon(cat), x0(), py() + 12, 18, R.alpha(Ui.accent, o));
            // the title shrinks a little when a long name would run into the buttons
            String title = CATS[cat];
            float room = clientX() - 8 - (x0() + 24);
            float ts = Math.max(0.9f, Math.min(1.5f, room / Math.max(1f, R.width(title))));
            // in a very small menu there is no room at all: then only the icon
            if (R.width(title) * ts <= room + 6) R.textScaled(title, x0() + 24, py() + 15 + (1.5f - ts) * 4f, ts, R.alpha(Ui.text, o));
        }
        float ch = anim("client", 0).update(Ui.inside(mx, my, clientX(), clientY(), clientW(), 20) ? 1 : 0);
        Ui.button(clientX(), clientY(), clientW(), 20, CLIENT_LABEL, ch, o);
        Ui.langButton(langX(), py() + 12, anim("lang", 0).update(Ui.inside(mx, my, langX(), py() + 12, Ui.langW(), 20) ? 1 : 0), o);
        // the search box always takes input, so it is always "focused" (caret shown even when empty)
        cursor = Math.max(0, Math.min(cursor, query.length()));
        Ui.textBox(searchX(), py() + 12, searchW(), SEARCH_H, query, "⌕ 検索", true, cursor, o);
        Ui.divider(x0(), top() ? py() + 68 : py() + 38, cw(), o);

        // ---- grid
        List<Module> list = visible();
        int rows = (list.size() + cols() - 1) / cols();
        float content = rows * (CARD_H() + GAP());
        float maxScroll = Math.max(0, content - ch());
        scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
        float sc = scroll.update(scrollTarget);

        tip = null;
        Ui.scissor(x0() - 2, y0(), cw() + 4, ch());
        for (int i = 0; i < list.size(); i++) {
            Module m = list.get(i);
            float x = x0() + (i % cols()) * (cardW() + GAP());
            float y = y0() + 4 + (i / cols()) * (CARD_H() + GAP()) - sc;
            if (y + CARD_H() < y0() || y > y0() + ch()) continue;
            boolean over = Ui.inside(mx, my, x, y, cardW(), CARD_H()) && my >= y0() && my < y0() + ch();
            float h = anim(m, 0).update(over ? 1 : 0);
            float t = anim("t" + m.id, m.enabled ? 1 : 0).update(m.enabled ? 1 : 0);

            Ui.card(x, y, cardW(), CARD_H(), h, t, o);
            Ui.onMark(x, y, cardW(), CARD_H(), 8, t, o);

            Icons.draw(m.id, x + 10, y + 7, 13, R.alpha(R.lerpColor(0xFF9DB4B8, Ui.accent, t), o));
            float nw = cardW() - 32, ns = Math.max(0.85f, Math.min(1.15f, nw / Math.max(1, R.width(m.name))));   // (a long name: smaller)
            R.textScaled(Ui.trim(m.name, nw / ns + 0.01f), x + 28, y + 9 + (1.15f - ns) * 4, ns, R.alpha(Ui.text, o));
            dev.fzkc.fzhud.config.Setting hit = searchHit.get(m);
            if (hit != null) {
                // found through a setting: show which one instead of the description
                String hl = Ui.trim("› " + SettingsScreen.parens(dev.fzkc.fzhud.util.Lang.t(hit.label)), cardW() - 20);
                R.text(hl, x + 10, y + 24, R.alpha(Ui.accentA(0xD0), o));
                if (over && hl.endsWith("…")) tip = SettingsScreen.parens(dev.fzkc.fzhud.util.Lang.t(hit.label));
            } else {
                String full = SettingsScreen.parens(dev.fzkc.fzhud.util.Lang.t(m.description));
                String d = Ui.trim(full, cardW() - 20);
                R.text(d, x + 10, y + 24, R.alpha(Ui.MUTED, o));
                // a cut description shows whole while the mouse is on the card
                if (over && !d.equals(full)) tip = full;
            }
            if (m.toggleable) {
                Ui.toggle(x + 10, y + CARD_H() - 20, t, o);
                // (left out on a narrow card, where it would run under the button)
                if (cardW() >= 118 || m.settings.isEmpty()) R.text(m.enabled ? "ON" : "OFF", x + 40, y + CARD_H() - 18, R.alpha(m.enabled ? Ui.accent : Ui.MUTED, o));
            }
            if (!m.settings.isEmpty()) {
                float bx = x + cardW() - 54, by = y + CARD_H() - 22;
                Ui.button(bx, by, 46, 16, "設定 ›",
                        anim("g" + m.id, 0).update(Ui.inside(mx, my, bx, by, 46, 16) ? 1 : 0), o);
            }
        }
        if (list.isEmpty()) {
            R.textCentered("見つかりません", x0() + cw() / 2f, y0() + 40, R.alpha(Ui.MUTED, o));
        }
        Ui.endScissor();

        if (maxScroll > 0) {
            float barH = Math.max(20, ch() * ch() / content);
            float barY = y0() + (ch() - barH) * (sc / maxScroll);
            Ui.scrollBar(x0() + cw() + 7, barY, barH, o);
        }
        drawTip(mx, my, o);
        Decoration.corner(vw, vh, o);
    }

    /** The whole text of something cut short under the mouse (drawn last, over the cards). */
    private String tip;

    private void drawTip(int mx, int my, float o) {
        if (tip == null || devNoTip) return;
        boolean[] cut = {false};
        List<String> ls = SettingsScreen.wrap(tip, 220, 1f, 6, cut);
        float w = 0;
        for (String s : ls) w = Math.max(w, R.measure(s));
        w += 12;
        float h = ls.size() * 10 + 8;
        float x = Math.min(mx + 8, vw - w - 4), y = Math.min(my + 10, vh - h - 4);
        int bg = Ui.light() ? Ui.FLAT_BG : Glass.on() ? 0xFF10181B : Ui.panelShade(0f, 0xFF);
        R.rounded(x, y, w, h, Ui.rad(4f), R.alpha(0xFF000000 | bg, o));
        R.roundedOutline(x, y, w, h, Ui.rad(4f), 1f, R.alpha(Ui.accentA(0x60), o));
        for (int i = 0; i < ls.size(); i++) R.text(ls.get(i), x + 6, y + 5 + i * 10, R.alpha(Ui.text, o));
    }

    @Override
    protected void click(int mx, int my, int button) {
        if (button != 0) return;
        for (int i = 0; i < CLIENT_CAT; i++) {
            if (in(mx, my, catRect(i))) {
                cat = i;
                scrollTarget = 0;
                return;
            }
        }
        if (Ui.inside(mx, my, clientX(), clientY(), clientW(), 20)) {
            // every client setting on one page
            mc.displayGuiScreen(new SettingsScreen(Modules.clientPage(), this));
            return;
        }
        if (Ui.inside(mx, my, langX(), py() + 12, Ui.langW(), 20)) {
            dev.fzkc.fzhud.util.Lang.toggle();
            return;
        }
        // click in the search box: put the caret at the clicked spot
        if (Ui.inside(mx, my, searchX(), py() + 12, searchW(), SEARCH_H)) {
            cursor = Ui.cursorFromX(query, searchX(), searchW(), cursor, mx);
            return;
        }
        if (in(mx, my, actionRect(0))) {
            mc.displayGuiScreen(new PresetScreen(this));
            return;
        }
        if (in(mx, my, actionRect(1))) {
            editHud();
            return;
        }
        if (in(mx, my, actionRect(2))) {
            UiSound.cancel();
            mc.displayGuiScreen(parent);
            return;
        }
        if (my < y0() || my >= y0() + ch()) return;
        List<Module> list = visible();
        for (int i = 0; i < list.size(); i++) {
            Module m = list.get(i);
            float x = x0() + (i % cols()) * (cardW() + GAP());
            float y = y0() + 4 + (i / cols()) * (CARD_H() + GAP()) - scroll.value;
            if (!Ui.inside(mx, my, x, y, cardW(), CARD_H())) continue;
            if (!m.settings.isEmpty() && (!m.toggleable || Ui.inside(mx, my, x + cardW() - 54, y + CARD_H() - 22, 46, 16))) {
                SettingsScreen s = new SettingsScreen(m, this);
                if (searchHit.containsKey(m)) s.focus(searchHit.get(m));   // straight to the setting that was found
                mc.displayGuiScreen(s);
            } else if (m.toggleable) {
                m.enabled = !m.enabled;
                if (!m.enabled) UiSound.cancel();
            }
            return;
        }
    }

    @Override
    protected void scroll(int mx, int my, int amount) {
        scrollTarget += amount * 34;
    }

    @Override
    protected void key(char c, int keyCode) {
        cursor = Math.max(0, Math.min(cursor, query.length()));
        if (keyCode == Keyboard.KEY_ESCAPE) {
            if (!query.isEmpty()) {
                query = "";
                cursor = 0;
            } else {
                mc.displayGuiScreen(parent);
            }
            return;
        }
        if (keyCode == Keyboard.KEY_LEFT) {
            cursor = Math.max(0, cursor - 1);
            return;
        }
        if (keyCode == Keyboard.KEY_RIGHT) {
            cursor = Math.min(query.length(), cursor + 1);
            return;
        }
        if (keyCode == Keyboard.KEY_HOME) {
            cursor = 0;
            return;
        }
        if (keyCode == Keyboard.KEY_END) {
            cursor = query.length();
            return;
        }
        if (keyCode == Keyboard.KEY_DELETE) {
            if (cursor < query.length()) {
                query = query.substring(0, cursor) + query.substring(cursor + 1);
                scrollTarget = 0;
            }
            return;
        }
        if (keyCode == Keyboard.KEY_BACK) {
            if (cursor > 0) {
                query = query.substring(0, cursor - 1) + query.substring(cursor);
                cursor--;
            }
            scrollTarget = 0;
            return;
        }
        if (GuiScreen.isCtrlKeyDown() && keyCode == Keyboard.KEY_V) {
            insert(GuiScreen.getClipboardString());
            return;
        }
        if (ChatAllowedCharacters.isAllowedCharacter(c)) insert(String.valueOf(c));
    }

    /** Inserts text at the caret (so you can type between characters). */
    private void insert(String s) {
        if (s == null) return;
        for (char ch : s.toCharArray()) {
            if (query.length() >= MAX_QUERY) break;
            if (!ChatAllowedCharacters.isAllowedCharacter(ch)) continue;
            query = query.substring(0, cursor) + ch + query.substring(cursor);
            cursor++;
        }
        scrollTarget = 0;
    }
}
