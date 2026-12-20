package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Reading declarations out of source, including source that does not compile yet. */
public class SourceParserTest {

    private static final String APP =
            "package com.ccs.test;\n"
            + "import java.util.Random;\n"
            + "import java.util.*;\n"
            + "import static java.lang.Math.max;\n"
            + "public class App extends Base implements Runnable, Comparable<App> {\n"
            + "    private int id, total;\n"
            + "    protected final List<String> names = new ArrayList<>();\n"
            + "    public App(int id) { this.id = id; }\n"
            + "    public void setName(String name) { }\n"
            + "    public static <T> Map<String, T> index(List<T> items, int... more) { return null; }\n"
            + "    public int getId() { return id; }\n"
            + "    static class Inner { int depth; }\n"
            + "}\n";

    private static List<String> names(TypeInfo type, TypeInfo.Member.Kind kind) {
        List<String> out = new ArrayList<>();
        for (TypeInfo.Member m : type.members) if (m.kind == kind) out.add(m.name);
        return out;
    }

    private static TypeInfo.Member member(TypeInfo type, String name) {
        for (TypeInfo.Member m : type.members) if (m.name.equals(name)) return m;
        return null;
    }

    @Test
    public void readsTheHeaderOfTheFile() {
        SourceParser.ParsedFile file = SourceParser.parse(APP);
        assertEquals("com.ccs.test", file.packageName);
        assertTrue(file.imports.contains("java.util.Random"));
        assertTrue(file.imports.contains("java.util.*"));
        assertTrue(file.staticImports.contains("java.lang.Math.max"));
    }

    @Test
    public void aTypeDeclaredHereIsParsedAndOneThatIsNotIsNotClaimed() {
        SourceParser.ParsedFile file = SourceParser.parse(APP);
        TypeInfo app = file.byQualifiedName("com.ccs.test.App");
        assertNotNull(app);
        assertEquals("App", app.simpleName);
        assertEquals("Base", app.superType);
        assertEquals(2, app.interfaces.size());
        // The buffer must not answer for a library type it merely mentions.
        assertNull(file.byQualifiedName("com.ccs.test.Random"));
        assertNull(file.byQualifiedName("java.util.Random"));
    }

    @Test
    public void readsFieldsMethodsAndConstructors() {
        TypeInfo app = SourceParser.parse(APP).byQualifiedName("com.ccs.test.App");
        assertEquals(java.util.Arrays.asList("id", "total", "names"),
                names(app, TypeInfo.Member.Kind.FIELD));
        assertEquals(java.util.Arrays.asList("setName", "index", "getId"),
                names(app, TypeInfo.Member.Kind.METHOD));
        assertEquals(1, names(app, TypeInfo.Member.Kind.CONSTRUCTOR).size());

        assertEquals("int", member(app, "total").type);
        assertEquals("List<String>", member(app, "names").type);
        TypeInfo.Member index = member(app, "index");
        assertEquals("Map<String, T>", index.type);
        assertEquals(2, index.paramTypes.size());
        assertEquals("items", index.paramNames.get(0));
        assertTrue(index.varargs);
        assertTrue(java.lang.reflect.Modifier.isStatic(index.modifiers));
    }

    @Test
    public void nestedTypesAreListedUnderTheirOuterName() {
        SourceParser.ParsedFile file = SourceParser.parse(APP);
        TypeInfo inner = file.byQualifiedName("com.ccs.test.App.Inner");
        assertNotNull(inner);
        assertEquals("depth", inner.members.get(0).name);
    }

    @Test
    public void anEnumHasItsConstantsAndTheMethodsEveryEnumHas() {
        TypeInfo mode = SourceParser.parse(
                "enum Mode { FAST, SLOW(2) { }, OFF; int weight; Mode() {} Mode(int w) {} }")
                .byQualifiedName("Mode");
        assertNotNull(mode);
        assertEquals(TypeInfo.Kind.ENUM, mode.kind);
        assertEquals(java.util.Arrays.asList("FAST", "SLOW", "OFF"),
                names(mode, TypeInfo.Member.Kind.ENUM_CONSTANT));
        assertNotNull(member(mode, "values"));
        assertNotNull(member(mode, "valueOf"));
        assertNotNull(member(mode, "weight"));
    }

    @Test
    public void aRecordHasAnAccessorForEachComponent() {
        TypeInfo point = SourceParser.parse("record Point(int x, List<String> tags) { int sum() { return 0; } }")
                .byQualifiedName("Point");
        assertNotNull(point);
        assertEquals(TypeInfo.Kind.RECORD, point.kind);
        assertTrue(names(point, TypeInfo.Member.Kind.METHOD).contains("x"));
        assertTrue(names(point, TypeInfo.Member.Kind.METHOD).contains("tags"));
        assertTrue(names(point, TypeInfo.Member.Kind.METHOD).contains("sum"));
        assertEquals(1, names(point, TypeInfo.Member.Kind.CONSTRUCTOR).size());
    }

    @Test
    public void interfaceMembersArePublicWithoutSayingSo() {
        TypeInfo store = SourceParser.parse("interface Store { int SIZE = 1; String load(String key); }")
                .byQualifiedName("Store");
        assertEquals(TypeInfo.Kind.INTERFACE, store.kind);
        assertTrue(java.lang.reflect.Modifier.isPublic(member(store, "load").modifiers));
        assertTrue(java.lang.reflect.Modifier.isStatic(member(store, "SIZE").modifiers));
    }

    @Test
    public void methodBodiesAreNotMistakenForMembers() {
        TypeInfo a = SourceParser.parse(
                "class A { void f() { int local = 1; Runnable r = () -> { int deep; }; } int after; }")
                .byQualifiedName("A");
        assertEquals(java.util.Arrays.asList("after"), names(a, TypeInfo.Member.Kind.FIELD));
        assertFalse(names(a, TypeInfo.Member.Kind.FIELD).contains("local"));
    }

    @Test
    public void halfTypedCodeStillYieldsWhatIsThere() {
        // Completion runs on exactly this: a file with the statement under the caret unfinished.
        TypeInfo a = SourceParser.parse(
                "package p;\nimport java.util.\nclass A extends B {\n  int x;\n  void f() { foo(. \n  }\n  String name() { return")
                .byQualifiedName("p.A");
        assertNotNull(a);
        assertEquals("B", a.superType);
        assertNotNull(member(a, "x"));
        assertNotNull(member(a, "f"));
    }
}
