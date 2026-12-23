package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityHanging;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.boss.IBossDisplayData;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraftforge.client.IRenderHandler;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

/**
 * Performance: draw less of what you can't use, so the FPS goes up. Everything here only changes what YOUR screen
 * draws; nothing is sent to the server, and players are never hidden in a game.
 *  1. Far-away dropped items, XP orbs, mobs, armor stands (holograms) and item frames / paintings are not drawn.
 *     The game decides this with a per-entity "render distance" (box size x 64 x renderDistanceWeight), so
 *     changing that weight is enough - no hooks needed.
 *  2. Mobs / items / frames behind solid blocks are not drawn (occlusion culling). Checked a few times a second
 *     with rays from your eyes to three points of the entity; glass and other see-through blocks don't count,
 *     and an entity only disappears after it stayed hidden for a moment (no flicker at corners).
 *  3. Rain / snow and clouds can be switched off through the renderer hooks Forge provides.
 *  4. Menus (inventory, pause screen...) can be capped to a lower FPS while the game is paused anyway.
 *  5. In Hypixel lobbies only the nearest players are drawn (NPCs always are).
 * Turning the module off puts everything back.
 */
public final class Performance {
    private Performance() {}

    private static final class Info {
        /** The render-distance weight the entity had before we touched it. */
        double orig;
        /** In how many checks in a row it was completely behind blocks. */
        int streak;
    }

    private static final Map<Entity, Info> info = new IdentityHashMap<>();
    private static World lastWorld;
    private static int ticks;
    private static long lastFrame;

    /** Does nothing: used to switch off rain / snow / clouds. */
    private static final IRenderHandler NOTHING = new IRenderHandler() {
        @Override
        public void render(float partialTicks, WorldClient world, Minecraft mc) {}
    };

    // ---------------------------------------------------------------- every client tick

    public static void tick() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld != lastWorld) {
            info.clear();
            hiddenPlayers.clear();
            lastWorld = mc.theWorld;
        }
        if (mc.theWorld == null) return;
        WorldProvider provider = mc.theWorld.provider;
        if (!Modules.reduceOn()) {
            restorePlayers();
            restoreEntities();
            restoreRenderers(provider);
            return;
        }
        ticks++;
        applyRenderers(provider);
        lobbyPlayers(mc);

        double itemDist = Modules.perfItems.get(), mobDist = Modules.perfMobs.get(), frameDist = Modules.perfFrames.get();
        boolean cull = Modules.perfCull.get();
        Entity view = mc.getRenderViewEntity();
        Vec3 eye = cull && view != null ? new Vec3(view.posX, view.posY + view.getEyeHeight(), view.posZ) : null;

        for (Entity e : mc.theWorld.loadedEntityList) {
            double limit;
            if (e instanceof EntityItem || e instanceof EntityXPOrb) {
                limit = itemDist;
            } else if (e instanceof EntityHanging) {
                limit = frameDist; // item frames, paintings
            } else if (e instanceof EntityLivingBase && !(e instanceof EntityPlayer) && !(e instanceof IBossDisplayData)) {
                limit = mobDist; // animals, mobs, armor stands; bosses like the dragon stay visible
            } else {
                continue;
            }
            if (e == view) continue;

            Info in = info.get(e);
            if (in == null) {
                in = new Info();
                in.orig = e.renderDistanceWeight;
                info.put(e, in);
            }

            double avg = e.getEntityBoundingBox().getAverageEdgeLength();
            boolean plainSize = !Double.isNaN(avg) && avg >= 0.1;   // then the game never draws it beyond limit
            // item frames have their own range check (16 * 64 * weight, no bounding box); their weight is set for
            // that below, so they too are never drawn beyond limit. Leash knots use a fixed 32-block range that
            // ignores the weight: beyond limit they only skip the ray trace (never hidden there)
            boolean frameLike = e instanceof net.minecraft.entity.item.EntityItemFrame
                    || e instanceof net.minecraft.entity.EntityLeashKnot;
            boolean farSkip = plainSize || frameLike;

            boolean hidden = false;
            if (eye != null) {
                // beyond the draw distance (plus a margin, so it is traced before it comes into range) it is not
                // drawn anyway: no ray traces for it
                double ex = e.posX - eye.xCoord, ey = e.posY - eye.yCoord, ez = e.posZ - eye.zCoord, far = limit + 8.0;
                if (farSkip && ex * ex + ey * ey + ez * ez > far * far) {
                    in.streak = 0;
                } else if ((e.getEntityId() + ticks) % 3 == 0) {
                    // each entity is checked every 3rd tick, spread over the ticks so the work stays even
                    in.streak = !named(e) && occluded(mc.theWorld, eye, e) ? in.streak + 1 : 0;
                }
                hidden = in.streak >= 2;
            } else {
                in.streak = 0;
            }

            if (frameLike) {
                // item frames / leash knots: the game's range is 16 * 64 * weight (no bounding box)
                e.renderDistanceWeight = hidden ? 0.0 : Math.min(in.orig, limit / (16.0 * 64.0));
                continue;
            }
            if (!plainSize) avg = 0.1;
            // distance the game will use = avg * 64 * weight = limit; never longer than the entity had before.
            // A weight of 0 means "not drawn at all".
            e.renderDistanceWeight = hidden ? 0.0 : Math.min(in.orig, limit / (64.0 * avg));
        }

        // forget entities that are gone
        if (ticks % 200 == 0) {
            info.keySet().removeIf(entity -> entity.isDead);
        }
    }

    // ---------------------------------------------------------------- players in lobbies

    /** Players that are not drawn right now, with the render-distance weight they had. */
    private static final Map<EntityPlayer, Double> hiddenPlayers = new IdentityHashMap<>();
    private static final java.util.List<EntityPlayer> others = new java.util.ArrayList<>();
    private static double[] dist = new double[64];

    /** Hypixel lobbies: only the nearest players are drawn. Never in a game, and NPCs always stay. */
    private static void lobbyPlayers(Minecraft mc) {
        int max = (int) Modules.perfLobbyPlayers.get();
        if (max >= 100 || !dev.fzkc.fzhud.stats.Stats.inLobby || !dev.fzkc.fzhud.stats.Stats.onHypixel() || mc.thePlayer == null) {
            restorePlayers();
            return;
        }
        if (ticks % 5 != 0) return;
        Entity view = mc.getRenderViewEntity() == null ? mc.thePlayer : mc.getRenderViewEntity();
        others.clear();
        for (EntityPlayer p : mc.theWorld.playerEntities) {
            if (p == mc.thePlayer || p == view) continue;
            java.util.UUID id = p.getUniqueID();
            if (id == null || id.version() != 4) continue;   // NPCs (you click them) are not players
            others.add(p);
        }
        int n = others.size();
        double cut = Double.MAX_VALUE;
        if (n > max) {
            if (dist.length < n) dist = new double[n * 2];
            for (int i = 0; i < n; i++) dist[i] = others.get(i).getDistanceSqToEntity(view);
            java.util.Arrays.sort(dist, 0, n);
            cut = max == 0 ? -1.0 : dist[max - 1];
        }
        for (int i = 0; i < n; i++) {
            EntityPlayer p = others.get(i);
            boolean hide = p.getDistanceSqToEntity(view) > cut;
            if (hide) {
                if (!hiddenPlayers.containsKey(p)) hiddenPlayers.put(p, p.renderDistanceWeight);
                p.renderDistanceWeight = 0.0;
            } else {
                Double orig = hiddenPlayers.remove(p);
                if (orig != null) p.renderDistanceWeight = orig;
            }
        }
        others.clear();
        if (ticks % 200 == 0) hiddenPlayers.keySet().removeIf(p -> p.isDead);
    }

    private static void restorePlayers() {
        if (hiddenPlayers.isEmpty()) return;
        for (Map.Entry<EntityPlayer, Double> en : hiddenPlayers.entrySet()) en.getKey().renderDistanceWeight = en.getValue();
        hiddenPlayers.clear();
    }

    // ---------------------------------------------------------------- invisible, but not for everybody

    private static int seeTick = -1;
    private static boolean seesAll, seesTeam;

    /** The game draws the body of this invisible entity see-through: for spectators, and in a team that is set to see its own. */
    public static boolean drawnSeeThrough(Entity e) {
        EntityPlayer self = Minecraft.getMinecraft().thePlayer;
        if (self == null) return false;
        if (seeTick != dev.fzkc.fzhud.util.Stamp.ticks) {   // asked for every line of a lobby in every frame
            seeTick = dev.fzkc.fzhud.util.Stamp.ticks;
            seesAll = self.isSpectator();
            net.minecraft.scoreboard.Team team = self.getTeam();
            seesTeam = team != null && team.getSeeFriendlyInvisiblesEnabled();
        }
        return seesAll || seesTeam && !e.isInvisibleToPlayer(self);
    }

    // ---------------------------------------------------------------- occlusion culling

    /** Its name (a hologram's text...) is drawn above it, and shows through walls: such an entity is never hidden. */
    private static boolean named(Entity e) { return e.getAlwaysRenderNameTag() && e.hasCustomName(); }

    /** True when all sample points of the entity are behind solid blocks: three up its middle, for a big one its corners too. */
    private static boolean occluded(World world, Vec3 eye, Entity e) {
        AxisAlignedBB bb = e.getEntityBoundingBox();
        double cx = (bb.minX + bb.maxX) / 2.0, cz = (bb.minZ + bb.maxZ) / 2.0, cy = (bb.minY + bb.maxY) / 2.0;
        double dx = cx - eye.xCoord, dy = cy - eye.yCoord, dz = cz - eye.zCoord;
        if (dx * dx + dy * dy + dz * dz < 25.0) return false; // closer than 5 blocks: never hidden
        // the first point that can be seen ends the check
        if (!blocked(world, eye, new Vec3(cx, cy, cz))
                || !blocked(world, eye, new Vec3(cx, bb.maxY - 0.05, cz))
                || !blocked(world, eye, new Vec3(cx, bb.minY + 0.05, cz))) return false;
        if (bb.maxX - bb.minX <= 1.0 && bb.maxZ - bb.minZ <= 1.0) return true;
        // a big slime, a ghast, a large painting: a pillar in front of its middle hides little of it
        for (int i = 0; i < 8; i++) {
            if (!blocked(world, eye, new Vec3((i & 1) == 0 ? bb.minX + 0.05 : bb.maxX - 0.05, (i & 2) == 0 ? bb.minY + 0.05 : bb.maxY - 0.05,
                    (i & 4) == 0 ? bb.minZ + 0.05 : bb.maxZ - 0.05))) return false;
        }
        return true;
    }

    /** Is there a solid block between the two points? Glass, leaves, fences... are looked through. */
    private static boolean blocked(World world, Vec3 from, Vec3 to) {
        Vec3 cur = from;
        for (int i = 0; i < 4; i++) {
            MovingObjectPosition hit = world.rayTraceBlocks(cur, to, false, true, false);
            if (hit == null || hit.hitVec == null) return false;
            Block b = world.getBlockState(hit.getBlockPos()).getBlock();
            if (b.isOpaqueCube()) return true;
            // a see-through block: carry on from just behind it
            Vec3 dir = to.subtract(cur).normalize();
            cur = new Vec3(hit.hitVec.xCoord + dir.xCoord * 0.05, hit.hitVec.yCoord + dir.yCoord * 0.05,
                    hit.hitVec.zCoord + dir.zCoord * 0.05);
        }
        return false; // too many see-through blocks in a row: show it
    }

    // ---------------------------------------------------------------- rain / snow / clouds

    private static void applyRenderers(WorldProvider p) {
        // only ever replace "nothing": another mod's own renderer is left alone
        if (Modules.perfNoWeather.get()) {
            if (p.getWeatherRenderer() == null) p.setWeatherRenderer(NOTHING);
        } else if (p.getWeatherRenderer() == NOTHING) {
            p.setWeatherRenderer(null);
        }
        if (Modules.perfNoClouds.get()) {
            if (p.getCloudRenderer() == null) p.setCloudRenderer(NOTHING);
        } else if (p.getCloudRenderer() == NOTHING) {
            p.setCloudRenderer(null);
        }
    }

    private static void restoreRenderers(WorldProvider p) {
        if (p.getWeatherRenderer() == NOTHING) p.setWeatherRenderer(null);
        if (p.getCloudRenderer() == NOTHING) p.setCloudRenderer(null);
    }

    private static void restoreEntities() {
        if (info.isEmpty()) return;
        for (Map.Entry<Entity, Info> en : info.entrySet()) en.getKey().renderDistanceWeight = en.getValue().orig;
        info.clear();
    }

    // ---------------------------------------------------------------- menu FPS

    /** End of every frame (RenderTickEvent, phase END): slows the frame down while a menu is open. */
    public static void afterFrame() {
        DriverWait.frame();
        ItemFilter.frame();
        long now = System.nanoTime();
        if (Modules.optimize.enabled) {   // part of Performance: no cap while it is OFF
            Minecraft mc = Minecraft.getMinecraft();
            int limit = (int) Modules.perfMenuFps.get();
            // in a world, with a menu open (the chat is left alone, typing should feel fluid)
            if (limit < 240 && mc.theWorld != null && mc.currentScreen != null && !(mc.currentScreen instanceof GuiChat)) {
                long wait = 1000000000L / limit - (now - lastFrame);
                if (wait > 0) {
                    dev.fzkc.fzhud.util.HitchWatch.idleStart();   // waiting on purpose: not a hitch
                    LockSupport.parkNanos(wait);
                    dev.fzkc.fzhud.util.HitchWatch.idleEnd();
                    now = System.nanoTime();
                }
            }
        }
        lastFrame = now;
    }
}
