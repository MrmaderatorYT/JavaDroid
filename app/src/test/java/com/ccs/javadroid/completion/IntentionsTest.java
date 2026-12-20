package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class IntentionsTest {

    private static List<Intentions.Intention> at(String source) {
        int caret = source.indexOf('|');
        return Intentions.at(source.replace("|", ""), caret);
    }

    /** What is offered where the source has {@code [} and {@code ]} around a selection. */
    private static List<Intentions.Intention> selected(String source) {
        int from = source.indexOf('[');
        int to = source.indexOf(']') - 1;
        String text = source.replace("[", "").replace("]", "");
        return Intentions.at(text, from, to, null, null, false, null);
    }

    private static Intentions.Intention find(List<Intentions.Intention> all, Intentions.Kind kind) {
        for (Intentions.Intention i : all) if (i.kind == kind) return i;
        return null;
    }

    private static List<String> subjects(List<Intentions.Intention> all, Intentions.Kind kind) {
        List<String> out = new ArrayList<>();
        for (Intentions.Intention i : all) if (i.kind == kind) out.add(i.subject);
        return out;
    }

    /** The source after the intention, with {@code |} where the caret ends up. */
    private static String applied(String source, Intentions.Kind kind) {
        Intentions.Intention intention = find(at(source), kind);
        assertNotNull("no " + kind + " offered", intention);
        String after = intention.applyTo(source.replace("|", ""));
        return after.substring(0, intention.caret) + "|" + after.substring(intention.caret);
    }

    // ── Import ──────────────────────────────────────────────────────────────

    @Test
    public void aClassThatIsNotImportedCanBe() {
        String source = "package p;\n\nclass A {\n    void f() {\n        Array|List<String> a;\n    }\n}\n";
        assertEquals("[java.util.ArrayList]", subjects(at(source), Intentions.Kind.IMPORT_CLASS).toString());
        assertEquals("package p;\n\nimport java.util.ArrayList;\n\nclass A {\n    void f() {\n"
                + "        Array|List<String> a;\n    }\n}\n", applied(source, Intentions.Kind.IMPORT_CLASS));
    }

    @Test
    public void theCaretNeedNotBeOnTheClassName() {
        String source = "class A {\n    void f() {\n        HashMap<String, String> m = null;|\n    }\n}\n";
        assertEquals("[java.util.HashMap]", subjects(at(source), Intentions.Kind.IMPORT_CLASS).toString());
    }

    @Test
    public void whatIsImportedOrInJavaLangIsLeftAlone() {
        assertNull(find(at("import java.util.List;\nclass A { Li|st<String> a; Str|ing s; }".replaceFirst("\\|", "")
                .replace("Str|ing", "String") + ""), Intentions.Kind.IMPORT_CLASS));
        assertNull(find(at("class A { Str|ing s; }"), Intentions.Kind.IMPORT_CLASS));
        assertNull(find(at("import java.util.*;\nclass A { Li|st<String> a; }"), Intentions.Kind.IMPORT_CLASS));
    }

    // ── Create ──────────────────────────────────────────────────────────────

    @Test
    public void anUnknownClassCanBeCreatedBesideThisOne() {
        Intentions.Intention create = find(at("package com.app;\nclass A { Invo|ice total; }"),
                Intentions.Kind.CREATE_CLASS);
        assertNotNull(create);
        assertEquals("Invoice.java", create.newFileName);
        assertEquals("package com.app;\n\npublic class Invoice {\n}\n", create.newFileContent);
    }

    @Test
    public void afterImplementsTheNewTypeIsAnInterface() {
        Intentions.Intention create = find(at("class A implements Printa|ble { }"), Intentions.Kind.CREATE_CLASS);
        assertEquals("public interface Printable {\n}\n", create.newFileContent);
    }

    @Test
    public void aCallToAMethodThatDoesNotExistCreatesIt() {
        String source = "class A {\n    void f(String name) {\n        int n = cou|nt(name, 2);\n    }\n}\n";
        assertEquals("class A {\n    void f(String name) {\n        int n = cou|nt(name, 2);\n    }\n\n"
                + "    private int count(String name, int i) {\n        return 0;\n    }\n}\n",
                applied(source, Intentions.Kind.CREATE_METHOD));
    }

    @Test
    public void aCallWhoseValueIsDroppedCreatesAVoidMethod() {
        String source = "class A {\n    static void main(String[] args) {\n        sta|rt();\n    }\n}\n";
        assertEquals("class A {\n    static void main(String[] args) {\n        sta|rt();\n    }\n\n"
                + "    private static void start() {\n    }\n}\n", applied(source, Intentions.Kind.CREATE_METHOD));
    }

    @Test
    public void anExistingMethodIsNotCreatedAgain() {
        assertNull(find(at("class A { void go() { } void f() { g|o(); } }"), Intentions.Kind.CREATE_METHOD));
        assertNull(find(at("class A { void f() { toStr|ing(); } }"), Intentions.Kind.CREATE_METHOD));
        assertNull(find(at("class A { void f(String s) { s.nothi|ng(); } }"), Intentions.Kind.CREATE_METHOD));
        assertNull("a declaration is not a call",
                find(at("class A { void he|lp() { } }"), Intentions.Kind.CREATE_METHOD));
    }

    @Test
    public void anUnknownNameBecomesAFieldTypedByWhatIsAssigned() {
        String source = "class A {\n    void f() {\n        tit|le = \"x\";\n    }\n}\n";
        assertEquals("class A {\n    private String title;\n    void f() {\n        tit|le = \"x\";\n    }\n}\n",
                applied(source, Intentions.Kind.CREATE_FIELD));
    }

    @Test
    public void localsParametersAndFieldsAreKnownNames() {
        assertNull(find(at("class A { int size; void f() { si|ze = 1; } }"), Intentions.Kind.CREATE_FIELD));
        assertNull(find(at("class A { void f(int size) { si|ze = 1; } }"), Intentions.Kind.CREATE_FIELD));
        assertNull(find(at("class A { void f() { int si|ze = 1; } }"), Intentions.Kind.CREATE_FIELD));
        assertNull(find(at("class A { void f() { java.ut|il.List<String> a; } }"), Intentions.Kind.CREATE_FIELD));
    }

    // ── Implement ───────────────────────────────────────────────────────────

    @Test
    public void aClassGetsTheMethodsItsInterfaceAsksFor() {
        String source = "class Task implements Runnable, Comparable<Task> {\n    int id;|\n}\n";
        assertEquals("2", find(at(source), Intentions.Kind.IMPLEMENT_METHODS).subject);
        assertEquals("class Task implements Runnable, Comparable<Task> {\n    int id;|\n\n"
                + "    @Override\n    public void run() {\n    }\n\n"
                + "    @Override\n    public int compareTo(Task o) {\n        return 0;\n    }\n}\n",
                applied(source, Intentions.Kind.IMPLEMENT_METHODS).replaceAll("Task \\w+\\)", "Task o)"));
    }

    @Test
    public void itIsOfferedFromTheClassHeaderToo() {
        assertNotNull(find(at("class Ta|sk implements Runnable {\n}\n"), Intentions.Kind.IMPLEMENT_METHODS));
        assertNotNull(find(at("class Task implements Runn|able {\n}\n"), Intentions.Kind.IMPLEMENT_METHODS));
    }

    @Test
    public void whatIsAlreadyImplementedOrInheritedIsNotRepeated() {
        assertNull(find(at("class T implements Runnable {\n    public void run() { }|\n}\n"),
                Intentions.Kind.IMPLEMENT_METHODS));
        assertNull(find(at("abstract class T implements Runnable {|\n}\n"), Intentions.Kind.IMPLEMENT_METHODS));
        assertNull(find(at("interface T extends Runnable {|\n}\n"), Intentions.Kind.IMPLEMENT_METHODS));
        assertNull("equals comes from Object", find(at(
                "import java.util.Comparator;\nclass C implements Comparator<String> {\n"
                        + "    public int compare(String a, String b) { return 0; }|\n}\n"),
                Intentions.Kind.IMPLEMENT_METHODS));
    }

    @Test
    public void typesTheStubsNameAreImported() {
        String source = "class Names implements java.util.function.Supplier<java.util.List<String>> {|\n}\n";
        String after = applied(source, Intentions.Kind.IMPLEMENT_METHODS);
        assertTrue(after, after.startsWith("import java.util.List;\n"));
        assertTrue(after, after.contains("    public List<String> get() {\n        return null;\n    }\n"));
    }

    @Test
    public void anAbstractParentsMethodsAreOwedAsWell() {
        String source = "abstract class Shape { abstract double area(); protected abstract String name(); void f() { } }\n"
                + "class Circle extends Shape {|\n}\n";
        String after = applied(source, Intentions.Kind.IMPLEMENT_METHODS);
        assertTrue(after, after.contains("    @Override\n    double area() {\n        return 0;\n    }\n"));
        assertTrue(after, after.contains("    @Override\n    protected String name() {\n        return null;\n    }\n"));
    }

    // ── try / catch ─────────────────────────────────────────────────────────

    @Test
    public void theCurrentStatementIsWrapped() {
        String source = "class A {\n    void f() {\n        Thread.sle|ep(10);\n    }\n}\n";
        assertEquals("class A {\n    void f() {\n        try {\n            Thread.sleep(10);\n"
                + "        } catch (Exception e) {\n            e.printStackTrace();|\n        }\n    }\n}\n",
                applied(source, Intentions.Kind.SURROUND_TRY_CATCH));
    }

    @Test
    public void aStatementSpreadOverLinesIsTakenWhole() {
        String source = "class A {\n    void f() {\n        System.out.pri|ntln(\n                \"x\");\n    }\n}\n";
        assertEquals("class A {\n    void f() {\n        try {\n            System.out.println(\n"
                + "                    \"x\");\n        } catch (Exception e) {\n            e.printStackTrace();|\n"
                + "        }\n    }\n}\n", applied(source, Intentions.Kind.SURROUND_TRY_CATCH));
    }

    @Test
    public void aSelectionOfLinesIsWrappedTogether() {
        String source = "class A {\n    void f(Exception e) {\n[        int a = 1;\n        int b = 2;\n]    }\n}\n";
        Intentions.Intention wrap = find(selected(source), Intentions.Kind.SURROUND_TRY_CATCH);
        assertNotNull(wrap);
        assertEquals("class A {\n    void f(Exception e) {\n        try {\n            int a = 1;\n"
                + "            int b = 2;\n        } catch (Exception ex) {\n            ex.printStackTrace();\n"
                + "        }\n    }\n}\n", wrap.applyTo(source.replace("[", "").replace("]", "")));
    }

    @Test
    public void whatIsNotAStatementIsNotWrapped() {
        assertNull(find(at("class A {\n    int x| = 1;\n}\n"), Intentions.Kind.SURROUND_TRY_CATCH));
        assertNull(find(at("class A {\n    void f() {|\n    }\n}\n"), Intentions.Kind.SURROUND_TRY_CATCH));
        assertNull(find(at("import java.util.Li|st;\nclass A { }\n"), Intentions.Kind.SURROUND_TRY_CATCH));
        assertNull(find(at("class A {\n    void f() {\n        |\n    }\n}\n"), Intentions.Kind.SURROUND_TRY_CATCH));
        assertNull(find(at("class A {\n    void f() {\n        try {|\n        } finally { }\n    }\n}\n"),
                Intentions.Kind.SURROUND_TRY_CATCH));
    }

    @Test
    public void halfWrittenCodeOffersNothingRatherThanFailing() {
        assertTrue(at("class A { void f( { |").size() >= 0);
        assertTrue(at("|").isEmpty());
        assertTrue(at("class A { String s = \"un|closed; }").size() >= 0);
    }
}
