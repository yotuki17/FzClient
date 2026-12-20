package dev.fzkc.fzhud.mixin;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/** The sprites the atlas animates (ItemCache never caches a model showing one of them). */
@Mixin(TextureMap.class)
public interface AccessorTextureMap {
    @Accessor("listAnimatedSprites")
    List<TextureAtlasSprite> fzhud$animatedSprites();
}
