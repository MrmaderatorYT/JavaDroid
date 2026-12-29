package com.ccs.javadroid.util.languages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.ccs.javadroid.util.SyntaxSlot;

import org.junit.Test;

/** Names coloured by the words around them, for the languages without a parser. */
public class WordRolesTest {

    private static SyntaxSlot role(String text, String word, boolean typed) {
        int at = text.indexOf(word);
        return WordRoles.of(text, at, at + word.length(), typed);
    }

    @Test
    public void printlnThroughSystem() {
        String line = "System.out.println(x)";
        assertEquals(SyntaxSlot.CLASS, role(line, "System", true));
        assertEquals(SyntaxSlot.STATIC_FIELD, role(line, "out", true));
        assertEquals(SyntaxSlot.METHOD_CALL, role(line, "println", true));
        assertNull(role(line, "x", true));
    }

    @Test
    public void declarationsAreNotCalls() {
        assertEquals(SyntaxSlot.METHOD_DECLARATION, role("def area(r: Double) = r", "area", false));
        assertEquals(SyntaxSlot.METHOD_DECLARATION, role("int area(int r) {", "area", true));
        assertEquals(SyntaxSlot.METHOD_CALL, role("return area(2)", "area", true));
        assertEquals("a parameterless Scala method", SyntaxSlot.METHOD_DECLARATION, role("def size = 1", "size", false));
        assertNull("a Groovy variable", role("def size = 1", "size", true));
    }
}
