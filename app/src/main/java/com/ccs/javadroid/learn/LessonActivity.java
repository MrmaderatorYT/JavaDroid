package com.ccs.javadroid.learn;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.viewpager2.widget.ViewPager2;

import com.ccs.javadroid.R;
import com.ccs.javadroid.project.ProjectTemplates;
import com.ccs.javadroid.tools.compilers.ProjectCompiler;
import com.ccs.javadroid.ui.AnchoredMenu;
import com.ccs.javadroid.ui.Dialogs;
import com.ccs.javadroid.ui.FileOpenActivity;
import com.ccs.javadroid.ui.MainActivity;
import com.ccs.javadroid.util.AppPreferences;
import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.EditorSettingsApplier;
import com.ccs.javadroid.util.FullScreenHelper;
import com.ccs.javadroid.util.languages.AstJavaLanguage;

import java.io.File;
import java.util.List;

import io.github.rosemoe.sora.widget.CodeEditor;

/**
 * Один урок на весь екран: текст із прикладами, які запускаються на місці, та
 * пісочниця з повноцінним {@link CodeEditor}, де розв'язують вправи.
 */
public class LessonActivity extends AppCompatActivity implements LessonHost {

    public static final String EXTRA_COURSE = "course_id";
    public static final String EXTRA_LESSON = "lesson_id";
    /** Блок, на якому відкрити урок, і слова пошуку, які в ньому підсвітити. */
    public static final String EXTRA_BLOCK = "block";
    public static final String EXTRA_WORDS = "words";

    private static final String STATE_LESSON = "lesson";
    private static final String STATE_PLAYGROUND = "playground";
    private static final String STATE_FULLSCREEN = "fullscreen";
    private static final String STATE_CODE = "code";
    private static final String STATE_ORIGINAL = "original";
    private static final String STATE_ENGINE = "engine";
    private static final String STATE_TASK = "task";

    private static final int[] TEXT_SIZES = {85, 100, 115, 130, 150, 175};

    private static final long OUTPUT_REFRESH_MS = 80;

    private static final String DEFAULT_PLAYGROUND_CODE =
            "public class Main {\n"
            + "    public static void main(String[] args) {\n"
            + "        int a = 10;\n"
            + "        int b = 20;\n"
            + "        System.out.println(\"a + b = \" + (a + b));\n"
            + "    }\n"
            + "}\n";

    private final Handler main = new Handler(Looper.getMainLooper());

    private AppPreferences appPrefs;
    private AppTheme theme;
    private CourseRegistry courseRegistry;
    private LearnProgress progress;

    private ViewPager2 pager;
    private LessonPagerAdapter pages;
    private List<Lesson> lessons;
    private int currentIndex;

    /**
     * The run on screen now. The compiler goes silent for a run that was
     * stopped or replaced, so whoever started it has to be told from here.
     */
    private RunCallback activeRun;

    // ── Playground ──────────────────────────────────────────────────────────

    private View playgroundBar;
    private View playgroundContainer;
    private TextView playgroundToggle;
    private TextView playgroundTitle;
    private TextView playgroundRun;
    private TextView playgroundExpand;
    private CodeEditor playgroundEditor;
    private TextView playgroundOutput;
    private ScrollView playgroundOutputScroll;
    private ErrorHelp.Offer playgroundExplain;
    private boolean playgroundVisible;
    private boolean playgroundFullscreen;
    private boolean playgroundRunning;

    /** Код, до якого повертає «Скинути». */
    private String playgroundOriginal = DEFAULT_PLAYGROUND_CODE;
    private int playgroundEngine = LessonBlock.ENGINE_ART;
    /** Вправа, яку зараз розв'язують, або null. */
    private LessonExercise exercise;
    private String exerciseKey;

    private final OnBackPressedCallback onBack = new OnBackPressedCallback(true) {
        @Override
        public void handleOnBackPressed() {
            // A menu takes no focus, so the back key comes here instead of it.
            if (AnchoredMenu.dismissOpen()) return;
            if (playgroundVisible) hidePlayground(); else finish();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        appPrefs = new AppPreferences(this);
        theme = AppTheme.byId(appPrefs.getThemeId(), appPrefs);
        setTheme(theme.dark ? R.style.Theme_JavaDroid : R.style.Theme_JavaDroid_Light);

        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_material);
        FullScreenHelper.enable(this);

        String courseId = getIntent().getStringExtra(EXTRA_COURSE);
        String lessonId = savedInstanceState != null
                ? savedInstanceState.getString(STATE_LESSON)
                : getIntent().getStringExtra(EXTRA_LESSON);

        courseRegistry = CourseRegistry.getInstance(getApplicationContext());
        Course course = courseRegistry.getCourse(courseId);
        if (course == null) {
            Toast.makeText(this, R.string.learn_course_missing, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        progress = new LearnProgress(this, courseId);
        lessons = course.allMaterials();
        for (int i = 0; i < lessons.size(); i++) {
            if (lessons.get(i).id.equals(lessonId)) {
                currentIndex = i;
                break;
            }
        }

        applyTheme();
        initPlayground();

        int language = courseRegistry.getLanguage();
        pager = findViewById(R.id.pagerMaterial);
        pager.setBackgroundColor(theme.bg);
        pages = new LessonPagerAdapter(lessons, theme, language, this);
        String words = getIntent().getStringExtra(EXTRA_WORDS);
        if (words != null) {
            pages.highlight(getIntent().getStringExtra(EXTRA_LESSON), LessonSearch.words(words));
            // Item 0 of a page is the lesson's title.
            if (savedInstanceState == null) {
                progress.setPosition(lessonId, getIntent().getIntExtra(EXTRA_BLOCK, 0) + 1);
            }
        }
        pager.setAdapter(pages);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                currentIndex = position;
                progress.setLastLesson(lessons.get(position).id);
                updateNavigation();
                warmNeighbours(language);
            }
        });
        pager.setCurrentItem(currentIndex, false);
        progress.setLastLesson(lessons.get(currentIndex).id);

        findViewById(R.id.btnMaterialBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnTextSize).setOnClickListener(this::chooseTextSize);
        findViewById(R.id.btnBookmark).setOnClickListener(v -> toggleBookmark());
        findViewById(R.id.btnMaterialPrev).setOnClickListener(v -> navigate(-1));
        findViewById(R.id.btnMaterialNext).setOnClickListener(v -> navigate(1));
        getOnBackPressedDispatcher().addCallback(this, onBack);

        updateNavigation();
        if (savedInstanceState != null) restorePlayground(savedInstanceState);
    }

    private void applyTheme() {
        findViewById(android.R.id.content).setBackgroundColor(theme.bg);
        findViewById(R.id.materialRoot).setBackgroundColor(theme.bg);
        for (int id : new int[] {R.id.materialToolbar, R.id.materialBottomBar,
                R.id.playgroundDividerBar, R.id.playgroundConsoleHeader}) {
            findViewById(id).setBackgroundColor(theme.toolbar);
        }
        for (int id : new int[] {R.id.materialToolbarSep, R.id.materialBottomSep,
                R.id.playgroundConsoleSep}) {
            findViewById(id).setBackgroundColor(theme.separator);
        }
        for (int id : new int[] {R.id.btnMaterialBack, R.id.tvMaterialTitle,
                R.id.btnTextSize, R.id.btnMaterialPrev, R.id.btnMaterialNext}) {
            ((TextView) findViewById(id)).setTextColor(theme.text);
        }
        for (int id : new int[] {R.id.tvMaterialPosition, R.id.btnPlaygroundClear,
                R.id.btnPlaygroundExpand, R.id.btnPlaygroundClose,
                R.id.tvPlaygroundConsoleTitle, R.id.btnPlaygroundConsoleClear}) {
            ((TextView) findViewById(id)).setTextColor(theme.textDim);
        }
        for (int id : new int[] {R.id.btnPlaygroundToggle, R.id.tvPlaygroundHeader}) {
            ((TextView) findViewById(id)).setTextColor(theme.accent);
        }
        findViewById(R.id.playgroundConsoleLayout).setBackgroundColor(theme.consoleBg);
    }

    // ── Navigation ──────────────────────────────────────────────────────────

    /**
     * A lesson's text lives in its own asset file, so reaching a page costs a
     * read and a parse. {@link Lesson#content(int)} caches what it reads, so
     * paying for the two neighbours here means the reader never pays for them
     * mid-swipe.
     */
    private void warmNeighbours(int language) {
        final int index = currentIndex;
        new Thread(() -> {
            for (int i : new int[] {index + 1, index - 1}) {
                if (i >= 0 && i < lessons.size()) lessons.get(i).content(language);
            }
        }, "lesson-warmup").start();
    }

    private void updateNavigation() {
        ((TextView) findViewById(R.id.tvMaterialTitle)).setText(
                InlineMarkup.parse(lessons.get(currentIndex).title(courseRegistry.getLanguage()))
                        .text);
        findViewById(R.id.btnMaterialPrev).setVisibility(
                currentIndex > 0 ? View.VISIBLE : View.INVISIBLE);
        findViewById(R.id.btnMaterialNext).setVisibility(
                currentIndex < lessons.size() - 1 ? View.VISIBLE : View.INVISIBLE);
        ((TextView) findViewById(R.id.tvMaterialPosition)).setText(getString(
                R.string.material_position, currentIndex + 1, lessons.size()));
        updateBookmark();
    }

    private void updateBookmark() {
        boolean saved = progress.savedLessons().contains(lessons.get(currentIndex).id);
        TextView button = findViewById(R.id.btnBookmark);
        button.setText(saved ? "★" : "☆");
        button.setTextColor(saved ? theme.accent : theme.text);
        button.setContentDescription(getString(saved ? R.string.learn_unsave
                : R.string.learn_save));
    }

    private void toggleBookmark() {
        String id = lessons.get(currentIndex).id;
        boolean save = !progress.savedLessons().contains(id);
        progress.setSaved(id, save);
        updateBookmark();
        Toast.makeText(this, save ? R.string.learn_saved_toast : R.string.learn_unsaved_toast,
                Toast.LENGTH_SHORT).show();
    }

    private void chooseTextSize(View button) {
        int current = progress.textSize();
        AnchoredMenu menu = AnchoredMenu.with(this, theme)
                .title(getString(R.string.learn_text_size));
        for (int percent : TEXT_SIZES) {
            menu.checkable(percent + " %", percent == current, () -> {
                progress.setTextSize(percent);
                pages.refreshText();
            });
        }
        menu.showBelow(button);
    }

    private void navigate(int delta) {
        int target = currentIndex + delta;
        if (target >= 0 && target < lessons.size()) pager.setCurrentItem(target, true);
    }

    @Override
    public boolean hasNext(Lesson lesson) {
        return lessons.indexOf(lesson) < lessons.size() - 1;
    }

    @Override
    public void finishLesson(Lesson lesson) {
        progress.setCompleted(lesson.id, true);
        // Opened again, a finished lesson is reread from the top.
        progress.setPosition(lesson.id, 0);
        if (hasNext(lesson)) {
            navigate(1);
        } else {
            Toast.makeText(this, R.string.learn_course_finished, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    public LearnProgress progress() {
        return progress;
    }

    @Override
    public Context context() {
        return this;
    }

    // ── Running ─────────────────────────────────────────────────────────────

    @Override
    public void runSnippet(LessonBlock block, RunCallback callback) {
        LessonSnippetRunner.run(this, block, beginRun(callback));
    }

    /** Замінює запуск, що триває, новим і пропускає далі лише події нового. */
    private RunCallback beginRun(RunCallback callback) {
        // Not only a run of ours: the editor may have left its own going.
        if (activeRun != null) stopRun(); else ProjectCompiler.stopCurrent();
        activeRun = callback;
        return new RunCallback() {
            @Override
            public void onProgress(String message) {
                if (activeRun == callback) callback.onProgress(message);
            }

            @Override
            public void onOutput(String chunk) {
                if (activeRun == callback) callback.onOutput(chunk);
            }

            @Override
            public void onResult(String output) {
                if (activeRun != callback) return;
                activeRun = null;
                callback.onResult(output);
            }
        };
    }

    @Override
    public void stopRun() {
        RunCallback stopped = activeRun;
        if (stopped == null) return;
        activeRun = null;
        ProjectCompiler.stopCurrent();
        stopped.onResult(null);
    }

    // ── Project from an example ─────────────────────────────────────────────

    @Override
    public void openAsProject(Lesson lesson, LessonBlock block) {
        float density = getResources().getDisplayMetrics().density;
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        name.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_DONE);
        name.setHint(R.string.learn_project_name);
        name.setText(LessonProject.suggestName(this, lesson));
        name.setTextColor(theme.text);
        name.setHintTextColor(theme.textDim);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(Math.round(20 * density), Math.round(8 * density),
                Math.round(20 * density), 0);
        box.addView(name);

        AlertDialog dialog = Dialogs.rounded(this)
                .setTitle(R.string.learn_project_title)
                .setView(box)
                .setPositiveButton(R.string.learn_project_create, null)
                .setNegativeButton(R.string.dialog_cancel, null)
                .show();
        Dialogs.style(dialog, theme);
        // Set here, because a listener given to the builder always closes the dialog.
        Button create = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        create.setOnClickListener(v -> {
            String typed = name.getText().toString().trim();
            if (typed.isEmpty() || !typed.equals(ProjectTemplates.sanitizeName(typed))) {
                name.setError(getString(R.string.learn_project_bad_name));
            } else if (LessonProject.exists(this, typed)) {
                name.setError(getString(R.string.learn_project_exists));
            } else {
                create.setEnabled(false);
                createProject(typed, block, dialog);
            }
        });
    }

    private void createProject(String name, LessonBlock block, AlertDialog dialog) {
        Context app = getApplicationContext();
        String source = LessonProject.source(block.executionText);
        new Thread(() -> {
            File root = null;
            String problem = null;
            try {
                root = LessonProject.create(app, name, source, block.engine);
            } catch (Exception e) {
                problem = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            File created = root;
            String failure = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                dialog.dismiss();
                if (created == null) {
                    Toast.makeText(this, getString(R.string.learn_project_failed, failure),
                            Toast.LENGTH_LONG).show();
                } else {
                    openEditor(created, LessonProject.sourceFile(created, source));
                }
            });
        }, "lesson-project").start();
    }

    private void openEditor(File root, File file) {
        stopRun();
        appPrefs.setProjectRoot(root.getAbsolutePath());
        appPrefs.addRecentProject(root.getAbsolutePath());
        startActivity(new Intent(this, MainActivity.class)
                .putExtra(FileOpenActivity.EXTRA_OPEN_FILE, file.getAbsolutePath())
                .putExtra(MainActivity.EXTRA_BACK_TO_CALLER, true));
    }

    // ── Playground ──────────────────────────────────────────────────────────

    private void initPlayground() {
        playgroundBar = findViewById(R.id.playgroundDividerBar);
        playgroundContainer = findViewById(R.id.playgroundContainer);
        playgroundToggle = findViewById(R.id.btnPlaygroundToggle);
        playgroundTitle = findViewById(R.id.tvPlaygroundHeader);
        playgroundRun = findViewById(R.id.btnPlaygroundRun);
        playgroundExpand = findViewById(R.id.btnPlaygroundExpand);
        playgroundEditor = findViewById(R.id.playgroundEditor);
        playgroundOutput = findViewById(R.id.tvPlaygroundOutput);
        playgroundOutputScroll = findViewById(R.id.playgroundOutputScroll);
        playgroundExplain = new ErrorHelp.Offer(this, findViewById(R.id.btnPlaygroundExplain));

        playgroundToggle.setOnClickListener(v -> {
            if (playgroundVisible) hidePlayground(); else showPlayground();
        });
        playgroundRun.setOnClickListener(v -> {
            if (playgroundRunning) stopRun(); else runPlayground();
        });
        findViewById(R.id.btnPlaygroundClear).setOnClickListener(v -> {
            playgroundEditor.setText(playgroundOriginal);
            showOutput("", theme.consoleText);
        });
        playgroundExpand.setOnClickListener(v -> {
            playgroundFullscreen = !playgroundFullscreen;
            layoutPlayground();
        });
        findViewById(R.id.btnPlaygroundClose).setOnClickListener(v -> hidePlayground());
        findViewById(R.id.btnPlaygroundConsoleClear).setOnClickListener(
                v -> {
                    playgroundExplain.clear();
                    showOutput("", theme.consoleText);
                });

        EditorSettingsApplier.apply(playgroundEditor, appPrefs, theme);
        playgroundEditor.setEditorLanguage(new AstJavaLanguage(this, null));
        playgroundEditor.setText(playgroundOriginal);
        updateRunButton();
    }

    private void showPlayground() {
        // Half of a phone lying on its side is three lines of code.
        playgroundFullscreen = isLandscape();
        playgroundVisible = true;
        layoutPlayground();
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void hidePlayground() {
        saveDraft();
        hideKeyboard();
        playgroundVisible = false;
        layoutPlayground();
    }

    /** In landscape the keyboard covers the console, and the reader wants the result. */
    private void hideKeyboard() {
        InputMethodManager keyboard =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) {
            keyboard.hideSoftInputFromWindow(playgroundEditor.getWindowToken(), 0);
        }
    }

    private void layoutPlayground() {
        boolean fullscreen = playgroundVisible && playgroundFullscreen;
        playgroundBar.setVisibility(playgroundVisible ? View.VISIBLE : View.GONE);
        playgroundContainer.setVisibility(playgroundVisible ? View.VISIBLE : View.GONE);
        findViewById(R.id.pagerMaterial).setVisibility(fullscreen ? View.GONE : View.VISIBLE);
        findViewById(R.id.materialBottomBar).setVisibility(fullscreen ? View.GONE : View.VISIBLE);
        playgroundExpand.setText(fullscreen ? "⤡" : "⤢");
        playgroundToggle.setText(playgroundVisible ? R.string.lesson_playground_hide
                : R.string.lesson_playground_show);
    }

    @Override
    public void openPlayground(LessonBlock block) {
        saveDraft();
        exercise = null;
        exerciseKey = null;
        String code = LessonMarkdown.hasMain(block.executionText) ? block.executionText
                : LessonSnippetSource.wrapStatements(block.executionText);
        load(code, code, block.engine);
        showOutput(getString(R.string.learn_playground_loaded), theme.textDim);
        showPlayground();
    }

    @Override
    public void openExercise(String taskKey, LessonExercise task) {
        saveDraft();
        exercise = task;
        exerciseKey = taskKey;
        String draft = progress.draft(taskKey);
        load(draft != null ? draft : task.starter, task.starter, task.engine);
        showOutput(getString(R.string.learn_playground_exercise_loaded), theme.textDim);
        showPlayground();
    }

    private void load(String code, String original, int engine) {
        if (playgroundRunning) stopRun();
        playgroundOriginal = original;
        playgroundEngine = engine;
        playgroundEditor.setText(code);
        updateRunButton();
    }

    private void saveDraft() {
        if (exercise == null) return;
        String code = playgroundEditor.getText().toString();
        progress.setDraft(exerciseKey, code.equals(exercise.starter) ? null : code);
    }

    private void updateRunButton() {
        playgroundTitle.setText(exercise != null ? InlineMarkup.parse(exercise.title).text
                : getString(R.string.learn_playground_title));
        playgroundRun.setText(playgroundRunning ? R.string.learn_stop
                : exercise != null ? R.string.learn_playground_check : R.string.lesson_run);
        playgroundRun.setBackground(LearnUi.card(this,
                playgroundRunning ? 0xFFB3403A : 0xFF2E7D32, 0, 14));
    }

    private void runPlayground() {
        String code = playgroundEditor.getText().toString();
        if (code.trim().isEmpty()) {
            showOutput(getString(R.string.learn_playground_empty), theme.textDim);
            return;
        }
        saveDraft();
        hideKeyboard();
        // The reader may open another exercise before this one has finished.
        LessonExercise checked = exercise;
        String checkedKey = exerciseKey;
        RunOutput printed = new RunOutput();
        RunCallback callback = beginRun(new RunCallback() {
            private boolean refreshPending;

            @Override
            public void onProgress(String message) {
                if (printed.isEmpty()) showOutput(message, theme.textDim);
            }

            @Override
            public void onOutput(String chunk) {
                printed.append(chunk);
                if (refreshPending) return;
                refreshPending = true;
                main.postDelayed(() -> {
                    refreshPending = false;
                    if (playgroundRunning) showOutput(withTrimNotice(printed), theme.consoleText);
                }, OUTPUT_REFRESH_MS);
            }

            @Override
            public void onResult(String output) {
                playgroundRunning = false;
                updateRunButton();
                if (output == null) {
                    printed.append((printed.isEmpty() ? "" : "\n")
                            + getString(R.string.learn_stopped));
                    showOutput(withTrimNotice(printed), theme.consoleText);
                    return;
                }
                boolean silent = output.trim().isEmpty();
                printed.set(silent ? getString(R.string.lesson_no_output)
                        : LessonExercise.normalize(output));
                showOutput(withTrimNotice(printed), silent ? theme.textDim
                        : LessonConsole.isError(output) ? theme.errorText
                        : theme.consoleText);
                playgroundExplain.look(theme, output);
                if (checked != null) showVerdict(checked, checkedKey, output);
            }
        });
        playgroundRunning = true;
        updateRunButton();
        playgroundExplain.clear();
        showOutput("", theme.textDim);
        LessonSnippetRunner.run(this, code, playgroundEngine, callback);
    }

    private void showVerdict(LessonExercise checked, String key, String output) {
        boolean right = checked.accepts(output);
        String verdict;
        if (right) {
            progress.setSolved(key);
            pages.refreshTask(key);
            verdict = getString(R.string.learn_exercise_right);
        } else if (LessonConsole.isError(output)) {
            return;   // The error itself says more than "line 1 differs".
        } else {
            LessonExercise.Difference difference = checked.firstDifference(output);
            String nothing = getString(R.string.learn_exercise_no_line);
            verdict = getString(R.string.learn_exercise_wrong, difference.line,
                    difference.expected == null ? nothing : difference.expected,
                    difference.actual == null ? nothing : difference.actual);
        }
        SpannableStringBuilder text = new SpannableStringBuilder(verdict);
        text.setSpan(new ForegroundColorSpan(right ? theme.successText : theme.errorText),
                0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append("\n\n").append(playgroundOutput.getText());
        playgroundOutput.setText(text);
        playgroundOutputScroll.post(() -> playgroundOutputScroll.scrollTo(0, 0));
    }

    private String withTrimNotice(RunOutput output) {
        return output.isTrimmed()
                ? getString(R.string.learn_output_trimmed) + output : output.toString();
    }

    private void showOutput(String text, int color) {
        playgroundOutput.setText(text);
        playgroundOutput.setTextColor(color);
        if (playgroundRunning) {
            playgroundOutputScroll.post(() -> playgroundOutputScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    // ── Lifecycle ───────────────────────────────────────────────────────────

    @Override
    protected void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        if (lessons == null) return;
        state.putString(STATE_LESSON, lessons.get(currentIndex).id);
        state.putBoolean(STATE_PLAYGROUND, playgroundVisible);
        // In landscape it is full screen anyway; that is not the reader's choice.
        state.putBoolean(STATE_FULLSCREEN, playgroundFullscreen && !isLandscape());
        state.putString(STATE_CODE, playgroundEditor.getText().toString());
        state.putString(STATE_ORIGINAL, playgroundOriginal);
        state.putInt(STATE_ENGINE, playgroundEngine);
        state.putString(STATE_TASK, exerciseKey);
    }

    private void restorePlayground(Bundle state) {
        exerciseKey = state.getString(STATE_TASK);
        exercise = findExercise(exerciseKey);
        if (exercise == null) exerciseKey = null;
        load(state.getString(STATE_CODE, DEFAULT_PLAYGROUND_CODE),
                state.getString(STATE_ORIGINAL, DEFAULT_PLAYGROUND_CODE),
                state.getInt(STATE_ENGINE));
        if (state.getBoolean(STATE_PLAYGROUND)) {
            showPlayground();
            playgroundFullscreen |= state.getBoolean(STATE_FULLSCREEN);
            layoutPlayground();
        }
    }

    private LessonExercise findExercise(String key) {
        if (key == null) return null;
        for (Lesson lesson : lessons) {
            if (!key.startsWith(lesson.id + "#")) continue;
            List<LessonBlock> blocks = lesson.content(courseRegistry.getLanguage());
            for (LessonBlock block : blocks) {
                if (block.type == LessonBlock.EXERCISE
                        && key.equals(LessonBlockAdapter.taskKey(lesson.id, blocks, block))) {
                    return block.exercise;
                }
            }
        }
        return null;
    }

    @Override
    protected void onPause() {
        if (lessons != null) saveDraft();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (activeRun != null) {
            // Nobody is left to show the output to.
            activeRun = null;
            ProjectCompiler.stopCurrent();
        }
        AnchoredMenu.dismissOpen();
        main.removeCallbacksAndMessages(null);
        if (playgroundEditor != null) playgroundEditor.release();
        super.onDestroy();
    }
}
