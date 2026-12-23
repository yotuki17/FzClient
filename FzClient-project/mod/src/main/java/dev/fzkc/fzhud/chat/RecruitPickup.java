package dev.fzkc.fzhud.chat;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.stats.ChatStats;
import dev.fzkc.fzhud.stats.Denick;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.PlayerData;
import dev.fzkc.fzhud.stats.Stats;
import dev.fzkc.fzhud.stats.StatsApi;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Keyboard;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Party recruit pickup ("募集拾い"): in a Hypixel lobby, someone posting "bw 4s 2/4" or "1/2 duels" in the public
 * chat gets their name sent in all chat ("/ac Name"), for the sizes picked in the settings (Chat → 募集拾い).
 * Off by default. Only the name is ever sent, at most one every 3 s, the same person again only after the set
 * minutes, and at most 20 in 10 minutes (then it pauses until the 10 minutes are up). Posts with an exclude word are
 * never picked; with a delay set, a post waits that long after it was seen and is dropped if, meanwhile, the module
 * goes off or pauses, the world / lobby changes, the post gets stale, the poster was already sent or left the lobby.
 * With limits on Bed Wars stars / FKDR / WLR set, the poster's stats are looked up first; someone whose stats are not
 * known (a nick, no answer in time) is left out unless the settings say otherwise.
 */
public class RecruitPickup {
    private static final Logger LOG = LogManager.getLogger("FzClient-Recruit");

    public static final KeyBinding KEY = new KeyBinding("募集拾い 切り替え", Keyboard.KEY_NONE, "FzClient");

    private static final long GAP_MS = 3000, STALE_MS = 15_000, BURST_WINDOW_MS = 10 * 60_000L;
    private static final int BURST_MAX = 20, QUEUE_MAX = 5;
    private static final long OWN_ECHO_MS = 15_000;
    /** How long a pick waits for the poster's stats (counted from the end of its delay) before they count as unknown. */
    private static final long STATS_MS = 8000;

    /** "[123✫] [MVP+] Name [TAG]: text" (rank / level / stats brackets in front, a guild tag after). */
    private static final Pattern POST = Pattern.compile(
            "^(?:\\[[^\\]]{1,60}\\] ){0,4}([A-Za-z0-9_]{3,16})(?: \\[[^\\]]{1,12}\\])?: (.+)$");
    /** Channel lines: "Party > ", "Guild > ", "Officer > ", "Co-op > ", "P > ", "Friend > " ... */
    private static final Pattern CHANNEL = Pattern.compile("^[A-Za-z][A-Za-z-]{0,12} > ");
    private static final Pattern TIME_PREFIX = Pattern.compile("^\\[\\d{1,2}:\\d{2}(?::\\d{2})?\\] ");
    /** A fraction standing on its own: not part of a date (11/30/26), a time, a url, a bigger number. */
    private static final Pattern FRACTION = Pattern.compile("(?<![\\w/:.\\-])(\\d{1,2})/(\\d{1,2})(?![\\w/:.\\-%])");
    /** "1/2 hp", "1/2 a heart": a fraction of something, not a party. */
    private static final Pattern AMOUNT_AFTER = Pattern.compile(
            "^\\s*(?:hp|health|hearts?|❤|of|chance|price|sec|secs|seconds?|mins?|minutes?|hours?|days?|stars?|stacks?|coins?)(?![A-Za-z])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9_]{3,16}$");

    // ---- dev check hooks (DevTest "recruit")
    /** Treat the world as a Hypixel lobby. */
    public static boolean devLobby;
    /** Added to the clock, so the test can jump minutes ahead. */
    public static long devShift;
    /** When set, gets the name instead of the server getting "/ac name". */
    public static java.util.function.Consumer<String> devSend;
    /** When set, says who is in the lobby (instead of the tab list). */
    public static java.util.function.Predicate<String> devPresent;

    private static final class Pick {
        final String name, frac, text;
        final long at;
        /** The poster was in the tab list when the post was seen (only then can "left the lobby" be told). */
        boolean seen;
        /** "523✫ FKDR 4.90" once looked up (only with limits set), else null. */
        String stats;

        Pick(String name, String frac, String text, long at) {
            this.name = name;
            this.frac = frac;
            this.text = text;
            this.at = at;
        }
    }

    private static final Deque<Pick> QUEUE = new ArrayDeque<Pick>();
    /** lower-case name -> when it was last sent. */
    private static final Map<String, Long> LAST = new HashMap<String, Long>();
    private static final Deque<Long> SENT = new ArrayDeque<Long>();
    private static long lastSend;
    private static boolean paused;
    /** When the burst pause ends (a full 10 minutes after it started). */
    private static long pausedUntil;
    private static Object world, handler;
    private static boolean wasOn;
    /** Your last chat line (from the sent-message history) and when it was typed: its echo under a nick is you. */
    private static String ownText;
    private static long ownAt;
    private static int sentSize = -1;
    private static String sentLast;
    /** Names learnt to be you (a nick on Hypixel shows your nick in chat, not your real name). Lower case. */
    private static final Set<String> MINE = new HashSet<String>();

    static long now() {
        return System.currentTimeMillis() + devShift;
    }

    /** In a Hypixel lobby (not a waiting lobby, not a game, not a replay). */
    private static boolean inLobby() {
        if (devLobby) return true;
        return Stats.onHypixel() && Stats.inLobby && Stats.lobby && !Stats.replay && !Stats.replayChat;
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public void onChat(ClientChatReceivedEvent event) {
        if (event.type == 2 || event.isCanceled() || event.message == null) return;   // held lines come back later
        if (!Modules.recruitEnabled() || !inLobby()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null) return;
        pollSent(mc);
        String plain = EnumChatFormatting.getTextWithoutFormattingCodes(event.message.getUnformattedText());
        Pick p = parse(plain, mc.thePlayer.getName(), now());
        if (p == null) return;
        String key = p.name.toLowerCase(Locale.ROOT);
        if (MINE.contains(key)) return;
        if (ownText != null && now() - ownAt < OWN_ECHO_MS && p.text.trim().equalsIgnoreCase(ownText)) {
            MINE.add(key);   // your own post coming back under a nick: never pick this name
            LOG.info("recruit pickup: " + p.name + " is you (nick), skipped");
            return;
        }
        Long last = LAST.get(key);
        if (last != null && now() - last < waitMs()) return;
        for (Pick q : QUEUE) if (q.name.equalsIgnoreCase(p.name)) return;
        if (paused) return;
        p.seen = present(mc, p.name);
        // full: the new post is not taken (dropping the oldest would drop the one closest to being sent)
        if (QUEUE.size() >= QUEUE_MAX) return;
        if (statsWanted()) verdict(p, now());   // asks for the stats now, so they are there when the delay is over
        QUEUE.addLast(p);
    }

    // ------------------------------------------------------------------ limits on the poster's Bed Wars stats

    private enum Verdict { YES, NO, WAIT }

    private static boolean statsWanted() {
        return Modules.recruitMinStar.value > 0 || Modules.recruitMaxStar.value > 0 || Modules.recruitMinFkdr.value > 0
                || Modules.recruitMaxFkdr.value > 0 || Modules.recruitMinWlr.value > 0;
    }

    /** Whether the poster's all-time Bed Wars stats are inside the limits; WAIT while they are still loading. */
    private static Verdict verdict(Pick q, long now) {
        if (!statsWanted()) return Verdict.YES;
        Verdict unknown = Modules.recruitUnknown.get() ? Verdict.YES : Verdict.NO;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.getNetHandler() != null && Denick.isNick(mc.getNetHandler().getPlayerInfo(q.name)) && Denick.real(q.name) == null) return unknown;
        UUID id = ChatStats.idOf(q.name);
        if (id == null && StatsApi.nameUnknown(q.name)) return unknown;   // no such account: a nick
        PlayerData d = id == null ? null : StatsApi.get(id, q.name);
        if (d == null) return now - (q.at + delayMs()) > STATS_MS ? unknown : Verdict.WAIT;
        Map<String, Long> c = d.nicked ? null : d.of(Game.BEDWARS);
        Long star = c == null ? null : c.get("star");
        if (star == null) return unknown;   // a nick, or never played Bed Wars
        double fkdr = ratio(c, "fk", "fd"), wlr = ratio(c, "w", "l");
        q.stats = star + "✫ FKDR " + String.format(Locale.ROOT, "%.2f", fkdr);
        return RecruitFilter.within(star, Modules.recruitMinStar.value, Modules.recruitMaxStar.value)
                && RecruitFilter.within(fkdr, Modules.recruitMinFkdr.value, Modules.recruitMaxFkdr.value)
                && RecruitFilter.within(wlr, Modules.recruitMinWlr.value, 0) ? Verdict.YES : Verdict.NO;
    }

    private static double ratio(Map<String, Long> c, String up, String down) {
        Long a = c.get(up), b = c.get(down);
        return (a == null ? 0L : a) / (double) Math.max(1L, b == null ? 0L : b);
    }

    private static long waitMs() {
        return Math.round(Modules.recruitWait.get()) * 60_000L;
    }

    /** The set wait before a pick is sent (0 = right away). */
    private static long delayMs() {
        return Math.max(0L, Math.round(Modules.recruitDelay.value * 1000.0));
    }

    /** The player is in this lobby's tab list. */
    private static boolean present(Minecraft mc, String name) {
        if (devPresent != null) return devPresent.test(name);
        if (devLobby) return true;
        net.minecraft.client.network.NetHandlerPlayClient h = mc.getNetHandler();
        return h == null || h.getPlayerInfo(name) != null;
    }

    /** The recruit post in this chat line (poster and "2/4"), or null. Public so the dev check can try lines. */
    static Pick parse(String plain, String me, long at) {
        if (plain == null) return null;
        String s = plain.trim();
        Matcher t = TIME_PREFIX.matcher(s);
        if (t.find()) s = s.substring(t.end());
        if (s.startsWith("@ ")) s = s.substring(2);
        if (s.startsWith("[NPC]") || s.startsWith("From ") || s.startsWith("To ") || CHANNEL.matcher(s).find()) return null;
        Matcher m = POST.matcher(s);
        if (!m.find()) return null;
        String name = m.group(1), said = withoutButton(m.group(2)), text = halfWidth(said);
        if (me != null && name.equalsIgnoreCase(me)) return null;
        String frac = fraction(text);
        if (frac == null) return null;
        if (!RecruitFilter.allowed(said, Modules.recruitWords.get(), Modules.recruitExclude.get())) return null;
        return new Pick(name, frac, said, at);
    }

    /** The text without the translator's clickable " [訳]" put after it. */
    private static String withoutButton(String s) {
        String b = Translator.buttonText();
        if (s.endsWith(b)) return s.substring(0, s.length() - b.length());
        if (s.endsWith(" [訳]")) return s.substring(0, s.length() - 4);
        return s;
    }

    /** Notes the chat line you last typed (the chat box's sent history), so its echo under a nick is known as you. */
    private static void pollSent(Minecraft mc) {
        if (mc.ingameGUI == null) return;
        List<String> sent = mc.ingameGUI.getChatGUI().getSentMessages();
        int n = sent.size();
        String last = n == 0 ? null : sent.get(n - 1);
        if (sentSize < 0) {   // first look: what is already there was typed before
            sentSize = n;
            sentLast = last;
            return;
        }
        if (n != sentSize || last != sentLast) {
            sentSize = n;
            sentLast = last;
            if (last != null && !last.startsWith("/")) {
                ownText = last.trim();
                ownAt = now();
            }
        }
    }

    private static boolean isMe(Minecraft mc, String name) {
        return name.equalsIgnoreCase(mc.thePlayer.getName()) || MINE.contains(name.toLowerCase(Locale.ROOT));
    }

    /** "２／４" typed with a Japanese keyboard counts as "2/4". */
    private static String halfWidth(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '０' && c <= '９') c = (char) ('0' + (c - '０'));
            else if (c == '／') c = '/';
            b.append(c);
        }
        return b.toString();
    }

    /** The one wanted "a/b" in the text, or null (none, full, size not picked, or two different ones). */
    private static String fraction(String text) {
        Matcher f = FRACTION.matcher(text);
        String found = null;
        boolean wanted = false;
        while (f.find()) {
            if (AMOUNT_AFTER.matcher(text.substring(f.end())).find()) continue;
            int a = Integer.parseInt(f.group(1)), b = Integer.parseInt(f.group(2));
            if (b < 2 || b > 16 || a > b) continue;   // not a party size at all
            String tok = a + "/" + b;
            if (found != null && !found.equals(tok)) return null;   // "1/2 or 2/4": unclear, skip
            found = tok;
            wanted = a >= 1 && a < b && sizeOn(b);
        }
        return wanted ? found : null;
    }

    /** The waiting pick still passes the words and sizes as they are set now (they may change during the delay). */
    private static boolean stillWanted(Pick q) {
        if (!RecruitFilter.allowed(q.text, Modules.recruitWords.get(), Modules.recruitExclude.get())) return false;
        int slash = q.frac.indexOf('/');
        return slash < 0 || sizeOn(Integer.parseInt(q.frac.substring(slash + 1)));
    }

    private static boolean sizeOn(int b) {
        return b == 2 ? Modules.recruit2.get() : b == 3 ? Modules.recruit3.get() : b == 4 && Modules.recruit4.get();
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        while (KEY.isPressed()) {
            Modules.recruitOn.value = !Modules.recruitOn.value;
            dev.fzkc.fzhud.Config.save();
            boolean any = Modules.recruit2.get() || Modules.recruit3.get() || Modules.recruit4.get();
            String hint = !Modules.recruit.enabled ? " §e" + Lang.t("（設定の「Recruit Pickup」自体がOFFなので動きません）")
                    : !any ? " §e" + Lang.t("（拾う人数を設定で選んでね）") : "";
            notice(mc, Modules.recruitOn.value
                    ? "§a" + Lang.t("募集拾いをオンにしました") + hint
                    : "§c" + Lang.t("募集拾いをオフにしました"));
        }
        if (mc.theWorld != world) {
            world = mc.theWorld;
            QUEUE.clear();
        }
        Object h = mc.getNetHandler();
        if (h != handler) {   // a new connection: the nick may be different
            handler = h;
            MINE.clear();
            QUEUE.clear();
        }
        if (mc.thePlayer != null) pollSent(mc);
        boolean on = Modules.recruitEnabled();
        if (on && !wasOn) Stats.locateAgain();   // just switched on (key or settings): find out if this is a lobby
        wasOn = on;
        if (!Modules.recruitEnabled() || mc.thePlayer == null) {
            QUEUE.clear();
            return;
        }
        long now = now();
        while (!SENT.isEmpty() && now - SENT.peekFirst() >= BURST_WINDOW_MS) SENT.pollFirst();
        if (paused && now >= pausedUntil) {
            paused = false;
            SENT.clear();
            notice(mc, "§7" + Lang.t("募集拾いを再開しました"));
        }
        if (paused) {
            QUEUE.clear();
            return;
        }
        if (QUEUE.isEmpty()) return;
        if (!inLobby()) {   // not (or no longer) in a lobby while a pick was waiting
            QUEUE.clear();
            return;
        }
        long delay = delayMs();
        Pick p = null;
        for (Iterator<Pick> it = QUEUE.iterator(); it.hasNext(); ) {
            Pick q = it.next();
            Verdict v = verdict(q, now);
            Long sentAt = LAST.get(q.name.toLowerCase(Locale.ROOT));
            String why = RecruitFilter.stale(now, q.at, delay, STALE_MS) ? "stale"
                    : !stillWanted(q) ? "settings changed"
                    : sentAt != null && now - sentAt < waitMs() ? "already sent"
                    : q.seen && !present(mc, q.name) ? "left the lobby"
                    : v == Verdict.NO ? q.stats == null ? "stats unknown" : "stats " + q.stats : null;
            if (why == null) {
                // oldest first; one still waiting for its stats does not hold up the others
                if (p == null && v == Verdict.YES && RecruitFilter.ready(now, q.at, delay)) p = q;
                continue;
            }
            it.remove();
            if (delay > 0 || v == Verdict.NO) LOG.info("recruit pickup dropped " + q.name + " (" + why + ")");
        }
        if (p == null || now - lastSend < GAP_MS) return;
        QUEUE.remove(p);
        String key = p.name.toLowerCase(Locale.ROOT);
        if (!NAME.matcher(p.name).matches() || isMe(mc, p.name)) return;
        if (devSend != null) devSend.accept(p.name);
        else mc.thePlayer.sendChatMessage("/ac " + p.name);   // all chat, whatever /chat channel is set; only the name
        lastSend = now;
        LAST.put(key, now);
        SENT.addLast(now);
        LOG.info("recruit pickup sent " + p.name + " (" + p.frac + ")");
        if (Modules.recruitNotice.get()) notice(mc, "§7" + Lang.t("募集を拾ったよ") + ": §f" + p.name + " §7(" + p.frac + (p.stats == null ? "" : " · " + p.stats) + ")");
        if (SENT.size() >= BURST_MAX) {
            paused = true;
            pausedUntil = now + BURST_WINDOW_MS;
            QUEUE.clear();
            notice(mc, "§e" + Lang.f("10分で{0}回送ったので、少しのあいだ募集拾いを止めます", BURST_MAX));
        }
    }

    private static void notice(Minecraft mc, String text) {
        if (mc.thePlayer == null) return;
        mc.thePlayer.addChatMessage(new ChatComponentText("§8[§bFzClient§8]§r " + text));
    }

    /** Dev check: forgets every send (cooldowns, the burst count, the queue). */
    public static void devReset() {
        QUEUE.clear();
        LAST.clear();
        SENT.clear();
        lastSend = 0;
        paused = false;
        pausedUntil = 0;
        MINE.clear();
        ownText = null;
        ownAt = 0;
    }

    public static boolean devPaused() { return paused; }

    /** Dev check: how many picks are waiting. */
    public static int devQueued() { return QUEUE.size(); }

    /** Dev check: the next tick sees a different world (as after a lobby change). */
    public static void devWorldChange() { world = new Object(); }

    /** Dev check: notes this name as sent just now (as if picked from another post). */
    public static void devMarkSent(String name) { LAST.put(name.toLowerCase(Locale.ROOT), now()); }
}
