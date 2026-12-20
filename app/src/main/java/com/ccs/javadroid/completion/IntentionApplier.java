package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.Content;
import io.github.rosemoe.sora.widget.CodeEditor;

/** Carries an {@link Intentions.Intention} out on an editor's text, as one step to undo. */
public final class IntentionApplier {

    private IntentionApplier() {}

    /**
     * @param snapshot the text the intention was worked out for
     * @return false, having changed nothing, when the editor no longer holds that text
     */
    public static boolean apply(@NonNull CodeEditor editor, @NonNull Intentions.Intention intention,
                                @NonNull String snapshot) {
        Content text = editor.getText();
        // Offsets in the edits belong to the snapshot and to nothing else.
        if (text.length() != snapshot.length() || !text.toString().equals(snapshot)) return false;
        if (intention.edits.isEmpty()) return true;

        text.beginBatchEdit();
        try {
            for (ImportInserter.Edit edit : intention.edits) {
                int from = Math.max(0, Math.min(edit.offset, text.length()));
                int to = Math.max(from, Math.min(edit.offset + edit.remove, text.length()));
                CharPosition start = text.getIndexer().getCharPosition(from);
                int line = start.line, column = start.column;
                if (to > from) {
                    CharPosition end = text.getIndexer().getCharPosition(to);
                    text.replace(line, column, end.line, end.column, edit.text);
                } else if (!edit.text.isEmpty()) {
                    text.insert(line, column, edit.text);
                }
            }
        } finally {
            text.endBatchEdit();
        }
        int caret = Math.max(0, Math.min(intention.caret, text.length()));
        CharPosition at = text.getIndexer().getCharPosition(caret);
        editor.setSelection(at.line, at.column);
        return true;
    }
}
