package com.ccs.javadroid.learn;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Пояснює помилки компілятора й винятки простими словами.
 *
 * <p>Самі пояснення лежать в assets/errors; тут лише пошук помилок у тексті
 * консолі та вибір пояснення. Без Android, тож усе перевіряють звичайні тести.</p>
 */
final class ErrorGuide {

    /** Одна помилка з поясненням обраною мовою. */
    static final class Explanation {
        final String id;
        /** Помилка дослівно, як у консолі. */
        final String error;
        /** «Main.java:12» або порожньо. */
        final String place;
        final String meaning;
        final List<String> fixes;
        final String lesson;

        private Explanation(String id, String error, String place, String meaning,
                            List<String> fixes, String lesson) {
            this.id = id;
            this.error = error;
            this.place = place;
            this.meaning = meaning;
            this.fixes = fixes;
            this.lesson = lesson;
        }
    }

    static final class Entry {
        final String id;
        final List<Pattern> matches = new ArrayList<>();
        String lesson = "";
        final String[] meaning = {"", ""};
        final List<List<String>> fixes = List.of(new ArrayList<>(), new ArrayList<>());

        private Entry(String id) {
            this.id = id;
        }
    }

    /** Помилка з консолі, ще без пояснення. */
    private static final class Found {
        final String error;
        String place;

        private Found(String error, String place) {
            this.error = error;
            this.place = place;
        }
    }

    private static final int MAX_ERRORS = 20;
    /** A trace is looked for at the end of the output; the program may have printed a lot. */
    private static final int MAX_TEXT = 400_000;

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z]+)\\}");
    private static final Pattern GROUP = Pattern.compile("\\(\\?<([a-z]+)>");
    private static final Pattern ECJ = Pattern.compile(
            "(?m)^(?:\\d+\\. )?ERROR in (.+?) \\(at line (\\d+)\\)\\s*$");
    private static final Pattern FRAME = Pattern.compile(
            "\\s+at (?:[\\w.@-]*/)*([\\w.$<>]+)\\((?:([^():]+)(?::(\\d+))?|.*)\\)\\s*");
    private static final Pattern THROWN = Pattern.compile(
            "((?:[a-z_][\\w]*\\.)*(?:[A-Z][\\w$]*)?(?:Exception|Error|Throwable|Failure))"
                    + "(?::\\s?(.*))?$");
    /** Any class at all, once it follows words that only a trace has. */
    private static final Pattern THROWN_AFTER = Pattern.compile(
            "(?:^Exception in thread \".*?\" |^Caused by: )([\\w.$]+(?::.*)?)$");
    private static final Pattern PLATFORM = Pattern.compile("(?:java|javax|jdk|sun|com\\.sun|android"
            + "|androidx|dalvik|libcore|com\\.android|com\\.ccs\\.javadroid|kotlin|org\\.junit"
            + "|junit)\\..*");
    private static final Pattern WRAPPER = Pattern.compile(
            "java\\.lang\\.reflect\\.InvocationTargetException");

    private final List<Entry> compile;
    private final List<Entry> runtime;

    ErrorGuide(String compileSource, String runtimeSource) {
        compile = parse(compileSource);
        runtime = parse(runtimeSource);
    }

    List<Entry> compileEntries() {
        return compile;
    }

    List<Entry> runtimeEntries() {
        return runtime;
    }

    // ── Reading the explanations ────────────────────────────────────────────

    private static List<Entry> parse(String source) {
        List<Entry> entries = new ArrayList<>();
        Entry entry = null;
        for (String raw : source.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                entry = new Entry(line.substring(1, line.length() - 1));
                entries.add(entry);
                continue;
            }
            int space = line.indexOf(' ');
            if (entry == null || space < 0) throw new IllegalArgumentException(line);
            String value = line.substring(space + 1).trim();
            switch (line.substring(0, space)) {
                case "match": entry.matches.add(Pattern.compile(value)); break;
                case "lesson": entry.lesson = value; break;
                case "uk": entry.meaning[CourseRegistry.LANG_UK] = value; break;
                case "en": entry.meaning[CourseRegistry.LANG_EN] = value; break;
                case "uk.fix": entry.fixes.get(CourseRegistry.LANG_UK).add(value); break;
                case "en.fix": entry.fixes.get(CourseRegistry.LANG_EN).add(value); break;
                default: throw new IllegalArgumentException(line);
            }
        }
        return Collections.unmodifiableList(entries);
    }

    // ── Explaining ──────────────────────────────────────────────────────────

    /** Пояснення повідомлення компілятора або null, якщо для нього нічого немає. */
    Explanation compiler(String message, String place, int language) {
        return find(compile, message, place, language);
    }

    /** Усі різні помилки з тексту консолі, у тому порядку, в якому вони там є. */
    List<Explanation> console(String output, int language) {
        if (output == null) return List.of();
        String text = output.length() > MAX_TEXT
                ? output.substring(output.length() - MAX_TEXT) : output;
        text = text.replace("\r\n", "\n");
        List<Explanation> result = new ArrayList<>();
        // One mistake is often reported many times; the reader needs it once.
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (Found found : compilerErrors(text)) {
            Explanation e = compiler(found.error, found.place, language);
            if (e != null && seen.put(e.id + '\n' + e.meaning, true) == null) result.add(e);
        }
        for (Found found : exceptions(text)) {
            Explanation e = find(runtime, found.error, found.place, language);
            if (e != null && seen.put(e.id + '\n' + e.error, true) == null) result.add(e);
        }
        return result.size() > MAX_ERRORS ? result.subList(0, MAX_ERRORS) : result;
    }

    private static Explanation find(List<Entry> entries, String error, String place, int language) {
        if (error == null) return null;
        for (Entry entry : entries) {
            for (Pattern pattern : entry.matches) {
                Matcher m = pattern.matcher(error);
                if (!m.find()) continue;
                Map<String, String> values = groups(pattern, m);
                List<String> fixes = new ArrayList<>();
                for (String fix : entry.fixes.get(language)) fixes.add(fill(fix, values));
                return new Explanation(entry.id, error, place == null ? "" : place,
                        fill(entry.meaning[language], values), fixes, entry.lesson);
            }
        }
        return null;
    }

    static List<String> groupNames(Pattern pattern) {
        List<String> names = new ArrayList<>();
        Matcher m = GROUP.matcher(pattern.pattern());
        while (m.find()) names.add(m.group(1));
        return names;
    }

    private static Map<String, String> groups(Pattern pattern, Matcher match) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String name : groupNames(pattern)) {
            String value = match.group(name);
            values.put(name, value == null ? "?" : value);
        }
        return values;
    }

    private static String fill(String text, Map<String, String> values) {
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String value = values.get(m.group(1));
            // A backtick inside would end the code fragment it stands in.
            m.appendReplacement(out, Matcher.quoteReplacement(
                    value == null ? m.group() : value.replace("`", "")));
        }
        return m.appendTail(out).toString();
    }

    // ── Finding errors in the console ───────────────────────────────────────

    private static List<Found> compilerErrors(String text) {
        List<Found> result = new ArrayList<>();
        Matcher m = ECJ.matcher(text);
        while (m.find() && result.size() < 200) {
            int end = text.indexOf("\n----------", m.end());
            String[] lines = text.substring(m.end(), end < 0 ? text.length() : end).split("\n");
            // The source line, the carets under it, and only then the message.
            StringBuilder message = new StringBuilder();
            boolean after = false;
            for (String line : lines) {
                String part = line.trim();
                if (after && !part.isEmpty()) {
                    if (message.length() > 0) message.append(' ');
                    message.append(part);
                } else if (part.matches("\\^+")) {
                    after = true;
                }
            }
            if (message.length() == 0) continue;
            String file = m.group(1);
            result.add(new Found(message.toString(),
                    file.substring(file.lastIndexOf('/') + 1) + ":" + m.group(2)));
        }
        return result;
    }

    private static List<Found> exceptions(String text) {
        List<Found> result = new ArrayList<>();
        String[] lines = text.split("\n");
        Found outer = null;
        for (int i = 0; i < lines.length; i++) {
            if (!FRAME.matcher(lines[i]).matches()
                    || i > 0 && FRAME.matcher(lines[i - 1]).matches()) continue;
            int header = headerAbove(lines, i);
            if (header < 0) continue;
            String line = lines[header].trim();
            // Hidden by a try-with-resources: the main exception is what matters.
            if (line.startsWith("Suppressed: ")) continue;
            Found found = new Found(thrown(line), place(lines, i));
            if (line.startsWith("Caused by: ") && outer != null) {
                // The deepest cause explains the most. Its own frames may all
                // belong to the library; then the place is where it was wrapped.
                if (found.place == null) found.place = outer.place;
                result.remove(outer);
            }
            result.add(found);
            outer = found;
        }
        result.removeIf(f -> WRAPPER.matcher(f.error).matches());
        return result;
    }

    /** A message may take several lines; the exception's name is on the first of them. */
    private static int headerAbove(String[] lines, int frame) {
        for (int i = frame - 1; i >= 0 && i >= frame - 6; i--) {
            if (thrown(lines[i].trim()) != null) return i;
        }
        return -1;
    }

    private static String thrown(String line) {
        Matcher after = THROWN_AFTER.matcher(line);
        if (after.find()) return after.group(1);
        Matcher m = THROWN.matcher(line);
        return m.find() ? m.group() : null;
    }

    /** The first frame of the reader's own code. */
    private static String place(String[] lines, int from) {
        for (int i = from; i < lines.length; i++) {
            Matcher m = FRAME.matcher(lines[i]);
            if (!m.matches()) break;
            if (m.group(3) != null && !PLATFORM.matcher(m.group(1)).matches()) {
                return m.group(2) + ":" + m.group(3);
            }
        }
        return null;
    }
}
