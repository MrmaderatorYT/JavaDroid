package com.ccs.javadroid.analysis;

import com.ccs.javadroid.R;
import com.ccs.javadroid.completion.Intentions.Intention;
import com.ccs.javadroid.completion.Intentions.Kind;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What can be done at once about the findings on a line: the entries at the top
 * of the Alt+Enter list.
 *
 * <p>The rules are run anew over the text as it is now, so a fix never works
 * from a finding that an edit has already moved or removed. Where the change
 * could alter what the program does, there is none.</p>
 */
public final class ProblemFixes {

    private static final Pattern P_CATCH = Pattern.compile(
            "catch\\s*\\((?:\\s*(\\w+)\\s*:[^)]*|[^)]*?(\\w+)\\s*)\\)\\s*\\{");
    private static final Pattern P_IGNORED_ELSEWHERE = Pattern.compile(
            "\\bignored\\b(?!\\s*(?::[^)]*)?\\)\\s*\\{\\s*\\})");
    private static final Pattern P_NEXT_DECLARATOR = Pattern.compile(",\\s*\\w+\\s*(?:=(?!=)|;|,|\\[)");
    private static final Pattern P_CALL = Pattern.compile("(\\bnew\\s+)?([\\w.]+)\\s*(?:<[^()]*>)?\\s*\\(");
    private static final Pattern P_BOOLEAN = Pattern.compile("([=!])=\\s*(true|false)\\b");
    private static final Pattern P_PROPERTY = Pattern.compile("^\\s*[\\w ]*\\b(?:val|var)\\s+(\\w+)");
    private static final Pattern P_CONTINUES = Pattern.compile("[.?:+*/=&|-]|(?:\\w+\\s+)?[gs]et\\b");
    /** Calls that leave nothing behind but their result. */
    private static final Set<String> PURE = new HashSet<>(Arrays.asList(
            "Pattern.compile", "Arrays.asList", "List.of", "Set.of", "Map.of", "listOf", "setOf", "mapOf",
            "mutableListOf", "mutableSetOf", "mutableMapOf", "arrayOf", "intArrayOf", "emptyList", "emptyMap",
            "emptySet", "arrayListOf", "hashMapOf", "hashSetOf", "Collections.emptyList", "Collections.emptyMap",
            "Collections.emptySet", "Regex"));

    private final JavaText text;
    /** The lines of {@link JavaText#code} put together: an offset in it is an offset in the source. */
    private final String code;
    private final int[] starts;
    private final int line;
    private final List<Intention> out = new ArrayList<>();

    private ProblemFixes(JavaText text, int line) {
        this.text = text;
        this.line = line;
        code = String.join("\n", text.code);
        starts = new int[text.raw.length + 1];
        for (int i = 0; i < text.raw.length; i++) starts[i + 1] = starts[i] + text.raw[i].length() + 1;
    }

    /** The fixes for the line that {@code caret} is on. */
    public static List<Intention> at(File file, String source, int caret) {
        if (!StaticAnalyzer.handles(file)) return new ArrayList<>();
        String[] lines = source.split("\n", -1);
        int line = 0;
        for (int at = source.indexOf('\n'); at >= 0 && at < caret; at = source.indexOf('\n', at + 1)) line++;
        try {
            List<ProblemItem> found = StaticAnalyzer.analyzeSource(null, file, source);
            ProblemFixes fixes = new ProblemFixes(StaticAnalyzer.read(file, source, lines), line);
            Set<Integer> done = new HashSet<>();
            for (ProblemItem p : found) {
                if (p.line == line + 1 && done.add(p.rule)) fixes.fix(p.rule, found);
            }
            return fixes.out;
        } catch (RuntimeException unfinished) {
            return new ArrayList<>();
        }
    }

    private void fix(int rule, List<ProblemItem> all) {
        if (rule == R.string.sa_unused_import || rule == R.string.sa_duplicate_import) imports(all);
        else if (rule == R.string.sa_unused_field) unusedField();
        else if (rule == R.string.sa_kt_unused_property) unusedProperty();
        else if (rule == R.string.sa_kt_never_modified) neverModified();
        else if (rule == R.string.sa_string_equals) stringEquals();
        else if (rule == R.string.sa_bool_true_false) booleanLiteral();
        else if (rule == R.string.sa_empty_catch) emptyCatch();
        else if (rule == R.string.sa_trailing_space) trailingSpace();
    }

    private void replace(Kind kind, String subject, int from, int to, String by) {
        out.add(Intention.change(kind, subject, new int[][]{{from, to}}, by, from + by.length()));
    }

    // ── Whole lines ─────────────────────────────────────────────────────────

    private void imports(List<ProblemItem> all) {
        BitSet every = new BitSet();
        for (ProblemItem p : all) {
            if (p.rule == R.string.sa_unused_import || p.rule == R.string.sa_duplicate_import) every.set(p.line - 1);
        }
        String name = text.code[line].replaceAll("\\bimport\\b|\\bstatic\\b|;|\\bas\\b.*", "").trim();
        BitSet one = new BitSet();
        one.set(line);
        removeLines(Kind.REMOVE_IMPORT, name.substring(name.lastIndexOf('.') + 1), one);
        if (every.cardinality() > 1) {
            removeLines(Kind.REMOVE_UNUSED_IMPORTS, String.valueOf(every.cardinality()), every);
        }
    }

    private void removeLines(Kind kind, String subject, BitSet lines) {
        BitSet gone = (BitSet) lines.clone();
        int count = text.raw.length;
        // A gap that had something in the middle must not become a gap twice as wide.
        for (int i = lines.nextSetBit(0); i >= 0; i = lines.nextSetBit(i + 1)) {
            int before = i - 1;
            while (before >= 0 && gone.get(before)) before--;
            int after = i + 1;
            if (after >= count || gone.get(after) || !text.raw[after].trim().isEmpty()) continue;
            if (before < 0 || text.raw[before].trim().isEmpty() || text.code[before].trim().endsWith("{")) {
                gone.set(after);
            }
        }
        List<int[]> ranges = new ArrayList<>();
        for (int i = gone.nextSetBit(0); i >= 0; ) {
            int end = gone.nextClearBit(i);
            // The last line has no line break of its own; the one before it goes instead.
            boolean last = end >= count;
            ranges.add(new int[]{last && i > 0 ? starts[i] - 1 : starts[i], last ? starts[count] - 1 : starts[end]});
            i = gone.nextSetBit(end);
        }
        int[][] all = ranges.toArray(new int[0][]);
        int caret = all[all.length - 1][0];
        for (int k = 0; k < all.length - 1; k++) caret -= all[k][1] - all[k][0];
        out.add(Intention.change(kind, subject, all, "", caret));
    }

    private void unusedField() {
        int from = starts[line];
        int end = endOfStatement(from);
        if (end < 0) return;
        String declaration = code.substring(from, end);
        Matcher name = Pattern.compile("(\\w+)\\s*[=;]").matcher(declaration);
        if (!name.find() || P_NEXT_DECLARATOR.matcher(declaration).find()) return;
        // Leaving out a call may leave out what it does.
        Matcher call = P_CALL.matcher(declaration.substring(name.end()));
        while (call.find()) {
            if (call.group(1) == null && !PURE.contains(call.group(2))) return;
        }
        int last = line;
        while (starts[last + 1] <= end - 1) last++;
        if (!text.code[last].substring(end - starts[last]).trim().isEmpty()) {
            int indent = from;
            while (code.charAt(indent) == ' ' || code.charAt(indent) == '\t') indent++;
            while (end < code.length() && code.charAt(end) == ' ') end++;
            replace(Kind.REMOVE_FIELD, name.group(1), indent, end, "");
            return;
        }
        BitSet lines = new BitSet();
        lines.set(line, last + 1);
        // Its documentation is about nothing else.
        if (line > 0 && text.raw[line - 1].trim().endsWith("*/")) {
            int first = line - 1;
            while (first > 0 && !text.raw[first].contains("/*")) first--;
            if (text.raw[first].trim().startsWith("/*")) lines.set(first, line);
        }
        removeLines(Kind.REMOVE_FIELD, name.group(1), lines);
    }

    /** Kotlin ends a statement with the line, so only one that plainly fits on it is dealt with. */
    private void unusedProperty() {
        String own = text.code[line];
        Matcher name = P_PROPERTY.matcher(own);
        if (!name.find() || own.indexOf('{') >= 0 || own.indexOf(';') >= 0) return;
        String value = own.substring(name.end()).trim();
        int depth = 0;
        for (int i = 0; i < value.length() && depth >= 0; i++) {
            if ("([".indexOf(value.charAt(i)) >= 0) depth++;
            else if (")]".indexOf(value.charAt(i)) >= 0) depth--;
        }
        // A comma or a bracket too many: a parameter of the constructor.
        if (depth != 0 || value.endsWith(",") || !value.isEmpty() && "=+-*/&|.:?".indexOf(value.charAt(value.length() - 1)) >= 0) {
            return;
        }
        Matcher call = P_CALL.matcher(value);
        while (call.find()) if (!PURE.contains(call.group(2))) return;
        int next = overSpace(starts[line] + own.length());
        // The last parameter has nothing after it either, but the bracket below.
        if (code.startsWith(")", next) || P_CONTINUES.matcher(code).region(next, code.length()).lookingAt()) return;
        BitSet one = new BitSet();
        one.set(line);
        removeLines(Kind.REMOVE_FIELD, name.group(1), one);
    }

    private void neverModified() {
        Matcher m = Pattern.compile("\\bvar\\s+(\\w+)").matcher(text.code[line]);
        if (m.find()) replace(Kind.MAKE_VAL, m.group(1), starts[line] + m.start(), starts[line] + m.start() + 3, "val");
    }

    /** Past the semicolon that ends the statement, or -1. */
    private int endOfStatement(int from) {
        int depth = 0;
        for (int i = from; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '(' || c == '{' || c == '[') depth++;
            else if (c == ')' || c == '}' || c == ']') depth--;
            else if (c == ';' && depth == 0) return i + 1;
            if (depth < 0) return -1;
        }
        return -1;
    }

    // ── Parts of a line ─────────────────────────────────────────────────────

    private void trailingSpace() {
        String raw = text.raw[line];
        int end = raw.length();
        while (end > 0 && (raw.charAt(end - 1) == ' ' || raw.charAt(end - 1) == '\t')) end--;
        // On an empty line it is the indentation of what is about to be written.
        if (end > 0) replace(Kind.TRIM_LINE, "", starts[line] + end, starts[line] + raw.length(), "");
    }

    private void emptyCatch() {
        Matcher m = P_CATCH.matcher(text.code[line]);
        if (!m.find() || P_IGNORED_ELSEWHERE.matcher(code).find()) return;
        int name = m.group(1) != null ? 1 : 2;
        replace(Kind.RENAME_TO_IGNORED, m.group(name), starts[line] + m.start(name), starts[line] + m.end(name),
                "ignored");
    }

    /** {@code x == "a"} becomes {@code "a".equals(x)}, which holds for a null as well. */
    private void stringEquals() {
        for (int op = starts[line]; op < starts[line + 1] - 2; op++) {
            boolean equal = code.startsWith("==", op);
            if (!equal && !code.startsWith("!=", op)) continue;
            int leftEnd = backOverSpace(op);
            int right = overSpace(op + 2);
            int from, to;
            String literal, other;
            if (right < code.length() && code.charAt(right) == '"') {
                from = operandStart(leftEnd);
                to = literalEnd(right);
                if (from < 0 || to < 0) continue;
                literal = text(right, to);
                other = text(from, leftEnd);
            } else if (leftEnd > 0 && code.charAt(leftEnd - 1) == '"') {
                from = code.lastIndexOf('"', leftEnd - 2);
                to = operandEnd(right);
                if (from < starts[line] || to < 0 || from > 0 && code.charAt(from - 1) == '"') continue;
                literal = text(from, leftEnd);
                other = text(right, to);
            } else {
                continue;
            }
            if (!startsExpression(from) || !endsExpression(to)) continue;
            replace(Kind.USE_EQUALS, "", from, to, (equal ? "" : "!") + literal + ".equals(" + other + ")");
            return;
        }
    }

    /** {@code x == true} is {@code x}. */
    private void booleanLiteral() {
        Matcher m = P_BOOLEAN.matcher(code).region(starts[line], starts[line + 1] - 1);
        while (m.find()) {
            int end = backOverSpace(m.start());
            int from = operandStart(end);
            if (from < 0 || !startsExpression(from) || !endsExpression(m.end())) continue;
            boolean same = m.group(1).equals("=") == m.group(2).equals("true");
            replace(Kind.SIMPLIFY_CONDITION, "", from, m.end(), (same ? "" : "!") + text(from, end));
            return;
        }
    }

    /** The source between two offsets, texts included. */
    private String text(int from, int to) {
        int at = line;
        while (at > 0 && starts[at] > from) at--;
        StringBuilder sb = new StringBuilder();
        for (int i = at; i < text.raw.length && starts[i] < to; i++) {
            if (i > at) sb.append('\n');
            sb.append(text.raw[i], Math.max(0, from - starts[i]), Math.min(text.raw[i].length(), to - starts[i]));
        }
        return sb.toString();
    }

    private int overSpace(int i) {
        while (i < code.length() && Character.isWhitespace(code.charAt(i))) i++;
        return i;
    }

    private int backOverSpace(int i) {
        while (i > 0 && Character.isWhitespace(code.charAt(i - 1))) i--;
        return i;
    }

    /** Past the closing quote of a one-line literal, or -1. */
    private int literalEnd(int quote) {
        if (code.startsWith("\"\"\"", quote)) return -1;
        int end = code.indexOf('"', quote + 1);
        return end < 0 || end >= starts[line + 1] ? -1 : end + 1;
    }

    /** Where {@code a.b(c)[d]} that ends before {@code end} begins, or -1 when it is anything more than that. */
    private int operandStart(int end) {
        int i = end;
        while (true) {
            boolean brackets = false;
            while (i > 0 && (code.charAt(i - 1) == ')' || code.charAt(i - 1) == ']')) {
                i = matching(i - 1, -1);
                if (i < 0) return -1;
                brackets = true;
            }
            int name = i;
            while (i > 0 && Character.isJavaIdentifierPart(code.charAt(i - 1))) i--;
            if (i == name) return brackets && startsExpression(i) && code.charAt(i) == '(' ? i : -1;
            if (i == 0 || code.charAt(i - 1) != '.') return i;
            i--;
        }
    }

    private int operandEnd(int start) {
        int i = start;
        while (true) {
            int name = i;
            while (i < code.length() && Character.isJavaIdentifierPart(code.charAt(i))) i++;
            if (i == name || code.substring(name, i).equals("new")) return -1;
            while (i < code.length() && (code.charAt(i) == '(' || code.charAt(i) == '[')) {
                i = matching(i, 1);
                if (i < 0) return -1;
                i++;
            }
            if (i >= code.length() || code.charAt(i) != '.') return i;
            i++;
        }
    }

    /** The bracket that belongs to the one at {@code i}, looking in {@code step}'s direction, or -1. */
    private int matching(int i, int step) {
        int depth = 0;
        for (; i >= 0 && i < code.length(); i += step) {
            char c = code.charAt(i);
            if (c == '(' || c == '[' || c == '{') depth += step;
            else if (c == ')' || c == ']' || c == '}') depth -= step;
            if (depth == 0) return i;
            if (c == ';') return -1;
        }
        return -1;
    }

    /** Nothing before the offset binds to what is there more tightly than a comparison. */
    private boolean startsExpression(int at) {
        int i = backOverSpace(at);
        if (i == 0) return true;
        char c = code.charAt(i - 1);
        if (Character.isJavaIdentifierPart(c)) {
            int from = i;
            while (from > 0 && Character.isJavaIdentifierPart(code.charAt(from - 1))) from--;
            return i < at && code.substring(from, i).matches("return|else|yield|assert|case");
        }
        if (c == '>') return i > 1 && code.charAt(i - 2) == '-';
        if (c == '=') return i < 2 || "=!<>".indexOf(code.charAt(i - 2)) < 0;
        return "(&|?:,{};[".indexOf(c) >= 0;
    }

    private boolean endsExpression(int at) {
        int i = overSpace(at);
        return i >= code.length() || ")&|?:,;}]".indexOf(code.charAt(i)) >= 0;
    }
}
