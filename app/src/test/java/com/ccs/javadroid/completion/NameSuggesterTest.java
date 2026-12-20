package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

/** Names proposed for a variable, from the type it is declared with. */
public class NameSuggesterTest {

    @Test
    public void aClassNameGivesItselfAndItsLastWords() {
        assertEquals(Arrays.asList("stringBuilder", "builder"), NameSuggester.suggest("StringBuilder"));
        assertEquals(Arrays.asList("user"), NameSuggester.suggest("User"));
    }

    @Test
    public void aCollectionIsNamedAfterWhatItHolds() {
        assertEquals(Arrays.asList("users", "userList", "list"), NameSuggester.suggest("List<User>"));
        assertTrue(NameSuggester.suggest("String[]").contains("strings"));
    }

    @Test
    public void pluralsFollowTheSpelling() {
        assertEquals("boxes", NameSuggester.plural("box"));
        assertEquals("entries", NameSuggester.plural("entry"));
        assertEquals("keys", NameSuggester.plural("key"));
    }

    @Test
    public void aNameIsNeverAKeyword() {
        for (String name : NameSuggester.suggest("Class")) {
            assertTrue(name, !name.equals("class"));
        }
    }
}
