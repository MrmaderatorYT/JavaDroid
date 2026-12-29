package com.ccs.javadroid.learn;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.ccs.javadroid.R;
import com.ccs.javadroid.ui.Dialogs;
import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.Colors;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** Кнопка «Пояснити» та вікно з поясненням помилки: консоль, проблеми, уроки. */
public final class ErrorHelp {

    /** Курс, до уроків якого ведуть пояснення. */
    private static final String COURSE = "java";

    private static ErrorGuide guide;

    private ErrorHelp() {
    }

    private static synchronized ErrorGuide guide(Context context) {
        if (guide == null) {
            try {
                guide = new ErrorGuide(read(context, "errors/compile.txt"),
                        read(context, "errors/runtime.txt"));
            } catch (IOException e) {
                guide = new ErrorGuide("", "");
            }
        }
        return guide;
    }

    private static String read(Context context, String path) throws IOException {
        try (InputStream in = context.getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toString("UTF-8");
        }
    }

    private static int language(Context context) {
        return CourseRegistry.getInstance(context).getLanguage();
    }

    // ── Consoles ────────────────────────────────────────────────────────────

    /** Кнопка біля консолі: з'являється, лише коли у виводі є що пояснити. */
    public static final class Offer {
        private final Activity activity;
        private final TextView button;
        /** Урок, який уже відкрито: вести до нього ж немає сенсу. */
        private final String openLesson;
        private int request;

        public Offer(Activity activity, TextView button) {
            this(activity, button, null);
        }

        Offer(Activity activity, TextView button, String openLesson) {
            this.activity = activity;
            this.button = button;
            this.openLesson = openLesson;
        }

        /** The output may be long, so it is searched off the main thread. */
        public void look(AppTheme theme, String output) {
            clear();
            int current = request;
            Handler main = new Handler(Looper.getMainLooper());
            new Thread(() -> {
                List<ErrorGuide.Explanation> found = console(activity, output);
                main.post(() -> {
                    if (current == request && !found.isEmpty() && !activity.isDestroyed()) {
                        bind(activity, button, found, theme, openLesson);
                    }
                });
            }, "error-help").start();
        }

        public void clear() {
            request++;
            button.setVisibility(View.GONE);
        }
    }

    static List<ErrorGuide.Explanation> console(Context context, String output) {
        return guide(context).console(output, language(context));
    }

    /** Показує кнопку для знайдених помилок або ховає її, якщо пояснювати нічого. */
    static void bind(Context context, TextView button, List<ErrorGuide.Explanation> found,
                     AppTheme theme, String openLesson) {
        button.setVisibility(found.isEmpty() ? View.GONE : View.VISIBLE);
        if (found.isEmpty()) return;
        button.setText(found.size() == 1 ? context.getString(R.string.error_explain_one)
                : context.getString(R.string.error_explain_many, found.size()));
        button.setTextColor(theme.accent);
        button.setBackgroundColor(Colors.blend(theme.consoleBg, theme.accent, 0.14f));
        button.setOnClickListener(v -> show(context, found, 0, theme, openLesson));
    }

    // ── The Problems panel ──────────────────────────────────────────────────

    /** Кнопка в рядку панелі «Проблеми»; ховається, якщо пояснення немає. */
    public static void bindProblem(TextView button, String message, String place, AppTheme theme) {
        Context context = button.getContext();
        ErrorGuide.Explanation e = theme == null ? null
                : guide(context).compiler(message, place, language(context));
        button.setVisibility(e == null ? View.GONE : View.VISIBLE);
        if (e == null) return;
        button.setTextColor(theme.accent);
        button.setOnClickListener(v -> show(context, List.of(e), 0, theme, null));
    }

    // ── The dialog ──────────────────────────────────────────────────────────

    private static void show(Context context, List<ErrorGuide.Explanation> all, int index,
                             AppTheme theme, String openLesson) {
        if (context instanceof Activity && ((Activity) context).isFinishing()) return;
        ErrorGuide.Explanation e = all.get(index);
        Course course = CourseRegistry.getInstance(context).getCourse(COURSE);
        Lesson lesson = null;
        if (course != null && !e.lesson.equals(openLesson)) {
            for (Lesson l : course.allMaterials()) if (l.id.equals(e.lesson)) lesson = l;
        }

        com.google.android.material.dialog.MaterialAlertDialogBuilder builder =
                Dialogs.rounded(context)
                        .setTitle(R.string.error_explain_title)
                        .setView(body(context, all, e, lesson, theme))
                        .setNegativeButton(R.string.error_close, null);
        if (lesson != null) {
            String id = lesson.id;
            builder.setPositiveButton(R.string.error_open_lesson, (d, w) ->
                    context.startActivity(new Intent(context, LessonActivity.class)
                            .putExtra(LessonActivity.EXTRA_COURSE, COURSE)
                            .putExtra(LessonActivity.EXTRA_LESSON, id)));
        }
        if (all.size() > 1) {
            int next = (index + 1) % all.size();
            builder.setNeutralButton(context.getString(R.string.error_next, next + 1, all.size()),
                    (d, w) -> show(context, all, next, theme, openLesson));
        }
        AlertDialog dialog = builder.show();
        Dialogs.style(dialog, theme);
    }

    private static View body(Context context, List<ErrorGuide.Explanation> all,
                             ErrorGuide.Explanation e, Lesson lesson, AppTheme theme) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        int side = LearnUi.dp(context, 24);
        column.setPadding(side, LearnUi.dp(context, 12), side, LearnUi.dp(context, 8));

        TextView error = text(context, column, 0, 12.5f, theme.errorText);
        error.setTypeface(Typeface.MONOSPACE);
        int pad = LearnUi.dp(context, 10);
        error.setPadding(pad, pad, pad, pad);
        error.setBackground(LearnUi.card(context, theme.consoleBg, theme.separator, 8));
        SpannableStringBuilder shown = new SpannableStringBuilder();
        if (!e.place.isEmpty()) {
            shown.append(e.place).append('\n');
            shown.setSpan(new ForegroundColorSpan(theme.textDim), 0, shown.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        shown.append(e.error.length() > 400 ? e.error.substring(0, 400) + "…" : e.error);
        error.setText(shown);

        text(context, column, 14, 15, theme.text)
                .setText(LessonSpans.inline(e.meaning, theme));

        TextView heading = text(context, column, 16, 13, theme.accent);
        heading.setText(R.string.error_what_to_do);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        text(context, column, 6, 15, theme.text).setText(LessonSpans.list(
                String.join("\n", e.fixes), false, theme,
                context.getResources().getDisplayMetrics().density));

        if (all.size() > 1 && all.get(0) == e) {
            text(context, column, 14, 13, theme.textDim).setText(R.string.error_first_hint);
        }
        if (lesson != null) {
            text(context, column, 14, 13, theme.textDim).setText(context.getString(
                    R.string.error_lesson, lesson.title(language(context))));
        }

        ScrollView scroll = new ScrollView(context);
        scroll.addView(column);
        return scroll;
    }

    private static TextView text(Context context, LinearLayout parent, int topDp, float size,
                                 int color) {
        TextView view = new TextView(context);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(0, 1.15f);
        view.setTextIsSelectable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = LearnUi.dp(context, topDp);
        parent.addView(view, lp);
        return view;
    }
}
