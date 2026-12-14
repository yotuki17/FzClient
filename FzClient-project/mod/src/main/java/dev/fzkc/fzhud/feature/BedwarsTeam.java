package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.hud.TeamColorBadge;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.GamePhase;
import dev.fzkc.fzhud.stats.Stats;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.scoreboard.Score;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bed Wars: which team you are on, told once when the game starts (a big title in the team colour, one chat line
 * and a short sound), and kept for the small Team Color HUD badge.
 * <p>
 * Only on Hypixel, in a Bed Wars game (not a lobby, not a replay). Read from your own scoreboard team (Hypixel's
 * nametag prefix "§cR " / "§9B ": the colour code and the team letter have to fit together, so a grey waiting-lobby
 * team is not taken for Gray), else from the sidebar line with "YOU" ("R Red: ✔ YOU"). Looked for from 1 s after the
 * start, four times a second; nothing is shown when it is not known within 10 s. Everything starts over with a new
 * game or world.
 */
public final class BedwarsTeam {
    /** A Bed Wars team: Japanese name (en.txt has the English), colour code, sidebar letter. */
    public static final class Team {
        public final String name, word;
        public final char code, letter;
        public final int rgb;

        Team(String name, String word, char code, char letter, int rgb) {
            this.name = name;
            this.word = word;
            this.code = code;
            this.letter = letter;
            this.rgb = rgb;
        }

        /** "赤チーム" / "Red team". */
        public String label() { return Lang.t(name); }
    }

    public static final Team[] TEAMS = {
            new Team("赤チーム", "Red", 'c', 'R', 0xFFFF5555),
            new Team("青チーム", "Blue", '9', 'B', 0xFF5555FF),
            new Team("緑チーム", "Green", 'a', 'G', 0xFF55FF55),
            new Team("黄色チーム", "Yellow", 'e', 'Y', 0xFFFFFF55),
            new Team("水色チーム", "Aqua", 'b', 'A', 0xFF55FFFF),
            new Team("白チーム", "White", 'f', 'W', 0xFFFFFFFF),
            new Team("ピンクチーム", "Pink", 'd', 'P', 0xFFFF55FF),
            new Team("灰色チーム", "Gray", '8', 'S', 0xFF8A8A8A),
    };

    private static final long FIRST_LOOK_MS = 1000L, GIVE_UP_MS = 10_000L, SHOW_MS = 3000L, FADE_MS = 500L;
    /** Sidebar: "R Red: ✔ YOU" (after junk characters are dropped). */
    private static final Pattern SIDEBAR = Pattern.compile("\\b(Red|Blue|Green|Yellow|Aqua|White|Pink|Gray|Grey)\\b\\s*:.*\\bYOU\\b");
    /** Everything but printable ASCII (Hypixel puts emoji into sidebar lines so they stay unique). */
    private static final Pattern JUNK = Pattern.compile("[^\\x20-\\x7E]");

    /** Your team in this game, null while not known. */
    private static Team team;
    /** The game the state is for (GamePhase.game()) and its world. */
    private static int game = Integer.MIN_VALUE;
    private static Object world;
    /** When the start was seen (0 = not yet), and whether the looking is over (found or given up). */
    private static long startSeen;
    private static boolean done;
    /** When your team was found (0 = not yet): the HUD badge shows for SHOW_MS from then. */
    private static long foundAt;
    private static int ticks;

    /** Developer check: counts on Hypixel in a Bed Wars game (the test runs in single player). */
    public static boolean devOn;
    public static int devTitles;
    public static String devFrom;

    public static Team team() { return team; }

    /** True in a Bed Wars game on Hypixel (not a lobby, not a replay). */
    private static boolean eligible() {
        if (devOn) return true;
        return Stats.onHypixel() && Stats.current == Game.BEDWARS && !Stats.lobby && !Stats.replay && !Stats.replayChat;
    }

    private static boolean badgeWanted() {
        return TeamColorBadge.instance != null && TeamColorBadge.instance.enabled;
    }

    /** Shown by the badge: in a game, for SHOW_MS after your team was found. */
    public static boolean showBadge() {
        return team != null && foundAt != 0 && System.currentTimeMillis() - foundAt < SHOW_MS && eligible();
    }

    /** The badge's opacity: fades out over the last FADE_MS (1 in the HUD editor). */
    public static float badgeFade() {
        if (foundAt == 0) return 1f;
        long left = SHOW_MS - (System.currentTimeMillis() - foundAt);
        return Math.max(0f, Math.min(1f, left / (float) FADE_MS));
    }

    private static void reset() {
        team = null;
        startSeen = 0;
        done = false;
        foundAt = 0;
        devFrom = null;
    }

    /** Developer check: a new game. */
    public static void devNewGame() {
        reset();
        game = Integer.MIN_VALUE;
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld != world) {
            world = mc.theWorld;
            reset();
        }
        if (mc.theWorld == null || mc.thePlayer == null) return;
        if (++ticks % 5 != 0) return;   // four times a second
        if (!badgeWanted()) return;
        if (!eligible()) {
            if (team != null || startSeen != 0) reset();
            return;
        }
        int g = GamePhase.game();
        if (g != game) {
            game = g;
            reset();
        }
        if (done) return;
        long now = System.currentTimeMillis();
        if (startSeen == 0) {
            if (!GamePhase.started()) return;
            startSeen = now;
        }
        if (now - startSeen < FIRST_LOOK_MS) return;
        Team t = fromScoreboardTeam(mc);
        String from = "team";
        if (t == null) {
            t = fromSidebar(mc);
            from = "sidebar";
        }
        if (t == null) {
            if (now - startSeen > GIVE_UP_MS) done = true;
            return;
        }
        team = t;
        done = true;
        devFrom = from;
        foundAt = now;
        devTitles++;   // developer check: times a team was found
    }

    /** Your scoreboard team (Hypixel's nametag prefix), by your name or your nick's. */
    private static Team fromScoreboardTeam(Minecraft mc) {
        Scoreboard sb = mc.theWorld.getScoreboard();
        Team t = ofPrefix(sb.getPlayersTeam(mc.thePlayer.getName()));
        if (t != null) return t;
        NetworkPlayerInfo info = mc.thePlayer.sendQueue == null ? null : mc.thePlayer.sendQueue.getPlayerInfo(mc.thePlayer.getUniqueID());
        if (info == null || info.getGameProfile() == null) return null;
        String shown = info.getGameProfile().getName();
        if (shown == null || shown.equals(mc.thePlayer.getName())) return null;
        return ofPrefix(sb.getPlayersTeam(shown));
    }

    /**
     * The team of a prefix like "§cR " or "§c§lR §r": the letter must be the team's, and a colour code before it
     * (when there is one) must be the team's too. Gray is "§8S" (or "§7S", or G in grey).
     */
    public static Team ofPrefix(ScorePlayerTeam st) {
        if (st == null) return null;
        String p = st.getColorPrefix();
        if (p == null || p.isEmpty()) return null;
        char colour = 0;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '§' && i + 1 < p.length()) {
                char k = Character.toLowerCase(p.charAt(++i));
                if ("0123456789abcdef".indexOf(k) >= 0) colour = k;
                continue;
            }
            if (c == ' ') continue;
            // the first real character: the team letter, followed by a space or the end
            if (i + 1 < p.length() && p.charAt(i + 1) != ' ' && p.charAt(i + 1) != '§') return null;
            boolean grey = colour == '8' || colour == '7';
            for (Team t : TEAMS) {
                boolean colourFits = colour == 0 || colour == t.code || grey && t.code == '8';
                boolean letterFits = c == t.letter || t.code == '8' && c == 'G' && grey;
                if (colourFits && letterFits) return t;
            }
            return null;
        }
        return null;
    }

    /** The sidebar line with "YOU": "R Red: ✔ YOU". */
    private static Team fromSidebar(Minecraft mc) {
        Scoreboard sb = mc.theWorld.getScoreboard();
        ScoreObjective o = sb.getObjectiveInDisplaySlot(1);
        if (o == null) return null;
        for (Score s : sb.getSortedScores(o)) {
            String name = s.getPlayerName();
            if (name == null || name.startsWith("#")) continue;
            String line = EnumChatFormatting.getTextWithoutFormattingCodes(ScorePlayerTeam.formatPlayerName(sb.getPlayersTeam(name), name));
            if (line == null || line.indexOf('Y') < 0) continue;
            Matcher m = SIDEBAR.matcher(JUNK.matcher(line).replaceAll(""));
            if (!m.find()) continue;
            String word = m.group(1);
            if (word.equals("Grey")) word = "Gray";
            for (Team t : TEAMS) if (t.word.equals(word)) return t;
        }
        return null;
    }
}
