package com.ccs.javadroid.analysis;

import com.ccs.javadroid.R;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Imports, methods, classes and fields. */
final class StructureRules {

    private static final int MAX_METHOD_LENGTH = 50;
    private static final int MAX_CLASS_LENGTH = 500;
    private static final int MAX_PARAMETERS = 5;
    private static final int MAX_CYCLOMATIC = 10;
    private static final int MAX_NESTING_DEPTH = 4;
    private static final int MAX_FIELDS = 15;
    /** How long a method called from one place only may be to belong there instead. */
    private static final int MAX_INLINE_LENGTH = 3;

    private static final Pattern P_IMPORT = Pattern.compile("^\\s*import\\s+(static\\s+)?([\\w.*]+)\\s*;");
    private static final Pattern P_CLASS_DECL = Pattern.compile("\\b(?:class|interface|enum)\\s+\\w+");
    private static final Pattern P_PRIVATE_FIELD = Pattern.compile(
            "^\\s*private\\s+(?:(?:static|final|volatile|transient)\\s+)*"
            + "[\\w.]+(?:" + MethodLine.GENERIC + ")?(?:\\[\\])*\\s+(\\w+)\\s*[=;]");
    private static final Pattern P_LOCAL_VAR = Pattern.compile(
            "^\\s*(?:final\\s+)?(?:[A-Z][\\w<>\\[\\],]*|int|boolean|byte|char|short|long|float|double|var)\\s+(\\w+)\\s*[=;]");
    private static final Pattern P_RETURN_STMT = Pattern.compile("\\breturn\\b");

    /** What adds a path through a method. */
    private static final String[] BRANCH_WORDS = {"if", "case", "for", "while", "catch"};
    private static final String[] BRANCH_OPERATORS = {"&&", "||", "?"};
    private static final Pattern[] P_BRANCH_WORDS = new Pattern[BRANCH_WORDS.length];

    static {
        for (int i = 0; i < BRANCH_WORDS.length; i++) {
            P_BRANCH_WORDS[i] = Pattern.compile("\\b" + BRANCH_WORDS[i] + "\\b");
        }
    }

    private StructureRules() {}

    static void analyze(JavaText text, Findings out) {
        imports(text, out);
        methods(text, out);
        firstClass(text, out);
        unusedFields(text, out);
    }

    // ── Imports ─────────────────────────────────────────────────────────────

    private static void imports(JavaText text, Findings out) {
        Map<Integer, String> found = new TreeMap<>();
        Map<String, Integer> mentions = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < text.code.length; i++) {
            if (!text.code[i].contains("import")) continue;
            Matcher m = P_IMPORT.matcher(text.code[i]);
            if (!m.find()) continue;
            String name = m.group(2);
            for (String part : name.split("\\.")) mentions.merge(part, 1, Integer::sum);
            if (!seen.add((m.group(1) == null ? "" : "static ") + name)) {
                out.warn(i, R.string.sa_duplicate_import, name);
            } else if (!name.endsWith("*")) {
                found.put(i, name);
            }
        }
        for (Map.Entry<Integer, String> e : found.entrySet()) {
            String simple = e.getValue().substring(e.getValue().lastIndexOf('.') + 1);
            if (text.names.count(simple) > mentions.get(simple)) continue;
            if (!mentionedInComment(text, simple)) out.warn(e.getKey(), R.string.sa_unused_import, e.getValue());
        }
    }

    /** A {@code {@link Name}} needs the import as much as code does. */
    static boolean mentionedInComment(JavaText text, String name) {
        Pattern word = null;
        for (int i = 0; i < text.raw.length; i++) {
            String line = text.raw[i];
            if (!line.contains(name) || text.code[i].contains(name)) continue;
            // Otherwise it is in a text, which needs no import.
            if (line.indexOf('*') < 0 && !line.contains("//") && line.indexOf('"') >= 0) continue;
            if (word == null) word = Pattern.compile("\\b" + Pattern.quote(name) + "\\b");
            if (word.matcher(line).find()) return true;
        }
        return false;
    }

    // ── Methods ─────────────────────────────────────────────────────────────

    private static void methods(JavaText text, Findings out) {
        LineTotals totals = null;
        for (int i = 0; i < text.code.length; i++) {
            MethodLine method = MethodLine.of(text.code[i]);
            if (method == null) continue;
            if (totals == null) totals = new LineTotals(text);
            Preceding above = Preceding.of(text, i);

            int parameters = parameters(text.code[i]);
            if (parameters > MAX_PARAMETERS) out.tip(i, R.string.sa_many_params, parameters);
            if (!method.constructor && Character.isUpperCase(method.name.charAt(0))) {
                out.tip(i, R.string.sa_method_name_uppercase, method.name);
            }
            if (method.is("public") && !above.documented && !above.overrides) {
                out.tip(i, R.string.sa_missing_javadoc_method);
            }

            int open = bodyLine(text, i);
            int end = open < 0 ? -1 : text.blockEnd(open);
            // Declared without a body, or still being written.
            if (end < 0) continue;

            int length = LineTotals.between(totals.code, i, end);
            if (length > MAX_METHOD_LENGTH) out.tip(i, R.string.sa_long_method, length);
            int complexity = 1 + LineTotals.between(totals.branches, i, end);
            if (complexity > MAX_CYCLOMATIC) out.tip(i, R.string.sa_high_complexity, complexity);
            int nesting = text.nesting(open, end);
            if (nesting > MAX_NESTING_DEPTH) out.tip(i, R.string.sa_deep_nesting, nesting);
            int returns = LineTotals.between(totals.returns, i, end);
            if (returns > 3) out.tip(i, R.string.sa_many_returns, returns);
            int locals = LineTotals.between(totals.locals, i, end);
            if (locals > 10) out.tip(i, R.string.sa_many_local_vars, locals);

            if (method.constructor) continue;
            if (isEmpty(text, open)) {
                if (!above.overrides) out.tip(i, R.string.sa_empty_method);
            } else if (method.is("private") && !above.annotated && text.names.count(method.name) == 2
                    && length <= MAX_INLINE_LENGTH + 2) {
                // Its own name and one more: exactly one use.
                out.tip(i, R.string.sa_inline_method, method.name);
            }
        }
    }

    /** The line with the brace that opens the body; -1 when a semicolon comes first. */
    private static int bodyLine(JavaText text, int start) {
        for (int i = start; i < text.code.length && i < start + 20; i++) {
            String line = text.code[i];
            int from = i == start ? Math.max(0, line.lastIndexOf(')')) : 0;
            int brace = line.indexOf('{', i == start ? line.indexOf('(') : 0);
            int semicolon = line.indexOf(';', from);
            if (brace >= 0) return i;
            if (semicolon >= 0) return -1;
        }
        return -1;
    }

    /** Nothing in the body, not even a comment that says why. */
    private static boolean isEmpty(JavaText text, int open) {
        int at = text.code[open].indexOf('{', Math.max(0, text.code[open].indexOf('('))) + 1;
        for (int i = open; i < text.raw.length; i++, at = 0) {
            String rest = text.raw[i].substring(at).trim();
            if (!rest.isEmpty()) return rest.startsWith("}");
        }
        return false;
    }

    private static int parameters(String line) {
        int open = line.indexOf('(');
        int count = 0;
        int generics = 0;
        int parentheses = 0;
        for (int i = open + 1; i < line.length(); i++) {
            char c = line.charAt(i);
            if (count == 0 && !Character.isWhitespace(c) && c != ')') count = 1;
            if (c == '<') generics++;
            else if (c == '>') generics--;
            else if (c == '(') parentheses++;
            else if (c == ')' && parentheses-- == 0) return count;
            else if (c == ',' && generics == 0 && parentheses == 0) count++;
        }
        return count;
    }

    // ── Classes and fields ──────────────────────────────────────────────────

    private static void firstClass(JavaText text, Findings out) {
        int start = 0;
        while (start < text.code.length && !(LineShape.mayDeclareClass(text.code[start])
                && P_CLASS_DECL.matcher(text.code[start]).find())) start++;
        int end = start < text.code.length ? text.blockEnd(start) : -1;
        if (end < 0) return;

        int fields = 0;
        boolean serialVersion = false;
        for (int i = start; i <= end; i++) {
            String l = text.code[i].trim();
            serialVersion |= l.contains("serialVersionUID");
            if (l.indexOf(';') >= 0 && l.indexOf('(') < 0 && LineShape.mayDeclareField(l)) fields++;
        }
        int length = end - start + 1;
        if (length > MAX_CLASS_LENGTH) out.tip(start, R.string.sa_class_too_long, length);
        if (fields > MAX_FIELDS) out.tip(start, R.string.sa_too_many_fields, fields);
        if (length > 300 && fields > 10) out.tip(start, R.string.sa_god_class);
        String declaration = text.code[start];
        if (declaration.contains("implements") && declaration.contains("Serializable") && !serialVersion) {
            out.tip(start, R.string.sa_serial_version_uid);
        }
    }

    /** Only private ones: whoever uses another may be in a different file. */
    private static void unusedFields(JavaText text, Findings out) {
        for (int i = 0; i < text.code.length; i++) {
            if (!text.code[i].contains("private")) continue;
            Matcher m = P_PRIVATE_FIELD.matcher(text.code[i]);
            if (m.find() && text.names.count(m.group(1)) == 1 && !m.group(1).equals("serialVersionUID")
                    && !Preceding.of(text, i).annotated) {
                out.warn(i, R.string.sa_unused_field, m.group(1));
            }
        }
    }

    /**
     * What the rules count in methods, summed up line by line once.
     *
     * <p>Methods of nested classes sit inside one another's ranges, so counting
     * afresh for each of them would read the same lines many times over.</p>
     */
    private static final class LineTotals {
        /** Totals of the lines before each index: code, branches, returns, local variables. */
        final int[] code;
        final int[] branches;
        final int[] returns;
        final int[] locals;

        LineTotals(JavaText text) {
            int n = text.code.length;
            code = new int[n + 1];
            branches = new int[n + 1];
            returns = new int[n + 1];
            locals = new int[n + 1];
            for (int i = 0; i < n; i++) {
                String line = text.code[i];
                code[i + 1] = code[i] + (line.trim().isEmpty() ? 0 : 1);
                branches[i + 1] = branches[i] + branchesOf(line);
                returns[i + 1] = returns[i]
                        + (line.contains("return") && P_RETURN_STMT.matcher(line).find() ? 1 : 0);
                locals[i + 1] = locals[i]
                        + (LineShape.mayDeclareLocal(line) && P_LOCAL_VAR.matcher(line).find() ? 1 : 0);
            }
        }

        static int between(int[] totals, int first, int last) {
            return totals[last + 1] - totals[first];
        }
    }

    private static int branchesOf(String line) {
        int count = 0;
        for (int k = 0; k < BRANCH_WORDS.length; k++) {
            if (!line.contains(BRANCH_WORDS[k])) continue;
            Matcher m = P_BRANCH_WORDS[k].matcher(line);
            while (m.find()) count++;
        }
        for (String operator : BRANCH_OPERATORS) {
            for (int at = line.indexOf(operator); at >= 0; at = line.indexOf(operator, at + operator.length())) {
                // `List<?>` chooses nothing.
                if (!operator.equals("?") || at == 0 || line.charAt(at - 1) != '<') count++;
            }
        }
        return count;
    }
}
