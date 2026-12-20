package com.ccs.javadroid.completion;

import android.content.Context;

import androidx.annotation.NonNull;

import java.io.File;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * What every language's completion shares in the running app: the record of
 * what gets picked, and the thread that reads and writes it.
 */
public final class CompletionServices {

    private static final String USAGE_FILE = "completion-usage.tsv";
    /** A burst of accepted suggestions is written once, this long after the first. */
    private static final long FLUSH_DELAY_SECONDS = 5;

    private static final ScheduledExecutorService DISK = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "completion-usage");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private static final AtomicBoolean FLUSH_PENDING = new AtomicBoolean();

    private static final java.util.concurrent.ExecutorService WORK =
            Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "completion-work");
                thread.setDaemon(true);
                return thread;
            });

    private CompletionServices() {}

    /** Runs a short piece of analysis off the main thread. */
    public static void run(@NonNull Runnable work) {
        WORK.execute(work);
    }

    /** Loads the picking history, once. Safe to call from the main thread, and often. */
    public static void start(@NonNull Context context) {
        if (!STARTED.compareAndSet(false, true)) return;
        File file = new File(context.getApplicationContext().getFilesDir(), USAGE_FILE);
        DISK.execute(() -> {
            try {
                UsageStats.install(new UsageStats(file));
            } catch (Throwable unreadable) {
                // Without a history the list is merely in its default order.
            }
        });
    }

    /** A suggestion was accepted; sees to it that the history reaches the disk soon. */
    static void accepted() {
        if (!FLUSH_PENDING.compareAndSet(false, true)) return;
        DISK.schedule(() -> {
            FLUSH_PENDING.set(false);
            UsageStats stats = UsageStats.current();
            if (stats != null) stats.flush();
        }, FLUSH_DELAY_SECONDS, TimeUnit.SECONDS);
    }
}
