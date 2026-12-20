package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.project.ProjectScanner;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every type the project's own sources declare.
 *
 * <p>Suggesting a project class used to mean reading every source file from
 * disk, on every keystroke. Files are now parsed once and re-read only when
 * their modification time or length changes; the directory itself is walked at
 * most every couple of seconds, which is still soon enough for a class created
 * a moment ago to turn up.</p>
 */
final class ProjectIndex {

    private static final long RESCAN_MS = 2_000L;
    /** Generated or pasted monsters are not worth a parse on the completion thread. */
    private static final long MAX_FILE_BYTES = 1_000_000L;

    private static final Map<String, ProjectIndex> CACHE = new ConcurrentHashMap<>();

    private static final class FileEntry {
        final long stamp;
        final SourceParser.ParsedFile parsed;
        FileEntry(long stamp, SourceParser.ParsedFile parsed) {
            this.stamp = stamp;
            this.parsed = parsed;
        }
    }

    private final File root;
    private final Map<String, FileEntry> files = new HashMap<>();
    private volatile long scannedAt;
    private volatile List<TypeInfo> allTypes = new ArrayList<>();
    private volatile Map<String, TypeInfo> byQualifiedName = new HashMap<>();
    private volatile Map<String, String> pathByQualifiedName = new HashMap<>();
    private volatile Set<String> packages = new HashSet<>();

    private ProjectIndex(File root) {
        this.root = root;
    }

    @Nullable
    static ProjectIndex of(@Nullable File projectRoot) {
        if (projectRoot == null || !projectRoot.isDirectory()) return null;
        String key = projectRoot.getAbsolutePath();
        ProjectIndex index = CACHE.get(key);
        if (index == null) {
            if (CACHE.size() > 8) CACHE.clear();
            index = new ProjectIndex(projectRoot);
            CACHE.put(key, index);
        }
        index.refreshIfStale();
        return index;
    }

    private void refreshIfStale() {
        // nanoTime, not SystemClock: nothing here needs Android, which is what
        // lets the whole engine be tested on a plain JVM.
        long now = System.nanoTime() / 1_000_000L;
        if (scannedAt != 0 && now - scannedAt < RESCAN_MS) return;
        synchronized (this) {
            if (scannedAt != 0 && now - scannedAt < RESCAN_MS) return;
            rescan();
            scannedAt = System.nanoTime() / 1_000_000L;
        }
    }

    /**
     * Reads through a plain stream on purpose. The editor interrupts a
     * completion thread it no longer needs, and an interrupted channel read
     * fails half way, which would leave the file out of the index.
     */
    private static String read(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.max(256, f.length()));
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void rescan() {
        List<File> sources;
        try {
            sources = ProjectScanner.listJavaSources(root);
        } catch (RuntimeException unreadable) {
            return;
        }
        Set<String> alive = new HashSet<>();
        boolean changed = false;
        for (File f : sources) {
            String path = f.getAbsolutePath();
            alive.add(path);
            long stamp = f.lastModified() * 31 + f.length();
            FileEntry known = files.get(path);
            if (known != null && known.stamp == stamp) continue;
            if (f.length() > MAX_FILE_BYTES) continue;
            try {
                String text = read(f);
                files.put(path, new FileEntry(stamp, SourceParser.parse(text)));
                changed = true;
            } catch (Exception unreadable) {
                // Deleted between the listing and the read, or not text at all.
            }
        }
        if (files.keySet().retainAll(alive)) changed = true;
        if (!changed && !allTypes.isEmpty()) return;

        List<TypeInfo> types = new ArrayList<>();
        Map<String, TypeInfo> byName = new HashMap<>();
        Map<String, String> paths = new HashMap<>();
        Set<String> pkgs = new HashSet<>();
        for (Map.Entry<String, FileEntry> e : files.entrySet()) {
            SourceParser.ParsedFile parsed = e.getValue().parsed;
            for (TypeInfo type : parsed.types) {
                types.add(type);
                byName.put(type.qualifiedName, type);
                paths.put(type.qualifiedName, e.getKey());
            }
            String pkg = parsed.packageName;
            while (!pkg.isEmpty() && pkgs.add(pkg)) {
                int dot = pkg.lastIndexOf('.');
                pkg = dot < 0 ? "" : pkg.substring(0, dot);
            }
        }
        allTypes = types;
        byQualifiedName = byName;
        pathByQualifiedName = paths;
        packages = pkgs;
    }

    @NonNull
    List<TypeInfo> types() {
        return allTypes;
    }

    @Nullable
    TypeInfo find(@NonNull String qualifiedName) {
        return byQualifiedName.get(qualifiedName);
    }

    /** Absolute path of the file that declares the type, or null. */
    @Nullable
    String pathOf(@NonNull String qualifiedName) {
        return pathByQualifiedName.get(qualifiedName);
    }

    @NonNull
    Set<String> packages() {
        return packages;
    }

    /** The only project type with this simple name, or null when there is none or several. */
    @Nullable
    TypeInfo uniqueBySimpleName(@NonNull String simpleName) {
        TypeInfo found = null;
        for (TypeInfo type : allTypes) {
            if (!type.simpleName.equals(simpleName)) continue;
            if (found != null) return null;
            found = type;
        }
        return found;
    }
}
