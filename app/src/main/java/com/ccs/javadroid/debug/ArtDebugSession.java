package com.ccs.javadroid.debug;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Debugs a program running inside the IDE itself, on ART.
 *
 * <p>The thread that stopped does all the work asked of it while it waits:
 * reading variables, calling {@code toString()}, evaluating. Those may need
 * locks the program holds, and only the thread holding them can get past.</p>
 */
public final class ArtDebugSession extends DebugSession {

    private enum Step { NONE, OVER, INTO, OUT }

    private static final long ANSWER_TIMEOUT_SECONDS = 5;

    /** Read by the program at every line. */
    volatile boolean stopped;
    private volatile Step step = Step.NONE;
    private volatile Thread stepThread;
    private volatile int stepCall;
    private volatile int stepLine;

    /** Held by whichever thread is stopped; a second one waits its turn. */
    private final ReentrantLock turn = new ReentrantLock();
    private final LinkedBlockingQueue<Runnable> work = new LinkedBlockingQueue<>();
    private volatile boolean paused;
    /** The thread busy with work for the user, which must not stop at breakpoints. */
    private volatile Thread working;
    private ReflectiveValues values;
    private DebugBridge.Site site;

    /** A thread that may never be held up: blocking it would freeze the IDE. */
    private final Thread untouchable;
    private boolean warned;
    private boolean started;

    public ArtDebugSession(Thread untouchable) { this.untouchable = untouchable; }

    // ── Starting ────────────────────────────────────────────────────────────

    @Override
    public List<File> prepareClasses(List<File> classes, List<File> libraries, File work) throws IOException {
        List<File> out = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        Set<String> sources = new HashSet<>();
        Map<String, File> named = new java.util.LinkedHashMap<>();
        for (File file : classes) {
            byte[] original = Files.readAllBytes(file.toPath());
            sources.add(DebugInstrumenter.sourceOf(original));
            named.put(new org.objectweb.asm.ClassReader(original).getClassName(), file);
        }
        sources.remove(null);
        try (ClassHierarchy hierarchy = new ClassHierarchy(named, libraries)) {
            for (Map.Entry<String, File> each : named.entrySet()) {
                File file = each.getValue();
                byte[] original = Files.readAllBytes(file.toPath());
                byte[] changed = null;
                try {
                    changed = DebugInstrumenter.instrument(original, sources, hierarchy, this::site);
                } catch (RuntimeException e) {
                    // Too large with the hooks in, or bytecode ASM cannot follow.
                    // It still runs; it just cannot be stopped in.
                    skipped.add(file.getName());
                }
                if (changed == null) {
                    out.add(file);
                    continue;
                }
                File copy = new File(work, each.getKey() + ".class");
                Files.createDirectories(copy.getParentFile().toPath());
                Files.write(copy.toPath(), changed);
                out.add(copy);
            }
        }
        if (!skipped.isEmpty()) host.message("No breakpoints in: " + String.join(", ", skipped));
        apply();
        return out;
    }

    private int site(String key, int line, String className, String method, String[] names, String[] types) {
        return DebugBridge.add(new DebugBridge.Site(this, key, line, className, method, names, types));
    }

    @Override public void setBreakpoints(Map<String, Map<Integer, String>> byKey) {
        super.setBreakpoints(byKey);
        apply();
    }

    private void apply() {
        Map<String, Map<Integer, String>> wanted = breakpoints;
        DebugBridge.forEach(this, s -> {
            Map<Integer, String> lines = wanted.get(s.key);
            s.condition = lines == null ? null : lines.get(s.line);
        });
    }

    @Override public void programStarting() {
        if (!pauseAtStart) return;
        stepThread = Thread.currentThread();
        stepCall = 0;
        stepLine = -1;
        step = Step.INTO;
    }

    @Override public void programEnded() {
        stopped = true;
        paused = false;
        work.offer(() -> { });
        DebugBridge.forget(this);
        host.ended();
    }

    // ── In the program's threads ────────────────────────────────────────────

    boolean wants(int call, DebugBridge.Site at) {
        Step mode = step;
        if (mode == Step.NONE || Thread.currentThread() != stepThread) return false;
        int depth = call - stepCall;
        switch (mode) {
            case INTO: return depth != 0 || at.line != stepLine;
            case OVER: return depth < 0 || depth == 0 && at.line != stepLine;
            default: return depth < 0;
        }
    }

    void hit(int call, DebugBridge.Site at, Object[] locals) {
        Thread thread = Thread.currentThread();
        if (thread == working) return;
        if (thread == untouchable) {
            if (!warned) host.message("Breakpoints on the main thread are skipped: " + at.className + ":" + at.line);
            warned = true;
            return;
        }
        ReflectiveValues here = values(at, locals, thread);
        boolean stepping = wants(call, at);
        String reason = null;
        String condition = at.condition;
        if (!stepping && condition != null && !condition.isEmpty()) {
            Thread before = working;
            working = thread;
            try {
                if (!Evaluator.truth(here, Evaluator.parse(condition, here.isKotlin()))) return;
            } catch (Throwable failed) {
                // Stopping and saying so beats a breakpoint that silently never works.
                reason = condition + ": " + ValueTree.reason(failed);
            } finally {
                working = before;
            }
        }

        turn.lock();
        try {
            if (stopped) throw DebugBridge.stop();
            // Another thread was stopped meanwhile and the breakpoint taken away.
            if (!stepping && at.condition == null) return;
            step = Step.NONE;
            values = here;
            site = at;
            stepThread = thread;
            stepCall = call;
            stepLine = at.line;
            work.clear();
            paused = true;
            host.paused(thread.getName(), stack(at), reason);
            while (paused) {
                try {
                    Runnable task = work.take();
                    working = thread;
                    task.run();
                } catch (InterruptedException e) {
                    // Stop interrupts; so may the program, whose business it is.
                    if (stopped) break;
                    thread.interrupt();
                    if (!stoppedWithin(thread)) break;
                } finally {
                    working = null;
                }
            }
            paused = false;
            values = null;
            if (stopped) throw DebugBridge.stop();
        } finally {
            turn.unlock();
        }
    }

    /** Waits on, with the interrupt put aside until the program goes on. */
    private boolean stoppedWithin(Thread thread) {
        boolean interrupted = Thread.interrupted();
        try {
            while (paused && !stopped) {
                try {
                    Runnable task = work.take();
                    working = thread;
                    task.run();
                } catch (InterruptedException e) {
                    interrupted = true;
                } finally {
                    working = null;
                }
            }
        } finally {
            if (interrupted) thread.interrupt();
        }
        return false;
    }

    private static ReflectiveValues values(DebugBridge.Site at, Object[] locals, Thread thread) {
        Map<String, Object> byName = new LinkedHashMap<>();
        Object self = null;
        for (int i = 0; i < at.names.length; i++) {
            if (at.names[i].equals("this")) self = locals[i];
            else byName.put(at.names[i], locals[i]);
        }
        ClassLoader loader = self != null ? self.getClass().getClassLoader() : thread.getContextClassLoader();
        return new ReflectiveValues(byName, self, at.className, loader, at.key.endsWith(".kt") || at.key.endsWith(".kts"));
    }

    private static List<DebugFrame> stack(DebugBridge.Site at) {
        List<DebugFrame> out = new ArrayList<>();
        for (StackTraceElement e : new Throwable().getStackTrace()) {
            String name = e.getClassName();
            if (name.startsWith("com.ccs.javadroid.debug.") && out.isEmpty()
                    && (name.endsWith("ArtDebugSession") || name.endsWith("DebugBridge"))) continue;
            // Below this is the IDE starting the program.
            if (name.equals("java.lang.reflect.Method") || name.startsWith("jdk.internal.reflect.")
                    || name.startsWith("com.ccs.javadroid.tools.")) break;
            // Kotlin's inlined lines are only known where the program stopped.
            out.add(out.isEmpty() ? new DebugFrame(name, e.getMethodName(), at.key, at.line)
                    : new DebugFrame(name, e.getMethodName(), e.getFileName() == null ? null
                            : SourceKey.ofClass(name.replace('.', '/'), e.getFileName()), e.getLineNumber()));
        }
        return out;
    }

    // ── From the user ───────────────────────────────────────────────────────

    @Override public boolean isPaused() { return paused; }

    @Override public void resume() { go(Step.NONE); }
    @Override public void stepOver() { go(Step.OVER); }
    @Override public void stepInto() { go(Step.INTO); }
    @Override public void stepOut() { go(Step.OUT); }

    private void go(Step next) {
        if (!paused) return;
        work.offer(() -> {
            step = next;
            paused = false;
        });
        host.resumed();
    }

    @Override public void stop() {
        stopped = true;
        work.offer(() -> paused = false);
    }

    @Override public List<DebugVariable> variables(int frame) {
        if (frame != 0) {
            return Collections.singletonList(DebugVariable.note(
                    "ART shows the variables of the top frame only"));
        }
        return ask(() -> {
            List<DebugVariable> out = new ArrayList<>();
            if (values.self() != null) out.add(ValueTree.describe(values, "this", "", values.self()));
            for (int i = 0; i < site.names.length; i++) {
                String name = site.names[i];
                if (name.equals("this")) continue;
                out.add(ValueTree.describe(values, name, site.types[i], values.local(name)));
            }
            return out;
        }, Collections.emptyList());
    }

    @Override public List<DebugVariable> children(DebugVariable parent) {
        return ask(() -> ValueTree.children(values, parent.value), Collections.emptyList());
    }

    @Override public DebugVariable evaluate(int frame, String expression) {
        if (frame != 0) return DebugVariable.note("ART evaluates in the top frame only");
        return ask(() -> {
            try {
                Evaluator.Node node = Evaluator.parse(expression, values.isKotlin());
                return ValueTree.describe(values, expression, "", node.get(values));
            } catch (Exception | StackOverflowError e) {
                return DebugVariable.note(ValueTree.reason(e));
            }
        }, DebugVariable.note("The program is not paused"));
    }

    /** Has the stopped thread do something and waits for the answer. */
    @SuppressWarnings("unchecked")
    private <T> T ask(Callable<T> question, T otherwise) {
        if (!paused) return otherwise;
        FutureTask<T> task = new FutureTask<>(question);
        work.offer(task);
        try {
            return task.get(ANSWER_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            DebugVariable late = DebugVariable.note("No answer from the program in "
                    + ANSWER_TIMEOUT_SECONDS + " s");
            return otherwise instanceof List ? (T) Collections.singletonList(late) : (T) late;
        } catch (java.util.concurrent.ExecutionException e) {
            DebugVariable failed = DebugVariable.note(ValueTree.reason(e.getCause()));
            return otherwise instanceof List ? (T) Collections.singletonList(failed) : (T) failed;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return otherwise;
        }
    }
}
