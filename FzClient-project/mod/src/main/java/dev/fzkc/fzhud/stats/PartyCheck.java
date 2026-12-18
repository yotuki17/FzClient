package dev.fzkc.fzhud.stats;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Your own party: when you join one, someone joins yours or someone invites you, every member is looked up once -
 * their tags (Watcher / Xadia / Coral, whichever are on) and your Watchlist. A hit gives a chat line only you can see
 * and a sound. TagAlert leaves the party out on purpose (no sound for your own team in a game); this is the check
 * before you play with them. Each player is checked once while the game runs; /tagignore players are skipped.
 */
public final class PartyCheck {
    private static final String RANK = "(?:\\[[^\\]]{1,24}\\] )?";
    private static final String NAME = "([A-Za-z0-9_]{1,16})";
    private static final Pattern JOINED = Pattern.compile("^" + RANK + NAME + " joined the party\\.$");
    private static final Pattern YOU_JOINED = Pattern.compile("^You have joined " + RANK + NAME + "'s party!$");
    private static final Pattern WITH = Pattern.compile("^You'll be partying with: (.+)$");
    private static final Pattern INVITE = Pattern.compile("^" + RANK + NAME + " has invited you to join (?:their|" + RANK + "[A-Za-z0-9_]{1,16}'s) party!");
    private static final Pattern ONE = Pattern.compile(RANK + NAME);

    /** How long one member may take (Mojang for the UUID, then the tag lookups). */
    private static final long WAIT_MS = 12_000L;
    private static final long SOUND_GAP_MS = 1500L;

    /** Players checked in this session: lower-cased name -> what was found ("" = nothing). */
    private static final Map<String, String> DONE = new ConcurrentHashMap<>();
    private static final List<Pending> pending = new ArrayList<>();
    private static long lastSound;
    private int ticks;
    private static final org.apache.logging.log4j.Logger LOG = org.apache.logging.log4j.LogManager.getLogger("FzClient-Stats");

    /** DevTest: names -> UUIDs, and UUIDs -> tags, instead of Mojang and the tag services (null = the real ones). */
    public static volatile Map<String, UUID> devIds;
    public static volatile Map<UUID, List<Tags.Tag>> devTags;
    /** DevTest: warnings printed and sounds played. */
    public static volatile int devWarnings, devSounds;
    public static volatile String devLast;

    private static final class Pending {
        final String name;
        final String why;   // "join", "invite"
        final long until;
        UUID id;

        Pending(String name, String why, long until) {
            this.name = name;
            this.why = why;
            this.until = until;
        }
    }

    static boolean on() {
        if (devIds != null) return Modules.statsPartyWarn.get();
        return Modules.stats.enabled && Modules.statsPartyWarn.get() && Stats.onHypixel();
    }

    /** DevTest: forget who was checked. */
    public static void devReset() {
        DONE.clear();
        synchronized (pending) { pending.clear(); }
        devWarnings = 0;
        devSounds = 0;
        devLast = null;
        lastSound = 0;
    }

    /** What the check found for this player in this session: null = not checked (yet), "" = nothing. */
    public static String result(String name) {
        return name == null ? null : DONE.get(name.toLowerCase(Locale.ROOT));
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public void onChat(ClientChatReceivedEvent event) {
        if (event.type == 2 || !on()) return;
        String plain = EnumChatFormatting.getTextWithoutFormattingCodes(event.message.getUnformattedText());
        if (plain == null) return;
        // Hypixel sends party notices as one message: dash lines around the text, joined by "\n"
        for (String line : plain.split("\n")) read(ChatStats.unprefixed(line.trim()));
    }

    /** One chat line (also used by the DevTest). */
    public static void read(String line) {
        if (!on() || line == null) return;
        Matcher m;
        if ((m = JOINED.matcher(line)).find()) {
            queue(m.group(1), "join");
        } else if ((m = YOU_JOINED.matcher(line)).find()) {
            queue(m.group(1), "join");
        } else if ((m = WITH.matcher(line)).find()) {
            // "You'll be partying with: [MVP+] Steve, Alex" right after you joined
            for (String part : m.group(1).split(",")) {
                Matcher one = ONE.matcher(part.trim());
                if (one.matches()) queue(one.group(1), "join");
            }
        } else if ((m = INVITE.matcher(line)).find()) {
            queue(m.group(1), "invite");
        }
    }

    private static void queue(String name, String why) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null && name.equalsIgnoreCase(mc.thePlayer.getName())) return;
        String k = name.toLowerCase(Locale.ROOT);
        if (DONE.containsKey(k)) return;
        synchronized (pending) {
            for (Pending p : pending) if (p.name.equalsIgnoreCase(name)) return;
            pending.add(new Pending(name, why, System.currentTimeMillis() + WAIT_MS));
        }
    }

    private static UUID idOf(String name) {
        Map<String, UUID> dev = devIds;
        if (dev != null) return dev.get(name.toLowerCase(Locale.ROOT));
        UUID id = StatsApi.uuidOf(name);
        return id != null && id.version() == 4 ? id : null;
    }

    private static List<Tags.Tag> tagsOf(UUID id) {
        Map<UUID, List<Tags.Tag>> dev = devTags;
        if (dev != null) {
            List<Tags.Tag> t = dev.get(id);
            return t == null ? new ArrayList<Tags.Tag>() : t;
        }
        return Tags.watcherOn() || Tags.xadiaOn() || Tags.coralOn() ? Tags.get(id) : new ArrayList<Tags.Tag>();
    }

    private static boolean tagsLoading(UUID id) {
        return devTags == null && Tags.loading(id);
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ++ticks % 5 != 0) return;
        tick();
    }

    /** Works through the members waiting for their lookups (also called by the DevTest). */
    public static void tick() {
        List<Pending> ready = new ArrayList<>();
        long now = System.currentTimeMillis();
        synchronized (pending) {
            if (pending.isEmpty()) return;
            for (Iterator<Pending> it = pending.iterator(); it.hasNext(); ) {
                Pending p = it.next();
                if (p.id == null) {
                    p.id = idOf(p.name);
                    if (p.id != null) tagsOf(p.id);   // starts the tag lookups
                }
                boolean loaded = p.id != null && !tagsLoading(p.id) && (!tagsOf(p.id).isEmpty() || tagLookupDone(p.id));
                if (loaded || now > p.until) {
                    it.remove();
                    ready.add(p);
                }
            }
        }
        for (Pending p : ready) finish(p);
    }

    /** The tag lookups for this player have answered (or no service is on). */
    private static boolean tagLookupDone(UUID id) {
        if (devTags != null) return true;
        if (!(Tags.watcherOn() || Tags.xadiaOn() || Tags.coralOn())) return true;
        return !Tags.loading(id);
    }

    private static void finish(Pending p) {
        String k = p.name.toLowerCase(Locale.ROOT);
        if (p.id == null) {
            LOG.info("party check: no UUID for " + p.name);
            return;   // a nick or Mojang is slow: tried again when they show up again
        }
        if (TagIgnore.ignored(p.id)) {
            DONE.put(k, "");
            return;
        }
        List<String> found = new ArrayList<>();
        String wl = dev.fzkc.fzhud.feature.Watchlist.note(p.id, p.name);
        if (wl != null) found.add("§c[WL]" + (wl.isEmpty() ? "" : " §e" + wl));
        for (Tags.Tag t : tagsOf(p.id)) found.add(t.text);
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < found.size(); i++) all.append(i == 0 ? "" : "§7, ").append(found.get(i));
        DONE.put(k, all.toString());
        if (found.isEmpty()) return;
        warn(p, all.toString());
    }

    private static void warn(Pending p, String what) {
        Minecraft mc = Minecraft.getMinecraft();
        String where = "invite".equals(p.why) ? Lang.t("パーティに招待してきた人") : Lang.t("パーティのメンバー");
        String line = "§8[§bFzClient§8]§r §c§l⚠ §r§7" + where + " §f" + p.name + " §7: " + what;
        devWarnings++;
        devLast = line;
        LOG.info("party check: " + p.name + " flagged");
        if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new ChatComponentText(line));
        long now = System.currentTimeMillis();
        if (Modules.statsPartyWarnSound.get() && now - lastSound > SOUND_GAP_MS) {
            lastSound = now;
            devSounds++;
            if (mc.thePlayer != null) {
                mc.getSoundHandler().playSound(net.minecraft.client.audio.PositionedSoundRecord.create(
                        new net.minecraft.util.ResourceLocation("note.pling"), 0.7f));
                mc.getSoundHandler().playSound(net.minecraft.client.audio.PositionedSoundRecord.create(
                        new net.minecraft.util.ResourceLocation("note.bass"), 0.9f));
            }
        }
    }

    /** DevTest: UUIDs for names. */
    public static Map<String, UUID> devMap(Object... pairs) {
        Map<String, UUID> m = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put(((String) pairs[i]).toLowerCase(Locale.ROOT), (UUID) pairs[i + 1]);
        return m;
    }
}
