package com.ccs.javadroid.learn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.ccs.javadroid.tools.compilers.EcjCompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ErrorGuideTest {

    private static final File ASSETS = new File("src/main/assets");
    private static final int UK = CourseRegistry.LANG_UK;
    private static final int EN = CourseRegistry.LANG_EN;

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private final ErrorGuide guide;

    public ErrorGuideTest() throws IOException {
        guide = new ErrorGuide(read("errors/compile.txt"), read("errors/runtime.txt"));
    }

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(new File(ASSETS, path).toPath()),
                StandardCharsets.UTF_8);
    }

    // ── The texts themselves ────────────────────────────────────────────────

    @Test public void everyEntryIsComplete() throws Exception {
        List<ErrorGuide.Entry> all = new ArrayList<>(guide.compileEntries());
        all.addAll(guide.runtimeEntries());
        TreeSet<String> ids = new TreeSet<>();
        List<String> problems = new ArrayList<>();
        Pattern placeholder = Pattern.compile("\\{([a-z]+)\\}");
        for (ErrorGuide.Entry e : all) {
            if (!ids.add(e.id)) problems.add(e.id + ": twice");
            if (e.matches.isEmpty()) problems.add(e.id + ": no match");
            for (String lang : new String[]{"uk", "en"}) {
                File lesson = new File(ASSETS, "courses/lessons/java/" + e.lesson + "." + lang + ".md");
                if (!lesson.isFile()) problems.add(e.id + ": no lesson " + lesson.getName());
            }
            if (e.fixes.get(UK).isEmpty()) problems.add(e.id + ": nothing to do");
            if (e.fixes.get(UK).size() != e.fixes.get(EN).size()) {
                problems.add(e.id + ": the languages differ in steps");
            }
            for (int language : new int[]{UK, EN}) {
                if (e.meaning[language].isEmpty()) problems.add(e.id + ": no text " + language);
                List<String> texts = new ArrayList<>(e.fixes.get(language));
                texts.add(e.meaning[language]);
                for (String text : texts) {
                    if (text.chars().filter(c -> c == '`').count() % 2 != 0) {
                        problems.add(e.id + ": odd number of ` in " + text);
                    }
                    if (language == EN && text.matches(".*[а-яіїєґА-ЯІЇЄҐ].*")) {
                        problems.add(e.id + ": Cyrillic in English: " + text);
                    }
                    Matcher m = placeholder.matcher(text);
                    while (m.find()) {
                        for (Pattern p : e.matches) {
                            if (!ErrorGuide.groupNames(p).contains(m.group(1))) {
                                problems.add(e.id + ": {" + m.group(1) + "} is not in " + p);
                            }
                        }
                    }
                }
            }
        }
        assertTrue(String.join("\n", problems), problems.isEmpty());
    }

    // ── What ECJ really says ────────────────────────────────────────────────

    /** A program for each entry; ECJ's own message has to lead back to it. */
    private static Map<String, String> programs() {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("import-unresolved", "import java.utils.List; class A {}");
        p.put("import-unused", "import java.util.List; class A {}");
        p.put("type-unresolved", "class A { ArrayList<String> a; }");
        p.put("field-unresolved", in("String s = \"\"; int n = s.length;"));
        p.put("variable-unresolved", in("count = 5;"));
        p.put("method-undefined", in("\"\".size();"));
        p.put("method-arguments", "class A { static void f(int a) {} void g() { f(\"x\"); } }");
        p.put("method-ambiguous", "class A { void f(String a) {} void f(Integer a) {} void g() { f(null); } }");
        p.put("constructor-undefined", "class A { A(int x) {} static A a = new A(); }");
        p.put("implicit-super", "class A { A(int x) {} } class B extends A { B() {} }");
        p.put("constructor-first", "class A { A(int x) {} A() { int y = 1; this(y); } }");
        p.put("narrowing", in("int a = 3.5;"));
        p.put("condition-not-boolean", in("int a = 1; if (a = 5) {}"));
        p.put("string-to-number", in("int a = \"5\";"));
        p.put("number-to-string", in("String a = 5;"));
        p.put("type-mismatch", in("java.util.List<String> a = new Object();"));
        p.put("not-initialized", in("int a; System.out.println(a);"));
        p.put("duplicate-variable", in("int a = 1; int a = 2;"));
        p.put("final-assigned", in("final int a = 1; a = 2;"));
        p.put("final-blank", "class A { final int a; }");
        p.put("static-reference", "class A { void f() {} static void g() { f(); } }");
        p.put("this-in-static", "class A { static Object g() { return this; } }");
        p.put("static-through-object", "class A { static void f() {} void g(A a) { a.f(); } }");
        p.put("not-visible", "class B { private int x; } class A { int f(B b) { return b.x; } }");
        p.put("missing-return", "class A { int f(int a) { if (a > 0) return 1; } }");
        p.put("void-return", in("return 5;"));
        p.put("return-type-missing", "class A { f() {} }");
        p.put("method-body", "class A { void f(); }");
        p.put("abstract-in-class", "class A { abstract void f(); }");
        p.put("primitive-method", in("int a = 1; a.equals(2);"));
        p.put("operator-undefined", in("boolean b = \"a\" < \"b\";"));
        p.put("incompatible-operands", in("String s = \"a\"; boolean b = s == 5;"));
        p.put("unreachable", in("return; int a = 1;"));
        p.put("dead-code", in("if (false) { System.out.println(); }"));
        p.put("unhandled-exception", in("Thread.sleep(5);"));
        p.put("catch-never-thrown", in("try { } catch (java.io.IOException e) { }"));
        p.put("catch-order", in("try { Thread.sleep(1); } catch (Exception e) { } catch (InterruptedException e) { }"));
        p.put("not-throwable", in("throw new Object();"));
        p.put("cast-impossible", in("Integer a = (Integer) \"5\";"));
        p.put("instantiate-abstract", in("Object a = new java.util.List<String>();"));
        p.put("must-implement", "class A implements Runnable { }");
        p.put("override-nothing", "class A { @Override public String tostring() { return null; } }");
        p.put("reduce-visibility", "class A implements Runnable { void run() {} }");
        p.put("override-return", "class A { public int toString() { return 1; } }");
        p.put("override-throws", "class A implements Runnable { public void run() throws Exception {} }");
        p.put("final-class", "class A extends String { }");
        p.put("final-method", "class B { final void f() {} } class A extends B { void f() {} }");
        p.put("sealed", "sealed interface S permits B {} final class B implements S {} final class A implements S {}");
        p.put("lambda-capture", in("int n = 0; Runnable r = () -> n++;"));
        p.put("not-functional", in("Object o = () -> 5;"));
        p.put("public-type-file", "public class Other { }");
        p.put("duplicate-type", "class A { } class A { }");
        p.put("duplicate-method", "class A { void f(int a) {} int f(int b) { return 1; } }");
        p.put("duplicate-field", "class A { int a; int a; }");
        p.put("missing-semicolon", in("int a = 5"));
        p.put("missing-brace", "class A { void f() { int a = 5; }");
        p.put("missing-token", in("System.out.println;"));
        p.put("try-alone", in("try { int a = 1; }"));
        p.put("java-level", in("Object o = 1; switch (o) { case String s -> { } default -> { } }"));
        p.put("primitive-generic", in("java.util.List<int> a;"));
        p.put("else-without-if", in("int a = 1; if (a > 0); a = 2; else a = 3;"));
        p.put("syntax-token", in("int class = 5;"));
        p.put("unclosed-string", in("String a = \"hello;\n"));
        p.put("bad-char", in("char a = 'ab';"));
        p.put("bad-escape", in("String a = \"\\d\";"));
        p.put("literal-range", in("int a = 3000000000;"));
        p.put("octal", in("int a = 09;"));
        p.put("jump-outside", in("continue;"));
        p.put("switch-duplicate", in("int a = 1; switch (a) { case 1: break; case 1: break; }"));
        p.put("switch-constant", in("int a = 1, b = 2; switch (a) { case b: break; }"));
        p.put("switch-exhaustive", in("int a = 1; int b = switch (a) { case 1 -> 2; };"));
        p.put("not-array", in("String s = \"\"; char c = s[0];"));
        p.put("array-method", in("int[] a = {1}; a.length();"));
        p.put("not-iterable", in("for (int i : 5) {}"));
        p.put("array-constant", in("int[] a; a = {1, 2};"));
        p.put("assign-to-value", in("5 = 6;"));
        p.put("generic-array", "class A<T> { T[] a = new T[5]; }");
        p.put("generic-clash", "import java.util.*; class A { void f(List<String> a) {} void f(List<Integer> a) {} }");
        p.put("generic-bound", "class B<T extends Number> {} class A { B<String> b; }");
        p.put("raw-type", in("java.util.List a = null;"));
        p.put("unchecked", in("java.util.List<String> a = new java.util.ArrayList();"));
        p.put("null-access", in("String a = null; a.length();"));
        p.put("unused", in("int a = 5;"));
        p.put("resource-leak", "class A { void f() throws Exception { new java.io.FileReader(\"a\").read(); java.io.FileReader r = new java.io.FileReader(\"b\"); r.read(); } }");
        p.put("serial-version", "class A implements java.io.Serializable { int a; }");
        return p;
    }

    private static String in(String body) {
        return "class A { void test() { " + body + " } }";
    }

    @Test public void messagesOfTheRealCompiler() throws Exception {
        File jar = folder.newFile("empty.jar");
        try (java.util.jar.JarOutputStream out = new java.util.jar.JarOutputStream(
                Files.newOutputStream(jar.toPath()))) {
            out.putNextEntry(new java.util.zip.ZipEntry("x"));
        }
        Map<String, String> programs = programs();
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, String> program : programs.entrySet()) {
            String output = compile(jar, program.getValue());
            List<String> ids = new ArrayList<>();
            for (String[] found : messages(output)) {
                ErrorGuide.Explanation e = guide.compiler(found[1], "", UK);
                ids.add(e == null ? "—" : e.id);
                if (e != null && (e.meaning + e.fixes).matches("(?s).*\\{[a-z]+\\}.*")) {
                    problems.add(program.getKey() + ": not filled: " + e.meaning + e.fixes);
                }
            }
            if (!ids.contains(program.getKey())) {
                problems.add(program.getKey() + " → " + ids + "\n" + output);
            }
        }
        // Checked by hand: one needs Android's library, one a project folder,
        // and "syntax" is what is left when nothing more particular fits.
        for (ErrorGuide.Entry e : guide.compileEntries()) {
            if (!programs.containsKey(e.id) && !List.of("import-desktop", "package-mismatch",
                    "syntax").contains(e.id)) {
                problems.add(e.id + ": no program");
            }
        }
        assertTrue(String.join("\n", problems), problems.isEmpty());
    }

    @Test public void messagesWithoutAProgram() {
        assertEquals("import-desktop", guide.compiler(
                "The import javax.swing cannot be resolved", "", EN).id);
        assertEquals("package-mismatch", guide.compiler("The declared package \"a\" does not "
                + "match the expected package \"b\"", "", EN).id);
        assertEquals("syntax", guide.compiler("Syntax error on tokens, delete these tokens",
                "", EN).id);
        assertEquals(null, guide.compiler("Something about nothing", "", EN));
    }

    private String compile(File jar, String source) throws Exception {
        File dir = folder.newFolder();
        File file = new File(dir, "A.java");
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));
        StringWriter err = new StringWriter();
        new org.eclipse.jdt.internal.compiler.batch.Main(new PrintWriter(err),
                new PrintWriter(err), false, null, null).compile(new String[]{
                "-source", "17", "-target", "17", "-proc:none", "-warn:+all",
                "-d", dir.getPath(), file.getPath()});
        return err.toString();
    }

    private static List<String[]> messages(String output) {
        List<String[]> found = new ArrayList<>();
        Matcher m = Pattern.compile(
                "(ERROR|WARNING) in .*\\n(?s:.*?)\\n[ \\t]*\\^+[ \\t]*\\n(?s:(.*?))\\n----------")
                .matcher(output);
        while (m.find()) {
            found.add(new String[]{m.group(1), m.group(2).replaceAll("\\s*\\n\\s*", " ").trim()});
        }
        return found;
    }

    // ── Console text ────────────────────────────────────────────────────────

    @Test public void compilerOutput() throws Exception {
        File file = new File(folder.getRoot(), "Main.java");
        Files.write(file.toPath(), ("class Main { void f() {\nint a = \"5\";\nint b = \"6\";\n"
                + "total = 1;\n} }").getBytes(StandardCharsets.UTF_8));
        String output = EcjCompiler.compileEcj(folder.newFile("no.jar"), "", folder.getRoot(),
                "17", file);
        List<ErrorGuide.Explanation> found =
                guide.console("Compilation Error:\n" + output, UK);
        assertEquals(2, found.size());
        assertEquals("string-to-number", found.get(0).id);
        assertEquals("Main.java:2", found.get(0).place);
        assertEquals("Type mismatch: cannot convert from String to int", found.get(0).error);
        assertEquals("variable-unresolved", found.get(1).id);
        assertTrue(found.get(1).meaning, found.get(1).meaning.contains("`total`"));
        assertEquals("Main.java:4", found.get(1).place);
    }

    private interface Code {
        Object run() throws Throwable;
    }

    private ErrorGuide.Explanation thrown(Code code) {
        try {
            code.run();
        } catch (Throwable e) {
            StringWriter out = new StringWriter();
            e.printStackTrace(new PrintWriter(out, true));
            List<ErrorGuide.Explanation> found = guide.console("before\n" + out, EN);
            assertEquals(out.toString(), 1, found.size());
            assertFalse(found.get(0).meaning, found.get(0).meaning.matches(".*\\{[a-z]+\\}.*"));
            return found.get(0);
        }
        fail("nothing was thrown");
        return null;
    }

    @Test public void exceptionsOfTheRealJvm() {
        String[] none = new String[2];
        ErrorGuide.Explanation npe = thrown(() -> none[1].length());
        assertEquals("npe-call", npe.id);
        assertTrue(npe.meaning, npe.meaning.contains("`String.length()`"));
        assertEquals("npe", thrown(() -> { throw new NullPointerException(); }).id);
        ErrorGuide.Explanation array = thrown(() -> new int[3][5].clone()[7]);
        assertEquals("array-index", array.id);
        assertTrue(array.meaning, array.meaning.contains("element 7, and the array has 3"));
        assertEquals("string-index", thrown(() -> "abc".substring(5)).id);
        assertEquals("list-index", thrown(() -> new ArrayList<>(List.of(1)).get(1)).id);
        assertEquals("negative-size", thrown(() -> new int[none[0] == null ? -1 : 1]).id);
        assertEquals("divide-by-zero", thrown(() -> 5 / none.clone().length % (none.length - 2)).id);
        assertEquals("overflow", thrown(() -> Math.addExact(Integer.MAX_VALUE, 1)).id);
        assertEquals("arithmetic", thrown(() ->
                java.math.BigDecimal.ONE.divide(new java.math.BigDecimal(3))).id);
        Object text = "text";
        ErrorGuide.Explanation cast = thrown(() -> (Integer) text);
        assertEquals("class-cast", cast.id);
        assertTrue(cast.meaning, cast.meaning.contains("`java.lang.String`"));
        ErrorGuide.Explanation number = thrown(() -> Integer.parseInt("12 "));
        assertEquals("number-format", number.id);
        assertTrue(number.meaning, number.meaning.contains("“12 ”"));
        assertEquals("number-format-other", thrown(() -> Integer.parseInt((String) null)).id);
        assertEquals("input-mismatch", thrown(() -> new java.util.Scanner("a").nextInt()).id);
        assertEquals("optional-empty", thrown(() -> java.util.Optional.empty().get()).id);
        assertEquals("no-element", thrown(() -> List.of().iterator().next()).id);
        assertEquals("concurrent-modification", thrown(() -> {
            List<Integer> list = new ArrayList<>(List.of(1, 2, 3));
            for (Integer i : list) list.remove(i);
            return null;
        }).id);
        assertEquals("unsupported", thrown(() -> List.of(1).add(2)).id);
        assertEquals("stack-overflow", thrown(() -> endless(1)).id);
        assertEquals("class-not-found", thrown(() -> Class.forName("shop.Basket")).id);
        assertEquals("file-not-found", thrown(() -> new java.io.FileReader("no.txt")).id);
        assertEquals("file-not-found", thrown(() -> Files.readAllLines(new File("no.txt").toPath())).id);
        assertEquals("date-parse", thrown(() -> java.time.LocalDate.parse("01.02.2026")).id);
        assertEquals("date", thrown(() -> java.time.LocalDate.of(2026, 2, 30)).id);
        assertEquals("format", thrown(() -> String.format("%d", "a")).id);
        assertEquals("format", thrown(() -> String.format("%s %s", "a")).id);
        assertEquals("regex", thrown(() -> Pattern.compile("(")).id);
        assertEquals("enum-constant", thrown(() -> Thread.State.valueOf("new")).id);
        assertEquals("illegal-argument", thrown(() -> new ArrayList<>(-1)).id);
        assertEquals("stream-reused", thrown(() -> {
            java.util.stream.Stream<Integer> s = List.of(1).stream();
            return s.count() + s.count();
        }).id);
        assertEquals("monitor-state", thrown(() -> { new Object().notify(); return null; }).id);
        assertEquals("reflection", thrown(() -> String.class.getMethod("no")).id);
        assertEquals("not-serializable", thrown(() -> {
            new java.io.ObjectOutputStream(new java.io.ByteArrayOutputStream())
                    .writeObject(new Object());
            return null;
        }).id);
        assertEquals("assertion", thrown(() -> { throw new AssertionError("no"); }).id);
        assertEquals("other", thrown(() -> { throw new Exception("own"); }).id);
    }

    private static int endless(int n) {
        return endless(n + 1) + 1;
    }

    @Test public void theDeepestCauseIsExplained() {
        ErrorGuide.Explanation e = thrown(() -> {
            try {
                return Integer.parseInt("x");
            } catch (NumberFormatException cause) {
                throw new RuntimeException("Bad settings", cause);
            }
        });
        assertEquals("number-format", e.id);
        String text = "java.lang.RuntimeException: Bad settings\n\tat shop.Main.main(Main.java:4)\n"
                + "Caused by: java.lang.NumberFormatException: For input string: \"x\"\n"
                + "\tat java.base/java.lang.Integer.parseInt(Integer.java:652)\n\t... 1 more\n";
        assertEquals("Main.java:4", guide.console(text, EN).get(0).place);
    }

    @Test public void androidTrace() {
        String output = "Execution Exception:\n2 + 2 = java.lang.reflect.InvocationTargetException\n"
                + "\tat java.lang.reflect.Method.invoke(Native Method)\n"
                + "\tat com.ccs.javadroid.tools.compilers.DexRunner.lambda$run$0(DexRunner.java:226)\n"
                + "Caused by: java.lang.NullPointerException: Attempt to invoke virtual method "
                + "'int java.lang.String.length()' on a null object reference\n"
                + "\tat shop.Main.main(Main.java:7)\n"
                + "\t... 2 more\n";
        List<ErrorGuide.Explanation> found = guide.console(output, UK);
        assertEquals(1, found.size());
        assertEquals("npe-call", found.get(0).id);
        assertEquals("Main.java:7", found.get(0).place);
        assertTrue(found.get(0).meaning, found.get(0).meaning.contains("`java.lang.String.length()`"));
        assertEquals("array-index", guide.console("java.lang.ArrayIndexOutOfBoundsException: "
                + "length=3; index=5\n\tat Main.main(Main.java:3)", UK).get(0).id);
        assertEquals("class-cast", guide.console("Exception in thread \"main\" java.lang."
                + "ClassCastException: java.lang.String cannot be cast to java.lang.Integer\n"
                + "\tat Main.main(Main.java:3)", UK).get(0).id);
        assertEquals("list-index", guide.console("java.lang.IndexOutOfBoundsException: Index: 5, "
                + "Size: 2\n\tat java.util.ArrayList.get(ArrayList.java:437)", UK).get(0).id);
    }

    @Test public void ordinaryOutputHasNothingToExplain() {
        assertTrue(guide.console("Hello\n1, 2, 3\n", UK).isEmpty());
        assertTrue(guide.console("Caught: java.lang.IllegalStateException: no\n", UK).isEmpty());
        assertTrue(guide.console("We meet\n\tat noon (or later)\n", UK).isEmpty());
        assertTrue(guide.console("", UK).isEmpty());
        assertTrue(guide.console(null, UK).isEmpty());
    }

    @Test public void ownExceptionClassAfterThePrefix() {
        ErrorGuide.Explanation e = guide.console("Exception in thread \"main\" shop.NoMoney: 5\n"
                + "\tat shop.Main.pay(Main.java:9)\n", EN).get(0);
        assertEquals("other", e.id);
        assertEquals("shop.NoMoney: 5", e.error);
        assertEquals("Main.java:9", e.place);
    }
}
