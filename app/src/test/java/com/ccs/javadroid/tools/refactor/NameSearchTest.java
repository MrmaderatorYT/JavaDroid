package com.ccs.javadroid.tools.refactor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NameSearchTest {

    private static String mark(String text, boolean kotlin) {
        StringBuilder out = new StringBuilder(text);
        java.util.List<Integer> hits = NameSearch.find(text, "name", kotlin);
        for (int i = hits.size() - 1; i >= 0; i--) out.replace(hits.get(i), hits.get(i) + 4, "#");
        return out.toString();
    }

    @Test public void templatesAreCodeAndTheRestOfAStringIsNot() {
        assertEquals("val # = \"name $# ${#.length + \"name\"} \\$name\"",
                mark("val name = \"name $name ${name.length + \"name\"} \\$name\"", true));
        assertEquals("\"\"\"name \" $# \"\"\" + #", mark("\"\"\"name \" $name \"\"\" + name", true));
        assertEquals("\"$name\" + #", mark("\"$name\" + name", false));
    }

    @Test public void commentsNestInKotlinOnly() {
        assertEquals("/* /* name */ name */ #", mark("/* /* name */ name */ name", true));
        assertEquals("/* /* name */ # */", mark("/* /* name */ name */", false));
        assertEquals("# // name\n'\\'' + #", mark("name // name\n'\\'' + name", false));
    }

    @Test public void onlyWholeWords() {
        assertEquals("names $name name1 my_name #", mark("names $name name1 my_name name", false));
    }

    @Test public void contextualKeywordsAreNames() {
        assertTrue(NameSearch.isIdentifier("record") && NameSearch.isIdentifier("with"));
        assertFalse(NameSearch.isIdentifier("class") || NameSearch.isIdentifier("1a")
                || NameSearch.isIdentifier("a-b") || NameSearch.isIdentifier(""));
    }
}
