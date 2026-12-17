package com.ccs.javadroid.javase;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** Reads JDK class metadata without loading Java SE classes into Android's VM. */
public final class JavaSeSymbolIndex {
    public static final class Member {
        public final String name, label, type;
        public final boolean method;
        Member(String name, String label, String type, boolean method) {
            this.name = name; this.label = label; this.type = type; this.method = method;
        }
    }
    private final File jar;
    public JavaSeSymbolIndex(File jar) { this.jar = jar; }

    public List<String> findClasses(String prefix, int limit) throws IOException {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        try (JarFile archive = new JarFile(jar)) {
            Set<String> exports = readExports(archive);
            Enumeration<JarEntry> entries = archive.entries();
            while (entries.hasMoreElements() && result.size() < limit) {
                JarEntry entry = entries.nextElement();
                String path = entry.getName();
                if (!(path.startsWith("java/") || path.startsWith("javax/"))
                        || !path.endsWith(".class") || path.contains("$")) continue;
                if (!exported(exports, path)) continue;
                String simple = path.substring(path.lastIndexOf('/') + 1, path.length() - 6);
                if (!simple.toLowerCase(Locale.ROOT).startsWith(lower)) continue;
                if ((readClass(archive, entry).getAccess() & Opcodes.ACC_PUBLIC) != 0)
                    result.add(path.substring(0, path.length() - 6).replace('/', '.'));
            }
        }
        Collections.sort(result);
        return result;
    }

    /** Package and class candidates under the qualified text in an import. */
    public List<String> findImports(String qualifiedPrefix, int limit) throws IOException {
        Set<String> found = new java.util.TreeSet<>();
        int dot = qualifiedPrefix.lastIndexOf('.');
        String parent = dot < 0 ? "" : qualifiedPrefix.substring(0, dot + 1);
        String tail = qualifiedPrefix.substring(dot + 1);
        try (JarFile archive = new JarFile(jar)) {
            Set<String> exports = readExports(archive);
            Enumeration<JarEntry> entries = archive.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!(name.startsWith("java/") || name.startsWith("javax/"))
                        || !name.endsWith(".class") || name.contains("$")) continue;
                if (!exported(exports, name)) continue;
                String fqn = name.substring(0, name.length() - 6).replace('/', '.');
                if (!fqn.startsWith(parent)) continue;
                String rest = fqn.substring(parent.length());
                int next = rest.indexOf('.');
                String segment = next < 0 ? rest : rest.substring(0, next);
                if (!segment.startsWith(tail)) continue;
                if (next < 0 && (readClass(archive, entry).getAccess() & Opcodes.ACC_PUBLIC) == 0) continue;
                found.add(segment);
            }
        }
        List<String> out = new ArrayList<>(found);
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    public List<Member> members(String type, List<String> imports, String currentPackage) throws IOException {
        try (JarFile archive = new JarFile(jar)) {
            String resolved = resolve(archive, type, imports, currentPackage);
            if (resolved == null) return Collections.emptyList();
            Map<String, Member> result = new LinkedHashMap<>();
            collect(archive, resolved.replace('.', '/'), result, new HashSet<>());
            return new ArrayList<>(result.values());
        }
    }

    private static String resolve(JarFile jar, String type, List<String> imports, String pkg) {
        int generic = type.indexOf('<');
        if (generic >= 0) type = type.substring(0, generic);
        type = type.trim();
        if (exists(jar, type)) return type;
        for (String imp : imports) {
            if (imp.endsWith("." + type) && exists(jar, imp)) return imp;
        }
        if (pkg != null && exists(jar, pkg + "." + type)) return pkg + "." + type;
        if (exists(jar, "java.lang." + type)) return "java.lang." + type;
        for (String imp : imports) {
            if (imp.endsWith(".*")) {
                String candidate = imp.substring(0, imp.length() - 1) + type;
                if (exists(jar, candidate)) return candidate;
            }
        }
        return null;
    }

    private static boolean exists(JarFile jar, String fqn) {
        return jar.getJarEntry(fqn.replace('.', '/') + ".class") != null;
    }

    private static void collect(JarFile jar, String internal, Map<String, Member> result,
                                Set<String> visited) throws IOException {
        if (internal == null || !visited.add(internal)) return;
        JarEntry entry = jar.getJarEntry(internal + ".class");
        if (entry == null) return;
        ClassReader reader = readClass(jar, entry);
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if ((access & Opcodes.ACC_PUBLIC) == 0 || name.startsWith("<")
                        || (access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0) return null;
                Type[] args = Type.getArgumentTypes(desc);
                StringBuilder label = new StringBuilder(name).append('(');
                for (int i = 0; i < args.length; i++) {
                    if (i > 0) label.append(", ");
                    label.append(args[i].getClassName());
                }
                label.append(')');
                result.putIfAbsent(name + desc, new Member(name, label.toString(),
                        Type.getReturnType(desc).getClassName(), true));
                return null;
            }
            @Override public FieldVisitor visitField(int access, String name, String desc,
                    String signature, Object value) {
                if ((access & Opcodes.ACC_PUBLIC) != 0 && (access & Opcodes.ACC_SYNTHETIC) == 0)
                    result.putIfAbsent("field:" + name,
                            new Member(name, name, Type.getType(desc).getClassName(), false));
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        collect(jar, reader.getSuperName(), result, visited);
        for (String iface : reader.getInterfaces()) collect(jar, iface, result, visited);
    }

    private static ClassReader readClass(JarFile jar, JarEntry entry) throws IOException {
        try (InputStream in = jar.getInputStream(entry)) { return new ClassReader(in); }
    }

    private static Set<String> readExports(JarFile jar) throws IOException {
        JarEntry entry = jar.getJarEntry("META-INF/javadroid-exports.txt");
        if (entry == null) return null;
        Set<String> exports = new HashSet<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                jar.getInputStream(entry), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) if (!line.isEmpty()) exports.add(line);
        }
        return exports;
    }

    private static boolean exported(Set<String> exports, String classPath) {
        int slash = classPath.lastIndexOf('/');
        return exports == null || (slash >= 0 && exports.contains(classPath.substring(0, slash).replace('/', '.')));
    }
}
