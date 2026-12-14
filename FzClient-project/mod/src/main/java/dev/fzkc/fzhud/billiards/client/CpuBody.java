package dev.fzkc.fzhud.billiards.client;

import com.mojang.authlib.GameProfile;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * The CPU's body: a client-only player entity (negative id, only this game sees it) that walks to its spot behind
 * the cue ball and leans over the table while aiming. Cosmetic only ("CPUの姿を表示").
 * Ported from FBW Nametag Overlay 1.77 by Fuzuki_flan17 (the same author).
 * The skin (textures/billiards/cpu.png) is the same mod's futtaku/textures/entity/cpu.png.
 */
public final class CpuBody {
    private static final int FIRST_ID = -2027000;
    private static final ResourceLocation SKIN = new ResourceLocation("fzclient", "textures/billiards/cpu.png");
    private static Body body;
    private static int nextId = FIRST_ID;

    private CpuBody() {}

    public static Body get() {
        return body;
    }

    public static Body spawn(String name, double x, double y, double z, float yaw) {
        Minecraft mc = Minecraft.getMinecraft();
        if (body != null && !body.entity.isDead && body.entity.worldObj == mc.theWorld) return body;
        if (body != null) remove();
        if (mc.theWorld == null) return null;
        GameProfile profile = new GameProfile(UUID.nameUUIDFromBytes(("cpu-body:" + name).getBytes(StandardCharsets.UTF_8)), name);
        SkinnedBody e = new SkinnedBody(mc.theWorld, profile);
        e.getDataWatcher().updateObject(10, (byte) 127);   // every skin layer on
        int id = nextId--;
        e.setEntityId(id);
        e.setLocationAndAngles(x, y, z, yaw, 0.0f);
        e.prevPosX = e.lastTickPosX = x;
        e.prevPosY = e.lastTickPosY = y;
        e.prevPosZ = e.lastTickPosZ = z;
        e.setRotationYawHead(yaw);
        e.renderYawOffset = e.prevRenderYawOffset = yaw;
        e.onGround = true;
        mc.theWorld.addEntityToWorld(id, e);
        body = new Body(e, x, y, z, yaw);
        return body;
    }

    public static void remove() {
        Body b = body;
        body = null;
        Minecraft mc = Minecraft.getMinecraft();
        if (b != null && mc.theWorld != null && b.entity.worldObj == mc.theWorld) mc.theWorld.removeEntityFromWorld(b.entity.getEntityId());
    }

    /** World gone (disconnect): the entity went with it. */
    public static void forget() {
        body = null;
        nextId = FIRST_ID;
    }

    public static boolean isBody(net.minecraft.entity.Entity e) {
        return body != null && body.entity == e;
    }

    public static void apply(Body b) {
        EntityOtherPlayerMP e = b.entity;
        if (e.ticksExisted != b.lastTickCount) {
            b.lastTickCount = e.ticksExisted;
            b.staleTicks = 0;
        } else {
            ++b.staleTicks;
        }
        if (b.staleTicks < 4) {
            e.setPositionAndRotation2(b.x, b.y, b.z, b.yaw, b.pitch, 3, false);
            e.setRotationYawHead(b.yaw);
        } else {
            // not ticked by the world (some servers' worlds): move it directly
            e.prevPosX = e.lastTickPosX = e.posX;
            e.prevPosY = e.lastTickPosY = e.posY;
            e.prevPosZ = e.lastTickPosZ = e.posZ;
            e.prevRotationYaw = e.rotationYaw;
            e.prevRotationPitch = e.rotationPitch;
            e.prevRotationYawHead = e.rotationYawHead;
            e.prevRenderYawOffset = e.renderYawOffset;
            e.setPosition(b.x, b.y, b.z);
            e.rotationYaw = b.yaw;
            e.rotationPitch = b.pitch;
            e.setRotationYawHead(b.yaw);
            e.renderYawOffset = b.yaw;
        }
    }

    public static void warp(Body b, double x, double z) {
        Minecraft mc = Minecraft.getMinecraft();
        b.x = x;
        b.z = z;
        if (mc.theWorld != null) b.y = groundNear(mc, x, z, b.y);
    }

    public static void face(Body b, double tx, double tz) {
        double dx = tx - b.x;
        double dz = tz - b.z;
        if (dx * dx + dz * dz > 1.0E-4) b.yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
    }

    /** One step toward the spot (around blocks when it can); true once there. */
    public static boolean walkToward(Body b, double tx, double tz, double speed) {
        Minecraft mc = Minecraft.getMinecraft();
        double dx = tx - b.x;
        double dz = tz - b.z;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d < 0.15) return true;
        double step = Math.min(speed, d);
        double heading = Math.atan2(dz, dx);
        double[] turns = {0.0, 35.0, 70.0, 105.0};
        for (int t = 0; t < turns.length; ++t) {
            int[] signs = t == 0 ? new int[]{1} : new int[]{b.side, -b.side};
            for (int sign : signs) {
                double a = heading + Math.toRadians(turns[t] * sign);
                double nx = b.x + Math.cos(a) * step;
                double nz = b.z + Math.sin(a) * step;
                double ny = mc.theWorld == null ? b.y : standY(mc, nx, nz, b.y);
                if (Double.isNaN(ny)) continue;
                b.x = nx;
                b.z = nz;
                b.y = ny;
                if (t > 0) b.side = sign;
                b.yaw = (float) (Math.toDegrees(a) - 90.0);
                return false;
            }
        }
        double nx = b.x + Math.cos(heading) * step;
        double nz = b.z + Math.sin(heading) * step;
        b.y = mc.theWorld == null ? b.y : groundNear(mc, nx, nz, b.y);
        b.x = nx;
        b.z = nz;
        b.yaw = (float) (Math.toDegrees(heading) - 90.0);
        return false;
    }

    public static double standY(Minecraft mc, double x, double z, double fromY) {
        int bx = MathHelper.floor_double(x);
        int bz = MathHelper.floor_double(z);
        int base = MathHelper.floor_double(fromY + 0.01);
        for (int y = base + 1; y >= base - 3; --y) {
            BlockPos feet = new BlockPos(bx, y, bz);
            BlockPos below = feet.down();
            IBlockState ground = mc.theWorld.getBlockState(below);
            if (ground.getBlock().getMaterial().isLiquid()) return Double.NaN;
            AxisAlignedBB box = collision(mc, below, ground);
            if (box != null && open(mc, feet) && open(mc, feet.up())) {
                double top = box.maxY;
                return top - fromY > 1.1 ? Double.NaN : top;
            }
            if (open(mc, feet) || y > base) continue;
            return Double.NaN;
        }
        return Double.NaN;
    }

    public static double groundNear(Minecraft mc, double x, double z, double fromY) {
        for (int up = 3; up >= -3; --up) {
            double y = standY(mc, x, z, fromY + up);
            if (!Double.isNaN(y)) return y;
        }
        return fromY;
    }

    private static AxisAlignedBB collision(Minecraft mc, BlockPos pos, IBlockState state) {
        try {
            Block block = state.getBlock();
            return block.getCollisionBoundingBox(mc.theWorld, pos, state);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean open(Minecraft mc, BlockPos pos) {
        IBlockState state = mc.theWorld.getBlockState(pos);
        return !state.getBlock().getMaterial().isLiquid() && collision(mc, pos, state) == null;
    }

    public static final class Body {
        public final EntityOtherPlayerMP entity;
        public double x, y, z;
        public float yaw, pitch;
        int side = 1;
        int lastTickCount = -1;
        int staleTicks = 0;

        Body(EntityOtherPlayerMP entity, double x, double y, double z, float yaw) {
            this.entity = entity;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
        }
    }

    private static final class SkinnedBody extends EntityOtherPlayerMP {
        SkinnedBody(World world, GameProfile profile) {
            super(world, profile);
        }

        @Override public boolean hasSkin() { return true; }

        @Override public ResourceLocation getLocationSkin() { return SKIN; }

        @Override public String getSkinType() { return "slim"; }

        @Override public ResourceLocation getLocationCape() { return null; }

        // only drawn: never the crosshair target (a click would send its fake id to the server) and never pushes or is pushed
        @Override public boolean canBeCollidedWith() { return false; }

        @Override public boolean canBePushed() { return false; }

        @Override public void applyEntityCollision(net.minecraft.entity.Entity e) {}
    }
}
