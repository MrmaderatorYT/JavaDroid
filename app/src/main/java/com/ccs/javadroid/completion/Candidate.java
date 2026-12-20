package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * One suggestion: what to show, where it ranks, and what accepting it writes.
 *
 * <p>Plain data, with no editor in it. The engine produces these and a test
 * can read them; turning one into an edit is somebody else's job.</p>
 */
public final class Candidate {

    public enum Kind {
        LOCAL, PARAMETER, FIELD, ENUM_CONSTANT, METHOD, CONSTRUCTOR,
        CLASS, INTERFACE, ENUM, RECORD, ANNOTATION, PACKAGE,
        KEYWORD, TEMPLATE, POSTFIX, OVERRIDE, NAME, WORD,
        // Kinds the other languages add to Java's.
        /** A free function: C, C++, Kotlin top level. */
        FUNCTION,
        /** A preprocessor macro. */
        MACRO,
        STRUCT,
        NAMESPACE,
        /** A {@code typedef} or {@code using} alias. */
        TYPEDEF,
        /** A header file, inside an {@code #include}. */
        HEADER,
        /** A Kotlin {@code val}/{@code var} member, or a property of a build script. */
        PROPERTY,
        /** A configuration block of a build script, such as {@code android { }}. */
        BLOCK
    }

    /** How the thing named by {@link #importName} is brought into a file. */
    public enum ImportStyle {
        /** {@code import a.b.C;} */
        JAVA,
        /** {@code import a.b.C} */
        KOTLIN,
        /** {@code #include <header>} or {@code #include "header"}; the name carries its brackets. */
        C_INCLUDE
    }

    @NonNull public Kind kind;
    /** The text that is matched against what was typed, and shown first. */
    @NonNull public final String name;
    /**
     * Written and shown in front of the name, but not matched against the
     * typing: the {@code Assert.} of a static method offered by its own name.
     */
    @NonNull public String qualifier = "";
    /** Shown dimmed right after the name: a parameter list, or a package. */
    @NonNull public String tail = "";
    /** Shown on the right: a return type, a field type, a description. */
    @NonNull public String typeText = "";

    /** What replaces the typed prefix. Ignored when {@link #snippet} is set. */
    @NonNull public String insertText;
    /** How far back from the end of the inserted text the caret is left. */
    public int caretBack;
    /** A snippet body with tab stops, expanded instead of {@link #insertText}. */
    @Nullable public String snippet;
    /**
     * What to import when the suggestion is accepted: a qualified class name,
     * or for C and C++ the header as it is written in an include,
     * {@code <vector>} or {@code "util.h"}.
     */
    @Nullable public String importName;
    @NonNull public ImportStyle importStyle = ImportStyle.JAVA;
    /**
     * Where the replaced text starts when that is not the start of the prefix:
     * a postfix template rewrites the whole expression it was typed after.
     */
    public int replaceFrom = -1;
    /** Open the popup again after inserting — a package is only half a name. */
    public boolean reopen;
    /** A method: parentheses are added, unless some already follow. */
    public boolean call;
    /** The call takes arguments, so the caret belongs between the parentheses. */
    public boolean hasParameters;

    public boolean deprecated;
    public boolean isStatic;

    /** Coarse ranking band; higher is better. */
    public int tier;
    /** Fine ranking within a band; higher is better. */
    public int bonus;
    /** Distance up the hierarchy from the receiver's own type. */
    public int depth;
    @Nullable public CamelHumpMatcher.Match match;

    Candidate(@NonNull Kind kind, @NonNull String name) {
        this.kind = kind;
        this.name = name;
        this.insertText = name;
    }

    /** Whether the kind is some sort of type. */
    public boolean isType() {
        return kind == Kind.CLASS || kind == Kind.INTERFACE || kind == Kind.ENUM
                || kind == Kind.RECORD || kind == Kind.ANNOTATION
                || kind == Kind.STRUCT || kind == Kind.TYPEDEF;
    }

    /** Two candidates with the same key are the same suggestion found twice. */
    @NonNull
    String key() {
        if (isType()) return "T:" + (importName != null ? importName : name + tail);
        if (kind == Kind.METHOD || kind == Kind.CONSTRUCTOR || kind == Kind.FUNCTION) {
            return "M:" + qualifier + name + tail;
        }
        if (kind == Kind.TEMPLATE || kind == Kind.POSTFIX || kind == Kind.OVERRIDE) {
            return kind + ":" + name + tail;
        }
        return "N:" + name;
    }

    @Override
    public String toString() {
        return kind + " " + qualifier + name + tail + (typeText.isEmpty() ? "" : " : " + typeText);
    }
}
