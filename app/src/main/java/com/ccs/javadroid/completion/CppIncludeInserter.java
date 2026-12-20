package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import com.ccs.javadroid.completion.CppLexer.Token;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Works out the {@code #include} a C or C++ suggestion needs, and where in the
 * file it goes.
 *
 * <p>The counterpart of {@link ImportInserter}. A new include joins the
 * includes of its kind — angle brackets with angle brackets, quotes with
 * quotes — in alphabetical place when they are kept sorted and after the last
 * one otherwise. A file with no includes yet gets it below its include guard
 * or {@code #pragma once}, or below the comment it opens with. Like its
 * counterpart this class only reads the source and says what to insert
 * where.</p>
 */
final class CppIncludeInserter {

    private CppIncludeInserter() {}

    /** An include line of the file. */
    private static final class Line {
        final String target;
        /** Offset of the {@code #}. */
        final int start;
        /** Offset just past the line's end of line, or the end of the text. */
        final int next;

        Line(String target, int start, int next) {
            this.target = target;
            this.start = start;
            this.next = next;
        }

        boolean isSystem() {
            return target.startsWith("<");
        }
    }

    /**
     * @param header the header as an include writes it: {@code <vector>} or {@code "util.h"}
     * @return {@link ImportInserter.Plan#NOT_NEEDED} when the file can use the
     *         header already, else {@link ImportInserter.Plan#ADD}; never a conflict,
     *         since including a header twice does no harm
     */
    @NonNull
    static ImportInserter.Plan plan(@NonNull CharSequence source, @NonNull String header) {
        return needed(source, header) ? ImportInserter.Plan.ADD : ImportInserter.Plan.NOT_NEEDED;
    }

    /** Whether the file has to include {@code header} to use what it declares. */
    static boolean needed(@NonNull CharSequence source, @NonNull String header) {
        String wanted = normalize(header);
        if (wanted.length() < 3) return false;
        Set<String> have = new HashSet<>();
        for (Line line : lines(source)) have.add(normalize(line.target));
        if (have.contains(wanted)) return false;
        if (wanted.startsWith("<")) return !CppStdLibrary.available(have, wanted, null);
        return true;
    }

    /** The insertion that includes {@code header}. */
    @NonNull
    static ImportInserter.Edit edit(@NonNull CharSequence source, @NonNull String header) {
        String target = normalize(header);
        String text = "#include " + target + "\n";
        List<Line> lines = lines(source);
        if (lines.isEmpty()) return first(source, text);

        boolean system = target.startsWith("<");
        List<Line> same = new ArrayList<>();
        for (Line line : lines) {
            if (line.isSystem() == system) same.add(line);
        }
        if (same.isEmpty()) {
            // The first of its kind: angle brackets above the project's own, quotes below.
            if (system) {
                Line firstQuoted = lines.get(0);
                return new ImportInserter.Edit(firstQuoted.start, text);
            }
            return after(source, lines.get(lines.size() - 1), text);
        }
        if (sorted(same)) {
            for (Line line : same) {
                if (compare(line.target, target) > 0) return new ImportInserter.Edit(line.start, text);
            }
        }
        return after(source, same.get(same.size() - 1), text);
    }

    private static ImportInserter.Edit after(CharSequence source, Line line, String text) {
        if (line.next >= source.length() && (source.length() == 0
                || source.charAt(source.length() - 1) != '\n')) {
            return new ImportInserter.Edit(source.length(), "\n" + text.substring(0, text.length() - 1));
        }
        return new ImportInserter.Edit(line.next, text);
    }

    /** Where the first include of a file goes. */
    private static ImportInserter.Edit first(CharSequence source, String text) {
        CppLexer.Lexed lexed = CppLexer.lex(source);
        List<Token> tokens = lexed.tokens;
        int at = 0;
        // Below an include guard or a "#pragma once".
        if (!tokens.isEmpty() && tokens.get(0).kind == CppLexer.DIRECTIVE) {
            Token d = tokens.get(0);
            if (d.directive.equals("pragma") && d.text.contains("once")) {
                at = lineEnd(source, d.end);
            } else if (d.directive.equals("ifndef") && tokens.size() > 1
                    && tokens.get(1).kind == CppLexer.DIRECTIVE && tokens.get(1).directive.equals("define")) {
                at = lineEnd(source, tokens.get(1).end);
            }
        }
        if (at == 0) {
            // Below the comment the file opens with, a licence or a description.
            int i = 0;
            for (CppLexer.Comment c : lexed.comments) {
                int j = i;
                while (j < c.start && Character.isWhitespace(source.charAt(j))) j++;
                if (j != c.start) break;
                i = c.end;
            }
            if (i > 0) at = lineEnd(source, i);
        }
        boolean blankAfter = at < source.length() && !blankLineAt(source, at);
        if (at > 0) {
            boolean newline = source.charAt(at - 1) == '\n';
            String prefix = newline ? (blankLineBefore(source, at) ? "" : "\n") : "\n\n";
            return new ImportInserter.Edit(at, prefix + text + (blankAfter ? "\n" : ""));
        }
        return new ImportInserter.Edit(0, text + (blankAfter ? "\n" : ""));
    }

    /** Offset just past the end of the line that {@code from} is on. */
    private static int lineEnd(CharSequence source, int from) {
        int n = source.length();
        int i = Math.min(from, n);
        while (i < n && source.charAt(i) != '\n') i++;
        return i < n ? i + 1 : n;
    }

    private static boolean blankLineAt(CharSequence source, int at) {
        for (int i = at; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\n') return true;
            if (c != ' ' && c != '\t' && c != '\r') return false;
        }
        return true;
    }

    private static boolean blankLineBefore(CharSequence source, int at) {
        // at is the start of a line; the line before it is blank when it holds only spaces.
        int i = at - 2;
        while (i >= 0 && (source.charAt(i) == ' ' || source.charAt(i) == '\t' || source.charAt(i) == '\r')) i--;
        return i >= 0 && source.charAt(i) == '\n';
    }

    private static List<Line> lines(CharSequence source) {
        List<Line> out = new ArrayList<>();
        for (Token tok : CppLexer.lex(source).tokens) {
            if (tok.kind != CppLexer.DIRECTIVE) continue;
            String target = CppLexer.includeTarget(tok);
            if (target == null) continue;
            out.add(new Line(target, tok.start, lineEnd(source, tok.end)));
        }
        return out;
    }

    private static boolean sorted(List<Line> lines) {
        for (int i = 1; i < lines.size(); i++) {
            if (compare(lines.get(i - 1).target, lines.get(i).target) > 0) return false;
        }
        return true;
    }

    private static int compare(String a, String b) {
        return a.compareToIgnoreCase(b);
    }

    /** {@code < vector >} and {@code "./util.h"} as they are best compared and written. */
    private static String normalize(String header) {
        String h = header.trim();
        if (h.length() < 2) return h;
        char open = h.charAt(0);
        char close = h.charAt(h.length() - 1);
        if (!((open == '<' && close == '>') || (open == '"' && close == '"'))) {
            return "<" + h + ">";
        }
        String inner = h.substring(1, h.length() - 1).trim();
        while (inner.startsWith("./")) inner = inner.substring(2);
        return open + inner + close;
    }
}
