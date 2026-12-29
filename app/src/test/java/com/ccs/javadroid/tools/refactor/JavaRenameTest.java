package com.ccs.javadroid.tools.refactor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class JavaRenameTest {

    /** The build's own copy of what the device compiles against. */
    static final JavaIndex.Platform PLATFORM = new JavaIndex.Platform(
            new File("build/generated/assets/javase-symbols/javase-21-symbols.jar"), true, "", "21");

    static File file(String name) { return new File("/project/src/" + name); }

    /** Sources by name; {@code |} in one of them is the caret. */
    static final class Case {
        final Map<File, String> sources = new LinkedHashMap<>();
        File file;
        int offset;

        Case(String... namesAndTexts) {
            for (int i = 0; i < namesAndTexts.length; i += 2) {
                String text = namesAndTexts[i + 1];
                int caret = text.indexOf('|');
                if (caret >= 0) {
                    file = file(namesAndTexts[i]);
                    offset = caret;
                    text = text.substring(0, caret) + text.substring(caret + 1);
                }
                sources.put(file(namesAndTexts[i]), text);
            }
        }

        Refactoring to(String name) {
            return JavaRename.plan(PLATFORM, sources, file, offset, name);
        }

        String after(String fileName, String newName) {
            Refactoring r = to(newName);
            assertTrue(r.refusal + ": " + r.detail, r.possible());
            return r.after(sources).get(file(fileName));
        }
    }

    @Test public void aFieldIsRenamedBehindThisAndBehindAnObject() {
        Case c = new Case("Counter.java", "class Counter { int |count; void add(int count) {"
                + " this.count += count; } int twice(Counter o) { return o.count + this.count; } }",
                "Other.java", "class Other { int count = 1; int get(Counter c) { return c.count + count; } }");
        assertEquals("class Counter { int total; void add(int count) {"
                + " this.total += count; } int twice(Counter o) { return o.total + this.total; } }",
                c.after("Counter.java", "total"));
        assertEquals("class Other { int count = 1; int get(Counter c) { return c.total + count; } }",
                c.after("Other.java", "total"));
    }

    @Test public void aMethodTakesItsCallsReferencesAndOverridesAlong() {
        Case c = new Case(
                "Shape.java", "interface Shape { double |area(); }",
                "Square.java", "class Square implements Shape { public double area() { return 1; } }",
                "Use.java", "import java.util.function.*; class Use { double area(int a) { return a; }"
                        + " double sum(Square s) { ToDoubleFunction<Shape> f = Shape::area;"
                        + " return s.area() + f.applyAsDouble(s) + area(2); } }");
        assertEquals("interface Shape { double size(); }", c.after("Shape.java", "size"));
        assertEquals("class Square implements Shape { public double size() { return 1; } }",
                c.after("Square.java", "size"));
        assertEquals("import java.util.function.*; class Use { double area(int a) { return a; }"
                + " double sum(Square s) { ToDoubleFunction<Shape> f = Shape::size;"
                + " return s.size() + f.applyAsDouble(s) + area(2); } }", c.after("Use.java", "size"));
    }

    @Test public void aGenericOverrideIsTheSameMethod() {
        Case c = new Case("A.java", "interface Sink<T> { void take(T t); }"
                + " class A implements Sink<String> { public void |take(String s) {} void take(int i) {} }");
        assertEquals("interface Sink<T> { void accept(T t); }"
                + " class A implements Sink<String> { public void accept(String s) {} void take(int i) {} }",
                c.after("A.java", "accept"));
    }

    @Test public void onlyOneOverloadChanges() {
        Case c = new Case("A.java", "class A { void |f(int a) {} void f(String s) { f(1); f(\"\"); } }");
        assertEquals("class A { void g(int a) {} void f(String s) { g(1); f(\"\"); } }",
                c.after("A.java", "g"));
    }

    @Test public void aTypeTakesItsFileConstructorsImportsAndJavadoc() {
        Case c = new Case(
                "p/Item.java", "package p; public class It|em { public Item() {} static int n; }",
                "q/Box.java", "package q; import p.Item; /** Holds {@link Item}. */"
                        + " class Box { java.util.List<Item> all; p.Item one = new Item(); String item = \"Item\"; }");
        Refactoring r = c.to("Thing");
        assertTrue(r.refusal + ": " + r.detail, r.possible());
        assertEquals(file("p/Thing.java"), r.renameTo);
        assertEquals("package p; public class Thing { public Thing() {} static int n; }",
                r.after(c.sources).get(file("p/Thing.java")));
        assertEquals("package q; import p.Thing; /** Holds {@link Thing}. */"
                + " class Box { java.util.List<Thing> all; p.Thing one = new Thing(); String item = \"Item\"; }",
                r.after(c.sources).get(file("q/Box.java")));
    }

    @Test public void aLocalStaysInItsMethod() {
        Case c = new Case("A.java", "class A { int i; int f() { int |i = 1; return i + this.i; }"
                + " int g() { return i; } }");
        assertEquals("class A { int i; int f() { int n = 1; return n + this.i; }"
                + " int g() { return i; } }", c.after("A.java", "n"));
    }

    @Test public void lambdaParametersAndStaticImports() {
        Case c = new Case("p/M.java", "package p; public class M { public static int |max = 3; }",
                "A.java", "import static p.M.max; class A { java.util.function.IntUnaryOperator f ="
                        + " max -> max + 1; int g = max; }");
        assertEquals("import static p.M.top; class A { java.util.function.IntUnaryOperator f ="
                + " max -> max + 1; int g = top; }", c.after("A.java", "top"));
    }

    @Test public void aRecordComponentIsOneName() {
        Case c = new Case("P.java", "record P(int |x, int y) { P { if (x < 0) throw new RuntimeException(); }"
                + " int sum() { return x + this.x + x() + y; } }",
                "A.java", "class A { int f(P p) { return p.x() + p.y(); }"
                        + " int g(Object o) { return o instanceof P(int x, int y) ? x : 0; } }");
        assertEquals("record P(int left, int y) { P { if (left < 0) throw new RuntimeException(); }"
                + " int sum() { return left + this.left + left() + y; } }", c.after("P.java", "left"));
        assertEquals("class A { int f(P p) { return p.left() + p.y(); }"
                + " int g(Object o) { return o instanceof P(int x, int y) ? x : 0; } }",
                c.after("A.java", "left"));
    }

    @Test public void enumConstantsInASwitch() {
        Case c = new Case("E.java", "enum E { |A, B }",
                "S.java", "class S { int f(E e) { switch (e) { case A: return 1; default: return E.A.ordinal(); } } }");
        assertEquals("class S { int f(E e) { switch (e) { case FIRST: return 1; default: return E.FIRST.ordinal(); } } }",
                c.after("S.java", "FIRST"));
    }

    @Test public void aLibraryMethodIsRefused() {
        Case c = new Case("A.java", "class A { @Override public String |toString() { return \"\"; } }");
        Refactoring r = c.to("text");
        assertEquals(Refactoring.Refusal.LIBRARY, r.refusal);
        assertEquals("java.lang.Object", r.detail);
        assertEquals(Refactoring.Refusal.LIBRARY, new Case("A.java",
                "class A { int f(String s) { return s.|length(); } }").to("size").refusal);
        assertEquals(Refactoring.Refusal.LIBRARY, new Case("A.java",
                "class A implements Runnable { public void |run() {} }").to("go").refusal);
    }

    @Test public void aTakenNameIsRefused() {
        assertEquals(Refactoring.Refusal.CONFLICT, new Case("A.java",
                "class A { int |a; int b; }").to("b").refusal);
        assertEquals(Refactoring.Refusal.CONFLICT, new Case("A.java", "class |A {}",
                "B.java", "class B {}").to("B").refusal);
    }

    @Test public void aNameThatWouldBeHiddenIsRefused() {
        Refactoring r = new Case("A.java",
                "class A {\n int |a;\n int f(int b) { return a; } }").to("b");
        assertEquals(Refactoring.Refusal.CHANGES_MEANING, r.refusal);
        assertEquals("A.java:3", r.detail);
    }

    @Test public void errorsThatWereThereBeforeDoNotForbidIt() {
        Case c = new Case("A.java", "class A { int |a; int f() { return a + missing; } }");
        assertEquals("class A { int b; int f() { return b + missing; } }", c.after("A.java", "b"));
    }

    @Test public void usagesAreThoseOfTheSymbol() {
        Case c = new Case("A.java", "class A { int |n; int f(int n) { return n + this.n; } }",
                "B.java", "class B { int n; int f(A a) { return a.n + n; } }");
        List<JavaIndex.Occurrence> found = JavaRename.usages(PLATFORM, c.sources, c.file, c.offset);
        assertEquals(3, found.size());
        Case nothing = new Case("A.java", "class A { /* |word */ }");
        assertNull(JavaRename.usages(PLATFORM, nothing.sources, nothing.file, nothing.offset));
        assertFalse(nothing.to("x").possible());
    }
}
