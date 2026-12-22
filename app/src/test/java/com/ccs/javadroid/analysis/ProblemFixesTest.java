package com.ccs.javadroid.analysis;

import static org.junit.Assert.assertEquals;

import com.ccs.javadroid.completion.Intentions.Intention;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ProblemFixesTest {

    /** Every fix at {@code |}, as its kind, subject and the text it leaves, the caret shown. */
    private static String fixes(String source) {
        return fixes("T.java", source);
    }

    static String fixes(String name, String source) {
        int caret = source.indexOf('|');
        String text = source.substring(0, caret) + source.substring(caret + 1);
        StringBuilder sb = new StringBuilder();
        for (Intention fix : ProblemFixes.at(new File(name), text, caret)) {
            String after = fix.applyTo(text);
            sb.append(fix.kind).append(fix.subject.isEmpty() ? "" : " " + fix.subject).append(": ")
                    .append(after, 0, fix.caret).append('|').append(after.substring(fix.caret)).append('\n');
        }
        return sb.toString();
    }

    private static String condition(String before) {
        return fixes("class A { void m() {\n" + before + "|\n} }")
                .replace("class A { void m() {\n", "").replace("\n} }\n", "").replace("|", "");
    }

    @Test
    public void imports() {
        assertEquals("REMOVE_IMPORT Map: import java.util.List;\n|\nclass A { List<A> a; }\n",
                fixes("import java.util.List;\nimport java.util.Map;|\n\nclass A { List<A> a; }"));
        assertEquals("no gap is left where there was nothing else", "REMOVE_IMPORT Map: package a;\n\n|class A {}\n",
                fixes("package a;\n\nimport java.util|.Map;\n\nclass A {}"));
        assertEquals("REMOVE_IMPORT B: import a.C;\nimport a.D;\n|import a.D;\nclass A { D d; }\n"
                        + "REMOVE_UNUSED_IMPORTS 3: import a.D;\n|class A { D d; }\n",
                fixes("import a.C;\nimport a.D;\n|import static a.B;\nimport a.D;\nclass A { D d; }"));
        assertEquals("", fixes("import java.util.List;|\nclass A { List<A> a; }"));
    }

    @Test
    public void fields() {
        assertEquals("REMOVE_FIELD b: class A {\n|    int c;\n}\n",
                fixes("class A {\n    /**\n     * B.\n     */\n    private int b = 1;| // b\n\n    int c;\n}"));
        assertEquals("over several lines", "REMOVE_FIELD b: class A {\n|}\n",
                fixes("class A {\n    private final Map<A, B> b| = new HashMap<A, B>(Arrays.asList(\n        \";\", 2));\n}"));
        assertEquals("REMOVE_FIELD b: class A {\n    |int c;\n}\n", fixes("class A {\n    private int b;| int c;\n}"));
        assertEquals("a call may do something", "", fixes("class A {\n    private int b = register(1);|\n}"));
        assertEquals("another one with it", "", fixes("class A {\n    private int b = 1, c;|\n}"));
    }

    @Test
    public void comparingStrings() {
        assertEquals("USE_EQUALS: if (\"x\".equals(a)) return;", condition("if (a == \"x\") return;"));
        assertEquals("USE_EQUALS: return b && !\"a b\".equals(x.get(\"k\")[1].name);",
                condition("return b && x.get(\"k\")[1].name != \"a b\";"));
        assertEquals("USE_EQUALS: boolean b = \"x\".equals(a());", condition("boolean b = \"x\" == a();"));
        assertEquals("a part of a sum", "", condition("boolean b = c + a == \"x\";"));
        assertEquals("", condition("boolean b = a == \"x\" + c;"));
        assertEquals("a cast", "", condition("boolean b = (String) a == \"x\";"));
        assertEquals("", condition("boolean b = \"y\" == \"x\";"));
    }

    @Test
    public void conditions() {
        assertEquals("SIMPLIFY_CONDITION: if (a.b()) return;", condition("if (a.b() == true) return;"));
        assertEquals("SIMPLIFY_CONDITION: if (!a) return;", condition("if (a == false) return;"));
        assertEquals("SIMPLIFY_CONDITION: if (!a) return;", condition("if (a != true) return;"));
        assertEquals("SIMPLIFY_CONDITION: if (!(a && b)) return;", condition("if ((a && b) == false) return;"));
    }

    @Test
    public void emptyHandlersAndSpaces() {
        assertEquals("RENAME_TO_IGNORED e: try { a(); } catch (IOException ignored) {}",
                condition("try { a(); } catch (IOException e) {}"));
        assertEquals("it would hide the other", "", condition("Object ignored = 1; try { a(); } catch (IOException e) {}"));
        assertEquals("TRIM_LINE: class A {|\n}\n", fixes("class A {  |\n}"));
        assertEquals("an indentation", "", fixes("class A {\n    |\n}"));
    }

    @Test
    public void theReportStartsWithWhatMatters() {
        List<ProblemItem> all = new ArrayList<>();
        for (int i = 1; i < 6; i++) all.add(new ProblemItem(ProblemItem.Severity.INFO, "t", null, i));
        all.addAll(Arrays.asList(new ProblemItem(ProblemItem.Severity.WARNING, "w", null, 7),
                new ProblemItem(ProblemItem.Severity.SECURITY, "s", null, 8),
                new ProblemItem(ProblemItem.Severity.ERROR, "e", null, 9)));
        assertEquals("ERROR line 9: e\nSECURITY line 8: s\nWARNING line 7: w\nTIP line 1: t\n... 4 more tips not listed\n",
                ProblemReport.of(all, 4));
        assertEquals("ERROR line 9: e\n... 2 more problems not listed\n... 5 more tips not listed\n",
                ProblemReport.of(all, 1));
    }
}
