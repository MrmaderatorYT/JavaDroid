package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What completion may know beyond the text in the editor: which language the
 * file is in, where it lives, the project around it, and where the system
 * headers are.
 *
 * <p>An instance is cheap and holds no state of its own, so one can be made
 * for every request. Everything read from disk lives in static caches keyed by
 * path and checked against the file's modification time and length: a header
 * is parsed once, not once per keystroke, and the directories are walked at
 * most every couple of seconds.</p>
 */
final class CppWorld {

    /** How long a look at the disk is trusted before it is repeated. */
    private static final long RECHECK_MS = 2_000L;
    private static final long MAX_FILE_BYTES = 1_000_000L;
    private static final int MAX_PROJECT_FILES = 600;
    private static final int MAX_SYSTEM_CLOSURE = 60;
    private static final int MAX_INCLUDE_DEPTH = 5;

    private static final Set<String> C_EXTENSIONS = new HashSet<>(Arrays.asList("c", "h"));
    private static final Set<String> CPP_EXTENSIONS = new HashSet<>(Arrays.asList(
            "c", "h", "cpp", "cc", "cxx", "c++", "hpp", "hh", "hxx", "h++", "inl", "ipp", "tpp"));
    private static final Set<String> HEADER_EXTENSIONS = new HashSet<>(Arrays.asList(
            "h", "hpp", "hh", "hxx", "h++", "inl", "ipp", "tpp", "inc"));
    private static final Set<String> SKIPPED_DIRS = new HashSet<>(Arrays.asList(
            "build", "out", "bin", "obj", "node_modules", "cmake-build-debug",
            "cmake-build-release", "CMakeFiles"));

    /** A parsed file and the state of the file it was parsed from. */
    private static final class Parsed {
        final long stamp;
        @Nullable final CppUnit unit;
        volatile long checkedAt;

        Parsed(long stamp, @Nullable CppUnit unit, long checkedAt) {
            this.stamp = stamp;
            this.unit = unit;
            this.checkedAt = checkedAt;
        }
    }

    /** The C and C++ files under a project root. */
    private static final class Project {
        final File root;
        volatile long scannedAt;
        volatile List<File> files = Collections.emptyList();
        volatile List<File> includeDirs = Collections.emptyList();

        Project(File root) {
            this.root = root;
        }
    }

    /** One entry of a directory, for completing an include path. */
    static final class DirEntry {
        @NonNull final String name;
        final boolean directory;

        DirEntry(@NonNull String name, boolean directory) {
            this.name = name;
            this.directory = directory;
        }
    }

    private static final class Listing {
        final long stamp;
        final List<DirEntry> entries;
        volatile long checkedAt;

        Listing(long stamp, List<DirEntry> entries, long checkedAt) {
            this.stamp = stamp;
            this.entries = entries;
            this.checkedAt = checkedAt;
        }
    }

    private static final class Closure {
        final List<CppUnit> units;
        final long at;

        Closure(List<CppUnit> units, long at) {
            this.units = units;
            this.at = at;
        }
    }

    private static final Map<String, Parsed> UNITS = new ConcurrentHashMap<>();
    private static final Map<String, Project> PROJECTS = new ConcurrentHashMap<>();
    private static final Map<String, Listing> LISTINGS = new ConcurrentHashMap<>();
    private static final Map<String, Closure> CLOSURES = new ConcurrentHashMap<>();
    /** Whether a path names a file; asked often, and the answer rarely changes. */
    private static final Map<String, long[]> EXISTS = new ConcurrentHashMap<>();

    final boolean cpp;
    @Nullable final File currentFile;
    @Nullable final File projectRoot;
    @NonNull final List<File> systemIncludeDirs;

    /**
     * @param cpp               true for a C++ source, false for C; a {@code .h} follows its project
     * @param currentFile       the file being edited, when it has been saved
     * @param projectRoot       the directory whose sources are in view
     * @param systemIncludeDirs where {@code #include <...>} is looked up; may be empty
     */
    CppWorld(boolean cpp, @Nullable File currentFile, @Nullable File projectRoot,
             @NonNull List<File> systemIncludeDirs) {
        this.cpp = cpp;
        this.currentFile = currentFile;
        this.projectRoot = projectRoot != null && projectRoot.isDirectory() ? projectRoot : null;
        this.systemIncludeDirs = systemIncludeDirs;
    }

    /** A world with nothing in it but the buffer and the built-in library. */
    @NonNull
    static CppWorld bare(boolean cpp) {
        return new CppWorld(cpp, null, null, Collections.<File>emptyList());
    }

    /** Drops everything read from disk; the next request reads it again. */
    static void forgetCaches() {
        UNITS.clear();
        PROJECTS.clear();
        LISTINGS.clear();
        CLOSURES.clear();
        EXISTS.clear();
    }

    private static long now() {
        // nanoTime, not SystemClock: nothing here needs Android, which is what
        // lets the engine be tested on a plain JVM.
        return System.nanoTime() / 1_000_000L;
    }

    @Nullable
    File currentDir() {
        return currentFile == null ? null : currentFile.getAbsoluteFile().getParentFile();
    }

    // ── Files ───────────────────────────────────────────────────────────────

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

    /** What a file declares, or null when it cannot be read. */
    @Nullable
    static CppUnit unit(@NonNull File file) {
        String path = file.getAbsolutePath();
        Parsed known = UNITS.get(path);
        long now = now();
        if (known != null && now - known.checkedAt < RECHECK_MS) return known.unit;
        long stamp = file.lastModified() * 31 + file.length();
        if (known != null && known.stamp == stamp) {
            known.checkedAt = now;
            return known.unit;
        }
        CppUnit unit = null;
        if (file.isFile() && file.length() <= MAX_FILE_BYTES) {
            try {
                unit = CppSourceParser.parse(read(file));
                unit.file = file;
            } catch (IOException | RuntimeException unreadable) {
                // Deleted between the listing and the read, or not text at all.
                unit = null;
            }
        }
        if (UNITS.size() > 1500) UNITS.clear();
        UNITS.put(path, new Parsed(stamp, unit, now));
        return unit;
    }

    private static boolean isFile(File f) {
        String path = f.getPath();
        long now = now();
        long[] known = EXISTS.get(path);
        if (known != null && now - known[1] < RECHECK_MS) return known[0] != 0;
        boolean exists = f.isFile();
        if (EXISTS.size() > 4000) EXISTS.clear();
        EXISTS.put(path, new long[] {exists ? 1 : 0, now});
        return exists;
    }

    @NonNull
    static String extension(@NonNull String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static boolean isHeaderName(@NonNull String name) {
        return HEADER_EXTENSIONS.contains(extension(name));
    }

    // ── The project ─────────────────────────────────────────────────────────

    @Nullable
    private Project project() {
        if (projectRoot == null) return null;
        String key = projectRoot.getAbsolutePath();
        Project p = PROJECTS.get(key);
        if (p == null) {
            if (PROJECTS.size() > 8) PROJECTS.clear();
            p = new Project(projectRoot);
            PROJECTS.put(key, p);
        }
        long now = now();
        if (p.scannedAt == 0 || now - p.scannedAt >= RECHECK_MS) {
            synchronized (p) {
                if (p.scannedAt == 0 || now - p.scannedAt >= RECHECK_MS) {
                    List<File> files = new ArrayList<>();
                    List<File> includeDirs = new ArrayList<>();
                    walk(p.root, 0, files, includeDirs);
                    p.files = files;
                    p.includeDirs = includeDirs;
                    p.scannedAt = Math.max(1, now());
                }
            }
        }
        return p;
    }

    private static void walk(File dir, int depth, List<File> files, List<File> includeDirs) {
        if (depth > 8 || files.size() >= MAX_PROJECT_FILES) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        Arrays.sort(children);
        for (File child : children) {
            String name = child.getName();
            if (name.startsWith(".")) continue;
            if (child.isDirectory()) {
                if (SKIPPED_DIRS.contains(name)) continue;
                if (name.equals("include") || name.equals("inc")) includeDirs.add(child);
                walk(child, depth + 1, files, includeDirs);
            } else if (CPP_EXTENSIONS.contains(extension(name)) && files.size() < MAX_PROJECT_FILES) {
                files.add(child);
            }
        }
    }

    /**
     * The project's other source files, parsed. The file in the editor is left
     * out: the buffer is newer than what is on disk.
     */
    @NonNull
    List<CppUnit> projectUnits() {
        Project p = project();
        if (p == null) return Collections.emptyList();
        String self = currentFile == null ? null : currentFile.getAbsolutePath();
        List<CppUnit> out = new ArrayList<>();
        for (File f : p.files) {
            if (!cpp && !C_EXTENSIONS.contains(extension(f.getName()))) continue;
            if (f.getAbsolutePath().equals(self)) continue;
            CppUnit unit = unit(f);
            if (unit != null) out.add(unit);
        }
        return out;
    }

    /** Directories an include path may be relative to, the nearest first. */
    @NonNull
    List<File> quoteRoots() {
        List<File> roots = new ArrayList<>();
        File dir = currentDir();
        if (dir != null) roots.add(dir);
        Project p = project();
        if (p != null) {
            if (dir == null || !dir.equals(p.root.getAbsoluteFile())) roots.add(p.root);
            for (File d : p.includeDirs) {
                if (!roots.contains(d)) roots.add(d);
            }
        }
        return roots;
    }

    // ── Includes ────────────────────────────────────────────────────────────

    /** The file {@code #include "path"} names when written in a file of {@code fromDir}. */
    @Nullable
    File resolveQuoted(@NonNull String path, @Nullable File fromDir) {
        if (path.isEmpty()) return null;
        if (fromDir != null) {
            File f = new File(fromDir, path);
            if (isFile(f)) return f;
        }
        for (File root : quoteRoots()) {
            File f = new File(root, path);
            if (isFile(f)) return f;
        }
        return resolveSystem(path);
    }

    /** The file {@code #include <path>} names, or null. */
    @Nullable
    File resolveSystem(@NonNull String path) {
        if (path.isEmpty()) return null;
        for (File dir : systemIncludeDirs) {
            File f = new File(dir, path);
            if (isFile(f)) return f;
        }
        return null;
    }

    /**
     * The project headers a text reaches through its quoted includes, itself
     * not among them, keyed by path. The system headers named along the way
     * are added to {@code systemIncludes}.
     */
    @NonNull
    Map<String, CppUnit> includedUnits(@NonNull CppUnit buffer, @NonNull Set<String> systemIncludes) {
        Map<String, CppUnit> out = new LinkedHashMap<>();
        follow(buffer, currentDir(), 0, out, systemIncludes);
        if (currentFile != null) out.remove(currentFile.getAbsolutePath());
        return out;
    }

    private void follow(CppUnit unit, @Nullable File dir, int depth, Map<String, CppUnit> out,
                        Set<String> systemIncludes) {
        for (CppUnit.Include include : unit.includes) {
            File target;
            if (include.isSystem()) {
                systemIncludes.add(include.target);
                // Angle brackets may still name a project header under an include directory.
                target = systemIncludeDirs.isEmpty() || resolveSystem(include.path()) == null
                        ? resolveInProject(include.path()) : null;
            } else {
                target = resolveQuoted(include.path(), dir);
                if (target != null && isSystemFile(target)) {
                    systemIncludes.add("<" + include.path() + ">");
                    target = null;
                }
            }
            if (target == null || depth >= MAX_INCLUDE_DEPTH) continue;
            String path = target.getAbsolutePath();
            if (out.containsKey(path)) continue;
            CppUnit included = unit(target);
            if (included == null) continue;
            out.put(path, included);
            follow(included, target.getAbsoluteFile().getParentFile(), depth + 1, out, systemIncludes);
        }
    }

    @Nullable
    private File resolveInProject(String path) {
        for (File root : quoteRoots()) {
            File f = new File(root, path);
            if (isFile(f)) return f;
        }
        return null;
    }

    private boolean isSystemFile(File f) {
        String path = f.getAbsolutePath();
        for (File dir : systemIncludeDirs) {
            if (path.startsWith(dir.getAbsolutePath() + File.separator)) return true;
        }
        return false;
    }

    /**
     * What the system headers behind a set of includes declare, the headers
     * they include in turn among them.
     *
     * <p>Only C headers are read. Their prototypes and macros are within reach
     * of a tolerant parser; libc++ is not, and the built-in tables stand in
     * for it.</p>
     */
    @NonNull
    List<CppUnit> systemUnits(@NonNull Collection<String> includes) {
        if (systemIncludeDirs.isEmpty()) return Collections.emptyList();
        List<CppUnit> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String include : includes) {
            if (include.length() < 3) continue;
            String path = include.substring(1, include.length() - 1);
            if (!path.endsWith(".h")) continue;
            File top = resolveSystem(path);
            if (top == null) continue;
            String key = top.getAbsolutePath();
            Closure closure = CLOSURES.get(key);
            long now = now();
            if (closure == null || now - closure.at > 15 * RECHECK_MS) {
                List<CppUnit> units = new ArrayList<>();
                closure(top, 0, units, new HashSet<String>());
                closure = new Closure(units, now);
                if (CLOSURES.size() > 200) CLOSURES.clear();
                CLOSURES.put(key, closure);
            }
            for (CppUnit u : closure.units) {
                if (u.file != null && seen.add(u.file.getAbsolutePath())) out.add(u);
            }
        }
        return out;
    }

    private void closure(File header, int depth, List<CppUnit> out, Set<String> seen) {
        if (out.size() >= MAX_SYSTEM_CLOSURE || !seen.add(header.getAbsolutePath())) return;
        CppUnit unit = unit(header);
        if (unit == null) return;
        out.add(unit);
        if (depth >= 3) return;
        for (CppUnit.Include include : unit.includes) {
            if (!include.path().endsWith(".h")) continue;
            File next = include.isSystem() ? resolveSystem(include.path())
                    : resolveQuotedSystem(include.path(), header.getParentFile());
            if (next != null) closure(next, depth + 1, out, seen);
        }
    }

    @Nullable
    private File resolveQuotedSystem(String path, @Nullable File dir) {
        if (dir != null) {
            File f = new File(dir, path);
            if (isFile(f)) return f;
        }
        return resolveSystem(path);
    }

    /** The entries of a directory that an include could name: headers and directories. */
    @NonNull
    static List<DirEntry> list(@NonNull File dir) {
        String key = dir.getAbsolutePath();
        Listing known = LISTINGS.get(key);
        long now = now();
        if (known != null && now - known.checkedAt < RECHECK_MS) return known.entries;
        long stamp = dir.lastModified();
        if (known != null && known.stamp == stamp) {
            known.checkedAt = now;
            return known.entries;
        }
        List<DirEntry> entries = new ArrayList<>();
        File[] children = dir.listFiles();
        if (children != null) {
            Arrays.sort(children);
            for (File child : children) {
                String name = child.getName();
                if (name.startsWith(".")) continue;
                entries.add(new DirEntry(name, child.isDirectory()));
            }
        }
        if (LISTINGS.size() > 300) LISTINGS.clear();
        LISTINGS.put(key, new Listing(stamp, entries, now));
        return entries;
    }

    /** How an include in the current file would write the path to {@code header}. */
    @NonNull
    String includePathTo(@NonNull File header) {
        File target = header.getAbsoluteFile();
        File dir = currentDir();
        if (dir == null) dir = projectRoot;
        if (dir == null) return target.getName();
        // Under an include directory the path is written from that directory.
        Project p = project();
        if (p != null) {
            for (File inc : p.includeDirs) {
                String base = inc.getAbsolutePath() + File.separator;
                if (target.getPath().startsWith(base) && !dir.getAbsolutePath().startsWith(base)
                        && !dir.equals(inc.getAbsoluteFile())) {
                    return target.getPath().substring(base.length()).replace(File.separatorChar, '/');
                }
            }
        }
        List<String> from = segments(dir.getAbsoluteFile());
        List<String> to = segments(target);
        int common = 0;
        while (common < from.size() && common < to.size() - 1 && from.get(common).equals(to.get(common))) {
            common++;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = common; i < from.size(); i++) sb.append("../");
        for (int i = common; i < to.size(); i++) {
            if (i > common) sb.append('/');
            sb.append(to.get(i));
        }
        return sb.toString();
    }

    private static List<String> segments(File f) {
        List<String> out = new ArrayList<>();
        for (File at = f; at != null; at = at.getParentFile()) {
            if (!at.getName().isEmpty()) out.add(0, at.getName());
        }
        return out;
    }
}
