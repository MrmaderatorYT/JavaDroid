package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import com.ccs.javadroid.util.languages.OperatorTable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Splits Kotlin source into the tokens completion works on.
 *
 * <p>Three things set Kotlin apart from Java here, and each is answered once,
 * in this class, so that nothing downstream has to think about it again.
 * Statements end at a line break, so every token remembers whether one came
 * before it. A string may contain code — {@code "Hello, ${user.name}"} — so a
 * literal is emitted as its text pieces with the tokens of each embedded
 * expression between them, and the caret can be told to be in code or in
 * text. And comments nest.</p>
 *
 * <p>The input is usually half typed. Nothing here throws: an unterminated
 * string ends with its line, an unclosed bracket is simply left without a
 * partner.</p>
 */
final class KotlinLexer {

    enum Kind {
        /** A name or a keyword; Kotlin's soft keywords make the two inseparable here. */
        IDENTIFIER,
        NUMBER,
        /** One piece of a string literal: the text up to a {@code ${}, or up to the end. */
        STRING,
        CHAR,
        OPERATOR,
        /** The <code>${</code> that starts an expression inside a string. */
        TEMPLATE_OPEN,
        /** The brace that ends it. */
        TEMPLATE_CLOSE,
        EOF
    }

    static final class Token {
        final Kind kind;
        final String text;
        final int start;
        final int end;
        /** A line break separates this token from the one before it. */
        final boolean newlineBefore;
        /** For a string piece: it begins with the literal's opening quote. */
        final boolean opensString;
        /** For a string piece: it ends with the literal's closing quote. */
        final boolean closesString;

        Token(Kind kind, String text, int start, int end, boolean newlineBefore,
              boolean opensString, boolean closesString) {
            this.kind = kind;
            this.text = text;
            this.start = start;
            this.end = end;
            this.newlineBefore = newlineBefore;
            this.opensString = opensString;
            this.closesString = closesString;
        }

        /** Whether this is the word or the punctuation {@code s}; never true of literal text. */
        boolean is(@NonNull String s) {
            return (kind == Kind.IDENTIFIER || kind == Kind.OPERATOR) && text.equals(s);
        }

        boolean isIdentifier() {
            return kind == Kind.IDENTIFIER;
        }

        /** An identifier that can be the name of something. */
        boolean isName() {
            return kind == Kind.IDENTIFIER && !HARD_KEYWORDS.contains(text);
        }

        @Override
        public String toString() {
            return kind + "(" + text + ")";
        }
    }

    /** The tokens of one source, with what the lexer learned on the way. */
    static final class Lexed {
        /** Code tokens, comments left out, with an {@link Kind#EOF} sentinel at the end. */
        final List<Token> tokens;
        /** For each bracket its partner's index, -1 for everything else and for the unpaired. */
        final int[] match;
        private final int[] comments;

        Lexed(List<Token> tokens, int[] match, int[] comments) {
            this.tokens = tokens;
            this.match = match;
            this.comments = comments;
        }

        /** The token at {@code i}, or the end-of-file sentinel when there is none. */
        @NonNull
        Token at(int i) {
            if (i < 0 || i >= tokens.size()) return tokens.get(tokens.size() - 1);
            return tokens.get(i);
        }

        /** Whether a caret at {@code offset} is inside a comment. */
        boolean inComment(int offset) {
            for (int i = 0; i < comments.length; i += 3) {
                if (offset <= comments[i]) return false;
                // A comment that was never closed, or a line comment, still holds
                // the caret that stands at its very end.
                if (offset < comments[i + 1] || (offset == comments[i + 1] && comments[i + 2] == 1)) {
                    return true;
                }
            }
            return false;
        }

        /** Index of the first token that starts at or after {@code offset}. */
        int firstAtOrAfter(int offset) {
            int lo = 0;
            int hi = tokens.size() - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (tokens.get(mid).start >= offset) hi = mid;
                else lo = mid + 1;
            }
            return lo;
        }

        /**
         * Index of the {@code >} that closes the type arguments opened at
         * {@code i}, or -1 when the {@code <} there is not one.
         *
         * <p>Kotlin has no token that says "this is a generic bracket". What
         * tells {@code listOf<String>()} from {@code a < b} is that only type
         * syntax appears up to the closing bracket.</p>
         */
        int closeAngle(int i, int limit) {
            if (!at(i).is("<")) return -1;
            int depth = 0;
            for (int k = i; k < limit && k < tokens.size(); k++) {
                Token tok = tokens.get(k);
                if (tok.is("<")) {
                    depth++;
                } else if (tok.is(">")) {
                    if (--depth == 0) return k;
                } else if (tok.is("(")) {
                    if (match[k] < 0) return -1;
                    k = match[k];                          // a function type's parameters
                } else if (!(tok.kind == Kind.IDENTIFIER || tok.is(",") || tok.is(".") || tok.is("?")
                        || tok.is("*") || tok.is(":") || tok.is("->") || tok.is("&") || tok.is("@"))) {
                    return -1;
                }
            }
            return -1;
        }

        /** Index of the {@code <} whose type arguments end at the {@code >} at {@code i}, or -1. */
        int openAngle(int i) {
            if (!at(i).is(">")) return -1;
            int depth = 0;
            for (int k = i; k >= 0; k--) {
                Token tok = tokens.get(k);
                if (tok.is(">")) {
                    depth++;
                } else if (tok.is("<")) {
                    if (--depth == 0) return closeAngle(k, i + 1) == i ? k : -1;
                } else if (tok.is(")")) {
                    if (match[k] < 0) return -1;
                    k = match[k];
                } else if (!(tok.kind == Kind.IDENTIFIER || tok.is(",") || tok.is(".") || tok.is("?")
                        || tok.is("*") || tok.is(":") || tok.is("->") || tok.is("&"))) {
                    return -1;
                }
            }
            return -1;
        }

        /**
         * Where the expression starting at {@code from} ends: the index of the
         * first token that is not part of it.
         *
         * <p>There is no semicolon to look for. An expression runs to the end
         * of its line unless the line plainly is not finished — it ends in an
         * operator — or the next one plainly continues it, as a call chain
         * broken before each dot does.</p>
         */
        int expressionEnd(int from, int end) {
            int i = from;
            while (i < end) {
                Token tok = tokens.get(i);
                if (i > from && tok.newlineBefore && !continuesLine(tokens.get(i - 1))
                        && !startsContinuation(tok)) {
                    return i;
                }
                if (tok.is(";") || tok.is(")") || tok.is("]") || tok.is("}")
                        || tok.kind == Kind.TEMPLATE_CLOSE || tok.kind == Kind.EOF) {
                    return i;
                }
                if (match[i] > i) {
                    i = match[i] + 1;
                    continue;
                }
                i++;
            }
            return end;
        }
    }

    static final Set<String> HARD_KEYWORDS = new HashSet<>(Arrays.asList(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in",
            "interface", "is", "null", "object", "package", "return", "super", "this", "throw",
            "true", "try", "typealias", "typeof", "val", "var", "when", "while"));

    /** Longest first, so that {@code ?.} is not read as {@code ?} and {@code .}. */
    private static final OperatorTable OPERATORS = new OperatorTable(
            "..<", "===", "!==", "?.", "?:", "::", "->", "..", "!!", "==", "!=", "<=", "&&", "||",
            "+=", "-=", "*=", "/=", "%=", "++", "--");

    private final CharSequence s;
    private final int n;
    private final List<Token> tokens = new ArrayList<>();
    private final List<int[]> comments = new ArrayList<>();
    private boolean newline;

    private KotlinLexer(CharSequence source) {
        this.s = source;
        this.n = source.length();
    }

    @NonNull
    static Lexed lex(@NonNull CharSequence source) {
        KotlinLexer lexer = new KotlinLexer(source);
        lexer.code(0, false, false);
        lexer.tokens.add(new Token(Kind.EOF, "", lexer.n, lexer.n, lexer.newline, false, false));
        int[] flat = new int[lexer.comments.size() * 3];
        for (int i = 0; i < lexer.comments.size(); i++) {
            System.arraycopy(lexer.comments.get(i), 0, flat, i * 3, 3);
        }
        return new Lexed(lexer.tokens, pair(lexer.tokens), flat);
    }

    /** Whether a line that ends in this token is unfinished. */
    static boolean continuesLine(@NonNull Token tok) {
        if (tok.kind == Kind.OPERATOR) {
            switch (tok.text) {
                case ")": case "]": case "}": case "++": case "--": case "!!": case ">": case "?":
                    return false;
                default:
                    return true;
            }
        }
        if (tok.kind == Kind.TEMPLATE_OPEN) return true;
        return tok.is("else") || tok.is("in") || tok.is("is") || tok.is("as") || tok.is("by")
                || tok.is("throw");
    }

    /** Whether a line that begins with this token carries on the one above. */
    static boolean startsContinuation(@NonNull Token tok) {
        return tok.is(".") || tok.is("?.") || tok.is("?:") || tok.is("&&") || tok.is("||")
                || tok.is("else");
    }

    // ── Scanning ────────────────────────────────────────────────────────────

    /**
     * Lexes code from {@code pos}.
     *
     * @param template   the code is an expression inside a string, and ends at
     *                   the brace that closes it
     * @param singleLine the string around it cannot span lines, so neither can
     *                   an expression that was never closed
     * @return the position reached
     */
    private int code(int pos, boolean template, boolean singleLine) {
        int depth = 0;
        while (pos < n) {
            char c = s.charAt(pos);
            if (c == '\n') {
                if (template && singleLine) return pos;
                newline = true;
                pos++;
                continue;
            }
            if (c <= ' ') {
                pos++;
                continue;
            }
            char next = pos + 1 < n ? s.charAt(pos + 1) : '\0';
            if (c == '/' && next == '/') {
                int end = pos;
                while (end < n && s.charAt(end) != '\n') end++;
                comments.add(new int[] {pos, end, 1});
                pos = end;
                continue;
            }
            if (c == '/' && next == '*') {
                pos = blockComment(pos);
                continue;
            }
            if (c == '#' && next == '!' && pos == 0) {
                while (pos < n && s.charAt(pos) != '\n') pos++;
                continue;
            }
            if (c == '"') {
                pos = string(pos);
                continue;
            }
            if (c == '\'') {
                pos = character(pos);
                continue;
            }
            if (c == '`') {
                int end = pos + 1;
                while (end < n && s.charAt(end) != '`' && s.charAt(end) != '\n') end++;
                if (end < n && s.charAt(end) == '`') end++;
                add(Kind.IDENTIFIER, pos, end, false, false);
                pos = end;
                continue;
            }
            if (isIdentifierStart(c)) {
                int end = pos + 1;
                while (end < n && isIdentifierPart(s.charAt(end))) end++;
                add(Kind.IDENTIFIER, pos, end, false, false);
                pos = end;
                continue;
            }
            if (c >= '0' && c <= '9') {
                pos = number(pos);
                continue;
            }
            if (template) {
                if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    if (depth == 0) {
                        add(Kind.TEMPLATE_CLOSE, pos, pos + 1, false, false);
                        return pos + 1;
                    }
                    depth--;
                }
            }
            String operator = OPERATORS.at(s, pos, n);
            tokens.add(new Token(Kind.OPERATOR, operator, pos, pos + operator.length(), newline, false, false));
            newline = false;
            pos += operator.length();
        }
        return pos;
    }

    static boolean isIdentifierStart(char c) {
        return c != '$' && Character.isJavaIdentifierStart(c);
    }

    static boolean isIdentifierPart(char c) {
        return c != '$' && Character.isJavaIdentifierPart(c);
    }

    private boolean regionMatches(int pos, String text) {
        if (pos + text.length() > n) return false;
        for (int i = 0; i < text.length(); i++) {
            if (s.charAt(pos + i) != text.charAt(i)) return false;
        }
        return true;
    }

    private void add(Kind kind, int start, int end, boolean opens, boolean closes) {
        tokens.add(new Token(kind, s.subSequence(start, end).toString(), start, end, newline,
                opens, closes));
        newline = false;
    }

    /** Block comments nest in Kotlin, unlike in Java. */
    private int blockComment(int pos) {
        int depth = 0;
        int i = pos;
        while (i < n) {
            if (regionMatches(i, "/*")) {
                depth++;
                i += 2;
            } else if (regionMatches(i, "*/")) {
                i += 2;
                if (--depth == 0) {
                    comments.add(new int[] {pos, i, 0});
                    return i;
                }
            } else {
                if (s.charAt(i) == '\n') newline = true;
                i++;
            }
        }
        comments.add(new int[] {pos, n, 1});
        return n;
    }

    /**
     * Emits a string literal as its pieces, with the tokens of every
     * <code>${ }</code> expression between them.
     *
     * <p>There is always a piece before and after each expression, empty if
     * need be, so a literal reads as text, then any number of expression and
     * text pairs.</p>
     */
    private int string(int pos) {
        boolean raw = regionMatches(pos, "\"\"\"");
        int i = pos + (raw ? 3 : 1);
        int pieceStart = pos;
        boolean first = true;
        while (true) {
            if (i >= n) {
                add(Kind.STRING, pieceStart, n, first, false);
                return n;
            }
            char c = s.charAt(i);
            if (!raw && c == '\n') {
                add(Kind.STRING, pieceStart, i, first, false);
                return i;
            }
            if (!raw && c == '\\') {
                i = Math.min(n, i + 2);
                continue;
            }
            if (c == '"') {
                if (!raw) {
                    add(Kind.STRING, pieceStart, i + 1, first, true);
                    return i + 1;
                }
                if (regionMatches(i, "\"\"\"")) {
                    int end = i + 3;
                    // Quotes right before the closing three belong to the text.
                    while (end < n && s.charAt(end) == '"') end++;
                    add(Kind.STRING, pieceStart, end, first, true);
                    return end;
                }
                i++;
                continue;
            }
            if (c == '$' && i + 1 < n && s.charAt(i + 1) == '{') {
                add(Kind.STRING, pieceStart, i, first, false);
                first = false;
                add(Kind.TEMPLATE_OPEN, i, i + 2, false, false);
                i = code(i + 2, true, !raw);
                pieceStart = i;
                continue;
            }
            i++;
        }
    }

    private int character(int pos) {
        int i = pos + 1;
        while (i < n && s.charAt(i) != '\n') {
            char c = s.charAt(i);
            if (c == '\\') {
                i = Math.min(n, i + 2);
                continue;
            }
            if (c == '\'') {
                add(Kind.CHAR, pos, i + 1, false, true);
                return i + 1;
            }
            i++;
        }
        add(Kind.CHAR, pos, i, false, false);
        return i;
    }

    private int number(int pos) {
        int i = pos;
        boolean hex = regionMatches(pos, "0x") || regionMatches(pos, "0X");
        if (hex || regionMatches(pos, "0b") || regionMatches(pos, "0B")) i += 2;
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_') {
                // An exponent may carry a sign: 1e-9.
                if (!hex && (c == 'e' || c == 'E') && i + 1 < n
                        && (s.charAt(i + 1) == '-' || s.charAt(i + 1) == '+')) {
                    i++;
                }
                i++;
            } else if (c == '.' && i + 1 < n && Character.isDigit(s.charAt(i + 1))) {
                // "1.5" is one number; "1..5" and "1.toString()" are not.
                i++;
            } else {
                break;
            }
        }
        add(Kind.NUMBER, pos, i, false, false);
        return i;
    }

    // ── Brackets ────────────────────────────────────────────────────────────

    /**
     * Pairs every bracket with its partner.
     *
     * <p>Code that is being typed has brackets missing. A closing brace is
     * allowed to step over parentheses that were never closed inside its
     * block, so one unfinished call does not unbalance the rest of the file;
     * a closing parenthesis never reaches out of the block it is in.</p>
     */
    private static int[] pair(List<Token> tokens) {
        int[] match = new int[tokens.size()];
        Arrays.fill(match, -1);
        int[] stack = new int[tokens.size()];
        int top = 0;
        for (int i = 0; i < tokens.size(); i++) {
            Token tok = tokens.get(i);
            if (tok.kind == Kind.TEMPLATE_OPEN || tok.is("(") || tok.is("[") || tok.is("{")) {
                stack[top++] = i;
                continue;
            }
            boolean template = tok.kind == Kind.TEMPLATE_CLOSE;
            if (!template && !tok.is(")") && !tok.is("]") && !tok.is("}")) continue;
            String wanted = tok.is(")") ? "(" : tok.is("]") ? "[" : "{";
            for (int k = top - 1; k >= 0; k--) {
                Token open = tokens.get(stack[k]);
                boolean fits = template ? open.kind == Kind.TEMPLATE_OPEN : open.is(wanted);
                if (fits) {
                    match[stack[k]] = i;
                    match[i] = stack[k];
                    top = k;
                    break;
                }
                if (template) continue;
                // A closing parenthesis never leaves the block or the template it is in.
                if (open.kind == Kind.TEMPLATE_OPEN || open.is("{")) break;
            }
        }
        return match;
    }
}
