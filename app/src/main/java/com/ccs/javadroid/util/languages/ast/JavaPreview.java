package com.ccs.javadroid.util.languages.ast;

import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import com.ccs.javadroid.util.AppTheme;

import java.util.List;

/** Java coloured the way the editor colours it, for showing outside the editor. */
public final class JavaPreview {

    private JavaPreview() {}

    public static CharSequence of(String code, AppTheme theme) {
        SpannableString out = new SpannableString(code);
        List<JavaToken> tokens = new JavaLexer(code).tokenize();
        new JavaAstParser(tokens).parse();
        for (JavaToken t : tokens) {
            if (t.role == null || t.end <= t.start || t.end > code.length()) continue;
            out.setSpan(new ForegroundColorSpan(theme.syntax(t.role.slot)), t.start, t.end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int face = (t.role.bold ? Typeface.BOLD : 0) | (t.role.italic ? Typeface.ITALIC : 0);
            if (face != 0) {
                out.setSpan(new StyleSpan(face), t.start, t.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return out;
    }
}
