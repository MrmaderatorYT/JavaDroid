package com.ccs.javadroid.completion;

import android.content.Context;

import androidx.annotation.NonNull;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The functions and macros that come with Clojure, by namespace, with their argument lists. */
final class ClojureLibrary {

    static final class Var {
        final String name;
        /** f for a function, m for a macro, s for a special form, v for a value. */
        final char kind;
        /** {@code [f coll] [f val coll]}. */
        final String arguments;

        Var(String name, char kind, String arguments) {
            this.name = name;
            this.kind = kind;
            this.arguments = arguments;
        }
    }

    static final String CORE = "clojure.core";
    private static final String ASSET = "completion/clojure.txt";
    private static volatile ClojureLibrary loaded;

    final Map<String, Map<String, Var>> namespaces = new LinkedHashMap<>();

    @NonNull
    static ClojureLibrary of(@NonNull Context context) {
        ClojureLibrary library = loaded;
        if (library != null) return library;
        try (Reader in = new InputStreamReader(context.getAssets().open(ASSET), StandardCharsets.UTF_8)) {
            library = read(in);
        } catch (IOException missing) {
            library = new ClojureLibrary();
        }
        loaded = library;
        return library;
    }

    @NonNull
    static ClojureLibrary read(@NonNull Reader in) throws IOException {
        ClojureLibrary library = new ClojureLibrary();
        BufferedReader lines = new BufferedReader(in);
        Map<String, Var> namespace = new LinkedHashMap<>();
        for (String line = lines.readLine(); line != null; line = lines.readLine()) {
            if (line.startsWith("# ")) {
                String name = line.substring(2).trim();
                if (name.equals("special")) name = CORE;              // written like any other call
                namespace = library.namespaces.get(name);
                if (namespace == null) library.namespaces.put(name, namespace = new LinkedHashMap<>());
                continue;
            }
            String[] cells = line.split("\t", -1);
            if (cells.length == 3) namespace.put(cells[0], new Var(cells[0], cells[1].charAt(0), cells[2]));
        }
        return library;
    }

    @NonNull
    Map<String, Var> in(String namespace) {
        Map<String, Var> vars = namespaces.get(namespace);
        return vars == null ? Collections.<String, Var>emptyMap() : vars;
    }
}
