package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.cosmetic.AuraFx;
import dev.fzkc.fzhud.cosmetic.HaloFx;
import dev.fzkc.fzhud.cosmetic.Cosmetics;
import dev.fzkc.fzhud.cosmetic.Equip;
import dev.fzkc.fzhud.cosmetic.PetFx;
import dev.fzkc.fzhud.cosmetic.PlayerPreview;
import dev.fzkc.fzhud.render.Anim;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Cosmetics: your player turning on the left (drag to turn it yourself), capes and auras to pick on the right.
 * Opened from the title screen and the Right Shift menu. Picks are saved with the rest of the FzClient settings
 * and sent to the FzClient server, so other FzClient users see them too.
 */
public class CosmeticsScreen extends FzScreen {
    private static final String[] CAPE_NAMES = {"なし", "FzClient", "オーロラ", "真夜中の月", "桜と鳥居", "海の底", "噴火", "銀河", "ネオン", "ロイヤル",
            "星降る夜", "黒バラ", "ホタルの森", "雪夜", "流れ星", "スカイランタン", "雷雨", "鯉の池", "ゴースト"};
    private static final String[] AURA_NAMES = {"なし", "ハート", "炎", "魔法", "音符", "雪", "虹", "星", "花びら", "泡", "ソウル",
            "エンダー", "ホタル", "落ち葉", "電撃", "ギャラクシー", "ラブ", "シャドウ", "エメラルド",
            "きらめき", "吹雪", "桜吹雪", "溶岩",
            "エンチャント", "魔法陣", "クリティカル", "経験値", "トーテム", "雨雲", "煙"};
    private static final String[] HALO_NAMES = {"なし", "ゴールド", "虹", "ダーク", "アイス", "サクラ", "星空", "ファイア"};
    private static final String[] PET_NAMES = {"なし", "子犬", "子猫", "ヒヨコ", "子ブタ", "子ヒツジ", "スライム", "ブレイズ", "ガスト", "スノーゴーレム", "クリーパー",
            "ウーパールーパー", "金のウーパー", "青のウーパー", "オウム", "青いオウム",
            "茶色のウーパー", "水色のウーパー", "緑のオウム", "黄色いオウム", "灰色のオウム"};
    /** Pets in the order shown (the saved number stays the index into Equip.PETS): each kind together. */
    private static final int[] PET_ORDER = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 16, 17, 14, 15, 18, 19, 20};
    private static final String[] TABS = {"マント", "オーラ", "ヘイロー", "ペット"};
    /** Sprite and tint for each aura tile (none has no icon). */
    private static final int[][] AURA_ICON = {{-1, 0}, {0, 0xFF4F7E}, {5, 0xFFA63C}, {2, 0xB07CFF}, {3, 0x5CE1E6}, {4, 0xEEF6FF}, {2, 0xFFD84A},
            {7, 0xFFE36B}, {6, 0xFFB7D5}, {1, 0x9FE6FF}, {5, 0x63E6FF},
            {2, 0xC27BFF}, {1, 0xD8FF6A}, {6, 0xE0782A}, {2, 0x7FE8FF}, {7, 0x8A7CFF}, {0, 0xFF8FB5}, {1, 0x47305C}, {2, 0x3CFF7A},
            {7, 0xE07CF0}, {4, 0xBFE8FF}, {6, 0xFF9EC8}, {1, 0xFF6A2A},
            {8, 0xE2D6FF}, {10, 0x4FE3D8}, {18, 0xFFF2B0}, {13, 0xB0FF3A}, {19, 0xFFE04A}, {14, 0xDDE2EA}, {20, 0x9A9AA2}};
    /** The open tab (0 capes, 1 auras, 2 halos, 3 pets), kept while the game runs. */
    private static int tab;
    private static final float PW = 170, CTW = 46, CTH = 66, ATW = 40, ATH = 50, GAP = 6;

    private final GuiScreen parent;
    private final Anim open = new Anim(0f, 12f);
    private final Map<String, Anim> anims = new HashMap<String, Anim>();
    private final List<AuraFx.P> fx = new ArrayList<AuraFx.P>();
    private final Random rnd = new Random();
    private long lastStep;
    private int fxTick;
    /** The aura the preview last showed: when it changes (by a click or otherwise), the old sprites go. */
    private String fxAura = "";
    private float yaw = 200f, dragX = Float.NaN;
    /** Last frame, for turning by time (by frame it spun faster the higher the FPS). */
    private long spinAt;
    private long lastDrag;

    /** Developer check (Cosmetics.devTest): switches the tab. */
    public static void devTab(int i) {
        tab = i;
        gridScroll = 0;
    }

    /** Developer check: draw the page as if the link state were this (-1 = the real one). */
    private static int devLink = -1;

    public static void devLink(int state) {
        devLink = state;
    }

    public CosmeticsScreen(GuiScreen parent) {
        this.parent = parent;
        Cosmetics.requestCheck();   // linked to Discord now? (at most once a minute)
    }

    /** Shown while this account is not linked to Discord (or that is not known). */
    private static final String NOTICE = "コスメは Discord と連携した人だけ使えます。Discord で /fzclient-link → ゲームで /fzlink <コード> (またはランチャーの上の Discord ボタン)";

    private float W() { return Ui.menuW(vw, 580); }
    private float H() { return Ui.menuH(vh, 330); }
    private float px() { return Ui.menuX(vw, W()); }
    private float py() { return Ui.menuY(vh, H()); }
    private float cx0() { return px() + PW + 20; }
    private float cw() { return W() - PW - 34; }

    private Anim anim(String k) {
        Anim a = anims.get(k);
        if (a == null) anims.put(k, a = new Anim(0f, 14f));
        return a;
    }

    // ------------------------------------------------------------------ layout

    private float tabY() { return py() + 58; }
    private float capeY() { return tabY() + 26; }
    private float auraY() { return capeY(); }
    private float showY() { return py() + H() - 26; }
    private float[] tabBtn(int i) {
        float x = cx0();
        for (int k = 0; k < i; k++) x += R.width(Lang.t(TABS[k])) + 22;
        return new float[]{x, tabY(), R.width(Lang.t(TABS[i])) + 16, 18};
    }
    /** How far the tile grid is scrolled (pixels), for the open tab. */
    private static float gridScroll;
    private float gridTop() { return capeY() + 14; }
    /** Above the toggle rows (two on the capes tab). */
    private float gridBottom() { return tab == 0 ? showY() - 24 : showY() - 4; }
    private boolean inGrid(int my) { return my >= gridTop() && my < gridBottom(); }
    private int tileCount() {
        return tab == 0 ? Equip.CAPES.length : tab == 1 ? Equip.AURAS.length : tab == 2 ? Equip.HALOS.length : PET_ORDER.length;
    }
    private float maxScroll() {
        int n = tileCount(), c = tab == 0 ? capeCols() : auraCols();
        int rows = (n + c - 1) / c;
        float h = rows * ((tab == 0 ? CTH : ATH) + GAP) - GAP;
        return Math.max(0, h - (gridBottom() - gridTop()));
    }

    @Override
    protected void scroll(int mx, int my, int amount) {
        if (Ui.inside(mx, my, cx0(), gridTop(), cw(), gridBottom() - gridTop())) {
            gridScroll = Math.max(0, Math.min(maxScroll(), gridScroll + amount * 30));
        }
    }

    private int capeCols() { return Math.max(1, (int) ((cw() + GAP) / (CTW + GAP))); }
    private int auraCols() { return Math.max(1, (int) ((cw() + GAP) / (ATW + GAP))); }
    private float[] capeTile(int i) {
        int c = capeCols();
        return new float[]{cx0() + (i % c) * (CTW + GAP), capeY() + 14 + (i / c) * (CTH + GAP) - gridScroll, CTW, CTH};
    }
    private float[] auraTile(int i) {
        int c = auraCols();
        return new float[]{cx0() + (i % c) * (ATW + GAP), auraY() + 14 + (i / c) * (ATH + GAP) - gridScroll, ATW, ATH};
    }
    private float[] closeBtn() {
        float w = R.width(Lang.t("閉じる")) + 18;
        return new float[]{px() + W() - 12 - w, py() + 12, w, 18};
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void render(int mx, int my, float pt) {
        float o = open.update(1f);
        Ui.backdrop(vw, vh, o);
        Ui.panel(px(), py(), W(), H(), o);
        step();

        // left: preview
        float lx = px() + 10, ly = py() + 10, lw = PW, lh = H() - 20;
        R.rounded(lx, ly, lw, lh, Ui.rad(8f), R.alpha(0x38000000, o));
        long nowNs = System.nanoTime();
        float dt = spinAt == 0 ? 0f : Math.min(0.1f, (nowNs - spinAt) / 1e9f);
        spinAt = nowNs;
        if (Float.isNaN(dragX) && System.currentTimeMillis() - lastDrag > 2500L) yaw += 24f * dt;   // a slow turn: 24 degrees a second
        Equip mine = Cosmetics.mine();
        float size = Math.min(lw * 0.36f, (lh - 40) / 2.3f);
        // not linked to Discord: what to do, over the top of the preview (which then only shows what you picked, and
        // is a little smaller where the notice would cover the halo)
        int link = devLink >= 0 ? devLink : Cosmetics.linkState();
        List<List<String>> notice = link == Cosmetics.LINK_YES ? null : notice(link, lw - 16);
        if (notice != null) size = Math.min(size, Math.max(size * 0.6f, (lh - 38 - noticeH(notice)) / 2.25f));
        float footX = lx + lw / 2f, footY = ly + lh - 26;
        float age = (System.currentTimeMillis() % 1000000L) / 50f;
        // aura behind and in front of the player
        AuraFx.draw2D(fx, footX, footY, size, 0f);
        PlayerPreview.shoulderPet = PetFx.shoulder(mine.pet) ? mine.pet : null;
        PlayerPreview.draw(footX, footY, size, yaw, mine.cape, age);
        PlayerPreview.shoulderPet = null;
        HaloFx.draw2D(mine.halo, footX, footY, size);
        // the pet floats by the right shoulder (on the left as you look at the player turned toward you)
        if (!mine.pet.isEmpty() && !PetFx.shoulder(mine.pet)) {
            double yr = Math.toRadians(yaw);
            float side = (float) Math.cos(yr);
            PetFx.drawGui(mine.pet, footX - side * size * 0.85f, footY - size * 1.3f + (float) Math.sin(age * 0.12f) * size * 0.05f,
                    size, yaw, age);
        }
        R.textCentered(Lang.t("ドラッグで回転"), footX, ly + lh - 14, R.alpha(Ui.MUTED, o));
        if (notice != null) linkNotice(link == Cosmetics.LINK_NO, notice, lx + 8, ly + 8, lw - 16, o);

        // header
        R.textScaled("Cosmetics", cx0(), py() + 14, 1.6f, R.alpha(Ui.text, o));
        R.text(Lang.t(link == Cosmetics.LINK_NO ? "マント・オーラ・ヘイロー・ペット。Discord と連携すると使えます"
                : "マント・オーラ・ヘイロー・ペット。ほかの FzClient ユーザーにも見えます"), cx0(), py() + 34, R.alpha(Ui.MUTED, o));
        float[] cb = closeBtn();
        Ui.button(cb[0], cb[1], cb[2], cb[3], Lang.t("閉じる"), anim("close").update(Ui.within(mx, my, cb[0], cb[1], cb[2], cb[3]) ? 1 : 0), o);
        Ui.divider(cx0(), py() + 50, cw(), o);

        // tabs
        for (int i = 0; i < TABS.length; i++) {
            float[] b = tabBtn(i);
            float h = anim("tab" + i).update(Ui.within(mx, my, b[0], b[1], b[2], b[3]) ? 1 : 0);
            boolean sel = i == tab;
            Ui.tab(b[0], b[1], b[2], b[3], h, sel, o);
            R.textCentered(Lang.t(TABS[i]), b[0] + b[2] / 2f, b[1] + 5, R.alpha(sel ? Ui.text : Ui.textA(0xB0), o));
        }

        // the tiles, cut off at the grid's edges (it scrolls when they do not all fit)
        gridScroll = Math.max(0, Math.min(maxScroll(), gridScroll));
        Ui.scissor(cx0() - 3, gridTop() - 3, cw() + 6, gridBottom() - gridTop() + 6);
        // capes
        if (tab == 0) {
        int capeSel = Modules.cosCape.get();
        for (int i = 0; i < Equip.CAPES.length; i++) {
            float[] t = capeTile(i);
            boolean sel = i == capeSel;
            float h = anim("c" + i).update(inGrid(my) && Ui.within(mx, my, t[0], t[1], t[2], t[3]) ? 1 : 0);
            tile(t, sel, h, o);
            float iw = 18, ih = 29, ix = t[0] + (t[2] - iw) / 2f, iy = t[1] + 6;
            if (i == 0) {
                R.textCentered("—", t[0] + t[2] / 2f, iy + 10, R.alpha(Ui.MUTED, o));
            } else if (iy + ih <= gridTop() - 3 || iy >= gridBottom() + 3) {
                // scrolled out of the grid (cut off anyway): do not load or animate this cape for nothing
            } else {
                ResourceLocation tex = Cosmetics.capeTexture(Equip.CAPES[i]);
                if (tex != null) capeFace(tex, ix, iy, iw, ih, o);
                else if (!Cosmetics.capeComing(Equip.CAPES[i])) R.textCentered("+", t[0] + t[2] / 2f, iy + 10, R.alpha(Ui.MUTED, o));
            }
            // a name wider than its tile gets two lines, there is room for them under the picture
            String name = Lang.t(CAPE_NAMES[i]);
            int space = R.measure(name) > t[2] - 2 ? name.indexOf(' ') : -1, col = R.alpha(sel ? Ui.text : Ui.textA(0xB0), o);
            if (space > 0) label(name.substring(0, space), new float[]{t[0], t[1] - 10, t[2], t[3]}, col);
            label(name.substring(space + 1), t, col);
        }

        }

        // auras
        if (tab == 1) {
        int auraSel = Modules.cosAura.get();
        for (int i = 0; i < Equip.AURAS.length; i++) {
            float[] t = auraTile(i);
            boolean sel = i == auraSel;
            float h = anim("a" + i).update(inGrid(my) && Ui.within(mx, my, t[0], t[1], t[2], t[3]) ? 1 : 0);
            tile(t, sel, h, o);
            if (AURA_ICON[i][0] < 0) R.textCentered("—", t[0] + t[2] / 2f, t[1] + 12, R.alpha(Ui.MUTED, o));
            else sprite(AURA_ICON[i][0], AURA_ICON[i][1], t[0] + t[2] / 2f - 9, t[1] + 5, 18, i == 6, o);
            label(Lang.t(AURA_NAMES[i]), t, R.alpha(sel ? Ui.text : Ui.textA(0xB0), o));
        }
        }

        // halos
        if (tab == 2) {
        int haloSel = Modules.cosHalo.get();
        for (int i = 0; i < Equip.HALOS.length; i++) {
            float[] t = auraTile(i);
            boolean sel = i == haloSel;
            float h = anim("h" + i).update(inGrid(my) && Ui.within(mx, my, t[0], t[1], t[2], t[3]) ? 1 : 0);
            tile(t, sel, h, o);
            if (i == 0) R.textCentered("—", t[0] + t[2] / 2f, t[1] + 12, R.alpha(Ui.MUTED, o));
            else HaloFx.draw2D(Equip.HALOS[i], t[0] + t[2] / 2f, t[1] + 15 + 2.12f * 40, 40);
            label(Lang.t(HALO_NAMES[i]), t, R.alpha(sel ? Ui.text : Ui.textA(0xB0), o));
        }
        }

        // pets
        if (tab == 3) {
        int petSel = Modules.cosPet.get();
        GlStateManager.clear(GL11.GL_DEPTH_BUFFER_BIT);
        for (int s = 0; s < PET_ORDER.length; s++) {
            int i = PET_ORDER[s];
            float[] t = auraTile(s);
            boolean sel = i == petSel;
            float h = anim("p" + i).update(inGrid(my) && Ui.within(mx, my, t[0], t[1], t[2], t[3]) ? 1 : 0);
            tile(t, sel, h, o);
            if (i == 0) R.textCentered("—", t[0] + t[2] / 2f, t[1] + 12, R.alpha(Ui.MUTED, o));
            else PetFx.drawGui(Equip.PETS[i], t[0] + t[2] / 2f, t[1] + 31, 34f, 25f + h * 50f, age);
            label(Lang.t(PET_NAMES[i]), t, R.alpha(sel ? Ui.text : Ui.textA(0xB0), o));
        }
        }

        Ui.endScissor();
        float ms = maxScroll();
        if (ms > 0) {   // a thin scroll bar at the right of the grid
            float gh = gridBottom() - gridTop(), bh = Math.max(16, gh * gh / (gh + ms));
            float by = gridTop() + (gh - bh) * (gridScroll / ms);
            R.rect(cx0() + cw() + 2, by, 2, bh, R.alpha(Ui.textA(0x60), o));
        }

        if (tab == 0) toggleRow("capesmooth", "マントを滑らかに揺らす", Modules.cosCapeSmooth.get(), showY() - 20, mx, my, o);
        // who sees what
        toggleRow("others", "ほかの FzClient ユーザーのコスメを表示", Modules.cosOthers.get(), showY(), mx, my, o);

        Decoration.corner(vw, vh, o);
    }

    /**
     * The Discord link notice: not linked = cosmetics are only a preview (drawn neither on you nor for others),
     * not known yet (offline, server unreachable) = the same advice in grey while the last known state stays.
     */
    private static void linkNotice(boolean no, List<List<String>> lines, float x, float y, float w, float o) {
        boolean light = Ui.light();
        int warn = no ? (light ? 0xFFB06000 : 0xFFFFB454) : Ui.MUTED;
        List<String> title = lines.get(0), body = lines.get(1), foot = lines.get(2);
        float h = noticeH(lines);
        R.rounded(x, y, w, h, Ui.rad(6f), R.alpha(light ? 0xF2FFFFFF : 0xE0101418, o));
        R.roundedOutline(x, y, w, h, Ui.rad(6f), 1f, R.alpha(warn, o));
        float ty = y + 7;
        for (String l : title) { R.text(l, x + 6, ty, R.alpha(warn, o)); ty += 10; }
        ty += 4;
        for (String l : body) { R.text(l, x + 6, ty, R.alpha(Ui.text, o)); ty += 10; }
        if (!foot.isEmpty()) ty += 4;
        for (String l : foot) { R.text(l, x + 6, ty, R.alpha(Ui.MUTED, o)); ty += 10; }
    }

    /** The notice's lines in a box of this width: title, what to do, and (not linked) what happens without it. */
    private static List<List<String>> notice(int state, float w) {
        boolean no = state == Cosmetics.LINK_NO;
        List<List<String>> lines = new ArrayList<List<String>>();
        lines.add(wrap(Lang.t(no ? "Discord 連携が必要です" : "Discord 連携を確認できていません"), w - 12));
        lines.add(wrap(Lang.t(NOTICE), w - 12));
        lines.add(no ? wrap(Lang.t("今はプレビューだけです。自分にもほかの人にも表示されません"), w - 12) : new ArrayList<String>());
        return lines;
    }

    private static float noticeH(List<List<String>> lines) {
        int foot = lines.get(2).size();
        return 7 + lines.get(0).size() * 10 + 4 + lines.get(1).size() * 10 + (foot == 0 ? 0 : 4 + foot * 10) + 5;
    }

    /**
     * Splits text into lines that fit: Japanese by character, but never inside an English word or command
     * (/fzclient-link stays whole), and closing marks (。、」）) and small kana (ャ, ッ, ー...) never start a line.
     */
    private static List<String> wrap(String text, float max) {
        List<String> out = new ArrayList<String>();
        int start = 0;
        while (start < text.length()) {
            int end = start + 1;
            while (end < text.length() && R.measure(text.substring(start, end + 1)) <= max) end++;
            if (end < text.length()) {
                int cut = end;
                while (cut > start && word(text.charAt(cut - 1)) && word(text.charAt(cut))) cut--;
                if (cut > start) end = cut;   // else one word longer than the line: cut inside it
                // a mark that must not start a line: break before the character in front of it instead (the
                // line stays inside the box), or keep it on this line when nothing earlier can go
                int back = end;
                while (back > start + 1 && NO_START.indexOf(text.charAt(back)) >= 0) back--;
                while (back > start && word(text.charAt(back - 1)) && word(text.charAt(back))) back--;
                if (back > start) end = back;
                else while (end < text.length() && NO_START.indexOf(text.charAt(end)) >= 0) end++;
            }
            String line = text.substring(start, end).trim();
            if (!line.isEmpty()) out.add(line);
            start = end;
            while (start < text.length() && text.charAt(start) == ' ') start++;
        }
        return out;
    }

    /** Closing marks and small kana: never at the start of a line. */
    private static final String NO_START = "。、」）)ぁぃぅぇぉっゃゅょァィゥェォッャュョー";

    private static boolean word(char c) {
        return c > ' ' && c < 128;
    }

    /** A tile's name, made smaller when it is wider than the tile (so neighbours never overlap). */
    private static void label(String s, float[] t, int color) {
        float w = R.measure(s), max = t[2] - 2;
        if (w <= max) {
            R.textCentered(s, t[0] + t[2] / 2f, t[1] + t[3] - 13, color);
            return;
        }
        float k = max / w;
        R.textScaled(s, t[0] + t[2] / 2f - w * k / 2f, t[1] + t[3] - 13 + (1f - k) * 4f, k, color);
    }

    private void tile(float[] t, boolean sel, float hover, float o) {
        Ui.tile(t[0], t[1], t[2], t[3], hover, sel, o);
    }

    private void toggleRow(String key, String label, boolean on, float y, int mx, int my, float o) {
        float t = anim("t" + key).update(on ? 1 : 0);
        Ui.toggle(cx0(), y, t, o);
        R.text(Lang.t(label), cx0() + 30, y + 2, R.alpha(Ui.text, o));
    }

    /** The back of a cape (what others see behind you): (1,1)-(11,17) of the 64×32 layout, at any resolution. */
    private static void capeFace(ResourceLocation tex, float x, float y, float w, float h, float o) {
        net.minecraft.client.Minecraft.getMinecraft().getTextureManager().bindTexture(tex);
        GlStateManager.enableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.color(1f, 1f, 1f, o);
        float u0 = 1 / 64f, v0 = 1 / 32f, u1 = 11 / 64f, v1 = 17 / 32f;
        WorldRenderer r = Tessellator.getInstance().getWorldRenderer();
        r.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX);
        r.pos(x, y + h, 0).tex(u0, v1).endVertex();
        r.pos(x + w, y + h, 0).tex(u1, v1).endVertex();
        r.pos(x + w, y, 0).tex(u1, v0).endVertex();
        r.pos(x, y, 0).tex(u0, v0).endVertex();
        Tessellator.getInstance().draw();
        GlStateManager.color(1f, 1f, 1f, 1f);
    }

    private static final ResourceLocation ATLAS = new ResourceLocation("fzclient", "textures/cosmetics/aura.png");

    private static void sprite(int cell, int rgb, float x, float y, float s, boolean rainbow, float o) {
        net.minecraft.client.Minecraft.getMinecraft().getTextureManager().bindTexture(ATLAS);
        GlStateManager.enableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        if (rainbow) rgb = java.awt.Color.HSBtoRGB((System.currentTimeMillis() % 3000L) / 3000f, 0.8f, 1f);
        GlStateManager.color(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f, o);
        float u0 = cell / (float) AuraFx.CELLS, u1 = (cell + 1) / (float) AuraFx.CELLS;
        WorldRenderer r = Tessellator.getInstance().getWorldRenderer();
        r.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX);
        r.pos(x, y + s, 0).tex(u0, 1).endVertex();
        r.pos(x + s, y + s, 0).tex(u1, 1).endVertex();
        r.pos(x + s, y, 0).tex(u1, 0).endVertex();
        r.pos(x, y, 0).tex(u0, 0).endVertex();
        Tessellator.getInstance().draw();
        GlStateManager.color(1f, 1f, 1f, 1f);
    }

    /** The preview's aura moves at game speed (20 steps a second). */
    private void step() {
        long now = System.currentTimeMillis();
        if (lastStep == 0) lastStep = now;
        int n = 0;
        while (now - lastStep >= 50L && n++ < 10) {
            lastStep += 50L;
            fxTick++;
            AuraFx.update(fx);
            String aura = Equip.AURAS[Math.max(0, Math.min(Equip.AURAS.length - 1, Modules.cosAura.get()))];
            if (!aura.equals(fxAura)) {
                fx.clear();
                fxAura = aura;
            }
            if (!aura.isEmpty()) AuraFx.emit(fx, aura, 0, 0, 0, fxTick, rnd);
        }
        if (now - lastStep > 1000L) lastStep = now;
    }

    // ------------------------------------------------------------------ input

    @Override
    protected void click(int mx, int my, int button) {
        if (button != 0) return;
        float[] cb = closeBtn();
        if (Ui.inside(mx, my, cb[0], cb[1], cb[2], cb[3])) {
            mc.displayGuiScreen(parent);
            return;
        }
        for (int i = 0; i < TABS.length; i++) {
            float[] b = tabBtn(i);
            if (Ui.inside(mx, my, b[0], b[1], b[2], b[3])) {
                tab = i;
                gridScroll = 0;
                return;
            }
        }
        for (int i = 0; tab == 0 && i < Equip.CAPES.length; i++) {
            float[] t = capeTile(i);
            if (inGrid(my) && Ui.inside(mx, my, t[0], t[1], t[2], t[3])) {
                Modules.cosCape.index = i;
                return;
            }
        }
        for (int i = 0; tab == 1 && i < Equip.AURAS.length; i++) {
            float[] t = auraTile(i);
            if (inGrid(my) && Ui.inside(mx, my, t[0], t[1], t[2], t[3])) {
                Modules.cosAura.index = i;
                fx.clear();
                return;
            }
        }
        for (int i = 0; tab == 2 && i < Equip.HALOS.length; i++) {
            float[] t = auraTile(i);
            if (inGrid(my) && Ui.inside(mx, my, t[0], t[1], t[2], t[3])) {
                Modules.cosHalo.index = i;
                return;
            }
        }
        for (int s = 0; tab == 3 && s < PET_ORDER.length; s++) {
            float[] t = auraTile(s);
            if (inGrid(my) && Ui.inside(mx, my, t[0], t[1], t[2], t[3])) {
                Modules.cosPet.index = PET_ORDER[s];
                return;
            }
        }
        if (tab == 0 && Ui.inside(mx, my, cx0(), showY() - 22, cw(), 16)) {
            Modules.cosCapeSmooth.value = !Modules.cosCapeSmooth.get();
            return;
        }
        if (Ui.inside(mx, my, cx0(), showY() - 2, cw(), 16)) Modules.cosOthers.value = !Modules.cosOthers.get();
        else if (Ui.within(mx, my, px() + 10, py() + 10, PW, H() - 20)) dragX = mx;
    }

    @Override
    protected void drag(int mx, int my) {
        if (Float.isNaN(dragX)) return;
        yaw += (mx - dragX) * 1.2f;
        dragX = mx;
        lastDrag = System.currentTimeMillis();
    }

    @Override
    protected void release(int mx, int my) {
        if (!Float.isNaN(dragX)) lastDrag = System.currentTimeMillis();
        dragX = Float.NaN;
    }

    @Override
    protected void key(char c, int keyCode) {
        if (keyCode == 1) mc.displayGuiScreen(parent);
    }
}
