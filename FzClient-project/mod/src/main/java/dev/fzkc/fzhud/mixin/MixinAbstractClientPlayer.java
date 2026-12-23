package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.cosmetic.Cosmetics;
import dev.fzkc.fzhud.cosmetic.Equip;
import dev.fzkc.fzhud.util.EntityNames;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** FzClient capes: the vanilla cape layer draws whatever this returns, so a picked cosmetic cape shows up there. */
@Mixin(AbstractClientPlayer.class)
public abstract class MixinAbstractClientPlayer implements EntityNames.Holder {
    /** The text above this player's head ({@link EntityNames}). */
    @Unique private EntityNames.Name fzhud$lastName;

    @Override
    public EntityNames.Name fzhud$name() {
        return fzhud$lastName;
    }

    @Override
    public void fzhud$name(EntityNames.Name n) {
        fzhud$lastName = n;
    }

    @Inject(require = 0, method = "getLocationCape", at = @At("HEAD"), cancellable = true)
    private void fzhud$cosmeticCape(CallbackInfoReturnable<ResourceLocation> cir) {
        try {
            AbstractClientPlayer self = (AbstractClientPlayer) (Object) this;
            if (Cosmetics.invisible(self)) {
                cir.setReturnValue(null);   // no cape at all on an invisible player (any cape, not just ours)
                return;
            }
            Equip e = Cosmetics.of(self);
            if (e == null || e.cape.isEmpty()) return;   // the normal cape
            ResourceLocation rl = Cosmetics.capeTexture(e.cape);
            if (rl != null || Cosmetics.capeComing(e.cape)) cir.setReturnValue(rl);
        } catch (Throwable ignored) {
            // never break player rendering
        }
    }
}
