package com.ccs.javadroid.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Which calls get the names of their parameters, and where the names come from. */
public class InlayHintsTest {

    /** The hints of the source, each as the parameter's name and the argument it stands at. */
    private static String hints(String source) {
        InlayHints.Index index = InlayHints.index(null, 0);
        InlayHints.addSource(index, source);
        String[] lines = source.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (InlayHints.Hint h : InlayHints.forSource(source, index, 100)) {
            String rest = lines[h.line].substring(h.column);
            sb.append(h.name).append('=').append(rest.split("[,)]")[0]).append(' ');
        }
        return sb.toString().trim();
    }

    @Test
    public void declarationsOfEveryShape() {
        assertEquals("size=5", hints("class A { public static void grow(final int size) { }\n void f() { grow(5); } }"));
        assertEquals("size=5", hints("class A { A(@NonNull int size) { }\n void f() { new A(5); } }"));
        assertEquals("size=5", hints("interface I { <T> List<T> many (int size) ; }\n class B { void f() { many(5); } }"));
        assertEquals("size=5", hints("class A { void g(int size) throws IOException, java.io.EOFException {}\n void f() { g(5); } }"));
        assertEquals("size=5", hints("class A { int g(int size)\n throws IOException\n {}\n void f() { g(5); } }"));
    }

    @Test
    public void severalParametersAndNestedCalls() {
        assertEquals("map=null size=make(1 seed=1", hints("class A { void g(Map<String, Integer> map, int size) {}\n"
                + " int make(int seed) {}\n void f() { g(null, make(1)); } }"));
    }

    @Test
    public void whatIsNotADeclarationNamesNothing() {
        assertEquals("", hints("class A { void f() { foo(5); foo(a, 5); if (x y) { } } }"));
        assertEquals("", hints("class A { void g(int... size) {}\n void f() { g(5); } }"));
        assertEquals("text in a comment is no call", "", hints("class A { void g(int size) {}\n // g(5)\n String s = \"g(5)\"; }"));
    }

    @Test(timeout = 5000)
    public void aLongFileIsReadAtOnce() {
        StringBuilder source = new StringBuilder("class A {\n");
        for (int i = 0; i < 20000; i++) source.append("    private final Map<String, List<Integer>> field").append(i).append(" = null;\n");
        assertEquals("size=5", hints(source + "void g(int size) {}\n void f() { g(5); } }"));
    }
}
