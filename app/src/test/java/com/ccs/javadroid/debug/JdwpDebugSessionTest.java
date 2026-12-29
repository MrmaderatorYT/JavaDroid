package com.ccs.javadroid.debug;

import static com.ccs.javadroid.debug.Debugged.at;
import static com.ccs.javadroid.debug.Debugged.line;
import static com.ccs.javadroid.debug.Debugged.named;
import static com.ccs.javadroid.debug.Debugged.shown;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.ccs.javadroid.debug.jdwp.JdwpDebugSession;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** The debugger against a real HotSpot, started the way the Java SE runner starts it. */
public class JdwpDebugSessionTest {

    /** What the runner's bootstrap does: load the program apart and call it by reflection. */
    private static final String BOOT = "package com.ccs.javadroid.javase;\n"
            + "public class Boot {\n    public static void main(String[] a) throws Exception {\n"
            + "        ClassLoader l = new java.net.URLClassLoader(new java.net.URL[]{new java.io.File(a[0]).toURI().toURL()});\n"
            + "        try {\n            Class.forName(a[1], true, l).getMethod(\"main\", String[].class).invoke(null, (Object) new String[0]);\n"
            + "        } catch (java.lang.reflect.InvocationTargetException e) {\n            System.out.println(\"failed: \" + e.getCause());\n        }\n    }\n}\n";

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private final Debugged host = new Debugged();
    private final JdwpDebugSession session = new JdwpDebugSession();
    private Process program;
    private File output;

    @After public void stop() throws Exception {
        session.stop();
        if (program != null && !program.waitFor(5, TimeUnit.SECONDS)) {
            program.destroyForcibly();
            throw new AssertionError("The program is still running");
        }
    }

    private void run(String main, String... sources) throws Exception {
        session.attach(host);
        Path classes = Debugged.java(folder.newFolder().toPath(), sources);
        Path boot = Debugged.java(folder.newFolder().toPath(), "com/ccs/javadroid/javase/Boot.java", BOOT);
        output = folder.newFile();
        List<String> command = new ArrayList<>();
        command.add(System.getProperty("java.home") + "/bin/java");
        command.addAll(session.vmArguments());
        command.addAll(List.of("-cp", boot.toString(), "com.ccs.javadroid.javase.Boot", classes + "/", main));
        program = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output).start();
    }

    private String finish() throws Exception {
        host.end();
        assertTrue(program.waitFor(5, TimeUnit.SECONDS));
        return new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8).trim();
    }

    private static final String STEPS = "package app;\n"
            + "import java.util.*;\n"
            + "public class Main {\n"
            + "    interface Shape { default String kind() { return \"shape\"; } }\n"
            + "    record Point(int x, int y) implements Shape {}\n"
            + "    static final int LIMIT = 7;\n"
            + "    private final String name = \"box\";\n"
            + "    final List<Integer> seen = new ArrayList<>();\n"
            + "    static int twice(int n) {\n"
            + "        int r = n * 2; //in\n"
            + "        return r; //ret\n"
            + "    }\n"
            + "    void go() {\n"
            + "        for (int i = 0; i < 10; i++) {\n"
            + "            seen.add(i); //body\n"
            + "        }\n"
            + "        Map<String, int[]> map = new LinkedHashMap<>();\n"
            + "        map.put(\"k\", new int[]{1, 2});\n"
            + "        Point p = new Point(3, 4);\n"
            + "        long big = 1L << 40; double d = 1.5; char c = 'q'; Integer boxed = 1234;\n"
            + "        System.nanoTime(); //end\n"
            + "    }\n"
            + "    public static void main(String[] args) {\n"
            + "        int a = 1; //first\n"
            + "        int b = twice(a) + 1; //second\n"
            + "        Runnable r = () -> System.out.println(b); //lambda\n"
            + "        r.run(); //third\n"
            + "        new Main().go(); //fourth\n"
            + "    }\n"
            + "}\n";

    @Test public void stepsOverIntoAndOut() throws Exception {
        session.setPauseAtStart(true);
        run("app.Main", "app/Main.java", STEPS);
        Debugged.Pause p = host.pause();
        assertEquals(line(STEPS, "first"), p.line());
        assertEquals("app/Main.java", p.top().sourceKey);
        assertEquals("[Main.main:24]", p.frames.toString());
        assertEquals("args=[]", shown(session.variables(0)));
        session.stepOver();
        assertEquals(line(STEPS, "second"), host.pause().line());
        session.stepInto();
        p = host.pause();
        assertEquals("[Main.twice:10, Main.main:25]", p.frames.toString());
        assertEquals("n=1", shown(session.variables(0)));
        // The caller's variables are there too.
        assertEquals("args=[], a=1", shown(session.variables(1)));
        session.stepOver();
        assertEquals(line(STEPS, "ret"), host.pause().line());
        assertEquals("4", session.evaluate(0, "r + n + 1").display);
        session.stepOut();
        assertEquals(line(STEPS, "second"), host.pause().line());
        session.stepOver();
        assertEquals(line(STEPS, "lambda"), host.pause().line());
        session.stepOver();
        assertEquals(line(STEPS, "third"), host.pause().line());
        session.stepInto();
        p = host.pause();
        assertEquals(line(STEPS, "lambda"), p.line());
        assertEquals("b=3", shown(session.variables(0)));
        session.resume();
        assertEquals("3", finish());
        assertEquals("[]", host.messages.toString());
    }

    @Test public void conditionsDecide() throws Exception {
        session.setBreakpoints(at("app/Main.java", line(STEPS, "body"), "i > 3 && seen.size() % 3 == 0"));
        run("app.Main", "app/Main.java", STEPS);
        host.pause();
        assertEquals("6", session.evaluate(0, "i").display);
        session.resume();
        host.pause();
        assertEquals("9", session.evaluate(0, "i").display);
        session.setBreakpoints(at("app/Main.java", line(STEPS, "end"), "nope"));
        session.resume();
        Debugged.Pause p = host.pause();
        assertEquals(line(STEPS, "end"), p.line());
        assertTrue(p.reason, p.reason.contains("Unknown name 'nope'"));
        session.resume();
        finish();
    }

    @Test public void showsAndEvaluatesValues() throws Exception {
        session.setBreakpoints(at("app/Main.java", line(STEPS, "end"), "", line(STEPS, "in"), "n == 21"));
        run("app.Main", "app/Main.java", STEPS);
        host.pause();
        List<DebugVariable> locals = session.variables(0);
        assertEquals("this=Main, map=size = 1, p=Point[x=3, y=4], big=1099511627776, d=1.5, c='q', boxed=1234",
                shown(locals));
        assertEquals("Point", named(locals, "p").type);
        assertEquals("\"k\"=[1, 2]", shown(session.children(named(locals, "map"))));
        List<DebugVariable> self = session.children(named(locals, "this"));
        assertEquals("name=\"box\", seen=size = 10", shown(self));
        assertTrue(shown(session.children(named(self, "seen"))).startsWith("[0]=0, [1]=1, "));
        assertEquals("x=3, y=4", shown(session.children(named(locals, "p"))));

        String[][] expected = {
                {"seen.size() + 1", "11"}, {"seen.get(2) * 2 + 1", "5"}, {"LIMIT", "7"}, {"Main.LIMIT + 1", "8"},
                {"Math.max(3, LIMIT)", "7"}, {"map.get(\"k\")[1]", "2"}, {"map.get(\"k\").length", "2"},
                {"name", "\"box\""}, {"this.name.length()", "3"}, {"name + d", "\"box1.5\""},
                {"name == \"box\"", "true"}, {"seen.contains(4)", "true"}, {"seen.contains(44)", "false"},
                {"p.x() * p.y", "12"}, {"p.kind()", "\"shape\""}, {"p instanceof Shape", "true"},
                {"p instanceof java.util.List", "false"}, {"seen instanceof List", "true"}, {"boxed + 1", "1235"},
                {"twice(21)", "42"}, {"\"a,b\".split(\",\").length", "2"}, {"String.valueOf(big).length()", "13"},
                {"\"x\" + p", "\"xPoint[x=3, y=4]\""}, {"name.toUpperCase()", "\"BOX\""}, {"map.get(\"z\")", "null"},
                {"java.time.DayOfWeek.of(3)", "WEDNESDAY"},
        };
        for (String[] e : expected) assertEquals(e[0], e[1], session.evaluate(0, e[0]).display);
        String[][] wrong = {
                {"nope", "Unknown name 'nope'"}, {"seen.get(99)", "IndexOutOfBoundsException: Index 99"},
                {"name.nope()", "No method nope()"}, {"Nope.x", "Unknown name 'Nope'"},
        };
        for (String[] w : wrong) {
            DebugVariable v = session.evaluate(0, w[0]);
            assertEquals(w[0] + " → " + v.display, DebugVariable.Kind.NOTE, v.kind);
            assertTrue(w[0] + " → " + v.display, v.display.contains(w[1]));
        }
        session.resume();
        assertEquals("3", finish());
    }

    @Test public void stopsWhereAnExceptionIsThrown() throws Exception {
        String source = "public class Main {\n    static int parse(String s) {\n        return Integer.parseInt(s); //parse\n    }\n"
                + "    public static void main(String[] a) {\n"
                + "        try { parse(\"y\"); } catch (NumberFormatException e) { System.out.println(\"caught\"); }\n"
                + "        parse(\"x\");\n    }\n}\n";
        run("Main", "Main.java", source);
        Debugged.Pause p = host.pause();
        assertEquals("java.lang.NumberFormatException: For input string: \"x\"", p.reason);
        assertNotEquals("Main", p.top().className);
        int own = 0;
        while (!"Main.java".equals(p.frames.get(own).sourceKey)) own++;
        assertEquals(line(source, "parse"), p.frames.get(own).line);
        assertEquals("s=\"x\"", shown(session.variables(own)));
        session.resume();
        assertEquals("caught\nfailed: java.lang.NumberFormatException: For input string: \"x\"", finish());
    }

    @Test public void stopEndsTheProgram() throws Exception {
        run("Main", "Main.java", "public class Main {\n    public static void main(String[] a) {\n"
                + "        while (true) System.nanoTime();\n    }\n}\n");
        Thread.sleep(700);
        session.stop();
        host.end();
        assertTrue(program.waitFor(5, TimeUnit.SECONDS));
    }

    @Test public void aBreakpointCanBeAddedWhileRunning() throws Exception {
        String source = "public class Main {\n    static volatile boolean done;\n    public static void main(String[] a) throws Exception {\n"
                + "        int n = 0;\n        while (!done) {\n            n++; //loop\n            Thread.sleep(5);\n        }\n        System.out.println(\"done\");\n    }\n}\n";
        session.setPauseAtStart(true);
        run("Main", "Main.java", source);
        host.pause();
        session.resume();
        Thread.sleep(100);
        session.setBreakpoints(at("Main.java", line(source, "loop"), "n > 3"));
        assertEquals(line(source, "loop"), host.pause().line());
        session.setBreakpoints(at("Main.java"));
        session.stop();
        host.end();
    }
}
