package dev.fzkc.fzhud.stats;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * "again" in the tab list: players who were on another team in your last game and are here again (not on your team
 * now). Party members get "party" instead (from {@link dev.fzkc.fzhud.chat.KnownNames}).
 *
 * A game is a world on Hypixel outside the main lobbies. Opponents are recorded once the teams are filled in (the
 * waiting lobby's grey is skipped), and the next game world with opponents makes them the "last game". Going
 * through a main lobby in between does not count as a game.
 */
public final class Encounters {
    private static Object world;
    /** Opponents seen in the world you are in (keys, see {@link #key}). */
    private static final Set<String> current = new HashSet<String>();
    /** Opponents of the last game. */
    private static volatile Set<String> last = Collections.emptySet();
    private int tick;

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ++tick % 20 != 0) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null || mc.thePlayer.sendQueue == null) return;
        if (!Modules.statsAgain.get() || !Stats.onHypixel() || Stats.lobby) return;
        if (mc.theWorld != world) {
            // a new world: the game you were in (if it had opponents) is now the last one
            if (!current.isEmpty()) last = new HashSet<String>(current);
            current.clear();
            world = mc.theWorld;
        }
        String myTeam = Denick.teamKey(mc.thePlayer.sendQueue.getPlayerInfo(mc.thePlayer.getUniqueID()));
        if (myTeam == null) return;
        Set<String> teams = new HashSet<String>();
        for (NetworkPlayerInfo info : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
            String t = Denick.teamKey(info);
            if (t != null) teams.add(t);
        }
        if (teams.size() <= 1) return;   // the waiting lobby: everyone grey, no teams yet
        UUID me = mc.thePlayer.getUniqueID();
        for (NetworkPlayerInfo info : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
            if (me.equals(info.getGameProfile().getId())) continue;
            String t = Denick.teamKey(info);
            if (t == null || t.equals(myTeam)) continue;
            String k = key(info);
            if (k != null) current.add(k);
        }
    }

    /** The real account behind a tab entry (a found nick counts as the real player), or null for NPCs. */
    private static String key(NetworkPlayerInfo info) {
        UUID id = info.getGameProfile().getId();
        String name = info.getGameProfile().getName();
        if (id == null || name == null) return null;
        if (id.version() == 4) return id.toString();
        if (id.version() == 1) {
            Denick.Real real = Denick.real(name);
            return real != null && real.id != null ? real.id.toString() : "nick:" + name.toLowerCase(Locale.ROOT);
        }
        return null;
    }

    /** "again" / "party" for a tab entry, as a short coloured label with a space in front, or "". */
    public static String label(NetworkPlayerInfo info) {
        if (!Modules.statsAgain.get() || info == null || !Stats.onHypixel() || Stats.lobby) return "";
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.thePlayer.sendQueue == null) return "";
        String name = info.getGameProfile().getName();
        if (name == null || mc.thePlayer.getUniqueID().equals(info.getGameProfile().getId())) return "";
        for (String p : dev.fzkc.fzhud.chat.KnownNames.partyNames()) {
            if (p.equalsIgnoreCase(name)) return " §d§lparty";
        }
        String k = key(info);
        if (k == null || !last.contains(k)) return "";
        // on your team now: not an opponent this time
        String myTeam = Denick.teamKey(mc.thePlayer.sendQueue.getPlayerInfo(mc.thePlayer.getUniqueID()));
        String t = Denick.teamKey(info);
        if (myTeam != null && myTeam.equals(t) && hasTeams(mc)) return "";
        return " §6§lagain";
    }

    private static boolean hasTeams(Minecraft mc) {
        Set<String> teams = new HashSet<String>();
        for (NetworkPlayerInfo i : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
            String t = Denick.teamKey(i);
            if (t != null && teams.add(t) && teams.size() > 1) return true;
        }
        return false;
    }
}
