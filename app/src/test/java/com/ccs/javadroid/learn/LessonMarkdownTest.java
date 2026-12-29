package com.ccs.javadroid.learn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.List;

public class LessonMarkdownTest {

    private static List<LessonBlock> blocks(String... lines) {
        return LessonMarkdown.parse("# Title\n\n" + String.join("\n", lines) + "\n").blocks;
    }

    @Test
    public void readsTitleAndPlainBlocks() {
        LessonMarkdown.Document lesson = LessonMarkdown.parse(
                "# Title\n\nFirst line\nsecond line.\n\n## Part\n\n- one\n- two\n");
        assertEquals("Title", lesson.title);
        assertEquals(3, lesson.blocks.size());
        assertEquals(LessonBlock.PARAGRAPH, lesson.blocks.get(0).type);
        assertEquals("First line second line.", lesson.blocks.get(0).text);
        assertEquals(LessonBlock.HEADING, lesson.blocks.get(1).type);
        assertEquals("one\ntwo", lesson.blocks.get(2).text);
    }

    @Test
    public void codeFlagsChooseEngineAndExpectation() {
        List<LessonBlock> blocks = blocks(
                "```java run jvm", "System.out.println(1);", "```",
                "```output", "1", "```", "",
                "```java run throws", "throw new Error();", "```", "",
                "```java compile-fail", "int x = \"a\";", "```", "",
                "```java", "int shown;", "```");
        LessonBlock jvm = blocks.get(0);
        assertTrue(jvm.isRunnable());
        assertEquals(LessonBlock.ENGINE_JVM, jvm.engine);
        assertEquals("1", jvm.output);
        assertTrue(jvm.outputExact);
        assertEquals(LessonBlock.EXPECT_THROWS, blocks.get(1).expectation);
        assertEquals(LessonBlock.ENGINE_ART, blocks.get(1).engine);
        assertEquals(LessonBlock.EXPECT_COMPILE_FAIL, blocks.get(2).expectation);
        assertFalse(blocks.get(3).isRunnable());
    }

    @Test
    public void readsQuiz() {
        LessonQuiz quiz = blocks(":::quiz", "How many?", "- [ ] 1", "- [x] 2", "- [x] two",
                "! Because.", ":::").get(0).quiz;
        assertEquals("How many?", quiz.question);
        assertEquals(3, quiz.options.size());
        assertTrue(quiz.isMultipleChoice());
        assertEquals("Because.", quiz.explanation);
    }

    @Test
    public void unknownFlagIsAnErrorWithALineNumber() {
        try {
            blocks("```java rnu", "int x;", "```");
            fail("a typo in a flag must not pass silently");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("3"));
        }
    }

    @Test
    public void inlineMarkup() {
        InlineMarkup markup = InlineMarkup.parse("a **b `c*d`** *e* and 2 * 3 * 4");
        assertEquals("a b c*d e and 2 * 3 * 4", markup.text);
        assertEquals(3, markup.spans.size());
        assertEquals("`", InlineMarkup.parse("`").text);
    }

    @Test
    public void exerciseComparesOutputWithoutTrailingSpace() {
        LessonExercise exercise = new LessonExercise("t", List.of(), List.of(), "", "",
                "1\n2\n3", LessonBlock.ENGINE_ART);
        assertTrue(exercise.accepts("1  \r\n2\r\n3\n\n"));
        assertNull(exercise.firstDifference("1  \r\n2\r\n3\n\n"));

        assertFalse(exercise.accepts("1\n5\n3"));
        LessonExercise.Difference wrong = exercise.firstDifference("1\n5\n3");
        assertEquals(2, wrong.line);
        assertEquals("2", wrong.expected);
        assertEquals("5", wrong.actual);

        assertNull(exercise.firstDifference("1\n2").actual);
        assertNull(exercise.firstDifference("1\n2\n3\n4").expected);
        assertEquals(1, exercise.firstDifference("").line);
    }

    @Test
    public void runOutputKeepsOnlyTheEndOfAnEndlessProgram() {
        RunOutput output = new RunOutput();
        for (int i = 0; i < 100_000; i++) output.append("line " + i + "\n");
        assertTrue(output.isTrimmed());
        assertTrue(output.toString().length() <= RunOutput.LIMIT * 2);
        assertTrue(output.toString().endsWith("line 99999\n"));
        output.set("done");
        assertFalse(output.isTrimmed());
    }

    @Test
    public void artTraceShowsOnlyTheReadersProgram() {
        assertEquals("before\n"
                + "Exception in thread \"main\" java.lang.IllegalStateException: outer\n"
                + "\tat Main.main(Main.java:5)\n"
                + "Caused by: java.lang.RuntimeException: inner\n"
                + "\tat Main.f(Main.java:9)\n"
                + "\t... 1 more\n", LessonConsole.tidy("Execution Exception:\nbefore\n"
                + "java.lang.reflect.InvocationTargetException\n"
                + "\tat java.lang.reflect.Method.invoke(Native Method)\n"
                + "\tat com.ccs.javadroid.tools.compilers.DexRunner.runDexMain(DexRunner.java:189)\n"
                + "\tat java.lang.Thread.run(Thread.java:1012)\n"
                + "Caused by: java.lang.IllegalStateException: outer\n"
                + "\tat Main.main(Main.java:5)\n"
                + "\t... 3 more\n"
                + "Caused by: java.lang.RuntimeException: inner\n"
                + "\tat Main.f(Main.java:9)\n"
                + "\t... 4 more\n"));
    }

    @Test
    public void jvmTraceShowsOnlyTheReadersProgram() {
        String tidy = LessonConsole.tidy("Exception in thread \"main\" java.lang.Error: x\n"
                + "\tat Main.main(Main.java:3)\n"
                + "\tat java.base/jdk.internal.reflect.DirectMethodHandleAccessor.invoke(D.java:103)\n"
                + "\tat java.base/java.lang.reflect.Method.invoke(Method.java:580)\n"
                + "\tat com.ccs.javadroid.javase.bootstrap.JavaSeBootstrap.runMain(JavaSeBootstrap.java:180)\n"
                + "\tat com.ccs.javadroid.javase.bootstrap.JavaSeBootstrap.main(JavaSeBootstrap.java:43)\n"
                + "after");
        assertEquals("Exception in thread \"main\" java.lang.Error: x\n"
                + "\tat Main.main(Main.java:3)\nafter", tidy);
        assertTrue(LessonConsole.isError(tidy));
        assertEquals("plain\n... 3 more things", LessonConsole.tidy("plain\n... 3 more things"));
        assertEquals("Compilation Error:\n1. ERROR in Main.java (at line 3)", LessonConsole.tidy(
                "Compilation Error:\n1. ERROR in /data/user/0/a/Main.java (at line 3)"));
    }
}
