package com.ccs.javadroid.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class XmlFormatterTest {

    private static String format(String xml) {
        return XmlFormatter.formatXml(xml, 4);
    }

    @Test public void indentsByDepth() {
        assertEquals("<a>\n    <b>\n        <c/>\n    </b>\n    <d>text</d>\n</a>\n",
                format("<a>\n<b>\n  <c/>\n</b>\n\t\t<d>text</d>\n  </a>\n"));
    }

    @Test public void keepsWhatTheAuthorWrote() {
        String xml = "<?xml version=\"1.0\"?>\n<!-- a\n  comment > with <tags>\n-->\n<project a=\"1 > 0\">\n\n"
                + "    <!-- one --><b/>\n\n    <text>\n  two\n     lines\n    </text>\n"
                + "    <s><![CDATA[\nif (a < b) {\n  c();\n}\n]]></s>\n</project>";
        assertEquals(xml, format(xml));
    }

    @Test public void nothingIsAddedToADocumentWithoutADeclaration() {
        assertEquals("<data>\n    <item id=\"1\"/>\n</data>\n", format("<data>\n    <item id=\"1\"/>\n</data>\n"));
    }

    @Test public void attributesStayOnTheirLines() {
        assertEquals("<L\n    a=\"1\"\n    b=\"2\">\n    <T\n        c=\"x\n  y\"\n        d=\"3\" />\n</L>",
                format("<L\n  a=\"1\"\n  b=\"2\">\n<T\n c=\"x\n  y\"\n        d=\"3\" />\n</L>"));
    }

    @Test public void anUnfinishedDocumentIsLeftAlone() {
        String xml = "<a>\n\n  <b>\n <c\n</a>\n";
        assertEquals(xml, format(xml));
    }

    @Test public void theDoctypeIsKeptAndWindowsLineEndsAreToo() {
        String xml = "<!DOCTYPE a [\r\n  <!ELEMENT a ANY>\r\n]>\r\n<a>\r\n    <b\r\n        c=\"1\"/>\r\n\r\n</a>\r\n";
        assertEquals(xml, format(xml));
    }

    @Test public void formattingTwiceChangesNothingMore() {
        String once = format("<a><b>\n<c>\n<d/></c>\n</b></a>");
        assertEquals(once, format(once));
    }
}
