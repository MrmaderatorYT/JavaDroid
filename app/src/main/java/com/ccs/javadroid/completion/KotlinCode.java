package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import java.util.Arrays;

/** Kotlin source with only its code left, for whoever looks for words in it. */
public final class KotlinCode {

    private KotlinCode() {}

    /**
     * The source with comments and the insides of literals turned into spaces.
     * Everything else, the names in {@code "$name ${other.name}"} included, is
     * where it was, so an offset means the same in both.
     */
    @NonNull
    public static String of(@NonNull String source) {
        char[] out = new char[source.length()];
        Arrays.fill(out, ' ');
        for (int i = source.indexOf('\n'); i >= 0; i = source.indexOf('\n', i + 1)) out[i] = '\n';
        for (KotlinLexer.Token t : KotlinLexer.lex(source).tokens) {
            switch (t.kind) {
                case EOF: case TEMPLATE_OPEN: case TEMPLATE_CLOSE:
                    break;
                case CHAR:
                    out[t.start] = '\'';
                    out[t.end - 1] = '\'';
                    break;
                case STRING:
                    if (t.opensString) out[t.start] = '"';
                    if (t.closesString) out[t.end - 1] = '"';
                    for (int i = t.start; i + 1 < t.end; i++) {
                        if (source.charAt(i) != '$' || !KotlinLexer.isIdentifierStart(source.charAt(i + 1))) continue;
                        int end = i + 1;
                        while (end < t.end && KotlinLexer.isIdentifierPart(source.charAt(end))) end++;
                        source.getChars(i + 1, end, out, i + 1);
                        i = end - 1;
                    }
                    break;
                default:
                    source.getChars(t.start, t.end, out, t.start);
                    break;
            }
        }
        return new String(out);
    }
}
