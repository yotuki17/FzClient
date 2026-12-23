package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.EntityNames;
import net.minecraft.entity.item.EntityArmorStand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** An armor stand remembers the text of its name ({@link EntityNames}). */
@Mixin(EntityArmorStand.class)
public abstract class MixinEntityArmorStand implements EntityNames.Holder {
    @Unique private EntityNames.Name fzhud$lastName;

    @Override
    public EntityNames.Name fzhud$name() {
        return fzhud$lastName;
    }

    @Override
    public void fzhud$name(EntityNames.Name n) {
        fzhud$lastName = n;
    }
}
