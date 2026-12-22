package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinLexer.Kind;
import com.ccs.javadroid.completion.KotlinLexer.Lexed;
import com.ccs.javadroid.completion.KotlinLexer.Token;
import com.ccs.javadroid.completion.KotlinScope.Variable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtCallable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;
import com.ccs.javadroid.completion.KotlinSourceParser.KtFile;
import com.ccs.javadroid.completion.KotlinSourceParser.Param;
import com.ccs.javadroid.completion.KotlinTypes.ClassRef;
import com.ccs.javadroid.completion.KotlinTypes.FunctionType;
import com.ccs.javadroid.completion.KotlinTypes.Member;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works out the type of a Kotlin expression, as far as that can be done by
 * reading it.
 *
 * <p>Kotlin code seldom states a type: {@code val users = repo.load().filter
 * { it.active }} declares a list of users without naming one. To complete
 * after {@code users.first().} the chain has to be followed from the left —
 * the variable to its initializer, each call to its declaration, a lambda to
 * the last expression in it — which is what this class does. It is not a type
 * checker. It follows the common shapes and answers null for the rest, and a
 * null simply means no members are offered.</p>
 *
 * <p>A request has a budget: an expression that would take too long to follow
 * is given up on rather than allowed to hold up the popup.</p>
 */
final class KotlinTyper {

    /** What an expression denotes: a value of a type, a class named as such, or a package. */
    static final class Typed {
        @Nullable final String type;
        @Nullable final ClassRef classRef;
        @Nullable final String packageName;
        /** After a smart cast, the type the value was declared with: its members are there too. */
        @Nullable final String declared;
        /** A property that may change between a check and the next read; the compiler does not cast those. */
        final boolean unstable;

        private Typed(@Nullable String type, @Nullable ClassRef classRef, @Nullable String packageName) {
            this(type, classRef, packageName, null, false);
        }

        private Typed(@Nullable String type, @Nullable ClassRef classRef, @Nullable String packageName,
                      @Nullable String declared, boolean unstable) {
            this.type = type;
            this.classRef = classRef;
            this.packageName = packageName;
            this.declared = declared;
            this.unstable = unstable;
        }

        static Typed value(@Nullable String type) {
            return type == null || type.isEmpty() ? null : new Typed(type, null, null);
        }

        /** The value of a property or a field. */
        static Typed property(@Nullable String type, Member m) {
            return type == null || type.isEmpty() ? null : new Typed(type, null, null, null, m.mutable || m.synthetic);
        }
    }

    /** Where an expression is read: its tokens, and what names mean there. */
    static final class Context {
        final Lexed lx;
        final KtFile file;
        @Nullable final KtClass enclosing;
        final List<Variable> variables;
        final List<KtCallable> localFunctions;
        /** Types of the implicit receivers, innermost last. */
        final List<String> receivers;
        @Nullable final Context parent;

        Context(Lexed lx, KtFile file, @Nullable KtClass enclosing, List<Variable> variables,
                List<KtCallable> localFunctions, List<String> receivers, @Nullable Context parent) {
            this.lx = lx;
            this.file = file;
            this.enclosing = enclosing;
            this.variables = variables;
            this.localFunctions = localFunctions;
            this.receivers = receivers;
            this.parent = parent;
            for (Variable v : variables) {
                if (v.home == null) v.home = this;
            }
        }

        /** The same place with more names in scope: the inside of a lambda. */
        Context child(List<Variable> more, @Nullable String receiver) {
            List<String> inner = receivers;
            if (receiver != null) {
                inner = new ArrayList<>(receivers);
                inner.add(receiver);
            }
            return new Context(lx, file, enclosing, more, Collections.<KtCallable>emptyList(), inner, this);
        }

        @Nullable
        Variable variable(String name) {
            for (Context c = this; c != null; c = c.parent) {
                for (int i = c.variables.size() - 1; i >= 0; i--) {
                    if (c.variables.get(i).name.equals(name)) return c.variables.get(i);
                }
            }
            return null;
        }

        @Nullable
        String thisType() {
            return receivers.isEmpty() ? null : receivers.get(receivers.size() - 1);
        }
    }

    /** What a lambda is given by the function it is passed to. */
    static final class LambdaInfo {
        @Nullable final String receiver;
        final List<String> params;
        /**
         * What the lambda has to give back, as far as the call settles it:
         * {@code Boolean} for {@code filter}; null when it is left to the
         * lambda, like {@code map}'s {@code R}, or not known.
         */
        @Nullable final String result;

        LambdaInfo(@Nullable String receiver, List<String> params) {
            this(receiver, params, null);
        }

        LambdaInfo(@Nullable String receiver, List<String> params, @Nullable String result) {
            this.receiver = receiver;
            this.params = params;
            this.result = result;
        }
    }

    private static final String UNKNOWN = "";
    private static final LambdaInfo NO_LAMBDA = new LambdaInfo(null, Collections.<String>emptyList());

    private final KotlinTypes types;
    private final Map<Variable, String> variableTypes = new IdentityHashMap<>();
    private final Map<KtCallable, String> inferred = new IdentityHashMap<>();
    private final Map<String, LambdaInfo> lambdas = new HashMap<>();
    private final Map<Lexed, KotlinSmartCasts> casts = new IdentityHashMap<>();
    private int budget = 5000;
    private int depth;

    KotlinTyper(@NonNull KotlinTypes types) {
        this.types = types;
    }

    // ── Entry points ────────────────────────────────────────────────────────

    /** The type of the expression in tokens {@code from..to}, or null. */
    @Nullable
    String typeOf(int from, int to, @NonNull Context cx) {
        Typed typed = expression(from, to, cx);
        return typed == null ? null : typed.type;
    }

    @Nullable
    Typed expression(int from, int to, @NonNull Context cx) {
        if (from >= to || --budget < 0 || depth > 48) return null;
        depth++;
        try {
            return expression0(from, to, cx);
        } catch (RuntimeException broken) {
            return null;
        } finally {
            depth--;
        }
    }

    @Nullable
    String typeOfVariable(@NonNull Variable v, @NonNull Context cx) {
        String known = variableTypes.get(v);
        if (known != null) return known.equals(UNKNOWN) ? null : known;
        variableTypes.put(v, UNKNOWN);                    // a variable defined through itself
        Context home = v.home instanceof Context ? (Context) v.home : cx;
        String type = null;
        if (v.declaredType != null) {
            type = v.declaredType;
        } else if (v.lambdaOpen >= 0) {
            LambdaInfo info = lambdaInfo(v.lambdaOpen, home);
            if (info != null && v.lambdaParam < info.params.size()) type = info.params.get(v.lambdaParam);
        } else if (v.initFrom >= 0) {
            type = typeOf(v.initFrom, v.initTo, home);
            if (v.delegated) type = delegateValue(type);
            if (v.loopElement) type = elementType(type, home);
        }
        if (v.component >= 0 && (v.declaredType == null || v.lambdaOpen >= 0)) {
            type = componentType(type, v.component, home);
        }
        variableTypes.put(v, type == null ? UNKNOWN : type);
        return type;
    }

    /** The type of the variable at token {@code index}: narrower than declared after a check. */
    @Nullable
    String typeOfVariableAt(@NonNull Variable v, int index, @NonNull Context cx) {
        String declared = typeOfVariable(v, cx);
        String narrowed = cast(v.name, index, cx);
        return narrowed != null && cx.variable(v.name) == v ? narrowed : declared;
    }

    /** The checks made in the source {@code lx} came from. */
    @NonNull
    KotlinSmartCasts casts(@NonNull Lexed lx) {
        KotlinSmartCasts known = casts.get(lx);
        if (known == null) casts.put(lx, known = KotlinSmartCasts.of(lx));
        return known;
    }

    /** The type {@code path} has been checked to be at token {@code index}, or null. */
    @Nullable
    private String cast(String path, int index, Context cx) {
        List<KotlinSmartCasts.Fact> facts = casts(cx.lx).at(path, index);
        if (facts.isEmpty()) return null;
        int dot = path.indexOf('.');
        Variable v = cx.variable(dot < 0 ? path : path.substring(0, dot));
        int declaredAt = v == null ? -1 : v.nameIndex >= 0 ? v.nameIndex : v.lambdaOpen >= 0 ? v.lambdaOpen : v.initFrom;
        for (KotlinSmartCasts.Fact fact : facts) {
            // Declared after the check: another variable of the same name, such as an inner "it".
            if (declaredAt <= fact.origin) return fact.type;
        }
        return null;
    }

    /** {@code typed}, the value of the path in tokens {@code from..to}, as the checks made before it leave it. */
    @Nullable
    private Typed narrowed(@Nullable Typed typed, int from, int to, Context cx) {
        if (typed != null && (typed.type == null || typed.unstable)) return typed;
        String path = KotlinSmartCasts.path(cx.lx, from, to);
        // What "this" has been checked to be is among the receivers.
        String type = path == null || path.equals("this") ? null : cast(path, from, cx);
        if (type == null) return typed;
        return new Typed(type, null, null, typed == null ? null : typed.type, false);
    }

    /** The type of a member as code in the buffer would write it. */
    @Nullable
    String typeOfMember(@NonNull Member m) {
        if (m.decl == null) return m.type;
        if (m.type != null) return types.qualify(m.type, m.decl.file, m.decl.owner);
        return inferred(m.decl);
    }

    /** The type of a declaration that does not state one, read off its initializer. */
    @Nullable
    private String inferred(KtCallable decl) {
        String known = inferred.get(decl);
        if (known != null) return known.equals(UNKNOWN) ? null : known;
        inferred.put(decl, UNKNOWN);
        String type = null;
        if (decl.initText == null) {
            if (decl.isFunction()) type = "Unit";
        } else if (--budget > 0) {
            Lexed lx = KotlinLexer.lex(decl.initText);
            List<Variable> params = new ArrayList<>();
            for (Param p : decl.params) {
                Variable v = new Variable(p.name);
                v.declaredType = p.type == null ? "Any" : p.type;
                params.add(v);
            }
            List<String> receivers = new ArrayList<>();
            List<KtClass> chain = new ArrayList<>();
            for (KtClass c = decl.owner; c != null; c = c.outer) chain.add(0, c);
            for (KtClass c : chain) receivers.add(c.selfType());
            if (decl.receiver != null) receivers.add(decl.receiver);
            Context cx = new Context(lx, decl.file, decl.owner, params,
                    Collections.<KtCallable>emptyList(), receivers, null);
            type = typeOf(0, lx.tokens.size() - 1, cx);
            if (decl.delegated) type = delegateValue(type);
            type = types.qualify(type, decl.file, decl.owner);
        }
        inferred.put(decl, type == null ? UNKNOWN : type);
        return type;
    }

    /** {@code by lazy { … }} holds what the lambda returns; other delegates are not followed. */
    @Nullable
    private static String delegateValue(@Nullable String delegateType) {
        if (delegateType == null || !Types.erasure(delegateType).equals("Lazy")) return null;
        List<String> args = Types.typeArguments(delegateType);
        return args.isEmpty() ? null : args.get(0);
    }

    /** What iterating over a value of {@code type} yields. */
    @Nullable
    String elementType(@Nullable String type, @NonNull Context cx) {
        if (type == null) return null;
        for (Member m : types.membersOf(type, cx.file, cx.enclosing)) {
            if (m.isCallable() && m.name.equals("iterator") && m.paramTypes.isEmpty()) {
                List<String> args = Types.typeArguments(typeOfMember(m));
                if (!args.isEmpty()) return args.get(0);
            }
        }
        return null;
    }

    @Nullable
    private String componentType(@Nullable String type, int index, Context cx) {
        if (type == null) return null;
        String wanted = "component" + (index + 1);
        for (Member m : types.membersOf(type, cx.file, cx.enclosing)) {
            if (m.isCallable() && m.name.equals(wanted) && m.paramTypes.isEmpty()) return typeOfMember(m);
        }
        // Map.Entry and the like: the components are the type arguments, in order.
        List<String> args = Types.typeArguments(KotlinTypes.stripNullable(type));
        if (index < args.size()) return args.get(index);
        return args.size() == 1 ? args.get(0) : null;
    }

    // ── Expressions ─────────────────────────────────────────────────────────

    @Nullable
    private Typed expression0(int from, int to, Context cx) {
        Lexed lx = cx.lx;
        Token first = lx.at(from);
        if (first.is("return") || first.is("throw") || first.is("break") || first.is("continue")) {
            return Typed.value("Nothing");
        }
        if (first.is("if")) return ifExpression(from, to, cx);
        if (first.is("when")) return whenExpression(from, to, cx);
        if (first.is("try") && lx.at(from + 1).is("{") && lx.match[from + 1] > from) {
            return blockResult(from + 1, cx, Collections.<Variable>emptyList(), null, false);
        }
        if (first.is("object") && lx.at(from + 1).is(":")) {
            int end = KotlinSourceParser.typeEnd(lx, from + 2, to);
            return Typed.value(KotlinSourceParser.typeText(lx.tokens, from + 2, end));
        }

        // The operator that binds loosest decides what kind of expression this is.
        int best = -1;
        int bestLevel = Integer.MAX_VALUE;
        for (int i = from; i < to; i++) {
            Token tok = lx.at(i);
            if (lx.match[i] > i) {
                i = lx.match[i];
                continue;
            }
            if (tok.is("<")) {
                int close = lx.closeAngle(i, to);
                if (close > 0 && typeArgumentsEndAt(lx, close, to)) {
                    i = close;
                    continue;
                }
            }
            if (i == from) continue;
            int level = binaryLevel(lx, i, to);
            if (level > 0 && level <= bestLevel) {
                best = i;
                bestLevel = level;
            }
        }
        if (best >= 0) return binary(from, best, bestLevel, to, cx);

        if (first.is("!")) return Typed.value("Boolean");
        if (first.is("-") || first.is("+") || first.is("++") || first.is("--")) {
            return expression(from + 1, to, cx);
        }
        return chain(from, to, cx);
    }

    private static boolean typeArgumentsEndAt(Lexed lx, int close, int to) {
        if (close + 1 >= to) return true;
        Token next = lx.at(close + 1);
        return next.is("(") || next.is(".") || next.is("?.") || next.is("::") || next.is("{")
                || next.is("?") || next.is(")") || next.is(",") || next.is(">");
    }

    /** How loosely the token at {@code i} binds as a binary operator; 0 when it is not one. */
    private static int binaryLevel(Lexed lx, int i, int to) {
        Token tok = lx.at(i);
        Token before = lx.at(i - 1);
        if (tok.kind == Kind.OPERATOR) {
            switch (tok.text) {
                case "=":
                    // ">=" is lexed as two tokens so that generics close cleanly.
                    return before.is(">") && before.end == tok.start ? 4 : 1;
                case "+=": case "-=": case "*=": case "/=": case "%=":
                    return 1;
                case "||": case "&&":
                    return 2;
                case "==": case "!=": case "===": case "!==":
                    return 3;
                case "<": case ">": case "<=":
                    return 4;
                case "!":
                    return (lx.at(i + 1).is("in") || lx.at(i + 1).is("is"))
                            && KotlinScope.endsOperand(before) ? 5 : 0;
                case "?:":
                    return 6;
                case "..": case "..<":
                    return 8;
                case "+": case "-":
                    return KotlinScope.endsOperand(before) ? 9 : 0;
                case "*": case "/": case "%":
                    return 10;
                default:
                    return 0;
            }
        }
        if (tok.kind != Kind.IDENTIFIER) return 0;
        if (tok.is("in") || tok.is("is")) return 5;
        if (tok.is("as")) return 11;
        // An infix call: a to b, 0 until n.
        if (tok.isName() && !before.is(".") && !before.is("?.") && !before.is("::")
                && KotlinScope.endsOperand(before) && i + 1 < to && !tok.newlineBefore) {
            Token next = lx.at(i + 1);
            boolean operand = next.kind == Kind.NUMBER || next.kind == Kind.STRING
                    || next.kind == Kind.CHAR || next.isIdentifier() && !next.is("else")
                    || next.is("-");
            if (operand && !next.newlineBefore) return 7;
        }
        return 0;
    }

    @Nullable
    private Typed binary(int from, int op, int level, int to, Context cx) {
        Lexed lx = cx.lx;
        switch (level) {
            case 1:
                return Typed.value("Unit");
            case 2: case 3: case 4: case 5:
                return Typed.value("Boolean");
            case 6: {
                String left = typeOf(from, op, cx);
                if (left != null && !left.equals("Nothing?")) return Typed.value(KotlinTypes.stripNullable(left));
                return expression(op + 1, to, cx);
            }
            case 7: {
                String left = typeOf(from, op, cx);
                if (left == null) return null;
                List<Member> named = named(types.membersOf(left, cx.file, cx.enclosing), lx.at(op).text, true);
                if (named.isEmpty()) return null;
                Member m = named.get(0);
                Map<String, String> bindings = new HashMap<>();
                if (!m.paramTypes.isEmpty() && KotlinTypes.mentions(m.type, m.typeParameters)) {
                    KotlinTypes.unify(m.paramTypes.get(0), typeOf(op + 1, to, cx), m.typeParameters, bindings);
                }
                return Typed.value(KotlinTypes.substitute(typeOfMember(m), bindings));
            }
            case 8: {
                String left = typeOf(from, op, cx);
                if ("Long".equals(left)) return Typed.value("LongRange");
                if ("Char".equals(left)) return Typed.value("CharRange");
                return Typed.value("IntRange");
            }
            case 9: case 10: {
                String left = typeOf(from, op, cx);
                if ("String".equals(left)) return Typed.value("String");
                String right = typeOf(op + 1, to, cx);
                if (left == null) return Typed.value(right);
                if (isNumber(left) && isNumber(right)) return Typed.value(wider(left, right));
                return Typed.value(left);
            }
            case 11: {
                int start = op + 1;
                boolean safe = lx.at(start).is("?");
                if (safe) start++;
                int end = KotlinSourceParser.typeEnd(lx, start, to);
                String type = KotlinSourceParser.typeText(lx.tokens, start, end);
                if (type.isEmpty()) return null;
                return Typed.value(safe && !type.endsWith("?") ? type + "?" : type);
            }
            default:
                return null;
        }
    }

    private static boolean isNumber(@Nullable String type) {
        return type != null && rank(type) > 0;
    }

    private static int rank(String type) {
        switch (type) {
            case "Byte": return 1;
            case "Short": return 2;
            case "Int": return 3;
            case "Long": return 4;
            case "Float": return 5;
            case "Double": return 6;
            default: return 0;
        }
    }

    private static String wider(String a, String b) {
        String wide = rank(a) >= rank(b) ? a : b;
        return rank(wide) < 3 ? "Int" : wide;
    }

    /** {@code if (c) a else b} has the type of its first branch. */
    @Nullable
    private Typed ifExpression(int from, int to, Context cx) {
        Lexed lx = cx.lx;
        int open = from + 1;
        if (!lx.at(open).is("(") || lx.match[open] < open) return null;
        int then = lx.match[open] + 1;
        if (then >= to) return null;
        if (lx.at(then).is("{") && lx.match[then] > then) {
            return blockResult(then, cx, Collections.<Variable>emptyList(), null, false);
        }
        int end = then;
        while (end < to && !lx.at(end).is("else")) {
            end = lx.match[end] > end ? lx.match[end] + 1 : end + 1;
        }
        return expression(then, Math.min(end, to), cx);
    }

    /** A {@code when} has the type of its first branch. */
    @Nullable
    private Typed whenExpression(int from, int to, Context cx) {
        Lexed lx = cx.lx;
        int body = from + 1;
        if (lx.at(body).is("(") && lx.match[body] > body) body = lx.match[body] + 1;
        if (!lx.at(body).is("{") || lx.match[body] < body) return null;
        int close = lx.match[body];
        for (int i = body + 1; i < close; i++) {
            if (lx.match[i] > i) {
                i = lx.match[i];
                continue;
            }
            if (!lx.at(i).is("->")) continue;
            int start = i + 1;
            if (lx.at(start).is("{") && lx.match[start] > start) {
                return blockResult(start, cx, Collections.<Variable>emptyList(), null, false);
            }
            return expression(start, lx.expressionEnd(start, close), cx);
        }
        return null;
    }

    /**
     * The value of the block that opens at {@code open}: the type of its last
     * statement, with the block's own locals — and whatever the caller adds —
     * in scope.
     */
    @Nullable
    private Typed blockResult(int open, Context cx, List<Variable> given, @Nullable String receiver,
                              boolean lambda) {
        Lexed lx = cx.lx;
        int close = lx.match[open];
        if (close < open) return null;
        int start = open + 1;
        if (lambda) {
            int arrow = KotlinScope.lambdaArrow(lx, open);
            if (arrow > 0 && arrow < close) start = arrow + 1;
        }

        List<Variable> locals = new ArrayList<>(given);
        int last = -1;
        int lastEnd = -1;
        int i = start;
        while (i < close) {
            if (lx.at(i).is(";")) {
                i++;
                continue;
            }
            int end = lx.expressionEnd(i, close);
            if (end <= i) end = i + 1;
            if (lx.at(i).is("val") || lx.at(i).is("var")) {
                int[] next = new int[1];
                locals.addAll(KotlinScope.localDeclaration(lx, i, close, next));
                last = -1;
            } else {
                last = i;
                lastEnd = end;
            }
            i = end;
        }
        if (last < 0) return Typed.value("Unit");
        Context inner = cx.child(locals, receiver);
        return expression(last, lastEnd, inner);
    }

    // ── Call chains ─────────────────────────────────────────────────────────

    @Nullable
    private Typed chain(int from, int to, Context cx) {
        Lexed lx = cx.lx;
        int i = from;
        Token tok = lx.at(i);
        Typed cur;
        if (tok.kind == Kind.STRING) {
            while (i < to && !lx.at(i).closesString) {
                // Step over the expressions between the pieces of the literal.
                if (lx.at(i + 1).kind == Kind.TEMPLATE_OPEN && lx.match[i + 1] > i) i = lx.match[i + 1] + 1;
                else break;
            }
            i++;
            cur = Typed.value("String");
        } else if (tok.kind == Kind.NUMBER) {
            cur = Typed.value(numberType(tok.text));
            i++;
        } else if (tok.kind == Kind.CHAR) {
            cur = Typed.value("Char");
            i++;
        } else if (tok.is("true") || tok.is("false")) {
            cur = Typed.value("Boolean");
            i++;
        } else if (tok.is("null")) {
            cur = Typed.value("Nothing?");
            i++;
        } else if (tok.is("this")) {
            i++;
            String type = cx.thisType();
            if (lx.at(i).is("@") && lx.at(i + 1).isIdentifier()) {
                String label = lx.at(i + 1).text;
                for (String receiver : cx.receivers) {
                    if (Types.simpleName(Types.erasure(receiver)).equals(label)) type = receiver;
                }
                i += 2;
            }
            cur = Typed.value(type);
        } else if (tok.is("super")) {
            i++;
            if (lx.at(i).is("<") && lx.closeAngle(i, to) > 0) i = lx.closeAngle(i, to) + 1;
            KtClass c = cx.enclosing;
            String parent = c == null || c.superTypes.isEmpty() ? "Any"
                    : types.qualify(c.superTypes.get(0), c.file, c.outer);
            cur = Typed.value(parent);
        } else if (tok.is("(")) {
            int close = lx.match[i];
            if (close < i || close > to) return null;
            cur = expression(i + 1, close, cx);
            i = close + 1;
        } else if (tok.isName()) {
            int[] next = {i};
            cur = nameOrCall(null, i, to, cx, next);
            i = next[0];
            if (i == from + 1) cur = narrowed(cur, from, i, cx);
        } else {
            return null;
        }

        boolean path = i == from + 1;                 // only names and dots so far
        while (i < to && cur != null) {
            tok = lx.at(i);
            if (!tok.is(".") && !tok.is("?.")) path = false;
            if (tok.is(".") || tok.is("?.")) {
                if (i + 1 >= to || !lx.at(i + 1).isIdentifier()) break;
                boolean safe = tok.is("?.");
                int[] next = {i + 1};
                Typed result = nameOrCall(cur, i + 1, to, cx, next);
                if (result == null && cur.declared != null) {
                    result = nameOrCall(Typed.value(cur.declared), i + 1, to, cx, next);
                }
                if (result != null && safe && result.type != null && !result.type.endsWith("?")) {
                    result = new Typed(result.type + "?", null, null, null, result.unstable);
                }
                path = path && next[0] == i + 2;
                i = next[0];
                cur = path ? narrowed(result, from, i, cx) : result;
            } else if (tok.is("!!")) {
                if (cur.type != null) cur = Typed.value(KotlinTypes.stripNullable(cur.type));
                i++;
            } else if (tok.is("[")) {
                int close = lx.match[i];
                cur = Typed.value(indexed(cur.type, cx));
                i = close > i ? close + 1 : to;
            } else if (tok.is("(") && !tok.newlineBefore && lx.match[i] > i) {
                FunctionType function = FunctionType.parse(cur.type);
                cur = function == null ? null : Typed.value(function.returnType);
                i = lx.match[i] + 1;
            } else if (tok.is("++") || tok.is("--")) {
                i++;
            } else {
                break;
            }
        }
        return cur;
    }

    private static String numberType(String text) {
        String t = text.toLowerCase(java.util.Locale.ROOT);
        boolean hex = t.startsWith("0x");
        if (t.endsWith("l")) return "Long";
        if (!hex && (t.endsWith("f"))) return "Float";
        if (!hex && (t.indexOf('.') >= 0 || t.indexOf('e') >= 0)) return "Double";
        String digits = t.replace("_", "").replace("u", "");
        return !hex && digits.length() > 10 ? "Long" : "Int";
    }

    @Nullable
    private String indexed(@Nullable String type, Context cx) {
        if (type == null) return null;
        for (Member m : types.membersOf(type, cx.file, cx.enclosing)) {
            if (m.isCallable() && m.name.equals("get") && m.paramTypes.size() == 1) return typeOfMember(m);
        }
        return null;
    }

    /**
     * Types the name at {@code nameIndex} with whatever follows it directly —
     * type arguments, an argument list, a trailing lambda — either on its own
     * or as a member of {@code receiver}.
     *
     * @param next receives the index of the first token after it
     */
    @Nullable
    private Typed nameOrCall(@Nullable Typed receiver, int nameIndex, int to, Context cx, int[] next) {
        Lexed lx = cx.lx;
        String name = unquote(lx.at(nameIndex).text);
        int j = nameIndex + 1;
        List<String> typeArgs = null;
        if (j < to && lx.at(j).is("<")) {
            int close = lx.closeAngle(j, to);
            if (close > 0 && typeArgumentsEndAt(lx, close, to)) {
                typeArgs = Types.splitTopLevel(KotlinSourceParser.typeText(lx.tokens, j + 1, close));
                j = close + 1;
            }
        }
        int args = -1;
        int lambda = -1;
        if (j < to && lx.at(j).is("(") && !lx.at(j).newlineBefore && lx.match[j] > j) {
            args = j;
            j = lx.match[j] + 1;
        }
        if (j < to && lx.at(j).is("{") && !lx.at(j).newlineBefore && lx.match[j] > j) {
            lambda = j;
            j = lx.match[j] + 1;
        }
        next[0] = j;
        boolean call = args >= 0 || lambda >= 0;

        if (receiver == null) {
            return call ? callUnqualified(name, typeArgs, args, lambda, cx) : named(name, cx);
        }
        if (receiver.packageName != null) {
            String qualified = receiver.packageName + "." + name;
            ClassRef ref = types.findQualified(qualified);
            if (ref != null) return call ? constructed(ref, typeArgs, args, cx) : new Typed(null, ref, null);
            return isPackage(qualified) ? new Typed(null, null, qualified) : null;
        }
        List<Member> members = receiver.classRef != null ? types.staticMembersOf(receiver.classRef)
                : types.membersOf(receiver.type, cx.file, cx.enclosing);
        if (call) {
            List<Member> candidates = named(members, name, true);
            if (!candidates.isEmpty()) return Typed.value(callResult(candidates, typeArgs, args, lambda, cx));
            for (Member m : members) {
                if (!m.name.equals(name)) continue;
                if (m.kind == Member.Kind.TYPE && m.nested != null) return constructed(m.nested, typeArgs, args, cx);
                FunctionType function = FunctionType.parse(typeOfMember(m));
                if (function != null) return Typed.value(function.returnType);
            }
            return null;
        }
        for (Member m : members) {
            if (!m.name.equals(name) || m.isCallable()) continue;
            if (m.kind == Member.Kind.TYPE && m.nested != null) return new Typed(null, m.nested, null);
            return Typed.property(typeOfMember(m), m);
        }
        return null;
    }

    private static String unquote(String identifier) {
        return identifier.length() > 2 && identifier.charAt(0) == '`'
                ? identifier.substring(1, identifier.length() - 1) : identifier;
    }

    private static List<Member> named(List<Member> members, String name, boolean callable) {
        List<Member> out = new ArrayList<>();
        for (Member m : members) {
            if (m.name.equals(name) && m.isCallable() == callable) out.add(m);
        }
        return out;
    }

    /** What a bare name refers to: a variable, a property in scope, a class, a package. */
    @Nullable
    Typed named(@NonNull String name, @NonNull Context cx) {
        Variable v = cx.variable(name);
        if (v != null) return Typed.value(typeOfVariable(v, cx));
        for (int i = cx.receivers.size() - 1; i >= 0; i--) {
            String receiver = cx.receivers.get(i);
            for (Member m : types.membersOf(receiver, cx.file, cx.enclosing)) {
                if (m.name.equals(name) && !m.isCallable() && !m.extension) {
                    return Typed.property(typeOfMember(m), m);
                }
            }
            ClassRef ref = types.resolve(receiver, cx.file, cx.enclosing);
            if (ref != null && ref.kotlin != null) {
                for (Member m : types.staticMembersOf(ref)) {
                    if (!m.name.equals(name) || m.isCallable()) continue;
                    if (m.kind == Member.Kind.TYPE && m.nested != null) return new Typed(null, m.nested, null);
                    return Typed.value(typeOfMember(m));
                }
            }
        }
        for (KtCallable c : topLevel(name, cx)) {
            if (c.isProperty() && c.receiver == null) return Typed.value(typeOfMember(types.fromCallable(c)));
        }
        if (name.isEmpty()) return null;
        // Classes start with a capital; a lower-case word that is nothing else may be a package.
        if (Character.isLowerCase(name.charAt(0))) {
            return isPackage(name) ? new Typed(null, null, name) : null;
        }
        ClassRef ref = types.resolve(name, cx.file, cx.enclosing);
        return ref == null ? null : new Typed(null, ref, null);
    }

    /** Top-level declarations called {@code name}: the buffer's first, then the nearest in the project. */
    List<KtCallable> topLevel(String name, Context cx) {
        List<KtCallable> out = new ArrayList<>();
        for (KtCallable c : types.buffer.callables) {
            if (c.name.equals(name)) out.add(c);
        }
        if (cx.file != types.buffer) {
            for (KtCallable c : cx.file.callables) {
                if (c.name.equals(name)) out.add(c);
            }
        }
        if (types.project != null) {
            List<KtCallable> elsewhere = new ArrayList<>();
            for (KtCallable c : types.project.callables()) {
                if (!c.name.equals(name) || types.isBufferCopy(c.file)) continue;
                if (c.file.packageName.equals(cx.file.packageName)) out.add(c);
                else elsewhere.add(c);
            }
            out.addAll(elsewhere);
        }
        List<KtCallable> notImported = new ArrayList<>();
        for (KotlinLibraryIndex library : types.libraries) {
            for (KtCallable c : library.named(name)) (types.isVisible(c) ? out : notImported).add(c);
        }
        for (KtCallable c : KotlinStdLibrary.file().callables) {
            if (c.name.equals(name)) out.add(c);
        }
        if (out.isEmpty()) out.addAll(notImported);
        return out;
    }

    /** Whether some class known to the project lives in, or below, this package. */
    boolean isPackage(@NonNull String name) {
        String prefix = name + ".";
        if (name.equals("java") || name.equals("javax") || name.equals("kotlin") || name.equals("android")) {
            return true;
        }
        if (types.project != null) {
            for (String pkg : types.project.packages()) {
                if (pkg.equals(name) || pkg.startsWith(prefix)) return true;
            }
        }
        if (types.env.project != null) {
            for (String pkg : types.env.project.packages()) {
                if (pkg.equals(name) || pkg.startsWith(prefix)) return true;
            }
        }
        for (JarIndex jar : types.env.jars) {
            if (jar.hasPackage(name)) return true;
        }
        for (String known : KnownClasses.all()) {
            if (known.startsWith(prefix)) return true;
        }
        return false;
    }

    // ── Calls ───────────────────────────────────────────────────────────────

    /** Every function a bare call of {@code name} could mean, nearest first. */
    @NonNull
    List<Member> functionsNamed(@NonNull String name, @NonNull Context cx) {
        List<Member> out = new ArrayList<>();
        for (Context c = cx; c != null; c = c.parent) {
            for (KtCallable f : c.localFunctions) {
                if (f.name.equals(name)) out.add(types.fromCallable(f));
            }
        }
        for (int i = cx.receivers.size() - 1; i >= 0; i--) {
            String receiver = cx.receivers.get(i);
            for (Member m : types.membersOf(receiver, cx.file, cx.enclosing)) {
                // The scope functions are not called on an implicit receiver: run { } is the top-level one.
                if (m.name.equals(name) && m.isCallable() && m.depth < KotlinTypes.SCOPE_DEPTH) out.add(m);
            }
            ClassRef ref = types.resolve(receiver, cx.file, cx.enclosing);
            if (ref != null && ref.kotlin != null) {
                out.addAll(named(types.staticMembersOf(ref), name, true));
            }
        }
        for (KtCallable c : topLevel(name, cx)) {
            if (c.isFunction() && c.receiver == null) out.add(types.fromCallable(c));
        }
        return out;
    }

    @Nullable
    private Typed callUnqualified(String name, @Nullable List<String> typeArgs, int args, int lambda,
                                  Context cx) {
        List<Member> candidates = functionsNamed(name, cx);
        if (!candidates.isEmpty()) return Typed.value(callResult(candidates, typeArgs, args, lambda, cx));
        Variable v = cx.variable(name);
        if (v != null) {
            FunctionType function = FunctionType.parse(typeOfVariable(v, cx));
            return function == null ? null : Typed.value(function.returnType);
        }
        ClassRef ref = types.resolve(name, cx.file, cx.enclosing);
        return ref == null ? null : constructed(ref, typeArgs, args, cx);
    }

    /** The type that {@code Name(args)} makes, type arguments included where they can be told. */
    @Nullable
    private Typed constructed(ClassRef ref, @Nullable List<String> typeArgs, int args, Context cx) {
        String base = ref.kotlin != null && ref.kotlin.local ? ref.kotlin.name : ref.qualifiedName();
        if (ref.isBuiltin()) base = ref.simpleName();
        if (typeArgs != null && !typeArgs.isEmpty()) return Typed.value(base + "<" + join(typeArgs) + ">");
        if (ref.kotlin == null || ref.kotlin.typeParameters.isEmpty() || args < 0) return Typed.value(base);

        KtClass c = ref.kotlin;
        Map<String, String> bindings = new HashMap<>();
        List<int[]> ranges = arguments(cx.lx, args);
        for (int k = 0; k < ranges.size() && k < c.primaryParams.size(); k++) {
            String declared = c.primaryParams.get(k).type;
            if (!KotlinTypes.mentions(declared, c.typeParameters)) continue;
            KotlinTypes.unify(declared, typeOf(ranges.get(k)[0], ranges.get(k)[1], cx), c.typeParameters, bindings);
        }
        List<String> resolvedArgs = new ArrayList<>();
        for (String parameter : c.typeParameters) {
            String bound = bindings.get(parameter);
            if (bound == null) return Typed.value(base);
            resolvedArgs.add(bound);
        }
        return Typed.value(base + "<" + join(resolvedArgs) + ">");
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    /** Token ranges of the arguments between the parentheses at {@code open}; names of named ones skipped. */
    static List<int[]> arguments(Lexed lx, int open) {
        List<int[]> out = new ArrayList<>();
        int close = lx.match[open];
        if (close < open) return out;
        int start = open + 1;
        for (int i = open + 1; i <= close; i++) {
            Token tok = lx.at(i);
            if (i < close && lx.match[i] > i) {
                i = lx.match[i];
                continue;
            }
            if (i < close && tok.is("<") && lx.closeAngle(i, close) > 0) {
                i = lx.closeAngle(i, close);
                continue;
            }
            if (i == close || tok.is(",")) {
                if (i > start) {
                    int from = start;
                    if (lx.at(from).isName() && lx.at(from + 1).is("=") && from + 2 < i) from += 2;
                    if (lx.at(from).is("*")) from++;                       // a spread array
                    out.add(new int[] {from, i});
                }
                start = i + 1;
            }
        }
        return out;
    }

    /** Picks the overload that fits the call and returns its result type, type variables resolved. */
    @Nullable
    private String callResult(List<Member> candidates, @Nullable List<String> typeArgs, int args, int lambda,
                              Context cx) {
        Lexed lx = cx.lx;
        List<int[]> ranges = args >= 0 ? arguments(lx, args) : Collections.<int[]>emptyList();
        Member m = pick(candidates, ranges.size() + (lambda >= 0 ? 1 : 0), lambda >= 0);
        String result = typeOfMember(m);
        if (result == null || m.typeParameters.isEmpty() || !KotlinTypes.mentions(result, m.typeParameters)) {
            return result;
        }
        Map<String, String> bindings = bindings(m, typeArgs, ranges, cx);
        if (lambda >= 0 && !m.paramTypes.isEmpty()) {
            String declared = KotlinTypes.substitute(m.paramTypes.get(m.paramTypes.size() - 1), bindings);
            lambdaResult(declared, lambda, m, bindings, cx);
        }
        return KotlinTypes.substitute(result, bindings);
    }

    private static Member pick(List<Member> candidates, int argumentCount, boolean trailingLambda) {
        Member loose = null;
        for (Member m : candidates) {
            int n = m.paramTypes.size();
            boolean lambdaFits = !trailingLambda
                    || n > 0 && KotlinTypes.isFunctionType(m.paramTypes.get(n - 1));
            if (!lambdaFits) continue;
            if (n == argumentCount) return m;
            if (loose == null && (m.vararg || n > argumentCount)) loose = m;
        }
        return loose != null ? loose : candidates.get(0);
    }

    /** Type variables of {@code m}, from explicit type arguments or from the arguments passed. */
    private Map<String, String> bindings(Member m, @Nullable List<String> typeArgs, List<int[]> ranges,
                                         Context cx) {
        Map<String, String> bindings = new HashMap<>();
        if (typeArgs != null && typeArgs.size() == m.typeParameters.size()) {
            for (int i = 0; i < typeArgs.size(); i++) bindings.put(m.typeParameters.get(i), typeArgs.get(i));
            return bindings;
        }
        for (int k = 0; k < ranges.size() && !m.paramTypes.isEmpty(); k++) {
            int index = Math.min(k, m.paramTypes.size() - 1);
            String declared = m.paramTypes.get(index);
            if (!KotlinTypes.mentions(declared, m.typeParameters)) continue;
            int from = ranges.get(k)[0];
            int to = ranges.get(k)[1];
            if (cx.lx.at(from).is("{") && cx.lx.match[from] == to - 1) {
                lambdaResult(KotlinTypes.substitute(declared, bindings), from, m, bindings, cx);
            } else {
                KotlinTypes.unify(declared, typeOf(from, to, cx), m.typeParameters, bindings);
            }
        }
        return bindings;
    }

    /** Binds the type variable a lambda's result stands for, by typing the lambda's body. */
    private void lambdaResult(String declared, int open, Member m, Map<String, String> bindings, Context cx) {
        FunctionType function = FunctionType.parse(declared);
        if (function == null || !KotlinTypes.mentions(function.returnType, m.typeParameters)) return;
        List<Variable> params = new ArrayList<>();
        KotlinScope.lambdaParameters(cx.lx, open, Integer.MAX_VALUE, params);
        for (Variable v : params) {
            if (v.declaredType == null && v.lambdaParam < function.params.size() && v.component < 0) {
                v.declaredType = function.params.get(v.lambdaParam);
            }
        }
        if (function.params.size() != 1 && params.size() == 1 && params.get(0).name.equals("it")
                && params.get(0).declaredType == null) {
            params.clear();
        }
        // Typed here and now, so their own lookup of the lambda finds this very call.
        lambdas.put(key(cx.lx, open), new LambdaInfo(function.receiver, function.params));
        Typed body = blockResult(open, cx, params, function.receiver, true);
        if (body != null && body.type != null) {
            KotlinTypes.unify(function.returnType, body.type, m.typeParameters, bindings);
        }
    }

    private static String key(Lexed lx, int open) {
        return System.identityHashCode(lx) + ":" + open;
    }

    /**
     * What the lambda that opens at {@code open} receives: found by reading
     * the call it is an argument of.
     */
    @Nullable
    LambdaInfo lambdaInfo(int open, @NonNull Context cx) {
        String key = key(cx.lx, open);
        LambdaInfo known = lambdas.get(key);
        if (known != null) return known == NO_LAMBDA ? null : known;
        lambdas.put(key, NO_LAMBDA);
        LambdaInfo info = null;
        if (--budget > 0) {
            try {
                info = lambdaInfo0(open, cx);
            } catch (RuntimeException broken) {
                info = null;
            }
        }
        lambdas.put(key, info == null ? NO_LAMBDA : info);
        return info;
    }

    @Nullable
    private LambdaInfo lambdaInfo0(int open, Context cx) {
        Lexed lx = cx.lx;
        if (open < 1) return null;
        int p = open - 1;
        Token before = lx.at(p);
        int callee;
        int args = -1;
        int position = -1;                      // -1: the trailing lambda
        String argumentName = null;
        if (before.is(")") && lx.match[p] >= 0) {
            args = lx.match[p];
            callee = calleeBefore(lx, args);
        } else if (before.isName()) {
            callee = p;
        } else if (before.is(">") && lx.openAngle(p) > 0) {
            callee = lx.openAngle(p) - 1;
        } else if (before.is("(") || before.is(",") || before.is("=")) {
            int k = p;
            if (before.is("=")) {
                argumentName = lx.at(p - 1).text;
                k = p - 2;
            }
            int commas = 0;
            while (k >= 0 && !lx.at(k).is("(")) {
                Token tok = lx.at(k);
                if ((tok.is(")") || tok.is("]") || tok.is("}")) && lx.match[k] >= 0) {
                    k = lx.match[k] - 1;
                    continue;
                }
                if (tok.is("{") || tok.is("[") || tok.is(";")) return null;
                if (tok.is(",")) commas++;
                k--;
            }
            if (k < 0) return null;
            args = k;
            position = commas;
            callee = calleeBefore(lx, args);
        } else {
            return null;
        }
        if (callee < 0 || !lx.at(callee).isName()) return null;
        String name = unquote(lx.at(callee).text);

        List<String> typeArgs = null;
        if (lx.at(callee + 1).is("<")) {
            int close = lx.closeAngle(callee + 1, open);
            if (close > 0) typeArgs = Types.splitTopLevel(KotlinSourceParser.typeText(lx.tokens, callee + 2, close));
        }

        List<Member> candidates;
        Token dot = lx.at(callee - 1);
        if (callee >= 2 && (dot.is(".") || dot.is("?."))) {
            int from = KotlinScope.receiverStart(lx, callee - 2);
            Typed receiver = expression(from, callee - 1, cx);
            if (receiver == null) return null;
            List<Member> members = receiver.classRef != null ? types.staticMembersOf(receiver.classRef)
                    : receiver.type != null ? types.membersOf(receiver.type, cx.file, cx.enclosing)
                    : Collections.<Member>emptyList();
            candidates = named(members, name, true);
            if (candidates.isEmpty() && receiver.declared != null) {
                candidates = named(types.membersOf(receiver.declared, cx.file, cx.enclosing), name, true);
            }
        } else {
            candidates = functionsNamed(name, cx);
        }
        if (candidates.isEmpty()) return null;

        List<int[]> ranges = args >= 0 ? arguments(lx, args) : Collections.<int[]>emptyList();
        int count = position < 0 ? ranges.size() + 1 : Math.max(ranges.size(), position + 1);
        Member m = pick(candidates, count, position < 0);
        if (m.paramTypes.isEmpty()) return null;
        int index = position < 0 ? m.paramTypes.size() - 1 : Math.min(position, m.paramTypes.size() - 1);
        if (argumentName != null && m.paramNames.contains(argumentName)) index = m.paramNames.indexOf(argumentName);

        // The arguments that are not this lambda may settle the type variables it is given.
        Map<String, String> bindings = new HashMap<>();
        if (typeArgs != null && typeArgs.size() == m.typeParameters.size()) {
            for (int i = 0; i < typeArgs.size(); i++) bindings.put(m.typeParameters.get(i), typeArgs.get(i));
        } else if (!m.typeParameters.isEmpty()) {
            for (int k = 0; k < ranges.size() && k < m.paramTypes.size(); k++) {
                int from = ranges.get(k)[0];
                int to = ranges.get(k)[1];
                if (from <= open && open < to) continue;
                String declared = m.paramTypes.get(k);
                if (!KotlinTypes.mentions(declared, m.typeParameters) || lx.at(from).is("{")) continue;
                KotlinTypes.unify(declared, typeOf(from, to, cx), m.typeParameters, bindings);
            }
        }
        String declared = KotlinTypes.substitute(m.paramTypes.get(index), bindings);
        if (m.decl != null) declared = types.qualify(declared, m.decl.file, m.decl.owner);
        FunctionType function = FunctionType.parse(declared);
        Set<String> free = new HashSet<>(m.typeParameters);
        free.removeAll(bindings.keySet());
        if (function == null) return samLambda(declared, m, cx, free);
        return new LambdaInfo(function.receiver, function.params, settled(function.returnType, free));
    }

    /** A result type the lambda is held to; null when a type variable still in it leaves it free. */
    @Nullable
    private static String settled(@Nullable String result, Set<String> free) {
        if (result == null || result.trim().isEmpty() || KotlinTypes.mentions(result, free)) return null;
        String t = result.trim();
        return t.equals("Unit") ? null : t;
    }

    /**
     * A lambda in place of a Java interface with one abstract method,
     * {@code Supplier<String>} or {@code Runnable}: that method's parameters
     * and result.
     */
    @Nullable
    private LambdaInfo samLambda(String declared, Member owner, Context cx, Set<String> free) {
        if (declared == null || declared.trim().isEmpty()) return null;
        KtFile home = owner.decl != null ? owner.decl.file : cx.file;
        KtClass outer = owner.decl != null ? owner.decl.owner : cx.enclosing;
        ClassRef ref = types.resolve(Types.erasure(KotlinTypes.stripNullable(declared)), home, outer);
        if (ref == null || ref.java == null || !ref.java.isInterface()) return null;
        Member single = null;
        for (Member m : types.membersOf(declared, home, outer)) {
            if (!m.isCallable() || !m.isAbstract || m.depth >= KotlinTypes.ANY_DEPTH) continue;
            if (m.name.equals("equals") || m.name.equals("hashCode") || m.name.equals("toString")) continue;
            if (single != null) return null;
            single = m;
        }
        if (single == null) return null;
        return new LambdaInfo(null, single.paramTypes, settled(single.type, free));
    }

    /** Index of the name of the function whose argument list opens at {@code open}, or -1. */
    private static int calleeBefore(Lexed lx, int open) {
        int q = open - 1;
        if (q >= 0 && lx.at(q).is(">") && lx.openAngle(q) > 0) q = lx.openAngle(q) - 1;
        return q >= 0 && lx.at(q).isName() ? q : -1;
    }
}
