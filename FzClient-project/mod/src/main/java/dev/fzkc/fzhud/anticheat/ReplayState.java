package dev.fzkc.fzhud.anticheat;

import dev.fzkc.fzhud.stats.Stats;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.scoreboard.Score;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraft.world.WorldSettings;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Is this world a Hypixel replay (watching a recorded game), and at what speed is it playing? Worked out once a
 * second from several signals; when they are not clear it says "no". Like Mellow, the checks run on the replayed
 * players either way: this only labels the alerts, keys the replayed players by name and fills /fzac debug and /fzac replay.
 *
 * Signals: the server's location says REPLAY (Hypixel Mod API / locraw gametype), the sidebar title says REPLAY or
 * ATLAS, the chat said "Attempting to load replay..." just before this world, the replay's hotbar items (pause,
 * speed, 10s forwards / backwards...), and "[Viewer]" in your own tab name.
 *
 * Playback speed: a replay starts at 1x. A click on a speed item makes it unknown (the server may skip a click), until
 * an item name / the action bar shows the speed, or the world clock (once seen to follow the playback) runs at 1x
 * again. The pause item pauses and the 10s items seek. When the world clock runs clearly faster or slower than real
 * time, or stops after running, the speed counts as not 1x / paused too.
 */
public final class ReplayState {
    private ReplayState() {}

    static final float[] SPEEDS = {0.25f, 0.5f, 1f, 2f, 4f};
    private static final String[] HOTBAR_WORDS = {"PAUSE", "RESUME", "SPEED", "10S", "10 S", "BACKWARD", "FORWARD", "REWIND", "REPLAY"};

    /** Watching a replay right now (the verdict of the last check). */
    static boolean active;
    /** Speed step (index into SPEEDS, 2 = 1x) and whether it is still known. */
    static int speedIdx = 2;
    static boolean speedKnown = true;
    static boolean paused;
    /** Dev test: the verdict forced. */
    static boolean devForce;

    // signals of the last check (also shown by /fzac replay)
    static boolean sigApi, sigTitle, sigChat, sigViewer, sigSpectator;
    static int sigHotbar;
    static String title = "", gameLine = "", lastActionBar = "";
    static final List<String> hotbarNames = new ArrayList<String>();

    // world clock (S03): the last reference point and the last rates seen
    private static long refWorld = -1, refNanos;
    private static final float[] RATES = new float[3];
    private static int rateN, zeroRun;
    static float clockRate = -1f;
    /** clockMoved: the clock was seen running in this replay (a clock that never moves says nothing about pauses). */
    static boolean clockNot1, clockPaused, clockMoved, clockFollows;
    /** The playback speed read from an item name ("Speed: 2x"), -1 = none seen. */
    static int textIdx = -1;
    private static int lastUseTick = -1000;
    /**
     * Per world (cleared only by worldReset): the replay was already seen in this world (a verdict that drops for a
     * moment and comes back must not start again at a "known" 1x), and a speed / pause / seek control was used while
     * the verdict was still "no" (e.g. while the location was being asked).
     */
    static boolean wasActiveInWorld, clickedWhileOff;
    private static final java.util.regex.Pattern SPEED_TEXT =
            java.util.regex.Pattern.compile("(?<![\\d.])(0?\\.25|0?\\.5|1|2|4)(?:\\.0)?\\s*[X×]");
    /** A "Play" button (the pause item renamed), not "Replay" / "Display" / "Play Again". */
    private static final java.util.regex.Pattern PLAY_WORD = java.util.regex.Pattern.compile("\\bPLAY\\b");

    static boolean isPlayButton(String upper) {
        return PLAY_WORD.matcher(upper).find() && !upper.contains("AGAIN");
    }

    /** A new world: everything starts over (the only place the per-world memory is cleared). */
    static void worldReset() {
        reset();
        wasActiveInWorld = false;
        clickedWhileOff = false;
        lastUseTick = -1000;
    }

    /**
     * The verdict changes. The first time in a world the replay starts at 1x (unless a control was used before);
     * when it comes back in the same world the speed is unknown until the item text / action bar / clock shows it,
     * and the pause state is kept.
     */
    static void setActive(boolean v) {
        if (v == active) return;
        if (v && !wasActiveInWorld) {
            boolean keepClock = refWorld >= 0;
            long rw = refWorld, rn = refNanos;
            boolean p = paused, clicked = clickedWhileOff;
            reset();
            if (keepClock) {
                refWorld = rw;
                refNanos = rn;
            }
            paused = p;
            if (clicked) speedKnown = false;
        } else if (v) {
            speedKnown = false;
        }
        active = v;
        if (v) wasActiveInWorld = true;
    }

    static void reset() {
        active = false;
        speedIdx = 2;
        speedKnown = true;
        paused = false;
        refWorld = -1;
        rateN = 0;
        zeroRun = 0;
        clockRate = -1f;
        clockNot1 = false;
        clockPaused = false;
        clockMoved = false;
        clockFollows = false;
        textIdx = -1;
    }

    /** Playing at a known 1x, not paused, and the world clock does not say otherwise (the checks run at any speed; shown in /fzac debug and the alerts). */
    static boolean normalSpeed() {
        if (devForce) return speedKnown && speedIdx == 2 && !paused;
        return speedKnown && speedIdx == 2 && !paused && !clockNot1 && !clockPaused;
    }

    static boolean isPaused() {
        return paused || (!devForce && clockPaused);
    }

    static String speedText() {
        if (!speedKnown) return "?";
        float v = SPEEDS[speedIdx];
        return (v == (int) v ? String.valueOf((int) v) : String.valueOf(v)) + "x";
    }

    static String strip(String s) {
        if (s == null) return "";
        String t = EnumChatFormatting.getTextWithoutFormattingCodes(s);
        return t == null ? "" : t;
    }

    /** Works the verdict out again (once a second). Returns true when it just turned on. */
    static boolean evaluate(Minecraft mc) {
        if (devForce) {
            boolean was = active;
            setActive(true);
            return !was;
        }
        sigApi = Stats.replay;
        sigChat = Stats.replayChat;
        readSidebar(mc);
        String t = title.toUpperCase(Locale.ROOT);
        sigTitle = t.contains("REPLAY") || t.contains("ATLAS");
        textIdx = -1;
        sigHotbar = hotbarHits(mc);
        int ti = textIdx;
        sigViewer = false;
        NetworkPlayerInfo own = mc.getNetHandler() == null ? null : mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        if (own != null) sigViewer = isViewer(own);
        sigSpectator = mc.playerController != null && mc.playerController.getCurrentGameType() == WorldSettings.GameType.SPECTATOR;
        boolean v = sigApi || sigTitle
                || (sigChat && (sigHotbar >= 1 || sigViewer || sigSpectator))
                || (sigHotbar >= 2 && (sigViewer || sigSpectator))
                || sigHotbar >= 4;
        boolean turnedOn = v && !active;
        setActive(v);
        textIdx = ti;
        if (active && ti >= 0) {
            speedIdx = ti;
            speedKnown = true;
        }
        return turnedOn;
    }

    private static void readSidebar(Minecraft mc) {
        title = "";
        gameLine = "";
        if (mc.theWorld == null) return;
        Scoreboard sb = mc.theWorld.getScoreboard();
        ScoreObjective o = sb.getObjectiveInDisplaySlot(1);
        if (o == null) return;
        title = strip(o.getDisplayName()).trim();
        Collection<Score> scores = sb.getSortedScores(o);
        StringBuilder g = new StringBuilder();
        int n = 0;
        for (Score s : scores) {
            if (++n > 15) break;
            String name = s.getPlayerName();
            if (name == null || name.startsWith("#")) continue;
            String line = strip(ScorePlayerTeam.formatPlayerName(sb.getPlayersTeam(name), name)).trim();
            String u = line.toUpperCase(Locale.ROOT);
            if (u.startsWith("GAME:") || u.startsWith("MODE:")) g.append(line).append(' ');
        }
        gameLine = g.toString().trim();
    }

    /** How many hotbar slots hold one of the replay's control items. */
    static int hotbarHits(Minecraft mc) {
        hotbarNames.clear();
        if (mc.thePlayer == null) return 0;
        int hits = 0;
        ItemStack[] inv = mc.thePlayer.inventory.mainInventory;
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv[i];
            if (st == null) continue;
            String n = strip(st.getDisplayName()).toUpperCase(Locale.ROOT);
            hotbarNames.add(i + ":" + n);
            boolean hit = false;
            for (String w : HOTBAR_WORDS) if (n.contains(w)) hit = true;
            if (isPlayButton(n)) hit = true;
            if (i == 8 && st.getItem() == Items.nether_star && (n.contains("SETTING") || n.contains("REPLAY"))) hit = true;
            if (hit) hits++;
            // only a name that shows the current speed (a button's name may show the speed it changes to)
            if (n.contains("SPEED") && !n.contains("INCREASE") && !n.contains("DECREASE") && !n.contains("FASTER")
                    && !n.contains("SLOWER") && !n.contains("+") && !n.contains("-")) speedFromText(n);
        }
        return hits;
    }

    /** "SPEED: 2X" / "CURRENT SPEED 0.5x" in an item name: the playback speed as the server shows it. */
    static void speedFromText(String upper) {
        java.util.regex.Matcher m = SPEED_TEXT.matcher(upper);
        if (!m.find()) return;
        float v = Float.parseFloat(m.group(1).startsWith(".") ? "0" + m.group(1) : m.group(1));
        for (int i = 0; i < SPEEDS.length; i++) {
            if (Math.abs(SPEEDS[i] - v) < 0.01f) {
                textIdx = i;
                if (active) {
                    speedIdx = i;
                    speedKnown = true;
                }
            }
        }
    }

    /** "[Viewer]" in the tab name (other people watching the same replay). */
    static boolean isViewer(NetworkPlayerInfo i) {
        if (i == null) return false;
        IChatComponent d = i.getDisplayName();
        String s = d != null ? d.getUnformattedText()
                : ScorePlayerTeam.formatPlayerName(i.getPlayerTeam(), i.getGameProfile().getName());
        return strip(s).toUpperCase(Locale.ROOT).contains("VIEWER");
    }

    /** You right-clicked with an item while in a replay: follows the speed, pause and seek buttons. */
    static void onUse(String itemName) {
        // one click can fire the event twice (block, then air) and a held button repeats every 4 ticks
        if (AntiCheat.tick - lastUseTick < 3) return;
        String n = strip(itemName).toUpperCase(Locale.ROOT);
        boolean speed = n.contains("SPEED") || n.contains("FASTER") || n.contains("SLOWER");
        boolean resume = n.contains("RESUME") || n.contains("UNPAUSE") || isPlayButton(n);
        boolean pause = !resume && n.contains("PAUSE");
        boolean seek = n.contains("BACKWARD") || n.contains("FORWARD") || n.contains("REWIND") || n.contains("10S")
                || n.contains("10 S") || n.contains("SKIP");
        if (!active) {
            // not (yet) known to be a replay: remembered, so the replay does not start at a "known" 1x
            if (speed || resume || pause || seek) {
                lastUseTick = AntiCheat.tick;
                clickedWhileOff = true;
                if (resume) paused = false;
                else if (pause) paused = !paused;
            }
            return;
        }
        lastUseTick = AntiCheat.tick;
        if (speed) {
            // counted for the display only: the server may skip a fast second click, so after a speed change the
            // speed counts as unknown until the item text or the world clock shows it again (a wrong "1x" would be
            // shown in /fzac debug and the alerts)
            if (n.contains("INCREASE") || n.contains("FASTER") || n.contains("+")) speedIdx = Math.min(4, speedIdx + 1);
            else if (n.contains("DECREASE") || n.contains("SLOWER") || n.contains("-")) speedIdx = Math.max(0, speedIdx - 1);
            speedKnown = false;
            AntiCheat.onSeek(false);
        } else if (resume) {
            paused = false;
            AntiCheat.onSeek(false);
        } else if (pause) {
            paused = !paused;
            AntiCheat.onSeek(false);
        } else if (seek) {
            AntiCheat.onSeek(true);
        }
    }

    /**
     * A menu (chest-style GUI) was opened: the speed or the position may be changed in it without any item click, so
     * the speed counts as unknown until the item text / action bar / clock shows it again.
     */
    static void onMenu() {
        if (!active) {
            clickedWhileOff = true;
            return;
        }
        speedKnown = false;
        AntiCheat.onSeek(false);
    }

    /** The world clock from a time update (main thread). */
    static void onTime(long world, long nanos) {
        if (refWorld < 0) {
            refWorld = world;
            refNanos = nanos;
            return;
        }
        long dw = world - refWorld;
        double dr = (nanos - refNanos) / 50e6;   // real ticks
        if (dw < 0 || dw > Math.max(200, dr * 6)) {
            // jumped: the replay was moved back or forward
            refWorld = world;
            refNanos = nanos;
            rateN = 0;
            if (active) AntiCheat.onSeek(true);
            return;
        }
        if (dr < 10) return;
        zeroRun = dw == 0 ? zeroRun + 1 : 0;
        if (dw > 0) clockMoved = true;
        // a clock that never ran in this replay says nothing (the server may send a fixed time)
        clockPaused = zeroRun >= 2 && clockMoved;
        float r = (float) (dw / dr);
        RATES[rateN % 3] = r;
        rateN++;
        if (rateN >= 3) {
            float lo = Math.min(RATES[0], Math.min(RATES[1], RATES[2])), hi = Math.max(RATES[0], Math.max(RATES[1], RATES[2]));
            if (hi <= lo * 1.3f + 0.01f) {
                clockRate = (lo + hi) / 2f;
                clockNot1 = clockRate < 0.8f || clockRate > 1.25f;
                if (clockNot1 && clockRate > 0.1f) clockFollows = true;
                // the clock follows the playback (it was seen run faster or slower) and runs at 1x again
                if (active && clockFollows && !clockNot1 && !speedKnown) {
                    speedIdx = 2;
                    speedKnown = true;
                }
            }
        }
        refWorld = world;
        refNanos = nanos;
    }

    /** A short summary for /fzac debug. */
    static String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(dev.fzkc.fzhud.util.Lang.t("リプレイ")).append(": ").append(dev.fzkc.fzhud.util.Lang.t("速度")).append(' ')
                .append(speedText());
        if (isPaused()) sb.append(' ').append(dev.fzkc.fzhud.util.Lang.t("一時停止中"));
        if (clockRate > 0) sb.append(" §8(clock ").append(Math.round(clockRate * 100) / 100.0).append("x)");
        if (!normalSpeed()) {
            sb.append(" §e").append(dev.fzkc.fzhud.util.Lang.t("速度が1倍でないので VL の増え方が試合中と違う"));
            if (!speedKnown) sb.append(" §8(").append(dev.fzkc.fzhud.util.Lang.t("速度を変えたら1倍かわからない・リプレイを開き直すと1倍から")).append(')');
        }
        return sb.toString();
    }

    /** Everything that was looked at (for /fzac replay and the log). */
    static List<String> describe(Minecraft mc) {
        List<String> out = new ArrayList<String>();
        if (mc.thePlayer != null && !devForce) {
            readSidebar(mc);
            sigHotbar = hotbarHits(mc);
        }
        out.add("replay=" + active + " speed=" + speedText() + " paused=" + isPaused() + " normal=" + normalSpeed()
                + " clock=" + (clockRate < 0 ? "?" : String.valueOf(Math.round(clockRate * 100) / 100.0))
                + " clockMoved=" + clockMoved + " clockFollows=" + clockFollows + " counted=" + SPEEDS[speedIdx] + "x text="
                + (textIdx < 0 ? "-" : SPEEDS[textIdx] + "x"));
        out.add("api=" + sigApi + " (type=" + Stats.locType + " mode=" + Stats.locMode
                + " lobby=" + Stats.locLobby + " map=" + Stats.map + " rawMode=" + Stats.rawMode
                + ") chat=" + sigChat + " title=" + sigTitle + " hotbar=" + sigHotbar + " viewer=" + sigViewer + " spectator=" + sigSpectator);
        out.add("sidebar='" + title + "' " + gameLine);
        out.add("hotbar " + hotbarNames);
        out.add("actionbar '" + lastActionBar + "'");
        if (mc.getNetHandler() != null && mc.thePlayer != null) {
            NetworkPlayerInfo own = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
            out.add("own tab=" + (own == null ? "none" : own.getDisplayName() == null ? "(no display name)" : strip(own.getDisplayName().getUnformattedText())));
        }
        return out;
    }
}
