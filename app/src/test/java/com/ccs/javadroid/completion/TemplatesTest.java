package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TemplatesTest {

    @Test
    public void aRepeatedPlaceholderKeepsItsDefaultOnlyOnce() {
        assertEquals("for (int ${1:i} = 0; $1 < $2; $1++) {\n    $0\n}",
                Templates.forEditor("for (int ${1:i} = 0; ${1:i} < $2; ${1:i}++) {\n    $0\n}"));
    }

    @Test
    public void distinctPlaceholdersAndEscapesAreLeftAlone() {
        String body = "${1:String} ${2:value} = \\${not} + \"\\\\\";$0";
        assertEquals(body, Templates.forEditor(body));
    }

    @Test
    public void nestedPlaceholdersAreCopiedWhole() {
        assertEquals("${1:a ${2:b}} $1 $2", Templates.forEditor("${1:a ${2:b}} ${1:a ${2:b}} ${2:b}"));
    }

    @Test
    public void everyTemplateStillParsesTheSameWayInShape() {
        // Nothing breaks on what the engine itself produces.
        assertEquals("System.out.println(\"${1:value} = \" + $1);$0",
                Templates.forEditor("System.out.println(\"${1:value} = \" + ${1:value});$0"));
        assertEquals("unterminated ${1:x", Templates.forEditor("unterminated ${1:x"));
    }
}
