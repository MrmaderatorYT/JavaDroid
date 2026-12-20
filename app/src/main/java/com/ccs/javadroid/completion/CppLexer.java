package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Splits C or C++ text into tokens.
 *
 * <p>Completion asks two things of the text before it asks anything else: is
 * the caret somewhere code can be written at all, and what are the tokens
 * around it. Both need comments, string literals and preprocessor lines told
 * apart from code, which a search for identifier characters cannot do — a
 * {@code //} inside a string is not a comment, and an apostrophe inside
 * {@code 1'000} is not a character literal.</p>
 *
 * <p>A preprocessor line becomes a single {@link Token} of kind
 * {@link #DIRECTIVE}. The parser then sees declarations with the directives
 * lifted out of them, which is as close to preprocessed text as one gets
 * without running a preprocessor; both branches of an {@code #if} are kept.</p>
 */
final class CppLexer {

    static final int IDENT = 0;
    static final int NUMBER = 1;
    static final int STRING = 2;
    static final int CHAR = 3;
    static final int PUNCT = 4;
    /** A whole preprocessor line, continuation lines included. */
    static final int DIRECTIVE = 5;

    /** One token; for a directive, the pieces of the line as well. */
    static final class Token {
        final int kind;
        @NonNull final String text;
        final int start;
        final int end;
        /** The token is the first thing on its line and is not indented. */
        boolean atLineStart;
        /** A string or character literal that has its closing quote. */
        boolean closed = true;
        /** For a directive: its name, {@code include} or {@code define}; empty for a bare {@code #}. */
        @NonNull String directive = "";
        /** For a directive: offset just past its name. */
        int bodyStart;

        Token(int kind, @NonNull String text, int start, int end) {
            this.kind = kind;
            this.text = text;
            this.start = start;
            this.end = end;
        }

        boolean is(@NonNull String s) {
            return kind != STRING && kind != CHAR && kind != DIRECTIVE && text.equals(s);
        }

        boolean isIdent() {
            return kind == IDENT;
        }

        /** An identifier that is not a reserved word of either language. */
        boolean isName() {
            return kind == IDENT && !KEYWORDS.contains(text);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** A comment's extent. */
    static final class Comment {
        final int start;
        final int end;
        /** A {@code //} comment, which the end of its line closes. */
        final boolean line;
        /** A block comment that has its closing star-slash. */
        final boolean closed;

        Comment(int start, int end, boolean line, boolean closed) {
            this.start = start;
            this.end = end;
            this.line = line;
            this.closed = closed;
        }
    }

    /** The outcome: code tokens in order, and the comments that were skipped. */
    static final class Lexed {
        final List<Token> tokens = new ArrayList<>();
        final List<Comment> comments = new ArrayList<>();
    }

    /** Words neither language lets a program use as a name. */
    static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
            "alignas", "alignof", "asm", "auto", "bool", "break", "case", "catch", "char",
            "char8_t", "char16_t", "char32_t", "class", "co_await", "co_return", "co_yield",
            "concept", "const", "const_cast", "consteval", "constexpr", "constinit", "continue",
            "decltype", "default", "delete", "do", "double", "dynamic_cast", "else", "enum",
            "explicit", "export", "extern", "false", "float", "for", "friend", "goto", "if",
            "inline", "int", "long", "mutable", "namespace", "new", "noexcept", "nullptr",
            "operator", "private", "protected", "public", "register", "reinterpret_cast",
            "requires", "restrict", "return", "short", "signed", "sizeof", "static",
            "static_assert", "static_cast", "struct", "switch", "template", "this",
            "thread_local", "throw", "true", "try", "typedef", "typeid", "typename", "union",
            "unsigned", "using", "virtual", "void", "volatile", "wchar_t", "while",
            "_Bool", "_Complex", "_Atomic", "_Noreturn", "_Static_assert", "_Alignas",
            "_Alignof", "_Thread_local", "__restrict", "__inline", "__inline__",
            "__extension__", "__attribute__", "__declspec", "__typeof__", "typeof",
            "__volatile__", "__const", "__signed__", "__asm__", "__int128"));

    private static final String[] PUNCTUATORS = {
            // Longest first. ">>" is left out on purpose: it is two tokens, so
            // that the end of "map<int, vector<int>>" closes two lists.
            "<<=", ">>=", "...", "->*", "<=>",
            "->", "::", "++", "--", "<<", "<=", ">=", "==", "!=", "&&", "||",
            "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", ".*", "##"};

    private final CharSequence src;
    private final int n;
    private final Lexed out = new Lexed();
    /** Nothing but blanks has been seen on the current line. */
    private boolean lineFresh = true;
    private int lineStart;

    private CppLexer(CharSequence src) {
        this.src = src;
        this.n = src.length();
    }

    @NonNull
    static Lexed lex(@NonNull CharSequence source) {
        CppLexer lexer = new CppLexer(source);
        lexer.run(0, lexer.n, false);
        return lexer.out;
    }

    /**
     * Tokens of a piece of the text, with directives read as code.
     *
     * <p>Used for the body of a {@code #define}, which is a preprocessor line
     * to the file and an expression to whoever is typing it.</p>
     */
    @NonNull
    static List<Token> lexRange(@NonNull CharSequence source, int from, int to) {
        CppLexer lexer = new CppLexer(source);
        lexer.run(Math.max(0, from), Math.min(to, lexer.n), true);
        return lexer.out.tokens;
    }

    static boolean isIdentStart(char c) {
        return c == '_' || c == '$' || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c > 127;
    }

    static boolean isIdentPart(char c) {
        return isIdentStart(c) || (c >= '0' && c <= '9');
    }

    private char at(int i) {
        return i < n ? src.charAt(i) : '\0';
    }

    private void run(int from, int to, boolean plain) {
        int i = from;
        lineStart = from;
        while (i < to) {
            char c = src.charAt(i);
            if (c == '\n') {
                lineFresh = true;
                lineStart = i + 1;
                i++;
                continue;
            }
            if (c == ' ' || c == '\t' || c == '\r' || c == '\f') {
                i++;
                continue;
            }
            if (c == '\\' && (at(i + 1) == '\n' || (at(i + 1) == '\r' && at(i + 2) == '\n'))) {
                i += at(i + 1) == '\n' ? 2 : 3;          // a line spliced onto the next
                continue;
            }
            if (c == '/' && at(i + 1) == '/') {
                i = lineComment(i, to);
                continue;
            }
            if (c == '/' && at(i + 1) == '*') {
                i = blockComment(i, to);
                continue;
            }
            if (c == '#' && lineFresh && !plain) {
                i = directive(i, to);
                continue;
            }
            int start = i;
            boolean first = lineFresh && i == lineStart;
            lineFresh = false;
            if (isIdentStart(c)) {
                int j = i + 1;
                while (j < to && isIdentPart(src.charAt(j))) j++;
                String word = src.subSequence(i, j).toString();
                char next = at(j);
                if ((next == '"' || next == '\'') && j < to && isLiteralPrefix(word)) {
                    i = next == '"' && word.endsWith("R") ? rawString(start, j, to)
                            : quoted(start, j, to, next);
                } else {
                    add(IDENT, start, j, first);
                    i = j;
                }
            } else if (isDigit(c) || (c == '.' && isDigit(at(i + 1)))) {
                i = number(i, to);
                add(NUMBER, start, i, first);
            } else if (c == '"' || c == '\'') {
                i = quoted(start, i, to, c);
            } else {
                int len = 1;
                for (String p : PUNCTUATORS) {
                    if (c == p.charAt(0) && i + p.length() <= to && matches(i, p)) {
                        len = p.length();
                        break;
                    }
                }
                add(PUNCT, start, i + len, first);
                i += len;
            }
        }
    }

    private boolean matches(int i, String p) {
        for (int k = 1; k < p.length(); k++) {
            if (src.charAt(i + k) != p.charAt(k)) return false;
        }
        return true;
    }

    private Token add(int kind, int start, int end, boolean first) {
        Token t = new Token(kind, src.subSequence(start, end).toString(), start, end);
        t.atLineStart = first;
        out.tokens.add(t);
        return t;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isLiteralPrefix(String word) {
        switch (word) {
            case "L": case "u": case "U": case "u8": case "R": case "LR": case "uR": case "UR":
            case "u8R":
                return true;
            default:
                return false;
        }
    }

    private int lineComment(int i, int to) {
        int j = i + 2;
        while (j < to && src.charAt(j) != '\n') {
            // A backslash at the end of the line carries the comment onto the next.
            if (src.charAt(j) == '\\' && at(j + 1) == '\n') j++;
            j++;
        }
        out.comments.add(new Comment(i, j, true, true));
        return j;
    }

    private int blockComment(int i, int to) {
        int j = i + 2;
        boolean closed = false;
        while (j < to) {
            if (src.charAt(j) == '*' && at(j + 1) == '/' && j + 1 < to) {
                j += 2;
                closed = true;
                break;
            }
            j++;
        }
        out.comments.add(new Comment(i, j, false, closed));
        for (int k = i; k < j; k++) {
            if (src.charAt(k) == '\n') {
                // What follows the comment is on a new line, though not at its start.
                lineFresh = true;
                lineStart = -1;
                break;
            }
        }
        return j;
    }

    /**
     * A pp-number: digits, letters, dots, an exponent's sign, and since C++14
     * an apostrophe between digits.
     */
    private int number(int i, int to) {
        int j = i + 1;
        while (j < to) {
            char c = src.charAt(j);
            if (isIdentPart(c) || c == '.') {
                j++;
            } else if ((c == '+' || c == '-') && isExponent(src.charAt(j - 1), i)) {
                j++;
            } else if (c == '\'' && j + 1 < to && isIdentPart(src.charAt(j + 1))) {
                j += 2;
            } else {
                break;
            }
        }
        return j;
    }

    private boolean isExponent(char prev, int numberStart) {
        boolean hex = at(numberStart) == '0' && (at(numberStart + 1) == 'x' || at(numberStart + 1) == 'X');
        if (hex) return prev == 'p' || prev == 'P';
        return prev == 'e' || prev == 'E';
    }

    /** A string or character literal; an unfinished one ends with its line. */
    private int quoted(int start, int quoteAt, int to, char quote) {
        int j = quoteAt + 1;
        boolean closed = false;
        while (j < to) {
            char c = src.charAt(j);
            if (c == '\\' && j + 1 < to) {
                j += 2;
                continue;
            }
            if (c == '\n') break;
            j++;
            if (c == quote) {
                closed = true;
                break;
            }
        }
        boolean first = lineFresh && start == lineStart;
        lineFresh = false;
        Token t = add(quote == '"' ? STRING : CHAR, start, j, first);
        t.closed = closed;
        return j;
    }

    /** {@code R"tag( ... )tag"}: nothing inside is an escape, and it may span lines. */
    private int rawString(int start, int quoteAt, int to) {
        int j = quoteAt + 1;
        int open = j;
        while (j < to && src.charAt(j) != '(' && src.charAt(j) != '\n' && j - open < 16) j++;
        if (j >= to || src.charAt(j) != '(') return quoted(start, quoteAt, to, '"');
        String close = ")" + src.subSequence(open, j) + "\"";
        int found = indexOf(close, j + 1, to);
        boolean first = lineFresh && start == lineStart;
        lineFresh = false;
        int end = found < 0 ? to : found + close.length();
        Token t = add(STRING, start, end, first);
        t.closed = found >= 0;
        return end;
    }

    private int indexOf(String what, int from, int to) {
        int m = what.length();
        for (int i = from; i + m <= to; i++) {
            int k = 0;
            while (k < m && src.charAt(i + k) == what.charAt(k)) k++;
            if (k == m) return i;
        }
        return -1;
    }

    /**
     * A preprocessor line. It runs to the end of the line, further when a
     * backslash splices the next line on, and stops short of a {@code //}
     * comment, which is recorded as one.
     */
    private int directive(int hash, int to) {
        int j = hash + 1;
        while (j < to && (src.charAt(j) == ' ' || src.charAt(j) == '\t')) j++;
        int nameStart = j;
        while (j < to && isIdentPart(src.charAt(j))) j++;
        String name = src.subSequence(nameStart, j).toString();
        int bodyStart = j;
        boolean include = name.equals("include") || name.equals("include_next") || name.equals("import");
        int end = j;
        while (j < to) {
            char c = src.charAt(j);
            if (c == '\n') break;
            if (c == '\\' && (at(j + 1) == '\n' || (at(j + 1) == '\r' && at(j + 2) == '\n'))) {
                j += at(j + 1) == '\n' ? 2 : 3;
                continue;
            }
            if (c == '/' && at(j + 1) == '/') {
                lineComment(j, to);
                j = out.comments.get(out.comments.size() - 1).end;
                break;
            }
            if (c == '/' && at(j + 1) == '*') {
                j = blockComment(j, to);
                continue;
            }
            // Quotes in an include are a file name, with no escapes; elsewhere
            // a literal may hold what looks like the start of a comment.
            if (!include && (c == '"' || c == '\'')) {
                int k = j + 1;
                while (k < to && src.charAt(k) != '\n' && src.charAt(k) != c) {
                    if (src.charAt(k) == '\\' && k + 1 < to && src.charAt(k + 1) != '\n') k++;
                    k++;
                }
                j = k < to && src.charAt(k) == c ? k + 1 : k;
                end = j;
                continue;
            }
            j++;
            if (c != ' ' && c != '\t' && c != '\r') end = j;
        }
        Token t = new Token(DIRECTIVE, src.subSequence(hash, end).toString(), hash, end);
        t.directive = name;
        t.bodyStart = bodyStart;
        t.atLineStart = hash == lineStart;
        out.tokens.add(t);
        lineFresh = false;
        return Math.max(j, end);
    }

    // ── Reading a directive ─────────────────────────────────────────────────

    /**
     * The header an include names, with its brackets or quotes, or null when
     * the token is not a finished include.
     */
    @Nullable
    static String includeTarget(@NonNull Token directive) {
        if (directive.kind != DIRECTIVE) return null;
        if (!directive.directive.equals("include") && !directive.directive.equals("import")
                && !directive.directive.equals("include_next")) {
            return null;
        }
        String body = directive.text.substring(directive.bodyStart - directive.start).trim();
        if (body.length() < 3) return null;
        char open = body.charAt(0);
        char close = open == '<' ? '>' : open == '"' ? '"' : '\0';
        if (close == '\0') return null;
        int end = body.indexOf(close, 1);
        if (end < 2) return null;
        return open + body.substring(1, end).trim() + close;
    }
}
