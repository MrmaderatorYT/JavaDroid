package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What can be written where in a Gradle build script.
 *
 * <p>The scripts are typed against a model nobody on a phone can ask for: it
 * lives in Gradle and its plugins, and this app never runs either. So the part
 * of it that people actually write is set down here by hand, as a tree — a
 * block, the properties and calls that belong in it, the blocks inside it —
 * for the core Java plugins, the Android plugin and the settings script.</p>
 *
 * <p>Both dialects are described at once. Most names are spelled the same in
 * Groovy and in Kotlin and differ only in how they are written out, which the
 * engine decides; the ones that really differ ({@code minifyEnabled} and
 * {@code isMinifyEnabled}) are separate entries marked for one dialect.</p>
 */
final class GradleDsl {

    /** What a property holds, as far as it helps to suggest a value for it. */
    enum Value {
        NONE("", null),
        STRING("String", null),
        NUMBER("int", null),
        BOOLEAN("boolean", null),
        JAVA_VERSION("JavaVersion", "JavaVersion"),
        /** A Java version written as a string: {@code jvmTarget = '17'}. */
        JAVA_VERSION_NAME("String", null),
        LANGUAGE_VERSION("JavaLanguageVersion", null),
        JVM_VENDOR("JvmVendorSpec", "JvmVendorSpec"),
        JVM_TARGET("JvmTarget", "JvmTarget"),
        DUPLICATES("DuplicatesStrategy", "DuplicatesStrategy"),
        REPOSITORIES_MODE("RepositoriesMode", "RepositoriesMode"),
        SIGNING_CONFIG("SigningConfig", null),
        FILE("File", null),
        URL("URI", null),
        /** A dependency notation: a coordinate string, {@code project(…)}, {@code files(…)}. */
        DEPENDENCY("", null),
        /** One or more tasks. */
        TASK("Task", null);

        /** How the type is shown next to a suggestion. */
        @NonNull final String label;
        /** The class whose constants are the possible values, when there is one. */
        @Nullable final String type;

        Value(@NonNull String label, @Nullable String type) {
            this.label = label;
            this.type = type;
        }
    }

    /** How an entry is written. */
    enum Form {
        /** {@code name { … }} */
        BLOCK,
        /** {@code name value} or {@code name = value} */
        PROPERTY,
        /** Something only ever followed by a dot: {@code options.encoding}. */
        OBJECT,
        /** {@code name(…)} in both dialects. */
        CALL,
        /** One string argument: {@code name '…'} in Groovy, {@code name("…")} in Kotlin. */
        TEXT,
        /** Arguments without parentheses in Groovy, with them in Kotlin. */
        COMMAND,
        /** Just the name. */
        WORD
    }

    /** One thing that can be written in a block. */
    static final class Entry {
        @NonNull final String name;
        @NonNull final Form form;
        @NonNull Value value = Value.NONE;
        boolean groovy = true;
        boolean kotlin = true;
        /** What the braces after it hold, when it takes any. */
        @Nullable Node child;
        /** Still understood, no longer what one should write. */
        boolean legacy;
        /** Makes sense more than once in a block; a second {@code namespace} does not. */
        boolean repeatable;
        /** Written with {@code =} even where Groovy would allow a space. */
        boolean assign;
        boolean noArguments;
        /** One of the few values almost everyone picks. */
        boolean common;
        @NonNull String doc = "";
        @Nullable String groovySnippet;
        @Nullable String kotlinSnippet;
        /** In Kotlin there is no such top-level name; it is reached through this object. */
        @Nullable String via;
        @Nullable Candidate.Kind kind;

        Entry(@NonNull String name, @NonNull Form form) {
            this.name = name;
            this.form = form;
        }

        boolean in(boolean kotlinDsl) {
            return kotlinDsl ? kotlin : groovy;
        }

        Entry groovy() { kotlin = false; return this; }
        Entry kotlin() { groovy = false; return this; }
        Entry legacy() { legacy = true; return this; }
        Entry assign() { assign = true; return this; }
        Entry many() { repeatable = true; return this; }
        Entry common() { common = true; return this; }
        Entry value(Value v) { value = v; return this; }
        Entry child(Node node) { child = node; return this; }
        Entry doc(String text) { doc = text; return this; }
        Entry via(String object) { via = object; return this; }
        Entry kind(Candidate.Kind k) { kind = k; return this; }

        /** Snippet bodies that replace the default way of writing the entry. */
        Entry snippets(@Nullable String groovyBody, @Nullable String kotlinBody) {
            groovySnippet = groovyBody;
            kotlinSnippet = kotlinBody;
            return this;
        }
    }

    /** The contents of one block. */
    static final class Node {
        @NonNull final String label;
        @NonNull final List<Entry> entries = new ArrayList<>();
        /** What a block of any other name holds: a build type, a source set, a task. */
        @Nullable Node wildcard;
        /** The names written here are made up by the user: {@code ext { }}. */
        boolean naming;
        /** Gradle allows nothing here but what the block itself defines: {@code plugins { }}. */
        boolean strict;

        Node(@NonNull String label) {
            this.label = label;
        }

        /** The entry of that name, preferring the spelling of the given dialect. */
        @Nullable
        Entry find(@NonNull String name, boolean kotlinDsl) {
            Entry other = null;
            for (Entry e : entries) {
                if (!e.name.equals(name)) continue;
                if (e.in(kotlinDsl)) return e;
                if (other == null) other = e;
            }
            return other;
        }

        private Entry add(String name, Form form) {
            Entry e = new Entry(name, form);
            entries.add(e);
            return e;
        }

        Entry block(String name, @Nullable Node child) {
            return add(name, Form.BLOCK).child(child);
        }

        Entry prop(String name, Value value) {
            return add(name, Form.PROPERTY).value(value);
        }

        void props(Value value, String... names) {
            for (String name : names) prop(name, value);
        }

        /** Boolean properties spelled the same in both dialects. */
        void flags(String... names) {
            for (String name : names) prop(name, Value.BOOLEAN);
        }

        /** Boolean properties that Kotlin sees as {@code isName}. */
        void isFlags(String... names) {
            for (String name : names) {
                prop(name, Value.BOOLEAN).groovy();
                prop("is" + Character.toUpperCase(name.charAt(0)) + name.substring(1),
                        Value.BOOLEAN).kotlin();
            }
        }

        Entry object(String name, @Nullable Node child) {
            return add(name, Form.OBJECT).child(child);
        }

        /** A call without arguments: {@code google()}. */
        Entry call(String name) {
            Entry e = add(name, Form.CALL).many();
            e.noArguments = true;
            return e;
        }

        Entry fn(String name) {
            return add(name, Form.CALL).many();
        }

        void fns(String... names) {
            for (String name : names) fn(name);
        }

        Entry text(String name) {
            return add(name, Form.TEXT).many();
        }

        void texts(String... names) {
            for (String name : names) text(name);
        }

        Entry command(String name) {
            return add(name, Form.COMMAND).many();
        }

        void commands(String... names) {
            for (String name : names) command(name);
        }

        Entry word(String name) {
            return add(name, Form.WORD);
        }

        void constants(String... names) {
            for (String name : names) word(name).kind(Candidate.Kind.ENUM_CONSTANT);
        }
    }

    /** Receives every block of the model with the path that leads to it. */
    interface Visitor {
        void visit(@NonNull List<String> path, @NonNull Node node);
    }

    /** The name a walk gives to a block that may be called anything. */
    static final String SAMPLE_NAME = "sample";

    private static final Node BUILD = new Node("project");
    private static final Node SETTINGS = new Node("settings");
    /** Valid in any block of either script. */
    private static final Node GENERAL = new Node("general");
    private static final Map<String, Node> TYPES = new HashMap<>();
    private static final Map<String, Node> OBJECTS = new HashMap<>();
    private static final Node SETTINGS_ROOT_PROJECT = new Node("rootProject");
    private static final Map<String, Value> VALUE_BY_NAME = new HashMap<>();
    private static final Set<String> GROOVY_ONLY = new HashSet<>();
    private static final Set<String> KOTLIN_ONLY = new HashSet<>();
    private static final Set<String> PROPERTIES = new HashSet<>();

    static {
        describe();
        index();
    }

    private GradleDsl() {}

    @NonNull
    static Node root(boolean settingsScript) {
        return settingsScript ? SETTINGS : BUILD;
    }

    @NonNull
    static Node general() {
        return GENERAL;
    }

    /** The static members of a class a script refers to by name: {@code JavaVersion}. */
    @Nullable
    static Node type(@NonNull String name) {
        return TYPES.get(name);
    }

    /** The members of an object every script has: {@code project}, {@code layout}. */
    @Nullable
    static Node object(@NonNull String name, boolean settingsScript) {
        if (settingsScript && name.equals("rootProject")) return SETTINGS_ROOT_PROJECT;
        return OBJECTS.get(name);
    }

    /** What a property of that name holds wherever it appears, when that is unambiguous. */
    @NonNull
    static Value valueOf(@NonNull String name) {
        Value v = VALUE_BY_NAME.get(name);
        return v == null ? Value.NONE : v;
    }

    /** Whether some block has a property of that name. */
    static boolean isProperty(@NonNull String name) {
        return PROPERTIES.contains(name);
    }

    /** Whether the name is spelled that way in the other dialect only. */
    static boolean foreignTo(@NonNull String name, boolean kotlinDsl) {
        return (kotlinDsl ? GROOVY_ONLY : KOTLIN_ONLY).contains(name);
    }

    /** Visits every block reachable from the root, each by every path that leads to it. */
    static void walk(boolean settingsScript, boolean kotlinDsl, @NonNull Visitor visitor) {
        walk(root(settingsScript), new ArrayList<String>(), new ArrayList<Node>(), kotlinDsl, visitor);
    }

    private static void walk(Node node, List<String> path, List<Node> above, boolean kotlinDsl,
                             Visitor visitor) {
        if (above.contains(node)) return;
        visitor.visit(new ArrayList<>(path), node);
        above.add(node);
        for (Entry e : node.entries) {
            if (e.child == null || !e.in(kotlinDsl) || (kotlinDsl && e.via != null)) continue;
            path.add(e.name);
            walk(e.child, path, above, kotlinDsl, visitor);
            path.remove(path.size() - 1);
        }
        if (node.wildcard != null) {
            path.add(SAMPLE_NAME);
            walk(node.wildcard, path, above, kotlinDsl, visitor);
            path.remove(path.size() - 1);
        }
        above.remove(above.size() - 1);
    }

    // ── The model ───────────────────────────────────────────────────────────

    private static void describe() {
        Node code = new Node("code");
        Node extra = new Node("ext");
        extra.naming = true;
        extra.fn("set");

        Node repositories = repositories();
        Node dependencies = dependencies(false);
        Node plugins = plugins();
        Node task = new Node("task");
        Node tasks = tasks(task, code);
        Node sourceSets = javaSourceSets();
        Node configurations = configurations();

        // ── The build script itself ─────────────────────────────────────────
        BUILD.block("plugins", plugins).doc("Plugins applied to this project");
        BUILD.block("android", android(code)).doc("Android plugin configuration");
        BUILD.block("dependencies", dependencies).doc("Libraries the project needs");
        BUILD.block("repositories", repositories).doc("Where dependencies are downloaded from");
        BUILD.block("java", java()).doc("Java plugin configuration");
        BUILD.block("kotlin", kotlin(sourceSets)).doc("Kotlin plugin configuration");
        BUILD.block("application", application()).doc("Runnable application settings");
        BUILD.prop("group", Value.STRING).doc("Group id of the project");
        BUILD.prop("version", Value.STRING).doc("Version of the project");
        BUILD.prop("description", Value.STRING);
        BUILD.block("sourceSets", sourceSets).doc("Source and resource directories");
        BUILD.block("tasks", tasks);
        BUILD.command("task").groovy()
                .snippets("task ${1:name} {\n    $0\n}", null).doc("Declares a task");
        BUILD.command("apply")
                .snippets("apply plugin: '$0'", "apply(plugin = \"$0\")").doc("Applies a plugin or a script");
        BUILD.block("ext", extra).groovy().doc("Extra properties");
        BUILD.object("extra", extra).kotlin().doc("Extra properties");

        Node buildscript = new Node("buildscript");
        buildscript.block("repositories", repositories);
        buildscript.block("dependencies", dependencies(true));
        buildscript.block("ext", extra).groovy();
        buildscript.block("configurations", configurations);
        BUILD.block("buildscript", buildscript).doc("Classpath of the build script itself");
        BUILD.block("allprojects", BUILD).doc("This project and its subprojects");
        BUILD.block("subprojects", BUILD).doc("Every subproject");
        BUILD.block("configurations", configurations);

        for (String name : new String[] {"test", "jar", "compileJava", "compileTestJava",
                "compileKotlin", "javadoc", "run", "clean", "processResources", "wrapper"}) {
            Entry inTasks = tasks.find(name, false);
            BUILD.block(name, inTasks == null ? task : inTasks.child).via("tasks");
        }

        Node pom = new Node("pom");
        pom.props(Value.STRING, "name", "description", "url");
        for (Entry e : pom.entries) e.assign();
        Node publication = new Node("publication");
        publication.fn("from").snippets("from components.java$0", "from(components[\"java\"])$0");
        publication.props(Value.STRING, "groupId", "artifactId", "version");
        publication.command("artifact");
        publication.block("pom", pom);
        Node publications = new Node("publications");
        publications.wildcard = publication;
        publications.text("create").kotlin()
                .snippets(null, "create<MavenPublication>(\"${1:maven}\") {\n    $0\n}");
        Node publishing = new Node("publishing");
        publishing.block("publications", publications);
        publishing.block("repositories", repositories);
        BUILD.block("publishing", publishing).doc("maven-publish plugin");

        Node signing = new Node("signing");
        signing.command("sign");
        signing.call("useGpgCmd");
        signing.fn("useInMemoryPgpKeys");
        signing.prop("required", Value.BOOLEAN).assign().groovy();
        signing.prop("isRequired", Value.BOOLEAN).kotlin();
        BUILD.block("signing", signing);

        Node artifacts = new Node("artifacts");
        artifacts.command("archives");
        artifacts.fn("add");
        BUILD.block("artifacts", artifacts);

        Node base = new Node("base");
        base.prop("archivesName", Value.STRING).assign();
        BUILD.block("base", base);

        Node kapt = new Node("kapt");
        kapt.flags("correctErrorTypes", "useBuildCache", "includeCompileClasspath");
        Node kaptArguments = new Node("arguments");
        kaptArguments.fn("arg");
        kapt.block("arguments", kaptArguments);
        BUILD.block("kapt", kapt);
        Node ksp = new Node("ksp");
        ksp.fn("arg");
        BUILD.block("ksp", ksp);

        BUILD.block("afterEvaluate", BUILD);
        BUILD.command("defaultTasks");
        BUILD.prop("archivesBaseName", Value.STRING).assign().groovy().legacy();
        BUILD.prop("sourceCompatibility", Value.JAVA_VERSION).groovy().legacy();
        BUILD.prop("targetCompatibility", Value.JAVA_VERSION).groovy().legacy();
        BUILD.prop("mainClassName", Value.STRING).assign().groovy().legacy();

        settings(repositories, plugins, buildscript);
        objects(tasks, configurations, extra);
        types();
        everywhere();
    }

    private static Node plugins() {
        Node plugins = new Node("plugins");
        plugins.strict = true;
        plugins.text("id").doc("Applies a plugin by its id");
        plugins.text("kotlin").kotlin().doc("A Kotlin plugin: kotlin(\"jvm\")");
        plugins.fn("alias").snippets("alias(libs.plugins.$0)", "alias(libs.plugins.$0)")
                .doc("A plugin from the version catalog");
        for (String name : new String[] {"java", "application", "java-library", "groovy",
                "maven-publish", "signing", "java-test-fixtures", "java-gradle-plugin",
                "kotlin-dsl", "jacoco", "checkstyle", "pmd", "idea", "eclipse", "base",
                "distribution", "war", "scala", "java-platform", "version-catalog"}) {
            plugins.word(name).kotlin().kind(Candidate.Kind.PROPERTY).doc("Core plugin");
        }
        plugins.text("version").snippets("version '$0'", "version \"$0\"")
                .doc("After id: the version of the plugin");
        plugins.command("apply").snippets("apply false", "apply false")
                .doc("After id: resolve the plugin without applying it");
        return plugins;
    }

    private static Node repositories() {
        Node credentials = new Node("credentials");
        credentials.props(Value.STRING, "username", "password");
        Node content = new Node("content");
        content.texts("includeGroup", "includeGroupByRegex", "includeGroupAndSubgroups",
                "excludeGroup", "excludeGroupByRegex");
        content.commands("includeModule", "excludeModule");
        Node mavenContent = new Node("mavenContent");
        mavenContent.call("releasesOnly");
        mavenContent.call("snapshotsOnly");
        Node metadataSources = new Node("metadataSources");
        metadataSources.call("mavenPom");
        metadataSources.call("artifact");
        metadataSources.call("gradleMetadata");

        Node maven = new Node("maven");
        maven.prop("url", Value.URL).doc("Address of the repository");
        maven.prop("name", Value.STRING);
        maven.block("credentials", credentials);
        maven.block("content", content);
        maven.block("mavenContent", mavenContent);
        maven.block("metadataSources", metadataSources);
        maven.prop("allowInsecureProtocol", Value.BOOLEAN).assign().groovy();
        maven.prop("isAllowInsecureProtocol", Value.BOOLEAN).kotlin();

        Node ivy = new Node("ivy");
        ivy.prop("url", Value.URL);
        ivy.prop("name", Value.STRING);
        ivy.block("credentials", credentials);
        ivy.block("content", content);

        Node flatDir = new Node("flatDir");
        flatDir.command("dirs").snippets("dirs '$0'", "dirs(\"$0\")");

        Node repositories = new Node("repositories");
        repositories.call("google").doc("Google's Maven repository");
        repositories.call("mavenCentral").doc("Maven Central");
        repositories.call("gradlePluginPortal").doc("Gradle Plugin Portal");
        repositories.call("mavenLocal").doc("The local ~/.m2 repository");
        repositories.block("maven", maven).many().doc("A Maven repository at a URL");
        repositories.block("ivy", ivy).many();
        repositories.block("flatDir", flatDir).doc("Jars in a directory");
        repositories.call("jcenter").legacy().doc("Shut down; use mavenCentral()");
        return repositories;
    }

    /** @param buildscript the dependencies of the build script, where {@code classpath} leads */
    private static Node dependencies(boolean buildscript) {
        Node versionConstraint = new Node("version");
        versionConstraint.texts("strictly", "require", "prefer", "reject");
        Node dependency = new Node("dependency");
        dependency.command("exclude").snippets("exclude group: '$1', module: '$0'",
                "exclude(group = \"$1\", module = \"$0\")").doc("Leaves out a transitive dependency");
        dependency.prop("transitive", Value.BOOLEAN).assign().groovy();
        dependency.prop("isTransitive", Value.BOOLEAN).kotlin();
        dependency.prop("changing", Value.BOOLEAN).assign().groovy();
        dependency.prop("isChanging", Value.BOOLEAN).kotlin();
        dependency.text("because");
        dependency.block("version", versionConstraint);

        Node dependencies = new Node("dependencies");
        dependencies.wildcard = dependency;
        String[][] configurations = {
                {"implementation", "Compile and runtime; not exposed to consumers"},
                {"api", "Compile and runtime; exposed to consumers"},
                {"compileOnly", "Compile time only"},
                {"runtimeOnly", "Runtime only"},
                {"annotationProcessor", "Annotation processors"},
                {"testImplementation", "Tests: compile and runtime"},
                {"testCompileOnly", "Tests: compile time only"},
                {"testRuntimeOnly", "Tests: runtime only"},
                {"testAnnotationProcessor", "Tests: annotation processors"},
                {"androidTestImplementation", "Instrumented tests"},
                {"debugImplementation", "Debug build type only"},
                {"releaseImplementation", "Release build type only"},
                {"kapt", "Kotlin annotation processors"},
                {"ksp", "Kotlin symbol processors"},
                {"coreLibraryDesugaring", "The desugaring library"},
                {"compileOnlyApi", "Compile time only; exposed to consumers"},
                {"testApi", "Tests: exposed to consumers"},
                {"androidTestCompileOnly", "Instrumented tests: compile time only"},
                {"androidTestRuntimeOnly", "Instrumented tests: runtime only"},
                {"androidTestUtil", "Helper APKs for instrumented tests"},
                {"testFixturesImplementation", "Test fixtures"},
                {"testFixturesApi", "Test fixtures; exposed to consumers"},
                {"kaptTest", "Kotlin annotation processors for tests"},
                {"lintChecks", "Custom lint checks"},
        };
        Entry classpath = null;
        if (buildscript) {
            classpath = dependencies.text("classpath").doc("Plugins the build script loads");
        }
        for (String[] c : configurations) {
            dependencies.text(c[0]).value(Value.DEPENDENCY).child(dependency).doc(c[1]);
        }
        if (classpath == null) {
            classpath = dependencies.text("classpath").doc("Used inside buildscript { }");
        }
        classpath.value(Value.DEPENDENCY).child(dependency);
        for (String old : new String[] {"compile", "testCompile", "runtime", "provided"}) {
            dependencies.text(old).value(Value.DEPENDENCY).child(dependency).legacy()
                    .doc("Removed from Gradle; still read here");
        }
        dependencies.block("constraints", dependencies);
        Node module = new Node("module");
        module.fn("replacedBy");
        Node modules = new Node("modules");
        modules.text("module").child(module);
        dependencies.block("modules", modules);
        dependencies.fn("add");

        // Not statements of their own: what a configuration is given instead of a coordinate.
        dependencies.fn("project").snippets("project(':$0')", "project(\":$0\")")
                .doc("Another project of this build");
        dependencies.fn("platform").snippets("platform('$0')", "platform(\"$0\")")
                .doc("A BOM that sets versions");
        dependencies.fn("enforcedPlatform")
                .snippets("enforcedPlatform('$0')", "enforcedPlatform(\"$0\")");
        dependencies.fn("files").snippets("files('$0')", "files(\"$0\")").doc("Local jar files");
        dependencies.fn("fileTree").snippets("fileTree(dir: '${1:libs}', include: ['*.jar'])$0",
                "fileTree(mapOf(\"dir\" to \"${1:libs}\", \"include\" to listOf(\"*.jar\")))$0")
                .doc("Every jar in a directory");
        dependencies.fn("kotlin").kotlin().snippets(null, "kotlin(\"$0\")")
                .doc("A Kotlin module: kotlin(\"stdlib\")");
        dependencies.fn("testFixtures");
        dependencies.call("gradleApi");
        dependencies.call("localGroovy");
        return dependencies;
    }

    private static Node configurations() {
        Node resolutionStrategy = new Node("resolutionStrategy");
        resolutionStrategy.command("force");
        resolutionStrategy.call("failOnVersionConflict");
        resolutionStrategy.fn("cacheChangingModulesFor");
        resolutionStrategy.fn("cacheDynamicVersionsFor");
        resolutionStrategy.block("eachDependency", null);
        Node configuration = new Node("configuration");
        configuration.command("extendsFrom");
        configuration.command("exclude").snippets("exclude group: '$1', module: '$0'",
                "exclude(group = \"$1\", module = \"$0\")");
        configuration.block("resolutionStrategy", resolutionStrategy);
        configuration.prop("transitive", Value.BOOLEAN).assign().groovy();
        configuration.prop("isTransitive", Value.BOOLEAN).kotlin();
        configuration.prop("canBeResolved", Value.BOOLEAN).assign().groovy();
        configuration.prop("isCanBeResolved", Value.BOOLEAN).kotlin();
        configuration.prop("canBeConsumed", Value.BOOLEAN).assign().groovy();
        configuration.prop("isCanBeConsumed", Value.BOOLEAN).kotlin();
        configuration.prop("description", Value.STRING).assign();

        Node configurations = new Node("configurations");
        configurations.wildcard = configuration;
        configurations.block("all", configuration).many().doc("Every configuration");
        for (String name : new String[] {"implementation", "api", "compileOnly", "runtimeOnly",
                "testImplementation", "compileClasspath", "runtimeClasspath"}) {
            configurations.block(name, configuration);
        }
        container(configurations, true);
        return configurations;
    }

    /** The calls Kotlin reaches the elements of a named container with. */
    private static void container(Node node, boolean creates) {
        node.text("getByName").kotlin().snippets(null, "getByName(\"$1\") {\n    $0\n}")
                .doc("Configures an existing element");
        node.text("named").kotlin().snippets(null, "named(\"$1\") {\n    $0\n}")
                .doc("Configures an existing element, lazily");
        if (creates) {
            node.text("create").kotlin().snippets(null, "create(\"$1\") {\n    $0\n}")
                    .doc("Adds an element");
            node.text("register").kotlin().snippets(null, "register(\"$1\") {\n    $0\n}")
                    .doc("Adds an element, lazily");
        }
    }

    private static Node java() {
        Node toolchain = new Node("toolchain");
        toolchain.prop("languageVersion", Value.LANGUAGE_VERSION).assign()
                .doc("The Java version to compile and run with");
        toolchain.prop("vendor", Value.JVM_VENDOR).assign();
        Node modularity = new Node("modularity");
        modularity.prop("inferModulePath", Value.BOOLEAN).assign();

        Node java = new Node("java");
        java.block("toolchain", toolchain).doc("The JDK the build uses");
        java.prop("sourceCompatibility", Value.JAVA_VERSION).doc("Language level of the sources");
        java.prop("targetCompatibility", Value.JAVA_VERSION).doc("Bytecode version produced");
        java.call("withSourcesJar").doc("Also builds a sources jar");
        java.call("withJavadocJar").doc("Also builds a javadoc jar");
        java.object("modularity", modularity);
        return java;
    }

    private static Node kotlin(Node sourceSets) {
        Node compilerOptions = compilerOptions();
        Node kotlin = new Node("kotlin");
        kotlin.fn("jvmToolchain").doc("The JDK version Kotlin compiles with");
        kotlin.block("compilerOptions", compilerOptions);
        kotlin.block("sourceSets", sourceSets);
        kotlin.call("explicitApi");
        return kotlin;
    }

    private static Node compilerOptions() {
        Node compilerOptions = new Node("compilerOptions");
        compilerOptions.prop("jvmTarget", Value.JVM_TARGET).assign();
        compilerOptions.prop("freeCompilerArgs", Value.NONE)
                .snippets("freeCompilerArgs.add('$0')", "freeCompilerArgs.add(\"$0\")");
        compilerOptions.prop("allWarningsAsErrors", Value.BOOLEAN).assign();
        return compilerOptions;
    }

    private static Node kotlinOptions() {
        Node kotlinOptions = new Node("kotlinOptions");
        kotlinOptions.prop("jvmTarget", Value.JAVA_VERSION_NAME).assign()
                .doc("Bytecode version Kotlin produces");
        kotlinOptions.prop("freeCompilerArgs", Value.NONE)
                .snippets("freeCompilerArgs += ['$0']", "freeCompilerArgs += listOf(\"$0\")");
        kotlinOptions.prop("allWarningsAsErrors", Value.BOOLEAN).assign();
        kotlinOptions.prop("apiVersion", Value.STRING).assign();
        kotlinOptions.prop("suppressWarnings", Value.BOOLEAN).assign();
        return kotlinOptions;
    }

    private static Node application() {
        Node application = new Node("application");
        application.prop("mainClass", Value.STRING).assign().doc("The class with main()");
        application.prop("mainModule", Value.STRING).assign();
        application.prop("applicationName", Value.STRING).assign();
        application.prop("applicationDefaultJvmArgs", Value.NONE).assign()
                .snippets("applicationDefaultJvmArgs = ['$0']",
                        "applicationDefaultJvmArgs = listOf(\"$0\")");
        application.prop("mainClassName", Value.STRING).assign().groovy().legacy()
                .doc("Replaced by mainClass");
        return application;
    }

    private static Node sourceDirectories() {
        Node dirs = new Node("sourceDirectories");
        dirs.command("srcDirs").snippets("srcDirs = ['$0']", "srcDirs(\"$0\")")
                .doc("The directories, replacing the default");
        dirs.text("srcDir").doc("Adds a directory");
        dirs.texts("include", "exclude");
        dirs.fn("setSrcDirs").kotlin().snippets(null, "setSrcDirs(listOf(\"$0\"))");
        return dirs;
    }

    private static Node javaSourceSets() {
        Node dirs = sourceDirectories();
        Node sourceSet = new Node("sourceSet");
        sourceSet.block("java", dirs).doc("Java sources");
        sourceSet.block("resources", dirs).doc("Resources copied to the output");
        sourceSet.block("kotlin", dirs).doc("Kotlin sources");
        sourceSet.prop("compileClasspath", Value.NONE).assign();
        sourceSet.prop("runtimeClasspath", Value.NONE).assign();
        Node sourceSets = new Node("sourceSets");
        sourceSets.wildcard = sourceSet;
        sourceSets.block("main", sourceSet).doc("Production sources");
        sourceSets.block("test", sourceSet).doc("Test sources");
        container(sourceSets, true);
        return sourceSets;
    }

    private static Node tasks(Node task, Node code) {
        Node inputs = new Node("inputs");
        inputs.fns("files", "file", "dir", "property");
        Node outputs = new Node("outputs");
        outputs.fns("files", "file", "dir", "upToDateWhen");

        task.block("doLast", code).many().doc("Runs when the task executes");
        task.block("doFirst", code).many().doc("Runs before the task's own action");
        task.command("dependsOn").value(Value.TASK).doc("Tasks that must run first");
        task.command("finalizedBy").value(Value.TASK);
        task.command("mustRunAfter").value(Value.TASK);
        task.command("shouldRunAfter").value(Value.TASK);
        task.prop("group", Value.STRING).assign();
        task.prop("description", Value.STRING).assign();
        task.prop("enabled", Value.BOOLEAN).assign();
        task.block("onlyIf", code);
        task.object("inputs", inputs);
        task.object("outputs", outputs);

        Node manifest = new Node("manifest");
        manifest.command("attributes").snippets("attributes '${1:Main-Class}': '$0'",
                "attributes[\"${1:Main-Class}\"] = \"$0\"").doc("Entries of MANIFEST.MF");
        manifest.command("from");

        // What a task of unknown type may still be: a copy, an archive, a process.
        Node anyTask = new Node("task");
        anyTask.entries.addAll(task.entries);
        anyTask.commands("from", "into", "include", "exclude", "rename");
        anyTask.props(Value.STRING, "archiveFileName", "archiveBaseName", "archiveVersion",
                "archiveClassifier");
        anyTask.prop("destinationDirectory", Value.FILE);
        anyTask.block("manifest", manifest);
        anyTask.prop("mainClass", Value.STRING);
        anyTask.prop("classpath", Value.NONE);
        anyTask.commands("args", "jvmArgs", "commandLine", "environment", "systemProperty",
                "delete");
        anyTask.prop("workingDir", Value.FILE);
        for (Entry e : anyTask.entries) {
            if (e.form == Form.PROPERTY) e.assign();
        }

        Node testLogging = new Node("testLogging");
        testLogging.command("events").snippets("events 'passed', 'skipped', 'failed'$0",
                "events(\"passed\", \"skipped\", \"failed\")$0");
        testLogging.prop("showStandardStreams", Value.BOOLEAN).assign();
        testLogging.prop("exceptionFormat", Value.STRING).assign();
        Node filter = new Node("filter");
        filter.texts("includeTestsMatching", "excludeTestsMatching");
        Node test = new Node("test");
        test.call("useJUnitPlatform").doc("Runs tests with JUnit 5");
        test.call("useJUnit").doc("Runs tests with JUnit 4");
        test.call("useTestNG");
        test.block("testLogging", testLogging);
        test.block("filter", filter);
        test.prop("maxParallelForks", Value.NUMBER).assign();
        test.prop("maxHeapSize", Value.STRING).assign();
        test.prop("ignoreFailures", Value.BOOLEAN).assign();
        test.prop("failFast", Value.BOOLEAN).assign();
        test.commands("jvmArgs", "systemProperty", "include", "exclude");
        test.entries.addAll(task.entries);

        Node jar = new Node("jar");
        jar.block("manifest", manifest).doc("The jar's manifest");
        jar.props(Value.STRING, "archiveBaseName", "archiveFileName", "archiveVersion",
                "archiveClassifier");
        jar.prop("destinationDirectory", Value.FILE);
        jar.prop("duplicatesStrategy", Value.DUPLICATES);
        for (Entry e : jar.entries) {
            if (e.form == Form.PROPERTY) e.assign();
        }
        jar.commands("from", "into", "include", "exclude");
        jar.entries.addAll(task.entries);

        Node compileOptions = new Node("options");
        compileOptions.prop("encoding", Value.STRING).assign();
        compileOptions.prop("release", Value.NUMBER).assign();
        compileOptions.prop("deprecation", Value.BOOLEAN).assign().groovy();
        compileOptions.prop("isDeprecation", Value.BOOLEAN).kotlin();
        compileOptions.prop("warnings", Value.BOOLEAN).assign().groovy();
        compileOptions.prop("isWarnings", Value.BOOLEAN).kotlin();
        compileOptions.object("compilerArgs", null);
        Node compileJava = new Node("compileJava");
        compileJava.object("options", compileOptions).doc("Options passed to javac");
        compileJava.entries.addAll(task.entries);

        Node compileKotlin = new Node("compileKotlin");
        compileKotlin.block("kotlinOptions", kotlinOptions()).legacy();
        compileKotlin.block("compilerOptions", compilerOptions());
        compileKotlin.entries.addAll(task.entries);

        Node javadoc = new Node("javadoc");
        javadoc.prop("title", Value.STRING).assign();
        javadoc.prop("failOnError", Value.BOOLEAN).assign().groovy();
        javadoc.prop("isFailOnError", Value.BOOLEAN).kotlin();
        javadoc.entries.addAll(task.entries);

        Node run = new Node("run");
        run.commands("args", "jvmArgs", "environment", "systemProperty");
        run.prop("mainClass", Value.STRING).assign();
        run.prop("classpath", Value.NONE).assign();
        run.prop("workingDir", Value.FILE).assign();
        run.prop("standardInput", Value.NONE).assign()
                .snippets("standardInput = System.in$0", "standardInput = System.`in`$0");
        run.entries.addAll(task.entries);

        Node wrapper = new Node("wrapper");
        wrapper.prop("gradleVersion", Value.STRING).assign();
        wrapper.prop("distributionUrl", Value.STRING).assign();
        wrapper.entries.addAll(task.entries);

        Node tasks = new Node("tasks");
        tasks.wildcard = anyTask;
        tasks.text("register").snippets("register('$1') {\n    $0\n}", "register(\"$1\") {\n    $0\n}")
                .doc("Declares a task");
        tasks.text("named").snippets("named('$1') {\n    $0\n}", "named(\"$1\") {\n    $0\n}")
                .doc("Configures an existing task");
        tasks.fn("withType").snippets("withType(${1:JavaCompile}).configureEach {\n    $0\n}",
                "withType<${1:JavaCompile}>().configureEach {\n    $0\n}")
                .doc("Configures every task of a type");
        tasks.block("test", test).doc("Runs the unit tests");
        tasks.block("jar", jar).doc("Builds the jar");
        tasks.block("compileJava", compileJava);
        tasks.block("compileTestJava", compileJava);
        tasks.block("compileKotlin", compileKotlin);
        tasks.block("javadoc", javadoc);
        tasks.block("run", run).doc("Runs the application");
        tasks.block("clean", anyTask);
        tasks.block("processResources", anyTask);
        tasks.block("wrapper", wrapper);
        tasks.block("build", task);
        tasks.block("assemble", task);
        tasks.block("check", task);
        tasks.block("configureEach", anyTask).doc("Every task");
        tasks.text("getByName").snippets("getByName('$1') {\n    $0\n}", "getByName(\"$1\") {\n    $0\n}")
                .legacy();
        tasks.text("create").snippets("create('$1') {\n    $0\n}", "create(\"$1\") {\n    $0\n}")
                .legacy();
        return tasks;
    }

    // ── Android ─────────────────────────────────────────────────────────────

    private static Node android(Node code) {
        Node cmakeFlags = new Node("cmake");
        cmakeFlags.command("cppFlags").snippets("cppFlags '$0'", "cppFlags += \"$0\"");
        cmakeFlags.command("cFlags").snippets("cFlags '$0'", "cFlags += \"$0\"");
        cmakeFlags.command("arguments").snippets("arguments '$0'", "arguments += \"$0\"");
        cmakeFlags.command("abiFilters").snippets("abiFilters '$0'", "abiFilters += \"$0\"");
        cmakeFlags.command("targets").snippets("targets '$0'", "targets += \"$0\"");
        Node nativeFlags = new Node("externalNativeBuild");
        nativeFlags.block("cmake", cmakeFlags);
        nativeFlags.block("ndkBuild", cmakeFlags);
        Node ndk = new Node("ndk");
        ndk.command("abiFilters").snippets("abiFilters '$0'", "abiFilters += listOf(\"$0\")")
                .doc("ABIs packaged into the APK");
        Node vectorDrawables = new Node("vectorDrawables");
        vectorDrawables.flags("useSupportLibrary");
        Node processorOptions = new Node("annotationProcessorOptions");
        processorOptions.fn("argument");
        Node javaCompileOptions = new Node("javaCompileOptions");
        javaCompileOptions.block("annotationProcessorOptions", processorOptions);

        Node defaultConfig = new Node("defaultConfig");
        defaultConfig.prop("applicationId", Value.STRING).doc("Package name of the installed app");
        flavor(defaultConfig, ndk, nativeFlags, vectorDrawables, javaCompileOptions);

        Node productFlavor = new Node("productFlavor");
        productFlavor.prop("dimension", Value.STRING).doc("The flavor dimension it belongs to");
        productFlavor.prop("applicationId", Value.STRING);
        flavor(productFlavor, ndk, nativeFlags, vectorDrawables, javaCompileOptions);
        productFlavor.prop("matchingFallbacks", Value.NONE)
                .snippets("matchingFallbacks = ['$0']", "matchingFallbacks += listOf(\"$0\")");
        Node productFlavors = new Node("productFlavors");
        productFlavors.wildcard = productFlavor;
        container(productFlavors, true);

        Node buildType = new Node("buildType");
        buildType.isFlags("minifyEnabled", "shrinkResources", "debuggable");
        buildType.command("proguardFiles").snippets(
                "proguardFiles getDefaultProguardFile('proguard-android-optimize.txt'), "
                        + "'proguard-rules.pro'$0",
                "proguardFiles(getDefaultProguardFile(\"proguard-android-optimize.txt\"), "
                        + "\"proguard-rules.pro\")$0").doc("R8 rules");
        buildType.prop("signingConfig", Value.SIGNING_CONFIG);
        buildType.props(Value.STRING, "applicationIdSuffix", "versionNameSuffix");
        buildType.isFlags("jniDebuggable", "crunchPngs", "pseudoLocalesEnabled", "profileable");
        buildType.flags("multiDexEnabled", "enableUnitTestCoverage", "enableAndroidTestCoverage");
        buildType.text("consumerProguardFiles");
        buildType.text("proguardFile");
        fields(buildType);
        buildType.prop("matchingFallbacks", Value.NONE)
                .snippets("matchingFallbacks = ['$0']", "matchingFallbacks += listOf(\"$0\")");
        buildType.command("initWith").snippets(null, "initWith(getByName(\"$0\"))")
                .doc("Copies another build type");
        buildType.block("ndk", ndk);
        buildType.block("externalNativeBuild", nativeFlags);
        buildType.isFlags("testCoverageEnabled");
        buildType.find("testCoverageEnabled", false).legacy();
        buildType.find("isTestCoverageEnabled", true).legacy();
        Node buildTypes = new Node("buildTypes");
        buildTypes.wildcard = buildType;
        buildTypes.block("release", buildType).doc("The build that is published");
        buildTypes.block("debug", buildType).doc("The build that is debugged");
        container(buildTypes, true);

        Node signingConfig = new Node("signingConfig");
        signingConfig.prop("storeFile", Value.FILE).doc("The keystore");
        signingConfig.props(Value.STRING, "storePassword", "keyAlias", "keyPassword", "storeType");
        signingConfig.flags("enableV1Signing", "enableV2Signing", "enableV3Signing",
                "enableV4Signing");
        Node signingConfigs = new Node("signingConfigs");
        signingConfigs.wildcard = signingConfig;
        signingConfigs.block("release", signingConfig).groovy();
        signingConfigs.block("debug", signingConfig).groovy();
        container(signingConfigs, true);

        Node compileOptions = new Node("compileOptions");
        compileOptions.prop("sourceCompatibility", Value.JAVA_VERSION)
                .doc("Language level of the sources");
        compileOptions.prop("targetCompatibility", Value.JAVA_VERSION)
                .doc("Bytecode version produced");
        compileOptions.isFlags("coreLibraryDesugaringEnabled");
        compileOptions.prop("encoding", Value.STRING);

        Node buildFeatures = new Node("buildFeatures");
        buildFeatures.flags("viewBinding", "dataBinding", "compose", "buildConfig", "aidl",
                "renderScript", "resValues", "shaders", "prefab", "mlModelBinding");

        Node composeOptions = new Node("composeOptions");
        composeOptions.prop("kotlinCompilerExtensionVersion", Value.STRING);

        Node dirs = sourceDirectories();
        Node manifest = new Node("manifest");
        manifest.text("srcFile");
        Node sourceSet = new Node("androidSourceSet");
        sourceSet.block("java", dirs);
        sourceSet.block("kotlin", dirs);
        sourceSet.block("res", dirs);
        sourceSet.block("resources", dirs);
        sourceSet.block("assets", dirs);
        sourceSet.block("jniLibs", dirs);
        sourceSet.block("aidl", dirs);
        sourceSet.block("manifest", manifest);
        Node sourceSets = new Node("sourceSets");
        sourceSets.wildcard = sourceSet;
        for (String name : new String[] {"main", "test", "androidTest", "debug", "release"}) {
            sourceSets.block(name, sourceSet).groovy();
        }
        container(sourceSets, false);

        Node packagingRules = new Node("packagingRules");
        packagingRules.prop("excludes", Value.NONE).snippets("excludes += '$0'", "excludes += \"$0\"");
        packagingRules.prop("pickFirsts", Value.NONE)
                .snippets("pickFirsts += '$0'", "pickFirsts += \"$0\"");
        packagingRules.prop("merges", Value.NONE).snippets("merges += '$0'", "merges += \"$0\"");
        Node jniLibs = new Node("jniLibs");
        jniLibs.flags("useLegacyPackaging");
        jniLibs.entries.addAll(packagingRules.entries);
        Node packaging = new Node("packaging");
        packaging.block("resources", packagingRules).doc("Files left out of the APK");
        packaging.block("jniLibs", jniLibs);
        Node packagingOptions = new Node("packagingOptions");
        packagingOptions.texts("exclude", "pickFirst", "merge");
        packagingOptions.entries.addAll(packaging.entries);

        Node lint = new Node("lint");
        lint.flags("abortOnError", "checkReleaseBuilds", "warningsAsErrors", "ignoreWarnings",
                "quiet", "checkDependencies", "htmlReport", "xmlReport", "textReport");
        lint.prop("disable", Value.NONE).snippets("disable += '$0'", "disable += \"$0\"");
        lint.prop("enable", Value.NONE).snippets("enable += '$0'", "enable += \"$0\"");
        lint.prop("baseline", Value.FILE);
        lint.prop("lintConfig", Value.FILE);
        Node lintOptions = new Node("lintOptions");
        lintOptions.isFlags("abortOnError", "checkReleaseBuilds", "warningsAsErrors", "quiet");
        lintOptions.text("disable");
        lintOptions.text("enable");

        Node unitTests = new Node("unitTests");
        unitTests.isFlags("includeAndroidResources", "returnDefaultValues");
        Node testOptions = new Node("testOptions");
        testOptions.block("unitTests", unitTests);
        testOptions.flags("animationsDisabled");
        testOptions.prop("execution", Value.STRING);

        Node cmake = new Node("cmake");
        cmake.prop("path", Value.FILE).doc("CMakeLists.txt");
        cmake.prop("version", Value.STRING);
        Node ndkBuild = new Node("ndkBuild");
        ndkBuild.prop("path", Value.FILE).doc("Android.mk");
        Node externalNativeBuild = new Node("externalNativeBuild");
        externalNativeBuild.block("cmake", cmake);
        externalNativeBuild.block("ndkBuild", ndkBuild);

        Node split = new Node("split");
        split.flags("enableSplit");
        Node bundle = new Node("bundle");
        bundle.block("language", split);
        bundle.block("density", split);
        bundle.block("abi", split);

        Node binding = new Node("binding");
        binding.prop("enabled", Value.BOOLEAN).groovy();
        binding.prop("isEnabled", Value.BOOLEAN).kotlin();

        Node android = new Node("android");
        android.prop("namespace", Value.STRING).doc("Package of the generated R class");
        android.prop("compileSdk", Value.NUMBER).doc("API level compiled against");
        android.block("defaultConfig", defaultConfig).doc("Settings shared by all variants");
        android.block("buildTypes", buildTypes).doc("debug, release and others");
        android.block("compileOptions", compileOptions).doc("Java language level");
        android.block("kotlinOptions", kotlinOptions()).doc("Kotlin compiler options");
        android.block("buildFeatures", buildFeatures).doc("Optional build features");
        android.block("signingConfigs", signingConfigs).doc("Keys the APK is signed with");
        android.block("sourceSets", sourceSets);
        android.block("packaging", packaging).doc("What goes into the APK");
        android.block("lint", lint);
        android.block("productFlavors", productFlavors);
        android.command("flavorDimensions")
                .snippets("flavorDimensions '$0'", "flavorDimensions += \"$0\"");
        android.block("externalNativeBuild", externalNativeBuild).doc("CMake or ndk-build");
        android.prop("ndkVersion", Value.STRING);
        android.prop("buildToolsVersion", Value.STRING);
        android.block("composeOptions", composeOptions);
        android.block("testOptions", testOptions);
        android.block("bundle", bundle).doc("App bundle splits");
        android.prop("testNamespace", Value.STRING);
        android.text("useLibrary");
        android.fn("getDefaultProguardFile")
                .snippets("getDefaultProguardFile('proguard-android-optimize.txt')$0",
                        "getDefaultProguardFile(\"proguard-android-optimize.txt\")$0");
        android.object("applicationVariants", null).groovy();
        android.block("dataBinding", binding).legacy().doc("Use buildFeatures { dataBinding }");
        android.block("viewBinding", binding).legacy().doc("Use buildFeatures { viewBinding }");
        android.block("packagingOptions", packagingOptions).legacy().doc("Renamed to packaging");
        android.block("lintOptions", lintOptions).legacy().doc("Renamed to lint");
        android.command("compileSdkVersion").legacy().doc("Replaced by compileSdk");
        return android;
    }

    /** What {@code defaultConfig} and a product flavor have in common. */
    private static void flavor(Node node, Node ndk, Node nativeFlags, Node vectorDrawables,
                               Node javaCompileOptions) {
        node.prop("minSdk", Value.NUMBER).doc("Lowest API level the app runs on");
        node.prop("targetSdk", Value.NUMBER).doc("API level the app is tested against");
        node.prop("versionCode", Value.NUMBER).doc("Integer version, for the store");
        node.prop("versionName", Value.STRING).doc("Version shown to users");
        node.prop("testInstrumentationRunner", Value.STRING);
        node.props(Value.STRING, "applicationIdSuffix", "versionNameSuffix", "testApplicationId");
        node.prop("maxSdk", Value.NUMBER);
        node.flags("multiDexEnabled");
        node.prop("manifestPlaceholders", Value.NONE).snippets(
                "manifestPlaceholders = [${1:key}: '$0']", "manifestPlaceholders[\"${1:key}\"] = \"$0\"");
        node.command("proguardFiles").snippets(
                "proguardFiles getDefaultProguardFile('proguard-android-optimize.txt'), "
                        + "'proguard-rules.pro'$0",
                "proguardFiles(getDefaultProguardFile(\"proguard-android-optimize.txt\"), "
                        + "\"proguard-rules.pro\")$0");
        node.text("consumerProguardFiles");
        fields(node);
        node.prop("signingConfig", Value.SIGNING_CONFIG);
        node.command("resConfigs").groovy();
        node.command("missingDimensionStrategy");
        node.block("ndk", ndk);
        node.block("externalNativeBuild", nativeFlags);
        node.block("vectorDrawables", vectorDrawables);
        node.block("javaCompileOptions", javaCompileOptions);
        node.command("minSdkVersion").legacy().doc("Replaced by minSdk");
        node.command("targetSdkVersion").legacy().doc("Replaced by targetSdk");
    }

    private static void fields(Node node) {
        node.command("buildConfigField").snippets(
                "buildConfigField '${1:String}', '${2:NAME}', '\"$0\"'",
                "buildConfigField(\"${1:String}\", \"${2:NAME}\", \"\\\\\"$0\\\\\"\")")
                .doc("A constant in BuildConfig");
        node.command("resValue").snippets("resValue '${1:string}', '${2:name}', '$0'",
                "resValue(\"${1:string}\", \"${2:name}\", \"$0\")").doc("A generated resource");
    }

    // ── The settings script ─────────────────────────────────────────────────

    private static void settings(Node repositories, Node plugins, Node buildscript) {
        Node resolutionStrategy = new Node("resolutionStrategy");
        resolutionStrategy.block("eachPlugin", null);
        Node pluginManagement = new Node("pluginManagement");
        pluginManagement.block("repositories", repositories).doc("Where plugins are downloaded from");
        pluginManagement.block("plugins", plugins).doc("Default plugin versions");
        pluginManagement.block("resolutionStrategy", resolutionStrategy);
        pluginManagement.text("includeBuild");

        Node catalog = new Node("versionCatalog");
        catalog.fns("from", "version", "library", "plugin", "bundle");
        Node versionCatalogs = new Node("versionCatalogs");
        versionCatalogs.wildcard = catalog;
        versionCatalogs.block("libs", catalog).groovy();
        container(versionCatalogs, true);
        Node management = new Node("dependencyResolutionManagement");
        management.prop("repositoriesMode", Value.REPOSITORIES_MODE).snippets(
                "repositoriesMode.set(RepositoriesMode.${1:FAIL_ON_PROJECT_REPOS})$0",
                "repositoriesMode.set(RepositoriesMode.${1:FAIL_ON_PROJECT_REPOS})$0")
                .doc("Whether projects may declare repositories");
        management.block("repositories", repositories).doc("Repositories for every project");
        management.block("versionCatalogs", versionCatalogs);

        Node cache = new Node("cache");
        cache.prop("enabled", Value.BOOLEAN).assign().groovy();
        cache.prop("isEnabled", Value.BOOLEAN).kotlin();
        Node buildCache = new Node("buildCache");
        buildCache.block("local", cache);
        buildCache.block("remote", cache);

        SETTINGS.block("pluginManagement", pluginManagement).doc("How plugins are resolved");
        SETTINGS.block("dependencyResolutionManagement", management)
                .doc("Repositories and catalogs shared by all projects");
        SETTINGS.prop("rootProject.name", Value.STRING).assign().doc("Name of the build");
        SETTINGS.text("include").snippets("include ':$0'", "include(\":$0\")")
                .doc("Adds a project to the build");
        SETTINGS.block("plugins", plugins).doc("Settings plugins");
        SETTINGS.text("includeBuild").doc("Adds another build as a composite");
        SETTINGS.text("enableFeaturePreview");
        SETTINGS.block("buildCache", buildCache);
        SETTINGS.fn("project").snippets("project(':$0')", "project(\":$0\")")
                .doc("A project already included");
        SETTINGS.block("buildscript", buildscript);
        SETTINGS.command("apply").snippets("apply from: '$0'", "apply(from = \"$0\")");
        SETTINGS.object("settings", null).doc("This settings object");
        SETTINGS.object("gradle", null);

        SETTINGS_ROOT_PROJECT.prop("name", Value.STRING).assign().doc("Name of the build");
        SETTINGS_ROOT_PROJECT.prop("projectDir", Value.FILE).assign();
        SETTINGS_ROOT_PROJECT.prop("buildFileName", Value.STRING).assign();
        SETTINGS_ROOT_PROJECT.object("children", null);
    }

    // ── Things reached through a dot ────────────────────────────────────────

    private static void objects(Node tasks, Node configurations, Node extra) {
        Node directory = new Node("directory");
        directory.fns("dir", "file");
        Node layout = new Node("layout");
        layout.object("buildDirectory", directory);
        layout.object("projectDirectory", directory);
        OBJECTS.put("layout", layout);

        Node providers = new Node("providers");
        providers.fns("gradleProperty", "environmentVariable", "systemProperty", "provider");
        OBJECTS.put("providers", providers);

        Node logger = new Node("logger");
        logger.fns("lifecycle", "quiet", "info", "warn", "error", "debug");
        OBJECTS.put("logger", logger);

        Node gradle = new Node("gradle");
        gradle.word("gradleVersion");
        gradle.word("gradleUserHomeDir");
        gradle.object("rootProject", null);
        gradle.object("startParameter", null);
        OBJECTS.put("gradle", gradle);

        Node project = new Node("projectObject");
        for (String name : new String[] {"name", "group", "version", "description", "path",
                "projectDir", "rootDir", "buildDir", "parent"}) {
            project.word(name).kind(Candidate.Kind.PROPERTY);
        }
        project.object("rootProject", project);
        project.object("ext", extra).groovy();
        project.object("extra", extra).kotlin();
        project.object("layout", layout);
        project.object("providers", providers);
        project.object("logger", logger);
        project.fns("file", "files", "fileTree", "uri", "findProperty", "property", "hasProperty");
        for (Entry e : BUILD.entries) {
            // project.android, rootProject.tasks: every block is a property of the project too.
            if (e.form == Form.BLOCK && e.via == null && e.child != BUILD) {
                project.entries.add(e);
            }
        }
        OBJECTS.put("project", project);
        OBJECTS.put("rootProject", project);
        OBJECTS.put("tasks", tasks);
        OBJECTS.put("configurations", configurations);
        OBJECTS.put("ext", extra);
        OBJECTS.put("extra", extra);
    }

    private static void types() {
        Node javaVersion = new Node("JavaVersion");
        javaVersion.constants("VERSION_1_8", "VERSION_11", "VERSION_17", "VERSION_21");
        for (Entry e : javaVersion.entries) e.common();
        javaVersion.constants("VERSION_1_7", "VERSION_1_9", "VERSION_1_10", "VERSION_12",
                "VERSION_13", "VERSION_14", "VERSION_15", "VERSION_16", "VERSION_18", "VERSION_19",
                "VERSION_20", "VERSION_22", "VERSION_23", "VERSION_24", "VERSION_25");
        javaVersion.call("current");
        javaVersion.fn("toVersion");
        TYPES.put("JavaVersion", javaVersion);

        Node languageVersion = new Node("JavaLanguageVersion");
        languageVersion.fn("of").doc("A Java version by its number");
        TYPES.put("JavaLanguageVersion", languageVersion);

        Node vendor = new Node("JvmVendorSpec");
        vendor.constants("ADOPTIUM", "AMAZON", "AZUL", "BELLSOFT", "GRAAL_VM", "IBM", "JETBRAINS",
                "MICROSOFT", "ORACLE", "SAP", "ADOPTOPENJDK", "APPLE", "HEWLETT_PACKARD");
        vendor.fn("matching");
        TYPES.put("JvmVendorSpec", vendor);

        Node jvmTarget = new Node("JvmTarget");
        jvmTarget.constants("JVM_1_8", "JVM_11", "JVM_17", "JVM_21");
        jvmTarget.fn("fromTarget");
        TYPES.put("JvmTarget", jvmTarget);

        Node duplicates = new Node("DuplicatesStrategy");
        duplicates.constants("EXCLUDE", "INCLUDE", "WARN", "FAIL", "INHERIT");
        TYPES.put("DuplicatesStrategy", duplicates);

        Node repositoriesMode = new Node("RepositoriesMode");
        repositoriesMode.constants("FAIL_ON_PROJECT_REPOS", "PREFER_PROJECT", "PREFER_SETTINGS");
        TYPES.put("RepositoriesMode", repositoriesMode);

        Node system = new Node("System");
        system.fns("getenv", "getProperty");
        TYPES.put("System", system);
    }

    private static void everywhere() {
        GENERAL.word("project").kind(Candidate.Kind.PROPERTY).doc("This project");
        GENERAL.word("rootProject").kind(Candidate.Kind.PROPERTY).doc("The root project of the build");
        GENERAL.fn("file").snippets("file('$0')", "file(\"$0\")").doc("A file relative to the project");
        GENERAL.fn("files").snippets("files('$0')", "files(\"$0\")").doc("A set of files");
        GENERAL.fn("fileTree").doc("The files under a directory");
        GENERAL.fn("uri").snippets("uri('$0')", "uri(\"$0\")").doc("A URI from a string");
        GENERAL.fn("println").doc("Prints a line to the build output");
        GENERAL.word("ext").groovy().kind(Candidate.Kind.PROPERTY).doc("Extra properties");
        GENERAL.word("extra").kotlin().kind(Candidate.Kind.PROPERTY).doc("Extra properties");
        GENERAL.fns("findProperty", "property", "hasProperty");
        GENERAL.object("logger", OBJECTS.get("logger"));
        GENERAL.object("layout", OBJECTS.get("layout"));
        GENERAL.object("providers", OBJECTS.get("providers"));
        GENERAL.object("gradle", OBJECTS.get("gradle"));
        GENERAL.object("libs", null).doc("The version catalog");
        for (String type : new String[] {"JavaVersion", "JavaLanguageVersion", "JvmVendorSpec",
                "System"}) {
            GENERAL.object(type, TYPES.get(type)).kind(Candidate.Kind.CLASS);
        }
        for (String builder : new String[] {"listOf", "mapOf", "setOf", "arrayOf"}) {
            GENERAL.fn(builder).kotlin();
        }
    }

    // ── Lookups worked out once ─────────────────────────────────────────────

    private static void index() {
        final Set<Node> seen = new HashSet<>();
        final Set<String> ambiguous = new HashSet<>();
        final Set<String> groovyNames = new HashSet<>();
        final Set<String> kotlinNames = new HashSet<>();
        List<Node> pending = new ArrayList<>();
        pending.add(BUILD);
        pending.add(SETTINGS);
        pending.add(GENERAL);
        pending.add(SETTINGS_ROOT_PROJECT);
        pending.addAll(OBJECTS.values());
        pending.addAll(TYPES.values());
        while (!pending.isEmpty()) {
            Node node = pending.remove(pending.size() - 1);
            if (!seen.add(node)) continue;
            if (node.wildcard != null) pending.add(node.wildcard);
            for (Entry e : node.entries) {
                if (e.child != null) pending.add(e.child);
                if (e.groovy) groovyNames.add(e.name);
                if (e.kotlin) kotlinNames.add(e.name);
                if (e.form == Form.PROPERTY) PROPERTIES.add(e.name);
                if (e.value == Value.NONE || ambiguous.contains(e.name)) continue;
                Value known = VALUE_BY_NAME.get(e.name);
                if (known == null) {
                    VALUE_BY_NAME.put(e.name, e.value);
                } else if (known != e.value) {
                    // jvmTarget is a string in one block and an enum in another.
                    VALUE_BY_NAME.remove(e.name);
                    ambiguous.add(e.name);
                }
            }
        }
        for (String name : groovyNames) {
            if (!kotlinNames.contains(name)) GROOVY_ONLY.add(name);
        }
        for (String name : kotlinNames) {
            if (!groovyNames.contains(name)) KOTLIN_ONLY.add(name);
        }
    }
}
