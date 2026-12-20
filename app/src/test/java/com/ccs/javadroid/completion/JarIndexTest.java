package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Classes read from a jar, which is how the platform and Maven libraries
 * are known on the device.
 *
 * <p>The jar used is JUnit's own: it is certain to be on the classpath of a
 * test, and it has classes, interfaces, annotations and nested types.</p>
 */
public class JarIndexTest {

    private static JarIndex junit() throws Exception {
        File jar = new File(Test.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        assertTrue("expected JUnit to come from a jar, got " + jar, jar.isFile());
        JarIndex index = JarIndex.of(jar, false);
        assertNotNull(index);
        return index;
    }

    private static JavaCompletionEngine.Result at(String marked) throws Exception {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return JavaCompletionEngine.complete(text, caret, null,
                Collections.singletonList(junit()), false, JarIndexTest.class.getClassLoader());
    }

    private static Candidate find(JavaCompletionEngine.Result result, String name) {
        for (Candidate c : result.items) if (c.name.equals(name)) return c;
        return null;
    }

    @Test
    public void listsTheClassesAndPackagesOfTheJar() throws Exception {
        JarIndex index = junit();
        assertTrue(index.contains("org.junit.Assert"));
        assertTrue(index.hasPackage("org.junit.rules"));
        assertFalse(index.contains("org.junit.Missing"));
        List<String> simple = new ArrayList<>();
        for (JarIndex.Entry e : index.entries()) simple.add(e.simpleName);
        assertTrue(simple.contains("TemporaryFolder"));
    }

    @Test
    public void readsAClassWithItsMembersAndParameterTypes() throws Exception {
        TypeInfo assertions = junit().load("org.junit.Assert");
        assertNotNull(assertions);
        assertEquals(TypeInfo.Kind.CLASS, assertions.kind);
        boolean found = false;
        for (TypeInfo.Member m : assertions.members) {
            if (m.name.equals("assertTrue") && m.paramTypes.size() == 2) {
                found = true;
                assertTrue(m.isStatic());
                assertEquals("void", m.type);
                assertEquals("String", Types.display(m.paramTypes.get(0)));
            }
        }
        assertTrue(found);
        assertEquals(TypeInfo.Kind.ANNOTATION, junit().load("org.junit.Test").kind);
        assertEquals(TypeInfo.Kind.INTERFACE, junit().load("org.junit.rules.TestRule").kind);
        assertNull(junit().load("org.junit.Missing"));
    }

    @Test
    public void genericSignaturesSurvive() throws Exception {
        TypeInfo matcher = junit().load("org.junit.rules.ErrorCollector");
        assertNotNull(matcher);
        boolean generic = false;
        for (TypeInfo.Member m : matcher.members) {
            if (m.name.equals("checkSucceeds")) generic = m.type.equals("T");
        }
        assertTrue("<T> T checkSucceeds(Callable<T>) keeps its type variable", generic);
    }

    @Test
    public void aLibraryClassIsOfferedWithItsImport() throws Exception {
        Candidate folder = find(at("class A { void f() { TemporaryFo| } }"), "TemporaryFolder");
        assertNotNull(folder);
        assertEquals(Candidate.Kind.CLASS, folder.kind);
        assertEquals("org.junit.rules.TemporaryFolder", folder.importName);
    }

    @Test
    public void membersOfALibraryClassAreOfferedAfterADot() throws Exception {
        JavaCompletionEngine.Result r = at(
                "import org.junit.rules.TemporaryFolder;\n"
                + "class A { void f(TemporaryFolder temp) { temp.newF| } }");
        assertNotNull(find(r, "newFile"));
        assertNotNull(find(r, "newFolder"));
        JavaCompletionEngine.Result statics = at("import org.junit.Assert;\nclass A { void f() { Assert.assertE| } }");
        assertNotNull(find(statics, "assertEquals"));
    }

    @Test
    public void annotationsOfTheLibraryAreOfferedAfterAnAtSign() throws Exception {
        JavaCompletionEngine.Result r = at("class A {\n    @Befo|\n    void setUp() {}\n}");
        Candidate before = find(r, "Before");
        assertNotNull(before);
        assertEquals("org.junit.Before", before.importName);
        assertNull("a rule class is not an annotation", find(at("class A {\n    @Tempo|\n}"), "TemporaryFolder"));
    }

    @Test
    public void packagesOfTheLibraryCompleteInAnImport() throws Exception {
        JavaCompletionEngine.Result r = at("import org.junit.ru|\nclass A {}");
        assertNotNull(find(r, "rules"));
        assertNotNull(find(at("import org.junit.rules.Tempo|\nclass A {}"), "TemporaryFolder"));
    }
}
