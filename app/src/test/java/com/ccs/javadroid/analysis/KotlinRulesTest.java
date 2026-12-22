package com.ccs.javadroid.analysis;

import static org.junit.Assert.assertEquals;

import com.ccs.javadroid.R;

import org.junit.Test;

import java.io.File;

public class KotlinRulesTest {

    /** Everything but the tips, by line; the messages of the rules for Kotlin by a short name. */
    private static String warnings(String source) {
        StringBuilder sb = new StringBuilder();
        for (ProblemItem p : StaticAnalyzer.analyzeSource(null, new File("T.kt"), source)) {
            if (p.severity == ProblemItem.Severity.INFO) continue;
            String name = p.rule == R.string.sa_unused_import ? "import"
                    : p.rule == R.string.sa_duplicate_import ? "duplicate"
                    : p.rule == R.string.sa_kt_unused_property ? "property"
                    : p.rule == R.string.sa_kt_unused_function ? "function"
                    : p.rule == R.string.sa_kt_unused_variable ? "variable"
                    : p.rule == R.string.sa_kt_never_modified ? "val"
                    : p.rule == R.string.sa_empty_catch ? "catch"
                    : p.rule == R.string.sec_sql_concat ? "sql" : "#" + p.rule;
            int space = p.message.indexOf(' ');
            sb.append(p.line).append(' ').append(name).append(space < 0 ? "" : p.message.substring(space)).append('\n');
        }
        return sb.toString();
    }

    @Test
    public void ordinaryCodeHasNoWarnings() {
        assertEquals("", warnings("package a\n\nimport java.io.File\nimport kotlin.properties.getValue\n"
                + "import b.Other as Mine\nimport c.Doc\nimport d.shown\n\n/* /* nested */ private val x = 1 */\n"
                + "/** See [Doc]. */\nclass A(private val name: String, var open: Int = 0) {\n"
                + "    var shared = 1\n    private var seen = 0\n        private set\n    private var count = 0\n"
                + "    private val files = mutableListOf<File>()\n    @Inject private lateinit var service: Mine\n"
                + "    private val String.half get() = length / 2\n"
                + "    fun go(times: Int) {\n        var i = 0\n        while (i < times) { i++; count += 1 }\n"
                + "        val (a, b) = pair()\n        val text = \"$name: ${files.size + \"${shown()}\".half}\"\n"
                + "        println(text + seen)\n        var last: Int = 0\n        files.forEach { last = it.length() }\n"
                + "        try { last.go() } catch (_: Exception) {}\n        listOf(1).map { x -> x == 2 }\n    }\n"
                + "    private operator fun plus(o: A) = this\n    @Preview\n    private fun Look() {}\n}\n"
                + "data class D(private val id: Int)\nprivate fun helper() = A(\"\")\nval made = helper()\n"));
    }

    @Test
    public void whatIsNotUsed() {
        assertEquals("2 duplicate a.B\n1 import a.B\n3 import Short\n5 property gone\n6 property KEY\n7 function idle\n"
                + "8 variable x\n", warnings("import a.B\nimport a.B\nimport a.Long as Short\nclass A(\n"
                + "    private val gone: Int) {\n    private companion object { private const val KEY = \"idle KEY B\" }\n"
                + "    private fun <T> List<T>.idle() {\n        val x = 1\n    }\n}\n"));
    }

    @Test
    public void whatNeverChanges() {
        assertEquals("2 val a\n5 val b\n6 val c\n", warnings("class A(f: () -> Unit = {}) {\n"
                + "    private var a = 1\n    var open = a\n    fun go() {\n        var b: Int = 1\n"
                + "        var c = b\n        listOf(c).forEach { print(open) }\n    }\n}\n"));
    }

    @Test
    public void handlersAndQueries() {
        assertEquals("2 catch\n4 catch\n9 sql\n", warnings("fun a(db: Db, id: String) {\n"
                + "    try { b() } catch (e: Exception) { }\n    try { b() }\n    catch (e: IOException) {\n    }\n"
                + "    try { b() } catch (e: IOException) { /* nothing to do */ }\n"
                + "    db.rawQuery(\"select * from $TABLE where id = ?\", id)\n"
                + "    db.rawQuery(\"select * from t where id = 1\", id)\n"
                + "    db.rawQuery(\"select * from t where id = $id\", null)\n}\n"));
    }

    @Test
    public void fixes() {
        assertEquals("REMOVE_IMPORT B: |class A\n", ProblemFixesTest.fixes("T.kt", "import a.B as C|\nclass A"));
        assertEquals("REMOVE_FIELD x: class A {\n|    val y = 1\n}\n",
                ProblemFixesTest.fixes("T.kt", "class A {\n    private val x = listOf(1, 2)|\n    val y = 1\n}"));
        assertEquals("a call may do something", "",
                ProblemFixesTest.fixes("T.kt", "class A {\n    private val x = open()|\n}"));
        assertEquals("its caller passes it", "",
                ProblemFixesTest.fixes("T.kt", "class A(\n    private val x: Int|\n) {\n}"));
        assertEquals("goes on below", "",
                ProblemFixesTest.fixes("T.kt", "class A {\n    private val x: Int|\n        get() = 1\n}"));
        assertEquals("MAKE_VAL a: fun f() {\n    val| a = 1\n    print(a)\n}\n",
                ProblemFixesTest.fixes("T.kt", "fun f() {\n    var a = 1|\n    print(a)\n}"));
        assertEquals("RENAME_TO_IGNORED e: fun f() { try { a() } catch (ignored|: Exception) {} }\n",
                ProblemFixesTest.fixes("T.kt", "fun f() { try { a() } catch (e: Exception) {}| }"));
    }
}
