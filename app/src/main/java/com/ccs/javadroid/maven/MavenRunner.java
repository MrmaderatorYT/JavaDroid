package com.ccs.javadroid.maven;

import android.content.Context;
import android.util.Log;

import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.OutputMode;
import com.ccs.javadroid.project.ProjectScanner;
import com.ccs.javadroid.tools.compilers.D8Dexer;
import com.ccs.javadroid.tools.compilers.DexRunner;
import com.ccs.javadroid.tools.compilers.EcjCompiler;
import com.ccs.javadroid.tools.compilers.KotlinCompiler;
import com.ccs.javadroid.tools.compilers.NativeBuildHelper;
import com.ccs.javadroid.tools.compilers.ProjectCompiler;
import com.ccs.javadroid.tools.compilers.RunConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

/**
 * Handles Maven lifecycle execution phases: compile, package, clean, install, testCompile, testRun.
 */
public final class MavenRunner {

    private MavenRunner() {}

    private static void addKotlinStdlib(Context context, List<File> dependencies) {
        for (File jar : dependencies) {
            if (!jar.isFile()) continue;
            try (java.util.zip.ZipFile archive = new java.util.zip.ZipFile(jar)) {
                if (archive.getEntry("kotlin/Unit.class") != null) return;
            } catch (IOException ignored) {}
        }
        File stdlib = KotlinCompiler.ensureKotlinStdlib(context,
                new File(context.getCacheDir(), "compile_cache"));
        if (stdlib != null && !dependencies.contains(stdlib)) dependencies.add(stdlib);
    }

    /**
     * An empty {@code target/classes} with the resources in it. Everything is
     * compiled each time, so what is left of a deleted class would only be
     * found and run.
     */
    private static File freshClassesDir(File projectRoot) {
        File classes = MavenPaths.targetClassesDir(projectRoot);
        EcjCompiler.deleteRecursive(classes);
        classes.mkdirs();
        MavenLifecycle.processResources(projectRoot, null);
        return classes;
    }

    public static void mavenCompileAndRun(Context context, File projectRoot, PomModel pom,
                                          ProjectCompiler.Callback rawCallback) {
        final ProjectCompiler.Callback callback = wrapCallback(context, rawCallback);
        com.ccs.javadroid.tools.compilers.RunCancellation.newWorker(() -> {
            try {
                D8Dexer.cleanupOldDexDirs(context);

                File androidJar = D8Dexer.ensureAndroidJar(context,
                        new File(context.getCacheDir(), "compile_cache"));
                File outDir = freshClassesDir(projectRoot);

                NativeBuildHelper.cleanupOldJniLibs(context);
                File jniLibsDir = NativeBuildHelper.compileNativeSources(context, projectRoot, callback);

                List<File> depJars = MavenDependencyResolver.resolve(projectRoot, pom,
                        msg -> ProjectCompiler.postProgress(callback, msg));

                com.ccs.javadroid.swing.SwingBridge.setAppContext(context);
                try {
                    File swingCompatJar = com.ccs.javadroid.swing.SwingManager.ensureSwingCompatJar(context);
                    if (swingCompatJar.exists() && !depJars.contains(swingCompatJar)) {
                        depJars.add(swingCompatJar);
                    }
                } catch (Throwable ignored) {}

                if (stopped()) return;

                List<File> javaSources = ProjectScanner.listJavaSources(projectRoot);
                List<File> ktSources = ProjectScanner.listKotlinSources(projectRoot);
                if (javaSources.isEmpty() && ktSources.isEmpty()) {
                    ProjectCompiler.postResult(callback, "Error: "
                            + context.getString(com.ccs.javadroid.R.string.maven_no_sources));
                    return;
                }

                if (!ktSources.isEmpty()) {
                    addKotlinStdlib(context, depJars);
                    boolean ktOk = KotlinCompiler.compileProject(context, projectRoot, ktSources, javaSources, depJars, androidJar, outDir, callback);
                    if (!ktOk) return;
                }

                if (!javaSources.isEmpty()) {
                    String cp = EcjCompiler.classpath(depJars);
                    if (outDir.exists()) {
                        if (!cp.isEmpty()) cp += File.pathSeparator;
                        cp += outDir.getAbsolutePath();
                    }
                    List<File> srcArgs = new ArrayList<>(javaSources);
                    File[] ecjFiles = srcArgs.toArray(new File[0]);

                    String ecjErr = EcjCompiler.compileEcjMulti(androidJar, cp, outDir, javaTarget(context), ecjFiles);
                    if (ecjErr != null) {
                        ProjectCompiler.postCompileFailure(callback, context, projectRoot, ecjErr, null,
                                "Compilation Error:\n" + ecjErr);
                        return;
                    }
                }
                if (stopped()) return;
                ProjectCompiler.postProblems(callback, context, projectRoot, "", null);

                List<Path> classes = new ArrayList<>();
                EcjCompiler.collectClasses(outDir, classes);
                if (classes.isEmpty()) {
                    ProjectCompiler.postResult(callback, "Error: "
                            + context.getString(com.ccs.javadroid.R.string.maven_no_classes));
                    return;
                }

                File dexDir = new File(context.getCacheDir(), "maven_dex_" + System.currentTimeMillis());
                dexDir.mkdirs();

                D8Command.Builder b = D8Command.builder()
                        .setOutput(dexDir.toPath(), OutputMode.DexIndexed)
                        .setMinApiLevel(android.os.Build.VERSION.SDK_INT);
                b.addLibraryFiles(androidJar.toPath());
                for (File j : depJars) {
                    if (j.exists()) b.addProgramFiles(j.toPath());
                }
                List<File> classFiles = new ArrayList<>();
                for (Path c : classes) classFiles.add(c.toFile());
                for (File c : RunConfig.prepareClasses(context, classFiles, androidJar, depJars)) {
                    b.addProgramFiles(c.toPath());
                }
                if (stopped()) return;
                D8.run(b.build());

                String mainClass = RunConfig.from(context).mainClass;
                if (mainClass == null) mainClass = pom.mainClass;
                if (mainClass == null || mainClass.isEmpty()) {
                    mainClass = pom.properties.get("mainClass");
                    if (mainClass != null) mainClass = pom.resolveProperty(mainClass);
                }
                if (mainClass == null || mainClass.isEmpty()) {
                    mainClass = DexRunner.findMainClass(classes);
                }
                if (mainClass == null || mainClass.isEmpty()) {
                    for (Path c : classes) {
                        String name = c.getFileName().toString();
                        if (name.endsWith("Kt.class")) {
                            String rel = outDir.toPath().relativize(c).toString().replace('/', '.').replace('\\', '.');
                            mainClass = rel.substring(0, rel.length() - ".class".length());
                            break;
                        }
                    }
                }
                if (mainClass == null || mainClass.isEmpty()) mainClass = "com.ccs.App";

                ProjectCompiler.postProgress(callback, "Running " + mainClass + "...");
                DexRunner.runDexMain(context, jniLibsDir, dexDir, mainClass, callback,
                        projectRoot, containsSwingSources(javaSources, ktSources));
            } catch (Exception e) {
                ProjectCompiler.postResult(callback, "System Error: " + e.getMessage() + "\n" + Log.getStackTraceString(e));
            }
        }).start();
    }

    private static boolean containsSwingSources(List<File> javaSources, List<File> kotlinSources) {
        for (List<File> sources : java.util.Arrays.asList(javaSources, kotlinSources)) {
            for (File source : sources) {
                try {
                    if (source.length() > 2L * 1024 * 1024) continue;
                    String text = new String(java.nio.file.Files.readAllBytes(source.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                    if (text.contains("javax.swing") || text.contains("java.awt")) return true;
                } catch (IOException ignored) { }
            }
        }
        return false;
    }

    /** @return the jar of what is in {@code target/classes} */
    public static File packageJar(File projectRoot, PomModel pom) throws IOException {
        File classes = MavenPaths.targetClassesDir(projectRoot);
        List<Path> compiled = new ArrayList<>();
        EcjCompiler.collectClasses(classes, compiled);
        String mainClass = pom.mainClass;
        if (mainClass == null || mainClass.isEmpty()) mainClass = DexRunner.findMainClass(compiled);

        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (mainClass != null) manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
        File jar = new File(MavenPaths.targetDir(projectRoot), pom.artifactId + "-" + pom.version + ".jar");
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar), manifest)) {
            addDirectoryToJar(classes, classes, out);
        }
        return jar;
    }

    public static void mavenTestCompile(Context context, File projectRoot, PomModel pom,
                                        ProjectCompiler.Callback rawCallback) {
        final ProjectCompiler.Callback callback = wrapCallback(context, rawCallback);
        com.ccs.javadroid.tools.compilers.RunCancellation.newWorker(() -> {
            try {
                File androidJar = D8Dexer.ensureAndroidJar(context,
                        new File(context.getCacheDir(), "compile_cache"));
                File outDir = MavenPaths.targetTestClassesDir(projectRoot);
                // A deleted test would otherwise still be found there and run.
                EcjCompiler.deleteRecursive(outDir);
                outDir.mkdirs();

                List<File> deps = new ArrayList<>();
                deps.addAll(MavenDependencyResolver.resolve(projectRoot, pom,
                        msg -> ProjectCompiler.postProgress(callback, msg)));
                deps.addAll(MavenDependencyResolver.resolveTestScoped(projectRoot, pom,
                        msg -> ProjectCompiler.postProgress(callback, msg)));

                String cp = EcjCompiler.classpath(deps);
                File classesMain = MavenPaths.targetClassesDir(projectRoot);
                if (!classesMain.exists() || classesMain.list() == null || classesMain.list().length == 0) {
                    ProjectCompiler.postResult(callback, "Error: "
                            + context.getString(com.ccs.javadroid.R.string.maven_compile_first));
                    return;
                }
                if (!cp.isEmpty()) cp += File.pathSeparator;
                cp += classesMain.getAbsolutePath();

                if (stopped()) return;

                List<File> testJava = ProjectScanner.listTestSources(projectRoot);
                List<File> testKt = ProjectScanner.listTestKotlinSources(projectRoot);
                if (testJava.isEmpty() && testKt.isEmpty()) {
                    ProjectCompiler.postResult(callback, context.getString(com.ccs.javadroid.R.string.maven_no_tests));
                    return;
                }

                if (!testKt.isEmpty()) {
                    addKotlinStdlib(context, deps);
                    List<File> allDeps = new ArrayList<>(deps);
                    allDeps.add(classesMain);
                    boolean ktOk = KotlinCompiler.compileProject(context, projectRoot, testKt, testJava, allDeps, androidJar, outDir, callback);
                    if (!ktOk) return;
                }

                if (!testJava.isEmpty()) {
                    if (outDir.exists()) cp += File.pathSeparator + outDir.getAbsolutePath();
                    String ecjErr = EcjCompiler.compileEcjMulti(androidJar, cp, outDir, javaTarget(context),
                            testJava.toArray(new File[0]));
                    if (ecjErr != null) {
                        ProjectCompiler.postCompileFailure(callback, context, projectRoot, ecjErr, null,
                                "Test compile failed:\n" + ecjErr);
                        return;
                    }
                }
                ProjectCompiler.postResult(callback, "");
            } catch (Exception e) {
                ProjectCompiler.postResult(callback, "Error: " + e.getMessage());
            }
        }).start();
    }

    public static void mavenCompileOnly(Context context, File projectRoot, PomModel pom,
                                         ProjectCompiler.Callback callback) throws Exception {
        com.ccs.javadroid.profiler.PerformanceMonitor monitor =
                com.ccs.javadroid.profiler.PerformanceMonitor.get();
        com.ccs.javadroid.profiler.PerformanceMonitor.Timer timer = monitor == null
                ? null : monitor.timer("compile.maven");
        try {
        File androidJar = D8Dexer.ensureAndroidJar(context, new File(context.getCacheDir(), "compile_cache"));
        File outDir = freshClassesDir(projectRoot);

        List<File> depJars = MavenDependencyResolver.resolve(projectRoot, pom,
                msg -> ProjectCompiler.postProgress(callback, msg));
        
        List<File> javaSources = ProjectScanner.listJavaSources(projectRoot);
        List<File> ktSources = ProjectScanner.listKotlinSources(projectRoot);
        if (javaSources.isEmpty() && ktSources.isEmpty()) {
            throw new IllegalStateException(context.getString(com.ccs.javadroid.R.string.maven_no_sources));
        }

        if (!ktSources.isEmpty()) {
            addKotlinStdlib(context, depJars);
            boolean ktOk = KotlinCompiler.compileProject(context, projectRoot, ktSources, javaSources, depJars, androidJar, outDir, callback);
            if (!ktOk) throw new IllegalStateException("Kotlin compilation failed");
        }

        if (!javaSources.isEmpty()) {
            String cp = EcjCompiler.classpath(depJars);
            if (outDir.exists()) {
                if (!cp.isEmpty()) cp += File.pathSeparator;
                cp += outDir.getAbsolutePath();
            }
            String ecjErr = EcjCompiler.compileEcjMulti(androidJar, cp, outDir, javaTarget(context),
                    javaSources.toArray(new File[0]));
            if (ecjErr != null) {
                ProjectCompiler.postProblems(callback, context, projectRoot, ecjErr, null);
                throw new IllegalStateException(ecjErr);
            }
            ProjectCompiler.postProblems(callback, context, projectRoot, "", null);
        }
        } finally {
            if (timer != null) timer.close();
        }
    }

    public static void mavenTestRun(Context context, File projectRoot, PomModel pom, ProjectCompiler.Callback rawCallback) {
        final ProjectCompiler.Callback callback = wrapCallback(context, rawCallback);
        com.ccs.javadroid.tools.compilers.RunCancellation.newWorker(() -> {
            try {
                File androidJar = D8Dexer.ensureAndroidJar(context,
                        new File(context.getCacheDir(), "compile_cache"));

                File classesMain = MavenPaths.targetClassesDir(projectRoot);
                if (!classesMain.exists() || isEmpty(classesMain)) {
                    mavenCompileOnly(context, projectRoot, pom, callback);
                }

                File outDir = MavenPaths.targetTestClassesDir(projectRoot);
                // A deleted test would otherwise still be found there and run.
                EcjCompiler.deleteRecursive(outDir);
                outDir.mkdirs();

                MavenLifecycle.processTestResources(projectRoot,
                        msg -> ProjectCompiler.postProgress(callback, msg));

                List<File> deps = new ArrayList<>();
                deps.addAll(MavenDependencyResolver.resolve(projectRoot, pom,
                        msg -> ProjectCompiler.postProgress(callback, msg)));
                deps.addAll(MavenDependencyResolver.resolveTestScoped(projectRoot, pom,
                        msg -> ProjectCompiler.postProgress(callback, msg)));

                String cp = EcjCompiler.classpath(deps);
                if (!classesMain.exists()) classesMain.mkdirs();
                if (!cp.isEmpty()) cp += File.pathSeparator;
                cp += classesMain.getAbsolutePath();

                if (stopped()) return;

                List<File> testJava = ProjectScanner.listTestSources(projectRoot);
                List<File> testKt = ProjectScanner.listTestKotlinSources(projectRoot);
                if (testJava.isEmpty() && testKt.isEmpty()) {
                    ProjectCompiler.postResult(callback, "No tests found in src/test/java or src/test/kotlin");
                    return;
                }

                ProjectCompiler.postProgress(callback, "Compiling test sources...");
                if (!testKt.isEmpty()) {
                    addKotlinStdlib(context, deps);
                    List<File> allDeps = new ArrayList<>(deps);
                    allDeps.add(classesMain);
                    boolean ktOk = KotlinCompiler.compileProject(context, projectRoot, testKt, testJava, allDeps, androidJar, outDir, callback);
                    if (!ktOk) return;
                }

                if (!testJava.isEmpty()) {
                    String testCp = cp;
                    if (outDir.exists()) testCp += File.pathSeparator + outDir.getAbsolutePath();
                    String ecjErr = EcjCompiler.compileEcjMulti(androidJar, testCp, outDir, javaTarget(context),
                            testJava.toArray(new File[0]));
                    if (ecjErr != null) {
                        ProjectCompiler.postCompileFailure(callback, context, projectRoot, ecjErr, null,
                                "Test compilation failed:\n" + ecjErr);
                        return;
                    }
                }
                if (stopped()) return;
                ProjectCompiler.postProgress(callback, "Test sources compiled successfully.");

                List<Path> allClasses = new ArrayList<>();
                EcjCompiler.collectClasses(classesMain, allClasses);
                EcjCompiler.collectClasses(outDir, allClasses);

                if (allClasses.isEmpty()) {
                    ProjectCompiler.postResult(callback, "No .class files found for dexing.");
                    return;
                }

                ProjectCompiler.postProgress(callback, "Dexing test classes...");
                File dexDir = new File(context.getCacheDir(), "maven_test_dex_" + System.currentTimeMillis());
                dexDir.mkdirs();

                D8Command.Builder b = D8Command.builder()
                        .setOutput(dexDir.toPath(), OutputMode.DexIndexed)
                        .setMinApiLevel(android.os.Build.VERSION.SDK_INT);
                b.addLibraryFiles(androidJar.toPath());
                for (File j : deps) {
                    if (j.exists()) b.addProgramFiles(j.toPath());
                }
                List<File> classFiles = new ArrayList<>();
                for (Path c : allClasses) classFiles.add(c.toFile());
                for (File c : RunConfig.prepareClasses(context, classFiles, androidJar, deps)) {
                    b.addProgramFiles(c.toPath());
                }
                if (stopped()) return;
                D8.run(b.build());

                if (stopped()) return;
                ProjectCompiler.postProgress(callback, "Running tests...");
                MavenTestRunner.runTests(context, dexDir, outDir, classesMain, deps, androidJar,
                        new MavenTestRunner.Callback() {
                            @Override public void onProgress(String line) {
                                ProjectCompiler.postProgress(callback, line);
                            }
                            @Override public void onResult(String output) {
                                ProjectCompiler.postResult(callback, output);
                            }
                            @Override public void onTestResults(
                                    List<MavenTestRunner.TestClassResult> results, int totalTests,
                                    int passedTests, int failedTests, int skippedTests,
                                    long durationMs) {
                                ProjectCompiler.postTestResults(callback, results, totalTests,
                                        passedTests, failedTests, skippedTests, durationMs);
                            }
                        });
            } catch (Exception e) {
                ProjectCompiler.postResult(callback, "Test execution failed: " + e.getMessage() + "\n"
                        + Log.getStackTraceString(e));
            }
        }).start();
    }

    /**
     * Whether the user has asked this run to stop.
     *
     * <p>Checked between phases rather than inside them: ECJ and D8 are opaque
     * CPU-bound calls that will not notice an interrupt, so the boundary is the
     * only place a build can be abandoned. Nothing is posted here — Stop has
     * already put its own line on the console, and the generation bump means
     * anything this run said afterwards would be dropped anyway.</p>
     */
    private static boolean stopped() {
        return com.ccs.javadroid.tools.compilers.RunCancellation.isStopRequested();
    }

    private static boolean isEmpty(File dir) {
        File[] files = dir.listFiles();
        return files == null || files.length == 0;
    }

    private static void addDirectoryToJar(File root, File source, JarOutputStream jos)
            throws IOException {
        File[] files = source.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) {
                addDirectoryToJar(root, f, jos);
            } else {
                String rel = root.toPath().relativize(f.toPath()).toString().replace('\\', '/');
                jos.putNextEntry(new JarEntry(rel));
                try (FileInputStream in = new FileInputStream(f)) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) != -1) jos.write(buf, 0, n);
                }
                jos.closeEntry();
            }
        }
    }

    private static String javaTarget(Context ctx) {
        try {
            return com.ccs.javadroid.project.ProjectJdk.forOpenProject(ctx);
        } catch (Throwable t) {
            return com.ccs.javadroid.util.AppPreferences.JAVA_8;
        }
    }

    private static ProjectCompiler.Callback wrapCallback(Context context, ProjectCompiler.Callback original) {
        return ProjectCompiler.wrapCallback(context, original);
    }
}
