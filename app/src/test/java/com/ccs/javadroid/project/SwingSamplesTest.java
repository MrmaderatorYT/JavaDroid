package com.ccs.javadroid.project;

import static org.junit.Assert.*;

import org.junit.Test;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.PrintWriter;
import java.io.StringWriter;
import org.eclipse.jdt.internal.compiler.batch.Main;

/** Exercises the same Java source that the sample-project factory writes. */
public class SwingSamplesTest {
    private interface Check { void run(Class<?> main) throws Exception; }

    private void withSample(String id, Check check) throws Exception {
        SampleRegistry.SampleItem item = SampleRegistry.get(id);
        assertNotNull(item);
        assertEquals("Main", item.mainClassName);
        Path dir = Files.createTempDirectory("javadroid-swing-sample");
        try {
            Path source = dir.resolve("Main.java");
            Files.write(source, item.sourceCode.getBytes(StandardCharsets.UTF_8));
            StringWriter diagnostics = new StringWriter();
            Main compiler = new Main(new PrintWriter(diagnostics), new PrintWriter(diagnostics), false, null, null);
            boolean compiled = compiler.compile(new String[]{
                    "-source", "17", "-target", "17", "-proc:none", "-encoding", "UTF-8",
                    // Not the app's own, which has a javax.swing.Icon for the Kotlin compiler.
                    "-classpath", dir.toString(), "-d", dir.toString(), source.toString()});
            assertTrue("Sample failed to compile: " + diagnostics, compiled);
            try (URLClassLoader loader = new URLClassLoader(new URL[]{dir.toUri().toURL()}, null)) {
                check.run(loader.loadClass("com.example.sample.Main"));
            }
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(dir)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (Exception ex) { throw new RuntimeException(ex); }
                });
            }
        }
    }

    private Method method(Class<?> cls, String name, Class<?>... args) throws Exception {
        Method method = cls.getDeclaredMethod(name, args);
        method.setAccessible(true);
        return method;
    }

    @Test public void calculatorPerformsOperationsAndRejectsZeroDivision() throws Exception {
        withSample("swing_calculator", cls -> {
            Method calculate = method(cls, "calculate", double.class, double.class, String.class);
            assertEquals(5.0, (Double) calculate.invoke(null, 2.0, 3.0, "+"), 0.0);
            assertEquals(6.0, (Double) calculate.invoke(null, 2.0, 3.0, "*"), 0.0);
            assertEquals(-1.0, (Double) calculate.invoke(null, 2.0, 3.0, "-"), 0.0);
            assertEquals(2.0, (Double) calculate.invoke(null, 6.0, 3.0, "/"), 0.0);
            try { calculate.invoke(null, 6.0, 0.0, "/"); fail("Division by zero must be rejected"); }
            catch (InvocationTargetException ex) { assertTrue(ex.getCause() instanceof IllegalArgumentException); }
        });
    }

    @Test public void contactFormValidatesAndTrimsFields() throws Exception {
        withSample("swing_form", cls -> {
            Method validate = method(cls, "validate", String.class, String.class);
            assertEquals("Please enter your name.", validate.invoke(null, "  ", "a@b"));
            assertEquals("Enter an email such as name@example.com.", validate.invoke(null, "Ada", "bad"));
            assertEquals("Enter an email such as name@example.com.", validate.invoke(null, "Ada", "a\t@b"));
            assertEquals("Hello, Ada!", validate.invoke(null, " Ada ", " ada@example.com "));
        });
    }

    @Test public void notepadRoundTripsUtf8AndPreservesLineBreaks() throws Exception {
        withSample("swing_notepad", cls -> {
            File file = File.createTempFile("javadroid-note", ".txt");
            try {
                String text = "Перша нотатка\nSecond line\n";
                method(cls, "save", File.class, String.class).invoke(null, file, text);
                assertEquals(text, method(cls, "load", File.class).invoke(null, file));
            } finally { Files.deleteIfExists(file.toPath()); }
        });
    }
}
