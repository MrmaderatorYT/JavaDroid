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
import java.util.List;

/**
 * What is suggested at a caret, and in what order.
 *
 * <p>Each case is a piece of source with {@code |} where the caret is. Library
 * classes are read from the JVM running the test, which stands in for the
 * device's own.</p>
 */
public class JavaCompletionEngineTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private static final String HEAD =
            "package demo;\n"
            + "import java.util.List;\n"
            + "import java.util.ArrayList;\n"
            + "import java.util.Map;\n"
            + "public class App extends Base {\n"
            + "    private int count;\n"
            + "    private String userName;\n"
            + "    private List<String> names = new ArrayList<>();\n"
            + "    static final int MAX = 3;\n"
            + "    public String getUserName() { return userName; }\n"
            + "    void setCount(int count) { this.count = count; }\n";
    private static final String TAIL =
            "\n    }\n}\n"
            + "class Base {\n"
            + "    protected int baseField;\n"
            + "    private int hidden;\n"
            + "    public void baseMethod() {}\n"
            + "    public String describe(int level) { return \"\"; }\n"
            + "}\n";
    private static final String METHOD = HEAD
            + "    void run(String arg, Map<String, List<Integer>> table) {\n"
            + "        StringBuilder sb = new StringBuilder();\n"
            + "        int index = 0;\n"
            + "        ";

    private static JavaCompletionEngine.Result at(String marked) {
        return at(marked, null);
    }

    private static JavaCompletionEngine.Result at(String marked, File projectRoot) {
        int caret = marked.indexOf('|');
        assertTrue("the source needs a | for the caret", caret >= 0);
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return JavaCompletionEngine.complete(text, caret, projectRoot);
    }

    /** In a method body of {@code App}. */
    private static JavaCompletionEngine.Result inMethod(String statement) {
        return at(METHOD + statement + TAIL);
    }

    /** Directly in the body of {@code App}. */
    private static JavaCompletionEngine.Result inClass(String member) {
        return at(HEAD + "    " + member + "\n    void x() {" + TAIL);
    }

    private static List<String> names(JavaCompletionEngine.Result result) {
        List<String> out = new ArrayList<>();
        for (Candidate c : result.items) out.add(c.name);
        return out;
    }

    private static Candidate find(JavaCompletionEngine.Result result, String name) {
        for (Candidate c : result.items) if (c.name.equals(name)) return c;
        return null;
    }

    private static Candidate first(JavaCompletionEngine.Result result) {
        assertFalse("expected suggestions, got none", result.items.isEmpty());
        return result.items.get(0);
    }

    // ── Names in scope ──────────────────────────────────────────────────────

    @Test
    public void aLocalVariableComesBeforeKeywordsAndClasses() {
        JavaCompletionEngine.Result r = inMethod("in|");
        assertEquals("index", first(r).name);
        assertEquals(Candidate.Kind.LOCAL, first(r).kind);
        assertTrue(names(r).contains("int"));
        assertTrue(names(r).contains("Integer"));
        assertTrue(names(r).indexOf("int") < names(r).indexOf("Integer"));
    }

    @Test
    public void parametersFieldsAndInheritedMembersAreInScope() {
        assertEquals(Candidate.Kind.PARAMETER, find(inMethod("ar|"), "arg").kind);
        assertEquals(Candidate.Kind.FIELD, find(inMethod("cou|"), "count").kind);
        assertNotNull(find(inMethod("baseF|"), "baseField"));
        assertNotNull(find(inMethod("baseM|"), "baseMethod"));
        assertNull("a private field of the parent is not visible here",
                find(inMethod("hid|"), "hidden"));
    }

    @Test
    public void capitalsFindANameByItsHumps() {
        assertEquals("getUserName", first(inMethod("gUN|")).name);
        assertEquals("NullPointerException", first(inMethod("NPE|")).name);
    }

    @Test
    public void aVariableDeclaredBelowTheCaretIsNotOffered() {
        JavaCompletionEngine.Result r = inMethod("la|;\n        int later = 1;");
        assertNull(find(r, "later"));
    }

    @Test
    public void aStaticMethodDoesNotSeeInstanceFields() {
        JavaCompletionEngine.Result r = at(HEAD + "    static void s() {\n        cou|" + TAIL);
        assertNull(find(r, "count"));
        assertNotNull(find(at(HEAD + "    static void s() {\n        MA|" + TAIL), "MAX"));
    }

    @Test
    public void lambdaParametersAndLoopVariablesAreInScope() {
        assertEquals("item", first(inMethod("names.forEach(item -> ite|")).name);
        assertNotNull(find(inMethod("for (String each : names) { eac|"), "each"));
    }

    // ── After a dot ─────────────────────────────────────────────────────────

    @Test
    public void membersOfTheReceiversType() {
        List<String> names = names(inMethod("userName.sub|"));
        assertTrue(names.contains("substring"));
        assertTrue(names.contains("subSequence"));
        assertEquals("only what matches is listed", "substring", names.get(0));
    }

    @Test
    public void aTypeNotDeclaredInTheBufferIsResolvedFromTheLibrary() {
        // The buffer mentions Random without declaring it; its members come from the library.
        String source = "package p;\nimport java.util.Random;\nclass A {\n    int id;\n"
                + "    void f() { Random random = new Random(); random.nextI| }\n}\n";
        assertTrue(names(at(source)).contains("nextInt"));
        assertNull(find(at(source.replace("nextI|", "i|")), "id"));
    }

    @Test
    public void callChainsCarryTheirTypes() {
        assertEquals("trim", first(inMethod("sb.append(1).toString().tri|")).name);
        assertEquals("length", first(inMethod("names.get(0).len|")).name);
        assertNotNull("Map<String, List<Integer>> → List<Integer> → Integer",
                find(inMethod("table.get(\"x\").get(0).|"), "intValue"));
    }

    @Test
    public void varTakesTheTypeOfItsInitialiser() {
        assertTrue(names(inMethod("var list = new ArrayList<String>();\n        list.ad|")).contains("addAll"));
        assertNotNull(find(inMethod("for (var n : names) { n.toUp|"), "toUpperCase"));
    }

    @Test
    public void aClassNameOffersOnlyItsStaticMembers() {
        JavaCompletionEngine.Result r = inMethod("Math.ma|");
        assertEquals("max", first(r).name);
        assertNull(find(inMethod("String.len|"), "length"));
        assertNotNull(find(inMethod("String.val|"), "valueOf"));
    }

    @Test
    public void thisOffersOwnMembersBeforeInheritedOnes() {
        List<String> names = names(inMethod("this.|"));
        assertTrue(names.contains("count"));
        assertTrue(names.contains("baseMethod"));
        assertTrue(names.contains("hashCode"));
        assertTrue(names.indexOf("count") < names.indexOf("baseMethod"));
        assertTrue("what every object has comes last",
                names.indexOf("baseMethod") < names.indexOf("hashCode"));
        assertFalse(names.contains("hidden"));
    }

    @Test
    public void literalsAndArraysHaveMembersToo() {
        assertTrue(names(inMethod("\"abc\".|")).contains("length"));
        assertEquals("length", first(inMethod("int[] data = {1}; data.len|")).name);
    }

    @Test
    public void aMethodCallGetsParenthesesAndKnowsWhetherItTakesArguments() {
        Candidate substring = find(inMethod("userName.sub|"), "substring");
        assertTrue(substring.call);
        assertTrue(substring.hasParameters);
        Candidate trim = find(inMethod("userName.tri|"), "trim");
        assertTrue(trim.call);
        assertFalse(trim.hasParameters);
        assertEquals("String", trim.typeText);
    }

    @Test
    public void aDecimalPointIsNotAMemberAccess() {
        assertTrue(inMethod("double d = 1.|").items.isEmpty());
        assertTrue(inMethod("double d = 1.5|").items.isEmpty());
    }

    @Test
    public void methodReferencesListMethods() {
        assertTrue(names(inMethod("names.forEach(System.out::pri|")).contains("println"));
    }

    // ── Classes ─────────────────────────────────────────────────────────────

    @Test
    public void aClassThatIsNotImportedComesWithItsImport() {
        Candidate map = find(inMethod("HashM|"), "HashMap");
        assertNotNull(map);
        assertEquals("java.util.HashMap", map.importName);
        assertNull("java.lang needs no import", find(inMethod("StringB|"), "StringBuilder").importName);
        assertNull("already imported", find(inMethod("ArrayL|"), "ArrayList").importName);
    }

    @Test
    public void afterNewTheExpectedTypeLeads() {
        JavaCompletionEngine.Result r = inMethod("List<String> l = new |");
        assertEquals("ArrayList", first(r).name);
        assertEquals("ArrayList<>()", first(r).insertText);
        assertNotNull(find(r, "LinkedList"));
    }

    @Test
    public void afterNewAClassBecomesAConstructorCall() {
        Candidate builder = find(inMethod("Object o = new StringB|"), "StringBuilder");
        assertEquals("StringBuilder()", builder.insertText);
        assertEquals(1, builder.caretBack);
    }

    @Test
    public void annotationsAreOfferedAfterAnAtSign() {
        assertEquals("Override", first(inClass("@Ov|")).name);
        assertNull(find(inClass("@Str|"), "String"));
    }

    @Test
    public void afterExtendsOnlyTypesAreOffered() {
        JavaCompletionEngine.Result r = at("package demo;\nclass A extends Runt| {}");
        assertEquals("RuntimeException", first(r).name);
        for (Candidate c : r.items) assertTrue(c.toString(), c.isType());
    }

    // ── Keywords, templates, generated code ─────────────────────────────────

    @Test
    public void keywordsFitThePlace() {
        assertEquals("return", first(inMethod("ret|")).name);
        assertEquals("private", first(inClass("pri|")).name);
        assertEquals("extends", first(at("package demo;\nclass A ext|")).name);
        assertNull("no statements in a class body", find(inClass("ret|"), "return"));
        assertNull("no modifiers for members inside a method", find(inMethod("priv|"), "private"));
    }

    @Test
    public void liveTemplatesExpandByAbbreviation() {
        Candidate sout = first(inMethod("sout|"));
        assertEquals(Candidate.Kind.TEMPLATE, sout.kind);
        assertTrue(sout.snippet.contains("System.out.println("));
        assertEquals("psvm", first(inClass("psv|")).name);
        assertNull("psvm is a member, not a statement", find(inMethod("psv|"), "psvm"));
        assertNull(find(inClass("sou|"), "sout"));
    }

    @Test
    public void postfixTemplatesRewriteTheExpressionTheyFollow() {
        JavaCompletionEngine.Result r = inMethod("names.for|");
        Candidate loop = find(r, "for");
        assertNotNull(loop);
        assertEquals(Candidate.Kind.POSTFIX, loop.kind);
        assertTrue(loop.snippet, loop.snippet.contains("String"));
        assertTrue(loop.snippet, loop.snippet.contains(": names)"));
        assertEquals("the whole expression is replaced",
                (METHOD + "names.for").lastIndexOf("names"), loop.replaceFrom);

        Candidate var = find(inMethod("sb.toString().va|"), "var");
        assertNotNull(var);
        assertTrue(var.snippet, var.snippet.contains("String"));
        assertTrue(var.snippet, var.snippet.contains("= sb.toString();"));
    }

    @Test
    public void aRealMemberOutranksAPostfixTemplateOfTheSameSpelling() {
        List<String> names = names(inMethod("names.forE|"));
        assertEquals("forEach", names.get(0));
    }

    @Test
    public void inheritedMethodsCanBeOverriddenFromTheClassBody() {
        Candidate toString = first(inClass("toS|"));
        assertEquals(Candidate.Kind.OVERRIDE, toString.kind);
        assertTrue(toString.snippet, toString.snippet.contains("@Override"));
        assertTrue(toString.snippet, toString.snippet.contains("public String toString()"));
        Candidate describe = first(inClass("desc|"));
        assertTrue(describe.snippet, describe.snippet.contains("describe(int level)"));
        assertNull("already declared here", find(inClass("getUserN|"), "getUserName() {...}"));
    }

    // ── Declaring a name ────────────────────────────────────────────────────

    @Test
    public void aNewVariableIsOfferedNamesMadeFromItsType() {
        JavaCompletionEngine.Result r = inMethod("StringBuilder bu|");
        assertEquals(java.util.Arrays.asList("builder", "stringBuilder"), names(r));
        assertFalse("proposals only: Enter must stay Enter", r.focused);
        assertEquals(java.util.Arrays.asList("users", "userList"), names(inMethod("List<User> u|")));
    }

    @Test
    public void nothingIsForcedOnANameBeingInvented() {
        assertTrue(inMethod("int qwe|").items.isEmpty());
        assertTrue(at("package demo;\nclass Zeb|").items.isEmpty());
    }

    // ── Static methods by their own name ────────────────────────────────────

    @Test
    public void aStaticMethodIsFoundByItsOwnNameAndWrittenQualified() {
        Candidate nonNull = find(inMethod("requireNonN|"), "requireNonNull");
        assertNotNull(nonNull);
        assertEquals("Objects.", nonNull.qualifier);
        assertEquals("Objects.requireNonNull", nonNull.insertText);
        assertEquals("java.util.Objects", nonNull.importName);
        assertTrue(nonNull.call);
    }

    @Test
    public void staticMethodsOfImportedClassesAreFoundToo() {
        String source = "import org.junit.Assert;\nclass A { void f() { assertEq| } }";
        Candidate equal = find(at(source), "assertEquals");
        assertNotNull(equal);
        assertEquals("Assert.assertEquals", equal.insertText);
    }

    @Test
    public void whatIsInScopeOutranksAStaticMethodFoundByName() {
        JavaCompletionEngine.Result r = at("class A {\n    int maximum;\n    void f() { max| }\n}");
        assertEquals("maximum", first(r).name);
        assertNotNull("Math.max is still on the list", find(r, "max"));
    }

    @Test
    public void aStaticImportAlreadyBringsTheBareName() {
        String source = "import static org.junit.Assert.*;\nclass A { void f() { assertEq| } }";
        for (Candidate c : at(source).items) {
            if (c.name.equals("assertEquals")) assertEquals(c.toString(), "", c.qualifier);
        }
    }

    @Test
    public void twoLettersAreNotEnoughToSearchEveryUtilityClass() {
        for (Candidate c : inMethod("as|").items) assertEquals(c.toString(), "", c.qualifier);
    }

    // ── What gets picked comes up sooner ────────────────────────────────────

    @Test
    public void aSuggestionPickedBeforeMovesAheadOfItsNeighbours() {
        JavaCompletionEngine.Result before = inMethod("userName.sub|");
        assertEquals("substring", first(before).name);
        Candidate sequence = find(before, "subSequence");
        UsageStats stats = new UsageStats(null);
        UsageStats.install(stats);
        try {
            stats.record(JavaCompletionEngine.LANGUAGE, sequence);
            assertEquals("subSequence", first(inMethod("userName.sub|")).name);
            assertEquals("an exact match still wins over habit",
                    "substring", first(inMethod("userName.substring|")).name);
        } finally {
            UsageStats.install(null);
        }
    }

    @Test
    public void habitNeverLiftsAKeywordOverALocal() {
        UsageStats stats = new UsageStats(null);
        UsageStats.install(stats);
        try {
            Candidate keyword = find(inMethod("in|"), "int");
            for (int i = 0; i < 50; i++) stats.record(JavaCompletionEngine.LANGUAGE, keyword);
            assertEquals("index", first(inMethod("in|")).name);
        } finally {
            UsageStats.install(null);
        }
    }

    // ── Where nothing should open ───────────────────────────────────────────

    @Test
    public void commentsStringsAndNumbersAreLeftAlone() {
        assertTrue(inMethod("// hello wor|").items.isEmpty());
        assertTrue(inMethod("/* note ret| */").items.isEmpty());
        assertTrue(inMethod("String s = \"hel|").items.isEmpty());
        assertTrue(inMethod("int n = 12|").items.isEmpty());
        assertTrue(inMethod("char c = 'a|").items.isEmpty());
    }

    @Test
    public void anEmptyStatementDoesNotOpenTheList() {
        assertTrue(inMethod("|").items.isEmpty());
        assertTrue(inMethod("int x = 1; |").items.isEmpty());
    }

    // ── Imports ─────────────────────────────────────────────────────────────

    @Test
    public void importsCompleteTheirOwnWay() {
        JavaCompletionEngine.Result classes = at("package demo;\nimport java.util.Li|\nclass A {}");
        assertEquals("List", first(classes).name);
        assertEquals("the statement is finished for you", "List;", first(classes).insertText);

        Candidate util = first(at("package demo;\nimport java.ut|\nclass A {}"));
        assertEquals(Candidate.Kind.PACKAGE, util.kind);
        assertEquals("util.", util.insertText);
        assertTrue("a package is half a name: the list opens again", util.reopen);
    }

    // ── Ranking and limits ──────────────────────────────────────────────────

    @Test
    public void whatFitsTheExpectedTypeComesFirst() {
        JavaCompletionEngine.Result r = inMethod("String s = u|");
        assertEquals("userName", first(r).name);
        assertEquals("count", first(inMethod("int n = c|")).name);
    }

    @Test
    public void theListIsNeverEndless() {
        assertTrue(inMethod("\"\".|").items.size() <= 100);
        assertTrue(inMethod("S|").items.size() <= 100);
    }

    @Test
    public void theResultSaysWhatWasTyped() {
        JavaCompletionEngine.Result r = at(METHOD + "userName.sub|string(1);" + TAIL);
        assertEquals("sub", r.prefix);
        assertEquals("string".length(), r.suffixLength);
        assertTrue(r.focused);
    }

    // ── Across the files of a project ───────────────────────────────────────

    private static final String ANIMAL =
            "package com.example.training.oop.zoo.animals;\n"
            + "\n"
            + "public abstract class Animal {\n"
            + "    private final String name;\n"
            + "    protected Animal(String name) { this.name = name; }\n"
            + "    public abstract void makeSound();\n"
            + "    public String getName() {\n"
            + "        return name;\n"
            + "    }\n"
            + "}\n";
    private static final String LION =
            "package com.example.training.oop.zoo.animals;\n"
            + "\n"
            + "public class Lion extends Animal {\n"
            + "    public Lion(String name) {\n"
            + "        super(name);\n"
            + "    }\n"
            + "    @Override\n"
            + "    public void makeSound() {\n"
            + "    }\n"
            + "    public void roar() { }\n"
            + "}\n";

    /** The oop-zoo shape: {@code Lion extends Animal}, each in its own file. */
    private File zooProject() throws Exception {
        File root = temp.newFolder("oop-zoo");
        File pkg = new File(root, "src/main/java/com/example/training/oop/zoo/animals");
        assertTrue(pkg.mkdirs());
        Files.write(new File(pkg, "Animal.java").toPath(), ANIMAL.getBytes(StandardCharsets.UTF_8));
        Files.write(new File(pkg, "Lion.java").toPath(), LION.getBytes(StandardCharsets.UTF_8));
        return root;
    }

    @Test
    public void aSubclassOffersItsOwnAndItsInheritedMethods() throws Exception {
        String source = "package com.example.training.oop.zoo.animals;\n"
                + "class Keeper { void feed(Lion lion) { lion.| } }\n";
        List<String> names = names(at(source, zooProject()));
        assertTrue("declared on Lion itself, got " + names, names.contains("makeSound"));
        assertTrue("getName() is declared on Animal and Lion extends Animal; got " + names,
                names.contains("getName"));
        assertTrue("own members first", names.indexOf("roar") < names.indexOf("getName"));
    }

    @Test
    public void inheritedMethodsAlsoResolveThroughAnImport() throws Exception {
        // The call site usually lives outside the animals package and reaches the
        // type through an import, which is a different lookup path.
        String source = "package com.example.training.oop.zoo;\n"
                + "import com.example.training.oop.zoo.animals.Lion;\n"
                + "class Zoo { void open() { Lion lion = new Lion(\"Leo\"); lion.getN| } }\n";
        assertEquals("getName", first(at(source, zooProject())).name);
    }

    @Test
    public void anInheritedMethodIsReachableWithoutAReceiver() throws Exception {
        // Inside a subclass getName() is called bare; the parent is in another file.
        String source = LION.replace("super(name);", "super(name);\n        getN|");
        Candidate getName = find(at(source, zooProject()), "getName");
        assertNotNull("a bare getName() inside Lion must be offered", getName);
        assertEquals(Candidate.Kind.METHOD, getName.kind);
    }

    @Test
    public void theOpenBufferWinsOverTheSavedFile() throws Exception {
        // Lion.java on disk has no purr(); the buffer being edited does.
        String source = LION.replace("public void roar() { }",
                "public void purr() { }\n    void test() { this.pu| }");
        assertEquals("purr", first(at(source, zooProject())).name);
    }

    @Test
    public void aProjectClassFromAnotherPackageComesWithItsImport() throws Exception {
        String source = "package com.example.training.oop.zoo;\n"
                + "class Zoo { void open() { Lio| } }\n";
        Candidate lion = find(at(source, zooProject()), "Lion");
        assertNotNull(lion);
        assertEquals("com.example.training.oop.zoo.animals.Lion", lion.importName);
    }

    @Test
    public void anAbstractMethodOfTheParentCanBeImplementedFromTheClassBody() throws Exception {
        String source = "package com.example.training.oop.zoo.animals;\n"
                + "public class Tiger extends Animal {\n    makeS|\n}\n";
        Candidate implement = first(at(source, zooProject()));
        assertEquals(Candidate.Kind.OVERRIDE, implement.kind);
        assertTrue(implement.snippet, implement.snippet.contains("public void makeSound()"));
        assertFalse("there is nothing to call super on", implement.snippet.contains("super."));
    }
}
