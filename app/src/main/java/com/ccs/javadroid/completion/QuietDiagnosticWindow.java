package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import io.github.rosemoe.sora.event.SelectionChangeEvent;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;
import io.github.rosemoe.sora.widget.component.EditorDiagnosticTooltipWindow;

/**
 * The message of a problem, shown when it is asked for and not while typing.
 *
 * <p>The editor's stock tooltip opens after every character typed on a line
 * with a problem, on top of the code and of the suggestions for it. Here it
 * opens when the user taps the line, or points at it with a mouse, and goes
 * away as soon as they type or the suggestions open. The underline, the strip
 * at the side and the lightbulb still show that there is a problem.</p>
 */
public final class QuietDiagnosticWindow extends EditorDiagnosticTooltipWindow {

    private final CodeEditor editor;
    /** Whether the caret is where it is because of typing rather than a tap. */
    private boolean typing;

    private QuietDiagnosticWindow(@NonNull CodeEditor editor) {
        super(editor);
        this.editor = editor;
        // The editor tells its own subscribers before those of its components,
        // so this is known by the time the tooltip decides whether to open.
        editor.subscribeEvent(SelectionChangeEvent.class, (event, unsubscribe) ->
                typing = event.getCause() == SelectionChangeEvent.CAUSE_TEXT_MODIFICATION);
    }

    /** Puts this tooltip in place of the editor's stock one. Safe to call again. */
    public static void install(@NonNull CodeEditor editor) {
        if (editor.getComponent(EditorDiagnosticTooltipWindow.class) instanceof QuietDiagnosticWindow) return;
        editor.replaceComponent(EditorDiagnosticTooltipWindow.class, new QuietDiagnosticWindow(editor));
    }

    /** Closes the message, if it is open, to make room for the suggestions. */
    static void makeRoom(@NonNull CodeEditor editor) {
        EditorDiagnosticTooltipWindow window = editor.getComponent(EditorDiagnosticTooltipWindow.class);
        if (window.isShowing()) window.dismiss();
    }

    @Override
    protected void updateDiagnostic(@NonNull CharPosition position) {
        // A mouse pointer resting on a problem asks for it, whatever was typed before.
        boolean asked = !typing || editor.isInMouseMode();
        if (asked && !editor.getComponent(EditorAutoCompletion.class).isShowing()) {
            super.updateDiagnostic(position);
        } else {
            updateDiagnostic(null, null);
        }
    }
}
