package com.ccs.javadroid.analysis;

import com.ccs.javadroid.R;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Layout, naming and documentation. */
final class StyleRules {

    private static final int MAX_LINE_LENGTH = 160;

    private static final Pattern P_MARKER = Pattern.compile("\\b(TODO|FIXME|HACK|XXX)\\b");
    private static final Pattern P_COMMENTED_CODE = Pattern.compile("^//\\s*(?:[\\w@]|\\}).*(?:;|\\{|\\))\\s*$");
    private static final Pattern P_HOME_PATH = Pattern.compile("\"(?:/home/|/Users/|[A-Z]:\\\\\\\\)");
    private static final Pattern P_IP_ADDRESS = Pattern.compile(
            "\"[^\"]*(?<![\\d.])(?!127\\.0\\.0\\.1|0\\.0\\.0\\.0)\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\d.])");
    private static final Pattern P_CONTROL = Pattern.compile("^(?:\\}\\s*)?(?:if|for|while|else)\\b");
    private static final Pattern P_CONSTANT = Pattern.compile(
            "\\bstatic\\s+final\\s+[\\w.]+(?:\\[\\])*\\s+(\\w+)\\s*=");
    private static final Pattern P_CONSTANT_NAME = Pattern.compile("[A-Z_][A-Z0-9_]*|serialVersionUID");
    private static final Pattern P_THIS_FIELD = Pattern.compile("^this\\.(\\w+)\\s*=(.*)$");
    private static final Pattern P_BOOLEAN_LITERAL = Pattern.compile("[=!]=\\s*(?:true|false)\\b");
    private static final Pattern P_CLASS_DECL = Pattern.compile("\\b(?:class|interface|enum)\\s+\\w+");
    private static final Pattern P_VAR_DECL = Pattern.compile(
            "^(?:private\\s+|protected\\s+|public\\s+)?(?:static\\s+)?(?:final\\s+)?"
            + "[A-Z][\\w<>\\[\\],]*\\s+([a-z])\\s*[=;]");
    private static final Pattern P_BOOLEAN = Pattern.compile("\\bboolean\\s+(\\w+)\\s*=");
    private static final String[] BOOLEAN_PREFIXES = {
            "is", "has", "can", "should", "was", "will", "use", "enable", "disable", "flag"};

    private StyleRules() {}

    static void analyze(JavaText text, Findings out) {
        for (int i = 0; i < text.raw.length; i++) {
            String line = text.raw[i];
            String code = text.code[i].trim();
            layout(line, i, out);
            comment(line, code, i, out);
            if (code.isEmpty()) continue;
            literals(line, code, i, out);
            statement(text, code, i, out);
            naming(code, i, out);
        }
    }

    static void layout(String line, int i, Findings out) {
        if (line.length() > MAX_LINE_LENGTH) out.tip(i, R.string.sa_long_line, MAX_LINE_LENGTH, line.length());
        if (line.endsWith(" ")) out.tip(i, R.string.sa_trailing_space);
        if (line.indexOf('\t') >= 0 && line.contains("    ")) out.tip(i, R.string.sa_mixed_tabs);
    }

    static void comment(String line, String code, int i, Findings out) {
        if (line.indexOf('/') < 0 && line.indexOf('*') < 0) return;
        // The notes have a panel of their own, so here they are no more than a mention.
        Matcher marker = P_MARKER.matcher(line);
        if (marker.find() && !P_MARKER.matcher(code).find() && code.indexOf('"') < 0) {
            switch (marker.group(1)) {
                case "TODO": out.tip(i, R.string.sa_todo); break;
                case "FIXME": out.tip(i, R.string.sa_fixme); break;
                case "HACK": out.tip(i, R.string.sa_hack); break;
                default: out.tip(i, R.string.sa_xxx); break;
            }
        }
        if (line.contains("//noinspection") || line.contains("// noinspection")) out.tip(i, R.string.sa_noinspection);
        if (code.isEmpty() && P_COMMENTED_CODE.matcher(line.trim()).find()
                && (line.indexOf(';') >= 0 || line.indexOf('{') >= 0)) {
            out.tip(i, R.string.sa_commented_code);
        }
    }

    static void literals(String line, String code, int i, Findings out) {
        if (code.indexOf('"') < 0) return;
        if (P_HOME_PATH.matcher(line).find()) out.warn(i, R.string.sa_hardcoded_path);
        // Numbers of the same look that are compared with, such as "2.5.4.5", are not addresses.
        if (!code.startsWith("case ") && P_IP_ADDRESS.matcher(line).find()) out.warn(i, R.string.sa_hardcoded_ip);
        if (code.contains("\"\" +") || code.contains("+ \"\"")) out.tip(i, R.string.sa_empty_string_concat);
        if (line.contains("@SuppressWarnings(\"all\")")) out.tip(i, R.string.sa_suppress_all);
    }

    private static void statement(JavaText text, String code, int i, Findings out) {
        if (code.startsWith("import")) {
            if (code.endsWith(".*;")) out.tip(i, R.string.sa_wildcard_import);
            return;
        }
        if (code.contains("System.exit(")) out.tip(i, R.string.sa_system_exit);

        if (P_CONTROL.matcher(code).find()) {
            String raw = text.raw[i].trim();
            if (raw.endsWith("{}")) {
                out.warn(i, R.string.sa_empty_block, code.replaceAll("^\\W*(\\w+).*$", "$1"));
            }
            if (code.endsWith(")") && balanced(code) && i + 1 < text.code.length
                    && !text.code[i + 1].trim().startsWith("{")) {
                out.tip(i, R.string.sa_one_line_block);
            }
        } else if (count(code, ';') > 2) {
            out.tip(i, R.string.sa_multiple_statements);
        }
        if (code.length() > 100 && code.indexOf('?') >= 0 && code.indexOf(':') >= 0) {
            out.tip(i, R.string.sa_long_ternary);
        }
        // On a line of its own it may still end a chain of calls; after another it cannot.
        if (code.equals(";") && i > 0 && text.code[i - 1].trim().endsWith(";")) {
            out.tip(i, R.string.sa_unnecessary_semicolon);
        }
        Matcher field = P_THIS_FIELD.matcher(code);
        // `this.name = name` needs the word: without it the parameter is assigned to itself.
        if (field.find() && !Pattern.compile("\\b" + field.group(1) + "\\b").matcher(field.group(2)).find()) {
            out.tip(i, R.string.sa_redundant_this);
        }
        if (P_BOOLEAN_LITERAL.matcher(code).find()) out.tip(i, R.string.sa_bool_true_false);
        if (code.contains("public ") && LineShape.mayDeclareClass(code) && P_CLASS_DECL.matcher(code).find()
                && !Preceding.of(text, i).documented) {
            out.tip(i, R.string.sa_missing_class_javadoc);
        }
    }

    private static void naming(String code, int i, Findings out) {
        if (code.contains("static final ")) {
            Matcher m = P_CONSTANT.matcher(code);
            if (m.find() && !P_CONSTANT_NAME.matcher(m.group(1)).matches()) {
                out.tip(i, R.string.sa_constant_naming, m.group(1));
            }
        }
        if (LineShape.hasOneLetterName(code)) {
            Matcher m = P_VAR_DECL.matcher(code);
            if (m.find() && "ije".indexOf(m.group(1)) < 0) out.tip(i, R.string.sa_single_char_var, m.group(1));
        }
        if (code.contains("boolean ")) {
            Matcher m = P_BOOLEAN.matcher(code);
            if (m.find()) {
                for (String prefix : BOOLEAN_PREFIXES) {
                    if (m.group(1).startsWith(prefix)) return;
                }
                out.tip(i, R.string.sa_bool_naming, m.group(1));
            }
        }
    }

    private static boolean balanced(String code) {
        return count(code, '(') == count(code, ')');
    }

    private static int count(String s, char wanted) {
        int n = 0;
        for (int at = s.indexOf(wanted); at >= 0; at = s.indexOf(wanted, at + 1)) n++;
        return n;
    }
}
