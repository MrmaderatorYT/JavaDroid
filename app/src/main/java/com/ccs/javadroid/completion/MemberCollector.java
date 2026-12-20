package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The members reachable through a type: its own, and everything it inherits.
 *
 * <p>Each member is reported with the type arguments of the receiver applied,
 * so {@code get} on a {@code List<String>} returns {@code String}, and with
 * how far up the hierarchy it was found — which is what lets a class's own
 * methods be listed ahead of the ones every object has.</p>
 */
final class MemberCollector {

    /** Members of {@code java.lang.Object} sort after everything else. */
    static final int OBJECT_DEPTH = 100;

    /** A member as seen from a particular receiver type. */
    static final class Found {
        final TypeInfo.Member member;
        final TypeInfo owner;
        /** Return or field type, receiver's type arguments substituted. */
        final String type;
        final List<String> paramTypes;
        final int depth;

        Found(TypeInfo.Member member, TypeInfo owner, String type, List<String> paramTypes, int depth) {
            this.member = member;
            this.owner = owner;
            this.type = type;
            this.paramTypes = paramTypes;
            this.depth = depth;
        }
    }

    private static final TypeInfo ARRAY =
            new TypeInfo(TypeInfo.Kind.CLASS, "Array", "", Modifier.PUBLIC | Modifier.FINAL);

    private final TypeEnvironment env;
    private final List<Found> out = new ArrayList<>();
    private final Set<String> visited = new HashSet<>();
    private final Set<String> signatures = new HashSet<>();

    private MemberCollector(TypeEnvironment env) {
        this.env = env;
    }

    @NonNull
    static List<Found> collect(@NonNull TypeEnvironment env, @Nullable String type,
                               @NonNull TypeEnvironment.Scope scope) {
        MemberCollector collector = new MemberCollector(env);
        if (type != null && !type.isEmpty()) collector.walk(type, scope, 0, null, 0);
        return collector.out;
    }

    /**
     * @param depth how far from the receiver's own type this is, for ranking
     * @param hops  how many steps were taken to get here, to stop a cyclic hierarchy
     */
    private void walk(String typeText, TypeEnvironment.Scope scope, int depth,
                      @Nullable TypeInfo child, int hops) {
        if (hops > 24) return;
        String type = Types.upperBound(typeText);

        if (Types.isArray(type)) {
            TypeInfo.Member length = TypeInfo.Member.field("length", "int",
                    Modifier.PUBLIC | Modifier.FINAL);
            if (signatures.add(length.signatureKey())) {
                out.add(new Found(length, ARRAY, "int", length.paramTypes, depth));
            }
            walk("java.lang.Object", TypeEnvironment.Scope.QUALIFIED, OBJECT_DEPTH, null, hops + 1);
            return;
        }

        TypeInfo info = child == null
                ? env.resolve(type, scope)
                : env.resolveSupertype(child, type, scope);
        if (info == null || !visited.add(info.qualifiedName)) return;

        Map<String, String> bindings = null;
        if (!info.typeParameters.isEmpty()) {
            List<String> args = Types.typeArguments(type);
            if (args.size() == info.typeParameters.size()) {
                bindings = new HashMap<>();
                for (int i = 0; i < args.size(); i++) {
                    bindings.put(info.typeParameters.get(i), Types.upperBound(args.get(i)));
                }
            }
        }

        boolean isObject = "java.lang.Object".equals(info.qualifiedName);
        int memberDepth = isObject ? OBJECT_DEPTH : depth;
        for (TypeInfo.Member m : info.members) {
            // A constructor belongs to the class that declares it, not to its heirs.
            if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR && depth > 0) continue;
            if (!signatures.add(m.signatureKey())) continue;       // overridden further down
            List<String> params = m.paramTypes;
            if (bindings != null && !params.isEmpty()) {
                params = new ArrayList<>(params.size());
                for (String p : m.paramTypes) params.add(Types.substitute(p, bindings));
            }
            out.add(new Found(m, info, Types.substitute(m.type, bindings), params, memberDepth));
        }

        TypeEnvironment.Scope inner = TypeEnvironment.Scope.of(info);
        if (info.superType != null) {
            walk(Types.substitute(info.superType, bindings), inner, depth + 1, info, hops + 1);
        }
        for (String iface : info.interfaces) {
            walk(Types.substitute(iface, bindings), inner, depth + 1, info, hops + 1);
        }
        // Every reference type has Object's methods, interfaces included, and a
        // class that names no parent extends it implicitly.
        if (!isObject) {
            walk("java.lang.Object", TypeEnvironment.Scope.QUALIFIED, OBJECT_DEPTH, null, hops + 1);
        }
    }
}
