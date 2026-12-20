package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What is suggested at a caret of a build script, in what order, and what
 * accepting it writes.
 *
 * <p>Each case is a piece of a script with {@code |} where the caret is,
 * completed as a Groovy build script, a Kotlin one, or a settings script of
 * either dialect. The sections follow the questions the engine answers: which
 * block is this, how is the thing written in this dialect, what can stand
 * here as a value, what belongs inside these quotes, what has the script
 * itself named, and where must the list stay shut.</p>
 */
public class GradleCompletionEngineTest {

    private static JavaCompletionEngine.Result groovy(String marked) {
        return at(marked, false, false);
    }

    private static JavaCompletionEngine.Result kts(String marked) {
        return at(marked, true, false);
    }

    private static JavaCompletionEngine.Result settings(String marked) {
        return at(marked, false, true);
    }

    private static JavaCompletionEngine.Result settingsKts(String marked) {
        return at(marked, true, true);
    }

    private static JavaCompletionEngine.Result at(String marked, boolean kotlinDsl, boolean settings) {
        int caret = marked.indexOf('|');
        assertTrue("the script needs a | for the caret", caret >= 0);
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return GradleCompletionEngine.complete(text, caret, kotlinDsl, settings);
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

    private static Candidate find(JavaCompletionEngine.Result result, String name, Candidate.Kind kind) {
        for (Candidate c : result.items) if (c.name.equals(name) && c.kind == kind) return c;
        return null;
    }

    /** The suggestion, which has to be there. */
    private static Candidate need(JavaCompletionEngine.Result result, String name) {
        Candidate c = find(result, name);
        assertNotNull(name + " is missing from " + names(result), c);
        return c;
    }

    private static Candidate first(JavaCompletionEngine.Result result) {
        assertFalse("expected suggestions, got none", result.items.isEmpty());
        return result.items.get(0);
    }

    private static void assertOffers(JavaCompletionEngine.Result result, String... wanted) {
        List<String> names = names(result);
        for (String name : wanted) assertTrue(name + " is missing from " + names, names.contains(name));
    }

    private static void assertOmits(JavaCompletionEngine.Result result, String... unwanted) {
        List<String> names = names(result);
        for (String name : unwanted) assertFalse(name + " must not be in " + names, names.contains(name));
    }

    private static void assertBefore(JavaCompletionEngine.Result result, String earlier, String later) {
        List<String> names = names(result);
        int a = names.indexOf(earlier);
        int b = names.indexOf(later);
        assertTrue(earlier + " is missing from " + names, a >= 0);
        assertTrue(later + " is missing from " + names, b >= 0);
        assertTrue(earlier + " must come before " + later + " in " + names, a < b);
    }

    private static void assertNothing(JavaCompletionEngine.Result result) {
        assertTrue("expected no suggestions, got " + names(result), result.items.isEmpty());
        assertFalse(result.focused);
    }

    /** What accepting the suggestion writes: its snippet when it has one, its text otherwise. */
    private static String written(Candidate c) {
        return c.snippet != null ? c.snippet : c.insertText;
    }

    // ── 1. Which block the caret is in ─────────────────────────────────────

    @Test
    public void theTopOfABuildScriptOffersItsBlocks() {
        assertEquals("android", first(groovy("andr|")).name);
        assertEquals(Candidate.Kind.BLOCK, first(groovy("andr|")).kind);
        assertEquals("plugins", first(groovy("plu|")).name);
        assertEquals("dependencies", first(groovy("depe|")).name);
        assertEquals("repositories", first(kts("repo|")).name);
        assertEquals("application", first(kts("appl|")).name);
        assertOffers(groovy("ja|"), "java", "jar");
        assertOffers(groovy("s|"), "sourceSets", "subprojects");
        assertOffers(groovy("t|"), "tasks", "test");
        assertOffers(groovy("b|"), "buildscript");
        assertOffers(groovy("g|"), "group");
        assertOffers(groovy("v|"), "version");
    }

    @Test
    public void theTopOfABuildScriptDoesNotOfferWhatBelongsDeeper() {
        assertOmits(groovy("min|"), "minSdk", "minifyEnabled");
        assertOmits(groovy("impl|"), "implementation");
        assertOmits(groovy("maven|"), "mavenCentral");
        assertOmits(kts("names|"), "namespace");
        // Nor what belongs to a settings script.
        assertOmits(groovy("plu|"), "pluginManagement");
        assertOmits(groovy("inc|"), "include");
    }

    @Test
    public void theAndroidBlockOffersItsOwnContents() {
        JavaCompletionEngine.Result r = groovy("android {\n    |\n}");
        assertOffers(r, "namespace", "compileSdk", "defaultConfig", "buildTypes", "compileOptions",
                "buildFeatures", "signingConfigs", "sourceSets");
        assertEquals("defaultConfig", first(groovy("android {\n    defa|\n}")).name);
        assertEquals("buildTypes", first(kts("android {\n    buildT|\n}")).name);
    }

    @Test
    public void theBlocksOfAndroidOfferTheirs() {
        assertEquals("minSdk", first(groovy("android {\n    defaultConfig {\n        minS|\n    }\n}")).name);
        assertOffers(groovy("android {\n    defaultConfig {\n        |\n    }\n}"),
                "applicationId", "minSdk", "targetSdk", "versionCode", "versionName",
                "testInstrumentationRunner");
        assertEquals("minifyEnabled",
                first(groovy("android {\n    buildTypes {\n        release {\n            minif|\n")).name);
        assertOffers(groovy("android {\n    buildTypes {\n        release {\n            |\n        }\n    }\n}"),
                "minifyEnabled", "shrinkResources", "proguardFiles", "signingConfig");
        assertEquals("sourceCompatibility",
                first(groovy("android {\n    compileOptions {\n        sourceC|\n")).name);
        assertEquals("viewBinding", first(groovy("android {\n    buildFeatures {\n        viewB|\n")).name);
        assertEquals("jvmTarget", first(kts("android {\n    kotlinOptions {\n        jvm|\n")).name);
        assertOffers(kts("android {\n    signingConfigs {\n        create(\"release\") {\n            |\n        }\n    }\n}"),
                "storeFile", "storePassword", "keyAlias", "keyPassword");
        assertOffers(groovy("android {\n    buildTypes {\n        rel|\n    }\n}"), "release");
    }

    @Test
    public void aBlockDoesNotOfferItsSiblingsContents() {
        // minSdk is defaultConfig's, not a build type's.
        assertOmits(groovy("android {\n    compileOptions {\n        min|\n    }\n}"), "minifyEnabled");
        assertOmits(groovy("dependencies {\n    min|\n}"), "minSdk", "minifyEnabled");
        assertOmits(groovy("repositories {\n    impl|\n}"), "implementation");
    }

    @Test
    public void aDottedBlockIsTheSameBlock() {
        assertEquals("minSdk", first(groovy("android.defaultConfig {\n    minS|\n}")).name);
        assertEquals("minifyEnabled", first(groovy("android.buildTypes.release {\n    minif|\n}")).name);
        assertOffers(kts("tasks.test {\n    use|\n}"), "useJUnitPlatform");
    }

    @Test
    public void aDottedPathOffersTheBlocksMembers() {
        JavaCompletionEngine.Result r = groovy("android.defaultConfig.|");
        assertOffers(r, "minSdk", "targetSdk", "applicationId");
        assertTrue(r.focused);
        // After a dot a property is assigned, whatever the script does elsewhere.
        assertEquals("minSdk = ", written(need(groovy("android.defaultConfig.minS|"), "minSdk")));
        assertEquals("encoding", first(groovy("compileJava {\n    options.enc|\n}")).name);
        assertOffers(groovy("android {\n    sourceSets {\n        main {\n            java.src|\n"), "srcDirs", "srcDir");
    }

    @Test
    public void aNamedElementOfAContainerIsItsBlock() {
        assertEquals("isMinifyEnabled", first(kts(
                "android {\n    buildTypes {\n        getByName(\"release\") {\n            isMin|\n")).name);
        assertEquals("isMinifyEnabled", first(kts(
                "android {\n    buildTypes {\n        release {\n            minif|\n")).name);
        // A build type the model has never heard of is a build type all the same.
        assertEquals("minifyEnabled", first(groovy(
                "android {\n    buildTypes {\n        staging {\n            minif|\n")).name);
        assertEquals("dimension", first(kts(
                "android {\n    productFlavors {\n        create(\"paid\") {\n            dim|\n")).name);
    }

    @Test
    public void dependenciesOfferConfigurationsAndHelpers() {
        JavaCompletionEngine.Result r = groovy("dependencies {\n    |\n}");
        assertOffers(r, "implementation", "api", "compileOnly", "runtimeOnly", "annotationProcessor",
                "testImplementation", "testRuntimeOnly", "androidTestImplementation");
        assertEquals("implementation", first(groovy("dependencies {\n    impl|\n}")).name);
        assertOffers(groovy("dependencies {\n    impl|\n}"),
                "testImplementation", "debugImplementation", "androidTestImplementation");
        assertEquals("testImplementation", first(kts("dependencies {\n    testI|\n}")).name);
        assertEquals("annotationProcessor", first(groovy("dependencies {\n    annot|\n}")).name);
        // Camel humps reach the long ones.
        assertEquals("androidTestImplementation", first(groovy("dependencies {\n    aTI|\n}")).name);
        // The helpers stand where the dependency goes.
        assertEquals("project", first(groovy("dependencies {\n    implementation pro|\n}")).name);
        assertEquals("platform", first(kts("dependencies {\n    implementation(pla|)\n}")).name);
        assertOffers(groovy("dependencies {\n    implementation f|\n}"), "files", "fileTree");
        // And the closure of one dependency has its own words.
        assertEquals("exclude", first(groovy("dependencies {\n    implementation('a:b:1') {\n        excl|\n")).name);
        assertOffers(groovy("dependencies {\n    implementation('a:b:1') {\n        tr|\n"), "transitive");
    }

    @Test
    public void buildscriptDependenciesTakeAClasspath() {
        assertEquals("classpath", first(groovy("buildscript {\n    dependencies {\n        cl|\n")).name);
    }

    @Test
    public void repositoriesOfferTheKnownOnes() {
        JavaCompletionEngine.Result r = groovy("repositories {\n    |\n}");
        assertOffers(r, "google", "mavenCentral", "gradlePluginPortal", "mavenLocal", "maven");
        assertOffers(groovy("repositories {\n    ma|\n}"), "mavenCentral", "mavenLocal", "maven");
        assertEquals("google", first(kts("repositories {\n    goo|\n}")).name);
        assertEquals("url", first(groovy("repositories {\n    maven {\n        ur|\n")).name);
        // The same list wherever repositories are declared.
        assertEquals("mavenCentral", first(groovy("allprojects {\n    repositories {\n        mavenC|\n")).name);
        assertEquals("gradlePluginPortal",
                first(settings("pluginManagement {\n    repositories {\n        gradleP|\n")).name);
    }

    @Test
    public void theJavaAndApplicationBlocksOfferTheirs() {
        assertEquals("toolchain", first(groovy("java {\n    tool|\n}")).name);
        assertEquals(Candidate.Kind.BLOCK, first(groovy("java {\n    tool|\n}")).kind);
        assertEquals("languageVersion", first(kts("java {\n    toolchain {\n        lang|\n")).name);
        assertOffers(groovy("java {\n    with|\n}"), "withSourcesJar", "withJavadocJar");
        assertOffers(groovy("java {\n    |\n}"), "sourceCompatibility", "targetCompatibility", "toolchain");
        assertEquals("mainClass", first(groovy("application {\n    main|\n}")).name);
        assertEquals("mainClass", first(kts("application {\n    main|\n}")).name);
    }

    @Test
    public void sourceSetsOfferSetsAndDirectories() {
        assertOffers(groovy("sourceSets {\n    |\n}"), "main", "test");
        assertOffers(groovy("sourceSets {\n    main {\n        |\n    }\n}"), "java", "resources");
        assertOffers(groovy("sourceSets {\n    main {\n        java {\n            src|\n"), "srcDirs", "srcDir");
        assertOffers(kts("sourceSets {\n    main {\n        java {\n            src|\n"), "srcDirs", "srcDir");
    }

    @Test
    public void tasksOfferWhatTasksHave() {
        assertOffers(groovy("tasks.|"), "register", "named", "withType");
        assertOffers(kts("tasks {\n    reg|\n}"), "register");
        assertOffers(groovy("test {\n    use|\n}"), "useJUnitPlatform", "useJUnit");
        assertEquals("useJUnitPlatform", first(groovy("test {\n    useJUnitP|\n}")).name);
        assertOffers(kts("tasks.withType<Test> {\n    use|\n}"), "useJUnitPlatform");
        assertOffers(kts("tasks.named<Test>(\"test\") {\n    testL|\n}"), "testLogging");
        assertEquals("manifest", first(groovy("jar {\n    mani|\n}")).name);
        assertEquals("attributes", first(kts("tasks.jar {\n    manifest {\n        att|\n")).name);
        assertEquals("options", first(groovy("tasks.withType(JavaCompile).configureEach {\n    opt|\n}")).name);
        // Any task can be told what to do and what it needs first.
        assertOffers(groovy("task hello {\n    do|\n}"), "doLast", "doFirst");
        assertOffers(kts("tasks.register(\"hello\") {\n    dep|\n}"), "dependsOn");
    }

    @Test
    public void thePluginsBlockOffersOnlyWhatItAllows() {
        JavaCompletionEngine.Result r = groovy("plugins {\n    i|\n}");
        assertEquals("id", first(r).name);
        // Gradle rejects anything else in this block, so nothing else is offered.
        assertOmits(groovy("plugins {\n    d|\n}"), "def", "dependencies");
        assertOmits(groovy("plugins {\n    p|\n}"), "println", "project");
        assertOffers(kts("plugins {\n    ko|\n}"), "kotlin");
        assertOffers(kts("plugins {\n    al|\n}"), "alias");
    }

    @Test
    public void aSettingsScriptOffersItsOwnTopLevel() {
        assertEquals("pluginManagement", first(settings("plu|")).name);
        assertEquals("dependencyResolutionManagement", first(settings("depe|")).name);
        assertEquals("dependencyResolutionManagement", first(settingsKts("depe|")).name);
        assertEquals("rootProject.name", first(settings("roo|")).name);
        assertEquals("include", first(settings("inc|")).name);
        assertOffers(settingsKts("inc|"), "include", "includeBuild");
        assertOffers(settings("dependencyResolutionManagement {\n    rep|\n}"), "repositories", "repositoriesMode");
        assertOffers(settingsKts("dependencyResolutionManagement {\n    ver|\n}"), "versionCatalogs");
        assertOffers(settings("pluginManagement {\n    |\n}"), "repositories", "plugins");
    }

    @Test
    public void aSettingsScriptDoesNotOfferWhatBuildScriptsHave() {
        assertOmits(settings("andr|"), "android");
        assertOmits(settings("depe|"), "dependencies");
        assertOmits(settingsKts("appl|"), "application");
        assertOmits(settings("sourceS|"), "sourceSets");
    }

    @Test
    public void generalThingsAreOfferedBelowTheBlocksOwn() {
        JavaCompletionEngine.Result r = groovy("android {\n    defaultConfig {\n        pr|\n    }\n}");
        assertOffers(r, "proguardFiles", "println", "project");
        assertBefore(r, "proguardFiles", "println");
        assertBefore(r, "proguardFiles", "project");

        assertOffers(groovy("de|"), "def", "dependencies");
        assertBefore(groovy("de|"), "dependencies", "def");
        assertOffers(kts("va|"), "val", "var");
        assertOffers(groovy("i|"), "if");
        assertOffers(kts("fi|"), "file", "files", "fileTree");
        assertOffers(groovy("rootP|"), "rootProject");
        assertOffers(groovy("ex|"), "ext");
        assertOffers(groovy("task hello {\n    doLast {\n        prin|\n"), "println");
    }

    @Test
    public void theEnclosingBlocksAreOfferedBelowTheInnermost() {
        // defaultConfig was never closed, so both blocks are around the caret.
        JavaCompletionEngine.Result r = groovy(
                "android {\n    defaultConfig {\n        minSdk 24\n\n    buildTypes {\n        release {\n            min|");
        assertEquals("minifyEnabled", first(r).name);
        assertBefore(r, "minifyEnabled", "minSdk");
        // From inside a build type one can still start a block of android.
        assertOffers(groovy("android {\n    buildTypes {\n        release {\n            compileO|\n"),
                "compileOptions");
    }

    @Test
    public void anUnknownBlockOffersTheGeneralList() {
        JavaCompletionEngine.Result r = groovy("spotless {\n    java {\n        de|\n    }\n}");
        assertOffers(r, "def", "dependencies");
        assertOffers(groovy("spotless {\n    pr|\n}"), "println", "project");
        assertOffers(kts("detekt {\n    va|\n}"), "val");
        // And nothing at all while nothing is typed.
        assertNothing(groovy("spotless {\n    |\n}"));
    }

    @Test
    public void controlFlowKeepsTheBlock() {
        assertEquals("minSdk", first(groovy(
                "android {\n    defaultConfig {\n        if (project.hasProperty('x')) {\n            minS|\n")).name);
        assertEquals("android", first(groovy("if (project.hasProperty('android')) {\n    andr|\n}")).name);
    }

    @Test
    public void blocksThatConfigureProjectsOfferTheBuildScriptsOwnList() {
        assertEquals("repositories", first(groovy("subprojects {\n    repos|\n}")).name);
        assertEquals("dependencies", first(kts("allprojects {\n    depe|\n}")).name);
    }

    // ── 2. How it is written ───────────────────────────────────────────────

    @Test
    public void aBlockExpandsWithItsBraces() {
        Candidate android = first(groovy("andr|"));
        assertEquals("android {\n    $0\n}", android.snippet);
        assertEquals(" { }", android.tail);
        assertEquals("defaultConfig {\n    $0\n}", first(kts("android {\n    defa|\n}")).snippet);
    }

    @Test
    public void aBlockBeforeItsBraceIsOnlyRenamed() {
        Candidate android = first(groovy("andr| {\n}"));
        assertNull(android.snippet);
        assertEquals("android ", android.insertText);
        assertTrue(android.reopen);
        // Mid-word the rest is replaced, and the braces are left alone.
        JavaCompletionEngine.Result r = groovy("andr|oid {\n}");
        assertEquals(3, r.suffixLength);
        assertNull(first(r).snippet);
    }

    @Test
    public void aPropertyIsWrittenAsTheDialectAssigns() {
        String groovyBlock = "android {\n    defaultConfig {\n        targ|\n    }\n}";
        assertEquals("targetSdk ", written(need(groovy(groovyBlock), "targetSdk")));
        assertEquals("targetSdk = ", written(need(kts(groovyBlock), "targetSdk")));
        assertEquals("versionCode = ", written(need(kts("android {\n    defaultConfig {\n        versionC|\n"), "versionCode")));
    }

    @Test
    public void aGroovyPropertyFollowsTheScriptsOwnStyle() {
        // A script that assigns gets assignments.
        assertEquals("targetSdk = ", written(need(groovy(
                "group = 'demo'\nversion = '1.0'\nandroid {\n    defaultConfig {\n        targ|\n    }\n}"),
                "targetSdk")));
        // The block the caret is in says more than the rest of the script.
        assertEquals("targetSdk ", written(need(groovy(
                "group = 'demo'\nversion = '1.0'\nandroid {\n    defaultConfig {\n        minSdk 24\n        targ|\n    }\n}"),
                "targetSdk")));
        assertEquals("targetSdk = ", written(need(groovy(
                "group 'demo'\nandroid {\n    defaultConfig {\n        minSdk = 24\n        targ|\n    }\n}"),
                "targetSdk")));
    }

    @Test
    public void aStringPropertyBringsItsQuotes() {
        assertEquals("namespace '$0'", need(groovy("android {\n    names|\n}"), "namespace").snippet);
        assertEquals("namespace = \"$0\"", need(kts("android {\n    names|\n}"), "namespace").snippet);
        assertEquals("applicationId = \"$0\"",
                need(kts("android {\n    defaultConfig {\n        appl|\n"), "applicationId").snippet);
        assertEquals("rootProject.name = '$0'", first(settings("roo|")).snippet);
        assertEquals("rootProject.name = \"$0\"", first(settingsKts("roo|")).snippet);
    }

    @Test
    public void groovyQuotesFollowTheScript() {
        String single = "plugins {\n    id 'java'\n}\nandroid {\n    names|\n}";
        String doubled = "plugins {\n    id \"java\"\n    id \"application\"\n}\nandroid {\n    names|\n}";
        assertEquals("namespace '$0'", need(groovy(single), "namespace").snippet);
        assertEquals("namespace \"$0\"", need(groovy(doubled), "namespace").snippet);
        assertEquals("implementation \"$0\"", first(groovy(
                "group = \"demo\"\nversion = \"1\"\ndependencies {\n    impl|\n}")).snippet);
    }

    @Test
    public void aPropertyBeforeItsValueIsOnlyRenamed() {
        Candidate namespace = first(groovy("android {\n    names| 'com.example'\n}"));
        assertEquals("namespace", namespace.name);
        assertNull(namespace.snippet);
        assertEquals("namespace", namespace.insertText);

        JavaCompletionEngine.Result r = groovy("android {\n    defaultConfig {\n        minS|dkVersion 21\n    }\n}");
        assertEquals("minS", r.prefix);
        assertEquals(9, r.suffixLength);
        assertEquals("minSdk", first(r).insertText);
    }

    @Test
    public void aDependencyConfigurationOpensItsCoordinate() {
        assertEquals("implementation '$0'", first(groovy("dependencies {\n    impl|\n}")).snippet);
        assertEquals("implementation(\"$0\")", first(kts("dependencies {\n    impl|\n}")).snippet);
        assertEquals("testImplementation(\"$0\")", first(kts("dependencies {\n    testI|\n}")).snippet);
        assertEquals("classpath '$0'", first(groovy("buildscript {\n    dependencies {\n        cl|\n")).snippet);
        // Before an argument that is already there only the name changes.
        Candidate api = first(groovy("dependencies {\n    ap| 'a:b:1'\n}"));
        assertEquals("api", api.name);
        assertNull(api.snippet);
    }

    @Test
    public void callsAreWrittenAsCalls() {
        Candidate central = first(groovy("repositories {\n    mavenC|\n}"));
        assertTrue(central.call);
        assertFalse(central.hasParameters);
        assertEquals("mavenCentral", central.insertText);
        assertTrue(first(kts("repositories {\n    goo|\n}")).call);
        assertTrue(need(groovy("test {\n    useJUnitP|\n}"), "useJUnitPlatform").call);
        Candidate println = need(groovy("task hello {\n    doLast {\n        prin|\n"), "println");
        assertTrue(println.call);
        assertTrue(println.hasParameters);
    }

    @Test
    public void pluginsAreAppliedAsTheDialectWritesThem() {
        assertEquals("id '$0'", first(groovy("plugins {\n    i|\n}")).snippet);
        assertEquals("id(\"$0\")", first(kts("plugins {\n    i|\n}")).snippet);
        assertEquals("kotlin(\"$0\")", need(kts("plugins {\n    ko|\n}"), "kotlin").snippet);
        // After the id: its version, or not applying it.
        JavaCompletionEngine.Result after = groovy("plugins {\n    id 'com.android.application' |\n}");
        assertOffers(after, "version", "apply");
        assertEquals("version '$0'", need(after, "version").snippet);
        assertEquals("version \"$0\"", first(kts("plugins {\n    id(\"com.android.application\") v|\n}")).snippet);
    }

    @Test
    public void theRepositoryAddressIsWrittenAsTheDialectNeedsIt() {
        assertEquals("url '$0'", first(groovy("repositories {\n    maven {\n        ur|\n")).snippet);
        assertEquals("url = uri(\"$0\")", first(kts("repositories {\n    maven {\n        ur|\n")).snippet);
        Candidate maven = find(groovy("repositories {\n    mave|\n}"), "maven", Candidate.Kind.BLOCK);
        assertNotNull(maven);
        assertEquals("maven {\n    $0\n}", maven.snippet);
    }

    @Test
    public void kotlinOnlySpellingsStayInKotlin() {
        String buildType = "android {\n    buildTypes {\n        release {\n            ";
        assertOffers(kts(buildType + "isMin|"), "isMinifyEnabled");
        assertOmits(groovy(buildType + "isMin|"), "isMinifyEnabled");
        assertOmits(kts(buildType + "minif|"), "minifyEnabled");
        assertOffers(kts(buildType + "isShr|"), "isShrinkResources");

        assertOffers(kts("ext|"), "extra");
        assertOmits(groovy("ext|"), "extra");
        assertOffers(kts("va|"), "val", "var");
        assertOmits(groovy("va|"), "val", "var");
        assertOffers(kts("fu|"), "fun");
        assertOmits(groovy("fu|"), "fun");
        assertOffers(kts("lis|"), "listOf");
        assertOmits(groovy("lis|"), "listOf");
        assertOffers(kts("whe|"), "when");
        assertOmits(groovy("whe|"), "when");
        assertOffers(kts("plugins {\n    ja|\n}"), "java", "java-library");
        assertOmits(groovy("plugins {\n    ja|\n}"), "java", "java-library");
    }

    @Test
    public void groovyOnlySpellingsStayInGroovy() {
        assertOffers(groovy("de|"), "def");
        assertOmits(kts("de|"), "def");
        assertEquals("ext", find(groovy("ex|"), "ext").name);
        assertOmits(kts("ex|"), "ext");
        assertOffers(groovy("tas|"), "task");
        assertOmits(kts("swi|"), "switch");
        assertOffers(groovy("swi|"), "switch");
        // Groovy reaches a task by its bare name; Kotlin has to go through tasks.
        assertEquals("test {\n    $0\n}", find(groovy("tes|"), "test", Candidate.Kind.BLOCK).snippet);
        assertEquals("tasks.test {\n    $0\n}", find(kts("tes|"), "test", Candidate.Kind.BLOCK).snippet);
        assertEquals("tasks.jar {\n    $0\n}", find(kts("ja|"), "jar", Candidate.Kind.BLOCK).snippet);
    }

    @Test
    public void aKotlinPluginAccessorIsQuotedWhenItsNameNeedsIt() {
        assertEquals("`java-library`", need(kts("plugins {\n    java|\n}"), "java-library").insertText);
        assertEquals("java", need(kts("plugins {\n    java|\n}"), "java").insertText);
        // Typed inside the backticks, the whole quoted name is replaced.
        String marked = "plugins {\n    `java-l|\n}";
        JavaCompletionEngine.Result r = kts(marked);
        Candidate library = need(r, "java-library");
        assertEquals("`java-library`", library.insertText);
        assertEquals(marked.indexOf('`'), library.replaceFrom);
        assertOmits(r, "java", "id");
    }

    @Test
    public void whatHasBeenReplacedIsOfferedLast() {
        JavaCompletionEngine.Result r = groovy("android {\n    defaultConfig {\n        minSdk|\n    }\n}");
        assertEquals("minSdk", first(r).name);
        Candidate old = need(r, "minSdkVersion");
        assertTrue(old.deprecated);
        // Even when the old name is the better match for what was typed.
        JavaCompletionEngine.Result exact = groovy("android {\n    compileSdkVersion|\n}");
        assertTrue(need(exact, "compileSdkVersion").deprecated);
        assertBefore(groovy("android {\n    compileS|\n}"), "compileSdk", "compileSdkVersion");
        assertBefore(groovy("application {\n    mainC|\n}"), "mainClass", "mainClassName");
        assertBefore(groovy("dependencies {\n    comp|\n}"), "compileOnly", "compile");
    }

    // ── 3. Values that can be listed ───────────────────────────────────────

    @Test
    public void javaVersionsAreOfferedWhereOneIsExpected() {
        JavaCompletionEngine.Result open = groovy("android {\n    compileOptions {\n        sourceCompatibility |\n");
        assertOffers(open, "JavaVersion.VERSION_17", "JavaVersion.VERSION_1_8", "JavaVersion.VERSION_11",
                "JavaVersion.VERSION_21");
        assertEquals("JavaVersion.VERSION_17", need(open, "JavaVersion.VERSION_17").insertText);
        // The ones people actually pick come first.
        assertBefore(open, "JavaVersion.VERSION_17", "JavaVersion.VERSION_1_9");

        JavaCompletionEngine.Result typed = kts("java {\n    sourceCompatibility = Java|\n}");
        assertOffers(typed, "JavaVersion.VERSION_17", "JavaVersion");
        assertEquals("JavaVersion.VERSION_17",
                first(groovy("android {\n    compileOptions {\n        targetCompatibility JV17|\n")).name);
    }

    @Test
    public void theConstantsOfATypeFollowItsDot() {
        JavaCompletionEngine.Result r = groovy("android {\n    compileOptions {\n        sourceCompatibility JavaVersion.|\n");
        assertOffers(r, "VERSION_1_8", "VERSION_11", "VERSION_17", "VERSION_21");
        assertTrue(r.focused);
        assertEquals(Candidate.Kind.ENUM_CONSTANT, first(r).kind);
        assertEquals("VERSION_17", first(kts("java {\n    targetCompatibility = JavaVersion.V17|\n}")).name);
        assertOffers(settings("dependencyResolutionManagement {\n    repositoriesMode.set(RepositoriesMode.|)\n}"),
                "FAIL_ON_PROJECT_REPOS", "PREFER_SETTINGS");
        assertOffers(kts("tasks.jar {\n    duplicatesStrategy = DuplicatesStrategy.|\n}"), "EXCLUDE", "INCLUDE");
        // The dot of something unknown offers nothing.
        assertNothing(groovy("def x = Foo.|"));
        assertNothing(groovy("foo().ba|"));
    }

    @Test
    public void aToolchainVersionIsWrittenThroughItsFactory() {
        JavaCompletionEngine.Result r = kts("java {\n    toolchain {\n        languageVersion = |\n    }\n}");
        assertEquals("JavaLanguageVersion.of", first(r).name);
        assertEquals("JavaLanguageVersion.of($0)", first(r).snippet);
        assertEquals("JavaLanguageVersion.of",
                first(groovy("java {\n    toolchain {\n        languageVersion.set(Jav|)\n    }\n}")).name);
        assertOffers(groovy("def v = JavaLanguageVersion.|"), "of");
    }

    @Test
    public void booleansAreOfferedWhereOneIsExpected() {
        JavaCompletionEngine.Result r = groovy("android {\n    buildTypes {\n        release {\n            minifyEnabled |\n");
        assertEquals(Arrays.asList("true", "false"), names(r));
        assertEquals("true", first(groovy("android {\n    buildFeatures {\n        viewBinding tr|\n")).name);
        assertEquals("false", first(kts(
                "android {\n    buildTypes {\n        release {\n            isMinifyEnabled = fa|\n")).name);
        assertEquals(Arrays.asList("true", "false"),
                names(kts("android {\n    buildFeatures {\n        compose = |\n")));
    }

    @Test
    public void theKotlinTargetIsOneOfAFewStrings() {
        JavaCompletionEngine.Result r = groovy("android {\n    kotlinOptions {\n        jvmTarget = |\n");
        assertEquals(Arrays.asList("'1.8'", "'11'", "'17'", "'21'"), names(r));
        assertEquals(Arrays.asList("\"1.8\"", "\"11\"", "\"17\"", "\"21\""),
                names(kts("android {\n    kotlinOptions {\n        jvmTarget = |\n")));
        // Inside the quotes the same values, without them.
        JavaCompletionEngine.Result inside = groovy("android {\n    kotlinOptions {\n        jvmTarget = '1|'\n");
        assertEquals(Arrays.asList("1.8", "11", "17"), names(inside));
        // The newer compilerOptions takes a constant instead.
        assertOffers(kts("kotlin {\n    compilerOptions {\n        jvmTarget = |\n"), "JvmTarget.JVM_17");
    }

    @Test
    public void aSigningConfigIsOneTheScriptDeclares() {
        String script = "android {\n    signingConfigs {\n        upload {\n        }\n    }\n"
                + "    buildTypes {\n        release {\n            signingConfig |\n        }\n    }\n}";
        assertOffers(groovy(script), "signingConfigs.upload", "signingConfigs.debug");
        assertBefore(groovy(script), "signingConfigs.upload", "signingConfigs.debug");
        assertOffers(kts("android {\n    signingConfigs {\n        create(\"upload\") { }\n    }\n"
                        + "    buildTypes {\n        release {\n            signingConfig = |\n"),
                "signingConfigs.getByName(\"upload\")");
    }

    @Test
    public void valuesThatCannotBeListedOfferNothingUntilTyped() {
        assertNothing(groovy("android {\n    defaultConfig {\n        versionName |\n"));
        assertNothing(groovy("android {\n    compileSdk |\n}"));
        assertNothing(kts("android {\n    namespace = |\n}"));
        assertNothing(groovy("def x = |"));
    }

    @Test
    public void applyTakesANamedArgument() {
        JavaCompletionEngine.Result r = groovy("apply |");
        assertEquals(Arrays.asList("plugin", "from"), names(r));
        assertEquals("plugin: '$0'", first(groovy("apply pl|")).snippet);
        assertOffers(kts("apply(pl|)"), "plugin");
        assertEquals("plugin = \"$0\"", need(kts("apply(pl|)"), "plugin").snippet);
    }

    // ── 4. Inside quotes ───────────────────────────────────────────────────

    @Test
    public void pluginIdsAreOfferedInsideThePluginsBlock() {
        String marked = "plugins {\n    id '|'\n}";
        JavaCompletionEngine.Result r = groovy(marked);
        assertOffers(r, "java", "application", "java-library", "com.android.application",
                "com.android.library", "org.jetbrains.kotlin.jvm", "org.jetbrains.kotlin.android");
        assertTrue(r.focused);
        assertEquals("", r.prefix);
        // Everything typed between the quotes is replaced, dots and dashes included.
        int start = marked.indexOf('\'') + 1;
        for (Candidate c : r.items) {
            assertEquals(c.name, start, c.replaceFrom);
            assertNull(c.snippet);
            assertEquals(c.name, c.insertText);
        }
    }

    @Test
    public void pluginIdsMatchOnAnyPart() {
        JavaCompletionEngine.Result r = groovy("plugins {\n    id 'com.and|'\n}");
        assertEquals("com.and", r.prefix);
        assertOffers(r, "com.android.application", "com.android.library");
        assertOmits(r, "java", "org.jetbrains.kotlin.jvm");
        for (Candidate c : r.items) assertNotNull(c.name, c.match);

        assertOffers(kts("plugins {\n    id(\"kotlin|\")\n}"),
                "org.jetbrains.kotlin.jvm", "org.jetbrains.kotlin.android");
        assertOffers(kts("plugins {\n    id(\"appl|\")\n}"), "application", "com.android.application");
        assertEquals("application", first(kts("plugins {\n    id(\"appl|\")\n}")).name);
        assertOffers(groovy("plugins {\n    id 'java-l|'\n}"), "java-library");
    }

    @Test
    public void currentPluginIdsComeBeforeTheOnesTheyReplaced() {
        JavaCompletionEngine.Result r = kts("plugins {\n    id(\"kotlin|\")\n}");
        assertBefore(r, "org.jetbrains.kotlin.android", "kotlin-android");
        assertTrue(need(r, "kotlin-android").deprecated);
    }

    @Test
    public void aPluginAlreadyAppliedIsOfferedLast() {
        JavaCompletionEngine.Result r = groovy("plugins {\n    id 'java'\n    id 'ja|'\n}");
        List<String> names = names(r);
        assertEquals("java", names.get(names.size() - 1));
        assertEquals("java-library", names.get(0));
    }

    @Test
    public void pluginIdsAreOfferedWhereverAPluginIsApplied() {
        assertOffers(groovy("apply plugin: 'com.and|'"), "com.android.application");
        assertOffers(groovy("apply plugin: \"ja|\""), "java", "java-library");
        assertOffers(kts("apply(plugin = \"ja|\")"), "java", "java-library");
        assertOffers(settings("pluginManagement {\n    plugins {\n        id 'org.jet|'\n"),
                "org.jetbrains.kotlin.jvm");
        assertOffers(settings("plugins {\n    id 'foojay|'\n}"),
                "org.gradle.toolchains.foojay-resolver-convention");
    }

    @Test
    public void kotlinShorthandsTakeTheirShortNames() {
        assertOffers(kts("plugins {\n    kotlin(\"|\")\n}"), "jvm", "android", "kapt");
        assertOffers(kts("dependencies {\n    implementation(kotlin(\"|\"))\n}"), "stdlib", "reflect", "test");
        assertOmits(kts("dependencies {\n    implementation(kotlin(\"|\"))\n}"), "jvm");
    }

    @Test
    public void coordinatesAreOfferedInsideADependency() {
        String marked = "dependencies {\n    implementation 'gson|'\n}";
        JavaCompletionEngine.Result r = groovy(marked);
        Candidate gson = first(r);
        assertEquals("com.google.code.gson:gson:", gson.name);
        assertEquals(Candidate.Kind.PACKAGE, gson.kind);
        assertEquals("gson", r.prefix);
        assertEquals(marked.indexOf('\'') + 1, gson.replaceFrom);
        assertEquals("com.google.code.gson:gson:", gson.insertText);
        assertTrue(r.focused);

        assertEquals("com.google.code.gson:gson:", first(kts("dependencies {\n    implementation(\"gson|\")\n}")).name);
        assertEquals("com.google.code.gson:gson:", first(kts("dependencies {\n    api(\"gson|\")\n}")).name);
    }

    @Test
    public void coordinatesMatchOnGroupArtifactOrBoth() {
        // By group.
        JavaCompletionEngine.Result group = groovy("dependencies {\n    implementation 'com.squareup.retrofit2|'\n}");
        assertOffers(group, "com.squareup.retrofit2:retrofit:", "com.squareup.retrofit2:converter-gson:");
        // By artifact.
        assertEquals("com.squareup.retrofit2:retrofit:",
                first(groovy("dependencies {\n    implementation 'retrofit|'\n}")).name);
        assertOffers(groovy("dependencies {\n    implementation 'converter-g|'\n}"),
                "com.squareup.retrofit2:converter-gson:");
        // By a piece of each, around the colon.
        JavaCompletionEngine.Result both = groovy("dependencies {\n    implementation 'retrofit:conv|'\n}");
        assertEquals("retrofit:conv", both.prefix);
        assertOffers(both, "com.squareup.retrofit2:converter-gson:", "com.squareup.retrofit2:converter-moshi:");
        assertOmits(both, "com.squareup.retrofit2:retrofit:");
        // From the very start, exactly as written.
        assertEquals("androidx.core:core:",
                first(groovy("dependencies {\n    implementation 'androidx.core:core|'\n}")).name);
        // What matches nothing offers nothing.
        assertNothing(groovy("dependencies {\n    implementation 'zzzqqq|'\n}"));
    }

    @Test
    public void noVersionIsEverMadeUp() {
        Set<String> withVersion = new HashSet<>(Arrays.asList("junit:junit:4.13.2", "javax.inject:javax.inject:1"));
        for (GradleCatalog.Item item : GradleCatalog.LIBRARIES) {
            if (withVersion.contains(item.text)) continue;
            assertTrue(item.text + " must end where its version starts",
                    item.text.matches("[A-Za-z0-9_.\\-]+:[A-Za-z0-9_.\\-]+:"));
        }
        for (Candidate c : groovy("dependencies {\n    implementation '|'\n}").items) {
            assertTrue(c.name, c.name.endsWith(":") || withVersion.contains(c.name));
        }
        // Past the second colon there is nothing left to say.
        assertNothing(groovy("dependencies {\n    implementation 'com.google.code.gson:gson:2|'\n}"));
        assertNothing(groovy("dependencies {\n    implementation 'com.google.code.gson:gson:|'\n}"));
    }

    @Test
    public void theConfigurationDecidesWhichLibrariesComeFirst() {
        assertEquals("junit:junit:4.13.2", first(groovy("dependencies {\n    testImplementation '|'\n}")).name);
        assertTrue(first(groovy("dependencies {\n    annotationProcessor '|'\n}")).name,
                first(groovy("dependencies {\n    annotationProcessor '|'\n}")).name.contains("lombok"));
        assertTrue(first(groovy("dependencies {\n    implementation platform('|')\n}")).name.endsWith("-bom:"));
        JavaCompletionEngine.Result classpath = groovy("buildscript {\n    dependencies {\n        classpath '|'\n");
        assertOffers(classpath, "com.android.tools.build:gradle:", "org.jetbrains.kotlin:kotlin-gradle-plugin:");
        assertOmits(classpath, "com.google.code.gson:gson:");
        assertOmits(groovy("dependencies {\n    implementation '|'\n}"), "com.android.tools.build:gradle:");
    }

    @Test
    public void aLibraryAlreadyDeclaredIsOfferedLast() {
        JavaCompletionEngine.Result r = groovy(
                "dependencies {\n    implementation 'com.google.code.gson:gson:2.10.1'\n    implementation 'gson|'\n}");
        List<String> names = names(r);
        assertEquals("com.google.code.gson:gson:", names.get(names.size() - 1));
        assertTrue(names.size() > 1);
    }

    @Test
    public void mapNotationOffersGroupsAndTheirArtifacts() {
        assertOffers(groovy("dependencies {\n    implementation group: 'com.squ|'\n}"),
                "com.squareup.okhttp3", "com.squareup.retrofit2");
        JavaCompletionEngine.Result name = groovy(
                "dependencies {\n    implementation group: 'com.squareup.okhttp3', name: '|'\n}");
        assertOffers(name, "okhttp", "logging-interceptor");
        assertOmits(name, "retrofit", "gson");
        assertOffers(groovy("dependencies {\n    implementation |\n}"), "group", "project", "platform");
    }

    @Test
    public void otherKnownStringsAreOffered() {
        assertOffers(groovy("repositories {\n    maven {\n        url '|'\n    }\n}"), "https://jitpack.io");
        assertOffers(kts("repositories {\n    maven {\n        url = uri(\"jit|\")\n    }\n}"), "https://jitpack.io");
        assertOffers(groovy("android {\n    defaultConfig {\n        testInstrumentationRunner \"|\"\n"),
                "androidx.test.runner.AndroidJUnitRunner");
        assertOffers(groovy("android {\n    compileOptions {\n        sourceCompatibility = '|'\n"), "17", "1.8");
        assertOffers(kts("android {\n    buildTypes {\n        getByName(\"|\")\n"), "release", "debug");
    }

    @Test
    public void unrelatedStringsOfferNothing() {
        assertNothing(groovy("println \"hello wor|\""));
        assertNothing(groovy("android {\n    defaultConfig {\n        versionName \"1.|\"\n"));
        assertNothing(kts("android {\n    namespace = \"com.ex|\"\n}"));
        assertNothing(groovy("dependencies {\n    implementation files('lib|')\n}"));
        assertNothing(settings("include ':ap|'"));
        assertNothing(groovy("def message = '|'"));
        assertNothing(kts("application {\n    mainClass.set(\"com.|\")\n}"));
        // A string of a block nobody knows.
        assertNothing(groovy("spotless {\n    target 'src|'\n}"));
    }

    @Test
    public void commentsOfferNothing() {
        assertNothing(groovy("// andr|"));
        assertNothing(groovy("dependencies {\n    // impl|\n}"));
        assertNothing(groovy("dependencies {\n    implementation 'a:b:1' // gson|\n}"));
        assertNothing(kts("/* plugins {\n   id(\"|\")\n */"));
        assertNothing(kts("/**\n * andr|\n */\nandroid { }"));
        assertNothing(groovy("plugins {\n    // id '|'\n}"));
    }

    // ── 5. Names from the script ───────────────────────────────────────────

    @Test
    public void variablesOfTheScriptAreOffered() {
        String head = "def gsonVersion = '2.10.1'\next.junitVersion = '4.13.2'\n"
                + "ext {\n    okhttpVersion = '4.12.0'\n}\n";
        JavaCompletionEngine.Result r = groovy(head + "dependencies {\n    implementation 'com.google.code.gson:gson:' + gs|\n}");
        Candidate gson = first(r);
        assertEquals("gsonVersion", gson.name);
        assertEquals(Candidate.Kind.LOCAL, gson.kind);
        assertEquals("'2.10.1'", gson.typeText);
        assertEquals("junitVersion", first(groovy(head + "println ju|")).name);
        assertEquals("okhttpVersion", first(groovy(head + "println okh|")).name);
        // At the start of a statement too, below what the block offers.
        assertOffers(groovy(head + "gso|"), "gsonVersion");

        String ktsHead = "val kotlinVersion = \"2.0.21\"\nvar retries = 3\n";
        assertEquals("kotlinVersion", first(kts(ktsHead + "println(kot|)")).name);
        assertOffers(kts(ktsHead + "ret|"), "retries");
    }

    @Test
    public void variablesAreOfferedInsideAnInterpolation() {
        String head = "def gsonVersion = '2.10.1'\n";
        JavaCompletionEngine.Result r = groovy(head + "dependencies {\n    implementation \"com.google.code.gson:gson:$gs|\"\n}");
        assertEquals(Arrays.asList("gsonVersion"), names(r));
        assertEquals("gs", r.prefix);
        // Only the name is replaced, not the coordinate before it.
        assertEquals(-1, first(r).replaceFrom);
        assertEquals(Arrays.asList("gsonVersion"),
                names(groovy(head + "dependencies {\n    implementation \"com.google.code.gson:gson:${gs|}\"\n}")));
        assertEquals(Arrays.asList("kotlinVersion"), names(kts(
                "val kotlinVersion = \"2.0.21\"\ndependencies {\n    implementation(\"org.jetbrains.kotlin:kotlin-stdlib:$kot|\")\n}")));
        // Single quotes do not interpolate in Groovy.
        assertNothing(groovy(head + "println 'version $gs|'"));
    }

    @Test
    public void extraPropertiesFollowExt() {
        JavaCompletionEngine.Result r = groovy("ext.gsonVersion = '2.10.1'\next {\n    junitVersion = '4.13.2'\n}\nprintln ext.|");
        assertOffers(r, "gsonVersion", "junitVersion");
        assertOffers(groovy("ext.gsonVersion = '2.10.1'\nprintln rootProject.ext.g|"), "gsonVersion");
    }

    @Test
    public void aVariableDeclaredBelowIsNotOffered() {
        assertOmits(groovy("println la|\ndef laterVersion = '1'\n"), "laterVersion");
        assertOmits(kts("println(la|)\nval laterVersion = \"1\"\n"), "laterVersion");
    }

    @Test
    public void tasksOfTheScriptAreOffered() {
        String head = "task hello {\n}\ntasks.register('world') {\n}\n";
        JavaCompletionEngine.Result depends = groovy(head + "task last {\n    dependsOn |\n}");
        assertOffers(depends, "hello", "world", "build", "clean");
        assertBefore(depends, "hello", "build");
        assertEquals("'hello'", need(depends, "hello").insertText);
        // A task does not depend on itself.
        assertOmits(depends, "last");

        assertOffers(kts("tasks.register(\"world\") { }\ntasks.named(\"|\")"), "world", "test", "jar");
        assertEquals("world", first(kts("tasks.register(\"world\") { }\ntasks.named(\"wo|\")")).name);
        assertEquals("hello", first(groovy(head + "tasks.he|")).name);
        assertOffers(groovy(head + "hel|"), "hello");
    }

    @Test
    public void wordsOfTheScriptAreTheLastResort() {
        JavaCompletionEngine.Result r = groovy("android {\n    someUnknownSetting 5\n    defaultConfig {\n        someU|\n    }\n}");
        Candidate word = need(r, "someUnknownSetting");
        assertEquals(Candidate.Kind.WORD, word.kind);
        // Below everything the engine actually knows.
        JavaCompletionEngine.Result mixed = groovy("def minimumFreeSpace = 1\nandroid {\n    minimumThing 5\n    defaultConfig {\n        mini|\n    }\n}");
        assertBefore(mixed, "minimumFreeSpace", "minimumThing");
        assertEquals(Candidate.Kind.WORD, need(mixed, "minimumThing").kind);
    }

    @Test
    public void theVersionCatalogIsLeftAlone() {
        assertNothing(groovy("dependencies {\n    implementation libs.|\n}"));
        assertNothing(kts("dependencies {\n    implementation(libs.androidx.|)\n}"));
    }

    // ── 6. Live templates ──────────────────────────────────────────────────

    @Test
    public void templatesExpandInTheScriptsDialect() {
        Candidate g = find(groovy("andr|"), "android", Candidate.Kind.TEMPLATE);
        Candidate k = find(kts("andr|"), "android", Candidate.Kind.TEMPLATE);
        assertNotNull(g);
        assertNotNull(k);
        assertTrue(g.snippet, g.snippet.contains("namespace '${1:com.example.app}'"));
        assertTrue(g.snippet, g.snippet.contains("minifyEnabled false"));
        assertTrue(k.snippet, k.snippet.contains("namespace = \"${1:com.example.app}\""));
        assertTrue(k.snippet, k.snippet.contains("isMinifyEnabled = false"));
        // The block itself is still the first answer.
        assertEquals(Candidate.Kind.BLOCK, first(groovy("andr|")).kind);
    }

    @Test
    public void theOtherTemplatesAreThere() {
        Candidate task = find(groovy("task|"), "task", Candidate.Kind.TEMPLATE);
        assertNotNull(task);
        assertTrue(task.snippet, task.snippet.startsWith("tasks.register('${1:name}') {"));
        assertTrue(find(kts("task|"), "task", Candidate.Kind.TEMPLATE).snippet
                .startsWith("tasks.register(\"${1:name}\") {"));

        Candidate toolchain = find(groovy("toolc|"), "toolchain", Candidate.Kind.TEMPLATE);
        assertNotNull(toolchain);
        assertTrue(toolchain.snippet.startsWith("java {\n    toolchain {"));
        assertTrue(toolchain.snippet.contains("JavaLanguageVersion.of(${1:17})"));
        // Inside java { } the same abbreviation writes only the inner block.
        Candidate inner = find(kts("java {\n    toolc|\n}"), "toolchain", Candidate.Kind.TEMPLATE);
        assertNotNull(inner);
        assertTrue(inner.snippet.startsWith("toolchain {"));

        Candidate maven = find(groovy("repositories {\n    mav|\n}"), "maven", Candidate.Kind.TEMPLATE);
        assertNotNull(maven);
        assertEquals("maven {\n    url '${1:https://}'\n}$0", maven.snippet);
        assertEquals("maven {\n    url = uri(\"${1:https://}\")\n}$0",
                find(kts("repositories {\n    mav|\n}"), "maven", Candidate.Kind.TEMPLATE).snippet);
        assertNotNull(find(groovy("repositories {\n    jit|\n}"), "jitpack", Candidate.Kind.TEMPLATE));
    }

    @Test
    public void templatesBelongToTheirBlock() {
        assertNull(find(groovy("mav|"), "maven", Candidate.Kind.TEMPLATE));
        assertNull(find(groovy("dependencies {\n    andr|\n}"), "android", Candidate.Kind.TEMPLATE));
        assertNull(find(settings("andr|"), "android", Candidate.Kind.TEMPLATE));
        assertNull(find(groovy("android {\n    task|\n}"), "task", Candidate.Kind.TEMPLATE));
    }

    @Test
    public void templatesAreForAnEmptyRestOfTheLine() {
        // Not in the middle of a statement, and not in front of what is already written.
        assertNull(find(groovy("def x = toolc|"), "toolchain", Candidate.Kind.TEMPLATE));
        assertNull(find(groovy("andr| {\n}"), "android", Candidate.Kind.TEMPLATE));
        assertNull(find(groovy("println andr|"), "android", Candidate.Kind.TEMPLATE));
    }

    @Test
    public void templatesComeAfterWhatTheBlockOffers() {
        JavaCompletionEngine.Result r = groovy("repositories {\n    mav|\n}");
        assertEquals(Candidate.Kind.BLOCK, first(r).kind);
        List<String> kinds = new ArrayList<>();
        for (Candidate c : r.items) kinds.add(c.kind.name());
        assertTrue(kinds.toString(), kinds.indexOf("TEMPLATE") > kinds.lastIndexOf("METHOD"));
    }

    @Test
    public void templateBodiesAreWellFormedSnippets() {
        for (GradleTemplates.Template t : GradleTemplates.ALL) {
            for (String body : new String[] {t.groovy, t.kotlin}) {
                assertTrue(t.abbreviation + " needs a final caret position", body.contains("$0"));
                // Every dollar starts a tab stop: a literal one would have to be escaped.
                String rest = body.replaceAll("\\$\\{\\d+:[^}$]*}", "").replaceAll("\\$\\d", "");
                assertFalse(t.abbreviation + " has a stray $: " + rest, rest.contains("$"));
                assertFalse(t.abbreviation + " has a stray backslash", rest.contains("\\"));
            }
        }
    }

    @Test
    public void textPutIntoASnippetIsEscaped() {
        // A user's own name in a snippet must not be read as a tab stop.
        JavaCompletionEngine.Result r = groovy("android {\n    signingConfigs {\n        my$config {\n        }\n    }\n"
                + "    buildTypes {\n        release {\n            signingConfig |\n");
        for (Candidate c : r.items) {
            if (c.snippet != null) assertFalse(c.snippet, c.snippet.matches(".*[^\\\\]\\$[a-z].*"));
        }
        assertEquals(Templates.escape("a$b}c\\d"), "a\\$b\\}c\\\\d");
    }

    // ── 7. Where the list stays shut ───────────────────────────────────────

    @Test
    public void nothingTypedAtTheTopOfAScriptOffersNothing() {
        assertNothing(groovy("|"));
        assertNothing(kts("plugins {\n    id(\"java\")\n}\n\n|\n"));
        assertNothing(settings("|"));
        assertNothing(groovy("android {\n}\n|"));
    }

    @Test
    public void anEmptyLineOfAKnownBlockOffersThatBlockOnly() {
        JavaCompletionEngine.Result r = groovy("android {\n    defaultConfig {\n        |\n    }\n}");
        assertFalse(r.items.isEmpty());
        // Enter has to stay a new line here.
        assertFalse(r.focused);
        assertEquals("", r.prefix);
        // The block's own members, in the order one writes them: nothing general.
        assertEquals("applicationId", first(r).name);
        assertOmits(r, "println", "project", "def", "if", "android", "compileSdk");
        for (Candidate c : r.items) assertTrue(c.name, c.kind != Candidate.Kind.KEYWORD && c.kind != Candidate.Kind.TEMPLATE);

        assertEquals("implementation", first(kts("dependencies {\n    |\n}")).name);
        assertEquals("id", first(groovy("plugins {\n    |\n}")).name);
        assertEquals("google", first(kts("repositories {\n    |\n}")).name);
        // Right before the closing brace as well.
        assertFalse(groovy("repositories { | }").items.isEmpty());
    }

    @Test
    public void nothingTypedInFrontOfAStatementOffersNothing() {
        assertNothing(groovy("android {\n    | namespace 'x'\n}"));
        assertNothing(kts("dependencies {\n    |implementation(\"a:b:1\")\n}"));
    }

    @Test
    public void nothingTypedWhereNamesAreMadeUpOffersNothing() {
        assertNothing(groovy("ext {\n    |\n}"));
        assertNothing(groovy("spotless {\n    |\n}"));
        assertNothing(groovy("def helper() {\n    |\n}"));
    }

    @Test
    public void aNameBeingInventedOffersNothing() {
        assertNothing(groovy("def |"));
        assertNothing(groovy("def gso|"));
        assertNothing(kts("val |"));
        assertNothing(kts("val kot|"));
        assertNothing(kts("var re|"));
        assertNothing(groovy("task he|"));
        assertNothing(kts("fun hel|"));
        assertNothing(groovy("String la|"));
        assertNothing(groovy("ext {\n    gso|\n}"));
    }

    @Test
    public void numbersOfferNothing() {
        assertNothing(groovy("android {\n    compileSdk 3|\n}"));
        assertNothing(kts("android {\n    defaultConfig {\n        minSdk = 24|\n"));
        assertNothing(groovy("version = 1.2|"));
        assertNothing(groovy("android {\n    defaultConfig {\n        versionCode 1|0\n"));
    }

    @Test
    public void whatMatchesNothingOffersNothing() {
        assertNothing(groovy("android {\n    zzqx|\n}"));
        assertNothing(kts("zzqx|"));
    }

    // ── 8. Order ───────────────────────────────────────────────────────────

    @Test
    public void theInnermostBlockComesFirstThenTheRest() {
        // One list holding a member, an enclosing block's member, a general
        // name, a variable of the script, and a word that is only text.
        JavaCompletionEngine.Result r = groovy("def proVersion = 1\n"
                + "android {\n    productThing 1\n    defaultConfig {\n        pro|\n    }\n}");
        List<String> names = names(r);
        assertEquals("proguardFiles", names.get(0));
        assertBefore(r, "proguardFiles", "productFlavors");
        assertBefore(r, "productFlavors", "project");
        assertBefore(r, "project", "proVersion");
        assertBefore(r, "proVersion", "productThing");
        assertEquals(Candidate.Kind.WORD, need(r, "productThing").kind);
    }

    @Test
    public void templatesComeAfterNamesAndBeforeWords() {
        JavaCompletionEngine.Result r = groovy("def taskCount = 1\nprintln 'taskforce'\ntaskLike 1\ntask|");
        List<String> order = new ArrayList<>();
        for (Candidate c : r.items) order.add(c.kind + ":" + c.name);
        int variable = order.indexOf("LOCAL:taskCount");
        int template = order.indexOf("TEMPLATE:task");
        int word = order.indexOf("WORD:taskLike");
        assertTrue(order.toString(), variable >= 0 && template > variable && word > template);
    }

    @Test
    public void aPrefixInTheSameCaseComesFirst() {
        // "version" starts with it as typed; "JavaVersion" only contains it.
        JavaCompletionEngine.Result r = groovy("ver|");
        assertEquals("version", first(r).name);
        JavaCompletionEngine.Result upper = groovy("android {\n    compileOptions {\n        sourceCompatibility = Java|\n");
        assertTrue(first(upper).name, first(upper).name.startsWith("Java"));
        // A prefix beats camel humps, and humps beat a match in the middle.
        JavaCompletionEngine.Result t = groovy("dependencies {\n    test|\n}");
        assertEquals("testImplementation", first(t).name);
        assertBefore(t, "testImplementation", "androidTestImplementation");
        JavaCompletionEngine.Result humps = groovy("android {\n    defaultConfig {\n        tIR|\n");
        assertEquals("testInstrumentationRunner", first(humps).name);
        JavaCompletionEngine.Result middle = groovy("android {\n    buildTypes {\n        release {\n            enabled|\n");
        assertOffers(middle, "minifyEnabled");
    }

    @Test
    public void anExactNameComesFirstWhereverItIsFrom() {
        // "java" the block, not "javadoc" or JavaVersion.
        assertEquals("java", first(groovy("java|")).name);
        assertEquals("api", first(groovy("dependencies {\n    api|\n}")).name);
        assertEquals("maven", first(groovy("repositories {\n    maven|\n}")).name);
    }

    @Test
    public void whatTheBlockAlreadySetsIsOfferedLast() {
        JavaCompletionEngine.Result r = groovy("android {\n    namespace 'com.example'\n    compileSdk 34\n    na|\n}");
        List<String> names = names(r);
        assertEquals("namespace", names.get(names.size() - 1));
        assertTrue(names.size() > 1);
        // With nothing typed too.
        JavaCompletionEngine.Result all = groovy("android {\n    namespace 'com.example'\n    compileSdk 34\n    |\n}");
        List<String> every = names(all);
        assertTrue(every.indexOf("namespace") > every.indexOf("defaultConfig"));
        assertTrue(every.indexOf("compileSdk") > every.indexOf("defaultConfig"));
    }

    @Test
    public void whatCanBeRepeatedIsNotPushedDown() {
        JavaCompletionEngine.Result r = groovy("dependencies {\n    implementation 'a:b:1'\n    impl|\n}");
        assertEquals("implementation", first(r).name);
        assertEquals("id", first(groovy("plugins {\n    id 'java'\n    i|\n}")).name);
        assertEquals("maven", first(groovy("repositories {\n    maven { url 'https://a' }\n    maven|\n}")).name);
    }

    @Test
    public void theListIsFocusedOnceSomethingIsTyped() {
        assertTrue(groovy("andr|").focused);
        assertTrue(kts("dependencies {\n    impl|\n}").focused);
        assertTrue(groovy("plugins {\n    id 'ja|'\n}").focused);
        assertEquals("andr", groovy("andr|").prefix);
    }

    @Test
    public void everySuggestionSaysWhereItMatched() {
        String[] scripts = {
                "andr|", "android {\n    defaultConfig {\n        mS|\n", "dependencies {\n    implementation 'gson|'\n}",
                "plugins {\n    id 'kotlin|'\n}", "android {\n    compileOptions {\n        sourceCompatibility JavaVersion.V|\n"};
        for (String script : scripts) {
            for (boolean kotlin : new boolean[] {false, true}) {
                for (Candidate c : at(script, kotlin, false).items) {
                    assertNotNull(script + ": " + c.name, c.match);
                }
            }
        }
    }

    // ── 9. Scripts that are not finished ───────────────────────────────────

    @Test
    public void missingBracesDoNotStopIt() {
        assertEquals("minifyEnabled", first(groovy(
                "android {\n    defaultConfig {\n        minSdk 24\n\n    buildTypes {\n        release {\n            minif|")).name);
        assertEquals("dependencies", first(groovy("android {\n}\n}\n}\ndepe|")).name);
        assertEquals("implementation", first(kts("dependencies {\n    impl|")).name);
    }

    @Test
    public void anUnclosedStringDoesNotSwallowTheNextLine() {
        JavaCompletionEngine.Result r = groovy(
                "android {\n    defaultConfig {\n        versionName \"1.0\n        versionC|\n    }\n}");
        assertEquals("versionCode", first(r).name);
    }

    @Test
    public void anUnclosedCallDoesNotSwallowTheNextLine() {
        JavaCompletionEngine.Result r = groovy("dependencies {\n    implementation(\n    testI|\n}");
        assertEquals("testImplementation", first(r).name);
        assertEquals("testImplementation '$0'", first(r).snippet);
    }

    @Test
    public void aHalfTypedStatementAboveDoesNotStopIt() {
        assertEquals("targetSdk", first(groovy(
                "android {\n    defaultConfig {\n        minSdk\n        targ|\n    }\n}")).name);
        assertEquals("buildTypes", first(kts("android {\n    namespace = \"x\n    compileSdk = \n\n    buildT|\n}")).name);
    }

    @Test
    public void noCaretOfABrokenScriptThrows() {
        String[] scripts = {
                "plugins { id 'java\n}}}\nandroid {{\n  x = [1, 2\n  y(\n  \"\"\"z ${a\ntask t(type: {\n/* open\n`b",
                "android {\n  defaultConfig {\n    minSdk = \n    versionName \"\n  buildTypes { release { minifyEnabled",
                "dependencies {\n  implementation(\"\n  implementation 'a:b:' + \n  testImplementation platform(",
                "plugins {\n  id(\"\n  id '' version\n  `kotlin-\n  kotlin(\"",
                ".\n=\n{\n}\n(\n)\n'\n\"\n$\n${\n`\n\\\n/*\n",
        };
        for (String script : scripts) {
            for (int caret = 0; caret <= script.length(); caret++) {
                for (int mode = 0; mode < 4; mode++) {
                    JavaCompletionEngine.Result r = GradleCompletionEngine.complete(
                            script, caret, (mode & 1) != 0, (mode & 2) != 0);
                    assertNotNull(r);
                    assertNotNull(r.items);
                    assertNotNull(r.prefix);
                }
            }
        }
    }

    @Test
    public void aCaretOutsideTheTextIsBroughtBack() {
        assertNotNull(GradleCompletionEngine.complete("android {", -5, false, false));
        assertNotNull(GradleCompletionEngine.complete("android {", 500, true, true));
        assertNotNull(GradleCompletionEngine.complete("", 0, false, false));
    }

    // ── What the old word list knew ────────────────────────────────────────

    /*
     * The words the editor used to offer for build files, copied from the lists
     * that make up GradleLanguage.COMPLETION_KEYWORDS in
     * com.ccs.javadroid.util.languages.GradleLanguage. They are copied rather
     * than read from there because that class cannot be loaded without the
     * editor and Android around it, and this test runs on a plain JVM.
     */
    private static final String[] OLD_DSL_BLOCKS = {
            "plugins", "dependencies", "repositories", "buildscript", "allprojects", "subprojects",
            "android", "defaultConfig", "buildTypes", "compileOptions", "kotlinOptions", "sourceSets",
            "signingConfigs", "publishing", "application", "java", "kotlin", "tasks", "test",
            "testOptions", "packagingOptions", "lint", "lintOptions", "flavorDimensions",
            "productFlavors", "ext", "configurations", "artifacts", "jar", "wrapper", "settings",
            "pluginManagement", "dependencyResolutionManagement", "versionCatalogs", "toolchain",
            "manifestPlaceholders", "bundle", "composeOptions", "dataBinding", "viewBinding"};
    private static final String[] OLD_CONFIGURATIONS = {
            "implementation", "api", "compileOnly", "compileOnlyApi", "runtimeOnly",
            "annotationProcessor", "testImplementation", "testApi", "testCompileOnly",
            "testRuntimeOnly", "testAnnotationProcessor", "androidTestImplementation",
            "androidTestCompileOnly", "androidTestRuntimeOnly", "debugImplementation",
            "releaseImplementation", "kapt", "ksp", "classpath", "compile", "testCompile",
            "provided", "runtime", "modules"};
    private static final String[] OLD_LANGUAGE_KEYWORDS = {
            "def", "val", "var", "fun", "class", "interface", "enum", "object", "package", "import",
            "extends", "implements", "return", "new", "this", "super", "if", "else", "for", "while",
            "do", "switch", "when", "case", "default", "break", "continue", "throw", "try", "catch",
            "finally", "void", "int", "long", "float", "double", "boolean", "char", "byte", "short",
            "String", "as", "is", "in", "by", "it", "private", "public", "internal", "protected",
            "static", "final", "abstract", "open", "override", "inline", "operator", "lazy"};
    private static final String[] OLD_DSL_PROPERTIES = {
            "group", "version", "description", "mainClass", "mainClassName", "sourceCompatibility",
            "targetCompatibility", "jvmTarget", "compileSdk", "compileSdkVersion", "targetSdk",
            "targetSdkVersion", "minSdk", "minSdkVersion", "applicationId", "namespace",
            "versionCode", "versionName", "testInstrumentationRunner", "minifyEnabled",
            "shrinkResources", "proguardFiles", "consumerProguardFiles", "archivesBaseName",
            "rootProject", "project", "mavenCentral", "google", "mavenLocal", "gradlePluginPortal",
            "jcenter", "maven", "url", "uri", "id", "apply", "plugin", "task", "register", "named",
            "exclude", "transitive", "platform", "enforcedPlatform", "files", "fileTree",
            "gradleApi", "localGroovy", "sourceSets", "srcDir", "srcDirs", "useJUnitPlatform",
            "withSourcesJar", "withJavadocJar"};
    private static final String[] OLD_LITERAL_WORDS = {"true", "false", "null", "None"};

    /** Words of the old list that no build script has: {@code None} is Python's null. */
    private static final Set<String> NOT_GRADLE = new HashSet<>(Arrays.asList("None"));

    /** Places that are not the start of a statement in some block, and so are not found by walking the model. */
    private static final String[][] OTHER_PLACES = {
            {"groovy", "apply |"},
            {"kts", "apply(|)"},
            {"groovy", "tasks.|"},
            {"kts", "tasks.|"},
            {"groovy", "dependencies {\n    implementation |\n}"},
            {"kts", "dependencies {\n    implementation(|)\n}"},
            {"groovy", "dependencies {\n    implementation('a:b:1') {\n        |\n    }\n}"},
            {"groovy", "def x = |"},
            {"kts", "val x = |"},
    };

    @Test
    public void everyWordTheOldListKnewIsStillReachable() {
        List<String> words = new ArrayList<>();
        for (String[] list : new String[][] {
                OLD_DSL_BLOCKS, OLD_CONFIGURATIONS, OLD_LANGUAGE_KEYWORDS, OLD_DSL_PROPERTIES, OLD_LITERAL_WORDS}) {
            for (String word : list) {
                if (!NOT_GRADLE.contains(word) && !words.contains(word)) words.add(word);
            }
        }
        final Map<String, String> found = new LinkedHashMap<>();

        // Typed in full at the start of a statement of every block of the model,
        // in both dialects and both kinds of script.
        for (int mode = 0; mode < 4; mode++) {
            final boolean kotlin = (mode & 1) != 0;
            final boolean settings = (mode & 2) != 0;
            final List<String> pending = new ArrayList<>(words);
            GradleDsl.walk(settings, kotlin, new GradleDsl.Visitor() {
                @Override
                public void visit(List<String> path, GradleDsl.Node node) {
                    StringBuilder open = new StringBuilder();
                    StringBuilder close = new StringBuilder();
                    for (String name : path) {
                        open.append(name).append(" {\n");
                        close.append("\n}");
                    }
                    for (String word : pending) {
                        if (found.containsKey(word)) continue;
                        String text = open + word;
                        if (reaches(GradleCompletionEngine.complete(text + close, text.length(), kotlin, settings), word)) {
                            found.put(word, (kotlin ? "kts " : "groovy ") + path);
                        }
                    }
                }
            });
        }
        // And in the places a statement's start does not cover.
        for (String[] place : OTHER_PLACES) {
            boolean kotlin = place[0].equals("kts");
            int caret = place[1].indexOf('|');
            String before = place[1].substring(0, caret);
            String after = place[1].substring(caret + 1);
            for (String word : words) {
                if (found.containsKey(word)) continue;
                String text = before + word;
                if (reaches(GradleCompletionEngine.complete(text + after, text.length(), kotlin, false), word)) {
                    found.put(word, place[0] + " " + place[1]);
                }
            }
        }

        List<String> lost = new ArrayList<>(words);
        lost.removeAll(found.keySet());
        assertTrue("no longer offered anywhere: " + lost, lost.isEmpty());
    }

    /** Offered as something the engine knows, not as a word that merely occurs in the text. */
    private static boolean reaches(JavaCompletionEngine.Result result, String word) {
        for (Candidate c : result.items) {
            if (c.name.equals(word) && c.kind != Candidate.Kind.WORD && c.kind != Candidate.Kind.TEMPLATE) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void theOldWordsAreFoundWhereTheyBelong() {
        // A few of them, to pin the place rather than mere reachability.
        assertOffers(groovy("apply pl|"), "plugin");
        assertOffers(groovy("tasks.reg|"), "register");
        assertOffers(kts("tasks.nam|"), "named");
        assertOffers(groovy("dependencies {\n    implementation gradleA|\n}"), "gradleApi");
        assertOffers(groovy("dependencies {\n    implementation localG|\n}"), "localGroovy");
        assertOffers(groovy("dependencies {\n    implementation enforcedP|\n}"), "enforcedPlatform");
        assertOffers(groovy("dependencies {\n    modu|\n}"), "modules");
        assertOffers(groovy("android {\n    defaultConfig {\n        manifestP|\n"), "manifestPlaceholders");
        assertOffers(groovy("android {\n    defaultConfig {\n        consumerP|\n"), "consumerProguardFiles");
        assertOffers(groovy("android {\n    compose|\n}"), "composeOptions");
        assertOffers(groovy("android {\n    bund|\n}"), "bundle");
        assertOffers(settings("dependencyResolutionManagement {\n    versionC|\n}"), "versionCatalogs");
        assertOffers(settings("sett|"), "settings");
        assertOffers(kts("val x by la|"), "lazy");
        assertOffers(groovy("repositories {\n    jc|\n}"), "jcenter");
        assertTrue(need(groovy("repositories {\n    jc|\n}"), "jcenter").deprecated);
        assertOffers(groovy("archivesB|"), "archivesBaseName");
        assertOffers(groovy("repositories {\n    maven {\n        url ur|\n"), "uri");
    }
}
