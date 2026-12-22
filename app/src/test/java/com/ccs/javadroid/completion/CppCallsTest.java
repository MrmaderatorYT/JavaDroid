package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

/** The parameters of a C or C++ call, and what Alt+Enter offers there. */
public class CppCallsTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @After
    public void forget() {
        CppWorld.forgetCaches();
    }

    private static String without(String marked) {
        return marked.replaceFirst("\\|", "");
    }

    /** The overloads, the current parameter in brackets; those that do not fit start with a cross. */
    static String shown(ParameterInfo info) {
        if (info == null) return "none";
        StringBuilder sb = new StringBuilder();
        for (ParameterInfo.Signature s : info.signatures) {
            if (sb.length() > 0) sb.append(" / ");
            boolean fits = info.fits(s);
            sb.append(fits ? "" : "x").append(s.name).append('(');
            for (int i = 0; i < s.parameters.size(); i++) {
                boolean current = fits && info.currentIn(s) == i;
                sb.append(i > 0 ? ", " : "").append(current ? "[" : "").append(s.parameters.get(i)).append(current ? "]" : "");
            }
            sb.append(')');
        }
        return sb.toString();
    }

    private static String cpp(String marked) {
        return shown(CppParameterInfo.at(without(marked), marked.indexOf('|'), CppWorld.bare(true)));
    }

    private static String c(String marked) {
        return shown(CppParameterInfo.at(without(marked), marked.indexOf('|'), CppWorld.bare(false)));
    }

    private static final String DECLARED = "\nstruct Point {\n    Point(int x, int y);\n    Point(const Point& other);\n"
            + "    void move(int dx, int dy = 0);\n    static Point parse(const char* text);\n};\n"
            + "int area(int w, int h);\n#define MAX(a, b) ((a) > (b) ? (a) : (b))\n";

    @Test
    public void functionsAndMacros() {
        assertEquals("area([int w], int h)", cpp(DECLARED + "void f() { area(|); }"));
        assertEquals("area(int w, [int h])", cpp(DECLARED + "void f() { if (area(MAX(1, 2), |)) { } }"));
        assertEquals("MAX(a, [b])", cpp(DECLARED + "void f() { area(MAX(1, |), 2); }"));
        assertEquals("grouping", "area([int w], int h)", cpp(DECLARED + "void f() { area((1 + |2), 2); }"));
        assertEquals("comparisons are no template", "area(int w, [int h])",
                cpp(DECLARED + "void f(int a, int b) { area(a < b, a > |b); }"));
        assertEquals("none", cpp(DECLARED + "void f() { for (int i = 0; i < 2; |i++) { } }"));
        assertEquals("a comment", "none", cpp(DECLARED + "void f() { // area(|\n }"));
        assertEquals("a declaration", "none", cpp("int area(int w, |int h);"));
    }

    @Test
    public void membersAndConstructors() {
        assertEquals("move(int dx, [int dy])", cpp(DECLARED + "void f(Point* p) { p->move(1, |); }"));
        assertEquals("parse([const char* text])", cpp(DECLARED + "void f() { Point::parse(\"a, |b\"); }"));
        assertEquals("xPoint(const Point& other) / Point(int x, [int y])", cpp(DECLARED + "void f() { Point p(1, |); }"));
        assertEquals("xPoint(const Point& other) / Point(int x, [int y])",
                cpp(DECLARED + "void f() { auto p = new Point(1, |); }"));
    }

    @Test
    public void theStandardLibrary() {
        assertEquals("printf(const char* format, [...])", c("#include <stdio.h>\nvoid f() { printf(\"%d %d\", 1, |); }"));
        assertEquals("bound to the argument", "push_back([const int& value])",
                cpp("#include <vector>\nvoid f() { std::vector<int> v; v.push_back(|); }").replace("int&", "int&"));
    }

    // ── Alt+Enter ───────────────────────────────────────────────────────────

    private static String offered(String marked, CppWorld world, boolean header) {
        String text = without(marked);
        int caret = marked.indexOf('|');
        StringBuilder sb = new StringBuilder();
        for (Intentions.Intention i : CppIntentions.at(text, caret, caret, world, header)) {
            String after = i.applyTo(text);
            sb.append(i.kind).append(i.subject.isEmpty() ? "" : " " + i.subject).append(":\n")
                    .append(after, 0, i.caret).append('|').append(after.substring(i.caret)).append('\n');
        }
        return sb.toString();
    }

    private static String offered(String marked) {
        return offered(marked, CppWorld.bare(true), false);
    }

    /** One entry by its kind; trying to surround the line is offered nearly everywhere. */
    private static String only(String kind, String all) {
        for (String entry : all.split("(?m)^(?=[A-Z_]{6,}[ :])")) {
            if (entry.startsWith(kind)) return entry;
        }
        return "";
    }

    @Test
    public void anInclude() {
        assertEquals("ADD_INCLUDE <vector>:\n#include <vector>\n\nstd::vec|tor<int> v;\n", offered("std::vec|tor<int> v;"));
        assertEquals("", offered("#include <vector>\nstd::vec|tor<int> v;"));
        assertEquals("ADD_INCLUDE <stdio.h>:\n#include <stdio.h>\n\nvoid f(void) { put|s(\"\"); }\n",
                offered("void f(void) { put|s(\"\"); }", CppWorld.bare(false), false));
        assertEquals("REPLACE_WITH std::string:\n#include <string>\nstd::str|ing s;\n",
                offered("#include <string>\nstr|ing s;"));
    }

    @Test
    public void aFunctionToCreate() {
        assertEquals("CREATE_FUNCTION twice:\nint a;\n\nint twice(int x, const char* arg2) {\n    |return {};\n}\n\n"
                        + "// Uses it.\nvoid f(int x) {\n    int b = twice(x, \"\");\n}\n",
                only("CREATE", offered("int a;\n\n// Uses it.\nvoid f(int x) {\n    int b = tw|ice(x, \"\");\n}")));
        assertEquals("CREATE_FUNCTION go:\nvoid go() {\n    |\n}\n\nvoid f() {\n    go();\n}\n",
                only("CREATE", offered("void f() {\n    g|o();\n}")));
        assertEquals("CREATE_FUNCTION ok:\nbool ok() {\n    |return false;\n}\n\nvoid f() { if (ok()) { } }\n",
                only("CREATE", offered("void f() { if (o|k()) { } }")));
        assertEquals("a member of something", "", only("CREATE", offered("struct A {};\nvoid f(A a) { a.g|o(); }")));
        assertEquals("a variable", "", only("CREATE", offered("struct A {};\nvoid f() { A g|o(1); }")));
        assertEquals("it may be in there", "", only("CREATE", offered("#include \"lost.h\"\nvoid f() { g|o(); }")));
    }

    @Test
    public void aBodyToWrite() throws Exception {
        String shape = "class Shape {\npublic:\n    Shape(int w);\n    int ar|ea(int k = 1) const;\n    virtual void draw() = 0;\n};";
        assertEquals("DEFINE_FUNCTION area:\n" + without(shape)
                + "\n\nint Shape::area(int k) const {\n    |return {};\n}\n\n", offered(shape));
        assertEquals("DEFINE_FUNCTION Shape:\n" + without(shape) + "\n\nShape::Shape(int w) {\n    |\n}\n\n",
                offered(without(shape).replace("Shape(int", "Sha|pe(int")));
        assertEquals("abstract", "", offered(without(shape).replace("draw", "dr|aw")));
        assertEquals("in a header", "", offered(shape, CppWorld.bare(true), true));
        assertEquals("there is one", "", offered(shape + "\nint Shape::area(int k) const { return k; }"));

        File dir = temp.newFolder("project");
        File header = new File(dir, "a.h");
        Files.write(header.toPath(), "int one(int a);\n".getBytes(StandardCharsets.UTF_8));
        File main = new File(dir, "main.cpp");
        Files.write(main.toPath(), new byte[0]);
        CppWorld world = new CppWorld(true, main, dir, Collections.<File>emptyList());
        assertEquals("ADD_INCLUDE \"a.h\":\n#include \"a.h\"\n\nvoid f() { on|e(1); }\n",
                only("ADD", offered("void f() { on|e(1); }", world, false)));
    }

    @Test
    public void aTryAround() {
        assertEquals("SURROUND_TRY_CATCH:\n#include <iostream>\nvoid g();\nvoid f() {\n    try {\n        g();\n"
                        + "    } catch (const std::exception& e) {\n        |std::cerr << e.what() << std::endl;\n    }\n}\n",
                offered("#include <iostream>\nvoid g();\nvoid f() {\n    g|();\n}"));
        assertEquals("the variable is used below", "",
                offered("#include <iostream>\nint g();\nvoid f() {\n    int a =| g();\n    a++;\n}"));
        assertEquals("not a whole statement", "", offered("void g();\nvoid f() {\n    if (1|) {\n    g();\n    }\n}"));
    }
}
