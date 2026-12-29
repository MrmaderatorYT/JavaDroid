package com.ccs.javadroid.debug.jdwp;

import com.ccs.javadroid.debug.Arguments;
import com.ccs.javadroid.debug.Evaluator;
import com.ccs.javadroid.debug.ValueAccess;
import com.ccs.javadroid.debug.ValueTree;
import com.ccs.javadroid.debug.jdwp.JdwpConnection.In;
import com.ccs.javadroid.debug.jdwp.JdwpConnection.Out;
import com.ccs.javadroid.debug.jdwp.JdwpConnection.Remote;
import com.ccs.javadroid.debug.jdwp.RemoteTypes.Field;
import com.ccs.javadroid.debug.jdwp.RemoteTypes.Method;
import com.ccs.javadroid.debug.jdwp.RemoteTypes.Type;
import com.ccs.javadroid.debug.jdwp.RemoteTypes.Variable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Values of a paused program in another process, seen from one of its frames. */
final class RemoteValues implements ValueAccess {

    private static final String[] IMPLICIT = {"java/lang/", "java/util/", "java/io/", "java/math/",
            "java/time/", "java/util/function/", "java/util/stream/"};
    private static final Map<String, String> BOXES = new HashMap<>();

    static {
        BOXES.put("Ljava/lang/Integer;", "I");
        BOXES.put("Ljava/lang/Long;", "J");
        BOXES.put("Ljava/lang/Double;", "D");
        BOXES.put("Ljava/lang/Float;", "F");
        BOXES.put("Ljava/lang/Short;", "S");
        BOXES.put("Ljava/lang/Byte;", "B");
        BOXES.put("Ljava/lang/Boolean;", "Z");
        BOXES.put("Ljava/lang/Character;", "C");
    }

    /** Runs a method on the paused thread and gives back its result and exception. */
    interface Invoker { In invoke(int set, int command, Out body) throws IOException; }

    private final JdwpConnection vm;
    private final RemoteTypes types;
    private final Invoker invoker;
    private final long thread;
    private final int depth;
    private final Method method;
    private final long index;

    RemoteValues(JdwpConnection vm, RemoteTypes types, Invoker invoker, long thread, int depth,
                 Method method, long index) {
        this.vm = vm;
        this.types = types;
        this.invoker = invoker;
        this.thread = thread;
        this.depth = depth;
        this.method = method;
        this.index = index;
    }

    @Override public boolean isKotlin() {
        try {
            String source = method.owner.source();
            return source != null && source.endsWith(".kt");
        } catch (IOException e) {
            return false;
        }
    }

    // ── The frame ───────────────────────────────────────────────────────────

    /** Calling a method moves the thread, after which old frame numbers mean nothing. */
    private long frame() throws IOException {
        In in = vm.ask(11, 6, vm.out().object(thread).integer(depth).integer(1));
        in.integer();
        return in.frame();
    }

    List<Variable> variables() throws IOException { return types.variables(method, index); }

    /** Values of several variables at once. */
    List<Object> read(List<Variable> variables) throws IOException {
        if (variables.isEmpty()) return Collections.emptyList();
        Out ask = vm.out().object(thread).frame(frame()).integer(variables.size());
        for (Variable v : variables) ask.integer(v.slot).octet(v.signature.charAt(0));
        In in = vm.ask(16, 1, ask);
        List<Object> out = new ArrayList<>();
        for (int n = in.integer(); n > 0; n--) out.add(in.value());
        return out;
    }

    @Override public Object local(String name) throws IOException {
        for (Variable v : variables()) {
            if (v.name.equals(name)) return read(Collections.singletonList(v)).get(0);
        }
        return NONE;
    }

    @Override public Object self() throws IOException {
        if (method.isStatic()) return null;
        return vm.ask(16, 3, vm.out().object(thread).frame(frame())).value();
    }

    @Override public Object currentType() { return method.owner; }

    // ── Types ───────────────────────────────────────────────────────────────

    @Override public Object type(String name) throws IOException {
        String own = method.owner.signature.substring(1, method.owner.signature.length() - 1);
        String path = name.replace('.', '$');
        List<String> candidates = new ArrayList<>();
        for (String outer = own; ; outer = outer.substring(0, outer.lastIndexOf('$'))) {
            if (outer.endsWith("/" + name) || outer.endsWith("$" + name) || outer.equals(name)) candidates.add(outer);
            candidates.add(outer + "$" + path);
            if (outer.indexOf('$') < 0) break;
        }
        candidates.add(own.substring(0, own.lastIndexOf('/') + 1) + path);
        for (String prefix : IMPLICIT) candidates.add(prefix + path);
        for (String full = name.replace('.', '/'); full.indexOf('/') > 0; ) {
            candidates.add(full);
            int slash = full.lastIndexOf('/');
            full = full.substring(0, slash) + "$" + full.substring(slash + 1);
        }
        for (String c : candidates) {
            Type t = types.loaded("L" + c + ";");
            if (t != null) return t;
        }
        // Not used by the program so far. Lower-case names are variables more
        // often than classes, and each miss costs an exception over there.
        if (!Character.isUpperCase(name.charAt(name.lastIndexOf('.') + 1))) return null;
        for (String c : candidates) {
            Type t = load(c.replace('/', '.'));
            if (t != null) return t;
        }
        return null;
    }

    private Type load(String name) throws IOException {
        Remote loader = (Remote) vm.ask(2, 2, vm.out().type(method.owner.id)).value('l');
        Type owner = types.loaded("Ljava/lang/Class;");
        for (Method m : owner.methods()) {
            if (!m.name.equals("forName") || !m.signature.startsWith("(Ljava/lang/String;ZLjava/lang/ClassLoader;)")) continue;
            In in = invoker.invoke(3, 3, vm.out().type(owner.id).object(thread).method(m.id).integer(3)
                    .value(string(name)).value(true).value(loader).integer(1));
            Object result = in.value();
            if (in.value() != null || result == null) return null;
            In reflected = vm.ask(17, 1, vm.out().object(((Remote) result).id));
            return types.get(reflected.octet(), reflected.type());
        }
        return null;
    }

    @Override public boolean isInstance(Object value, Object type) throws IOException {
        return is(value, ((Type) type).signature);
    }

    @Override public boolean isInstance(Object value, String className) throws IOException {
        return is(value, "L" + className.replace('.', '/') + ";");
    }

    private boolean is(Object value, String signature) throws IOException {
        if (value == null) return false;
        Type type = typeOf(value);
        return type != null && type.is(signature);
    }

    /** The class of a value; for a primitive, the class of its box. */
    private Type typeOf(Object value) throws IOException {
        if (value instanceof Remote) return types.of((Remote) value);
        return types.loaded("L" + value.getClass().getName().replace('.', '/') + ";");
    }

    @Override public String typeName(Object value) throws IOException {
        return value == null ? "null" : typeOf(value).simpleName();
    }

    // ── Fields ──────────────────────────────────────────────────────────────

    @Override public Object field(Object target, String name) throws IOException {
        if (!(target instanceof Remote)) return NONE;
        for (Type t : typeOf(target).family()) {
            for (Field f : t.fields()) {
                if (!f.name.equals(name)) continue;
                return f.isStatic() ? constant(t, f) : read((Remote) target, Collections.singletonList(f)).get(0);
            }
        }
        return NONE;
    }

    @Override public Object staticField(Object type, String name) throws IOException {
        for (Type t : ((Type) type).family()) {
            for (Field f : t.fields()) if (f.isStatic() && f.name.equals(name)) return constant(t, f);
        }
        return NONE;
    }

    private Object constant(Type owner, Field f) throws IOException {
        In in = vm.ask(2, 6, vm.out().type(owner.id).integer(1).field(f.id));
        in.integer();
        return in.value();
    }

    private List<Object> read(Remote object, List<Field> fields) throws IOException {
        if (fields.isEmpty()) return Collections.emptyList();
        Out ask = vm.out().object(object.id).integer(fields.size());
        for (Field f : fields) ask.field(f.id);
        In in = vm.ask(9, 2, ask);
        List<Object> out = new ArrayList<>();
        for (int n = in.integer(); n > 0; n--) out.add(in.value());
        return out;
    }

    @Override public List<Member> fields(Object value) throws IOException {
        List<Field> all = new ArrayList<>();
        for (Type t : typeOf(value).family()) {
            if (t.tag != 1) break;
            for (Field f : t.fields()) if (!f.isStatic()) all.add(f);
        }
        List<Object> values = read((Remote) value, all);
        List<Member> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            out.add(new Member(all.get(i).name, RemoteTypes.simpleName(all.get(i).signature), values.get(i)));
        }
        return out;
    }

    // ── Calls ───────────────────────────────────────────────────────────────

    @Override public Object call(Object target, String name, List<Object> args) throws Exception {
        Remote on = target instanceof Remote ? (Remote) target : box(target);
        Type type = types.of(on);
        return run(type, on, pick(type, false, name, args), args);
    }

    @Override public Object callStatic(Object type, String name, List<Object> args) throws Exception {
        if (type == null) throw new Evaluator.Missing("No method " + name + "()");
        return run((Type) type, null, pick((Type) type, true, name, args), args);
    }

    private Method pick(Type type, boolean onlyStatic, String name, List<Object> args) throws IOException, Evaluator.Problem {
        boolean named = false;
        Method best = null;
        int bestCost = Integer.MAX_VALUE;
        for (Type t : type.family()) {
            for (Method m : t.methods()) {
                // 0x40: the bridge to a method with the erased signature.
                if (!m.name.equals(name) || (m.modifiers & 0x40) != 0) continue;
                named = true;
                if (onlyStatic && !m.isStatic()) continue;
                int cost = cost(m.parameters(), args);
                if (cost < bestCost) {
                    best = m;
                    bestCost = cost;
                }
            }
        }
        if (best == null) {
            throw new Evaluator.Missing(named ? "No " + name + "() takes these arguments"
                    : "No method " + name + "() in " + type.simpleName());
        }
        return best;
    }

    private int cost(List<String> parameters, List<Object> args) throws IOException {
        if (parameters.size() != args.size()) return Integer.MAX_VALUE;
        int total = 0;
        for (int i = 0; i < args.size(); i++) {
            String want = parameters.get(i);
            Object arg = args.get(i);
            int cost;
            if (want.length() == 1) {
                cost = Arguments.cost(plain(arg), RemoteTypes.name(want));
            } else if (arg == null) {
                cost = 1;
            } else {
                Type type = typeOf(arg);
                cost = type.signature.equals(want) ? 0 : !type.is(want) ? -1
                        : want.equals("Ljava/lang/Object;") ? 40 : 20;
                // f(int) before f(Object) for a number.
                if (cost >= 0 && ValueTree.isBox(arg)) cost += 30;
            }
            if (cost < 0) return Integer.MAX_VALUE;
            total += cost;
        }
        return total;
    }

    private Object run(Type type, Remote target, Method m, List<Object> args) throws Exception {
        List<String> parameters = m.parameters();
        List<Object> values = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            Object arg = args.get(i);
            values.add(parameters.get(i).length() == 1
                    ? Arguments.widen(plain(arg), RemoteTypes.name(parameters.get(i)))
                    : arg == null || arg instanceof Remote ? arg : box(arg));
        }
        Out body = vm.out();
        int set, command;
        if (m.isStatic()) {
            body.type(m.owner.id).object(thread).method(m.id);
            set = m.owner.tag == 2 ? 5 : 3;
            command = m.owner.tag == 2 ? 1 : 3;
        } else {
            body.object(target.id).object(thread).type(m.owner.id).method(m.id);
            set = 9;
            command = 6;
        }
        body.integer(values.size());
        for (Object v : values) body.value(v);
        In in = invoker.invoke(set, command, body.integer(1));
        Object result = in.value();
        Object thrown = in.value();
        if (thrown != null) {
            Object message = plain(field(thrown, "detailMessage"));
            throw new Evaluator.Problem(typeName(thrown) + (message == null || message == NONE ? "" : ": " + message));
        }
        return result;
    }

    private Remote box(Object value) throws IOException {
        if (value instanceof String) return string((String) value);
        Type type = typeOf(value);
        for (Method m : type.methods()) {
            if (!m.name.equals("valueOf") || !m.isStatic() || m.parameters().size() != 1
                    || !m.parameters().get(0).equals(BOXES.get(type.signature))) continue;
            return (Remote) invoker.invoke(3, 3, vm.out().type(type.id).object(thread).method(m.id)
                    .integer(1).value(value).integer(1)).value();
        }
        throw new IOException("Cannot pass " + value);
    }

    private Remote string(String text) throws IOException {
        return new Remote('s', vm.ask(1, 11, vm.out().text(text)).object());
    }

    // ── Values ──────────────────────────────────────────────────────────────

    @Override public int length(Object value) throws IOException {
        return value instanceof Remote && ((Remote) value).tag == '['
                ? vm.ask(13, 1, vm.out().object(((Remote) value).id)).integer() : -1;
    }

    @Override public List<Object> elements(Object array, int from, int count) throws IOException {
        if (count <= 0) return Collections.emptyList();
        In in = vm.ask(13, 2, vm.out().object(((Remote) array).id).integer(from).integer(count));
        int tag = in.octet();
        boolean objects = "BCDFIJSZ".indexOf(tag) < 0;
        List<Object> out = new ArrayList<>();
        // Only objects carry a tag each, for they may be of different kinds.
        for (int n = in.integer(); n > 0; n--) out.add(objects ? in.value() : in.value(tag));
        return out;
    }

    @Override public boolean same(Object a, Object b) { return a.equals(b); }

    @Override public Object plain(Object value) throws IOException {
        if (!(value instanceof Remote)) return value;
        Remote r = (Remote) value;
        if (r.tag == 's') return vm.ask(10, 1, vm.out().object(r.id)).text();
        if (r.tag != 'L') return value;
        Type type = types.of(r);
        if (!BOXES.containsKey(type.signature)) return value;
        for (Field f : type.fields()) if (f.name.equals("value")) return read(r, Collections.singletonList(f)).get(0);
        return value;
    }

    @Override public String text(Object value) throws Exception {
        Type type = typeOf(value);
        Method m = pick(type, false, "toString", Collections.emptyList());
        if (m.owner.signature.equals("Ljava/lang/Object;")) return null;
        return (String) plain(call(value, "toString", Collections.emptyList()));
    }
}
