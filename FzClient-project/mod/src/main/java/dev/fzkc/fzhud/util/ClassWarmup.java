package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.launchwrapper.LaunchClassLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Performance "よく使う部品をタイトル画面で先に読み込む". Java loads every class when it is first needed, and with Forge each one
 * goes through all the transformers of all mods: 1 to 10 ms on the game's thread, in the middle of a fight if that is
 * where the first arrow is shot or the first tag is looked up. Here a thread in the background loads them while the
 * title screen is shown: FzClient's own classes and the ones the last session had loaded (a list of names in
 * config/fzclient-classes.txt). Classes are only loaded and checked, not started: nothing of them runs any earlier.
 */
public final class ClassWarmup {
    private ClassWarmup() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-Classes");
    private static final int WAIT_TICKS = 40;
    private static final long SAVE_EVERY_MS = 60_000L;

    private static int waited;
    private static boolean started;
    /** For the dev test. */
    static volatile boolean finished;
    static volatile int loaded;

    /** Every client tick. */
    public static void tick(Minecraft mc) {
        if (started || !Modules.optimize.enabled || !Modules.optWarm.get()) return;
        if (mc.currentScreen == null && mc.theWorld == null) return;   // still starting
        if (++waited < WAIT_TICKS) return;
        started = true;
        final File list = new File(mc.mcDataDir, "config/fzclient-classes.txt");
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    work(list);
                } catch (Throwable e) {
                    LOG.warn("stopped: " + e);
                }
                finished = true;
            }
        }, "FzClient-Classes");
        t.setDaemon(true);
        // (not a low priority: it holds the lock that all loading of classes needs, and the game may wait for it)
        t.start();
    }

    private static void work(File list) throws Exception {
        ClassLoader cl = FzHud.class.getClassLoader();
        if (!(cl instanceof LaunchClassLoader)) return;
        Map<String, Class<?>> have = known((LaunchClassLoader) cl);
        Set<String> names = new LinkedHashSet<String>(own());
        for (String n : read(list)) if (keep(n)) names.add(n);
        long from = System.nanoTime();
        int n = 0;
        for (String name : names) {
            long t = System.nanoTime();
            try {
                Class<?> c = have.get(name);
                if (c == null) {
                    c = Class.forName(name, false, cl);
                    n++;
                }
                // Java also checks the whole code of a class before its first use (several ms for a big one). Asking for
                // the constructors makes it do that now; nothing of the class runs.
                c.getDeclaredConstructors();
            } catch (Throwable e) {
                // of a mod that is gone or changed since the last session
            }
            // a gap after each one that took time: the game gets the class loader at once when it needs it
            if (System.nanoTime() - t > 50_000L) Thread.sleep(Minecraft.getMinecraft().theWorld != null ? 5 : 1);
        }
        loaded = n;
        finished = true;
        LOG.info("loaded {} classes ahead in {} ms", n, (System.nanoTime() - from) / 1_000_000L);
        // the names for the next session; written again when more classes were needed since
        int written = -1;
        while (true) {
            Thread.sleep(written < 0 ? 5_000L : SAVE_EVERY_MS);
            if (have.size() == written) continue;
            written = have.size();
            write(list, have.keySet());
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Class<?>> known(LaunchClassLoader cl) throws Exception {
        Field f = LaunchClassLoader.class.getDeclaredField("cachedClasses");
        f.setAccessible(true);
        return (Map<String, Class<?>>) f.get(cl);
    }

    /** FzClient's own classes, from its jar (nothing in a development folder). */
    private static List<String> own() {
        List<String> l = new ArrayList<String>();
        try {
            java.net.URL at = FzHud.class.getProtectionDomain().getCodeSource().getLocation();
            String s = at.toString();
            if (s.startsWith("jar:")) s = s.substring(4);
            int cut = s.indexOf("!/");
            if (cut >= 0) s = s.substring(0, cut);
            if (!s.endsWith(".jar")) return l;
            ZipInputStream z = new ZipInputStream(new java.io.BufferedInputStream(new java.net.URL(s).openStream(), 65536));
            try {
                for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    String n = e.getName();
                    if (!n.startsWith("dev/fzkc/fzhud/") || !n.endsWith(".class")) continue;
                    if (n.startsWith("dev/fzkc/fzhud/mixin/") || n.startsWith("dev/fzkc/fzhud/boot/")) continue;   // mixins must not be loaded as classes
                    String c = n.substring(0, n.length() - 6).replace('/', '.');
                    if (keep(c)) l.add(c);
                }
            } finally {
                z.close();
            }
        } catch (Exception e) {
            LOG.warn("own classes: " + e);
        }
        return l;
    }

    private static List<String> read(File list) {
        try {
            if (list.isFile() && list.length() < 4_000_000L) return Files.readAllLines(list.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warn("list: " + e);
        }
        return Collections.<String>emptyList();
    }

    private static void write(File list, Set<String> names) {
        List<String> l = new ArrayList<String>();
        for (String n : names) if (keep(n)) l.add(n);
        Collections.sort(l);
        File tmp = new File(list.getPath() + ".tmp");
        try {
            Files.write(tmp.toPath(), l, StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), list.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LOG.warn("list not saved: " + e);
        }
    }

    private static final String[] FROM = {"net.minecraft.", "net.minecraftforge.", "net.optifine.", "com.mojang.", "paulscode.", "dev.fzkc.fzhud."};
    /** What loads classes itself: checked here while the game's thread is in the middle of loading one, both could wait for each other. */
    private static final String[] NOT = {"net.minecraft.launchwrapper.", "net.minecraftforge.fml.common.asm.", "net.minecraftforge.fml.common.patcher.",
            "net.minecraftforge.fml.relauncher.", "net.minecraftforge.fml.repackage.", "net.minecraftforge.classloading."};

    /** Of the game, Forge, OptiFine and FzClient (not of other mods), and nothing that only exists in one session. */
    private static boolean keep(String n) {
        boolean ours = false;
        for (String f : FROM) if (n.startsWith(f)) ours = true;
        for (String f : NOT) if (n.startsWith(f)) return false;
        return ours && n.indexOf('/') < 0 && !n.contains("$$Lambda")
                && !n.startsWith("dev.fzkc.fzhud.mixin.") && !n.startsWith("dev.fzkc.fzhud.boot.")
                && !n.startsWith("dev.fzkc.fzhud.feature.WinKeyHelper")   // a program of its own
                && !n.matches("dev\\..*\\.(\\w*Test|\\w*Bench|PerfScene|PerfProbe|SpikeTrace)(\\$.*)?");   // the dev checks
    }
}
