package com.ccs.javadroid.tools.refactor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds a name in source text without knowing what it refers to.
 *
 * <p>All there is for Kotlin, whose compiler is far too slow to ask. The hits
 * are the same word in code — not in a comment, not in the literal part of a
 * string — and nothing more, so the user is asked about every one of them.</p>
 */
public final class NameSearch {

    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
            "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
            "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public",
            "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false",
            "null", "_"));

    private NameSearch() {}

    /**
     * Whether the language allows this as a name at all.
     *
     * <p>{@code record}, {@code module}, {@code with} and the like are ordinary
     * names almost everywhere; where one is not, the compiler says so.</p>
     */
    public static boolean isIdentifier(String name) {
        if (name == null || name.isEmpty() || RESERVED.contains(name)) return false;
        if (!Character.isJavaIdentifierStart(name.charAt(0))) return false;
        for (int i = 1; i < name.length(); i++) {
            if (!Character.isJavaIdentifierPart(name.charAt(i))) return false;
        }
        return true;
    }

    /** Offsets of the word in the code of the file. */
    public static List<Integer> find(String text, String name, boolean kotlin) {
        List<Integer> out = new ArrayList<>();
        code(text, 0, name, kotlin, false, out);
        return out;
    }

    /** Reads code from {@code i}; inside a template, up to its closing brace. */
    private static int code(String s, int i, String name, boolean kotlin, boolean template,
                            List<Integer> out) {
        int depth = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (s.startsWith("//", i)) {
                int end = s.indexOf('\n', i);
                i = end < 0 ? n : end;
            } else if (s.startsWith("/*", i)) {
                i = comment(s, i, kotlin);
            } else if (s.startsWith("\"\"\"", i)) {
                i = string(s, i + 3, "\"\"\"", name, kotlin, out);
            } else if (c == '"') {
                i = string(s, i + 1, "\"", name, kotlin, out);
            } else if (c == '\'') {
                i++;
                while (i < n && s.charAt(i) != '\'' && s.charAt(i) != '\n') i += s.charAt(i) == '\\' ? 2 : 1;
                i++;
            } else if (Character.isJavaIdentifierStart(c) || Character.isDigit(c)) {
                int start = i;
                while (i < n && Character.isJavaIdentifierPart(s.charAt(i))) i++;
                if (i - start == name.length() && s.startsWith(name, start)) out.add(start);
            } else {
                if (template && c == '{') depth++;
                if (template && c == '}' && depth-- == 0) return i + 1;
                i++;
            }
        }
        return n;
    }

    private static int comment(String s, int i, boolean nested) {
        int depth = 0, n = s.length();
        while (i < n) {
            if (s.startsWith("/*", i) && (nested || depth == 0)) { depth++; i += 2; }
            else if (s.startsWith("*/", i)) { i += 2; if (--depth == 0) return i; }
            else i++;
        }
        return n;
    }

    private static int string(String s, int i, String quote, String name, boolean kotlin,
                              List<Integer> out) {
        int n = s.length();
        boolean raw = quote.length() == 3;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\\' && !(raw && kotlin)) { i += 2; continue; }
            if (s.startsWith(quote, i)) {
                i += quote.length();
                // A raw string may end in quotes of its own.
                while (raw && i < n && s.charAt(i) == '"') i++;
                return i;
            }
            if (c == '\n' && !raw) return i;
            if (kotlin && c == '$' && i + 1 < n) {
                if (s.charAt(i + 1) == '{') { i = code(s, i + 2, name, true, true, out); continue; }
                int start = ++i;
                while (i < n && s.charAt(i) != '$' && Character.isJavaIdentifierPart(s.charAt(i))) i++;
                if (i - start == name.length() && s.startsWith(name, start)) out.add(start);
                continue;
            }
            i++;
        }
        return n;
    }
}
