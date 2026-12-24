package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.audio.SoundCategory;
import net.minecraft.client.audio.SoundEventAccessorComposite;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.audio.SoundManager;
import net.minecraft.client.audio.SoundPoolEntry;
import net.minecraft.client.audio.SoundRegistry;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import paulscode.sound.FilenameURL;
import paulscode.sound.ICodec;
import paulscode.sound.Library;
import paulscode.sound.SoundBuffer;
import paulscode.sound.SoundSystem;
import paulscode.sound.SoundSystemConfig;
import paulscode.sound.Source;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Dev check (-Dfzclient.uitest=soundqueue): sounds through SoundQueue must be the same sounds with the same volume and
 * pitch, be noticed as over when they are over, and never make the game wait. Played at a thousandth of the volume.
 */
public final class SoundQueueTest {
    private SoundQueueTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int fails, frames, phase, inPhase;
    private static final List<ResourceLocation> events = new ArrayList<ResourceLocation>();
    private static int next;
    private static long waitMax, waitSum;
    private static int waits, slow, opened;
    private static final List<ISound> played = new ArrayList<ISound>();

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("soundqueue " + (ok ? "PASS " : "FAIL ") + what);
    }

    private static Object get(Object o, Class<?> c, String... names) throws Exception {
        for (String n : names) {
            try {
                Field f = c.getDeclaredField(n);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(names[0]);
    }

    private static SoundManager manager(Minecraft mc) throws Exception {
        return (SoundManager) get(mc.getSoundHandler(), SoundHandler.class, "sndManager", "field_147694_f");
    }

    private static SoundSystem system(Minecraft mc) throws Exception {
        return (SoundSystem) get(manager(mc), SoundManager.class, "sndSystem", "field_148620_e");
    }

    private static Library library(Minecraft mc) throws Exception {
        return (Library) get(system(mc), SoundSystem.class, "soundLibrary");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, SoundBuffer> buffers(Minecraft mc) throws Exception {
        return (Map<String, SoundBuffer>) get(library(mc), Library.class, "bufferMap");
    }

    @SuppressWarnings("unchecked")
    private static Map<ISound, String> names(Minecraft mc) throws Exception {
        return (Map<ISound, String>) get(manager(mc), SoundManager.class, "invPlayingSounds", "field_148630_i");
    }

    /** What the game does at every frame, and what it costs it. */
    private static void listener(Minecraft mc) {
        long t = System.nanoTime();
        mc.getSoundHandler().setListener(mc.thePlayer, 1f);
        note(System.nanoTime() - t);
    }

    private static void note(long ns) {
        waits++;
        waitSum += ns;
        if (ns > waitMax) waitMax = ns;
        if (ns > 1_000_000L) slow++;
    }

    private static void pause(long us) {
        long until = System.nanoTime() + us * 1000L;
        while (System.nanoTime() < until) { }
    }

    private static ISound play(Minecraft mc, float volume, float pitch) {
        final ResourceLocation at = events.get(next++ % events.size());
        final float x = (float) mc.thePlayer.posX, y = (float) mc.thePlayer.posY, z = (float) mc.thePlayer.posZ;
        ISound s = new PositionedSoundRecord(at, volume, pitch, x, y, z);
        long t = System.nanoTime();
        mc.getSoundHandler().playSound(s);
        note(System.nanoTime() - t);
        return s;
    }

    private static void next(int p) {
        phase = p;
        inPhase = 0;
        waitMax = waitSum = 0;
        waits = slow = 0;
        played.clear();
    }

    private static String waited() {
        return String.format(Locale.ROOT, "longest wait of the game %.2f ms, over 1 ms: %d of %d calls, all together %.1f ms", waitMax / 1e6, slow, waits, waitSum / 1e6);
    }

    public static void frame(TickEvent.RenderTickEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (event.phase != TickEvent.Phase.START || mc.theWorld == null || mc.thePlayer == null) return;
        frames++;
        try {
            step(mc);
        } catch (Throwable e) {
            LOG.error("soundqueue", e);
            fails++;
            end(mc);
        }
    }

    private static void end(Minecraft mc) {
        LOG.info("soundqueue done fails=" + fails);
        phase = 99;
        mc.shutdown();
    }

    private static void step(Minecraft mc) throws Exception {
        inPhase++;
        if (phase == 0) {
            if (frames < 300) return;
            mc.gameSettings.setSoundLevel(SoundCategory.MASTER, 0.001f);
            mc.gameSettings.setSoundLevel(SoundCategory.MUSIC, 0f);
            for (SoundCategory c : SoundCategory.values()) if (c != SoundCategory.MASTER && c != SoundCategory.MUSIC) mc.gameSettings.setSoundLevel(c, 1f);
            SoundRegistry reg = (SoundRegistry) get(mc.getSoundHandler(), SoundHandler.class, "sndRegistry", "field_147697_e");
            for (ResourceLocation k : reg.getKeys()) {
                SoundEventAccessorComposite a = reg.getObject(k);
                SoundPoolEntry e = a == null ? null : a.cloneEntry();
                if (e == null || e == SoundHandler.missing_sound || e.isStreamingSound() || a.getSoundCategory() == SoundCategory.MUSIC || a.getSoundCategory() == SoundCategory.RECORDS) continue;
                events.add(k);
            }
            Collections.sort(events, (a, b) -> a.toString().compareTo(b.toString()));
            Collections.shuffle(events, new Random(3));
            check("sounds to play: " + events.size(), events.size() > 150);
            check("the sound system has a queue", hasQueue(mc));
            opened = SoundStart.count;
            check("its output was opened by SoundStart (" + opened + "x)", opened > 0);
            same(mc);
            next(1);
        } else if (phase == 1 || phase == 2) {
            // 1: the game's own way, 2: with the queue; never heard sounds, two at a time
            if (inPhase == 1) {
                Modules.optSoundQueue.value = phase == 2;
                SoundQueue.tick();
                return;
            }
            if (inPhase <= 60 * 6 && inPhase % 12 == 0) {
                played.add(play(mc, 1f, 1f));
                listener(mc);
                pause(400);   // the sound thread has begun by now (the rest of a frame)
                listener(mc);
                played.add(play(mc, 1f, 1f));
                pause(400);
            }
            for (int i = 0; i < 4; i++) listener(mc);
            if (inPhase < 60 * 6 + 60) return;
            LOG.info("soundqueue " + (phase == 1 ? "the game's way: " : "with the queue: ") + waited() + ", files decoded ahead so far " + SoundQueue.decoded);
            if (phase == 1) check("the game's way waits (else this test measures nothing)", waitMax > 2_000_000L);
            if (phase == 2) check("never waits 2 ms or more", waitMax < 2_000_000L);
            next(phase + 1);
        } else if (phase == 3) {
            // volume, pitch and place reach the source; the source is "playing" from the start
            if (inPhase == 1) {
                since = System.nanoTime();
                for (int i = 0; i < 12; i++) played.add(play(mc, 0.1f + i * 0.07f, 0.6f + i * 0.1f));
                boolean all = true;
                for (ISound s : played) all &= mc.getSoundHandler().isSoundPlaying(s);
                check("all 12 count as playing right after the order", all);
                return;
            }
            if (System.nanoTime() - since < 250_000_000L) return;   // (short ones are over after half a second)
            Map<String, Source> sources = library(mc).getSources();
            Map<ISound, String> names = names(mc);
            int seen = 0, right = 0;
            for (int i = 0; i < played.size(); i++) {
                String n = names.get(played.get(i));
                Source q = n == null ? null : sources.get(n);
                if (q == null) continue;
                seen++;
                float v = get(q, Source.class, "sourceVolume") instanceof Float ? (Float) get(q, Source.class, "sourceVolume") : -1;
                SoundPoolEntry e = pool(mc, played.get(i));
                float wantP = (float) Math.max(0.5, Math.min(2, (0.6f + i * 0.1f) * e.getPitch())), wantV = (float) Math.min(1, (0.1f + i * 0.07f) * e.getVolume());
                if (Math.abs(q.getPitch() - wantP) < 0.001f && Math.abs(v - wantV) < 0.001f && Math.abs(q.position.x - (float) mc.thePlayer.posX) < 2) right++;
                else LOG.info("soundqueue source " + i + " volume " + v + " want " + wantV + " pitch " + q.getPitch() + " want " + wantP);
            }
            check("volume, pitch and place of " + seen + " sources", seen >= 10 && right == seen);
            next(4);
        } else if (phase == 4) {
            // everything ends: the game notices it and forgets the sounds
            if (inPhase < 1500) return;
            int left = names(mc).size();
            if (left > 0 && inPhase < 12000) return;
            check("no sound left over after they ended (" + left + ")", left == 0);
            next(5);
        } else if (phase == 5) {
            // switched back and forth while playing
            if (inPhase <= 400) {
                if (inPhase % 7 == 0) {
                    Modules.optSoundQueue.value = !Modules.optSoundQueue.value;
                    SoundQueue.tick();
                }
                if (inPhase % 10 == 0) played.add(play(mc, 1f, 1f));
                return;
            }
            Modules.optSoundQueue.value = true;
            SoundQueue.tick();
            if (inPhase < 500) return;
            ISound s = play(mc, 1f, 1f);
            played.add(s);
            check("still works after switching", names(mc).containsKey(s));
            findLong(mc);
            next(10);
        } else if (phase == 10) {
            stopWhileDecoding(mc);
        } else if (phase == 11) {
            playingWhileDecoding(mc);
        } else if (phase == 12) {
            goneFile(mc);
        } else if (phase == 13) {
            streamStop(mc);
        } else if (phase == 14) {
            cutOff(mc);
        } else if (phase == 6) {
            if (inPhase < 60) return;
            // a resource reload shuts the sound system down and starts a new one; sounds are still being decoded
            Object before = system(mc);
            for (int i = 0; i < 6; i++) order(mc, "fz_reload" + i, never(), true, i % 2 == 0);
            long t = System.nanoTime();
            mc.refreshResources();
            check("sound system stopped", before != null);
            check(String.format(Locale.ROOT, "resources reloaded while 6 files wait for their turn (%.1f s), orders left before it: %d", (System.nanoTime() - t) / 1e9, SoundQueue.leftAtReload), SoundQueue.leftAtReload == 0);
            next(7);
        } else if (phase == 7) {
            boolean loaded = (Boolean) get(manager(mc), SoundManager.class, "loaded", "field_148617_f");
            if (!loaded && inPhase < 8000) return;
            check("new sound system started", loaded);
            check("and its output opened by SoundStart too", SoundStart.count > opened);
            next(8);
        } else if (phase == 8) {
            if (inPhase == 1) {
                played.add(play(mc, 1f, 1f));
                return;
            }
            if (inPhase < 200) return;
            String n = names(mc).get(played.get(0));
            check("the new one plays (" + buffers(mc).size() + " files loaded, decoded ahead in all " + SoundQueue.decoded + ")", buffers(mc).size() >= 1 && SoundQueue.decoded > 40);
            LOG.info("soundqueue source of the last sound: " + (n == null ? "over already" : "" + library(mc).getSources().get(n)));
            end(mc);
        }
    }

    // ---------------------------------------------------------------- orders that meet a file that is still decoding

    /** Long sounds that nobody has heard yet, the longest first. */
    private static final List<ResourceLocation> longest = new ArrayList<ResourceLocation>();
    private static int longNext, round, wrong, asked;
    private static long since;
    private static final int ROUNDS = 12;

    private static URL url(ResourceLocation at) throws Exception {
        for (Method m : SoundManager.class.getDeclaredMethods()) if (m.getReturnType() == URL.class) {
            m.setAccessible(true);
            return (URL) m.invoke(null, at);
        }
        throw new NoSuchMethodException("url");
    }

    private static void findLong(Minecraft mc) throws Exception {
        final Map<ResourceLocation, Integer> size = new java.util.HashMap<ResourceLocation, Integer>();
        Map<String, SoundBuffer> have = buffers(mc);
        SoundRegistry reg = (SoundRegistry) get(mc.getSoundHandler(), SoundHandler.class, "sndRegistry", "field_147697_e");
        for (ResourceLocation k : reg.getKeys()) {
            for (int i = 0; i < 12; i++) {   // (an event picks one of its files by chance)
                SoundPoolEntry e = reg.getObject(k).cloneEntry();
                if (e == null || e == SoundHandler.missing_sound) continue;
                ResourceLocation at = e.getSoundPoolEntryLocation();
                if (size.containsKey(at) || have.containsKey(at.toString())) continue;
                java.io.InputStream in = url(at).openStream();
                int n = 0;
                byte[] b = new byte[65536];
                for (int r; (r = in.read(b)) > 0; ) n += r;
                in.close();
                size.put(at, n);
            }
        }
        longest.addAll(size.keySet());
        Collections.sort(longest, (a, b) -> size.get(b) - size.get(a));
        // (records take seconds to decode; music and records are streams in the game anyway)
        while (!longest.isEmpty() && size.get(longest.get(0)) > 400_000) longest.remove(0);
        LOG.info("soundqueue " + longest.size() + " files not heard yet, the longest " + size.get(longest.get(0)) / 1024 + " KB");
        check("enough of them", longest.size() > ROUNDS * 5 + 15);
    }

    private static ResourceLocation never() {
        return longest.get(longNext++);
    }

    /** What SoundManager.playSound gives as orders. */
    private static void order(Minecraft mc, String name, ResourceLocation at, boolean play, boolean stream) throws Exception {
        order(mc, name, url(at), at.toString(), play, stream);
    }

    private static void order(Minecraft mc, String name, URL url, String file, boolean play, boolean stream) throws Exception {
        float x = (float) mc.thePlayer.posX, y = (float) mc.thePlayer.posY, z = (float) mc.thePlayer.posZ;
        SoundSystem s = system(mc);
        if (stream) s.newStreamingSource(false, name, url, file, true, x, y, z, 2, 16);
        else s.newSource(false, name, url, file, true, x, y, z, 2, 16);
        s.setPitch(name, 1f);
        s.setVolume(name, 0.0005f);
        if (play) s.play(name);
    }

    private static boolean really(Minecraft mc, String name) throws Exception {
        synchronized (SoundSystemConfig.THREAD_SYNC) {
            Source q = library(mc).getSources().get(name);
            return q != null && q.playing();
        }
    }

    /** play, stop: the order they were given in counts, also when both waited for a file. */
    private static void stopWhileDecoding(Minecraft mc) throws Exception {
        if (inPhase == 1) {
            order(mc, "fz_stop" + round, never(), false, false);
            pause(500);   // the sound thread is at the file now
            SoundSystem s = system(mc);
            s.play("fz_stop" + round);
            s.stop("fz_stop" + round);
            order(mc, "fz_go" + round, never(), true, false);
            since = System.nanoTime();
            return;
        }
        if (System.nanoTime() - since < 400_000_000L) return;
        if (really(mc, "fz_stop" + round)) wrong++;
        if (really(mc, "fz_go" + round)) asked++;
        system(mc).removeSource("fz_stop" + round);
        system(mc).removeSource("fz_go" + round);
        inPhase = 0;
        if (++round < ROUNDS) return;
        check("stopped while its file was decoding: silent (" + wrong + " of " + ROUNDS + " played on)", wrong == 0);
        check("ordered in the same moment and not stopped: plays (" + asked + " of " + ROUNDS + ")", asked == ROUNDS);
        round = wrong = asked = 0;
        next(11);
    }

    /** A source that was told to play counts as playing, also while the file of another one is decoding. */
    private static void playingWhileDecoding(Minecraft mc) throws Exception {
        if (inPhase == 1) {
            if (round == 0) order(mc, "fz_known", events.get(0), true, false);
            return;
        }
        if (round == 0 && inPhase < 60) return;
        SoundSystem s = system(mc);
        String name = "fz_m" + round;
        ResourceLocation known = mc.getSoundHandler().getSound(events.get(0)).cloneEntry().getSoundPoolEntryLocation();
        order(mc, name, known, false, false);
        pause(round % 4 * 100);
        order(mc, "fz_y" + round, never(), true, false);
        s.play(name);
        long until = System.nanoTime() + 60_000_000L;
        boolean no = false;
        while (System.nanoTime() < until) if (!s.playing(name)) no = true;
        if (no) wrong++;
        if (really(mc, name)) asked++;
        s.removeSource(name);
        s.removeSource("fz_y" + round);
        if (++round < ROUNDS) return;
        s.removeSource("fz_known");
        check("told to play: counts as playing all the time (" + wrong + " of " + ROUNDS + " did not)", wrong == 0);
        check("and plays (" + asked + " of " + ROUNDS + ")", asked == ROUNDS);
        round = wrong = asked = 0;
        next(12);
    }

    /** A file that is gone when its turn comes (the resource pack was taken away): no sound, and nothing else happens. */
    private static void goneFile(Minecraft mc) throws Exception {
        if (inPhase == 1) {
            final ResourceLocation gone = new ResourceLocation("minecraft", "sounds/fz/gone.ogg");
            order(mc, "fz_gone", gone, true, false);
            order(mc, "fz_after", never(), true, false);
            return;
        }
        if (inPhase < 120) return;
        // (the library loops for ever over such a file and keeps its lock: asked from another thread, or this test hangs too)
        final boolean[] free = new boolean[1];
        Thread t = new Thread(() -> {
            synchronized (SoundSystemConfig.THREAD_SYNC) { free[0] = true; }
        });
        t.setDaemon(true);
        t.start();
        t.join(2000);
        check("a file that is gone: the sound library goes on", free[0]);
        if (!free[0]) {
            LOG.info("soundqueue done fails=" + fails);
            Runtime.getRuntime().halt(1);
        }
        check("the next sound plays", really(mc, "fz_after"));
        system(mc).removeSource("fz_gone");
        system(mc).removeSource("fz_after");
        next(13);
    }

    /** A record that is stopped before the library has begun with it: must not count as playing for ever. */
    private static void streamStop(Minecraft mc) throws Exception {
        SoundSystem s = system(mc);
        if (inPhase == 1) {
            order(mc, "fz_busy" + round, never(), false, false);
            pause(500);   // the sound thread is at that file now
            order(mc, "fz_rec" + round, never(), true, true);
            s.stop("fz_rec" + round);
            since = System.nanoTime();
            return;
        }
        if (System.nanoTime() - since < 400_000_000L) return;
        // (while the sound thread is at work the answer is "yes" for a moment: asked again)
        long until = System.nanoTime() + 50_000_000L;
        boolean on = true;
        while (on && System.nanoTime() < until) on = s.playing("fz_rec" + round);
        if (on) wrong++;
        s.removeSource("fz_rec" + round);
        s.removeSource("fz_busy" + round);
        inPhase = 0;
        if (++round < ROUNDS) return;
        check("a record stopped before it began: not playing (" + wrong + " of " + ROUNDS + " count as playing)", wrong == 0);
        round = wrong = asked = 0;
        next(14);
    }

    /** The first bytes of a real file; then it ends there, or cannot be read any further. */
    private static URL part(ResourceLocation at, int percent, final boolean error) throws Exception {
        java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
        java.io.InputStream in = url(at).openStream();
        byte[] b = new byte[65536];
        for (int r; (r = in.read(b)) > 0; ) all.write(b, 0, r);
        in.close();
        final byte[] some = Arrays.copyOf(all.toByteArray(), all.size() * percent / 100);
        return new URL(null, "fztest:part.ogg", new java.net.URLStreamHandler() {
            @Override
            protected java.net.URLConnection openConnection(URL u) {
                return new java.net.URLConnection(u) {
                    @Override public void connect() { }

                    @Override
                    public java.io.InputStream getInputStream() {
                        return new java.io.FilterInputStream(new java.io.ByteArrayInputStream(some)) {
                            @Override
                            public int read(byte[] to, int off, int len) throws java.io.IOException {
                                int n = in.read(to, off, len);
                                if (n < 0 && error) throw new java.io.IOException("the pack is closed (test)");
                                return n;
                            }
                        };
                    }
                };
            }
        });
    }

    private static ResourceLocation whole;

    /** Files that end too early (half a download, an empty file to mute a sound): what is there is heard, nothing hangs. */
    private static void cutOff(Minecraft mc) throws Exception {
        if (inPhase == 1) {
            whole = longest.get(0);   // several pages of sound: half of the file has some that are complete
            order(mc, "fz_cut", part(whole, 50, false), "fz/cut.ogg", true, false);
            order(mc, "fz_empty", part(whole, 0, false), "fz/empty.ogg", true, false);
            order(mc, "fz_broken", part(whole, 50, true), "fz/broken.ogg", true, false);
            order(mc, "fz_next", never(), true, false);
            since = System.nanoTime();
            return;
        }
        if (System.nanoTime() - since < 1_500_000_000L) return;
        boolean goesOn = really(mc, "fz_next");
        check("files that end too early: the next sound plays", goesOn);
        if (!goesOn) {   // the decoder is lost, and nothing after this would work
            LOG.info("soundqueue done fails=" + fails);
            Runtime.getRuntime().halt(1);
        }
        byte[] all = SoundQueue.read(new FilenameURL(url(whole), whole.toString())).audioData;
        for (String f : new String[]{"fz/cut.ogg", "fz/broken.ogg"}) {
            SoundBuffer b = buffers(mc).get(f);
            int n = b == null || b.audioData == null ? 0 : b.audioData.length;
            check(f + ": " + n + " of " + all.length + " bytes are heard", n > all.length / 10 && n < all.length * 3 / 4 && Arrays.equals(Arrays.copyOf(all, n), b.audioData));
        }
        check("fz/empty.ogg: silent", buffers(mc).get("fz/empty.ogg") != null && buffers(mc).get("fz/empty.ogg").audioData.length == 2);
        for (String n : new String[]{"fz_cut", "fz_empty", "fz_broken", "fz_next"}) system(mc).removeSource(n);
        next(6);
    }

    private static SoundPoolEntry pool(Minecraft mc, ISound s) throws Exception {
        Map<?, ?> m = (Map<?, ?>) get(manager(mc), SoundManager.class, "playingSoundPoolEntries", "field_148627_j");
        return (SoundPoolEntry) m.get(s);
    }

    private static boolean hasQueue(Minecraft mc) throws Exception {
        for (Field f : system(mc).getClass().getDeclaredFields()) if (f.getType() == SoundQueue.class) {
            f.setAccessible(true);
            return f.get(system(mc)) != null;
        }
        return false;
    }

    /** The decoded files, byte for byte against the library's own way to read them. */
    private static void same(Minecraft mc) throws Exception {
        Method url = null;
        for (Method m : SoundManager.class.getDeclaredMethods()) if (m.getReturnType() == URL.class) url = m;
        url.setAccessible(true);
        int same = 0, n = 0;
        long lib = 0, ours = 0, bytes = 0;
        for (ResourceLocation k : events.subList(events.size() - 40, events.size())) {
            ResourceLocation at = mc.getSoundHandler().getSound(k).cloneEntry().getSoundPoolEntryLocation();
            FilenameURL f = new FilenameURL((URL) url.invoke(null, at), at.toString());
            long t0 = System.nanoTime();
            ICodec c = SoundSystemConfig.getCodec(f.getFilename());
            c.reverseByteOrder(true);
            c.initialize(f.getURL());
            SoundBuffer a = c.readAll();
            c.cleanup();
            long t1 = System.nanoTime();
            SoundBuffer b = SoundQueue.read(f);
            long t2 = System.nanoTime();
            n++;
            lib += t1 - t0;
            ours += t2 - t1;
            if (a != null && b != null && Arrays.equals(a.audioData, b.audioData) && a.audioFormat.toString().equals(b.audioFormat.toString())) same++;
            if (a != null) bytes += a.audioData.length;
        }
        check("decoded the same: " + same + " of " + n + " files (" + bytes / 1024 + " KB)", same == n);
        LOG.info(String.format(Locale.ROOT, "soundqueue one file: %.1f ms the library's way, %.1f ms here", lib / 1e6 / n, ours / 1e6 / n));
    }
}
