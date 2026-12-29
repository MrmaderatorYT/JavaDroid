package com.ccs.javadroid.tools.refactor;

import org.eclipse.jdt.internal.compiler.ast.ConstructorDeclaration;
import org.eclipse.jdt.internal.compiler.lookup.Binding;
import org.eclipse.jdt.internal.compiler.lookup.FieldBinding;
import org.eclipse.jdt.internal.compiler.lookup.LocalVariableBinding;
import org.eclipse.jdt.internal.compiler.lookup.LookupEnvironment;
import org.eclipse.jdt.internal.compiler.lookup.MethodBinding;
import org.eclipse.jdt.internal.compiler.lookup.MethodScope;
import org.eclipse.jdt.internal.compiler.lookup.MethodVerifier;
import org.eclipse.jdt.internal.compiler.lookup.RecordComponentBinding;
import org.eclipse.jdt.internal.compiler.lookup.ReferenceBinding;
import org.eclipse.jdt.internal.compiler.lookup.TypeBinding;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Renames what the caret is on, and finds where it is used.
 *
 * <p>A method is renamed together with everything it overrides and everything
 * that overrides it, and a record component together with its accessor and the
 * parameter of its canonical constructor: each of these is one name to the
 * language, written in several places.</p>
 */
public final class JavaRename {

    private JavaRename() {}

    public static Refactoring plan(JavaIndex.Platform platform, Map<File, String> sources,
                                   File file, int offset, String newName) {
        String oldName = wordAt(sources.get(file), offset);
        if (oldName.isEmpty() || oldName.equals(newName)) {
            return Refactoring.refuse(Refactoring.Refusal.NOTHING_HERE, "");
        }
        try (JavaIndex before = JavaIndex.build(platform, sources, oldName, newName)) {
            return plan(platform, sources, before, file, offset, oldName, newName);
        }
    }

    private static Refactoring plan(JavaIndex.Platform platform, Map<File, String> sources,
                                    JavaIndex before, File file, int offset, String oldName,
                                    String newName) {
        JavaIndex.Occurrence target = before.at(file, offset);
        if (target == null || target.binding == null) {
            return Refactoring.refuse(Refactoring.Refusal.NOTHING_HERE, oldName);
        }
        Group group = new Group(before, target.binding);
        if (group.library != null) {
            return Refactoring.refuse(Refactoring.Refusal.LIBRARY, group.library);
        }

        List<Refactoring.Edit> edits = new ArrayList<>();
        List<JavaIndex.Occurrence> unresolved = new ArrayList<>();
        boolean declared = false;
        for (JavaIndex.Occurrence o : before.all()) {
            if (!oldName.equals(textOf(sources, o))) continue;
            if (o.binding == null) { unresolved.add(o); continue; }
            if (!group.contains(o.binding)) continue;
            declared |= o.declaration;
            edits.add(new Refactoring.Edit(o.file, o.start, o.end, newName));
        }
        if (!declared) return Refactoring.refuse(Refactoring.Refusal.LIBRARY, oldName);

        File from = null, to = null;
        if (target.binding instanceof ReferenceBinding
                && ((ReferenceBinding) target.binding).enclosingType() == null) {
            for (JavaIndex.Occurrence o : before.all()) {
                if (o.declaration && o.binding == target.binding
                        && o.file.getName().equals(oldName + ".java")) {
                    from = o.file;
                    to = new File(o.file.getParentFile(), newName + ".java");
                }
            }
            if (to != null && (sources.containsKey(to) || to.exists())) {
                return Refactoring.refuse(Refactoring.Refusal.CONFLICT, to.getName());
            }
        }

        Refactoring plan = Refactoring.of(edits, from, to, unresolved);
        Refactoring problem = verify(platform, sources, before, plan, oldName, newName);
        return problem != null ? problem : plan;
    }

    /** Every place that means the same thing as the name at the caret, or null. */
    public static List<JavaIndex.Occurrence> usages(JavaIndex.Platform platform,
                                                    Map<File, String> sources, File file, int offset) {
        String name = wordAt(sources.get(file), offset);
        if (name.isEmpty()) return null;
        try (JavaIndex index = JavaIndex.build(platform, sources, name)) {
            JavaIndex.Occurrence target = index.at(file, offset);
            if (target == null || target.binding == null) return null;
            Group group = new Group(index, target.binding);
            List<JavaIndex.Occurrence> out = new ArrayList<>();
            for (JavaIndex.Occurrence o : index.all()) {
                if (o.binding != null && group.contains(o.binding)) out.add(o);
            }
            return out;
        }
    }

    public static String wordAt(String text, int offset) {
        if (text == null || offset < 0 || offset > text.length()) return "";
        int start = offset, end = offset;
        while (start > 0 && Character.isJavaIdentifierPart(text.charAt(start - 1))) start--;
        while (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) end++;
        return text.substring(start, end);
    }

    private static String textOf(Map<File, String> sources, JavaIndex.Occurrence o) {
        return sources.get(o.file).substring(o.start, o.end);
    }

    /**
     * Compiles the result and compares.
     *
     * <p>No new errors is not enough: a field renamed to the name of a local
     * still compiles where the local hides it, and quietly reads the wrong
     * variable. So the names are resolved again, and exactly the places that
     * were edited have to belong together, no more and no fewer.</p>
     */
    private static Refactoring verify(JavaIndex.Platform platform, Map<File, String> sources,
                                      JavaIndex before, Refactoring plan, String oldName,
                                      String newName) {
        Map<File, String> renamed = plan.after(sources);
        try (JavaIndex after = JavaIndex.build(platform, renamed, oldName, newName)) {
            return compare(before, after, renamed, plan, newName.length() - oldName.length());
        }
    }

    private static Refactoring compare(JavaIndex before, JavaIndex after, Map<File, String> renamed,
                                       Refactoring plan, int delta) {
        JavaIndex.Failure failure = Refactoring.newFailure(before, after, plan.renameFrom, plan.renameTo);
        if (failure != null) {
            return Refactoring.refuse(Refactoring.Refusal.CONFLICT, Refactoring.describe(failure));
        }

        Set<String> expected = new HashSet<>();
        for (Refactoring.Edit e : plan.edits) {
            int shift = 0;
            for (Refactoring.Edit other : plan.edits) {
                if (other.file.equals(e.file) && other.start < e.start) shift += delta;
            }
            File file = e.file.equals(plan.renameFrom) ? plan.renameTo : e.file;
            expected.add(file + "@" + (e.start + shift));
        }
        Group group = null;
        for (JavaIndex.Occurrence o : after.all()) {
            if (o.declaration && o.binding != null && expected.contains(o.file + "@" + o.start)) {
                group = new Group(after, o.binding);
                break;
            }
        }
        for (JavaIndex.Occurrence o : after.all()) {
            boolean edited = expected.remove(o.file + "@" + o.start);
            boolean same = group != null && o.binding != null && group.contains(o.binding);
            if (edited != same) {
                return Refactoring.refuse(Refactoring.Refusal.CHANGES_MEANING, o.file.getName()
                        + ":" + Refactoring.lineOf(renamed.get(o.file), o.start));
            }
        }
        return expected.isEmpty() ? null
                : Refactoring.refuse(Refactoring.Refusal.CHANGES_MEANING, "");
    }

    /** The declarations that share one name and have to change together. */
    static final class Group {
        private final Object key;
        private final Set<MethodBinding> family;
        /** What fixes the name from outside the project, or null. */
        final String library;

        Group(JavaIndex index, Binding target) {
            key = canonical(target);
            if (!(key instanceof MethodBinding)) {
                family = null;
                ReferenceBinding owner = key instanceof FieldBinding ? ((FieldBinding) key).declaringClass
                        : key instanceof ReferenceBinding ? (ReferenceBinding) key : null;
                library = owner != null && owner.isBinaryBinding() ? readable(owner) : null;
                return;
            }
            family = Collections.newSetFromMap(new IdentityHashMap<>());
            family.add((MethodBinding) key);
            List<MethodBinding> declared = new ArrayList<>();
            for (JavaIndex.Occurrence o : index.all()) {
                if (o.declaration && canonical(o.binding) instanceof MethodBinding) {
                    declared.add((MethodBinding) canonical(o.binding));
                }
            }
            LookupEnvironment env = index.environment();
            for (boolean grown = true; grown; ) {
                grown = false;
                for (MethodBinding m : declared) {
                    if (family.contains(m)) continue;
                    for (MethodBinding f : family) {
                        if (overrides(m, f, env) || overrides(f, m, env)) { grown = true; break; }
                    }
                    if (grown) { family.add(m); break; }
                }
            }
            String outside = null;
            for (MethodBinding m : family) {
                if (m.declaringClass.isBinaryBinding()) outside = readable(m.declaringClass);
                else if (outside == null) outside = overriddenInLibrary(m, env);
            }
            library = outside;
        }

        boolean contains(Binding b) {
            Object other = canonical(b);
            if (family != null) return other instanceof MethodBinding && family.contains(other);
            return key instanceof Component ? key.equals(other) : key == other;
        }

        int size() { return family == null ? 1 : family.size(); }

        private static String overriddenInLibrary(MethodBinding m, LookupEnvironment env) {
            if (m.isStatic() || m.isPrivate() || m.isConstructor()) return null;
            List<ReferenceBinding> open = new ArrayList<>();
            Set<ReferenceBinding> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            open.add(m.declaringClass);
            // An interface does not extend Object, yet its toString() is Object's.
            if (m.declaringClass.isInterface()) {
                ReferenceBinding object = env.getType(new char[][]{
                        "java".toCharArray(), "lang".toCharArray(), "Object".toCharArray()});
                if (object != null) open.add(object);
            }
            while (!open.isEmpty()) {
                ReferenceBinding type = open.remove(open.size() - 1);
                if (type == null || !seen.add(type)) continue;
                if (type.isBinaryBinding()) {
                    for (MethodBinding other : type.getMethods(m.selector)) {
                        if (other.isPrivate() || other.isStatic()) continue;
                        if (other.parameters.length == m.parameters.length
                                && (m.declaringClass.isInterface() || overrides(m, other.original(), env))) {
                            return readable((ReferenceBinding) JavaIndex.declared(type));
                        }
                    }
                }
                open.add(type.superclass());
                ReferenceBinding[] interfaces = type.superInterfaces();
                if (interfaces != null) Collections.addAll(open, interfaces);
            }
            return null;
        }

        private static boolean overrides(MethodBinding sub, MethodBinding sup, LookupEnvironment env) {
            if (sub == sup || sub.isStatic() || sup.isStatic() || sub.isPrivate() || sup.isPrivate()
                    || sub.parameters.length != sup.parameters.length) return false;
            if (sub.declaringClass.findSuperTypeOriginatingFrom(sup.declaringClass) == null) return false;
            return MethodVerifier.doesMethodOverride(sub, sup, env);
        }

        private static String readable(ReferenceBinding type) {
            return new String(type.readableName());
        }
    }

    /** One component of one record, however it is being referred to. */
    private static final class Component {
        final ReferenceBinding record;
        final String name;

        Component(ReferenceBinding record, char[] name) {
            this.record = (ReferenceBinding) JavaIndex.declared(record);
            this.name = new String(name);
        }

        @Override public boolean equals(Object o) {
            return o instanceof Component && ((Component) o).record == record
                    && ((Component) o).name.equals(name);
        }

        @Override public int hashCode() { return Objects.hash(System.identityHashCode(record), name); }
    }

    private static Object canonical(Binding b) {
        if (b instanceof RecordComponentBinding) {
            return new Component(((RecordComponentBinding) b).declaringRecord, ((RecordComponentBinding) b).name);
        }
        if (b instanceof FieldBinding) {
            FieldBinding f = ((FieldBinding) b).original();
            if (f.declaringClass != null && f.declaringClass.isRecord() && !f.isStatic()) {
                return new Component(f.declaringClass, f.name);
            }
            return f;
        }
        if (b instanceof MethodBinding) {
            MethodBinding m = ((MethodBinding) b).original();
            if (m.declaringClass != null && m.declaringClass.isRecord() && m.parameters.length == 0
                    && !m.isStatic() && hasComponent(m.declaringClass, m.selector)) {
                return new Component(m.declaringClass, m.selector);
            }
            return m;
        }
        if (b instanceof LocalVariableBinding) {
            LocalVariableBinding v = (LocalVariableBinding) b;
            MethodScope scope = v.declaringScope == null ? null : v.declaringScope.methodScope();
            if (v.isParameter() && scope != null && scope.referenceContext instanceof ConstructorDeclaration) {
                ConstructorDeclaration c = (ConstructorDeclaration) scope.referenceContext;
                if (c.binding != null
                        && (c.binding.isCanonicalConstructor() || c.binding.isCompactConstructor())
                        && hasComponent(c.binding.declaringClass, v.name)) {
                    return new Component(c.binding.declaringClass, v.name);
                }
            }
            return v;
        }
        return b instanceof TypeBinding ? JavaIndex.declared((TypeBinding) b) : b;
    }

    private static boolean hasComponent(ReferenceBinding record, char[] name) {
        RecordComponentBinding[] components = record.components();
        if (components == null) return false;
        for (RecordComponentBinding c : components) {
            if (Arrays.equals(c.name, name)) return true;
        }
        return false;
    }
}
