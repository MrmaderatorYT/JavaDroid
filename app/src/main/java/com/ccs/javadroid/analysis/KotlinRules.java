package com.ccs.javadroid.analysis;

import com.ccs.javadroid.R;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rules for Kotlin: those of the Kotlin compiler that need no types, and
 * those for Java that hold in both languages.
 */
final class KotlinRules {

    private static final int MAX_FUNCTION_LENGTH = 50;
    private static final int MAX_PARAMETERS = 5;
    private static final int MAX_NESTING_DEPTH = 4;

    static final Pattern P_CATCH = Pattern.compile("catch\\s*\\(\\s*(\\w+)\\s*:[^)]*\\)\\s*\\{\\s*(\\}?)");
    private static final Pattern P_BROAD_CATCH = Pattern.compile(
            "catch\\s*\\(\\s*\\w+\\s*:\\s*(?:Throwable|Exception)\\s*\\)");
    private static final Pattern P_IMPORT = Pattern.compile(
            "^\\s*import\\s+([\\w.]+(?:\\.\\*)?)(?:\\s+as\\s+(\\w+))?\\s*;?\\s*$");
    private static final Pattern P_PRIVATE_PROPERTY = Pattern.compile(
            "\\bprivate\\s+(?:(?:const|lateinit|final)\\s+)*(?:val|var)\\s+(\\w+)\\b(?!\\s*[.<?])");
    private static final Pattern P_PRIVATE_FUNCTION = Pattern.compile(
            "\\bprivate\\s+(?:(?:inline|suspend|tailrec|final)\\s+)*fun\\s+(?:<[^>]*>\\s*)?(?:[\\w.<>?*, ]+\\.)?(\\w+)\\s*\\(");
    private static final Pattern P_LOCAL = Pattern.compile("^\\s*(?:val|var)\\s+(\\w+)\\s*(?::[^=]+)?=(?!=)");
    private static final Pattern P_VAR = Pattern.compile(
            "^\\s*(?:private\\s+)?var\\s+(\\w+)\\s*(:[^=]+)?=(?!=)");
    private static final Pattern P_FUNCTION = Pattern.compile("\\bfun\\b[^(={]*\\(");
    private static final Pattern P_TYPE = Pattern.compile("\\b(?:class|interface|object)\\b");
    /** Functions that code uses without naming them, and those the platform looks up. */
    private static final Set<String> IMPLICIT = new HashSet<>(Arrays.asList(
            "getValue", "setValue", "provideDelegate", "invoke", "iterator", "next", "hasNext", "contains", "get",
            "set", "plus", "minus", "times", "div", "rem", "rangeTo", "rangeUntil", "unaryMinus", "unaryPlus",
            "not", "inc", "dec", "compareTo", "equals", "plusAssign", "minusAssign", "timesAssign", "divAssign",
            "remAssign", "component1", "component2", "component3", "component4", "component5", "main",
            "writeObject", "readObject", "readResolve", "writeReplace", "readObjectNoData"));

    private final JavaText text;
    private final Findings out;
    /** All of the code, in which a line begins at its place in {@link #starts}. */
    private final String code;
    private final int[] starts;

    private KotlinRules(JavaText text, Findings out) {
        this.text = text;
        this.out = out;
        code = String.join("\n", text.code);
        starts = new int[text.code.length + 1];
        for (int i = 0; i < text.code.length; i++) starts[i + 1] = starts[i] + text.code[i].length() + 1;
    }

    static void analyze(JavaText text, String fileName, Findings out) {
        KotlinRules rules = new KotlinRules(text, out);
        rules.imports();
        for (int i = 0; i < text.code.length; i++) {
            String line = text.code[i];
            StyleRules.layout(text.raw[i], i, out);
            StyleRules.comment(text.raw[i], line.trim(), i, out);
            if (line.trim().isEmpty() || line.trim().startsWith("import")) continue;
            StyleRules.literals(text.raw[i], line.trim(), i, out);
            QualityRules.output(line, i, out);
            SafetyRules.floatEquals(line, i, out);
            SafetyRules.handler(text, line, i, P_CATCH, P_BROAD_CATCH, out);
            if (line.contains("!!")) out.tip(i, R.string.sa_kt_not_null);
            rules.declaration(line, i);
            rules.function(line, i);
        }
        if (fileName.contains("Test")) QualityRules.testWithoutChecks(text, out);
    }

    private void imports() {
        Map<Integer, String> found = new TreeMap<>();
        Map<String, Integer> mentions = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < text.code.length; i++) {
            if (!text.code[i].contains("import")) continue;
            Matcher m = P_IMPORT.matcher(text.code[i]);
            if (!m.find()) continue;
            String path = m.group(1);
            String alias = m.group(2);
            for (String part : path.split("\\.")) mentions.merge(part, 1, Integer::sum);
            if (alias != null) mentions.merge(alias, 1, Integer::sum);
            if (!seen.add(path + " " + alias)) out.warn(i, R.string.sa_duplicate_import, path);
            else if (path.endsWith("*")) out.tip(i, R.string.sa_wildcard_import);
            else found.put(i, alias != null ? alias : path);
        }
        for (Map.Entry<Integer, String> e : found.entrySet()) {
            String simple = e.getValue().substring(e.getValue().lastIndexOf('.') + 1);
            if (IMPLICIT.contains(simple) || text.names.count(simple) > mentions.get(simple)) continue;
            if (!StructureRules.mentionedInComment(text, simple)) {
                out.warn(e.getKey(), R.string.sa_unused_import, e.getValue());
            }
        }
    }

    private void declaration(String line, int i) {
        boolean isPrivate = line.contains("private");
        if (isPrivate) {
            Matcher m = P_PRIVATE_PROPERTY.matcher(line);
            while (m.find()) {
                if (text.names.count(m.group(1)) != 1 || annotated(i, m.start())) continue;
                // A property of a data class is part of what its objects are compared and printed by.
                if (inside(starts[i] + m.start()) == '(' && code.contains("data class")) continue;
                out.warn(i, R.string.sa_kt_unused_property, m.group(1));
            }
            m = P_PRIVATE_FUNCTION.matcher(line);
            if (m.find() && text.names.count(m.group(1)) == 1 && !IMPLICIT.contains(m.group(1))
                    && !annotated(i, m.start())) {
                out.warn(i, R.string.sa_kt_unused_function, m.group(1));
            }
        }
        if (!line.contains("val ") && !line.contains("var ")) return;
        Matcher local = P_LOCAL.matcher(line);
        if (local.find() && text.names.count(local.group(1)) == 1 && !local.group(1).equals("_")
                && inside(starts[i]) == 'f' && !annotated(i, 0)) {
            out.warn(i, R.string.sa_kt_unused_variable, local.group(1));
            return;
        }
        Matcher var = P_VAR.matcher(line);
        if (!var.find() || text.names.count(var.group(1)) == 1) return;
        // `var x = 1` is itself a write, `var x: Int = 1` does not look like one.
        if (text.names.writes(var.group(1)) > (var.group(2) == null ? 1 : 0)) return;
        if (!isPrivate && inside(starts[i]) != 'f' || annotated(i, 0) || hasAccessor(i)) return;
        if (code.contains("::" + var.group(1))) return;
        out.warn(i, R.string.sa_kt_never_modified, var.group(1));
    }

    private boolean annotated(int line, int column) {
        return text.code[line].lastIndexOf('@', column) >= 0 || Preceding.of(text, line).annotated;
    }

    private boolean hasAccessor(int line) {
        int next = line + 1;
        while (next < text.code.length && text.code[next].trim().isEmpty()) next++;
        return next < text.code.length && text.code[next].trim().matches("(?:\\w+\\s+)?[gs]et\\b.*");
    }

    /**
     * What an offset is directly in: {@code '('} for parentheses, {@code 'c'}
     * for the body of a class, {@code 'f'} for that of a function or a lambda,
     * {@code 't'} for nothing at all.
     */
    private char inside(int offset) {
        for (int i = offset - 1; i >= 0; i--) {
            char c = code.charAt(i);
            if (c == ')' || c == '}' || c == ']') i = opening(i);
            else if (c == '(' || c == '[') return '(';
            else if (c == '{') return P_TYPE.matcher(header(i)).find() ? 'c' : 'f';
        }
        return 't';
    }

    /** Index of the bracket that the one at {@code i} closes, or 0. */
    private int opening(int i) {
        int depth = 0;
        for (; i > 0; i--) {
            char c = code.charAt(i);
            if (c == ')' || c == '}' || c == ']') depth++;
            else if ((c == '(' || c == '{' || c == '[') && --depth == 0) return i;
        }
        return 0;
    }

    /** What stands before a brace, what is in parentheses left out. */
    private String header(int brace) {
        StringBuilder sb = new StringBuilder();
        for (int i = brace - 1; i >= 0; i--) {
            char c = code.charAt(i);
            if (c == ')') i = opening(i);
            else if (c == '{' || c == '}' || c == ';') break;
            else sb.append(c);
        }
        return sb.reverse().toString();
    }

    private void function(String line, int i) {
        if (!line.contains("fun")) return;
        Matcher m = P_FUNCTION.matcher(line);
        if (!m.find()) return;
        int open = starts[i] + m.end() - 1;
        int close = open;
        int depth = 0;
        int generics = 0;
        int parameters = 0;
        boolean some = false;
        for (; close < code.length(); close++) {
            char c = code.charAt(close);
            if (c == '(' || c == '{' || c == '[') depth++;
            else if (c == ')' || c == '}' || c == ']') depth--;
            else if (c == '<') generics++;
            else if (c == '>' && code.charAt(close - 1) != '-') generics--;
            else if (c == ',' && depth == 1 && generics == 0) some = false;
            else if (c > ' ' && !some) {
                some = true;
                parameters++;
            }
            if (depth == 0) break;
        }
        if (parameters > MAX_PARAMETERS) out.tip(i, R.string.sa_many_params, parameters);
        int brace = close;
        while (brace < code.length() && "{=\n".indexOf(code.charAt(brace)) < 0) brace++;
        if (brace >= code.length() || code.charAt(brace) != '{') return;
        int first = i;
        while (starts[first + 1] <= brace) first++;
        int end = text.blockEnd(first);
        if (end < 0) return;
        int length = 0;
        for (int k = i; k <= end; k++) if (!text.code[k].trim().isEmpty()) length++;
        if (length > MAX_FUNCTION_LENGTH) out.tip(i, R.string.sa_long_method, length);
        int nesting = text.nesting(first, end);
        if (nesting > MAX_NESTING_DEPTH) out.tip(i, R.string.sa_deep_nesting, nesting);
    }
}
