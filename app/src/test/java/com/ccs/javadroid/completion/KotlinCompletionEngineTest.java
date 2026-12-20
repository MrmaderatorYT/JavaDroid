package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What is suggested in Kotlin code at a caret, and in what order.
 *
 * <p>Each case is a piece of source with {@code |} where the caret is. Java
 * classes are read from the JVM running the test, which stands in for the
 * device's own.</p>
 */
public class KotlinCompletionEngineTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private static final String HEAD =
            "package demo\n"
            + "\n"
            + "import java.io.File\n"
            + "\n"
            + "data class User(val name: String, val age: Int) {\n"
            + "    fun greet(other: User): String = \"hi\"\n"
            + "}\n"
            + "\n"
            + "class App(private val title: String) : Base() {\n"
            + "    private var count = 0\n"
            + "    val users = mutableListOf<User>()\n"
            + "    fun load(path: String): List<User> = emptyList()\n";
    private static final String TAIL =
            "\n    }\n}\n"
            + "\n"
            + "open class Base {\n"
            + "    protected val baseValue: Int = 1\n"
            + "    private val hidden: Int = 2\n"
            + "    open fun describe(level: Int): String = \"\"\n"
            + "    fun baseMethod() {}\n"
            + "}\n"
            + "\n"
            + "fun topHelper(x: Int): Int = x\n";
    private static final String METHOD = HEAD
            + "    fun run(arg: String, table: Map<String, List<Int>>) {\n"
            + "        val builder = StringBuilder()\n"
            + "        var index = 0\n"
            + "        ";

    private static JavaCompletionEngine.Result at(String marked) {
        return at(marked, null);
    }

    private static JavaCompletionEngine.Result at(String marked, File projectRoot) {
        int caret = marked.indexOf('|');
        assertTrue("the source needs a | for the caret", caret >= 0);
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return KotlinCompletionEngine.complete(text, caret, projectRoot, null,
                Collections.<JarIndex>emptyList(), false, null);
    }

    private static JavaCompletionEngine.Result inMethod(String statement) {
        return at(METHOD + statement + TAIL);
    }

    private static JavaCompletionEngine.Result inClass(String member) {
        return at(HEAD + "    " + member + "\n    fun x() {" + TAIL);
    }

    private static List<String> names(JavaCompletionEngine.Result result) {
        List<String> out = new ArrayList<>();
        for (Candidate c : result.items) out.add(c.name);
        return out;
    }

    private static Candidate find(JavaCompletionEngine.Result result, String name) {
        for (Candidate c : result.items) {
            if (c.name.equals(name)) return c;
        }
        return null;
    }

    private static Candidate find(JavaCompletionEngine.Result result, String name, Candidate.Kind kind) {
        for (Candidate c : result.items) {
            if (c.name.equals(name) && c.kind == kind) return c;
        }
        return null;
    }

    private static void assertHas(JavaCompletionEngine.Result result, String... wanted) {
        List<String> names = names(result);
        for (String w : wanted) assertTrue(w + " missing from " + names, names.contains(w));
    }

    private static void assertLacks(JavaCompletionEngine.Result result, String... unwanted) {
        List<String> names = names(result);
        for (String w : unwanted) assertFalse(w + " should not be in " + names, names.contains(w));
    }

    private static int indexOf(JavaCompletionEngine.Result result, String name) {
        return names(result).indexOf(name);
    }

    private static void assertBefore(JavaCompletionEngine.Result result, String first, String second) {
        int a = indexOf(result, first);
        int b = indexOf(result, second);
        assertTrue(first + " missing from " + names(result), a >= 0);
        assertTrue(second + " missing from " + names(result), b >= 0);
        assertTrue(first + " should come before " + second + " in " + names(result), a < b);
    }

    // ── Names in code ───────────────────────────────────────────────────────

    @Test
    public void localsAndParametersComeFirst() {
        JavaCompletionEngine.Result r = inMethod("ind|");
        assertEquals("index", r.items.get(0).name);
        assertEquals(Candidate.Kind.LOCAL, r.items.get(0).kind);
        assertEquals("Int", r.items.get(0).typeText);
        assertTrue(r.focused);
    }

    @Test
    public void parameterHasItsDeclaredType() {
        Candidate c = find(inMethod("ar|"), "arg");
        assertNotNull(c);
        assertEquals(Candidate.Kind.PARAMETER, c.kind);
        assertEquals("String", c.typeText);
    }

    @Test
    public void inferredLocalTypeIsShown() {
        Candidate c = find(inMethod("bui|"), "builder");
        assertNotNull(c);
        assertEquals("StringBuilder", c.typeText);
    }

    @Test
    public void classMembersAreInScope() {
        JavaCompletionEngine.Result r = inMethod("co|");
        assertHas(r, "count");
        Candidate users = find(inMethod("us|"), "users");
        assertNotNull(users);
        assertEquals(Candidate.Kind.PROPERTY, users.kind);
        assertEquals("MutableList<User>", users.typeText);
    }

    @Test
    public void constructorPropertyIsAMember() {
        assertHas(inMethod("tit|"), "title");
    }

    @Test
    public void inheritedMembersButNotPrivateOnes() {
        JavaCompletionEngine.Result r = inMethod("ba|");
        assertHas(r, "baseValue", "baseMethod");
        assertLacks(inMethod("hidd|"), "hidden");
    }

    @Test
    public void methodCallsAreMarked() {
        Candidate c = find(inMethod("loa|"), "load");
        assertNotNull(c);
        assertTrue(c.call);
        assertTrue(c.hasParameters);
        assertEquals("(path: String)", c.tail);
        assertEquals("List<User>", c.typeText);
    }

    @Test
    public void topLevelFunctionsOfTheFile() {
        Candidate c = find(inMethod("topH|"), "topHelper");
        assertNotNull(c);
        assertEquals(Candidate.Kind.FUNCTION, c.kind);
    }

    @Test
    public void standardLibraryFunctions() {
        assertHas(inMethod("prin|"), "println");
        assertHas(inMethod("listO|"), "listOf");
        assertHas(inMethod("mutableL|"), "mutableListOf");
    }

    @Test
    public void camelHumpsMatch() {
        assertHas(inMethod("mLO|"), "mutableListOf");
    }

    @Test
    public void lambdaParameterIt() {
        JavaCompletionEngine.Result r = inMethod("users.forEach { i| }");
        Candidate it = find(r, "it");
        assertNotNull(it);
        assertEquals("User", it.typeText);
    }

    @Test
    public void namedLambdaParameter() {
        Candidate c = find(inMethod("users.map { u -> u| }"), "u");
        assertNotNull(c);
        assertEquals("User", c.typeText);
    }

    @Test
    public void localNotVisibleAfterItsBlockCloses() {
        JavaCompletionEngine.Result r = inMethod("if (true) { val inner = 1 }\n        inn|");
        assertNull(find(r, "inner", Candidate.Kind.LOCAL));
    }

    @Test
    public void keywordsAtStatementStart() {
        assertHas(inMethod("wh|"), "when", "while");
        assertHas(inMethod("va|"), "val", "var");
        assertHas(inMethod("ret|"), "return");
    }

    @Test
    public void ifKeywordPutsCaretInParentheses() {
        Candidate c = find(inMethod("if|"), "if", Candidate.Kind.KEYWORD);
        assertNotNull(c);
        assertEquals("if ()", c.insertText);
        assertEquals(1, c.caretBack);
    }

    @Test
    public void statementTemplates() {
        Candidate c = find(inMethod("sou|"), "sout", Candidate.Kind.TEMPLATE);
        assertNotNull(c);
        assertNotNull(c.snippet);
        assertTrue(c.snippet.startsWith("println("));
    }

    @Test
    public void typesInCode() {
        assertHas(inMethod("Use|"), "User");
        assertHas(inMethod("Stri|"), "String", "StringBuilder");
    }

    @Test
    public void builtinTypesAreNotJavaOnes() {
        JavaCompletionEngine.Result r = inMethod("Integ|");
        for (Candidate c : r.items) {
            assertFalse("java.lang.Integer is Int in Kotlin: " + names(r),
                    c.name.equals("Integer") && "java.lang".equals(c.typeText));
        }
    }

    @Test
    public void unimportedJavaClassCarriesKotlinImport() {
        Candidate c = find(inMethod("LocalDa|"), "LocalDate");
        assertNotNull(c);
        assertEquals("java.time.LocalDate", c.importName);
        assertEquals(Candidate.ImportStyle.KOTLIN, c.importStyle);
    }

    @Test
    public void importedClassNeedsNoImport() {
        Candidate c = find(inMethod("Fil|"), "File");
        assertNotNull(c);
        assertNull(c.importName);
    }

    @Test
    public void elseAfterIfBlock() {
        JavaCompletionEngine.Result r = inMethod("if (index > 0) {\n        } el|");
        assertEquals("else", r.items.get(0).name);
    }

    @Test
    public void elseBranchOfWhen() {
        JavaCompletionEngine.Result r = inMethod("when (index) {\n            1 -> {}\n            el|");
        Candidate c = find(r, "else", Candidate.Kind.KEYWORD);
        assertNotNull(c);
        assertEquals("else -> ", c.insertText);
    }

    @Test
    public void catchAfterTry() {
        assertHas(inMethod("try {\n        } ca|"), "catch");
    }

    @Test
    public void infixAfterOperand() {
        JavaCompletionEngine.Result r = inMethod("for (i in 0 un|");
        assertHas(r, "until");
        Candidate until = find(r, "until");
        assertEquals("until ", until.insertText);
        assertLacks(r, "users");
    }

    @Test
    public void namedArguments() {
        JavaCompletionEngine.Result r = inMethod("User(na|");
        Candidate c = find(r, "name", Candidate.Kind.NAME);
        assertNotNull(names(r).toString(), c);
        assertEquals("name = ", c.insertText);
    }

    @Test
    public void wordsOfTheFileAsLastResort() {
        JavaCompletionEngine.Result r = inMethod("someUnknownThing.call()\n        someU|");
        Candidate c = find(r, "someUnknownThing");
        assertNotNull(c);
        assertEquals(Candidate.Kind.WORD, c.kind);
    }

    // ── After a dot ─────────────────────────────────────────────────────────

    @Test
    public void membersOfAKotlinClass() {
        JavaCompletionEngine.Result r = inMethod("val u = User(\"a\", 1)\n        u.|");
        assertHas(r, "name", "age", "greet", "copy");
        assertBefore(r, "name", "toString");
        assertLacks(r, "component1");
    }

    @Test
    public void membersOfAString() {
        JavaCompletionEngine.Result r = inMethod("arg.|");
        assertHas(r, "length", "substring", "trim", "isEmpty");
        Candidate length = find(r, "length");
        assertEquals(Candidate.Kind.PROPERTY, length.kind);
        assertFalse(length.call);
    }

    @Test
    public void collectionExtensionsAfterDot() {
        JavaCompletionEngine.Result r = inMethod("users.|");
        assertHas(r, "map", "filter", "first", "forEach", "size");
    }

    @Test
    public void lambdaOnlyFunctionInsertsBraces() {
        Candidate c = find(inMethod("users.forE|"), "forEach");
        assertNotNull(c);
        assertEquals("forEach { $0 }", c.snippet);
    }

    @Test
    public void typeFollowsTheChain() {
        JavaCompletionEngine.Result r = inMethod("users.first().|");
        assertHas(r, "name", "age", "greet");
    }

    @Test
    public void typeFollowsLambdaResult() {
        JavaCompletionEngine.Result r = inMethod("users.map { it.name }.first().|");
        assertHas(r, "length", "substring");
    }

    @Test
    public void safeCallOffersMembers() {
        JavaCompletionEngine.Result r = inMethod("val maybe: User? = null\n        maybe?.|");
        assertHas(r, "name", "age");
    }

    @Test
    public void scopeFunctionsAfterDot() {
        JavaCompletionEngine.Result r = inMethod("arg.|");
        assertHas(r, "let", "apply", "also", "run");
        assertBefore(r, "length", "let");
    }

    @Test
    public void javaMembersAndSyntheticProperties() {
        JavaCompletionEngine.Result r = inMethod("val f = File(\"x\")\n        f.|");
        assertHas(r, "name", "exists", "absolutePath", "isDirectory");
        // Kotlin writes file.name; the getter it stands for is not offered as well.
        assertLacks(r, "getName", "getAbsolutePath");
    }

    @Test
    public void privateMembersOfOtherClassesAreHidden() {
        JavaCompletionEngine.Result r = at("class Box { private val secret = 1; val open = 2 }\n"
                + "fun f(b: Box) {\n    b.|\n}\n");
        assertHas(r, "open");
        assertLacks(r, "secret");
    }

    @Test
    public void thisOffersOwnMembers() {
        JavaCompletionEngine.Result r = inMethod("this.|");
        assertHas(r, "count", "users", "load", "title");
    }

    @Test
    public void lambdaWithReceiver() {
        JavaCompletionEngine.Result r = inMethod("val s = buildString { app| }");
        assertHas(r, "append");
    }

    @Test
    public void applyLambdaHasTheReceiverAsThis() {
        JavaCompletionEngine.Result r = inMethod("builder.apply { app| }");
        Candidate c = find(r, "append");
        assertNotNull(names(r).toString(), c);
        assertEquals("StringBuilder", c.typeText);
    }

    @Test
    public void scopeFunctionShowsTheReceiverType() {
        Candidate c = find(inMethod("arg.appl|"), "apply");
        assertNotNull(c);
        assertEquals("(block: String.() -> Unit)", c.tail);
    }

    @Test
    public void variableIsNotInScopeInItsOwnInitializer() {
        JavaCompletionEngine.Result r = inMethod("val total = tota|");
        assertNull(find(r, "total", Candidate.Kind.LOCAL));
    }

    @Test
    public void variableOfThePreviousLineIsInScope() {
        JavaCompletionEngine.Result r = inMethod("val total = 1\n        tota|");
        assertEquals("total", r.items.get(0).name);
        assertEquals(Candidate.Kind.LOCAL, r.items.get(0).kind);
    }

    @Test
    public void typeAfterIs() {
        JavaCompletionEngine.Result r = inMethod("when (arg) {\n            is Str|");
        assertHas(r, "String");
    }

    @Test
    public void forLoopVariable() {
        Candidate c = find(inMethod("for (user in users) {\n            use|"), "user");
        assertNotNull(c);
        assertEquals("User", c.typeText);
    }

    @Test
    public void expressionBodyParameters() {
        JavaCompletionEngine.Result r = at("fun twice(value: Int) = val|\n");
        Candidate c = find(r, "value");
        assertNotNull(names(r).toString(), c);
        assertEquals(Candidate.Kind.PARAMETER, c.kind);
    }

    @Test
    public void extensionFunctionReceiverIsThis() {
        JavaCompletionEngine.Result r = at("fun String.shout(): String {\n    return upp|\n}\n");
        assertHas(r, "uppercase");
    }

    @Test
    public void enumEntriesAfterClassName() {
        JavaCompletionEngine.Result r = at("enum class Color { RED, GREEN }\n"
                + "fun f() {\n    Color.|\n}\n");
        assertHas(r, "RED", "GREEN", "values", "valueOf");
    }

    @Test
    public void companionMembersAfterClassName() {
        JavaCompletionEngine.Result r = at("class Repo { companion object { fun create(): Repo = Repo() } }\n"
                + "fun f() {\n    Repo.|\n}\n");
        assertHas(r, "create");
    }

    @Test
    public void javaStaticsAfterClassName() {
        JavaCompletionEngine.Result r = inMethod("Math.|");
        assertHas(r, "max", "abs", "PI");
    }

    @Test
    public void postfixTemplatesAfterDot() {
        JavaCompletionEngine.Result r = inMethod("users.fo|");
        Candidate c = find(r, "for", Candidate.Kind.POSTFIX);
        assertNotNull(names(r).toString(), c);
        assertTrue(c.replaceFrom >= 0);
        assertTrue(c.snippet.contains("in users"));
    }

    @Test
    public void packageAfterDot() {
        JavaCompletionEngine.Result r = inMethod("java.ut|");
        assertHas(r, "util");
    }

    @Test
    public void extensionDeclaredInTheFile() {
        JavaCompletionEngine.Result r = at("fun String.shout(): String = uppercase()\n"
                + "fun f(s: String) {\n    s.sh|\n}\n");
        assertHas(r, "shout");
    }

    // ── After :: ────────────────────────────────────────────────────────────

    @Test
    public void callableReferenceHasNoParentheses() {
        JavaCompletionEngine.Result r = inMethod("users.map(User::|)");
        Candidate c = find(r, "name");
        assertNotNull(names(r).toString(), c);
        assertFalse(c.call);
        assertHas(r, "class");
    }

    @Test
    public void bareCallableReference() {
        JavaCompletionEngine.Result r = inMethod("users.forEach(::prin|)");
        Candidate c = find(r, "println");
        assertNotNull(c);
        assertFalse(c.call);
        assertNull(c.snippet);
    }

    // ── Imports ─────────────────────────────────────────────────────────────

    @Test
    public void importOffersPackagesAndClasses() {
        JavaCompletionEngine.Result r = at("import java.ut|\n");
        assertHas(r, "util");
        Candidate util = find(r, "util");
        assertEquals("util.", util.insertText);
        assertTrue(util.reopen);

        JavaCompletionEngine.Result classes = at("import java.util.|\n");
        assertHas(classes, "ArrayList", "*");
        assertEquals("ArrayList", find(classes, "ArrayList").insertText);
    }

    @Test
    public void importOffersKotlinPackages() {
        assertHas(at("import kotlin.ma|\n"), "math");
    }

    // ── Types ───────────────────────────────────────────────────────────────

    @Test
    public void typeAfterColon() {
        JavaCompletionEngine.Result r = inMethod("val x: Str|");
        assertHas(r, "String");
        assertLacks(r, "builder");
    }

    @Test
    public void typeParametersInScope() {
        JavaCompletionEngine.Result r = at("fun <Elem> pick(items: List<Elem>): El| = items[0]\n");
        assertHas(r, "Elem");
    }

    @Test
    public void annotations() {
        JavaCompletionEngine.Result r = inClass("@JvmSt|");
        assertHas(r, "JvmStatic");
    }

    // ── Declarations ────────────────────────────────────────────────────────

    @Test
    public void topLevelKeywordsAndTemplates() {
        JavaCompletionEngine.Result r = at("package demo\n\nfu|");
        assertHas(r, "fun");
        assertNotNull(find(r, "fun", Candidate.Kind.TEMPLATE));
        assertHas(at("package demo\n\nma|"), "main");
    }

    @Test
    public void classBodyKeywords() {
        JavaCompletionEngine.Result r = inClass("ove|");
        assertHas(r, "override");
        assertHas(inClass("comp|"), "companion");
        assertHas(inClass("lat|"), "lateinit");
    }

    @Test
    public void overrideAfterModifier() {
        JavaCompletionEngine.Result r = inClass("override desc|");
        Candidate c = find(r, "describe", Candidate.Kind.OVERRIDE);
        assertNotNull(names(r).toString(), c);
        assertTrue(c.snippet, c.snippet.startsWith("fun describe(level: Int): String {"));
        assertTrue(c.snippet, c.snippet.contains("return super.describe(level)"));
    }

    @Test
    public void overrideAfterFun() {
        JavaCompletionEngine.Result r = inClass("override fun toStr|");
        Candidate c = find(r, "toString", Candidate.Kind.OVERRIDE);
        assertNotNull(names(r).toString(), c);
        assertTrue(c.snippet, c.snippet.startsWith("toString(): String {"));
        assertTrue(r.focused);
    }

    @Test
    public void abstractMembersAreImplementedWithTodo() {
        JavaCompletionEngine.Result r = at("interface Shape { fun area(): Double }\n"
                + "class Square : Shape {\n    override ar|\n}\n");
        Candidate c = find(r, "area", Candidate.Kind.OVERRIDE);
        assertNotNull(names(r).toString(), c);
        assertTrue(c.snippet, c.snippet.contains("TODO("));
    }

    // ── Where nothing is offered ────────────────────────────────────────────

    @Test
    public void nothingInComments() {
        assertTrue(inMethod("// us|").items.isEmpty());
        assertTrue(inMethod("/* us| */").items.isEmpty());
    }

    @Test
    public void nothingInStrings() {
        assertTrue(inMethod("val s = \"us|\"").items.isEmpty());
    }

    @Test
    public void completesInsideStringTemplates() {
        JavaCompletionEngine.Result r = inMethod("val s = \"count: ${ind|}\"");
        assertHas(r, "index");
        JavaCompletionEngine.Result member = inMethod("val s = \"${arg.len|}\"");
        assertHas(member, "length");
    }

    @Test
    public void notFocusedWhereANameIsMadeUp() {
        JavaCompletionEngine.Result r = inMethod("val us|");
        assertFalse(r.focused);
        assertNull(find(r, "users"));
    }

    @Test
    public void constructorParametersOfferValAndVar() {
        JavaCompletionEngine.Result r = at("class Point(v|)\n");
        assertHas(r, "val", "var");
        assertFalse(r.focused);
    }

    @Test
    public void noPopupWithoutPrefixInCode() {
        assertTrue(inMethod("|").items.isEmpty());
    }

    @Test
    public void prefixAndSuffixAreReported() {
        JavaCompletionEngine.Result r = inMethod("ind|ex");
        assertEquals("ind", r.prefix);
        assertEquals(2, r.suffixLength);
    }

    // ── The project ─────────────────────────────────────────────────────────

    @Test
    public void projectTopLevelFunctionFromAnotherPackageIsImported() throws Exception {
        File root = temp.newFolder("proj");
        File dir = new File(root, "src/main/kotlin/demo/util");
        assertTrue(dir.mkdirs());
        Files.write(new File(dir, "Strings.kt").toPath(),
                ("package demo.util\n\nfun slugify(text: String): String = text\n"
                        + "class Formatter { fun format(): String = \"\" }\n")
                        .getBytes(StandardCharsets.UTF_8));
        JavaCompletionEngine.Result r = at("package demo\n\nfun f() {\n    slug|\n}\n", root);
        Candidate c = find(r, "slugify");
        assertNotNull(names(r).toString(), c);
        assertEquals("demo.util.slugify", c.importName);
        assertEquals(Candidate.ImportStyle.KOTLIN, c.importStyle);

        Candidate type = find(at("package demo\n\nfun f() {\n    Formatt|\n}\n", root), "Formatter");
        assertNotNull(type);
        assertEquals("demo.util.Formatter", type.importName);

        JavaCompletionEngine.Result members = at("package demo\n\nimport demo.util.Formatter\n\n"
                + "fun f() {\n    Formatter().|\n}\n", root);
        assertHas(members, "format");
    }

    @Test
    public void usageStatsRaiseAPickedSuggestion() {
        UsageStats stats = new UsageStats(null);
        UsageStats.install(stats);
        try {
            JavaCompletionEngine.Result before = inMethod("users.fi|");
            Candidate pick = null;
            for (Candidate c : before.items) {
                if (c.name.equals("firstOrNull") && c.tail.isEmpty() == false) pick = c;
            }
            if (pick == null) pick = find(before, "firstOrNull");
            assertNotNull(names(before).toString(), pick);
            int was = indexOf(before, "firstOrNull");
            for (int i = 0; i < 5; i++) stats.record(KotlinCompletionEngine.LANGUAGE, pick);
            JavaCompletionEngine.Result after = inMethod("users.fi|");
            assertTrue(indexOf(after, "firstOrNull") < was || was == 0);
        } finally {
            UsageStats.install(null);
        }
    }
}
