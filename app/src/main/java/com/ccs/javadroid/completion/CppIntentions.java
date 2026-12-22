package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.CppCompletionEngine.Meaning;
import com.ccs.javadroid.completion.CppLexer.Token;
import com.ccs.javadroid.completion.Intentions.Intention;
import com.ccs.javadroid.completion.Intentions.Kind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What Alt+Enter offers in a C or C++ file: the include a name needs, a
 * function that is called but not there, the definition of one that is only
 * declared, a try around a statement. The C++ side of {@link Intentions}.
 */
final class CppIntentions {

    private static final String INDENT = "    ";
    private static final int MAX_CHOICES = 3;
    /** How many names of a line are looked up when the one under the caret is known. */
    private static final int MAX_NAMES = 8;

    private final CharSequence source;
    private final int selStart;
    private final int selEnd;
    private final CppWorld world;
    /** Definitions do not go into a header: every file that includes it would have one. */
    private final boolean header;
    private final List<Token> t;
    private final CppSourceParser p;
    private final List<Intention> out = new ArrayList<>();

    private CppIntentions(CharSequence source, int selStart, int selEnd, CppWorld world, boolean header) {
        this.source = source;
        this.selStart = Math.max(0, Math.min(Math.min(selStart, selEnd), source.length()));
        this.selEnd = Math.max(this.selStart, Math.min(Math.max(selStart, selEnd), source.length()));
        this.world = world;
        this.header = header;
        t = CppLexer.lex(source).tokens;
        p = new CppSourceParser(t);
    }

    @NonNull
    static List<Intention> at(@NonNull CharSequence source, int selStart, int selEnd, @NonNull CppWorld world,
                              boolean header) {
        CppIntentions run = new CppIntentions(source, selStart, selEnd, world, header);
        for (Runnable idea : Arrays.<Runnable>asList(run::names, run::define, run::surroundWithTryCatch)) {
            try {
                idea.run();
            } catch (RuntimeException unfinished) {
                // Nothing to offer here.
            }
        }
        return run.out;
    }

    private void add(Kind kind, String subject, List<ImportInserter.Edit> edits, int caret) {
        Intentions.sort(edits);
        out.add(new Intention(kind, subject, edits, caret < 0 ? Intentions.shifted(selStart, edits) : caret,
                null, null));
    }

    // ── A name that is not known here ───────────────────────────────────────

    private void names() {
        if (selStart != selEnd) return;
        int under = -1;
        for (int i = 0; i < t.size() && t.get(i).start <= selStart; i++) {
            if (t.get(i).isName() && t.get(i).end >= selStart) under = i;
        }
        if (under >= 0 && aboutName(under, true)) return;
        int left = MAX_NAMES;
        for (int i = firstFrom(lineStart(selStart)); i < t.size() && t.get(i).start < lineEnd(selStart) && left > 0; i++) {
            if (i == under || !t.get(i).isName()) continue;
            left--;
            if (aboutName(i, false)) return;
        }
    }

    private boolean aboutName(int k, boolean underCaret) {
        Token name = t.get(k);
        CppCompletionEngine engine = CppCompletionEngine.analysis(source, name.end, world);
        if (engine.typer() == null || engine.namesLocal() && !p.is(k - 1, "::")) return false;
        List<Meaning> meanings = engine.meanings();
        for (Meaning m : meanings) {
            if (m.include == null && m.qualifier.isEmpty()) return false;
        }
        Set<String> offered = new HashSet<>();
        for (Meaning m : meanings) {
            if (offered.size() == MAX_CHOICES) break;
            if (!offered.add(m.include + " " + m.qualifier)) continue;
            List<ImportInserter.Edit> edits = new ArrayList<>();
            if (!m.qualifier.isEmpty()) edits.add(new ImportInserter.Edit(name.start, m.qualifier));
            if (m.include != null) {
                edits.add(CppIncludeInserter.edit(source, m.include));
                add(Kind.ADD_INCLUDE, bracketed(m.include), edits, -1);
            } else {
                add(Kind.REPLACE_WITH, m.qualifier + name.text, edits, -1);
            }
        }
        if (!meanings.isEmpty()) return true;
        return underCaret && createFunction(k, engine);
    }

    private static String bracketed(String include) {
        return include.startsWith("<") || include.startsWith("\"") ? include : "<" + include + ">";
    }

    /** A header that cannot be read may well declare what looks unknown. */
    private boolean allIncludesKnown(CppUnit buffer) {
        Set<String> standard = new HashSet<>();
        for (String[] names : new String[][] {CppStdLibrary.C_HEADERS, CppStdLibrary.CPP_HEADERS}) {
            standard.addAll(Arrays.asList(names));
        }
        for (CppUnit.Include include : buffer.includes) {
            if (include.isSystem() ? !standard.contains(include.path()) && world.resolveSystem(include.path()) == null
                    : world.resolveQuoted(include.path(), world.currentDir()) == null) return false;
        }
        return true;
    }

    private boolean createFunction(int k, CppCompletionEngine engine) {
        if (!p.is(k + 1, "(") || p.match[k + 1] < 0 || k == 0) return false;
        Token prev = t.get(k - 1);
        // A member of something, or the name of a variable that is being declared.
        if (prev.is(".") || prev.is("->") || prev.is("::") || prev.is("~") || prev.is(">") || prev.is("*") || prev.is("&")
                || prev.isName() || prev.is("new") || prev.kind == CppLexer.DIRECTIVE) return false;
        if (prev.kind == CppLexer.IDENT && !prev.is("return") && !prev.is("else") && !prev.is("do")
                && !prev.is("throw")) return false;
        CppUnit.Region around = engine.function();
        CppTyper typer = engine.typer();
        if (around == null || typer == null || !allIncludesKnown(engine.buffer())) return false;

        String name = t.get(k).text;
        StringBuilder parameters = new StringBuilder();
        int close = p.match[k + 1];
        int from = k + 2;
        Set<String> used = new HashSet<>();
        for (int i = k + 2, count = 1; i <= close; i++) {
            if (i < close && p.match[i] > i) {
                i = p.match[i];
                continue;
            }
            if (i < close && !t.get(i).is(",") || i == from) continue;
            CppTyper.Typed typed = typer.typeOf(from, i);
            String type = typed == null || typed.isTypeName || typed.callable() ? "" : typer.display(typed);
            if (type.isEmpty() || type.startsWith("auto")) type = "int";
            String parameter = i == from + 1 && t.get(from).isName() ? t.get(from).text : "arg" + count;
            if (!used.add(parameter)) used.add(parameter = "arg" + count);
            if (parameters.length() > 0) parameters.append(", ");
            parameters.append(type).append(' ').append(parameter);
            count++;
            from = i + 1;
        }
        if (parameters.length() == 0 && !world.cpp) parameters.append("void");

        int at = declarationStart(around.openToken);
        String indent = indentAt(at);
        String returns = wanted(k, close, engine);
        String head = indent + returns + " " + name + "(" + parameters + ") {\n"
                + indent + INDENT;
        String text = head + valueFor(returns) + "\n" + indent + "}\n\n";
        List<ImportInserter.Edit> edits = new ArrayList<>();
        edits.add(new ImportInserter.Edit(at, text));
        add(Kind.CREATE_FUNCTION, name, edits, at + head.length());
        return true;
    }

    /** The type a call has to have where it stands. */
    private String wanted(int k, int close, CppCompletionEngine engine) {
        String bool = world.cpp ? "bool" : "int";
        Token prev = t.get(k - 1);
        if (prev.is("return")) {
            CppSymbol fn = engine.function() == null ? null : engine.function().symbol;
            return fn == null || fn.type == null || fn.type.isAuto() ? "int" : fn.type.display();
        }
        if (prev.is(";") || prev.is("{") || prev.is("}") || prev.is("else") || prev.is(")")) {
            return p.is(close + 1, ";") ? "void" : "int";
        }
        if (prev.is("!") || prev.is("&&") || prev.is("||")
                || prev.is("(") && (p.is(k - 2, "if") || p.is(k - 2, "while")) && p.is(close + 1, ")")) return bool;
        if (prev.is("=") && p.isName(k - 2)) {
            int first = k - 2;
            while (first > 0 && !t.get(first - 1).is(";") && !t.get(first - 1).is("{") && !t.get(first - 1).is("}")
                    && !t.get(first - 1).is("(") && t.get(first - 1).kind != CppLexer.DIRECTIVE) first--;
            if (first == k - 2) {
                CppTyper.Typed variable = engine.typer().typeOf(first, first + 1);
                String type = engine.typer().display(variable);
                return type.isEmpty() ? "int" : type.replace("&", "");
            }
            int end = t.get(k - 2).start;
            String type = source.subSequence(t.get(first).start, end).toString().trim()
                    .replaceAll("^(?:(?:static|const|constexpr)\\s+)+", "").replaceAll("\\s*&+$", "");
            return type.isEmpty() || type.contains("auto") ? "int" : type;
        }
        return "int";
    }

    private String valueFor(String type) {
        if (type.equals("void")) return "";
        if (type.equals("bool")) return "return false;";
        return world.cpp ? "return {};" : type.endsWith("*") ? "return NULL;" : "return 0;";
    }

    /** Where the declaration that owns the brace at token {@code open} begins, the comment above it included. */
    private int declarationStart(int open) {
        int i = open;
        while (i > 0) {
            Token before = t.get(i - 1);
            if (before.is(";") || before.is("{") || before.kind == CppLexer.DIRECTIVE) break;
            if (before.is(":") && i > 1 && (p.is(i - 2, "public") || p.is(i - 2, "private") || p.is(i - 2, "protected"))) break;
            if (before.is("}") && !t.get(i).is(",") && !t.get(i).is("{")) break;
            i = p.match[i - 1] >= 0 && p.match[i - 1] < i - 1 ? p.match[i - 1] : i - 1;
        }
        int start = lineStart(t.get(i).start);
        int limit = i == 0 ? 0 : t.get(i - 1).end;
        List<CppLexer.Comment> comments = CppLexer.lex(source).comments;
        for (int c = comments.size() - 1; c >= 0; c--) {
            CppLexer.Comment comment = comments.get(c);
            if (comment.start >= start || comment.start < limit) continue;
            // Nothing but one line break between them, and nothing before it on its line.
            if (!blank(comment.end, start) || count(comment.end, start) > 1) break;
            if (!blank(lineStart(comment.start), comment.start)) break;
            start = lineStart(comment.start);
        }
        return start;
    }

    // ── A function that is only declared ────────────────────────────────────

    private void define() {
        if (header || selStart != selEnd) return;
        CppUnit buffer = new CppSourceParser(t).parseUnit();
        CppUnit.Region body = buffer.regionAt(selStart, CppUnit.Region.Kind.CLASS);
        if (buffer.regionAt(selStart, CppUnit.Region.Kind.FUNCTION) != null) return;
        List<CppSymbol> declared = body == null || body.symbol == null ? buffer.symbols : body.symbol.members;
        for (CppSymbol fn : declared) {
            if (fn.kind != CppSymbol.Kind.FUNCTION || fn.bodyStart >= 0 || fn.isOperator()
                    || fn.offset < lineStart(selStart) || fn.offset > lineEnd(selStart)) continue;
            if (!fn.templateParams.isEmpty() || body != null && !body.symbol.templateParams.isEmpty()) return;
            int name = firstFrom(fn.offset);
            int open = name;
            while (open < t.size() && !t.get(open).is("(")) open++;
            if (open >= t.size() || p.match[open] < 0) return;
            StringBuilder after = new StringBuilder();
            for (int i = p.match[open] + 1; i < t.size() && !t.get(i).is(";"); i++) {
                // "= 0", "= default", or something this does not understand.
                if (t.get(i).is("const") || t.get(i).is("noexcept")) after.append(' ').append(t.get(i).text);
                else if (!t.get(i).is("override") && !t.get(i).is("final")) return;
            }
            if (isDefined(fn, buffer)) return;
            write(fn, after.toString());
            return;
        }
    }

    private boolean isDefined(CppSymbol fn, CppUnit buffer) {
        List<CppUnit> units = new ArrayList<>(world.projectUnits());
        units.add(buffer);
        for (CppUnit unit : units) {
            for (CppUnit.Region r : unit.regions) {
                if (r.kind == CppUnit.Region.Kind.FUNCTION && r.symbol != null
                        && r.symbol.params.size() == fn.params.size()
                        && r.symbol.qualifiedName().equals(fn.qualifiedName())) return true;
            }
        }
        return false;
    }

    private void write(CppSymbol fn, String after) {
        String returns = fn.type == null ? "" : fn.type.display();
        String list = fn.signature();
        if (list.equals("()") && !world.cpp) list = "(void)";
        String text = trimmedEnd() == 0 ? "" : "\n\n";
        String head = text + returns + (returns.isEmpty() ? "" : " ") + fn.qualifiedName()
                + list + after + " {\n" + INDENT;
        int at = trimmedEnd();
        List<ImportInserter.Edit> edits = new ArrayList<>();
        edits.add(new ImportInserter.Edit(at, source.length() - at,
                head + (returns.isEmpty() ? "" : valueFor(returns)) + "\n}\n"));
        add(Kind.DEFINE_FUNCTION, fn.name, edits, at + head.length());
    }

    private int trimmedEnd() {
        int end = source.length();
        while (end > 0 && Character.isWhitespace(source.charAt(end - 1))) end--;
        return end;
    }

    // ── try … catch ─────────────────────────────────────────────────────────

    private void surroundWithTryCatch() {
        if (!world.cpp) return;
        int first = firstFrom(lineStart(selStart));
        int last = firstFrom(lineEnd(selEnd > selStart && source.charAt(selEnd - 1) == '\n' ? selEnd - 1 : selEnd)) - 1;
        if (first >= t.size() || last < first) return;
        CppUnit buffer = new CppSourceParser(t).parseUnit();
        CppUnit.Region around = buffer.regionAt(t.get(first).start, CppUnit.Region.Kind.FUNCTION);
        CppUnit.Region inner = buffer.regionAt(t.get(first).start);
        if (around == null || inner != around || t.get(last).end > around.end) return;
        if (!p.is(last, ";") && !p.is(last, "}")) return;
        // Whole statements only: what they open they close, and nothing before them is unfinished.
        for (int i = first; i <= last; i++) {
            if (t.get(i).kind == CppLexer.DIRECTIVE || t.get(i).is("case") || t.get(i).is("default")) return;
            if (p.match[i] >= 0 && (p.match[i] < first || p.match[i] > last)) return;
        }
        Token before = first == 0 ? null : t.get(first - 1);
        if (before == null || !before.is(";") && !before.is("{") && !before.is("}")) return;
        if (p.is(first, "else") || p.is(first, "catch") || p.is(first, "while") && before.is("}")
                || p.is(last + 1, "else") || p.is(last + 1, "catch")) return;
        // A variable declared here would no longer be seen below.
        CppCompletionEngine engine = CppCompletionEngine.analysis(source, t.get(last).end, world);
        for (int i = first + 1; i < last; i++) {
            if (!t.get(i).isName() || !p.is(i + 1, "=") && !p.is(i + 1, ";") && !p.is(i + 1, "(") && !p.is(i + 1, "{")) continue;
            Token type = t.get(i - 1);
            boolean declares = type.isName() || type.is("auto") || type.is(">") || type.is("*") || type.is("&")
                    || type.kind == CppLexer.IDENT && !type.is("return") && !type.is("new") && !type.is("delete");
            if (declares && usedAfter(t.get(i).text, last, engine)) return;
        }

        int from = lineStart(t.get(first).start);
        int to = lineEnd(t.get(last).end);
        String indent = indentAt(from);
        StringBuilder text = new StringBuilder(indent).append("try {\n");
        for (String line : source.subSequence(from, to).toString().split("\n", -1)) {
            text.append(line.trim().isEmpty() ? "" : INDENT).append(line).append('\n');
        }
        text.append(indent).append("} catch (const std::exception& e) {\n").append(indent).append(INDENT);
        int caret = text.length();
        text.append("std::cerr << e.what() << std::endl;\n").append(indent).append('}');
        List<ImportInserter.Edit> edits = new ArrayList<>();
        edits.add(new ImportInserter.Edit(from, to - from, text.toString()));
        if (CppIncludeInserter.needed(source, "<iostream>")) edits.add(CppIncludeInserter.edit(source, "<iostream>"));
        add(Kind.SURROUND_TRY_CATCH, "", edits, Intentions.shifted(from, edits) + caret);
    }

    private boolean usedAfter(String name, int last, CppCompletionEngine engine) {
        int end = engine.function() == null ? Integer.MAX_VALUE : engine.function().end;
        for (int i = last + 1; i < t.size() && t.get(i).start < end; i++) if (t.get(i).is(name)) return true;
        return false;
    }

    // ── Lines ───────────────────────────────────────────────────────────────

    /** Index of the first token that starts at or after an offset. */
    private int firstFrom(int offset) {
        int i = 0;
        while (i < t.size() && t.get(i).start < offset) i++;
        return i;
    }

    private int lineStart(int offset) {
        int i = offset;
        while (i > 0 && source.charAt(i - 1) != '\n') i--;
        return i;
    }

    private int lineEnd(int offset) {
        int i = offset;
        while (i < source.length() && source.charAt(i) != '\n') i++;
        return i;
    }

    @NonNull
    private String indentAt(int lineStart) {
        int i = lineStart;
        while (i < source.length() && (source.charAt(i) == ' ' || source.charAt(i) == '\t')) i++;
        return source.subSequence(lineStart, i).toString();
    }

    private boolean blank(int from, int to) {
        for (int i = from; i < to; i++) if (!Character.isWhitespace(source.charAt(i))) return false;
        return true;
    }

    private int count(int from, int to) {
        int lines = 0;
        for (int i = from; i < to; i++) if (source.charAt(i) == '\n') lines++;
        return lines;
    }
}
