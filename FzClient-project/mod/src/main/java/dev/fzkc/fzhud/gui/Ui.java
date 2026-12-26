package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.render.R;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;

/** Shared widgets for the FzClient menus (coordinates in the current screen's virtual pixels). */
public final class Ui {
    private Ui() {}

    /** Set by FzScreen: GUI-pixels per virtual pixel (needed for scissor) and the screen's size in virtual pixels. */
    public static float k = 1f;
    static int vw = 640, vh = 360;

    // palette
    public static final int BG = 0xF00C1215;
    public static final int SIDEBAR = 0xF0091013;
    public static final int CARD = 0xFF141D21;
    public static final int CARD_HOVER = 0xFF1B282D;
    /** Divider lines and grey labels; set per style by refresh(). */
    public static int LINE = 0x30FFFFFF;
    private static final int GREY = 0xFF8FA5AA;
    public static int MUTED = GREY;

    // light palette (the "ネオブルータル" style): cream paper, white cards, ink outlines
    public static final int FLAT_BG = 0xFFFBF6EC, FLAT_SIDE = 0xFFF2EADA, FLAT_CARD = 0xFFFFFFFF,
            FLAT_BORDER = 0xFF1A1A1F, FLAT_TEXT = 0xFF16161B, FLAT_MUTED = 0xFF5E5950;
    /** Ink of the light style: outlines and hard shadows. */
    public static final int INK = 0xFF1A1A1F;

    // ------------------------------------------------------------------ styles

    /** The "スタイル" choice: liquid glass, classic, neo-brutalism (light), terminal, aurora. */
    public static final int GLASS = 0, CLASSIC = 1, BRUTAL = 2, TERMINAL = 3, AURORA = 4;

    public static int style() {
        return dev.fzkc.fzhud.Modules.uiStyle.get();
    }

    /** True with the light style (dark text on light panels). */
    public static boolean light() {
        return style() == BRUTAL;
    }

    private static boolean terminal() { return style() == TERMINAL; }

    /** True while the menus wear the cherry blossoms (the liquid glass style with "リキッドグラスの飾り" on). */
    public static boolean decor() {
        return Glass.on() && dev.fzkc.fzhud.Modules.uiDecor.get() == 0;
    }

    // ------------------------------------------------------------------ look & layout from the "UI" page

    /** Menu accent colour (ARGB, opaque); refreshed every frame by {@link #refresh()}. */
    public static int accent = 0xFF5CE1E6;
    /** Second colour of the aurora style: the accent's hue turned, drifting slowly. */
    public static int accent2 = 0xFF9B8CFF;
    /** Main text colour of the menus. */
    public static int text = 0xFFFFFFFF;

    /** Reads the UI page once per frame (FzScreen calls it before drawing). Chroma colours flow. */
    public static void refresh() {
        accent = 0xFF000000 | (R.solid(dev.fzkc.fzhud.Modules.uiAccent.get()) & 0xFFFFFF);
        text = 0xFF000000 | (R.solid(dev.fzkc.fzhud.Modules.uiTextColor.get()) & 0xFFFFFF);
        if (light()) {
            // light panels: a light text colour (white, the default, or any pale one) is unreadable, and a pale accent
            // (the cyan default) is too faint for titles and links: those are made dark enough here
            if (luma(text) > 0.55f) text = FLAT_TEXT;
            for (int i = 0; i < 6 && luma(accent) > 0.5f; i++) accent = R.lerpColor(accent, 0xFF000000, 0.18f) | 0xFF000000;
        } else if (style() == TERMINAL || (style() == AURORA && luma(panelRgb()) < 0.5f)) {
            // terminal always draws near-black fills, and aurora on a dark panel: dark text (e.g. left over from the
            // white theme) would vanish there, and a very dark accent would too
            if (luma(text) < 0.45f) text = style() == TERMINAL ? R.lerpColor(0xFFFFFFFF, accent, 0.15f) | 0xFF000000 : 0xFFFFFFFF;
            for (int i = 0; i < 6 && luma(accent) < 0.35f; i++) accent = R.lerpColor(accent, 0xFFFFFFFF, 0.2f) | 0xFF000000;
        }
        updateAccent2();
        switch (style()) {
            case BRUTAL: MUTED = FLAT_MUTED; LINE = 0x38000000; break;
            case TERMINAL: MUTED = R.lerpColor(accent, 0xFF000000, 0.38f) | 0xFF000000; LINE = accentA(0x40); break;
            case AURORA: MUTED = 0xFF9EA6C8; LINE = 0x26FFFFFF; break;
            default: MUTED = darkGlass() && !decor() ? grey(0f) : GREY; LINE = 0x30FFFFFF; break;
        }
    }

    /** The aurora's second colour: the accent with its hue turned a little, drifting slowly. */
    private static void updateAccent2() {
        double t = System.currentTimeMillis() / 1000.0;
        accent2 = hue(accent, 0.15f + 0.05f * (float) Math.sin(t * 0.6));
    }

    /** The colour with its hue turned by {@code turn} (0..1 of the colour wheel). */
    private static int hue(int rgb, float turn) {
        float[] hsb = java.awt.Color.RGBtoHSB(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, null);
        return 0xFF000000 | (java.awt.Color.HSBtoRGB(hsb[0] + turn, Math.max(0.45f, hsb[1]), Math.max(0.75f, hsb[2])) & 0xFFFFFF);
    }

    /**
     * The text and accent exactly as set, without the darkening for light panels: for screens that draw on the
     * game picture (the title screen) even while the light style is on.
     */
    public static void refreshRaw() {
        accent = 0xFF000000 | (R.solid(dev.fzkc.fzhud.Modules.uiAccent.get()) & 0xFFFFFF);
        text = 0xFF000000 | (R.solid(dev.fzkc.fzhud.Modules.uiTextColor.get()) & 0xFFFFFF);
        if (luma(text) < 0.45f) text = 0xFFFFFFFF;
        updateAccent2();
    }

    /** Text for a light button (its own colour when that is dark enough). */
    public static int buttonText() {
        return light() && luma(text) > 0.55f ? FLAT_TEXT : text;
    }

    /** Dark or white text, whichever reads on a fill of this colour. */
    private static int on(int fill) {
        return luma(fill) > 0.6f ? 0xFF111114 : 0xFFFFFFFF;
    }

    /** Perceived brightness 0..1 of an RGB colour. */
    public static float luma(int rgb) {
        return (0.299f * (rgb >> 16 & 255) + 0.587f * (rgb >> 8 & 255) + 0.114f * (rgb & 255)) / 255f;
    }

    // ------------------------------------------------------------------ style pieces

    /** Neo-brutalism box: a hard ink shadow (no blur) offset by {@code off}, the fill, and an ink outline. */
    private static void inkBox(float x, float y, float w, float h, float r, int fill, float off, float line, float alpha) {
        inkBox(x, y, w, h, r, fill, off, line, alpha, 1f);
    }

    /**
     * Same, with the fill's strength {@code op} (0..1, "パネルの濃さ"). The hard shadow fades out faster than the fill:
     * seen through a see-through panel it would only look like a dark smudge.
     */
    private static void inkBox(float x, float y, float w, float h, float r, int fill, float off, float line, float alpha, float op) {
        float shadow = Math.max(0f, Math.min(1f, (op - 0.6f) / 0.4f));
        if (off > 0.05f && shadow > 0.01f) R.rounded(x + off, y + off, w, h, r, R.alpha(INK, alpha * shadow));
        R.rounded(x, y, w, h, r, R.alpha(fill, alpha * op));
        R.roundedOutline(x, y, w, h, r, line, R.alpha(INK, alpha));
    }

    /** "パネルの濃さ" for the cards and boxes inside a panel: they stay a bit stronger than the panel itself. */
    private static float innerOpacity() {
        return Math.min(1f, 0.35f + 0.65f * Math.max(0.55f, opacity()));
    }

    /** Terminal: L-shaped marks in the four corners. */
    private static void brackets(float x, float y, float w, float h, float len, float th, int argb) {
        R.rect(x, y, len, th, argb);                 R.rect(x, y, th, len, argb);
        R.rect(x + w - len, y, len, th, argb);       R.rect(x + w - th, y, th, len, argb);
        R.rect(x, y + h - th, len, th, argb);        R.rect(x, y + h - len, th, len, argb);
        R.rect(x + w - len, y + h - th, len, th, argb); R.rect(x + w - th, y + h - len, th, len, argb);
    }

    /** Terminal: square frame of 1px lines. */
    private static void frame(float x, float y, float w, float h, float th, int argb) {
        R.rect(x, y, w, th, argb);
        R.rect(x, y + h - th, w, th, argb);
        R.rect(x, y + th, th, h - th * 2, argb);
        R.rect(x + w - th, y + th, th, h - th * 2, argb);
    }

    /** Terminal: faint scan lines, like an old monitor. */
    private static void scanlines(float x, float y, float w, float h, float alpha) {
        int c = R.alpha(accentA(0x09), alpha);
        for (float yy = y + 1; yy < y + h - 1; yy += 3) R.rect(x, yy, w, 1, c);
    }

    /** Aurora: a soft coloured glow around a shape (a few widening, fading outlines). */
    private static void glow(float x, float y, float w, float h, float r, int rgb, float strength, float alpha) {
        for (int i = 1; i <= 4; i++) {
            int a = (int) ((0x2C - i * 6) * strength);
            if (a <= 0) continue;
            R.roundedOutline(x - i, y - i, w + i * 2, h + i * 2, r + i, 1f, R.alpha((a << 24) | (rgb & 0xFFFFFF), alpha));
        }
    }

    /** Aurora: a bright spot travelling along the top edge. */
    private static void shimmer(float x, float y, float w, float alpha) {
        if (w < 40) return;
        float p = (float) ((System.currentTimeMillis() % 4200L) / 4200.0);
        float sw = Math.min(90f, w * 0.35f);
        float sx = x - sw + (w + sw) * p;
        float a = Math.max(x, sx), b = Math.min(x + w, sx + sw);
        if (b <= a) return;
        float mid = sx + sw / 2f;
        int clear = 0x00FFFFFF, bright = R.alpha(0xB0FFFFFF, alpha);
        if (mid > a) gradient(a, y, Math.min(mid, b) - a, 1, clear, bright, clear, bright);
        if (b > mid) gradient(Math.max(mid, a), y, b - Math.max(mid, a), 1, bright, clear, bright, clear);
    }

    /** Pie / ring piece from fraction {@code from} to {@code to} (0 = top, clockwise). */
    public static void ring(float cx, float cy, float rOuter, float rInner, float from, float to, int argb) {
        if (to <= from) return;
        int seg = Math.max(2, (int) Math.ceil((to - from) * 72));
        GlStateManager.enableBlend();
        GlStateManager.disableTexture2D();
        GlStateManager.disableCull();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        color(argb);
        GL11.glBegin(GL11.GL_TRIANGLE_STRIP);
        for (int i = 0; i <= seg; i++) {
            double a = (from + (to - from) * i / seg) * Math.PI * 2 - Math.PI / 2;
            float c = (float) Math.cos(a), sn = (float) Math.sin(a);
            GL11.glVertex2f(cx + c * rOuter, cy + sn * rOuter);
            GL11.glVertex2f(cx + c * rInner, cy + sn * rInner);
        }
        GL11.glEnd();
        GlStateManager.enableCull();
        GlStateManager.enableTexture2D();
        GlStateManager.resetColor();
        GlStateManager.color(1f, 1f, 1f, 1f);
    }

    /** The accent with its own alpha (0..255), e.g. for a faint highlight. */
    public static int accentA(int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (accent & 0xFFFFFF);
    }

    /** Glass over a dark panel colour: its light body needs lighter greys. On a light panel (or one that runs through all colours) they stay as they are. */
    static boolean darkGlass() {
        return Glass.on() && !dev.fzkc.fzhud.Modules.uiPanelColor.chroma && luma(panelRgb()) < 0.5f;
    }

    /** Grey for small texts on plain glass: the brighter its light body ("ガラスの明るさ"), the lighter the grey ({@code more} = lighter still). */
    static int grey(float more) {
        return R.lerpColor(GREY, 0xFFFFFFFF, more + 0.3f * dev.fzkc.fzhud.Modules.glassTint.get() / 100f);
    }

    /** For a screen that is made of plain glass also while the decoration is on: its greys, until the next {@link #refresh()}. */
    static void plainGreys() {
        if (darkGlass()) MUTED = grey(0f);
    }

    /** Small grey text on a card that lies right on the game picture, not on a menu's panel. */
    public static int note() {
        return darkGlass() ? grey(0.25f) : MUTED;
    }

    /** A light colour for a text (gold, amber, green...): darker on the light style's white cards, where it could not be read. */
    public static int readable(int argb) {
        return light() ? R.lerpColor(argb, 0xFF000000, 0.42f) : argb;
    }

    /** The text colour with an alpha (0..255) for dimmer labels. */
    public static int textA(int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (text & 0xFFFFFF);
    }

    /** Corner radius scaled by the "角の丸み" slider (the terminal style is always square). */
    public static float rad(float r) {
        return terminal() ? 0f : r * dev.fzkc.fzhud.Modules.uiRadius.get() / 100f;
    }

    /** 0..1 from the "パネルの濃さ" slider. */
    public static float opacity() {
        return dev.fzkc.fzhud.Modules.uiPanelOpacity.get() / 100f;
    }

    /** Panel colour (RGB only). */
    public static int panelRgb() {
        return R.solid(dev.fzkc.fzhud.Modules.uiPanelColor.get()) & 0xFFFFFF;
    }

    /** A colour from the panel colour: lighter by {@code lift} (-1..1, negative = darker) and with alpha {@code a} (0..255). */
    public static int panelShade(float lift, int a) {
        int base = 0xFF000000 | panelRgb();
        int rgb = (lift >= 0 ? R.lerpColor(base, 0xFFFFFFFF, Math.min(1f, lift))
                : R.lerpColor(base, 0xFF000000, Math.min(1f, -lift))) & 0xFFFFFF;
        return (Math.max(0, Math.min(255, (int) (a * opacity()))) << 24) | rgb;
    }

    /** Terminal background: near black with a trace of the accent. */
    private static int termFill(int a) {
        int rgb = R.lerpColor(0xFF020403, accent, 0.035f) & 0xFFFFFF;
        return (Math.max(0, Math.min(255, (int) (a * opacity()))) << 24) | rgb;
    }

    /**
     * Menu width / height: the screen's own maximum, scaled by "メニューの大きさ" (never past the window; the clouds of
     * the "夜桜" decoration need some room around it, as far as the window has it).
     */
    public static float menuW(int vw, float max) {
        return width(vw, max, decor() ? 64 : 40);
    }

    public static float menuH(int vh, float max) {
        return height(vh, max, decor() ? Math.max(30, Math.min(70, vh - 290)) : 30);
    }

    /** The same for a screen that has no panel, so nothing around it either. */
    static float bareW(int vw, float max) { return width(vw, max, 40); }

    static float bareH(int vh, float max) { return height(vh, max, 30); }

    private static float width(int vw, float max, float room) {
        return Math.min(vw - room, max * dev.fzkc.fzhud.Modules.uiSize.get() / 100f);
    }

    private static float height(int vh, float max, float room) {
        // only grows: the sidebars need their full height for the buttons at the bottom
        return Math.min(vh - room, max * Math.max(1f, dev.fzkc.fzhud.Modules.uiSize.get() / 100f));
    }

    /** Top edge of a menu of height h: in the middle (the clouds above it are a little higher than those below). */
    public static float menuY(int vh, float h) {
        return (vh - h) / 2f + (decor() ? 1 : 0);
    }

    /** Left edge of a menu of width w: centred, left or right ("メニューの位置"). */
    public static float menuX(int vw, float w) {
        switch (dev.fzkc.fzhud.Modules.uiPosition.get()) {
            case 1: return 20f;
            case 2: return vw - w - 20f;
            default: return (vw - w) / 2f;
        }
    }

    /** True when the menu sits on the right (the corner logo then moves to the left). */
    public static boolean menuOnRight() {
        return dev.fzkc.fzhud.Modules.uiPosition.get() == 2;
    }

    /** True when the two-column menus put their sidebar on the right. */
    public static boolean sidebarRight() {
        return dev.fzkc.fzhud.Modules.uiSidebarSide.get() == 1;
    }

    /** True when the categories are a row of tabs along the top instead of a sidebar. */
    public static boolean sidebarTop() {
        return dev.fzkc.fzhud.Modules.uiSidebarSide.get() == 2;
    }

    /** Mouse over a control. While a click is being handled, a true result also means "play the touch sound". */
    public static boolean inside(int mx, int my, float x, float y, float w, float h) {
        boolean in = within(mx, my, x, y, w, h);
        if (in && UiSound.clicking) UiSound.hit();
        return in;
    }

    /** Same test without the sound (for areas that are not controls themselves, e.g. a list's background). */
    public static boolean within(int mx, int my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    /** The label of a button w wide (its middle cx), a little smaller when it would be too long for it. */
    private static void label(String s, float cx, float y, float w, int argb) {
        float lw = R.width(s), k = Math.max(0.6f, Math.min(1f, (w - 8) / lw));
        if (lw <= w - 5) R.textCentered(s, cx, y, argb);
        else R.textScaledCentered(s, cx, y + 4 * (1 - k), k, argb);
    }

    public static void button(float x, float y, float w, float h, String label, float hover, float alpha) {
        float ty = y + (h - 8) / 2f;
        switch (style()) {
            case BRUTAL: {
                // pressed in under the mouse: the face slides onto its hard shadow (not when the caller draws the
                // label itself: that text would stay behind)
                float d = label.isEmpty() ? 0f : 2f * hover;
                R.rounded(x + 2, y + 2, w, h, rad(4f), R.alpha(INK, alpha));
                inkBox(x + d, y + d, w, h, rad(4f), R.lerpColor(0xFFFFFFFF, 0xFFFFF1C9, hover), 0f, 1.5f, alpha);
                label(label, x + d + w / 2f, ty + d, w, R.alpha(buttonText(), alpha));
                return;
            }
            case TERMINAL: {
                // lit up under the mouse (only a tint: callers that draw their own label keep the normal text colour)
                R.rect(x, y, w, h, R.alpha(termFill(0xC0), alpha));
                if (hover > 0.01f) R.rect(x, y, w, h, R.alpha(accentA((int) (0x38 * hover)), alpha));
                frame(x, y, w, h, 1f, R.alpha(accentA(0x70 + (int) (0x8F * hover)), alpha));
                label(label, x + w / 2f, ty, w, R.alpha(R.lerpColor(R.lerpColor(text, accent, 0.35f), accent, hover), alpha));
                return;
            }
            case AURORA: {
                float r = rad(Math.min(h / 2f, 10f));
                if (hover > 0.02f) glow(x, y, w, h, r, accent2, hover, alpha);
                R.rounded(x, y, w, h, r, R.alpha(R.lerpColor(panelShade(0.07f, 0xF0), panelShade(0.13f, 0xF0), hover), alpha));
                R.roundedOutline(x, y, w, h, r, 1f, R.alpha(R.lerpColor(0x34FFFFFF, accent2, hover), alpha));
                label(label, x + w / 2f, ty, w, R.alpha(Ui.text, alpha));
                return;
            }
            default: break;
        }
        if (Glass.on()) {
            if (decor()) Yozakura.button(x, y, w, h, hover, alpha);
            else Glass.surface(x, y, w, h, rad(Math.min(h / 2f, 9f)), alpha, hover, hover * 0.22f, 1f);
            label(label, x + w / 2f, ty, w, R.alpha(Ui.text, alpha));
            return;
        }
        R.rounded(x, y, w, h, rad(4f), R.alpha(R.lerpColor(panelShade(0.06f, 255), panelShade(0.14f, 255), hover), alpha));
        R.roundedOutline(x, y, w, h, rad(4f), 1f, R.alpha(R.lerpColor(0x60FFFFFF, accent, hover), alpha));
        label(label, x + w / 2f, ty, w, R.alpha(Ui.text, alpha));
    }

    public static void primaryButton(float x, float y, float w, float h, String label, float hover, float alpha) {
        float ty = y + (h - 8) / 2f;
        switch (style()) {
            case BRUTAL: {
                float d = label.isEmpty() ? 0f : 2f * hover;
                R.rounded(x + 2, y + 2, w, h, rad(4f), R.alpha(INK, alpha));
                inkBox(x + d, y + d, w, h, rad(4f), accent, 0f, 1.5f, alpha);
                label(label, x + d + w / 2f, ty + d, w, R.alpha(on(accent), alpha));
                return;
            }
            case TERMINAL: {
                R.rect(x, y, w, h, R.alpha(R.lerpColor(R.lerpColor(accent, 0xFF000000, 0.25f), accent, hover), alpha));
                label(label, x + w / 2f, ty, w, R.alpha(on(accent), alpha));
                return;
            }
            case AURORA: {
                float r = rad(Math.min(h / 2f, 10f));
                glow(x, y, w, h, r, accent, 0.6f + 0.4f * hover, alpha);
                // the fill drifts between the two aurora colours
                float s = 0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() / 900.0);
                int fill = R.lerpColor(accent, accent2, s * 0.6f + hover * 0.2f);
                R.rounded(x, y, w, h, r, R.alpha(fill, alpha));
                label(label, x + w / 2f, ty, w, R.alpha(on(fill), alpha));
                return;
            }
            default: break;
        }
        if (Glass.on()) {
            if (decor()) Yozakura.primary(x, y, w, h, hover, alpha);
            else Glass.surface(x, y, w, h, rad(Math.min(h / 2f, 9f)), alpha, 0.5f + hover * 0.5f, 0.85f + hover * 0.15f, 1f);
            label(label, x + w / 2f, ty, w, R.alpha(Ui.text, alpha));
            return;
        }
        R.rounded(x, y, w, h, rad(4f), R.alpha(R.lerpColor(R.lerpColor(accent, 0xFF000000, 0.2f), accent, hover), alpha));
        label(label, x + w / 2f, ty, w, R.alpha(0xFF071012, alpha));
    }

    /** Pill switch 24x12. t = 0..1 animated state. */
    public static void toggle(float x, float y, float t, float alpha) {
        switch (style()) {
            case BRUTAL: {
                inkBox(x, y, 24, 12, rad(6f), R.lerpColor(0xFFFFFFFF, accent, t), 0f, 1.3f, alpha);
                float kx = x + 2 + t * 12;
                inkBox(kx, y + 2, 8, 8, rad(2f), 0xFFFFFFFF, 0f, 1.2f, alpha);
                return;
            }
            case TERMINAL: {
                R.rect(x, y, 24, 12, R.alpha(termFill(0xC0), alpha));
                if (t > 0.01f) R.rect(x, y, 24, 12, R.alpha(accentA((int) (0x40 * t)), alpha));
                frame(x, y, 24, 12, 1f, R.alpha(accentA(0x60 + (int) (0x9F * t)), alpha));
                R.rect(x + 2 + t * 12, y + 2, 8, 8, R.alpha(t > 0.5f ? accent : accentA(0x70), alpha));
                return;
            }
            case AURORA: {
                if (t > 0.02f) glow(x, y, 24, 12, rad(6f), accent2, t * 0.7f, alpha);
                R.rounded(x, y, 24, 12, rad(6f), R.alpha(R.lerpColor(0x40FFFFFF, R.lerpColor(accent, accent2, 0.35f), t), alpha));
                R.rounded(x + 2 + t * 12, y + 2, 8, 8, rad(4f), R.alpha(0xFFFFFFFF, alpha));
                return;
            }
            default: break;
        }
        if (decor()) {
            Yozakura.toggle(x, y, t, alpha);
            return;
        }
        if (Glass.on()) {
            Glass.surface(x, y, 24, 12, rad(6f), alpha, 0f, t * 0.9f, 0.7f);
            float kx = x + 2 + t * 12;
            R.rounded(kx, y + 2, 8, 8, rad(4f), R.alpha(0xF2FFFFFF, alpha));
            Glass.rim(kx, y + 2, 8, 8, 4f, 0.8f, alpha, 0.6f, 0xFFFFFF);
            return;
        }
        R.rounded(x, y, 24, 12, rad(6f), R.alpha(R.lerpColor(0xFF3A4A4F, accent, t), alpha));
        R.rounded(x + 2 + t * 12, y + 2, 8, 8, rad(4f), R.alpha(0xFFFFFFFF, alpha));
    }

    public static void slider(float x, float y, float w, float frac, float hover, float alpha) {
        frac = Math.max(0f, Math.min(1f, frac));
        switch (style()) {
            case BRUTAL: {
                inkBox(x, y + 3, w, 6, rad(3f), 0xFFFFFFFF, 0f, 1.2f, alpha);
                if (w * frac > 2) R.rounded(x + 1, y + 4, Math.max(2, w * frac - 2), 4, rad(2f), R.alpha(accent, alpha));
                float s = 9f + hover;
                inkBox(x + w * frac - s / 2f, y + 6 - s / 2f, s, s, rad(2f), 0xFFFFFFFF, 1.5f, 1.2f, alpha);
                return;
            }
            case TERMINAL: {
                R.rect(x, y + 6, w, 1, R.alpha(accentA(0x50), alpha));
                // the filled part as a row of blocks
                for (float bx = x; bx + 3 <= x + w * frac; bx += 4) R.rect(bx, y + 4, 3, 5, R.alpha(accent, alpha));
                R.rect(x + w * frac - 1.5f, y + 1, 3, 10, R.alpha(R.lerpColor(accent, 0xFFFFFFFF, 0.3f + 0.4f * hover), alpha));
                return;
            }
            case AURORA: {
                R.rounded(x, y + 4, w, 4, rad(2f), R.alpha(0x99060B0D, alpha));
                if (w * frac > 1) gradient(x, y + 4, w * frac, 4, R.alpha(accent, alpha), R.alpha(accent2, alpha), R.alpha(accent, alpha), R.alpha(accent2, alpha));
                float kr = 4.5f + hover;
                float kx = x + w * frac - kr;
                glow(kx, y + 6 - kr, kr * 2, kr * 2, kr, accent2, 0.5f + 0.5f * hover, alpha);
                R.rounded(kx, y + 6 - kr, kr * 2, kr * 2, kr, R.alpha(0xFFFFFFFF, alpha));
                return;
            }
            default: break;
        }
        if (decor()) {
            Yozakura.slider(x, y, w, frac, hover, alpha);
            return;
        }
        if (Glass.on()) {
            R.rounded(x, y + 4, w, 4, rad(2f), R.alpha(0x99060B0D, alpha));
            R.rounded(x, y + 4, Math.max(4, w * frac), 4, rad(2f), R.alpha(accent, alpha));
            float kr = 4.5f + hover;
            float kx = x + w * frac - kr;
            R.rounded(kx, y + 6 - kr, kr * 2, kr * 2, kr, R.alpha(0xF2FFFFFF, alpha));
            Glass.rim(kx, y + 6 - kr, kr * 2, kr * 2, kr, 1f, alpha, 0.7f, 0xFFFFFF);
            return;
        }
        R.rounded(x, y + 4, w, 4, rad(2f), R.alpha(0xFF2C3A3F, alpha));
        R.rounded(x, y + 4, Math.max(4, w * frac), 4, rad(2f), R.alpha(accent, alpha));
        float r = 4.5f + hover;
        R.rounded(x + w * frac - r, y + 6 - r, r * 2, r * 2, r, R.alpha(0xFFFFFFFF, alpha));
    }

    /** Frame of the text boxes. */
    private static void boxFrame(float x, float y, float w, float h, boolean focused, float alpha) {
        switch (style()) {
            case BRUTAL:
                if (focused) R.rounded(x + 2, y + 2, w, h, rad(3f), R.alpha(accent, alpha));
                inkBox(x, y, w, h, rad(3f), 0xFFFFFFFF, 0f, focused ? 2f : 1.4f, alpha);
                return;
            case TERMINAL:
                R.rect(x, y, w, h, R.alpha(termFill(0xD0), alpha));
                if (focused) frame(x, y, w, h, 1f, R.alpha(accent, alpha));
                else R.rect(x, y + h - 1, w, 1, R.alpha(accentA(0x90), alpha));
                return;
            case AURORA:
                R.rounded(x, y, w, h, rad(5f), R.alpha(0xB005070C, alpha));
                if (focused) {
                    glow(x, y, w, h, rad(5f), accent2, 0.6f, alpha);
                    R.roundedOutline(x, y, w, h, rad(5f), 1f, R.alpha(accent2, alpha));
                } else {
                    R.roundedOutline(x, y, w, h, rad(5f), 1f, R.alpha(0x28FFFFFF, alpha));
                }
                return;
            default: break;
        }
        if (decor()) {
            Yozakura.textBox(x, y, w, h, focused, alpha);
            return;
        }
        if (Glass.on()) {
            R.rounded(x, y, w, h, rad(4f), R.alpha(0xCC04080A, alpha));
            if (focused) R.roundedOutline(x, y, w, h, rad(4f), 1f, R.alpha(accent, alpha));
            else Glass.rim(x, y, w, h, 4f, 1f, alpha, 0.38f, 0xFFFFFF);
            return;
        }
        R.rounded(x, y, w, h, rad(3f), R.alpha(0xFF070C0E, alpha));
        R.roundedOutline(x, y, w, h, rad(3f), 1f, R.alpha(focused ? accent : 0x50FFFFFF, alpha));
    }

    /** Placeholder text colour of the text boxes. */
    private static int hint(int darkA) {
        return light() ? (MUTED & 0xFFFFFF) | (darkA == 0x70 ? 0xFF000000 : 0xA0000000) : (darkA << 24) | 0xFFFFFF;
    }

    /** Space at the sides of the text in a box (more where its ends are round). */
    private static float pad() { return decor() ? 9f : 5f; }

    /** Text box whose "_" caret always sits at the end of the text (used by the settings screens). */
    public static void textBox(float x, float y, float w, float h, String text, String placeholder, boolean focused, float alpha) {
        boxFrame(x, y, w, h, focused, alpha);
        float ty = y + (h - 8) / 2f, pad = pad();
        if ((text == null || text.isEmpty()) && !focused) {
            R.text(trim(placeholder, w - pad * 2), x + pad, ty, R.alpha(hint(0x70), alpha));
            return;
        }
        String vis = text == null ? "" : text;
        while (R.width(vis) > w - pad * 2 - 4 && !vis.isEmpty()) vis = vis.substring(1);
        boolean blink = focused && (System.currentTimeMillis() / 500) % 2 == 0;
        R.text(vis + (blink ? "_" : ""), x + pad, ty, R.alpha(Ui.text, alpha));
    }

    /**
     * Same look as the box above, but the caret is a thin vertical bar drawn at {@code cursor}
     * (0..text.length()), so it can sit between characters. It also shows when the text is empty.
     */
    public static void textBox(float x, float y, float w, float h, String text, String placeholder,
                               boolean focused, int cursor, float alpha) {
        boxFrame(x, y, w, h, focused, alpha);
        float ty = y + (h - 8) / 2f, pad = pad();
        String t = text == null ? "" : text;
        if (t.isEmpty() && !focused) {
            R.text(trim(placeholder, w - pad * 2), x + pad, ty, R.alpha(hint(0x70), alpha));
            return;
        }
        cursor = Math.max(0, Math.min(cursor, t.length()));
        int start = viewStart(t, cursor, w);
        int end = t.length();
        while (end > cursor && R.width(t.substring(start, end)) > w - pad * 2 - 4) end--;
        if (t.isEmpty()) {
            // empty and focused: hint text stays visible next to the caret
            R.text(trim(placeholder, w - pad * 2 - 3), x + pad + 3, ty, R.alpha(hint(0x50), alpha));
        } else {
            R.text(t.substring(start, end), x + pad, ty, R.alpha(Ui.text, alpha));
        }
        if (focused && (System.currentTimeMillis() / 500) % 2 == 0) {
            float cx = x + pad + R.width(t.substring(start, cursor));
            R.rect(cx, ty - 1, 1, 10, R.alpha(accent, alpha));
        }
    }

    /** Clicked x position -> index in the text (for placing the caret with the mouse). */
    public static int cursorFromX(String text, float boxX, float boxW, int cursor, float mx) {
        String t = text == null ? "" : text;
        cursor = Math.max(0, Math.min(cursor, t.length()));
        int start = viewStart(t, cursor, boxW);
        float rel = mx - (boxX + pad());
        int best = start;
        float bestDist = Float.MAX_VALUE;
        for (int i = start; i <= t.length(); i++) {
            float d = Math.abs(R.width(t.substring(start, i)) - rel);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    /** First visible character, chosen so that the caret stays inside the box. */
    private static int viewStart(String t, int cursor, float w) {
        int start = 0;
        while (start < cursor && R.width(t.substring(start, cursor)) > w - pad() * 2 - 4) start++;
        return start;
    }

    public static void panel(float x, float y, float w, float h, float alpha) {
        panel(x, y, w, h, 0f, 0f, alpha);
    }

    /** The panel of a menu with its column at the side ({@code sideX}, {@code sideW} wide; 0 = it has none). */
    public static void panel(float x, float y, float w, float h, float sideX, float sideW, float alpha) {
        if (decor()) {
            Yozakura.panel(x, y, w, h, sideX, sideW, alpha);
            return;
        }
        ground(x, y, w, h, alpha);
        if (sideW > 0) sidebar(sideX, y, sideW, h, alpha);
    }

    /** A small window over a menu; what is behind it does not show through. */
    static void window(float x, float y, float w, float h, float alpha) {
        if (decor()) {
            Yozakura.window(x, y, w, h, alpha);
            return;
        }
        solid(x, y, w, h, Glass.on() ? 12f : 7f, alpha);
        ground(x, y, w, h, alpha);
    }

    /** Solid ground for something that lies over a menu. */
    static void solid(float x, float y, float w, float h, float r, float alpha) {
        int c = light() ? FLAT_BG : Glass.on() ? 0xFF10181B : panelShade(0f, 0xFF);
        R.rounded(x, y, w, h, rad(r), R.alpha(0xFF000000 | c, alpha));
    }

    /** Dims a whole menu while a window is open over it. */
    static void veil(float x, float y, float w, float h, float alpha) {
        int c = R.alpha(0x70000000, alpha);
        if (decor()) R.rect(0, 0, vw + 1, vh + 1, c);   // clouds and branches reach past the menu
        else R.rounded(x, y, w, h, rad(Glass.on() ? 12f : 7f), c);
    }

    private static void ground(float x, float y, float w, float h, float alpha) {
        switch (style()) {
            case BRUTAL:
                // cream paper, thick ink outline, big hard shadow
                // never fully see-through: this style keeps its text dark, which needs the cream behind it
                inkBox(x, y, w, h, rad(6f), FLAT_BG, 5f, 2f, alpha, Math.max(0.55f, opacity()));
                return;
            case TERMINAL:
                R.rect(x, y, w, h, R.alpha(termFill(0xF2), alpha));
                scanlines(x, y, w, h, alpha);
                frame(x, y, w, h, 1f, R.alpha(accentA(0x90), alpha));
                frame(x + 3, y + 3, w - 6, h - 6, 1f, R.alpha(accentA(0x22), alpha));
                brackets(x - 2, y - 2, w + 4, h + 4, 12f, 2f, R.alpha(accent, alpha));
                return;
            case AURORA: {
                float r = rad(12f);
                glow(x, y, w, h, r, accent, 1f, alpha);
                R.rounded(x, y, w, h, r, R.alpha(panelShade(-0.1f, 0xEE), alpha));
                // the aurora: a soft band of the two colours across the top, fading down
                float inset = Math.max(2f, r * 0.6f), bandH = Math.min(h * 0.45f, 120f);
                gradient(x + inset, y + 1, w - inset * 2, bandH,
                        R.alpha((0x30 << 24) | (accent & 0xFFFFFF), alpha), R.alpha((0x30 << 24) | (accent2 & 0xFFFFFF), alpha), 0, 0);
                R.roundedOutline(x, y, w, h, r, 1.2f, R.alpha(R.lerpColor(accent, accent2, 0.5f) & 0x90FFFFFF, alpha));
                shimmer(x + r, y, w - r * 2, alpha);
                return;
            }
            default: break;
        }
        if (Glass.on()) {
            Glass.shadow(x, y, w, h, rad(12f), alpha);
            Glass.surface(x, y, w, h, rad(12f), alpha, 0f, 0f, 1f);
            return;
        }
        R.rounded(x - 1, y - 1, w + 2, h + 2, rad(8f), R.alpha(0x60000000, alpha));
        R.rounded(x, y, w, h, rad(7f), R.alpha(panelShade(0f, 0xF0), alpha));
        R.roundedOutline(x, y, w, h, rad(7f), 1.2f, R.alpha(accentA(0x50), alpha));
    }

    /** Dark veil behind a whole menu (lighter when the picture behind is blurred). */
    public static void backdrop(float w, float h, float alpha) {
        switch (style()) {
            case BRUTAL:
                R.rect(0, 0, w, h, R.alpha(backdropAlpha(0x90) << 24, alpha));
                return;
            case TERMINAL:
                R.rect(0, 0, w, h, R.alpha(backdropAlpha(0xC0) << 24, alpha));
                return;
            case AURORA:
                R.rect(0, 0, w, h, R.alpha(backdropAlpha(0xA0) << 24, alpha));
                gradient(0, h * 0.35f, w, h * 0.65f, 0, 0,
                        R.alpha((0x34 << 24) | (accent & 0xFFFFFF), alpha), R.alpha((0x34 << 24) | (accent2 & 0xFFFFFF), alpha));
                return;
            default: break;
        }
        if (Glass.on()) Glass.backdrop(w, h, alpha);
        else R.rect(0, 0, w, h, R.alpha(backdropAlpha(0xA0) << 24, alpha));
    }

    /** Veil strength from "後ろの画面の暗さ" (60% = the original look). */
    public static int backdropAlpha(int original) {
        return Math.max(0, Math.min(255, Math.round(original * dev.fzkc.fzhud.Modules.uiBackdrop.get() / 60f)));
    }

    /** The column of the two-column menus. */
    private static void sidebar(float x, float y, float w, float h, float alpha) {
        switch (style()) {
            case BRUTAL:
                R.rounded(x, y, w, h, rad(6f), R.alpha(FLAT_SIDE, alpha * innerOpacity()));
                R.roundedOutline(x, y, w, h, rad(6f), 2f, R.alpha(INK, alpha));
                return;
            case TERMINAL:
                R.rect(x, y, w, h, R.alpha(0x70000000, alpha));
                frame(x, y, w, h, 1f, R.alpha(accentA(0x50), alpha));
                return;
            case AURORA:
                R.rounded(x, y, w, h, rad(12f), R.alpha(panelShade(-0.35f, 0xB0), alpha));
                R.roundedOutline(x, y, w, h, rad(12f), 1f, R.alpha(0x1CFFFFFF, alpha));
                return;
            default: break;
        }
        if (Glass.on()) R.rounded(x, y, w, h, rad(12f), R.alpha((int) (0x58 * opacity()) << 24, alpha));
        else R.rounded(x, y, w, h, rad(7f), R.alpha(panelShade(-0.25f, 0xF0), alpha));
    }

    /**
     * A row / card. accentT = 0..1 how "on" it is (also tints the edge); pass a negative value for a plain row
     * (no accent, and no outline in the classic look).
     */
    public static void card(float x, float y, float w, float h, float hover, float accentT, float alpha) {
        float at = Math.max(0f, accentT);
        switch (style()) {
            case BRUTAL: {
                // the hard shadow shrinks under the mouse (the card is "pressed"); "on" cards get a tint of the accent
                float off = accentT < 0f ? 0f : 3f - 2f * hover;
                int fill = R.lerpColor(FLAT_CARD, accent, at * 0.10f);
                if (accentT < 0f) fill = R.lerpColor(fill, 0xFFFFF6DA, hover);
                inkBox(x, y, w, h, rad(4f), fill, off, accentT < 0f ? 1f : 1.5f, alpha, innerOpacity());
                if (at > 0.01f && accentT >= 0f) R.rect(x + 1.5f, y + 3, 3, h - 6, R.alpha(accent, alpha * at));
                return;
            }
            case TERMINAL: {
                R.rect(x, y, w, h, R.alpha(accentA(0x07 + (int) (0x16 * hover)), alpha));
                if (accentT >= 0f) {
                    frame(x, y, w, h, 1f, R.alpha(accentA(0x2A + (int) (0x80 * Math.max(hover, at * 0.6f))), alpha));
                    if (hover > 0.05f) brackets(x - 1, y - 1, w + 2, h + 2, 5f, 1f, R.alpha(accentA((int) (0xFF * hover)), alpha));
                    if (at > 0.01f) R.rect(x, y, 2, h, R.alpha(accent, alpha * at));
                }
                return;
            }
            case AURORA: {
                float r = rad(Math.min(8f, h / 2f));
                if (at > 0.01f && accentT >= 0f) glow(x, y, w, h, r, accent2, at * 0.45f, alpha);
                R.rounded(x, y, w, h, r, R.alpha(R.lerpColor(panelShade(0.05f, 0xD0), panelShade(0.11f, 0xD0), hover), alpha));
                if (accentT >= 0f) R.roundedOutline(x, y, w, h, r, 1f, R.alpha(R.lerpColor(0x1EFFFFFF, accent2, Math.max(hover, at * 0.55f)), alpha));
                return;
            }
            default: break;
        }
        if (decor()) {
            Yozakura.card(x, y, w, h, hover, accentT, alpha);
            return;
        }
        if (Glass.on()) {
            Glass.surface(x, y, w, h, rad(Math.min(8f, h / 2f)), alpha, hover * 0.8f, Math.max(hover * 0.12f, at * 0.12f), 0.5f);
            return;
        }
        if (accentT < 0f) {
            R.rounded(x, y, w, h, rad(4f), R.alpha(R.lerpColor(panelShade(0.04f, 0xFF), panelShade(0.09f, 0xFF), hover), alpha));
            return;
        }
        R.rounded(x, y, w, h, rad(5f), R.alpha(R.lerpColor(panelShade(0.04f, 0xFF), panelShade(0.09f, 0xFF), hover), alpha));
        R.roundedOutline(x, y, w, h, rad(5f), 1f, R.alpha(R.lerpColor(0x28FFFFFF, accentA(0x90), Math.max(hover, accentT * 0.6f)), alpha));
    }

    // ------------------------------------------------------------------ parts of the lists and pages

    /** A row of the category list: {@code t} (0..1) = how lit, the chosen one with a mark (at its left, or under a tab along the top). */
    public static void category(float x, float y, float w, float h, float t, boolean chosen, boolean tab, float alpha) {
        if (decor()) {
            Yozakura.category(x, y, w, h, t, chosen, tab, alpha);
            return;
        }
        R.rounded(x, y, w, h, rad(4f), R.alpha(R.lerpColor(0x00000000, accentA(0x30), t), alpha));
        if (!chosen) return;
        if (tab) R.rounded(x + 6, y + h - 3, w - 12, 2, 1f, R.alpha(accent, alpha));
        else R.rounded(x, y + (h - 14) / 2f, 3, 14, 1.5f, R.alpha(accent, alpha));
    }

    /** A row of the module list beside a settings page (nothing for a row that is neither chosen nor under the mouse). */
    public static void listRow(float x, float y, float w, float h, boolean chosen, boolean over, float alpha) {
        if (!chosen && !over) return;
        if (decor()) Yozakura.listRow(x, y, w, h, chosen, alpha);
        else R.rounded(x, y, w, h, 3f, R.alpha(chosen ? accentA(0x35) : 0x18FFFFFF, alpha));
    }

    /** The mark on a card that is switched on ({@code t} = 0..1), {@code inset} px away from its top and bottom. */
    public static void onMark(float x, float y, float w, float h, float inset, float t, float alpha) {
        if (decor()) return;   // the card itself shows it
        if (t > 0.01f) R.rounded(x + 1, y + inset, 2.5f, h - inset * 2, 1.2f, R.alpha(accent, alpha * t));
    }

    /** The line under a menu's title. */
    public static void divider(float x, float y, float w, float alpha) {
        if (decor()) Yozakura.divider(x, y + 0.5f, w, alpha);
        else R.rect(x, y, w, 1, R.alpha(LINE, alpha));
    }

    /** The line that goes on after a section's title. */
    public static void sectionLine(float x, float y, float w, int argb, float alpha) {
        if (decor()) Yozakura.sectionLine(x, y + 0.5f, w, alpha);
        else if (w > 0) R.rect(x, y, w, 1, R.alpha(argb, alpha));
    }

    /** One of the page tabs of a module with many settings. */
    public static void pageTab(float x, float y, float w, float h, float hover, boolean chosen, float alpha) {
        if (decor()) {
            Yozakura.pageTab(x, y, w, h, hover, chosen, alpha);
            return;
        }
        R.rounded(x, y, w, h, 4f, R.alpha(chosen ? accentA(0x40) : (hover > 0.01f ? 0x22FFFFFF : 0x10FFFFFF), alpha));
        if (chosen) R.rect(x + 4, y + h - 1, w - 8, 1, R.alpha(accent, alpha));
    }

    /** The dark box behind a slider's number. */
    public static void valueBox(float x, float y, float w, float h, float alpha) {
        R.rounded(x, y, w, h, decor() ? rad(8f) : 3f, R.alpha(0xFF0A1114, alpha));
    }

    /** The handle of a scroll bar, 3 px wide. */
    public static void scrollBar(float x, float y, float h, float alpha) {
        R.rounded(x, y, 3, h, 1.5f, R.alpha(light() ? 0x50000000 : 0x70FFFFFF, alpha));
    }

    /** The option that is chosen among several: a tile, or a part of a row of options. */
    public static void chosen(float x, float y, float w, float h, float r, float line, float alpha) {
        if (decor()) {
            Yozakura.chosen(x, y, w, h, alpha);
            return;
        }
        R.rounded(x, y, w, h, rad(r), R.alpha(accentA(0x55), alpha));
        R.roundedOutline(x, y, w, h, rad(r), line, R.alpha(accent, alpha));
    }

    /** A tab of a menu with a few pages (cosmetics). */
    public static void tab(float x, float y, float w, float h, float hover, boolean chosen, float alpha) {
        if (decor()) {
            Yozakura.pageTab(x, y, w, h, hover, chosen, alpha);
            return;
        }
        R.rounded(x, y, w, h, rad(5f), R.alpha(chosen ? accentA(0x50) : R.lerpColor(0x18FFFFFF, 0x30FFFFFF, hover), alpha));
        if (chosen) R.roundedOutline(x, y, w, h, rad(5f), 1f, R.alpha(accent, alpha));
    }

    /** A tile with a picture on it (cosmetics). */
    public static void tile(float x, float y, float w, float h, float hover, boolean chosen, float alpha) {
        if (decor()) {
            Yozakura.tile(x, y, w, h, hover, chosen, alpha);
            return;
        }
        R.rounded(x, y, w, h, rad(6f), R.alpha(chosen ? accentA(0x40) : R.lerpColor(0x22FFFFFF, 0x38FFFFFF, hover), alpha));
        if (chosen) R.roundedOutline(x, y, w, h, rad(6f), 1.2f, R.alpha(accent, alpha));
    }

    /** The light style's small plate under the corner logo. */
    static void plate(float x, float y, float w, float h, float alpha) {
        inkBox(x, y, w, h, rad(4f), 0xFFFFFFFF, 2f, 1.5f, alpha);
    }

    /** Big buttons (a menu's main choices). */
    public static void bigCard(float x, float y, float w, float h, float hover, float alpha) {
        switch (style()) {
            case BRUTAL:
                inkBox(x, y, w, h, rad(6f), R.lerpColor(FLAT_CARD, 0xFFFFF1C9, hover), 4f - 2f * hover, 2f, alpha, innerOpacity());
                return;
            case TERMINAL:
                R.rect(x, y, w, h, R.alpha(termFill(0xE0), alpha));
                if (hover > 0.01f) R.rect(x, y, w, h, R.alpha(accentA((int) (0x30 * hover)), alpha));
                frame(x, y, w, h, 1f, R.alpha(accentA(0x80 + (int) (0x7F * hover)), alpha));
                brackets(x - 2, y - 2, w + 4, h + 4, 8f, 2f, R.alpha(accent, alpha));
                return;
            case AURORA: {
                float r = rad(14f);
                glow(x, y, w, h, r, accent2, 0.5f + 0.5f * hover, alpha);
                R.rounded(x, y, w, h, r, R.alpha(R.lerpColor(panelShade(0.05f, 0xF0), panelShade(0.12f, 0xF0), hover), alpha));
                R.roundedOutline(x, y, w, h, r, 1.2f, R.alpha(R.lerpColor(accent, accent2, 0.5f + 0.5f * hover), alpha));
                return;
            }
            default: break;
        }
        if (Glass.on()) {
            Glass.surface(x, y, w, h, rad(14f), alpha, hover, hover * 0.30f, 1f);
            return;
        }
        R.rounded(x, y, w, h, rad(6f), R.alpha(R.lerpColor(panelShade(0.04f, 0xF0), panelShade(0.10f, 0xF0), hover), alpha));
        R.roundedOutline(x, y, w, h, rad(6f), 1.2f, R.alpha(R.lerpColor(accentA(0x70), accent, hover), alpha));
    }

    /** Four-corner gradient quad (colours: top-left, top-right, bottom-left, bottom-right). */
    public static void gradient(float x, float y, float w, float h, int tl, int tr, int bl, int br) {
        GlStateManager.enableBlend();
        GlStateManager.disableTexture2D();
        GlStateManager.disableAlpha();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.shadeModel(GL11.GL_SMOOTH);
        GL11.glBegin(GL11.GL_QUADS);
        color(tl); GL11.glVertex2f(x, y);
        color(bl); GL11.glVertex2f(x, y + h);
        color(br); GL11.glVertex2f(x + w, y + h);
        color(tr); GL11.glVertex2f(x + w, y);
        GL11.glEnd();
        GlStateManager.shadeModel(GL11.GL_FLAT);
        GlStateManager.enableTexture2D();
        GlStateManager.enableAlpha();
        GlStateManager.resetColor(); // the colour was set directly; make GlStateManager re-send the next one
        GlStateManager.color(1f, 1f, 1f, 1f);
    }

    private static void color(int argb) {
        GL11.glColor4f(((argb >> 16) & 0xFF) / 255f, ((argb >> 8) & 0xFF) / 255f, (argb & 0xFF) / 255f, ((argb >>> 24) & 0xFF) / 255f);
    }

    private static final net.minecraft.util.ResourceLocation TITLE =
            new net.minecraft.util.ResourceLocation("fzclient", "textures/title.png"); // 512x191, white script

    /** The script "FzClient" title (same as the title screen), tinted. x,y = top-left. */
    public static void title(float x, float y, float w, int argb) {
        int c = R.solid(argb);
        float h = w * 191f / 512f;
        net.minecraft.client.Minecraft.getMinecraft().getTextureManager().bindTexture(TITLE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GlStateManager.enableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.disableAlpha();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.color(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f, ((argb >>> 24) & 0xFF) / 255f);
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, 0);
        GlStateManager.scale(w / 256f, h / 256f, 1f);
        net.minecraft.client.gui.Gui.drawModalRectWithCustomSizedTexture(0, 0, 0, 0, 256, 256, 256, 256);
        GlStateManager.popMatrix();
        GlStateManager.enableAlpha();
        GlStateManager.color(1f, 1f, 1f, 1f);
    }

    /** Width of the language switch: fits the longer of its two labels (same width in both languages). */
    public static float langW() {
        return Math.max(52f, Math.max(R.width("English"), R.width("日本語")) + 18f);
    }

    /** Small "日本語 / English" switch. Returns nothing; call langClick() on click. */
    public static void langButton(float x, float y, float hover, float alpha) {
        button(x, y, langW(), 20, dev.fzkc.fzhud.util.Lang.english() ? "English" : "日本語", hover, alpha);
    }

    /** A trimmed text and what it was trimmed for. */
    private static final class Trimmed {
        float maxW;
        boolean english;
        String out;
    }

    /** Trimming measures the text again for every character removed, so results are remembered per text. */
    private static final java.util.HashMap<String, Trimmed> TRIMS = new java.util.HashMap<>();
    private static int trimsWidthGen = Integer.MIN_VALUE;

    public static String trim(String s, float maxW) {
        if (s == null) return trimNow(null, maxW);
        boolean english = dev.fzkc.fzhud.util.Lang.english();
        R.measure(""); // lets the width memory refresh itself first if it is due
        if (trimsWidthGen != R.widthGen || TRIMS.size() > 1024) {
            TRIMS.clear();
            trimsWidthGen = R.widthGen;
        }
        Trimmed t = TRIMS.get(s);
        if (t == null) {
            t = new Trimmed();
            TRIMS.put(s, t);
        } else if (t.out != null && t.maxW == maxW && t.english == english) {
            return t.out;
        }
        t.maxW = maxW;
        t.english = english;
        t.out = trimNow(s, maxW);
        return t.out;
    }

    private static String trimNow(String s, float maxW) {
        s = dev.fzkc.fzhud.util.Lang.t(s);
        if (R.width(s) <= maxW) return s;
        while (!s.isEmpty() && R.width(s + "…") > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    private static int sfW = -1, sfH, sfSetting, sfValue = 1;
    private static boolean sfUnicode;

    /**
     * The GUI scale factor (what ScaledResolution works out), remembered until the window size or the GUI scale
     * setting changes: clipping asks for it many times per frame.
     */
    public static int scaleFactor() {
        Minecraft mc = Minecraft.getMinecraft();
        boolean uni = mc.isUnicode();
        if (mc.displayWidth != sfW || mc.displayHeight != sfH || mc.gameSettings.guiScale != sfSetting || uni != sfUnicode) {
            sfW = mc.displayWidth;
            sfH = mc.displayHeight;
            sfSetting = mc.gameSettings.guiScale;
            sfUnicode = uni;
            sfValue = new ScaledResolution(mc).getScaleFactor();
        }
        return sfValue;
    }

    public static void scissor(float x, float y, float w, float h) {
        Minecraft mc = Minecraft.getMinecraft();
        float f = scaleFactor() * k;
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor((int) (x * f), (int) (mc.displayHeight - (y + h) * f), (int) Math.max(0, w * f), (int) Math.max(0, h * f));
    }

    public static void endScissor() {
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }
}
