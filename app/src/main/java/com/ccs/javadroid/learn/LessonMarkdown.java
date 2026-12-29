package com.ccs.javadroid.learn;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Розбирає урок, написаний у Markdown, на {@link LessonBlock}.
 *
 * <p>Формат описано в {@code assets/courses/README.md}. Розбір суворий: на
 * помилку в розмітці він відповідає винятком із номером рядка, а не мовчки
 * показує читачеві щось інше. Клас не залежить від Android, тож той самий код
 * перевіряє курс на комп'ютері ({@code tools/course/check.sh}).</p>
 */
public final class LessonMarkdown {

    public static final class Document {
        public final String title;
        public final List<LessonBlock> blocks;

        Document(String title, List<LessonBlock> blocks) {
            this.title = title;
            this.blocks = blocks;
        }
    }

    private static final class Fence {
        final int line;
        final List<String> info;
        final String text;

        Fence(int line, List<String> info, String text) {
            this.line = line;
            this.info = info;
            this.text = text;
        }

        String language() {
            return info.isEmpty() ? "" : info.get(0);
        }

        boolean has(String flag) {
            return info.indexOf(flag) > 0;
        }

        void allow(String... flags) {
            List<String> allowed = Arrays.asList(flags);
            for (String flag : info.subList(1, info.size())) {
                if (!allowed.contains(flag)) throw error(line, "unknown flag '" + flag + "'");
            }
        }
    }

    private final String[] lines;
    private int position;

    private LessonMarkdown(String source) {
        String text = source.replace("\r\n", "\n");
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        lines = text.split("\n", -1);
    }

    public static Document parse(String source) {
        LessonMarkdown parser = new LessonMarkdown(source);
        parser.skipBlank();
        if (parser.atEnd() || !parser.peek().startsWith("# ")) {
            throw error(parser.position, "a lesson starts with '# Title'");
        }
        String title = parser.next().substring(2).trim();
        return new Document(title, parser.blocks(false));
    }

    private List<LessonBlock> blocks(boolean insideDirective) {
        List<LessonBlock> result = new ArrayList<>();
        while (true) {
            skipBlank();
            if (atEnd()) return result;
            String line = peek();
            if (insideDirective && (line.trim().equals(":::") || line.startsWith("@hint ")
                    || isExerciseFence(line))) {
                return result;
            }
            if (line.startsWith("### ")) {
                result.add(LessonBlock.text(LessonBlock.SUBHEADING, next().substring(4).trim()));
            } else if (line.startsWith("## ")) {
                result.add(LessonBlock.text(LessonBlock.HEADING, next().substring(3).trim()));
            } else if (line.startsWith("#")) {
                throw error(position, "only ## and ### headings are allowed here");
            } else if (line.startsWith("```")) {
                addFence(result, fence());
            } else if (line.startsWith(":::")) {
                if (insideDirective) throw error(position, "directives cannot be nested");
                result.add(directive());
            } else if (line.startsWith(">")) {
                result.add(callout());
            } else if (line.startsWith("|")) {
                result.add(table());
            } else if (isBullet(line)) {
                result.add(list(false));
            } else if (isNumbered(line)) {
                result.add(list(true));
            } else {
                result.add(LessonBlock.paragraph(paragraph()));
            }
        }
    }

    private static boolean isExerciseFence(String line) {
        return line.startsWith("```java starter") || line.startsWith("```java solution")
                || line.startsWith("```output");
    }

    // ── Code ────────────────────────────────────────────────────────────────

    private Fence fence() {
        int start = position;
        String header = next().substring(3).trim();
        List<String> info = new ArrayList<>();
        for (String part : header.split("\\s+")) if (!part.isEmpty()) info.add(part);
        StringBuilder text = new StringBuilder();
        while (true) {
            if (atEnd()) throw error(start, "code fence is never closed");
            String line = next();
            if (line.trim().equals("```")) break;
            if (text.length() > 0) text.append('\n');
            text.append(line);
        }
        return new Fence(start, info, text.toString());
    }

    private void addFence(List<LessonBlock> result, Fence fence) {
        switch (fence.language()) {
            case "java":
                result.add(javaCode(fence));
                break;
            case "output": {
                fence.allow("any");
                LessonBlock last = result.isEmpty() ? null : result.get(result.size() - 1);
                if (last == null || last.type != LessonBlock.CODE || last.output != null) {
                    throw error(fence.line, "output must follow the java block it belongs to");
                }
                result.set(result.size() - 1, last.withOutput(fence.text, !fence.has("any")));
                break;
            }
            case "text":
                fence.allow();
                result.add(LessonBlock.text(LessonBlock.DIAGRAM, fence.text));
                break;
            default:
                throw error(fence.line, "unknown fence '" + fence.language()
                        + "', expected java, output or text");
        }
    }

    private static LessonBlock javaCode(Fence fence) {
        fence.allow("run", "jvm", "compile-fail", "throws");
        boolean run = fence.has("run");
        boolean broken = fence.has("compile-fail");
        if (run && broken) throw error(fence.line, "a compile-fail example cannot be run");
        if (!run && (fence.has("jvm") || fence.has("throws"))) {
            throw error(fence.line, "jvm and throws only make sense together with run");
        }
        int mode = !run ? LessonBlock.RUN_NONE : hasMain(fence.text)
                ? LessonBlock.RUN_JAVA_SOURCE : LessonBlock.RUN_JAVA_STATEMENTS;
        int expectation = broken ? LessonBlock.EXPECT_COMPILE_FAIL
                : fence.has("throws") ? LessonBlock.EXPECT_THROWS : LessonBlock.EXPECT_NORMAL;
        return LessonBlock.code(fence.text, mode, engine(fence), expectation);
    }

    private static int engine(Fence fence) {
        return fence.has("jvm") ? LessonBlock.ENGINE_JVM : LessonBlock.ENGINE_ART;
    }

    static boolean hasMain(String code) {
        return code.contains("static void main(");
    }

    // ── Directives ──────────────────────────────────────────────────────────

    private LessonBlock directive() {
        String header = peek().substring(3).trim();
        if (header.equals("quiz")) return quiz();
        if (header.startsWith("exercise ")) return exercise(header.substring(9).trim());
        throw error(position, "unknown directive '" + header + "'");
    }

    private LessonBlock quiz() {
        int start = position;
        next();
        StringBuilder question = new StringBuilder();
        List<LessonQuiz.Option> options = new ArrayList<>();
        StringBuilder explanation = new StringBuilder();
        while (true) {
            if (atEnd()) throw error(start, "quiz is never closed");
            String line = next().trim();
            if (line.equals(":::")) break;
            if (line.isEmpty()) continue;
            if (line.startsWith("- [ ] ") || line.startsWith("- [x] ")) {
                options.add(new LessonQuiz.Option(line.substring(6).trim(), line.charAt(3) == 'x'));
            } else if (line.startsWith("! ")) {
                append(explanation, line.substring(2).trim());
            } else if (options.isEmpty()) {
                append(question, line);
            } else if (explanation.length() > 0) {
                append(explanation, line);
            } else {
                throw error(position - 1, "expected '- [ ]', '- [x]' or '! explanation'");
            }
        }
        boolean anyCorrect = false;
        for (LessonQuiz.Option option : options) anyCorrect |= option.correct;
        if (question.length() == 0 || options.size() < 2 || !anyCorrect || explanation.length() == 0) {
            throw error(start, "a quiz needs a question, two options, a correct one and '! explanation'");
        }
        return LessonBlock.quiz(new LessonQuiz(question.toString(), options, explanation.toString()));
    }

    private LessonBlock exercise(String title) {
        int start = position;
        next();
        List<LessonBlock> body = blocks(true);
        List<String> hints = new ArrayList<>();
        Fence starter = null;
        Fence solution = null;
        Fence output = null;
        while (true) {
            skipBlank();
            if (atEnd()) throw error(start, "exercise is never closed");
            String line = peek();
            if (line.trim().equals(":::")) {
                next();
                break;
            }
            if (line.startsWith("@hint ")) {
                hints.add(next().substring(6).trim());
            } else if (isExerciseFence(line)) {
                Fence fence = fence();
                if (fence.language().equals("output")) {
                    fence.allow();
                    output = fence;
                } else if (fence.has("starter")) {
                    fence.allow("starter", "jvm");
                    starter = fence;
                } else {
                    fence.allow("solution", "jvm");
                    solution = fence;
                }
            } else {
                throw error(position, "expected @hint, starter, solution or output");
            }
        }
        if (body.isEmpty() || starter == null || solution == null || output == null) {
            throw error(start, "an exercise needs a statement, a starter, a solution and an output");
        }
        if (engine(starter) != engine(solution)) {
            throw error(start, "starter and solution must agree on jvm");
        }
        if (!hasMain(starter.text) || !hasMain(solution.text)) {
            throw error(start, "starter and solution must be complete programs with main");
        }
        return LessonBlock.exercise(new LessonExercise(title, body, hints, starter.text,
                solution.text, output.text, engine(starter)));
    }

    // ── Text ────────────────────────────────────────────────────────────────

    private LessonBlock callout() {
        int start = position;
        StringBuilder text = new StringBuilder();
        String marker = next().substring(1).trim();
        int type;
        switch (marker) {
            case "[!NOTE]":    type = LessonBlock.NOTE; break;
            case "[!WARNING]": type = LessonBlock.WARNING; break;
            case "[!TIP]":     type = LessonBlock.TIP; break;
            case "[!DEEP]":    type = LessonBlock.DEEP; break;
            default: throw error(start, "a callout starts with [!NOTE], [!WARNING], [!TIP] or [!DEEP]");
        }
        while (!atEnd() && peek().startsWith(">")) {
            String line = next().substring(1).trim();
            if (line.isEmpty()) {
                if (text.length() > 0) text.append("\n\n");
            } else {
                if (text.length() > 0 && text.charAt(text.length() - 1) != '\n') {
                    text.append(isBullet(line) || isNumbered(line) ? '\n' : ' ');
                }
                text.append(isBullet(line) ? "• " + line.substring(2) : line);
            }
        }
        if (text.toString().trim().isEmpty()) throw error(start, "empty callout");
        return LessonBlock.text(type, text.toString().trim());
    }

    private LessonBlock table() {
        int start = position;
        List<String> header = cells(next());
        if (atEnd() || !peek().matches("\\|[\\s:|-]+\\|?\\s*")) {
            throw error(start, "a table needs a |---| line under its header");
        }
        next();
        List<String> rows = new ArrayList<>();
        while (!atEnd() && peek().startsWith("|")) {
            List<String> row = cells(peek());
            if (row.size() != header.size()) {
                throw error(position, "row has " + row.size() + " cells, header has " + header.size());
            }
            rows.add(String.join("\t", row));
            next();
        }
        if (rows.isEmpty()) throw error(start, "a table needs at least one row");
        return LessonBlock.table(String.join("\t", header), rows);
    }

    /** Комірки рядка; {@code \|} — це буквальна риска, а не межа колонки. */
    private static List<String> cells(String line) {
        List<String> result = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        String row = line.trim();
        for (int i = 1; i < row.length(); i++) {
            char c = row.charAt(i);
            if (c == '\\' && i + 1 < row.length() && row.charAt(i + 1) == '|') {
                cell.append('|');
                i++;
            } else if (c == '|') {
                result.add(cell.toString().trim());
                cell.setLength(0);
            } else {
                cell.append(c == '\t' ? ' ' : c);
            }
        }
        if (cell.toString().trim().length() > 0) result.add(cell.toString().trim());
        return result;
    }

    /** Пункт вкладеного списку зберігає два пробіли на початку. */
    private LessonBlock list(boolean numbered) {
        List<String> items = new ArrayList<>();
        while (!atEnd()) {
            String line = peek();
            String body = line.trim();
            boolean nested = line.startsWith("  ");
            if (!nested && (numbered ? isNumbered(line) : isBullet(line))) {
                items.add(body.substring(body.indexOf(' ') + 1).trim());
            } else if (nested && isBullet(body)) {
                items.add("  " + body.substring(2).trim());
            } else if (nested && !body.isEmpty() && !items.isEmpty()) {
                int last = items.size() - 1;
                items.set(last, items.get(last) + " " + body);
            } else {
                break;
            }
            next();
        }
        return LessonBlock.text(numbered ? LessonBlock.NUMBERED : LessonBlock.LIST,
                String.join("\n", items));
    }

    private String paragraph() {
        StringBuilder text = new StringBuilder();
        while (!atEnd()) {
            String line = peek();
            if (line.trim().isEmpty() || (text.length() > 0 && startsBlock(line))) break;
            append(text, next().trim());
        }
        return text.toString();
    }

    private static boolean startsBlock(String line) {
        return line.startsWith("#") || line.startsWith("```") || line.startsWith(":::")
                || line.startsWith(">") || line.startsWith("|") || line.startsWith("@hint ")
                || isBullet(line) || isNumbered(line);
    }

    private static boolean isBullet(String line) {
        return line.startsWith("- ");
    }

    private static boolean isNumbered(String line) {
        return line.matches("\\d{1,2}\\. .*");
    }

    private static void append(StringBuilder text, String line) {
        if (text.length() > 0) text.append(' ');
        text.append(line);
    }

    // ── Cursor ──────────────────────────────────────────────────────────────

    private boolean atEnd() {
        return position >= lines.length;
    }

    private String peek() {
        return lines[position];
    }

    private String next() {
        return lines[position++];
    }

    private void skipBlank() {
        while (!atEnd() && peek().trim().isEmpty()) position++;
    }

    private static IllegalArgumentException error(int line, String message) {
        return new IllegalArgumentException("line " + (line + 1) + ": " + message);
    }
}
