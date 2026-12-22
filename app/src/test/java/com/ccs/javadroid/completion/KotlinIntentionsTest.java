package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.ccs.javadroid.completion.Intentions.Intention;
import com.ccs.javadroid.completion.Intentions.Kind;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** What Alt+Enter offers in Kotlin, and what the file looks like afterwards. */
public class KotlinIntentionsTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private File root;
    private List<JarIndex> jars = Collections.emptyList();

    private static String clean(String marked) {
        return marked.replace("|", "");
    }

    /** One caret, or two for a selection. */
    private List<Intention> at(String marked) {
        int from = marked.indexOf('|');
        int to = marked.lastIndexOf('|');
        return KotlinIntentions.at(clean(marked), from, to == from ? from : to - 1, root, null, jars, false, null);
    }

    private Intention find(String marked, Kind kind, String subject) {
        for (Intention i : at(marked)) {
            if (i.kind == kind && (subject == null || i.subject.equals(subject))) return i;
        }
        return null;
    }

    private String apply(String marked, Kind kind, String subject) {
        Intention found = find(marked, kind, subject);
        if (found == null) {
            StringBuilder sb = new StringBuilder();
            for (Intention i : at(marked)) sb.append(i.kind).append(' ').append(i.subject).append("; ");
            throw new AssertionError(kind + " is not offered; there is " + sb);
        }
        return found.applyTo(clean(marked));
    }

    private void lacks(Kind kind, String marked) {
        assertNull(kind + " offered for " + marked, find(marked, kind, null));
    }

    private void project(String name, String text) throws Exception {
        if (root == null) root = temp.newFolder("project");
        File f = new File(root, "src/main/kotlin/" + name);
        assertTrue(f.getParentFile().isDirectory() || f.getParentFile().mkdirs());
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private void coroutines() throws Exception {
        jars = Collections.singletonList(JarIndex.of(new File(kotlinx.coroutines.CoroutineScope.class
                .getProtectionDomain().getCodeSource().getLocation().toURI()), false));
    }

    // ── Imports ─────────────────────────────────────────────────────────────

    @Test
    public void aClassOfThePlatform() {
        assertEquals("package a\n\nimport java.io.File\n\nval f = File(\"x\")\n",
                apply("package a\n\nval f = Fi|le(\"x\")\n", Kind.IMPORT_CLASS, "java.io.File"));
        // Anywhere on the line, too.
        assertTrue(find("package a\n\nval |f = File(\"x\")\n", Kind.IMPORT_CLASS, "java.io.File") != null);
        lacks(Kind.IMPORT_CLASS, "import java.io.File\n\nval f = Fi|le(\"x\")\n");
        lacks(Kind.IMPORT_CLASS, "val f = Str|ing()\n");
        lacks(Kind.IMPORT_CLASS, "val f = Array|List<Int>()\n");
    }

    @Test
    public void theProjectsClassesAndFunctions() throws Exception {
        project("data/User.kt", "package data\n\nclass User\nfun loadUser(id: Int): User = User()\nval guest = User()\n"
                + "fun User.greet() {}\n");
        assertEquals("package app\n\nimport data.User\n\nfun f(u: User) {}\n",
                apply("package app\n\nfun f(u: Us|er) {}\n", Kind.IMPORT_CLASS, "data.User"));
        assertEquals("package app\n\nimport data.loadUser\n\nval u = loadUser(1)\n",
                apply("package app\n\nval u = load|User(1)\n", Kind.IMPORT_CLASS, "data.loadUser"));
        apply("package app\n\nval u = gue|st\n", Kind.IMPORT_CLASS, "data.guest");
        apply("package app\n\nimport data.User\n\nfun f(u: User) { u.gre|et() }\n", Kind.IMPORT_CLASS, "data.greet");
        lacks(Kind.IMPORT_CLASS, "package app\n\nimport data.*\n\nval u = load|User(1)\n");
        lacks(Kind.CREATE_FUNCTION, "package app\n\nval u = load|User(1)\n");
    }

    @Test
    public void aLibrarysFunctions() throws Exception {
        coroutines();
        apply("fun main() = run|Blocking { }\n", Kind.IMPORT_CLASS, "kotlinx.coroutines.runBlocking");
        apply("import kotlinx.coroutines.runBlocking\n\nfun main() = runBlocking {\n    lau|nch { }\n}\n",
                Kind.IMPORT_CLASS, "kotlinx.coroutines.launch");
        apply("import kotlinx.coroutines.flow.Flow\n\nfun f(x: Flow<Int>) {\n    x.onE|ach { }\n}\n",
                Kind.IMPORT_CLASS, "kotlinx.coroutines.flow.onEach");
        lacks(Kind.IMPORT_CLASS, "import kotlinx.coroutines.*\n\nfun main() = run|Blocking { }\n");
    }

    // ── Creating ────────────────────────────────────────────────────────────

    @Test
    public void aFunctionInTheClass() {
        assertEquals("class A {\n    fun f(name: String) {\n        send(name, 3)\n    }\n\n"
                        + "    private fun send(name: String, i: Int) {\n        TODO(\"Not yet implemented\")\n    }\n}\n",
                apply("class A {\n    fun f(name: String) {\n        se|nd(name, 3)\n    }\n}\n",
                        Kind.CREATE_FUNCTION, "send"));
        assertTrue(apply("class A {\n    fun f(): String {\n        return ma|ke()\n    }\n}\n",
                Kind.CREATE_FUNCTION, "make").contains("private fun make(): String {"));
        assertTrue(apply("class A {\n    fun f() {\n        if (rea|dy()) { }\n    }\n}\n",
                Kind.CREATE_FUNCTION, "ready").contains("private fun ready(): Boolean {"));
    }

    @Test
    public void aTopLevelFunction() {
        assertEquals("fun main() {\n    start()\n}\n\nprivate fun start() {\n    TODO(\"Not yet implemented\")\n}\n",
                apply("fun main() {\n    sta|rt()\n}\n", Kind.CREATE_FUNCTION, "start"));
    }

    @Test
    public void aProperty() {
        assertEquals("class A {\n    private var count: Int = 0\n    fun f() {\n        count = 5\n    }\n}\n",
                apply("class A {\n    fun f() {\n        cou|nt = 5\n    }\n}\n", Kind.CREATE_PROPERTY, "count"));
        assertEquals("package a\n\nprivate val title: String = \"\"\n\nfun f(): String {\n    return title\n}\n",
                apply("package a\n\nfun f(): String {\n    return ti|tle\n}\n", Kind.CREATE_PROPERTY, "title"));
    }

    @Test
    public void aClassInAFileOfItsOwn() {
        Intention i = find("package a.b\n\nfun f(n: Int) {\n    val o = Ord|er(n, \"x\")\n}\n", Kind.CREATE_CLASS, "Order");
        assertEquals("Order.kt", i.newFileName);
        assertEquals("package a.b\n\nclass Order(val n: Int, val string: String)\n", i.newFileContent);
        assertEquals("interface Shown\n", find("class A : Sho|wn {\n}\n", Kind.CREATE_CLASS, "Shown").newFileContent);
        assertEquals("annotation class Fast\n", find("@Fa|st\nfun f() {}\n", Kind.CREATE_CLASS, "Fast").newFileContent);
    }

    @Test
    public void whatIsThereIsNotCreated() {
        for (String source : new String[] {
                "fun f() { prin|tln(1) }", "fun f() { build|Map<Int, Int> { } }", "fun f(a: Int) { println(|a) }",
                "fun f() { val |a = 1 }", "fun g(n: Int) {}\nfun f() { g(|n = 1) }", "fun f() { listOf(1).map { i|t } }",
                "fun f() { listOf(1).map { |x -> x } }", "import kotlin.math.*\nfun f() { sq|rt(2.0) }",
                "import kotlin.math.sqrt\nfun f() { sq|rt(2.0) }", "import some.lib.*\nfun f() { un|known() }",
                "class A { val a = 1\n fun f() { println(|a) } }", "fun <Item> f(x: It|em) {}",
                "fun f() { 1.un|known() }", "fun f() { ja|va.io.File(\"\") }", "fun f() { throw Illegal|StateException() }",
                "enum class E { ON|E }", "class A(pri|vate val x: Int)", "// un|known()", "fun f() { \"un|known()\" }",
                "fun f(a: Int) = a sh|l 2", "typealias N|m = Int", "val x: Int by la|zy { 1 }"}) {
            for (Intention i : at(source)) {
                assertFalse(i.kind + " " + i.subject + " offered for " + source, Arrays.asList(Kind.CREATE_FUNCTION,
                        Kind.CREATE_PROPERTY, Kind.CREATE_CLASS, Kind.IMPORT_CLASS).contains(i.kind));
            }
        }
    }

    // ── when, supertypes, try ───────────────────────────────────────────────

    @Test
    public void theRemainingBranches() {
        assertEquals("enum class C { A, B, D }\nfun f(c: C) = when (c) {\n    C.A -> 1\n    C.B -> TODO()\n    C.D -> TODO()\n}\n",
                apply("enum class C { A, B, D }\nfun f(c: C) = wh|en (c) {\n    C.A -> 1\n}\n",
                        Kind.ADD_WHEN_BRANCHES, "2"));
        assertEquals("fun f(b: Boolean) {\n    when (b) {\n        true -> TODO()\n        false -> TODO()\n    }\n}\n",
                apply("fun f(b: Boolean) {\n    when (b) {|}\n}\n", Kind.ADD_WHEN_BRANCHES, "2"));
        lacks(Kind.ADD_WHEN_BRANCHES, "fun f(b: Boolean) {\n    wh|en (b) { true -> 1\n else -> 2 }\n}\n");
        lacks(Kind.ADD_WHEN_BRANCHES, "fun f(b: Int) {\n    wh|en (b) { }\n}\n");
    }

    @Test
    public void theMembersOfAnInterface() {
        String types = "interface Shape {\n    val name: String\n    fun area(scale: Double): Double\n    fun draw()\n"
                + "    fun describe() = name\n}\n";
        assertEquals(types + "class Dot : Shape {\n    override val name: String\n"
                        + "        get() = TODO(\"Not yet implemented\")\n\n"
                        + "    override fun area(scale: Double): Double {\n        TODO(\"Not yet implemented\")\n    }\n\n"
                        + "    override fun draw() {\n        TODO(\"Not yet implemented\")\n    }\n}\n",
                apply(types + "class D|ot : Shape\n", Kind.IMPLEMENT_MEMBERS, "3"));
        assertTrue(apply(types + "class Dot(override val name: String) : Shape {\n    override fun draw() {}|\n}\n",
                Kind.IMPLEMENT_MEMBERS, "1").endsWith("    override fun draw() {}\n\n"
                + "    override fun area(scale: Double): Double {\n        TODO(\"Not yet implemented\")\n    }\n}\n"));
        lacks(Kind.IMPLEMENT_MEMBERS, types + "abstract class D|ot : Shape\n");
        lacks(Kind.IMPLEMENT_MEMBERS, types + "class D|ot(s: Shape) : Shape by s\n");
        lacks(Kind.IMPLEMENT_MEMBERS, "class D|ot : Unheard\n");
        apply("class T|ask : Runnable\n", Kind.IMPLEMENT_MEMBERS, "1");
        lacks(Kind.IMPLEMENT_MEMBERS, "class T|ask : Runnable { override fun run() {} }\n");
    }

    @Test
    public void aStatementInATry() {
        assertEquals("fun f() {\n    try {\n        run {\n            go()\n        }\n    } catch (e: Exception) {\n"
                        + "        e.printStackTrace()\n    }\n    end()\n}\n",
                apply("fun f() {\n    r|un {\n        go()\n    }\n    end()\n}\n", Kind.SURROUND_TRY_CATCH, null));
        assertEquals("fun f() {\n    val x = try {\n        read()\n    } catch (e: Exception) {\n        TODO()\n    }\n}\n",
                apply("fun f() {\n    val x = re|ad()\n}\n", Kind.SURROUND_TRY_CATCH, null));
        assertEquals("fun f() {\n    try {\n        a()\n        b()\n    } catch (e: Exception) {\n        e.printStackTrace()\n    }\n}\n",
                apply("fun f() {\n|    a()\n    b()\n|}\n", Kind.SURROUND_TRY_CATCH, null));
        lacks(Kind.SURROUND_TRY_CATCH, "class A {\n    val x| = 1\n}\n");
        lacks(Kind.SURROUND_TRY_CATCH, "fun f() {\n|\n}\n");
        lacks(Kind.SURROUND_TRY_CATCH, "import a.b|\n");
    }
}
