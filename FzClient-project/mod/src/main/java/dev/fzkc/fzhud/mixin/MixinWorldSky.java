package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.feature.CustomSky;
import net.minecraft.entity.Entity;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Custom Sky: the sky, fog (horizon), cloud colours and the star brightness, changed on the way out of World's own
 * methods, so every caller (the sky, the fog, vanilla and OptiFine clouds) gets the same colour. OptiFine does not
 * replace this class. With the module off each hook is one check.
 */
@Mixin(World.class)
public abstract class MixinWorldSky {

    @Inject(require = 0, method = "getSkyColor", at = @At("RETURN"), cancellable = true)
    private void fzhud$sky(Entity entity, float pt, CallbackInfoReturnable<Vec3> cir) {
        Vec3 v = CustomSky.sky((World) (Object) this, cir.getReturnValue(), pt);
        if (v != null) cir.setReturnValue(v);
    }

    @Inject(require = 0, method = "getFogColor", at = @At("RETURN"), cancellable = true)
    private void fzhud$fog(float pt, CallbackInfoReturnable<Vec3> cir) {
        Vec3 v = CustomSky.fog((World) (Object) this, cir.getReturnValue(), pt);
        if (v != null) cir.setReturnValue(v);
    }

    @Inject(require = 0, method = "getCloudColour", at = @At("RETURN"), cancellable = true)
    private void fzhud$cloud(float pt, CallbackInfoReturnable<Vec3> cir) {
        Vec3 v = CustomSky.cloud((World) (Object) this, cir.getReturnValue(), pt);
        if (v != null) cir.setReturnValue(v);
    }

    @Inject(require = 0, method = "getStarBrightness", at = @At("RETURN"), cancellable = true)
    private void fzhud$stars(float pt, CallbackInfoReturnable<Float> cir) {
        float v = CustomSky.stars((World) (Object) this, cir.getReturnValueF());
        if (v >= 0f) cir.setReturnValue(v);
    }
}
