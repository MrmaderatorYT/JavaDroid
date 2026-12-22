package com.ccs.javadroid.analysis;

import com.ccs.javadroid.R;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Comparisons, exceptions, threads and resources. */
final class SafetyRules {

    /** The texts are blank in the code, so a quote next to the operator is a literal's own. */
    private static final Pattern P_STRING_EQ = Pattern.compile("[=!]=\\s*\"|\"\\s*[=!]=");
    private static final Pattern P_FLOAT_EQ = Pattern.compile(
            "[=!]=\\s*-?\\d+\\.\\d|(?<![\\w.])\\d+\\.\\d+[fFdD]?\\s*[=!]=");
    private static final Pattern P_BROAD_CATCH = Pattern.compile(
            "catch\\s*\\(\\s*(?:final\\s+)?(?:Throwable|Exception)\\s+\\w+\\s*\\)");
    private static final Pattern P_BROAD_THROWS = Pattern.compile(
            "\\bthrows\\s+(?:[\\w.]+\\s*,\\s*)*(?:Exception|Throwable)\\b");
    private static final Pattern P_CATCH = Pattern.compile("catch\\s*\\([^)]*?(\\w+)\\s*\\)\\s*\\{\\s*(\\}?)");
    /** The names by which a handler says that nothing is to be done. */
    private static final Pattern P_IGNORED = Pattern.compile("(?i)ignore.*|expected.*|unused|_");
    private static final Pattern P_STATIC_COLLECTION = Pattern.compile(
            "\\bstatic\\s+(?:volatile\\s+)?(?:List|Map|Set|ArrayList|HashMap|HashSet|LinkedList)"
            + "(?:" + MethodLine.GENERIC + ")?\\s+\\w+\\s*[=;]");
    private static final Pattern P_STATIC_DATE_FORMAT = Pattern.compile(
            "\\bstatic\\s+(?:final\\s+)?SimpleDateFormat\\s+\\w+\\s*[=;]");
    private static final Pattern P_RESOURCE = Pattern.compile(
            "\\bnew\\s+(?:FileInputStream|FileOutputStream|FileReader|FileWriter|Socket|ServerSocket)\\s*\\("
            + "|\\bDriverManager\\.getConnection\\s*\\(");
    private static final Pattern P_ASSIGNED = Pattern.compile("(\\w+)\\s*=[^=]");

    private SafetyRules() {}

    static void analyze(JavaText text, Findings out) {
        for (int i = 0; i < text.code.length; i++) {
            String code = text.code[i];
            if (code.trim().isEmpty()) continue;
            comparisons(code, i, out);
            exceptions(text, code, i, out);
            shared(code, i, out);
            resource(text, code, i, out);
            if (code.contains("new Date()") || code.contains("Calendar.getInstance()")) {
                out.tip(i, R.string.sa_java_util_date);
            }
            if (code.contains("Math.random()")) out.tip(i, R.string.sa_math_random);
            if (code.contains("Runtime.getRuntime().exec(") || code.contains("new ProcessBuilder(")) {
                out.tip(i, R.string.sa_runtime_exec);
            }
            if (code.contains("protected void finalize()")) out.warn(i, R.string.sa_finalize);
        }
    }

    private static void comparisons(String code, int i, Findings out) {
        if (code.contains("==") || code.contains("!=")) {
            if (code.indexOf('"') >= 0 && P_STRING_EQ.matcher(code).find()) out.warn(i, R.string.sa_string_equals);
        }
        floatEquals(code, i, out);
    }

    static void floatEquals(String code, int i, Findings out) {
        if (code.indexOf('.') >= 0 && (code.contains("==") || code.contains("!="))
                && P_FLOAT_EQ.matcher(code).find()) out.warn(i, R.string.sa_double_float_eq);
    }

    private static void exceptions(JavaText text, String code, int i, Findings out) {
        handler(text, code, i, P_CATCH, P_BROAD_CATCH, out);
        if (code.contains("throws") && P_BROAD_THROWS.matcher(code).find()) {
            out.tip(i, R.string.sa_catch_throwable);
        }
    }

    /** @param empty finds the exception's name and, when it is on the same line, the brace that ends the block */
    static void handler(JavaText text, String code, int i, Pattern empty, Pattern broad, Findings out) {
        if (!code.contains("catch")) return;
        if (broad.matcher(code).find()) out.tip(i, R.string.sa_catch_throwable);
        // As written, comments included: one that explains why is reason enough.
        Matcher m = empty.matcher(text.raw[i]);
        if (empty.matcher(code).find() && m.find() && !P_IGNORED.matcher(m.group(1)).matches()) {
            boolean closedBelow = m.end() == text.raw[i].trim().length() + indent(text.raw[i])
                    && i + 1 < text.raw.length && text.raw[i + 1].trim().startsWith("}");
            if (!m.group(2).isEmpty() || closedBelow) out.warn(i, R.string.sa_empty_catch);
        }
    }

    private static int indent(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) <= ' ') i++;
        return i;
    }

    private static void shared(String code, int i, Findings out) {
        if (code.contains("SimpleDateFormat")) {
            if (P_STATIC_DATE_FORMAT.matcher(code).find()) out.warn(i, R.string.sa_simple_date_format_static);
            else if (code.contains("new SimpleDateFormat")) out.tip(i, R.string.sa_simple_date_format);
        }
        if (code.contains("static") && P_STATIC_COLLECTION.matcher(code).find()) {
            out.warn(i, R.string.sa_mutable_static);
        }
    }

    /** Something to be closed that neither a try, nor a call of close(), nor the caller will. */
    private static void resource(JavaText text, String code, int i, Findings out) {
        if (!code.contains("new ") && !code.contains("getConnection")) return;
        Matcher m = P_RESOURCE.matcher(code);
        if (!m.find()) return;
        String upToHere = text.statementUpTo(i);
        String before = upToHere.substring(0, upToHere.length() - code.trim().length() - 1);
        // One warning for a reader around a stream, not one for each.
        if (P_RESOURCE.matcher(before).find()) return;
        if (upToHere.matches("^(?:.*\\W)?(?:try\\s*\\(|return\\b).*")) return;

        String opening = before + code.substring(0, m.start());
        Matcher assigned = P_ASSIGNED.matcher(opening + " ");
        if (assigned.find() && isClosed(text, assigned.group(1), i)) return;
        if (m.group().contains("Socket")) out.warn(i, R.string.sa_socket_leak);
        else if (m.group().contains("getConnection")) out.warn(i, R.string.sa_connection_leak);
        else out.warn(i, R.string.sa_resource_leak);
    }

    /** Closed by name, handed to a later {@code try (…)}, returned, or wrapped in something that is. */
    private static boolean isClosed(JavaText text, String name, int from) {
        Pattern release = Pattern.compile("\\b" + name + "\\s*\\.\\s*close\\s*\\(|\\breturn\\s+" + name
                + "\\b|\\btry\\s*\\(.*\\b" + name + "\\b|\\bnew\\s+\\w+\\s*\\([^;]*\\b" + name + "\\b"
                + "|\\bclose\\w*\\s*\\(\\s*" + name + "\\b");
        for (int i = 0; i < text.code.length; i++) {
            if (i != from && text.code[i].contains(name) && release.matcher(text.code[i]).find()) return true;
        }
        return false;
    }
}
