package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.stats.Stats;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.play.server.S45PacketTitle;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.regex.Pattern;

/**
 * The "Hypixel" module: hides Hypixel's own clutter. The boss bar (ads), the AFK title and chat line, lobby join lines, mystery
 * box finds, the Watchdog report and the "+25 coins!" reward lines, each on its own switch.
 *
 * Only server lines are hidden: a player's chat line always has "Name: " in it, and those are never touched.
 */
public final class HypixelCleanup {

    /** Hypixel's words for it: "You are AFK", "Move around to return from AFK." (on their own or together). */
    private static final String AFK_1 = "(?:you(?: are|'re|\u2019re)(?: now| currently)? )?afk[.!]*", AFK_2 = "move around to return(?: from afk)?[.!]*";
    private static final Pattern AFK = Pattern.compile("(?i)you(?: are|'re|\u2019re)(?: now| currently)? afk\\b.*|" + AFK_1 + "(?: " + AFK_2 + ")?|" + AFK_2);
    private static final Pattern AFK_CHAT = Pattern.compile("(?i)you(?: are|'re|\u2019re)(?: now| currently)? afk[.!]*(?: " + AFK_2 + ")?|" + AFK_2);
    /** "[MVP+] Name joined the lobby!", ">>> [MVP++] Name joined the lobby! <<<", seasonal "spooked into the lobby!". */
    private static final Pattern JOIN = Pattern.compile("^(?:>>> )?\\[[A-Z+]+\\] [A-Za-z0-9_]{1,16} [a-z ]+ the lobby!(?: <<<)?$");
    private static final Pattern BOX = Pattern.compile("^(?:\\[[A-Z+]+\\] )?[A-Za-z0-9_]{1,16} found .*Mystery Box.*$");
    private static final Pattern WATCHDOG = Pattern.compile(
            "^(?:\\[WATCHDOG ANNOUNCEMENT\\]|Watchdog has banned .*|Staff have banned an additional .*|Blacklisted modifications are a bannable offense!)$");
    private static final Pattern REWARD = Pattern.compile(
            "(?i)^\\+\\d[\\d,]* (?:coins?|tokens?|karma|gexp|[a-z ]*experience|[a-z ]*exp)\\b.*$");

    /** Dev check only: act as if this were Hypixel. */
    public static boolean devOn;
    /** The server we know is Hypixel (its brand can be missing for a moment while you are moved, or in Limbo). */
    private static ServerData known;
    /** Its address when it was seen as Hypixel: the server list edits its entries in place. */
    private static String knownIp;

    /** The module is on and this is Hypixel. Game thread. */
    static boolean on() {
        return Modules.hypixel.enabled && hypixel();
    }

    private static boolean hypixel() {
        if (devOn) return true;
        ServerData now = Minecraft.getMinecraft().getCurrentServerData();
        if (now == null) return false;
        if (Stats.onHypixel()) { known = now; knownIp = now.serverIP; return true; }
        return known == now && knownIp != null && knownIp.equals(now.serverIP);
    }

    /** AFK titles and what comes with them: when one was hidden, when a subtitle came that has no title yet. */
    private static long afkTitleAt, looseSubAt;
    private static final long TOGETHER_MS = 300;

    /** Letters only: no colour codes (of any kind), single spaces. */
    private static String words(IChatComponent msg) {
        return msg.getUnformattedText().replaceAll("§.", "").replaceAll("[\\s\\u00A0\\u200B-\\u200D\\uFEFF]+", " ").trim();
    }

    /**
     * Called for every title packet: true to drop it. The packet comes by twice, first on the network thread; only the
     * game thread decides, where the order is right and the server is known.
     */
    public static boolean hideTitle(S45PacketTitle packet) {
        try {
            if (!Modules.hypixel.enabled || !Modules.hypAfk.get()) return false;
            Minecraft mc = Minecraft.getMinecraft();
            if (!mc.isCallingFromMinecraftThread()) return false;
            S45PacketTitle.Type type = packet.getType();
            boolean title = type == S45PacketTitle.Type.TITLE;
            if (!title && type != S45PacketTitle.Type.SUBTITLE) return false;
            IChatComponent msg = packet.getMessage();
            if (msg == null || !hypixel()) return false;
            long now = System.currentTimeMillis();
            boolean afk = AFK.matcher(words(msg)).matches();
            if (title) {
                // a subtitle without words of its own came just before: it must not stay for the next title
                if (afk && now - looseSubAt < TOGETHER_MS) mc.ingameGUI.displayTitle(null, "", 0, 0, 0);
                afkTitleAt = afk ? now : 0;
                looseSubAt = 0;
                return afk;
            }
            if (afk || now - afkTitleAt < TOGETHER_MS) return true;
            looseSubAt = now;
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    @SubscribeEvent
    public void onOverlay(RenderGameOverlayEvent.Pre event) {
        if (event.type == RenderGameOverlayEvent.ElementType.BOSSHEALTH && Modules.hypBossbar.get() && on()) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onChat(ClientChatReceivedEvent event) {
        if (event.type == 2 || event.isCanceled() || !on()) return;
        String plain = EnumChatFormatting.getTextWithoutFormattingCodes(event.message.getUnformattedText());
        if (plain == null) return;
        plain = plain.trim();
        if (plain.isEmpty() || plain.contains(": ")) return;   // a player's chat line
        if ((Modules.hypJoins.get() && JOIN.matcher(plain).matches())
                || (Modules.hypBoxes.get() && BOX.matcher(plain).matches())
                || (Modules.hypAfkChat.get() && AFK_CHAT.matcher(plain).matches())
                || (Modules.hypWatchdog.get() && WATCHDOG.matcher(plain).matches())
                || (Modules.hypRewards.get() && REWARD.matcher(plain).matches())) {
            event.setCanceled(true);
        }
    }
}
