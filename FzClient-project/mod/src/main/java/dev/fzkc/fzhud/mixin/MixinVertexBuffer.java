package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.ChunkGrid;
import net.minecraft.client.renderer.vertex.VertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Performance "ワールドを移動したときの準備を速くする" (see ChunkGrid). */
@Mixin(VertexBuffer.class)
public abstract class MixinVertexBuffer {
    @Redirect(require = 0, method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/OpenGlHelper;glGenBuffers()I"))
    private int fzhud$name() {
        return ChunkGrid.next();
    }
}
