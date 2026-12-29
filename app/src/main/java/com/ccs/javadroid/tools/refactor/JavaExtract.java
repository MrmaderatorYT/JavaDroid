package com.ccs.javadroid.tools.refactor;

import org.eclipse.jdt.internal.compiler.ASTVisitor;
import org.eclipse.jdt.internal.compiler.ast.*;
import org.eclipse.jdt.internal.compiler.lookup.*;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Extract Variable, Extract Method and Inline Method.
 *
 * <p>All three work on the compiler's own tree of the file, and each result is
 * compiled before it is offered. What compiling cannot catch — an expression
 * that would run once instead of on every turn of a loop — is refused up
 * front.</p>
 */
public final class JavaExtract {

    private JavaExtract() {}

    // ── Extract Variable ────────────────────────────────────────────────────

    public static Refactoring variable(JavaIndex.Platform platform, Map<File, String> sources,
                                       File file, int from, int to, String name) {
        String text = sources.get(file);
        int[] range = trim(text, from, to);
        if (range == null) return Refactoring.refuse(Refactoring.Refusal.NOTHING_HERE, "");

        List<List<Refactoring.Edit>> candidates = new ArrayList<>();
        Refactoring[] refused = {null};
        try (JavaIndex before = JavaIndex.visit(platform, sources, wordsOf(file), only(file, (unit) -> {
            Outline o = new Outline(text, unit);
            Expression expression = o.expressionAt(range[0], range[1]);
            if (expression == null) return;
            Placed statement = o.innermostStatement(range[0], range[1]);
            if (statement == null || o.targets.contains(expression)) {
                refused[0] = Refactoring.refuse(Refactoring.Refusal.NOTHING_HERE, "");
                return;
            }
            for (int[] hazard : o.hazards) {
                if (hazard[0] >= statement.start && hazard[0] <= range[0] && hazard[1] >= range[1]) {
                    refused[0] = Refactoring.refuse(Refactoring.Refusal.EVALUATED_ELSEWHERE, "");
                    return;
                }
            }
            String value = text.substring(range[0], range[1]);
            String indent = indentAt(text, statement.start);
            boolean whole = statement.start == range[0]
                    && text.substring(range[1], statement.end).trim().equals(";");
            for (String type : typeNames(expression.resolvedType, platform.javaTarget)) {
                String declaration = type + " " + name + " = " + value + ";";
                candidates.add(whole
                        ? Collections.singletonList(new Refactoring.Edit(file, statement.start,
                                statement.end, declaration))
                        : Arrays.asList(
                                new Refactoring.Edit(file, statement.start, statement.start,
                                        declaration + "\n" + indent),
                                new Refactoring.Edit(file, range[0], range[1], name)));
            }
        }))) {
            if (refused[0] != null) return refused[0];
            if (candidates.isEmpty()) return Refactoring.refuse(Refactoring.Refusal.NOTHING_HERE, "");
            return firstThatCompiles(platform, sources, before, file, candidates);
        }
    }

    // ── Extract Method ──────────────────────────────────────────────────────

    public static Refactoring method(JavaIndex.Platform platform, Map<File, String> sources,
                                     File file, int from, int to, String name) {
        String text = sources.get(file);
        int[] range = trim(text, from, to);
        if (range == null) return Refactoring.refuse(Refactoring.Refusal.NOTHING_HERE, "");

        List<List<Refactoring.Edit>> candidates = new ArrayList<>();
        Refactoring[] refused = {null};
        try (JavaIndex before = JavaIndex.visit(platform, sources, wordsOf(file), only(file, (unit) -> {
            Outline o = new Outline(text, unit);
            List<Placed> selected = o.statementsCovering(range[0], range[1]);
            AbstractMethodDeclaration method = o.methodAround(range[0], range[1]);
            if (selected.isEmpty() || method == null) return;
            int start = selected.get(0).start;
            int end = selected.get(selected.size() - 1).end;

            // What goes in and what has to come back out.
            Set<LocalVariableBinding> parameters = new LinkedHashSet<>();
            Set<LocalVariableBinding> results = new LinkedHashSet<>();
            for (LocalUse use : o.locals) {
                boolean usedInside = use.offset >= start && use.offset < end;
                int declaredAt = use.binding.declaration.sourceStart;
                boolean declaredInside = declaredAt >= start && declaredAt < end;
                if (usedInside && !declaredInside
                        && declaredAt >= method.declarationSourceStart) {
                    parameters.add(use.binding);
                }
                if (!usedInside && declaredInside) results.add(use.binding);
            }
            for (LocalUse write : o.locals) {
                if (!write.write || write.offset < start || write.offset >= end
                        || !parameters.contains(write.binding)) continue;
                // On the next turn of a loop the extracted code reads it again itself.
                boolean needed = o.inLoop(start, end);
                for (LocalUse other : o.locals) {
                    needed |= other.binding == write.binding && other.offset >= end;
                }
                if (needed) results.add(write.binding);
            }
            if (results.size() > 1) {
                List<String> names = new ArrayList<>();
                for (LocalVariableBinding r : results) names.add(new String(r.name));
                refused[0] = Refactoring.refuse(Refactoring.Refusal.SEVERAL_RESULTS,
                        String.join(", ", names));
                return;
            }

            Placed last = selected.get(selected.size() - 1);
            boolean returns = false;
            for (ReturnStatement r : o.returns) {
                if (r.sourceStart >= start && r.sourceStart < end) returns = true;
            }
            boolean returnsValue = returns && last.node instanceof ReturnStatement
                    && ((ReturnStatement) last.node).expression != null;
            if (returns && (!returnsValue || !results.isEmpty())) {
                refused[0] = Refactoring.refuse(Refactoring.Refusal.EARLY_EXIT, "");
                return;
            }

            LocalVariableBinding result = results.isEmpty() ? null : results.iterator().next();
            String returnType = "void";
            if (returnsValue && method instanceof MethodDeclaration) {
                TypeReference declared = ((MethodDeclaration) method).returnType;
                returnType = text.substring(declared.sourceStart, endOfType(text, declared));
            } else if (result != null) {
                returnType = sourceType(text, result);
            }

            List<String> declared = new ArrayList<>(), passed = new ArrayList<>();
            for (LocalVariableBinding p : parameters) {
                declared.add(sourceType(text, p) + " " + new String(p.name));
                passed.add(new String(p.name));
            }
            String indent = indentAt(text, start);
            String methodIndent = indentAt(text, method.declarationSourceStart);
            String call = name + "(" + String.join(", ", passed) + ");";
            if (returnsValue) {
                call = "return " + call;
            } else if (result != null) {
                boolean fresh = result.declaration.sourceStart >= start;
                call = (fresh ? returnType + " " : "") + new String(result.name) + " = " + call;
            }

            String step = indent.startsWith(methodIndent) && indent.length() > methodIndent.length()
                    ? indent.substring(methodIndent.length()) : "    ";
            if (step.length() > 4 && step.charAt(0) == ' ') step = "    ";
            StringBuilder body = new StringBuilder(methodIndent + step
                    + reindent(text.substring(start, end), indent, methodIndent + step) + "\n");
            if (result != null) {
                body.append(methodIndent).append(step).append("return ")
                        .append(new String(result.name)).append(";\n");
            }
            String generics = "";
            if (method.typeParameters() != null && method.typeParameters().length > 0) {
                TypeParameter[] all = method.typeParameters();
                int open = text.lastIndexOf('<', all[0].sourceStart);
                int close = matching(text, open, '<', '>');
                if (open >= 0 && close > open) generics = text.substring(open, close + 1) + " ";
            }
            String head = "private " + (method.isStatic() ? "static " : "") + generics + returnType
                    + " " + name + "(" + String.join(", ", declared) + ")";
            List<String> throwsClauses = new ArrayList<>();
            throwsClauses.add("");
            if (method.thrownExceptions != null && method.thrownExceptions.length > 0) {
                TypeReference[] all = method.thrownExceptions;
                throwsClauses.add(" throws " + text.substring(all[0].sourceStart,
                        all[all.length - 1].sourceEnd + 1));
            }
            for (String thrown : throwsClauses) {
                candidates.add(Arrays.asList(
                        new Refactoring.Edit(file, start, end, call),
                        new Refactoring.Edit(file, method.declarationSourceEnd + 1,
                                method.declarationSourceEnd + 1, "\n\n" + methodIndent + head + thrown
                                + " {\n" + body + methodIndent + "}")));
            }
        }))) {
            if (refused[0] != null) return refused[0];
            if (candidates.isEmpty()) return Refactoring.refuse(Refactoring.Refusal.NOTHING_HERE, "");
            return firstThatCompiles(platform, sources, before, file, candidates);
        }
    }

    // ── Inline Method ───────────────────────────────────────────────────────

    public static Refactoring inline(JavaIndex.Platform platform, Map<File, String> sources,
                                     File file, int offset) {
        String name = JavaRename.wordAt(sources.get(file), offset);
        if (name.isEmpty()) return Refactoring.refuse(Refactoring.Refusal.NOTHING_HERE, "");

        Map<File, Outline> outlines = new LinkedHashMap<>();
        try (JavaIndex names = JavaIndex.build(platform, sources, name);
             JavaIndex before = JavaIndex.visit(platform, sources, Collections.singleton(name),
                     (f, text, unit) -> outlines.put(f, new Outline(text, unit)))) {
            JavaIndex.Occurrence target = names.at(file, offset);
            if (target == null || !(target.binding instanceof MethodBinding)) {
                return Refactoring.refuse(Refactoring.Refusal.NOTHING_HERE, name);
            }
            JavaRename.Group group = new JavaRename.Group(names, target.binding);
            if (group.library != null) {
                return Refactoring.refuse(Refactoring.Refusal.LIBRARY, group.library);
            }
            File home = null;
            int declaredAt = -1;
            for (JavaIndex.Occurrence o : names.all()) {
                if (o.binding == null || !group.contains(o.binding) || !o.declaration) continue;
                if (home != null) return Refactoring.refuse(Refactoring.Refusal.CANNOT_INLINE, name);
                home = o.file;
                declaredAt = o.start;
            }
            if (home == null) return Refactoring.refuse(Refactoring.Refusal.LIBRARY, name);
            for (JavaIndex.Occurrence o : names.all()) {
                if (o.binding != null && group.contains(o.binding) && !o.file.equals(home)) {
                    return Refactoring.refuse(Refactoring.Refusal.CANNOT_INLINE, o.file.getName());
                }
            }
            List<Refactoring.Edit> edits = inlineEdits(home, sources.get(home), outlines.get(home),
                    declaredAt, group, names);
            if (edits == null) return Refactoring.refuse(Refactoring.Refusal.CANNOT_INLINE, name);
            return firstThatCompiles(platform, sources, before, null, Collections.singletonList(edits));
        }
    }

    private static List<Refactoring.Edit> inlineEdits(File file, String text, Outline o, int declaredAt,
                                                      JavaRename.Group group, JavaIndex names) {
        MethodDeclaration method = null;
        for (AbstractMethodDeclaration m : o.methods) {
            if (m.sourceStart == declaredAt && m instanceof MethodDeclaration) method = (MethodDeclaration) m;
        }
        if (method == null || method.statements == null || method.isAbstract()
                || method.typeParameters != null) return null;

        // Either one expression, or statements that hand nothing back.
        Expression value = null;
        if (method.statements.length == 1) {
            Statement only = method.statements[0];
            if (only instanceof ReturnStatement) value = ((ReturnStatement) only).expression;
            else if (only instanceof Expression) value = (Expression) only;
        }
        if (value == null) {
            for (ReturnStatement r : o.returns) {
                if (r.sourceStart >= method.bodyStart && r.sourceStart <= method.bodyEnd) return null;
            }
        }
        for (LocalUse use : o.locals) {
            // A parameter that is assigned is a variable of its own, not its argument.
            if (use.write && use.binding.isParameter() && use.offset >= method.bodyStart
                    && use.offset <= method.bodyEnd) return null;
        }

        int calls = 0;
        for (JavaIndex.Occurrence at : names.all()) {
            if (at.binding != null && group.contains(at.binding) && !at.declaration) calls++;
        }
        List<Refactoring.Edit> edits = new ArrayList<>();
        for (MessageSend call : o.calls) {
            if (call.binding == null
                    || call.binding.original().sourceMethod() != method && !sameMethod(call, method)) continue;
            calls--;
            if (call.sourceStart >= method.declarationSourceStart
                    && call.sourceStart <= method.declarationSourceEnd) return null;   // recursive
            if (!call.receiverIsImplicitThis() && !(call.receiver instanceof ThisReference)) return null;
            if (!o.sameType(call.sourceStart, method.sourceStart)) return null;

            int from = value != null ? value.sourceStart : Outline.start(method.statements[0]);
            int to = value != null ? value.sourceEnd + 1
                    : o.end(method.statements[method.statements.length - 1]);
            String body = substitute(text, from, to, method, call, o);
            if (body == null) return null;

            Placed statement = o.innermostStatement(call.sourceStart, call.sourceEnd + 1);
            boolean alone = statement != null && statement.node == call;
            if (value == null) {
                if (!alone) return null;
                edits.add(new Refactoring.Edit(file, statement.start, statement.end, reindent(body,
                        indentAt(text, from), indentAt(text, statement.start))));
            } else if (alone) {
                if (!(value instanceof MessageSend || value instanceof Assignment
                        || value instanceof AllocationExpression)) return null;
                edits.add(new Refactoring.Edit(file, statement.start, statement.end, body + ";"));
            } else {
                boolean compound = !simple(value) && !(value instanceof MessageSend);
                TypeBinding returned = method.binding.returnType;
                if (returned.isBaseType() && value.resolvedType != returned) {
                    body = "(" + new String(returned.readableName()) + ") "
                            + (compound ? "(" + body + ")" : body);
                    compound = true;
                }
                edits.add(new Refactoring.Edit(file, call.sourceStart, call.sourceEnd + 1,
                        compound ? "(" + body + ")" : body));
            }
        }
        // A method reference, or a call this could not follow, still needs it.
        if (calls != 0) return null;

        int start = method.declarationSourceStart;
        while (start > 0 && (text.charAt(start - 1) == ' ' || text.charAt(start - 1) == '\t')) start--;
        int end = method.declarationSourceEnd + 1;
        if (end < text.length() && text.charAt(end) == '\r') end++;
        if (end < text.length() && text.charAt(end) == '\n') end++;
        edits.add(new Refactoring.Edit(file, start, end, ""));
        return edits;
    }

    private static boolean sameMethod(MessageSend call, MethodDeclaration method) {
        return call.binding.original() == method.binding;
    }

    /** The body with each parameter replaced by the argument, or null when that is unsafe. */
    private static String substitute(String text, int from, int to, MethodDeclaration method,
                                     MessageSend call, Outline o) {
        int count = method.arguments == null ? 0 : method.arguments.length;
        if (call.arguments == null ? count != 0 : call.arguments.length != count) return null;
        Map<Integer, Refactoring.Edit> uses = new java.util.TreeMap<>(Collections.reverseOrder());
        int complicated = 0;
        for (int i = 0; i < count; i++) {
            Expression argument = call.arguments[i];
            String given = text.substring(argument.sourceStart, argument.sourceEnd + 1);
            int seen = 0;
            for (LocalUse use : o.locals) {
                if (use.binding != method.arguments[i].binding || use.offset < from || use.offset >= to) continue;
                seen++;
                boolean wrap = !simple(argument) && !(argument instanceof MessageSend);
                uses.put(use.offset, new Refactoring.Edit(null, use.offset,
                        use.offset + use.binding.name.length, wrap ? "(" + given + ")" : given));
            }
            // Anything but a plain value has to run exactly once, and in order.
            if (!simple(argument) && (seen != 1 || ++complicated > 1)) return null;
        }
        StringBuilder body = new StringBuilder(text.substring(from, to));
        for (Refactoring.Edit e : uses.values()) body.replace(e.start - from, e.end - from, e.text);
        return body.toString();
    }

    private static boolean simple(Expression e) {
        return e instanceof SingleNameReference || e instanceof Literal || e instanceof ThisReference
                || e instanceof FieldReference && ((FieldReference) e).receiver instanceof ThisReference;
    }

    // ── Shared ──────────────────────────────────────────────────────────────

    private interface FileVisitor { void visit(CompilationUnitDeclaration unit); }

    private static JavaIndex.UnitVisitor only(File wanted, FileVisitor visitor) {
        return (file, text, unit) -> { if (file.equals(wanted)) visitor.visit(unit); };
    }

    /** A word every version of this one file contains, so that it alone is resolved. */
    private static Set<String> wordsOf(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        Set<String> words = new LinkedHashSet<>();
        words.add(dot > 0 ? name.substring(0, dot) : name);
        words.addAll(Arrays.asList("class", "interface", "enum", "record"));
        return words;
    }

    private static Refactoring firstThatCompiles(JavaIndex.Platform platform, Map<File, String> sources,
                                                 JavaIndex before, File file,
                                                 List<List<Refactoring.Edit>> candidates) {
        JavaIndex.Failure failure = null;
        Set<String> words = new LinkedHashSet<>(Arrays.asList("class", "interface", "enum", "record"));
        for (List<Refactoring.Edit> edits : candidates) {
            Refactoring plan = Refactoring.of(edits);
            try (JavaIndex after = JavaIndex.visit(platform, plan.after(sources), words,
                    (f, t, u) -> { })) {
                // Everything is resolved after, only some files before, so an old
                // error elsewhere is not held against this change.
                Set<File> touched = plan.apply(sources).keySet();
                after.failures().removeIf(f -> !touched.contains(f.file));
                failure = Refactoring.newFailure(before, after, null, null);
            }
            if (failure == null) return plan;
        }
        return Refactoring.refuse(Refactoring.Refusal.CONFLICT, Refactoring.describe(failure));
    }

    /** How the type may be written, the most readable first. */
    private static List<String> typeNames(TypeBinding type, String javaTarget) {
        List<String> names = new ArrayList<>();
        if (type == null || type == TypeBinding.VOID || type == TypeBinding.NULL) return names;
        String shortName = new String(type.shortReadableName());
        boolean spelled = shortName.matches("[\\w.$<>\\[\\], ?&]+") && !shortName.contains("capture")
                && !shortName.contains("&");
        if (spelled) names.add(shortName);
        boolean hasVar = javaTarget == null || !javaTarget.startsWith("1.")
                && Integer.parseInt(javaTarget.replaceAll("\\D.*", "")) >= 10;
        if (hasVar) names.add("var");
        if (spelled) names.add(new String(type.readableName()));
        return names;
    }

    private static String sourceType(String text, LocalVariableBinding v) {
        TypeReference written = v.declaration.type;
        if (written != null && !"var".equals(written.toString()) && written.sourceStart >= 0
                && written.sourceStart < v.declaration.sourceStart) {
            String type = text.substring(written.sourceStart, endOfType(text, written)).trim();
            // int a[] keeps half of its type behind the name; String... is an array inside.
            if (!type.contains("...") && written.dimensions() == v.type.dimensions()) return type;
        }
        return new String(v.type.shortReadableName());
    }

    private static int endOfType(String text, TypeReference t) {
        int end = t.sourceEnd + 1;
        int next = end;
        while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
        if (next < text.length() && text.charAt(next) == '<') {
            int close = matching(text, next, '<', '>');
            if (close > 0) end = close + 1;
        }
        return end;
    }

    private static int matching(String text, int open, char up, char down) {
        int depth = 0;
        for (int i = Math.max(0, open); i < text.length(); i++) {
            if (text.charAt(i) == up) depth++;
            else if (text.charAt(i) == down && --depth == 0) return i;
        }
        return -1;
    }

    private static int[] trim(String text, int from, int to) {
        if (text == null) return null;
        int start = Math.max(0, Math.min(from, to)), end = Math.min(text.length(), Math.max(from, to));
        while (start < end && Character.isWhitespace(text.charAt(start))) start++;
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) end--;
        return start < end ? new int[]{start, end} : null;
    }

    private static String indentAt(String text, int offset) {
        int line = text.lastIndexOf('\n', Math.max(0, offset - 1)) + 1;
        if (offset == 0) line = 0;
        int end = line;
        while (end < offset && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) end++;
        return text.substring(line, end);
    }

    private static String reindent(String block, String from, String to) {
        String[] lines = block.split("\n", -1);
        StringBuilder out = new StringBuilder(lines[0]);
        for (int i = 1; i < lines.length; i++) {
            out.append('\n');
            out.append(lines[i].startsWith(from) ? to + lines[i].substring(from.length()) : lines[i]);
        }
        return out.toString();
    }

    /** A statement that stands in a list, where another can be put before it. */
    private static final class Placed {
        final Statement node;
        final int start;
        final int end;

        Placed(Statement node, int start, int end) {
            this.node = node;
            this.start = start;
            this.end = end;
        }
    }

    private static final class LocalUse {
        final LocalVariableBinding binding;
        final int offset;
        final boolean write;

        LocalUse(LocalVariableBinding binding, int offset, boolean write) {
            this.binding = binding;
            this.offset = offset;
            this.write = write;
        }
    }

    /** What the three refactorings need to know about one file. */
    private static final class Outline extends ASTVisitor {
        private final String text;
        final List<List<Placed>> lists = new ArrayList<>();
        final List<AbstractMethodDeclaration> methods = new ArrayList<>();
        final List<LocalUse> locals = new ArrayList<>();
        final List<ReturnStatement> returns = new ArrayList<>();
        final List<MessageSend> calls = new ArrayList<>();
        /** Code that runs zero or many times, unlike the statement around it. */
        final List<int[]> hazards = new ArrayList<>();
        final Set<Expression> targets = Collections.newSetFromMap(new IdentityHashMap<>());
        private final List<int[]> loops = new ArrayList<>();
        private final List<int[]> types = new ArrayList<>();
        private final List<Expression> expressions = new ArrayList<>();
        private final Set<Integer> writes = new LinkedHashSet<>();
        private int nested;

        Outline(String text, CompilationUnitDeclaration unit) {
            this.text = text;
            unit.traverse(this, unit.scope);
        }

        // Questions

        Expression expressionAt(int start, int end) {
            Expression best = null;
            for (Expression e : expressions) {
                if (e.resolvedType == null || e.sourceStart < 0) continue;
                int from = e.sourceStart, to = e.sourceEnd + 1;
                int a = start, b = end;
                while (a < b && (a < from || b > to) && text.charAt(a) == '(' && text.charAt(b - 1) == ')') {
                    a++;
                    b--;
                    while (a < b && Character.isWhitespace(text.charAt(a))) a++;
                    while (b > a && Character.isWhitespace(text.charAt(b - 1))) b--;
                }
                if (a == from && b == to) best = best == null ? e : best;
            }
            return best;
        }

        Placed innermostStatement(int start, int end) {
            Placed best = null;
            for (List<Placed> list : lists) {
                for (Placed p : list) {
                    if (p.start <= start && p.end >= end
                            && (best == null || p.end - p.start < best.end - best.start)) best = p;
                }
            }
            return best;
        }

        List<Placed> statementsCovering(int start, int end) {
            List<Placed> best = Collections.emptyList();
            int size = Integer.MAX_VALUE;
            for (List<Placed> list : lists) {
                List<Placed> hit = new ArrayList<>();
                for (Placed p : list) if (p.start < end && p.end > start) hit.add(p);
                if (hit.isEmpty()) continue;
                int from = hit.get(0).start, to = hit.get(hit.size() - 1).end;
                if (from <= start && to >= end && to - from < size) {
                    best = hit;
                    size = to - from;
                }
            }
            return best;
        }

        AbstractMethodDeclaration methodAround(int start, int end) {
            AbstractMethodDeclaration best = null;
            for (AbstractMethodDeclaration m : methods) {
                if (m.bodyStart <= start && m.bodyEnd + 1 >= end
                        && (best == null || m.bodyStart > best.bodyStart)) best = m;
            }
            return best;
        }

        boolean inLoop(int start, int end) {
            for (int[] l : loops) if (l[0] <= start && l[1] >= end) return true;
            return false;
        }

        boolean sameType(int a, int b) {
            return Arrays.equals(typeAround(a), typeAround(b));
        }

        private int[] typeAround(int offset) {
            int[] best = null;
            for (int[] t : types) {
                if (t[0] <= offset && t[1] >= offset && (best == null || t[0] > best[0])) best = t;
            }
            return best;
        }

        static int start(Statement s) {
            return s instanceof AbstractVariableDeclaration
                    ? ((AbstractVariableDeclaration) s).declarationSourceStart
                    : s instanceof TypeDeclaration ? ((TypeDeclaration) s).declarationSourceStart
                    : s.sourceStart;
        }

        int end(Statement s) {
            int end = s.sourceEnd;
            if (s instanceof AbstractVariableDeclaration) {
                end = Math.max(end, ((AbstractVariableDeclaration) s).declarationSourceEnd);
            } else if (s instanceof TypeDeclaration) {
                end = Math.max(end, ((TypeDeclaration) s).declarationSourceEnd);
            }
            end++;
            int next = end;
            while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
            boolean closed = end > 0 && text.charAt(end - 1) == ';';
            return !closed && !(s instanceof Block) && next < text.length() && text.charAt(next) == ';'
                    ? next + 1 : end;
        }

        // Reading

        private void list(Statement[] statements) {
            if (statements == null) return;
            List<Placed> list = new ArrayList<>();
            for (Statement s : statements) {
                if (s instanceof CaseStatement || s.sourceStart < 0) continue;
                list.add(new Placed(s, start(s), end(s)));
            }
            lists.add(list);
        }

        private void hazard(ASTNode node) {
            if (node != null) hazards.add(new int[]{node.sourceStart, node.sourceEnd + 1});
        }

        private void body(Statement s) { if (s != null && !(s instanceof Block)) hazard(s); }

        private void loop(ASTNode s) { loops.add(new int[]{s.sourceStart, s.sourceEnd + 1}); }

        private boolean seen(Expression e) { expressions.add(e); return true; }

        private boolean method(AbstractMethodDeclaration m) {
            methods.add(m);
            list(m.statements);
            return true;
        }

        private boolean type(TypeDeclaration t) {
            types.add(new int[]{t.declarationSourceStart, t.declarationSourceEnd});
            nested++;
            return true;
        }

        @Override public boolean visit(TypeDeclaration t, BlockScope s) { return type(t); }
        @Override public boolean visit(TypeDeclaration t, ClassScope s) { return type(t); }
        @Override public boolean visit(TypeDeclaration t, CompilationUnitScope s) { return type(t); }
        @Override public boolean visit(MethodDeclaration m, ClassScope s) { return method(m); }
        @Override public boolean visit(ConstructorDeclaration m, ClassScope s) {
            return m.isDefaultConstructor() ? false : method(m);
        }
        @Override public boolean visit(Block b, BlockScope s) { list(b.statements); return true; }
        @Override public boolean visit(SwitchStatement w, BlockScope s) { list(w.statements); return true; }
        @Override public boolean visit(SwitchExpression w, BlockScope s) {
            seen(w);
            list(w.statements);
            if (w.statements != null) for (Statement x : w.statements) body(x);
            return true;
        }

        @Override public boolean visit(LambdaExpression l, BlockScope s) {
            seen(l);
            if (!(l.body() instanceof Block)) hazard(l.body());
            return true;
        }

        @Override public boolean visit(IfStatement i, BlockScope s) {
            body(i.thenStatement);
            body(i.elseStatement);
            return true;
        }

        @Override public boolean visit(WhileStatement w, BlockScope s) {
            loop(w); hazard(w.condition); body(w.action);
            return true;
        }

        @Override public boolean visit(DoStatement w, BlockScope s) {
            loop(w); hazard(w.condition); body(w.action);
            return true;
        }

        @Override public boolean visit(ForStatement f, BlockScope s) {
            loop(f);
            hazard(f.condition);
            if (f.increments != null) for (Statement x : f.increments) hazard(x);
            body(f.action);
            return true;
        }

        @Override public boolean visit(ForeachStatement f, BlockScope s) {
            loop(f); body(f.action);
            return true;
        }

        @Override public boolean visit(ReturnStatement r, BlockScope s) {
            MethodScope scope = s.methodScope();
            if (scope != null && scope.referenceContext instanceof AbstractMethodDeclaration) returns.add(r);
            return true;
        }

        private void written(Expression target) {
            targets.add(target);
            writes.add(target.sourceStart);
        }

        @Override public boolean visit(Assignment a, BlockScope s) { written(a.lhs); return seen(a); }
        @Override public boolean visit(CompoundAssignment a, BlockScope s) { written(a.lhs); return seen(a); }
        @Override public boolean visit(PrefixExpression a, BlockScope s) { written(a.lhs); return seen(a); }
        @Override public boolean visit(PostfixExpression a, BlockScope s) { written(a.lhs); return seen(a); }

        @Override public boolean visit(LocalDeclaration l, BlockScope s) { return true; }

        @Override public boolean visit(SingleNameReference n, BlockScope s) {
            if (n.binding instanceof LocalVariableBinding
                    && ((LocalVariableBinding) n.binding).declaration != null) {
                locals.add(new LocalUse((LocalVariableBinding) n.binding, n.sourceStart,
                        writes.contains(n.sourceStart)));
            }
            return seen(n);
        }

        @Override public boolean visit(QualifiedNameReference n, BlockScope s) {
            if (n.binding instanceof LocalVariableBinding
                    && ((LocalVariableBinding) n.binding).declaration != null) {
                locals.add(new LocalUse((LocalVariableBinding) n.binding, n.sourceStart, false));
            }
            return seen(n);
        }

        @Override public boolean visit(MessageSend m, BlockScope s) { calls.add(m); return seen(m); }
        @Override public boolean visit(BinaryExpression e, BlockScope s) { return seen(e); }
        @Override public boolean visit(EqualExpression e, BlockScope s) { return seen(e); }
        @Override public boolean visit(AND_AND_Expression e, BlockScope s) { hazard(e.right); return seen(e); }
        @Override public boolean visit(OR_OR_Expression e, BlockScope s) { hazard(e.right); return seen(e); }
        @Override public boolean visit(ConditionalExpression e, BlockScope s) {
            hazard(e.valueIfTrue);
            hazard(e.valueIfFalse);
            return seen(e);
        }
        @Override public boolean visit(UnaryExpression e, BlockScope s) { return seen(e); }
        @Override public boolean visit(CastExpression e, BlockScope s) { return seen(e); }
        @Override public boolean visit(InstanceOfExpression e, BlockScope s) { return seen(e); }
        @Override public boolean visit(FieldReference e, BlockScope s) { return seen(e); }
        @Override public boolean visit(ArrayReference e, BlockScope s) { return seen(e); }
        @Override public boolean visit(ArrayAllocationExpression e, BlockScope s) { return seen(e); }
        @Override public boolean visit(AllocationExpression e, BlockScope s) { return seen(e); }
        @Override public boolean visit(QualifiedAllocationExpression e, BlockScope s) { return seen(e); }
        @Override public boolean visit(ClassLiteralAccess e, BlockScope s) { return seen(e); }
        @Override public boolean visit(StringLiteral e, BlockScope s) { return seen(e); }
        @Override public boolean visit(IntLiteral e, BlockScope s) { return seen(e); }
        @Override public boolean visit(LongLiteral e, BlockScope s) { return seen(e); }
        @Override public boolean visit(DoubleLiteral e, BlockScope s) { return seen(e); }
        @Override public boolean visit(FloatLiteral e, BlockScope s) { return seen(e); }
        @Override public boolean visit(CharLiteral e, BlockScope s) { return seen(e); }
        @Override public boolean visit(TrueLiteral e, BlockScope s) { return seen(e); }
        @Override public boolean visit(FalseLiteral e, BlockScope s) { return seen(e); }
    }
}
