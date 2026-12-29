package com.ccs.javadroid.learn;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * Пошук у тексті уроків.
 *
 * <p>Слово шукається з початку слова в тексті, а в Java-іменах — також із
 * великої літери посередині: {@code exception} знаходить
 * {@code ArithmeticException}, але {@code int} не знаходить {@code println}.
 * Без Android-залежностей, щоб те саме перевіряли тести на JVM.</p>
 */
final class LessonSearch {

    /** Скільки тексту показувати навколо знайденого. */
    private static final int BEFORE = 30;
    private static final int LENGTH = 130;

    static final class Hit {
        final Lesson lesson;
        /** Номер блоку, з якого варто читати. */
        final int block;
        final String snippet;
        /** У скількох блоках уроку є всі слова. */
        final int blocks;

        Hit(Lesson lesson, int block, String snippet, int blocks) {
            this.lesson = lesson;
            this.block = block;
            this.snippet = snippet;
            this.blocks = blocks;
        }
    }

    private final List<Lesson> lessons;
    private final List<String[]> texts;
    /** Номери блоків-заголовків кожного уроку. */
    private final List<BitSet> headings;

    /** Читає всі уроки, тож не для головного потоку. */
    LessonSearch(List<Lesson> lessons, int language) {
        this.lessons = lessons;
        this.texts = new ArrayList<>(lessons.size());
        this.headings = new ArrayList<>(lessons.size());
        for (Lesson lesson : lessons) {
            List<LessonBlock> blocks = lesson.readContent(language);
            String[] plain = new String[blocks.size()];
            BitSet titles = new BitSet();
            for (int i = 0; i < plain.length; i++) {
                LessonBlock block = blocks.get(i);
                plain[i] = plainText(block);
                titles.set(i, block.type == LessonBlock.HEADING
                        || block.type == LessonBlock.SUBHEADING);
            }
            texts.add(plain);
            headings.add(titles);
        }
    }

    static String[] words(String query) {
        String trimmed = query.trim();
        return trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
    }

    /** Уроки, де всі слова є в одному блоці; спершу ті, що розповідають саме про це. */
    List<Hit> find(String[] words) {
        List<Hit> hits = new ArrayList<>();
        if (words.length == 0) return hits;
        for (int i = 0; i < lessons.size(); i++) {
            String[] blocks = texts.get(i);
            BitSet titles = headings.get(i);
            // A section named after the words beats a passing mention above it.
            int best = -1;
            int count = 0;
            for (int block = 0; block < blocks.length; block++) {
                if (!containsAll(blocks[block], words)) continue;
                if (best < 0 || titles.get(block) && !titles.get(best)) best = block;
                count++;
            }
            if (best < 0) continue;
            hits.add(new Hit(lessons.get(i), best, snippet(blocks[best], words), count));
        }
        hits.sort((a, b) -> Integer.compare(b.blocks, a.blocks));
        return hits;
    }

    static boolean containsAll(String text, String[] words) {
        for (String word : words) if (indexOf(text, word, 0) < 0) return false;
        return true;
    }

    /** Де починається {@code word} не раніше {@code from}, або -1. */
    static int indexOf(String text, String word, int from) {
        int last = text.length() - word.length();
        if (word.isEmpty()) return -1;
        char start = fold(word.charAt(0));
        // "=>" or ".map" start with a sign, and a sign has no beginning of a word.
        boolean sign = !Character.isLetterOrDigit(start);
        for (int i = from; i <= last; i++) {
            if (fold(text.charAt(i)) != start) continue;
            if (!sign && !startsWord(text, i)) continue;
            int length = 1;
            while (length < word.length()
                    && fold(text.charAt(i + length)) == fold(word.charAt(length))) length++;
            if (length == word.length()) return i;
        }
        return -1;
    }

    private static boolean startsWord(String text, int index) {
        if (index == 0) return true;
        char previous = text.charAt(index - 1);
        if (!Character.isLetterOrDigit(previous)) return true;
        return Character.isUpperCase(text.charAt(index)) && !Character.isUpperCase(previous);
    }

    private static char fold(char c) {
        if (c == '’' || c == 'ʼ') return '\'';
        return Character.toLowerCase(c);
    }

    /** Те, що читач бачить у блоці. Відповідей і підказок пошук не видає. */
    static String plainText(LessonBlock block) {
        switch (block.type) {
            case LessonBlock.CODE:
                return block.output == null ? block.text : block.text + "\n" + block.output;
            case LessonBlock.DIAGRAM:
                return block.text;
            case LessonBlock.QUIZ: {
                StringBuilder text = new StringBuilder(plain(block.quiz.question));
                for (LessonQuiz.Option option : block.quiz.options) {
                    text.append('\n').append(plain(option.text));
                }
                return text.toString();
            }
            case LessonBlock.EXERCISE: {
                StringBuilder text = new StringBuilder(plain(block.exercise.title));
                for (LessonBlock part : block.exercise.body) {
                    text.append('\n').append(plain(part.text));
                }
                return text.toString();
            }
            case LessonBlock.TABLE:
                return plain(block.tableHeader == null ? block.text
                        : block.tableHeader + "\n" + block.text);
            default:
                return plain(block.text);
        }
    }

    private static String plain(String source) {
        return InlineMarkup.parse(source).text;
    }

    /** Рядок тексту навколо першого знайденого слова. */
    static String snippet(String text, String[] words) {
        int match = text.length();
        for (String word : words) {
            int index = indexOf(text, word, 0);
            if (index >= 0) match = Math.min(match, index);
        }
        int start = Math.max(0, match - BEFORE);
        while (start > 0 && start < match && !Character.isWhitespace(text.charAt(start - 1))) {
            start++;
        }
        int end = Math.min(text.length(), start + LENGTH);
        String part = text.substring(start, end).replaceAll("\\s+", " ").trim();
        return (start > 0 ? "… " : "") + part + (end < text.length() ? "…" : "");
    }
}
