package com.ccs.javadroid.analysis;

import android.content.Context;

import com.ccs.javadroid.R;
import com.ccs.javadroid.javase.JavaSeAnalysisSymbols;
import com.ccs.javadroid.maven.MavenPaths;
import com.ccs.javadroid.project.LocalLibraries;
import com.ccs.javadroid.project.ProjectScanner;
import com.ccs.javadroid.tools.compilers.EcjCompiler;
import com.ccs.javadroid.tools.compilers.EcjProblemParser;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Live ECJ diagnostics against the bundled Java SE image, without launching a guest JVM. */
public final class JavaSeLiveAnalysis {
    private JavaSeLiveAnalysis() {}

    public static List<ProblemItem> analyze(Context context, File root, File logicalFile, String source) {
        File work = null;
        try {
            File symbols = JavaSeAnalysisSymbols.ensure(context);
            File parent = new File(context.getCacheDir(), "javase-live");
            if (!parent.isDirectory() && !parent.mkdirs()) throw new java.io.IOException("Cannot create " + parent);
            work = java.nio.file.Files.createTempDirectory(parent.toPath(), "analysis-").toFile();
            File src = new File(work, logicalFile.getName());
            EcjCompiler.writeUtf8(src, source);
            List<File> sources = new ArrayList<>();
            sources.add(src);
            for (File file : ProjectScanner.listJavaSources(root)) {
                if (!file.equals(logicalFile)) sources.add(file);
            }
            List<File> dependencies = new ArrayList<>(LocalLibraries.list(root));
            File[] cached = MavenPaths.localRepoDir(root).listFiles((dir, name) -> name.endsWith(".jar"));
            if (cached != null) { Arrays.sort(cached); dependencies.addAll(Arrays.asList(cached)); }
            String errors = EcjCompiler.compileEcjForSymbols(symbols, EcjCompiler.classpath(dependencies),
                    work, "21", sources.toArray(new File[0]));
            if (errors == null) return new ArrayList<>();
            List<ProblemItem> active = new ArrayList<>();
            for (ProblemItem item : EcjProblemParser.parse(errors, root)) {
                if (item.file == null || EcjProblemParser.sameFile(item.file, src)) {
                    active.add(new ProblemItem(item.severity, item.message, logicalFile, item.line));
                }
            }
            return active;
        } catch (Exception e) {
            String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            List<ProblemItem> failed = new ArrayList<>();
            failed.add(new ProblemItem(ProblemItem.Severity.WARNING,
                    context.getString(R.string.problems_analysis_failed, message), logicalFile, 1));
            return failed;
        } finally {
            if (work != null) EcjCompiler.deleteRecursive(work);
        }
    }
}
