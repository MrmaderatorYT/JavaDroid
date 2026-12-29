package com.ccs.javadroid.debug;

import java.util.ArrayList;
import java.util.List;

/** Turns values into the rows of the variables tree, the same way on both runtimes. */
public final class ValueTree {

    private static final int MAX_CHILDREN = 100;
    private static final int MAX_TEXT = 300;

    private ValueTree() {}

    public static DebugVariable describe(ValueAccess a, String name, String declared, Object value) {
        try {
            Object plain = a.plain(value);
            if (plain == null) {
                return new DebugVariable(name, declared, "null", DebugVariable.Kind.NULL, false, null);
            }
            if (plain instanceof String) {
                return new DebugVariable(name, "String", quote((String) plain),
                        DebugVariable.Kind.STRING, false, plain);
            }
            if (plain instanceof Character) {
                return new DebugVariable(name, "char", "'" + escape(String.valueOf(plain), '\'') + "'",
                        DebugVariable.Kind.CHAR, false, plain);
            }
            if (plain instanceof Boolean || plain instanceof Number && isBox(plain)) {
                String type = declared.isEmpty() ? boxName(plain) : declared;
                return new DebugVariable(name, type, plain.toString(), plain instanceof Boolean
                        ? DebugVariable.Kind.BOOLEAN : DebugVariable.Kind.NUMBER, false, plain);
            }
            String type = a.typeName(value);
            int length = a.length(value);
            if (length >= 0) {
                return new DebugVariable(name, type, preview(a, value, type, length),
                        DebugVariable.Kind.ARRAY, length > 0, value);
            }
            String text;
            if (a.isInstance(value, "java.util.Collection") || a.isInstance(value, "java.util.Map")) {
                text = "size = " + a.plain(a.call(value, "size", new ArrayList<>()));
            } else {
                text = a.text(value);
            }
            return new DebugVariable(name, type, text == null ? type : shorten(text),
                    DebugVariable.Kind.OBJECT, true, value);
        } catch (Exception | StackOverflowError e) {
            // The program's own toString() can fail; the row is still worth having.
            return new DebugVariable(name, declared, "⚠ " + reason(e), DebugVariable.Kind.OBJECT,
                    value != null, value);
        }
    }

    public static List<DebugVariable> children(ValueAccess a, Object value) {
        List<DebugVariable> out = new ArrayList<>();
        if (value == null) return out;
        try {
            int length = a.length(value);
            if (length >= 0) {
                elements(a, value, length, out);
            } else if (a.isInstance(value, "java.util.Collection")) {
                Object array = a.call(value, "toArray", new ArrayList<>());
                elements(a, array, a.length(array), out);
            } else if (a.isInstance(value, "java.util.Map")) {
                Object entries = a.call(a.call(value, "entrySet", new ArrayList<>()), "toArray",
                        new ArrayList<>());
                int size = a.length(entries);
                for (Object entry : a.elements(entries, 0, Math.min(size, MAX_CHILDREN))) {
                    DebugVariable key = describe(a, "", "", a.call(entry, "getKey", new ArrayList<>()));
                    out.add(describe(a, key.display, "", a.call(entry, "getValue", new ArrayList<>())));
                }
                more(size, out);
            } else {
                for (ValueAccess.Member f : a.fields(value)) out.add(describe(a, f.name, f.type, f.value));
            }
        } catch (Exception e) {
            out.add(DebugVariable.note("⚠ " + reason(e)));
        }
        return out;
    }

    private static void elements(ValueAccess a, Object array, int length, List<DebugVariable> out)
            throws Exception {
        int i = 0;
        for (Object element : a.elements(array, 0, Math.min(length, MAX_CHILDREN))) {
            out.add(describe(a, "[" + i++ + "]", "", element));
        }
        more(length, out);
    }

    private static void more(int size, List<DebugVariable> out) {
        if (size > MAX_CHILDREN) out.add(DebugVariable.note("… +" + (size - MAX_CHILDREN)));
    }

    private static String preview(ValueAccess a, Object array, String type, int length) throws Exception {
        String element = type.endsWith("[]") ? type.substring(0, type.length() - 2) : type;
        boolean small = element.matches("byte|short|int|long|float|double|char|boolean|String");
        if (!small) return element + "[" + length + "]";
        StringBuilder out = new StringBuilder("[");
        for (Object v : a.elements(array, 0, Math.min(length, 10))) {
            if (out.length() > 1) out.append(", ");
            Object plain = a.plain(v);
            out.append(plain instanceof String ? quote((String) plain) : plain);
        }
        if (length > 10) out.append(", … (").append(length).append(')');
        return shorten(out.append(']').toString());
    }

    public static boolean isBox(Object o) {
        return o instanceof Integer || o instanceof Long || o instanceof Double || o instanceof Float
                || o instanceof Short || o instanceof Byte;
    }

    private static String boxName(Object o) {
        String name = o.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
        return name.equals("integer") ? "int" : name;
    }

    private static String quote(String s) { return "\"" + escape(shorten(s), '"') + "\""; }

    private static String escape(String s, char quote) {
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
                .replace(String.valueOf(quote), "\\" + quote);
    }

    private static String shorten(String s) {
        return s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT) + "…" : s;
    }

    /** The program's own exception rather than the reflection around it. */
    public static String reason(Throwable e) {
        if (e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null) e = e.getCause();
        String message = e.getMessage();
        if (message != null && (e instanceof Evaluator.Problem || e instanceof java.io.IOException)) return message;
        return e.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }
}
