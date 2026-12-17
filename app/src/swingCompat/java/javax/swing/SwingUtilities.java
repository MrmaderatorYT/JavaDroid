package javax.swing;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicReference;

/** A single serial event queue for the compatibility toolkit. */
public class SwingUtilities {
    private static final BlockingQueue<Runnable> QUEUE = new LinkedBlockingQueue<>();
    private static final Thread EDT;
    private static volatile long compatSession;
    /** Set once by the ART runner before invoking user code. Zero selects the guest bridge. */
    public static void configureCompatSession(long session) { compatSession=session; }
    static long compatSession() { return compatSession; }
    static {
        EDT = new Thread(() -> {
            for (;;) {
                try { QUEUE.take().run(); }
                catch (InterruptedException ignored) { /* the EDT remains available */ }
                catch (Throwable error) { error.printStackTrace(); }
            }
        }, "Swing-EDT");
        EDT.setDaemon(true);
        EDT.start();
    }
    public static void invokeLater(Runnable task) {
        if (task == null) throw new NullPointerException("task");
        QUEUE.add(task);
    }
    public static void invokeAndWait(Runnable task) throws InterruptedException, InvocationTargetException {
        if (task == null) throw new NullPointerException("task");
        if (isEventDispatchThread()) throw new Error("Cannot invokeAndWait from the event dispatch thread");
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        invokeLater(() -> {
            try { task.run(); } catch (Throwable error) { failure.set(error); } finally { done.countDown(); }
        });
        done.await();
        if (failure.get() != null) throw new InvocationTargetException(failure.get());
    }
    public static boolean isEventDispatchThread() { return Thread.currentThread() == EDT; }
}
