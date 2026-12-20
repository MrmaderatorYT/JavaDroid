package com.ccs.javadroid.completion;

/**
 * The user's choices that completion consults at the moment a suggestion is
 * accepted. Set from the app's preferences whenever an editor is configured;
 * read on the editor's thread.
 */
public final class CompletionSettings {

    /** When a suggestion adds an import, also remove the imports nothing uses. */
    public static volatile boolean tidyImports;

    /** Show the signatures of the call the caret is inside. */
    public static volatile boolean parameterHints = true;

    private CompletionSettings() {}
}
