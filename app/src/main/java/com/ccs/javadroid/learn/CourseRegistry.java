package com.ccs.javadroid.learn;

import android.content.Context;
import android.content.SharedPreferences;

import com.ccs.javadroid.util.AppPreferences;

import java.util.List;
import java.util.Locale;

/**
 * Реєстр матеріалів. Опис курсу читається з assets, а текст уроку — лише під час відкриття.
 *
 * <p>Мова — глобальна для всього центру матеріалів (uk/en), зберігається тут.</p>
 */
public final class CourseRegistry {

    /** Українська. */
    public static final int LANG_UK = 0;
    /** Англійська. */
    public static final int LANG_EN = 1;

    private static final String KEY_LANGUAGE = "language";

    private static volatile CourseRegistry instance;

    private final List<Course> courses;
    private final SharedPreferences prefs;
    private volatile int language;

    private CourseRegistry(Context context) {
        courses = new CourseAssetRepository(context).loadCatalog();
        prefs = context.getSharedPreferences("learn_progress", Context.MODE_PRIVATE);
        language = prefs.getInt(KEY_LANGUAGE, appLanguage(context));
    }

    /** Поки читач не вибрав мову курсу сам, вона така, як у застосунку. */
    private static int appLanguage(Context context) {
        String tag = new AppPreferences(context).getAppLanguage();
        Locale locale = tag.isEmpty() ? Locale.getDefault() : Locale.forLanguageTag(tag);
        return "uk".equals(locale.getLanguage()) ? LANG_UK : LANG_EN;
    }

    // ── Singleton ────────────────────────────────────────────────────────

    public static CourseRegistry getInstance(Context context) {
        if (instance == null) {
            synchronized (CourseRegistry.class) {
                if (instance == null) instance = new CourseRegistry(context.getApplicationContext());
            }
        }
        return instance;
    }

    public List<Course> getCourses() {
        return courses;
    }

    public Course getCourse(String id) {
        for (Course s : courses) {
            if (s.id.equals(id)) return s;
        }
        return null;
    }

    public int getLanguage() {
        return language;
    }

    public void setLanguage(int lang) {
        if (lang == LANG_UK || lang == LANG_EN) {
            this.language = lang;
            prefs.edit().putInt(KEY_LANGUAGE, lang).apply();
        }
    }

    public boolean isEnglish() {
        return language == LANG_EN;
    }
}
