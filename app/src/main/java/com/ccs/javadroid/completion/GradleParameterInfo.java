package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.GradleScriptScanner.Token;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What a call in a build script expects. Scripts talk to objects no index
 * knows, so the signatures are written down here, for what scripts really
 * call; an argument without parentheses, {@code exclude group: 'a'}, counts too.
 */
final class GradleParameterInfo {

    private static final Map<String, List<ParameterInfo.Signature>> KNOWN = new HashMap<>();
    /** A dependency configuration of a flavour or a build type, which every project names anew. */
    private static final Pattern CONFIGURATION = Pattern.compile(
            "\\w*(?:[iI]mplementation|[aA]pi|[cC]ompileOnly|[cC]ompileOnlyApi|[rR]untimeOnly|[aA]nnotationProcessor)"
            + "|kapt\\w*|ksp\\w*|classpath|(?:test|androidTest)?[cC]ompile|provided|runtime|lintChecks|coreLibraryDesugaring");
    private static final List<ParameterInfo.Signature> DEPENDENCY;

    /** One signature: parameters as {@code name: Type}; the last may start with {@code vararg}. */
    private static ParameterInfo.Signature signature(String name, String... parameters) {
        List<String> names = new ArrayList<>();
        int vararg = -1;
        for (int i = 0; i < parameters.length; i++) {
            if (parameters[i].startsWith("vararg ")) vararg = i;
            names.add(parameters[i].replace("vararg ", "").replaceAll(":.*", ""));
        }
        return new ParameterInfo.Signature(name, Arrays.asList(parameters), names, vararg);
    }

    /** @param where the block or the object a name has this meaning in, or empty for everywhere */
    private static void know(String where, String name, String... parameters) {
        String key = where.isEmpty() ? name : where + "." + name;
        List<ParameterInfo.Signature> list = KNOWN.get(key);
        if (list == null) KNOWN.put(key, list = new ArrayList<>());
        list.add(signature(name, parameters));
    }

    static {
        DEPENDENCY = Arrays.asList(signature("", "dependencyNotation: Any"),
                signature("", "group: String", "name: String", "version: String"));
        know("", "project", "path: String");
        know("", "platform", "notation: Any");
        know("", "enforcedPlatform", "notation: Any");
        know("", "kotlin", "module: String", "version: String");
        know("plugins", "kotlin", "module: String");
        know("plugins", "id", "id: String");
        know("plugins", "alias", "notation: Provider<PluginDependency>");
        know("plugins", "version", "version: String");
        know("plugins", "apply", "apply: Boolean");
        know("", "apply", "plugin: String");
        know("", "apply", "from: Any");
        know("", "file", "path: Any");
        know("", "files", "vararg paths: Any");
        know("", "fileTree", "baseDir: Any");
        know("", "fileTree", "dir: Any", "include: List<String>");
        know("", "uri", "path: Any");
        know("", "exclude", "group: String", "module: String");
        for (String copy : new String[] {"jar", "copy", "processResources", "sourceSets", "java", "resources",
                "resources", "packaging", "packagingOptions", "test", "fileTree"}) {
            know(copy, "exclude", "vararg patterns: String");
        }
        know("", "include", "vararg patterns: String");
        know("settings", "include", "vararg projectPaths: String");
        know("", "includeBuild", "rootProject: Any");
        know("", "from", "vararg sourcePaths: Any");
        know("", "into", "destDir: Any");
        know("", "rename", "sourceRegEx: String", "replaceWith: String");
        know("", "maven", "url: Any");
        know("", "url", "path: Any");
        know("", "flatDir", "dirs: Any");
        know("", "srcDir", "srcDir: Any");
        know("", "srcDirs", "vararg srcDirs: Any");
        know("", "srcFile", "srcFile: Any");
        know("JavaLanguageVersion", "of", "version: Int");
        know("JavaVersion", "toVersion", "value: Any");
        know("JvmVendorSpec", "matching", "match: String");
        know("JvmTarget", "fromTarget", "target: String");
        know("", "jvmToolchain", "jdkVersion: Int");
        know("", "register", "name: String");
        know("", "register", "name: String", "type: Class<T>");
        know("", "register", "name: String", "type: Class<T>", "vararg constructorArgs: Any");
        know("", "create", "name: String");
        know("", "create", "name: String", "type: Class<T>");
        know("", "task", "name: String");
        know("", "task", "name: String", "type: Class<T>");
        know("", "named", "name: String");
        know("", "getByName", "name: String");
        know("", "findByName", "name: String");
        know("", "maybeCreate", "name: String");
        know("", "withType", "type: Class<T>");
        for (String task : new String[] {"dependsOn", "finalizedBy", "mustRunAfter", "shouldRunAfter"}) {
            know("", task, "vararg tasks: Any");
        }
        know("", "attributes", "vararg attributes: Pair<String, Any>");
        know("", "args", "vararg args: Any");
        know("", "jvmArgs", "vararg arguments: Any");
        know("", "commandLine", "vararg arguments: Any");
        know("", "environment", "name: String", "value: Any");
        know("", "systemProperty", "name: String", "value: Any");
        know("providers", "systemProperty", "propertyName: String");
        know("providers", "gradleProperty", "propertyName: String");
        know("providers", "environmentVariable", "variableName: String");
        know("System", "getenv", "name: String");
        know("System", "getProperty", "key: String");
        know("System", "getProperty", "key: String", "def: String");
        know("", "property", "propertyName: String");
        know("", "findProperty", "propertyName: String");
        know("", "hasProperty", "propertyName: String");
        know("", "buildConfigField", "type: String", "name: String", "value: String");
        know("", "resValue", "type: String", "name: String", "value: String");
        know("", "proguardFiles", "vararg files: Any");
        know("", "consumerProguardFiles", "vararg files: Any");
        know("", "proguardFile", "proguardFile: Any");
        know("", "getDefaultProguardFile", "name: String");
        know("", "missingDimensionStrategy", "dimension: String", "vararg requestedValues: String");
        know("", "flavorDimensions", "vararg dimensions: String");
        know("", "abiFilters", "vararg abiFilters: String");
        know("", "resConfigs", "vararg config: String");
        know("", "initWith", "that: BuildType");
        know("", "useLibrary", "name: String");
        know("", "useLibrary", "name: String", "required: Boolean");
        know("", "events", "vararg events: Any");
        know("", "argument", "name: String", "value: String");
        know("", "arg", "name: String", "value: String");
        know("libs", "version", "alias: String", "version: String");
        know("libs", "library", "alias: String", "groupArtifactVersion: String");
        know("libs", "library", "alias: String", "group: String", "artifact: String");
        know("libs", "plugin", "alias: String", "id: String");
        know("libs", "bundle", "alias: String", "aliases: List<String>");
        for (String level : new String[] {"lifecycle", "quiet", "info", "warn", "error", "debug"}) {
            know("logger", level, "message: String");
        }
        know("", "println", "message: Any");
    }

    private GradleParameterInfo() {}

    @Nullable
    static ParameterInfo at(@NonNull CharSequence source, int caret, boolean kotlin) {
        GradleScriptScanner.Scan scan = GradleScriptScanner.scan(source, caret, kotlin);
        if (scan.place == GradleScriptScanner.Place.COMMENT) return null;
        List<Token> t = scan.tokens;
        int i = t.size() - 1;
        while (i >= 0 && t.get(i).start >= caret) i--;
        int commas = 0;
        int argument = -1;
        for (; i >= 0; i--) {
            Token tok = t.get(i);
            if ((tok.is(")") || tok.is("]") || tok.is("}")) && tok.end <= caret) {
                i = opening(t, i);
                if (i < 0) return null;
            } else if (tok.is(",")) {
                if (commas++ == 0) argument = i + 1;
            } else if (tok.is("(")) {
                if (i > 0 && t.get(i - 1).type == GradleScriptScanner.IDENT) {
                    return info(t, i - 1, argument < 0 ? i + 1 : argument, commas, tok.start, caret, kotlin, scan);
                }
                commas = 0;
                argument = -1;
            } else if (tok.is("[")) {
                commas = 0;
                argument = -1;
            } else if (tok.is("{") || tok.is(";") || tok.type == GradleScriptScanner.NEWLINE && !goesOn(t, i)) {
                break;
            }
        }
        // Not in parentheses: "exclude group: 'a', module: 'b'" of Groovy.
        int head = i + 1;
        while (head + 2 < t.size() && t.get(head + 1).is(".")) head += 2;
        if (kotlin || head + 1 >= t.size() || t.get(head).type != GradleScriptScanner.IDENT) return null;
        Token next = t.get(head + 1);
        if (next.start >= caret || next.type == GradleScriptScanner.SYMBOL && !next.is("[")
                || next.type == GradleScriptScanner.NEWLINE) return null;
        return info(t, head, argument < 0 ? head + 1 : argument, commas, t.get(head).start, caret, false, scan);
    }

    private static boolean goesOn(List<Token> t, int newline) {
        int before = newline - 1;
        while (before >= 0 && t.get(before).type == GradleScriptScanner.NEWLINE) before--;
        return before >= 0 && (t.get(before).is(",") || t.get(before).is("(") || t.get(before).is("["));
    }

    private static int opening(List<Token> t, int close) {
        int depth = 0;
        for (int i = close; i >= 0; i--) {
            Token x = t.get(i);
            if (x.is(")") || x.is("]") || x.is("}")) depth++;
            else if ((x.is("(") || x.is("[") || x.is("{")) && --depth == 0) return i;
        }
        return -1;
    }

    @Nullable
    private static ParameterInfo info(List<Token> t, int name, int argument, int index, int anchor, int caret,
                                      boolean kotlin, GradleScriptScanner.Scan scan) {
        String callee = t.get(name).text;
        String owner = name > 1 && t.get(name - 1).is(".") ? t.get(name - 2).text : null;
        // Declaring a function is not calling it.
        if (name > 0 && (t.get(name - 1).isWord("fun") || t.get(name - 1).isWord("def"))) return null;
        List<ParameterInfo.Signature> found = owner == null ? null : KNOWN.get(owner + "." + callee);
        for (int i = scan.chain.size() - 1; i >= 0 && found == null; i--) {
            found = KNOWN.get(scan.chain.get(i) + "." + callee);
        }
        boolean dependencies = !scan.chain.isEmpty() && scan.chain.get(scan.chain.size() - 1).equals("dependencies");
        if (found == null && owner == null && dependencies && CONFIGURATION.matcher(callee).matches()) found = DEPENDENCY;
        // Only a settings script has nothing around an include.
        if (found == null && callee.equals("include") && scan.chain.isEmpty()) found = KNOWN.get("settings.include");
        if (found == null) found = KNOWN.get(callee);
        if (found == null) return null;
        List<ParameterInfo.Signature> sorted = new ArrayList<>(found);
        Collections.sort(sorted, (a, b) -> a.parameters.size() - b.parameters.size());
        while (argument < t.size() && t.get(argument).type == GradleScriptScanner.NEWLINE) argument++;
        String given = null;
        if (argument + 1 < t.size() && t.get(argument).type == GradleScriptScanner.IDENT
                && t.get(argument + 1).start < caret && t.get(argument + 1).is(kotlin ? "=" : ":")) {
            given = t.get(argument).text;
        }
        return new ParameterInfo(sorted, index, given, anchor);
    }
}
