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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Kotlin completion beyond the basics: names for what is being declared,
 * ranking by the expected type, constructor calls, the Kotlin view of Java
 * collections, and classes that come from a jar.
 */
public class KotlinCompletionRankingTest {

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static final String DECLS =
            "package demo\n\n"
            + "data class User(val name: String, val age: Int)\n"
            + "fun loadUsers(): List<User> = emptyList()\n"
            + "fun getUser(): User = User(\"a\", 1)\n"
            + "fun takesInt(x: Int) {}\n"
            + "fun takesRunnable(task: Runnable) {}\n"
            + "class Point(val x: Int, val y: Int)\n"
            + "class Empty\n"
            + "interface Shape\n"
            + "object Registry\n"
            + "abstract class Animal\n"
            + "class Repo { companion object { fun create() = Repo() } }\n"
            + "class Holder { var count: Int = 0 }\n";

    static JavaCompletionEngine.Result at(String marked, List<JarIndex> jars, ClassLoader loader) {
        int caret = marked.indexOf('|');
        assertTrue("the source needs a | for the caret", caret >= 0);
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return KotlinCompletionEngine.complete(text, caret, null, null, jars, false, loader);
    }

    private static JavaCompletionEngine.Result at(String marked) {
        return at(marked, Collections.<JarIndex>emptyList(), null);
    }

    /** In a function body, after the declarations above. */
    private static JavaCompletionEngine.Result inBody(String code) {
        return at(DECLS + "fun main() {\n"
                + "    val itemName = \"x\"\n"
                + "    val itemSize = 1\n"
                + "    val users = loadUsers()\n"
                + "    " + code + "\n}\n");
    }

    static List<String> names(JavaCompletionEngine.Result result) {
        List<String> out = new ArrayList<>();
        for (Candidate c : result.items) out.add(c.name);
        return out;
    }

    static Candidate find(JavaCompletionEngine.Result result, String name) {
        for (Candidate c : result.items) if (c.name.equals(name)) return c;
        return null;
    }

    private static void assertBefore(JavaCompletionEngine.Result r, String first, String second) {
        int a = names(r).indexOf(first);
        int b = names(r).indexOf(second);
        assertTrue(first + " missing from " + names(r), a >= 0);
        assertTrue(second + " missing from " + names(r), b >= 0);
        assertTrue(first + " should come before " + second + " in " + names(r), a < b);
    }

    private static String accept(JavaCompletionEngine.Result r, String name, String marked) {
        Candidate c = find(r, name);
        assertNotNull(name + " missing from " + names(r), c);
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        Insertion edit = Insertion.plan(text, c, caret, r.prefix.length(), false);
        assertNull(edit.snippet);
        String after = edit.applyTo(text);
        return after.substring(0, edit.caret) + "|" + after.substring(edit.caret);
    }

    // ── Names ───────────────────────────────────────────────────────────────

    @Test
    public void nameFromTheDeclaredType() {
        JavaCompletionEngine.Result r = at("import java.io.File\nfun f() {\n    val |: File\n}\n");
        assertEquals("file", r.items.get(0).name);
        assertEquals(Candidate.Kind.NAME, r.items.get(0).kind);
        assertFalse(r.focused);
    }

    @Test
    public void nameOfAListIsThePluralOfItsElement() {
        JavaCompletionEngine.Result r = at(DECLS + "fun f() {\n    val |: List<User> = loadUsers()\n}\n");
        assertEquals("users", r.items.get(0).name);
    }

    @Test
    public void nameMatchesWhatIsTyped() {
        JavaCompletionEngine.Result r = at(DECLS + "fun f() {\n    val us|: User\n}\n");
        assertEquals("user", r.items.get(0).name);
        assertEquals("us", r.prefix);
    }

    @Test
    public void nameFromTheInitializer() {
        JavaCompletionEngine.Result r = at(DECLS + "fun f() {\n    val | = loadUsers()\n}\n");
        assertEquals("users", r.items.get(0).name);
        JavaCompletionEngine.Result getter = at(DECLS + "fun f() {\n    val | = getUser()\n}\n");
        assertEquals("user", getter.items.get(0).name);
    }

    @Test
    public void loopVariableIsTheSingular() {
        JavaCompletionEngine.Result r = inBody("for (| in users) {}");
        assertEquals("user", r.items.get(0).name);
        assertFalse(r.focused);
    }

    @Test
    public void parameterNameFromItsType() {
        JavaCompletionEngine.Result r = at("import java.io.File\nfun copy(|: File) {}\n");
        assertEquals("file", r.items.get(0).name);
    }

    @Test
    public void constructorPropertyNameFromItsType() {
        JavaCompletionEngine.Result r = at(DECLS + "class Team(val |: List<User>)\n");
        assertEquals("users", r.items.get(0).name);
    }

    @Test
    public void nothingWhileTheNameIsStillBeingTyped() {
        JavaCompletionEngine.Result r = at("fun f() {\n    val |\n}\n");
        assertTrue(names(r).toString(), r.items.isEmpty());
        assertTrue(at("class Point(|\n").items.isEmpty());
    }

    @Test
    public void namesInUseAreNotSuggested() {
        JavaCompletionEngine.Result r = at("import java.io.File\nfun f(file: File) {\n    val |: File\n}\n");
        assertNull(find(r, "file"));
    }

    // ── Expected type ───────────────────────────────────────────────────────

    @Test
    public void declaredTypeOfTheVariableComesFirst() {
        assertBefore(inBody("val n: Int = item|"), "itemSize", "itemName");
        assertBefore(inBody("val n: String = item|"), "itemName", "itemSize");
    }

    @Test
    public void argumentOfAKnownFunction() {
        assertBefore(inBody("takesInt(item|)"), "itemSize", "itemName");
    }

    @Test
    public void namedArgumentOfAConstructor() {
        assertBefore(inBody("User(name = \"a\", age = item|)"), "itemSize", "itemName");
    }

    @Test
    public void returnOfADeclaredFunction() {
        JavaCompletionEngine.Result r = at("fun f(): Int {\n    val itemName = \"\"\n    val itemSize = 2\n"
                + "    return item|\n}\n");
        assertBefore(r, "itemSize", "itemName");
    }

    @Test
    public void assignmentToATypedProperty() {
        assertBefore(inBody("val h = Holder()\n    h.count = item|"), "itemSize", "itemName");
    }

    @Test
    public void conditionWantsABoolean() {
        JavaCompletionEngine.Result r = inBody("if (t|");
        assertEquals("true", r.items.get(0).name);
    }

    @Test
    public void subtypeOfTheExpectedTypeRanksHigher() {
        JavaCompletionEngine.Result r = inBody("val itemsAll = \"\"\n    val itemsList = mutableListOf<String>()\n"
                + "    val l: List<String> = items|");
        assertBefore(r, "itemsList", "itemsAll");
    }

    @Test
    public void javaSubtypeOfTheExpectedType() {
        JavaCompletionEngine.Result r = inBody("val aText = \"\"\n    val aThread = Thread()\n"
                + "    takesRunnable(a|)");
        assertBefore(r, "aThread", "aText");
    }

    @Test
    public void constructorOfTheExpectedTypeRanksFirst() {
        JavaCompletionEngine.Result r = inBody("val b: StringBuilder = Str|");
        assertEquals("StringBuilder", r.items.get(0).name);
    }

    // ── Constructor calls ───────────────────────────────────────────────────

    @Test
    public void classInAnExpressionIsAConstructorCall() {
        Candidate point = find(inBody("val p = Poin|"), "Point");
        assertNotNull(point);
        assertTrue(point.call);
        assertTrue(point.hasParameters);
        Candidate empty = find(inBody("val e = Empt|"), "Empty");
        assertTrue(empty.call);
        assertFalse(empty.hasParameters);
    }

    @Test
    public void constructorCallIsInsertedWithTheCaretInside() {
        String marked = DECLS + "fun f() {\n    val sb = StringBui|\n}\n";
        String after = accept(at(marked), "StringBuilder", marked);
        assertTrue(after, after.contains("val sb = StringBuilder(|)"));
        String empty = DECLS + "fun f() {\n    val e = Empt|\n}\n";
        assertTrue(accept(at(empty), "Empty", empty).contains("val e = Empty()|"));
    }

    @Test
    public void whatCannotBeConstructedStaysBare() {
        assertFalse(find(inBody("Shap|"), "Shape").call);
        assertFalse(find(inBody("Registr|"), "Registry").call);
        assertFalse(find(inBody("Anima|"), "Animal").call);
        // A companion object makes Repo.create() the likelier next step.
        assertFalse(find(inBody("Rep|"), "Repo").call);
        // Math's only constructor is private: Math.max must stay one keystroke away.
        assertFalse(find(inBody("Mat|"), "Math").call);
        assertFalse(find(inBody("Strin|"), "String").call);
    }

    @Test
    public void typePositionsAreNeverCalls() {
        assertFalse(find(inBody("val p: Poin|"), "Point").call);
        assertFalse(find(at(DECLS + "import java.lang.StringBui|\n"), "StringBuilder").call);
        Candidate ref = find(inBody("val f = ::Poin|"), "Point");
        if (ref != null) assertFalse(ref.call);
    }

    @Test
    public void staticAccessAfterTheClassNameStillWorks() {
        JavaCompletionEngine.Result r = inBody("Math.ma|");
        assertNotNull(find(r, "max"));
        assertNotNull(find(inBody("Repo.cr|"), "create"));
    }

    // ── Java collections seen from Kotlin ───────────────────────────────────

    @Test
    public void kotlinViewOfAJavaListComesFirst() {
        JavaCompletionEngine.Result r = at("fun f() {\n    val list = ArrayList<String>()\n    list.|\n}\n");
        List<String> names = names(r);
        assertTrue(names.toString(), names.indexOf("size") >= 0 && names.indexOf("size") < 5);
        // Java's own API, which Kotlin's stands in for, comes after it, if the list reaches it at all.
        for (String kotlin : new String[] {"size", "first", "map", "isEmpty", "forEach"}) {
            int at = names.indexOf(kotlin);
            assertTrue(kotlin + " missing from " + names, at >= 0);
            for (String java : new String[] {"ensureCapacity", "trimToSize"}) {
                int javaAt = names.indexOf(java);
                assertTrue(kotlin + " should come before " + java + " in " + names, javaAt < 0 || at < javaAt);
            }
        }
        Candidate size = find(r, "size");
        assertEquals(Candidate.Kind.PROPERTY, size.kind);
    }

    @Test
    public void javaGettersAreShownAsProperties() {
        JavaCompletionEngine.Result r = at("fun f() {\n    val t = Thread()\n    t.|\n}\n");
        assertNotNull(find(r, "name"));
        assertNull(find(r, "getName"));
        assertBefore(r, "name", "join");
    }

    // ── Classes from a jar ──────────────────────────────────────────────────

    private static JarIndex junit() throws Exception {
        File jar = new File(Test.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        assertTrue("expected JUnit to come from a jar, got " + jar, jar.isFile());
        JarIndex index = JarIndex.of(jar, false);
        assertNotNull(index);
        return index;
    }

    private static JavaCompletionEngine.Result withJar(String marked) throws Exception {
        return at(marked, Collections.singletonList(junit()), KotlinCompletionRankingTest.class.getClassLoader());
    }

    @Test
    public void classFromAJarCarriesItsImport() throws Exception {
        JavaCompletionEngine.Result r = withJar("package demo\n\nfun f() {\n    val t = TemporaryFol|\n}\n");
        Candidate c = find(r, "TemporaryFolder");
        assertNotNull(names(r).toString(), c);
        assertEquals("org.junit.rules.TemporaryFolder", c.importName);
        assertEquals(Candidate.ImportStyle.KOTLIN, c.importStyle);
        assertEquals(Candidate.Kind.CLASS, c.kind);
        assertTrue("TemporaryFolder has constructors", c.call);
    }

    @Test
    public void jarClassKindIsReadForTheList() throws Exception {
        Candidate rule = find(withJar("package demo\n\nfun f() {\n    TestRu|\n}\n"), "TestRule");
        assertNotNull(rule);
        assertEquals(Candidate.Kind.INTERFACE, rule.kind);
        assertFalse(rule.call);
    }

    @Test
    public void annotationPlaceKeepsOnlyJarAnnotations() throws Exception {
        JavaCompletionEngine.Result r = withJar("package demo\n\nclass T {\n    @Tes|\n    fun t() {}\n}\n");
        Candidate test = find(r, "Test");
        assertNotNull(names(r).toString(), test);
        assertEquals(Candidate.Kind.ANNOTATION, test.kind);
        assertNull(find(r, "TestRule"));
        assertNull(find(r, "TestCase"));
    }

    @Test
    public void nonPublicJarClassesAreLeftOut() throws Exception {
        JarIndex jar = junit();
        JarIndex.Entry hidden = null;
        for (JarIndex.Entry e : jar.entries()) {
            if (e.nested || e.simpleName.length() < 4) continue;
            if (!ClassFileReader.isPublicAccess(jar.access(e))) {
                hidden = e;
                break;
            }
        }
        assertNotNull("expected a package-private class in JUnit's jar", hidden);
        JavaCompletionEngine.Result r = withJar("package demo\n\nfun f() {\n    " + hidden.simpleName + "|\n}\n");
        for (Candidate c : r.items) {
            assertFalse(hidden.qualifiedName + " is not public: " + names(r),
                    hidden.qualifiedName.equals(c.importName));
        }
    }

    @Test
    public void membersOfAJarClass() throws Exception {
        JavaCompletionEngine.Result r = withJar("package demo\n\nimport org.junit.rules.TemporaryFolder\n\n"
                + "fun f(t: TemporaryFolder) {\n    t.newF|\n}\n");
        assertNotNull(names(r).toString(), find(r, "newFolder"));
        assertNotNull(find(r, "newFile"));
    }

    @Test
    public void importOfAJarPackage() throws Exception {
        JavaCompletionEngine.Result r = withJar("import org.junit.ru|\n");
        assertNotNull(names(r).toString(), find(r, "rules"));
        JavaCompletionEngine.Result classes = withJar("import org.junit.rules.|\n");
        assertNotNull(find(classes, "TemporaryFolder"));
        assertFalse(find(classes, "TemporaryFolder").call);
    }

    // ── The file's name ─────────────────────────────────────────────────────

    private static JavaCompletionEngine.Result inFile(String fileName, String marked) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return KotlinCompletionEngine.complete(text, caret, fileName, null, null,
                Collections.<JarIndex>emptyList(), false, null);
    }

    @Test
    public void classIsNamedAfterItsFile() {
        for (String head : new String[] {"class", "interface", "object", "enum class", "data class",
                "sealed class", "abstract class"}) {
            JavaCompletionEngine.Result r = inFile("src/main/kotlin/demo/UserRepository.kt",
                    "package demo\n\n" + head + " |\n");
            assertEquals(head, "UserRepository", r.items.isEmpty() ? null : r.items.get(0).name);
            assertEquals(Candidate.Kind.NAME, r.items.get(0).kind);
        }
        JavaCompletionEngine.Result typed = inFile("UserRepository.kt", "class UserR|\n");
        assertEquals("UserRepository", typed.items.get(0).name);
    }

    @Test
    public void fileNameIsNotOfferedTwice() {
        JavaCompletionEngine.Result r = inFile("UserRepository.kt",
                "class UserRepository\n\nclass |\n");
        assertNull(find(r, "UserRepository"));
        // Nested types, scripts and names that are no identifiers get nothing from the file.
        assertNull(find(inFile("UserRepository.kt", "class Outer {\n    class |\n}\n"), "UserRepository"));
        assertTrue(inFile("build.gradle.kts", "class |\n").items.isEmpty());
        assertTrue(inFile("my-file.kt", "class |\n").items.isEmpty());
        // The old signature knows no file name.
        assertTrue(at("class |\n").items.isEmpty());
    }

    // ── Type arguments ──────────────────────────────────────────────────────

    @Test
    public void typeArgumentsMustAgree() {
        JavaCompletionEngine.Result r = inBody("val itemsA = listOf(1)\n    val itemsB = listOf(\"a\")\n"
                + "    val l: List<String> = items|");
        assertBefore(r, "itemsB", "itemsA");
        Candidate ints = find(r, "itemsA");
        Candidate strings = find(r, "itemsB");
        assertTrue(strings.bonus - ints.bonus >= 100);
    }

    @Test
    public void exactBeatsCompatibleBeatsRaw() {
        JavaCompletionEngine.Result r = inBody(
                "val valA = mutableListOf<String>()\n"     // a subtype with the same argument
                + "    val valB = listOf<String>()\n"     // the very type
                + "    val valC = mutableListOf<Int>()\n" // a subtype with another argument
                + "    val valD = \"\"\n"
                + "    val l: List<String> = val|");
        assertBefore(r, "valB", "valA");
        assertBefore(r, "valA", "valC");
        assertBefore(r, "valA", "valD");
        assertEquals(find(r, "valC").bonus, find(r, "valD").bonus);
    }

    @Test
    public void starProjectionsAreLenient() {
        JavaCompletionEngine.Result r = inBody("val valA = listOf(1)\n    val valB = \"\"\n"
                + "    val l: List<*> = val|");
        assertBefore(r, "valA", "valB");
    }

    // ── Expected types in more places ───────────────────────────────────────

    @Test
    public void whenBranchHasTheTypeOfTheWhen() {
        assertBefore(inBody("val n: Int = when (itemName) {\n        \"a\" -> item|"), "itemSize", "itemName");
        assertBefore(inBody("val n: String = when {\n        true -> item|"), "itemName", "itemSize");
    }

    @Test
    public void elvisWantsTheLeftSideNotNull() {
        JavaCompletionEngine.Result r = inBody("val maybe: Int? = null\n    val x = maybe ?: item|");
        assertBefore(r, "itemSize", "itemName");
        JavaCompletionEngine.Result declared = inBody("val maybe: Int? = null\n"
                + "    val x: String = maybe?.toString() ?: item|");
        assertBefore(declared, "itemName", "itemSize");
    }

    @Test
    public void lambdaResultFromTheDeclaredFunctionType() {
        assertBefore(inBody("val f: () -> String = { item| }"), "itemName", "itemSize");
        assertBefore(inBody("val g: (String) -> Int = { s -> item| }"), "itemSize", "itemName");
    }

    // ── Private constructors elsewhere in the project ───────────────────────

    private File project(String name, String source) throws IOException {
        File root = temp.newFolder("proj");
        File dir = new File(root, "src/main/kotlin/demo");
        assertTrue(dir.mkdirs());
        Files.write(new File(dir, name).toPath(), source.getBytes(StandardCharsets.UTF_8));
        return root;
    }

    private static JavaCompletionEngine.Result inProject(File root, String marked) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return KotlinCompletionEngine.complete(text, caret, "Main.kt", root, null,
                Collections.<JarIndex>emptyList(), false, null);
    }

    @Test
    public void privateConstructorInAnotherFileStaysBare() throws IOException {
        File root = project("Models.kt", "package demo\n\n"
                + "class Token private constructor(val value: String) {\n"
                + "    fun size() = value.length\n}\n"
                + "class Ticket private constructor() {\n    constructor(id: Int) : this()\n}\n"
                + "class Shared(val id: Int)\n"
                + "class Hidden protected constructor()\n");
        String main = "package demo\n\nfun f() {\n    val t = %s|\n}\n";
        Candidate token = find(inProject(root, String.format(main, "Toke")), "Token");
        assertNotNull(token);
        assertFalse("Token's only constructor is private", token.call);
        Candidate hidden = find(inProject(root, String.format(main, "Hidde")), "Hidden");
        assertFalse(hidden.call);
        Candidate ticket = find(inProject(root, String.format(main, "Ticke")), "Ticket");
        assertTrue("the secondary constructor is public", ticket.call);
        assertTrue(ticket.hasParameters);
        Candidate shared = find(inProject(root, String.format(main, "Share")), "Shared");
        assertTrue(shared.call);
        assertTrue(shared.hasParameters);
    }

    @Test
    public void privateConstructorIsCallableInsideItsClass() {
        JavaCompletionEngine.Result r = at("class Token private constructor(val v: String) {\n"
                + "    fun copy() = Toke|\n}\n");
        assertTrue(find(r, "Token").call);
        JavaCompletionEngine.Result outside = at("class Token private constructor(val v: String)\n"
                + "fun f() = Toke|\n");
        assertFalse(find(outside, "Token").call);
    }

    // ── Type arguments up the supertypes ────────────────────────────────────

    /** The bonus the expected type gives each of {@code names}, in the body after {@code locals}. */
    private static int[] bonuses(String locals, String expected, String... names) {
        JavaCompletionEngine.Result r = at("package demo\n\nclass User\n"
                + "abstract class Box : List<String>\n"
                + "abstract class Crate<T> : List<T>\n"
                + "fun main() {\n" + locals + "\n    val target: " + expected + " = v|\n}\n");
        int[] out = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            Candidate c = find(r, names[i]);
            assertNotNull(names[i] + " missing from " + names(r), c);
            out[i] = c.bonus;
        }
        return out;
    }

    @Test
    public void javaMapSeenAsKotlinMap() {
        int[] b = bonuses("    val vGood: HashMap<String, Int> = HashMap()\n"
                + "    val vBad: HashMap<Int, Int> = HashMap()\n"
                + "    val vNone = \"\"",
                "Map<String, Int>", "vGood", "vBad", "vNone");
        assertTrue("HashMap<String, Int> is a Map<String, Int>", b[0] > b[2]);
        assertEquals("Map's keys are invariant", b[1], b[2]);
    }

    @Test
    public void javaListSeenAsIterable() {
        int[] b = bonuses("    val vUsers: ArrayList<User> = ArrayList()\n"
                + "    val vNames: ArrayList<String> = ArrayList()\n"
                + "    val vNone = 1",
                "Iterable<User>", "vUsers", "vNames", "vNone");
        assertTrue(b[0] > b[2]);
        assertEquals(b[1], b[2]);
    }

    @Test
    public void projectClassCarriesItsSupertypeArguments() {
        int[] strings = bonuses("    val vBox: Box = TODO()\n    val vNone = 1", "List<String>", "vBox", "vNone");
        assertTrue(strings[0] > strings[1]);
        int[] ints = bonuses("    val vBox: Box = TODO()\n    val vNone = 1", "List<Int>", "vBox", "vNone");
        assertEquals("a Box is a List<String>, not a List<Int>", ints[0], ints[1]);
        int[] generic = bonuses("    val vCrate: Crate<Int> = TODO()\n    val vOther: Crate<String> = TODO()\n"
                + "    val vNone = 1", "Collection<Int>", "vCrate", "vOther", "vNone");
        assertTrue(generic[0] > generic[2]);
        assertEquals(generic[1], generic[2]);
    }

    @Test
    public void declarationSiteVariance() {
        // List is out: a List<Int> is a List<Number>; MutableList is invariant: a MutableList<Int> is not.
        int[] covariant = bonuses("    val vInts: List<Int> = listOf()\n    val vNone = \"\"",
                "List<Number>", "vInts", "vNone");
        assertTrue(covariant[0] > covariant[1]);
        int[] invariant = bonuses("    val vInts: MutableList<Int> = mutableListOf()\n    val vNone = \"\"",
                "MutableList<Number>", "vInts", "vNone");
        assertEquals(invariant[0], invariant[1]);
        int[] useSite = bonuses("    val vInts: MutableList<Int> = mutableListOf()\n    val vNone = \"\"",
                "MutableList<out Number>", "vInts", "vNone");
        assertTrue(useSite[0] > useSite[1]);
        // Comparable is in: a Comparable<Number> takes Ints, a Comparable<Int> no Numbers.
        int[] contravariant = bonuses("    val vNum: Comparable<Number> = TODO()\n"
                + "    val vInt: Comparable<Int> = TODO()\n    val vNone = \"\"",
                "Comparable<Int>", "vNum", "vInt", "vNone");
        assertTrue(contravariant[0] > contravariant[2]);
        int[] wrongWay = bonuses("    val vInt: Comparable<Int> = TODO()\n    val vNone = \"\"",
                "Comparable<Number>", "vInt", "vNone");
        assertEquals(wrongWay[0], wrongWay[1]);
    }

    @Test
    public void exactThenConformingThenUnknown() {
        int[] b = bonuses("    val vExact: List<Number> = listOf()\n"
                + "    val vSub: List<Int> = listOf()\n"
                + "    val vStar: List<*> = listOf<Int>()\n"
                + "    val vList: ArrayList<Number> = ArrayList()",
                "List<Number>", "vExact", "vSub", "vStar", "vList");
        assertTrue(b[0] > b[1]);
        assertTrue(b[1] > b[2]);
        assertTrue("a subtype ranks below the class itself", b[2] > b[3]);
        assertTrue(b[3] > 0);
    }

    // ── Lambdas passed to a call ────────────────────────────────────────────

    private static JavaCompletionEngine.Result inLambda(String code) {
        return at("package demo\n\nclass User(val name: String, val active: Boolean)\n"
                + "fun produce(block: () -> String): String = block()\n"
                + "fun supply(s: java.util.function.Supplier<String>) {}\n"
                + "fun main() {\n"
                + "    val users = listOf<User>()\n"
                + "    val vFlag = true\n"
                + "    val vText = \"\"\n"
                + "    val vCount = 1\n"
                + "    " + code + "\n}\n");
    }

    @Test
    public void filterWantsABoolean() {
        for (String code : new String[] {"users.filter { v| }", "users.filter({ v| })",
                "users.any { u -> v| }", "users.filterNot(predicate = { v| })"}) {
            JavaCompletionEngine.Result r = inLambda(code);
            assertTrue(code, find(r, "vFlag").bonus > find(r, "vText").bonus);
            assertTrue(code, find(r, "vFlag").bonus > find(r, "vCount").bonus);
        }
    }

    @Test
    public void mapLeavesTheResultFree() {
        JavaCompletionEngine.Result r = inLambda("users.map { v| }");
        assertEquals(find(r, "vFlag").bonus, find(r, "vText").bonus);
        assertEquals(find(r, "vFlag").bonus, find(r, "vCount").bonus);
        JavaCompletionEngine.Result sorted = inLambda("users.sortedBy { v| }");
        assertEquals(find(sorted, "vText").bonus, find(sorted, "vCount").bonus);
    }

    @Test
    public void localFunctionNamedRunShadowsTheStandardOne() {
        JavaCompletionEngine.Result r = at("fun run(block: () -> String) {}\n"
                + "fun main() {\n    val vFlag = true\n    val vText = \"\"\n    run { v| }\n}\n");
        assertTrue(find(r, "vText").bonus > find(r, "vFlag").bonus);
    }

    @Test
    public void projectFunctionTypeGivesTheResult() {
        assertBefore(inLambda("produce { v| }"), "vText", "vFlag");
        assertBefore(inLambda("produce({ v| })"), "vText", "vCount");
        assertBefore(inLambda("produce(block = { v| })"), "vText", "vCount");
    }

    @Test
    public void javaInterfaceWithOneMethodGivesTheResult() {
        assertBefore(inLambda("supply { v| }"), "vText", "vFlag");
    }

    @Test
    public void itIsTypedFromTheReceiver() {
        JavaCompletionEngine.Result r = inLambda("users.filter { it.| }");
        assertNotNull(names(r).toString(), find(r, "active"));
        assertNotNull(find(r, "name"));
    }

    // ── The last statement of a lambda ──────────────────────────────────────

    private static int flagOverText(String code) {
        JavaCompletionEngine.Result r = inLambda(code);
        return find(r, "vFlag").bonus - find(r, "vText").bonus;
    }

    @Test
    public void lastStatementOfAMultiLineLambdaIsItsResult() {
        assertTrue(flagOverText("users.filter {\n        println(it)\n        v|\n    }") > 0);
        assertTrue(flagOverText("users.filter { u ->\n        val n = u.name\n        v|\n    }") > 0);
        assertTrue(flagOverText("users.filter { println(it); v| }") > 0);
        // An elvis on the result line: the left side's type, which the lambda's result agrees with.
        JavaCompletionEngine.Result elvis = inLambda("val vMaybe: Boolean? = null\n"
                + "    users.filter {\n        println(it)\n        vMaybe ?: v|\n    }");
        assertTrue(find(elvis, "vFlag").bonus > find(elvis, "vText").bonus);
        // Still the last statement when the line goes on below: v\n .not().
        assertTrue(flagOverText("users.filter {\n        println(it)\n        v|\n            .not()\n    }") > 0);
        JavaCompletionEngine.Result declared = at("fun main() {\n    val vFlag = true\n    val vText = \"\"\n"
                + "    val f: () -> String = {\n        println()\n        v|\n    }\n}\n");
        assertTrue(find(declared, "vText").bonus > find(declared, "vFlag").bonus);
    }

    @Test
    public void earlierStatementsOfALambdaAreFree() {
        assertEquals(0, flagOverText("users.filter {\n        v|\n        it.active\n    }"));
        assertEquals(0, flagOverText("users.filter { v|; it.active }"));
        // Inside a nested block the lambda's result is not what is wanted.
        assertEquals(0, flagOverText("users.filter {\n        if (it.active) {\n            v|\n        }\n"
                + "        true\n    }"));
        // Mid-expression on the last line: what the operator wants, not the lambda.
        assertEquals(0, flagOverText("users.filter {\n        println(it)\n        it.name + v|\n    }"));
    }

    // ── Variance from the standard library's declarations ───────────────────

    @Test
    public void standardLibraryDeclaresItsVariance() {
        int[] sequence = bonuses("    val vInts: Sequence<Int> = sequenceOf()\n    val vNone = \"\"",
                "Sequence<Number>", "vInts", "vNone");
        assertTrue("Sequence is out", sequence[0] > sequence[1]);
        int[] result = bonuses("    val vInts: Result<Int> = runCatching { 1 }\n    val vNone = \"\"",
                "Result<Number>", "vInts", "vNone");
        assertTrue("Result is out", result[0] > result[1]);
        int[] pair = bonuses("    val vPair: Pair<Int, String> = Pair(1, \"\")\n    val vNone = \"\"",
                "Pair<Number, CharSequence>", "vPair", "vNone");
        assertTrue("Pair is out in both", pair[0] > pair[1]);
        int[] lazy = bonuses("    val vLazy: Lazy<Int> = lazy { 1 }\n    val vNone = \"\"",
                "Lazy<Number>", "vLazy", "vNone");
        assertTrue(lazy[0] > lazy[1]);
        // A range of Ints is a ClosedRange<Int>, and ClosedRange is invariant.
        int[] range = bonuses("    val vRange: IntRange = 1..2\n    val vNone = \"\"",
                "ClosedRange<Int>", "vRange", "vNone");
        assertTrue(range[0] > range[1]);
        int[] invariantRange = bonuses("    val vRange: ClosedRange<Int> = 1..2\n    val vNone = \"\"",
                "ClosedRange<Number>", "vRange", "vNone");
        assertEquals(invariantRange[0], invariantRange[1]);
    }

    @Test
    public void javaClassesStayInvariant() {
        int[] b = bonuses("    val vList: java.util.ArrayList<Int> = java.util.ArrayList()\n    val vNone = \"\"",
                "java.util.ArrayList<Number>", "vList", "vNone");
        assertEquals(b[0], b[1]);
    }

    @Test
    public void functionTypesTakeInAndGiveOut() {
        int[] b = bonuses("    val vExact: (Int) -> String = { \"\" }\n"
                + "    val vWider: (Number) -> String = { \"\" }\n"     // takes more: conforms
                + "    val vNarrow: (Int) -> CharSequence = { \"\" }\n" // gives less: does not
                + "    val vArity: (Int, Int) -> String = { a, b -> \"\" }\n"
                + "    val vNone = 1",
                "(Int) -> CharSequence", "vNarrow", "vExact", "vWider", "vArity", "vNone");
        // vNarrow is the very type; vExact gives back a String, which is a CharSequence.
        assertTrue(b[0] > b[1]);
        assertTrue(b[1] > b[4]);
        assertTrue("a function that takes a Number takes an Int", b[2] > b[4]);
        assertEquals("another arity", b[3], b[4]);
        int[] wrong = bonuses("    val vBad: (String) -> String = { it }\n    val vNone = 1",
                "(Int) -> String", "vBad", "vNone");
        assertEquals(wrong[0], wrong[1]);
        int[] unit = bonuses("    val vAny: (Int) -> String = { \"\" }\n    val vNone = 1",
                "(Int) -> Unit", "vAny", "vNone");
        assertTrue("a result can be ignored", unit[0] > unit[1]);
    }
}
