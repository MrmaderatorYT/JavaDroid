package com.ccs.javadroid.run;

import com.ccs.javadroid.R;
import com.ccs.javadroid.project.BuildSystem;
import com.ccs.javadroid.run.BuildStep.Action;
import com.ccs.javadroid.tools.compilers.RunConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * A command line for Maven, Gradle or Ant, turned into steps the builder on the
 * device can take, by the rules of the tool it is written for.
 */
public final class BuildPlan {

    /** Something to tell the user, with what it is about. */
    public static final class Note {
        /** A string resource with one argument. */
        public final int text;
        public final String about;

        Note(int text, String about) {
            this.text = text;
            this.about = about;
        }
    }

    private static final List<String> MAVEN_PHASES = Arrays.asList("validate", "initialize", "generate-sources",
            "process-sources", "generate-resources", "process-resources", "compile", "process-classes",
            "generate-test-sources", "process-test-sources", "generate-test-resources", "process-test-resources",
            "test-compile", "process-test-classes", "test", "prepare-package", "package", "pre-integration-test",
            "integration-test", "post-integration-test", "verify", "install", "deploy");
    /** They change how the tool works, not what it does. */
    private static final Set<String> QUIET = new HashSet<>(Arrays.asList("-q", "--quiet", "-B", "--batch-mode",
            "-e", "--errors", "-X", "-o", "--offline", "-U", "--update-snapshots", "-ntp", "--no-transfer-progress",
            "-C", "-c", "-V", "-i", "--info", "-d", "--debug", "-s", "--stacktrace", "-S", "--full-stacktrace",
            "-w", "--warn", "--daemon", "--no-daemon", "--parallel", "--no-parallel", "--build-cache",
            "--no-build-cache", "--configuration-cache", "--no-configuration-cache", "--rerun-tasks", "-v",
            "-verbose", "-quiet"));
    private static final Set<String> TAKES_VALUE = new HashSet<>(Arrays.asList("-f", "--file", "-pl", "--projects",
            "-T", "--threads", "-l", "-gs", "-rf", "-p", "--project-dir", "-b", "--build-file", "-g", "-I",
            "--console", "--max-workers", "-P"));

    public final List<BuildStep> steps = new ArrayList<>();
    /** What will be left out. */
    public final List<Note> notes = new ArrayList<>();
    /** Why nothing can be run, or null. */
    public Note error;
    /** Which tests to run, or null for all of them. */
    public String tests;

    private final BuildScript script;
    private final Set<Action> done = EnumSet.noneOf(Action.class);
    private final Set<String> finished = new HashSet<>();
    private final Set<String> underWay = new HashSet<>();
    private final Set<String> excluded = new HashSet<>();
    private boolean testsSkipped;
    private boolean testsNotCompiled;
    private String mainClass;
    private String[] arguments;

    private BuildPlan(BuildScript script) { this.script = script; }

    /** @param javaSe whether the project runs on Java SE rather than on Android's own runtime */
    public static BuildPlan of(BuildScript script, String command, boolean javaSe) {
        BuildPlan plan = new BuildPlan(script);
        List<String> names = plan.options(new ArrayList<>(Arrays.asList(RunConfig.parseArgs(command))));
        if (plan.error != null) return plan;
        if (names.isEmpty()) names.addAll(script.defaults);
        if (names.isEmpty()) plan.fail(R.string.run_plan_nothing, command == null ? "" : command.trim());
        for (String name : names) {
            if (plan.error != null) break;
            switch (script.kind) {
                case MAVEN: plan.maven(name); break;
                case GRADLE: plan.gradle(name); break;
                default:
                    // Each target named brings what it depends on, even if the one before has too.
                    plan.finished.clear();
                    plan.ant(name);
                    break;
            }
        }
        plan.tidy(javaSe);
        return plan;
    }

    /** The commands before a program, if any, and the program. */
    public static BuildPlan of(BuildScript script, String before, Program program, boolean javaSe) {
        BuildPlan plan = before == null || before.trim().isEmpty() ? new BuildPlan(script) : of(script, before, javaSe);
        plan.steps.add(new BuildStep(Action.RUN, program));
        plan.tidy(javaSe);
        return plan;
    }

    /** The tests of a project: all of them, or those named the way build tools name them. */
    public static BuildPlan tests(BuildScript script, String tests, boolean javaSe) {
        BuildPlan plan = new BuildPlan(script);
        plan.tests = tests;
        plan.add(Action.COMPILE);
        plan.add(Action.TEST);
        plan.tidy(javaSe);
        return plan;
    }

    /** Where a debugger has something to do: the last program, or else the tests; -1 if nowhere. */
    public int debugged() {
        for (Action wanted : new Action[]{Action.RUN, Action.TEST}) {
            for (int i = steps.size() - 1; i >= 0; i--) if (steps.get(i).action == wanted) return i;
        }
        return -1;
    }

    // ── Options ─────────────────────────────────────────────────────────────

    /** Takes in the options and returns the rest. */
    private List<String> options(List<String> words) {
        List<String> names = new ArrayList<>();
        if (!words.isEmpty()) {
            BuildSystem.Kind tool = tool(words.get(0));
            if (tool != null) {
                words.remove(0);
                if (tool != script.kind) fail(R.string.run_plan_other_tool, BuildSystem.displayName(script.kind));
            }
        }
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            String next = i + 1 < words.size() ? words.get(i + 1) : "";
            if (!word.startsWith("-") || word.length() == 1) {
                names.add(word);
            } else if (word.startsWith("-D")) {
                property(word.substring(2));
            } else if (word.equals("-x") || word.equals("--exclude-task")) {
                excluded.add(next.substring(next.lastIndexOf(':') + 1));
                i++;
            } else if (word.equals("--tests")) {
                tests = next;
                i++;
            } else if (word.equals("--args") || word.startsWith("--args=")) {
                arguments = RunConfig.parseArgs(word.equals("--args") ? next : word.substring(7));
                if (word.equals("--args")) i++;
            } else if (TAKES_VALUE.contains(word)) {
                notes.add(new Note(R.string.run_plan_option_ignored, word + " " + next));
                i++;
            } else if (!QUIET.contains(word)) {
                notes.add(new Note(R.string.run_plan_option_ignored, word));
            }
        }
        return names;
    }

    /** The tool a command begins with, or null when it goes straight to the goals. */
    private static BuildSystem.Kind tool(String word) {
        String name = word.substring(word.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT)
                .replaceFirst("\\.(cmd|bat|sh)$", "");
        if (name.equals("mvn") || name.equals("mvnw") || name.equals("mvnd")) return BuildSystem.Kind.MAVEN;
        if (name.equals("gradle") || name.equals("gradlew")) return BuildSystem.Kind.GRADLE;
        return name.equals("ant") ? BuildSystem.Kind.ANT : null;
    }

    private void property(String assignment) {
        int equals = assignment.indexOf('=');
        String key = equals < 0 ? assignment : assignment.substring(0, equals);
        String value = equals < 0 ? "true" : assignment.substring(equals + 1);
        if (script.kind == BuildSystem.Kind.MAVEN) {
            switch (key) {
                case "skipTests": testsSkipped = !"false".equals(value); return;
                case "maven.test.skip": testsSkipped = testsNotCompiled = !"false".equals(value); return;
                case "test": tests = value; return;
                case "exec.mainClass": mainClass = value; return;
                case "exec.args": arguments = RunConfig.parseArgs(value); return;
                default: break;
            }
        }
        notes.add(new Note(R.string.run_plan_option_ignored, "-D" + assignment));
    }

    // ── Maven ───────────────────────────────────────────────────────────────

    private void maven(String name) {
        int until = MAVEN_PHASES.indexOf(name);
        if (name.equals("deploy")) {
            fail(R.string.maven_phase_no_deploy, name);
        } else if (name.equals("site") || name.equals("site-deploy")) {
            fail(R.string.maven_phase_no_site, name);
        } else if (name.equals("clean") || name.equals("pre-clean") || name.equals("post-clean")) {
            add(Action.CLEAN);
        } else if (until >= 0) {
            for (String phase : MAVEN_PHASES.subList(0, until + 1)) phase(phase);
        } else if (name.contains(":")) {
            goal(name);
        } else {
            fail(R.string.run_plan_unknown, name);
        }
    }

    private void phase(String phase) {
        if (!finished.add(phase)) return;
        switch (phase) {
            case "validate": add(Action.VALIDATE); break;
            case "compile": add(Action.COMPILE); break;
            case "test-compile": if (!testsNotCompiled) add(Action.TEST_COMPILE); break;
            case "test": if (!testsSkipped) add(Action.TEST); break;
            case "package": add(Action.PACKAGE); break;
            case "install": add(Action.INSTALL); break;
            default: break;
        }
        for (BuildTask execution : script.tasks.values()) if (phase.equals(execution.phase)) work(execution);
    }

    private void goal(String name) {
        // org.codehaus.mojo:exec-maven-plugin:3.1.0:java@id is exec:java@id written out.
        String[] parts = name.split(":");
        String plugin = parts.length > 2 ? parts[1] : parts[0];
        plugin = plugin.replaceFirst("^maven-(.*)-plugin$", "$1").replaceFirst("-maven-plugin$", "");
        String goal = plugin + ":" + parts[parts.length - 1];
        switch (goal) {
            case "clean:clean": add(Action.CLEAN); return;
            case "compiler:compile": add(Action.COMPILE); return;
            case "compiler:testCompile": add(Action.TEST_COMPILE); return;
            case "surefire:test": add(Action.TEST); return;
            case "jar:jar": add(Action.PACKAGE); return;
            case "install:install": add(Action.INSTALL); return;
            case "dependency:tree":
            case "dependency:list":
            case "dependency:resolve":
            case "dependency:go-offline": add(Action.DEPENDENCIES); return;
            case "exec:java": run(script.run); return;
            default: break;
        }
        BuildTask execution = script.tasks.get(goal);
        if (execution == null) fail(R.string.run_plan_unsupported, goal);
        else if (execution.isBeyondUs()) fail(R.string.run_plan_unsupported, goal);
        else work(execution);
    }

    // ── Gradle ──────────────────────────────────────────────────────────────

    private void gradle(String path) {
        String name = path.substring(path.lastIndexOf(':') + 1);
        if (path.lastIndexOf(':') > 0) notes.add(new Note(R.string.run_plan_module_ignored, path));
        task(name);
    }

    private void task(String name) {
        if (error != null || excluded.contains(name)) return;
        BuildTask own = script.tasks.get(name);
        if (finished.contains(name) && !underWay.contains(name)) return;
        finished.add(name);
        if (own != null) {
            own(own);
            return;
        }
        switch (name) {
            case "clean":
                add(Action.CLEAN);
                break;
            case "compileJava":
            case "compileKotlin":
            case "processResources":
            case "classes":
                compile();
                break;
            case "compileTestJava":
            case "compileTestKotlin":
            case "processTestResources":
            case "testClasses":
                compile();
                add(Action.TEST_COMPILE);
                break;
            case "test":
                compile();
                add(Action.TEST);
                break;
            case "check":
                task("test");
                break;
            case "jar":
                compile();
                add(Action.PACKAGE);
                break;
            case "assemble":
                task("jar");
                break;
            case "build":
                task("assemble");
                task("check");
                break;
            case "publishToMavenLocal":
            case "install":
                task("jar");
                add(Action.INSTALL);
                break;
            case "run":
                run(script.run);
                break;
            case "dependencies":
                add(Action.DEPENDENCIES);
                break;
            case "tasks":
                add(Action.TASKS);
                break;
            case "publish":
                fail(R.string.gradle_task_no_publish, name);
                break;
            case "javadoc":
                fail(R.string.gradle_task_no_javadoc, name);
                break;
            default:
                fail(R.string.run_plan_unknown, name);
        }
    }

    private void compile() {
        for (String part : new String[]{"compileJava", "compileKotlin", "classes"}) {
            if (excluded.contains(part)) return;
        }
        add(Action.COMPILE);
    }

    // ── Ant, and what scripts define ────────────────────────────────────────

    private void ant(String name) {
        BuildTask target = script.tasks.get(name);
        // A script has the targets it has; what every project needs works without them.
        if (target == null && name.equals("run")) run(script.run);
        else if (target == null) maven(name.equals("jar") ? "package" : name);
        else if (finished.add(name) || underWay.contains(name)) own(target);
    }

    private void own(BuildTask task) {
        // A script can go round in circles, and Gradle and Ant refuse to follow it.
        if (!underWay.add(task.name)) {
            fail(R.string.run_plan_circle, task.name);
            return;
        }
        for (String needed : task.dependsOn) {
            if (error != null) return;
            if (script.kind == BuildSystem.Kind.ANT) ant(needed);
            else task(needed);
        }
        underWay.remove(task.name);
        if (error != null) return;
        if (task.isBeyondUs() && task.dependsOn.isEmpty()) {
            fail(R.string.run_plan_unsupported, task.name + " (" + String.join(", ", task.beyond) + ")");
        } else {
            work(task);
        }
    }

    private void work(BuildTask task) {
        if (!task.beyond.isEmpty()) {
            notes.add(new Note(R.string.run_plan_part_skipped, task.name + ": " + String.join(", ", task.beyond)));
        }
        for (BuildStep step : task.steps) {
            if (step.action == Action.RUN) run(step.program);
            else add(step.action);
        }
    }

    // ── Steps ───────────────────────────────────────────────────────────────

    private void run(Program program) {
        Program changed = program.copy();
        if (mainClass != null) changed.mainClass = mainClass;
        if (arguments != null) {
            changed.arguments.clear();
            Collections.addAll(changed.arguments, arguments);
        }
        steps.add(new BuildStep(Action.RUN, changed));
    }

    private void add(Action action) {
        if (action == Action.CLEAN) {
            // What was built before is gone and has to be built again.
            done.clear();
            // Maven goes through its phases anew for each name; a Gradle task is only ever run once.
            if (script.kind == BuildSystem.Kind.MAVEN) finished.clear();
        }
        if (done.add(action)) steps.add(new BuildStep(action));
    }

    private void fail(int text, String about) {
        if (error == null) error = new Note(text, about);
    }

    /** Leaves out what the next step does by itself, and adds what the last one undid. */
    private void tidy(boolean javaSe) {
        for (int i = 0; i < steps.size(); i++) {
            Action action = steps.get(i).action;
            Action next = i + 1 < steps.size() ? steps.get(i + 1).action : null;
            boolean repeated = action == Action.COMPILE && (next == Action.RUN || javaSe && next == Action.TEST)
                    || action == Action.TEST_COMPILE && next == Action.TEST;
            if (repeated) {
                steps.remove(i);
                // The one before may now be followed by the same.
                i = Math.max(-1, i - 2);
            } else if (javaSe && action == Action.PACKAGE && i > 0
                    && (steps.get(i - 1).action == Action.TEST || steps.get(i - 1).action == Action.TEST_COMPILE)) {
                // There the tests are compiled in with the rest, and do not belong in the jar.
                steps.add(i, new BuildStep(Action.COMPILE));
                i++;
            }
        }
    }
}
