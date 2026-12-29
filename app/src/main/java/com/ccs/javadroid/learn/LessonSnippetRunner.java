package com.ccs.javadroid.learn;

import android.content.Context;
import android.os.Build;
import android.system.Os;
import android.system.OsConstants;

import com.ccs.javadroid.analysis.ProblemItem;
import com.ccs.javadroid.javase.JavaSeProjectRunner;
import com.ccs.javadroid.tools.compilers.DexRunner;
import com.ccs.javadroid.tools.compilers.ProjectCompiler;
import com.ccs.javadroid.tools.compilers.RunCancellation;

import java.util.List;
import java.util.regex.Pattern;

/** Compiles a lesson example and runs it on the engine the lesson asks for. */
final class LessonSnippetRunner {

    /**
     * The oldest Android whose class library covers what the lessons use.
     *
     * <p>Lessons teach Java 21, and ART examples freely call what
     * {@code android.jar} has. Below this level the device itself may lack
     * those methods, so everything goes to the embedded HotSpot instead, which
     * is the same on every phone.</p>
     */
    private static final int MIN_ART_SDK = 34;

    private static final Pattern EXITS = Pattern.compile("\\.\\s*(?:exit|halt)\\s*\\(");

    private LessonSnippetRunner() {
    }

    static void run(Context context, LessonBlock block, LessonHost.RunCallback callback) {
        if (block == null || !block.isRunnable()) {
            callback.onResult("Error: this example is not executable.");
            return;
        }
        run(context, block.executionText, block.engine, callback);
    }

    /** Runs a complete program or bare statements, which get a {@code main} around them. */
    static void run(Context context, String code, int engine, LessonHost.RunCallback callback) {
        String source = LessonMarkdown.hasMain(code) ? code
                : LessonSnippetSource.wrapStatements(code);
        // A new run of its own: without this a Stop pressed earlier, here or in
        // the editor, would still count and the example would never start.
        RunCancellation.beginRun();
        ProjectCompiler.Callback adapter = new ProjectCompiler.Callback() {
            @Override
            public void onProgress(String message) {
                callback.onProgress(message);
            }

            @Override
            public void onOutput(String chunk) {
                callback.onOutput(chunk);
            }

            @Override
            public void onResult(String output) {
                callback.onResult(output == null ? "" : LessonConsole.tidy(output));
            }

            @Override
            public void onProblems(List<ProblemItem> problems) {
                // The console already receives the ECJ diagnostics as text.
            }
        };
        Context app = context.getApplicationContext();
        // A thread cannot be killed on ART, so a reader's endless loop occupies
        // it until the app restarts. The JVM has a process of its own.
        if (needsJvm(source, engine) || DexRunner.isBusy() && jvmCanLoad()) {
            JavaSeProjectRunner.runSnippet(app, source, adapter);
        } else {
            ProjectCompiler.runJavaSnippet(app, source, adapter);
        }
    }

    /** Whether the code should run on the embedded JVM rather than on ART. */
    static boolean needsJvm(String source, int engine) {
        // System.exit on ART would end the whole app, unsaved work included.
        return (engine == LessonBlock.ENGINE_JVM || Build.VERSION.SDK_INT < MIN_ART_SDK
                || EXITS.matcher(source).find()) && jvmCanLoad();
    }

    /**
     * The bundled runtime's libraries are aligned for 4 KB pages and do not load
     * on a device with 16 KB ones. ART then runs everything: most JVM examples
     * still work there, and the rest at least say what is missing.
     */
    private static boolean jvmCanLoad() {
        return Os.sysconf(OsConstants._SC_PAGESIZE) <= 4096;
    }
}
