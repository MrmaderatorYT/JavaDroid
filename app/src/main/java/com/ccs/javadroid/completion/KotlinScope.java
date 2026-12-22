package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinLexer.Kind;
import com.ccs.javadroid.completion.KotlinLexer.Lexed;
import com.ccs.javadroid.completion.KotlinLexer.Token;
import com.ccs.javadroid.completion.KotlinSourceParser.KtCallable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;
import com.ccs.javadroid.completion.KotlinSourceParser.KtFile;
import com.ccs.javadroid.completion.KotlinSourceParser.Param;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where the caret is in a Kotlin file, and what can be seen from there.
 *
 * <p>Two questions are answered, and everything the engine suggests follows
 * from them. What kind of place is this — after a dot, at the start of a
 * statement, where a type is expected, where a name is being made up, inside
 * a string? And which declarations reach it: the classes and functions the
 * caret is inside, their parameters, and the locals declared above it in
 * blocks that are still open.</p>
 *
 * <p>The scan works outward from the caret through the brackets that are
 * still open around it, so its cost does not depend on how much code there is
 * in blocks that were already closed.</p>
 */
final class KotlinScope {

    enum Place {
        /** Comment, string, number: nothing to suggest. */
        NONE,
        /** After {@code .} or {@code ?.}. */
        MEMBER,
        /** After {@code ::}. */
        CALLABLE_REFERENCE,
        /** In an {@code import} line. */
        IMPORT,
        /** After {@code @}. */
        ANNOTATION,
        /** Where only a type can stand: after a colon, {@code is}, {@code as}. */
        TYPE,
        /** A name is being invented: after {@code val}, {@code fun}, {@code class}. */
        NAME,
        /** A statement or an expression. */
        CODE,
        /** Where a member of a class is declared. */
        CLASS_BODY,
        /** Where a top-level declaration starts. */
        TOP_LEVEL
    }

    /** A local variable, a parameter, or the parameter of a lambda. */
    static final class Variable {
        final String name;
        boolean parameter;
        @Nullable String declaredType;
        /** Tokens of the initializer, when the type has to come from it. */
        int initFrom = -1;
        int initTo = -1;
        /** For {@code val (a, b) = …}: which component of the initializer this is. */
        int component = -1;
        /** Declared in {@code for (x in …)}: the type is that of the elements. */
        boolean loopElement;
        /** Declared with {@code by}: the type is what the delegate holds. */
        boolean delegated;
        /** For a lambda's parameter: the lambda's opening brace, and which parameter. */
        int lambdaOpen = -1;
        int lambdaParam;
        /** Index of the token that names it; -1 for an implicit one. */
        int nameIndex = -1;
        /** The typing context the variable belongs to; set by whoever owns it. */
        @Nullable Object home;

        Variable(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** A bracket that is still open at the caret. */
    static final class Frame {
        enum Kind { CLASS, FUNCTION, LAMBDA, BLOCK, WHEN, GROUP }

        final Kind kind;
        final int open;
        @Nullable KtClass type;
        @Nullable KtCallable function;

        Frame(Kind kind, int open) {
            this.kind = kind;
            this.open = open;
        }

        boolean isBrace() {
            return kind != Kind.GROUP;
        }
    }

    final Lexed lx;
    final KtFile file;
    private final CharSequence source;

    Place place = Place.NONE;
    String prefix = "";
    int prefixStart;
    int suffixLength;
    /** Index of the first token at or after the prefix. */
    int limit;
    /** Index of the last token before the prefix; -1 when there is none. */
    int prev = -1;

    /** After a dot: the tokens of the expression before it, as [from, to). */
    int receiverFrom = -1;
    int receiverTo = -1;
    String importQualifier = "";

    final List<Variable> variables = new ArrayList<>();
    final List<KtCallable> localFunctions = new ArrayList<>();
    final List<KtClass> localClasses = new ArrayList<>();
    /** Outermost first. */
    final List<Frame> frames = new ArrayList<>();
    /** The innermost function the caret is in, when there is one. */
    @Nullable KtCallable enclosingFunction;
    /** The function whose expression body, written after {@code =}, the caret is in. */
    @Nullable KtCallable expressionFunction;

    /** In {@link Place#CODE}: a statement may begin here. */
    boolean statementStart;
    /** The statement begins a branch of a {@code when}. */
    boolean whenBranch;
    /** An {@code else} may follow: a block of an {@code if} was just closed, or an {@code if} has no else yet. */
    boolean afterIf;
    /** {@code catch} or {@code finally} may follow. */
    boolean afterTry;
    /** The token before the caret ends an expression, so an infix word may follow. */
    boolean operandBefore;
    /** In a declaration place: the modifiers already written in front of the caret. */
    Set<String> modifiersTyped = Collections.emptySet();
    /** In {@link Place#NAME}: a parameter of a function or constructor is being named. */
    boolean parameterList;
    /** … and the list is a primary constructor's, where {@code val} and {@code var} belong. */
    boolean constructorParameters;

    private final Map<Integer, KtClass> classAtBody = new HashMap<>();
    private final Map<Integer, KtCallable> functionAtBody = new HashMap<>();

    private KotlinScope(CharSequence source, Lexed lx, KtFile file) {
        this.source = source;
        this.lx = lx;
        this.file = file;
    }

    @NonNull
    static KotlinScope analyze(@NonNull CharSequence source, int caret, @NonNull Lexed lx,
                               @NonNull KtFile file) {
        KotlinScope s = new KotlinScope(source, lx, file);
        int n = source.length();
        caret = Math.max(0, Math.min(caret, n));
        int start = caret;
        while (start > 0 && KotlinLexer.isIdentifierPart(source.charAt(start - 1))) start--;
        int end = caret;
        while (end < n && KotlinLexer.isIdentifierPart(source.charAt(end))) end++;
        s.prefix = source.subSequence(start, caret).toString();
        s.prefixStart = start;
        s.suffixLength = end - caret;
        s.limit = lx.firstAtOrAfter(start);
        s.prev = s.limit - 1;

        if (lx.inComment(caret)) return s;
        // A number, or the suffix of one: 12, 0xFF, 1e5, 10L.
        if (!s.prefix.isEmpty() && Character.isDigit(s.prefix.charAt(0))) return s;
        for (int i = Math.max(0, s.limit - 1); i <= s.limit && i < lx.tokens.size(); i++) {
            if (insideLiteral(lx, i, caret)) return s;
        }

        try {
            s.indexDeclarations();
            s.findFrames();
            s.classify();
        } catch (RuntimeException broken) {
            // Code too mangled to place the caret in; better no list than a wrong one.
            s.place = Place.NONE;
        }
        return s;
    }

    private static boolean insideLiteral(Lexed lx, int index, int caret) {
        Token tok = lx.at(index);
        if (tok.kind == Kind.CHAR) {
            return caret > tok.start && (tok.closesString ? caret < tok.end : caret <= tok.end);
        }
        if (tok.kind != Kind.STRING) return false;
        if (tok.opensString) {
            if (caret <= tok.start) return false;
        } else {
            if (caret < tok.start) return false;
            // The empty piece after an expression that was never closed is not
            // text: in "${user.na the caret is still in the expression.
            if (tok.start == tok.end && lx.at(index - 1).kind != Kind.TEMPLATE_CLOSE) return false;
        }
        return tok.closesString ? caret < tok.end : caret <= tok.end;
    }

    @Nullable
    Frame innermost() {
        return frames.isEmpty() ? null : frames.get(frames.size() - 1);
    }

    /** The innermost frame that is a block, a body or a lambda rather than parentheses. */
    @Nullable
    Frame innermostBrace() {
        for (int i = frames.size() - 1; i >= 0; i--) {
            if (frames.get(i).isBrace()) return frames.get(i);
        }
        return null;
    }

    /** The class whose body the caret is most directly in, or null. */
    @Nullable
    KtClass innermostClass() {
        for (int i = frames.size() - 1; i >= 0; i--) {
            if (frames.get(i).kind == Frame.Kind.CLASS) return frames.get(i).type;
        }
        return null;
    }

    // ── Frames ──────────────────────────────────────────────────────────────

    private void indexDeclarations() {
        for (KtClass c : file.classes) index(c);
        for (KtCallable f : file.callables) {
            if (f.bodyOpen >= 0) functionAtBody.put(f.bodyOpen, f);
        }
    }

    private void index(KtClass c) {
        if (c.bodyOpen >= 0) classAtBody.put(c.bodyOpen, c);
        for (KtCallable m : c.members) {
            if (m.bodyOpen >= 0) functionAtBody.put(m.bodyOpen, m);
        }
        if (c.local) {
            for (KtClass nested : c.nested) index(nested);
        }
    }

    /**
     * Finds the brackets open at the caret, then reads each one's contents up
     * to the next: what a frame declares has to be known before the frame
     * inside it can be understood.
     */
    private void findFrames() {
        List<Integer> openers = new ArrayList<>();                 // innermost first
        int i = limit - 1;
        while (i >= 0) {
            Token tok = lx.at(i);
            int m = lx.match[i];
            boolean closer = tok.is(")") || tok.is("]") || tok.is("}") || tok.kind == Kind.TEMPLATE_CLOSE;
            if (closer && m >= 0) {
                i = m - 1;
                continue;
            }
            boolean opener = tok.is("(") || tok.is("[") || tok.is("{") || tok.kind == Kind.TEMPLATE_OPEN;
            if (opener && (m < 0 || m >= limit) && !abandoned(i)) openers.add(i);
            i--;
        }
        Collections.reverse(openers);
        for (int k = 0; k < openers.size(); k++) {
            int open = openers.get(k);
            int next = k + 1 < openers.size() ? openers.get(k + 1) : limit;
            Frame frame = frame(open);
            frames.add(frame);
            if (frame.kind == Frame.Kind.CLASS) continue;         // a class body holds members, not locals
            if (frame.kind == Frame.Kind.GROUP && isDeclarationParameters(open)) continue;
            scan(open + 1, next);
        }
        expressionBodyParameters();
    }

    /**
     * Whether a bracket that was never closed should be ignored: one left
     * behind on an earlier line must not make everything below it look like
     * the inside of a call.
     */
    private boolean abandoned(int open) {
        Token tok = lx.at(open);
        if (lx.match[open] >= 0 || tok.is("{")) return false;
        boolean template = tok.kind == Kind.TEMPLATE_OPEN;
        for (int i = open + 1; i < limit; i++) {
            Token later = lx.at(i);
            if (!later.newlineBefore) continue;
            if (template) return true;
            if (later.is("val") || later.is("var") || later.is("fun") || later.is("class")
                    || later.is("interface") || later.is("return") || later.is("for")
                    || later.is("while") || later.is("import") || later.is("package")) {
                return true;
            }
        }
        return false;
    }

    private Frame frame(int open) {
        Token tok = lx.at(open);
        if (!tok.is("{")) return new Frame(Frame.Kind.GROUP, open);

        KtClass type = classAtBody.get(open);
        if (type == null) type = objectExpressionAt(open);
        if (type != null) {
            Frame frame = new Frame(Frame.Kind.CLASS, open);
            frame.type = type;
            return frame;
        }
        KtCallable function = functionAtBody.get(open);
        if (function != null) {
            Frame frame = new Frame(Frame.Kind.FUNCTION, open);
            frame.function = function;
            enclosingFunction = function;
            for (Param p : function.params) {
                Variable v = new Variable(p.name);
                v.parameter = true;
                v.declaredType = p.type;
                variables.add(v);
            }
            return frame;
        }
        Token before = lx.at(open - 1);
        if (open == 0) return new Frame(Frame.Kind.BLOCK, open);
        if (before.is("else") || before.is("try") || before.is("finally") || before.is("do")
                || before.is("init") || before.is("->")) {
            return new Frame(Frame.Kind.BLOCK, open);
        }
        if (before.is("when")) return new Frame(Frame.Kind.WHEN, open);
        if (before.is(")") && lx.match[open - 1] > 0) {
            Token head = lx.at(lx.match[open - 1] - 1);
            if (head.is("when")) return new Frame(Frame.Kind.WHEN, open);
            if (head.is("if") || head.is("while") || head.is("for") || head.is("catch")
                    || head.is("constructor") || head.is("get") || head.is("set")) {
                return new Frame(Frame.Kind.BLOCK, open);
            }
        }
        Frame lambda = new Frame(Frame.Kind.LAMBDA, open);
        lambdaParameters(lx, open, limit, variables);
        return lambda;
    }

    /**
     * The anonymous class whose body opens at {@code open}, when what stands
     * before the brace is {@code object : Supertype(...)}.
     */
    @Nullable
    private KtClass objectExpressionAt(int open) {
        int i = open - 1;
        while (i >= 0) {
            Token tok = lx.at(i);
            if (tok.is("object")) {
                if (i > 0 && lx.at(i - 1).is("companion")) return null;
                KtClass parsed = KotlinSourceParser.localClassAt(source, lx, i, file);
                if (parsed == null || parsed.bodyOpen != open) return null;
                localClasses.add(parsed);
                index(parsed);
                return parsed;
            }
            if (tok.is(")") && lx.match[i] >= 0) {
                i = lx.match[i] - 1;
                continue;
            }
            if (tok.isName() || tok.is(".") || tok.is(",") || tok.is(":") || tok.is("<") || tok.is(">")
                    || tok.is("?")) {
                i--;
                continue;
            }
            return null;
        }
        return null;
    }

    /**
     * Reads the parameters of the lambda that opens at {@code open}: the names
     * before its arrow, or the implicit {@code it} when there is no arrow.
     */
    static void lambdaParameters(@NonNull Lexed lx, int open, int limit, @NonNull List<Variable> out) {
        int arrow = lambdaArrow(lx, open);
        if (arrow < 0 || arrow >= limit) {
            if (arrow >= 0) return;                      // the caret is among the parameters
            Variable it = new Variable("it");
            it.parameter = true;
            it.lambdaOpen = open;
            out.add(it);
            return;
        }
        int index = 0;
        for (int i = open + 1; i < arrow; i++) {
            Token tok = lx.at(i);
            if (tok.is(",")) {
                index++;
            } else if (tok.is("(") && lx.match[i] > i) {
                // Destructured in place: { (key, value) -> … }
                int component = 0;
                for (int k = i + 1; k < lx.match[i]; k++) {
                    Token inner = lx.at(k);
                    if (inner.is(",")) component++;
                    else if (inner.isName() && !lx.at(k - 1).is(":")) {
                        Variable v = new Variable(inner.text);
                        v.parameter = true;
                        v.lambdaOpen = open;
                        v.lambdaParam = index;
                        v.component = component;
                        out.add(v);
                    }
                }
                i = lx.match[i];
            } else if (tok.isName()) {
                Variable v = new Variable(tok.text);
                v.parameter = true;
                v.lambdaOpen = open;
                v.lambdaParam = index;
                if (lx.at(i + 1).is(":")) {
                    int typeEnd = KotlinSourceParser.typeEnd(lx, i + 2, arrow);
                    v.declaredType = KotlinSourceParser.typeText(lx.tokens, i + 2, typeEnd);
                    i = typeEnd - 1;
                }
                out.add(v);
            }
        }
    }

    /** Index of the arrow that ends the parameter list of the lambda at {@code open}, or -1. */
    static int lambdaArrow(@NonNull Lexed lx, int open) {
        int close = lx.match[open] > open ? lx.match[open] : lx.tokens.size() - 1;
        for (int i = open + 1; i < close; i++) {
            Token tok = lx.at(i);
            if (tok.is("->")) return i;
            if (tok.is("(")) {
                if (lx.match[i] < i) return -1;
                i = lx.match[i];
                continue;
            }
            if (!(tok.isName() || tok.is(",") || tok.is(":") || tok.is("?") || tok.is("<")
                    || tok.is(">") || tok.is(".") || tok.is("*"))) {
                return -1;
            }
        }
        return -1;
    }

    // ── Declarations inside a frame ─────────────────────────────────────────

    /** Reads what is declared directly in tokens {@code from..to} and still visible at the caret. */
    private void scan(int from, int to) {
        int i = from;
        while (i < to) {
            Token tok = lx.at(i);
            Token before = lx.at(i - 1);
            boolean keywordPlace = i == 0 || !(before.is(".") || before.is("?.") || before.is("::"));
            if (tok.isIdentifier() && keywordPlace) {
                if (tok.is("val") || tok.is("var")) {
                    int[] next = new int[1];
                    List<Variable> declared = localDeclaration(lx, i, lx.tokens.size() - 1, next);
                    for (Variable v : declared) {
                        // A variable is not in scope inside its own initializer. One that ends
                        // right where the caret's word starts ended on the line before it.
                        boolean typing = v.initFrom >= 0 && limit >= v.initFrom && limit < v.initTo;
                        if (!typing && v.nameIndex < limit) variables.add(v);
                    }
                    i = Math.max(next[0], i + 1);
                    continue;
                }
                if (tok.is("fun")) {
                    i = localFunction(i);
                    continue;
                }
                if (tok.is("for") && lx.at(i + 1).is("(")) {
                    loopVariables(i + 1);
                } else if (tok.is("catch") && lx.at(i + 1).is("(")) {
                    catchParameter(i + 1);
                } else if (tok.is("when") && lx.at(i + 1).is("(")
                        && (lx.at(i + 2).is("val") || lx.at(i + 2).is("var"))) {
                    whenSubject(i + 1);
                    i += 3;
                    continue;
                } else if (tok.is("class") || tok.is("interface")
                        || tok.is("object") && (lx.at(i + 1).is(":") || lx.at(i + 1).is("{")
                        || lx.at(i + 1).isName())) {
                    int next = localClass(i);
                    if (next > i) {
                        i = next;
                        continue;
                    }
                }
            }
            // A group that closed before the caret holds nothing the caret can see.
            int m = lx.match[i];
            if (m > i && m < limit) {
                // … except the header of a loop, which was read above.
                i = m + 1;
                continue;
            }
            i++;
        }
    }

    /**
     * Reads {@code val name: Type = init} or {@code val (a, b) = init} at
     * {@code i}. {@code next} receives where scanning should go on, which is
     * inside the initializer: it may hold the lambda the caret is in.
     */
    @NonNull
    static List<Variable> localDeclaration(@NonNull Lexed lx, int i, int end, @NonNull int[] next) {
        List<Variable> out = new ArrayList<>();
        int j = i + 1;
        if (lx.at(j).is("(")) {
            int close = lx.match[j];
            if (close < j) {
                next[0] = j + 1;
                return out;
            }
            int component = 0;
            for (int k = j + 1; k < close; k++) {
                Token tok = lx.at(k);
                if (tok.is(",")) {
                    component++;
                } else if (tok.isName() && !lx.at(k - 1).is(":")) {
                    Variable v = new Variable(tok.text);
                    v.component = component;
                    v.nameIndex = k;
                    out.add(v);
                }
            }
            j = close + 1;
        } else if (lx.at(j).isName() && !lx.at(j).newlineBefore) {
            Variable v = new Variable(lx.at(j).text);
            v.nameIndex = j;
            out.add(v);
            j++;
            if (lx.at(j).is(":")) {
                int typeEnd = KotlinSourceParser.typeEnd(lx, j + 1, end);
                String type = KotlinSourceParser.typeText(lx.tokens, j + 1, typeEnd);
                if (!type.isEmpty()) v.declaredType = type;
                j = typeEnd;
            }
        } else {
            next[0] = j;
            return out;
        }
        if (lx.at(j).is("=") || lx.at(j).is("by")) {
            boolean delegated = lx.at(j).is("by");
            int from = j + 1;
            int to = lx.expressionEnd(from, end);
            for (Variable v : out) {
                v.initFrom = from;
                v.initTo = to;
                v.delegated = delegated;
            }
            j = from;
        }
        next[0] = j;
        return out;
    }

    private int localFunction(int i) {
        KtCallable f = KotlinSourceParser.functionAt(source, lx, i, file);
        if (f == null) return i + 1;
        if (f.nameIndex < limit) localFunctions.add(f);
        if (f.bodyOpen >= 0) {
            functionAtBody.put(f.bodyOpen, f);
            int close = lx.match[f.bodyOpen];
            return close >= 0 && close < limit ? close + 1 : f.bodyOpen;
        }
        if (f.expressionBody && limit >= f.initFrom && limit <= f.initTo) {
            addParameters(f);
            return f.initFrom;
        }
        return Math.max(i + 1, f.end);
    }

    private void addParameters(KtCallable f) {
        enclosingFunction = f;
        expressionFunction = f;
        for (Param p : f.params) {
            Variable v = new Variable(p.name);
            v.parameter = true;
            v.declaredType = p.type;
            variables.add(v);
        }
    }

    private int localClass(int i) {
        KtClass c = KotlinSourceParser.localClassAt(source, lx, i, file);
        if (c == null) return i;
        if (c.nameIndex >= limit) return i + 1;
        localClasses.add(c);
        index(c);
        if (c.bodyOpen < 0) return i + 1;
        int close = lx.match[c.bodyOpen];
        return close >= 0 && close < limit ? close + 1 : c.bodyOpen;
    }

    /** {@code for (x in xs)}, {@code for ((a, b) in pairs)}, {@code for (x: T in xs)}. */
    private void loopVariables(int open) {
        int close = lx.match[open];
        if (close < 0 || limit <= close || limit > bodyEnd(close)) return;
        int in = -1;
        for (int k = open + 1; k < close; k++) {
            if (lx.match[k] > k) {
                k = lx.match[k];
                continue;
            }
            if (lx.at(k).is("in")) {
                in = k;
                break;
            }
        }
        if (in < 0) return;
        int component = lx.at(open + 1).is("(") ? 0 : -1;
        for (int k = open + 1; k < in; k++) {
            Token tok = lx.at(k);
            if (tok.is(",")) {
                component++;
            } else if (tok.isName() && !lx.at(k - 1).is(":")) {
                Variable v = new Variable(tok.text);
                v.component = component;
                v.loopElement = true;
                v.initFrom = in + 1;
                v.initTo = close;
                if (lx.at(k + 1).is(":")) {
                    int typeEnd = KotlinSourceParser.typeEnd(lx, k + 2, in);
                    v.declaredType = KotlinSourceParser.typeText(lx.tokens, k + 2, typeEnd);
                    k = typeEnd - 1;
                }
                variables.add(v);
            }
        }
    }

    private void catchParameter(int open) {
        int close = lx.match[open];
        if (close < 0 || limit <= close || limit > bodyEnd(close)) return;
        if (!lx.at(open + 1).isName() || !lx.at(open + 2).is(":")) return;
        Variable v = new Variable(lx.at(open + 1).text);
        v.parameter = true;
        v.declaredType = KotlinSourceParser.typeText(lx.tokens, open + 3, close);
        variables.add(v);
    }

    /** {@code when (val x = expression) { … }}: x is in scope in the branches. */
    private void whenSubject(int open) {
        int close = lx.match[open];
        if (close < 0 || limit <= close || limit > bodyEnd(close)) return;
        int[] next = new int[1];
        for (Variable v : localDeclaration(lx, open + 1, close, next)) {
            if (v.initTo > close) v.initTo = close;
            variables.add(v);
        }
    }

    /** Index of the last token of the body that follows the header closed at {@code close}. */
    private int bodyEnd(int close) {
        int size = lx.tokens.size() - 1;
        if (lx.at(close + 1).is("{")) {
            int m = lx.match[close + 1];
            return m >= 0 ? m : size;
        }
        return lx.expressionEnd(close + 1, size);
    }

    /**
     * A function written as {@code fun f(a: Int) = …} has no body brace to
     * make a frame of, yet its parameters are in scope in the expression.
     */
    private void expressionBodyParameters() {
        KtClass type = innermostClass();
        List<KtCallable> candidates = type != null ? type.members : file.callables;
        for (KtCallable f : candidates) {
            if (f.isFunction() && f.expressionBody && limit >= f.initFrom && limit <= f.initTo) {
                // Parameters go in front: anything declared inside the expression shadows them.
                int at = 0;
                if (enclosingFunction == null) enclosingFunction = f;
                if (expressionFunction == null) expressionFunction = f;
                for (Param p : f.params) {
                    Variable v = new Variable(p.name);
                    v.parameter = true;
                    v.declaredType = p.type;
                    variables.add(at++, v);
                }
                return;
            }
        }
    }

    // ── What kind of place ──────────────────────────────────────────────────

    private void classify() {
        if (prev < 0) {
            place = Place.TOP_LEVEL;
            return;
        }
        Token p = lx.at(prev);

        if (p.is(".") || p.is("?.")) {
            if (importLine(prev)) return;
            // A digit and a dot is a decimal on its way: 1. → 1.5
            if (p.is(".") && lx.at(prev - 1).kind == Kind.NUMBER && prefix.isEmpty()) return;
            place = Place.MEMBER;
            receiverTo = prev;
            receiverFrom = prev >= 1 ? receiverStart(lx, prev - 1) : prev;
            return;
        }
        if (p.is("::")) {
            place = Place.CALLABLE_REFERENCE;
            receiverTo = prev;
            boolean attached = prev >= 1 && endsOperand(lx.at(prev - 1)) && lx.at(prev - 1).end == p.start;
            receiverFrom = attached ? receiverStart(lx, prev - 1) : prev;
            return;
        }
        if (p.is("import")) {
            place = Place.IMPORT;
            return;
        }
        if (p.is("package")) return;
        if (p.is("@")) {
            Token before = lx.at(prev - 1);
            boolean label = prev >= 1 && before.end == p.start && (before.is("this") || before.is("super")
                    || before.is("return") || before.is("break") || before.is("continue"));
            if (!label) place = Place.ANNOTATION;
            return;
        }
        if (p.is("val") || p.is("var") || p.is("fun") || p.is("class") || p.is("interface")
                || p.is("object") || p.is("typealias")) {
            place = Place.NAME;
            return;
        }
        if (p.is("as") && prev >= 1 && lineStartsWith(prev, "import")) {
            place = Place.NAME;
            return;
        }

        Frame inner = innermost();
        if (inner != null && inner.kind == Frame.Kind.GROUP && lx.at(inner.open).is("(")) {
            if (isDeclarationParameters(inner.open)) {
                if (p.is("(") || p.is(",") || KotlinSourceParser.MODIFIERS.contains(p.text) && p.isIdentifier()) {
                    place = Place.NAME;
                    parameterList = true;
                    constructorParameters = isClassHeader(inner.open);
                    return;
                }
            } else if (p.is("(") && lx.at(inner.open - 1).is("for")) {
                place = Place.NAME;
                return;
            }
        }
        if (inner != null && inner.kind == Frame.Kind.LAMBDA) {
            int arrow = lambdaArrow(lx, inner.open);
            if (arrow >= limit) {
                place = Place.NAME;
                return;
            }
        }

        if (p.is(":") || p.is("is") || p.is("as") || p.is("?") && lx.at(prev - 1).is("as")
                || (p.is("<") || p.is(",")) && inTypeArguments(prev)) {
            place = Place.TYPE;
            return;
        }

        Frame brace = innermostBrace();
        boolean inGroup = inner != null && inner.kind == Frame.Kind.GROUP;
        if (brace == null || brace.kind == Frame.Kind.CLASS) {
            if (inGroup) {
                place = Place.CODE;                  // a default value, an argument of a supertype
                operandBefore = endsOperand(p);
                return;
            }
            declarationPlace(brace);
            return;
        }

        place = Place.CODE;
        boolean newLine = newlineBefore();
        if (!inGroup) {
            statementStart = p.is("{") || p.is("}") || p.is(";") || p.is("else") || p.is("try")
                    || p.is("finally") || p.is("do") || p.is("->")
                    || (newLine && !KotlinLexer.continuesLine(p))
                    || (p.is(")") && lx.match[prev] > 0 && isControlHead(lx.at(lx.match[prev] - 1)));
            whenBranch = statementStart && brace.kind == Frame.Kind.WHEN && !p.is("->");
        }
        operandBefore = !statementStart && endsOperand(p);
        int head = statementHead(prev, brace.open + 1);
        if (p.is("}") && lx.match[prev] > 0) {
            Token before = lx.at(lx.match[prev] - 1);
            if (before.is("try")) afterTry = true;
            if (before.is(")") && lx.match[lx.match[prev] - 1] > 0) {
                Token keyword = lx.at(lx.match[lx.match[prev] - 1] - 1);
                if (keyword.is("catch")) afterTry = true;
                if (keyword.is("if")) afterIf = true;
            }
        } else {
            // An if without braces, or one written inline: "if (a) b el|".
            int ifs = 0;
            for (int i = head; i < limit; i++) {
                if (lx.match[i] > i && lx.match[i] < limit) {
                    i = lx.match[i];
                    continue;
                }
                if (lx.at(i).is("if")) ifs++;
                else if (lx.at(i).is("else")) ifs--;
            }
            afterIf = ifs > 0 && endsOperand(p);
        }
    }

    /** Whether the caret's word is on a later line than the token before it. */
    private boolean newlineBefore() {
        if (prev < 0) return true;
        int from = lx.at(prev).end;
        for (int i = from; i < prefixStart && i < source.length(); i++) {
            if (source.charAt(i) == '\n') return true;
        }
        return false;
    }

    private static boolean isControlHead(Token tok) {
        return tok.is("if") || tok.is("while") || tok.is("for");
    }

    /** Decides between a declaration's start, its initializer, and its header. */
    private void declarationPlace(@Nullable Frame brace) {
        Place declaration = brace == null ? Place.TOP_LEVEL : Place.CLASS_BODY;
        int from = brace == null ? 0 : brace.open + 1;
        Token p = lx.at(prev);
        int head;
        if (prev < from || p.is("{") || p.is("}") || p.is(";")
                || (newlineBefore() && !KotlinLexer.continuesLine(p))) {
            head = limit;
        } else {
            head = statementHead(prev, from);
        }

        Set<String> modifiers = new LinkedHashSet<>();
        int i = head;
        while (i < limit) {
            Token tok = lx.at(i);
            if (tok.is("@")) {
                i++;
                while (lx.at(i).isIdentifier() && i < limit) {
                    i++;
                    if (lx.at(i).is(".") || lx.at(i).is(":")) i++;
                    else break;
                }
                if (lx.at(i).is("(") && lx.match[i] > i && lx.match[i] < limit) i = lx.match[i] + 1;
                continue;
            }
            if (tok.isIdentifier() && KotlinSourceParser.MODIFIERS.contains(tok.text)) {
                modifiers.add(tok.text);
                i++;
                continue;
            }
            break;
        }
        if (i >= limit) {
            place = declaration;
            modifiersTyped = modifiers;
            return;
        }

        boolean typeHeader = lx.at(i).is("class") || lx.at(i).is("interface") || lx.at(i).is("object");
        boolean assigned = false;
        boolean colon = false;
        for (int k = i; k < limit; k++) {
            if (lx.match[k] > k && lx.match[k] < limit) {
                k = lx.match[k];
                continue;
            }
            Token tok = lx.at(k);
            if (tok.is("=") || tok.is("by") && !typeHeader) assigned = true;
            else if (tok.is(":")) colon = true;
        }
        if (assigned) {
            place = Place.CODE;
            operandBefore = endsOperand(p);
            return;
        }
        if (typeHeader && colon && p.is(",")) place = Place.TYPE;
    }

    /**
     * Index of the first token of the statement that the token at
     * {@code last} belongs to, looking no further back than {@code from}.
     */
    private int statementHead(int last, int from) {
        int i = last;
        while (i > from) {
            Token tok = lx.at(i);
            boolean closer = tok.is(")") || tok.is("]") || tok.is("}") || tok.kind == Kind.TEMPLATE_CLOSE;
            if (closer && lx.match[i] >= 0) {
                i = lx.match[i];
                if (i <= from) return from;
                // A block that begins a line is a statement of its own only if nothing leads into it.
                Token opener = lx.at(i);
                if (opener.newlineBefore && !KotlinLexer.continuesLine(lx.at(i - 1))) return i;
                i--;
                continue;
            }
            if (tok.is(";")) return i + 1;
            if (tok.is("{") || tok.is("(") || tok.is("[") || tok.kind == Kind.TEMPLATE_OPEN) return i + 1;
            if (tok.newlineBefore && !KotlinLexer.continuesLine(lx.at(i - 1))
                    && !KotlinLexer.startsContinuation(tok)) {
                return i;
            }
            i--;
        }
        return from;
    }

    private boolean lineStartsWith(int index, String keyword) {
        for (int i = index; i >= 0; i--) {
            if (lx.at(i).is(keyword)) return true;
            if (lx.at(i).newlineBefore) return false;
        }
        return false;
    }

    /** Recognises {@code import a.b.} and {@code package a.b.}; sets the place when it is one. */
    private boolean importLine(int dot) {
        List<String> parts = new ArrayList<>();
        int i = dot;
        while (i >= 1 && lx.at(i).is(".") && !lx.at(i).newlineBefore && lx.at(i - 1).isName()) {
            parts.add(0, lx.at(i - 1).text);
            i -= 2;
        }
        if (i < 0) return false;
        Token head = lx.at(i);
        if (head.is("import")) {
            place = Place.IMPORT;
            StringBuilder sb = new StringBuilder();
            for (String part : parts) {
                if (sb.length() > 0) sb.append('.');
                sb.append(part);
            }
            importQualifier = sb.toString();
            return true;
        }
        return head.is("package");
    }

    /** Whether the parenthesis at {@code open} starts the parameters of a declaration. */
    private boolean isDeclarationParameters(int open) {
        return isDeclarationParameters(lx, open);
    }

    /** Whether the parenthesis at {@code open} starts the parameters of a declaration, not a call's arguments. */
    static boolean isDeclarationParameters(@NonNull Lexed lx, int open) {
        if (!lx.at(open).is("(") || open == 0) return false;
        int q = open - 1;
        Token before = lx.at(q);
        if (before.is("constructor") || before.is("catch")) return true;
        if (before.is(">")) {
            int angle = lx.openAngle(q);
            if (angle <= 0) return false;
            q = angle - 1;
            before = lx.at(q);
        }
        if (!before.isName()) return false;
        if (q >= 1 && lx.at(q - 1).is("class")) return true;
        int k = q - 1;
        while (k >= 0) {
            Token tok = lx.at(k);
            if (!(tok.isName() || tok.is(".") || tok.is("?.") || tok.is("?") || tok.is("<")
                    || tok.is(">") || tok.is(","))) {
                break;
            }
            k--;
        }
        return k >= 0 && lx.at(k).is("fun");
    }

    private boolean isClassHeader(int open) {
        int q = open - 1;
        // "class A private constructor(" is still the header; a constructor in a body is not.
        if (lx.at(q).is("constructor")) return lineStartsWith(q, "class");
        if (lx.at(q).is(">")) {
            int angle = lx.openAngle(q);
            if (angle > 0) q = angle - 1;
        }
        return q >= 1 && lx.at(q - 1).is("class");
    }

    /** Whether the token at {@code index} is inside the angle brackets of a type. */
    private boolean inTypeArguments(int index) {
        int depth = 0;
        for (int i = index; i >= 0; i--) {
            Token tok = lx.at(i);
            if (tok.is(">")) {
                depth++;
            } else if (tok.is("<")) {
                if (depth == 0) {
                    Token name = lx.at(i - 1);
                    return i >= 1 && name.isName() && name.end == tok.start
                            && Character.isUpperCase(name.text.charAt(0));
                }
                depth--;
            } else if (!(tok.isIdentifier() || tok.is(",") || tok.is(".") || tok.is("?") || tok.is("*"))) {
                return false;
            }
            if (tok.newlineBefore) return false;
        }
        return false;
    }

    /** Whether an expression can end with this token. */
    static boolean endsOperand(@NonNull Token tok) {
        switch (tok.kind) {
            case NUMBER:
            case CHAR:
            case TEMPLATE_CLOSE:
                return true;
            case STRING:
                return tok.closesString;
            case IDENTIFIER:
                return tok.isName() || tok.is("this") || tok.is("super") || tok.is("true")
                        || tok.is("false") || tok.is("null");
            case OPERATOR:
                return tok.is(")") || tok.is("]") || tok.is("}") || tok.is("!!");
            default:
                return false;
        }
    }

    /**
     * Index of the first token of the expression that ends at {@code last}:
     * the whole call chain a dot is typed after, however long.
     */
    static int receiverStart(@NonNull Lexed lx, int last) {
        int i = last;
        while (i >= 0) {
            Token tok = lx.at(i);
            if (tok.is("!!") || tok.is("++") || tok.is("--")) {
                i--;
                continue;
            }
            if (tok.is(")") || tok.is("]") || tok.is("}")) {
                int open = lx.match[i];
                if (open < 0) return last + 1;
                if (tok.is("]")) {
                    i = open - 1;                        // what is indexed comes before
                    continue;
                }
                Token before = lx.at(open - 1);
                if (open > 0 && before.is(">") && lx.openAngle(open - 1) > 0) {
                    i = lx.openAngle(open - 1) - 1;        // call<T>(…)
                    continue;
                }
                if (open > 0 && tok.is("}") && before.is(")") && lx.match[open - 1] >= 0) {
                    i = open - 1;                        // call(…) { … }
                    continue;
                }
                if (open > 0 && before.isName() && before.end == lx.at(open).start
                        || open > 0 && before.isName() && tok.is("}")) {
                    i = open - 1;                        // call(…) or call { … }
                    continue;
                }
                return open;                             // (expression) or a lambda on its own
            }
            if (tok.kind == Kind.STRING) {
                // Back over the pieces and the expressions between them.
                while (i > 0 && !lx.at(i).opensString) {
                    Token before = lx.at(i - 1);
                    if (before.kind == Kind.TEMPLATE_CLOSE && lx.match[i - 1] >= 0) i = lx.match[i - 1] - 1;
                    else i--;
                }
                return i;
            }
            if (tok.kind == Kind.NUMBER || tok.kind == Kind.CHAR) return i;
            if (tok.isIdentifier()) {
                Token before = lx.at(i - 1);
                if (i >= 2 && (before.is(".") || before.is("?."))) {
                    i -= 2;
                    continue;
                }
                // this@Outer
                if (i >= 2 && before.is("@") && lx.at(i - 2).is("this")) return i - 2;
                return i;
            }
            return last + 1;
        }
        return 0;
    }
}
