package dev.fzkc.fzhud.util;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Small files (settings, remembered names, height limits...) are read and written on one thread of their own: the disk,
 * or a virus scanner that looks at every new file, must not hold up the game. There is only one thread, so the jobs keep
 * their order and no file is written by two at once. What still waits when the game closes is finished first.
 */
public final class FileJobs {
    private FileJobs() {}

    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<Runnable>(), r -> {
                Thread t = new Thread(r, "FzClient-Files");
                t.setDaemon(true);
                return t;
            });

    static {
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(FileJobs::close, "FzClient-FilesEnd"));
        } catch (IllegalStateException closing) {
            // the game is closing already
        }
    }

    /** What was given so far is done first; a job that comes later is done by whoever brings it. */
    private static void close() {
        IO.shutdown();
        try {
            IO.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
    }

    /** Does the job on the files' thread, after all those given before it; while the game closes, right here. */
    public static void run(Runnable job) {
        Runnable safe = () -> {
            try {
                job.run();
            } catch (Throwable t) {
                System.err.println("[FzClient] A file job failed: " + t);
            }
        };
        try {
            IO.execute(safe);
        } catch (RejectedExecutionException closing) {
            close();   // those before it first
            synchronized (FileJobs.class) {
                safe.run();
            }
        }
    }

    /** A file that is always written as a whole: of several versions waiting, only the newest is written. */
    public static final class Newest<T> {
        private final AtomicReference<T> waiting = new AtomicReference<>();
        private final Consumer<T> writer;

        public Newest(Consumer<T> writer) { this.writer = writer; }

        public void write(T content) {
            if (waiting.getAndSet(content) != null) return;   // a job for the older version waits: it takes this one
            run(() -> {
                T newest = waiting.getAndSet(null);
                if (newest != null) writer.accept(newest);
            });
        }
    }

    /**
     * Puts a finished new file in the old one's place in one step: the old one is there until the new one is, and stays
     * if that fails. (Without ATOMIC_MOVE, Java deletes the old file first on Windows.) When a virus scanner or a backup
     * program is just looking at one of the two, it waits a moment and tries again: not for the game's thread.
     */
    public static void replace(File fresh, File old) throws IOException {
        for (int attempt = 0; ; attempt++) {
            try {
                Files.move(fresh.toPath(), old.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (IOException busy) {
                if (attempt == 5) throw busy;
                if (attempt == 0) old.setWritable(true);   // a read-only file cannot be replaced
                try {
                    Thread.sleep(20L << attempt);   // 0.6 s in all
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw busy;
                }
            }
        }
    }

    /** For tests: waits until everything given so far is done. False = not in time. */
    public static boolean finish(long ms) {
        try {
            IO.submit(() -> { }).get(ms, TimeUnit.MILLISECONDS);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
