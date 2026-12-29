package com.ccs.javadroid.profiler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.CountDownLatch;

public class ProfilerBridgeTest {

    private static final long MS = 1_000_000L;

    @Before
    public void start() {
        ProfilerBridge.start();
    }

    @After
    public void stop() {
        ProfilerBridge.stop();
        ProfilerBridge.reset();
    }

    @Test
    public void nestedCallsAreAllRecordedWithTotalTime() {
        enter("main");
        pause(5);
        enter("load");
        pause(10);
        exit("load");
        enter("load");
        pause(10);
        exit("load");
        exit("main");

        assertEquals(1, count("main"));
        assertEquals(2, count("load"));
        assertTrue(total("load") >= 20 * MS);
        assertTrue("main includes its callees", total("main") >= total("load") + 5 * MS);
        assertEquals("nested time is not counted twice", total("main"), ProfilerBridge.getTotalTime());
    }

    @Test
    public void recursionCountsEveryCallButItsTimeOnce() {
        enter("fact");
        enter("fact");
        enter("fact");
        pause(10);
        exit("fact");
        exit("fact");
        exit("fact");

        ProfilerBridge.MethodProfile fact = find("fact");
        assertEquals(3, fact.invocationCount.get());
        assertEquals("the outermost call", fact.maxTime.get(), fact.totalTime.get());
        assertEquals(fact.totalTime.get(), ProfilerBridge.getTotalTime());
        assertTrue(fact.minTime.get() >= 10 * MS);
        assertTrue(fact.getAvgTimeMs() >= 10);
        assertTrue(fact.getAvgTimeMs() <= fact.getMaxTimeMs());
    }

    @Test
    public void mutualRecursionCountsTimeOnce() {
        enter("even");
        enter("odd");
        enter("even");
        pause(5);
        exit("even");
        exit("odd");
        exit("even");

        assertEquals(2, count("even"));
        assertEquals(1, count("odd"));
        assertEquals(find("even").maxTime.get(), total("even"));
    }

    @Test
    public void overloadsAreSeparateMethods() {
        ProfilerBridge.methodEnter("App", "f", "(I)V");
        ProfilerBridge.methodEnter("App", "f", "(J)V");
        ProfilerBridge.methodExit("App", "f", "(J)V");
        ProfilerBridge.methodExit("App", "f", "(I)V");

        assertEquals(2, ProfilerBridge.getResults().size());
    }

    @Test
    public void threadsDoNotMixTheirCalls() throws Exception {
        int threads = 8;
        int rounds = 2_000;
        CountDownLatch go = new CountDownLatch(1);
        Thread[] workers = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            workers[t] = new Thread(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                enter("run");
                for (int i = 0; i < rounds; i++) {
                    enter("step");
                    enter("leaf");
                    exit("leaf");
                    exit("step");
                }
                exit("run");
            });
            workers[t].start();
        }
        go.countDown();
        for (Thread worker : workers) worker.join();

        assertEquals(threads, count("run"));
        assertEquals((long) threads * rounds, count("step"));
        assertEquals((long) threads * rounds, count("leaf"));
        assertTrue(total("run") >= total("step"));
        assertTrue(total("step") >= total("leaf"));
        assertEquals(total("run"), ProfilerBridge.getTotalTime());
    }

    @Test
    public void callsWithoutAnExitAreClosedByTheCallerThatReturned() {
        enter("main");
        enter("outer");
        enter("inner");
        exit("main");

        assertEquals(1, count("inner"));
        assertEquals(1, count("outer"));
        assertEquals(1, count("main"));
        assertTrue(total("outer") <= total("main"));
    }

    @Test
    public void stopRecordsCallsStillOpenOnOtherThreads() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            enter("run");
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException ignored) {
            }
            exit("run");
        });
        worker.start();
        entered.await();
        assertNull(find("run"));
        assertTrue("running calls count while live", ProfilerBridge.getTotalTime() > 0);

        ProfilerBridge.stop();
        long recorded = total("run");
        release.countDown();
        worker.join();

        assertEquals(1, count("run"));
        assertEquals("a late exit changes nothing", recorded, total("run"));
    }

    @Test
    public void aNewMeasurementIgnoresCallsFromTheOldOne() {
        enter("old");
        ProfilerBridge.start();
        exit("old");
        enter("fresh");
        exit("fresh");

        assertNull(find("old"));
        assertEquals(1, count("fresh"));
    }

    @Test
    public void nothingIsRecordedWhenStopped() {
        ProfilerBridge.stop();
        enter("main");
        exit("main");

        assertTrue(ProfilerBridge.getResults().isEmpty());
        assertEquals(0, ProfilerBridge.getTotalTime());
    }

    /** The real bytecode, loaded and so verified by the JVM. */
    @Test
    public void instrumentedCodeIsCountedThroughExceptions() throws Exception {
        Class<?> sample = instrumentedSample();
        sample.getMethod("caught").invoke(null);

        assertEquals(1, count("caught"));
        assertEquals(1, count("middle"));
        assertEquals(3, count("fail"));
        assertEquals(1, count("after"));
        assertTrue("work after the catch is not blamed on the thrower",
                total("middle") < total("after"));
        assertTrue(total("caught") >= total("middle") + total("after"));

        ProfilerBridge.start();
        try {
            sample.getMethod("middle").invoke(null);
        } catch (InvocationTargetException expected) {
            assertTrue(expected.getCause() instanceof IllegalStateException);
        }
        assertEquals("closed without waiting for stop", 1, count("middle"));
        assertEquals(3, count("fail"));
    }

    @Test
    public void theMethodsOwnHandlersStillRunFirst() throws Exception {
        Object result = instrumentedSample().getMethod("handlers").invoke(null);

        assertEquals("caught finally unlocked", result);
        assertEquals(1, count("handlers"));
        assertEquals(1, count("locked"));
    }

    @Test
    public void constructorsAreClosedOnExceptionToo() throws Exception {
        Class<?> sample = instrumentedSample();
        // The argument of super(...) creates an object of the superclass itself.
        sample.getConstructor(boolean.class).newInstance(false);
        assertEquals(1, count("<init>"));

        ProfilerBridge.start();
        try {
            sample.getConstructor(boolean.class).newInstance(true);
        } catch (InvocationTargetException expected) {
            assertTrue(expected.getCause() instanceof IllegalStateException);
        }
        assertEquals(1, count("<init>"));
    }

    public static class Base {
        public Base(Object inner) {
        }
    }

    public static class Sample extends Base {
        public Sample(boolean fail) {
            super(new Base(fail ? new Base(null) : null));
            if (fail) throw new IllegalStateException();
        }

        public static String handlers() {
            String log = "";
            try {
                locked(log);
            } catch (IllegalStateException e) {
                log += "caught ";
            } finally {
                log += "finally ";
            }
            return log + (Thread.holdsLock(Sample.class) ? "locked" : "unlocked");
        }

        static void locked(String log) {
            synchronized (Sample.class) {
                if (log.isEmpty()) throw new IllegalStateException();
            }
        }

        public static void caught() {
            try {
                middle();
            } catch (IllegalStateException e) {
                after();
            }
        }

        public static void middle() {
            fail(2);
        }

        static void fail(int depth) {
            if (depth == 0) throw new IllegalStateException();
            fail(depth - 1);
        }

        static void after() {
            pause(50);
        }
    }

    private static Class<?> instrumentedSample() throws Exception {
        String name = Sample.class.getName();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = Sample.class.getResourceAsStream("ProfilerBridgeTest$Sample.class")) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) bytes.write(buffer, 0, n);
        }
        byte[] instrumented = ProfilerInstrumenter.instrument(bytes.toByteArray());
        return new ClassLoader(ProfilerBridgeTest.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(name, instrumented, 0, instrumented.length);
            }
        }.define();
    }

    private static void enter(String method) {
        ProfilerBridge.methodEnter("App", method, "()V");
    }

    private static void exit(String method) {
        ProfilerBridge.methodExit("App", method, "()V");
    }

    private static ProfilerBridge.MethodProfile find(String method) {
        for (ProfilerBridge.MethodProfile mp : ProfilerBridge.getResults()) {
            if (mp.methodName.equals(method)) return mp;
        }
        return null;
    }

    private static long count(String method) {
        return find(method).invocationCount.get();
    }

    private static long total(String method) {
        return find(method).totalTime.get();
    }

    /** Busy, so that the pause is never shorter than asked. */
    public static void pause(long millis) {
        long end = System.nanoTime() + millis * MS;
        while (System.nanoTime() < end) {
            Thread.yield();
        }
    }
}
