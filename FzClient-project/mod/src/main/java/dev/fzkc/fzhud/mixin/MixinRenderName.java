package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.EntityNames;
import net.minecraft.client.renderer.entity.RendererLivingEntity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.IChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * The text above an entity without its hover text, which nobody sees but which costs more than the drawing
 * ({@link EntityNames}). Priority 500: another mod that puts a name of its own there at the same place wins.
 */
@Mixin(value = RendererLivingEntity.class, priority = 500)
public abstract class MixinRenderName {

    @Redirect(require = 0, method = "renderName(Lnet/minecraft/entity/EntityLivingBase;DDD)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/EntityLivingBase;getDisplayName()Lnet/minecraft/util/IChatComponent;"))
    private IChatComponent fzhud$plainName(EntityLivingBase entity) {
        return EntityNames.of(entity);
    }
}
