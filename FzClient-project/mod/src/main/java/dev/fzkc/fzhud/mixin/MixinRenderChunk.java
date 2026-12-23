package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.ChunkGrid;
import net.minecraft.client.renderer.chunk.RenderChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.FloatBuffer;

/**
 * Performance "ワールドを移動したときの準備を速くする" (see ChunkGrid). The matrix is also asked for whenever a chunk
 * object moves to another place, a whole row of them each time you walk into the next chunk.
 */
@Mixin(RenderChunk.class)
public abstract class MixinRenderChunk {
    @Shadow @Final private FloatBuffer modelviewMatrix;

    @Inject(require = 0, method = "initModelviewMatrix", at = @At("HEAD"), cancellable = true)
    private void fzhud$knownMatrix(CallbackInfo ci) {
        if (ChunkGrid.fill(modelviewMatrix)) ci.cancel();
    }

    @Inject(require = 0, method = "initModelviewMatrix", at = @At("RETURN"))
    private void fzhud$firstMatrix(CallbackInfo ci) {
        ChunkGrid.learn(modelviewMatrix);
    }
}
