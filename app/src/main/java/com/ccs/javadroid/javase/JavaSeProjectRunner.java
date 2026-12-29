package com.ccs.javadroid.javase;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import com.ccs.javadroid.R;
import com.ccs.javadroid.maven.MavenDependencyResolver;
import com.ccs.javadroid.maven.MavenLifecycle;
import com.ccs.javadroid.maven.MavenPaths;
import com.ccs.javadroid.maven.PomModel;
import com.ccs.javadroid.project.ProjectScanner;
import com.ccs.javadroid.tools.compilers.EcjCompiler;
import com.ccs.javadroid.tools.compilers.ProjectCompiler;
import com.ccs.javadroid.tools.compilers.RunConfig;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Java source -> ECJ -> class files -> embedded Java SE 21. */
public final class JavaSeProjectRunner {

    private static final String BOOTSTRAP_CLASS =
            "com.ccs.javadroid.javase.bootstrap.JavaSeBootstrap";
    private static final String MARKER_PREFIX = "\u001eJAVADROID:";
    private static final String COMPILE_OK = MARKER_PREFIX + "COMPILE_OK";
    private static final String COMPILE_FAILED = MARKER_PREFIX + "COMPILE_FAILED";
    private static final String RUN_OK = MARKER_PREFIX + "RUN_OK";
    private static final String RUN_FAILED = MARKER_PREFIX + "RUN_FAILED";

    private static final Pattern MAIN_METHOD = Pattern.compile(
            "(?s)\\bpublic\\s+static\\s+void\\s+main\\s*\\(\\s*"
                    + "(?:java\\.lang\\.)?String\\s*(?:\\[\\s*]|\\.\\.\\.)");
    private static final Pattern PUBLIC_TYPE = Pattern.compile(
            "(?m)\\bpublic\\s+(?:final\\s+|abstract\\s+)?(?:class|record|enum)\\s+(\\w+)");
    private static final Pattern ANY_TYPE = Pattern.compile(
            "(?m)\\b(?:class|record|enum)\\s+(\\w+)");

    private JavaSeProjectRunner() {}

    public static void compileAndRunProject(Context context, File projectRoot, PomModel pom,
                                            ProjectCompiler.Callback rawCallback) {
        final long generation = com.ccs.javadroid.tools.compilers.RunCancellation.current();
        ProjectCompiler.Callback callback = ProjectCompiler.wrapCallback(context, rawCallback);
        com.ccs.javadroid.tools.compilers.RunCancellation.newWorker(() -> prepareProject(context.getApplicationContext(), projectRoot, pom, "compile-run", callback, generation),
                "java-se-project").start();
    }

    public static void compileAndRunTests(Context context, File projectRoot, PomModel pom,
                                          File singleTestFile, ProjectCompiler.Callback rawCallback) {
        final long generation = com.ccs.javadroid.tools.compilers.RunCancellation.current();
        ProjectCompiler.Callback callback = ProjectCompiler.wrapCallback(context, rawCallback);
        com.ccs.javadroid.tools.compilers.RunCancellation.newWorker(() -> prepareProjectTests(context.getApplicationContext(), projectRoot, pom,
                singleTestFile, "compile-test", callback, generation), "java-se-tests").start();
    }

    /** Compiles without running anything; an empty result, or one that is only warnings, is success. */
    public static void compile(Context context, File projectRoot, PomModel pom, boolean tests,
                               ProjectCompiler.Callback rawCallback) {
        final long generation = com.ccs.javadroid.tools.compilers.RunCancellation.current();
        ProjectCompiler.Callback callback = ProjectCompiler.wrapCallback(context, rawCallback);
        Context app = context.getApplicationContext();
        com.ccs.javadroid.tools.compilers.RunCancellation.newWorker(() -> {
            if (tests) prepareProjectTests(app, projectRoot, pom, null, "compile", callback, generation);
            else prepareProject(app, projectRoot, pom, "compile", callback, generation);
        }, "java-se-compile").start();
    }

    public static void runSingleSource(Context context, String sourceCode, File logicalSourceFile,
                                       File projectRoot, ProjectCompiler.Callback rawCallback) {
        final long generation = com.ccs.javadroid.tools.compilers.RunCancellation.current();
        ProjectCompiler.Callback callback = ProjectCompiler.wrapCallback(context, rawCallback);
        com.ccs.javadroid.tools.compilers.RunCancellation.newWorker(() -> prepareSingleSource(context.getApplicationContext(), sourceCode,
                logicalSourceFile, projectRoot, false, false, callback, generation), "java-se-source").start();
    }

    /**
     * Runs a self-contained lesson example outside any project.
     *
     * <p>Compiler warnings are left out: the output is shown, and for exercises
     * compared, as the program's own.</p>
     */
    public static void runSnippet(Context context, String sourceCode, ProjectCompiler.Callback rawCallback) {
        final long generation = com.ccs.javadroid.tools.compilers.RunCancellation.current();
        ProjectCompiler.Callback callback = ProjectCompiler.wrapCallback(context, rawCallback);
        com.ccs.javadroid.tools.compilers.RunCancellation.newWorker(() -> prepareSingleSource(context.getApplicationContext(), sourceCode,
                null, null, false, true, callback, generation), "java-se-snippet").start();
    }

    public static void runSingleTestSource(Context context, String sourceCode, File logicalSourceFile,
                                           File projectRoot, ProjectCompiler.Callback rawCallback) {
        final long generation = com.ccs.javadroid.tools.compilers.RunCancellation.current();
        ProjectCompiler.Callback callback = ProjectCompiler.wrapCallback(context, rawCallback);
        com.ccs.javadroid.tools.compilers.RunCancellation.newWorker(() -> prepareSingleSource(context.getApplicationContext(), sourceCode,
                logicalSourceFile, projectRoot, true, false, callback, generation), "java-se-test-source").start();
    }

    private static boolean current(long generation) {
        return com.ccs.javadroid.tools.compilers.RunCancellation.isCurrent(generation)
                && !com.ccs.javadroid.tools.compilers.RunCancellation.isStopRequested();
    }

    private static void prepareProject(Context context, File projectRoot, PomModel pom, String operation,
                                       ProjectCompiler.Callback callback, long generation) {
        try {
            if (!current(generation)) return;
            List<File> sources = ProjectScanner.listJavaSources(projectRoot);
            boolean kotlin = !ProjectScanner.listKotlinSources(projectRoot).isEmpty();
            if (sources.isEmpty()) {
                ProjectCompiler.postResult(callback, "Error: " + context.getString(
                        kotlin ? R.string.run_kotlin_on_java_se : R.string.javase_no_sources));
                return;
            }
            if (kotlin) {
                ProjectCompiler.postProgress(callback, "⚠ " + context.getString(R.string.run_kotlin_on_java_se));
            }

            File runtime = installRuntime(context, callback);
            if (!current(generation)) return;
            File bootstrap = JavaSeRuntimeManager.ensureBootstrapJar(context);
            File output = MavenPaths.targetClassesDir(projectRoot);
            if (!current(generation)) return;
            deleteRecursive(output);
            if (!output.mkdirs() && !output.isDirectory()) {
                throw new IOException("Cannot create " + output);
            }
            if (!current(generation)) return;
            MavenLifecycle.processResources(projectRoot,
                    line -> ProjectCompiler.postProgress(callback, line));

            List<File> dependencies = MavenDependencyResolver.resolve(projectRoot, pom,
                    line -> ProjectCompiler.postProgress(callback, line));
            String dependencyClasspath = EcjCompiler.classpath(dependencies);
            String runtimeClasspath = joinClasspath(output, dependencyClasspath);
            String mainClass = RunConfig.from(context).mainClass;
            if (mainClass == null) mainClass = resolveMainClass(pom, sources);

            ProjectCompiler.postProgress(callback,
                    context.getString(R.string.javase_compiling));
            if (!current(generation)) return;
            launch(context, runtime, bootstrap, projectRoot, output, operation, mainClass,
                    dependencyClasspath, runtimeClasspath, sources,
                    RunConfig.from(context), false, callback, null, generation);
        } catch (Throwable throwable) {
            ProjectCompiler.postResult(callback, systemError(throwable));
        }
    }

    private static void prepareProjectTests(Context context, File projectRoot, PomModel pom,
                                            File singleTestFile, String operation,
                                            ProjectCompiler.Callback callback, long generation) {
        try {
            if (!current(generation)) return;
            List<File> mainSources = ProjectScanner.listJavaSources(projectRoot);
            List<File> testSources = ProjectScanner.listTestSources(projectRoot);

            Set<File> combinedSources = new HashSet<>(mainSources);
            combinedSources.addAll(testSources);
            if (singleTestFile != null && singleTestFile.isFile()) {
                combinedSources.add(singleTestFile);
            }

            if (combinedSources.isEmpty()) {
                ProjectCompiler.postResult(callback, context.getString(R.string.javase_no_sources));
                return;
            }

            File runtime = installRuntime(context, callback);
            if (!current(generation)) return;
            File bootstrap = JavaSeRuntimeManager.ensureBootstrapJar(context);
            File output = MavenPaths.targetClassesDir(projectRoot);
            if (!current(generation)) return;
            deleteRecursive(output);
            if (!output.mkdirs() && !output.isDirectory()) {
                throw new IOException("Cannot create " + output);
            }
            if (!current(generation)) return;
            MavenLifecycle.processResources(projectRoot,
                    line -> ProjectCompiler.postProgress(callback, line));
            if (!current(generation)) return;
            MavenLifecycle.processTestResources(projectRoot,
                    line -> ProjectCompiler.postProgress(callback, line));

            List<File> dependencies = new ArrayList<>();
            dependencies.addAll(MavenDependencyResolver.resolve(projectRoot, pom,
                    line -> ProjectCompiler.postProgress(callback, line)));
            dependencies.addAll(MavenDependencyResolver.resolveTestScoped(projectRoot, pom,
                    line -> ProjectCompiler.postProgress(callback, line)));

            String dependencyClasspath = EcjCompiler.classpath(dependencies);
            String runtimeClasspath = joinClasspath(output, dependencyClasspath);

            String targetTestClass = "";
            if (singleTestFile != null && singleTestFile.isFile()) {
                try {
                    String text = readUtf8(singleTestFile, 2 * 1024 * 1024);
                    String simple = sourceTypeName(text);
                    String pkg = EcjCompiler.extractPackageName(text);
                    targetTestClass = pkg.isEmpty() ? simple : pkg + "." + simple;
                } catch (Exception ignored) {}
            }

            ProjectCompiler.postProgress(callback, "Compiling main and test sources...");
            if (!current(generation)) return;
            launch(context, runtime, bootstrap, projectRoot, output, operation, targetTestClass,
                    dependencyClasspath, runtimeClasspath, new ArrayList<>(combinedSources),
                    RunConfig.from(context), false, callback, null, generation);
        } catch (Throwable throwable) {
            ProjectCompiler.postResult(callback, systemError(throwable));
        }
    }

    private static void prepareSingleSource(Context context, String sourceCode,
                                            File logicalSourceFile, File projectRoot,
                                            boolean isTest, boolean isSnippet,
                                            ProjectCompiler.Callback callback, long generation) {
        File runDirectory = new File(context.getCacheDir(),
                "java_se_source_" + java.util.UUID.randomUUID());
        try {
            if (!current(generation)) return;
            File runtime = installRuntime(context, callback);
            if (!current(generation)) return;
            File bootstrap = JavaSeRuntimeManager.ensureBootstrapJar(context);
            File output = new File(runDirectory, "classes");
            if (!output.mkdirs() && !output.isDirectory()) {
                throw new IOException("Cannot create " + output);
            }
            String simpleName = sourceTypeName(sourceCode);
            File source = new File(runDirectory, simpleName + ".java");
            EcjCompiler.writeUtf8(source, sourceCode);
            String packageName = EcjCompiler.extractPackageName(sourceCode);
            RunConfig.compiledAs(logicalSourceFile, packageName, source.getName());
            String targetClass = packageName.isEmpty() ? simpleName : packageName + "." + simpleName;
            File workingDirectory = projectRoot != null && projectRoot.isDirectory()
                    ? projectRoot
                    : logicalSourceFile != null && logicalSourceFile.getParentFile() != null
                    ? logicalSourceFile.getParentFile() : runDirectory;

            ProjectCompiler.postProgress(callback,
                    context.getString(R.string.javase_compiling));
            List<File> sources = new ArrayList<>();
            sources.add(source);

            // If inside a project, also include other project java sources so dependencies compile
            if (projectRoot != null && projectRoot.isDirectory()) {
                List<File> projectSources = ProjectScanner.listJavaSources(projectRoot);
                for (File f : projectSources) {
                    if (!f.getName().equals(source.getName())) sources.add(f);
                }
            }

            String operation = isTest ? "compile-test" : "compile-run";
            if (!current(generation)) { deleteRecursive(runDirectory); return; }
            launch(context, runtime, bootstrap, workingDirectory, output, operation, targetClass,
                    "", output.getAbsolutePath(), sources,
                    isSnippet ? RunConfig.none() : RunConfig.from(context), isSnippet, callback,
                    () -> deleteRecursive(runDirectory), generation);
        } catch (Throwable throwable) {
            deleteRecursive(runDirectory);
            ProjectCompiler.postResult(callback, systemError(throwable));
        }
    }

    private static File installRuntime(Context context, ProjectCompiler.Callback callback)
            throws IOException {
        final JavaSeRuntimeManager.Stage[] previousStage = {null};
        final int[] previousPercent = {-1};
        return JavaSeRuntimeManager.ensureInstalled(context, (stage, percent) -> {
            if (stage == previousStage[0] && percent == previousPercent[0]) return;
            previousStage[0] = stage;
            previousPercent[0] = percent;
            String message;
            switch (stage) {
                case VERIFYING:
                    message = context.getString(R.string.javase_runtime_verifying);
                    break;
                case INSTALLING:
                    message = context.getString(R.string.javase_runtime_installing, percent);
                    break;
                case READY:
                default:
                    message = context.getString(R.string.javase_runtime_ready);
                    break;
            }
            ProjectCompiler.postProgress(callback, message);
        });
    }

    private static void launch(Context context, File runtime, File bootstrap,
                               File workingDirectory, File outputDirectory, String operation,
                               String mainClass, String compileClasspath, String runtimeClasspath,
                               List<File> sources, RunConfig runConfig,
                               boolean hideWarnings, ProjectCompiler.Callback callback, Runnable cleanup, long generation) {
        if (!current(generation)) { if (cleanup != null) cleanup.run(); return; }
        JavaSeRunner.Request request = new JavaSeRunner.Request();
        request.runtimeHome = runtime;
        request.workingDirectory = workingDirectory;
        request.environment.putAll(runConfig.env);
        final File swingJar;
        final File symbols;
        final File events;
        try {
            swingJar = com.ccs.javadroid.swing.SwingManager.ensureSwingCompatJar(context);
            symbols = JavaSeAnalysisSymbols.ensure(context);
            events = File.createTempFile("swing-events-", ".txt", context.getCacheDir());
        } catch (IOException error) {
            if (cleanup != null) cleanup.run();
            ProjectCompiler.postResult(callback, systemError(error));
            return;
        }
        if (!current(generation)) {
            events.delete();
            if (cleanup != null) cleanup.run();
            return;
        }
        com.ccs.javadroid.swing.SwingBridge.reset();
        com.ccs.javadroid.swing.SwingBridge.setAppContext(context);
        com.ccs.javadroid.swing.SwingBridge.setEventSink(event -> {
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(events, true)) {
                out.write((event + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException error) { android.util.Log.e("Swing", "Input channel closed", error); }
        });
        final String[] title = {"Swing"};
        final java.util.List<String[]> text = new java.util.ArrayList<>();
        com.ccs.javadroid.swing.SwingOutputParser parser = new com.ccs.javadroid.swing.SwingOutputParser(
                chunk -> ProjectCompiler.postOutput(callback, chunk), record -> {
            if (!com.ccs.javadroid.tools.compilers.RunCancellation.isCurrent(generation)) return;
            try {
                if (record.startsWith("TITLE:")) {
                    title[0] = new String(android.util.Base64.decode(record.substring(6), android.util.Base64.DEFAULT), java.nio.charset.StandardCharsets.UTF_8);
                } else if (record.startsWith("TEXT:")) {
                    if (text.size() < 4096) text.add(record.substring(5).split(":", 5));
                } else if (record.startsWith("CLIPPED_TEXT:")) {
                    if (text.size() < 4096) text.add(record.substring(13).split(":", 9));
                } else if (record.startsWith("FRAME:")) {
                    byte[] bytes = android.util.Base64.decode(record.substring(6), android.util.Base64.DEFAULT);
                    android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || (long) bounds.outWidth * bounds.outHeight > 4_000_000) { text.clear(); return; }
                    android.graphics.Bitmap frame = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (!text.isEmpty()) {
                        frame = frame.copy(android.graphics.Bitmap.Config.ARGB_8888, true);
                        android.graphics.Canvas canvas = new android.graphics.Canvas(frame);
                        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                        paint.setTypeface(android.graphics.Typeface.MONOSPACE);
                        for (String[] command : text) if (command.length == 5 || command.length == 9) {
                            paint.setTextSize(Math.max(8, Math.min(96, Integer.parseInt(command[2]))));
                            paint.setColor(Integer.parseInt(command[3]));
                            canvas.save();
                            if (command.length == 9) {
                                int cx=Integer.parseInt(command[4]),cy=Integer.parseInt(command[5]);
                                canvas.clipRect(cx,cy,cx+Integer.parseInt(command[6]),cy+Integer.parseInt(command[7]));
                            }
                            String value = new String(android.util.Base64.decode(command[command.length-1], android.util.Base64.DEFAULT), java.nio.charset.StandardCharsets.UTF_8);
                            canvas.drawText(value, Integer.parseInt(command[0]), Integer.parseInt(command[1]), paint);
                            canvas.restore();
                        }
                    }
                    text.clear();
                    com.ccs.javadroid.swing.SwingBridge.postFrame(title[0], frame);
                } else if (record.startsWith("INPUT:")) {
                    String[] input = record.substring(6).split(":", 2);
                    if (input.length == 2) com.ccs.javadroid.swing.SwingBridge.showKeyboard(
                            new String(android.util.Base64.decode(input[1], android.util.Base64.DEFAULT), java.nio.charset.StandardCharsets.UTF_8), Boolean.parseBoolean(input[0]));
                } else if (record.equals("CLOSE")) com.ccs.javadroid.swing.SwingBridge.postClose();
            } catch (Exception error) { text.clear(); android.util.Log.e("Swing", "Invalid guest frame", error); }
        });
        request.onOutput = parser::accept;

        File temp = new File(context.getCacheDir(), "java-se-tmp");
        temp.mkdirs();
        int heapMb = Build.SUPPORTED_64_BIT_ABIS.length > 0 ? 256 : 192;
        request.arguments.add("java");
        request.arguments.add("-Xms32m");
        request.arguments.add("-Xmx" + heapMb + "m");
        request.arguments.add("-XX:+UseSerialGC");
        request.arguments.add("-XX:ActiveProcessorCount="
                + Math.max(1, Runtime.getRuntime().availableProcessors()));
        request.arguments.add("--patch-module");
        request.arguments.add("java.desktop=" + swingJar.getAbsolutePath());
        request.arguments.add("--add-reads");
        request.arguments.add("java.desktop=ALL-UNNAMED");
        request.arguments.add("-Djavadroid.swing.events=" + events.getAbsolutePath());
        request.arguments.add("-Djavadroid.swing.symbols=" + symbols.getAbsolutePath());
        request.arguments.add("-Djavadroid.projectDir=" + workingDirectory.getAbsolutePath());
        request.arguments.add("-Djava.awt.headless=true");
        request.arguments.add("-Dfile.encoding=UTF-8");
        request.arguments.add("-Dsun.stdout.encoding=UTF-8");
        request.arguments.add("-Dsun.stderr.encoding=UTF-8");
        request.arguments.add("-Djdk.lang.Process.launchMechanism=FORK");
        request.arguments.add("-Djava.io.tmpdir=" + temp.getAbsolutePath());
        request.arguments.add("-Duser.home=" + workingDirectory.getAbsolutePath());
        if (hideWarnings) request.arguments.add("-Djavadroid.compiler.nowarn=true");
        // Last, so that the user's -Xmx is the one that counts.
        request.arguments.addAll(runConfig.vmOptions);
        if (runConfig.debugger != null) {
            try {
                request.arguments.addAll(runConfig.debugger.vmArguments());
            } catch (IOException error) {
                events.delete();
                if (cleanup != null) cleanup.run();
                ProjectCompiler.postResult(callback, systemError(error));
                return;
            }
            request.arguments.add("-Djavadroid.compiler.debug=true");
        }
        request.arguments.add("-cp");
        request.arguments.add(bootstrap.getAbsolutePath());
        request.arguments.add(BOOTSTRAP_CLASS);
        request.arguments.add(operation != null ? operation : "compile-run");
        request.arguments.add("21");
        request.arguments.add(outputDirectory.getAbsolutePath());
        request.arguments.add(mainClass != null ? mainClass : "");
        request.arguments.add(compileClasspath != null ? compileClasspath : "");
        request.arguments.add(runtimeClasspath);
        request.arguments.add(Integer.toString(sources.size()));
        for (File source : sources) request.arguments.add(source.getAbsolutePath());
        for (String argument : runConfig.args) request.arguments.add(argument);

        if ("compile-test".equals(operation)) {
            ProjectCompiler.postProgress(callback,
                    mainClass != null && !mainClass.isEmpty() ? "Running tests in " + mainClass + "..." : "Running tests...");
        } else if (!"compile".equals(operation)) {
            ProjectCompiler.postProgress(callback,
                    context.getString(R.string.javase_running,
                            mainClass == null || mainClass.isEmpty() ? "main" : mainClass));
        }

        if (!current(generation)) {
            events.delete();
            if (cleanup != null) cleanup.run();
            return;
        }
        JavaSeRunner.launch(context, request, result -> {
            // Off the main thread: it closes a socket.
            if (runConfig.debugger != null) new Thread(runConfig.debugger::programEnded).start();
            try {
                parser.finish();
                if (com.ccs.javadroid.tools.compilers.RunCancellation.isCurrent(generation)) {
                    com.ccs.javadroid.swing.SwingBridge.postClose();
                    com.ccs.javadroid.swing.SwingBridge.setEventSink(null);
                }
                handleResult(context, workingDirectory, result, callback);
            } finally {
                events.delete();
                if (cleanup != null) cleanup.run();
            }
        });
    }

    private static void handleResult(Context context, File projectRoot, JavaSeRunner.Result result,
                                     ProjectCompiler.Callback callback) {
        String raw = result.output != null ? result.output : "";
        boolean compileOk = raw.contains(COMPILE_OK);
        boolean compileFailed = raw.contains(COMPILE_FAILED);
        boolean runFailed = raw.contains(RUN_FAILED);
        boolean runOk = raw.contains(RUN_OK);
        String output = stripMarkers(raw).trim();

        if (compileFailed) {
            String diagnostics = output.isEmpty() ? "ECJ compilation failed" : output;
            ProjectCompiler.postCompileFailure(callback, context, projectRoot, diagnostics, null,
                    "Compilation Error:\n" + diagnostics);
            return;
        }
        if (!compileOk) {
            String detail = result.error != null ? result.error : output;
            ProjectCompiler.postResult(callback, "System Error: "
                    + (detail == null || detail.isEmpty()
                    ? context.getString(R.string.javase_process_died) : detail));
            return;
        }

        ProjectCompiler.postProblems(callback, context, projectRoot, "", null);
        if (runFailed) {
            ProjectCompiler.postResult(callback, output);
        } else if (result.error != null && !runOk && !result.processDied) {
            ProjectCompiler.postResult(callback, "System Error: " + result.error
                    + (output.isEmpty() ? "" : "\n" + output));
        } else if (result.exitCode != 0 && !runOk && !result.processDied) {
            ProjectCompiler.postResult(callback, "System Error: embedded JVM exited with code "
                    + result.exitCode + (output.isEmpty() ? "" : "\n" + output));
        } else {
            // A process death after COMPILE_OK commonly means user code called
            // System.exit. Its output is still a valid completed console run.
            ProjectCompiler.postResult(callback, output);
        }
    }

    private static String stripMarkers(String output) {
        String clean = output.replace(COMPILE_OK, "")
                .replace(COMPILE_FAILED, "")
                .replace(RUN_OK, "")
                .replace(RUN_FAILED, "");
        clean = clean.replaceAll(Pattern.quote(MARKER_PREFIX + "SWING_") + "[^\\r\\n]*", "");
        return clean;
    }

    private static String resolveMainClass(PomModel pom, List<File> sources) {
        if (pom != null) {
            String main = pom.mainClass;
            if (main == null || main.trim().isEmpty()) {
                main = pom.properties.get("mainClass");
                if (main != null) main = pom.resolveProperty(main);
            }
            if (main != null && !main.trim().isEmpty()) return main.trim();
        }
        for (File source : sources) {
            try {
                String text = readUtf8(source, 2 * 1024 * 1024);
                if (!MAIN_METHOD.matcher(text).find()) continue;
                String type = sourceTypeName(text);
                String packageName = EcjCompiler.extractPackageName(text);
                return packageName.isEmpty() ? type : packageName + "." + type;
            } catch (Exception ignored) {}
        }
        return "";
    }

    private static String sourceTypeName(String source) {
        Matcher matcher = PUBLIC_TYPE.matcher(source);
        if (!matcher.find()) matcher = ANY_TYPE.matcher(source);
        return matcher.find(0) ? matcher.group(1) : EcjCompiler.extractClassName(source);
    }

    private static String joinClasspath(File first, String rest) {
        return rest == null || rest.isEmpty() ? first.getAbsolutePath()
                : first.getAbsolutePath() + File.pathSeparator + rest;
    }

    private static String readUtf8(File file, int maxBytes) throws IOException {
        if (file.length() > maxBytes) throw new IOException("Source file is too large");
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return out.toString("UTF-8");
        }
    }

    private static String systemError(Throwable throwable) {
        String message = throwable.getMessage();
        return "System Error: " + (message == null || message.trim().isEmpty()
                ? throwable.getClass().getSimpleName() : message)
                + "\n" + Log.getStackTraceString(throwable);
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        file.delete();
    }
}
