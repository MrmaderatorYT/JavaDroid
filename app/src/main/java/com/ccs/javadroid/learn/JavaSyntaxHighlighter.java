package com.ccs.javadroid.learn;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.SyntaxSlot;
import com.ccs.javadroid.util.languages.WordRoles;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Простий регекс-підсвічувач Java-коду у Spannable.
 * Легкий (без лексера), 0 нових залежностей; кольори з активної теми.
 */
final class JavaSyntaxHighlighter {

    private static final Set<String> KEYWORDS = new HashSet<>();
    private static final Set<String> PRIMITIVES = new HashSet<>();
    static {
        String k = "abstract,assert,break,case,catch,class,const,continue,default,do,else,enum,"
                + "extends,final,finally,for,goto,if,implements,import,instanceof,interface,"
                + "native,new,package,private,protected,public,return,static,strictfp,super,"
                + "switch,synchronized,this,throw,throws,transient,try,void,volatile,while,"
                + "true,false,null,var,record,yield,sealed,non-sealed,permits,when";
        for (String s : k.split(",")) KEYWORDS.add(s.trim());
        String t = "boolean,byte,char,double,float,int,long,short,void";
        for (String s : t.split(",")) PRIMITIVES.add(s.trim());
    }

    /**
     * One pass over the code, so that a keyword inside a string or a comment
     * stays part of that string or comment.
     */
    private static final Pattern TOKEN = Pattern.compile(
            "(//[^\\n]*|/\\*[\\s\\S]*?(?:\\*/|$))"
            + "|(\"\"\"[\\s\\S]*?(?:\"\"\"|$)|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\u+[0-9a-fA-F]{4}|\\\\.|[^'\\\\\\n])[^'\\n]?'?)"
            + "|(@[A-Za-z_][A-Za-z0-9_]*)"
            + "|(\\b\\d[0-9a-zA-Z_]*(?:\\.\\d[0-9a-zA-Z_]*)?)"
            + "|(\\bnon-sealed\\b|[\\p{L}_$][\\p{L}\\d_$]*)");

    private JavaSyntaxHighlighter() {}

    static SpannableString highlight(String code, AppTheme theme) {
        SpannableString ss = new SpannableString(code == null ? "" : code);
        if (code == null || code.isEmpty() || theme == null) return ss;

        Matcher m = TOKEN.matcher(code);
        while (m.find()) {
            int color;
            if (m.group(1) != null) color = theme.syntax(SyntaxSlot.COMMENT);
            else if (m.group(2) != null) color = theme.syntax(SyntaxSlot.STRING);
            else if (m.group(3) != null) color = theme.syntax(SyntaxSlot.ANNOTATION);
            else if (m.group(4) != null) color = theme.syntax(SyntaxSlot.NUMBER);
            else {
                String word = m.group();
                if (KEYWORDS.contains(word)) color = theme.syntax(SyntaxSlot.KEYWORD);
                else if (PRIMITIVES.contains(word)) color = theme.syntax(SyntaxSlot.KEYWORD);
                else {
                    // The same rules as the editor's languages, so that a sample
                    // in a lesson looks like the code it is teaching to write.
                    SyntaxSlot slot = WordRoles.of(code, m.start(), m.end(), true);
                    if (slot == null) continue;
                    color = theme.syntax(slot);
                }
            }
            ss.setSpan(new ForegroundColorSpan(color), m.start(), m.end(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return ss;
    }
}
