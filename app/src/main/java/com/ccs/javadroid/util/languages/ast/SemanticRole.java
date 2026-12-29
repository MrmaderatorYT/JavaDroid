package com.ccs.javadroid.util.languages.ast;

import com.ccs.javadroid.util.SyntaxSlot;

/**
 * What a token *means*, as opposed to what it looks like. This is the part a
 * regex highlighter cannot produce: whether {@code foo} is a type, a method, a
 * field, a local or an unresolved name depends on the surrounding tree.
 */
public enum SemanticRole {

    KEYWORD(SyntaxSlot.KEYWORD, true, false),
    /** Class, interface, enum, record or annotation type name. */
    TYPE(SyntaxSlot.CLASS, false, false),
    /** The {@code T} of {@code class Box<T>}. */
    TYPE_PARAMETER(SyntaxSlot.TYPE_PARAMETER, false, false),
    /** Method or constructor where it is declared. */
    METHOD(SyntaxSlot.METHOD_DECLARATION, false, false),
    /** A call to a method, or a reference to one. */
    METHOD_CALL(SyntaxSlot.METHOD_CALL, false, false),
    /** Instance field. */
    FIELD(SyntaxSlot.FIELD, false, false),
    /** Static field or enum constant. */
    STATIC_FIELD(SyntaxSlot.STATIC_FIELD, false, true),
    /** Local variable declared in a block. */
    LOCAL(SyntaxSlot.LOCAL, false, false),
    /** Method, constructor, catch or lambda parameter. */
    PARAMETER(SyntaxSlot.PARAMETER, false, false),
    /** {@code @Annotation}, including the {@code @}. */
    ANNOTATION(SyntaxSlot.ANNOTATION, false, false),
    /** A {@code label:} target of {@code break}/{@code continue}. */
    LABEL(SyntaxSlot.METHOD_DECLARATION, false, true),
    STRING(SyntaxSlot.STRING, false, false),
    NUMBER(SyntaxSlot.NUMBER, false, false),
    COMMENT(SyntaxSlot.COMMENT, false, true),
    /** Javadoc — not italic, so tags stay legible. */
    DOC(SyntaxSlot.DOC, false, false),
    OPERATOR(SyntaxSlot.OPERATOR, false, false),
    /** An identifier the parser could not resolve to anything more specific. */
    PLAIN(SyntaxSlot.LOCAL, false, false);

    /** Which colour of the theme it takes. */
    public final SyntaxSlot slot;
    public final boolean bold;
    public final boolean italic;

    SemanticRole(SyntaxSlot slot, boolean bold, boolean italic) {
        this.slot = slot;
        this.bold = bold;
        this.italic = italic;
    }

    /** The role a token starts with, before the parser refines it. */
    static SemanticRole defaultFor(JavaToken.Kind kind) {
        switch (kind) {
            case KEYWORD:       return KEYWORD;
            case NUMBER:        return NUMBER;
            case STRING:
            case TEXT_BLOCK:
            case CHAR:          return STRING;
            case LINE_COMMENT:
            case BLOCK_COMMENT: return COMMENT;
            case JAVADOC:       return DOC;
            case OPERATOR:
            case AT:            return OPERATOR;
            case IDENTIFIER:
            default:            return PLAIN;
        }
    }
}
