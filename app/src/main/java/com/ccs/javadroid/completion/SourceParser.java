package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.util.languages.ast.JavaToken;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the declarations out of a Java source: its package, its imports, and
 * every type with the members it declares.
 *
 * <p>The patterns this replaces matched "something that looks like a method"
 * anywhere in the file and credited it to whichever class was asked about, so a
 * file with two classes gave each of them the other's members, and a nested
 * class leaked into its parent. Walking the tokens with the brace depth in
 * hand puts each member in the type whose body it is actually written in.</p>
 *
 * <p>The input is usually mid-edit. Anything that does not parse is skipped to
 * the next {@code ;} or closing brace, and what was understood so far is kept.</p>
 */
final class SourceParser {

    /** What one source file declares. */
    static final class ParsedFile {
        String packageName = "";
        /** Single-type and on-demand imports, e.g. {@code java.util.List}, {@code java.io.*}. */
        final List<String> imports = new ArrayList<>();
        /** {@code a.b.C.member} or {@code a.b.C.*}. */
        final List<String> staticImports = new ArrayList<>();
        /** Every type, nested ones included, outermost first. */
        final List<TypeInfo> types = new ArrayList<>();
        /** The comment-free tokens the file was parsed from. */
        List<JavaToken> tokens = new ArrayList<>();

        @Nullable
        TypeInfo byQualifiedName(@NonNull String qualifiedName) {
            for (TypeInfo type : types) {
                if (type.qualifiedName.equals(qualifiedName)) return type;
            }
            return null;
        }

        /** The first type with this simple name, top-level ones preferred. */
        @Nullable
        TypeInfo bySimpleName(@NonNull String simpleName) {
            TypeInfo nested = null;
            for (TypeInfo type : types) {
                if (!type.simpleName.equals(simpleName)) continue;
                if (type.outerName == null) return type;
                if (nested == null) nested = type;
            }
            return nested;
        }
    }

    private final List<JavaToken> t;
    private final ParsedFile file = new ParsedFile();

    private SourceParser(List<JavaToken> tokens) {
        this.t = tokens;
    }

    @NonNull
    static ParsedFile parse(@NonNull CharSequence source) {
        return parse(Tokens.code(source));
    }

    @NonNull
    static ParsedFile parse(@NonNull List<JavaToken> codeTokens) {
        SourceParser parser = new SourceParser(codeTokens);
        parser.file.tokens = codeTokens;
        try {
            parser.compilationUnit();
        } catch (RuntimeException broken) {
            // Half-typed code. Whatever was read before the surprise stands.
        }
        return parser.file;
    }

    // ── Top level ───────────────────────────────────────────────────────────

    private void compilationUnit() {
        int i = 0;
        int end = t.size() - 1;                         // the EOF sentinel
        while (i < end) {
            if (Tokens.isKeyword(t, i, "package")) {
                int stop = statementEnd(i);
                file.packageName = qualifiedName(i + 1, stop);
                i = Tokens.is(t, stop, ";") ? stop + 1 : stop;
            } else if (Tokens.isKeyword(t, i, "import")) {
                int stop = statementEnd(i);
                boolean isStatic = Tokens.isKeyword(t, i + 1, "static");
                String name = qualifiedName(isStatic ? i + 2 : i + 1, stop);
                if (!name.isEmpty()) (isStatic ? file.staticImports : file.imports).add(name);
                i = Tokens.is(t, stop, ";") ? stop + 1 : stop;
            } else {
                int next = member(i, null);
                i = next > i ? next : i + 1;
            }
        }
    }

    /**
     * Index of the {@code ;} ending the statement that starts at {@code from},
     * or of the token where the next declaration begins when it was never ended.
     *
     * <p>An import still being typed has no semicolon yet, and must not
     * swallow the class below it while looking for one.</p>
     */
    private int statementEnd(int from) {
        for (int i = from + 1; i < t.size() - 1; i++) {
            JavaToken tok = t.get(i);
            if (Tokens.is(t, i, ";")) return i;
            if (Tokens.is(t, i, "{") || tok.kind == JavaToken.Kind.AT) return i;
            if (tok.kind == JavaToken.Kind.KEYWORD && !tok.text.equals("static")) return i;
            if (Tokens.startsTypeDeclaration(t, i)) return i;
        }
        return t.size() - 1;
    }

    private String qualifiedName(int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to && i < t.size(); i++) {
            JavaToken tok = t.get(i);
            if (tok.kind == JavaToken.Kind.IDENTIFIER || tok.text.equals(".") || tok.text.equals("*")) {
                sb.append(tok.text);
            } else {
                break;
            }
        }
        String name = sb.toString();
        return name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
    }

    // ── Members ─────────────────────────────────────────────────────────────

    /**
     * Parses the declaration starting at {@code i} into {@code owner} (or as a
     * top-level type when {@code owner} is null).
     *
     * @return the index after the declaration, or {@code i} when nothing here
     *         could be read as one
     */
    private int member(int i, @Nullable TypeInfo owner) {
        int start = i;
        int modifiers = 0;
        boolean deprecated = false;
        boolean isDefault = false;

        // Modifiers and annotations, in any order.
        while (i < t.size() - 1) {
            JavaToken tok = t.get(i);
            if (tok.kind == JavaToken.Kind.AT && !Tokens.isKeyword(t, i + 1, "interface")) {
                if (Tokens.isIdent(t, i + 1, "Deprecated")) deprecated = true;
                int next = Tokens.skipAnnotations(t, i);
                if (next == i) return start;
                i = next;
                continue;
            }
            int bit = Tokens.modifierBit(tok);
            if (bit != 0) { modifiers |= bit; i++; continue; }
            if (tok.isKeyword("default") && !Tokens.is(t, i + 1, ":")) { isDefault = true; i++; continue; }
            if (tok.isIdentifier() && tok.text.equals("sealed") && !Tokens.is(t, i + 1, "(")
                    && !Tokens.is(t, i + 1, "=") && !Tokens.is(t, i + 1, ";")) { i++; continue; }
            if (tok.isIdentifier() && tok.text.equals("non") && Tokens.is(t, i + 1, "-")
                    && Tokens.isIdent(t, i + 2, "sealed")) { i += 3; continue; }
            break;
        }

        if (Tokens.startsTypeDeclaration(t, i)) {
            return typeDeclaration(i, owner, modifiers, deprecated);
        }
        if (owner == null) return start;                 // only types live at the top level

        // Initializer block.
        if (Tokens.is(t, i, "{")) return Tokens.skipBalanced(t, i);

        // Type parameters of a generic method or constructor.
        if (Tokens.is(t, i, "<")) {
            int after = Tokens.skipTypeArguments(t, i);
            if (after < 0) return skipBrokenMember(i);
            i = after;
        }

        // Constructor: the type's own name, then a parameter list.
        if (Tokens.isIdent(t, i, owner.simpleName) && Tokens.is(t, i + 1, "(")) {
            int close = Tokens.skipBalanced(t, i + 1);
            TypeInfo.Member ctor = callable(TypeInfo.Member.Kind.CONSTRUCTOR, owner.simpleName,
                    owner.qualifiedName, i + 2, close - 1, modifiers);
            ctor.deprecated = deprecated;
            owner.members.add(ctor);
            return skipBody(close);
        }
        // Compact canonical constructor of a record.
        if (Tokens.isIdent(t, i, owner.simpleName) && Tokens.is(t, i + 1, "{")) {
            return Tokens.skipBalanced(t, i + 1);
        }

        int typeStart = i;
        int typeEnd = Tokens.readType(t, i);
        if (typeEnd < 0 || !Tokens.isIdent(t, typeEnd)) return skipBrokenMember(i);
        String type = Tokens.typeText(t, typeStart, typeEnd);
        String name = t.get(typeEnd).text;
        i = typeEnd + 1;

        if (Tokens.is(t, i, "(")) {
            int close = Tokens.skipBalanced(t, i);
            if (owner.isInterface()) {
                if (!Modifier.isPrivate(modifiers)) modifiers |= Modifier.PUBLIC;
                if (!isDefault && !Modifier.isStatic(modifiers) && !Modifier.isPrivate(modifiers)) {
                    modifiers |= Modifier.ABSTRACT;
                }
            }
            // "int[] values()[]" is legal and nobody writes it; the brackets are skipped.
            int after = close;
            while (Tokens.is(t, after, "[") && Tokens.is(t, after + 1, "]")) after += 2;
            TypeInfo.Member method = callable(TypeInfo.Member.Kind.METHOD, name, type,
                    i + 1, close - 1, modifiers);
            method.deprecated = deprecated;
            owner.members.add(method);
            return skipBody(after);
        }

        // One or more fields sharing a type: int a, b = 2, c[];
        if (owner.isInterface()) modifiers |= Modifier.PUBLIC | Modifier.STATIC | Modifier.FINAL;
        while (true) {
            String fieldType = type;
            while (Tokens.is(t, i, "[") && Tokens.is(t, i + 1, "]")) { fieldType += "[]"; i += 2; }
            TypeInfo.Member field = TypeInfo.Member.field(name, fieldType, modifiers);
            field.deprecated = deprecated;
            owner.members.add(field);
            if (Tokens.is(t, i, "=")) i = skipInitializer(i + 1);
            if (Tokens.is(t, i, ",") && Tokens.isIdent(t, i + 1)) {
                name = t.get(i + 1).text;
                i += 2;
                continue;
            }
            break;
        }
        return Tokens.is(t, i, ";") ? i + 1 : i;
    }

    /** After a parameter list: a throws clause, a default value, then a body or {@code ;}. */
    private int skipBody(int i) {
        while (i < t.size() - 1) {
            if (Tokens.is(t, i, "{")) return Tokens.skipBalanced(t, i);
            if (Tokens.is(t, i, ";")) return i + 1;
            // The body was never opened. Stop before whatever comes next so the
            // following member is still read.
            if (Tokens.is(t, i, "}")) return i;
            if (Tokens.is(t, i, "(") || Tokens.is(t, i, "[")) { i = Tokens.skipBalanced(t, i); continue; }
            i++;
        }
        return i;
    }

    /** Past an initializer expression, stopping at the {@code ,} or {@code ;} that ends it. */
    private int skipInitializer(int i) {
        int angle = 0;
        while (i < t.size() - 1) {
            JavaToken tok = t.get(i);
            if (tok.kind == JavaToken.Kind.OPERATOR) {
                switch (tok.text) {
                    case "(": case "[": case "{":
                        i = Tokens.skipBalanced(t, i);
                        continue;
                    case ")": case "]": case "}":
                        return i;
                    case ";":
                        return i;
                    case "<":
                        // Type arguments, not a comparison, when they follow a
                        // type-like name: new HashMap<String, Integer>().
                        if (Tokens.skipTypeArguments(t, i) > 0) angle++;
                        break;
                    case ">": if (angle > 0) angle--; break;
                    case ">>": angle = Math.max(0, angle - 2); break;
                    case ">>>": angle = Math.max(0, angle - 3); break;
                    case ",":
                        if (angle == 0) return i;
                        break;
                    default: break;
                }
            }
            i++;
        }
        return i;
    }

    /** Resynchronises after something unreadable: past the next {@code ;} or block. */
    private int skipBrokenMember(int i) {
        while (i < t.size() - 1) {
            if (Tokens.is(t, i, ";")) return i + 1;
            if (Tokens.is(t, i, "{")) return Tokens.skipBalanced(t, i);
            if (Tokens.is(t, i, "}")) return i;
            if (Tokens.is(t, i, "(") || Tokens.is(t, i, "[")) { i = Tokens.skipBalanced(t, i); continue; }
            i++;
        }
        return i;
    }

    /** Builds a method or constructor from the parameter tokens in {@code [from, to)}. */
    private TypeInfo.Member callable(TypeInfo.Member.Kind kind, String name, String type,
                                     int from, int to, int modifiers) {
        List<String> types = new ArrayList<>();
        List<String> names = new ArrayList<>();
        boolean varargs = false;
        int i = from;
        while (i < to) {
            i = Tokens.skipAnnotations(t, i);
            while (Tokens.isKeyword(t, i, "final")) i = Tokens.skipAnnotations(t, i + 1);
            int typeEnd = Tokens.readType(t, i);
            if (typeEnd < 0 || typeEnd > to) break;
            String paramType = Tokens.typeText(t, i, typeEnd);
            if (Tokens.is(t, typeEnd - 1, "...")) varargs = true;
            String paramName = "";
            int next = typeEnd;
            if (next < to && (Tokens.isIdent(t, next) || Tokens.isKeyword(t, next, "this"))) {
                paramName = t.get(next).text;
                next++;
            }
            while (Tokens.is(t, next, "[") && Tokens.is(t, next + 1, "]")) { paramType += "[]"; next += 2; }
            if (!"this".equals(paramName)) {            // a receiver parameter is not an argument
                types.add(paramType);
                names.add(paramName);
            }
            if (Tokens.is(t, next, ",")) next++;
            if (next <= i) break;
            i = next;
        }
        return new TypeInfo.Member(kind, name, type, types, names, modifiers, varargs);
    }

    // ── Types ───────────────────────────────────────────────────────────────

    private int typeDeclaration(int i, @Nullable TypeInfo owner, int modifiers, boolean deprecated) {
        TypeInfo.Kind kind;
        JavaToken keyword = t.get(i);
        if (keyword.kind == JavaToken.Kind.AT) { kind = TypeInfo.Kind.ANNOTATION; i += 2; }
        else if (keyword.text.equals("interface")) { kind = TypeInfo.Kind.INTERFACE; i++; }
        else if (keyword.text.equals("enum")) { kind = TypeInfo.Kind.ENUM; i++; }
        else if (keyword.text.equals("record")) { kind = TypeInfo.Kind.RECORD; i++; }
        else { kind = TypeInfo.Kind.CLASS; i++; }

        if (!Tokens.isIdent(t, i)) return i;             // "class" with no name yet
        String simple = t.get(i).text;
        i++;

        String qualified;
        if (owner != null) qualified = owner.qualifiedName + "." + simple;
        else qualified = file.packageName.isEmpty() ? simple : file.packageName + "." + simple;

        // A type nested in an interface is public and static whether it says so or not.
        if (owner != null && (owner.isInterface() || kind != TypeInfo.Kind.CLASS)) {
            modifiers |= Modifier.STATIC;
        }
        if (owner != null && owner.isInterface()) modifiers |= Modifier.PUBLIC;

        TypeInfo type = new TypeInfo(kind, qualified, file.packageName, modifiers);
        type.imports = file.imports;
        type.deprecated = deprecated;
        type.outerName = owner == null ? null : owner.qualifiedName;
        if (owner != null) owner.nestedTypes.add(simple);
        file.types.add(type);

        if (Tokens.is(t, i, "<")) {
            int after = Tokens.skipTypeArguments(t, i);
            if (after > 0) {
                for (String param : Types.splitTopLevel(Tokens.typeText(t, i + 1, after - 1))) {
                    int space = param.indexOf(' ');
                    type.typeParameters.add(space < 0 ? param : param.substring(0, space));
                }
                i = after;
            }
        }

        if (kind == TypeInfo.Kind.RECORD && Tokens.is(t, i, "(")) {
            int close = Tokens.skipBalanced(t, i);
            TypeInfo.Member canonical = callable(TypeInfo.Member.Kind.CONSTRUCTOR, simple,
                    qualified, i + 1, close - 1, Modifier.PUBLIC);
            type.members.add(canonical);
            for (int p = 0; p < canonical.paramTypes.size(); p++) {
                String name = canonical.paramNames.get(p);
                if (name.isEmpty()) continue;
                type.members.add(TypeInfo.Member.field(name, canonical.paramTypes.get(p),
                        Modifier.PRIVATE | Modifier.FINAL));
                type.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.METHOD, name,
                        canonical.paramTypes.get(p), null, null, Modifier.PUBLIC, false));
            }
            i = close;
        }

        // extends / implements / permits, in whatever order they were typed.
        while (i < t.size() - 1 && !Tokens.is(t, i, "{")) {
            if (Tokens.isKeyword(t, i, "extends")) {
                List<String> list = new ArrayList<>();
                i = typeList(i + 1, list);
                if (kind == TypeInfo.Kind.INTERFACE) type.interfaces.addAll(list);
                else if (!list.isEmpty()) type.superType = list.get(0);
            } else if (Tokens.isKeyword(t, i, "implements")) {
                i = typeList(i + 1, type.interfaces);
            } else if (Tokens.isIdent(t, i, "permits")) {
                i = typeList(i + 1, new ArrayList<String>());
            } else {
                // Not a header any more. The body was never opened.
                return i;
            }
        }
        if (!Tokens.is(t, i, "{")) return i;

        switch (kind) {
            case ENUM:
                type.superType = "java.lang.Enum<" + qualified + ">";
                type.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.METHOD, "values",
                        qualified + "[]", null, null, Modifier.PUBLIC | Modifier.STATIC, false));
                List<String> one = new ArrayList<>();
                one.add("java.lang.String");
                List<String> oneName = new ArrayList<>();
                oneName.add("name");
                type.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.METHOD, "valueOf",
                        qualified, one, oneName, Modifier.PUBLIC | Modifier.STATIC, false));
                break;
            case RECORD:
                type.superType = "java.lang.Record";
                break;
            case ANNOTATION:
                type.interfaces.add("java.lang.annotation.Annotation");
                break;
            default:
                break;
        }

        return body(i, type);
    }

    /** Reads a comma-separated list of types into {@code out}; returns the index after it. */
    private int typeList(int i, List<String> out) {
        while (i < t.size() - 1) {
            int end = Tokens.readType(t, i);
            if (end < 0) return i;
            out.add(Tokens.typeText(t, i, end));
            i = end;
            if (Tokens.is(t, i, ",")) { i++; continue; }
            break;
        }
        return i;
    }

    /** Parses the body opening at {@code open}; returns the index after its closing brace. */
    private int body(int open, TypeInfo type) {
        int i = open + 1;
        if (type.kind == TypeInfo.Kind.ENUM) i = enumConstants(i, type);
        while (i < t.size() - 1) {
            if (Tokens.is(t, i, "}")) return i + 1;
            if (Tokens.is(t, i, ";")) { i++; continue; }
            int next = member(i, type);
            // Always move forward, or one unreadable token would loop forever.
            i = next > i ? next : i + 1;
        }
        return i;
    }

    private int enumConstants(int i, TypeInfo type) {
        while (i < t.size() - 1) {
            i = Tokens.skipAnnotations(t, i);
            if (!Tokens.isIdent(t, i)) break;
            // "Foo bar" is a field of an enum with no constants, not a constant.
            if (!Tokens.is(t, i + 1, ",") && !Tokens.is(t, i + 1, ";") && !Tokens.is(t, i + 1, "(")
                    && !Tokens.is(t, i + 1, "{") && !Tokens.is(t, i + 1, "}")) {
                break;
            }
            type.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.ENUM_CONSTANT, t.get(i).text,
                    type.qualifiedName, null, null,
                    Modifier.PUBLIC | Modifier.STATIC | Modifier.FINAL, false));
            i++;
            if (Tokens.is(t, i, "(")) i = Tokens.skipBalanced(t, i);
            if (Tokens.is(t, i, "{")) i = Tokens.skipBalanced(t, i);
            if (Tokens.is(t, i, ",")) { i++; continue; }
            break;
        }
        if (Tokens.is(t, i, ";")) i++;
        return i;
    }
}
