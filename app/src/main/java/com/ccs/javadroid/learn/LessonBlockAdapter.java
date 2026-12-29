package com.ccs.javadroid.learn;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ccs.javadroid.R;
import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.Colors;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Рендерить урок нативно (без WebView): назва, блоки, кнопка завершення.
 * Кольори з активної теми; код підсвічується через {@link JavaSyntaxHighlighter}.
 */
final class LessonBlockAdapter extends RecyclerView.Adapter<LessonBlockAdapter.VH> {

    private static final int TYPE_TITLE = 100;
    private static final int TYPE_FOOTER = 101;

    /** Rebinds only the run console, so the code keeps its scroll and selection. */
    private static final Object CONSOLE_CHANGED = new Object();
    private static final long CONSOLE_REFRESH_MS = 80;

    private static final int TASK_COLOR_RIGHT = 0xFF2E9E5B;
    private static final int TASK_COLOR_WRONG = 0xFFD9534F;

    private final Lesson lesson;
    private final String title;
    private final List<LessonBlock> blocks;
    private final AppTheme theme;
    private final LessonHost host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final IdentityHashMap<LessonBlock, RunState> runStates = new IdentityHashMap<>();
    private final IdentityHashMap<LessonBlock, QuizState> quizStates = new IdentityHashMap<>();
    private final IdentityHashMap<LessonBlock, ExerciseState> exerciseStates =
            new IdentityHashMap<>();
    /** Слова, за якими урок знайшли; їх видно в тексті. */
    private String[] highlighted = new String[0];

    LessonBlockAdapter(Lesson lesson, int language, AppTheme theme, LessonHost host) {
        this.lesson = lesson;
        this.blocks = lesson.content(language);
        this.theme = theme;
        this.host = host;
        this.title = lesson.title(language);
    }

    void highlight(String[] words) {
        highlighted = words;
    }

    private CharSequence marked(CharSequence text) {
        return LessonSpans.highlight(text, highlighted, theme);
    }

    private float textScale() {
        return host.progress().textSize() / 100f;
    }

    // ── Tasks ───────────────────────────────────────────────────────────────

    /** Ключ прогресу: той самий квіз чи вправа має його однаковим в обох мовах. */
    static String taskKey(String lessonId, List<LessonBlock> blocks, LessonBlock task) {
        int index = 0;
        for (LessonBlock block : blocks) {
            if (block == task) break;
            if (block.type == task.type) index++;
        }
        return lessonId + (task.type == LessonBlock.QUIZ ? "#q" : "#e") + index;
    }

    private String taskKey(LessonBlock task) {
        return taskKey(lesson.id, blocks, task);
    }

    // ── Adapter ─────────────────────────────────────────────────────────────

    @Override
    public int getItemCount() {
        return blocks.size() + 2;
    }

    @Override
    public int getItemViewType(int position) {
        if (position == 0) return TYPE_TITLE;
        if (position > blocks.size()) return TYPE_FOOTER;
        return blocks.get(position - 1).type;
    }

    /**
     * Every block type gets its own row layout.
     *
     * <p>A lesson is mostly paragraphs, and a paragraph row has no reason to pay
     * for inflating the code toolbar, its console and the note box.</p>
     */
    private static int layoutFor(int type) {
        switch (type) {
            case TYPE_TITLE:
            case LessonBlock.HEADING:
            case LessonBlock.SUBHEADING: return R.layout.item_lesson_heading;
            case LessonBlock.CODE:       return R.layout.item_lesson_code;
            case LessonBlock.LIST:
            case LessonBlock.NUMBERED:   return R.layout.item_lesson_list;
            case LessonBlock.NOTE:
            case LessonBlock.TIP:
            case LessonBlock.DEEP:
            case LessonBlock.WARNING:    return R.layout.item_lesson_note;
            case LessonBlock.TABLE:      return R.layout.item_lesson_table;
            case LessonBlock.DIAGRAM:    return R.layout.item_lesson_diagram;
            case LessonBlock.QUIZ:       return R.layout.item_lesson_quiz;
            case LessonBlock.EXERCISE:   return R.layout.item_lesson_exercise;
            case TYPE_FOOTER:            return R.layout.item_lesson_footer;
            default:                     return R.layout.item_lesson_paragraph;
        }
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(layoutFor(viewType), parent, false);
        return new VH(view, parent);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position, @NonNull List<Object> payloads) {
        if (payloads.isEmpty()) {
            onBindViewHolder(h, position);
        } else {
            LessonBlock block = blocks.get(position - 1);
            bindConsole(h, block, runState(block));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        int type = getItemViewType(position);
        if (type == TYPE_TITLE) {
            bindHeading(h, title, 24, 14);
            return;
        }
        if (type == TYPE_FOOTER) {
            bindFooter(h);
            return;
        }
        LessonBlock block = blocks.get(position - 1);
        switch (type) {
            case LessonBlock.HEADING:
                bindHeading(h, block.text, 20, 22);
                break;
            case LessonBlock.SUBHEADING:
                bindHeading(h, block.text, 17, 12);
                break;
            case LessonBlock.LIST:
            case LessonBlock.NUMBERED:
                bindList(h.reading(R.id.blockList, textScale()), block);
                break;
            case LessonBlock.CODE:
                bindCode(h, block);
                break;
            case LessonBlock.NOTE:
            case LessonBlock.TIP:
            case LessonBlock.DEEP:
            case LessonBlock.WARNING:
                bindNote(h, block);
                break;
            case LessonBlock.TABLE:
                bindTable(h, block);
                break;
            case LessonBlock.DIAGRAM: {
                TextView diagram = h.reading(R.id.blockDiagram, textScale());
                diagram.setText(marked(block.text));
                diagram.setTextColor(theme.consoleText);
                h.view(R.id.blockDiagramScroll).setBackground(
                        LearnUi.card(h.context(), theme.consoleBg, theme.separator, 8));
                break;
            }
            case LessonBlock.QUIZ:
                bindQuiz(h, block);
                break;
            case LessonBlock.EXERCISE:
                bindExercise(h, block);
                break;
            default:
                bindText(h.reading(R.id.blockParagraph, textScale()), block.text);
                break;
        }
    }

    void refreshTask(String taskKey) {
        if (!taskKey.startsWith(lesson.id + "#")) return;
        for (LessonBlock block : blocks) {
            if (block.type == LessonBlock.EXERCISE && taskKey(block).equals(taskKey)) {
                refresh(block, null);
                return;
            }
        }
    }

    private void refresh(LessonBlock block, Object payload) {
        int index = blocks.indexOf(block);
        if (index >= 0) notifyItemChanged(index + 1, payload);
    }

    // ── Text ────────────────────────────────────────────────────────────────

    private void bindText(TextView view, String text) {
        view.setText(marked(LessonSpans.inline(text, theme)));
        view.setTextColor(theme.text);
    }

    private void bindList(TextView view, LessonBlock block) {
        view.setText(marked(LessonSpans.list(block.text, block.type == LessonBlock.NUMBERED,
                theme, view.getResources().getDisplayMetrics().density * textScale())));
        view.setTextColor(theme.text);
    }

    private void bindHeading(VH h, String text, float sizeSp, float topDp) {
        TextView heading = h.text(R.id.blockHeading);
        heading.setText(marked(LessonSpans.inline(text, theme)));
        heading.setTextSize(sizeSp * textScale());
        heading.setTextColor(theme.text);
        heading.setPadding(heading.getPaddingLeft(), LearnUi.dp(h.context(), topDp),
                heading.getPaddingRight(), 0);
    }

    private void bindNote(VH h, LessonBlock block) {
        int label;
        int color;
        switch (block.type) {
            case LessonBlock.WARNING:
                label = R.string.learn_warning;
                color = 0xFFE8963A;
                break;
            case LessonBlock.TIP:
                label = R.string.learn_tip;
                color = 0xFF3FA66B;
                break;
            case LessonBlock.DEEP:
                label = R.string.learn_deep;
                color = 0xFF9B7BE0;
                break;
            default:
                label = R.string.learn_note;
                color = theme.accent;
                break;
        }
        h.view(R.id.blockNoteBox).setBackground(LearnUi.card(h.context(),
                Colors.blend(theme.bg, color, 0.10f), Colors.blend(theme.bg, color, 0.45f), 8));
        TextView labelView = h.text(R.id.blockNoteLabel);
        labelView.setText(label);
        labelView.setTextColor(Colors.blend(color, theme.text, 0.25f));
        bindText(h.reading(R.id.blockNoteText, textScale()), block.text);
    }

    private void bindFooter(VH h) {
        TextView finish = h.text(R.id.lessonFinish);
        finish.setText(host.hasNext(lesson) ? R.string.learn_finish_next
                : R.string.learn_finish_course);
        LearnUi.filledButton(finish, theme);
        finish.setOnClickListener(v -> host.finishLesson(lesson));
    }

    // ── Tables ──────────────────────────────────────────────────────────────

    /**
     * Columns share the screen while every word still fits on a line; only a
     * table too wide for that scrolls sideways.
     */
    private void bindTable(VH h, LessonBlock block) {
        LinearLayout table = (LinearLayout) h.view(R.id.blockTable);
        table.removeAllViews();
        Context context = h.context();
        String[] lines = block.text.split("\n");
        int headerRows = block.tableHeader == null ? 0 : 1;
        TextView[][] cells = new TextView[lines.length + headerRows][];
        int columns = 0;
        for (int row = 0; row < cells.length; row++) {
            boolean header = row < headerRows;
            String[] values = (header ? block.tableHeader : lines[row - headerRows])
                    .split("\t", -1);
            cells[row] = new TextView[values.length];
            columns = Math.max(columns, values.length);
            for (int column = 0; column < values.length; column++) {
                cells[row][column] = tableCell(context, values[column].trim(), header);
            }
        }

        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams)
                h.view(R.id.blockTableScroll).getLayoutParams();
        int available = h.parent.getWidth() > 0 ? h.parent.getWidth()
                : context.getResources().getDisplayMetrics().widthPixels;
        available -= margins.leftMargin + margins.rightMargin;
        int[] widths = columnWidths(cells, columns, available, LearnUi.dp(context, 220));

        for (int row = 0; row < cells.length; row++) {
            LinearLayout line = new LinearLayout(context);
            int fill = row < headerRows ? Colors.blend(theme.bg, theme.accent, 0.18f)
                    : (row - headerRows) % 2 == 0 ? theme.bg
                    : Colors.blend(theme.bg, theme.text, 0.05f);
            line.setBackgroundColor(fill);
            for (int column = 0; column < cells[row].length; column++) {
                line.addView(cells[row][column], new LinearLayout.LayoutParams(
                        widths[column], ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            table.addView(line);
        }
        View scroll = h.view(R.id.blockTableScroll);
        scroll.setBackground(LearnUi.card(context, theme.bg, theme.separator, 8));
        scroll.setClipToOutline(true);
        scroll.scrollTo(0, 0);
    }

    private TextView tableCell(Context context, String value, boolean header) {
        TextView cell = new TextView(context);
        cell.setText(marked(LessonSpans.inline(value, theme)));
        cell.setTextSize(13 * textScale());
        cell.setTextColor(theme.text);
        if (header) cell.setTypeface(Typeface.DEFAULT_BOLD);
        cell.setPadding(LearnUi.dp(context, 9), LearnUi.dp(context, 7),
                LearnUi.dp(context, 9), LearnUi.dp(context, 7));
        return cell;
    }

    private static int[] columnWidths(TextView[][] cells, int columns, int available, int cap) {
        int[] natural = new int[columns];
        int[] minimum = new int[columns];
        for (TextView[] row : cells) {
            for (int column = 0; column < row.length; column++) {
                TextView cell = row[column];
                CharSequence text = cell.getText();
                // One spare pixel: rounding down would wrap the last letter.
                int padding = cell.getPaddingLeft() + cell.getPaddingRight() + 1;
                natural[column] = Math.max(natural[column], padding + (int) Math.ceil(
                        Layout.getDesiredWidth(text, cell.getPaint())));
                int start = 0;
                for (int i = 0; i <= text.length(); i++) {
                    if (i < text.length() && !Character.isWhitespace(text.charAt(i))) continue;
                    if (i > start) {
                        minimum[column] = Math.max(minimum[column], padding + (int) Math.ceil(
                                Layout.getDesiredWidth(text, start, i, cell.getPaint())));
                    }
                    start = i + 1;
                }
            }
        }
        int naturalSum = 0;
        int minimumSum = 0;
        for (int column = 0; column < columns; column++) {
            naturalSum += natural[column];
            minimumSum += minimum[column];
        }
        int[] widths = new int[columns];
        for (int column = 0; column < columns; column++) {
            if (naturalSum <= available) {
                widths[column] = natural[column]
                        + (available - naturalSum) * natural[column] / Math.max(1, naturalSum);
            } else if (minimumSum <= available) {
                widths[column] = minimum[column] + (int) ((long) (available - minimumSum)
                        * (natural[column] - minimum[column]) / (naturalSum - minimumSum));
            } else {
                widths[column] = Math.max(minimum[column], Math.min(natural[column], cap));
            }
        }
        return widths;
    }

    // ── Code ────────────────────────────────────────────────────────────────

    private void bindCode(VH h, LessonBlock block) {
        int codeBg = Colors.blend(theme.consoleBg, theme.bg, 0.5f);
        View container = h.view(R.id.blockCodeContainer);
        container.setBackground(LearnUi.card(h.context(), codeBg, theme.separator, 8));
        container.setClipToOutline(true);
        // The rows inside have their own background; let the border show around them.
        int border = LearnUi.dp(h.context(), 1);
        container.setPadding(border, border, border, border);

        TextView code = h.reading(R.id.blockCode, textScale());
        code.setText(marked(JavaSyntaxHighlighter.highlight(block.text, theme)));
        code.setTextColor(theme.consoleText);
        h.view(R.id.blockCodeScroll).scrollTo(0, 0);

        bindPrintedOutput(h, block);

        boolean runnable = block.isRunnable();
        boolean special = block.expectation != LessonBlock.EXPECT_NORMAL;
        h.view(R.id.blockCodeToolbar).setVisibility(runnable || special
                ? View.VISIBLE : View.GONE);
        h.view(R.id.blockCodeToolbar).setBackgroundColor(
                Colors.blend(theme.consoleBg, theme.toolbar, 0.35f));
        TextView language = h.text(R.id.blockCodeLanguage);
        language.setTextColor(special
                ? Colors.blend(TASK_COLOR_WRONG, theme.text, 0.2f) : theme.textDim);
        language.setText(block.expectation == LessonBlock.EXPECT_COMPILE_FAIL
                ? R.string.learn_code_compile_fail
                : block.expectation == LessonBlock.EXPECT_THROWS
                ? R.string.learn_code_throws
                : block.engine == LessonBlock.ENGINE_JVM
                ? R.string.learn_code_jvm : R.string.learn_code_java);

        TextView playground = h.text(R.id.blockCodePlayground);
        TextView run = h.text(R.id.blockCodeRun);
        playground.setVisibility(runnable ? View.VISIBLE : View.GONE);
        run.setVisibility(runnable ? View.VISIBLE : View.GONE);
        TextView project = h.text(R.id.blockCodeProject);
        project.setVisibility(runnable ? View.VISIBLE : View.GONE);
        h.view(R.id.blockCodeConsole).setVisibility(View.GONE);
        if (!runnable) return;

        project.setTextColor(theme.textDim);
        project.setOnClickListener(v -> host.openAsProject(lesson, block));

        playground.setTextColor(theme.accent);
        playground.setOnClickListener(v -> host.openPlayground(block));

        RunState state = runState(block);
        run.setTextColor(state.running ? theme.errorText : theme.accent);
        run.setText(state.running ? R.string.learn_stop : R.string.lesson_run);
        run.setContentDescription(h.context().getString(
                state.running ? R.string.learn_stop : R.string.lesson_run_example));
        run.setOnClickListener(v -> {
            if (state.running) host.stopRun(); else start(block, state);
        });

        h.view(R.id.blockCodeConsole).setBackgroundColor(theme.consoleBg);
        h.text(R.id.blockCodeOutputLabel).setTextColor(theme.textDim);
        TextView clear = h.text(R.id.blockCodeClear);
        clear.setTextColor(theme.textDim);
        clear.setOnClickListener(v -> {
            state.output.set("");
            if (!state.running) state.status = "";
            state.error = false;
            state.explanations = List.of();
            refresh(block, CONSOLE_CHANGED);
        });
        TextView close = h.text(R.id.blockCodeClose);
        close.setTextColor(theme.textDim);
        close.setOnClickListener(v -> {
            state.expanded = false;
            refresh(block, CONSOLE_CHANGED);
        });
        bindConsole(h, block, state);
    }

    private void bindPrintedOutput(VH h, LessonBlock block) {
        boolean shown = block.output != null;
        h.view(R.id.blockCodePrinted).setVisibility(shown ? View.VISIBLE : View.GONE);
        if (!shown) return;
        h.view(R.id.blockCodePrinted).setBackgroundColor(theme.consoleBg);
        TextView label = h.text(R.id.blockCodePrintedLabel);
        label.setText(block.outputExact ? R.string.learn_printed_output
                : R.string.learn_sample_output);
        label.setTextColor(theme.textDim);
        TextView text = h.reading(R.id.blockCodePrintedText, textScale());
        text.setText(marked(block.output));
        text.setTextColor(theme.consoleText);
        h.view(R.id.blockCodePrintedScroll).scrollTo(0, 0);
    }

    private void bindConsole(VH h, LessonBlock block, RunState state) {
        h.view(R.id.blockCodeConsole).setVisibility(state.expanded ? View.VISIBLE : View.GONE);
        TextView output = h.reading(R.id.blockCodeOutput, textScale());
        output.setTextColor(state.error ? theme.errorText : theme.consoleText);
        String text = state.output.isEmpty() ? state.status : state.output.toString();
        output.setText(state.output.isTrimmed()
                ? h.context().getString(R.string.learn_output_trimmed) + text : text);
        ErrorHelp.bind(context(), h.text(R.id.blockCodeExplain), state.explanations, theme,
                lesson.id);
    }

    private RunState runState(LessonBlock block) {
        RunState state = runStates.get(block);
        if (state == null) {
            state = new RunState();
            runStates.put(block, state);
        }
        return state;
    }

    private void start(LessonBlock block, RunState state) {
        state.running = true;
        state.expanded = true;
        state.error = false;
        state.explanations = List.of();
        state.output.set("");
        state.status = "";
        refresh(block, null);
        host.runSnippet(block, new LessonHost.RunCallback() {
            private boolean refreshPending;

            @Override
            public void onProgress(String message) {
                state.status = message == null ? "" : message;
                refresh(block, CONSOLE_CHANGED);
            }

            @Override
            public void onOutput(String chunk) {
                state.output.append(chunk);
                // A tight println loop posts thousands of chunks a second.
                if (refreshPending) return;
                refreshPending = true;
                main.postDelayed(() -> {
                    refreshPending = false;
                    refresh(block, CONSOLE_CHANGED);
                }, CONSOLE_REFRESH_MS);
            }

            @Override
            public void onResult(String output) {
                state.running = false;
                state.status = "";
                if (output == null) {
                    String stopped = context().getString(R.string.learn_stopped);
                    if (state.output.isEmpty()) state.output.set(stopped);
                    else state.output.append("\n" + stopped);
                } else if (output.trim().isEmpty()) {
                    state.output.set("");
                    state.status = context().getString(R.string.lesson_no_output);
                } else {
                    state.output.set(LessonExercise.normalize(output));
                    state.error = LessonConsole.isError(output);
                    state.explanations = ErrorHelp.console(context(), output);
                }
                refresh(block, null);
            }
        });
    }

    private Context context() {
        return host.context();
    }

    // ── Quizzes ─────────────────────────────────────────────────────────────

    private void bindQuiz(VH h, LessonBlock block) {
        LessonQuiz quiz = block.quiz;
        String key = taskKey(block);
        QuizState state = quizStates.get(block);
        if (state == null) {
            state = new QuizState();
            state.revealed = host.progress().isSolved(key);
            state.right = state.revealed;
            quizStates.put(block, state);
        }
        final QuizState current = state;
        Context context = h.context();

        h.view(R.id.quizBox).setBackground(LearnUi.card(context,
                Colors.blend(theme.bg, theme.accent, 0.07f),
                Colors.blend(theme.bg, theme.accent, 0.4f), 10));
        TextView label = h.text(R.id.quizLabel);
        label.setText(quiz.isMultipleChoice() ? R.string.learn_quiz_multiple
                : R.string.learn_quiz);
        label.setTextColor(theme.accent);
        bindText(h.reading(R.id.quizQuestion, textScale()), quiz.question);

        LinearLayout options = (LinearLayout) h.view(R.id.quizOptions);
        options.removeAllViews();
        for (int i = 0; i < quiz.options.size(); i++) {
            options.addView(quizOption(context, quiz, i, current, block));
        }

        boolean answered = current.revealed || current.wrong;
        TextView check = h.text(R.id.quizCheck);
        check.setText(answered ? R.string.learn_quiz_retry : R.string.learn_quiz_check);
        LearnUi.filledButton(check, theme);
        boolean enabled = answered || !current.selected.isEmpty();
        check.setEnabled(enabled);
        check.setAlpha(enabled ? 1f : 0.45f);
        check.setOnClickListener(v -> {
            if (answered) {
                current.selected.clear();
                current.revealed = current.right = current.wrong = false;
            } else if (isRight(quiz, current.selected)) {
                current.revealed = current.right = true;
                host.progress().setSolved(key);
            } else {
                current.wrong = true;
            }
            refresh(block, null);
        });

        TextView reveal = h.text(R.id.quizReveal);
        reveal.setVisibility(current.wrong && !current.revealed ? View.VISIBLE : View.GONE);
        reveal.setTextColor(theme.accent);
        reveal.setOnClickListener(v -> {
            current.revealed = true;
            refresh(block, null);
        });

        TextView result = h.reading(R.id.quizResult, textScale());
        result.setVisibility(answered ? View.VISIBLE : View.GONE);
        result.setTextColor(theme.text);
        if (current.revealed) {
            SpannableStringBuilder text = new SpannableStringBuilder(context.getString(
                    current.right ? R.string.learn_quiz_right : R.string.learn_quiz_answer));
            text.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, text.length(), 0);
            if (quiz.explanation != null && !quiz.explanation.isEmpty()) {
                text.append('\n').append(LessonSpans.inline(quiz.explanation, theme));
            }
            result.setText(text);
        } else if (current.wrong) {
            result.setText(R.string.learn_quiz_wrong);
        }
    }

    private static boolean isRight(LessonQuiz quiz, Set<Integer> selected) {
        for (int i = 0; i < quiz.options.size(); i++) {
            if (quiz.options.get(i).correct != selected.contains(i)) return false;
        }
        return true;
    }

    private View quizOption(Context context, LessonQuiz quiz, int index, QuizState state,
                            LessonBlock block) {
        LessonQuiz.Option option = quiz.options.get(index);
        boolean multiple = quiz.isMultipleChoice();
        boolean selected = state.selected.contains(index);
        boolean showRight = state.revealed && option.correct;
        boolean showWrong = selected && !option.correct && state.revealed;
        int color = showRight ? TASK_COLOR_RIGHT : showWrong ? TASK_COLOR_WRONG
                : selected ? theme.accent : theme.separator;
        String marker = showRight ? "✓" : showWrong ? "✗"
                : multiple ? (selected ? "☑" : "☐") : (selected ? "◉" : "○");

        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(LearnUi.dp(context, 44));
        int pad = LearnUi.dp(context, 10);
        row.setPadding(pad, LearnUi.dp(context, 7), pad, LearnUi.dp(context, 7));
        row.setBackground(LearnUi.card(context, showRight || showWrong || selected
                ? Colors.blend(theme.bg, color, 0.16f) : theme.bg, color, 8));
        TextView mark = new TextView(context);
        mark.setText(marker);
        mark.setTextSize(16 * textScale());
        mark.setTextColor(showRight || showWrong || selected ? color : theme.textDim);
        row.addView(mark, new LinearLayout.LayoutParams(LearnUi.dp(context, 26),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView text = new TextView(context);
        text.setTextSize(14 * textScale());
        bindText(text, option.text);
        row.addView(text, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = LearnUi.dp(context, 6);
        row.setLayoutParams(params);
        row.setSelected(selected);
        if (!state.revealed && !state.wrong) {
            row.setOnClickListener(v -> {
                if (multiple) {
                    if (!state.selected.remove(index)) state.selected.add(index);
                } else {
                    state.selected.clear();
                    state.selected.add(index);
                }
                refresh(block, null);
            });
        }
        return row;
    }

    // ── Exercises ───────────────────────────────────────────────────────────

    private void bindExercise(VH h, LessonBlock block) {
        LessonExercise exercise = block.exercise;
        String key = taskKey(block);
        ExerciseState existing = exerciseStates.get(block);
        if (existing == null) {
            existing = new ExerciseState();
            exerciseStates.put(block, existing);
        }
        final ExerciseState state = existing;
        Context context = h.context();
        boolean solved = host.progress().isSolved(key);
        int color = solved ? TASK_COLOR_RIGHT : 0xFFD08A2E;

        h.view(R.id.exerciseBox).setBackground(LearnUi.card(context,
                Colors.blend(theme.bg, color, 0.07f), Colors.blend(theme.bg, color, 0.45f), 10));
        TextView label = h.text(R.id.exerciseLabel);
        label.setText(solved ? R.string.learn_exercise_solved : R.string.learn_exercise);
        label.setTextColor(Colors.blend(color, theme.text, 0.2f));
        TextView titleView = h.reading(R.id.exerciseTitle, textScale());
        titleView.setText(marked(LessonSpans.inline(exercise.title, theme)));
        titleView.setTextColor(theme.text);

        LinearLayout body = (LinearLayout) h.view(R.id.exerciseBody);
        body.removeAllViews();
        for (LessonBlock part : exercise.body) {
            boolean list = part.type == LessonBlock.LIST || part.type == LessonBlock.NUMBERED;
            TextView view = (TextView) LayoutInflater.from(context).inflate(list
                    ? R.layout.item_lesson_list : R.layout.item_lesson_paragraph, body, false);
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, view.getTextSize() * textScale());
            if (list) bindList(view, part); else bindText(view, part.text);
            body.addView(view);
        }

        h.text(R.id.exerciseExpectedLabel).setTextColor(theme.textDim);
        TextView expected = h.reading(R.id.exerciseExpected, textScale());
        expected.setText(exercise.expectedOutput);
        expected.setTextColor(theme.consoleText);
        h.view(R.id.exerciseExpectedScroll).setBackground(
                LearnUi.card(context, theme.consoleBg, theme.separator, 6));

        TextView hints = h.reading(R.id.exerciseHints, textScale());
        hints.setVisibility(state.hints > 0 ? View.VISIBLE : View.GONE);
        SpannableStringBuilder hintText = new SpannableStringBuilder();
        for (int i = 0; i < state.hints; i++) {
            if (i > 0) hintText.append("\n");
            int start = hintText.length();
            hintText.append(context.getString(R.string.learn_exercise_hint_line, i + 1));
            hintText.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), start,
                    hintText.length(), 0);
            hintText.append(LessonSpans.inline(exercise.hints.get(i), theme));
        }
        hints.setText(hintText);
        hints.setTextColor(theme.text);

        TextView solve = h.text(R.id.exerciseSolve);
        LearnUi.filledButton(solve, theme);
        solve.setOnClickListener(v -> host.openExercise(key, exercise));

        int hintsLeft = exercise.hints.size() - state.hints;
        TextView hint = h.text(R.id.exerciseHint);
        hint.setVisibility(hintsLeft > 0 ? View.VISIBLE : View.GONE);
        hint.setText(context.getString(R.string.learn_exercise_hint, hintsLeft));
        hint.setTextColor(theme.accent);
        hint.setOnClickListener(v -> {
            state.hints++;
            refresh(block, null);
        });

        TextView solution = h.text(R.id.exerciseSolution);
        solution.setText(state.solution ? R.string.learn_exercise_hide_solution
                : R.string.learn_exercise_solution);
        solution.setTextColor(theme.accent);
        solution.setOnClickListener(v -> {
            state.solution = !state.solution;
            refresh(block, null);
        });
        h.view(R.id.exerciseSolutionScroll).setVisibility(
                state.solution ? View.VISIBLE : View.GONE);
        if (state.solution) {
            TextView code = h.reading(R.id.exerciseSolutionCode, textScale());
            code.setText(JavaSyntaxHighlighter.highlight(exercise.solution, theme));
            code.setTextColor(theme.consoleText);
            h.view(R.id.exerciseSolutionScroll).setBackground(
                    LearnUi.card(context, theme.consoleBg, theme.separator, 6));
        }
    }

    // ── State ───────────────────────────────────────────────────────────────

    /** Looks its views up once: a block type has only the views of its own layout. */
    static final class VH extends RecyclerView.ViewHolder {
        final ViewGroup parent;
        private final android.util.SparseArray<View> views = new android.util.SparseArray<>();
        private final android.util.SparseArray<Float> baseSizes =
                new android.util.SparseArray<>();

        VH(View view, ViewGroup parent) {
            super(view);
            this.parent = parent;
        }

        Context context() {
            return itemView.getContext();
        }

        View view(int id) {
            View view = views.get(id);
            if (view == null) {
                view = itemView.findViewById(id);
                views.put(id, view);
            }
            return view;
        }

        TextView text(int id) {
            return (TextView) view(id);
        }

        /** Текст, який читають: його розмір обирає читач, підписів і кнопок — ні. */
        TextView reading(int id, float scale) {
            TextView view = text(id);
            Float base = baseSizes.get(id);
            if (base == null) {
                base = view.getTextSize();
                baseSizes.put(id, base);
            }
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * scale);
            return view;
        }
    }

    private static final class RunState {
        boolean running;
        boolean expanded;
        boolean error;
        List<ErrorGuide.Explanation> explanations = List.of();
        /** Етап запуску, поки програма ще нічого не надрукувала. */
        String status = "";
        final RunOutput output = new RunOutput();
    }

    private static final class QuizState {
        final Set<Integer> selected = new HashSet<>();
        boolean revealed;
        boolean right;
        boolean wrong;
    }

    private static final class ExerciseState {
        int hints;
        boolean solution;
    }
}
