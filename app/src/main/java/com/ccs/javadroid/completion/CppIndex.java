package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything that can be named at the caret, and how a name becomes a type.
 *
 * <p>One request looks at several sources of symbols — the buffer, the
 * project's headers, the system headers the buffer includes, the built-in
 * library — and this class makes them answer as one. It also does the three
 * things C++ name lookup needs here: walking outwards through the enclosing
 * namespaces, following a typedef to what it stands for, and carrying template
 * arguments from a use ({@code vector<Foo>}) into the members of the template
 * ({@code T& front()}).</p>
 */
final class CppIndex {

    /** A type worked out down to its declaration. */
    static final class Resolved {
        /** A class or an enum. */
        @NonNull final CppSymbol symbol;
        /** What the class's template parameters stand for in this use. */
        @NonNull final Map<String, CppType> bindings;
        /** Pointer levels between the value and the object. */
        final int pointers;

        Resolved(@NonNull CppSymbol symbol, @NonNull Map<String, CppType> bindings, int pointers) {
            this.symbol = symbol;
            this.bindings = bindings;
            this.pointers = pointers;
        }

        @NonNull
        Resolved pointer(int delta) {
            return new Resolved(symbol, bindings, Math.max(0, pointers + delta));
        }

        /** The type as a reader would write it. */
        @NonNull
        String display() {
            StringBuilder sb = new StringBuilder(symbol.anonymous && symbol.name.startsWith("(")
                    ? symbol.classKey : symbol.qualifiedName());
            if (!symbol.templateParams.isEmpty() && !bindings.isEmpty()) {
                sb.append('<');
                boolean first = true;
                for (String p : symbol.templateParams) {
                    CppType bound = bindings.get(p);
                    if (bound == null) break;
                    if (!first) sb.append(", ");
                    sb.append(bound.display());
                    first = false;
                }
                sb.append('>');
            }
            for (int i = 0; i < pointers; i++) sb.append('*');
            return sb.toString();
        }
    }

    /** A member of a class, with the class it was found in. */
    static final class Member {
        @NonNull final CppSymbol symbol;
        /** The class that declares it, bound as the receiver binds it. */
        @NonNull final Resolved owner;
        /** How many base classes up from the receiver's own class. */
        final int depth;

        Member(@NonNull CppSymbol symbol, @NonNull Resolved owner, int depth) {
            this.symbol = symbol;
            this.owner = owner;
            this.depth = depth;
        }

        /** The member's type with the owner's template arguments filled in. */
        @Nullable
        CppType type() {
            return symbol.type == null ? null : symbol.type.substitute(owner.bindings);
        }
    }

    final boolean cpp;
    @NonNull final CppUnit buffer;
    /** Project headers the buffer includes, directly or not. */
    @NonNull final List<CppUnit> included;
    /** The project's other files. */
    @NonNull final List<CppUnit> others;
    /** System headers that were read from disk. */
    @NonNull final List<CppUnit> system;
    @NonNull private final List<CppStdLibrary.Library> libraries = new ArrayList<>();

    /** The namespace or class the caret is in. */
    @NonNull String caretScope = "";
    /** Namespaces brought in by {@code using namespace}. */
    @NonNull final List<String> usings = new ArrayList<>();

    CppIndex(boolean cpp, @NonNull CppUnit buffer, @NonNull List<CppUnit> included,
             @NonNull List<CppUnit> others, @NonNull List<CppUnit> system) {
        this.cpp = cpp;
        this.buffer = buffer;
        this.included = included;
        this.others = others;
        this.system = system;
        libraries.add(CppStdLibrary.c());
        if (cpp) libraries.add(CppStdLibrary.cpp());
        else libraries.add(CppStdLibrary.cOnly());
    }

    @NonNull
    List<CppStdLibrary.Library> libraries() {
        return libraries;
    }

    // ── Finding names ───────────────────────────────────────────────────────

    /** Every symbol with exactly this qualified name, nearest source first. */
    @NonNull
    List<CppSymbol> find(@NonNull String qualifiedName) {
        Found found = new Found();
        found.add(buffer.find(qualifiedName));
        for (CppUnit u : included) found.add(u.find(qualifiedName));
        for (CppUnit u : others) found.add(u.find(qualifiedName));
        for (CppUnit u : system) found.add(u.find(qualifiedName));
        for (CppStdLibrary.Library lib : libraries) found.add(lib.find(qualifiedName));
        return found.list();
    }

    /** Joins the answers of several sources, copying only when more than one has any. */
    private static final class Found {
        private List<CppSymbol> first;
        private List<CppSymbol> joined;

        void add(List<CppSymbol> more) {
            if (more.isEmpty()) return;
            if (first == null) {
                first = more;
            } else {
                if (joined == null) joined = new ArrayList<>(first);
                joined.addAll(more);
            }
        }

        List<CppSymbol> list() {
            if (joined != null) return joined;
            return first != null ? first : Collections.<CppSymbol>emptyList();
        }
    }

    @NonNull
    static String parent(@NonNull String scope) {
        int at = scope.lastIndexOf("::");
        return at < 0 ? "" : scope.substring(0, at);
    }

    /**
     * Looks a name up the way the language does from inside {@code scope}:
     * the scope itself, then each enclosing one, then the namespaces in use.
     *
     * <p>Two steps go beyond the language, because the text being completed is
     * not finished: the caret's own scope is tried for a name that came out of
     * a template argument, and {@code std} is tried last, for the file whose
     * {@code using namespace std;} has not been written yet.</p>
     */
    @NonNull
    List<CppSymbol> lookup(@NonNull String name, @NonNull String scope) {
        if (name.startsWith("::")) return find(name.substring(2));
        List<CppSymbol> found = walk(name, scope);
        if (!found.isEmpty()) return found;
        if (!caretScope.equals(scope)) {
            found = walk(name, caretScope);
            if (!found.isEmpty()) return found;
        }
        for (String ns : usings) {
            found = find(CppSourceParser.join(ns, name));
            if (!found.isEmpty()) return found;
        }
        return cpp ? find("std::" + name) : found;
    }

    private List<CppSymbol> walk(String name, String scope) {
        String s = scope;
        while (true) {
            List<CppSymbol> found = find(CppSourceParser.join(s, name));
            if (!found.isEmpty() || s.isEmpty()) return found;
            s = parent(s);
        }
    }

    /** The class or enum a name stands for at the caret, through any typedef. */
    @Nullable
    Resolved resolveName(@NonNull String name) {
        return resolve(new CppType(name), caretScope, null);
    }

    // ── Types ───────────────────────────────────────────────────────────────

    /**
     * Works a written type out to the class or enum it names.
     *
     * @param scope    where the type was written, which is where its names are looked up
     * @param bindings template arguments in force where it was written
     * @return null for a built-in type, {@code auto}, or a name nothing declares
     */
    @Nullable
    Resolved resolve(@Nullable CppType type, @NonNull String scope,
                     @Nullable Map<String, CppType> bindings) {
        return resolve(type, scope, bindings, 0);
    }

    @Nullable
    private Resolved resolve(@Nullable CppType type, String scope,
                             @Nullable Map<String, CppType> bindings, int depth) {
        if (type == null || depth > 16) return null;
        CppType t = type.substitute(bindings);
        if (t.isAuto() || t.name.isEmpty()) return null;
        if (t.outer != null) {
            Resolved outer = resolve(t.outer, scope, bindings, depth + 1);
            if (outer == null) return null;
            for (CppSymbol m : outer.symbol.members) {
                if (!m.name.equals(t.name) || !m.isType()) continue;
                if (m.kind == CppSymbol.Kind.TYPEDEF) {
                    Resolved r = resolve(m.type, outer.symbol.qualifiedName(), outer.bindings, depth + 1);
                    return r == null ? null : r.pointer(t.pointers);
                }
                return new Resolved(m, bind(m.templateParams, t.args, scope), t.pointers);
            }
            return null;
        }
        CppSymbol cls = null;
        CppSymbol alias = null;
        for (CppSymbol s : lookup(t.name, scope)) {
            if (s.kind == CppSymbol.Kind.CLASS || s.kind == CppSymbol.Kind.ENUM) {
                if (cls == null) cls = s;
            } else if (s.kind == CppSymbol.Kind.TYPEDEF && alias == null) {
                alias = s;
            }
        }
        if (cls != null) return new Resolved(cls, bind(cls.templateParams, t.args, scope), t.pointers);
        if (alias == null || alias.type == null) return null;
        CppType target = alias.type;
        if (!alias.templateParams.isEmpty()) {
            target = target.substitute(bind(alias.templateParams, t.args, scope));
        }
        // A typedef inside a class template is written in terms of that
        // template's parameters, so the bindings travel with it.
        Resolved r = resolve(target, alias.scope, bindings, depth + 1);
        return r == null ? null : r.pointer(t.pointers);
    }

    private Map<String, CppType> bind(List<String> params, List<CppType> args, String scope) {
        if (params.isEmpty() || args.isEmpty()) return Collections.emptyMap();
        Map<String, CppType> out = new HashMap<>();
        for (int i = 0; i < params.size() && i < args.size(); i++) {
            out.put(params.get(i), absolute(args.get(i), scope, 0));
        }
        return out;
    }

    /**
     * Rewrites a template argument so that it means the same anywhere.
     *
     * <p>{@code vector<Foo>} written in namespace {@code app} binds {@code T}
     * to {@code Foo}; by the time {@code T& front()} is resolved the lookup is
     * standing inside {@code std::vector}, where {@code Foo} names nothing.
     * Pinning the argument to {@code ::app::Foo} when it is bound keeps it
     * found.</p>
     */
    private CppType absolute(CppType arg, String scope, int depth) {
        if (depth > 6 || arg.outer != null || arg.name.startsWith("::") || arg.name.isEmpty()) return arg;
        CppSymbol target = null;
        if (CppLexer.isIdentStart(arg.name.charAt(0)) && arg.name.indexOf(' ') < 0
                && !CppLexer.KEYWORDS.contains(arg.name)) {
            for (CppSymbol s : lookup(arg.name, scope)) {
                if (s.isType()) {
                    target = s;
                    break;
                }
            }
        }
        List<CppType> args = arg.args;
        if (!args.isEmpty()) {
            args = new ArrayList<>(arg.args.size());
            for (CppType a : arg.args) args.add(absolute(a, scope, depth + 1));
        }
        if (target == null && args == arg.args) return arg;
        CppType out = new CppType(target == null ? arg.name : "::" + target.qualifiedName());
        out.args = args;
        out.pointers = arg.pointers;
        out.reference = arg.reference;
        out.isConst = arg.isConst;
        return out;
    }

    // ── Members ─────────────────────────────────────────────────────────────

    /** The members of a class and of its bases, the class's own first. */
    @NonNull
    List<Member> membersOf(@NonNull Resolved type) {
        List<Member> out = new ArrayList<>();
        collect(type.symbol, type.bindings, 0, out, new HashSet<String>());
        return out;
    }

    private void collect(CppSymbol cls, Map<String, CppType> bindings, int depth, List<Member> out,
                         Set<String> seen) {
        if (depth > 8 || !seen.add(cls.qualifiedName())) return;
        Resolved owner = new Resolved(cls, bindings, 0);
        for (CppSymbol m : cls.members) out.add(new Member(m, owner, depth));
        for (CppType base : cls.bases) {
            Resolved b = resolve(base, cls.qualifiedName(), bindings);
            if (b != null && b.symbol.kind == CppSymbol.Kind.CLASS && b.pointers == 0) {
                collect(b.symbol, b.bindings, depth + 1, out, seen);
            }
        }
    }

    /** Whether {@code derived} is {@code base} or inherits from it. */
    boolean derivesFrom(@NonNull CppSymbol derived, @NonNull CppSymbol base) {
        return derivesFrom(derived, base, 0);
    }

    private boolean derivesFrom(CppSymbol derived, CppSymbol base, int depth) {
        if (derived == base || derived.qualifiedName().equals(base.qualifiedName())) return true;
        if (depth > 8) return false;
        for (CppType b : derived.bases) {
            Resolved r = resolve(b, derived.qualifiedName(), null);
            if (r != null && derivesFrom(r.symbol, base, depth + 1)) return true;
        }
        return false;
    }

    /** The methods of a class with one name, own before inherited. */
    @NonNull
    List<Member> methods(@NonNull Resolved type, @NonNull String name) {
        List<Member> out = new ArrayList<>();
        for (Member m : membersOf(type)) {
            if (m.symbol.kind == CppSymbol.Kind.FUNCTION && m.symbol.name.equals(name)) out.add(m);
        }
        return out;
    }
}
