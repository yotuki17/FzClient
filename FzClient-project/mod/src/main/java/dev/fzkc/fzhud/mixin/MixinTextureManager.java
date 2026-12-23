package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.BigPictures;
import dev.fzkc.fzhud.util.HitchWatch;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

/** For the stutter log (see HitchWatch): which pictures were loaded in a slow frame. And the list of all, for BigPictures. */
@Mixin(TextureManager.class)
public abstract class MixinTextureManager implements BigPictures.Textures {
    @Shadow @Final private Map<ResourceLocation, ITextureObject> mapTextureObjects;

    @Override
    public Map<ResourceLocation, ITextureObject> fzhud$pictures() { return mapTextureObjects; }

    @Inject(require = 0, method = "loadTexture", at = @At("HEAD"))
    private void fzhud$loading(ResourceLocation at, ITextureObject texture, CallbackInfoReturnable<Boolean> cir) {
        HitchWatch.pictureStart();
    }

    @Inject(require = 0, method = "loadTexture", at = @At("RETURN"))
    private void fzhud$loaded(ResourceLocation at, ITextureObject texture, CallbackInfoReturnable<Boolean> cir) {
        HitchWatch.pictureEnd(at);
    }
}
