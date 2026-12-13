package dev.fzkc.fzhud.anticheat;

/**
 * What was seen of one other player in one client tick. The objects live in Track's ring and are reused (no garbage
 * per tick). The position is the raw server position (serverPosX / 32), not the smoothed one that is drawn.
 */
public final class Sample {
    public int tick;
    public double x, y, z;
    /** Head yaw (where the player looks) and pitch. */
    public float yaw, pitch;
    /** A move or look packet arrived for this player since the last sample. */
    public boolean updated;
    /** The on-ground bit of the last move packet (the player's own claim, only used together with real blocks). */
    public boolean pktGround;
    public boolean sprint, sneak, using;
    /** Held item: 0 none, 1 sword, 2 food / potion / milk, 3 bow, 4 anything else. */
    public byte held;
    /** Size of the held stack (0 = empty hand): a finished eat takes one away. */
    public byte heldCount;
    /** The held item is a block (an ItemBlock: wool, clay, wood...). */
    public boolean heldBlock;

    // ---- surroundings (worked out by AntiCheat from the world; set directly by the self test)
    /** Something solid right under the feet (within 0.25 under any corner of the box). */
    public boolean support;
    /** Something solid within 1.0 under any corner. */
    public boolean supportNear;
    /** Ice, packed ice or slime under the player. */
    public boolean slippery;
    public boolean liquid, climb, web, riding;
    /** A block over the head, 2 to 2.6 above the feet (sprint-jumping under it is faster). */
    public boolean ceiling;
    /** Another entity's box right under the player (standing on a head, a boat, an armor stand). */
    public boolean entityBelow;
    /** The blocks under the player are loaded (not an empty, not yet received chunk). */
    public boolean loaded = true;
    /** Movement speed factor from effects (1 = none, Speed II = 1.4), without sprinting. */
    public float speedMul = 1f;

    void copy(Sample o) {
        tick = o.tick;
        x = o.x; y = o.y; z = o.z;
        yaw = o.yaw; pitch = o.pitch;
        updated = o.updated; pktGround = o.pktGround;
        sprint = o.sprint; sneak = o.sneak; using = o.using; held = o.held; heldCount = o.heldCount; heldBlock = o.heldBlock;
        support = o.support; supportNear = o.supportNear; slippery = o.slippery;
        liquid = o.liquid; climb = o.climb; web = o.web; riding = o.riding; ceiling = o.ceiling;
        entityBelow = o.entityBelow; loaded = o.loaded; speedMul = o.speedMul;
    }

    /** Clears it for the next tick (the self test and AntiCheat fill one Sample again and again). */
    public void clear() {
        updated = pktGround = sprint = sneak = using = false;
        held = 0;
        heldCount = 0;
        heldBlock = false;
        support = supportNear = slippery = liquid = climb = web = riding = entityBelow = ceiling = false;
        loaded = true;
        speedMul = 1f;
    }
}
