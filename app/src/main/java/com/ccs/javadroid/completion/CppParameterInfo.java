package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.CppLexer.Token;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a C or C++ call around the caret expects; the counterpart of
 * {@link ParameterInfo#at}. What is called is found by {@link CppCompletionEngine},
 * so whatever completion can suggest, this can explain.
 */
final class CppParameterInfo {

    private final CharSequence source;
    private final int caret;
    private final CppWorld world;
    private final List<Token> t;
    private final int[] match;

    private CppParameterInfo(CharSequence source, int caret, CppWorld world, CppLexer.Lexed lexed) {
        this.source = source;
        this.caret = caret;
        this.world = world;
        t = lexed.tokens;
        match = new CppSourceParser(t).match;
    }

    @Nullable
    static ParameterInfo at(@NonNull CharSequence source, int caret, @NonNull CppWorld world) {
        try {
            CppLexer.Lexed lexed = CppLexer.lex(source);
            for (CppLexer.Comment c : lexed.comments) {
                if (c.start < caret && (c.line ? caret <= c.end : !c.closed || caret < c.end)) return null;
            }
            return new CppParameterInfo(source, caret, world, lexed).find();
        } catch (RuntimeException unfinished) {
            return null;
        }
    }

    private boolean is(int i, String s) {
        return i >= 0 && i < t.size() && t.get(i).is(s);
    }

    private boolean isName(int i) {
        return i >= 0 && i < t.size() && t.get(i).isName();
    }

    @Nullable
    private ParameterInfo find() {
        int i = t.size() - 1;
        while (i >= 0 && t.get(i).start >= caret) i--;
        int commas = 0;
        for (; i >= 0; i--) {
            Token tok = t.get(i);
            if (match[i] >= 0 && match[i] < i) {
                if (tok.end <= caret) i = match[i];
            } else if (tok.is(">") && !isOperandAfter(i) && angleOpen(i) > 0) {
                i = angleOpen(i);
            } else if (tok.is(",")) {
                commas++;
            } else if (tok.is("(")) {
                int name = calleeBefore(i);
                if (name >= 0) {
                    List<ParameterInfo.Signature> signatures = signatures(name);
                    return signatures.isEmpty() ? null : new ParameterInfo(signatures, commas, null, tok.start);
                }
                if (is(i - 1, "for") || is(i - 1, "catch")) return null;
                commas = 0;                                // grouping, an if's condition: look further out
            } else if (tok.is("[")) {
                commas = 0;
            } else if (tok.is("{") || tok.is(";") || tok.kind == CppLexer.DIRECTIVE) {
                return null;
            }
        }
        return null;
    }

    /** {@code a > b} compares, {@code a<b> (} does not. */
    private boolean isOperandAfter(int close) {
        return close + 1 < t.size() && t.get(close + 1).kind != CppLexer.PUNCT;
    }

    /** The {@code <} of the template arguments that end at {@code close}, or -1. */
    private int angleOpen(int close) {
        int depth = 0;
        for (int i = close; i >= 0; i--) {
            Token x = t.get(i);
            if (x.is(">")) depth++;
            else if (x.is("<") && --depth == 0) return isName(i - 1) ? i : -1;
            else if (match[i] >= 0 && match[i] < i) i = match[i];
            else if (x.kind == CppLexer.PUNCT && !x.is("<") && !x.is(",") && !x.is("::") && !x.is("*") && !x.is("&")) {
                return -1;
            }
        }
        return -1;
    }

    /** The name in front of a parenthesis, its template arguments stepped over; -1 when it opens no call. */
    private int calleeBefore(int open) {
        int i = open - 1;
        if (is(i, ">")) i = angleOpen(i) - 1;
        return isName(i) ? i : -1;
    }

    private List<ParameterInfo.Signature> signatures(int name) {
        List<ParameterInfo.Signature> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        CppCompletionEngine engine = CppCompletionEngine.analysis(source, t.get(name).end, world);
        for (CppCompletionEngine.Meaning m : engine.meanings()) collect(m, engine, out, seen);
        if (out.isEmpty() && engine.function() != null && name > 0 && (isName(name - 1) || is(name - 1, ">"))) {
            // "Point p(1, 2)": the variable is made by a constructor of its type.
            int type = calleeBefore(name);
            if (type >= 0) {
                engine = CppCompletionEngine.analysis(source, t.get(type).end, world);
                for (CppCompletionEngine.Meaning m : engine.meanings()) {
                    if (m.symbol.isType()) collect(m, engine, out, seen);
                }
            }
        }
        Collections.sort(out, (a, b) -> a.parameters.size() - b.parameters.size());
        return out;
    }

    private static void collect(CppCompletionEngine.Meaning m, CppCompletionEngine engine,
                                List<ParameterInfo.Signature> out, Set<String> seen) {
        CppSymbol s = m.symbol;
        if (s.kind == CppSymbol.Kind.FUNCTION || s.kind == CppSymbol.Kind.MACRO && s.functionLike) {
            add(s, s.name, m.bindings, out, seen);
            return;
        }
        Map<String, CppType> bindings = m.bindings;
        CppSymbol made = s;
        if (s.kind == CppSymbol.Kind.TYPEDEF) {
            CppIndex.Resolved r = engine.index().resolve(s.type, s.scope, m.bindings);
            if (r == null || r.pointers > 0) return;
            made = r.symbol;
            bindings = r.bindings;
        }
        for (CppSymbol member : made.members) {
            if (member.isConstructor) add(member, s.name, bindings, out, seen);
        }
    }

    private static void add(CppSymbol fn, String name, @Nullable Map<String, CppType> bindings,
                            List<ParameterInfo.Signature> out, Set<String> seen) {
        List<String> parameters = new ArrayList<>();
        StringBuilder types = new StringBuilder();
        for (CppSymbol.Param param : fn.params) {
            String text = param.text;
            if (param.type != null && bindings != null && !bindings.isEmpty()) {
                String bound = param.type.substitute(bindings).display();
                // What the types leave out, such as an &&, is only in the text.
                if (!bound.equals(param.type.display())) {
                    text = param.name.isEmpty() ? bound : bound + " " + param.name;
                }
            }
            parameters.add(text);
            types.append(param.type == null ? text : param.type.display()).append(',');
        }
        boolean pack = !parameters.isEmpty() && parameters.get(parameters.size() - 1).contains("...");
        if (fn.variadic) {
            parameters.add("...");
            types.append("...");
        }
        if (!seen.add(types.toString())) return;
        out.add(new ParameterInfo.Signature(name, parameters, fn.variadic || pack));
    }
}
