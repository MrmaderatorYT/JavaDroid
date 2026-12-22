package com.ccs.javadroid.gradle;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.ccs.javadroid.maven.PomModel;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileWriter;

/**
 * Gradle projects are read into the same {@link PomModel} the Maven side uses,
 * so everything downstream does not need to care which build system it is. That
 * translation is the part worth testing.
 */
public class GradleBuildParserTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File projectWith(String fileName, String body) throws Exception {
        File root = tmp.newFolder("proj" + System.nanoTime());
        try (FileWriter w = new FileWriter(new File(root, fileName))) {
            w.write(body);
        }
        return root;
    }

    private static final String GROOVY =
            "plugins {\n"
            + "    id 'java'\n"
            + "    id 'application'\n"
            + "}\n"
            + "group = 'com.example.g'\n"
            + "version = '3.1.4'\n"
            + "\n"
            + "java {\n"
            + "    sourceCompatibility = JavaVersion.VERSION_17\n"
            + "}\n"
            + "\n"
            + "application {\n"
            + "    mainClass = 'com.example.g.Main'\n"
            + "}\n"
            + "\n"
            + "dependencies {\n"
            + "    implementation 'com.google.code.gson:gson:2.10.1'\n"
            + "    testImplementation 'junit:junit:4.13.2'\n"
            + "}\n";

    @Test
    public void readsCoordinatesFromGroovyDsl() throws Exception {
        GradleBuildParser.Result r = GradleBuildParser.parse(projectWith("build.gradle", GROOVY));
        assertEquals("com.example.g", r.pom.groupId);
        assertEquals("3.1.4", r.pom.version);
        assertTrue("the Groovy DSL should not be reported as Kotlin", !r.kotlinDsl);
    }

    @Test
    public void readsDependencies() throws Exception {
        GradleBuildParser.Result r = GradleBuildParser.parse(projectWith("build.gradle", GROOVY));
        assertTrue("expected both dependencies, got " + r.pom.dependencies.size(),
                r.pom.dependencies.size() >= 2);
    }

    @Test
    public void findsTheMainClassSoRunHasSomethingToLaunch() throws Exception {
        GradleBuildParser.Result r = GradleBuildParser.parse(projectWith("build.gradle", GROOVY));
        assertEquals("com.example.g.Main", r.pom.mainClass);
    }

    @Test
    public void kotlinDslIsRecognised() throws Exception {
        String kts = "plugins { java }\n"
                + "group = \"com.example.k\"\n"
                + "version = \"1.0\"\n"
                + "dependencies {\n"
                + "    implementation(\"com.google.code.gson:gson:2.10.1\")\n"
                + "}\n";
        GradleBuildParser.Result r = GradleBuildParser.parse(projectWith("build.gradle.kts", kts));
        assertTrue("build.gradle.kts must be flagged as the Kotlin DSL", r.kotlinDsl);
        assertEquals("com.example.k", r.pom.groupId);
    }

    @Test
    public void aProjectWithNoBuildScriptStillGivesAModel() throws Exception {
        // parseOrDefault is what the UI calls; it must never leave the caller
        // without a model, or every screen that reads one has to null-check.
        File empty = tmp.newFolder("empty" + System.nanoTime());
        GradleBuildParser.Result r = GradleBuildParser.parseOrDefault(empty);
        assertTrue(r.pom != null);
    }

    @Test
    public void nonsenseScriptDoesNotThrow() throws Exception {
        GradleBuildParser.Result r = GradleBuildParser.parseOrDefault(
                projectWith("build.gradle", "}}}} not gradle at all ((("));
        assertTrue(r.pom != null);
    }

    // ── Version catalog ─────────────────────────────────────────────────────

    private static final String CATALOG =
            "[versions]\n"
            + "retrofit = \"2.11.0\"\n"
            + "slf4j = { strictly = \"[1.7, 2.0[\", prefer = \"1.7.36\" }\n"
            + "[libraries]\n"
            + "retrofit = { module = \"com.squareup.retrofit2:retrofit\", version.ref = \"retrofit\" }\n"
            + "retrofit-gson = { module = \"com.squareup.retrofit2:converter-gson\", version.ref = \"retrofit\" }\n"
            + "slf4j_api = { module = \"org.slf4j:slf4j-api\", version.ref = \"slf4j\" }\n"
            + "junit = \"junit:junit:4.13.2\"\n"
            + "[bundles]\n"
            + "network = [\"retrofit\", \"retrofit-gson\"]\n"
            + "torn = [\"retrofit\", \"gone\"]\n";

    private File projectWithCatalog(String fileName, String dependencies) throws Exception {
        File root = projectWith(fileName, dependencies);
        assertTrue(new File(root, "gradle").mkdirs());
        write(new File(root, "gradle/libs.versions.toml"), CATALOG);
        return root;
    }

    private static void write(File file, String text) throws Exception {
        try (FileWriter w = new FileWriter(file)) {
            w.write(text);
        }
    }

    private static String declared(GradleBuildParser.Result r) {
        StringBuilder sb = new StringBuilder();
        for (PomModel.MavenDependency d : r.pom.dependencies) {
            sb.append(d.scope).append(' ').append(d.groupId).append(':').append(d.artifactId).append(':')
                    .append(d.version).append('\n');
        }
        return sb.toString();
    }

    @Test
    public void librariesAndBundlesComeFromTheCatalog() throws Exception {
        String expected = "compile org.slf4j:slf4j-api:1.7.36\n"
                + "compile com.squareup.retrofit2:retrofit:2.11.0\n"
                + "compile com.squareup.retrofit2:converter-gson:2.11.0\n"
                + "test junit:junit:4.13.2\n";
        GradleBuildParser.Result kotlin = GradleBuildParser.parse(projectWithCatalog("build.gradle.kts",
                "dependencies {\n    implementation(libs.slf4j.api)\n    implementation(libs.bundles.network)\n"
                        + "    testImplementation(libs.junit)\n}\n"));
        assertEquals(expected, declared(kotlin));
        assertTrue(kotlin.warnings.toString(), kotlin.warnings.isEmpty());
        GradleBuildParser.Result groovy = GradleBuildParser.parse(projectWithCatalog("build.gradle",
                "dependencies {\n    implementation libs.slf4j.api\n    implementation libs.retrofit, libs.retrofit.gson.get()\n"
                        + "    testImplementation platform(libs.junit)\n}\n"));
        assertEquals(expected, declared(groovy));
        assertTrue(groovy.warnings.toString(), groovy.warnings.isEmpty());
    }

    @Test
    public void anExclusionOnABundleHoldsForAllOfIt() throws Exception {
        GradleBuildParser.Result r = GradleBuildParser.parse(projectWithCatalog("build.gradle.kts",
                "dependencies {\n    implementation(libs.bundles.network) {\n"
                        + "        exclude(group = \"com.squareup.okhttp3\", module = \"okhttp\")\n    }\n}\n"));
        assertEquals(2, r.pom.dependencies.size());
        for (PomModel.MavenDependency d : r.pom.dependencies) {
            assertEquals(d.artifactId, 1, d.exclusions.size());
            assertEquals("okhttp", d.exclusions.get(0).artifactId);
        }
    }

    @Test
    public void exclusionsOnTheSameLineBelongToThatDependency() throws Exception {
        GradleBuildParser.Result r = GradleBuildParser.parse(projectWithCatalog("build.gradle",
                "dependencies {\n    implementation 'a:first:1'\n"
                        + "    implementation('a:b:1') { exclude group: 'x', module: 'y'; exclude group: 'z' }\n}\n"));
        assertEquals("compile a:first:1\ncompile a:b:1\n", declared(r));
        assertEquals(0, r.pom.dependencies.get(0).exclusions.size());
        assertEquals(2, r.pom.dependencies.get(1).exclusions.size());
        assertEquals("x:y", r.pom.dependencies.get(1).exclusions.get(0).key());
        assertEquals("z:*", r.pom.dependencies.get(1).exclusions.get(1).key());
    }

    @Test
    public void versionsOfTheCatalogAreReadInCoordinates() throws Exception {
        GradleBuildParser.Result r = GradleBuildParser.parse(projectWithCatalog("build.gradle.kts",
                "val own = libs.versions.retrofit.get()\ndependencies {\n"
                        + "    implementation(\"a:b:${libs.versions.retrofit.get()}\")\n"
                        + "    implementation(\"a:c:\" + libs.versions.slf4j.get())\n"
                        + "    implementation(\"a:d:$own\")\n}\n"));
        assertEquals("compile a:b:2.11.0\ncompile a:c:1.7.36\ncompile a:d:2.11.0\n", declared(r));
    }

    @Test
    public void whatTheCatalogDoesNotHaveIsAWarning() throws Exception {
        String script = "dependencies {\n    implementation(libs.nowhere)\n    implementation(libs.bundles.torn)\n}\n";
        GradleBuildParser.Result r = GradleBuildParser.parse(projectWithCatalog("build.gradle.kts", script));
        assertEquals("", declared(r));
        assertEquals(2, r.warnings.size());
        assertTrue(r.warnings.get(0), r.warnings.get(0).startsWith("libs.nowhere is not in libs.versions.toml"));
        r = GradleBuildParser.parse(projectWith("build.gradle.kts", script));
        assertEquals(2, r.warnings.size());
        assertTrue(r.warnings.get(0), r.warnings.get(0).startsWith("No gradle/libs.versions.toml"));
    }

    @Test
    public void repositoriesOfTheSettingsScriptCountWhenTheBuildHasNone() throws Exception {
        String settings = "pluginManagement {\n    repositories {\n        gradlePluginPortal()\n    }\n}\n"
                + "dependencyResolutionManagement {\n    repositories {\n        google()\n        mavenCentral()\n"
                + "        maven { url = uri(\"https://jitpack.io\") }\n    }\n}\n";
        File root = projectWithCatalog("build.gradle.kts", "dependencies {\n    implementation(libs.junit)\n}\n");
        write(new File(root, "settings.gradle.kts"), settings);
        StringBuilder urls = new StringBuilder();
        for (PomModel.MavenRepository repo : GradleBuildParser.parse(root).pom.repositories) {
            urls.append(repo.url).append(' ');
        }
        assertEquals("https://repo1.maven.org/maven2 https://maven.google.com https://jitpack.io ", urls.toString());

        write(new File(root, "build.gradle.kts"), "repositories {\n    mavenCentral()\n}\n");
        assertEquals(1, GradleBuildParser.parse(root).pom.repositories.size());
    }
}
