package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything a name can resolve to, for one completion request.
 *
 * <p>A type may be declared in the buffer being edited, in another file of the
 * project, in a jar the project compiles against, or only in this process.
 * They are asked in that order — the buffer first, because it is the one place
 * that knows about code nobody has saved yet.</p>
 */
final class TypeEnvironment {

    /** How the names used inside one declaration are to be looked up. */
    static final class Scope {
        /** For names that are already fully qualified. */
        static final Scope QUALIFIED = new Scope("", Collections.<String>emptyList(), null);

        final String packageName;
        final List<String> imports;
        /** Qualified name of the type the name is written inside, or null. */
        @Nullable final String enclosingType;

        Scope(String packageName, List<String> imports, @Nullable String enclosingType) {
            this.packageName = packageName == null ? "" : packageName;
            this.imports = imports == null ? Collections.<String>emptyList() : imports;
            this.enclosingType = enclosingType;
        }

        /** The scope in which {@code type}'s own signatures are written. */
        static Scope of(@NonNull TypeInfo type) {
            if (type.imports == null) return QUALIFIED;
            return new Scope(type.packageName, type.imports, type.qualifiedName);
        }
    }

    @NonNull final SourceParser.ParsedFile current;
    @Nullable final ProjectIndex project;
    @NonNull final List<JarIndex> jars;
    @Nullable final ClassLoader loader;
    /**
     * Whether {@link #jars} includes the platform's own classes. Until it
     * does, class names come from a short built-in list instead.
     */
    boolean platformIndexed;
    private final Map<String, TypeInfo> found = new HashMap<>();
    private static final TypeInfo ABSENT =
            new TypeInfo(TypeInfo.Kind.CLASS, "<absent>", "", 0);

    TypeEnvironment(@NonNull SourceParser.ParsedFile current, @Nullable ProjectIndex project,
                    @Nullable List<JarIndex> jars, @Nullable ClassLoader loader) {
        this.current = current;
        this.project = project;
        this.jars = jars == null ? new ArrayList<JarIndex>() : jars;
        this.loader = loader;
    }

    /** The scope of code written directly in the buffer, inside {@code enclosingType}. */
    @NonNull
    Scope bufferScope(@Nullable String enclosingType) {
        return new Scope(current.packageName, current.imports, enclosingType);
    }

    /** Looks a type up by its full dotted name. */
    @Nullable
    TypeInfo findQualified(@Nullable String qualifiedName) {
        if (qualifiedName == null || qualifiedName.isEmpty()) return null;
        TypeInfo hit = found.get(qualifiedName);
        if (hit != null) return hit == ABSENT ? null : hit;
        TypeInfo type = lookUp(qualifiedName);
        found.put(qualifiedName, type == null ? ABSENT : type);
        return type;
    }

    @Nullable
    private TypeInfo lookUp(String qualifiedName) {
        TypeInfo type = current.byQualifiedName(qualifiedName);
        if (type != null) return type;
        if (project != null) {
            type = project.find(qualifiedName);
            if (type != null) return type;
        }
        for (JarIndex jar : jars) {
            if (jar.contains(qualifiedName)) {
                type = jar.load(qualifiedName);
                if (type != null) return type;
            }
        }
        return ReflectionTypes.load(qualifiedName, loader);
    }

    /**
     * Resolves a type as it is written at some place in the code.
     *
     * <p>Follows the language's own order — the enclosing types, then the
     * file, its single-type imports, its package, its on-demand imports and
     * {@code java.lang} — and only then guesses, because a guess that shadows a
     * real import would complete the wrong class's members.</p>
     */
    @Nullable
    TypeInfo resolve(@Nullable String typeName, @NonNull Scope scope) {
        return resolve(typeName, scope, true);
    }

    /**
     * Resolves a type only if the code names it correctly as written: no
     * guessing at a class that has yet to be imported. This is what tells a
     * missing import from a name that is merely unfamiliar.
     */
    @Nullable
    TypeInfo resolveAsWritten(@Nullable String typeName, @NonNull Scope scope) {
        return resolve(typeName, scope, false);
    }

    /**
     * Every class with this simple name that an import could bring in: the
     * project's own first, then the libraries'.
     */
    @NonNull
    List<String> qualifiedNamesOf(@NonNull String simpleName) {
        Set<String> out = new LinkedHashSet<>();
        if (project != null) {
            for (TypeInfo type : project.types()) {
                if (type.simpleName.equals(simpleName) && type.outerName == null
                        && !type.packageName.isEmpty()) {
                    out.add(type.qualifiedName);
                }
            }
        }
        for (JarIndex jar : jars) {
            for (JarIndex.Entry entry : jar.entries()) {
                if (entry.nested || !entry.simpleName.equals(simpleName)) continue;
                if (ClassFileReader.isPublicAccess(jar.access(entry))) out.add(entry.qualifiedName);
            }
        }
        if (!platformIndexed) {
            String suffix = "." + simpleName;
            for (String known : KnownClasses.all()) {
                if (known.endsWith(suffix)) out.add(known);
            }
        }
        return new ArrayList<>(out);
    }

    @Nullable
    private TypeInfo resolve(@Nullable String typeName, @NonNull Scope scope, boolean guess) {
        if (typeName == null) return null;
        String name = Types.erasure(Types.upperBound(typeName));
        if (name.isEmpty() || Types.isPrimitive(name)) return null;

        int dot = name.indexOf('.');
        if (dot >= 0) {
            TypeInfo direct = findQualified(name);
            if (direct != null) return direct;
            // Outer.Inner, with Outer still to be resolved the usual way.
            TypeInfo outer = resolve(name.substring(0, dot), scope, guess);
            String rest = name.substring(dot + 1);
            while (outer != null && !rest.isEmpty()) {
                int next = rest.indexOf('.');
                String segment = next < 0 ? rest : rest.substring(0, next);
                rest = next < 0 ? "" : rest.substring(next + 1);
                outer = nestedType(outer, segment);
            }
            return outer;
        }

        if (scope == Scope.QUALIFIED) {
            TypeInfo direct = findQualified(name);          // a class in the unnamed package
            if (direct != null) return direct;
        }

        // Types nested in, or the same as, an enclosing type.
        String enclosing = scope.enclosingType;
        int guard = 0;
        while (enclosing != null && guard++ < 16) {
            TypeInfo outer = findQualified(enclosing);
            if (outer == null) break;
            if (outer.simpleName.equals(name)) return outer;
            TypeInfo nested = nestedType(outer, name);
            if (nested != null) return nested;
            enclosing = outer.outerName;
        }

        if (scope.imports == current.imports) {
            TypeInfo inFile = current.bySimpleName(name);
            if (inFile != null) return inFile;
        }
        String suffix = "." + name;
        for (String imp : scope.imports) {
            if (imp.endsWith(suffix)) {
                TypeInfo type = findQualified(imp);
                if (type != null) return type;
            }
        }
        if (!scope.packageName.isEmpty()) {
            TypeInfo type = findQualified(scope.packageName + suffix);
            if (type != null) return type;
        } else if (scope != Scope.QUALIFIED) {
            TypeInfo type = findQualified(name);                 // the unnamed package
            if (type != null) return type;
        }
        for (String imp : scope.imports) {
            if (imp.endsWith(".*")) {
                TypeInfo type = findQualified(imp.substring(0, imp.length() - 1) + name);
                if (type != null) return type;
            }
        }
        TypeInfo lang = findQualified("java.lang" + suffix);
        if (lang != null) return lang;
        if (!guess) return null;

        // Past this point the code would not compile as written. Completing the
        // members of the class that was almost certainly meant is still more
        // useful than an empty list on a line that is missing an import.
        if (project != null) {
            TypeInfo unique = project.uniqueBySimpleName(name);
            if (unique != null) return unique;
        }
        TypeInfo common = findQualified("java.util" + suffix);
        if (common != null) return common;
        return findQualified("java.io" + suffix);
    }

    /** A type declared inside {@code outer}, or inside something it inherits from. */
    @Nullable
    TypeInfo nestedType(@NonNull TypeInfo outer, @NonNull String simpleName) {
        return nestedType(outer, simpleName, 0);
    }

    @Nullable
    private TypeInfo nestedType(TypeInfo outer, String simpleName, int depth) {
        if (outer.nestedTypes.contains(simpleName)) {
            TypeInfo nested = findQualified(outer.qualifiedName + "." + simpleName);
            if (nested != null) return nested;
        }
        if (depth > 6) return null;
        Scope scope = Scope.of(outer);
        if (outer.superType != null) {
            TypeInfo parent = resolveSupertype(outer, outer.superType, scope);
            if (parent != null) {
                TypeInfo nested = nestedType(parent, simpleName, depth + 1);
                if (nested != null) return nested;
            }
        }
        for (String iface : outer.interfaces) {
            TypeInfo parent = resolveSupertype(outer, iface, scope);
            if (parent != null) {
                TypeInfo nested = nestedType(parent, simpleName, depth + 1);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    /**
     * Resolves what {@code type} extends, without looking inside {@code type}.
     *
     * <p>{@code class Node extends Node.Base} is legal, and looking the parent
     * up among the members of the class whose parent is being looked up would
     * never return.</p>
     */
    @Nullable
    TypeInfo resolveSupertype(@NonNull TypeInfo type, @NonNull String superName, @NonNull Scope scope) {
        Scope outside = scope == Scope.QUALIFIED ? scope
                : new Scope(scope.packageName, scope.imports, type.outerName);
        TypeInfo parent = resolve(superName, outside);
        return parent == type ? null : parent;
    }
}
