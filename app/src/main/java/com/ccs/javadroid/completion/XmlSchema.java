package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.XmlScanner.Element;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What may be written where in one kind of build file. */
abstract class XmlSchema {

    /** One thing that can be written: a name and a few words about it. */
    static final class Option {
        @NonNull final String name;
        @NonNull final String about;
        /** What is inserted after the name, a snippet body; null for the name alone. */
        @Nullable final String body;

        Option(@NonNull String name, @NonNull String about, @Nullable String body) {
            this.name = name;
            this.about = about;
            this.body = body;
        }

        Option(@NonNull String name, @NonNull String about) {
            this(name, about, null);
        }
    }

    /** Elements allowed in {@code parent}, the usual ones first. The body follows the name in the tag. */
    @NonNull
    abstract List<Option> children(@NonNull Element parent);

    @NonNull
    List<Option> attributes(@NonNull Element element) {
        return Collections.emptyList();
    }

    /** What may be written inside the quotes of an attribute. */
    @NonNull
    List<Option> attributeValues(@NonNull Element element, @NonNull String attribute, @Nullable File dir) {
        return Collections.emptyList();
    }

    /** What may be written between the tags of {@code element}. */
    @NonNull
    List<Option> textValues(@NonNull Element element, @Nullable File dir) {
        return Collections.emptyList();
    }

    /** Whole fragments offered by a short name where elements go. */
    @NonNull
    List<Option> templates(@NonNull Element parent) {
        return Collections.emptyList();
    }

    /** Names that make sense between <code>${</code> and <code>}</code>. */
    @NonNull
    abstract List<Option> properties(@NonNull Element document);

    /** Whether a second element of this name beside the first would be a mistake. */
    abstract boolean onlyOnce(@NonNull Element parent, @NonNull String child);

    // ── For the schemas ─────────────────────────────────────────────────────

    static List<Option> words(String about, String... names) {
        List<Option> out = new ArrayList<>(names.length);
        for (String name : names) out.add(new Option(name, about));
        return out;
    }

    /** Pairs of a name and what it is. */
    static List<Option> described(String... pairs) {
        List<Option> out = new ArrayList<>(pairs.length / 2);
        for (int i = 0; i + 1 < pairs.length; i += 2) out.add(new Option(pairs[i], pairs[i + 1]));
        return out;
    }

    /**
     * Directories and, when asked, files for a path that may be half typed.
     *
     * @param typed the path so far; what follows its last slash is matched by the caller
     */
    static List<Option> files(@Nullable File dir, String typed, boolean directoriesOnly) {
        List<Option> out = new ArrayList<>();
        if (dir == null || typed.contains("$") || typed.startsWith("/")) return out;
        String head = typed.substring(0, typed.lastIndexOf('/') + 1);
        File[] entries = new File(dir, head).listFiles();
        if (entries == null) return out;
        java.util.Arrays.sort(entries);
        for (File f : entries) {
            if (f.getName().startsWith(".")) continue;
            if (directoriesOnly && !f.isDirectory()) continue;
            out.add(new Option(head + f.getName(), f.isDirectory() ? "directory" : "file"));
        }
        return out;
    }
}
