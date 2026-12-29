package com.ccs.javadroid.completion;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.gradle.GradleVersionCatalog;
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
    static final String XML = "xml";
    static final String GROOVY = "groovy";
    static final String SCALA = "scala";
    static final String CLOJURE = "clojure";

    private LanguageCompletions() {}

    // ── C and C++ ───────────────────────────────────────────────────────────

    public static void cpp(@NonNull Context appContext, @Nullable File file, @Nullable File projectRoot,
                           @NonNull ContentReference content, @NonNull CharPosition position,
                           @NonNull CompletionPublisher publisher) {
        CompletionServices.start(appContext);
        publisher.checkCancelled();
        String source = content.getReference().toString();
        int caret = Math.max(0, Math.min(position.index, source.length()));
        CppWorld world = cppWorld(appContext, file, projectRoot);
        JavaCompletionEngine.Result result = CppCompletionEngine.complete(source, caret, world);
        Publishing.publish(publisher, result, world.cpp ? CPP : C);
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

    @NonNull
    private static CppWorld cppWorld(Context appContext, @Nullable File file, @Nullable File projectRoot) {
        boolean cpp = isCpp(file);
        return new CppWorld(cpp, file, projectRoot, systemIncludes(appContext, cpp));
    }

    /** What the C or C++ call around {@code caret} expects. Call off the main thread. */
    @Nullable
    public static ParameterInfo cppParameterInfo(@NonNull Context appContext, @Nullable File file,
                                                 @Nullable File projectRoot, @NonNull CharSequence source,
                                                 int caret) {
        return CppParameterInfo.at(source, caret, cppWorld(appContext, file, projectRoot));
    }

    /** What can be done about the C or C++ code at the caret or the selection. Call off the main thread. */
    @NonNull
    public static List<Intentions.Intention> cppIntentions(@NonNull Context appContext, @Nullable File file,
                                                           @Nullable File projectRoot,
                                                           @NonNull CharSequence source,
                                                           int selStart, int selEnd) {
        boolean header = file == null || CppWorld.isHeaderName(file.getName());
        return CppIntentions.at(source, selStart, selEnd, cppWorld(appContext, file, projectRoot), header);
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

    /** What the Kotlin call around {@code caret} expects. Call off the main thread. */
    @Nullable
    public static ParameterInfo kotlinParameterInfo(@NonNull Context appContext, @Nullable File projectRoot,
                                                    @NonNull CharSequence source, int caret) {
        JavaCompletion.World world = JavaCompletion.World.of(appContext, projectRoot);
        return KotlinParameterInfo.at(source, caret, projectRoot, ProjectIndex.of(projectRoot), world.jars,
                world.platformIndexed, world.loader);
    }

    /** What can be done about the Kotlin code at the caret or the selection. Call off the main thread. */
    @NonNull
    public static List<Intentions.Intention> kotlinIntentions(@NonNull Context appContext,
                                                              @Nullable File projectRoot,
                                                              @NonNull CharSequence source,
                                                              int selStart, int selEnd) {
        JavaCompletion.World world = JavaCompletion.World.of(appContext, projectRoot);
        return KotlinIntentions.at(source, selStart, selEnd, projectRoot, ProjectIndex.of(projectRoot), world.jars,
                world.platformIndexed, world.loader);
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
        JavaCompletionEngine.Result result = GradleCompletionEngine.complete(source, caret, kotlinDsl, settings,
                GradleVersionCatalog.of(file));
        Publishing.publish(publisher, result, GRADLE);
    }

    // ── Groovy and Scala ────────────────────────────────────────────────────

    public static void script(@NonNull Context appContext, @Nullable File file, @Nullable File projectRoot,
                              boolean scala, @NonNull ContentReference content, @NonNull CharPosition position,
                              @NonNull CompletionPublisher publisher) {
        CompletionServices.start(appContext);
        publisher.checkCancelled();
        String source = content.getReference().toString();
        int caret = Math.max(0, Math.min(position.index, source.length()));
        JavaCompletion.World world = JavaCompletion.World.of(appContext, projectRoot);
        publisher.checkCancelled();
        JavaCompletionEngine.Result result = ScriptCompletionEngine.complete(source, caret, scala,
                ProjectSources.files(projectRoot, scala ? ProjectSources.SCALA : ProjectSources.GROOVY, file), ProjectIndex.of(projectRoot), world.jars,
                world.platformIndexed, world.loader);
        Publishing.publish(publisher, result, scala ? SCALA : GROOVY);
    }

    // ── Clojure ─────────────────────────────────────────────────────────────

    public static void clojure(@NonNull Context appContext, @Nullable File file, @Nullable File projectRoot,
                               @NonNull ContentReference content, @NonNull CharPosition position,
                               @NonNull CompletionPublisher publisher) {
        CompletionServices.start(appContext);
        publisher.checkCancelled();
        String source = content.getReference().toString();
        int caret = Math.max(0, Math.min(position.index, source.length()));
        JavaCompletion.World world = JavaCompletion.World.of(appContext, projectRoot);
        publisher.checkCancelled();
        JavaCompletionEngine.Result result = ClojureCompletionEngine.complete(source, caret,
                ClojureLibrary.of(appContext), ProjectSources.files(projectRoot, ProjectSources.CLOJURE, file),
                ProjectIndex.of(projectRoot), world.jars, world.platformIndexed, world.loader);
        Publishing.publish(publisher, result, CLOJURE);
    }

    // ── Maven and Ant ───────────────────────────────────────────────────────

    /** Completion for {@code pom.xml} and for Ant scripts; nothing for any other XML. */
    public static void buildXml(@NonNull Context appContext, @Nullable File file, @Nullable File projectRoot,
                                @NonNull ContentReference content, @NonNull CharPosition position,
                                @NonNull CompletionPublisher publisher) {
        String source = content.getReference().toString();
        XmlSchema schema = schemaOf(file, projectRoot, source);
        if (schema == null) return;
        CompletionServices.start(appContext);
        publisher.checkCancelled();
        int caret = Math.max(0, Math.min(position.index, source.length()));
        Publishing.publish(publisher, XmlCompletionEngine.complete(source, caret, schema,
                file == null ? null : file.getParentFile()), XML);
    }

    /** What the file is by its name, and an Ant script of any other name by its first element. */
    @Nullable
    static XmlSchema schemaOf(@Nullable File file, @Nullable File projectRoot, @NonNull String source) {
        String name = file == null ? "" : file.getName().toLowerCase(Locale.ROOT);
        if (name.equals("pom.xml") || name.endsWith(".pom")
                || source.contains("http://maven.apache.org/POM/")) {
            return new MavenSchema(projectRoot == null ? null
                    : com.ccs.javadroid.maven.MavenPaths.localRepoDir(projectRoot));
        }
        if (name.equals("build.xml") || name.startsWith("build-") && name.endsWith(".xml")) return new AntSchema();
        XmlScanner.Element root = XmlScanner.scan(source, 0).document.child("project");
        return root != null && (root.attributes.containsKey("default") || root.child("target") != null)
                ? new AntSchema() : null;
    }

    private static boolean isKotlinScript(@Nullable File file) {
        return file != null && file.getName().toLowerCase(Locale.ROOT).endsWith(".kts");
    }

    /** What the call around {@code caret} of a build script expects. */
    @Nullable
    public static ParameterInfo gradleParameterInfo(@Nullable File file, @NonNull CharSequence source, int caret) {
        return GradleParameterInfo.at(source, caret, isKotlinScript(file));
    }

    /** What can be done about the line of a build script the caret is on. */
    @NonNull
    public static List<Intentions.Intention> gradleIntentions(@Nullable File file, @NonNull CharSequence source,
                                                              int caret) {
        return GradleIntentions.at(source, caret, isKotlinScript(file), GradleVersionCatalog.of(file));
    }
}
