package com.ccs.javadroid.learn;

import android.content.Context;

/** Що сторінка уроку просить в екрана, на якому вона живе. */
interface LessonHost {

    interface RunCallback {
        void onProgress(String message);

        /** Частина виводу програми, щойно вона його надрукувала. */
        void onOutput(String chunk);

        /** Програма завершилася; {@code null} — її зупинили. */
        void onResult(String output);
    }

    Context context();

    void runSnippet(LessonBlock block, RunCallback callback);

    void stopRun();

    void openPlayground(LessonBlock block);

    /** Створює з прикладу звичайний проєкт і відкриває його в редакторі. */
    void openAsProject(Lesson lesson, LessonBlock block);

    /** Відкриває вправу в редакторі. */
    void openExercise(String taskKey, LessonExercise exercise);

    /** Позначає урок пройденим і гортає далі. */
    void finishLesson(Lesson lesson);

    boolean hasNext(Lesson lesson);

    LearnProgress progress();
}
