package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A type as it is written at one place in a program: {@code const Foo*},
 * {@code std::vector<int>&}, {@code auto}.
 *
 * <p>This is the use of a type, not its declaration. It keeps just enough
 * shape for completion to follow an expression from one member to the next:
 * the name, the template arguments that an element type flows through, and how
 * many pointers stand between the value and the object.</p>
 */
final class CppType {

    /** The name as written, qualifiers included; {@code unsigned long} is one name. */
    @NonNull final String name;
    @NonNull List<CppType> args = Collections.emptyList();
    /** For {@code A<X>::name}, the {@code A<X>} whose arguments the name depends on. */
    @Nullable CppType outer;
    /** Levels of pointer; an array counts as one. */
    int pointers;
    boolean reference;
    boolean isConst;

    CppType(@NonNull String name) {
        this.name = name;
    }

    @NonNull
    static CppType of(@NonNull String name, CppType... args) {
        CppType t = new CppType(name);
        if (args.length > 0) {
            t.args = new ArrayList<>(args.length);
            Collections.addAll(t.args, args);
        }
        return t;
    }

    boolean isAuto() {
        return name.equals("auto") || name.equals("decltype");
    }

    /** The last segment of the name: {@code vector} of {@code std::vector}. */
    @NonNull
    String baseName() {
        int at = name.lastIndexOf("::");
        return at < 0 ? name : name.substring(at + 2);
    }

    @NonNull
    CppType copy() {
        CppType t = new CppType(name);
        t.args = args;
        t.outer = outer;
        t.pointers = pointers;
        t.reference = reference;
        t.isConst = isConst;
        return t;
    }

    /** The same type with {@code delta} more levels of pointer; never below none. */
    @NonNull
    CppType pointer(int delta) {
        CppType t = copy();
        t.pointers = Math.max(0, pointers + delta);
        t.reference = false;
        return t;
    }

    /**
     * Replaces template parameters with what they are bound to.
     *
     * <p>{@code T&} with {@code T} bound to {@code Foo*} is {@code Foo*&}: the
     * pointers of the use and of the argument add up.</p>
     */
    @NonNull
    CppType substitute(@Nullable Map<String, CppType> bindings) {
        if (bindings == null || bindings.isEmpty()) return this;
        if (outer == null && args.isEmpty()) {
            CppType bound = bindings.get(name);
            if (bound != null) {
                CppType t = bound.copy();
                t.pointers += pointers;
                t.reference = reference || bound.reference;
                t.isConst = isConst || bound.isConst;
                return t;
            }
            return this;
        }
        CppType t = copy();
        if (outer != null) t.outer = outer.substitute(bindings);
        if (!args.isEmpty()) {
            List<CppType> replaced = new ArrayList<>(args.size());
            for (CppType a : args) replaced.add(a.substitute(bindings));
            t.args = replaced;
        }
        return t;
    }

    /** The type as a reader expects to see it. */
    @NonNull
    String display() {
        StringBuilder sb = new StringBuilder();
        if (isConst) sb.append("const ");
        appendCore(sb);
        for (int i = 0; i < pointers; i++) sb.append('*');
        if (reference) sb.append('&');
        return sb.toString();
    }

    private void appendCore(StringBuilder sb) {
        if (outer != null) {
            outer.appendCore(sb);
            sb.append("::");
        }
        // A name made absolute while binding template arguments reads without its "::".
        sb.append(name.startsWith("::") ? name.substring(2) : name);
        if (!args.isEmpty()) {
            sb.append('<');
            for (int i = 0; i < args.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(args.get(i).display());
            }
            sb.append('>');
        }
    }

    @Override
    public String toString() {
        return display();
    }
}
