package com.ccs.javadroid.analysis;

import com.ccs.javadroid.completion.KotlinCode;

/**
 * A Java or Kotlin file as the rules read it: every line as written, and the same line
 * with only its code left.
 *
 * <p>In {@link #code} comments and the insides of string and character literals
 * are spaces, and every other character stays in its column. A rule that looks
 * there cannot take a word in a sentence, or a brace in a string, for code.</p>
 */
final class JavaText {

    private static final int CODE = 0;
    private static final int BLOCK_COMMENT = 1;
    private static final int TEXT_BLOCK = 2;

    /** The lines as they are in the file. */
    final String[] raw;
    /** The lines without comments and texts. */
    final String[] code;
    NameUses names;

    /** By how much a line changes the depth of braces. */
    private final int[] change;
    /** The deepest a line gets, counted from its start; {@link #NO_BRACE} when it opens none. */
    private final int[] peak;
    private static final int NO_BRACE = Integer.MIN_VALUE;

    JavaText(String[] lines) {
        this(lines, new String[lines.length]);
        int state = CODE;
        for (int i = 0; i < lines.length; i++) state = strip(i, state);
        measure();
    }

    private JavaText(String[] lines, String[] code) {
        raw = lines;
        this.code = code;
        change = new int[lines.length];
        peak = new int[lines.length];
    }

    /** The same for Kotlin, where comments nest and a text can have code in it. */
    static JavaText ofKotlin(String[] lines, String source) {
        JavaText text = new JavaText(lines, KotlinCode.of(source).split("\n", -1));
        text.measure();
        return text;
    }

    private void measure() {
        names = new NameUses(code);
        for (int i = 0; i < code.length; i++) measure(i);
    }

    /** Fills in the code of a line; returns what the next one starts inside of. */
    private int strip(int index, int state) {
        String line = raw[index];
        int n = line.length();
        if (state == CODE && line.indexOf('"') < 0 && line.indexOf('\'') < 0 && line.indexOf('/') < 0) {
            code[index] = line;
            return CODE;
        }
        char[] out = line.toCharArray();
        int i = 0;
        while (i < n) {
            char c = out[i];
            if (state == BLOCK_COMMENT) {
                boolean end = line.startsWith("*/", i);
                i = blank(out, i, i + (end ? 2 : 1));
                if (end) state = CODE;
            } else if (state == TEXT_BLOCK) {
                if (line.startsWith("\"\"\"", i)) {
                    i += 3;
                    state = CODE;
                } else {
                    i = blank(out, i, Math.min(n, i + (c == '\\' ? 2 : 1)));
                }
            } else if (line.startsWith("//", i)) {
                i = blank(out, i, n);
            } else if (line.startsWith("/*", i)) {
                i = blank(out, i, i + 2);
                state = BLOCK_COMMENT;
            } else if (line.startsWith("\"\"\"", i)) {
                i += 3;
                state = TEXT_BLOCK;
            } else if (c == '"' || c == '\'') {
                int end = i + 1;
                while (end < n && line.charAt(end) != c) end += line.charAt(end) == '\\' ? 2 : 1;
                end = Math.min(end, n);
                blank(out, i + 1, end);
                i = end + 1;
            } else {
                i++;
            }
        }
        code[index] = new String(out);
        return state;
    }

    private static int blank(char[] out, int from, int to) {
        for (int i = from; i < to; i++) out[i] = ' ';
        return to;
    }

    private void measure(int index) {
        String line = code[index];
        int depth = 0;
        int highest = NO_BRACE;
        for (int k = 0; k < line.length(); k++) {
            char c = line.charAt(k);
            if (c == '{') highest = Math.max(highest, ++depth);
            else if (c == '}') depth--;
        }
        change[index] = depth;
        peak[index] = highest;
    }

    /** The line on which the first block opened at or after {@code start} closes, or -1. */
    int blockEnd(int start) {
        int depth = 0;
        boolean opened = false;
        for (int i = start; i < code.length; i++) {
            depth += change[i];
            opened |= peak[i] != NO_BRACE;
            if (opened && depth <= 0) return i;
        }
        return -1;
    }

    /** How deep the braces get between two lines. */
    int nesting(int first, int last) {
        int depth = 0;
        int max = 0;
        for (int i = first; i <= last; i++) {
            if (peak[i] != NO_BRACE) max = Math.max(max, depth + peak[i]);
            depth += change[i];
        }
        return max;
    }

    /** The code of the statement that line belongs to, from its beginning to the end of the line. */
    String statementUpTo(int index) {
        int from = index;
        while (from > 0 && index - from < 10) {
            String before = code[from - 1].trim();
            // The semicolon between two resources of one try does not end it.
            boolean resources = before.endsWith(";") && opensTry(from - 1);
            if (!resources && (before.isEmpty() || before.endsWith(";") || before.endsWith("{")
                    || before.endsWith("}") || before.startsWith("@"))) break;
            from--;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = from; i <= index; i++) sb.append(code[i].trim()).append(' ');
        return sb.toString();
    }

    /** Whether the parentheses of a try are still open at the end of the line. */
    private boolean opensTry(int index) {
        int closed = 0;
        for (int i = index; i >= 0 && index - i < 10; i--) {
            String line = code[i];
            for (int k = line.length() - 1; k >= 0; k--) {
                char c = line.charAt(k);
                if (c == '{' || c == '}') return false;
                if (c == ')') closed++;
                else if (c == '(' && --closed < 0) return line.substring(0, k).trim().endsWith("try");
            }
        }
        return false;
    }
}
