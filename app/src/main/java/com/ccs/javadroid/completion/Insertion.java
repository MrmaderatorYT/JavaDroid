package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * The edit that accepting a suggestion makes, worked out before anything is
 * touched.
 *
 * <p>Accepting a suggestion is more than pasting its name. A method gets its
 * parentheses and the caret between them when there is something to pass; a
 * class that is not imported gets its import; and in replace mode the rest of
 * the word under the caret goes too, so completing in the middle of a name
 * does not leave its tail behind. All of that is decided here from the text
 * alone; applying it to the editor is a few mechanical calls.</p>
 */
final class Insertion {

    /** The range that is replaced, as offsets into the text before the edit. */
    final int start;
    final int end;
    /** What goes in its place; empty when a {@link #snippet} is expanded there instead. */
    @NonNull final String text;
    /** A template to expand at {@link #start} once the range is deleted. */
    @Nullable final String snippet;
    /**
     * Changes to the imports: the one being added and, when asked for, the
     * removal of those nothing uses. Positioned in the text before the edit,
     * and ordered last first, so applying one never moves the next.
     */
    @NonNull final List<ImportInserter.Edit> headerEdits;
    /** Where the caret ends up, in the text after everything is applied. */
    final int caret;

    private Insertion(int start, int end, String text, @Nullable String snippet,
                      List<ImportInserter.Edit> headerEdits, int caret) {
        this.start = start;
        this.end = end;
        this.text = text;
        this.snippet = snippet;
        this.headerEdits = headerEdits;
        this.caret = caret;
    }

    @NonNull
    static Insertion plan(@NonNull CharSequence source, @NonNull Candidate c, int caret,
                          int prefixLength, boolean replace) {
        return plan(source, c, caret, prefixLength, replace, false);
    }

    /**
     * @param source       the whole text
     * @param caret        offset of the caret
     * @param prefixLength how many typed characters before the caret the suggestion replaces
     * @param replace      whether the identifier characters after the caret are replaced as well
     * @param tidyImports  when an import is added, also drop the imports nothing uses
     */
    @NonNull
    static Insertion plan(@NonNull CharSequence source, @NonNull Candidate c, int caret,
                          int prefixLength, boolean replace, boolean tidyImports) {
        int length = source.length();
        caret = Math.max(0, Math.min(caret, length));
        int start = c.replaceFrom >= 0 ? Math.min(c.replaceFrom, caret) : caret - prefixLength;
        if (start < 0) start = 0;
        int end = caret;
        if (replace) {
            while (end < length && Character.isJavaIdentifierPart(source.charAt(end))) end++;
        }
        char next = end < length ? source.charAt(end) : '\0';

        ImportInserter.Plan plan = c.importName == null
                ? ImportInserter.Plan.NOT_NEEDED : Imports.plan(c.importStyle, source, c.importName);
        List<ImportInserter.Edit> headerEdits = new ArrayList<>();
        if (plan == ImportInserter.Plan.ADD) {
            headerEdits.add(Imports.edit(c.importStyle, source, c.importName));
            if (tidyImports && c.importStyle == Candidate.ImportStyle.JAVA) {
                headerEdits.addAll(ImportInserter.unused(source));
            }
        }
        // Imports live above the code. One that would fall inside or below the
        // replaced range cannot be told apart from the edit itself, and is left out.
        for (int i = headerEdits.size() - 1; i >= 0; i--) {
            ImportInserter.Edit e = headerEdits.get(i);
            if (e.offset + e.remove > start) headerEdits.remove(i);
        }
        Collections.sort(headerEdits, new Comparator<ImportInserter.Edit>() {
            @Override
            public int compare(ImportInserter.Edit a, ImportInserter.Edit b) {
                // Last first; at the same place the removal goes before the insertion.
                if (a.offset != b.offset) return b.offset - a.offset;
                return b.remove - a.remove;
            }
        });
        // Everything below the imports moves by what they gained or lost.
        int shift = 0;
        for (ImportInserter.Edit e : headerEdits) shift += e.text.length() - e.remove;

        if (c.snippet != null) {
            return new Insertion(start, end, "", c.snippet, headerEdits, start + shift);
        }

        String insert = c.insertText;
        int back = c.caretBack;
        int forward = 0;
        if (plan == ImportInserter.Plan.CONFLICT && c.isType() && insert.startsWith(c.name)) {
            // Another class of this name is imported already; only the full name is unambiguous.
            insert = c.importName + insert.substring(c.name.length());
        } else if (plan == ImportInserter.Plan.CONFLICT && !c.qualifier.isEmpty()
                && insert.startsWith(c.qualifier)) {
            insert = c.importName + "." + insert.substring(c.qualifier.length());
        }
        if (c.call) {
            if (next == '(') {
                forward = 1;                    // step into the parentheses already there
            } else {
                insert = insert + "()";
                back = c.hasParameters ? 1 : 0;
            }
        } else if (insert.endsWith("()") && next == '(') {
            // Completing a constructor in front of its own argument list.
            insert = insert.substring(0, insert.length() - 2);
            back = 0;
            forward = 1;
        } else if (back == 0 && insert.length() > 1 && next == insert.charAt(insert.length() - 1)
                && (next == ' ' || next == ';' || next == '(')) {
            // The text already has the space, semicolon or parenthesis this would add: step over it.
            insert = insert.substring(0, insert.length() - 1);
            forward = 1;
        }
        return new Insertion(start, end, insert, null, headerEdits,
                start + insert.length() - back + forward + shift);
    }

    /** The text as it reads once the edit is applied; for a snippet, with the range deleted. */
    @NonNull
    String applyTo(@NonNull CharSequence source) {
        StringBuilder out = new StringBuilder(source);
        out.replace(start, end, text);
        for (ImportInserter.Edit e : headerEdits) {
            out.replace(e.offset, e.offset + e.remove, e.text);
        }
        return out.toString();
    }
}
