package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.util.languages.ast.JavaToken;

import java.util.List;

/**
 * Works out the type of the expression on the left of a dot.
 *
 * <p>Looking only at the last identifier before the dot answers
 * {@code name.} and nothing else: {@code user.getName().}, {@code "text".},
 * {@code new StringBuilder().}, {@code items.get(0).} and {@code this.field.}
 * all end in something that is not a variable. Here the whole chain is read
 * from its start and each step is typed from the one before it, which is the
 * only way the second dot of a chain gets any members at all.</p>
 *
 * <p>This is a best effort, not a type checker. Overloads are picked by
 * argument count, lambdas are not inferred, and anything it cannot follow
 * yields null — an empty list rather than a wrong one.</p>
 */
final class ExpressionTyper {

    /** The result of typing an expression. */
    static final class Typed {
        /** The type, type arguments included; null when only a package was named. */
        @Nullable final String type;
        /** The expression is a type name, so only static members apply. */
        final boolean staticReference;
        /** Set when the expression names a package rather than a value. */
        @Nullable final String packageName;

        Typed(@Nullable String type, boolean staticReference, @Nullable String packageName) {
            this.type = type;
            this.staticReference = staticReference;
            this.packageName = packageName;
        }

        static Typed value(@Nullable String type) {
            return type == null || type.isEmpty() ? null : new Typed(type, false, null);
        }
    }

    private final TypeEnvironment env;
    private final CaretContext ctx;
    private final List<JavaToken> t;
    private int depth;

    ExpressionTyper(@NonNull TypeEnvironment env, @NonNull CaretContext ctx) {
        this.env = env;
        this.ctx = ctx;
        this.t = ctx.tokens;
    }

    // ── Finding where the receiver starts ───────────────────────────────────

    /**
     * Index of the first token of the expression whose last token is
     * {@code last}: back over calls, index brackets and dotted names, stopping
     * at whatever cannot belong to a chain.
     */
    static int receiverStart(@NonNull List<JavaToken> t, int last) {
        int i = last;
        for (int guard = 0; guard < 256 && i >= 0; guard++) {
            JavaToken tok = t.get(i);
            if (tok.is(")")) {
                int open = Tokens.matchBackward(t, i);
                if (open < 0) return last + 1;
                JavaToken before = open > 0 ? t.get(open - 1) : null;
                boolean call = before != null && (before.isIdentifier() || before.is(">")
                        || before.isKeyword("this") || before.isKeyword("super"));
                if (!call) return open;                   // (expr) or ((Cast) expr)
                i = open - 1;
                continue;
            }
            if (tok.is("]")) {
                int open = Tokens.matchBackward(t, i);
                if (open < 1) return last + 1;
                i = open - 1;
                continue;
            }
            if (tok.is(">") || tok.is(">>")) {
                int lt = Tokens.matchAngleBackward(t, i);
                if (lt < 1) return i + 1;
                i = lt - 1;
                continue;
            }
            if (tok.kind == JavaToken.Kind.STRING || tok.kind == JavaToken.Kind.TEXT_BLOCK
                    || tok.kind == JavaToken.Kind.CHAR) {
                return i;
            }
            boolean name = tok.isIdentifier() || tok.isKeyword("this") || tok.isKeyword("super")
                    || tok.isKeyword("class") || Tokens.isPrimitive(t, i);
            if (!name) return i + 1;
            if (Tokens.is(t, i - 1, ".") && i >= 2) {
                i -= 2;
                continue;
            }
            if (Tokens.isKeyword(t, i - 1, "new")) return i - 1;
            return i;
        }
        return Math.max(0, i);
    }

    // ── Typing ──────────────────────────────────────────────────────────────

    /** The type of the expression in tokens {@code [from, to)}, or null. */
    @Nullable
    Typed typeOf(int from, int to) {
        if (from < 0 || from >= to || depth > 6) return null;
        depth++;
        try {
            return evaluate(from, to);
        } catch (RuntimeException unfinished) {
            return null;
        } finally {
            depth--;
        }
    }

    @Nullable
    private Typed evaluate(int from, int to) {
        int[] pos = { from };
        Typed current = primary(pos, to);
        while (current != null && pos[0] < to) {
            int i = pos[0];
            if (Tokens.is(t, i, "[")) {
                int close = Tokens.skipBalanced(t, i);
                if (current.type == null || !Types.isArray(current.type)) return null;
                current = Typed.value(Types.componentType(current.type));
                pos[0] = close;
                continue;
            }
            if (!Tokens.is(t, i, ".")) break;
            i++;
            if (Tokens.is(t, i, "<")) {                   // obj.<T>method()
                int after = Tokens.skipTypeArguments(t, i);
                if (after < 0) return null;
                i = after;
            }
            if (i >= to) break;
            JavaToken name = t.get(i);
            if (name.isKeyword("class")) {
                current = Typed.value("java.lang.Class<" + current.type + ">");
                pos[0] = i + 1;
                continue;
            }
            if (name.isKeyword("this")) {
                current = Typed.value(current.type);
                pos[0] = i + 1;
                continue;
            }
            if (!name.isIdentifier()) return null;
            if (Tokens.is(t, i + 1, "(") && i + 1 < to) {
                int close = Tokens.skipBalanced(t, i + 1);
                current = current.type == null ? null
                        : callOn(current, name.text, argumentCount(i + 1, close - 1));
                pos[0] = close;
            } else {
                current = select(current, name.text);
                pos[0] = i + 1;
            }
        }
        return current;
    }

    /** The first link of a chain: a literal, a name, {@code this}, {@code new …}, or {@code (…)}. */
    @Nullable
    private Typed primary(int[] pos, int to) {
        int i = pos[0];
        JavaToken tok = t.get(i);
        switch (tok.kind) {
            case STRING:
            case TEXT_BLOCK:
                pos[0] = i + 1;
                return Typed.value("java.lang.String");
            case CHAR:
                pos[0] = i + 1;
                return Typed.value("char");
            case NUMBER:
                pos[0] = i + 1;
                return Typed.value(numberType(tok.text));
            default:
                break;
        }
        if (tok.isKeyword("true") || tok.isKeyword("false")) {
            pos[0] = i + 1;
            return Typed.value("boolean");
        }
        if (tok.isKeyword("this")) {
            pos[0] = i + 1;
            return Typed.value(thisType());
        }
        if (tok.isKeyword("super")) {
            pos[0] = i + 1;
            return Typed.value(superType());
        }
        if (tok.isKeyword("new")) {
            int typeEnd = Tokens.readType(t, i + 1);
            if (typeEnd < 0) return null;
            String type = Tokens.typeText(t, i + 1, typeEnd);
            int next = typeEnd;
            while (Tokens.is(t, next, "[")) {             // new int[3][4]
                next = Tokens.skipBalanced(t, next);
                type += "[]";
            }
            if (Tokens.is(t, next, "(")) next = Tokens.skipBalanced(t, next);
            if (Tokens.is(t, next, "{")) next = Tokens.skipBalanced(t, next);
            pos[0] = Math.min(next, to);
            // "new ArrayList<>()" says nothing about its argument; the name does.
            return Typed.value(type.replace("<>", ""));
        }
        if (tok.is("(")) {
            int close = Tokens.skipBalanced(t, i);
            int inner = i + 1;
            int castEnd = Tokens.readType(t, inner);
            if (castEnd == close - 1 && close < to && startsOperand(close)) {
                pos[0] = to;                              // (Type) rest-of-expression
                return Typed.value(Tokens.typeText(t, inner, castEnd));
            }
            // ((Type) value): the parentheses hold a cast of their own.
            if (Tokens.is(t, inner, "(")) {
                int innerClose = Tokens.skipBalanced(t, inner);
                int innerCast = Tokens.readType(t, inner + 1);
                if (innerCast == innerClose - 1 && innerClose < close - 1) {
                    pos[0] = close;
                    return Typed.value(Tokens.typeText(t, inner + 1, innerCast));
                }
            }
            pos[0] = close;
            return typeOf(inner, close - 1);
        }
        if (Tokens.isPrimitive(t, i)) {
            int end = Tokens.readType(t, i);              // int[].class
            pos[0] = end < 0 ? i + 1 : end;
            return end < 0 ? null : new Typed(Tokens.typeText(t, i, end), true, null);
        }
        if (!tok.isIdentifier()) return null;

        // An unqualified call: a method of this class or of one it sits inside.
        if (Tokens.is(t, i + 1, "(") && i + 1 < to) {
            int close = Tokens.skipBalanced(t, i + 1);
            pos[0] = close;
            return callUnqualified(tok.text, argumentCount(i + 1, close - 1));
        }
        pos[0] = i + 1;
        return name(tok.text, pos, to);
    }

    private boolean startsOperand(int i) {
        JavaToken tok = t.get(i);
        switch (tok.kind) {
            case IDENTIFIER: case STRING: case TEXT_BLOCK: case CHAR: case NUMBER:
                return true;
            case KEYWORD:
                return tok.text.equals("this") || tok.text.equals("new") || tok.text.equals("super");
            default:
                return tok.is("(") || tok.is("!") || tok.is("-") || tok.is("~");
        }
    }

    /** A bare name: a local, a field, a type, or the first segment of a package. */
    @Nullable
    private Typed name(String name, int[] pos, int to) {
        CaretContext.Variable local = ctx.variable(name);
        if (local != null) return Typed.value(typeOfVariable(local));

        MemberCollector.Found field = findInEnclosing(name, -1);
        if (field != null) return Typed.value(field.type);

        TypeInfo type = env.resolve(name, env.bufferScope(ctx.innermostTypeName()));
        // The lenient fallbacks of resolve() must not turn a package segment
        // such as "java" into a class.
        if (type != null && (Character.isUpperCase(name.charAt(0)) || !Tokens.is(t, pos[0], "."))) {
            return new Typed(type.qualifiedName, true, null);
        }

        // java.util.List, written out: follow the dots until a class turns up.
        StringBuilder qualified = new StringBuilder(name);
        int i = pos[0];
        while (i + 1 < to && Tokens.is(t, i, ".") && Tokens.isIdent(t, i + 1)) {
            qualified.append('.').append(t.get(i + 1).text);
            i += 2;
            TypeInfo found = env.findQualified(qualified.toString());
            if (found != null) {
                pos[0] = i;
                return new Typed(found.qualifiedName, true, null);
            }
        }
        if (Character.isLowerCase(name.charAt(0))) {
            pos[0] = i;
            return new Typed(null, false, qualified.toString());
        }
        return type == null ? null : new Typed(type.qualifiedName, true, null);
    }

    /** {@code receiver.name}: a field, a nested type, or one more package segment. */
    @Nullable
    private Typed select(Typed receiver, String name) {
        if (receiver.packageName != null) {
            String qualified = receiver.packageName + "." + name;
            TypeInfo type = env.findQualified(qualified);
            if (type != null) return new Typed(type.qualifiedName, true, null);
            return new Typed(null, false, qualified);
        }
        if (receiver.type == null) return null;
        if (receiver.staticReference) {
            TypeInfo owner = env.resolve(receiver.type, TypeEnvironment.Scope.QUALIFIED);
            if (owner != null) {
                TypeInfo nested = env.nestedType(owner, name);
                if (nested != null) return new Typed(nested.qualifiedName, true, null);
            }
        }
        for (MemberCollector.Found f : membersOf(receiver.type)) {
            if (f.member.isField() && f.member.name.equals(name)) return Typed.value(f.type);
        }
        return null;
    }

    @Nullable
    private Typed callOn(Typed receiver, String method, int args) {
        return Typed.value(returnType(membersOf(receiver.type), method, args));
    }

    @Nullable
    private Typed callUnqualified(String method, int args) {
        MemberCollector.Found found = findInEnclosing(method, args);
        return found == null ? null : Typed.value(found.type);
    }

    /** The overload with a matching argument count, or failing that any overload. */
    @Nullable
    private static String returnType(List<MemberCollector.Found> members, String method, int args) {
        String fallback = null;
        for (MemberCollector.Found f : members) {
            if (!f.member.isMethod() || !f.member.name.equals(method)) continue;
            if (f.paramTypes.size() == args || (f.member.varargs && args >= f.paramTypes.size() - 1)) {
                return f.type;
            }
            if (fallback == null) fallback = f.type;
        }
        return fallback;
    }

    /**
     * A field (when {@code args} is negative) or a method of the types the
     * caret is inside, innermost first.
     */
    @Nullable
    MemberCollector.Found findInEnclosing(String name, int args) {
        for (int i = ctx.enclosing.size() - 1; i >= 0; i--) {
            CaretContext.Enclosing enclosing = ctx.enclosing.get(i);
            MemberCollector.Found fallback = null;
            for (MemberCollector.Found f : membersOf(enclosing)) {
                if (!f.member.name.equals(name)) continue;
                if (args < 0) {
                    if (f.member.isField()) return f;
                } else if (f.member.isMethod()) {
                    if (f.paramTypes.size() == args) return f;
                    if (fallback == null) fallback = f;
                }
            }
            if (fallback != null) return fallback;
        }
        return null;
    }

    @NonNull
    List<MemberCollector.Found> membersOf(@NonNull CaretContext.Enclosing enclosing) {
        String type = enclosing.qualifiedName != null ? enclosing.qualifiedName : enclosing.anonymousSuper;
        TypeEnvironment.Scope scope = enclosing.qualifiedName != null
                ? TypeEnvironment.Scope.QUALIFIED
                : env.bufferScope(ctx.innermostTypeName());
        return MemberCollector.collect(env, type, scope);
    }

    @NonNull
    List<MemberCollector.Found> membersOf(@Nullable String type) {
        if (type == null || Types.isPrimitive(type)) return java.util.Collections.emptyList();
        return MemberCollector.collect(env, type, env.bufferScope(ctx.innermostTypeName()));
    }

    /** The declared type of a variable, inferred from its initializer when it is {@code var}. */
    @Nullable
    String typeOfVariable(@NonNull CaretContext.Variable variable) {
        if (variable.type != null && !variable.type.equals("var")) return variable.type;
        if (variable.initFrom < 0) return null;
        Typed init = typeOf(variable.initFrom, initializerEnd(variable.initFrom));
        if (init == null || init.type == null || init.staticReference) return null;
        if (!variable.elementOfInit) return init.type;
        // for (var item : items): what the collection holds.
        if (Types.isArray(init.type)) return Types.componentType(init.type);
        return elementType(init.type);
    }

    /** What iterating over {@code type} yields: the argument of its {@code Iterable}. */
    @Nullable
    String elementType(@NonNull String type) {
        if (Types.isArray(type)) return Types.componentType(type);
        for (MemberCollector.Found f : membersOf(type)) {
            if (f.member.isMethod() && f.member.name.equals("iterator") && f.paramTypes.isEmpty()) {
                List<String> args = Types.typeArguments(f.type);
                if (args.size() == 1) return Types.upperBound(args.get(0));
            }
        }
        List<String> args = Types.typeArguments(type);
        return args.size() == 1 ? Types.upperBound(args.get(0)) : null;
    }

    /** Index just past the initializer that starts at {@code from}. */
    private int initializerEnd(int from) {
        int i = from;
        int limit = Math.min(t.size() - 1, ctx.prev + 1);
        while (i < limit) {
            JavaToken tok = t.get(i);
            if (tok.is("(") || tok.is("[") || tok.is("{")) {
                i = Tokens.skipBalanced(t, i);
                continue;
            }
            if (tok.is(";") || tok.is(")") || tok.is("]") || tok.is("}")) break;
            if (tok.is(",") && !insideTypeArguments(from, i)) break;
            i++;
        }
        return Math.min(i, limit);
    }

    private boolean insideTypeArguments(int from, int comma) {
        int open = 0;
        for (int k = from; k < comma; k++) {
            JavaToken tok = t.get(k);
            if (tok.is("<")) open++;
            else if (tok.is(">")) open--;
            else if (tok.is(">>")) open -= 2;
        }
        return open > 0;
    }

    /** Arguments between the parentheses at {@code [open, close]}. */
    private int argumentCount(int open, int close) {
        if (close <= open + 1) return 0;
        int count = 1;
        int i = open + 1;
        while (i < close) {
            JavaToken tok = t.get(i);
            if (tok.is("(") || tok.is("[") || tok.is("{")) {
                i = Math.min(close, Tokens.skipBalanced(t, i));
                continue;
            }
            if (tok.is(",")) count++;
            i++;
        }
        return count;
    }

    @Nullable
    String thisType() {
        for (int i = ctx.enclosing.size() - 1; i >= 0; i--) {
            CaretContext.Enclosing e = ctx.enclosing.get(i);
            return e.qualifiedName != null ? e.qualifiedName : e.anonymousSuper;
        }
        return null;
    }

    @Nullable
    String superType() {
        String name = ctx.innermostTypeName();
        TypeInfo type = env.findQualified(name);
        if (type == null) return null;
        if (type.superType == null) return "java.lang.Object";
        TypeInfo parent = env.resolveSupertype(type, type.superType, TypeEnvironment.Scope.of(type));
        if (parent == null) return type.superType;
        List<String> args = Types.typeArguments(type.superType);
        if (args.isEmpty()) return parent.qualifiedName;
        StringBuilder sb = new StringBuilder(parent.qualifiedName).append('<');
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(args.get(i));
        }
        return sb.append('>').toString();
    }

    private static String numberType(String literal) {
        String s = literal.toLowerCase(java.util.Locale.ROOT);
        if (s.startsWith("0x")) return s.endsWith("l") ? "long" : "int";
        if (s.endsWith("l")) return "long";
        if (s.endsWith("f")) return "float";
        if (s.endsWith("d") || s.indexOf('.') >= 0 || s.indexOf('e') >= 0) return "double";
        return "int";
    }
}
