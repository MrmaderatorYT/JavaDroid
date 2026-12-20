package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Something a C or C++ program declares: a function, a variable, a type, a
 * macro, a namespace.
 *
 * <p>One class for all of them, because completion mostly treats them alike —
 * a name, where it lives, what it is — and the differences fit in a handful of
 * fields that the others leave empty. A class keeps its members in
 * {@link #members}; everything else is a leaf.</p>
 */
final class CppSymbol {

    enum Kind {
        VARIABLE, FUNCTION,
        /** A class, struct or union; {@link #classKey} says which. */
        CLASS,
        ENUM, ENUMERATOR, TYPEDEF, MACRO, NAMESPACE,
        /** A C++20 {@code concept}: a named constraint on template arguments. */
        CONCEPT
    }

    enum Access { PUBLIC, PROTECTED, PRIVATE }

    /** One parameter of a function or of a function-like macro. */
    static final class Param {
        @Nullable final CppType type;
        @NonNull final String name;
        /** The parameter as it reads in a signature. */
        @NonNull final String text;
        /** Offset of the name in the source, or -1. */
        final int offset;

        Param(@Nullable CppType type, @NonNull String name, @NonNull String text, int offset) {
            this.type = type;
            this.name = name;
            this.text = text;
            this.offset = offset;
        }
    }

    @NonNull final Kind kind;
    @NonNull final String name;
    /** Qualified name of the namespace or class the symbol is declared in; empty at file scope. */
    @NonNull String scope = "";
    /** A variable's type, a function's return type, what a typedef stands for, an enumerator's enum. */
    @Nullable CppType type;

    @NonNull List<Param> params = Collections.emptyList();
    boolean variadic;
    /** Tells a function-like macro from an object-like one. */
    boolean functionLike;

    @NonNull Access access = Access.PUBLIC;
    boolean isStatic;
    boolean isConstructor;
    boolean isDestructor;
    boolean deprecated;
    /** A function defined outside its class, {@code void Foo::bar() { }}. */
    boolean outOfLine;
    /** {@code static} at file scope: invisible to other source files. */
    boolean fileLocal;

    /** {@code struct}, {@code class} or {@code union}. */
    @NonNull String classKey = "";
    /** An {@code enum class}, whose enumerators need the enum's name. */
    boolean scopedEnum;
    /** A struct or enum without a tag: known through its typedef, or not nameable at all. */
    boolean anonymous;
    /** A template specialization; the primary template is the one that is looked up. */
    boolean specialization;
    @NonNull List<String> templateParams = Collections.emptyList();
    @NonNull List<CppType> bases = Collections.emptyList();
    @NonNull List<CppSymbol> members = Collections.emptyList();

    /** For a library symbol, the header that declares it, as an include writes it. */
    @Nullable String header;
    /** A macro's replacement text, shortened. */
    @Nullable String value;
    /** Offset of the name in its source text. */
    int offset = -1;
    /** Offsets of the braces of a body, or -1; an unclosed body ends at {@link Integer#MAX_VALUE}. */
    int bodyStart = -1;
    int bodyEnd = -1;

    CppSymbol(@NonNull Kind kind, @NonNull String name) {
        this.kind = kind;
        this.name = name;
    }

    @NonNull
    String qualifiedName() {
        return scope.isEmpty() ? name : scope + "::" + name;
    }

    boolean isType() {
        return kind == Kind.CLASS || kind == Kind.ENUM || kind == Kind.TYPEDEF;
    }

    boolean isOperator() {
        return kind == Kind.FUNCTION && name.startsWith("operator")
                && (name.length() == 8 || !CppLexer.isIdentPart(name.charAt(8)));
    }

    void addMember(@NonNull CppSymbol member) {
        if (members.isEmpty()) members = new ArrayList<>();
        members.add(member);
    }

    /** The parameter list as a signature shows it, parentheses included. */
    @NonNull
    String signature() {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < params.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(params.get(i).text);
        }
        if (variadic) sb.append(params.isEmpty() ? "..." : ", ...");
        return sb.append(')').toString();
    }

    @Override
    public String toString() {
        return kind + " " + qualifiedName();
    }
}
