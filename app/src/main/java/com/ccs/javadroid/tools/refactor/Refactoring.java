package com.ccs.javadroid.tools.refactor;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The outcome of a refactoring that has been worked out but not written.
 *
 * <p>Nothing here touches a file. Every refactoring is applied to the sources in
 * memory, compiled again, and offered to the user only when that build has no
 * error the first one did not have — so a refusal costs nothing.</p>
 */
public final class Refactoring {

    /** Why nothing can be done, worded for the user by the screen that asks. */
    public enum Refusal {
        /** The caret or selection is on nothing this can work with. */
        NOTHING_HERE,
        /** The declaration is in a library or the JDK. */
        LIBRARY,
        /** The name is already taken, or the result would not compile. */
        CONFLICT,
        /** The result would compile and mean something else. */
        CHANGES_MEANING,
        /** Moving the code would run it a different number of times. */
        EVALUATED_ELSEWHERE,
        /** More than one value has to come back out of the extracted code. */
        SEVERAL_RESULTS,
        /** The selection can leave the method half-way through. */
        EARLY_EXIT,
        /** The method is overridden, recursive, or used from another class. */
        CANNOT_INLINE
    }

    public static final class Edit {
        public final File file;
        public final int start;
        public final int end;
        public final String text;

        public Edit(File file, int start, int end, String text) {
            this.file = file;
            this.start = start;
            this.end = end;
            this.text = text;
        }
    }

    public final Refusal refusal;
    /** The compiler's words or the place concerned; may be empty. */
    public final String detail;
    public final List<Edit> edits;
    /** Set when a public type was renamed and its file has to follow. */
    public final File renameFrom;
    public final File renameTo;
    /** Uses the compiler could not resolve, left alone. */
    public final List<JavaIndex.Occurrence> unresolved;

    private Refactoring(Refusal refusal, String detail, List<Edit> edits, File renameFrom,
                        File renameTo, List<JavaIndex.Occurrence> unresolved) {
        this.refusal = refusal;
        this.detail = detail == null ? "" : detail;
        this.edits = edits;
        this.renameFrom = renameFrom;
        this.renameTo = renameTo;
        this.unresolved = unresolved;
    }

    static Refactoring refuse(Refusal reason, String detail) {
        return new Refactoring(reason, detail, Collections.emptyList(), null, null,
                Collections.emptyList());
    }

    static Refactoring of(List<Edit> edits) {
        return new Refactoring(null, "", edits, null, null, Collections.emptyList());
    }

    static Refactoring of(List<Edit> edits, File renameFrom, File renameTo,
                          List<JavaIndex.Occurrence> unresolved) {
        return new Refactoring(null, "", edits, renameFrom, renameTo, unresolved);
    }

    /** For names matched by spelling, where there is nothing to verify against. */
    public static Refactoring byName(List<Edit> edits) { return of(edits); }

    /** The same plan with places the user added by hand. */
    public Refactoring with(List<Edit> all) {
        return new Refactoring(refusal, detail, all, renameFrom, renameTo, unresolved);
    }

    public boolean possible() { return refusal == null; }

    /** The files this changes, in the order they were given, with their new text. */
    public Map<File, String> apply(Map<File, String> sources) {
        Map<File, TreeMap<Integer, Edit>> perFile = new LinkedHashMap<>();
        for (Edit e : edits) {
            perFile.computeIfAbsent(e.file, f -> new TreeMap<>()).put(e.start, e);
        }
        Map<File, String> out = new LinkedHashMap<>();
        for (Map.Entry<File, TreeMap<Integer, Edit>> entry : perFile.entrySet()) {
            StringBuilder text = new StringBuilder(sources.get(entry.getKey()));
            // From the end, so the offsets still to come stay true.
            for (Edit e : entry.getValue().descendingMap().values()) {
                text.replace(e.start, e.end, e.text);
            }
            out.put(entry.getKey(), text.toString());
        }
        return out;
    }

    /** All sources as they would be afterwards, a renamed file under its new name. */
    Map<File, String> after(Map<File, String> sources) {
        Map<File, String> changed = apply(sources);
        Map<File, String> out = new LinkedHashMap<>();
        for (Map.Entry<File, String> e : sources.entrySet()) {
            String text = changed.getOrDefault(e.getKey(), e.getValue());
            out.put(e.getKey().equals(renameFrom) ? renameTo : e.getKey(), text);
        }
        return out;
    }

    /**
     * The first error the second build has and the first did not, or null.
     *
     * <p>Counted per file and kind rather than matched by position: everything
     * below an edit has moved.</p>
     */
    static JavaIndex.Failure newFailure(JavaIndex before, JavaIndex after, File from, File to) {
        Map<String, Integer> known = new HashMap<>();
        for (JavaIndex.Failure f : before.failures()) {
            File file = f.file != null && f.file.equals(from) ? to : f.file;
            known.merge(file + "|" + f.id, 1, Integer::sum);
        }
        List<JavaIndex.Failure> fresh = new ArrayList<>();
        for (JavaIndex.Failure f : after.failures()) {
            String key = f.file + "|" + f.id;
            Integer left = known.get(key);
            if (left != null && left > 0) known.put(key, left - 1);
            else fresh.add(f);
        }
        return fresh.isEmpty() ? null : fresh.get(0);
    }

    static String describe(JavaIndex.Failure f) {
        return (f.file == null ? "" : f.file.getName() + ":" + f.line + " — ") + f.message;
    }

    public static int lineOf(String text, int offset) {
        int line = 1;
        for (int i = 0; i < offset && i < text.length(); i++) if (text.charAt(i) == '\n') line++;
        return line;
    }
}
