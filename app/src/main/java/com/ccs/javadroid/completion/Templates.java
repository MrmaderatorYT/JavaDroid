package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Abbreviations that expand into code: live templates typed on their own, and
 * postfix templates typed after an expression.
 *
 * <p>The abbreviations are the ones IntelliJ IDEA ships with, so that
 * {@code sout}, {@code fori}, {@code psvm} and {@code .var} do here what
 * anyone coming from the desktop already expects of them.</p>
 */
final class Templates {

    /** Where a live template makes sense. */
    enum Place { STATEMENT, CLASS_BODY }

    static final class Live {
        final String abbreviation;
        final String body;
        final String description;
        final Place place;

        Live(String abbreviation, String body, String description, Place place) {
            this.abbreviation = abbreviation;
            this.body = body;
            this.description = description;
            this.place = place;
        }
    }

    static final Live[] LIVE = {
            new Live("sout", "System.out.println($0);", "Prints to System.out", Place.STATEMENT),
            new Live("soutv", "System.out.println(\"${1:value} = \" + ${1:value});$0",
                    "Prints a value with its name", Place.STATEMENT),
            new Live("souf", "System.out.printf(\"$1\"$2);$0", "Formatted print", Place.STATEMENT),
            new Live("serr", "System.err.println($0);", "Prints to System.err", Place.STATEMENT),
            new Live("fori", "for (int ${1:i} = 0; ${1:i} < $2; ${1:i}++) {\n    $0\n}",
                    "Indexed loop", Place.STATEMENT),
            new Live("forr", "for (int ${1:i} = $2; ${1:i} >= 0; ${1:i}--) {\n    $0\n}",
                    "Reverse indexed loop", Place.STATEMENT),
            new Live("iter", "for (${1:Object} ${2:item} : ${3:items}) {\n    $0\n}",
                    "Iterates a collection or array", Place.STATEMENT),
            new Live("foreach", "for (${1:Object} ${2:item} : ${3:items}) {\n    $0\n}",
                    "Iterates a collection or array", Place.STATEMENT),
            new Live("itar", "for (int ${1:i} = 0; ${1:i} < ${2:array}.length; ${1:i}++) {\n"
                    + "    ${3:Object} ${4:item} = ${2:array}[${1:i}];\n    $0\n}",
                    "Iterates the elements of an array", Place.STATEMENT),
            new Live("ifn", "if (${1:value} == null) {\n    $0\n}", "if null", Place.STATEMENT),
            new Live("inn", "if (${1:value} != null) {\n    $0\n}", "if not null", Place.STATEMENT),
            new Live("ife", "if ($1) {\n    $2\n} else {\n    $0\n}", "if-else", Place.STATEMENT),
            new Live("thr", "throw new $0", "throw new", Place.STATEMENT),
            new Live("tryc", "try {\n    $1\n} catch (${2:Exception} ${3:e}) {\n    $0\n}",
                    "try-catch", Place.STATEMENT),
            new Live("tryf", "try {\n    $1\n} finally {\n    $0\n}", "try-finally", Place.STATEMENT),
            new Live("trycf", "try {\n    $1\n} catch (${2:Exception} ${3:e}) {\n    $4\n} finally {\n    $0\n}",
                    "try-catch-finally", Place.STATEMENT),
            new Live("tryr", "try ($1) {\n    $0\n}", "try-with-resources", Place.STATEMENT),
            new Live("sleep", "try {\n    Thread.sleep(${1:1000});\n} catch (InterruptedException e) {\n"
                    + "    Thread.currentThread().interrupt();\n}$0", "Thread.sleep", Place.STATEMENT),
            new Live("St", "String ", "String", Place.STATEMENT),

            new Live("psvm", "public static void main(String[] args) {\n    $0\n}",
                    "main() method declaration", Place.CLASS_BODY),
            new Live("main", "public static void main(String[] args) {\n    $0\n}",
                    "main() method declaration", Place.CLASS_BODY),
            new Live("psf", "public static final ", "public static final", Place.CLASS_BODY),
            new Live("psfi", "public static final int ", "public static final int", Place.CLASS_BODY),
            new Live("psfs", "public static final String ", "public static final String", Place.CLASS_BODY),
            new Live("prsf", "private static final ", "private static final", Place.CLASS_BODY),
            new Live("St", "String ", "String", Place.CLASS_BODY),
    };

    /** A postfix template applied to one particular expression. */
    static final class Postfix {
        final String key;
        final String body;
        final String description;

        Postfix(String key, String body, String description) {
            this.key = key;
            this.body = body;
            this.description = description;
        }
    }

    private Templates() {}

    /**
     * The postfix templates that apply to an expression.
     *
     * @param expression the receiver, as written
     * @param type       its type when known, null otherwise
     * @param elementType what iterating over it yields, when it can be iterated
     * @param isTypeName the receiver names a class rather than a value
     */
    @NonNull
    static List<Postfix> postfix(@NonNull String expression, @Nullable String type,
                                 @Nullable String elementType, boolean isTypeName) {
        List<Postfix> out = new ArrayList<>();
        String e = escape(expression);
        if (isTypeName) {
            out.add(new Postfix("new", "new " + e + "($1)$0", "new " + expression + "()"));
            return out;
        }

        boolean primitive = Types.isPrimitive(type);
        boolean bool = "boolean".equals(type) || "java.lang.Boolean".equals(type) || "Boolean".equals(type);
        boolean array = Types.isArray(type);
        String shownType = type == null ? "var" : escape(Types.display(type));
        List<String> names = NameSuggester.suggest(type);
        String name = names.isEmpty() ? "value" : names.get(0);

        out.add(new Postfix("var", "${1:" + shownType + "} ${2:" + name + "} = " + e + ";$0",
                "Introduces a variable"));
        if (bool) {
            out.add(new Postfix("if", "if (" + e + ") {\n    $0\n}", "if (expr)"));
            out.add(new Postfix("else", "if (" + negate(e) + ") {\n    $0\n}", "if (!expr)"));
            out.add(new Postfix("not", negate(e) + "$0", "!expr"));
            out.add(new Postfix("while", "while (" + e + ") {\n    $0\n}", "while (expr)"));
        }
        if (!primitive) {
            out.add(new Postfix("null", "if (" + e + " == null) {\n    $0\n}", "if (expr == null)"));
            out.add(new Postfix("nn", "if (" + e + " != null) {\n    $0\n}", "if (expr != null)"));
            out.add(new Postfix("notnull", "if (" + e + " != null) {\n    $0\n}", "if (expr != null)"));
        }
        if (elementType != null) {
            String itemType = escape(Types.display(elementType));
            List<String> itemNames = NameSuggester.suggest(elementType);
            String item = itemNames.isEmpty() ? "item" : itemNames.get(0);
            if (item.equals(expression)) item = "item";
            String size = array ? e + ".length" : e + ".size()";
            out.add(new Postfix("for", "for (${1:" + itemType + "} ${2:" + item + "} : " + e
                    + ") {\n    $0\n}", "for (T item : expr)"));
            out.add(new Postfix("fori", "for (int ${1:i} = 0; ${1:i} < " + size
                    + "; ${1:i}++) {\n    $0\n}", "for (int i = 0; i < expr.length; i++)"));
            out.add(new Postfix("forr", "for (int ${1:i} = " + size
                    + " - 1; ${1:i} >= 0; ${1:i}--) {\n    $0\n}", "Reverse indexed loop"));
        } else if (isIntegral(type)) {
            out.add(new Postfix("fori", "for (int ${1:i} = 0; ${1:i} < " + e
                    + "; ${1:i}++) {\n    $0\n}", "for (int i = 0; i < expr; i++)"));
            out.add(new Postfix("forr", "for (int ${1:i} = " + e
                    + "; ${1:i} > 0; ${1:i}--) {\n    $0\n}", "Reverse indexed loop"));
        }
        out.add(new Postfix("sout", "System.out.println(" + e + ");$0", "System.out.println(expr)"));
        out.add(new Postfix("serr", "System.err.println(" + e + ");$0", "System.err.println(expr)"));
        out.add(new Postfix("return", "return " + e + ";$0", "return expr"));
        out.add(new Postfix("cast", "((${1:Type}) " + e + ")$0", "((Type) expr)"));
        out.add(new Postfix("par", "(" + e + ")$0", "(expr)"));
        out.add(new Postfix("arg", "$1(" + e + ")$0", "call(expr)"));
        if (!primitive) {
            out.add(new Postfix("opt", "Optional.ofNullable(" + e + ")$0", "Optional.ofNullable(expr)"));
            out.add(new Postfix("synchronized", "synchronized (" + e + ") {\n    $0\n}",
                    "synchronized (expr)"));
        }
        if (type != null && isThrowableName(type)) {
            out.add(new Postfix("throw", "throw " + e + ";$0", "throw expr"));
        }
        out.add(new Postfix("try", "try {\n    " + e + ";\n} catch (${1:Exception} ${2:e}) {\n    $0\n}",
                "try { expr } catch"));
        return out;
    }

    private static boolean isIntegral(@Nullable String type) {
        return "int".equals(type) || "long".equals(type) || "short".equals(type) || "byte".equals(type);
    }

    private static boolean isThrowableName(String type) {
        String simple = Types.simpleName(Types.erasure(type));
        return simple.endsWith("Exception") || simple.endsWith("Error") || simple.equals("Throwable");
    }

    private static String negate(String escaped) {
        boolean simple = true;
        for (int i = 0; i < escaped.length(); i++) {
            char c = escaped.charAt(i);
            if (!(Character.isJavaIdentifierPart(c) || c == '.' || c == '(' || c == ')' || c == '\\')) {
                simple = false;
                break;
            }
        }
        if (escaped.startsWith("!") && simple) return escaped.substring(1);
        return simple ? "!" + escaped : "!(" + escaped + ")";
    }

    /**
     * The body as the editor's snippet engine needs it: a placeholder that
     * appears more than once keeps its default text only where it first
     * appears, and is a bare {@code $1} everywhere else.
     *
     * <p>The usual snippet syntax lets every occurrence repeat the default,
     * {@code for (int ${1:i} = 0; ${1:i} < n; ${1:i}++)}, and the templates are
     * written that way because it reads well. The editor, though, adds each
     * occurrence's default to the one shared placeholder, so three
     * occurrences of {@code i} became {@code iii}.</p>
     */
    @NonNull
    static String forEditor(@NonNull String body) {
        StringBuilder out = new StringBuilder(body.length());
        java.util.Set<String> seen = new java.util.HashSet<>();
        int n = body.length();
        int i = 0;
        while (i < n) {
            char c = body.charAt(i);
            if (c == '\\' && i + 1 < n) {
                out.append(c).append(body.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '$' && i + 2 < n && body.charAt(i + 1) == '{' && Character.isDigit(body.charAt(i + 2))) {
                int j = i + 2;
                while (j < n && Character.isDigit(body.charAt(j))) j++;
                String id = body.substring(i + 2, j);
                int end = closingBrace(body, j);
                if (end < 0) {
                    out.append(body, i, n);
                    break;
                }
                if (body.charAt(j) == ':' && !seen.add(id)) {
                    out.append('$').append(id);
                } else {
                    seen.add(id);
                    String whole = body.substring(i, end + 1);
                    // Placeholders inside this one's default count as having appeared.
                    java.util.regex.Matcher inner = NESTED.matcher(whole.substring(2 + id.length()));
                    while (inner.find()) seen.add(inner.group(1));
                    out.append(whole);
                }
                i = end + 1;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static final java.util.regex.Pattern NESTED = java.util.regex.Pattern.compile("\\$\\{(\\d+):");

    /** Index of the brace that closes a placeholder whose id ends at {@code from}, or -1. */
    private static int closingBrace(String body, int from) {
        int depth = 1;
        for (int i = from; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '$' && i + 1 < body.length() && body.charAt(i + 1) == '{') {
                depth++;
                i++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** Makes literal text safe inside a snippet body. */
    @NonNull
    static String escape(@NonNull String text) {
        StringBuilder sb = new StringBuilder(text.length() + 4);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '$' || c == '}' || c == '\\') sb.append('\\');
            sb.append(c);
        }
        return sb.toString();
    }
}
