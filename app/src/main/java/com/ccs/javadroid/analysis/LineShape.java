package com.ccs.javadroid.analysis;

/**
 * Cheap looks at a line that tell whether a rule's pattern can match it at all.
 *
 * <p>On Android starting a regular expression costs far more than looking at a
 * few characters, and the rules start dozens for every line of a file. These
 * may say yes for a line that turns out not to match, never no for one that
 * would.</p>
 */
final class LineShape {

    private LineShape() {}

    /** A name before a parenthesis with something else before it: {@code void run(}, {@code new Foo (}. */
    static boolean mayDeclareMethod(String line) {
        for (int open = line.indexOf('('); open > 0; open = line.indexOf('(', open + 1)) {
            int i = beforeSpaces(line, open);
            int end = i;
            while (i > 0 && isWord(line.charAt(i - 1))) i--;
            if (i == end) continue;
            int gap = beforeSpaces(line, i);
            if (gap < i && gap > 0) return true;
        }
        return false;
    }

    /** Begins like a declaration of a local variable: a primitive, {@code var}, {@code final} or a class. */
    static boolean mayDeclareLocal(String line) {
        if (line.indexOf('=') < 0 && line.indexOf(';') < 0) return false;
        int i = 0;
        while (i < line.length() && isSpace(line.charAt(i))) i++;
        if (i == line.length()) return false;
        char c = line.charAt(i);
        if (c >= 'A' && c <= 'Z') return true;
        switch (c) {
            case 'i': return line.startsWith("int", i);
            case 'b': return line.startsWith("boolean", i) || line.startsWith("byte", i);
            case 'c': return line.startsWith("char", i);
            case 's': return line.startsWith("short", i);
            case 'l': return line.startsWith("long", i);
            case 'd': return line.startsWith("double", i);
            case 'v': return line.startsWith("var", i);
            case 'f': return line.startsWith("final", i) || line.startsWith("float", i);
            default: return false;
        }
    }

    /** Begins with an access keyword, as the fields that are looked for do. */
    static boolean mayDeclareField(String line) {
        int i = 0;
        while (i < line.length() && isSpace(line.charAt(i))) i++;
        return line.startsWith("private", i) || line.startsWith("protected", i) || line.startsWith("public", i);
    }

    static boolean mayDeclareClass(String line) {
        return line.contains("class") || line.contains("interface") || line.contains("enum");
    }

    /** A variable of a single letter right before {@code =} or {@code ;}. */
    static boolean hasOneLetterName(String line) {
        for (int i = 2; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c != '=' && c != ';') continue;
            int end = beforeSpaces(line, i);
            if (end >= 2 && line.charAt(end - 1) >= 'a' && line.charAt(end - 1) <= 'z'
                    && isSpace(line.charAt(end - 2))) {
                return true;
            }
        }
        return false;
    }

    static boolean containsIgnoreCase(String line, String text) {
        for (int i = 0; i + text.length() <= line.length(); i++) {
            if (line.regionMatches(true, i, text, 0, text.length())) return true;
        }
        return false;
    }

    private static int beforeSpaces(String line, int end) {
        while (end > 0 && isSpace(line.charAt(end - 1))) end--;
        return end;
    }

    private static boolean isWord(char c) {
        return Character.isUnicodeIdentifierPart(c);
    }

    private static boolean isSpace(char c) {
        return c <= ' ' || Character.isWhitespace(c) || Character.isSpaceChar(c);
    }
}
