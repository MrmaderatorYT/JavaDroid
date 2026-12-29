package com.ccs.javadroid.debug;

import static com.ccs.javadroid.debug.Debugged.at;
import static com.ccs.javadroid.debug.Debugged.line;
import static com.ccs.javadroid.debug.Debugged.named;
import static com.ccs.javadroid.debug.Debugged.shown;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;

/**
 * Real programs, compiled with the compilers the app uses, stopped and stepped.
 * The JVM verifies the rewritten classes on loading, as ART does.
 */
public class ArtDebugSessionTest {

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private final Debugged host = new Debugged();
    private final ArtDebugSession session = new ArtDebugSession(null);
    private Thread program;
    private volatile Throwable failure;

    @After public void stop() throws Exception {
        session.stop();
        if (program != null) {
            program.join(5000);
            assertFalse("The program is still running", program.isAlive());
        }
    }

    private void run(Path classes, String main) throws Exception {
        session.attach(host);
        File work = folder.newFolder();
        List<File> ready = session.prepareClasses(Debugged.classes(classes),
                List.of(Debugged.jar(), Debugged.stdlib()), work);
        assertFalse(ready.isEmpty());
        URLClassLoader loader = new URLClassLoader(new URL[]{work.toURI().toURL(), classes.toUri().toURL()},
                getClass().getClassLoader());
        program = new Thread(() -> {
            try {
                Thread.currentThread().setContextClassLoader(loader);
                session.programStarting();
                Class.forName(main, true, loader).getMethod("main", String[].class)
                        .invoke(null, (Object) new String[0]);
            } catch (InvocationTargetException e) {
                failure = e.getCause();
            } catch (Throwable e) {
                failure = e;
            } finally {
                session.programEnded();
            }
        }, "program");
        program.start();
    }

    private Path java(String... sources) throws Exception { return Debugged.java(folder.newFolder().toPath(), sources); }

    private static final String STEPS = "package app;\n"
            + "public class Main {\n"
            + "    int total;\n"
            + "    static int twice(int n) {\n"
            + "        int r = n * 2; //in\n"
            + "        return r; //ret\n"
            + "    }\n"
            + "    static int down(int n) {\n"
            + "        if (n == 0) return 0; //rec\n"
            + "        return down(n - 1); //call\n"
            + "    }\n"
            + "    public static void main(String[] args) {\n"
            + "        int a = 1; //first\n"
            + "        int b = twice(a) + 1; //second\n"
            + "        down(3); //third\n"
            + "        String s = \"x\" + b; //fourth\n"
            + "        System.nanoTime(); //fifth\n"
            + "    }\n"
            + "}\n";

    @Test public void stepsOverIntoAndOut() throws Exception {
        session.setBreakpoints(at("app/Main.java", line(STEPS, "second"), ""));
        run(java("app/Main.java", STEPS), "app.Main");
        Debugged.Pause p = host.pause();
        assertEquals(line(STEPS, "second"), p.line());
        assertEquals("app/Main.java", p.top().sourceKey);
        assertEquals("main", p.top().method);
        assertEquals("args=[], a=1", shown(session.variables(0)));

        session.stepInto();
        assertEquals(line(STEPS, "in"), (p = host.pause()).line());
        assertEquals("[Main.twice:5, Main.main:14]", p.frames.toString());
        assertEquals("n=1", shown(session.variables(0)));
        session.stepOver();
        assertEquals(line(STEPS, "ret"), host.pause().line());
        session.stepOut();
        assertEquals(line(STEPS, "third"), host.pause().line());
        // Recursion passes the same lines, in other frames.
        session.stepOver();
        assertEquals(line(STEPS, "fourth"), host.pause().line());
        session.stepOver();
        assertEquals(line(STEPS, "fifth"), host.pause().line());
        assertEquals("args=[], a=1, b=3, s=\"x3\"", shown(session.variables(0)));
        session.resume();
        host.end();
        assertEquals(null, failure);
    }

    @Test public void pausesAtTheStartOfMain() throws Exception {
        session.setPauseAtStart(true);
        run(java("app/Main.java", STEPS), "app.Main");
        assertEquals(line(STEPS, "first"), host.pause().line());
        session.stepOver();
        assertEquals(line(STEPS, "second"), host.pause().line());
    }

    @Test public void breakpointsBelongToAFile() throws Exception {
        String other = "package app;\npublic class Other {\n\n\n    static void go() { System.nanoTime(); }\n}\n";
        String main = "package app;\npublic class Main {\n    public static void main(String[] a) {\n"
                + "        Other.go();\n        Other.go();\n    }\n}\n";
        session.setBreakpoints(at("app/Main.java", 5, ""));
        run(java("app/Main.java", main, "app/Other.java", other), "app.Main");
        assertEquals("Main.main:5", host.pause().top().toString());
        session.resume();
        host.end();
    }

    private static final String LOOP = "import java.util.*;\n"
            + "public class Main {\n"
            + "    private final String name = \"box\";\n"
            + "    static final int LIMIT = 7;\n"
            + "    List<Integer> seen = new ArrayList<>();\n"
            + "    void go() {\n"
            + "        for (int i = 0; i < 10; i++) {\n"
            + "            seen.add(i); //body\n"
            + "        }\n"
            + "        Map<String, int[]> map = new LinkedHashMap<>();\n"
            + "        map.put(\"k\", new int[]{1, 2});\n"
            + "        Object o = new Object() { int inner = 5; };\n"
            + "        long big = 1L << 40; double d = 1.5; char c = 'q';\n"
            + "        System.nanoTime(); //end\n"
            + "    }\n"
            + "    public static void main(String[] args) { new Main().go(); }\n"
            + "}\n";

    @Test public void conditionsDecide() throws Exception {
        session.setBreakpoints(at("Main.java", line(LOOP, "body"), "i > 3 && seen.size() % 3 == 0"));
        run(java("Main.java", LOOP), "Main");
        host.pause();
        assertEquals("i=6", shown(session.variables(0)).replaceAll(".*, ", ""));
        session.resume();
        host.pause();
        assertEquals("9", session.evaluate(0, "i").display);
        session.resume();
        host.end();
    }

    @Test public void aBrokenConditionStopsAndSaysWhy() throws Exception {
        session.setBreakpoints(at("Main.java", line(LOOP, "body"), "nope > 3"));
        run(java("Main.java", LOOP), "Main");
        assertTrue(host.pause().reason.contains("Unknown name 'nope'"));
        // Removed while stopped: the rest of the loop goes by.
        session.setBreakpoints(at("Main.java"));
        session.resume();
        host.end();
    }

    @Test public void showsAndEvaluatesValues() throws Exception {
        session.setBreakpoints(at("Main.java", line(LOOP, "end"), ""));
        run(java("Main.java", LOOP), "Main");
        host.pause();
        List<DebugVariable> locals = session.variables(0);
        // i belongs to the loop, which is over.
        assertEquals("this=Main, map=size = 1, o=, big=1099511627776, d=1.5, c='q'",
                shown(locals).replaceAll("Main\\$1", ""));
        assertEquals("\"k\"=[1, 2]", shown(session.children(named(locals, "map"))));
        List<DebugVariable> self = session.children(named(locals, "this"));
        assertEquals("name=\"box\", seen=size = 10", shown(self));
        assertTrue(shown(session.children(named(self, "seen"))).startsWith("[0]=0, [1]=1, "));
        assertEquals("inner=5", shown(session.children(named(locals, "o"))).replaceAll(", this.*", ""));

        String[][] expected = {
                {"seen.size() + 1", "11"}, {"seen.get(2) * 2 + 1", "5"}, {"1 + 2 * 3 - 4 / 2", "5"},
                {"(1 + 2) * 3", "9"}, {"7 / 2", "3"}, {"7 / 2.0", "3.5"}, {"-7 % 3", "-1"},
                {"big > LIMIT && !seen.isEmpty()", "true"}, {"LIMIT", "7"}, {"Main.LIMIT + 1", "8"},
                {"Math.max(3, LIMIT)", "7"}, {"java.lang.Math.abs(-2)", "2"}, {"Integer.MAX_VALUE + 1", "-2147483648"},
                {"map.get(\"k\")[1]", "2"}, {"map.get(\"k\").length", "2"}, {"name", "\"box\""},
                {"this.name.length()", "3"}, {"name + d", "\"box1.5\""}, {"name == \"box\"", "true"},
                {"c + 1", "114"}, {"(char) (c + 1)", "'r'"}, {"(int) 3.9", "3"}, {"1 << 3 | 1", "9"},
                {"seen instanceof java.util.List", "true"}, {"seen instanceof List", "true"},
                {"LIMIT > 5 ? \"big\" : \"small\"", "\"big\""}, {"0x1F", "31"}, {"5 & 3 ^ 1", "0"},
                {"\"a,b\".split(\",\")", "[\"a\", \"b\"]"}, {"null == name", "false"}, {"1_000L * 2", "2000"},
                {"name.substring(1).toUpperCase()", "\"OX\""}, {"seen.contains(4)", "true"},
                {"String.valueOf(big).length()", "13"}, {"~5", "-6"}, {"-LIMIT", "-7"}, {"'a' < 'b'", "true"},
        };
        for (String[] e : expected) assertEquals(e[0], e[1], session.evaluate(0, e[0]).display);

        String[][] wrong = {
                {"nope", "Unknown name 'nope'"}, {"1 +", "ends too early"}, {"seen.get(99)", "IndexOutOfBounds"},
                {"1 / 0", "Division by zero"}, {"name.nope()", "No method nope()"}, {"d = 3", "Unexpected"},
                {"(1", "missing at the end"}, {"map.get(\"z\").length", "null"}, {"Main", "is a type"},
        };
        for (String[] w : wrong) {
            DebugVariable v = session.evaluate(0, w[0]);
            assertEquals(w[0] + " → " + v.display, DebugVariable.Kind.NOTE, v.kind);
            assertTrue(w[0] + " → " + v.display, v.display.contains(w[1]));
        }
    }

    @Test public void stopEndsTheProgram() throws Exception {
        String source = "public class Main {\n    public static void main(String[] a) {\n        long n = 0;\n"
                + "        while (true) {\n            try {\n                n++;\n"
                + "            } catch (RuntimeException e) {\n                n--;\n            }\n        }\n    }\n}\n";
        run(java("Main.java", source), "Main");
        Thread.sleep(100);
        session.stop();
        host.end();
        assertTrue(String.valueOf(failure), failure instanceof DebugBridge.Stopped);
    }

    @Test public void stopWhilePausedEndsTheProgram() throws Exception {
        session.setBreakpoints(at("Main.java", line(LOOP, "body"), ""));
        run(java("Main.java", LOOP), "Main");
        host.pause();
        session.stop();
        host.end();
        assertTrue(String.valueOf(failure), failure instanceof DebugBridge.Stopped);
    }

    @Test public void threadsStopOneAfterAnother() throws Exception {
        String source = "public class Main {\n"
                + "    static void work(int n) {\n        System.nanoTime(); //work\n    }\n"
                + "    public static void main(String[] a) throws Exception {\n"
                + "        Thread[] all = new Thread[3];\n"
                + "        for (int i = 0; i < 3; i++) {\n            int n = i;\n"
                + "            all[i] = new Thread(() -> work(n), \"t\" + n);\n            all[i].start();\n        }\n"
                + "        for (Thread t : all) t.join();\n    }\n}\n";
        session.setBreakpoints(at("Main.java", line(source, "work"), ""));
        run(java("Main.java", source), "Main");
        java.util.Set<String> seen = new java.util.TreeSet<>();
        for (int i = 0; i < 3; i++) {
            Debugged.Pause p = host.pause();
            assertEquals("t" + session.evaluate(0, "n").display, p.thread);
            seen.add(p.thread);
            session.resume();
        }
        host.end();
        assertEquals("[t0, t1, t2]", seen.toString());
    }

    @Test public void showsWhatALambdaCaptured() throws Exception {
        String source = "public class Main {\n    public static void main(String[] a) {\n        long b = 3; String s = \"z\";\n"
                + "        java.util.function.IntUnaryOperator f = x ->\n            x + s.length() + (int) b; //lambda\n        f.applyAsInt(1);\n    }\n}\n";
        session.setBreakpoints(at("Main.java", line(source, "lambda"), ""));
        run(java("Main.java", source), "Main");
        host.pause();
        assertEquals("b=3, s=\"z\", x=1", String.join(", ", new java.util.TreeSet<>(
                java.util.Arrays.asList(shown(session.variables(0)).split(", ")))));
    }

    @Test public void evaluatingPassesBreakpointsBy() throws Exception {
        session.setBreakpoints(at("app/Main.java", line(STEPS, "third"), "", line(STEPS, "in"), "n == 21"));
        run(java("app/Main.java", STEPS), "app.Main");
        host.pause();
        assertEquals("42", session.evaluate(0, "twice(21)").display);
        session.resume();
        host.end();
    }

    /** Constructors, switches, try/finally and generics are where frames go wrong. */
    @Test public void rewrittenClassesStillVerify() throws Exception {
        String source = "import java.util.*;\nimport java.util.function.*;\n"
                + "public class Main {\n"
                + "    sealed interface Shape permits Circle, Square {}\n"
                + "    record Circle(double r) implements Shape { Circle { if (r < 0) throw new IllegalArgumentException(); } }\n"
                + "    record Square(double a) implements Shape {}\n"
                + "    enum Color { RED { int v() { return 1; } }, BLUE { int v() { return 2; } }; abstract int v(); }\n"
                + "    static class Base { final int k; Base(int k) { this.k = k; } }\n"
                + "    static class Sub extends Base {\n        final List<String> l = new ArrayList<>();\n"
                + "        Sub(boolean b) {\n            super(b ? new Base(3).k : Math.abs(\n                -4));\n            l.add(\"x\"); //sub\n        }\n    }\n"
                + "    static <T extends Comparable<T>> T best(Collection<? extends T> c) {\n        T best = null;\n"
                + "        for (T t : c) if (best == null || t.compareTo(best) > 0) best = t;\n        return best;\n    }\n"
                + "    static int sw(Object o, String s) {\n        int r = switch (s) { case \"a\" -> 1; case \"b\" -> { int q = 4; yield q; } default -> 0; };\n"
                + "        try {\n            if (o instanceof Circle c && c.r() > 1) return r + 1;\n            r += s.length();\n"
                + "        } catch (RuntimeException e) {\n            r = -1;\n        } finally {\n            r++;\n        }\n"
                + "        Number n = r > 2 ? Integer.valueOf(r) : Double.valueOf(1);\n        Base b = r > 3 ? new Sub(true) : new Base(1);\n        return n.intValue() + b.k;\n    }\n"
                + "    public static void main(String[] args) throws Exception {\n"
                + "        Supplier<Integer> f = () -> {\n            int z = Color.BLUE.v();\n            return z + 1;\n        };\n"
                + "        String text = \"\"\"\n            hi\n            \"\"\";\n"
                + "        synchronized (text) { text = text.trim(); }\n"
                + "        String out = best(List.of(1, 5, 3)) + \" \" + sw(new Circle(2), \"a\") + \" \" + sw(new Square(1), \"b\")\n"
                + "            + \" \" + f.get() + \" \" + text + \" \" + new Sub(false).k;\n"
                + "        System.setProperty(\"debug.test\", out);\n    }\n}\n";
        session.setBreakpoints(at("Main.java", line(source, "sub"), ""));
        run(java("Main.java", source), "Main");
        host.pause();
        assertEquals("b=true", shown(session.variables(0)).replaceAll("this=[^,]*, ", ""));
        assertEquals("3", session.evaluate(0, "k").display);
        session.setBreakpoints(at("Main.java"));
        session.resume();
        host.end();
        if (failure != null) throw new AssertionError(failure);
        assertEquals("5 2 9 3 hi 4", System.getProperty("debug.test"));
        assertEquals("[]", host.messages.toString());
    }

    // ── Kotlin ──────────────────────────────────────────────────────────────

    private static final String KOTLIN = "package app\n"
            + "data class User(val name: String, var age: Int) {\n"
            + "    val adult: Boolean get() = age >= 18\n"
            + "}\n"
            + "fun greet(u: User): String {\n"
            + "    val text = \"Hi ${u.name}\" //greet\n"
            + "    return text\n"
            + "}\n"
            + "fun main() {\n"
            + "    val users = listOf(User(\"Ann\", 20), User(\"Bob\", 9))\n"
            + "    var sum = 0\n"
            + "    users.forEach { u ->\n"
            + "        sum += u.age //each\n"
            + "    }\n"
            + "    val names = users.filter { it.adult }.map { user ->\n"
            + "        greet(user) //map\n"
            + "    }\n"
            + "    val later = { x: Int ->\n"
            + "        x + sum //lambda\n"
            + "    }\n"
            + "    val total = later(1)\n"
            + "    val missing: User? = null\n"
            + "    println(names.size + total) //end\n"
            + "}\n";

    @Test public void debugsKotlin() throws Exception {
        session.setBreakpoints(at("app/Main.kt", line(KOTLIN, "each"), "u.name == \"Bob\"",
                line(KOTLIN, "map"), "", line(KOTLIN, "lambda"), "", line(KOTLIN, "end"), ""));
        run(Debugged.kotlin(folder.newFolder().toPath(), "app/Main.kt", KOTLIN), "app.MainKt");
        Debugged.Pause p = host.pause();
        assertEquals(line(KOTLIN, "each"), p.line());
        assertEquals("app/Main.kt", p.top().sourceKey);
        String locals = shown(session.variables(0));
        assertTrue(locals, locals.contains("sum=20") && locals.contains("u=User(name=Bob, age=9)"));
        assertFalse(locals, locals.contains("$"));

        session.resume();
        assertEquals(line(KOTLIN, "map"), (p = host.pause()).line());
        assertEquals("app/Main.kt", p.top().sourceKey);
        assertEquals("true", session.evaluate(0, "user.adult").display);
        session.stepInto();
        assertEquals(line(KOTLIN, "greet"), host.pause().line());
        assertEquals("u=User(name=Ann, age=20)", shown(session.variables(0)));
        session.resume();
        assertEquals(line(KOTLIN, "lambda"), host.pause().line());
        session.resume();
        assertEquals(line(KOTLIN, "end"), host.pause().line());
        String[][] expected = {
                {"users.size", "2"}, {"users[1].name", "\"Bob\""}, {"users[0] == User", null},
                {"missing?.name ?: \"none\"", "\"none\""}, {"users[0] is User", "true"}, {"total", "30"},
                {"users[0].name.length", "3"}, {"names[0] == \"Hi Ann\"", "true"}, {"users[0]!!.age", "20"},
        };
        for (String[] e : expected) {
            if (e[1] != null) assertEquals(e[0], e[1], session.evaluate(0, e[0]).display);
        }
        session.resume();
        host.end();
        if (failure != null) throw new AssertionError(failure);
        assertEquals("[]", host.messages.toString());
    }

    @Test public void stepsThroughKotlin() throws Exception {
        session.setPauseAtStart(true);
        run(Debugged.kotlin(folder.newFolder().toPath(), "app/Main.kt", KOTLIN), "app.MainKt");
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            Debugged.Pause p = host.pause();
            assertEquals("app/Main.kt", p.top().sourceKey);
            lines.append(p.line()).append(' ');
            session.stepOver();
        }
        assertEquals("10 11 12 13 14 13 14 15 16 ", lines.substring(0, 27));
    }
}
