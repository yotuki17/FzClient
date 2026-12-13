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
    private static int worldTick, pauseUntil, userActiveTick = -1000, gameCheckTick = -1000, replayCheckTick = -1000;
    private static long lastNanos;
    private static boolean pvpGame, special, menuOpen;
    private static World lastWorld;

    /** Watching a Hypixel replay (ReplayState): the replayed players (server NPCs) are watched instead of real ones. */
    static boolean replayMode;
    /** Why the detection is on or off right now (Lang key, shown by /fzac debug). */
    private static String status = "";
    /** /fzac debug: the status lines drawn on the screen (rebuilt twice a second). */
    static boolean debug;
    private static final java.util.List<String> DEBUG_LINES = new java.util.ArrayList<String>();
    private static final org.apache.logging.log4j.Logger LOG = org.apache.logging.log4j.LogManager.getLogger("FzClient-AC");
    /** The second replay diagnostics dump (10 s after the replay was found), -1 = none waiting. */
    private static int diagAt = -1;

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
        /** Seen in a replay (the alert says so). */
        boolean replay;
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
            boolean on = gate(mc);
            watchMenu(mc);
            if (AcRecorder.on() && (!on || AcRecorder.expired(tick))) stopRecording(mc, on ? "10分たったので" : "チート検知が止まったので");
            if (debug && tick % 10 == 0) buildDebug(mc);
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
            // a replay's time updates follow the playback, not the server's tick rate
            if (!replayMode && dev.fzkc.fzhud.util.Tracker.tpsValue() < 17f) pauseUntil = tick + 40;
            if (replayMode && ReplayState.isPaused()) pauseUntil = tick + 40;
            if (diagAt >= 0 && tick >= diagAt) {
                diagAt = -1;
                logReplay(mc, "10 s later");
            }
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

    /**
     * Should the players be watched now? On in a Hypixel PvP game (not a lobby) and in a Hypixel replay. Sets
     * status (why / why not) and replayMode.
     */
    private static boolean gate(Minecraft mc) {
        if (!(Modules.stats.enabled && Modules.cheatOn.get())) {
            status = "設定でオフ";
            replayMode = false;
            return false;
        }
        if (mc.theWorld == null || mc.thePlayer == null || mc.getNetHandler() == null) {
            status = "ワールドにいない";
            replayMode = false;
            return false;
        }
        boolean hy = devForce || dev.fzkc.fzhud.stats.Stats.onHypixel();
        if (!hy) {
            status = "Hypixel ではない";
            replayMode = false;
            return false;
        }
        if (tick - replayCheckTick >= 20 && (!devForce || ReplayState.devForce)) {
            replayCheckTick = tick;
            if (ReplayState.evaluate(mc)) {
                logReplay(mc, "found");
                diagAt = tick + 200;
            }
        }
        if (devForce && !ReplayState.devForce) ReplayState.active = false;
        if (replayMode != ReplayState.active) {
            // the players watched change completely (NPCs <-> real players): start over
            replayMode = ReplayState.active;
            TRACKS.clear();
            gameCheckTick = -1000;
        }
        boolean pvp = game(mc);
        if (replayMode) {
            status = special ? "リプレイ (ゲームが不明か能力のあるモード・一部の判定だけ)" : "リプレイ";
            return true;
        }
        if (devForce) {
            status = "テスト";
            return true;
        }
        if (dev.fzkc.fzhud.stats.Stats.lobby) {
            status = "ロビー (または場所を確認中)";
            return false;
        }
        if (!pvp) {
            status = "PvP のゲームではない";
            return false;
        }
        status = special ? "能力のあるモード (一部の判定だけ)" : "PvP のゲーム";
        return true;
    }

    /**
     * A chest-style menu opened on Hypixel (not your own inventory): in a replay the speed or position may be changed
     * there without an item click (ReplayState.onMenu). Once per opening.
     */
    private static void watchMenu(Minecraft mc) {
        net.minecraft.client.gui.GuiScreen s = mc.currentScreen;
        boolean menu = s instanceof net.minecraft.client.gui.inventory.GuiContainer
                && !(s instanceof net.minecraft.client.gui.inventory.GuiInventory)
                && !(s instanceof net.minecraft.client.gui.inventory.GuiContainerCreative);
        if (menu && !menuOpen && mc.theWorld != null && featureOn() && (devForce || dev.fzkc.fzhud.stats.Stats.onHypixel())) {
            ReplayState.onMenu();
        }
        menuOpen = menu;
    }

    /** Playback was paused, moved or changed speed: what was seen so far no longer joins up. */
    static void onSeek(boolean jump) {
        TRACKS.clear();
        SWINGS.clear();
        HURT_AT.clear();
        MOVED.clear();
        USE_OFF.clear();
        pendTarget = -1;
        pauseUntil = tick + (jump ? 60 : 40);
    }

    /** A time update from the server (main thread only). */
    public static void onTime(long totalWorldTime) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!mc.isCallingFromMinecraftThread()) return;
        ReplayState.onTime(totalWorldTime, System.nanoTime());
    }

    /** Your own right-clicks in a replay: the speed / pause / seek items. */
    @SubscribeEvent
    public void onInteract(net.minecraftforge.event.entity.player.PlayerInteractEvent e) {
        Minecraft mc = Minecraft.getMinecraft();
        // also before the replay is recognised (remembered by ReplayState: the replay then does not start at 1x)
        if (!featureOn() || mc.theWorld == null || e.entityPlayer != mc.thePlayer
                || e.action == net.minecraftforge.event.entity.player.PlayerInteractEvent.Action.LEFT_CLICK_BLOCK) return;
        if (!ReplayState.active && !devForce && !dev.fzkc.fzhud.stats.Stats.onHypixel()) return;
        ItemStack st = mc.thePlayer.getHeldItem();
        if (st != null) ReplayState.onUse(st.getDisplayName());
    }

    /** The action bar in a replay may show the playback speed ("Speed: 2x"); recorded chat is never read. */
    @SubscribeEvent
    public void onActionBar(net.minecraftforge.client.event.ClientChatReceivedEvent e) {
        if (e.type != 2 || !ReplayState.active || e.message == null) return;
        String n = ReplayState.strip(e.message.getUnformattedText()).toUpperCase(Locale.ROOT);
        ReplayState.lastActionBar = n;
        if (n.contains("SPEED") && !n.contains("INCREASE") && !n.contains("DECREASE")) {
            ReplayState.textIdx = -1;
            ReplayState.speedFromText(n);
        }
    }

    private static void logReplay(Minecraft mc, String when) {
        try {
            LOG.info("[replay " + when + "] status=" + status);
            for (String l : ReplayState.describe(mc)) LOG.info("[replay] " + l);
            for (String l : playerLines(mc, 8)) LOG.info("[replay] " + l);
        } catch (Exception e) {
            LOG.warn("replay diagnostics failed", e);
        }
    }

    /** What is known of the other players (for the replay diagnostics). */
    static java.util.List<String> playerLines(Minecraft mc, int max) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (mc.theWorld == null || mc.getNetHandler() == null) return out;
        int n = 0;
        for (EntityPlayer pl : mc.theWorld.playerEntities) {
            if (!(pl instanceof EntityOtherPlayerMP)) continue;
            if (n++ >= max) break;
            EntityOtherPlayerMP p = (EntityOtherPlayerMP) pl;
            UUID id = p.getUniqueID();
            NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(id);
            Track t = TRACKS.get(p.getEntityId());
            out.add("player '" + ReplayState.strip(p.getName()) + "' uuidv=" + (id == null ? -1 : id.version()) + " tab=" + (info != null)
                    + (info != null ? " gm=" + info.getGameType() + " viewer=" + ReplayState.isViewer(info) : "")
                    + " invis=" + p.isInvisible() + " sprint=" + p.isSprinting() + " sneak=" + p.isSneaking() + " using=" + p.isEating()
                    + " held=" + held(p.getHeldItem()) + " watched=" + (t != null) + (t != null ? " swings=" + Math.min(t.swingN, 32)
                    + " lastHurt=" + (t.lastHurt == Track.NEVER ? "-" : String.valueOf(tick - t.lastHurt)) : ""));
        }
        return out;
    }

    private static void stopRecording(Minecraft mc, String why) {
        java.io.File f = AcRecorder.stop();
        if (f != null && mc.thePlayer != null) {
            mc.thePlayer.addChatMessage(new ChatComponentText(PREFIX + (why.isEmpty() ? "" : Lang.t(why) + " ")
                    + Lang.f("記録を止めました: {0}", f.getAbsolutePath())));
        }
    }

    /** /fzac rec [name]: starts or stops the recorder. */
    static void toggleRecording(Minecraft mc, String name) {
        if (AcRecorder.on()) {
            stopRecording(mc, "");
            return;
        }
        if (!ACTIVE) {
            // it would stop again on the next tick with an empty file
            mc.thePlayer.addChatMessage(new ChatComponentText(PREFIX + "§e" + Lang.f("今はチート検知が止まっています: {0}", Lang.t(status))));
            return;
        }
        java.io.File f = AcRecorder.start(mc, name, tick);
        if (f == null) {
            mc.thePlayer.addChatMessage(new ChatComponentText(PREFIX + "§c" + Lang.t("記録のファイルを作れませんでした")));
            return;
        }
        mc.thePlayer.addChatMessage(new ChatComponentText(PREFIX + Lang.f("記録を始めました (もう一度 /fzac rec で止める・最長10分): {0}", f.getAbsolutePath())));
    }

    // ---------------------------------------------------------------- /fzac debug

    private static void buildDebug(Minecraft mc) {
        DEBUG_LINES.clear();
        DEBUG_LINES.add("§b" + Lang.t("チート検知") + " §7: " + (ACTIVE ? "§a" + Lang.t("動作中") : "§c" + Lang.t("停止中")) + " §7(" + Lang.t(status) + ")");
        if (replayMode) DEBUG_LINES.add("§7" + ReplayState.summary());
        if (ACTIVE) {
            String line = "§7" + Lang.f("見ている人: {0}", TRACKS.size());
            if (tick < pauseUntil || worldTick <= 100) line += " §e" + Lang.t("判定を一時停止中 (ラグ・準備中)");
            if (AcRecorder.on()) line += " §c● REC";
            DEBUG_LINES.add(line);
            java.util.List<Track> list = new java.util.ArrayList<Track>(TRACKS.values());
            if (mc.thePlayer != null) {
                final double px = mc.thePlayer.posX, pz = mc.thePlayer.posZ;
                java.util.Collections.sort(list, (a, b) -> {
                    int c = Float.compare(Checks.score(b, PARAMS), Checks.score(a, PARAMS));
                    if (c != 0) return c;
                    return Double.compare(dist(a, px, pz), dist(b, px, pz));
                });
            }
            for (int i = 0; i < Math.min(5, list.size()); i++) {
                Track t = list.get(i);
                String p = Checks.progress(t, PARAMS);
                DEBUG_LINES.add("§f" + (t.name == null ? "?" : t.name) + (p.isEmpty() ? " §8-" : p));
            }
        } else if (AcRecorder.on()) {
            DEBUG_LINES.add("§c● REC");
        }
    }

    private static double dist(Track t, double px, double pz) {
        if (t.size == 0) return 1e9;
        Sample s = t.at(0);
        return (s.x - px) * (s.x - px) + (s.z - pz) * (s.z - pz);
    }

    @SubscribeEvent
    public void onOverlay(net.minecraftforge.client.event.RenderGameOverlayEvent.Post e) {
        if (!debug || e.type != net.minecraftforge.client.event.RenderGameOverlayEvent.ElementType.ALL || DEBUG_LINES.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.gameSettings.showDebugInfo) return;
        FontRenderer fr = mc.fontRendererObj;
        int y = e.resolution.getScaledHeight() / 3;
        for (String l : DEBUG_LINES) {
            fr.drawStringWithShadow(l, 3, y, 0xFFFFFF);
            y += 10;
        }
    }

    private static void worldChanged(Minecraft mc) {
        lastWorld = mc.theWorld;
        ReplayState.worldReset();
        menuOpen = false;
        replayMode = false;
        replayCheckTick = -1000;
        diagAt = -1;
        if (AcRecorder.on()) stopRecording(mc, "ワールドが変わったので");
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
        // a replay's sidebar names the recorded game in its "Game: ..." / "Mode: ..." lines
        if (replayMode) title = title + " " + ReplayState.gameLine.toUpperCase(Locale.ROOT);
        pvpGame = false;
        for (String s : PVP_TITLES) if (title.contains(s)) pvpGame = true;
        special = false;
        for (String s : SPECIAL) if (raw.contains(s) || title.contains(s)) special = true;
        // a replay has no Hypixel mode name: unless its sidebar names a plain PvP game, it counts as a mode with
        // abilities (only AutoBlock and NoSlow, which hold in any mode)
        if (replayMode && replaySpecial(ReplayState.gameLine)) special = true;
        return pvpGame;
    }

    /** In a replay: is the recorded game unknown, not a PvP game, or a mode with abilities? */
    static boolean replaySpecial(String gameLine) {
        String g = gameLine == null ? "" : gameLine.toUpperCase(Locale.ROOT);
        boolean pvp = false;
        for (String s : PVP_TITLES) if (g.contains(s)) pvp = true;
        if (!pvp) return true;
        for (String s : SPECIAL) if (g.contains(s)) return true;
        return false;
    }

    private static void fillParams() {
        PARAMS.level = Modules.cheatLevel.get();
        for (Check c : Check.ALL) PARAMS.on[c.ordinal()] = enabled(c);
        PARAMS.special = special && (!devForce || replayMode);
        PARAMS.judge = tick >= pauseUntil && worldTick > 100;
        PARAMS.rateSafe = true;
        if (replayMode) {
            // the camera cannot hit anyone
            PARAMS.on[Check.VELOCITY.ordinal()] = false;
            PARAMS.rateSafe = ReplayState.normalSpeed();
            if (!PARAMS.rateSafe) {
                for (Check c : new Check[]{Check.AUTOBLOCK, Check.NOSLOW, Check.SCAFFOLD, Check.SPEED, Check.FLY, Check.KILLAURA}) PARAMS.on[c.ordinal()] = false;
            }
        }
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
        boolean rec = AcRecorder.on();
        int recN = 0;
        double recMax = 64 * 64;
        if (rec && AcRecorder.only == null) {
            // the 12 nearest watched players only
            java.util.List<Double> ds = new java.util.ArrayList<Double>();
            for (EntityPlayer pl : w.playerEntities) if (pl instanceof EntityOtherPlayerMP) ds.add(pl.getDistanceSqToEntity(mc.thePlayer));
            java.util.Collections.sort(ds);
            if (ds.size() > AcRecorder.MAX_PLAYERS) recMax = Math.min(recMax, ds.get(AcRecorder.MAX_PLAYERS - 1));
        }
        for (EntityPlayer pl : w.playerEntities) {
            if (!(pl instanceof EntityOtherPlayerMP)) continue;
            EntityOtherPlayerMP p = (EntityOtherPlayerMP) pl;
            int id = p.getEntityId();
            if (!watchable(p, nh, self)) continue;   // not fed: when it comes back it starts over (warm-up)
            Track t = TRACKS.get(id);
            UUID key = keyFor(p.getUniqueID(), p.getName());
            if (t == null || !t.id.equals(key)) {
                t = new Track(key, nameOf(p, nh), id, tick);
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
            s.heldCount = p.getHeldItem() == null ? 0 : (byte) Math.min(127, p.getHeldItem().stackSize);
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
            if (rec && AcRecorder.wants(t) && recN < AcRecorder.MAX_PLAYERS
                    && (AcRecorder.only != null || p.getDistanceSqToEntity(mc.thePlayer) <= recMax)) {
                recN++;
                AcRecorder.row(t, t.at(0), t.swungIn(tick, tick), t.lastHurt == tick, replayMode,
                        replayMode ? ReplayState.speedText() + (ReplayState.isPaused() ? "p" : "") : "1x", PARAMS.judge);
            }
        }
        MOVED.clear();
        USE_OFF.clear();
        if (tick % 20 == 0) {
            for (Iterator<Track> it = TRACKS.values().iterator(); it.hasNext(); ) if (it.next().lastSeen < tick - 100) it.remove();
            for (Iterator<Integer> it = SWINGS.values().iterator(); it.hasNext(); ) if (it.next() < tick - 100) it.remove();
            for (Iterator<Integer> it = HURT_AT.values().iterator(); it.hasNext(); ) if (it.next() < tick - 100) it.remove();
        }
    }

    /**
     * Never watched: you, spectators, invisible / sleeping / dead / riding players. In a live game NPCs (no tab
     * entry / UUID version 2) are never watched; in a replay it is the other way round: the replayed players ARE
     * server NPCs (UUID version 2, often without a tab entry), and real players there (other viewers, version 4,
     * "[Viewer]" in the tab) are not watched. Your own camera body is never an EntityOtherPlayerMP.
     */
    private static boolean watchable(EntityOtherPlayerMP p, NetHandlerPlayClient nh, UUID self) {
        UUID id = p.getUniqueID();
        if (id == null || id.equals(self)) return false;
        NetworkPlayerInfo info = nh.getPlayerInfo(id);
        if (replayMode) {
            if (id.version() != 2) return false;
            if (info != null && (info.getGameType() == WorldSettings.GameType.SPECTATOR || ReplayState.isViewer(info))) return false;
        } else {
            if (id.version() == 2 || info == null || info.getGameType() == WorldSettings.GameType.SPECTATOR) return false;
        }
        return !p.isInvisible() && !p.isSpectator() && !p.isPlayerSleeping() && !p.isDead && p.getHealth() > 0f
                && p.ridingEntity == null;
    }

    /** A plain player name ("Steve_12"), or null when the text is not one. */
    static String cleanName(String raw) {
        String n = ReplayState.strip(raw).trim();
        return n.matches("[A-Za-z0-9_]{1,16}") ? n : null;
    }

    /**
     * The key a player's flags are kept under: the UUID; in a replay the name instead (a replayed player is a new
     * NPC, maybe with a new UUID, each time the replay is moved back).
     */
    static UUID keyFor(UUID id, String rawName) {
        if (replayMode && id != null && id.version() == 2) {
            String n = cleanName(rawName);
            if (n != null) return UUID.nameUUIDFromBytes(("replay:" + n.toLowerCase(Locale.ROOT)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return id;
    }

    /** The name shown in alerts; null when a replayed player has no readable name (watched, but never named). */
    private static String nameOf(EntityOtherPlayerMP p, NetHandlerPlayClient nh) {
        if (!replayMode) return p.getName();
        String n = cleanName(p.getName());
        if (n != null) return n;
        NetworkPlayerInfo info = nh.getPlayerInfo(p.getUniqueID());
        if (info != null) {
            n = cleanName(info.getGameProfile().getName());
            if (n == null && info.getDisplayName() != null) {
                String[] words = ReplayState.strip(info.getDisplayName().getUnformattedText()).trim().split(" ");
                n = cleanName(words[words.length - 1]);
            }
        }
        return n;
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
        if (t.name != null) f.name = t.name;
        f.replay = replayMode;
        f.checks.add(c);
        f.evText.put(c, t.evidenceTemplate(c));
        f.evArgs.put(c, t.evidenceArgs(c));
        // a replayed player without a readable name gets the nametag mark only
        if (f.name != null && ALERTED.add(t.id + ":" + c.code)) QUEUE.add(new Object[]{t.id, c});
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
        String where = f.replay ? "§7[" + Lang.t("リプレイ") + (ReplayState.active && ReplayState.speedKnown
                ? " " + ReplayState.speedText() : "") + "]§r " : "";
        ChatComponentText line = new ChatComponentText(PREFIX + where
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
        Flag f = FLAGS.get(keyFor(info.getGameProfile().getId(), info.getGameProfile().getName()));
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
        Flag f = FLAGS.get(keyFor(p.getUniqueID(), p.getName()));
        Minecraft mc = Minecraft.getMinecraft();
        if (f == null || p.isSneaking() || p.isInvisibleToPlayer(mc.thePlayer)) return;
        // replayed players are NPCs whose own nametag is often switched off (the name floats above them instead)
        boolean npc = replayMode && p.getUniqueID() != null && p.getUniqueID().version() == 2;
        if (!npc && !dev.fzkc.fzhud.feature.Nametags.canRender(p)) return;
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
            if (f.name == null) continue;
            StringBuilder sb = new StringBuilder(f.replay ? "§7[" + Lang.t("リプレイ") + "] §f" : "§f").append(f.name).append("§7:");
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

    /** Dev test: is this entity watched right now? */
    public static boolean devTracked(int entityId) { return TRACKS.containsKey(entityId); }

    /** Dev test: the flags of a replayed player (kept by name there). */
    public static String devReplayFlags(String name) {
        boolean was = replayMode;
        replayMode = true;
        UUID k = keyFor(new UUID(0x2000L, 0x8000000000000000L), name);
        replayMode = was;
        return devFlags(k);
    }

    /** Dev test: the checks switched on for the next tick ("AB,OS"). */
    public static String devParamsOn() {
        StringBuilder sb = new StringBuilder();
        for (Check c : Check.ALL) {
            if (!PARAMS.on[c.ordinal()]) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(c.code);
        }
        return sb + " rateSafe=" + PARAMS.rateSafe + " judge=" + PARAMS.judge + " special=" + PARAMS.special;
    }

    public static String devStatus() { return status + " replay=" + replayMode + " active=" + ACTIVE; }

    /** Dev test: force a replay (or not) at a playback step (2 = 1x). */
    public static void devReplay(boolean on, int speedIdx) {
        ReplayState.devForce = on;
        // turned on by the next check (as in a real replay: the diagnostics are logged then)
        if (!on) ReplayState.active = false;
        ReplayState.speedIdx = speedIdx;
        ReplayState.speedKnown = true;
        ReplayState.paused = false;
        replayCheckTick = -1000;
    }

    /** Dev test: the replay sidebar's "Game: ..." line (read again on the next tick). */
    public static void devReplayGame(String line) {
        ReplayState.gameLine = line;
        gameCheckTick = -1000;
    }

    /** Dev test: as if you right-clicked a replay item with this name. */
    public static void devUse(String itemName) { ReplayState.onUse(itemName); }

    public static java.util.List<String> devDebugLines() { return new java.util.ArrayList<String>(DEBUG_LINES); }
}
