package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Remembers which suggestions get picked, so they come up sooner next time.
 *
 * <p>Ranking by kind and by match is the same for everybody; what a person
 * actually reaches for is not. Someone who writes {@code getString} ten times
 * an hour should not have to step past {@code getSharedPreferences} each
 * time. A pick is counted against the suggestion's own identity (the method
 * with its parameters, the class with its package), and both how often and how
 * recently it was chosen lift it — by a bounded amount, so habit reorders
 * neighbours without ever burying the exact match or the local variable.</p>
 *
 * <p>The counts live in a small text file. With no file the object still
 * works and simply forgets when the process ends, which is what a test
 * wants.</p>
 */
public final class UsageStats {

    /**
     * The most a habit may add to a candidate's score. Less than the distance
     * from a keyword or a class up to a local variable, so those never trade places.
     */
    static final int MAX_BOOST = 100;
    private static final int PER_USE = 15;
    private static final int COUNTED_USES = 4;
    private static final int RECENT = 24;
    private static final int RECENT_BOOST = 40;
    /** Entries kept; beyond it the ones unused for longest are dropped. */
    private static final int CAPACITY = 1500;

    private static volatile UsageStats current;

    private static final class Entry {
        int count;
        long lastUse;
    }

    @Nullable private final File file;
    private final Map<String, Entry> entries = new HashMap<>();
    /** Counts picks; a higher number is a more recent one. */
    private long clock;
    private boolean dirty;

    /** @param file where the counts are kept, or null to keep them in memory only */
    public UsageStats(@Nullable File file) {
        this.file = file;
        load();
    }

    /** The statistics every engine consults, or null when none are kept. */
    @Nullable
    public static UsageStats current() {
        return current;
    }

    public static void install(@Nullable UsageStats stats) {
        current = stats;
    }

    /** How much picking history lifts this candidate, 0 to {@link #MAX_BOOST}. */
    static int boostOf(@NonNull String language, @NonNull Candidate c) {
        UsageStats stats = current;
        return stats == null ? 0 : stats.boost(language, c);
    }

    synchronized int boost(@NonNull String language, @NonNull Candidate c) {
        Entry e = entries.get(key(language, c));
        if (e == null) return 0;
        int boost = Math.min(e.count, COUNTED_USES) * PER_USE;
        if (clock - e.lastUse < RECENT) boost += RECENT_BOOST;
        return Math.min(boost, MAX_BOOST);
    }

    /** Notes that the candidate was chosen. Cheap; the file is written by {@link #flush()}. */
    public synchronized void record(@NonNull String language, @NonNull Candidate c) {
        // What a name is called in one file says nothing about the next.
        if (c.kind == Candidate.Kind.LOCAL || c.kind == Candidate.Kind.PARAMETER
                || c.kind == Candidate.Kind.NAME || c.kind == Candidate.Kind.WORD) {
            return;
        }
        String key = key(language, c);
        Entry e = entries.get(key);
        if (e == null) {
            e = new Entry();
            entries.put(key, e);
        }
        e.count++;
        e.lastUse = ++clock;
        dirty = true;
        if (entries.size() > CAPACITY + CAPACITY / 10) prune();
    }

    private static String key(String language, Candidate c) {
        // Tabs separate the fields of the file, so none may be part of a key.
        return (language + '|' + c.key()).replace('\t', ' ').replace('\n', ' ');
    }

    private void prune() {
        List<Map.Entry<String, Entry>> all = new ArrayList<>(entries.entrySet());
        Collections.sort(all, new Comparator<Map.Entry<String, Entry>>() {
            @Override
            public int compare(Map.Entry<String, Entry> a, Map.Entry<String, Entry> b) {
                return Long.compare(b.getValue().lastUse, a.getValue().lastUse);
            }
        });
        entries.clear();
        for (int i = 0; i < Math.min(CAPACITY, all.size()); i++) {
            entries.put(all.get(i).getKey(), all.get(i).getValue());
        }
    }

    private void load() {
        if (file == null || !file.isFile()) return;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                String[] parts = line.split("\t");
                if (parts.length != 3) continue;
                Entry e = new Entry();
                e.count = Integer.parseInt(parts[1]);
                e.lastUse = Long.parseLong(parts[2]);
                entries.put(parts[0], e);
                clock = Math.max(clock, e.lastUse);
            }
        } catch (IOException | RuntimeException unreadable) {
            // A damaged file costs the history, never the completion.
            entries.clear();
            clock = 0;
        }
    }

    /** Writes the counts out if anything changed. Call off the main thread. */
    public void flush() {
        StringBuilder text = new StringBuilder();
        synchronized (this) {
            if (file == null || !dirty) return;
            dirty = false;
            for (Map.Entry<String, Entry> e : entries.entrySet()) {
                text.append(e.getKey()).append('\t').append(e.getValue().count)
                        .append('\t').append(e.getValue().lastUse).append('\n');
            }
        }
        // Written beside the real file and moved over it, so a crash half way
        // leaves the old counts rather than a truncated file.
        File temp = new File(file.getPath() + ".tmp");
        try (Writer out = new OutputStreamWriter(new FileOutputStream(temp), StandardCharsets.UTF_8)) {
            out.write(text.toString());
        } catch (IOException failed) {
            return;
        }
        if (!temp.renameTo(file)) temp.delete();
    }
}
