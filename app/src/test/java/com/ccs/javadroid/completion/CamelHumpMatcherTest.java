package com.ccs.javadroid.completion;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** What counts as "the user means this name", and how good a guess it is. */
public class CamelHumpMatcherTest {

    private static CamelHumpMatcher.Match match(String typed, String name) {
        return new CamelHumpMatcher(typed).match(name);
    }

    @Test
    public void aPrefixMatchesWhateverItsCase() {
        assertNotNull(match("get", "getName"));
        assertNotNull(match("str", "String"));
        assertNotNull(match("string", "StringBuilder"));
    }

    @Test
    public void capitalsPickOutTheHumps() {
        CamelHumpMatcher.Match m = match("gUN", "getUserName");
        assertNotNull(m);
        assertTrue(m.fromStart);
        assertArrayEquals(new int[] {0, 3, 7}, m.positions);
        assertNotNull(match("NPE", "NullPointerException"));
        assertNotNull(match("SB", "StringBuilder"));
        assertNotNull(match("StrBu", "StringBuilder"));
    }

    @Test
    public void aTypedCapitalNeverMatchesALowercaseLetter() {
        // "gN" asks for a hump named N; "gnome" has none.
        assertNull(match("gN", "gnome"));
        assertNull(match("gUN", "gunner"));
    }

    @Test
    public void theMiddleOfANameMatchesOnlyAtAHump() {
        CamelHumpMatcher.Match m = match("Name", "getUserName");
        assertNotNull(m);
        assertFalse(m.fromStart);
        assertArrayEquals(new int[] {7, 8, 9, 10}, m.positions);
        assertNotNull(match("name", "getUserName"));
        assertNull("mid-word letters are noise, not a match", match("ame", "getUserName"));
        assertNull(match("ser", "getUserName"));
    }

    @Test
    public void constantsMatchByTheirWords() {
        assertNotNull(match("MV", "MAX_VALUE"));
        assertNotNull(match("value", "MAX_VALUE"));
    }

    @Test
    public void somethingUnrelatedDoesNotMatch() {
        assertNull(match("xyz", "getUserName"));
        assertNull(match("getUserNameAndMore", "getUserName"));
    }

    @Test
    public void aPlainPrefixBeatsHumpsAndHumpsBeatTheMiddle() {
        int prefix = match("sub", "substring").quality;
        int humps = match("sS", "subSequence").quality;
        int middle = match("sub", "isSubclass").quality;
        assertTrue(prefix > middle);
        assertTrue(humps > middle);
        assertTrue("same case is the better prefix",
                match("list", "listOf").quality > match("list", "ListIterator").quality);
    }

    @Test
    public void nothingTypedMatchesEverything() {
        CamelHumpMatcher empty = new CamelHumpMatcher("");
        assertTrue(empty.isEmpty());
        assertNotNull(empty.match("anything"));
    }

    @Test
    public void theQuickCheckNeverTurnsAwayAMatch() {
        String[] names = {"StringBuilder", "NullPointerException", "R", "x_y", "Map2", "\u0130con", "\u212Aelvin", "Об'єкт"};
        String[] typed = {"", "sb", "SB", "NPE", "x_", "m2", "icon", "kel", "об", "r", "bui"};
        for (String name : names) {
            for (String text : typed) {
                CamelHumpMatcher matcher = new CamelHumpMatcher(text);
                if (matcher.match(name) != null) {
                    org.junit.Assert.assertTrue(text + " in " + name, matcher.mayMatch(CamelHumpMatcher.letters(name)));
                }
            }
        }
        org.junit.Assert.assertFalse(new CamelHumpMatcher("sq").mayMatch(CamelHumpMatcher.letters("StringBuilder")));
    }
}
