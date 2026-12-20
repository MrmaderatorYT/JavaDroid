package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Live templates for C and C++: abbreviations that expand into the code
 * everybody writes the same way.
 *
 * <p>The list depends on the file. {@code cout} is no use in C, a null check
 * compares against {@code NULL} there and {@code nullptr} in C++, and whether
 * {@code std::} has to be written depends on whether the file says
 * {@code using namespace std;} — so the templates are made for one request
 * rather than kept in a table.</p>
 */
final class CppTemplates {

    /** Where a template makes sense; a template may fit several places. */
    static final int STATEMENT = 1;
    static final int TOP_LEVEL = 2;
    static final int CLASS_BODY = 4;
    static final int EXPRESSION = 8;

    static final class Live {
        @NonNull final String abbreviation;
        @NonNull final String body;
        @NonNull final String description;
        final int places;
        /** The header the expansion needs, as an include writes it. */
        @Nullable final String header;

        Live(@NonNull String abbreviation, @NonNull String body, @NonNull String description,
             int places, @Nullable String header) {
            this.abbreviation = abbreviation;
            this.body = body;
            this.description = description;
            this.places = places;
            this.header = header;
        }
    }

    private CppTemplates() {}

    /**
     * @param cpp      the file is C++
     * @param usingStd names of {@code std} can be written without the prefix
     * @param fileName the file's name, for the macro of an include guard
     */
    @NonNull
    static List<Live> all(boolean cpp, boolean usingStd, @Nullable String fileName) {
        return all(cpp, usingStd, fileName, null);
    }

    /**
     * @param className the class whose body the caret is in, for the skeletons
     *                  of its constructor and destructor; null elsewhere
     */
    @NonNull
    static List<Live> all(boolean cpp, boolean usingStd, @Nullable String fileName,
                          @Nullable String className) {
        List<Live> out = new ArrayList<>();
        String std = usingStd ? "" : "std::";
        String none = cpp ? "nullptr" : "NULL";
        int anyScope = STATEMENT | TOP_LEVEL | CLASS_BODY;

        out.add(new Live("fori", "for (int ${1:i} = 0; ${1:i} < ${2:n}; ${1:i}++) {\n    $0\n}",
                "Indexed loop", STATEMENT, null));
        out.add(new Live("while", "while (${1:condition}) {\n    $0\n}", "while loop", STATEMENT, null));
        out.add(new Live("dow", "do {\n    $0\n} while (${1:condition});", "do-while loop", STATEMENT, null));
        out.add(new Live("ifn", "if (${1:ptr} == " + none + ") {\n    $0\n}", "if null", STATEMENT, null));
        out.add(new Live("inn", "if (${1:ptr} != " + none + ") {\n    $0\n}", "if not null", STATEMENT, null));
        out.add(new Live("ife", "if ($1) {\n    $2\n} else {\n    $0\n}", "if-else", STATEMENT, null));
        out.add(new Live("sw", "switch (${1:value}) {\n    case ${2:0}:\n        $0\n        break;\n"
                + "    default:\n        break;\n}", "switch", STATEMENT, null));
        out.add(new Live("pf", "printf(\"$1\\\\n\"$2);$0", "printf with a newline", STATEMENT,
                cpp ? "<cstdio>" : "<stdio.h>"));
        out.add(new Live("st", "struct ${1:Name} {\n    $0\n};", "struct", anyScope, null));
        out.add(new Live("en", (cpp ? "enum class" : "enum") + " ${1:Name} {\n    $0\n};",
                cpp ? "enum class" : "enum", anyScope, null));

        out.add(new Live("main", cpp ? "int main() {\n    $0\n    return 0;\n}"
                : "int main(void) {\n    $0\n    return 0;\n}", "main() function", TOP_LEVEL, null));
        out.add(new Live("maina", "int main(int argc, char *argv[]) {\n    $0\n    return 0;\n}",
                "main() with arguments", TOP_LEVEL, null));
        out.add(new Live("inc", "#include <$1>$0", "#include <...>", TOP_LEVEL, null));
        out.add(new Live("incq", "#include \"$1\"$0", "#include \"...\"", TOP_LEVEL, null));
        String guard = guardName(fileName);
        out.add(new Live("guard", "#ifndef ${1:" + guard + "}\n#define ${1:" + guard + "}\n\n$0\n\n"
                + "#endif // ${1:" + guard + "}", "Include guard", TOP_LEVEL, null));
        out.add(new Live("once", "#pragma once\n$0", "#pragma once", TOP_LEVEL, null));
        out.add(new Live("fn", "${1:void} ${2:name}($3) {\n    $0\n}", "Function", TOP_LEVEL, null));
        out.add(new Live("sfn", "static ${1:void} ${2:name}($3) {\n    $0\n}", "File-local function",
                TOP_LEVEL, null));

        if (cpp) {
            out.add(new Live("forr", "for (auto& ${1:item} : ${2:items}) {\n    $0\n}",
                    "Range-based for", STATEMENT, null));
            out.add(new Live("iter", "for (auto& ${1:item} : ${2:items}) {\n    $0\n}",
                    "Range-based for", STATEMENT, null));
            out.add(new Live("cout", std + "cout << $1 << " + std + "endl;$0", "Prints to cout",
                    STATEMENT, "<iostream>"));
            out.add(new Live("cerr", std + "cerr << $1 << " + std + "endl;$0", "Prints to cerr",
                    STATEMENT, "<iostream>"));
            out.add(new Live("cin", std + "cin >> $1;$0", "Reads from cin", STATEMENT, "<iostream>"));
            out.add(new Live("try", "try {\n    $1\n} catch (const " + std + "exception& ${2:e}) {\n    $0\n}",
                    "try-catch", STATEMENT, "<exception>"));
            out.add(new Live("lam", "[${1:&}]($2) {\n    $0\n}", "Lambda", STATEMENT | EXPRESSION, null));
            out.add(new Live("cls", "class ${1:Name} {\npublic:\n    $0\n};", "class", anyScope, null));
            out.add(new Live("ns", "namespace ${1:name} {\n\n$0\n\n}", "namespace", TOP_LEVEL, null));
            out.add(new Live("tcls", "template<class ${1:T}>\nclass ${2:Name} {\npublic:\n    $0\n};",
                    "Class template", TOP_LEVEL | CLASS_BODY, null));
            out.add(new Live("tfn", "template<class ${1:T}>\n${2:void} ${3:name}($4) {\n    $0\n}",
                    "Function template", TOP_LEVEL, null));
            out.add(new Live("meth", "${1:void} ${2:name}($3) {\n    $0\n}", "Method", CLASS_BODY, null));
            out.add(new Live("vmeth", "virtual ${1:void} ${2:name}($3) {\n    $0\n}", "Virtual method",
                    CLASS_BODY, null));
            out.add(new Live("smeth", "static ${1:void} ${2:name}($3) {\n    $0\n}", "Static method",
                    CLASS_BODY, null));
            out.add(new Live("pub", "public:\n    $0", "public: section", CLASS_BODY, null));
            out.add(new Live("priv", "private:\n    $0", "private: section", CLASS_BODY, null));
            if (className != null && !className.isEmpty()) {
                String name = Templates.escape(className);
                out.add(new Live("ctor", name + "($1) {\n    $0\n}", "Constructor", CLASS_BODY, null));
                out.add(new Live("dtor", "~" + name + "() {\n    $0\n}", "Destructor", CLASS_BODY, null));
                out.add(new Live("vdtor", "virtual ~" + name + "() = default;$0", "Virtual destructor",
                        CLASS_BODY, null));
                out.add(new Live("cpy", name + "(const " + name + "& ${1:other}) {\n    $0\n}",
                        "Copy constructor", CLASS_BODY, null));
            }
        } else {
            out.add(new Live("tds", "typedef struct {\n    $0\n} ${1:Name};", "typedef struct",
                    TOP_LEVEL | STATEMENT, null));
        }
        return out;
    }

    /** {@code util.h} becomes {@code UTIL_H}. */
    @NonNull
    static String guardName(@Nullable String fileName) {
        if (fileName == null || fileName.isEmpty()) return "HEADER_H";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fileName.length(); i++) {
            char c = fileName.charAt(i);
            boolean word = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
            sb.append(word ? c : '_');
        }
        String name = sb.toString().toUpperCase(Locale.ROOT);
        return name.isEmpty() || Character.isDigit(name.charAt(0)) ? "HEADER_" + name : name;
    }
}
