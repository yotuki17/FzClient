package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.LightCheck;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.BlockPos;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IWorldAccess;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Set;

/** The light checks of the client's world, the short way ({@link LightCheck}). */
@Mixin(World.class)
public abstract class MixinWorldLight implements LightCheck.Access {
    @Shadow protected Set<ChunkCoordIntPair> activeChunkSet;
    @Shadow protected List<IWorldAccess> worldAccesses;
    @Shadow @Final public List<EntityPlayer> playerEntities;

    @Shadow protected abstract int getRenderDistanceChunks();
    @Shadow private int getRawLight(BlockPos pos, EnumSkyBlock lightType) { throw new AssertionError(); }

    @Override
    public int fzhud$raw(BlockPos pos, EnumSkyBlock type) {
        return getRawLight(pos, type);
    }

    @Override
    public List<IWorldAccess> fzhud$listeners() {
        return worldAccesses;
    }

    @Inject(require = 0, method = "checkLightFor", at = @At("HEAD"), cancellable = true)
    private void fzhud$check(EnumSkyBlock type, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        World w = (World) (Object) this;
        if (LightCheck.on(w) && LightCheck.can(pos)) cir.setReturnValue(LightCheck.check(w, type, pos));
    }

    /** The loop over all players that collects the chunks near them: 0 = the set is filled already. */
    @Redirect(require = 0, method = "setActivePlayerChunksAndCheckLight", at = @At(value = "INVOKE", target = "Ljava/util/List;size()I", ordinal = 0))
    private int fzhud$players(List<EntityPlayer> players) {
        World w = (World) (Object) this;
        if (players == playerEntities && LightCheck.activeChunks(w, players, getRenderDistanceChunks(), activeChunkSet)) return 0;
        return players.size();
    }
}
