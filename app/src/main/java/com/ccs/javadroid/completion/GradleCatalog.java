package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The strings people put into a build script far more often than any others:
 * plugin ids, the coordinates of widely used libraries, repository addresses.
 *
 * <p>There is no index of Maven Central on the device and no network call is
 * made while typing, so this is a hand-kept list and nothing more. It names
 * artifacts, not versions: a version written here would be stale the day
 * after, and a completion that inserts an old version does more harm than one
 * that leaves the last field to the user. The single exception is JUnit 4,
 * whose line ended at 4.13.2.</p>
 */
final class GradleCatalog {

    /** Belongs in a test configuration. */
    static final int TEST = 1;
    /** An annotation or symbol processor. */
    static final int PROCESSOR = 1 << 1;
    /** A bill of materials, for {@code platform(…)}. */
    static final int BOM = 1 << 2;
    /** A Gradle plugin, for {@code classpath}. */
    static final int PLUGIN = 1 << 3;
    /** Only useful in an Android project. */
    static final int ANDROID = 1 << 4;
    /** Still works, superseded by something else in the list. */
    static final int LEGACY = 1 << 5;
    /** Ships with Gradle itself. */
    static final int CORE = 1 << 6;
    /** The desugaring library. */
    static final int DESUGAR = 1 << 7;

    /** One entry: the text to insert and a few words about it. */
    static final class Item {
        @NonNull final String text;
        @NonNull final String description;
        final int flags;

        Item(@NonNull String text, @NonNull String description, int flags) {
            this.text = text;
            this.description = description;
            this.flags = flags;
        }

        boolean is(int flag) {
            return (flags & flag) != 0;
        }
    }

    private GradleCatalog() {}

    private static Item[] items(int flags, String... pairs) {
        Item[] out = new Item[pairs.length / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = new Item(pairs[2 * i], pairs[2 * i + 1], flags);
        }
        return out;
    }

    private static Item[] join(Item[]... groups) {
        List<Item> all = new ArrayList<>();
        for (Item[] group : groups) {
            for (Item item : group) all.add(item);
        }
        return all.toArray(new Item[0]);
    }

    static final Item[] PLUGIN_IDS = join(
            items(CORE,
                    "java", "Compiles and tests Java",
                    "application", "Runs and packages a Java application",
                    "java-library", "A Java library with api and implementation",
                    "maven-publish", "Publishes to a Maven repository",
                    "groovy", "Compiles Groovy",
                    "signing", "Signs published artifacts",
                    "java-test-fixtures", "Shared test fixtures",
                    "java-gradle-plugin", "Develops a Gradle plugin",
                    "java-platform", "Declares a BOM",
                    "version-catalog", "Publishes a version catalog",
                    "jacoco", "Code coverage",
                    "checkstyle", "Checkstyle",
                    "pmd", "PMD",
                    "idea", "IntelliJ IDEA project files",
                    "eclipse", "Eclipse project files",
                    "base", "Lifecycle tasks only",
                    "distribution", "Builds distribution archives",
                    "war", "Builds a web archive",
                    "scala", "Compiles Scala"),
            items(ANDROID,
                    "com.android.application", "Android app",
                    "com.android.library", "Android library",
                    "org.jetbrains.kotlin.android", "Kotlin for Android",
                    "com.android.test", "Android test module",
                    "com.android.dynamic-feature", "Android dynamic feature",
                    "com.google.devtools.ksp", "Kotlin Symbol Processing",
                    "com.google.dagger.hilt.android", "Hilt",
                    "com.google.gms.google-services", "Google services",
                    "androidx.navigation.safeargs", "Navigation Safe Args",
                    "androidx.navigation.safeargs.kotlin", "Navigation Safe Args for Kotlin",
                    "org.jetbrains.kotlin.plugin.compose", "Compose compiler",
                    "org.jetbrains.kotlin.plugin.parcelize", "Parcelize"),
            items(0,
                    "org.jetbrains.kotlin.jvm", "Kotlin for the JVM",
                    "org.jetbrains.kotlin.kapt", "Kotlin annotation processing",
                    "org.jetbrains.kotlin.multiplatform", "Kotlin Multiplatform",
                    "org.jetbrains.kotlin.plugin.serialization", "kotlinx.serialization",
                    "org.springframework.boot", "Spring Boot",
                    "io.spring.dependency-management", "Spring dependency management",
                    "com.gradleup.shadow", "Fat jar with relocated dependencies",
                    "com.diffplug.spotless", "Code formatting",
                    "org.jetbrains.dokka", "Kotlin API documentation",
                    "io.gitlab.arturbosch.detekt", "Static analysis for Kotlin",
                    "org.jlleitschuh.gradle.ktlint", "ktlint",
                    "com.github.ben-manes.versions", "Reports outdated dependencies",
                    "org.openjfx.javafxplugin", "JavaFX",
                    "org.gradle.toolchains.foojay-resolver-convention", "Downloads JDKs for toolchains"),
            items(LEGACY,
                    "kotlin-android", "Old id of org.jetbrains.kotlin.android",
                    "kotlin-kapt", "Old id of org.jetbrains.kotlin.kapt",
                    "kotlin-parcelize", "Old id of the Parcelize plugin",
                    "com.github.johnrengelman.shadow", "Moved to com.gradleup.shadow"));

    /** What goes into {@code kotlin("…")} inside {@code plugins { }}. */
    static final Item[] KOTLIN_PLUGINS = items(0,
            "jvm", "org.jetbrains.kotlin.jvm",
            "android", "org.jetbrains.kotlin.android",
            "kapt", "org.jetbrains.kotlin.kapt",
            "multiplatform", "org.jetbrains.kotlin.multiplatform",
            "plugin.serialization", "org.jetbrains.kotlin.plugin.serialization",
            "plugin.compose", "org.jetbrains.kotlin.plugin.compose",
            "plugin.parcelize", "org.jetbrains.kotlin.plugin.parcelize");

    /** What goes into {@code kotlin("…")} inside {@code dependencies { }}. */
    static final Item[] KOTLIN_MODULES = items(0,
            "stdlib", "org.jetbrains.kotlin:kotlin-stdlib",
            "reflect", "org.jetbrains.kotlin:kotlin-reflect",
            "test", "org.jetbrains.kotlin:kotlin-test",
            "test-junit", "org.jetbrains.kotlin:kotlin-test-junit",
            "test-junit5", "org.jetbrains.kotlin:kotlin-test-junit5",
            "stdlib-jdk8", "org.jetbrains.kotlin:kotlin-stdlib-jdk8",
            "bom", "org.jetbrains.kotlin:kotlin-bom");

    static final Item[] REPOSITORY_URLS = items(0,
            "https://jitpack.io", "JitPack",
            "https://maven.google.com", "Google",
            "https://repo1.maven.org/maven2", "Maven Central",
            "https://plugins.gradle.org/m2", "Gradle Plugin Portal",
            "https://repo.spring.io/milestone", "Spring milestones");

    /** The values a Java version written as a string takes. */
    static final String[] JAVA_VERSION_NAMES = {"1.8", "11", "17", "21"};

    static final String[] TEST_RUNNERS = {"androidx.test.runner.AndroidJUnitRunner"};
    static final String[] PROGUARD_FILES = {"proguard-android-optimize.txt", "proguard-android.txt"};
    static final String[] FEATURE_PREVIEWS = {"TYPESAFE_PROJECT_ACCESSORS", "STABLE_CONFIGURATION_CACHE"};
    /** Tasks the Java plugins add, whether or not the script mentions them. */
    static final String[] STANDARD_TASKS = {
            "build", "clean", "test", "jar", "assemble", "check", "classes", "testClasses",
            "compileJava", "compileTestJava", "processResources", "javadoc", "run"};

    /** {@code group:artifact:} — the version is for the user to give. */
    static final Item[] LIBRARIES = join(
            items(ANDROID,
                    "androidx.core:core-ktx:", "Kotlin extensions for the Android framework",
                    "androidx.core:core:", "Backports of Android framework APIs",
                    "androidx.appcompat:appcompat:", "AppCompat activities and widgets",
                    "com.google.android.material:material:", "Material Components",
                    "androidx.constraintlayout:constraintlayout:", "ConstraintLayout",
                    "androidx.recyclerview:recyclerview:", "RecyclerView",
                    "androidx.cardview:cardview:", "CardView",
                    "androidx.activity:activity-ktx:", "Activity, Kotlin extensions",
                    "androidx.activity:activity:", "Activity",
                    "androidx.activity:activity-compose:", "Compose in an activity",
                    "androidx.fragment:fragment-ktx:", "Fragment, Kotlin extensions",
                    "androidx.fragment:fragment:", "Fragment",
                    "androidx.lifecycle:lifecycle-runtime-ktx:", "Lifecycle scopes",
                    "androidx.lifecycle:lifecycle-viewmodel-ktx:", "ViewModel, Kotlin extensions",
                    "androidx.lifecycle:lifecycle-livedata-ktx:", "LiveData, Kotlin extensions",
                    "androidx.lifecycle:lifecycle-viewmodel:", "ViewModel",
                    "androidx.lifecycle:lifecycle-livedata:", "LiveData",
                    "androidx.lifecycle:lifecycle-runtime:", "Lifecycle",
                    "androidx.navigation:navigation-fragment-ktx:", "Navigation for fragments",
                    "androidx.navigation:navigation-ui-ktx:", "Navigation UI helpers",
                    "androidx.room:room-runtime:", "Room database",
                    "androidx.room:room-ktx:", "Room, coroutines support",
                    "androidx.viewpager2:viewpager2:", "ViewPager2",
                    "androidx.swiperefreshlayout:swiperefreshlayout:", "Pull to refresh",
                    "androidx.coordinatorlayout:coordinatorlayout:", "CoordinatorLayout",
                    "androidx.drawerlayout:drawerlayout:", "DrawerLayout",
                    "androidx.preference:preference-ktx:", "Settings screens, Kotlin extensions",
                    "androidx.preference:preference:", "Settings screens",
                    "androidx.work:work-runtime-ktx:", "WorkManager, Kotlin extensions",
                    "androidx.work:work-runtime:", "WorkManager",
                    "androidx.datastore:datastore-preferences:", "DataStore preferences",
                    "androidx.annotation:annotation:", "Support annotations",
                    "androidx.multidex:multidex:", "Multidex for old API levels",
                    "androidx.compose.ui:ui:", "Compose UI",
                    "androidx.compose.material3:material3:", "Compose Material 3",
                    "androidx.compose.material:material:", "Compose Material",
                    "androidx.compose.foundation:foundation:", "Compose foundation",
                    "androidx.compose.ui:ui-tooling-preview:", "Compose previews",
                    "androidx.compose.ui:ui-tooling:", "Compose tooling",
                    "com.google.dagger:hilt-android:", "Hilt for Android",
                    "com.github.bumptech.glide:glide:", "Image loading",
                    "io.coil-kt:coil:", "Image loading with coroutines",
                    "com.squareup.picasso:picasso:", "Image loading",
                    "com.jakewharton.timber:timber:", "Logging",
                    "io.reactivex.rxjava3:rxandroid:", "RxJava bindings for Android",
                    "org.jetbrains.kotlinx:kotlinx-coroutines-android:", "Coroutines on the main thread",
                    "com.google.android.gms:play-services-maps:", "Google Maps",
                    "com.google.android.gms:play-services-location:", "Fused location",
                    "com.google.firebase:firebase-analytics:", "Firebase Analytics"),
            items(ANDROID | BOM,
                    "androidx.compose:compose-bom:", "Versions of the Compose libraries",
                    "com.google.firebase:firebase-bom:", "Versions of the Firebase libraries"),
            items(ANDROID | PROCESSOR,
                    "androidx.room:room-compiler:", "Room annotation processor",
                    "com.google.dagger:hilt-compiler:", "Hilt annotation processor",
                    "com.google.dagger:hilt-android-compiler:", "Hilt annotation processor",
                    "com.github.bumptech.glide:compiler:", "Glide annotation processor"),
            items(ANDROID | TEST,
                    "androidx.test.ext:junit:", "JUnit 4 rules for instrumented tests",
                    "androidx.test.espresso:espresso-core:", "Espresso UI tests",
                    "androidx.test:runner:", "Instrumented test runner",
                    "androidx.test:core:", "Test APIs for Android components",
                    "androidx.test:rules:", "JUnit rules for Android",
                    "org.robolectric:robolectric:", "Android tests on the JVM"),
            items(ANDROID | DESUGAR,
                    "com.android.tools:desugar_jdk_libs:", "Newer Java APIs on old Android"),
            items(0,
                    "org.jetbrains.kotlin:kotlin-stdlib:", "Kotlin standard library",
                    "org.jetbrains.kotlin:kotlin-stdlib-jdk8:", "Kotlin standard library, JDK 8",
                    "org.jetbrains.kotlin:kotlin-reflect:", "Kotlin reflection",
                    "org.jetbrains.kotlinx:kotlinx-coroutines-core:", "Coroutines",
                    "org.jetbrains.kotlinx:kotlinx-serialization-json:", "JSON serialization",
                    "org.jetbrains.kotlinx:kotlinx-datetime:", "Date and time for Kotlin",
                    "com.google.code.gson:gson:", "JSON for Java",
                    "com.squareup.okhttp3:okhttp:", "HTTP client",
                    "com.squareup.okhttp3:logging-interceptor:", "Logs OkHttp traffic",
                    "com.squareup.okio:okio:", "I/O for OkHttp",
                    "com.squareup.retrofit2:retrofit:", "Type-safe HTTP client",
                    "com.squareup.retrofit2:converter-gson:", "Retrofit with Gson",
                    "com.squareup.retrofit2:converter-moshi:", "Retrofit with Moshi",
                    "com.squareup.retrofit2:converter-scalars:", "Retrofit with plain strings",
                    "com.squareup.moshi:moshi:", "JSON for Java and Kotlin",
                    "com.squareup.moshi:moshi-kotlin:", "Moshi with Kotlin reflection",
                    "com.google.guava:guava:", "Google core libraries",
                    "org.apache.commons:commons-lang3:", "Helpers for java.lang",
                    "commons-io:commons-io:", "Helpers for files and streams",
                    "org.apache.commons:commons-collections4:", "More collections",
                    "org.apache.commons:commons-text:", "String algorithms",
                    "org.apache.commons:commons-math3:", "Mathematics and statistics",
                    "org.apache.commons:commons-csv:", "CSV files",
                    "commons-codec:commons-codec:", "Base64, hex, digests",
                    "commons-cli:commons-cli:", "Command line options",
                    "org.slf4j:slf4j-api:", "Logging facade",
                    "org.slf4j:slf4j-simple:", "SLF4J printing to System.err",
                    "ch.qos.logback:logback-classic:", "Logback",
                    "org.apache.logging.log4j:log4j-core:", "Log4j 2",
                    "org.apache.logging.log4j:log4j-api:", "Log4j 2 API",
                    "com.fasterxml.jackson.core:jackson-databind:", "JSON data binding",
                    "com.fasterxml.jackson.core:jackson-core:", "JSON streaming",
                    "com.fasterxml.jackson.core:jackson-annotations:", "Jackson annotations",
                    "com.fasterxml.jackson.module:jackson-module-kotlin:", "Jackson for Kotlin",
                    "com.fasterxml.jackson.datatype:jackson-datatype-jsr310:", "Jackson for java.time",
                    "org.json:json:", "org.json",
                    "org.jsoup:jsoup:", "HTML parser",
                    "org.yaml:snakeyaml:", "YAML",
                    "com.google.dagger:dagger:", "Dependency injection",
                    "io.reactivex.rxjava3:rxjava:", "Reactive streams",
                    "org.jetbrains:annotations:", "@NotNull and @Nullable",
                    "com.google.code.findbugs:jsr305:", "JSR-305 annotations",
                    "javax.inject:javax.inject:1", "@Inject",
                    "jakarta.inject:jakarta.inject-api:", "@Inject, Jakarta",
                    "info.picocli:picocli:", "Command line applications",
                    "com.formdev:flatlaf:", "Flat look and feel for Swing",
                    "com.miglayout:miglayout-swing:", "MigLayout for Swing",
                    "org.xerial:sqlite-jdbc:", "SQLite driver",
                    "com.h2database:h2:", "H2 database",
                    "org.postgresql:postgresql:", "PostgreSQL driver",
                    "com.mysql:mysql-connector-j:", "MySQL driver",
                    "com.zaxxer:HikariCP:", "Connection pool",
                    "com.google.protobuf:protobuf-java:", "Protocol Buffers",
                    "com.google.zxing:core:", "Barcodes and QR codes",
                    "org.apache.poi:poi-ooxml:", "Excel and Word files",
                    "com.opencsv:opencsv:", "CSV files",
                    "net.java.dev.jna:jna:", "Native libraries without JNI",
                    "io.ktor:ktor-client-core:", "Ktor HTTP client",
                    "io.ktor:ktor-client-okhttp:", "Ktor on OkHttp",
                    "org.springframework.boot:spring-boot-starter:", "Spring Boot",
                    "org.springframework.boot:spring-boot-starter-web:", "Spring Boot web",
                    "org.springframework:spring-context:", "Spring"),
            items(PROCESSOR,
                    "org.projectlombok:lombok:", "Generates getters, builders, loggers",
                    "com.google.dagger:dagger-compiler:", "Dagger annotation processor",
                    "com.squareup.moshi:moshi-kotlin-codegen:", "Moshi adapters at compile time",
                    "info.picocli:picocli-codegen:", "picocli annotation processor"),
            items(BOM,
                    "org.junit:junit-bom:", "Versions of the JUnit 5 modules",
                    "org.jetbrains.kotlin:kotlin-bom:", "Versions of the Kotlin libraries",
                    "org.jetbrains.kotlinx:kotlinx-coroutines-bom:", "Versions of the coroutines modules",
                    "com.squareup.okhttp3:okhttp-bom:", "Versions of the OkHttp modules",
                    "org.springframework.boot:spring-boot-dependencies:", "Versions Spring Boot manages"),
            items(TEST,
                    "junit:junit:4.13.2", "JUnit 4",
                    "org.junit.jupiter:junit-jupiter:", "JUnit 5",
                    "org.junit.jupiter:junit-jupiter-api:", "JUnit 5 API",
                    "org.junit.jupiter:junit-jupiter-engine:", "JUnit 5 engine",
                    "org.junit.jupiter:junit-jupiter-params:", "JUnit 5 parameterized tests",
                    "org.junit.platform:junit-platform-launcher:", "JUnit Platform launcher",
                    "org.junit.vintage:junit-vintage-engine:", "Runs JUnit 4 tests on JUnit 5",
                    "org.mockito:mockito-core:", "Mocks",
                    "org.mockito:mockito-junit-jupiter:", "Mockito with JUnit 5",
                    "org.mockito.kotlin:mockito-kotlin:", "Mockito for Kotlin",
                    "io.mockk:mockk:", "Mocks for Kotlin",
                    "org.assertj:assertj-core:", "Fluent assertions",
                    "org.hamcrest:hamcrest:", "Matchers",
                    "com.google.truth:truth:", "Fluent assertions",
                    "org.jetbrains.kotlin:kotlin-test:", "Kotlin test assertions",
                    "org.jetbrains.kotlin:kotlin-test-junit:", "kotlin.test on JUnit 4",
                    "org.jetbrains.kotlin:kotlin-test-junit5:", "kotlin.test on JUnit 5",
                    "org.jetbrains.kotlinx:kotlinx-coroutines-test:", "Testing coroutines",
                    "com.squareup.okhttp3:mockwebserver:", "A scriptable web server for tests",
                    "org.springframework.boot:spring-boot-starter-test:", "Spring Boot tests"),
            items(PLUGIN,
                    "com.android.tools.build:gradle:", "Android Gradle plugin",
                    "org.jetbrains.kotlin:kotlin-gradle-plugin:", "Kotlin Gradle plugin",
                    "com.google.gms:google-services:", "Google services plugin",
                    "com.google.dagger:hilt-android-gradle-plugin:", "Hilt plugin",
                    "androidx.navigation:navigation-safe-args-gradle-plugin:", "Safe Args plugin"));

    /** {@code group:artifact} of a coordinate, whatever follows. */
    @NonNull
    static String moduleOf(@NonNull String coordinate) {
        int first = coordinate.indexOf(':');
        if (first < 0) return coordinate;
        int second = coordinate.indexOf(':', first + 1);
        return second < 0 ? coordinate : coordinate.substring(0, second);
    }

    /** Every group in the list, for {@code group: '…'}. */
    @NonNull
    static Set<String> groups() {
        Set<String> out = new LinkedHashSet<>();
        for (Item item : LIBRARIES) {
            if (!item.is(PLUGIN)) out.add(item.text.substring(0, item.text.indexOf(':')));
        }
        return out;
    }

    /** The artifacts of a group, or of every group when it is null: for {@code name: '…'}. */
    @NonNull
    static Set<String> artifacts(String group) {
        Set<String> out = new LinkedHashSet<>();
        for (Item item : LIBRARIES) {
            if (item.is(PLUGIN)) continue;
            String module = moduleOf(item.text);
            int colon = module.indexOf(':');
            if (group == null || group.equals(module.substring(0, colon))) {
                out.add(module.substring(colon + 1));
            }
        }
        return out;
    }
}
