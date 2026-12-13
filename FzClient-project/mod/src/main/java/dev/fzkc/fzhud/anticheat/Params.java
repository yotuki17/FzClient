package dev.fzkc.fzhud.anticheat;

/** Settings the checks run with (filled from Modules by AntiCheat every tick, or by the self tests). */
public final class Params {
    /** Told after every violation level increase (the caller decides about flags and alerts). */
    public interface Listener {
        void added(Track t, Check c);
    }

    public final boolean[] on = new boolean[Check.ALL.length];
    /** A player is flagged for a check when its violation level reaches this (Mellow: 10). */
    public double threshold = 10;
    public Listener listener;

    public Params() {
        java.util.Arrays.fill(on, true);
    }

    boolean on(Check c) {
        return on[c.ordinal()];
    }
}
