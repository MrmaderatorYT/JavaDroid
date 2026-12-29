package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.ScriptLexer.Kind;
import com.ccs.javadroid.completion.ScriptLexer.Token;
import com.ccs.javadroid.completion.ScriptScope.Local;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works out the type of an expression in Groovy or Scala, well enough to list
 * what can follow a dot.
 *
 * <p>Both languages leave most types unwritten, so this reads values: what a
 * variable was assigned, what a method returns, what a list holds, and from
 * that what {@code it} is inside {@code list.each { it. }}. Where it cannot
 * tell, it says nothing rather than guessing.</p>
 */
final class ScriptTyper {

    static final class Typed {
        @Nullable final String type;
        /** The name of a class rather than a value of it. */
        final boolean isStatic;
        @Nullable final String packageName;

        private Typed(@Nullable String type, boolean isStatic, @Nullable String packageName) {
            this.type = type;
            this.isStatic = isStatic;
            this.packageName = packageName;
        }
    }

    private static final Typed UNKNOWN = new Typed(null, false, null);
    private static final int MAX_DEPTH = 24;

    final List<Token> t;
    final boolean scala;
    final TypeEnvironment env;
    final ScriptParser.ScriptFile file;
    @Nullable final TypeInfo enclosing;
    final List<Local> locals;
    /** Functions outside classes in the other files of the project. */
    final List<TypeInfo.Member> elsewhere;
    private final Set<Local> resolving = new HashSet<>();
    private final Set<TypeInfo.Member> reading = new HashSet<>();
    private int depth;

    ScriptTyper(List<Token> tokens, boolean scala, TypeEnvironment env, ScriptParser.ScriptFile file,
                @Nullable TypeInfo enclosing, List<Local> locals, List<TypeInfo.Member> elsewhere) {
        this.t = tokens;
        this.scala = scala;
        this.env = env;
        this.file = file;
        this.enclosing = enclosing;
        this.locals = locals;
        this.elsewhere = elsewhere;
    }

    private static Typed value(@Nullable String type) {
        return type == null || type.isEmpty() ? UNKNOWN : new Typed(type, false, null);
    }

    private Token at(int i) {
        return ScriptLexer.get(t, i);
    }

    TypeEnvironment.Scope scope() {
        return env.bufferScope(enclosing == null ? null : enclosing.qualifiedName);
    }

    // ── Extent of an expression ─────────────────────────────────────────────

    /** Where the expression starting at {@code from} ends; the size of the list when it does not. */
    static int expressionEnd(List<Token> t, int from) {
        int i = from;
        while (i < t.size()) {
            Token k = t.get(i);
            if (k.kind == Kind.SYMBOL) {
                if (k.is(";") || k.is(",") || k.is(")") || k.is("]") || k.is("}")) return i;
                if (k.first && i > from && !k.is(".") && !k.is("?.") && !k.is("*.")
                        && !(k.is("{") && t.get(i - 1).is("="))) return i;
                if (k.is("(") || k.is("[") || k.is("{")) {
                    i = ScriptLexer.close(t, i) + 1;
                    continue;
                }
            } else if (k.first && i > from && !continues(t.get(i - 1))) {
                return i;
            }
            i++;
        }
        return t.size();
    }

    /** An operator at the end of a line goes on to the next. */
    private static boolean continues(Token last) {
        return last.kind == Kind.SYMBOL && !last.is(")") && !last.is("]") && !last.is("}");
    }

    /** Where the chain ending at {@code last} begins: {@code a.b(c).d} from its {@code a}. */
    int receiverStart(int last) {
        int i = last;
        while (i >= 0) {
            Token k = at(i);
            if (k.is("}") || k.is(")") || k.is("]")) {
                int open = ScriptLexer.open(t, i);
                if (open < 0) return i;
                Token before = at(open - 1);
                boolean call = before.word() && !isKeyword(before.text) && !(at(open).first)
                        || (before.is(")") || before.is("]")) && !at(open).first && !k.is("}")
                        || before.is(")") && k.is("}") && !at(open).first;
                if (!call) return open;
                i = open - 1;
                continue;
            }
            if (!k.word() && k.kind != Kind.STRING && k.kind != Kind.NUMBER && k.kind != Kind.CHAR) return i + 1;
            Token before = at(i - 1);
            if (before.is(".") || before.is("?.") || before.is("*.")) {
                i -= 2;
                continue;
            }
            return before.is("new") ? i - 1 : i;
        }
        return 0;
    }

    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
            "if", "while", "for", "return", "case", "match", "yield", "else", "do", "try", "catch", "in", "switch",
            "assert", "throw", "then", "until", "to", "by"));

    private static boolean isKeyword(String word) {
        return KEYWORDS.contains(word);
    }

    /** What stands before the dot at index {@code dot}. */
    @NonNull
    Typed receiver(int dot) {
        int start = receiverStart(dot - 1);
        if (start < 0 || start >= dot) return UNKNOWN;
        int[] pos = {start};
        return postfix(pos, dot);
    }

    // ── Evaluation ──────────────────────────────────────────────────────────

    @Nullable
    String typeAt(int from) {
        if (from < 0 || from >= t.size()) return null;
        return expression(new int[] {from}, expressionEnd(t, from)).type;
    }

    private Typed expression(int[] pos, int end) {
        if (++depth > MAX_DEPTH) {
            depth--;
            return UNKNOWN;
        }
        try {
            if (at(pos[0]).is("if") && scala) {
                int j = pos[0] + 1;
                if (at(j).is("(")) j = ScriptLexer.close(t, j) + 1;
                while (j < end && !at(j).is("then") && at(j - 1).word() && !at(j).is("{")) j++;
                if (at(j).is("then")) j++;
                pos[0] = j;
                return at(j).is("{") ? block(j) : expression(pos, end);
            }
            if (at(pos[0]).is("{") && scala) return block(pos[0]);
            if (at(pos[0]).is("!")) return value(scala ? "Boolean" : "boolean");
            if (at(pos[0]).is("-")) pos[0]++;
            Typed left = postfix(pos, end);
            while (pos[0] < end) {
                Token op = at(pos[0]);
                pos[0]++;
                if (op.word()) {
                    if (op.is("as") && !scala) {
                        left = value(ScriptParser.typeName(t, pos, false));
                        continue;
                    }
                    if (op.is("instanceof") || op.is("in")) return value("boolean");
                    if (!scala || isKeyword(op.text) && !op.is("to") && !op.is("until") && !op.is("by")) return left;
                    if (op.is("match")) return UNKNOWN;
                    Typed right = postfix(pos, end);                 // a op b is a.op(b)
                    left = value(call(left.type, op.text, 1, -1, -1, right.type));
                    continue;
                }
                if (op.is("==") || op.is("!=") || op.is("<") || op.is(">") || op.is("<=") || op.is(">=")
                        || op.is("&&") || op.is("||") || op.is("===")) return value(scala ? "Boolean" : "boolean");
                if (op.is("?") || op.is("?:")) {
                    Typed then = expression(pos, end);
                    return op.is("?") ? then : left.type != null ? left : then;
                }
                Typed right = postfix(pos, end);
                if (op.is("->") && scala) {
                    left = value("Tuple2<" + orAny(left.type) + ", " + orAny(right.type) + ">");
                } else if (op.is("::") && scala) {
                    left = right.type != null ? right : left;
                } else if (op.is("+") || op.is("-") || op.is("*") || op.is("/") || op.is("%")) {
                    left = value(arithmetic(op.text, left.type, right.type));
                } else if (op.is("..") || op.is("..<")) {
                    left = value("java.util.List<" + orAny(box(left.type)) + ">");
                } else if (!op.is("+=")) {
                    return left;
                }
            }
            return left;
        } finally {
            depth--;
        }
    }

    /** The last expression between the braces. */
    private Typed block(int open) {
        int close = ScriptLexer.close(t, open);
        int from = open + 1;
        for (int i = open + 1; i < close; i++) {
            if (at(i).is("=>") && scala || at(i).is("->") && !scala) {
                from = i + 1;
                break;
            }
            if (at(i).first && i > open + 1) break;
        }
        int last = from;
        for (int i = from; i < close; ) {
            last = i;
            int next = expressionEnd(t, i);
            i = Math.max(next, i + 1);
            while (at(i).is(";") && i < close) i++;
        }
        if (last >= close || at(last).is("val") || at(last).is("def") || at(last).is("var")) return UNKNOWN;
        if (at(last).is("return")) last++;
        ScriptTyper inside = inside(last);
        return inside == null ? UNKNOWN
                : inside.expression(new int[] {last}, Math.min(close, Math.max(expressionEnd(t, last), last + 1)));
    }

    /** Sees the names of the block at {@code i}, which are out of scope at the caret. */
    @Nullable
    private ScriptTyper inside(int i) {
        if (depth + 1 > MAX_DEPTH) return null;
        ScriptTyper typer = new ScriptTyper(t, scala, env, file, enclosing,
                ScriptScope.locals(new ArrayList<>(t.subList(0, i)), scala), elsewhere);
        typer.depth = depth + 1;
        return typer;
    }

    private String arithmetic(String op, @Nullable String a, @Nullable String b) {
        if (op.equals("+") && (isText(a) || isText(b))) return "String";
        if (a == null) return b;
        if (isText(a)) return a;
        if (op.equals("/") && !scala && !isFloating(a) && !isFloating(b)) return "BigDecimal";
        return isFloating(b) ? b : a;
    }

    private static boolean isFloating(@Nullable String type) {
        if (type == null) return false;
        String s = Types.simpleName(type);
        return s.equalsIgnoreCase("double") || s.equalsIgnoreCase("float") || s.equals("BigDecimal");
    }

    static boolean isText(@Nullable String type) {
        return type != null && (type.equals("String") || type.equals("java.lang.String") || type.equals("GString"));
    }

    private static String orAny(@Nullable String type) {
        return type == null ? "Object" : type;
    }

    @Nullable
    private String box(@Nullable String type) {
        return type != null && !scala && Types.isPrimitive(type) ? Types.simpleName(Types.box(type)) : type;
    }

    private Typed postfix(int[] pos, int end) {
        Typed left = primary(pos, end);
        while (pos[0] < end) {
            Token k = at(pos[0]);
            if (k.is(".") || k.is("?.") || k.is("*.")) {
                Token name = at(pos[0] + 1);
                if (!name.word() || pos[0] + 1 >= end) return left;
                pos[0] += 2;
                left = member(left, name.text, pos, end, k.is("*."));
                continue;
            }
            if (k.first) return left;
            if (k.is("[") && !scala) {
                int close = ScriptLexer.close(t, pos[0]);
                pos[0] = close + 1;
                left = value(indexed(left.type));
                continue;
            }
            if (k.is("(") && scala && left.type != null) {
                pos[0] = ScriptLexer.close(t, pos[0]) + 1;
                left = value(left.isStatic ? left.type : call(left.type, "apply", 1, -1, -1, null));
                continue;
            }
            return left;
        }
        return left;
    }

    private Typed primary(int[] pos, int end) {
        int i = pos[0];
        Token k = at(i);
        pos[0]++;
        switch (k.kind) {
            case STRING:
                return value("String");
            case CHAR:
                return value("Char");
            case NUMBER:
                return value(number(k.text));
            case SYMBOL:
                if (k.is("(")) {
                    int close = ScriptLexer.close(t, i);
                    pos[0] = close + 1;
                    List<Integer> parts = parts(i, close);
                    if (scala && parts.size() > 1) {
                        List<String> types = new ArrayList<>();
                        for (int p : parts) types.add(orAny(typeAt(p)));
                        return value("Tuple" + parts.size() + "<" + String.join(", ", types) + ">");
                    }
                    return parts.isEmpty() ? value(scala ? "Unit" : null)
                            : expression(new int[] {i + 1}, Math.min(close, end));
                }
                if (k.is("[") && !scala) {
                    pos[0] = ScriptLexer.close(t, i) + 1;
                    return value(literal(i, pos[0] - 1));
                }
                if (k.is("{") && !scala) {
                    pos[0] = ScriptLexer.close(t, i) + 1;
                    return value("groovy.lang.Closure");
                }
                return UNKNOWN;
            default:
                break;
        }
        switch (k.text) {
            case "true":
            case "false":
                return value(scala ? "Boolean" : "boolean");
            case "null":
                return UNKNOWN;
            case "this":
                return value(enclosing == null ? null : selfType(enclosing));
            case "super":
                return value(enclosing == null ? null : enclosing.superType != null ? enclosing.superType : "Object");
            case "new": {
                String type = ScriptParser.typeName(t, pos, scala);
                if (at(pos[0]).is("(")) pos[0] = ScriptLexer.close(t, pos[0]) + 1;
                else if (at(pos[0]).is("[")) {
                    pos[0] = ScriptLexer.close(t, pos[0]) + 1;
                    type += "[]";
                }
                if (at(pos[0]).is("{")) pos[0] = ScriptLexer.close(t, pos[0]) + 1;
                return value(type);
            }
            case "for":
                return UNKNOWN;
            case "_":
                return scala ? value(underscore(i)) : UNKNOWN;
            default:
                return named(k.text, i, pos, end);
        }
    }

    private String number(String text) {
        char last = Character.toLowerCase(text.charAt(text.length() - 1));
        boolean hex = text.startsWith("0x") || text.startsWith("0X");
        if (last == 'l') return scala ? "Long" : "long";
        if (!hex && last == 'f') return scala ? "Float" : "float";
        if (!hex && last == 'd') return scala ? "Double" : "double";
        if (!hex && last == 'g') return "BigInteger";
        if (!hex && (text.indexOf('.') >= 0 || text.indexOf('e') > 0)) return scala ? "Double" : "BigDecimal";
        return scala ? "Int" : "int";
    }

    /** Where each of the comma-separated parts between two brackets begins. */
    private List<Integer> parts(int open, int close) {
        List<Integer> out = new ArrayList<>();
        if (open + 1 >= close) return out;
        out.add(open + 1);
        for (int i = open + 1; i < close; i++) {
            Token k = at(i);
            if (k.is("(") || k.is("[") || k.is("{")) i = ScriptLexer.close(t, i);
            else if (k.is(",")) out.add(i + 1);
        }
        return out;
    }

    /** Groovy's {@code [1, 2]} and {@code [a: 1]}. */
    private String literal(int open, int close) {
        if (at(open + 1).is(":") && open + 2 == close) return "java.util.Map";
        List<Integer> parts = parts(open, close);
        if (parts.isEmpty()) return "java.util.List";
        int first = parts.get(0);
        if (at(first).is("(") && at(ScriptLexer.close(t, first) + 1).is(":") || at(first + 1).is(":")) {
            String key = at(first).word() ? "String" : box(typeAt2(first));
            int value = at(first).is("(") ? ScriptLexer.close(t, first) + 2 : first + 2;
            return "java.util.Map<" + orAny(key) + ", " + orAny(box(typeAt(value))) + ">";
        }
        String item = box(typeAt(first));
        return item == null ? "java.util.List" : "java.util.List<" + item + ">";
    }

    @Nullable
    private String typeAt2(int single) {
        return primary(new int[] {single}, single + 1).type;
    }

    @Nullable
    private String indexed(@Nullable String type) {
        if (type == null) return null;
        if (Types.isArray(type)) return Types.componentType(type);
        if (isText(type)) return type;
        List<String> map = asSuper(type, "java.util.Map");
        if (map != null) return map.size() == 2 ? map.get(1) : null;
        return elementOf(type);
    }

    // ── Names ───────────────────────────────────────────────────────────────

    @Nullable
    Local local(String name) {
        for (Local l : locals) if (l.name.equals(name)) return l;
        return null;
    }

    private Typed named(String name, int i, int[] pos, int end) {
        Local local = local(name);
        if (local != null && !at(i - 1).is("new")) {
            if (at(pos[0]).is("(") && !at(pos[0]).first && local.signature != null) {
                pos[0] = ScriptLexer.close(t, pos[0]) + 1;
            }
            return value(typeOf(local));
        }
        boolean call = at(pos[0]).is("(") && !at(pos[0]).first && pos[0] < end;
        if (scala && at(pos[0]).is("[")) {                            // List[Int]()
            int[] type = {i};
            String written = ScriptParser.typeName(t, type, true);
            if (at(type[0]).is("(") || at(type[0]).is(".")) {
                boolean applied = at(type[0]).is("(");
                pos[0] = applied ? ScriptLexer.close(t, type[0]) + 1 : type[0];
                if (env.resolve(written, scope()) != null) return applied ? value(written) : new Typed(written, true, null);
            }
            call = false;
        }
        for (TypeInfo owner = enclosing; owner != null; owner = env.findQualified(owner.outerName)) {
            Typed found = memberOf(owner.qualifiedName, name, pos, end, call, false);
            if (found != null) return found;
        }
        for (List<TypeInfo.Member> members : Arrays.asList(file.topLevel, elsewhere)) {
            for (TypeInfo.Member m : members) {
                if (!m.name.equals(name)) continue;
                if (call) pos[0] = ScriptLexer.close(t, pos[0]) + 1;
                return value(typeOf(m));
            }
        }
        if (scala && call) {
            String made = factory(name, pos[0]);
            if (made != null) {
                pos[0] = ScriptLexer.close(t, pos[0]) + 1;
                return value(made);
            }
        }
        if (name.equals("None") && scala) return value("Option");
        if (name.equals("Nil") && scala) return value("List");
        TypeInfo type = env.resolve(name, scope());
        if (type != null && !type.packageName.equals("gdk")) {
            if (scala && call) {                                      // Point(1, 2)
                pos[0] = ScriptLexer.close(t, pos[0]) + 1;
                return value(type.qualifiedName);
            }
            return new Typed(ownName(type), true, null);
        }
        // java.util.List: a package until something in it is a class.
        StringBuilder qualified = new StringBuilder(name);
        int p = pos[0];
        while (at(p).is(".") && at(p + 1).word() && p + 1 < end) {
            qualified.append('.').append(at(p + 1).text);
            p += 2;
            TypeInfo found = env.findQualified(qualified.toString());
            if (found != null) {
                pos[0] = p;
                return new Typed(found.qualifiedName, true, null);
            }
        }
        if (!call && Character.isLowerCase(name.charAt(0)) && p >= end) {
            pos[0] = p;
            return new Typed(null, false, qualified.toString());
        }
        return UNKNOWN;
    }

    /** Tables are named shortly, as the language writes them; everything else in full. */
    private static String ownName(TypeInfo type) {
        return type.qualifiedName;
    }

    private static String selfType(TypeInfo type) {
        return type.typeParameters.isEmpty() ? type.qualifiedName
                : type.qualifiedName + "<" + String.join(", ", type.typeParameters) + ">";
    }

    /** {@code List(1, 2)}, {@code Map("a" -> 1)}, {@code Some(x)}: a class called by its name. */
    @Nullable
    private String factory(String name, int open) {
        int close = ScriptLexer.close(t, open);
        List<Integer> parts = parts(open, close);
        String first = parts.isEmpty() ? null : typeAt(parts.get(0));
        if (name.equals("Map")) {
            List<String> pair = first == null ? Collections.<String>emptyList() : Types.typeArguments(first);
            return pair.size() == 2 ? "Map<" + pair.get(0) + ", " + pair.get(1) + ">" : "Map";
        }
        if (name.equals("Some") || name.equals("Option")) return "Option<" + orAny(first) + ">";
        if (name.equals("Try") || name.equals("Future")) return name + "<" + orAny(first) + ">";
        if (name.equals("Array")) return orAny(first) + "[]";
        if (Arrays.asList(ScriptLibrary.SCALA_COLLECTIONS).contains(name)) {
            return first == null ? name : name + "<" + first + ">";
        }
        return null;
    }

    @Nullable
    String typeOf(TypeInfo.Member m) {
        if (!m.type.isEmpty()) return m.type;
        Integer value = file.values.get(m);
        if (value == null || !reading.add(m)) return null;
        try {
            // Written in the whole file, which may hold it below the caret.
            ScriptTyper whole = new ScriptTyper(file.tokens, scala, env, file, enclosing,
                    Collections.<Local>emptyList(), elsewhere);
            whole.reading.addAll(reading);
            whole.depth = depth + 1;
            return whole.typeAt(value);
        } finally {
            reading.remove(m);
        }
    }

    @Nullable
    String typeOf(Local local) {
        if (!local.type.isEmpty() && local.from == ScriptScope.From.WRITTEN) return local.type;
        if (!resolving.add(local)) return null;
        try {
            switch (local.from) {
                case VALUE:
                    return local.at < 0 ? null : typeAt(local.at);
                case ELEMENT: {
                    String type = local.at < 0 ? null : typeAt(local.at);
                    return component(elementOf(type), local);
                }
                case LAMBDA:
                    return lambda(local.at, local.index, local.count);
                case PATTERN:
                    if (!local.type.isEmpty()) return field(local.type, local.index);
                    return component(typeAt(local.at), local);
                default:
                    return null;
            }
        } finally {
            resolving.remove(local);
        }
    }

    /** One part of a tuple or a list taken apart by {@code (a, b)}. */
    @Nullable
    private String component(@Nullable String type, Local local) {
        if (local.count < 2 || type == null) return type;
        List<String> parts = Types.typeArguments(type);
        if (Types.simpleName(Types.erasure(type)).startsWith("Tuple")) {
            return local.index < parts.size() ? parts.get(local.index) : null;
        }
        return elementOf(type);
    }

    /** What {@code case Circle(r)} takes out: the constructor's parameters, in order. */
    @Nullable
    private String field(String className, int index) {
        if (className.equals("Some")) return null;
        TypeInfo type = env.resolve(className, scope());
        if (type == null) return null;
        for (TypeInfo.Member m : type.members) {
            if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR && index < m.paramTypes.size()) return m.paramTypes.get(index);
        }
        return null;
    }

    // ── Closures ────────────────────────────────────────────────────────────

    /** The type of a parameter of the closure whose brace, bracket or parameter is at {@code at}. */
    @Nullable
    private String lambda(int at, int index, int count) {
        int open = at;
        // From the parameter to the bracket the closure is in.
        if (!at(open).is("{")) {
            open = at - 1;
            while (open >= 0 && !at(open).is("{") && !at(open).is("(")) {
                open = at(open).is(")") || at(open).is("]") || at(open).is("}")
                        ? ScriptLexer.open(t, open) - 1 : open - 1;
            }
        }
        if (open < 0) return null;
        if (at(open - 1).is("match")) return component2(typeBefore(open - 1), index, count);
        int name = open - 1;
        if (at(name).is(")")) name = ScriptLexer.open(t, name) - 1;     // foldLeft(0)( … ), inject(0) { … }
        if (!at(name).word()) return null;
        Token dot = at(name - 1);
        String receiver;
        if (dot.is(".") || dot.is("?.")) receiver = receiver(name - 1).type;
        else if (scala && at(name - 1).word()) receiver = typeBefore(name);       // xs map { … }
        else return null;
        return parameter(receiver, at(name).text, index, count, name);
    }

    @Nullable
    private String typeBefore(int i) {
        int start = receiverStart(i - 1);
        return start < 0 || start >= i ? null : postfix(new int[] {start}, i).type;
    }

    /** {@code _} stands for the only parameter of the call around it. */
    @Nullable
    private String underscore(int i) {
        return lambda(i, 0, 1);
    }

    @Nullable
    private String component2(@Nullable String type, int index, int count) {
        if (count < 2 || type == null) return type;
        List<String> parts = Types.typeArguments(type);
        return index < parts.size() ? parts.get(index) : null;
    }

    @Nullable
    private String parameter(@Nullable String receiver, String method, int index, int count, int name) {
        if (receiver == null) return null;
        if (scala) {
            if (method.startsWith("fold") || method.startsWith("scan")) {
                String element = elementOf(receiver);
                boolean right = method.endsWith("Right");
                if (index == (right ? 0 : 1) && count == 2) return element;
                return at(name + 1).is("(") ? typeAt(name + 2) : null;
            }
            if (method.equals("onComplete")) return "Try<" + orAny(elementOf(receiver)) + ">";
            if (method.startsWith("reduce") || method.equals("sortWith")) return elementOf(receiver);
            return component2(elementOf(receiver), index, count);
        }
        switch (method) {
            case "with":
            case "tap":
                return receiver;
            case "times":
            case "upto":
            case "downto":
            case "step":
                return "Integer";
            case "eachLine":
            case "withWriter":
            case "withReader":
            case "withPrintWriter":
            case "eachFile":
            case "eachFileRecurse":
            case "eachDir":
            case "eachFileMatch":
                return method.equals("eachLine") ? index == 0 ? "String" : "Integer"
                        : method.equals("withWriter") ? "java.io.BufferedWriter"
                        : method.equals("withReader") ? "java.io.BufferedReader"
                        : method.equals("withPrintWriter") ? "java.io.PrintWriter" : "java.io.File";
            default:
                break;
        }
        boolean inject = method.equals("inject");
        if (inject && index == 0) return at(name + 1).is("(") ? typeAt(name + 2) : elementOf(receiver);
        if (inject) index--;
        List<String> map = asSuper(receiver, "java.util.Map");
        if (map != null) {
            if (map.size() != 2) return count > 1 ? null : "java.util.Map.Entry";
            boolean pair = count == (method.equals("eachWithIndex") || inject ? 3 : 2);
            if (pair) return index < 2 ? map.get(index) : "Integer";
            return index == 0 ? "java.util.Map.Entry<" + map.get(0) + ", " + map.get(1) + ">" : "Integer";
        }
        if (method.equals("eachWithIndex") && index == 1) return "Integer";
        if (method.equals("collate") || method.equals("groupBy") && count > 1) return null;
        return elementOf(receiver);
    }

    // ── Members ─────────────────────────────────────────────────────────────

    private Typed member(Typed left, String name, int[] pos, int end, boolean spread) {
        boolean call = at(pos[0]).is("(") && !at(pos[0]).first && pos[0] < end;
        if (left.packageName != null) {
            String qualified = left.packageName + "." + name;
            TypeInfo type = env.findQualified(qualified);
            return type != null ? new Typed(qualified, true, null) : new Typed(null, false, qualified);
        }
        if (left.type == null) {
            if (call) pos[0] = ScriptLexer.close(t, pos[0]) + 1;
            if (at(pos[0]).is("{") && !at(pos[0]).first) pos[0] = ScriptLexer.close(t, pos[0]) + 1;
            return UNKNOWN;
        }
        String type = spread ? elementOf(left.type) : left.type;
        if (left.isStatic) {
            if (name.equals("class")) return value("java.lang.Class");
            TypeInfo owner = env.resolve(type, scope());
            if (owner != null) {
                TypeInfo nested = env.nestedType(owner, name);
                if (nested != null) {
                    if (call && scala) {
                        pos[0] = ScriptLexer.close(t, pos[0]) + 1;
                        return value(nested.qualifiedName);
                    }
                    return new Typed(nested.qualifiedName, true, null);
                }
                if (scala && owner.packageName.equals("scala")) {     // List.empty[Int], List.fill(3)(0)
                    int[] at = {pos[0]};
                    String item = null;
                    if (at(at[0]).is("[")) {
                        at[0]++;
                        item = ScriptParser.typeName(t, at, true);
                        at[0]++;
                    }
                    while (at(at[0]).is("(") && !at(at[0]).first) {
                        if (item == null) item = typeAt(at[0] + 1);
                        at[0] = ScriptLexer.close(t, at[0]) + 1;
                    }
                    pos[0] = at[0];
                    return value(item == null ? owner.simpleName : owner.simpleName + "<" + item + ">");
                }
            }
        }
        Typed found = memberOf(type, name, pos, end, call, left.isStatic);
        if (found == null) {
            if (call) pos[0] = ScriptLexer.close(t, pos[0]) + 1;
            return UNKNOWN;
        }
        return spread && found.type != null ? value("java.util.List<" + orAny(box(found.type)) + ">") : found;
    }

    /** The member and, when it is called, the call; null when the type has none of that name. */
    @Nullable
    private Typed memberOf(@Nullable String type, String name, int[] pos, int end, boolean call, boolean isStatic) {
        int open = pos[0];
        int arguments = 0;
        int after = open;
        int closure = -1;
        if (call) {
            int close = ScriptLexer.close(t, open);
            arguments = parts(open, close).size();
            after = close + 1;
            if (arguments > 0 && at(open + 1).word() | at(open + 1).is("(")) closure = open;
        }
        while (scala && at(after).is("(") && !at(after).first && after < end && call) {
            closure = after;
            after = ScriptLexer.close(t, after) + 1;
        }
        boolean trailing = at(after).is("{") && !at(after).first && after < end;
        if (trailing) {
            closure = after;
            after = ScriptLexer.close(t, after) + 1;
            arguments++;
        }
        List<MemberCollector.Found> members = membersOf(type);
        if (!hasMember(members, name)) return null;
        pos[0] = after;
        String first = call && arguments > (trailing ? 1 : 0) ? typeAt(open + 1) : null;
        return value(result(members, name, call || trailing, arguments, closure, first));
    }

    private boolean hasMember(List<MemberCollector.Found> members, String name) {
        String getter = getter(name);
        for (MemberCollector.Found f : members) {
            if (f.member.kind == TypeInfo.Member.Kind.CONSTRUCTOR) continue;
            if (f.member.name.equals(name) || !scala && f.member.name.equals(getter)) return true;
        }
        return false;
    }

    static String getter(String property) {
        return property.isEmpty() ? "" : "get" + Character.toUpperCase(property.charAt(0)) + property.substring(1);
    }

    @Nullable
    private String call(@Nullable String type, String name, int arguments, int closure, int unused, @Nullable String first) {
        return type == null ? null : result(membersOf(type), name, true, arguments, closure, first);
    }

    @Nullable
    private String result(List<MemberCollector.Found> members, String name, boolean call, int arguments,
                          int closure, @Nullable String first) {
        MemberCollector.Found best = null;
        String getter = scala ? "" : getter(name);
        for (MemberCollector.Found f : members) {
            TypeInfo.Member m = f.member;
            if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR) continue;
            boolean named = m.name.equals(name);
            if (!named && (call || !m.name.equals(getter) || !m.paramTypes.isEmpty())) continue;
            if (best == null || m.isMethod() == call && m.paramTypes.size() == arguments
                    && !(best.member.isMethod() == call && best.member.paramTypes.size() == arguments)) best = f;
        }
        if (best == null) return null;
        String type = best.type;
        if (type.isEmpty()) return typeOf(best.member);
        if (type.equals("Z")) return first;
        if (best.owner.packageName.equals("gdk") || best.owner.packageName.equals("scala")) {
            boolean result = mentions(type, "R");
            boolean inner = mentions(type, "RE");
            if (result || inner) {
                String made = closure < 0 ? null : at(closure).is("{") ? block(closure).type : argument(closure);
                Map<String, String> bindings = new HashMap<>();
                bindings.put("R", orAny(box(made)));
                String element = made == null ? null : elementOf(made);
                bindings.put("RE", orAny(element));
                type = Types.substitute(type, bindings);
            }
        }
        return type;
    }

    private static boolean mentions(String type, String variable) {
        int i = -1;
        while ((i = type.indexOf(variable, i + 1)) >= 0) {
            boolean before = i > 0 && Character.isJavaIdentifierPart(type.charAt(i - 1));
            int after = i + variable.length();
            if (!before && (after >= type.length() || !Character.isJavaIdentifierPart(type.charAt(after)))) return true;
        }
        return false;
    }

    /** What {@code (x => x.name)} or {@code (_.name)} returns. */
    @Nullable
    private String argument(int open) {
        int close = ScriptLexer.close(t, open);
        for (int i = open + 1; i < close; i++) {
            if (at(i).is("=>")) {
                ScriptTyper inside = inside(i + 1);
                return inside == null ? null : inside.typeAt(i + 1);
            }
            if (at(i).is("(") || at(i).is("{")) i = ScriptLexer.close(t, i);
        }
        return typeAt(open + 1);
    }

    /** Every member a value of the type has, what the language adds included. */
    @NonNull
    List<MemberCollector.Found> membersOf(@Nullable String type) {
        if (type == null) return Collections.emptyList();
        List<MemberCollector.Found> out = new ArrayList<>();
        TypeEnvironment.Scope in = scope();
        String boxed = scala ? scalaName(type) : Types.isPrimitive(type) ? Types.box(type) : type;
        for (String extra : additions(boxed)) {
            // The tables add to java.util.List; they do not hide what it has.
            out.addAll(MemberCollector.collect(env, extra, in));
        }
        List<MemberCollector.Found> own = MemberCollector.collect(env, boxed, in);
        Set<String> seen = new HashSet<>();
        for (MemberCollector.Found f : own) seen.add(f.member.signatureKey());
        List<MemberCollector.Found> all = new ArrayList<>(own);
        for (MemberCollector.Found f : out) {
            if (f.depth < MemberCollector.OBJECT_DEPTH && seen.add(f.member.signatureKey())) all.add(f);
        }
        return all;
    }

    /** {@code int} from a Java method is {@code Int} here, and a library's own List is the table's. */
    private String scalaName(String type) {
        if (Types.isArray(type)) return type;
        switch (type) {
            case "int": case "java.lang.Integer": return "scala.Int";
            case "long": case "java.lang.Long": return "scala.Long";
            case "double": case "java.lang.Double": return "scala.Double";
            case "float": return "scala.Float";
            case "boolean": case "java.lang.Boolean": return "scala.Boolean";
            case "char": return "scala.Char";
            case "byte": return "scala.Byte";
            case "short": return "scala.Short";
            case "void": return "scala.Unit";
            default: break;
        }
        String erased = Types.erasure(type);
        if (erased.startsWith("scala.") && erased.lastIndexOf('.') > 5) {
            String shortName = "scala." + Types.simpleName(erased);
            if (env.current.byQualifiedName(shortName) != null) return shortName + type.substring(erased.length());
        }
        return type;
    }

    private List<String> additions(String type) {
        List<String> out = new ArrayList<>();
        if (scala) {
            if (isText(type)) out.add("scala.Text_");
            else if (Types.isArray(type)) out.add("scala.Array<" + Types.componentType(type) + ">");
            out.add("scala.Any_");
            return out;
        }
        if (Types.isArray(type)) out.add("gdk.AnyIterable<" + Types.componentType(type) + ">");
        else if (isText(type) || asSuper(type, "java.lang.CharSequence") != null) out.add("gdk.AnyText");
        else {
            List<String> map = asSuper(type, "java.util.Map");
            List<String> items = map != null ? null : asSuper(type, "java.lang.Iterable");
            if (map != null) out.add(map.size() == 2 ? "gdk.AnyMap<" + map.get(0) + ", " + map.get(1) + ">" : "gdk.AnyMap");
            if (items != null) out.add(items.size() == 1 ? "gdk.AnyIterable<" + items.get(0) + ">" : "gdk.AnyIterable");
            if (asSuper(type, "java.lang.Number") != null) out.add("gdk.AnyNumber");
            if (asSuper(type, "java.io.File") != null || asSuper(type, "java.nio.file.Path") != null) out.add("gdk.AnyFile");
            if (asSuper(type, "java.io.InputStream") != null || asSuper(type, "java.io.Reader") != null
                    || type.equals("java.net.URL") || type.equals("URL")) out.add("gdk.AnyStream");
            if (Types.erasure(type).endsWith("Closure")) out.add("gdk.AnyClosure");
        }
        out.add("gdk.AnyObject");
        return out;
    }

    /** What iterating over a value of the type gives. */
    @Nullable
    String elementOf(@Nullable String type) {
        if (type == null) return null;
        if (Types.isArray(type)) return Types.componentType(type);
        if (scala) {
            String name = Types.simpleName(Types.erasure(type));
            if (isText(type)) return "Char";
            if (name.equals("Range")) return "Int";
            List<String> args = Types.typeArguments(type);
            if (name.equals("Map")) return args.size() == 2 ? "Tuple2<" + args.get(0) + ", " + args.get(1) + ">" : null;
            if (name.equals("Either")) return args.size() == 2 ? args.get(1) : null;
            if (!args.isEmpty()) return args.get(0);
        } else if (isText(type)) {
            return "String";
        }
        List<String> items = asSuper(type, "java.lang.Iterable");
        if (items == null) items = asSuper(type, "java.util.Iterator");
        if (items == null) items = asSuper(type, "java.util.stream.Stream");
        return items != null && items.size() == 1 && !items.get(0).equals("?") ? items.get(0) : null;
    }

    /**
     * The type arguments {@code type} gives to one of its supertypes: {@code [String]}
     * for {@code ArrayList<String>} seen as an Iterable. Null when it is not one.
     */
    @Nullable
    List<String> asSuper(@Nullable String type, String target) {
        return type == null ? null : asSuper(type, target, scope(), null, 0);
    }

    @Nullable
    private List<String> asSuper(String type, String target, TypeEnvironment.Scope in, @Nullable TypeInfo child, int hops) {
        if (hops > 16 || Types.isArray(type)) return null;
        TypeInfo info = child == null ? env.resolve(type, in) : env.resolveSupertype(child, type, in);
        if (info == null) return null;
        List<String> args = Types.typeArguments(type);
        if (info.qualifiedName.equals(target)) {
            List<String> out = new ArrayList<>();
            for (String a : args) out.add(Types.upperBound(a));
            return out;
        }
        Map<String, String> bindings = new HashMap<>();
        if (args.size() == info.typeParameters.size()) {
            for (int i = 0; i < args.size(); i++) bindings.put(info.typeParameters.get(i), args.get(i));
        } else {
            for (String p : info.typeParameters) bindings.put(p, "?");
        }
        List<String> parents = new ArrayList<>(info.interfaces);
        if (info.superType != null) parents.add(0, info.superType);
        TypeEnvironment.Scope inner = TypeEnvironment.Scope.of(info);
        for (String parent : parents) {
            List<String> found = asSuper(Types.substitute(parent, bindings), target, inner, info, hops + 1);
            if (found != null) return found;
        }
        return null;
    }

    static boolean isStatic(TypeInfo.Member m) {
        return Modifier.isStatic(m.modifiers);
    }
}
