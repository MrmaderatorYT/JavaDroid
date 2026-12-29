package com.ccs.javadroid.debug;

import org.objectweb.asm.ClassReader;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Superclasses, read from class files without loading any.
 *
 * <p>Rewriting a method means working out its stack frames again, and where two
 * branches meet that takes the common superclass of what they leave behind.
 * Answering {@code Object} every time, which is the usual shortcut, produces
 * classes the verifier rejects as soon as the value is used as anything else.</p>
 */
final class ClassHierarchy implements Closeable {

    private static final String OBJECT = "java/lang/Object";

    private final Map<String, File> classes;
    private final List<ZipFile> jars = new ArrayList<>();
    /** The superclass, or {@code Object} for an interface and anything unknown. */
    private final Map<String, String> parents = new HashMap<>();

    /** @param classes the program's own class files, by internal name */
    ClassHierarchy(Map<String, File> classes, List<File> libraries) {
        this.classes = classes;
        for (File jar : libraries) {
            try {
                if (jar != null && jar.isFile()) jars.add(new ZipFile(jar));
            } catch (IOException unreadable) {
                // The compiler accepted it, or did without.
            }
        }
    }

    String common(String a, String b) {
        if (a.equals(b)) return a;
        Set<String> line = new LinkedHashSet<>();
        for (String c = a; c != null; c = parent(c)) if (!line.add(c)) break;
        for (String c = b; c != null; c = parent(c)) if (line.contains(c)) return c;
        return OBJECT;
    }

    private String parent(String name) {
        if (name.equals(OBJECT)) return null;
        String known = parents.get(name);
        if (known != null) return known;
        String found = OBJECT;
        try (InputStream in = open(name)) {
            if (in != null) {
                ClassReader reader = new ClassReader(in);
                boolean isInterface = (reader.getAccess() & org.objectweb.asm.Opcodes.ACC_INTERFACE) != 0;
                if (!isInterface && reader.getSuperName() != null) found = reader.getSuperName();
            }
        } catch (IOException | RuntimeException unreadable) {
            // Treated as unknown.
        }
        parents.put(name, found);
        return found;
    }

    private InputStream open(String name) throws IOException {
        File file = classes.get(name);
        if (file != null) return new java.io.FileInputStream(file);
        String path = name + ".class";
        for (ZipFile jar : jars) {
            ZipEntry entry = jar.getEntry(path);
            if (entry != null) return jar.getInputStream(entry);
        }
        return null;
    }

    @Override public void close() {
        for (ZipFile jar : jars) {
            try {
                jar.close();
            } catch (IOException ignored) {
                // Read-only; nothing is lost.
            }
        }
    }
}
