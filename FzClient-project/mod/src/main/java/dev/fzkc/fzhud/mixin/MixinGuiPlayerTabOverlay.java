package dev.fzkc.fzhud.mixin;

import net.minecraft.client.gui.GuiPlayerTabOverlay;
import net.minecraft.client.network.NetworkPlayerInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Overlay cheat detection: the tags of flagged players after their name in the vanilla tab list too (the FzClient
 * tab list adds them itself, see TabList), and "[WL] note" for players on your Watchlist.
 */
@Mixin(GuiPlayerTabOverlay.class)
public abstract class MixinGuiPlayerTabOverlay {
    @Inject(require = 0, method = "getPlayerName", at = @At("RETURN"), cancellable = true)
    private void fzhud$cheatBadges(NetworkPlayerInfo info, CallbackInfoReturnable<String> cir) {
        if (dev.fzkc.fzhud.anticheat.AntiCheat.inFzTab) return;
        String b = dev.fzkc.fzhud.anticheat.AntiCheat.tabBadges(info);
        if (!b.isEmpty()) cir.setReturnValue(cir.getReturnValue() + " " + b);
        String wl = dev.fzkc.fzhud.feature.Watchlist.tabLabel(info);   // " [WL] note" for players on your Watchlist
        if (!wl.isEmpty()) cir.setReturnValue(cir.getReturnValue() + wl);
    }
}
