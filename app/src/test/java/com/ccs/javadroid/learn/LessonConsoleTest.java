package com.ccs.javadroid.learn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LessonConsoleTest {

    private static final String HOST = "\tat java.lang.reflect.Method.invoke(Native Method)\n"
            + "\tat com.ccs.javadroid.tools.compilers.DexRunner.runDexMain(SourceFile:200)\n"
            + "\tat java.lang.Thread.run(Thread.java:1012)\n";

    @Test
    public void artTraceLooksLikeTheOneOfTheJavaLauncher() {
        String tidy = LessonConsole.tidy("Execution Exception:\nstart\n"
                + "java.lang.reflect.InvocationTargetException\n" + HOST
                + "Caused by: java.lang.RuntimeException: boom\n"
                + "\tat Main.main(Main.java:3)\n\t... 3 more\n");
        assertEquals("start\nException in thread \"main\" java.lang.RuntimeException: boom\n"
                + "\tat Main.main(Main.java:3)\n", tidy);
        assertTrue(LessonConsole.isError(tidy));
    }

    @Test
    public void lineLeftUnfinishedByPrintStaysTheProgramsOwn() {
        String tidy = LessonConsole.tidy("Execution Exception:\n"
                + "abcjava.lang.reflect.InvocationTargetException\n" + HOST
                + "Caused by: java.lang.RuntimeException: boom\n"
                + "\tat Main.main(Main.java:3)\n\t... 3 more\n");
        assertEquals("abc\nException in thread \"main\" java.lang.RuntimeException: boom\n"
                + "\tat Main.main(Main.java:3)\n", tidy);
    }

    @Test
    public void ordinaryOutputIsUntouched() {
        assertEquals("a\n\nb", LessonConsole.tidy("a\n\nb"));
    }
}
