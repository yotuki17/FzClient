package dev.fzkc.fzhud.anticheat;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.ai.attributes.IAttributeInstance;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBow;
import net.minecraft.item.ItemBucketMilk;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemPotion;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.network.play.server.S14PacketEntity;
import net.minecraft.network.play.server.S18PacketEntityTeleport;
import net.minecraft.network.play.server.S19PacketEntityStatus;
import net.minecraft.network.play.server.S1CPacketEntityMetadata;
import net.minecraft.entity.DataWatcher;
import net.minecraft.network.play.server.S27PacketExplosion;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraft.world.WorldSettings;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.opengl.GL11;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Overlay "チート検知": watches the other players in your game and flags the ones that move or fight in ways a
 * legit 1.8 client cannot (see Checks). Shown as tags in the tab list, a mark over the nametag and one chat line
 * per player and check.
 *
 * Observation only: nothing is ever sent (no packets, no chat, no commands; the chat line's button only types
 * "/wdr name" into the chat box), and nothing changes your own movement or combat. Invisible players, spectators,
 * NPCs (no tab entry / UUID version 2) and you yourself are never watched; the nametag mark follows the same rules
 * as the nametag (Nametags.canRender), so nothing is shown that the game hides. Flags live in memory only and
 * are forgotten on a world change (or when the game closes, with "keep").
 */
public final class AntiCheat implements Params.Listener {
    public static final AntiCheat INSTANCE = new AntiCheat();

    private AntiCheat() {}

    /** Watching right now (Overlay + master switch on, in a Hypixel game). The packet hooks return at once when false. */
    public static volatile boolean ACTIVE;
    /** Dev test only: watch in single player too. */
    public static boolean devForce;
    /** True while the FzClient tab list asks for names (it adds the tags itself; the vanilla tab list gets them from a mixin). */
    public static boolean inFzTab;

    private static final UUID SPRINT_ID = UUID.fromString("662A6B8D-DA3E-4C1C-8813-96EA6097278D");
    private static final String[] PVP_TITLES = {"BED WARS", "BEDWARS", "SKYWARS", "SKY WARS", "DUELS", "UHC", "MEGA WALLS",
            "BLITZ", "PIT", "BRIDGE", "WARLORDS", "SMASH", "COPS AND CRIMS", "MURDER"};
    /**
     * Modes (sidebar title or Hypixel mode name) with abilities, kits, knockback resistance or custom knockback: only
     * AutoBlock, NoSlow and KillAura are judged there.
     */
    private static final String[] SPECIAL = {"ULTIMATE", "LUCKY", "DREAM", "RUSH", "ARMED", "SWAP", "ONEBLOCK", "ONE BLOCK",
            "VOIDLESS", "UNDERWORLD", "CASTLE", "MEGA WALLS", "SMASH", "WARLORDS", "PIT", "BLITZ", "MW_", "COMBO", "_OP_",
            "COPS AND CRIMS", "MURDER"};

    static int tick;
    private static int worldTick, pauseUntil, userActiveTick = -1000, gameCheckTick = -1000;
    private static long lastNanos;
    private static boolean pvpGame, special;
    private static World lastWorld;

    private static final Map<Integer, Track> TRACKS = new HashMap<Integer, Track>();
    /** Last swing tick of every other player (also the ones not watched: they can be the real attacker). */
    private static final Map<Integer, Integer> SWINGS = new HashMap<Integer, Integer>();
    private static final Map<Integer, Integer> HURT_AT = new HashMap<Integer, Integer>();
    /** Players with a move / look packet since the last tick. */
    private static final Set<Integer> MOVED = new HashSet<Integer>();
    /** Players whose "using an item" bit was seen off in a metadata packet this tick (even if it is back on now). */
    private static final Set<Integer> USE_OFF = new HashSet<Integer>();
    private static final Params PARAMS = new Params();
    private static final Sample SAMPLE = new Sample();

    // the user's last melee hit on another player (for Velocity)
    private static int pendTarget = -1, pendTick;
    private static double pendX, pendZ;
    /** The user's last click on another player (any click: its hurts are never credited to someone else). */
    private static int clickTarget = -1, clickTick = -1000;

    /** A flagged player: kept by tab UUID. */
    static final class Flag {
        String name;
        final EnumSet<Check> checks = EnumSet.noneOf(Check.class);
        final Map<Check, String> evText = new EnumMap<Check, String>(Check.class);
        final Map<Check, Object[]> evArgs = new EnumMap<Check, Object[]>(Check.class);
    }

    /** At most FLAGS_MAX players (oldest dropped first; only reached with "keep" in a long session). */
    private static final int FLAGS_MAX = 500;
    private static final Map<UUID, Flag> FLAGS = new LinkedHashMap<UUID, Flag>();
    private static final Set<String> ALERTED = new HashSet<String>();
    private static final ArrayDeque<Object[]> QUEUE = new ArrayDeque<Object[]>();
    private static int alertsThisWorld, lastAlertTick = -1000;

    // dev test numbers
    static int devAlertLines, devUseOffs;
    static IChatComponent devLastLine;
    static long devNanos, devTicks;

    // ================================================================ tick

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        long t0 = System.nanoTime();
        try {
            if (mc.theWorld != lastWorld) worldChanged(mc);
            boolean on = Modules.stats.enabled && Modules.cheatOn.get() && mc.theWorld != null && mc.thePlayer != null
                    && mc.getNetHandler() != null;
            if (on && !devForce) on = dev.fzkc.fzhud.stats.Stats.onHypixel() && !dev.fzkc.fzhud.stats.Stats.lobby && game(mc);
            else if (on) game(mc);
            if (!on) {
                if (ACTIVE) {
                    ACTIVE = false;
                    TRACKS.clear();
                    MOVED.clear();
                    USE_OFF.clear();
                }
                lastNanos = 0;
                // switched off: the alerts still waiting are dropped (they may come again later)
                if (!featureOn()) dropQueue();
                flushAlerts(mc);
                return;
            }
            ACTIVE = true;
            worldTick++;
            // this client or the server lagging: judge nothing for 2 s
            if (lastNanos != 0 && t0 - lastNanos > 250_000_000L) pauseUntil = tick + 40;
            lastNanos = t0;
            if (dev.fzkc.fzhud.util.Tracker.tpsValue() < 17f) pauseUntil = tick + 40;
            EntityPlayerSP me = mc.thePlayer;
            if (me.isSwingInProgress || mc.gameSettings.keyBindUseItem.isKeyDown()) userActiveTick = tick;
            fillParams();
            run(mc);
            flushAlerts(mc);
        } finally {
            tick++;
            if (ACTIVE) {
                devNanos += System.nanoTime() - t0;
                devTicks++;
            }
        }
    }

    private static void worldChanged(Minecraft mc) {
        lastWorld = mc.theWorld;
        TRACKS.clear();
        SWINGS.clear();
        HURT_AT.clear();
        MOVED.clear();
        USE_OFF.clear();
        worldTick = 0;
        pendTarget = -1;
        clickTarget = -1;
        gameCheckTick = -1000;
        dropQueue();
        alertsThisWorld = 0;
        if (!Modules.cheatKeep.get()) {
            FLAGS.clear();
            ALERTED.clear();
        }
    }

    private static boolean featureOn() {
        return Modules.stats.enabled && Modules.cheatOn.get();
    }

    /** Forgets the alerts not shown yet, so they can be shown when the player is flagged again. */
    private static void dropQueue() {
        for (Object[] a : QUEUE) ALERTED.remove(a[0] + ":" + ((Check) a[1]).code);
        QUEUE.clear();
    }

    /** Is this a PvP game (sidebar title), and one with abilities that build or move for you? Asked once a second. */
    private static boolean game(Minecraft mc) {
        if (tick - gameCheckTick < 20) return pvpGame;
        gameCheckTick = tick;
        ScoreObjective o = mc.theWorld.getScoreboard().getObjectiveInDisplaySlot(1);
        String title = o == null ? "" : EnumChatFormatting.getTextWithoutFormattingCodes(o.getDisplayName());
        title = title == null ? "" : title.toUpperCase(Locale.ROOT);
        String raw = dev.fzkc.fzhud.stats.Stats.rawMode;
        raw = raw == null ? "" : raw.toUpperCase(Locale.ROOT);
        pvpGame = false;
        for (String s : PVP_TITLES) if (title.contains(s)) pvpGame = true;
        special = false;
        for (String s : SPECIAL) if (raw.contains(s) || title.contains(s)) special = true;
        return pvpGame;
    }

    private static void fillParams() {
        PARAMS.level = Modules.cheatLevel.get();
        for (Check c : Check.ALL) PARAMS.on[c.ordinal()] = enabled(c);
        PARAMS.special = special && !devForce;
        PARAMS.judge = tick >= pauseUntil && worldTick > 100;
        PARAMS.listener = INSTANCE;
    }

    static boolean enabled(Check c) {
        switch (c) {
            case AUTOBLOCK: return Modules.cheatAutoBlock.get();
            case NOSLOW: return Modules.cheatNoSlow.get();
            case SCAFFOLD: return Modules.cheatScaffold.get();
            case OMNISPRINT: return Modules.cheatOmni.get();
            case VELOCITY: return Modules.cheatVelocity.get();
            case SPEED: return Modules.cheatSpeed.get();
            case FLY: return Modules.cheatFly.get();
            case KILLAURA: return Modules.cheatAura.get();
            default: return false;
        }
    }

    private static void run(Minecraft mc) {
        NetHandlerPlayClient nh = mc.getNetHandler();
        UUID self = mc.thePlayer.getUniqueID();
        World w = mc.theWorld;
        for (EntityPlayer pl : w.playerEntities) {
            if (!(pl instanceof EntityOtherPlayerMP)) continue;
            EntityOtherPlayerMP p = (EntityOtherPlayerMP) pl;
            int id = p.getEntityId();
            if (!watchable(p, nh, self)) continue;   // not fed: when it comes back it starts over (warm-up)
            Track t = TRACKS.get(id);
            if (t == null || !t.id.equals(p.getUniqueID())) {
                t = new Track(p.getUniqueID(), p.getName(), id, tick);
                TRACKS.put(id, t);
            } else if (t.lastSeen < tick - 1) {
                t.restart(tick);
            }
            Sample s = SAMPLE;
            s.clear();
            s.tick = tick;
            s.x = p.serverPosX / 32.0;
            s.y = p.serverPosY / 32.0;
            s.z = p.serverPosZ / 32.0;
            s.yaw = p.rotationYawHead;
            s.pitch = p.rotationPitch;
            s.updated = MOVED.contains(id);
            s.pktGround = p.onGround;
            s.sprint = p.isSprinting();
            s.sneak = p.isSneaking();
            s.using = p.isEating() && !USE_OFF.contains(id);
            s.held = held(p.getHeldItem());
            s.speedMul = speedMul(p);
            s.riding = p.ridingEntity != null;
            if (!s.updated && t.size > 0 && t.at(0).tick == tick - 1) {
                // not moved: the surroundings are the same as last tick
                Sample o = t.at(0);
                s.support = o.support;
                s.supportNear = o.supportNear;
                s.slippery = o.slippery;
                s.liquid = o.liquid;
                s.climb = o.climb;
                s.web = o.web;
                s.ceiling = o.ceiling;
                s.loaded = o.loaded;
            } else {
                probe(w, p, s);
            }
            s.entityBelow = t.flyRun >= 10 && PARAMS.on(Check.FLY) && entityBelow(w, p, s);
            Checks.tick(t, s, PARAMS);
        }
        MOVED.clear();
        USE_OFF.clear();
        if (tick % 20 == 0) {
            for (Iterator<Track> it = TRACKS.values().iterator(); it.hasNext(); ) if (it.next().lastSeen < tick - 100) it.remove();
            for (Iterator<Integer> it = SWINGS.values().iterator(); it.hasNext(); ) if (it.next() < tick - 100) it.remove();
            for (Iterator<Integer> it = HURT_AT.values().iterator(); it.hasNext(); ) if (it.next() < tick - 100) it.remove();
        }
    }

    /** Never watched: you, NPCs, spectators, invisible / sleeping / dead / riding players. */
    private static boolean watchable(EntityOtherPlayerMP p, NetHandlerPlayClient nh, UUID self) {
        UUID id = p.getUniqueID();
        if (id == null || id.equals(self) || id.version() == 2) return false;
        NetworkPlayerInfo info = nh.getPlayerInfo(id);
        if (info == null || info.getGameType() == WorldSettings.GameType.SPECTATOR) return false;
        return !p.isInvisible() && !p.isSpectator() && !p.isPlayerSleeping() && !p.isDead && p.getHealth() > 0f
                && p.ridingEntity == null;
    }

    private static byte held(ItemStack st) {
        if (st == null) return 0;
        Item i = st.getItem();
        if (i instanceof ItemSword) return 1;
        if (i instanceof ItemFood || i instanceof ItemPotion || i instanceof ItemBucketMilk) return 2;
        if (i instanceof ItemBow) return 3;
        return 4;
    }

    /** Speed factor from effects, without sprinting (1 = none). Any visible effect counts as at least Speed II. */
    private static float speedMul(EntityOtherPlayerMP p) {
        float m = 1f;
        IAttributeInstance a = p.getEntityAttribute(SharedMonsterAttributes.movementSpeed);
        if (a != null) {
            double v = a.getAttributeValue();
            if (a.getModifier(SPRINT_ID) != null) v /= 1.3;
            m = (float) Math.max(1.0, Math.min(3.0, v / 0.1));
        }
        if (p.getDataWatcher().getWatchableObjectInt(7) != 0) m = Math.max(m, 1.45f);
        return m;
    }

    // ================================================================ surroundings

    private static boolean solid(World w, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        IBlockState st = w.getBlockState(pos);
        Block b = st.getBlock();
        return b.getMaterial() != Material.air && b.getCollisionBoundingBox(w, pos, st) != null;
    }

    /** Something solid at height y under any corner of a player's box at x, z. */
    private static boolean solidCorners(World w, double x, double y, double z) {
        int by = floor(y);
        int x0 = floor(x - 0.33), x1 = floor(x + 0.33), z0 = floor(z - 0.33), z1 = floor(z + 0.33);
        if (solid(w, x0, by, z0)) return true;
        if (x1 != x0 && solid(w, x1, by, z0)) return true;
        if (z1 != z0 && solid(w, x0, by, z1)) return true;
        return x1 != x0 && z1 != z0 && solid(w, x1, by, z1);
    }

    private static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    private static void probe(World w, EntityOtherPlayerMP p, Sample s) {
        s.loaded = w.isBlockLoaded(new BlockPos(floor(s.x), floor(s.y - 1), floor(s.z)), false);
        s.support = solidCorners(w, s.x, s.y - 0.01, s.z) || solidCorners(w, s.x, s.y - 0.25, s.z);
        s.supportNear = s.support || solidCorners(w, s.x, s.y - 0.5, s.z) || solidCorners(w, s.x, s.y - 1.0, s.z);
        s.slippery = w.getBlockState(new BlockPos(floor(s.x), floor(s.y - 0.5), floor(s.z))).getBlock().slipperiness > 0.7f;
        s.liquid = p.isInWater() || p.isInLava();
        s.climb = p.isOnLadder();
        s.ceiling = solidCorners(w, s.x, s.y + 2.05, s.z) || solidCorners(w, s.x, s.y + 2.6, s.z);
        // webs and liquids anywhere in the 0.6 x 1.8 box (the game slows a player in a web touching any part of it)
        int x0 = floor(s.x - 0.3), x1 = floor(s.x + 0.3), z0 = floor(s.z - 0.3), z1 = floor(s.z + 0.3);
        int y0 = floor(s.y), y1 = floor(s.y + 1.8);
        for (int bx = x0; bx <= x1; bx++) {
            for (int bz = z0; bz <= z1; bz++) {
                for (int by = y0; by <= y1; by++) {
                    Block b = w.getBlockState(new BlockPos(bx, by, bz)).getBlock();
                    if (b == Blocks.web) s.web = true;
                    else if (b.getMaterial().isLiquid()) s.liquid = true;
                }
            }
        }
    }

    private static boolean entityBelow(World w, EntityOtherPlayerMP p, Sample s) {
        AxisAlignedBB bb = new AxisAlignedBB(s.x - 0.35, s.y - 1.2, s.z - 0.35, s.x + 0.35, s.y + 0.1, s.z + 0.35);
        return !w.getEntitiesWithinAABBExcludingEntity(p, bb).isEmpty();
    }

    // ================================================================ packets (main thread only)

    private static boolean live() {
        return ACTIVE && Minecraft.getMinecraft().isCallingFromMinecraftThread() && Minecraft.getMinecraft().theWorld != null;
    }

    public static void onMove(S14PacketEntity p) {
        if (!live()) return;
        Entity e = p.getEntity(Minecraft.getMinecraft().theWorld);
        if (e instanceof EntityOtherPlayerMP) MOVED.add(e.getEntityId());
    }

    public static void onTeleport(S18PacketEntityTeleport p) {
        if (!live()) return;
        Entity e = Minecraft.getMinecraft().theWorld.getEntityByID(p.getEntityId());
        if (!(e instanceof EntityOtherPlayerMP)) return;
        MOVED.add(e.getEntityId());
        // the server also re-sends the position now and then: only a real jump counts as a teleport
        double dx = p.getX() - e.serverPosX, dy = p.getY() - e.serverPosY, dz = p.getZ() - e.serverPosZ;
        if (dx * dx + dy * dy + dz * dz > 32 * 32) {
            Track t = TRACKS.get(e.getEntityId());
            if (t != null) t.teleport(tick);
        }
    }

    public static void onAnimation(int entityId, int type) {
        if (!live()) return;
        if (type == 0) {
            SWINGS.put(entityId, tick);
            Track t = TRACKS.get(entityId);
            if (t != null) t.swing(tick);
        } else if (type == 1) {
            hurt(Minecraft.getMinecraft().theWorld.getEntityByID(entityId));
        }
    }

    /** The "using an item" bit (flags at index 0, 0x10) seen off: a short block-hit gap is kept even when bunched. */
    public static void onMetadata(S1CPacketEntityMetadata p) {
        if (!live() || p.func_149376_c() == null || !TRACKS.containsKey(p.getEntityId())) return;
        for (DataWatcher.WatchableObject o : p.func_149376_c()) {
            if (o.getDataValueId() == 0 && o.getObject() instanceof Byte && ((Byte) o.getObject() & 0x10) == 0) {
                USE_OFF.add(p.getEntityId());
                devUseOffs++;
            }
        }
    }

    public static void onStatus(S19PacketEntityStatus p) {
        if (!live() || p.getOpCode() != 2) return;
        hurt(p.getEntity(Minecraft.getMinecraft().theWorld));
    }

    /** A velocity packet for another player: something pushed it (explosion, rod, launch pad, ability). */
    public static void onVelocity(S12PacketEntityVelocity p) {
        if (!live()) return;
        Track t = TRACKS.get(p.getEntityID());
        if (t != null) t.hurt(tick);
    }

    /** Explosions push everyone near (fireball / TNT jumps), even without damage. */
    public static void onExplosion(S27PacketExplosion p) {
        if (!live()) return;
        for (Track t : TRACKS.values()) {
            if (t.size == 0) continue;
            Sample s = t.at(0);
            double dx = s.x - p.getX(), dy = s.y - p.getY(), dz = s.z - p.getZ();
            if (dx * dx + dy * dy + dz * dz < 12 * 12) t.hurt(tick);
        }
    }

    private static void hurt(Entity v) {
        if (!(v instanceof EntityPlayer)) return;
        int id = v.getEntityId();
        Integer last = HURT_AT.get(id);
        if (last != null && last == tick) return;
        HURT_AT.put(id, tick);
        Minecraft mc = Minecraft.getMinecraft();
        Track vt = TRACKS.get(id);
        if (vt != null) vt.hurt(tick);
        double vx = v.serverPosX / 32.0, vz = v.serverPosZ / 32.0;
        if (v == mc.thePlayer) {
            vx = v.posX;
            vz = v.posZ;
        }
        // who hit it? only other players that swung in the last 3 ticks, close, and looking at it
        int cand = 0;
        Track only = null;
        float onlyBearing = 0f;
        for (EntityPlayer a : mc.theWorld.playerEntities) {
            if (a == v || !(a instanceof EntityOtherPlayerMP)) continue;
            Integer sw = SWINGS.get(a.getEntityId());
            if (sw == null || sw < tick - 3) continue;
            double dx = vx - a.serverPosX / 32.0, dz = vz - a.serverPosZ / 32.0;
            if (dx * dx + dz * dz > 4.8 * 4.8) continue;
            float bearing = (float) Math.toDegrees(Math.atan2(-dx, dz));
            if (Math.abs(Checks.wrap(bearing - a.rotationYawHead)) > 60f) continue;
            cand++;
            only = TRACKS.get(a.getEntityId());
            onlyBearing = bearing;
        }
        boolean user = false;
        if (pendTarget == id) {
            int ping = 0;
            NetworkPlayerInfo mine = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
            if (mine != null) ping = Math.max(0, Math.min(15, mine.getResponseTime() / 50));
            if (tick - pendTick <= 4 + ping) {
                user = true;
                if (vt != null && tick > pendTick) userHit(mc, vt, v, cand > 0);
                pendTarget = -1;
            }
        }
        // fire / lava hurts and the user's own late hits are nobody's melee hit
        if (user || v.isBurning() || (clickTarget == id && tick - clickTick <= 20)) return;
        if (cand == 1 && only != null) only.hitLanded(tick, id, onlyBearing);
    }

    private static void userHit(Minecraft mc, Track vt, Entity v, boolean other) {
        Sample at = vt.atTick(pendTick);
        if (at == null) return;
        int vPing = 0;
        NetworkPlayerInfo vi = mc.getNetHandler().getPlayerInfo(vt.id);
        if (vi != null) vPing = Math.max(0, vi.getResponseTime()) / 50;
        double dx = at.x - pendX, dz = at.z - pendZ, d = Math.sqrt(dx * dx + dz * dz);
        if (d < 0.05) return;
        dx /= d;
        dz /= d;
        World w = mc.theWorld;
        boolean wall = false;
        for (int k = 1; k <= 3 && !wall; k++) {
            double r = 0.3 * k;
            double[][] pts = {{at.x + dx * r, at.z + dz * r}, {at.x + Math.signum(dx) * r, at.z}, {at.x, at.z + Math.signum(dz) * r}};
            for (double[] q : pts) {
                if (solid(w, floor(q[0]), floor(at.y + 0.2), floor(q[1])) || solid(w, floor(q[0]), floor(at.y + 1.4), floor(q[1]))) {
                    wall = true;
                    break;
                }
            }
        }
        vt.userHit(dx, dz, wall, other, v.isBurning(), vPing);
    }

    /** A block changed (called before the world has it): blocks appearing under one player's feet feed Scaffold. */
    public static void onBlock(BlockPos pos, IBlockState now) {
        if (!live() || TRACKS.isEmpty() || now == null) return;
        Minecraft mc = Minecraft.getMinecraft();
        World w = mc.theWorld;
        Material old = w.getBlockState(pos).getBlock().getMaterial();
        if (old != Material.air && !old.isReplaceable()) return;
        Block nb = now.getBlock();
        if (!nb.getMaterial().blocksMovement() || !nb.isFullCube()) return;
        double cx = pos.getX() + 0.5, cz = pos.getZ() + 0.5;
        EntityPlayerSP me = mc.thePlayer;
        // maybe your own block
        if (tick - userActiveTick <= 4 && me.getDistanceSq(cx, pos.getY() + 0.5, cz) <= 25) return;
        int top = pos.getY() + 1, n = 0;
        Track only = null;
        for (EntityPlayer a : w.playerEntities) {
            if (!(a instanceof EntityOtherPlayerMP)) continue;
            Track t = TRACKS.get(a.getEntityId());
            boolean near = feet(a.serverPosX / 32.0, a.serverPosY / 32.0, a.serverPosZ / 32.0, cx, top, cz);
            if (t != null && t.lastSeen >= tick - 1) {
                for (int b = 0; b < Math.min(4, t.size) && !near; b++) {
                    Sample q = t.at(b);
                    near = feet(q.x, q.y, q.z, cx, top, cz);
                }
            } else {
                t = null;
            }
            if (near) {
                n++;
                only = t;
            }
        }
        if (n == 1 && only != null) only.placedBelow(tick, pos.getX(), pos.getY(), pos.getZ());
    }

    /** The block's top is right under the player's box (box half width 0.3 + block half 0.5 + a little slack). */
    private static boolean feet(double fx, double fy, double fz, double cx, int top, double cz) {
        return Math.abs(fx - cx) <= 0.9 && Math.abs(fz - cz) <= 0.9 && top >= fy - 0.6 && top <= fy + 0.1;
    }

    /** Your own melee hits on other players (for Velocity). */
    @SubscribeEvent
    public void onAttack(AttackEntityEvent e) {
        if (!ACTIVE) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (e.entityPlayer != mc.thePlayer || !(e.target instanceof EntityOtherPlayerMP)) return;
        clickTarget = e.target.getEntityId();
        clickTick = tick;
        // still invulnerable from the last hurt (the server ignores this click): a later hurt is not this hit's
        if (((EntityOtherPlayerMP) e.target).hurtResistantTime > 10) {
            if (pendTarget == clickTarget) pendTarget = -1;
            return;
        }
        pendTarget = e.target.getEntityId();
        pendTick = tick;
        pendX = mc.thePlayer.posX;
        pendZ = mc.thePlayer.posZ;
    }

    // ================================================================ flags

    @Override
    public void flag(Track t, Check c) {
        Flag f = FLAGS.get(t.id);
        if (f == null) {
            if (FLAGS.size() >= FLAGS_MAX) {
                Iterator<UUID> it = FLAGS.keySet().iterator();
                it.next();
                it.remove();
            }
            f = new Flag();
            FLAGS.put(t.id, f);
        }
        f.name = t.name;
        f.checks.add(c);
        f.evText.put(c, t.evidenceTemplate(c));
        f.evArgs.put(c, t.evidenceArgs(c));
        if (ALERTED.add(t.id + ":" + c.code)) QUEUE.add(new Object[]{t.id, c});
    }

    private static String evidence(Flag f, Check c) {
        String tpl = f.evText.get(c);
        if (tpl == null) return "";
        Object[] args = f.evArgs.get(c);
        return Lang.f(tpl, args == null ? new Object[0] : args);
    }

    /** The chat prefix of the cheat detection (same look as FzClient's other chat lines). */
    static final String PREFIX = "§8[§bFzClient§8]§r ";

    private static void flushAlerts(Minecraft mc) {
        if (QUEUE.isEmpty() || mc.thePlayer == null || tick - lastAlertTick < 40 || !featureOn()) return;
        Object[] a = QUEUE.poll();
        UUID id = (UUID) a[0];
        Check c = (Check) a[1];
        Flag f = FLAGS.get(id);
        if (f == null || !Modules.cheatChat.get() || !enabled(c) || alertsThisWorld >= 10) return;
        // Omni Sprint while placing blocks is Scaffold's evidence: one line for one behaviour
        if (c == Check.OMNISPRINT && f.checks.contains(Check.SCAFFOLD) && enabled(Check.SCAFFOLD)) return;
        NetworkPlayerInfo info = mc.getNetHandler() == null ? null : mc.getNetHandler().getPlayerInfo(id);
        String name = info != null ? info.getGameProfile().getName() : f.name;
        String shown = info != null ? ScorePlayerTeam.formatPlayerName(info.getPlayerTeam(), name) : name;
        String ev = evidence(f, c);
        ChatComponentText line = new ChatComponentText(PREFIX
                + Lang.f("{0} が {1} の疑い", shown + "§r", c.colour + Lang.t(c.ja) + " [" + c.code + "]§r") + " §8(" + ev + ")");
        HoverEvent hover = new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ChatComponentText(
                "§7" + ev + "\n§7" + Lang.t("クリックで /wdr を入力 (送信はしません)") + "\n§8" + Lang.t("/fzac で一覧")));
        line.setChatStyle(new ChatStyle().setChatHoverEvent(hover));
        ChatComponentText button = new ChatComponentText(" §8[§c/wdr§8]");
        button.setChatStyle(new ChatStyle()
                .setChatClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/wdr " + name))
                .setChatHoverEvent(hover));
        line.appendSibling(button);
        mc.thePlayer.addChatMessage(line);
        alertsThisWorld++;
        lastAlertTick = tick;
        devAlertLines++;
        devLastLine = line;
        if (Modules.cheatSound.get()) mc.getSoundHandler().playSound(PositionedSoundRecord.create(new ResourceLocation("note.pling"), 1.6f));
    }

    /**
     * Badges for the tab list ("§8[§c⚠ §cAB §dSC§8]", the same ⚠ as the nametag mark so they are not mistaken for
     * the tag lists' badges), "" when none.
     */
    public static String tabBadges(NetworkPlayerInfo info) {
        if (FLAGS.isEmpty() || info == null || !featureOn() || !Modules.cheatTab.get()) return "";
        Flag f = FLAGS.get(info.getGameProfile().getId());
        if (f == null) return "";
        StringBuilder sb = new StringBuilder();
        for (Check c : f.checks) if (enabled(c)) sb.append(' ').append(c.colour).append(c.code);
        return sb.length() == 0 ? "" : "§8[§c⚠" + sb + "§8]";
    }

    /** The mark over a flagged player's nametag (both the vanilla and the FzClient nametag post this event). */
    @SubscribeEvent(priority = EventPriority.LOW)
    public void onSpecialsPost(RenderLivingEvent.Specials.Post e) {
        if (FLAGS.isEmpty() || !(e.entity instanceof EntityOtherPlayerMP)) return;
        if (!Modules.stats.enabled || !Modules.cheatOn.get() || !Modules.cheatNametag.get()) return;
        EntityOtherPlayerMP p = (EntityOtherPlayerMP) e.entity;
        Flag f = FLAGS.get(p.getUniqueID());
        Minecraft mc = Minecraft.getMinecraft();
        if (f == null || p.isSneaking() || p.isInvisibleToPlayer(mc.thePlayer) || !dev.fzkc.fzhud.feature.Nametags.canRender(p)) return;
        RenderManager rm = mc.getRenderManager();
        if (rm.livingPlayer == null) return;
        double distSq = p.getDistanceSqToEntity(rm.livingPlayer);
        if (distSq >= 64 * 64) return;
        StringBuilder sb = new StringBuilder("§c⚠");
        for (Check c : f.checks) if (enabled(c)) sb.append(' ').append(c.colour).append(c.code);
        if (sb.length() == 2) return;
        String text = sb.toString();
        float lift = distSq < 100 && p.getWorldScoreboard().getObjectiveInDisplaySlot(2) != null ? 0.276f : 0f;
        drawMark(mc, rm, text, e.x, e.y + p.height + 0.5 + lift + 0.3, e.z);
    }

    private static void drawMark(Minecraft mc, RenderManager rm, String text, double x, double y, double z) {
        FontRenderer fr = mc.fontRendererObj;
        float scale = 0.0213f;
        int half = fr.getStringWidth(text) / 2;
        GlStateManager.pushMatrix();
        GlStateManager.translate((float) x, (float) y, (float) z);
        GL11.glNormal3f(0f, 1f, 0f);
        GlStateManager.rotate(-rm.playerViewY, 0f, 1f, 0f);
        GlStateManager.rotate(rm.playerViewX * (mc.gameSettings.thirdPersonView == 2 ? -1f : 1f), 1f, 0f, 0f);
        GlStateManager.scale(-scale, -scale, scale);
        GlStateManager.disableLighting();
        GlStateManager.depthMask(false);
        GlStateManager.disableDepth();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.disableTexture2D();
        Tessellator tes = Tessellator.getInstance();
        WorldRenderer wr = tes.getWorldRenderer();
        wr.begin(7, DefaultVertexFormats.POSITION_COLOR);
        wr.pos(-half - 1, -1, 0).color(0f, 0f, 0f, 0.25f).endVertex();
        wr.pos(-half - 1, 8, 0).color(0f, 0f, 0f, 0.25f).endVertex();
        wr.pos(half + 1, 8, 0).color(0f, 0f, 0f, 0.25f).endVertex();
        wr.pos(half + 1, -1, 0).color(0f, 0f, 0f, 0.25f).endVertex();
        tes.draw();
        GlStateManager.enableTexture2D();
        fr.drawString(text, -half, 0, 0x20FFFFFF);   // see-through, like vanilla nametags
        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        fr.drawString(text, -half, 0, 0xFFFFFFFF);
        GlStateManager.enableLighting();
        GlStateManager.disableBlend();
        GlStateManager.color(1f, 1f, 1f, 1f);
        GlStateManager.popMatrix();
    }

    // ================================================================ /fzac and dev test

    /** Lines for /fzac: each flagged player with the checks and the evidence. */
    static java.util.List<String> listLines() {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (!featureOn()) return out;
        for (Flag f : FLAGS.values()) {
            StringBuilder sb = new StringBuilder("§f").append(f.name).append("§7:");
            boolean any = false;
            for (Check c : f.checks) {
                if (!enabled(c)) continue;
                any = true;
                sb.append(' ').append(c.colour).append(Lang.t(c.ja)).append(" §8(").append(evidence(f, c)).append("§8)");
            }
            if (any) out.add(sb.toString());
        }
        return out;
    }

    /** Dev test: the flagged checks of a player ("AB,NS"), "" for none. */
    public static String devFlags(UUID id) {
        Flag f = FLAGS.get(id);
        if (f == null) return "";
        StringBuilder sb = new StringBuilder();
        for (Check c : f.checks) {
            if (sb.length() > 0) sb.append(',');
            sb.append(c.code);
        }
        return sb.toString();
    }

    public static int devAlertLines() { return devAlertLines; }

    public static IChatComponent devLastLine() { return devLastLine; }

    /** Average time of one tick while watching, in microseconds; resets the numbers. */
    public static double devMicros() {
        double v = devTicks == 0 ? 0 : devNanos / 1000.0 / devTicks;
        devNanos = 0;
        devTicks = 0;
        return v;
    }

    public static int devTracks() { return TRACKS.size(); }
}
