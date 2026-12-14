package dev.fzkc.fzhud.billiards.client;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.stats.GamePhase;
import dev.fzkc.fzhud.stats.Stats;
import net.minecraft.client.Minecraft;

/**
 * Where billiards may run: Hypixel lobbies (main and game lobbies, Housing, Limbo) and singleplayer (CPU practice).
 * Never in a game or a game's waiting room, a replay, or on other servers. Everything billiards draws or reads
 * (table, HUD, mouse, use key) asks this first, so a game starting closes it at once and never blocks game input.
 */
public final class BilliardGate {
    private BilliardGate() {}

    /** Dev check: 1 = act as if on Hypixel (the singleplayer shortcut is skipped, Stats is faked by the test). */
    public static volatile int devHypixel = -1;

    public static boolean hypixel() {
        return devHypixel == 1 || Stats.onHypixel();
    }

    /** The place allows billiards (the module switch aside). */
    public static boolean place() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null) return false;
        if (devHypixel != 1 && mc.isSingleplayer()) return true;   // CPU practice offline
        if (!hypixel()) return false;                               // other servers: off
        if (!Stats.located || Stats.replay || Stats.replayChat) return false;
        if ("HOUSING".equalsIgnoreCase(Stats.locType)) return true; // housing: lobby=false and waiting() is true there
        if (GamePhase.started() || GamePhase.waiting()) return false; // a game, or its waiting room
        return Stats.inLobby && Stats.lobby;                        // main / game lobbies and Limbo (mode null)
    }

    public static boolean allowed() {
        return Modules.billiardsEnabled() && place();
    }

    /** Online play: also needs Hypixel (singleplayer is CPU only). */
    public static boolean onlineAllowed() {
        return allowed() && hypixel();
    }

    /** On Hypixel right after a world change, before the server said where this is. */
    public static boolean unknown() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc.theWorld != null && hypixel() && !Stats.located && !Stats.replay && !Stats.replayChat;
    }
}
