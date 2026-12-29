package com.ccs.javadroid.tools.refactor;

import org.eclipse.jdt.core.compiler.CategorizedProblem;
import org.eclipse.jdt.internal.compiler.ASTVisitor;
import org.eclipse.jdt.internal.compiler.Compiler;
import org.eclipse.jdt.internal.compiler.ICompilerRequestor;
import org.eclipse.jdt.internal.compiler.ast.*;
import org.eclipse.jdt.internal.compiler.batch.CompilationUnit;
import org.eclipse.jdt.internal.compiler.batch.FileSystem;
import org.eclipse.jdt.internal.compiler.batch.Main;
import org.eclipse.jdt.internal.compiler.impl.CompilerOptions;
import org.eclipse.jdt.internal.compiler.lookup.*;

import com.ccs.javadroid.tools.compilers.EcjCompiler;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What every occurrence of a name in the project really refers to.
 *
 * <p>The sources are run through the bundled ECJ up to the point where it has
 * decided which declaration each name means, and stopped there: no class files
 * are written. That decision is what separates {@code this.count} from another
 * class's {@code count}, which no amount of matching on the text can do.</p>
 *
 * <p>Only files that contain the name are resolved in full. The rest are read
 * for their declarations alone, which keeps a rename in a large project close
 * to the cost of one in a small one.</p>
 *
 * <p>Close it when done: the compiler reads library classes as they are asked
 * about, so the jars stay open for as long as the answers are being used.</p>
 */
public final class JavaIndex implements AutoCloseable {

    /** What the sources are compiled against. */
    public static final class Platform {
        final File library;
        final boolean explicitSymbols;
        final String classpath;
        final String javaTarget;

        /**
         * @param explicitSymbols true when {@code library} is the Java SE symbol
         *                        archive rather than {@code android.jar}
         */
        public Platform(File library, boolean explicitSymbols, String classpath, String javaTarget) {
            this.library = library;
            this.explicitSymbols = explicitSymbols;
            this.classpath = classpath == null ? "" : classpath;
            this.javaTarget = javaTarget;
        }
    }

    /** One place a name is written. */
    public static final class Occurrence {
        public final File file;
        public final int start;
        public final int end;
        public final boolean declaration;
        /** Null when the compiler could not tell what the name means. */
        final Binding binding;

        Occurrence(File file, int start, int end, boolean declaration, Binding binding) {
            this.file = file;
            this.start = start;
            this.end = end;
            this.declaration = declaration;
            this.binding = binding;
        }
    }

    /** A compiler error, reduced to what comparing two builds needs. */
    public static final class Failure {
        public final File file;
        public final int line;
        public final int start;
        public final int end;
        public final int id;
        public final String message;

        Failure(File file, CategorizedProblem problem) {
            this.file = file;
            this.line = problem.getSourceLineNumber();
            this.start = problem.getSourceStart();
            this.end = problem.getSourceEnd();
            this.id = problem.getID();
            this.message = problem.getMessage();
        }
    }

    /** Looks at a resolved file before the compiler lets go of it. */
    interface UnitVisitor {
        void visit(File file, String source, CompilationUnitDeclaration unit);
    }

    private final List<Occurrence> occurrences = new ArrayList<>();
    private final List<Failure> failures = new ArrayList<>();
    private LookupEnvironment environment;
    private FileSystem library;

    private JavaIndex() {}

    @Override public void close() {
        if (library != null) library.cleanup();
        library = null;
    }

    public List<Failure> failures() { return failures; }

    List<Occurrence> all() { return occurrences; }

    LookupEnvironment environment() { return environment; }

    /** Resolves every use of the given names. */
    public static JavaIndex build(Platform platform, Map<File, String> sources, String... names) {
        Set<String> wanted = new HashSet<>(Arrays.asList(names));
        JavaIndex index = new JavaIndex();
        index.run(platform, sources, wanted, (file, text, unit) -> {
            Collector collector = new Collector(file, text, wanted);
            collector.collect(unit);
            index.occurrences.addAll(collector.found.values());
        });
        return index;
    }

    /** Resolves the files containing any of {@code words} and hands each to {@code visitor}. */
    static JavaIndex visit(Platform platform, Map<File, String> sources, Collection<String> words,
                           UnitVisitor visitor) {
        JavaIndex index = new JavaIndex();
        index.run(platform, sources, words, visitor);
        return index;
    }

    /** The occurrence the caret is on or directly behind, or null. */
    public Occurrence at(File file, int offset) {
        for (Occurrence o : occurrences) {
            if (o.file.equals(file) && offset >= o.start && offset <= o.end) return o;
        }
        return null;
    }

    static boolean containsWord(String text, String word) {
        for (int at = text.indexOf(word); at >= 0; at = text.indexOf(word, at + 1)) {
            boolean left = at == 0 || !Character.isJavaIdentifierPart(text.charAt(at - 1));
            int end = at + word.length();
            boolean right = end >= text.length() || !Character.isJavaIdentifierPart(text.charAt(end));
            if (left && right) return true;
        }
        return false;
    }

    // ── Running the compiler ────────────────────────────────────────────────

    private void run(Platform platform, Map<File, String> sources, Collection<String> words,
                     UnitVisitor visitor) {
        Map<String, File> byName = new LinkedHashMap<>();
        for (File file : sources.keySet()) byName.put(file.getAbsolutePath(), file);

        StringWriter log = new StringWriter();
        PrintWriter writer = new PrintWriter(log, true);
        Main main = new Main(writer, writer, false, null, null) {
            @Override
            protected ArrayList<FileSystem.Classpath> handleBootclasspath(
                    ArrayList<String> paths, String encoding) {
                return platform.explicitSymbols ? new ArrayList<>()
                        : super.handleBootclasspath(paths, encoding);
            }

            @Override
            public CompilationUnit[] getCompilationUnits() {
                List<CompilationUnit> units = new ArrayList<>();
                for (Map.Entry<String, File> e : byName.entrySet()) {
                    // Straight from memory: an editor's unsaved text counts, and
                    // the result of a refactoring can be checked before it exists.
                    units.add(new CompilationUnit(sources.get(e.getValue()).toCharArray(),
                            e.getKey(), "UTF-8"));
                }
                return units.toArray(new CompilationUnit[0]);
            }

            @Override
            public void performCompilation() {
                library = getLibraryAccess();
                compilerOptions = new CompilerOptions(options);
                // Javadoc is resolved for the names in it, not for its style.
                compilerOptions.docCommentSupport = true;
                compilerOptions.performMethodsFullRecovery = false;
                compilerOptions.performStatementsRecovery = true;
                ICompilerRequestor requestor = result -> {
                    CategorizedProblem[] problems = result.getErrors();
                    if (problems == null) return;
                    File file = byName.get(new String(result.getFileName()));
                    for (CategorizedProblem p : problems) failures.add(new Failure(file, p));
                };
                Compiler compiler = new Compiler(library, getHandlingPolicy(), compilerOptions,
                        requestor, getProblemFactory(), out, null) {
                    @Override
                    public void process(CompilationUnitDeclaration unit, int i) {
                        resolveOnly(this, unit, byName, sources, words, visitor);
                    }
                };
                compiler.useSingleThread = true;
                environment = compiler.lookupEnvironment;
                batchCompiler = compiler;
                compiler.compile(getCompilationUnits());
            }
        };

        List<String> args = new ArrayList<>(Arrays.asList(
                EcjCompiler.ecjVersionFlags(platform.javaTarget)));
        args.add("-proc:none");
        args.add("-nowarn");
        args.add("-enableJavadoc");
        String classpath = EcjCompiler.filterClasspath(platform.classpath);
        if (classpath == null) classpath = "";
        boolean modular = platform.javaTarget != null && !platform.javaTarget.startsWith("1.");
        if (modular || platform.explicitSymbols) {
            args.add("-classpath");
            args.add(platform.library.getAbsolutePath()
                    + (classpath.isEmpty() ? "" : File.pathSeparator + classpath));
        } else {
            args.add("-bootclasspath");
            args.add(platform.library.getAbsolutePath());
            if (!classpath.isEmpty()) {
                args.add("-classpath");
                args.add(classpath);
            }
        }
        args.add("-d");
        args.add("none");
        args.addAll(byName.keySet());

        try {
            main.compile(args.toArray(new String[0]));
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
        if (environment == null) {
            throw new IllegalStateException("The compiler did not start: " + log.toString().trim());
        }
    }

    private static void resolveOnly(Compiler compiler, CompilationUnitDeclaration unit,
                                    Map<String, File> byName, Map<File, String> sources,
                                    Collection<String> words, UnitVisitor visitor) {
        File file = byName.get(new String(unit.getFileName()));
        String text = file == null ? null : sources.get(file);
        boolean relevant = false;
        if (text != null) {
            for (String word : words) {
                if (containsWord(text, word)) { relevant = true; break; }
            }
        }
        if (relevant) {
            compiler.lookupEnvironment.unitBeingCompleted = unit;
            compiler.parser.getMethodBodies(unit);
            if (unit.scope != null) {
                unit.scope.faultInTypes();
                unit.scope.verifyMethods(compiler.lookupEnvironment.methodVerifier());
            }
            unit.resolve();
            if (unit.scope != null) visitor.visit(file, text, unit);
            // Flow analysis reports what resolving alone does not: a variable
            // read before it is set, an exception nobody catches.
            unit.analyseCode();
            compiler.lookupEnvironment.unitBeingCompleted = null;
        }
        unit.finalizeProblems();
        unit.compilationResult.totalUnitsKnown = compiler.totalUnits;
    }

    // ── Reading the resolved tree ───────────────────────────────────────────

    /** Finds the wanted names in one file, with what each is bound to. */
    private static final class Collector extends ASTVisitor {
        private final File file;
        private final String text;
        private final Set<String> wanted;
        /** By offset: the compiler invents nodes that share a position with a real one. */
        final TreeMap<Integer, Occurrence> found = new TreeMap<>();

        Collector(File file, String text, Set<String> wanted) {
            this.file = file;
            this.text = text;
            this.wanted = wanted;
        }

        void collect(CompilationUnitDeclaration unit) {
            if (unit.imports != null) {
                for (ImportReference ref : unit.imports) importNames(ref, unit.scope);
            }
            unit.traverse(this, unit.scope);
        }

        private boolean want(char[] name) {
            return name != null && wanted.contains(new String(name));
        }

        private void add(char[] name, int start, Binding binding, boolean declaration) {
            if (!want(name) || start < 0) return;
            String word = new String(name);
            // A node the compiler made up points at text that says something else.
            if (!text.startsWith(word, start)) return;
            Occurrence known = found.get(start);
            if (known != null && (known.binding != null || binding == null)) return;
            if (binding != null && !binding.isValidBinding()) binding = null;
            found.put(start, new Occurrence(file, start, start + word.length(), declaration, binding));
        }

        private static int startOf(long position) { return (int) (position >>> 32); }

        private void type(TypeBinding type, char[] token, int start) {
            add(token, start, type == null ? null : JavaIndex.declared(type), false);
        }

        /** Every dotted prefix that names a type, resolved on its own. */
        private void prefixes(char[][] tokens, long[] positions, int count, Scope scope) {
            for (int i = 0; i < count; i++) {
                if (!want(tokens[i])) continue;
                Binding b = null;
                try {
                    b = scope.getTypeOrPackage(Arrays.copyOf(tokens, i + 1));
                } catch (RuntimeException ignored) {
                    // Left unresolved, which the caller reports instead of guessing.
                }
                if (b instanceof PackageBinding) continue;
                if (b instanceof TypeBinding) b = JavaIndex.declared((TypeBinding) b);
                add(tokens[i], startOf(positions[i]), b, false);
            }
        }

        private void importNames(ImportReference ref, CompilationUnitScope scope) {
            int last = ref.tokens.length - 1;
            Binding resolved = null;
            boolean known = false;
            if (scope.imports != null) {
                for (ImportBinding b : scope.imports) {
                    if (b.reference == ref) { resolved = b.getResolvedImport(); known = true; }
                }
            }
            boolean member = ref.isStatic() && (ref.bits & ASTNode.OnDemand) == 0;
            if (known && !(resolved instanceof PackageBinding)
                    && (member || (ref.bits & ASTNode.OnDemand) == 0)) {
                if (resolved instanceof TypeBinding) resolved = JavaIndex.declared((TypeBinding) resolved);
                add(ref.tokens[last], startOf(ref.sourcePositions[last]), resolved, false);
                prefixes(ref.tokens, ref.sourcePositions, last, scope);
            } else {
                prefixes(ref.tokens, ref.sourcePositions, last + 1, scope);
            }
        }

        // Declarations

        private void typeDeclaration(TypeDeclaration t) {
            if (t.binding != null && (t.bits & ASTNode.IsAnonymousType) == 0) {
                add(t.name, t.sourceStart, t.binding, true);
            }
        }

        @Override public boolean visit(TypeDeclaration t, BlockScope s) { typeDeclaration(t); return true; }
        @Override public boolean visit(TypeDeclaration t, ClassScope s) { typeDeclaration(t); return true; }
        @Override public boolean visit(TypeDeclaration t, CompilationUnitScope s) { typeDeclaration(t); return true; }

        @Override public boolean visit(MethodDeclaration m, ClassScope s) {
            add(m.selector, m.sourceStart, m.binding, true);
            return true;
        }

        @Override public boolean visit(AnnotationMethodDeclaration m, ClassScope s) {
            add(m.selector, m.sourceStart, m.binding, true);
            return true;
        }

        @Override public boolean visit(ConstructorDeclaration c, ClassScope s) {
            if (!c.isDefaultConstructor() && c.binding != null) {
                add(c.selector, c.sourceStart, c.binding.declaringClass, false);
            }
            return true;
        }

        @Override public boolean visit(FieldDeclaration f, MethodScope s) {
            add(f.name, f.sourceStart, f.binding, true);
            return true;
        }

        @Override public boolean visit(RecordComponent c, BlockScope s) {
            add(c.name, c.sourceStart, c.binding, true);
            return true;
        }

        @Override public boolean visit(LocalDeclaration l, BlockScope s) {
            add(l.name, l.sourceStart, l.binding, true);
            return true;
        }

        @Override public boolean visit(Argument a, BlockScope s) {
            add(a.name, a.sourceStart, a.binding, true);
            return true;
        }

        @Override public boolean visit(Argument a, ClassScope s) {
            add(a.name, a.sourceStart, a.binding, true);
            return true;
        }

        @Override public boolean visit(TypeParameter t, BlockScope s) {
            add(t.name, t.sourceStart, t.binding, true);
            return true;
        }

        @Override public boolean visit(TypeParameter t, ClassScope s) {
            add(t.name, t.sourceStart, t.binding, true);
            return true;
        }

        // Uses of variables and members

        private void name(SingleNameReference n) {
            Binding b = n.binding;
            if (b instanceof TypeBinding) b = JavaIndex.declared((TypeBinding) b);
            add(n.token, n.sourceStart, b, false);
        }

        @Override public boolean visit(SingleNameReference n, BlockScope s) { name(n); return true; }
        @Override public boolean visit(SingleNameReference n, ClassScope s) { name(n); return true; }
        @Override public boolean visit(JavadocSingleNameReference n, BlockScope s) { name(n); return true; }
        @Override public boolean visit(JavadocSingleNameReference n, ClassScope s) { name(n); return true; }

        private void name(QualifiedNameReference n, Scope scope) {
            Binding b = n.binding;
            if (b instanceof VariableBinding && b.isValidBinding()) {
                // a.b.c: the first variable, the types in front of it, then the
                // fields read through it one after another.
                int first = Math.max(0, n.indexOfFirstFieldBinding - 1);
                add(n.tokens[first], startOf(n.sourcePositions[first]), b, false);
                prefixes(n.tokens, n.sourcePositions, first, scope);
                for (int i = first + 1; i < n.tokens.length; i++) {
                    int other = i - first - 1;
                    FieldBinding f = n.otherBindings != null && other < n.otherBindings.length
                            ? n.otherBindings[other] : null;
                    add(n.tokens[i], startOf(n.sourcePositions[i]), f, false);
                }
            } else if (b instanceof TypeBinding && b.isValidBinding()) {
                prefixes(n.tokens, n.sourcePositions, n.tokens.length, scope);
            } else {
                for (int i = 0; i < n.tokens.length; i++) {
                    add(n.tokens[i], startOf(n.sourcePositions[i]), null, false);
                }
            }
        }

        @Override public boolean visit(QualifiedNameReference n, BlockScope s) { name(n, s); return true; }
        @Override public boolean visit(QualifiedNameReference n, ClassScope s) { name(n, s); return true; }

        private void field(FieldReference f) {
            add(f.token, startOf(f.nameSourcePosition), f.binding, false);
        }

        @Override public boolean visit(FieldReference f, BlockScope s) { field(f); return true; }
        @Override public boolean visit(FieldReference f, ClassScope s) { field(f); return true; }

        private void docField(JavadocFieldReference f) {
            add(f.token, startOf(f.nameSourcePosition),
                    f.methodBinding != null ? f.methodBinding : f.binding, false);
        }

        @Override public boolean visit(JavadocFieldReference f, BlockScope s) { docField(f); return true; }
        @Override public boolean visit(JavadocFieldReference f, ClassScope s) { docField(f); return true; }

        private void call(MessageSend m) {
            add(m.selector, startOf(m.nameSourcePosition), m.binding, false);
        }

        @Override public boolean visit(MessageSend m, BlockScope s) { call(m); return true; }
        @Override public boolean visit(JavadocMessageSend m, BlockScope s) { call(m); return true; }
        @Override public boolean visit(JavadocMessageSend m, ClassScope s) { call(m); return true; }

        @Override public boolean visit(ReferenceExpression r, BlockScope s) {
            add(r.selector, r.nameSourceStart, r.getMethodBinding(), false);
            return true;
        }

        private void pair(MemberValuePair p) { add(p.name, p.sourceStart, p.binding, false); }

        @Override public boolean visit(MemberValuePair p, BlockScope s) { pair(p); return true; }
        @Override public boolean visit(MemberValuePair p, ClassScope s) { pair(p); return true; }

        // Uses of types

        private void single(SingleTypeReference t) {
            int start = t.sourceStart;
            String word = new String(t.token);
            if (wanted.contains(word) && !text.startsWith(word, start)) {
                // A type annotation in front belongs to the node but not to the name.
                int at = text.indexOf(word, start);
                if (at >= 0 && at <= t.sourceEnd) start = at;
            }
            type(t.resolvedType, t.token, start);
        }

        @Override public boolean visit(SingleTypeReference t, BlockScope s) { single(t); return true; }
        @Override public boolean visit(SingleTypeReference t, ClassScope s) { single(t); return true; }
        @Override public boolean visit(ArrayTypeReference t, BlockScope s) { single(t); return true; }
        @Override public boolean visit(ArrayTypeReference t, ClassScope s) { single(t); return true; }
        @Override public boolean visit(ParameterizedSingleTypeReference t, BlockScope s) { single(t); return true; }
        @Override public boolean visit(ParameterizedSingleTypeReference t, ClassScope s) { single(t); return true; }
        @Override public boolean visit(JavadocSingleTypeReference t, BlockScope s) { single(t); return true; }
        @Override public boolean visit(JavadocSingleTypeReference t, ClassScope s) { single(t); return true; }
        @Override public boolean visit(JavadocArraySingleTypeReference t, BlockScope s) { single(t); return true; }
        @Override public boolean visit(JavadocArraySingleTypeReference t, ClassScope s) { single(t); return true; }

        private void qualified(QualifiedTypeReference t, Scope s) {
            prefixes(t.tokens, t.sourcePositions, t.tokens.length, s);
        }

        @Override public boolean visit(QualifiedTypeReference t, BlockScope s) { qualified(t, s); return true; }
        @Override public boolean visit(QualifiedTypeReference t, ClassScope s) { qualified(t, s); return true; }
        @Override public boolean visit(ArrayQualifiedTypeReference t, BlockScope s) { qualified(t, s); return true; }
        @Override public boolean visit(ArrayQualifiedTypeReference t, ClassScope s) { qualified(t, s); return true; }
        @Override public boolean visit(ParameterizedQualifiedTypeReference t, BlockScope s) { qualified(t, s); return true; }
        @Override public boolean visit(ParameterizedQualifiedTypeReference t, ClassScope s) { qualified(t, s); return true; }
        @Override public boolean visit(JavadocQualifiedTypeReference t, BlockScope s) { qualified(t, s); return true; }
        @Override public boolean visit(JavadocQualifiedTypeReference t, ClassScope s) { qualified(t, s); return true; }
    }

    /** The type as declared: {@code List} for {@code List<String>[]}. */
    static TypeBinding declared(TypeBinding type) {
        TypeBinding t = type.leafComponentType();
        if (t == null) t = type;
        t = t.original();
        return t == null ? type : t.unannotated();
    }
}
