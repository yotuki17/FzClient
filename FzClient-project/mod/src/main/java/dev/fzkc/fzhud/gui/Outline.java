package dev.fzkc.fzhud.gui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A closed outline of straight lines and arcs, for glass pieces that are not a plain rounded rectangle (a panel with
 * clouds along its edge, a card with a step ...). Drawn by {@link Yozakura}.
 * <p>
 * Build it clockwise as seen on the screen (first the top edge to the right), then {@link #close}. Building sorts the
 * outline into horizontal bands once; drawing only walks the prepared arrays, so keep an outline as long as its size
 * stays the same.
 */
public final class Outline {
    /** Corner points with the direction that points outwards there: x, y, nx, ny. */
    float[] pts = new float[256];
    int n;
    /** The inside as bands between two heights: y0, y1, left at y0, right at y0, left at y1, right at y1. */
    float[] bands = new float[0];
    float x0, y0, x1, y1;
    /** Only of a {@link #poly}: its corners as they are drawn, x, y, radius. */
    private float[] corners;

    private float cx, cy;

    private void add(float x, float y, float nx, float ny) {
        if (n * 4 + 4 > pts.length) pts = Arrays.copyOf(pts, pts.length * 2);
        int i = n++ * 4;
        pts[i] = x;
        pts[i + 1] = y;
        pts[i + 2] = nx;
        pts[i + 3] = ny;
        cx = x;
        cy = y;
    }

    public Outline start(float x, float y) {
        n = 0;
        cx = x;
        cy = y;
        return this;
    }

    public Outline line(float x, float y) {
        float dx = x - cx, dy = y - cy, l = (float) Math.sqrt(dx * dx + dy * dy);
        if (l < 0.01f) return this;
        float nx = dy / l, ny = -dx / l;
        add(cx, cy, nx, ny);
        add(x, y, nx, ny);
        return this;
    }

    /**
     * An arc around (mx, my), angles in degrees (0 = right, 90 = down). Growing angles bulge outwards, falling angles
     * cut into the piece. A straight line leads to its beginning when the outline is not there yet.
     */
    public Outline arc(float mx, float my, float r, float from, float to) {
        double a = Math.toRadians(from), b = Math.toRadians(to);
        line(mx + r * (float) Math.cos(a), my + r * (float) Math.sin(a));
        int steps = Math.max(2, (int) Math.ceil(Math.abs(b - a) * Math.max(3f, Math.sqrt(r) * 2.2f) / 1.6));
        float side = to >= from ? 1f : -1f;
        for (int i = 0; i <= steps; i++) {
            double t = a + (b - a) * i / steps;
            float c = (float) Math.cos(t), s = (float) Math.sin(t);
            add(mx + r * c, my + r * s, c * side, s * side);
        }
        return this;
    }

    /** Back to the beginning; sorts the inside into bands. */
    public Outline close() {
        if (n > 0) line(pts[0], pts[1]);
        x0 = y0 = Float.MAX_VALUE;
        x1 = y1 = -Float.MAX_VALUE;
        float[] ys = new float[n];
        for (int i = 0; i < n; i++) {
            float x = pts[i * 4], y = pts[i * 4 + 1];
            ys[i] = y;
            x0 = Math.min(x0, x);
            x1 = Math.max(x1, x);
            y0 = Math.min(y0, y);
            y1 = Math.max(y1, y);
        }
        Arrays.sort(ys);
        float[] out = new float[n * 6], hit = new float[n * 3];
        int o = 0;
        for (int k = 0; k + 1 < n; k++) {
            float a = ys[k], b = ys[k + 1];
            if (b - a < 0.004f) continue;
            float mid = (a + b) / 2f;
            int h = 0;
            for (int i = 0; i < n; i++) {
                int p = i * 4, q = (i + 1) % n * 4;
                float ya = pts[p + 1], yb = pts[q + 1];
                if (ya < mid == yb < mid) continue;   // does not cross this band
                float s = (pts[q] - pts[p]) / (yb - ya);
                hit[h++] = pts[p] + s * (mid - ya);
                hit[h++] = pts[p] + s * (a - ya);
                hit[h++] = pts[p] + s * (b - ya);
            }
            // sorted from left to right, two crossings enclose one piece
            for (int i = 3; i < h; i += 3) {
                float m = hit[i], u = hit[i + 1], d = hit[i + 2];
                int j = i;
                for (; j > 0 && hit[j - 3] > m; j -= 3) System.arraycopy(hit, j - 3, hit, j, 3);
                hit[j] = m;
                hit[j + 1] = u;
                hit[j + 2] = d;
            }
            for (int i = 0; i + 5 < h; i += 6) {
                if (o + 6 > out.length) out = Arrays.copyOf(out, out.length * 2);
                out[o++] = a;
                out[o++] = b;
                out[o++] = hit[i + 1];
                out[o++] = hit[i + 4];
                out[o++] = hit[i + 2];
                out[o++] = hit[i + 5];
            }
        }
        bands = Arrays.copyOf(out, o);
        return this;
    }

    // ------------------------------------------------------------------ steps: only horizontal and vertical lines

    /**
     * An outline of horizontal and vertical lines with a round at every corner. {@code p} = the corners clockwise as
     * x, y, radius; radius 0 = the common one, {@code r}. A round never takes more than half of the lines beside it, so
     * the end of a narrow bar is a half circle.
     */
    static Outline poly(float r, float... p) {
        List<float[]> l = new ArrayList<float[]>();
        for (int i = 0; i < p.length; i += 3) l.add(new float[]{p[i], p[i + 1], p[i + 2] > 0 ? p[i + 2] : r});
        // double points and points in the middle of a line are no corners
        for (boolean again = true; again; ) {
            again = false;
            for (int i = l.size() - 1; i >= 0 && l.size() > 4; i--) {
                float[] a = l.get((i + l.size() - 1) % l.size()), b = l.get(i), c = l.get((i + 1) % l.size());
                boolean up = near(a[0], b[0]) && near(b[0], c[0]), flat = near(a[1], b[1]) && near(b[1], c[1]);
                if (up || flat || near(b[0], c[0]) && near(b[1], c[1])) {
                    l.remove(i);
                    again = true;
                }
            }
        }
        int n = l.size();
        float[] out = new float[n * 3];
        for (int i = 0; i < n; i++) {
            float[] a = l.get((i + n - 1) % n), b = l.get(i), c = l.get((i + 1) % n);
            out[i * 3] = b[0];
            out[i * 3 + 1] = b[1];
            float before = Math.abs(a[0] - b[0]) + Math.abs(a[1] - b[1]), after = Math.abs(c[0] - b[0]) + Math.abs(c[1] - b[1]);
            out[i * 3 + 2] = Math.min(b[2], Math.min(before, after) / 2f);
        }
        return trace(out);
    }

    private static boolean near(float a, float b) { return Math.abs(a - b) < 0.01f; }

    private static Outline trace(float[] c) {
        Outline o = new Outline();
        int n = c.length / 3;
        for (int i = 0; i < n; i++) {
            float[] t = turn(c, i);
            float x = c[i * 3], y = c[i * 3 + 1], r = c[i * 3 + 2];
            if (i == 0) o.start(x - t[0] * r, y - t[1] * r);
            float from = (float) Math.toDegrees(Math.atan2(-t[3], -t[2]));
            o.arc(x + (t[2] - t[0]) * r, y + (t[3] - t[1]) * r, r, from, from + 90f * t[4]);
        }
        o.corners = c;
        return o.close();
    }

    /** The directions into and out of a corner (x, y, x, y) and 1 when it sticks out, -1 when it cuts in. */
    private static float[] turn(float[] c, int i) {
        int n = c.length / 3, a = (i + n - 1) % n * 3, b = i * 3, e = (i + 1) % n * 3;
        float ux = sign(c[b] - c[a]), uy = sign(c[b + 1] - c[a + 1]), vx = sign(c[e] - c[b]), vy = sign(c[e + 1] - c[b + 1]);
        return new float[]{ux, uy, vx, vy, ux * vy - uy * vx > 0 ? 1 : -1};
    }

    private static float sign(float v) { return near(v, 0f) ? 0 : Math.signum(v); }

    /** The same outline everywhere {@code d} further inwards (only of a {@link #poly}). */
    Outline inset(float d) {
        float[] c = corners.clone();
        for (int i = 0; i * 3 < c.length; i++) {
            float[] t = turn(corners, i);
            c[i * 3] -= (t[1] + t[3]) * d;
            c[i * 3 + 1] += (t[0] + t[2]) * d;
            c[i * 3 + 2] = Math.max(0.2f, c[i * 3 + 2] - d * t[4]);
        }
        return trace(c);
    }

    // ------------------------------------------------------------------ two outlines together

    boolean has(float x, float y) {
        for (int i = 0; i < bands.length; i += 6) {
            if (y < bands[i] || y > bands[i + 1]) continue;
            float t = (y - bands[i]) / (bands[i + 1] - bands[i]);
            if (x >= bands[i + 2] + (bands[i + 4] - bands[i + 2]) * t && x <= bands[i + 3] + (bands[i + 5] - bands[i + 3]) * t) return true;
        }
        return false;
    }

    /** What lies inside both: only the inside, it has no edge of its own (see {@link #edgeIn}). */
    Outline cutBy(Outline o) {
        float[] ys = new float[(bands.length + o.bands.length) / 3];
        int n = 0;
        for (float[] b : new float[][]{bands, o.bands}) {
            for (int i = 0; i < b.length; i += 6) {
                ys[n++] = b[i];
                ys[n++] = b[i + 1];
            }
        }
        Arrays.sort(ys);
        Outline out = new Outline();
        float[] res = new float[bands.length * 2 + 12];
        int m = 0;
        for (int k = 0; k + 1 < n; k++) {
            float a = ys[k], b = ys[k + 1], mid = (a + b) / 2f;
            if (b - a < 0.004f) continue;
            for (int i = 0; i < bands.length; i += 6) {
                if (bands[i] > mid || bands[i + 1] < mid) continue;
                for (int j = 0; j < o.bands.length; j += 6) {
                    if (o.bands[j] > mid || o.bands[j + 1] < mid) continue;
                    float la = Math.max(at(bands, i, a, 0), at(o.bands, j, a, 0)), ra = Math.min(at(bands, i, a, 1), at(o.bands, j, a, 1));
                    float lb = Math.max(at(bands, i, b, 0), at(o.bands, j, b, 0)), rb = Math.min(at(bands, i, b, 1), at(o.bands, j, b, 1));
                    if (ra - la + rb - lb < 0.02f) continue;
                    if (m + 6 > res.length) res = Arrays.copyOf(res, res.length * 2);
                    res[m++] = a;
                    res[m++] = b;
                    res[m++] = la;
                    res[m++] = Math.max(la, ra);
                    res[m++] = lb;
                    res[m++] = Math.max(lb, rb);
                }
            }
        }
        out.bands = Arrays.copyOf(res, m);
        return out;
    }

    /** Left (side 0) or right (side 1) end of a band at the height y. */
    private static float at(float[] b, int i, float y, int side) {
        float t = (y - b[i]) / (b[i + 1] - b[i]);
        return b[i + 2 + side] + (b[i + 4 + side] - b[i + 2 + side]) * t;
    }

    /** The edge as separate short lines, each x, y, nx, ny at its beginning and the same at its end. */
    float[] edge() {
        float[] out = new float[n * 8];
        int m = 0;
        for (int i = 0; i < n; i++) {
            int p = i * 4, q = (i + 1) % n * 4;
            if (Math.abs(pts[p] - pts[q]) + Math.abs(pts[p + 1] - pts[q + 1]) < 0.001f) continue;
            System.arraycopy(pts, p, out, m, 4);
            System.arraycopy(pts, q, out, m + 4, 4);
            m += 8;
        }
        return Arrays.copyOf(out, m);
    }

    /** The part of the edge that runs inside another outline and between the heights and sides given. */
    float[] edgeIn(Outline o, float left, float right) {
        float[] e = edge(), out = new float[e.length];
        int m = 0;
        for (int i = 0; i < e.length; i += 8) {
            float dx = e[i + 4] - e[i], dy = e[i + 5] - e[i + 1];
            int parts = (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) / 1.5f), from = -1;
            for (int k = 0; k <= parts; k++) {
                float t = (k + 0.5f) / parts, x = e[i] + dx * t;
                boolean in = k < parts && x > left && x < right && o.has(x, e[i + 1] + dy * t);
                if (in && from < 0) from = k;
                if (in || from < 0) continue;
                if (m + 8 > out.length) out = Arrays.copyOf(out, out.length * 2);
                for (int j = 0; j < 8; j++) out[m++] = e[i + j % 4] + (e[i + 4 + j % 4] - e[i + j % 4]) * (j < 4 ? from : k) / parts;
                from = -1;
            }
        }
        return Arrays.copyOf(out, m);
    }

    /** The plain rounded rectangle, for a part that keeps its shape but shares the drawing. */
    public static Outline rounded(float x, float y, float w, float h, float r) {
        r = Math.max(0.01f, Math.min(r, Math.min(w, h) / 2f));
        return new Outline().start(x + r, y).arc(x + w - r, y + r, r, -90, 0).arc(x + w - r, y + h - r, r, 0, 90)
                .arc(x + r, y + h - r, r, 90, 180).arc(x + r, y + r, r, 180, 270).close();
    }
}
