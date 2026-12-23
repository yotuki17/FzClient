package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.LightCheck;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The light work of a chunk of the client's world, the short way ({@link LightCheck}). */
@Mixin(Chunk.class)
public abstract class MixinChunkLight {
    @Shadow private int queuedLightChecks;
    @Shadow private int heightMapMinimum;
    @Shadow private boolean isModified;
    @Shadow @Final private World worldObj;
    @Shadow @Final private int[] heightMap;
    @Shadow @Final private int[] precipitationHeightMap;

    @Inject(require = 0, method = "enqueueRelightChecks", at = @At("HEAD"), cancellable = true)
    private void fzhud$recheck(CallbackInfo ci) {
        if (queuedLightChecks >= 4096) {
            ci.cancel();   // this chunk is through (the game's method would also return at once)
            return;
        }
        Chunk c = (Chunk) (Object) this;
        if (!LightCheck.canRecheck(worldObj, c)) return;
        queuedLightChecks = LightCheck.recheck(worldObj, c, queuedLightChecks);
        ci.cancel();
    }

    @Inject(require = 0, method = "generateSkylightMap", at = @At("HEAD"), cancellable = true)
    private void fzhud$sky(CallbackInfo ci) {
        fzhud$heights(!worldObj.provider.getHasNoSky(), ci);
    }

    @Inject(require = 0, method = "generateHeightMap", at = @At("HEAD"), cancellable = true)
    private void fzhud$heightMap(CallbackInfo ci) {
        fzhud$heights(false, ci);
    }

    private void fzhud$heights(boolean sky, CallbackInfo ci) {
        Chunk c = (Chunk) (Object) this;
        if (!LightCheck.canHeights(worldObj, c)) return;
        heightMapMinimum = LightCheck.heights(worldObj, c, heightMap, precipitationHeightMap, sky);
        isModified = true;
        ci.cancel();
    }
}
