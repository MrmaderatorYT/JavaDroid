package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;

import com.ccs.javadroid.gradle.GradleVersionCatalog;

import org.junit.Test;

/** The parameters of a call in a build script, and what Alt+Enter offers there. */
public class GradleCallsTest {

    private static String info(boolean kotlin, String marked) {
        return CppCallsTest.shown(GradleParameterInfo.at(marked.replaceFirst("\\|", ""), marked.indexOf('|'), kotlin));
    }

    private static String offered(boolean kotlin, String marked) {
        String text = marked.replaceFirst("\\|", "");
        StringBuilder sb = new StringBuilder();
        for (Intentions.Intention i : GradleIntentions.at(text, marked.indexOf('|'), kotlin, GradleVersionCatalog.parse(
                "[versions]\nokhttp = \"4.12.0\"\n[libraries]\nsquare-okhttp = { module = \"com.squareup.okhttp3:okhttp\", version.ref = \"okhttp\" }\n"))) {
            sb.append(i.subject).append(" => ").append(i.applyTo(text)).append('\n');
        }
        return sb.toString();
    }

    @Test
    public void parameters() {
        assertEquals("buildConfigField(type: String, [name: String], value: String)",
                info(true, "android { defaultConfig { buildConfigField(\"String\", |) } }"));
        assertEquals("without parentheses", "buildConfigField(type: String, name: String, [value: String])",
                info(false, "android {\n    defaultConfig {\n        buildConfigField 'String', 'A', |\n    }\n}"));
        assertEquals("exclude(group: String, [module: String])",
                info(false, "dependencies {\n  implementation('a:b:1') {\n    exclude group: 'x', module: |\n  }\n}"));
        assertEquals("by name", "exclude(group: String, [module: String])",
                info(true, "dependencies {\n  implementation(\"a:b:1\") {\n    exclude(module = |)\n  }\n}"));
        assertEquals("([dependencyNotation: Any]) / ([group: String], name: String, version: String)",
                info(true, "dependencies {\n    freeImplementation(|)\n}"));
        assertEquals("of([version: Int])", info(true, "java { toolchain { languageVersion.set(JavaLanguageVersion.of(|)) } }"));
        assertEquals("include([vararg projectPaths: String])", info(false, "include ':app', |"));
        assertEquals("inside a text", "project([path: String])", info(false, "dependencies {\n  api project(':|')\n}"));
        assertEquals("none", info(false, "android {\n    compileSdk 34\n    |\n}"));
        assertEquals("none", info(false, "version = '1|'"));
        assertEquals("none", info(true, "mystery(|)"));
    }

    @Test
    public void whatWasRenamed() {
        assertEquals("implementation => dependencies {\n    implementation 'a:b:1'\n}\n",
                offered(false, "dependencies {\n    com|pile 'a:b:1'\n}"));
        assertEquals("mavenCentral => repositories {\n    mavenCentral()\n}\n",
                offered(true, "repositories {\n    jcenter|()\n}"));
        assertEquals("minSdk => android {\n    defaultConfig {\n        minSdk 21\n    }\n}\n",
                offered(false, "android {\n    defaultConfig {\n        minSdkVersion| 21\n    }\n}"));
        assertEquals("minSdk = 21 => android {\n    defaultConfig {\n        minSdk = 21\n    }\n}\n",
                offered(true, "android {\n    defaultConfig {\n        minSdkVersion|(21)\n    }\n}"));
        assertEquals("elsewhere it is something else", "", offered(false, "sourceSets {\n    com|pile 'a'\n}"));
    }

    @Test
    public void dependencies() {
        assertEquals("'a:b:1' => dependencies {\n    implementation 'a:b:1'\n}\n",
                offered(false, "dependencies {\n    implementation group: 'a', name: 'b',| version: '1'\n}"));
        assertEquals("\"a:b\" => dependencies {\n    implementation(\"a:b\")\n}\n",
                offered(true, "dependencies {\n    implementation(group = \"a\", name = \"b\"|)\n}"));
        assertEquals("a part that would be lost", "",
                offered(false, "dependencies {\n    implementation group: 'a', name: 'b', ext: 'aar'|\n}"));
        assertEquals("libs.square.okhttp => dependencies {\n    implementation libs.square.okhttp\n}\n",
                offered(false, "dependencies {\n    implementation 'com.squareup.okhttp3:okhttp:4.12.0'|\n}"));
        assertEquals("another version", "",
                offered(false, "dependencies {\n    implementation 'com.squareup.okhttp3:okhttp:3.14.9'|\n}"));
    }
}
