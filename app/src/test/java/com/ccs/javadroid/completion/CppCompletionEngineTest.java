package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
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
 * What is suggested at a caret in C and C++, and in what order.
 *
 * <p>Each case is a piece of source with {@code |} where the caret is. The
 * standard library comes from the built-in tables; a project, where one is
 * needed, is written to a temporary folder.</p>
 */
public class CppCompletionEngineTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @After
    public void forget() {
        CppWorld.forgetCaches();
    }

    private static JavaCompletionEngine.Result at(String marked, CppWorld world) {
        int caret = marked.indexOf('|');
        assertTrue("the source needs a | for the caret", caret >= 0);
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return CppCompletionEngine.complete(text, caret, world);
    }

    private static JavaCompletionEngine.Result cpp(String marked) {
        return at(marked, CppWorld.bare(true));
    }

    private static JavaCompletionEngine.Result c(String marked) {
        return at(marked, CppWorld.bare(false));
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

    private static int indexOf(JavaCompletionEngine.Result result, String name) {
        return names(result).indexOf(name);
    }

    private static void before(JavaCompletionEngine.Result result, String first, String second) {
        int a = indexOf(result, first);
        int b = indexOf(result, second);
        assertTrue(first + " missing in " + names(result), a >= 0);
        assertTrue(second + " missing in " + names(result), b >= 0);
        assertTrue(first + " should come before " + second + " in " + names(result), a < b);
    }

    private static String main(String body) {
        return "#include <vector>\n#include <string>\n#include <iostream>\n"
                + "struct Point { int x; int y; double length() const; };\n"
                + "int main() {\n" + body + "\n    return 0;\n}\n";
    }

    // ── Plain names ─────────────────────────────────────────────────────────

    @Test
    public void localsComeFirst() {
        JavaCompletionEngine.Result r = cpp(main("    int counter = 0;\n    int total = 1;\n    co|"));
        assertEquals("counter", r.items.get(0).name);
        assertEquals(Candidate.Kind.LOCAL, r.items.get(0).kind);
        assertEquals("int", r.items.get(0).typeText);
        assertTrue(r.focused);
        assertEquals("co", r.prefix);
    }

    @Test
    public void parametersAreOffered() {
        JavaCompletionEngine.Result r = cpp("int area(int width, int height) {\n    return wi|\n}\n");
        Candidate c = find(r, "width");
        assertNotNull(names(r).toString(), c);
        assertEquals(Candidate.Kind.PARAMETER, c.kind);
    }

    @Test
    public void localDeclaredLaterIsNotVisible() {
        JavaCompletionEngine.Result r = cpp(main("    sec|\n    int second = 2;"));
        assertNull(find(r, "second", Candidate.Kind.LOCAL));
    }

    @Test
    public void blockLocalsDoNotLeak() {
        JavaCompletionEngine.Result r = cpp(main("    { int inner = 1; }\n    inn|"));
        assertNull(find(r, "inner"));
    }

    @Test
    public void functionsOfTheFileWithSignature() {
        JavaCompletionEngine.Result r = cpp("int square(int value);\nint main() {\n    squ|\n}\n");
        Candidate c = find(r, "square");
        assertNotNull(c);
        assertEquals(Candidate.Kind.FUNCTION, c.kind);
        assertEquals("(int value)", c.tail);
        assertEquals("int", c.typeText);
        assertTrue(c.call);
        assertTrue(c.hasParameters);
        assertNull(c.importName);
    }

    @Test
    public void functionWithoutParametersLeavesCaretOutside() {
        JavaCompletionEngine.Result r = cpp("void reset();\nint main() {\n    rese|\n}\n");
        Candidate c = find(r, "reset");
        assertNotNull(c);
        assertTrue(c.call);
        assertFalse(c.hasParameters);
    }

    @Test
    public void camelHumpsAndUnderscores() {
        JavaCompletionEngine.Result r = cpp("void read_input_file();\nvoid makeHttpRequest();\n"
                + "int main() {\n    rif|\n}\n");
        assertNotNull(find(r, "read_input_file"));
        r = cpp("void read_input_file();\nvoid makeHttpRequest();\nint main() {\n    mHR|\n}\n");
        assertNotNull(find(r, "makeHttpRequest"));
    }

    @Test
    public void macrosAreOffered() {
        JavaCompletionEngine.Result r = cpp("#define MAX_SIZE 128\n#define SQUARE(x) ((x) * (x))\n"
                + "int main() {\n    int a = MAX|\n}\n");
        Candidate c = find(r, "MAX_SIZE");
        assertNotNull(c);
        assertEquals(Candidate.Kind.MACRO, c.kind);
        assertEquals("128", c.typeText);
        r = cpp("#define SQUARE(x) ((x) * (x))\nint main() {\n    int a = SQU|\n}\n");
        c = find(r, "SQUARE");
        assertNotNull(c);
        assertTrue(c.call);
        assertEquals("(x)", c.tail);
    }

    @Test
    public void typesOfTheFile() {
        JavaCompletionEngine.Result r = cpp("struct Vector3 { float x; };\nclass Renderer {};\n"
                + "typedef int Handle;\nint main() {\n    Vec|\n}\n");
        Candidate c = find(r, "Vector3");
        assertNotNull(c);
        assertEquals(Candidate.Kind.STRUCT, c.kind);
        r = cpp("class Renderer {};\nint main() {\n    Ren|\n}\n");
        assertEquals(Candidate.Kind.CLASS, find(r, "Renderer").kind);
        r = cpp("typedef int Handle;\nint main() {\n    Han|\n}\n");
        assertEquals(Candidate.Kind.TYPEDEF, find(r, "Handle").kind);
    }

    @Test
    public void enumeratorsAndCaseBoost() {
        JavaCompletionEngine.Result r = cpp("enum Color { RED, GREEN, BLUE };\n"
                + "void f(Color c) {\n    switch (c) {\n        case |\n    }\n}\n");
        assertEquals(Candidate.Kind.ENUM_CONSTANT, r.items.get(0).kind);
        assertNotNull(find(r, "GREEN"));
    }

    @Test
    public void statementKeywordsAndTemplates() {
        JavaCompletionEngine.Result r = cpp(main("    ret|"));
        assertNotNull(find(r, "return", Candidate.Kind.KEYWORD));
        r = cpp(main("    for|"));
        assertNotNull(find(r, "for", Candidate.Kind.KEYWORD));
        Candidate fori = find(r, "fori", Candidate.Kind.TEMPLATE);
        assertNotNull(names(r).toString(), fori);
        assertNotNull(fori.snippet);
    }

    @Test
    public void exactKeywordBeatsLongerNames() {
        JavaCompletionEngine.Result r = cpp(main("    int if_count = 0;\n    if|"));
        assertEquals("if", r.items.get(0).name);
    }

    @Test
    public void expressionOffersNoStatementKeywords() {
        JavaCompletionEngine.Result r = cpp(main("    int value = 1;\n    int copy = va|"));
        assertNotNull(find(r, "value"));
        r = cpp(main("    int copy = wh|"));
        assertNull(find(r, "while", Candidate.Kind.KEYWORD));
    }

    @Test
    public void topLevelOffersDeclarationsNotCalls() {
        JavaCompletionEngine.Result r = cpp("#include <cstdio>\nstru|");
        assertNotNull(find(r, "struct", Candidate.Kind.KEYWORD));
        r = cpp("#include <cstdio>\npri|");
        assertNull(find(r, "printf"));
        Candidate main = find(cpp("ma|"), "main", Candidate.Kind.TEMPLATE);
        assertNotNull(main);
    }

    @Test
    public void nothingInCommentsOrStrings() {
        assertTrue(cpp(main("    // ret|")).items.isEmpty());
        assertTrue(cpp(main("    /* ret| */")).items.isEmpty());
        assertTrue(cpp(main("    const char* s = \"ret|\";")).items.isEmpty());
        assertTrue(cpp(main("    char ch = 'r|';")).items.isEmpty());
        assertTrue(cpp(main("    int n = 12|;")).items.isEmpty());
    }

    @Test
    public void afterCommentTheCodeGoesOn() {
        JavaCompletionEngine.Result r = cpp(main("    /* note */ ret|"));
        assertNotNull(find(r, "return"));
    }

    @Test
    public void namingAVariableOffersNothing() {
        JavaCompletionEngine.Result r = cpp(main("    int cou|"));
        assertTrue(names(r).toString(), r.items.isEmpty());
        assertFalse(r.focused);
        r = cpp(main("    Point* po|"));
        assertTrue(names(r).toString(), r.items.isEmpty());
        r = cpp(main("    std::vector<int> num|"));
        assertTrue(names(r).toString(), r.items.isEmpty());
        r = cpp(main("    const std::string& na|"));
        assertTrue(names(r).toString(), r.items.isEmpty());
    }

    @Test
    public void unsignedMayBeFollowedByAType() {
        JavaCompletionEngine.Result r = cpp(main("    unsigned lo|"));
        assertNotNull(find(r, "long", Candidate.Kind.KEYWORD));
    }

    @Test
    public void multiplicationIsNotADeclaration() {
        JavaCompletionEngine.Result r = cpp(main("    int width = 2;\n    int area = width * wi|"));
        assertNotNull(find(r, "width"));
    }

    @Test
    public void namingAClassOrNamespaceOffersNothing() {
        assertTrue(cpp("class Wid|").items.isEmpty());
        assertTrue(cpp("namespace ap|").items.isEmpty());
    }

    // ── Members ─────────────────────────────────────────────────────────────

    @Test
    public void membersAfterDot() {
        JavaCompletionEngine.Result r = cpp(main("    Point p;\n    p.|"));
        assertNotNull(find(r, "x"));
        assertNotNull(find(r, "y"));
        Candidate length = find(r, "length");
        assertNotNull(length);
        assertEquals(Candidate.Kind.METHOD, length.kind);
        assertEquals("double", length.typeText);
        assertNull(find(r, "main"));
    }

    @Test
    public void membersAfterArrow() {
        JavaCompletionEngine.Result r = cpp(main("    Point* p = nullptr;\n    p->l|"));
        assertEquals("length", r.items.get(0).name);
    }

    @Test
    public void dotOnPointerWritesArrow() {
        JavaCompletionEngine.Result r = cpp(main("    Point* p = nullptr;\n    p.x|"));
        Candidate x = find(r, "x");
        assertNotNull(names(r).toString(), x);
        assertEquals("->x", x.insertText);
        assertTrue(x.replaceFrom >= 0);
    }

    @Test
    public void vectorElementTypeFlowsThrough() {
        JavaCompletionEngine.Result r = cpp(main("    std::vector<Point> points;\n    points.front().|"));
        assertNotNull(names(r).toString(), find(r, "length"));
        r = cpp(main("    std::vector<Point> points;\n    points[0].|"));
        assertNotNull(names(r).toString(), find(r, "x"));
    }

    @Test
    public void vectorMethodsWithBoundSignature() {
        JavaCompletionEngine.Result r = cpp(main("    std::vector<int> v;\n    v.push|"));
        Candidate push = find(r, "push_back");
        assertNotNull(names(r).toString(), push);
        assertTrue(push.tail, push.tail.contains("int"));
    }

    @Test
    public void autoFollowsItsInitializer() {
        JavaCompletionEngine.Result r = cpp(main("    std::string s;\n    auto copy = s;\n    copy.sub|"));
        assertNotNull(names(r).toString(), find(r, "substr"));
    }

    @Test
    public void rangeForElement() {
        JavaCompletionEngine.Result r = cpp(main("    std::vector<Point> points;\n"
                + "    for (const auto& pt : points) {\n        pt.|\n    }"));
        assertNotNull(names(r).toString(), find(r, "y"));
    }

    @Test
    public void privateMembersHiddenOutside() {
        String src = "class Account {\npublic:\n    int balance();\nprivate:\n    int secret;\n};\n"
                + "int main() {\n    Account a;\n    a.|\n}\n";
        JavaCompletionEngine.Result r = cpp(src);
        assertNotNull(find(r, "balance"));
        assertNull(find(r, "secret"));
    }

    @Test
    public void ownMembersInsideMethod() {
        String src = "class Account {\npublic:\n    void deposit(int amount);\nprivate:\n    int balance;\n};\n"
                + "void Account::deposit(int amount) {\n    bal|\n}\n";
        JavaCompletionEngine.Result r = cpp(src);
        Candidate c = find(r, "balance");
        assertNotNull(names(r).toString(), c);
        assertEquals(Candidate.Kind.FIELD, c.kind);
        src = "class Account {\n    int balance;\n    void deposit(int amount) {\n        this->bal|\n    }\n};\n";
        assertNotNull(find(cpp(src), "balance"));
    }

    @Test
    public void inheritedMembers() {
        String src = "struct Shape { double area() const; };\nstruct Circle : Shape { double radius; };\n"
                + "int main() {\n    Circle c;\n    c.|\n}\n";
        JavaCompletionEngine.Result r = cpp(src);
        before(r, "radius", "area");
    }

    @Test
    public void smartPointerArrow() {
        JavaCompletionEngine.Result r = cpp("#include <memory>\nstruct Node { int value; };\n"
                + "int main() {\n    std::unique_ptr<Node> node;\n    node->va|\n}\n");
        assertNotNull(names(r).toString(), find(r, "value"));
    }

    @Test
    public void unknownReceiverOffersNothing() {
        JavaCompletionEngine.Result r = cpp(main("    mystery.|"));
        assertTrue(r.items.isEmpty());
    }

    // ── Qualified names ─────────────────────────────────────────────────────

    @Test
    public void namespaceMembersAfterColons() {
        JavaCompletionEngine.Result r = cpp(main("    std::vec|"));
        Candidate c = find(r, "vector");
        assertNotNull(names(r).toString(), c);
        assertNull(c.importName);
        assertEquals("", c.qualifier);
    }

    @Test
    public void userNamespace() {
        String src = "namespace geometry {\n    double area(double r);\n    struct Box {};\n}\n"
                + "int main() {\n    geometry::|\n}\n";
        JavaCompletionEngine.Result r = cpp(src);
        assertNotNull(find(r, "area"));
        assertNotNull(find(r, "Box"));
    }

    @Test
    public void staticMembersAndScopedEnum() {
        String src = "enum class Mode { Fast, Slow };\nstruct Config { static int defaults(); int value; };\n"
                + "int main() {\n    Mode::|\n}\n";
        JavaCompletionEngine.Result r = cpp(src);
        assertNotNull(find(r, "Fast"));
        assertNotNull(find(r, "Slow"));
        src = "struct Config { static int defaults(); int value; };\nint main() {\n    Config::|\n}\n";
        before(cpp(src), "defaults", "value");
    }

    @Test
    public void outOfLineDefinitionNamesMembers() {
        String src = "class Parser {\npublic:\n    void parse();\n    int count();\n};\nvoid Parser::|";
        JavaCompletionEngine.Result r = cpp(src);
        Candidate c = find(r, "parse");
        assertNotNull(names(r).toString(), c);
        assertFalse(c.call);
    }

    @Test
    public void namespacesInsertTheirColons() {
        JavaCompletionEngine.Result r = cpp("namespace engine { int x; }\nint main() {\n    eng|\n}\n");
        Candidate c = find(r, "engine");
        assertNotNull(c);
        assertEquals(Candidate.Kind.NAMESPACE, c.kind);
        assertEquals("engine::", c.insertText);
        assertTrue(c.reopen);
    }

    @Test
    public void usingNamespaceStd() {
        JavaCompletionEngine.Result r = cpp("#include <vector>\nusing namespace std;\nint main() {\n    vec|\n}\n");
        Candidate c = find(r, "vector");
        assertNotNull(c);
        assertEquals("", c.qualifier);
        r = cpp("#include <vector>\nint main() {\n    vec|\n}\n");
        c = find(r, "vector");
        assertNotNull(names(r).toString(), c);
        assertEquals("std::", c.qualifier);
        assertTrue(c.insertText.startsWith("std::vector") || c.snippet.startsWith("std::vector"));
    }

    @Test
    public void usingNamespaceCompletesNamespaces() {
        JavaCompletionEngine.Result r = cpp("#include <vector>\nusing namespace st|");
        assertEquals("std", r.items.get(0).name);
    }

    @Test
    public void classTemplateGetsAngleSnippet() {
        JavaCompletionEngine.Result r = cpp("#include <vector>\nusing namespace std;\nint main() {\n    vect|\n}\n");
        Candidate c = find(r, "vector");
        assertNotNull(c);
        assertEquals("vector<$1>$0", c.snippet);
    }

    // ── Includes ────────────────────────────────────────────────────────────

    @Test
    public void libraryFunctionNeedingInclude() {
        JavaCompletionEngine.Result r = c("int main(void) {\n    prin|\n}\n");
        Candidate c = find(r, "printf");
        assertNotNull(names(r).toString(), c);
        assertEquals("<stdio.h>", c.importName);
        assertEquals(Candidate.ImportStyle.C_INCLUDE, c.importStyle);
    }

    @Test
    public void libraryFunctionAlreadyIncluded() {
        JavaCompletionEngine.Result r = c("#include <stdio.h>\nint main(void) {\n    prin|\n}\n");
        Candidate c = find(r, "printf");
        assertNotNull(c);
        assertNull(c.importName);
    }

    @Test
    public void cppUsesCNamesForCHeaders() {
        JavaCompletionEngine.Result r = cpp("int main() {\n    prin|\n}\n");
        assertEquals("<cstdio>", find(r, "printf").importName);
        r = cpp("#include <stdio.h>\nint main() {\n    prin|\n}\n");
        assertNull(find(r, "printf").importName);
    }

    @Test
    public void availableRanksAboveNeedingInclude() {
        JavaCompletionEngine.Result r = c("#include <string.h>\nint main(void) {\n    str|\n}\n");
        Candidate strlen = find(r, "strlen");
        assertNotNull(strlen);
        assertNull(strlen.importName);
        Candidate strtol = find(r, "strtol");
        assertNotNull(strtol);
        assertEquals("<stdlib.h>", strtol.importName);
        before(r, "strlen", "strtol");
    }

    @Test
    public void headerNamesInInclude() {
        JavaCompletionEngine.Result r = cpp("#include <vec|");
        Candidate c = find(r, "vector");
        assertNotNull(c);
        assertEquals(Candidate.Kind.HEADER, c.kind);
        assertEquals("vector>", c.insertText);
        assertEquals("vec", r.prefix);
        r = cpp("#include <vec|>");
        assertEquals("vector", find(r, "vector").insertText);
    }

    @Test
    public void cHeadersInC() {
        JavaCompletionEngine.Result r = c("#include <std|");
        assertNotNull(find(r, "stdio.h"));
        assertNull(find(r, "string_view"));
        assertNotNull(find(cpp("#include <ios|"), "iostream"));
    }

    @Test
    public void includedHeaderGoesLast() {
        JavaCompletionEngine.Result r = cpp("#include <map>\n#include <ma|");
        Candidate map = find(r, "map");
        assertNotNull(map);
        assertEquals(r.items.size() - 1, indexOf(r, "map"));
    }

    @Test
    public void finishedIncludeOffersNothing() {
        assertTrue(cpp("#include <vector> |").items.isEmpty());
    }

    @Test
    public void bareIncludeOffersBracketedHeaders() {
        JavaCompletionEngine.Result r = cpp("#include ios|");
        Candidate c = find(r, "iostream");
        assertNotNull(names(r).toString(), c);
        assertEquals("<iostream>", c.insertText);
    }

    @Test
    public void directivesAfterHash() {
        JavaCompletionEngine.Result r = cpp("#inc|");
        Candidate c = find(r, "include");
        assertNotNull(c);
        assertEquals("include ", c.insertText);
        assertTrue(c.reopen);
        assertNotNull(find(cpp("#if|"), "ifndef"));
    }

    @Test
    public void macrosInConditionals() {
        String src = "#define FEATURE_X 1\n#ifdef FEA|";
        assertEquals("FEATURE_X", cpp(src).items.get(0).name);
        src = "#define FEATURE_X 1\n#if defined(FEA|";
        assertNotNull(find(cpp(src), "FEATURE_X"));
    }

    @Test
    public void defineNameIsNotCompleted() {
        assertTrue(cpp("#define MY|").items.isEmpty());
    }

    @Test
    public void projectHeadersAndTheirSymbols() throws IOException {
        File root = temp.newFolder("proj");
        File src = new File(root, "src");
        assertTrue(src.mkdirs());
        write(new File(src, "util.h"), "#pragma once\nint util_sum(int a, int b);\nstruct Settings { int level; };\n");
        write(new File(src, "math_ops.h"), "#pragma once\ndouble clamp01(double v);\n");
        File main = new File(src, "main.c");
        write(main, "");
        CppWorld world = new CppWorld(false, main, root, Collections.<File>emptyList());

        JavaCompletionEngine.Result r = at("#include \"ut|", world);
        Candidate header = find(r, "util.h");
        assertNotNull(names(r).toString(), header);
        assertEquals("util.h\"", header.insertText);

        r = at("#include \"util.h\"\nint main(void) {\n    util_|\n}\n", world);
        Candidate sum = find(r, "util_sum");
        assertNotNull(names(r).toString(), sum);
        assertNull(sum.importName);

        r = at("int main(void) {\n    clam|\n}\n", world);
        Candidate clamp = find(r, "clamp01");
        assertNotNull(names(r).toString(), clamp);
        assertEquals("\"math_ops.h\"", clamp.importName);
    }

    @Test
    public void includedProjectHeaderTypesFlow() throws IOException {
        File root = temp.newFolder("p2");
        write(new File(root, "shape.h"), "#pragma once\nstruct Shape { int sides; double area(); };\n");
        File main = new File(root, "main.cpp");
        write(main, "");
        CppWorld world = new CppWorld(true, main, root, Collections.<File>emptyList());
        JavaCompletionEngine.Result r = at("#include \"shape.h\"\nint main() {\n    Shape s;\n    s.|\n}\n", world);
        assertNotNull(names(r).toString(), find(r, "sides"));
    }

    @Test
    public void directoriesReopen() throws IOException {
        File root = temp.newFolder("p3");
        File inc = new File(root, "net");
        assertTrue(inc.mkdirs());
        write(new File(inc, "socket.h"), "int open_socket(void);\n");
        File main = new File(root, "main.c");
        write(main, "");
        CppWorld world = new CppWorld(false, main, root, Collections.<File>emptyList());
        JavaCompletionEngine.Result r = at("#include \"ne|", world);
        Candidate dir = find(r, "net");
        assertNotNull(names(r).toString(), dir);
        assertEquals("net/", dir.insertText);
        assertTrue(dir.reopen);
        r = at("#include \"net/so|", world);
        assertNotNull(names(r).toString(), find(r, "socket.h"));
        assertEquals("so", r.prefix);
    }

    @Test
    public void systemIncludeDirectories() throws IOException {
        File sys = temp.newFolder("sysroot");
        File sub = new File(sys, "linux");
        assertTrue(sub.mkdirs());
        write(new File(sys, "zlib.h"), "#define ZLIB_VERSION \"1.3\"\nint deflateInit(void* stream, int level);\n");
        write(new File(sub, "input.h"), "\n");
        CppWorld world = new CppWorld(false, null, null, Collections.singletonList(sys));
        JavaCompletionEngine.Result r = at("#include <zl|", world);
        assertNotNull(names(r).toString(), find(r, "zlib.h"));
        r = at("#include <linux/in|", world);
        assertNotNull(names(r).toString(), find(r, "input.h"));
        r = at("#include <zlib.h>\nint main(void) {\n    defl|\n}\n", world);
        Candidate c = find(r, "deflateInit");
        assertNotNull(names(r).toString(), c);
        assertNull(c.importName);
    }

    // ── C mode ──────────────────────────────────────────────────────────────

    @Test
    public void cHasNoCppKeywordsOrStd() {
        JavaCompletionEngine.Result r = c("int main(void) {\n    n|\n}\n");
        assertNull(find(r, "nullptr"));
        assertNull(find(r, "new"));
        assertNull(find(c("cla|"), "class"));
        assertNull(find(c("names|"), "namespace"));
        r = c("int main(void) {\n    vec|\n}\n");
        assertNull(find(r, "vector"));
    }

    @Test
    public void cStructTags() {
        String src = "struct node { int value; };\nint main(void) {\n    struct no|\n}\n";
        JavaCompletionEngine.Result r = c(src);
        assertNotNull(find(r, "node"));
        assertFalse(r.focused);
    }

    @Test
    public void cStructMembers() {
        String src = "typedef struct { int x; int y; } vec2;\nint main(void) {\n    vec2 v;\n    v.|\n}\n";
        JavaCompletionEngine.Result r = c(src);
        assertNotNull(names(r).toString(), find(r, "x"));
        src = "struct list { int len; struct list* next; };\nvoid f(struct list* l) {\n    l->next->|\n}\n";
        assertNotNull(find(c(src), "len"));
    }

    @Test
    public void cTemplatesUseNull() {
        JavaCompletionEngine.Result r = c("int main(void) {\n    char* p = 0;\n    ifn|\n}\n");
        Candidate c = find(r, "ifn", Candidate.Kind.TEMPLATE);
        assertNotNull(names(r).toString(), c);
        assertTrue(c.snippet.contains("NULL"));
    }

    @Test
    public void templateNeedingHeaderCarriesIt() {
        JavaCompletionEngine.Result r = cpp("int main() {\n    cou|\n}\n");
        Candidate c = find(r, "cout", Candidate.Kind.TEMPLATE);
        assertNotNull(names(r).toString(), c);
        assertEquals("<iostream>", c.importName);
        r = cpp("#include <iostream>\nint main() {\n    cou|\n}\n");
        assertNull(find(r, "cout", Candidate.Kind.TEMPLATE).importName);
    }

    @Test
    public void classBodyKeywords() {
        JavaCompletionEngine.Result r = cpp("class Widget {\npub|\n};\n");
        Candidate c = find(r, "public");
        assertNotNull(names(r).toString(), c);
        assertEquals("public:", c.insertText);
    }

    @Test
    public void suffixLengthCountsTheRestOfTheWord() {
        JavaCompletionEngine.Result r = cpp(main("    int counter = 0;\n    cou|nter"));
        assertEquals(4, r.suffixLength);
    }

    @Test
    public void usageStatsLiftAChoice() {
        UsageStats stats = new UsageStats(null);
        UsageStats.install(stats);
        try {
            String src = "void alpha_one();\nvoid alpha_two();\nint main() {\n    alpha|\n}\n";
            assertEquals("alpha_one", cpp(src).items.get(0).name);
            Candidate two = find(cpp(src), "alpha_two");
            for (int i = 0; i < 3; i++) stats.record("cpp", two);
            assertEquals("alpha_two", cpp(src).items.get(0).name);
        } finally {
            UsageStats.install(null);
        }
    }

    @Test
    public void everyCaretPositionIsSafe() {
        String[] sources = {
                main("    std::vector<Point> v;\n    for (auto& p : v) { p.x += 1; }\n"
                        + "    std::cout << v.size() << std::endl; // done\n    auto s = std::string(\"a\");"),
                "#include <stdio.h>\n#define MAX(a, b) ((a) > (b) ? (a) : (b))\n"
                        + "typedef struct node { int v; struct node* next; } node_t;\n"
                        + "static int count(node_t* n) { int c = 0; while (n) { c++; n = n->next; } return c; }\n"
                        + "int main(void) { printf(\"%d\\n\", MAX(1, 2)); /* x */ return 0; }\n",
                "template<class T> class Box { T value; public: T& get() { return value; } };\n"
                        + "namespace a { namespace b { struct C { static int d(); }; } }\n"
                        + "int main() { Box<a::b::C> box; box.get().d(); a::b::C::d(); [&](int q) { return q; }(1); }\n"
                        + "void broken( { if (x. ",
        };
        for (String src : sources) {
            for (boolean isCpp : new boolean[] {true, false}) {
                for (int caret = 0; caret <= src.length(); caret++) {
                    try {
                        CppCompletionEngine.complete(src, caret, CppWorld.bare(isCpp));
                    } catch (RuntimeException e) {
                        throw new AssertionError("caret " + caret + " in: " + src.substring(0, caret), e);
                    }
                }
            }
        }
    }

    // ── Type arguments ──────────────────────────────────────────────────────

    @Test
    public void castArgumentsAreTypesOnly() {
        JavaCompletionEngine.Result r = cpp("#define LIMIT 3\n" + main("    double ratio = 0.5;\n    int n = static_cast<|"));
        assertNotNull(find(r, "int", Candidate.Kind.KEYWORD));
        assertNotNull(names(r).toString(), find(r, "Point"));
        assertNull(find(r, "ratio"));
        assertNull(find(r, "main"));
        assertNull(find(r, "LIMIT"));
        assertNull(find(r, "return"));
        r = cpp(main("    Point* p = nullptr;\n    auto q = reinterpret_cast<const Po|"));
        assertEquals("Point", r.items.get(0).name);
    }

    @Test
    public void templateArgumentsAreTypesOnly() {
        JavaCompletionEngine.Result r = cpp(main("    int points = 0;\n    std::vector<Po|"));
        assertNotNull(names(r).toString(), find(r, "Point"));
        assertNull(find(r, "points"));
        r = cpp("#include <map>\n" + main("    int size = 0;\n    std::map<int, |"));
        assertNotNull(find(r, "double", Candidate.Kind.KEYWORD));
        assertNull(find(r, "size"));
        assertNull(find(r, "main"));
    }

    @Test
    public void comparisonIsNotATemplateArgument() {
        JavaCompletionEngine.Result r = cpp(main("    int limit = 3;\n    int i = 0;\n    bool b = i < li|"));
        assertNotNull(find(r, "limit"));
    }

    @Test
    public void functionTemplateArguments() {
        JavaCompletionEngine.Result r = cpp("#include <memory>\n" + main("    int count = 0;\n    auto p = std::make_unique<|"));
        assertNotNull(names(r).toString(), find(r, "Point"));
        assertNull(find(r, "count"));
    }

    @Test
    public void sizeofTakesTypesAndVariables() {
        JavaCompletionEngine.Result r = cpp(main("    int buffer[16];\n    auto n = sizeof(|"));
        assertNotNull(find(r, "buffer"));
        assertNotNull(find(r, "Point"));
        assertNotNull(find(r, "long", Candidate.Kind.KEYWORD));
        assertNull(find(r, "main"));
        r = cpp(main("    int buffer[16];\n    auto n = alignof(|"));
        assertNull(find(r, "buffer"));
        assertNotNull(find(r, "Point"));
    }

    // ── goto ────────────────────────────────────────────────────────────────

    @Test
    public void gotoOffersTheLabelsOfTheFunction() {
        String src = "int other() {\nelsewhere:\n    return 0;\n}\n"
                + "int run(int mode) {\n"
                + "    struct Flags { unsigned bits : 3; };\n"
                + "retry:\n"
                + "    switch (mode) {\n        case 1: break;\n        default: break;\n    }\n"
                + "    int x = mode ? 1 : 2;\n"
                + "    if (x) goto |\n"
                + "    return 1;\n"
                + "cleanup:\n    return 0;\n}\n";
        JavaCompletionEngine.Result r = cpp(src);
        List<String> labels = names(r);
        Collections.sort(labels);
        assertEquals("[cleanup, retry]", labels.toString());
        assertEquals("label", r.items.get(0).typeText);
    }

    @Test
    public void gotoInsideALambdaOffersItsOwnLabels() {
        String src = "void run() {\nouter:\n"
                + "    auto f = [&](int n) mutable -> int {\n    inner:\n        goto |\n        return n;\n    };\n"
                + "after:\n    return;\n}\n";
        assertEquals("[inner]", names(cpp(src)).toString());
    }

    @Test
    public void gotoOutsideALambdaSkipsItsLabels() {
        String src = "void run() {\nouter:\n"
                + "    auto f = [] { hidden: return 1; };\n"
                + "    int a[2] { 1, 2 };\n"
                + "    goto |\n"
                + "after:\n    return;\n}\n";
        List<String> labels = names(cpp(src));
        Collections.sort(labels);
        assertEquals("[after, outer]", labels.toString());
    }

    @Test
    public void gotoOutsideAFunctionOffersNothing() {
        assertTrue(c("goto |").items.isEmpty());
    }

    // ── Static member functions ─────────────────────────────────────────────

    private static final String COUNTER = "class Counter {\npublic:\n"
            + "    static int instances;\n    int value;\n"
            + "    static Counter make();\n    void bump();\n    enum Kind { Small, Large };\n";

    @Test
    public void staticMemberFunctionSeesNoInstanceMembers() {
        JavaCompletionEngine.Result r = cpp(COUNTER + "    static void reset() {\n        |\n    }\n};\n");
        assertNotNull(names(r).toString(), find(r, "instances"));
        assertNotNull(find(r, "make"));
        assertNotNull(find(r, "Small"));
        assertNull(find(r, "value"));
        assertNull(find(r, "bump"));
        assertNull(find(r, "this", Candidate.Kind.KEYWORD));
    }

    @Test
    public void outOfLineStaticMemberFunction() {
        String src = COUNTER + "};\nCounter Counter::make() {\n    |\n}\n";
        JavaCompletionEngine.Result r = cpp(src);
        assertNotNull(names(r).toString(), find(r, "instances"));
        assertNull(find(r, "value"));
        assertNull(find(r, "this", Candidate.Kind.KEYWORD));
        assertTrue(cpp(COUNTER + "};\nCounter Counter::make() {\n    this->|\n}\n").items.isEmpty());
    }

    @Test
    public void objectMembersStillReachableInStaticFunction() {
        String src = COUNTER + "};\nCounter Counter::make() {\n    Counter c;\n    c.|\n}\n";
        JavaCompletionEngine.Result r = cpp(src);
        assertNotNull(names(r).toString(), find(r, "value"));
        assertNotNull(find(r, "bump"));
    }

    @Test
    public void ordinaryMemberFunctionSeesEverything() {
        String src = COUNTER + "};\nvoid Counter::bump() {\n    |\n}\n";
        JavaCompletionEngine.Result r = cpp(src);
        assertNotNull(find(r, "value"));
        assertNotNull(find(r, "instances"));
        assertNotNull(find(r, "this", Candidate.Kind.KEYWORD));
    }

    // ── Templates outside functions ─────────────────────────────────────────

    @Test
    public void topLevelSkeletons() {
        JavaCompletionEngine.Result r = cpp("#include <vector>\n|");
        assertNotNull(find(r, "fn", Candidate.Kind.TEMPLATE));
        assertNotNull(find(r, "tcls", Candidate.Kind.TEMPLATE));
        assertNotNull(find(r, "cls", Candidate.Kind.TEMPLATE));
        assertNotNull(find(r, "main", Candidate.Kind.TEMPLATE));
        assertNull(find(r, "fori", Candidate.Kind.TEMPLATE));
        assertNull(find(r, "cout", Candidate.Kind.TEMPLATE));
        assertNull(find(r, "meth", Candidate.Kind.TEMPLATE));
        r = c("|");
        assertNotNull(find(r, "fn", Candidate.Kind.TEMPLATE));
        assertNull(find(r, "tcls", Candidate.Kind.TEMPLATE));
    }

    @Test
    public void classBodySkeletons() {
        JavaCompletionEngine.Result r = cpp("class Widget {\npublic:\n    |\n};\n");
        Candidate ctor = find(r, "ctor", Candidate.Kind.TEMPLATE);
        assertNotNull(names(r).toString(), ctor);
        assertTrue(ctor.snippet, ctor.snippet.startsWith("Widget("));
        assertTrue(find(r, "dtor", Candidate.Kind.TEMPLATE).snippet.startsWith("~Widget()"));
        assertNotNull(find(r, "meth", Candidate.Kind.TEMPLATE));
        assertNull(find(r, "fori", Candidate.Kind.TEMPLATE));
        assertNull(find(r, "main", Candidate.Kind.TEMPLATE));
        assertNull(find(r, "fn", Candidate.Kind.TEMPLATE));
        r = c("struct point {\n    |\n};\n");
        assertNull(find(r, "ctor", Candidate.Kind.TEMPLATE));
        assertNull(find(r, "meth", Candidate.Kind.TEMPLATE));
    }

    // ── Accepting a suggestion ──────────────────────────────────────────────

    private static String accept(String marked, CppWorld world, String name, Candidate.Kind kind) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        JavaCompletionEngine.Result r = CppCompletionEngine.complete(text, caret, world);
        Candidate c = find(r, name, kind);
        assertNotNull(name + " missing in " + names(r), c);
        Insertion edit = Insertion.plan(text, c, caret, r.prefix.length(), false);
        String out = edit.applyTo(text);
        if (edit.snippet != null) out = out.substring(0, edit.caret) + "<" + edit.snippet + ">" + out.substring(edit.caret);
        return out;
    }

    @Test
    public void acceptingALibraryFunctionAddsTheInclude() {
        String out = accept("int main(void) {\n    prin|\n}\n", CppWorld.bare(false), "printf",
                Candidate.Kind.FUNCTION);
        assertEquals("#include <stdio.h>\n\nint main(void) {\n    printf()\n}\n", out);
        out = accept("#include <stdlib.h>\n\nint main(void) {\n    prin|\n}\n", CppWorld.bare(false), "printf",
                Candidate.Kind.FUNCTION);
        assertEquals("#include <stdio.h>\n#include <stdlib.h>\n\nint main(void) {\n    printf()\n}\n", out);
        out = accept("#include <stdio.h>\nint main(void) {\n    prin|\n}\n", CppWorld.bare(false), "printf",
                Candidate.Kind.FUNCTION);
        assertEquals("#include <stdio.h>\nint main(void) {\n    printf()\n}\n", out);
    }

    @Test
    public void acceptingInCppUsesCppHeaderAndQualifier() {
        String out = accept("#include <string>\nint main() {\n    vect|\n}\n", CppWorld.bare(true), "vector",
                Candidate.Kind.CLASS);
        assertTrue(out, out.startsWith("#include <string>\n#include <vector>\n"));
        assertTrue(out, out.contains("<std::vector<$1>$0>"));
    }

    @Test
    public void acceptingATemplateAddsItsHeader() {
        String out = accept("int main() {\n    cou|\n}\n", CppWorld.bare(true), "cout", Candidate.Kind.TEMPLATE);
        assertTrue(out, out.startsWith("#include <iostream>\n\nint main() {"));
        assertTrue(out, out.contains("std::cout << $1"));
    }

    @Test
    public void acceptingAProjectFunctionAddsAQuotedInclude() throws IOException {
        File root = temp.newFolder("p4");
        write(new File(root, "util.h"), "#pragma once\nint util_sum(int a, int b);\n");
        File main = new File(root, "main.c");
        write(main, "");
        CppWorld world = new CppWorld(false, main, root, Collections.<File>emptyList());
        String out = accept("#include <stdio.h>\n\nint main(void) {\n    util_s|\n}\n", world, "util_sum",
                Candidate.Kind.FUNCTION);
        assertEquals("#include <stdio.h>\n#include \"util.h\"\n\nint main(void) {\n    util_sum()\n}\n", out);
    }

    // ── Template parameters ─────────────────────────────────────────────────

    @Test
    public void templateParameterListOffersIntroducers() {
        JavaCompletionEngine.Result r = cpp("struct Point {};\nint counter;\ntemplate<|");
        assertEquals("[class, typename]", sortedFirst(r, 2));
        assertNotNull(find(r, "int", Candidate.Kind.KEYWORD));
        assertNull(find(r, "counter"));
        assertNull(find(r, "return"));
        r = cpp("int counter;\ntemplate<typename T, |");
        assertNotNull(find(r, "typename"));
        assertNull(find(r, "counter"));
        r = cpp("#include <cstddef>\nint counter;\ntemplate<typename T, std::si|");
        assertNotNull(names(r).toString(), find(r, "size_t"));
        r = cpp("struct Point {};\nint counter;\ntemplate<class T = Po|");
        assertNotNull(find(r, "Point"));
        assertNull(find(r, "counter"));
    }

    @Test
    public void templateParameterNameIsNamed() {
        for (String src : new String[] {"template<typename |", "template<class T|",
                "template<typename T, typename |", "template<class... Ts|", "template<int N|",
                "template<typename T, std::size_t N|"}) {
            JavaCompletionEngine.Result r = cpp(src);
            assertTrue(src + " -> " + names(r), r.items.isEmpty());
            assertFalse(r.focused);
        }
    }

    @Test
    public void decltypeTakesExpressions() {
        JavaCompletionEngine.Result r = cpp(main("    int counter = 0;\n    decltype(cou|"));
        assertNotNull(find(r, "counter"));
    }

    @Test
    public void templateArgumentAfterTemplateClassIsStillTypes() {
        JavaCompletionEngine.Result r = cpp("template<class T> struct Box {};\nint counter;\n"
                + "template<class T> void f() { Box<|> b; }\n");
        assertNull(find(r, "counter"));
        assertNotNull(find(r, "int", Candidate.Kind.KEYWORD));
    }

    private static String sortedFirst(JavaCompletionEngine.Result r, int n) {
        List<String> first = new ArrayList<>(names(r).subList(0, Math.min(n, r.items.size())));
        Collections.sort(first);
        return first.toString();
    }

    // ── Concepts ────────────────────────────────────────────────────────────

    private static final String CONCEPTS = "#include <concepts>\n"
            + "template<class T> concept Shape = requires(T t) { t.area(); };\n";

    @Test
    public void parserRecordsConcepts() {
        CppUnit unit = CppSourceParser.parse("namespace geo {\ntemplate<class T, class U> concept Similar = true;\n}\n"
                + "int after;\n");
        CppSymbol concept = null;
        for (CppSymbol sym : unit.symbols) {
            if (sym.name.equals("Similar")) concept = sym;
        }
        assertNotNull(concept);
        assertEquals(CppSymbol.Kind.CONCEPT, concept.kind);
        assertEquals("geo", concept.scope);
        assertEquals("[T, U]", concept.templateParams.toString());
        assertFalse(unit.find("after").isEmpty());
    }

    @Test
    public void conceptsAsConstrainedTemplateParameters() {
        JavaCompletionEngine.Result r = cpp(CONCEPTS + "template<Sh|");
        Candidate shape = find(r, "Shape");
        assertNotNull(names(r).toString(), shape);
        assertEquals(Candidate.Kind.INTERFACE, shape.kind);
        assertEquals("concept", shape.typeText);
        assertNull(shape.snippet);
        r = cpp(CONCEPTS + "template<typename T, std::integ|");
        assertNotNull(names(r).toString(), find(r, "integral"));
        r = cpp(CONCEPTS + "template<std::|");
        assertNotNull(names(r).toString(), find(r, "floating_point"));
        assertNull(find(r, "cout"));
        r = cpp(CONCEPTS + "template<integ|");
        Candidate integral = find(r, "integral");
        assertNotNull(names(r).toString(), integral);
        assertEquals("std::", integral.qualifier);
    }

    @Test
    public void constrainedParameterNameIsNamed() {
        for (String tail : new String[] {"template<std::integral T|", "template<Shape |",
                "template<std::same_as<int> U|", "template<Shape... Ts|"}) {
            JavaCompletionEngine.Result r = cpp(CONCEPTS + tail);
            assertTrue(tail + " -> " + names(r), r.items.isEmpty());
            assertFalse(r.focused);
        }
    }

    @Test
    public void conceptsAfterRequires() {
        JavaCompletionEngine.Result r = cpp(CONCEPTS + "template<class T>\nrequires std::|");
        Candidate integral = find(r, "integral");
        assertNotNull(names(r).toString(), integral);
        assertEquals("integral<$1>$0", integral.snippet);
        r = cpp(CONCEPTS + "template<class T>\nrequires Sh|");
        assertEquals("Shape", r.items.get(0).name);
        r = cpp(CONCEPTS + "template<class T>\nrequires std::integral<T> && std::copy|");
        assertNotNull(names(r).toString(), find(r, "copyable"));
        r = cpp(CONCEPTS + "template<class T>\nvoid f(T x) requires Sh|");
        assertNotNull(names(r).toString(), find(r, "Shape"));
        r = cpp(CONCEPTS + "template<class T> concept Number = std::integ|");
        assertNotNull(names(r).toString(), find(r, "integral"));
    }

    @Test
    public void afterTheClauseTheDeclarationGoesOn() {
        JavaCompletionEngine.Result r = cpp(CONCEPTS + "template<class T>\nrequires Shape<T>\nvoid f() {\n    Sh|\n}\n");
        assertNull(find(r, "Shape"));
    }

    @Test
    public void conceptsInAbbreviatedTemplates() {
        JavaCompletionEngine.Result r = cpp(CONCEPTS + "void draw(Sh|");
        assertNotNull(names(r).toString(), find(r, "Shape"));
        r = cpp(CONCEPTS + "void add(int a, std::integ|");
        assertNotNull(names(r).toString(), find(r, "integral"));
        r = cpp(CONCEPTS + "void add(int a, std::|");
        assertNotNull(names(r).toString(), find(r, "integral"));
        assertNull(find(r, "cout"));
        r = cpp(CONCEPTS + "int main() {\n    auto f = [](std::integ|\n}\n");
        assertNotNull(names(r).toString(), find(r, "integral"));
    }

    @Test
    public void autoFollowsAConceptInAParameter() {
        JavaCompletionEngine.Result r = cpp(CONCEPTS + "void add(std::integral |");
        assertEquals("[auto]", names(r).toString());
        r = cpp(CONCEPTS + "void add(std::integral au|");
        assertEquals("auto", r.items.get(0).name);
    }

    @Test
    public void conceptNameIsNamed() {
        JavaCompletionEngine.Result r = cpp("template<class T> concept Wid|");
        assertTrue(names(r).toString(), r.items.isEmpty());
        assertFalse(r.focused);
    }

    @Test
    public void conceptsAreNoValues() {
        JavaCompletionEngine.Result r = cpp(CONCEPTS + "int main() {\n    Sh|\n}\n");
        assertNull(find(r, "Shape"));
        r = cpp(CONCEPTS + "int main() {\n    auto x = std::integ|\n}\n");
        assertNull(find(r, "integral"));
        r = cpp(CONCEPTS + "int main() {\n    foo(std::integ|\n}\n");
        assertNull(find(r, "integral"));
        r = cpp(CONCEPTS + "int total = compute(Sh|");
        assertNull(find(r, "Shape"));
        r = cpp(CONCEPTS + "Sh|");
        assertNull(find(r, "Shape"));
    }

    @Test
    public void noConceptsInC() {
        JavaCompletionEngine.Result r = c("template<class T> concept Shape = 1;\nvoid f(Sh|");
        assertNull(find(r, "Shape"));
        r = c("void f(integ|");
        assertNull(find(r, "integral"));
    }

    @Test
    public void standardConceptsCarryTheirHeader() {
        JavaCompletionEngine.Result r = cpp("template<std::integ|");
        assertEquals("<concepts>", find(r, "integral").importName);
        r = cpp("template<std::input_it|");
        assertEquals("<iterator>", find(r, "input_iterator").importName);
        r = cpp("#include <vector>\ntemplate<std::ranges::|");
        Candidate range = find(r, "range");
        assertNotNull(names(r).toString(), range);
        assertEquals("<ranges>", range.importName);
        r = cpp("#include <ranges>\ntemplate<std::ranges::|");
        assertNull(find(r, "range").importName);
        r = cpp("#include <iterator>\ntemplate<std::integ|");
        assertNull(find(r, "integral").importName);
    }

    @Test
    public void acceptingAConceptAddsItsHeader() {
        String out = accept("#include <vector>\ntemplate<std::integ|", CppWorld.bare(true), "integral",
                Candidate.Kind.INTERFACE);
        assertEquals("#include <concepts>\n#include <vector>\ntemplate<std::integral", out);
    }

    @Test
    public void headerListHasConceptsAndRanges() {
        assertNotNull(find(cpp("#include <conc|"), "concepts"));
        assertNotNull(find(cpp("#include <rang|"), "ranges"));
    }

    // ── Template parameters as names ────────────────────────────────────────

    @Test
    public void typeParametersInTheFunctionBody() {
        JavaCompletionEngine.Result r = cpp("template<typename Elem, int Size>\nElem first(Elem* items) {\n    El|\n}\n");
        Candidate c = find(r, "Elem");
        assertNotNull(names(r).toString(), c);
        assertEquals(Candidate.Kind.TYPEDEF, c.kind);
        assertEquals("template parameter", c.typeText);
        r = cpp("template<typename Elem, int Size>\nElem first(Elem* items) {\n    int n = Si|\n}\n");
        Candidate size = find(r, "Size");
        assertNotNull(names(r).toString(), size);
        assertEquals(Candidate.Kind.PARAMETER, size.kind);
        assertEquals("int", size.typeText);
    }

    @Test
    public void typeParameterDeclaresAVariable() {
        JavaCompletionEngine.Result r = cpp("template<class T>\nvoid f() {\n    T val|\n}\n");
        assertTrue(names(r).toString(), r.items.isEmpty());
        r = cpp("template<class T>\nvoid f() {\n    const T& ref|\n}\n");
        assertTrue(names(r).toString(), r.items.isEmpty());
        r = cpp("template<class T>\nvoid f() {\n    typename T::value_type val|\n}\n");
        assertTrue(names(r).toString(), r.items.isEmpty());
    }

    @Test
    public void typeParametersInTheClassBody() {
        String src = "template<class Key, class Value, std::size_t Capacity>\nclass Cache {\n    Val|\n};\n";
        assertNotNull(names(cpp(src)).toString(), find(cpp(src), "Value"));
        src = "template<class Key, class Value, std::size_t Capacity>\nclass Cache {\n"
                + "    Value items[Cap|];\n};\n";
        Candidate cap = find(cpp(src), "Capacity");
        assertNotNull(names(cpp(src)).toString(), cap);
        assertEquals("std::size_t", cap.typeText);
        src = "template<class Key>\nclass Cache {\n    void put(Key k) {\n        Ke|\n    }\n};\n";
        assertNotNull(find(cpp(src), "Key"));
    }

    @Test
    public void typeParametersInTheDeclarationBeingWritten() {
        JavaCompletionEngine.Result r = cpp("template<class Item>\nvoid push(It|");
        assertNotNull(names(r).toString(), find(r, "Item"));
        r = cpp("template<class Item>\nIt|");
        assertNotNull(names(r).toString(), find(r, "Item"));
        r = cpp("template<class Item, class Alloc = It|");
        assertNotNull(names(r).toString(), find(r, "Item"));
        r = cpp("template<class Item, std::vector<It|");
        assertNotNull(names(r).toString(), find(r, "Item"));
    }

    @Test
    public void templateParametersInRequiresClauses() {
        JavaCompletionEngine.Result r = cpp(CONCEPTS + "template<class Item, int Count>\nrequires std::integral<It|");
        assertNotNull(names(r).toString(), find(r, "Item"));
        r = cpp(CONCEPTS + "template<class Item, int Count>\nrequires (Cou|");
        assertNotNull(names(r).toString(), find(r, "Count"));
        r = cpp(CONCEPTS + "template<class Item>\nvoid f(Item x) requires Shape<It|");
        assertNotNull(names(r).toString(), find(r, "Item"));
        r = cpp(CONCEPTS + "template<std::integral Num>\nNum twice(Num n) {\n    return n + Nu|\n}\n");
        assertNotNull(names(r).toString(), find(r, "Num"));
    }

    @Test
    public void parametersOfOtherTemplatesAreNotOffered() {
        JavaCompletionEngine.Result r = cpp("template<class Other>\nvoid g() {}\nint main() {\n    Oth|\n}\n");
        assertNull(find(r, "Other"));
        r = cpp("template<class Other>\nvoid g();\nvoid h() {\n    Oth|\n}\n");
        assertNull(find(r, "Other"));
    }

    @Test
    public void typeParameterReceiverOffersNothing() {
        JavaCompletionEngine.Result r = cpp("struct T2 { int z; };\ntemplate<class T>\nvoid f(T value) {\n    value.|\n}\n");
        assertTrue(names(r).toString(), r.items.isEmpty());
    }

    // ── Requires-expressions ────────────────────────────────────────────────

    private static final String REQ = CONCEPTS + "struct Point2 { int x; int y; };\n";

    @Test
    public void requiresExpressionParametersAreLocals() {
        JavaCompletionEngine.Result r = cpp(REQ + "template<class T, class U>\n"
                + "concept Addable = requires (T t, const U& u) { t + u; u|");
        Candidate u = find(r, "u");
        assertNotNull(names(r).toString(), u);
        assertEquals(Candidate.Kind.PARAMETER, u.kind);
        assertEquals("const U&", u.typeText);
        r = cpp(REQ + "template<class T>\nconcept Nested = requires (T t) { t; req|");
        assertNotNull(names(r).toString(), find(r, "requires", Candidate.Kind.KEYWORD));
    }

    @Test
    public void requiresParameterOfTemplateTypeHasNoMembers() {
        JavaCompletionEngine.Result r = cpp(REQ + "template<class T>\nconcept HasArea = requires (T t) { t.|");
        assertTrue(names(r).toString(), r.items.isEmpty());
    }

    @Test
    public void requiresParameterOfConcreteTypeHasMembers() {
        JavaCompletionEngine.Result r = cpp(REQ + "template<class T>\nconcept P = requires (Point2 p, T t) { p.| };\n");
        assertNotNull(names(r).toString(), find(r, "x"));
        r = cpp(REQ + "template<class T>\nconcept P = requires (const Point2* p) { { p->x } -> std::same_as<int>; p->| };\n");
        assertNotNull(names(r).toString(), find(r, "y"));
    }

    @Test
    public void compoundRequirementArrowOffersConcepts() {
        JavaCompletionEngine.Result r = cpp(REQ + "template<class T>\nconcept P = requires (T t) { { t + 1 } -> |");
        assertNotNull(names(r).toString(), find(r, "Shape"));
        assertNull(find(r, "Point2"));
        assertNull(find(r, "t"));
        r = cpp(REQ + "template<class T>\nconcept P = requires (T t) { { t + 1 } -> std::same|");
        assertNotNull(names(r).toString(), find(r, "same_as"));
        r = cpp(REQ + "template<class T>\nconcept P = requires (T t) { { t + 1 } -> std::|");
        assertNotNull(names(r).toString(), find(r, "convertible_to"));
        assertNull(find(r, "vector"));
    }

    @Test
    public void typenameRequirementOffersTypes() {
        JavaCompletionEngine.Result r = cpp(REQ + "template<class T>\nconcept P = requires { typename Po|");
        assertNotNull(names(r).toString(), find(r, "Point2"));
        r = cpp(REQ + "template<class Elem>\nconcept P = requires { typename El|");
        assertNotNull(names(r).toString(), find(r, "Elem"));
        r = cpp(REQ + "template<class T>\nconcept P = requires { typename T::| };\n");
        assertTrue(names(r).toString(), r.items.isEmpty());
    }

    @Test
    public void requiresParametersDoNotLeak() {
        JavaCompletionEngine.Result r = cpp(REQ + "template<class T>\nconcept P = requires (T secret) { secret; };\n"
                + "int main() {\n    sec|\n}\n");
        assertNull(find(r, "secret"));
    }

    private static void write(File f, String text) throws IOException {
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }
}
