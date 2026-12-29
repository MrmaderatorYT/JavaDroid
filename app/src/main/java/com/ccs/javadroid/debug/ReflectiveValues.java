package com.ccs.javadroid.debug;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Values of a program running in this process, on ART. */
final class ReflectiveValues implements ValueAccess {

    private static final String[] IMPLICIT = {"java.lang.", "java.util.", "java.io.", "java.math.",
            "java.time.", "java.util.function.", "java.util.stream."};

    private final Map<String, Object> locals;
    private final Object self;
    private final Class<?> type;
    private final ClassLoader loader;
    private final boolean kotlin;

    ReflectiveValues(Map<String, Object> locals, Object self, String className, ClassLoader loader,
                     boolean kotlin) {
        this.locals = locals;
        this.self = self;
        this.loader = loader;
        this.kotlin = kotlin;
        this.type = load(className);
    }

    @Override public boolean isKotlin() { return kotlin; }

    @Override public Object local(String name) {
        return locals.getOrDefault(name, NONE);
    }

    @Override public Object self() { return self; }
    @Override public Object currentType() { return type; }

    @Override public Object type(String name) {
        if (type != null) {
            for (Class<?> outer = type; outer != null; outer = outer.getEnclosingClass()) {
                if (outer.getSimpleName().equals(name)) return outer;
                Class<?> nested = nested(outer.getName(), name);
                if (nested != null) return nested;
            }
            int dot = type.getName().lastIndexOf('.');
            if (dot > 0) {
                Class<?> sibling = nested(type.getName().substring(0, dot), name, '.');
                if (sibling != null) return sibling;
            }
        }
        for (String prefix : IMPLICIT) {
            Class<?> found = load(prefix + name.replace('.', '$'));
            if (found != null) return found;
        }
        // a.b.Outer.Inner: packages with dots, nesting with dollars.
        for (String candidate = name; ; ) {
            Class<?> found = load(candidate);
            if (found != null) return found;
            int dot = candidate.lastIndexOf('.');
            if (dot < 0) return null;
            candidate = candidate.substring(0, dot) + "$" + candidate.substring(dot + 1);
        }
    }

    private Class<?> nested(String outer, String name) { return nested(outer, name, '$'); }

    private Class<?> nested(String outer, String name, char join) {
        return load(outer + join + name.replace('.', '$'));
    }

    private Class<?> load(String name) {
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    // ── Fields ──────────────────────────────────────────────────────────────

    @Override public Object field(Object target, String name) throws Exception {
        return target == null ? NONE : read(target.getClass(), target, name);
    }

    @Override public Object staticField(Object type, String name) throws Exception {
        return read((Class<?>) type, null, name);
    }

    private static Object read(Class<?> from, Object target, String name) throws Exception {
        for (Class<?> c : family(from)) {
            Field f;
            try {
                f = c.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                continue;
            }
            if (target == null && !Modifier.isStatic(f.getModifiers())) continue;
            if (open(f)) return f.get(target);
        }
        return NONE;
    }

    @Override public List<ValueAccess.Member> fields(Object value) throws Exception {
        List<ValueAccess.Member> out = new ArrayList<>();
        for (Class<?> c = value.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !open(f)) continue;
                out.add(new ValueAccess.Member(f.getName(), f.getType().getSimpleName(), f.get(value)));
            }
        }
        return out;
    }

    private static boolean open(java.lang.reflect.AccessibleObject member) {
        try {
            member.setAccessible(true);
            return true;
        } catch (RuntimeException closed) {
            // The platform keeps some of its own fields to itself.
            return false;
        }
    }

    // ── Calls ───────────────────────────────────────────────────────────────

    @Override public Object call(Object target, String method, List<Object> args) throws Exception {
        return invoke(target.getClass(), target, method, args);
    }

    @Override public Object callStatic(Object type, String method, List<Object> args) throws Exception {
        if (type == null) throw new Evaluator.Problem("No method " + method + "()");
        return invoke((Class<?>) type, null, method, args);
    }

    private static Object invoke(Class<?> from, Object target, String name, List<Object> args) throws Exception {
        boolean named = false;
        Method best = null;
        int bestCost = Integer.MAX_VALUE;
        for (Class<?> c : family(from)) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(name) || m.isBridge()) continue;
                named = true;
                if (target == null && !Modifier.isStatic(m.getModifiers())) continue;
                int cost = cost(m.getParameterTypes(), args);
                if (cost < bestCost && (Modifier.isPublic(m.getModifiers()) && Modifier.isPublic(c.getModifiers())
                        || open(m))) {
                    best = m;
                    bestCost = cost;
                }
            }
        }
        if (best == null) {
            throw new Evaluator.Missing(named ? "No " + name + "() takes these arguments"
                    : "No method " + name + "() in " + from.getSimpleName());
        }
        open(best);
        Object[] values = args.toArray();
        Class<?>[] parameters = best.getParameterTypes();
        for (int i = 0; i < values.length; i++) values[i] = Arguments.widen(values[i], parameters[i].getName());
        try {
            return best.invoke(target, values);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw e;
        }
    }

    private static int cost(Class<?>[] parameters, List<Object> args) {
        if (parameters.length != args.size()) return Integer.MAX_VALUE;
        int total = 0;
        for (int i = 0; i < parameters.length; i++) {
            Object arg = args.get(i);
            int cost = parameters[i].isPrimitive() ? Arguments.cost(arg, parameters[i].getName())
                    : arg == null ? 1 : parameters[i] == arg.getClass() ? 0
                    : parameters[i].isInstance(arg) ? (parameters[i] == Object.class ? 40 : 20) : -1;
            if (cost < 0) return Integer.MAX_VALUE;
            total += cost;
        }
        return total;
    }

    /** The class, what it extends, and every interface behind either. */
    private static Set<Class<?>> family(Class<?> from) {
        Set<Class<?>> out = new LinkedHashSet<>();
        for (Class<?> c = from; c != null; c = c.getSuperclass()) out.add(c);
        List<Class<?>> open = new ArrayList<>(out);
        while (!open.isEmpty()) {
            for (Class<?> i : open.remove(open.size() - 1).getInterfaces()) if (out.add(i)) open.add(i);
        }
        if (from.isInterface()) out.add(Object.class);
        return out;
    }

    // ── The rest ────────────────────────────────────────────────────────────

    @Override public int length(Object value) {
        return value != null && value.getClass().isArray() ? Array.getLength(value) : -1;
    }

    @Override public List<Object> elements(Object array, int from, int count) {
        if (count <= 0) return Collections.emptyList();
        List<Object> out = new ArrayList<>(count);
        for (int i = from; i < from + count; i++) out.add(Array.get(array, i));
        return out;
    }

    @Override public boolean isInstance(Object value, Object type) {
        return ((Class<?>) type).isInstance(value);
    }

    @Override public boolean isInstance(Object value, String className) {
        Class<?> c = load(className);
        return c != null && c.isInstance(value);
    }

    @Override public boolean same(Object a, Object b) { return a == b; }
    @Override public Object plain(Object value) { return value; }

    @Override public String text(Object value) throws Exception {
        if (value.getClass().isArray()) return null;
        return value.getClass().getMethod("toString").getDeclaringClass() == Object.class
                ? null : String.valueOf(value);
    }

    @Override public String typeName(Object value) {
        if (value == null) return "null";
        String name = value.getClass().getSimpleName();
        return name.isEmpty() ? value.getClass().getName().replaceAll(".*\\.", "") : name;
    }

}
