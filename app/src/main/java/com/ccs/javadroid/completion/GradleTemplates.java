package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

/**
 * Abbreviations that expand into a piece of build script.
 *
 * <p>These are the stretches nobody remembers and everybody copies from the
 * last project: the skeleton of an {@code android} block, a repository given
 * by its address, a toolchain. Each is written once per dialect, as the two
 * differ in more than their quotes.</p>
 *
 * <p>The bodies are snippets: {@code ${1:name}} is a field to fill in and
 * {@code $0} is where the caret ends up. A dollar sign that is meant
 * literally, as Groovy's string interpolation would need, has to be written
 * {@code \$}.</p>
 */
final class GradleTemplates {

    /** One template; it is offered in the block whose label is {@link #place}. */
    static final class Template {
        @NonNull final String abbreviation;
        @NonNull final String description;
        @NonNull final String place;
        @NonNull final String groovy;
        @NonNull final String kotlin;

        Template(@NonNull String abbreviation, @NonNull String description, @NonNull String place,
                 @NonNull String groovy, @NonNull String kotlin) {
            this.abbreviation = abbreviation;
            this.description = description;
            this.place = place;
            this.groovy = groovy;
            this.kotlin = kotlin;
        }
    }

    /** The label of the build script's top level, see {@link GradleDsl#root}. */
    static final String PROJECT = "project";

    private GradleTemplates() {}

    static final Template[] ALL = {
            new Template("android", "Skeleton of an Android module", PROJECT,
                    "android {\n"
                    + "    namespace '${1:com.example.app}'\n"
                    + "    compileSdk ${2:34}\n"
                    + "\n"
                    + "    defaultConfig {\n"
                    + "        applicationId '${1:com.example.app}'\n"
                    + "        minSdk ${3:24}\n"
                    + "        targetSdk ${2:34}\n"
                    + "        versionCode 1\n"
                    + "        versionName '1.0'\n"
                    + "    }\n"
                    + "\n"
                    + "    buildTypes {\n"
                    + "        release {\n"
                    + "            minifyEnabled false\n"
                    + "            proguardFiles getDefaultProguardFile('proguard-android-optimize.txt'),"
                    + " 'proguard-rules.pro'\n"
                    + "        }\n"
                    + "    }\n"
                    + "\n"
                    + "    compileOptions {\n"
                    + "        sourceCompatibility JavaVersion.VERSION_17\n"
                    + "        targetCompatibility JavaVersion.VERSION_17\n"
                    + "    }\n"
                    + "}$0",
                    "android {\n"
                    + "    namespace = \"${1:com.example.app}\"\n"
                    + "    compileSdk = ${2:34}\n"
                    + "\n"
                    + "    defaultConfig {\n"
                    + "        applicationId = \"${1:com.example.app}\"\n"
                    + "        minSdk = ${3:24}\n"
                    + "        targetSdk = ${2:34}\n"
                    + "        versionCode = 1\n"
                    + "        versionName = \"1.0\"\n"
                    + "    }\n"
                    + "\n"
                    + "    buildTypes {\n"
                    + "        release {\n"
                    + "            isMinifyEnabled = false\n"
                    + "            proguardFiles(getDefaultProguardFile(\"proguard-android-optimize.txt\"),"
                    + " \"proguard-rules.pro\")\n"
                    + "        }\n"
                    + "    }\n"
                    + "\n"
                    + "    compileOptions {\n"
                    + "        sourceCompatibility = JavaVersion.VERSION_17\n"
                    + "        targetCompatibility = JavaVersion.VERSION_17\n"
                    + "    }\n"
                    + "}$0"),
            new Template("task", "A task with an action", PROJECT,
                    "tasks.register('${1:name}') {\n"
                    + "    doLast {\n"
                    + "        $0\n"
                    + "    }\n"
                    + "}",
                    "tasks.register(\"${1:name}\") {\n"
                    + "    doLast {\n"
                    + "        $0\n"
                    + "    }\n"
                    + "}"),
            new Template("toolchain", "Java toolchain for the whole project", PROJECT,
                    "java {\n"
                    + "    toolchain {\n"
                    + "        languageVersion = JavaLanguageVersion.of(${1:17})\n"
                    + "    }\n"
                    + "}$0",
                    "java {\n"
                    + "    toolchain {\n"
                    + "        languageVersion = JavaLanguageVersion.of(${1:17})\n"
                    + "    }\n"
                    + "}$0"),
            new Template("toolchain", "Java toolchain", "java",
                    "toolchain {\n"
                    + "    languageVersion = JavaLanguageVersion.of(${1:17})\n"
                    + "}$0",
                    "toolchain {\n"
                    + "    languageVersion = JavaLanguageVersion.of(${1:17})\n"
                    + "}$0"),
            new Template("sourceSets", "Source directories that are not src/main/java", PROJECT,
                    "sourceSets {\n"
                    + "    main {\n"
                    + "        java { srcDirs = ['${1:src}'] }\n"
                    + "    }\n"
                    + "}$0",
                    "sourceSets {\n"
                    + "    main {\n"
                    + "        java { setSrcDirs(listOf(\"${1:src}\")) }\n"
                    + "    }\n"
                    + "}$0"),
            new Template("maven", "A Maven repository by its address", "repositories",
                    "maven {\n"
                    + "    url '${1:https://}'\n"
                    + "}$0",
                    "maven {\n"
                    + "    url = uri(\"${1:https://}\")\n"
                    + "}$0"),
            new Template("jitpack", "The JitPack repository", "repositories",
                    "maven { url 'https://jitpack.io' }$0",
                    "maven { url = uri(\"https://jitpack.io\") }$0"),
            new Template("junit5", "JUnit 5 on the JUnit Platform", "dependencies",
                    "testImplementation platform('org.junit:junit-bom:${1:version}')\n"
                    + "testImplementation 'org.junit.jupiter:junit-jupiter'\n"
                    + "testRuntimeOnly 'org.junit.platform:junit-platform-launcher'$0",
                    "testImplementation(platform(\"org.junit:junit-bom:${1:version}\"))\n"
                    + "testImplementation(\"org.junit.jupiter:junit-jupiter\")\n"
                    + "testRuntimeOnly(\"org.junit.platform:junit-platform-launcher\")$0"),
    };
}
