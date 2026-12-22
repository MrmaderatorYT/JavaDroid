package com.ccs.javadroid.analysis;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The first line of a method or constructor. */
final class MethodLine {

    /** One nesting level of <...>; spaces inside are fine because > ends it. */
    static final String GENERIC = "<[^<>]*(?:<[^<>]*>[^<>]*)*>";

    // The type must not be a character class that contains \s while the next token
    // is \s+: the two can claim the same spaces, and the engine then tries every
    // split. That did not finish on real Java. Generics keep their spaces here
    // because <...> delimits them, so nothing is ambiguous.
    private static final Pattern DECLARATION = Pattern.compile(
            "^\\s*(?:@[\\w.]+(?:\\([^()]*\\))?\\s+)*"
            + "((?:(?:public|private|protected|static|final|synchronized|abstract"
            + "|native|default|strictfp)\\s+)*)"
            + "(?:" + GENERIC + "\\s*)?"
            + "(?:([\\w.$]+)(?:" + GENERIC + ")?(?:\\[\\])*\\s+)?"
            + "(\\w+)\\s*\\(");

    /** Words that stand before a call or a parenthesis the way a type stands before a name. */
    private static final Set<String> NOT_TYPES = new HashSet<>(Arrays.asList(
            "return", "new", "else", "throw", "case", "assert", "yield", "do", "try", "finally", "record",
            "class", "interface", "enum"));

    final String name;
    final String modifiers;
    final boolean constructor;

    private MethodLine(String name, String modifiers, boolean constructor) {
        this.name = name;
        this.modifiers = modifiers;
        this.constructor = constructor;
    }

    /** What the line declares, or null when it is not the start of a method. */
    static MethodLine of(String code) {
        if (!LineShape.mayDeclareMethod(code)) return null;
        Matcher m = DECLARATION.matcher(code);
        if (!m.find()) return null;
        String type = m.group(2);
        String modifiers = m.group(1);
        // Without a type it is a constructor, but only a modifier tells that from a call.
        if (type == null) return modifiers.isEmpty() ? null : new MethodLine(m.group(3), modifiers, true);
        return NOT_TYPES.contains(type) ? null : new MethodLine(m.group(3), modifiers, false);
    }

    boolean is(String modifier) {
        return modifiers.contains(modifier);
    }
}
