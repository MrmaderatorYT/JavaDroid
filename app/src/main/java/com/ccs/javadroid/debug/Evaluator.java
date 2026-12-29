package com.ccs.javadroid.debug;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Expressions typed into Evaluate, watches and breakpoint conditions.
 *
 * <p>Java's operators with Java's precedence and arithmetic, plus the handful of
 * Kotlin's that people reach for ({@code ?.}, {@code ?:}, {@code !!},
 * {@code is}). Strings compare by their text under {@code ==} in both languages:
 * a condition of {@code name == "x"} that never holds because two equal strings
 * are different objects teaches nothing while debugging.</p>
 */
public final class Evaluator {

    /** A mistake in the expression, worded for whoever typed it. */
    public static class Problem extends Exception {
        public Problem(String message) { super(message); }
    }

    /** There is no such method, so another spelling may be tried. */
    public static final class Missing extends Problem {
        public Missing(String message) { super(message); }
    }

    /** A parsed expression; parse once, evaluate at every stop. */
    public interface Node { Object get(ValueAccess a) throws Exception; }

    private final String text;
    private final boolean kotlin;
    private int pos;

    private Evaluator(String text, boolean kotlin) {
        this.text = text;
        this.kotlin = kotlin;
    }

    public static Node parse(String text, boolean kotlin) throws Problem {
        Evaluator p = new Evaluator(text, kotlin);
        p.skipSpace();
        if (p.pos == text.length()) throw new Problem("Empty expression");
        Node node = p.conditional();
        p.skipSpace();
        if (p.pos < text.length() && text.charAt(p.pos) == ';') { p.pos++; p.skipSpace(); }
        if (p.pos < text.length()) throw new Problem("Unexpected '" + text.substring(p.pos) + "'");
        return node;
    }

    public static boolean truth(ValueAccess a, Node node) throws Exception {
        Object value = a.plain(node.get(a));
        if (value instanceof Boolean) return (Boolean) value;
        throw new Problem("The condition is not a boolean: " + value);
    }

    // ── Grammar ─────────────────────────────────────────────────────────────

    private Node conditional() throws Problem {
        Node condition = binary(0);
        if (kotlin || !accept("?")) return condition;
        Node yes = conditional();
        expect(":");
        Node no = conditional();
        return a -> truth(a, condition) ? yes.get(a) : no.get(a);
    }

    private static final String[][] LEVELS = {
            {"||"}, {"&&"}, {"|"}, {"^"}, {"&"}, {"===", "!==", "==", "!="},
            {"<=", ">=", "<", ">"}, {"<<", ">>>", ">>"}, {"+", "-"}, {"*", "/", "%"}
    };

    private Node binary(int level) throws Problem {
        if (level == LEVELS.length) return unary();
        Node left = binary(level + 1);
        if (kotlin && level == 6 && accept("?:")) {
            Node a1 = left, other = binary(level);
            left = a -> { Object v = a1.get(a); return a.plain(v) != null ? v : other.get(a); };
        }
        while (true) {
            if (level == 6 && (acceptWord("instanceof") || kotlin && acceptWord("is"))) {
                Node value = left;
                String type = typeName();
                left = a -> {
                    Object handle = a.type(type);
                    if (handle == null) throw new Problem("Unknown type " + type);
                    return a.isInstance(value.get(a), handle);
                };
                continue;
            }
            String op = operator(level);
            if (op == null) return left;
            Node l = left, r = binary(level + 1);
            switch (op) {
                case "||": left = a -> truth(a, l) || truth(a, r); break;
                case "&&": left = a -> truth(a, l) && truth(a, r); break;
                case "==": case "===": left = a -> equal(a, l.get(a), r.get(a)); break;
                case "!=": case "!==": left = a -> !equal(a, l.get(a), r.get(a)); break;
                default: left = a -> arithmetic(a, op, l.get(a), r.get(a));
            }
        }
    }

    private String operator(int level) {
        skipSpace();
        for (String op : LEVELS[level]) {
            if (!text.startsWith(op, pos)) continue;
            char next = pos + op.length() < text.length() ? text.charAt(pos + op.length()) : ' ';
            if (op.equals("|") && next == '|' || op.equals("&") && next == '&'
                    || (op.equals("<") || op.equals(">")) && (next == '<' || next == '>')) continue;
            // An assignment would change the program behind the user's back.
            if (next == '=' && !op.endsWith("=")) continue;
            pos += op.length();
            return op;
        }
        return null;
    }

    private Node unary() throws Problem {
        if (accept("!")) { Node v = unary(); return a -> !truth(a, v); }
        if (peek("++") || peek("--")) throw new Problem("Changing variables is not supported");
        if (accept("-")) {
            // -2147483648 is only an int with its sign.
            skipSpace();
            if (pos < text.length() && Character.isDigit(text.charAt(pos))) return postfix(number("-"));
            Node v = unary();
            return a -> arithmetic(a, "-", 0, v.get(a));
        }
        if (accept("+")) return unary();
        if (accept("~")) { Node v = unary(); return a -> arithmetic(a, "^", v.get(a), -1); }
        return postfix(primary());
    }

    private Node primary() throws Problem {
        skipSpace();
        if (pos >= text.length()) throw new Problem("The expression ends too early");
        char c = text.charAt(pos);
        if (c == '(') return parenthesised();
        if (c == '"') { String s = string('"'); return a -> s; }
        if (c == '\'') {
            String s = string('\'');
            if (s.length() != 1) throw new Problem("A character in ' ' must be exactly one");
            char value = s.charAt(0);
            return a -> value;
        }
        if (Character.isDigit(c) || c == '.' && pos + 1 < text.length()
                && Character.isDigit(text.charAt(pos + 1))) return number("");
        if (!Character.isJavaIdentifierStart(c)) throw new Problem("Unexpected '" + c + "'");
        String name = word();
        switch (name) {
            case "true": return a -> true;
            case "false": return a -> false;
            case "null": return a -> null;
            case "new": throw new Problem("Creating objects is not supported");
            case "this":
                return a -> {
                    Object self = a.self();
                    if (self == null) throw new Problem("There is no 'this' here");
                    return self;
                };
            default:
        }
        if (peek("(")) {
            List<Node> args = arguments();
            return a -> {
                List<Object> values = values(a, args);
                Object self = a.self();
                return self != null ? a.call(self, name, values) : a.callStatic(a.currentType(), name, values);
            };
        }
        return new Path(Collections.singletonList(name));
    }

    private Node parenthesised() throws Problem {
        int start = pos;
        expect("(");
        String type = tryTypeName();
        if (type != null && accept(")")) {
            boolean primitive = type.matches("byte|short|int|long|float|double|char|boolean");
            skipSpace();
            char next = pos < text.length() ? text.charAt(pos) : ')';
            boolean operand = Character.isJavaIdentifierPart(next) || next == '(' || next == '"'
                    || next == '\'' || next == '!' || next == '~' || primitive && (next == '-' || next == '+' || next == '.');
            if (operand && !text.startsWith("instanceof", pos)) {
                Node value = unary();
                // A reference cast changes what the compiler allows, not the value.
                return primitive ? a -> cast(a.plain(value.get(a)), type) : value;
            }
        }
        pos = start;
        expect("(");
        Node inside = conditional();
        expect(")");
        return inside;
    }

    private Node postfix(Node node) throws Problem {
        while (true) {
            Node target = node;
            if (peek("++") || peek("--")) throw new Problem("Changing variables is not supported");
            if (kotlin && accept("!!")) continue;
            if (accept("[")) {
                Node index = conditional();
                expect("]");
                node = a -> index(a, target.get(a), index.get(a));
                continue;
            }
            boolean safe = kotlin && accept("?.");
            if (!safe) {
                skipSpace();
                if (!peek(".")) return node;
                pos++;
            }
            skipSpace();
            String name = word();
            if (name.isEmpty()) throw new Problem("A name is missing after '.'");
            if (peek("(")) {
                List<Node> args = arguments();
                node = a -> {
                    Object on = target instanceof Path ? ((Path) target).resolve(a) : target.get(a);
                    if (on instanceof Type) return a.callStatic(((Type) on).handle, name, values(a, args));
                    if (a.plain(on) == null) {
                        if (safe) return null;
                        throw new Problem("null." + name + "()");
                    }
                    return a.call(on, name, values(a, args));
                };
            } else if (target instanceof Path && !safe) {
                node = ((Path) target).then(name);
            } else {
                node = a -> {
                    Object on = target.get(a);
                    if (a.plain(on) == null) {
                        if (safe) return null;
                        throw new Problem("null." + name);
                    }
                    return member(a, on, name);
                };
            }
        }
    }

    private List<Node> arguments() throws Problem {
        expect("(");
        List<Node> args = new ArrayList<>();
        if (accept(")")) return args;
        do args.add(conditional()); while (accept(","));
        expect(")");
        return args;
    }

    private static List<Object> values(ValueAccess a, List<Node> nodes) throws Exception {
        List<Object> out = new ArrayList<>();
        for (Node n : nodes) out.add(n.get(a));
        return out;
    }

    // ── Names ───────────────────────────────────────────────────────────────

    private static final class Type {
        final Object handle;
        Type(Object handle) { this.handle = handle; }
    }

    /**
     * {@code a.b.c}, which may be a variable and its fields, or a package, a
     * class and a constant. Only the running program can say which.
     */
    private static final class Path implements Node {
        private final List<String> names;

        Path(List<String> names) { this.names = names; }

        Path then(String name) {
            List<String> longer = new ArrayList<>(names);
            longer.add(name);
            return new Path(longer);
        }

        @Override public Object get(ValueAccess a) throws Exception {
            Object value = resolve(a);
            if (value instanceof Type) throw new Problem(String.join(".", names) + " is a type, not a value");
            return value;
        }

        Object resolve(ValueAccess a) throws Exception {
            Object value = variable(a, names.get(0));
            int next = 1;
            if (value == ValueAccess.NONE) {
                Object type = null;
                // The longest name that is a type wins, so Outer.Inner is found
                // before a constant of Outer is looked for.
                for (next = names.size(); next > 0 && type == null; next--) {
                    type = a.type(String.join(".", names.subList(0, next)));
                }
                if (type == null) throw new Problem("Unknown name '" + names.get(0) + "'");
                next++;
                if (next == names.size()) return new Type(type);
                String constant = names.get(next++);
                value = a.staticField(type, constant);
                if (value == ValueAccess.NONE) throw new Problem("No static '" + constant + "' in " + names.get(next - 2));
            }
            for (; next < names.size(); next++) {
                if (a.plain(value) == null) throw new Problem("null." + names.get(next));
                value = member(a, value, names.get(next));
            }
            return value;
        }

        private static Object variable(ValueAccess a, String name) throws Exception {
            Object value = a.local(name);
            if (value != ValueAccess.NONE) return value;
            // Out through the classes this one is nested in.
            for (Object self = a.self(); self != null && self != ValueAccess.NONE; self = a.field(self, "this$0")) {
                value = a.field(self, name);
                if (value != ValueAccess.NONE) return value;
            }
            Object type = a.currentType();
            return type == null ? ValueAccess.NONE : a.staticField(type, name);
        }
    }

    private static Object member(ValueAccess a, Object target, String name) throws Exception {
        if (name.equals("length") || a.isKotlin() && name.equals("size")) {
            int length = a.length(target);
            if (length >= 0) return length;
        }
        Object value = a.field(target, name);
        if (value != ValueAccess.NONE) return value;
        // Kotlin's properties are methods to everyone else.
        String capital = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        for (String method : new String[]{"get" + capital, "is" + capital, name}) {
            try {
                return a.call(target, method, Collections.emptyList());
            } catch (Missing noSuchMethod) {
                // Try the next spelling.
            }
        }
        throw new Problem("No '" + name + "' in " + a.typeName(target));
    }

    // ── Values ──────────────────────────────────────────────────────────────

    private static Object index(ValueAccess a, Object target, Object index) throws Exception {
        Object key = a.plain(index);
        int length = a.length(target);
        if (length < 0) return a.call(target, "get", Collections.singletonList(index));
        if (!(key instanceof Number || key instanceof Character)) throw new Problem("The index is not a number: " + key);
        int i = key instanceof Character ? (Character) key : ((Number) key).intValue();
        if (i < 0 || i >= length) throw new Problem("Index " + i + " is outside an array of " + length);
        return a.elements(target, i, 1).get(0);
    }

    private static boolean equal(ValueAccess a, Object l, Object r) throws Exception {
        Object x = a.plain(l), y = a.plain(r);
        if (x == null || y == null) return x == y;
        if (numeric(x) && numeric(y)) {
            if (x instanceof Double || x instanceof Float || y instanceof Double || y instanceof Float) {
                return number(x).doubleValue() == number(y).doubleValue();
            }
            return number(x).longValue() == number(y).longValue();
        }
        if (x instanceof String || x instanceof Boolean) return x.equals(y);
        if (a.same(x, y)) return true;
        return a.isKotlin() && Boolean.TRUE.equals(a.plain(a.call(x, "equals", Collections.singletonList(y))));
    }

    private static boolean numeric(Object o) { return o instanceof Character || ValueTree.isBox(o); }

    private static Number number(Object o) {
        return o instanceof Character ? (Number) (int) (Character) o : (Number) o;
    }

    private static Object arithmetic(ValueAccess a, String op, Object left, Object right) throws Exception {
        Object l = a.plain(left), r = a.plain(right);
        if (op.equals("+") && (l instanceof String || r instanceof String)) {
            return string(a, l) + string(a, r);
        }
        if (l instanceof Boolean && r instanceof Boolean) {
            boolean x = (Boolean) l, y = (Boolean) r;
            switch (op) {
                case "&": return x & y;
                case "|": return x | y;
                case "^": return x ^ y;
                default: throw new Problem("'" + op + "' does not apply to booleans");
            }
        }
        if (!numeric(l) || !numeric(r)) {
            throw new Problem("'" + op + "' does not apply to " + string(a, l) + " and " + string(a, r));
        }
        Number x = number(l), y = number(r);
        boolean shift = op.equals("<<") || op.equals(">>") || op.equals(">>>");
        if (!shift && (x instanceof Double || y instanceof Double)) return real(op, x.doubleValue(), y.doubleValue(), false);
        if (!shift && (x instanceof Float || y instanceof Float)) return real(op, x.floatValue(), y.floatValue(), true);
        boolean wide = x instanceof Long || !shift && y instanceof Long;
        long p = x.longValue(), q = y.longValue();
        if ((op.equals("/") || op.equals("%")) && q == 0) throw new Problem("Division by zero");
        switch (op) {
            case "<": return p < q;
            case ">": return p > q;
            case "<=": return p <= q;
            case ">=": return p >= q;
            case "<<": return wide ? (Object) (p << q) : (Object) ((int) p << (int) q);
            case ">>": return wide ? (Object) (p >> q) : (Object) ((int) p >> (int) q);
            case ">>>": return wide ? (Object) (p >>> q) : (Object) ((int) p >>> (int) q);
            default:
        }
        long v;
        switch (op) {
            case "+": v = p + q; break;
            case "-": v = p - q; break;
            case "*": v = p * q; break;
            case "/": v = p / q; break;
            case "%": v = p % q; break;
            case "&": v = p & q; break;
            case "|": v = p | q; break;
            case "^": v = p ^ q; break;
            default: throw new Problem("Unknown operator " + op);
        }
        return wide ? (Object) v : (Object) (int) v;
    }

    private static Object real(String op, double x, double y, boolean single) throws Problem {
        double v;
        switch (op) {
            case "<": return x < y;
            case ">": return x > y;
            case "<=": return x <= y;
            case ">=": return x >= y;
            case "+": v = x + y; break;
            case "-": v = x - y; break;
            case "*": v = x * y; break;
            case "/": v = x / y; break;
            case "%": v = x % y; break;
            default: throw new Problem("'" + op + "' does not apply to fractions");
        }
        return single ? (Object) (float) v : (Object) v;
    }

    private static Object cast(Object value, String type) throws Problem {
        if (type.equals("boolean") && value instanceof Boolean) return value;
        if (value == null || !numeric(value)) throw new Problem("Cannot cast " + value + " to " + type);
        Number n = number(value);
        boolean real = n instanceof Double || n instanceof Float;
        long whole = real ? (type.equals("long") ? (long) n.doubleValue() : (int) n.doubleValue()) : n.longValue();
        switch (type) {
            case "byte": return (byte) whole;
            case "short": return (short) whole;
            case "char": return (char) whole;
            case "int": return (int) whole;
            case "long": return whole;
            case "float": return n.floatValue();
            case "double": return n.doubleValue();
            default: throw new Problem("Cannot cast " + value + " to " + type);
        }
    }

    private static String string(ValueAccess a, Object plain) throws Exception {
        if (plain == null) return "null";
        if (plain instanceof String || plain instanceof Boolean || numeric(plain)) return plain.toString();
        String text = a.text(plain);
        return text == null ? a.typeName(plain) : text;
    }

    // ── Reading ─────────────────────────────────────────────────────────────

    private Node number(String sign) throws Problem {
        int start = pos;
        boolean hex = text.startsWith("0x", pos) || text.startsWith("0X", pos);
        boolean binary = text.startsWith("0b", pos) || text.startsWith("0B", pos);
        if (hex || binary) pos += 2;
        boolean real = false;
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c == '.' && !hex && pos + 1 < text.length() && Character.isDigit(text.charAt(pos + 1))) real = true;
            else if (!hex && (c == 'e' || c == 'E')) {
                real = true;
                if (pos + 1 < text.length() && (text.charAt(pos + 1) == '-' || text.charAt(pos + 1) == '+')) pos++;
            } else if (!(c == '_' || (hex ? Character.digit(c, 16) >= 0 : Character.isDigit(c)))) break;
            pos++;
        }
        String digits = text.substring(start, pos).replace("_", "");
        char suffix = pos < text.length() ? Character.toLowerCase(text.charAt(pos)) : ' ';
        Object value;
        try {
            if (suffix == 'l') {
                pos++;
                value = hex || binary
                        ? signed(sign, Long.parseUnsignedLong(digits.substring(2), hex ? 16 : 2))
                        : Long.parseLong(sign + digits);
            } else if (suffix == 'f' || suffix == 'd') {
                pos++;
                value = suffix == 'f' ? (Object) Float.parseFloat(sign + digits) : (Object) Double.parseDouble(sign + digits);
            } else if (real) {
                value = Double.parseDouble(sign + digits);
            } else if (hex || binary) {
                value = (int) signed(sign, Integer.parseUnsignedInt(digits.substring(2), hex ? 16 : 2));
            } else {
                value = Integer.parseInt(sign + digits);
            }
        } catch (NumberFormatException e) {
            throw new Problem("Not a number: " + sign + digits);
        }
        Object result = value;
        return a -> result;
    }

    private static long signed(String sign, long value) { return sign.isEmpty() ? value : -value; }

    private String string(char quote) throws Problem {
        StringBuilder out = new StringBuilder();
        pos++;
        while (pos < text.length() && text.charAt(pos) != quote) {
            char c = text.charAt(pos++);
            if (c != '\\' || pos >= text.length()) { out.append(c); continue; }
            c = text.charAt(pos++);
            switch (c) {
                case 'n': out.append('\n'); break;
                case 't': out.append('\t'); break;
                case 'r': out.append('\r'); break;
                case '0': out.append('\0'); break;
                case 'u':
                    try {
                        out.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                        pos += 4;
                    } catch (RuntimeException e) {
                        throw new Problem("Bad \\u escape");
                    }
                    break;
                default: out.append(c);
            }
        }
        if (pos >= text.length()) throw new Problem("A closing " + quote + " is missing");
        pos++;
        return out.toString();
    }

    private String word() {
        int start = pos;
        while (pos < text.length() && Character.isJavaIdentifierPart(text.charAt(pos))) pos++;
        return text.substring(start, pos);
    }

    private String typeName() throws Problem {
        String name = tryTypeName();
        if (name == null) throw new Problem("A type is missing");
        return name;
    }

    private String tryTypeName() {
        skipSpace();
        StringBuilder out = new StringBuilder();
        while (pos < text.length() && Character.isJavaIdentifierStart(text.charAt(pos))) {
            out.append(word());
            if (pos + 1 >= text.length() || text.charAt(pos) != '.'
                    || !Character.isJavaIdentifierStart(text.charAt(pos + 1))) break;
            out.append('.');
            pos++;
        }
        return out.length() == 0 ? null : out.toString();
    }

    private void skipSpace() {
        while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
    }

    private boolean peek(String token) { skipSpace(); return text.startsWith(token, pos); }

    private boolean accept(String token) {
        if (!peek(token)) return false;
        pos += token.length();
        return true;
    }

    private boolean acceptWord(String word) {
        if (!peek(word)) return false;
        int end = pos + word.length();
        if (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) return false;
        pos = end;
        return true;
    }

    private void expect(String token) throws Problem {
        if (!accept(token)) {
            throw new Problem(pos >= text.length() ? "'" + token + "' is missing at the end"
                    : "'" + token + "' expected before '" + text.substring(pos) + "'");
        }
    }
}
