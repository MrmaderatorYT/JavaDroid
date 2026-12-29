package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.ScriptLexer.Kind;
import com.ccs.javadroid.completion.ScriptLexer.Token;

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
 * The declarations of a Groovy or Scala file: classes, their members, functions
 * outside any class.
 *
 * <p>They come out as the {@link TypeInfo}s Java completion uses, types written
 * the Java way ({@code Map<String, Integer>} for {@code Map[String, Int]}), so
 * that everything which walks a class hierarchy works on them unchanged.
 * Bodies are skipped, and what is not understood is stepped over.</p>
 */
final class ScriptParser {

    static final class ScriptFile {
        final SourceParser.ParsedFile parsed = new SourceParser.ParsedFile();
        /** Functions and values outside any class. */
        final List<TypeInfo.Member> topLevel = new ArrayList<>();
        /** Where the body of each type is, for finding the one around the caret. */
        final Map<TypeInfo, int[]> bodies = new HashMap<>();
        /** Qualified names that a Scala {@code object} stands for. */
        final Set<String> objects = new HashSet<>();
        /** And those that a class does: a name may be both. */
        final Set<String> classes = new HashSet<>();
        /** The type a member without a written one gets its value from: {@code [from, to)} in the tokens. */
        final Map<TypeInfo.Member, Integer> values = new HashMap<>();
        List<Token> tokens = Collections.emptyList();

        /** The innermost type whose body holds the offset. */
        @Nullable
        TypeInfo typeAt(int offset) {
            TypeInfo best = null;
            int size = Integer.MAX_VALUE;
            for (Map.Entry<TypeInfo, int[]> e : bodies.entrySet()) {
                int[] body = e.getValue();
                if (offset < body[0] || offset > body[1] || body[1] - body[0] >= size) continue;
                best = e.getKey();
                size = body[1] - body[0];
            }
            return best;
        }
    }

    private static final Set<String> MODIFIERS = new HashSet<>(Arrays.asList(
            "public", "private", "protected", "static", "final", "abstract", "synchronized", "transient",
            "volatile", "native", "strictfp", "override", "implicit", "lazy", "sealed", "open", "inline",
            "transparent", "opaque", "infix"));
    private static final Set<String> TYPE_WORDS = new HashSet<>(Arrays.asList(
            "class", "interface", "trait", "enum", "object", "record"));

    private final List<Token> t;
    private final boolean scala;
    private final ScriptFile file = new ScriptFile();

    private ScriptParser(List<Token> tokens, boolean scala) {
        this.t = tokens;
        this.scala = scala;
    }

    @NonNull
    static ScriptFile parse(@NonNull CharSequence source, boolean scala) {
        ScriptParser parser = new ScriptParser(ScriptLexer.all(source, scala), scala);
        parser.file.tokens = parser.t;
        parser.body(0, parser.t.size(), null, false);
        for (TypeInfo type : parser.file.parsed.types) type.imports = parser.file.parsed.imports;
        return parser.file;
    }

    private Token at(int i) {
        return ScriptLexer.get(t, i);
    }

    // ── Bodies ──────────────────────────────────────────────────────────────

    private void body(int i, int end, @Nullable TypeInfo owner, boolean objectBody) {
        int modifiers = 0;
        boolean caseWord = false;
        while (i < end) {
            Token k = at(i);
            if (k.kind == Kind.SYMBOL) {
                if (k.text.equals("@")) {
                    i = dotted(i + 1);
                    if (at(i).is("(")) i = ScriptLexer.close(t, i) + 1;
                    continue;
                }
                modifiers = 0;
                caseWord = false;
                i = k.text.equals("{") || k.text.equals("(") || k.text.equals("[")
                        ? ScriptLexer.close(t, i) + 1 : i + 1;
                continue;
            }
            if (!k.word()) {
                i++;
                continue;
            }
            if (k.text.equals("package") && owner == null) {
                int to = dotted(i + 1);
                String name = join(i + 1, to);
                String before = file.parsed.packageName;
                file.parsed.packageName = before.isEmpty() ? name : before + "." + name;
                i = to;
                continue;
            }
            if (k.text.equals("import")) {
                i = importLine(i + 1);
                continue;
            }
            if (MODIFIERS.contains(k.text)) {
                modifiers |= modifier(k.text);
                i++;
                if (scala && at(i).is("[")) i = ScriptLexer.close(t, i) + 1;    // private[pkg]
                continue;
            }
            if (scala && k.text.equals("case")) {
                if (at(i + 1).is("class") || at(i + 1).is("object")) {
                    caseWord = true;
                    i++;
                    continue;
                }
                if (owner != null && owner.kind == TypeInfo.Kind.ENUM) {
                    i++;
                    while (at(i).word()) {
                        owner.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.ENUM_CONSTANT, at(i).text,
                                owner.qualifiedName, null, null, Modifier.PUBLIC | Modifier.STATIC, false));
                        i++;
                        if (at(i).is("(")) i = ScriptLexer.close(t, i) + 1;
                        if (!at(i).is(",")) break;
                        i++;
                    }
                    continue;
                }
            }
            if (TYPE_WORDS.contains(k.text) && at(i + 1).word()
                    && (scala || !k.text.equals("object")) && !at(i - 1).is(".")) {
                i = type(i, end, owner, modifiers, caseWord);
                modifiers = 0;
                caseWord = false;
                continue;
            }
            int next = scala ? scalaMember(i, end, owner, modifiers, objectBody)
                    : groovyMember(i, end, owner, modifiers);
            modifiers = 0;
            caseWord = false;
            i = Math.max(next, i + 1);
        }
    }

    private static int modifier(String word) {
        switch (word) {
            case "private":   return Modifier.PRIVATE;
            case "protected": return Modifier.PROTECTED;
            case "static":    return Modifier.STATIC;
            case "abstract":  return Modifier.ABSTRACT;
            case "final":     return Modifier.FINAL;
            case "public":    return Modifier.PUBLIC;
            default:          return 0;
        }
    }

    private int importLine(int i) {
        boolean isStatic = at(i).is("static");
        if (isStatic) i++;
        int to = i;
        while (at(to).word() || at(to).is(".") || at(to).is("*")) {
            if (at(to).first && to > i) break;
            to++;
        }
        String name = join(i, to);
        if (scala && at(to).is("{")) {
            int close = ScriptLexer.close(t, to);
            for (int j = to + 1; j < close; j++) {
                Token k = at(j);
                if (!k.word() || at(j - 1).is("=>") || at(j - 1).is("as")) continue;
                if (k.is("as")) continue;
                add(name + (k.is("_") ? "*" : k.text), false);
            }
            return close + 1;
        }
        if (name.endsWith("._")) name = name.substring(0, name.length() - 1) + "*";
        add(name, isStatic);
        if (at(to).is(",")) return importLine(to + 1);
        return to;
    }

    private void add(String name, boolean isStatic) {
        if (name.isEmpty() || name.endsWith(".")) return;
        (isStatic ? file.parsed.staticImports : file.parsed.imports).add(name);
    }

    private int type(int i, int end, @Nullable TypeInfo owner, int modifiers, boolean caseWord) {
        Token keyword = at(i);
        Token name = at(i + 1);
        TypeInfo.Kind kind = keyword.is("interface") || keyword.is("trait") ? TypeInfo.Kind.INTERFACE
                : keyword.is("enum") ? TypeInfo.Kind.ENUM : keyword.is("record") ? TypeInfo.Kind.RECORD
                : TypeInfo.Kind.CLASS;
        if (at(i - 1).is("@")) kind = TypeInfo.Kind.ANNOTATION;
        String outer = owner != null ? owner.qualifiedName : file.parsed.packageName;
        String qualified = outer.isEmpty() ? name.text : outer + "." + name.text;
        boolean object = keyword.is("object");
        TypeInfo type = file.parsed.byQualifiedName(qualified);    // a companion shares its class's entry
        if (type == null) {
            if ((modifiers & (Modifier.PRIVATE | Modifier.PROTECTED)) == 0) modifiers |= Modifier.PUBLIC;
            type = new TypeInfo(kind, qualified, file.parsed.packageName, modifiers);
            type.outerName = owner == null ? null : owner.qualifiedName;
            file.parsed.types.add(type);
            if (owner != null) owner.nestedTypes.add(name.text);
        }
        (object ? file.objects : file.classes).add(qualified);
        int j = i + 2;
        if (at(j).is(scala ? "[" : "<")) {
            int close = scala ? ScriptLexer.close(t, j) : angleClose(j);
            int depth = 0;
            for (int p = j; p < close && !object; p++) {
                Token k = at(p);
                if (k.is("[") || k.is("<")) depth++;
                else if (k.is("]") || k.is(">")) depth--;
                else if (depth == 1 && k.word() && (at(p - 1).is(",") || at(p - 1).is("[") || at(p - 1).is("<")
                        || at(p - 1).is("+") || at(p - 1).is("-"))) type.typeParameters.add(k.text);
            }
            j = close + 1;
        }
        while (MODIFIERS.contains(at(j).text) || at(j).is("@")) j++;
        // Scala's constructor, Groovy's record header: parameters that are also members.
        while (at(j).is("(")) {
            int close = ScriptLexer.close(t, j);
            List<String> types = new ArrayList<>();
            List<String> names = new ArrayList<>();
            parameters(j + 1, close, types, names, caseWord || kind == TypeInfo.Kind.RECORD ? type : null, type);
            if (!object) {
                type.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.CONSTRUCTOR, name.text, "",
                        types, names, Modifier.PUBLIC, false));
            }
            if (caseWord && !object) {
                List<String> same = types;
                type.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.METHOD, "copy", qualified,
                        same, names, Modifier.PUBLIC, false));
            }
            j = close + 1;
        }
        while (j < end && (at(j).is("extends") || at(j).is("implements") || at(j).is("with")
                || at(j).is(",") || at(j).is("derives"))) {
            boolean parent = at(j).is("extends") && kind != TypeInfo.Kind.INTERFACE;
            boolean derives = at(j).is("derives");
            int[] pos = {j + 1};
            String written = typeName(pos);
            if (pos[0] == j + 1) {
                j++;
                continue;
            }
            j = pos[0];
            if (at(j).is("(")) j = ScriptLexer.close(t, j) + 1;       // arguments of the parent's constructor
            if (derives) continue;
            if (parent && type.superType == null) type.superType = written;
            else type.interfaces.add(written);
        }
        int bodyFrom = -1;
        int bodyTo = -1;
        if (at(j).is("{")) {
            bodyFrom = j + 1;
            bodyTo = ScriptLexer.close(t, j);
        } else if (scala && at(j).is(":") && at(j + 1).first) {
            bodyFrom = j + 1;
            bodyTo = indentedEnd(bodyFrom, lineColumn(i), end);
        }
        if (bodyFrom < 0) return j;
        int from = at(bodyFrom - 1).end;
        int to = bodyTo < t.size() ? at(bodyTo).start : Integer.MAX_VALUE;
        // The two halves of a companion pair are one entry; its longer body is kept,
        // and the shorter is found through the names in it.
        int[] known = file.bodies.get(type);
        if (known == null || to - from > known[1] - known[0]) file.bodies.put(type, new int[] {from, to});
        int first = bodyFrom;
        if (kind == TypeInfo.Kind.ENUM && !scala) first = constants(bodyFrom, bodyTo, type);
        body(first, bodyTo, type, object);
        return at(bodyTo).is("}") ? bodyTo + 1 : bodyTo;
    }

    private int constants(int i, int end, TypeInfo type) {
        while (i < end && at(i).word()) {
            if (!at(i + 1).is(",") && !at(i + 1).is(";") && !at(i + 1).is("(") && !at(i + 1).is("}")
                    && !at(i + 1).first) break;
            type.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.ENUM_CONSTANT, at(i).text,
                    type.qualifiedName, null, null, Modifier.PUBLIC | Modifier.STATIC, false));
            i++;
            if (at(i).is("(")) i = ScriptLexer.close(t, i) + 1;
            if (!at(i).is(",")) break;
            i++;
        }
        return i;
    }

    /** Column of the first token on the line of token {@code i}. */
    private int lineColumn(int i) {
        while (i > 0 && !at(i).first) i--;
        return at(i).column;
    }

    /** Where a body marked by indentation ends: the first line no deeper than its header. */
    private int indentedEnd(int from, int column, int end) {
        for (int i = from; i < end; i++) {
            if (at(i).first && at(i).column <= column) return i;
        }
        return end;
    }

    // ── Members ─────────────────────────────────────────────────────────────

    private int scalaMember(int i, int end, @Nullable TypeInfo owner, int modifiers, boolean inObject) {
        Token k = at(i);
        if (inObject) modifiers |= Modifier.STATIC;
        if ((modifiers & (Modifier.PRIVATE | Modifier.PROTECTED)) == 0) modifiers |= Modifier.PUBLIC;
        if (k.is("val") || k.is("var")) {
            if (!at(i + 1).word()) return i + 1;
            int[] pos = {i + 2};
            String type = "";
            if (at(pos[0]).is(":")) {
                pos[0]++;
                type = typeName(pos);
            }
            TypeInfo.Member m = TypeInfo.Member.field(at(i + 1).text, type, modifiers);
            if (at(pos[0]).is("=") && type.isEmpty()) file.values.put(m, pos[0] + 1);
            put(owner, m);
            return expressionEnd(pos[0], end, lineColumn(i));
        }
        if (!k.is("def")) return i + 1;
        String name = at(i + 1).text;
        int j = i + 2;
        if (at(j).is("[")) j = ScriptLexer.close(t, j) + 1;
        boolean parentheses = at(j).is("(");
        List<String> types = new ArrayList<>();
        List<String> names = new ArrayList<>();
        boolean firstList = true;
        while (at(j).is("(")) {
            int close = ScriptLexer.close(t, j);
            if (firstList) parameters(j + 1, close, types, names, null, null);
            firstList = false;
            j = close + 1;
        }
        int[] pos = {j};
        String type = "";
        if (at(j).is(":")) {
            pos[0]++;
            type = typeName(pos);
        }
        if (name.equals("this")) return expressionEnd(pos[0], end, lineColumn(i));
        // "def size = 3" is read as a property is, without parentheses.
        TypeInfo.Member m = parentheses
                ? new TypeInfo.Member(TypeInfo.Member.Kind.METHOD, name, type, types, names, modifiers, false)
                : TypeInfo.Member.field(name, type, modifiers);
        if (at(pos[0]).is("=") && type.isEmpty()) file.values.put(m, pos[0] + 1);
        if (!name.isEmpty() && Character.isJavaIdentifierStart(name.charAt(0))) put(owner, m);
        return expressionEnd(pos[0], end, lineColumn(i));
    }

    /** Past the value or body of a member. */
    private int expressionEnd(int i, int end, int column) {
        while (i < end) {
            Token k = at(i);
            if (k.first && k.column <= column && !k.is("{")) return i;
            if (k.is(";") || k.is("}")) return i;
            if (k.is("{") || k.is("(") || k.is("[")) i = ScriptLexer.close(t, i) + 1;
            else i++;
        }
        return i;
    }

    private int groovyMember(int i, int end, @Nullable TypeInfo owner, int modifiers) {
        boolean written = modifiers != 0;
        if ((modifiers & (Modifier.PRIVATE | Modifier.PROTECTED)) == 0) modifiers |= Modifier.PUBLIC;
        if (at(i).is("<")) i = angleClose(i) + 1;
        int[] pos = {i};
        String type = "";
        String name;
        if (at(i).is("def") || at(i).is("var")) {
            pos[0]++;
            if (at(pos[0]).word() && at(pos[0] + 1).word() && !at(pos[0] + 1).first) type = typeName(pos);
        } else if (at(i + 1).is("(")) {
            boolean constructor = owner != null && at(i).text.equals(owner.simpleName);
            if (!constructor && !written) return statementEnd(i, end);
            int close = ScriptLexer.close(t, i + 1);
            List<String> types = new ArrayList<>();
            List<String> names = new ArrayList<>();
            parameters(i + 2, close, types, names, null, null);
            if (constructor) {
                owner.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.CONSTRUCTOR, owner.simpleName, "",
                        types, names, modifiers, false));
            }
            return afterSignature(close + 1, end);
        } else {
            type = typeName(pos);
            if (pos[0] == i || at(pos[0]).first) {
                // "private count = 0": the word was the name.
                if (!written || pos[0] != i + 1) return statementEnd(i, end);
                pos[0] = i;
                type = "";
            }
        }
        Token n = at(pos[0]);
        if (!n.word() && n.kind != Kind.STRING) return statementEnd(i, end);
        name = n.kind == Kind.STRING ? n.text.replaceAll("^['\"]+|['\"]+$", "") : n.text;
        int j = pos[0] + 1;
        if (at(j).is("(")) {
            int close = ScriptLexer.close(t, j);
            // "int x(…)" at the top of a script with no body behind it is not a declaration.
            List<String> types = new ArrayList<>();
            List<String> names = new ArrayList<>();
            parameters(j + 1, close, types, names, null, null);
            if (n.word()) {
                put(owner, new TypeInfo.Member(TypeInfo.Member.Kind.METHOD, name, type, types, names,
                        modifiers, false));
            }
            return afterSignature(close + 1, end);
        }
        if (owner == null) return statementEnd(i, end);              // a local of the script
        if (!at(j).is("=") && !at(j).is(";") && !at(j).is(",") && !at(j).is("}") && !at(j).first) {
            return statementEnd(i, end);
        }
        TypeInfo.Member m = TypeInfo.Member.field(name, type, modifiers);
        if (type.isEmpty() && at(j).is("=")) file.values.put(m, j + 1);
        owner.members.add(m);
        return at(j).first ? j : statementEnd(j, end);
    }

    private int afterSignature(int i, int end) {
        while (i < end && !at(i).is("{") && !at(i).first && !at(i).is("}")) i++;
        return at(i).is("{") ? ScriptLexer.close(t, i) + 1 : i;
    }

    private int statementEnd(int i, int end) {
        int from = i;
        while (i < end) {
            Token k = at(i);
            if (k.is(";")) return i + 1;
            if (k.is("}")) return i;
            if (k.first && i > from && !k.is(".") && !k.is("?.")) return i;
            if (k.is("{") || k.is("(") || k.is("[")) i = ScriptLexer.close(t, i) + 1;
            else i++;
        }
        return i;
    }

    private void put(@Nullable TypeInfo owner, TypeInfo.Member m) {
        (owner == null ? file.topLevel : owner.members).add(m);
    }

    /**
     * @param all      the type every parameter becomes a public member of, as in a case class
     * @param declared the type those marked {@code val} or {@code var} become members of
     */
    private void parameters(int i, int end, List<String> types, List<String> names,
                            @Nullable TypeInfo all, @Nullable TypeInfo declared) {
        while (i < end) {
            boolean val = false;
            int modifiers = Modifier.PUBLIC;
            while (i < end && (at(i).is("@") || MODIFIERS.contains(at(i).text) || at(i).is("val")
                    || at(i).is("var") && scala || at(i).is("using"))) {
                if (at(i).is("private")) modifiers = Modifier.PRIVATE;
                val |= at(i).is("val") || at(i).is("var");
                i += at(i).is("@") ? 2 : 1;
                if (at(i).is("(") && at(i - 2).is("@")) i = ScriptLexer.close(t, i) + 1;
            }
            int[] pos = {i};
            String type = "";
            String name;
            if (scala) {
                name = at(i).text;
                pos[0]++;
                if (at(pos[0]).is(":")) {
                    pos[0]++;
                    if (at(pos[0]).is("=>")) pos[0]++;                // by name
                    type = typeName(pos);
                }
            } else {
                if (at(i).is("def")) pos[0]++;
                else if (at(i + 1).word() || !at(i + 1).is(",") && !at(i + 1).is("=") && i + 1 < end) type = typeName(pos);
                if (at(pos[0]).is("...")) {
                    pos[0]++;
                    type += "[]";
                }
                name = at(pos[0]).text;
            }
            if (!name.isEmpty() && Character.isJavaIdentifierStart(name.charAt(0))) {
                types.add(type.isEmpty() ? "Object" : type);
                names.add(name);
                TypeInfo owner = all != null ? all : scala ? declared : null;
                if (owner != null) {
                    // A plain parameter is visible inside the class only.
                    owner.members.add(TypeInfo.Member.field(name, type,
                            val || all != null ? modifiers : Modifier.PRIVATE));
                }
            }
            i = Math.max(pos[0], i + 1);
            while (i < end && !at(i).is(",")) {
                i = at(i).is("(") || at(i).is("[") || at(i).is("{") ? ScriptLexer.close(t, i) + 1 : i + 1;
            }
            i++;
        }
    }

    // ── Types ───────────────────────────────────────────────────────────────

    private String typeName(int[] pos) {
        return typeName(t, pos, scala);
    }

    /** Reads a type and moves {@code pos} past it; empty, and unmoved, when there is none. */
    @NonNull
    static String typeName(List<Token> t, int[] pos, boolean scala) {
        return scala ? scalaType(t, pos) : javaType(t, pos);
    }

    private static String javaType(List<Token> t, int[] pos) {
        int i = pos[0];
        if (!ScriptLexer.get(t, i).word()) return "";
        StringBuilder sb = new StringBuilder(ScriptLexer.get(t, i++).text);
        while (ScriptLexer.get(t, i).is(".") && ScriptLexer.get(t, i + 1).word()) {
            sb.append('.').append(ScriptLexer.get(t, i + 1).text);
            i += 2;
        }
        if (ScriptLexer.get(t, i).is("<")) {
            int depth = 0;
            int j = i;
            StringBuilder args = new StringBuilder();
            while (j < t.size()) {
                Token k = t.get(j);
                if (!k.word() && !k.is("<") && !k.is(">") && !k.is(",") && !k.is("?") && !k.is(".")
                        && !k.is("[") && !k.is("]") && !k.is("&")) break;
                if (k.is("extends") || k.is("super")) args.append(' ').append(k.text).append(' ');
                else args.append(k.is(",") ? ", " : k.text);
                if (k.is("<")) depth++;
                j++;
                if (k.is(">") && --depth == 0) break;
            }
            if (depth == 0) {
                sb.append(args);
                i = j;
            }
        }
        while (ScriptLexer.get(t, i).is("[") && ScriptLexer.get(t, i + 1).is("]")) {
            sb.append("[]");
            i += 2;
        }
        pos[0] = i;
        return sb.toString();
    }

    private static String scalaType(List<Token> t, int[] pos) {
        Token k = ScriptLexer.get(t, pos[0]);
        List<String> parts = new ArrayList<>();
        String type;
        boolean tuple = false;
        if (k.is("(")) {
            int close = ScriptLexer.close(t, pos[0]);
            pos[0]++;
            while (pos[0] < close) {
                int from = pos[0];
                String part = scalaType(t, pos);
                if (!part.isEmpty()) parts.add(part);
                if (pos[0] == from) pos[0]++;
                if (ScriptLexer.get(t, pos[0]).is(",")) pos[0]++;
            }
            pos[0] = Math.min(close + 1, t.size());
            tuple = true;
            type = parts.size() == 1 ? parts.get(0)
                    : parts.isEmpty() ? "Unit" : "Tuple" + parts.size() + "<" + String.join(", ", parts) + ">";
        } else if (k.word() || k.is("?")) {
            StringBuilder sb = new StringBuilder(k.is("_") ? "?" : k.text);
            pos[0]++;
            while (ScriptLexer.get(t, pos[0]).is(".") && ScriptLexer.get(t, pos[0] + 1).word()) {
                Token part = ScriptLexer.get(t, pos[0] + 1);
                pos[0] += 2;
                if (!part.is("type")) sb.append('.').append(part.text);
            }
            if (ScriptLexer.get(t, pos[0]).is("[")) {
                int close = ScriptLexer.close(t, pos[0]);
                pos[0]++;
                List<String> args = new ArrayList<>();
                while (pos[0] < close) {
                    int from = pos[0];
                    String arg = scalaType(t, pos);
                    if (!arg.isEmpty()) args.add(arg);
                    if (pos[0] == from) pos[0]++;
                    if (ScriptLexer.get(t, pos[0]).is(",")) pos[0]++;
                }
                pos[0] = Math.min(close + 1, t.size());
                if (sb.toString().equals("Array") && args.size() == 1) {
                    sb.setLength(0);
                    sb.append(args.get(0)).append("[]");
                } else if (!args.isEmpty()) {
                    sb.append('<').append(String.join(", ", args)).append('>');
                }
            }
            type = sb.toString();
            parts.add(type);
        } else {
            return "";
        }
        while (ScriptLexer.get(t, pos[0]).is("|") || ScriptLexer.get(t, pos[0]).is("&")) {
            pos[0]++;
            scalaType(t, pos);
        }
        if (ScriptLexer.get(t, pos[0]).is("*")) {                     // String*
            pos[0]++;
            return "Seq<" + type + ">";
        }
        if (ScriptLexer.get(t, pos[0]).is("=>")) {
            pos[0]++;
            String result = scalaType(t, pos);
            if (!tuple) parts = new ArrayList<>(Collections.singletonList(type));
            int count = parts.size();
            parts.add(result.isEmpty() ? "Any" : result);
            return "Function" + count + "<" + String.join(", ", parts) + ">";
        }
        return type;
    }

    private int angleClose(int i) {
        int depth = 0;
        for (; i < t.size(); i++) {
            if (at(i).is("<")) depth++;
            else if (at(i).is(">") && --depth == 0) return i;
            else if (at(i).is("{") || at(i).is(";")) return i;
        }
        return i;
    }

    private int dotted(int i) {
        while (at(i).word()) {
            i++;
            if (!at(i).is(".") || !at(i + 1).word()) break;
            i++;
        }
        return i;
    }

    private String join(int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to && i < t.size(); i++) sb.append(t.get(i).text);
        return sb.toString();
    }
}
