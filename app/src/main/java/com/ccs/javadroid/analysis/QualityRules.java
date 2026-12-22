package com.ccs.javadroid.analysis;

import com.ccs.javadroid.R;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Numbers, logging, repetition, old classes and tests. */
final class QualityRules {

    private static final int MAX_CHAIN = 5;
    private static final int MIN_REPEATED_LENGTH = 20;

    private static final Pattern P_NUMBER = Pattern.compile("(?<![\\w.])0*[1-9]\\d+(?![\\w.])");
    private static final Pattern P_SYSOUT = Pattern.compile("\\bSystem\\.out\\.print");
    private static final Pattern P_SYSERR = Pattern.compile("\\bSystem\\.err\\.print");
    private static final Pattern P_TO_STRING = Pattern.compile("\\+\\s*[\\w.]+\\.toString\\(\\)|\\.toString\\(\\)\\s*\\+");
    private static final Pattern P_INDEX_OF = Pattern.compile("\\.indexOf\\([^()]*\\)\\s*[=!]=\\s*-1");
    private static final Pattern P_LENGTH = Pattern.compile("\\.length\\(\\)\\s*(?:==|>|!=)\\s*0\\b");
    private static final Pattern P_SIZE = Pattern.compile("\\.size\\(\\)\\s*(?:==|>|!=)\\s*0\\b");
    private static final Pattern P_CHAINED_CALL = Pattern.compile("\\)\\s*\\.\\s*\\w+\\s*\\(");
    private static final Pattern P_OLD_CLASS = Pattern.compile("\\bnew\\s+(?:Hashtable|Vector|StringBuffer)\\b");
    private static final Pattern P_SWITCH = Pattern.compile("\\bswitch\\s*\\(");
    private static final Pattern P_DEFAULT = Pattern.compile("\\bdefault\\b");
    private static final Pattern P_LOCAL_VAR = Pattern.compile(
            "^(?:[A-Z][\\w<>\\[\\],]*|int|boolean|byte|char|short|long|float|double|var)\\s+(\\w+)\\s*=");
    private static final Pattern P_CHECKS = Pattern.compile(
            "(?i)assert|verify|expect|should|\\bfail\\s*\\(|\\btimeout\\b|\\bcheck");

    private QualityRules() {}

    static void analyze(JavaText text, String fileName, Findings out) {
        for (int i = 0; i < text.code.length; i++) {
            String code = text.code[i].trim();
            if (code.isEmpty() || code.startsWith("import") || code.startsWith("package")) continue;
            magicNumbers(code, i, out);
            output(code, i, out);
            shorterWays(text, code, i, out);
            chain(code, i, out);
            missingDefault(text, code, i, out);
            finalLocal(text, code, i, out);
        }
        repeatedLines(text, out);
        if (fileName.contains("Test")) testWithoutChecks(text, out);
    }

    private static void magicNumbers(String code, int i, Findings out) {
        if (!hasLongNumber(code) || code.contains("static final") || code.startsWith("@")
                || code.contains("new int[") || code.startsWith("case ")) return;
        Matcher m = P_NUMBER.matcher(code);
        while (m.find()) out.tip(i, R.string.sa_magic_number, m.group());
    }

    /** Two digits in a row: without them there is nothing to start the pattern for. */
    private static boolean hasLongNumber(String line) {
        for (int i = 1; i < line.length(); i++) {
            if (Character.isDigit(line.charAt(i)) && Character.isDigit(line.charAt(i - 1))) return true;
        }
        return false;
    }

    static void output(String code, int i, Findings out) {
        if (code.contains("System.out") && P_SYSOUT.matcher(code).find()) out.tip(i, R.string.sa_system_out);
        if (code.contains("System.err") && P_SYSERR.matcher(code).find()) out.tip(i, R.string.sa_system_err);
        if (code.contains(".printStackTrace()")) out.tip(i, R.string.sa_print_stacktrace);
    }

    private static void shorterWays(JavaText text, String code, int i, Findings out) {
        if (code.contains(".toString()") && code.indexOf('"') >= 0 && P_TO_STRING.matcher(code).find()) {
            out.tip(i, R.string.sa_redundant_tostring);
        }
        if (code.contains(".indexOf(") && P_INDEX_OF.matcher(code).find()) out.tip(i, R.string.sa_indexof_contains);
        if (code.contains(".length()") && P_LENGTH.matcher(code).find()) out.tip(i, R.string.sa_length_zero);
        if (code.contains(".size()") && P_SIZE.matcher(code).find()) out.tip(i, R.string.sa_size_zero);
        if (code.contains("new ") && P_OLD_CLASS.matcher(code).find()) out.tip(i, R.string.sa_hashtable_vector);
        if (code.contains(".keySet()") && code.startsWith("for") && i + 1 < text.code.length
                && text.code[i + 1].contains(".get(")) {
            out.tip(i, R.string.sa_keyset_get);
        }
        if (code.contains(".ordinal()")) out.tip(i, R.string.sa_enum_ordinal);
    }

    private static void chain(String code, int i, Findings out) {
        int calls = 1;
        Matcher m = P_CHAINED_CALL.matcher(code);
        while (m.find()) calls++;
        if (calls > MAX_CHAIN) out.tip(i, R.string.sa_long_chain, calls);
    }

    private static void missingDefault(JavaText text, String code, int i, Findings out) {
        if (!code.contains("switch") || !P_SWITCH.matcher(code).find()) return;
        int end = text.blockEnd(i);
        if (end < 0) return;
        for (int k = i; k <= end; k++) {
            if (text.code[k].contains("default") && P_DEFAULT.matcher(text.code[k]).find()) return;
        }
        out.tip(i, R.string.sa_switch_no_default);
    }

    private static void finalLocal(JavaText text, String code, int i, Findings out) {
        if (!LineShape.mayDeclareLocal(code)) return;
        Matcher m = P_LOCAL_VAR.matcher(code);
        // The declaration is the last to write to it.
        if (m.find() && text.names.lastWrite(m.group(1)) <= i) out.tip(i, R.string.sa_final_local, m.group(1));
    }

    private static void repeatedLines(JavaText text, Findings out) {
        /* Where a line is first met and how many times. */
        Map<String, int[]> seen = new LinkedHashMap<>();
        for (int i = 0; i < text.raw.length; i++) {
            String code = text.code[i].trim();
            if (code.length() < MIN_REPEATED_LENGTH || code.startsWith("import") || code.startsWith("@")) continue;
            String line = text.raw[i].trim();
            int[] at = seen.get(line);
            if (at == null) seen.put(line, new int[]{i, 1});
            else at[1]++;
        }
        for (Map.Entry<String, int[]> e : seen.entrySet()) {
            if (e.getValue()[1] < 3) continue;
            String line = e.getKey();
            out.tip(e.getValue()[0], R.string.sa_duplicate_line, e.getValue()[1],
                    line.substring(0, Math.min(40, line.length())));
        }
    }

    static void testWithoutChecks(JavaText text, Findings out) {
        int first = -1;
        for (int i = 0; i < text.code.length; i++) {
            if (P_CHECKS.matcher(text.code[i]).find()) return;
            if (first < 0 && text.code[i].trim().startsWith("@Test")) first = i;
        }
        if (first >= 0) out.warn(first, R.string.sa_test_no_assert);
    }
}
