package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.ItemCacheTest;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Dev check only (-Dfzclient.uitest=itemcache, see FzMixinPlugin): holds Minecraft's clock still while one frame is
 * drawn several times, so the enchantment glint is in the same place in every picture.
 */
@Mixin(Minecraft.class)
public abstract class MixinTestClock {

    @Inject(require = 0, method = "getSystemTime", at = @At("HEAD"), cancellable = true)
    private static void fzhud$frozenClock(CallbackInfoReturnable<Long> cir) {
        long t = ItemCacheTest.frozenTime;
        if (t != Long.MIN_VALUE) cir.setReturnValue(t);
    }
}
