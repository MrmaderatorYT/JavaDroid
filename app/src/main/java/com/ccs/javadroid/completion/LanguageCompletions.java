package com.ccs.javadroid.completion;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.tools.compilers.NativeCompiler;
import com.ccs.javadroid.tools.compilers.NdkManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.rosemoe.sora.lang.completion.CompletionPublisher;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.ContentReference;

/**
 * Completion for the languages besides Java, on the same popup and with the
 * same ranking habits: C and C++, Kotlin, and Gradle build scripts.
 *
 * <p>Each language's engine is pure; this is where the app tells it what it
 * cannot find out alone — which headers the installed toolchains carry, which
 * libraries the project has, what kind of script is open.</p>
 */
public final class LanguageCompletions {

    static final String C = "c";
    static final String CPP = "cpp";
    static final String KOTLIN = "kotlin";
    static final String GRADLE = "gradle";

    private LanguageCompletions() {}

    // ── C and C++ ───────────────────────────────────────────────────────────

    public static void cpp(@NonNull Context appContext, @Nullable File file, @Nullable File projectRoot,
                           @NonNull ContentReference content, @NonNull CharPosition position,
                           @NonNull CompletionPublisher publisher) {
        CompletionServices.start(appContext);
        publisher.checkCancelled();
        String source = content.getReference().toString();
        int caret = Math.max(0, Math.min(position.index, source.length()));
        boolean cpp = isCpp(file);
        CppWorld world = new CppWorld(cpp, file, projectRoot, systemIncludes(appContext, cpp));
        JavaCompletionEngine.Result result = CppCompletionEngine.complete(source, caret, world);
        Publishing.publish(publisher, result, cpp ? CPP : C);
    }

    /**
     * C++ unless the file is a {@code .c}, or a header among C sources only:
     * the suggestions differ (no {@code std::}, no classes) and so does the
     * standard library.
     */
    static boolean isCpp(@Nullable File file) {
        if (file == null) return true;
        String name = file.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".c")) return false;
        if (!name.endsWith(".h")) return true;
        File[] siblings = file.getParentFile() == null ? null : file.getParentFile().listFiles();
        if (siblings == null) return true;
        boolean c = false;
        for (File sibling : siblings) {
            String other = sibling.getName().toLowerCase(Locale.ROOT);
            if (other.endsWith(".cpp") || other.endsWith(".cc") || other.endsWith(".cxx")
                    || other.endsWith(".hpp")) {
                return true;
            }
            if (other.endsWith(".c")) c = true;
        }
        return !c;
    }

    /** Where {@code #include <…>} is looked up: the NDK's sysroot when installed, the bundled C headers. */
    @NonNull
    static List<File> systemIncludes(@NonNull Context context, boolean cpp) {
        List<File> dirs = new ArrayList<>();
        try {
            if (NdkManager.isNdkInstalled(context)) {
                File include = new File(NdkManager.getLlvmPrebuiltDir(context), "sysroot/usr/include");
                if (cpp) addIfDir(dirs, new File(include, "c++/v1"));
                addIfDir(dirs, include);
                addIfDir(dirs, new File(include, "aarch64-linux-android"));
            }
        } catch (RuntimeException unavailable) {
            // No NDK, or one that is half installed: the built-in tables still answer.
        }
        String tcc = NativeCompiler.getIncludePath();
        addIfDir(dirs, tcc != null ? new File(tcc) : new File(context.getFilesDir(), "tcc_include"));
        return dirs;
    }

    private static void addIfDir(List<File> dirs, File dir) {
        if (dir.isDirectory()) dirs.add(dir);
    }

    // ── Kotlin ──────────────────────────────────────────────────────────────

    public static void kotlin(@NonNull Context appContext, @Nullable File file, @Nullable File projectRoot,
                              @NonNull ContentReference content, @NonNull CharPosition position,
                              @NonNull CompletionPublisher publisher) {
        CompletionServices.start(appContext);
        publisher.checkCancelled();
        String source = content.getReference().toString();
        int caret = Math.max(0, Math.min(position.index, source.length()));
        JavaCompletion.World world = JavaCompletion.World.of(appContext, projectRoot);
        publisher.checkCancelled();
        JavaCompletionEngine.Result result = KotlinCompletionEngine.complete(source, caret,
                file == null ? null : file.getName(), projectRoot,
                ProjectIndex.of(projectRoot), world.jars, world.platformIndexed, world.loader);
        Publishing.publish(publisher, result, KOTLIN);
    }

    // ── Gradle ──────────────────────────────────────────────────────────────

    public static void gradle(@NonNull Context appContext, @Nullable File file,
                              @NonNull ContentReference content, @NonNull CharPosition position,
                              @NonNull CompletionPublisher publisher) {
        CompletionServices.start(appContext);
        publisher.checkCancelled();
        String source = content.getReference().toString();
        int caret = Math.max(0, Math.min(position.index, source.length()));
        String name = file == null ? "build.gradle" : file.getName().toLowerCase(Locale.ROOT);
        boolean kotlinDsl = name.endsWith(".kts");
        boolean settings = name.startsWith("settings.gradle");
        JavaCompletionEngine.Result result = GradleCompletionEngine.complete(source, caret, kotlinDsl, settings);
        Publishing.publish(publisher, result, GRADLE);
    }
}
