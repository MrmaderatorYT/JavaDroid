package com.ccs.javadroid.analysis;

import com.ccs.javadroid.R;

import java.util.regex.Pattern;

/** Lambdas, streams, generics and regular expressions. */
final class ModernRules {

    private static final Pattern P_RAW_TYPE = Pattern.compile(
            "(?<![\\w.])(?<!instanceof )(?:List|Map|Set|ArrayList|HashMap|HashSet|LinkedList)\\s+\\w+\\s*[=;,)]");
    private static final Pattern P_RAW_CAST = Pattern.compile("\\((?:List|Map|Set)\\)\\s*[\\w(]");
    private static final Pattern P_ANONYMOUS = Pattern.compile("\\bnew\\s+(?:[\\w.]+\\.)?(?:Runnable|OnClickListener)\\(\\)");
    private static final Pattern P_MATCHES = Pattern.compile("(?<!Pattern)\\.matches\\(\\s*\"");
    private static final Pattern P_LOOP = Pattern.compile("\\b(?:for|while)\\s*\\(");
    /** The operations that leave a stream waiting for another. */
    private static final Pattern P_STREAM_WAITING = Pattern.compile(
            "\\.(?:filter|map|mapToInt|mapToObj|mapToLong|mapToDouble|flatMap|sorted|distinct|limit|skip|peek)"
            + "\\([^;]*\\)\\s*;\\s*$");
    private static final Pattern P_STREAM_DONE = Pattern.compile(
            "\\.(?:collect|forEach|forEachOrdered|reduce|toList|toArray|count|sum|average|min|max|anyMatch"
            + "|allMatch|noneMatch|findFirst|findAny|iterator|spliterator|summaryStatistics)\\(");
    private static final Pattern P_STREAM_USED = Pattern.compile("(?<![=!<>])=(?!=)|\\breturn\\b|^\\W");

    private ModernRules() {}

    static void analyze(JavaText text, Findings out) {
        for (int i = 0; i < text.code.length; i++) {
            String code = text.code[i];
            if (code.trim().isEmpty()) continue;
            types(code, i, out);
            streams(text, code, i, out);
            longLambda(text, code, i, out);
            if (code.contains("()") && P_ANONYMOUS.matcher(code).find()) out.tip(i, R.string.sa_anonymous_to_lambda);
            if (code.contains("Pattern.compile(") && P_LOOP.matcher(code).find()) {
                out.tip(i, R.string.sa_pattern_compile_loop);
            }
            if (code.contains(".matches(") && P_MATCHES.matcher(code).find()) out.tip(i, R.string.sa_string_matches);
            if (code.contains("@SuppressWarnings(") && text.raw[i].contains("\"unchecked\"")) {
                out.tip(i, R.string.sa_suppress_unchecked);
            }
        }
    }

    private static void types(String code, int i, Findings out) {
        if (!code.contains("List") && !code.contains("Map") && !code.contains("Set")) return;
        if (P_RAW_TYPE.matcher(code).find()) out.warn(i, R.string.sa_raw_type);
        if (P_RAW_CAST.matcher(code).find()) out.warn(i, R.string.sa_raw_type);
    }

    private static void streams(JavaText text, String code, int i, Findings out) {
        if (code.contains(".findFirst().get()")) out.warn(i, R.string.sa_findfirst_get);
        if (code.indexOf(';') < 0 || !P_STREAM_WAITING.matcher(code).find()) return;
        String statement = text.statementUpTo(i).trim();
        if (statement.contains(".stream()") && !P_STREAM_DONE.matcher(statement).find()
                && !P_STREAM_USED.matcher(statement).find()) {
            out.warn(i, R.string.sa_stream_no_terminal);
        }
    }

    private static void longLambda(JavaText text, String code, int i, Findings out) {
        if (!code.contains("->") || !code.trim().endsWith("{")) return;
        if (text.blockEnd(i) - i > 10) out.tip(i, R.string.sa_lambda_long);
    }
}
