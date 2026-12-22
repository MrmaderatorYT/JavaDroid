package com.ccs.javadroid.completion;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.javase.JavaSeAnalysisSymbols;
import com.ccs.javadroid.maven.MavenPaths;
import com.ccs.javadroid.project.ProjectRuntime;
import com.ccs.javadroid.tools.compilers.ProjectCompiler;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.rosemoe.sora.lang.completion.CompletionPublisher;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.ContentReference;

/**
 * Java completion as the editor asks for it: gathers what the project can see,
 * runs {@link JavaCompletionEngine}, and hands the result to the popup.
 *
 * <p>The engine itself knows nothing of Android. What it needs from the device
 * is the class libraries: the platform's own (the Java SE symbols for a Java
 * SE project, {@code android.jar} otherwise) and the project's Maven
 * dependencies. Listing a library's classes takes a moment the first time, so
 * that is done on a background thread and never while a keystroke waits; until
 * a library is ready, suggestions simply come without it.</p>
 */
public final class JavaCompletion {

    private static final String ANDROID = "#android";
    private static final String JAVA_SE = "#java-se";
    /** How long a platform library that failed to install is left alone before another try. */
    private static final long RETRY_MS = 30_000L;
    private static final int MAX_LIBRARIES = 64;

    private static final ExecutorService INDEXER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "completion-index");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });

    /** Indexes that are built, by jar path and stamp. */
    private static final Map<String, JarIndex> READY = new ConcurrentHashMap<>();
    /** Jars being indexed right now, and jars that could not be read. */
    private static final Set<String> BUSY = ConcurrentHashMap.newKeySet();
    private static final Set<String> UNREADABLE = ConcurrentHashMap.newKeySet();
    /** Where each platform library was installed, once it has been. */
    private static final Map<String, File> PLATFORM_JAR = new ConcurrentHashMap<>();
    private static final Map<String, Long> PLATFORM_FAILED_AT = new ConcurrentHashMap<>();

    private JavaCompletion() {}

    /**
     * Publishes the suggestions for the caret at {@code position}.
     *
     * @throws io.github.rosemoe.sora.lang.completion.CompletionCancelledException
     *         when a newer request has replaced this one
     */
    public static void complete(@NonNull Context appContext, @Nullable File projectRoot,
                                @NonNull ContentReference content, @NonNull CharPosition position,
                                @NonNull CompletionPublisher publisher) {
        publisher.checkCancelled();
        String source = content.getReference().toString();
        int caret = Math.max(0, Math.min(position.index, source.length()));

        World world = World.of(appContext, projectRoot);
        publisher.checkCancelled();
        JavaCompletionEngine.Result result = JavaCompletionEngine.complete(
                source, caret, ProjectIndex.of(projectRoot), world.jars, world.platformIndexed,
                world.loader);
        publisher.checkCancelled();

        Publishing.publish(publisher, result, JavaCompletionEngine.LANGUAGE);
    }

    /**
     * What the call around {@code caret} expects, seen with the same classes
     * completion sees. Call off the main thread.
     */
    @Nullable
    public static ParameterInfo parameterInfo(@NonNull Context appContext, @Nullable File projectRoot,
                                              @NonNull CharSequence source, int caret) {
        World world = World.of(appContext, projectRoot);
        return ParameterInfo.at(source, caret, ProjectIndex.of(projectRoot), world.jars,
                world.platformIndexed, world.loader);
    }

    /**
     * What can be done about the code at the caret or the selection, seen with
     * the same classes completion sees. Call off the main thread.
     */
    @NonNull
    public static List<Intentions.Intention> intentions(@NonNull Context appContext,
                                                         @Nullable File projectRoot,
                                                         @NonNull CharSequence source,
                                                         int selStart, int selEnd) {
        World world = World.of(appContext, projectRoot);
        return Intentions.at(source, selStart, selEnd, ProjectIndex.of(projectRoot), world.jars,
                world.platformIndexed, world.loader);
    }

    /** The classes a project's code can name, as far as they are indexed by now. */
    static final class World {
        final List<JarIndex> jars = new ArrayList<>();
        boolean platformIndexed;
        @Nullable ClassLoader loader;

        @NonNull
        static World of(@NonNull Context appContext, @Nullable File projectRoot) {
            World world = new World();
            boolean javaSe = projectRoot != null && ProjectRuntime.isJavaSe(projectRoot);
            JarIndex platform = platform(appContext, javaSe);
            if (platform != null) world.jars.add(platform);
            for (File library : libraries(projectRoot)) {
                JarIndex index = indexed(library, false);
                if (index != null) world.jars.add(index);
            }
            world.platformIndexed = platform != null;
            // A Java SE project is compiled against the SE library, not against
            // whatever this device's runtime happens to have under the same names.
            world.loader = javaSe && platform != null ? null : appContext.getClassLoader();
            return world;
        }
    }

    /**
     * Starts reading the libraries a project will need, so the first
     * suggestions after opening a file already know them.
     */
    public static void warmUp(@NonNull Context appContext, @Nullable File projectRoot) {
        Context context = appContext.getApplicationContext();
        CompletionServices.start(context);
        // Called while an editor is being set up on the main thread; even
        // finding out what there is to read touches the disk, so none of it
        // happens here.
        INDEXER.execute(() -> {
            try {
                boolean javaSe = projectRoot != null && ProjectRuntime.isJavaSe(projectRoot);
                platform(context, javaSe);
                for (File library : libraries(projectRoot)) indexed(library, false);
                ProjectIndex.of(projectRoot);
            } catch (Throwable ignored) {
                // Warming up is a head start, not a requirement.
            }
        });
    }

    /** The platform's index if it is ready; otherwise sees to it that it will be. */
    @Nullable
    private static JarIndex platform(Context appContext, boolean javaSe) {
        String which = javaSe ? JAVA_SE : ANDROID;
        File installed = PLATFORM_JAR.get(which);
        if (installed != null && installed.isFile()) return indexed(installed, javaSe);

        Long failedAt = PLATFORM_FAILED_AT.get(which);
        if (failedAt != null && now() - failedAt < RETRY_MS) return null;
        if (!BUSY.add(which)) return null;
        Context context = appContext.getApplicationContext();
        INDEXER.execute(() -> {
            try {
                File jar = javaSe
                        ? JavaSeAnalysisSymbols.ensure(context)
                        // The live analyser's copy: it is the one already unpacked while editing.
                        : ProjectCompiler.ensureAndroidJarPublic(context,
                                new File(context.getCacheDir(), "live_compile_cache"));
                PLATFORM_JAR.put(which, jar);
                PLATFORM_FAILED_AT.remove(which);
                build(jar, javaSe, key(jar));
            } catch (Throwable failed) {
                // Suggestions go on without the platform list; reflection covers the basics.
                PLATFORM_FAILED_AT.put(which, now());
            } finally {
                BUSY.remove(which);
            }
        });
        return null;
    }

    /** The jar's index if it is ready; otherwise queues it and returns null. */
    @Nullable
    private static JarIndex indexed(File jar, boolean platformOnly) {
        String key = key(jar);
        JarIndex ready = READY.get(key);
        if (ready != null) return ready;
        if (UNREADABLE.contains(key) || !BUSY.add(key)) return null;
        INDEXER.execute(() -> {
            try {
                build(jar, platformOnly, key);
            } finally {
                BUSY.remove(key);
            }
        });
        return null;
    }

    private static void build(File jar, boolean platformOnly, String key) {
        if (READY.containsKey(key)) return;
        JarIndex built = null;
        try {
            built = JarIndex.of(jar, platformOnly);
            // Reading a Kotlin library's declarations takes a moment too; better here than on a key press.
            if (built != null) built.kotlin();
        } catch (Throwable unreadable) {
            // Falls through: recorded below so the same file is not tried on every key press.
        }
        if (built == null) {
            if (UNREADABLE.size() > 256) UNREADABLE.clear();
            UNREADABLE.add(key);
            return;
        }
        if (READY.size() > 128) READY.clear();
        READY.put(key, built);
    }

    /** Changes when the file does, so a re-downloaded jar is read again. */
    private static String key(File jar) {
        return jar.getAbsolutePath() + '|' + jar.lastModified() + '|' + jar.length();
    }

    /** The project's downloaded Maven dependencies. */
    @NonNull
    private static List<File> libraries(@Nullable File projectRoot) {
        List<File> out = new ArrayList<>();
        if (projectRoot == null) return out;
        File[] jars = MavenPaths.localRepoDir(projectRoot).listFiles(
                (dir, name) -> name.endsWith(".jar"));
        if (jars == null) return out;
        Arrays.sort(jars);
        for (File jar : jars) {
            if (out.size() >= MAX_LIBRARIES) break;
            if (jar.isFile()) out.add(jar);
        }
        return out;
    }

    private static long now() {
        return System.nanoTime() / 1_000_000L;
    }
}
