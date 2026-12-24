package dev.fzkc.fzhud.util;

import org.lwjgl.LWJGLException;
import org.lwjgl.openal.AL;

/**
 * Opens the sound output without a mistake of LWJGL 2.9 that could take the whole game down (all that is left is an
 * hs_err_pid*.log with OpenAL64.dll in it): when the game starts, and every time the resource packs are loaded again.
 * <p>
 * AL.create() writes a list of wishes for OpenAL (44100 Hz, ...), but does not go back to its start, so the address it
 * hands over is the one right behind the list. OpenAL reads on from there in pairs (wish, value) until one begins with
 * a 0. Mostly one comes soon; if the memory ends first, the game is gone.
 */
public final class SoundStart {
    private SoundStart() {}

    /** For the dev test: how often the output was opened here. */
    static volatile int count;

    /**
     * As AL.create(), but without a list (frequency -1; the other two are not used then): nothing to read. The sound is
     * the same, no wish ever arrived.
     */
    public static void open() throws LWJGLException {
        count++;
        AL.create(null, -1, 60, false);
    }
}
