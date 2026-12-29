package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a build file written in XML and says where in it the caret is.
 *
 * <p>Not an XML parser: a parser refuses a document with an unfinished tag, and
 * at the moment of completion there always is one. This one drops what it
 * cannot make sense of and goes on. It reads the whole file rather than only
 * the part before the caret, because what is below matters as well — a version
 * is completed by the names beside it, in whatever order they were written.</p>
 */
final class XmlScanner {

    static final class Element {
        @NonNull final String name;
        @Nullable final Element parent;
        final Map<String, String> attributes = new LinkedHashMap<>();
        final List<Element> children = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();

        Element(@NonNull String name, @Nullable Element parent) {
            this.name = name;
            this.parent = parent;
        }

        @NonNull
        String text() {
            return text.toString().trim();
        }

        @Nullable
        Element child(String wanted) {
            for (Element c : children) {
                if (c.name.equals(wanted)) return c;
            }
            return null;
        }

        /** The text of a child, or an empty string when there is none. */
        @NonNull
        String childText(String wanted) {
            Element c = child(wanted);
            return c == null ? "" : c.text();
        }

        /** {@code project/build/plugins}. */
        @NonNull
        String path() {
            return parent == null || parent.name.isEmpty() ? name : parent.path() + "/" + name;
        }
    }

    enum Place {
        /** After {@code <}. */
        TAG,
        /** After {@code </}. */
        CLOSE,
        ATTRIBUTE,
        /** Inside the quotes of an attribute. */
        VALUE,
        TEXT,
        /** In a comment, a declaration or CDATA. */
        NONE
    }

    /** Holds the top element; has no name of its own. */
    final Element document = new Element("", null);
    @NonNull Place place = Place.TEXT;
    /** The element the caret is in; for {@link Place#ATTRIBUTE} and {@code VALUE}, the one being written. */
    @NonNull Element at = document;
    /** The attribute whose value is being written. */
    @NonNull String attribute = "";
    /** Where the thing being typed starts. */
    int from;

    private final CharSequence s;
    private final int caret;
    private final int n;

    private XmlScanner(CharSequence source, int caret) {
        this.s = source;
        this.n = source.length();
        this.caret = Math.max(0, Math.min(caret, n));
        this.from = this.caret;
    }

    @NonNull
    static XmlScanner scan(@NonNull CharSequence source, int caret) {
        XmlScanner scanner = new XmlScanner(source, caret);
        scanner.run();
        return scanner;
    }

    private void run() {
        Element open = document;
        int i = 0;
        while (i < n) {
            // Between two tags with nothing in between yet.
            if (caret == i && i > 0 && s.charAt(i - 1) == '>') put(Place.TEXT, open, i);
            if (s.charAt(i) != '<') {
                int start = i;
                while (i < n && s.charAt(i) != '<') i++;
                open.text.append(s, start, i);
                if (caret >= start && caret <= i) put(Place.TEXT, open, start);
                continue;
            }
            if (starts(i, "<!--")) { i = skip(i, "-->"); continue; }
            if (starts(i, "<![CDATA[")) { i = skip(i, "]]>"); continue; }
            if (starts(i, "<?")) { i = skip(i, "?>"); continue; }
            if (starts(i, "<!")) { i = skip(i, ">"); continue; }
            if (starts(i, "</")) {
                int start = i + 2;
                int end = nameEnd(start);
                if (caret >= start && caret <= end) put(Place.CLOSE, open, start);
                open = closed(open, s.subSequence(start, end).toString());
                i = end;
                while (i < n && s.charAt(i) != '>' && s.charAt(i) != '<') i++;
                if (i < n && s.charAt(i) == '>') i++;
                continue;
            }
            int start = i + 1;
            int end = nameEnd(start);
            if (caret >= start && caret <= end) put(Place.TAG, open, start);
            Element element = new Element(s.subSequence(start, end).toString(), open);
            i = attributes(element, end);
            boolean finished = i > 0 && i <= n && s.charAt(i - 1) == '>';
            if (!finished || element.name.isEmpty()) continue;
            open.children.add(element);
            if (s.charAt(i - 2) != '/') open = element;
        }
        if (n == 0 || caret == n && s.charAt(n - 1) == '>') put(Place.TEXT, open, n);
    }

    /** Reads what is between the name of a tag and its end; returns where it ends, {@code >} included. */
    private int attributes(Element element, int i) {
        while (i < n) {
            int gap = i;
            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
            if (caret > gap && caret <= i) put(Place.ATTRIBUTE, element, caret);
            if (i >= n) return i;
            char c = s.charAt(i);
            if (c == '>') return i + 1;
            if (c == '<') return i;
            if (c == '/') { i++; continue; }
            int start = i;
            i = nameEnd(i);
            if (i == start) { i++; continue; }
            if (caret > start && caret <= i) put(Place.ATTRIBUTE, element, start);
            String name = s.subSequence(start, i).toString();
            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
            if (i >= n || s.charAt(i) != '=') continue;
            i++;
            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
            if (i >= n || s.charAt(i) != '"' && s.charAt(i) != '\'') continue;
            char quote = s.charAt(i++);
            int value = i;
            // An open quote must not swallow the file: a value ends with its line.
            while (i < n && s.charAt(i) != quote && s.charAt(i) != '\n' && s.charAt(i) != '<') i++;
            if (caret >= value && caret <= i) {
                put(Place.VALUE, element, value);
                attribute = name;
            }
            element.attributes.put(name, s.subSequence(value, i).toString());
            if (i < n && s.charAt(i) == quote) i++;
        }
        return i;
    }

    private void put(Place where, Element element, int start) {
        place = where;
        at = element;
        from = start;
    }

    /** Closes the nearest open element of that name; a stray closing tag closes nothing. */
    private static Element closed(Element open, String name) {
        for (Element e = open; e.parent != null; e = e.parent) {
            if (e.name.equals(name)) return e.parent;
        }
        return open;
    }

    private int nameEnd(int i) {
        while (i < n && isNamePart(s.charAt(i))) i++;
        return i;
    }

    static boolean isNamePart(char c) {
        return Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == '.' || c == ':';
    }

    private boolean starts(int i, String token) {
        return i + token.length() <= n && token.contentEquals(s.subSequence(i, i + token.length()));
    }

    private int skip(int i, String end) {
        int j = i;
        while (j < n && !starts(j, end)) j++;
        int past = Math.min(n, j + end.length());
        if (caret > i && (caret < past || j >= n)) put(Place.NONE, document, caret);
        return past;
    }
}
