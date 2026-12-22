package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinLexer.Lexed;
import com.ccs.javadroid.completion.KotlinLexer.Token;
import com.ccs.javadroid.completion.KotlinScope.Frame;
import com.ccs.javadroid.completion.KotlinScope.Place;
import com.ccs.javadroid.completion.KotlinScope.Variable;
import com.ccs.javadroid.completion.KotlinSourceParser.Import;
import com.ccs.javadroid.completion.KotlinSourceParser.KtCallable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;
import com.ccs.javadroid.completion.KotlinSourceParser.KtFile;
import com.ccs.javadroid.completion.KotlinSourceParser.Param;
import com.ccs.javadroid.completion.KotlinTypes.ClassRef;
import com.ccs.javadroid.completion.KotlinTypes.Member;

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
 * Completion for Kotlin: source and caret in, ranked suggestions out.
 *
 * <p>The work is shared out the way the Java engine's is. {@link KotlinScope}
 * says what kind of place the caret is in and what is declared around it,
 * {@link KotlinTyper} follows an expression to its type, {@link KotlinTypes}
 * lists what a type has — whether it was declared in Kotlin, is one of the
 * language's own, or is a Java class from the project, a jar or the running
 * VM. This class asks each the question its place calls for, and ranks the
 * answers.</p>
 *
 * <p>Like the other engines it touches neither the editor nor Android, and it
 * returns the same {@link JavaCompletionEngine.Result}, so the popup and the
 * code that applies a suggestion are shared. A suggestion that needs an
 * import carries it as {@link Candidate.ImportStyle#KOTLIN}.</p>
 */
final class KotlinCompletionEngine {

    private static final int LIMIT = 100;
    /** Under which language picks are remembered; see {@link UsageStats}. */
    static final String LANGUAGE = "kotlin";

    // Ranking bands, highest first; the same scale as the Java engine's.
    private static final int T_LOCAL = 900;
    private static final int T_FIELD = 850;
    private static final int T_METHOD = 840;
    private static final int T_INHERITED = 800;
    private static final int T_KEYWORD = 760;
    private static final int T_OVERRIDE = 720;
    private static final int T_TOP_LEVEL = 700;
    private static final int T_STDLIB = 680;
    private static final int T_TYPE_IN_SCOPE = 650;
    private static final int T_OBJECT_MEMBER = 600;
    private static final int T_TEMPLATE = 500;
    private static final int T_TYPE_PROJECT = 450;
    private static final int T_TYPE_COMMON = 430;
    private static final int T_FUNCTION_ELSEWHERE = 400;
    private static final int T_TYPE_OTHER = 360;
    private static final int T_PACKAGE = 300;
    private static final int T_POSTFIX = 200;
    private static final int T_WORD = 100;

    private static final String[] MODIFIERS = {
            "private", "protected", "internal", "public", "open", "abstract", "final", "override",
            "sealed", "data", "enum", "annotation", "inner", "companion", "lateinit", "const",
            "suspend", "inline", "infix", "operator", "tailrec", "external", "value"};
    private static final Set<String> TOP_LEVEL_ONLY_NOT = new HashSet<>(Arrays.asList(
            "protected", "override", "inner", "companion", "lateinit"));
    private static final String[] DECLARATIONS = {
            "fun", "val", "var", "class", "interface", "object", "typealias"};
    private static final String[] CLASS_BODY_EXTRAS = {"init", "constructor"};
    private static final String[] FILE_HEADER = {"package", "import"};
    private static final String[] STATEMENT_KEYWORDS = {
            "val", "var", "if", "when", "for", "while", "do", "return", "try", "throw", "break",
            "continue", "fun"};
    /** Legal at the start of a statement, and seldom what is being typed there. */
    private static final String[] RARE_STATEMENT_KEYWORDS = {"class", "object", "interface", "typealias"};
    private static final String[] EXPRESSION_KEYWORDS = {
            "true", "false", "null", "this", "super", "if", "when", "try", "object"};
    private static final String[] INFIX_KEYWORDS = {"in", "is", "as"};
    /**
     * What is reached for most on a collection or a string. Before a letter
     * is typed the list is longer than the popup shows, and these should be
     * in the part that is seen.
     */
    private static final Set<String> EVERYDAY = new HashSet<>(Arrays.asList(
            "size", "length", "isEmpty", "isNotEmpty", "first", "last", "firstOrNull", "lastOrNull",
            "get", "getOrNull", "contains", "indexOf", "add", "addAll", "remove", "clear", "map", "filter",
            "forEach", "forEachIndexed", "any", "all", "none", "count", "find", "joinToString", "sorted",
            "sortedBy", "toList", "toMutableList", "toSet", "keys", "values", "entries", "trim", "split",
            "substring", "startsWith", "endsWith", "replace", "lowercase", "uppercase", "toInt"));
    /** Kotlin packages people import from that have no classes the tables know. */
    private static final String[] KOTLIN_PACKAGES = {
            "kotlin", "kotlin.collections", "kotlin.comparisons", "kotlin.io", "kotlin.math",
            "kotlin.properties", "kotlin.random", "kotlin.ranges", "kotlin.reflect", "kotlin.sequences",
            "kotlin.text", "kotlin.concurrent", "kotlin.jvm", "kotlin.time", "kotlin.system"};

    final CharSequence source;
    private final Lexed lx;
    private final KtFile file;
    final KotlinScope scope;
    private final TypeEnvironment env;
    final KotlinTypes types;
    final KotlinTyper typer;
    @Nullable private final KotlinProjectIndex project;
    /** The file's name without its folder and extension: {@code UserRepository.kt} → {@code UserRepository}. */
    @Nullable private final String fileBaseName;
    private final CamelHumpMatcher matcher;
    private final Map<String, Candidate> found = new HashMap<>();
    /** Where a jar type came from, so its kind can be read once it has made the list. */
    private final Map<Candidate, Object[]> jarOrigins = new HashMap<>();
    @Nullable KotlinTyper.Context cx;
    @Nullable final KtClass enclosing;
    /** Whether the list ends up with an item Enter may accept. */
    private boolean focused = true;
    /** Members left out on purpose; the word fallback must not bring them back. */
    private final Set<String> withheld = new HashSet<>();
    /** The type each suggestion stands for, as Kotlin writes it; for ranking by the expected type. */
    private final Map<Candidate, String> valueTypes = new HashMap<>();
    /** What a type suggestion was made from: a {@link KtClass}, a {@link TypeInfo} or a qualified name. */
    private final Map<Candidate, Object> typeOrigins = new HashMap<>();
    /** The type the code at the caret has to produce, when it can be told; null otherwise. */
    @Nullable private String expectedType;
    /** Type names written in an expression stand for a call of the constructor. */
    private boolean constructorCalls;
    private final Map<String, Boolean> subtypes = new HashMap<>();

    // What the file's imports make visible.
    private final Set<String> imported = new HashSet<>();
    private final Set<String> starred = new HashSet<>();

    private KotlinCompletionEngine(CharSequence source, Lexed lx, KtFile file, KotlinScope scope,
                                   @Nullable String fileName,
                                   @Nullable File projectRoot, @Nullable ProjectIndex javaProject,
                                   @Nullable List<JarIndex> jars, boolean platformIndexed,
                                   @Nullable ClassLoader loader) {
        this.source = source;
        this.fileBaseName = baseName(fileName);
        this.lx = lx;
        this.file = file;
        this.scope = scope;
        this.project = KotlinProjectIndex.of(projectRoot);
        this.env = new TypeEnvironment(SourceParser.parse(""), javaProject, jars, loader);
        this.env.platformIndexed = platformIndexed;
        this.types = new KotlinTypes(file, project, env);
        this.types.localClasses.addAll(scope.localClasses);
        this.typer = new KotlinTyper(types);
        this.matcher = new CamelHumpMatcher(scope.prefix);
        this.enclosing = scope.innermostClass();
        for (Import imp : file.imports) {
            if (imp.name.endsWith(".*")) starred.add(imp.name.substring(0, imp.name.length() - 2));
            else imported.add(imp.name);
        }
    }

    /**
     * Completes at {@code caret}.
     *
     * @param projectRoot     where the project's other Kotlin files are, or null
     * @param javaProject     the project's Java sources, or null
     * @param jars            the libraries the project compiles against
     * @param platformIndexed whether {@code jars} holds the platform's classes
     * @param loader          where classes not in a jar are looked up, or null for this VM's
     */
    @NonNull
    static JavaCompletionEngine.Result complete(@NonNull CharSequence source, int caret,
                                                @Nullable File projectRoot,
                                                @Nullable ProjectIndex javaProject,
                                                @Nullable List<JarIndex> jars, boolean platformIndexed,
                                                @Nullable ClassLoader loader) {
        return complete(source, caret, null, projectRoot, javaProject, jars, platformIndexed, loader);
    }

    /**
     * Completes at {@code caret} in the file called {@code fileName}, a bare
     * name or a path; the name is what a top-level class is suggested to be
     * called.
     */
    @NonNull
    static JavaCompletionEngine.Result complete(@NonNull CharSequence source, int caret,
                                                @Nullable String fileName,
                                                @Nullable File projectRoot,
                                                @Nullable ProjectIndex javaProject,
                                                @Nullable List<JarIndex> jars, boolean platformIndexed,
                                                @Nullable ClassLoader loader) {
        caret = Math.max(0, Math.min(caret, source.length()));
        Lexed lx = KotlinLexer.lex(source);
        KtFile file = KotlinSourceParser.parse(source, lx);
        KotlinScope scope = KotlinScope.analyze(source, caret, lx, file);
        if (scope.place == Place.NONE || scope.prefix.isEmpty() && !opensWithoutPrefix(scope)) {
            return new JavaCompletionEngine.Result(Collections.<Candidate>emptyList(), scope.prefix,
                    scope.suffixLength, false);
        }
        KotlinCompletionEngine engine = new KotlinCompletionEngine(source, lx, file, scope, fileName, projectRoot,
                javaProject, jars == null ? new ArrayList<JarIndex>() : new ArrayList<>(jars),
                platformIndexed, loader);
        try {
            return engine.run();
        } catch (RuntimeException broken) {
            // Code mangled past what the readers expect: no list rather than a crash.
            return new JavaCompletionEngine.Result(Collections.<Candidate>emptyList(), scope.prefix,
                    scope.suffixLength, false);
        }
    }

    /**
     * An engine that knows what names mean at {@code caret}, for what else
     * the editor asks about the code there. It completes nothing.
     */
    @NonNull
    static KotlinCompletionEngine analysis(@NonNull CharSequence source, int caret, @NonNull Lexed lx,
                                           @NonNull KtFile file, @Nullable File projectRoot,
                                           @Nullable ProjectIndex javaProject, @Nullable List<JarIndex> jars,
                                           boolean platformIndexed, @Nullable ClassLoader loader) {
        KotlinCompletionEngine engine = new KotlinCompletionEngine(source, lx, file,
                KotlinScope.analyze(source, caret, lx, file), null, projectRoot, javaProject,
                jars == null ? new ArrayList<JarIndex>() : new ArrayList<>(jars), platformIndexed, loader);
        engine.cx = engine.context();
        return engine;
    }

    /** Where the popup may open before a letter has been typed. */
    private static boolean opensWithoutPrefix(KotlinScope scope) {
        switch (scope.place) {
            case MEMBER:
            case CALLABLE_REFERENCE:
            case ANNOTATION:
                return true;
            case NAME:
                // The caret put into a declaration that is already written: val |: File.
                // While a declaration is being typed nothing follows the name, and nothing is offered.
                return true;
            case IMPORT:
                return !scope.importQualifier.isEmpty();
            case CODE:
                // An empty line in when (color) { }: the colors that have no branch yet.
                return scope.whenBranch;
            default:
                return false;
        }
    }

    private JavaCompletionEngine.Result run() {
        cx = context();
        switch (scope.place) {
            case MEMBER:
                members();
                break;
            case CALLABLE_REFERENCE:
                references();
                break;
            case IMPORT:
                packageContents(scope.importQualifier);
                break;
            case ANNOTATION:
                annotations();
                break;
            case TYPE:
                whenBranches();
                typeParameters();
                types(false);
                break;
            case NAME:
                names();
                break;
            case CODE:
                if (scope.prefix.isEmpty()) whenBranches();
                else code();
                break;
            case CLASS_BODY:
                declarations(false);
                break;
            case TOP_LEVEL:
                declarations(true);
                break;
            default:
                break;
        }
        List<Candidate> ranked = rank();
        return new JavaCompletionEngine.Result(ranked, scope.prefix, scope.suffixLength,
                focused && !ranked.isEmpty());
    }

    /** What names mean at the caret: the variables in scope and the implicit receivers. */
    private KotlinTyper.Context context() {
        List<String> receivers = new ArrayList<>();
        KotlinTyper.Context context = new KotlinTyper.Context(lx, file, enclosing, scope.variables,
                scope.localFunctions, receivers, null);
        // when (this) { is Circle -> … }: inside the branch "this" is a Circle as well.
        List<KotlinSmartCasts.Fact> checked = typer.casts(lx).at("this", scope.limit);
        int next = checked.size() - 1;                          // the earliest check is last
        for (Frame frame : scope.frames) {
            while (next >= 0 && frame.kind == Frame.Kind.LAMBDA && checked.get(next).from <= frame.open) {
                receivers.add(checked.get(next--).type);
            }
            switch (frame.kind) {
                case CLASS:
                    if (frame.type != null) receivers.add(frame.type.selfType());
                    break;
                case FUNCTION:
                    if (frame.function != null && frame.function.receiver != null) {
                        receivers.add(frame.function.receiver);
                    }
                    break;
                case LAMBDA:
                    // The list is the context's own: a receiver found here is seen by the next lambda in.
                    KotlinTyper.LambdaInfo info = typer.lambdaInfo(frame.open, context);
                    if (info != null && info.receiver != null) receivers.add(info.receiver);
                    break;
                default:
                    break;
            }
        }
        KtCallable expression = scope.expressionFunction;
        if (expression != null && expression.receiver != null && !receivers.contains(expression.receiver)) {
            receivers.add(expression.receiver);
        }
        while (next >= 0) receivers.add(checked.get(next--).type);
        return context;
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
        if (scope.receiverFrom < 0 || scope.receiverFrom >= scope.receiverTo) return;
        KotlinTyper.Typed receiver = typer.expression(scope.receiverFrom, scope.receiverTo, cx);
        Token dot = lx.at(scope.receiverTo);
        if (receiver != null && receiver.packageName != null) {
            packageContents(receiver.packageName);
            return;
        }
        if (receiver != null && receiver.classRef != null) {
            staticMembers(receiver.classRef);
            return;
        }
        String type = receiver == null ? null : receiver.type;
        if (type != null) {
            boolean viaSuper = scope.receiverTo - scope.receiverFrom == 1
                    && lx.at(scope.receiverFrom).is("super");
            valueMembers(type, viaSuper);
            if (receiver.declared != null) valueMembers(receiver.declared, false);
        }
        if (dot.is(".")) postfixTemplates(type);
    }

    /** What a value of {@code type} offers after a dot. */
    private void valueMembers(String type, boolean viaSuper) {
        List<Member> members = types.membersOf(type, file, enclosing);
        Set<String> syntheticGetters = syntheticGetters(members);
        ClassRef ref = types.resolve(type, file, enclosing);
        boolean javaReceiver = ref != null && ref.java != null;
        for (Member m : members) {
            if (m.hidden || m.kind == Member.Kind.TYPE || m.isStatic && m.isJava()) continue;
            if (viaSuper && m.isAbstract) continue;
            if (isShadowedGetter(m, syntheticGetters)) continue;
            if (!accessible(m)) continue;
            Candidate c = member(m);
            c.tier = javaReceiver ? javaReceiverTier(m) : memberTier(m);
            if (scope.prefix.isEmpty() && EVERYDAY.contains(m.name) && m.depth < KotlinTypes.ANY_DEPTH) {
                c.bonus += 30;
            }
            offer(c);
        }
    }

    /** The getters Kotlin shows as properties: {@code getName} once {@code name} is offered. */
    private static Set<String> syntheticGetters(List<Member> members) {
        Set<String> out = new HashSet<>();
        for (Member m : members) {
            if (m.synthetic) out.add(getterOf(m));
        }
        return out;
    }

    /** A Java getter whose property is offered: Kotlin code writes {@code file.name}, not {@code getName()}. */
    private static boolean isShadowedGetter(Member m, Set<String> syntheticGetters) {
        return m.kind == Member.Kind.METHOD && m.paramTypes.isEmpty() && syntheticGetters.contains(m.name);
    }

    /**
     * On a Java class, what Kotlin adds or renames — {@code size}, {@code first()},
     * {@code map { }}, the getters as properties — ranks with the class's own
     * methods, ahead of the Java API that it stands in for.
     */
    private static int javaReceiverTier(Member m) {
        if (m.depth >= KotlinTypes.SCOPE_DEPTH) return T_OBJECT_MEMBER - 20;
        if (m.depth >= KotlinTypes.ANY_DEPTH) return T_OBJECT_MEMBER;
        if (m.extension && m.depth >= KotlinTypes.EXTENSION_DEPTH) return T_INHERITED - 30;
        boolean kotlinView = m.synthetic || m.owner != null && m.owner.file == KotlinStdLibrary.file();
        if (kotlinView) return m.isCallable() ? T_LOCAL : T_LOCAL + 5;
        return T_LOCAL - 15 - Math.min(m.depth, 20) * 5;
    }

    private static String getterOf(Member synthetic) {
        String name = synthetic.name;
        if (name.startsWith("is") && name.length() > 2 && Character.isUpperCase(name.charAt(2))) return name;
        return "get" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static int memberTier(Member m) {
        if (m.depth >= KotlinTypes.SCOPE_DEPTH) return T_OBJECT_MEMBER - 20;
        if (m.depth >= KotlinTypes.ANY_DEPTH) return T_OBJECT_MEMBER;
        if (m.extension && m.depth >= KotlinTypes.EXTENSION_DEPTH) return T_INHERITED - 30;
        return T_LOCAL - Math.min(m.depth, 20) * 5;
    }

    /** After {@code Name.}: an object's members, a companion's, enum entries, Java statics, nested classes. */
    private void staticMembers(ClassRef ref) {
        for (Member m : types.staticMembersOf(ref)) {
            if (m.hidden || !accessible(m)) continue;
            Candidate c = member(m);
            c.tier = m.kind == Member.Kind.TYPE ? T_FIELD - 10 : T_LOCAL - Math.min(m.depth, 20) * 5;
            offer(c);
        }
        if (ref.kotlin != null && ref.kotlin.kind == KtClass.Kind.ENUM) return;
        if (ref.java != null && ref.java.kind == TypeInfo.Kind.ENUM) {
            for (TypeInfo.Member m : ref.java.members) {
                if (m.kind != TypeInfo.Member.Kind.ENUM_CONSTANT) continue;
                Candidate c = new Candidate(Candidate.Kind.ENUM_CONSTANT, m.name);
                c.typeText = ref.java.simpleName;
                c.tier = T_LOCAL;
                offer(c);
            }
        }
    }

    private void postfixTemplates(@Nullable String type) {
        if (scope.receiverTo >= lx.tokens.size()) return;
        int from = lx.at(scope.receiverFrom).start;
        int dot = lx.at(scope.receiverTo).start;
        if (from >= dot || dot > source.length()) return;
        String expression = source.subSequence(from, dot).toString().trim();
        if (expression.isEmpty() || expression.indexOf('\n') >= 0) return;
        if (expression.equals("this") || expression.equals("super")) return;
        boolean iterable = false;
        boolean indexed = false;
        if (type != null) {
            for (Member m : types.membersOf(type, file, enclosing)) {
                if (m.isCallable() && m.name.equals("iterator") && m.paramTypes.isEmpty()) iterable = true;
                if (!m.isCallable() && m.name.equals("indices")) indexed = true;
            }
        }
        for (Templates.Postfix p : KotlinTemplates.postfix(expression, type, iterable, indexed)) {
            Candidate c = new Candidate(Candidate.Kind.POSTFIX, p.key);
            c.typeText = p.description;
            c.snippet = p.body;
            c.replaceFrom = from;
            c.tier = T_POSTFIX;
            offer(c);
        }
    }

    // ── After :: ────────────────────────────────────────────────────────────

    private void references() {
        boolean bare = scope.receiverFrom >= scope.receiverTo;
        if (bare) {
            for (KtCallable f : scope.localFunctions) offerReference(types.fromCallable(f), T_LOCAL);
            implicitReceiverMembers(true);
            topLevel(true);
            return;
        }
        KotlinTyper.Typed receiver = typer.expression(scope.receiverFrom, scope.receiverTo, cx);
        if (receiver == null) return;
        String type = receiver.classRef != null ? classType(receiver.classRef) : receiver.type;
        Candidate literal = new Candidate(Candidate.Kind.KEYWORD, "class");
        literal.typeText = "KClass";
        literal.tier = T_KEYWORD;
        offer(literal);
        if (type == null) return;
        for (Member m : types.membersOf(type, file, enclosing)) {
            if (m.hidden || m.kind == Member.Kind.TYPE || m.depth >= KotlinTypes.SCOPE_DEPTH) continue;
            if (!accessible(m)) continue;
            offerReference(m, memberTier(m));
        }
    }

    private String classType(ClassRef ref) {
        if (ref.isBuiltin()) return ref.simpleName();
        return ref.kotlin != null && ref.kotlin.local ? ref.kotlin.name : ref.qualifiedName();
    }

    /** A callable as it is named after {@code ::}: no parentheses. */
    private void offerReference(Member m, int tier) {
        Candidate c = member(m);
        c.call = false;
        c.hasParameters = false;
        c.snippet = null;
        c.tier = tier;
        offer(c);
    }

    // ── Imports ─────────────────────────────────────────────────────────────

    /** Sub-packages and classes of {@code qualifier}: in an import, or a name written in full. */
    private void packageContents(String qualifier) {
        boolean forImport = scope.place == Place.IMPORT;
        String prefix = qualifier.isEmpty() ? "" : qualifier + ".";
        Set<String> packages = new TreeSet<>();
        Set<String> seen = new HashSet<>();

        Set<String> kotlinPackages = new HashSet<>(Arrays.asList(KOTLIN_PACKAGES));
        kotlinPackages.add("kotlin");
        collectSubPackages(withParents(kotlinPackages), prefix, packages);
        if (project != null) {
            collectSubPackages(project.packages(), prefix, packages);
            for (KtClass c : project.classes()) {
                if (c.outer != null || c.local || !c.file.packageName.equals(qualifier)) continue;
                if (seen.add(c.qualifiedName)) packageType(kotlinType(c, null));
            }
            if (forImport) {
                Set<String> names = new HashSet<>();
                for (KtCallable f : project.callables()) {
                    if (f.isPrivate) continue;
                    if (!f.file.packageName.equals(qualifier) || !names.add(f.name)) continue;
                    Candidate c = new Candidate(f.isFunction() ? Candidate.Kind.FUNCTION
                            : Candidate.Kind.PROPERTY, f.name);
                    c.typeText = qualifier;
                    c.tier = T_TYPE_IN_SCOPE - 10;
                    offer(c);
                }
            }
        }
        for (KtClass c : file.classes) {
            if (c.outer != null || c.local || !file.packageName.equals(qualifier)) continue;
            if (seen.add(c.qualifiedName)) packageType(kotlinType(c, null));
        }
        if (qualifier.equals("kotlin")) {
            for (KtClass c : KotlinStdLibrary.file().classes) {
                if (c.outer != null || c.name.startsWith("__")) continue;
                if (KotlinStdLibrary.displayPackage(c.name).equals("kotlin") && seen.add(c.qualifiedName)) {
                    packageType(kotlinType(c, null));
                }
            }
        }
        if (env.project != null) {
            collectSubPackages(env.project.packages(), prefix, packages);
            for (TypeInfo type : env.project.types()) {
                if (type.outerName == null && type.packageName.equals(qualifier)
                        && seen.add(type.qualifiedName)) {
                    packageType(javaType(type, null));
                }
            }
        }
        for (JarIndex jar : env.jars) {
            collectSubPackages(jar.packages(), prefix, packages);
            if (!jar.hasPackage(qualifier)) continue;
            KotlinLibraryIndex library = jar.kotlin();
            KtFile declarations = library == null ? null : library.file(qualifier);
            if (declarations != null) {
                Set<String> names = new HashSet<>();
                for (KtCallable f : declarations.callables) {
                    // In code a full name reaches what is called on nothing; an import takes extensions too.
                    if (!forImport && f.receiver != null || !names.add(f.name)) continue;
                    Candidate c = forImport ? new Candidate(f.isFunction() ? Candidate.Kind.FUNCTION
                            : Candidate.Kind.PROPERTY, f.name) : member(types.fromCallable(f));
                    if (forImport) c.typeText = qualifier;
                    c.tier = T_TYPE_IN_SCOPE - 10;
                    offer(c);
                }
                for (String alias : declarations.typeAliases.keySet()) {
                    Candidate c = new Candidate(Candidate.Kind.TYPEDEF, alias);
                    c.typeText = qualifier;
                    packageType(c);
                }
            }
            for (JarIndex.Entry entry : jar.entries()) {
                if (entry.nested || !entry.packageName.equals(qualifier)) continue;
                if (library != null && library.isFacade(entry.qualifiedName)) continue;
                if (!seen.add(entry.qualifiedName)) continue;
                Candidate c = new Candidate(Candidate.Kind.CLASS, entry.simpleName);
                c.typeText = entry.packageName;
                if (packageType(c)) jarOrigins.put(c, new Object[] {jar, entry});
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
                    TypeInfo info = env.findQualified(name);
                    if (info != null) c.kind = javaKind(info.kind);
                    packageType(c);
                }
            }
            collectSubPackages(withParents(known), prefix, packages);
        }

        for (String pkg : packages) {
            Candidate c = new Candidate(Candidate.Kind.PACKAGE, pkg);
            c.insertText = pkg + ".";
            c.reopen = true;
            c.tier = T_PACKAGE;
            offer(c);
        }

        // A class named in full: its nested types.
        ClassRef owner = qualifier.isEmpty() ? null : types.findQualified(qualifier);
        if (owner != null) {
            if (owner.kotlin != null) {
                for (KtClass n : owner.kotlin.nested) {
                    if (!n.companion) packageType(kotlinType(n, null));
                }
            } else {
                for (String nested : owner.java.nestedTypes) {
                    TypeInfo type = env.findQualified(owner.java.qualifiedName + "." + nested);
                    if (type != null) packageType(javaType(type, null));
                }
            }
        }
        if (forImport && !qualifier.isEmpty()) {
            Candidate all = new Candidate(Candidate.Kind.KEYWORD, "*");
            all.tier = T_PACKAGE - 10;
            offer(all);
        }
    }

    private boolean packageType(Candidate c) {
        c.tier = T_TYPE_IN_SCOPE;
        return offer(c);
    }

    private static Set<String> withParents(Set<String> packages) {
        Set<String> out = new HashSet<>();
        for (String pkg : packages) {
            while (!pkg.isEmpty() && out.add(pkg)) pkg = Types.packageOf(pkg);
        }
        return out;
    }

    private static void collectSubPackages(Set<String> all, String prefix, Set<String> out) {
        for (String pkg : all) {
            if (!pkg.startsWith(prefix) || pkg.length() == prefix.length()) continue;
            int dot = pkg.indexOf('.', prefix.length());
            out.add(dot < 0 ? pkg.substring(prefix.length()) : pkg.substring(prefix.length(), dot));
        }
    }

    // ── Annotations ─────────────────────────────────────────────────────────

    private void annotations() {
        for (String name : KotlinStdLibrary.ANNOTATIONS) {
            Candidate c = new Candidate(Candidate.Kind.ANNOTATION, name);
            c.typeText = name.startsWith("Jvm") || name.equals("Throws") || name.equals("Volatile")
                    || name.equals("Synchronized") || name.equals("Transient") || name.equals("Strictfp")
                    ? "kotlin.jvm" : "kotlin";
            c.tier = T_TYPE_IN_SCOPE + 10;
            offer(c);
        }
        types(true);
    }

    // ── Types ───────────────────────────────────────────────────────────────

    /** The type parameters of the declarations around the caret: T, K, V. */
    private void typeParameters() {
        Set<String> names = new LinkedHashSet<>();
        if (scope.enclosingFunction != null) names.addAll(scope.enclosingFunction.typeParameters);
        // A header the caret is in has no frame of its own: fun <T> f(): T|, class Box<T>(val x: T|.
        List<KtCallable> callables = new ArrayList<>(file.callables);
        if (enclosing != null) callables.addAll(enclosing.members);
        for (KtCallable f : callables) {
            if (f.nameIndex >= 0 && f.nameIndex < scope.limit && (f.end < 0 || f.end >= scope.limit)) {
                names.addAll(f.typeParameters);
            }
        }
        for (KtClass c : file.classes) {
            if (c.nameIndex >= 0 && c.nameIndex < scope.limit
                    && (c.bodyClose < 0 && c.bodyOpen < 0 || c.bodyClose >= scope.limit)) {
                names.addAll(c.typeParameters);
            }
        }
        for (int i = scope.frames.size() - 1; i >= 0; i--) {
            Frame f = scope.frames.get(i);
            if (f.function != null) names.addAll(f.function.typeParameters);
            if (f.type != null) names.addAll(f.type.typeParameters);
        }
        for (String name : names) {
            Candidate c = new Candidate(Candidate.Kind.CLASS, name);
            c.typeText = "type parameter";
            c.tier = T_LOCAL;
            offer(c);
        }
    }

    /**
     * Every type that can be named here. Those the file can already write by
     * their simple name come first; the rest carry the import that accepting
     * them adds, and are only looked for once the typing looks like a class
     * name.
     */
    private void types(boolean annotationsOnly) {
        String typed = scope.prefix;
        boolean wide = typed.isEmpty() ? annotationsOnly
                : Character.isUpperCase(typed.charAt(0)) || typed.length() >= 3;
        boolean classNameTyped = !typed.isEmpty() && Character.isUpperCase(typed.charAt(0));
        Set<String> seen = new HashSet<>();

        // Declared right here: local classes, the file's, the enclosing classes' nested ones.
        for (KtClass c : scope.localClasses) {
            if (c.name.isEmpty() || annotationsOnly && c.kind != KtClass.Kind.ANNOTATION) continue;
            Candidate cand = kotlinType(c, null);
            cand.tier = T_TYPE_IN_SCOPE + 20;
            offer(cand);
        }
        for (Frame f : scope.frames) {
            if (f.type == null) continue;
            for (KtClass n : f.type.nested) {
                if (n.companion || annotationsOnly && n.kind != KtClass.Kind.ANNOTATION) continue;
                Candidate cand = kotlinType(n, null);
                cand.tier = T_TYPE_IN_SCOPE + 15;
                offer(cand);
            }
        }
        for (KtClass c : file.classes) {
            if (c.outer != null || c.local || !seen.add(c.qualifiedName)) continue;
            if (annotationsOnly && c.kind != KtClass.Kind.ANNOTATION) continue;
            Candidate cand = kotlinType(c, null);
            cand.tier = T_TYPE_IN_SCOPE + 10;
            offer(cand);
        }
        if (!annotationsOnly) {
            for (KtClass c : KotlinStdLibrary.file().classes) {
                if (c.outer != null || c.name.startsWith("__") || !seen.add(c.qualifiedName)) continue;
                Candidate cand = kotlinType(c, null);
                cand.typeText = KotlinStdLibrary.displayPackage(c.name);
                cand.tier = T_TYPE_IN_SCOPE + 5;
                offer(cand);
            }
            for (Map.Entry<String, String> alias : KotlinStdLibrary.file().typeAliases.entrySet()) {
                String name = alias.getKey();
                if (!seen.add("kotlin." + name)) continue;
                seen.add(Types.erasure(alias.getValue()));
                Candidate cand = new Candidate(Candidate.Kind.CLASS, name);
                typeOrigins.put(cand, Types.erasure(alias.getValue()));
                cand.typeText = KotlinStdLibrary.displayPackage(name);
                cand.tier = T_TYPE_IN_SCOPE + 5;
                offer(cand);
            }
            for (Map.Entry<String, String> alias : file.typeAliases.entrySet()) {
                Candidate cand = new Candidate(Candidate.Kind.TYPEDEF, alias.getKey());
                cand.typeText = KotlinTypes.display(alias.getValue());
                cand.tier = T_TYPE_IN_SCOPE + 10;
                offer(cand);
            }
        }
        if (project != null) {
            for (KtClass c : project.classes()) {
                if (c.outer != null || c.local || types.isBufferCopy(c.file)) continue;
                if (annotationsOnly && c.kind != KtClass.Kind.ANNOTATION) continue;
                if (!seen.add(c.qualifiedName)) continue;
                boolean inScope = inScope(c.qualifiedName, c.file.packageName, false);
                if (!inScope && !wide) continue;
                Candidate cand = kotlinType(c, inScope ? null : c.qualifiedName);
                cand.tier = inScope ? T_TYPE_IN_SCOPE : T_TYPE_PROJECT;
                offer(cand);
            }
        }
        if (env.project != null) {
            for (TypeInfo type : env.project.types()) {
                if (annotationsOnly && type.kind != TypeInfo.Kind.ANNOTATION) continue;
                if (!seen.add(type.qualifiedName) || hiddenJavaType(type.qualifiedName)) continue;
                boolean inScope = inScope(type.qualifiedName, type.packageName, type.outerName != null);
                if (!inScope && !wide) continue;
                Candidate cand = javaType(type, inScope ? null : type.qualifiedName);
                cand.tier = inScope ? T_TYPE_IN_SCOPE : T_TYPE_PROJECT;
                offer(cand);
            }
        }
        for (JarIndex jar : env.jars) {
            KotlinLibraryIndex library = jar.kotlin();
            if (library != null && !annotationsOnly) libraryAliases(library, wide, seen);
            for (JarIndex.Entry entry : jar.entries()) {
                if (!matcher.mayMatch(entry.letters)) continue;
                CamelHumpMatcher.Match match = matcher.match(entry.simpleName);
                if (match == null) continue;
                boolean inScope = inScope(entry.qualifiedName, entry.packageName, entry.nested);
                if (!inScope) {
                    if (!wide) continue;
                    if (!classNameTyped && !match.fromStart) continue;
                }
                if (hiddenJavaType(entry.qualifiedName) || !seen.add(entry.qualifiedName)) continue;
                if (library != null && library.isFacade(entry.qualifiedName)) continue;
                Candidate c = new Candidate(Candidate.Kind.CLASS, entry.simpleName);
                c.typeText = entry.nested ? Types.packageOf(entry.qualifiedName) : entry.packageName;
                c.importName = inScope ? null : entry.qualifiedName;
                c.importStyle = Candidate.ImportStyle.KOTLIN;
                c.tier = inScope ? T_TYPE_IN_SCOPE - (entry.packageName.equals("java.lang") ? 5 : 0)
                        : unimportedTier(entry.qualifiedName, entry.nested);
                if (offer(c)) jarOrigins.put(c, new Object[] {jar, entry});
            }
        }
        if (!env.platformIndexed) {
            for (String name : KnownClasses.all()) {
                if (!seen.add(name) || hiddenJavaType(name)) continue;
                TypeInfo type = env.findQualified(name);
                if (type == null) continue;
                if (annotationsOnly && type.kind != TypeInfo.Kind.ANNOTATION) continue;
                boolean inScope = inScope(name, type.packageName, type.outerName != null);
                if (!inScope && !wide) continue;
                Candidate c = javaType(type, inScope ? null : name);
                c.tier = inScope ? T_TYPE_IN_SCOPE - 5 : T_TYPE_COMMON;
                offer(c);
            }
        }
        // What the file imports is in scope even when no index knows the class.
        for (Import imp : file.imports) {
            String visible = imp.visibleName();
            if (visible == null || annotationsOnly || !seen.add(imp.name)) continue;
            if (!visible.isEmpty() && Character.isLowerCase(visible.charAt(0))) continue;   // a function
            Candidate c = new Candidate(Candidate.Kind.CLASS, visible);
            typeOrigins.put(c, imp.name);
            c.typeText = Types.packageOf(imp.name);
            c.tier = T_TYPE_IN_SCOPE;
            offer(c);
        }
    }

    private void libraryAliases(KotlinLibraryIndex library, boolean wide, Set<String> seen) {
        for (KtFile declarations : library.files()) {
            for (Map.Entry<String, String> alias : declarations.typeAliases.entrySet()) {
                String qualified = declarations.packageName + "." + alias.getKey();
                boolean inScope = inScope(qualified, declarations.packageName, false);
                if (!inScope && !wide || matcher.match(alias.getKey()) == null || !seen.add(qualified)) continue;
                Candidate c = new Candidate(Candidate.Kind.TYPEDEF, alias.getKey());
                c.typeText = KotlinTypes.display(alias.getValue());
                c.importName = inScope ? null : qualified;
                c.importStyle = Candidate.ImportStyle.KOTLIN;
                c.tier = inScope ? T_TYPE_IN_SCOPE : T_TYPE_OTHER;
                offer(c);
            }
        }
    }

    /** Java classes Kotlin code names otherwise: {@code java.lang.Integer} is {@code Int}. */
    private static boolean hiddenJavaType(String qualifiedName) {
        if (KotlinStdLibrary.isAliasedJavaClass(qualifiedName)) return true;
        return !KotlinStdLibrary.toKotlin(qualifiedName).equals(qualifiedName);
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
        if (imported.contains(qualifiedName)) return true;
        if (file.byQualifiedName(qualifiedName) != null) return !nested;
        if (nested) return false;
        if (packageName.equals(file.packageName)) return true;
        if (KotlinStdLibrary.isDefaultPackage(packageName)) return true;
        return starred.contains(packageName);
    }

    private Candidate kotlinType(KtClass c, @Nullable String importName) {
        Candidate cand = new Candidate(kotlinKind(c), c.name);
        if (!c.typeParameters.isEmpty()) {
            StringBuilder sb = new StringBuilder("<");
            for (int i = 0; i < c.typeParameters.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(c.typeParameters.get(i));
            }
            cand.tail = sb.append('>').toString();
        }
        cand.typeText = c.outer != null ? c.outer.name : c.file.packageName;
        cand.importName = importName;
        cand.importStyle = Candidate.ImportStyle.KOTLIN;
        cand.deprecated = c.deprecated;
        typeOrigins.put(cand, c);
        return cand;
    }

    private static Candidate.Kind kotlinKind(KtClass c) {
        switch (c.kind) {
            case INTERFACE: return Candidate.Kind.INTERFACE;
            case ENUM: return Candidate.Kind.ENUM;
            case ANNOTATION: return Candidate.Kind.ANNOTATION;
            default: return Candidate.Kind.CLASS;
        }
    }

    private Candidate javaType(TypeInfo type, @Nullable String importName) {
        Candidate c = new Candidate(javaKind(type.kind), type.simpleName);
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
        c.importStyle = Candidate.ImportStyle.KOTLIN;
        c.deprecated = type.deprecated;
        typeOrigins.put(c, type);
        return c;
    }

    private static Candidate.Kind javaKind(TypeInfo.Kind kind) {
        switch (kind) {
            case INTERFACE: return Candidate.Kind.INTERFACE;
            case ENUM: return Candidate.Kind.ENUM;
            case RECORD: return Candidate.Kind.RECORD;
            case ANNOTATION: return Candidate.Kind.ANNOTATION;
            default: return Candidate.Kind.CLASS;
        }
    }

    // ── Names being made up ─────────────────────────────────────────────────

    private void names() {
        focused = false;
        Token p = lx.at(scope.prev);
        if (p.is("fun") && overrideTyped(scope.prev - 1)) {
            overrides(true);
            focused = true;
            return;
        }
        if (p.is("class") || p.is("interface") || p.is("object")) {
            typeName();
            return;
        }
        boolean typing = !scope.prefix.isEmpty();
        if (typing && scope.parameterList && scope.constructorParameters) {
            keyword("val", T_KEYWORD - 10);
            keyword("var", T_KEYWORD - 10);
            keyword("private", T_KEYWORD - 20);
        }
        if (typing && scope.parameterList) keyword("vararg", T_KEYWORD - 30);
        List<String> ideas = nameIdeas();
        Set<String> taken = new HashSet<>();
        for (Variable v : scope.variables) taken.add(v.name);
        int rank = 0;
        for (String name : ideas) {
            if (taken.contains(name) || KotlinLexer.HARD_KEYWORDS.contains(name)) continue;
            Candidate c = new Candidate(Candidate.Kind.NAME, name);
            c.tier = T_LOCAL;
            c.bonus = Math.max(0, 30 - rank++);
            offer(c);
        }
    }

    /** {@code class |} at the top of {@code UserRepository.kt}: {@code UserRepository}, unless it is declared. */
    private void typeName() {
        if (fileBaseName == null || scope.innermostBrace() != null) return;
        for (KtClass c : file.classes) {
            if (!c.name.equals(fileBaseName)) continue;
            Token name = lx.at(c.nameIndex);
            if (c.nameIndex >= 0 && name.start == scope.prefixStart) continue;   // the one being written
            return;
        }
        Candidate c = new Candidate(Candidate.Kind.NAME, fileBaseName);
        c.tier = T_LOCAL;
        offer(c);
    }

    @Nullable
    private static String baseName(@Nullable String fileName) {
        if (fileName == null) return null;
        String name = fileName;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        if (name.endsWith(".kts")) return null;              // a script declares no class after its file
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.charAt(0))) return null;
        for (int i = 1; i < name.length(); i++) {
            if (!Character.isJavaIdentifierPart(name.charAt(i))) return null;
        }
        return KotlinLexer.HARD_KEYWORDS.contains(name) ? null : name;
    }

    /**
     * Names for what is being declared, worked out from what is written
     * around the name: the type after it ({@code val |: File}), the value
     * after it ({@code val | = loadUsers()}), the collection a loop runs over
     * ({@code for (| in users)}).
     */
    private List<String> nameIdeas() {
        Set<String> out = new LinkedHashSet<>();
        int after = scope.limit;
        Token at = lx.at(after);
        if (at.start == scope.prefixStart && at.isIdentifier()
                && scope.prefix.length() + scope.suffixLength > 0) {
            after++;
        }
        int size = lx.tokens.size() - 1;
        Token next = lx.at(after);
        if (next.is(":")) {
            int end = KotlinSourceParser.typeEnd(lx, after + 1, size);
            String type = KotlinSourceParser.typeText(lx.tokens, after + 1, end);
            out.addAll(KotlinTemplates.names(type));
            int eq = end;
            if (lx.at(eq).is("=")) out.addAll(fromValue(eq + 1, lx.expressionEnd(eq + 1, size)));
        } else if (next.is("=")) {
            out.addAll(fromValue(after + 1, lx.expressionEnd(after + 1, size)));
        } else if (next.is("in")) {
            Frame inner = scope.innermost();
            int close = inner != null && inner.kind == Frame.Kind.GROUP ? lx.match[inner.open] : -1;
            int end = close > after ? close : lx.expressionEnd(after + 1, size);
            String type = typer.typeOf(after + 1, end, cx);
            String element = typer.elementType(type, cx);
            out.addAll(KotlinTemplates.names(element));
            // for (user in users): the singular of the collection's own name.
            if (end == after + 2 && lx.at(after + 1).isName()) {
                String single = singular(lx.at(after + 1).text);
                if (single != null) out.add(single);
            }
        }
        return new ArrayList<>(out);
    }

    /** Names from a value: its type, and the name of the function that produced it. */
    private List<String> fromValue(int from, int to) {
        List<String> out = new ArrayList<>();
        if (from >= to) return out;
        // The last call of the chain: getUser(), repo.loadUsers().
        int last = to - 1;
        if (lx.at(last).is("}") && lx.match[last] > 0) last = lx.match[last] - 1;
        if (lx.at(last).is(")") && lx.match[last] > 0) {
            Token callee = lx.at(lx.match[last] - 1);
            if (callee.isName() && !Character.isUpperCase(callee.text.charAt(0))) {
                String name = withoutVerb(callee.text);
                if (name != null) out.add(name);
            }
        }
        out.addAll(KotlinTemplates.names(typer.typeOf(from, to, cx)));
        return out;
    }

    private static final String[] VERBS = {"get", "load", "find", "create", "fetch", "read", "make",
            "build", "new", "compute", "obtain", "query", "parse", "to", "as"};

    /** {@code getUserName} → {@code userName}; null when nothing is left once the verb is gone. */
    @Nullable
    private static String withoutVerb(String function) {
        for (String verb : VERBS) {
            if (function.length() > verb.length() && function.startsWith(verb)
                    && Character.isUpperCase(function.charAt(verb.length()))) {
                return NameSuggester.lowerFirst(function.substring(verb.length()));
            }
        }
        return null;
    }

    @Nullable
    private static String singular(String plural) {
        if (plural.length() > 3 && plural.endsWith("ies")) return plural.substring(0, plural.length() - 3) + "y";
        if (plural.length() > 2 && plural.endsWith("es") && (plural.endsWith("ches") || plural.endsWith("shes")
                || plural.endsWith("xes") || plural.endsWith("sses"))) {
            return plural.substring(0, plural.length() - 2);
        }
        if (plural.length() > 1 && plural.endsWith("s") && !plural.endsWith("ss")) {
            return plural.substring(0, plural.length() - 1);
        }
        return null;
    }

    /** Whether {@code override} stands among the modifiers in front of the token at {@code i}. */
    private boolean overrideTyped(int i) {
        for (int k = i; k >= 0; k--) {
            Token tok = lx.at(k);
            if (tok.is("override")) return true;
            if (!tok.isIdentifier() || !KotlinSourceParser.MODIFIERS.contains(tok.text)) return false;
            if (tok.newlineBefore) return false;
        }
        return false;
    }

    // ── Declarations ────────────────────────────────────────────────────────

    private void declarations(boolean topLevel) {
        Set<String> typed = scope.modifiersTyped;
        for (String word : DECLARATIONS) keyword(word, T_KEYWORD);
        for (String word : MODIFIERS) {
            if (typed.contains(word)) continue;
            if (topLevel && TOP_LEVEL_ONLY_NOT.contains(word)) continue;
            keyword(word, T_KEYWORD - 10);
        }
        if (typed.isEmpty()) {
            if (topLevel) {
                for (String word : FILE_HEADER) keyword(word, T_KEYWORD - 20);
            } else {
                for (String word : CLASS_BODY_EXTRAS) keyword(word, T_KEYWORD - 5);
            }
            liveTemplates(topLevel ? KotlinTemplates.Place.TOP_LEVEL : KotlinTemplates.Place.CLASS_BODY);
        }
        if (!topLevel) overrides(false);
    }

    /** What a class may override: {@code override fun toString(): String {...}}. */
    private void overrides(boolean afterFun) {
        KtClass self = enclosing;
        if (self == null) return;
        boolean overrideWritten = scope.modifiersTyped.contains("override") || afterFun;
        Set<String> own = new HashSet<>();
        for (KtCallable m : self.members) own.add(m.name + "/" + m.params.size());
        for (Member m : types.membersOf(self.selfType(), file, self)) {
            if (m.depth == 0 || m.hidden || m.extension || m.depth >= KotlinTypes.SCOPE_DEPTH) continue;
            boolean isAbstract = isAbstract(m);
            if (m.isPrivate || m.isStatic || !(m.overridable || isAbstract)) continue;
            if (m.packagePrivate) continue;
            boolean function = m.isCallable();
            if (afterFun && !function) continue;
            if (!function && m.kind != Member.Kind.PROPERTY) continue;
            if (own.contains(m.name + "/" + m.paramTypes.size())) continue;
            String type = typer.typeOfMember(m);
            String returns = type == null ? "Unit" : KotlinTypes.display(type);

            StringBuilder args = new StringBuilder();
            String params = parameterList(m, args);
            Candidate c = new Candidate(Candidate.Kind.OVERRIDE, m.name);
            c.typeText = returns;
            String lead = overrideWritten ? "" : "override ";
            if (function) {
                c.tail = "(" + params + ")";
                String body;
                if (isAbstract) {
                    body = "TODO(\"Not yet implemented\")$0";
                } else {
                    String call = "super." + m.name + "(" + args + ")";
                    body = (returns.equals("Unit") ? "" : "return ") + Templates.escape(call) + "$0";
                }
                String signature = (afterFun ? "" : lead + "fun ") + m.name + "("
                        + params + ")" + (returns.equals("Unit") ? "" : ": " + returns);
                c.snippet = Templates.escape(signature) + " {\n    " + body + "\n}";
            } else {
                String keyword = m.mutable ? "var " : "val ";
                String value = isAbstract ? "TODO(\"Not yet implemented\")" : "super." + m.name;
                c.snippet = Templates.escape(lead + keyword + m.name + ": " + returns + " = ")
                        + "${1:" + Templates.escape(value) + "}$0";
            }
            c.tier = m.depth >= KotlinTypes.ANY_DEPTH ? T_OVERRIDE - 60 : T_OVERRIDE;
            if (isAbstract) c.bonus += 30;
            // Without "override" typed, they are what is wanted far less often than a keyword.
            if (!overrideWritten) c.tier -= 300;
            offer(c);
        }
    }

    /** The parameters of {@code m} as an override declares them; their names go to {@code args}. */
    static String parameterList(Member m, StringBuilder args) {
        StringBuilder params = new StringBuilder();
        Set<String> used = new HashSet<>();
        for (int i = 0; i < m.paramTypes.size(); i++) {
            if (i > 0) {
                params.append(", ");
                args.append(", ");
            }
            String name = i < m.paramNames.size() ? m.paramNames.get(i) : "";
            if (name.isEmpty()) {
                List<String> ideas = KotlinTemplates.names(m.paramTypes.get(i));
                name = ideas.isEmpty() ? "p" + i : ideas.get(0);
            }
            while (!used.add(name)) name = name + (i + 1);
            params.append(name).append(": ").append(KotlinTypes.display(m.paramTypes.get(i)));
            args.append(name);
        }
        return params.toString();
    }

    // ── Code ────────────────────────────────────────────────────────────────

    private void code() {
        if (scope.operandBefore) {
            infix();
            return;
        }
        expectedType = expectedType();
        constructorCalls = true;
        namedArguments();
        whenBranches();
        locals();
        implicitReceiverMembers(false);
        topLevel(false);
        types(false);

        if (scope.statementStart) {
            for (String word : STATEMENT_KEYWORDS) keyword(word, T_KEYWORD);
            for (String word : RARE_STATEMENT_KEYWORDS) keyword(word, T_KEYWORD - 300);
            liveTemplates(KotlinTemplates.Place.STATEMENT);
        }
        for (String word : EXPRESSION_KEYWORDS) {
            if ((word.equals("this") || word.equals("super")) && enclosing == null && cx.receivers.isEmpty()) {
                continue;
            }
            if (word.equals("super") && enclosing == null) continue;
            keyword(word, T_KEYWORD - 10);
        }
        if (scope.whenBranch) {
            Candidate c = new Candidate(Candidate.Kind.KEYWORD, "else");
            c.insertText = "else -> ";
            c.tier = T_KEYWORD;
            offer(c);
        }
        if (scope.afterIf) keyword("else", T_KEYWORD + 20);
        if (scope.afterTry) {
            keyword("catch", T_KEYWORD + 20);
            keyword("finally", T_KEYWORD + 20);
        }
        words();
    }

    /**
     * The cases {@code when (subject)} has no branch for yet, each with its
     * arrow: the entries of an enum, the subclasses of a sealed type. On an
     * empty line there is also one suggestion that writes all of them.
     */
    private void whenBranches() {
        Frame when = scope.innermost();
        if (when == null || when.kind != Frame.Kind.WHEN) return;
        Token p = lx.at(scope.prev);
        boolean afterIs = p.is("is") && (scope.prev - 1 == when.open || p.newlineBefore || lx.at(scope.prev - 1).is(","));
        if (!scope.whenBranch && !p.is(",") && !afterIs) return;
        KotlinWhenBranches branches = KotlinWhenBranches.of(when.open, cx, types, typer);
        if (branches == null) return;
        String arrow = arrowFollows() ? "" : " -> ";
        int order = 0;
        for (KotlinWhenBranches.Branch b : branches.missing) {
            order++;
            if (afterIs && !b.isClass) continue;
            String lead = afterIs ? "" : b.lead;
            // Found by its own name, or by what is written in front of it: RED, or Color.
            boolean byName = matcher.match(b.name) != null;
            Candidate c = new Candidate(b.isClass ? Candidate.Kind.CLASS : b.qualifier.isEmpty() && b.importName == null
                    && KotlinLexer.HARD_KEYWORDS.contains(b.name) ? Candidate.Kind.KEYWORD : Candidate.Kind.ENUM_CONSTANT,
                    byName ? b.name : lead + b.qualifier + b.name);
            if (byName) c.qualifier = lead + b.qualifier;
            c.tail = b.tail;
            c.insertText = lead + b.qualifier + b.name + b.tail + arrow;
            c.importName = b.importName;
            c.importStyle = Candidate.ImportStyle.KOTLIN;
            c.tier = T_LOCAL + 30;
            c.bonus = Math.max(0, 40 - order);
            offer(c);
        }
        if (!scope.prefix.isEmpty()) return;
        // Enter on this line has to stay a new line: nothing has been asked for yet.
        focused = false;
        allBranches(branches);
    }

    private void allBranches(KotlinWhenBranches branches) {
        if (branches.missing.size() < 2 || branches.hasElse || arrowFollows()) return;
        String importName = null;
        StringBuilder body = new StringBuilder();
        for (KotlinWhenBranches.Branch b : branches.missing) {
            if (b.importName != null) {
                if (importName != null && !importName.equals(b.importName)) return;    // one suggestion, one import
                importName = b.importName;
            }
            if (body.length() > 0) body.append('\n');
            body.append(Templates.escape(b.condition())).append(" -> ${")
                    .append(branches.missing.indexOf(b) + 1).append(":TODO()}");
        }
        Candidate all = new Candidate(Candidate.Kind.TEMPLATE, "all branches");
        all.typeText = String.valueOf(branches.missing.size());
        all.snippet = body.append("$0").toString();
        all.importName = importName;
        all.importStyle = Candidate.ImportStyle.KOTLIN;
        all.tier = T_LOCAL + 100;
        offer(all);
    }

    /** Whether the condition being written has its arrow already. */
    private boolean arrowFollows() {
        int i = scope.limit;
        if (lx.at(i).start == scope.prefixStart && lx.at(i).isIdentifier() && scope.suffixLength + scope.prefix.length() > 0) i++;
        return lx.at(i).is("->") && !lx.at(i).newlineBefore;
    }

    /** After an operand and a space: what can stand between two operands. */
    private void infix() {
        for (String word : INFIX_KEYWORDS) keyword(word, T_KEYWORD);
        if (scope.afterIf) keyword("else", T_KEYWORD + 20);
        if (scope.afterTry) {
            keyword("catch", T_KEYWORD + 20);
            keyword("finally", T_KEYWORD + 20);
        }
        int last = scope.prev;
        int from = KotlinScope.receiverStart(lx, last);
        if (from > last) return;
        String type = typer.typeOf(from, last + 1, cx);
        if (type == null) return;
        for (Member m : types.membersOf(type, file, enclosing)) {
            if (!m.isCallable() || m.paramTypes.size() != 1 || m.decl == null || !m.decl.infix) continue;
            Candidate c = member(m);
            c.call = false;
            c.hasParameters = false;
            c.snippet = null;
            c.insertText = m.name + " ";
            c.tier = T_METHOD;
            offer(c);
        }
    }

    private void locals() {
        for (int i = scope.variables.size() - 1; i >= 0; i--) {
            Variable v = scope.variables.get(i);
            Candidate c = new Candidate(v.parameter ? Candidate.Kind.PARAMETER : Candidate.Kind.LOCAL, v.name);
            String type = typer.typeOfVariableAt(v, scope.limit, cx);
            c.typeText = KotlinTypes.display(type);
            c.tier = T_LOCAL;
            if (type != null) valueTypes.put(c, type);
            offer(c);
        }
        for (KtCallable f : scope.localFunctions) {
            Candidate c = member(types.fromCallable(f));
            c.tier = T_LOCAL;
            offer(c);
        }
    }

    /** The members of {@code this}, of every receiver in scope: a class's own, an extension's, a lambda's. */
    private void implicitReceiverMembers(boolean reference) {
        Set<String> seenReceivers = new HashSet<>();
        int level = 0;
        for (int r = cx.receivers.size() - 1; r >= 0; r--, level++) {
            String receiver = cx.receivers.get(r);
            if (!seenReceivers.add(receiver)) continue;
            List<Member> members = types.membersOf(receiver, file, enclosing);
            Set<String> syntheticGetters = syntheticGetters(members);
            for (Member m : members) {
                if (m.hidden || m.kind == Member.Kind.TYPE || m.depth >= KotlinTypes.SCOPE_DEPTH) continue;
                if (m.isStatic && m.isJava()) continue;
                if (isShadowedGetter(m, syntheticGetters)) continue;
                if (!accessible(m)) continue;
                int tier;
                if (m.depth >= KotlinTypes.ANY_DEPTH) tier = T_OBJECT_MEMBER;
                else if (m.depth == 0) tier = m.isCallable() ? T_METHOD : T_FIELD;
                else tier = T_INHERITED - Math.min(m.depth, 20) * 5;
                tier -= level * 10;
                if (reference) {
                    offerReference(m, tier);
                    continue;
                }
                Candidate c = member(m);
                c.tier = tier;
                offer(c);
            }
            ClassRef ref = types.resolve(receiver, file, enclosing);
            if (ref != null) {
                for (Member m : types.staticMembersOf(ref)) {
                    if (m.hidden || m.kind == Member.Kind.TYPE || !accessible(m)) continue;
                    if (reference) {
                        offerReference(m, T_FIELD - 20);
                        continue;
                    }
                    Candidate c = member(m);
                    c.tier = (m.isCallable() ? T_METHOD : T_FIELD) - 20 - level * 10;
                    offer(c);
                }
            }
        }
    }

    /** Top-level functions and properties: the file's, the project's, the standard library's. */
    private void topLevel(boolean reference) {
        Set<String> local = new HashSet<>();
        for (KtCallable f : file.callables) {
            if (f.receiver != null) continue;
            local.add(f.name);
            offerTopLevel(f, T_TOP_LEVEL + 20, null, reference);
        }
        if (project != null) {
            boolean wide = scope.prefix.length() >= 2;
            for (KtCallable f : project.callables()) {
                if (f.receiver != null || f.isPrivate || types.isBufferCopy(f.file)) continue;
                String pkg = f.file.packageName;
                String qualified = pkg.isEmpty() ? f.name : pkg + "." + f.name;
                boolean visible = pkg.equals(file.packageName) || imported.contains(qualified)
                        || starred.contains(pkg);
                if (visible) {
                    offerTopLevel(f, T_TOP_LEVEL, null, reference);
                } else if (wide) {
                    offerTopLevel(f, T_FUNCTION_ELSEWHERE, qualified, reference);
                }
            }
        }
        for (KotlinLibraryIndex library : types.libraries) {
            for (KtFile declarations : library.files()) {
                for (KtCallable f : declarations.callables) {
                    if (f.receiver != null) continue;
                    CamelHumpMatcher.Match match = matcher.match(f.name);
                    if (match == null) continue;
                    if (types.isVisible(f)) {
                        offerTopLevel(f, T_TOP_LEVEL - 10, null, reference);
                    } else if (scope.prefix.length() >= 2 && match.fromStart) {
                        offerTopLevel(f, T_FUNCTION_ELSEWHERE - 20, f.file.packageName + "." + f.name, reference);
                    }
                }
            }
        }
        for (KtCallable f : KotlinStdLibrary.file().callables) {
            if (f.receiver != null || local.contains(f.name)) continue;
            offerTopLevel(f, T_STDLIB, null, reference);
        }
    }

    private void offerTopLevel(KtCallable f, int tier, @Nullable String importName, boolean reference) {
        Member m = types.fromCallable(f);
        if (reference) {
            offerReference(m, tier);
            return;
        }
        Candidate c = member(m);
        c.tier = tier;
        if (importName != null) {
            c.importName = importName;
            c.importStyle = Candidate.ImportStyle.KOTLIN;
            c.typeText = c.typeText.isEmpty() ? f.file.packageName : c.typeText;
            c.tail = c.tail + " (" + f.file.packageName + ")";
        }
        offer(c);
    }

    /** {@code call(na|}: the parameters of the function being called, as {@code name = }. */
    private void namedArguments() {
        Frame inner = scope.innermost();
        if (inner == null || inner.kind != Frame.Kind.GROUP || !lx.at(inner.open).is("(")) return;
        Token p = lx.at(scope.prev);
        if (!p.is("(") && !p.is(",")) return;
        List<Member> candidates = calleeCandidates(inner.open);
        Set<String> given = argumentNamesGiven(inner.open);
        for (Member m : candidates) {
            if (m.isJava()) continue;                 // Java parameters cannot be named
            for (int i = 0; i < m.paramNames.size() && i < m.paramTypes.size(); i++) {
                offerNamedArgument(m.paramNames.get(i), m.paramTypes.get(i), given);
            }
        }
    }

    /**
     * Every function the parentheses at {@code open} could be the arguments
     * of: a member after a dot, a function by its name, or a class's
     * constructors, with their parameters.
     */
    List<Member> calleeCandidates(int open) {
        List<Member> candidates = new ArrayList<>();
        int callee = open - 1;
        if (lx.at(callee).is(">") && lx.openAngle(callee) > 0) callee = lx.openAngle(callee) - 1;
        Token name = lx.at(callee);
        if (callee < 0) return candidates;
        if ((name.is("this") || name.is("super")) && enclosing != null) {
            // constructor(…) : this(…)
            if (name.is("this")) {
                constructors(new ClassRef(enclosing, null), candidates);
            } else {
                for (String parent : enclosing.superTypes) {
                    ClassRef ref = types.resolve(parent, file, enclosing.outer);
                    if (ref != null) constructors(ref, candidates);
                }
            }
            return candidates;
        }
        if (!name.isName()) return candidates;
        Token before = lx.at(callee - 1);
        if (before.is(".") || before.is("?.")) {
            int from = KotlinScope.receiverStart(lx, callee - 2);
            KotlinTyper.Typed receiver = from <= callee - 2 ? typer.expression(from, callee - 1, cx) : null;
            if (receiver == null) return candidates;
            if (receiver.packageName != null) {
                ClassRef ref = types.findQualified(receiver.packageName + "." + name.text);
                if (ref != null) constructors(ref, candidates);
            } else if (receiver.classRef != null) {
                called(types.staticMembersOf(receiver.classRef), name.text, candidates);
                ClassRef nested = types.nested(receiver.classRef, name.text);
                if (nested != null) constructors(nested, candidates);
            } else {
                called(types.membersOf(receiver.type, file, enclosing), name.text, candidates);
                if (receiver.declared != null) {
                    called(types.membersOf(receiver.declared, file, enclosing), name.text, candidates);
                }
            }
            return candidates;
        }
        KotlinScope.Variable variable = cx.variable(name.text);
        if (variable != null) {
            invoked(typer.typeOfVariable(variable, cx), candidates);
            if (!candidates.isEmpty()) return candidates;
        }
        candidates.addAll(typer.functionsNamed(name.text, cx));
        if (!candidates.isEmpty()) return candidates;
        if (!Character.isUpperCase(name.text.charAt(0))) {
            KotlinTyper.Typed property = typer.named(name.text, cx);
            if (property != null) invoked(property.type, candidates);
            return candidates;
        }
        ClassRef ref = types.resolve(name.text, file, enclosing);
        if (ref != null) constructors(ref, candidates);
        return candidates;
    }

    /** The functions called {@code name}, and what a property of that name holds when it can be called. */
    private void called(List<Member> members, String name, List<Member> out) {
        for (Member m : members) {
            if (!m.name.equals(name) || m.hidden) continue;
            if (m.isCallable()) out.add(m);
            else if (m.kind != Member.Kind.TYPE) invoked(typer.typeOfMember(m), out);
        }
    }

    /** A value of a function type is called with what the type says. */
    private void invoked(@Nullable String type, List<Member> out) {
        KotlinTypes.FunctionType function = KotlinTypes.FunctionType.parse(type);
        if (function == null) return;
        Member invoke = new Member(Member.Kind.FUNCTION, "invoke");
        invoke.type = function.returnType;
        invoke.paramTypes = function.params;
        out.add(invoke);
    }

    private void constructors(ClassRef ref, List<Member> out) {
        if (ref.kotlin != null) {
            KtClass c = ref.kotlin;
            if (c.isInterface() || c.isObject()) return;
            int before = out.size();
            boolean hidden = c.primaryConstructorHidden && enclosing != c;
            boolean secondary = false;
            for (KtCallable m : c.members) {
                if (m.kind != KtCallable.Kind.CONSTRUCTOR) continue;
                secondary = true;
                if (!m.isPrivate || enclosing == c) out.add(constructor(m.params));
            }
            // Without any written constructor there is still the one that takes nothing.
            if (!hidden && (c.hasPrimaryConstructor || !c.primaryParams.isEmpty() || !secondary)) {
                out.add(before, constructor(c.primaryParams));
            }
            return;
        }
        boolean any = false;
        for (TypeInfo.Member m : ref.java.members) {
            if (m.kind != TypeInfo.Member.Kind.CONSTRUCTOR) continue;
            any = true;
            if (m.isPrivate()) continue;
            Member ctor = new Member(Member.Kind.METHOD, ref.java.simpleName);
            ctor.paramTypes = new ArrayList<>();
            for (int i = 0; i < m.paramTypes.size(); i++) {
                String type = m.paramTypes.get(i);
                if (m.varargs && i == m.paramTypes.size() - 1 && type.endsWith("[]")) {
                    type = type.substring(0, type.length() - 2);
                }
                ctor.paramTypes.add(KotlinStdLibrary.toKotlin(type));
            }
            ctor.paramNames = m.paramNames;
            ctor.vararg = m.varargs;
            ctor.javaOwner = ref.java;
            out.add(ctor);
        }
        if (!any && ref.java.kind == TypeInfo.Kind.CLASS) out.add(constructor(Collections.<Param>emptyList()));
    }

    private static Member constructor(List<Param> params) {
        Member ctor = new Member(Member.Kind.FUNCTION, "<init>");
        ctor.paramNames = new ArrayList<>();
        ctor.paramTypes = new ArrayList<>();
        ctor.paramDefaults = new ArrayList<>();
        for (Param p : params) {
            ctor.paramNames.add(p.name);
            ctor.paramTypes.add(p.type == null ? "" : p.type);
            ctor.paramDefaults.add(p.hasDefault);
            if (p.vararg) {
                ctor.vararg = true;
                ctor.varargAt = ctor.paramNames.size() - 1;
            }
        }
        return ctor;
    }

    private Set<String> argumentNamesGiven(int open) {
        Set<String> out = new HashSet<>();
        for (int i = open + 1; i < scope.limit; i++) {
            if (lx.match[i] > i) {
                i = lx.match[i];
                continue;
            }
            if (lx.at(i).isName() && lx.at(i + 1).is("=") && (lx.at(i - 1).is("(") || lx.at(i - 1).is(","))) {
                out.add(lx.at(i).text);
            }
        }
        return out;
    }

    private void offerNamedArgument(String name, @Nullable String type, Set<String> given) {
        if (name.isEmpty() || given.contains(name)) return;
        Candidate c = new Candidate(Candidate.Kind.NAME, name);
        c.tail = " =";
        c.insertText = name + " = ";
        c.typeText = KotlinTypes.display(type);
        c.tier = T_FIELD;
        // The key must not collide with a variable of the same name, which is a different suggestion.
        Candidate existing = found.get("A:" + name);
        if (existing != null) return;
        CamelHumpMatcher.Match match = matcher.match(name);
        if (match == null) return;
        c.match = match;
        found.put("A:" + name, c);
    }

    /** Words of the file that nothing else offered: names of things the indexes cannot see. */
    private void words() {
        if (scope.prefix.isEmpty()) return;
        Set<String> names = new HashSet<>();
        for (Candidate c : found.values()) names.add(c.name);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < lx.tokens.size(); i++) {
            Token tok = lx.tokens.get(i);
            if (!tok.isName() || tok.start == scope.prefixStart) continue;
            String word = tok.text;
            if (word.length() < 2 || word.equals(scope.prefix) || names.contains(word)
                    || withheld.contains(word) || !seen.add(word)) {
                continue;
            }
            if (KotlinSourceParser.MODIFIERS.contains(word)) continue;
            Candidate c = new Candidate(Candidate.Kind.WORD, word);
            c.tier = T_WORD;
            offer(c);
        }
    }

    // ── Keywords and templates ──────────────────────────────────────────────

    private void keyword(String word, int tier) {
        Candidate c = new Candidate(Candidate.Kind.KEYWORD, word);
        c.tier = tier;
        switch (word) {
            case "if": case "for": case "while": case "catch":
                c.insertText = word + " ()";
                c.caretBack = 1;
                break;
            case "when":
                c.snippet = "when ($1) {\n    $0\n}";
                break;
            case "init":
                c.snippet = "init {\n    $0\n}";
                break;
            case "companion":
                c.insertText = "companion object ";
                break;
            case "true": case "false": case "null": case "this": case "super": case "break":
            case "continue": case "*":
                break;
            default:
                c.insertText = word + " ";
                break;
        }
        offer(c);
    }

    private void liveTemplates(KotlinTemplates.Place place) {
        String typed = scope.prefix;
        for (KotlinTemplates.Live live : KotlinTemplates.LIVE) {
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

    // ── Members ─────────────────────────────────────────────────────────────

    private Candidate member(Member m) {
        Candidate c;
        String type = typer.typeOfMember(m);
        switch (m.kind) {
            case FUNCTION:
            case METHOD: {
                boolean free = m.owner == null && m.javaOwner == null && !m.extension;
                c = new Candidate(free ? Candidate.Kind.FUNCTION : Candidate.Kind.METHOD, m.name);
                c.tail = parameters(m);
                c.call = true;
                c.hasParameters = !m.paramTypes.isEmpty();
                if (trailingLambdaOnly(m)) {
                    c.snippet = Templates.escape(m.name) + " { $0 }";
                }
                break;
            }
            case ENUM_ENTRY:
                c = new Candidate(Candidate.Kind.ENUM_CONSTANT, m.name);
                break;
            case FIELD:
                c = new Candidate(Candidate.Kind.FIELD, m.name);
                break;
            case TYPE:
                c = new Candidate(Candidate.Kind.CLASS, m.name);
                if (m.nested != null) {
                    if (m.nested.kotlin != null) c.kind = kotlinKind(m.nested.kotlin);
                    else if (m.nested.java != null) c.kind = javaKind(m.nested.java.kind);
                }
                break;
            default:
                c = new Candidate(Candidate.Kind.PROPERTY, m.name);
                break;
        }
        if (m.kind != Member.Kind.TYPE) {
            c.typeText = KotlinTypes.display(type);
            if (type != null && !type.isEmpty()) valueTypes.put(c, type);
        }
        c.isStatic = m.isStatic;
        c.deprecated = m.deprecated;
        c.depth = m.depth;
        if (m.importName != null && !KotlinStdLibrary.isDefaultPackage(Types.packageOf(m.importName))) {
            c.importName = m.importName;
            c.importStyle = Candidate.ImportStyle.KOTLIN;
        }
        return c;
    }

    /** Abstract, or a member of an interface that has no body. */
    static boolean isAbstract(Member m) {
        if (m.isAbstract) return true;
        KtCallable d = m.decl;
        return d != null && m.owner != null && m.owner.isInterface()
                && d.bodyOpen < 0 && d.initText == null && !d.expressionBody && !d.delegated;
    }

    /** Whether the function takes nothing but a lambda, written after it: {@code forEach { }}. */
    private static boolean trailingLambdaOnly(Member m) {
        int n = m.paramTypes.size();
        if (n == 0 || m.isJava()) return false;
        if (!KotlinTypes.isFunctionType(m.paramTypes.get(n - 1))) return false;
        for (int i = 0; i < n - 1; i++) {
            if (i >= m.paramDefaults.size() || !m.paramDefaults.get(i)) return false;
        }
        return true;
    }

    private static String parameters(Member m) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < m.paramTypes.size(); i++) {
            if (i > 0) sb.append(", ");
            boolean last = i == m.paramTypes.size() - 1;
            if (m.vararg && last) sb.append("vararg ");
            String name = i < m.paramNames.size() ? m.paramNames.get(i) : "";
            String type = KotlinTypes.display(m.paramTypes.get(i));
            if (!name.isEmpty()) sb.append(name).append(": ");
            sb.append(type);
            if (i < m.paramDefaults.size() && m.paramDefaults.get(i)) sb.append(" = …");
        }
        return sb.append(')').toString();
    }

    /** Whether code at the caret may use the member; remembers the ones it may not. */
    private boolean accessible(Member m) {
        if (accessible0(m)) return true;
        withheld.add(m.name);
        return false;
    }

    private boolean accessible0(Member m) {
        if (m.isPrivate) {
            if (m.isJava()) return false;
            if (m.owner != null) return sameTopLevel(m.owner);
            return m.decl == null || m.decl.file == file;
        }
        if (m.packagePrivate) return m.javaOwner != null && m.javaOwner.packageName.equals(file.packageName);
        if (m.isProtected) return enclosing != null;
        return true;
    }

    /** Private reaches as far as the outermost class around the declaration. */
    private boolean sameTopLevel(KtClass owner) {
        if (enclosing == null) return false;
        KtClass a = owner;
        while (a.outer != null) a = a.outer;
        KtClass b = enclosing;
        while (b.outer != null) b = b.outer;
        return a == b || a.qualifiedName.equals(b.qualifiedName) && a.file == b.file;
    }

    // ── The expected type ───────────────────────────────────────────────────

    /**
     * The type the expression at the caret should have: the declared type of
     * what it initializes or is assigned to, the parameter it is an argument
     * for, what the function it returns from returns. Null when none of those
     * applies or the type cannot be told.
     */
    @Nullable
    private String expectedType() {
        try {
            String type = expectedType0();
            if (type == null || type.isEmpty()) return null;
            String bare = KotlinTypes.stripNullable(type);
            if (bare.equals("Any") || bare.equals("Unit") || bare.equals("Nothing") || bare.length() <= 1) {
                return null;                          // everything fits, or nothing: no use ranking by it
            }
            return type;
        } catch (RuntimeException unknown) {
            return null;
        }
    }

    @Nullable
    String expectedType0() {
        return expectedAt(scope.prev, scope.frames.size() - 1, 0);
    }

    /**
     * The type wanted right after the token at {@code prev}, with
     * {@code depth} the index of the innermost frame that is around it.
     */
    @Nullable
    private String expectedAt(int prev, int depth, int nesting) {
        if (prev < 0 || nesting > 4) return null;
        Token p = lx.at(prev);
        Frame inner = depth >= 0 && depth < scope.frames.size() ? scope.frames.get(depth) : null;
        if (p.is("return")) {
            KtCallable f = scope.enclosingFunction;
            return f == null ? null : f.type;
        }
        if (p.is("&&") || p.is("||") || p.is("!")) return "Boolean";
        if (p.is("?:")) {
            // a ?: |: what a is when it is there. The declared type around it, if any, says more.
            String outer = expectedAround(prev, depth, nesting);
            if (outer != null) return outer;
            int from = KotlinScope.receiverStart(lx, prev - 1);
            String left = from < prev ? typer.typeOf(from, prev, cx) : null;
            return left == null ? null : KotlinTypes.stripNullable(left);
        }
        if (inner != null && inner.kind == Frame.Kind.WHEN && p.is("->")) {
            // val x: T = when (...) { a -> |: what the when as a whole has to be.
            int open = inner.open;
            int head = lx.at(open - 1).is(")") && lx.match[open - 1] > 0 ? lx.match[open - 1] - 1 : open - 1;
            if (!lx.at(head).is("when")) return null;
            return expectedAt(head - 1, depth - 1, nesting + 1);
        }
        boolean lambdaStart = inner != null && inner.kind == Frame.Kind.LAMBDA
                && (p.is("{") && prev == inner.open || p.is("->") && lambdaArrow(inner.open) == prev);
        if (inner != null && inner.kind == Frame.Kind.LAMBDA
                && (lambdaStart || nesting == 0 && startsStatement(inner, prev)) && nothingAfter(inner, prev)) {
            // val f: () -> String = { | }: what the function type returns.
            String function = expectedAt(inner.open - 1, depth - 1, nesting + 1);
            KotlinTypes.FunctionType parsed = KotlinTypes.FunctionType.parse(function);
            if (parsed != null) return parsed.returnType;
            // users.filter { | }, run { | }: what the parameter it is passed for gives back.
            KotlinTyper.LambdaInfo info = typer.lambdaInfo(inner.open, cx);
            return info == null ? null : info.result;
        }
        boolean inCall = inner != null && inner.kind == Frame.Kind.GROUP && lx.at(inner.open).is("(");
        if (inCall && (p.is("(") || p.is(","))) {
            Token head = lx.at(inner.open - 1);
            if (p.is("(") && (head.is("if") || head.is("while"))) return "Boolean";
            return argumentType(inner.open, argumentIndex(inner.open), null);
        }
        if (p.is("=")) {
            Token left = lx.at(prev - 1);
            if (inCall && left.isName() && (lx.at(prev - 2).is("(") || lx.at(prev - 2).is(","))
                    && inner.open < prev - 1) {
                return argumentType(inner.open, -1, left.text);           // a named argument
            }
            // val name: Type = |, fun f(): Type = |
            for (int k = prev - 1; k >= 0; k--) {
                Token tok = lx.at(k);
                if (tok.is("val") || tok.is("var")) {
                    if (lx.at(k + 2).is(":")) {
                        return KotlinSourceParser.typeText(lx.tokens, k + 3, prev);
                    }
                    return null;
                }
                if (tok.is("fun")) {
                    KtCallable f = scope.expressionFunction;
                    return f == null ? null : f.type;
                }
                if ((tok.is(")") || tok.is("]")) && lx.match[k] >= 0 && lx.match[k] < k) {
                    k = lx.match[k];                   // a function type or the parameters: (A) -> R
                    continue;
                }
                if (tok.newlineBefore || tok.is("{") || tok.is(";") || tok.is("(") || tok.is("}")) break;
            }
            // name = |, this.name = |, a.b.c = |
            int from = KotlinScope.receiverStart(lx, prev - 1);
            if (from < prev) return typer.typeOf(from, prev, cx);
        }
        return null;
    }

    /** For an elvis: the expected type of the whole {@code a ?: b}, read before {@code a}. */
    @Nullable
    private String expectedAround(int elvis, int depth, int nesting) {
        int from = KotlinScope.receiverStart(lx, elvis - 1);
        if (from >= elvis || from < 1) return null;
        Token before = lx.at(from - 1);
        if (!before.is("=") && !before.is("return") && !before.is("(") && !before.is(",")) return null;
        return expectedAt(from - 1, depth, nesting + 1);
    }

    /**
     * Whether the caret, past {@code prev} in {@code lambda}, begins a
     * statement: after a {@code ;} or on a line of its own. With nothing
     * after it, that statement is what the lambda gives back.
     */
    private boolean startsStatement(Frame lambda, int prev) {
        if (prev <= lambda.open || scope.frames.isEmpty() || scope.innermost() != lambda) return false;
        Token p = lx.at(prev);
        boolean newLine = false;
        for (int i = p.end; i < scope.prefixStart && i < source.length(); i++) {
            if (source.charAt(i) == '\n') {
                newLine = true;
                break;
            }
        }
        return p.is(";") || newLine && !KotlinLexer.continuesLine(p);
    }

    /** Whether no other statement follows the one the caret is in before {@code lambda} closes. */
    private boolean nothingAfter(Frame lambda, int prev) {
        int close = lx.match[lambda.open];
        int end = close > lambda.open ? close : lx.tokens.size() - 1;
        int k = prev + 1;
        if (k < end && lx.at(k).start == scope.prefixStart && lx.at(k).isIdentifier()) k++;
        for (; k < end; k++) {
            Token tok = lx.at(k);
            if (tok.is(";")) return false;
            if (tok.newlineBefore && !continuesStatement(tok)) return false;
            if (lx.match[k] > k) k = lx.match[k];
        }
        return true;
    }

    /** A token that, at the start of a line, goes on with the statement above it. */
    private static boolean continuesStatement(Token tok) {
        return tok.is(".") || tok.is("?.") || tok.is("?:") || tok.is("&&") || tok.is("||")
                || tok.is("else") || tok.is("catch") || tok.is("finally") || tok.is("as") || tok.is("as?");
    }

    /** The arrow after a lambda's parameters, {@code { a, b -> }}, or -1. */
    private int lambdaArrow(int open) {
        for (int i = open + 1; i < scope.limit && i < open + 40; i++) {
            Token tok = lx.at(i);
            if (tok.is("->")) return i;
            if (!tok.isName() && !tok.is(",") && !tok.is(":") && !tok.is("<") && !tok.is(">")
                    && !tok.is("(") && !tok.is(")") && !tok.is(".") && !tok.is("?")) {
                return -1;
            }
        }
        return -1;
    }

    /** Which argument the caret is in: the commas before it at the level of the parentheses. */
    private int argumentIndex(int open) {
        int index = 0;
        for (int i = open + 1; i < scope.limit; i++) {
            if (lx.match[i] > i && lx.match[i] < scope.limit) {
                i = lx.match[i];
                continue;
            }
            if (lx.at(i).is(",")) index++;
        }
        return index;
    }

    @Nullable
    private String argumentType(int open, int index, @Nullable String name) {
        for (Member m : calleeCandidates(open)) {
            List<String> params = m.paramTypes;
            if (params.isEmpty()) continue;
            if (name != null) {
                int at = m.paramNames.indexOf(name);
                if (at >= 0 && at < params.size()) return params.get(at);
                continue;
            }
            if (index < params.size()) {
                if (m.vararg && index == params.size() - 1) return params.get(index);
                return params.get(index);
            }
            if (m.vararg) return params.get(params.size() - 1);
        }
        return null;
    }

    /**
     * How well a value of {@code type} fits where {@link #expectedType} is
     * wanted, 0 not at all. The value is seen as the wanted class first —
     * {@code HashMap<String, Int>} as {@code Map<String, Int>} — and then
     * its type arguments are compared, each as the wanted class declares it:
     * equal where it is invariant, a subtype where it is {@code out}, a
     * supertype where it is {@code in}. In order: the same type; the same
     * class with arguments that conform; the same class with arguments that
     * cannot be told; then a subtype in the same three steps. Arguments that
     * disagree — {@code List<Int>} for {@code List<String>} — do not fit.
     */
    private int fit(@Nullable String type) {
        if (expectedType == null || type == null || type.isEmpty()) return 0;
        String want = normalized(expectedType);
        String have = normalized(type);
        if (have.isEmpty() || have.equals("Nothing") || have.equals("Unit")) return 0;
        KotlinTypes.FunctionType wantedFunction = KotlinTypes.FunctionType.parse(expectedType);
        if (wantedFunction != null) {
            KotlinTypes.FunctionType function = KotlinTypes.FunctionType.parse(type);
            int arguments = function == null ? ARGS_DIFFER : functionFit(function, wantedFunction, 0);
            if (arguments == ARGS_DIFFER) return 0;
            return arguments == ARGS_SAME ? 120 : arguments == ARGS_CONFORM ? 105 : 90;
        }
        boolean same = have.equals(want);
        String view = same ? KotlinTypes.stripNullable(type.trim()) : asSupertype(type, want);
        if (view == null) return 0;
        int arguments = argumentsFit(view, expectedType, 0);
        if (arguments == ARGS_DIFFER) return 0;
        if (same) return arguments == ARGS_SAME ? 120 : arguments == ARGS_CONFORM ? 105 : 90;
        return arguments == ARGS_SAME ? 80 : arguments == ARGS_CONFORM ? 70 : 60;
    }

    /** A type reduced to what is compared: Kotlin's simple name, no arguments, no {@code ?}. */
    private static String normalized(String type) {
        String t = KotlinTypes.stripNullable(type);
        return Types.simpleName(Types.erasure(KotlinStdLibrary.toKotlin(Types.erasure(t))));
    }

    private static final int ARGS_DIFFER = 0;
    private static final int ARGS_UNKNOWN = 1;
    private static final int ARGS_CONFORM = 2;
    private static final int ARGS_SAME = 3;

    /**
     * Whether the type arguments of {@code have} and {@code want}, both of
     * one class, agree position by position; a star, a type parameter or a
     * missing list is taken to agree with anything.
     */
    private int argumentsFit(String have, String want, int nesting) {
        String wanted = KotlinTypes.stripNullable(want.trim());
        List<String> a = Types.typeArguments(KotlinTypes.stripNullable(have.trim()));
        List<String> b = Types.typeArguments(wanted);
        if (a.isEmpty() && b.isEmpty()) return ARGS_SAME;
        if (a.size() != b.size() || nesting > 4) return ARGS_UNKNOWN;
        List<String> variance = varianceOf(wanted);
        int result = ARGS_SAME;
        for (int i = 0; i < a.size(); i++) {
            String rawY = b.get(i).trim();
            String declared = i < variance.size() ? variance.get(i) : "";
            // Variance written where the type is used wins: MutableList<out Number>.
            String v = rawY.startsWith("out ") ? "out" : rawY.startsWith("in ") ? "in" : declared;
            int one = argumentFit(withoutVariance(a.get(i)), withoutVariance(rawY), v, nesting);
            if (one == ARGS_DIFFER) return ARGS_DIFFER;
            result = Math.min(result, one);
        }
        return result;
    }

    /** One type argument {@code x} where {@code y} is wanted, at a position of variance {@code v}. */
    private int argumentFit(String x, String y, String v, int nesting) {
        if (isOpenArgument(x) || isOpenArgument(y)) return ARGS_UNKNOWN;
        KotlinTypes.FunctionType fy = KotlinTypes.FunctionType.parse(y);
        KotlinTypes.FunctionType fx = KotlinTypes.FunctionType.parse(x);
        if (fx != null || fy != null) {
            if (fx == null || fy == null) return ARGS_DIFFER;
            int inner = functionFit(fx, fy, nesting + 1);
            // A function argument at an invariant position has to be the same function type.
            return inner == ARGS_CONFORM && v.isEmpty() ? ARGS_DIFFER : inner;
        }
        String nx = normalized(x);
        String ny = normalized(y);
        if (nx.equals(ny)) return argumentsFit(x, y, nesting + 1);
        boolean conforms;
        if (v.equals("out")) {
            conforms = ny.equals("Any") || isSubtype(x, ny);
        } else if (v.equals("in")) {
            conforms = nx.equals("Any") || isSubtype(y, nx);
        } else {
            conforms = false;
        }
        return conforms ? ARGS_CONFORM : ARGS_DIFFER;
    }

    /**
     * A function type where another is wanted: {@code (P) -> R} is
     * {@code in P, out R}, so a function that takes more general parameters
     * or gives back a more specific result conforms. A receiver is one more
     * parameter.
     */
    private int functionFit(KotlinTypes.FunctionType have, KotlinTypes.FunctionType want, int nesting) {
        if (nesting > 4) return ARGS_UNKNOWN;
        if (have.params.size() != want.params.size() || (have.receiver == null) != (want.receiver == null)) {
            return ARGS_DIFFER;
        }
        int result = ARGS_SAME;
        if (have.receiver != null) {
            int one = argumentFit(have.receiver.trim(), want.receiver.trim(), "in", nesting);
            if (one == ARGS_DIFFER) return ARGS_DIFFER;
            result = Math.min(result, one);
        }
        for (int i = 0; i < have.params.size(); i++) {
            int one = argumentFit(have.params.get(i).trim(), want.params.get(i).trim(), "in", nesting);
            if (one == ARGS_DIFFER) return ARGS_DIFFER;
            result = Math.min(result, one);
        }
        String r = have.returnType.trim();
        String wr = want.returnType.trim();
        if (!normalized(wr).equals("Unit")) {               // any result may be thrown away
            int one = argumentFit(r, wr, "out", nesting);
            if (one == ARGS_DIFFER) return ARGS_DIFFER;
            result = Math.min(result, one);
        }
        return result;
    }

    /**
     * How the class of {@code type} declares its type parameters: a Kotlin
     * class, the standard library's included, says it in its header
     * ({@code List<out E>}); a Java class is invariant.
     */
    private List<String> varianceOf(String type) {
        ClassRef ref = types.resolve(Types.erasure(type), file, enclosing);
        if (ref != null && ref.kotlin != null) return ref.kotlin.typeParameterVariance;
        return Collections.emptyList();
    }

    private static String withoutVariance(String argument) {
        String t = argument.trim();
        if (t.startsWith("out ")) return t.substring(4).trim();
        if (t.startsWith("in ")) return t.substring(3).trim();
        return t;
    }

    /** A star, nothing, or what reads as a type parameter ({@code T}, {@code E2}): agrees with anything. */
    private boolean isOpenArgument(String argument) {
        String t = KotlinTypes.stripNullable(argument);
        if (t.isEmpty() || t.equals("*") || t.equals("?")) return true;
        if (t.length() <= 2 && Character.isUpperCase(t.charAt(0))
                && (t.length() == 1 || Character.isDigit(t.charAt(1)))) {
            return true;
        }
        return types.resolve(Types.erasure(t), file, enclosing) == null;   // nothing known by that name
    }

    // ── The value as one of its supertypes ──────────────────────────────────

    /** Whether a value of {@code type} is one of {@code wanted} (a normalized name), going up its supertypes. */
    private boolean isSubtype(String type, String wanted) {
        String key = type + "|" + wanted;
        Boolean known = subtypes.get(key);
        if (known != null) return known;
        subtypes.put(key, Boolean.FALSE);                 // a cycle reads as no
        boolean result = asSupertype(type, wanted) != null;
        subtypes.put(key, result);
        return result;
    }

    /**
     * {@code type} seen as its supertype {@code wanted} (a normalized name),
     * with the type arguments carried up the way: {@code HashMap<String, Int>}
     * as {@code Map} is {@code Map<String, Int>}, a {@code class Box : List<String>}
     * as {@code List} is {@code List<String>}. Null when it is no such subtype.
     */
    @Nullable
    private String asSupertype(String type, String wanted) {
        String key = type + "|" + wanted;
        if (supertypeViews.containsKey(key)) return supertypeViews.get(key);
        supertypeViews.put(key, null);
        String result = null;
        try {
            result = asSupertype0(type, wanted);
        } catch (RuntimeException unknown) {
            result = null;
        }
        supertypeViews.put(key, result);
        return result;
    }

    private final Map<String, String> supertypeViews = new HashMap<>();

    @Nullable
    private String asSupertype0(String type, String wanted) {
        List<Object[]> queue = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        queue.add(new Object[] {KotlinTypes.stripNullable(type.trim()), file, enclosing});
        for (int i = 0; i < queue.size() && i < 64; i++) {
            Object[] item = queue.get(i);
            String current = (String) item[0];
            ClassRef ref = types.resolve(Types.erasure(current), (KtFile) item[1], (KtClass) item[2]);
            if (ref == null || !visited.add(ref.qualifiedName())) continue;
            List<String> args = Types.typeArguments(current);
            if (normalized(ref.qualifiedName()).equals(wanted) || ref.simpleName().equals(wanted)) {
                return args.isEmpty() ? wanted : wanted + "<" + join(args) + ">";
            }
            String kotlinName = ref.java != null ? KotlinStdLibrary.toKotlin(ref.java.qualifiedName) : null;
            if (kotlinName != null && !kotlinName.equals(ref.java.qualifiedName)) {
                // java.util.List<E> is Kotlin's MutableList<E>, which goes on up to List<E>.
                String mapped = args.isEmpty() ? kotlinName : kotlinName + "<" + join(args) + ">";
                queue.add(new Object[] {mapped, KotlinStdLibrary.file(), null});
                continue;
            }
            if (ref.kotlin != null) {
                Map<String, String> bindings = bind(ref.kotlin.typeParameters, args);
                for (String superType : ref.kotlin.superTypes) {
                    queue.add(new Object[] {KotlinTypes.substitute(superType, bindings),
                            ref.kotlin.file, ref.kotlin.outer});
                }
                continue;
            }
            TypeInfo info = ref.java;
            Map<String, String> bindings = bind(info.typeParameters, args);
            TypeEnvironment.Scope javaScope = TypeEnvironment.Scope.of(info);
            List<String> parents = new ArrayList<>(info.interfaces);
            if (info.superType != null) parents.add(info.superType);
            for (String parent : parents) {
                TypeInfo resolved = env.resolveSupertype(info, Types.erasure(parent), javaScope);
                if (resolved == null) continue;
                List<String> parentArgs = Types.typeArguments(KotlinTypes.substitute(parent, bindings));
                String java = parentArgs.isEmpty() ? resolved.qualifiedName
                        : resolved.qualifiedName + "<" + join(parentArgs) + ">";
                // java.util.List is MutableList to Kotlin, which goes on up Kotlin's own types.
                queue.add(new Object[] {KotlinStdLibrary.toKotlin(java), KotlinStdLibrary.file(), null});
            }
        }
        return null;
    }

    private static Map<String, String> bind(List<String> parameters, List<String> arguments) {
        Map<String, String> out = new HashMap<>();
        if (parameters.size() != arguments.size()) return out;    // raw: the parameters stay, and stay open
        for (int i = 0; i < parameters.size(); i++) out.put(parameters.get(i), arguments.get(i).trim());
        return out;
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(part.trim());
        }
        return sb.toString();
    }

    // ── Constructor calls ───────────────────────────────────────────────────

    /**
     * Turns a type named in an expression into a call of its constructor:
     * {@code StringBuilder()}, with the caret between the parentheses when
     * every constructor wants arguments or some do. Left bare when nothing can
     * be constructed — an interface, an object, a class whose constructors
     * are out of reach like {@code Math}'s — or when a companion object makes
     * {@code Name.} the likelier next step.
     */
    private void constructorCall(Candidate c, @Nullable Object origin) {
        if (origin instanceof String) {
            ClassRef ref = types.findQualified((String) origin);
            origin = ref == null ? null : ref.kotlin != null ? ref.kotlin : ref.java;
        }
        Boolean takesArguments = null;
        if (origin instanceof KtClass) {
            takesArguments = kotlinConstructor((KtClass) origin);
        } else if (origin instanceof TypeInfo) {
            takesArguments = javaConstructor((TypeInfo) origin);
        }
        if (takesArguments == null) return;
        c.call = true;
        c.hasParameters = takesArguments;
        valueTypes.put(c, origin instanceof KtClass ? ((KtClass) origin).qualifiedName
                : ((TypeInfo) origin).qualifiedName);
    }

    /** Whether the constructor takes arguments; null when the class cannot be constructed here. */
    @Nullable
    private Boolean kotlinConstructor(KtClass k) {
        if (!k.isInstantiable() || k.companionObject != null || k.inner) return null;
        boolean builtin = k.file == KotlinStdLibrary.file();
        if (builtin && !k.hasPrimaryConstructor) return null;   // String, Int: literals, not constructors
        boolean inside = sameTopLevel(k);
        boolean primary = k.hasPrimaryConstructor && (inside || !k.primaryConstructorHidden);
        boolean secondary = false;
        boolean arguments = primary && !k.primaryParams.isEmpty();
        boolean noArguments = primary && k.primaryParams.isEmpty();
        for (KtCallable m : k.members) {
            if (m.kind != KtCallable.Kind.CONSTRUCTOR) continue;
            secondary = true;
            if (m.isPrivate && !inside) continue;
            if (m.params.isEmpty()) noArguments = true;
            else arguments = true;
        }
        // No constructor written at all: the default one, which takes nothing.
        if (!k.hasPrimaryConstructor && !secondary) return Boolean.FALSE;
        if (!arguments && !noArguments) return null;          // all of them private
        return arguments;
    }

    @Nullable
    private Boolean javaConstructor(TypeInfo t) {
        if (t.isAbstract() || t.kind == TypeInfo.Kind.ENUM || t.kind == TypeInfo.Kind.ANNOTATION) return null;
        if (t.outerName != null && !java.lang.reflect.Modifier.isStatic(t.modifiers)) return null;
        boolean any = false;
        boolean arguments = false;
        boolean listed = false;
        for (TypeInfo.Member m : t.members) {
            if (m.kind != TypeInfo.Member.Kind.CONSTRUCTOR) continue;
            listed = true;
            boolean reachable = m.isPublic()
                    || !m.isPrivate() && !m.isProtected() && t.packageName.equals(file.packageName);
            if (!reachable) continue;
            any = true;
            if (!m.paramTypes.isEmpty()) arguments = true;
        }
        if (!listed) {
            // Source declares no constructor: the default one. A class read from a jar or the VM
            // lists every constructor it can be made with, so none means none that can be called.
            return t.imports != null ? Boolean.FALSE : null;
        }
        return any ? arguments : null;
    }

    // ── Ranking ─────────────────────────────────────────────────────────────

    private List<Candidate> rank() {
        List<Candidate> all = new ArrayList<>(found.values());
        final String typed = scope.prefix;
        if (constructorCalls) {
            for (Candidate c : all) {
                Object origin = typeOrigins.get(c);
                if (origin != null && c.isType() && c.kind != Candidate.Kind.TYPEDEF) constructorCall(c, origin);
            }
        }
        for (Candidate c : all) {
            // Letter case typed exactly is a stronger signal than case ignored.
            if (!typed.isEmpty() && c.name.startsWith(typed)) c.bonus += 40;
            if (c.deprecated) c.bonus -= 30;
            c.bonus += UsageStats.boostOf(LANGUAGE, c);
            if (expectedType != null) c.bonus += expectedBonus(c);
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

    private int expectedBonus(Candidate c) {
        if (c.kind == Candidate.Kind.KEYWORD) {
            boolean bool = normalized(expectedType).equals("Boolean");
            if (bool && (c.name.equals("true") || c.name.equals("false"))) return 120;
            if (c.name.equals("null") && expectedType.trim().endsWith("?")) return 60;
            return 0;
        }
        if (c.isType() && !c.call) return 0;           // a bare class name is no value
        return fit(valueTypes.get(c));
    }

    /** 3: the name is exactly what was typed; 2: it starts with it; 0: it only contains it. */
    private int bucket(Candidate c) {
        if (scope.prefix.isEmpty() || c.match == null) return 2;
        if (matcher.isExact(c.name) && c.qualifier.isEmpty()) return 3;
        return c.match.fromStart ? 2 : 0;
    }

    /** Reads what was too costly to read for every jar class that merely matched. */
    private boolean finish(Candidate c) {
        if (!finishJar(c)) return false;
        // A jar class is only read once it has made the list; the others were seen to before ranking.
        Object[] jar = jarOrigins.get(c);
        if (constructorCalls && jar != null && c.isType()) {
            constructorCall(c, ((JarIndex.Entry) jar[1]).qualifiedName);
        }
        return true;
    }

    private boolean finishJar(Candidate c) {
        Object[] origin = jarOrigins.get(c);
        if (origin == null) return true;
        JarIndex jar = (JarIndex) origin[0];
        JarIndex.Entry entry = (JarIndex.Entry) origin[1];
        int access = jar.access(entry);
        if (!ClassFileReader.isPublicAccess(access) && !entry.packageName.equals(file.packageName)) {
            return false;
        }
        Candidate.Kind kind = javaKind(ClassFileReader.kindOfAccess(access));
        if (scope.place == Place.ANNOTATION && kind != Candidate.Kind.ANNOTATION) return false;
        c.kind = kind;
        return true;
    }
}
