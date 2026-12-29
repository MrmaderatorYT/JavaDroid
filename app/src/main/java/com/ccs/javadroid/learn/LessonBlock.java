package com.ccs.javadroid.learn;

import java.util.List;

/**
 * Один блок контенту уроку. {@code type} визначає як рендерер його показує.
 * Замість HTML/WebView — нативні блоки, швидко й компактно.
 */
public final class LessonBlock {

    public static final int HEADING   = 0;  // підрозділ уроку (h2)
    public static final int PARAGRAPH = 1;  // звичайний текст
    public static final int CODE      = 2;  // Java-код з підсвіткою
    public static final int LIST      = 3;  // маркований список
    public static final int NOTE      = 4;  // інформаційна рамка
    public static final int WARNING   = 5;  // попереджувальна рамка
    public static final int TABLE     = 6;  // таблиця (header + rows)
    public static final int SUBHEADING = 7; // дрібніший підзаголовок (h3)
    public static final int NUMBERED  = 8;  // нумерований список
    public static final int DIAGRAM   = 9;  // моноширинна схема або текст термінала
    public static final int TIP       = 10; // порада
    public static final int DEEP      = 11; // «під капотом» — поглиблення
    public static final int QUIZ      = 12; // запитання для самоперевірки
    public static final int EXERCISE  = 13; // вправа з автоматичною перевіркою

    public static final int RUN_NONE            = 0;
    public static final int RUN_JAVA_STATEMENTS = 1;
    public static final int RUN_JAVA_SOURCE     = 2;

    /** Запуск у процесі застосунку на ART: швидко, але без захисту від System.exit. */
    public static final int ENGINE_ART = 0;
    /** Запуск у вбудованій HotSpot 21, в окремому процесі. */
    public static final int ENGINE_JVM = 1;

    public static final int EXPECT_NORMAL       = 0;
    /** Приклад навмисно не компілюється. */
    public static final int EXPECT_COMPILE_FAIL = 1;
    /** Приклад навмисно завершується винятком. */
    public static final int EXPECT_THROWS       = 2;

    public final int type;
    /** Для HEADING/PARAGRAPH/CODE/NOTE/WARNING — основний текст.
     *  Для LIST — рядки розділені \n.
     *  Для TABLE — рядки розділені \n, колонки \t. */
    public final String text;
    /** Для TABLE — рядок заголовків з колонками розділеними \t. */
    public final String tableHeader;
    /** Спосіб виконання CODE-блоку. Звичайні ілюстративні блоки мають RUN_NONE. */
    public final int runMode;
    /** Код для виконання. Може відрізнятися від показаного, якщо прикладу потрібен прихований boilerplate. */
    public final String executionText;
    /** Де виконується CODE-блок: {@link #ENGINE_ART} або {@link #ENGINE_JVM}. */
    public final int engine;
    /** Чого чекати від CODE-блоку: {@code EXPECT_*}. */
    public final int expectation;
    /** Надрукований під прикладом вивід або null. */
    public final String output;
    /** false, якщо вивід — лише зразок і щоразу інший (час, порядок потоків). */
    public final boolean outputExact;
    /** Лише для QUIZ. */
    public final LessonQuiz quiz;
    /** Лише для EXERCISE. */
    public final LessonExercise exercise;

    private LessonBlock(int type, String text, String tableHeader,
                        int runMode, String executionText) {
        this(type, text, tableHeader, runMode, executionText,
                ENGINE_ART, EXPECT_NORMAL, null, false, null, null);
    }

    private LessonBlock(int type, String text, String tableHeader, int runMode,
                        String executionText, int engine, int expectation,
                        String output, boolean outputExact,
                        LessonQuiz quiz, LessonExercise exercise) {
        this.type = type;
        this.text = text;
        this.tableHeader = tableHeader;
        this.runMode = runMode;
        this.executionText = executionText;
        this.engine = engine;
        this.expectation = expectation;
        this.output = output;
        this.outputExact = outputExact;
        this.quiz = quiz;
        this.exercise = exercise;
    }

    static LessonBlock text(int type, String text) {
        return new LessonBlock(type, text, null, RUN_NONE, null);
    }

    static LessonBlock code(String code, int runMode, int engine, int expectation) {
        return new LessonBlock(CODE, code, null, runMode, runMode == RUN_NONE ? null : code,
                engine, expectation, null, false, null, null);
    }

    /** Той самий приклад, але з надрукованим під ним виводом. */
    LessonBlock withOutput(String output, boolean exact) {
        return new LessonBlock(type, text, tableHeader, runMode, executionText,
                engine, expectation, output, exact, quiz, exercise);
    }

    static LessonBlock quiz(LessonQuiz quiz) {
        return new LessonBlock(QUIZ, quiz.question, null, RUN_NONE, null,
                ENGINE_ART, EXPECT_NORMAL, null, false, quiz, null);
    }

    static LessonBlock exercise(LessonExercise exercise) {
        return new LessonBlock(EXERCISE, exercise.title, null, RUN_NONE, null,
                exercise.engine, EXPECT_NORMAL, null, false, null, exercise);
    }

    // ── Фабричні методи ────────────────────────────────────────────────────

    public static LessonBlock heading(String text) {
        return new LessonBlock(HEADING, text, null, RUN_NONE, null);
    }

    public static LessonBlock paragraph(String text) {
        return new LessonBlock(PARAGRAPH, text, null, RUN_NONE, null);
    }

    public static LessonBlock code(String code) {
        return new LessonBlock(CODE, code, null, RUN_NONE, null);
    }

    /**
     * Виконуваний фрагмент із виразами/інструкціями. Runner непомітно додає imports,
     * {@code SnippetRunner} і {@code main}; користувач бачить лише суттєвий код.
     */
    public static LessonBlock runnableCode(String code) {
        return new LessonBlock(CODE, code, null, RUN_JAVA_STATEMENTS, code);
    }

    /**
     * Виконуваний приклад із окремим повним source. Корисно, коли показаний фрагмент
     * навмисно опускає допоміжні класи, дані або {@code main}.
     */
    public static LessonBlock runnableCode(String displayedCode, String fullSource) {
        return new LessonBlock(CODE, displayedCode, null, RUN_JAVA_SOURCE, fullSource);
    }

    public static LessonBlock list(List<String> items) {
        return new LessonBlock(LIST, String.join("\n", items), null, RUN_NONE, null);
    }

    public static LessonBlock list(String... items) {
        return new LessonBlock(LIST, String.join("\n", items), null, RUN_NONE, null);
    }

    public static LessonBlock note(String text) {
        return new LessonBlock(NOTE, text, null, RUN_NONE, null);
    }

    public static LessonBlock warning(String text) {
        return new LessonBlock(WARNING, text, null, RUN_NONE, null);
    }

    /**
     * Таблиця. {@code header} — колонки через табуляцію,
     * {@code rows} — по рядку, колонки через табуляцію.
     */
    public static LessonBlock table(String header, List<String> rows) {
        return new LessonBlock(TABLE, String.join("\n", rows), header, RUN_NONE, null);
    }

    /** Створює блок, описаний у JSON-файлі курсу. */
    static LessonBlock fromAsset(int type, String text, String tableHeader,
                                 int runMode, String executionText) {
        return new LessonBlock(type, text, tableHeader, runMode, executionText);
    }

    public boolean isRunnable() {
        return type == CODE && runMode != RUN_NONE
                && executionText != null && !executionText.trim().isEmpty();
    }
}
