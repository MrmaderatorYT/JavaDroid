package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.util.languages.ast.JavaLexer;
import com.ccs.javadroid.util.languages.ast.JavaToken;

import java.util.ArrayList;
import java.util.List;

/**
 * What the code around the caret is, as far as completion needs to know.
 *
 * <p>The same three letters call for different lists depending on where they
 * are typed: after a dot they name a member, after {@code new} a class, after
 * a type they are a new variable's name and nothing that exists should be
 * offered at all. This is the answer to "where am I", worked out once from the
 * tokens before the caret, so that every provider is asked only where its
 * suggestions make sense.</p>
 */
final class CaretContext {

    enum Kind {
        /** Inside a comment, a string or a number, or naming a new type: offer nothing. */
        NONE,
        /** After {@code receiver.} */
        MEMBER,
        /** After {@code receiver::} */
        METHOD_REFERENCE,
        /** After {@code new} */
        NEW,
        /** After {@code @} */
        ANNOTATION,
        /** Inside an {@code import} statement. */
        IMPORT,
        /** Where only a type can be written: after {@code extends}, {@code throws}, … */
        TYPE_ONLY,
        /** The name of a variable, field or parameter being declared. */
        NAME,
        /** A statement or expression inside a method body. */
        CODE,
        /** Directly inside a class body, between its members. */
        CLASS_BODY,
        /** Outside every type. */
        TOP_LEVEL
    }

    /** A local variable or parameter visible at the caret. */
    static final class Variable {
        final String name;
        /** Declared type, {@code var}, or null for an untyped lambda parameter. */
        @Nullable final String type;
        final boolean parameter;
        /** First token of the initializer, or -1. */
        final int initFrom;
        /** True when the initializer is the iterable of an enhanced {@code for}. */
        final boolean elementOfInit;

        Variable(String name, @Nullable String type, boolean parameter, int initFrom,
                 boolean elementOfInit) {
            this.name = name;
            this.type = type;
            this.parameter = parameter;
            this.initFrom = initFrom;
            this.elementOfInit = elementOfInit;
        }
    }

    /** A type whose body encloses the caret. */
    static final class Enclosing {
        /** Qualified name of a declared type, or null for an anonymous class. */
        @Nullable final String qualifiedName;
        /** What an anonymous class extends or implements, as written. */
        @Nullable final String anonymousSuper;

        Enclosing(@Nullable String qualifiedName, @Nullable String anonymousSuper) {
            this.qualifiedName = qualifiedName;
            this.anonymousSuper = anonymousSuper;
        }
    }

    Kind kind = Kind.NONE;
    /** The identifier characters typed so far, up to the caret. */
    String prefix = "";
    /** Offset of the first character of {@link #prefix}. */
    int prefixStart;
    /** Identifier characters that follow the caret, replaced when Tab accepts. */
    int suffixLength;

    /** Comment-free tokens of the buffer. */
    List<JavaToken> tokens = new ArrayList<>();
    /** Index of the last token before the prefix, or -1. */
    int prev = -1;

    /** MEMBER / METHOD_REFERENCE: tokens {@code [receiverFrom, receiverTo)} are the receiver. */
    int receiverFrom = -1;
    int receiverTo = -1;

    /** IMPORT: the dotted name before the last dot, and whether it is a static import. */
    String importQualifier = "";
    boolean importStatic;

    /** NAME: the type of what is being named. */
    @Nullable String declaredType;

    /** Innermost last. */
    final List<Variable> variables = new ArrayList<>();
    /** Outermost first. */
    final List<Enclosing> enclosing = new ArrayList<>();
    /** Inside a static method or static initializer. */
    boolean staticContext;
    /** The prefix begins a statement rather than continuing an expression. */
    boolean statementStart;
    /** The token before the prefix closes a block, so {@code else}/{@code catch} may follow. */
    boolean afterBlock;
    /** A class header is being written: only {@code extends}/{@code implements} fit. */
    boolean inTypeHeader;
    /** Return type of the enclosing method, when known. */
    @Nullable String methodReturnType;
    /** The variable being assigned to, when the caret follows {@code name =}. */
    @Nullable String assignedVariable;
    /** The caret follows {@code return}. */
    boolean afterReturn;

    @Nullable
    Variable variable(@NonNull String name) {
        for (int i = variables.size() - 1; i >= 0; i--) {
            if (variables.get(i).name.equals(name)) return variables.get(i);
        }
        return null;
    }

    /** Qualified name of the innermost declared type around the caret, or null. */
    @Nullable
    String innermostTypeName() {
        for (int i = enclosing.size() - 1; i >= 0; i--) {
            if (enclosing.get(i).qualifiedName != null) return enclosing.get(i).qualifiedName;
        }
        return null;
    }

    // ── Analysis ────────────────────────────────────────────────────────────

    /** Lexes {@code source} and describes the position {@code caret}. */
    @NonNull
    static CaretContext analyze(@NonNull CharSequence source, int caret) {
        List<JavaToken> all = new JavaLexer(source).tokenize();
        CaretContext ctx = new CaretContext();
        ctx.prefixStart = caret;

        boolean inert = false;
        List<JavaToken> code = new ArrayList<>(all.size());
        for (JavaToken tok : all) {
            if (!inert && tok.start < caret && insideLiteral(tok, caret)) inert = true;
            if (tok.kind == JavaToken.Kind.LINE_COMMENT || tok.kind == JavaToken.Kind.BLOCK_COMMENT
                    || tok.kind == JavaToken.Kind.JAVADOC) {
                continue;
            }
            code.add(tok);
        }
        ctx.tokens = code;
        if (inert) return ctx;
        try {
            new ScopeAnalyzer(ctx, caret).run();
        } catch (RuntimeException broken) {
            // Code too unfinished to place the caret in. Offering nothing is
            // better than offering the wrong list.
            ctx.kind = Kind.NONE;
        }
        return ctx;
    }

    /** Whether the caret sits inside a comment, a string, a character or a number. */
    private static boolean insideLiteral(JavaToken tok, int caret) {
        switch (tok.kind) {
            case LINE_COMMENT:
                return caret <= tok.end;
            case BLOCK_COMMENT:
            case JAVADOC:
                return caret < tok.end || (caret == tok.end && !tok.text.endsWith("*/"));
            case STRING:
                return caret < tok.end || (caret == tok.end
                        && (tok.text.length() < 2 || !tok.text.endsWith("\"")));
            case TEXT_BLOCK:
                return caret < tok.end || (caret == tok.end
                        && (tok.text.length() < 6 || !tok.text.endsWith("\"\"\"")));
            case CHAR:
                return caret < tok.end || (caret == tok.end
                        && (tok.text.length() < 2 || !tok.text.endsWith("'")));
            case NUMBER:
                return caret <= tok.end;
            default:
                return false;
        }
    }
}
