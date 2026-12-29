package com.ccs.javadroid.debug;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What instrumented code calls; see {@link DebugInstrumenter}.
 *
 * <p>Names and signatures here are written into bytecode, so nothing may rename
 * them. Everything else about a session is in {@link ArtDebugSession}.</p>
 */
public final class DebugBridge {

    /** One line of one method. */
    static final class Site {
        final ArtDebugSession session;
        final String key;
        final int line;
        final String className;
        final String method;
        final String[] names;
        final String[] types;
        /** Null without a breakpoint, empty for one without a condition. */
        volatile String condition;

        Site(ArtDebugSession session, String key, int line, String className, String method,
             String[] names, String[] types) {
            this.session = session;
            this.key = key;
            this.line = line;
            this.className = className;
            this.method = method;
            this.names = names;
            this.types = types;
        }
    }

    /** Ends a program that is no longer wanted, from inside its own code. */
    static final class Stopped extends Error {
        Stopped() { super("Debugging stopped", null, false, false); }
    }

    private static volatile Site[] sites = new Site[256];
    private static int count;
    /**
     * Numbers calls in the order they are made. A caller's number is always
     * smaller than that of anything it calls, so "back in this method or
     * further out" is one comparison and the stack need not be walked.
     */
    private static final AtomicInteger calls = new AtomicInteger();

    private DebugBridge() {}

    static synchronized int add(Site site) {
        if (count == sites.length) sites = Arrays.copyOf(sites, count * 2);
        sites[count] = site;
        return count++;
    }

    /** Forgets a session. Numbers are not reused: its program may still be running. */
    static synchronized void forget(ArtDebugSession session) {
        Site[] kept = sites.clone();
        for (int i = 0; i < count; i++) if (kept[i] != null && kept[i].session == session) kept[i] = null;
        sites = kept;
    }

    static synchronized void forEach(ArtDebugSession session, java.util.function.Consumer<Site> action) {
        for (int i = 0; i < count; i++) if (sites[i] != null && sites[i].session == session) action.accept(sites[i]);
    }

    public static int enter() { return calls.incrementAndGet(); }

    public static boolean at(int call, int site) {
        Site s = sites[site];
        if (s == null || s.session.stopped) throw stop();
        return s.condition != null || s.session.wants(call, s);
    }

    public static void hit(int call, int site, Object[] values) {
        Site s = sites[site];
        if (s != null) s.session.hit(call, s, values);
    }

    static Stopped stop() {
        Thread thread = Thread.currentThread();
        // A thread the program started has nobody to catch this, and on Android
        // an uncaught throwable takes the whole IDE with it.
        if (thread.getUncaughtExceptionHandler() == thread.getThreadGroup()
                || thread.getUncaughtExceptionHandler() == Thread.getDefaultUncaughtExceptionHandler()) {
            thread.setUncaughtExceptionHandler((t, e) -> { });
        }
        return new Stopped();
    }
}
