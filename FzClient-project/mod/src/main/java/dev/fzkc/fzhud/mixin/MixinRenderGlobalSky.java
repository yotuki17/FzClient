package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.feature.CustomSky;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Custom Sky inside the game's sky drawing: our own star field (count / size; built once into the game's star
 * buffer), and the size of the sun and the moon (a scale right after their texture is bound, undone before the
 * stars; all inside the game's own push/pop of the sky matrix).
 */
@Mixin(RenderGlobal.class)
public abstract class MixinRenderGlobalSky {

    @Inject(require = 0, method = "renderStars", at = @At("HEAD"), cancellable = true)
    private void fzhud$stars(WorldRenderer wr, CallbackInfo ci) {
        if (CustomSky.buildStars(wr)) ci.cancel();
    }

    /**
     * The sunrise / sunset glow of the sky. A redirect of the call (not a return hook on WorldProvider: Mixin 0.7
     * makes a broken return-value hook for methods that return an array).
     */
    @Redirect(require = 0, method = "renderSky(FI)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/WorldProvider;calcSunriseSunsetColors(FF)[F"))
    private float[] fzhud$sunset(WorldProvider provider, float angle, float pt) {
        return CustomSky.sunset(provider, provider.calcSunriseSunsetColors(angle, pt));
    }

    @Redirect(require = 0, method = "renderSky(FI)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/TextureManager;bindTexture(Lnet/minecraft/util/ResourceLocation;)V"))
    private void fzhud$bind(TextureManager tm, ResourceLocation loc) {
        tm.bindTexture(loc);
        CustomSky.afterBind(loc);
    }

    @Inject(require = 0, method = "renderSky(FI)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/WorldClient;getStarBrightness(F)F"))
    private void fzhud$undoClient(float pt, int pass, CallbackInfo ci) {
        CustomSky.undoScale();
    }

    @Inject(require = 0, method = "renderSky(FI)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getStarBrightness(F)F"))
    private void fzhud$undoWorld(float pt, int pass, CallbackInfo ci) {
        CustomSky.undoScale();
    }

    /** At the start too, in case an earlier frame never reached the undo point (its matrix was popped anyway). */
    @Inject(require = 0, method = "renderSky(FI)V", at = @At("HEAD"))
    private void fzhud$start(float pt, int pass, CallbackInfo ci) {
        CustomSky.resetScale();
    }
}
