package dev.fzkc.fzhud.stats;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.PositionedSound;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * In a game's waiting lobby and for a short while after the start: everyone in the tab list with a Watcher / Xadia /
 * Coral tag is announced with a sound (and a chat line naming them and their tags), once per player per game. When the
 * game start list ("試合開始 — 参加者の統計") shows a tag, the sound rings again then. Not you, not your party.
 * Several at once ring once; the sound rings at most every 2 s. The cheat detector has its own alert sound, so its
 * flags are not counted here.
 */
public final class TagAlert {
    /** How long after the start new players are still announced (the teams are being filled in). */
    private static final long AFTER_START_MS = 20_000L, SOUND_GAP_MS = 2000L;
    /** After the start, new players wait this long for the start list (it names their tags itself). */
    private static final long LIST_WAIT_MS = 12_000L;
    /** The start list does not ring again for players announced this short a while ago. */
    private static final long RECENT_MS = 5000L;
    private static final int MAX_LINES = 8;

    private static int game = Integer.MIN_VALUE;
    /** Players announced (sound) in this game, and when. */
    private static final Map<UUID, Long> announced = new HashMap<>();
    /** Players whose tags were named in the chat in this game (by this class or the start list). */
    private static final Set<UUID> named = new HashSet<>();
    /** The start list was printed in this game. */
    private static boolean listDone;
    private static long lastSound;
    private static boolean soundPending;
    private int ticks;
    private static final org.apache.logging.log4j.Logger LOG = org.apache.logging.log4j.LogManager.getLogger("FzClient-Stats");

    /** Developer check: made-up tagged players instead of the tab list (name -> tags), null when off. */
    static volatile Map<String, List<Tags.Tag>> devPlayers;
    /** Developer check: how often the sound has rung, and how many lines were printed. */
    public static int devSounds, devLines;

    /** True when this player's tags were named in the chat in this game already (the chat warning skips them then). */
    public static boolean named(UUID id) {
        checkGame();
        return id != null && named.contains(id);
    }

    private static void checkGame() {
        int g = GamePhase.game();
        if (g == game) return;
        game = g;
        announced.clear();
        named.clear();
        listDone = false;
        soundPending = false;
    }

    private static boolean on() {
        if (devPlayers != null) return Modules.statsTagAlert.get();
        return Modules.stats.enabled && Modules.statsTagAlert.get() && Stats.onHypixel()
                && (Tags.watcherOn() || Tags.xadiaOn() || Tags.coralOn());
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        checkGame();
        long now = System.currentTimeMillis();
        if (soundPending && now - lastSound >= SOUND_GAP_MS) ring(mc, now);
        if (++ticks % 10 != 0 || mc.theWorld == null || !on() || !GamePhase.lobbySeen()) return;
        long started = GamePhase.startedAt();
        boolean waiting = GamePhase.waiting();
        if (!waiting && (started == 0 || now - started > AFTER_START_MS)) return;
        // just after the start the start list names everyone's tags: wait for it
        boolean list = !waiting && Modules.statsChatStart.get();
        if (list && !listDone && now - started < LIST_WAIT_MS) return;
        Map<String, List<Tags.Tag>> found = devPlayers != null ? devPlayers : scan(mc);
        List<String> lines = new ArrayList<>();
        List<UUID> lineIds = new ArrayList<>();
        boolean any = false;
        for (Map.Entry<String, List<Tags.Tag>> e : found.entrySet()) {
            List<Tags.Tag> tags = e.getValue();
            if (tags.isEmpty()) continue;
            UUID id = devPlayers != null ? devId(e.getKey()) : idOf(mc, e.getKey());
            if (id == null || announced.containsKey(id) || TagIgnore.ignored(id)) continue;
            announced.put(id, now);
            any = true;
            if (named.contains(id)) continue;
            StringBuilder sb = new StringBuilder("§8[§bFzClient§8]§r §c§l⚠ §f").append(e.getKey()).append(" §7").append(Lang.t("にタグがあります: "));
            for (int i = 0; i < tags.size(); i++) {
                if (i > 0) sb.append("§7, ");
                sb.append(tags.get(i).text);
            }
            lines.add(sb.toString());
            lineIds.add(id);
        }
        if (!any) return;
        LOG.info("tag alert: " + lines.size() + " tagged player(s), phase " + (waiting ? "waiting" : "started"));
        if (Modules.statsTagAlertLine.get() && mc.ingameGUI != null) {
            for (int i = 0; i < Math.min(MAX_LINES, lines.size()); i++) {
                mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(lines.get(i)));
                named.add(lineIds.get(i));
                devLines++;
            }
        }
        sound(mc, now);
    }

    /**
     * The game start list was printed (ChatStats): these players (real account -> name) were shown with a tag. Rings
     * once unless they were all announced a moment ago.
     */
    public static void startList(Map<UUID, String> tagged) {
        checkGame();
        listDone = true;
        if (tagged.isEmpty()) return;
        named.addAll(tagged.keySet());
        if (!Modules.stats.enabled || !Modules.statsTagAlert.get()) return;
        Minecraft mc = Minecraft.getMinecraft();
        Set<String> party = partyNames();
        long now = System.currentTimeMillis();
        boolean ring = false;
        for (Map.Entry<UUID, String> e : tagged.entrySet()) {
            if (party.contains(e.getValue().toLowerCase(java.util.Locale.ROOT)) || TagIgnore.ignored(e.getKey())) continue;
            Long at = announced.put(e.getKey(), now);
            if (at == null || now - at >= RECENT_MS) ring = true;
        }
        LOG.info("tag alert: start list with " + tagged.size() + " tagged, sound " + ring);
        if (ring) sound(mc, now);
    }

    private static void sound(Minecraft mc, long now) {
        if (now - lastSound >= SOUND_GAP_MS) ring(mc, now);
        else soundPending = true;
    }

    private static void ring(Minecraft mc, long now) {
        soundPending = false;
        lastSound = now;
        devSounds++;
        LOG.info("tag alert: sound");
        mc.getSoundHandler().playSound(new Ping(new ResourceLocation("note.pling"), Modules.statsTagAlertVolume.get(), 1.5f));
    }

    /** DevTest. */
    public static Set<String> devParty() { return partyNames(); }

    /** Your party in lower case: the names, and the nicks in the tab list that turned out to be one of them. */
    private static Set<String> partyNames() {
        Set<String> party = new HashSet<>();
        for (String p : dev.fzkc.fzhud.chat.KnownNames.partyNames()) party.add(p.toLowerCase(java.util.Locale.ROOT));
        Minecraft mc = Minecraft.getMinecraft();
        if (party.isEmpty() || mc.thePlayer == null || mc.thePlayer.sendQueue == null) return party;
        for (NetworkPlayerInfo info : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
            if (!Denick.isNick(info)) continue;
            String nick = info.getGameProfile().getName();
            Denick.Real real = Denick.real(nick);
            if (real != null && party.contains(real.name.toLowerCase(java.util.Locale.ROOT))) party.add(nick.toLowerCase(java.util.Locale.ROOT));
        }
        return party;
    }

    /** Tagged players in the tab list (name -> tags; still loading = left out until the next look). */
    private static Map<String, List<Tags.Tag>> scan(Minecraft mc) {
        Map<String, List<Tags.Tag>> out = new LinkedHashMap<>();
        if (mc.thePlayer == null || mc.thePlayer.sendQueue == null) return out;
        Set<String> party = partyNames();
        UUID me = mc.thePlayer.getUniqueID();
        List<UUID> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (NetworkPlayerInfo info : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
            String name = info.getGameProfile().getName();
            UUID id = info.getGameProfile().getId();
            if (id == null || name == null || !name.matches("\\w{1,16}") || me.equals(id)) continue;
            if (party.contains(name.toLowerCase(java.util.Locale.ROOT))) continue;
            UUID real = idOf(info, name);
            if (real == null || announced.containsKey(real) || TagIgnore.ignored(real)) continue;
            ids.add(real);
            names.add(name);
            if (ids.size() >= 100) break;
        }
        if (!ids.isEmpty()) Tags.prefetch(ids);   // cheap: loaded and loading players are skipped
        for (int i = 0; i < ids.size(); i++) {
            List<Tags.Tag> tags = Tags.get(ids.get(i));
            if (!tags.isEmpty()) out.put(names.get(i), tags);
        }
        return out;
    }

    private static UUID idOf(Minecraft mc, String name) {
        NetworkPlayerInfo info = mc.thePlayer == null || mc.thePlayer.sendQueue == null ? null : mc.thePlayer.sendQueue.getPlayerInfo(name);
        return info == null ? null : idOf(info, name);
    }

    /** The real account behind a tab entry (a denicked nick: the real player's), null for NPCs and unknown nicks. */
    private static UUID idOf(NetworkPlayerInfo info, String name) {
        if (Denick.isNick(info)) {
            Denick.Real r = Denick.real(name);
            return r == null ? null : r.id;
        }
        UUID id = info.getGameProfile().getId();
        return id != null && id.version() == 4 ? id : null;
    }

    private static final class Ping extends PositionedSound {
        Ping(ResourceLocation loc, float volume, float pitch) {
            super(loc);
            this.volume = volume;
            this.pitch = pitch;
            this.attenuationType = ISound.AttenuationType.NONE;
        }
    }

    // ------------------------------------------------------------------ developer check

    public static UUID devId(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Made-up tagged players in a made-up waiting lobby (DevTest "tagalert"). */
    public static void devWaiting(String... names) {
        GamePhase.devForce = 0;
        Map<String, List<Tags.Tag>> m = new LinkedHashMap<>();
        if (devPlayers != null) m.putAll(devPlayers);
        for (String n : names) {
            List<Tags.Tag> t = new ArrayList<>();
            t.add(new Tags.Tag("Dev", "§8[§4BC§8]", "§4§lBlatant§r §7(test)"));
            m.put(n, t);
        }
        devPlayers = m;
    }

    /** DevTest: the start list printed these players with a tag. */
    public static void devStartList(String... names) {
        Map<UUID, String> m = new LinkedHashMap<>();
        for (String n : names) m.put(devId(n), n);
        startList(m);
    }

    /** DevTest: true when the player's tags were named in the chat. */
    public static boolean devNamed(String name) {
        return named(devId(name));
    }

    /** DevTest: the phase (0 = waiting lobby, 1 = started, -1 = real detection). */
    public static void devPhase(int phase) {
        GamePhase.devForce = phase;
    }

    public static void devOff() {
        devPlayers = null;
        GamePhase.devForce = -1;
    }
}
