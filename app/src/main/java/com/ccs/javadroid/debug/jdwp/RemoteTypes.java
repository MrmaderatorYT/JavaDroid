package com.ccs.javadroid.debug.jdwp;

import com.ccs.javadroid.debug.SourceKey;
import com.ccs.javadroid.debug.jdwp.JdwpConnection.In;
import com.ccs.javadroid.debug.jdwp.JdwpConnection.Refused;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Classes of the other process. None of this changes once loaded, so each is asked once. */
final class RemoteTypes {

    static final int STATIC = 8;

    static final class Method {
        final Type owner;
        final long id;
        final String name;
        final String signature;
        final int modifiers;
        private long[][] lines;
        private List<Variable> variables;

        Method(Type owner, long id, String name, String signature, int modifiers) {
            this.owner = owner;
            this.id = id;
            this.name = name;
            this.signature = signature;
            this.modifiers = modifiers;
        }

        boolean isStatic() { return (modifiers & STATIC) != 0; }

        /** Signatures of the parameters. */
        List<String> parameters() {
            List<String> out = new ArrayList<>();
            for (int i = 1; signature.charAt(i) != ')'; ) {
                int start = i;
                while (signature.charAt(i) == '[') i++;
                i = signature.charAt(i) == 'L' ? signature.indexOf(';', i) + 1 : i + 1;
                out.add(signature.substring(start, i));
            }
            return out;
        }

        int line(long index) throws IOException {
            int line = -1;
            for (long[] row : owner.types.lines(this)) if (row[0] <= index) line = (int) row[1];
            return line;
        }
    }

    static final class Variable {
        final long from, length;
        final String name, signature;
        final int slot;

        Variable(long from, String name, String signature, long length, int slot) {
            this.from = from;
            this.length = length;
            this.name = name;
            this.signature = signature;
            this.slot = slot;
        }
    }

    static final class Field {
        final long id;
        final String name;
        final String signature;
        final int modifiers;

        Field(long id, String name, String signature, int modifiers) {
            this.id = id;
            this.name = name;
            this.signature = signature;
            this.modifiers = modifiers;
        }

        boolean isStatic() { return (modifiers & STATIC) != 0; }
    }

    static final class Type {
        private final RemoteTypes types;
        /** 1 for a class, 2 for an interface, 3 for an array. */
        final int tag;
        final long id;
        final String signature;
        private List<Method> methods;
        private List<Field> fields;
        private Set<Type> family;
        private String source;

        Type(RemoteTypes types, int tag, long id, String signature) {
            this.types = types;
            this.tag = tag;
            this.id = id;
            this.signature = signature;
        }

        String name() { return RemoteTypes.name(signature); }
        String simpleName() { return RemoteTypes.simpleName(signature); }

        /** See {@link SourceKey}; null when the class does not say. */
        synchronized String source() throws IOException {
            if (source == null) {
                try {
                    String file = types.vm.ask(2, 7, types.vm.out().type(id)).text();
                    source = SourceKey.ofClass(signature.substring(1, signature.length() - 1), file);
                } catch (Refused absent) {
                    source = "";
                }
            }
            return source.isEmpty() ? null : source;
        }

        synchronized List<Method> methods() throws IOException {
            if (methods == null) {
                In in = types.vm.ask(2, 5, types.vm.out().type(id));
                List<Method> found = new ArrayList<>();
                for (int n = in.integer(); n > 0; n--) {
                    found.add(new Method(this, in.method(), in.text(), in.text(), in.integer()));
                }
                methods = found;
            }
            return methods;
        }

        Method method(long id) throws IOException {
            for (Method m : methods()) if (m.id == id) return m;
            throw new IOException("Unknown method");
        }

        synchronized List<Field> fields() throws IOException {
            if (fields == null) {
                In in = types.vm.ask(2, 4, types.vm.out().type(id));
                List<Field> found = new ArrayList<>();
                for (int n = in.integer(); n > 0; n--) {
                    found.add(new Field(in.field(), in.text(), in.text(), in.integer()));
                }
                fields = found;
            }
            return fields;
        }

        /** This type, what it extends, then the interfaces behind any of them. */
        synchronized Set<Type> family() throws IOException {
            if (family != null) return family;
            Set<Type> all = new LinkedHashSet<>();
            all.add(this);
            for (Type t = this; t.tag == 1; ) {
                long parent = types.vm.ask(3, 1, types.vm.out().type(t.id)).type();
                if (parent == 0) break;
                all.add(t = types.get(1, parent));
            }
            List<Type> open = new ArrayList<>(all);
            while (!open.isEmpty()) {
                In in = types.vm.ask(2, 10, types.vm.out().type(open.remove(open.size() - 1).id));
                List<Long> ids = new ArrayList<>();
                for (int n = in.integer(); n > 0; n--) ids.add(in.type());
                for (long i : ids) {
                    Type t = types.get(2, i);
                    if (all.add(t)) open.add(t);
                }
            }
            return family = all;
        }

        boolean is(String signature) throws IOException {
            if (signature.equals("Ljava/lang/Object;")) return true;
            for (Type t : family()) if (t.signature.equals(signature)) return true;
            return false;
        }
    }

    private final JdwpConnection vm;
    private final Map<Long, Type> known = new ConcurrentHashMap<>();

    RemoteTypes(JdwpConnection vm) { this.vm = vm; }

    Type get(int tag, long id) throws IOException {
        Type t = known.get(id);
        if (t != null) return t;
        String signature = vm.ask(2, 1, vm.out().type(id)).text();
        Type made = new Type(this, tag, id, signature);
        Type first = known.putIfAbsent(id, made);
        return first == null ? made : first;
    }

    Type of(JdwpConnection.Remote object) throws IOException {
        In in = vm.ask(9, 1, vm.out().object(object.id));
        return get(in.octet(), in.type());
    }

    /** A loaded class by its signature, or null. */
    Type loaded(String signature) throws IOException {
        In in = vm.ask(1, 2, vm.out().text(signature));
        return in.integer() == 0 ? null : get(in.octet(), in.type());
    }

    /** Pairs of code index and line. */
    private synchronized long[][] lines(Method m) throws IOException {
        if (m.lines != null) return m.lines;
        try {
            In in = vm.ask(6, 1, vm.out().type(m.owner.id).method(m.id));
            in.whole();
            in.whole();
            long[][] rows = new long[in.integer()][];
            for (int i = 0; i < rows.length; i++) rows[i] = new long[]{in.whole(), in.integer()};
            java.util.Arrays.sort(rows, (a, b) -> Long.compare(a[0], b[0]));
            return m.lines = rows;
        } catch (Refused nativeOrStripped) {
            return m.lines = new long[0][];
        }
    }

    /** Where a line begins; a loop's header does so more than once. */
    List<Long> starts(Method m, int line) throws IOException {
        List<Long> out = new ArrayList<>();
        long before = -1;
        for (long[] row : lines(m)) {
            if (row[1] == line && before != line) out.add(row[0]);
            before = row[1];
        }
        return out;
    }

    long firstLine(Method m) throws IOException {
        long[][] rows = lines(m);
        return rows.length == 0 ? 0 : rows[0][0];
    }

    /** Variables that have a value at {@code index}. */
    List<Variable> variables(Method m, long index) throws IOException {
        synchronized (this) {
            if (m.variables == null) {
                In in = vm.ask(6, 2, vm.out().type(m.owner.id).method(m.id));
                in.integer();
                List<Variable> all = new ArrayList<>();
                for (int n = in.integer(); n > 0; n--) {
                    all.add(new Variable(in.whole(), in.text(), in.text(), in.integer() & 0xFFFFFFFFL, in.integer()));
                }
                all.sort((a, b) -> Integer.compare(a.slot, b.slot));
                m.variables = all;
            }
        }
        List<Variable> out = new ArrayList<>();
        for (Variable v : m.variables) if (v.from <= index && index < v.from + v.length) out.add(v);
        return out;
    }

    static String name(String signature) {
        int dimensions = signature.lastIndexOf('[') + 1;
        String element = signature.substring(dimensions), name;
        switch (element.charAt(0)) {
            case 'L': name = element.substring(1, element.length() - 1).replace('/', '.'); break;
            case 'B': name = "byte"; break;
            case 'C': name = "char"; break;
            case 'D': name = "double"; break;
            case 'F': name = "float"; break;
            case 'I': name = "int"; break;
            case 'J': name = "long"; break;
            case 'S': name = "short"; break;
            case 'Z': name = "boolean"; break;
            default: name = "void";
        }
        StringBuilder out = new StringBuilder(name);
        for (int i = 0; i < dimensions; i++) out.append("[]");
        return out.toString();
    }

    static String simpleName(String signature) {
        String name = name(signature);
        name = name.substring(name.lastIndexOf('.') + 1);
        String nested = name.substring(name.lastIndexOf('$') + 1);
        // Main$1 has no better name; Main$Node does.
        return nested.isEmpty() || Character.isDigit(nested.charAt(0)) ? name : nested;
    }
}
