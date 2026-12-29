package com.ccs.javadroid.learn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class LessonSearchTest {

    private static Lesson lesson(String id, String markdown) {
        List<LessonBlock> blocks = LessonMarkdown.parse("# " + id + "\n\n" + markdown).blocks;
        return new Lesson(id, id, id, blocks, blocks);
    }

    private static List<String> find(String query, Lesson... lessons) {
        List<String> found = new ArrayList<>();
        for (LessonSearch.Hit hit : new LessonSearch(List.of(lessons), CourseRegistry.LANG_UK)
                .find(LessonSearch.words(query))) {
            found.add(hit.lesson.id + ":" + hit.block);
        }
        return found;
    }

    private static boolean has(String text, String query) {
        return LessonSearch.containsAll(text, LessonSearch.words(query));
    }

    @Test
    public void wordsAreFoundFromTheirBeginning() {
        assertTrue(has("Оголосіть поле volatile", "VOLAT"));
        assertTrue(has("throw new ArithmeticException()", "exception"));
        assertTrue(has("throw new ArithmeticException()", "arithmeticexception"));
        assertFalse(has("System.out.println(x)", "int"));
        assertTrue(has("list.stream().map(x -> x)", ".map ->"));
        assertTrue(has("п’ять потоків", "п'ять"));
        assertFalse(has("перший потік", "перший другий"));
        assertFalse(has("ab", "abc"));
    }

    @Test
    public void aHeadingWinsOverAnEarlierMentionAndFrequentLessonsComeFirst() {
        Lesson once = lesson("once", "Слово deadlock.\n");
        Lesson often = lesson("often",
                "Про deadlock далі.\n\n## Що таке deadlock\n\nОсь **dead**`lock`: deadlock.\n");
        assertEquals(List.of("often:1", "once:0"), find("deadlock", once, often));
        assertEquals(List.of(), find("livelock", once, often));
        assertEquals(List.of(), find("  ", once, often));
    }

    @Test
    public void markupIsNotPartOfTheText() {
        assertEquals(List.of("a:0"), find("метод run", lesson("a", "Це **метод** `run`.\n")));
    }

    @Test
    public void theSnippetShowsTheWordEvenFarInTheText() {
        String text = "слово ".repeat(40) + "volatile\n  і ще " + "трохи ".repeat(40);
        String snippet = LessonSearch.snippet(text, LessonSearch.words("volatile"));
        assertTrue(snippet, snippet.startsWith("… слово") && snippet.endsWith("…"));
        assertTrue(snippet, snippet.contains("volatile і ще"));
        assertEquals("volatile", LessonSearch.snippet("volatile", LessonSearch.words("vol")));
        String longWord = "x".repeat(60) + "Volatile";
        assertTrue(LessonSearch.snippet(longWord, LessonSearch.words("volatile"))
                .contains("Volatile"));
    }
}
