package com.ccs.javadroid.project;

import static org.junit.Assert.*;
import com.ccs.javadroid.javase.JavaSeSymbolIndex;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

public class JavaSeSymbolIndexTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private JavaSeSymbolIndex index() throws Exception {
        File jar = tmp.newFile("symbols.jar");
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            writeType(out, "java/sql/Connection", "java/lang/Object", "commit", "()V");
            writeType(out, "java/net/http/HttpClient", "java/lang/Object", "newHttpClient", "()Ljava/net/http/HttpClient;");
            writeType(out, "java/lang/Object", null, "toString", "()Ljava/lang/String;");
            writeType(out, "java/internal/Hidden", "java/lang/Object", "hidden", "()V");
            out.putNextEntry(new JarEntry("META-INF/javadroid-exports.txt"));
            out.write("java.lang\njava.sql\njava.net.http\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return new JavaSeSymbolIndex(jar);
    }

    private void writeType(JarOutputStream jar, String name, String parent, String method, String desc) throws Exception {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, name, null, parent, null);
        writer.visitMethod(Opcodes.ACC_PUBLIC, method, desc, null, null).visitEnd();
        writer.visitEnd();
        jar.putNextEntry(new JarEntry(name + ".class"));
        jar.write(writer.toByteArray()); jar.closeEntry();
    }

    @Test public void findsProjectRuntimeClassesAndImportSegments() throws Exception {
        JavaSeSymbolIndex index = index();
        assertTrue(index.findClasses("Con", 20).contains("java.sql.Connection"));
        assertTrue(index.findImports("java.net.h", 20).contains("http"));
        assertTrue(index.findImports("java.net.http.Http", 20).contains("HttpClient"));
        assertFalse(index.findClasses("Android", 20).contains("android.app.Activity"));
        assertFalse(index.findClasses("Hidden", 20).contains("java.internal.Hidden"));
        assertFalse(index.findImports("java.in", 20).contains("internal"));
    }

    @Test public void resolvesExplicitAndWildcardImportsAndInheritedMethods() throws Exception {
        JavaSeSymbolIndex index = index();
        List<JavaSeSymbolIndex.Member> methods = index.members("Connection", Arrays.asList("java.sql.Connection"), "demo");
        assertTrue(methods.stream().anyMatch(m -> m.name.equals("commit") && m.type.equals("void")));
        assertTrue(methods.stream().anyMatch(m -> m.name.equals("toString")));
        assertTrue(index.members("HttpClient", Arrays.asList("java.net.http.*"), "demo").stream()
                .anyMatch(m -> m.name.equals("newHttpClient") && m.type.equals("java.net.http.HttpClient")));
        assertTrue(index.members("Missing", Arrays.asList("java.sql.*"), "demo").isEmpty());
    }
}
