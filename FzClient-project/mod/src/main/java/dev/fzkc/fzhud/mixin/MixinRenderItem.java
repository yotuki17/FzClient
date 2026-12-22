package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.feature.ItemFilter;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.entity.RenderItem;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.model.IBakedModel;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optimization "エンチャントの光沢を描かない": the glint is the item drawn twice more with a moving texture.
 * And items in the world without changing the filter of the block texture twice for each of them (see ItemFilter).
 */
@Mixin(RenderItem.class)
public abstract class MixinRenderItem {

    private static final String FZHUD$TRANSFORM = "renderItemModelTransform(Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/resources/model/IBakedModel;Lnet/minecraft/client/renderer/block/model/ItemCameraTransforms$TransformType;)V";

    @Inject(require = 0, method = "renderEffect", at = @At("HEAD"), cancellable = true)
    private void fzhud$noGlint(IBakedModel model, CallbackInfo ci) {
        if (Modules.optimize.enabled && Modules.optNoGlint.get()) ci.cancel();
    }

    /** Built-in models (chests, heads, banners) use their own textures, enchanted items a glint texture (maybe a resource pack's own): the normal way. */
    @Redirect(require = 0, method = FZHUD$TRANSFORM, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/ITextureObject;setBlurMipmap(ZZ)V"))
    private void fzhud$itemFilter(ITextureObject atlas, boolean blur, boolean mipmap, ItemStack stack, IBakedModel model, ItemCameraTransforms.TransformType type) {
        if (blur || mipmap || model.isBuiltInRenderer() || stack != null && stack.hasEffect() || !ItemFilter.begin(atlas)) atlas.setBlurMipmap(blur, mipmap);
    }

    @Redirect(require = 0, method = FZHUD$TRANSFORM, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/ITextureObject;restoreLastBlurMipmap()V"))
    private void fzhud$itemFilterBack(ITextureObject atlas) {
        if (!ItemFilter.end()) atlas.restoreLastBlurMipmap();
    }

    @Inject(require = 0, method = "onResourceManagerReload", at = @At("HEAD"))
    private void fzhud$reloadItemFilter(IResourceManager manager, CallbackInfo ci) {
        ItemFilter.reload();
    }
}
