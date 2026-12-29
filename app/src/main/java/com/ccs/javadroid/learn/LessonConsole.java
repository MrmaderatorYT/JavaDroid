package com.ccs.javadroid.learn;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Прибирає з виводу сліди самого застосунку.
 *
 * <p>Приклад запускає не команда {@code java}, а код JavaDroid через рефлексію,
 * тож у трасі винятку є десяток чужих рядків, а на ART ще й обгортка
 * {@code InvocationTargetException}. Уроки пояснюють траси, і читач має бачити
 * лише свою програму.</p>
 */
final class LessonConsole {

    static final String UNCAUGHT = "Exception in thread \"main\" ";

    private static final String ART_PREFIX = "Execution Exception:\n";
    private static final String WRAPPER = "java.lang.reflect.InvocationTargetException";
    private static final String CAUSED_BY = "Caused by: ";
    private static final Pattern HOST_FRAME = Pattern.compile("\\s*at com\\.ccs\\.javadroid\\..*");
    private static final Pattern REFLECTION_FRAME = Pattern.compile(
            "\\s*at (?:java\\.base/)?(?:jdk\\.internal\\.reflect\\.|java\\.lang\\.reflect\\.Method\\.invoke).*");
    private static final Pattern MORE = Pattern.compile("(\\s*\\.\\.\\. )(\\d+)( more)");
    private static final Pattern SOURCE_PATH = Pattern.compile("((?:ERROR|WARNING) in )\\S*/");

    private LessonConsole() {
    }

    static String tidy(String output) {
        if (output.startsWith("Compilation Error")) {
            return SOURCE_PATH.matcher(output).replaceAll("$1");
        }
        String text = output.startsWith(ART_PREFIX)
                ? output.substring(ART_PREFIX.length()) : output;
        if (!text.contains("com.ccs.javadroid.")) return text;

        List<String> result = new ArrayList<>();
        // How many frames of the enclosing trace were ours: "... 9 more" under
        // its cause counts them too.
        int hidden = 0;
        boolean insideHost = false;
        for (String line : text.split("\n", -1)) {
            boolean frame = line.trim().startsWith("at ");
            Matcher more = MORE.matcher(line);
            if (frame && (insideHost || HOST_FRAME.matcher(line).matches())) {
                if (!insideHost) {
                    hidden = 0;
                    while (!result.isEmpty() && REFLECTION_FRAME.matcher(
                            result.get(result.size() - 1)).matches()) {
                        result.remove(result.size() - 1);
                        hidden++;
                    }
                }
                insideHost = true;
                hidden++;
                continue;
            }
            insideHost = false;
            if (more.matches()) {
                int left = Integer.parseInt(more.group(2)) - hidden;
                if (left > 0) result.add(more.group(1) + left + more.group(3));
                continue;
            }
            int last = result.size() - 1;
            if (line.startsWith(CAUSED_BY) && last >= 0 && result.get(last).endsWith(WRAPPER)) {
                // The program may have left a line unfinished with print().
                String printed = result.get(last).substring(0,
                        result.get(last).length() - WRAPPER.length());
                result.remove(last);
                if (!printed.isEmpty()) result.add(printed);
                result.add(UNCAUGHT + line.substring(CAUSED_BY.length()));
                continue;
            }
            result.add(line);
        }
        return String.join("\n", result);
    }

    static boolean isError(String output) {
        return output.startsWith("Compilation Error")
                || output.startsWith("System Error")
                || output.startsWith("Error:")
                || output.contains(UNCAUGHT);
    }
}
