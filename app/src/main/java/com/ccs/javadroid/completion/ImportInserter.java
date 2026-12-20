package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out the import a suggestion needs, and where in the file it goes.
 *
 * <p>Picking {@code ArrayList} should not leave a red name and a trip to the
 * top of the file. The import is written as part of the same edit, after the
 * last import already there. This class only reads the source and says what to
 * insert where; it changes nothing itself, so it can be tested on a string.</p>
 */
final class ImportInserter {

    enum Plan {
        /** The file can already name the class. */
        NOT_NEEDED,
        /** An import has to be added. */
        ADD,
        /** Another class of the same simple name is imported; write the full name instead. */
        CONFLICT
    }

    /** A change at an offset of the source: characters taken out, then text put in. */
    static final class Edit {
        final int offset;
        /** How many characters from {@link #offset} on are deleted; 0 for a plain insertion. */
        final int remove;
        @NonNull final String text;

        Edit(int offset, @NonNull String text) {
            this(offset, 0, text);
        }

        Edit(int offset, int remove, @NonNull String text) {
            this.offset = offset;
            this.remove = remove;
            this.text = text;
        }
    }

    private static final Pattern IMPORT =
            Pattern.compile("^\\s*import\\s+(static\\s+)?([\\w.]+(?:\\.\\*)?)\\s*;");
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;");
    private static final Pattern TYPE_DECLARATION = Pattern.compile(
            "^\\s*(?:@\\w+(?:\\([^)]*\\))?\\s*)*"
                    + "(?:(?:public|protected|private|final|abstract|static|sealed|non-sealed|strictfp)\\s+)*"
                    + "(?:class|interface|enum|record|@interface)\\b");

    /** Imports live at the top; nothing below this many lines is read. */
    private static final int HEAD_LINES = 400;

    private ImportInserter() {}

    @NonNull
    static Plan plan(@NonNull CharSequence source, @NonNull String qualifiedName) {
        String simple = Types.simpleName(qualifiedName);
        String pkg = Types.packageOf(qualifiedName);
        if (pkg.isEmpty() || pkg.equals("java.lang")) return Plan.NOT_NEEDED;

        Header header = new Header(source);
        boolean wildcard = false;
        boolean samePackage = false;
        for (int i = 0; i < header.count; i++) {
            String line = header.line(i);
            Matcher pack = PACKAGE.matcher(line);
            if (pack.find() && pack.group(1).equals(pkg)) samePackage = true;
            Matcher imp = IMPORT.matcher(line);
            if (!imp.find() || imp.group(1) != null) continue;
            String imported = imp.group(2);
            if (imported.equals(qualifiedName)) return Plan.NOT_NEEDED;
            if (imported.equals(pkg + ".*")) wildcard = true;
            else if (!imported.endsWith("*") && Types.simpleName(imported).equals(simple)) {
                return Plan.CONFLICT;
            }
        }
        return wildcard || samePackage ? Plan.NOT_NEEDED : Plan.ADD;
    }

    /** Where {@code import qualifiedName;} goes, and the exact text to put there. */
    @NonNull
    static Edit edit(@NonNull CharSequence source, @NonNull String qualifiedName) {
        Header header = new Header(source);
        int lastImport = -1;
        int firstStatic = -1;
        int packageLine = -1;
        for (int i = 0; i < header.count; i++) {
            String line = header.line(i);
            if (PACKAGE.matcher(line).find()) packageLine = i;
            Matcher imp = IMPORT.matcher(line);
            if (!imp.find()) continue;
            if (imp.group(1) == null) lastImport = i;
            else if (firstStatic < 0) firstStatic = i;
        }

        String statement = "import " + qualifiedName + ";";
        if (lastImport >= 0) {
            int before = header.sortedPosition(qualifiedName);
            if (before >= 0) return new Edit(header.starts[before], statement + "\n");
            return header.after(lastImport, statement, false);
        }
        // Ordinary imports go above the static ones, with a line between.
        if (firstStatic >= 0) return new Edit(header.starts[firstStatic], statement + "\n\n");
        if (packageLine >= 0) return header.after(packageLine, statement, true);
        return new Edit(0, statement + "\n\n");
    }

    /**
     * The imports nothing in the file refers to, each as the removal of its
     * whole line.
     *
     * <p>Deliberately cautious, because it runs unasked: a name counts as used
     * if it appears as a word anywhere outside the import statements, comments
     * and strings included, so an import kept only for a {@code {@link}} in
     * Javadoc stays. Wildcard imports are never judged.</p>
     */
    @NonNull
    static List<Edit> unused(@NonNull CharSequence source) {
        Header header = new Header(source);
        List<Edit> out = new ArrayList<>();
        Set<String> used = null;
        for (int i = 0; i < header.count; i++) {
            Matcher imp = IMPORT.matcher(header.line(i));
            if (!imp.find()) continue;
            String imported = imp.group(2);
            if (imported.endsWith("*")) continue;
            if (used == null) used = wordsOutsideImports(source, header);
            if (used.contains(Types.simpleName(imported))) continue;
            int end = header.ends[i] < source.length() ? header.ends[i] + 1 : header.ends[i];
            out.add(new Edit(header.starts[i], end - header.starts[i], ""));
        }
        return out;
    }

    private static Set<String> wordsOutsideImports(CharSequence source, Header header) {
        Set<String> words = new HashSet<>();
        int n = source.length();
        int line = 0;
        int i = 0;
        while (i < n) {
            // Step over import lines whole; their own text must not count as a use.
            while (line < header.count && header.ends[line] < i) line++;
            if (line < header.count && i == header.starts[line]
                    && IMPORT.matcher(header.line(line)).find()) {
                i = header.ends[line] + 1;
                continue;
            }
            char c = source.charAt(i);
            if (Character.isJavaIdentifierStart(c)) {
                int from = i;
                while (i < n && Character.isJavaIdentifierPart(source.charAt(i))) i++;
                words.add(source.subSequence(from, i).toString());
            } else {
                i++;
            }
        }
        return words;
    }

    /** The lines above the first type declaration, with their offsets. */
    private static final class Header {
        final CharSequence source;
        final int[] starts = new int[HEAD_LINES];
        final int[] ends = new int[HEAD_LINES];
        int count;

        Header(CharSequence source) {
            this.source = source;
            int n = source.length();
            int at = 0;
            while (count < HEAD_LINES && at <= n) {
                int end = at;
                while (end < n && source.charAt(end) != '\n') end++;
                String line = source.subSequence(at, end).toString();
                if (TYPE_DECLARATION.matcher(line).find()) break;
                starts[count] = at;
                ends[count] = end;
                count++;
                if (end >= n) break;
                at = end + 1;
            }
        }

        String line(int i) {
            return source.subSequence(starts[i], ends[i]).toString();
        }

        /**
         * The line of the import a new one belongs in front of, when the
         * imports are kept in alphabetical order; -1 when they are not, or
         * when the new one sorts after them all.
         */
        int sortedPosition(String qualifiedName) {
            String previous = null;
            int before = -1;
            for (int i = 0; i < count; i++) {
                Matcher imp = IMPORT.matcher(line(i));
                if (!imp.find() || imp.group(1) != null) continue;
                String name = imp.group(2);
                if (previous != null && previous.compareTo(name) > 0) return -1;   // not sorted
                if (before < 0 && name.compareTo(qualifiedName) > 0) before = i;
                previous = name;
            }
            return before;
        }

        /** An insertion that puts {@code statement} on a line of its own below line {@code i}. */
        Edit after(int i, String statement, boolean blankBefore) {
            String lead = blankBefore ? "\n" : "";
            if (ends[i] < source.length()) {
                // Just past the line break: the statement and its own break go before the next line.
                return new Edit(ends[i] + 1, lead + statement + "\n");
            }
            // The line is the last of the file and has no break to insert after.
            return new Edit(ends[i], "\n" + lead + statement);
        }
    }
}
