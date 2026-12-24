package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.ChunkGrid;
import dev.fzkc.fzhud.util.TerrainGuard;
import net.minecraft.client.renderer.vertex.VertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;

/** Performance "ワールドを移動したときの準備を速くする" (see ChunkGrid), and what TerrainGuard leaves out. */
@Mixin(VertexBuffer.class)
public abstract class MixinVertexBuffer implements TerrainGuard.Buffer {
    @Shadow private int glBufferId;
    @Unique private boolean fzhud$gone, fzhud$empty;

    @Redirect(require = 0, method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/OpenGlHelper;glGenBuffers()I"))
    private int fzhud$name() {
        return ChunkGrid.next();
    }

    @Inject(require = 0, method = "bufferData", at = @At("HEAD"), cancellable = true)
    private void fzhud$write(ByteBuffer data, CallbackInfo ci) {
        if (fzhud$gone) {
            TerrainGuard.late();
            ci.cancel();
        } else {
            fzhud$empty = data.limit() == 0;
        }
    }

    @Override
    public void fzhud$gone() {
        fzhud$gone = true;
    }

    /** Without a buffer of its own (-1) the data has its place in a shared one, and no data has no place. */
    @Override
    public boolean fzhud$nothing() {
        return fzhud$empty && glBufferId < 0;
    }
}
