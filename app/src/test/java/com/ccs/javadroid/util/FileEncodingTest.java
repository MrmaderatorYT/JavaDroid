package com.ccs.javadroid.util;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class FileEncodingTest {

    private static final String TEXT = "#!/bin/sh\necho привіт\n";

    private static byte[] marked(int... mark) {
        byte[] body = TEXT.getBytes(mark.length == 3 ? StandardCharsets.UTF_8
                : mark[0] == 0xFE ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_16LE);
        byte[] out = new byte[mark.length + body.length];
        for (int i = 0; i < mark.length; i++) out[i] = (byte) mark[i];
        System.arraycopy(body, 0, out, mark.length, body.length);
        return out;
    }

    @Test public void byDefaultNothingIsAddedToAFile() {
        assertArrayEquals(TEXT.getBytes(StandardCharsets.UTF_8),
                FileEncoding.encode(TEXT, FileEncoding.DEFAULT, null));
    }

    @Test public void theMarkEarlierVersionsAddedGoesWithTheNextSave() {
        byte[] spoilt = marked(0xEF, 0xBB, 0xBF);
        assertEquals(TEXT, FileEncoding.decode(spoilt, FileEncoding.DEFAULT));
        assertArrayEquals(TEXT.getBytes(StandardCharsets.UTF_8),
                FileEncoding.encode(TEXT, FileEncoding.DEFAULT, spoilt));
    }

    @Test public void theMarkIsWrittenWhenAskedFor() {
        assertArrayEquals(marked(0xEF, 0xBB, 0xBF), FileEncoding.encode(TEXT, "UTF-8 BOM", null));
        assertArrayEquals(marked(0xFE, 0xFF), FileEncoding.encode(TEXT, "UTF-16 BE BOM", null));
        assertArrayEquals(marked(0xFF, 0xFE), FileEncoding.encode(TEXT, "UTF-16 LE BOM", null));
    }

    @Test public void aUtf16FileIsReadAndKeptAsItIs() {
        for (byte[] file : new byte[][]{marked(0xFE, 0xFF), marked(0xFF, 0xFE)}) {
            assertEquals(TEXT, FileEncoding.decode(file, FileEncoding.DEFAULT));
            assertArrayEquals(file, FileEncoding.encode(TEXT, FileEncoding.DEFAULT, file));
        }
    }

    @Test public void everyChoiceReadsWhatItWrote() {
        for (String choice : FileEncoding.choices()) {
            assertEquals(choice, "int a = 1;", FileEncoding.decode(
                    FileEncoding.encode("int a = 1;", choice, null), choice));
            assertEquals(choice, "", FileEncoding.decode(FileEncoding.encode("", choice, null), choice));
        }
    }

    @Test public void namesStoredByOlderVersionsStillWork() {
        assertEquals("é", FileEncoding.decode(new byte[]{(byte) 0xE9}, "ISO-8859-1"));
        assertEquals("a", FileEncoding.decode(new byte[]{'a'}, "no such charset"));
    }
}
