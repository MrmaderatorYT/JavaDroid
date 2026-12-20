package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinSourceParser.KtCallable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;
import com.ccs.javadroid.completion.KotlinSourceParser.KtFile;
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
 * Everything the project's own Kotlin sources declare.
 *
 * <p>The Kotlin counterpart of {@link ProjectIndex}, and kept the same way:
 * a file is parsed once and read again only when its modification time or
 * length changes, and the directory is walked at most every couple of
 * seconds. Completion runs on every keystroke, on a phone; reading the
 * project from disk each time is not an option.</p>
 *
 * <p>What is published — the lists and maps the accessors return — is replaced
 * as a whole after a rescan and never modified afterwards, so a completion
 * thread can read it while another one refreshes.</p>
 */
final class KotlinProjectIndex {

    private static final long RESCAN_MS = 2_000L;
    /** Generated or pasted monsters are not worth a parse on the completion thread. */
    private static final long MAX_FILE_BYTES = 1_000_000L;

    private static final Map<String, KotlinProjectIndex> CACHE = new ConcurrentHashMap<>();

    private static final class FileEntry {
        final long stamp;
        final KtFile parsed;

        FileEntry(long stamp, KtFile parsed) {
            this.stamp = stamp;
            this.parsed = parsed;
        }
    }

    private final File root;
    private final Map<String, FileEntry> entries = new HashMap<>();
    private volatile long scannedAt;
    private volatile List<KtFile> files = new ArrayList<>();
    private volatile List<KtClass> classes = new ArrayList<>();
    private volatile List<KtCallable> callables = new ArrayList<>();
    private volatile Map<String, KtClass> byQualifiedName = new HashMap<>();
    private volatile Set<String> packages = new HashSet<>();

    private KotlinProjectIndex(File root) {
        this.root = root;
    }

    @Nullable
    static KotlinProjectIndex of(@Nullable File projectRoot) {
        if (projectRoot == null || !projectRoot.isDirectory()) return null;
        String key = projectRoot.getAbsolutePath();
        KotlinProjectIndex index = CACHE.get(key);
        if (index == null) {
            if (CACHE.size() > 8) CACHE.clear();
            index = new KotlinProjectIndex(projectRoot);
            CACHE.put(key, index);
        }
        index.refreshIfStale();
        return index;
    }

    private void refreshIfStale() {
        // nanoTime, not SystemClock: nothing here needs Android.
        long now = System.nanoTime() / 1_000_000L;
        if (scannedAt != 0 && now - scannedAt < RESCAN_MS) return;
        synchronized (this) {
            if (scannedAt != 0 && now - scannedAt < RESCAN_MS) return;
            rescan();
            scannedAt = Math.max(1, System.nanoTime() / 1_000_000L);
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
            sources = ProjectScanner.listKotlinSources(root);
        } catch (RuntimeException unreadable) {
            return;
        }
        Set<String> alive = new HashSet<>();
        boolean changed = false;
        for (File f : sources) {
            String path = f.getAbsolutePath();
            alive.add(path);
            long stamp = f.lastModified() * 31 + f.length();
            FileEntry known = entries.get(path);
            if (known != null && known.stamp == stamp) continue;
            if (f.length() > MAX_FILE_BYTES) continue;
            try {
                entries.put(path, new FileEntry(stamp, KotlinSourceParser.parse(read(f))));
                changed = true;
            } catch (Exception unreadable) {
                // Deleted between the listing and the read, or not text at all.
            }
        }
        if (entries.keySet().retainAll(alive)) changed = true;
        if (!changed && scannedAt != 0) return;

        List<KtFile> allFiles = new ArrayList<>();
        List<KtClass> allClasses = new ArrayList<>();
        List<KtCallable> allCallables = new ArrayList<>();
        Map<String, KtClass> byName = new HashMap<>();
        Set<String> pkgs = new HashSet<>();
        for (FileEntry e : entries.values()) {
            KtFile parsed = e.parsed;
            allFiles.add(parsed);
            for (KtClass c : parsed.classes) {
                allClasses.add(c);
                byName.put(c.qualifiedName, c);
            }
            allCallables.addAll(parsed.callables);
            String pkg = parsed.packageName;
            while (!pkg.isEmpty() && pkgs.add(pkg)) {
                int dot = pkg.lastIndexOf('.');
                pkg = dot < 0 ? "" : pkg.substring(0, dot);
            }
        }
        files = allFiles;
        classes = allClasses;
        callables = allCallables;
        byQualifiedName = byName;
        packages = pkgs;
    }

    @NonNull
    List<KtFile> files() {
        return files;
    }

    /** Every class of the project, nested ones included. */
    @NonNull
    List<KtClass> classes() {
        return classes;
    }

    /** Every top-level function and property of the project. */
    @NonNull
    List<KtCallable> callables() {
        return callables;
    }

    @Nullable
    KtClass find(@NonNull String qualifiedName) {
        return byQualifiedName.get(qualifiedName);
    }

    @NonNull
    Set<String> packages() {
        return packages;
    }

    /** The only top-level project class with this simple name, or null when there is none or several. */
    @Nullable
    KtClass uniqueBySimpleName(@NonNull String simpleName) {
        KtClass found = null;
        for (KtClass c : classes) {
            if (c.outer != null || !c.name.equals(simpleName)) continue;
            if (found != null) return null;
            found = c;
        }
        return found;
    }
}
