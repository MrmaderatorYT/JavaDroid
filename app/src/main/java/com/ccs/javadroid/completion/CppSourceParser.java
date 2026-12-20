package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.CppLexer.Token;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads the declarations of a C or C++ text: functions, variables, classes
 * with their members, enums, typedefs, namespaces, macros.
 *
 * <p>It is not a compiler front end and does not try to be. It reads
 * declarations and steps over everything else — function bodies, initializers,
 * template argument expressions — by matching brackets. That is enough for
 * completion, and it is what makes the parser tolerant: the text in an editor
 * is broken most of the time, and a declaration that cannot be read costs that
 * one declaration, not the rest of the file.</p>
 *
 * <p>An unclosed brace is the usual damage, since the caret is typically in
 * the function that is being written. Where a body never closes, it is taken
 * to end at the next line that starts in the first column, which is where the
 * next function begins in code that is indented at all.</p>
 */
final class CppSourceParser {

    private static final Set<String> BUILTIN = new HashSet<>(Arrays.asList(
            "unsigned", "signed", "long", "short", "int", "char", "float", "double", "void",
            "bool", "_Bool", "wchar_t", "char8_t", "char16_t", "char32_t", "auto", "__int128",
            "_Complex", "__signed__"));
    /** Specifiers that say nothing about the type. */
    private static final Set<String> SPECIFIERS = new HashSet<>(Arrays.asList(
            "static", "extern", "inline", "__inline", "__inline__", "virtual", "explicit",
            "constexpr", "consteval", "constinit", "mutable", "register", "thread_local",
            "_Thread_local", "typename", "friend", "__extension__", "_Noreturn", "restrict",
            "__restrict", "volatile", "__volatile__", "typedef"));
    private static final Set<String> PAREN_SPECIFIERS = new HashSet<>(Arrays.asList(
            "__attribute__", "__declspec", "alignas", "_Alignas", "_Atomic", "__asm__", "asm"));
    /** Annotations system headers hang on pointers and parameters. */
    static final Set<String> NOISE = new HashSet<>(Arrays.asList(
            "_Nonnull", "_Nullable", "_Null_unspecified", "__restrict", "restrict", "__unused",
            "__nonnull", "__nullable", "__cdecl", "__stdcall", "__fastcall", "__ptr64",
            "__restrict__"));

    /**
     * Whether a word is an annotation macro rather than part of a declaration:
     * the nullability qualifiers, and the upper-case {@code __NAMES} system
     * headers are sprinkled with.
     */
    static boolean isNoise(@NonNull String word) {
        if (NOISE.contains(word)) return true;
        if (word.length() < 5 || !word.startsWith("__")) return false;
        boolean letters = false;
        for (int i = 2; i < word.length(); i++) {
            char c = word.charAt(i);
            if (c >= 'a' && c <= 'z') return false;
            if (c >= 'A' && c <= 'Z') letters = true;
        }
        return letters;
    }

    final List<Token> t;
    final int n;
    /** For every bracket, the index of its partner, or -1 when it has none. */
    final int[] match;
    private final CppUnit unit = new CppUnit();
    private static final Token EOF = new Token(CppLexer.PUNCT, "", Integer.MAX_VALUE, Integer.MAX_VALUE);

    // What parseBaseType read.
    @Nullable CppType type;
    boolean sawStatic;
    boolean sawExtern;
    boolean sawFriend;
    boolean sawTypedef;
    // What ptrOps read.
    int ptrs;
    boolean ref;
    // What declaratorName read.
    private String declName = "";
    private String declQualifier = "";
    private int declNameAt = -1;
    private List<CppType> lastArgs = Collections.emptyList();
    private boolean deprecatedPending;

    /** Where declarations are being read: the namespace or class, and the access in force. */
    private static final class Ctx {
        final String scope;
        @Nullable final CppSymbol cls;
        CppSymbol.Access access;

        Ctx(String scope, @Nullable CppSymbol cls, CppSymbol.Access access) {
            this.scope = scope;
            this.cls = cls;
            this.access = access;
        }
    }

    CppSourceParser(@NonNull List<Token> tokens) {
        this.t = tokens;
        this.n = tokens.size();
        this.match = new int[n];
        computeMatches();
    }

    @NonNull
    static CppUnit parse(@NonNull CharSequence source) {
        return new CppSourceParser(CppLexer.lex(source).tokens).parseUnit();
    }

    @NonNull
    CppUnit parseUnit() {
        scope(0, n, new Ctx("", null, CppSymbol.Access.PUBLIC));
        return unit;
    }

    @NonNull
    static String join(@NonNull String scope, @NonNull String name) {
        return scope.isEmpty() ? name : name.isEmpty() ? scope : scope + "::" + name;
    }

    // ── Tokens ──────────────────────────────────────────────────────────────

    Token tok(int i) {
        return i >= 0 && i < n ? t.get(i) : EOF;
    }

    boolean is(int i, String s) {
        return i >= 0 && i < n && t.get(i).is(s);
    }

    boolean isName(int i) {
        return i >= 0 && i < n && t.get(i).isName();
    }

    private boolean isDirective(int i) {
        return i >= 0 && i < n && t.get(i).kind == CppLexer.DIRECTIVE;
    }

    /**
     * Pairs up brackets. A closing brace also closes any parenthesis left open
     * inside its block: an unfinished call is the commonest thing at a caret,
     * and it must not swallow the rest of the function.
     */
    private void computeMatches() {
        Arrays.fill(match, -1);
        int[] stack = new int[n];
        int sp = 0;
        for (int i = 0; i < n; i++) {
            Token k = t.get(i);
            if (k.kind != CppLexer.PUNCT || k.text.length() != 1) continue;
            char c = k.text.charAt(0);
            if (c == '(' || c == '[' || c == '{') {
                stack[sp++] = i;
            } else if (c == ')' || c == ']' || c == '}') {
                char open = c == ')' ? '(' : c == ']' ? '[' : '{';
                int at = sp - 1;
                while (at >= 0) {
                    char have = t.get(stack[at]).text.charAt(0);
                    if (have == open) break;
                    if (c != '}' && have == '{') {
                        at = -1;
                        break;
                    }
                    at--;
                }
                if (at >= 0) {
                    match[stack[at]] = i;
                    match[i] = stack[at];
                    sp = at;
                }
            }
        }
    }

    /** The index just past the bracket group that opens at {@code j}. */
    int afterMatch(int j) {
        int m = j >= 0 && j < n ? match[j] : -1;
        return m < 0 ? j + 1 : m + 1;
    }

    private boolean isOpenBracket(int j) {
        return is(j, "(") || is(j, "[") || is(j, "{");
    }

    /**
     * Where the block opening at {@code open} ends.
     *
     * @return the index its contents end at, the index to go on from, and the
     *         offset the block is taken to reach
     */
    private int[] body(int open, int end) {
        int close = match[open];
        if (close >= 0) return new int[] {close, close + 1, t.get(close).start};
        // Never closed. In code that is indented at all, the next line that
        // starts in the first column belongs to whatever comes after.
        boolean indented = open + 1 < end && !t.get(open + 1).atLineStart;
        int j = open + 1;
        if (indented) {
            for (; j < end; j++) {
                Token k = t.get(j);
                if (k.atLineStart && k.kind == CppLexer.IDENT && !is(j + 1, ":")) break;
            }
        } else {
            j = end;
        }
        return new int[] {j, j, j < n ? t.get(j).start - 1 : Integer.MAX_VALUE};
    }

    /** Steps over a declaration that could not be read. */
    private int skipDeclaration(int i, int end) {
        int j = i;
        while (j < end) {
            Token k = t.get(j);
            if (k.kind == CppLexer.DIRECTIVE) return j;
            if (k.is(";")) return j + 1;
            if (k.is("}")) return j;
            if (k.is("{")) {
                int m = match[j];
                if (m < 0) {
                    j++;
                    continue;
                }
                j = m + 1;
                return is(j, ";") ? j + 1 : j;
            }
            if (k.is("(") || k.is("[")) {
                j = afterMatch(j);
                continue;
            }
            if (j > i && k.atLineStart && k.kind == CppLexer.IDENT) return j;
            j++;
        }
        return end;
    }

    /** Steps over an initializer, to the comma or semicolon that ends it. */
    private int skipInitializer(int j, int end) {
        while (j < end) {
            Token k = t.get(j);
            if (k.is(",") || k.is(";") || k.is(")") || k.is("}") || k.kind == CppLexer.DIRECTIVE) return j;
            if (isOpenBracket(j) && match[j] > j) j = match[j] + 1;
            else j++;
        }
        return end;
    }

    private int skipAttributes(int j) {
        while (j < n) {
            if (is(j, "[") && is(j + 1, "[")) {
                int after = afterMatch(j);
                noteDeprecated(j, after);
                j = after;
            } else if (j < n && t.get(j).kind == CppLexer.IDENT && PAREN_SPECIFIERS.contains(t.get(j).text)) {
                int from = j;
                j++;
                if (is(j, "(")) j = afterMatch(j);
                noteDeprecated(from, j);
            } else {
                break;
            }
        }
        return j;
    }

    private void noteDeprecated(int from, int to) {
        for (int i = from; i < to && i < n; i++) {
            String s = t.get(i).text;
            if (s.equals("deprecated") || s.equals("__deprecated__")) deprecatedPending = true;
        }
    }

    /** The {@code >} that closes the {@code <} at {@code open}, or -1. */
    private int closeAngle(int open, int end) {
        int depth = 0;
        for (int j = open; j < end; j++) {
            Token k = t.get(j);
            if (k.is("<")) depth++;
            else if (k.is(">")) {
                if (--depth == 0) return j;
            } else if (k.is("(") || k.is("[") || k.is("{")) {
                int m = match[j];
                if (m < 0) return -1;
                j = m;
            } else if (k.is(";") || k.is("}") || k.kind == CppLexer.DIRECTIVE) {
                return -1;
            }
        }
        return -1;
    }

    // ── Scopes ──────────────────────────────────────────────────────────────

    private void scope(int i, int end, Ctx ctx) {
        while (i < end) {
            Token k = t.get(i);
            if (k.kind == CppLexer.DIRECTIVE) {
                directive(i);
                i++;
                continue;
            }
            if (k.kind != CppLexer.IDENT && !k.is("~") && !k.is("::") && !k.is("[")) {
                i++;
                continue;
            }
            int next = declaration(i, end, ctx);
            i = next > i ? next : i + 1;
        }
    }

    private void directive(int i) {
        Token d = t.get(i);
        if (d.directive.equals("define")) {
            define(i);
            return;
        }
        String target = CppLexer.includeTarget(d);
        if (target != null) unit.includes.add(new CppUnit.Include(target, d.start));
    }

    private void define(int i) {
        Token d = t.get(i);
        String line = d.text;
        int p = d.bodyStart - d.start;
        int len = line.length();
        while (p < len && (line.charAt(p) == ' ' || line.charAt(p) == '\t')) p++;
        int nameStart = p;
        while (p < len && CppLexer.isIdentPart(line.charAt(p))) p++;
        if (p == nameStart) return;
        String name = line.substring(nameStart, p);
        CppSymbol macro = new CppSymbol(CppSymbol.Kind.MACRO, name);
        macro.offset = d.start + nameStart;
        if (p < len && line.charAt(p) == '(') {
            macro.functionLike = true;
            int close = line.indexOf(')', p);
            if (close < 0) close = len;
            List<CppSymbol.Param> params = new ArrayList<>();
            for (String part : line.substring(p + 1, close).split(",")) {
                String param = part.trim();
                if (param.isEmpty()) continue;
                if (param.endsWith("...")) {
                    macro.variadic = true;
                    param = param.substring(0, param.length() - 3).trim();
                    if (param.isEmpty()) continue;
                }
                params.add(new CppSymbol.Param(null, param, param, -1));
            }
            macro.params = params;
            p = Math.min(len, close + 1);
        }
        String value = collapse(line.substring(p));
        macro.value = value.length() > 48 ? value.substring(0, 47) + "\u2026" : value;
        // An include guard is not something anyone completes to.
        if (value.isEmpty() && i > 0 && isDirective(i - 1) && t.get(i - 1).directive.equals("ifndef")
                && collapse(t.get(i - 1).text.substring(t.get(i - 1).bodyStart - t.get(i - 1).start))
                        .equals(name)) {
            return;
        }
        if (value.equals(name)) return;                 // "#define stdin stdin"
        for (CppSymbol known : unit.find(name)) {
            if (known.kind == CppSymbol.Kind.MACRO) return;
        }
        unit.add(macro);
    }

    /** One line of text out of a directive's body: splices and runs of blanks become a space. */
    private static String collapse(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length() && (s.charAt(i + 1) == '\n' || s.charAt(i + 1) == '\r')) {
                space = true;
                continue;
            }
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                space = true;
                continue;
            }
            if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '*') {
                int close = s.indexOf("*/", i + 2);
                i = close < 0 ? s.length() : close + 1;
                space = true;
                continue;
            }
            if (space && sb.length() > 0) sb.append(' ');
            space = false;
            sb.append(c);
        }
        return sb.toString();
    }

    // ── Declarations ────────────────────────────────────────────────────────

    private int declaration(int i, int end, Ctx ctx) {
        List<String> templateParams = null;
        boolean specialization = false;
        deprecatedPending = false;
        while (i < end) {
            Token k = t.get(i);
            if (k.is("template") && is(i + 1, "<")) {
                int close = closeAngle(i + 1, end);
                if (close < 0) return skipDeclaration(i, end);
                List<String> names = templateParamNames(i + 2, close);
                if (close == i + 2) specialization = true;
                if (templateParams == null) templateParams = names;
                else templateParams.addAll(names);
                i = close + 1;
                continue;
            }
            if (k.is("template") || k.is("__extension__") || k.is("export")) {
                i++;
                continue;
            }
            if (k.is("extern") && tok(i + 1).kind == CppLexer.STRING) {
                if (is(i + 2, "{")) {
                    int[] b = body(i + 2, end);
                    scope(i + 3, b[0], ctx);
                    return b[1];
                }
                i += 2;
                continue;
            }
            if (k.is("[") && is(i + 1, "[")) {
                i = skipAttributes(i);
                continue;
            }
            break;
        }
        if (i >= end) return end;
        Token k = t.get(i);
        if (k.is("inline") && is(i + 1, "namespace")) {
            i++;
            k = t.get(i);
        }
        if (k.is("namespace")) return namespace(i, end, ctx);
        if (k.is("concept") && isName(i + 1)) {
            // "template<class T> concept Name = constraint;" names the constraint.
            CppSymbol concept = new CppSymbol(CppSymbol.Kind.CONCEPT, t.get(i + 1).text);
            concept.offset = t.get(i + 1).start;
            if (templateParams != null) concept.templateParams = templateParams;
            register(concept, ctx);
            return skipDeclaration(i, end);
        }
        if (k.is("using")) return using(i, end, ctx, templateParams);
        if (k.is("static_assert") || k.is("_Static_assert") || k.is("asm") || k.is("__asm__")) {
            return skipDeclaration(i, end);
        }
        if (ctx.cls != null && (k.is("public") || k.is("private") || k.is("protected"))) {
            ctx.access = k.is("public") ? CppSymbol.Access.PUBLIC
                    : k.is("private") ? CppSymbol.Access.PRIVATE : CppSymbol.Access.PROTECTED;
            return is(i + 1, ":") ? i + 2 : i + 1;
        }

        // A class or enum may be defined behind storage specifiers:
        // "typedef struct { } T;", "static const struct { } table[] = ...".
        int j = i;
        boolean typedef = false;
        boolean isStatic = false;
        while (j < end) {
            Token s = t.get(j);
            if (s.is("typedef")) typedef = true;
            else if (s.is("static")) isStatic = true;
            else if (!s.is("extern") && !s.is("const") && !s.is("volatile") && !s.is("constexpr")
                    && !s.is("inline") && !s.is("__extension__")) {
                break;
            }
            j++;
        }
        if (is(j, "enum")) {
            int r = enumeration(j, end, ctx, typedef, isStatic);
            if (r >= 0) return r;
        } else if (is(j, "class") || is(j, "struct") || is(j, "union")) {
            int r = classDefinition(j, end, ctx, templateParams, typedef, isStatic, specialization);
            if (r >= 0) return r;
        }
        return general(i, end, ctx, templateParams);
    }

    private List<String> templateParamNames(int from, int close) {
        List<String> names = new ArrayList<>();
        int depth = 0;
        String last = null;
        boolean afterEquals = false;
        for (int j = from; j < close; j++) {
            Token k = t.get(j);
            if (k.is("<")) depth++;
            else if (k.is(">")) depth--;
            else if (k.is("(") && match[j] > j) j = match[j];
            else if (depth == 0 && k.is(",")) {
                if (last != null) names.add(last);
                last = null;
                afterEquals = false;
            } else if (depth == 0 && k.is("=")) afterEquals = true;
            else if (depth == 0 && !afterEquals && k.isName()) last = k.text;
        }
        if (last != null) names.add(last);
        return names;
    }

    private int namespace(int i, int end, Ctx ctx) {
        int j = i + 1;
        List<String> segments = new ArrayList<>();
        List<Integer> offsets = new ArrayList<>();
        while (isName(j)) {
            segments.add(t.get(j).text);
            offsets.add(t.get(j).start);
            j++;
            if (is(j, "::")) {
                j++;
                if (is(j, "inline")) j++;
            } else {
                break;
            }
        }
        j = skipAttributes(j);
        if (!is(j, "{")) return skipDeclaration(i, end);
        String scope = ctx.scope;
        for (int s = 0; s < segments.size(); s++) {
            String qualified = join(scope, segments.get(s));
            boolean known = false;
            for (CppSymbol sym : unit.find(qualified)) {
                if (sym.kind == CppSymbol.Kind.NAMESPACE) known = true;
            }
            if (!known) {
                CppSymbol ns = new CppSymbol(CppSymbol.Kind.NAMESPACE, segments.get(s));
                ns.scope = scope;
                ns.offset = offsets.get(s);
                unit.add(ns);
            }
            scope = qualified;
        }
        int[] b = body(j, end);
        unit.regions.add(new CppUnit.Region(CppUnit.Region.Kind.NAMESPACE, null, scope,
                t.get(j).start, b[2], j));
        scope(j + 1, b[0], new Ctx(scope, null, CppSymbol.Access.PUBLIC));
        return b[1];
    }

    private int using(int i, int end, Ctx ctx, @Nullable List<String> templateParams) {
        if (is(i + 1, "namespace")) {
            String name = qualifiedText(i + 2, end);
            if (!name.isEmpty()) {
                // Written inside a namespace, the name may be relative to it.
                String relative = join(ctx.scope, name);
                boolean nested = !ctx.scope.isEmpty() && !unit.find(relative).isEmpty();
                unit.usingNamespaces.add(new CppUnit.Using(nested ? relative : name, t.get(i).start));
            }
            return skipDeclaration(i, end);
        }
        if (isName(i + 1) && is(i + 2, "=")) {
            int j = parseBaseType(i + 3, end);
            if (type != null) {
                CppType target = type;
                ptrOps(j, end);
                CppSymbol alias = new CppSymbol(CppSymbol.Kind.TYPEDEF, t.get(i + 1).text);
                alias.type = applied(target);
                alias.offset = t.get(i + 1).start;
                if (templateParams != null) alias.templateParams = templateParams;
                register(alias, ctx);
            }
            return skipDeclaration(i, end);
        }
        if (ctx.cls == null) {
            String name = qualifiedText(is(i + 1, "typename") ? i + 2 : i + 1, end);
            if (name.contains("::")) unit.usingDeclarations.add(new CppUnit.Using(name, t.get(i).start));
        }
        return skipDeclaration(i, end);
    }

    /** A run of {@code a::b::c} as text; a leading {@code ::} is dropped. */
    private String qualifiedText(int j, int end) {
        StringBuilder sb = new StringBuilder();
        if (is(j, "::")) j++;
        while (j < end && isName(j)) {
            if (sb.length() > 0) sb.append("::");
            sb.append(t.get(j).text);
            j++;
            if (!is(j, "::")) break;
            j++;
        }
        return sb.toString();
    }

    private void register(CppSymbol symbol, Ctx ctx) {
        symbol.scope = ctx.scope;
        symbol.access = ctx.access;
        if (deprecatedPending) symbol.deprecated = true;
        if (ctx.cls != null) {
            ctx.cls.addMember(symbol);
            if (symbol.isType()) unit.index(symbol);
        } else {
            unit.add(symbol);
        }
    }

    // ── Classes and enums ───────────────────────────────────────────────────

    /**
     * A class, struct or union with a body.
     *
     * @return the index after the definition, or -1 when {@code i} starts
     *         something else: a variable of an elaborated type, a function
     *         returning one
     */
    private int classDefinition(int i, int end, Ctx ctx, @Nullable List<String> templateParams,
                                boolean typedef, boolean isStatic, boolean specialization) {
        String key = t.get(i).text;
        int j = skipAttributes(i + 1);
        // "class EXPORT Foo": an export macro stands before the name.
        if (isName(j) && isName(j + 1) && !is(j + 1, "final")
                && (is(j + 2, "{") || is(j + 2, ":") || is(j + 2, "final"))) {
            j++;
        }
        String name = "";
        int nameAt = -1;
        if (isName(j)) {
            name = t.get(j).text;
            nameAt = j;
            j++;
            while (true) {
                if (is(j, "<")) {
                    int close = closeAngle(j, end);
                    if (close < 0) break;
                    j = close + 1;
                    specialization = true;
                } else if (is(j, "::") && isName(j + 1)) {
                    name = t.get(j + 1).text;
                    nameAt = j + 1;
                    j += 2;
                } else {
                    break;
                }
            }
        }
        if (is(j, "final")) j++;
        if (!is(j, "{") && !is(j, ":")) {
            if (is(j, ";") && !typedef) return j + 1;          // a forward declaration
            return -1;
        }
        List<CppType> bases = new ArrayList<>();
        if (is(j, ":")) {
            j++;
            while (j < end && !is(j, "{") && !is(j, ";") && !isDirective(j)) {
                if (is(j, "public") || is(j, "private") || is(j, "protected") || is(j, "virtual")
                        || is(j, ",") || is(j, "...")) {
                    j++;
                    continue;
                }
                int k = parseBaseType(j, end);
                if (type == null || k <= j) {
                    j++;
                    continue;
                }
                bases.add(type);
                j = k;
            }
            if (!is(j, "{")) return -1;
        }
        int open = j;
        int[] b = body(open, end);
        boolean anonymous = name.isEmpty();
        String symbolName = name;
        if (anonymous) {
            int d = skipAttributes(b[1]);
            symbolName = typedef && isName(d) ? t.get(d).text
                    : "(anonymous " + key + " at " + t.get(i).start + ")";
        }
        CppSymbol cls = new CppSymbol(CppSymbol.Kind.CLASS, symbolName);
        cls.classKey = key;
        cls.anonymous = anonymous;
        cls.specialization = specialization;
        if (templateParams != null) cls.templateParams = templateParams;
        cls.bases = bases;
        cls.offset = nameAt >= 0 ? t.get(nameAt).start : t.get(i).start;
        cls.bodyStart = t.get(open).start;
        cls.bodyEnd = b[2];
        cls.scope = ctx.scope;
        cls.access = ctx.access;
        if (deprecatedPending) cls.deprecated = true;
        if (!specialization) {
            if (ctx.cls != null) {
                ctx.cls.addMember(cls);
                unit.index(cls);
            } else {
                unit.add(cls);
            }
        }
        String qualified = cls.qualifiedName();
        unit.regions.add(new CppUnit.Region(CppUnit.Region.Kind.CLASS, cls, qualified,
                t.get(open).start, b[2], open));
        scope(open + 1, b[0], new Ctx(qualified, cls,
                key.equals("class") ? CppSymbol.Access.PRIVATE : CppSymbol.Access.PUBLIC));
        deprecatedPending = false;

        int after = skipAttributes(b[1]);
        if (is(after, ";")) {
            // "union { int i; float f; };" inside a class: its members are the class's own.
            if (anonymous && ctx.cls != null && !typedef) {
                for (CppSymbol m : cls.members) {
                    m.access = ctx.access;
                    m.scope = ctx.scope;
                    ctx.cls.addMember(m);
                }
            }
            return after + 1;
        }
        if (!isName(after) && !is(after, "*") && !is(after, "&") && !is(after, "(")) return after;
        return declarators(after, end, ctx, new CppType(symbolName), typedef, isStatic, false, null);
    }

    private int enumeration(int i, int end, Ctx ctx, boolean typedef, boolean isStatic) {
        int j = i + 1;
        boolean scoped = false;
        if (is(j, "class") || is(j, "struct")) {
            scoped = true;
            j++;
        }
        j = skipAttributes(j);
        String name = "";
        int nameAt = -1;
        if (isName(j)) {
            name = t.get(j).text;
            nameAt = j;
            j++;
        }
        if (is(j, ":")) {
            int k = parseBaseType(j + 1, end);
            if (type == null) return -1;
            j = k;
        }
        if (!is(j, "{")) {
            if (is(j, ";") && !typedef) return j + 1;
            return -1;
        }
        int open = j;
        int[] b = body(open, end);
        boolean anonymous = name.isEmpty();
        String symbolName = name;
        if (anonymous) {
            int d = skipAttributes(b[1]);
            symbolName = typedef && isName(d) ? t.get(d).text
                    : "(anonymous enum at " + t.get(i).start + ")";
        }
        CppSymbol en = new CppSymbol(CppSymbol.Kind.ENUM, symbolName);
        en.classKey = "enum";
        en.scopedEnum = scoped;
        en.anonymous = anonymous;
        en.offset = nameAt >= 0 ? t.get(nameAt).start : t.get(i).start;
        en.bodyStart = t.get(open).start;
        en.bodyEnd = b[2];
        register(en, ctx);
        String qualified = en.qualifiedName();
        unit.regions.add(new CppUnit.Region(CppUnit.Region.Kind.ENUM, en, ctx.scope,
                t.get(open).start, b[2], open));

        CppType enumType = new CppType(anonymous && !typedef ? "int" : qualified);
        int p = open + 1;
        while (p < b[0]) {
            if (isDirective(p)) {
                directive(p);
                p++;
                continue;
            }
            if (isName(p)) {
                CppSymbol e = new CppSymbol(CppSymbol.Kind.ENUMERATOR, t.get(p).text);
                e.type = enumType;
                e.scope = qualified;
                e.offset = t.get(p).start;
                e.isStatic = true;
                en.addMember(e);
                if (!scoped) {
                    // An unscoped enumerator is also a name of the scope the enum is in.
                    CppSymbol outer = new CppSymbol(CppSymbol.Kind.ENUMERATOR, e.name);
                    outer.type = enumType;
                    outer.offset = e.offset;
                    outer.isStatic = true;
                    register(outer, ctx);
                }
                p++;
                while (p < b[0] && !is(p, ",")) {
                    p = isOpenBracket(p) && match[p] > p ? match[p] + 1 : p + 1;
                }
            }
            p++;
        }
        deprecatedPending = false;
        int after = skipAttributes(b[1]);
        if (is(after, ";")) return after + 1;
        if (!isName(after) && !is(after, "*")) return after;
        return declarators(after, end, ctx, new CppType(symbolName), typedef, isStatic, false, null);
    }

    // ── Functions and variables ─────────────────────────────────────────────

    private int general(int i, int end, Ctx ctx, @Nullable List<String> templateParams) {
        int j = parseBaseType(i, end);
        boolean isStatic = sawStatic;
        boolean typedef = sawTypedef;
        boolean friend = sawFriend;
        CppType base = type;
        if (base == null) {
            // Nothing but specifiers: a destructor or a conversion operator may
            // follow, and anything else is not a declaration.
            if (!is(j, "~") && !is(j, "operator")) return j > i ? j : skipDeclaration(i, end);
            return declarators(j, end, ctx, null, false, isStatic, friend, templateParams);
        }
        if (is(j, "::") && (is(j + 1, "~") || is(j + 1, "operator"))) {
            // "Foo::~Foo()", "Foo::operator bool()": what was read as a type is the class.
            int at = declaratorName(j + 1, end);
            if (at < 0 || !is(at, "(")) return skipDeclaration(i, end);
            return function(declNameAt, declName, base.name, at, null, isStatic, friend, ctx,
                    templateParams, end);
        }
        if (is(j, "(") && !is(j + 1, "*") && !is(j + 1, "^") && !is(j + 1, "&")) {
            if (BUILTIN.contains(firstWord(base.name)) || base.outer != null || !base.args.isEmpty()) {
                return skipDeclaration(i, end);
            }
            int close = match[j];
            String name = base.baseName();
            String qualifier = base.name.length() > name.length()
                    ? base.name.substring(0, base.name.length() - name.length() - 2) : "";
            boolean constructor = qualifier.isEmpty()
                    ? ctx.cls != null && name.equals(ctx.cls.name)
                    : lastSegment(qualifier).equals(name);
            if (close < 0) {
                // The parameter list is still being typed.
                return constructor ? skipDeclaration(i, end) : j + 1;
            }
            if (!constructor && !is(close + 1, "{")) {
                // A macro used as a statement, or as a prefix of the declaration after it.
                return is(close + 1, ";") ? close + 2 : close + 1;
            }
            return function(j - 1, name, qualifier, j, null, isStatic, friend, ctx, templateParams, end);
        }
        int before = j;
        int after = declarators(j, end, ctx, base, typedef, isStatic, friend, templateParams);
        // A lone word that is no declaration: a macro such as __BEGIN_DECLS.
        // Only the word is given up, so that what follows it is still read.
        if (after < 0) return before > i ? before : i + 1;
        return after;
    }

    private static String firstWord(String name) {
        int space = name.indexOf(' ');
        return space < 0 ? name : name.substring(0, space);
    }

    private static String lastSegment(String qualified) {
        int at = qualified.lastIndexOf("::");
        return at < 0 ? qualified : qualified.substring(at + 2);
    }

    /** The base type with the pointer operators that {@link #ptrOps} last read. */
    private CppType applied(CppType base) {
        if (ptrs == 0 && !ref) return base;
        CppType out = base.copy();
        out.pointers += ptrs;
        out.reference = ref;
        return out;
    }

    /**
     * The declarators after a type: one or several names, each with its own
     * pointers, array bounds and initializer — or the one name and parameter
     * list of a function.
     *
     * @return the index after the declaration, or -1 when the first declarator
     *         is not one at all
     */
    private int declarators(int j, int end, Ctx ctx, @Nullable CppType base, boolean typedef,
                            boolean isStatic, boolean friend, @Nullable List<String> templateParams) {
        boolean first = true;
        while (true) {
            j = ptrOps(j, end);
            int p = ptrs;
            boolean r = ref;
            String name;
            int nameAt;
            CppType declared;
            if (is(j, "(") && (is(j + 1, "*") || is(j + 1, "^") || is(j + 1, "&")) && base != null) {
                // A pointer to function, or to an array: the name is inside the parentheses.
                int close = match[j];
                if (close < 0) return first ? -1 : skipDeclaration(j, end);
                nameAt = -1;
                for (int q = j + 1; q < close; q++) {
                    if (is(q, "(") || is(q, "[")) break;
                    if (isName(q) && !isNoise(t.get(q).text)) nameAt = q;
                }
                if (nameAt < 0) return skipDeclaration(j, end);
                name = t.get(nameAt).text;
                j = close + 1;
                if (is(j, "(")) j = afterMatch(j);
                while (is(j, "[")) j = afterMatch(j);
                CppType plain = base.copy();
                plain.pointers += p;
                declared = new CppType(plain.display() + " (*)()");
            } else {
                int at = declaratorName(j, end);
                if (at < 0) return first ? -1 : skipDeclaration(j, end);
                name = declName;
                nameAt = declNameAt;
                String qualifier = declQualifier;
                j = at;
                if (is(j, "(") && (base == null || name.startsWith("operator") || ctx.cls != null
                        || !qualifier.isEmpty() || looksLikeParameters(j))) {
                    if (match[j] < 0) return j + 1;
                    CppType returns = base == null ? null : apply(base, p, r);
                    return function(nameAt, name, qualifier, j, returns, isStatic, friend, ctx,
                            templateParams, end);
                }
                if (base == null) return skipDeclaration(j, end);
                if (is(j, "(")) j = afterMatch(j);          // "Foo x(1, 2);"
                while (is(j, "[")) {
                    p++;
                    j = afterMatch(j);
                }
                declared = apply(base, p, r);
            }

            if (!friend) declare(name, nameAt, declared, typedef, isStatic, ctx, templateParams);
            first = false;

            // What may follow a declarator before its comma or semicolon.
            while (j < end) {
                if (isName(j) || PAREN_SPECIFIERS.contains(tok(j).text)) {
                    j++;                                     // __INTRODUCED_IN(23), __attribute__((...))
                    if (is(j, "(")) j = afterMatch(j);
                } else {
                    break;
                }
            }
            if (is(j, ":") && ctx.cls != null) j = skipInitializer(j + 1, end);   // a bit-field
            if (is(j, "=")) j = skipInitializer(j + 1, end);
            else if (is(j, "{")) j = afterMatch(j);
            if (is(j, ",")) {
                j++;
                continue;
            }
            return is(j, ";") ? j + 1 : j;
        }
    }

    private static CppType apply(CppType base, int pointers, boolean reference) {
        if (pointers == 0 && !reference) return base;
        CppType out = base.copy();
        out.pointers += pointers;
        out.reference = reference;
        return out;
    }

    /**
     * Whether the parentheses after a name at file scope hold parameters
     * rather than constructor arguments: {@code Foo make(int n);} against
     * {@code Foo origin(0, 0);}. A literal settles it; nothing else does, and
     * then the language itself reads it as a function.
     */
    private boolean looksLikeParameters(int open) {
        int close = match[open];
        if (close < 0) return true;
        boolean afterEquals = false;
        for (int j = open + 1; j < close; j++) {
            Token k = t.get(j);
            if (k.is(",")) afterEquals = false;
            else if (k.is("=")) afterEquals = true;
            else if (isOpenBracket(j) && match[j] > j) j = match[j];
            else if (!afterEquals && (k.kind == CppLexer.NUMBER || k.kind == CppLexer.STRING
                    || k.kind == CppLexer.CHAR)) {
                return false;
            }
        }
        return true;
    }

    private void declare(String name, int nameAt, CppType declared, boolean typedef, boolean isStatic,
                         Ctx ctx, @Nullable List<String> templateParams) {
        if (typedef) {
            CppSymbol alias = new CppSymbol(CppSymbol.Kind.TYPEDEF, name);
            alias.type = declared;
            alias.offset = nameAt >= 0 ? t.get(nameAt).start : -1;
            if (templateParams != null) alias.templateParams = templateParams;
            register(alias, ctx);
            return;
        }
        if (ctx.cls == null) {
            for (CppSymbol known : unit.find(join(ctx.scope, name))) {
                if (known.kind == CppSymbol.Kind.VARIABLE) return;      // "extern int x;" seen before
            }
        }
        CppSymbol variable = new CppSymbol(CppSymbol.Kind.VARIABLE, name);
        variable.type = declared;
        variable.offset = nameAt >= 0 ? t.get(nameAt).start : -1;
        variable.isStatic = isStatic && ctx.cls != null;
        variable.fileLocal = isStatic && ctx.cls == null;
        register(variable, ctx);
    }

    /** A function from its parameter list on: the parameters, what trails them, the body. */
    private int function(int nameAt, String name, String qualifier, int open, @Nullable CppType returns,
                         boolean isStatic, boolean friend, Ctx ctx,
                         @Nullable List<String> templateParams, int end) {
        int close = match[open];
        CppSymbol fn = new CppSymbol(CppSymbol.Kind.FUNCTION, name);
        parseParams(open, close, fn);
        int j = close + 1;
        while (j < end) {
            Token k = t.get(j);
            if (k.is("const") || k.is("volatile") || k.is("override") || k.is("final") || k.is("&")
                    || k.is("&&") || k.is("mutable") || k.is("try")) {
                j++;
            } else if (k.is("noexcept") || k.is("throw") || k.is("requires")
                    || (k.kind == CppLexer.IDENT && PAREN_SPECIFIERS.contains(k.text))) {
                int from = j;
                j++;
                if (is(j, "(")) j = afterMatch(j);
                noteDeprecated(from, j);
            } else if (k.is("->")) {
                int at = parseBaseType(j + 1, end);
                if (type != null) {
                    CppType trailing = type;
                    j = ptrOps(at, end);
                    returns = applied(trailing);
                } else {
                    j++;
                }
            } else if (k.is("[") && is(j + 1, "[")) {
                j = skipAttributes(j);
            } else if (k.is("=") && (is(j + 1, "0") || is(j + 1, "default") || is(j + 1, "delete"))) {
                j += 2;
            } else if (k.isName()) {
                j++;                                         // __INTRODUCED_IN(21), __THROW
                if (is(j, "(")) j = afterMatch(j);
            } else {
                break;
            }
        }
        if (is(j, ":")) {
            // Constructor initializers. A brace after a member's name is its
            // initializer; the first brace that is not, opens the body.
            j++;
            while (j < end && !is(j, ";") && !isDirective(j)) {
                if (is(j, "{")) {
                    if (!isName(j - 1) && !is(j - 1, ">")) break;
                    j = afterMatch(j);
                } else if (is(j, "(")) {
                    j = afterMatch(j);
                } else {
                    j++;
                }
            }
        }

        fn.type = returns;
        fn.offset = nameAt >= 0 && nameAt < n ? t.get(nameAt).start : -1;
        fn.access = ctx.access;
        fn.isStatic = isStatic && ctx.cls != null;
        fn.fileLocal = isStatic && ctx.cls == null;
        fn.isDestructor = name.startsWith("~");
        fn.isConstructor = returns == null && !fn.isDestructor && !name.startsWith("operator")
                && (ctx.cls != null || !qualifier.isEmpty());
        if (templateParams != null) fn.templateParams = templateParams;
        if (deprecatedPending) fn.deprecated = true;
        fn.outOfLine = !qualifier.isEmpty();
        fn.scope = join(ctx.scope, qualifier);

        int after;
        if (is(j, "{")) {
            int[] b = body(j, end);
            fn.bodyStart = t.get(j).start;
            fn.bodyEnd = b[2];
            unit.regions.add(new CppUnit.Region(CppUnit.Region.Kind.FUNCTION, fn, fn.scope,
                    fn.bodyStart, fn.bodyEnd, j));
            after = b[1];
        } else if (is(j, ";")) {
            after = j + 1;
        } else {
            after = j;
        }
        if (friend || fn.outOfLine) return after;
        if (ctx.cls != null) {
            if (!mergeInto(ctx.cls.members, fn)) ctx.cls.addMember(fn);
        } else if (!mergeInto(unit.find(fn.qualifiedName()), fn)) {
            unit.add(fn);
        }
        return after;
    }

    /**
     * Folds a function into an earlier declaration of the same one. A
     * prototype and its definition are one function, and the definition is the
     * one that has the parameter names.
     */
    private static boolean mergeInto(List<CppSymbol> known, CppSymbol fn) {
        for (CppSymbol other : known) {
            if (other.kind != CppSymbol.Kind.FUNCTION || !other.name.equals(fn.name)) continue;
            if (other.params.size() != fn.params.size() || other.variadic != fn.variadic) continue;
            boolean same = true;
            for (int i = 0; i < fn.params.size() && same; i++) {
                CppType a = other.params.get(i).type;
                CppType b = fn.params.get(i).type;
                same = a == null || b == null || a.display().equals(b.display());
            }
            if (!same) continue;
            boolean named = false;
            for (CppSymbol.Param p : fn.params) named |= !p.name.isEmpty();
            if (fn.bodyStart >= 0 || named) {
                other.params = fn.params;
                if (fn.bodyStart >= 0) {
                    other.bodyStart = fn.bodyStart;
                    other.bodyEnd = fn.bodyEnd;
                    other.offset = fn.offset;
                }
            }
            return true;
        }
        return false;
    }

    private void parseParams(int open, int close, CppSymbol fn) {
        List<CppSymbol.Param> params = new ArrayList<>();
        int j = open + 1;
        if (is(j, "void") && j + 1 == close) {
            fn.params = params;
            return;
        }
        while (j < close) {
            if (is(j, "...")) {
                fn.variadic = true;
                j++;
                if (is(j, ",")) j++;
                continue;
            }
            int start = j;
            int k = parseBaseType(j, close);
            CppType declared = type;
            String name = "";
            int nameAt = -1;
            int stop = j;
            if (declared != null) {
                k = ptrOps(k, close);
                int p = ptrs;
                boolean r = ref;
                if (is(k, "...")) k++;
                if (is(k, "(") && match[k] > k && match[k] < close
                        && (is(k + 1, "*") || is(k + 1, "&") || is(k + 1, "^"))) {
                    for (int q = k + 1; q < match[k]; q++) {
                        if (is(q, "(") || is(q, "[")) break;
                        if (isName(q) && !isNoise(t.get(q).text)) nameAt = q;
                    }
                    if (nameAt >= 0) name = t.get(nameAt).text;
                    k = match[k] + 1;
                    if (is(k, "(") && match[k] > k && match[k] < close) k = match[k] + 1;
                    declared = new CppType(declared.display() + " (*)()");
                } else {
                    if (isName(k)) {
                        name = t.get(k).text;
                        nameAt = k;
                        k++;
                    }
                    while (is(k, "[") && match[k] > k && match[k] < close) {
                        p++;
                        k = match[k] + 1;
                    }
                    declared = apply(declared, p, r);
                }
                stop = Math.min(k, close);
            }
            int textEnd = -1;
            while (stop < close && !is(stop, ",")) {
                if (is(stop, "=") && textEnd < 0) textEnd = stop;
                stop = isOpenBracket(stop) && match[stop] > stop && match[stop] < close
                        ? match[stop] + 1 : stop + 1;
            }
            if (textEnd < 0) textEnd = stop;
            String text = text(start, textEnd, nameAt);
            if (!text.isEmpty()) {
                params.add(new CppSymbol.Param(declared, displayName(name), text,
                        nameAt < 0 ? -1 : t.get(nameAt).start));
            }
            j = stop + 1;
        }
        fn.params = params;
    }

    /** System headers name their parameters {@code __fmt}; a reader wants {@code fmt}. */
    private static String displayName(String name) {
        int i = 0;
        while (i < name.length() - 1 && name.charAt(i) == '_') i++;
        return i >= 2 ? name.substring(i) : name;
    }

    /** The tokens of a range as one line of readable text. */
    String text(int from, int to, int nameAt) {
        StringBuilder sb = new StringBuilder();
        Token prev = null;
        Token beforePrev = null;
        for (int i = from; i < to && i < n; i++) {
            Token k = t.get(i);
            if (k.kind == CppLexer.DIRECTIVE) continue;
            if ((k.kind == CppLexer.IDENT && isNoise(k.text)) || k.is("register")) continue;
            String s = i == nameAt ? displayName(k.text) : k.text;
            if (prev != null && needsSpace(beforePrev, prev, k, i)) sb.append(' ');
            sb.append(s);
            beforePrev = prev;
            prev = k;
        }
        return sb.toString();
    }

    /**
     * Template arguments starting at the {@code <} at {@code j}.
     *
     * @return the index after the closing {@code >}, with the arguments in
     *         {@link #templateArguments()}, or -1 when they are not arguments
     */
    int parseTemplateArgs(int j, int end) {
        return is(j, "<") ? templateArgs(j, Math.min(end, n)) : -1;
    }

    @NonNull
    List<CppType> templateArguments() {
        return lastArgs;
    }

    private boolean needsSpace(@Nullable Token beforePrev, Token prev, Token cur, int index) {
        boolean prevWord = prev.kind == CppLexer.IDENT || prev.kind == CppLexer.NUMBER;
        boolean curWord = cur.kind == CppLexer.IDENT || cur.kind == CppLexer.NUMBER;
        if (prev.is(",")) return true;
        if (prevWord && curWord) return true;
        if (curWord) {
            if (prev.is("*") || prev.is("&")) {
                return beforePrev == null || !beforePrev.is("(");          // "int (*cmp)(...)"
            }
            return prev.is("&&") || prev.is(">") || prev.is("...");
        }
        if (cur.is("(")) return prevWord && is(index + 1, "*");
        return false;
    }

    // ── Types and names ─────────────────────────────────────────────────────

    /**
     * Reads declaration specifiers and the type they name.
     *
     * <p>Leaves the type in {@link #type}, or null there when the tokens name
     * none; pointer operators are not part of it, they belong to each
     * declarator and are read by {@link #ptrOps}.</p>
     *
     * @return the index after what was read
     */
    int parseBaseType(int j, int end) {
        boolean isConst = false;
        boolean flagStatic = false;
        boolean flagExtern = false;
        boolean flagFriend = false;
        boolean flagTypedef = false;
        boolean elaborated = false;
        StringBuilder builtin = null;
        CppType named = null;
        int namedAt = -1;
        while (j < end && j < n) {
            Token k = t.get(j);
            if (k.kind == CppLexer.PUNCT) {
                if (k.is("::") && named == null && builtin == null && isName(j + 1)) {
                    namedAt = j + 1;
                    j = qualifiedType(j + 1, end);
                    named = lastNamed;
                    continue;
                }
                if (k.is("[") && is(j + 1, "[")) {
                    j = skipAttributes(j);
                    continue;
                }
                break;
            }
            if (k.kind != CppLexer.IDENT) break;
            String s = k.text;
            if (s.equals("const") || s.equals("__const")) {
                isConst = true;
                j++;
            } else if (SPECIFIERS.contains(s)) {
                // "__BEGIN_DECLS typedef ...": a word before a storage specifier was a macro.
                if (named != null && !elaborated && namedAt == j - 1 && simple(named)
                        && !s.contains("volatile") && !s.contains("restrict")) {
                    named = null;
                }
                if (s.equals("static")) flagStatic = true;
                else if (s.equals("extern")) flagExtern = true;
                else if (s.equals("friend")) flagFriend = true;
                else if (s.equals("typedef")) flagTypedef = true;
                j++;
            } else if (s.equals("struct") || s.equals("class") || s.equals("union") || s.equals("enum")) {
                if (named != null || builtin != null) break;
                j++;
                if (s.equals("enum") && (is(j, "class") || is(j, "struct"))) j++;
                elaborated = true;
            } else if (PAREN_SPECIFIERS.contains(s)) {
                j = skipAttributes(j);
            } else if (s.equals("decltype") || s.equals("typeof") || s.equals("__typeof__")) {
                if (named != null || builtin != null) break;
                j++;
                if (is(j, "(")) j = afterMatch(j);
                named = new CppType("decltype");
                namedAt = -1;
            } else if (BUILTIN.contains(s)) {
                if (named != null) {
                    // "EXPORT int f();": the word before a built-in type was a macro.
                    if (elaborated || namedAt != j - 1 || !simple(named)) break;
                    named = null;
                }
                if (builtin == null) builtin = new StringBuilder();
                else builtin.append(' ');
                builtin.append(s);
                j++;
            } else if (CppLexer.KEYWORDS.contains(s)) {
                break;
            } else if (isNoise(s)) {
                j++;
                if (is(j, "(")) j = afterMatch(j);
            } else {
                if (builtin != null) break;
                if (named != null) {
                    // Three names in a row, or two and a star: the first was a
                    // macro, not a type. "EXPORT Foo make();", "__wur FILE* open();"
                    if (elaborated || namedAt != j - 1 || !simple(named)
                            || !(isName(j + 1) || is(j + 1, "*") || is(j + 1, "&"))) {
                        break;
                    }
                }
                namedAt = j;
                j = qualifiedType(j, end);
                named = lastNamed;
            }
        }
        CppType result = builtin != null ? new CppType(builtin.toString()) : named;
        if (result != null && isConst) {
            result = result.copy();
            result.isConst = true;
        }
        type = result;
        sawStatic = flagStatic;
        sawExtern = flagExtern;
        sawFriend = flagFriend;
        sawTypedef = flagTypedef;
        return j;
    }

    private static boolean simple(CppType named) {
        return named.outer == null && named.args.isEmpty() && named.name.indexOf(':') < 0;
    }

    private CppType lastNamed;

    /** {@code a::b<X>::c} starting at a name; leaves the type in {@link #lastNamed}. */
    private int qualifiedType(int j, int end) {
        CppType cur = null;
        while (true) {
            String segment = t.get(j).text;
            j++;
            List<CppType> args = Collections.emptyList();
            if (is(j, "<") && j < end) {
                int k = templateArgs(j, end);
                if (k > 0) {
                    args = lastArgs;
                    j = k;
                }
            }
            if (cur == null) {
                cur = new CppType(segment);
                cur.args = args;
            } else if (cur.args.isEmpty() && cur.outer == null) {
                cur = new CppType(cur.name + "::" + segment);
                cur.args = args;
            } else {
                CppType inner = new CppType(segment);
                inner.args = args;
                inner.outer = cur;
                cur = inner;
            }
            if (is(j, "::") && is(j + 1, "template") && isName(j + 2)) {
                j += 2;
                continue;
            }
            if (is(j, "::") && isName(j + 1) && j + 1 < end) {
                j++;
                continue;
            }
            break;
        }
        lastNamed = cur;
        return j;
    }

    /**
     * Template arguments from their {@code <} on. An argument is a type where
     * it reads as one, and otherwise kept as text: {@code array<int, 3>}.
     *
     * @return the index after the closing {@code >}, or -1 when the
     *         {@code <} turns out to be a comparison
     */
    private int templateArgs(int j, int end) {
        List<CppType> args = new ArrayList<>();
        j++;
        if (is(j, ">")) {
            lastArgs = args;
            return j + 1;
        }
        while (j < end) {
            int argStart = j;
            CppType arg = null;
            int k = parseBaseType(j, end);
            if (type != null && k > j) {
                CppType read = type;
                k = ptrOps(k, end);
                read = applied(read);
                if (is(k, "(") && match[k] > k) k = match[k] + 1;      // a function type, R(Args)
                if (is(k, "...")) k++;
                if (is(k, ",") || is(k, ">")) {
                    arg = read;
                    j = k;
                }
            }
            if (arg == null) {
                StringBuilder text = new StringBuilder();
                j = argStart;
                while (j < end && !is(j, ",") && !is(j, ">")) {
                    Token k2 = t.get(j);
                    if (k2.is(";") || k2.is("{") || k2.is("}") || k2.is("<") || k2.is(")")
                            || k2.kind == CppLexer.DIRECTIVE || k2.kind == CppLexer.STRING) {
                        return -1;
                    }
                    if (k2.is("(") || k2.is("[")) {
                        int m = match[j];
                        if (m < 0) return -1;
                        text.append(k2.text).append(k2.is("(") ? ")" : "]");
                        j = m + 1;
                        continue;
                    }
                    text.append(k2.text);
                    j++;
                }
                if (j >= end || j == argStart) return -1;
                arg = new CppType(text.toString());
            }
            args.add(arg);
            if (is(j, ",")) {
                j++;
                continue;
            }
            if (is(j, ">")) {
                lastArgs = args;
                return j + 1;
            }
            return -1;
        }
        return -1;
    }

    /** Reads {@code *}, {@code &} and their qualifiers into {@link #ptrs} and {@link #ref}. */
    int ptrOps(int j, int end) {
        int p = 0;
        boolean r = false;
        while (j < end && j < n) {
            Token k = t.get(j);
            if (k.is("*")) p++;
            else if (k.is("&") || k.is("&&")) r = true;
            else if (!k.is("const") && !k.is("volatile") && !(k.kind == CppLexer.IDENT && isNoise(k.text))) break;
            j++;
        }
        ptrs = p;
        ref = r;
        return j;
    }

    /**
     * The name a declarator declares, which may be qualified, a destructor or
     * an operator. Leaves it in {@link #declName} and {@link #declQualifier}.
     *
     * @return the index after the name, or -1 when there is none
     */
    private int declaratorName(int j, int end) {
        StringBuilder qualifier = new StringBuilder();
        if (is(j, "::")) j++;
        while (j < end) {
            Token k = t.get(j);
            if (k.is("~") && isName(j + 1)) {
                declName = "~" + t.get(j + 1).text;
                declNameAt = j + 1;
                declQualifier = qualifier.toString();
                return j + 2;
            }
            if (k.is("operator")) {
                declNameAt = j;
                declQualifier = qualifier.toString();
                j++;
                StringBuilder name = new StringBuilder("operator");
                if (is(j, "(") && is(j + 1, ")")) {
                    name.append("()");
                    j += 2;
                } else if (is(j, "[") && is(j + 1, "]")) {
                    name.append("[]");
                    j += 2;
                } else if (tok(j).kind == CppLexer.PUNCT && !is(j, "(")) {
                    while (j < end && tok(j).kind == CppLexer.PUNCT && !is(j, "(")) {
                        name.append(t.get(j).text);
                        j++;
                    }
                } else if (is(j, "new") || is(j, "delete")) {
                    name.append(' ').append(t.get(j).text);
                    j++;
                    if (is(j, "[") && is(j + 1, "]")) j += 2;
                } else {
                    int at = parseBaseType(j, end);
                    if (type == null) return -1;
                    CppType target = type;
                    j = ptrOps(at, end);
                    name.append(' ').append(applied(target).display());
                }
                declName = name.toString();
                return j;
            }
            if (!k.isName()) return -1;
            String segment = k.text;
            int at = j;
            j++;
            if (is(j, "<")) {
                // "Foo<T>::bar" or the specialization "swap<Foo>(": step over the arguments.
                int close = closeAngle(j, end);
                if (close > 0 && (is(close + 1, "::") || is(close + 1, "("))) j = close + 1;
            }
            if (is(j, "::") && (isName(j + 1) || is(j + 1, "~") || is(j + 1, "operator"))) {
                if (qualifier.length() > 0) qualifier.append("::");
                qualifier.append(segment);
                j++;
                continue;
            }
            declName = segment;
            declNameAt = at;
            declQualifier = qualifier.toString();
            return j;
        }
        return -1;
    }
}
