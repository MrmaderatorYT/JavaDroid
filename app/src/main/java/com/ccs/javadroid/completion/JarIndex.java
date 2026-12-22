package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * The classes of one jar: their names up front, their members on demand.
 *
 * <p>The code this replaces opened every dependency jar and walked all of its
 * entries on each keystroke. A jar does not change while it is being typed
 * against, so the names are read once and kept; only the handful of classes a
 * completion actually touches are ever parsed, and those are kept too.</p>
 */
final class JarIndex {

    /** One class in the jar. */
    static final class Entry {
        final String simpleName;
        final String qualifiedName;
        final String packageName;
        final String entryName;
        final boolean nested;
        /** The letters of the simple name, for {@link CamelHumpMatcher#mayMatch}. */
        final int letters;
        /** Access flags; -1 until the class header has been read. */
        volatile int access = -1;

        Entry(String simpleName, String qualifiedName, String packageName, String entryName,
              boolean nested) {
            this.simpleName = simpleName;
            this.qualifiedName = qualifiedName;
            this.packageName = packageName;
            this.entryName = entryName;
            this.nested = nested;
            this.letters = CamelHumpMatcher.letters(simpleName);
        }
    }

    private static final String EXPORTS = "META-INF/javadroid-exports.txt";
    private static final int TYPE_CACHE = 256;

    private static final Map<String, JarIndex> CACHE = new ConcurrentHashMap<>();

    private final File jar;
    private final long stamp;
    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, Entry> byQualifiedName = new HashMap<>();
    private final Set<String> packages = new HashSet<>();
    private final Map<String, TypeInfo> types = new LinkedHashMap<String, TypeInfo>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, TypeInfo> eldest) {
            return size() > TYPE_CACHE;
        }
    };
    private JarFile open;
    /** The files that list a Kotlin library's packages. */
    private final List<String> kotlinModules = new ArrayList<>();
    private boolean kotlinRead;
    @Nullable private KotlinLibraryIndex kotlin;

    private JarIndex(File jar, long stamp) {
        this.jar = jar;
        this.stamp = stamp;
    }

    /**
     * The index of {@code jar}, built on first use.
     *
     * @param platformOnly keep only {@code java.*} and {@code javax.*}, as the
     *                     Java SE symbol archive is meant to be read
     */
    @Nullable
    static JarIndex of(@Nullable File jar, boolean platformOnly) {
        if (jar == null || !jar.isFile()) return null;
        String key = jar.getAbsolutePath();
        long stamp = jar.lastModified() * 31 + jar.length();
        JarIndex hit = CACHE.get(key);
        if (hit != null && hit.stamp == stamp) return hit;
        synchronized (JarIndex.class) {
            hit = CACHE.get(key);
            if (hit != null && hit.stamp == stamp) return hit;
            JarIndex built = new JarIndex(jar, stamp);
            try {
                built.readNames(platformOnly);
            } catch (IOException | RuntimeException unreadable) {
                return null;
            }
            JarIndex stale = CACHE.put(key, built);
            if (stale != null) stale.close();
            return built;
        }
    }

    private void readNames(boolean platformOnly) throws IOException {
        try (JarFile archive = new JarFile(jar)) {
            Set<String> exports = readExports(archive);
            Enumeration<JarEntry> all = archive.entries();
            while (all.hasMoreElements()) {
                String path = all.nextElement().getName();
                if (path.startsWith("META-INF/") && path.endsWith(".kotlin_module") && !platformOnly) {
                    kotlinModules.add(path);
                }
                if (!path.endsWith(".class") || path.startsWith("META-INF/")) continue;
                if (platformOnly && !(path.startsWith("java/") || path.startsWith("javax/"))) continue;
                int slash = path.lastIndexOf('/');
                String file = path.substring(slash + 1, path.length() - 6);
                if (file.equals("module-info") || file.equals("package-info")) continue;
                String pkg = slash < 0 ? "" : path.substring(0, slash).replace('/', '.');
                if (exports != null && !exports.contains(pkg)) continue;
                if (isInternalPackage(pkg)) continue;

                boolean nested = file.indexOf('$') >= 0;
                if (nested && hasAnonymousSegment(file)) continue;
                String simple = nested ? file.substring(file.lastIndexOf('$') + 1) : file;
                if (simple.isEmpty()) continue;
                String qualified = (pkg.isEmpty() ? "" : pkg + ".") + file.replace('$', '.');
                Entry entry = new Entry(simple, qualified, pkg, path, nested);
                entries.add(entry);
                byQualifiedName.put(qualified, entry);
                addPackage(pkg);
            }
        }
    }

    private void addPackage(String pkg) {
        while (!pkg.isEmpty() && packages.add(pkg)) {
            int dot = pkg.lastIndexOf('.');
            pkg = dot < 0 ? "" : pkg.substring(0, dot);
        }
    }

    /** {@code Outer$1}, {@code Outer$1Local}: classes with no name to complete. */
    private static boolean hasAnonymousSegment(String file) {
        int from = 0;
        while (true) {
            int dollar = file.indexOf('$', from);
            if (dollar < 0) return false;
            if (dollar + 1 >= file.length() || Character.isDigit(file.charAt(dollar + 1))) return true;
            from = dollar + 1;
        }
    }

    /** Implementation packages nobody is meant to import. */
    static boolean isInternalPackage(String pkg) {
        return pkg.startsWith("sun.") || pkg.startsWith("com.sun.") || pkg.startsWith("jdk.internal")
                || pkg.startsWith("com.android.internal") || pkg.contains(".internal.")
                || pkg.endsWith(".internal");
    }

    @Nullable
    private static Set<String> readExports(JarFile archive) throws IOException {
        JarEntry entry = archive.getJarEntry(EXPORTS);
        if (entry == null) return null;
        Set<String> exports = new HashSet<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                archive.getInputStream(entry), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isEmpty()) exports.add(line);
            }
        }
        return exports;
    }

    @NonNull
    List<Entry> entries() {
        return entries;
    }

    boolean hasPackage(@NonNull String pkg) {
        return packages.contains(pkg);
    }

    @NonNull
    Set<String> packages() {
        return packages;
    }

    boolean contains(@NonNull String qualifiedName) {
        return byQualifiedName.containsKey(qualifiedName);
    }

    @Nullable
    Entry entry(@NonNull String qualifiedName) {
        return byQualifiedName.get(qualifiedName);
    }

    /** The parsed class, or null when the jar has no such class or it cannot be read. */
    @Nullable
    synchronized TypeInfo load(@NonNull String qualifiedName) {
        Entry entry = byQualifiedName.get(qualifiedName);
        if (entry == null) return null;
        TypeInfo hit = types.get(qualifiedName);
        if (hit != null) return hit;
        try (InputStream in = stream(entry)) {
            if (in == null) return null;
            TypeInfo type = ClassFileReader.read(in);
            if (type != null) {
                entry.access = type.modifiers;
                types.put(qualifiedName, type);
            }
            return type;
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    @NonNull
    List<String> kotlinModules() {
        return kotlinModules;
    }

    /** What the jar declares in Kotlin, read on first use; null for a library that is not written in it. */
    @Nullable
    KotlinLibraryIndex kotlin() {
        if (kotlinModules.isEmpty()) return null;
        synchronized (kotlinModules) {
            if (!kotlinRead) {
                kotlinRead = true;
                try {
                    kotlin = KotlinLibraryIndex.read(this);
                } catch (RuntimeException | LinkageError unreadable) {
                    kotlin = null;
                }
            }
            return kotlin;
        }
    }

    /** The contents of one entry, or null when there is none or it cannot be read. */
    @Nullable
    synchronized byte[] bytes(@NonNull String entryName) {
        try {
            if (open == null) open = new JarFile(jar);
            JarEntry entry = open.getJarEntry(entryName);
            if (entry == null) return null;
            try (InputStream in = open.getInputStream(entry)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, (int) entry.getSize()));
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                return out.toByteArray();
            }
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    /** Access flags of the class, read from its header and remembered. */
    synchronized int access(@NonNull Entry entry) {
        int known = entry.access;
        if (known >= 0) return known;
        try (InputStream in = stream(entry)) {
            known = in == null ? 0 : ClassFileReader.readAccess(in) & 0xFFFF;
        } catch (IOException | RuntimeException unreadable) {
            known = 0;
        }
        entry.access = known;
        return known;
    }

    /** One handle, kept open: reopening a large archive per lookup costs more than the lookup. */
    @Nullable
    private InputStream stream(Entry entry) throws IOException {
        if (open == null) open = new JarFile(jar);
        JarEntry je = open.getJarEntry(entry.entryName);
        return je == null ? null : open.getInputStream(je);
    }

    private synchronized void close() {
        if (open != null) {
            try { open.close(); } catch (IOException ignored) { }
            open = null;
        }
    }
}
