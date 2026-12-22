package com.ccs.javadroid.util.languages;

/**
 * Finds which of a language's operators stands at a position in the text.
 *
 * <p>A lexer asks this for every bracket, dot and comma of a file on every
 * keystroke. Trying each operator in turn was most of what lexing cost, so they
 * are looked up by their first character, which leaves a handful to compare.
 * The text of a token is shared too, not cut out of the source each time.</p>
 */
public final class OperatorTable {

    private static final int ASCII = 128;
    private static final String[] NONE = {};
    private static final String[] SINGLE = new String[ASCII];

    static {
        for (char c = 0; c < ASCII; c++) SINGLE[c] = String.valueOf(c);
    }

    private final String[][] byFirst = new String[ASCII][];

    /** @param longestFirst ASCII operators, a longer one before any it begins with */
    public OperatorTable(String... longestFirst) {
        java.util.Arrays.fill(byFirst, NONE);
        for (String operator : longestFirst) {
            char first = operator.charAt(0);
            String[] known = byFirst[first];
            String[] more = java.util.Arrays.copyOf(known, known.length + 1);
            more[known.length] = operator;
            byFirst[first] = more;
        }
    }

    /** The operator at {@code pos}, reaching no further than {@code limit}; a lone character when none is. */
    public String at(CharSequence text, int pos, int limit) {
        char first = text.charAt(pos);
        if (first >= ASCII) return String.valueOf(first);
        for (String operator : byFirst[first]) {
            if (matches(text, pos, limit, operator)) return operator;
        }
        return SINGLE[first];
    }

    private static boolean matches(CharSequence text, int pos, int limit, String operator) {
        int length = operator.length();
        if (pos + length > limit) return false;
        for (int i = 1; i < length; i++) {
            if (text.charAt(pos + i) != operator.charAt(i)) return false;
        }
        return true;
    }
}
