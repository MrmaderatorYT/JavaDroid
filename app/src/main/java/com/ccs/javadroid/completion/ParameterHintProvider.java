package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * A language that can say what the call around the caret expects. The editor's
 * {@link ParameterHintWindow} asks whichever language the editor has.
 */
public interface ParameterHintProvider {

    /**
     * Called off the main thread, with a snapshot of the text.
     *
     * @return the overloads of the call at {@code caret}, or null when the
     *         caret is in no call this language can follow
     */
    @Nullable
    ParameterInfo parameterInfo(@NonNull CharSequence source, int caret);
}
