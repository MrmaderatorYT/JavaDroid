package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.CppLexer.Token;

import java.util.ArrayList;
import java.util.List;

/**
 * The local variables in scope at the caret.
 *
 * <p>The function around the caret is walked from its opening brace down to
 * the caret, and only along the path that leads there: a block that closes
 * before the caret is stepped over whole, since nothing declared in it is
 * visible afterwards. What is left when the walk arrives is the chain of open
 * blocks and loop headers around the caret, each with the variables declared
 * in it so far — which is exactly what may be named there. Nothing below the
 * caret is ever looked at.</p>
 */
final class CppScope {

    /** A local variable or a parameter. */
    static final class Local {
        @NonNull final String name;
        /** The declared type; {@code auto} when it has to come from the initializer. */
        @Nullable final CppType type;
        final boolean parameter;
        /** The tokens of the initializer, or of the range of a range-based {@code for}. */
        int initFrom = -1;
        int initTo = -1;
        /** Declared by {@code for (x : range)}: its type is the range's element. */
        boolean range;
        /** Position in a structured binding, {@code auto [a, b]}, or -1. */
        int binding = -1;

        Local(@NonNull String name, @Nullable CppType type, boolean parameter) {
            this.name = name;
            this.type = type;
            this.parameter = parameter;
        }
    }

    /** Where a declaration is being looked for; the places differ in what else could stand there. */
    private enum Mode {
        /** At the start of a statement. */
        STATEMENT,
        /** In the head of a {@code for} or a {@code catch}. */
        LOOP,
        /** In the head of an {@code if}, {@code while} or {@code switch}, where an expression is far likelier. */
        CONDITION,
        /** In the parameter list of a lambda. */
        PARAMETER
    }

    private static final class Frame {
        final int firstLocal;
        final int firstUsing;
        final boolean header;
        boolean lambda;
        /** The token that closes the header's parentheses, or -1 when nothing does. */
        int closeParen = -1;
        boolean afterHeader;

        Frame(int firstLocal, int firstUsing, boolean header) {
            this.firstLocal = firstLocal;
            this.firstUsing = firstUsing;
            this.header = header;
        }
    }

    /** Visible locals, outermost first; a later one shadows an earlier one of the same name. */
    final List<Local> locals = new ArrayList<>();
    /** Namespaces brought in by a {@code using namespace} inside the function. */
    final List<String> usings = new ArrayList<>();

    private final CppSourceParser p;
    private final List<Token> t;
    private final List<Frame> frames = new ArrayList<>();

    private CppScope(CppSourceParser parser) {
        this.p = parser;
        this.t = parser.t;
    }

    /** A scope with nothing in it: the caret is outside every function. */
    @NonNull
    static CppScope empty(@NonNull CppSourceParser parser) {
        return new CppScope(parser);
    }

    /**
     * @param function the function whose body the caret is in
     * @param k        how many tokens come before the caret
     */
    @NonNull
    static CppScope analyze(@NonNull CppSourceParser parser, @NonNull CppUnit.Region function, int k) {
        CppScope scope = new CppScope(parser);
        scope.push(false);
        if (function.symbol != null) {
            for (CppSymbol.Param param : function.symbol.params) {
                if (!param.name.isEmpty()) scope.locals.add(new Local(param.name, param.type, true));
            }
        }
        scope.walk(function.openToken + 1, Math.min(k, parser.n));
        return scope;
    }

    /** The innermost local of this name, or null. */
    @Nullable
    Local find(@NonNull String name) {
        for (int i = locals.size() - 1; i >= 0; i--) {
            if (locals.get(i).name.equals(name)) return locals.get(i);
        }
        return null;
    }

    private Frame push(boolean header) {
        Frame f = new Frame(locals.size(), usings.size(), header);
        frames.add(f);
        return f;
    }

    private Frame top() {
        return frames.get(frames.size() - 1);
    }

    private void pop() {
        if (frames.size() <= 1) return;
        Frame f = frames.remove(frames.size() - 1);
        while (locals.size() > f.firstLocal) locals.remove(locals.size() - 1);
        while (usings.size() > f.firstUsing) usings.remove(usings.size() - 1);
    }

    /** Drops the loop and lambda headers whose statement has just ended. */
    private void popFinishedHeaders() {
        while (frames.size() > 1 && top().header && top().afterHeader) pop();
    }

    private void walk(int from, int k) {
        int i = from;
        boolean start = true;
        boolean lambdaIntro = false;
        while (i < k) {
            Token tok = t.get(i);
            if (tok.kind == CppLexer.DIRECTIVE) {
                i++;
                continue;
            }
            if (tok.kind == CppLexer.PUNCT) {
                boolean intro = lambdaIntro;
                lambdaIntro = false;
                int m = p.match[i];
                boolean closedBefore = m >= 0 && m < k;
                if (tok.is("{")) {
                    if (closedBefore) {
                        i = m + 1;
                        popFinishedHeaders();
                    } else {
                        push(false);
                        i++;
                    }
                    start = true;
                } else if (tok.is("(")) {
                    Token prev = p.tok(i - 1);
                    boolean loop = prev.is("for") || prev.is("catch");
                    if (loop || prev.is("if") || prev.is("while") || prev.is("switch")) {
                        Frame h = push(true);
                        h.closeParen = m;
                        declaration(i + 1, closedBefore ? m : k, loop ? Mode.LOOP : Mode.CONDITION,
                                closedBefore ? m : -1);
                        i++;
                    } else if (intro) {
                        Frame h = push(true);
                        h.lambda = true;
                        h.afterHeader = closedBefore;
                        parameters(i + 1, closedBefore ? m : k);
                        i = closedBefore ? m + 1 : k;
                    } else {
                        i = closedBefore ? m + 1 : i + 1;
                    }
                    start = false;
                } else if (tok.is("[")) {
                    Token prev = p.tok(i - 1);
                    boolean subscript = prev.isName() || prev.is(")") || prev.is("]") || prev.is("this")
                            || prev.is("delete") || prev.is("operator") || prev.is("[");
                    if (closedBefore) {
                        i = m + 1;
                        lambdaIntro = !subscript;
                    } else {
                        i++;
                    }
                    start = false;
                } else if (tok.is(")")) {
                    Frame top = top();
                    if (top.header && !top.afterHeader && top.closeParen == i) {
                        top.afterHeader = true;
                        start = true;
                    } else {
                        start = false;
                    }
                    i++;
                } else if (tok.is(";")) {
                    Frame top = top();
                    if (top.header && !top.afterHeader && !top.lambda) {
                        start = false;                 // between the clauses of a for
                    } else {
                        popFinishedHeaders();
                        start = true;
                    }
                    i++;
                } else if (tok.is("}")) {
                    pop();
                    popFinishedHeaders();
                    start = true;
                    i++;
                } else {
                    start = false;
                    i++;
                }
                continue;
            }
            lambdaIntro = false;
            if (tok.kind != CppLexer.IDENT) {
                start = false;
                i++;
                continue;
            }
            String s = tok.text;
            if (s.equals("else") || s.equals("do") || s.equals("try")) {
                start = true;
                i++;
                continue;
            }
            if (!start) {
                i++;
                continue;
            }
            if (s.equals("case")) {
                int j = i + 1;
                while (j < k && !p.is(j, ":") && !p.is(j, ";") && !p.is(j, "{") && !p.is(j, "}")) j++;
                i = p.is(j, ":") ? j + 1 : j;
                continue;
            }
            if (p.is(i + 1, ":") && (tok.isName() || s.equals("default") || s.equals("public")
                    || s.equals("private") || s.equals("protected"))) {
                i += 2;                                // a label: the statement starts after it
                continue;
            }
            if (s.equals("using")) {
                if (p.is(i + 1, "namespace")) {
                    StringBuilder name = new StringBuilder();
                    int j = i + 2;
                    if (p.is(j, "::")) j++;
                    while (j < k && p.isName(j)) {
                        if (name.length() > 0) name.append("::");
                        name.append(t.get(j).text);
                        j++;
                        if (!p.is(j, "::")) break;
                        j++;
                    }
                    if (name.length() > 0) usings.add(name.toString());
                }
                start = false;
                i++;
                continue;
            }
            declaration(i, k, Mode.STATEMENT, -1);
            start = false;
            i++;
        }
    }

    /** The parameters of a lambda, between its parentheses. */
    private void parameters(int from, int end) {
        int j = from;
        while (j < end) {
            int stopped = declaration(j, end, Mode.PARAMETER, -1);
            j = Math.max(stopped, j);
            while (j < end && !p.is(j, ",")) {
                j = (p.is(j, "(") || p.is(j, "[") || p.is(j, "{")) && p.match[j] > j ? p.match[j] + 1 : j + 1;
            }
            j++;
        }
    }

    /**
     * Reads a declaration starting at {@code i}, if that is what is there.
     *
     * <p>{@code a * b;} declares {@code b} and {@code a * b + c;} declares
     * nothing; the two are told apart by what follows the name, which is as
     * much as can be done without knowing what {@code a} is.</p>
     *
     * @param headerClose the parenthesis closing the header, for a range-based for
     * @return where reading stopped
     */
    private int declaration(int i, int end, Mode mode, int headerClose) {
        boolean statement = mode == Mode.STATEMENT;
        boolean strict = mode == Mode.CONDITION;
        int j = p.parseBaseType(i, end);
        CppType base = p.type;
        if (base == null || p.sawTypedef) return i;
        boolean plain = base.outer == null && base.args.isEmpty() && !base.isConst
                && !CppLexer.KEYWORDS.contains(firstWord(base.name)) && j == i + 1;
        boolean first = true;
        while (true) {
            j = p.ptrOps(j, end);
            int pointers = p.ptrs;
            boolean reference = p.ref;
            if (p.is(j, "[") && base.isAuto() && first) return bindings(j, end, base, headerClose);
            if (!p.isName(j) || j >= end) return j;
            Token after = p.tok(j + 1);
            boolean ends = j + 1 >= end || after.is(";") || after.is("=") || after.is(",")
                    || after.is("[") || after.is("{")
                    || (!statement && (after.is(")") || after.is(":")))
                    || (statement && after.is("("));
            if (!ends) return j;
            if (plain && first && (pointers > 0 || reference)) {
                // "a * b": only a declaration if it ends like one, and never inside "if (".
                if (strict && !after.is("=")) return j;
                if (after.is("(") || after.is("{")) return j;
            }
            CppType declared = base;
            if (pointers > 0 || reference) {
                declared = base.copy();
                declared.pointers += pointers;
                declared.reference = reference;
            }
            int nameAt = j;
            j++;
            int arrays = 0;
            while (p.is(j, "[") && j < end) {
                arrays++;
                j = Math.min(p.afterMatch(j), end);
            }
            if (arrays > 0) {
                declared = declared.copy();
                declared.pointers += arrays;
            }
            Local local = new Local(t.get(nameAt).text, declared, mode == Mode.PARAMETER);
            if (p.is(j, "=") && j < end) {
                local.initFrom = j + 1;
                local.initTo = initializerEnd(j + 1, end);
                j = local.initTo;
            } else if ((p.is(j, "{") || p.is(j, "(")) && j < end) {
                int m = p.match[j];
                local.initFrom = j + 1;
                local.initTo = m > j && m < end ? m : end;
                j = m > j && m < end ? m + 1 : end;
            } else if (p.is(j, ":") && mode == Mode.LOOP && j < end) {
                local.range = true;
                local.initFrom = j + 1;
                local.initTo = headerClose > j ? headerClose : end;
                locals.add(local);
                return local.initTo;
            }
            locals.add(local);
            first = false;
            if ((statement || mode == Mode.LOOP) && p.is(j, ",") && j < end) {
                j++;
                continue;
            }
            return j;
        }
    }

    /** {@code auto [a, b] = pair;} and {@code for (auto& [key, value] : map)}. */
    private int bindings(int open, int end, CppType base, int headerClose) {
        int close = p.match[open];
        if (close < 0 || close >= end) return open;
        List<Local> bound = new ArrayList<>();
        for (int j = open + 1; j < close; j++) {
            if (!p.isName(j)) continue;
            Local local = new Local(t.get(j).text, base, false);
            local.binding = bound.size();
            bound.add(local);
        }
        int j = close + 1;
        int from;
        int to;
        boolean range = false;
        if (p.is(j, ":")) {
            range = true;
            from = j + 1;
            to = headerClose > j ? headerClose : end;
        } else if (p.is(j, "=")) {
            from = j + 1;
            to = initializerEnd(j + 1, end);
        } else if (p.is(j, "{") || p.is(j, "(")) {
            int m = p.match[j];
            from = j + 1;
            to = m > j && m < end ? m : end;
        } else {
            return j;
        }
        for (Local local : bound) {
            local.initFrom = from;
            local.initTo = to;
            local.range = range;
            locals.add(local);
        }
        return to;
    }

    /** Where an initializer ends: at the comma or semicolon outside every bracket. */
    private int initializerEnd(int j, int end) {
        while (j < end) {
            Token k = t.get(j);
            if (k.is(",") || k.is(";") || k.is(")") || k.is("}") || k.is("]")) return j;
            if (k.is("(") || k.is("[") || k.is("{")) {
                int m = p.match[j];
                if (m < 0 || m >= end) return end;
                j = m + 1;
            } else if (k.is("<") && p.isName(j - 1)) {
                // The comma in "map<int, int>()" separates arguments, not declarators.
                int after = p.parseTemplateArgs(j, end);
                j = after > j ? after : j + 1;
            } else {
                j++;
            }
        }
        return end;
    }

    private static String firstWord(String name) {
        int space = name.indexOf(' ');
        return space < 0 ? name : name.substring(0, space);
    }
}
