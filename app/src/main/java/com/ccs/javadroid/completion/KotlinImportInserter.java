package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out the import a Kotlin suggestion needs, and where in the file it
 * goes.
 *
 * <p>The Kotlin counterpart of {@link ImportInserter}, with the three things
 * that differ: an import has no semicolon, it may rename what it imports
 * ({@code import a.b.C as D}), and a good many names — everything in
 * {@code kotlin.*}, {@code java.lang.*} and aliases such as
 * {@code ArrayList} — need no import at all. Like its counterpart this class
 * only reads the source and says what to insert where.</p>
 */
final class KotlinImportInserter {

    private static final Pattern IMPORT =
            Pattern.compile(
            "^\\s*import\\s+([\\w`]+(?:\\.[\\w`]+)*(?:\\.\\*)?)(?:\\s+as\\s+([\\w`]+))?\\s*;?");
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.`]+)\\s*;?");

    /** Imports live at the top; nothing below this many lines is read. */
    private static final int HEAD_LINES = 400;

    private KotlinImportInserter() {}

    /**
     * @param qualifiedName a class, or a top-level function or property with
     *                      its package in front
     */
    @NonNull
    static ImportInserter.Plan plan(@NonNull CharSequence source, @NonNull String qualifiedName) {
        String simple = Types.simpleName(qualifiedName);
        String pkg = Types.packageOf(qualifiedName);
        if (pkg.isEmpty() || KotlinStdLibrary.isDefaultPackage(pkg)
                || KotlinStdLibrary.isAliasedJavaClass(qualifiedName)) {
            return ImportInserter.Plan.NOT_NEEDED;
        }

        Header header = new Header(source);
        boolean wildcard = false;
        boolean samePackage = false;
        for (int i = 0; i < header.count; i++) {
            String line = header.line(i);
            Matcher pack = PACKAGE.matcher(line);
            if (pack.find() && pack.group(1).equals(pkg)) samePackage = true;
            Matcher imp = IMPORT.matcher(line);
            if (!imp.find()) continue;
            String imported = imp.group(1);
            String alias = imp.group(2);
            if (imported.equals(qualifiedName)) {
                // Imported under another name: the simple name is not available here.
                return alias == null || alias.equals(simple)
                        ? ImportInserter.Plan.NOT_NEEDED : ImportInserter.Plan.CONFLICT;
            }
            if (imported.equals(pkg + ".*")) {
                wildcard = true;
            } else if (alias != null) {
                if (alias.equals(simple)) return ImportInserter.Plan.CONFLICT;
            } else if (!imported.endsWith("*") && Types.simpleName(imported).equals(simple)) {
                return ImportInserter.Plan.CONFLICT;
            }
        }
        return wildcard || samePackage ? ImportInserter.Plan.NOT_NEEDED : ImportInserter.Plan.ADD;
    }

    /** Where {@code import qualifiedName} goes, and the exact text to put there. */
    @NonNull
    static ImportInserter.Edit edit(@NonNull CharSequence source, @NonNull String qualifiedName) {
        Header header = new Header(source);
        int lastImport = -1;
        int packageLine = -1;
        int fileAnnotation = -1;
        for (int i = 0; i < header.count; i++) {
            String line = header.line(i);
            if (PACKAGE.matcher(line).find()) packageLine = i;
            else if (IMPORT.matcher(line).find()) lastImport = i;
            else if (line.trim().startsWith("@file:")) fileAnnotation = i;
        }
        String statement = "import " + qualifiedName;
        if (lastImport >= 0) return header.after(lastImport, statement, false);
        if (packageLine >= 0) return header.after(packageLine, statement, true);
        // A file annotation has to stay the first thing in the file.
        if (fileAnnotation >= 0) return header.after(fileAnnotation, statement, true);
        return new ImportInserter.Edit(0, statement + "\n\n");
    }

    /** The lines above the first declaration, comments left out, with their offsets. */
    private static final class Header {
        final CharSequence source;
        final int[] starts = new int[HEAD_LINES];
        final int[] ends = new int[HEAD_LINES];
        int count;

        Header(CharSequence source) {
            this.source = source;
            int n = source.length();
            int at = 0;
            int commentDepth = 0;
            int lines = 0;
            while (lines++ < HEAD_LINES && at <= n) {
                int end = at;
                while (end < n && source.charAt(end) != '\n') end++;
                String line = source.subSequence(at, end).toString();
                boolean inComment = commentDepth > 0;
                commentDepth = commentDepthAfter(line, commentDepth);
                String trimmed = line.trim();
                boolean passive = inComment || trimmed.isEmpty() || trimmed.startsWith("//")
                        || trimmed.startsWith("/*") || trimmed.startsWith("#!");
                if (!passive) {
                    boolean header = trimmed.startsWith("package") || trimmed.startsWith("import")
                            || trimmed.startsWith("@file:");
                    if (!header) break;                    // the first declaration: imports end here
                    starts[count] = at;
                    ends[count] = end;
                    count++;
                }
                if (end >= n) break;
                at = end + 1;
            }
        }

        /** Kotlin's block comments nest, so a depth is carried from line to line. */
        private static int commentDepthAfter(String line, int depth) {
            for (int i = 0; i + 1 < line.length(); i++) {
                char c = line.charAt(i);
                char next = line.charAt(i + 1);
                if (depth == 0 && c == '/' && next == '/') break;
                if (c == '/' && next == '*') {
                    depth++;
                    i++;
                } else if (c == '*' && next == '/' && depth > 0) {
                    depth--;
                    i++;
                }
            }
            return depth;
        }

        String line(int i) {
            return source.subSequence(starts[i], ends[i]).toString();
        }

        /** An insertion that puts {@code statement} on a line of its own below line {@code i}. */
        ImportInserter.Edit after(int i, String statement, boolean blankBefore) {
            String lead = blankBefore ? "\n" : "";
            if (ends[i] < source.length()) {
                // Just past the line break: the statement and its own break go before the next line.
                return new ImportInserter.Edit(ends[i] + 1, lead + statement + "\n");
            }
            // The line is the last of the file and has no break to insert after.
            return new ImportInserter.Edit(ends[i], "\n" + lead + statement);
        }
    }
}
