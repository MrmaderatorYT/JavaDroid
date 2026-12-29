package com.ccs.javadroid.tools.compilers;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.ccs.javadroid.R;
import com.ccs.javadroid.analysis.ProblemItem;
import com.ccs.javadroid.analysis.StaticAnalyzer;
import com.ccs.javadroid.maven.MavenDependencyResolver;
import com.ccs.javadroid.maven.MavenPaths;
import com.ccs.javadroid.maven.MavenRunner;
import com.ccs.javadroid.maven.PomModel;
import com.ccs.javadroid.maven.PomParser;
import com.ccs.javadroid.javase.JavaSeProjectRunner;
import com.ccs.javadroid.project.ProjectScanner;
import com.ccs.javadroid.util.AppPreferences;

import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.OutputMode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Facade for compilation (ECJ + D8), Maven projects, native building, and running.
 */
public final class ProjectCompiler {

    private static final Object SNIPPET_CACHE_LOCK = new Object();

    public interface Callback {
        void onProgress(String message);
        void onResult(String output);
        void onProblems(List<ProblemItem> problems);

        /**
         * A chunk of the program's own output, as it is produced.
         *
         * <p>{@link #onResult} arrives only once the program has finished, which
         * is too late for anything interactive: a prompt would appear after the
         * answer was needed. Default-implemented so the callers that only want
         * the finished output keep compiling.</p>
         */
        default void onOutput(String chunk) { }

        /**
         * The test run's own objects, not its printed form.
         *
         * <p>{@link #onResult} carries the report as text, which is what the
         * console shows. The tree needs the real {@code Throwable}s to resolve a
         * failure to a file and a line, and re-parsing the text throws exactly
         * that away. Default-implemented so non-test callers are unaffected.</p>
         */
        default void onTestResults(List<com.ccs.javadroid.maven.MavenTestRunner.TestClassResult> results,
                                   int totalTests, int passedTests, int failedTests,
                                   int skippedTests, long durationMs) { }
    }

    /** Delivers structured test results on the main thread. */
    public static void postTestResults(Callback callback,
                                       List<com.ccs.javadroid.maven.MavenTestRunner.TestClassResult> results,
                                       int totalTests, int passedTests, int failedTests,
                                       int skippedTests, long durationMs) {
        if (callback == null) return;
        new Handler(Looper.getMainLooper()).post(() -> callback.onTestResults(
                results, totalTests, passedTests, failedTests, skippedTests, durationMs));
    }

    /** Delivers a chunk of program output on the main thread. */
    public static void postOutput(Callback callback, String chunk) {
        if (callback == null || chunk == null || chunk.isEmpty()) return;
        new Handler(Looper.getMainLooper()).post(() -> callback.onOutput(chunk));
    }

    private ProjectCompiler() {}

    /**
     * Stop the current run, whichever phase it is in.
     *
     * <p>Only the execution phase can be killed outright — the Java SE guest
     * process by signal, an ART program by interrupt. A build or a test sweep
     * has to notice {@link RunCancellation#isStopRequested()} and unwind, and a
     * program that ignores interrupts will not stop at all. What the generation
     * bump inside {@code requestStop} guarantees is the part the user can see:
     * nothing from the abandoned run reaches the console again.</p>
     */
    public static void stopCurrent() {
        RunCancellation.requestStop();
        DexRunner.stop();
        com.ccs.javadroid.javase.JavaSeRunner.stopCurrent();
        com.ccs.javadroid.swing.SwingBridge.reset();
        ConsoleInputHolder.end();
    }

    /**
     * Лише ECJ (без D8), для фонового аналізу. Викликати не з головного потоку.
     */
    public static List<ProblemItem> ecjProblemsForSource(Context context, String sourceCode,
                                                         File logicalFile) {
        try {
            if (sourceCode == null || sourceCode.trim().isEmpty()) {
                return new ArrayList<>();
            }
            String className = EcjCompiler.extractClassName(sourceCode);
            File cacheDir = new File(context.getCacheDir(), "live_compile_cache");
            if (!cacheDir.exists()) cacheDir.mkdirs();
            File srcFile = new File(cacheDir, className + ".java");
            File androidJar = D8Dexer.ensureAndroidJar(context, cacheDir);
            EcjCompiler.writeUtf8(srcFile, sourceCode);
            String ecjErr = EcjCompiler.compileEcj(androidJar, null, cacheDir, javaTarget(context), srcFile);
            if (ecjErr == null) {
                return new ArrayList<>();
            }
            return EcjProblemParser.remapToLogicalFile(
                    EcjProblemParser.parse(ecjErr, null), logicalFile);
        } catch (Exception e) {
            // Returning an empty list here makes "the compiler could not run" look
            // exactly like "this file is fine", which is how a broken analysis
            // stayed invisible. Say so instead.
            android.util.Log.w("ProjectCompiler", "live analysis failed for " + logicalFile, e);
            List<ProblemItem> failed = new ArrayList<>(1);
            String reason = e.getMessage() != null && !e.getMessage().trim().isEmpty()
                    ? e.getMessage() : e.getClass().getSimpleName();
            failed.add(new ProblemItem(ProblemItem.Severity.WARNING,
                    context != null
                            ? context.getString(R.string.problems_analysis_failed, reason)
                            : "Could not analyse this file: " + reason,
                    logicalFile, 1));
            return failed;
        }
    }

    public static String javaTarget(Context ctx) {
        try {
            return com.ccs.javadroid.project.ProjectJdk.forOpenProject(ctx);
        } catch (Throwable t) {
            return AppPreferences.JAVA_8;
        }
    }

    public static void runSingleSource(Context context, String sourceCode, Callback callback) {
        runSingleSource(context, sourceCode, null, null, callback);
    }

    /**
     * Компілює і запускає самодостатній Java-приклад з матеріалів.
     */
    public static void runJavaSnippet(Context context, String sourceCode, Callback rawCallback) {
        final Callback callback = wrapCallback(context, rawCallback);
        RunCancellation.newWorker(() -> {
            File runDir = null;
            try {
                postProgress(callback, context.getString(R.string.lesson_compiling));
                File snippetRoot = new File(context.getCacheDir(), "lesson_snippets");
                File androidJar;
                synchronized (SNIPPET_CACHE_LOCK) {
                    androidJar = D8Dexer.ensureAndroidJar(context, snippetRoot);
                }

                String className = EcjCompiler.extractClassName(sourceCode);
                runDir = new File(snippetRoot,
                        "run_" + System.currentTimeMillis() + "_" + Thread.currentThread().getId());
                if (!runDir.mkdirs() && !runDir.isDirectory()) {
                    throw new IOException("Cannot create snippet directory: " + runDir);
                }

                File srcFile = new File(runDir, className + ".java");
                EcjCompiler.writeUtf8(srcFile, sourceCode);
                String ecjErr = EcjCompiler.compileEcj(androidJar, null, runDir, AppPreferences.JAVA_21, srcFile);
                if (ecjErr != null) {
                    postResult(callback, "Compilation Error:\n" + ecjErr);
                    return;
                }
                postProblems(callback, context, null, "", null);

                File classFile = EcjCompiler.findClassFile(runDir, className);
                if (classFile == null) {
                    postResult(callback, "Error: " + className + ".class not found.");
                    return;
                }

                List<File> classFiles = EcjCompiler.findAllClassFiles(runDir);
                File dexDir = new File(runDir, "dex");
                if (!dexDir.mkdirs() && !dexDir.isDirectory()) {
                    throw new IOException("Cannot create snippet dex directory: " + dexDir);
                }
                postProgress(callback, context.getString(R.string.lesson_dexing));
                D8Dexer.runD8Dex(androidJar, dexDir, classFiles);

                String fqName = classFile.getAbsolutePath()
                        .substring(runDir.getAbsolutePath().length() + 1)
                        .replace(".class", "")
                        .replace('/', '.');
                postProgress(callback, context.getString(R.string.lesson_executing));
                DexRunner.runSnippetMain(context, dexDir, fqName, callback);
            } catch (Exception e) {
                postResult(callback, "System Error: " + e.getMessage() + "\n"
                        + Log.getStackTraceString(e));
            } finally {
                if (runDir != null) {
                    EcjCompiler.deleteRecursive(runDir);
                }
            }
        }, "lesson-snippet").start();
    }

    /**
     * Компілює та запускає ОДИН файл (.java або .kt) як окремий процес.
     */
    public static void runSingleSource(Context context, String sourceCode, File logicalSourceFile, File projectRoot,
                                       Callback rawCallback) {
        final Callback callback = wrapCallback(context, rawCallback);
        RunCancellation.newWorker(() -> {
            try {
                boolean isKotlin = logicalSourceFile != null && logicalSourceFile.getName().toLowerCase(Locale.ROOT).endsWith(".kt");
                String className = EcjCompiler.extractClassName(sourceCode);
                File cacheDir = new File(context.getCacheDir(), "compile_cache");
                if (!cacheDir.exists()) cacheDir.mkdirs();

                File androidJar = D8Dexer.ensureAndroidJar(context, cacheDir);
                File dexDir = new File(cacheDir, "dex");
                if (!dexDir.exists()) {
                    dexDir.mkdirs();
                } else {
                    File[] oldFiles = dexDir.listFiles();
                    if (oldFiles != null) {
                        for (File f : oldFiles) f.delete();
                    }
                }

                if (isKotlin) {
                    postProgress(callback, "Compiling Kotlin source...");
                    cleanKotlinCache(cacheDir);

                    File srcFile = new File(cacheDir, className + ".kt");
                    EcjCompiler.writeUtf8(srcFile, sourceCode);

                    RunConfig.compiledAs(logicalSourceFile,
                            com.ccs.javadroid.debug.SourceKey.packageOf(sourceCode), srcFile.getName());

                    long compileStarted = android.os.SystemClock.elapsedRealtimeNanos();
                    List<File> classFiles = KotlinCompiler.compile(srcFile, logicalSourceFile, projectRoot,
                            cacheDir, androidJar, className, callback, context);
                    recordPerformanceDuration("compile.kotlin", compileStarted);
                    if (classFiles == null || classFiles.isEmpty()) {
                        return;
                    }

                    File stdlib = KotlinCompiler.ensureKotlinStdlib(context, cacheDir);
                    List<File> libraries = new ArrayList<>();
                    if (stdlib != null && stdlib.exists()) libraries.add(stdlib);
                    long dexStarted = android.os.SystemClock.elapsedRealtimeNanos();
                    List<File> allFiles = new ArrayList<>(RunConfig.prepareClasses(context, classFiles,
                            androidJar, libraries));
                    allFiles.addAll(libraries);
                    D8Dexer.runD8Dex(androidJar, dexDir, allFiles);
                    recordPerformanceDuration("compile.d8", dexStarted);

                    String runClassName = null;
                    for (File cf : classFiles) {
                        String name = cf.getName().replace(".class", "");
                        if (name.equals(className + "Kt")) {
                            String relative = cacheDir.toURI().relativize(cf.toURI()).getPath();
                            runClassName = relative.replace(".class", "").replace('/', '.');
                            break;
                        }
                    }
                    if (runClassName == null) {
                        for (File cf : classFiles) {
                            String name = cf.getName().replace(".class", "");
                            if (name.equals(className)) {
                                String relative = cacheDir.toURI().relativize(cf.toURI()).getPath();
                                runClassName = relative.replace(".class", "").replace('/', '.');
                                break;
                            }
                        }
                    }
                    if (runClassName == null) {
                        File directKt = new File(cacheDir, className + "Kt.class");
                        if (directKt.exists()) {
                            runClassName = className + "Kt";
                        } else {
                            File directClass = new File(cacheDir, className + ".class");
                            if (directClass.exists()) {
                                runClassName = className;
                            }
                        }
                    }

                    if (runClassName == null) {
                        postResult(callback, "Kotlin Error: no runnable class found. " +
                                "Ensure the file has a `fun main()` or a `class` with a companion main.");
                        return;
                    }
                    DexRunner.runDexMain(context, null, dexDir, runClassName, callback);
                } else {
                    // Keep this run's output isolated, including anonymous/inner listener classes.
                    File sourceDir = new File(cacheDir, "single_" + java.util.UUID.randomUUID());
                    if (!sourceDir.mkdirs()) throw new java.io.IOException("Cannot create source output directory");
                    try {
                        File srcFile = new File(sourceDir, className + ".java");
                        EcjCompiler.writeUtf8(srcFile, sourceCode);

                        com.ccs.javadroid.swing.SwingBridge.setAppContext(context);
                        File swingCompatJar = null;
                        List<File> libraries = libraries(projectRoot);
                        if (sourceCode.contains("javax.swing") || sourceCode.contains("java.awt")) {
                            try {
                                swingCompatJar = com.ccs.javadroid.swing.SwingManager.ensureSwingCompatJar(context);
                                libraries.add(swingCompatJar);
                            } catch (Throwable ignored) {}
                        }

                        long compileStarted = android.os.SystemClock.elapsedRealtimeNanos();
                        String packageName = EcjCompiler.extractPackageName(sourceCode);
                        RunConfig.compiledAs(logicalSourceFile, packageName, srcFile.getName());
                        String ecjErr = EcjCompiler.compileEcjFile(androidJar, EcjCompiler.classpath(libraries),
                                projectRoot == null ? null : sourceRoot(logicalSourceFile, packageName),
                                sourceDir, javaTarget(context), srcFile);
                        recordPerformanceDuration("compile.java", compileStarted);
                        if (ecjErr != null) {
                            postCompileFailure(callback, context, null, ecjErr, logicalSourceFile,
                                    "Compilation Error:\n" + ecjErr);
                            return;
                        }
                        postProblems(callback, context, null, "", logicalSourceFile);

                        File classFile = EcjCompiler.findClassFile(sourceDir, className);
                        if (classFile == null) {
                            postResult(callback, "Error: " + className + ".class not found.");
                            return;
                        }

                        long dexStarted = android.os.SystemClock.elapsedRealtimeNanos();
                        List<File> d8Inputs = new ArrayList<>(RunConfig.prepareClasses(context,
                                EcjCompiler.findAllClassFiles(sourceDir), androidJar, libraries));
                        d8Inputs.addAll(libraries);
                        D8Dexer.runD8Dex(androidJar, dexDir, d8Inputs);
                        recordPerformanceDuration("compile.d8", dexStarted);
                        String fqName = classFile.getAbsolutePath()
                                .substring(sourceDir.getAbsolutePath().length() + 1)
                                .replace(".class", "")
                                .replace('/', '.');
                        DexRunner.runDexMain(context, null, dexDir, fqName, callback, projectRoot, swingCompatJar != null);
                    } finally {
                        EcjCompiler.deleteRecursive(sourceDir);
                    }
                }
            } catch (ClassNotFoundException e) {
                postResult(callback, "Error: Kotlin compiler library not integrated. Please verify kotlin-compiler-embeddable in build.gradle.");
            } catch (Exception e) {
                postResult(callback, "System Error: " + e.getMessage() + "\n" + Log.getStackTraceString(e));
            }
        }).start();
    }

    /** Archives a project without a build file keeps in {@code libs/}. */
    private static List<File> libraries(File projectRoot) {
        List<File> out = new ArrayList<>();
        File[] jars = projectRoot == null ? null : new File(projectRoot, "libs").listFiles(
                f -> f.getName().toLowerCase(Locale.ROOT).endsWith(".jar"));
        if (jars != null) java.util.Collections.addAll(out, jars);
        return out;
    }

    /** The folder a file's package begins in, or null when it is not where its package says. */
    private static File sourceRoot(File file, String packageName) {
        File dir = file == null ? null : file.getParentFile();
        if (packageName.isEmpty()) return dir;
        String[] parts = packageName.split("\\.");
        for (int i = parts.length - 1; i >= 0 && dir != null; i--) {
            if (!dir.getName().equals(parts[i])) return null;
            dir = dir.getParentFile();
        }
        return dir;
    }

    /**
     * Виконує .class байти напряму: конвертує у DEX та запускає main().
     */
    public static void runClassBytes(Context context, String className, byte[] classBytes,
                                      Callback rawCallback) {
        // Wrapped like every other run entry point, so Stop retires this one's
        // output too rather than letting it surface in the next run's console.
        final Callback callback = wrapCallback(context, rawCallback);
        try {
            File cacheDir = new File(context.getCacheDir(), "bytecode_run_" + System.currentTimeMillis());
            if (!cacheDir.exists()) cacheDir.mkdirs();

            File classFile = new File(cacheDir, className.replace('.', '/') + ".class");
            classFile.getParentFile().mkdirs();
            try (FileOutputStream fos = new FileOutputStream(classFile)) {
                fos.write(classBytes);
            }

            File androidJar = D8Dexer.ensureAndroidJar(context, cacheDir);
            File dexDir = new File(cacheDir, "dex");
            if (!dexDir.exists()) dexDir.mkdirs();

            postProgress(callback, "Converting .class → DEX…");
            D8Dexer.runD8Dex(androidJar, dexDir, classFile);

            postProgress(callback, "Running " + className + "…");
            DexRunner.runDexMain(context, null, dexDir, className, callback);
        } catch (Exception e) {
            postResult(callback, "Error: " + e.getMessage() + "\n" + Log.getStackTraceString(e));
        }
    }

    private static void recordPerformanceDuration(String name, long startedNanos) {
        com.ccs.javadroid.profiler.PerformanceMonitor monitor =
                com.ccs.javadroid.profiler.PerformanceMonitor.get();
        if (monitor != null) monitor.recordDuration(name,
                android.os.SystemClock.elapsedRealtimeNanos() - startedNanos);
    }

    public static void mavenCompileAndRun(Context context, File projectRoot, PomModel pom, Callback callback) {
        MavenRunner.mavenCompileAndRun(context, projectRoot, pom, callback);
    }

    public static void javaSeCompileAndRun(Context context, File projectRoot, PomModel pom,
                                           Callback callback) {
        JavaSeProjectRunner.compileAndRunProject(context, projectRoot, pom, callback);
    }

    public static void javaSeTestRun(Context context, File projectRoot, PomModel pom,
                                     File singleTestFile, Callback callback) {
        JavaSeProjectRunner.compileAndRunTests(context, projectRoot, pom, singleTestFile, callback);
    }

    public static void runJavaSeSingleSource(Context context, String sourceCode,
                                             File logicalSourceFile, File projectRoot,
                                             Callback callback) {
        JavaSeProjectRunner.runSingleSource(context, sourceCode, logicalSourceFile,
                projectRoot, callback);
    }

    public static void runJavaSeSingleTestSource(Context context, String sourceCode,
                                                 File logicalSourceFile, File projectRoot,
                                                 Callback callback) {
        JavaSeProjectRunner.runSingleTestSource(context, sourceCode, logicalSourceFile,
                projectRoot, callback);
    }

    public static void mavenTestCompile(Context context, File projectRoot, PomModel pom, Callback callback) {
        MavenRunner.mavenTestCompile(context, projectRoot, pom, callback);
    }

    public static void mavenTestRun(Context context, File projectRoot, PomModel pom, Callback callback) {
        MavenRunner.mavenTestRun(context, projectRoot, pom, callback);
    }

    // ── Bytecode viewer (ECJ → .class) ────────────────────

    public static final class BytecodeCompileResult {
        public final File classFile;
        public final String errorMessage;

        public BytecodeCompileResult(File classFile, String errorMessage) {
            this.classFile = classFile;
            this.errorMessage = errorMessage;
        }
    }

    public static BytecodeCompileResult compileForBytecodeView(Context context, File javaFile,
            String sourceText, File projectRoot) {
        try {
            File outDir = new File(context.getCacheDir(), "bytecode_view");
            EcjCompiler.deleteRecursive(outDir);
            outDir.mkdirs();
            File srcFile = new File(outDir, javaFile.getName());
            EcjCompiler.writeUtf8(srcFile, sourceText);
            File androidJar = D8Dexer.ensureAndroidJar(context, new File(context.getCacheDir(), "compile_cache"));
            String cp = "";
            if (projectRoot != null && new File(projectRoot, "pom.xml").exists()) {
                PomModel pom = PomParser.parse(MavenPaths.pomFile(projectRoot));
                List<File> deps = MavenDependencyResolver.resolve(projectRoot, pom, null);
                cp = EcjCompiler.classpath(deps);
                File tc = MavenPaths.targetClassesDir(projectRoot);
                if (tc.exists()) {
                    if (!cp.isEmpty()) cp += File.pathSeparator;
                    cp += tc.getAbsolutePath();
                }
            }
            String ecjErr = EcjCompiler.compileEcj(androidJar, cp, outDir, javaTarget(context), srcFile);
            if (ecjErr != null) {
                return new BytecodeCompileResult(null, ecjErr.trim());
            }
            File classFile = EcjCompiler.findCompiledClass(outDir, sourceText);
            if (classFile == null || !classFile.exists()) {
                return new BytecodeCompileResult(null, "No .class output (check package and class name).");
            }
            return new BytecodeCompileResult(classFile, null);
        } catch (Exception e) {
            String msg = e.getMessage();
            return new BytecodeCompileResult(null, msg != null ? msg : "compile error");
        }
    }

    public static List<File> compileKotlinPublic(File srcFile, File projectRoot, File cacheDir, File androidJar, String className, Callback callback, Context context) {
        return KotlinCompiler.compile(srcFile, projectRoot, cacheDir, androidJar, className, callback, context);
    }

    public static void postProgress(Callback cb, String msg) {
        if (cb == null) return;
        new Handler(Looper.getMainLooper()).post(() -> cb.onProgress(msg));
    }

    public static void postResult(Callback cb, String r) {
        if (cb == null) return;
        new Handler(Looper.getMainLooper()).post(() -> cb.onResult(r));
    }

    public static List<ProblemItem> buildProblemsList(Context ctx, File projectRoot, String ecjErr, File remapSourceFile) {
        List<ProblemItem> problems = new ArrayList<>(EcjProblemParser.remapToLogicalFile(
                EcjProblemParser.parse(ecjErr, projectRoot), remapSourceFile));
        if (projectRoot != null) {
            List<File> sources = ProjectScanner.listJavaSources(projectRoot);
            problems.addAll(StaticAnalyzer.analyze(ctx, projectRoot, sources));
        }
        return problems;
    }

    public static void postCompileFailure(Callback cb, Context ctx, File projectRoot, String ecjErr,
                                          File remapSourceFile, String fullResultText) {
        if (cb == null) return;
        final List<ProblemItem> toPost = buildProblemsList(ctx, projectRoot, ecjErr, remapSourceFile);
        new Handler(Looper.getMainLooper()).post(() -> {
            cb.onProblems(toPost);
            cb.onResult(fullResultText);
        });
    }

    public static void postProblems(Callback cb, Context ctx, File projectRoot, String ecjErr,
                                    File remapSourceFile) {
        if (cb == null) return;
        final List<ProblemItem> toPost = buildProblemsList(ctx, projectRoot, ecjErr, remapSourceFile);
        new Handler(Looper.getMainLooper()).post(() -> cb.onProblems(toPost));
    }

    public static Callback wrapCallback(Context context, Callback original) {
        if (original == null) return null;
        // The run this callback belongs to. Stop bumps the generation, so a
        // thread that outlives its own run — a loop that ignored the interrupt —
        // can no longer print into whatever the user started next.
        final long generation = RunCancellation.current();
        return new Callback() {
            private boolean superseded() {
                return !RunCancellation.isCurrent(generation);
            }

            @Override
            public void onProgress(String message) {
                if (superseded()) return;
                if (context != null) {
                    try {
                        if (new AppPreferences(context).isVerboseLoggingEnabled()) {
                            Log.d("JavaDroidConsole", message);
                        }
                    } catch (Throwable ignored) {}
                }
                original.onProgress(message);
            }

            @Override
            public void onResult(String output) {
                if (superseded()) return;
                if (context != null) {
                    try {
                        if (new AppPreferences(context).isVerboseLoggingEnabled()) {
                            Log.d("JavaDroidConsole", output);
                        }
                    } catch (Throwable ignored) {}
                }
                original.onResult(output);
            }

            @Override
            public void onOutput(String chunk) {
                // Forwarded explicitly: this wrapper is an anonymous class, so
                // anything it does not override falls back to the interface
                // default — and for onOutput that default is to drop the text.
                if (superseded()) return;
                original.onOutput(chunk);
            }

            @Override
            public void onProblems(List<ProblemItem> problems) {
                if (superseded()) return;
                original.onProblems(problems);
            }

            @Override
            public void onTestResults(List<com.ccs.javadroid.maven.MavenTestRunner.TestClassResult> results,
                                      int totalTests, int passedTests, int failedTests,
                                      int skippedTests, long durationMs) {
                if (superseded()) return;
                original.onTestResults(results, totalTests, passedTests, failedTests,
                        skippedTests, durationMs);
            }
        };
    }

    public static boolean downloadFile(String urlStr, File dest, int connectTimeout, int readTimeout) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setConnectTimeout(connectTimeout);
        c.setReadTimeout(readTimeout);
        c.setRequestMethod("GET");
        try {
            int code = c.getResponseCode();
            if (code != 200) {
                c.disconnect();
                return false;
            }
            try (InputStream in = c.getInputStream();
                 FileOutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            return true;
        } finally {
            c.disconnect();
        }
    }

    public static String extractClassNamePublic(String source) {
        return EcjCompiler.extractClassName(source);
    }

    public static File ensureAndroidJarPublic(Context context, File cacheDir) throws Exception {
        return D8Dexer.ensureAndroidJar(context, cacheDir);
    }

    public static void writeUtf8Public(File f, String s) throws Exception {
        EcjCompiler.writeUtf8(f, s);
    }

    public static String compileEcjPublic(File androidJar, String classpath, File outDir,
                                          String javaTarget, File... srcFiles) {
        return EcjCompiler.compileEcj(androidJar, classpath, outDir, javaTarget, srcFiles);
    }

    public static File findClassFilePublic(File dir, String className) {
        return EcjCompiler.findClassFile(dir, className);
    }

    public static void runD8DexPublic(File androidJar, File dexDir, List<File> classFiles) throws Exception {
        D8Dexer.runD8Dex(androidJar, dexDir, classFiles);
    }

    public static void runD8DexPublic(File androidJar, File dexDir, File classFile) throws Exception {
        D8Dexer.runD8Dex(androidJar, dexDir, classFile);
    }

    private static void cleanKotlinCache(File cacheDir) {
        File[] files = cacheDir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            if (name.equals("android.jar") || name.equals("dex")) continue;
            if (name.startsWith("kotlin-stdlib") && name.endsWith(".jar")) continue;
            if (name.equals("kotlin_plugin_root")) continue;
            if (name.endsWith(".class") || name.endsWith(".kt")) {
                if (!f.delete()) Log.w("KotlinCompiler", "Could not delete " + f);
                continue;
            }
            if (f.isDirectory()) {
                EcjCompiler.deleteRecursive(f);
            }
        }
    }
}
