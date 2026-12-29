package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.XmlScanner.Element;
import com.ccs.javadroid.completion.XmlSchema.Option;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Completion for build files written in XML: Maven's {@code pom.xml} and Ant's
 * {@code build.xml}.
 *
 * <p>{@link XmlScanner} finds the place, an {@link XmlSchema} says what belongs
 * there, and this writes it the way it is written by hand — an element with its
 * closing tag, an attribute with its quotes, the caret between them.</p>
 */
final class XmlCompletionEngine {

    private static final int LIMIT = 100;
    private static final int T_VALUE = 900;
    private static final int T_TEMPLATE = 500;
    private static final int T_CLOSE = 950;

    private final CharSequence source;
    private final int caret;
    private final XmlSchema schema;
    @Nullable private final File dir;
    private final XmlScanner scan;
    private final Map<String, Candidate> found = new LinkedHashMap<>();
    private String typed;
    private CamelHumpMatcher matcher;

    private XmlCompletionEngine(CharSequence source, int caret, XmlSchema schema, @Nullable File dir) {
        this.source = source;
        this.caret = Math.max(0, Math.min(caret, source.length()));
        this.schema = schema;
        this.dir = dir;
        this.scan = XmlScanner.scan(source, this.caret);
        typing(scan.from);
    }

    /** @param dir where the build file is, for completing paths; null when it has not been saved */
    @NonNull
    static JavaCompletionEngine.Result complete(@NonNull CharSequence source, int caret,
                                                @NonNull XmlSchema schema, @Nullable File dir) {
        return new XmlCompletionEngine(source, caret, schema, dir).run();
    }

    private void typing(int from) {
        typed = source.subSequence(Math.min(from, caret), caret).toString();
        matcher = new CamelHumpMatcher(typed);
    }

    private JavaCompletionEngine.Result run() {
        boolean focused = true;
        int property = propertyStart();
        if (property >= 0 && (scan.place == XmlScanner.Place.TEXT || scan.place == XmlScanner.Place.VALUE)) {
            typing(property);
            boolean closed = charAt(caret) == '}';
            for (Option o : schema.properties(scan.document)) {
                offer(o, Candidate.Kind.PROPERTY, T_VALUE, null, closed ? o.name : o.name + "}");
            }
            return result(true);
        }
        switch (scan.place) {
            case TAG:
                elements(scan.at, false);
                if (typed.isEmpty() && !scan.at.name.isEmpty()) closing("/");
                break;
            case CLOSE:
                closing("");
                break;
            case ATTRIBUTE:
                attributes();
                break;
            case VALUE:
                values(schema.attributeValues(scan.at, scan.attribute, dir));
                break;
            case TEXT:
                focused = text();
                break;
            default:
                break;
        }
        return result(focused);
    }

    /** Where the name of the property being typed starts, or -1 outside <code>${…}</code>. */
    private int propertyStart() {
        for (int i = caret - 1; i > scan.from; i--) {
            char c = source.charAt(i);
            if (c == '{' && source.charAt(i - 1) == '$') return i + 1;
            if (!XmlScanner.isNamePart(c)) return -1;
        }
        return -1;
    }

    // ── Elements ────────────────────────────────────────────────────────────

    /** @param bare the {@code <} has not been typed and is written along with the name */
    private void elements(Element parent, boolean bare) {
        boolean tagGoesOn = !bare && nextOnLine() == '>';
        List<Option> options = schema.children(parent);
        int rank = options.size();
        for (Option o : options) {
            rank--;
            if (schema.onlyOnce(parent, o.name) && parent.child(o.name) != null) continue;
            String name = Templates.escape(o.name);
            String snippet = tagGoesOn ? null
                    : (bare ? "<" : "") + name + (o.body != null ? o.body : ">$0</" + name + ">");
            Candidate c = offer(o, Candidate.Kind.BLOCK, T_VALUE, snippet, o.name);
            if (c != null) c.bonus = Math.min(rank, 100);
        }
        if (tagGoesOn) return;
        for (Option o : schema.templates(parent)) {
            String body = o.body == null ? "" : o.body;
            offer(o, Candidate.Kind.TEMPLATE, T_TEMPLATE, bare ? body : body.substring(1), o.name);
        }
    }

    private void closing(String slash) {
        Element open = scan.at;
        if (open.name.isEmpty()) return;
        String end = nextOnLine() == '>' ? "" : ">";
        Candidate c = new Candidate(Candidate.Kind.BLOCK, slash + open.name);
        c.insertText = slash + open.name + end;
        c.typeText = "closing tag";
        c.tier = slash.isEmpty() ? T_CLOSE : T_TEMPLATE - 50;
        add(c);
    }

    // ── Attributes ──────────────────────────────────────────────────────────

    private void attributes() {
        List<Option> options = schema.attributes(scan.at);
        int rank = options.size();
        // "name" is typed again in front of its "=", or it is a new attribute.
        boolean valueFollows = nextOnLine() == '=';
        for (Option o : options) {
            rank--;
            if (scan.at.attributes.containsKey(o.name)) continue;
            String snippet = valueFollows ? null : Templates.escape(o.name) + "=\"$1\"$0";
            Candidate c = offer(o, Candidate.Kind.PROPERTY, T_VALUE, snippet, o.name);
            if (c == null) continue;
            c.bonus = Math.min(rank, 100);
            c.reopen = !valueFollows;
        }
    }

    // ── Text and values ─────────────────────────────────────────────────────

    private boolean text() {
        // Where the text starts, past the indentation in front of it.
        int from = scan.from;
        while (from < caret && Character.isWhitespace(source.charAt(from))) from++;
        typing(from);
        List<Option> values = schema.textValues(scan.at, dir);
        if (!values.isEmpty()) {
            values(values);
            return true;
        }
        // Where elements go, a bare word is the beginning of one: the angle
        // bracket is three taps away on a phone keyboard.
        int word = caret;
        while (word > from && XmlScanner.isNamePart(source.charAt(word - 1))) word--;
        typing(word);
        if (typed.isEmpty() || word > from && !Character.isWhitespace(source.charAt(word - 1))) return false;
        elements(scan.at, true);
        return true;
    }

    private void values(List<Option> options) {
        int rank = options.size();
        // Tab replaces to the end of the value, whatever characters are in it.
        for (Option o : options) {
            rank--;
            Candidate c = offer(o, Candidate.Kind.PROPERTY, T_VALUE,
                    o.body == null ? null : Templates.escape(o.name) + o.body, o.name);
            if (c != null) c.bonus = Math.min(rank, 60);
        }
    }

    // ── Collecting ──────────────────────────────────────────────────────────

    @Nullable
    private Candidate offer(Option o, Candidate.Kind kind, int tier, @Nullable String snippet, String insert) {
        Candidate c = new Candidate(kind, o.name);
        c.typeText = o.about;
        c.tier = tier;
        c.snippet = snippet;
        c.insertText = insert;
        return add(c) ? c : null;
    }

    private boolean add(Candidate c) {
        CamelHumpMatcher.Match match = matcher.match(c.name);
        if (match == null) {
            // "junit" finds "org.junit.jupiter": any part of a long name may be typed.
            int at = typed.length() < 2 ? -1 : c.name.toLowerCase(java.util.Locale.ROOT)
                    .indexOf(typed.toLowerCase(java.util.Locale.ROOT));
            if (at < 0) return false;
            int[] positions = new int[typed.length()];
            for (int i = 0; i < positions.length; i++) positions[i] = at + i;
            match = new CamelHumpMatcher.Match(0, false, positions);
        }
        c.match = match;
        return found.putIfAbsent(c.kind + c.name, c) == null;
    }

    private JavaCompletionEngine.Result result(boolean focused) {
        List<Candidate> all = new ArrayList<>(found.values());
        for (Candidate c : all) c.bonus += UsageStats.boostOf(LanguageCompletions.XML, c);
        Collections.sort(all, (a, b) -> {
            int byBucket = bucket(b) - bucket(a);
            if (byBucket != 0) return byBucket;
            int byScore = (b.tier + b.bonus) - (a.tier + a.bonus);
            return byScore != 0 ? byScore : a.name.compareToIgnoreCase(b.name);
        });
        if (all.size() > LIMIT) all = new ArrayList<>(all.subList(0, LIMIT));
        // Finished already: a list holding only the word before the caret says nothing.
        if (all.size() == 1 && all.get(0).name.equals(typed) && all.get(0).snippet == null
                && all.get(0).insertText.equals(typed)) all.clear();
        int suffix = 0;
        while (XmlScanner.isNamePart(charAt(caret + suffix))) suffix++;
        return new JavaCompletionEngine.Result(all, typed, suffix, focused && !all.isEmpty());
    }

    private int bucket(Candidate c) {
        if (typed.isEmpty()) return 2;
        if (matcher.isExact(c.name)) return 3;
        return c.match != null && c.match.fromStart ? 2 : 0;
    }

    /** The first character after the caret and the rest of its word, or 0 at the end of the line. */
    private char nextOnLine() {
        int i = caret;
        while (XmlScanner.isNamePart(charAt(i))) i++;
        while (charAt(i) == ' ') i++;
        char c = charAt(i);
        return c == '\n' ? 0 : c;
    }

    private char charAt(int i) {
        return i >= 0 && i < source.length() ? source.charAt(i) : 0;
    }
}
