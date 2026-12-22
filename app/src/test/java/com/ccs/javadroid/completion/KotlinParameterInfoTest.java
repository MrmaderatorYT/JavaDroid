package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.File;
import java.util.Collections;
import java.util.List;

/** The parameters shown while a Kotlin call is being written. */
public class KotlinParameterInfoTest {

    private static ParameterInfo at(String marked, List<JarIndex> jars) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return KotlinParameterInfo.at(text, caret, null, null, jars, false, null);
    }

    private static ParameterInfo at(String marked) {
        return at(marked, Collections.<JarIndex>emptyList());
    }

    /** The overloads, the parameter the caret is at in brackets; those that do not fit start with a cross. */
    private static String shown(ParameterInfo info) {
        assertNotNull("no call found", info);
        StringBuilder sb = new StringBuilder();
        for (ParameterInfo.Signature s : info.signatures) {
            if (sb.length() > 0) sb.append(" | ");
            boolean fits = info.fits(s);
            if (!fits) sb.append('x');
            sb.append('(');
            for (int i = 0; i < s.parameters.size(); i++) {
                if (i > 0) sb.append(", ");
                boolean current = fits && info.currentIn(s) == i;
                sb.append(current ? "[" : "").append(s.parameters.get(i)).append(current ? "]" : "");
            }
            sb.append(')');
        }
        return sb.toString();
    }

    private static final String DECLARED = "\nfun send(to: String, times: Int = 1, vararg parts: String) {}\n"
            + "class Point(val x: Int, val y: Int) {\n    constructor(both: Int) : this(both, both)\n"
            + "    fun move(dx: Int, dy: Int = 0) {}\n"
            + "    companion object { fun parse(text: String): Point? = null }\n"
            + "    class Style(val name: String)\n}\n";

    @Test
    public void aFunctionOfTheFile() {
        assertEquals("([to: String], times: Int = …, vararg parts: String)", shown(at("fun f() { send(|) }" + DECLARED)));
        assertEquals("(to: String, [times: Int = …], vararg parts: String)", shown(at("fun f() { send(\"a, b\", |) }" + DECLARED)));
        assertEquals("(to: String, times: Int = …, [vararg parts: String])",
                shown(at("fun f() { send(\"a\", 2, \"b\", \"c|\") }" + DECLARED)));
    }

    @Test
    public void anArgumentGivenByName() {
        assertEquals("(to: String, [times: Int = …], vararg parts: String)",
                shown(at("fun f() { send(times = |) }" + DECLARED)));
        assertEquals("x(to: String, times: Int = …, vararg parts: String)",
                shown(at("fun f() { send(nothing = |) }" + DECLARED)));
    }

    @Test
    public void constructorsAndMembers() {
        assertEquals("x(both: Int) | (x: Int, [y: Int])", shown(at("val p = Point(1, |)" + DECLARED)));
        assertEquals("(dx: Int, [dy: Int = …])", shown(at("fun f(p: Point) { p.move(1, |) }" + DECLARED)));
        assertEquals("(dx: Int, [dy: Int = …])", shown(at("fun f(p: Point?) { p?.move(1, |) }" + DECLARED)));
        assertEquals("([text: String])", shown(at("val p = Point.parse(|)" + DECLARED)));
        assertEquals("([name: String])", shown(at("val s = Point.Style(|)" + DECLARED)));
        assertEquals("([both: Int]) | ([x: Int], y: Int)",
                shown(at("class Point(val x: Int, val y: Int) { constructor(both: Int) : this(|) }")));
    }

    @Test
    public void aFunctionHeldByAVariable() {
        assertEquals("(Int, [String])", shown(at("fun f(done: (Int, String) -> Unit) { done(1, |) }")));
    }

    @Test
    public void javaAndTheStandardLibrary() {
        assertEquals("x(startIndex: Int) | (startIndex: Int, [endIndex: Int])",
                shown(at("fun f(s: String) { s.substring(1, |) }")));
        assertNotNull(at("val f = java.io.File(|)"));
        assertNotNull(at("val n = Integer.parseInt(|)"));
    }

    @Test
    public void theInnermostCallIsTheOneShown() {
        assertEquals("([text: String])", shown(at("fun f(p: Point) { p.move(Point.parse(|), 1) }" + DECLARED)));
        assertEquals("(dx: Int, [dy: Int = …])", shown(at("fun f(p: Point) { p.move(maxOf(1, 2), (3 + |)) }" + DECLARED)));
        assertEquals("([to: String], times: Int = …, vararg parts: String)",
                shown(at("fun f(n: Int) { send(\"n is ${n + |}\") }" + DECLARED)));
        assertEquals("(to: String, [times: Int = …], vararg parts: String)",
                shown(at("fun f() { send(listOf<Pair<Int, Int>>().toString(), |) }" + DECLARED)));
    }

    @Test
    public void whereNothingIsCalled() {
        for (String none : new String[] {"fun f(a: Int, |) {}", "class A(val a: Int, |)", "fun f() { listOf(1).map { | } }",
                "fun f() { if (|) {} }", "fun f() { for (i in |) {} }", "fun f() { // send(|\n}", "val x = (1 + |)",
                "fun f() { send(1)| }" + DECLARED, "class A { constructor(a: Int, |) }", "|", "fun f() { unknown(|) }"}) {
            assertNull(none, at(none));
        }
    }

    @Test
    public void aLibrarysFunction() throws Exception {
        JarIndex jar = JarIndex.of(new File(kotlinx.coroutines.CoroutineScope.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()), false);
        assertEquals("([context: CoroutineContext = …], start: CoroutineStart = …, block: suspend CoroutineScope.() -> Unit)",
                shown(at("import kotlinx.coroutines.*\nfun main() = runBlocking {\n    launch(|) { }\n}\n",
                        Collections.singletonList(jar))));
    }
}
