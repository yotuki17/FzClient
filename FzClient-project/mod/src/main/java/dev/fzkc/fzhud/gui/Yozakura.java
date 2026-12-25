package dev.fzkc.fzhud.gui;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.render.Ornaments;
import dev.fzkc.fzhud.render.R;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.LongHashMap;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The "夜桜" decoration of the liquid glass style ("リキッドグラスの飾り"): a night sky with the moon, cherry branches and
 * falling petals around the menus, and panels, cards and marks with the stepped, round-ended outline of painted cloud
 * bands. Only {@link Ui} calls it, so the screens draw the same parts as in every other style.
 * <p>
 * Shapes are worked out once per size, and what looks the same from frame to frame is kept on the graphics card (see
 * {@link #open}): an open menu costs a few calls per frame.
 */
final class Yozakura {
    private Yozakura() {}

    // ------------------------------------------------------------------ colours

    private static int accent, moon, haze;
    /** What every kept drawing depends on, and since when that has not changed. */
    private static long look, lookSince;

    /** Works the colours out of the menu's accent; every part calls it first (cheap while nothing has changed). */
    private static void colours() {
        if (Ui.accent != accent) {
            accent = Ui.accent;
            moon = R.lerpColor(accent, 0xFFFFFFFF, 0.82f);
            haze = R.lerpColor(accent, 0xFFFFFFFF, 0.3f);
            Ornaments.shade = R.lerpColor(0xFF0A1116, accent, 0.10f);
            Ornaments.bloom = R.lerpColor(accent, 0xFFFFFFFF, 0.80f);
            Ornaments.heart = R.lerpColor(0xFFFF6FC4, 0xFFFFFFFF, 0.12f);
        }
        long l = mix(mix(mix(mix(7, accent), Ui.panelRgb()), Ui.opacity()), Modules.glassTint.get());
        l = mix(l, Glass.blurActive() ? 1 : 0);
        if (l != look) {
            look = l;
            lookSince = System.currentTimeMillis();
        }
    }

    private static long mix(long h, int v) {
        h = (h ^ v) * 0x100000001B3L;
        return h ^ h >>> 29;
    }

    private static long mix(long h, float v) { return mix(h, Float.floatToIntBits(v)); }

    private static long mix(long h, double v) { return mix(h, (float) v); }

    private static int rgba(int rgb, float a) {
        return Math.max(0, Math.min(255, (int) (a * 255f))) << 24 | rgb & 0xFFFFFF;
    }

    // ------------------------------------------------------------------ drawings kept on the graphics card

    private static LongHashMap kept = new LongHashMap();
    private static final List<Integer> LISTS = new ArrayList<Integer>();
    private static int recording;

    /**
     * Begins a drawing made of quads; false = it was already on the graphics card and is drawn, nothing more to do.
     * Otherwise the caller draws its quads and calls {@link #close}. {@code key} = everything the picture depends on;
     * {@code steady} = it will look the same in the next frames too (not while something moves or fades).
     */
    private static boolean open(long key, boolean steady) {
        Glass.begin();
        GlStateManager.disableCull();
        // colours that flow or are being picked right now are not worth keeping
        if (steady && System.currentTimeMillis() - lookSince > 400) {
            key = mix(key, (int) look) ^ look;
            Integer list = (Integer) kept.getValueByKey(key);
            if (list != null) {
                GL11.glCallList(list);
                shut();
                return false;
            }
            if (LISTS.size() >= 160) {   // sizes and colours were tried out: start again with what is needed now
                for (int l : LISTS) GL11.glDeleteLists(l, 1);
                LISTS.clear();
                kept = new LongHashMap();
            }
            recording = GL11.glGenLists(1);
            LISTS.add(recording);
            kept.add(key, recording);
            GL11.glNewList(recording, GL11.GL_COMPILE);
        }
        GL11.glBegin(GL11.GL_QUADS);
        return true;
    }

    private static void close() {
        GL11.glEnd();
        if (recording != 0) {
            GL11.glEndList();
            GL11.glCallList(recording);
            recording = 0;
        }
        shut();
    }

    private static void shut() {
        GlStateManager.enableCull();
        Glass.end();
    }

    // ------------------------------------------------------------------ glass

    /**
     * One piece of glass (inside {@link #open}): {@code base} = how solid its dark ground is, {@code body} = how much of
     * the white light and of the accent ({@code tint}) lies in it, {@code rim} and {@code thick} = its edge. The light
     * falls off from gy over the height gh.
     */
    private static void glass(Outline o, float gy, float gh, float alpha, float base, float body, float lift, float tint, float rim, float thick) {
        float op = Ui.opacity(), t = Modules.glassTint.get() / 100f;
        int ground = rgba(Ui.panelRgb(), Math.min(1f, (Glass.blurActive() ? 0x6A : 0xB4) / 255f * alpha * op * base));
        if (base > 0f) Glass.bands(o, gy, gh, ground, ground, ground, false);
        // "ガラスの明るさ" above its middle also lights the parts that are plain dark glass
        body = Math.max(body, 0.5f * Math.max(0f, t * 2f - 1f));
        float k = alpha * body * (0.35f + 0.65f * op);
        if (k > 0.004f) {
            Glass.bands(o, gy, gh, Glass.white((0.11f + 0.12f * t + 0.10f * lift) * k), Glass.white((0.035f + 0.05f * t + 0.05f * lift) * k),
                    Glass.white((0.075f + 0.08f * t + 0.06f * lift) * k), false);
            if (tint > 0.01f) Glass.bands(o, gy, gh, Glass.cyan(0.50f * tint * k), Glass.cyan(0.32f * tint * k), Glass.cyan(0.42f * tint * k), false);
            float sheen = Math.min(gh * 0.5f, 40f);
            if (sheen > 4f) Glass.bands(o, gy, sheen, Glass.white(0.20f * (0.5f + t) * k), Glass.white(0.05f * k), 0xFFFFFF, true);
        }
        rim(o.edge(), alpha * rim, thick, tint);
    }

    /** The bright edge, whiter the less a piece is coloured. */
    private static void rim(float[] edge, float strength, float thick, float tint) {
        int rgb = R.lerpColor(0xFFFFFFFF, R.lerpColor(accent, 0xFFFFFFFF, 0.3f), Math.min(1f, tint));
        Glass.edgeQuads(edge, 0f, 0f, strength, -thick, strength, rgb, true);
        Glass.edgeQuads(edge, 0f, 1f, 0f, 0f, strength * 0.45f, rgb, true);
    }

    // ------------------------------------------------------------------ the outline of a small part, by its size

    private static final int PLAIN = 1, NOTCH = 2, SPLIT = 3, RULE = 4, LOOSE = 5;
    private static LongHashMap outlines = new LongHashMap();

    /**
     * The outline of a part that stands at 0, 0: a rounded rectangle; a card with a step at its upper right ({@code a} =
     * how long); two half bars, the upper one ending {@code a} before the right side, the lower one beginning {@code b}
     * after the left; or a line under a title that begins as a bar ({@code a} = how long).
     */
    private static Outline outline(int kind, float w, float h, float r, float a, float b) {
        long key = mix(mix(mix(mix(mix(mix(1, kind), w), h), r), a), b);
        Outline o = (Outline) outlines.getValueByKey(key);
        if (o != null) return o;
        switch (kind) {
            case NOTCH:
                o = Outline.poly(r, 0, 0, 0, w - a, 0, r / 2f, w - a, 6, r / 2f, w, 6, 0, w, h, 0, 0, h, 0);
                break;
            case SPLIT:
                o = Outline.poly(r, 0, 0, 0, w - a, 0, 0, w - a, h / 2f, 0, w, h / 2f, 0, w, h, 0, b, h, 0, b, h / 2f, 0, 0, h / 2f, 0);
                break;
            case RULE:
                // 0 = the top of the bar; the thin line goes on at its foot
                o = Outline.poly(r, 0, 0, 0, a, 0, 0, a, h, 0, w, h, 0, w, h + 0.9f, 0, b, h + 0.9f, 0, b, h, 0, 0, h, 0);
                break;
            case LOOSE:
                o = loose(w, h, r);
                break;
            default:
                o = Outline.rounded(0, 0, w, h, r);
        }
        if (outlines.getNumHashElements() > 300) outlines = new LongHashMap();
        outlines.add(key, o);
        return o;
    }

    /** A part in glass with its upper left corner at x, y; see {@link #outline} and {@link #glass}. */
    private static void piece(int kind, float x, float y, float w, float h, float r, float a, float b,
                              float alpha, boolean steady, float base, float body, float lift, float tint, float rim) {
        if (w <= 1f || h <= 1f || alpha <= 0.003f) return;
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, 0f);
        long key = mix(mix(mix(mix(mix(mix(mix(mix(mix(mix(mix(2, kind), w), h), r), a), b), base), body), lift), tint), rim);
        if (open(key, steady && alpha > 0.999f)) {
            try {
                glass(outline(kind, w, h, r, a, b), 0, h, alpha, base, body, lift, tint, rim, 1f);
            } finally {
                close();
            }
        }
        GlStateManager.popMatrix();
    }

    private static boolean still(float hover) { return hover == 0f || hover == 1f; }

    // ------------------------------------------------------------------ ornaments on the parts

    /** A blossom, its middle at x, y (scale 1 = 8 px to the tips of its petals). */
    private static void flower(float x, float y, float scale, float alpha) {
        art("flower", x, y, scale / 0.6f, alpha);   // the sheet has it at 0.6 of that size
    }

    /** A twig with a blossom near its right end, which is at x, y. */
    private static void sprig(float x, float y, float scale, float alpha) {
        art("sprig", x, y, scale / 0.95f, alpha);
    }

    private static void art(String name, float x, float y, float scale, float alpha) {
        float f = alpha * Ornaments.fade();
        if (f <= 0.01f) return;
        Ornaments.begin();
        Ornaments.art(name).draw(x, y, scale, f);
        Ornaments.end();
    }

    /** The knob of switches and sliders: a small full moon; {@code lit} = how bright it shines. */
    private static void knob(float x, float y, float r, float lit, float alpha) {
        float f = Ornaments.fade();
        if (f < 1f) R.rounded(x - r, y - r, r * 2, r * 2, r, R.alpha(moon, alpha * (1f - f) * (0.7f + 0.3f * lit)));
        if (f <= 0f) return;
        float s = r / 5f;
        Ornaments.begin();
        Ornaments.draw(Ornaments.get("glow"), x, y, s * 2f, 0f, false, false, R.alpha(moon, 0.5f * lit * alpha * f));
        Ornaments.draw(Ornaments.get("knob_shade"), x, y, s, 0f, false, false, R.alpha(Ornaments.shade, alpha * f));
        Ornaments.draw(Ornaments.get("knob_bloom"), x, y, s, 0f, false, false, R.alpha(moon, (0.66f + 0.34f * lit) * alpha * f));
        Ornaments.end();
    }

    // ------------------------------------------------------------------ the parts of the menus

    static void button(float x, float y, float w, float h, float hover, float alpha) {
        colours();
        piece(PLAIN, x, y, w, h, Ui.rad(Math.min(h / 2f, 9f)), 0, 0, alpha, still(hover), 1f, 0.6f * hover, hover, 0.5f * hover, 1f);
    }

    static void primary(float x, float y, float w, float h, float hover, float alpha) {
        colours();
        piece(SPLIT, x - 2, y, w + 4, h, Ui.rad(h / 4f), 9, 9, alpha, still(hover), 1f, 1f, 0.4f + 0.5f * hover, 0.9f + 0.1f * hover, 1f);
        flower(x + w - 1, y + 4.6f, 0.56f, alpha);
    }

    static void toggle(float x, float y, float t, float alpha) {
        colours();
        piece(PLAIN, x, y, 24, 12, 6, 0, 0, alpha, still(t), 1f, t, 0f, 0.9f * t, 0.7f);
        knob(x + 6 + 12 * t, y + 6, 4.1f, t, alpha);
    }

    static void slider(float x, float y, float w, float frac, float hover, float alpha) {
        colours();
        R.rounded(x, y + 4, w, 4, 2f, R.alpha(0x99060B0D, alpha));
        R.roundedOutline(x, y + 4, w, 4, 2f, 0.5f, R.alpha(0x4CFFFFFF, alpha));
        if (w * frac > 1f) R.rounded(x, y + 4, Math.max(4, w * frac), 4, 2f, R.alpha(accent, alpha));
        knob(x + w * frac, y + 6, 4.8f + 0.7f * hover, 1f, alpha);
    }

    static void textBox(float x, float y, float w, float h, boolean focused, float alpha) {
        float r = Ui.rad(Math.min(h / 2f, 10f));
        R.rounded(x, y, w, h, r, R.alpha(0xCC04080A, alpha));
        R.roundedOutline(x, y, w, h, r, 1f, R.alpha(focused ? Ui.accent : 0x60FFFFFF, alpha));
    }

    /** {@code on} = how much it is switched on, negative = a plain row. Only a card has the step and the sprig. */
    static void card(float x, float y, float w, float h, float hover, float on, float alpha) {
        colours();
        boolean card = on >= 0f && h >= 44f && w >= 84f;
        on = Math.max(0f, on);
        float body = 0.2f * on + 0.34f * hover, tint = Math.max(0.55f * on, 0.3f * hover), rim = 0.5f + 0.2f * on + 0.15f * hover;
        boolean steady = still(hover) && still(on);
        if (!card) {
            piece(PLAIN, x, y, w, h, Ui.rad(Math.min(9f, h / 2f)), 0, 0, alpha, steady, 1f, body, 0.6f * hover, tint, rim);
            return;
        }
        piece(NOTCH, x, y, w, h, Ui.rad(6f), Math.min(42f, w * 0.34f), 0, alpha, steady, 1f, body, 0.6f * hover, tint, rim);
        // a card that is switched on: a sprig grows into the step
        if (on > 0.01f) sprig(x + w - 11, y + 2.6f, 0.92f * (0.7f + 0.3f * on) * Math.min(1f, w / 124f), alpha * on);
    }

    /** {@code t} = how lit a category is; the chosen one is a cloud bar with a blossom, or like a page tab along the top. */
    static void category(float x, float y, float w, float h, float t, boolean chosen, boolean tab, float alpha) {
        if (!chosen) {
            if (t > 0.01f) R.rounded(x, y, w, h, Ui.rad(Math.min(8f, h / 2f)), R.alpha(Ui.accentA(0x34), t * alpha));
            return;
        }
        if (tab) {
            mark(x, y, w, h, alpha);
            return;
        }
        colours();
        piece(SPLIT, x - 2, y, w + 7, h, Ui.rad(h / 4f), 11, 9, alpha * t, true, 0.4f, 0.8f, 0f, 0.8f, 0.75f);
        flower(x + 1, y + h * 0.78f, 0.44f, alpha * t);
    }

    static void listRow(float x, float y, float w, float h, boolean chosen, float alpha) {
        R.rounded(x, y, w, h, Ui.rad(8f), R.alpha(chosen ? Ui.accentA(0x35) : 0x18FFFFFF, alpha));
    }

    /** The mark of the chosen page or tab: two half bars, 2 px wider than the tab itself. */
    private static void mark(float x, float y, float w, float h, float alpha) {
        colours();
        piece(SPLIT, x, y, w + 2, h, Ui.rad(h / 4f), 7, 5, alpha, true, 0.4f, 0.8f, 0f, 0.8f, 0.75f);
    }

    static void pageTab(float x, float y, float w, float h, float hover, boolean chosen, float alpha) {
        if (chosen) mark(x, y, w, h, alpha);
        else R.rounded(x, y, w, h, Ui.rad(Math.min(8f, h / 2f)), R.alpha(R.lerpColor(0x12FFFFFF, 0x2CFFFFFF, hover), alpha));
    }

    static void tile(float x, float y, float w, float h, float hover, boolean chosen, float alpha) {
        colours();
        piece(PLAIN, x, y, w, h, Ui.rad(8f), 0, 0, alpha, still(hover), 0.8f, chosen ? 0.6f : 0.35f * hover, 0.5f * hover, chosen ? 0.8f : 0.3f * hover,
                chosen ? 0.9f : 0.45f + 0.2f * hover);
    }

    /** The chosen one of several options: a small cloud bar in a row of them, a lit tile with a blossom in a window. */
    static void chosen(float x, float y, float w, float h, float alpha) {
        colours();
        if (h <= 18f) {
            piece(SPLIT, x, y, w, h, Ui.rad(h / 4f), 4, 4, alpha, true, 0.4f, 0.8f, 0f, 0.8f, 0.75f);
            return;
        }
        piece(PLAIN, x, y, w, h, Ui.rad(Math.min(9f, h / 2f)), 0, 0, alpha, true, 1f, 0.8f, 0.2f, 0.8f, 0.9f);
        flower(x + w - 4, y + 3, 0.5f, alpha);
    }

    /** The line under a menu's title (y = its middle): a bar that runs out into a thin line, a blossom where it does. */
    static void divider(float x, float y, float w, float alpha) {
        float bar = Math.min(120f, w * 0.3f);
        colours();
        rule(x, y - 2.6f, w, 2.2f, 1.1f, bar, bar * 0.45f, rgba(accent, 0.75f), rgba(R.lerpColor(accent, 0xFFFFFFFF, 0.4f), 0.45f), 0x29FFFFFF, alpha);
        flower(x + bar + 1, y - 0.3f, 0.42f, alpha);
    }

    /** The line after a section's title. */
    static void sectionLine(float x, float y, float w, float alpha) {
        if (w < 40f) {
            if (w > 0f) R.rect(x, y - 0.3f, w, 0.8f, R.alpha(Ui.accentA(0x40), alpha));
            return;
        }
        colours();
        rule(x, y - 2f, w, 1.7f, 0.8f, 34, 12, rgba(accent, 0.7f), rgba(accent, 0.5f), rgba(accent, 0.12f), alpha);
        flower(x + 35, y - 0.8f, 0.36f, alpha);
    }

    /**
     * A bar of the length {@code bar} and the height h, a thin line at its foot from {@code from} to the end; its colour
     * goes from c0 over cm (at 35 % of the way) to c1.
     */
    private static void rule(float x, float y, float w, float h, float r, float bar, float from, int c0, int cm, int c1, float alpha) {
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, 0f);
        if (open(mix(mix(mix(mix(3, w), h), bar), c1), alpha > 0.999f)) {
            try {
                across(outline(RULE, w, h, r, bar, from), 0, w, R.alpha(c0, alpha), R.alpha(cm, alpha), R.alpha(c1, alpha));
            } finally {
                close();
            }
        }
        GlStateManager.popMatrix();
    }

    /** The inside of an outline with colours from left (xa) over 35 % of the way to the right (xb; may also run leftwards). */
    private static void across(Outline o, float xa, float xb, int c0, int cm, int c1) {
        float xm = xa + (xb - xa) * 0.35f;
        float[] b = o.bands;
        for (int i = 0; i < b.length; i += 6) {
            float l0 = b[i + 2], r0 = b[i + 3], l1 = b[i + 4], r1 = b[i + 5];
            float m0 = Math.max(l0, Math.min(r0, xm)), m1 = Math.max(l1, Math.min(r1, xm));
            side(b[i], b[i + 1], l0, l1, m0, m1, xa, xb, c0, cm, c1);
            side(b[i], b[i + 1], m0, m1, r0, r1, xa, xb, c0, cm, c1);
        }
    }

    private static void side(float y0, float y1, float l0, float l1, float r0, float r1, float xa, float xb, int c0, int cm, int c1) {
        if (r0 - l0 + r1 - l1 < 0.01f) return;
        Glass.color(ramp(l0, xa, xb, c0, cm, c1));
        GL11.glVertex2f(l0, y0);
        Glass.color(ramp(l1, xa, xb, c0, cm, c1));
        GL11.glVertex2f(l1, y1);
        Glass.color(ramp(r1, xa, xb, c0, cm, c1));
        GL11.glVertex2f(r1, y1);
        Glass.color(ramp(r0, xa, xb, c0, cm, c1));
        GL11.glVertex2f(r0, y0);
    }

    private static int ramp(float x, float xa, float xb, int c0, int cm, int c1) {
        float f = Math.max(0f, Math.min(1f, (x - xa) / (xb - xa)));
        return f < 0.35f ? R.lerpColor(c0, cm, f / 0.35f) : R.lerpColor(cm, c1, (f - 0.35f) / 0.65f);
    }

    // ------------------------------------------------------------------ a window over a menu

    /** A small cloud: a rounded rectangle with one bar standing out on each side (w x h without them). */
    private static Outline loose(float w, float h, float r) {
        float l = Math.min(130f, w * 0.36f);
        return Outline.poly(r,
                14, -8, 0, 14 + l, -8, 0, 14 + l, 0, 0,                                        // on top, at the left
                w, 0, 9, w, 16, 0, w + 7, 16, 0, w + 7, 25, 0, w, 25, 0,                       // right
                w, h, 9, w - 14, h, 0, w - 14, h + 8, 0, w - 14 - l, h + 8, 0, w - 14 - l, h, 0,   // below, at the right
                0, h, 9, 0, h - 16, 0, -7, h - 16, 0, -7, h - 25, 0, 0, h - 25, 0,              // left
                0, 0, 9, 14, 0, 0);
    }

    /** The window of a setting: solid ground (the rows behind must not show through), then the glass. */
    static void window(float x, float y, float w, float h, float alpha) {
        colours();
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, 0f);
        if (open(mix(mix(4, w), h), alpha > 0.999f)) {
            try {
                Outline o = outline(LOOSE, w, h, 5.5f, 0, 0);
                float[] e = o.edge();
                shadow(o, e, alpha);
                Glass.flatQuads(o, 0f, rgba(R.lerpColor(0xFF10181B, 0xFF000000 | Ui.panelRgb(), 0.5f), alpha));
                glass(o, 0, h, alpha, 1f, 0f, 0f, 0f, 1f, 1f);
                line(o.inset(2.7f).edge(), 0.30f * alpha);
            } finally {
                close();
            }
        }
        GlStateManager.popMatrix();
        sprig(x + 6 + Math.min(130f, w * 0.36f), y - 6, 1f, alpha);
        flower(x + w - 18, y + h + 5, 0.6f, alpha);
    }

    private static void shadow(Outline o, float[] edge, float alpha) {
        for (int i = 3; i >= 1; i--) {
            float dy = i * 2.6f - 0.5f;
            Glass.flatQuads(o, dy, rgba(0, 0.086f * alpha));
            Glass.edgeQuads(edge, dy, 0f, 0.086f * alpha, i + 0.6f, 0f, 0, false);
        }
    }

    /** The second, thin line inside an edge. */
    private static void line(float[] edge, float strength) {
        Glass.edgeQuads(edge, 0f, 0.45f, 0f, 0f, strength, accent, false);
        Glass.edgeQuads(edge, 0f, 0f, strength, -0.45f, 0f, accent, false);
    }

    // ------------------------------------------------------------------ a whole menu

    /** The shape of a menu; everything here is worked out once. */
    private static final class Shape {
        long key;
        /** Lies mirrored, with the free corner for the logo at the lower left. */
        boolean mirror;
        /** Before mirroring: the sides of the contents, where the clouds below end, how long the banks and how big the branches are. */
        float x, y, r, b, q, bank, size, small;
        float sum;
        Outline panel, side;
        float[] edge, line, sideEdge;
        /** Pale clouds behind: outline, its tip and its end, strength. */
        final List<Object[]> far = new ArrayList<Object[]>();
        /** Gold dust: x, y, half size, turn, strength, second colour (0 / 1). */
        float[] dust;

        /** A place given for the unmirrored menu. */
        float at(float v) { return mirror ? sum - v : v; }
    }

    private static final Shape[] SHAPES = new Shape[4];
    private static int nextShape;

    /** Bars from the top down as y0, y1, left, right: their right ends going down, then (up) their left ends going up. */
    private static void down(List<Float> p, float[][] rows) {
        for (float[] b : rows) add(p, b[3], b[0], b[3], b[1]);
    }

    private static void up(List<Float> p, float[][] rows) {
        for (int i = rows.length - 1; i >= 0; i--) add(p, rows[i][2], rows[i][1], rows[i][2], rows[i][0]);
    }

    private static void add(List<Float> p, float x0, float y0, float x1, float y1) {
        p.add(x0);
        p.add(y0);
        p.add(x1);
        p.add(y1);
    }

    private static float[][] from(float[][] rows, int first) {
        return java.util.Arrays.copyOfRange(rows, Math.min(first, rows.length), rows.length);
    }

    /** The corner points as an outline; mirrored ones also run the other way round. */
    private static Outline shape(Shape s, List<Float> p) {
        int n = p.size() / 2;
        float[] c = new float[n * 3];
        for (int i = 0; i < n; i++) {
            int k = s.mirror ? n - 1 - i : i;
            c[i * 3] = s.at(p.get(k * 2));
            c[i * 3 + 1] = p.get(k * 2 + 1);
        }
        return Outline.poly(5.5f, c);
    }

    /**
     * The menu with its contents in x, y, w, h (and a list at the side: its left edge and width, or 0) on a screen of
     * vw x vh: clouds on all sides as far as there is room for them.
     */
    private static Shape shape(float mx, float my, float w, float h, float sideX, float sideW, int vw, int vh) {
        float[] logo = Decoration.cornerRect(vw, vh);
        long key = mix(mix(mix(mix(mix(mix(mix(mix(5, mx), my), w), h), sideX), sideW), vw), vh);
        if (logo != null) key = mix(mix(mix(key, logo[0]), logo[1]), logo[2]);
        key = mix(key, Ui.menuOnRight() ? 1 : 0);
        for (Shape s : SHAPES) if (s != null && s.key == key) return s;
        Shape s = new Shape();
        s.key = key;
        s.mirror = Ui.menuOnRight();
        s.sum = 2 * mx + w;
        float X = s.x = mx, T = s.y = my, R0 = s.r = mx + w, B = s.b = my + h;
        // the room beside the menu; the logo as it stands in the unmirrored picture
        float roomL = s.mirror ? vw - R0 : X, roomR = s.mirror ? X : vw - R0;
        float oL = Math.max(6, Math.min(18, roomL - 5)), oR = Math.max(6, Math.min(18, roomR - 5));
        float Q = R0 - 106;
        if (logo != null && logo[1] < B + 20) Q = Math.min(Q, (s.mirror ? s.sum - logo[0] - logo[2] : logo[0]) - 13);
        Q = Math.max(Q, X + 60);
        s.q = Q;
        float M = Math.round(T + h * 0.40f), N = Math.round(T + h * 0.50f);
        // a narrow menu has shorter banks (and still a gap between the two along the top)
        float k = s.bank = Math.min(1f, (w - 40) / 490f), j = Math.min(1f, (Q - X - 20) / 336f);
        s.size = (vh >= 420 ? 1.25f : 1f) * Math.max(0.62f, k) * Math.max(0.6f, Math.min(1f, T / 36f));
        s.small = s.size * Math.min(1f, oR / 16.5f);

        // bars (9.5 high) with thin slots (2.5) between them, so every bar shows its round end: y0, y1, left, right
        float[][] a = {{T - 33.5f, T - 24, X + 112 * k, X + 192 * k}, {T - 24, T - 21.5f, X + 126 * k, X + 172 * k},
                {T - 21.5f, T - 12, X + 68 * k, X + 262 * k}, {T - 12, T - 9.5f, X + 82 * k, X + 158 * k},
                {T - 9.5f, T, X + 54 * k, X + 336 * k}, {T, T + 2.5f, X + 70 * k, 0}};
        float[][] e = {{T - 21.5f, T - 12, R0 - 126 * k, R0 - 66 * k}, {T - 12, T - 9.5f, R0 - 112 * k, R0 - 80 * k}, {T - 9.5f, T, R0 - 154 * k, R0 - 34 * k}};
        a = from(a, T >= 34 ? 0 : T >= 22 ? 2 : T >= 10 ? 4 : 5);
        e = from(e, T >= 22 ? 0 : T >= 10 ? 2 : 3);
        float[][] right = {{T, T + 10, 0, R0 + oR}, {T + 10, T + 12.5f, 0, R0}, {T + 12.5f, T + 22, 0, R0 + 8}, {T + 22, M, 0, R0},
                {M, M + 9.5f, 0, R0 + 8}, {M + 9.5f, M + 12, 0, R0}, {M + 12, M + 21.5f, 0, R0 + oR}, {M + 21.5f, B - 42, 0, R0},
                {B - 42, B - 32.5f, 0, R0 + 8}, {B - 32.5f, B - 30, 0, R0}, {B - 30, B - 20.5f, 0, R0 + oR}, {B - 20.5f, B - 18, 0, R0}, {B - 18, B - 5, 0, R0 + 6}};
        float[][] low = {{B - 5, B + 5, X - 6, Q}, {B + 5, B + 7.5f, X + 84 * j, Q - 98 * j}, {B + 7.5f, B + 17, X + 22 * j, Q - 38 * j},
                {B + 17, B + 19.5f, X + 150 * j, Q - 186 * j}, {B + 19.5f, B + 28.5f, X + 112 * j, Q - 140 * j}};
        low = java.util.Arrays.copyOf(low, vh - B >= 29 ? 5 : vh - B >= 17.5f ? 3 : 1);
        float[][] left = {{T + 2.5f, T + 13, X - Math.min(14, oL - 1), 0}, {T + 13, N, X, 0}, {N, N + 9.5f, X - Math.min(8, oL), 0}, {N + 9.5f, N + 12, X, 0},
                {N + 12, N + 21.5f, X - oL, 0}, {N + 21.5f, B - 17, X, 0}, {B - 17, B - 7.5f, X - oL, 0}, {B - 7.5f, B - 5, X + 2, 0}};
        List<Float> p = new ArrayList<Float>();
        down(p, java.util.Arrays.copyOf(a, a.length - 1));   // the last one only has a left end: the menu itself begins there
        up(p, e);
        down(p, e);
        down(p, right);
        down(p, low);
        up(p, low);
        up(p, left);
        up(p, a);
        s.panel = shape(s, p);
        s.edge = s.panel.edge();
        s.line = s.panel.inset(2.7f).edge();

        if (sideW > 0) {
            // the darker ground of the list at the side: a calm cloud edge, with an arm along the top and one at the foot
            boolean leftSide = sideX < mx + w / 2f != s.mirror;
            float S = leftSide ? X + sideW : R0 - sideW, d = leftSide ? 1 : -1, end = leftSide ? X - 60 : R0 + 60;
            float top = leftSide ? 74 * k : 14, foot = 96 * j;
            float[] ys = {T >= 10 ? T - 9.5f : T, T + 6, Math.round(T + h * 0.16f), Math.round(T + h * 0.36f), Math.round(T + h * 0.62f), Math.round(T + h * 0.80f), B - 4, B + 5, B + 40};
            float[] xs = {S + top * d, S + 3 * d, S + 9 * d, S + d, S + 9 * d, S + 2 * d, S + foot * d, leftSide ? X + 84 * j : R0 + 60};
            int rows = leftSide ? 8 : 7;
            float[][] bars = new float[rows][];
            for (int i = 0; i < rows; i++) bars[i] = new float[]{ys[i], ys[i + 1], Math.min(xs[i], end), Math.max(xs[i], end)};
            p.clear();
            down(p, bars);
            up(p, bars);
            Outline side = shape(s, p);
            s.side = side.cutBy(s.panel);
            float lo = s.at(leftSide ? X + 60 * k : X - 60), hi = s.at(leftSide ? R0 + 60 : R0 - 60 * k);
            s.sideEdge = side.edgeIn(s.panel, Math.min(lo, hi), Math.max(lo, hi));
        }

        far(s, 0.8f, 1, new float[][]{{T - 28, T - 18.5f, X - 70, X - 2}, {T - 18.5f, T - 16, X - 70, X - 18}, {T - 16, T - 6.5f, X - 80, X + 16}});
        far(s, 0.7f, -1, new float[][]{{T - 32, T - 22.5f, R0 - 104 * k, R0 + 40}, {T - 22.5f, T - 20, R0 - 78 * k, R0 + 40}, {T - 20, T - 10.5f, R0 - 52 * k, R0 + 60}});
        far(s, 0.7f, 1, new float[][]{{B - 2, B + 7.5f, X - 80, X - 2}, {B + 7.5f, B + 10, X - 80, X - 12}, {B + 10, B + 19.5f, X - 80, X + 34 * j},
                {B + 19.5f, B + 22, X - 80, X + 6}, {B + 22, B + 31.5f, X - 80, X + 72 * j}});
        far(s, 0.6f, -1, new float[][]{{T + 62, T + 71.5f, R0 + 12, R0 + 70}, {T + 71.5f, T + 74, R0 + 22, R0 + 70}, {T + 74, T + 83.5f, R0 + 6, R0 + 70}});

        List<float[]> dust = new ArrayList<float[]>();
        dust(s, dust, X + 66 * k, T - 19, 190 * k, 7, 60, 3, 1);
        dust(s, dust, X + 110 * k, T - 29, 80 * k, 6, 22, 4, 1);
        dust(s, dust, R0 - 148 * k, T - 6, 100 * k, 5, 22, 5, -1);
        dust(s, dust, X + 30 * j, B + 11, 220 * j, 6, 50, 6, 1);
        dust(s, dust, R0 - 330 * k, B - 3, 220 * k, 7, 44, 7, -1);
        s.dust = new float[dust.size() * 6];
        for (int i = 0; i < dust.size(); i++) System.arraycopy(dust.get(i), 0, s.dust, i * 6, 6);

        SHAPES[nextShape++ % SHAPES.length] = s;
        return s;
    }

    /** A pale cloud behind the menu: full at its tip (dir 1 = at the right, -1 = at the left), gone at the other end. */
    private static void far(Shape s, float strength, int dir, float[][] rows) {
        float l = rows[0][2], r = rows[0][3];
        for (float[] b : rows) {
            l = Math.min(l, b[2]);
            r = Math.max(r, b[3]);
        }
        List<Float> p = new ArrayList<Float>();
        down(p, rows);
        up(p, rows);
        s.far.add(new Object[]{shape(s, p), s.at(dir > 0 ? r : l), s.at(dir > 0 ? l : r), strength});
    }

    /** Tiny squares, dense at one end of a strip; only those that lie on the panel. */
    private static void dust(Shape s, List<float[]> out, float x, float y, float w, float h, int n, int seed, int dir) {
        Random r = new Random(seed * 7919L);
        for (int i = 0; i < n; i++) {
            float u = (float) Math.pow(r.nextFloat(), 1.9), px = s.at(x + (dir < 0 ? 1 - u : u) * w), py = y + r.nextFloat() * h;
            float size = 0.5f + (float) Math.pow(r.nextFloat(), 3) * 1.3f, a = (0.25f + 0.6f * r.nextFloat()) * (1f - u * 0.6f);
            float turn = r.nextFloat() * 1.6f;
            if (s.panel.has(px, py)) out.add(new float[]{px, py, size / 2f, turn, a, r.nextFloat() < 0.7f ? 0 : 1});
        }
    }

    /** The whole menu without its contents: night, far clouds, moon and branches, the panel with its list at the side, blossoms on its edge. */
    static void panel(float x, float y, float w, float h, float sideX, float sideW, float alpha) {
        colours();
        int vw = Ui.vw, vh = Ui.vh;
        if (w < 300f) {   // too small for banks of clouds
            night(vw, vh, alpha);
            small(x, y, w, h, alpha);
            return;
        }
        Shape s = shape(x, y, w, h, sideX, sideW, vw, vh);
        boolean steady = alpha > 0.999f;
        night(vw, vh, alpha);
        if (open(mix(6, (int) s.key) ^ s.key, steady)) {
            try {
                for (Object[] f : s.far) far((Outline) f[0], (Float) f[1], (Float) f[2], (Float) f[3] * alpha);
            } finally {
                close();
            }
        }
        double t = System.nanoTime() / 1_000_000L % 100_000_000L / 1000.0;
        float shown = alpha * Ornaments.fade(), f = s.size;
        if (shown > 0.004f) {
            Ornaments.begin();
            // the moon stands in the niche; below the cloud bar under it only a trace is left (the title is there)
            Ornaments.Piece full = Ornaments.get("moon");
            boolean big = vh >= 420;
            float z = (big ? 37f : 30f) / 30f * f / (big ? 1.25f : 1f), cx = s.at(s.x + (big ? 27 : 30) * s.bank), cy = s.y - (big ? 11 : 4), cut = s.y + 2.5f;
            float shine = shown * (0.95f + 0.05f * (float) Math.sin(t * Math.PI * 2 / 7)), edge = s.at(s.x);
            Ornaments.slice(full, cx, cy, z, -999, -999, 9999, cut, R.alpha(moon, shine));
            Ornaments.slice(full, cx, cy, z, s.mirror ? -999 : edge, cut, s.mirror ? edge : 9999, 9999, R.alpha(moon, shine * 0.22f));
            Ornaments.slice(full, cx, cy, z, s.mirror ? edge : -999, cut, s.mirror ? 9999 : edge, 9999, R.alpha(moon, shine));   // its light beside the menu
            branch(s, "topbough", s.x + 262 * s.bank, s.y - 13, f, t, 11, shown);
            branch(s, "hang", s.r + Math.min(9, (s.mirror ? s.x : vw - s.r) - 14.6f * s.small), Math.round(s.y + h * 0.40f) + 20, s.small, t, 9, shown);
            Ornaments.end();
        }
        if (open(mix(8, (int) s.key) ^ s.key, steady)) {
            try {
                body(s, alpha);
            } finally {
                close();
            }
        }
        if (shown > 0.004f) {
            Ornaments.begin();
            branch(s, "moonbough", s.x + 62 * s.bank, s.y - 6, f, t, 10, shown);
            branch(s, "lowspray", s.q - 67 * Math.min(1f, s.bank * 1.1f), s.b + 11, f, t, 9.5, shown);
            branch(s, "cornersprig", s.x + 20 * s.bank, s.b + 12, f, t, 10.5, shown);
            petals(s, vw, vh, t, shown);
            Ornaments.end();
        }
    }

    /** The world behind turns to night: dark at the top and the bottom, a little everywhere ("後ろの画面の暗さ" scales it). */
    private static void night(int vw, int vh, float alpha) {
        float[] at = {0f, 0.35f, 0.70f, 1f}, a = {0.62f, 0.30f, 0.26f, 0.52f};
        for (int i = 0; i < 3; i++) {
            int top = R.alpha(Ui.backdropAlpha((int) (a[i] * 255)) << 24 | 0x050918, alpha), end = R.alpha(Ui.backdropAlpha((int) (a[i + 1] * 255)) << 24 | 0x050918, alpha);
            Ui.gradient(0, vh * at[i], vw + 1, vh * (at[i + 1] - at[i]) + (i == 2 ? 1 : 0), top, top, end, end);
        }
    }

    private static void far(Outline o, float tip, float end, float strength) {
        across(o, tip, end, rgba(haze, 0.34f * strength), rgba(haze, 0.255f * strength), rgba(haze, 0));
        // its line, 0.6 wide
        float[] e = o.edge();
        for (int i = 0; i < e.length; i += 8) {
            for (int k = 0; k < 4; k++) {
                int p = k == 0 || k == 3 ? i : i + 4;
                float f = Math.max(0f, Math.min(1f, (e[p] - tip) / (end - tip))), v = f < 0.35f ? 1f - f * 0.714f : 0.75f * (1f - f) / 0.65f;
                Glass.color(rgba(haze, 0.95f * strength * v));
                float off = k < 2 ? 0.3f : -0.3f;
                GL11.glVertex2f(e[p] + e[p + 2] * off, e[p + 1] + e[p + 3] * off);
            }
        }
    }

    /** The panel: shadow, glass, the ground of the list at the side, the second line, gold dust. */
    private static void body(Shape s, float alpha) {
        shadow(s.panel, s.edge, alpha);
        glass(s.panel, s.y - 35, s.b - s.y + 66, alpha, 1f, 0f, 0f, 0f, 1f, 1f);
        if (s.side != null) {
            Glass.flatQuads(s.side, 0f, rgba(0, 0.384f * Ui.opacity() * alpha));
            rim(s.sideEdge, 0.55f * alpha, 0.7f, 0f);
        }
        line(s.line, 0.30f * alpha);
        int gold = R.lerpColor(accent, 0xFFFFFFFF, 0.55f);
        for (int i = 0; i < s.dust.length; i += 6) {
            float c = s.dust[i + 2] * 1.41f * (float) Math.cos(s.dust[i + 3]), n = s.dust[i + 2] * 1.41f * (float) Math.sin(s.dust[i + 3]);
            Glass.color(rgba(s.dust[i + 5] == 0 ? gold : Ornaments.heart, s.dust[i + 4] * alpha));
            GL11.glVertex2f(s.dust[i] + c, s.dust[i + 1] + n);
            GL11.glVertex2f(s.dust[i] - n, s.dust[i + 1] + c);
            GL11.glVertex2f(s.dust[i] - c, s.dust[i + 1] - n);
            GL11.glVertex2f(s.dust[i] + n, s.dust[i + 1] - c);
        }
    }

    /** A branch (its place in the unmirrored menu); it sways a little, once in {@code seconds}. */
    private static void branch(Shape s, String name, float x, float y, float scale, double t, double seconds, float alpha) {
        float turn = 0.0105f * (float) Math.sin(t * Math.PI * 2 / seconds + name.length());
        Ornaments.art(name).draw(s.at(x), y, scale, turn, s.mirror, false, alpha);
    }

    /** Loose petals: four fall at the left of the menu, four at the right, three behind it (seen above and below). */
    private static void petals(Shape s, int vw, int vh, double t, float alpha) {
        for (int i = 0; i < 11; i++) {
            double way = t / (22 + i * 7 % 19) + i * 0.618;
            long round = (long) way;
            float p = (float) (way - round), u = (float) ((i * 0.37 + round * 0.618) % 1.0);
            float l = i < 4 ? 0 : i < 8 ? s.sum - s.x + 2 : 0, r = i < 4 ? s.x - 2 : vw;
            float x = l + (r - l) * u + 5f * (float) Math.sin(t * (0.5 + i % 3 * 0.13) + i * 2.1), y = -8 + (vh + 16) * p;
            // behind the menu they are out of sight: seen through the glass they would only disturb the reading
            float in = Math.min(Math.min(x - s.x, s.sum - s.x - x), Math.min(y - s.y + 4, s.b - y + 4));
            float a = Math.max(0f, Math.min(1f, 1f - in / 8f));
            if (a <= 0f) continue;
            Ornaments.draw(Ornaments.get(i % 3 == 0 ? "petalA" : i % 3 == 1 ? "petalB" : "petalC"), x, y, 0.66f + i % 4 * 0.07f,
                    (float) (i * 1.17 + t * (0.25 + i % 4 * 0.08) * (i % 2 == 0 ? 1 : -1)), false, false,
                    R.alpha(i % 4 == 2 ? Ornaments.heart : Ornaments.bloom, 0.92f * a * alpha));
        }
    }

    /** A menu too small for all that: the shape of a window, but see-through, with the moon behind it. */
    private static void small(float x, float y, float w, float h, float alpha) {
        float shown = alpha * Ornaments.fade();
        if (shown > 0.004f) {
            Ornaments.begin();
            Ornaments.Piece full = Ornaments.get("moon");
            Ornaments.slice(full, x + 26, y - 8, 0.8f, -999, -999, 9999, y, R.alpha(moon, shown));
            Ornaments.slice(full, x + 26, y - 8, 0.8f, x, y, 9999, 9999, R.alpha(moon, shown * 0.4f));
            Ornaments.slice(full, x + 26, y - 8, 0.8f, -999, y, x, 9999, R.alpha(moon, shown));
            Ornaments.end();
        }
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, 0f);
        if (open(mix(mix(9, w), h), alpha > 0.999f)) {
            try {
                Outline o = outline(LOOSE, w, h, 5.5f, 0, 0);
                shadow(o, o.edge(), alpha);
                glass(o, 0, h, alpha, 1f, 0f, 0f, 0f, 1f, 1f);
                line(o.inset(2.7f).edge(), 0.30f * alpha);
            } finally {
                close();
            }
        }
        GlStateManager.popMatrix();
        if (shown <= 0.004f) return;
        Ornaments.begin();
        Ornaments.art("moonbough").draw(x + 58, y - 9, 0.7f, shown);
        Ornaments.art("cornersprig").draw(x + w - 40, y + h + 4, 0.8f, 0f, true, false, shown);
        Ornaments.end();
    }
}
