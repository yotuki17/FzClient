package dev.fzkc.fzhud.stats;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.chat.KnownNames;
import dev.fzkc.fzhud.feature.BedwarsTeam;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Party Callout (Bed Wars on Hypixel): when the game start list is ready (everyone, their stats and tags loaded, or
 * the list's time limit), one party chat line names the ONE team to go for: a team with a tagged player first
 * ("Green is cheating"), then a sweat team ("Blue is sweat"), then the strongest team over the watch line ("Blue"),
 * or "Free" when every enemy is weak. Nothing when it is in between or too little is known. Only in a party (one of
 * its members is in this game), never your own team, once per game.
 */
public class PartyCallout {
    private static final org.apache.logging.log4j.Logger LOG = org.apache.logging.log4j.LogManager.getLogger("FzClient-Stats");
    /**
     * "Free" only when at most this share of the enemies has no known stats: a nick or a hidden profile is often a
     * sweat, so a game full of unknowns must not be called free.
     */
    private static final double FREE_UNKNOWN_SHARE = 0.25;
    /** 1.8.9 servers drop chat messages over 100 characters. */
    private static final int MAX_CHAT = 100;

    /** GamePhase.game() of the game the callout was decided for (one decision per game, sent or not). */
    private static int decidedGame = Integer.MIN_VALUE;
    private static boolean decidedAny;
    private static String pending;
    private static long sendAt;
    private static Object pendingWorld;

    /** DevTest: gets the whole "/pc ..." line instead of sending it. */
    public static volatile java.util.function.Consumer<String> devSend;
    /** DevTest: why the last decision sent nothing ("" when it sent). */
    public static volatile String devWhy = "";

    /** DevTest: the next game start decides again (as in a new game). */
    public static void devNewGame() {
        decidedAny = false;
        decidedGame = Integer.MIN_VALUE;
        pending = null;
        pendingWorld = null;
        devWhy = "";
    }

    /** The callout may run here: the start list has to be made for it even when the list itself is not shown. */
    static boolean wanted() {
        return Modules.partyCallout.enabled && Modules.stats.enabled && Stats.onHypixel() && Stats.current == Game.BEDWARS
                && !Stats.lobby && !Stats.replay && !Stats.replayChat;
    }

    /** One enemy team as the start list saw it. */
    private static final class TeamInfo {
        final BedwarsTeam.Team team;
        int players, tagged, known, atSweat;
        double best = -1;

        TeamInfo(BedwarsTeam.Team team) {
            this.team = team;
        }
    }

    /**
     * Called once the game start list is final. names: the players of the list (not you); myTeam: your team's
     * Denick.teamKey.
     */
    static void decide(Minecraft mc, List<String> names, String myTeam) {
        if (!wanted()) return;
        int game = GamePhase.game();
        if (decidedAny && decidedGame == game) {
            why("already decided in this game");
            return;
        }
        decidedAny = true;
        decidedGame = game;
        if (mc.thePlayer == null || mc.thePlayer.sendQueue == null) return;

        Set<String> party = partyPresent(mc, names);
        if (party == null) {
            why("not in a party (or no party member in this game)");
            return;
        }
        NetworkPlayerInfo me = mc.thePlayer.sendQueue.getPlayerInfo(mc.thePlayer.getUniqueID());
        if (myTeam == null || me == null || BedwarsTeam.ofPrefix(me.getPlayerTeam()) == null) {
            why("own team unknown");
            return;
        }

        double sweat = Modules.pcSweat.get(), watch = Modules.pcWatch.get(), free = Modules.pcFree.get();
        Map<BedwarsTeam.Team, TeamInfo> teams = new LinkedHashMap<>();
        for (BedwarsTeam.Team t : BedwarsTeam.TEAMS) teams.put(t, new TeamInfo(t));
        int enemies = 0, known = 0, unknown = 0;
        double worst = -1;
        for (String name : names) {
            NetworkPlayerInfo info = mc.thePlayer.sendQueue.getPlayerInfo(name);
            String key = Denick.teamKey(info);
            if (key == null || key.equals(myTeam)) continue;   // your own team never counts
            if (isParty(party, name)) continue;   // a party member on another team (split in doubles)
            enemies++;
            BedwarsTeam.Team team = BedwarsTeam.ofPrefix(info.getPlayerTeam());
            if (team == null) {   // a team that cannot be named
                unknown++;
                continue;
            }
            TeamInfo ti = teams.get(team);
            ti.players++;
            UUID id = ChatStats.idOf(name);   // a nick: the real player once denicked, else null
            boolean tagged = Modules.pcTags.get() && id != null
                    && (!Tags.get(id).isEmpty() && !TagIgnore.ignored(id) || dev.fzkc.fzhud.feature.Watchlist.listed(id, name));
            if (tagged) ti.tagged++;
            PlayerData d = id == null ? null : StatsApi.get(id, name);
            double f = d == null || d.nicked ? Double.NaN : ChatStats.fkdr(d, Game.BEDWARS);
            if (Double.isNaN(f)) {
                unknown++;
                continue;
            }
            known++;
            worst = Math.max(worst, f);
            ti.best = Math.max(ti.best, f);
            if (f + 1e-9 >= sweat) ti.atSweat++;
        }

        // pick ONE team: cheating, then sweat, then the strongest over the watch line (ties: the TEAMS order)
        TeamInfo pick = null;
        String template = null, kind = null;
        for (TeamInfo t : teams.values()) {
            if (t.tagged == 0) continue;
            if (pick == null || t.tagged > pick.tagged || t.tagged == pick.tagged && t.best > pick.best) pick = t;
        }
        if (pick != null) {
            template = Modules.pcCheatText.get();
            kind = "cheating";
        }
        if (pick == null) {
            for (TeamInfo t : teams.values()) {
                if (t.best + 1e-9 < sweat) continue;
                if (pick == null || t.best > pick.best || t.best == pick.best && t.atSweat > pick.atSweat) pick = t;
            }
            if (pick != null) {
                template = Modules.pcSweatText.get();
                kind = "sweat";
            }
        }
        if (pick == null) {
            for (TeamInfo t : teams.values()) {
                if (t.best + 1e-9 < watch) continue;
                if (pick == null || t.best > pick.best) pick = t;
            }
            if (pick != null) {
                template = Modules.pcWatchText.get();
                kind = "watch";
            }
        }
        String summary = enemies + " enemies, " + known + " known, " + unknown + " unknown";
        if (pick == null) {
            if (enemies == 0 || known == 0) {
                why("not enough stats (" + summary + ")");
                return;
            }
            if (unknown > (int) Math.floor(enemies * FREE_UNKNOWN_SHARE)) {
                why("not enough stats (" + summary + ")");
                return;
            }
            if (worst > free + 1e-9) {
                why("middle (best " + worst + ", " + summary + ")");
                return;
            }
            template = Modules.pcFreeText.get();
            kind = "free";
        }
        String text = (template == null ? "" : template).replace("{team}", pick == null ? "" : pick.team.word)
                .replace("§", "").replace('\n', ' ').replace('\r', ' ').trim();
        if (text.isEmpty()) {
            why("empty message for " + kind);
            return;
        }
        String line = "/pc " + text;
        if (line.length() > MAX_CHAT) line = line.substring(0, MAX_CHAT).trim();
        pending = line;
        pendingWorld = mc.theWorld;
        sendAt = System.currentTimeMillis() + Math.max(50L, (long) (Modules.pcDelay.get() * 1000));
        devWhy = "";
        LOG.info("party callout: " + line + " (" + kind + ", " + summary + ")");
    }

    private static void why(String s) {
        devWhy = s;
        LOG.info("party callout: nothing sent, " + s);
    }

    /**
     * Your party's members as lower-case names, or null when you are not in a party. The list has to have someone in
     * this game: party members queue with you, so a stale list from an old party (or a party that stayed behind)
     * says nothing.
     */
    private static Set<String> partyPresent(Minecraft mc, List<String> names) {
        List<String> party = KnownNames.partyNames();
        if (party.isEmpty()) return null;
        Set<String> out = new HashSet<>();
        for (String p : party) out.add(p.toLowerCase(Locale.ROOT));
        for (String n : names) if (isParty(out, n)) return out;
        return null;
    }

    /** The tab name, or the real name behind a denicked nick, is in the party. */
    private static boolean isParty(Set<String> party, String name) {
        if (party.contains(name.toLowerCase(Locale.ROOT))) return true;
        Denick.Real r = Denick.real(name);
        return r != null && r.name != null && party.contains(r.name.toLowerCase(Locale.ROOT));
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || pending == null) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld != pendingWorld || mc.thePlayer == null || !wanted() || Stats.inLobby) {
            // left the game before the delay was over: the line is not for where you are now
            if (mc.theWorld != pendingWorld) LOG.info("party callout dropped: another world");
            pending = null;
            pendingWorld = null;
            return;
        }
        if (System.currentTimeMillis() < sendAt) return;
        String line = pending;
        pending = null;
        pendingWorld = null;
        java.util.function.Consumer<String> dev = devSend;
        if (dev != null) dev.accept(line);
        else mc.thePlayer.sendChatMessage(line);
    }
}
