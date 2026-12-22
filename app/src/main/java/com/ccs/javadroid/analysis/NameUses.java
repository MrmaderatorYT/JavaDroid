package com.ccs.javadroid.analysis;

import java.util.HashMap;
import java.util.Map;

/**
 * How often every name occurs in the code of a file, and where it is last
 * written to. The file is read once, whatever the number of names asked about.
 */
final class NameUses {

    private static final class Use {
        int count;
        int writes;
        int lastWrite = -1;
    }

    private final Map<String, Use> uses = new HashMap<>();

    /** @param code the lines without comments and texts */
    NameUses(String[] code) {
        for (int i = 0; i < code.length; i++) {
            String line = code[i];
            int n = line.length();
            int k = 0;
            while (k < n) {
                char c = line.charAt(k);
                if (!Character.isJavaIdentifierPart(c)) {
                    k++;
                    continue;
                }
                int start = k;
                while (k < n && Character.isJavaIdentifierPart(line.charAt(k))) k++;
                if (!Character.isJavaIdentifierStart(c)) continue;
                String name = line.substring(start, k);
                Use use = uses.get(name);
                if (use == null) uses.put(name, use = new Use());
                use.count++;
                if (isWrite(line, start, k)) {
                    use.writes++;
                    use.lastWrite = i;
                }
            }
        }
    }

    /** {@code x = 1}, {@code x += 1}, {@code x++}, {@code --x}. */
    private static boolean isWrite(String line, int start, int end) {
        if (line.startsWith("++", start - 2) || line.startsWith("--", start - 2)) return true;
        int i = end;
        while (i < line.length() && Character.isWhitespace(line.charAt(i))) i++;
        if (line.startsWith("++", i) || line.startsWith("--", i)) return true;
        // An element of an array is not the variable, so nothing is looked for past a bracket.
        if (line.startsWith("<<", i)) i += 2;
        else if (line.startsWith(">>>", i)) i += 3;
        else if (line.startsWith(">>", i)) i += 2;
        else if (i < line.length() && "+-*/%&|^".indexOf(line.charAt(i)) >= 0) i++;
        return line.startsWith("=", i) && !line.startsWith("==", i);
    }

    int count(String name) {
        Use use = uses.get(name);
        return use == null ? 0 : use.count;
    }

    /** How often the name is assigned to. */
    int writes(String name) {
        Use use = uses.get(name);
        return use == null ? 0 : use.writes;
    }

    /** Index of the last line that assigns to the name, or -1. */
    int lastWrite(String name) {
        Use use = uses.get(name);
        return use == null ? -1 : use.lastWrite;
    }
}
