package com.ccs.javadroid.run;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.ccs.javadroid.R;
import com.ccs.javadroid.analysis.ProblemItem;
import com.ccs.javadroid.debug.DebugSession;
import com.ccs.javadroid.javase.JavaSeProjectRunner;
import com.ccs.javadroid.maven.MavenDependencyResolver;
import com.ccs.javadroid.maven.MavenLifecycle;
import com.ccs.javadroid.maven.MavenPaths;
import com.ccs.javadroid.maven.MavenRunner;
import com.ccs.javadroid.maven.MavenTestRunner;
import com.ccs.javadroid.maven.PomModel;
import com.ccs.javadroid.project.BuildSystem;
import com.ccs.javadroid.project.ProjectScanner;
import com.ccs.javadroid.tools.compilers.EcjCompiler;
import com.ccs.javadroid.tools.compilers.ProjectCompiler;
import com.ccs.javadroid.tools.compilers.RunCancellation;
import com.ccs.javadroid.tools.compilers.RunConfig;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Takes the steps of a {@link BuildPlan} one after another, up to the first that
 * fails. Belongs to the main thread; the work is done elsewhere.
 */
public final class BuildRunner {

    public interface Listener extends ProjectCompiler.Callback {
        /** The next step begins; what the last one printed is over. */
        void onStep(String title);
    }

    private interface Work {
        void run() throws Exception;
    }

    private final Context context;
    private final File project;
    private final PomModel pom;
    private final BuildPlan plan;
    /** Given to every program and test besides what the plan has for it. */
    private final Program common;
    private final DebugSession debugger;
    private final boolean javaSe;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final long generation = RunCancellation.current();
    private int next;

    /** @param debugger for the last program in the plan, or its tests; null to only run it */
    public BuildRunner(Context context, File project, PomModel pom, BuildPlan plan, Program common,
                       DebugSession debugger, boolean javaSe, Listener listener) {
        this.context = context;
        this.project = project;
        this.pom = pom;
        this.plan = plan;
        this.common = common;
        this.debugger = debugger;
        this.javaSe = javaSe;
        this.listener = listener;
    }

    public void start() {
        for (BuildPlan.Note note : plan.notes) {
            listener.onProgress("⚠ " + context.getString(note.text, note.about));
        }
        step();
    }

    private void step() {
        if (!RunCancellation.isCurrent(generation)) return;
        if (next == plan.steps.size()) {
            listener.onStep("");
            listener.onResult("");
            return;
        }
        BuildStep step = plan.steps.get(next);
        listener.onStep(step.toString());
        RunConfig.use(config(step));
        next++;
        switch (step.action) {
            case CLEAN:
                work(() -> MavenLifecycle.clean(project, this::progress));
                break;
            case VALIDATE:
                work(() -> progress(pom.groupId + ":" + pom.artifactId + ":" + pom.version));
                break;
            case COMPILE:
                if (javaSe) JavaSeProjectRunner.compile(context, project, pom, false, new Compiling());
                else work(() -> MavenRunner.mavenCompileOnly(context, project, pom, said));
                break;
            case TEST_COMPILE:
                if (!hasTests()) break;
                if (javaSe) JavaSeProjectRunner.compile(context, project, pom, true, new Compiling());
                else ProjectCompiler.mavenTestCompile(context, project, pom, new Compiling());
                break;
            case TEST:
                if (hasTests()) test();
                break;
            case PACKAGE:
                work(() -> progress(MavenRunner.packageJar(project, pom).getPath()));
                break;
            case INSTALL:
                work(() -> {
                    if (MavenLifecycle.install(project, pom, this::progress) == null) {
                        throw new IOException(context.getString(R.string.run_nothing_to_install));
                    }
                });
                break;
            case DEPENDENCIES:
                work(() -> {
                    List<File> jars = new ArrayList<>(MavenDependencyResolver.resolve(project, pom, null));
                    for (File jar : jars) progress(jar.getName());
                    for (File jar : MavenDependencyResolver.resolveTestScoped(project, pom, null)) {
                        if (!jars.contains(jar)) progress(jar.getName() + " (test)");
                    }
                });
                break;
            case TASKS:
                work(() -> {
                    for (String name : names(BuildScript.of(project, pom))) progress(name);
                });
                break;
            case RUN:
                if (javaSe) ProjectCompiler.javaSeCompileAndRun(context, project, pom, new Running());
                else ProjectCompiler.mavenCompileAndRun(context, project, pom, new Running());
                break;
        }
    }

    /** Everything that can be asked for by name in a project. */
    public static List<String> names(BuildScript script) {
        List<String> out = new ArrayList<>();
        if (script.kind == BuildSystem.Kind.GRADLE) {
            java.util.Collections.addAll(out, "run", "build", "clean", "compileJava", "testClasses", "test", "jar",
                    "publishToMavenLocal", "dependencies");
        } else if (script.kind == BuildSystem.Kind.MAVEN) {
            java.util.Collections.addAll(out, "exec:java", "clean", "validate", "compile", "test-compile", "test",
                    "package", "verify", "install", "dependency:list");
        }
        for (BuildTask task : script.tasks.values()) {
            if (!out.contains(task.name) && !(task.isBeyondUs() && task.dependsOn.isEmpty())) out.add(task.name);
        }
        return out;
    }

    private RunConfig config(BuildStep step) {
        Program program = step.program == null ? new Program() : step.program;
        List<String> vmOptions = new ArrayList<>(program.vmOptions);
        Map<String, String> environment = new LinkedHashMap<>(program.environment);
        if (program != common) {
            vmOptions.addAll(common.vmOptions);
            environment.putAll(common.environment);
        }
        return new RunConfig(program.arguments.toArray(new String[0]), environment, vmOptions, program.mainClass,
                plan.tests, next == plan.debugged() ? debugger : null);
    }

    // ── Tests ───────────────────────────────────────────────────────────────

    private boolean hasTests() {
        if (!ProjectScanner.listTestSources(project).isEmpty()
                || !javaSe && !ProjectScanner.listTestKotlinSources(project).isEmpty()) return true;
        progress(context.getString(R.string.run_no_tests));
        main.post(this::step);
        return false;
    }

    private void test() {
        List<File> wanted = new ArrayList<>();
        if (plan.tests != null) {
            List<File> sources = new ArrayList<>(ProjectScanner.listTestSources(project));
            sources.addAll(ProjectScanner.listTestKotlinSources(project));
            for (File source : sources) if (RunConfig.isWanted(className(source), plan.tests)) wanted.add(source);
            if (wanted.isEmpty()) {
                failed(context.getString(R.string.run_no_such_tests, plan.tests));
                return;
            }
        }
        if (!javaSe) {
            ProjectCompiler.mavenTestRun(context, project, pom, new Testing());
            return;
        }
        // The runner there takes one class or all of them.
        if (wanted.size() > 1) progress("⚠ " + context.getString(R.string.run_all_tests, plan.tests));
        ProjectCompiler.javaSeTestRun(context, project, pom, wanted.size() == 1 ? wanted.get(0) : null, new Testing());
    }

    private static String className(File source) {
        String simple = source.getName().replaceFirst("\\.\\w+$", "");
        try {
            String text = new String(java.nio.file.Files.readAllBytes(source.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            String packageName = EcjCompiler.extractPackageName(text);
            return packageName.isEmpty() ? simple : packageName + "." + simple;
        } catch (IOException unreadable) {
            return simple;
        }
    }

    // ── Outcomes ────────────────────────────────────────────────────────────

    /** Does something short on a thread that Stop can interrupt. */
    private void work(Work work) {
        RunCancellation.newWorker(() -> {
            String failure = null;
            try {
                work.run();
            } catch (Throwable t) {
                failure = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            }
            String outcome = failure;
            main.post(() -> {
                if (!RunCancellation.isCurrent(generation)) return;
                if (outcome == null) step();
                else failed(outcome);
            });
        }, "build-step").start();
    }

    private void progress(String line) {
        main.post(() -> {
            if (RunCancellation.isCurrent(generation)) listener.onProgress(line);
        });
    }

    private void failed(String why) {
        listener.onStep("");
        listener.onResult("Error: " + context.getString(R.string.run_step_failed,
                plan.steps.get(next - 1).toString()) + "\n" + why);
    }

    private static boolean isFailure(String output) {
        if (output == null) return false;
        for (String start : new String[]{"Compilation Error", "Test compil", "Kotlin Error:",
                "Kotlin Compilation Error:", "Kotlin System Error:", "Execution Exception", "System Error", "Error:", "Test execution failed", "Test runner error"}) {
            if (output.startsWith(start)) return true;
        }
        return output.contains("Exception in thread \"main\"");
    }

    /** Passes everything on but the end, which is only the end of a step. */
    private abstract class Step implements ProjectCompiler.Callback {
        @Override public void onProgress(String message) { listener.onProgress(message); }
        @Override public void onProblems(List<ProblemItem> problems) { listener.onProblems(problems); }
        @Override public void onOutput(String chunk) { listener.onOutput(chunk); }
        @Override public void onTestResults(List<MavenTestRunner.TestClassResult> results, int total, int passed,
                                            int failed, int skipped, long duration) {
            listener.onTestResults(results, total, passed, failed, skipped, duration);
        }
    }

    /** For what reports a failure twice: in words here, and then by throwing. */
    private final ProjectCompiler.Callback said = new Step() {
        @Override public void onResult(String output) {
            if (RunCancellation.isCurrent(generation) && output != null) listener.onProgress(output);
        }
    };

    private final class Compiling extends Step {
        // Only what the compiler prints comes this way, and it comes again at the end.
        @Override public void onOutput(String chunk) { }

        @Override public void onResult(String output) {
            if (isFailure(output)) {
                failed(output);
                return;
            }
            if (output != null && !output.trim().isEmpty()) listener.onProgress(output.trim());
            step();
        }
    }

    private final class Testing extends Step {
        private boolean printed;
        private int failures;

        @Override public void onOutput(String chunk) {
            printed = true;
            super.onOutput(chunk);
        }

        @Override public void onTestResults(List<MavenTestRunner.TestClassResult> results, int total, int passed,
                                            int failed, int skipped, long duration) {
            failures = failed;
            super.onTestResults(results, total, passed, failed, skipped, duration);
        }

        @Override public void onResult(String output) {
            boolean failed = failures > 0 || isFailure(output)
                    || output != null && output.contains("Process finished with exit code 1");
            if (failed || next == plan.steps.size()) {
                listener.onResult(output);
                return;
            }
            if (!printed && output != null) listener.onProgress(output);
            step();
        }
    }

    private final class Running extends Step {
        private boolean printed;

        @Override public void onOutput(String chunk) {
            printed = true;
            super.onOutput(chunk);
        }

        @Override public void onResult(String output) {
            if (isFailure(output) || next == plan.steps.size()) {
                listener.onResult(output);
                return;
            }
            if (!printed && output != null) listener.onProgress(output);
            step();
        }
    }
}
