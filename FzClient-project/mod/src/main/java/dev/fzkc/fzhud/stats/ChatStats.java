package dev.fzkc.fzhud.stats;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chat on Hypixel (waiting lobbies: everyone, games only with "試合が始まった後の発言" set to show; main lobbies, where
 * many people talk: only people who say your name, so the APIs are not flooded): puts the speaker's stats in front of
 * their message ("[223✫ FKDR 2.10]") and warns
 * when someone with a Watcher / Xadia / Coral tag talks. A message whose speaker is not loaded yet waits up to
 * 1.2 s (later messages wait behind it, so the order stays the same) and is then sent on through Forge as usual.
 */
public class ChatStats {
    private static final long WAIT_MS = 1200, TAG_WAIT_MS = 8000;
    /** "[MVP+] Name: hi", "[223✫] [VIP] Name: hi", "Party > [MVP++] Name: hi", "Guild > Name [Officer]: hi". */
    private static final Pattern SPEAKER = Pattern.compile(
            "^(?:(?:Party|Guild|Officer|From) > |From )?(?:\\[[^\\]]{1,24}\\] ){0,3}(\\w{1,16})(?: \\[[^\\]]{1,24}\\])?: ");

    /** Who wrote this chat line ("[MVP+] Name: hi", party / guild / DMs), or null for anything else and NPCs. */
    public static String speaker(String plain) {
        if (plain == null || plain.startsWith("[NPC]")) return null;
        Matcher m = SPEAKER.matcher(plain);
        return m.find() ? m.group(1) : null;
    }

    private static final class Held {
        final byte type;
        final IChatComponent message;
        final String name;
        final long until;

        Held(byte type, IChatComponent message, String name, long until) {
            this.type = type;
            this.message = message;
            this.name = name;
            this.until = until;
        }
    }

    private final Deque<Held> held = new ArrayDeque<>();
    private boolean reposting;

    /** Speakers whose tags are still being looked up (warn as soon as they arrive). */
    private static final class TagWatch {
        final UUID id;
        final String name;
        final long until;

        TagWatch(UUID id, String name, long until) {
            this.id = id;
            this.name = name;
            this.until = until;
        }
    }

    private final List<TagWatch> tagWatch = new ArrayList<>();

    /** Waiting lobby: a stats line under the message, like Mellow (once per player and world). */
    private static final class LineWatch {
        final String name;
        final long until;
        /** Not for someone talking in a game world (a party invite, a slow party / lobby message): kept after the start. */
        final boolean requested;

        LineWatch(String name, long until) {
            this(name, until, false);
        }

        LineWatch(String name, long until, boolean requested) {
            this.name = name;
            this.until = until;
            this.requested = requested;
        }
    }

    private final List<LineWatch> lineWatch = new ArrayList<>();
    /** Names whose stats line was asked for from elsewhere (a party invite). */
    private static final java.util.concurrent.ConcurrentLinkedQueue<String> REQUESTS = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** Puts the player's stats line in the chat as soon as it is loaded (like in a waiting lobby). */
    public static void requestLine(String name) {
        REQUESTS.add(name);
    }
    private final Set<String> lineShown = new HashSet<>();
    private Object lineWorld;
    private final Set<UUID> warned = new HashSet<>();

    private static boolean statsOn() {
        return Modules.stats.enabled && Modules.statsChat.get() && Stats.onHypixel();
    }

    private static boolean warnOn() {
        return Modules.stats.enabled && Modules.statsChatWarn.get() && Stats.onHypixel()
                && (Tags.watcherOn() || Tags.xadiaOn() || Tags.coralOn());
    }

    // ------------------------------------------------------------------ game start: everyone's stats

    /** "The game starts in 1 second!" (most games), "The match starts in 1 second!" */
    private static final Pattern COUNTDOWN = Pattern.compile("The (?:game|match) starts in 1 seconds?!?$");
    private Object startWorld;
    private long startAt, startUntil;
    private boolean startDone;
    /** How many players (you too) the tab list held at the countdown: tells a half-filled list at the start apart. */
    private int lobbyCount;
    /** The newest instance (for the developer check). */
    private static ChatStats self;

    public ChatStats() {
        self = this;
    }

    /** DevTest: the next countdown makes a new game start list (as in a new game). */
    public static void devNewGame() {
        if (self == null) return;
        self.startWorld = null;
        self.startDone = false;
        self.startAt = 0;
        self.starters = null;
        self.lobbyCount = 0;
        self.moved = false;
    }

    /** DevTest: true while a game start list is coming (seen the countdown, not printed yet). */
    public static boolean devStartPending() {
        return self != null && self.startAt != 0;
    }

    private static final org.apache.logging.log4j.Logger LOG = org.apache.logging.log4j.LogManager.getLogger("FzClient-Stats");

    private void gameStarting(String plain) {
        // the countdown only comes in a game, so no lobby check (the lobby flag can be stale right after a world change)
        // (the Party Callout needs the same list, so it is made for it too when the list itself is not shown)
        if (!Modules.stats.enabled || !(Modules.statsChatStart.get() || PartyCallout.wanted()) || !Stats.onHypixel()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld != startWorld) {
            startWorld = mc.theWorld;
            startDone = false;
            startAt = 0;
            lobbyCount = 0;
        }
        if (startDone) return;
        long now = System.currentTimeMillis();
        long at = 0;
        String t = plain.trim();
        // teams are filled in the tab list right when the game starts: look a moment later
        if (COUNTDOWN.matcher(t).find()) at = now + 1500;
        else if (t.equals("Protect your bed and destroy the enemy beds.")) at = now + 500;
        if (at > 0 && mc.thePlayer != null && mc.thePlayer.sendQueue != null) {
            lobbyCount = Math.max(lobbyCount, tabPlayers(mc, null).size() + 1);
        }
        if (at > 0 && (startAt == 0 || at < startAt)) {
            startAt = at;
            startUntil = at + 8000;
            starters = null;
            moved = false;
            LOG.info("game start seen: \"" + t + "\", " + lobbyCount + " players in the tab list");
        }
    }

    /** One player in the start list. */
    private static final class Starter {
        final String name;
        final UUID id;

        Starter(String name, UUID id) {
            this.name = name;
            this.id = id;
        }
    }

    private List<Starter> starters;
    /** Lower-case names in the start list. */
    private final Set<String> starterNames = new HashSet<>();
    /** When the start list last got players from the tab list after its first look (0 = not yet). */
    private long grewAt;
    /** The tab list held only your own team (of a fuller waiting lobby) while the list waited: wait for the rest. */
    private boolean partial;
    /** The world changed after the list's first look: print only once the server said where this is (not a lobby). */
    private boolean moved;
    private static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");

    /** Real players in the tab list (not you, not NPCs and server-made entries), leaving out the names in skip. */
    private static List<Starter> tabPlayers(Minecraft mc, Set<String> skip) {
        List<Starter> out = new ArrayList<>();
        String me = mc.thePlayer.getName();
        for (net.minecraft.client.network.NetworkPlayerInfo info : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
            UUID pid = info.getGameProfile().getId();
            String nm = info.getGameProfile().getName();
            if (pid == null || nm == null || skip != null && skip.contains(nm.toLowerCase(Locale.ROOT))) continue;
            if (!PLAYER_NAME.matcher(nm).matches() || nm.equalsIgnoreCase(me)) continue;
            if (pid.version() != 4 && !Denick.isNick(info)) continue;   // NPCs and server-made entries
            out.add(new Starter(nm, pid));
        }
        return out;
    }

    /** Puts the tab list's players that are not in the start list yet into it (and asks for their stats and tags). */
    private int addStarters(Minecraft mc) {
        List<Starter> found = tabPlayers(mc, starterNames);
        if (found.isEmpty()) return 0;
        List<UUID> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Starter st : found) {
            starters.add(st);
            starterNames.add(st.name.toLowerCase(Locale.ROOT));
            if (st.id.version() == 4) {
                ids.add(st.id);
                names.add(st.name);
            }
        }
        if (!ids.isEmpty()) {
            StatsApi.prefetch(ids, names);
            if (Tags.watcherOn() || Tags.xadiaOn() || Tags.coralOn()) Tags.prefetch(ids);
        }
        return found.size();
    }

    private void startTick(long now) {
        Minecraft mc = Minecraft.getMinecraft();
        if (startAt == 0 || now < startAt || mc.thePlayer == null || mc.thePlayer.sendQueue == null) return;
        if (mc.theWorld != startWorld) {
            // the game moved you to another world as it started: the list is for the new one (but after a first look
            // it may as well be a lobby: print only once the server said where this is)
            startWorld = mc.theWorld;
            if (starters != null) moved = true;
            starters = null;
        }
        if (Stats.inLobby) {
            // left the game (/lobby) before the list printed: its tab list is not the game's
            LOG.info("game start list dropped: in a lobby now");
            startAt = 0;
            starters = null;
            moved = false;
            return;
        }
        if (moved && !Stats.located) {
            if (now < startUntil) return;
            LOG.info("game start list dropped: another world, not known where");
            startAt = 0;
            starters = null;
            moved = false;
            return;
        }
        net.minecraft.client.network.NetworkPlayerInfo meInfo = mc.thePlayer.sendQueue.getPlayerInfo(mc.thePlayer.getUniqueID());
        String myTeam = Denick.teamKey(meInfo);
        boolean first = starters == null;
        if (first) {
            starters = new ArrayList<>();
            starterNames.clear();
            grewAt = 0;
            partial = false;
        }
        // as the game starts Hypixel's tab list can hold only your own team for a few seconds: everyone who shows up
        // while the list still waits is added
        int added = addStarters(mc);
        if (!first && added > 0) {
            grewAt = now;
            LOG.info("game start list: +" + added + " from the tab list " + (now - startAt) + " ms after the first look, " + starters.size() + " now");
        }
        // nobody but you in the tab list though the waiting lobby had more (solo modes: your team is just you): the
        // others are still coming, wait for them as for a list of only your own team
        if (starters.isEmpty() && lobbyCount - 1 >= 2) partial = true;
        if (starters.isEmpty()) {
            if (now < startUntil) return;   // the tab list can fill a moment later
            LOG.info("game start: nobody in the tab list");
            startAt = 0;
            starters = null;
            return;
        }
        // the teams as the tab list shows them now (colour and letter; Hypixel gives everyone a scoreboard team of
        // their own, so the team's name says nothing): wait a little while everyone still has the waiting lobby's grey
        java.util.Map<String, String> teamOf = new java.util.HashMap<>();
        java.util.Set<String> teams = new HashSet<>();
        for (Starter st : starters) {
            String k = Denick.teamKey(mc.thePlayer.sendQueue.getPlayerInfo(st.name));
            teamOf.put(st.name, k == null ? "~" : k);
            teams.add(k == null ? "~" : k);
        }
        boolean noTeams = teams.size() <= 1 && (myTeam == null || teams.contains(myTeam) || teams.contains("~"));
        // only your own team in the tab list, though the waiting lobby had more players: the other teams are still
        // coming, often a team at a time: wait until (nearly) everyone from the waiting lobby is back, at most until
        // startUntil (one may have left; a 1v1 has everyone already)
        boolean fewer = lobbyCount - (starters.size() + 1) >= 2;
        // (also when your own teammates are not back yet and another team came first)
        if (fewer && myTeam != null && (teams.size() == 1 && teams.contains(myTeam) || !teams.contains(myTeam))) partial = true;
        boolean missing = partial && fewer;
        // wait until everyone (and their tags) is loaded, or a few seconds, then print the whole list at once
        // (a moment more after players were added: the rest of their team comes with them)
        boolean waiting = noTeams && now < startAt + 3000 || missing || grewAt > 0 && now < grewAt + 600;
        List<String> lines = new ArrayList<>();
        List<UUID> lineIds = new ArrayList<>();
        for (Starter st : starters) {
            UUID id = idOf(st.name);
            String l = line(st.name, id, 2, "§8▪ ");
            if (l == null || id != null && Tags.loading(id)) waiting = true;
            lines.add(l);
            lineIds.add(id);
        }
        if (waiting && now < startUntil) return;
        // the list is final (or out of time): the party callout looks at the same players, stats and tags
        List<String> names = new ArrayList<>();
        for (Starter st : starters) names.add(st.name);
        PartyCallout.decide(mc, names, myTeam);
        if (!Modules.statsChatStart.get()) {   // only made for the callout: nothing to print
            startDone = true;
            startAt = 0;
            starters = null;
            moved = false;
            return;
        }
        // your own team first, then the others team by team, by name inside a team
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < starters.size(); i++) order.add(i);
        final String mine = myTeam == null ? "" : myTeam;
        order.sort((x, y) -> {
            String tx = teamOf.get(starters.get(x).name), ty = teamOf.get(starters.get(y).name);
            boolean mx = tx.equals(mine), my = ty.equals(mine);
            if (mx != my) return mx ? -1 : 1;
            int c = tx.compareTo(ty);
            return c != 0 ? c : starters.get(x).name.compareToIgnoreCase(starters.get(y).name);
        });
        mc.thePlayer.addChatMessage(new ChatComponentText("§8[§bFzClient§8]§r §7" + Lang.t("試合開始 — 参加者の統計")));
        int unknown = 0, shown = 0;
        String lastTeam = null;
        java.util.Map<UUID, String> tagged = new java.util.LinkedHashMap<>();
        int weakHidden = 0;
        Game startGame = Stats.current != null ? Stats.current : Game.BEDWARS;
        for (int i : order) {
            if (shown >= 24) break;
            UUID wid = lineIds.get(i);
            if (wid != null && weak(StatsApi.get(wid, starters.get(i).name), wid, startGame)) {   // under the FKDR floor
                weakHidden++;
                continue;
            }
            String team = teamOf.get(starters.get(i).name);
            if (!noTeams && lastTeam != null && !team.equals(lastTeam)) mc.thePlayer.addChatMessage(new ChatComponentText("§8 "));
            lastTeam = team;
            String l = lines.get(i);
            if (l == null || l.isEmpty()) {
                // stats still loading (or none): the name, and its tag if there is one
                l = "§8▪ §7" + starters.get(i).name + UNKNOWN + (wid != null ? extras(wid, starters.get(i).name) : "");
            }
            if (l.contains(UNKNOWN)) unknown++;
            mc.thePlayer.addChatMessage(new ChatComponentText(l));
            if (wid != null && l.contains(" §c⚠ ")) tagged.put(wid, starters.get(i).name);
            shown++;
        }
        if (weakHidden > 0) {
            mc.thePlayer.addChatMessage(new ChatComponentText("§8▪ §7" + Lang.f("ほか {0} 人 (FKDR {1} 未満)", weakHidden, floorText())));
        }
        TagAlert.startList(tagged);   // a tag in the list: the tag sound rings
        LOG.info("game start list: " + shown + " players, " + unknown + " without stats, " + tagged.size() + " tagged, " + teams.size()
                + " teams, my team " + myTeam + ", lobby " + lobbyCount + (missing ? " (others did not come)" : "") + ", "
                + (now - startAt) + " ms after the first look");
        startDone = true;
        startAt = 0;
        starters = null;
        moved = false;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onChat(ClientChatReceivedEvent event) {
        if (reposting || event.type == 2 || event.isCanceled()) return;
        String plain = net.minecraft.util.EnumChatFormatting.getTextWithoutFormattingCodes(event.message.getUnformattedText());
        if (plain == null) return;
        if (Denick.partyReply(plain)) {
            event.setCanceled(true);
            return;
        }
        Denick.onChat(plain);
        gameStarting(plain);
        if (!held.isEmpty()) {
            // keep the order: everything waits behind the message that is waiting
            held.add(new Held(event.type, event.message, null, 0));
            event.setCanceled(true);
            return;
        }
        boolean stats = statsOn(), warn = warnOn();
        if (!stats && !warn) return;
        if (plain.startsWith("[NPC]")) return;   // lobby NPCs talk in the same format
        Matcher m = SPEAKER.matcher(plain);
        if (!m.find()) return;
        String name = m.group(1);
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null && name.equalsIgnoreCase(mc.thePlayer.getName())) return;
        // a main lobby (Bed Wars lobby and so on): only people who mention you
        // (party chat counts too, with its setting on)
        boolean party = plain.startsWith("Party > ") && Modules.statsChatParty.get();
        if (Stats.lobby && !party && (mc.thePlayer == null || !mentions(plain.substring(m.end()), mc.thePlayer.getName()))) return;
        UUID id = idOf(name);
        if (warn && id != null) watchTags(id, name);
        if (!stats) return;
        // party chat: the stats go in front of every message, everywhere (the party is few people, their stats stay loaded)
        if (!Stats.lobby && !party) {
            // once the game has started: no stats (unless the setting says games too)
            if (!lineAllowed()) return;
            // waiting lobby / game: the message stays as it is, the stats follow on their own line
            if (mc.theWorld != lineWorld) {
                lineWorld = mc.theWorld;
                lineShown.clear();
                lineWatch.clear();
            }
            if (lineShown.add(name.toLowerCase(Locale.ROOT))) lineWatch.add(new LineWatch(name, System.currentTimeMillis() + TAG_WAIT_MS));
            return;
        }
        String prefix = prefix(name, id);
        if (prefix != null) {
            if (!prefix.isEmpty()) event.message = withPrefix(prefix, event.message);
            return;
        }
        held.add(new Held(event.type, event.message, name, System.currentTimeMillis() + WAIT_MS));
        event.setCanceled(true);
    }

    /**
     * Stats lines for people talking in a game world: in the waiting lobby always, after the start only when the
     * setting says so ("試合が始まった後の発言").
     */
    public static boolean lineAllowed() {
        return Modules.statsChatWhen.get() == 1 || !GamePhase.started();
    }

    /** True when the message text contains your name as a word (any case). */
    static boolean mentions(String text, String me) {
        if (!me.equals(mentionName)) {
            mentionName = me;
            mentionPattern = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(me) + "(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE);
        }
        return mentionPattern.matcher(text).find();
    }

    private static String mentionName;
    private static Pattern mentionPattern;

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        long now = System.currentTimeMillis();
        startTick(now);
        for (String r; (r = REQUESTS.poll()) != null; ) {
            idOf(r);   // starts the name lookup
            lineWatch.add(new LineWatch(r, now + TAG_WAIT_MS, true));
        }
        while (!held.isEmpty()) {
            Held h = held.peekFirst();
            String prefix = "";
            if (h.name != null) {
                UUID id = idOf(h.name);
                if (warnOn() && id != null) watchTags(id, h.name);
                String p = prefix(h.name, id);
                if (p == null && now < h.until) break;   // still loading
                if (p != null) prefix = p;
                else lineWatch.add(new LineWatch(h.name, now + TAG_WAIT_MS, true));   // too slow: the stats follow on their own line
            }
            held.pollFirst();
            repost(h.type, prefix.isEmpty() ? h.message : withPrefix(prefix, h.message));
        }
        // lines still loading when the game started are dropped (party invite lines still come)
        if (!lineWatch.isEmpty() && !Stats.lobby && !lineAllowed()) {
            lineWatch.removeIf(w -> !w.requested);
        }
        if (!lineWatch.isEmpty()) {
            for (Iterator<LineWatch> it = lineWatch.iterator(); it.hasNext(); ) {
                LineWatch w = it.next();
                String line = line(w.name, idOf(w.name));
                if (line != null) {
                    it.remove();
                    if (!line.isEmpty() && Minecraft.getMinecraft().thePlayer != null) {
                        Minecraft.getMinecraft().thePlayer.addChatMessage(new ChatComponentText(line));
                    }
                } else if (now > w.until) {
                    it.remove();
                }
            }
        }
        if (!tagWatch.isEmpty()) {
            for (Iterator<TagWatch> it = tagWatch.iterator(); it.hasNext(); ) {
                TagWatch w = it.next();
                List<Tags.Tag> tags = Tags.get(w.id);
                if (!tags.isEmpty()) {
                    it.remove();
                    warn(w.name, tags);
                } else if (now > w.until || !Tags.loading(w.id) && now > w.until - TAG_WAIT_MS + 3000) {
                    it.remove();
                }
            }
        }
    }

    /** Sends a held message on, the way the game does with a chat packet. */
    private void repost(byte type, IChatComponent msg) {
        ClientChatReceivedEvent ev = new ClientChatReceivedEvent(type, msg);
        reposting = true;
        try {
            if (MinecraftForge.EVENT_BUS.post(ev)) return;
        } finally {
            reposting = false;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (ev.message != null && mc.ingameGUI != null) mc.ingameGUI.getChatGUI().printChatMessage(ev.message);
    }

    /** The UUID behind a name in chat; for a nick that has been denicked, the real player's. */
    public static UUID idOf(String name) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null && mc.thePlayer.sendQueue != null) {
            net.minecraft.client.network.NetworkPlayerInfo info = mc.thePlayer.sendQueue.getPlayerInfo(name);
            if (Denick.isNick(info)) {
                Denick.Real r = Denick.real(name);
                return r == null ? null : r.id;
            }
        }
        return StatsApi.uuidOf(name);
    }

    /**
     * The text to put in front of a message: "" when there is nothing to show, null while still loading.
     */
    private static String prefix(String name, UUID id) {
        Minecraft mc = Minecraft.getMinecraft();
        net.minecraft.client.network.NetworkPlayerInfo info = mc.thePlayer == null || mc.thePlayer.sendQueue == null
                ? null : mc.thePlayer.sendQueue.getPlayerInfo(name);
        if (Denick.isNick(info) && Denick.real(name) == null) return "§8[§c§lNICK§8] ";
        if (id == null) return StatsApi.nameUnknown(name) ? "§8[§c§lNICK§8] " : null;
        PlayerData d = StatsApi.get(id, name);
        if (d == null) return StatsApi.pending(id) ? null : "";   // loading, or the lookup failed
        if (d.nicked) return "§8[§c§lNICK§8] ";
        Game g = Stats.current != null ? Stats.current : Game.BEDWARS;
        java.util.Map<String, Long> c = Stats.shown(d, g);
        if (c.isEmpty()) return "";
        if (weak(d, id, g)) return Tags.loading(id) ? null : "";   // under the FKDR floor (a tag may still come)
        StringBuilder sb = new StringBuilder("§8[");
        String star = g.tabPrefix(c);
        if (!star.isEmpty()) sb.append(star.replace("[", "").replace("]", ""));
        String[] heads = g.tabHeadsPublic(), vals = g.tabPublic(c);
        for (int i = 0; i < Math.min(2, heads.length); i++) {
            if (sb.length() > 3) sb.append(' ');
            sb.append("§7").append(heads[i]).append(' ').append(vals[i]);
        }
        Denick.Real r = info != null && Denick.isNick(info) ? Denick.real(name) : null;
        if (r != null) sb.append(" §7= §a").append(r.name);
        return sb.append("§8] ").toString();
    }

    /**
     * "[FzClient] [422✫] [MVP+] Name | FKDR: 1.98" (Mellow's waiting lobby format, with the first tab column),
     * "" when there is nothing to show, null while loading.
     */
    private static String line(String name, UUID id) {
        return line(name, id, 1, "§8[§bFzClient§8]§r ");
    }

    /** The same with more tab columns and another start ("▪ " in the game start list). */
    private static String line(String name, UUID id, int cols, String head) {
        Minecraft mc = Minecraft.getMinecraft();
        net.minecraft.client.network.NetworkPlayerInfo info = mc.thePlayer == null || mc.thePlayer.sendQueue == null
                ? null : mc.thePlayer.sendQueue.getPlayerInfo(name);
        if (Denick.isNick(info) && Denick.real(name) == null) return head + "§7" + name + " §7|§r §c§lNICK";
        if (id == null) return StatsApi.nameUnknown(name) ? head + "§7" + name + " §7|§r §c§lNICK" : null;
        PlayerData d = StatsApi.get(id, name);
        // no stats: nothing (the start list shows "Name | ?" with the tag, if there is one)
        if (d == null) return StatsApi.pending(id) ? null : cols > 1 ? unknownLine(head, name, id, info) : "";
        if (d.nicked) return head + "§7" + name + " §7|§r §c§lNICK" + (cols > 1 ? extras(id, name) : "");
        Game g = Stats.current != null ? Stats.current : Game.BEDWARS;
        java.util.Map<String, Long> c = Stats.shown(d, g);
        if (c.isEmpty()) return cols > 1 ? unknownLine(head, name, id, info) : "";
        // under the FKDR floor: no line (the start list leaves them out itself, with a count)
        if (cols == 1 && weak(d, id, g)) return Tags.loading(id) ? null : "";
        StringBuilder sb = new StringBuilder(head);
        String star = g.tabPrefix(c);
        if (!star.isEmpty()) sb.append(star).append(" §r");
        // the name in its team colour (as the tab list and the game show it), the rank tag stays as it is
        String team = teamColor(info);
        sb.append(d.rankPrefix).append(team != null ? team : d.rankColor).append(d.name);
        Denick.Real r = info != null && Denick.isNick(info) ? Denick.real(name) : null;
        if (r != null) sb.append(" §7(§a").append(name).append("§7)");
        String[] heads = g.tabHeadsPublic(), vals = g.tabPublic(c);
        for (int i = 0; i < Math.min(cols, Math.min(heads.length, vals.length)); i++) {
            sb.append(" §7|§r ").append(heads[i]).append(": ").append(vals[i]);
        }
        if (cols > 1) sb.append(extras(id, d.name));
        return sb.toString();
    }

    /** The start list's line for a player without stats: the name in its team colour, "?", the tag if there is one. */
    private static String unknownLine(String head, String name, UUID id, net.minecraft.client.network.NetworkPlayerInfo info) {
        String team = teamColor(info);
        return head + (team != null ? team : "§7") + name + UNKNOWN + extras(id, name);
    }

    /** In the start list: " | ?" after the name of a player without stats. */
    private static final String UNKNOWN = " §7|§r §8?";

    /** The start list's end of a line: the first tag (unless /tagignore) and [WL] for your own Watchlist. */
    private static String extras(UUID id, String name) {
        StringBuilder sb = new StringBuilder();
        List<Tags.Tag> tags = Tags.get(id);
        if (!tags.isEmpty() && !TagIgnore.ignored(id)) sb.append(" §c⚠ ").append(tags.get(0).text);
        if (Modules.watchTab.get() && dev.fzkc.fzhud.feature.Watchlist.listed(id, name)) sb.append(" §8[§cWL§8]");   // your own Watchlist
        return sb.toString();
    }

    /**
     * Under the "FKDR floor" of the chat settings (Bed Wars only, 0 = off): their stats are left out of the chat.
     * Tagged players (unless /tagignore) and Watchlist players always stay; unknown numbers stay too.
     */
    public static boolean weak(PlayerData d, UUID id, Game g) {
        double min = Modules.statsChatMinFkdr.get();
        if (min <= 0 || g != Game.BEDWARS || d == null || d.nicked || id == null) return false;
        double fkdr = fkdr(d, g);
        if (Double.isNaN(fkdr) || fkdr + 1e-9 >= min) return false;
        if (!Tags.get(id).isEmpty() && !TagIgnore.ignored(id)) return false;
        return !dev.fzkc.fzhud.feature.Watchlist.listed(id, d.name);
    }

    /** The FKDR the stats show for this game (mode numbers when the mode is known), NaN when unknown. */
    static double fkdr(PlayerData d, Game g) {
        if (d == null) return Double.NaN;
        java.util.Map<String, Long> c = Stats.shown(d, g);
        Long fk = c.get("fk"), fd = c.get("fd");
        if (fk == null) return Double.NaN;
        return fk / (double) Math.max(1L, fd == null ? 0L : fd);
    }

    private static String floorText() {
        double v = Modules.statsChatMinFkdr.get();
        return v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    /** The last colour code of the player's team prefix ("§c" for red), or null when there is no team colour. */
    private static String teamColor(net.minecraft.client.network.NetworkPlayerInfo info) {
        if (info == null || info.getPlayerTeam() == null) return null;
        String p = info.getPlayerTeam().getColorPrefix();
        for (int i = p.length() - 2; i >= 0; i--) {
            if (p.charAt(i) == '§' && "0123456789abcdef".indexOf(Character.toLowerCase(p.charAt(i + 1))) >= 0) {
                return p.substring(i, i + 2);
            }
        }
        return null;
    }

    /** Our own "[367✫ FKDR 4.91] " in front of a party / guild / private message. Hypixel never starts those with a bracket. */
    private static final Pattern OURS = Pattern.compile("^\\[[^\\]]{1,60}\\] (?=(?:Party|Guild|Officer) > |From )");

    /**
     * The chat line without the stats this class put in front of it, so the chat tabs, the party sound and the
     * party relay still see "Party > Name: text".
     */
    public static String unprefixed(String plain) {
        if (plain == null || plain.isEmpty() || plain.charAt(0) != '[') return plain;
        Matcher m = OURS.matcher(plain);
        return m.find() ? plain.substring(m.end()) : plain;
    }

    private static IChatComponent withPrefix(String prefix, IChatComponent msg) {
        ChatComponentText out = new ChatComponentText(prefix);
        out.appendSibling(msg);
        return out;
    }

    private void watchTags(UUID id, String name) {
        if (warned.contains(id) || TagIgnore.ignored(id)) return;
        for (TagWatch w : tagWatch) if (w.id.equals(id)) return;
        List<Tags.Tag> tags = Tags.get(id);
        if (!tags.isEmpty()) warn(name, tags);
        else tagWatch.add(new TagWatch(id, name, System.currentTimeMillis() + TAG_WAIT_MS));
    }

    private void warn(String name, List<Tags.Tag> tags) {
        UUID id = idOf(name);
        if (TagAlert.named(id)) return;   // its tags were named in the chat in this game already
        if (id != null && !warned.add(id)) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.ingameGUI == null) return;
        StringBuilder sb = new StringBuilder("§c§l⚠ §f" + name + " §7" + Lang.t("にタグがあります: "));
        for (int i = 0; i < tags.size(); i++) {
            if (i > 0) sb.append("§7, ");
            sb.append(tags.get(i).text);
        }
        mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(sb.toString()));
        if (Modules.statsChatWarnSound.get() && mc.thePlayer != null) mc.thePlayer.playSound("note.pling", 1f, 0.6f);
    }
}
