package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import paulscode.sound.CommandObject;
import paulscode.sound.FilenameURL;
import paulscode.sound.ICodec;
import paulscode.sound.Library;
import paulscode.sound.SoundBuffer;
import paulscode.sound.SoundSystemConfig;
import paulscode.sound.Source;
import paulscode.sound.codecs.CodecJOrbis;
import paulscode.sound.libraries.LibraryLWJGLOpenAL;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.AudioFormat;

/**
 * Sounds that never make the game wait (Performance → "音の読み込みでゲームを止めない").
 * <p>
 * Minecraft's sound library does its work on a thread of its own, but behind one lock: that thread keeps the lock while
 * it reads and decodes a sound file (every sound, the first time it is heard: 2 to 40 ms), and the game needs the same
 * lock for every order it gives, at least twice a frame (where the listener is). So the picture stood still until the
 * file was decoded. Here the game's orders go into a queue that needs no lock, and the file is decoded before the
 * sound thread takes the lock. The orders, their sequence and the decoded sound are the same.
 * <p>
 * One of these belongs to every sound system object (mixin/MixinSoundSystem).
 */
public final class SoundQueue {
    /** Orders of the game that the sound thread has not picked up yet. */
    private final ConcurrentLinkedQueue<CommandObject> in = new ConcurrentLinkedQueue<CommandObject>();
    /** Sources with an order to be made or to play that is not done yet (a file may still be decoding): the last one. */
    private final Map<String, Waiting> coming = new ConcurrentHashMap<String, Waiting>();
    /** The sound thread is working on orders from here / wants or has the library's lock. */
    private volatile boolean busy, locked;
    private volatile Thread worker;
    private volatile Library library;
    /** The one whose sound thread worked last. */
    private static volatile SoundQueue current;

    private static final class Waiting {
        final CommandObject order;
        final long since = System.nanoTime();

        Waiting(CommandObject order) {
            this.order = order;
        }
    }

    private static Field buffers;
    private static ThreadPoolExecutor decoder;

    /** For the dev test: files decoded here, and the time that took (not on the game's thread). */
    static volatile int decoded;
    static volatile long decodeNs;
    /** For the dev test: orders not done when the last resource reload began. */
    static volatile int leftAtReload = -1;

    /** The switch, copied here every tick: the sound threads must not be the first to touch the settings classes. */
    private static volatile boolean on = true;

    public static void tick() {
        on = Modules.optimize.enabled && Modules.optSoundQueue.get();
    }

    // ---------------------------------------------------------------- the game's side

    /** True: give this order to the library directly (the switch is off and nothing given earlier is still waiting). */
    public boolean direct() {
        return !on && in.isEmpty() && !busy;
    }

    public void add(CommandObject order) {
        if (starts(order)) coming.put(order.stringArgs[0], new Waiting(order));
        in.add(order);
    }

    /**
     * "Is this source playing?" can be answered without the library's lock: yes, when it is still to be made or started
     * (the game would have waited for that here) or while the sound thread has the lock (then a sound that just ended
     * is noticed one tick later).
     */
    public boolean assumePlaying(String source) {
        if (source == null) return false;
        Waiting w = coming.get(source);
        // (30 s: the sound thread is gone or hangs; the game should not wait for that sound for ever)
        return w != null ? System.nanoTime() - w.since < 30_000_000_000L : on && locked;
    }

    /**
     * The resource packs are about to be exchanged: the files of the sounds ordered so far are still read from the old
     * ones. (The game used to wait for every file anyway, and the library loops for ever over a file that is gone.)
     */
    public static void beforeReload() {
        SoundQueue q = current;
        Thread t = q == null ? null : q.worker;
        if (t == null || t == Thread.currentThread()) return;
        try {
            // (in this order: the sound thread says that it is busy before it takes the orders out)
            for (long until = System.nanoTime() + 5_000_000_000L; (!q.in.isEmpty() || q.busy) && t.isAlive() && System.nanoTime() < until; ) Thread.sleep(1);
            for (long until = System.nanoTime() + 1_000_000_000L; q.opening() && System.nanoTime() < until; ) Thread.sleep(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        leftAtReload = q.in.size() + (q.busy ? 1 : 0);
    }

    /**
     * A stream (record, music) has begun, but its file is not open yet: the library does that on one more thread, up to
     * 20 ms later. (Were the file gone by then, that thread would never end, and no sound system could start again.)
     */
    private boolean opening() {
        Library l = library;
        if (l == null) return false;
        synchronized (SoundSystemConfig.THREAD_SYNC) {
            for (Source s : l.getSources().values()) {
                if (s != null && s.toStream && s.preLoad && s.active() && !s.stopped() && !s.paused()) return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- the sound thread

    /** Takes all waiting orders and decodes the files they need; the library's lock is not held yet. */
    public List<CommandObject> begin(Library library) {
        busy = true;
        worker = Thread.currentThread();
        this.library = library;
        current = this;
        List<CommandObject> orders = null;
        CommandObject o;
        while ((o = in.poll()) != null) {
            if (orders == null) orders = new ArrayList<CommandObject>();
            orders.add(o);
        }
        if (orders == null) {
            orders = Collections.<CommandObject>emptyList();
            busy = false;
        } else {
            try {
                decode(orders, library);
            } catch (Throwable ignored) { }   // the library then loads the file itself and says what is wrong with it
        }
        locked = true;
        return orders;
    }

    /** The orders are done. */
    public void end(List<CommandObject> orders) {
        locked = false;
        for (CommandObject o : orders) {
            Waiting w = starts(o) ? coming.get(o.stringArgs[0]) : null;
            if (w != null && w.order == o) coming.remove(o.stringArgs[0], w);   // else a later one is still waiting
        }
        busy = false;
    }

    private static boolean starts(CommandObject o) {
        return makesSource(o) || o.Command == CommandObject.PLAY && o.stringArgs != null && o.stringArgs[0] != null;
    }

    private static boolean makesSource(CommandObject o) {
        return (o.Command == CommandObject.NEW_SOURCE || o.Command == CommandObject.QUICK_PLAY)
                && o.stringArgs != null && o.stringArgs[0] != null;
    }

    private static void decode(List<CommandObject> orders, Library library) throws Exception {
        if (library == null || library.getClass() != LibraryLWJGLOpenAL.class) return;
        Map<String, Future<SoundBuffer>> jobs = null;
        for (CommandObject o : orders) {
            // [1]: a stream (music); those are read bit by bit on another thread anyway
            if (!makesSource(o) || o.boolArgs[1] || !(o.objectArgs[0] instanceof FilenameURL)) continue;
            final FilenameURL file = (FilenameURL) o.objectArgs[0];
            String name = file.getFilename();
            if (name == null || loaded(library).containsKey(name) || jobs != null && jobs.containsKey(name)) continue;
            if (jobs == null) jobs = new LinkedHashMap<String, Future<SoundBuffer>>();
            // not on this thread: the game interrupts it all the time (that is how it is woken up), and an interrupt
            // closes files that are read with java.nio (a mod's resource pack might do that)
            jobs.put(name, decoder().submit(new Callable<SoundBuffer>() {
                @Override
                public SoundBuffer call() { return read(file); }
            }));
        }
        if (jobs == null) return;
        for (Map.Entry<String, Future<SoundBuffer>> j : jobs.entrySet()) {
            SoundBuffer b = await(j.getValue());
            // It cannot be read (its resource pack is gone since the order, or it is broken). The library would try it
            // again and loop for ever over it, with its lock held: so it becomes a moment of silence.
            if (b == null) b = new SoundBuffer(new byte[2], new AudioFormat(44100f, 16, 1, true, false));
            synchronized (SoundSystemConfig.THREAD_SYNC) {
                library.loadSound(b, j.getKey());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, SoundBuffer> loaded(Library library) throws Exception {
        if (buffers == null) {
            Field f = Library.class.getDeclaredField("bufferMap");
            f.setAccessible(true);
            buffers = f;
        }
        Map<String, SoundBuffer> m = (Map<String, SoundBuffer>) buffers.get(library);
        return m != null ? m : Collections.<String, SoundBuffer>emptyMap();
    }

    private static SoundBuffer await(Future<SoundBuffer> f) {
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    return f.get();
                } catch (InterruptedException e) {
                    interrupted = true;   // "there are new orders": looked at after these
                } catch (ExecutionException e) {
                    return null;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    /** The whole file as sound data, like the library's own loadSound (which joins the pieces one by one). */
    static SoundBuffer read(FilenameURL file) {
        long t = System.nanoTime();
        ICodec codec = SoundSystemConfig.getCodec(file.getFilename());
        if (codec == null || file.getURL() == null) return null;
        codec.reverseByteOrder(true);
        if (!codec.initialize(codec.getClass() == CodecJOrbis.class ? ending(file.getURL()) : file.getURL())) return null;
        SoundBuffer first = null;
        ByteArrayOutputStream all = null;
        try {
            if (codec.getClass() != CodecJOrbis.class) return codec.readAll();   // another mod's file type
            while (!codec.endOfStream()) {
                SoundBuffer b = codec.read();
                if (b == null || b.audioData == null) break;
                if (first == null) {
                    first = b;
                    continue;
                }
                if (all == null) {
                    all = new ByteArrayOutputStream(first.audioData.length * 8);
                    all.write(first.audioData, 0, first.audioData.length);
                }
                all.write(b.audioData, 0, b.audioData.length);
            }
        } finally {
            codec.cleanup();
        }
        if (first == null) return null;
        decoded++;
        decodeNs += System.nanoTime() - t;
        return all == null ? first : new SoundBuffer(all.toByteArray(), first.audioFormat);
    }

    /**
     * The same file, but long after its end (or where it cannot be read any further) it gives 0 bytes instead of -1:
     * only that is the end for the ogg reader, which looks for ever for the rest of a file that was cut off or is empty.
     * Long after, because the reader has many pages of the file waiting then: it asks for more after each one that it
     * decodes. A page has 27 bytes at least, so after that many questions it has had them all.
     */
    private static URL ending(final URL file) {
        try {
            return new URL(null, "fzsound:file", new URLStreamHandler() {
                @Override
                protected URLConnection openConnection(URL u) {
                    return new URLConnection(u) {
                        @Override public void connect() { }

                        @Override
                        public InputStream getInputStream() throws IOException {
                            return new FilterInputStream(file.openStream()) {
                                private int bytes, asked;

                                @Override
                                public int read(byte[] b, int off, int len) {
                                    int n = -1;
                                    if (asked == 0) try {
                                        n = in.read(b, off, len);
                                    } catch (IOException e) {
                                        // as if it ended here
                                    }
                                    if (n >= 0) {
                                        bytes += n;
                                        return n;
                                    }
                                    return ++asked < bytes / 12 + 8 ? -1 : 0;
                                }
                            };
                        }
                    };
                }
            });
        } catch (MalformedURLException never) {
            return file;
        }
    }

    /**
     * After a "stop" (sound thread, with the library's lock). A stream (record, music) that is stopped before the
     * library has begun to read it keeps its mark "is about to play", and would count as playing for ever.
     */
    public static void stopped(Library library, String source) {
        Source s = library == null || source == null ? null : library.getSources().get(source);
        if (s != null && s.preLoad && s.stopped()) s.preLoad = false;
    }

    private static synchronized ThreadPoolExecutor decoder() {
        if (decoder == null) {
            decoder = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(), new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "FzClient-SoundDecode");
                    t.setDaemon(true);
                    return t;
                }
            });
            decoder.allowCoreThreadTimeOut(true);
        }
        return decoder;
    }
}
