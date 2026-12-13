package dev.fzkc.fzhud.anticheat;

import java.util.UUID;

/**
 * Everything remembered about one other player for the checks (see Checks): the last 20 positions, the edges of
 * swinging / sneaking / blocking, the running state of each check and the violation levels (they only go up).
 * Plain Java so the self tests can drive it without a world.
 */
public final class Track {
    static final int HIST = 20;
    static final int CROUCHES = 10;
    static final int AB_RECORDS = 20;

    public final UUID id;
    public String name;
    public int entityId;
    /** The entity object this state belongs to; a new object (re-spawn) starts a new Track, like Mellow. */
    java.lang.ref.WeakReference<Object> entity = new java.lang.ref.WeakReference<Object>(null);
    int lastSeen;

    // ---- position history (oldest dropped first): x, y, z and the time in ms
    final double[] hx = new double[HIST], hy = new double[HIST], hz = new double[HIST];
    final long[] ht = new long[HIST];
    int hHead = -1, hSize;
    /** prevPosX / Y / Z of the last sample. */
    double lastX, lastY, lastZ;

    // ---- edges
    boolean wasSwinging, wasSneaking, wasBlocking;
    int lastSwingTick, crouchStart, crouchEnd;
    /** Crouch lengths in ticks, newest first. */
    final int[] crouchDur = new int[CROUCHES];
    int crouchN;
    long blockStart;

    // ---- NoSlow
    boolean nsActive;
    long nsStart;

    // ---- AutoBlock: swings seen (time, blocking before, blocking after: -1 not known yet, 0 no, 1 yes)
    final long[] abTime = new long[AB_RECORDS];
    final boolean[] abBefore = new boolean[AB_RECORDS];
    final byte[] abAfter = new byte[AB_RECORDS];
    int abHead = -1, abSize;
    boolean abAny;
    long abLastSwing;

    // ---- Eagle
    int egPattern, egLastTick, egConsecutive;

    // ---- Scaffold: the last kind found (0 none, 1 tower, 2 horizontal), when, and how many in a row
    int scType, scTick, scConsecutive;

    final double[] vl = new double[Check.ALL.length];

    public Track(UUID id, String name, int entityId, int tick) {
        this.id = id;
        this.name = name;
        this.entityId = entityId;
        this.lastSeen = tick;
    }

    void addPos(double x, double y, double z, long now) {
        hHead = (hHead + 1) % HIST;
        hx[hHead] = x;
        hy[hHead] = y;
        hz[hHead] = z;
        ht[hHead] = now;
        if (hSize < HIST) hSize++;
    }

    /** Index of the position back steps before the newest (0 = newest). Only valid for back < hSize. */
    int pos(int back) {
        return (hHead - back + HIST * 2) % HIST;
    }

    void addCrouch(int len) {
        System.arraycopy(crouchDur, 0, crouchDur, 1, CROUCHES - 1);
        crouchDur[0] = len;
        if (crouchN < CROUCHES) crouchN++;
    }

    void addSwingRecord(long now, boolean before) {
        abHead = (abHead + 1) % AB_RECORDS;
        abTime[abHead] = now;
        abBefore[abHead] = before;
        abAfter[abHead] = -1;
        if (abSize < AB_RECORDS) abSize++;
    }

    public double vl(Check c) {
        return vl[c.ordinal()];
    }
}
