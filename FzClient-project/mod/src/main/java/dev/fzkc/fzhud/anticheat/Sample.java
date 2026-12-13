package dev.fzkc.fzhud.anticheat;

/**
 * What the checks see of one other player in one client tick: the entity's own client-side fields, read at the
 * start of the tick (the same fields Mellow reads). Filled by AntiCheat from the EntityOtherPlayerMP, or by the
 * self test's Puppet (vanilla EntityOtherPlayerMP behaviour played from packets).
 */
public final class Sample {
    /** posX / posY / posZ (the smoothed position that is drawn) and prevPosX / Y / Z. */
    public double x, y, z, prevX, prevY, prevZ;
    /** rotationYaw and rotationPitch. */
    public float yaw, pitch;
    public float swingProgress;
    public boolean swinging;
    public boolean sneak, sprint;
    /** isBlocking() (using a sword) and isUsingItem(). */
    public boolean blocking, using;
    public int hurtTime;
    public boolean riding;
    /** The held item's numeric id (0 = empty hand). */
    public int itemId;
    /** The held item is a sword / food or a bow / a block (ItemBlock). */
    public boolean sword, foodOrBow, block;

    public void clear() {
        x = y = z = prevX = prevY = prevZ = 0;
        yaw = pitch = swingProgress = 0f;
        swinging = sneak = sprint = blocking = using = riding = sword = foodOrBow = block = false;
        hurtTime = 0;
        itemId = 0;
    }
}
