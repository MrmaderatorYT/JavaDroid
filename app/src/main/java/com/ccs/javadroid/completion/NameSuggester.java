package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.util.languages.ast.JavaLexer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Proposes names for a variable from its type.
 *
 * <p>After {@code StringBuilder} the next word is, most of the time,
 * {@code stringBuilder} or {@code builder}; after {@code List<User>} it is
 * {@code users}. Offering those — and nothing that already exists — is what
 * makes the popup a help rather than an obstacle at the one place where the
 * user is inventing a name instead of looking one up.</p>
 */
final class NameSuggester {

    private NameSuggester() {}

    @NonNull
    static List<String> suggest(@Nullable String type) {
        Set<String> out = new LinkedHashSet<>();
        if (type == null || type.isEmpty() || type.equals("var")) return new ArrayList<>(out);

        boolean array = Types.isArray(type);
        String base = Types.simpleName(Types.erasure(type));
        List<String> args = Types.typeArguments(type);

        if (Types.isPrimitive(base)) {
            if (array) {
                out.add(base + "s");
                out.add("arr");
            } else {
                switch (base) {
                    case "int": out.add("i"); out.add("count"); out.add("index"); break;
                    case "long": out.add("l"); out.add("count"); break;
                    case "boolean": out.add("b"); out.add("flag"); break;
                    case "char": out.add("c"); out.add("ch"); break;
                    case "double": out.add("v"); out.add("d"); break;
                    case "float": out.add("v"); out.add("f"); break;
                    case "byte": out.add("b"); break;
                    case "short": out.add("i"); break;
                    default: break;
                }
            }
            return new ArrayList<>(out);
        }
        if (base.isEmpty()) return new ArrayList<>(out);

        // A collection is usually named after what it holds.
        if (!args.isEmpty() && isCollection(base)) {
            String element = Types.simpleName(Types.erasure(Types.upperBound(args.get(args.size() - 1))));
            if (!element.isEmpty() && Character.isUpperCase(element.charAt(0))
                    && !element.equals("Object")) {
                out.add(plural(lowerFirst(element)));
                out.add(lowerFirst(element) + base);
            }
        }
        if (array) {
            out.add(plural(lowerFirst(base)));
        }

        String whole = lowerFirst(base);
        add(out, whole);
        // The trailing words: stringBuilder → builder; bufferedInputStream → inputStream, stream.
        for (int i = 1; i < base.length(); i++) {
            if (CamelHumpMatcher.isHumpStart(base, i)) add(out, lowerFirst(base.substring(i)));
        }
        switch (base) {
            case "String": out.add("s"); out.add("str"); out.add("text"); out.add("name"); break;
            case "Object": out.add("o"); out.add("obj"); break;
            case "Integer": out.add("i"); break;
            case "Exception": case "Throwable": out.add("e"); break;
            case "Class": out.add("clazz"); out.add("type"); break;
            default:
                if (base.endsWith("Exception") || base.endsWith("Error")) out.add("e");
                break;
        }
        return new ArrayList<>(out);
    }

    private static void add(Set<String> out, String name) {
        if (name.isEmpty() || JavaLexer.isKeyword(name) && !JavaLexer.isContextualKeyword(name)) {
            if (name.equals("class")) out.add("aClass");
            return;
        }
        out.add(name);
    }

    private static boolean isCollection(String simpleName) {
        return simpleName.endsWith("List") || simpleName.endsWith("Set")
                || simpleName.endsWith("Collection") || simpleName.endsWith("Queue")
                || simpleName.endsWith("Deque") || simpleName.equals("Iterable")
                || simpleName.equals("Stream") || simpleName.equals("Optional")
                || simpleName.equals("Iterator");
    }

    /** {@code URLReader} → {@code urlReader}, {@code User} → {@code user}. */
    @NonNull
    static String lowerFirst(@NonNull String name) {
        if (name.isEmpty()) return name;
        int upper = 0;
        while (upper < name.length() && Character.isUpperCase(name.charAt(upper))) upper++;
        if (upper == 0) return name;
        if (upper == 1) return Character.toLowerCase(name.charAt(0)) + name.substring(1);
        if (upper == name.length()) return name.toLowerCase(java.util.Locale.ROOT);
        // An acronym followed by a word: the acronym's last letter starts the word.
        return name.substring(0, upper - 1).toLowerCase(java.util.Locale.ROOT) + name.substring(upper - 1);
    }

    @NonNull
    static String plural(@NonNull String noun) {
        if (noun.isEmpty()) return noun;
        if (noun.endsWith("s") || noun.endsWith("x") || noun.endsWith("ch") || noun.endsWith("sh")) {
            return noun + "es";
        }
        if (noun.endsWith("y") && noun.length() > 1 && !isVowel(noun.charAt(noun.length() - 2))) {
            return noun.substring(0, noun.length() - 1) + "ies";
        }
        return noun + "s";
    }

    private static boolean isVowel(char c) {
        return "aeiou".indexOf(Character.toLowerCase(c)) >= 0;
    }
}
