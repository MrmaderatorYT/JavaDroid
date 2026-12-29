package com.ccs.javadroid.learn;

import java.util.ArrayList;
import java.util.List;

/**
 * Розмітка всередині рядка: {@code **жирний**}, {@code *курсив*} та {@code `код`}.
 *
 * <p>Навмисно без Android-залежностей: той самий розбір перевіряється на JVM.
 * Незакритий маркер лишається звичайним текстом, тож {@code a * b} не
 * перетворюється на курсив.</p>
 */
public final class InlineMarkup {

    public static final int BOLD = 1;
    public static final int ITALIC = 2;
    public static final int CODE = 3;

    public static final class Span {
        public final int start;
        public final int end;
        public final int style;

        Span(int start, int end, int style) {
            this.start = start;
            this.end = end;
            this.style = style;
        }
    }

    public final String text;
    public final List<Span> spans;

    private InlineMarkup(String text, List<Span> spans) {
        this.text = text;
        this.spans = spans;
    }

    public static InlineMarkup parse(String source) {
        StringBuilder out = new StringBuilder(source.length());
        List<Span> spans = new ArrayList<>();
        parse(source, out, spans);
        return new InlineMarkup(out.toString(), spans);
    }

    private static void parse(String s, StringBuilder out, List<Span> spans) {
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '`') {
                int close = s.indexOf('`', i + 1);
                if (close > i + 1) {
                    int start = out.length();
                    out.append(s, i + 1, close);
                    spans.add(new Span(start, out.length(), CODE));
                    i = close + 1;
                    continue;
                }
            } else if (c == '*') {
                boolean bold = s.startsWith("**", i);
                String marker = bold ? "**" : "*";
                int from = i + marker.length();
                int close = opens(s, from) ? closing(s, from, marker) : -1;
                if (close > from) {
                    int start = out.length();
                    parse(s.substring(from, close), out, spans);
                    spans.add(new Span(start, out.length(), bold ? BOLD : ITALIC));
                    i = close + marker.length();
                    continue;
                }
                out.append(marker);
                i = from;
                continue;
            }
            out.append(c);
            i++;
        }
    }

    private static boolean opens(String s, int from) {
        return from < s.length() && !Character.isWhitespace(s.charAt(from));
    }

    /** Закривальний маркер поза кодом, перед яким немає пробілу. */
    private static int closing(String s, int from, String marker) {
        boolean code = false;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '`') code = !code;
            if (code || c != '*') continue;
            int run = 1;
            while (i + run < s.length() && s.charAt(i + run) == '*') run++;
            boolean fits = marker.length() == 2 ? run >= 2 : run == 1 || run == 3;
            if (fits && i > from && !Character.isWhitespace(s.charAt(i - 1))) {
                return marker.length() == 2 ? i + run - 2 : i;
            }
            i += run - 1;
        }
        return -1;
    }
}
