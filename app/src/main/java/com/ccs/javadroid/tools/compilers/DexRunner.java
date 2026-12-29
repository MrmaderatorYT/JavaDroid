package com.ccs.javadroid.tools.compilers;

import android.content.Context;
import android.util.Log;

import com.ccs.javadroid.util.AppPreferences;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import dalvik.system.DexClassLoader;

/**
 * Handles running compiled DEX classes in-process with stream interception and argument passing.
 */
public final class DexRunner {

    /**
     * Held for as long as a program owns {@code System.out}/{@code in}.
     *
     * <p>A lock rather than a monitor because a program that ignores
     * {@link Thread#interrupt()} — a bare {@code while (true) {}} — survives Stop
     * and keeps holding it. {@code synchronized} would then park the user's next
     * Run here forever with nothing on screen; a bounded {@link #tryLock} can at
     * least say what happened.</p>
     */
    private static final ReentrantLock SYSTEM_STREAM_LOCK = new ReentrantLock();

    /** How long a new run waits for a previous, unstoppable one to let go. */
    private static final long STREAM_LOCK_TIMEOUT_SECONDS = 3;

    private static volatile Thread activeRunThread = null;

    private DexRunner() {}

    /**
     * Unblocks a program parked on {@code System.in} so it can notice the stop.
     *
     * <p>The interrupt itself comes from {@link RunCancellation}, which owns
     * every thread in the run rather than just this one.</p>
     */
    public static void stop() {
        Thread t = activeRunThread;
        if (t != null) {
            try {
                t.interrupt();
            } catch (Throwable ignored) {}
        }
        // A worker may already have cleared activeRunThread after being interrupted.
        // The bridge closes ART windows only and is a no-op for Java SE guests.
        com.ccs.javadroid.swing.SwingBridge.forceCloseCompat();
        ConsoleInputHolder.end();
    }

    private static boolean cancelled() {
        return RunCancellation.isStopRequested();
    }

    private static String stoppedMessage(Context context) {
        try {
            return context.getString(com.ccs.javadroid.R.string.run_stopped_by_user);
        } catch (Throwable ignored) {
            return "Execution stopped by user";
        }
    }

    /** Unwinds a stopped program from inside its own println. */
    private static final class ProgramStopped extends Error {
        ProgramStopped() {
            super("Run stopped", null, false, false);
        }
    }

    /**
     * Whether a program is still on the console, possibly one that was stopped
     * but ignores the interrupt. Until it ends, nothing else can run on ART.
     */
    public static boolean isBusy() {
        return SYSTEM_STREAM_LOCK.isLocked();
    }

    public static void runDexMain(Context context, File jniLibsDir, File dexDir, String className,
                                  ProjectCompiler.Callback callback) {
        runDexMain(context, jniLibsDir, dexDir, className, callback, null, false);
    }

    /** A lesson example: the arguments set for the user's projects are not for it. */
    static void runSnippetMain(Context context, File dexDir, String className,
                               ProjectCompiler.Callback callback) {
        runDexMain(context, null, dexDir, className, callback, null, false, RunConfig.none());
    }

    /**
     * Runs {@code main} on the side, as the shell does with every line typed.
     *
     * <p>It is not a run of its own: it takes nothing over from one in progress,
     * and Stop has nothing to do with it.</p>
     */
    public static void runAside(Context context, File dexDir, String className, ProjectCompiler.Callback callback) {
        try {
            DexClassLoader loader = DexLoader.load(context, dexDir, null);
            if (loader == null) throw new IllegalStateException("nothing to run in " + dexDir);
            Method main = loader.loadClass(className).getMethod("main", String[].class);
            if (!SYSTEM_STREAM_LOCK.tryLock(STREAM_LOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                ProjectCompiler.postResult(callback,
                        context.getString(com.ccs.javadroid.R.string.run_previous_still_running));
                return;
            }
            ByteArrayOutputStream printed = new ByteArrayOutputStream();
            PrintStream out = new PrintStream(printed, true, "UTF-8");
            PrintStream oldOut = System.out;
            PrintStream oldErr = System.err;
            String failure = "";
            try {
                System.setOut(out);
                System.setErr(out);
                main.invoke(null, (Object) new String[0]);
            } catch (java.lang.reflect.InvocationTargetException e) {
                e.getCause().printStackTrace(out);
                failure = "Execution Exception:\n";
            } finally {
                System.setOut(oldOut);
                System.setErr(oldErr);
                SYSTEM_STREAM_LOCK.unlock();
            }
            ProjectCompiler.postResult(callback, failure + printed.toString("UTF-8"));
        } catch (Throwable e) {
            ProjectCompiler.postResult(callback, "System Error: " + e);
        }
    }

    public static void runDexMain(Context context, File jniLibsDir, File dexDir, String className,
                                  ProjectCompiler.Callback callback, File projectRoot, boolean usesSwing) {
        runDexMain(context, jniLibsDir, dexDir, className, callback, projectRoot, usesSwing,
                RunConfig.from(context));
    }

    private static void runDexMain(Context context, File jniLibsDir, File dexDir, String className,
                                   ProjectCompiler.Callback callback, File projectRoot,
                                   boolean usesSwing, RunConfig runConfig) {
        // Not reset here: Stop pressed while the project was still compiling has
        // to survive into this phase, or the program the user cancelled launches
        // anyway the moment the build finishes.
        if (cancelled()) {
            ProjectCompiler.postResult(callback, stoppedMessage(context));
            return;
        }
        final long runGeneration = RunCancellation.current();
        activeRunThread = Thread.currentThread();
        try {
            File nativeLibDir = jniLibsDir != null ? jniLibsDir : new File(context.getCacheDir(), "jni_libs");
            if (!nativeLibDir.exists()) nativeLibDir.mkdirs();
            DexClassLoader cl = DexLoader.load(context, dexDir, nativeLibDir);
            if (cl == null) {
                ProjectCompiler.postResult(callback, "Error: classes.dex not found in " + dexDir.getAbsolutePath());
                return;
            }
            Class<?> cls = cl.loadClass(className);
            Method main;
            boolean takesArgs = true;
            try {
                main = cls.getMethod("main", String[].class);
            } catch (NoSuchMethodException e) {
                try {
                    main = cls.getMethod("main");
                    takesArgs = false;
                } catch (NoSuchMethodException e2) {
                    throw new NoSuchMethodException("No main(String[]) or main() method found in " + className);
                }
            }
            final boolean verbose = new AppPreferences(context).isVerboseLoggingEnabled();
            ByteArrayOutputStream execOut = new ByteArrayOutputStream();
            OutputStream interceptor = new Utf8ConsoleOutputStream(execOut, chunk -> {
                // A loop that ignores the interrupt still prints, and printing is
                // where it can be ended: otherwise it would run on unseen, filling
                // execOut until the whole app is out of memory.
                if (!RunCancellation.isCurrent(runGeneration)
                        && Thread.currentThread().getContextClassLoader() == cl) {
                    throw new ProgramStopped();
                }
                ProjectCompiler.postOutput(callback, chunk);
                if (verbose) Log.d("JavaDroidProgram", chunk);
            });
            PrintStream ps = new PrintStream(interceptor, true, "UTF-8");
            if (!SYSTEM_STREAM_LOCK.tryLock(STREAM_LOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                // A previous program is still on the console and did not answer
                // Stop. Saying so beats hanging here with an empty panel.
                ProjectCompiler.postResult(callback,
                        context.getString(com.ccs.javadroid.R.string.run_previous_still_running));
                return;
            }
            try {
                PrintStream oldOut = System.out;
                PrintStream oldErr = System.err;
                java.io.InputStream oldIn = System.in;
                // Without this the program reads the app's own stdin, which is
                // empty — Scanner.nextLine() threw NoSuchElementException before
                // the user had any chance to type.
                ConsoleInput consoleIn = ConsoleInputHolder.begin();
                consoleIn.setBeforeBlock(ps::flush);
                System.setOut(ps);
                System.setErr(ps);
                System.setIn(consoleIn);
                Runnable restoreEnv = runConfig.applyEnv();
                String previousProjectDir = System.getProperty("javadroid.projectDir");
                if (projectRoot != null) System.setProperty("javadroid.projectDir", projectRoot.getAbsolutePath());
                else System.clearProperty("javadroid.projectDir");
                Thread currentThread = Thread.currentThread();
                ClassLoader previousLoader = currentThread.getContextClassLoader();
                currentThread.setContextClassLoader(cl);
                try {
                    if (!RunCancellation.isCurrent(runGeneration) || cancelled()) throw new InterruptedException("Run stopped");
                    if (usesSwing) {
                        com.ccs.javadroid.swing.SwingBridge.reset();
                        com.ccs.javadroid.swing.SwingBridge.setAppContext(context);
                        com.ccs.javadroid.swing.SwingBridge.beginCompatSession(runGeneration);
                        Class<?> utilities = cl.loadClass("javax.swing.SwingUtilities");
                        utilities.getMethod("configureCompatSession", long.class).invoke(null, runGeneration);
                        if (!RunCancellation.isCurrent(runGeneration) || cancelled()) throw new InterruptedException("Run stopped");
                    }
                    if (runConfig.debugger != null) runConfig.debugger.programStarting();
                    if (takesArgs) {
                        main.invoke(null, new Object[]{runConfig.args});
                    } else {
                        main.invoke(null);
                    }
                    if (usesSwing && !cancelled() && RunCancellation.isCurrent(runGeneration)) {
                        // User code commonly queues window creation with invokeLater.
                        // Drain the queue before deciding whether there is a window to wait for.
                        Class<?> utilities = cl.loadClass("javax.swing.SwingUtilities");
                        utilities.getMethod("invokeAndWait", Runnable.class).invoke(null, (Runnable) () -> {});
                        com.ccs.javadroid.swing.SwingBridge.awaitCompatClosed();
                    }
                    ps.flush();
                    if (cancelled()) {
                        ProjectCompiler.postResult(callback, stoppedMessage(context));
                    } else {
                        ProjectCompiler.postResult(callback, execOut.toString("UTF-8"));
                    }
                } catch (Throwable e) {
                    if (usesSwing && !cancelled() && RunCancellation.isCurrent(runGeneration))
                        com.ccs.javadroid.swing.SwingBridge.forceCloseCompat();
                    if (cancelled() || (e instanceof InterruptedException)
                            || (e.getCause() instanceof InterruptedException)
                            || (e.getCause() instanceof ProgramStopped)) {
                        ProjectCompiler.postResult(callback, stoppedMessage(context));
                    } else {
                        e.printStackTrace(ps);
                        ps.flush();
                        ProjectCompiler.postResult(callback, "Execution Exception:\n" + execOut.toString("UTF-8"));
                    }
                } finally {
                    if (runConfig.debugger != null) runConfig.debugger.programEnded();
                    if (usesSwing) com.ccs.javadroid.swing.SwingBridge.endCompatSession(runGeneration);
                    currentThread.setContextClassLoader(previousLoader);
                    if (previousProjectDir == null) System.clearProperty("javadroid.projectDir");
                    else System.setProperty("javadroid.projectDir", previousProjectDir);
                    restoreEnv.run();
                    System.setOut(oldOut);
                    System.setErr(oldErr);
                    System.setIn(oldIn);
                    ConsoleInputHolder.end();
                    ps.close();
                }
            } finally {
                SYSTEM_STREAM_LOCK.unlock();
            }
        } catch (Throwable e) {
            if (cancelled()) {
                ProjectCompiler.postResult(callback, stoppedMessage(context));
            } else {
                ProjectCompiler.postResult(callback, "System Error: " + e.getMessage() + "\n" + Log.getStackTraceString(e));
            }
        } finally {
            if (activeRunThread == Thread.currentThread()) {
                activeRunThread = null;
            }
        }
    }

    public static String findMainClass(List<Path> classes) {
        for (Path c : classes) {
            try {
                ClassReader cr = new ClassReader(Files.readAllBytes(c));
                final String[] foundMain = new String[1];
                cr.accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override
                    public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                        if ("main".equals(name)
                                && ("([Ljava/lang/String;)V".equals(descriptor) || "()V".equals(descriptor))
                                && (access & Opcodes.ACC_STATIC) != 0
                                && (access & Opcodes.ACC_PUBLIC) != 0) {
                            foundMain[0] = cr.getClassName().replace('/', '.');
                        }
                        return null;
                    }
                }, ClassReader.SKIP_CODE);
                if (foundMain[0] != null) return foundMain[0];
            } catch (Exception ignored) {}
        }
        return null;
    }
}
