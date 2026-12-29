package com.ccs.javadroid.learn;

import android.content.Context;

import com.ccs.javadroid.maven.MavenPaths;
import com.ccs.javadroid.project.BuildSystem;
import com.ccs.javadroid.project.ProjectCreator;
import com.ccs.javadroid.project.ProjectRuntime;
import com.ccs.javadroid.project.ProjectTemplates;
import com.ccs.javadroid.util.AppPreferences;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Перетворює приклад з уроку на звичайний Maven-проєкт, який запускається так само. */
final class LessonProject {

    private static final Pattern PUBLIC_TYPE = Pattern.compile(
            "(?m)^\\s*public\\s+(?:(?:final|abstract|sealed)\\s+)*"
                    + "(?:class|record|enum|interface)\\s+(\\w+)");
    private static final Pattern PACKAGE = Pattern.compile("(?m)^package\\s+([\\w.]+)\\s*;");

    private static final String MAIN = "Main";

    private LessonProject() {
    }

    /** Повна програма: сам приклад або його рядки всередині {@code main}. */
    static String source(String code) {
        return LessonMarkdown.hasMain(code) ? code
                : LessonSnippetSource.wrapStatements(code, MAIN);
    }

    /** Ім'я класу з {@code main} разом із пакетом. */
    static String mainClass(String source) {
        Matcher type = PUBLIC_TYPE.matcher(source);
        String name = type.find() ? type.group(1) : MAIN;
        Matcher pack = PACKAGE.matcher(source);
        return pack.find() ? pack.group(1) + "." + name : name;
    }

    /** Вільна назва проєкту для уроку. */
    static String suggestName(Context context, Lesson lesson) {
        String base = ProjectTemplates.sanitizeName(lesson.id).replace('-', '_');
        String name = base;
        for (int i = 2; exists(context, name); i++) name = base + "_" + i;
        return name;
    }

    static boolean exists(Context context, String name) {
        return MavenPaths.projectDir(context, name).exists();
    }

    /** Створює проєкт і повертає його корінь. Не для головного потоку. */
    static File create(Context context, String name, String source, int engine) throws Exception {
        ProjectCreator.Request request = new ProjectCreator.Request();
        request.template = ProjectTemplates.Template.JAVA;
        request.buildSystem = BuildSystem.Kind.MAVEN;
        request.name = name;
        request.javaTarget = AppPreferences.JAVA_21;
        request.runtimeMode = LessonSnippetRunner.needsJvm(source, engine)
                ? ProjectRuntime.Mode.JAVA_SE_21 : ProjectRuntime.Mode.ART;
        File root = ProjectCreator.create(context, request).root;
        putSource(root, source);
        return root;
    }

    static File sourceFile(File root, String source) {
        return new File(root, "src/main/java/" + mainClass(source).replace('.', '/') + ".java");
    }

    /** Кладе приклад на місце програми, яку створив шаблон. */
    static void putSource(File root, String source) throws IOException {
        removeTemplate(new File(root, "src/main/java"));
        removeTemplate(new File(root, "src/test/java"));
        File file = sourceFile(root, source);
        Files.createDirectories(file.getParentFile().toPath());
        write(file, source);

        File pom = new File(root, "pom.xml");
        String xml = new String(Files.readAllBytes(pom.toPath()), StandardCharsets.UTF_8);
        write(pom, xml.replaceFirst("<mainClass>[^<]*</mainClass>",
                "<mainClass>" + mainClass(source) + "</mainClass>"));
    }

    /** Прибирає вміст теки, яку щойно створив шаблон, але не саму теку. */
    private static void removeTemplate(File folder) throws IOException {
        File[] children = folder.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) removeTemplate(child);
            Files.delete(child.toPath());
        }
    }

    private static void write(File file, String text) throws IOException {
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }
}
