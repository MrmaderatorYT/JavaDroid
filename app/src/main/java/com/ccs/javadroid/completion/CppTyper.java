package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.CppLexer.Token;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works out the type of an expression, as far as members can be offered on it.
 *
 * <p>After {@code a.b().c.} the list has to be the members of whatever
 * {@code c} is, which means following the chain: a variable to its declared
 * type, a call to its return type, {@code []} and {@code ->} through the
 * operators a class declares, {@code auto} back to its initializer. Each step
 * is a lookup in {@link CppIndex}; this class is the walk along the tokens.</p>
 *
 * <p>It reads expressions, not the whole language. Of a binary expression it
 * takes the left operand, and where it cannot tell it answers null, which the
 * caller shows as an empty list rather than a wrong one.</p>
 */
final class CppTyper {

    /** What an expression is: a value of some type, or the name of a type, namespace or function. */
    static final class Typed {
        /** The type as written, when it has not been resolved yet. */
        @Nullable CppType type;
        /** Where {@link #type} was written. */
        @NonNull String scope = "";
        @Nullable Map<String, CppType> bindings;
        /** The type, when a step already resolved it. */
        @Nullable CppIndex.Resolved resolved;
        /** The expression names the type rather than a value of it. */
        boolean isTypeName;
        @Nullable String namespace;
        /** Functions the expression names without calling them yet. */
        @Nullable List<CppSymbol> functions;
        @Nullable List<CppIndex.Member> methods;
        @Nullable List<CppType> explicitArgs;

        boolean callable() {
            return functions != null || methods != null;
        }
    }

    private final CppIndex index;
    private final CppSourceParser p;
    private final List<Token> t;
    private final CppScope scope;
    /** The class whose member function the caret is in. */
    @Nullable private final CppIndex.Resolved enclosing;
    private final Set<CppScope.Local> inProgress = new HashSet<>();
    private int pos;
    private int limit;
    private int depth;

    CppTyper(@NonNull CppIndex index, @NonNull CppSourceParser parser, @NonNull CppScope scope,
             @Nullable CppIndex.Resolved enclosing) {
        this.index = index;
        this.p = parser;
        this.t = parser.t;
        this.scope = scope;
        this.enclosing = enclosing;
    }

    // ── Entry points ────────────────────────────────────────────────────────

    /** The type of the expression in tokens {@code [from, to)}, or null when it cannot be told. */
    @Nullable
    Typed typeOf(int from, int to) {
        if (from < 0 || from >= to || depth > 24) return null;
        int savedPos = pos;
        int savedLimit = limit;
        depth++;
        try {
            limit = Math.min(to, p.n);
            pos = from;
            int question = topLevel(from, limit);
            if (question == -2) return value(new CppType("bool"));
            if (question >= 0) pos = question + 1;           // "c ? a : b" has the type of a
            return expression();
        } finally {
            depth--;
            pos = savedPos;
            limit = savedLimit;
        }
    }

    /** The class or enum behind a value, with its pointer levels; null when there is none. */
    @Nullable
    CppIndex.Resolved resolve(@Nullable Typed v) {
        if (v == null) return null;
        if (v.resolved != null) return v.resolved;
        if (v.type != null) return index.resolve(v.type, v.scope, v.bindings);
        return null;
    }

    /** The type of a local, through its initializer when it is declared {@code auto}. */
    @Nullable
    Typed typeOfLocal(@NonNull CppScope.Local local) {
        if (local.type != null && !local.type.isAuto()) return value(local.type);
        if (local.initFrom < 0 || !inProgress.add(local)) return null;
        try {
            Typed v = typeOf(local.initFrom, local.initTo);
            if (v != null && local.range) v = elementOf(v);
            if (v != null && local.binding >= 0) v = binding(v, local.binding);
            if (v == null || v.isTypeName || v.callable() || v.namespace != null) return null;
            return v;
        } finally {
            inProgress.remove(local);
        }
    }

    /** How a value's type reads, for the right-hand column of the list. */
    @NonNull
    String display(@Nullable Typed v) {
        if (v == null) return "";
        if (v.type != null) return v.type.display();
        return v.resolved != null ? v.resolved.display() : "";
    }

    /** What {@code ->} reaches from a type: the pointee, through {@code operator->} where there is one. */
    @Nullable
    CppIndex.Resolved arrowTarget(@NonNull CppIndex.Resolved r) {
        for (int hops = 0; hops < 6; hops++) {
            if (r.pointers > 0) return r.pointers == 1 ? r.pointer(-1) : null;
            List<CppIndex.Member> ops = index.methods(r, "operator->");
            if (ops.isEmpty()) return r;
            CppIndex.Member op = ops.get(0);
            r = index.resolve(op.type(), op.symbol.scope, op.owner.bindings);
            if (r == null) return null;
        }
        return null;
    }

    boolean hasArrowOperator(@NonNull CppIndex.Resolved r) {
        return !index.methods(r, "operator->").isEmpty();
    }

    // ── Values ──────────────────────────────────────────────────────────────

    private Typed value(@Nullable CppType type) {
        return value(type, index.caretScope, null);
    }

    private Typed value(@Nullable CppType type, String scopeOfType, @Nullable Map<String, CppType> bindings) {
        if (type == null) return null;
        Typed v = new Typed();
        v.type = type;
        v.scope = scopeOfType;
        v.bindings = bindings;
        return v;
    }

    private Typed value(@Nullable CppIndex.Resolved resolved) {
        if (resolved == null) return null;
        Typed v = new Typed();
        v.resolved = resolved;
        return v;
    }

    private Typed value(CppIndex.Member m) {
        return value(m.type(), m.symbol.scope, m.owner.bindings);
    }

    private boolean is(int i, String s) {
        return i < limit && p.is(i, s);
    }

    /**
     * Looks along the top level of an expression for what decides its type
     * before any operand does.
     *
     * @return the index of a {@code ?}, -2 for a comparison or a logical
     *         operator (the result is a bool), or -1
     */
    private int topLevel(int from, int to) {
        boolean logical = false;
        for (int i = from; i < to; i++) {
            Token k = t.get(i);
            if (k.kind != CppLexer.PUNCT) continue;
            if (k.is("(") || k.is("[") || k.is("{")) {
                int m = p.match[i];
                if (m < 0 || m >= to) return logical ? -2 : -1;
                i = m;
            } else if (k.is("?")) {
                return i;
            } else if (k.is("==") || k.is("!=") || k.is("<=") || k.is(">=") || k.is("&&") || k.is("||")) {
                logical = true;
            }
        }
        return logical ? -2 : -1;
    }

    // ── Expressions ─────────────────────────────────────────────────────────

    private Typed expression() {
        int deref = 0;
        while (pos < limit) {
            Token k = t.get(pos);
            if (k.is("*")) deref++;
            else if (k.is("&")) deref--;
            else if (!k.is("-") && !k.is("+") && !k.is("~") && !k.is("++") && !k.is("--")
                    && !k.is("co_await")) {
                break;
            }
            pos++;
        }
        if (pos < limit && t.get(pos).is("!")) return value(new CppType("bool"));
        Typed v = postfix();
        for (; v != null && deref > 0; deref--) v = dereference(v);
        if (v != null && deref < 0) {
            CppIndex.Resolved r = resolve(v);
            if (r != null) {
                v = value(r.pointer(-deref));
            } else if (v.type != null) {
                v = value(v.type.pointer(-deref), v.scope, v.bindings);
            }
        }
        return v;
    }

    private Typed dereference(Typed v) {
        CppIndex.Resolved r = resolve(v);
        if (r == null) {
            return v.type != null && v.type.pointers > 0 ? value(v.type.pointer(-1), v.scope, v.bindings) : null;
        }
        if (r.pointers > 0) return value(r.pointer(-1));
        List<CppIndex.Member> ops = index.methods(r, "operator*");
        return ops.isEmpty() ? null : value(ops.get(0));
    }

    private Typed postfix() {
        Typed v = primary();
        while (v != null && pos < limit) {
            Token k = t.get(pos);
            if (k.is("::")) {
                if (pos + 1 >= limit || !p.isName(pos + 1)) return null;
                String name = t.get(pos + 1).text;
                pos += 2;
                v = scoped(v, name);
            } else if (k.is("<") && (v.isTypeName || v.callable())) {
                int after = p.parseTemplateArgs(pos, limit);
                if (after < 0) break;                          // a comparison after all
                List<CppType> args = p.templateArguments();
                pos = after;
                if (v.isTypeName) {
                    CppIndex.Resolved r = resolve(v);
                    if (r == null) return null;
                    CppType with = new CppType("::" + r.symbol.qualifiedName());
                    with.args = args;
                    v = value(with);
                    v.isTypeName = true;
                } else {
                    v.explicitArgs = args;
                }
            } else if (k.is("(")) {
                int close = p.match[pos];
                int end = close >= 0 && close < limit ? close : limit;
                v = v.isTypeName ? constructed(v) : call(v, pos + 1, end);
                pos = end < limit ? end + 1 : limit;
            } else if (k.is("{") && v.isTypeName) {
                v = constructed(v);
                pos = Math.min(p.afterMatch(pos), limit);
            } else if (k.is("[")) {
                v = subscript(v);
                pos = Math.min(p.afterMatch(pos), limit);
            } else if (k.is(".") || k.is("->")) {
                int nameAt = is(pos + 1, "template") ? pos + 2 : pos + 1;
                if (nameAt >= limit || !p.isName(nameAt)) return null;
                boolean arrow = k.is("->");
                pos = nameAt + 1;
                v = member(v, t.get(nameAt).text, arrow);
            } else if (k.is("++") || k.is("--")) {
                pos++;
            } else {
                break;
            }
        }
        return v;
    }

    /** {@code Foo(...)} and {@code Foo{...}} are values of type {@code Foo}. */
    private Typed constructed(Typed typeName) {
        Typed v = new Typed();
        v.type = typeName.type;
        v.scope = typeName.scope;
        v.bindings = typeName.bindings;
        v.resolved = typeName.resolved;
        return v;
    }

    private Typed primary() {
        if (pos >= limit) return null;
        Token k = t.get(pos);
        switch (k.kind) {
            case CppLexer.STRING: {
                while (pos < limit && t.get(pos).kind == CppLexer.STRING) pos++;
                CppType text = new CppType("char");
                text.isConst = true;
                text.pointers = 1;
                return value(text);
            }
            case CppLexer.CHAR:
                pos++;
                return value(new CppType("char"));
            case CppLexer.NUMBER:
                pos++;
                return value(new CppType(numberType(k.text)));
            case CppLexer.DIRECTIVE:
                return null;
            default:
                break;
        }
        if (k.kind == CppLexer.PUNCT) {
            if (k.is("(")) return parenthesized();
            if (k.is("::") && pos + 1 < limit && p.isName(pos + 1)) {
                pos++;
                return identifier(true);
            }
            return null;                                       // a lambda, an initializer list
        }
        String s = k.text;
        switch (s) {
            case "this":
                pos++;
                return enclosing == null ? null
                        : value(new CppIndex.Resolved(enclosing.symbol, enclosing.bindings, 1));
            case "true":
            case "false":
                pos++;
                return value(new CppType("bool"));
            case "new":
                return allocation();
            case "static_cast":
            case "dynamic_cast":
            case "const_cast":
            case "reinterpret_cast":
                return namedCast();
            case "sizeof":
            case "alignof":
                pos++;
                pos = is(pos, "(") ? Math.min(p.afterMatch(pos), limit) : limit;
                return value(new CppType("unsigned long"));
            default:
                break;
        }
        if (CppLexer.KEYWORDS.contains(s)) return null;
        return identifier(false);
    }

    private static String numberType(String text) {
        boolean hex = text.startsWith("0x") || text.startsWith("0X");
        if (!hex && (text.indexOf('.') >= 0 || text.indexOf('e') >= 0 || text.indexOf('E') >= 0)) {
            return text.endsWith("f") || text.endsWith("F") ? "float" : "double";
        }
        return "int";
    }

    /** {@code (expr)}, or the cast {@code (Type) expr}. */
    private Typed parenthesized() {
        int open = pos;
        int close = p.match[open];
        boolean closed = close >= 0 && close < limit;
        int inner = closed ? close : limit;
        if (closed && close + 1 < limit && startsOperand(close + 1)) {
            int at = p.parseBaseType(open + 1, inner);
            CppType cast = p.type;
            if (cast != null) {
                at = p.ptrOps(at, inner);
                int pointers = p.ptrs;
                if (at == inner && (pointers > 0 || isTypeName(cast))) {
                    pos = limit;                               // the cast applies to all that follows
                    return value(pointers > 0 ? cast.pointer(pointers) : cast);
                }
            }
        }
        Typed v = typeOf(open + 1, inner);
        pos = closed ? close + 1 : limit;
        return v;
    }

    private boolean startsOperand(int i) {
        Token k = t.get(i);
        return k.kind == CppLexer.IDENT || k.kind == CppLexer.NUMBER || k.kind == CppLexer.STRING
                || k.kind == CppLexer.CHAR || k.is("(") || k.is("*") || k.is("&") || k.is("-")
                || k.is("!") || k.is("~");
    }

    private boolean isTypeName(CppType type) {
        if (type.outer != null || type.name.indexOf(' ') >= 0 || CppLexer.KEYWORDS.contains(type.name)) {
            return true;
        }
        if (scope.find(type.name) != null) return false;
        for (CppSymbol s : index.lookup(type.name, index.caretScope)) {
            if (s.isType()) return true;
        }
        return false;
    }

    private Typed allocation() {
        pos++;
        if (is(pos, "(")) pos = Math.min(p.afterMatch(pos), limit);      // placement arguments
        int at = p.parseBaseType(pos, limit);
        CppType made = p.type;
        if (made == null) return null;
        at = p.ptrOps(at, limit);
        made = made.pointer(p.ptrs + 1);
        pos = at;
        while (pos < limit && (is(pos, "(") || is(pos, "{") || is(pos, "["))) {
            pos = Math.min(p.afterMatch(pos), limit);
        }
        return value(made);
    }

    private Typed namedCast() {
        if (!is(pos + 1, "<")) return null;
        int at = p.parseBaseType(pos + 2, limit);
        CppType target = p.type;
        if (target == null) return null;
        at = p.ptrOps(at, limit);
        if (p.ptrs > 0 || p.ref) {
            target = target.pointer(p.ptrs);
        }
        if (!is(at, ">")) return null;
        at++;
        pos = is(at, "(") ? Math.min(p.afterMatch(at), limit) : at;
        return value(target);
    }

    // ── Names ───────────────────────────────────────────────────────────────

    private Typed identifier(boolean global) {
        String name = t.get(pos).text;
        pos++;
        if (!global) {
            CppScope.Local local = scope.find(name);
            if (local != null) return typeOfLocal(local);
            if (enclosing != null) {
                Typed m = memberOf(new CppIndex.Resolved(enclosing.symbol, enclosing.bindings, 0), name);
                if (m != null) return m;
            }
        }
        boolean called = is(pos, "(");
        return named(global ? index.find(name) : index.lookup(name, index.caretScope), called);
    }

    /** What a name found at namespace scope stands for. */
    private Typed named(List<CppSymbol> found, boolean called) {
        List<CppSymbol> functions = null;
        CppSymbol variable = null;
        CppSymbol type = null;
        CppSymbol alias = null;
        CppSymbol namespace = null;
        for (CppSymbol s : found) {
            switch (s.kind) {
                case VARIABLE:
                case ENUMERATOR:
                    if (variable == null) variable = s;
                    break;
                case FUNCTION:
                    if (functions == null) functions = new ArrayList<>();
                    functions.add(s);
                    break;
                case CLASS:
                case ENUM:
                    if (type == null) type = s;
                    break;
                case TYPEDEF:
                    if (alias == null) alias = s;
                    break;
                case NAMESPACE:
                    if (namespace == null) namespace = s;
                    break;
                default:
                    break;
            }
        }
        if (variable != null) return value(variable.type, variable.scope, null);
        // C lets a struct and a function share a name: "struct stat" and "stat()".
        if (functions != null && (called || type == null)) {
            Typed v = new Typed();
            v.functions = functions;
            return v;
        }
        if (type != null || alias != null) {
            CppSymbol named = type != null ? type : alias;
            Typed v = value(new CppType("::" + named.qualifiedName()));
            v.isTypeName = true;
            return v;
        }
        if (namespace != null) {
            Typed v = new Typed();
            v.namespace = namespace.qualifiedName();
            return v;
        }
        return null;
    }

    /** {@code left::name}. */
    private Typed scoped(Typed left, String name) {
        if (left.namespace != null) {
            return named(index.find(CppSourceParser.join(left.namespace, name)), is(pos, "("));
        }
        if (!left.isTypeName) return null;
        CppIndex.Resolved r = resolve(left);
        if (r == null) return null;
        List<CppIndex.Member> methods = null;
        for (CppIndex.Member m : index.membersOf(r)) {
            if (!m.symbol.name.equals(name)) continue;
            switch (m.symbol.kind) {
                case VARIABLE:
                case ENUMERATOR:
                    if (methods == null) return value(m);
                    break;
                case FUNCTION:
                    if (methods == null) methods = new ArrayList<>();
                    methods.add(m);
                    break;
                case CLASS:
                case ENUM: {
                    Typed v = value(new CppIndex.Resolved(m.symbol, m.owner.bindings, 0));
                    v.isTypeName = true;
                    return v;
                }
                case TYPEDEF: {
                    Typed v = value(index.resolve(m.symbol.type, m.symbol.scope, m.owner.bindings));
                    if (v != null) v.isTypeName = true;
                    return v;
                }
                default:
                    break;
            }
        }
        if (methods == null) return null;
        Typed v = new Typed();
        v.methods = methods;
        return v;
    }

    private Typed member(Typed left, String name, boolean arrow) {
        CppIndex.Resolved r = resolve(left);
        if (r == null) return null;
        if (arrow) r = arrowTarget(r);
        else if (r.pointers == 1) r = r.pointer(-1);            // "p.x" for "p->x": read what was meant
        if (r == null || r.pointers > 0) return null;
        return memberOf(r, name);
    }

    private Typed memberOf(CppIndex.Resolved r, String name) {
        List<CppIndex.Member> methods = null;
        for (CppIndex.Member m : index.membersOf(r)) {
            if (!m.symbol.name.equals(name)) continue;
            if (m.symbol.kind == CppSymbol.Kind.VARIABLE || m.symbol.kind == CppSymbol.Kind.ENUMERATOR) {
                if (methods == null) return value(m);
            } else if (m.symbol.kind == CppSymbol.Kind.FUNCTION) {
                if (methods == null) methods = new ArrayList<>();
                methods.add(m);
            }
        }
        if (methods == null) return null;
        Typed v = new Typed();
        v.methods = methods;
        return v;
    }

    private Typed subscript(Typed v) {
        CppIndex.Resolved r = resolve(v);
        if (r == null) {
            return v.type != null && v.type.pointers > 0 ? value(v.type.pointer(-1), v.scope, v.bindings) : null;
        }
        if (r.pointers > 0) return value(r.pointer(-1));
        List<CppIndex.Member> ops = index.methods(r, "operator[]");
        return ops.isEmpty() ? null : value(ops.get(0));
    }

    // ── Calls ───────────────────────────────────────────────────────────────

    private Typed call(Typed callee, int argsFrom, int argsTo) {
        List<int[]> args = arguments(argsFrom, argsTo);
        if (callee.methods != null) {
            CppIndex.Member best = null;
            for (CppIndex.Member m : callee.methods) {
                if (best == null) best = m;
                if (accepts(m.symbol, args.size())) {
                    best = m;
                    break;
                }
            }
            return best == null ? null : result(best.symbol, best.owner.bindings, callee.explicitArgs, args);
        }
        if (callee.functions != null) {
            CppSymbol best = null;
            for (CppSymbol f : callee.functions) {
                if (best == null) best = f;
                if (accepts(f, args.size())) {
                    best = f;
                    break;
                }
            }
            return best == null ? null : result(best, null, callee.explicitArgs, args);
        }
        // A value that is called: an object with operator().
        CppIndex.Resolved r = resolve(callee);
        if (r == null || r.pointers > 0) return null;
        List<CppIndex.Member> ops = index.methods(r, "operator()");
        return ops.isEmpty() ? null : value(ops.get(0));
    }

    private static boolean accepts(CppSymbol fn, int count) {
        return fn.params.size() == count || (fn.variadic && fn.params.size() <= count);
    }

    /** The token ranges of the arguments between a call's parentheses. */
    private List<int[]> arguments(int from, int to) {
        List<int[]> out = new ArrayList<>();
        int start = from;
        for (int i = from; i < to; i++) {
            Token k = t.get(i);
            if (k.is("(") || k.is("[") || k.is("{")) {
                int m = p.match[i];
                if (m < 0 || m >= to) break;
                i = m;
            } else if (k.is("<") && p.isName(i - 1)) {
                int after = p.parseTemplateArgs(i, to);
                if (after > i) i = after - 1;
            } else if (k.is(",")) {
                out.add(new int[] {start, i});
                start = i + 1;
            }
        }
        if (start < to) out.add(new int[] {start, to});
        return out;
    }

    /**
     * The value a call produces: the return type, with the template
     * parameters of the function filled in from the arguments written in
     * angle brackets and, failing that, from the types of the call's
     * arguments.
     */
    private Typed result(CppSymbol fn, @Nullable Map<String, CppType> ownerBindings,
                         @Nullable List<CppType> explicitArgs, List<int[]> args) {
        CppType returns = fn.type;
        if (returns == null || returns.isAuto()) return null;
        Map<String, CppType> bindings = ownerBindings;
        if (!fn.templateParams.isEmpty()) {
            bindings = new HashMap<>();
            if (ownerBindings != null) bindings.putAll(ownerBindings);
            if (explicitArgs != null) {
                for (int i = 0; i < explicitArgs.size() && i < fn.templateParams.size(); i++) {
                    bindings.put(fn.templateParams.get(i), pinned(explicitArgs.get(i)));
                }
            }
            for (int i = 0; i < fn.params.size() && i < args.size(); i++) {
                CppType param = fn.params.get(i).type;
                if (param == null || param.outer != null || !param.args.isEmpty()) continue;
                if (!fn.templateParams.contains(param.name) || bindings.containsKey(param.name)) continue;
                Typed arg = typeOf(args.get(i)[0], args.get(i)[1]);
                CppType deduced = asType(arg, param.pointers);
                if (deduced != null) bindings.put(param.name, deduced);
            }
        }
        return value(returns.substitute(bindings), fn.scope, bindings);
    }

    /** A template argument written at the caret, made to mean the same inside the template. */
    private CppType pinned(CppType written) {
        CppIndex.Resolved r = index.resolve(written, index.caretScope, null);
        if (r == null) return written;
        CppType t = asType(r);
        t.pointers = r.pointers;
        return t;
    }

    private static CppType asType(CppIndex.Resolved r) {
        CppType type = new CppType("::" + r.symbol.qualifiedName());
        if (!r.symbol.templateParams.isEmpty() && !r.bindings.isEmpty()) {
            List<CppType> args = new ArrayList<>();
            for (String param : r.symbol.templateParams) {
                CppType bound = r.bindings.get(param);
                if (bound == null) break;
                args.add(bound);
            }
            type.args = args;
        }
        type.pointers = r.pointers;
        return type;
    }

    /** The type an argument deduces a template parameter to, {@code strip} pointer levels removed. */
    @Nullable
    private CppType asType(@Nullable Typed arg, int strip) {
        if (arg == null || arg.isTypeName || arg.callable() || arg.namespace != null) return null;
        CppIndex.Resolved r = resolve(arg);
        CppType type;
        if (r != null) {
            type = asType(r);
        } else if (arg.type != null) {
            type = arg.type.copy();
            type.reference = false;
            type.isConst = false;
        } else {
            return null;
        }
        type.pointers = Math.max(0, type.pointers - strip);
        return type;
    }

    // ── Ranges and bindings ─────────────────────────────────────────────────

    /** What iterating over a value yields: an array's element, or {@code *begin()}. */
    @Nullable
    Typed elementOf(@NonNull Typed range) {
        CppIndex.Resolved r = resolve(range);
        if (r == null) {
            return range.type != null && range.type.pointers > 0
                    ? value(range.type.pointer(-1), range.scope, range.bindings) : null;
        }
        if (r.pointers > 0) return value(r.pointer(-1));
        List<CppIndex.Member> begins = index.methods(r, "begin");
        if (begins.isEmpty()) return null;
        return dereference(value(begins.get(0)));
    }

    /** One name of a structured binding: a pair's half, or a struct's field by position. */
    @Nullable
    private Typed binding(Typed whole, int position) {
        CppIndex.Resolved r = resolve(whole);
        if (r == null || r.pointers > 0) return null;
        int at = 0;
        for (CppIndex.Member m : index.membersOf(r)) {
            if (m.depth > 0 || m.symbol.kind != CppSymbol.Kind.VARIABLE || m.symbol.isStatic) continue;
            if (at++ == position) return value(m);
        }
        return null;
    }
}
