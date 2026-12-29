package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.XmlScanner.Element;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@code pom.xml}: its elements, the coordinates of common libraries and plugins, scopes and phases. */
final class MavenSchema extends XmlSchema {

    private static final String[] COORDINATES = {"groupId", "artifactId", "version"};
    private static final Map<String, List<Option>> CHILDREN = new HashMap<>();
    /** Parents whose children repeat; everywhere else a second element of a name is an error. */
    private static final Set<String> LISTS = new HashSet<>(Arrays.asList(
            "dependencies", "plugins", "modules", "repositories", "pluginRepositories", "exclusions",
            "executions", "goals", "resources", "testResources", "extensions", "profiles", "licenses",
            "developers", "contributors", "includes", "excludes", "filters", "compilerArgs", "arguments",
            "mailingLists", "roles", "transformers", "annotationProcessorPaths", "descriptorRefs"));

    private static void put(String parents, String... children) {
        List<Option> options = described(children);
        for (String parent : parents.split(" ")) CHILDREN.put(parent, options);
    }

    static {
        put("project",
                "dependencies", "libraries the project uses",
                "build", "how it is built: plugins, directories, resources",
                "properties", "values used as ${name}",
                "groupId", "organisation, usually a reversed domain",
                "artifactId", "name of the project",
                "version", "version of the project",
                "packaging", "jar, war or pom",
                "name", "name shown to people",
                "description", "what the project is",
                "dependencyManagement", "versions for this project and its modules",
                "parent", "pom to inherit from",
                "modules", "sub-projects",
                "repositories", "where libraries are downloaded from",
                "pluginRepositories", "where plugins are downloaded from",
                "profiles", "variants of the build",
                "modelVersion", "always 4.0.0",
                "url", "home page",
                "inceptionYear", "year the project began",
                "organization", "who makes it",
                "licenses", "licences",
                "developers", "who works on it",
                "contributors", "who helped",
                "scm", "source control",
                "issueManagement", "issue tracker",
                "ciManagement", "continuous integration",
                "distributionManagement", "where the result is published",
                "mailingLists", "mailing lists",
                "prerequisites", "required version of Maven",
                "reporting", "site reports");
        put("dependencies", "dependency", "a library");
        put("dependency",
                "groupId", "group of the library", "artifactId", "name of the library",
                "version", "version", "scope", "when it is needed", "optional", "not passed on to users",
                "exclusions", "libraries not to bring along", "type", "jar, pom, test-jar",
                "classifier", "variant of the artifact", "systemPath", "file, for the system scope");
        put("dependencyManagement", "dependencies", "libraries and their versions");
        put("exclusions", "exclusion", "a library not to bring along");
        put("exclusion", "groupId", "group, or *", "artifactId", "name, or *");
        put("parent",
                "groupId", "group of the parent", "artifactId", "name of the parent",
                "version", "version of the parent", "relativePath", "where its pom is");
        put("modules", "module", "directory of a sub-project");
        put("build",
                "plugins", "plugins of the build", "resources", "files copied into the jar",
                "finalName", "name of the resulting file", "sourceDirectory", "src/main/java",
                "testSourceDirectory", "src/test/java", "testResources", "files for the tests",
                "pluginManagement", "versions and settings for plugins", "directory", "target",
                "outputDirectory", "target/classes", "testOutputDirectory", "target/test-classes",
                "defaultGoal", "what runs when nothing is named", "extensions", "build extensions",
                "filters", "property files for filtering", "scriptSourceDirectory", "src/main/scripts");
        put("pluginManagement", "plugins", "plugins and their versions");
        put("plugins", "plugin", "a plugin");
        put("plugin",
                "groupId", "group, org.apache.maven.plugins by default", "artifactId", "name of the plugin",
                "version", "version", "configuration", "settings of the plugin",
                "executions", "when it runs", "dependencies", "libraries for the plugin itself",
                "extensions", "adds packaging types", "inherited", "applies to modules");
        put("executions", "execution", "one run of the plugin");
        put("execution",
                "id", "name of this run", "phase", "when it runs", "goals", "what it does",
                "configuration", "settings of this run", "inherited", "applies to modules");
        put("goals", "goal", "a goal of the plugin");
        put("resources", "resource", "a directory of resources");
        put("testResources", "testResource", "a directory of resources");
        put("resource testResource",
                "directory", "where the files are", "filtering", "replace ${name} inside them",
                "includes", "only these", "excludes", "except these", "targetPath", "where to put them");
        put("includes", "include", "a pattern such as **/*.xml");
        put("excludes", "exclude", "a pattern such as **/*.tmp");
        put("filters", "filter", "a .properties file");
        put("extensions", "extension", "a build extension");
        put("extension", "groupId", "group", "artifactId", "name", "version", "version");
        put("repositories", "repository", "a repository");
        put("pluginRepositories", "pluginRepository", "a repository");
        put("repository pluginRepository snapshotRepository",
                "id", "short name", "url", "address", "name", "name shown to people",
                "releases", "whether it has releases", "snapshots", "whether it has snapshots",
                "layout", "default");
        put("releases snapshots",
                "enabled", "true or false", "updatePolicy", "how often to look",
                "checksumPolicy", "what to do when a checksum is wrong");
        put("profiles", "profile", "a variant of the build");
        put("profile",
                "id", "name for -P", "activation", "when it turns on", "properties", "values used as ${name}",
                "dependencies", "libraries", "build", "how it is built", "modules", "sub-projects",
                "repositories", "where libraries come from", "pluginRepositories", "where plugins come from",
                "dependencyManagement", "versions", "distributionManagement", "where it is published",
                "reporting", "site reports");
        put("activation",
                "activeByDefault", "on unless another is chosen", "jdk", "version of Java",
                "property", "when a property is set", "file", "when a file exists", "os", "operating system");
        put("property", "name", "name of the property", "value", "its value");
        put("os", "name", "name", "family", "unix, mac, windows", "arch", "architecture", "version", "version");
        put("distributionManagement",
                "repository", "for releases", "snapshotRepository", "for snapshots", "site", "for the site",
                "downloadUrl", "where to download", "relocation", "it has moved");
        put("licenses", "license", "a licence");
        put("license", "name", "name", "url", "text of the licence", "distribution", "repo or manual",
                "comments", "comments");
        put("developers", "developer", "a developer");
        put("contributors", "contributor", "a contributor");
        put("developer contributor",
                "id", "short name", "name", "full name", "email", "e-mail", "url", "home page",
                "organization", "organisation", "organizationUrl", "its page", "roles", "roles",
                "timezone", "time zone");
        put("roles", "role", "a role");
        put("organization", "name", "name", "url", "home page");
        put("scm", "url", "page to look at", "connection", "to read, scm:git:…",
                "developerConnection", "to write", "tag", "tag");
        put("issueManagement ciManagement", "system", "name of the system", "url", "address");
        put("reporting", "plugins", "report plugins", "outputDirectory", "where reports go");
        put("prerequisites", "maven", "lowest version of Maven");
        put("archive", "manifest", "main class and class path", "manifestEntries", "entries of your own",
                "manifestFile", "a manifest written by hand");
        put("manifest", "mainClass", "class started by java -jar", "addClasspath", "list the libraries",
                "classpathPrefix", "directory of the libraries");
        put("compilerArgs", "arg", "an option of javac");
        put("arguments", "argument", "an argument");
        put("annotationProcessorPaths", "path", "coordinates of a processor");
        put("path", "groupId", "group", "artifactId", "name", "version", "version");
        put("descriptorRefs", "descriptorRef", "jar-with-dependencies");
        put("transformers", "transformer", "a transformer");
    }

    private static final List<Option> PROPERTIES = described(
            "maven.compiler.release", "version of Java, for JDK 9 and newer",
            "maven.compiler.source", "version of the language",
            "maven.compiler.target", "version of the class files",
            "project.build.sourceEncoding", "encoding of the sources",
            "project.reporting.outputEncoding", "encoding of the reports",
            "maven.test.skip", "do not compile or run tests",
            "skipTests", "compile tests, do not run them");

    private static final List<Option> BUILT_IN = described(
            "project.version", "version of this project", "project.groupId", "group of this project",
            "project.artifactId", "name of this project", "project.basedir", "directory of the pom",
            "project.build.directory", "target", "project.build.outputDirectory", "target/classes",
            "project.build.finalName", "name of the resulting file", "project.name", "name shown to people",
            "project.parent.version", "version of the parent", "java.version", "version of Java running Maven",
            "java.home", "where Java is", "user.home", "home directory", "maven.build.timestamp", "time of the build");

    private static final List<Option> PHASES = described(
            "package", "build the jar", "compile", "compile the sources", "test", "run the tests",
            "verify", "check the result", "install", "put into the local repository", "deploy", "publish",
            "validate", "check the project", "initialize", "prepare", "generate-sources", "write sources",
            "process-sources", "change sources", "generate-resources", "write resources",
            "process-resources", "copy resources", "process-classes", "change classes",
            "generate-test-sources", "write test sources", "process-test-resources", "copy test resources",
            "test-compile", "compile the tests", "process-test-classes", "change test classes",
            "prepare-package", "before the jar", "pre-integration-test", "start what the tests need",
            "integration-test", "run integration tests", "post-integration-test", "stop it again",
            "clean", "delete target", "none", "do not run");

    /** Name, version that exists, goals, what it does; the first group is Maven's own. */
    private static final String[][] PLUGINS = {
            {"org.apache.maven.plugins", "maven-compiler-plugin", "3.13.0", "compile testCompile", "compiles Java"},
            {"org.apache.maven.plugins", "maven-surefire-plugin", "3.2.5", "test", "runs the tests"},
            {"org.apache.maven.plugins", "maven-jar-plugin", "3.4.1", "jar test-jar", "builds the jar"},
            {"org.apache.maven.plugins", "maven-shade-plugin", "3.6.0", "shade", "one jar with every library"},
            {"org.apache.maven.plugins", "maven-assembly-plugin", "3.7.1", "single", "archives of any shape"},
            {"org.apache.maven.plugins", "maven-resources-plugin", "3.3.1", "resources testResources copy-resources", "copies resources"},
            {"org.apache.maven.plugins", "maven-dependency-plugin", "3.6.1", "copy-dependencies tree analyze copy unpack build-classpath", "copies and lists libraries"},
            {"org.apache.maven.plugins", "maven-failsafe-plugin", "3.2.5", "integration-test verify", "runs integration tests"},
            {"org.apache.maven.plugins", "maven-source-plugin", "3.3.1", "jar jar-no-fork", "jar of the sources"},
            {"org.apache.maven.plugins", "maven-javadoc-plugin", "3.6.3", "jar javadoc", "documentation"},
            {"org.apache.maven.plugins", "maven-clean-plugin", "3.3.2", "clean", "deletes target"},
            {"org.apache.maven.plugins", "maven-install-plugin", "3.1.2", "install install-file", "puts into the local repository"},
            {"org.apache.maven.plugins", "maven-deploy-plugin", "3.1.2", "deploy deploy-file", "publishes"},
            {"org.apache.maven.plugins", "maven-war-plugin", "3.4.0", "war", "builds a web archive"},
            {"org.apache.maven.plugins", "maven-enforcer-plugin", "3.4.1", "enforce", "checks the environment"},
            {"org.apache.maven.plugins", "maven-antrun-plugin", "3.1.0", "run", "runs Ant tasks"},
            {"org.apache.maven.plugins", "maven-checkstyle-plugin", "3.3.1", "check checkstyle", "checks the style"},
            {"org.apache.maven.plugins", "maven-gpg-plugin", "3.2.4", "sign", "signs artifacts"},
            {"org.codehaus.mojo", "exec-maven-plugin", "3.1.0", "java exec", "runs a class or a program"},
            {"org.codehaus.mojo", "build-helper-maven-plugin", "3.5.0", "add-source add-test-source add-resource", "more source directories"},
            {"org.codehaus.mojo", "versions-maven-plugin", "2.16.2", "display-dependency-updates set", "looks for new versions"},
            {"org.jetbrains.kotlin", "kotlin-maven-plugin", "", "compile test-compile", "compiles Kotlin"},
            {"net.alchim31.maven", "scala-maven-plugin", "4.8.1", "compile testCompile", "compiles Scala"},
            {"org.codehaus.gmavenplus", "gmavenplus-plugin", "3.0.2", "compile compileTests", "compiles Groovy"},
            {"com.theoryinpractise", "clojure-maven-plugin", "1.8.4", "compile test run", "compiles Clojure"},
            {"org.springframework.boot", "spring-boot-maven-plugin", "", "repackage run", "runnable Spring Boot jar"},
            {"org.jacoco", "jacoco-maven-plugin", "0.8.11", "prepare-agent report check", "coverage of the tests"},
            {"org.openjfx", "javafx-maven-plugin", "0.0.8", "run jlink", "runs JavaFX"},
            {"org.antlr", "antlr4-maven-plugin", "4.13.1", "antlr4", "generates parsers"},
    };

    /** The languages Maven projects here are written in, beside what the Gradle catalog has. */
    private static final String[] MORE_LIBRARIES = {
            "org.scala-lang:scala-library", "Scala 2 standard library",
            "org.scala-lang:scala3-library_3", "Scala 3 standard library",
            "org.scalatest:scalatest_3", "ScalaTest", "org.scalatest:scalatest_2.13", "ScalaTest for Scala 2.13",
            "org.apache.groovy:groovy", "Groovy", "org.apache.groovy:groovy-all", "Groovy with all its modules",
            "org.apache.groovy:groovy-json", "JSON for Groovy", "org.spockframework:spock-core", "Spock",
            "org.clojure:clojure", "Clojure", "org.clojure:core.async", "channels for Clojure",
            "org.clojure:data.json", "JSON for Clojure",
            "org.springframework.boot:spring-boot-starter-parent", "parent pom of Spring Boot",
            "org.openjfx:javafx-controls", "JavaFX controls", "org.openjfx:javafx-fxml", "JavaFX FXML",
            "org.hibernate.orm:hibernate-core", "Hibernate", "org.flywaydb:flyway-core", "database migrations",
            "jakarta.servlet:jakarta.servlet-api", "servlets",
    };

    /** Setting of a plugin and what it is; the plugin's name first. */
    private static final Map<String, List<Option>> CONFIGURATION = new HashMap<>();

    static {
        CONFIGURATION.put("maven-compiler-plugin", described(
                "release", "version of Java", "source", "version of the language", "target", "version of the class files",
                "encoding", "encoding of the sources", "compilerArgs", "options of javac",
                "annotationProcessorPaths", "annotation processors", "parameters", "keep names of parameters",
                "showWarnings", "show warnings", "showDeprecation", "show deprecations"));
        CONFIGURATION.put("maven-surefire-plugin", described(
                "includes", "test classes", "excludes", "classes to leave out", "argLine", "options of the JVM",
                "skipTests", "do not run tests", "testFailureIgnore", "go on after a failure",
                "forkCount", "how many processes", "groups", "tags to run"));
        CONFIGURATION.put("maven-jar-plugin", described(
                "archive", "manifest of the jar", "finalName", "name of the file", "includes", "only these",
                "excludes", "except these", "classifier", "suffix of the name"));
        CONFIGURATION.put("maven-shade-plugin", described(
                "transformers", "how to merge files", "createDependencyReducedPom", "true or false",
                "minimizeJar", "drop unused classes", "filters", "files to leave out", "finalName", "name of the file",
                "shadedArtifactAttached", "keep the plain jar as well"));
        CONFIGURATION.put("maven-assembly-plugin", described(
                "descriptorRefs", "ready-made layouts", "archive", "manifest of the jar",
                "appendAssemblyId", "add the layout to the name", "finalName", "name of the file"));
        CONFIGURATION.put("exec-maven-plugin", described(
                "mainClass", "class to run", "arguments", "arguments of the program", "executable", "program to run",
                "workingDirectory", "where to run it", "classpathScope", "compile, runtime or test"));
        CONFIGURATION.put("maven-dependency-plugin", described(
                "outputDirectory", "where to copy", "includeScope", "libraries of this scope",
                "overWriteReleases", "replace files", "stripVersion", "names without versions"));
        CONFIGURATION.put("maven-antrun-plugin", described("target", "Ant tasks to run"));
    }

    /** The project's downloaded libraries, {@code name-1.2.jar}; null when there are none. */
    @Nullable private final File repository;

    MavenSchema(@Nullable File repository) {
        this.repository = repository;
    }

    // ── Elements ────────────────────────────────────────────────────────────

    @NonNull
    @Override
    List<Option> children(@NonNull Element parent) {
        if (parent.name.isEmpty()) {
            return parent.children.isEmpty() ? Collections.singletonList(new Option("project", "root of the pom",
                    " xmlns=\"http://maven.apache.org/POM/4.0.0\">\n    <modelVersion>4.0.0</modelVersion>\n\n"
                            + "    <groupId>${1:com.example}</groupId>\n    <artifactId>${2:app}</artifactId>\n"
                            + "    <version>${3:1.0}</version>\n$0\n</project>"))
                    : Collections.<Option>emptyList();
        }
        if (parent.name.equals("properties")) return PROPERTIES;
        if (parent.name.equals("configuration")) {
            List<Option> own = CONFIGURATION.get(pluginOf(parent));
            if (own != null) return own;
            List<Option> all = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (List<Option> options : CONFIGURATION.values()) {
                for (Option o : options) if (seen.add(o.name)) all.add(o);
            }
            return all;
        }
        List<Option> known = CHILDREN.get(parent.name);
        if (known == null) return Collections.emptyList();
        List<Option> out = new ArrayList<>(known.size());
        for (Option o : known) out.add(withBody(o));
        return out;
    }

    /** An element made of others opens on lines of its own; coordinates come with it. */
    private static Option withBody(Option o) {
        String inside;
        switch (o.name) {
            case "dependency":
            case "exclusion":
            case "parent":
                inside = "\n    <groupId>$1</groupId>\n    <artifactId>$2</artifactId>\n"
                        + (o.name.equals("exclusion") ? "" : "    <version>$0</version>\n");
                break;
            case "plugin":
                inside = "\n    <groupId>${1:org.apache.maven.plugins}</groupId>\n"
                        + "    <artifactId>$2</artifactId>\n    <version>$0</version>\n";
                break;
            case "repository":
            case "pluginRepository":
                inside = "\n    <id>$1</id>\n    <url>$0</url>\n";
                break;
            case "execution":
                inside = "\n    <phase>$1</phase>\n    <goals>\n        <goal>$0</goal>\n    </goals>\n";
                break;
            case "modelVersion":
                inside = "4.0.0$0";
                break;
            default:
                boolean holds = CHILDREN.containsKey(o.name) || o.name.equals("properties")
                        || o.name.equals("configuration");
                inside = holds ? "\n    $0\n" : null;
                break;
        }
        return inside == null ? o : new Option(o.name, o.about, ">" + inside + "</" + o.name + ">");
    }

    @Override
    boolean onlyOnce(@NonNull Element parent, @NonNull String child) {
        return !LISTS.contains(parent.name);
    }

    @NonNull
    @Override
    List<Option> attributes(@NonNull Element element) {
        switch (element.name) {
            case "project":
                return described("xmlns", "http://maven.apache.org/POM/4.0.0",
                        "xmlns:xsi", "http://www.w3.org/2001/XMLSchema-instance",
                        "xsi:schemaLocation", "address of the schema",
                        "child.project.url.inherit.append.path", "true or false");
            case "transformer":
                return described("implementation", "class of the transformer");
            case "configuration":
                return described("combine.self", "override or merge", "combine.children", "append or merge");
            default:
                return Collections.emptyList();
        }
    }

    @NonNull
    @Override
    List<Option> attributeValues(@NonNull Element element, @NonNull String attribute, @Nullable File dir) {
        switch (attribute) {
            case "xmlns":
                return words("namespace of a pom", "http://maven.apache.org/POM/4.0.0");
            case "xmlns:xsi":
                return words("namespace of schemas", "http://www.w3.org/2001/XMLSchema-instance");
            case "xsi:schemaLocation":
                return words("schema of a pom",
                        "http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd");
            case "implementation":
                String shade = "org.apache.maven.plugins.shade.resource.";
                return described(shade + "ManifestResourceTransformer", "sets the main class",
                        shade + "ServicesResourceTransformer", "joins META-INF/services",
                        shade + "AppendingTransformer", "joins files of a name");
            case "combine.self":
                return words("", "override", "merge", "remove");
            case "combine.children":
                return words("", "append", "merge");
            default:
                return Collections.emptyList();
        }
    }

    // ── Text ────────────────────────────────────────────────────────────────

    @NonNull
    @Override
    List<Option> textValues(@NonNull Element element, @Nullable File dir) {
        Element in = element.parent;
        String parent = in == null ? "" : in.name;
        switch (element.name) {
            case "scope":
                return described("test", "for tests only", "provided", "there when the program runs",
                        "runtime", "not needed to compile", "compile", "everywhere, the default",
                        "import", "versions from a BOM", "system", "a file on this device");
            case "packaging":
                return described("jar", "a library or a program", "pom", "a parent or a list of versions",
                        "war", "a web application", "ear", "an enterprise archive", "maven-plugin", "a plugin");
            case "type":
                return described("jar", "the default", "pom", "with the import scope", "test-jar", "tests of a library",
                        "war", "a web archive", "zip", "an archive");
            case "phase":
            case "defaultGoal":
                return PHASES;
            case "goal":
                return goals(in);
            case "modelVersion":
                return words("the only one there is", "4.0.0");
            case "optional": case "enabled": case "filtering": case "inherited": case "activeByDefault":
            case "addClasspath": case "skipTests": case "maven.test.skip": case "createDependencyReducedPom":
            case "minimizeJar": case "appendAssemblyId": case "parameters": case "showWarnings":
            case "showDeprecation": case "testFailureIgnore": case "shadedArtifactAttached":
            case "overWriteReleases": case "stripVersion":
                return words("", "true", "false");
            case "maven.compiler.release": case "maven.compiler.source": case "maven.compiler.target":
            case "release": case "source": case "target": case "java.version":
                return words("version of Java", "21", "17", "11", "1.8");
            case "project.build.sourceEncoding": case "project.reporting.outputEncoding": case "encoding":
                return words("", "UTF-8");
            case "updatePolicy":
                return words("", "daily", "always", "never", "interval:60");
            case "checksumPolicy":
                return words("", "warn", "fail", "ignore");
            case "family":
                return words("", "unix", "mac", "windows");
            case "descriptorRef":
                return described("jar-with-dependencies", "one jar with every library", "bin", "the jar and documents",
                        "src", "the sources", "project", "the whole project");
            case "groupId":
                return isPlugin(parent) ? pluginGroups() : parent.equals("project") ? NONE : groups(in);
            case "artifactId":
                return isPlugin(parent) ? pluginNames(in) : parent.equals("project") ? NONE : artifacts(in);
            case "version":
                return parent.equals("project") ? words("", "1.0", "1.0-SNAPSHOT") : versions(in);
            case "url":
                if (!parent.equals("repository") && !parent.equals("pluginRepository")) return NONE;
                List<Option> urls = new ArrayList<>();
                urls.add(new Option("https://repo.maven.apache.org/maven2", "Maven Central"));
                for (GradleCatalog.Item item : GradleCatalog.REPOSITORY_URLS) {
                    urls.add(new Option(item.text, item.description));
                }
                return urls;
            case "module": case "sourceDirectory": case "testSourceDirectory": case "directory":
            case "scriptSourceDirectory":
                return files(dir, element.text(), true);
            case "relativePath": case "systemPath": case "filter": case "manifestFile":
                return files(dir, element.text(), false);
            default:
                return NONE;
        }
    }

    private static final List<Option> NONE = Collections.emptyList();

    private static boolean isPlugin(String parent) {
        return parent.equals("plugin");
    }

    @Nullable
    private static String pluginOf(@Nullable Element inside) {
        for (Element e = inside; e != null; e = e.parent) {
            if (e.name.equals("plugin")) return e.childText("artifactId");
        }
        return null;
    }

    private static List<Option> goals(@Nullable Element goals) {
        String plugin = pluginOf(goals);
        List<Option> out = new ArrayList<>();
        for (String[] p : PLUGINS) {
            if (plugin != null && !plugin.isEmpty() && !p[1].equals(plugin)) continue;
            for (String goal : p[3].split(" ")) out.add(new Option(goal, p[1]));
        }
        return out;
    }

    private static List<Option> pluginGroups() {
        Set<String> groups = new LinkedHashSet<>();
        for (String[] p : PLUGINS) groups.add(p[0]);
        return words("", groups.toArray(new String[0]));
    }

    private static List<Option> pluginNames(Element plugin) {
        String group = plugin.childText("groupId");
        List<Option> out = new ArrayList<>();
        for (String[] p : PLUGINS) {
            if (group.isEmpty() || group.equals(p[0])) out.add(new Option(p[1], p[4]));
        }
        return out;
    }

    /** {@code group:artifact} and a description, for every library known here. */
    private static List<Option> libraries() {
        List<Option> out = new ArrayList<>();
        for (GradleCatalog.Item item : GradleCatalog.LIBRARIES) {
            // An Android library is an .aar, which a Maven project cannot use.
            if (item.is(GradleCatalog.PLUGIN) || item.is(GradleCatalog.ANDROID)) continue;
            out.add(new Option(GradleCatalog.moduleOf(item.text), item.description));
        }
        out.addAll(described(MORE_LIBRARIES));
        return out;
    }

    private static List<Option> groups(Element dependency) {
        String artifact = dependency.childText("artifactId");
        Map<String, String> groups = new java.util.LinkedHashMap<>();
        for (Option o : libraries()) {
            int colon = o.name.indexOf(':');
            if (!artifact.isEmpty() && !artifact.equals(o.name.substring(colon + 1))) continue;
            groups.putIfAbsent(o.name.substring(0, colon), o.about);
        }
        if (groups.isEmpty()) for (Option o : libraries()) {
            groups.putIfAbsent(o.name.substring(0, o.name.indexOf(':')), o.about);
        }
        List<Option> out = new ArrayList<>();
        for (Map.Entry<String, String> e : groups.entrySet()) out.add(new Option(e.getKey(), e.getValue()));
        return out;
    }

    private static List<Option> artifacts(Element dependency) {
        String group = dependency.childText("groupId");
        List<Option> out = new ArrayList<>();
        for (Option o : libraries()) {
            int colon = o.name.indexOf(':');
            if (group.isEmpty() || group.equals(o.name.substring(0, colon))) {
                out.add(new Option(o.name.substring(colon + 1), o.about));
            }
        }
        return out;
    }

    /**
     * Versions that are known to exist: the ones already downloaded for this
     * project, a plugin's from the list above, and the project's own
     * {@code <name.version>} properties. Nothing is guessed.
     */
    private List<Option> versions(@Nullable Element owner) {
        if (owner == null) return NONE;
        String artifact = owner.childText("artifactId");
        List<Option> out = new ArrayList<>();
        if (!artifact.isEmpty()) {
            for (String[] p : PLUGINS) {
                if (p[1].equals(artifact) && !p[2].isEmpty()) out.add(new Option(p[2], artifact));
            }
            for (GradleCatalog.Item item : GradleCatalog.LIBRARIES) {
                String module = GradleCatalog.moduleOf(item.text);
                if (module.endsWith(":" + artifact) && item.text.length() > module.length() + 1) {
                    out.add(new Option(item.text.substring(module.length() + 1), artifact));
                }
            }
            File[] jars = repository == null ? null : repository.listFiles();
            if (jars != null) {
                for (File jar : jars) {
                    String name = jar.getName();
                    if (!name.startsWith(artifact + "-") || !name.endsWith(".jar")) continue;
                    String version = name.substring(artifact.length() + 1, name.length() - 4);
                    if (!version.isEmpty() && Character.isDigit(version.charAt(0))) {
                        out.add(new Option(version, "downloaded"));
                    }
                }
            }
        }
        Element root = owner;
        while (root.parent != null) root = root.parent;
        for (Option o : properties(root)) {
            if (o.name.endsWith("version") && !BUILT_IN.contains(o)) {
                out.add(new Option("${" + o.name + "}", o.about));
            }
        }
        return out;
    }

    // ── Properties and templates ────────────────────────────────────────────

    @NonNull
    @Override
    List<Option> properties(@NonNull Element document) {
        List<Option> out = new ArrayList<>();
        Element project = document.child("project");
        if (project != null) {
            collect(project.child("properties"), out);
            Element profiles = project.child("profiles");
            if (profiles != null) {
                for (Element profile : profiles.children) collect(profile.child("properties"), out);
            }
        }
        out.addAll(BUILT_IN);
        return out;
    }

    private static void collect(@Nullable Element properties, List<Option> out) {
        if (properties == null) return;
        for (Element e : properties.children) out.add(new Option(e.name, e.text()));
    }

    @NonNull
    @Override
    List<Option> templates(@NonNull Element parent) {
        List<Option> out = new ArrayList<>();
        if (parent.name.equals("dependencies")) {
            Set<String> present = new HashSet<>();
            for (Element d : parent.children) present.add(d.childText("groupId") + ":" + d.childText("artifactId"));
            Map<String, GradleCatalog.Item> items = new HashMap<>();
            for (GradleCatalog.Item item : GradleCatalog.LIBRARIES) {
                items.put(GradleCatalog.moduleOf(item.text), item);
            }
            for (Option o : libraries()) {
                if (present.contains(o.name)) continue;
                int colon = o.name.indexOf(':');
                GradleCatalog.Item item = items.get(o.name);
                String version = item == null || item.text.length() <= o.name.length() + 1
                        ? "$1" : Templates.escape(item.text.substring(o.name.length() + 1));
                boolean test = item != null && item.is(GradleCatalog.TEST);
                boolean bom = item != null && item.is(GradleCatalog.BOM);
                boolean processor = item != null && item.is(GradleCatalog.PROCESSOR);
                out.add(new Option(o.name, o.about, "<dependency>\n    <groupId>" + o.name.substring(0, colon)
                        + "</groupId>\n    <artifactId>" + o.name.substring(colon + 1) + "</artifactId>\n"
                        + "    <version>" + version + "</version>\n"
                        + (test ? "    <scope>test</scope>\n" : "")
                        + (processor ? "    <scope>provided</scope>\n" : "")
                        + (bom ? "    <type>pom</type>\n    <scope>import</scope>\n" : "")
                        + "</dependency>$0"));
            }
        } else if (parent.name.equals("plugins")) {
            for (String[] p : PLUGINS) {
                out.add(new Option(p[1], p[4], "<plugin>\n    <groupId>" + p[0] + "</groupId>\n    <artifactId>"
                        + p[1] + "</artifactId>\n    <version>" + (p[2].isEmpty() ? "$1" : p[2]) + "</version>\n"
                        + configured(p[1]) + "</plugin>$0"));
            }
        } else if (parent.name.equals("project") && parent.child("properties") == null) {
            out.add(new Option("java21", "Java 21 and UTF-8", "<properties>\n"
                    + "    <maven.compiler.release>21</maven.compiler.release>\n"
                    + "    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>\n</properties>$0"));
        }
        return out;
    }

    /** The settings a plugin is nearly always added for. */
    private static String configured(String plugin) {
        String manifest = "        <archive>\n            <manifest>\n"
                + "                <mainClass>${2:com.example.Main}</mainClass>\n"
                + "            </manifest>\n        </archive>\n";
        switch (plugin) {
            case "maven-compiler-plugin":
                return "    <configuration>\n        <release>${2:21}</release>\n    </configuration>\n";
            case "exec-maven-plugin":
                return "    <configuration>\n        <mainClass>${2:com.example.Main}</mainClass>\n"
                        + "    </configuration>\n";
            case "maven-jar-plugin":
                return "    <configuration>\n" + manifest + "    </configuration>\n";
            case "maven-assembly-plugin":
                return "    <configuration>\n        <descriptorRefs>\n"
                        + "            <descriptorRef>jar-with-dependencies</descriptorRef>\n"
                        + "        </descriptorRefs>\n" + manifest + "    </configuration>\n"
                        + run("package", "single");
            case "maven-shade-plugin":
                return run("package", "shade");
            default:
                return "";
        }
    }

    private static String run(String phase, String goal) {
        return "    <executions>\n        <execution>\n            <phase>" + phase + "</phase>\n            <goals>\n"
                + "                <goal>" + goal + "</goal>\n            </goals>\n        </execution>\n"
                + "    </executions>\n";
    }
}
