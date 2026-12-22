package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.Intentions.Intention;
import com.ccs.javadroid.completion.Intentions.Kind;
import com.ccs.javadroid.completion.KotlinLexer.Lexed;
import com.ccs.javadroid.completion.KotlinLexer.Token;
import com.ccs.javadroid.completion.KotlinScope.Frame;
import com.ccs.javadroid.completion.KotlinScope.Place;
import com.ccs.javadroid.completion.KotlinSourceParser.Import;
import com.ccs.javadroid.completion.KotlinSourceParser.KtCallable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;
import com.ccs.javadroid.completion.KotlinSourceParser.KtFile;
import com.ccs.javadroid.completion.KotlinTypes.Member;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What Alt+Enter offers in a Kotlin file; the Kotlin side of
 * {@link Intentions}, whose changes it returns.
 *
 * <p>The same rule holds here: a name is only called unknown when nothing
 * that could declare it was missed. Where a file imports from a package that
 * no index has read, nothing is offered to be created.</p>
 */
final class KotlinIntentions {

    private static final String INDENT = "    ";
    private static final String TODO = "TODO(\"Not yet implemented\")";
    private static final int MAX_IMPORTS = 5;

    private final CharSequence source;
    private final int selStart;
    private final int selEnd;
    @Nullable private final File projectRoot;
    @Nullable private final ProjectIndex javaProject;
    @Nullable private final List<JarIndex> jars;
    private final boolean platformIndexed;
    @Nullable private final ClassLoader loader;
    private final Lexed lx;
    private final KtFile file;
    private final int size;
    private final List<Intention> out = new ArrayList<>();

    private KotlinIntentions(CharSequence source, int selStart, int selEnd, @Nullable File projectRoot,
                             @Nullable ProjectIndex javaProject, @Nullable List<JarIndex> jars,
                             boolean platformIndexed, @Nullable ClassLoader loader) {
        this.source = source;
        this.selStart = Math.max(0, Math.min(Math.min(selStart, selEnd), source.length()));
        this.selEnd = Math.max(this.selStart, Math.min(Math.max(selStart, selEnd), source.length()));
        this.projectRoot = projectRoot;
        this.javaProject = javaProject;
        this.jars = jars;
        this.platformIndexed = platformIndexed;
        this.loader = loader;
        this.lx = KotlinLexer.lex(source);
        this.file = KotlinSourceParser.parse(source, lx);
        this.size = lx.tokens.size() - 1;
    }

    @NonNull
    static List<Intention> at(@NonNull CharSequence source, int selStart, int selEnd, @Nullable File projectRoot,
                              @Nullable ProjectIndex javaProject, @Nullable List<JarIndex> jars,
                              boolean platformIndexed, @Nullable ClassLoader loader) {
        KotlinIntentions run = new KotlinIntentions(source, selStart, selEnd, projectRoot, javaProject, jars,
                platformIndexed, loader);
        run.attempt(run::names);
        run.attempt(run::whenBranches);
        run.attempt(run::implementMembers);
        run.attempt(run::surroundWithTryCatch);
        return run.out;
    }

    /** One idea failing on half-written code takes nothing from the others. */
    private void attempt(Runnable idea) {
        try {
            idea.run();
        } catch (RuntimeException unfinished) {
            // Nothing to offer here.
        }
    }

    private KotlinCompletionEngine analysis(int offset) {
        return KotlinCompletionEngine.analysis(source, offset, lx, file, projectRoot, javaProject, jars,
                platformIndexed, loader);
    }

    private void add(Kind kind, String subject, List<ImportInserter.Edit> edits) {
        Intentions.sort(edits);
        out.add(new Intention(kind, subject, edits, Intentions.shifted(selStart, edits), null, null));
    }

    // ── A name nothing declares ─────────────────────────────────────────────

    private void names() {
        if (selStart != selEnd) return;
        int under = -1;
        for (int i = Math.max(0, lx.firstAtOrAfter(selStart) - 1); i < size && lx.at(i).start <= selStart; i++) {
            if (lx.at(i).isName() && lx.at(i).end >= selStart) under = i;
        }
        if (under >= 0 && aboutName(under, true)) return;
        // Nothing to say about the word under the caret: the line may still want an import.
        for (int i = lx.firstAtOrAfter(lineStart(selStart)); i < size && lx.at(i).start < lineEnd(selStart); i++) {
            if (i != under && lx.at(i).isName() && aboutName(i, false)) return;
        }
    }

    private boolean aboutName(int k, boolean underCaret) {
        String name = lx.at(k).text;
        Token prev = lx.at(k - 1);
        Token next = lx.at(k + 1);
        if (k > 0 && declares(prev) || inHeaderLine(k)) return false;
        if (KotlinSourceParser.MODIFIERS.contains(name) && next.isIdentifier() && !next.newlineBefore) return false;
        if (next.is("@") || prev.is("@") && !Character.isUpperCase(name.charAt(0))) return false;     // a label

        KotlinCompletionEngine engine = analysis(lx.at(k).end);
        KotlinScope scope = engine.scope;
        if (scope.place == Place.NONE || scope.place == Place.NAME || scope.place == Place.IMPORT) return false;
        if (scope.place == Place.MEMBER) return importExtension(k, engine);
        if (scope.place != Place.CODE && scope.place != Place.TYPE && scope.place != Place.ANNOTATION) {
            // Where a declaration goes only a supertype or a modifier can be a name.
            if (!Character.isUpperCase(name.charAt(0))) return false;
        }
        if (scope.operandBefore && scope.place == Place.CODE && !lx.at(k).newlineBefore) return false;  // a infix b
        if (next.is("->")) return false;                                      // a lambda's parameter
        if (next.is("=") && namesArgument(k)) return false;

        boolean call = next.is("(") && !next.newlineBefore;
        boolean callable = call || next.is("{") && !next.newlineBefore && scope.place == Place.CODE || next.is("<");
        for (Import imp : file.imports) {
            if (name.equals(imp.visibleName())) return false;                 // whatever it is, it is imported
        }
        if (scope.place != Place.TYPE && scope.place != Place.ANNOTATION) {
            if (engine.cx.variable(name) != null) return false;
            Set<String> elsewhere = new LinkedHashSet<>();
            List<Member> found = engine.typer.functionsNamed(name, engine.cx);
            for (Member m : found) {
                String wanted = toImport(m, engine.types);
                if (wanted == null) return false;
                elsewhere.add(wanted);
            }
            KotlinTyper.Typed value = callable ? null : engine.typer.named(name, engine.cx);
            if (value != null && value.classRef == null) {
                String wanted = propertyElsewhere(name, engine);
                if (wanted == null) return false;
                elsewhere.add(wanted);
            }
            if (!elsewhere.isEmpty() && importAny(elsewhere)) return true;
        }
        if (KotlinStdLibrary.isKnownName(name)) return false;

        boolean typeLike = Character.isUpperCase(name.charAt(0));
        if (typeLike) {
            if (name.length() == 1 || isTypeParameter(name, engine)) return false;
            if (engine.types.resolveAsWritten(name, engine.enclosing) != null) return false;
            boolean offered = importAny(classesNamed(name, engine));
            // An ALL_CAPS word is a constant somebody forgot, not a class to create.
            if (underCaret && !unknownImports(engine) && !name.equals(name.toUpperCase(java.util.Locale.ROOT))) {
                createClass(k, engine, prev.is("@"), call);
                offered = true;
            }
            return offered;
        }
        if (!underCaret || scope.place != Place.CODE || unknownImports(engine)) return false;
        if (name.equals("it") || name.equals("field")) return false;
        if (call) return createFunction(k, engine);
        if (callable || next.is(".") && engine.typer.isPackage(name)) return false;
        return createProperty(k, engine);
    }

    private static boolean declares(Token prev) {
        return prev.is("class") || prev.is("interface") || prev.is("object") || prev.is("fun") || prev.is("val")
                || prev.is("var") || prev.is("typealias") || prev.is("::");
    }

    /** Whether the token is in the {@code package} or an {@code import} line. */
    private boolean inHeaderLine(int k) {
        int i = k;
        while (i > 0 && !lx.at(i).newlineBefore) i--;
        return lx.at(i).is("import") || lx.at(i).is("package");
    }

    /** Whether the name at {@code k} is that of an argument: {@code call(name = …)}. */
    private boolean namesArgument(int k) {
        Token before = lx.at(k - 1);
        return before.is("(") || before.is(",");
    }

    private boolean isTypeParameter(String name, KotlinCompletionEngine engine) {
        for (KtClass c = engine.enclosing; c != null; c = c.outer) {
            if (c.typeParameters.contains(name)) return true;
        }
        for (KtClass c : file.classes) {
            if (c.typeParameters.contains(name)) return true;
        }
        for (KtCallable f : file.callables) {
            if (f.typeParameters.contains(name)) return true;
        }
        for (KtClass c : file.classes) {
            for (KtCallable f : c.members) {
                if (f.typeParameters.contains(name)) return true;
            }
        }
        return false;
    }

    /** Whether a {@code .*} import brings in names nobody here has seen. */
    private boolean unknownImports(KotlinCompletionEngine engine) {
        for (Import imp : file.imports) {
            if (!imp.name.endsWith(".*")) continue;
            String pkg = imp.name.substring(0, imp.name.length() - 2);
            if (KotlinLibraryIndex.isStandard(pkg) && !KotlinStdLibrary.isDefaultPackage(pkg)) return true;
            if (!engine.typer.isPackage(pkg) && engine.types.findQualified(pkg) == null) return true;
        }
        return false;
    }

    /** What the file has to import to use this declaration, or null when it can already. */
    @Nullable
    private String toImport(Member m, KotlinTypes types) {
        KtCallable d = m.decl;
        if (d == null || d.owner != null || d.file == file || d.file == KotlinStdLibrary.file()
                || d.file.packageName.isEmpty() || types.isVisible(d)) {
            return null;
        }
        return d.file.packageName + "." + d.name;
    }

    /** The qualified name of a top-level property of another package; null when the name is already in scope. */
    @Nullable
    private String propertyElsewhere(String name, KotlinCompletionEngine engine) {
        String wanted = null;
        for (KtCallable c : engine.typer.topLevel(name, engine.cx)) {
            if (!c.isProperty() || c.receiver != null) continue;
            String qualified = toImport(engine.types.fromCallable(c), engine.types);
            if (qualified == null) return null;
            if (wanted == null) wanted = qualified;
        }
        if (wanted == null) return null;
        // A member of a receiver goes before anything top-level.
        for (String receiver : engine.cx.receivers) {
            for (Member m : engine.types.membersOf(receiver, file, engine.enclosing)) {
                if (m.name.equals(name) && !m.isCallable()) return null;
            }
        }
        return wanted;
    }

    private boolean importExtension(int k, KotlinCompletionEngine engine) {
        KotlinScope scope = engine.scope;
        if (scope.receiverFrom < 0 || scope.receiverFrom >= scope.receiverTo) return false;
        KotlinTyper.Typed receiver = engine.typer.expression(scope.receiverFrom, scope.receiverTo, engine.cx);
        if (receiver == null || receiver.packageName != null) return false;
        List<Member> members = receiver.classRef != null ? engine.types.staticMembersOf(receiver.classRef)
                : engine.types.membersOf(receiver.type, file, engine.enclosing);
        Set<String> wanted = new LinkedHashSet<>();
        for (Member m : members) {
            if (!m.name.equals(lx.at(k).text)) continue;
            String qualified = toImport(m, engine.types);
            if (qualified == null) return false;
            wanted.add(qualified);
        }
        return importAny(wanted);
    }

    /** Every class that goes by this simple name, the project's own first. */
    private List<String> classesNamed(String name, KotlinCompletionEngine engine) {
        Set<String> found = new LinkedHashSet<>();
        KotlinProjectIndex project = engine.types.project;
        if (project != null) {
            for (KtClass c : project.classes()) {
                if (c.outer == null && !c.local && !c.isPrivate && c.name.equals(name)) found.add(c.qualifiedName);
            }
        }
        List<String> others = new ArrayList<>();
        for (KotlinLibraryIndex library : engine.types.libraries) {
            for (KtFile declarations : library.files()) {
                if (declarations.typeAliases.containsKey(name)) others.add(declarations.packageName + "." + name);
            }
        }
        for (String qualified : engine.types.env.qualifiedNamesOf(name)) {
            if (KotlinStdLibrary.isAliasedJavaClass(qualified)
                    || !KotlinStdLibrary.toKotlin(qualified).equals(qualified)) {
                continue;
            }
            boolean facade = false;
            for (KotlinLibraryIndex library : engine.types.libraries) facade |= library.isFacade(qualified);
            if (!facade) others.add(qualified);
        }
        // The project's Java classes are listed first among the rest and stay there.
        Collections.sort(others, (a, b) -> rank(a) - rank(b));
        found.addAll(others);
        return new ArrayList<>(found);
    }

    private int rank(String qualifiedName) {
        return javaProject != null && javaProject.find(qualifiedName) != null ? 0
                : Intentions.libraryRank(qualifiedName);
    }

    private boolean importAny(Collection<String> qualifiedNames) {
        boolean any = false;
        for (String name : qualifiedNames) {
            if (out.size() >= MAX_IMPORTS) break;
            if (KotlinImportInserter.plan(source, name) != ImportInserter.Plan.ADD) continue;
            List<ImportInserter.Edit> edits = new ArrayList<>();
            edits.add(KotlinImportInserter.edit(source, name));
            add(Kind.IMPORT_CLASS, name, edits);
            any = true;
        }
        return any;
    }

    // ── Creating what is missing ────────────────────────────────────────────

    private void createClass(int k, KotlinCompletionEngine engine, boolean annotation, boolean call) {
        String name = lx.at(k).text;
        StringBuilder content = new StringBuilder();
        if (!file.packageName.isEmpty()) content.append("package ").append(file.packageName).append("\n\n");
        Imports imports = new Imports();
        String parameters = call ? parameters(k + 1, engine, imports, "val ") : null;
        for (String imported : imports.names) content.append("import ").append(imported).append('\n');
        if (!imports.names.isEmpty()) content.append('\n');
        if (annotation) content.append("annotation class ");
        else content.append(!call && isSupertype(k) ? "interface " : "class ");
        content.append(name);
        if (parameters != null && !parameters.isEmpty()) content.append('(').append(parameters).append(')');
        content.append('\n');
        out.add(new Intention(Kind.CREATE_CLASS, name, Collections.<ImportInserter.Edit>emptyList(), selStart,
                name + ".kt", content.toString()));
    }

    /** Whether the name at {@code k} is one of the types a class header lists after its colon. */
    private boolean isSupertype(int k) {
        for (KtClass c : file.classes) {
            if (c.nameIndex < 0 || c.nameIndex >= k) continue;
            int from = c.paramsOpen > 0 && lx.match[c.paramsOpen] > 0 ? lx.match[c.paramsOpen] : c.nameIndex;
            if (k > from && k < headerEnd(c)) return true;
        }
        return false;
    }

    private boolean createFunction(int k, KotlinCompletionEngine engine) {
        int open = k + 1;
        if (lx.match[open] < open) return false;                               // the call is not finished
        String name = lx.at(k).text;
        Imports imports = new Imports();
        String parameters = parameters(open, engine, imports, "");
        String returns = statementOfItsOwn(k, lx.match[open], engine) ? "Unit" : wantedType(engine);
        StringBuilder text = new StringBuilder("private fun ").append(name).append('(').append(parameters).append(')');
        if (!returns.equals("Unit")) text.append(": ").append(imports.written(returns));
        text.append(" {\n").append(INDENT).append(TODO).append("\n}");

        List<ImportInserter.Edit> edits = imports.edits();
        KtClass owner = classWithBody(engine.enclosing);
        if (owner != null) {
            edits.add(memberAtEnd(owner, Collections.singletonList(text.toString())));
        } else {
            int end = source.length();
            while (end > 0 && Character.isWhitespace(source.charAt(end - 1))) end--;
            edits.add(new ImportInserter.Edit(end, source.length() - end, "\n\n" + text + "\n"));
        }
        add(Kind.CREATE_FUNCTION, name, edits);
        return true;
    }

    private boolean createProperty(int k, KotlinCompletionEngine engine) {
        String name = lx.at(k).text;
        Token next = lx.at(k + 1);
        boolean assigned = next.is("=") || next.is("+=") || next.is("-=") || next.is("++") || next.is("--");
        String type = null;
        if (next.is("=")) {
            type = engine.typer.typeOf(k + 2, lx.expressionEnd(k + 2, size), engine.cx);
            if (type != null && type.equals("Nothing?")) type = "Any?";
        } else if (!statementOfItsOwn(k, k, engine)) {
            type = wantedType(engine);
        }
        if (type == null || type.isEmpty() || type.equals("Unit")) type = "Any";
        Imports imports = new Imports();
        String text = "private " + (assigned ? "var " : "val ") + name + ": " + imports.written(type) + " = "
                + defaultValue(type);

        List<ImportInserter.Edit> edits = imports.edits();
        KtClass owner = classWithBody(engine.enclosing);
        if (owner != null) {
            String indent = indentAt(lx.at(owner.bodyOpen).start) + INDENT;
            edits.add(new ImportInserter.Edit(lx.at(owner.bodyOpen).end, "\n" + indent + text
                    + (lx.at(owner.bodyOpen + 1).newlineBefore ? "" : "\n" + indent)));
        } else {
            int declaration = topLevelStart(k);
            edits.add(new ImportInserter.Edit(declaration, text + "\n\n"));
        }
        add(Kind.CREATE_PROPERTY, name, edits);
        return true;
    }

    /** The class whose body can take a new member; an outer one when this one has no braces. */
    @Nullable
    private KtClass classWithBody(@Nullable KtClass c) {
        for (; c != null; c = c.outer) {
            // An enum's entries would have to be closed with a semicolon first.
            if (!c.local && c.bodyOpen >= 0 && lx.match[c.bodyOpen] > c.bodyOpen
                    && (c.kind != KtClass.Kind.ENUM || hasSemicolon(c))) {
                return c;
            }
        }
        return null;
    }

    private boolean hasSemicolon(KtClass c) {
        for (int i = c.bodyOpen + 1; i < lx.match[c.bodyOpen]; i++) {
            if (lx.at(i).is(";")) return true;
            if (lx.match[i] > i) i = lx.match[i];
        }
        return false;
    }

    /** Where the top-level declaration around token {@code k} begins. */
    private int topLevelStart(int k) {
        int start = k;
        for (int i = k; i >= 0; i--) {
            if (lx.match[i] >= 0 && lx.match[i] < i) i = lx.match[i];
            Token tok = lx.at(i);
            boolean outside = true;
            for (int j = 0; j < i && outside; j++) {
                if (lx.match[j] > i) outside = false;
                else if (lx.match[j] > j) j = lx.match[j];
            }
            if (outside && (i == 0 || tok.newlineBefore && !KotlinLexer.continuesLine(lx.at(i - 1))
                    && !KotlinLexer.startsContinuation(tok))) {
                start = i;
                // Annotations on lines of their own belong to what follows them.
                if (i == 0 || !annotationAbove(i)) break;
            }
        }
        return lx.at(start).start;
    }

    private boolean annotationAbove(int i) {
        int line = i - 1;
        while (line > 0 && !lx.at(line).newlineBefore) line--;
        return lx.at(line).is("@");
    }

    /** Whether the expression in tokens {@code [first, last]} is a statement whose value nobody takes. */
    private boolean statementOfItsOwn(int first, int last, KotlinCompletionEngine engine) {
        if (!engine.scope.statementStart || engine.scope.whenBranch) return false;
        Token after = lx.at(last + 1);
        if (last + 1 < size && !after.newlineBefore && !after.is("}") && !after.is(";")) return false;
        // The last line of a lambda is its result, but most often nobody asks for it.
        return !after.is(".") && !after.is("?.");
    }

    /** The type the code around the caret wants, {@code Any} when it cannot be told. */
    private static String wantedType(KotlinCompletionEngine engine) {
        String type = null;
        try {
            type = engine.expectedType0();
        } catch (RuntimeException unknown) {
            // Code that cannot be followed.
        }
        return type == null || type.isEmpty() || KotlinTypes.stripNullable(type).length() == 1 ? "Any" : type;
    }

    /** Parameters for the arguments between the parentheses at {@code open}. */
    private String parameters(int open, KotlinCompletionEngine engine, Imports imports, String lead) {
        StringBuilder sb = new StringBuilder();
        Set<String> used = new HashSet<>();
        int index = 0;
        for (int[] range : KotlinTyper.arguments(lx, open)) {
            String type = engine.typer.typeOf(range[0], range[1], engine.cx);
            if (type == null || type.isEmpty()) type = "Any";
            if (type.equals("Nothing?")) type = "Any?";
            String name = null;
            if (lx.at(range[0] - 1).is("=") && lx.at(range[0] - 2).isName()) name = lx.at(range[0] - 2).text;
            else if (range[1] - range[0] == 1 && lx.at(range[0]).isName()) name = lx.at(range[0]).text;
            if (name == null || name.equals("it")) {
                List<String> ideas = KotlinTemplates.names(type);
                name = ideas.isEmpty() ? KotlinTypes.isFunctionType(type) ? "block" : "p" + index : ideas.get(0);
            }
            while (!used.add(name)) name = name + (index + 1);
            if (index++ > 0) sb.append(", ");
            sb.append(lead).append(name).append(": ").append(imports.written(type));
        }
        return sb.toString();
    }

    private static String defaultValue(String type) {
        if (type.endsWith("?")) return "null";
        switch (Types.simpleName(Types.erasure(type))) {
            case "Int": case "Short": case "Byte": return "0";
            case "Long": return "0L";
            case "Double": return "0.0";
            case "Float": return "0f";
            case "Boolean": return "false";
            case "String": case "CharSequence": return "\"\"";
            case "List": return "emptyList()";
            case "Set": return "emptySet()";
            case "Map": return "emptyMap()";
            case "MutableList": return "mutableListOf()";
            case "MutableSet": return "mutableSetOf()";
            case "MutableMap": return "mutableMapOf()";
            default: return "TODO()";
        }
    }

    /** The imports new code needs for the types it mentions. */
    private final class Imports {
        final Set<String> names = new LinkedHashSet<>();

        /** The type with simple names, what they stand for noted. */
        String written(String type) {
            for (String word : type.split("[^\\w.]+")) {
                String name = word.endsWith(".") ? word.substring(0, word.length() - 1) : word;
                int dot = name.lastIndexOf('.');
                if (dot <= 0 || !Character.isUpperCase(name.charAt(dot + 1))) continue;
                if (KotlinImportInserter.plan(source, name) == ImportInserter.Plan.ADD
                        && file.byQualifiedName(name) == null) {
                    names.add(name);
                }
            }
            return KotlinTypes.display(type);
        }

        List<ImportInserter.Edit> edits() {
            List<ImportInserter.Edit> edits = new ArrayList<>();
            for (String name : names) edits.add(KotlinImportInserter.edit(source, name));
            return edits;
        }
    }

    // ── when ────────────────────────────────────────────────────────────────

    private void whenBranches() {
        int open = -1;
        for (int i = 0; i < size && lx.at(i).start <= lineEnd(selStart); i++) {
            if (!lx.at(i).is("when") || !lx.at(i + 1).is("(")) continue;
            int close = lx.match[i + 1];
            if (close < 0 || !lx.at(close + 1).is("{") || lx.match[close + 1] < 0) continue;
            // The caret is on the line of the "when", or among its branches; the innermost counts.
            if (lx.at(i).start >= lineStart(selStart) && lx.at(i).start <= lineEnd(selStart)
                    || lx.at(i).start <= selStart && selStart <= lx.at(lx.match[close + 1]).end) {
                open = close + 1;
            }
        }
        if (open < 0) return;
        KotlinCompletionEngine engine = analysis(lx.at(lx.match[open - 1]).end);
        KotlinWhenBranches branches = KotlinWhenBranches.of(open, engine.cx, engine.types, engine.typer);
        if (branches == null || branches.hasElse || branches.missing.isEmpty()) return;
        int brace = lx.at(lx.match[open]).start;
        String outer = indentAt(lx.at(open).start);
        List<ImportInserter.Edit> edits = new ArrayList<>();
        Set<String> imports = new LinkedHashSet<>();
        StringBuilder text = new StringBuilder();
        for (KotlinWhenBranches.Branch b : branches.missing) {
            text.append('\n').append(outer).append(INDENT).append(b.condition()).append(" -> TODO()");
            if (b.importName != null) imports.add(b.importName);
        }
        text.append('\n').append(outer);
        int end = brace;
        while (end > lx.at(open).end && Character.isWhitespace(source.charAt(end - 1))) end--;
        edits.add(new ImportInserter.Edit(end, brace - end, text.toString()));
        for (String name : imports) edits.add(KotlinImportInserter.edit(source, name));
        add(Kind.ADD_WHEN_BRANCHES, String.valueOf(branches.missing.size()), edits);
    }

    // ── What a class still owes its supertypes ──────────────────────────────

    private void implementMembers() {
        KtClass c = null;
        for (KtClass each : file.classes) {
            if (each.nameIndex < 0) continue;
            int end = each.bodyOpen >= 0 && lx.match[each.bodyOpen] > 0 ? lx.match[each.bodyOpen] : headerEnd(each) - 1;
            if (lineStart(lx.at(each.nameIndex).start) <= selStart && selStart <= lineEnd(lx.at(end).end)) c = each;
        }
        if (c == null || c.isAbstract || c.sealed || c.isInterface() || c.superTypes.isEmpty()) return;
        if (c.kind == KtClass.Kind.ENUM || c.kind == KtClass.Kind.ANNOTATION) return;
        if (c.bodyOpen >= 0 && lx.match[c.bodyOpen] < 0) return;
        for (int i = c.nameIndex; i < headerEnd(c); i++) {
            if (lx.at(i).is("by")) return;                                     // a delegate may have them all
            if (lx.match[i] > i) i = lx.match[i];
        }
        KotlinCompletionEngine engine = analysis(lx.at(c.nameIndex).start);
        for (String parent : c.superTypes) {
            // Without the whole picture a list of what is missing would be made up.
            if (engine.types.resolve(parent, file, c.outer) == null) return;
        }
        Imports imports = new Imports();
        List<String> texts = new ArrayList<>();
        Set<String> written = new HashSet<>();
        List<Member> members = engine.types.membersOf(c.selfType(), file, c);
        for (Member m : members) {
            if (m.depth == 0 && !m.extension) written.add(m.name + "/" + m.paramTypes.size());
        }
        for (Member m : members) {
            // The nearest declaration comes first, so one that is implemented hides the abstract one above it.
            boolean first = written.add(m.name + "/" + m.paramTypes.size());
            if (m.depth == 0 || m.extension || m.hidden || m.isStatic || m.synthetic || !first) continue;
            if (!KotlinCompletionEngine.isAbstract(m) || m.isPrivate || m.packagePrivate) continue;
            String type = engine.typer.typeOfMember(m);
            String returns = type == null ? "Unit" : imports.written(type);
            for (String parameter : m.paramTypes) imports.written(parameter);
            if (m.isCallable()) {
                texts.add("override fun " + m.name + "(" + KotlinCompletionEngine.parameterList(m, new StringBuilder())
                        + ")" + (returns.equals("Unit") ? "" : ": " + returns) + " {\n" + INDENT + TODO + "\n}");
            } else {
                texts.add("override " + (m.mutable ? "var " : "val ") + m.name + ": " + returns
                        + (m.mutable ? "\n" + INDENT + "get() = " + TODO + "\n" + INDENT + "set(value) {}"
                        : "\n" + INDENT + "get() = " + TODO));
            }
        }
        if (texts.isEmpty()) return;
        List<ImportInserter.Edit> edits = imports.edits();
        edits.add(memberAtEnd(c, texts));
        add(Kind.IMPLEMENT_MEMBERS, String.valueOf(texts.size()), edits);
    }

    /** Index of the first token after a class's header: its brace, or what follows a class without one. */
    private int headerEnd(KtClass c) {
        if (c.bodyOpen >= 0) return c.bodyOpen;
        for (int i = c.nameIndex + 1; i < size; i++) {
            Token tok = lx.at(i);
            if (tok.is(";") || tok.is("}") || tok.is(")") || tok.newlineBefore && !tok.is(":") && !tok.is("(")
                    && !KotlinLexer.continuesLine(lx.at(i - 1))) {
                return i;
            }
            if (lx.match[i] > i) i = lx.match[i];
        }
        return size;
    }

    /** New members at the end of a class's body, a body made for them when there is none. */
    private ImportInserter.Edit memberAtEnd(KtClass c, List<String> members) {
        String outer = indentAt(lx.at(c.nameIndex >= 0 ? c.nameIndex : c.bodyOpen).start);
        StringBuilder text = new StringBuilder();
        boolean empty = c.bodyOpen < 0 || lx.match[c.bodyOpen] == c.bodyOpen + 1;
        if (c.bodyOpen < 0) text.append(" {");
        for (int i = 0; i < members.size(); i++) {
            text.append(i == 0 && empty ? "\n" : "\n\n");
            text.append(indented(members.get(i), outer + INDENT));
        }
        text.append('\n').append(outer);
        if (c.bodyOpen < 0) {
            return new ImportInserter.Edit(lx.at(headerEnd(c) - 1).end, text.append('}').toString());
        }
        int brace = lx.at(lx.match[c.bodyOpen]).start;
        int end = brace;
        while (end > lx.at(c.bodyOpen).end && Character.isWhitespace(source.charAt(end - 1))) end--;
        return new ImportInserter.Edit(end, brace - end, text.toString());
    }

    // ── try/catch ───────────────────────────────────────────────────────────

    private void surroundWithTryCatch() {
        int from = lineStart(selStart);
        int to = selEnd > selStart && selEnd == lineStart(selEnd) ? selEnd - 1 : lineEnd(selEnd);
        int first = lx.firstAtOrAfter(from);
        if (first >= size || lx.at(first).start >= to) return;                 // a blank line

        // The block the line is in has to be one that holds statements.
        KotlinScope scope = KotlinScope.analyze(source, lx.at(first).start, lx, file);
        Frame block = scope.innermostBrace();
        if (block == null || block.kind == Frame.Kind.CLASS || block.kind == Frame.Kind.WHEN) return;
        int end = lx.match[block.open] > 0 ? lx.match[block.open] : size;
        int start = block.open + 1;
        if (block.kind == Frame.Kind.LAMBDA) {
            for (int i = start; i < Math.min(end, start + 40); i++) {
                if (lx.at(i).is("->")) {
                    start = i + 1;
                    break;
                }
                if (lx.at(i).is("{") || lx.at(i).newlineBefore) break;
            }
        }
        // Whole statements: a call spread over lines, a block to its closing brace.
        int firstStatement = -1;
        int last = -1;
        for (int i = start; i < end && lx.at(i).start < to; ) {
            int next = statementEnd(i, end);
            if (lx.at(next - 1).end > from) {
                if (firstStatement < 0) firstStatement = i;
                last = next - 1;
            }
            i = next;
            while (i < end && lx.at(i).is(";")) i++;
        }
        if (firstStatement < 0) return;
        Token head = lx.at(firstStatement);
        if (head.is("fun") || head.is("class") || head.is("object") || head.is("@") || head.is("else")) return;

        int offset = head.start;
        String handler = "e.printStackTrace()";
        if ((head.is("val") || head.is("var")) && selStart == selEnd) {
            // What is declared has to stay visible below, so only its value goes inside.
            int eq = firstStatement;
            while (eq <= last && !lx.at(eq).is("=")) eq++;
            if (eq >= last) return;
            firstStatement = eq + 1;
            offset = lx.at(firstStatement).start;
            handler = "TODO()";
        }
        int stop = lx.at(last).end;
        String indent = indentAt(head.start);
        StringBuilder text = new StringBuilder("try {\n").append(indent).append(INDENT);
        text.append(deeper(offset, stop));
        text.append('\n').append(indent).append("} catch (e: Exception) {\n").append(indent).append(INDENT)
                .append(handler).append('\n').append(indent).append('}');
        List<ImportInserter.Edit> edits = new ArrayList<>();
        edits.add(new ImportInserter.Edit(offset, stop - offset, text.toString()));
        int caret = offset + text.indexOf(handler);
        out.add(new Intention(Kind.SURROUND_TRY_CATCH, "", edits, caret, null, null));
    }

    private int statementEnd(int from, int limit) {
        int i = from;
        while (i < limit) {
            Token tok = lx.at(i);
            if (i > from && (tok.is(";") || tok.newlineBefore && !KotlinLexer.continuesLine(lx.at(i - 1))
                    && !KotlinLexer.startsContinuation(tok) && !tok.is("catch") && !tok.is("finally"))) {
                return i;
            }
            i = lx.match[i] > i ? lx.match[i] + 1 : i + 1;
        }
        return limit;
    }

    /** The source between two offsets one level deeper, the lines inside a string literal left alone. */
    private String deeper(int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            char c = source.charAt(i);
            sb.append(c);
            if (c == '\n' && i + 1 < to && source.charAt(i + 1) != '\n' && !insideString(i)) sb.append(INDENT);
        }
        return sb.toString();
    }

    private boolean insideString(int offset) {
        for (int i = Math.max(0, lx.firstAtOrAfter(offset) - 1); i <= lx.firstAtOrAfter(offset) && i < size; i++) {
            Token tok = lx.at(i);
            if (tok.kind == KotlinLexer.Kind.STRING && tok.start <= offset && offset < tok.end) return true;
        }
        return false;
    }

    // ── Lines ───────────────────────────────────────────────────────────────

    private int lineStart(int offset) {
        int i = Math.min(offset, source.length());
        while (i > 0 && source.charAt(i - 1) != '\n') i--;
        return i;
    }

    private int lineEnd(int offset) {
        int i = offset;
        while (i < source.length() && source.charAt(i) != '\n') i++;
        return i;
    }

    private String indentAt(int offset) {
        int from = lineStart(offset);
        int to = from;
        while (to < source.length() && (source.charAt(to) == ' ' || source.charAt(to) == '\t')) to++;
        return source.subSequence(from, to).toString();
    }

    private static String indented(String text, String indent) {
        return indent + text.replace("\n", "\n" + indent);
    }
}
