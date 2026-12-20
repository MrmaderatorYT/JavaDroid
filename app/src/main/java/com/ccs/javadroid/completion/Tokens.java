package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import com.ccs.javadroid.util.languages.ast.JavaLexer;
import com.ccs.javadroid.util.languages.ast.JavaToken;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Reading small shapes out of a token list: a type, a balanced bracket run.
 *
 * <p>Both the declaration parser and the caret-context analysis need the same
 * few questions answered, and both run on code that is half typed. Every
 * method here therefore answers "not that" with a sentinel rather than an
 * exception, and never reads past the end of the list.</p>
 */
final class Tokens {

    private Tokens() {}

    /** Code tokens only: comments dropped, the trailing EOF kept as a sentinel. */
    @NonNull
    static List<JavaToken> code(@NonNull CharSequence source) {
        List<JavaToken> all = new JavaLexer(source).tokenize();
        List<JavaToken> out = new ArrayList<>(all.size());
        for (JavaToken t : all) {
            if (t.kind == JavaToken.Kind.LINE_COMMENT || t.kind == JavaToken.Kind.BLOCK_COMMENT
                    || t.kind == JavaToken.Kind.JAVADOC) {
                continue;
            }
            out.add(t);
        }
        return out;
    }

    static JavaToken at(List<JavaToken> t, int i) {
        if (i < 0) return t.get(t.size() - 1);          // EOF: matches nothing
        return t.get(Math.min(i, t.size() - 1));
    }

    static boolean is(List<JavaToken> t, int i, String symbol) {
        if (i < 0 || i >= t.size()) return false;
        JavaToken tok = t.get(i);
        return tok.kind == JavaToken.Kind.OPERATOR && tok.text.equals(symbol);
    }

    static boolean isKeyword(List<JavaToken> t, int i, String keyword) {
        if (i < 0 || i >= t.size()) return false;
        JavaToken tok = t.get(i);
        return tok.kind == JavaToken.Kind.KEYWORD && tok.text.equals(keyword);
    }

    static boolean isIdent(List<JavaToken> t, int i) {
        return i >= 0 && i < t.size() && t.get(i).kind == JavaToken.Kind.IDENTIFIER;
    }

    static boolean isIdent(List<JavaToken> t, int i, String text) {
        return isIdent(t, i) && t.get(i).text.equals(text);
    }

    static boolean isPrimitive(List<JavaToken> t, int i) {
        if (i < 0 || i >= t.size()) return false;
        JavaToken tok = t.get(i);
        return tok.kind == JavaToken.Kind.KEYWORD && Types.isPrimitive(tok.text);
    }

    /** {@code class}, {@code interface}, {@code enum}, {@code record Name(…} or {@code @interface}. */
    static boolean startsTypeDeclaration(List<JavaToken> t, int i) {
        if (i < 0 || i >= t.size()) return false;
        JavaToken tok = t.get(i);
        if (tok.kind == JavaToken.Kind.KEYWORD) {
            // Foo.class is a literal, not a declaration. But a dot can also be
            // the end of an import still being typed on the line above, and
            // then a name follows the keyword, which a literal never has.
            if (tok.text.equals("class")) return !is(t, i - 1, ".") || isIdent(t, i + 1);
            return tok.text.equals("interface") || tok.text.equals("enum");
        }
        if (tok.kind == JavaToken.Kind.AT) return isKeyword(t, i + 1, "interface");
        // "record" is an ordinary identifier unless it is followed by a name
        // and a header, which is what makes it a declaration.
        return isIdent(t, i, "record") && isIdent(t, i + 1)
                && (is(t, i + 2, "(") || is(t, i + 2, "<"));
    }

    /** The {@link Modifier} bit for a modifier keyword, or 0. */
    static int modifierBit(JavaToken tok) {
        if (tok.kind != JavaToken.Kind.KEYWORD) return 0;
        switch (tok.text) {
            case "public": return Modifier.PUBLIC;
            case "protected": return Modifier.PROTECTED;
            case "private": return Modifier.PRIVATE;
            case "static": return Modifier.STATIC;
            case "final": return Modifier.FINAL;
            case "abstract": return Modifier.ABSTRACT;
            case "native": return Modifier.NATIVE;
            case "synchronized": return Modifier.SYNCHRONIZED;
            case "transient": return Modifier.TRANSIENT;
            case "volatile": return Modifier.VOLATILE;
            case "strictfp": return Modifier.STRICT;
            default: return 0;
        }
    }

    /** Index just past the bracket that closes the one at {@code open}, or the list end. */
    static int skipBalanced(List<JavaToken> t, int open) {
        int depth = 0;
        for (int i = open; i < t.size(); i++) {
            JavaToken tok = t.get(i);
            if (tok.kind != JavaToken.Kind.OPERATOR) continue;
            switch (tok.text) {
                case "(": case "[": case "{": depth++; break;
                case ")": case "]": case "}":
                    if (--depth <= 0) return i + 1;
                    break;
                default: break;
            }
        }
        return t.size() - 1;
    }

    /**
     * Index just past the {@code >} closing the {@code <} at {@code lt}, or -1
     * when what follows is not a type-argument list.
     *
     * <p>{@code a < b} and {@code List<String>} begin the same way. They are
     * told apart by what is inside: a type-argument list holds only names,
     * commas, wildcards and bounds, so the first token of any other sort means
     * this was a comparison.</p>
     */
    static int skipTypeArguments(List<JavaToken> t, int lt) {
        int depth = 0;
        for (int i = lt; i < t.size(); i++) {
            JavaToken tok = t.get(i);
            switch (tok.kind) {
                case IDENTIFIER:
                case AT:
                    continue;
                case KEYWORD:
                    if (Types.isPrimitive(tok.text) || tok.text.equals("extends")
                            || tok.text.equals("super")) {
                        continue;
                    }
                    return -1;
                case OPERATOR:
                    switch (tok.text) {
                        case "<": depth++; continue;
                        case ">": depth -= 1; break;
                        case ">>": depth -= 2; break;
                        case ">>>": depth -= 3; break;
                        case ",": case ".": case "?": case "&": case "[": case "]":
                            continue;
                        default: return -1;
                    }
                    // More closers than openers: this ">" ends a list that was
                    // opened before the one being read.
                    if (depth < 0) return -1;
                    if (depth == 0) return i + 1;
                    continue;
                default:
                    return -1;
            }
        }
        return -1;
    }

    /**
     * Index just past a type that starts at {@code from}, or -1.
     *
     * <p>Accepts a primitive or a possibly qualified, possibly generic name,
     * followed by any number of {@code []} and an optional {@code ...}.</p>
     */
    static int readType(List<JavaToken> t, int from) {
        int i = skipAnnotations(t, from);
        if (isPrimitive(t, i)) {
            i++;
        } else if (isIdent(t, i)) {
            i++;
            while (true) {
                if (is(t, i, "<")) {
                    int end = skipTypeArguments(t, i);
                    if (end < 0) return -1;
                    i = end;
                }
                if (is(t, i, ".") && isIdent(t, i + 1)) {
                    i += 2;
                    continue;
                }
                break;
            }
        } else {
            return -1;
        }
        while (is(t, i, "[") && is(t, i + 1, "]")) i += 2;
        if (is(t, i, "...")) i++;
        return i;
    }

    /** Index of the first token at or after {@code from} that is not part of an annotation. */
    static int skipAnnotations(List<JavaToken> t, int from) {
        int i = from;
        while (i < t.size() && t.get(i).kind == JavaToken.Kind.AT && isIdent(t, i + 1)) {
            i += 2;
            while (is(t, i, ".") && isIdent(t, i + 1)) i += 2;
            if (is(t, i, "(")) i = skipBalanced(t, i);
        }
        return i;
    }

    /** The tokens of a type joined back into the text it was written as. */
    @NonNull
    static String typeText(List<JavaToken> t, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to && i < t.size(); i++) {
            JavaToken tok = t.get(i);
            if (tok.kind == JavaToken.Kind.AT) {
                // A type-use annotation says nothing about which members exist.
                int end = skipAnnotations(t, i);
                if (end > i) { i = end - 1; continue; }
            }
            if (tok.kind == JavaToken.Kind.KEYWORD
                    && (tok.text.equals("extends") || tok.text.equals("super"))) {
                sb.append(' ').append(tok.text).append(' ');
            } else if (tok.text.equals(",")) {
                sb.append(", ");
            } else if (tok.text.equals("&")) {
                sb.append(" & ");
            } else if (tok.text.equals("...")) {
                sb.append("[]");
            } else {
                sb.append(tok.text);
            }
        }
        return sb.toString();
    }

    // ── Reading backwards from the caret ────────────────────────────────────

    /** Index of the bracket that opens the one closing at {@code close}, or -1. */
    static int matchBackward(List<JavaToken> t, int close) {
        int depth = 0;
        for (int i = close; i >= 0; i--) {
            JavaToken tok = t.get(i);
            if (tok.kind != JavaToken.Kind.OPERATOR) continue;
            switch (tok.text) {
                case ")": case "]": case "}": depth++; break;
                case "(": case "[": case "{":
                    if (--depth == 0) return i;
                    if (depth < 0) return -1;
                    break;
                default: break;
            }
        }
        return -1;
    }

    /** Index of the {@code <} matching the {@code >} at {@code gt}, or -1 if these are not type arguments. */
    static int matchAngleBackward(List<JavaToken> t, int gt) {
        int depth = 0;
        for (int i = gt; i >= 0; i--) {
            JavaToken tok = t.get(i);
            switch (tok.kind) {
                case IDENTIFIER:
                    continue;
                case KEYWORD:
                    if (Types.isPrimitive(tok.text) || tok.text.equals("extends")
                            || tok.text.equals("super")) {
                        continue;
                    }
                    return -1;
                case OPERATOR:
                    switch (tok.text) {
                        case ">": depth += 1; continue;
                        case ">>": depth += 2; continue;
                        case ">>>": depth += 3; continue;
                        case "<":
                            if (--depth == 0) return i;
                            continue;
                        case ",": case ".": case "?": case "&": case "[": case "]":
                            continue;
                        default: return -1;
                    }
                default:
                    return -1;
            }
        }
        return -1;
    }

    /**
     * Index of the first token of the type whose last token is {@code last},
     * or -1 when the tokens ending there do not read as a type.
     */
    static int typeStartBackward(List<JavaToken> t, int last) {
        int j = last;
        while (j >= 1 && is(t, j, "]") && is(t, j - 1, "[")) j -= 2;
        if (isPrimitive(t, j)) return j;
        if (is(t, j, ">") || is(t, j, ">>") || is(t, j, ">>>")) {
            j = matchAngleBackward(t, j);
            if (j < 0) return -1;
            j--;
        }
        if (!isIdent(t, j)) return -1;
        while (j >= 2 && is(t, j - 1, ".") && isIdent(t, j - 2)) j -= 2;
        return j;
    }

    /** Whether the token at {@code i} is the last token of an annotation. */
    static boolean annotationEndsAt(List<JavaToken> t, int i) {
        if (i < 1) return false;
        int j = i;
        if (is(t, j, ")")) {
            j = matchBackward(t, j) - 1;
            if (j < 1) return false;
        }
        if (!isIdent(t, j)) return false;
        while (j >= 2 && is(t, j - 1, ".") && isIdent(t, j - 2)) j -= 2;
        return j >= 1 && t.get(j - 1).kind == JavaToken.Kind.AT;
    }
}
