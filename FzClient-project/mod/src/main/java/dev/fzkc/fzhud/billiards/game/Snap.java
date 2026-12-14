package dev.fzkc.fzhud.billiards.game;

import java.util.Locale;

/**
 * One billiards table at rest, as sent through the worker:
 * {@code v1;state;current;group0;group1;shotCount;winner;n:x:z;n:x:z;...} (pocketed balls left out, x/z with 5
 * decimals, balls in the game's list order). hash() is 32-bit FNV-1a of that text.
 */
public final class Snap {
    public int state, current, g0, g1, shotCount, winner = -1;
    /** {number, x, z} per ball on the table. */
    public double[][] balls = new double[0][];

    public static double round(double v) {
        return Double.parseDouble(String.format(Locale.ROOT, "%.5f", v));
    }

    public String encode() {
        StringBuilder sb = new StringBuilder(300);
        sb.append("v1;").append(state).append(';').append(current).append(';').append(g0).append(';').append(g1)
                .append(';').append(shotCount).append(';').append(winner);
        for (double[] b : balls) {
            sb.append(';').append((int) b[0]).append(':').append(String.format(Locale.ROOT, "%.5f", b[1]))
                    .append(':').append(String.format(Locale.ROOT, "%.5f", b[2]));
        }
        return sb.toString();
    }

    /** null when the text is not a table. */
    public static Snap decode(String s) {
        if (s == null || !s.startsWith("v1;") || s.length() > 600) return null;
        try {
            String[] p = s.split(";", -1);
            if (p.length < 7) return null;
            Snap r = new Snap();
            r.state = Integer.parseInt(p[1]);
            r.current = Integer.parseInt(p[2]);
            r.g0 = Integer.parseInt(p[3]);
            r.g1 = Integer.parseInt(p[4]);
            r.shotCount = Integer.parseInt(p[5]);
            r.winner = Integer.parseInt(p[6]);
            r.balls = new double[p.length - 7][];
            for (int i = 7; i < p.length; i++) {
                String[] q = p[i].split(":");
                if (q.length != 3) return null;
                int n = Integer.parseInt(q[0]);
                if (n < 0 || n > 15) return null;
                double x = Double.parseDouble(q[1]), z = Double.parseDouble(q[2]);
                if (Double.isNaN(x) || Double.isInfinite(x) || Double.isNaN(z) || Double.isInfinite(z)) return null;
                r.balls[i - 7] = new double[]{n, x, z};
            }
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    public int hash() {
        return hash(encode());
    }

    public static int hash(String s) {
        int h = 0x811C9DC5;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i) & 0xFF;
            h *= 0x01000193;
        }
        return h;
    }
}
