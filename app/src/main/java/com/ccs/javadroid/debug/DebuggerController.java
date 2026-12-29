package com.ccs.javadroid.debug;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.ccs.javadroid.debug.jdwp.JdwpDebugSession;

import java.io.File;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Stands between the screen and whatever runtime the program is on.
 *
 * <p>The screen is only ever called on the main thread and never waits; the
 * session is only ever called off it.</p>
 */
public final class DebuggerController {

    public static final class Pause {
        public final String thread;
        /** The top frame first. */
        public final List<DebugFrame> frames;
        /** Why, when it is not simply a breakpoint or a step; or null. */
        public final String reason;

        Pause(String thread, List<DebugFrame> frames, String reason) {
            this.thread = thread;
            this.frames = frames;
            this.reason = reason;
        }
    }

    public interface Listener {
        void onStarted();
        void onPaused(Pause pause);
        void onResumed();
        void onMessage(String text);
        void onEnded();
    }

    private static final DebuggerController INSTANCE = new DebuggerController();
    private static final String PREFERENCES = "debugger";

    public final Breakpoints breakpoints = new Breakpoints();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "debugger");
        t.setDaemon(true);
        return t;
    });
    private Listener listener;
    private boolean loaded;
    private volatile DebugSession session;
    private volatile Pause pause;
    /** Files compiled from a copy, by the name the copy went under. */
    private final Map<String, File> compiledAs = new ConcurrentHashMap<>();

    private DebuggerController() {}

    public static DebuggerController getInstance() { return INSTANCE; }

    public void setListener(Listener listener) { this.listener = listener; }

    /** Brings back the breakpoints of the last time. */
    public void load(Context context) {
        if (loaded) return;
        loaded = true;
        SharedPreferences saved = context.getApplicationContext()
                .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
        breakpoints.load(saved.getString("breakpoints", ""));
        breakpoints.setListener(() -> {
            saved.edit().putString("breakpoints", breakpoints.save()).apply();
            sendBreakpoints();
        });
    }

    // ── One session ─────────────────────────────────────────────────────────

    /** A session to run a program with; nothing happens until something does. */
    public DebugSession begin(boolean javaSe, boolean pauseAtStart, boolean pauseOnExceptions) {
        finish();
        DebugSession next = javaSe ? new JdwpDebugSession() : new ArtDebugSession(main.getLooper().getThread());
        compiledAs.clear();
        next.setPauseAtStart(pauseAtStart);
        next.setPauseOnExceptions(pauseOnExceptions);
        next.attach(new DebugSession.Host() {
            @Override public void paused(String thread, List<DebugFrame> frames, String reason) {
                Pause now = new Pause(thread, frames, reason);
                tell(next, l -> {
                    pause = now;
                    l.onPaused(now);
                });
            }

            @Override public void resumed() {
                tell(next, l -> {
                    pause = null;
                    l.onResumed();
                });
            }

            @Override public void message(String text) { tell(next, l -> l.onMessage(text)); }

            @Override public void ended() {
                tell(next, l -> {
                    session = null;
                    pause = null;
                    l.onEnded();
                });
            }

            @Override public void compiledAs(File original, String key) {
                compiledAs.put(key, original);
                next.setBreakpoints(byKey());
            }
        });
        session = next;
        next.setBreakpoints(byKey());
        if (listener != null) listener.onStarted();
        return next;
    }

    /** On the main thread, unless another session has begun by then. */
    private void tell(DebugSession from, Consumer<Listener> news) {
        main.post(() -> {
            if (session == from && listener != null) news.accept(listener);
        });
    }

    private Map<String, Map<Integer, String>> byKey() {
        Map<String, Map<Integer, String>> keys = new HashMap<>(breakpoints.byKey());
        for (Map.Entry<String, File> e : compiledAs.entrySet()) {
            keys.put(e.getKey(), breakpoints.in(e.getValue()));
        }
        return keys;
    }

    private void sendBreakpoints() {
        DebugSession now = session;
        if (now != null) worker.execute(() -> now.setBreakpoints(byKey()));
    }

    /** Ends the program being debugged. */
    public void stop() {
        DebugSession now = session;
        // Not on the worker, which may be waiting for an answer that never comes.
        if (now != null) new Thread(now::stop, "debugger-stop").start();
    }

    /** The run is over, whether or not the program was ever started. */
    public void finish() {
        DebugSession now = session;
        if (now != null) new Thread(now::programEnded, "debugger-stop").start();
    }

    public boolean isDebugging() { return session != null; }
    public boolean isPaused() { return pause != null; }
    public Pause pause() { return pause; }

    public void resume() { control(DebugSession::resume); }
    public void stepOver() { control(DebugSession::stepOver); }
    public void stepInto() { control(DebugSession::stepInto); }
    public void stepOut() { control(DebugSession::stepOut); }

    private void control(Consumer<DebugSession> action) {
        DebugSession now = session;
        if (now != null && pause != null) worker.execute(() -> action.accept(now));
    }

    // ── Questions ───────────────────────────────────────────────────────────

    public void variables(int frame, Consumer<List<DebugVariable>> then) {
        ask(s -> s.variables(frame), then);
    }

    public void children(DebugVariable parent, Consumer<List<DebugVariable>> then) {
        ask(s -> s.children(parent), then);
    }

    public void evaluate(int frame, String expression, Consumer<DebugVariable> then) {
        ask(s -> s.evaluate(frame, expression), then);
    }

    /** The answer is dropped when the program has moved on before it came. */
    private <T> void ask(Function<DebugSession, T> question, Consumer<T> then) {
        DebugSession now = session;
        Pause asked = pause;
        if (now == null || asked == null) return;
        worker.execute(() -> {
            if (pause != asked) return;
            T answer = question.apply(now);
            main.post(() -> {
                if (pause == asked) then.accept(answer);
            });
        });
    }

    /** The first frame that has a file in the project, as its index and that file. */
    public void locate(File project, List<DebugFrame> frames, int from, java.util.function.BiConsumer<Integer, File> then) {
        Pause asked = pause;
        worker.execute(() -> {
            for (int i = from; i < frames.size(); i++) {
                File file = fileOf(frames.get(i).sourceKey, project);
                if (file == null) continue;
                int found = i;
                main.post(() -> {
                    if (pause == asked) then.accept(found, file);
                });
                return;
            }
        });
    }

    private File fileOf(String key, File project) {
        if (key == null) return null;
        File original = compiledAs.get(key);
        if (original != null) return original;
        if (project == null) return null;
        String name = key.substring(key.lastIndexOf('/') + 1);
        Deque<File> open = new ArrayDeque<>(Collections.singletonList(project));
        while (!open.isEmpty()) {
            File[] children = open.pop().listFiles();
            if (children == null) continue;
            for (File child : children) {
                if (child.isDirectory()) {
                    if (!child.getName().startsWith(".")) open.push(child);
                } else if (child.getName().equals(name) && SourceKey.of(child).equals(key)) {
                    return child;
                }
            }
        }
        return null;
    }
}
