package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.TerrainGuard;
import net.minecraft.client.renderer.VboRenderList;
import net.minecraft.client.renderer.vertex.VertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * The loop that draws every piece of terrain in view: one without anything to draw is left out (see TerrainGuard).
 * Asked here and not inside VertexBuffer.drawArrays, where an inject makes an object for each of the thousands of calls
 * per frame (and only sometimes the JIT compiler can leave it out). Priority 500: another mod that puts something of its
 * own at the same place wins.
 */
@Mixin(value = VboRenderList.class, priority = 500)
public abstract class MixinVboRenderList {

    @Redirect(require = 0, method = "renderChunkLayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/vertex/VertexBuffer;drawArrays(I)V"))
    private void fzhud$draw(VertexBuffer b, int mode) {
        if (b instanceof TerrainGuard.Buffer && ((TerrainGuard.Buffer) b).fzhud$nothing()) TerrainGuard.empty();
        else b.drawArrays(mode);
    }
}
