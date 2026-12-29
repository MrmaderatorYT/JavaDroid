package com.ccs.javadroid.tools.refactor;

import android.content.Context;

import com.ccs.javadroid.javase.JavaSeAnalysisSymbols;
import com.ccs.javadroid.maven.MavenPaths;
import com.ccs.javadroid.project.LocalLibraries;
import com.ccs.javadroid.project.ProjectRuntime;
import com.ccs.javadroid.project.ProjectScanner;
import com.ccs.javadroid.tools.compilers.D8Dexer;
import com.ccs.javadroid.tools.compilers.EcjCompiler;
import com.ccs.javadroid.tools.compilers.ProjectCompiler;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Everything a refactoring reads: the project's text as the editors have it, and its classpath. */
public final class ProjectSources {

    public final JavaIndex.Platform platform;
    public final Map<File, String> java;
    public final Map<File, String> kotlin;

    private ProjectSources(JavaIndex.Platform platform, Map<File, String> java,
                           Map<File, String> kotlin) {
        this.platform = platform;
        this.java = java;
        this.kotlin = kotlin;
    }

    public String textOf(File file) {
        String text = java.get(file);
        return text != null ? text : kotlin.get(file);
    }

    /**
     * Reads the project.
     *
     * @param open the text of files being edited, which wins over the disk
     */
    public static ProjectSources read(Context context, File root, Map<File, String> open)
            throws Exception {
        Map<File, String> java = new LinkedHashMap<>();
        Map<File, String> kotlin = new LinkedHashMap<>();
        if (root != null) {
            List<File> files = new ArrayList<>(ProjectScanner.listJavaSources(root));
            files.addAll(ProjectScanner.listTestSources(root));
            read(files, open, java);
            files = new ArrayList<>(ProjectScanner.listKotlinSources(root));
            files.addAll(ProjectScanner.listTestKotlinSources(root));
            read(files, open, kotlin);
        }
        // A file opened from outside the source folders is still being edited.
        for (Map.Entry<File, String> e : open.entrySet()) {
            String name = e.getKey().getName();
            if (name.endsWith(".java")) java.putIfAbsent(e.getKey(), e.getValue());
            else if (name.endsWith(".kt") || name.endsWith(".kts")) kotlin.putIfAbsent(e.getKey(), e.getValue());
        }

        List<File> jars = new ArrayList<>();
        if (root != null) {
            jars.addAll(LocalLibraries.list(root));
            File[] cached = MavenPaths.localRepoDir(root).listFiles((dir, name) -> name.endsWith(".jar"));
            if (cached != null) { Arrays.sort(cached); jars.addAll(Arrays.asList(cached)); }
        }
        String classpath = EcjCompiler.classpath(jars);
        JavaIndex.Platform platform = ProjectRuntime.isJavaSe(root)
                ? new JavaIndex.Platform(JavaSeAnalysisSymbols.ensure(context), true, classpath, "21")
                : new JavaIndex.Platform(D8Dexer.ensureAndroidJar(context,
                        new File(context.getCacheDir(), "compile_cache")), false, classpath,
                        ProjectCompiler.javaTarget(context));
        return new ProjectSources(platform, java, kotlin);
    }

    private static void read(List<File> files, Map<File, String> open, Map<File, String> into)
            throws java.io.IOException {
        for (File file : files) {
            String text = open.get(file);
            into.put(file, text != null ? text
                    : new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        }
    }
}
