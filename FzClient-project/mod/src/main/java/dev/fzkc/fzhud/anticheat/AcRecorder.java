package dev.fzkc.fzhud.anticheat;

import net.minecraft.client.Minecraft;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * /fzac rec: writes what the cheat detection sees of the watched players, one line per player and tick, to
 * .minecraft/fzclient-ac/rec-<date>.csv (for tuning the checks with real data). Local file only: positions, look,
 * flags (sprint, sneak, using), held item, swings, hurts and blocks that appeared under the player (how many in
 * that tick and the height of the last: the same blocks Scaffold counts); no chat and nothing else. Stops by itself on a world
 * change or after 10 minutes. At most the 12 nearest watched players are written each tick.
 */
public final class AcRecorder {
    private AcRecorder() {}

    static final int MAX_TICKS = 20 * 60 * 10;
    static final int MAX_PLAYERS = 12;

    private static BufferedWriter out;
    static File file;
    /** Only this player (lower case), null = all watched players. */
    static String only;
    private static int started, rows;

    static boolean on() {
        return out != null;
    }

    /** Starts recording; returns the file, or null when it could not be opened. */
    static File start(Minecraft mc, String name, int tick) {
        stop();
        try {
            File dir = new File(mc.mcDataDir, "fzclient-ac");
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
            File f = new File(dir, "rec-" + stamp + ".csv");
            out = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8), 1 << 16);
            out.write("tick,name,entity,x,y,z,yaw,pitch,updated,pktGround,support,sprint,sneak,using,held,speedMul,swing,hurt,replay,speed,judge,place,placeY\n");
            file = f;
            only = name == null || name.isEmpty() ? null : name.toLowerCase(Locale.ROOT);
            started = tick;
            rows = 0;
            return f;
        } catch (Exception e) {
            out = null;
            return null;
        }
    }

    /** Stops and closes the file; returns it (null when nothing was recording). */
    static File stop() {
        if (out == null) return null;
        try {
            out.close();
        } catch (Exception ignored) {
        }
        out = null;
        return file;
    }

    static boolean wants(Track t) {
        return out != null && (only == null || (t.name != null && t.name.toLowerCase(Locale.ROOT).equals(only)));
    }

    /** True when it ran out of time (the caller tells the user). */
    static boolean expired(int tick) {
        return out != null && tick - started > MAX_TICKS;
    }

    static void row(Track t, Sample s, boolean swing, boolean hurt, boolean replay, String speed, boolean judge, int place, int placeY) {
        if (out == null) return;
        try {
            StringBuilder b = new StringBuilder(160);
            b.append(s.tick).append(',').append(t.name == null ? "?" : t.name).append(',').append(t.entityId).append(',')
                    .append(r3(s.x)).append(',').append(r3(s.y)).append(',').append(r3(s.z)).append(',')
                    .append(Math.round(s.yaw * 10) / 10.0).append(',').append(Math.round(s.pitch * 10) / 10.0).append(',')
                    .append(b(s.updated)).append(',').append(b(s.pktGround)).append(',').append(b(s.support)).append(',')
                    .append(b(s.sprint)).append(',').append(b(s.sneak)).append(',').append(b(s.using)).append(',')
                    .append(s.held).append(',').append(s.speedMul).append(',').append(b(swing)).append(',').append(b(hurt)).append(',')
                    .append(b(replay)).append(',').append(speed).append(',').append(b(judge)).append(',')
                    .append(place).append(',').append(place > 0 ? String.valueOf(placeY) : "").append('\n');
            out.write(b.toString());
            if (++rows % 2000 == 0) out.flush();
        } catch (Exception e) {
            stop();
        }
    }

    private static String b(boolean v) {
        return v ? "1" : "0";
    }

    private static double r3(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
