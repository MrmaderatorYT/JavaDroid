package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A Clojure file read as the nested forms it is made of, and what it declares.
 *
 * <p>A form left open runs to the end of the file, as it does while it is being
 * written; a stray closing bracket is ignored.</p>
 */
final class ClojureFile {

    static final class Form {
        /** The opening bracket; {@code "} for a string, {@code \} for a character, 0 for a symbol, keyword or number. */
        final char kind;
        final int start;
        int end = Integer.MAX_VALUE;
        String text = "";
        /** {@code ^String}: the type hint in front. */
        @Nullable String hint;
        final List<Form> forms = new ArrayList<>();
        @Nullable final Form parent;

        Form(char kind, int start, @Nullable Form parent) {
            this.kind = kind;
            this.start = start;
            this.parent = parent;
        }

        boolean symbol() {
            return kind == 0 && !text.isEmpty() && !text.startsWith(":") && !Character.isDigit(text.charAt(0));
        }

        /** What is called: the first symbol of a list. */
        @NonNull
        String head() {
            return kind == '(' && !forms.isEmpty() && forms.get(0).kind == 0 ? forms.get(0).text : "";
        }
    }

    static final class Def {
        final String name;
        final char kind;
        final String arguments;
        final boolean hidden;

        Def(String name, char kind, String arguments, boolean hidden) {
            this.name = name;
            this.kind = kind;
            this.arguments = arguments;
            this.hidden = hidden;
        }
    }

    final Form root = new Form('*', 0, null);
    String namespace = "user";
    final Map<String, Def> defs = new LinkedHashMap<>();
    /** {@code str} to {@code clojure.string}. */
    final Map<String, String> aliases = new LinkedHashMap<>();
    /** Names brought in by {@code :refer}, and where from; {@code *} for everything. */
    final Map<String, String> refers = new LinkedHashMap<>();
    /** Qualified names of imported classes. */
    final Set<String> imports = new LinkedHashSet<>();
    final Set<String> keywords = new LinkedHashSet<>();
    /** The caret given to {@link #parse(CharSequence, int)} is in a string, a comment or a character. */
    boolean inert;

    private ClojureFile() {}

    @NonNull
    static ClojureFile parse(@NonNull CharSequence s) {
        return parse(s, -1);
    }

    @NonNull
    static ClojureFile parse(@NonNull CharSequence s, int caret) {
        ClojureFile file = new ClojureFile();
        file.read(s, caret);
        file.declarations(file.root, 0);
        return file;
    }

    static boolean symbolPart(char c) {
        return !Character.isWhitespace(c) && c != ',' && "()[]{}\"\\;`~@^".indexOf(c) < 0;
    }

    private void read(CharSequence s, int caret) {
        Form open = root;
        String hint = null;
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == ',' || c == '\'' || c == '`' || c == '~' || c == '@'
                    || c == '#' && i + 1 < n && "({\"'_?".indexOf(s.charAt(i + 1)) >= 0) {
                i++;
                continue;
            }
            if (c == ';') {
                int start = i;
                while (i < n && s.charAt(i) != '\n') i++;
                if (caret > start && caret <= i) inert = true;
                continue;
            }
            if (c == '"') {
                Form text = new Form('"', i, open);
                i++;
                while (i < n && s.charAt(i) != '"') i += s.charAt(i) == '\\' ? 2 : 1;
                i = Math.min(n, i + 1);
                boolean closed = i - 1 > text.start && s.charAt(i - 1) == '"';
                if (caret > text.start && (caret < i || !closed)) inert = true;
                text.end = i;
                open.forms.add(text);
                continue;
            }
            if (c == '\\') {
                Form character = new Form('\\', i, open);
                i = Math.min(n, i + 2);
                while (i < n && symbolPart(s.charAt(i))) i++;
                if (caret > character.start && caret <= i) inert = true;
                character.end = i;
                open.forms.add(character);
                continue;
            }
            if (c == '^') {
                int start = ++i;
                while (i < n && symbolPart(s.charAt(i))) i++;
                if (i > start) hint = s.subSequence(start, i).toString();
                continue;
            }
            if (c == '(' || c == '[' || c == '{') {
                Form form = new Form(c, i++, open);
                form.hint = hint;
                hint = null;
                open.forms.add(form);
                open = form;
                continue;
            }
            if (c == ')' || c == ']' || c == '}') {
                char opener = c == ')' ? '(' : c == ']' ? '[' : '{';
                Form match = open;
                while (match != root && match.kind != opener) match = match.parent;
                i++;
                if (match != root) {
                    match.end = i;
                    open = match.parent;
                }
                continue;
            }
            Form word = new Form((char) 0, i, open);
            while (i < n && symbolPart(s.charAt(i))) i++;
            if (i == word.start) {
                i++;
                continue;
            }
            word.end = i;
            word.text = s.subSequence(word.start, i).toString();
            word.hint = hint;
            hint = null;
            if (word.text.startsWith(":") && word.text.length() > 1 && caret != i) keywords.add(word.text);
            open.forms.add(word);
        }
    }

    /** The innermost form around an offset. */
    @NonNull
    Form at(int offset) {
        Form form = root;
        descend:
        while (true) {
            for (Form child : form.forms) {
                if (child.kind != 0 && child.kind != '"' && child.kind != '\\' && child.start < offset
                        && offset < child.end) {
                    form = child;
                    continue descend;
                }
            }
            return form;
        }
    }

    // ── What it declares ────────────────────────────────────────────────────

    private void declarations(Form form, int depth) {
        if (depth > 40) return;
        for (Form child : form.forms) {
            String head = child.head();
            if (head.equals("ns") && child.forms.size() > 1) {
                namespace = child.forms.get(1).text;
                for (Form clause : child.forms) {
                    if (clause.kind == '(') clause(clause.head(), clause);
                }
            } else if (head.equals("require") || head.equals("use") || head.equals("import")) {
                clause(":" + head, child);
            } else if (head.startsWith("def") && child.forms.size() > 1 && child.forms.get(1).symbol()) {
                define(head, child);
            }
            if (child.kind == '(') declarations(child, depth + 1);
        }
    }

    private void define(String head, Form form) {
        String name = form.forms.get(1).text;
        char kind = head.equals("defmacro") ? 'm'
                : head.startsWith("defn") || head.equals("defmulti") ? 'f'
                : head.equals("defrecord") || head.equals("deftype") ? 'c' : 'v';
        StringBuilder arguments = new StringBuilder();
        for (int i = 2; i < form.forms.size(); i++) {
            Form f = form.forms.get(i);
            if (f.kind == '[') {
                arguments.append(vector(f));
                break;
            }
            if (f.kind == '(' && !f.forms.isEmpty() && f.forms.get(0).kind == '[' && kind != 'v') {
                if (arguments.length() > 0) arguments.append(' ');
                arguments.append(vector(f.forms.get(0)));
            }
            if (f.kind == '(' && head.equals("defprotocol") && !f.head().isEmpty()) {
                String method = f.head();
                Form parameters = f.forms.size() > 1 && f.forms.get(1).kind == '[' ? f.forms.get(1) : null;
                defs.put(method, new Def(method, 'f', parameters == null ? "[this]" : vector(parameters), false));
            }
        }
        if (kind == 'c') {
            defs.put("->" + name, new Def("->" + name, 'f', arguments.toString(), false));
            if (head.equals("defrecord")) defs.put("map->" + name, new Def("map->" + name, 'f', "[m]", false));
        }
        defs.put(name, new Def(name, kind, arguments.toString(), head.equals("defn-")));
    }

    private static String vector(Form form) {
        StringBuilder sb = new StringBuilder("[");
        for (Form f : form.forms) {
            if (sb.length() > 1) sb.append(' ');
            sb.append(f.kind == '[' ? "[…]" : f.kind == '{' ? "{…}" : f.text);
        }
        return sb.append(']').toString();
    }

    private void clause(String kind, Form clause) {
        for (int i = 1; i < clause.forms.size(); i++) {
            Form f = clause.forms.get(i);
            if (kind.equals(":import")) {
                if (f.symbol()) imports.add(f.text);
                else if (!f.forms.isEmpty()) {
                    for (int j = 1; j < f.forms.size(); j++) imports.add(f.forms.get(0).text + "." + f.forms.get(j).text);
                }
                continue;
            }
            if (f.symbol()) {
                aliases.put(f.text, f.text);
                if (kind.equals(":use")) refers.put("*" + f.text, f.text);
                continue;
            }
            if (f.forms.isEmpty()) continue;
            String name = f.forms.get(0).text;
            aliases.put(name, name);
            if (kind.equals(":use")) refers.put("*" + name, name);
            for (int j = 1; j + 1 < f.forms.size(); j++) {
                Form value = f.forms.get(j + 1);
                String option = f.forms.get(j).text;
                if (option.equals(":as") || option.equals(":as-alias")) aliases.put(value.text, name);
                if (option.equals(":refer") || option.equals(":only")) {
                    if (value.text.equals(":all")) refers.put("*" + name, name);
                    for (Form r : value.forms) refers.put(r.text, name);
                }
            }
        }
    }
}
