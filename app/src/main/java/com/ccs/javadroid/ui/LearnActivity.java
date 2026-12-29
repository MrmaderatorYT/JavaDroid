package com.ccs.javadroid.ui;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ccs.javadroid.R;
import com.ccs.javadroid.learn.Course;
import com.ccs.javadroid.learn.CourseOutlineAdapter;
import com.ccs.javadroid.learn.CourseRegistry;
import com.ccs.javadroid.learn.LearnProgress;
import com.ccs.javadroid.learn.LessonActivity;
import com.ccs.javadroid.util.AppPreferences;
import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.FullScreenHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Навчальний центр: вибір курсу та його мови, пошук у тексті уроків і зміст із прогресом.
 * Використовує нативні моделі {@link CourseRegistry} (без HTML/WebView).
 */
public class LearnActivity extends AppCompatActivity {

    private static final String STATE_COURSE = "course";

    private AppTheme theme;
    private RecyclerView outline;
    private Spinner courseSpinner;
    private TextView languageButton;
    private EditText search;
    private ArrayAdapter<String> courseTitles;

    private CourseRegistry registry;
    private List<Course> courses;
    private int currentCourse;
    private CourseOutlineAdapter adapter;
    /** Який курс якою мовою зараз на екрані, щоб не будувати той самий зміст двічі. */
    private String shown;
    private final ExecutorService searchThread = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppPreferences prefs = new AppPreferences(this);
        theme = AppTheme.byId(prefs.getThemeId(), prefs);
        setTheme(theme.dark ? R.style.Theme_JavaDroid : R.style.Theme_JavaDroid_Light);

        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_learn);
        FullScreenHelper.enable(this);
        if (savedInstanceState != null) currentCourse = savedInstanceState.getInt(STATE_COURSE);

        Toolbar toolbar = findViewById(R.id.learnToolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setDisplayShowTitleEnabled(false);
        }
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.setBackgroundColor(theme.toolbar);
        if (toolbar.getNavigationIcon() != null) {
            toolbar.getNavigationIcon().mutate().setTint(theme.text);
        }

        findViewById(android.R.id.content).setBackgroundColor(theme.bg);
        findViewById(R.id.learnRoot).setBackgroundColor(theme.bg);
        findViewById(R.id.learnToolbarSep).setBackgroundColor(theme.separator);
        findViewById(R.id.learnSearchSep).setBackgroundColor(theme.separator);

        courseSpinner = findViewById(R.id.spinnerCourse);
        languageButton = findViewById(R.id.btnLanguage);
        languageButton.setTextColor(theme.accent);
        languageButton.setOnClickListener(v -> switchLanguage());

        outline = findViewById(R.id.rvChapters);
        outline.setLayoutManager(new LinearLayoutManager(this));
        outline.setItemAnimator(null);
        outline.setBackgroundColor(theme.bg);

        search = findViewById(R.id.etLearnSearch);
        search.setTextColor(theme.text);
        search.setHintTextColor(theme.textDim);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                if (adapter != null) adapter.search(text.toString());
            }
        });

        loadCatalog();
    }

    /**
     * Каталог читається з assets і розбирається як JSON — на головному потоці це
     * тримало б екран порожнім до кінця розбору, тому список курсів з'являється
     * щойно каталог готовий.
     */
    private void loadCatalog() {
        new Thread(() -> {
            CourseRegistry loaded = CourseRegistry.getInstance(getApplicationContext());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                bindCatalog(loaded);
            });
        }, "course-catalog").start();
    }

    private void bindCatalog(CourseRegistry loaded) {
        registry = loaded;
        courses = loaded.getCourses();
        if (currentCourse >= courses.size()) currentCourse = 0;

        courseTitles = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item,
                new ArrayList<>()) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(theme.text);
                view.setTextSize(14);
                return view;
            }

            @Override
            public View getDropDownView(int position, View convertView,
                                        @NonNull ViewGroup parent) {
                TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                view.setTextColor(theme.text);
                view.setBackgroundColor(theme.toolbar);
                return view;
            }
        };
        courseTitles.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        fillTitles();
        courseSpinner.setAdapter(courseTitles);
        courseSpinner.setSelection(currentCourse);
        courseSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                currentCourse = position;
                showCourse();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        showCourse();
    }

    private void fillTitles() {
        courseTitles.clear();
        for (Course course : courses) courseTitles.add(course.title(registry.getLanguage()));
    }

    private void switchLanguage() {
        if (registry == null) return;
        registry.setLanguage(registry.isEnglish() ? CourseRegistry.LANG_UK
                : CourseRegistry.LANG_EN);
        fillTitles();
        courseSpinner.setSelection(currentCourse);
        showCourse();
    }

    private void showCourse() {
        Course course = courses.get(currentCourse);
        int language = registry.getLanguage();
        languageButton.setText(registry.isEnglish() ? "EN" : "УК");
        String wanted = course.id + language;
        if (wanted.equals(shown)) return;
        shown = wanted;
        adapter = new CourseOutlineAdapter(this, course, theme, language,
                new LearnProgress(this, course.id), searchThread,
                (lesson, block) -> openLesson(course.id, lesson.id, block));
        adapter.search(search.getText().toString());
        outline.setAdapter(adapter);
    }

    /** @param block знайдений пошуком блок або -1 */
    private void openLesson(String courseId, String lessonId, int block) {
        Intent intent = new Intent(this, LessonActivity.class);
        intent.putExtra(LessonActivity.EXTRA_COURSE, courseId);
        intent.putExtra(LessonActivity.EXTRA_LESSON, lessonId);
        if (block >= 0) {
            intent.putExtra(LessonActivity.EXTRA_BLOCK, block);
            intent.putExtra(LessonActivity.EXTRA_WORDS, search.getText().toString());
        }
        startActivity(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) adapter.refreshProgress();
    }

    @Override
    protected void onDestroy() {
        searchThread.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt(STATE_COURSE, currentCourse);
    }
}
