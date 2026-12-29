package com.ccs.javadroid.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.EditText;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ccs.javadroid.R;
import com.ccs.javadroid.debug.BreakpointOverlay;
import com.ccs.javadroid.debug.Breakpoints;
import com.ccs.javadroid.debug.CallStackAdapter;
import com.ccs.javadroid.debug.DebugVariable;
import com.ccs.javadroid.debug.DebuggerController;
import com.ccs.javadroid.debug.VariablesTreeAdapter;
import com.ccs.javadroid.ui.panels.BottomPanel;
import com.ccs.javadroid.ui.panels.BottomPanelController;
import com.ccs.javadroid.util.AppTheme;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import io.github.rosemoe.sora.widget.CodeEditor;

/** The debugger's side of the screen: toolbar, stack, variables, watches and markers. */
public final class DebugUiCoordinator {

    public interface Callback {
        AppTheme getTheme();
        /** Null outside a project. */
        File getProjectDir();
        /** Shows a line of a file, counted from one. */
        void showLine(File file, int line);
        void switchBottomPanel(int mode);
        void stopRunning();
        BottomPanelController getPanelController();
    }

    private static final int PLAIN = 0xFF888888, GOOD = 0xFF499C54, BAD = 0xFFCF4444;

    private final Activity activity;
    private final Callback callback;
    /** The panes and what they hold; a live view, not a snapshot. */
    private final EditorWorkspace ws;
    private final DebuggerController debugger = DebuggerController.getInstance();

    /** False until the ViewStubs holding the debugger UI have been inflated. */
    private boolean debugUiInflated;
    /** Last theme handed to applyTheme, re-applied to views inflated later. */
    private AppTheme lastTheme;

    private View debugToolbar;
    private TextView debugLocation;
    private ScrollView debugConsoleScroll;
    private TextView debugConsoleOutput;
    private View debuggerSplitPanel;
    private RecyclerView variablesRecycler;
    private RecyclerView callStackRecycler;
    private VariablesTreeAdapter variablesAdapter;
    private CallStackAdapter callStackAdapter;

    private final List<String> watches = new ArrayList<>();
    /** The frame being looked at, and the place it stands for in the editor. */
    private int frame;
    private File currentFile;
    private int currentLine = -1;

    public DebugUiCoordinator(Activity activity, EditorWorkspace ws, Callback callback) {
        this.activity = activity;
        this.callback = callback;
        this.ws = ws;
    }

    public void bind() {
        debugger.load(activity);
        debugger.setListener(new DebuggerController.Listener() {
            @Override public void onStarted() {
                ensureDebugUi();
                debugConsoleOutput.setText("");
                debugLocation.setText("");
                debugToolbar.setVisibility(View.VISIBLE);
                showDebugTabs(true);
                write(activity.getString(R.string.debug_starting), GOOD);
                write(activity.getString(R.string.debug_breakpoints_label, debugger.breakpoints.count()), PLAIN);
                enableSteps(false);
            }

            @Override public void onPaused(DebuggerController.Pause pause) { showPause(pause); }

            @Override public void onResumed() {
                leaveLine();
                enableSteps(false);
                debugLocation.setText("");
            }

            @Override public void onMessage(String text) { write(text, BAD); }

            @Override public void onEnded() {
                leaveLine();
                debugToolbar.setVisibility(View.GONE);
                callStackAdapter.show(Collections.emptyList(), 0);
                variablesAdapter.clear();
                write(activity.getString(R.string.console_debug_ended), PLAIN);
            }
        });
    }

    /** The screen is going away; a program nobody can see must not wait for it. */
    public void cleanup() {
        debugger.setListener(null);
        debugger.stop();
    }

    // ── Building ────────────────────────────────────────────────────────────

    /**
     * Inflates the debugger's three view groups the first time a session needs
     * them. They sit behind ViewStubs because they start hidden and most
     * sessions never start a debugger, yet they used to be inflated on every
     * cold start.
     */
    private void ensureDebugUi() {
        if (debugUiInflated) return;
        debugUiInflated = true;
        inflateStub(R.id.stubDebugToolbar);
        inflateStub(R.id.stubDebugConsole);
        inflateStub(R.id.stubDebuggerPanel);

        debugToolbar = activity.findViewById(R.id.debugToolbar);
        debugLocation = activity.findViewById(R.id.debugLocation);
        debugConsoleScroll = activity.findViewById(R.id.debugConsoleScroll);
        debugConsoleOutput = activity.findViewById(R.id.debugConsoleOutput);
        debuggerSplitPanel = activity.findViewById(R.id.debuggerSplitPanel);
        variablesRecycler = activity.findViewById(R.id.variablesRecycler);
        callStackRecycler = activity.findViewById(R.id.callStackRecycler);

        on(R.id.btnDebugStepOver, debugger::stepOver);
        on(R.id.btnDebugStepInto, debugger::stepInto);
        on(R.id.btnDebugStepOut, debugger::stepOut);
        on(R.id.btnDebugResume, debugger::resume);
        on(R.id.btnDebugStop, callback::stopRunning);
        on(R.id.btnDebugEvaluate, () -> {
            String selected = selection();
            if (selected.isEmpty()) showEvaluateDialog();
            else evaluateExpression(selected);
        });
        on(R.id.btnToggleBreakpoint, this::toggleBreakpointAtCursor);
        on(R.id.btnAddWatch, this::showAddWatchDialog);

        variablesAdapter = new VariablesTreeAdapter(new VariablesTreeAdapter.Host() {
            @Override public void children(DebugVariable parent, Consumer<List<DebugVariable>> then) {
                debugger.children(parent, then);
            }
            @Override public void onLongPress(View row, DebugVariable variable, boolean watch) {
                showVariableMenu(row, variable, watch);
            }
        });
        variablesRecycler.setLayoutManager(new LinearLayoutManager(activity));
        variablesRecycler.setAdapter(variablesAdapter);
        callStackAdapter = new CallStackAdapter();
        callStackAdapter.setListener(this::showFrame);
        callStackRecycler.setLayoutManager(new LinearLayoutManager(activity));
        callStackRecycler.setAdapter(callStackAdapter);
        applyTheme(lastTheme != null ? lastTheme : callback.getTheme());
    }

    private void on(int button, Runnable action) {
        activity.findViewById(button).setOnClickListener(v -> action.run());
    }

    private void inflateStub(int stubId) {
        android.view.ViewStub stub = activity.findViewById(stubId);
        if (stub != null) stub.inflate();
    }

    public void applyTheme(AppTheme theme) {
        lastTheme = theme;
        if (!debugUiInflated || theme == null) return;
        debugConsoleScroll.setBackgroundColor(theme.consoleBg);
        debugConsoleOutput.setTextColor(theme.consoleText);
        variablesRecycler.setBackgroundColor(theme.consoleBg);
        callStackRecycler.setBackgroundColor(theme.consoleBg);
        variablesAdapter.setTheme(theme);
        callStackAdapter.setTheme(theme);
    }

    public void showDebugTabs(boolean show) {
        if (show) ensureDebugUi();
        BottomPanelController ctrl = callback.getPanelController();
        if (ctrl != null) ctrl.setDebugSessionActive(show);
    }

    /**
     * Shows or hides the variables/call-stack panel.
     *
     * <p>Hiding must not inflate: the panel controller hides every inactive
     * panel on startup, and asking the getter for a view was enough to build
     * the whole debugger UI on a screen that is not debugging anything.</p>
     */
    public void setDebuggerPanelVisible(boolean visible) {
        if (visible) ensureDebugUi();
        if (debuggerSplitPanel != null) debuggerSplitPanel.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /** Companion to {@link #setDebuggerPanelVisible(boolean)} for the console. */
    public void setDebugConsoleVisible(boolean visible) {
        if (visible) ensureDebugUi();
        if (debugConsoleScroll != null) debugConsoleScroll.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void write(String text, int color) {
        ensureDebugUi();
        SpannableString sp = new SpannableString(text + "\n");
        sp.setSpan(new ForegroundColorSpan(color), 0, sp.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        debugConsoleOutput.append(sp);
        debugConsoleScroll.post(() -> debugConsoleScroll.fullScroll(View.FOCUS_DOWN));
    }

    // ── A stop ──────────────────────────────────────────────────────────────

    private void showPause(DebuggerController.Pause pause) {
        ensureDebugUi();
        variablesAdapter.nextStop();
        enableSteps(true);
        String at = pause.frames.isEmpty() ? pause.thread : pause.frames.get(0) + "  ·  " + pause.thread;
        debugLocation.setText(at);
        write("⏸ " + at, PLAIN);
        if (pause.reason != null) write(pause.reason, BAD);
        callback.switchBottomPanel(BottomPanel.DEBUG.mode);
        frame = 0;
        callStackAdapter.show(pause.frames, 0);
        // An exception thrown inside the library is looked at from the first
        // line of the project's own that led there.
        debugger.locate(callback.getProjectDir(), pause.frames, 0, (index, file) -> {
            goTo(pause, index, file);
            if (index != 0) refreshValues();
        });
        refreshValues();
    }

    private void showFrame(int index) {
        DebuggerController.Pause pause = debugger.pause();
        if (pause == null) return;
        frame = index;
        callStackAdapter.show(pause.frames, index);
        refreshValues();
        debugger.locate(callback.getProjectDir(), pause.frames.subList(0, index + 1), index,
                (found, file) -> goTo(pause, found, file));
    }

    private void goTo(DebuggerController.Pause pause, int index, File file) {
        frame = index;
        currentFile = file;
        currentLine = pause.frames.get(index).line;
        callStackAdapter.show(pause.frames, index);
        callback.showLine(file, currentLine);
        refreshBreakpointMarkers();
    }

    private void refreshValues() {
        int asked = frame;
        debugger.variables(asked, found -> {
            if (frame != asked) return;
            variablesAdapter.setVariables(found.isEmpty()
                    ? Collections.singletonList(DebugVariable.note(activity.getString(R.string.debug_no_variables)))
                    : found);
        });
        refreshWatches();
    }

    private void refreshWatches() {
        DebugVariable[] results = new DebugVariable[watches.size()];
        if (results.length == 0) variablesAdapter.setWatches(Collections.emptyList());
        int[] missing = {results.length};
        for (int i = 0; i < results.length; i++) {
            int at = i;
            String expression = watches.get(i);
            debugger.evaluate(frame, expression, value -> {
                results[at] = new DebugVariable(expression, value.type, value.display, value.kind,
                        value.expandable, value.handle());
                if (--missing[0] == 0) variablesAdapter.setWatches(java.util.Arrays.asList(results));
            });
        }
    }

    private void leaveLine() {
        currentFile = null;
        currentLine = -1;
        refreshBreakpointMarkers();
    }

    private void enableSteps(boolean enabled) {
        for (int id : new int[]{R.id.btnDebugStepOver, R.id.btnDebugStepInto, R.id.btnDebugStepOut,
                R.id.btnDebugResume, R.id.btnDebugEvaluate}) {
            View button = activity.findViewById(id);
            button.setEnabled(enabled);
            button.setAlpha(enabled ? 1f : 0.4f);
        }
    }

    public boolean isDebugging() { return debugger.isDebugging(); }

    /** F5 to F9, as the menus promise. */
    public boolean handleKey(int keyCode) {
        if (!debugger.isPaused()) return false;
        switch (keyCode) {
            case android.view.KeyEvent.KEYCODE_F5: debugger.stepInto(); return true;
            case android.view.KeyEvent.KEYCODE_F6: debugger.stepOver(); return true;
            case android.view.KeyEvent.KEYCODE_F7: debugger.stepOut(); return true;
            case android.view.KeyEvent.KEYCODE_F9: debugger.resume(); return true;
            default: return false;
        }
    }

    // ── Breakpoints ─────────────────────────────────────────────────────────

    public void refreshBreakpointMarkers() {
        mark(ws.breakpointOverlay1, ws.editor, ws.leftTab);
        mark(ws.breakpointOverlay2, ws.editor2, ws.rightTab);
    }

    private void mark(BreakpointOverlay overlay, CodeEditor pane, FileTab tab) {
        if (overlay == null || pane == null) return;
        if (tab == null || tab.file == null) {
            overlay.show(pane, Collections.emptySet(), Collections.emptySet(), -1);
            return;
        }
        Breakpoints all = debugger.breakpoints;
        overlay.show(pane, all.in(tab.file).keySet(), all.conditionalIn(tab.file),
                tab.file.equals(currentFile) ? currentLine : -1);
    }

    public void toggleBreakpointAtCursor() {
        File file = ws.activeFile();
        if (file != null) toggleBreakpoint(file, ws.activeEditor.getCursor().getLeftLine() + 1);
    }

    public void toggleBreakpoint(File file, int line) {
        boolean set = debugger.breakpoints.toggle(file, line);
        toast(activity.getString(set ? R.string.debug_breakpoint_set : R.string.debug_breakpoint_removed, line));
        refreshBreakpointMarkers();
    }

    public void showBreakpointEditorDialog(File file, int line) {
        Breakpoints all = debugger.breakpoints;
        boolean exists = all.has(file, line);
        EditText input = field(R.string.breakpoint_condition_hint, all.condition(file, line));
        input.setSingleLine(false);
        input.setMinLines(2);

        com.google.android.material.dialog.MaterialAlertDialogBuilder dialog = Dialogs.rounded(activity)
                .setTitle(activity.getString(R.string.breakpoint_dialog_title, line))
                .setView(input)
                .setPositiveButton(R.string.breakpoint_set_button, (d, w) -> {
                    all.set(file, line, input.getText().toString());
                    refreshBreakpointMarkers();
                })
                .setNegativeButton(R.string.dialog_cancel, null);
        if (exists) {
            dialog.setNeutralButton(R.string.breakpoint_remove_button, (d, w) -> {
                all.remove(file, line);
                refreshBreakpointMarkers();
            });
        }
        dialog.show();
        input.requestFocus();
    }

    // ── Expressions ─────────────────────────────────────────────────────────

    private String selection() {
        CodeEditor editor = ws.activeEditor;
        if (editor == null || !editor.getCursor().isSelected()) return "";
        return editor.getText().subSequence(editor.getCursor().getLeft(), editor.getCursor().getRight())
                .toString().trim();
    }

    /** What can be done with the selected text while paused; false when nothing. */
    public boolean showSelectionMenu() {
        String selected = selection();
        if (!debugger.isPaused() || selected.isEmpty()) return false;
        String[] items = {activity.getString(R.string.debug_evaluate), activity.getString(R.string.debug_add_watch)};
        Dialogs.rounded(activity).setTitle(selected).setItems(items, (dialog, which) -> {
            if (which == 0) evaluateExpression(selected);
            else addWatch(selected);
        }).show();
        return true;
    }

    public void showEvaluateDialog() {
        if (!debugger.isPaused()) return;
        askForExpression(R.string.dialog_debug_evaluate_title, R.string.debug_evaluate_hint, "", this::evaluateExpression);
    }

    public void evaluateExpression(String expression) {
        debugger.evaluate(frame, expression, value -> {
            write(expression + " = " + value.display, value.kind == DebugVariable.Kind.NOTE ? BAD : GOOD);
            callback.switchBottomPanel(BottomPanel.DEBUG_CONSOLE.mode);
        });
    }

    public void addWatch(String expression) {
        if (!watches.contains(expression)) watches.add(expression);
        refreshWatches();
    }

    private void showAddWatchDialog() {
        askForExpression(R.string.dialog_debug_watch_title, R.string.debug_watch_hint, selection(), this::addWatch);
    }

    private void askForExpression(int title, int hint, String initial, Consumer<String> then) {
        EditText input = field(hint, initial);
        input.setSingleLine(true);
        Dialogs.rounded(activity).setTitle(title).setView(input)
                .setPositiveButton(R.string.dialog_apply, (d, w) -> {
                    String expression = input.getText().toString().trim();
                    if (!expression.isEmpty()) then.accept(expression);
                })
                .setNegativeButton(R.string.dialog_cancel, null)
                .show();
        input.requestFocus();
    }

    private EditText field(int hint, String text) {
        EditText input = new EditText(activity);
        input.setHint(hint);
        input.setText(text);
        input.setTextSize(13);
        int side = (int) (20 * activity.getResources().getDisplayMetrics().density);
        input.setPadding(side, side / 2, side, side / 2);
        return input;
    }

    private void showVariableMenu(View row, DebugVariable variable, boolean watch) {
        PopupMenu menu = new PopupMenu(activity, row);
        menu.getMenu().add(R.string.debug_copy_value).setOnMenuItemClickListener(i -> {
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText(variable.name, variable.display));
            return true;
        });
        if (watch) {
            menu.getMenu().add(R.string.debug_remove_watch).setOnMenuItemClickListener(i -> {
                watches.remove(variable.name);
                refreshWatches();
                return true;
            });
        }
        menu.show();
    }

    private void toast(@NonNull String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
