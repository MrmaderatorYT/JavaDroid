package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.CppLexer.Token;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Completion for C and C++: source and caret in, ranked suggestions out.
 *
 * <p>The question asked at the caret is the same as for Java — "where am I" —
 * and the answers are much the same: after {@code a.} or {@code p->} the
 * members of what {@code a} is ({@link CppTyper}), after {@code ns::} what the
 * namespace or class declares, inside {@code #include <} the headers, and
 * anywhere else everything that can be named there: locals
 * ({@link CppScope}), the members of the class whose method is being written,
 * the declarations of the file, of the headers it includes, of the project and
 * of the standard library ({@link CppIndex}), macros, keywords and live
 * templates ({@link CppTemplates}).</p>
 *
 * <p>A name declared by a header the file does not include yet is offered all
 * the same, ranked lower, and accepting it adds the include. Like the other
 * engines this class touches neither the editor nor Android and returns the
 * same {@link JavaCompletionEngine.Result}.</p>
 */
final class CppCompletionEngine {

    private static final int LIMIT = 100;

    // Ranking bands, highest first.
    private static final int T_LOCAL = 900;
    private static final int T_MEMBER = 860;
    private static final int T_BUFFER = 780;
    private static final int T_KEYWORD = 760;
    private static final int T_INCLUDED = 720;
    private static final int T_LIBRARY = 690;
    private static final int T_TEMPLATE = 500;
    private static final int T_QUALIFIED = 470;
    private static final int T_PROJECT_INCLUDE = 440;
    private static final int T_NEEDS_INCLUDE = 430;
    /** A header that is included already. */
    private static final int T_PRESENT = 50;

    /** Penalty for a type where a value is likelier. */
    private static final int TYPE_IN_EXPRESSION = 150;

    private static final Set<String> BUILTIN_TYPES = new HashSet<>(Arrays.asList(
            "void", "char", "short", "int", "long", "float", "double", "signed", "unsigned",
            "_Bool", "bool", "wchar_t", "char8_t", "char16_t", "char32_t", "auto", "__int128",
            "size_t"));
    /** Built-in type words another such word may still follow: {@code unsigned long}. */
    private static final Set<String> TYPE_CONTINUES = new HashSet<>(Arrays.asList(
            "unsigned", "signed", "long", "short"));
    private static final Set<String> SPECIFIERS = new HashSet<>(Arrays.asList(
            "const", "static", "extern", "inline", "volatile", "register", "typedef", "constexpr",
            "virtual", "explicit", "friend", "mutable", "thread_local", "unsigned", "signed",
            "long", "short", "consteval", "constinit", "typename"));
    /** After these the next word is a name being made up. */
    private static final Set<String> NAMING = new HashSet<>(Arrays.asList(
            "class", "namespace", "concept"));

    private static final String[] C_TYPE_KEYWORDS = {
            "void", "char", "short", "int", "long", "float", "double", "signed", "unsigned", "_Bool"};
    private static final String[] CPP_TYPE_KEYWORDS = {
            "void", "char", "short", "int", "long", "float", "double", "signed", "unsigned", "bool",
            "auto", "wchar_t", "char16_t", "char32_t", "char8_t"};
    private static final String[] C_SPECIFIERS = {
            "const", "static", "extern", "inline", "volatile", "register", "typedef"};
    private static final String[] CPP_SPECIFIERS = {
            "const", "static", "extern", "inline", "volatile", "typedef", "constexpr", "mutable",
            "thread_local"};
    private static final String[] C_STATEMENT = {
            "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue",
            "return", "goto", "sizeof", "struct", "union", "enum"};
    private static final String[] CPP_STATEMENT = {
            "try", "catch", "throw", "new", "delete", "this", "nullptr", "true", "false", "using",
            "static_cast", "dynamic_cast", "const_cast", "reinterpret_cast", "decltype",
            "static_assert", "class"};
    private static final String[] C_EXPRESSION = {"sizeof"};
    private static final String[] CPP_EXPRESSION = {
            "sizeof", "true", "false", "nullptr", "this", "new", "delete", "static_cast",
            "dynamic_cast", "const_cast", "reinterpret_cast", "decltype", "noexcept", "alignof",
            "typeid"};
    private static final String[] C_TOP = {"struct", "union", "enum", "typedef"};
    private static final String[] CPP_TOP = {
            "struct", "union", "enum", "typedef", "class", "namespace", "template", "using"};
    private static final String[] CPP_CLASS_BODY = {
            "public", "private", "protected", "virtual", "explicit", "friend", "operator",
            "template", "using", "struct", "union", "enum", "class", "typedef"};
    private static final String[] C_CLASS_BODY = {"struct", "union", "enum"};

    private static final Set<String> CASTS = new HashSet<>(Arrays.asList(
            "static_cast", "dynamic_cast", "const_cast", "reinterpret_cast"));

    private static final String[] DIRECTIVES = {
            "include", "define", "undef", "ifdef", "ifndef", "if", "elif", "else", "endif",
            "pragma", "error", "warning", "line"};

    /** Where the caret is, as far as what may be written there. */
    private enum Place {
        /** At the start of a statement in a function body. */
        STATEMENT,
        /** Inside an expression. */
        EXPRESSION,
        /** At the start of a declaration outside every function and class. */
        TOP_LEVEL,
        /** At the start of a member declaration. */
        CLASS_BODY,
        /** Where only a type can go: after {@code const}, {@code new}, … */
        TYPE
    }

    private final CharSequence src;
    private final int caret;
    private final CppWorld world;
    private final boolean cpp;
    private final String language;

    private final CppLexer.Lexed lexed;
    private final CppSourceParser p;
    private final List<Token> t;
    private final CppUnit buffer;
    private CppIndex index;
    private CppScope scope;
    private CppTyper typer;
    @Nullable private CppIndex.Resolved enclosing;
    @Nullable private CppUnit.Region function;
    /** The function at the caret is a static member: there is no {@code this}. */
    private boolean inStaticMember;
    /**
     * A type argument is being written: between the angle brackets of a cast
     * or a template, or in {@code alignof(}. Only types fit there.
     */
    private boolean typeArgument;
    /** In {@code sizeof(}: a type, or a variable whose size is wanted. */
    private boolean sizeofArgument;
    /**
     * A concept may be named here: a template parameter, a constraint after
     * {@code requires}, the type of an abbreviated template's parameter.
     */
    private boolean conceptPlace;
    /** In a {@code requires} clause, where a concept takes its arguments. */
    private boolean requiresClause;
    /** At the start of a parameter of a function being declared: a type goes here. */
    private boolean parameterHead;
    /** Only concepts fit: after the {@code ->} of a compound requirement. */
    private boolean conceptsOnly;
    /** Inside the braces of a requires-expression, {@code requires (T t) { … }}. */
    private boolean requiresBody;

    /** A parameter of a template around the caret. */
    private static final class TemplateParam {
        final String name;
        /** A type parameter: {@code typename T}, {@code std::integral T}; else a value, {@code int N}. */
        final boolean type;
        /** A value parameter's type as written. */
        final String typeText;

        TemplateParam(String name, boolean type, String typeText) {
            this.name = name;
            this.type = type;
            this.typeText = typeText;
        }
    }

    /** The parameters of the templates the caret is in, or whose declaration it is writing. */
    private final List<TemplateParam> templateParams = new ArrayList<>();

    /** Headers the file can use, as an include writes them. */
    private final Set<String> systemIncludes = new LinkedHashSet<>();
    private final Set<String> quotedIncludes = new HashSet<>();
    private final Map<String, CppUnit> included = new LinkedHashMap<>();
    private final List<CppUnit> others = new ArrayList<>();
    private final List<CppUnit> system = new ArrayList<>();
    private final List<String> usings = new ArrayList<>();
    private final Set<String> usingDeclarations = new HashSet<>();
    private boolean usingStd;

    private String prefix;
    private final int suffixLength;
    private CamelHumpMatcher matcher;
    /** Index of the first token at or after the start of the prefix. */
    private int k;
    private final Map<String, Candidate> found = new LinkedHashMap<>();

    private CppCompletionEngine(CharSequence source, int caret, CppWorld world) {
        this.src = source;
        this.caret = Math.max(0, Math.min(caret, source.length()));
        this.world = world;
        this.cpp = world.cpp;
        this.language = cpp ? LanguageCompletions.CPP : LanguageCompletions.C;
        this.lexed = CppLexer.lex(source);
        this.p = new CppSourceParser(lexed.tokens);
        this.t = p.t;
        this.buffer = p.parseUnit();
        int start = this.caret;
        while (start > 0 && CppLexer.isIdentPart(source.charAt(start - 1))) start--;
        this.prefix = source.subSequence(start, this.caret).toString();
        int end = this.caret;
        while (end < source.length() && CppLexer.isIdentPart(source.charAt(end))) end++;
        this.suffixLength = end - this.caret;
        this.matcher = new CamelHumpMatcher(prefix);
        int i = 0;
        while (i < t.size() && t.get(i).start < start) i++;
        this.k = i;
    }

    /**
     * Completes at {@code caret}.
     *
     * @param world what is known beyond the text: the language, the project, the system headers
     */
    @NonNull
    static JavaCompletionEngine.Result complete(@NonNull CharSequence source, int caret,
                                                @NonNull CppWorld world) {
        return new CppCompletionEngine(source, caret, world).run();
    }

    /** A declaration that a name in the text may mean, and what it takes to mean it. */
    static final class Meaning {
        @NonNull final CppSymbol symbol;
        /** The template arguments of the class it is a member of. */
        @Nullable final Map<String, CppType> bindings;
        /** The header still to be included, or null. */
        @Nullable final String include;
        /** What has to stand before the name, {@code std::}; empty when nothing does. */
        @NonNull final String qualifier;

        Meaning(CppSymbol symbol, @Nullable Map<String, CppType> bindings, @Nullable String include,
                String qualifier) {
            this.symbol = symbol;
            this.bindings = bindings;
            this.include = include;
            this.qualifier = qualifier;
        }
    }

    /** What the name that ends at the caret means, when that is what was asked for instead of suggestions. */
    @Nullable private List<Meaning> meanings;

    /** Reads the text around the name that ends at {@code nameEnd}: {@link #meanings()}, {@link #typer()}. */
    @NonNull
    static CppCompletionEngine analysis(@NonNull CharSequence source, int nameEnd, @NonNull CppWorld world) {
        CppCompletionEngine engine = new CppCompletionEngine(source, nameEnd, world);
        engine.meanings = new ArrayList<>();
        engine.run();
        return engine;
    }

    @NonNull
    List<Meaning> meanings() {
        return meanings == null ? Collections.<Meaning>emptyList() : meanings;
    }

    /** Null where there is no code, as in a comment. */
    @Nullable
    CppTyper typer() {
        return typer;
    }

    @Nullable
    CppUnit.Region function() {
        return function;
    }

    CppUnit buffer() {
        return buffer;
    }

    CppIndex index() {
        return index;
    }

    /** Whether the name is a variable or a template parameter of the code around it. */
    boolean namesLocal() {
        if (scope == null || scope.find(prefix) != null) return true;
        for (TemplateParam tp : templateParams) if (tp.name.equals(prefix)) return true;
        return false;
    }

    private void note(CppSymbol s, @Nullable Map<String, CppType> bindings, @Nullable String include,
                      String qualifier) {
        if (meanings != null && s.name.equals(prefix)) meanings.add(new Meaning(s, bindings, include, qualifier));
    }

    private JavaCompletionEngine.Result run() {
        if (inComment() || inLiteral()) return none();
        Token directive = directiveAtCaret();
        prepareIndex();
        if (directive != null) return directive(directive);
        if (!prefix.isEmpty() && Character.isDigit(prefix.charAt(0))) return none();
        prepareScope();
        return code();
    }

    private JavaCompletionEngine.Result none() {
        return new JavaCompletionEngine.Result(Collections.<Candidate>emptyList(), prefix, suffixLength, false);
    }

    private JavaCompletionEngine.Result result(boolean focused) {
        List<Candidate> items = rank();
        return new JavaCompletionEngine.Result(items, prefix, suffixLength, focused && !items.isEmpty());
    }

    // ── Where the caret is ──────────────────────────────────────────────────

    private boolean inComment() {
        for (CppLexer.Comment c : lexed.comments) {
            if (c.start >= caret) break;
            if (c.line ? caret <= c.end : (!c.closed || caret < c.end)) return true;
        }
        return false;
    }

    private boolean inLiteral() {
        for (Token tok : t) {
            if (tok.start >= caret) break;
            if (tok.kind != CppLexer.STRING && tok.kind != CppLexer.CHAR) continue;
            if (caret < tok.end || (!tok.closed && caret == tok.end)) return true;
        }
        return false;
    }

    /** The preprocessor line the caret is on, or null. */
    @Nullable
    private Token directiveAtCaret() {
        Token last = null;
        for (Token tok : t) {
            if (tok.start >= caret) break;
            last = tok;
        }
        if (last == null || last.kind != CppLexer.DIRECTIVE) return null;
        for (int i = last.start; i < caret; i++) {
            if (src.charAt(i) == '\n' && (i == 0 || src.charAt(i - 1) != '\\')
                    && !(i > 1 && src.charAt(i - 1) == '\r' && src.charAt(i - 2) == '\\')) {
                return null;
            }
        }
        return last;
    }

    private void prepareIndex() {
        dropDeclarationAtCaret();
        included.putAll(world.includedUnits(buffer, systemIncludes));
        for (CppUnit.Include include : buffer.includes) {
            if (!include.isSystem()) quotedIncludes.add(include.path());
        }
        for (CppUnit u : world.projectUnits()) {
            if (u.file == null || !included.containsKey(u.file.getAbsolutePath())) others.add(u);
        }
        system.addAll(world.systemUnits(systemIncludes));
        index = new CppIndex(cpp, buffer, new ArrayList<>(included.values()), others, system);
        CppUnit.Region region = buffer.regionAt(caret);
        index.caretScope = region == null ? "" : region.scope;
        for (CppUnit.Using u : buffer.usingNamespaces) {
            if (u.offset < caret) usings.add(u.name);
        }
        for (CppUnit.Using u : buffer.usingDeclarations) {
            if (u.offset < caret) usingDeclarations.add(u.name);
        }
        for (CppUnit u : included.values()) {
            for (CppUnit.Using using : u.usingNamespaces) usings.add(using.name);
            for (CppUnit.Using using : u.usingDeclarations) usingDeclarations.add(using.name);
        }
    }

    /**
     * Forgets what the parser made of the declaration the caret is in. It is
     * unfinished: {@code void Parser::} reads as a variable named
     * {@code Parser}, and {@code int cou} as one named {@code cou}, neither of
     * which should stand in the way of what is being typed.
     */
    private void dropDeclarationAtCaret() {
        int from = 0;
        for (int i = k - 1; i >= 0; i--) {
            Token x = t.get(i);
            if (x.is(";") || x.is("{") || x.is("}") || x.kind == CppLexer.DIRECTIVE) {
                from = x.end;
                break;
            }
        }
        int to = caret + suffixLength;
        List<CppSymbol> gone = new ArrayList<>();
        for (CppSymbol s : buffer.symbols) {
            if ((s.kind == CppSymbol.Kind.VARIABLE || s.kind == CppSymbol.Kind.FUNCTION)
                    && s.offset >= from && s.offset <= to && s.bodyStart < 0) {
                gone.add(s);
            }
        }
        if (gone.isEmpty()) return;
        buffer.symbols.removeAll(gone);
        for (CppSymbol s : gone) {
            List<CppSymbol> list = buffer.byName.get(s.qualifiedName());
            if (list != null) list.remove(s);
        }
    }

    private void prepareScope() {
        function = buffer.regionAt(caret, CppUnit.Region.Kind.FUNCTION);
        scope = function != null ? CppScope.analyze(p, function, k) : CppScope.empty(p);
        usings.addAll(scope.usings);
        index.usings.addAll(usings);
        usingStd = usings.contains("std");
        CppSymbol cls = null;
        if (function != null && !function.scope.isEmpty()) {
            cls = classNamed(function.scope);
        } else if (function == null) {
            CppUnit.Region body = buffer.regionAt(caret, CppUnit.Region.Kind.CLASS);
            if (body != null) cls = body.symbol;
        }
        if (cls != null) enclosing = new CppIndex.Resolved(cls, Collections.<String, CppType>emptyMap(), 0);
        inStaticMember = function != null && cls != null && isStaticMember(function.symbol, cls);
        typer = new CppTyper(index, p, scope, enclosing);
        if (cpp) {
            collectTemplateParams();
            requiresExpression();
        }
    }

    // ── Template parameters ─────────────────────────────────────────────────

    /**
     * Finds the {@code template<…>} heads in force at the caret: those of the
     * functions and classes whose bodies it is in, and of the declaration it
     * is writing, the head it may be inside of included.
     */
    private void collectTemplateParams() {
        List<int[]> heads = new ArrayList<>();
        for (CppUnit.Region r : buffer.regions) {
            if (r.kind != CppUnit.Region.Kind.FUNCTION && r.kind != CppUnit.Region.Kind.CLASS) continue;
            if (r.start < caret && caret <= r.end) templateHeads(r.openToken - 1, heads);
        }
        templateHeads(k - 1, heads);
        Set<String> seen = new HashSet<>();
        for (int[] head : heads) {
            for (TemplateParam tp : parseHead(head[0], head[1])) {
                if (seen.add(tp.name)) templateParams.add(tp);
            }
        }
    }

    /** Collects the heads of the declaration that reaches token {@code from}, walking back to its start. */
    private void templateHeads(int from, List<int[]> heads) {
        int i = from;
        for (int guard = 0; i >= 0 && guard < 512; guard++) {
            Token x = t.get(i);
            if (x.is("{") && (p.match[i] < 0 || p.match[i] >= k)) {
                // A brace the caret is inside of, a requires-expression's: the declaration goes on.
                i--;
                continue;
            }
            if (x.is(";") || x.is("{") || x.is("}") || x.kind == CppLexer.DIRECTIVE) return;
            if (x.is(")") || x.is("]")) {
                int m = p.match[i];
                if (m < 0) return;
                i = m - 1;
                continue;
            }
            if (x.is(">")) {
                int open = angleOpen(i);
                if (open > 0 && is(open - 1, "template")) {
                    heads.add(new int[] {open, i});
                    i = open - 2;
                } else {
                    i = open > 0 ? open - 1 : i - 1;
                }
                continue;
            }
            if (x.is("<") && is(i - 1, "template")) {
                heads.add(new int[] {i, Math.min(k, t.size())});    // the head the caret is in
                i -= 2;
                continue;
            }
            i--;
        }
    }

    /** The parameters between the {@code <} at {@code open} and token {@code close}. */
    private List<TemplateParam> parseHead(int open, int close) {
        List<TemplateParam> out = new ArrayList<>();
        int start = open + 1;
        int depth = 0;
        for (int j = open + 1; j <= close; j++) {
            boolean end = j == close;
            if (!end) {
                Token x = t.get(j);
                if (x.is("(") || x.is("[") || x.is("{")) {
                    int m = p.match[j];
                    if (m > j && m < close) j = m;
                    continue;
                }
                if (x.is("<")) depth++;
                else if (x.is(">")) depth--;
                else if (x.is(",") && depth == 0) end = true;
            }
            if (!end) continue;
            TemplateParam tp = parameter(start, j);
            if (tp != null) out.add(tp);
            start = j + 1;
        }
        return out;
    }

    @Nullable
    private TemplateParam parameter(int from, int to) {
        int end = to;
        int depth = 0;
        for (int j = from; j < to; j++) {
            if (is(j, "<")) depth++;
            else if (is(j, ">")) depth--;
            else if (depth == 0 && is(j, "=")) {
                end = j;
                break;
            }
        }
        int nameAt = end - 1;
        if (nameAt <= from || !p.isName(nameAt)) return null;
        String name = t.get(nameAt).text;
        Token first = t.get(from);
        if (first.is("typename") || first.is("class") || first.is("template")) {
            return new TemplateParam(name, true, "");
        }
        int typeEnd = is(nameAt - 1, "...") ? nameAt - 2 : nameAt - 1;
        if (conceptBefore(typeEnd)) return new TemplateParam(name, true, "");
        StringBuilder sb = new StringBuilder();
        for (int j = from; j <= typeEnd; j++) {
            Token x = t.get(j);
            boolean tight = x.is("::") || x.is("<") || x.is(">") || x.is(",") || x.is("*") || x.is("&")
                    || j > from && (t.get(j - 1).is("::") || t.get(j - 1).is("<"));
            if (sb.length() > 0 && !tight) sb.append(' ');
            sb.append(x.text);
        }
        return new TemplateParam(name, false, sb.toString());
    }

    private boolean isTypeParam(String name) {
        for (TemplateParam tp : templateParams) {
            if (tp.type && tp.name.equals(name)) return true;
        }
        return false;
    }

    /** Offers the template parameters: types where a type fits, values where a value does. */
    private void templateParamCandidates(boolean types, boolean values, int typePenalty) {
        for (TemplateParam tp : templateParams) {
            if (tp.type && types) {
                Candidate c = new Candidate(Candidate.Kind.TYPEDEF, tp.name);
                c.typeText = "template parameter";
                c.tier = T_LOCAL - 20;
                c.bonus -= typePenalty;
                offer(c, "T:" + tp.name);
            } else if (!tp.type && values) {
                Candidate c = new Candidate(Candidate.Kind.PARAMETER, tp.name);
                c.typeText = tp.typeText;
                c.tier = T_LOCAL - 20;
                offer(c, "V:" + tp.name);
            }
        }
    }

    // ── Requires-expressions ────────────────────────────────────────────────

    /**
     * Inside {@code requires (T t, const U& u) { … }} the parameters are
     * names like locals, typed as written.
     */
    private void requiresExpression() {
        int depth = 0;
        for (int i = k - 1; i >= 0 && k - 1 - i < 512; i--) {
            Token x = t.get(i);
            if (x.is("}")) {
                depth++;
            } else if (x.is("{")) {
                if (depth > 0) {
                    depth--;
                    continue;
                }
                int params = -1;
                if (is(i - 1, ")") && p.match[i - 1] > 0 && is(p.match[i - 1] - 1, "requires")) {
                    params = p.match[i - 1];
                } else if (!is(i - 1, "requires")) {
                    // A compound requirement, "{ u + 1 }", inside the body: keep looking outwards.
                    if (is(i - 1, ";") || is(i - 1, "{")) continue;
                    return;
                }
                requiresBody = true;
                if (params >= 0) requiresParameters(params + 1, p.match[params]);
                return;
            } else if (x.kind == CppLexer.DIRECTIVE) {
                return;
            }
        }
    }

    private void requiresParameters(int from, int to) {
        int start = from;
        for (int j = from; j <= to; j++) {
            if (j < to && is(j, "(")) {
                j = Math.max(j, p.match[j]);
                continue;
            }
            if (j < to && !is(j, ",")) continue;
            int at = p.parseBaseType(start, j);
            CppType base = p.type;
            if (base != null) {
                at = p.ptrOps(at, j);
                CppType declared = base.copy();
                declared.pointers += p.ptrs;
                declared.reference = p.ref;
                if (at < j && p.isName(at)) scope.locals.add(new CppScope.Local(t.get(at).text, declared, true));
            }
            start = j + 1;
        }
    }

    /**
     * Whether a function of a class is static. Only the declaration in the
     * class says so: {@code int Foo::count()} defined outside has no
     * {@code static} of its own.
     */
    private static boolean isStaticMember(@Nullable CppSymbol fn, CppSymbol cls) {
        if (fn == null) return false;
        if (fn.isStatic) return true;
        if (!fn.outOfLine) return false;
        for (CppSymbol m : cls.members) {
            if (m.kind == CppSymbol.Kind.FUNCTION && m.name.equals(fn.name) && m.isStatic
                    && m.params.size() == fn.params.size()) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private CppSymbol classNamed(String qualified) {
        String name = qualified;
        int angle = name.indexOf('<');
        if (angle >= 0) name = name.substring(0, angle);
        for (CppSymbol s : index.find(name)) {
            if (s.kind == CppSymbol.Kind.CLASS) return s;
        }
        return null;
    }

    @Nullable
    private Token tok(int i) {
        return i >= 0 && i < t.size() ? t.get(i) : null;
    }

    private boolean is(int i, String s) {
        return p.is(i, s);
    }

    // ── Code ────────────────────────────────────────────────────────────────

    private JavaCompletionEngine.Result code() {
        Token prev = tok(k - 1);
        if (prev != null && prev.is("->") && is(k - 2, "}") && requiresBody) {
            // "{ u + 1 } -> std::same_as<int>": a type-constraint.
            conceptPlace = true;
            conceptsOnly = true;
            symbols(Place.TYPE);
            return result(true);
        }
        if (prev != null && (prev.is(".") || prev.is("->"))) return members(k - 1, prev.is("->"));
        if (prev != null && prev.is("::")) return scoped(k - 1);
        if (cpp) {
            int open = openAngle();
            if (open > 0 && is(open - 1, "template")) return templateParameters(prev);
            if (inRequiresClause(k)) {
                conceptPlace = true;
                requiresClause = true;
            } else if (conceptBefore(k - 1)) {
                // "void f(std::integral |": what follows a concept here is "auto".
                keywordList(new String[] {"auto"});
                return result(true);
            } else if (parameterStart(k)) {
                conceptPlace = true;
                parameterHead = true;
            }
        }
        if (declaresName()) return none();
        if (prev != null && prev.kind == CppLexer.IDENT) {
            String word = prev.text;
            if (word.equals("namespace") && is(k - 2, "using")) {
                namespaces();
                return result(true);
            }
            if (word.equals("goto")) {
                labels();
                return result(true);
            }
            if (NAMING.contains(word)) return none();
            if (word.equals("struct") || word.equals("union") || word.equals("enum")) {
                // A tag that exists, or one being declared: nothing is preselected.
                tags();
                return result(false);
            }
            if (word.equals("new")) {
                types(Place.TYPE);
                typeKeywords();
                return result(true);
            }
        }
        Place place = place(prev);
        if (place != Place.TYPE || sizeofArgument) locals();
        boolean typeArgumentList = typeArgument && !sizeofArgument && !is(k - 2, "alignof");
        switch (place) {
            case TYPE:
                templateParamCandidates(true, typeArgumentList || sizeofArgument, 0);
                break;
            case EXPRESSION:
                templateParamCandidates(true, true, requiresClause ? 0 : TYPE_IN_EXPRESSION);
                break;
            default:
                templateParamCandidates(true, place == Place.STATEMENT, 0);
                break;
        }
        if (requiresBody) keywordList(new String[] {"typename", "requires", "noexcept"});
        if (place != Place.TYPE && place != Place.TOP_LEVEL) enclosingMembers(place);
        symbols(place);
        keywords(place);
        templates(place);
        if (prev != null && prev.is("case")) {
            for (Candidate c : found.values()) {
                if (c.kind == Candidate.Kind.ENUM_CONSTANT) c.bonus += 200;
            }
        }
        return result(true);
    }

    private Place place(@Nullable Token prev) {
        if (parameterHead) return Place.TYPE;
        if (requiresBody && !(prev != null && prev.kind == CppLexer.IDENT && SPECIFIERS.contains(prev.text))) {
            return Place.EXPRESSION;
        }
        if (prev != null && prev.kind == CppLexer.IDENT && SPECIFIERS.contains(prev.text)) return Place.TYPE;
        if (prev != null && prev.is("(") && (is(k - 2, "sizeof") || is(k - 2, "alignof"))) {
            typeArgument = true;
            sizeofArgument = is(k - 2, "sizeof");
            return Place.TYPE;
        }
        if (inTypeArguments()) {
            typeArgument = true;
            return Place.TYPE;
        }
        boolean start = statementStart(prev);
        if (function != null) return start ? Place.STATEMENT : Place.EXPRESSION;
        if (enclosing != null) return start ? Place.CLASS_BODY : Place.EXPRESSION;
        return start ? Place.TOP_LEVEL : Place.EXPRESSION;
    }

    /**
     * Whether the caret starts an argument of a cast or a template:
     * {@code static_cast<|}, {@code std::vector<|}, {@code std::map<int, |}.
     */
    private boolean inTypeArguments() {
        Token prev = tok(k - 1);
        if (prev == null || !(prev.is("<") || prev.is(","))) return false;
        int open = openAngle();
        Token before = tok(open - 1);
        return before != null && (CASTS.contains(before.text) && before.kind == CppLexer.IDENT
                || templateBefore(open - 1));
    }

    /** The {@code <} the caret is inside of, still unclosed, or -1. */
    private int openAngle() {
        return openAngle(k);
    }

    /** The {@code <} still unclosed before token {@code before}, or -1. */
    private int openAngle(int before) {
        int depth = 0;
        for (int i = before - 1; i >= 0 && before - 1 - i < 96; i--) {
            Token x = t.get(i);
            if (x.is(")") || x.is("]")) {
                int m = p.match[i];
                if (m < 0) return -1;
                i = m;
                continue;
            }
            if (x.is(">")) {
                depth++;
            } else if (x.is("<")) {
                if (depth == 0) return i;
                depth--;
            } else if (x.is("(") || x.is("[") || x.is("{") || x.is(";") || x.is("}")
                    || x.kind == CppLexer.DIRECTIVE) {
                return -1;
            }
        }
        return -1;
    }

    // ── Concepts ────────────────────────────────────────────────────────────

    /**
     * Whether the name ending at token {@code end}, {@code std::integral} or
     * {@code std::same_as<int>}, is a concept.
     */
    private boolean conceptBefore(int end) {
        if (!cpp || end < 0) return false;
        int nameAt = end;
        if (is(end, ">")) {
            int open = angleOpen(end);
            if (open <= 0) return false;
            nameAt = open - 1;
        }
        if (!p.isName(nameAt)) return false;
        String name = t.get(nameAt).text;
        List<CppSymbol> found;
        if (is(nameAt - 1, "::")) {
            if (!p.isName(nameAt - 2) && !is(nameAt - 2, ">")) {
                found = index.find(name);
            } else {
                int from = chainStart(nameAt - 2);
                CppTyper.Typed v = from <= nameAt - 2 ? typer.typeOf(from, nameAt - 1) : null;
                if (v == null || v.namespace == null) return false;
                found = index.find(CppSourceParser.join(v.namespace, name));
            }
        } else {
            found = index.lookup(name, index.caretScope);
        }
        for (CppSymbol sym : found) {
            if (sym.kind == CppSymbol.Kind.CONCEPT) return true;
        }
        return false;
    }

    /**
     * Whether token {@code at} is inside the constraint of a {@code requires}
     * clause: {@code requires std::integral<T> && |}. A clause is names,
     * template arguments, parentheses and logical operators; anything else
     * after the {@code requires} means the declaration has moved on.
     */
    private boolean inRequiresClause(int at) {
        int r = -1;
        for (int i = at - 1; i >= 0 && at - 1 - i < 128; i--) {
            Token x = t.get(i);
            if (x.is("requires")) {
                r = i;
                break;
            }
            // "concept Name = constraint" is a clause as well.
            if (x.is("=") && p.isName(i - 1) && is(i - 2, "concept")) {
                r = i;
                break;
            }
            if (x.is(";") || x.is("{") || x.is("}") || x.kind == CppLexer.DIRECTIVE) return false;
            if (x.is(")") || x.is("]")) {
                int m = p.match[i];
                if (m < 0) return false;
                i = m;
            }
        }
        if (r < 0) return false;
        boolean operand = true;
        for (int j = r + 1; j < at; j++) {
            Token x = t.get(j);
            if (x.is("(")) {
                if (!operand) return false;
                int m = p.match[j];
                if (m < 0 || m >= at) continue;            // the caret is inside these parentheses
                j = m;
                operand = false;
            } else if (x.is("&&") || x.is("||") || x.is("!") || x.is("::")) {
                operand = true;
            } else if (x.is("<")) {
                int after = p.parseTemplateArgs(j, at);
                if (after < 0 || after > at) return false;   // inside a concept's own arguments
                j = after - 1;
                operand = false;
            } else if (x.isIdent() || x.kind == CppLexer.NUMBER) {
                if (!operand) return false;
                operand = false;
            } else {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether token {@code at} starts a parameter of a function being
     * declared, or of a lambda, where {@code std::integral auto x} may stand.
     */
    private boolean parameterStart(int at) {
        if (!is(at - 1, "(") && !is(at - 1, ",")) return false;
        int open = -1;
        for (int i = at - 1; i >= 0 && at - 1 - i < 128; i--) {
            Token x = t.get(i);
            if (x.is(")") || x.is("]") || x.is("}")) {
                int m = p.match[i];
                if (m < 0) return false;
                i = m;
                continue;
            }
            if (x.is(">")) {
                int m = angleOpen(i);
                if (m < 0) return false;
                i = m;
                continue;
            }
            if (x.is("(")) {
                open = i;
                break;
            }
            if (x.is(";") || x.is("{") || x.is("<") || x.kind == CppLexer.DIRECTIVE) return false;
        }
        if (open <= 0) return false;
        if (is(open - 1, "]")) return true;                    // a lambda's parameters
        if (function != null || !p.isName(open - 1)) return false;
        // A declarator: the name follows a type, or opens the declaration.
        int from = chainStart(open - 1);
        Token before = tok(from - 1);
        return before == null || before.is(";") || before.is("}") || before.is("{") || before.is(":")
                || before.is(">") || before.is("*") || before.is("&") || before.is("&&")
                || before.kind == CppLexer.DIRECTIVE
                || before.kind == CppLexer.IDENT && !before.text.equals("return")
                && !before.text.equals("new") && !CASTS.contains(before.text);
    }

    /**
     * {@code template<|}: a parameter is introduced by {@code typename},
     * {@code class} or a type, and the word after that is its name.
     */
    private JavaCompletionEngine.Result templateParameters(@Nullable Token prev) {
        if (prev != null && (prev.is("typename") || prev.is("class"))) return none();
        if (prev != null && prev.is("...") && (is(k - 2, "typename") || is(k - 2, "class")
                || conceptBefore(k - 2))) {
            return none();
        }
        // "template<std::integral T": a constrained parameter's name.
        if (conceptBefore(k - 1) || declaresName()) return none();
        typeArgument = true;
        conceptPlace = prev != null && (prev.is("<") || prev.is(","));
        templateParamCandidates(true, !conceptPlace, 0);
        symbols(Place.TYPE);
        typeKeywords();
        keywordList(new String[] {"typename", "class", "template"});
        if (prev != null && (prev.is("<") || prev.is(","))) {
            for (Candidate c : found.values()) {
                if (c.name.equals("typename") || c.name.equals("class")) c.bonus += 100;
            }
        }
        return result(true);
    }

    /** Whether the name before {@code <} at {@code i} is a template: a class's, or a function's. */
    private boolean templateBefore(int i) {
        if (!p.isName(i)) return false;
        // A concept's arguments are types too: "std::convertible_to<|".
        if (conceptBefore(i)) return true;
        String name = t.get(i).text;
        if (is(i - 1, "::")) {
            int from = chainStart(i);
            CppTyper.Typed v = typer.typeOf(from, i + 1);
            if (v != null && v.functions != null) {
                for (CppSymbol f : v.functions) {
                    if (!f.templateParams.isEmpty()) return true;
                }
            }
            CppIndex.Resolved r = v != null && v.isTypeName ? typer.resolve(v) : null;
            return r != null && !r.symbol.templateParams.isEmpty();
        }
        for (CppSymbol s : index.lookup(name, index.caretScope)) {
            if ((s.kind == CppSymbol.Kind.CLASS || s.kind == CppSymbol.Kind.TYPEDEF
                    || s.kind == CppSymbol.Kind.FUNCTION) && !s.templateParams.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private boolean statementStart(@Nullable Token prev) {
        if (prev == null || prev.kind == CppLexer.DIRECTIVE) return true;
        if (prev.is(";") || prev.is("{") || prev.is("}") || prev.is("else") || prev.is("do")) return true;
        if (prev.is(")")) {
            int open = p.match[k - 1];
            Token before = tok(open - 1);
            return open >= 0 && before != null && (before.is("if") || before.is("for")
                    || before.is("while") || before.is("switch"));
        }
        if (prev.is(":")) {
            Token before = tok(k - 2);
            if (before != null && (before.is("public") || before.is("private") || before.is("protected")
                    || before.is("default"))) {
                return true;
            }
            for (int i = k - 2; i >= 0; i--) {
                Token x = t.get(i);
                if (x.is(";") || x.is("{") || x.is("}") || x.kind == CppLexer.DIRECTIVE) break;
                if (x.is("case")) return true;
                if (x.is("?")) return false;
            }
        }
        return false;
    }

    /**
     * Whether the word at the caret is the name of something being declared:
     * {@code int |}, {@code Foo* |}, {@code std::vector<int> |}. Nothing that
     * exists is what is being typed there.
     */
    private boolean declaresName() {
        int j = k - 1;
        while (j >= 0 && (is(j, "*") || is(j, "&") || is(j, "&&") || is(j, "const") || is(j, "volatile"))) j--;
        Token last = tok(j);
        if (last == null) return false;
        if (last.kind == CppLexer.IDENT && BUILTIN_TYPES.contains(last.text)) {
            return j < k - 1 || !TYPE_CONTINUES.contains(last.text);
        }
        if (!last.isName() && !last.is(">")) return false;
        int from = chainStart(j);
        if (from > j) return false;
        Token before = tok(from - 1);
        if (before != null && (before.is(".") || before.is("->"))) return false;
        if (before != null && before.kind == CppLexer.IDENT && (before.text.equals("return")
                || before.text.equals("case") || before.text.equals("goto"))) {
            return false;
        }
        // "T x", "typename T::value_type v": a template's type parameter, or a type that depends on one.
        if (p.isName(from) && isTypeParam(t.get(from).text) && (from == j || is(from + 1, "::"))) return true;
        if (is(from - 1, "typename")) return true;
        CppTyper.Typed v = typer.typeOf(from, j + 1);
        return v != null && v.isTypeName;
    }

    /**
     * Where a qualified name ending at {@code end} begins:
     * {@code std::vector<int>} back from its {@code >}.
     */
    private int chainStart(int end) {
        int i = end;
        for (int guard = 0; guard < 64; guard++) {
            if (is(i, ">")) {
                int open = angleOpen(i);
                if (open <= 0 || !p.isName(open - 1)) return end + 1;
                i = open - 1;
            }
            if (!p.isName(i)) return i + 1;
            if (is(i - 1, "::")) {
                if (p.isName(i - 2) || is(i - 2, ">")) {
                    i -= 2;
                    continue;
                }
                return i - 1;
            }
            return i;
        }
        return end + 1;
    }

    /** The {@code <} that the {@code >} at {@code close} closes, or -1. */
    private int angleOpen(int close) {
        int depth = 0;
        for (int i = close; i >= 0 && close - i < 96; i--) {
            Token x = t.get(i);
            if (x.is(")") || x.is("]")) {
                int m = p.match[i];
                if (m < 0) return -1;
                i = m;
                continue;
            }
            if (x.is(">")) depth++;
            else if (x.is("<") && --depth == 0) return i;
            else if (x.is(";") || x.is("{") || x.is("}") || x.kind == CppLexer.DIRECTIVE) return -1;
        }
        return -1;
    }

    /** Where the expression ending at token {@code end} (inclusive) begins. */
    private int expressionStart(int end) {
        int i = end;
        for (int guard = 0; guard < 128 && i >= 0; guard++) {
            Token x = t.get(i);
            if (x.is(")") || x.is("]")) {
                int m = p.match[i];
                if (m < 0) return i + 1;
                Token before = tok(m - 1);
                if (before != null && (before.isName() || before.is(">") || before.is(")")
                        || before.is("]") || before.is("this"))) {
                    i = m - 1;
                    continue;
                }
                return m;
            }
            if (x.is(">")) {
                int open = angleOpen(i);
                if (open <= 0) return i + 1;
                i = open - 1;
                continue;
            }
            if (x.isName() || x.is("this") || x.kind == CppLexer.STRING) {
                int before = i - 1;
                if (is(before, ".") || is(before, "->")) {
                    i = before - 1;
                    continue;
                }
                if (is(before, "::")) {
                    if (p.isName(before - 1) || is(before - 1, ">")) {
                        i = before - 1;
                        continue;
                    }
                    return before;
                }
                return i;
            }
            return i + 1;
        }
        return end + 1;
    }

    // ── After a dot or an arrow ─────────────────────────────────────────────

    private JavaCompletionEngine.Result members(int dot, boolean arrow) {
        int from = expressionStart(dot - 1);
        if (from >= dot) return none();
        if (inStaticMember && is(from, "this")) return none();
        CppTyper.Typed v = typer.typeOf(from, dot);
        if (v == null || v.isTypeName || v.namespace != null || v.callable()) return none();
        CppIndex.Resolved r = typer.resolve(v);
        if (r == null) return none();
        String rewrite = null;
        if (arrow) {
            r = typer.arrowTarget(r);
        } else if (r.pointers == 1) {
            // "p." on a pointer means "p->": offer what is pointed at, and write the arrow.
            r = r.pointer(-1);
            rewrite = "->";
        }
        if (r == null || r.pointers > 0) return none();
        int replaceFrom = rewrite == null ? -1 : t.get(dot).start;
        for (CppIndex.Member m : index.membersOf(r)) {
            if (!accessible(m)) continue;
            CppSymbol s = m.symbol;
            if (s.isType() || s.kind == CppSymbol.Kind.MACRO || s.kind == CppSymbol.Kind.NAMESPACE) continue;
            Candidate c = memberCandidate(m, true);
            if (c == null) continue;
            if (s.isStatic) c.bonus -= 30;
            if (rewrite != null) {
                c.replaceFrom = replaceFrom;
                c.insertText = rewrite + c.insertText;
            }
            offer(c, key(c, s));
        }
        return result(true);
    }

    /** Whether code at the caret may name the member. */
    private boolean accessible(CppIndex.Member m) {
        CppSymbol.Access access = m.symbol.access;
        if (access == CppSymbol.Access.PUBLIC) return true;
        if (enclosing == null) return false;
        CppSymbol owner = m.owner.symbol;
        if (enclosing.symbol.qualifiedName().equals(owner.qualifiedName())) return true;
        return access == CppSymbol.Access.PROTECTED && index.derivesFrom(enclosing.symbol, owner);
    }

    @Nullable
    private Candidate memberCandidate(CppIndex.Member m, boolean call) {
        CppSymbol s = m.symbol;
        if (s.isConstructor || s.isDestructor || s.isOperator() || s.name.startsWith("(")
                || s.name.startsWith("~")) {
            return null;
        }
        note(s, m.owner.bindings, null, "");
        Candidate c = new Candidate(memberKind(s), s.name);
        c.tier = T_MEMBER - Math.min(4, m.depth) * 20;
        c.depth = m.depth;
        c.deprecated = s.deprecated;
        c.isStatic = s.isStatic;
        Map<String, CppType> bindings = m.owner.bindings;
        switch (s.kind) {
            case FUNCTION:
                c.call = call;
                c.hasParameters = !s.params.isEmpty() || s.variadic;
                c.tail = signature(s, bindings);
                CppType returns = m.type();
                c.typeText = returns == null ? "" : returns.display();
                break;
            case VARIABLE:
            case ENUMERATOR: {
                CppType type = m.type();
                c.typeText = type == null ? "" : type.display();
                break;
            }
            default:
                describeType(c, s);
                break;
        }
        return c;
    }

    private static Candidate.Kind memberKind(CppSymbol s) {
        switch (s.kind) {
            case FUNCTION:
                return Candidate.Kind.METHOD;
            case ENUMERATOR:
                return Candidate.Kind.ENUM_CONSTANT;
            case VARIABLE:
                return Candidate.Kind.FIELD;
            default:
                return typeKind(s);
        }
    }

    private static Candidate.Kind typeKind(CppSymbol s) {
        switch (s.kind) {
            case ENUM:
                return Candidate.Kind.ENUM;
            case TYPEDEF:
                return Candidate.Kind.TYPEDEF;
            case NAMESPACE:
                return Candidate.Kind.NAMESPACE;
            case CONCEPT:
                return Candidate.Kind.INTERFACE;
            default:
                return s.classKey.equals("class") ? Candidate.Kind.CLASS : Candidate.Kind.STRUCT;
        }
    }

    /** A parameter list with the class's template arguments filled in. */
    private static String signature(CppSymbol fn, @Nullable Map<String, CppType> bindings) {
        if (bindings == null || bindings.isEmpty()) return fn.signature();
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < fn.params.size(); i++) {
            CppSymbol.Param param = fn.params.get(i);
            if (i > 0) sb.append(", ");
            if (param.type != null) {
                sb.append(param.type.substitute(bindings).display());
                if (!param.name.isEmpty()) sb.append(' ').append(param.name);
            } else {
                sb.append(param.text);
            }
        }
        if (fn.variadic) sb.append(fn.params.isEmpty() ? "..." : ", ...");
        return sb.append(')').toString();
    }

    // ── After :: ────────────────────────────────────────────────────────────

    private JavaCompletionEngine.Result scoped(int colons) {
        if (!p.isName(colons - 1) && !is(colons - 1, ">")) {
            namespaceContents("");
            return result(true);
        }
        int from = chainStart(colons - 1);
        if (from >= colons) return none();
        CppTyper.Typed v = typer.typeOf(from, colons);
        if (v == null) return none();
        if (v.namespace != null) {
            Place place = Place.EXPRESSION;
            if (cpp) {
                Token before = tok(from - 1);
                int open = openAngle(from);
                boolean parameterHead = before != null && (before.is("<") || before.is(","));
                if (requiresBody && before != null && before.is("->") && is(from - 2, "}")) {
                    place = Place.TYPE;
                    conceptPlace = true;
                    conceptsOnly = true;
                } else if (open > 0 && is(open - 1, "template")) {
                    place = Place.TYPE;
                    typeArgument = true;
                    conceptPlace = parameterHead;
                } else if (inRequiresClause(from)) {
                    conceptPlace = true;
                    requiresClause = true;
                } else if (parameterStart(from)) {
                    place = Place.TYPE;
                    conceptPlace = true;
                } else if (parameterHead && open > 0) {
                    Token name = tok(open - 1);
                    if (name != null && (CASTS.contains(name.text) || templateBefore(open - 1))) {
                        place = Place.TYPE;
                        typeArgument = true;
                    }
                }
            }
            namespaceContents(v.namespace, place);
            return result(true);
        }
        if (!v.isTypeName) return none();
        CppIndex.Resolved r = typer.resolve(v);
        if (r == null) return none();
        // Outside every function this is the name of a definition: "void Foo::bar() {".
        boolean defining = function == null && enclosing == null;
        boolean inside = enclosing != null && index.derivesFrom(enclosing.symbol, r.symbol);
        for (CppIndex.Member m : index.membersOf(r)) {
            CppSymbol s = m.symbol;
            if (!defining && !accessible(m)) continue;
            if (s.isType()) {
                if (s.anonymous || s.name.startsWith("(")) continue;
                Candidate c = new Candidate(typeKind(s), s.name);
                describeType(c, s);
                c.tier = T_MEMBER - 40;
                offer(c, key(c, s));
                continue;
            }
            Candidate c = memberCandidate(m, !defining);
            if (c == null) continue;
            if (!s.isStatic && s.kind != CppSymbol.Kind.ENUMERATOR && !defining && !inside) c.bonus -= 120;
            offer(c, key(c, s));
        }
        return result(true);
    }

    // ── Names in scope ──────────────────────────────────────────────────────

    private void locals() {
        Set<String> seen = new HashSet<>();
        for (int i = scope.locals.size() - 1; i >= 0; i--) {
            CppScope.Local local = scope.locals.get(i);
            if (!seen.add(local.name)) continue;
            Candidate c = new Candidate(local.parameter ? Candidate.Kind.PARAMETER : Candidate.Kind.LOCAL,
                    local.name);
            c.tier = T_LOCAL;
            CppTyper.Typed v = typer.typeOfLocal(local);
            String type = typer.display(v);
            if (type.isEmpty() && local.type != null) type = local.type.display();
            c.typeText = type;
            offer(c, "V:" + local.name);
        }
    }

    /** The members of the class whose method is being written, named without {@code this->}. */
    private void enclosingMembers(Place place) {
        if (enclosing == null) return;
        boolean body = place == Place.CLASS_BODY;
        for (CppIndex.Member m : index.membersOf(enclosing)) {
            CppSymbol s = m.symbol;
            if (m.depth > 0 && s.access == CppSymbol.Access.PRIVATE) continue;
            if (s.isType()) {
                if (s.anonymous || s.name.startsWith("(")) continue;
                Candidate c = new Candidate(typeKind(s), s.name);
                describeType(c, s);
                c.tier = T_MEMBER - 40;
                if (place == Place.EXPRESSION) c.bonus -= TYPE_IN_EXPRESSION;
                offer(c, key(c, s));
                continue;
            }
            if (body) continue;
            // A static member function has no object whose members it could name.
            if (inStaticMember && !s.isStatic && s.kind != CppSymbol.Kind.ENUMERATOR) continue;
            Candidate c = memberCandidate(m, true);
            if (c != null) offer(c, key(c, s));
        }
    }

    /** One source of declarations, and what using one of them costs. */
    private static final class Source {
        final List<CppSymbol> symbols;
        final int tier;
        /** The include a symbol of this source needs, or null when none does. */
        @Nullable final String include;
        /** Reserved names are left out: a system header has hundreds. */
        final boolean library;
        /** Another file of the project, whose file-local names are not visible here. */
        final boolean foreign;
        /** The built-in library, whose symbols say which header declares them. */
        boolean checksHeaders;

        Source(List<CppSymbol> symbols, int tier, @Nullable String include, boolean library, boolean foreign) {
            this.symbols = symbols;
            this.tier = tier;
            this.include = include;
            this.library = library;
            this.foreign = foreign;
        }
    }

    private List<Source> sources() {
        List<Source> out = new ArrayList<>();
        out.add(new Source(buffer.symbols, T_BUFFER, null, false, false));
        for (CppUnit u : included.values()) out.add(new Source(u.symbols, T_INCLUDED, null, false, false));
        for (CppUnit u : system) out.add(new Source(u.symbols, T_INCLUDED, null, true, false));
        for (CppUnit u : others) {
            if (u.file == null || !CppWorld.isHeaderName(u.file.getName())) continue;
            String path = world.includePathTo(u.file);
            if (quotedIncludes.contains(path)) {
                out.add(new Source(u.symbols, T_INCLUDED, null, false, false));
            } else {
                out.add(new Source(u.symbols, T_PROJECT_INCLUDE, "\"" + path + "\"", false, true));
            }
        }
        for (CppStdLibrary.Library lib : index.libraries()) {
            Source source = new Source(lib.symbols, T_LIBRARY, null, true, false);
            source.checksHeaders = true;
            out.add(source);
        }
        return out;
    }

    /** Whether names declared in {@code s} can be written bare at the caret. */
    private boolean visible(String s) {
        if (s.isEmpty()) return true;
        String here = index.caretScope;
        if (here.equals(s) || here.startsWith(s + "::")) return true;
        return usings.contains(s);
    }

    /** What has to be written before a name of namespace {@code s}. */
    private String qualifierFor(String s) {
        String best = s;
        for (String u : usings) {
            if (s.startsWith(u + "::") && s.length() - u.length() - 2 < best.length()) {
                best = s.substring(u.length() + 2);
            }
        }
        String here = index.caretScope;
        while (!here.isEmpty()) {
            if (s.startsWith(here + "::") && s.length() - here.length() - 2 < best.length()) {
                best = s.substring(here.length() + 2);
            }
            here = CppIndex.parent(here);
        }
        return best + "::";
    }

    private void symbols(Place place) {
        for (Source source : sources()) {
            for (CppSymbol s : source.symbols) {
                if (!wanted(s, place, source)) continue;
                boolean bare = visible(s.scope) || usingDeclarations.contains(s.qualifiedName());
                String qualifier = "";
                if (!bare) {
                    // Another namespace: worth offering, written out, once something is typed.
                    if (prefix.isEmpty() || !cpp || s.scope.indexOf('(') >= 0) continue;
                    qualifier = qualifierFor(s.scope);
                }
                offerSymbol(s, source, qualifier, place);
            }
        }
    }

    private void namespaceContents(String ns) {
        namespaceContents(ns, Place.EXPRESSION);
    }

    private void namespaceContents(String ns, Place place) {
        for (Source source : sources()) {
            for (CppSymbol s : source.symbols) {
                if (!s.scope.equals(ns)) continue;
                if (!wanted(s, place, source)) continue;
                if (s.kind == CppSymbol.Kind.MACRO) continue;
                offerSymbol(s, source, "", place);
            }
        }
    }

    private void namespaces() {
        for (Source source : sources()) {
            for (CppSymbol s : source.symbols) {
                if (s.kind != CppSymbol.Kind.NAMESPACE || hidden(s, source)) continue;
                String qualifier = visible(s.scope) ? "" : qualifierFor(s.scope);
                Candidate c = new Candidate(Candidate.Kind.NAMESPACE, s.name);
                c.qualifier = qualifier;
                c.insertText = qualifier + s.name;
                c.typeText = "namespace";
                c.tier = source.tier;
                offer(c, key(c, s));
            }
        }
    }

    /** The tags {@code struct}, {@code union} and {@code enum} may be followed by. */
    private void tags() {
        Token prev = tok(k - 1);
        boolean wantEnum = prev != null && prev.is("enum");
        for (Source source : sources()) {
            for (CppSymbol s : source.symbols) {
                boolean isEnum = s.kind == CppSymbol.Kind.ENUM;
                if (s.kind != CppSymbol.Kind.CLASS && !isEnum) continue;
                if (isEnum != wantEnum || hidden(s, source)) continue;
                if (!visible(s.scope)) continue;
                offerSymbol(s, source, "", Place.TYPE);
            }
        }
    }

    private void types(Place place) {
        for (Source source : sources()) {
            for (CppSymbol s : source.symbols) {
                if (!s.isType() && s.kind != CppSymbol.Kind.NAMESPACE) continue;
                if (!wanted(s, place, source)) continue;
                boolean bare = visible(s.scope) || usingDeclarations.contains(s.qualifiedName());
                String qualifier = "";
                if (!bare) {
                    if (prefix.isEmpty() || !cpp) continue;
                    qualifier = qualifierFor(s.scope);
                }
                offerSymbol(s, source, qualifier, place);
            }
        }
    }

    /** Names nobody completes to: reserved, anonymous, or private to another file. */
    private boolean hidden(CppSymbol s, Source source) {
        if (s.name.isEmpty() || s.name.startsWith("(") || s.anonymous || s.specialization) return true;
        if (s.isOperator() || s.isConstructor || s.isDestructor) return true;
        if (source.foreign && s.fileLocal) return true;
        return (source.library || source.foreign) && s.name.startsWith("_");
    }

    private boolean wanted(CppSymbol s, Place place, Source source) {
        if (hidden(s, source)) return false;
        // A concept is no value and no type: it only constrains one.
        if (s.kind == CppSymbol.Kind.CONCEPT) return cpp && conceptPlace;
        if (conceptsOnly) return s.kind == CppSymbol.Kind.NAMESPACE;
        boolean type = s.isType() || s.kind == CppSymbol.Kind.NAMESPACE;
        switch (place) {
            case TYPE:
                return type || (s.kind == CppSymbol.Kind.MACRO && !typeArgument);
            case TOP_LEVEL:
            case CLASS_BODY:
                return type || s.kind == CppSymbol.Kind.MACRO;
            default:
                return true;
        }
    }

    private void offerSymbol(CppSymbol s, Source source, String qualifier, Place place) {
        String include = source.include;
        if (source.checksHeaders && s.header != null) {
            String header = CppStdLibrary.forLanguage(s.header, cpp);
            if (!CppStdLibrary.available(systemIncludes, s.header, s.name)
                    && !CppStdLibrary.available(systemIncludes, header, s.name)) {
                include = header;
            }
        }
        note(s, null, include, qualifier);
        Candidate c = new Candidate(s.kind == CppSymbol.Kind.FUNCTION ? Candidate.Kind.FUNCTION
                : s.kind == CppSymbol.Kind.VARIABLE ? Candidate.Kind.FIELD
                : s.kind == CppSymbol.Kind.ENUMERATOR ? Candidate.Kind.ENUM_CONSTANT
                : s.kind == CppSymbol.Kind.MACRO ? Candidate.Kind.MACRO
                : typeKind(s), s.name);
        c.qualifier = qualifier;
        c.insertText = qualifier + s.name;
        c.deprecated = s.deprecated;
        c.isStatic = s.isStatic;
        switch (s.kind) {
            case FUNCTION:
                c.call = true;
                c.hasParameters = !s.params.isEmpty() || s.variadic;
                c.tail = s.signature();
                c.typeText = s.type == null ? "" : s.type.display();
                break;
            case MACRO:
                if (s.functionLike) {
                    c.call = true;
                    c.hasParameters = !s.params.isEmpty() || s.variadic;
                    c.tail = s.signature();
                }
                c.typeText = s.value == null ? "" : s.value;
                break;
            case VARIABLE:
            case ENUMERATOR:
                c.typeText = s.type == null ? "" : s.type.display();
                break;
            case NAMESPACE:
                c.insertText = qualifier + s.name + "::";
                c.reopen = true;
                c.typeText = "namespace";
                break;
            case CONCEPT:
                describeType(c, s);
                if (requiresClause) {
                    // In a constraint the concept takes its arguments: "std::integral<T>".
                    if (!nextIs('<')) c.snippet = Templates.escape(c.insertText) + "<$1>$0";
                    c.bonus += 150;
                }
                break;
            default:
                describeType(c, s);
                if (!s.templateParams.isEmpty() && s.kind == CppSymbol.Kind.CLASS && place != Place.TYPE
                        && !nextIs('<')) {
                    c.snippet = Templates.escape(c.insertText) + "<$1>$0";
                }
                if (place == Place.EXPRESSION) c.bonus -= TYPE_IN_EXPRESSION;
                if (!cpp && s.kind == CppSymbol.Kind.CLASS && place != Place.TYPE) c.bonus -= 60;
                break;
        }
        int tier = source.tier;
        if (!qualifier.isEmpty()) tier = Math.min(tier, T_QUALIFIED);
        if (include != null) {
            tier = Math.min(tier, source.include != null ? T_PROJECT_INCLUDE : T_NEEDS_INCLUDE);
            if (!qualifier.isEmpty()) tier -= 10;
            c.importName = include;
            c.importStyle = Candidate.ImportStyle.C_INCLUDE;
            c.typeText = c.typeText.isEmpty() ? include : c.typeText + "  " + include;
        }
        c.tier = tier;
        offer(c, key(c, s));
    }

    private boolean nextIs(char ch) {
        int i = caret + suffixLength;
        while (i < src.length() && (src.charAt(i) == ' ' || src.charAt(i) == '\t')) i++;
        return i < src.length() && src.charAt(i) == ch;
    }

    private static void describeType(Candidate c, CppSymbol s) {
        if (s.kind == CppSymbol.Kind.TYPEDEF) {
            c.typeText = s.type == null ? "typedef" : s.type.display();
        } else if (s.kind == CppSymbol.Kind.NAMESPACE) {
            c.typeText = "namespace";
        } else if (s.kind == CppSymbol.Kind.CONCEPT) {
            c.typeText = "concept";
        } else {
            c.typeText = s.kind == CppSymbol.Kind.ENUM ? (s.scopedEnum ? "enum class" : "enum") : s.classKey;
        }
        if (!s.templateParams.isEmpty()) {
            StringBuilder sb = new StringBuilder("<");
            for (int i = 0; i < s.templateParams.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(s.templateParams.get(i));
            }
            c.tail = sb.append('>').toString();
        }
    }

    /** Two symbols with one key are one suggestion found in two places. */
    private static String key(Candidate c, CppSymbol s) {
        switch (s.kind) {
            case FUNCTION:
                return "F:" + c.qualifier + s.qualifiedName() + "/" + s.params.size() + (s.variadic ? "+" : "");
            case MACRO:
                return "D:" + s.name;
            case NAMESPACE:
                return "N:" + c.qualifier + s.qualifiedName();
            default:
                return (s.isType() ? "T:" : "V:") + c.qualifier + s.qualifiedName();
        }
    }

    /**
     * The labels of the function at the caret, for a {@code goto}; a label may
     * come later. A lambda is a function of its own: inside one only its
     * labels count, and outside it none of them do.
     */
    private void labels() {
        if (function == null) return;
        int from = function.openToken;
        int to = t.size();
        for (int i = function.openToken + 1; i < t.size() && t.get(i).start < function.end; i++) {
            if (!is(i, "{") || !isLambdaBrace(i)) continue;
            int close = p.match[i];
            int end = close >= 0 ? t.get(close).start : function.end;
            if (t.get(i).start < caret && caret <= end) {
                from = i;                                   // the innermost so far
                to = close >= 0 ? close : t.size();
            }
        }
        Set<String> seen = new HashSet<>();
        for (int i = from + 1; i < to && t.get(i).start < function.end; i++) {
            Token x = t.get(i);
            if (x.is("{") && isLambdaBrace(i)) {
                int close = p.match[i];
                if (close < 0) break;
                i = close;
                continue;
            }
            if (!x.isName() || !is(i + 1, ":")) continue;
            // A label starts a statement. That leaves out "case X:", "a ? b : c" and "int bits : 3".
            Token before = tok(i - 1);
            // Right after the caret the "goto" being written stands before it: "goto |\nend:".
            boolean afterCaret = i == k && prefix.isEmpty();
            if (!afterCaret && (before == null
                    || !(before.is(";") || before.is("{") || before.is("}") || before.is(":")))) {
                continue;
            }
            if (!afterCaret && before.is(":") && !labelColon(i - 1)) continue;
            if (!seen.add(x.text)) continue;
            Candidate c = new Candidate(Candidate.Kind.NAME, x.text);
            c.typeText = "label";
            c.tier = T_LOCAL;
            offer(c, "L:" + x.text);
        }
    }

    /**
     * Whether the brace at {@code i} opens a lambda's body: {@code []{},
     * [&](int x) {}, [=]() mutable -> int {}}.
     */
    private boolean isLambdaBrace(int i) {
        int j = i - 1;
        for (int steps = 0; j >= 0 && steps < 16; steps++) {
            Token x = t.get(j);
            if (x.is(")") || x.is("]")) break;
            if (x.isIdent() || x.is("->") || x.is("::") || x.is("<") || x.is(">") || x.is("*")
                    || x.is("&") || x.is("&&") || x.is(",")) {
                j--;
                continue;
            }
            return false;
        }
        if (j < 0) return false;
        if (is(j, ")")) {
            int open = p.match[j];
            if (open <= 0) return false;
            j = open - 1;
        }
        if (!is(j, "]")) return false;
        int intro = p.match[j];
        if (intro < 0) return false;
        // "a[0] {" would be a subscript; a lambda's "[" follows an operator or an opening.
        Token before = tok(intro - 1);
        return before == null || !(before.isName() || before.is(")") || before.is("]") || before.is(">"));
    }

    /** Whether the colon at {@code i} ends a label, a {@code case} or {@code default}. */
    private boolean labelColon(int i) {
        for (int j = i - 1; j >= 0; j--) {
            Token x = t.get(j);
            if (x.is(";") || x.is("{") || x.is("}")) return true;
            if (x.is("?")) return false;
        }
        return true;
    }

    // ── Keywords and templates ──────────────────────────────────────────────

    private void keywords(Place place) {
        switch (place) {
            case STATEMENT:
                keywordList(cpp ? CPP_STATEMENT : new String[0]);
                keywordList(C_STATEMENT);
                typeKeywords();
                keywordList(cpp ? CPP_SPECIFIERS : C_SPECIFIERS);
                break;
            case EXPRESSION:
                keywordList(cpp ? CPP_EXPRESSION : C_EXPRESSION);
                break;
            case TOP_LEVEL:
                keywordList(cpp ? CPP_TOP : C_TOP);
                typeKeywords();
                keywordList(cpp ? CPP_SPECIFIERS : C_SPECIFIERS);
                break;
            case CLASS_BODY:
                keywordList(cpp ? CPP_CLASS_BODY : C_CLASS_BODY);
                typeKeywords();
                keywordList(cpp ? CPP_SPECIFIERS : new String[] {"const", "volatile"});
                break;
            case TYPE:
                typeKeywords();
                if (typeArgument) {
                    keywordList(new String[] {"const", "volatile"});
                    if (sizeofArgument && cpp) keywordList(new String[] {"this"});
                } else {
                    keywordList(cpp ? CPP_SPECIFIERS : C_SPECIFIERS);
                }
                break;
            default:
                break;
        }
    }

    private void typeKeywords() {
        keywordList(cpp ? CPP_TYPE_KEYWORDS : C_TYPE_KEYWORDS);
    }

    private void keywordList(String[] words) {
        boolean body = enclosing != null && function == null;
        for (String word : words) {
            if (inStaticMember && word.equals("this")) continue;
            Candidate c = new Candidate(Candidate.Kind.KEYWORD, word);
            c.tier = T_KEYWORD;
            if (body && (word.equals("public") || word.equals("private") || word.equals("protected"))) {
                c.insertText = word + ":";
            }
            offer(c, "K:" + word);
        }
    }

    private void templates(Place place) {
        int where;
        switch (place) {
            case STATEMENT:
                where = CppTemplates.STATEMENT;
                break;
            case TOP_LEVEL:
                where = CppTemplates.TOP_LEVEL;
                break;
            case CLASS_BODY:
                where = CppTemplates.CLASS_BODY;
                break;
            case EXPRESSION:
                where = function != null ? CppTemplates.EXPRESSION : 0;
                break;
            default:
                where = 0;
                break;
        }
        if (where == 0) return;
        String fileName = world.currentFile == null ? null : world.currentFile.getName();
        String className = enclosing != null && function == null && !enclosing.symbol.anonymous
                ? enclosing.symbol.name : null;
        for (CppTemplates.Live live : CppTemplates.all(cpp, usingStd, fileName, className)) {
            if ((live.places & where) == 0) continue;
            // An abbreviation is typed from its first letter; "ut" is not "cout".
            if (!live.abbreviation.startsWith(prefix)) continue;
            Candidate c = new Candidate(Candidate.Kind.TEMPLATE, live.abbreviation);
            c.typeText = live.description;
            c.snippet = live.body;
            c.tier = T_TEMPLATE;
            if (live.header != null && !CppStdLibrary.available(systemIncludes, live.header, null)) {
                c.importName = live.header;
                c.importStyle = Candidate.ImportStyle.C_INCLUDE;
            }
            offer(c, "P:" + live.abbreviation);
        }
    }

    // ── Preprocessor lines ──────────────────────────────────────────────────

    private JavaCompletionEngine.Result directive(Token d) {
        String line = src.subSequence(d.start, caret).toString();
        int i = 1;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) i++;
        int nameEnd = i;
        while (nameEnd < line.length() && CppLexer.isIdentPart(line.charAt(nameEnd))) nameEnd++;
        if (nameEnd == line.length()) {
            directiveNames();
            return result(true);
        }
        String name = line.substring(i, nameEnd);
        String rest = line.substring(nameEnd);
        String body = rest.trim();
        switch (name) {
            case "include":
            case "include_next":
            case "import":
                return include(body);
            case "ifdef":
            case "ifndef":
            case "undef":
                if (!body.equals(prefix)) return none();
                macros();
                return result(true);
            case "if":
            case "elif":
                macros();
                keywordList(new String[] {"defined"});
                return result(true);
            case "define": {
                // The first word is the macro being defined.
                int at = 0;
                while (at < body.length() && CppLexer.isIdentPart(body.charAt(at))) at++;
                if (at >= body.length()) return none();
                prepareScope();
                symbols(Place.EXPRESSION);
                keywords(Place.EXPRESSION);
                return result(true);
            }
            case "pragma":
                if (!body.equals(prefix)) return none();
                for (String word : new String[] {"once", "pack", "message", "GCC", "clang"}) {
                    Candidate c = new Candidate(Candidate.Kind.KEYWORD, word);
                    c.tier = T_KEYWORD;
                    offer(c, "K:" + word);
                }
                return result(true);
            default:
                return none();
        }
    }

    private void directiveNames() {
        for (String name : DIRECTIVES) {
            Candidate c = new Candidate(Candidate.Kind.KEYWORD, name);
            c.tier = T_KEYWORD;
            boolean opens = name.equals("include") || name.equals("ifdef") || name.equals("ifndef")
                    || name.equals("undef");
            boolean takesMore = opens || name.equals("define") || name.equals("if") || name.equals("elif")
                    || name.equals("pragma") || name.equals("error") || name.equals("warning")
                    || name.equals("line");
            if (takesMore) c.insertText = name + " ";
            c.reopen = opens;
            offer(c, "K:" + name);
        }
        Candidate once = new Candidate(Candidate.Kind.KEYWORD, "pragma once");
        once.tier = T_KEYWORD - 10;
        offer(once, "K:pragma once");
    }

    private void macros() {
        for (Source source : sources()) {
            for (CppSymbol s : source.symbols) {
                if (s.kind != CppSymbol.Kind.MACRO || hidden(s, source)) continue;
                Candidate c = new Candidate(Candidate.Kind.MACRO, s.name);
                c.typeText = s.value == null ? "" : s.value;
                c.tier = source.tier;
                if (s.functionLike) c.tail = s.signature();
                offer(c, "D:" + s.name);
            }
        }
    }

    private JavaCompletionEngine.Result include(String body) {
        if (body.isEmpty() || body.equals(prefix)) {
            bareHeaders();
            return result(true);
        }
        char open = body.charAt(0);
        if (open != '<' && open != '"') return none();
        char close = open == '<' ? '>' : '"';
        String inner = body.substring(1);
        if (inner.indexOf(close) >= 0) return none();
        int slash = inner.lastIndexOf('/');
        String dir = slash < 0 ? "" : inner.substring(0, slash);
        prefix = inner.substring(slash + 1);
        matcher = new CamelHumpMatcher(prefix);
        boolean closed = closerFollows(close);
        boolean angle = open == '<';
        if (angle) {
            if (dir.isEmpty()) standardHeaders(closed);
            for (File root : world.systemIncludeDirs) listHeaders(new File(root, dir), dir, true, closed, close, T_INCLUDED);
            for (File root : world.quoteRoots()) listHeaders(new File(root, dir), dir, false, closed, close, T_LIBRARY - 40);
        } else {
            for (File root : world.quoteRoots()) listHeaders(new File(root, dir), dir, false, closed, close, T_BUFFER);
        }
        return result(true);
    }

    /** Whether the bracket or quote that ends the include is already there after the caret. */
    private boolean closerFollows(char close) {
        int i = caret;
        while (i < src.length() && headerChar(src.charAt(i))) i++;
        return i < src.length() && src.charAt(i) == close;
    }

    private static boolean headerChar(char c) {
        return CppLexer.isIdentPart(c) || c == '.' || c == '-' || c == '+' || c == '/';
    }

    private void standardHeaders(boolean closed) {
        if (cpp) {
            for (String h : CppStdLibrary.CPP_HEADERS) header(h, closed, '>', T_LIBRARY, "<" + h + ">");
        }
        for (String h : CppStdLibrary.C_HEADERS) {
            header(h, closed, '>', cpp ? T_LIBRARY - 60 : T_LIBRARY, "<" + h + ">");
        }
    }

    private void header(String name, boolean closed, char close, int tier, String asIncluded) {
        Candidate c = new Candidate(Candidate.Kind.HEADER, name);
        c.insertText = closed ? name : name + close;
        c.tier = isIncluded(asIncluded) ? T_PRESENT : tier;
        offer(c, "H:" + name);
    }

    private boolean isIncluded(String asIncluded) {
        if (asIncluded.startsWith("<")) return systemIncludes.contains(asIncluded);
        return quotedIncludes.contains(asIncluded.substring(1, asIncluded.length() - 1));
    }

    private void listHeaders(File dir, String dirPath, boolean system, boolean closed, char close, int tier) {
        if (!dir.isDirectory()) return;
        String self = world.currentFile == null ? null : world.currentFile.getAbsolutePath();
        for (CppWorld.DirEntry entry : CppWorld.list(dir)) {
            String name = entry.name;
            if (name.startsWith(".") || (system && name.startsWith("_"))) continue;
            if (entry.directory) {
                Candidate c = new Candidate(Candidate.Kind.HEADER, name);
                c.tail = "/";
                c.insertText = name + "/";
                c.reopen = true;
                c.typeText = "directory";
                c.tier = tier - 20;
                offer(c, "H:" + name + "/");
                continue;
            }
            boolean header = CppWorld.isHeaderName(name)
                    || (cpp && system && CppWorld.extension(name).isEmpty());
            if (!header) continue;
            if (self != null && new File(dir, name).getAbsolutePath().equals(self)) continue;
            String path = dirPath.isEmpty() ? name : dirPath + "/" + name;
            header(name, closed, close, tier, system ? "<" + path + ">" : "\"" + path + "\"");
        }
    }

    /** {@code #include |}: headers with their brackets, to be written whole. */
    private void bareHeaders() {
        List<String> names = new ArrayList<>();
        if (cpp) names.addAll(Arrays.asList(CppStdLibrary.CPP_HEADERS));
        names.addAll(Arrays.asList(CppStdLibrary.C_HEADERS));
        for (String h : names) {
            Candidate c = new Candidate(Candidate.Kind.HEADER, h);
            c.qualifier = "<";
            c.tail = ">";
            c.insertText = "<" + h + ">";
            boolean cInCpp = cpp && h.endsWith(".h");
            c.tier = isIncluded("<" + h + ">") ? T_PRESENT : cInCpp ? T_LIBRARY - 60 : T_LIBRARY;
            offer(c, "H:<" + h + ">");
        }
        for (File root : world.quoteRoots()) {
            if (!root.isDirectory()) continue;
            for (CppWorld.DirEntry entry : CppWorld.list(root)) {
                if (entry.directory || !CppWorld.isHeaderName(entry.name)) continue;
                File f = new File(root, entry.name);
                if (world.currentFile != null && f.getAbsolutePath().equals(world.currentFile.getAbsolutePath())) {
                    continue;
                }
                String path = world.includePathTo(f);
                Candidate c = new Candidate(Candidate.Kind.HEADER, entry.name);
                c.qualifier = "\"";
                c.tail = "\"";
                c.insertText = "\"" + path + "\"";
                c.tier = quotedIncludes.contains(path) ? T_PRESENT : T_BUFFER;
                offer(c, "H:\"" + path + "\"");
            }
        }
    }

    // ── Matching and ranking ────────────────────────────────────────────────

    private boolean offer(Candidate c, String key) {
        CamelHumpMatcher.Match match = matcher.match(c.name);
        if (match == null) return false;
        c.match = match;
        Candidate existing = found.get(key);
        if (existing != null && existing.tier + existing.bonus >= c.tier + c.bonus) return false;
        found.put(key, c);
        return true;
    }

    private List<Candidate> rank() {
        List<Candidate> all = new ArrayList<>(found.values());
        for (Candidate c : all) {
            // Letter case typed exactly is a stronger signal than case ignored.
            if (!prefix.isEmpty() && c.name.startsWith(prefix)) c.bonus += 40;
            if (c.tier != T_PRESENT) c.bonus += UsageStats.boostOf(language, c);
        }
        Collections.sort(all, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                int byBucket = bucket(b) - bucket(a);
                if (byBucket != 0) return byBucket;
                int byScore = (b.tier + b.bonus) - (a.tier + a.bonus);
                if (byScore != 0) return byScore;
                int qa = a.match == null ? 0 : a.match.quality;
                int qb = b.match == null ? 0 : b.match.quality;
                if (qa != qb) return qb - qa;
                if (a.depth != b.depth) return a.depth - b.depth;
                int byName = a.name.compareToIgnoreCase(b.name);
                if (byName != 0) return byName;
                int byTail = a.tail.length() - b.tail.length();
                return byTail != 0 ? byTail : a.tail.compareTo(b.tail);
            }
        });
        return all.size() > LIMIT ? new ArrayList<>(all.subList(0, LIMIT)) : all;
    }

    /**
     * 3: the name is exactly what was typed; 2: it starts with it; 0: it only
     * contains it; -1: a header that is included already.
     */
    private int bucket(Candidate c) {
        if (c.tier == T_PRESENT) return -1;
        if (prefix.isEmpty() || c.match == null) return 2;
        if (matcher.isExact(c.name) && c.qualifier.isEmpty()) return 3;
        return c.match.fromStart ? 2 : 0;
    }
}
