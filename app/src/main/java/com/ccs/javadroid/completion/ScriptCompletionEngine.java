package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.ScriptLexer.Kind;
import com.ccs.javadroid.completion.ScriptLexer.Token;
import com.ccs.javadroid.completion.ScriptScope.Local;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Completion for Groovy and Scala: members after a dot, names in scope, classes
 * with their imports, keywords and templates.
 *
 * <p>Classes come from the same indexes Java completion reads — the project,
 * its libraries, the platform — so a Scala file sees the project's Java
 * classes, and the other way round is only a matter of compiling.</p>
 */
final class ScriptCompletionEngine {

    private static final int LIMIT = 250;
    private static final int T_LOCAL = 900;
    private static final int T_MEMBER = 850;
    private static final int T_KEYWORD = 760;
    private static final int T_LIBRARY = 700;
    private static final int T_TYPE_IN_SCOPE = 650;
    private static final int T_OBJECT_MEMBER = 600;
    private static final int T_TEMPLATE = 500;
    private static final int T_TYPE_PROJECT = 450;
    private static final int T_TYPE_COMMON = 430;
    private static final int T_TYPE_OTHER = 360;
    private static final int T_PACKAGE = 300;

    private static final String[] GROOVY_IMPORTS = {"java.util.*", "java.io.*", "java.net.*", "groovy.lang.*",
            "groovy.util.*", "java.math.BigDecimal", "java.math.BigInteger", "gdk.*"};
    private static final String[] SCALA_IMPORTS = {"scala.*"};

    private static final String[] GROOVY_WORDS = {"def", "return", "if", "for", "new", "while", "true", "false", "null",
            "else", "in", "as", "this", "super", "try", "switch", "case", "throw", "assert", "break", "continue",
            "instanceof", "catch", "finally", "default", "var", "int", "boolean", "double", "long", "void", "char",
            "float", "byte", "short"};
    private static final String[] GROOVY_TOP = {"class", "import", "package", "interface", "trait", "enum", "abstract",
            "private", "public", "protected", "static", "final"};
    private static final String[] GROOVY_CLASS = {"def", "private", "static", "final", "public", "protected", "void",
            "int", "boolean", "double", "long", "abstract", "class", "enum", "interface", "synchronized"};
    private static final String[] SCALA_WORDS = {"val", "var", "def", "if", "for", "new", "match", "while", "true",
            "false", "null", "else", "yield", "case", "this", "super", "try", "throw", "return", "then", "lazy",
            "catch", "finally", "do", "given", "using"};
    private static final String[] SCALA_TOP = {"class", "object", "trait", "case", "import", "package", "sealed",
            "abstract", "final", "enum", "def", "val", "type", "given", "extension", "implicit", "private"};
    private static final String[] SCALA_CLASS = {"def", "val", "var", "override", "private", "protected", "lazy",
            "implicit", "final", "case", "class", "object", "trait", "type", "abstract", "given", "inline"};

    /** What people reach for first, before the alphabet has its say. */
    private static final Set<String> EVERYDAY = new HashSet<>(Arrays.asList(
            "each", "collect", "find", "findAll", "any", "every", "add", "size", "get", "put", "contains", "containsKey",
            "join", "sort", "first", "last", "split", "trim", "length", "substring", "replace", "startsWith", "endsWith",
            "toUpperCase", "toLowerCase", "toInteger", "map", "filter", "foreach", "head", "tail", "mkString", "sum",
            "getOrElse", "isEmpty", "nonEmpty", "sortBy", "groupBy", "foldLeft", "toList", "times", "indexOf", "text",
            "eachLine", "exists", "keySet", "values", "remove", "toInt", "equals"));

    private final CharSequence source;
    private final int caret;
    private final boolean scala;
    private final String language;
    private final TypeEnvironment env;
    private final ScriptParser.ScriptFile file;
    private final List<ScriptParser.ScriptFile> others;
    private final ScriptTyper typer;
    private final List<Token> t;
    private final String prefix;
    private final CamelHumpMatcher matcher;
    private final Map<String, Candidate> found = new LinkedHashMap<>();
    private final Map<Candidate, Object[]> jarOrigins = new java.util.HashMap<>();
    private final boolean inert;
    private boolean focused = true;

    private ScriptCompletionEngine(CharSequence source, int caret, boolean scala,
                                   List<ScriptParser.ScriptFile> others, @Nullable ProjectIndex javaProject,
                                   @Nullable List<JarIndex> jars, boolean platformIndexed, @Nullable ClassLoader loader) {
        this.source = source;
        this.caret = Math.max(0, Math.min(caret, source.length()));
        this.scala = scala;
        this.language = scala ? LanguageCompletions.SCALA : LanguageCompletions.GROOVY;
        this.others = others;
        int start = this.caret;
        while (start > 0 && Character.isJavaIdentifierPart(source.charAt(start - 1))
                && source.charAt(start - 1) != '$') start--;       // "$name" begins after the dollar
        boolean number = start < this.caret && Character.isDigit(source.charAt(start));
        this.prefix = source.subSequence(start, this.caret).toString();
        this.matcher = new CamelHumpMatcher(prefix);

        ScriptLexer before = ScriptLexer.before(source, this.caret, scala);
        this.inert = before.inert || number;
        this.t = before.tokens;
        // What is being typed is replaced by a mark that no one declared.
        if (!prefix.isEmpty() && !t.isEmpty() && t.get(t.size() - 1).start >= start) t.remove(t.size() - 1);
        int line = start;
        while (line > 0 && source.charAt(line - 1) != '\n') line--;
        boolean first = source.subSequence(line, start).toString().trim().isEmpty();
        t.add(new Token(Kind.WORD, "\u2038", start, start, first, start - line));

        this.file = ScriptParser.parse(source, scala);
        SourceParser.ParsedFile known = new SourceParser.ParsedFile();
        known.packageName = file.parsed.packageName;
        known.imports.addAll(file.parsed.imports);
        known.imports.addAll(Arrays.asList(scala ? SCALA_IMPORTS : GROOVY_IMPORTS));
        known.types.addAll(file.parsed.types);
        for (TypeInfo type : file.parsed.types) type.imports = known.imports;
        for (ScriptParser.ScriptFile other : others) {
            for (TypeInfo type : other.parsed.types) {
                if (known.byQualifiedName(type.qualifiedName) == null) known.types.add(type);
            }
        }
        Set<String> imported = new HashSet<>();
        for (String name : file.parsed.imports) imported.add(Types.simpleName(name));
        for (TypeInfo type : ScriptLibrary.types(scala)) {
            if (!imported.contains(type.simpleName) || type.qualifiedName.startsWith("gdk.")
                    || importedFromScala(type.simpleName)) known.types.add(type);
        }
        this.env = new TypeEnvironment(known, javaProject, jars, loader);
        env.platformIndexed = platformIndexed;
        List<TypeInfo.Member> elsewhere = new ArrayList<>();
        for (ScriptParser.ScriptFile other : others) {
            if (scala && other.parsed.packageName.equals(file.parsed.packageName)) elsewhere.addAll(other.topLevel);
        }
        this.typer = new ScriptTyper(t, scala, env, file, file.typeAt(this.caret), ScriptScope.locals(t, scala), elsewhere);
    }

    /** {@code import scala.collection.mutable.ListBuffer} means the one the tables describe. */
    private boolean importedFromScala(String simpleName) {
        for (String name : file.parsed.imports) {
            if (name.startsWith("scala.") && Types.simpleName(name).equals(simpleName)) return true;
        }
        return false;
    }

    /**
     * @param others the project's other files in the same language
     * @param jars   the platform and the project's libraries
     */
    @NonNull
    static JavaCompletionEngine.Result complete(@NonNull CharSequence source, int caret, boolean scala,
                                                @NonNull List<ScriptParser.ScriptFile> others,
                                                @Nullable ProjectIndex javaProject, @Nullable List<JarIndex> jars,
                                                boolean platformIndexed, @Nullable ClassLoader loader) {
        return new ScriptCompletionEngine(source, caret, scala, others, javaProject, jars, platformIndexed, loader).run();
    }

    // ── Where the caret is ──────────────────────────────────────────────────

    private Token at(int i) {
        return ScriptLexer.get(t, i);
    }

    private JavaCompletionEngine.Result run() {
        if (inert) return result();
        int mark = t.size() - 1;
        Token before = at(mark - 1);
        boolean sameLine = !at(mark).first;
        int line = mark;
        while (line > 0 && !at(line).first) line--;
        if (at(line).is("import") && line < mark) {
            packageContents(dotted(line + 1, mark), before.is("."));
            return result();
        }
        if (at(line).is("package") && line < mark) return result();
        if (before.is(".") || before.is("?.") || before.is("*.") || before.is(".&")) {
            afterDot(mark - 1);
            return result();
        }
        if (before.is("@")) {
            types(true, true);
            return result();
        }
        if (sameLine && (before.is("class") || before.is("interface") || before.is("trait") || before.is("object")
                || before.is("enum") || before.is("val") || before.is("var") && scala)) {
            focused = false;
            return result();
        }
        if (sameLine && before.is("def")) {
            if (scala && at(mark - 2).is("override")) overrides();
            else if (!scala) types(false, false);
            focused = false;
            return result();
        }
        if (before.is("override") && scala) {
            for (String word : new String[] {"def", "val", "lazy", "protected"}) keyword(word, T_KEYWORD);
            overrides();
            return result();
        }
        boolean typeWanted = before.is("new") || before.is("extends") || before.is("implements") || before.is("with")
                || before.is("throws") || before.is("instanceof") || scala && scalaTypePlace(mark);
        if (typeWanted) {
            types(false, true);
            return result();
        }
        // An empty line does not open the list by itself.
        if (prefix.isEmpty()) return result();
        if (before.word() && sameLine && !afterWord(before.text)) {
            // "String na|": a name is being thought up.
            if (!scala && Character.isUpperCase(before.text.charAt(0))) {
                names(before.text);
                focused = false;
                return result();
            }
        }
        code(line == mark || before.is("{") || before.is(";") || before.is("}") || before.is("=>") || before.is("->"));
        return result();
    }

    private static boolean afterWord(String word) {
        return Character.isLowerCase(word.charAt(0));
    }

    /** After the colon of a declaration, or inside the brackets of a type. */
    private boolean scalaTypePlace(int mark) {
        Token before = at(mark - 1);
        if (before.is(":")) return at(mark - 2).word() || at(mark - 2).is(")") || at(mark - 2).is("]");
        if (before.is("[") || before.is(",")) {
            int depth = 0;
            for (int i = mark - 1; i >= 0; i--) {
                if (at(i).is("]")) depth++;
                else if (at(i).is("[") && depth-- == 0) return at(i - 1).word();
                else if (at(i).is("(") || at(i).is("{") || at(i).is("=")) return false;
            }
        }
        return before.is("=>") && at(mark - 2).word() && at(mark - 3).is(":");
    }

    private String dotted(int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (!at(i).is("static")) sb.append(at(i).text);
        }
        String name = sb.toString();
        if (name.endsWith("{")) name = name.substring(0, name.length() - 1);
        else if (name.indexOf('{') >= 0) name = name.substring(0, name.indexOf('{'));
        return name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
    }

    // ── After a dot ─────────────────────────────────────────────────────────

    private void afterDot(int dot) {
        ScriptTyper.Typed receiver = typer.receiver(dot);
        if (receiver.packageName != null) {
            packageContents(receiver.packageName, true);
            return;
        }
        if (receiver.type == null) {
            // Unknown, but every value has these.
            if (!scala) offerMembers(typer.membersOf("gdk.AnyObject"), false);
            return;
        }
        String type = at(dot).is("*.") ? typer.elementOf(receiver.type) : receiver.type;
        if (receiver.isStatic) staticMembers(receiver.type);
        else offerMembers(typer.membersOf(type), false);
    }

    private void staticMembers(String type) {
        TypeInfo owner = env.resolve(type, typer.scope());
        if (owner == null) return;
        if (scala && owner.packageName.equals("scala")) {
            for (String[] f : ScriptLibrary.SCALA_FACTORIES) {
                Candidate c = new Candidate(Candidate.Kind.METHOD, f[0]);
                c.tail = f[1];
                c.typeText = owner.simpleName + "[A]";
                c.tier = T_MEMBER;
                if (f[2] != null) c.snippet = f[2];
                else {
                    c.call = true;
                    c.hasParameters = true;
                }
                offer(c);
            }
        }
        offerMembers(typer.membersOf(owner.qualifiedName), true);
        for (String nested : owner.nestedTypes) {
            TypeInfo inner = env.nestedType(owner, nested);
            if (inner == null) continue;
            Candidate c = typeCandidate(inner, null);
            c.tier = T_MEMBER - 20;
            offer(c);
        }
        if (!scala) {
            keyword("class", T_OBJECT_MEMBER);
            keyword("metaClass", T_OBJECT_MEMBER - 50);
        }
    }

    private void offerMembers(List<MemberCollector.Found> members, boolean statics) {
        Set<String> properties = new HashSet<>();
        for (MemberCollector.Found f : members) {
            TypeInfo.Member m = f.member;
            if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR || m.name.indexOf('$') >= 0 || m.name.startsWith("_") && !scala) continue;
            if (statics != ScriptTyper.isStatic(m) && (statics || !m.isStatic() || scala)) continue;
            if (!accessible(f)) continue;
            String property = scala || m.isStatic() || f.owner.packageName.equals("gdk") ? null : propertyOf(m);
            if (property != null && !hasField(members, property) && properties.add(property)) {
                Candidate c = new Candidate(Candidate.Kind.PROPERTY, property);
                c.typeText = display(f.type);
                c.tier = memberTier(f) + 5;
                c.depth = f.depth;
                offer(c);
            }
            Candidate c = member(f);
            if (property != null) c.tier -= 200;                      // Groovy writes file.name
            if (!statics && m.isStatic()) c.tier -= 200;
            if (EVERYDAY.contains(m.name)) c.bonus += 30;
            offer(c);
        }
    }

    private static boolean hasField(List<MemberCollector.Found> members, String name) {
        for (MemberCollector.Found f : members) if (f.member.isField() && f.member.name.equals(name)) return true;
        return false;
    }

    @Nullable
    private static String propertyOf(TypeInfo.Member m) {
        if (!m.isMethod() || !m.paramTypes.isEmpty() || m.type.equals("void")) return null;
        String name = m.name;
        int cut = name.startsWith("get") ? 3 : name.startsWith("is") && m.type.equalsIgnoreCase("boolean") ? 2 : 0;
        if (cut == 0 || name.length() == cut || !Character.isUpperCase(name.charAt(cut))) return null;
        String rest = name.substring(cut);
        if (rest.length() > 1 && Character.isUpperCase(rest.charAt(1))) return rest;
        return Character.toLowerCase(rest.charAt(0)) + rest.substring(1);
    }

    private boolean accessible(MemberCollector.Found f) {
        if (typer.enclosing != null && (f.owner == typer.enclosing
                || typer.enclosing.qualifiedName.equals(f.owner.qualifiedName))) return true;
        TypeInfo.Member m = f.member;
        if (m.isPrivate()) return false;
        if (m.isPublic() || f.owner.imports != null || f.owner.isInterface()
                || ScriptLibrary.hidden(f.owner) || f.owner.packageName.equals("scala")) return true;
        return m.isProtected() && typer.enclosing != null && typer.enclosing.superType != null;
    }

    private int memberTier(MemberCollector.Found f) {
        if (f.depth >= MemberCollector.OBJECT_DEPTH || f.owner.simpleName.equals("AnyObject")
                || f.owner.simpleName.equals("Any_")) return T_OBJECT_MEMBER;
        return T_MEMBER - Math.min(f.depth, 20) * 5;
    }

    private Candidate member(MemberCollector.Found f) {
        Candidate c = declared(f.member, f.paramTypes, f.type.isEmpty() ? typer.typeOf(f.member) : f.type);
        c.depth = f.depth;
        c.tier = memberTier(f);
        c.isStatic = f.member.isStatic();
        c.deprecated = f.member.deprecated;
        // Scala's own methods without parameters may not be called with ().
        if (scala && c.call && !c.hasParameters && f.owner.imports == null && !f.owner.packageName.startsWith("java")) {
            c.call = false;
        }
        return c;
    }

    private Candidate declared(TypeInfo.Member m, List<String> parameters, @Nullable String type) {
        Candidate c;
        if (m.isMethod()) {
            c = new Candidate(Candidate.Kind.METHOD, m.name);
            c.tail = parameterList(m, parameters);
            c.call = true;
            c.hasParameters = !parameters.isEmpty();
            String last = parameters.isEmpty() ? "" : Types.simpleName(Types.erasure(parameters.get(parameters.size() - 1)));
            if (!scala && last.equals("Closure")) {
                c.snippet = m.name + (parameters.size() > 1 ? "($1)" : "") + " { $0 }";
            } else if (scala && m.name.matches("fold|foldLeft|foldRight|scanLeft") && !last.startsWith("Function")) {
                c.snippet = m.name + "($1)($0)";
            } else if (scala && last.equals("PartialFunction")) {
                c.snippet = m.name + " { case $1 => $0 }";
            }
        } else if (m.kind == TypeInfo.Member.Kind.ENUM_CONSTANT) {
            c = new Candidate(Candidate.Kind.ENUM_CONSTANT, m.name);
        } else {
            c = new Candidate(scala ? Candidate.Kind.PROPERTY : Candidate.Kind.FIELD, m.name);
        }
        c.typeText = display(type);
        return c;
    }

    private String parameterList(TypeInfo.Member m, List<String> types) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < types.size(); i++) {
            if (i > 0) sb.append(", ");
            String name = i < m.paramNames.size() ? m.paramNames.get(i) : "";
            String type = display(types.get(i));
            if (scala) sb.append(name.isEmpty() ? "" : name + ": ").append(type);
            else sb.append(type).append(name.isEmpty() ? "" : " " + name);
        }
        return sb.append(')').toString();
    }

    /** The type as the language writes it. */
    private String display(@Nullable String type) {
        if (type == null) return "";
        String shown = Types.display(type);
        return scala ? scala(shown) : shown;
    }

    static String scala(String type) {
        if (type.endsWith("[]")) return "Array[" + scala(type.substring(0, type.length() - 2)) + "]";
        switch (type) {
            case "int": case "Integer": return "Int";
            case "long": return "Long";
            case "double": return "Double";
            case "float": return "Float";
            case "boolean": return "Boolean";
            case "char": case "Character": return "Char";
            case "byte": return "Byte";
            case "short": return "Short";
            case "void": return "Unit";
            case "Object": return "Any";
            default: break;
        }
        int angle = type.indexOf('<');
        if (angle < 0) return type;
        List<String> args = new ArrayList<>();
        for (String a : Types.typeArguments(type)) args.add(scala(a.trim()));
        String name = type.substring(0, angle);
        if (name.startsWith("Function") && !args.isEmpty()) {
            String result = args.remove(args.size() - 1);
            return (args.size() == 1 ? args.get(0) : "(" + String.join(", ", args) + ")") + " => " + result;
        }
        if (name.startsWith("Tuple")) return "(" + String.join(", ", args) + ")";
        return name + "[" + String.join(", ", args) + "]";
    }

    // ── Names in scope ──────────────────────────────────────────────────────

    private void code(boolean statement) {
        int rank = 0;
        for (Local l : typer.locals) {
            boolean function = l.signature != null;
            Candidate c = new Candidate(function ? Candidate.Kind.METHOD
                    : l.parameter ? Candidate.Kind.PARAMETER : Candidate.Kind.LOCAL, l.name);
            c.typeText = display(typer.typeOf(l));
            c.tier = T_LOCAL - Math.min(rank++, 30);
            if (function && !l.signature.isEmpty()) {
                c.call = true;
                c.hasParameters = true;
            }
            offer(c);
        }
        int hop = 0;
        for (TypeInfo owner = typer.enclosing; owner != null; owner = env.findQualified(owner.outerName)) {
            for (MemberCollector.Found f : MemberCollector.collect(env, owner.qualifiedName, typer.scope())) {
                TypeInfo.Member m = f.member;
                if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR || m.name.indexOf('$') >= 0 || !accessible(f)) continue;
                Candidate c = member(f);
                c.tier -= 20 * hop;
                offer(c);
            }
            if (!scala && hop == 0) keyword("println", 0);
            hop++;
        }
        for (List<TypeInfo.Member> members : Arrays.asList(file.topLevel, typer.elsewhere)) {
            for (TypeInfo.Member m : members) {
                Candidate c = declared(m, m.paramTypes, typer.typeOf(m));
                c.tier = T_MEMBER;
                offer(c);
            }
        }
        for (String[] f : scala ? ScriptLibrary.SCALA_FUNCTIONS : ScriptLibrary.GROOVY_FUNCTIONS) {
            Candidate c = new Candidate(Candidate.Kind.FUNCTION, f[0]);
            c.tail = f[1];
            c.typeText = f[2];
            c.tier = T_LIBRARY;
            if (f[3] != null) c.snippet = f[3];
            else {
                c.call = true;
                c.hasParameters = true;
            }
            found.remove(key(c));
            offer(c);
        }
        boolean classBody = inClassBody();
        boolean top = typer.enclosing == null && depth() == 0;
        String[] words = classBody ? scala ? SCALA_CLASS : GROOVY_CLASS : scala ? SCALA_WORDS : GROOVY_WORDS;
        for (int i = 0; i < words.length; i++) keyword(words[i], T_KEYWORD - i);
        if (top && statement) {
            String[] more = scala ? SCALA_TOP : GROOVY_TOP;
            for (int i = 0; i < more.length; i++) keyword(more[i], T_KEYWORD - i);
        }
        if (statement) templates(top, classBody);
        types(false, false);
    }

    private int depth() {
        int depth = 0;
        for (Token k : t) {
            if (k.is("{")) depth++;
            else if (k.is("}")) depth--;
        }
        return Math.max(0, depth);
    }

    /** Directly between the braces of a class, not in one of its methods. */
    private boolean inClassBody() {
        if (typer.enclosing == null) return false;
        int depth = 0;
        for (int i = t.size() - 2; i >= 0; i--) {
            if (at(i).is("}")) depth++;
            else if (at(i).is("{") && depth-- == 0) return at(i).end == bodyStart();
        }
        // Scala 3 bodies have no brace to look for.
        return scala && at(t.size() - 1).first && indentedMember();
    }

    private int bodyStart() {
        int[] body = file.bodies.get(typer.enclosing);
        return body == null ? -1 : body[0];
    }

    private boolean indentedMember() {
        int column = at(t.size() - 1).column;
        for (int i = t.size() - 2; i >= 0 && at(i).start >= bodyStart(); i--) {
            if (at(i).first && at(i).column < column) return false;
        }
        return true;
    }

    private void keyword(String word, int tier) {
        if (tier == 0) return;
        Candidate c = new Candidate(Candidate.Kind.KEYWORD, word);
        c.tier = tier;
        offer(c);
    }

    private static final String[][] GROOVY_TEMPLATES = {
            {"for", "for (x in list)", "for (${1:item} in ${2:list}) {\n    $0\n\\}"},
            {"fori", "for with an index", "for (int ${1:i} = 0; ${1:i} < ${2:n}; ${1:i}++) {\n    $0\n\\}"},
            {"ifn", "if null", "if (${1:value} == null) {\n    $0\n\\}"},
            {"each", "list.each { }", "${1:list}.each { ${2:item} ->\n    $0\n\\}"},
            {"trycatch", "try and catch", "try {\n    $0\n\\} catch (${1:Exception} e) {\n    e.printStackTrace()\n\\}"},
    };
    private static final String[][] GROOVY_TOP_TEMPLATES = {
            {"class", "class with a body", "class ${1:Name} {\n    $0\n\\}"},
            {"main", "main method", "static void main(String[] args) {\n    $0\n\\}"},
            {"method", "def method", "def ${1:name}($2) {\n    $0\n\\}"},
    };
    private static final String[][] SCALA_TEMPLATES = {
            {"fory", "for … yield", "for (${1:x} <- ${2:list}) yield $0"},
            {"foreach", "loop over a collection", "for (${1:x} <- ${2:list}) {\n  $0\n\\}"},
            {"matchcase", "match with cases", "${1:value} match {\n  case ${2:_} => $0\n\\}"},
            {"trycatch", "try and catch", "try {\n  $0\n\\} catch {\n  case e: ${1:Exception} => e.printStackTrace()\n\\}"},
            {"method", "def with a body", "def ${1:name}($2): ${3:Unit} = {\n  $0\n\\}"},
    };
    private static final String[][] SCALA_TOP_TEMPLATES = {
            {"main", "main method", "def main(args: Array[String]): Unit = {\n  $0\n\\}"},
            {"mainobject", "object with a main method",
                    "object ${1:Main} {\n  def main(args: Array[String]): Unit = {\n    $0\n  \\}\n\\}"},
            {"caseclass", "case class", "case class ${1:Name}(${2:value: String})$0"},
            {"object", "object with a body", "object ${1:Name} {\n  $0\n\\}"},
            {"trait", "trait with a body", "trait ${1:Name} {\n  $0\n\\}"},
    };

    private void templates(boolean top, boolean classBody) {
        if (!classBody) template(scala ? SCALA_TEMPLATES : GROOVY_TEMPLATES);
        if (top || classBody) template(scala ? SCALA_TOP_TEMPLATES : GROOVY_TOP_TEMPLATES);
    }

    private void template(String[][] all) {
        for (String[] row : all) {
            Candidate c = new Candidate(Candidate.Kind.TEMPLATE, row[0]);
            c.typeText = row[1];
            c.snippet = row[2];
            c.tier = T_TEMPLATE;
            offer(c);
        }
    }

    private void names(String type) {
        for (String name : NameSuggester.suggest(type)) {
            Candidate c = new Candidate(Candidate.Kind.LOCAL, name);
            c.typeText = type;
            c.tier = T_LOCAL;
            offer(c);
        }
    }

    /** Methods of the parents that can be written again here. */
    private void overrides() {
        TypeInfo self = typer.enclosing;
        if (self == null) return;
        boolean afterDef = at(t.size() - 2).is("def");
        for (MemberCollector.Found f : MemberCollector.collect(env, self.qualifiedName, typer.scope())) {
            TypeInfo.Member m = f.member;
            if (!m.isMethod() && !m.isAbstract() || f.owner == self || m.isStatic() || m.isFinal() || m.isPrivate()
                    || m.name.indexOf('$') >= 0 || f.owner.qualifiedName.equals(self.qualifiedName)) continue;
            if (f.depth >= MemberCollector.OBJECT_DEPTH && !m.name.matches("toString|equals|hashCode")) continue;
            Candidate c = new Candidate(Candidate.Kind.METHOD, m.name);
            c.tail = m.isMethod() ? parameterList(m, f.paramTypes) : "";
            c.typeText = display(f.type);
            c.snippet = (afterDef ? "" : "def ") + m.name + Templates.escape(c.tail) + ": " + Templates.escape(c.typeText)
                    + " = {\n  $0\n\\}";
            c.tier = f.depth >= MemberCollector.OBJECT_DEPTH ? T_OBJECT_MEMBER : T_MEMBER + (m.isAbstract() ? 20 : 0);
            offer(c);
        }
    }

    // ── Classes and packages ────────────────────────────────────────────────

    private void types(boolean annotationsOnly, boolean wanted) {
        boolean capital = !prefix.isEmpty() && Character.isUpperCase(prefix.charAt(0));
        boolean wide = wanted && !prefix.isEmpty() || capital || prefix.length() >= 3;
        Set<String> seen = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (TypeInfo type : env.current.types) {
            if (ScriptLibrary.hidden(type) || annotationsOnly && type.kind != TypeInfo.Kind.ANNOTATION) continue;
            if (!seen.add(type.qualifiedName)) continue;
            boolean library = type.packageName.equals("scala") && ScriptLibrary.types(true).contains(type);
            boolean here = file.parsed.types.contains(type) || (library ? !needsImport(type.simpleName)
                    : inScope(type.qualifiedName, type.packageName, type.outerName));
            if (!here && !wide) continue;
            names.add(type.simpleName);
            String qualified = library && needsImport(type.simpleName) ? realName(type.simpleName) : type.qualifiedName;
            Candidate c = typeCandidate(type, here ? null : qualified);
            if (library) c.typeText = "scala";
            c.tier = here ? T_TYPE_IN_SCOPE + (library ? 0 : 10) : T_TYPE_PROJECT;
            offer(c);
        }
        if (env.project != null) {
            for (TypeInfo type : env.project.types()) {
                if (annotationsOnly && type.kind != TypeInfo.Kind.ANNOTATION || !seen.add(type.qualifiedName)) continue;
                boolean here = inScope(type.qualifiedName, type.packageName, type.outerName);
                if (!here && !wide) continue;
                Candidate c = typeCandidate(type, here ? null : type.qualifiedName);
                c.tier = here ? T_TYPE_IN_SCOPE : T_TYPE_PROJECT;
                offer(c);
            }
        }
        for (JarIndex jar : env.jars) {
            for (JarIndex.Entry entry : jar.entries()) {
                if (!matcher.mayMatch(entry.letters)) continue;
                CamelHumpMatcher.Match match = matcher.match(entry.simpleName);
                if (match == null || entry.simpleName.indexOf('$') >= 0) continue;
                boolean here = inScope(entry.qualifiedName, entry.packageName, entry.nested ? "" : null);
                if (!here && (!wide || !capital && !match.fromStart)) continue;
                if (entry.packageName.startsWith("scala") && names.contains(entry.simpleName)) continue;
                if (!seen.add(entry.qualifiedName)) continue;
                Candidate c = new Candidate(Candidate.Kind.CLASS, entry.simpleName);
                c.typeText = Types.packageOf(entry.qualifiedName);
                c.importName = here ? null : entry.qualifiedName;
                c.importStyle = scala ? Candidate.ImportStyle.KOTLIN : Candidate.ImportStyle.JAVA;
                c.tier = here ? T_TYPE_IN_SCOPE - 5
                        : KnownClasses.isCommon(entry.qualifiedName) ? T_TYPE_COMMON : T_TYPE_OTHER;
                if (offer(c)) jarOrigins.put(c, new Object[] {jar, entry, annotationsOnly});
            }
        }
        if (!env.platformIndexed) {
            for (String name : KnownClasses.all()) {
                if (matcher.match(Types.simpleName(name)) == null || !seen.add(name)) continue;
                TypeInfo type = env.findQualified(name);
                if (type == null || annotationsOnly && type.kind != TypeInfo.Kind.ANNOTATION) continue;
                boolean here = inScope(name, type.packageName, type.outerName);
                if (!here && !wide) continue;
                Candidate c = typeCandidate(type, here ? null : name);
                c.tier = here ? T_TYPE_IN_SCOPE - 5 : T_TYPE_COMMON;
                offer(c);
            }
        }
    }

    /** The few classes of the tables that Scala does not import by itself. */
    private boolean needsImport(String name) {
        return !importedFromScala(name) && !name.equals(realName(name).substring(realName(name).lastIndexOf('.') + 1))
                || !importedFromScala(name) && realName(name).indexOf('.') >= 0;
    }

    private static String realName(String name) {
        switch (name) {
            case "ListBuffer": case "ArrayBuffer": return "scala.collection.mutable." + name;
            case "Future": return "scala.concurrent.Future";
            case "Try": return "scala.util.Try";
            case "Regex": return "scala.util.matching.Regex";
            default: return name;
        }
    }

    private boolean inScope(String qualified, String packageName, @Nullable String outer) {
        if (file.parsed.imports.contains(qualified)) return true;
        if (outer != null) return false;
        if (packageName.equals("java.lang") || packageName.equals(file.parsed.packageName)) return true;
        return env.current.imports.contains(packageName + ".*") || env.current.imports.contains(qualified);
    }

    private Candidate typeCandidate(TypeInfo type, @Nullable String importName) {
        Candidate c = new Candidate(kindOf(type.kind), type.simpleName);
        c.typeText = Types.packageOf(type.qualifiedName);
        c.importName = importName != null && importName.indexOf('.') > 0 ? importName : null;
        c.importStyle = scala ? Candidate.ImportStyle.KOTLIN : Candidate.ImportStyle.JAVA;
        c.deprecated = type.deprecated;
        return c;
    }

    private static Candidate.Kind kindOf(TypeInfo.Kind kind) {
        switch (kind) {
            case INTERFACE:  return Candidate.Kind.INTERFACE;
            case ENUM:       return Candidate.Kind.ENUM;
            case RECORD:     return Candidate.Kind.RECORD;
            case ANNOTATION: return Candidate.Kind.ANNOTATION;
            default:         return Candidate.Kind.CLASS;
        }
    }

    private void packageContents(String qualifier, boolean afterDot) {
        if (!afterDot) qualifier = "";
        Set<String> packages = new TreeSet<>();
        Set<String> all = new HashSet<>();
        for (JarIndex jar : env.jars) all.addAll(jar.packages());
        if (env.project != null) all.addAll(env.project.packages());
        for (ScriptParser.ScriptFile other : others) all.add(other.parsed.packageName);
        if (!env.platformIndexed) for (String name : KnownClasses.all()) all.add(Types.packageOf(name));
        String head = qualifier.isEmpty() ? "" : qualifier + ".";
        for (String name : all) {
            if (name == null || !name.startsWith(head) || name.length() <= head.length()) continue;
            int dot = name.indexOf('.', head.length());
            packages.add(dot < 0 ? name.substring(head.length()) : name.substring(head.length(), dot));
        }
        for (String name : packages) {
            Candidate c = new Candidate(Candidate.Kind.PACKAGE, name);
            c.insertText = name + ".";
            c.reopen = true;
            c.tier = T_PACKAGE;
            offer(c);
        }
        if (qualifier.isEmpty()) return;
        Set<String> seen = new HashSet<>();
        for (TypeInfo type : env.current.types) {
            if (type.packageName.equals(qualifier) && type.outerName == null && !ScriptLibrary.hidden(type)
                    && seen.add(type.simpleName)) {
                Candidate c = typeCandidate(type, null);
                c.tier = T_TYPE_IN_SCOPE;
                offer(c);
            }
        }
        if (env.project != null) {
            for (TypeInfo type : env.project.types()) {
                if (!type.packageName.equals(qualifier) || type.outerName != null || !seen.add(type.simpleName)) continue;
                Candidate c = typeCandidate(type, null);
                c.tier = T_TYPE_IN_SCOPE;
                offer(c);
            }
        }
        for (JarIndex jar : env.jars) {
            if (!jar.hasPackage(qualifier)) continue;
            for (JarIndex.Entry entry : jar.entries()) {
                if (entry.nested || !entry.packageName.equals(qualifier) || !seen.add(entry.simpleName)) continue;
                Candidate c = new Candidate(Candidate.Kind.CLASS, entry.simpleName);
                c.typeText = qualifier;
                c.tier = T_TYPE_COMMON;
                if (offer(c)) jarOrigins.put(c, new Object[] {jar, entry, false});
            }
        }
        if (!env.platformIndexed) {
            for (String name : KnownClasses.all()) {
                if (!qualifier.equals(Types.packageOf(name)) || !seen.add(Types.simpleName(name))) continue;
                Candidate c = new Candidate(Candidate.Kind.CLASS, Types.simpleName(name));
                c.typeText = qualifier;
                c.tier = T_TYPE_COMMON;
                offer(c);
            }
        }
        Candidate every = new Candidate(Candidate.Kind.KEYWORD, "*");
        every.tier = T_PACKAGE - 50;
        offer(every);
    }

    // ── Collecting ──────────────────────────────────────────────────────────

    private static String key(Candidate c) {
        return (c.kind == Candidate.Kind.TEMPLATE ? "t:" : c.call || c.snippet != null ? "c:" : "n:") + c.name
                + (c.kind == Candidate.Kind.METHOD ? c.tail : c.isType() ? c.typeText : "");
    }

    private boolean offer(Candidate c) {
        CamelHumpMatcher.Match match = matcher.match(c.name);
        if (match == null) return false;
        c.match = match;
        return found.putIfAbsent(key(c), c) == null;
    }

    private JavaCompletionEngine.Result result() {
        List<Candidate> all = new ArrayList<>(found.values());
        for (Candidate c : all) {
            if (!prefix.isEmpty() && c.name.startsWith(prefix)) c.bonus += 40;
            c.bonus += UsageStats.boostOf(language, c);
        }
        Collections.sort(all, (a, b) -> {
            int byBucket = bucket(b) - bucket(a);
            if (byBucket != 0) return byBucket;
            int byScore = (b.tier + b.bonus) - (a.tier + a.bonus);
            if (byScore != 0) return byScore;
            int byName = a.name.compareToIgnoreCase(b.name);
            return byName != 0 ? byName : a.tail.length() - b.tail.length();
        });
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : all) {
            if (out.size() >= LIMIT) break;
            Object[] origin = jarOrigins.get(c);
            if (origin != null) {
                int access = ((JarIndex) origin[0]).access((JarIndex.Entry) origin[1]);
                if (!ClassFileReader.isPublicAccess(access)) continue;
                c.kind = kindOf(ClassFileReader.kindOfAccess(access));
                if ((Boolean) origin[2] && c.kind != Candidate.Kind.ANNOTATION) continue;
            }
            if (c.isType() && at(t.size() - 2).is("new")) constructor(c);
            out.add(c);
        }
        int suffix = 0;
        while (caret + suffix < source.length()
                && Character.isJavaIdentifierPart(source.charAt(caret + suffix))) suffix++;
        return new JavaCompletionEngine.Result(out, prefix, suffix, focused && !out.isEmpty());
    }

    private void constructor(Candidate c) {
        String qualified = c.importName != null ? c.importName : c.typeText.isEmpty() ? c.name : c.typeText + "." + c.name;
        TypeInfo type = env.findQualified(qualified);
        if (type == null) type = env.resolve(c.name, typer.scope());
        boolean arguments = type == null;
        if (type != null) {
            for (TypeInfo.Member m : type.members) {
                if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR && !m.paramTypes.isEmpty()) arguments = true;
            }
        }
        c.insertText = c.name + "()";
        c.caretBack = arguments ? 1 : 0;
    }

    private int bucket(Candidate c) {
        if (prefix.isEmpty() || c.match == null) return 2;
        if (matcher.isExact(c.name)) return 3;
        return c.match.fromStart ? 2 : 0;
    }
}
