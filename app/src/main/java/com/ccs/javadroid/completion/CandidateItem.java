package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.lang.completion.CompletionItemKind;
import io.github.rosemoe.sora.lang.completion.snippet.CodeSnippet;
import io.github.rosemoe.sora.lang.completion.snippet.parser.CodeSnippetParser;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.Content;
import io.github.rosemoe.sora.widget.CodeEditor;

/**
 * A {@link Candidate} as the editor's popup holds it, whichever language's
 * engine produced it.
 *
 * <p>What accepting it changes is decided by {@link Insertion}; this class
 * carries that out on the editor's text and puts the caret where it belongs,
 * or starts the template when the suggestion is one. It also tells
 * {@link UsageStats} that the suggestion was picked.</p>
 */
public final class CandidateItem extends CompletionItem {

    @NonNull final Candidate candidate;
    /** Whether the list this item is in preselects its first entry. */
    final boolean focused;
    /** What had been typed when the suggestion was made. */
    @NonNull private final String typed;
    /** The language the suggestion belongs to, as {@link UsageStats} names it. */
    @NonNull private final String language;

    CandidateItem(@NonNull Candidate candidate, @NonNull String typed, boolean focused,
                  @NonNull String language) {
        super(candidate.qualifier + candidate.name + candidate.tail, candidate.typeText);
        this.candidate = candidate;
        this.focused = focused;
        this.typed = typed;
        this.language = language;
        this.prefixLength = typed.length();
        this.kind = editorKind(candidate.kind);
    }

    @NonNull
    public Candidate candidate() {
        return candidate;
    }

    /**
     * True when the name is typed out in full and accepting would only repeat
     * it. Enter then means a new line, not "pick this".
     */
    boolean alreadyTyped() {
        Candidate c = candidate;
        if (c.snippet != null || c.call || c.importName != null || c.replaceFrom >= 0) return false;
        return c.name.equals(typed) && c.qualifier.isEmpty();
    }

    @Override
    public void performCompletion(@NonNull CodeEditor editor, @NonNull Content text,
                                  @NonNull CharPosition position) {
        performCompletion(editor, text, position.line, position.column);
    }

    @Override
    public void performCompletion(@NonNull CodeEditor editor, @NonNull Content text,
                                  int line, int column) {
        int caret = text.getCharIndex(line, column);
        Insertion edit = Insertion.plan(text, candidate, caret, prefixLength,
                IdeaCompletionWindow.isReplacing(editor), CompletionSettings.tidyImports);

        CodeSnippet snippet = null;
        if (edit.snippet != null) {
            try {
                snippet = CodeSnippetParser.parse(Templates.forEditor(edit.snippet));
            } catch (RuntimeException malformed) {
                // A template that does not parse still inserts its name, below.
            }
        }

        String replacement = edit.snippet != null && snippet == null ? candidate.name : edit.text;
        if (edit.end > edit.start || !replacement.isEmpty()) {
            replace(text, edit.start, edit.end, replacement);
        }
        // Ordered last first, so each offset still means what it did when planned.
        for (ImportInserter.Edit header : edit.headerEdits) {
            replace(text, header.offset, header.offset + header.remove, header.text);
        }

        UsageStats stats = UsageStats.current();
        if (stats != null) {
            stats.record(language, candidate);
            CompletionServices.accepted();
        }

        int target = edit.caret;
        if (snippet != null) {
            editor.getSnippetController().startSnippet(Math.min(target, text.length()), snippet, "");
            return;
        }
        if (edit.snippet != null) target += replacement.length();
        target = Math.max(0, Math.min(target, text.length()));
        CharPosition at = text.getIndexer().getCharPosition(target);
        editor.setSelection(at.line, at.column);
        // A call that wants arguments: show what it wants, as typing the
        // parenthesis by hand would have.
        if (candidate.call && candidate.hasParameters && CompletionSettings.parameterHints) {
            ParameterHintWindow.show(editor);
        }
    }

    private static void replace(Content text, int from, int to, String with) {
        from = Math.max(0, Math.min(from, text.length()));
        to = Math.max(from, Math.min(to, text.length()));
        CharPosition start = text.getIndexer().getCharPosition(from);
        int startLine = start.line, startColumn = start.column;
        if (to == from) {
            if (!with.isEmpty()) text.insert(startLine, startColumn, with);
            return;
        }
        CharPosition end = text.getIndexer().getCharPosition(to);
        text.replace(startLine, startColumn, end.line, end.column, with);
    }

    /** The nearest thing the editor's own vocabulary has for each kind. */
    private static CompletionItemKind editorKind(Candidate.Kind kind) {
        switch (kind) {
            case LOCAL: case PARAMETER: case NAME: return CompletionItemKind.Variable;
            case FIELD: return CompletionItemKind.Field;
            case ENUM_CONSTANT: return CompletionItemKind.EnumMember;
            case METHOD: case OVERRIDE: return CompletionItemKind.Method;
            case FUNCTION: return CompletionItemKind.Function;
            case STRUCT: case TYPEDEF: return CompletionItemKind.Struct;
            case NAMESPACE: return CompletionItemKind.Module;
            case MACRO: return CompletionItemKind.Constant;
            case HEADER: return CompletionItemKind.File;
            case PROPERTY: return CompletionItemKind.Property;
            case BLOCK: return CompletionItemKind.Module;
            case CONSTRUCTOR: return CompletionItemKind.Constructor;
            case CLASS: case RECORD: return CompletionItemKind.Class;
            case INTERFACE: case ANNOTATION: return CompletionItemKind.Interface;
            case ENUM: return CompletionItemKind.Enum;
            case PACKAGE: return CompletionItemKind.Module;
            case KEYWORD: return CompletionItemKind.Keyword;
            case TEMPLATE: case POSTFIX: return CompletionItemKind.Snippet;
            default: return CompletionItemKind.Text;
        }
    }
}
