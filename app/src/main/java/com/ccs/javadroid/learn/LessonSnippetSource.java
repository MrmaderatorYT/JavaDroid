package com.ccs.javadroid.learn;

/** Дописує навколо фрагмента уроку все, без чого він не є програмою. */
final class LessonSnippetSource {

    private LessonSnippetSource() {
    }

    static String wrapStatements(String statements) {
        return wrapStatements(statements, "SnippetRunner");
    }

    static String wrapStatements(String statements, String className) {
        return "import java.io.*;\n"
                + "import java.math.*;\n"
                + "import java.nio.charset.*;\n"
                + "import java.nio.file.*;\n"
                + "import java.time.*;\n"
                + "import java.time.format.*;\n"
                + "import java.time.temporal.*;\n"
                + "import java.util.*;\n"
                + "import java.util.concurrent.*;\n"
                + "import java.util.concurrent.atomic.*;\n"
                + "import java.util.function.*;\n"
                + "import java.util.regex.*;\n"
                + "import java.util.stream.*;\n\n"
                + "public final class " + className + " {\n"
                + "    public static void main(String[] args) throws Exception {\n"
                + indent(statements, "        ") + "\n"
                + "    }\n"
                + "}\n";
    }

    private static String indent(String text, String prefix) {
        return prefix + text.replace("\r\n", "\n").replace("\r", "\n")
                .replace("\n", "\n" + prefix);
    }
}
