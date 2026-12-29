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
import java.util.ArrayList;
import java.util.List;

/** Completion of pom.xml and build.xml. The caret is where the bar is. */
public class XmlCompletionEngineTest {

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static JavaCompletionEngine.Result at(XmlSchema schema, File dir, String text) {
        int caret = text.indexOf('|');
        return XmlCompletionEngine.complete(text.replace("|", ""), caret, schema, dir);
    }

    private static JavaCompletionEngine.Result pom(String inside) {
        return at(new MavenSchema(null), null, "<project>\n" + inside + "\n</project>");
    }

    private static JavaCompletionEngine.Result ant(String inside) {
        return at(new AntSchema(), null, "<project name=\"a\" default=\"run\">\n" + inside + "\n</project>");
    }

    private static List<String> names(JavaCompletionEngine.Result r) {
        List<String> out = new ArrayList<>();
        for (Candidate c : r.items) out.add(c.name);
        return out;
    }

    private static Candidate named(JavaCompletionEngine.Result r, String name) {
        for (Candidate c : r.items) if (c.name.equals(name)) return c;
        return null;
    }

    private static String accepted(String text, XmlSchema schema, String name) {
        int caret = text.indexOf('|');
        String source = text.replace("|", "");
        JavaCompletionEngine.Result r = XmlCompletionEngine.complete(source, caret, schema, null);
        Candidate c = named(r, name);
        assertNotNull(name + " not in " + names(r), c);
        Insertion edit = Insertion.plan(source, c, caret, r.prefix.length(), false);
        return edit.snippet != null
                ? source.substring(0, edit.start) + edit.snippet + source.substring(edit.end)
                : edit.applyTo(source);
    }

    // ── Maven ───────────────────────────────────────────────────────────────

    @Test
    public void elementsOfTheProject() {
        JavaCompletionEngine.Result r = pom("  <dep|");
        assertEquals("dependencies", r.items.get(0).name);
        assertTrue(names(r).contains("dependencyManagement"));
        assertFalse(names(r).contains("dependency"));
    }

    @Test
    public void aBareWordBecomesAnElement() {
        Candidate c = named(pom("  proper|"), "properties");
        assertEquals("<properties>\n    $0\n</properties>", c.snippet);
    }

    @Test
    public void anElementComesWithItsClosingTag() {
        assertEquals("<project><name>$0</name></project>",
                accepted("<project><na|</project>", new MavenSchema(null), "name"));
    }

    @Test
    public void whatIsThereOnceIsNotOfferedAgain() {
        List<String> names = names(pom("<build></build>\n<|"));
        assertFalse(names.contains("build"));
        assertTrue(names.contains("dependencies"));
        assertTrue(names(pom("<dependencies><dependency></dependency><|</dependencies>")).contains("dependency"));
    }

    @Test
    public void closingTagClosesWhatIsOpen() {
        assertEquals("<project><build></build>", accepted("<project><build></|", new MavenSchema(null), "build"));
        assertEquals("<project><build></build>", accepted("<project><build><|", new MavenSchema(null), "/build"));
    }

    @Test
    public void artifactsOfTheGroup() {
        List<String> names = names(pom("<dependencies><dependency><groupId>org.slf4j</groupId>"
                + "<artifactId>|</artifactId></dependency></dependencies>"));
        assertTrue(names.contains("slf4j-api"));
        assertFalse(names.contains("gson"));
    }

    @Test
    public void anyPartOfAGroupFindsIt() {
        assertTrue(names(pom("<dependencies><dependency><groupId>jupi|</groupId></dependency></dependencies>"))
                .contains("org.junit.jupiter"));
    }

    @Test
    public void aWholeDependencyByItsName() {
        Candidate c = named(pom("<dependencies>\n  jupiter|\n</dependencies>"), "org.junit.jupiter:junit-jupiter");
        assertNotNull(c);
        assertTrue(c.snippet, c.snippet.contains("<scope>test</scope>"));
        assertNull("Android libraries do not work in Maven",
                named(pom("<dependencies>\n  appcompat|\n</dependencies>"), "androidx.appcompat:appcompat"));
    }

    @Test
    public void scopesAndPhases() {
        assertEquals("test", pom("<dependencies><dependency><scope>|</scope></dependency></dependencies>")
                .items.get(0).name);
        assertEquals("package", pom("<build><plugins><plugin><executions><execution><phase>pa|</phase>")
                .items.get(0).name);
    }

    @Test
    public void goalsOfThePluginThatRunsThem() {
        assertEquals("[shade]", names(pom("<build><plugins><plugin><artifactId>maven-shade-plugin</artifactId>"
                + "<executions><execution><goals><goal>|</goal>")).toString());
    }

    @Test
    public void settingsOfThePlugin() {
        List<String> names = names(pom("<build><plugins><plugin><artifactId>maven-compiler-plugin</artifactId>"
                + "<configuration><|</configuration>"));
        assertTrue(names.contains("release"));
        assertFalse(names.contains("mainClass"));
    }

    @Test
    public void aCoordinateWrittenBelowStillCounts() {
        assertTrue(names(pom("<build><plugins><plugin><version>|</version>"
                + "<artifactId>maven-compiler-plugin</artifactId></plugin></plugins></build>")).contains("3.13.0"));
    }

    @Test
    public void ownPropertiesBetweenBraces() {
        String head = "<properties><junit.version>5.10.0</junit.version></properties>";
        JavaCompletionEngine.Result r = pom(head + "<dependencies><dependency><version>${ju|</version>");
        assertEquals("junit.version", r.items.get(0).name);
        assertEquals("junit.version}", r.items.get(0).insertText);
        assertEquals("5.10.0", r.items.get(0).typeText);
        assertEquals("junit.version", named(pom(head + "<version>${|}</version>"), "junit.version").insertText);
        assertTrue(names(pom(head + "<dependencies><dependency><version>|</version>")).contains("${junit.version}"));
    }

    @Test
    public void versionsThatAreDownloaded() throws Exception {
        assertTrue(folder.newFile("gson-2.10.1.jar").isFile());
        assertTrue(folder.newFile("gson-extras-1.0.jar").isFile());
        JavaCompletionEngine.Result r = at(new MavenSchema(folder.getRoot()), null,
                "<project><dependencies><dependency><artifactId>gson</artifactId><version>|</version>");
        assertEquals("[2.10.1]", names(r).toString());
    }

    @Test
    public void nothingInACommentOrInOrdinaryText() {
        assertTrue(pom("<!-- <dep| -->").items.isEmpty());
        assertTrue(pom("<description>a dep|</description>").items.isEmpty());
        assertTrue("a line break alone does not open the list", pom("  |").items.isEmpty());
    }

    // ── Ant ─────────────────────────────────────────────────────────────────

    @Test
    public void tasksInATarget() {
        JavaCompletionEngine.Result r = ant("<target name=\"c\"><jav|</target>");
        assertTrue(names(r).toString(), names(r).containsAll(java.util.Arrays.asList("javac", "java", "javadoc")));
        assertFalse(names(r).contains("target"));
    }

    @Test
    public void attributesNotYetWritten() {
        JavaCompletionEngine.Result r = ant("<target name=\"c\"><javac srcdir=\"src\" |/></target>");
        assertEquals("destdir", r.items.get(0).name);
        assertEquals("destdir=\"$1\"$0", r.items.get(0).snippet);
        assertFalse(names(r).contains("srcdir"));
    }

    @Test
    public void dependsNamesOtherTargets() {
        String targets = "<target name=\"init\"/><target name=\"compile\"/>";
        assertEquals("[init, compile]", names(ant(targets + "<target name=\"run\" depends=\"|\"/>")).toString());
        assertEquals("[init, compile]".replace("init, ", "init,"),
                names(ant(targets + "<target name=\"run\" depends=\"init,|\"/>")).toString());
    }

    @Test
    public void theDefaultTarget() {
        assertEquals("[run]", names(at(new AntSchema(), null,
                "<project default=\"|\">\n<target name=\"run\"/></project>")).toString());
    }

    @Test
    public void idsAndProperties() {
        assertEquals("[libs]", names(ant("<path id=\"libs\"/><target name=\"c\"><javac classpathref=\"|\"/></target>"))
                .toString());
        assertEquals("src.dir}", ant("<property name=\"src.dir\" value=\"src\"/>\n<target name=\"c\">"
                + "<javac srcdir=\"${sr|\"/>").items.get(0).insertText);
    }

    @Test
    public void directoriesOfTheProject() throws Exception {
        assertTrue(folder.newFolder("src").isDirectory());
        assertTrue(new File(folder.getRoot(), "src/main").mkdir());
        assertTrue(folder.newFile("readme.txt").isFile());
        assertEquals("[src]", names(at(new AntSchema(), folder.getRoot(),
                "<project><target><javac srcdir=\"|\"/>")).toString());
        assertEquals("[src/main]", names(at(new AntSchema(), folder.getRoot(),
                "<project><target><javac srcdir=\"src/|\"/>")).toString());
    }

    @Test
    public void ownMacros() {
        String macro = "<macrodef name=\"pack\"><attribute name=\"to\"/></macrodef>";
        assertTrue(names(ant(macro + "<target name=\"c\"><pa|")).contains("pack"));
        assertEquals("[to]", names(ant(macro + "<target name=\"c\"><pack |/>")).toString());
    }

    // ── Which file is which ─────────────────────────────────────────────────

    @Test
    public void onlyBuildFilesAreCompleted() {
        assertTrue(LanguageCompletions.schemaOf(new File("/p/pom.xml"), null, "") instanceof MavenSchema);
        assertTrue(LanguageCompletions.schemaOf(new File("/p/build.xml"), null, "") instanceof AntSchema);
        assertTrue(LanguageCompletions.schemaOf(new File("/p/tools.xml"), null,
                "<project default=\"all\"><target name=\"all\"/></project>") instanceof AntSchema);
        assertNull(LanguageCompletions.schemaOf(new File("/p/layout.xml"), null, "<LinearLayout/>"));
    }

    @Test
    public void anUnclosedQuoteDoesNotSwallowTheFile() {
        assertTrue(names(ant("<target name=\"c\">\n<mkdir dir=\"x\n<ja|\n</target>")).contains("javac"));
    }

    /** The editor's own parser needs Android; what trips it is a dollar or a brace left bare. */
    @Test
    public void everySnippetParses() {
        for (String text : new String[] {"<|", "<dependencies><|", "<build><plugins><|", "<dependencies>a|"}) {
            for (Candidate c : pom(text).items) parse(c);
        }
        for (String text : new String[] {"<|", "<target name=\"a\"><|", "<condition><|"}) {
            for (Candidate c : ant(text).items) parse(c);
        }
    }

    private static void parse(Candidate c) {
        if (c.snippet == null) return;
        String rest = c.snippet.replaceAll("\\$\\{\\d:[^{}]*\\}|\\$\\d|\\\\.", "");
        assertFalse(c.name + ": " + c.snippet, rest.contains("$") || rest.contains("}"));
    }
}
