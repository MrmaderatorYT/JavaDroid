package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.util.languages.ast.JavaToken;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Java code completion: source and caret in, ranked suggestions out.
 *
 * <p>The work is done in four steps, each with one job. The caret is placed
 * ({@link CaretContext}); the providers that make sense there are asked for
 * candidates; each candidate is matched against what was typed
 * ({@link CamelHumpMatcher}); and the survivors are ordered so that what is
 * closest to the caret — a local variable, then a member of this class, then
 * something inherited, then a class from elsewhere — comes first.</p>
 *
 * <p>Nothing here touches the editor or Android, so the whole of it runs in a
 * unit test: text in, a list of {@link Candidate}s out.</p>
 */
public final class JavaCompletionEngine {

    /** The outcome of one request. */
    public static final class Result {
        @NonNull public final List<Candidate> items;
        @NonNull public final String prefix;
        /** Identifier characters after the caret, replaced when Tab accepts. */
        public final int suffixLength;
        /**
         * Whether the first item may be accepted with Enter. False where the
         * user is making a name up, so that Enter there is still a new line.
         */
        public final boolean focused;

        Result(List<Candidate> items, String prefix, int suffixLength, boolean focused) {
            this.items = items;
            this.prefix = prefix;
            this.suffixLength = suffixLength;
            this.focused = focused;
        }

        static Result empty(CaretContext ctx) {
            return new Result(Collections.<Candidate>emptyList(), ctx.prefix, ctx.suffixLength, false);
        }
    }

    private static final int LIMIT = 100;
    /** Under which language picks are remembered; see {@link UsageStats}. */
    static final String LANGUAGE = "java";

    // Ranking bands, highest first.
    private static final int T_LOCAL = 900;
    private static final int T_FIELD = 850;
    private static final int T_METHOD = 840;
    private static final int T_INHERITED = 800;
    private static final int T_KEYWORD = 760;
    private static final int T_OVERRIDE = 720;
    private static final int T_STATIC_IMPORT = 700;
    private static final int T_TYPE_IN_SCOPE = 650;
    private static final int T_OBJECT_MEMBER = 600;
    private static final int T_TEMPLATE = 500;
    private static final int T_TYPE_PROJECT = 450;
    private static final int T_TYPE_COMMON = 430;
    private static final int T_TYPE_OTHER = 360;
    private static final int T_STATIC_MEMBER = 340;
    private static final int T_PACKAGE = 300;
    private static final int T_POSTFIX = 200;
    private static final int T_WORD = 100;

    private static final String[] TOP_LEVEL_KEYWORDS = {
            "package", "import", "public", "final", "abstract", "class", "interface", "enum",
            "record", "sealed", "strictfp"};
    private static final String[] CLASS_BODY_KEYWORDS = {
            "public", "protected", "private", "static", "final", "abstract", "synchronized",
            "native", "transient", "volatile", "default", "class", "interface", "enum", "record",
            "void", "int", "long", "double", "float", "boolean", "char", "byte", "short",
            "throws", "extends", "implements"};
    private static final String[] STATEMENT_KEYWORDS = {
            "if", "for", "while", "do", "switch", "case", "default", "break", "continue",
            "return", "try", "throw", "final", "var"};
    /** Legal at the start of a statement, and seldom what is being typed there. */
    private static final String[] RARE_STATEMENT_KEYWORDS = {
            "synchronized", "assert", "class", "interface", "enum", "record", "yield"};
    private static final String[] EXPRESSION_KEYWORDS = {
            "new", "this", "super", "true", "false", "null",
            "int", "long", "double", "float", "boolean", "char", "byte", "short"};
    private static final String[] ANNOTATIONS = {
            "java.lang.Override", "java.lang.Deprecated", "java.lang.SuppressWarnings",
            "java.lang.FunctionalInterface", "java.lang.SafeVarargs"};

    private final CharSequence source;
    private final CaretContext ctx;
    private final SourceParser.ParsedFile file;
    private final TypeEnvironment env;
    private final ExpressionTyper typer;
    private final CamelHumpMatcher matcher;
    private final Map<String, Candidate> found = new HashMap<>();
    /** Where a jar type came from, so its kind can be read once it has made the list. */
    private final Map<Candidate, Object[]> jarOrigins = new HashMap<>();
    @Nullable private String expectedType;
    /** Members left out on purpose; the word fallback must not bring them back. */
    private final Set<String> withheld = new HashSet<>();

    private JavaCompletionEngine(CharSequence source, CaretContext ctx, @Nullable ProjectIndex project,
                                 @Nullable List<JarIndex> jars, @Nullable ClassLoader loader) {
        this.source = source;
        this.ctx = ctx;
        this.file = SourceParser.parse(ctx.tokens);
        this.env = new TypeEnvironment(file, project, jars, loader);
        this.typer = new ExpressionTyper(env, ctx);
        this.matcher = new CamelHumpMatcher(ctx.prefix);
    }

    /** Completes at {@code caret} using only the source itself and the running JVM. */
    @NonNull
    public static Result complete(@NonNull CharSequence source, int caret) {
        return complete(source, caret, null, null, null);
    }

    /** Completes at {@code caret} with the project's other sources in view. */
    @NonNull
    public static Result complete(@NonNull CharSequence source, int caret, @Nullable File projectRoot) {
        return complete(source, caret, ProjectIndex.of(projectRoot), null, null);
    }

    @NonNull
    static Result complete(@NonNull CharSequence source, int caret, @Nullable ProjectIndex project,
                           @Nullable List<JarIndex> jars, @Nullable ClassLoader loader) {
        return complete(source, caret, project, jars, false, loader);
    }

    /**
     * @param platformIndexed whether {@code jars} holds the platform's classes;
     *                        when it does not, a built-in list stands in for them
     */
    @NonNull
    static Result complete(@NonNull CharSequence source, int caret, @Nullable ProjectIndex project,
                           @Nullable List<JarIndex> jars, boolean platformIndexed,
                           @Nullable ClassLoader loader) {
        CaretContext ctx = CaretContext.analyze(source, caret);
        if (ctx.kind == CaretContext.Kind.NONE) return Result.empty(ctx);
        if (ctx.prefix.isEmpty() && !opensWithoutPrefix(ctx)) return Result.empty(ctx);
        JavaCompletionEngine engine = new JavaCompletionEngine(source, ctx, project, jars, loader);
        engine.env.platformIndexed = platformIndexed;
        return engine.run();
    }

    /**
     * Where the popup may open before a letter has been typed: after the dot,
     * the double colon, the at-sign and {@code new} — the places where the
     * list is short and the next token can only come from it.
     */
    private static boolean opensWithoutPrefix(CaretContext ctx) {
        switch (ctx.kind) {
            case MEMBER:
            case METHOD_REFERENCE:
            case ANNOTATION:
            case NEW:
                return true;
            case IMPORT:
                return !ctx.importQualifier.isEmpty();
            default:
                return false;
        }
    }

    private Result run() {
        boolean focused = true;
        switch (ctx.kind) {
            case MEMBER:
            case METHOD_REFERENCE:
                members();
                break;
            case NEW:
                instantiable();
                break;
            case ANNOTATION:
                annotations();
                break;
            case IMPORT:
                packageContents(ctx.importQualifier, true);
                break;
            case TYPE_ONLY:
                types(false);
                break;
            case NAME:
                names();
                focused = false;
                break;
            case CODE:
                code();
                break;
            case CLASS_BODY:
                classBody();
                break;
            case TOP_LEVEL:
                keywords(ctx.inTypeHeader ? new String[] {"extends", "implements"} : TOP_LEVEL_KEYWORDS,
                        T_KEYWORD);
                break;
            default:
                break;
        }
        List<Candidate> ranked = rank();
        return new Result(ranked, ctx.prefix, ctx.suffixLength, focused && !ranked.isEmpty());
    }

    // ── Collecting ──────────────────────────────────────────────────────────

    /** Keeps the candidate if it matches what was typed and is not already there, better placed. */
    private boolean offer(Candidate c) {
        CamelHumpMatcher.Match match = matcher.match(c.name);
        if (match == null) return false;
        c.match = match;
        String key = c.key();
        Candidate existing = found.get(key);
        if (existing != null && existing.tier + existing.bonus >= c.tier + c.bonus) return false;
        found.put(key, c);
        return true;
    }

    // ── After a dot ─────────────────────────────────────────────────────────

    private void members() {
        ExpressionTyper.Typed receiver = typer.typeOf(ctx.receiverFrom, ctx.receiverTo);
        if (receiver == null) return;
        if (receiver.packageName != null) {
            packageContents(receiver.packageName, false);
            return;
        }
        boolean reference = ctx.kind == CaretContext.Kind.METHOD_REFERENCE;
        boolean viaThis = ctx.receiverTo - ctx.receiverFrom == 1
                && (Tokens.isKeyword(ctx.tokens, ctx.receiverFrom, "this")
                || Tokens.isKeyword(ctx.tokens, ctx.receiverFrom, "super"));
        boolean viaSuper = viaThis && Tokens.isKeyword(ctx.tokens, ctx.receiverFrom, "super");

        for (MemberCollector.Found f : typer.membersOf(receiver.type)) {
            TypeInfo.Member m = f.member;
            if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR) continue;
            // A method reference may name an instance method through its type.
            if (receiver.staticReference && !m.isStatic() && !(reference && m.isMethod())) continue;
            if (!receiver.staticReference && m.isStatic()) continue;
            if (reference && !m.isMethod()) continue;
            if (viaSuper && m.isAbstract()) continue;
            if (!accessible(f, viaThis)) continue;
            Candidate c = member(f);
            c.tier = f.depth >= MemberCollector.OBJECT_DEPTH ? T_OBJECT_MEMBER
                    : T_LOCAL - Math.min(f.depth, 20) * 5;
            if (reference) c.call = false;
            offer(c);
        }

        if (receiver.staticReference && receiver.type != null) {
            TypeInfo owner = env.resolve(receiver.type, TypeEnvironment.Scope.QUALIFIED);
            if (reference) {
                Candidate ctor = new Candidate(Candidate.Kind.KEYWORD, "new");
                ctor.tier = T_KEYWORD;
                offer(ctor);
            } else {
                Candidate literal = new Candidate(Candidate.Kind.KEYWORD, "class");
                literal.typeText = "Class<" + Types.display(receiver.type) + ">";
                literal.tier = T_OBJECT_MEMBER;
                offer(literal);
                if (encloses(receiver.type)) {
                    Candidate outer = new Candidate(Candidate.Kind.KEYWORD, "this");
                    outer.typeText = Types.display(receiver.type);
                    outer.tier = T_OBJECT_MEMBER;
                    offer(outer);
                }
            }
            if (owner != null && !reference) {
                for (String nested : owner.nestedTypes) {
                    TypeInfo type = env.findQualified(owner.qualifiedName + "." + nested);
                    if (type == null) continue;
                    Candidate c = type(type, null);
                    c.tier = T_FIELD;
                    offer(c);
                }
            }
        }

        if (!reference) postfixTemplates(receiver);
    }

    private boolean encloses(String qualifiedName) {
        for (CaretContext.Enclosing e : ctx.enclosing) {
            if (qualifiedName.equals(e.qualifiedName)) return true;
        }
        return false;
    }

    private void postfixTemplates(ExpressionTyper.Typed receiver) {
        if (ctx.receiverFrom < 0 || ctx.receiverTo <= ctx.receiverFrom) return;
        if (ctx.receiverTo >= ctx.tokens.size()) return;
        int from = ctx.tokens.get(ctx.receiverFrom).start;
        int dot = ctx.tokens.get(ctx.receiverTo).start;
        if (from >= dot || dot > source.length()) return;
        String expression = source.subSequence(from, dot).toString().trim();
        if (expression.isEmpty() || expression.indexOf('\n') >= 0) return;
        if (expression.equals("this") || expression.equals("super")) return;

        String element = receiver.type == null || receiver.staticReference
                ? null : typer.elementType(receiver.type);
        if (element != null && !Types.isArray(receiver.type) && !iterable(receiver.type)) element = null;
        if (receiver.staticReference) {
            // "Type.new" only where there is something to construct.
            TypeInfo named = env.resolve(receiver.type, TypeEnvironment.Scope.QUALIFIED);
            if (named == null || named.isAbstract() || named.kind == TypeInfo.Kind.ENUM) return;
        }
        for (Templates.Postfix p : Templates.postfix(expression, receiver.type, element,
                receiver.staticReference)) {
            Candidate c = new Candidate(Candidate.Kind.POSTFIX, p.key);
            c.typeText = p.description;
            c.snippet = p.body;
            c.replaceFrom = from;
            c.tier = T_POSTFIX;
            offer(c);
        }
    }

    private boolean iterable(String type) {
        for (MemberCollector.Found f : typer.membersOf(type)) {
            if (f.member.isMethod() && f.member.name.equals("iterator") && f.paramTypes.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    // ── Inside a method body ────────────────────────────────────────────────

    private void code() {
        expectedType = expectedType();

        Set<String> shadowed = new HashSet<>();
        for (int i = ctx.variables.size() - 1; i >= 0; i--) {
            CaretContext.Variable v = ctx.variables.get(i);
            if (!shadowed.add(v.name)) continue;
            Candidate c = new Candidate(v.parameter ? Candidate.Kind.PARAMETER : Candidate.Kind.LOCAL, v.name);
            c.typeText = Types.display(typer.typeOfVariable(v));
            c.tier = T_LOCAL;
            offer(c);
        }

        int level = 0;
        for (int i = ctx.enclosing.size() - 1; i >= 0; i--, level++) {
            for (MemberCollector.Found f : typer.membersOf(ctx.enclosing.get(i))) {
                TypeInfo.Member m = f.member;
                if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR) continue;
                if (level == 0 && ctx.staticContext && !m.isStatic()) {
                    withheld.add(m.name);                // no instance to call it on
                    continue;
                }
                if (shadowed.contains(m.name) && m.isField()) continue;
                if (!accessible(f, true)) {
                    withheld.add(m.name);
                    continue;
                }
                Candidate c = member(f);
                if (f.depth >= MemberCollector.OBJECT_DEPTH) c.tier = T_OBJECT_MEMBER;
                else if (f.depth > 0) c.tier = T_INHERITED - Math.min(f.depth, 10) * 5;
                else c.tier = m.isField() ? T_FIELD : T_METHOD;
                c.tier -= level * 60;
                offer(c);
            }
        }
        staticImports();
        types(false);
        staticMembersByName();

        if (ctx.statementStart) {
            keywords(STATEMENT_KEYWORDS, T_KEYWORD);
            keywords(RARE_STATEMENT_KEYWORDS, T_TYPE_IN_SCOPE - 20);
            liveTemplates(Templates.Place.STATEMENT);
        } else {
            keywords(new String[] {"instanceof"}, T_KEYWORD - 80);
        }
        if (ctx.afterBlock) keywords(new String[] {"else", "catch", "finally"}, T_KEYWORD);
        keywords(EXPRESSION_KEYWORDS, T_KEYWORD);
        words();
    }

    /** The type the expression at the caret is expected to have, when the code says so. */
    @Nullable
    private String expectedType() {
        if (ctx.afterReturn) return ctx.methodReturnType;
        String name = ctx.assignedVariable;
        if (name == null) return null;
        CaretContext.Variable local = ctx.variable(name);
        if (local != null) return typer.typeOfVariable(local);
        MemberCollector.Found field = typer.findInEnclosing(name, -1);
        return field == null ? null : field.type;
    }

    private void staticImports() {
        for (String imported : file.staticImports) {
            int dot = imported.lastIndexOf('.');
            if (dot < 0) continue;
            String owner = imported.substring(0, dot);
            String wanted = imported.substring(dot + 1);
            for (MemberCollector.Found f : MemberCollector.collect(env, owner,
                    TypeEnvironment.Scope.QUALIFIED)) {
                if (!f.member.isStatic() || !f.member.isPublic()) continue;
                if (!wanted.equals("*") && !wanted.equals(f.member.name)) continue;
                Candidate c = member(f);
                c.tier = T_STATIC_IMPORT;
                offer(c);
            }
        }
    }

    /**
     * Utility classes whose static methods are worth finding by the method's
     * own name, wherever the file stands on importing them.
     */
    private static final String[] STATIC_HOLDERS = {
            "java.lang.Math", "java.util.Objects", "java.util.Arrays", "java.util.Collections",
            "java.util.stream.Collectors", "java.util.concurrent.TimeUnit",
            "org.junit.Assert", "org.junit.jupiter.api.Assertions",
    };

    /**
     * Static methods offered by their own name: {@code assertE} finds
     * {@code Assert.assertEquals}, written qualified and with the class
     * imported. Looked for in the utility classes everybody uses and in the
     * classes this file imports — and only once a few letters are typed from
     * the start of the name, because the list would otherwise fill with
     * methods of classes the line has nothing to do with.
     */
    private void staticMembersByName() {
        if (ctx.prefix.length() < 3) return;
        Set<String> holders = new LinkedHashSet<>(Arrays.asList(STATIC_HOLDERS));
        for (String imported : file.imports) {
            if (!imported.endsWith("*")) holders.add(imported);
        }
        for (String holder : holders) {
            // Statically imported already: its methods are in scope under their bare names.
            if (file.staticImports.contains(holder + ".*")) continue;
            TypeInfo owner = env.findQualified(holder);
            if (owner == null || owner.kind == TypeInfo.Kind.ANNOTATION) continue;
            Set<String> seen = new HashSet<>();
            for (TypeInfo.Member m : owner.members) {
                if (!m.isMethod() || !m.isStatic() || !m.isPublic()) continue;
                if (!m.name.regionMatches(true, 0, ctx.prefix, 0, ctx.prefix.length())) continue;
                Candidate c = member(new MemberCollector.Found(m, owner, m.type, m.paramTypes, 0));
                if (!seen.add(c.name + c.tail)) continue;
                if (file.staticImports.contains(holder + "." + m.name)) continue;
                c.qualifier = owner.simpleName + ".";
                c.insertText = c.qualifier + m.name;
                c.importName = owner.qualifiedName;
                c.tier = T_STATIC_MEMBER;
                c.bonus = 0;                             // not a member of anything in reach
                c.depth = 0;
                offer(c);
            }
        }
    }

    /** Words of the buffer nothing else accounts for, as a last resort. */
    private void words() {
        if (ctx.prefix.length() < 2) return;
        Set<String> seen = new HashSet<>();
        int added = 0;
        for (JavaToken tok : ctx.tokens) {
            // Only what has been written above the caret: a name that first
            // appears further down is, as often as not, a local declared there.
            if (tok.start >= ctx.prefixStart) break;
            if (!tok.isIdentifier()) continue;
            if (tok.text.length() <= ctx.prefix.length() || !seen.add(tok.text)) continue;
            if (found.containsKey("N:" + tok.text) || withheld.contains(tok.text)) continue;
            if (!tok.text.regionMatches(true, 0, ctx.prefix, 0, ctx.prefix.length())) continue;
            // A name that is already offered as a method or a type is not a stray word.
            if (offeredUnderAnotherKey(tok.text)) continue;
            Candidate c = new Candidate(Candidate.Kind.WORD, tok.text);
            c.tier = T_WORD;
            if (offer(c) && ++added >= 20) return;
        }
    }

    private boolean offeredUnderAnotherKey(String name) {
        for (Candidate c : found.values()) {
            if (c.name.equals(name)) return true;
        }
        return false;
    }

    // ── Inside a class body ─────────────────────────────────────────────────

    private void classBody() {
        if (ctx.inTypeHeader) {
            keywords(new String[] {"extends", "implements"}, T_KEYWORD);
            return;
        }
        keywords(CLASS_BODY_KEYWORDS, T_KEYWORD);
        types(false);
        liveTemplates(Templates.Place.CLASS_BODY);
        overrides();
    }

    /** Inherited methods the class has not overridden yet, offered as whole declarations. */
    private void overrides() {
        String name = ctx.innermostTypeName();
        TypeInfo self = env.findQualified(name);
        if (self == null || ctx.enclosing.isEmpty()
                || ctx.enclosing.get(ctx.enclosing.size() - 1).qualifiedName == null) {
            return;
        }
        for (MemberCollector.Found f : MemberCollector.collect(env, self.qualifiedName,
                TypeEnvironment.Scope.QUALIFIED)) {
            TypeInfo.Member m = f.member;
            if (f.depth == 0 || !m.isMethod()) continue;
            if (m.isStatic() || m.isFinal() || m.isPrivate()) continue;
            if (!m.isPublic() && !m.isProtected()
                    && !f.owner.packageName.equals(file.packageName)) {
                continue;
            }
            if (m.name.equals("getClass") || m.name.equals("finalize")) continue;

            StringBuilder params = new StringBuilder();
            StringBuilder shown = new StringBuilder();
            Set<String> used = new HashSet<>();
            for (int i = 0; i < f.paramTypes.size(); i++) {
                if (i > 0) { params.append(", "); shown.append(", "); }
                String type = Types.display(f.paramTypes.get(i));
                if (m.varargs && i == f.paramTypes.size() - 1 && type.endsWith("[]")) {
                    type = type.substring(0, type.length() - 2) + "...";
                }
                String paramName = i < m.paramNames.size() ? m.paramNames.get(i) : "";
                if (paramName.isEmpty()) {
                    List<String> ideas = NameSuggester.suggest(f.paramTypes.get(i));
                    paramName = ideas.isEmpty() ? "p" + i : ideas.get(0);
                }
                while (!used.add(paramName)) paramName = paramName + (i + 1);
                params.append(type).append(' ').append(paramName);
                shown.append(type).append(' ').append(paramName);
            }
            String returns = Types.display(f.type);
            Candidate c = new Candidate(Candidate.Kind.OVERRIDE, m.name);
            c.tail = "(" + shown + ") {...}";
            c.typeText = returns;
            c.snippet = "@Override\n" + (m.isProtected() ? "protected " : "public ")
                    + Templates.escape(returns) + " " + m.name + "(" + Templates.escape(params.toString())
                    + ") {\n    $0\n}";
            c.tier = f.depth >= MemberCollector.OBJECT_DEPTH ? T_OVERRIDE - 60 : T_OVERRIDE;
            offer(c);
        }
    }

    // ── Names for something being declared ──────────────────────────────────

    private void names() {
        for (String name : NameSuggester.suggest(ctx.declaredType)) {
            if (ctx.variable(name) != null) continue;
            Candidate c = new Candidate(Candidate.Kind.NAME, name);
            c.tier = T_LOCAL;
            offer(c);
        }
    }

    // ── Keywords and templates ──────────────────────────────────────────────

    private void keywords(String[] words, int tier) {
        for (String word : words) {
            if (ctx.staticContext && (word.equals("this") || word.equals("super"))) continue;
            Candidate c = new Candidate(Candidate.Kind.KEYWORD, word);
            c.tier = tier;
            switch (word) {
                case "if": case "for": case "while": case "switch": case "catch": case "synchronized":
                    c.insertText = word + " ()";
                    c.caretBack = 1;
                    break;
                case "else": case "try": case "finally": case "do":
                    c.insertText = word + " ";
                    break;
                case "true": case "false": case "null": case "this": case "super":
                case "break": case "continue": case "default":
                    break;
                default:
                    c.insertText = word + " ";
                    break;
            }
            if (expectedType != null) {
                boolean bool = expectedType.equals("boolean");
                if (bool && (word.equals("true") || word.equals("false"))) c.bonus += 120;
                if (!Types.isPrimitive(expectedType) && (word.equals("new") || word.equals("null"))) {
                    c.bonus += word.equals("new") ? 60 : 20;
                }
            }
            offer(c);
        }
    }

    private void liveTemplates(Templates.Place place) {
        String typed = ctx.prefix;
        for (Templates.Live live : Templates.LIVE) {
            if (live.place != place) continue;
            // An abbreviation is typed from its first letter; "ou" is not "sout".
            if (!live.abbreviation.startsWith(typed)) continue;
            Candidate c = new Candidate(Candidate.Kind.TEMPLATE, live.abbreviation);
            c.typeText = live.description;
            c.snippet = live.body;
            c.tier = T_TEMPLATE;
            offer(c);
        }
    }

    // ── Types ───────────────────────────────────────────────────────────────

    private void annotations() {
        types(true);
        if (!env.platformIndexed) {
            for (String name : ANNOTATIONS) {
                Candidate c = new Candidate(Candidate.Kind.ANNOTATION, Types.simpleName(name));
                c.typeText = Types.packageOf(name);
                c.tier = T_TYPE_IN_SCOPE;
                offer(c);
            }
        }
        Candidate suppress = found.get("T:SuppressWarnings");
        if (suppress != null) {
            suppress.insertText = "SuppressWarnings(\"\")";
            suppress.caretBack = 2;
        }
    }

    /** After {@code new}: classes, with what the left-hand side asks for ahead of the rest. */
    private void instantiable() {
        expectedType = expectedType();
        Set<String> wanted = new HashSet<>();
        if (expectedType != null) {
            TypeInfo expected = env.resolve(expectedType, env.bufferScope(ctx.innermostTypeName()));
            if (expected != null) {
                wanted.add(expected.qualifiedName);
                Collections.addAll(wanted, KnownClasses.implementationsOf(expected.qualifiedName));
                for (String name : wanted) {
                    TypeInfo type = env.findQualified(name);
                    if (type == null) continue;
                    Candidate c = type(type, inScope(type.qualifiedName, type.packageName,
                            type.outerName != null) ? null : type.qualifiedName);
                    c.tier = T_LOCAL;
                    // The declared type itself last when it cannot be instantiated.
                    c.bonus = type.isAbstract() ? 0 : name.equals(expected.qualifiedName) ? 40 : 20;
                    offer(c);
                }
            }
        }
        if (ctx.prefix.isEmpty()) return;                // only the expected ones, unprompted
        types(false);
    }

    /**
     * Every type that can be named here.
     *
     * <p>Those the file can already refer to come first. The rest carry the
     * import that accepting them will add, and are only looked for once the
     * typed text looks like the start of a class name — a lower-case letter
     * or two would otherwise match half the platform.</p>
     */
    private void types(boolean annotationsOnly) {
        boolean wide = ctx.prefix.isEmpty() ? annotationsOnly
                : Character.isUpperCase(ctx.prefix.charAt(0)) || ctx.prefix.length() >= 3;
        boolean classNameTyped = !ctx.prefix.isEmpty() && Character.isUpperCase(ctx.prefix.charAt(0));
        Set<String> seen = new HashSet<>();

        for (TypeInfo type : file.types) {
            if (annotationsOnly && type.kind != TypeInfo.Kind.ANNOTATION) continue;
            if (!seen.add(type.qualifiedName)) continue;
            Candidate c = type(type, null);
            c.tier = T_TYPE_IN_SCOPE + 10;
            offer(c);
        }
        if (env.project != null) {
            for (TypeInfo type : env.project.types()) {
                if (annotationsOnly && type.kind != TypeInfo.Kind.ANNOTATION) continue;
                if (!seen.add(type.qualifiedName)) continue;
                boolean inScope = inScope(type.qualifiedName, type.packageName, type.outerName != null);
                if (!inScope && !wide) continue;
                Candidate c = type(type, inScope ? null : type.qualifiedName);
                c.tier = inScope ? T_TYPE_IN_SCOPE : T_TYPE_PROJECT;
                offer(c);
            }
        }
        for (JarIndex jar : env.jars) {
            for (JarIndex.Entry entry : jar.entries()) {
                if (!matcher.mayMatch(entry.letters)) continue;
                CamelHumpMatcher.Match match = matcher.match(entry.simpleName);
                if (match == null) continue;
                boolean inScope = inScope(entry.qualifiedName, entry.packageName, entry.nested);
                if (!inScope) {
                    if (!wide) continue;
                    // Lower-case text reaches classes outside the file only by prefix.
                    if (!classNameTyped && !match.fromStart) continue;
                }
                if (!seen.add(entry.qualifiedName)) continue;
                Candidate c = new Candidate(Candidate.Kind.CLASS, entry.simpleName);
                c.typeText = entry.nested ? Types.packageOf(entry.qualifiedName) : entry.packageName;
                c.importName = inScope ? null : entry.qualifiedName;
                c.tier = inScope ? T_TYPE_IN_SCOPE - (entry.packageName.equals("java.lang") ? 5 : 0)
                        : unimportedTier(entry.qualifiedName, entry.nested);
                if (offer(c)) jarOrigins.put(c, new Object[] {jar, entry});
            }
        }
        if (!env.platformIndexed) {
            // No index of the platform yet: the well-known classes, at least.
            for (String name : KnownClasses.all()) {
                if (!seen.add(name)) continue;
                TypeInfo type = env.findQualified(name);
                if (type == null) continue;
                if (annotationsOnly && type.kind != TypeInfo.Kind.ANNOTATION) continue;
                boolean inScope = inScope(name, type.packageName, type.outerName != null);
                if (!inScope && !wide) continue;
                Candidate c = type(type, inScope ? null : name);
                c.tier = inScope ? T_TYPE_IN_SCOPE - 5 : T_TYPE_COMMON;
                offer(c);
            }
        }
        // What the file imports is in scope even when no index knows the class.
        for (String imported : file.imports) {
            if (imported.endsWith("*") || !seen.add(imported) || annotationsOnly) continue;
            Candidate c = new Candidate(Candidate.Kind.CLASS, Types.simpleName(imported));
            c.typeText = Types.packageOf(imported);
            c.tier = T_TYPE_IN_SCOPE;
            offer(c);
        }
    }

    private static int unimportedTier(String qualifiedName, boolean nested) {
        int tier;
        if (KnownClasses.isCommon(qualifiedName)) tier = T_TYPE_COMMON;
        else if (qualifiedName.startsWith("java.util.") || qualifiedName.startsWith("java.io.")
                || qualifiedName.startsWith("java.time.") || qualifiedName.startsWith("java.nio.")
                || qualifiedName.startsWith("java.math.") || qualifiedName.startsWith("java.net.")
                || qualifiedName.startsWith("java.text.")) tier = T_TYPE_COMMON - 20;
        else if (qualifiedName.startsWith("java.")) tier = T_TYPE_COMMON - 30;
        else if (qualifiedName.startsWith("javax.")) tier = T_TYPE_COMMON - 50;
        else tier = T_TYPE_OTHER;
        return nested ? tier - 20 : tier;
    }

    /** Whether the file can already write this type by its simple name. */
    private boolean inScope(String qualifiedName, String packageName, boolean nested) {
        if (file.imports.contains(qualifiedName)) return true;
        if (file.byQualifiedName(qualifiedName) != null) return true;
        if (nested) {
            // A nested type is in scope inside its outer type, or when imported.
            String outer = Types.packageOf(qualifiedName);
            return encloses(outer) || file.imports.contains(outer + ".*");
        }
        if (packageName.equals("java.lang") || packageName.equals(file.packageName)) return true;
        return file.imports.contains(packageName + ".*");
    }

    private Candidate type(TypeInfo type, @Nullable String importName) {
        Candidate c = new Candidate(kindOf(type.kind), type.simpleName);
        if (!type.typeParameters.isEmpty()) {
            StringBuilder sb = new StringBuilder("<");
            for (int i = 0; i < type.typeParameters.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(type.typeParameters.get(i));
            }
            c.tail = sb.append('>').toString();
        }
        c.typeText = type.outerName != null ? type.outerName : type.packageName;
        c.importName = importName;
        c.deprecated = type.deprecated;
        return c;
    }

    private static Candidate.Kind kindOf(TypeInfo.Kind kind) {
        switch (kind) {
            case INTERFACE: return Candidate.Kind.INTERFACE;
            case ENUM: return Candidate.Kind.ENUM;
            case RECORD: return Candidate.Kind.RECORD;
            case ANNOTATION: return Candidate.Kind.ANNOTATION;
            default: return Candidate.Kind.CLASS;
        }
    }

    // ── Packages ────────────────────────────────────────────────────────────

    /** Sub-packages and classes of {@code qualifier}: for an import, or a name written in full. */
    private void packageContents(String qualifier, boolean forImport) {
        String prefix = qualifier.isEmpty() ? "" : qualifier + ".";
        Set<String> packages = new TreeSet<>();
        Set<String> seen = new HashSet<>();

        if (env.project != null) {
            collectSubPackages(env.project.packages(), prefix, packages);
            for (TypeInfo type : env.project.types()) {
                if (type.outerName == null && type.packageName.equals(qualifier)
                        && seen.add(type.qualifiedName)) {
                    packageType(type(type, null), forImport);
                }
            }
        }
        for (TypeInfo type : file.types) {
            if (type.outerName == null && type.packageName.equals(qualifier)
                    && seen.add(type.qualifiedName)) {
                packageType(type(type, null), forImport);
            }
        }
        for (JarIndex jar : env.jars) {
            collectSubPackages(jar.packages(), prefix, packages);
            if (!jar.hasPackage(qualifier)) continue;
            for (JarIndex.Entry entry : jar.entries()) {
                if (entry.nested || !entry.packageName.equals(qualifier)) continue;
                if (!seen.add(entry.qualifiedName)) continue;
                Candidate c = new Candidate(Candidate.Kind.CLASS, entry.simpleName);
                c.typeText = entry.packageName;
                if (packageType(c, forImport)) jarOrigins.put(c, new Object[] {jar, entry});
            }
        }
        if (!env.platformIndexed) {
            Set<String> known = new HashSet<>();
            for (String name : KnownClasses.all()) {
                String pkg = Types.packageOf(name);
                known.add(pkg);
                if (pkg.equals(qualifier) && seen.add(name)) {
                    Candidate c = new Candidate(Candidate.Kind.CLASS, Types.simpleName(name));
                    c.typeText = pkg;
                    packageType(c, forImport);
                }
            }
            Set<String> withParents = new HashSet<>();
            for (String pkg : known) {
                while (!pkg.isEmpty() && withParents.add(pkg)) pkg = Types.packageOf(pkg);
            }
            collectSubPackages(withParents, prefix, packages);
        }

        for (String pkg : packages) {
            Candidate c = new Candidate(Candidate.Kind.PACKAGE, pkg);
            c.insertText = pkg + ".";
            c.reopen = true;
            c.tier = T_PACKAGE;
            offer(c);
        }

        // A class named in full: its nested types and, in a static import, its members.
        TypeInfo owner = qualifier.isEmpty() ? null : env.findQualified(qualifier);
        if (owner != null) {
            for (String nested : owner.nestedTypes) {
                TypeInfo type = env.findQualified(owner.qualifiedName + "." + nested);
                if (type != null) packageType(type(type, null), forImport && !ctx.importStatic);
            }
            if (forImport && ctx.importStatic) {
                Candidate all = new Candidate(Candidate.Kind.KEYWORD, "*");
                all.insertText = "*;";
                all.tier = T_KEYWORD;
                offer(all);
                Set<String> names = new HashSet<>();
                for (TypeInfo.Member m : owner.members) {
                    if (!m.isStatic() || m.isPrivate() || !names.add(m.name)) continue;
                    Candidate c = new Candidate(m.isMethod() ? Candidate.Kind.METHOD
                            : Candidate.Kind.FIELD, m.name);
                    c.typeText = Types.display(m.type);
                    c.insertText = m.name + ";";
                    c.tier = T_FIELD;
                    offer(c);
                }
            }
        }
        if (forImport && !ctx.importStatic && !qualifier.isEmpty() && owner == null) {
            Candidate all = new Candidate(Candidate.Kind.KEYWORD, "*");
            all.insertText = "*;";
            all.tier = T_PACKAGE - 10;
            offer(all);
        }
    }

    private boolean packageType(Candidate c, boolean endStatement) {
        c.tier = T_TYPE_IN_SCOPE;
        if (endStatement) c.insertText = c.name + ";";
        return offer(c);
    }

    private static void collectSubPackages(Set<String> all, String prefix, Set<String> out) {
        for (String pkg : all) {
            if (!pkg.startsWith(prefix) || pkg.length() == prefix.length()) continue;
            int dot = pkg.indexOf('.', prefix.length());
            out.add(dot < 0 ? pkg.substring(prefix.length()) : pkg.substring(prefix.length(), dot));
        }
    }

    // ── Members ─────────────────────────────────────────────────────────────

    private Candidate member(MemberCollector.Found f) {
        TypeInfo.Member m = f.member;
        Candidate c;
        if (m.isMethod()) {
            c = new Candidate(Candidate.Kind.METHOD, m.name);
            StringBuilder sb = new StringBuilder("(");
            for (int i = 0; i < f.paramTypes.size(); i++) {
                if (i > 0) sb.append(", ");
                String type = Types.display(f.paramTypes.get(i));
                if (m.varargs && i == f.paramTypes.size() - 1 && type.endsWith("[]")) {
                    type = type.substring(0, type.length() - 2) + "...";
                }
                sb.append(type);
                if (i < m.paramNames.size() && !m.paramNames.get(i).isEmpty()) {
                    sb.append(' ').append(m.paramNames.get(i));
                }
            }
            c.tail = sb.append(')').toString();
            c.call = true;
            c.hasParameters = !f.paramTypes.isEmpty();
        } else {
            c = new Candidate(m.kind == TypeInfo.Member.Kind.ENUM_CONSTANT
                    ? Candidate.Kind.ENUM_CONSTANT : Candidate.Kind.FIELD, m.name);
        }
        c.typeText = Types.display(f.type);
        c.isStatic = m.isStatic();
        c.deprecated = m.deprecated;
        c.depth = f.depth;
        if (expectedType != null && !f.type.isEmpty()
                && Types.simpleName(Types.erasure(f.type))
                        .equals(Types.simpleName(Types.erasure(expectedType)))) {
            c.bonus += 120;
        }
        return c;
    }

    /**
     * Whether code at the caret may use the member.
     *
     * @param inherited the member is reached through {@code this}, {@code super}
     *                  or with no receiver, so {@code protected} is enough
     */
    private boolean accessible(MemberCollector.Found f, boolean inherited) {
        TypeInfo.Member m = f.member;
        if (m.isPublic()) return true;
        if (m.isPrivate()) return sharesTopLevelClass(f.owner);
        if (f.owner.packageName.equals(file.packageName)) return true;
        return m.isProtected() && inherited;
    }

    /**
     * Private reaches as far as the outermost class around the declaration:
     * nested classes see each other's, a second class in the same file does not.
     */
    private boolean sharesTopLevelClass(TypeInfo owner) {
        TypeInfo top = file.byQualifiedName(owner.qualifiedName);
        if (top == null) return false;
        for (int hops = 0; top.outerName != null && hops < 16; hops++) {
            TypeInfo outer = file.byQualifiedName(top.outerName);
            if (outer == null) break;
            top = outer;
        }
        for (CaretContext.Enclosing here : ctx.enclosing) {
            if (here.qualifiedName != null) return here.qualifiedName.equals(top.qualifiedName);
        }
        return false;
    }

    // ── Ranking ─────────────────────────────────────────────────────────────

    private List<Candidate> rank() {
        List<Candidate> all = new ArrayList<>(found.values());
        final String typed = ctx.prefix;
        for (Candidate c : all) {
            if (c.kind == Candidate.Kind.LOCAL || c.kind == Candidate.Kind.PARAMETER) {
                if (expectedType != null && !c.typeText.isEmpty()
                        && Types.erasure(c.typeText).equals(
                                Types.simpleName(Types.erasure(expectedType)))) {
                    c.bonus += 120;
                }
            }
            // Letter case typed exactly is a stronger signal than case ignored.
            if (!typed.isEmpty() && c.name.startsWith(typed)) c.bonus += 40;
            c.bonus += UsageStats.boostOf(LANGUAGE, c);
        }
        Collections.sort(all, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                int byBucket = bucket(b) - bucket(a);
                if (byBucket != 0) return byBucket;
                int byScore = (b.tier + b.bonus) - (a.tier + a.bonus);
                if (byScore != 0) return byScore;
                int qa = a.match == null ? 0 : a.match.quality;
                int qb = b.match == null ? 0 : b.match.quality;
                if (qa != qb) return qb - qa;
                if (a.depth != b.depth) return a.depth - b.depth;
                int byName = a.name.compareToIgnoreCase(b.name);
                if (byName != 0) return byName;
                int byTail = a.tail.length() - b.tail.length();
                return byTail != 0 ? byTail : a.tail.compareTo(b.tail);
            }
        });

        List<Candidate> out = new ArrayList<>(Math.min(all.size(), LIMIT));
        for (Candidate c : all) {
            if (out.size() >= LIMIT) break;
            if (!finish(c)) continue;
            out.add(c);
        }
        return out;
    }

    /** 3: the name is exactly what was typed; 2: it starts with it; 0: it only contains it. */
    private int bucket(Candidate c) {
        if (ctx.prefix.isEmpty() || c.match == null) return 2;
        // A name that needs a qualifier written before it is not what was typed.
        if (matcher.isExact(c.name) && c.qualifier.isEmpty()) return 3;
        return c.match.fromStart ? 2 : 0;
    }

    /**
     * Completes a candidate that made the list with what was too costly to
     * work out for every class that merely matched: whether a jar class is an
     * interface, whether it is public, what {@code new} should write for it.
     *
     * @return false to drop the candidate after all
     */
    private boolean finish(Candidate c) {
        Object[] origin = jarOrigins.get(c);
        if (origin != null) {
            JarIndex jar = (JarIndex) origin[0];
            JarIndex.Entry entry = (JarIndex.Entry) origin[1];
            int access = jar.access(entry);
            if (!ClassFileReader.isPublicAccess(access) && !entry.packageName.equals(file.packageName)) {
                return false;
            }
            Candidate.Kind kind = kindOf(ClassFileReader.kindOfAccess(access));
            if (ctx.kind == CaretContext.Kind.ANNOTATION && kind != Candidate.Kind.ANNOTATION) return false;
            c.kind = kind;
        }
        if (ctx.kind == CaretContext.Kind.NEW && c.isType()) constructorCall(c);
        return true;
    }

    /** Turns a type into what follows {@code new}: the name, its diamond, its parentheses. */
    private void constructorCall(Candidate c) {
        String qualified = c.importName != null ? c.importName
                : c.typeText.isEmpty() ? c.name : c.typeText + "." + c.name;
        TypeInfo type = env.findQualified(qualified);
        if (type == null) type = env.resolve(c.name, env.bufferScope(ctx.innermostTypeName()));
        boolean generic = type != null && !type.typeParameters.isEmpty();
        boolean takesArguments = type == null;
        if (type != null) {
            for (TypeInfo.Member m : type.members) {
                if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR && !m.paramTypes.isEmpty()) {
                    takesArguments = true;
                    break;
                }
            }
        }
        String head = c.name + (generic ? "<>" : "");
        if (type != null && type.isAbstract() && type.kind != TypeInfo.Kind.ENUM) {
            // An interface or abstract class can only be instantiated with a body.
            c.snippet = Templates.escape(head) + "(" + (takesArguments && !type.isInterface() ? "$1" : "")
                    + ") {\n    $0\n}";
            return;
        }
        c.insertText = head + "()";
        c.call = false;
        c.caretBack = takesArguments ? 1 : 0;
    }
}
