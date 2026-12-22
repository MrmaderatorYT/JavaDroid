package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Matches what was typed against a name the way an IDE does.
 *
 * <p>A plain prefix test makes the user type a name from its first letter, in
 * order, and that is the slowest way to reach a long one. This matcher also
 * accepts the initials of the words a name is made of — {@code NPE} for
 * {@code NullPointerException}, {@code sb} for {@code StringBuilder},
 * {@code gN} for {@code getName} — and a word in the middle of a name, so
 * {@code List} finds {@code ArrayList}.</p>
 *
 * <p>Every match carries the positions it used, which is what lets the popup
 * show <em>why</em> an entry is there, and a quality that the ranking uses to
 * keep a name that starts with the typed text above one that merely contains
 * it.</p>
 */
public final class CamelHumpMatcher {

    /** The outcome of one successful match. */
    public static final class Match {
        /** Higher is better; comparable only between matches of one pattern. */
        public final int quality;
        /** True when the match begins at the first character of the name. */
        public final boolean fromStart;
        /** Matched character positions in the name, ascending. */
        public final int[] positions;

        Match(int quality, boolean fromStart, int[] positions) {
            this.quality = quality;
            this.fromStart = fromStart;
            this.positions = positions;
        }
    }

    private static final Match EMPTY = new Match(0, true, new int[0]);

    private final String pattern;
    private final String patternLower;
    private final int letters;

    public CamelHumpMatcher(@NonNull String pattern) {
        this.pattern = pattern;
        this.patternLower = pattern.toLowerCase(java.util.Locale.ROOT);
        int needed = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c < 128) needed |= letter(c);
        }
        this.letters = needed;
    }

    /**
     * Which of the letters a–z a name has, in either case, one bit each.
     *
     * <p>Kept next to names that are matched on every keystroke by the ten
     * thousand: {@link #mayMatch} turns most of them away at once.</p>
     */
    static int letters(@NonNull String name) {
        int found = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            found |= letter(Character.toLowerCase(c));
            // The letters outside ASCII that are equal to one of these but for case.
            if (c >= 128) found |= letter(Character.toLowerCase(Character.toUpperCase(c)));
        }
        return found;
    }

    private static int letter(char c) {
        char lower = c >= 'A' && c <= 'Z' ? (char) (c + 32) : c;
        return lower >= 'a' && lower <= 'z' ? 1 << (lower - 'a') : 0;
    }

    /** False when a name with these {@link #letters} lacks one that was typed. */
    boolean mayMatch(int nameLetters) {
        return (letters & ~nameLetters) == 0;
    }

    @NonNull
    public String pattern() {
        return pattern;
    }

    public boolean isEmpty() {
        return pattern.isEmpty();
    }

    /** Whether the name is exactly what was typed, letter case included. */
    public boolean isExact(@NonNull String name) {
        return name.equals(pattern);
    }

    /** The match of the pattern in {@code name}, or null when there is none. */
    @Nullable
    public Match match(@NonNull String name) {
        int n = pattern.length();
        if (n == 0) return EMPTY;
        int len = name.length();
        if (n > len) return null;

        // 1. The name starts with what was typed. The common case, and the best.
        if (name.regionMatches(true, 0, pattern, 0, n) && capitalsAgree(name)) {
            int quality = 1000;
            if (name.startsWith(pattern)) quality += 100;          // case typed exactly
            if (n == len) quality += 200;                           // the whole name
            quality -= Math.min(90, len - n);                       // shorter names first
            return new Match(quality, true, range(0, n));
        }

        // 2. Initials and word fragments, anchored at the start of the name.
        int[] positions = new int[n];
        if (matchHumps(name, 0, 0, positions, 0)) {
            return new Match(700 + humpBonus(name, positions) - Math.min(90, len - n),
                    true, positions.clone());
        }

        // 3. The same, starting at a later word of the name.
        for (int start = 1; start < len; start++) {
            if (!isHumpStart(name, start)) continue;
            if (!charMatches(name.charAt(start), 0)) continue;
            if (matchHumps(name, start, 0, positions, 0)) {
                int quality = 400 + humpBonus(name, positions) - Math.min(90, len - n)
                        - Math.min(60, start);
                return new Match(quality, false, positions.clone());
            }
        }
        return null;
    }

    /**
     * Whether the capitals typed after the first letter are capitals in the name.
     *
     * <p>{@code gN} is a request for a word starting with N. Without this the
     * prefix test, which ignores case, would hand it {@code gnome}.</p>
     */
    private boolean capitalsAgree(String name) {
        for (int i = 1; i < pattern.length(); i++) {
            char p = pattern.charAt(i);
            if (Character.isUpperCase(p) && name.charAt(i) != p) return false;
        }
        return true;
    }

    /**
     * Matches pattern[pi..] against name[ni..].
     *
     * <p>A pattern character either continues the fragment that is being
     * matched, or begins a new one — and a new one may only begin where a word
     * of the name begins. That one rule is what stops {@code sb} from matching
     * every name that happens to contain an {@code s} and later a {@code b}.</p>
     */
    private boolean matchHumps(String name, int ni, int pi, int[] out, int depth) {
        int n = pattern.length();
        int len = name.length();
        if (pi == n) return true;
        if (ni >= len || depth > 64) return false;

        // Continue the current fragment as far as it goes, then try to start the
        // next fragment at each later word. Longest continuation first, so that
        // "getN" prefers get+N over g+e+t+N spread across words.
        int run = 0;
        while (pi + run < n && ni + run < len && charMatches(name.charAt(ni + run), pi + run)
                && (run == 0 || !startsNewWordByCase(name, ni + run, pi + run))) {
            run++;
        }
        for (int take = run; take >= 1; take--) {
            for (int k = 0; k < take; k++) out[pi + k] = ni + k;
            int nextPi = pi + take;
            if (nextPi == n) return true;
            for (int next = ni + take; next < len; next++) {
                if (!isHumpStart(name, next)) continue;
                if (!charMatches(name.charAt(next), nextPi)) continue;
                if (matchHumps(name, next, nextPi, out, depth + 1)) return true;
            }
        }
        return false;
    }

    /**
     * An upper-case letter in the pattern, past the first, asks for a new word.
     *
     * <p>Typing {@code gN} means "g…, then a word starting with N"; letting the
     * N continue a lower-case run would match {@code gnome}, which nobody
     * typing a capital meant.</p>
     */
    private boolean startsNewWordByCase(String name, int ni, int pi) {
        return Character.isUpperCase(pattern.charAt(pi)) && !isHumpStart(name, ni);
    }

    private boolean charMatches(char nameChar, int pi) {
        char p = pattern.charAt(pi);
        if (p == nameChar) return true;
        return Character.toLowerCase(nameChar) == patternLower.charAt(pi);
    }

    /** Where a word of the name begins: a capital, a digit run, or after {@code _}. */
    static boolean isHumpStart(String name, int i) {
        if (i == 0) return true;
        char c = name.charAt(i);
        char prev = name.charAt(i - 1);
        if (prev == '_' || prev == '$') return c != '_' && c != '$';
        if (Character.isUpperCase(c)) {
            // "URLReader": U starts a word, R and L do not, the second R does.
            if (!Character.isUpperCase(prev)) return true;
            return i + 1 < name.length() && Character.isLowerCase(name.charAt(i + 1));
        }
        if (Character.isDigit(c)) return !Character.isDigit(prev);
        return false;
    }

    /** Rewards matches that use few fragments and the right letter case. */
    private int humpBonus(String name, int[] positions) {
        int fragments = 1;
        int caseHits = 0;
        for (int i = 0; i < positions.length; i++) {
            if (i > 0 && positions[i] != positions[i - 1] + 1) fragments++;
            if (name.charAt(positions[i]) == pattern.charAt(i)) caseHits++;
        }
        return 150 - Math.min(150, (fragments - 1) * 30) + Math.min(100, caseHits * 10);
    }

    private static int[] range(int from, int count) {
        int[] out = new int[count];
        for (int i = 0; i < count; i++) out[i] = from + i;
        return out;
    }
}
