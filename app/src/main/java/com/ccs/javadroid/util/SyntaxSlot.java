package com.ccs.javadroid.util;

import io.github.rosemoe.sora.widget.schemes.EditorColorScheme;

/**
 * Everything in source code that can have a colour of its own.
 *
 * <p>The editor library knows about sixty colours and none of them tells a
 * method's declaration from a call to it, or a number from a string. IntelliJ
 * IDEA does tell them apart, and that is most of why its code looks calm: a call
 * is ordinary text and only the declaration stands out. The slots missing from
 * the library get numbers above its own; its scheme stores whatever number it
 * is given.</p>
 */
public enum SyntaxSlot {

    KEYWORD(EditorColorScheme.KEYWORD),
    /** The name of a class, interface, enum or record, wherever it appears. */
    CLASS(EditorColorScheme.IDENTIFIER_NAME),
    TYPE_PARAMETER(1001),
    METHOD_DECLARATION(EditorColorScheme.FUNCTION_NAME),
    METHOD_CALL(1002),
    FIELD(EditorColorScheme.IDENTIFIER_VAR),
    /** A static field or a constant: the {@code out} of {@code System.out}. */
    STATIC_FIELD(1003),
    PARAMETER(1004),
    LOCAL(1005),
    STRING(EditorColorScheme.LITERAL),
    NUMBER(1006),
    COMMENT(EditorColorScheme.COMMENT),
    DOC(1007),
    ANNOTATION(EditorColorScheme.ANNOTATION),
    OPERATOR(EditorColorScheme.OPERATOR),
    /** An XML or HTML element. */
    TAG(EditorColorScheme.HTML_TAG),
    /** The attribute of an element. */
    ATTRIBUTE(1008),
    /** A name with a value: a JSON key, a property of a build script. */
    KEY(1009);

    /** Where the colour is kept in {@link EditorColorScheme}. */
    public final int colorId;

    SyntaxSlot(int colorId) {
        this.colorId = colorId;
    }
}
