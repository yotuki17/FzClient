package dev.fzkc.fzhud.anticheat;

import java.util.UUID;

/**
 * Everything remembered about one other player: the last 64 samples (3.2 s), marks of things that make movement
 * unpredictable (hurt, pushes, teleports, lag, ice, water...), and the running state of each check. Plain Java so
 * the self test can drive it without a world. Events are labelled with AntiCheat's tick, the same number as the
 * sample that is fed at the end of that tick.
 */
public final class Track {
    static final int RING = 64;
    static final int NEVER = -100000;

    public final UUID id;
    public String name;
    public final int entityId;

    /** The settings of the last tick (Velocity is judged from userHit too). */
    Params params;

    final Sample[] ring = new Sample[RING];
    int head = -1, size;

    int firstTick, lastSeen;
    int lastHurt = NEVER, lastTeleport = NEVER, lastSlippery = NEVER, lastLag = NEVER, lastRide = NEVER, lastEnv = NEVER;
    int lastCeil = NEVER;
    int lastUpdTick = NEVER;
    double lastUpdX, lastUpdY, lastUpdZ;

    final int[] swings = new int[32];
    int swingN;

    final float[] vl = new float[Check.ALL.length];
    final boolean[] flagged = new boolean[Check.ALL.length];
    /** Evidence of the last violation of each check: a Lang template and its values. */
    final String[] evText = new String[Check.ALL.length];
    final Object[][] evArgs = new Object[Check.ALL.length][];

    // ---- AutoBlock: hits by this player waiting to be judged (3 ticks later) and the judged ones
    final int[] hitWait = new int[16];
    int hitWaitN;
    final int[] abTick = new int[12];
    final boolean[] abBlocked = new boolean[12];
    int abN, abHead, abCool = NEVER;
    /**
     * Sword use (for the moving AutoBlock rule on normal): the tick the current sword "using" run started, and the
     * last times the flag was seen dropped while the sword stayed in the hand (a 1.9+ client stuck "blocking" never
     * drops it with the sword held: it only ends when the item is switched).
     */
    int swordUseStart = NEVER, swordRelPend = NEVER, swordRelN;
    final int[] swordRel = new int[4];

    // ---- KillAura: the last hits (tick, victim, bearing) and the "two directions at once" events
    final int[] kaHitTick = new int[8];
    final int[] kaHitVictim = new int[8];
    final float[] kaHitBearing = new float[8];
    int kaHitHead;
    final int[] kaEvents = new int[8];
    int kaEventN, kaLastEvent = NEVER;

    // ---- AutoBlock (food / bow): hits landed while eating or drawing a bow
    final int[] ehTick = new int[8];
    int ehN;
    /** Food hits waiting for the end of their "using" run (started at ehPendRun; the last at ehPendHit). */
    int ehPend, ehPendRun, ehPendHit, ehPendCount, ehEnd = NEVER;

    // ---- NoSlow (A: on the ground, B: sprint flag kept, air allowed)
    int useStart = NEVER, nsSpans, nsbSpans;
    boolean nsDone, nsbDone, wasUsing;
    float nsSpeed, nsbSpeed;

    // ---- Scaffold: placements under this player waiting for this tick's sample, and the current run
    final int[] placeY = new int[8];
    int placeN;
    /** Tower: blocks placed under the feet one higher each time (towerY = the last one). */
    int towerCount, towerY, towerFirstTick, towerLastTick;
    float towerMaxMul;
    boolean towerDone;
    int runCount, runY, runFirstTick, runLastTick, runTicks, runBack;
    double runStartX, runStartZ, runMinPY, runMaxPY;
    float runMaxMul;
    boolean runDone;

    // ---- Eagle: the crouch going on (start tick), a release waiting one tick for its swing, the last judged crouches
    int egStart = NEVER, egPendStart, egPendRel = NEVER;
    final int[] egRel = new int[32];
    final boolean[] egTap = new boolean[32];
    /** The tap's swing was on the release tick itself (not the one after): only those back the double shifts / shift skip. */
    final boolean[] egExact = new boolean[32];
    int egN, egHead, egSince, egLastV = NEVER;
    /** The last presses (crouch starts, newest at egPrHead - 1) and the last release (and the start of its crouch). */
    final int[] egPr = new int[4];
    int egPrHead, egLastRel = NEVER, egLastRelStart = NEVER;
    /** Double shifts waiting for their judgement (release, press, the press of the crouch before, the press before that). */
    final int[] egDsRelP = new int[4], egDsPressP = new int[4], egDsFirstP = new int[4], egDsBeforeP = new int[4];
    int egDsPendN;
    /** Judged double shifts (their release ticks). */
    final int[] egDs = new int[8];
    int egDsN, egDsHead;
    /** Shift skip: ticks with a place (swing holding a block, looking down, moving) and every crouch (release, kind). */
    final int[] egPl = new int[128];
    int egPlN, egPlHead;
    final int[] egCrRel = new int[128];
    /** 0 = 3-4 ticks or longer on flat ground, 1 = short (1-2 ticks), 2 = long over a jump / step-up. */
    final byte[] egCrKind = new byte[128];
    int egCrN, egCrHead;

    // ---- /fzac rec: blocks credited to this player in the tick recPlaceTick (how many, the height of the last)
    int recPlaceTick = NEVER, recPlaceN, recPlaceY;

    // ---- OmniSprint: qualifying ticks of the last 40 as bits
    long osMask;

    // ---- Velocity: one open test (a hit by the user, from the tick its hurt arrived) and the last results
    boolean velOpen, velBadEnv;
    int velStart, velExtra;
    double velDirX, velDirZ, velX, velY, velZ;
    final boolean[] velRes = new boolean[8];
    int velN, velHead;

    // ---- Fly
    int flyRun, flyUpd;
    double flyMinY, flyMaxY;

    public Track(UUID id, String name, int entityId, int tick) {
        this.id = id;
        this.name = name;
        this.entityId = entityId;
        this.firstTick = tick;
        this.lastSeen = tick;
        java.util.Arrays.fill(kaHitTick, NEVER);
        java.util.Arrays.fill(egPr, NEVER);
    }

    /** Newest sample = at(0). Only valid for back < size. */
    Sample at(int back) {
        return ring[(head - back + RING) & (RING - 1)];
    }

    /** The sample of a given tick, or null when it is not kept (or a tick was missed). */
    Sample atTick(int tick) {
        if (size == 0) return null;
        int back = at(0).tick - tick;
        if (back < 0 || back >= size) return null;
        Sample s = at(back);
        return s.tick == tick ? s : null;
    }

    /** Starts over after the player was out of sight, invisible, riding... (violations and flags stay). */
    public void restart(int tick) {
        size = 0;
        head = -1;
        firstTick = tick;
        lastUpdTick = NEVER;
        hitWaitN = 0;
        placeN = 0;
        runCount = 0;
        towerCount = 0;
        swordUseStart = NEVER;
        swordRelPend = NEVER;
        osMask = 0;
        velOpen = false;
        flyRun = 0;
        useStart = NEVER;
        nsSpans = 0;
        ehPend = 0;
        nsbSpans = 0;
        wasUsing = false;
        resetEagle();
    }

    /** Forgets the Eagle evidence (crouches, double shifts, places) and anything half-seen. */
    void resetEagle() {
        egStart = NEVER;
        egPendRel = NEVER;
        egN = 0;
        java.util.Arrays.fill(egPr, NEVER);
        egLastRel = NEVER;
        egLastRelStart = NEVER;
        egDsPendN = 0;
        egDsN = 0;
        egPlN = 0;
        egCrN = 0;
    }

    /** Adds a sample (copied) and updates the marks. */
    public void feed(Sample src) {
        head = (head + 1) & (RING - 1);
        if (ring[head] == null) ring[head] = new Sample();
        Sample s = ring[head];
        s.copy(src);
        if (size < RING) size++;
        lastSeen = s.tick;
        if (s.updated) {
            if (lastUpdTick != NEVER) {
                double dx = s.x - lastUpdX, dy = s.y - lastUpdY, dz = s.z - lastUpdZ;
                double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                // a big step (pearl, server teleport) or a catch-up after silence (lag): treat like a teleport
                if (d > 2.0 || (s.tick - lastUpdTick >= 4 && d > 0.8)) lastLag = s.tick;
            }
            lastUpdTick = s.tick;
            lastUpdX = s.x;
            lastUpdY = s.y;
            lastUpdZ = s.z;
        }
        if (s.slippery) lastSlippery = s.tick;
        if (s.liquid || s.climb || s.web) lastEnv = s.tick;
        if (s.riding) lastRide = s.tick;
        if (s.ceiling) lastCeil = s.tick;
    }

    // ---------------------------------------------------------------- events

    public void swing(int tick) {
        swings[swingN++ & 31] = tick;
    }

    boolean swungIn(int from, int to) {
        int n = Math.min(swingN, 32);
        for (int i = 0; i < n; i++) {
            int t = swings[(swingN - 1 - i) & 31];
            if (t >= from && t <= to) return true;
            if (t < from) break;
        }
        return false;
    }

    /** Swings in [from, to] (at most the last 32 are kept). */
    int swingCount(int from, int to) {
        int n = Math.min(swingN, 32), c = 0;
        for (int i = 0; i < n; i++) {
            int t = swings[(swingN - 1 - i) & 31];
            if (t >= from && t <= to) c++;
            if (t < from) break;
        }
        return c;
    }

    /** Took damage (or a push: velocity packet, explosion nearby). Knockback makes movement unpredictable. */
    public void hurt(int tick) {
        lastHurt = tick;
    }

    public void teleport(int tick) {
        lastTeleport = tick;
    }

    /** A melee hit by this player was seen land (AntiCheat found this player as the only possible attacker). */
    public void hitLanded(int tick, int victimKey, float bearingDeg) {
        if (hitWaitN < hitWait.length) hitWait[hitWaitN++] = tick;
        // KillAura: another victim hit within a tick in a very different direction
        for (int i = 0; i < kaHitTick.length; i++) {
            if (kaHitTick[i] == NEVER) continue;
            if (Math.abs(tick - kaHitTick[i]) > 1 || kaHitVictim[i] == victimKey) continue;
            if (Math.abs(Checks.wrap(bearingDeg - kaHitBearing[i])) >= 100f && tick != kaLastEvent) {
                kaEvents[kaEventN++ & 7] = tick;
                kaLastEvent = tick;
            }
        }
        kaHitHead = (kaHitHead + 1) & 7;
        kaHitTick[kaHitHead] = tick;
        kaHitVictim[kaHitHead] = victimKey;
        kaHitBearing[kaHitHead] = bearingDeg;
    }

    /** A block appeared right under this player's feet (and nobody else could have placed it). */
    public void placedBelow(int tick, int bx, int by, int bz) {
        if (placeN < placeY.length) placeY[placeN++] = by;
        if (recPlaceTick != tick) {
            recPlaceTick = tick;
            recPlaceN = 0;
        }
        recPlaceN++;
        recPlaceY = by;
    }

    /**
     * The hurt of a hit by the user on this player just arrived (before this tick's sample). dir = unit vector user
     * to victim. wall = a block right behind the victim; other = someone else may have hit it at the same time;
     * burning = on fire (fire / lava hurts have no knockback); extra = the victim's ping in ticks (its knockback
     * shows up that much later). The test window starts now and lasts 20 + extra ticks.
     */
    public void userHit(double dirX, double dirZ, boolean wall, boolean other, boolean burning, int extra) {
        if (velOpen) {
            // cut short by the next hit: judged only when the knockback had time to show, else thrown away
            if (size > 0 && at(0).tick - velStart >= 8 + velExtra) Checks.velocityFinish(this);
            velOpen = false;
        }
        if (size == 0 || wall || other || burning) return;
        Sample s = at(0);
        // falling: the hurt may be fall damage (no knockback)
        Sample before = atTick(s.tick - 10);
        if (before == null || before.y - s.y > 1.0) return;
        velOpen = true;
        velStart = s.tick;
        velExtra = Math.max(0, Math.min(15, extra));
        velDirX = dirX;
        velDirZ = dirZ;
        velX = s.x;
        velY = s.y;
        velZ = s.z;
        velBadEnv = s.liquid || s.climb || s.web || s.riding;
    }

    // ---------------------------------------------------------------- results

    public boolean flagged(Check c) {
        return flagged[c.ordinal()];
    }

    public float vl(Check c) {
        return vl[c.ordinal()];
    }

    public String evidenceTemplate(Check c) {
        return evText[c.ordinal()];
    }

    public Object[] evidenceArgs(Check c) {
        return evArgs[c.ordinal()];
    }
}
