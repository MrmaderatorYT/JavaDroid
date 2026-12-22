package com.ccs.javadroid.util.languages;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class OperatorTableTest {

    private final OperatorTable table = new OperatorTable(">>>=", ">>=", ">>", "->");

    @Test
    public void theLongestOneWins() {
        assertEquals(">>>=", table.at("a>>>=b", 1, 6));
        assertEquals(">>=", table.at("a>>=b", 1, 5));
        assertEquals("->", table.at("->", 0, 2));
    }

    @Test
    public void nothingPastTheLimitIsRead() {
        assertEquals(">>", table.at("a>>>=b", 1, 4));
        assertEquals(">", table.at("a>>", 2, 3));
    }

    @Test
    public void anythingElseIsACharacterOfItsOwn() {
        assertEquals("{", table.at("{->", 0, 3));
        assertEquals("-", table.at("-x", 0, 2));
        assertEquals("«", table.at("«", 0, 1));
    }
}
