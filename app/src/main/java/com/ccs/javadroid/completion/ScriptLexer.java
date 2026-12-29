package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Tokens of Groovy and Scala, which are close enough to share a lexer: the same
 * comments, names and brackets, strings with code inside them, and statements
 * that end with their line.
 */
final class ScriptLexer {

    enum Kind { WORD, STRING, NUMBER, CHAR, SYMBOL }

    static final class Token {
        final Kind kind;
        final String text;
        final int start;
        final int end;
        /** Whether it is the first on its line. */
        final boolean first;
        final int column;

        Token(Kind kind, String text, int start, int end, boolean first, int column) {
            this.kind = kind;
            this.text = text;
            this.start = start;
            this.end = end;
            this.first = first;
            this.column = column;
        }

        boolean is(String symbol) {
            return kind != Kind.STRING && text.equals(symbol);
        }

        boolean word() {
            return kind == Kind.WORD;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    static final Token END = new Token(Kind.SYMBOL, "", Integer.MAX_VALUE, Integer.MAX_VALUE, true, 0);

    private static final String[] SYMBOLS = {
            "<=>", "...", "..<", "===", "=>", "->", "<-", "==", "!=", "<=", ">=", "&&", "||", "?.", "*.", ".&",
            "?:", "::", "..", "+=", "-=", "*=", "/=", "++", "--", "<:", ">:"};

    final List<Token> tokens = new ArrayList<>();
    /** The caret is in a comment or in the text of a string: nothing to complete there. */
    boolean inert;

    private final CharSequence s;
    private final boolean scala;
    private final int caret;
    private int lineStart;
    private boolean first = true;

    private ScriptLexer(CharSequence source, boolean scala, int caret) {
        this.s = source;
        this.scala = scala;
        this.caret = caret;
    }

    @NonNull
    static List<Token> all(@NonNull CharSequence source, boolean scala) {
        ScriptLexer lexer = new ScriptLexer(source, scala, -1);
        lexer.run(0, source.length());
        return lexer.tokens;
    }

    /**
     * The tokens before the caret. In <code>"total: ${list.|}"</code> the code
     * in the braces follows what stands before the string.
     */
    @NonNull
    static ScriptLexer before(@NonNull CharSequence source, int caret, boolean scala) {
        ScriptLexer lexer = new ScriptLexer(source, scala, caret);
        lexer.run(0, caret);
        return lexer;
    }

    private char at(int i) {
        return i < s.length() ? s.charAt(i) : 0;
    }

    private void add(Kind kind, int start, int end) {
        tokens.add(new Token(kind, s.subSequence(start, end).toString(), start, end, first, start - lineStart));
        first = false;
    }

    private void run(int i, int n) {
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\n') {
                i++;
                lineStart = i;
                first = true;
                continue;
            }
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '/' && at(i + 1) == '/' || c == '#' && i == 0 && at(1) == '!') {
                while (i < n && s.charAt(i) != '\n') i++;
                if (i >= n) inert = true;
                continue;
            }
            if (c == '/' && at(i + 1) == '*') {
                i = blockComment(i, n);
                continue;
            }
            if (c == '"' || c == '\'' && !scala) {
                i = string(i, n, c);
                continue;
            }
            if (c == '\'') {                                       // Scala: 'a' or a symbol
                int end = at(i + 1) == '\\' ? i + 4 : i + 3;
                if (end <= s.length() && at(end - 1) == '\'') {
                    end = Math.min(end, n);
                    add(Kind.CHAR, i, end);
                    i = end;
                } else {
                    i++;
                }
                continue;
            }
            if (Character.isDigit(c)) {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_'
                        || s.charAt(i) == '.' && Character.isDigit(at(i + 1)))) i++;
                add(Kind.NUMBER, start, i);
                continue;
            }
            if (Character.isJavaIdentifierStart(c)) {
                int start = i;
                while (i < n && Character.isJavaIdentifierPart(s.charAt(i))) i++;
                add(Kind.WORD, start, i);
                continue;
            }
            if (c == '`') {
                int start = ++i;
                while (i < n && s.charAt(i) != '`' && s.charAt(i) != '\n') i++;
                add(Kind.WORD, start, i);
                if (at(i) == '`') i++;
                continue;
            }
            String symbol = null;
            for (String known : SYMBOLS) {
                if (i + known.length() <= n && known.contentEquals(s.subSequence(i, i + known.length()))) {
                    symbol = known;
                    break;
                }
            }
            int length = symbol == null ? 1 : symbol.length();
            add(Kind.SYMBOL, i, i + length);
            i += length;
        }
    }

    private int blockComment(int i, int n) {
        int depth = 1;
        i += 2;
        while (i < n && depth > 0) {
            char c = s.charAt(i);
            if (c == '\n') {
                lineStart = i + 1;
                first = true;
            }
            if (c == '*' && i + 1 < n && s.charAt(i + 1) == '/') {
                depth--;
                i += 2;
            } else if (scala && c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                depth++;
                i += 2;
            } else {
                i++;
            }
        }
        if (depth > 0) inert = true;
        return Math.min(i, n);
    }

    private int string(int i, int n, char quote) {
        int start = i;
        int startLine = lineStart;
        boolean wasFirst = first;
        boolean triple = at(i + 1) == quote && at(i + 2) == quote;
        // Scala interpolates only behind a prefix: s"…", f"…".
        Token prefix = tokens.isEmpty() ? END : tokens.get(tokens.size() - 1);
        boolean prefixed = scala && prefix.end == start && prefix.word();
        boolean holes = scala ? prefixed : quote == '"';
        i += triple ? 3 : 1;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\\' && !(scala && triple)) {
                i += 2;
                continue;
            }
            if (c == '\n') {
                if (!triple) break;                               // unfinished: ends with its line
                lineStart = i + 1;
            }
            if (c == quote && (!triple || at(i + 1) == quote && at(i + 2) == quote)) {
                i += triple ? 3 : 1;
                if (prefixed) tokens.remove(tokens.size() - 1);
                int endLine = lineStart;
                lineStart = startLine;
                first = wasFirst || prefixed && prefix.first;
                add(Kind.STRING, prefixed ? prefix.start : start, Math.min(i, n));
                lineStart = endLine;
                return i;
            }
            if (holes && c == '$') {
                boolean braces = at(i + 1) == '{';
                int code = i + (braces ? 2 : 1);
                int end = braces ? holeEnd(code, n) : nameEnd(code, n);
                if (caret >= code && end >= n && (braces || nameOnly(code, n))) {
                    if (prefixed) tokens.remove(tokens.size() - 1);
                    run(code, n);
                    return n;
                }
                i = Math.max(end, i + 1);
                continue;
            }
            i++;
        }
        if (i >= n) inert = true;
        else add(Kind.STRING, start, i);
        return Math.min(i, n);
    }

    /** Where the code in <code>${…}</code> ends, or n when the brace is still open. */
    private int holeEnd(int i, int n) {
        int depth = 1;
        while (i < n) {
            char c = s.charAt(i++);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return i;
        }
        return n;
    }

    private int nameEnd(int i, int n) {
        while (i < n && (Character.isJavaIdentifierPart(s.charAt(i)) || !scala && s.charAt(i) == '.')) i++;
        return i;
    }

    private boolean nameOnly(int from, int n) {
        return from <= n && nameEnd(from, n) == n;
    }

    // ── Brackets ────────────────────────────────────────────────────────────

    static Token get(List<Token> t, int i) {
        return i >= 0 && i < t.size() ? t.get(i) : END;
    }

    /** The bracket closing the one at {@code open}, or the end of the list. */
    static int close(List<Token> t, int open) {
        int depth = 0;
        for (int i = open; i < t.size(); i++) {
            Token k = t.get(i);
            if (k.kind != Kind.SYMBOL) continue;
            if (k.text.equals("(") || k.text.equals("[") || k.text.equals("{")) depth++;
            else if ((k.text.equals(")") || k.text.equals("]") || k.text.equals("}")) && --depth == 0) return i;
        }
        return t.size();
    }

    /** The bracket opening the one closed at {@code close}, or -1. */
    static int open(List<Token> t, int close) {
        int depth = 0;
        for (int i = close; i >= 0; i--) {
            Token k = t.get(i);
            if (k.kind != Kind.SYMBOL) continue;
            if (k.text.equals(")") || k.text.equals("]") || k.text.equals("}")) depth++;
            else if ((k.text.equals("(") || k.text.equals("[") || k.text.equals("{")) && --depth == 0) return i;
        }
        return -1;
    }
}
