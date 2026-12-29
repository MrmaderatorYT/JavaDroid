package com.ccs.javadroid.gradle;

import com.ccs.javadroid.maven.PomModel;
import com.ccs.javadroid.run.BuildScript;
import com.ccs.javadroid.run.BuildStep;
import com.ccs.javadroid.run.BuildTask;
import com.ccs.javadroid.run.Program;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The tasks a Gradle script defines, in either language.
 *
 * <p>The script is read, not run: programs to start, and tasks that only bring
 * others together, are understood; code of the script's own is not.</p>
 */
public final class GradleTasks {

    /** {@code tasks.register('x', JavaExec)}, {@code tasks.register<JavaExec>("x")}. */
    private static final Pattern REGISTERED = Pattern.compile(
            "\\btasks\\.(?:register|create)\\s*(?:<\\s*([\\w.]+)\\s*>)?\\s*\\(\\s*[\"']([\\w-]+)[\"']"
                    + "\\s*(?:,\\s*([\\w.]+?)(?:::class(?:\\.java)?|\\.class)?\\s*)?\\)");
    /** {@code task x}, {@code task x(type: JavaExec, dependsOn: y)}. */
    private static final Pattern DECLARED = Pattern.compile("(?m)^[ \\t]*task\\s+([\\w-]+)[ \\t]*(?:\\(([^)]*)\\))?");
    /** {@code val x by tasks.registering(JavaExec::class)}. */
    private static final Pattern DELEGATED = Pattern.compile(
            "\\bval\\s+(\\w+)\\s+by\\s+tasks\\.(?:registering|creating)\\s*(?:\\(\\s*([\\w.]+)::class\\s*\\))?");
    private static final Pattern RUN = Pattern.compile("(?m)^[ \\t]*(?:run|tasks\\.run"
            + "|tasks\\.(?:named|getByName)\\s*(?:<[^>]*>)?\\s*\\(\\s*[\"']run[\"'][^)]*\\))\\s*(?=\\{)");
    private static final Pattern MAIN = Pattern.compile(
            "\\bmain(?:Class(?:Name)?)?\\s*(?:\\.set\\s*\\(\\s*|=\\s*|\\s+)[\"']([^\"']+)[\"']");
    private static final Pattern TYPE = Pattern.compile("\\btype\\s*:\\s*([\\w.]+)");
    private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"|'((?:[^'\\\\]|\\\\.)*)'");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][\\w-]*");
    /** What may stand around plain values without changing them. */
    private static final Pattern PLAIN = Pattern.compile(
            "(?:[\\s\\[\\](),]|\\+|\\bto\\b|\\b(?:mutable)?[lL]istOf\\b|\\barrayOf\\b|\\bas\\s+List\\b)*");

    private final Map<String, String> variables;

    private GradleTasks(Map<String, String> variables) { this.variables = variables; }

    public static void read(File project, PomModel pom, BuildScript into) throws IOException {
        String text = GradleBuildParser.stripComments(new String(java.nio.file.Files.readAllBytes(
                GradlePaths.buildFile(project).toPath()), java.nio.charset.StandardCharsets.UTF_8));
        new GradleTasks(pom.properties).read(text, pom.mainClass, into);
    }

    private void read(String text, String mainClass, BuildScript into) {
        into.run.mainClass = mainClass;
        String application = GradleBuildParser.blockBody(text, "application");
        if (application != null) {
            into.run.vmOptions.addAll(values(application, "applicationDefaultJvmArgs", new ArrayList<>()));
        }
        Matcher run = RUN.matcher(text);
        while (run.find()) configure(into.run, GradleBuildParser.blockAt(text, run.end()), new ArrayList<>());
        into.defaults.addAll(values(text, "defaultTasks", new ArrayList<>()));

        Matcher m = REGISTERED.matcher(text);
        while (m.find()) add(m.group(2), m.group(1) != null ? m.group(1) : m.group(3), "", text, m.end(), into);
        m = DELEGATED.matcher(text);
        while (m.find()) add(m.group(1), m.group(2), "", text, m.end(), into);
        m = DECLARED.matcher(text);
        while (m.find()) {
            String header = m.group(2) == null ? "" : m.group(2);
            Matcher type = TYPE.matcher(header);
            add(m.group(1), type.find() ? type.group(1) : null, header, text, m.end(), into);
        }
    }

    private void add(String name, String type, String header, String text, int from, BuildScript into) {
        while (from < text.length() && Character.isWhitespace(text.charAt(from))) from++;
        String body = from < text.length() && text.charAt(from) == '{' ? GradleBuildParser.blockAt(text, from) : "";
        BuildTask task = new BuildTask(name);
        // Before the code in it is looked into: what that depends on is its own affair.
        for (String statement : statements(body, "dependsOn")) task.dependsOn.addAll(names(statement));
        int depends = header.indexOf("dependsOn");
        if (depends >= 0) task.dependsOn.addAll(names(header.substring(header.indexOf(':', depends) + 1)
                .replaceAll(",\\s*\\w+\\s*:.*", "")));
        if (type != null && type.endsWith("JavaExec")) {
            Program program = new Program();
            configure(program, body, task.beyond);
            task.steps.add(new BuildStep(BuildStep.Action.RUN, program));
        } else if (type != null && !type.endsWith("DefaultTask")) {
            task.beyond.add(type.substring(type.lastIndexOf('.') + 1));
        }
        for (String own : new String[]{"doFirst", "doLast"}) {
            if (Pattern.compile("\\b" + own + "\\b").matcher(body).find()) task.beyond.add(own);
        }
        into.add(task);
    }

    private void configure(Program program, String body, List<String> notUnderstood) {
        Matcher main = MAIN.matcher(body);
        if (main.find()) program.mainClass = GradleBuildParser.interpolate(main.group(1), variables);
        program.arguments.addAll(values(body, "args", notUnderstood));
        program.vmOptions.addAll(values(body, "jvmArgs", notUnderstood));
        for (String statement : statements(body, "systemProperty")) {
            List<String> pair = literals(statement);
            if (pair.size() == 2) program.vmOptions.add("-D" + pair.get(0) + "=" + pair.get(1));
            else notUnderstood.add("systemProperty");
        }
        for (String statement : statements(body, "environment")) {
            List<String> pair = literals(statement);
            if (pair.size() == 2) program.environment.put(pair.get(0), pair.get(1));
            else notUnderstood.add("environment");
        }
    }

    // ── Statements ──────────────────────────────────────────────────────────

    /** The plain strings given to a property, however it is set. */
    private List<String> values(String body, String property, List<String> notUnderstood) {
        List<String> out = new ArrayList<>();
        for (String statement : statements(body, property)) {
            Matcher split = Pattern.compile("^\\s*\\(?\\s*(" + LITERAL.pattern() + ")\\s*\\.split\\b.*",
                    Pattern.DOTALL).matcher(statement);
            if (split.matches()) {
                String line = literals(split.group(1)).get(0).trim();
                if (!line.isEmpty()) java.util.Collections.addAll(out, line.split("\\s+"));
            } else if (PLAIN.matcher(LITERAL.matcher(statement).replaceAll("")).matches()) {
                out.addAll(literals(statement));
            } else {
                notUnderstood.add(property);
            }
        }
        return out;
    }

    /** What follows a name, up to the end of the statement, each time it is used. */
    private static List<String> statements(String body, String name) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("(?m)(?<![\\w.\"'])(?:set" + Character.toUpperCase(name.charAt(0))
                + name.substring(1) + "|" + name + ")(?=\\s*[=(\\[]|[ \\t]+[\"'\\w])\\s*=?").matcher(body);
        while (m.find()) {
            int depth = 0;
            int at = m.end();
            char quote = 0;
            char last = ',';
            for (; at < body.length(); at++) {
                char c = body.charAt(at);
                if (quote != 0) {
                    if (c == '\\') at++;
                    else if (c == quote) quote = 0;
                    continue;
                }
                if (c == '"' || c == '\'') quote = c;
                if (c == '(' || c == '[' || c == '{') depth++;
                if (c == ')' || c == ']' || c == '}') depth--;
                if (depth < 0 || depth == 0 && (c == ';' || c == '\n' && last != ',')) break;
                if (!Character.isWhitespace(c)) last = c;
            }
            out.add(body.substring(m.end(), Math.min(at, body.length())));
        }
        return out;
    }

    private List<String> literals(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = LITERAL.matcher(text);
        while (m.find()) {
            String raw = m.group(1) != null ? m.group(1) : m.group(2);
            String value = m.group(1) != null ? GradleBuildParser.interpolate(raw, variables) : raw;
            out.add(value.replaceAll("\\\\(.)", "$1"));
        }
        return out;
    }

    /** Tasks are named in quotes, bare, or as {@code tasks.x} and {@code tasks.named("x")}. */
    private List<String> names(String text) {
        List<String> out = new ArrayList<>();
        for (String s : literals(text)) out.add(s.substring(s.lastIndexOf(':') + 1));
        Matcher m = NAME.matcher(LITERAL.matcher(text).replaceAll(""));
        while (m.find()) {
            if (!m.group().matches("tasks|named|getByName|listOf|project|provider")) out.add(m.group());
        }
        return out;
    }
}
