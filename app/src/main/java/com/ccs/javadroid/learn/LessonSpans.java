package com.ccs.javadroid.learn;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.Colors;

/** Перетворює розмітку уроку на Spannable з кольорами активної теми. */
final class LessonSpans {

    private LessonSpans() {
    }

    static CharSequence inline(String source, AppTheme theme) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        appendInline(out, source, theme);
        return out;
    }

    private static void appendInline(SpannableStringBuilder out, String source, AppTheme theme) {
        InlineMarkup markup = InlineMarkup.parse(source);
        int base = out.length();
        out.append(markup.text);
        for (InlineMarkup.Span span : markup.spans) {
            int start = base + span.start;
            int end = base + span.end;
            switch (span.style) {
                case InlineMarkup.BOLD:
                    set(out, new StyleSpan(Typeface.BOLD), start, end);
                    break;
                case InlineMarkup.ITALIC:
                    set(out, new StyleSpan(Typeface.ITALIC), start, end);
                    break;
                default:
                    set(out, new TypefaceSpan("monospace"), start, end);
                    set(out, new RelativeSizeSpan(0.92f), start, end);
                    set(out, new BackgroundColorSpan(Colors.blend(theme.bg, theme.text, 0.12f)),
                            start, end);
                    set(out, new ForegroundColorSpan(Colors.blend(theme.text, theme.accent, 0.35f)),
                            start, end);
                    break;
            }
        }
    }

    /** Підсвічує знайдені пошуком слова; без слів повертає той самий текст. */
    static CharSequence highlight(CharSequence source, String[] words, AppTheme theme) {
        if (words.length == 0) return source;
        SpannableStringBuilder out = new SpannableStringBuilder(source);
        String text = source.toString();
        for (String word : words) {
            for (int at = LessonSearch.indexOf(text, word, 0); at >= 0;
                    at = LessonSearch.indexOf(text, word, at + word.length())) {
                int end = at + word.length();
                set(out, new BackgroundColorSpan(Colors.blend(theme.bg, 0xFFFFB300, 0.45f)),
                        at, end);
                set(out, new ForegroundColorSpan(theme.text), at, end);
            }
        }
        return out;
    }

    /** Список, у якому довгі пункти переносяться під текст, а не під маркер. */
    static CharSequence list(String text, boolean numbered, AppTheme theme, float density) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        int number = 0;
        for (String item : text.split("\n")) {
            if (out.length() > 0) out.append('\n');
            boolean nested = item.startsWith("  ");
            int start = out.length();
            String marker = nested ? "◦" : numbered ? ++number + "." : "•";
            appendInline(out, item.trim(), theme);
            int indent = Math.round((nested ? 20 : 0) * density);
            int width = Math.round((numbered && !nested ? 26 : 16) * density);
            out.setSpan(new MarkerSpan(marker, indent, width, theme.accent),
                    start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    private static void set(Spannable out, Object span, int start, int end) {
        out.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static final class MarkerSpan implements LeadingMarginSpan {
        private final String marker;
        private final int indent;
        private final int width;
        private final int color;

        MarkerSpan(String marker, int indent, int width, int color) {
            this.marker = marker;
            this.indent = indent;
            this.width = width;
            this.color = color;
        }

        @Override
        public int getLeadingMargin(boolean first) {
            return indent + width;
        }

        @Override
        public void drawLeadingMargin(Canvas canvas, Paint paint, int x, int direction, int top,
                                      int baseline, int bottom, CharSequence text, int start,
                                      int end, boolean first, Layout layout) {
            if (((Spanned) text).getSpanStart(this) != start) return;
            int previous = paint.getColor();
            paint.setColor(color);
            canvas.drawText(marker, x + direction * indent, baseline, paint);
            paint.setColor(previous);
        }
    }
}
