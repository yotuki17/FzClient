package dev.fzkc.fzhud.anticheat;

/** Settings the checks run with (filled from Modules by AntiCheat every tick, or by the self test). */
public final class Params {
    /** Called when a player gets flagged for a check (once per check and track). */
    public interface Listener {
        void flag(Track t, Check c);
    }

    /** 0 = careful (fewest false flags), 1 = normal. */
    public int level;
    public final boolean[] on = new boolean[Check.ALL.length];
    /** A game mode with abilities, kits or custom knockback (Ultimates, Lucky Blocks, Mega Walls, Smash, Pit, Combo Duels...): Scaffold, Speed, Fly, Omni Sprint and Velocity are off. */
    public boolean special;
    /** False while the server or this client lags: samples are kept but nothing is judged. */
    public boolean judge = true;
    /**
     * False while watching a Hypixel replay whose playback speed is not known to be 1x (or paused): every check that
     * measures speed or time is off then (AutoBlock uses a speed limit and tick counts too); only Omni Sprint
     * (direction) is judged.
     */
    public boolean rateSafe = true;
    public Listener listener;

    public Params() {
        for (Check c : Check.ALL) on[c.ordinal()] = c != Check.KILLAURA;
    }

    boolean on(Check c) {
        return on[c.ordinal()];
    }

    int need(Check c) {
        if (c == Check.VELOCITY) return 1;
        return level == 1 ? Math.max(2, c.need - 1) : c.need;
    }
}
