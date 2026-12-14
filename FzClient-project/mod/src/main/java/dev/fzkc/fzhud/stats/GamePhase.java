package dev.fzkc.fzhud.stats;

import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.regex.Pattern;

/**
 * Where you are in a Hypixel game: its waiting lobby (before the start) or the game itself. A main lobby is neither
 * ({@link Stats#lobby}). The game has started once a start line came ("Protect your bed and destroy the enemy beds.",
 * "Cages opened! FIGHT!", "The game has started!", or a second after "The game starts in 1 second!"), or once the
 * sidebar of a game world no longer shows the waiting lobby's "Players: 3/8" / "Starting in" / "Waiting..." for 3 s
 * (only when a waiting lobby was seen, or in a game FzClient knows: SkyBlock, Pit and the like never "start").
 * <p>
 * A world change within 15 s of the start (or of the last countdown second) is the game moving you to its own world:
 * the game stays started and stays the same game ({@link #game()}), unless the new world shows a waiting lobby.
 */
public final class GamePhase {
    private static final Pattern COUNTDOWN = Pattern.compile("The (?:game|match) starts in 1 seconds?!?$");
    private static final String[] START = {
            "Protect your bed and destroy the enemy beds.", "Cages opened! FIGHT!", "The game has started!"
    };
    private static final long CARRY_MS = 15_000L;

    private static Object world;
    /** When the game started (0 = not yet). */
    private static long startedAt;
    /** "starts in 1 second" was seen: the game starts at this time (0 = no countdown). */
    private static long countdownEnd;
    /** When the sidebar was last read (at most twice a second). */
    private static long sidebarAt;
    /** Since when the sidebar of this game world has had no waiting lobby line (0 = it has one). */
    private static long notWaitingSince;
    /** A waiting lobby sidebar was seen in this game. */
    private static boolean sawWaiting;
    /** The started state came over from the previous world (the game moved you as it started). */
    private static boolean carried;
    /** Counts games: goes up on every world change that is not the game moving you as it starts. */
    private static int game;
    /** Developer check: forces the phase (-1 = off, 0 = waiting lobby, 1 = started). */
    static int devForce = -1;

    /** Developer check from other packages (the billiards gate test): -1 = off, 0 = waiting lobby, 1 = started. */
    public static void devForce(int v) { devForce = v; }
    private static final org.apache.logging.log4j.Logger LOG = org.apache.logging.log4j.LogManager.getLogger("FzClient-Stats");

    public GamePhase() {}

    private static void checkWorld() {
        Object w = Minecraft.getMinecraft().theWorld;
        if (w == world) return;
        world = w;
        long now = System.currentTimeMillis();
        sidebarAt = 0;
        notWaitingSince = 0;
        boolean carry = w != null && (startedAt != 0 && now - startedAt < CARRY_MS
                || countdownEnd != 0 && now - countdownEnd < CARRY_MS);
        if (carry) {
            if (startedAt == 0) startedAt = Math.min(countdownEnd, now);
            countdownEnd = 0;
            carried = true;
            LOG.info("game phase: new world right at the start, still the same game");
        } else {
            startedAt = 0;
            countdownEnd = 0;
            carried = false;
            sawWaiting = false;
            game++;
        }
    }

    /** True in a game world (not a main lobby) whose location the server has told. */
    private static boolean gameWorld() {
        return Stats.located && !Stats.lobby && Stats.onHypixel();
    }

    /** True once the game has begun. */
    public static boolean started() {
        if (devForce >= 0) return devForce == 1;
        checkWorld();
        if (!gameWorld()) return false;
        long now = System.currentTimeMillis();
        if (startedAt == 0 && countdownEnd != 0 && now >= countdownEnd) start(now, "countdown");
        if (startedAt != 0 && !carried) return true;
        Minecraft mc = Minecraft.getMinecraft();
        if (now - sidebarAt > 500) {
            sidebarAt = now;
            boolean hasSidebar = mc.theWorld != null && mc.theWorld.getScoreboard().getObjectiveInDisplaySlot(1) != null;
            boolean lobbyLines = hasSidebar && Encounters.waiting(mc);
            if (lobbyLines) {
                sawWaiting = true;
                if (carried) {
                    // not the game moving you: a new waiting lobby (you queued the next game quickly)
                    carried = false;
                    startedAt = 0;
                    game++;
                    LOG.info("game phase: new waiting lobby");
                }
            }
            // no sidebar yet (the world is still loading): not known, count it as waiting
            if (!hasSidebar || lobbyLines) notWaitingSince = 0;
            else if (notWaitingSince == 0) notWaitingSince = now;
        }
        boolean settled = notWaitingSince != 0 && now - notWaitingSince >= 3000;
        if (startedAt != 0) {
            if (settled) carried = false;   // the moved-to world is the game: no more sidebar reading
            return true;
        }
        // a sidebar that is still being filled in can miss its lines for a moment: it has to stay so for 3 s
        if (settled && (sawWaiting || Stats.current != null)) start(now, "sidebar");
        return startedAt != 0;
    }

    /** True in a game's waiting lobby, before the game has begun. */
    public static boolean waiting() {
        if (devForce >= 0) return devForce == 0;
        return gameWorld() && !started();
    }

    /** True when this game had a real waiting lobby (or a start line): not SkyBlock, Pit, Housing and the like. */
    public static boolean lobbySeen() {
        if (devForce >= 0) return true;
        checkWorld();
        return sawWaiting || startedAt != 0;
    }

    /** When the game started (0 = not started, or not in a game). */
    public static long startedAt() {
        if (devForce == 1 && startedAt == 0) startedAt = System.currentTimeMillis();
        return started() ? startedAt : 0;
    }

    /** The game you are in: changes with every new game, not when a game moves you to its world as it starts. */
    public static int game() {
        checkWorld();
        return game;
    }

    private static void start(long now, String why) {
        startedAt = now;
        countdownEnd = 0;
        carried = false;
        LOG.info("game phase: started (" + why + ")");
    }

    /** Reads the sidebar on its own, so the phase is right even when nobody asks for a while. */
    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || devForce >= 0) return;
        if (Minecraft.getMinecraft().theWorld == null) return;
        started();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void onChat(ClientChatReceivedEvent event) {
        if (event.type == 2 || event.message == null) return;
        String plain = net.minecraft.util.EnumChatFormatting.getTextWithoutFormattingCodes(event.message.getUnformattedText());
        if (plain == null || plain.indexOf(':') >= 0) return;   // someone talking
        checkWorld();
        if (startedAt != 0 && !carried) return;
        String t = plain.trim();
        for (String s : START) {
            if (t.equals(s)) {
                if (startedAt == 0) start(System.currentTimeMillis(), "\"" + t + "\"");
                else carried = false;
                return;
            }
        }
        if (startedAt != 0) return;
        if (COUNTDOWN.matcher(t).find()) countdownEnd = System.currentTimeMillis() + 1000;
        else if (t.contains("Start cancelled") || t.contains("countdown has been cancelled")) countdownEnd = 0;
    }
}
