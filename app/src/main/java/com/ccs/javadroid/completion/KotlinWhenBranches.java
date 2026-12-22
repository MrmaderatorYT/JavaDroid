package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinLexer.Lexed;
import com.ccs.javadroid.completion.KotlinLexer.Token;
import com.ccs.javadroid.completion.KotlinSourceParser.Import;
import com.ccs.javadroid.completion.KotlinSourceParser.KtCallable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;
import com.ccs.javadroid.completion.KotlinSourceParser.KtFile;
import com.ccs.javadroid.completion.KotlinTypes.ClassRef;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The cases a {@code when (subject)} does not cover yet: the entries of an
 * enum, the subclasses of a sealed type, {@code true} and {@code false}, and
 * {@code null} where the subject may be null.
 */
final class KotlinWhenBranches {

    /** One case that is missing. */
    static final class Branch {
        /** {@code is }, or empty for what is compared by value. */
        final String lead;
        /** The class in front of the name, as this file has to write it: {@code Color.}. */
        final String qualifier;
        final String name;
        /** {@code <*>} for a generic class. */
        final String tail;
        /** What the file has to import to write it, or null. */
        @Nullable final String importName;
        final boolean isClass;

        Branch(String lead, String qualifier, String name, String tail, @Nullable String importName,
               boolean isClass) {
            this.lead = lead;
            this.qualifier = qualifier;
            this.name = name;
            this.tail = tail;
            this.importName = importName;
            this.isClass = isClass;
        }

        /** The condition as it is written in front of the arrow. */
        @NonNull
        String condition() {
            return lead + qualifier + name + tail;
        }

        @Override
        public String toString() {
            return condition();
        }
    }

    private final Lexed lx;
    private final KtFile file;
    private final KotlinTypes types;
    @Nullable private final KtClass enclosing;
    final List<Branch> missing = new ArrayList<>();
    /** The {@code when} has an {@code else} already. */
    boolean hasElse;

    private KotlinWhenBranches(Lexed lx, KtFile file, KotlinTypes types, @Nullable KtClass enclosing) {
        this.lx = lx;
        this.file = file;
        this.types = types;
        this.enclosing = enclosing;
    }

    /**
     * @param open the brace the branches are in
     * @param cx   what names mean where the {@code when} stands
     * @return null when there is no subject, or its type is not one of a known set of cases
     */
    @Nullable
    static KotlinWhenBranches of(int open, @NonNull KotlinTyper.Context cx, @NonNull KotlinTypes types,
                                 @NonNull KotlinTyper typer) {
        Lexed lx = cx.lx;
        int close = open - 1;
        if (close < 1 || !lx.at(close).is(")") || lx.match[close] < 1) return null;
        int from = lx.match[close] + 1;
        if (!lx.at(from - 2).is("when")) return null;
        String type = null;
        if (lx.at(from).is("val")) {
            if (lx.at(from + 2).is(":")) {
                type = KotlinSourceParser.typeText(lx.tokens, from + 3,
                        KotlinSourceParser.typeEnd(lx, from + 3, close));
            } else if (lx.at(from + 2).is("=")) {
                from += 3;
            }
        }
        if (type == null) type = typer.typeOf(from, close, cx);
        if (type == null || type.isEmpty()) return null;

        KotlinWhenBranches out = new KotlinWhenBranches(lx, cx.file, types, cx.enclosing);
        out.collect(type);
        if (out.missing.isEmpty()) return null;
        out.removeWritten(open);
        return out;
    }

    private void collect(String type) {
        String bare = KotlinTypes.stripNullable(type);
        if (bare.equals("Boolean")) {
            value("true");
            value("false");
        } else {
            ClassRef ref = types.resolve(bare, file, enclosing);
            if (ref == null) return;
            if (ref.kotlin != null && ref.kotlin.kind == KtClass.Kind.ENUM) {
                for (KtCallable m : ref.kotlin.members) {
                    if (m.kind == KtCallable.Kind.ENUM_ENTRY) entry(ref, m.name, ref.kotlin.file.packageName);
                }
            } else if (ref.java != null && ref.java.kind == TypeInfo.Kind.ENUM) {
                for (TypeInfo.Member m : ref.java.members) {
                    if (m.kind == TypeInfo.Member.Kind.ENUM_CONSTANT) entry(ref, m.name, ref.java.packageName);
                }
            } else if (ref.kotlin != null && ref.kotlin.sealed) {
                for (KtClass c : subclasses(ref.kotlin)) subclass(c);
            }
        }
        if (!missing.isEmpty() && type.trim().endsWith("?")) value("null");
    }

    private void value(String literal) {
        missing.add(new Branch("", "", literal, "", null, false));
    }

    private void entry(ClassRef ref, String name, String packageName) {
        String qualified = ref.qualifiedName();
        boolean bare = enclosing != null && enclosing.qualifiedName.equals(qualified);
        for (Import imp : file.imports) {
            if (imp.alias == null && (imp.name.equals(qualified + ".*") || imp.name.equals(qualified + "." + name))) {
                bare = true;
            }
        }
        if (bare) {
            missing.add(new Branch("", "", name, "", null, false));
            return;
        }
        missing.add(new Branch("", written(qualified, packageName) + ".", name, "",
                toImport(qualified, packageName), false));
    }

    private void subclass(KtClass c) {
        String pkg = c.file.packageName;
        String written = written(c.qualifiedName, pkg);
        int dot = written.lastIndexOf('.');
        StringBuilder tail = new StringBuilder();
        for (int i = 0; i < c.typeParameters.size(); i++) tail.append(i == 0 ? "<*" : ", *");
        if (tail.length() > 0) tail.append('>');
        // An object is the only one of its kind, so it is compared with; a class is checked for.
        missing.add(new Branch(c.isObject() ? "" : "is ", written.substring(0, dot + 1),
                written.substring(dot + 1), tail.toString(), toImport(c.qualifiedName, pkg), true));
    }

    /** Direct subclasses of a sealed type: the language keeps them all in its own package. */
    private List<KtClass> subclasses(KtClass sealed) {
        List<KtClass> candidates = new ArrayList<>(sealed.file.classes);
        if (sealed.file != types.buffer && types.buffer.packageName.equals(sealed.file.packageName)) {
            candidates.addAll(types.buffer.classes);
        }
        if (types.project != null) {
            for (KtClass c : types.project.classes()) {
                if (c.file != sealed.file && c.file.packageName.equals(sealed.file.packageName)
                        && !types.isBufferCopy(c.file)) {
                    candidates.add(c);
                }
            }
        }
        List<KtClass> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String name : sealed.sealedSubclasses) {
            ClassRef ref = types.findQualified(name);
            if (ref != null && ref.kotlin != null && seen.add(name)) out.add(ref.kotlin);
        }
        for (KtClass c : candidates) {
            if (c.local || c == sealed || c.name.isEmpty()) continue;
            for (String parent : c.superTypes) {
                ClassRef ref = types.resolve(parent, c.file, c.outer);
                if (ref != null && ref.qualifiedName().equals(sealed.qualifiedName) && seen.add(c.qualifiedName)) {
                    out.add(c);
                }
            }
        }
        return out;
    }

    /** The class's name as this file can write it, an outer class in front where it takes one. */
    private String written(String qualifiedName, String packageName) {
        for (Import imp : file.imports) {
            if (imp.name.equals(qualifiedName)) return imp.visibleName();
        }
        for (KtClass c = enclosing; c != null; c = c.outer) {
            // Inside Shape its nested Circle needs no Shape in front.
            if (Types.packageOf(qualifiedName).equals(c.qualifiedName)) return Types.simpleName(qualifiedName);
        }
        return packageName.isEmpty() ? qualifiedName : qualifiedName.substring(packageName.length() + 1);
    }

    @Nullable
    private String toImport(String qualifiedName, String packageName) {
        if (packageName.isEmpty() || packageName.equals(file.packageName)
                || KotlinStdLibrary.isDefaultPackage(packageName)) {
            return null;
        }
        String written = written(qualifiedName, packageName);
        int dot = written.indexOf('.');
        String outermost = packageName + "." + (dot < 0 ? written : written.substring(0, dot));
        for (Import imp : file.imports) {
            if (imp.name.equals(qualifiedName) || imp.name.equals(outermost) || imp.name.equals(packageName + ".*")) {
                return null;
            }
        }
        return outermost;
    }

    /** Takes out the cases that have a branch, told by the last name of each condition. */
    private void removeWritten(int open) {
        int end = lx.match[open] > open ? lx.match[open] : lx.tokens.size() - 1;
        Set<String> written = new HashSet<>();
        String last = null;
        boolean condition = true;
        for (int i = open + 1; i < end; i++) {
            Token tok = lx.at(i);
            if (!condition) {
                // Past the arrow: on to where the branch ends.
                int next = KotlinSmartCasts.branchEnd(lx, i, end);
                condition = true;
                last = null;
                i = Math.max(i, next - 1);
                continue;
            }
            if (tok.is("->") || tok.is(",")) {
                if (last != null) written.add(last);
                last = null;
                condition = !tok.is("->");
            } else if (tok.is("else")) {
                hasElse = true;
            } else if (tok.is("<") && lx.closeAngle(i, end) > 0) {
                i = lx.closeAngle(i, end);
            } else if (tok.isIdentifier() && !tok.is("is") && !tok.is("in")) {
                last = tok.text;
            } else if (lx.match[i] > i) {
                i = lx.match[i];
                last = null;
            }
        }
        for (int i = missing.size() - 1; i >= 0; i--) {
            if (written.contains(missing.get(i).name)) missing.remove(i);
        }
    }
}
