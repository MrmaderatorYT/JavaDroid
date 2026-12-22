package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.util.languages.ast.JavaToken;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What can be done about the code at the caret: the list Alt+Enter opens.
 *
 * <p>Each entry is a finished change, worked out before it is offered — the
 * import to add for a class that is not imported, the method, field or class
 * to create for a name that does not exist yet, the stubs a class still owes
 * the interfaces it implements, a try/catch around the current statement.
 * Nothing is offered that cannot be carried out.</p>
 *
 * <p>Like the rest of this package it reads the source as it stands, half
 * written or not, and it would rather offer nothing than something wrong: a
 * name is only called unknown when the language's own lookup rules do not
 * find it.</p>
 */
public final class Intentions {

    public enum Kind {
        /** {@link Intention#subject} is the class's qualified name; in Kotlin also a function's or a property's. */
        IMPORT_CLASS,
        /** {@link Intention#subject} is the method's name. */
        CREATE_METHOD,
        /** {@link Intention#subject} is the field's name. */
        CREATE_FIELD,
        /** {@link Intention#subject} is the class's simple name; the change is a new file. */
        CREATE_CLASS,
        /** {@link Intention#subject} is how many methods will be added. */
        IMPLEMENT_METHODS,
        SURROUND_TRY_CATCH,
        /** {@link Intention#subject} is the name imported. */
        REMOVE_IMPORT,
        /** {@link Intention#subject} is how many imports will go. */
        REMOVE_UNUSED_IMPORTS,
        /** {@link Intention#subject} is the field's or the property's name. */
        REMOVE_FIELD,
        USE_EQUALS,
        SIMPLIFY_CONDITION,
        /** {@link Intention#subject} is what the exception is called now. */
        RENAME_TO_IGNORED,
        TRIM_LINE,
        /** C and C++. {@link Intention#subject} is the header, brackets or quotes included. */
        ADD_INCLUDE,
        /** C and C++. {@link Intention#subject} is the function's name. */
        DEFINE_FUNCTION,
        /** {@link Intention#subject} is what will stand there. */
        REPLACE_WITH,
        /** Kotlin. {@link Intention#subject} is the variable's name. */
        MAKE_VAL,
        /** Kotlin. {@link Intention#subject} is the function's name. */
        CREATE_FUNCTION,
        /** Kotlin. {@link Intention#subject} is the property's name. */
        CREATE_PROPERTY,
        /** Kotlin. {@link Intention#subject} is how many members will be added. */
        IMPLEMENT_MEMBERS,
        /** Kotlin. {@link Intention#subject} is how many branches will be added. */
        ADD_WHEN_BRANCHES
    }

    /** One change that can be applied to the file. */
    public static final class Intention {
        @NonNull public final Kind kind;
        @NonNull public final String subject;
        /** Changes to this file, last first, so applying one does not move the next. */
        @NonNull final List<ImportInserter.Edit> edits;
        /** Where the caret belongs once the edits are applied. */
        public final int caret;
        /** A file to create beside this one, or null. */
        @Nullable public final String newFileName;
        @Nullable public final String newFileContent;

        Intention(Kind kind, String subject, List<ImportInserter.Edit> edits, int caret,
                  @Nullable String newFileName, @Nullable String newFileContent) {
            this.kind = kind;
            this.subject = subject;
            this.edits = edits;
            this.caret = caret;
            this.newFileName = newFileName;
            this.newFileContent = newFileContent;
        }

        /**
         * A change to parts of the file.
         *
         * @param ranges from where to where, in order; each is replaced by {@code text}
         */
        @NonNull
        public static Intention change(@NonNull Kind kind, @NonNull String subject, @NonNull int[][] ranges,
                                       @NonNull String text, int caret) {
            List<ImportInserter.Edit> edits = new ArrayList<>(ranges.length);
            for (int i = ranges.length - 1; i >= 0; i--) {
                edits.add(new ImportInserter.Edit(ranges[i][0], ranges[i][1] - ranges[i][0], text));
            }
            return new Intention(kind, subject, edits, caret, null, null);
        }

        /** The file's text with the change made. */
        @NonNull
        public String applyTo(@NonNull CharSequence source) {
            StringBuilder out = new StringBuilder(source);
            for (ImportInserter.Edit e : edits) out.replace(e.offset, e.offset + e.remove, e.text);
            return out.toString();
        }
    }

    private static final String INDENT = "    ";
    private static final int MAX_IMPORTS = 5;

    private final CharSequence source;
    private final int selStart;
    private final int selEnd;
    @Nullable private final ProjectIndex project;
    @Nullable private final List<JarIndex> jars;
    private final boolean platformIndexed;
    @Nullable private final ClassLoader loader;

    private List<JavaToken> t = Collections.emptyList();
    private SourceParser.ParsedFile file;
    private TypeEnvironment env;
    private final List<Intention> out = new ArrayList<>();

    private Intentions(CharSequence source, int selStart, int selEnd, @Nullable ProjectIndex project,
                       @Nullable List<JarIndex> jars, boolean platformIndexed,
                       @Nullable ClassLoader loader) {
        this.source = source;
        this.selStart = Math.max(0, Math.min(Math.min(selStart, selEnd), source.length()));
        this.selEnd = Math.max(this.selStart, Math.min(Math.max(selStart, selEnd), source.length()));
        this.project = project;
        this.jars = jars;
        this.platformIndexed = platformIndexed;
        this.loader = loader;
    }

    /** What can be done at the caret, knowing only the source itself and the running JVM. */
    @NonNull
    public static List<Intention> at(@NonNull CharSequence source, int caret) {
        return at(source, caret, caret, null, null, false, null);
    }

    /**
     * @param selStart the caret, or where the selection starts
     * @param selEnd   the caret, or where the selection ends
     */
    @NonNull
    static List<Intention> at(@NonNull CharSequence source, int selStart, int selEnd,
                              @Nullable ProjectIndex project, @Nullable List<JarIndex> jars,
                              boolean platformIndexed, @Nullable ClassLoader loader) {
        Intentions run = new Intentions(source, selStart, selEnd, project, jars, platformIndexed, loader);
        try {
            run.collect();
        } catch (RuntimeException unfinished) {
            // Whatever was worked out before the code stopped making sense still stands.
        }
        return run.out;
    }

    private void collect() {
        t = Tokens.code(source);
        file = SourceParser.parse(t);
        env = new TypeEnvironment(file, project, jars, loader);
        env.platformIndexed = platformIndexed;

        int under = identifierAt(selStart);
        boolean named = false;
        if (selStart == selEnd) {
            if (under >= 0) named = aboutName(under, true);
            if (!named) {
                // Nothing to say about the word under the caret: the line may
                // still hold a class that wants importing.
                for (int i = firstTokenFrom(lineStart(selStart)); i >= 0 && i < t.size()
                        && t.get(i).start < lineEnd(selStart); i++) {
                    if (i != under && t.get(i).isIdentifier() && aboutName(i, false)) break;
                }
            }
        }
        implementMethods();
        surroundWithTryCatch();
    }

    // ── A name nothing declares ─────────────────────────────────────────────

    /**
     * Offers what can be done about the identifier at token {@code k}.
     *
     * @param underCaret the caret is on it, so creating what it names is on offer too;
     *                   otherwise only a missing import is
     * @return whether anything was offered
     */
    private boolean aboutName(int k, boolean underCaret) {
        JavaToken id = t.get(k);
        String name = id.text;
        JavaToken prev = k > 0 ? t.get(k - 1) : null;
        JavaToken next = k + 1 < t.size() ? t.get(k + 1) : null;
        if (prev != null && (prev.is(".") || prev.is("::"))) return false;   // someone else's member
        if (insideImportOrPackage(k)) return false;
        if (prev != null && declaresType(prev)) return false;               // class Name
        if (next != null && next.is("->")) return false;                     // a lambda's parameter

        CaretContext ctx = CaretContext.analyze(source, id.end);
        if (ctx.kind == CaretContext.Kind.NONE || ctx.tokens.size() != t.size()) return false;
        ExpressionTyper typer = new ExpressionTyper(env, ctx);

        boolean call = next != null && next.is("(");
        boolean constructed = prev != null && prev.isKeyword("new");
        if (call && !constructed) {
            if (!underCaret || !ParameterInfo.isCall(t, k + 1)) return false;
            if (ctx.enclosing.isEmpty() || typer.findInEnclosing(name, 0) != null) return false;
            if (staticallyImported(name)) return false;
            return createMethod(k, ctx, typer);
        }

        if (ctx.variable(name) != null || typer.findInEnclosing(name, -1) != null
                || staticallyImported(name)) {
            return false;
        }
        boolean typeLike = Character.isUpperCase(name.charAt(0));
        if (typeLike || constructed) {
            if (name.length() == 1 || isTypeParameter(name, ctx)) return false;
            TypeEnvironment.Scope scope = env.bufferScope(ctx.innermostTypeName());
            if (env.resolveAsWritten(name, scope) != null) return false;
            boolean offered = importClass(name);
            // An ALL_CAPS word is a constant somebody forgot, not a class to create.
            if (underCaret && !name.equals(name.toUpperCase())) {
                createClass(name, prev != null && prev.isKeyword("implements"));
                offered = true;
            }
            return offered;
        }

        if (!underCaret || ctx.enclosing.isEmpty()) return false;
        if (prev != null && declaresVariable(prev)) return false;           // int name
        if (next != null && next.is(".") && looksLikePackage(k)) return false;
        if (next != null && next.is(":") && (prev == null || !prev.is("?"))) return false; // a label
        return createField(k, ctx, typer);
    }

    private boolean importClass(String simpleName) {
        List<String> candidates = env.qualifiedNamesOf(simpleName);
        if (candidates.isEmpty()) return false;
        final List<String> order = new ArrayList<>(candidates);
        Collections.sort(candidates, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                int byRank = rank(a) - rank(b);
                // Within a rank the index's own order stands: the project's classes come first.
                return byRank != 0 ? byRank : order.indexOf(a) - order.indexOf(b);
            }
        });
        boolean any = false;
        for (String qualifiedName : candidates) {
            if (ImportInserter.plan(source, qualifiedName) != ImportInserter.Plan.ADD) continue;
            ImportInserter.Edit edit = ImportInserter.edit(source, qualifiedName);
            List<ImportInserter.Edit> edits = Collections.singletonList(edit);
            out.add(new Intention(Kind.IMPORT_CLASS, qualifiedName, edits, shifted(selStart, edits),
                    null, null));
            any = true;
            if (out.size() >= MAX_IMPORTS) break;
        }
        return any;
    }

    /** Lower is likelier to be the class that was meant. */
    private int rank(String qualifiedName) {
        return project != null && project.find(qualifiedName) != null ? 0 : libraryRank(qualifiedName);
    }

    /** The same for a class that is not the project's own. */
    static int libraryRank(String qualifiedName) {
        if (KnownClasses.isCommon(qualifiedName)) return 1;
        if (qualifiedName.startsWith("java.util.") || qualifiedName.startsWith("java.io.")) return 2;
        if (qualifiedName.startsWith("android.") || qualifiedName.startsWith("androidx.")) return 3;
        if (qualifiedName.startsWith("java.") || qualifiedName.startsWith("javax.")) return 4;
        // Implementation packages share many names with the public ones.
        return qualifiedName.contains(".internal.") || qualifiedName.startsWith("sun.")
                || qualifiedName.startsWith("com.sun.") ? 9 : 5;
    }

    private void createClass(String name, boolean asInterface) {
        StringBuilder content = new StringBuilder();
        if (!file.packageName.isEmpty()) content.append("package ").append(file.packageName).append(";\n\n");
        content.append("public ").append(asInterface ? "interface " : "class ").append(name).append(" {\n}\n");
        out.add(new Intention(Kind.CREATE_CLASS, name, Collections.<ImportInserter.Edit>emptyList(),
                selStart, name + ".java", content.toString()));
    }

    private boolean createMethod(int k, CaretContext ctx, ExpressionTyper typer) {
        ClassSite site = enclosingClass(k);
        if (site == null) return false;
        String name = t.get(k).text;
        int open = k + 1;
        int close = Tokens.skipBalanced(t, open) - 1;
        if (close <= open || !t.get(close).is(")")) return false;       // the call is not finished

        StringBuilder params = new StringBuilder();
        Set<String> used = new HashSet<>();
        int index = 0;
        for (int[] arg : arguments(open, close)) {
            ExpressionTyper.Typed typed = typer.typeOf(arg[0], arg[1]);
            String type = typed == null || typed.type == null || typed.staticReference
                    ? "Object" : Types.display(typed.type);
            if (type.equals("null") || type.isEmpty()) type = "Object";
            String paramName = null;
            if (arg[1] - arg[0] == 1 && t.get(arg[0]).isIdentifier()) paramName = t.get(arg[0]).text;
            if (paramName == null) {
                List<String> ideas = NameSuggester.suggest(type);
                paramName = ideas.isEmpty() ? "p" + index : ideas.get(0);
            }
            while (!used.add(paramName)) paramName = paramName + (index + 1);
            if (index++ > 0) params.append(", ");
            params.append(type).append(' ').append(paramName);
        }

        String returns = expectedType(k, close, ctx, typer);
        StringBuilder body = new StringBuilder("private ");
        if (ctx.staticContext) body.append("static ");
        body.append(returns).append(' ').append(name).append('(').append(params).append(") {\n");
        String result = defaultValue(returns);
        if (result != null) body.append(INDENT).append("return ").append(result).append(";\n");
        body.append('}');

        List<ImportInserter.Edit> edits = Collections.singletonList(site.memberAtEnd(body.toString()));
        out.add(new Intention(Kind.CREATE_METHOD, name, edits, shifted(selStart, edits), null, null));
        return true;
    }

    private boolean createField(int k, CaretContext ctx, ExpressionTyper typer) {
        ClassSite site = enclosingClass(k);
        if (site == null) return false;
        String name = t.get(k).text;
        String type = "Object";
        if (Tokens.is(t, k + 1, "=")) {
            int end = k + 2;
            while (end < t.size() && !t.get(end).is(";")) {
                JavaToken tok = t.get(end);
                end = tok.is("(") || tok.is("[") || tok.is("{") ? Tokens.skipBalanced(t, end) : end + 1;
            }
            ExpressionTyper.Typed typed = typer.typeOf(k + 2, Math.min(end, t.size()));
            if (typed != null && typed.type != null && !typed.staticReference) {
                type = Types.display(typed.type);
            }
        } else {
            String expected = expectedType(k, k, ctx, typer);
            if (!expected.equals("void")) type = expected;
        }
        String declaration = "private " + (ctx.staticContext ? "static " : "") + type + " " + name + ";";
        List<ImportInserter.Edit> edits = Collections.singletonList(site.memberAtStart(declaration));
        out.add(new Intention(Kind.CREATE_FIELD, name, edits, shifted(selStart, edits), null, null));
        return true;
    }

    /**
     * The type the code around an expression wants of it.
     *
     * @param first the expression's first token
     * @param last  its last token
     * @return a type as written in source; {@code void} when the value is thrown away
     */
    private String expectedType(int first, int last, CaretContext ctx, ExpressionTyper typer) {
        JavaToken before = first > 0 ? t.get(first - 1) : null;
        JavaToken after = last + 1 < t.size() ? t.get(last + 1) : null;
        if (before == null) return "Object";
        if ((before.is(";") || before.is("{") || before.is("}")) && after != null && after.is(";")) {
            return "void";
        }
        if (before.isKeyword("return") && ctx.methodReturnType != null
                && !ctx.methodReturnType.equals("void")) {
            return ctx.methodReturnType;
        }
        if (before.is("=") && first >= 2 && t.get(first - 2).isIdentifier()) {
            String target = t.get(first - 2).text;
            CaretContext.Variable variable = ctx.variable(target);
            String type = null;
            if (variable != null) {
                type = variable.type != null && !variable.type.equals("var") ? variable.type : null;
            } else {
                MemberCollector.Found field = typer.findInEnclosing(target, -1);
                if (field != null) type = Types.display(field.type);
            }
            if (type != null && !type.isEmpty()) return type;
        }
        if (before.is("(") && first >= 2 && (t.get(first - 2).isKeyword("if")
                || t.get(first - 2).isKeyword("while")) && after != null && after.is(")")) {
            return "boolean";
        }
        if (before.is("!") || before.is("&&") || before.is("||")) return "boolean";
        return "Object";
    }

    /** What a method of this type returns when it has nothing better; null for {@code void}. */
    @Nullable
    private static String defaultValue(String type) {
        switch (type) {
            case "void": return null;
            case "boolean": return "false";
            case "byte": case "short": case "int": case "long": case "char": case "float":
            case "double": return "0";
            default: return "null";
        }
    }

    /** The arguments between the parentheses, each as a token range. */
    private List<int[]> arguments(int open, int close) {
        List<int[]> args = new ArrayList<>();
        int from = open + 1;
        int i = from;
        while (i < close) {
            JavaToken tok = t.get(i);
            if (tok.is("(") || tok.is("[") || tok.is("{")) {
                i = Math.min(close, Tokens.skipBalanced(t, i));
                continue;
            }
            if (tok.is(",")) {
                args.add(new int[] {from, i});
                from = i + 1;
            }
            i++;
        }
        if (from < close) args.add(new int[] {from, close});
        return args;
    }

    // ── What a class still owes its interfaces ──────────────────────────────

    private void implementMethods() {
        int k = lastTokenBefore(selStart);
        ClassSite site = classAtHeader(k);
        if (site == null) site = enclosingClass(Math.max(0, k));
        if (site == null || site.kind.equals("interface")) return;
        TypeInfo self = site.type();
        if (self == null || java.lang.reflect.Modifier.isAbstract(self.modifiers)
                || self.kind == TypeInfo.Kind.INTERFACE || self.kind == TypeInfo.Kind.ANNOTATION) {
            return;
        }

        List<MemberCollector.Found> members = MemberCollector.collect(env, self.qualifiedName,
                TypeEnvironment.Scope.QUALIFIED);
        // Compared with type arguments filled in: compare(T, T) of a
        // Comparator<String> is implemented by compare(String, String).
        Set<String> implemented = new HashSet<>();
        for (MemberCollector.Found f : members) {
            if (f.member.isMethod() && !f.member.isAbstract()) implemented.add(signature(f));
        }

        StringBuilder body = new StringBuilder();
        Set<String> imports = new LinkedHashSet<>();
        int count = 0;
        for (MemberCollector.Found f : members) {
            TypeInfo.Member m = f.member;
            if (f.depth == 0 || !m.isMethod() || !m.isAbstract() || m.isStatic()) continue;
            if (f.owner.qualifiedName.equals("java.lang.Object") || declaredByObject(m)) continue;
            if (!implemented.add(signature(f))) continue;

            StringBuilder params = new StringBuilder();
            Set<String> used = new HashSet<>();
            for (int i = 0; i < f.paramTypes.size(); i++) {
                if (i > 0) params.append(", ");
                String type = Types.display(f.paramTypes.get(i));
                if (m.varargs && i == f.paramTypes.size() - 1 && type.endsWith("[]")) {
                    type = type.substring(0, type.length() - 2) + "...";
                }
                String paramName = i < m.paramNames.size() ? m.paramNames.get(i) : "";
                if (paramName.isEmpty()) {
                    List<String> ideas = NameSuggester.suggest(f.paramTypes.get(i));
                    paramName = ideas.isEmpty() ? "p" + i : ideas.get(0);
                }
                while (!used.add(paramName)) paramName = paramName + (i + 1);
                params.append(type).append(' ').append(paramName);
                namedClasses(f.paramTypes.get(i), f.owner, imports);
            }
            namedClasses(f.type, f.owner, imports);

            String returns = Types.display(f.type);
            boolean ofInterface = f.owner.kind == TypeInfo.Kind.INTERFACE;
            String visibility = ofInterface || m.isPublic() ? "public " : m.isProtected() ? "protected " : "";
            if (count++ > 0) body.append("\n\n");
            body.append("@Override\n").append(visibility).append(returns).append(' ').append(m.name)
                    .append('(').append(params).append(") {\n");
            String result = defaultValue(returns);
            if (result != null) body.append(INDENT).append("return ").append(result).append(";\n");
            body.append('}');
        }
        if (count == 0) return;

        List<ImportInserter.Edit> edits = new ArrayList<>();
        edits.add(site.memberAtEnd(body.toString()));
        for (String qualifiedName : imports) {
            if (ImportInserter.plan(source, qualifiedName) == ImportInserter.Plan.ADD) {
                edits.add(ImportInserter.edit(source, qualifiedName));
            }
        }
        sort(edits);
        out.add(new Intention(Kind.IMPLEMENT_METHODS, String.valueOf(count), edits,
                shifted(selStart, edits), null, null));
    }

    private static String signature(MemberCollector.Found f) {
        StringBuilder sb = new StringBuilder(f.member.name).append('(');
        for (String type : f.paramTypes) {
            sb.append(Types.simpleName(Types.erasure(type)));
            if (type.endsWith("[]")) sb.append("[]");
            sb.append(',');
        }
        return sb.toString();
    }

    /** equals, hashCode and toString: every class has them, whatever an interface says. */
    private static boolean declaredByObject(TypeInfo.Member m) {
        switch (m.name) {
            case "hashCode": case "toString": return m.paramTypes.isEmpty();
            case "equals": return m.paramTypes.size() == 1;
            default: return false;
        }
    }

    private static final Pattern DOTTED = Pattern.compile("[A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*");

    /** Adds the classes a type names that this file would have to import to say the same. */
    private void namedClasses(String type, TypeInfo owner, Set<String> into) {
        Matcher names = DOTTED.matcher(type);
        while (names.find()) {
            String written = names.group();
            if (Types.isPrimitive(written) || written.equals("void") || written.equals("extends")
                    || written.equals("super")) {
                continue;
            }
            TypeInfo named = written.indexOf('.') >= 0 ? env.findQualified(written)
                    : env.resolveAsWritten(written, TypeEnvironment.Scope.of(owner));
            if (named == null || named.packageName.isEmpty()) continue;
            if (named.packageName.equals("java.lang") || named.packageName.equals(file.packageName)) continue;
            into.add(named.qualifiedName);
        }
    }

    // ── try / catch ─────────────────────────────────────────────────────────

    private void surroundWithTryCatch() {
        int from = lineStart(selStart);
        int to = selEnd > selStart && selEnd == lineStart(selEnd) ? selEnd - 1 : lineEnd(selEnd);
        to = Math.max(to, lineEnd(selStart));

        int first = firstTokenFrom(from);
        if (first < 0 || t.get(first).start >= to) return;                 // a blank line
        // Take in whole statements: a call spread over lines, a block to its closing brace.
        int depth = 0;
        int last = first;
        for (int i = first; i < t.size() && t.get(i).kind != JavaToken.Kind.EOF; i++) {
            JavaToken tok = t.get(i);
            // Past the line's end only for as long as the statement is still open.
            if (tok.start >= to && depth <= 0 && (t.get(last).is(";") || t.get(last).is("}"))) break;
            if (i - first > 2000) return;
            if (tok.is("(") || tok.is("[") || tok.is("{")) depth++;
            else if (tok.is(")") || tok.is("]") || tok.is("}")) depth--;
            if (depth < 0) return;                                          // the range closes what it did not open
            last = i;
        }
        if (depth != 0) return;
        JavaToken head = t.get(first);
        JavaToken tail = t.get(last);
        if (!tail.is(";") && !tail.is("}")) return;                        // not a whole statement
        if (head.isKeyword("try") || head.isKeyword("else") || head.isKeyword("catch")
                || head.isKeyword("finally") || head.isKeyword("case") || head.isKeyword("default")
                || head.isKeyword("import") || head.isKeyword("package") || head.kind == JavaToken.Kind.AT) {
            return;
        }
        if (!insideCode(first)) return;
        to = lineEnd(tail.end);
        if (firstTokenFrom(tail.end) >= 0 && t.get(firstTokenFrom(tail.end)).start < to) return; // code follows on the line

        String indent = indentOf(from);
        CaretContext ctx = CaretContext.analyze(source, head.start);
        String caught = ctx.variable("e") == null ? "e" : "ex";

        StringBuilder text = new StringBuilder(indent).append("try {\n");
        int line = from;
        while (line <= to) {
            int end = lineEnd(line);
            if (end > line) text.append(INDENT);                           // blank lines stay blank
            text.append(source, line, end).append('\n');
            line = end + 1;
        }
        text.append(indent).append("} catch (Exception ").append(caught).append(") {\n");
        text.append(indent).append(INDENT).append(caught).append(".printStackTrace();");
        int caret = from + text.length();
        text.append('\n').append(indent).append('}');

        List<ImportInserter.Edit> edits = Collections.singletonList(
                new ImportInserter.Edit(from, to - from, text.toString()));
        out.add(new Intention(Kind.SURROUND_TRY_CATCH, "", edits, caret, null, null));
    }

    /** Whether the token sits in a method body or another block, not directly in a class. */
    private boolean insideCode(int k) {
        for (int i = k - 1; i >= 0; i--) {
            JavaToken tok = t.get(i);
            if (tok.is(")") || tok.is("]") || tok.is("}")) {
                int open = Tokens.matchBackward(t, i);
                if (open < 0) return false;
                i = open;
            } else if (tok.is("{")) {
                return classBody(i) == null;
            }
        }
        return false;
    }

    // ── Finding the class ───────────────────────────────────────────────────

    /** A class body in the tokens: where it opens and closes, and what it declares. */
    private final class ClassSite {
        final int open;
        final int close;
        /** {@code class}, {@code interface}, {@code enum} or {@code record}. */
        final String kind;
        final String name;

        ClassSite(int open, int close, String kind, String name) {
            this.open = open;
            this.close = close;
            this.kind = kind;
            this.name = name;
        }

        @Nullable
        TypeInfo type() {
            TypeInfo best = null;
            for (TypeInfo candidate : file.types) {
                if (candidate.simpleName.equals(name) && (best == null || candidate.outerName == null)) {
                    best = candidate;
                }
            }
            return best;
        }

        private String memberIndent() {
            return indentOf(lineStart(t.get(close).start)) + INDENT;
        }

        /** Puts a member just above the closing brace. */
        ImportInserter.Edit memberAtEnd(String member) {
            JavaToken brace = t.get(close);
            int line = lineStart(brace.start);
            String indent = memberIndent();
            String body = indented(member, indent);
            if (blank(line, brace.start)) {
                // A blank line between the last member and this one, unless the class is empty.
                int before = lastTokenBefore(line);
                boolean first = before == open;
                return new ImportInserter.Edit(line, (first ? "" : "\n") + body + "\n");
            }
            // class A { } on one line: open it up.
            return new ImportInserter.Edit(brace.start, "\n" + body + "\n" + indentOf(line));
        }

        /** Puts a member right under the opening brace. */
        ImportInserter.Edit memberAtStart(String member) {
            JavaToken brace = t.get(open);
            int end = lineEnd(brace.end);
            String body = indented(member, memberIndent());
            if (blank(brace.end, end) && end < source.length()) {
                return new ImportInserter.Edit(end + 1, body + "\n");
            }
            return new ImportInserter.Edit(brace.end, "\n" + body + "\n" + memberIndent());
        }
    }

    /** The innermost declared class whose body holds token {@code k}. */
    @Nullable
    private ClassSite enclosingClass(int k) {
        for (int i = Math.min(k, t.size() - 1); i >= 0; i--) {
            JavaToken tok = t.get(i);
            if ((tok.is(")") || tok.is("]") || tok.is("}")) && i < k) {
                int open = Tokens.matchBackward(t, i);
                if (open < 0) return null;
                i = open;
            } else if (tok.is("{") && i < k) {
                ClassSite site = classBody(i);
                if (site != null && !site.name.isEmpty()) return site;
            }
        }
        return null;
    }

    /** The class whose header — from its keyword to its opening brace — holds token {@code k}. */
    @Nullable
    private ClassSite classAtHeader(int k) {
        if (k < 0) return null;
        int open = -1;
        for (int i = k; i < t.size(); i++) {
            JavaToken tok = t.get(i);
            if (tok.is("{")) { open = i; break; }
            if (tok.is(";") || tok.is("}") || tok.is("=") || tok.kind == JavaToken.Kind.EOF) return null;
            if (tok.is("(") && !Tokens.isIdent(t, i - 1)) return null;
        }
        if (open < 0) return null;
        ClassSite site = classBody(open);
        if (site == null || site.name.isEmpty()) return null;
        // The keyword must be at or before the caret's token, or the caret is above the header.
        for (int i = open - 1; i >= 0; i--) {
            if (declaresType(t.get(i)) && Tokens.isIdent(t, i + 1, site.name)) return i <= k + 1 ? site : null;
        }
        return null;
    }

    /**
     * If the brace at {@code open} starts a class body, that class; an empty
     * name stands for an anonymous one. Null for any other block.
     */
    @Nullable
    private ClassSite classBody(int open) {
        int close = Tokens.skipBalanced(t, open) - 1;
        if (close <= open || close >= t.size() || !t.get(close).is("}")) return null;
        if (Tokens.is(t, open - 1, ")")) {
            int paren = Tokens.matchBackward(t, open - 1);
            // new Type(…) { … }
            int i = paren - 1;
            if (i >= 0 && t.get(i).is(">")) i = Tokens.matchAngleBackward(t, i) - 1;
            while (i >= 2 && Tokens.isIdent(t, i) && Tokens.is(t, i - 1, ".")) i -= 2;
            if (i >= 1 && Tokens.isIdent(t, i) && Tokens.isKeyword(t, i - 1, "new")) {
                return new ClassSite(open, close, "class", "");
            }
        }
        for (int i = open - 1; i >= 0; i--) {
            JavaToken tok = t.get(i);
            if (tok.is(";") || tok.is("{") || tok.is("}")) return null;
            if (tok.is(")")) {
                int paren = Tokens.matchBackward(t, i);
                if (paren < 0) return null;
                // A record's components sit between its name and its body.
                if (paren >= 2 && declaresType(t.get(paren - 2)) && t.get(paren - 2).text.equals("record")) {
                    return new ClassSite(open, close, "record", t.get(paren - 1).text);
                }
                return null;                                     // a method, a constructor, an if
            }
            if (declaresType(tok) && Tokens.isIdent(t, i + 1) && !Tokens.is(t, i - 1, ".")) {
                return new ClassSite(open, close, tok.text, t.get(i + 1).text);
            }
        }
        return null;
    }

    private static boolean declaresType(JavaToken tok) {
        if (tok.kind != JavaToken.Kind.KEYWORD && tok.kind != JavaToken.Kind.IDENTIFIER) return false;
        switch (tok.text) {
            case "class": case "interface": case "enum": case "record": return true;
            default: return false;
        }
    }

    // ── Small questions about the code ──────────────────────────────────────

    /** Whether a type in front of a name makes that name a declaration. */
    private boolean declaresVariable(JavaToken prev) {
        if (prev.isIdentifier() || prev.is(">") || prev.is("]")) return true;
        return prev.kind == JavaToken.Kind.KEYWORD
                && (Types.isPrimitive(prev.text) || prev.text.equals("var"));
    }

    private boolean isTypeParameter(String name, CaretContext ctx) {
        for (CaretContext.Enclosing enclosing : ctx.enclosing) {
            TypeInfo type = env.findQualified(enclosing.qualifiedName);
            if (type != null && type.typeParameters.contains(name)) return true;
        }
        return false;
    }

    private boolean staticallyImported(String name) {
        for (String imported : file.staticImports) {
            if (imported.endsWith("." + name)) return true;
            if (!imported.endsWith(".*")) continue;
            TypeInfo owner = env.findQualified(imported.substring(0, imported.length() - 2));
            if (owner == null) return true;                      // cannot tell: do not claim it is missing
            for (TypeInfo.Member m : owner.members) {
                if (m.name.equals(name) && m.isStatic()) return true;
            }
        }
        return false;
    }

    private boolean insideImportOrPackage(int k) {
        for (int i = k - 1; i >= 0; i--) {
            JavaToken tok = t.get(i);
            if (tok.is(";") || tok.is("{") || tok.is("}")) return false;
            if (tok.isKeyword("import") || tok.isKeyword("package")) return true;
        }
        return false;
    }

    /** java.util.List written out in full: its first word is no field. */
    private boolean looksLikePackage(int k) {
        return Tokens.isIdent(t, k + 2) && Character.isLowerCase(t.get(k + 2).text.charAt(0))
                && Tokens.is(t, k + 3, ".");
    }

    // ── Offsets, lines and tokens ───────────────────────────────────────────

    /** Index of the identifier the offset is in or right after, or -1. */
    private int identifierAt(int offset) {
        int hit = -1;
        for (int i = 0; i < t.size(); i++) {
            JavaToken tok = t.get(i);
            if (tok.start > offset) break;
            if (tok.isIdentifier() && tok.start <= offset && offset <= tok.end) hit = i;
        }
        return hit;
    }

    /** Index of the first code token at or after the offset, or -1. */
    private int firstTokenFrom(int offset) {
        for (int i = 0; i < t.size(); i++) {
            JavaToken tok = t.get(i);
            if (tok.kind == JavaToken.Kind.EOF) return -1;
            if (tok.start >= offset) return i;
        }
        return -1;
    }

    /** Index of the last code token that starts before the offset, or -1. */
    private int lastTokenBefore(int offset) {
        int hit = -1;
        for (int i = 0; i < t.size(); i++) {
            JavaToken tok = t.get(i);
            if (tok.kind == JavaToken.Kind.EOF || tok.start >= offset) break;
            hit = i;
        }
        return hit;
    }

    private int lineStart(int offset) {
        int i = Math.min(offset, source.length());
        while (i > 0 && source.charAt(i - 1) != '\n') i--;
        return i;
    }

    private int lineEnd(int offset) {
        int i = Math.min(offset, source.length());
        while (i < source.length() && source.charAt(i) != '\n') i++;
        return i;
    }

    private String indentOf(int lineStart) {
        int i = lineStart;
        while (i < source.length() && (source.charAt(i) == ' ' || source.charAt(i) == '\t')) i++;
        return source.subSequence(lineStart, i).toString();
    }

    private boolean blank(int from, int to) {
        for (int i = from; i < to && i < source.length(); i++) {
            if (!Character.isWhitespace(source.charAt(i))) return false;
        }
        return true;
    }

    private static String indented(String text, String indent) {
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            if (sb.length() > 0) sb.append('\n');
            if (!line.isEmpty()) sb.append(indent).append(line);
        }
        return sb.toString();
    }

    static void sort(List<ImportInserter.Edit> edits) {
        Collections.sort(edits, new Comparator<ImportInserter.Edit>() {
            @Override
            public int compare(ImportInserter.Edit a, ImportInserter.Edit b) {
                if (a.offset != b.offset) return b.offset - a.offset;
                // Two imports for the same place: the later in the alphabet goes in first.
                return b.text.compareTo(a.text);
            }
        });
    }

    /** Where an offset ends up once the edits above it are made. */
    static int shifted(int offset, List<ImportInserter.Edit> edits) {
        int shift = 0;
        for (ImportInserter.Edit e : edits) {
            if (e.offset < offset) shift += e.text.length() - e.remove;
        }
        return offset + shift;
    }
}
