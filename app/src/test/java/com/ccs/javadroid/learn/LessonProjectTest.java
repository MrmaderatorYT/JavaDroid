package com.ccs.javadroid.learn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;


public class LessonProjectTest {

    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    private static void write(File file, String text) throws Exception {
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void theExampleReplacesTheTemplateProgram() throws Exception {
        File root = temporary.getRoot();
        write(new File(root, "src/main/java/com/ccs/demo/App.java"), "class App {}");
        write(new File(root, "src/test/java/com/ccs/demo/AppTest.java"), "class AppTest {}");
        write(new File(root, "pom.xml"),
                "<a>1</a><mainClass>com.ccs.demo.App</mainClass><b>2</b>");
        String source = LessonProject.source("System.out.println(1);");
        LessonProject.putSource(root, source);

        assertEquals(source, read(new File(root, "src/main/java/Main.java")));
        assertEquals("<a>1</a><mainClass>Main</mainClass><b>2</b>",
                read(new File(root, "pom.xml")));
        assertFalse(new File(root, "src/main/java/com").exists());
        assertEquals(0, new File(root, "src/test/java").list().length);
    }

    @Test
    public void theFileIsNamedAfterThePublicClass() {
        assertEquals("Bank", LessonProject.mainClass("record Money(int x) {}\n"
                + "public final class Bank { public static void main(String[] a) {} }"));
        assertEquals("shop.Main", LessonProject.mainClass("package shop;\n\n"
                + "public class Main { public static void main(String[] a) {} }"));
        assertEquals(new File("root", "src/main/java/shop/Main.java"), LessonProject.sourceFile(
                new File("root"), "package shop;\npublic class Main {}"));
    }

    @Test
    public void everyExampleOfTheCourseMakesAProgram() throws Exception {
        File folder = new File("src/main/assets/courses/lessons/java");
        if (!folder.isDirectory()) folder = new File("app", folder.getPath());
        int checked = 0;
        for (File file : folder.listFiles()) {
            for (LessonBlock block : LessonMarkdown.parse(read(file)).blocks) {
                if (!block.isRunnable()) continue;
                String source = LessonProject.source(block.executionText);
                String name = LessonProject.mainClass(source);
                assertTrue(file.getName() + ": " + name,
                        source.contains("class " + name.substring(name.lastIndexOf('.') + 1)));
                assertFalse(file.getName(), !LessonMarkdown.hasMain(block.executionText)
                        && block.executionText.matches(
                        "(?sm).*^\\s*(final |abstract |sealed )*(class|record|enum|interface) Main\\b.*"));
                checked++;
            }
        }
        assertTrue(checked > 1000);
    }
}
