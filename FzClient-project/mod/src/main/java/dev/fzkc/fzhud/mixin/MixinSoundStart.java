package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.SoundStart;
import org.lwjgl.LWJGLException;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import paulscode.sound.libraries.LibraryLWJGLOpenAL;

/**
 * Where the game's sound library opens the sound output (see SoundStart). LWJGL itself cannot be changed by a mixin.
 * Priority 500: another mod that puts something of its own at the same place wins.
 */
@Mixin(value = LibraryLWJGLOpenAL.class, priority = 500, remap = false)
public abstract class MixinSoundStart {

    @Redirect(require = 0, method = "init", at = @At(value = "INVOKE", target = "Lorg/lwjgl/openal/AL;create()V"))
    private void fzhud$open() throws LWJGLException {
        SoundStart.open();
    }
}
