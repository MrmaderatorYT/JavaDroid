package com.ccs.javadroid.analysis;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.javadroid.R;
import com.ccs.javadroid.util.AppPreferences;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** The rules with the device's own regular expressions and texts, and the list that shows them. */
public class ProblemsInstrumentedTest {

    private static final String SOURCE = "import java.util.List;\n\nclass A {\n"
            + "    void f() {\n        int total = 12345;\n        System.out.println(\"a\");\n"
            + "        try { g(); } catch (Exception e) {}\n        // g(); return;\n    }\n}\n";

    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    /** Android rejects some patterns that a desktop takes, and the analyzer would swallow that. */
    @Test
    public void everyRuleSetWorksHere() {
        JavaText text = new JavaText(SOURCE.split("\n", -1));
        File file = new File("ATest.java");
        List<ProblemItem> out = new ArrayList<>();
        Findings found = new Findings(context, file, out);
        StyleRules.analyze(text, found);
        StructureRules.analyze(text, found);
        SafetyRules.analyze(text, found);
        ModernRules.analyze(text, found);
        QualityRules.analyze(text, file.getName(), found);
        SecurityRules.analyze(context, text.raw, file, out);

        List<String> messages = new ArrayList<>();
        for (ProblemItem p : out) messages.add(p.line + p.message);
        assertTrue(messages.toString(), messages.contains("1" + context.getString(R.string.sa_unused_import, "java.util.List")));
        assertTrue(messages.toString(), messages.contains("7" + context.getString(R.string.sa_empty_catch)));
        assertTrue(messages.toString(), messages.contains("5" + context.getString(R.string.sa_magic_number, "12345")));
        assertTrue(messages.toString(), messages.contains("8" + context.getString(R.string.sa_commented_code)));
    }

    @Test
    public void theKotlinRulesWorkHereToo() {
        String source = "import java.io.File\nimport java.util.Date\n\nclass A(val db: Db) {\n"
                + "    private val unused = 1\n    private fun idle() {}\n"
                + "    fun f(name: String): Date {\n        var fixed = 2\n        val lost = 3\n"
                + "        try { g(fixed) } catch (e: Exception) {}\n"
                + "        db.rawQuery(\"SELECT * FROM t WHERE n = '$name'\", null)\n"
                + "        return find(name)!!\n    }\n}\n";
        File file = new File("/A.kt");
        List<String> messages = new ArrayList<>();
        for (ProblemItem p : StaticAnalyzer.analyzeSource(context, file, source)) messages.add(p.line + p.message);
        for (String expected : new String[] {
                "1" + context.getString(R.string.sa_unused_import, "java.io.File"),
                "5" + context.getString(R.string.sa_kt_unused_property, "unused"),
                "6" + context.getString(R.string.sa_kt_unused_function, "idle"),
                "8" + context.getString(R.string.sa_kt_never_modified, "fixed"),
                "9" + context.getString(R.string.sa_kt_unused_variable, "lost"),
                "10" + context.getString(R.string.sa_empty_catch)}) {
            assertTrue(expected + " in " + messages, messages.contains(expected));
        }
        boolean query = false;
        for (String m : messages) query |= m.startsWith("11");
        assertTrue("the query put together from text: " + messages, query);
    }

    @Test
    public void theFixesWorkHere() {
        File file = new File("/A.java");
        assertEquals("[REMOVE_IMPORT]", fixes(file, "import java.util.List;|\n\nclass A {}\n"));
        assertEquals("[REMOVE_FIELD]", fixes(file, "class A {\n    private int b;|\n}\n"));
        assertEquals("[USE_EQUALS]", fixes(file, "class A { boolean f(String a) {\n    return a == \"x\";|\n} }\n"));
        assertEquals("[SIMPLIFY_CONDITION]", fixes(file, "class A { void f(boolean a) {\n    if (a == true) f(a);|\n} }\n"));
        assertEquals("[RENAME_TO_IGNORED]", fixes(file, "class A { void f() {\n    try { f(); } catch (Exception e) {}|\n} }\n"));
        assertEquals("[MAKE_VAL]", fixes(new File("/A.kt"), "fun f() {\n    var a = 1|\n    println(a)\n}\n"));
    }

    private static String fixes(File file, String marked) {
        List<Object> kinds = new ArrayList<>();
        for (com.ccs.javadroid.completion.Intentions.Intention i
                : ProblemFixes.at(file, marked.replace("|", ""), marked.indexOf('|'))) kinds.add(i.kind);
        return kinds.toString();
    }

    @Test
    public void adviceIsHiddenUntilAskedFor() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            File file = new File("/A.java");
            AppPreferences prefs = new AppPreferences(context);
            ProblemsAdapter adapter = new ProblemsAdapter(context);
            assertFalse(prefs.isProblemSeverityShown("INFO"));
            for (ProblemItem.Severity s : ProblemItem.Severity.values()) {
                assertEquals(s != ProblemItem.Severity.INFO, prefs.isProblemSeverityShown(s.name()));
                adapter.setSeverityShown(s, prefs.isProblemSeverityShown(s.name()));
            }
            adapter.setItems(StaticAnalyzer.analyzeSource(context, file, SOURCE));
            assertEquals("the import and the catch", 2, adapter.getItemCount());
            assertEquals(2, adapter.shownIn(file).size());
            assertTrue(adapter.countOf(ProblemItem.Severity.INFO) > 3);

            adapter.setSeverityShown(ProblemItem.Severity.INFO, true);
            assertEquals(2 + adapter.countOf(ProblemItem.Severity.INFO), adapter.shownIn(file).size());
            assertEquals(0, adapter.shownIn(new File("/B.java")).size());
        });
    }
}
