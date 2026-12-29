package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What a source file declares, for screens that show the shape of a project
 * rather than complete code: read by the same parsers completion uses, so a
 * class looks the same in a diagram as it does in the suggestion list.
 */
public final class SourceOutline {

    public enum Kind { CLASS, ABSTRACT, INTERFACE, ENUM, RECORD, OBJECT }

    /** A class, interface, trait, enum, record or object. */
    public static final class Type {
        public final String name;
        public final String packageName;
        public final Kind kind;
        /** Declared inside another type. */
        public final boolean nested;
        /** Simple names, without type arguments. */
        public final List<String> supertypes = new ArrayList<>();
        public final List<Member> members = new ArrayList<>();

        Type(String name, String packageName, Kind kind, boolean nested) {
            this.name = name;
            this.packageName = packageName;
            this.kind = kind;
            this.nested = nested;
        }
    }

    public static final class Member {
        public final String name;
        /** As the language writes it; empty when it is not written. */
        public final String type;
        /** {@code (int count, String name)} for a method, null for a field. */
        @Nullable public final String parameters;
        /** {@code + - #} or {@code ~}, the way UML marks access. */
        public final char visibility;
        public final boolean isStatic;
        public final boolean isAbstract;

        Member(String name, String type, @Nullable String parameters, char visibility, boolean isStatic,
               boolean isAbstract) {
            this.name = name;
            this.type = type;
            this.parameters = parameters;
            this.visibility = visibility;
            this.isStatic = isStatic;
            this.isAbstract = isAbstract;
        }
    }

    private SourceOutline() {}

    public static boolean reads(@NonNull String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        return name.endsWith(".java") && !name.equals("package-info.java") && !name.equals("module-info.java")
                || name.endsWith(".kt") || name.endsWith(".groovy") || name.endsWith(".scala");
    }

    /** The types of one file; an unreadable part of it is left out. */
    @NonNull
    public static List<Type> read(@NonNull String fileName, @NonNull String source) {
        String name = fileName.toLowerCase(Locale.ROOT);
        if (name.endsWith(".kt")) return kotlin(KotlinSourceParser.parse(source));
        if (name.endsWith(".java")) return types(SourceParser.parse(source).types, null, false);
        boolean scala = name.endsWith(".scala");
        ScriptParser.ScriptFile file = ScriptParser.parse(source, scala);
        return types(file.parsed.types, file, scala);
    }

    private static List<Type> types(List<TypeInfo> declared, @Nullable ScriptParser.ScriptFile script, boolean scala) {
        List<Type> out = new ArrayList<>();
        for (TypeInfo info : declared) {
            boolean object = script != null && script.objects.contains(info.qualifiedName)
                    && !script.classes.contains(info.qualifiedName);
            Kind kind = object ? Kind.OBJECT : info.isInterface() ? Kind.INTERFACE
                    : info.kind == TypeInfo.Kind.ENUM ? Kind.ENUM : info.kind == TypeInfo.Kind.RECORD ? Kind.RECORD
                    : info.isAbstract() ? Kind.ABSTRACT : Kind.CLASS;
            Type type = new Type(info.simpleName, info.packageName, kind, info.outerName != null);
            if (info.superType != null) type.supertypes.add(simple(info.superType));
            for (String s : info.interfaces) type.supertypes.add(simple(s));
            for (TypeInfo.Member m : info.members) {
                if (m.kind == TypeInfo.Member.Kind.CONSTRUCTOR) continue;
                if (info.kind == TypeInfo.Kind.RECORD && m.isMethod() && m.paramTypes.isEmpty() && hasField(info, m.name)) {
                    continue;                                         // the accessor of a component
                }
                if (kind == Kind.ENUM && m.isStatic() && (m.name.equals("values") || m.name.equals("valueOf"))
                        || scala && m.name.equals("copy")) continue;  // written by the compiler
                char access = m.isPublic() ? '+' : m.isPrivate() ? '-' : m.isProtected() ? '#' : '~';
                String shown = m.kind == TypeInfo.Member.Kind.ENUM_CONSTANT ? "" : show(m.type, scala);
                type.members.add(new Member(m.name, shown, m.isMethod() ? parameters(m, scala) : null, access,
                        m.isStatic() && kind != Kind.OBJECT, m.isAbstract() && kind != Kind.INTERFACE));
            }
            out.add(type);
        }
        return out;
    }

    private static boolean hasField(TypeInfo info, String name) {
        for (TypeInfo.Member m : info.members) if (m.isField() && m.name.equals(name)) return true;
        return false;
    }

    private static String parameters(TypeInfo.Member m, boolean scala) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < m.paramTypes.size(); i++) {
            if (i > 0) sb.append(", ");
            String name = i < m.paramNames.size() ? m.paramNames.get(i) : "";
            String type = show(m.paramTypes.get(i), scala);
            if (scala) sb.append(name.isEmpty() ? "" : name + ": ").append(type);
            else sb.append(type).append(name.isEmpty() ? "" : " " + name);
        }
        return sb.append(')').toString();
    }

    private static String show(String type, boolean scala) {
        String shown = Types.display(type);
        return scala ? ScriptCompletionEngine.scala(shown) : shown;
    }

    private static String simple(String type) {
        return Types.simpleName(Types.erasure(type));
    }

    private static List<Type> kotlin(KotlinSourceParser.KtFile file) {
        List<Type> out = new ArrayList<>();
        for (KotlinSourceParser.KtClass c : file.classes) {
            if (c.local || c.companion) continue;
            Kind kind = c.isObject() ? Kind.OBJECT : c.isInterface() ? Kind.INTERFACE
                    : c.kind == KotlinSourceParser.KtClass.Kind.ENUM ? Kind.ENUM
                    : c.kind == KotlinSourceParser.KtClass.Kind.ANNOTATION ? Kind.INTERFACE
                    : c.data ? Kind.RECORD : c.isAbstract || c.sealed ? Kind.ABSTRACT : Kind.CLASS;
            Type type = new Type(c.name, file.packageName, kind, c.outer != null);
            for (String s : c.superTypes) type.supertypes.add(simple(s));
            for (KotlinSourceParser.KtCallable m : c.members) add(type, m, false);
            if (c.companionObject != null) {
                for (KotlinSourceParser.KtCallable m : c.companionObject.members) add(type, m, true);
            }
            out.add(type);
        }
        return out;
    }

    private static void add(Type type, KotlinSourceParser.KtCallable m, boolean isStatic) {
        if (m.kind == KotlinSourceParser.KtCallable.Kind.CONSTRUCTOR) return;
        String parameters = null;
        if (m.isFunction()) {
            StringBuilder sb = new StringBuilder("(");
            for (KotlinSourceParser.Param p : m.params) {
                if (sb.length() > 1) sb.append(", ");
                sb.append(p.name).append(p.type == null ? "" : ": " + p.type.trim());
            }
            parameters = sb.append(')').toString();
        }
        type.members.add(new Member(m.name, m.type == null ? "" : m.type.trim(), parameters,
                m.isPrivate ? '-' : m.isProtected ? '#' : '+', isStatic, m.isAbstract && type.kind != Kind.INTERFACE));
    }
}
