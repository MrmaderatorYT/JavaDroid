package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Classes of the running process, described as {@link TypeInfo}.
 *
 * <p>The last resort, used when no class file for a name can be found: the
 * platform's own classes are always loadable, so {@code String} and
 * {@code ArrayList} complete even before any index has been built.</p>
 */
final class ReflectionTypes {

    private static final Object MISSING = new Object();
    private static final Map<String, Object> CACHE = new ConcurrentHashMap<>();

    private ReflectionTypes() {}

    @Nullable
    static TypeInfo load(@NonNull String qualifiedName, @Nullable ClassLoader loader) {
        Object hit = CACHE.get(qualifiedName);
        if (hit != null) return hit == MISSING ? null : (TypeInfo) hit;
        Class<?> cls = find(qualifiedName, loader);
        TypeInfo type = null;
        if (cls != null) {
            try {
                type = describe(cls);
            } catch (Throwable unlinkable) {
                // A class whose signature mentions something that is not on the
                // device. It cannot be described, so it is treated as absent.
            }
        }
        if (CACHE.size() > 4000) CACHE.clear();
        CACHE.put(qualifiedName, type == null ? MISSING : type);
        return type;
    }

    /** Loads {@code a.b.Outer.Inner}, trying {@code a.b.Outer$Inner} when the dots fail. */
    @Nullable
    private static Class<?> find(String name, @Nullable ClassLoader loader) {
        if (name.isEmpty() || name.indexOf('.') < 0) return null;
        ClassLoader cl = loader != null ? loader : ReflectionTypes.class.getClassLoader();
        String candidate = name;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                return Class.forName(candidate, false, cl);
            } catch (ClassNotFoundException | LinkageError notFound) {
                int dot = candidate.lastIndexOf('.');
                if (dot <= 0) return null;
                String head = candidate.substring(0, dot);
                // Only a capitalised segment can be an outer class.
                int prev = head.lastIndexOf('.');
                String segment = head.substring(prev + 1);
                if (segment.isEmpty() || !Character.isUpperCase(segment.charAt(0))) return null;
                candidate = head + '$' + candidate.substring(dot + 1);
            }
        }
        return null;
    }

    private static TypeInfo describe(Class<?> cls) {
        TypeInfo.Kind kind = cls.isAnnotation() ? TypeInfo.Kind.ANNOTATION
                : cls.isInterface() ? TypeInfo.Kind.INTERFACE
                : cls.isEnum() ? TypeInfo.Kind.ENUM : TypeInfo.Kind.CLASS;
        Package pkg = cls.getPackage();
        String qualified = cls.getName().replace('$', '.');
        int lastDot = cls.getName().lastIndexOf('.');
        String pkgName = pkg != null ? pkg.getName()
                : lastDot < 0 ? "" : cls.getName().substring(0, lastDot);
        TypeInfo type = new TypeInfo(kind, qualified, pkgName, cls.getModifiers());
        type.deprecated = cls.isAnnotationPresent(Deprecated.class);
        for (TypeVariable<?> v : cls.getTypeParameters()) type.typeParameters.add(v.getName());

        Type parent = cls.getGenericSuperclass();
        if (parent != null) type.superType = text(parent);
        for (Type iface : cls.getGenericInterfaces()) type.interfaces.add(text(iface));
        Class<?> outer = cls.getDeclaringClass();
        if (outer != null) type.outerName = outer.getName().replace('$', '.');
        try {
            for (Class<?> nested : cls.getDeclaredClasses()) {
                if (!Modifier.isPrivate(nested.getModifiers())) type.nestedTypes.add(nested.getSimpleName());
            }
        } catch (Throwable ignored) { }

        for (Field f : cls.getDeclaredFields()) {
            if (Modifier.isPrivate(f.getModifiers()) || f.isSynthetic()) continue;
            TypeInfo.Member field = new TypeInfo.Member(
                    f.isEnumConstant() ? TypeInfo.Member.Kind.ENUM_CONSTANT : TypeInfo.Member.Kind.FIELD,
                    f.getName(), text(f.getGenericType()), null, null, f.getModifiers(), false);
            field.deprecated = f.isAnnotationPresent(Deprecated.class);
            type.members.add(field);
        }
        for (Method m : cls.getDeclaredMethods()) {
            if (Modifier.isPrivate(m.getModifiers()) || m.isSynthetic() || m.isBridge()) continue;
            List<String> params = new ArrayList<>();
            for (Type p : m.getGenericParameterTypes()) params.add(text(p));
            TypeInfo.Member method = new TypeInfo.Member(TypeInfo.Member.Kind.METHOD, m.getName(),
                    text(m.getGenericReturnType()), params, parameterNames(m),
                    m.getModifiers() & ~(Modifier.TRANSIENT | Modifier.VOLATILE), m.isVarArgs());
            method.deprecated = m.isAnnotationPresent(Deprecated.class);
            type.members.add(method);
        }
        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            if (Modifier.isPrivate(c.getModifiers()) || c.isSynthetic()) continue;
            List<String> params = new ArrayList<>();
            for (Class<?> p : c.getParameterTypes()) params.add(text(p));
            type.members.add(new TypeInfo.Member(TypeInfo.Member.Kind.CONSTRUCTOR, type.simpleName,
                    qualified, params, null,
                    c.getModifiers() & ~(Modifier.TRANSIENT | Modifier.VOLATILE), c.isVarArgs()));
        }
        return type;
    }

    private static List<String> parameterNames(Method m) {
        List<String> names = new ArrayList<>();
        try {
            for (java.lang.reflect.Parameter p : m.getParameters()) {
                if (!p.isNamePresent()) return new ArrayList<>();
                names.add(p.getName());
            }
        } catch (Throwable ignored) {
            return new ArrayList<>();
        }
        return names;
    }

    /** {@code Type.getTypeName()} is newer than the oldest Android this app runs on. */
    @NonNull
    static String text(@Nullable Type type) {
        if (type == null) return "";
        if (type instanceof Class) {
            Class<?> c = (Class<?>) type;
            if (c.isArray()) return text(c.getComponentType()) + "[]";
            return c.getName().replace('$', '.');
        }
        if (type instanceof ParameterizedType) {
            ParameterizedType p = (ParameterizedType) type;
            StringBuilder sb = new StringBuilder(text(p.getRawType())).append('<');
            Type[] args = p.getActualTypeArguments();
            for (int i = 0; i < args.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(text(args[i]));
            }
            return sb.append('>').toString();
        }
        if (type instanceof GenericArrayType) {
            return text(((GenericArrayType) type).getGenericComponentType()) + "[]";
        }
        if (type instanceof TypeVariable) return ((TypeVariable<?>) type).getName();
        if (type instanceof WildcardType) {
            WildcardType w = (WildcardType) type;
            Type[] lower = w.getLowerBounds();
            if (lower.length > 0) return "? super " + text(lower[0]);
            Type[] upper = w.getUpperBounds();
            if (upper.length > 0 && upper[0] != Object.class) return "? extends " + text(upper[0]);
            return "?";
        }
        return type.toString();
    }
}
