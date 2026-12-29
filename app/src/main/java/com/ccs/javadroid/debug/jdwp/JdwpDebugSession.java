package com.ccs.javadroid.debug.jdwp;

import com.ccs.javadroid.debug.DebugFrame;
import com.ccs.javadroid.debug.DebugSession;
import com.ccs.javadroid.debug.DebugVariable;
import com.ccs.javadroid.debug.Evaluator;
import com.ccs.javadroid.debug.ValueTree;
import com.ccs.javadroid.debug.jdwp.JdwpConnection.In;
import com.ccs.javadroid.debug.jdwp.JdwpConnection.Location;
import com.ccs.javadroid.debug.jdwp.JdwpConnection.Out;
import com.ccs.javadroid.debug.jdwp.JdwpConnection.Remote;
import com.ccs.javadroid.debug.jdwp.RemoteTypes.Method;
import com.ccs.javadroid.debug.jdwp.RemoteTypes.Type;
import com.ccs.javadroid.debug.jdwp.RemoteTypes.Variable;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Debugs a program on a real Java virtual machine, through its own debugger agent.
 *
 * <p>The IDE listens and the VM calls: that way there is no moment at which a
 * port stands open for whoever else is on the device to attach to.</p>
 */
public final class JdwpDebugSession extends DebugSession {

    /** Code nobody opened the debugger for, including what starts the program. */
    private static final String[] FOREIGN = {"java.*", "javax.*", "jdk.*", "sun.*", "com.sun.*",
            "com.ccs.javadroid.*", "org.eclipse.jdt.*", "org.junit.*"};

    private static final int STEP = 1, BREAKPOINT = 2, EXCEPTION = 4, CLASS_PREPARE = 8, VM_START = 90, VM_DEATH = 99;
    private static final int INTO = 0, OVER = 1, OUT = 2;
    private static final int MAX_FRAMES = 200;
    private static final int CONNECT_TIMEOUT_MS = 60_000;
    private static final int CALL_TIMEOUT_SECONDS = 5;

    /** One line asked of one class; a class loaded twice has two. */
    private static final class Trap {
        final String key;
        final int line;

        Trap(String key, int line) {
            this.key = key;
            this.line = line;
        }
    }

    private static final class Event {
        int kind;
        int request;
        long thread;
        Location location;
        Location caughtAt;
        Object exception;
        Type type;
        int typeTag;
        long typeId;
    }

    private volatile ServerSocket listener;
    private volatile JdwpConnection vm;
    private volatile RemoteTypes types;
    /** Separate, because a condition may call code that loads classes. */
    private final ExecutorService loading = worker("jdwp-classes");
    private final ExecutorService stops = worker("jdwp-stops");

    private final Map<Integer, Trap> traps = new ConcurrentHashMap<>();
    /** Loaded classes by the file they come from. */
    private final Map<String, List<Type>> loaded = new HashMap<>();
    private volatile int startTrap;
    private volatile int stepRequest;
    private boolean watchingExceptions;

    private volatile boolean paused;
    private volatile boolean calling;
    private long thread;
    private volatile List<Location> frames = Collections.emptyList();
    /** Results of calls, which nothing in the program refers to. */
    private final List<Long> kept = Collections.synchronizedList(new ArrayList<>());
    private final AtomicBoolean over = new AtomicBoolean();

    private static ExecutorService worker(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        });
    }

    // ── Starting ────────────────────────────────────────────────────────────

    @Override public List<String> vmArguments() throws IOException {
        InetAddress here = InetAddress.getByName("127.0.0.1");
        ServerSocket server = new ServerSocket(0, 1, here);
        server.setSoTimeout(CONNECT_TIMEOUT_MS);
        listener = server;
        Thread accept = new Thread(() -> {
            try (ServerSocket s = server) {
                connect(s.accept());
            } catch (IOException e) {
                if (!over.get()) host.message("The virtual machine did not connect: " + e.getMessage());
            }
        }, "jdwp-accept");
        accept.setDaemon(true);
        accept.start();
        return Collections.singletonList("-agentlib:jdwp=transport=dt_socket,server=n,suspend=y,address=127.0.0.1:"
                + server.getLocalPort());
    }

    private void connect(Socket socket) throws IOException {
        JdwpConnection connection = new JdwpConnection(socket);
        types = new RemoteTypes(connection);
        vm = connection;
        connection.start(this::arrived, this::gone);
        connection.readSizes();
        Out prepare = connection.out().octet(CLASS_PREPARE).octet(1).integer(FOREIGN.length);
        for (String pattern : FOREIGN) prepare.octet(6).text(pattern);
        connection.ask(15, 1, prepare);
        connection.ask(1, 9, connection.out());
    }

    private void gone() {
        boolean was = paused;
        paused = false;
        if (was) host.resumed();
        programEnded();
    }

    @Override public void programEnded() {
        if (!over.compareAndSet(false, true)) return;
        paused = false;
        ServerSocket waiting = listener;
        try {
            if (waiting != null) waiting.close();
        } catch (IOException ignored) {
            // Nobody was coming.
        }
        JdwpConnection connection = vm;
        if (connection != null) connection.close();
        loading.shutdown();
        stops.shutdown();
        host.ended();
    }

    // ── Events ──────────────────────────────────────────────────────────────

    /** On the reader thread: read the packet, hand it on, never wait. */
    private void arrived(In in) {
        int policy = in.octet();
        List<Event> events = new ArrayList<>();
        boolean stop = false;
        for (int n = in.integer(); n > 0; n--) {
            Event e = new Event();
            e.kind = in.octet();
            e.request = in.integer();
            switch (e.kind) {
                case VM_START: return;
                case VM_DEATH: return;
                case STEP: case BREAKPOINT:
                    e.thread = in.object();
                    e.location = in.location();
                    stop = true;
                    break;
                case EXCEPTION:
                    e.thread = in.object();
                    e.location = in.location();
                    e.exception = in.value();
                    e.caughtAt = in.location();
                    stop = true;
                    break;
                case CLASS_PREPARE:
                    e.thread = in.object();
                    e.typeTag = in.octet();
                    e.typeId = in.type();
                    in.text();
                    in.integer();
                    break;
                default:
                    return;
            }
            events.add(e);
        }
        if (stop && calling) {
            // Code the debugger calls does not stop in it. Answered here, for the
            // thread that deals with stops may be the one waiting for that call.
            release(0);
            return;
        }
        boolean stopping = stop;
        try {
            (stop ? stops : loading).execute(() -> {
                try {
                    if (stopping) stopped(events);
                    else prepared(events);
                } catch (IOException | RuntimeException e) {
                    if (over.get()) return;
                    host.message(ValueTree.reason(e));
                    release(stopping ? 0 : events.get(0).thread);
                    return;
                }
                if (!stopping && policy != 0) release(events.get(0).thread);
            });
        } catch (RejectedExecutionException ended) {
            // The program is over and so is the interest in it.
        }
    }

    /** Lets a thread go on, or with 0 all of them. */
    private void release(long thread) {
        JdwpConnection connection = vm;
        try {
            if (thread == 0) connection.send(1, 9, connection.out());
            else connection.send(11, 3, connection.out().object(thread));
        } catch (IOException ended) {
            // Nothing left to release.
        }
    }

    private void prepared(List<Event> events) throws IOException {
        for (Event e : events) {
            Type type = types.get(e.typeTag, e.typeId);
            String key = type.source();
            if (key == null) continue;
            synchronized (loaded) {
                loaded.computeIfAbsent(key, k -> new ArrayList<>()).add(type);
                Map<Integer, String> wanted = breakpoints.get(key);
                if (wanted != null) for (int line : wanted.keySet()) set(type, key, line);
            }
            if (pauseAtStart && startTrap == 0) {
                for (Method m : type.methods()) {
                    if (m.name.equals("main") && m.isStatic() && m.signature.equals("([Ljava/lang/String;)V")) {
                        startTrap = trap(type, m, types.firstLine(m));
                    }
                }
            }
            if (pauseOnExceptions && !watchingExceptions) {
                // Not before now: loading and compiling throw a good many.
                watchingExceptions = true;
                vm.ask(15, 1, vm.out().octet(EXCEPTION).octet(2).integer(1).octet(8).type(0).octet(1).octet(1));
            }
        }
    }

    private void set(Type type, String key, int line) throws IOException {
        for (Method m : type.methods()) {
            for (long index : types.starts(m, line)) traps.put(trap(type, m, index), new Trap(key, line));
        }
    }

    private int trap(Type type, Method m, long index) throws IOException {
        return vm.ask(15, 1, vm.out().octet(BREAKPOINT).octet(2).integer(1).octet(7)
                .location(new Location(type.tag, type.id, m.id, index))).integer();
    }

    private void clear(int kind, int request) throws IOException {
        vm.ask(15, 2, vm.out().octet(kind).integer(request));
    }

    private void stopped(List<Event> events) throws IOException {
        Event first = events.get(0);
        boolean stop = false;
        String reason = null;
        for (Event e : events) {
            if (e.kind == STEP) {
                stop = true;
            } else if (e.kind == EXCEPTION) {
                if (caughtByProgram(e)) continue;
                stop = true;
                reason = describe(e);
            } else if (e.request == startTrap) {
                stop = true;
            } else {
                Trap trap = traps.get(e.request);
                Map<Integer, String> lines = trap == null ? null : breakpoints.get(trap.key);
                String condition = lines == null ? null : lines.get(trap.line);
                if (condition == null) continue;
                if (condition.isEmpty()) {
                    stop = true;
                    continue;
                }
                try {
                    RemoteValues here = at(e.thread, 0, e.location);
                    if (Evaluator.truth(here, Evaluator.parse(condition, here.isKotlin()))) stop = true;
                } catch (Exception | StackOverflowError failed) {
                    if (over.get()) return;
                    stop = true;
                    reason = condition + ": " + ValueTree.reason(failed);
                }
            }
        }
        if (!stop) {
            letGo();
            release(0);
            return;
        }
        if (stepRequest != 0) {
            clear(STEP, stepRequest);
            stepRequest = 0;
        }
        thread = first.thread;
        List<DebugFrame> shown = stack();
        if (shown.isEmpty()) {
            // Whatever called the program, passing on what the program threw.
            release(0);
            return;
        }
        String name = vm.ask(11, 1, vm.out().object(thread)).text();
        paused = true;
        host.paused(name, shown, reason);
    }

    /**
     * Whether the program deals with an exception itself. The one it leaves is
     * caught as well, by the reflection that called {@code main}.
     */
    private boolean caughtByProgram(Event e) throws IOException {
        if (e.caughtAt.type == 0) return false;
        String catcher = types.get(e.caughtAt.tag, e.caughtAt.type).name();
        return !(catcher.startsWith("jdk.internal.reflect.") || catcher.startsWith("java.lang.reflect.")
                || catcher.startsWith("java.lang.invoke.") || catcher.startsWith("com.ccs.javadroid."));
    }

    private String describe(Event e) throws IOException {
        RemoteValues here = at(e.thread, 0, e.location);
        Object message = here.plain(here.field(e.exception, "detailMessage"));
        return types.of((Remote) e.exception).name() + (message instanceof String ? ": " + message : "");
    }

    private List<DebugFrame> stack() throws IOException {
        int count = vm.ask(11, 7, vm.out().object(thread)).integer();
        In in = vm.ask(11, 6, vm.out().object(thread).integer(0).integer(Math.min(count, MAX_FRAMES)));
        List<Location> where = new ArrayList<>();
        for (int n = in.integer(); n > 0; n--) {
            in.frame();
            where.add(in.location());
        }
        List<DebugFrame> shown = new ArrayList<>();
        for (Location l : where) {
            Type type = types.get(l.tag, l.type);
            String name = type.name();
            // Below this is what started the program.
            if (name.startsWith("jdk.internal.reflect.") || name.equals("java.lang.reflect.Method")
                    || name.startsWith("com.ccs.javadroid.javase.")) break;
            Method m = type.method(l.method);
            shown.add(new DebugFrame(name, m.name, type.source(), m.line(l.index)));
        }
        // From JDK 18 on, reflection calls main through method handles.
        while (!shown.isEmpty() && shown.get(shown.size() - 1).className.startsWith("java.lang.invoke.")) {
            shown.remove(shown.size() - 1);
        }
        frames = where;
        return shown;
    }

    // ── From the user ───────────────────────────────────────────────────────

    @Override public void setBreakpoints(Map<String, Map<Integer, String>> byKey) {
        synchronized (loaded) {
            Map<String, Map<Integer, String>> before = breakpoints;
            super.setBreakpoints(byKey);
            if (vm == null || over.get()) return;
            try {
                for (Map.Entry<Integer, Trap> t : new ArrayList<>(traps.entrySet())) {
                    Map<Integer, String> lines = byKey.get(t.getValue().key);
                    if (lines != null && lines.containsKey(t.getValue().line)) continue;
                    traps.remove(t.getKey());
                    clear(BREAKPOINT, t.getKey());
                }
                for (Map.Entry<String, Map<Integer, String>> file : byKey.entrySet()) {
                    Map<Integer, String> old = before.getOrDefault(file.getKey(), Collections.emptyMap());
                    for (int line : file.getValue().keySet()) {
                        if (old.containsKey(line)) continue;
                        for (Type t : loaded.getOrDefault(file.getKey(), Collections.emptyList())) {
                            set(t, file.getKey(), line);
                        }
                    }
                }
            } catch (IOException e) {
                if (!over.get()) host.message(ValueTree.reason(e));
            }
        }
    }

    @Override public boolean isPaused() { return paused; }

    @Override public void resume() { go(-1); }
    @Override public void stepOver() { go(OVER); }
    @Override public void stepInto() { go(INTO); }
    @Override public void stepOut() { go(OUT); }

    private void go(int depth) {
        if (!paused) return;
        try {
            letGo();
            if (depth >= 0) {
                Out step = vm.out().octet(STEP).octet(2).integer(1 + FOREIGN.length)
                        .octet(10).object(thread).integer(1).integer(depth);
                for (String pattern : FOREIGN) step.octet(6).text(pattern);
                stepRequest = vm.ask(15, 1, step).integer();
            }
            paused = false;
            host.resumed();
            release(0);
        } catch (IOException e) {
            host.message(ValueTree.reason(e));
        }
    }

    /** Results of calls may be collected again. */
    private void letGo() throws IOException {
        List<Long> ids;
        synchronized (kept) {
            ids = new ArrayList<>(kept);
            kept.clear();
        }
        for (long id : ids) vm.send(9, 8, vm.out().object(id));
    }

    @Override public void stop() {
        JdwpConnection connection = vm;
        try {
            if (connection != null) connection.send(1, 10, connection.out().integer(130));
        } catch (IOException ended) {
            // Which is what was wanted.
        }
        programEnded();
    }

    private RemoteValues at(long thread, int depth, Location l) throws IOException {
        return new RemoteValues(vm, types, (set, command, body) -> call(thread, set, command, body), thread, depth,
                types.get(l.tag, l.type).method(l.method), l.index);
    }

    private In call(long thread, int set, int command, Out body) throws IOException {
        calling = true;
        try {
            CompletableFuture<In> answer = vm.send(set, command, body);
            In in = JdwpConnection.await(answer, CALL_TIMEOUT_SECONDS);
            Object result = in.again().value();
            if (result instanceof Remote) {
                kept.add(((Remote) result).id);
                vm.send(9, 7, vm.out().object(((Remote) result).id));
            }
            return in;
        } finally {
            calling = false;
        }
    }

    @Override public List<DebugVariable> variables(int frame) {
        return ask(() -> {
            RemoteValues here = at(thread, frame, frames.get(frame));
            List<DebugVariable> out = new ArrayList<>();
            Object self = here.self();
            if (self != null) out.add(ValueTree.describe(here, "this", "", self));
            List<Variable> all;
            try {
                all = here.variables();
            } catch (JdwpConnection.Refused stripped) {
                out.add(DebugVariable.note(stripped.getMessage()));
                return out;
            }
            List<Variable> shown = new ArrayList<>();
            for (Variable v : all) if (!v.name.equals("this")) shown.add(v);
            List<Object> values = here.read(shown);
            for (int i = 0; i < shown.size(); i++) {
                out.add(ValueTree.describe(here, shown.get(i).name, RemoteTypes.simpleName(shown.get(i).signature),
                        values.get(i)));
            }
            return out;
        });
    }

    @Override public List<DebugVariable> children(DebugVariable parent) {
        return ask(() -> ValueTree.children(at(thread, 0, frames.get(0)), parent.handle()));
    }

    @Override public DebugVariable evaluate(int frame, String expression) {
        return ask(() -> {
            RemoteValues here = at(thread, frame, frames.get(frame));
            Object value = Evaluator.parse(expression, here.isKotlin()).get(here);
            return Collections.singletonList(ValueTree.describe(here, expression, "", value));
        }).get(0);
    }

    private interface Question { List<DebugVariable> answer() throws Exception; }

    private List<DebugVariable> ask(Question question) {
        if (!paused) return Collections.singletonList(DebugVariable.note("The program is not paused"));
        try {
            return question.answer();
        } catch (Exception | StackOverflowError e) {
            return Collections.singletonList(DebugVariable.note(ValueTree.reason(e)));
        }
    }
}
