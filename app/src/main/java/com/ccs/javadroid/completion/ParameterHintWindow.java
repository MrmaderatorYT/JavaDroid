package com.ccs.javadroid.completion;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.R;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.rosemoe.sora.event.ContentChangeEvent;
import io.github.rosemoe.sora.event.EditorFocusChangeEvent;
import io.github.rosemoe.sora.event.EditorKeyEvent;
import io.github.rosemoe.sora.event.EditorReleaseEvent;
import io.github.rosemoe.sora.event.SelectionChangeEvent;
import io.github.rosemoe.sora.lang.Language;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.Content;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.base.EditorPopupWindow;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme;

/**
 * The strip above the line that shows what the call being written expects:
 * each overload's parameters, the current one in bold.
 *
 * <p>It opens by itself when an opening parenthesis or a comma is typed inside
 * a call, follows the caret from argument to argument, and goes away when the
 * caret leaves the parentheses. It can also be asked for, which is what Ctrl+P
 * does. A tap on it, or Escape, closes it until the caret enters another
 * call.</p>
 *
 * <p>It never takes focus, so the keyboard and the completion list keep
 * working underneath it. The work of finding the call is done off the main
 * thread on a snapshot of the text; an answer that arrives after the text or
 * the caret has moved on is dropped.</p>
 */
public final class ParameterHintWindow extends EditorPopupWindow {

    private static final int MAX_ROWS = 4;
    private static final long DELAY_MS = 90;

    private static final Map<CodeEditor, ParameterHintWindow> INSTALLED = new WeakHashMap<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "parameter-hints");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });

    private final CodeEditor editor;
    private final LinearLayout rows;
    /** Counts requests; an answer to anything but the latest is stale. */
    private int generation;
    /** The user closed the hint; it stays closed until the caret is outside every call. */
    private boolean dismissedByUser;
    @Nullable private ParameterInfo shown;

    private ParameterHintWindow(@NonNull CodeEditor editor) {
        super(editor, FEATURE_SCROLL_AS_CONTENT | FEATURE_HIDE_WHEN_FAST_SCROLL);
        this.editor = editor;
        Context context = editor.getContext();
        rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        int horizontal = dp(10), vertical = dp(6);
        rows.setPadding(horizontal, vertical, horizontal, vertical);
        rows.setOnClickListener(v -> {
            dismissedByUser = true;
            hide();
        });
        setContentView(rows);
        getPopup().setAnimationStyle(0);

        editor.subscribeEvent(ContentChangeEvent.class, (event, unsubscribe) -> onContentChange(event));
        editor.subscribeEvent(SelectionChangeEvent.class, (event, unsubscribe) -> {
            if (isShowing()) request(false);
        });
        editor.subscribeEvent(EditorFocusChangeEvent.class, (event, unsubscribe) -> {
            if (!event.isGainFocus()) hide();
        });
        editor.subscribeEvent(EditorReleaseEvent.class, (event, unsubscribe) -> hide());
        editor.subscribeEvent(EditorKeyEvent.class, (event, unsubscribe) -> {
            if (event.getEventType() != EditorKeyEvent.Type.DOWN || !isShowing()) return;
            if (event.getKeyCode() != KeyEvent.KEYCODE_ESCAPE) return;
            // The completion list is in front; Escape closes that first.
            if (editor.getComponent(EditorAutoCompletion.class).isShowing()) return;
            dismissedByUser = true;
            hide();
            event.setResult(true);
            event.intercept();
        });
    }

    /** Gives the editor its parameter hints. Safe to call again for the same editor. */
    public static void install(@NonNull CodeEditor editor) {
        if (!INSTALLED.containsKey(editor)) INSTALLED.put(editor, new ParameterHintWindow(editor));
    }

    /**
     * Shows the hint for the call the caret is in, as Ctrl+P does.
     *
     * @return false when this editor's language has no parameter hints
     */
    public static boolean show(@NonNull CodeEditor editor) {
        ParameterHintWindow window = INSTALLED.get(editor);
        if (window == null || !(editor.getEditorLanguage() instanceof ParameterHintProvider)) return false;
        window.dismissedByUser = false;
        window.request(true);
        return true;
    }

    /** Whether the hint is on screen for this editor. */
    public static boolean isShowing(@NonNull CodeEditor editor) {
        ParameterHintWindow window = INSTALLED.get(editor);
        return window != null && window.isShowing();
    }

    // ── When to look ────────────────────────────────────────────────────────

    private void onContentChange(ContentChangeEvent event) {
        if (event.getAction() == ContentChangeEvent.ACTION_SET_NEW_TEXT) {
            hide();
            return;
        }
        if (isShowing()) {
            request(false);
            return;
        }
        if (!CompletionSettings.parameterHints || event.isCausedByUndoManager()) return;
        if (event.getAction() != ContentChangeEvent.ACTION_INSERT) return;
        // Typing an argument list is what asks for the hint; typing anywhere
        // else inside some call's parentheses does not.
        CharSequence typed = event.getChangedText();
        if (typed.length() > 2) return;
        for (int i = 0; i < typed.length(); i++) {
            char c = typed.charAt(i);
            if (c == '(' || c == ',') {
                request(false);
                return;
            }
        }
    }

    /** @param asked the user asked for the hint, so its absence is worth nothing less than closing */
    private void request(boolean asked) {
        final int mine = ++generation;
        editor.postDelayedInLifecycle(() -> {
            if (mine == generation) compute(mine);
        }, asked ? 0 : DELAY_MS);
    }

    private void compute(int mine) {
        Language language = editor.getEditorLanguage();
        if (!(language instanceof ParameterHintProvider) || editor.isReleased()
                || editor.getCursor().isSelected()) {
            hide();
            return;
        }
        ParameterHintProvider provider = (ParameterHintProvider) language;
        String source = editor.getText().toString();
        int caret = editor.getCursor().getLeft();
        WORKER.execute(() -> {
            ParameterInfo info;
            try {
                info = provider.parameterInfo(source, caret);
            } catch (Throwable failure) {
                info = null;
            }
            final ParameterInfo result = info;
            editor.postInLifecycle(() -> {
                if (mine == generation) present(result);
            });
        });
    }

    // ── Showing ─────────────────────────────────────────────────────────────

    private void present(@Nullable ParameterInfo info) {
        if (info == null) {
            dismissedByUser = false;                     // out of the call: the next one may show
            hide();
            return;
        }
        if (dismissedByUser) return;
        Content text = editor.getText();
        if (info.callOffset < 0 || info.callOffset > text.length()) {
            hide();
            return;
        }
        shown = info;
        render(info);

        int limit = Math.max(dp(120), Math.min(editor.getWidth() - dp(16), dp(560)));
        rows.measure(View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int width = rows.getMeasuredWidth();
        int height = rows.getMeasuredHeight();

        CharPosition call = text.getIndexer().getCharPosition(info.callOffset);
        int rowHeight = editor.getRowHeight();
        float callTop = editor.getCharOffsetY(call.line, call.column) - rowHeight;
        float x = editor.getCharOffsetX(call.line, call.column);
        x = Math.max(dp(4), Math.min(x, editor.getWidth() - width - dp(4)));

        float y = callTop - height - dp(2);
        if (y < 0) {
            // No room above the call: go under the caret's line, unless the
            // completion list is already there.
            if (editor.getComponent(EditorAutoCompletion.class).isShowing()) {
                hide();
                return;
            }
            CharPosition caret = editor.getCursor().left();
            y = editor.getCharOffsetY(caret.line, caret.column) + dp(4);
        }
        setSize(width, height);
        setLocationAbsolutely((int) x, (int) y);
        show();
    }

    private void hide() {
        generation++;                                    // whatever is on its way is no longer wanted
        shown = null;
        dismiss();
    }

    private void render(ParameterInfo info) {
        EditorColorScheme scheme = editor.getColorScheme();
        int primary = scheme.getColor(EditorColorScheme.COMPLETION_WND_TEXT_PRIMARY);
        int secondary = scheme.getColor(EditorColorScheme.COMPLETION_WND_TEXT_SECONDARY);
        int accent = scheme.getColor(EditorColorScheme.SELECTION_INSERT);

        GradientDrawable panel = new GradientDrawable();
        panel.setCornerRadius(dp(8));
        panel.setStroke(Math.max(1, dp(1)), scheme.getColor(EditorColorScheme.COMPLETION_WND_CORNER));
        panel.setColor(scheme.getColor(EditorColorScheme.COMPLETION_WND_BACKGROUND));
        rows.setBackground(panel);

        // A window of rows around the overload in use, when there are too many to show.
        int count = info.signatures.size();
        int from = Math.max(0, Math.min(info.best - 1, count - MAX_ROWS));
        int to = Math.min(count, from + MAX_ROWS);

        rows.removeAllViews();
        Context context = editor.getContext();
        for (int i = from; i < to; i++) {
            ParameterInfo.Signature signature = info.signatures.get(i);
            boolean fits = signature.accepts(info.argumentIndex);
            rows.addView(row(context, describe(context, signature, info.argumentIndex,
                    fits ? primary : secondary, accent, fits), fits ? primary : secondary));
        }
        if (to - from < count) {
            rows.addView(row(context, "+" + (count - (to - from)), secondary));
        }
    }

    private CharSequence describe(Context context, ParameterInfo.Signature signature, int argument,
                                  int color, int accent, boolean fits) {
        if (signature.parameters.isEmpty()) {
            return context.getString(R.string.parameter_hint_no_parameters);
        }
        int current = fits ? signature.parameterAt(argument) : -1;
        SpannableStringBuilder text = new SpannableStringBuilder();
        for (int i = 0; i < signature.parameters.size(); i++) {
            if (i > 0) text.append(", ");
            int start = text.length();
            text.append(signature.parameters.get(i));
            if (i == current) {
                text.setSpan(new StyleSpan(Typeface.BOLD), start, text.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new ForegroundColorSpan(accent), start, text.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return text;
    }

    private TextView row(Context context, CharSequence text, int color) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        view.setTypeface(editor.getTypefaceText());
        view.setMaxLines(3);
        view.setPadding(0, dp(1), 0, dp(1));
        return view;
    }

    private int dp(float value) {
        return Math.round(value * editor.getDpUnit());
    }

    /** What is on screen now; for tests. */
    @Nullable
    public static ParameterInfo shownIn(@NonNull CodeEditor editor) {
        ParameterHintWindow window = INSTALLED.get(editor);
        return window != null && window.isShowing() ? window.shown : null;
    }
}
