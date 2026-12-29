package com.ccs.javadroid.run;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.javadroid.analysis.ProblemItem;
import com.ccs.javadroid.debug.DebugVariable;
import com.ccs.javadroid.debug.DebuggerController;
import com.ccs.javadroid.maven.MavenTestRunner;
import com.ccs.javadroid.project.BuildSystem;
import com.ccs.javadroid.project.ProjectRuntime;
import com.ccs.javadroid.tools.compilers.ProjectCompiler;
import com.ccs.javadroid.tools.compilers.RunCancellation;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.jar.JarFile;

/** Builds, runs and debugs small projects of each kind, in the cache only. */
public class RunOnDeviceTest {

    private static final long LIMIT_S = 120;
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final DebuggerController debugger = DebuggerController.getInstance();
    private final BlockingQueue<Object> events = new LinkedBlockingQueue<>();
    private final StringBuffer output = new StringBuffer();
    private final List<String> steps = new ArrayList<>();
    private volatile CountDownLatch done;
    private volatile String result;
    private File project;

    @Before public void setUp() throws Exception {
        project = Files.createTempDirectory(context.getCacheDir().toPath(), "run-").toFile();
        onMain(() -> {
            debugger.load(context);
            debugger.breakpoints.clear();
            debugger.setListener(new DebuggerController.Listener() {
                @Override public void onStarted() { }
                @Override public void onPaused(DebuggerController.Pause pause) { events.add(pause); }
                @Override public void onResumed() { }
                @Override public void onMessage(String text) { output.append("[debugger] ").append(text).append('\n'); }
                @Override public void onEnded() { events.add("ended"); }
            });
        });
    }

    @After public void tearDown() throws Exception {
        onMain(() -> {
            debugger.breakpoints.clear();
            debugger.finish();
            debugger.setListener(null);
        });
        ProjectCompiler.stopCurrent();
        delete(project);
    }

    // ── Projects ────────────────────────────────────────────────────────────

    private File write(String path, String text) throws Exception {
        File file = new File(project, path);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private void gradle(String more) throws Exception {
        write("build.gradle", "plugins { id 'java'\n id 'application' }\ngroup = 'demo'\nversion = '1.0'\n"
                + "application { mainClass = 'demo.Main' }\n" + more);
        write("settings.gradle", "rootProject.name = 'demo'\n");
    }

    private void maven() throws Exception {
        write("pom.xml", "<project><modelVersion>4.0.0</modelVersion><groupId>demo</groupId><artifactId>demo</artifactId>"
                + "<version>1.0</version><properties><mainClass>demo.Main</mainClass></properties></project>");
    }

    private static final String JAVA = "package demo;\n"                                // 1
            + "import java.util.*;\n"                                                    // 2
            + "public class Main {\n"                                                    // 3
            + "    static int twice(int n) {\n"                                          // 4
            + "        int doubled = n * 2;\n"                                           // 5
            + "        return doubled;\n"                                                // 6
            + "    }\n"                                                                  // 7
            + "    public static void main(String[] args) {\n"                           // 8
            + "        List<String> names = new ArrayList<>(Arrays.asList(\"a\", \"b\"));\n" // 9
            + "        int sum = 0;\n"                                                   // 10
            + "        for (int i = 0; i < 5; i++) {\n"                                  // 11
            + "            sum += twice(i);\n"                                           // 12
            + "        }\n"                                                              // 13
            + "        System.out.println(\"sum=\" + sum + \" args=\" + String.join(\",\", args));\n" // 14
            + "    }\n"
            + "}\n";

    private static final String KOTLIN = "package demo\n"                               // 1
            + "data class Point(val x: Int, val y: Int)\n"                               // 2
            + "fun total(points: List<Point>): Int {\n"                                  // 3
            + "    var sum = 0\n"                                                        // 4
            + "    for (p in points) {\n"                                                // 5
            + "        sum += p.x + p.y\n"                                               // 6
            + "    }\n"                                                                  // 7
            + "    return sum\n"                                                         // 8
            + "}\n"                                                                      // 9
            + "fun main(args: Array<String>) {\n"                                        // 10
            + "    val points = listOf(Point(1, 2), Point(3, 4))\n"                      // 11
            + "    points.forEach { point ->\n"                                          // 12
            + "        println(\"p=${point.x}\")\n"                                      // 13
            + "    }\n"                                                                  // 14
            + "    println(\"total=\" + total(points))\n"                                // 15
            + "}\n";

    // ── Debugging ───────────────────────────────────────────────────────────

    @Test public void debugsJavaOnAndroid() throws Exception {
        gradle("");
        debugJava(false);
    }

    @Test public void debugsJavaSe21() throws Exception {
        gradle("");
        ProjectRuntime.set(project, ProjectRuntime.Mode.JAVA_SE_21);
        debugJava(true);
    }

    private void debugJava(boolean javaSe) throws Exception {
        File main = write("src/main/java/demo/Main.java", JAVA);
        onMain(() -> debugger.breakpoints.set(main, 12, "i == 3"));
        start("gradle run --args='x y'", javaSe, true, false);
        DebuggerController.Pause pause = paused();
        assertEquals(12, pause.frames.get(0).line);
        assertEquals("main", pause.frames.get(pause.frames.size() - 1).method);
        assertEquals("3", value(0, "i"));
        assertEquals("6", value(0, "sum"));
        assertEquals("2", evaluate(0, "names.size()"));
        assertEquals("true", evaluate(0, "i * 2 == sum && args.length == 2"));

        onMain(debugger::stepInto);
        pause = paused();
        assertEquals("twice", pause.frames.get(0).method);
        assertEquals("main", pause.frames.get(1).method);
        onMain(debugger::stepOver);
        pause = paused();
        assertEquals(6, pause.frames.get(0).line);
        assertEquals("6", value(0, "doubled"));
        if (javaSe) assertEquals("3", value(1, "i"));
        onMain(debugger::stepOut);
        // Android stops at lines alone, and the next to begin is the loop's.
        assertEquals(javaSe ? 12 : 11, paused().frames.get(0).line);
        onMain(() -> debugger.breakpoints.set(main, 14, null));
        onMain(debugger::resume);
        assertEquals(14, paused().frames.get(0).line);
        onMain(debugger::resume);
        finished();
        assertTrue(output.toString(), output.toString().contains("sum=20 args=x,y"));
    }

    @Test public void debugsKotlin() throws Exception {
        gradle("");
        write("build.gradle", "plugins { id 'org.jetbrains.kotlin.jvm' version '2.0.21'\n id 'application' }\n"
                + "application { mainClass = 'demo.MainKt' }\n");
        File main = write("src/main/kotlin/demo/Main.kt", KOTLIN);
        onMain(() -> {
            debugger.breakpoints.set(main, 6, null);
            debugger.breakpoints.set(main, 13, null);
        });
        start("gradle run", false, true, false);
        // Inside the lambda first, once for each point.
        assertEquals(13, paused().frames.get(0).line);
        assertTrue(value(0, "point"), value(0, "point").contains("x=1"));
        onMain(debugger::resume);
        assertEquals(13, paused().frames.get(0).line);
        onMain(debugger::resume);
        DebuggerController.Pause pause = paused();
        assertEquals(6, pause.frames.get(0).line);
        assertEquals("total", pause.frames.get(0).method);
        assertEquals("0", value(0, "sum"));
        onMain(debugger::resume);
        assertEquals(6, paused().frames.get(0).line);
        assertEquals("3", value(0, "sum"));
        onMain(debugger::resume);
        finished();
        assertTrue(output.toString(), output.toString().contains("total=10"));
    }

    @Test public void pausesAtTheStartAndOnExceptions() throws Exception {
        for (boolean javaSe : new boolean[]{false, true}) {
            gradle("");
            ProjectRuntime.set(project, javaSe ? ProjectRuntime.Mode.JAVA_SE_21 : ProjectRuntime.Mode.ART);
            write("src/main/java/demo/Main.java", "package demo;\npublic class Main {\n"
                    + "    public static void main(String[] args) {\n        int[] none = new int[0];\n"
                    + "        System.out.println(none[1]);\n    }\n}\n");
            events.clear();
            start("gradle run", javaSe, true, true);
            assertEquals("Java SE " + javaSe, 4, paused().frames.get(0).line);
            onMain(debugger::resume);
            if (javaSe) {
                DebuggerController.Pause pause = paused();
                assertEquals(5, pause.frames.get(0).line);
                assertTrue(pause.reason, pause.reason.contains("ArrayIndexOutOfBounds"));
                onMain(debugger::resume);
            }
            finished();
        }
    }

    // ── Commands ────────────────────────────────────────────────────────────

    @Test public void mavenOnAndroid() throws Exception { package_(false); }

    @Test public void mavenOnJavaSe() throws Exception { package_(true); }

    private void package_(boolean javaSe) throws Exception {
        maven();
        if (javaSe) ProjectRuntime.set(project, ProjectRuntime.Mode.JAVA_SE_21);
        write("src/main/java/demo/Main.java", javaSe ? JAVA.replace("int sum = 0;", "int sum = 0; Thread.ofVirtual();") : JAVA);
        File stale = write("target/classes/demo/Gone.class", "");
        start("mvn clean package", javaSe, false, false);
        finished();
        assertFalse(output + "\n" + result, result.startsWith("Error"));
        assertFalse(stale.exists());
        try (JarFile jar = new JarFile(new File(project, "target/demo-1.0.jar"))) {
            assertEquals("demo.Main", jar.getManifest().getMainAttributes().getValue("Main-Class"));
            assertTrue(jar.getEntry("demo/Main.class") != null);
        }

        write("src/main/java/demo/Main.java", JAVA.replace("int sum = 0;", "int sum = \"\";"));
        start("mvn clean package", javaSe, false, false);
        finished();
        assertTrue(result, result.startsWith("Error"));
        assertFalse(new File(project, "target/demo-1.0.jar").exists());
        assertFalse(steps.toString(), steps.contains("jar"));
    }

    @Test public void environmentAndArgumentsReachTheProgram() throws Exception {
        for (boolean javaSe : new boolean[]{false, true}) {
            gradle("run { args 'one'; systemProperty 'who', 'me' }\n");
            ProjectRuntime.set(project, javaSe ? ProjectRuntime.Mode.JAVA_SE_21 : ProjectRuntime.Mode.ART);
            write("src/main/java/demo/Main.java", "package demo;\npublic class Main {\n"
                    + "    public static void main(String[] args) {\n        System.out.println(\"got \" + args[0]"
                    + (javaSe ? " + System.getProperty(\"who\")" : "") + ");\n    }\n}\n");
            output.setLength(0);
            start("gradle clean run", javaSe, false, false);
            finished();
            assertTrue(output + "\n" + result, (output + result).contains(javaSe ? "got oneme" : "got one"));
        }
    }

    // ── Pieces ──────────────────────────────────────────────────────────────

    private void start(String command, boolean javaSe, boolean debug, boolean atStart) throws Exception {
        BuildSystem.Model model = BuildSystem.model(project);
        BuildPlan plan = BuildPlan.of(BuildScript.of(project, model.pom), command, javaSe);
        assertNull(plan.error);
        steps.clear();
        result = null;
        done = new CountDownLatch(1);
        CountDownLatch end = done;
        onMain(() -> {
            RunCancellation.beginRun();
            new BuildRunner(context, project, model.pom, plan, new Program(),
                    debug ? debugger.begin(javaSe, atStart, true) : null, javaSe, new BuildRunner.Listener() {
                @Override public void onStep(String title) { steps.add(title); }
                @Override public void onProgress(String line) { output.append(line).append('\n'); }
                @Override public void onOutput(String chunk) { output.append(chunk); }
                @Override public void onProblems(List<ProblemItem> problems) { }
                @Override public void onTestResults(List<MavenTestRunner.TestClassResult> results, int total,
                                                    int passed, int failed, int skipped, long ms) { }
                @Override public void onResult(String text) {
                    result = text == null ? "" : text;
                    end.countDown();
                }
            }).start();
        });
    }

    private void finished() throws Exception {
        assertTrue("Not finished: " + output, done.await(LIMIT_S, TimeUnit.SECONDS));
    }

    private DebuggerController.Pause paused() throws Exception {
        long until = System.currentTimeMillis() + LIMIT_S * 1000;
        while (System.currentTimeMillis() < until) {
            Object event = events.poll(500, TimeUnit.MILLISECONDS);
            if (event instanceof DebuggerController.Pause) return (DebuggerController.Pause) event;
            if (event != null || done.getCount() == 0) break;
        }
        throw new AssertionError("Did not pause. Result: " + result + "\nOutput: " + output);
    }

    private String value(int frame, String name) throws Exception {
        List<DebugVariable> all = this.<List<DebugVariable>>ask(then -> debugger.variables(frame, then));
        StringBuilder seen = new StringBuilder();
        for (DebugVariable v : all) {
            if (v.name.equals(name)) return v.display;
            seen.append(v.name).append('=').append(v.display).append("; ");
        }
        throw new AssertionError("No " + name + " among " + seen);
    }

    private String evaluate(int frame, String expression) throws Exception {
        return this.<DebugVariable>ask(then -> debugger.evaluate(frame, expression, then)).display;
    }

    private <T> T ask(Consumer<Consumer<T>> question) throws Exception {
        BlockingQueue<Object> answer = new LinkedBlockingQueue<>();
        onMain(() -> question.accept(answer::add));
        Object got = answer.poll(30, TimeUnit.SECONDS);
        if (got == null) throw new AssertionError("No answer");
        @SuppressWarnings("unchecked") T typed = (T) got;
        return typed;
    }

    private static void onMain(Runnable work) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(work);
    }

    private static void delete(File file) {
        File[] inside = file.listFiles();
        if (inside != null) for (File f : inside) delete(f);
        file.delete();
    }
}
