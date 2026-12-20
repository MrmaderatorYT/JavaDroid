package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.ccs.javadroid.completion.GradleScriptScanner.Declared;
import com.ccs.javadroid.completion.GradleScriptScanner.Place;
import com.ccs.javadroid.completion.GradleScriptScanner.Scan;
import com.ccs.javadroid.completion.GradleScriptScanner.Token;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Where the scanner says the caret is.
 *
 * <p>Each case is a piece of a build script with {@code |} where the caret is.
 * The chain of blocks is what every suggestion hangs on, so most of the cases
 * are about the ways a block can be opened; the rest are about what must not
 * be mistaken for code.</p>
 */
public class GradleScriptScannerTest {

    private static Scan groovy(String marked) {
        return scan(marked, false);
    }

    private static Scan kotlin(String marked) {
        return scan(marked, true);
    }

    private static Scan scan(String marked, boolean kotlin) {
        int caret = marked.indexOf('|');
        assertTrue("the script needs a | for the caret", caret >= 0);
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return GradleScriptScanner.scan(text, caret, kotlin);
    }

    private static List<String> chain(String... names) {
        return Arrays.asList(names);
    }

    private static List<String> texts(List<Token> tokens) {
        List<String> out = new ArrayList<>();
        for (Token t : tokens) out.add(t.text);
        return out;
    }

    private static Declared declared(Scan scan, String name) {
        for (Declared d : scan.declared) if (d.name.equals(name)) return d;
        return null;
    }

    // ── The chain of blocks ────────────────────────────────────────────────

    @Test
    public void topLevelHasNoBlocksAround() {
        Scan scan = groovy("plugins {\n    id 'java'\n}\n\nandr|\n");
        assertEquals(Place.CODE, scan.place);
        assertEquals(Collections.emptyList(), scan.chain);
        assertEquals("andr", scan.prefix);
    }

    @Test
    public void nestedBlocksFormTheChain() {
        Scan scan = groovy("android {\n    defaultConfig {\n        min|\n    }\n}\n");
        assertEquals(chain("android", "defaultConfig"), scan.chain);
        assertEquals("min", scan.prefix);
    }

    @Test
    public void closedBlocksAreLeftBehind() {
        assertEquals(chain("android"),
                groovy("android {\n    defaultConfig {\n    }\n    |\n}\n").chain);
        assertEquals(Collections.emptyList(),
                groovy("android {\n    defaultConfig {\n    }\n}\n|").chain);
    }

    @Test
    public void blocksOnOneLineCount() {
        assertEquals(chain("repositories", "maven"),
                groovy("repositories { maven { ur| } }").chain);
    }

    @Test
    public void aDottedHeadOpensEveryBlockItNames() {
        assertEquals(chain("android", "defaultConfig"),
                groovy("android.defaultConfig {\n    |\n}").chain);
        assertEquals(chain("android", "buildTypes", "release"),
                groovy("android.buildTypes.release {\n    |\n}").chain);
    }

    @Test
    public void aContainerCallNamesTheElement() {
        assertEquals(chain("android", "buildTypes", "release"),
                kotlin("android {\n    buildTypes {\n        getByName(\"release\") {\n            |\n").chain);
        assertEquals(chain("signingConfigs", "upload"),
                kotlin("signingConfigs {\n    create(\"upload\") {\n        |\n").chain);
        assertEquals(chain("buildTypes", "staging"),
                groovy("buildTypes {\n    register('staging') {\n        |\n").chain);
        assertEquals(chain("buildTypes", "release"),
                groovy("buildTypes {\n    named(\"release\") { | }\n}").chain);
    }

    @Test
    public void aTaskIsABlockOfTheTaskContainer() {
        assertEquals(chain("tasks", "hello"), groovy("task hello {\n    |\n}").chain);
        assertEquals(chain("tasks", "copyDocs"),
                groovy("task copyDocs(type: Copy) {\n    |\n}").chain);
        assertEquals(chain("tasks", "hello"),
                groovy("tasks.register('hello') {\n    |\n}").chain);
        assertEquals(chain("tasks", "hello", "doLast"),
                kotlin("tasks.register(\"hello\") {\n    doLast {\n        |\n").chain);
        assertEquals(chain("tasks", "test"),
                kotlin("tasks.named<Test>(\"test\") {\n    |\n}").chain);
        assertEquals(chain("tasks", "jar"), kotlin("tasks.jar {\n    |\n}").chain);
    }

    @Test
    public void tasksOfATypeAreNamedByWhatTheTypeUsuallyIs() {
        assertEquals(chain("tasks", "test"), kotlin("tasks.withType<Test> {\n    |\n}").chain);
        assertEquals(chain("tasks", "test"), groovy("tasks.withType(Test) {\n    |\n}").chain);
        assertEquals(chain("tasks", "compileJava", GradleScriptScanner.ANY),
                groovy("tasks.withType(JavaCompile).configureEach {\n    |\n}").chain);
        assertEquals(chain("tasks", "compileKotlin", GradleScriptScanner.ANY),
                kotlin("tasks.withType<KotlinCompile>().configureEach {\n    |\n}").chain);
        // A type nobody knows is still a task.
        assertEquals(chain("tasks", GradleScriptScanner.ANY),
                kotlin("tasks.withType<Sync> {\n    |\n}").chain);
    }

    @Test
    public void configureWithATypeIsTheExtensionOfThatType() {
        assertEquals(chain("java"), kotlin("configure<JavaPluginExtension> {\n    |\n}").chain);
    }

    @Test
    public void everyElementOfAContainerIsAWildcard() {
        assertEquals(chain("configurations", GradleScriptScanner.ANY),
                groovy("configurations.all {\n    |\n}").chain);
        assertEquals(chain("android", "buildTypes", GradleScriptScanner.ANY),
                kotlin("android {\n    buildTypes.configureEach {\n        |\n").chain);
    }

    @Test
    public void controlFlowDoesNotChangeTheBlock() {
        assertEquals(chain("android", "defaultConfig"),
                groovy("android {\n    defaultConfig {\n        if (flag) {\n            |\n").chain);
        assertEquals(chain("android"),
                groovy("android {\n    if (flag) {\n    } else {\n        |\n").chain);
        assertEquals(chain("dependencies"),
                kotlin("dependencies {\n    for (lib in libraries) {\n        |\n").chain);
        assertEquals(Collections.emptyList(),
                groovy("if (project.hasProperty('x')) {\n    |\n}").chain);
    }

    @Test
    public void scopeFunctionsDoNotChangeTheBlock() {
        assertEquals(chain("android"), kotlin("android.apply {\n    |\n}").chain);
    }

    @Test
    public void aFunctionBodyIsNobodysBlock() {
        assertEquals(chain(GradleScriptScanner.ANONYMOUS),
                groovy("def versionOf(name) {\n    |\n}").chain);
        assertEquals(chain(GradleScriptScanner.ANONYMOUS),
                kotlin("fun versionOf(name: String): String {\n    |\n}").chain);
    }

    @Test
    public void aBlockAssignedToANameIsNamedByWhatOpensIt() {
        assertEquals(chain("tasks", "copyDocs"),
                kotlin("val copyDocs by tasks.registering(Copy::class) {\n    |\n}").chain);
        assertEquals(chain("tasks", "hello"),
                kotlin("val hello = tasks.register(\"hello\") {\n    |\n}").chain);
    }

    @Test
    public void bracesInStringsAndCommentsAreNotBlocks() {
        Scan scan = groovy("android {\n    // }\n    /* } */\n    println \"}\"\n    println '{{'\n    min|\n}");
        assertEquals(chain("android"), scan.chain);
        assertEquals(Place.CODE, scan.place);
    }

    @Test
    public void bracesOfAnInterpolationAreNotBlocks() {
        assertEquals(chain("dependencies"),
                groovy("dependencies {\n    implementation \"a:b:${versions['b']}\"\n    impl|\n}").chain);
    }

    @Test
    public void aMissingClosingBraceKeepsTheBlockOpen() {
        Scan scan = groovy("android {\n    defaultConfig {\n        minSdk 24\n\n    buildTypes {\n        release {\n            min|");
        assertEquals(chain("android", "defaultConfig", "buildTypes", "release"), scan.chain);
    }

    @Test
    public void anExtraClosingBraceIsIgnored() {
        Scan scan = groovy("android {\n}\n}\n}\ndependencies {\n    impl|\n}");
        assertEquals(chain("dependencies"), scan.chain);
    }

    @Test
    public void everyBlockOfTheScriptIsRecorded() {
        Scan scan = groovy("android {\n    signingConfigs {\n        upload { }\n    }\n}\n|");
        assertTrue(scan.blocks.toString(),
                scan.blocks.contains(chain("android", "signingConfigs", "upload")));
        assertTrue(scan.blocks.contains(chain("android")));
    }

    // ── Strings, comments, numbers ─────────────────────────────────────────

    @Test
    public void aLineCommentIsNotCode() {
        assertEquals(Place.COMMENT, groovy("android {\n    // set the min|\n}").place);
        assertEquals(Place.COMMENT,
                groovy("dependencies {\n    implementation 'a:b:1' // tr|\n}").place);
        // The line after it is code again.
        assertEquals(Place.CODE, groovy("// note\nandr|").place);
    }

    @Test
    public void aBlockCommentIsNotCode() {
        assertEquals(Place.COMMENT, kotlin("/* first\n   second | third */\nplugins { }").place);
        assertEquals(Place.COMMENT, kotlin("/** unfinished\n * andr|").place);
        assertEquals(Place.CODE, kotlin("/* done */ andr|").place);
    }

    @Test
    public void anApostropheInACommentOpensNoString() {
        Scan scan = groovy("// don't touch\nandroid {\n    min|\n}");
        assertEquals(Place.CODE, scan.place);
        assertEquals(chain("android"), scan.chain);
    }

    @Test
    public void slashesInAStringOpenNoComment() {
        Scan inside = groovy("maven { url 'https://jit|' }");
        assertEquals(Place.STRING, inside.place);
        assertEquals("https://jit", inside.stringTyped);
        assertEquals(Place.CODE, groovy("maven { url 'https://jitpack.io' }\nrepo|").place);
    }

    @Test
    public void aStringKnowsItsQuoteAndWhatWasTyped() {
        String marked = "dependencies {\n    implementation 'com.google.code.gson:gs|'\n}";
        Scan scan = groovy(marked);
        assertEquals(Place.STRING, scan.place);
        assertEquals('\'', scan.stringQuote);
        assertEquals("com.google.code.gson:gs", scan.stringTyped);
        assertEquals(marked.indexOf('\'') + 1, scan.stringStart);
        assertEquals(chain("dependencies"), scan.chain);
        assertEquals(Arrays.asList("implementation"), texts(scan.statement));

        Scan dq = kotlin("dependencies {\n    implementation(\"junit|\")\n}");
        assertEquals('"', dq.stringQuote);
        assertEquals("junit", dq.stringTyped);
        assertEquals(Arrays.asList("implementation"), dq.callees);
    }

    @Test
    public void anEmptyStringIsStillAString() {
        Scan scan = groovy("plugins {\n    id '|'\n}");
        assertEquals(Place.STRING, scan.place);
        assertEquals("", scan.stringTyped);
        assertEquals(Arrays.asList("id"), texts(scan.statement));
    }

    @Test
    public void rightBeforeAndAfterAStringIsCode() {
        assertEquals(Place.CODE, groovy("plugins {\n    id |'java'\n}").place);
        assertEquals(Place.CODE, groovy("plugins {\n    id 'java'|\n}").place);
    }

    @Test
    public void anEscapedQuoteDoesNotEndTheString() {
        Scan scan = groovy("println 'it\\'s |'");
        assertEquals(Place.STRING, scan.place);
    }

    @Test
    public void anUnclosedStringEndsWithItsLine() {
        Scan scan = groovy("android {\n    defaultConfig {\n        versionName \"1.0\n        ver|\n    }\n}");
        assertEquals(Place.CODE, scan.place);
        assertEquals(chain("android", "defaultConfig"), scan.chain);
        assertEquals("ver", scan.prefix);
    }

    @Test
    public void aTripleQuotedStringSpansLines() {
        assertEquals(Place.STRING, groovy("def text = \"\"\"first\n  second |\n\"\"\"\n").place);
        assertEquals(Place.CODE, groovy("def text = '''first\n  second\n'''\nandr|").place);
    }

    @Test
    public void anInterpolationIsReadAsPartOfItsString() {
        Scan braces = groovy("def gsonVersion = '2'\ndependencies {\n    implementation \"g:a:${gson|}\"\n}");
        assertEquals(Place.STRING, braces.place);
        assertEquals("gson", braces.prefix);
        Scan bare = kotlin("dependencies {\n    implementation(\"g:a:$gson|\")\n}");
        assertEquals(Place.STRING, bare.place);
        assertEquals("gson", bare.prefix);
        assertEquals("g:a:$gson", bare.stringTyped);
    }

    @Test
    public void aNumberIsNotAName() {
        assertEquals(Place.NUMBER, groovy("android {\n    compileSdk 3|\n}").place);
        assertEquals(Place.NUMBER, kotlin("android {\n    compileSdk = 34|\n}").place);
        assertEquals(Place.NUMBER, groovy("version = 1.2|").place);
        // Digits inside a name are part of the name.
        Scan constant = groovy("sourceCompatibility JavaVersion.VERSION_1|");
        assertEquals(Place.CODE, constant.place);
        assertEquals("VERSION_1", constant.prefix);
        // And the space after a number is code again.
        assertEquals(Place.CODE, groovy("android {\n    compileSdk 34\n    |\n}").place);
    }

    // ── The statement around the caret ─────────────────────────────────────

    @Test
    public void theStatementIsWhatStandsBeforeTheWord() {
        Scan scan = groovy("dependencies {\n    implementation 'a:b:1'\n    testImplementation platform(pro|\n}");
        assertEquals(Arrays.asList("testImplementation", "platform", "("), texts(scan.statement));
        assertEquals(Arrays.asList("platform"), scan.callees);
        assertEquals("pro", scan.prefix);
        assertFalse(scan.startsLine);
    }

    @Test
    public void aNewLineStartsANewStatement() {
        Scan scan = groovy("android {\n    compileSdk 34\n    nam|\n}");
        assertTrue(scan.statement.isEmpty());
        assertTrue(scan.startsLine);
    }

    @Test
    public void aLineLeftOpenGoesOn() {
        Scan scan = kotlin("android {\n    namespace =\n        na|\n}");
        assertEquals(Arrays.asList("namespace", "="), texts(scan.statement));
        Scan call = kotlin("dependencies {\n    implementation(\n        pla|\n    )\n}");
        assertEquals(Arrays.asList("implementation"), call.callees);
    }

    @Test
    public void aDotChainIsOneStatement() {
        Scan scan = groovy("android {\n    compileOptions {\n        sourceCompatibility JavaVersion.VER|\n");
        assertEquals(Arrays.asList("sourceCompatibility", "JavaVersion", "."), texts(scan.statement));
        // A safe call is a dot like any other.
        Scan safe = kotlin("val x = project?.na|");
        List<String> statement = texts(safe.statement);
        assertEquals(".", statement.get(statement.size() - 1));
    }

    @Test
    public void nestedCallsAreListedOutermostFirst() {
        Scan scan = kotlin("dependencies {\n    implementation(kotlin(\"|\"))\n}");
        assertEquals(Arrays.asList("implementation", "kotlin"), scan.callees);
        assertEquals(Place.STRING, scan.place);
    }

    @Test
    public void whatFollowsTheWordIsReported() {
        assertEquals('{', groovy("andr| {\n}").after);
        assertEquals('\'', groovy("android {\n    nam| 'com.example'\n}").after);
        assertEquals('=', kotlin("android {\n    nam| = \"com.example\"\n}").after);
        assertEquals('(', kotlin("dependencies {\n    impl|(\"a:b:1\")\n}").after);
        assertEquals('\n', groovy("android {\n    nam|\n}").after);
        assertEquals('\n', groovy("android {\n    nam|").after);
    }

    @Test
    public void theRestOfTheWordIsCounted() {
        Scan scan = groovy("android {\n    defaultConfig {\n        minS|dkVersion 21\n    }\n}");
        assertEquals("minS", scan.prefix);
        assertEquals(9, scan.suffixLength);
        assertEquals('2', scan.after);
    }

    // ── What the script already says ───────────────────────────────────────

    @Test
    public void theOtherStatementsOfTheBlockArePresent() {
        Scan scan = groovy("group 'demo'\nandroid {\n    namespace 'x'\n    compileSdk 34\n"
                + "    defaultConfig {\n        minSdk 24\n    }\n    |\n}");
        assertTrue(scan.present.toString(), scan.present.contains("namespace"));
        assertTrue(scan.present.contains("compileSdk"));
        assertTrue(scan.present.contains("defaultConfig"));
        // Not what an inner or an outer block says.
        assertFalse(scan.present.contains("minSdk"));
        assertFalse(scan.present.contains("group"));
    }

    @Test
    public void statementsBelowTheCaretArePresentToo() {
        Scan scan = kotlin("android {\n    |\n    namespace = \"x\"\n}");
        assertTrue(scan.present.contains("namespace"));
    }

    @Test
    public void theStringsStatementsLeadWithArePresent() {
        Scan scan = groovy("plugins {\n    id 'java'\n    id 'application'\n    id '|'\n}");
        assertTrue(scan.presentStrings.toString(), scan.presentStrings.contains("java"));
        assertTrue(scan.presentStrings.contains("application"));
        Scan kts = kotlin("plugins {\n    id(\"java\")\n    id(\"|\")\n}");
        assertTrue(kts.presentStrings.contains("java"));
    }

    @Test
    public void theFormOfAStatementIsRecorded() {
        Scan scan = groovy("group = 'demo'\nversion '1.0'\nrepositories { }\nmavenCentral()\n|");
        assertEquals(GradleScriptScanner.Form.ASSIGN, form(scan, "group"));
        assertEquals(GradleScriptScanner.Form.SPACE, form(scan, "version"));
        assertEquals(GradleScriptScanner.Form.BLOCK, form(scan, "repositories"));
        assertEquals(GradleScriptScanner.Form.CALL, form(scan, "mavenCentral"));
    }

    private static GradleScriptScanner.Form form(Scan scan, String head) {
        for (GradleScriptScanner.Statement s : scan.statements) {
            if (s.head.equals(head)) return s.form;
        }
        throw new AssertionError("no statement starts with " + head);
    }

    @Test
    public void quoteStylesAreCounted() {
        Scan scan = groovy("plugins {\n    id 'java'\n    id 'application'\n}\ngroup = \"demo\"\n|");
        assertEquals(2, scan.singleQuoted);
        assertEquals(1, scan.doubleQuoted);
    }

    // ── Names the script introduces ────────────────────────────────────────

    @Test
    public void groovyVariablesAndExtraPropertiesAreDeclared() {
        Scan scan = groovy("def gsonVersion = '2.10.1'\n"
                + "ext.junitVersion = '4.13.2'\n"
                + "ext {\n    okhttpVersion = \"4.12.0\"\n    retries = 3\n}\n"
                + "String label = \"demo\"\n"
                + "def helper(x) { return x }\n|");
        assertEquals(Declared.Kind.VARIABLE, declared(scan, "gsonVersion").kind);
        assertEquals("'2.10.1'", declared(scan, "gsonVersion").value);
        assertEquals(Declared.Kind.EXTRA, declared(scan, "junitVersion").kind);
        assertEquals(Declared.Kind.EXTRA, declared(scan, "okhttpVersion").kind);
        assertEquals("\"4.12.0\"", declared(scan, "okhttpVersion").value);
        assertEquals("3", declared(scan, "retries").value);
        assertEquals(Declared.Kind.VARIABLE, declared(scan, "label").kind);
        assertEquals(Declared.Kind.FUNCTION, declared(scan, "helper").kind);
    }

    @Test
    public void kotlinVariablesAreDeclared() {
        Scan scan = kotlin("val gsonVersion = \"2.10.1\"\n"
                + "var retries = 3\n"
                + "val junitVersion: String by project\n"
                + "fun helper(x: String) = x\n|");
        assertEquals(Declared.Kind.VARIABLE, declared(scan, "gsonVersion").kind);
        assertEquals("\"2.10.1\"", declared(scan, "gsonVersion").value);
        assertEquals(Declared.Kind.VARIABLE, declared(scan, "retries").kind);
        assertNotNull(declared(scan, "junitVersion"));
        assertEquals(Declared.Kind.FUNCTION, declared(scan, "helper").kind);
    }

    @Test
    public void tasksAreDeclared() {
        Scan g = groovy("task hello {\n}\ntask copyDocs(type: Copy) { }\ntasks.register('world') { }\n|");
        assertEquals(Declared.Kind.TASK, declared(g, "hello").kind);
        assertEquals(Declared.Kind.TASK, declared(g, "copyDocs").kind);
        assertEquals(Declared.Kind.TASK, declared(g, "world").kind);
        Scan k = kotlin("tasks.register(\"world\") { }\nval copyDocs by tasks.registering(Copy::class)\n|");
        assertEquals(Declared.Kind.TASK, declared(k, "world").kind);
        assertNotNull(declared(k, "copyDocs"));
    }

    @Test
    public void aTypedDeclarationIsGroovyOnly() {
        // "String label" declares a variable in Groovy; in Kotlin two words in
        // a row are an infix call, and nothing is declared.
        assertNotNull(declared(groovy("String label = 'x'\n|"), "label"));
        assertNull(declared(kotlin("String label = \"x\"\n|"), "label"));
    }

    // ── Dialect details ────────────────────────────────────────────────────

    @Test
    public void aBacktickNameIsOneWordInKotlin() {
        String marked = "plugins {\n    `java-l|\n}";
        Scan scan = kotlin(marked);
        assertEquals(Place.CODE, scan.place);
        assertTrue(scan.backtick);
        assertFalse(scan.backtickClosed);
        // The name as typed, dash included; the replacement starts at the backtick.
        assertEquals("java-l", scan.prefix);
        assertEquals(marked.indexOf('`'), scan.prefixStart);
        assertEquals(chain("plugins"), scan.chain);

        Scan closed = kotlin("plugins {\n    `java-l|ibrary`\n}");
        assertTrue(closed.backtick);
        assertTrue(closed.backtickClosed);
        assertEquals('\n', closed.after);
    }

    @Test
    public void aFinishedBacktickNameIsBehindTheCaret() {
        Scan scan = kotlin("plugins {\n    `java-library`\n    ja|\n}");
        assertFalse(scan.backtick);
        assertEquals("ja", scan.prefix);
        assertTrue(scan.present.toString(), scan.present.contains("java-library"));
    }

    @Test
    public void aDollarIsNotPartOfAWord() {
        assertFalse(GradleScriptScanner.isWordPart('$'));
        assertFalse(GradleScriptScanner.isWordPart('-'));
        assertTrue(GradleScriptScanner.isWordPart('_'));
        assertTrue(GradleScriptScanner.isWordPart('7'));
    }

    // ── Nothing breaks it ──────────────────────────────────────────────────

    @Test
    public void anEmptyScriptScans() {
        Scan scan = groovy("|");
        assertEquals(Place.CODE, scan.place);
        assertEquals("", scan.prefix);
        assertTrue(scan.chain.isEmpty());
        assertTrue(scan.startsLine);
    }

    @Test
    public void aCaretOutsideTheTextIsBroughtBack() {
        assertEquals(Place.CODE, GradleScriptScanner.scan("android {", 500, false).place);
        assertEquals(Place.CODE, GradleScriptScanner.scan("android {", -3, true).place);
    }

    @Test
    public void everyCaretOfABrokenScriptScans() {
        String broken = "plugins { id 'java\n}}}\nandroid {{\n  x = [1, 2\n  y(\n  \"\"\"z ${a\n"
                + "task t(type: {\n/* open\n`b";
        for (int caret = 0; caret <= broken.length(); caret++) {
            assertNotNull(GradleScriptScanner.scan(broken, caret, false).place);
            assertNotNull(GradleScriptScanner.scan(broken, caret, true).place);
        }
    }
}
