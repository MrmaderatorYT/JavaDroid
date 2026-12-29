package com.ccs.javadroid.tools.refactor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

public class JavaExtractTest {

    private static final File FILE = new File("/project/src/A.java");

    /** What the selection between the two bars becomes; a refusal reads as "!REASON". */
    private static String run(String kind, String marked, String name) {
        int from = marked.indexOf('|');
        int to = marked.indexOf('|', from + 1) - 1;
        String text = marked.replaceFirst("\\|", "").replaceFirst("\\|", "");
        Map<File, String> sources = new LinkedHashMap<>();
        sources.put(FILE, text);
        Refactoring r = kind.equals("variable")
                ? JavaExtract.variable(JavaRenameTest.PLATFORM, sources, FILE, from, to, name)
                : kind.equals("method")
                ? JavaExtract.method(JavaRenameTest.PLATFORM, sources, FILE, from, to, name)
                : JavaExtract.inline(JavaRenameTest.PLATFORM, sources, FILE, from);
        if (!r.possible()) return "!" + r.refusal + (r.detail.isEmpty() ? "" : " " + r.detail);
        return r.apply(sources).get(FILE);
    }

    private static String variable(String marked) { return run("variable", marked, "v"); }
    private static String method(String marked) { return run("method", marked, "part"); }
    private static String inline(String marked) { return run("inline", marked.replace("|", "||"), ""); }

    private static String body(String... lines) {
        return "class A {\n    int n;\n    int f(int a, int[] xs) {\n        "
                + String.join("\n        ", lines) + "\n    }\n}\n";
    }

    @Test public void anExpressionBecomesAVariable() {
        assertEquals(body("int v = a * 2;", "return v + n;"), variable(body("return |a * 2| + n;")));
        assertEquals(body("String v = (\"x\" + a);", "return v.length();"),
                variable(body("return |(\"x\" + a)|.length();")));
        assertEquals(body("int v = Math.max(a, 1);", "return a;"),
                variable(body("|Math.max(a, 1)|;", "return a;")));
    }

    @Test public void aTypeThatIsNotImportedIsLeftToTheCompiler() {
        assertEquals(body("var v = java.util.List.of(a);", "return v.size();"),
                variable(body("return |java.util.List.of(a)|.size();")));
    }

    @Test public void whatRunsManyTimesIsNotMovedOut() {
        String refused = "!EVALUATED_ELSEWHERE";
        assertEquals(refused, variable(body("while (|a > n|) a--;", "return a;")));
        assertEquals(refused, variable(body("for (int i = 0; i < |xs.length|; i++) n++;", "return a;")));
        assertEquals(refused, variable(body("if (xs != null && |xs.length > 1|) return 1;", "return a;")));
        assertEquals(refused, variable(body("if (a > 1) return |a * 2|;", "return a;")));
        assertEquals(refused, variable(body("Runnable r = () -> System.out.println(|a + 1|);", "return a;")));
    }

    @Test public void halfAnExpressionIsNotOne() {
        assertEquals("!NOTHING_HERE", variable(body("return a |* 2 +| n;")));
        assertEquals("!NOTHING_HERE", variable(body("|a| = 2;", "return a;")));
    }

    @Test public void statementsBecomeAMethod() {
        assertEquals("class A {\n    int n;\n    int f(int a, int[] xs) {\n        int s = part(xs);\n"
                        + "        return s + a;\n    }\n\n    private int part(int[] xs) {\n        int s = 0;\n"
                        + "        for (int x : xs) {\n            s += x;\n        }\n        return s;\n    }\n}\n",
                method(body("|int s = 0;", "for (int x : xs) {", "    s += x;", "}|", "return s + a;")));
    }

    @Test public void aChangedVariableComesBack() {
        String out = method(body("|a += n;|", "return a;"));
        assertTrue(out, out.contains("a = part(a);\n") && out.contains("private int part(int a) {\n"
                + "        a += n;\n        return a;\n"));
        String loop = method(body("for (int x : xs) {", "    |a += x;|", "}", "return 0;"));
        assertTrue(loop, loop.contains("            a = part(a, x);"));
    }

    @Test public void aReturnAtTheEndIsKept() {
        String out = method(body("int k = a;", "|k++;", "return k * 2;|"));
        assertTrue(out, out.contains("return part(k);") && out.contains("private int part(int k) {"));
    }

    @Test public void whatOneMethodCannotReturnIsRefused() {
        assertEquals("!SEVERAL_RESULTS p, q", method(body("|int p = 1;", "int q = 2;|", "return p + q;")));
        assertEquals("!EARLY_EXIT", method(body("|if (a > 1) return 1;|", "return a;")));
        assertTrue(method(body("for (int x : xs) {", "    |if (x > 1) break;|", "}", "return a;"))
                .startsWith("!CONFLICT"));
    }

    @Test public void staticAndThrowsAreCarriedOver() {
        String out = run("method", "class A {\n  static void f(java.io.Reader r) throws java.io.IOException {\n"
                + "    |r.read();|\n  }\n}\n", "part");
        assertEquals("class A {\n  static void f(java.io.Reader r) throws java.io.IOException {\n"
                + "    part(r);\n  }\n\n  private static void part(java.io.Reader r) throws java.io.IOException {\n"
                + "    r.read();\n  }\n}\n", out);
    }

    @Test public void aMethodIsInlined() {
        assertEquals("class A {\n  int g(int b) { return ((b + 1) * 2) + (3 * 2); }\n}\n",
                inline("class A {\n  int |twice(int x) { return x * 2; }\n"
                        + "  int g(int b) { return twice(b + 1) + twice(3); }\n}\n"));
        assertEquals("class A {\n  int n;\n  void g(int b) {\n    n = b;\n    n++;\n  }\n}\n",
                inline("class A {\n  int n;\n  void set(int x) {\n    n = x;\n    n++;\n  }\n"
                        + "  void g(int b) {\n    |set(b);\n  }\n}\n"));
        assertEquals("class A {\n  double g(int b) { return ((long) b) * 2; }\n}\n",
                inline("class A {\n  long |wide(int x) { return x; }\n"
                        + "  double g(int b) { return wide(b) * 2; }\n}\n"));
    }

    @Test public void whatCannotBeInlinedSafelyIsRefused() {
        assertEquals("!CANNOT_INLINE f", inline("class A { int |f(int x) { return x <= 0 ? 0 : f(x - 1); } }"));
        assertEquals("!CANNOT_INLINE f", inline(
                "class A { int i; int |f(int x) { return x + x; } int g() { return f(i++); } }"));
        assertEquals("!CANNOT_INLINE f", inline(
                "class A { int n; int |f() { return n; } int g(A o) { return o.f(); } }"));
        assertEquals("!LIBRARY java.lang.Object", inline(
                "class A { public int |hashCode() { return 1; } }"));
    }
}
