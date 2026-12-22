package com.ccs.javadroid.completion;

import android.view.KeyEvent;

import androidx.annotation.NonNull;

import io.github.rosemoe.sora.event.EditorKeyEvent;
import io.github.rosemoe.sora.event.Unsubscribe;
import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;

/**
 * The suggestion popup, behaving the way IntelliJ IDEA's does.
 *
 * <p>The editor's stock popup opens with nothing chosen, so accepting the best
 * match always costs an extra key press. Here the first suggestion is chosen
 * from the start: Enter inserts it, Tab inserts it over the rest of the word
 * under the caret. The exception is a list of mere proposals, such as names
 * for a variable being declared, where the user is more likely to keep typing
 * their own; that list opens with nothing chosen, as before.</p>
 */
public final class IdeaCompletionWindow extends EditorAutoCompletion {

    private final CodeEditor editor;
    /** Set while Tab is accepting: the rest of the word is replaced too. */
    private boolean replacing;
    /** When suggestions were last asked for, by the clock the editor's own throttle uses. */
    private long lastRequestNs;
    /** Counts the repeats scheduled for declined requests; only the latest may run. */
    private int catchUp;

    private IdeaCompletionWindow(@NonNull CodeEditor editor) {
        super(editor);
        this.editor = editor;
        setLayout(new IdeaCompletionLayout());
        setAdapter(new IdeaCompletionAdapter());
    }

    /** Puts this popup in place of the editor's stock one. Safe to call again. */
    @NonNull
    public static IdeaCompletionWindow install(@NonNull CodeEditor editor) {
        EditorAutoCompletion current = editor.getComponent(EditorAutoCompletion.class);
        if (current instanceof IdeaCompletionWindow) return (IdeaCompletionWindow) current;
        IdeaCompletionWindow window = new IdeaCompletionWindow(editor);
        editor.replaceComponent(EditorAutoCompletion.class, window);
        return window;
    }

    /**
     * Asks for suggestions, and makes sure fast typing gets them too.
     *
     * <p>The editor declines a request that comes within a few dozen
     * milliseconds of the previous one, to spare itself work in the middle of
     * a burst of keys. But when the burst ends on such a key, nothing asks
     * again, and the list stays closed until one more character is typed — the
     * faster someone types, the less they see. So a declined request is
     * repeated once, as soon as the editor will take it, provided the caret has
     * not moved in the meantime.</p>
     */
    @Override
    public void requireCompletion() {
        long now = System.nanoTime();
        long throttle = editor.getProps().cancelCompletionNs;
        boolean declined = now - lastRequestNs < throttle;
        lastRequestNs = now;
        super.requireCompletion();
        if (!declined || !isEnabled()) return;
        final int mine = ++catchUp;
        final int caret = editor.getCursor().getLeft();
        editor.postDelayedInLifecycle(() -> {
            if (mine != catchUp || isShowing() || isCompletionInProgress()) return;
            if (editor.getCursor().isSelected() || editor.getCursor().getLeft() != caret) return;
            requireCompletion();
        }, throttle / 1_000_000L + 15);
    }

    /** The suggestions take the place of a problem's message, not a place under it. */
    @Override
    public void show() {
        QuietDiagnosticWindow.makeRoom(editor);
        super.show();
    }

    /** Whether the item being inserted right now should also replace the word after the caret. */
    static boolean isReplacing(@NonNull CodeEditor editor) {
        EditorAutoCompletion window = editor.getComponent(EditorAutoCompletion.class);
        return window instanceof IdeaCompletionWindow && ((IdeaCompletionWindow) window).replacing;
    }

    /**
     * The row drawn as chosen. Before the user moves, that is the first row of
     * a list that preselects, even though nothing has been chosen explicitly.
     */
    @Override
    public int getCurrentPosition() {
        return preselected() ? 0 : currentSelection;
    }

    private boolean preselected() {
        if (currentSelection != -1 || adapter == null || adapter.getCount() == 0) return false;
        CompletionItem first = adapter.getItem(0);
        return first instanceof CandidateItem && ((CandidateItem) first).focused;
    }

    @Override
    public void moveDown() {
        if (preselected()) currentSelection = 0;
        super.moveDown();
    }

    @Override
    public void moveUp() {
        if (preselected()) currentSelection = 0;
        super.moveUp();
    }

    @Override
    public boolean select() {
        return select(getCurrentPosition());
    }

    @Override
    public boolean select(int pos) {
        if (adapter == null || pos < 0 || pos >= adapter.getCount()) return false;
        CompletionItem item = adapter.getItem(pos);
        boolean done = super.select(pos);
        if (done && item instanceof CandidateItem
                && ((CandidateItem) item).candidate.reopen) {
            // A package is only half a name: show what is inside it straight away.
            editor.postInLifecycle(this::requireCompletion);
        }
        return done;
    }

    /**
     * Inserts the chosen suggestion, or the first one when none is chosen.
     *
     * @param replace also replace the rest of the word after the caret, as Tab does
     * @return false when there was nothing to insert
     */
    public boolean accept(boolean replace) {
        if (!isShowing() || adapter == null || adapter.getCount() == 0) return false;
        replacing = replace;
        try {
            return select(Math.max(0, currentSelection));
        } finally {
            replacing = false;
        }
    }

    @Override
    protected void onKeyEvent(@NonNull EditorKeyEvent event, @NonNull Unsubscribe unsubscribe) {
        boolean plainKeyDown = event.getEventType() == EditorKeyEvent.Type.DOWN
                && !event.isAltPressed() && !event.isCtrlPressed() && !event.isShiftPressed();
        if (!plainKeyDown || !isShowing()) {
            super.onKeyEvent(event, unsubscribe);
            return;
        }
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_TAB:
                if (accept(true)) consume(event);
                return;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (enterMeansNewLine()) {
                    hide();
                    return;
                }
                if (accept(false)) consume(event);
                return;
            case KeyEvent.KEYCODE_ESCAPE:
                hide();
                consume(event);
                return;
            default:
                super.onKeyEvent(event, unsubscribe);
        }
    }

    /** The suggestions on screen, in order; empty while the list is closed. */
    @NonNull
    public java.util.List<CompletionItem> items() {
        java.util.List<CompletionItem> out = new java.util.ArrayList<>();
        if (!isShowing() || adapter == null) return out;
        for (int i = 0; i < adapter.getCount(); i++) out.add(adapter.getItem(i));
        return out;
    }

    /**
     * Enter picks a suggestion only when one is really on offer: either the
     * user moved to it, or the list preselects and its first entry would add
     * something to what is typed. Otherwise Enter is just Enter.
     */
    private boolean enterMeansNewLine() {
        if (currentSelection != -1) return false;
        if (!preselected()) return true;
        CompletionItem first = adapter.getItem(0);
        return first instanceof CandidateItem && ((CandidateItem) first).alreadyTyped();
    }

    private static void consume(EditorKeyEvent event) {
        event.setResult(true);
        event.intercept();
    }
}
