package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.ChunkGrid;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.IRenderChunkFactory;
import net.minecraft.util.EnumWorldBlockLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Performance "ワールドを移動したときの準備を速くする" (see ChunkGrid): the names of all buffers at once. */
@Mixin(ViewFrustum.class)
public abstract class MixinViewFrustum {
    @Shadow protected int countChunksY;
    @Shadow protected int countChunksX;
    @Shadow protected int countChunksZ;

    @Inject(require = 0, method = "createRenderChunks", at = @At("HEAD"))
    private void fzhud$namesAtOnce(IRenderChunkFactory factory, CallbackInfo ci) {
        ChunkGrid.begin(countChunksX * countChunksY * countChunksZ * EnumWorldBlockLayer.values().length);
    }

    @Inject(require = 0, method = "createRenderChunks", at = @At("RETURN"))
    private void fzhud$namesDone(IRenderChunkFactory factory, CallbackInfo ci) {
        ChunkGrid.end();
    }
}
