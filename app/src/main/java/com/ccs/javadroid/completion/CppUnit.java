package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything one source text declares: the editor's buffer, a header of the
 * project, or a section of the built-in library tables.
 *
 * <p>Symbols at namespace scope are kept in one flat list, each knowing its
 * namespace, because that is how completion wants them — "everything that can
 * be named here" is a walk over the list, not over a tree. Members stay inside
 * their class. {@link #byName} finds a type or a namespace by its qualified
 * name without that walk.</p>
 */
final class CppUnit {

    /** An {@code #include} line. */
    static final class Include {
        /** The header as written, brackets or quotes included. */
        @NonNull final String target;
        final int offset;

        Include(@NonNull String target, int offset) {
            this.target = target;
            this.offset = offset;
        }

        boolean isSystem() {
            return target.startsWith("<");
        }

        /** The header without its brackets or quotes. */
        @NonNull
        String path() {
            return target.substring(1, target.length() - 1);
        }
    }

    /** A {@code using namespace std;} or a {@code using std::cout;}. */
    static final class Using {
        /** The namespace, or for a using-declaration the qualified name. */
        @NonNull final String name;
        final int offset;

        Using(@NonNull String name, int offset) {
            this.name = name;
            this.offset = offset;
        }
    }

    /** A pair of braces and what they are the body of. */
    static final class Region {
        enum Kind { FUNCTION, CLASS, NAMESPACE, ENUM }

        @NonNull final Kind kind;
        @Nullable final CppSymbol symbol;
        /** The scope names are looked up from inside the braces. */
        @NonNull final String scope;
        /** Offset of the opening brace. */
        final int start;
        /** Offset of the closing brace, or of where an unclosed body is taken to end. */
        final int end;
        /** Index of the opening brace among the tokens. */
        final int openToken;

        Region(@NonNull Kind kind, @Nullable CppSymbol symbol, @NonNull String scope,
               int start, int end, int openToken) {
            this.kind = kind;
            this.symbol = symbol;
            this.scope = scope;
            this.start = start;
            this.end = end;
            this.openToken = openToken;
        }
    }

    /** Symbols declared at file or namespace scope, in source order. */
    final List<CppSymbol> symbols = new ArrayList<>();
    /** Types and namespaces by qualified name, nested ones included. */
    final Map<String, List<CppSymbol>> byName = new HashMap<>();
    final List<Include> includes = new ArrayList<>();
    final List<Using> usingNamespaces = new ArrayList<>();
    final List<Using> usingDeclarations = new ArrayList<>();
    final List<Region> regions = new ArrayList<>();
    /** The file the text was read from, when it came from one. */
    @Nullable File file;

    void add(@NonNull CppSymbol symbol) {
        symbols.add(symbol);
        index(symbol);
    }

    void index(@NonNull CppSymbol symbol) {
        String key = symbol.qualifiedName();
        List<CppSymbol> list = byName.get(key);
        if (list == null) {
            list = new ArrayList<>(1);
            byName.put(key, list);
        }
        list.add(symbol);
    }

    @NonNull
    List<CppSymbol> find(@NonNull String qualifiedName) {
        List<CppSymbol> list = byName.get(qualifiedName);
        return list == null ? Collections.<CppSymbol>emptyList() : list;
    }

    /** The innermost braces around an offset, or null at file scope. */
    @Nullable
    Region regionAt(int offset) {
        Region best = null;
        for (Region r : regions) {
            if (r.start < offset && offset <= r.end && (best == null || r.start > best.start)) {
                best = r;
            }
        }
        return best;
    }

    /** The innermost braces of one kind around an offset. */
    @Nullable
    Region regionAt(int offset, @NonNull Region.Kind kind) {
        Region best = null;
        for (Region r : regions) {
            if (r.kind != kind) continue;
            if (r.start < offset && offset <= r.end && (best == null || r.start > best.start)) {
                best = r;
            }
        }
        return best;
    }
}
