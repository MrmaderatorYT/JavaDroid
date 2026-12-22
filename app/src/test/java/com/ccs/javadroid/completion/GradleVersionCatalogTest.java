package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.ccs.javadroid.gradle.GradleVersionCatalog;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** {@code libs.versions.toml}: reading it, and what a build script is offered from it. */
public class GradleVersionCatalogTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private static final String TOML =
            "# what the app uses\n"
            + "[versions]\n"
            + "kotlin = \"2.0.21\"   # the compiler\n"
            + "retrofit = \"2.11.0\"\n"
            + "min-sdk = \"24\"\n"
            + "guava = { strictly = \"33.0.0-jre\" }\n"
            + "\n"
            + "[libraries]\n"
            + "androidx-core-ktx = { group = \"androidx.core\", name = \"core-ktx\", version = \"1.13.1\" }\n"
            + "retrofit = { module = \"com.squareup.retrofit2:retrofit\", version.ref = \"retrofit\" }\n"
            + "retrofit-gson = { module = \"com.squareup.retrofit2:converter-gson\", version = { ref = \"retrofit\" } }\n"
            + "junit = \"junit:junit:4.13.2\"\n"
            + "compose_bom = { module = \"androidx.compose:compose-bom\" }\n"
            + "broken = { module = \n"
            + "\n"
            + "[bundles]\n"
            + "network = [\n"
            + "    \"retrofit\",   # and its converter\n"
            + "    \"retrofit-gson\",\n"
            + "]\n"
            + "\n"
            + "[plugins]\n"
            + "kotlin-android = { id = \"org.jetbrains.kotlin.android\", version.ref = \"kotlin\" }\n";

    private static final GradleVersionCatalog CATALOG = GradleVersionCatalog.parse(TOML);

    private static JavaCompletionEngine.Result at(String marked, boolean kotlin) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return GradleCompletionEngine.complete(text, caret, kotlin, false, CATALOG);
    }

    private static List<String> names(JavaCompletionEngine.Result result) {
        List<String> out = new ArrayList<>();
        for (Candidate c : result.items) out.add(c.name);
        return out;
    }

    private static Candidate need(JavaCompletionEngine.Result result, String name) {
        for (Candidate c : result.items) if (c.name.equals(name)) return c;
        throw new AssertionError(name + " is missing from " + names(result));
    }

    private static String described(String accessor) {
        for (GradleVersionCatalog.Item item : CATALOG.items) {
            if (item.accessor.equals(accessor)) return item.description;
        }
        return null;
    }

    // ── Reading ─────────────────────────────────────────────────────────────

    @Test
    public void readsEveryWayOfWritingALibrary() {
        assertEquals("androidx.core:core-ktx:1.13.1", described("androidx.core.ktx"));
        assertEquals("com.squareup.retrofit2:retrofit:2.11.0", described("retrofit"));
        assertEquals("com.squareup.retrofit2:converter-gson:2.11.0", described("retrofit.gson"));
        assertEquals("junit:junit:4.13.2", described("junit"));
        assertEquals("androidx.compose:compose-bom", described("compose.bom"));
    }

    @Test
    public void readsVersionsBundlesAndPlugins() {
        assertEquals("24", described("versions.min.sdk"));
        assertEquals("33.0.0-jre", described("versions.guava"));
        assertEquals("retrofit, retrofit-gson", described("bundles.network"));
        assertEquals("org.jetbrains.kotlin.android:2.0.21", described("plugins.kotlin.android"));
    }

    @Test
    public void aHalfTypedLineCostsOnlyItself() {
        assertNull(described("broken"));
        GradleVersionCatalog c = GradleVersionCatalog.parse(
                "[bundles]\nui = [\"a\",\n[plugins]\nx = { id = \"p.x\" }\n");
        assertEquals("[libs.plugins.x = p.x]", c.items.toString());
        assertTrue(GradleVersionCatalog.parse("").items.isEmpty());
        assertTrue(GradleVersionCatalog.parse("[libraries\n= \n{{{\n").items.isEmpty());
    }

    @Test
    public void isFoundFromAModulesScriptAndNotOutsideTheBuild() throws Exception {
        File root = temp.newFolder("app");
        File gradle = new File(root, "gradle");
        File module = new File(root, "core/data");
        assertTrue(gradle.mkdirs() && module.mkdirs());
        File toml = new File(gradle, "libs.versions.toml");
        Files.write(toml.toPath(), TOML.getBytes(StandardCharsets.UTF_8));
        GradleVersionCatalog found = GradleVersionCatalog.of(new File(module, "build.gradle.kts"));
        assertNotNull(found);
        assertEquals(CATALOG.items.toString(), found.items.toString());

        // Edited: the new contents, not the ones remembered.
        Files.write(toml.toPath(), "[libraries]\nx = \"a:b:1\"\n".getBytes(StandardCharsets.UTF_8));
        assertEquals("[libs.x = a:b:1]", GradleVersionCatalog.of(new File(root, "build.gradle")).items.toString());

        // A build of its own, inside a folder that has a catalog.
        File other = new File(root, "other");
        assertTrue(other.mkdirs());
        Files.write(new File(other, "settings.gradle").toPath(), new byte[0]);
        assertNull(GradleVersionCatalog.of(new File(other, "build.gradle")));
        assertNull(GradleVersionCatalog.of(null));
    }

    // ── In a script ─────────────────────────────────────────────────────────

    @Test
    public void aLibraryIsFoundByAnyPartOfItsName() {
        for (boolean kotlin : new boolean[] {true, false}) {
            JavaCompletionEngine.Result r = at("dependencies {\n    implementation(ktx|)\n}\n", kotlin);
            Candidate c = need(r, "libs.androidx.core.ktx");
            assertEquals("libs.androidx.core.ktx", c.insertText);
            assertEquals("androidx.core:core-ktx:1.13.1", c.typeText);
        }
    }

    @Test
    public void groovyWithoutParentheses() {
        need(at("dependencies {\n    implementation retro|\n}\n", false), "libs.retrofit");
        need(at("dependencies {\n    testImplementation libs.ju|\n}\n", false), "junit");
    }

    @Test
    public void nothingTypedYetOffersTheLibraries() {
        JavaCompletionEngine.Result r = at("dependencies {\n    implementation(|)\n}\n", true);
        assertEquals("libs.androidx.core.ktx", r.items.get(0).name);
        need(r, "libs.bundles.network");
        need(r, "project");
        assertFalse(names(r).contains("libs.plugins.kotlin.android"));
    }

    @Test
    public void afterLibsDotTheRestOfTheNameIsOffered() {
        JavaCompletionEngine.Result r = at("dependencies {\n    implementation(libs.|)\n}\n", true);
        assertEquals("androidx.core.ktx", r.items.get(0).name);
        need(r, "bundles.network");
        assertTrue(names(r).indexOf("retrofit") < names(r).indexOf("versions.kotlin"));
        assertEquals("ktx", need(at("dependencies {\n    api(libs.androidx.core.|)\n}\n", true), "ktx").insertText);
    }

    @Test
    public void aPluginInAlias() {
        assertEquals("plugins.kotlin.android",
                at("plugins {\n    alias(libs.|)\n}\n", true).items.get(0).name);
        assertEquals("kotlin.android",
                at("plugins {\n    alias(libs.plugins.|)\n}\n", false).items.get(0).name);
        assertEquals("libs.plugins.kotlin.android",
                at("plugins {\n    alias(kot|)\n}\n", true).items.get(0).name);
    }

    @Test
    public void aVersionIsTakenOutOfItsProvider() {
        Candidate number = need(at("android {\n    defaultConfig {\n        minSdk = min|\n    }\n}\n", true),
                "libs.versions.min.sdk");
        assertEquals("libs.versions.min.sdk.get().toInt()", number.insertText);
        Candidate groovy = need(at("android {\n    defaultConfig {\n        minSdk = libs.versions.|\n    }\n}\n", false),
                "min.sdk");
        assertEquals("min.sdk.get().toInteger()", groovy.insertText);
    }

    @Test
    public void aBuildWithoutACatalogIsNotOfferedOne() {
        String script = "dependencies {\n    implementation(li)\n}\n";
        JavaCompletionEngine.Result r = GradleCompletionEngine.complete(script, script.indexOf("li)") + 2, true, false);
        for (String name : names(r)) assertFalse(name, name.startsWith("libs."));
        // The settings script is where the catalog comes from.
        assertFalse(names(GradleCompletionEngine.complete("libs.", 5, true, true, CATALOG)).contains("retrofit"));
    }
}
