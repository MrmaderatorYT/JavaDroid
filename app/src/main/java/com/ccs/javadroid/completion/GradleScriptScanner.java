package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads a Gradle build script far enough to say where the caret is.
 *
 * <p>A build script is a tree of configuration blocks, and what can be typed
 * depends almost entirely on which block the caret is in: {@code minSdk} means
 * something inside {@code android { defaultConfig { } }} and nothing anywhere
 * else. So the one thing this scanner has to get right is the chain of blocks
 * around the caret — whether they are written nested, dotted
 * ({@code android.defaultConfig { }}) or through a container call
 * ({@code buildTypes { getByName("release") { } }}).</p>
 *
 * <p>It is not a parser for Groovy or Kotlin. It splits the text into words,
 * strings and punctuation, follows the braces, and looks only at the head of
 * each statement. That is enough for both dialects, and it keeps working on a
 * script that is half typed, which is the state a script is in whenever
 * completion is asked for.</p>
 */
final class GradleScriptScanner {

    /** What the caret is inside. */
    enum Place { CODE, STRING, COMMENT, NUMBER }

    static final int IDENT = 0;
    static final int STRING = 1;
    static final int NUMBER = 2;
    static final int SYMBOL = 3;
    static final int NEWLINE = 4;

    /** A word, a literal or a piece of punctuation. Comments leave no token. */
    static final class Token {
        final int type;
        final int start;
        final int end;
        /** The word, the symbol, the digits; for a string its contents without the quotes. */
        @NonNull final String text;
        /** For a string: the quote character, and where its contents begin and end. */
        char quote;
        int contentStart;
        int contentEnd;

        Token(int type, int start, int end, @NonNull String text) {
            this.type = type;
            this.start = start;
            this.end = end;
            this.text = text;
        }

        boolean is(@NonNull String symbol) {
            return type == SYMBOL && text.equals(symbol);
        }

        boolean isWord(@NonNull String word) {
            return type == IDENT && text.equals(word);
        }

        @Override
        public String toString() {
            return type == STRING ? quote + text + quote : text;
        }
    }

    /** How a statement goes on after its first word. */
    enum Form { BARE, ASSIGN, SPACE, CALL, DOTTED, BLOCK }

    /** The head of one statement, enough to tell what the script already says. */
    static final class Statement {
        /** Identifies the block the statement is directly in; 0 is the script itself. */
        final int frame;
        @NonNull final String head;
        @NonNull final Form form;
        /** The first string literal of the statement, or null. */
        @Nullable final String firstString;

        Statement(int frame, @NonNull String head, @NonNull Form form, @Nullable String firstString) {
            this.frame = frame;
            this.head = head;
            this.form = form;
            this.firstString = firstString;
        }
    }

    /** A name the script itself introduces. */
    static final class Declared {
        enum Kind { VARIABLE, EXTRA, TASK, FUNCTION }

        @NonNull final Kind kind;
        @NonNull final String name;
        /** The literal it is set to, as written, when it is that simple; otherwise empty. */
        @NonNull final String value;
        final int offset;

        Declared(@NonNull Kind kind, @NonNull String name, @NonNull String value, int offset) {
            this.kind = kind;
            this.name = name;
            this.value = value;
            this.offset = offset;
        }
    }

    /** Everything the engine wants to know about one caret position. */
    static final class Scan {
        @NonNull Place place = Place.CODE;
        /** The identifier characters before the caret, and where they start. */
        @NonNull String prefix = "";
        int prefixStart;
        /** Identifier characters after the caret. */
        int suffixLength;
        /**
         * The caret is inside a Kotlin {@code `quoted-name`}. The prefix is then
         * what was typed of the name, dashes and dots included, and
         * {@link #prefixStart} is the backtick, so that replacing from there
         * replaces the quoting too.
         */
        boolean backtick;
        /** That quoted name already has its closing backtick. */
        boolean backtickClosed;
        /** The first character after the word under the caret on its line; {@code '\n'} when none. */
        char after = '\n';

        /** Names of the blocks around the caret, outermost first. */
        @NonNull List<String> chain = Collections.emptyList();
        /** Identifies the innermost block, to compare with {@link Statement#frame}. */
        int frame;
        /** The statement the caret is in, up to the word being typed. */
        @NonNull List<Token> statement = Collections.emptyList();
        /** Calls whose parentheses are open around the caret, outermost first; "[" for a bracket. */
        @NonNull List<String> callees = Collections.emptyList();
        /** Nothing stands between the start of the line and the word under the caret. */
        boolean startsLine;

        /** Inside a string: where its contents start, its quote, and what precedes the caret. */
        int stringStart;
        char stringQuote;
        @NonNull String stringTyped = "";

        /** Heads of the other statements of the innermost block. */
        @NonNull final Set<String> present = new HashSet<>();
        /** String literals those statements lead with: plugin ids, mostly. */
        @NonNull final Set<String> presentStrings = new HashSet<>();

        @NonNull List<Token> tokens = Collections.emptyList();
        /** Index of the first token that is not wholly before the caret's word. */
        int caretToken;
        @NonNull final List<Statement> statements = new ArrayList<>();
        /** The chain of every block opened anywhere in the script. */
        @NonNull final List<List<String>> blocks = new ArrayList<>();
        @NonNull final List<Declared> declared = new ArrayList<>();
        int singleQuoted;
        int doubleQuoted;
    }

    /** A block head that names nothing: a bare closure, a function body. */
    static final String ANONYMOUS = "?";
    /** A block head that means "each element of the container". */
    static final String ANY = "*";

    /** Followed by a block that belongs to the block around it. */
    private static final Set<String> CONTROL = setOf(
            "if", "else", "for", "while", "do", "try", "catch", "finally", "switch", "when",
            "synchronized");
    /** Start a declaration whose body is ordinary code. */
    private static final Set<String> DECLARING = setOf(
            "def", "fun", "class", "interface", "enum", "object", "void", "static", "private",
            "public", "protected", "internal", "abstract", "open", "override");
    /** Container calls that pick one element by name. */
    private static final Set<String> ELEMENT_BY_NAME = setOf(
            "create", "register", "named", "getByName", "maybeCreate", "findByName",
            "registering", "creating", "getting", "existing");
    /** Container calls that visit every element. */
    private static final Set<String> EVERY_ELEMENT = setOf(
            "configureEach", "all", "each", "forEach", "matching", "whenObjectAdded",
            "whenTaskAdded");
    /** Kotlin scope functions: the block still configures what came before the dot. */
    private static final Set<String> TRANSPARENT = setOf("apply", "also", "run", "let", "with");
    private static final Set<String> MODIFIERS = setOf(
            "final", "static", "private", "public", "protected", "internal", "const", "lateinit");
    /** A line that ends in one of these is not finished. */
    private static final Set<String> CONTINUES_AFTER = setOf(
            "=", "+=", "-=", "+", "-", "*", ",", "(", "[", ".", ":", "&&", "||", "==", "!=",
            "?", "?:", "<<");
    /** A line that starts with one of these continues the one before. */
    private static final Set<String> CONTINUES_BEFORE = setOf(".", "&&", "||", "?:");
    private static final String[] TWO_CHAR_SYMBOLS = {
            "->", "?.", "::", "==", "!=", "<=", ">=", "+=", "-=", "&&", "||", "?:", "<<", ".."};

    private static Set<String> setOf(String... words) {
        return new HashSet<>(Arrays.asList(words));
    }

    /** One open brace, parenthesis or bracket. */
    private static final class Frame {
        final int id;
        /** '{', '(' or '['; 0 for the script itself. */
        final char open;
        final List<String> segments;
        final int openToken;
        /** Index of the first token of the statement, or argument, being read. */
        int statementStart;
        boolean holdsCaret;

        Frame(int id, char open, List<String> segments, int openToken) {
            this.id = id;
            this.open = open;
            this.segments = segments;
            this.openToken = openToken;
            this.statementStart = openToken + 1;
        }

        boolean isBlock() {
            return open == '{' || open == 0;
        }
    }

    private final String text;
    private final int length;
    private final int caret;
    private final boolean kotlin;
    private final Scan scan = new Scan();
    private final List<Token> tokens = new ArrayList<>();
    /** The string token the caret is in, or null. */
    @Nullable private Token caretString;
    private int nextFrameId = 1;

    private GradleScriptScanner(String text, int caret, boolean kotlin) {
        this.text = text;
        this.length = text.length();
        this.caret = caret;
        this.kotlin = kotlin;
    }

    @NonNull
    static Scan scan(@NonNull CharSequence source, int caret, boolean kotlin) {
        String text = source.toString();
        GradleScriptScanner scanner = new GradleScriptScanner(text,
                Math.max(0, Math.min(caret, text.length())), kotlin);
        scanner.run();
        return scanner.scan;
    }

    static boolean isWordPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private void run() {
        int start = caret;
        while (start > 0 && isWordPart(text.charAt(start - 1))) start--;
        int end = caret;
        while (end < length && isWordPart(text.charAt(end))) end++;
        scan.prefix = text.substring(start, caret);
        scan.prefixStart = start;
        scan.suffixLength = end - caret;

        tokenize();
        scan.tokens = tokens;

        int cut = scan.prefixStart;
        if (scan.place == Place.STRING && caretString != null) {
            cut = caretString.start;
            scan.stringStart = caretString.contentStart;
            scan.stringQuote = caretString.quote;
            scan.stringTyped = text.substring(caretString.contentStart, caret);
        }
        int index = 0;
        while (index < tokens.size() && tokens.get(index).start < cut) index++;
        scan.caretToken = index;

        int rest = caret + scan.suffixLength;
        if (scan.backtick) {
            // The rest of a quoted name is not made of word characters alone.
            while (rest < length && (isWordPart(text.charAt(rest)) || text.charAt(rest) == '-'
                    || text.charAt(rest) == '.')) {
                rest++;
            }
            if (rest < length && text.charAt(rest) == '`') {
                scan.backtickClosed = true;
                rest++;
            }
        }
        while (rest < length && (text.charAt(rest) == ' ' || text.charAt(rest) == '\t')) rest++;
        scan.after = rest < length && text.charAt(rest) != '\r' ? text.charAt(rest) : '\n';

        structure();
        for (Statement s : scan.statements) {
            if (s.frame != scan.frame) continue;
            scan.present.add(s.head);
            if (s.firstString != null) scan.presentStrings.add(s.firstString);
        }
    }

    // ── Tokens ──────────────────────────────────────────────────────────────

    private void tokenize() {
        int i = 0;
        while (i < length) {
            char c = text.charAt(i);
            if (c == '\n') {
                tokens.add(new Token(NEWLINE, i, i + 1, "\n"));
                i++;
                continue;
            }
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            char next = i + 1 < length ? text.charAt(i + 1) : '\0';
            if ((c == '/' && next == '/') || (c == '#' && startsLine(i))) {
                int end = text.indexOf('\n', i);
                if (end < 0) end = length;
                if (caret > i && caret <= end) scan.place = Place.COMMENT;
                i = end;
                continue;
            }
            if (c == '/' && next == '*') {
                int close = text.indexOf("*/", i + 2);
                int end = close < 0 ? length : close + 2;
                if (caret > i && (caret < end || close < 0)) scan.place = Place.COMMENT;
                i = end;
                continue;
            }
            if (c == '"' || c == '\'') {
                i = string(i);
                continue;
            }
            if (c == '`') {
                i = quotedName(i);
                continue;
            }
            if (Character.isDigit(c)) {
                int end = i + 1;
                while (end < length && (isWordPart(text.charAt(end))
                        || (text.charAt(end) == '.' && end + 1 < length
                        && Character.isDigit(text.charAt(end + 1))))) {
                    end++;
                }
                if (caret > i && caret <= end) scan.place = Place.NUMBER;
                tokens.add(new Token(NUMBER, i, end, text.substring(i, end)));
                i = end;
                continue;
            }
            if (isWordPart(c)) {
                int end = i + 1;
                while (end < length && isWordPart(text.charAt(end))) end++;
                tokens.add(new Token(IDENT, i, end, text.substring(i, end)));
                i = end;
                continue;
            }
            String symbol = null;
            for (String two : TWO_CHAR_SYMBOLS) {
                if (text.startsWith(two, i)) {
                    symbol = two;
                    break;
                }
            }
            if (symbol == null) symbol = String.valueOf(c);
            // A safe call reaches a member exactly as a plain dot does.
            tokens.add(new Token(SYMBOL, i, i + symbol.length(), symbol.equals("?.") ? "." : symbol));
            i += symbol.length();
        }
    }

    private boolean startsLine(int offset) {
        for (int i = offset - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '\n') return true;
            if (c != ' ' && c != '\t') return false;
        }
        return true;
    }

    /**
     * Reads a string literal and returns the offset after it.
     *
     * <p>A string that is not closed ends with its line: the next line is far
     * more likely to be code than the rest of a literal someone is still
     * typing. Triple-quoted strings are the exception, as they are meant to
     * span lines.</p>
     */
    private int string(int start) {
        char quote = text.charAt(start);
        boolean triple = start + 2 < length && text.charAt(start + 1) == quote
                && text.charAt(start + 2) == quote;
        int contentStart = start + (triple ? 3 : 1);
        int i = contentStart;
        boolean closed = false;
        while (i < length) {
            char c = text.charAt(i);
            if (!triple && c == '\n') break;
            if (c == '\\') {
                i += i + 1 < length && text.charAt(i + 1) != '\n' ? 2 : 1;
                continue;
            }
            if (c == quote && (!triple || (i + 2 < length && text.charAt(i + 1) == quote
                    && text.charAt(i + 2) == quote))) {
                closed = true;
                break;
            }
            if (quote == '"' && c == '$' && i + 1 < length && text.charAt(i + 1) == '{') {
                i = interpolation(i + 2, triple);
                continue;
            }
            i++;
        }
        int contentEnd = Math.min(i, length);
        int end = closed ? contentEnd + (triple ? 3 : 1) : contentEnd;
        Token token = new Token(STRING, start, end, text.substring(contentStart, contentEnd));
        token.quote = quote;
        token.contentStart = contentStart;
        token.contentEnd = contentEnd;
        tokens.add(token);
        if (quote == '"') scan.doubleQuoted++;
        else scan.singleQuoted++;
        if (caret >= contentStart && caret <= contentEnd) {
            scan.place = Place.STRING;
            caretString = token;
        } else if (caret > start && caret < end) {
            // Between the quotes of a triple-quote mark: no place to complete anything.
            scan.place = Place.COMMENT;
        }
        return end;
    }

    /** Skips a {@code ${…}} inside a string; returns the offset after its closing brace. */
    private int interpolation(int from, boolean multiline) {
        int depth = 1;
        int i = from;
        while (i < length) {
            char c = text.charAt(i);
            if (!multiline && c == '\n') return i;
            if (c == '{') depth++;
            if (c == '}' && --depth == 0) return i + 1;
            i++;
        }
        return i;
    }

    /** Reads a Kotlin {@code `quoted-name`}, which is one identifier whatever it contains. */
    private int quotedName(int start) {
        int i = start + 1;
        while (i < length && text.charAt(i) != '`' && text.charAt(i) != '\n') i++;
        boolean closed = i < length && text.charAt(i) == '`';
        int contentEnd = i;
        if (!closed) {
            // Left open: the name is as far as characters a name can hold go.
            contentEnd = start + 1;
            while (contentEnd < length && (isWordPart(text.charAt(contentEnd))
                    || text.charAt(contentEnd) == '-' || text.charAt(contentEnd) == '.')) {
                contentEnd++;
            }
        }
        int end = closed ? contentEnd + 1 : contentEnd;
        tokens.add(new Token(IDENT, start, end, text.substring(start + 1, contentEnd)));
        if (caret > start && caret <= contentEnd) {
            scan.backtick = true;
            scan.prefix = text.substring(start + 1, caret);
            scan.prefixStart = start;
            int rest = caret;
            while (rest < length && isWordPart(text.charAt(rest))) rest++;
            scan.suffixLength = rest - caret;
        }
        return end;
    }

    // ── Blocks and statements ───────────────────────────────────────────────

    private void structure() {
        List<Frame> stack = new ArrayList<>();
        Frame root = new Frame(0, '\0', Collections.<String>emptyList(), -1);
        stack.add(root);
        int count = tokens.size();
        boolean caretWord = scan.place == Place.STRING
                || scan.prefix.length() + scan.suffixLength > 0 || scan.backtick;

        for (int i = 0; i <= count; i++) {
            if (i == scan.caretToken) snapshot(stack, i);
            if (i == count) break;
            Token t = tokens.get(i);
            // The word being typed is not part of what the script says yet.
            if (i == scan.caretToken && caretWord && t.start <= caret && t.end >= caret
                    && (t.type == IDENT || t.type == STRING)) {
                continue;
            }
            Frame top = stack.get(stack.size() - 1);
            if (t.type == NEWLINE) {
                if (continues(i, top)) continue;
                // Parentheses still open on a finished line were left open by mistake.
                while (!stack.get(stack.size() - 1).isBlock()) stack.remove(stack.size() - 1);
                finish(stack.get(stack.size() - 1), i, false);
                continue;
            }
            if (t.type != SYMBOL) continue;
            switch (t.text) {
                case ";":
                    if (top.isBlock()) finish(top, i, false);
                    break;
                case "->":
                    // What precedes the arrow names the closure's parameters.
                    if (top.isBlock()) top.statementStart = i + 1;
                    break;
                case "{": {
                    List<String> segments = headSegments(top.statementStart, i);
                    if (top.isBlock()) {
                        record(top, top.statementStart, i, true);
                        top.holdsCaret = false;
                    }
                    Frame frame = new Frame(nextFrameId++, '{', segments, i);
                    stack.add(frame);
                    scan.blocks.add(chainOf(stack));
                    break;
                }
                case "}": {
                    while (!stack.get(stack.size() - 1).isBlock()) stack.remove(stack.size() - 1);
                    Frame closing = stack.get(stack.size() - 1);
                    finish(closing, i, false);
                    if (closing.open == '{') stack.remove(stack.size() - 1);
                    Frame outer = stack.get(stack.size() - 1);
                    outer.statementStart = i + 1;
                    outer.holdsCaret = false;
                    break;
                }
                case "(":
                case "[":
                    stack.add(new Frame(nextFrameId++, t.text.charAt(0), top.segments, i));
                    break;
                case ")":
                    if (top.open == '(') stack.remove(stack.size() - 1);
                    break;
                case "]":
                    if (top.open == '[') stack.remove(stack.size() - 1);
                    break;
                case ",":
                    if (!top.isBlock()) top.statementStart = i + 1;
                    break;
                default:
                    break;
            }
        }
        for (int i = stack.size() - 1; i >= 0; i--) {
            if (stack.get(i).isBlock()) finish(stack.get(i), count, false);
        }
    }

    /** Whether the statement before the line break at {@code index} goes on after it. */
    private boolean continues(int index, Frame top) {
        // Inside parentheses the opening one, or a comma, may itself end the line.
        boolean hasBefore = top.isBlock() ? index - 1 >= top.statementStart : index >= 1;
        if (hasBefore) {
            Token before = tokens.get(index - 1);
            if (before.type == SYMBOL && CONTINUES_AFTER.contains(before.text)) return true;
        } else if (top.isBlock()) {
            return false;
        }
        int next = index + 1;
        while (next < tokens.size() && tokens.get(next).type == NEWLINE) next++;
        if (next >= tokens.size()) return false;
        Token after = tokens.get(next);
        if (after.type != SYMBOL) return false;
        if (CONTINUES_BEFORE.contains(after.text)) return true;
        return !top.isBlock() && (after.is(")") || after.is("]") || after.is(","));
    }

    private void finish(Frame frame, int end, boolean block) {
        record(frame, frame.statementStart, end, block);
        frame.statementStart = end + 1;
        frame.holdsCaret = false;
    }

    private List<String> chainOf(List<Frame> stack) {
        List<String> chain = new ArrayList<>();
        for (Frame f : stack) {
            if (f.open == '{') chain.addAll(f.segments);
        }
        return chain;
    }

    /** Remembers where the caret is, at the moment the walk reaches it. */
    private void snapshot(List<Frame> stack, int index) {
        int blockIndex = stack.size() - 1;
        while (!stack.get(blockIndex).isBlock()) blockIndex--;
        Frame block = stack.get(blockIndex);
        block.holdsCaret = true;
        scan.frame = block.id;
        scan.chain = chainOf(stack);
        scan.statement = significant(block.statementStart, index);
        List<String> callees = new ArrayList<>();
        for (int i = blockIndex + 1; i < stack.size(); i++) {
            Frame f = stack.get(i);
            callees.add(f.open == '[' ? "[" : calleeOf(f.openToken));
        }
        scan.callees = callees;
        scan.startsLine = index == 0 || tokens.get(index - 1).type == NEWLINE;
    }

    /** The name in front of an opening parenthesis; empty when there is none. */
    private String calleeOf(int openToken) {
        int k = openToken - 1;
        if (k >= 0 && tokens.get(k).is(">")) {
            // Kotlin type arguments: named<Test>("test").
            while (k >= 0 && !tokens.get(k).is("<")) k--;
            k--;
        }
        return k >= 0 && tokens.get(k).type == IDENT ? tokens.get(k).text : "";
    }

    private List<Token> significant(int from, int to) {
        List<Token> out = new ArrayList<>();
        for (int i = Math.max(0, from); i < to && i < tokens.size(); i++) {
            if (tokens.get(i).type != NEWLINE) out.add(tokens.get(i));
        }
        return out;
    }

    /** Notes what a finished statement is, and what it declares. */
    private void record(Frame frame, int from, int to, boolean block) {
        if (frame.holdsCaret) return;
        List<Token> s = significant(from, to);
        if (s.isEmpty() || s.get(0).type != IDENT) return;
        Token head = s.get(0);
        Form form;
        if (s.size() == 1) {
            form = block ? Form.BLOCK : Form.BARE;
        } else {
            Token second = s.get(1);
            if (second.is("=") || second.is("+=")) form = Form.ASSIGN;
            else if (second.is("(")) form = Form.CALL;
            else if (second.is(".")) form = Form.DOTTED;
            else form = Form.SPACE;
        }
        String firstString = null;
        for (Token t : s) {
            if (t.type == STRING) {
                firstString = t.text;
                break;
            }
        }
        scan.statements.add(new Statement(frame.id, head.text, form, firstString));
        declarations(frame, s);
    }

    private void declarations(Frame frame, List<Token> s) {
        int offset = s.get(0).start;
        int at = 0;
        while (at < s.size() && s.get(at).type == IDENT && MODIFIERS.contains(s.get(at).text)) at++;
        if (at + 1 >= s.size()) {
            return;
        }
        Token first = s.get(at);
        Token second = s.get(at + 1);
        Token third = at + 2 < s.size() ? s.get(at + 2) : null;

        if (first.isWord("task")) {
            // task name { }, task name(type: Copy) { }, task('name') { }
            Token name = second.is("(") ? third : second;
            if (name != null && (name.type == IDENT || name.type == STRING)) {
                scan.declared.add(new Declared(Declared.Kind.TASK, name.text, "", offset));
            }
            return;
        }
        if (first.isWord("fun") && second.type == IDENT) {
            scan.declared.add(new Declared(Declared.Kind.FUNCTION, second.text, "", offset));
            return;
        }
        boolean keyword = first.isWord("def") || first.isWord("val") || first.isWord("var");
        // Groovy also declares with a type in front: String name = '…'.
        boolean typed = !kotlin && at > 0 || (!kotlin && first.type == IDENT && second.type == IDENT
                && third != null && third.is("=") && !CONTROL.contains(first.text)
                && !first.isWord("return"));
        if ((keyword || typed) && second.type == IDENT) {
            if (third != null && third.is("(")) {
                if (!kotlin) scan.declared.add(
                        new Declared(Declared.Kind.FUNCTION, second.text, "", offset));
                return;
            }
            scan.declared.add(new Declared(Declared.Kind.VARIABLE, second.text,
                    literalAfterAssign(s, at + 2), offset));
            // val name by tasks.registering { … } declares a task of that name too.
            if (third != null && third.isWord("by") && containsWord(s, "tasks")) {
                scan.declared.add(new Declared(Declared.Kind.TASK, second.text, "", offset));
            }
            return;
        }

        boolean inExtra = !frame.segments.isEmpty()
                && frame.segments.get(frame.segments.size() - 1).equals("ext") && frame.open == '{';
        if (inExtra && second.is("=")) {
            scan.declared.add(new Declared(Declared.Kind.EXTRA, first.text,
                    literalAfterAssign(s, at + 1), offset));
            return;
        }
        for (int i = 0; i < s.size(); i++) {
            Token t = s.get(i);
            Token n1 = i + 1 < s.size() ? s.get(i + 1) : null;
            Token n2 = i + 2 < s.size() ? s.get(i + 2) : null;
            Token n3 = i + 3 < s.size() ? s.get(i + 3) : null;
            if ((t.isWord("ext") || t.isWord("extra")) && n1 != null && n2 != null) {
                // ext.name = …, ext.set('name', …), extra["name"] = …
                if (n1.is(".") && n2.type == IDENT && n3 != null && n3.is("=")) {
                    scan.declared.add(new Declared(Declared.Kind.EXTRA, n2.text,
                            literalAfterAssign(s, i + 3), offset));
                    return;
                }
                if (n1.is(".") && n2.isWord("set") && i + 4 < s.size()
                        && s.get(i + 4).type == STRING) {
                    scan.declared.add(new Declared(Declared.Kind.EXTRA, s.get(i + 4).text, "", offset));
                    return;
                }
                if (n1.is("[") && n2.type == STRING) {
                    scan.declared.add(new Declared(Declared.Kind.EXTRA, n2.text, "", offset));
                    return;
                }
            }
            if (inExtra && i == 0 && t.isWord("set") && n1 != null && n1.is("(")
                    && n2 != null && n2.type == STRING) {
                scan.declared.add(new Declared(Declared.Kind.EXTRA, n2.text, "", offset));
                return;
            }
            if (t.isWord("register") || t.isWord("create")) {
                boolean onTasks = i >= 2 && s.get(i - 1).is(".") && s.get(i - 2).isWord("tasks");
                boolean inTasks = i == 0 && !frame.segments.isEmpty()
                        && frame.segments.get(frame.segments.size() - 1).equals("tasks");
                if (!onTasks && !inTasks) continue;
                int k = i + 1;
                if (k < s.size() && s.get(k).is("<")) {
                    while (k < s.size() && !s.get(k).is(">")) k++;
                    k++;
                }
                if (k + 1 < s.size() && s.get(k).is("(") && s.get(k + 1).type == STRING) {
                    scan.declared.add(new Declared(Declared.Kind.TASK, s.get(k + 1).text, "", offset));
                }
                return;
            }
        }
    }

    private static boolean containsWord(List<Token> s, String word) {
        for (Token t : s) {
            if (t.isWord(word)) return true;
        }
        return false;
    }

    /** {@code = 'literal'} at {@code index}, when that is all that follows; as written. */
    private static String literalAfterAssign(List<Token> s, int index) {
        if (index + 2 != s.size() || !s.get(index).is("=")) return "";
        Token value = s.get(index + 1);
        if (value.type == STRING) return value.quote + value.text + value.quote;
        return value.type == NUMBER ? value.text : "";
    }

    // ── The name of a block ─────────────────────────────────────────────────

    /**
     * Turns what is written in front of a {@code {} into the blocks it opens.
     *
     * <p>{@code android.defaultConfig} opens two, {@code if (x)} opens none, and
     * {@code tasks.named<Test>("test")} opens {@code tasks} and then
     * {@code test}: for the engine these are all the same thing as the nested
     * spelling, and making them so here is what lets it stay simple.</p>
     */
    private List<String> headSegments(int from, int to) {
        List<Token> head = significant(from, to);
        // Only the expression the block is attached to: after "x =", "val x by", "return".
        int depth = 0;
        int cut = 0;
        String declaredName = null;
        for (int i = 0; i < head.size(); i++) {
            Token t = head.get(i);
            if (t.is("(") || t.is("[")) depth++;
            else if (t.is(")") || t.is("]")) depth--;
            else if (depth == 0 && (t.is("=") || t.isWord("by") || t.isWord("return"))) {
                cut = i + 1;
                declaredName = t.isWord("by") && i > 0 && head.get(i - 1).type == IDENT
                        ? head.get(i - 1).text : null;
            }
        }
        if (cut > 0) head = head.subList(cut, head.size());
        if (head.isEmpty()) return Collections.singletonList(ANONYMOUS);

        Token first = head.get(0);
        if (first.type != IDENT) return Collections.singletonList(ANONYMOUS);
        if (CONTROL.contains(first.text)) return Collections.emptyList();
        if (first.isWord("task") && head.size() > 1) {
            Token name = head.get(1).is("(") && head.size() > 2 ? head.get(2) : head.get(1);
            boolean named = name.type == IDENT || name.type == STRING;
            return Arrays.asList("tasks", named ? name.text : ANY);
        }
        if (cut == 0 && DECLARING.contains(first.text)) return Collections.singletonList(ANONYMOUS);

        List<String> segments = new ArrayList<>();
        int k = 0;
        while (true) {
            if (k >= head.size() || head.get(k).type != IDENT) {
                return Collections.singletonList(ANONYMOUS);
            }
            String name = head.get(k++).text;
            String typeArgument = null;
            String stringArgument = null;
            String wordArgument = null;
            if (k < head.size() && head.get(k).is("<")) {
                while (k < head.size() && !head.get(k).is(">")) {
                    if (head.get(k).type == IDENT) typeArgument = head.get(k).text;
                    k++;
                }
                k++;
            }
            if (k < head.size() && head.get(k).is("(")) {
                int open = k;
                int nesting = 0;
                for (; k < head.size(); k++) {
                    Token t = head.get(k);
                    if (t.is("(") || t.is("[")) nesting++;
                    else if (t.is(")") || t.is("]")) {
                        if (--nesting == 0) break;
                    } else if (nesting == 1) {
                        if (t.type == STRING && stringArgument == null) stringArgument = t.text;
                        // The last word before a comma or the end is a class: Copy, Test::class.
                        if (t.type == IDENT && !t.isWord("class") && !t.isWord("java")
                                && (k == open + 1 || head.get(k - 1).is(","))) {
                            wordArgument = t.text;
                        }
                    }
                }
                k++;
            }
            String indexed = null;
            while (k < head.size() && head.get(k).is("[")) {
                for (; k < head.size() && !head.get(k).is("]"); k++) {
                    if (head.get(k).type == STRING) indexed = head.get(k).text;
                }
                k++;
            }

            String type = typeArgument != null ? typeArgument : wordArgument;
            if (ELEMENT_BY_NAME.contains(name)) {
                if (stringArgument != null) segments.add(stringArgument);
                else if (declaredName != null) segments.add(declaredName);
                else segments.add(taskOfType(type));
            } else if (name.equals("withType")) {
                segments.add(taskOfType(type));
            } else if (name.equals("configure") || name.equals("the") || name.equals("getByType")) {
                String extension = extensionOfType(type);
                segments.add(extension != null ? extension : ANONYMOUS);
            } else if (EVERY_ELEMENT.contains(name)) {
                segments.add(ANY);
            } else if (TRANSPARENT.contains(name) && !segments.isEmpty()) {
                // android.apply { } still configures android.
            } else {
                segments.add(name);
            }
            if (indexed != null) segments.add(indexed);

            if (k >= head.size()) return segments;
            if (!head.get(k).is(".")) return Collections.singletonList(ANONYMOUS);
            k++;
        }
    }

    /** The task a type stands for when every task of that type is configured. */
    private static String taskOfType(@Nullable String type) {
        if (type == null) return ANY;
        switch (type) {
            case "Test": return "test";
            case "Jar": return "jar";
            case "JavaCompile": return "compileJava";
            case "KotlinCompile": return "compileKotlin";
            case "Javadoc": return "javadoc";
            case "JavaExec": return "run";
            case "Wrapper": return "wrapper";
            default: return ANY;
        }
    }

    /** The block an extension type is configured by: {@code configure<JavaPluginExtension> { }}. */
    @Nullable
    private static String extensionOfType(@Nullable String type) {
        if (type == null) return null;
        switch (type) {
            case "JavaPluginExtension": return "java";
            case "JavaApplication": return "application";
            case "KotlinJvmProjectExtension":
            case "KotlinAndroidProjectExtension":
            case "KotlinProjectExtension": return "kotlin";
            case "ApplicationExtension":
            case "LibraryExtension":
            case "BaseAppModuleExtension":
            case "BaseExtension":
            case "CommonExtension":
            case "AppExtension": return "android";
            case "PublishingExtension": return "publishing";
            case "SourceSetContainer": return "sourceSets";
            case "SigningExtension": return "signing";
            default: return null;
        }
    }
}
