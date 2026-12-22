package dev.fzkc.fzhud.mixin;

import com.mojang.authlib.GameProfile;
import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.layers.LayerCustomHead;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Heads worn as a decoration: the owner is read from the item's data again in every frame. Here the owner that was
 * read is used again for the same data (the very same object: a changed item always brings a new one).
 */
@Mixin(LayerCustomHead.class)
public abstract class MixinLayerCustomHead {
    private static final Map<NBTTagCompound, GameProfile> FZHUD$OWNERS = new IdentityHashMap<NBTTagCompound, GameProfile>();
    private static WeakReference<World> fzhud$world = new WeakReference<World>(null);

    @Redirect(require = 0, method = "doRenderLayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/nbt/NBTUtil;readGameProfileFromNBT(Lnet/minecraft/nbt/NBTTagCompound;)Lcom/mojang/authlib/GameProfile;"))
    private GameProfile fzhud$owner(NBTTagCompound tag) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!Modules.optimize.enabled || !mc.isCallingFromMinecraftThread()) return NBTUtil.readGameProfileFromNBT(tag);
        if (fzhud$world.get() != mc.theWorld || FZHUD$OWNERS.size() > 4000) {
            FZHUD$OWNERS.clear();
            fzhud$world = new WeakReference<World>(mc.theWorld);
        }
        GameProfile p = FZHUD$OWNERS.get(tag);
        if (p == null) {
            p = NBTUtil.readGameProfileFromNBT(tag);
            if (p != null) FZHUD$OWNERS.put(tag, p);
        }
        return p;
    }
}
