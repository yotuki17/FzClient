package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.stats.Stats;
import net.minecraft.network.play.server.S45PacketTitle;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.regex.Pattern;

/**
 * The "Hypixel" module: hides Hypixel's own clutter. The boss bar (ads), the AFK title, lobby join lines, mystery
 * box finds, the Watchdog report and the "+25 coins!" reward lines, each on its own switch.
 *
 * Only server lines are hidden: a player's chat line always has "Name: " in it, and those are never touched.
 */
public final class HypixelCleanup {

    private static final Pattern AFK = Pattern.compile("(?i)\\bafk\\b");
    /** "[MVP+] Name joined the lobby!", ">>> [MVP++] Name joined the lobby! <<<", seasonal "spooked into the lobby!". */
    private static final Pattern JOIN = Pattern.compile("^(?:>>> )?\\[[A-Z+]+\\] [A-Za-z0-9_]{1,16} [a-z ]+ the lobby!(?: <<<)?$");
    private static final Pattern BOX = Pattern.compile("^(?:\\[[A-Z+]+\\] )?[A-Za-z0-9_]{1,16} found .*Mystery Box.*$");
    private static final Pattern WATCHDOG = Pattern.compile(
            "^(?:\\[WATCHDOG ANNOUNCEMENT\\]|Watchdog has banned .*|Staff have banned an additional .*|Blacklisted modifications are a bannable offense!)$");
    private static final Pattern REWARD = Pattern.compile(
            "(?i)^\\+\\d[\\d,]* (?:coins?|tokens?|karma|gexp|[a-z ]*experience|[a-z ]*exp)\\b.*$");

    private static boolean on() {
        return Modules.hypixel.enabled && Stats.onHypixel();
    }

    /** Called for every title packet (from the network thread): true to drop it. */
    public static boolean hideTitle(S45PacketTitle packet) {
        try {
            if (!Modules.hypixel.enabled || !Modules.hypAfk.get()) return false;
            S45PacketTitle.Type type = packet.getType();
            if (type != S45PacketTitle.Type.TITLE && type != S45PacketTitle.Type.SUBTITLE) return false;
            IChatComponent msg = packet.getMessage();
            if (msg == null || !Stats.onHypixel()) return false;
            String plain = EnumChatFormatting.getTextWithoutFormattingCodes(msg.getUnformattedText());
            return plain != null && AFK.matcher(plain).find();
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
                || (Modules.hypWatchdog.get() && WATCHDOG.matcher(plain).matches())
                || (Modules.hypRewards.get() && REWARD.matcher(plain).matches())) {
            event.setCanceled(true);
        }
    }
}
