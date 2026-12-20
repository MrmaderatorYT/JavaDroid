package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Kotlin's abbreviations that expand into code: live templates typed on their
 * own, and postfix templates typed after an expression.
 *
 * <p>The abbreviations are IntelliJ IDEA's for Kotlin, so that {@code main},
 * {@code sout}, {@code ifn} and {@code .val} do here what anyone coming from
 * the desktop expects. Bodies are snippets: {@code ${1:name}} is a tab stop,
 * {@code $0} is where the caret ends up, and a dollar sign that is meant
 * literally — Kotlin's string templates are full of them — is escaped.</p>
 */
final class KotlinTemplates {

    /** Where a live template makes sense. */
    enum Place { TOP_LEVEL, CLASS_BODY, STATEMENT }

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

    private static final String FUN = "fun ${1:name}($2) {\n    $0\n}";
    private static final String FUN0 = "fun ${1:name}() {\n    $0\n}";
    private static final String FUN1 = "fun ${1:name}(${2:arg}: ${3:Any}) {\n    $0\n}";
    private static final String FUN2 =
            "fun ${1:name}(${2:arg1}: ${3:Any}, ${4:arg2}: ${5:Any}) {\n    $0\n}";
    private static final String EXFUN = "fun ${1:Any}.${2:name}($3) {\n    $0\n}";
    private static final String EXVAL = "val ${1:Any}.${2:name}: ${3:Any}\n    get() = $0";
    private static final String LOOP = "for (${1:item} in ${2:items}) {\n    $0\n}";

    static final Live[] LIVE = {
            new Live("main", "fun main() {\n    $0\n}", "main() function", Place.TOP_LEVEL),
            new Live("maina", "fun main(args: Array<String>) {\n    $0\n}",
                    "main() function with arguments", Place.TOP_LEVEL),
            new Live("psvm", "fun main(args: Array<String>) {\n    $0\n}",
                    "main() function with arguments", Place.TOP_LEVEL),
            new Live("fun", FUN, "Function", Place.TOP_LEVEL),
            new Live("fun0", FUN0, "Function with no parameters", Place.TOP_LEVEL),
            new Live("fun1", FUN1, "Function with one parameter", Place.TOP_LEVEL),
            new Live("fun2", FUN2, "Function with two parameters", Place.TOP_LEVEL),
            new Live("void", FUN, "Function returning nothing", Place.TOP_LEVEL),
            new Live("exfun", EXFUN, "Extension function", Place.TOP_LEVEL),
            new Live("exval", EXVAL, "Extension read-only property", Place.TOP_LEVEL),
            new Live("iface", "interface ${1:Name} {\n    $0\n}", "Interface", Place.TOP_LEVEL),
            new Live("singleton", "object ${1:Name} {\n    $0\n}", "Singleton object", Place.TOP_LEVEL),
            new Live("enum", "enum class ${1:Name} {\n    $0\n}", "Enum class", Place.TOP_LEVEL),
            new Live("data", "data class ${1:Name}(val ${2:value}: ${3:Any})$0", "Data class",
                    Place.TOP_LEVEL),

            new Live("fun", FUN, "Function", Place.CLASS_BODY),
            new Live("fun0", FUN0, "Function with no parameters", Place.CLASS_BODY),
            new Live("fun1", FUN1, "Function with one parameter", Place.CLASS_BODY),
            new Live("fun2", FUN2, "Function with two parameters", Place.CLASS_BODY),
            new Live("void", FUN, "Function returning nothing", Place.CLASS_BODY),
            new Live("main", "@JvmStatic\nfun main(args: Array<String>) {\n    $0\n}",
                    "main() in an object", Place.CLASS_BODY),
            new Live("psvm", "@JvmStatic\nfun main(args: Array<String>) {\n    $0\n}",
                    "main() in an object", Place.CLASS_BODY),
            new Live("comp", "companion object {\n    $0\n}", "Companion object", Place.CLASS_BODY),
            new Live("lazy", "val ${1:name} by lazy { $0 }", "Lazily computed property",
                    Place.CLASS_BODY),
            new Live("tostr", "override fun toString(): String {\n    return \"$0\"\n}",
                    "toString()", Place.CLASS_BODY),

            new Live("sout", "println($0)", "Prints a line", Place.STATEMENT),
            new Live("soutv", "println(\"${1:value} = \\${${1:value}\\}\")$0",
                    "Prints a value with its name", Place.STATEMENT),
            new Live("soutf", "print(String.format(\"$1\"$2))$0", "Formatted print", Place.STATEMENT),
            new Live("serr", "System.err.println($0)", "Prints to System.err", Place.STATEMENT),
            new Live("fori", "for (${1:i} in 0 until ${2:count}) {\n    $0\n}", "Indexed loop",
                    Place.STATEMENT),
            new Live("forr", "for (${1:i} in ${2:count} - 1 downTo 0) {\n    $0\n}",
                    "Reverse indexed loop", Place.STATEMENT),
            new Live("iter", LOOP, "Iterates a collection", Place.STATEMENT),
            new Live("for", LOOP, "Iterates a collection", Place.STATEMENT),
            new Live("foreach", LOOP, "Iterates a collection", Place.STATEMENT),
            new Live("ifn", "if (${1:value} == null) {\n    $0\n}", "if null", Place.STATEMENT),
            new Live("inn", "if (${1:value} != null) {\n    $0\n}", "if not null", Place.STATEMENT),
            new Live("ife", "if ($1) {\n    $2\n} else {\n    $0\n}", "if-else", Place.STATEMENT),
            new Live("try", "try {\n    $1\n} catch (${2:e}: ${3:Exception}) {\n    $0\n}",
                    "try-catch", Place.STATEMENT),
            new Live("tryf", "try {\n    $1\n} finally {\n    $0\n}", "try-finally", Place.STATEMENT),
            new Live("when", "when (${1:value}) {\n    ${2:condition} -> $3\n    else -> $0\n}",
                    "when with an else branch", Place.STATEMENT),
            new Live("todo", "TODO(\"${1:Not yet implemented}\")$0", "Marks unfinished code",
                    Place.STATEMENT),
            new Live("anonymous", "object : ${1:Type} {\n    $0\n}", "Anonymous object",
                    Place.STATEMENT),
            new Live("closure", "{ ${1:x} -> $0 }", "Lambda", Place.STATEMENT),
            new Live("sleep", "Thread.sleep(${1:1000})$0", "Thread.sleep", Place.STATEMENT),
    };

    private KotlinTemplates() {}

    /**
     * The postfix templates that apply to an expression.
     *
     * @param expression the receiver, as written
     * @param type       its type when known, null otherwise
     * @param iterable   a {@code for} loop can run over it
     * @param indexed    it has {@code indices}
     */
    @NonNull
    static List<Templates.Postfix> postfix(@NonNull String expression, @Nullable String type,
                                           boolean iterable, boolean indexed) {
        List<Templates.Postfix> out = new ArrayList<>();
        String e = Templates.escape(expression);
        String bare = type == null ? "" : KotlinTypes.stripNullable(type);
        boolean nullable = type != null && type.trim().endsWith("?");
        boolean bool = bare.equals("Boolean");
        boolean primitive = !nullable && isPrimitive(bare);
        List<String> names = names(type);
        String name = names.isEmpty() ? "value" : names.get(0);
        if (name.equals(expression)) name = "value";

        out.add(new Templates.Postfix("val", "val ${1:" + name + "} = " + e + "$0",
                "Introduces a read-only variable"));
        out.add(new Templates.Postfix("var", "var ${1:" + name + "} = " + e + "$0",
                "Introduces a variable"));
        if (bool) {
            out.add(new Templates.Postfix("if", "if (" + e + ") {\n    $0\n}", "if (expr)"));
            out.add(new Templates.Postfix("else", "if (" + negate(e) + ") {\n    $0\n}", "if (!expr)"));
            out.add(new Templates.Postfix("not", negate(e) + "$0", "!expr"));
            out.add(new Templates.Postfix("while", "while (" + e + ") {\n    $0\n}", "while (expr)"));
        }
        if (!primitive) {
            out.add(new Templates.Postfix("null", "if (" + e + " == null) {\n    $0\n}",
                    "if (expr == null)"));
            out.add(new Templates.Postfix("nn", "if (" + e + " != null) {\n    $0\n}",
                    "if (expr != null)"));
            out.add(new Templates.Postfix("notnull", "if (" + e + " != null) {\n    $0\n}",
                    "if (expr != null)"));
        }
        if (iterable) {
            String loop = "for (${1:item} in " + e + ") {\n    $0\n}";
            out.add(new Templates.Postfix("for", loop, "for (item in expr)"));
            out.add(new Templates.Postfix("iter", loop, "for (item in expr)"));
        }
        if (indexed) {
            out.add(new Templates.Postfix("fori", "for (${1:i} in " + e + ".indices) {\n    $0\n}",
                    "for (i in expr.indices)"));
        } else if (bare.equals("Int") || bare.equals("Long")) {
            out.add(new Templates.Postfix("fori", "for (${1:i} in 0 until " + e + ") {\n    $0\n}",
                    "for (i in 0 until expr)"));
        }
        out.add(new Templates.Postfix("sout", "println(" + e + ")$0", "println(expr)"));
        out.add(new Templates.Postfix("return", "return " + e + "$0", "return expr"));
        out.add(new Templates.Postfix("par", "(" + e + ")$0", "(expr)"));
        out.add(new Templates.Postfix("arg", "$1(" + e + ")$0", "call(expr)"));
        out.add(new Templates.Postfix("when", "when (" + e + ") {\n    $1 -> $0\n}", "when (expr)"));
        out.add(new Templates.Postfix("with", "with(" + e + ") {\n    $0\n}", "with(expr)"));
        out.add(new Templates.Postfix("try", "try {\n    " + e
                + "\n} catch (${1:e}: ${2:Exception}) {\n    $0\n}", "try { expr } catch"));
        if (isThrowableName(bare)) {
            out.add(new Templates.Postfix("throw", "throw " + e + "$0", "throw expr"));
        }
        return out;
    }

    /**
     * Names a variable of this Kotlin type could have. {@link NameSuggester}
     * speaks Java, so the type is put in its terms first: there {@code Int}
     * is a class called Int, and a mutable list is no list at all.
     */
    @NonNull
    static List<String> names(@Nullable String kotlinType) {
        if (kotlinType == null) return new ArrayList<>();
        String type = KotlinTypes.stripNullable(kotlinType);
        if (type.isEmpty() || KotlinTypes.isFunctionType(type)) return new ArrayList<>();
        String base = Types.simpleName(Types.erasure(type));
        String rest = type.indexOf('<') >= 0 ? type.substring(type.indexOf('<')) : "";
        switch (base) {
            case "Int": return NameSuggester.suggest("int");
            case "Long": return NameSuggester.suggest("long");
            case "Boolean": return NameSuggester.suggest("boolean");
            case "Char": return NameSuggester.suggest("char");
            case "Double": return NameSuggester.suggest("double");
            case "Float": return NameSuggester.suggest("float");
            case "MutableList": return NameSuggester.suggest("List" + rest);
            case "MutableSet": return NameSuggester.suggest("Set" + rest);
            case "MutableMap": return NameSuggester.suggest("Map" + rest);
            case "Array": return NameSuggester.suggest("List" + rest);
            default: return NameSuggester.suggest(base + rest);
        }
    }

    private static boolean isPrimitive(String type) {
        switch (type) {
            case "Int": case "Long": case "Short": case "Byte": case "Char": case "Float":
            case "Double": case "Boolean": case "Unit":
                return true;
            default:
                return false;
        }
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
}
