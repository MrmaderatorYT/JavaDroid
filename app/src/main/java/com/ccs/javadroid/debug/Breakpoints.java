package com.ccs.javadroid.debug;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Where the user wants to stop, per file.
 *
 * <p>Lines count from one. A condition is never null; the empty string means
 * there is none.</p>
 */
public final class Breakpoints {

    private final Map<String, TreeMap<Integer, String>> files = new HashMap<>();
    private Runnable listener = () -> { };

    public void setListener(Runnable listener) { this.listener = listener; }

    public synchronized boolean has(File file, int line) {
        TreeMap<Integer, String> lines = files.get(file.getAbsolutePath());
        return lines != null && lines.containsKey(line);
    }

    public synchronized String condition(File file, int line) {
        TreeMap<Integer, String> lines = files.get(file.getAbsolutePath());
        String condition = lines == null ? null : lines.get(line);
        return condition == null ? "" : condition;
    }

    /** Sets one, or changes the condition of one that is there. */
    public void set(File file, int line, String condition) {
        synchronized (this) {
            files.computeIfAbsent(file.getAbsolutePath(), f -> new TreeMap<>())
                    .put(line, condition == null ? "" : condition.trim());
        }
        listener.run();
    }

    public void remove(File file, int line) {
        synchronized (this) {
            TreeMap<Integer, String> lines = files.get(file.getAbsolutePath());
            if (lines == null || !lines.containsKey(line)) return;
            lines.remove(line);
            if (lines.isEmpty()) files.remove(file.getAbsolutePath());
        }
        listener.run();
    }

    /** @return whether there is one now */
    public boolean toggle(File file, int line) {
        if (has(file, line)) { remove(file, line); return false; }
        set(file, line, "");
        return true;
    }

    public void clear() {
        synchronized (this) { files.clear(); }
        listener.run();
    }

    public synchronized Map<Integer, String> in(File file) {
        TreeMap<Integer, String> lines = files.get(file.getAbsolutePath());
        return lines == null ? Collections.emptyMap() : new TreeMap<>(lines);
    }

    public synchronized Set<Integer> conditionalIn(File file) {
        Set<Integer> out = new HashSet<>();
        for (Map.Entry<Integer, String> e : in(file).entrySet()) {
            if (!e.getValue().isEmpty()) out.add(e.getKey());
        }
        return out;
    }

    public synchronized int count() {
        int n = 0;
        for (TreeMap<Integer, String> lines : files.values()) n += lines.size();
        return n;
    }

    /**
     * Keeps breakpoints on their statements while the text above them changes.
     *
     * @param line  the line the edit begins on
     * @param delta lines added, or removed when negative
     */
    public void shift(File file, int line, int column, int delta) {
        synchronized (this) {
            TreeMap<Integer, String> lines = files.get(file.getAbsolutePath());
            if (lines == null || delta == 0) return;
            // An edit at the very start of a line pushes that line itself down.
            int first = column == 0 && delta > 0 ? line : line + 1;
            TreeMap<Integer, String> moved = new TreeMap<>();
            for (Map.Entry<Integer, String> e : lines.entrySet()) {
                int at = e.getKey();
                if (at < first) moved.put(at, e.getValue());
                else if (delta > 0 || at >= first - delta) moved.put(at + delta, e.getValue());
                // One on a line that was deleted goes with it.
            }
            if (moved.equals(lines)) return;
            if (moved.isEmpty()) files.remove(file.getAbsolutePath());
            else files.put(file.getAbsolutePath(), moved);
        }
        listener.run();
    }

    public void renamed(File from, File to) {
        synchronized (this) {
            TreeMap<Integer, String> lines = files.remove(from.getAbsolutePath());
            if (lines == null) return;
            files.put(to.getAbsolutePath(), lines);
        }
        listener.run();
    }

    /** What a running program is told: conditions by source key and line. */
    public Map<String, Map<Integer, String>> byKey() {
        Map<String, TreeMap<Integer, String>> copy = new HashMap<>();
        synchronized (this) {
            for (Map.Entry<String, TreeMap<Integer, String>> e : files.entrySet()) {
                copy.put(e.getKey(), new TreeMap<>(e.getValue()));
            }
        }
        Map<String, Map<Integer, String>> out = new HashMap<>();
        for (Map.Entry<String, TreeMap<Integer, String>> e : copy.entrySet()) {
            File file = new File(e.getKey());
            if (file.isFile()) out.put(SourceKey.of(file), e.getValue());
        }
        return out;
    }

    // ── Kept between sessions ───────────────────────────────────────────────

    /** One breakpoint a line: line number, path, condition, separated by tabs. */
    public synchronized String save() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, TreeMap<Integer, String>> e : files.entrySet()) {
            for (Map.Entry<Integer, String> b : e.getValue().entrySet()) {
                out.append(b.getKey()).append('\t').append(e.getKey()).append('\t')
                        .append(b.getValue().replaceAll("[\\t\\r\\n]+", " ")).append('\n');
            }
        }
        return out.toString();
    }

    public synchronized void load(String saved) {
        files.clear();
        if (saved == null) return;
        for (String row : saved.split("\n")) {
            String[] parts = row.split("\t", -1);
            if (parts.length < 3) continue;
            try {
                files.computeIfAbsent(parts[1], f -> new TreeMap<>())
                        .put(Integer.parseInt(parts[0]), parts[2]);
            } catch (NumberFormatException damaged) {
                // One bad row costs one breakpoint.
            }
        }
    }
}
