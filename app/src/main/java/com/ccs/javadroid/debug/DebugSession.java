package com.ccs.javadroid.debug;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * One program being debugged, on whichever runtime it runs.
 *
 * <p>The first half is for the code that starts programs: a run is debugged by
 * handing it one of these, and nothing else about the run changes. The second
 * half is for the person debugging. Everything in it may talk to the program and
 * so may block; none of it belongs on the main thread.</p>
 */
public abstract class DebugSession {

    public interface Host {
        /** The program stopped; the top frame comes first. */
        void paused(String thread, List<DebugFrame> frames, String reason);
        void resumed();
        /** Something the user should read: a condition that failed, a class that was skipped. */
        void message(String text);
        void ended();
        /** Classes will say they come from {@code key}, which stands for this file. */
        void compiledAs(File original, String key);
    }

    protected Host host;
    protected volatile boolean pauseAtStart;
    protected volatile boolean pauseOnExceptions = true;
    protected volatile Map<String, Map<Integer, String>> breakpoints = Collections.emptyMap();

    public final void attach(Host host) { this.host = host; }

    /** Stop on the first line of {@code main} as if it had a breakpoint. */
    public final void setPauseAtStart(boolean pause) { pauseAtStart = pause; }

    /** Those the program does not catch; on Android itself this does nothing. */
    public final void setPauseOnExceptions(boolean pause) { pauseOnExceptions = pause; }

    public void setBreakpoints(Map<String, Map<Integer, String>> byKey) { breakpoints = byKey; }

    // ── Starting a program ──────────────────────────────────────────────────

    /**
     * Lets the session change compiled classes before they are converted for ART.
     *
     * @return the class files to use instead, or {@code classes} themselves
     */
    public List<File> prepareClasses(List<File> classes, List<File> libraries, File work)
            throws java.io.IOException {
        return classes;
    }

    /** Options for the Java virtual machine that will run the program. */
    public List<String> vmArguments() throws java.io.IOException { return Collections.emptyList(); }

    public final void compiledAs(File original, String key) { host.compiledAs(original, key); }

    public void programStarting() {}

    public void programEnded() {}

    // ── Controlling it ──────────────────────────────────────────────────────

    public abstract boolean isPaused();
    public abstract void resume();
    public abstract void stepOver();
    public abstract void stepInto();
    public abstract void stepOut();
    public abstract void stop();

    public abstract List<DebugVariable> variables(int frame);
    public abstract List<DebugVariable> children(DebugVariable parent);
    /** The value of an expression, or a {@link DebugVariable.Kind#NOTE} saying why not. */
    public abstract DebugVariable evaluate(int frame, String expression);
}
