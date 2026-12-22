package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.util.languages.ast.JavaToken;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What the call around the caret expects: every overload's parameters, and
 * which of them is being written.
 *
 * <p>With the caret in {@code name.substring(2, |)} this finds the call, works
 * out that {@code name} is a {@code String}, lists both {@code substring}
 * overloads and says the second argument is the current one. It is what the
 * editor shows above the line while arguments are typed, so that nobody has
 * to remember an order of parameters or leave the line to look it up.</p>
 *
 * <p>The call is found by reading the tokens back from the caret; the callee
 * is typed by the same {@link ExpressionTyper} completion uses. Like it, this
 * is a best effort: where the code cannot be followed it yields nothing.</p>
 */
public final class ParameterInfo {

    /** One overload. */
    public static final class Signature {
        @NonNull public final String name;
        /** Each parameter as shown: its type and, when known, its name. */
        @NonNull public final List<String> parameters;
        public final boolean varargs;
        /** What each parameter is called where an argument can be given by name; empty otherwise. */
        @NonNull final List<String> names;
        /** The parameter that takes any number of arguments, or -1. */
        private final int varargIndex;

        Signature(@NonNull String name, @NonNull List<String> parameters, boolean varargs) {
            this(name, parameters, Collections.<String>emptyList(), varargs ? parameters.size() - 1 : -1);
        }

        Signature(@NonNull String name, @NonNull List<String> parameters, @NonNull List<String> names,
                  int varargIndex) {
            this.name = name;
            this.parameters = parameters;
            this.names = names;
            this.varargIndex = varargIndex;
            this.varargs = varargIndex >= 0;
        }

        /** Whether an argument at {@code index} has a parameter to go to. */
        public boolean accepts(int index) {
            if (index < parameters.size()) return true;
            return varargs && !parameters.isEmpty() || (index == 0 && parameters.isEmpty());
        }

        /** The parameter an argument at {@code index} lands on, or -1. */
        public int parameterAt(int index) {
            if (varargs && index >= varargIndex) return varargIndex;
            return index < parameters.size() ? index : -1;
        }

        @NonNull
        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder(name).append('(');
            for (int i = 0; i < parameters.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(parameters.get(i));
            }
            return sb.append(')').toString();
        }
    }

    /** The overloads, fewest parameters first. Never empty. */
    @NonNull public final List<Signature> signatures;
    /** Which argument the caret is in, counted from 0. */
    public final int argumentIndex;
    /** The name the current argument is given by, {@code timeout = |}; null when it goes by its position. */
    @Nullable final String argumentName;
    /** The overload the arguments written so far fit best; an index into {@link #signatures}. */
    public final int best;
    /** Offset of the call's opening parenthesis: what the hint is anchored to. */
    public final int callOffset;

    private ParameterInfo(List<Signature> signatures, int argumentIndex, int callOffset) {
        this(signatures, argumentIndex, null, callOffset);
    }

    ParameterInfo(@NonNull List<Signature> signatures, int argumentIndex, @Nullable String argumentName,
                  int callOffset) {
        this.argumentName = argumentName;
        this.signatures = signatures;
        this.argumentIndex = argumentIndex;
        this.callOffset = callOffset;
        int best = 0;
        for (int i = 0; i < signatures.size(); i++) {
            if (fits(signatures.get(i))) {
                best = i;
                break;
            }
        }
        this.best = best;
    }

    /** Whether the argument the caret is in has a place in {@code signature}. */
    public boolean fits(@NonNull Signature signature) {
        return argumentName != null ? signature.names.contains(argumentName) : signature.accepts(argumentIndex);
    }

    /** The parameter of {@code signature} the caret is at, or -1. */
    public int currentIn(@NonNull Signature signature) {
        return argumentName != null ? signature.names.indexOf(argumentName) : signature.parameterAt(argumentIndex);
    }

    /** Parameter info at {@code caret}, knowing only the source itself and the running JVM. */
    @Nullable
    public static ParameterInfo at(@NonNull CharSequence source, int caret) {
        return at(source, caret, null, null, false, null);
    }

    @Nullable
    static ParameterInfo at(@NonNull CharSequence source, int caret, @Nullable ProjectIndex project,
                            @Nullable List<JarIndex> jars, boolean platformIndexed,
                            @Nullable ClassLoader loader) {
        try {
            List<JavaToken> tokens = Tokens.code(source);
            int[] call = enclosingCall(tokens, caret);
            if (call == null) return null;
            int open = call[0];
            // Scopes are read as of the opening parenthesis: the caret itself may
            // be inside a string argument, where there is no code to analyse.
            CaretContext ctx = CaretContext.analyze(source, tokens.get(open).end);
            if (ctx.tokens.size() != tokens.size()) return null;
            SourceParser.ParsedFile file = SourceParser.parse(ctx.tokens);
            TypeEnvironment env = new TypeEnvironment(file, project, jars, loader);
            env.platformIndexed = platformIndexed;
            List<Signature> signatures = new Resolver(ctx, file, env).signatures(open);
            if (signatures.isEmpty()) return null;
            return new ParameterInfo(signatures, call[1], tokens.get(open).start);
        } catch (RuntimeException unfinished) {
            return null;
        }
    }

    // ── Finding the call ────────────────────────────────────────────────────

    /**
     * The call the caret is directly inside.
     *
     * @return the token index of its opening parenthesis and the index of the
     *         argument the caret is in, or null when the caret is in no call
     */
    @Nullable
    private static int[] enclosingCall(List<JavaToken> t, int caret) {
        int i = t.size() - 1;
        while (i >= 0 && t.get(i).start >= caret) i--;
        // An end-of-file marker or a token the caret is still inside of is fine:
        // only what lies wholly or partly before the caret matters.
        int commas = 0;
        for (int guard = 0; i >= 0 && guard < 4000; guard++) {
            JavaToken tok = t.get(i);
            if (tok.kind != JavaToken.Kind.OPERATOR) {
                i--;
                continue;
            }
            switch (tok.text) {
                case ")": case "]": case "}": {
                    if (tok.end > caret) {               // cannot happen, but never loop on it
                        i--;
                        break;
                    }
                    int open = Tokens.matchBackward(t, i);
                    if (open < 0) return null;
                    i = open - 1;
                    break;
                }
                case ">": case ">>": case ">>>": {
                    // Type arguments carry commas of their own: Map<String, Integer>.
                    int lt = Tokens.matchAngleBackward(t, i);
                    i = lt >= 0 ? lt - 1 : i - 1;
                    break;
                }
                case ",":
                    commas++;
                    i--;
                    break;
                case "(":
                    if (isCall(t, i)) return new int[] {i, commas};
                    // Grouping, a cast, the head of an if or a for: look further out.
                    if (Tokens.isKeyword(t, i - 1, "for") || Tokens.isKeyword(t, i - 1, "try")
                            || Tokens.isKeyword(t, i - 1, "catch")) {
                        return null;
                    }
                    commas = 0;
                    i--;
                    break;
                case "[":
                    commas = 0;
                    i--;
                    break;
                case "{": case ";":
                    // A statement or a body of its own: a lambda block, an anonymous class.
                    return null;
                default:
                    i--;
                    break;
            }
        }
        return null;
    }

    /** Whether the parenthesis at {@code open} starts the arguments of a call. */
    static boolean isCall(List<JavaToken> t, int open) {
        int before = open - 1;
        if (before < 0) return false;
        JavaToken prev = t.get(before);
        if (prev.isKeyword("this") || prev.isKeyword("super")) return true;
        if (prev.is(">")) {
            // new ArrayList<>(…), new HashMap<String, Integer>(…)
            int lt = Tokens.matchAngleBackward(t, before);
            return lt > 0 && Tokens.isIdent(t, lt - 1) && constructedTypeStart(t, lt - 1) >= 0;
        }
        if (!prev.isIdentifier()) return false;
        if (constructedTypeStart(t, before) >= 0) return true;
        if (before == 0) return false;
        JavaToken owner = t.get(before - 1);
        if (owner.kind == JavaToken.Kind.AT) return false; // an annotation's elements
        // A type in front of the name makes this a declaration, not a call.
        if (owner.isIdentifier() || owner.is(">") || owner.is("]")) return false;
        if (owner.kind == JavaToken.Kind.KEYWORD) {
            return !Types.isPrimitive(owner.text) && !owner.text.equals("void")
                    && !owner.text.equals("class") && !owner.text.equals("record")
                    && !owner.text.equals("interface") && !owner.text.equals("enum");
        }
        return true;
    }

    /**
     * If the name ending at {@code last} is the type of a {@code new}
     * expression, the index of its first token; otherwise -1.
     */
    private static int constructedTypeStart(List<JavaToken> t, int last) {
        int i = last;
        while (i >= 2 && Tokens.is(t, i - 1, ".") && Tokens.isIdent(t, i - 2)) i -= 2;
        return Tokens.isKeyword(t, i - 1, "new") ? i : -1;
    }

    // ── Finding what is called ──────────────────────────────────────────────

    private static final class Resolver {
        private final CaretContext ctx;
        private final SourceParser.ParsedFile file;
        private final TypeEnvironment env;
        private final ExpressionTyper typer;
        private final List<JavaToken> t;

        Resolver(CaretContext ctx, SourceParser.ParsedFile file, TypeEnvironment env) {
            this.ctx = ctx;
            this.file = file;
            this.env = env;
            this.typer = new ExpressionTyper(env, ctx);
            this.t = ctx.tokens;
        }

        List<Signature> signatures(int open) {
            int before = open - 1;
            JavaToken prev = t.get(before);
            List<Signature> out = new ArrayList<>();

            if (prev.isKeyword("this")) {
                constructors(typer.thisType(), out);
            } else if (prev.isKeyword("super")) {
                constructors(typer.superType(), out);
            } else if (prev.is(">")) {
                int lt = Tokens.matchAngleBackward(t, before);
                int from = constructedTypeStart(t, lt - 1);
                constructors(Tokens.typeText(t, from, lt), out);
            } else {
                int typeStart = constructedTypeStart(t, before);
                if (typeStart >= 0) {
                    constructors(Tokens.typeText(t, typeStart, before + 1), out);
                } else if (Tokens.is(t, before - 1, ".")) {
                    qualified(before, out);
                } else {
                    unqualified(prev.text, out);
                }
            }

            Collections.sort(out, new Comparator<Signature>() {
                @Override
                public int compare(Signature a, Signature b) {
                    return a.parameters.size() - b.parameters.size();
                }
            });
            return out;
        }

        private void qualified(int nameIndex, List<Signature> out) {
            String name = t.get(nameIndex).text;
            int dot = nameIndex - 1;
            int from = ExpressionTyper.receiverStart(t, dot - 1);
            ExpressionTyper.Typed receiver = typer.typeOf(from, dot);
            if (receiver == null || receiver.type == null) return;
            Set<String> seen = new HashSet<>();
            for (MemberCollector.Found f : typer.membersOf(receiver.type)) {
                if (!f.member.isMethod() || !f.member.name.equals(name)) continue;
                if (receiver.staticReference && !f.member.isStatic()) continue;
                add(out, seen, name, f.paramTypes, f.member);
            }
        }

        private void unqualified(String name, List<Signature> out) {
            Set<String> seen = new HashSet<>();
            // Innermost class first; an outer class's method of the same name is hidden.
            for (int i = ctx.enclosing.size() - 1; i >= 0 && out.isEmpty(); i--) {
                for (MemberCollector.Found f : typer.membersOf(ctx.enclosing.get(i))) {
                    if (f.member.isMethod() && f.member.name.equals(name)) {
                        add(out, seen, name, f.paramTypes, f.member);
                    }
                }
            }
            if (!out.isEmpty()) return;
            for (String imported : file.staticImports) {
                int dot = imported.lastIndexOf('.');
                if (dot < 0) continue;
                String wanted = imported.substring(dot + 1);
                if (!wanted.equals("*") && !wanted.equals(name)) continue;
                for (MemberCollector.Found f : MemberCollector.collect(env, imported.substring(0, dot),
                        TypeEnvironment.Scope.QUALIFIED)) {
                    if (f.member.isMethod() && f.member.isStatic() && f.member.name.equals(name)) {
                        add(out, seen, name, f.paramTypes, f.member);
                    }
                }
            }
        }

        private void constructors(@Nullable String typeText, List<Signature> out) {
            if (typeText == null || typeText.isEmpty()) return;
            TypeInfo type = env.resolve(Types.erasure(typeText), env.bufferScope(ctx.innermostTypeName()));
            if (type == null) return;
            Set<String> seen = new HashSet<>();
            for (TypeInfo.Member m : type.members) {
                if (m.kind != TypeInfo.Member.Kind.CONSTRUCTOR) continue;
                add(out, seen, type.simpleName, m.paramTypes, m);
            }
            // A class that declares none still has the one the compiler gives it.
            if (out.isEmpty() && type.kind == TypeInfo.Kind.CLASS) {
                out.add(new Signature(type.simpleName, Collections.<String>emptyList(), false));
            }
        }

        private static void add(List<Signature> out, Set<String> seen, String name,
                                List<String> paramTypes, TypeInfo.Member m) {
            List<String> parameters = new ArrayList<>(paramTypes.size());
            for (int i = 0; i < paramTypes.size(); i++) {
                String type = Types.display(paramTypes.get(i));
                if (m.varargs && i == paramTypes.size() - 1 && type.endsWith("[]")) {
                    type = type.substring(0, type.length() - 2) + "...";
                }
                String paramName = i < m.paramNames.size() ? m.paramNames.get(i) : "";
                parameters.add(paramName.isEmpty() ? type : type + " " + paramName);
            }
            // An override repeats the signature it overrides; one row is enough.
            StringBuilder key = new StringBuilder();
            for (String type : paramTypes) key.append(Types.erasure(type)).append(',');
            if (!seen.add(key.toString())) return;
            out.add(new Signature(name, parameters, m.varargs));
        }
    }
}
