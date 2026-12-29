package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * The files of one language in a project, each reduced to what completion needs
 * and read again only when it changes.
 *
 * @param <T> what a file is reduced to
 */
final class ProjectSources<T> {

    static final ProjectSources.Reader<ScriptParser.ScriptFile> SCALA =
            new Reader<>(text -> ScriptParser.parse(text, true), ".scala", ".sc");
    static final ProjectSources.Reader<ScriptParser.ScriptFile> GROOVY =
            new Reader<>(text -> ScriptParser.parse(text, false), ".groovy", ".gvy", ".gy");
    static final ProjectSources.Reader<ClojureFile> CLOJURE =
            new Reader<>(ClojureFile::parse, ".clj", ".cljc", ".cljs");

    /** How the files of a language are found and read. */
    static final class Reader<T> {
        final Function<String, T> parse;
        final String[] extensions;

        Reader(Function<String, T> parse, String... extensions) {
            this.parse = parse;
            this.extensions = extensions;
        }
    }

    private static final int MAX_FILES = 400;
    private static final long MAX_BYTES = 512 * 1024;
    private static final long RESCAN_MILLIS = 2000;
    private static final Map<String, ProjectSources<?>> CACHE = new HashMap<>();

    private static final class Entry<T> {
        long stamp;
        T file;
    }

    private final File root;
    private final Reader<T> reader;
    private final Map<String, Entry<T>> entries = new HashMap<>();
    private long scannedAt;

    private ProjectSources(File root, Reader<T> reader) {
        this.root = root;
        this.reader = reader;
    }

    /** Every parsed file except {@code open}, whose text in the editor is newer. */
    @NonNull
    @SuppressWarnings("unchecked")
    static <T> List<T> files(@Nullable File root, Reader<T> reader, @Nullable File open) {
        if (root == null || !root.isDirectory()) return new ArrayList<>();
        ProjectSources<T> project;
        synchronized (CACHE) {
            String key = root.getAbsolutePath() + "#" + reader.extensions[0];
            project = (ProjectSources<T>) CACHE.get(key);   // the key names the reader
            if (project == null) {
                if (CACHE.size() > 8) CACHE.clear();
                project = new ProjectSources<>(root, reader);
                CACHE.put(key, project);
            }
        }
        return project.read(open);
    }

    private synchronized List<T> read(@Nullable File open) {
        long now = System.nanoTime() / 1_000_000L;
        if (scannedAt == 0 || now - scannedAt > RESCAN_MILLIS) {
            Map<String, Entry<T>> alive = new HashMap<>();
            File src = new File(root, "src");
            scan(src.isDirectory() ? src : root, alive, 0);
            entries.clear();
            entries.putAll(alive);
            scannedAt = now;
        }
        List<T> out = new ArrayList<>();
        String skip = open == null ? "" : open.getAbsolutePath();
        for (Map.Entry<String, Entry<T>> e : entries.entrySet()) {
            if (!e.getKey().equals(skip)) out.add(e.getValue().file);
        }
        return out;
    }

    private void scan(File dir, Map<String, Entry<T>> alive, int depth) {
        File[] files = dir.listFiles();
        if (files == null || depth > 24) return;
        for (File f : files) {
            if (alive.size() >= MAX_FILES) return;
            String name = f.getName().toLowerCase(Locale.ROOT);
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (!name.equals("build") && !name.equals("target")) scan(f, alive, depth + 1);
                continue;
            }
            boolean wanted = false;
            for (String extension : reader.extensions) wanted |= name.endsWith(extension);
            if (!wanted || f.length() > MAX_BYTES) continue;
            String path = f.getAbsolutePath();
            long stamp = f.lastModified() * 31 + f.length();
            Entry<T> entry = entries.get(path);
            if (entry == null || entry.stamp != stamp) {
                entry = new Entry<>();
                entry.stamp = stamp;
                try {
                    entry.file = reader.parse.apply(
                            new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                } catch (Exception unreadable) {
                    continue;
                }
            }
            alive.put(path, entry);
        }
    }
}
