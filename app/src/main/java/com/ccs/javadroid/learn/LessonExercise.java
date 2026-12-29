package com.ccs.javadroid.learn;

import java.util.Collections;
import java.util.List;

/**
 * Вправа: умова, заготовка коду та очікуваний вивід.
 *
 * <p>Розв'язок зараховується, коли програма друкує рівно те, що очікується, —
 * тож читач може розв'язати задачу як завгодно, а не лише так, як автор.</p>
 */
public final class LessonExercise {

    public final String title;
    public final List<LessonBlock> body;
    public final List<String> hints;
    public final String starter;
    public final String solution;
    public final String expectedOutput;
    public final int engine;

    LessonExercise(String title, List<LessonBlock> body, List<String> hints, String starter,
                   String solution, String expectedOutput, int engine) {
        this.title = title;
        this.body = Collections.unmodifiableList(body);
        this.hints = Collections.unmodifiableList(hints);
        this.starter = starter;
        this.solution = solution;
        this.expectedOutput = expectedOutput;
        this.engine = engine;
    }

    /** Порівнює вивід без огляду на пробіли в кінці рядків та обабіч усього тексту. */
    public boolean accepts(String actual) {
        return normalize(expectedOutput).trim().equals(normalize(actual).trim());
    }

    /** Перший рядок, у якому вивід розійшовся з очікуваним; null — рядка немає. */
    static final class Difference {
        final int line;
        final String expected;
        final String actual;

        Difference(int line, String expected, String actual) {
            this.line = line;
            this.expected = expected;
            this.actual = actual;
        }
    }

    /** Те саме порівняння, що й в {@link #accepts}, але з відповіддю «де саме»; null — збіг. */
    Difference firstDifference(String actualOutput) {
        String[] expected = lines(expectedOutput);
        String[] actual = lines(actualOutput);
        for (int i = 0; i < Math.max(expected.length, actual.length); i++) {
            String want = i < expected.length ? expected[i] : null;
            String got = i < actual.length ? actual[i] : null;
            if (want == null || !want.equals(got)) return new Difference(i + 1, want, got);
        }
        return null;
    }

    private static String[] lines(String output) {
        String text = normalize(output).trim();
        return text.isEmpty() ? new String[0] : text.split("\n", -1);
    }

    static String normalize(String output) {
        if (output == null) return "";
        String[] lines = output.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder result = new StringBuilder();
        for (String line : lines) {
            int end = line.length();
            while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) end--;
            result.append(line, 0, end).append('\n');
        }
        int end = result.length();
        while (end > 0 && result.charAt(end - 1) == '\n') end--;
        return result.substring(0, end);
    }
}
