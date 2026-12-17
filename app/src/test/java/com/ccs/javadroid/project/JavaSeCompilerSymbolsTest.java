package com.ccs.javadroid.project;

import static org.junit.Assert.*;
import com.ccs.javadroid.tools.compilers.EcjCompiler;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

public class JavaSeCompilerSymbolsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void usesSymbolsInsteadOfHostJdkAndKeepsRealDiagnostics() throws Exception {
        File jar = tmp.newFile("symbols.jar");
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            type(out, "java/lang/Object", null, false);
            type(out, "java/lang/String", "java/lang/Object", false);
            type(out, "java/lang/Throwable", "java/lang/Object", false);
            type(out, "java/lang/Error", "java/lang/Throwable", false);
            type(out, "java/sql/Connection", "java/lang/Object", true);
            ClassWriter shim = new ClassWriter(0);
            shim.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "javax/swing/JButton", null, "java/lang/Object", null);
            shim.visitMethod(Opcodes.ACC_PUBLIC, "setText", "(Ljava/lang/String;)V", null, null).visitEnd();
            shim.visitEnd();
            out.putNextEntry(new JarEntry("javax/swing/JButton.class"));
            out.write(shim.toByteArray()); out.closeEntry();
        }
        File source = tmp.newFile("Sample.java");
        File classes = tmp.newFolder("out");
        Files.write(source.toPath(), ("import java.sql.Connection; class Sample { Connection c; }")
                .getBytes(StandardCharsets.UTF_8));
        assertNull(EcjCompiler.compileEcjForSymbols(jar, null, classes, "21", source));
        Files.write(source.toPath(), ("import java.sql.Connection; import android.app.Activity; "
                + "class Sample { int x = \"wrong\"; }").getBytes(StandardCharsets.UTF_8));
        String errors = EcjCompiler.compileEcjForSymbols(jar, null, classes, "21", source);
        assertNotNull(errors);
        assertTrue(errors.contains("android cannot be resolved"));
        assertTrue(errors.contains("Type mismatch"));
        Files.write(source.toPath(), ("import javax.swing.JButton; class Sample { JButton b; "
                + "void test() { b.setText(\"yes\"); b.setHorizontalAlignment(0); } }")
                .getBytes(StandardCharsets.UTF_8));
        errors = EcjCompiler.compileEcjForSymbols(jar, null, classes, "21", source);
        assertNotNull(errors);
        assertTrue(errors.contains("setHorizontalAlignment(int) is undefined"));
        assertFalse(errors.contains("setText(java.lang.String) is undefined"));
    }

    private static void type(JarOutputStream jar, String name, String parent, boolean iface) throws Exception {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | (iface ? Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT : 0), name, null, parent, null);
        if (!iface) writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).visitEnd();
        writer.visitEnd();
        jar.putNextEntry(new JarEntry(name + ".class"));
        jar.write(writer.toByteArray()); jar.closeEntry();
    }
}
