package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinLexer.Lexed;
import com.ccs.javadroid.completion.KotlinLexer.Token;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the declarations out of a Kotlin source: its package, its imports,
 * its top-level functions and properties, and every class with what it
 * declares.
 *
 * <p>Only signatures are read. A function body is stepped over, and the
 * initializer of a property with no declared type is kept as text, to be typed
 * later and only if somebody asks — most completions never need it.</p>
 *
 * <p>The input is usually mid-edit. A declaration that does not parse is
 * skipped and whatever was understood before it is kept.</p>
 */
final class KotlinSourceParser {

    /** One import line: {@code a.b.C}, {@code a.b.*} or {@code a.b.C as D}. */
    static final class Import {
        final String name;
        @Nullable final String alias;

        Import(String name, @Nullable String alias) {
            this.name = name;
            this.alias = alias;
        }

        /** The name the import makes available, or null for a wildcard. */
        @Nullable
        String visibleName() {
            if (alias != null) return alias;
            return name.endsWith("*") ? null : Types.simpleName(name);
        }
    }

    /** A parameter of a function or of a constructor. */
    static final class Param {
        String name = "";
        @Nullable String type;
        boolean vararg;
        boolean hasDefault;
        /** Declared with {@code val} or {@code var} in a primary constructor. */
        boolean property;
        boolean mutable;
        boolean isPrivate;
    }

    /** A function, a property, an enum entry or a secondary constructor. */
    static final class KtCallable {
        enum Kind { FUNCTION, PROPERTY, ENUM_ENTRY, CONSTRUCTOR }

        final Kind kind;
        final String name;
        /** Declared return or property type; null when it has to be inferred. */
        @Nullable String type;
        /** Receiver type of an extension. */
        @Nullable String receiver;
        /** For a library's {@code fun <T : Bound> T.name()}: the bound, which says who it is for. */
        @Nullable String receiverBound;
        List<String> typeParameters = new ArrayList<>();
        List<Param> params = new ArrayList<>();
        boolean mutable;
        boolean isAbstract;
        boolean open;
        boolean override;
        boolean isPrivate;
        boolean isProtected;
        boolean deprecated;
        boolean delegated;
        boolean infix;
        boolean isConst;
        /** The body is a single expression after {@code =}. */
        boolean expressionBody;
        /** Source of the initializer or expression body, when the type is not declared. */
        @Nullable String initText;
        final KtFile file;
        @Nullable final KtClass owner;
        // Token indices; meaningful only for the file the tokens came from.
        int nameIndex = -1;
        int paramsOpen = -1;
        int bodyOpen = -1;
        int initFrom = -1;
        int initTo = -1;
        /** Index of the first token after the whole declaration. */
        int end = -1;

        KtCallable(Kind kind, String name, KtFile file, @Nullable KtClass owner) {
            this.kind = kind;
            this.name = name;
            this.file = file;
            this.owner = owner;
        }

        boolean isFunction() {
            return kind == Kind.FUNCTION;
        }

        boolean isProperty() {
            return kind == Kind.PROPERTY;
        }

        @Override
        public String toString() {
            return kind + " " + name;
        }
    }

    /** A class, interface, object, enum or annotation class. */
    static final class KtClass {
        enum Kind { CLASS, INTERFACE, OBJECT, ENUM, ANNOTATION }

        final Kind kind;
        final String name;
        final String qualifiedName;
        final KtFile file;
        @Nullable final KtClass outer;
        boolean companion;
        boolean data;
        boolean isAbstract;
        boolean open;
        boolean sealed;
        boolean inner;
        boolean isPrivate;
        boolean deprecated;
        /** Declared in a function body or as an object expression. */
        boolean local;
        final List<String> typeParameters = new ArrayList<>();
        /** As written, without constructor arguments. */
        final List<String> superTypes = new ArrayList<>();
        final List<KtCallable> members = new ArrayList<>();
        final List<KtClass> nested = new ArrayList<>();
        @Nullable KtClass companionObject;
        /** Qualified names of a sealed class's subclasses; known only for classes of libraries. */
        final List<String> sealedSubclasses = new ArrayList<>();
        boolean hasPrimaryConstructor;
        /** {@code out}, {@code in} or empty for each of {@link #typeParameters}, as declared. */
        final List<String> typeParameterVariance = new ArrayList<>();
        /** {@code class Name private constructor(...)}: only the class itself can call it. */
        boolean primaryConstructorHidden;
        List<Param> primaryParams = new ArrayList<>();
        int nameIndex = -1;
        int paramsOpen = -1;
        int bodyOpen = -1;
        int bodyClose = -1;

        KtClass(Kind kind, String name, KtFile file, @Nullable KtClass outer) {
            this.kind = kind;
            this.name = name;
            this.file = file;
            this.outer = outer;
            this.qualifiedName = outer != null ? outer.qualifiedName + "." + name
                    : file.packageName.isEmpty() ? name : file.packageName + "." + name;
        }

        boolean isInterface() {
            return kind == Kind.INTERFACE;
        }

        boolean isObject() {
            return kind == Kind.OBJECT;
        }

        /** Whether writing {@code Name(...)} makes an instance. */
        boolean isInstantiable() {
            return kind == Kind.CLASS && !isAbstract && !sealed;
        }

        @Nullable
        KtClass nestedClass(@NonNull String simpleName) {
            for (KtClass c : nested) {
                if (c.name.equals(simpleName)) return c;
            }
            return null;
        }

        /** The type as code inside the class itself would write it. */
        @NonNull
        String selfType() {
            if (typeParameters.isEmpty()) return qualifiedName;
            StringBuilder sb = new StringBuilder(qualifiedName).append('<');
            for (int i = 0; i < typeParameters.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(typeParameters.get(i));
            }
            return sb.append('>').toString();
        }

        @Override
        public String toString() {
            return kind + " " + qualifiedName;
        }
    }

    /** What one source file declares. */
    static final class KtFile {
        String packageName = "";
        final List<Import> imports = new ArrayList<>();
        /** Every class, nested ones included, outermost first. */
        final List<KtClass> classes = new ArrayList<>();
        /** Top-level functions and properties. */
        final List<KtCallable> callables = new ArrayList<>();
        /** Simple name of a type alias to the type it stands for. */
        final Map<String, String> typeAliases = new HashMap<>();
        private final Map<String, KtClass> byQualifiedName = new HashMap<>();

        @Nullable
        KtClass byQualifiedName(@NonNull String qualifiedName) {
            return byQualifiedName.get(qualifiedName);
        }

        @Nullable
        KtClass topLevelClass(@NonNull String simpleName) {
            for (KtClass c : classes) {
                if (c.outer == null && !c.local && c.name.equals(simpleName)) return c;
            }
            return null;
        }

        void register(KtClass c) {
            classes.add(c);
            if (!c.local) byQualifiedName.put(c.qualifiedName, c);
        }
    }

    /** Words that may stand in front of a declaration. */
    static final Set<String> MODIFIERS = new HashSet<>(Arrays.asList(
            "public", "private", "protected", "internal", "open", "abstract", "final", "sealed",
            "data", "enum", "annotation", "inner", "value", "companion", "override", "lateinit",
            "const", "suspend", "inline", "noinline", "crossinline", "infix", "operator", "tailrec",
            "external", "vararg", "reified", "expect", "actual"));

    private static final int MAX_INIT_TEXT = 400;

    /** The modifiers found in front of one declaration. */
    private static final class Mods {
        final Set<String> words = new HashSet<>();
        boolean deprecated;

        boolean has(String word) {
            return words.contains(word);
        }
    }

    private final CharSequence source;
    private final Lexed lx;
    private final List<Token> t;
    private final int[] match;
    private final KtFile file;
    /** The property an accessor on the next line belongs to. */
    @Nullable private KtCallable lastProperty;
    /** When set, classes are collected here instead of being added to the file. */
    @Nullable private List<KtClass> detached;

    private KotlinSourceParser(CharSequence source, Lexed lexed, KtFile file) {
        this.source = source;
        this.lx = lexed;
        this.t = lexed.tokens;
        this.match = lexed.match;
        this.file = file;
    }

    @NonNull
    static KtFile parse(@NonNull CharSequence source) {
        return parse(source, KotlinLexer.lex(source));
    }

    @NonNull
    static KtFile parse(@NonNull CharSequence source, @NonNull Lexed lexed) {
        KotlinSourceParser parser = new KotlinSourceParser(source, lexed, new KtFile());
        try {
            parser.compilationUnit();
        } catch (RuntimeException broken) {
            // Half-typed code. Whatever was read before the surprise stands.
        }
        return parser.file;
    }

    /**
     * Reads the function whose {@code fun} keyword is at {@code index}; used
     * for functions declared inside other functions, which the file-level
     * pass steps over. Null when there is no complete header there.
     */
    @Nullable
    static KtCallable functionAt(@NonNull CharSequence source, @NonNull Lexed lexed, int index,
                                 @NonNull KtFile file) {
        try {
            KotlinSourceParser parser = new KotlinSourceParser(source, lexed, file);
            return parser.function(index, null, lexed.tokens.size() - 1, new Mods());
        } catch (RuntimeException broken) {
            return null;
        }
    }

    /**
     * Reads the class or object whose keyword is at {@code index} without
     * adding it to the file: a class local to a function, or an object
     * expression.
     */
    @Nullable
    static KtClass localClassAt(@NonNull CharSequence source, @NonNull Lexed lexed, int index,
                                @NonNull KtFile file) {
        try {
            KotlinSourceParser parser = new KotlinSourceParser(source, lexed, file);
            parser.detached = new ArrayList<>();
            int end = lexed.tokens.size() - 1;
            if (lexed.at(index).is("object")) parser.objectDeclaration(index, null, end, new Mods());
            else parser.classDeclaration(index, null, end, new Mods());
            return parser.detached.isEmpty() ? null : parser.detached.get(0);
        } catch (RuntimeException broken) {
            return null;
        }
    }

    // ── Top level ───────────────────────────────────────────────────────────

    private Token at(int i) {
        return lx.at(i);
    }

    private void compilationUnit() {
        int end = t.size() - 1;                         // the EOF sentinel
        int i = 0;
        while (i < end) {
            Token tok = at(i);
            if (tok.is("package")) {
                int[] next = new int[1];
                file.packageName = dottedName(i + 1, next);
                i = next[0];
            } else if (tok.is("import")) {
                int[] next = new int[1];
                String name = dottedName(i + 1, next);
                i = next[0];
                String alias = null;
                if (at(i).is("as") && !at(i).newlineBefore && at(i + 1).isIdentifier()
                        && !at(i + 1).newlineBefore) {
                    alias = at(i + 1).text;
                    i += 2;
                }
                if (!name.isEmpty()) file.imports.add(new Import(name, alias));
            } else {
                int next = declaration(i, null, end);
                i = Math.max(next, i + 1);
            }
        }
    }

    /**
     * Reads {@code a.b.c} or {@code a.b.*}, stopping at the end of the line:
     * an import still being typed must not swallow the declaration below it.
     */
    private String dottedName(int from, int[] next) {
        StringBuilder sb = new StringBuilder();
        int i = from;
        if (at(i).isIdentifier() && !at(i).newlineBefore) {
            sb.append(at(i).text);
            i++;
            while (at(i).is(".") && !at(i).newlineBefore) {
                Token part = at(i + 1);
                if (part.newlineBefore || !(part.isIdentifier() || part.is("*"))) {
                    i++;
                    break;
                }
                sb.append('.').append(part.text);
                i += 2;
            }
        }
        next[0] = i;
        return sb.toString();
    }

    // ── Declarations ────────────────────────────────────────────────────────

    /** Reads one declaration at {@code i}, bounded by {@code end}; returns where the next begins. */
    private int declaration(int i, @Nullable KtClass owner, int end) {
        Mods mods = new Mods();
        int start = i;
        i = modifiers(i, end, mods);
        if (i >= end) return end;
        Token tok = at(i);
        if (tok.is("package") || tok.is("import")) return i > start ? i : i + 1;
        if (tok.is("class") || tok.is("interface")) return classDeclaration(i, owner, end, mods);
        if (tok.is("object")) return objectDeclaration(i, owner, end, mods);
        if (tok.is("fun")) {
            KtCallable f = function(i, owner, end, mods);
            if (f == null) return i + 1;
            if (owner != null) owner.members.add(f);
            else file.callables.add(f);
            lastProperty = null;
            return Math.max(f.end, i + 1);
        }
        if (tok.is("val") || tok.is("var")) return property(i, owner, end, mods);
        if (tok.is("typealias")) return typeAlias(i, end);
        if (tok.is("constructor") && owner != null) return secondaryConstructor(i, owner, end);
        if (tok.is("init") && at(i + 1).is("{")) return afterGroup(i + 1, end);
        if ((tok.is("get") || tok.is("set")) && lastProperty != null) return accessor(i, end);
        if (tok.is("{") || tok.is("(") || tok.is("[")) return afterGroup(i, end);
        return i + 1;
    }

    /** Index just past the bracket group opened at {@code open}. */
    private int afterGroup(int open, int end) {
        return match[open] > open ? Math.min(end, match[open] + 1) : open + 1;
    }

    private int modifiers(int i, int end, Mods mods) {
        while (i < end) {
            Token tok = at(i);
            if (tok.is("@")) {
                int j = i + 1;
                if (at(j).is("[")) {
                    i = afterGroup(j, end);
                    continue;
                }
                // A use-site target: @get:Rule, @file:JvmName.
                if (at(j).isIdentifier() && at(j + 1).is(":") && at(j + 2).isIdentifier()) j += 2;
                if (!at(j).isIdentifier()) return i + 1;
                String name = at(j).text;
                j++;
                while (at(j).is(".") && at(j + 1).isIdentifier()) {
                    name = at(j + 1).text;
                    j += 2;
                }
                if (name.equals("Deprecated")) mods.deprecated = true;
                if (at(j).is("<")) {
                    int close = lx.closeAngle(j, end);
                    if (close > 0) j = close + 1;
                }
                if (at(j).is("(") && !at(j).newlineBefore) j = afterGroup(j, end);
                i = j;
                continue;
            }
            if (tok.isIdentifier() && isModifierAt(i)) {
                mods.words.add(tok.text);
                i++;
                continue;
            }
            break;
        }
        return i;
    }

    /**
     * Whether the word at {@code i} is used as a modifier. Most of them are
     * soft keywords, so {@code data} is a modifier before {@code class} and a
     * perfectly good name anywhere else.
     */
    private boolean isModifierAt(int i) {
        Token tok = at(i);
        Token next = at(i + 1);
        if (tok.is("fun")) return next.is("interface");
        if (!MODIFIERS.contains(tok.text)) return false;
        return next.isIdentifier() || next.is("@");
    }

    private int classDeclaration(int i, @Nullable KtClass owner, int end, Mods mods) {
        boolean iface = at(i).is("interface");
        int j = i + 1;
        if (!at(j).isName()) return j;
        KtClass.Kind kind = iface ? KtClass.Kind.INTERFACE
                : mods.has("enum") ? KtClass.Kind.ENUM
                : mods.has("annotation") ? KtClass.Kind.ANNOTATION : KtClass.Kind.CLASS;
        KtClass c = new KtClass(kind, at(j).text, file, owner);
        c.nameIndex = j;
        applyClassModifiers(c, mods);
        j++;
        if (at(j).is("<")) {
            int close = lx.closeAngle(j, end);
            if (close > 0) {
                c.typeParameters.addAll(typeParameterNames(j + 1, close));
                c.typeParameterVariance.addAll(typeParameterVariance(j + 1, close));
                j = close + 1;
            }
        }
        // "private constructor(...)", "@Inject constructor(...)".
        Mods constructorMods = new Mods();
        int afterMods = modifiers(j, end, constructorMods);
        if (at(afterMods).is("constructor")) {
            j = afterMods + 1;
            c.primaryConstructorHidden = constructorMods.has("private") || constructorMods.has("protected");
        }
        if (at(j).is("(")) {
            c.paramsOpen = j;
            int close = softClose(j, end);
            c.primaryParams = params(j + 1, close);
            c.hasPrimaryConstructor = true;
            j = match[j] > j ? close + 1 : close;
            for (Param p : c.primaryParams) {
                if (!p.property) continue;
                KtCallable property = new KtCallable(KtCallable.Kind.PROPERTY, p.name, file, c);
                property.type = p.type;
                property.mutable = p.mutable;
                property.isPrivate = p.isPrivate;
                c.members.add(property);
            }
        }
        register(c, owner);
        if (at(j).is(":")) j = superTypes(j + 1, end, c);
        return classBody(j, end, c);
    }

    private int objectDeclaration(int i, @Nullable KtClass owner, int end, Mods mods) {
        int j = i + 1;
        String name;
        if (at(j).isName() && !at(j).newlineBefore) {
            name = at(j).text;
            j++;
        } else if (mods.has("companion")) {
            name = "Companion";
        } else {
            // An object expression. The name only has to be unique and harmless in a type.
            name = "$object" + i;
        }
        KtClass c = new KtClass(KtClass.Kind.OBJECT, name, file, owner);
        c.nameIndex = j - 1;
        applyClassModifiers(c, mods);
        c.companion = mods.has("companion");
        register(c, owner);
        if (c.companion && owner != null) owner.companionObject = c;
        if (at(j).is(":")) j = superTypes(j + 1, end, c);
        return classBody(j, end, c);
    }

    private void applyClassModifiers(KtClass c, Mods mods) {
        c.data = mods.has("data");
        c.isAbstract = mods.has("abstract");
        c.sealed = mods.has("sealed");
        c.open = mods.has("open") || c.isAbstract || c.sealed;
        c.inner = mods.has("inner");
        c.isPrivate = mods.has("private");
        c.deprecated = mods.deprecated;
    }

    private void register(KtClass c, @Nullable KtClass owner) {
        if (owner != null) owner.nested.add(c);
        if (detached != null) {
            c.local = true;
            detached.add(c);
        } else {
            file.register(c);
        }
    }

    private int superTypes(int j, int end, KtClass c) {
        while (j < end) {
            int start = j;
            if (!at(j).isName()) break;
            while (at(j).isIdentifier()) {
                j++;
                if (at(j).is(".") && at(j + 1).isIdentifier()) j++;
                else break;
            }
            if (at(j).is("<")) {
                int close = lx.closeAngle(j, end);
                if (close > 0) j = close + 1;
            }
            c.superTypes.add(typeText(start, j));
            if (at(j).is("(") && !at(j).newlineBefore) j = afterGroup(j, end);
            if (at(j).is("by")) {
                // Delegation: "by impl" — an expression, read to the comma or the body.
                j++;
                while (j < end && !at(j).is(",") && !at(j).is("{") && !at(j).newlineBefore) {
                    j = match[j] > j ? match[j] + 1 : j + 1;
                }
            }
            if (at(j).is(",")) {
                j++;
                continue;
            }
            break;
        }
        return j;
    }

    private int classBody(int j, int end, KtClass c) {
        if (at(j).is("where") && !at(j).newlineBefore) {
            while (j < end && !at(j).is("{") && !at(j + 1).newlineBefore) j++;
            if (!at(j).is("{")) j++;
        }
        if (!at(j).is("{")) return j;
        boolean closed = match[j] > j;
        int close = closed ? Math.min(match[j], end) : end;
        c.bodyOpen = j;
        c.bodyClose = close;
        KtCallable outerProperty = lastProperty;
        lastProperty = null;
        int k = j + 1;
        if (c.kind == KtClass.Kind.ENUM) k = enumEntries(k, close, c);
        while (k < close) {
            if (at(k).is(";")) {
                k++;
                continue;
            }
            int next = declaration(k, c, close);
            k = Math.max(next, k + 1);
        }
        lastProperty = outerProperty;
        return closed ? close + 1 : end;
    }

    private int enumEntries(int k, int close, KtClass c) {
        while (k < close) {
            int j = modifiers(k, close, new Mods());
            Token tok = at(j);
            if (j >= close || !tok.isName()) break;
            Token next = at(j + 1);
            boolean entry = j + 1 >= close || next.is(",") || next.is(";") || next.is("(")
                    || next.is("{") || (next.newlineBefore && !MODIFIERS.contains(tok.text));
            if (!entry) break;
            KtCallable e = new KtCallable(KtCallable.Kind.ENUM_ENTRY, tok.text, file, c);
            e.type = c.qualifiedName;
            e.nameIndex = j;
            c.members.add(e);
            j++;
            if (j < close && at(j).is("(")) j = afterGroup(j, close);
            if (j < close && at(j).is("{")) j = afterGroup(j, close);
            if (j < close && at(j).is(",")) {
                k = j + 1;
                continue;
            }
            k = j < close && at(j).is(";") ? j + 1 : j;
            break;
        }
        return k;
    }

    // ── Functions and properties ────────────────────────────────────────────

    @Nullable
    private KtCallable function(int i, @Nullable KtClass owner, int end, Mods mods) {
        int j = i + 1;
        List<String> typeParameters = new ArrayList<>();
        if (at(j).is("<")) {
            int close = lx.closeAngle(j, end);
            if (close > 0) {
                typeParameters = typeParameterNames(j + 1, close);
                j = close + 1;
            }
        }
        // "[Receiver.]name(" — the name is the identifier right before the parenthesis.
        int headStart = j;
        int paren = -1;
        for (int k = j; k < end; k++) {
            Token tok = at(k);
            if (k > headStart && tok.newlineBefore) break;
            if (tok.is("(")) {
                if (k > headStart && at(k - 1).isIdentifier()) {
                    paren = k;
                    break;
                }
                if (match[k] > k) {
                    k = match[k];                           // a function type as receiver
                    continue;
                }
                break;
            }
            if (tok.is("<")) {
                int close = lx.closeAngle(k, end);
                if (close < 0) break;
                k = close;
                continue;
            }
            if (!(tok.isIdentifier() || tok.is(".") || tok.is("?.") || tok.is("?") || tok.is("->"))) {
                break;
            }
        }
        if (paren < 0) return null;
        int nameIndex = paren - 1;
        KtCallable f = new KtCallable(KtCallable.Kind.FUNCTION, at(nameIndex).text, file, owner);
        f.nameIndex = nameIndex;
        f.typeParameters = typeParameters;
        if (nameIndex > headStart) {
            Token separator = at(nameIndex - 1);
            f.receiver = typeText(headStart, nameIndex - 1) + (separator.is("?.") ? "?" : "");
        }
        applyMemberModifiers(f, mods, owner);
        f.paramsOpen = paren;
        int close = softClose(paren, end);
        f.params = params(paren + 1, close);
        j = match[paren] > paren ? close + 1 : close;
        if (at(j).is(":")) {
            int typeEnd = typeEnd(j + 1, end);
            f.type = typeText(j + 1, typeEnd);
            if (f.type.isEmpty()) f.type = null;
            j = typeEnd;
        }
        if (at(j).is("where") && !at(j).newlineBefore) {
            while (j < end && !at(j).is("{") && !at(j).is("=") && !at(j + 1).newlineBefore) j++;
            if (!at(j).is("{") && !at(j).is("=")) j++;
        }
        if (j < end && at(j).is("{")) {
            f.bodyOpen = j;
            j = match[j] > j ? Math.min(end, match[j] + 1) : end;
        } else if (j < end && at(j).is("=")) {
            f.expressionBody = true;
            f.initFrom = j + 1;
            f.initTo = lx.expressionEnd(j + 1, end);
            if (f.type == null) f.initText = slice(f.initFrom, f.initTo);
            j = f.initTo;
        }
        f.end = j;
        return f;
    }

    private void applyMemberModifiers(KtCallable m, Mods mods, @Nullable KtClass owner) {
        m.isPrivate = mods.has("private");
        m.isProtected = mods.has("protected");
        m.isAbstract = mods.has("abstract");
        m.override = mods.has("override");
        m.infix = mods.has("infix");
        m.isConst = mods.has("const");
        m.deprecated = mods.deprecated;
        boolean inInterface = owner != null && owner.isInterface();
        // An override stays open unless it says "final"; interface members always are.
        m.open = !mods.has("final") && !m.isPrivate
                && (mods.has("open") || m.isAbstract || m.override || inInterface);
    }

    private int property(int i, @Nullable KtClass owner, int end, Mods mods) {
        int j = i + 1;
        List<String> typeParameters = new ArrayList<>();
        if (at(j).is("<")) {
            int close = lx.closeAngle(j, end);
            if (close > 0) {
                typeParameters = typeParameterNames(j + 1, close);
                j = close + 1;
            }
        }
        if (at(j).is("(")) {
            // A destructuring declaration; not a member anything can name.
            j = afterGroup(j, end);
            if (at(j).is("=")) j = lx.expressionEnd(j + 1, end);
            return j;
        }
        int headStart = j;
        int nameIndex = -1;
        int receiverEnd = -1;
        boolean nullableReceiver = false;
        int k = j;
        while (k < end && at(k).isName() && !(k > headStart && at(k).newlineBefore)) {
            nameIndex = k;
            k++;
            int probe = k;
            if (at(probe).is("<")) {
                int close = lx.closeAngle(probe, end);
                if (close > 0) probe = close + 1;
            }
            boolean nullable = false;
            if (at(probe).is("?")) {
                nullable = true;
                probe++;
            }
            if ((at(probe).is(".") || at(probe).is("?.")) && at(probe + 1).isIdentifier()
                    && !at(probe + 1).newlineBefore) {
                receiverEnd = probe;
                nullableReceiver = nullable || at(probe).is("?.");
                k = probe + 1;
                continue;
            }
            break;
        }
        if (nameIndex < 0) return i + 1;
        KtCallable p = new KtCallable(KtCallable.Kind.PROPERTY, at(nameIndex).text, file, owner);
        p.nameIndex = nameIndex;
        p.mutable = at(i).is("var");
        p.typeParameters = typeParameters;
        applyMemberModifiers(p, mods, owner);
        if (receiverEnd >= 0) {
            String receiver = typeText(headStart, receiverEnd);
            if (nullableReceiver && !receiver.endsWith("?")) receiver += "?";
            p.receiver = receiver;
        }
        j = nameIndex + 1;
        if (at(j).is(":")) {
            int typeEnd = typeEnd(j + 1, end);
            p.type = typeText(j + 1, typeEnd);
            if (p.type.isEmpty()) p.type = null;
            j = typeEnd;
        }
        if (j < end && (at(j).is("=") || at(j).is("by"))) {
            p.delegated = at(j).is("by");
            p.initFrom = j + 1;
            p.initTo = lx.expressionEnd(j + 1, end);
            if (p.type == null) p.initText = slice(p.initFrom, p.initTo);
            j = p.initTo;
        } else if (owner != null && !owner.isInterface() && mods.has("abstract")) {
            p.isAbstract = true;
        }
        p.end = j;
        if (owner != null) owner.members.add(p);
        else file.callables.add(p);
        lastProperty = p;
        return Math.max(j, i + 1);
    }

    /** {@code get() = …}, {@code set(value) { … }}, or a bare {@code private set}. */
    private int accessor(int i, int end) {
        boolean getter = at(i).is("get");
        int j = i + 1;
        if (!at(j).is("(") || at(j).newlineBefore) return j;
        j = afterGroup(j, end);
        KtCallable target = lastProperty;
        if (at(j).is(":")) {
            int typeEnd = typeEnd(j + 1, end);
            if (getter && target != null && target.type == null) target.type = typeText(j + 1, typeEnd);
            j = typeEnd;
        }
        if (j < end && at(j).is("{")) return afterGroup(j, end);
        if (j < end && at(j).is("=")) {
            int stop = lx.expressionEnd(j + 1, end);
            if (getter && target != null && target.type == null && target.initText == null) {
                target.initText = slice(j + 1, stop);
            }
            return stop;
        }
        return j;
    }

    private int typeAlias(int i, int end) {
        int j = i + 1;
        if (!at(j).isName()) return j;
        String name = at(j).text;
        j++;
        if (at(j).is("<")) {
            int close = lx.closeAngle(j, end);
            if (close > 0) j = close + 1;
        }
        if (!at(j).is("=")) return j;
        int typeEnd = typeEnd(j + 1, end);
        String target = typeText(j + 1, typeEnd);
        if (!target.isEmpty()) file.typeAliases.put(name, target);
        return Math.max(typeEnd, j + 1);
    }

    private int secondaryConstructor(int i, KtClass owner, int end) {
        int j = i + 1;
        if (!at(j).is("(")) return j;
        KtCallable c = new KtCallable(KtCallable.Kind.CONSTRUCTOR, owner.name, file, owner);
        c.paramsOpen = j;
        int close = softClose(j, end);
        c.params = params(j + 1, close);
        j = match[j] > j ? close + 1 : close;
        if (at(j).is(":")) {
            // ": this(...)" or ": super(...)".
            j++;
            if (at(j).isIdentifier()) j++;
            if (at(j).is("(")) j = afterGroup(j, end);
        }
        if (j < end && at(j).is("{")) {
            c.bodyOpen = j;
            j = afterGroup(j, end);
        }
        c.end = j;
        owner.members.add(c);
        return j;
    }

    // ── Pieces ──────────────────────────────────────────────────────────────

    /**
     * Where a parameter list ends: at its closing parenthesis, or — when that
     * was never typed — before the first thing that cannot be a parameter.
     */
    private int softClose(int open, int end) {
        if (match[open] > open) return Math.min(match[open], end);
        for (int j = open + 1; j < end; j++) {
            Token tok = at(j);
            if (tok.is("{") || tok.is("}")) return j;
            if (tok.newlineBefore && (tok.is("fun") || tok.is("class") || tok.is("interface")
                    || tok.is("object") || tok.is("typealias") || tok.is("import"))) {
                return j;
            }
        }
        return end;
    }

    private List<Param> params(int from, int to) {
        List<Param> out = new ArrayList<>();
        int a = from;
        while (a < to) {
            int b = a;
            while (b < to && !at(b).is(",")) {
                if (match[b] > b) {
                    b = match[b] + 1;
                } else if (at(b).is("<") && lx.closeAngle(b, to) > 0) {
                    b = lx.closeAngle(b, to) + 1;
                } else {
                    b++;
                }
            }
            b = Math.min(b, to);
            Param p = param(a, b);
            if (p != null) out.add(p);
            a = b + 1;
        }
        return out;
    }

    @Nullable
    private Param param(int a, int b) {
        Mods mods = new Mods();
        int k = modifiers(a, b, mods);
        Param p = new Param();
        if (k < b && (at(k).is("val") || at(k).is("var"))) {
            p.property = true;
            p.mutable = at(k).is("var");
            k++;
        }
        if (k >= b || !at(k).isName()) return null;
        p.name = at(k).text;
        p.vararg = mods.has("vararg");
        p.isPrivate = mods.has("private");
        k++;
        if (k < b && at(k).is(":")) {
            int typeEnd = typeEnd(k + 1, b);
            p.type = typeText(k + 1, typeEnd);
            if (p.type.isEmpty()) p.type = null;
            k = typeEnd;
        }
        p.hasDefault = k < b && at(k).is("=");
        return p;
    }

    /** Names of the type parameters written between {@code from} and {@code to}. */
    private List<String> typeParameterNames(int from, int to) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        boolean expectName = true;
        for (int k = from; k < to; k++) {
            Token tok = at(k);
            if (tok.is("<") || tok.is("(")) depth++;
            else if (tok.is(">") || tok.is(")")) depth--;
            else if (tok.is(",") && depth == 0) expectName = true;
            else if (depth == 0 && expectName && tok.isName()
                    && !tok.is("out") && !tok.is("reified")) {
                out.add(tok.text);
                expectName = false;
            }
        }
        return out;
    }

    /** For each type parameter between {@code from} and {@code to}: {@code out}, {@code in} or empty. */
    private List<String> typeParameterVariance(int from, int to) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        String variance = "";
        boolean expectName = true;
        for (int k = from; k < to; k++) {
            Token tok = at(k);
            if (tok.is("<") || tok.is("(")) depth++;
            else if (tok.is(">") || tok.is(")")) depth--;
            else if (tok.is(",") && depth == 0) {
                expectName = true;
                variance = "";
            } else if (depth == 0 && expectName && (tok.is("out") || tok.is("in"))
                    && at(k + 1).isName()) {
                variance = tok.text;
            } else if (depth == 0 && expectName && tok.isName() && !tok.is("reified")) {
                out.add(variance);
                expectName = false;
            }
        }
        return out;
    }

    /** Index of the first token after the type that starts at {@code from}. */
    private int typeEnd(int from, int end) {
        return typeEnd(lx, from, end);
    }

    static int typeEnd(@NonNull Lexed lx, int from, int end) {
        int[] match = lx.match;
        int k = from;
        while (k < end) {
            Token tok = lx.at(k);
            if (k > from && tok.newlineBefore) {
                Token before = lx.at(k - 1);
                if (!(before.is("->") || before.is(",") || before.is("."))) break;
            }
            if (tok.is("(") || tok.is("[")) {
                if (match[k] < k) break;
                k = match[k] + 1;
                continue;
            }
            if (tok.is("<")) {
                int close = lx.closeAngle(k, end);
                if (close < 0) break;
                k = close + 1;
                continue;
            }
            if (tok.isIdentifier()) {
                if (tok.is("where") || tok.is("by") || tok.is("in") && k > from
                        || (tok.is("get") || tok.is("set")) && lx.at(k + 1).is("(")) {
                    break;
                }
                // Two names in a row: the second one starts something else.
                Token before = lx.at(k - 1);
                if (k > from && before.isIdentifier() && !before.is("suspend")
                        && !before.is("in") && !before.is("out")) {
                    break;
                }
                k++;
                continue;
            }
            if (tok.is(".") || tok.is("?") || tok.is("->") || tok.is("*") || tok.is("&")
                    || tok.is("?.")) {
                k++;
                continue;
            }
            break;
        }
        return k;
    }

    /** The type written in tokens {@code from..to}, spaced the one way it is compared in. */
    @NonNull
    String typeText(int from, int to) {
        return typeText(t, from, to);
    }

    @NonNull
    static String typeText(@NonNull List<Token> tokens, int from, int to) {
        StringBuilder sb = new StringBuilder();
        Token before = null;
        for (int k = from; k < to && k < tokens.size(); k++) {
            Token tok = tokens.get(k);
            if (tok.kind == KotlinLexer.Kind.EOF) break;
            if (before != null) {
                boolean space = before.is(",") || before.is(":") || before.is("->") || tok.is("->")
                        || (before.isIdentifier() && tok.isIdentifier());
                if (space) sb.append(' ');
            }
            sb.append(tok.text);
            before = tok;
        }
        return sb.toString();
    }

    @Nullable
    private String slice(int from, int to) {
        if (to <= from) return null;
        int start = at(from).start;
        int stop = at(to - 1).end;
        if (stop <= start || stop - start > MAX_INIT_TEXT || stop > source.length()) return null;
        return source.subSequence(start, stop).toString();
    }
}
