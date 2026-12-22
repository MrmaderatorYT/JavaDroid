package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinSourceParser.Import;
import com.ccs.javadroid.completion.KotlinSourceParser.KtCallable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;
import com.ccs.javadroid.completion.KotlinSourceParser.KtFile;
import com.ccs.javadroid.completion.KotlinSourceParser.Param;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where a Kotlin type name leads, and what the type has.
 *
 * <p>A name in Kotlin code may be a class of the buffer, of another Kotlin
 * file, one of Kotlin's built-in types, or a Java class from the project, a
 * jar or the running VM — and code mixes them freely: a Kotlin class extends a
 * Java one, a Java getter returns a {@code List} that Kotlin then calls
 * {@code map} on. This class hides the difference. Whatever a name resolves
 * to, its members come back as one list of {@link Member}s with Kotlin types,
 * the receiver's type arguments already applied.</p>
 *
 * <p>Types are kept as text, as in {@link Types}; nullability is a trailing
 * {@code ?} that is dropped when members are looked up.</p>
 */
final class KotlinTypes {

    /** Members every object has sort after a type's own. */
    static final int ANY_DEPTH = MemberCollector.OBJECT_DEPTH;
    /** The scope functions sort after everything. */
    static final int SCOPE_DEPTH = ANY_DEPTH + 10;
    /** Extensions declared in the project sort after members, before {@code Any}'s. */
    static final int EXTENSION_DEPTH = 40;

    /** What a class name resolves to: a Kotlin declaration or a Java class. */
    static final class ClassRef {
        @Nullable final KtClass kotlin;
        @Nullable final TypeInfo java;

        ClassRef(@Nullable KtClass kotlin, @Nullable TypeInfo java) {
            this.kotlin = kotlin;
            this.java = java;
        }

        @NonNull
        String qualifiedName() {
            return kotlin != null ? kotlin.qualifiedName : java.qualifiedName;
        }

        @NonNull
        String simpleName() {
            return kotlin != null ? kotlin.name : java.simpleName;
        }

        /** One of the types of {@link KotlinStdLibrary}. */
        boolean isBuiltin() {
            return kotlin != null && kotlin.file == KotlinStdLibrary.file();
        }
    }

    /** One thing that can follow a dot. */
    static final class Member {
        enum Kind { PROPERTY, FUNCTION, ENUM_ENTRY, FIELD, METHOD, TYPE }

        final Kind kind;
        final String name;
        /** Return or property type; null when it has to be inferred from {@link #decl}. */
        @Nullable String type;
        List<String> paramNames = Collections.emptyList();
        List<String> paramTypes = Collections.emptyList();
        List<Boolean> paramDefaults = Collections.emptyList();
        boolean vararg;
        /** Which parameter is the vararg, when it is not the last. */
        int varargAt = -1;
        List<String> typeParameters = Collections.emptyList();
        int depth;
        boolean isStatic;
        boolean deprecated;
        boolean isAbstract;
        /** May be overridden in a subclass. */
        boolean overridable;
        boolean isPrivate;
        boolean isProtected;
        /** Java's package-private. */
        boolean packagePrivate;
        boolean mutable;
        /** A Kotlin property standing for a Java getter. */
        boolean synthetic;
        /** An extension function declared outside the receiver's class. */
        boolean extension;
        /** Present for the type checker's sake only, never listed: {@code component1()}. */
        boolean hidden;
        @Nullable KtCallable decl;
        @Nullable KtClass owner;
        @Nullable TypeInfo javaOwner;
        /** For {@link Kind#TYPE}: the nested class. */
        @Nullable ClassRef nested;
        /** For an extension from another package: what to import. */
        @Nullable String importName;

        Member(Kind kind, String name) {
            this.kind = kind;
            this.name = name;
        }

        /** Which parameter takes any number of arguments, or -1. */
        int varargIndex() {
            return !vararg ? -1 : varargAt >= 0 ? varargAt : paramTypes.size() - 1;
        }

        boolean isCallable() {
            return kind == Kind.FUNCTION || kind == Kind.METHOD;
        }

        boolean isJava() {
            return javaOwner != null;
        }

        /** Identity for "the same member, seen again higher up". */
        @NonNull
        String signature() {
            if (kind == Kind.TYPE) return "t:" + name;
            if (!isCallable()) return "p:" + name;
            StringBuilder sb = new StringBuilder("f:").append(name).append('(');
            for (int i = 0; i < paramTypes.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(Types.simpleName(Types.erasure(stripNullable(paramTypes.get(i)))));
            }
            return sb.append(')').toString();
        }

        @Override
        public String toString() {
            return kind + " " + name;
        }
    }

    /** A function type taken apart: {@code Receiver.(A, B) -> R}. */
    static final class FunctionType {
        @Nullable final String receiver;
        final List<String> params;
        final String returnType;

        FunctionType(@Nullable String receiver, List<String> params, String returnType) {
            this.receiver = receiver;
            this.params = params;
            this.returnType = returnType;
        }

        @Nullable
        static FunctionType parse(@Nullable String type) {
            if (type == null) return null;
            String t = type.trim();
            if (t.startsWith("suspend ")) t = t.substring(8).trim();
            int arrow = topLevelArrow(t);
            if (arrow < 0) {
                // A nullable function type is wrapped: ((Int) -> String)?
                String bare = stripNullable(t);
                if (bare.startsWith("(") && bare.endsWith(")") && bare.length() > 2 && !bare.equals(t)) {
                    return parse(bare.substring(1, bare.length() - 1));
                }
                return null;
            }
            String left = t.substring(0, arrow).trim();
            String right = t.substring(arrow + 2).trim();
            if (!left.endsWith(")")) return null;
            int depth = 0;
            int open = -1;
            for (int i = left.length() - 1; i >= 0; i--) {
                char c = left.charAt(i);
                if (c == ')') depth++;
                else if (c == '(' && --depth == 0) {
                    open = i;
                    break;
                }
            }
            if (open < 0) return null;
            String receiver = left.substring(0, open).trim();
            if (receiver.endsWith(".")) receiver = receiver.substring(0, receiver.length() - 1).trim();
            List<String> params = new ArrayList<>();
            for (String p : Types.splitTopLevel(left.substring(open + 1, left.length() - 1))) {
                // A parameter may be named: (index: Int, T) -> R.
                int colon = topLevelColon(p);
                params.add(colon < 0 ? p : p.substring(colon + 1).trim());
            }
            return new FunctionType(receiver.isEmpty() ? null : receiver, params, right);
        }

        private static int topLevelArrow(String t) {
            int depth = 0;
            for (int i = 0; i < t.length(); i++) {
                char c = t.charAt(i);
                if (c == '-' && i + 1 < t.length() && t.charAt(i + 1) == '>') {
                    if (depth == 0) return i;
                    i++;
                } else if (c == '(' || c == '<') {
                    depth++;
                } else if (c == ')' || c == '>') {
                    depth--;
                }
            }
            return -1;
        }

        private static int topLevelColon(String p) {
            int depth = 0;
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c == '(' || c == '<') depth++;
                else if (c == ')' || c == '>') depth--;
                else if (c == ':' && depth == 0) return i;
            }
            return -1;
        }
    }

    @NonNull final KtFile buffer;
    @Nullable final KotlinProjectIndex project;
    @NonNull final TypeEnvironment env;
    /** The libraries that are written in Kotlin. */
    final List<KotlinLibraryIndex> libraries = new ArrayList<>();
    /** Classes declared inside function bodies around the caret. */
    final List<KtClass> localClasses = new ArrayList<>();
    private final Map<String, Object> resolved = new HashMap<>();
    private final Map<String, List<Member>> memberCache = new HashMap<>();
    private final Map<String, Set<String>> javaSupers = new HashMap<>();
    private static final Object ABSENT = new Object();
    private boolean strict;

    KotlinTypes(@NonNull KtFile buffer, @Nullable KotlinProjectIndex project,
                @NonNull TypeEnvironment env) {
        this.buffer = buffer;
        this.project = project;
        this.env = env;
        for (JarIndex jar : env.jars) {
            KotlinLibraryIndex library = jar.kotlin();
            if (library != null) libraries.add(library);
        }
    }

    /** Whether the buffer can use a top-level declaration of another file by its bare name. */
    boolean isVisible(@NonNull KtCallable c) {
        String pkg = c.file.packageName;
        if (pkg.equals(buffer.packageName)) return true;
        for (Import imp : buffer.imports) {
            if (imp.alias == null && (imp.name.equals(pkg + "." + c.name) || imp.name.equals(pkg + ".*"))) return true;
        }
        return false;
    }

    // ── Types as text ───────────────────────────────────────────────────────

    @NonNull
    static String stripNullable(@Nullable String type) {
        if (type == null) return "";
        String t = type.trim();
        while (t.endsWith("?")) t = t.substring(0, t.length() - 1).trim();
        return t;
    }

    static boolean isFunctionType(@Nullable String type) {
        return type != null && type.contains("->");
    }

    /** A type as the popup shows it: qualified names cut down to their last segment. */
    @NonNull
    static String display(@Nullable String type) {
        if (type == null || type.isEmpty()) return "";
        StringBuilder out = new StringBuilder(type.length());
        StringBuilder word = new StringBuilder();
        for (int i = 0; i <= type.length(); i++) {
            char c = i < type.length() ? type.charAt(i) : '\0';
            if (i < type.length() && (Character.isJavaIdentifierPart(c) || c == '.')) {
                word.append(c);
                continue;
            }
            if (word.length() > 0) {
                String w = word.toString();
                // "T.() -> Unit": the dot belongs to the function type, not to a name.
                boolean trailingDot = w.endsWith(".");
                if (trailingDot) w = w.substring(0, w.length() - 1);
                out.append(Types.simpleName(w));
                if (trailingDot) out.append('.');
                word.setLength(0);
            }
            if (i < type.length()) out.append(c);
        }
        return out.toString().trim();
    }

    /**
     * {@link Types#substitute} for Kotlin: the receiver of a function type is
     * written with a dot after it, {@code T.() -> Unit}, and that {@code T} is
     * a word of its own.
     */
    @NonNull
    static String substitute(@Nullable String type, @Nullable Map<String, String> bindings) {
        if (type == null) return "";
        if (bindings == null || bindings.isEmpty()) return type;
        StringBuilder out = new StringBuilder(type.length() + 8);
        StringBuilder word = new StringBuilder();
        for (int i = 0; i <= type.length(); i++) {
            char c = i < type.length() ? type.charAt(i) : '\0';
            if (i < type.length() && (Character.isJavaIdentifierPart(c) || c == '.')) {
                word.append(c);
                continue;
            }
            if (word.length() > 0) {
                String w = word.toString();
                boolean trailingDot = w.endsWith(".");
                if (trailingDot) w = w.substring(0, w.length() - 1);
                String bound = bindings.get(w);
                out.append(bound != null ? bound : w);
                if (trailingDot) out.append('.');
                word.setLength(0);
            }
            if (i < type.length()) out.append(c);
        }
        return out.toString();
    }

    @Nullable
    static Map<String, String> bind(@NonNull List<String> parameters, @NonNull List<String> arguments) {
        if (parameters.isEmpty() || parameters.size() != arguments.size()) return null;
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < parameters.size(); i++) {
            String arg = arguments.get(i).trim();
            if (arg.startsWith("out ")) arg = arg.substring(4).trim();
            else if (arg.startsWith("in ")) arg = arg.substring(3).trim();
            if (arg.equals("*")) arg = "Any?";
            out.put(parameters.get(i), arg);
        }
        return out;
    }

    /**
     * Works out type variables by laying a declared type over an actual one:
     * {@code Pair<K, V>} over {@code Pair<String, Int>} gives K and V.
     */
    static void unify(@Nullable String pattern, @Nullable String actual,
                      @NonNull Collection<String> variables, @NonNull Map<String, String> out) {
        if (pattern == null || actual == null || variables.isEmpty()) return;
        String p = pattern.trim();
        String a = actual.trim();
        if (p.isEmpty() || a.isEmpty()) return;
        if (p.endsWith("?")) {
            p = stripNullable(p);
            a = stripNullable(a);
        }
        if (p.startsWith("out ")) p = p.substring(4).trim();
        if (variables.contains(p)) {
            if (!out.containsKey(p)) out.put(p, a);
            return;
        }
        FunctionType pf = FunctionType.parse(p);
        if (pf != null) {
            FunctionType af = FunctionType.parse(a);
            if (af == null) return;
            unify(pf.returnType, af.returnType, variables, out);
            for (int i = 0; i < pf.params.size() && i < af.params.size(); i++) {
                unify(pf.params.get(i), af.params.get(i), variables, out);
            }
            return;
        }
        List<String> pa = Types.typeArguments(p);
        if (pa.isEmpty()) return;
        List<String> aa = Types.typeArguments(stripNullable(a));
        if (pa.size() != aa.size()) return;
        for (int i = 0; i < pa.size(); i++) unify(pa.get(i), aa.get(i), variables, out);
    }

    /** Whether {@code type} mentions any of the names as a word of its own. */
    static boolean mentions(@Nullable String type, @NonNull Collection<String> names) {
        if (type == null || names.isEmpty()) return false;
        int i = 0;
        int n = type.length();
        while (i < n) {
            if (!Character.isJavaIdentifierStart(type.charAt(i))) {
                i++;
                continue;
            }
            int end = i;
            while (end < n && (Character.isJavaIdentifierPart(type.charAt(end)) || type.charAt(end) == '.')) {
                end++;
            }
            if (names.contains(type.substring(i, end))) return true;
            i = end;
        }
        return false;
    }

    // ── Resolving names ─────────────────────────────────────────────────────

    /**
     * Resolves a type as it is written in {@code scope}, inside
     * {@code enclosing}.
     *
     * <p>Follows the language's order — enclosing classes, the file, its
     * explicit imports, its package, its star imports, Kotlin's default
     * imports — and only then guesses. Completing the members of the class
     * that was almost certainly meant is more useful than an empty list on a
     * line that is merely missing an import.</p>
     */
    @Nullable
    ClassRef resolve(@Nullable String typeText, @NonNull KtFile scope, @Nullable KtClass enclosing) {
        if (typeText == null || isFunctionType(typeText)) return null;
        String name = Types.erasure(stripNullable(typeText));
        if (name.isEmpty()) return null;
        String key = name + '|' + System.identityHashCode(scope) + '|'
                + (enclosing == null ? "" : enclosing.qualifiedName);
        Object hit = resolved.get(key);
        if (hit != null) return hit == ABSENT ? null : (ClassRef) hit;
        ClassRef ref = resolveName(name, scope, enclosing, 0);
        resolved.put(key, ref == null ? ABSENT : ref);
        return ref;
    }

    @Nullable
    private ClassRef resolveName(String name, KtFile scope, @Nullable KtClass enclosing, int hops) {
        if (hops > 6 || name.isEmpty()) return null;
        int dot = name.indexOf('.');
        if (dot >= 0) {
            ClassRef direct = findQualified(name);
            if (direct != null) return direct;
            // Outer.Inner, with Outer still to be resolved the usual way.
            ClassRef outer = resolveName(name.substring(0, dot), scope, enclosing, hops + 1);
            String rest = name.substring(dot + 1);
            while (outer != null && !rest.isEmpty()) {
                int next = rest.indexOf('.');
                String segment = next < 0 ? rest : rest.substring(0, next);
                rest = next < 0 ? "" : rest.substring(next + 1);
                outer = nested(outer, segment);
            }
            return outer;
        }

        for (KtClass local : localClasses) {
            if (local.name.equals(name)) return new ClassRef(local, null);
        }
        for (KtClass c = enclosing; c != null; c = c.outer) {
            if (c.name.equals(name)) return new ClassRef(c, null);
            KtClass inner = c.nestedClass(name);
            if (inner == null && c.companionObject != null) inner = c.companionObject.nestedClass(name);
            if (inner != null) return new ClassRef(inner, null);
        }
        KtClass own = scope.topLevelClass(name);
        if (own != null) return new ClassRef(own, null);
        String alias = scope.typeAliases.get(name);
        if (alias != null && scope != KotlinStdLibrary.file()) {
            return resolveName(Types.erasure(stripNullable(alias)), scope, null, hops + 1);
        }
        for (Import imp : scope.imports) {
            if (name.equals(imp.visibleName())) {
                ClassRef imported = findQualified(imp.name);
                if (imported != null) return imported;
            }
        }
        if (scope != KotlinStdLibrary.file()) {
            String pkg = scope.packageName;
            ClassRef same = findQualified(pkg.isEmpty() ? name : pkg + "." + name);
            if (same != null) return same;
            for (Import imp : scope.imports) {
                if (!imp.name.endsWith(".*")) continue;
                ClassRef starred = findQualified(imp.name.substring(0, imp.name.length() - 1) + name);
                if (starred != null) return starred;
            }
        }
        KtClass builtin = KotlinStdLibrary.type(name);
        if (builtin != null) return new ClassRef(builtin, null);
        String target = KotlinStdLibrary.aliasTarget(name);
        if (target != null) {
            TypeInfo aliased = env.findQualified(Types.erasure(target));
            if (aliased != null) return new ClassRef(null, aliased);
        }
        TypeInfo lang = env.findQualified("java.lang." + name);
        if (lang != null) return new ClassRef(null, lang);

        if (strict) return null;
        // Past this point the code would not compile as written.
        if (project != null) {
            KtClass unique = project.uniqueBySimpleName(name);
            if (unique != null) return new ClassRef(unique, null);
        }
        if (env.project != null) {
            TypeInfo unique = env.project.uniqueBySimpleName(name);
            if (unique != null) return new ClassRef(null, unique);
        }
        TypeInfo common = env.findQualified("java.util." + name);
        if (common == null) common = env.findQualified("java.io." + name);
        return common == null ? null : new ClassRef(null, common);
    }

    /** Looks a class up by its full dotted name, Kotlin declarations first. */
    @Nullable
    ClassRef findQualified(@NonNull String qualifiedName) {
        for (KtClass local : localClasses) {
            if (local.qualifiedName.equals(qualifiedName)) return new ClassRef(local, null);
        }
        KtClass k = buffer.byQualifiedName(qualifiedName);
        if (k == null && project != null) k = project.find(qualifiedName);
        for (int i = 0; k == null && i < libraries.size(); i++) k = libraries.get(i).find(qualifiedName);
        if (k == null && qualifiedName.startsWith("kotlin.")) {
            k = KotlinStdLibrary.file().byQualifiedName(qualifiedName);
            if (k == null && KotlinStdLibrary.isDefaultPackage(Types.packageOf(qualifiedName))) {
                k = KotlinStdLibrary.type(Types.simpleName(qualifiedName));
            }
        }
        if (k != null) return new ClassRef(k, null);
        if (project != null) {
            String pkg = Types.packageOf(qualifiedName);
            String simple = Types.simpleName(qualifiedName);
            for (KtFile file : project.files()) {
                if (!file.packageName.equals(pkg)) continue;
                String alias = file.typeAliases.get(simple);
                if (alias != null) return resolveName(Types.erasure(stripNullable(alias)), file, null, 3);
            }
        }
        if (!libraries.isEmpty()) {
            for (KotlinLibraryIndex library : libraries) {
                KtFile file = library.file(Types.packageOf(qualifiedName));
                String alias = file == null ? null : file.typeAliases.get(Types.simpleName(qualifiedName));
                if (alias != null && !isFunctionType(alias)) {
                    return resolveName(Types.erasure(stripNullable(alias)), file, null, 3);
                }
            }
        }
        TypeInfo java = env.findQualified(qualifiedName);
        return java == null ? null : new ClassRef(null, java);
    }

    @Nullable
    ClassRef nested(@NonNull ClassRef outer, @NonNull String simpleName) {
        if (outer.kotlin != null) {
            KtClass inner = outer.kotlin.nestedClass(simpleName);
            if (inner == null && outer.kotlin.companionObject != null) {
                inner = outer.kotlin.companionObject.nestedClass(simpleName);
            }
            return inner == null ? null : new ClassRef(inner, null);
        }
        TypeInfo inner = env.nestedType(outer.java, simpleName);
        return inner == null ? null : new ClassRef(null, inner);
    }

    /**
     * Rewrites a type written in another file so that it means the same in the
     * buffer: every class name becomes its qualified name. Built-in names and
     * type variables are left as they are.
     */
    @Nullable
    String qualify(@Nullable String type, @NonNull KtFile from, @Nullable KtClass owner) {
        if (type == null || type.isEmpty() || from == KotlinStdLibrary.file()) return type;
        StringBuilder out = new StringBuilder(type.length() + 16);
        StringBuilder word = new StringBuilder();
        for (int i = 0; i <= type.length(); i++) {
            char c = i < type.length() ? type.charAt(i) : '\0';
            if (i < type.length() && (Character.isJavaIdentifierPart(c) || c == '.')) {
                word.append(c);
                continue;
            }
            if (word.length() > 0) {
                String w = word.toString();
                boolean trailingDot = w.endsWith(".");
                if (trailingDot) w = w.substring(0, w.length() - 1);
                String replaced = w;
                if (!w.isEmpty() && Character.isUpperCase(w.charAt(0))) {
                    ClassRef ref = resolve(w, from, owner);
                    if (ref != null && !ref.isBuiltin() && !(ref.kotlin != null && ref.kotlin.local)) {
                        replaced = ref.qualifiedName();
                    }
                }
                out.append(replaced);
                if (trailingDot) out.append('.');
                word.setLength(0);
            }
            if (i < type.length()) out.append(c);
        }
        return out.toString();
    }

    // ── Members ─────────────────────────────────────────────────────────────

    /** A class name as the language itself resolves it, with no guessing at a missing import. */
    @Nullable
    ClassRef resolveAsWritten(@NonNull String name, @Nullable KtClass enclosing) {
        strict = true;
        try {
            return resolveName(name, buffer, enclosing, 0);
        } finally {
            strict = false;
        }
    }

    /** Everything reachable through a value of {@code type}: its own members, inherited ones, extensions. */
    @NonNull
    List<Member> membersOf(@Nullable String type, @NonNull KtFile scope, @Nullable KtClass enclosing) {
        String t = stripNullable(type);
        if (t.isEmpty()) return Collections.emptyList();
        String key = t + '|' + System.identityHashCode(scope) + '|'
                + (enclosing == null ? "" : enclosing.qualifiedName);
        List<Member> cached = memberCache.get(key);
        if (cached != null) return cached;

        Collector c = new Collector();
        FunctionType function = FunctionType.parse(t);
        if (function != null) {
            Member invoke = new Member(Member.Kind.FUNCTION, "invoke");
            invoke.type = function.returnType;
            invoke.paramTypes = function.params;
            invoke.paramNames = new ArrayList<>();
            invoke.paramDefaults = new ArrayList<>();
            for (int i = 0; i < function.params.size(); i++) {
                invoke.paramNames.add("p" + (i + 1));
                invoke.paramDefaults.add(false);
            }
            c.add(invoke);
        } else {
            c.walk(t, scope, enclosing, 0);
        }
        KtClass any = KotlinStdLibrary.type("Any");
        if (any != null) c.kotlin(any, Collections.<String>emptyList(), ANY_DEPTH);
        c.extensions(t);
        KtClass scopeFunctions = KotlinStdLibrary.type(KotlinStdLibrary.SCOPE_CLASS);
        if (scopeFunctions != null) {
            int before = c.out.size();
            c.kotlin(scopeFunctions, Collections.singletonList(t), SCOPE_DEPTH);
            for (int i = before; i < c.out.size(); i++) c.out.get(i).extension = true;
        }
        memberCache.put(key, c.out);
        return c.out;
    }

    /**
     * What a class name gives access to on its own: an object's members, a
     * companion's, enum entries, Java statics, and nested classes.
     */
    @NonNull
    List<Member> staticMembersOf(@NonNull ClassRef ref) {
        String key = "static|" + ref.qualifiedName() + (ref.kotlin != null && ref.kotlin.local ? "#" : "");
        List<Member> cached = memberCache.get(key);
        if (cached != null) return cached;
        Collector c = new Collector();
        if (ref.kotlin != null) {
            KtClass k = ref.kotlin;
            if (k.isObject()) {
                c.kotlin(k, Collections.<String>emptyList(), 0);
            } else {
                if (k.companionObject != null) c.kotlin(k.companionObject, Collections.<String>emptyList(), 0);
                if (k.kind == KtClass.Kind.ENUM) {
                    for (KtCallable m : k.members) {
                        if (m.kind == KtCallable.Kind.ENUM_ENTRY) c.add(fromKotlin(m, null, 0));
                    }
                    Member values = new Member(Member.Kind.FUNCTION, "values");
                    values.type = "Array<" + k.qualifiedName + ">";
                    c.add(values);
                    Member valueOf = new Member(Member.Kind.FUNCTION, "valueOf");
                    valueOf.type = k.qualifiedName;
                    valueOf.paramNames = Collections.singletonList("value");
                    valueOf.paramTypes = Collections.singletonList("String");
                    valueOf.paramDefaults = Collections.singletonList(false);
                    c.add(valueOf);
                    Member entries = new Member(Member.Kind.PROPERTY, "entries");
                    entries.type = "List<" + k.qualifiedName + ">";
                    c.add(entries);
                }
            }
            for (KtClass n : k.nested) {
                if (n.companion) continue;
                Member type = new Member(Member.Kind.TYPE, n.name);
                type.nested = new ClassRef(n, null);
                type.isPrivate = n.isPrivate;
                type.owner = k;
                c.add(type);
            }
            for (Member m : c.out) m.isStatic = true;
            // The object is a value too: GlobalScope.launch, Json.decodeFromString.
            KtClass value = k.isObject() ? k : k.companionObject;
            if (value != null) c.extensions(value.qualifiedName);
        } else {
            TypeInfo info = ref.java;
            for (MemberCollector.Found f : MemberCollector.collect(env, info.qualifiedName,
                    TypeEnvironment.Scope.QUALIFIED)) {
                if (!f.member.isStatic() || f.member.kind == TypeInfo.Member.Kind.CONSTRUCTOR) continue;
                c.add(fromJava(f, f.depth));
            }
            for (String nestedName : info.nestedTypes) {
                TypeInfo n = env.findQualified(info.qualifiedName + "." + nestedName);
                if (n == null) continue;
                Member type = new Member(Member.Kind.TYPE, n.simpleName);
                type.nested = new ClassRef(null, n);
                type.isStatic = true;
                type.javaOwner = info;
                type.isPrivate = !n.isPublic();
                c.add(type);
            }
        }
        memberCache.put(key, c.out);
        return c.out;
    }

    /** A top-level or local declaration as a member, for the code that handles both alike. */
    @NonNull
    Member fromCallable(@NonNull KtCallable callable) {
        return fromKotlin(callable, null, 0);
    }

    @NonNull
    private Member fromKotlin(KtCallable m, @Nullable Map<String, String> bindings, int depth) {
        Member.Kind kind = m.kind == KtCallable.Kind.FUNCTION ? Member.Kind.FUNCTION
                : m.kind == KtCallable.Kind.ENUM_ENTRY ? Member.Kind.ENUM_ENTRY : Member.Kind.PROPERTY;
        Member out = new Member(kind, m.name);
        if (m.type != null) out.type = substitute(m.type, bindings);
        else if (m.isFunction() && m.initText == null) out.type = "Unit";
        if (!m.params.isEmpty()) {
            out.paramNames = new ArrayList<>(m.params.size());
            out.paramTypes = new ArrayList<>(m.params.size());
            out.paramDefaults = new ArrayList<>(m.params.size());
            for (Param p : m.params) {
                out.paramNames.add(p.name);
                out.paramTypes.add(p.type == null ? "" : substitute(p.type, bindings));
                out.paramDefaults.add(p.hasDefault);
                if (p.vararg) {
                    out.vararg = true;
                    out.varargAt = out.paramNames.size() - 1;
                }
            }
        }
        out.typeParameters = m.typeParameters;
        out.depth = depth;
        out.isStatic = kind == Member.Kind.ENUM_ENTRY;
        out.deprecated = m.deprecated;
        out.isAbstract = m.isAbstract;
        out.overridable = m.open && kind != Member.Kind.ENUM_ENTRY;
        out.isPrivate = m.isPrivate;
        out.isProtected = m.isProtected;
        out.mutable = m.mutable;
        out.decl = m;
        out.owner = m.owner;
        return out;
    }

    @NonNull
    private Member fromJava(MemberCollector.Found f, int depth) {
        TypeInfo.Member m = f.member;
        Member.Kind kind = m.isMethod() ? Member.Kind.METHOD
                : m.kind == TypeInfo.Member.Kind.ENUM_CONSTANT ? Member.Kind.ENUM_ENTRY : Member.Kind.FIELD;
        Member out = new Member(kind, m.name);
        out.type = KotlinStdLibrary.toKotlin(f.type);
        if (!f.paramTypes.isEmpty()) {
            int n = f.paramTypes.size();
            out.paramNames = new ArrayList<>(n);
            out.paramTypes = new ArrayList<>(n);
            out.paramDefaults = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                String type = f.paramTypes.get(i);
                if (m.varargs && i == n - 1 && type.endsWith("[]")) {
                    type = type.substring(0, type.length() - 2);
                    out.vararg = true;
                }
                out.paramNames.add(i < m.paramNames.size() ? m.paramNames.get(i) : "");
                out.paramTypes.add(KotlinStdLibrary.toKotlin(type));
                out.paramDefaults.add(false);
            }
        }
        out.depth = depth;
        out.isStatic = m.isStatic();
        out.deprecated = m.deprecated;
        out.isAbstract = m.isAbstract();
        out.isPrivate = m.isPrivate();
        out.isProtected = m.isProtected();
        out.packagePrivate = !m.isPublic() && !m.isPrivate() && !m.isProtected();
        out.overridable = m.isMethod() && !m.isStatic() && !m.isFinal() && !m.isPrivate()
                && !out.packagePrivate;
        out.mutable = !m.isFinal();
        out.javaOwner = f.owner;
        return out;
    }

    /** Qualified names of a Java class and of everything it extends or implements. */
    @NonNull
    private Set<String> javaSupers(TypeInfo info) {
        Set<String> known = javaSupers.get(info.qualifiedName);
        if (known != null) return known;
        Set<String> out = new HashSet<>();
        collectJavaSupers(info, out, 0);
        javaSupers.put(info.qualifiedName, out);
        return out;
    }

    private void collectJavaSupers(TypeInfo info, Set<String> out, int hops) {
        if (hops > 24 || !out.add(info.qualifiedName)) return;
        TypeEnvironment.Scope scope = TypeEnvironment.Scope.of(info);
        if (info.superType != null) {
            TypeInfo parent = env.resolveSupertype(info, info.superType, scope);
            if (parent != null) collectJavaSupers(parent, out, hops + 1);
        }
        for (String iface : info.interfaces) {
            TypeInfo parent = env.resolveSupertype(info, iface, scope);
            if (parent != null) collectJavaSupers(parent, out, hops + 1);
        }
    }

    /** {@code getUserName} → {@code userName}, {@code getURL} → {@code url}; null when not a getter name. */
    @Nullable
    static String propertyName(@NonNull String getter) {
        if (getter.startsWith("is") && getter.length() > 2 && Character.isUpperCase(getter.charAt(2))) {
            return getter;
        }
        if (!getter.startsWith("get") || getter.length() <= 3
                || !Character.isUpperCase(getter.charAt(3))) {
            return null;
        }
        return NameSuggester.lowerFirst(getter.substring(3));
    }

    /** Gathers the members of one receiver type, nearest declaration first. */
    private final class Collector {
        final List<Member> out = new ArrayList<>();
        final Set<String> visited = new HashSet<>();
        final Set<String> signatures = new HashSet<>();

        boolean add(Member m) {
            if (!signatures.add(m.signature())) return false;       // overridden further down
            out.add(m);
            return true;
        }

        void walk(String type, KtFile scope, @Nullable KtClass enclosing, int depth) {
            if (depth > 24) return;
            String t = stripNullable(type);
            ClassRef ref = resolve(t, scope, enclosing);
            if (ref == null) return;
            List<String> args = Types.typeArguments(t);
            if (ref.kotlin != null) kotlin(ref.kotlin, args, depth);
            else java(ref.java, args, depth);
        }

        void kotlin(KtClass c, List<String> args, int depth) {
            if (!visited.add(c.local ? c.qualifiedName + "#" + c.nameIndex : c.qualifiedName)) return;
            Map<String, String> bindings = bind(c.typeParameters, args);
            for (KtCallable m : c.members) {
                if (m.kind == KtCallable.Kind.CONSTRUCTOR || m.receiver != null) continue;
                add(fromKotlin(m, bindings, depth));
            }
            if (c.data) dataClassMembers(c, bindings, depth);
            if (c.kind == KtClass.Kind.ENUM) {
                Member name = new Member(Member.Kind.PROPERTY, "name");
                name.type = "String";
                name.depth = depth;
                add(name);
                Member ordinal = new Member(Member.Kind.PROPERTY, "ordinal");
                ordinal.type = "Int";
                ordinal.depth = depth;
                add(ordinal);
            }
            for (String superType : c.superTypes) {
                walk(substitute(superType, bindings), c.file, c.outer, depth + 1);
            }
        }

        private void dataClassMembers(KtClass c, @Nullable Map<String, String> bindings, int depth) {
            Member copy = new Member(Member.Kind.FUNCTION, "copy");
            copy.type = c.selfType();
            copy.paramNames = new ArrayList<>();
            copy.paramTypes = new ArrayList<>();
            copy.paramDefaults = new ArrayList<>();
            int n = 0;
            for (Param p : c.primaryParams) {
                String type = p.type == null ? "" : substitute(p.type, bindings);
                copy.paramNames.add(p.name);
                copy.paramTypes.add(type);
                copy.paramDefaults.add(true);
                Member component = new Member(Member.Kind.FUNCTION, "component" + (++n));
                component.type = type;
                component.depth = depth;
                component.hidden = true;
                component.owner = c;
                add(component);
            }
            if (bindings != null) copy.type = substitute(copy.type, bindings);
            copy.depth = depth;
            copy.owner = c;
            add(copy);
        }

        void java(TypeInfo info, List<String> args, int depth) {
            if (!visited.add(info.qualifiedName)) return;
            Set<String> supers = javaSupers(info);
            visited.addAll(supers);
            StringBuilder text = new StringBuilder(info.qualifiedName);
            if (!args.isEmpty() && args.size() == info.typeParameters.size()) {
                text.append('<');
                for (int i = 0; i < args.size(); i++) {
                    if (i > 0) text.append(", ");
                    text.append(args.get(i));
                }
                text.append('>');
            }
            List<MemberCollector.Found> found = MemberCollector.collect(env, text.toString(),
                    TypeEnvironment.Scope.QUALIFIED);

            // A Java collection is a Kotlin collection too: it gets map, filter and the rest.
            Collector bridge = bridge(supers, found);
            Set<String> bridged = new HashSet<>();
            Set<String> bridgedProperties = new HashSet<>();
            if (bridge != null) {
                for (Member m : bridge.out) {
                    bridged.add(m.name);
                    if (!m.isCallable()) bridgedProperties.add(m.name);
                }
            }

            int from = out.size();
            for (MemberCollector.Found f : found) {
                TypeInfo.Member m = f.member;
                if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR) continue;
                if (f.depth >= MemberCollector.OBJECT_DEPTH && hiddenFromKotlin(m.name)) continue;
                // size() is the property size once the class is seen as a Kotlin collection.
                if (m.isMethod() && f.paramTypes.isEmpty() && bridgedProperties.contains(m.name)) continue;
                add(fromJava(f, depth + f.depth));
            }
            int to = out.size();
            for (int i = from; i < to; i++) {
                Member getter = out.get(i);
                if (getter.kind != Member.Kind.METHOD || getter.isStatic || !getter.paramTypes.isEmpty()
                        || getter.isPrivate || getter.packagePrivate || "Unit".equals(getter.type)) {
                    continue;
                }
                String property = propertyName(getter.name);
                if (property == null || property.equals("class") || bridged.contains(property)
                        || bridged.contains(getter.name)) {
                    continue;
                }
                if (getter.name.startsWith("is") && !"Boolean".equals(getter.type)) continue;
                Member synthetic = new Member(Member.Kind.PROPERTY, property);
                synthetic.type = getter.type;
                synthetic.depth = getter.depth;
                synthetic.synthetic = true;
                synthetic.deprecated = getter.deprecated;
                synthetic.isProtected = getter.isProtected;
                synthetic.javaOwner = getter.javaOwner;
                synthetic.mutable = hasSetter(getter.name, from, to);
                add(synthetic);
            }
            if (bridge != null) {
                for (Member m : bridge.out) {
                    m.depth = depth + 1 + Math.min(m.depth, 20);
                    add(m);
                }
            }
        }

        private boolean hasSetter(String getter, int from, int to) {
            String setter = "set" + getter.substring(getter.startsWith("is") ? 2 : 3);
            for (int i = from; i < to; i++) {
                Member m = out.get(i);
                if (m.kind == Member.Kind.METHOD && m.name.equals(setter) && m.paramTypes.size() == 1) {
                    return true;
                }
            }
            return false;
        }

        /** The members Kotlin adds to a Java class that is a collection, a map or text. */
        @Nullable
        private Collector bridge(Set<String> supers, List<MemberCollector.Found> found) {
            String kotlinType;
            List<String> args = new ArrayList<>();
            if (supers.contains("java.util.Map")) {
                kotlinType = "MutableMap";
                args.add(firstArgumentOf(found, "keySet"));
                args.add(firstArgumentOf(found, "values"));
            } else if (supers.contains("java.lang.Iterable")) {
                kotlinType = supers.contains("java.util.List") ? "MutableList"
                        : supers.contains("java.util.Set") ? "MutableSet"
                        : supers.contains("java.util.Collection") ? "MutableCollection" : "Iterable";
                args.add(firstArgumentOf(found, "iterator"));
            } else if (supers.contains("java.lang.CharSequence")) {
                kotlinType = "CharSequence";
            } else {
                return null;
            }
            KtClass stub = KotlinStdLibrary.type(kotlinType);
            if (stub == null) return null;
            Collector bridge = new Collector();
            bridge.kotlin(stub, args, 0);
            return bridge;
        }

        private String firstArgumentOf(List<MemberCollector.Found> found, String method) {
            for (MemberCollector.Found f : found) {
                if (!f.member.isMethod() || !f.member.name.equals(method) || !f.paramTypes.isEmpty()) continue;
                List<String> args = Types.typeArguments(f.type);
                if (!args.isEmpty()) return KotlinStdLibrary.toKotlin(args.get(0));
            }
            return "Any?";
        }

        /** Extension functions and properties the user's own code declares for this type. */
        void extensions(String receiverType) {
            extensions(buffer.callables, receiverType);
            projectExtensions(receiverType);
            for (KotlinLibraryIndex library : libraries) {
                extensions(library.extensionsOf("Any"), receiverType);
                for (String name : new ArrayList<>(visited)) {
                    extensions(library.extensionsOf(name), receiverType);
                    // Kotlin's own types go by their simple names there.
                    if (name.startsWith("kotlin.")) {
                        extensions(library.extensionsOf(Types.simpleName(name)), receiverType);
                    }
                }
            }
        }

        private void projectExtensions(String receiverType) {
            if (project == null) return;
            List<KtCallable> candidates = new ArrayList<>();
            for (KtCallable c : project.callables()) {
                if (c.receiver != null && !c.isPrivate && !isBufferCopy(c.file)) candidates.add(c);
            }
            extensions(candidates, receiverType);
        }

        private void extensions(List<KtCallable> candidates, String receiverType) {
            for (KtCallable c : candidates) {
                if (c.receiver == null) continue;
                String declared = stripNullable(c.receiver);
                String name = Types.erasure(declared);
                boolean applies = c.typeParameters.contains(name) || name.equals("Any");
                if (!applies) {
                    ClassRef ref = resolve(name, c.file, null);
                    applies = ref != null && visited.contains(ref.qualifiedName());
                }
                if (!applies) continue;
                Map<String, String> bindings = new HashMap<>();
                unify(declared, receiverType, c.typeParameters, bindings);
                Member m = fromKotlin(c, bindings.isEmpty() ? null : bindings, EXTENSION_DEPTH);
                m.extension = true;
                if (c.file != buffer && !c.file.packageName.equals(buffer.packageName)
                        && !c.file.packageName.isEmpty()) {
                    m.importName = c.file.packageName + "." + c.name;
                }
                add(m);
            }
        }
    }

    /** {@code Object}'s methods that Kotlin's {@code Any} does not have. */
    private static boolean hiddenFromKotlin(String name) {
        switch (name) {
            case "getClass": case "wait": case "notify": case "notifyAll": case "finalize": case "clone":
                return true;
            default:
                return false;
        }
    }

    /**
     * Whether a project file is the saved copy of the buffer. The buffer is
     * newer, and its declarations must not be listed twice.
     */
    boolean isBufferCopy(@NonNull KtFile file) {
        if (file == buffer || !file.packageName.equals(buffer.packageName)) return false;
        for (KtClass c : file.classes) {
            if (c.outer == null && buffer.topLevelClass(c.name) != null) return true;
        }
        for (KtCallable theirs : file.callables) {
            for (KtCallable ours : buffer.callables) {
                if (ours.name.equals(theirs.name) && ours.kind == theirs.kind
                        && ours.params.size() == theirs.params.size()) {
                    return true;
                }
            }
        }
        return false;
    }
}
