package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.client.C19PacketResourcePackStatus;
import net.minecraft.network.play.server.S45PacketTitle;
import net.minecraft.network.play.server.S48PacketResourcePackSend;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.net.URI;

/**
 * Bug fix "リソースパックを使った攻撃": a server can send a "level://../../" resource pack address and learn from the
 * answer which files exist on your PC. Only http(s) packs and real world packs (level://<world>/resources.zip)
 * are accepted; anything else is answered "download failed".
 */
@Mixin(NetHandlerPlayClient.class)
public abstract class MixinNetHandlerPlayClient {

    @Shadow
    @Final
    private NetworkManager netManager;

    /** Hypixel module: the AFK title is dropped before it is shown (see HypixelCleanup). */
    @Inject(require = 0, method = "handleTitle", at = @At("HEAD"), cancellable = true)
    private void fzhud$hideTitle(S45PacketTitle packet, CallbackInfo ci) {
        if (dev.fzkc.fzhud.feature.HypixelCleanup.hideTitle(packet)) ci.cancel();
    }

    @Inject(require = 0, method = "handleResourcePack", at = @At("HEAD"), cancellable = true)
    private void fzhud$safeResourcePack(S48PacketResourcePackSend packet, CallbackInfo ci) {
        if (!Modules.fixes.enabled || !Modules.fixResourcePack.get()) return;
        String url = packet.getURL();
        boolean ok;
        try {
            String scheme = new URI(url).getScheme();
            boolean level = "level".equals(scheme);
            ok = "http".equals(scheme) || "https".equals(scheme)
                    || (level && !url.contains("..") && url.endsWith("/resources.zip"));
        } catch (Exception e) {
            ok = false;
        }
        if (ok) return;
        netManager.sendPacket(new C19PacketResourcePackStatus(packet.getHash(), C19PacketResourcePackStatus.Action.FAILED_DOWNLOAD));
        ci.cancel();
    }

    // ---- Server moves. Each handler runs twice (network thread, then game thread): only the game thread counts.

    /** Fast World Swap "shaderhold" (feature/WorldSwapHold): the dimension before the Respawn. */
    @Inject(require = 0, method = "handleRespawn", at = @At("HEAD"))
    private void fzhud$respawnStart(net.minecraft.network.play.server.S07PacketRespawn packet, CallbackInfo ci) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (mc.isCallingFromMinecraftThread()) dev.fzkc.fzhud.feature.WorldSwapHold.beforeRespawn(mc);
    }

    /** Only reached on the game thread (the network thread leaves early to hand the packet over). */
    @Inject(require = 0, method = "handleRespawn", at = @At("RETURN"))
    private void fzhud$respawnEnd(net.minecraft.network.play.server.S07PacketRespawn packet, CallbackInfo ci) {
        dev.fzkc.fzhud.feature.WorldSwapHold.afterRespawn(net.minecraft.client.Minecraft.getMinecraft(), packet.getDimensionID());
    }

    @Inject(require = 0, method = "handlePlayerPosLook", at = @At("HEAD"))
    private void fzhud$positioned(net.minecraft.network.play.server.S08PacketPlayerPosLook packet, CallbackInfo ci) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (mc.isCallingFromMinecraftThread()) dev.fzkc.fzhud.feature.WorldSwapHold.positioned(mc);
    }

    /**
     * Bug fix "scoreboard": on a server move Hypixel removes (or changes) sidebar objectives this client never had.
     * Vanilla then throws a NullPointerException for each and logs its whole stack (about 40 per move, ~1000 log
     * lines, written while the game waits). Such a packet changes nothing anyway, so it is dropped.
     */
    @Inject(require = 0, method = "handleScoreboardObjective", at = @At("HEAD"), cancellable = true)
    private void fzhud$unknownObjective(net.minecraft.network.play.server.S3BPacketScoreboardObjective packet, CallbackInfo ci) {
        if (!Modules.fixes.enabled || !Modules.fixScoreboard.get() || packet.func_149338_e() == 0) return;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        // the network thread must still hand the packet over: the scoreboard is only read on the game thread
        if (!mc.isCallingFromMinecraftThread() || mc.theWorld == null) return;
        if (mc.theWorld.getScoreboard().getObjective(packet.func_149339_c()) == null) ci.cancel();
    }

    // ---- Overlay cheat detection (anticheat/AntiCheat): only notes what is seen for /fzac rec, never changes or cancels
    // anything. Each handler runs twice (network thread, then main thread): AntiCheat only acts on the main thread.

    @Inject(require = 0, method = "handleEntityMovement", at = @At("HEAD"))
    private void fzhud$acMove(net.minecraft.network.play.server.S14PacketEntity packet, CallbackInfo ci) {
        if (dev.fzkc.fzhud.anticheat.AntiCheat.ACTIVE) dev.fzkc.fzhud.anticheat.AntiCheat.onMove(packet);
    }

    @Inject(require = 0, method = "handleEntityTeleport", at = @At("HEAD"))
    private void fzhud$acTeleport(net.minecraft.network.play.server.S18PacketEntityTeleport packet, CallbackInfo ci) {
        if (dev.fzkc.fzhud.anticheat.AntiCheat.ACTIVE) dev.fzkc.fzhud.anticheat.AntiCheat.onTeleport(packet);
    }

    @Inject(require = 0, method = "handleAnimation", at = @At("HEAD"))
    private void fzhud$acAnimation(net.minecraft.network.play.server.S0BPacketAnimation packet, CallbackInfo ci) {
        if (dev.fzkc.fzhud.anticheat.AntiCheat.ACTIVE) dev.fzkc.fzhud.anticheat.AntiCheat.onAnimation(packet.getEntityID(), packet.getAnimationType());
    }

    @Inject(require = 0, method = "handleEntityStatus", at = @At("HEAD"))
    private void fzhud$acStatus(net.minecraft.network.play.server.S19PacketEntityStatus packet, CallbackInfo ci) {
        if (dev.fzkc.fzhud.anticheat.AntiCheat.ACTIVE) dev.fzkc.fzhud.anticheat.AntiCheat.onStatus(packet);
    }

    /** The world clock: in a Hypixel replay it tells whether playback is paused, jumped or runs at another speed. */
    @Inject(require = 0, method = "handleTimeUpdate", at = @At("HEAD"))
    private void fzhud$acTime(net.minecraft.network.play.server.S03PacketTimeUpdate packet, CallbackInfo ci) {
        dev.fzkc.fzhud.anticheat.AntiCheat.onTime(packet.getTotalWorldTime());
    }
}
