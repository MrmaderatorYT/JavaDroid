package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One class, interface, enum, record or annotation — wherever it came from.
 *
 * <p>The buffer being edited, a file elsewhere in the project, a class in a
 * dependency jar and a class loaded in this process all answer the same
 * questions here: what is it called, what does it extend, what does it have.
 * Everything downstream is written once against this, instead of once per
 * place a class can live.</p>
 */
final class TypeInfo {

    enum Kind { CLASS, INTERFACE, ENUM, RECORD, ANNOTATION }

    /** One method, field, constructor or enum constant. */
    static final class Member {
        enum Kind { METHOD, FIELD, CONSTRUCTOR, ENUM_CONSTANT }

        final Kind kind;
        final String name;
        /** Return type of a method, type of a field; as written in the declaration. */
        final String type;
        final List<String> paramTypes;
        final List<String> paramNames;
        /** {@link Modifier} bits. */
        final int modifiers;
        final boolean varargs;
        boolean deprecated;

        Member(Kind kind, String name, String type, List<String> paramTypes,
               List<String> paramNames, int modifiers, boolean varargs) {
            this.kind = kind;
            this.name = name;
            this.type = type == null ? "" : type;
            this.paramTypes = paramTypes == null ? Collections.<String>emptyList() : paramTypes;
            this.paramNames = paramNames == null ? Collections.<String>emptyList() : paramNames;
            this.modifiers = modifiers;
            this.varargs = varargs;
        }

        static Member field(String name, String type, int modifiers) {
            return new Member(Kind.FIELD, name, type, null, null, modifiers, false);
        }

        boolean isStatic() { return Modifier.isStatic(modifiers); }
        boolean isPublic() { return Modifier.isPublic(modifiers); }
        boolean isPrivate() { return Modifier.isPrivate(modifiers); }
        boolean isProtected() { return Modifier.isProtected(modifiers); }
        boolean isAbstract() { return Modifier.isAbstract(modifiers); }
        boolean isFinal() { return Modifier.isFinal(modifiers); }
        boolean isMethod() { return kind == Kind.METHOD; }
        boolean isField() { return kind == Kind.FIELD || kind == Kind.ENUM_CONSTANT; }

        /**
         * Identity for "is this the same member, seen again higher up".
         *
         * <p>Parameter types are compared by their last name segment, because
         * the same parameter reads {@code String} in a source file and
         * {@code java.lang.String} in a class file, and an override has to be
         * recognised across the two.</p>
         */
        String signatureKey() {
            if (kind == Kind.FIELD || kind == Kind.ENUM_CONSTANT) return "f:" + name;
            StringBuilder sb = new StringBuilder(kind == Kind.CONSTRUCTOR ? "c:" : "m:");
            sb.append(name).append('(');
            for (int i = 0; i < paramTypes.size(); i++) {
                if (i > 0) sb.append(',');
                String p = paramTypes.get(i);
                sb.append(Types.simpleName(Types.erasure(p)));
                if (p.endsWith("[]")) sb.append("[]");
            }
            return sb.append(')').toString();
        }
    }

    final Kind kind;
    /** Dotted, nested types included: {@code java.util.Map.Entry}. */
    final String qualifiedName;
    final String simpleName;
    final String packageName;
    final int modifiers;
    final List<String> typeParameters = new ArrayList<>();
    /** As written; resolved against {@link #imports} when it is followed. */
    @Nullable String superType;
    final List<String> interfaces = new ArrayList<>();
    final List<Member> members = new ArrayList<>();
    /** Simple names of the types declared directly inside this one. */
    final List<String> nestedTypes = new ArrayList<>();
    /**
     * Imports of the file that declares the type, for resolving the names its
     * signatures use. Null when the names are already fully qualified, as they
     * are for anything read from a class file.
     */
    @Nullable List<String> imports;
    /** Qualified name of the enclosing type, or null for a top-level one. */
    @Nullable String outerName;
    boolean deprecated;

    TypeInfo(Kind kind, String qualifiedName, String packageName, int modifiers) {
        this.kind = kind;
        this.qualifiedName = qualifiedName;
        this.simpleName = Types.simpleName(qualifiedName);
        this.packageName = packageName == null ? "" : packageName;
        this.modifiers = modifiers;
    }

    boolean isInterface() { return kind == Kind.INTERFACE || kind == Kind.ANNOTATION; }
    boolean isAbstract() { return Modifier.isAbstract(modifiers) || isInterface(); }
    boolean isPublic() { return Modifier.isPublic(modifiers); }

    /** Whether the type declares, itself, a member with this signature. */
    boolean declares(@NonNull String signatureKey) {
        for (Member m : members) {
            if (m.signatureKey().equals(signatureKey)) return true;
        }
        return false;
    }

    @Override
    public String toString() {
        return kind + " " + qualifiedName;
    }
}
