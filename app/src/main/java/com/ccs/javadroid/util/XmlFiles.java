package com.ccs.javadroid.util;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

/** Reads XML that someone else wrote, taking nothing from outside the file. */
public final class XmlFiles {

    private XmlFiles() {}

    public static Document read(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            trySetFeature(factory, "http://apache.org/xml/features/disallow-doctype-decl", true);
            trySetFeature(factory, "http://xml.org/sax/features/external-general-entities", false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(in);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Cannot parse " + file.getName() + ": " + e.getMessage(), e);
        }
    }

    private static void trySetFeature(DocumentBuilderFactory factory, String feature, boolean on) {
        try {
            factory.setFeature(feature, on);
        } catch (Exception ignored) {
            // Not every parser implementation knows every feature; the ones that
            // do not are no less able to read a build file.
        }
    }

    /** The elements directly inside another; inside nothing there are none. */
    public static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        if (parent == null) return out;
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) out.add((Element) n);
        }
        return out;
    }

    /** The first element of that name directly inside another, or null. */
    public static Element child(Element parent, String name) {
        for (Element e : children(parent)) if (e.getTagName().equals(name)) return e;
        return null;
    }

    /** What is written in that element, or null. */
    public static String text(Element parent, String name) {
        Element e = child(parent, name);
        String text = e == null ? "" : e.getTextContent().trim();
        return text.isEmpty() ? null : text;
    }
}
