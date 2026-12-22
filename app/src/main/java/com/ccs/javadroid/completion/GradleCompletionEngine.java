package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.gradle.GradleVersionCatalog;
import com.ccs.javadroid.completion.GradleDsl.Entry;
import com.ccs.javadroid.completion.GradleDsl.Node;
import com.ccs.javadroid.completion.GradleDsl.Value;
import com.ccs.javadroid.completion.GradleScriptScanner.Declared;
import com.ccs.javadroid.completion.GradleScriptScanner.Token;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Completion for Gradle build scripts, in both dialects: script and caret in,
 * ranked suggestions out.
 *
 * <p>A build script has no types to follow, so the question asked at the caret
 * is a different one from Java's. It is "which block am I in": the scanner
 * answers with the chain of blocks ({@link GradleScriptScanner}), the model
 * says what belongs in the innermost one ({@link GradleDsl}), and this class
 * turns that into suggestions written the way the script at hand is written —
 * {@code minSdk 24} or {@code minSdk = 24}, {@code implementation '…'} or
 * {@code implementation("…")}.</p>
 *
 * <p>Like the Java engine it touches neither the editor nor Android, and
 * returns the same {@link JavaCompletionEngine.Result}, so the popup and the
 * code that applies a suggestion are shared.</p>
 */
final class GradleCompletionEngine {

    private static final int LIMIT = 100;

    // Ranking bands, highest first.
    /** A value the property being set is known to take. */
    private static final int T_VALUE = 950;
    /** Belongs to the block the caret is directly in. */
    private static final int T_MEMBER = 900;
    /** A variable of the script, where a value is expected. */
    private static final int T_VALUE_NAME = 800;
    /** Belongs to a block further out; each level out costs {@link #ENCLOSING_STEP}. */
    private static final int T_ENCLOSING = 760;
    private static final int ENCLOSING_STEP = 40;
    private static final int T_GLOBAL = 600;
    private static final int T_KEYWORD = 560;
    private static final int T_VARIABLE = 520;
    private static final int T_TEMPLATE = 400;
    private static final int T_WORD = 100;
    /** The block already has it; a second one would be a mistake. */
    private static final int T_PRESENT = 50;

    private static final String[] GROOVY_STATEMENTS = {
            "def", "if", "else", "for", "while", "return", "try", "catch", "finally", "throw",
            "switch", "case", "default", "break", "continue", "do", "import", "assert"};
    private static final String[] KOTLIN_STATEMENTS = {
            "val", "var", "fun", "if", "else", "for", "while", "when", "return", "try", "catch",
            "finally", "throw", "break", "continue", "do", "import"};
    /** Legal in a script, and seldom what is being typed in one. */
    private static final String[] GROOVY_RARE = {
            "class", "interface", "enum", "extends", "implements", "package", "static", "final",
            "abstract", "private", "public", "protected", "void", "int", "long", "float", "double",
            "boolean", "char", "byte", "short", "String"};
    private static final String[] KOTLIN_RARE = {
            "class", "interface", "enum", "object", "package", "private", "public", "internal",
            "protected", "final", "abstract", "open", "override", "inline", "operator", "String"};
    private static final String[] GROOVY_EXPRESSIONS = {
            "true", "false", "null", "new", "this", "super", "it", "as", "in", "instanceof"};
    private static final String[] KOTLIN_EXPRESSIONS = {
            "true", "false", "null", "this", "super", "it", "as", "is", "in", "by", "lazy"};

    /** After one of these the next word is a name the user is making up. */
    private static final Set<String> NAMING = new HashSet<>(Arrays.asList(
            "def", "val", "var", "fun", "class", "interface", "enum", "object", "task", "package",
            "import"));
    /** Groovy types that open a declaration when they start a statement. */
    private static final Set<String> GROOVY_TYPES = new HashSet<>(Arrays.asList(
            "String", "int", "long", "boolean", "double", "float", "char", "byte", "short", "void",
            "File", "List", "Map", "Set", "Object"));
    /** {@code mainClass.set(…)}: the value belongs to what stands before the dot. */
    private static final Set<String> SETTERS = new HashSet<>(Arrays.asList(
            "set", "add", "addAll", "convention"));
    /** Calls in a dependencies block whose string is not a coordinate. */
    private static final Set<String> NOT_A_COORDINATE = new HashSet<>(Arrays.asList(
            "project", "files", "fileTree", "file", "exclude", "because", "module", "replacedBy",
            "add", "kotlin", "strictly", "require", "prefer", "reject"));
    private static final Set<String> TASK_REFERENCES = new HashSet<>(Arrays.asList(
            "dependsOn", "finalizedBy", "mustRunAfter", "shouldRunAfter"));

    /** How the place a suggestion goes into shapes what is written. */
    private enum Mode {
        /** At the start of a statement: a block gets its braces, a property its value. */
        STATEMENT,
        /** After a dot at the start of a statement: the same, with {@code =}. */
        DOTTED,
        /** Where a value is expected: only the name, or a call. */
        VALUE
    }

    private final boolean kotlin;
    private final boolean settings;
    private final int caret;
    private final GradleScriptScanner.Scan scan;
    private final Node root;
    /** The blocks around the caret, the script itself first; null where a block is unknown. */
    private final List<Node> path = new ArrayList<>();
    private final Map<String, Candidate> found = new LinkedHashMap<>();
    /** What {@code libs} stands for in this script; null when the build has no version catalog. */
    @Nullable private final GradleVersionCatalog catalog;
    /** The quote the script's own strings use. */
    private final char quote;

    /** What is matched against the names: a word, or everything typed into a string. */
    private String typed = "";
    private CamelHumpMatcher matcher = new CamelHumpMatcher("");
    /** Inside quotes any part of an entry may be typed, not only its beginning. */
    private boolean anywhere;
    /** Where the replaced text starts when that is not the start of a word. */
    private int replaceFrom = -1;
    @Nullable private Boolean assigns;

    private GradleCompletionEngine(CharSequence source, int caret, boolean kotlin, boolean settings,
                                   @Nullable GradleVersionCatalog catalog) {
        // The catalog is made by the settings script, so it does not exist inside it.
        this.catalog = settings ? null : catalog;
        this.kotlin = kotlin;
        this.settings = settings;
        this.scan = GradleScriptScanner.scan(source, caret, kotlin);
        this.caret = Math.max(0, Math.min(caret, source.length()));
        this.root = GradleDsl.root(settings);
        this.quote = kotlin || scan.doubleQuoted > scan.singleQuoted ? '"' : '\'';
    }

    /**
     * Completes at {@code caret}.
     *
     * @param kotlinDsl      the script is a {@code *.gradle.kts}
     * @param settingsScript the script is {@code settings.gradle} or {@code settings.gradle.kts}
     */
    @NonNull
    static JavaCompletionEngine.Result complete(@NonNull CharSequence source, int caret,
                                                boolean kotlinDsl, boolean settingsScript) {
        return complete(source, caret, kotlinDsl, settingsScript, null);
    }

    /** The same, for a script of a build that has a version catalog. */
    @NonNull
    static JavaCompletionEngine.Result complete(@NonNull CharSequence source, int caret,
                                                boolean kotlinDsl, boolean settingsScript,
                                                @Nullable GradleVersionCatalog catalog) {
        return new GradleCompletionEngine(source, caret, kotlinDsl, settingsScript, catalog).run();
    }

    private JavaCompletionEngine.Result run() {
        switch (scan.place) {
            case COMMENT:
            case NUMBER:
                return none();
            case STRING:
                resolvePath();
                return inString();
            default:
                resolvePath();
                return inCode();
        }
    }

    private JavaCompletionEngine.Result none() {
        return new JavaCompletionEngine.Result(Collections.<Candidate>emptyList(), scan.prefix,
                scan.suffixLength, false);
    }

    private JavaCompletionEngine.Result result(boolean focused) {
        List<Candidate> items = rank();
        return new JavaCompletionEngine.Result(items, typed, scan.suffixLength,
                focused && !items.isEmpty());
    }

    // ── Where the caret is ──────────────────────────────────────────────────

    private void resolvePath() {
        path.add(root);
        Node current = root;
        for (String segment : scan.chain) {
            current = step(current, segment);
            path.add(current);
        }
    }

    /** The block a name opens inside {@code current}; null when nothing is known about it. */
    @Nullable
    private Node step(@Nullable Node current, String segment) {
        if (segment.equals(GradleScriptScanner.ANONYMOUS)) return null;
        if (current != null) {
            if (segment.equals(GradleScriptScanner.ANY)) {
                return current.wildcard != null ? current.wildcard : current;
            }
            Entry e = current.find(segment, kotlin);
            if (e != null) return e.child;
            if (current.wildcard != null) return current.wildcard;
        }
        // A closure sees what the blocks around it see, so the name may belong further out.
        for (int i = path.size() - 1; i >= 0; i--) {
            Node outer = path.get(i);
            if (outer == null || outer == current) continue;
            Entry e = outer.find(segment, kotlin);
            if (e != null && e.child != null) return e.child;
        }
        return null;
    }

    @Nullable
    private Node innermost() {
        return path.get(path.size() - 1);
    }

    private JavaCompletionEngine.Result inCode() {
        typed = scan.prefix;
        matcher = new CamelHumpMatcher(typed);
        List<Token> statement = scan.statement;
        if (scan.backtick) {
            // A quoted name is only ever a plugin accessor, at the start of a statement.
            if (!statement.isEmpty()) return none();
            replaceFrom = scan.prefixStart;
            return statementStart();
        }
        if (statement.isEmpty()) return statementStart();
        Token last = statement.get(statement.size() - 1);
        if (last.is(".")) return afterDot(statement);
        if (last.type == GradleScriptScanner.IDENT && NAMING.contains(last.text)) return none();
        if (!kotlin && statement.size() == 1 && GROOVY_TYPES.contains(last.text)) return none();
        return value(statement);
    }

    // ── At the start of a statement ─────────────────────────────────────────

    private JavaCompletionEngine.Result statementStart() {
        Node inner = innermost();
        boolean free = scan.after == '\n' || scan.after == '}';
        if (typed.isEmpty()) {
            // With nothing typed the list opens only where it is short and certain:
            // on an empty line directly inside a block whose contents are known.
            if (scan.backtick || !free || inner == null || path.size() == 1 || inner.naming
                    || inner.entries.isEmpty()) {
                return none();
            }
            members(inner, T_MEMBER, Mode.STATEMENT, true);
            return result(false);
        }

        if (inner != null) members(inner, T_MEMBER, Mode.STATEMENT, true);
        if (scan.backtick || (inner != null && inner.strict)) return result(true);

        Set<Node> done = new HashSet<>();
        done.add(inner);
        int tier = T_ENCLOSING;
        for (int i = path.size() - 2; i >= 0; i--) {
            Node outer = path.get(i);
            if (outer != null && done.add(outer)) members(outer, tier, Mode.STATEMENT, false);
            tier = Math.max(tier - ENCLOSING_STEP, T_GLOBAL + 20);
        }
        members(GradleDsl.general(), T_GLOBAL, Mode.STATEMENT, false);
        keywords(kotlin ? KOTLIN_STATEMENTS : GROOVY_STATEMENTS, T_KEYWORD);
        keywords(kotlin ? KOTLIN_EXPRESSIONS : GROOVY_EXPRESSIONS, T_KEYWORD - 20);
        // A class is declared at the top of a script or in plain code, never inside
        // a configuration block, where "implements" would only get in the way.
        if (inner == null || path.size() == 1 || inner.entries.isEmpty()) {
            keywords(kotlin ? KOTLIN_RARE : GROOVY_RARE, T_KEYWORD - 40);
        }
        names(T_VARIABLE, true);
        if (free && inner != null) templates(inner);
        words();

        List<Candidate> items = rank();
        // Where the user makes names up, Enter must stay a new line unless the
        // first suggestion is something the block itself offers.
        boolean invents = inner != null && (inner.naming || (inner.wildcard != null && !kotlin));
        boolean focused = !items.isEmpty() && !(invents && items.get(0).tier != T_MEMBER);
        return new JavaCompletionEngine.Result(items, typed, scan.suffixLength, focused);
    }

    private void members(Node node, int tier, Mode mode, boolean sinkPresent) {
        int index = 0;
        for (Entry e : node.entries) {
            index++;
            if (!e.in(kotlin)) continue;
            if (scan.backtick && !needsQuoting(e.name)) continue;
            // What a block has outgrown is worth showing in that block only.
            if (e.legacy && tier != T_MEMBER) continue;
            Candidate c = candidate(e, mode);
            c.tier = tier;
            c.depth = index;
            if (e.common) c.bonus += 20;
            if (e.legacy) {
                c.deprecated = true;
                c.bonus -= 200;
            }
            if (sinkPresent && !e.repeatable && scan.present.contains(e.name)) c.tier = T_PRESENT;
            offer(c);
        }
    }

    /** One entry of the model, written for this dialect, this script and this place. */
    private Candidate candidate(Entry e, Mode mode) {
        Candidate c = new Candidate(kindOf(e), e.name);
        c.typeText = e.doc.isEmpty() ? e.value.label : e.doc;
        String name = e.name;
        if (kotlin && needsQuoting(name) && !isDottedName(name)) name = '`' + name + (scan.backtickClosed ? "" : "`");
        if (kotlin && e.via != null && mode == Mode.STATEMENT) {
            // tasks.test { } is how Kotlin spells what Groovy calls test { }.
            name = e.via + "." + name;
            c.tail = " → " + name;
        }
        boolean value = mode == Mode.VALUE;
        boolean free = scan.after == '\n' || scan.after == '}'
                || (value && (scan.after == ')' || scan.after == ',' || scan.after == ']'));
        String custom = kotlin ? e.kotlinSnippet : e.groovySnippet;
        c.insertText = name;

        switch (e.form) {
            case BLOCK:
                if (c.tail.isEmpty()) c.tail = " { }";
                if (value) break;
                if (scan.after == '{') {
                    // The braces are there already: step up to them.
                    c.insertText = name + " ";
                    c.reopen = true;
                } else if (free) {
                    c.snippet = custom != null ? quoted(custom)
                            : Templates.escape(name) + " {\n    $0\n}";
                }
                break;
            case PROPERTY:
                if (value || !free) break;
                if (custom != null) {
                    c.snippet = quoted(custom);
                    break;
                }
                String separator = kotlin || e.assign || mode == Mode.DOTTED || assigns()
                        ? " = " : " ";
                if (e.value == Value.STRING) {
                    c.snippet = Templates.escape(name) + separator + quote + "$0" + quote;
                } else if (e.value == Value.FILE) {
                    c.snippet = Templates.escape(name) + separator + "file(" + quote + "$0" + quote + ")";
                } else if (e.value == Value.URL) {
                    c.snippet = kotlin ? name + " = uri(\"$0\")" : name + separator + quote + "$0" + quote;
                } else {
                    c.insertText = name + separator;
                    c.reopen = hasChoices(e.value);
                }
                break;
            case OBJECT:
                if (free) {
                    c.insertText = name + ".";
                    c.reopen = true;
                }
                break;
            case CALL:
                c.tail = e.noArguments ? "()" : "(…)";
                if (custom != null && free) {
                    c.snippet = quoted(custom);
                } else {
                    c.call = true;
                    c.hasParameters = !e.noArguments;
                }
                break;
            case TEXT:
                boolean parentheses = kotlin || value;
                c.tail = parentheses ? "(" + quote + "…" + quote + ")" : " " + quote + "…" + quote;
                if (!free) break;
                if (custom != null && !value) {
                    c.snippet = quoted(custom);
                } else {
                    c.snippet = Templates.escape(name) + (parentheses ? "(" : " ") + quote + "$0" + quote
                            + (parentheses ? ")" : "");
                }
                break;
            case COMMAND:
                c.tail = kotlin || value ? "(…)" : " …";
                if (custom != null && free && !value) {
                    c.snippet = quoted(custom);
                } else if (kotlin || value) {
                    c.call = true;
                    c.hasParameters = true;
                } else if (free) {
                    c.insertText = name + " ";
                }
                break;
            default:
                break;
        }
        return c;
    }

    private static Candidate.Kind kindOf(Entry e) {
        if (e.kind != null) return e.kind;
        switch (e.form) {
            case BLOCK: return Candidate.Kind.BLOCK;
            case CALL:
            case TEXT:
            case COMMAND: return Candidate.Kind.METHOD;
            default: return Candidate.Kind.PROPERTY;
        }
    }

    /** Whether there is a short, known list to choose the value from. */
    private static boolean hasChoices(Value value) {
        return value == Value.BOOLEAN || value == Value.JAVA_VERSION_NAME
                || value == Value.LANGUAGE_VERSION || value == Value.SIGNING_CONFIG
                || value.type != null;
    }

    /** {@code rootProject.name}: a path of plain names, written as it is in Kotlin too. */
    private static boolean isDottedName(String name) {
        if (name.isEmpty() || name.startsWith(".") || name.endsWith(".") || name.contains("..")) return false;
        for (String part : name.split("\\.")) {
            if (needsQuoting(part)) return false;
        }
        return true;
    }

    private static boolean needsQuoting(String name) {
        for (int i = 0; i < name.length(); i++) {
            if (!GradleScriptScanner.isWordPart(name.charAt(i))) return true;
        }
        return false;
    }

    /**
     * A snippet from the model, in the quotes this script uses.
     *
     * <p>The model writes Groovy with single quotes. A script that uses double
     * quotes throughout gets those, unless the body needs both kinds.</p>
     */
    private String quoted(String body) {
        if (kotlin || quote == '\'' || body.indexOf('"') >= 0) return body;
        return body.replace('\'', '"');
    }

    /**
     * Whether this Groovy script assigns its properties with {@code =}.
     *
     * <p>Groovy takes {@code minSdk 24} and {@code minSdk = 24} alike, and
     * scripts settle on one of them. The block the caret is in decides if it
     * has an opinion, the script as a whole otherwise, and with no evidence
     * at all it is the space form that Groovy scripts were written in for
     * years.</p>
     */
    private boolean assigns() {
        if (assigns != null) return assigns;
        int all = 0;
        int here = 0;
        for (GradleScriptScanner.Statement s : scan.statements) {
            if (!GradleDsl.isProperty(s.head)) continue;
            int vote = s.form == GradleScriptScanner.Form.ASSIGN ? 1
                    : s.form == GradleScriptScanner.Form.SPACE ? -1 : 0;
            all += vote;
            if (s.frame == scan.frame) here += vote;
        }
        assigns = here != 0 ? here > 0 : all > 0;
        return assigns;
    }

    private void keywords(String[] words, int tier) {
        for (String word : words) {
            Candidate c = new Candidate(Candidate.Kind.KEYWORD, word);
            c.tier = tier;
            switch (word) {
                case "if": case "for": case "while": case "switch": case "when": case "catch":
                    c.insertText = word + " ()";
                    c.caretBack = 1;
                    break;
                case "true": case "false": case "null": case "this": case "super": case "it":
                case "break": case "continue":
                    break;
                case "lazy":
                    c.snippet = "lazy { $0 }";
                    break;
                default:
                    c.insertText = word + " ";
                    break;
            }
            offer(c);
        }
    }

    /** Variables, functions and tasks the script declares above the caret. */
    private void names(int tier, boolean withTasksAndFunctions) {
        for (Declared d : scan.declared) {
            Candidate c;
            switch (d.kind) {
                case TASK:
                    // In Groovy a task is a property of the project; Kotlin has no such name.
                    if (kotlin || !withTasksAndFunctions || needsQuoting(d.name)) continue;
                    c = new Candidate(Candidate.Kind.PROPERTY, d.name);
                    c.typeText = "task";
                    c.tier = tier - 20;
                    break;
                case FUNCTION:
                    if (!withTasksAndFunctions) continue;
                    c = new Candidate(Candidate.Kind.FUNCTION, d.name);
                    c.tail = "(…)";
                    c.call = true;
                    c.hasParameters = true;
                    c.tier = tier;
                    break;
                case EXTRA:
                    // extra["name"] is not a name Kotlin code can use bare.
                    if (kotlin || d.offset >= caret) continue;
                    c = new Candidate(Candidate.Kind.FIELD, d.name);
                    c.typeText = d.value.isEmpty() ? "ext" : d.value;
                    c.tier = tier;
                    break;
                default:
                    if (d.offset >= caret) continue;
                    c = new Candidate(Candidate.Kind.LOCAL, d.name);
                    c.typeText = d.value;
                    c.tier = tier;
                    break;
            }
            offer(c);
        }
    }

    private void templates(Node inner) {
        for (GradleTemplates.Template t : GradleTemplates.ALL) {
            if (!t.place.equals(inner.label)) continue;
            // An abbreviation is typed from its first letter.
            if (!t.abbreviation.startsWith(typed)) continue;
            Candidate c = new Candidate(Candidate.Kind.TEMPLATE, t.abbreviation);
            c.typeText = t.description;
            c.snippet = kotlin ? t.kotlin : quoted(t.groovy);
            c.tier = T_TEMPLATE;
            offer(c);
        }
    }

    /** Words of the script above the caret that nothing else accounts for, as a last resort. */
    private void words() {
        if (typed.length() < 2) return;
        Set<String> seen = new HashSet<>();
        int added = 0;
        for (int i = 0; i < scan.caretToken && i < scan.tokens.size(); i++) {
            Token t = scan.tokens.get(i);
            if (t.type != GradleScriptScanner.IDENT || needsQuoting(t.text)) continue;
            if (t.text.length() <= typed.length() || !seen.add(t.text)) continue;
            if (!t.text.regionMatches(true, 0, typed, 0, typed.length())) continue;
            // A spelling of the other dialect is in the script by mistake; do not spread it.
            if (found.containsKey(t.text) || GradleDsl.foreignTo(t.text, kotlin)) continue;
            Candidate c = new Candidate(Candidate.Kind.WORD, t.text);
            c.tier = T_WORD;
            if (offer(c) && ++added >= 20) return;
        }
    }

    // ── After a dot ─────────────────────────────────────────────────────────

    private JavaCompletionEngine.Result afterDot(List<Token> statement) {
        List<String> qualifier = new ArrayList<>();
        int first = statement.size() - 1;
        int at = statement.size() - 2;
        while (at >= 0 && statement.get(at).type == GradleScriptScanner.IDENT) {
            qualifier.add(0, statement.get(at).text);
            first = at;
            if (at >= 1 && statement.get(at - 1).is(".")) at -= 2;
            else break;
        }
        // name().member: what the call returns is not something the model knows.
        boolean partial = first >= 1 && statement.get(first - 1).is(".");
        if (catalog != null && !partial && !qualifier.isEmpty() && qualifier.get(0).equals("libs")) {
            Value wanted = Value.NONE;
            if (first >= 1 && statement.get(0).type == GradleScriptScanner.IDENT) {
                Entry assigned = lookup(Collections.<String>emptyList(), statement.get(0).text);
                if (assigned != null) wanted = assigned.value;
            }
            catalogEntries(qualifier.subList(1, qualifier.size()), wanted);
            return result(true);
        }
        Node node = qualifier.isEmpty() || partial ? null : resolve(qualifier);
        if (node == null) {
            words();
            return result(true);
        }
        boolean leads = first == 0 && scan.callees.isEmpty();
        Mode mode = leads ? Mode.DOTTED : Mode.VALUE;
        members(node, T_MEMBER, mode, false);
        String container = qualifier.get(qualifier.size() - 1);
        if (node.naming) {
            for (Declared d : scan.declared) {
                if (d.kind != Declared.Kind.EXTRA || d.offset >= caret || needsQuoting(d.name)) continue;
                Candidate c = new Candidate(Candidate.Kind.FIELD, d.name);
                c.typeText = d.value;
                c.tier = T_MEMBER;
                offer(c);
            }
        } else if (node.wildcard != null && !kotlin) {
            // signingConfigs.release: an element the script itself defines.
            for (String element : elements(container)) element(element, "");
            if (container.equals("tasks")) {
                for (Declared d : scan.declared) {
                    if (d.kind == Declared.Kind.TASK) element(d.name, "task");
                }
            }
        }
        return result(true);
    }

    private void element(String name, String typeText) {
        if (needsQuoting(name)) return;
        Candidate c = new Candidate(Candidate.Kind.PROPERTY, name);
        c.typeText = typeText;
        c.tier = T_MEMBER - 10;
        offer(c);
    }

    /** Names the script gives to the elements of a container: its build types, its source sets. */
    private Set<String> elements(String container) {
        Set<String> out = new LinkedHashSet<>();
        for (List<String> chain : scan.blocks) {
            for (int i = 0; i + 1 < chain.size(); i++) {
                if (!chain.get(i).equals(container)) continue;
                String name = chain.get(i + 1);
                if (!name.equals(GradleScriptScanner.ANY) && !name.equals(GradleScriptScanner.ANONYMOUS)) {
                    out.add(name);
                }
            }
        }
        return out;
    }

    /** What a dotted name leads to: a class, an object of the script, or a block. */
    @Nullable
    private Node resolve(List<String> qualifier) {
        String first = qualifier.get(0);
        Node current = GradleDsl.type(first);
        if (current == null) current = GradleDsl.object(first, settings);
        if (current == null) {
            for (int i = path.size() - 1; i >= 0 && current == null; i--) {
                Node outer = path.get(i);
                Entry e = outer == null ? null : outer.find(first, kotlin);
                if (e != null) current = e.child;
            }
        }
        for (int i = 1; i < qualifier.size() && current != null; i++) {
            Entry e = current.find(qualifier.get(i), kotlin);
            current = e != null ? e.child : current.wildcard;
        }
        return current;
    }

    // ── Where a value goes ──────────────────────────────────────────────────

    private JavaCompletionEngine.Result value(List<Token> statement) {
        boolean inParentheses = !scan.callees.isEmpty();
        List<String> lead = new ArrayList<>();
        for (int i = 0; i < statement.size(); i += 2) {
            if (statement.get(i).type != GradleScriptScanner.IDENT) break;
            lead.add(statement.get(i).text);
            if (i + 1 >= statement.size() || !statement.get(i + 1).is(".")) break;
        }
        String head = lead.isEmpty() ? "" : lead.get(0);
        Token last = statement.get(statement.size() - 1);
        Node inner = innermost();

        // plugins { id 'x' … }: what follows the id is its version, or "apply false".
        if (inner != null && inner.label.equals("plugins") && !inParentheses
                && (head.equals("id") || head.equals("kotlin") || head.equals("alias"))
                && (last.type == GradleScriptScanner.STRING || last.is(")"))) {
            for (String word : new String[] {"version", "apply"}) {
                Entry e = inner.find(word, kotlin);
                if (e == null) continue;
                Candidate c = candidate(e, Mode.STATEMENT);
                c.tier = T_VALUE;
                offer(c);
            }
            return result(!typed.isEmpty());
        }
        // apply plugin: '…' and its Kotlin spelling apply(plugin = "…").
        boolean applyArguments = kotlin
                ? inParentheses && scan.callees.get(scan.callees.size() - 1).equals("apply")
                        && (last.is("(") || last.is(","))
                : !inParentheses && statement.size() == 1 && head.equals("apply");
        if (applyArguments) {
            namedArgument("plugin", "A plugin by its id", 0);
            namedArgument("from", "Another script", 1);
            return result(!typed.isEmpty());
        }

        String key = lead.isEmpty() ? null : lead.get(lead.size() - 1);
        List<String> owner = lead.isEmpty() ? lead : lead.subList(0, lead.size() - 1);
        if (inParentheses) {
            String callee = null;
            for (int i = scan.callees.size() - 1; i >= 0 && callee == null; i--) {
                String name = scan.callees.get(i);
                if (!name.isEmpty() && !name.equals("[")) callee = name;
            }
            if (callee != null && SETTERS.contains(callee) && lead.size() >= 2
                    && callee.equals(lead.get(lead.size() - 1))) {
                key = lead.get(lead.size() - 2);
                owner = lead.subList(0, lead.size() - 2);
            } else {
                key = callee;
                owner = Collections.emptyList();
            }
        }
        // Only right after the name, "=", "(" or a comma is the next word the value
        // itself; after an operator it is part of some expression.
        boolean direct = last.type == GradleScriptScanner.IDENT || last.is("=") || last.is("(")
                || last.is(",") || last.is(":");
        if (direct && key != null) {
            Entry entry = lookup(owner, key);
            Value wanted = entry != null ? entry.value : GradleDsl.valueOf(key);
            catalogValues(key, wanted);
            expected(wanted, statement, inParentheses);
        }
        // With nothing typed only the values that are certain: a list of everything
        // that could be an expression would open after every space.
        if (typed.isEmpty()) return result(false);
        if (inParentheses && scan.startsLine && found.isEmpty()) {
            // A parenthesis left open on a line above, as half-typed scripts have
            // them: a line that starts here is far more likely a new statement
            // than one more argument.
            Node node = innermost();
            if (node != null && matchesMember(node)) {
                return statementStart();
            }
        }

        names(T_VALUE_NAME, true);
        int tier = T_GLOBAL + 60;
        for (int i = path.size() - 1; i >= 0; i--) {
            Node node = path.get(i);
            if (node != null) callables(node, tier);
            tier = Math.max(tier - 10, T_GLOBAL + 10);
        }
        members(GradleDsl.general(), T_GLOBAL, Mode.VALUE, false);
        keywords(kotlin ? KOTLIN_EXPRESSIONS : GROOVY_EXPRESSIONS, T_KEYWORD);
        words();
        return result(true);
    }

    // ── The version catalog ─────────────────────────────────────────────────

    /** What follows {@code libs.}, the kind of entry that belongs in this place first. */
    private void catalogEntries(List<String> qualifier, Value wanted) {
        StringBuilder path = new StringBuilder();
        for (String part : qualifier) path.append(part).append('.');
        String prefix = path.toString();
        Node inner = innermost();
        String block = inner == null ? "" : inner.label;
        int order = 0;
        for (GradleVersionCatalog.Item item : catalog.items) {
            if (!item.accessor.startsWith(prefix)) continue;
            boolean fits;
            switch (item.kind) {
                case PLUGIN: fits = block.equals("plugins"); break;
                case VERSION: fits = !block.equals("plugins") && !block.equals("dependencies"); break;
                default: fits = block.equals("dependencies"); break;
            }
            Candidate c = catalogEntry(item, item.accessor.substring(prefix.length()), wanted);
            c.tier = fits ? T_VALUE : T_VALUE_NAME;
            c.depth = order++;
            offerAnywhere(c);
        }
    }

    /**
     * Catalog entries written in full where one is expected: a library in
     * {@code implementation(…)}, a plugin in {@code alias(…)}, a version where
     * a number or a string goes. Any part of the name finds them, so
     * {@code implementation(retro} is enough for {@code libs.squareup.retrofit}.
     */
    private void catalogValues(String key, Value wanted) {
        if (catalog == null) return;
        Node inner = innermost();
        String block = inner == null ? "" : inner.label;
        boolean plugins = key.equals("alias") && block.equals("plugins");
        boolean libraries = wanted == Value.DEPENDENCY || block.equals("dependencies")
                && (key.equals("platform") || key.equals("enforcedPlatform"));
        // A version is one value among many that would do, so it waits for a letter.
        boolean versions = (wanted == Value.NUMBER || wanted == Value.STRING) && !typed.isEmpty();
        int order = 0;
        for (GradleVersionCatalog.Item item : catalog.items) {
            order++;
            boolean fits;
            switch (item.kind) {
                case PLUGIN: fits = plugins; break;
                case VERSION: fits = versions; break;
                default: fits = libraries; break;
            }
            if (!fits) continue;
            Candidate c = catalogEntry(item, "libs." + item.accessor, wanted);
            c.tier = T_VALUE;
            c.bonus += 10;
            c.depth = order;
            offerAnywhere(c);
        }
    }

    private Candidate catalogEntry(GradleVersionCatalog.Item item, String name, Value wanted) {
        Candidate c = new Candidate(Candidate.Kind.PROPERTY, name);
        c.typeText = item.description;
        if (item.kind == GradleVersionCatalog.Kind.VERSION) {
            // An accessor holds a provider; the value has to be taken out of it.
            c.tail = ".get()";
            if (wanted == Value.NUMBER) c.tail += kotlin ? ".toInt()" : ".toInteger()";
            c.insertText = name + c.tail;
        }
        return c;
    }

    /** Offers a dotted name that any part of may have been typed. */
    private void offerAnywhere(Candidate c) {
        boolean before = anywhere;
        anywhere = true;
        try {
            offer(c);
        } finally {
            anywhere = before;
        }
    }

    private boolean matchesMember(Node node) {
        for (Entry e : node.entries) {
            if (e.in(kotlin) && matcher.match(e.name) != null) return true;
        }
        return false;
    }

    /** The calls and objects of a block: the part of it that can stand where a value goes. */
    private void callables(Node node, int tier) {
        int index = 0;
        for (Entry e : node.entries) {
            index++;
            if (!e.in(kotlin)) continue;
            if (e.form != GradleDsl.Form.CALL && e.form != GradleDsl.Form.OBJECT) continue;
            Candidate c = candidate(e, Mode.VALUE);
            c.tier = tier;
            c.depth = index;
            offer(c);
        }
    }

    @Nullable
    private Entry lookup(List<String> owner, String key) {
        if (!owner.isEmpty()) {
            Node node = resolve(owner);
            Entry e = node == null ? null : node.find(key, kotlin);
            if (e != null) return e;
        }
        for (int i = path.size() - 1; i >= 0; i--) {
            Node node = path.get(i);
            Entry e = node == null ? null : node.find(key, kotlin);
            if (e != null) return e;
        }
        return null;
    }

    private void namedArgument(String name, String description, int order) {
        Candidate c = new Candidate(Candidate.Kind.PROPERTY, name);
        c.depth = order;
        c.tail = kotlin ? " = " + quote + "…" + quote : ": " + quote + "…" + quote;
        c.typeText = description;
        c.snippet = name + (kotlin ? " = " : ": ") + quote + "$0" + quote;
        c.tier = T_VALUE;
        offer(c);
    }

    private void literal(String text, int order) {
        Candidate c = new Candidate(Candidate.Kind.KEYWORD, text);
        c.tier = T_VALUE;
        c.depth = order;
        offer(c);
    }

    /** The values a property of that kind is known to take. */
    private void expected(Value value, List<Token> statement, boolean inParentheses) {
        switch (value) {
            case BOOLEAN:
                literal("true", 0);
                literal("false", 1);
                return;
            case JAVA_VERSION_NAME:
                for (int i = 0; i < GradleCatalog.JAVA_VERSION_NAMES.length; i++) {
                    Candidate c = new Candidate(Candidate.Kind.ENUM_CONSTANT,
                            quote + GradleCatalog.JAVA_VERSION_NAMES[i] + quote);
                    c.tier = T_VALUE;
                    c.depth = i;
                    offer(c);
                }
                return;
            case LANGUAGE_VERSION: {
                Candidate c = new Candidate(Candidate.Kind.METHOD, "JavaLanguageVersion.of");
                c.tail = "(…)";
                c.typeText = "A Java version by its number";
                c.snippet = "JavaLanguageVersion.of($0)";
                c.tier = T_VALUE;
                offer(c);
                return;
            }
            case SIGNING_CONFIG: {
                Set<String> names = elements("signingConfigs");
                names.add("debug");
                int order = 0;
                for (String name : names) {
                    if (needsQuoting(name)) continue;
                    Candidate c = new Candidate(Candidate.Kind.PROPERTY, kotlin
                            ? "signingConfigs.getByName(\"" + name + "\")" : "signingConfigs." + name);
                    c.typeText = "SigningConfig";
                    c.tier = T_VALUE;
                    c.depth = order++;
                    offer(c);
                }
                return;
            }
            case DEPENDENCY: {
                Entry block = GradleDsl.root(false).find("dependencies", kotlin);
                if (block != null && block.child != null) {
                    int order = 0;
                    for (Entry e : block.child.entries) {
                        order++;
                        if (e.form != GradleDsl.Form.CALL || !e.in(kotlin) || e.name.equals("add")) continue;
                        Candidate c = candidate(e, Mode.VALUE);
                        c.tier = T_VALUE;
                        c.depth = order;
                        offer(c);
                    }
                }
                Token last = statement.get(statement.size() - 1);
                if (!kotlin && !inParentheses && (statement.size() == 1 || last.is(","))) {
                    // The map notation: group: '…', name: '…', version: '…'.
                    namedArgument("group", "Map notation", 100);
                    namedArgument("name", "Map notation", 101);
                    namedArgument("version", "Map notation", 102);
                }
                return;
            }
            case TASK: {
                int order = 0;
                for (String name : taskNames()) {
                    Candidate c = new Candidate(Candidate.Kind.PROPERTY, name);
                    c.typeText = "task";
                    c.insertText = quote + name + quote;
                    c.tier = T_VALUE;
                    c.depth = order++;
                    offer(c);
                }
                return;
            }
            case URL:
            case FILE: {
                Entry e = GradleDsl.general().find(value == Value.URL ? "uri" : "file", kotlin);
                if (e == null) return;
                Candidate c = candidate(e, Mode.VALUE);
                c.tier = T_VALUE;
                offer(c);
                return;
            }
            default:
                break;
        }
        Node type = value.type == null ? null : GradleDsl.type(value.type);
        if (type == null) return;
        int order = 0;
        for (Entry e : type.entries) {
            order++;
            if (e.kind != Candidate.Kind.ENUM_CONSTANT) continue;
            Candidate c = new Candidate(Candidate.Kind.ENUM_CONSTANT, value.type + "." + e.name);
            c.tier = T_VALUE;
            c.depth = order;
            if (e.common) c.bonus += 20;
            offer(c);
        }
    }

    /** Tasks the script declares, then the ones the Java plugins always add. */
    private Set<String> taskNames() {
        Set<String> names = new LinkedHashSet<>();
        for (Declared d : scan.declared) {
            if (d.kind == Declared.Kind.TASK) names.add(d.name);
        }
        names.addAll(Arrays.asList(GradleCatalog.STANDARD_TASKS));
        // A task does not depend on itself.
        if (scan.chain.size() >= 2 && scan.chain.get(scan.chain.size() - 2).equals("tasks")) {
            names.remove(scan.chain.get(scan.chain.size() - 1));
        }
        return names;
    }

    // ── Inside quotes ───────────────────────────────────────────────────────

    private JavaCompletionEngine.Result inString() {
        String content = scan.stringTyped;
        if (scan.stringQuote == '"') {
            // "$name" or "${name}": a variable of the script.
            int word = content.length();
            while (word > 0 && GradleScriptScanner.isWordPart(content.charAt(word - 1))) word--;
            boolean braced = word >= 2 && content.charAt(word - 1) == '{' && content.charAt(word - 2) == '$';
            if (braced || (word >= 1 && content.charAt(word - 1) == '$')) {
                typed = content.substring(word);
                matcher = new CamelHumpMatcher(typed);
                names(T_VALUE_NAME, false);
                if (braced && scan.after != '}') {
                    for (Candidate c : found.values()) c.insertText = c.name + "}";
                }
                return result(true);
            }
        }

        List<Token> statement = scan.statement;
        if (statement.isEmpty()) return none();
        Token previous = statement.get(statement.size() - 1);
        Token beforeThat = statement.size() >= 2 ? statement.get(statement.size() - 2) : null;
        String callee = "";
        for (int i = scan.callees.size() - 1; i >= 0 && callee.isEmpty(); i--) {
            if (!scan.callees.get(i).equals("[")) callee = scan.callees.get(i);
        }
        String head = statement.get(0).type == GradleScriptScanner.IDENT ? statement.get(0).text : "";
        String owner;
        boolean named = false;
        boolean later = false;
        if ((previous.is(":") || previous.is("=")) && beforeThat != null
                && beforeThat.type == GradleScriptScanner.IDENT) {
            owner = beforeThat.text;
            named = true;
        } else if (previous.is("(")) {
            owner = callee;
        } else if (previous.type == GradleScriptScanner.IDENT) {
            owner = previous.text;
        } else if (previous.is(",")) {
            owner = callee.isEmpty() ? head : callee;
            later = true;
        } else {
            return none();
        }

        typed = content;
        anywhere = true;
        replaceFrom = scan.stringStart;
        Node inner = innermost();
        String block = inner == null ? "" : inner.label;

        if ((owner.equals("id") && block.equals("plugins") && !named && !later)
                || (owner.equals("plugin") && named)) {
            pluginIds();
        } else if (owner.equals("kotlin") && !named && !later) {
            if (block.equals("plugins")) strings(GradleCatalog.KOTLIN_PLUGINS);
            else if (block.equals("dependencies")) strings(GradleCatalog.KOTLIN_MODULES);
        } else if (block.equals("dependencies")) {
            if (named) {
                if (owner.equals("group")) {
                    strings(GradleCatalog.groups());
                } else if (owner.equals("name") || owner.equals("module")) {
                    strings(GradleCatalog.artifacts(namedValue(statement, "group")));
                }
            } else if (NOT_A_COORDINATE.contains(owner) && !(later && owner.equals("add"))) {
                return none();
            } else {
                coordinates(head);
            }
        } else if (owner.equals("jvmTarget") || owner.equals("sourceCompatibility")
                || owner.equals("targetCompatibility")) {
            strings(Arrays.asList(GradleCatalog.JAVA_VERSION_NAMES));
        } else if ((owner.equals("url") || owner.equals("uri") || owner.equals("maven"))
                && (block.equals("maven") || block.equals("ivy") || block.equals("repositories"))) {
            strings(GradleCatalog.REPOSITORY_URLS);
        } else if (owner.equals("testInstrumentationRunner")) {
            strings(Arrays.asList(GradleCatalog.TEST_RUNNERS));
        } else if (owner.equals("getDefaultProguardFile")) {
            strings(Arrays.asList(GradleCatalog.PROGUARD_FILES));
        } else if (owner.equals("enableFeaturePreview")) {
            strings(Arrays.asList(GradleCatalog.FEATURE_PREVIEWS));
        } else if (TASK_REFERENCES.contains(owner)
                || ((owner.equals("named") || owner.equals("getByName")) && !later
                && (block.equals("tasks") || mentions(statement, "tasks")))) {
            strings(taskNames());
        } else if ((owner.equals("getByName") || owner.equals("named")) && !later) {
            strings(elementsHere(statement));
        } else {
            return none();
        }
        return result(true);
    }

    private static boolean mentions(List<Token> statement, String word) {
        for (Token t : statement) {
            if (t.isWord(word)) return true;
        }
        return false;
    }

    /** The string given to {@code name:} earlier in the statement, or null. */
    @Nullable
    private static String namedValue(List<Token> statement, String name) {
        for (int i = 0; i + 2 < statement.size(); i++) {
            if (statement.get(i).isWord(name) && statement.get(i + 2).type == GradleScriptScanner.STRING
                    && (statement.get(i + 1).is(":") || statement.get(i + 1).is("="))) {
                return statement.get(i + 2).text;
            }
        }
        return null;
    }

    /** Elements of the container that {@code getByName("…")} is called on. */
    private Set<String> elementsHere(List<Token> statement) {
        String container = null;
        for (int i = statement.size() - 1; i >= 2 && container == null; i--) {
            if (statement.get(i).is(".") && statement.get(i - 1).type == GradleScriptScanner.IDENT
                    && i + 1 < statement.size()
                    && (statement.get(i + 1).isWord("getByName") || statement.get(i + 1).isWord("named"))) {
                container = statement.get(i - 1).text;
            }
        }
        if (container == null && statement.size() >= 3 && statement.get(1).is(".")) {
            container = statement.get(0).text;
        }
        Node node = null;
        if (container != null) {
            node = resolve(Collections.singletonList(container));
        } else if (!scan.chain.isEmpty()) {
            container = scan.chain.get(scan.chain.size() - 1);
            node = innermost();
        }
        Set<String> names = new LinkedHashSet<>();
        if (container == null) return names;
        if (node != null) {
            for (Entry e : node.entries) {
                if (e.form == GradleDsl.Form.BLOCK && e.child == node.wildcard) names.add(e.name);
            }
        }
        names.addAll(elements(container));
        return names;
    }

    private void strings(Iterable<String> values) {
        int order = 0;
        for (String value : values) {
            Candidate c = new Candidate(Candidate.Kind.ENUM_CONSTANT, value);
            c.tier = T_MEMBER;
            c.depth = order++;
            offer(c);
        }
    }

    private void strings(GradleCatalog.Item[] items) {
        int order = 0;
        for (GradleCatalog.Item item : items) {
            Candidate c = new Candidate(Candidate.Kind.ENUM_CONSTANT, item.text);
            c.typeText = item.description;
            c.tier = T_MEMBER;
            c.depth = order++;
            offer(c);
        }
    }

    private boolean androidProject() {
        for (List<String> chain : scan.blocks) {
            if (!chain.isEmpty() && chain.get(0).equals("android")) return true;
        }
        for (Token t : scan.tokens) {
            if (t.type == GradleScriptScanner.STRING && t.text.startsWith("com.android.")) return true;
        }
        return false;
    }

    private void pluginIds() {
        boolean android = androidProject();
        Set<String> applied = new HashSet<>(scan.presentStrings);
        for (GradleScriptScanner.Statement s : scan.statements) {
            if (s.head.equals("apply") && s.firstString != null) applied.add(s.firstString);
        }
        int order = 0;
        for (GradleCatalog.Item item : GradleCatalog.PLUGIN_IDS) {
            Candidate c = new Candidate(Candidate.Kind.PACKAGE, item.text);
            c.typeText = item.description;
            c.tier = T_MEMBER;
            c.depth = order++;
            if (item.is(GradleCatalog.ANDROID)) c.bonus += android ? 40 : -60;
            if (item.is(GradleCatalog.LEGACY)) {
                c.deprecated = true;
                c.bonus -= 200;
            }
            if (applied.contains(item.text)) c.tier = T_PRESENT;
            offer(c);
        }
    }

    /**
     * Library coordinates, the likely ones for this configuration first.
     *
     * <p>The configuration says a good deal about what is wanted: a test
     * library after {@code testImplementation}, a processor after
     * {@code kapt}, a BOM inside {@code platform(…)}. Nothing is filtered
     * out on that account — only moved down — because people do put JUnit
     * into {@code implementation}.</p>
     */
    private void coordinates(String configuration) {
        String config = configuration.toLowerCase(Locale.ROOT);
        boolean test = config.contains("test");
        boolean processor = config.contains("processor") || config.startsWith("kapt")
                || config.startsWith("ksp");
        boolean desugaring = config.contains("desugaring");
        boolean classpath = config.equals("classpath");
        boolean platform = scan.callees.contains("platform") || scan.callees.contains("enforcedPlatform")
                || mentions(scan.statement, "platform") || mentions(scan.statement, "enforcedPlatform");
        boolean android = androidProject();
        Set<String> declared = new HashSet<>();
        for (int i = 0; i < scan.tokens.size(); i++) {
            Token t = scan.tokens.get(i);
            if (t.type == GradleScriptScanner.STRING && i != scan.caretToken && t.text.indexOf(':') > 0) {
                declared.add(GradleCatalog.moduleOf(t.text));
            }
        }

        int order = 0;
        for (GradleCatalog.Item item : GradleCatalog.LIBRARIES) {
            // Typed to the end already: what follows is a version, and none is made up.
            if (item.text.equals(typed)) continue;
            // Gradle plugins are dependencies of the build script and of nothing else.
            if (item.is(GradleCatalog.PLUGIN) != classpath) continue;
            Candidate c = new Candidate(Candidate.Kind.PACKAGE, item.text);
            c.typeText = item.description;
            c.tier = T_MEMBER;
            c.depth = order++;
            if (platform) c.bonus += item.is(GradleCatalog.BOM) ? 100 : -50;
            else if (item.is(GradleCatalog.BOM)) c.bonus -= 30;
            if (processor) c.bonus += item.is(GradleCatalog.PROCESSOR) ? 100 : -50;
            if (desugaring) c.bonus += item.is(GradleCatalog.DESUGAR) ? 100 : -50;
            if (test) c.bonus += item.is(GradleCatalog.TEST) ? 60 : 0;
            else if (item.is(GradleCatalog.TEST)) c.bonus -= 40;
            if (item.is(GradleCatalog.ANDROID) && !android) c.bonus -= 60;
            if (declared.contains(GradleCatalog.moduleOf(item.text))) c.tier = T_PRESENT;
            offer(c);
        }
    }

    // ── Matching and ranking ────────────────────────────────────────────────

    /** Keeps the candidate if it matches what was typed and is not already there, better placed. */
    private boolean offer(Candidate c) {
        CamelHumpMatcher.Match match = anywhere ? textMatch(typed, c.name) : matcher.match(c.name);
        if (match == null) return false;
        c.match = match;
        if (replaceFrom >= 0 && c.replaceFrom < 0) c.replaceFrom = replaceFrom;
        // One name is one suggestion here, whatever kinds of thing carry it.
        String key = c.kind == Candidate.Kind.TEMPLATE ? "T:" + c.name : c.name;
        Candidate existing = found.get(key);
        if (existing != null && existing.tier + existing.bonus >= c.tier + c.bonus) return false;
        found.put(key, c);
        return true;
    }

    /**
     * Matches text typed into a string against an id or a coordinate.
     *
     * <p>These names are made of dots, colons and hyphens, not of capitals,
     * and nobody types {@code com.google.code.gson} to find Gson. So any part
     * will do: the start, a part that begins at a separator, any run of
     * letters at all, and last the pieces around a colon, each found in
     * order ({@code retrofit:gson}).</p>
     */
    @Nullable
    static CamelHumpMatcher.Match textMatch(@NonNull String typed, @NonNull String name) {
        int n = typed.length();
        if (n == 0) return new CamelHumpMatcher.Match(0, true, new int[0]);
        int length = name.length();
        if (n > length) return null;
        int penalty = Math.min(90, length - n);
        if (name.regionMatches(true, 0, typed, 0, n)) {
            int quality = 1000 + (name.startsWith(typed) ? 100 : 0) + (n == length ? 200 : 0) - penalty;
            return new CamelHumpMatcher.Match(quality, true, range(0, n));
        }
        String lowName = name.toLowerCase(Locale.ROOT);
        String lowTyped = typed.toLowerCase(Locale.ROOT);
        int anyAt = -1;
        for (int at = lowName.indexOf(lowTyped); at >= 0; at = lowName.indexOf(lowTyped, at + 1)) {
            if (!Character.isLetterOrDigit(name.charAt(at - 1))) {
                return new CamelHumpMatcher.Match(700 - penalty - Math.min(60, at), false, range(at, n));
            }
            if (anyAt < 0) anyAt = at;
        }
        // One character found in the middle of a word is chance, not a match: '1' is not in '21'.
        if (anyAt >= 0 && n > 1) {
            return new CamelHumpMatcher.Match(400 - penalty - Math.min(60, anyAt), false, range(anyAt, n));
        }
        if (lowTyped.indexOf(':') < 0) return null;
        int[] positions = new int[n];
        int count = 0;
        int from = 0;
        for (String piece : lowTyped.split(":")) {
            if (piece.isEmpty()) continue;
            int at = lowName.indexOf(piece, from);
            if (at < 0) return null;
            for (int k = 0; k < piece.length(); k++) positions[count++] = at + k;
            from = at + piece.length();
        }
        if (count == 0) return null;
        return new CamelHumpMatcher.Match(300 - penalty, false, Arrays.copyOf(positions, count));
    }

    private static int[] range(int from, int count) {
        int[] out = new int[count];
        for (int i = 0; i < count; i++) out[i] = from + i;
        return out;
    }

    private List<Candidate> rank() {
        List<Candidate> all = new ArrayList<>(found.values());
        for (Candidate c : all) {
            // Letter case typed exactly is a stronger signal than case ignored.
            if (!typed.isEmpty() && c.name.startsWith(typed)) c.bonus += 40;
        }
        Collections.sort(all, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                int byBucket = bucket(b) - bucket(a);
                if (byBucket != 0) return byBucket;
                int byScore = (b.tier + b.bonus) - (a.tier + a.bonus);
                if (byScore != 0) return byScore;
                // Among names that start with what was typed, the model's own
                // order says which is meant more often: java-library before jacoco.
                if (a.depth != b.depth && sameSource(a, b)) return a.depth - b.depth;
                int qa = a.match == null ? 0 : a.match.quality;
                int qb = b.match == null ? 0 : b.match.quality;
                if (qa != qb) return qb - qa;
                if (a.depth != b.depth) return a.depth - b.depth;
                int byName = a.name.compareToIgnoreCase(b.name);
                return byName != 0 ? byName : a.name.compareTo(b.name);
            }
        });
        return all.size() > LIMIT ? new ArrayList<>(all.subList(0, LIMIT)) : all;
    }

    /**
     * 3: the name is exactly what was typed; 2: it starts with it; 0: it only
     * contains it, or it is something no longer to be written, which must not
     * come before what replaced it however well it matches; -1: the block has
     * it already, so it goes last.
     */
    /** Whether the two came from the same list, so that their positions in it compare. */
    private static boolean sameSource(Candidate a, Candidate b) {
        boolean bothFromStart = a.match != null && b.match != null && a.match.fromStart && b.match.fromStart;
        // maven before mavenCentral, core before core-ktx: the shorter name, when
        // it is the start of the longer one, is the one asked for.
        String x = withoutTrailingColon(a.name);
        String y = withoutTrailingColon(b.name);
        boolean nested = x.startsWith(y) || y.startsWith(x);
        return bothFromStart && !nested && a.tier == b.tier;
    }

    /** A coordinate ends where its version would start; that colon is not part of the name. */
    private static String withoutTrailingColon(String name) {
        return name.endsWith(":") ? name.substring(0, name.length() - 1) : name;
    }

    private int bucket(Candidate c) {
        if (c.tier == T_PRESENT) return -1;
        if (typed.isEmpty() || c.match == null) return 2;
        if (c.deprecated) return 0;
        // An exact name jumps the queue only from the block the caret is in:
        // test { } of the script must not hide testImplementation.
        if (c.name.equals(typed) && (c.tier >= T_VALUE_NAME || c.kind == Candidate.Kind.KEYWORD)) return 3;
        return c.match.fromStart ? 2 : 0;
    }
}
