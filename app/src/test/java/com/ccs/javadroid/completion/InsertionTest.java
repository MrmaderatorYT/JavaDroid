package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** What the text looks like, and where the caret is, after a suggestion is accepted. */
public class InsertionTest {

    /**
     * Applies a candidate at the {@code |} in {@code source}, the typed prefix
     * being the identifier that ends there, and marks the resulting caret with
     * {@code |} again.
     */
    private static String accept(Candidate c, String source, boolean replace) {
        int caret = source.indexOf('|');
        String text = source.substring(0, caret) + source.substring(caret + 1);
        int start = caret;
        while (start > 0 && Character.isJavaIdentifierPart(text.charAt(start - 1))) start--;
        Insertion edit = Insertion.plan(text, c, caret, caret - start, replace);
        assertNull("this helper is for plain insertions", edit.snippet);
        String after = edit.applyTo(text);
        return after.substring(0, edit.caret) + "|" + after.substring(edit.caret);
    }

    private static Candidate method(String name, boolean hasParameters) {
        Candidate c = new Candidate(Candidate.Kind.METHOD, name);
        c.call = true;
        c.hasParameters = hasParameters;
        return c;
    }

    private static Candidate type(String simple, String qualified) {
        Candidate c = new Candidate(Candidate.Kind.CLASS, simple);
        c.importName = qualified;
        return c;
    }

    @Test
    public void theTypedPrefixIsReplacedByTheName() {
        assertEquals("int x = count|;",
                accept(new Candidate(Candidate.Kind.LOCAL, "count"), "int x = cou|;", false));
    }

    @Test
    public void aCallWithArgumentsLeavesTheCaretBetweenTheParentheses() {
        assertEquals("s.substring(|)", accept(method("substring", true), "s.sub|", false));
    }

    @Test
    public void aCallWithoutArgumentsLeavesTheCaretAfterThem() {
        assertEquals("s.trim()|", accept(method("trim", false), "s.tr|", false));
    }

    @Test
    public void parenthesesAlreadyThereAreNotDoubled() {
        assertEquals("s.substring(|1)", accept(method("substring", true), "s.sub|(1)", false));
    }

    @Test
    public void enterInsertsBeforeTheRestOfTheWordAndTabReplacesIt() {
        Candidate c = new Candidate(Candidate.Kind.FIELD, "userName");
        assertEquals("this.userName|Count = 1;", accept(c, "this.us|Count = 1;", false));
        assertEquals("this.userName| = 1;", accept(c, "this.us|Count = 1;", true));
    }

    @Test
    public void tabOverACallKeepsItsArguments() {
        assertEquals("list.addAll(|items);", accept(method("addAll", true), "list.a|dd(items);", true));
    }

    @Test
    public void aKeywordDoesNotAddASecondSpace() {
        Candidate c = new Candidate(Candidate.Kind.KEYWORD, "return");
        c.insertText = "return ";
        assertEquals("return |x;", accept(c, "ret| x;", false));
        assertEquals("return |", accept(c, "ret|", false));
    }

    @Test
    public void caretBackPutsTheCaretInsideWhatWasInserted() {
        Candidate c = new Candidate(Candidate.Kind.KEYWORD, "if");
        c.insertText = "if ()";
        c.caretBack = 1;
        assertEquals("if (|)", accept(c, "i|", false));
    }

    @Test
    public void aConstructorInFrontOfItsArgumentsReusesThem() {
        Candidate c = new Candidate(Candidate.Kind.CLASS, "StringBuilder");
        c.insertText = "StringBuilder()";
        c.caretBack = 1;
        assertEquals("new StringBuilder(|16)", accept(c, "new StringB|uffer(16)", true));
        assertEquals("new StringBuilder(|)", accept(c, "new StringB|", false));
    }

    @Test
    public void anUnimportedClassBringsItsImportAndTheCaretStaysOnTheName() {
        String source = "package p;\n\nimport java.util.List;\n\nclass A {\n    ArrayL|\n}\n";
        assertEquals("package p;\n\nimport java.util.ArrayList;\nimport java.util.List;\n\n"
                        + "class A {\n    ArrayList|\n}\n",
                accept(type("ArrayList", "java.util.ArrayList"), source, false));
    }

    @Test
    public void addingAnImportCanTidyAwayTheUnusedOnes() {
        String source = "package p;\n\nimport java.io.File;\nimport java.util.List;\n\n"
                + "class A {\n    List<String> a;\n    ArrayL|\n}\n";
        int caret = source.indexOf('|');
        String text = source.replace("|", "");
        Insertion edit = Insertion.plan(text, type("ArrayList", "java.util.ArrayList"), caret, 6, false, true);
        String after = edit.applyTo(text);
        assertEquals("package p;\n\nimport java.util.ArrayList;\nimport java.util.List;\n\n"
                + "class A {\n    List<String> a;\n    ArrayList\n}\n", after);
        assertEquals("the caret stays right after the name",
                after.indexOf("ArrayList\n}") + "ArrayList".length(), edit.caret);
    }

    @Test
    public void withoutANewImportNothingElseIsTouched() {
        String source = "import java.io.File;\nimport java.util.ArrayList;\nclass A {\n    ArrayL|\n}\n";
        int caret = source.indexOf('|');
        String text = source.replace("|", "");
        Insertion edit = Insertion.plan(text, type("ArrayList", "java.util.ArrayList"), caret, 6, false, true);
        assertEquals("import java.io.File;\nimport java.util.ArrayList;\nclass A {\n    ArrayList\n}\n",
                edit.applyTo(text));
    }

    @Test
    public void aStaticMethodFoundByNameIsWrittenWithItsClass() {
        Candidate c = method("requireNonNull", true);
        c.qualifier = "Objects.";
        c.insertText = "Objects.requireNonNull";
        c.importName = "java.util.Objects";
        assertEquals("import java.util.Objects;\n\nclass A { void f() { Objects.requireNonNull(|) } }",
                accept(c, "class A { void f() { requireNo| } }", false));
    }

    @Test
    public void aClassAlreadyImportedIsNotImportedAgain() {
        String source = "import java.util.ArrayList;\nclass A {\n    ArrayL|\n}\n";
        assertEquals("import java.util.ArrayList;\nclass A {\n    ArrayList|\n}\n",
                accept(type("ArrayList", "java.util.ArrayList"), source, false));
    }

    @Test
    public void aNameTakenByAnotherImportIsWrittenInFull() {
        String source = "import java.util.List;\nclass A {\n    Li|\n}\n";
        assertEquals("import java.util.List;\nclass A {\n    java.awt.List|\n}\n",
                accept(type("List", "java.awt.List"), source, false));
    }

    @Test
    public void aPostfixTemplateReplacesTheWholeExpression() {
        String source = "class A { void f() { names.size().va| } }";
        int caret = source.indexOf('|');
        String text = source.replace("|", "");
        Candidate c = new Candidate(Candidate.Kind.POSTFIX, "var");
        c.snippet = "int ${1:size} = names.size();$0";
        c.replaceFrom = text.indexOf("names");
        Insertion edit = Insertion.plan(text, c, caret, 2, false);
        assertNotNull(edit.snippet);
        assertEquals("class A { void f() {  } }", edit.applyTo(text));
        assertEquals("the template starts where the expression did", c.replaceFrom, edit.caret);
    }

    @Test
    public void aTemplateWithAnImportStartsBelowTheNewLine() {
        String text = "package p;\nclass A { void f() { x } }";
        Candidate c = new Candidate(Candidate.Kind.TEMPLATE, "x");
        c.snippet = "List<String> l = new ArrayList<>();$0";
        c.importName = "java.util.ArrayList";
        int caret = text.indexOf("x }") + 1;
        Insertion edit = Insertion.plan(text, c, caret, 1, false);
        String after = edit.applyTo(text);
        assertEquals("package p;\n\nimport java.util.ArrayList;\nclass A { void f() {  } }", after);
        assertEquals(after.indexOf("{  }") + 2, edit.caret);
    }
    // ── The other languages' imports ────────────────────────────────────────

    @Test
    public void aKotlinTypeIsImportedWithoutASemicolon() {
        Candidate c = type("ConcurrentHashMap", "java.util.concurrent.ConcurrentHashMap");
        c.importStyle = Candidate.ImportStyle.KOTLIN;
        assertEquals("package demo\n\nimport java.util.concurrent.ConcurrentHashMap\n\nval m = ConcurrentHashMap|",
                accept(c, "package demo\n\nval m = ConcurrentHash|", false));
    }

    @Test
    public void aCFunctionBringsItsInclude() {
        Candidate c = method("printf", true);
        c.kind = Candidate.Kind.FUNCTION;
        c.importStyle = Candidate.ImportStyle.C_INCLUDE;
        c.importName = "<stdio.h>";
        String added = accept(c, "int main() { prin| }", false);
        assertTrue(added, added.startsWith("#include <stdio.h>\n"));
        assertTrue(added, added.endsWith("\nint main() { printf(|) }"));
        // Already included: nothing is added.
        assertEquals("#include <stdio.h>\nint main() { printf(|) }",
                accept(c, "#include <stdio.h>\nint main() { prin| }", false));
    }

    @Test
    public void anIncludeGoesAfterTheOthers() {
        Candidate c = method("strlen", true);
        c.kind = Candidate.Kind.FUNCTION;
        c.importStyle = Candidate.ImportStyle.C_INCLUDE;
        c.importName = "<string.h>";
        String after = accept(c, "#include <stdio.h>\n#include <stdlib.h>\n\nint f() { strl| }", false);
        assertEquals("#include <stdio.h>\n#include <stdlib.h>\n#include <string.h>\n\nint f() { strlen(|) }", after);
    }
}
