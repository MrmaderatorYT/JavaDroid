package com.ccs.javadroid.util.languages;

import com.ccs.javadroid.util.SyntaxSlot;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * What a word means, judged by its neighbours, for the languages that have a
 * scanner and no parser.
 *
 * <p>Java is parsed, so there a name is looked up. Here the shape has to do:
 * a capital letter is a type, a parenthesis after the name is a call unless
 * {@code def} or {@code fun} stands before it, and a name after a dot is a
 * property.</p>
 */
public final class WordRoles {

    /** The next name is a function being declared. */
    private static final Set<String> FUNCTION_WORDS = new HashSet<>(Arrays.asList("def", "fun"));
    /** A word that may stand before a call without declaring it. */
    private static final Set<String> BEFORE_CALL = new HashSet<>(Arrays.asList(
            "return", "new", "else", "throw", "case", "in", "is", "as", "do", "yield", "and", "or",
            "not", "assert", "co_return", "co_await", "co_yield", "delete", "sizeof", "match",
            "then", "if", "while", "until", "to", "by"));

    private WordRoles() {}

    /**
     * @param typedDeclarations whether {@code Type name(} declares a function,
     *                          as it does in C, C++ and Groovy
     * @return the slot, or null for an ordinary word
     */
    public static SyntaxSlot of(CharSequence text, int start, int end, boolean typedDeclarations) {
        int before = skipBack(text, start);
        boolean afterDot = before >= 0 && text.charAt(before) == '.'
                && !(before > 0 && text.charAt(before - 1) == '.');
        boolean called = nextIs(text, end, '(');

        String previous = afterDot ? "" : wordEndingAt(text, before);
        if (FUNCTION_WORDS.contains(previous) || declaredWithReceiver(text, start, afterDot)) {
            // Groovy's "def x = 1" is a variable; Scala's "def size = 1" is not.
            if (called || !typedDeclarations) return SyntaxSlot.METHOD_DECLARATION;
            return null;
        }
        if (called) {
            if (typedDeclarations && !previous.isEmpty() && !BEFORE_CALL.contains(previous)
                    && !Character.isDigit(previous.charAt(0)) && !afterDot) {
                return SyntaxSlot.METHOD_DECLARATION;
            }
            return Character.isUpperCase(text.charAt(start)) ? SyntaxSlot.CLASS : SyntaxSlot.METHOD_CALL;
        }
        if (Character.isUpperCase(text.charAt(start))) {
            return afterDot && end - start > 1 && isConstant(text, start, end)
                    ? SyntaxSlot.STATIC_FIELD : SyntaxSlot.CLASS;
        }
        if (!afterDot) return null;
        String owner = wordEndingAt(text, before - 1);
        return !owner.isEmpty() && Character.isUpperCase(owner.charAt(0)) && !isConstant(owner, 0, owner.length())
                ? SyntaxSlot.STATIC_FIELD : SyntaxSlot.FIELD;
    }

    /**
     * The same for a Lisp, where the first word of a list is what is called and
     * the word after {@code defn} is what is defined.
     */
    static SyntaxSlot inLisp(CharSequence text, int start) {
        int before = skipBack(text, start);
        if (before < 0) return null;
        if (text.charAt(before) == '(') return SyntaxSlot.METHOD_CALL;
        int from = before;
        while (from >= 0 && !Character.isWhitespace(text.charAt(from)) && text.charAt(from) != '(') from--;
        if (from < 0 || text.charAt(from) != '(') return null;
        return text.subSequence(from + 1, before + 1).toString().startsWith("def")
                ? SyntaxSlot.METHOD_DECLARATION : null;
    }

    /** The {@code trim} of {@code fun String.trim()}: a dot stands before it, and it is a declaration. */
    private static boolean declaredWithReceiver(CharSequence text, int start, boolean afterDot) {
        if (!afterDot) return false;
        int i = start - 1;
        while (i >= 0) {
            char c = text.charAt(i);
            if (!Character.isJavaIdentifierPart(c) && c != '.' && c != '<' && c != '>' && c != '?'
                    && c != ',') break;
            i--;
        }
        return i >= 0 && Character.isWhitespace(text.charAt(i))
                && "fun".equals(wordEndingAt(text, skipBack(text, i + 1)));
    }

    private static boolean isConstant(CharSequence text, int start, int end) {
        for (int i = start; i < end; i++) {
            if (Character.isLowerCase(text.charAt(i))) return false;
        }
        return true;
    }

    private static int skipBack(CharSequence text, int from) {
        int i = from - 1;
        while (i >= 0 && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) i--;
        return i;
    }

    private static boolean nextIs(CharSequence text, int from, char wanted) {
        int i = from;
        while (i < text.length() && text.charAt(i) == ' ') i++;
        return i < text.length() && text.charAt(i) == wanted;
    }

    private static String wordEndingAt(CharSequence text, int last) {
        int from = last;
        while (from >= 0 && Character.isJavaIdentifierPart(text.charAt(from))) from--;
        return last < 0 ? "" : text.subSequence(from + 1, last + 1).toString();
    }
}
