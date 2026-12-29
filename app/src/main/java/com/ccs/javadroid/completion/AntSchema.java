package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.XmlScanner.Element;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@code build.xml}: Ant's tasks and types, and the targets, properties and ids of the script itself. */
final class AntSchema extends XmlSchema {

    private static final class Kind {
        final String about;
        final String[] attributes;
        final String[] children;

        Kind(String about, String attributes, String children) {
            this.about = about;
            this.attributes = split(attributes);
            this.children = split(children);
        }

        private static String[] split(String list) {
            return list.isEmpty() ? new String[0] : list.split(" ");
        }
    }

    private static final Map<String, Kind> KINDS = new LinkedHashMap<>();
    private static final String FILES = "fileset dirset filelist";
    private static final String PATTERNS = "include exclude patternset";
    private static final String PATHS = "pathelement fileset path dirset filelist";
    /** Tasks in the order they are likely to be wanted. */
    private static final List<String> TASKS = new ArrayList<>();

    private static void task(String name, String about, String attributes, String children) {
        KINDS.put(name, new Kind(about, attributes, children));
        TASKS.add(name);
    }

    private static void type(String name, String about, String attributes, String children) {
        KINDS.put(name, new Kind(about, attributes, children));
    }

    static {
        type("project", "root of the script", "name default basedir", "");
        type("target", "a step that can be run", "name depends description if unless", "");
        type("extension-point", "a target others add to", "name depends description if unless", "");

        task("javac", "compiles Java", "srcdir destdir classpathref classpath debug includeantruntime encoding release "
                + "source target includes excludes deprecation fork nowarn failonerror",
                "classpath src include exclude compilerarg patternset");
        task("jar", "builds a jar", "destfile basedir includes excludes manifest compress update",
                "manifest fileset zipfileset zipgroupfileset metainf service include exclude");
        task("java", "runs a class", "classname classpathref classpath jar fork failonerror dir args maxmemory timeout "
                + "output error resultproperty", "classpath arg jvmarg sysproperty env");
        task("mkdir", "makes a directory", "dir", "");
        task("delete", "deletes files", "dir file includeemptydirs quiet failonerror verbose", FILES + " include exclude");
        task("copy", "copies files", "file todir tofile overwrite flatten encoding failonerror preservelastmodified",
                FILES + " filterset mapper filterchain");
        task("move", "moves files", "file todir tofile overwrite", FILES + " mapper filterset");
        task("echo", "prints a message", "message file append level encoding", "");
        task("property", "sets a value", "name value file location environment refid resource prefix", "classpath");
        task("path", "a class path to reuse", "id refid location path", PATHS);
        task("fileset", "a set of files", "dir id includes excludes casesensitive refid file", PATTERNS + " filename");
        task("junit", "runs JUnit tests", "printsummary haltonfailure haltonerror fork showoutput failureproperty",
                "classpath formatter test batchtest jvmarg sysproperty");
        task("junitlauncher", "runs JUnit 5 tests", "printsummary haltonfailure failureproperty",
                "classpath testclasses test listener");
        task("javadoc", "writes documentation", "sourcepath destdir packagenames author version encoding classpathref "
                + "windowtitle access", "classpath fileset packageset link");
        task("exec", "runs a program", "executable dir failonerror output outputproperty resultproperty os osfamily "
                + "timeout spawn", "arg env");
        task("zip", "builds a zip", "destfile basedir includes excludes compress update", "fileset zipfileset include exclude");
        task("unzip", "unpacks a zip", "src dest overwrite", "fileset patternset mapper");
        task("tar", "builds a tar", "destfile basedir compression longfile", "tarfileset");
        task("untar", "unpacks a tar", "src dest compression overwrite", "fileset patternset");
        task("gzip", "compresses a file", "src destfile", "");
        task("gunzip", "unpacks a gz file", "src dest", "");
        task("war", "builds a web archive", "destfile webxml basedir needxmlfile", "fileset lib classes webinf metainf");
        task("available", "sets a property when a file is there", "property file classname type value classpathref",
                "classpath filepath");
        task("condition", "sets a property when a test holds", "property value else", "");
        task("antcall", "runs another target", "target inheritall inheritrefs", "param reference");
        task("ant", "runs another script", "antfile dir target inheritall output", "property reference");
        task("subant", "runs scripts of other projects", "target buildpath failonerror genericantfile", FILES + " property");
        task("import", "adds targets of another script", "file optional as prefix", "");
        task("include", "adds targets under a prefix", "file as optional prefix", "");
        task("macrodef", "a task of your own", "name description backtrace", "attribute element sequential text");
        task("taskdef", "adds a task from a jar", "name classname resource classpathref classpath uri", "classpath");
        task("typedef", "adds a type from a jar", "name classname resource classpathref", "classpath");
        task("replace", "replaces text in files", "file dir token value includes excludes encoding summary",
                "replacetoken replacevalue replacefilter fileset");
        task("replaceregexp", "replaces by a pattern", "file match replace flags byline encoding",
                "regexp substitution fileset");
        task("concat", "joins files", "destfile append encoding fixlastline", FILES + " header footer");
        task("get", "downloads a file", "src dest usetimestamp skipexisting verbose", "url");
        task("fail", "stops the build", "message if unless status", "condition");
        task("tstamp", "sets DSTAMP and TSTAMP", "prefix", "format");
        task("touch", "changes the time of a file", "file millis datetime mkdirs", FILES);
        task("chmod", "changes permissions", "file dir perm includes excludes type", FILES);
        task("loadfile", "reads a file into a property", "property srcfile encoding quiet", "filterchain");
        task("loadproperties", "reads a properties file", "srcfile resource prefix encoding", "classpath");
        task("propertyfile", "changes a properties file", "file comment jdkproperties", "entry");
        task("pathconvert", "writes a path as text", "property refid pathsep targetos setonempty dirsep", "path map mapper");
        task("uptodate", "checks whether files are new", "property srcfile targetfile value", "srcfiles mapper");
        task("input", "asks a question", "message addproperty defaultvalue validargs", "handler");
        task("parallel", "tasks at the same time", "threadcount failonany timeout", "daemons");
        task("sequential", "tasks one after another", "", "");
        task("sleep", "waits", "seconds milliseconds minutes hours", "");
        task("checksum", "checks or writes a checksum", "file algorithm property verifyproperty fileext", "fileset");
        task("signjar", "signs a jar", "jar alias keystore storepass signedjar", "fileset path");
        task("xslt", "transforms XML", "in out style basedir destdir extension force", "param classpath");
        task("sql", "runs SQL", "driver url userid password src onerror print output", "classpath transaction");
        task("patternset", "a set of patterns", "id includes excludes refid", "include exclude includesfile excludesfile");
        task("filterset", "values put into copied files", "id begintoken endtoken", "filter filtersfile");
        task("dirset", "a set of directories", "dir id includes excludes", PATTERNS);
        task("filelist", "a list of files", "dir files id refid", "file");

        type("classpath", "where classes are", "refid path location", PATHS);
        type("src", "a source directory", "path location refid", "pathelement");
        type("pathelement", "a place in a path", "location path", "");
        type("include", "a pattern to take", "name if unless", "");
        type("exclude", "a pattern to leave out", "name if unless", "");
        type("arg", "an argument", "value line path file pathref", "");
        type("jvmarg", "an option of the JVM", "value line path", "");
        type("compilerarg", "an option of javac", "value line compiler", "");
        type("sysproperty", "a system property", "key value file path", "");
        type("env", "an environment variable", "key value file path", "");
        type("manifest", "manifest of the jar", "", "attribute section");
        type("section", "part of a manifest", "name", "attribute");
        type("attribute", "a line of the manifest, or an attribute of a macro", "name value default", "");
        type("element", "a nested element of a macro", "name optional implicit", "");
        type("zipfileset", "files of a zip", "src dir prefix fullpath includes excludes filemode", PATTERNS);
        type("zipgroupfileset", "contents of every zip", "dir includes excludes", PATTERNS);
        type("tarfileset", "files of a tar", "dir prefix fullpath filemode includes excludes", PATTERNS);
        type("metainf", "files for META-INF", "dir includes excludes file", PATTERNS);
        type("lib", "files for WEB-INF/lib", "dir includes excludes", PATTERNS);
        type("classes", "files for WEB-INF/classes", "dir includes excludes", PATTERNS);
        type("webinf", "files for WEB-INF", "dir includes excludes", PATTERNS);
        type("service", "a META-INF/services entry", "type provider", "provider");
        type("mapper", "how names change", "type from to refid", "");
        type("filter", "a value to put in", "token value", "");
        type("filterchain", "changes to the text", "", "expandproperties striplinecomments tokenfilter headfilter tailfilter");
        type("formatter", "how results are written", "type usefile", "");
        type("test", "a test class", "name todir outfile", "formatter");
        type("batchtest", "many test classes", "todir fork", "fileset formatter");
        type("testclasses", "many test classes", "outputdir", "fileset listener");
        type("listener", "how results are written", "type outputdir resultfile sendsysout", "");
        type("param", "a value passed on", "name value expression", "");
        type("reference", "an id passed on", "refid torefid", "");
        type("format", "a date format", "property pattern timezone locale", "");
        type("replacefilter", "a replacement", "token value property", "replacetoken replacevalue");
        type("regexp", "a pattern", "pattern", "");
        type("substitution", "what to put instead", "expression", "");
        type("entry", "a line of a properties file", "key value type operation default", "");
        type("filename", "chosen by name", "name negate", "");
        type("link", "documentation to link to", "href offline", "");
        type("url", "an address", "url", "");
        type("daemons", "tasks in the background", "", "");

        String tests = "";
        type("equals", "two texts are the same", "arg1 arg2 casesensitive trim", tests);
        type("isset", "a property is set", "property", tests);
        type("istrue", "the value is true", "value", tests);
        type("isfalse", "the value is false", "value", tests);
        type("not", "the opposite", "", tests);
        type("and", "all of them", "", tests);
        type("or", "any of them", "", tests);
        type("os", "the operating system", "family name arch version", tests);
        type("contains", "a text holds another", "string substring casesensitive", tests);
        type("matches", "a text fits a pattern", "string pattern casesensitive", tests);
        type("javaversion", "version of Java", "atleast exactly", tests);
        type("http", "an address answers", "url errorsbeginat", tests);
    }

    private static final List<String> CONDITIONS = Arrays.asList("isset", "equals", "available", "not", "and", "or",
            "istrue", "isfalse", "os", "contains", "matches", "uptodate", "javaversion", "http");
    private static final Set<String> HOLDS_CONDITIONS = new HashSet<>(Arrays.asList("condition", "not", "and", "or"));
    private static final Set<String> HOLDS_TASKS = new HashSet<>(Arrays.asList(
            "target", "extension-point", "sequential", "parallel", "daemons"));

    /** What each task is hardly ever written without. */
    private static final Map<String, String> BODIES = new LinkedHashMap<>();

    static {
        BODIES.put("target", " name=\"$1\">\n    $0\n</target>");
        BODIES.put("javac", " srcdir=\"${1:src}\" destdir=\"${2:build/classes}\" includeantruntime=\"false\"/>$0");
        BODIES.put("jar", " destfile=\"${1:app.jar}\" basedir=\"${2:build/classes}\">\n    <manifest>\n"
                + "        <attribute name=\"Main-Class\" value=\"${3:Main}\"/>\n    </manifest>\n</jar>$0");
        BODIES.put("java", " classname=\"${1:Main}\" classpath=\"${2:build/classes}\" fork=\"true\"/>$0");
        BODIES.put("mkdir", " dir=\"$1\"/>$0");
        BODIES.put("delete", " dir=\"$1\"/>$0");
        BODIES.put("copy", " todir=\"$1\">\n    <fileset dir=\"$2\"/>\n</copy>$0");
        BODIES.put("move", " file=\"$1\" todir=\"$2\"/>$0");
        BODIES.put("echo", " message=\"$1\"/>$0");
        BODIES.put("property", " name=\"$1\" value=\"$2\"/>$0");
        BODIES.put("path", " id=\"${1:classpath}\">\n    <fileset dir=\"${2:lib}\" includes=\"**/*.jar\"/>\n</path>$0");
        BODIES.put("fileset", " dir=\"$1\" includes=\"$2\"/>$0");
        BODIES.put("antcall", " target=\"$1\"/>$0");
        BODIES.put("import", " file=\"$1\"/>$0");
        BODIES.put("fail", " message=\"$1\"/>$0");
        BODIES.put("exec", " executable=\"$1\">\n    <arg value=\"$2\"/>\n</exec>$0");
        BODIES.put("condition", " property=\"$1\">\n    $0\n</condition>");
        BODIES.put("macrodef", " name=\"$1\">\n    <sequential>\n        $0\n    </sequential>\n</macrodef>");
    }

    // ── Elements ────────────────────────────────────────────────────────────

    @NonNull
    @Override
    List<Option> children(@NonNull Element parent) {
        List<String> names = new ArrayList<>();
        if (parent.name.isEmpty()) {
            if (!parent.children.isEmpty()) return Collections.emptyList();
            return Collections.singletonList(new Option("project", "root of the script",
                    " name=\"${1:app}\" default=\"${2:run}\" basedir=\".\">\n    $0\n</project>"));
        }
        if (parent.name.equals("project")) {
            names.add("target");
            names.add("property");
            names.add("path");
            names.addAll(TASKS);
            names.add("extension-point");
        } else if (HOLDS_TASKS.contains(parent.name)) {
            names.addAll(macros(parent));
            names.addAll(TASKS);
        } else if (HOLDS_CONDITIONS.contains(parent.name)) {
            names.addAll(CONDITIONS);
        } else {
            Kind kind = KINDS.get(parent.name);
            if (kind != null) names.addAll(Arrays.asList(kind.children));
        }
        List<Option> out = new ArrayList<>(names.size());
        for (String name : new LinkedHashSet<>(names)) {
            Kind kind = KINDS.get(name);
            out.add(new Option(name, kind == null ? "macro of this script" : kind.about, body(name, kind, parent)));
        }
        return out;
    }

    private static String body(String name, @Nullable Kind kind, Element parent) {
        String known = BODIES.get(name);
        // <manifest> of a jar and <include> of a fileset are not the tasks of those names.
        if (known != null) return known;
        if (kind == null) return " $0/>";
        boolean holds = kind.children.length > 0 || HOLDS_TASKS.contains(name) || HOLDS_CONDITIONS.contains(name);
        if (kind.attributes.length == 0) {
            return holds ? ">\n    $0\n</" + name + ">" : "/>$0";
        }
        String first = kind.attributes[0];
        if (parent.name.equals("classpath") || parent.name.equals("path")) {
            if (name.equals("path")) first = "refid";
        }
        if (name.equals("attribute") && parent.name.matches("manifest|section")) {
            return " name=\"$1\" value=\"$2\"/>$0";
        }
        return " " + first + "=\"$1\"/>$0";
    }

    private static List<String> macros(Element inside) {
        List<String> out = new ArrayList<>();
        Element project = root(inside).child("project");
        if (project == null) return out;
        for (Element e : project.children) {
            if (e.name.equals("macrodef") || e.name.equals("taskdef")) {
                String name = e.attributes.get("name");
                if (name != null && !name.isEmpty()) out.add(name);
            }
        }
        return out;
    }

    @Override
    boolean onlyOnce(@NonNull Element parent, @NonNull String child) {
        return child.equals("manifest") || child.equals("classpath") && !parent.name.equals("target");
    }

    // ── Attributes ──────────────────────────────────────────────────────────

    @NonNull
    @Override
    List<Option> attributes(@NonNull Element element) {
        Kind kind = KINDS.get(element.name);
        if (kind != null) return words("", kind.attributes);
        // An own macro takes the attributes it declares.
        Element project = root(element).child("project");
        if (project != null) {
            for (Element macro : project.children) {
                if (!macro.name.equals("macrodef") || !element.name.equals(macro.attributes.get("name"))) continue;
                List<Option> out = new ArrayList<>();
                for (Element a : macro.children) {
                    String name = a.attributes.get("name");
                    if (a.name.equals("attribute") && name != null) out.add(new Option(name, "attribute of the macro"));
                }
                return out;
            }
        }
        return Collections.emptyList();
    }

    private static final Set<String> FLAGS = new HashSet<>(Arrays.asList(
            "debug", "includeantruntime", "deprecation", "fork", "nowarn", "failonerror", "overwrite", "flatten",
            "includeemptydirs", "quiet", "verbose", "append", "printsummary", "haltonfailure", "haltonerror",
            "showoutput", "compress", "update", "inheritall", "inheritrefs", "optional", "casesensitive", "spawn",
            "usetimestamp", "skipexisting", "usefile", "trim", "byline", "failonany", "author", "implicit"));
    private static final Set<String> DIRECTORIES = new HashSet<>(Arrays.asList(
            "dir", "srcdir", "destdir", "todir", "basedir", "sourcepath", "outputdir"));
    private static final Set<String> ANY_FILES = new HashSet<>(Arrays.asList(
            "file", "location", "path", "classpath", "srcfile", "tofile", "destfile", "jar", "antfile", "webxml",
            "manifest", "src", "dest", "keystore", "style"));

    @NonNull
    @Override
    List<Option> attributeValues(@NonNull Element element, @NonNull String attribute, @Nullable File dir) {
        String typed = element.attributes.containsKey(attribute) ? element.attributes.get(attribute) : "";
        String owner = element.name;
        Element project = root(element).child("project");
        // The element being typed may be the root, which is not in the tree yet.
        if (project == null && owner.equals("project")) project = element;
        if (attribute.equals("default") && owner.equals("project")
                || attribute.equals("target") && (owner.equals("antcall") || owner.equals("ant"))) {
            return targets(project, null, "");
        }
        if (attribute.equals("depends")) return targets(project, element, typed);
        if (attribute.equals("refid") || attribute.equals("classpathref") || attribute.equals("pathref")) {
            return ids(root(element));
        }
        if (attribute.equals("if") || attribute.equals("unless")
                || attribute.equals("property") && (owner.equals("isset"))) {
            return ownProperties(root(element));
        }
        if (FLAGS.contains(attribute)) return words("", "true", "false");
        switch (attribute) {
            case "encoding":
                return words("", "UTF-8");
            case "source": case "target": case "release":
                return words("version of Java", "21", "17", "11", "1.8");
            case "basedir":
                List<Option> dirs = new ArrayList<>(words("directory of the script", "."));
                dirs.addAll(files(dir, typed, true));
                return dirs;
            case "includes": case "excludes":
                return patterns();
            case "name":
                if (owner.equals("include") || owner.equals("exclude")) return patterns();
                if (owner.equals("attribute") && element.parent != null && element.parent.name.matches("manifest|section")) {
                    return described("Main-Class", "class started by java -jar", "Class-Path", "libraries beside the jar",
                            "Implementation-Title", "name", "Implementation-Version", "version",
                            "Implementation-Vendor", "who made it", "Built-By", "who built it",
                            "Automatic-Module-Name", "name of the module");
                }
                return Collections.emptyList();
            case "level":
                return words("", "info", "warning", "error", "verbose", "debug");
            case "family": case "osfamily":
                return words("", "unix", "mac", "windows");
            case "environment":
                return words("prefix of environment variables", "env");
            case "algorithm":
                return words("", "SHA-256", "MD5", "SHA-1");
            case "compression":
                return words("", "gzip", "bzip2", "xz", "none");
            case "access":
                return words("", "public", "protected", "package", "private");
            case "type":
                if (owner.equals("formatter")) return words("", "plain", "xml", "brief");
                if (owner.equals("listener")) return words("", "legacy-plain", "legacy-xml", "legacy-brief");
                if (owner.equals("mapper")) return words("", "glob", "flatten", "identity", "merge", "regexp", "package");
                if (owner.equals("available") || owner.equals("chmod")) return words("", "file", "dir");
                return Collections.emptyList();
            default:
                break;
        }
        if (DIRECTORIES.contains(attribute)) return files(dir, typed, true);
        if (ANY_FILES.contains(attribute) && !(owner.equals("get") && attribute.equals("src"))) {
            return files(dir, typed, false);
        }
        return Collections.emptyList();
    }

    private static List<Option> patterns() {
        return described("**/*.java", "every Java source", "**/*.jar", "every jar", "**/*.class", "every class",
                "**/*Test.class", "every test class", "**/*.properties", "every properties file", "**/*.xml", "every XML file",
                "**/*", "everything");
    }

    /** Targets by name. For a {@code depends} list, what is already in it goes in front of each. */
    private static List<Option> targets(@Nullable Element project, @Nullable Element self, String typed) {
        if (project == null) return Collections.emptyList();
        int comma = typed.lastIndexOf(',');
        String head = comma < 0 ? "" : typed.substring(0, comma + 1);
        if (comma >= 0 && comma + 1 < typed.length() && typed.charAt(comma + 1) == ' ') head += " ";
        Set<String> taken = new HashSet<>(Arrays.asList(head.trim().split("\\s*,\\s*")));
        List<Option> out = new ArrayList<>();
        for (Element e : project.children) {
            if (!e.name.equals("target") && !e.name.equals("extension-point")) continue;
            String name = e.attributes.get("name");
            if (name == null || name.isEmpty() || taken.contains(name)) continue;
            if (self != null && name.equals(self.attributes.get("name"))) continue;
            String about = e.attributes.get("description");
            out.add(new Option(head + name, about == null ? "target" : about));
        }
        return out;
    }

    private static List<Option> ids(Element document) {
        List<Option> out = new ArrayList<>();
        walk(document, e -> {
            String id = e.attributes.get("id");
            if (id != null && !id.isEmpty()) out.add(new Option(id, e.name));
        });
        return out;
    }

    // ── Properties ──────────────────────────────────────────────────────────

    private static List<Option> ownProperties(Element document) {
        List<Option> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        walk(document, e -> {
            String name = null;
            switch (e.name) {
                case "property":
                    name = e.attributes.get("name");
                    break;
                case "condition": case "available": case "uptodate": case "loadfile": case "pathconvert":
                case "format": case "basename": case "dirname":
                    name = e.attributes.get("property");
                    break;
                case "input":
                    name = e.attributes.get("addproperty");
                    break;
                default:
                    break;
            }
            if (name == null || name.isEmpty() || !seen.add(name)) return;
            String value = e.attributes.get("value");
            if (value == null) value = e.attributes.get("location");
            out.add(new Option(name, value == null ? e.name : value));
        });
        return out;
    }

    @NonNull
    @Override
    List<Option> properties(@NonNull Element document) {
        List<Option> out = ownProperties(document);
        out.addAll(described("basedir", "directory of the script", "ant.project.name", "name of the project",
                "ant.file", "path of the script", "ant.version", "version of Ant", "ant.java.version", "version of Java",
                "java.home", "where Java is", "user.home", "home directory", "user.name", "name of the user",
                "os.name", "operating system", "file.separator", "/ or \\", "path.separator", ": or ;",
                "line.separator", "end of a line", "DSTAMP", "date, after tstamp", "TSTAMP", "time, after tstamp"));
        return out;
    }

    private interface Visitor {
        void visit(Element e);
    }

    private static void walk(Element from, Visitor visitor) {
        for (Element e : from.children) {
            visitor.visit(e);
            walk(e, visitor);
        }
    }

    private static Element root(Element e) {
        while (e.parent != null) e = e.parent;
        return e;
    }

    // ── Templates ───────────────────────────────────────────────────────────

    @NonNull
    @Override
    List<Option> templates(@NonNull Element parent) {
        if (!parent.name.equals("project")) return Collections.emptyList();
        Set<String> present = new HashSet<>();
        for (Option o : targets(parent, null, "")) present.add(o.name);
        List<Option> out = new ArrayList<>();
        String[][] all = {
                {"compile", "target that compiles", "<target name=\"compile\">\n    <mkdir dir=\"${1:build/classes}\"/>\n"
                        + "    <javac srcdir=\"${2:src}\" destdir=\"${1:build/classes}\" includeantruntime=\"false\"/>\n</target>$0"},
                {"run", "target that runs the program", "<target name=\"run\" depends=\"compile\">\n"
                        + "    <java classname=\"${1:Main}\" classpath=\"${2:build/classes}\" fork=\"true\"/>\n</target>$0"},
                {"clean", "target that deletes the result", "<target name=\"clean\">\n    <delete dir=\"${1:build}\"/>\n</target>$0"},
                {"dist", "target that builds a jar", "<target name=\"dist\" depends=\"compile\">\n    <jar" + BODIES.get("jar")
                        .replace("\n", "\n    ").replace("$0", "") + "\n</target>$0"},
        };
        for (String[] t : all) {
            if (!present.contains(t[0])) out.add(new Option(t[0], t[1], t[2]));
        }
        return out;
    }
}
