package dev.fzkc.fzhud.mixin;

import net.minecraft.client.renderer.RenderGlobal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Builds the star buffer again (Custom Sky, only when the star settings change). */
@Mixin(RenderGlobal.class)
public interface AccessorRenderGlobal {
    @Invoker("generateStars")
    void fzhud$generateStars();
}
