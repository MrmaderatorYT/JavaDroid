package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Types as text.
 *
 * <p>Completion never needs a type system, only to follow a name from a
 * declaration to the members it leads to. A type is therefore kept the way it
 * is written — {@code java.util.Map<String, List<User>>[]} — and taken apart
 * here when a piece of it is wanted.</p>
 */
final class Types {

    private static final Set<String> PRIMITIVES = new HashSet<>(Arrays.asList(
            "int", "long", "short", "byte", "char", "float", "double", "boolean", "void"));

    private Types() {}

    static boolean isPrimitive(@Nullable String type) {
        return type != null && PRIMITIVES.contains(type);
    }

    static boolean isArray(@Nullable String type) {
        return type != null && type.endsWith("[]");
    }

    /** {@code int[][]} → {@code int[]}. */
    @NonNull
    static String componentType(@NonNull String arrayType) {
        String t = arrayType.trim();
        return t.endsWith("[]") ? t.substring(0, t.length() - 2).trim() : t;
    }

    /** The type with its arguments and array brackets removed. */
    @NonNull
    static String erasure(@Nullable String type) {
        if (type == null) return "";
        String t = type.trim();
        int lt = t.indexOf('<');
        if (lt >= 0) t = t.substring(0, lt);
        int br = t.indexOf('[');
        if (br >= 0) t = t.substring(0, br);
        if (t.endsWith("...")) t = t.substring(0, t.length() - 3);
        return t.trim();
    }

    /** {@code Map<String, List<User>>} → {@code [String, List<User>]}. */
    @NonNull
    static List<String> typeArguments(@Nullable String type) {
        if (type == null) return Collections.emptyList();
        int lt = type.indexOf('<');
        if (lt < 0) return Collections.emptyList();
        int depth = 0;
        int close = -1;
        for (int i = lt; i < type.length(); i++) {
            char c = type.charAt(i);
            if (c == '<') depth++;
            else if (c == '>' && --depth == 0) { close = i; break; }
        }
        if (close < 0) return Collections.emptyList();
        return splitTopLevel(type.substring(lt + 1, close));
    }

    /** Splits on commas that are not inside angle brackets or parentheses. */
    @NonNull
    static List<String> splitTopLevel(@NonNull String list) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < list.length(); i++) {
            char c = list.charAt(i);
            if (c == '<' || c == '(' || c == '[') depth++;
            else if (c == '>' || c == ')' || c == ']') depth--;
            else if (c == ',' && depth == 0) {
                String part = list.substring(start, i).trim();
                if (!part.isEmpty()) out.add(part);
                start = i + 1;
            }
        }
        String tail = list.substring(start).trim();
        if (!tail.isEmpty()) out.add(tail);
        return out;
    }

    /** Last segment of a dotted name. */
    @NonNull
    static String simpleName(@NonNull String qualified) {
        int dot = qualified.lastIndexOf('.');
        return dot < 0 ? qualified : qualified.substring(dot + 1);
    }

    @NonNull
    static String packageOf(@NonNull String qualified) {
        int dot = qualified.lastIndexOf('.');
        return dot < 0 ? "" : qualified.substring(0, dot);
    }

    /**
     * A type as the popup should show it: every qualified name inside reduced
     * to its last segment, {@code java.util.Map<java.lang.String, x.User>}
     * becoming {@code Map<String, User>}.
     */
    @NonNull
    static String display(@Nullable String type) {
        if (type == null || type.isEmpty()) return "";
        StringBuilder out = new StringBuilder(type.length());
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < type.length(); i++) {
            char c = type.charAt(i);
            if (Character.isJavaIdentifierPart(c) || c == '.') {
                word.append(c);
            } else {
                flushWord(word, out);
                out.append(c);
                if (c == ',') out.append(' ');
            }
        }
        flushWord(word, out);
        return out.toString().replace("  ", " ").trim();
    }

    private static void flushWord(StringBuilder word, StringBuilder out) {
        if (word.length() == 0) return;
        String w = word.toString();
        if (w.endsWith("...")) {
            out.append(simpleName(w.substring(0, w.length() - 3))).append("...");
        } else {
            out.append(simpleName(w));
        }
        word.setLength(0);
    }

    /**
     * Replaces type variables by what they are bound to.
     *
     * <p>{@code List<E>.get} returns {@code E}; on a {@code List<String>} that
     * has to read {@code String}, both in the popup and when the result is the
     * receiver of the next call in a chain.</p>
     */
    @NonNull
    static String substitute(@Nullable String type, @Nullable Map<String, String> bindings) {
        if (type == null) return "";
        if (bindings == null || bindings.isEmpty()) return type;
        StringBuilder out = new StringBuilder(type.length() + 8);
        StringBuilder word = new StringBuilder();
        for (int i = 0; i <= type.length(); i++) {
            char c = i < type.length() ? type.charAt(i) : '\0';
            if (i < type.length() && (Character.isJavaIdentifierPart(c) || c == '.')) {
                word.append(c);
                continue;
            }
            if (word.length() > 0) {
                String w = word.toString();
                String bound = bindings.get(w);
                out.append(bound != null ? bound : w);
                word.setLength(0);
            }
            if (i < type.length()) out.append(c);
        }
        return out.toString();
    }

    /** Wildcards and bounds reduced to the type that members are looked up on. */
    @NonNull
    static String upperBound(@Nullable String type) {
        if (type == null) return "";
        String t = type.trim();
        if (t.equals("?")) return "java.lang.Object";
        if (t.startsWith("? extends ")) return t.substring("? extends ".length()).trim();
        if (t.startsWith("? super ")) return "java.lang.Object";
        return t;
    }

    @NonNull
    static String box(@NonNull String primitive) {
        switch (primitive) {
            case "int": return "java.lang.Integer";
            case "long": return "java.lang.Long";
            case "short": return "java.lang.Short";
            case "byte": return "java.lang.Byte";
            case "char": return "java.lang.Character";
            case "float": return "java.lang.Float";
            case "double": return "java.lang.Double";
            case "boolean": return "java.lang.Boolean";
            default: return primitive;
        }
    }
}
