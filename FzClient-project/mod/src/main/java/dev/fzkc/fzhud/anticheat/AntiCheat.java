package dev.fzkc.fzhud.anticheat;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemBow;
import net.minecraft.item.ItemBucketMilk;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemPotion;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.network.play.server.S14PacketEntity;
import net.minecraft.network.play.server.S18PacketEntityTeleport;
import net.minecraft.network.play.server.S19PacketEntityStatus;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraft.world.WorldSettings;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Overlay "チート検知": the Mellow mod's anticheat (NoSlow, AutoBlock, Eagle, Scaffold, judged as Mellow judges
 * them, see Checks) run on every other player while you are on Hypixel (games, lobbies and replays). A player whose
 * violation level for a check reaches the threshold (Mellow: 10) gets a tag in the tab list, a mark over the
 * nametag and a chat line; the chat line comes again after the cooldown while the level keeps going up.
 *
 * Observation only: nothing is ever sent (no packets, no chat, no commands; the chat line's button only types
 * "/wdr name" into the chat box), and nothing changes your own movement or combat. Invisible players, spectators
 * and you yourself are never watched; the nametag mark follows the same rules as the nametag (Nametags.canRender),
 * so nothing is shown that the game hides. Everything lives in memory only and is forgotten on a world change (the
 * tags are kept until the game closes with "keep").
 */
public final class AntiCheat implements Params.Listener {
    public static final AntiCheat INSTANCE = new AntiCheat();

    private AntiCheat() {}

    /** Watching right now (Overlay + master switch on, on Hypixel). The packet hooks return at once when false. */
    public static volatile boolean ACTIVE;
    /** Dev test only: watch in single player too. */
    public static boolean devForce;
    /** True while the FzClient tab list asks for names (it adds the tags itself; the vanilla tab list gets them from a mixin). */
    public static boolean inFzTab;

    static int tick;
    private static boolean menuOpen;
    private static World lastWorld;

    /** Watching a Hypixel replay (ReplayState): only used to label the alerts and to key replayed players by name. */
    static boolean replayMode;
    /** Why the detection is on or off right now (Lang key, shown by /fzac debug). */
    private static String status = "";
    /** /fzac debug: the status lines drawn on the screen (rebuilt twice a second). */
    static boolean debug;
    private static final List<String> DEBUG_LINES = new ArrayList<String>();
    private static final org.apache.logging.log4j.Logger LOG = org.apache.logging.log4j.LogManager.getLogger("FzClient-AC");
    /** The second replay diagnostics dump (10 s after the replay was found), -1 = none waiting. */
    private static int diagAt = -1;
    private static int replayCheckTick = -1000;

    /** Every watched player by its key (keyFor), kept until the world changes (violation levels never go down). */
    private static final Map<UUID, Track> TRACKS = new LinkedHashMap<UUID, Track>();
    private static final int TRACKS_MAX = 1000;
    /** For /fzac rec only: players with a move packet, a swing or a hurt since the last tick. */
    private static final Set<Integer> MOVED = new HashSet<Integer>(), SWUNG = new HashSet<Integer>(), HURT = new HashSet<Integer>();
    private static final Params PARAMS = new Params();
    private static final Sample SAMPLE = new Sample();

    /** A flagged player: kept by tab UUID (or replay name key). */
    static final class Flag {
        String name;
        /** Seen in a replay (the alert says so). */
        boolean replay;
        final EnumSet<Check> checks = EnumSet.noneOf(Check.class);
        final EnumMap<Check, Double> vl = new EnumMap<Check, Double>(Check.class);
        /** When the last alert for each check was shown (ms), 0 = never. */
        final long[] lastAlert = new long[Check.ALL.length];
    }

    /** At most FLAGS_MAX players (oldest dropped first; only reached with "keep" in a long session). */
    private static final int FLAGS_MAX = 500;
    private static final Map<UUID, Flag> FLAGS = new LinkedHashMap<UUID, Flag>();
    /** Alerts of this tick (player key + check), shown at the end of the tick with the newest level. */
    private static final Map<String, Object[]> PENDING = new LinkedHashMap<String, Object[]>();

    // dev test numbers
    static int devAlertLines;
    static IChatComponent devLastLine;
    static long devNanos, devTicks;

    // ================================================================ tick

    /** At the start of the client tick, like Mellow (the entities' fields as the last tick left them). */
    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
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
                    clearPackets();
                }
                PENDING.clear();
                return;
            }
            ACTIVE = true;
            if (diagAt >= 0 && tick >= diagAt) {
                diagAt = -1;
                logReplay(mc, "10 s later");
            }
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

    /** Should the players be watched now? On anywhere on Hypixel (like Mellow, which has no game check). */
    private static boolean gate(Minecraft mc) {
        if (!featureOn()) {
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
            // the players change completely (replayed NPCs <-> real players): start over
            replayMode = ReplayState.active;
            TRACKS.clear();
        }
        status = replayMode ? "リプレイ" : devForce ? "テスト" : "Hypixel";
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

    /** Playback was paused, moved or changed speed. Mellow does not know replays: the checks just go on. */
    static void onSeek(boolean jump) {
    }

    /** A time update from the server (main thread only). */
    public static void onTime(long totalWorldTime) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!mc.isCallingFromMinecraftThread()) return;
        ReplayState.onTime(totalWorldTime, System.nanoTime());
    }

    /** Your own right-clicks in a replay: the speed / pause / seek items (shown in /fzac debug and the alerts). */
    @SubscribeEvent
    public void onInteract(net.minecraftforge.event.entity.player.PlayerInteractEvent e) {
        Minecraft mc = Minecraft.getMinecraft();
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
    static List<String> playerLines(Minecraft mc, int max) {
        List<String> out = new ArrayList<String>();
        if (mc.theWorld == null || mc.getNetHandler() == null) return out;
        int n = 0;
        for (EntityPlayer pl : mc.theWorld.playerEntities) {
            if (!(pl instanceof EntityOtherPlayerMP)) continue;
            if (n++ >= max) break;
            EntityOtherPlayerMP p = (EntityOtherPlayerMP) pl;
            UUID id = p.getUniqueID();
            NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(id);
            Track t = TRACKS.get(keyFor(id, p.getName()));
            out.add("player '" + ReplayState.strip(p.getName()) + "' uuidv=" + (id == null ? -1 : id.version()) + " tab=" + (info != null)
                    + (info != null ? " gm=" + info.getGameType() + " viewer=" + ReplayState.isViewer(info) : "")
                    + " invis=" + p.isInvisible() + " sprint=" + p.isSprinting() + " sneak=" + p.isSneaking() + " blocking=" + p.isBlocking()
                    + " held=" + held(p.getHeldItem()) + " watched=" + (t != null && t.lastSeen >= tick - 1)
                    + (t != null ? " vl=" + Checks.vlText(t, PARAMS, false) : ""));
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
            int watched = 0;
            for (Track t : TRACKS.values()) if (t.lastSeen >= tick - 1) watched++;
            String line = "§7" + Lang.f("見ている人: {0}", watched);
            if (AcRecorder.on()) line += " §c● REC";
            DEBUG_LINES.add(line);
            List<Track> list = new ArrayList<Track>();
            for (Track t : TRACKS.values()) if (Checks.maxVl(t, PARAMS) > 0) list.add(t);
            java.util.Collections.sort(list, (a, b) -> Double.compare(Checks.maxVl(b, PARAMS), Checks.maxVl(a, PARAMS)));
            for (int i = 0; i < Math.min(5, list.size()); i++) {
                Track t = list.get(i);
                DEBUG_LINES.add("§f" + (t.name == null ? "?" : t.name) + " " + Checks.vlText(t, PARAMS, true));
            }
        } else if (AcRecorder.on()) {
            DEBUG_LINES.add("§c● REC");
        }
    }

    /** The /fzac debug lines (drawn by the movable HUD element AcDebugHud). */
    static List<String> debugLines() {
        return DEBUG_LINES;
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
        clearPackets();
        PENDING.clear();
        if (!Modules.cheatKeep.get()) FLAGS.clear();
    }

    private static void clearPackets() {
        MOVED.clear();
        SWUNG.clear();
        HURT.clear();
    }

    private static boolean featureOn() {
        return Modules.cheatDetect.enabled && Modules.cheatOn.get();
    }

    private static void fillParams() {
        for (Check c : Check.ALL) PARAMS.on[c.ordinal()] = enabled(c);
        PARAMS.threshold = Math.max(1, Modules.cheatThreshold.get());
        PARAMS.listener = INSTANCE;
    }

    static boolean enabled(Check c) {
        switch (c) {
            case NOSLOW: return Modules.cheatNoSlow.get();
            case AUTOBLOCK: return Modules.cheatAutoBlock.get();
            case EAGLE: return Modules.cheatEagle.get();
            case SCAFFOLD: return Modules.cheatScaffold.get();
            default: return false;
        }
    }

    private static void run(Minecraft mc) {
        NetHandlerPlayClient nh = mc.getNetHandler();
        UUID self = mc.thePlayer.getUniqueID();
        World w = mc.theWorld;
        long now = System.currentTimeMillis();
        boolean rec = AcRecorder.on();
        int recN = 0;
        double recMax = 64 * 64;
        if (rec && AcRecorder.only == null) {
            // the 12 nearest watched players only
            List<Double> ds = new ArrayList<Double>();
            for (EntityPlayer pl : w.playerEntities) if (pl instanceof EntityOtherPlayerMP) ds.add(pl.getDistanceSqToEntity(mc.thePlayer));
            java.util.Collections.sort(ds);
            if (ds.size() > AcRecorder.MAX_PLAYERS) recMax = Math.min(recMax, ds.get(AcRecorder.MAX_PLAYERS - 1));
        }
        for (EntityPlayer pl : w.playerEntities) {
            if (!(pl instanceof EntityOtherPlayerMP)) continue;
            EntityOtherPlayerMP p = (EntityOtherPlayerMP) pl;
            if (!watchable(p, nh, self)) continue;
            UUID key = keyFor(p.getUniqueID(), p.getName());
            Track t = TRACKS.get(key);
            if (t == null || t.entity.get() != p) {
                // A new entity (first sight, respawn, back in view or a replay re-spawn): like Mellow's
                // EntityJoinWorldEvent, the player starts again with empty history and no violation levels.
                if (t != null) {
                    TRACKS.remove(key);
                    Flag f = FLAGS.get(key);
                    if (f != null) java.util.Arrays.fill(f.lastAlert, 0L);
                }
                if (TRACKS.size() >= TRACKS_MAX) {
                    Iterator<Track> it = TRACKS.values().iterator();
                    it.next();
                    it.remove();
                }
                t = new Track(key, nameOf(p, nh), p.getEntityId(), tick);
                t.entity = new java.lang.ref.WeakReference<Object>(p);
                TRACKS.put(key, t);
            }
            t.entityId = p.getEntityId();
            if (t.name == null) t.name = nameOf(p, nh);
            Sample s = SAMPLE;
            fill(s, p);
            Checks.tick(t, s, PARAMS, tick, now);
            if (rec && AcRecorder.wants(t) && recN < AcRecorder.MAX_PLAYERS
                    && (AcRecorder.only != null || p.getDistanceSqToEntity(mc.thePlayer) <= recMax)) {
                recN++;
                int id = p.getEntityId();
                AcRecorder.row(t, tick, p.serverPosX / 32.0, p.serverPosY / 32.0, p.serverPosZ / 32.0, p.rotationYaw,
                        p.rotationPitch, MOVED.contains(id), p.isSprinting(), p.isSneaking(), p.isEating(), held(p.getHeldItem()),
                        SWUNG.contains(id), HURT.contains(id), replayMode,
                        replayMode ? ReplayState.speedText() + (ReplayState.isPaused() ? "p" : "") : "1x");
            }
        }
        clearPackets();
    }

    /** The entity's own client-side fields, as Mellow reads them. */
    private static void fill(Sample s, EntityOtherPlayerMP p) {
        s.clear();
        s.x = p.posX;
        s.y = p.posY;
        s.z = p.posZ;
        s.prevX = p.prevPosX;
        s.prevY = p.prevPosY;
        s.prevZ = p.prevPosZ;
        s.yaw = p.rotationYaw;
        s.pitch = p.rotationPitch;
        s.swingProgress = p.swingProgress;
        s.swinging = p.isSwingInProgress;
        s.sneak = p.isSneaking();
        s.sprint = p.isSprinting();
        s.blocking = p.isBlocking();
        s.using = p.isUsingItem();
        s.hurtTime = p.hurtTime;
        s.riding = p.ridingEntity != null;
        ItemStack st = p.getHeldItem();
        Item i = st == null ? null : st.getItem();
        s.itemId = i == null ? 0 : Item.getIdFromItem(i);
        s.sword = i instanceof ItemSword;
        s.foodOrBow = i instanceof ItemFood || i instanceof ItemBow;
        s.block = i instanceof ItemBlock;
    }

    /**
     * Every other player is watched (like Mellow), except: you, invisible players and spectators (nothing is shown
     * that the game hides), and in a replay the other viewers ("[Viewer]" in the tab).
     */
    private static boolean watchable(EntityOtherPlayerMP p, NetHandlerPlayClient nh, UUID self) {
        UUID id = p.getUniqueID();
        if (id == null || id.equals(self) || p.isInvisible() || p.isSpectator()) return false;
        NetworkPlayerInfo info = nh.getPlayerInfo(id);
        if (info != null && info.getGameType() == WorldSettings.GameType.SPECTATOR) return false;
        return !(replayMode && info != null && id.version() != 2 && ReplayState.isViewer(info));
    }

    /** A plain player name ("Steve_12"), or null when the text is not one. */
    static String cleanName(String raw) {
        String n = ReplayState.strip(raw).trim();
        return n.matches("[A-Za-z0-9_]{1,16}") ? n : null;
    }

    /**
     * The key a player's state and flags are kept under: the UUID; in a replay the name instead (a replayed player is
     * a new NPC, maybe with a new UUID, each time the replay is moved back).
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

    /** Held item for /fzac rec: 0 none, 1 sword, 2 food / potion / milk, 3 bow, 4 a block, 5 anything else. */
    private static int held(ItemStack st) {
        if (st == null) return 0;
        Item i = st.getItem();
        if (i instanceof ItemSword) return 1;
        if (i instanceof ItemFood || i instanceof ItemPotion || i instanceof ItemBucketMilk) return 2;
        if (i instanceof ItemBow) return 3;
        if (i instanceof ItemBlock) return 4;
        return 5;
    }

    // ================================================================ packets (for /fzac rec only; main thread only)

    private static boolean recording() {
        return ACTIVE && AcRecorder.on() && Minecraft.getMinecraft().isCallingFromMinecraftThread() && Minecraft.getMinecraft().theWorld != null;
    }

    public static void onMove(S14PacketEntity p) {
        if (!recording()) return;
        Entity e = p.getEntity(Minecraft.getMinecraft().theWorld);
        if (e instanceof EntityOtherPlayerMP) MOVED.add(e.getEntityId());
    }

    public static void onTeleport(S18PacketEntityTeleport p) {
        if (recording()) MOVED.add(p.getEntityId());
    }

    public static void onAnimation(int entityId, int type) {
        if (!recording()) return;
        if (type == 0) SWUNG.add(entityId);
        else if (type == 1) HURT.add(entityId);
    }

    public static void onStatus(S19PacketEntityStatus p) {
        if (!recording() || p.getOpCode() != 2) return;
        Entity e = p.getEntity(Minecraft.getMinecraft().theWorld);
        if (e != null) HURT.add(e.getEntityId());
    }

    // ================================================================ flags and alerts

    /** A violation level went up: flagged at the threshold; an alert again after the cooldown while it keeps rising. */
    @Override
    public void added(Track t, Check c) {
        double v = t.vl(c);
        if (v < PARAMS.threshold) return;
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
        f.vl.put(c, v);
        long now = System.currentTimeMillis();
        long cool = Math.round(Modules.cheatCooldown.get() * 1000.0);
        long last = f.lastAlert[c.ordinal()];
        // a replayed player without a readable name gets the tags only
        if (f.name != null && (last == 0 || now - last >= cool)) {
            f.lastAlert[c.ordinal()] = now;
            PENDING.put(t.id + ":" + c.code, new Object[]{t.id, c});
        }
    }

    /** The chat prefix of the cheat detection (same look as FzClient's other chat lines). */
    static final String PREFIX = "§8[§bFzClient§8]§r ";

    private static void flushAlerts(Minecraft mc) {
        if (PENDING.isEmpty()) return;
        List<Object[]> list = new ArrayList<Object[]>(PENDING.values());
        PENDING.clear();
        if (mc.thePlayer == null || !Modules.cheatChat.get()) return;
        boolean sound = false;
        for (Object[] a : list) {
            UUID id = (UUID) a[0];
            Check c = (Check) a[1];
            Flag f = FLAGS.get(id);
            if (f == null || !enabled(c)) continue;
            NetworkPlayerInfo info = mc.getNetHandler() == null ? null : mc.getNetHandler().getPlayerInfo(id);
            String name = info != null ? info.getGameProfile().getName() : f.name;
            String shown = info != null ? ScorePlayerTeam.formatPlayerName(info.getPlayerTeam(), name) : name;
            Double v = f.vl.get(c);
            String vl = String.format(Locale.ROOT, "%.1f", v == null ? 0.0 : v);
            String where = f.replay ? "§7[" + Lang.t("リプレイ") + (ReplayState.active && ReplayState.speedKnown
                    ? " " + ReplayState.speedText() : "") + "]§r " : "";
            ChatComponentText line = new ChatComponentText(PREFIX + where
                    + Lang.f("{0} が {1} の疑い (VL {2})", shown + "§r", c.colour + c.label + "§r", vl));
            HoverEvent hover = new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ChatComponentText(
                    "§7" + c.label + " VL " + vl + "/" + Checks.num(PARAMS.threshold) + "\n§7" + Lang.t("クリックで /wdr を入力 (送信はしません)")
                    ));
            line.setChatStyle(new ChatStyle().setChatHoverEvent(hover));
            ChatComponentText button = new ChatComponentText(" §8[§cWDR§8]");
            button.setChatStyle(new ChatStyle()
                    .setChatClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/wdr " + name))
                    .setChatHoverEvent(hover));
            line.appendSibling(button);
            mc.thePlayer.addChatMessage(line);
            devAlertLines++;
            devLastLine = line;
            sound = true;
        }
        if (sound && Modules.cheatSound.get()) mc.getSoundHandler().playSound(PositionedSoundRecord.create(new ResourceLocation("note.pling"), 1.6f));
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
        if (!Modules.cheatDetect.enabled || !Modules.cheatOn.get() || !Modules.cheatNametag.get()) return;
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
        float lift = dev.fzkc.fzhud.feature.Nametags.belowLift(p, distSq);   // the below-name score line (its height follows the nametag look)
        drawMark(mc, rm, text, e.x, e.y + p.height + 0.5 + lift + dev.fzkc.fzhud.feature.Levelhead.lift(p, distSq) + 0.3, e.z);
    }

    private static void drawMark(final Minecraft mc, final RenderManager rm, final String text, final double x, final double y, final double z) {
        if (dev.fzkc.fzhud.feature.WorldLabels.later(() -> drawMark(mc, rm, text, x, y, z))) return;   // shader pack: drawn when it is done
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
        dev.fzkc.fzhud.feature.WorldLabels.seeThrough();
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
        dev.fzkc.fzhud.feature.WorldLabels.depthTested();
        GlStateManager.depthMask(true);
        fr.drawString(text, -half, 0, 0xFFFFFFFF);
        GlStateManager.enableLighting();
        GlStateManager.disableBlend();
        GlStateManager.color(1f, 1f, 1f, 1f);
        GlStateManager.popMatrix();
    }

    // ================================================================ /fzac and dev test

    /** Lines for /fzac: each flagged player with the checks and their violation levels. */
    static List<String> listLines() {
        List<String> out = new ArrayList<String>();
        if (!featureOn()) return out;
        for (Flag f : FLAGS.values()) {
            if (f.name == null) continue;
            StringBuilder sb = new StringBuilder(f.replay ? "§7[" + Lang.t("リプレイ") + "] §f" : "§f").append(f.name).append("§7:");
            boolean any = false;
            for (Check c : f.checks) {
                if (!enabled(c)) continue;
                any = true;
                Double v = f.vl.get(c);
                sb.append(' ').append(c.colour).append(c.label).append(" §8(VL ")
                        .append(String.format(Locale.ROOT, "%.1f", v == null ? 0.0 : v)).append(")");
            }
            if (any) out.add(sb.toString());
        }
        return out;
    }

    /** DevTest: flags this player (first check) so the nametag mark shows. */
    public static void devFlag(UUID id, String name) {
        Flag f = new Flag();
        f.name = name;
        f.checks.add(Check.ALL[0]);
        f.vl.put(Check.ALL[0], 99.0);
        FLAGS.put(id, f);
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

    /** Dev test: a player's violation levels ("Eagle 37.4/10 ..."), "" when not watched or none. */
    public static String devVl(UUID id) {
        Track t = TRACKS.get(id);
        return t == null ? "" : Checks.vlText(t, PARAMS, false);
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

    /** Dev test: players watched in the last tick. */
    public static int devTracks() {
        int n = 0;
        for (Track t : TRACKS.values()) if (t.lastSeen >= tick - 1) n++;
        return n;
    }

    /** Dev test: is this entity watched right now? */
    public static boolean devTracked(int entityId) {
        for (Track t : TRACKS.values()) if (t.entityId == entityId && t.lastSeen >= tick - 1) return true;
        return false;
    }

    /** Dev test: the key of a replayed player (kept by name there). */
    static UUID devReplayKey(String name) {
        boolean was = replayMode;
        replayMode = true;
        UUID k = keyFor(new UUID(0x2000L, 0x8000000000000000L), name);
        replayMode = was;
        return k;
    }

    /** Dev test: the flags of a replayed player (kept by name there). */
    public static String devReplayFlags(String name) {
        return devFlags(devReplayKey(name));
    }

    /** Dev test: the checks switched on for the next tick ("NS,AB,EG,SC threshold=10"). */
    public static String devParamsOn() {
        StringBuilder sb = new StringBuilder();
        for (Check c : Check.ALL) {
            if (!PARAMS.on[c.ordinal()]) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(c.code);
        }
        return sb + " threshold=" + Checks.num(PARAMS.threshold);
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

    /** Dev test: as if you right-clicked a replay item with this name. */
    public static void devUse(String itemName) { ReplayState.onUse(itemName); }

    public static List<String> devDebugLines() { return new ArrayList<String>(DEBUG_LINES); }
}
