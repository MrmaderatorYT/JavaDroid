package com.ccs.javadroid.analysis;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.ccs.javadroid.R;

import org.junit.Test;

import java.io.File;

/** What each rule reports, and above all what it leaves alone. */
public class RulesTest {

    private static final ProblemItem.Severity WARNING = ProblemItem.Severity.WARNING;
    private static final ProblemItem.Severity TIP = ProblemItem.Severity.INFO;

    /** The lines a message is reported on, each as its number and arguments. */
    private static String lines(int message, String source) {
        StringBuilder sb = new StringBuilder();
        for (ProblemItem p : StaticAnalyzer.analyzeSource(null, new File("T.java"), source)) {
            String id = "#" + message;
            if (p.message.equals(id) || p.message.startsWith(id + " ")) {
                sb.append(p.line).append(p.message.substring(id.length())).append(';');
            }
        }
        return sb.toString();
    }

    private static String warnings(String source) {
        StringBuilder sb = new StringBuilder();
        for (ProblemItem p : StaticAnalyzer.analyzeSource(null, new File("T.java"), source)) {
            if (p.severity != TIP) sb.append(p.line).append(p.message).append(';');
        }
        return sb.toString();
    }

    @Test
    public void ordinaryCodeHasNoWarnings() {
        assertEquals("", warnings("package a;\n\nimport java.util.List;\nimport java.io.*;\n\npublic class A {\n"
                + "    private String name;\n    private static final int[] SIZES = {1, 2, 300};\n\n"
                + "    public A(String name) {\n        this.name = name;\n    }\n\n"
                + "    public String getName() { return name; }\n\n"
                + "    static List<String> read(File file, String password) throws SQLException {\n"
                + "        System.out.println(\"a == b, {\" + SIZES.length);\n"
                + "        try (Reader in = new BufferedReader(new FileReader(file))) {\n"
                + "            Thread.sleep(10);\n        } catch (InterruptedException ignored) {}\n"
                + "        String secret = password;\n"
                + "        if (input.getText().toString().equals(secret)) return null;\n"
                + "        return new ArrayList<>();\n    }\n}\n"));
    }

    @Test
    public void unusedImports() {
        String source = "import java.util.List;\nimport java.util.Map;\nimport java.io.File;\nimport java.util.Set;\n"
                + "import java.util.List;\n/** See {@link File}. */\nclass A { List<String> a; String s = \"Map\"; }";
        assertEquals("2 java.util.Map;4 java.util.Set;", lines(R.string.sa_unused_import, source));
        assertEquals("on its own line", "5 java.util.List;", lines(R.string.sa_duplicate_import, source));
    }

    @Test
    public void unusedPrivateFields() {
        assertEquals("2 b;", lines(R.string.sa_unused_field, "class A {\n private int b;\n private int c = 1;\n"
                + " public int d;\n @Inject\n private Foo e;\n private final Foo f = new Foo(c);\n int g() { return f; }\n}"));
    }

    @Test
    public void aMethodWithOneUse() {
        String head = "class A {\n private int once() {\n  return 1;\n }\n int x = ";
        assertEquals("2 once;", lines(R.string.sa_inline_method, head + "once();\n}"));
        assertEquals("two uses", "", lines(R.string.sa_inline_method, head + "once() + once();\n}"));
        assertEquals("none at all", "", lines(R.string.sa_inline_method, head + "1;\n}"));
        assertEquals("others may call it", "", lines(R.string.sa_inline_method,
                (head + "once();\n}").replace("private ", "")));
    }

    @Test
    public void whatIsNotAMethod() {
        String source = "class A {\n A make() {\n  return Of(1);\n }\n private A() {\n }\n Foo f = new Foo(2);\n int Bad() { return 1; }\n}";
        assertEquals("8 Bad;", lines(R.string.sa_method_name_uppercase, source));
        assertEquals("", lines(R.string.sa_empty_method, source));
        assertEquals("1;", lines(R.string.sa_empty_method, "class A { \n}".replace("{ ", "{ void f() { }")
                .replace("class A { void", "void")));
        assertEquals("", lines(R.string.sa_empty_method, "class A {\n void f() {\n  // nothing yet\n }\n @Override\n void g() {}\n}"));
    }

    @Test
    public void aSwitchWithADefaultIsFine() {
        String body = "class A {\n void f() {\n  switch (x) {\n   case 1: break;\n   %s\n  }\n }\n}";
        assertEquals("", lines(R.string.sa_switch_no_default, String.format(body, "default: break;")));
        assertEquals("3;", lines(R.string.sa_switch_no_default, String.format(body, "// default: none")));
    }

    @Test
    public void handlersAndResources() {
        assertEquals("1;3;", lines(R.string.sa_empty_catch, "try { f(); } catch (IOException e) {}\n"
                + "try { f(); } catch (IOException ignored) {}\ntry { f(); } catch (IOException e) {\n}\n"
                + "try { f(); } catch (IOException e) { /* no matter */ }"));
        assertEquals("1;", lines(R.string.sa_resource_leak, "load(new FileInputStream(f));\n"
                + "InputStream a = new FileInputStream(f);\na.close();\nreturn new FileInputStream(f);\n"
                + "try (InputStream b = new FileInputStream(f);\n     InputStream c = new FileInputStream(g)) {\n}"));
    }

    @Test
    public void comparisons() {
        assertEquals("1;2;", lines(R.string.sa_string_equals, "if (a == \"b\") f();\nif (\"b\" != a) f();\n"
                + "f(\"a == b\");\nif (\"b\".equals(a) == c) f();\nchar q = '\"'; boolean r = q == s;"));
        assertEquals("1;", lines(R.string.sa_double_float_eq, "if (d == 0.5) f();\ndouble e = a == b ? 1 : 2;"));
    }

    @Test
    public void namesAndChains() {
        assertEquals("2;", lines(R.string.sa_redundant_this, "this.a = a;\nthis.a = b;"));
        assertEquals("", lines(R.string.sa_long_chain, "import a.b.c.d.e.f.G;\nint x = a.b.c.d.e.f.g;"));
        assertEquals("1 6;", lines(R.string.sa_long_chain, "a.b().c().d().e().f().g();"));
        assertEquals("", lines(R.string.sa_mutable_static, "static List<String> all() {\nstatic final List<String> A = f();"));
        assertEquals("1;", lines(R.string.sa_mutable_static, "static List<String> all = f();"));
        assertEquals("2 b;", lines(R.string.sa_final_local, "int a = 1;\nint b = 2;\na++;"));
        assertEquals("1 12345678901;", lines(R.string.sa_magic_number, "long a = 12345678901 + 1;\nf(\"42\");"));
    }

    @Test
    public void tasteIsAdviceAndNotAWarning() {
        for (ProblemItem p : StaticAnalyzer.analyzeSource(null, new File("T.java"),
                "class A { void f() { System.out.println(1); e.printStackTrace(); } }")) {
            assertEquals(p.message, TIP, p.severity);
        }
        assertFalse(warnings("class A { void f() { try { g(); } catch (Exception e) {} } }").isEmpty());
        assertTrue(WARNING != TIP);
    }

    @Test
    public void onlyCodeIsLookedAt() {
        JavaText text = new JavaText(("a(\"x // {\"); // b {\n/* c { */ d('\\'', \"\\\"{\");\n\"\"\"\n e {\n\"\"\" + f; /*\n g */ h").split("\n"));
        assertEquals("a(\"      \");       ", text.code[0]);
        assertEquals("          d('  ', \"   \");", text.code[1]);
        assertEquals("    ", text.code[3]);
        assertEquals("\"\"\" + f;   ", text.code[4]);
        assertEquals("      h", text.code[5]);
    }

    @Test
    public void namesAreCountedWhole() {
        NameUses names = new NameUses(new String[]{"int open = 1;", "reopen(open);", "open += 2;", "if (open == 3) --b;"});
        assertEquals(4, names.count("open"));
        assertEquals(2, names.lastWrite("open"));
        assertEquals(3, names.lastWrite("b"));
        assertEquals(-1, names.lastWrite("reopen"));
        assertEquals(0, names.count("int2"));
    }
}
