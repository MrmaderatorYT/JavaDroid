package com.ccs.javadroid.util;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Turns the bytes of a file into text and back, by the encoding chosen in the
 * status bar.
 *
 * <p>A mark at the start of a file says more about it than the setting does, so
 * it is believed first. It is written only where it was asked for: {@code javac}
 * rejects a source that begins with one, and a script no longer starts with
 * {@code #!}.</p>
 */
public final class FileEncoding {

    public static final String DEFAULT = "UTF-8";

    private static final String UTF8_MARKED = "UTF-8 BOM";
    private static final String UTF16_BE = "UTF-16 BE BOM";
    private static final String UTF16_LE = "UTF-16 LE BOM";
    private static final String ANSI = "Ansi";

    private static final byte[] NO_MARK = {};
    private static final byte[] UTF8_MARK = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final byte[] UTF16_BE_MARK = {(byte) 0xFE, (byte) 0xFF};
    private static final byte[] UTF16_LE_MARK = {(byte) 0xFF, (byte) 0xFE};

    private FileEncoding() {}

    /** What the status bar offers. */
    public static String[] choices() {
        return new String[]{DEFAULT, UTF8_MARKED, UTF16_BE, UTF16_LE, ANSI};
    }

    public static String decode(byte[] bytes, String chosen) {
        String marked = markedAs(bytes);
        String encoding = marked != null ? marked : chosen;
        int skip = marked != null ? mark(marked).length : 0;
        return new String(bytes, skip, bytes.length - skip, charset(encoding));
    }

    /**
     * @param before what the file holds now, or its first bytes; null for a new
     *               one. A UTF-16 file stays what it is: saving is no reason to
     *               rewrite every byte of it.
     */
    public static byte[] encode(String text, String chosen, byte[] before) {
        String now = before == null ? null : markedAs(before);
        boolean keep = UTF16_BE.equals(now) || UTF16_LE.equals(now);
        String encoding = keep ? now : chosen;
        byte[] mark = mark(encoding);
        byte[] body = text.getBytes(charset(encoding));
        byte[] out = Arrays.copyOf(mark, mark.length + body.length);
        System.arraycopy(body, 0, out, mark.length, body.length);
        return out;
    }

    private static String markedAs(byte[] bytes) {
        for (String encoding : new String[]{UTF8_MARKED, UTF16_BE, UTF16_LE}) {
            byte[] mark = mark(encoding);
            if (bytes.length >= mark.length && Arrays.equals(mark, Arrays.copyOf(bytes, mark.length))) {
                return encoding;
            }
        }
        return null;
    }

    private static byte[] mark(String encoding) {
        if (UTF8_MARKED.equalsIgnoreCase(encoding)) return UTF8_MARK;
        if (UTF16_BE.equalsIgnoreCase(encoding)) return UTF16_BE_MARK;
        if (UTF16_LE.equalsIgnoreCase(encoding)) return UTF16_LE_MARK;
        return NO_MARK;
    }

    private static Charset charset(String encoding) {
        if (UTF8_MARKED.equalsIgnoreCase(encoding)) return StandardCharsets.UTF_8;
        if (UTF16_BE.equalsIgnoreCase(encoding)) return StandardCharsets.UTF_16BE;
        if (UTF16_LE.equalsIgnoreCase(encoding)) return StandardCharsets.UTF_16LE;
        if (ANSI.equalsIgnoreCase(encoding)) return Charset.forName("windows-1252");
        try {
            // Older versions stored the name of a charset itself.
            return Charset.forName(encoding);
        } catch (IllegalArgumentException unknown) {
            return StandardCharsets.UTF_8;
        }
    }
}
