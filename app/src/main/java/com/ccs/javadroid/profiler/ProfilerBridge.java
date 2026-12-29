package com.ccs.javadroid.profiler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Static bridge called by instrumented bytecode at method entry/exit.
 * Collects timing data for CPU profiling.
 *
 * <p>Every time reported here is <b>total</b> (inclusive) wall-clock time: a
 * call lasts from entry to exit, with the methods it called and any waiting
 * included. So a caller such as {@code main} weighs at least as much as
 * everything it calls, and times of different methods must not be added up.</p>
 *
 * <p>{@link ProfilerInstrumenter} emits an exit for a {@code return} and for an
 * exception alike. The one gap is a constructor whose {@code super(...)} call,
 * or an argument of it, throws: its entry stays behind and is closed when a
 * caller exits, or at {@link #stop()}, so its time is an upper bound.</p>
 */
public final class ProfilerBridge {

    private static volatile Session session = new Session(false);
    private static final ThreadLocal<CallStack> callStack = new ThreadLocal<>();

    private ProfilerBridge() {}

    public static synchronized void start() {
        Session previous = session;
        session = new Session(true);
        previous.close();
    }

    /** Ends the measurement; calls still open are recorded as ending now. */
    public static synchronized void stop() {
        session.close();
    }

    public static boolean isActive() {
        return session.active;
    }

    public static synchronized void reset() {
        Session previous = session;
        session = new Session(previous.active);
        previous.close();
    }

    /**
     * Called at method entry. Records the start time.
     */
    public static void methodEnter(String className, String methodName, String methodDesc) {
        Session current = session;
        if (!current.active) return;
        CallStack stack = callStack.get();
        if (stack == null || stack.session != current) {
            stack = new CallStack(current);
            callStack.set(stack);
        }
        stack.enter(className, methodName, methodDesc);
    }

    /**
     * Called at method exit (RETURN instructions). Records elapsed time.
     */
    public static void methodExit(String className, String methodName, String methodDesc) {
        long now = System.nanoTime();
        CallStack stack = callStack.get();
        if (stack == null) return;
        if (stack.session != session || stack.exit(className, methodName, methodDesc, now)) {
            callStack.remove();
        }
    }

    /**
     * Called when an exception leaves the method. Ends the call exactly like
     * {@link #methodExit}.
     */
    public static void methodExitException(String className, String methodName, String methodDesc) {
        methodExit(className, methodName, methodDesc);
    }

    /** Methods with at least one finished call. */
    public static List<MethodProfile> getResults() {
        return new ArrayList<>(session.profiles.values());
    }

    /**
     * Time covered by the measurement: the outermost calls of all threads added
     * together, including those still running. Nested calls are already inside
     * them, so a method's share of this never exceeds 100%.
     */
    public static long getTotalTime() {
        Session current = session;
        long total = current.outermostTime.get();
        long now = System.nanoTime();
        for (CallStack stack : current.openStacks) {
            total += stack.runningTime(now);
        }
        return total;
    }

    /** One measurement, from start to stop. */
    private static final class Session {
        volatile boolean active;
        final ConcurrentHashMap<String, MethodProfile> profiles = new ConcurrentHashMap<>();
        final AtomicLong outermostTime = new AtomicLong(0);
        /** Stacks of the threads that are inside at least one call. */
        final Set<CallStack> openStacks =
                Collections.newSetFromMap(new ConcurrentHashMap<CallStack, Boolean>());

        Session(boolean active) {
            this.active = active;
        }

        void close() {
            // First the flag, then the stacks: an entry that races with this
            // either is seen by the loop or sees the flag.
            active = false;
            long now = System.nanoTime();
            for (CallStack stack : openStacks) {
                stack.closeAll(now);
            }
        }
    }

    private static final class Frame {
        final String className;
        final String methodName;
        final String methodDesc;
        long start;

        Frame(String className, String methodName, String methodDesc) {
            this.className = className;
            this.methodName = methodName;
            this.methodDesc = methodDesc;
        }

        boolean isMethod(String cls, String name, String desc) {
            return methodName.equals(name) && methodDesc.equals(desc) && className.equals(cls);
        }
    }

    /**
     * Open calls of one thread. Only that thread enters and exits; the lock is
     * for {@link #stop()} and {@link #getTotalTime()} on other threads.
     */
    private static final class CallStack {
        final Session session;
        private final ArrayList<Frame> frames = new ArrayList<>();

        CallStack(Session session) {
            this.session = session;
        }

        synchronized void enter(String className, String methodName, String methodDesc) {
            if (frames.isEmpty()) session.openStacks.add(this);
            if (!session.active) {
                if (frames.isEmpty()) session.openStacks.remove(this);
                return;
            }
            Frame frame = new Frame(className, methodName, methodDesc);
            frames.add(frame);
            frame.start = System.nanoTime();
        }

        /** Returns true when no open calls are left. */
        synchronized boolean exit(String className, String methodName, String methodDesc, long now) {
            // While stopping, closeAll() records whatever is still open.
            if (!session.active) return frames.isEmpty();
            int index = frames.size() - 1;
            while (index >= 0 && !frames.get(index).isMethod(className, methodName, methodDesc)) {
                index--;
            }
            // Not found: the call began before the measurement did.
            if (index >= 0) closeDownTo(index, now);
            return frames.isEmpty();
        }

        synchronized void closeAll(long now) {
            closeDownTo(0, now);
        }

        synchronized long runningTime(long now) {
            return frames.isEmpty() ? 0 : Math.max(0, now - frames.get(0).start);
        }

        /** Ends the call at {@code index} and any above it that never got an exit. */
        private void closeDownTo(int index, long now) {
            for (int i = frames.size() - 1; i >= index; i--) {
                Frame frame = frames.remove(i);
                long elapsed = Math.max(0, now - frame.start);
                record(frame, elapsed);
                if (i == 0) {
                    session.outermostTime.addAndGet(elapsed);
                    session.openStacks.remove(this);
                }
            }
        }

        private void record(Frame frame, long elapsed) {
            String key = frame.className + "." + frame.methodName + frame.methodDesc;
            MethodProfile mp = session.profiles.get(key);
            if (mp == null) {
                MethodProfile created =
                        new MethodProfile(frame.className, frame.methodName, frame.methodDesc);
                mp = session.profiles.putIfAbsent(key, created);
                if (mp == null) mp = created;
            }
            mp.add(elapsed, !isOpen(frame));
        }

        private boolean isOpen(Frame method) {
            for (int i = frames.size() - 1; i >= 0; i--) {
                if (frames.get(i).isMethod(method.className, method.methodName, method.methodDesc)) {
                    return true;
                }
            }
            return false;
        }
    }

    public static void setSamplingInterval(long nanos) {
        // Reserved for future sampling profiler support
    }

    public static class MethodProfile {
        public final String className;
        public final String methodName;
        public final String methodDesc;
        /**
         * Time during which the method was running, callees included. A recursive
         * call adds nothing: its time is already inside the outer call.
         */
        public final AtomicLong totalTime = new AtomicLong(0);
        /** Durations of all calls added together, recursive ones too; for the average. */
        private final AtomicLong callTime = new AtomicLong(0);
        public final AtomicLong invocationCount = new AtomicLong(0);
        public final AtomicLong maxTime = new AtomicLong(0);
        public final AtomicLong minTime = new AtomicLong(Long.MAX_VALUE);

        public MethodProfile(String className, String methodName, String methodDesc) {
            this.className = className;
            this.methodName = methodName;
            this.methodDesc = methodDesc;
        }

        void add(long elapsed, boolean outermost) {
            if (outermost) totalTime.addAndGet(elapsed);
            callTime.addAndGet(elapsed);
            invocationCount.incrementAndGet();
            long seen;
            do {
                seen = maxTime.get();
            } while (elapsed > seen && !maxTime.compareAndSet(seen, elapsed));
            do {
                seen = minTime.get();
            } while (elapsed < seen && !minTime.compareAndSet(seen, elapsed));
        }

        public String shortSignature() {
            String simpleName = className;
            int lastDot = className.lastIndexOf('.');
            if (lastDot >= 0) simpleName = className.substring(lastDot + 1);
            return simpleName + "." + methodName;
        }

        public String fullSignature() {
            return className + "." + methodName + methodDesc;
        }

        public double getTotalTimeMs() {
            return totalTime.get() / 1_000_000.0;
        }

        /** Average duration of one call; with recursion this is not total / count. */
        public double getAvgTimeMs() {
            long count = invocationCount.get();
            return count > 0 ? (callTime.get() / 1_000_000.0) / count : 0;
        }

        public double getMaxTimeMs() {
            return maxTime.get() / 1_000_000.0;
        }
    }
}
