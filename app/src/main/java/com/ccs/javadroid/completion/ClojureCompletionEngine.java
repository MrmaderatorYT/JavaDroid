package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.ClojureFile.Def;
import com.ccs.javadroid.completion.ClojureFile.Form;
import com.ccs.javadroid.completion.ClojureLibrary.Var;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Completion for Clojure: functions after an opening parenthesis, names bound
 * by the forms around the caret, {@code alias/function}, keywords already used,
 * and the Java side — {@code (.method obj)}, {@code Class/static}, {@code (Class.)}.
 */
final class ClojureCompletionEngine {

    private static final int LIMIT = 200;
    private static final int T_LOCAL = 900;
    private static final int T_OWN = 860;
    private static final int T_REFERRED = 840;
    private static final int T_CORE = 760;
    private static final int T_ALIASED = 700;
    private static final int T_CLASS = 600;
    private static final int T_NAMESPACE = 500;
    private static final int T_CLASS_FAR = 400;

    /** Asked for daily; the rest of the core library follows by name. */
    private static final Set<String> EVERYDAY = new HashSet<>(Arrays.asList(
            "let", "defn", "def", "fn", "if", "when", "cond", "map", "filter", "reduce", "str", "println", "count",
            "first", "rest", "conj", "assoc", "get", "into", "for", "doseq", "loop", "recur", "do", "not", "empty?",
            "nil?", "range", "take", "drop", "vec", "apply", "partial", "comp", "atom", "swap!", "reset!", "deref",
            "update", "keys", "vals", "sort", "sort-by", "group-by", "mapv", "filterv", "remove", "some", "every?",
            "inc", "dec", "seq", "cons", "concat", "case", "if-let", "when-let", "and", "or", "=", "ns", "->", "->>",
            "assoc-in", "get-in", "update-in", "select-keys", "merge", "contains?", "nth", "last", "second"));

    /** What the common forms look like once written; the caret waits where the first part goes. */
    private static final Map<String, String> SHAPES = new HashMap<>();

    static {
        SHAPES.put("let", "let [$1]\n  $0");
        SHAPES.put("defn", "defn ${1:name} [$2]\n  $0");
        SHAPES.put("defn-", "defn- ${1:name} [$2]\n  $0");
        SHAPES.put("defmacro", "defmacro ${1:name} [$2]\n  $0");
        SHAPES.put("def", "def ${1:name} $0");
        SHAPES.put("fn", "fn [$1] $0");
        SHAPES.put("if-let", "if-let [${1:x} $2]\n  $0");
        SHAPES.put("when-let", "when-let [${1:x} $2]\n  $0");
        SHAPES.put("loop", "loop [$1]\n  $0");
        SHAPES.put("for", "for [${1:x} ${2:coll}]\n  $0");
        SHAPES.put("doseq", "doseq [${1:x} ${2:coll}]\n  $0");
        SHAPES.put("dotimes", "dotimes [${1:i} ${2:n}]\n  $0");
        SHAPES.put("with-open", "with-open [${1:r} $2]\n  $0");
    }

    private static final Set<String> BINDERS = new HashSet<>(Arrays.asList("let", "loop", "for", "doseq", "dotimes",
            "if-let", "when-let", "if-some", "when-some", "when-first", "with-open", "with-local-vars", "let*"));

    private final CharSequence source;
    private final int caret;
    private final ClojureLibrary library;
    private final List<ClojureFile> others;
    private final ClojureFile file;
    private final TypeEnvironment env;
    private final Form form;
    private final String prefix;
    /** Whether the word stands right after an opening parenthesis. */
    private final boolean called;
    private final Map<String, Candidate> found = new LinkedHashMap<>();
    private CamelHumpMatcher matcher;
    private String typed;

    private ClojureCompletionEngine(CharSequence source, int caret, ClojureLibrary library, List<ClojureFile> others,
                                    @Nullable ProjectIndex project, @Nullable List<JarIndex> jars,
                                    boolean platformIndexed, @Nullable ClassLoader loader) {
        this.source = source;
        this.caret = Math.max(0, Math.min(caret, source.length()));
        this.library = library;
        this.others = others;
        this.file = ClojureFile.parse(source, this.caret);
        int start = this.caret;
        while (start > 0 && ClojureFile.symbolPart(source.charAt(start - 1)) && source.charAt(start - 1) != '\'') start--;
        this.prefix = source.subSequence(start, this.caret).toString();
        this.called = start > 0 && source.charAt(start - 1) == '(' && !(start > 1 && source.charAt(start - 2) == '\'');
        this.form = file.at(start);
        SourceParser.ParsedFile known = new SourceParser.ParsedFile();
        known.imports.addAll(file.imports);
        this.env = new TypeEnvironment(known, project, jars, loader);
        env.platformIndexed = platformIndexed;
        match(prefix);
    }

    @NonNull
    static JavaCompletionEngine.Result complete(@NonNull CharSequence source, int caret, @NonNull ClojureLibrary library,
                                                @NonNull List<ClojureFile> others, @Nullable ProjectIndex project,
                                                @Nullable List<JarIndex> jars, boolean platformIndexed,
                                                @Nullable ClassLoader loader) {
        return new ClojureCompletionEngine(source, caret, library, others, project, jars, platformIndexed, loader).run();
    }

    /** From here on only this much of the word is matched and replaced. */
    private void match(String part) {
        typed = part;
        matcher = new CamelHumpMatcher(part);
    }

    private JavaCompletionEngine.Result run() {
        if (file.inert || !prefix.isEmpty() && Character.isDigit(prefix.charAt(0))) return result();
        if (prefix.startsWith(":")) {
            keywords();
            return result();
        }
        String clause = clause();
        if (clause.equals(":import")) {
            classNames();
            return result();
        }
        if (clause.equals(":require") || clause.equals(":use")) {
            // [clojure.string :as str]: only the first word is a namespace.
            boolean names = form.kind == '[' && form.parent != null && form.parent.kind == '[';
            if (!names && (form.kind != '[' || form.forms.isEmpty() || form.forms.get(0).start >= caret - prefix.length())) {
                namespaces();
            } else {
                referred();
            }
            return result();
        }
        if (prefix.startsWith(".") && called) {
            match(prefix.substring(prefix.startsWith(".-") ? 2 : 1));
            methods();
            return result();
        }
        int slash = prefix.indexOf('/');
        if (slash > 0) {
            String owner = prefix.substring(0, slash);
            match(prefix.substring(slash + 1));
            qualified(owner);
            return result();
        }
        if (naming()) return new JavaCompletionEngine.Result(new ArrayList<Candidate>(), prefix, 0, false);
        if (prefix.isEmpty() && !called) return result();
        locals();
        for (Def def : file.defs.values()) offer(define(def, "", def.hidden ? "private" : file.namespace, T_OWN));
        for (Map.Entry<String, String> refer : file.refers.entrySet()) {
            boolean all = refer.getKey().startsWith("*") && refer.getKey().length() > 1;
            vars(refer.getValue(), all ? null : refer.getKey(), "", T_REFERRED);
        }
        vars(ClojureLibrary.CORE, null, "", T_CORE);
        for (Map.Entry<String, String> alias : file.aliases.entrySet()) {
            Candidate c = new Candidate(Candidate.Kind.NAMESPACE, alias.getKey());
            c.typeText = alias.getKey().equals(alias.getValue()) ? "" : alias.getValue();
            c.insertText = alias.getKey() + "/";
            c.reopen = true;
            c.tier = T_NAMESPACE;
            offer(c);
            if (prefix.length() >= 2 && !alias.getKey().equals(alias.getValue())) {
                vars(alias.getValue(), null, alias.getKey() + "/", T_ALIASED);
            }
        }
        classes();
        return result();
    }

    /** Which part of {@code ns} the caret is in, or an empty string. */
    private String clause() {
        for (Form f = form; f != null; f = f.parent) {
            String head = f.head();
            if (head.equals(":require") || head.equals(":use") || head.equals(":import")) return head;
            if (head.equals("require") || head.equals("use") || head.equals("import")) return ":" + head;
        }
        return "";
    }

    /** Whether a new name is being made up: {@code (defn na}, {@code (let [na}. */
    private boolean naming() {
        int start = caret - prefix.length();
        String head = form.head();
        int index = 0;
        for (Form f : form.forms) if (f.start < start) index++;
        if (form.kind == '(' && (head.startsWith("def") || head.equals("ns")) && index == 1) return true;
        if (form.kind != '[' || form.parent == null) return false;
        String owner = form.parent.head();
        if (BINDERS.contains(owner)) return index % 2 == 0 && form == vectorOf(form.parent);
        return (owner.startsWith("defn") || owner.equals("fn") || owner.equals("defmacro") || owner.equals("defrecord"))
                && form == vectorOf(form.parent);
    }

    @Nullable
    private static Form vectorOf(Form list) {
        for (Form f : list.forms) if (f.kind == '[') return f;
        return null;
    }

    // ── Names ───────────────────────────────────────────────────────────────

    private void locals() {
        int rank = 0;
        for (Form f = form; f != null; f = f.parent) {
            String head = f.head();
            List<Form> names = new ArrayList<>();
            Form vector = vectorOf(f);
            if (BINDERS.contains(head) && vector != null) {
                for (int i = 0; i < vector.forms.size(); i += 2) {
                    // A binding sees the ones above it, not itself.
                    if (i + 1 < vector.forms.size() && vector.forms.get(i + 1).end < caret) bound(vector.forms.get(i), names);
                    if (vector.forms.get(i).text.equals(":let") && i + 1 < vector.forms.size()) {
                        List<Form> inner = vector.forms.get(i + 1).forms;
                        for (int j = 0; j + 1 < inner.size(); j += 2) bound(inner.get(j), names);
                    }
                }
            } else if (head.startsWith("defn") || head.equals("fn") || head.equals("defmacro") || head.equals("defmethod")) {
                if (vector != null) bound(vector, names);
                if (head.equals("fn") && f.forms.size() > 1 && f.forms.get(1).symbol()) names.add(f.forms.get(1));
            } else if (f.kind == '(' && !f.forms.isEmpty() && f.forms.get(0).kind == '[') {
                bound(f.forms.get(0), names);                         // ([x] …): one arity of several
            } else if (f.parent != null && f.kind == '(' && f.parent.head().matches("defrecord|deftype|reify|extend-type")) {
                if (vector != null) bound(vector, names);
            }
            if (head.equals("defrecord") || head.equals("deftype")) {
                if (vector != null) bound(vector, names);
            }
            for (Form name : names) {
                Candidate c = new Candidate(Candidate.Kind.LOCAL, name.text);
                c.typeText = name.hint == null ? "" : name.hint;
                c.tier = T_LOCAL - Math.min(rank++, 40);
                offer(c);
            }
        }
    }

    /** The names in a binding form, taken apart as deep as it goes. */
    private void bound(Form f, List<Form> out) {
        if (f.kind == 0) {
            if (f.symbol() && !f.text.equals("&") && !f.text.equals("_") && f.end != caret) out.add(f);
        } else if (f.kind == '[') {
            for (Form child : f.forms) bound(child, out);
        } else if (f.kind == '{') {
            for (int i = 0; i < f.forms.size(); i++) {
                Form child = f.forms.get(i);
                if (child.text.equals(":or")) i++;
                else if (child.kind != 0 || child.symbol()) bound(child, out);
            }
        }
    }

    private void vars(String namespace, @Nullable String only, String qualifier, int tier) {
        for (Var v : library.in(namespace).values()) {
            if (only != null && !v.name.equals(only)) continue;
            offer(define(new Def(v.name, v.kind, v.arguments, false), qualifier, namespace, tier));
        }
        for (ClojureFile other : others) {
            if (!other.namespace.equals(namespace)) continue;
            for (Def def : other.defs.values()) {
                if (!def.hidden && (only == null || def.name.equals(only))) offer(define(def, qualifier, namespace, tier + 10));
            }
        }
    }

    private Candidate define(Def def, String qualifier, String owner, int tier) {
        boolean callable = def.kind == 'f' || def.kind == 'm' || def.kind == 's';
        Candidate c = new Candidate(def.kind == 'm' ? Candidate.Kind.MACRO : def.kind == 's' ? Candidate.Kind.KEYWORD
                : def.kind == 'c' ? Candidate.Kind.CLASS : callable ? Candidate.Kind.FUNCTION : Candidate.Kind.PROPERTY, def.name);
        c.qualifier = qualifier;
        c.tail = def.arguments.isEmpty() ? "" : " " + (def.arguments.length() > 60
                ? def.arguments.substring(0, 59) + "…" : def.arguments);
        c.typeText = owner;
        c.tier = tier;
        String name = qualifier + def.name;
        c.insertText = name;
        if (owner.equals(ClojureLibrary.CORE) && EVERYDAY.contains(def.name)) c.bonus += 40;
        if (called && callable) {
            String shape = qualifier.isEmpty() && owner.equals(ClojureLibrary.CORE) ? SHAPES.get(def.name) : null;
            if (shape != null && atEndOfForm()) c.snippet = shape;
            // A space, because arguments follow; none for a function that takes nothing.
            else if (!def.arguments.isEmpty() && !def.arguments.equals("[]")) c.insertText = name + " ";
        }
        return c;
    }

    /** Whether nothing but closing brackets follows on the line. */
    private boolean atEndOfForm() {
        for (int i = caret; i < source.length() && source.charAt(i) != '\n'; i++) {
            char c = source.charAt(i);
            if (c != ')' && c != ']' && c != '}' && !Character.isWhitespace(c)) return false;
        }
        return true;
    }

    private void qualified(String owner) {
        String namespace = file.aliases.get(owner);
        if (namespace == null && (library.namespaces.containsKey(owner) || isProject(owner))) namespace = owner;
        if (namespace != null) {
            vars(namespace, null, "", T_CORE);
            return;
        }
        TypeInfo type = env.resolve(owner, env.bufferScope(null));
        if (type == null) return;
        for (MemberCollector.Found f : MemberCollector.collect(env, type.qualifiedName, env.bufferScope(null))) {
            if (f.member.isStatic() && f.member.isPublic()) offer(member(f, T_CORE));
        }
    }

    private boolean isProject(String namespace) {
        for (ClojureFile other : others) if (other.namespace.equals(namespace)) return true;
        return false;
    }

    // ── Java ────────────────────────────────────────────────────────────────

    private void methods() {
        String receiver = receiverType();
        List<String> types = receiver != null ? Collections.singletonList(receiver) : new ArrayList<>(file.imports);
        if (receiver == null) types.add("java.lang.String");
        boolean fields = prefix.startsWith(".-");
        for (String type : types) {
            for (MemberCollector.Found f : MemberCollector.collect(env, type, env.bufferScope(null))) {
                if (f.member.isStatic() || !f.member.isPublic() && !f.owner.isInterface()
                        || f.member.kind == TypeInfo.Member.Kind.CONSTRUCTOR || f.member.isMethod() == fields) continue;
                Candidate c = member(f, f.depth >= MemberCollector.OBJECT_DEPTH ? T_NAMESPACE : T_CORE - f.depth);
                if (receiver == null) c.typeText = f.owner.simpleName;
                offer(c);
            }
        }
    }

    /** {@code (.length s)}: the object is the second form, when it is there and says what it is. */
    @Nullable
    private String receiverType() {
        Form object = null;
        for (Form f : form.forms) {
            if (f.start >= caret) {
                object = f;
                break;
            }
        }
        if (object == null) return null;
        if (object.kind == '"') return "java.lang.String";
        if (object.hint != null) return object.hint;
        String head = object.head();
        if (head.endsWith(".")) return head.substring(0, head.length() - 1);
        if (head.equals("str")) return "java.lang.String";
        if (!object.symbol()) return null;
        for (Form f = form; f != null; f = f.parent) {
            Form vector = vectorOf(f);
            if (vector == null) continue;
            List<Form> names = new ArrayList<>();
            bound(vector, names);
            for (Form name : names) if (name.text.equals(object.text) && name.hint != null) return name.hint;
            for (int i = 0; i + 1 < vector.forms.size() && BINDERS.contains(f.head()); i += 2) {
                Form value = vector.forms.get(i + 1);
                if (!vector.forms.get(i).text.equals(object.text)) continue;
                if (value.kind == '"' || value.head().equals("str")) return "java.lang.String";
                if (value.head().endsWith(".")) return value.head().substring(0, value.head().length() - 1);
            }
        }
        return null;
    }

    private Candidate member(MemberCollector.Found f, int tier) {
        TypeInfo.Member m = f.member;
        Candidate c = new Candidate(m.isMethod() ? Candidate.Kind.METHOD : Candidate.Kind.FIELD, m.name);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; m.isMethod() && i < f.paramTypes.size(); i++) {
            sb.append(i == 0 ? " " : ", ").append(Types.display(f.paramTypes.get(i)));
        }
        c.tail = sb.toString();
        c.typeText = Types.display(f.type);
        c.deprecated = m.deprecated;
        c.tier = tier;
        return c;
    }

    private void classes() {
        boolean capital = !prefix.isEmpty() && Character.isUpperCase(prefix.charAt(0));
        if (!capital) return;
        Set<String> seen = new HashSet<>();
        for (String name : file.imports) {
            seen.add(name);
            type(Types.simpleName(name), Types.packageOf(name), T_CLASS + 20);
        }
        for (String name : KnownClasses.all()) {
            if (name.startsWith("java.lang.") && name.indexOf('.', 10) < 0 && seen.add(name)) {
                type(Types.simpleName(name), "java.lang", T_CLASS);
            }
        }
        // Not imported: written in full, which Clojure always understands.
        for (JarIndex jar : env.jars) {
            for (JarIndex.Entry e : jar.entries()) {
                if (e.nested || !matcher.mayMatch(e.letters) || matcher.match(e.simpleName) == null) continue;
                if (!KnownClasses.isCommon(e.qualifiedName) || !seen.add(e.qualifiedName)) continue;
                far(e.simpleName, e.packageName);
            }
        }
        if (!env.platformIndexed) {
            for (String name : KnownClasses.all()) {
                if (seen.add(name)) far(Types.simpleName(name), Types.packageOf(name));
            }
        }
    }

    private void far(String name, String packageName) {
        Candidate c = new Candidate(Candidate.Kind.CLASS, name);
        c.typeText = packageName;
        c.insertText = packageName + "." + name + (called ? "." : "");
        c.tier = T_CLASS_FAR;
        offer(c);
    }

    private void type(String name, String packageName, int tier) {
        Candidate c = new Candidate(Candidate.Kind.CLASS, name);
        c.typeText = packageName;
        c.tier = tier;
        offer(c);
        if (called) {
            Candidate made = new Candidate(Candidate.Kind.CONSTRUCTOR, name + ".");
            made.typeText = "new " + name;
            made.tier = tier + 10;
            offer(made);
        }
        Candidate statics = new Candidate(Candidate.Kind.CLASS, name + "/");
        statics.typeText = "static members";
        statics.reopen = true;
        statics.tier = tier - 10;
        offer(statics);
    }

    // ── ns ──────────────────────────────────────────────────────────────────

    private void namespaces() {
        Set<String> names = new HashSet<>();
        for (ClojureFile other : others) {
            if (names.add(other.namespace)) namespace(other.namespace, "this project", T_OWN);
        }
        for (String name : library.namespaces.keySet()) {
            if (!name.equals(ClojureLibrary.CORE) && names.add(name)) namespace(name, "Clojure", T_CORE);
        }
    }

    private static final Map<String, String> USUAL_ALIASES = new HashMap<>();

    static {
        String[][] all = {{"clojure.string", "str"}, {"clojure.set", "set"}, {"clojure.java.io", "io"},
                {"clojure.edn", "edn"}, {"clojure.walk", "walk"}, {"clojure.pprint", "pp"}, {"clojure.zip", "zip"},
                {"clojure.math", "math"}, {"clojure.data", "data"}, {"clojure.java.shell", "shell"}, {"clojure.core.reducers", "r"}};
        for (String[] a : all) USUAL_ALIASES.put(a[0], a[1]);
    }

    private void namespace(String name, String about, int tier) {
        Candidate c = new Candidate(Candidate.Kind.NAMESPACE, name);
        c.typeText = about;
        c.tier = tier;
        String alias = USUAL_ALIASES.containsKey(name) ? USUAL_ALIASES.get(name) : name.substring(name.lastIndexOf('.') + 1);
        boolean alone = form.kind == '[' && form.forms.size() <= 1 && atEndOfForm();
        if (alone) c.snippet = name + " :as ${1:" + alias + "}$0";
        else if (form.kind == '(') c.snippet = "[" + name + " :as ${1:" + alias + "}]$0";
        offer(c);
    }

    /** After {@code :refer [}: what the namespace has. */
    private void referred() {
        Form entry = form.parent != null && form.parent.kind == '[' ? form.parent : null;
        if (entry == null) {
            for (String word : new String[] {":as", ":refer"}) keyword(word, T_CORE);
            return;
        }
        vars(entry.forms.get(0).text, null, "", T_CORE);
    }

    private void classNames() {
        String head = form.kind != 0 && !form.head().startsWith(":") && !form.forms.isEmpty()
                && form.forms.get(0).start < caret - prefix.length() ? form.forms.get(0).text : null;
        if (head != null) {                                          // (java.util ArrayList …)
            for (JarIndex jar : env.jars) {
                for (JarIndex.Entry e : jar.entries()) if (!e.nested && e.packageName.equals(head)) simple(e.simpleName, head);
            }
            if (!env.platformIndexed) {
                for (String name : KnownClasses.all()) if (Types.packageOf(name).equals(head)) simple(Types.simpleName(name), head);
            }
            return;
        }
        for (String name : KnownClasses.all()) {
            Candidate c = new Candidate(Candidate.Kind.CLASS, Types.simpleName(name));
            c.typeText = Types.packageOf(name);
            c.insertText = name;
            c.tier = T_CLASS;
            offer(c);
        }
        Set<String> packages = new HashSet<>();
        for (JarIndex jar : env.jars) packages.addAll(jar.packages());
        if (packages.isEmpty()) for (String name : KnownClasses.all()) packages.add(Types.packageOf(name));
        for (String name : packages) {
            Candidate c = new Candidate(Candidate.Kind.PACKAGE, name);
            c.tier = T_NAMESPACE;
            offer(c);
        }
    }

    private void simple(String name, String packageName) {
        Candidate c = new Candidate(Candidate.Kind.CLASS, name);
        c.typeText = packageName;
        c.tier = KnownClasses.isCommon(packageName + "." + name) ? T_CLASS : T_CLASS_FAR;
        offer(c);
    }

    private void keywords() {
        for (String word : file.keywords) keyword(word, T_CORE);
        String head = form.head();
        if (head.equals("ns")) for (String word : new String[] {":require", ":import", ":gen-class", ":refer-clojure"}) keyword(word, T_OWN);
        for (String word : new String[] {":as", ":refer", ":keys", ":or", ":else", ":let", ":when", ":while", ":default"}) {
            keyword(word, T_NAMESPACE);
        }
    }

    private void keyword(String word, int tier) {
        Candidate c = new Candidate(Candidate.Kind.PROPERTY, word);
        c.tier = tier;
        offer(c);
    }

    // ── Collecting ──────────────────────────────────────────────────────────

    private void offer(Candidate c) {
        CamelHumpMatcher.Match match = matcher.match(c.name);
        if (match == null) return;
        c.match = match;
        found.putIfAbsent(c.qualifier + c.name + (c.kind == Candidate.Kind.METHOD ? c.tail : "")
                + (c.tier == T_CLASS_FAR ? c.typeText : ""), c);
    }

    private JavaCompletionEngine.Result result() {
        List<Candidate> all = new ArrayList<>(found.values());
        for (Candidate c : all) {
            if (!typed.isEmpty() && c.name.startsWith(typed)) c.bonus += 40;
            c.bonus += UsageStats.boostOf(LanguageCompletions.CLOJURE, c);
        }
        Collections.sort(all, (a, b) -> {
            int byBucket = bucket(b) - bucket(a);
            if (byBucket != 0) return byBucket;
            int byScore = (b.tier + b.bonus) - (a.tier + a.bonus);
            return byScore != 0 ? byScore : a.name.compareToIgnoreCase(b.name);
        });
        if (all.size() > LIMIT) all = new ArrayList<>(all.subList(0, LIMIT));
        int suffix = 0;
        while (caret + suffix < source.length() && ClojureFile.symbolPart(source.charAt(caret + suffix))) suffix++;
        return new JavaCompletionEngine.Result(all, typed, suffix, !all.isEmpty());
    }

    private int bucket(Candidate c) {
        if (typed.isEmpty()) return 2;
        if (c.name.equals(typed) && c.qualifier.isEmpty()) return 3;
        return c.match.fromStart ? 2 : 0;
    }
}
