package com.ccs.javadroid.util;

import java.io.StringReader;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Indents XML by the depth of its elements.
 *
 * <p>Only the spaces a line begins with ever change. Attributes put on lines of
 * their own, empty lines, comments, the declaration and the text itself are the
 * author's, and a document that does not parse yet is left alone.</p>
 */
public final class XmlFormatter {

    private XmlFormatter() {}

    public static String formatXml(String xml, int indent) {
        if (xml == null || xml.trim().isEmpty() || xml.contains("xml:space") || !parses(xml)) return xml;

        StringBuilder out = new StringBuilder(xml.length() + 64);
        int depth = 0;
        int at = 0;
        while (at < xml.length()) {
            // A line starts here, between tags or inside the text of an element.
            int first = skipBlanks(xml, at);
            if (first < xml.length() && xml.charAt(first) == '<') {
                pad(out, (xml.startsWith("</", first) ? depth - 1 : depth) * indent);
                at = first;
            }
            // The rest of the line, and of whatever begins in it and ends further down.
            while (at < xml.length()) {
                char c = xml.charAt(at);
                if (c == '\n') {
                    out.append(c);
                    at++;
                    break;
                }
                if (c != '<') {
                    out.append(c);
                    at++;
                    continue;
                }
                int end = endOf(xml, at);
                boolean opens = Character.isLetter(xml.charAt(at + 1)) || xml.charAt(at + 1) == '_';
                if (opens) appendTag(out, xml, at, end, (depth + 1) * indent);
                else out.append(xml, at, end);
                if (xml.startsWith("</", at)) depth--;
                else if (opens && xml.charAt(end - 2) != '/') depth++;
                at = end;
            }
        }
        return out.toString();
    }

    /** A start tag, with the attributes that have a line of their own indented below it. */
    private static void appendTag(StringBuilder out, String xml, int from, int to, int spaces) {
        char quote = 0;
        for (int i = from; i < to; i++) {
            char c = xml.charAt(i);
            out.append(c);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '\n') {
                int next = skipBlanks(xml, i + 1);
                if (xml.charAt(next) == '\n' || xml.charAt(next) == '\r') continue;
                pad(out, spaces);
                i = next - 1;
            }
        }
    }

    /** Where the tag, comment, section or instruction that starts here is over. */
    private static int endOf(String xml, int at) {
        if (xml.startsWith("<!--", at)) return after(xml, "-->", at + 4);
        if (xml.startsWith("<![CDATA[", at)) return after(xml, "]]>", at);
        if (xml.startsWith("<?", at)) return after(xml, "?>", at);
        char quote = 0;
        int brackets = 0;
        for (int i = at; i < xml.length(); i++) {
            char c = xml.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[') {
                brackets++;
            } else if (c == ']') {
                brackets--;
            } else if (c == '>' && brackets <= 0) {
                return i + 1;
            }
        }
        return xml.length();
    }

    private static int after(String xml, String mark, int from) {
        int i = xml.indexOf(mark, from);
        return i < 0 ? xml.length() : i + mark.length();
    }

    private static int skipBlanks(String xml, int i) {
        while (i < xml.length() && (xml.charAt(i) == ' ' || xml.charAt(i) == '\t')) i++;
        return i;
    }

    private static void pad(StringBuilder out, int spaces) {
        for (int i = 0; i < spaces; i++) out.append(' ');
    }

    private static boolean parses(String xml) {
        try {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            // A DTD named by the document is not fetched to indent it.
            builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            builder.parse(new InputSource(new StringReader(xml)));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
