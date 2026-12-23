package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.util.SoundQueue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import paulscode.sound.CommandObject;
import paulscode.sound.SoundSystem;
import paulscode.sound.SoundSystemConfig;

import java.util.List;

/** The game's own subclass of the sound library: orders without waiting for the library's lock ({@link SoundQueue}). */
@Mixin(targets = "net.minecraft.client.audio.SoundManager$SoundSystemStarterThread")
public abstract class MixinSoundSystem extends SoundSystem {

    /** No initial value here: the library's constructor already gives orders, before one would be set. */
    @Unique
    private volatile SoundQueue fzhud$queue;

    @Unique
    private SoundQueue fzhud$queue() {
        SoundQueue q = fzhud$queue;
        if (q == null) {
            synchronized (SoundQueue.class) {
                q = fzhud$queue;
                if (q == null) fzhud$queue = q = new SoundQueue();
            }
        }
        return q;
    }

    /** The library's method of this name: an order of the game, or null = the sound thread asks to do what is waiting. */
    @Override
    public boolean CommandQueue(CommandObject order) {
        SoundQueue q = fzhud$queue();
        if (order != null) {
            if (q.direct()) return super.CommandQueue(order);
            if (commandQueue == null) return false;   // shut down
            q.add(order);
            return true;
        }
        List<CommandObject> orders = q.begin(soundLibrary);
        try {
            synchronized (SoundSystemConfig.THREAD_SYNC) {
                for (CommandObject o : orders) {
                    super.CommandQueue(o);
                    // the library plays only after all other orders it has: do it here, or a "stop" that came after
                    // the "play" (both waiting for a file) would be done before it and the sound be heard anyway
                    if (o.Command == CommandObject.PLAY) super.CommandQueue(null);
                }
                boolean more = super.CommandQueue(null);
                for (CommandObject o : orders) if (o.Command == CommandObject.STOP) SoundQueue.stopped(soundLibrary, o.stringArgs[0]);
                return more;
            }
        } finally {
            q.end(orders);
        }
    }

    @Inject(require = 0, method = "playing", at = @At("HEAD"), cancellable = true, remap = false)
    private void fzhud$noWait(String source, CallbackInfoReturnable<Boolean> cir) {
        if (fzhud$queue().assumePlaying(source)) cir.setReturnValue(true);
    }
}
