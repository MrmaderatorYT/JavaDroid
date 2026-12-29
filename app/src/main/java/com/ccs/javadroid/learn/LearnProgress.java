package com.ccs.javadroid.learn;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Де читач зупинився і що вже зробив.
 *
 * <p>Усе прив'язано до id уроку та порядкового номера квізу чи вправи в ньому,
 * тож прогрес спільний для обох мов.</p>
 */
public final class LearnProgress {

    private static final String FILE = "learn_progress";

    private final SharedPreferences prefs;
    private final String courseId;

    public LearnProgress(Context context, String courseId) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
        this.courseId = courseId;
    }

    // ── Lessons ─────────────────────────────────────────────────────────────

    public Set<String> completedLessons() {
        // The set SharedPreferences returns must not be modified, hence the copy.
        return new HashSet<>(prefs.getStringSet("done." + courseId, new HashSet<>()));
    }

    public boolean isCompleted(String lessonId) {
        return prefs.getStringSet("done." + courseId, new HashSet<>()).contains(lessonId);
    }

    public void setCompleted(String lessonId, boolean completed) {
        Set<String> done = completedLessons();
        if (completed ? done.add(lessonId) : done.remove(lessonId)) {
            prefs.edit().putStringSet("done." + courseId, done).apply();
        }
    }

    /** Урок, який був відкритий останнім, або null. */
    public String lastLesson() {
        return prefs.getString("last." + courseId, null);
    }

    public void setLastLesson(String lessonId) {
        prefs.edit().putString("last." + courseId, lessonId).apply();
    }

    /**
     * Куди веде кнопка «Продовжити»: останній відкритий урок, а якщо його вже
     * пройдено — перший непройдений після нього.
     */
    public Lesson resumeLesson(List<Lesson> lessons) {
        if (lessons.isEmpty()) return null;
        Set<String> done = completedLessons();
        String last = lastLesson();
        int start = 0;
        for (int i = 0; i < lessons.size(); i++) {
            if (lessons.get(i).id.equals(last)) start = i;
        }
        for (int i = 0; i < lessons.size(); i++) {
            Lesson lesson = lessons.get((start + i) % lessons.size());
            if (!done.contains(lesson.id)) return lesson;
        }
        return lessons.get(start);
    }

    /** Перший видимий блок уроку, щоб повернутися на те саме місце. */
    public int position(String lessonId) {
        return prefs.getInt("pos." + courseId + "." + lessonId, 0);
    }

    public void setPosition(String lessonId, int block) {
        prefs.edit().putInt("pos." + courseId + "." + lessonId, block).apply();
    }

    // ── Bookmarks ───────────────────────────────────────────────────────────

    public Set<String> savedLessons() {
        return new HashSet<>(prefs.getStringSet("saved." + courseId, new HashSet<>()));
    }

    public void setSaved(String lessonId, boolean saved) {
        Set<String> all = savedLessons();
        if (saved ? all.add(lessonId) : all.remove(lessonId)) {
            prefs.edit().putStringSet("saved." + courseId, all).apply();
        }
    }

    // ── Text size ───────────────────────────────────────────────────────────

    /** Розмір тексту уроку у відсотках, спільний для всіх курсів. */
    public int textSize() {
        return prefs.getInt("textSize", 100);
    }

    public void setTextSize(int percent) {
        prefs.edit().putInt("textSize", percent).apply();
    }

    // ── Quizzes and exercises ───────────────────────────────────────────────

    public boolean isSolved(String taskKey) {
        return prefs.getStringSet("solved." + courseId, new HashSet<>()).contains(taskKey);
    }

    public void setSolved(String taskKey) {
        Set<String> solved = new HashSet<>(
                prefs.getStringSet("solved." + courseId, new HashSet<>()));
        if (solved.add(taskKey)) {
            prefs.edit().putStringSet("solved." + courseId, solved).apply();
        }
    }

    /** Незакінчений розв'язок вправи або null. */
    public String draft(String taskKey) {
        return prefs.getString("draft." + courseId + "." + taskKey, null);
    }

    public void setDraft(String taskKey, String code) {
        SharedPreferences.Editor editor = prefs.edit();
        String key = "draft." + courseId + "." + taskKey;
        if (code == null) editor.remove(key); else editor.putString(key, code);
        editor.apply();
    }
}
