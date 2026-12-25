package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.render.Anim;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.gui.GuiScreen;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Gallery: the game's screenshots, newest first, as tiles (the wheel scrolls). A click shows one large, with the
 * arrows (or ← →) to go through them, "開く" to open it in the picture viewer and "フォルダ" for the folder.
 * Opened from the Esc menu.
 */
public class GalleryScreen extends FzScreen {
    private static final float TW = 112, TH = 63, GAP = 8;

    private final GuiScreen parent;
    private final Anim open = new Anim(0f, 12f);
    private float scroll;
    /** The one shown large (null = the tiles). */
    private File big;

    public GalleryScreen(GuiScreen parent, File show) {
        this.parent = parent;
        this.big = show;
    }

    private float W() { return Ui.menuW(vw, 620); }
    private float H() { return Ui.menuH(vh, 340); }
    private float px() { return Ui.menuX(vw, W()); }
    private float py() { return Ui.menuY(vh, H()); }
    private float gx() { return px() + 16; }
    private float gy() { return py() + 52; }
    private float gw() { return W() - 32; }
    private float gh() { return H() - 52 - 12; }
    private int cols() { return Math.max(1, (int) ((gw() + GAP) / (TW + GAP))); }

    private float[] tile(int i) {
        int c = cols();
        float used = c * TW + (c - 1) * GAP, ox = gx() + (gw() - used) / 2f;
        return new float[]{ox + (i % c) * (TW + GAP), gy() + (i / c) * (TH + GAP) - scroll, TW, TH};
    }

    private float maxScroll() {
        int n = Shots.all().length, rows = (n + cols() - 1) / cols();
        return Math.max(0, rows * (TH + GAP) - GAP - gh());
    }

    private float[] closeBtn() { float w = R.width(Lang.t("閉じる")) + 18; return new float[]{px() + W() - w - 14, py() + 14, w, 18}; }
    private float[] folderBtn() {
        float[] c = closeBtn(); float w = R.width(Lang.t("フォルダ")) + 18;
        return new float[]{c[0] - w - 6, c[1], w, 18};
    }
    private float[] openBtn() {
        float[] f = folderBtn(); float w = R.width(Lang.t("開く")) + 18;
        return new float[]{f[0] - w - 6, f[1], w, 18};
    }

    @Override
    protected void render(int mx, int my, float pt) {
        float o = open.update(1f);
        Ui.backdrop(vw, vh, o);
        Ui.panel(px(), py(), W(), H(), o);
        File[] all = Shots.all();
        R.textScaled(Lang.t("ギャラリー"), px() + 16, py() + 14, 1.6f, R.alpha(Ui.text, o));
        String sub = big != null ? big.getName() + "   " + new SimpleDateFormat("yyyy/MM/dd HH:mm").format(new Date(big.lastModified()))
                : all.length == 0 ? Lang.t("スクリーンショットはまだありません (F2 で撮れます)") : all.length + " " + Lang.t("枚");
        R.text(sub, px() + 16, py() + 34, R.alpha(Ui.MUTED, o));
        float[] cb = closeBtn(), fb = folderBtn();
        Ui.button(cb[0], cb[1], cb[2], cb[3], Lang.t("閉じる"), Ui.within(mx, my, cb[0], cb[1], cb[2], cb[3]) ? 1 : 0, o);
        Ui.button(fb[0], fb[1], fb[2], fb[3], Lang.t("フォルダ"), Ui.within(mx, my, fb[0], fb[1], fb[2], fb[3]) ? 1 : 0, o);
        if (big != null) {
            float[] ob = openBtn();
            Ui.button(ob[0], ob[1], ob[2], ob[3], Lang.t("開く"), Ui.within(mx, my, ob[0], ob[1], ob[2], ob[3]) ? 1 : 0, o);
            drawBig(mx, my, o);
            return;
        }
        scroll = Math.max(0, Math.min(maxScroll(), scroll));
        Ui.scissor(gx() - 2, gy() - 2, gw() + 4, gh() + 4);
        for (int i = 0; i < all.length; i++) {
            float[] t = tile(i);
            if (t[1] + t[3] < gy() - 2 || t[1] > gy() + gh() + 2) continue;   // off the visible part: not even read
            boolean hov = my >= gy() && my < gy() + gh() && Ui.within(mx, my, t[0], t[1], t[2], t[3]);
            R.rounded(t[0], t[1], t[2], t[3], Ui.rad(5f), R.alpha(Ui.panelShade(.05f, 0xC0), o));
            Shots.drawCover(Shots.get(all[i], Shots.THUMB), t[0], t[1], t[2], t[3], o);
            R.roundedOutline(t[0], t[1], t[2], t[3], Ui.rad(5f), hov ? 1.5f : 1f, R.alpha(hov ? Ui.accent : 0x30FFFFFF, o));
        }
        Ui.endScissor();
        float ms = maxScroll();
        if (ms > 0) {
            float bh = Math.max(16, gh() * gh() / (gh() + ms)), by = gy() + (gh() - bh) * (scroll / ms);
            R.rect(px() + W() - 9, by, 2, bh, R.alpha(Ui.textA(0x60), o));
        }
    }

    private void drawBig(int mx, int my, float o) {
        float x = gx() + 22, y = gy(), w = gw() - 44, h = gh();
        Shots.Pic p = Shots.get(big, Shots.LARGE);
        if (p == null) {
            Shots.Pic small = Shots.get(big, Shots.THUMB);   // the small one while the large one is read
            if (small != null) Shots.drawFit(small, x, y, w, h, o);
            else R.textCentered(Lang.t("読み込み中…"), x + w / 2, y + h / 2 - 4, R.alpha(Ui.MUTED, o));
        } else {
            Shots.drawFit(p, x, y, w, h, o);
        }
        // arrows at the sides
        boolean l = Ui.within(mx, my, gx(), y, 20, h), r = Ui.within(mx, my, gx() + gw() - 20, y, 20, h);
        R.textCentered("<", gx() + 10, y + h / 2 - 4, R.alpha(l ? Ui.accent : Ui.text, o));
        R.textCentered(">", gx() + gw() - 10, y + h / 2 - 4, R.alpha(r ? Ui.accent : Ui.text, o));
    }

    private void step(int d) {
        File[] all = Shots.all();
        for (int i = 0; i < all.length; i++) {
            if (all[i].equals(big)) {
                int j = i + d;
                if (j >= 0 && j < all.length) big = all[j];
                return;
            }
        }
    }

    @Override
    protected void click(int mx, int my, int button) {
        if (button != 0) return;
        float[] cb = closeBtn(), fb = folderBtn();
        if (Ui.inside(mx, my, cb[0], cb[1], cb[2], cb[3])) {
            if (big != null) big = null;
            else mc.displayGuiScreen(parent);
            return;
        }
        if (Ui.inside(mx, my, fb[0], fb[1], fb[2], fb[3])) {
            File d = Shots.dir();
            if (!d.isDirectory()) d.mkdirs();
            Shots.open(d);
            return;
        }
        if (big != null) {
            float[] ob = openBtn();
            if (Ui.inside(mx, my, ob[0], ob[1], ob[2], ob[3])) { Shots.open(big); return; }
            if (Ui.inside(mx, my, gx(), gy(), 20, gh())) { step(-1); return; }
            if (Ui.inside(mx, my, gx() + gw() - 20, gy(), 20, gh())) { step(1); return; }
            big = null;   // a click on the picture goes back to the tiles
            return;
        }
        if (my < gy() || my >= gy() + gh()) return;
        File[] all = Shots.all();
        for (int i = 0; i < all.length; i++) {
            float[] t = tile(i);
            if (Ui.inside(mx, my, t[0], t[1], t[2], t[3])) { big = all[i]; return; }
        }
    }

    @Override
    protected void scroll(int mx, int my, int amount) {
        if (big != null) { step(amount); return; }
        scroll = Math.max(0, Math.min(maxScroll(), scroll + amount * 40));
    }

    @Override
    protected void key(char c, int keyCode) {
        if (keyCode == 1) {
            if (big != null) big = null;
            else mc.displayGuiScreen(parent);
        } else if (big != null && keyCode == 203) step(-1);
        else if (big != null && keyCode == 205) step(1);
    }

    @Override
    public void onGuiClosed() {
        super.onGuiClosed();
        Shots.freeLarge();   // the large pictures are only for this screen
    }
}
