package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.feature.ItemCache;
import net.minecraft.client.renderer.entity.RenderItem;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.model.IBakedModel;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optimization "アイテムの描画をキャッシュ": RenderItem.renderModel (one batch of an item model's quads) may be drawn
 * from a kept copy of its vertices instead (see ItemCache). Hooks only the vanilla method, also with OptiFine's version of it.
 */
@Mixin(RenderItem.class)
public abstract class MixinRenderItemCache implements ItemCache.Drawer {

    @Shadow
    protected abstract void renderModel(IBakedModel model, int color, ItemStack stack);

    @Override
    public void fzhud$drawModel(IBakedModel model, int color, ItemStack stack) {
        renderModel(model, color, stack);
    }

    @Inject(require = 0, method = "renderModel(Lnet/minecraft/client/resources/model/IBakedModel;ILnet/minecraft/item/ItemStack;)V", at = @At("HEAD"), cancellable = true)
    private void fzhud$cachedModel(IBakedModel model, int color, ItemStack stack, CallbackInfo ci) {
        if (ItemCache.draw((RenderItem) (Object) this, model, color, stack)) ci.cancel();
    }

    /** While a model is being kept: copy the vertex bytes right before the Tessellator draws them. */
    @Inject(require = 0, method = "renderModel(Lnet/minecraft/client/resources/model/IBakedModel;ILnet/minecraft/item/ItemStack;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Tessellator;draw()V"))
    private void fzhud$keepItemVertices(IBakedModel model, int color, ItemStack stack, CallbackInfo ci) {
        ItemCache.beforeTessellatorDraw();
    }

    /** Resource packs / F3+T: the models (and the atlas) are made again, the old buffers go. */
    @Inject(require = 0, method = "onResourceManagerReload", at = @At("HEAD"))
    private void fzhud$reloadItemCache(IResourceManager manager, CallbackInfo ci) {
        ItemCache.clear();
    }
}
