package com.ccs.javadroid.learn;

import java.io.IOException;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/** Compiles and runs every example of the Markdown courses. Started by check.sh. */
public final class CourseCheck {

    private static final int MAX_CODE_WIDTH = 88;
    private static final int TIMEOUT_SECONDS = 20;

    private static final Pattern TOP_LEVEL_TYPE = Pattern.compile(
            "(?m)^(?:@\\w+\\s+)*(?:(?:public|final|abstract|sealed|non-sealed|strictfp)\\s+)*"
                    + "(?:class|interface|enum|record|@interface)\\s+\\w+");
    private static final Pattern PUBLIC_TYPE = Pattern.compile(
            "(?m)^public\\s+(?:final\\s+|abstract\\s+)?(?:class|record|enum)\\s+(\\w+)");
    /** Things that would take the whole IDE down, or outlive the run, if ART ran them in-process. */
    private static final Pattern NEEDS_JVM = Pattern.compile(
            "System\\.exit|Runtime\\.getRuntime\\(\\)\\.(?:halt|exit|addShutdownHook)|\\.start\\(\\)"
                    + "|Executors\\.|ofVirtual|ofPlatform|startVirtualThread|CompletableFuture"
                    + "|OutOfMemoryError|StackOverflowError|UncaughtExceptionHandler"
                    + "|parallelStream|\\.parallel\\(\\)|System\\.set(?:Out|Err|In)\\(");
    private static final Pattern LOCALE_SENSITIVE = Pattern.compile(
            "format|printf|Locale|Zone|LocalDate|LocalTime|Calendar|\\bDate\\b|toUpperCase|toLowerCase|Scanner");

    /** What the bundled runtime has (its release file); a full JDK has more, jdk.random for one. */
    private static final String EMBEDDED_MODULES = "java.se,jdk.accessibility,jdk.charsets,"
            + "jdk.crypto.ec,jdk.crypto.cryptoki,jdk.dynalink,jdk.httpserver,jdk.jfr,jdk.jsobject,"
            + "jdk.localedata,jdk.management,jdk.management.agent,jdk.management.jfr,jdk.naming.dns,"
            + "jdk.naming.rmi,jdk.net,jdk.nio.mapmode,jdk.sctp,jdk.security.auth,jdk.security.jgss,"
            + "jdk.unsupported,jdk.xml.dom,jdk.zipfs";

    private static final Pattern MODULE_SENSITIVE = Pattern.compile(
            "RandomGenerator|ServiceLoader|Module|ToolProvider|com\\.sun\\.|\\bjdk\\.|Providers?\\b");

    private record Snippet(String where, String code, LessonBlock block, String expected,
                           boolean exact, int expectation, int engine) {}

    private final Path root;
    private final Path work;
    private final Path javaBinary;
    private final Map<String, List<String>> problems = new TreeMap<>();
    private final Map<String, ClassModel> androidClasses = new ConcurrentHashMap<>();
    private final Semaphore slots = new Semaphore(
            Math.max(2, Runtime.getRuntime().availableProcessors() - 2));
    private final AtomicInteger counter = new AtomicInteger();
    private FileSystem androidJar;
    private String androidPath = "app/android-sdk-jar/android.jar";
    private String ecj;

    private CourseCheck(Path root, Path work, Path javaHome) {
        this.root = root;
        this.work = work;
        this.javaBinary = javaHome.resolve("bin/java");
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        Path work = Path.of(args[1]);
        Path javaHome = Path.of(System.getProperty("java.home"));
        List<String> languages = List.of("uk", "en");
        List<String> filters = new ArrayList<>();
        String androidJar = null;
        String ecj = null;
        for (int i = 2; i < args.length; i++) {
            if (args[i].equals("--lang")) languages = List.of(args[++i]);
            else if (args[i].equals("--java-home")) javaHome = Path.of(args[++i]);
            else if (args[i].equals("--android-jar")) androidJar = args[++i];
            else if (args[i].equals("--ecj")) ecj = args[++i];
            else filters.add(args[i]);
        }
        CourseCheck check = new CourseCheck(root, work, javaHome);
        if (androidJar != null) check.androidPath = androidJar;
        check.ecj = ecj;
        System.exit(check.run(languages, filters) ? 0 : 1);
    }

    private boolean run(List<String> languages, List<String> filters) throws Exception {
        long started = System.nanoTime();
        Files.createDirectories(work);
        Path jar = root.resolve(androidPath);
        if (Files.exists(jar)) androidJar = FileSystems.newFileSystem(URI.create("jar:" + jar.toUri()), Map.of());

        String index = Files.readString(root.resolve("app/src/main/assets/courses/index.json"));
        Map<String, Map<String, String>> titles = lessonTitles(index);
        List<Snippet> snippets = new ArrayList<>();
        int lessons = 0;
        Path directory = root.resolve("app/src/main/assets/courses/lessons/java");
        for (String id : titles.keySet()) {
            if (!filters.isEmpty() && filters.stream().noneMatch(id::contains)) continue;
            lessons++;
            Map<String, List<LessonBlock>> parsed = new TreeMap<>();
            for (String language : languages) {
                String name = id + "." + language + ".md";
                Path file = directory.resolve(name);
                if (!Files.exists(file)) {
                    problem(name, "file is missing");
                    continue;
                }
                try {
                    LessonMarkdown.Document document = LessonMarkdown.parse(Files.readString(file));
                    String title = titles.get(id).get(language);
                    if (!document.title.equals(title)) {
                        problem(name, "title is '" + document.title + "', index.json says '" + title + "'");
                    }
                    parsed.put(language, document.blocks);
                    inspect(name, document.blocks, snippets);
                } catch (IllegalArgumentException e) {
                    problem(name, e.getMessage());
                }
            }
            if (parsed.size() == 2) compare(id, parsed.get("uk"), parsed.get("en"));
        }
        if (filters.isEmpty()) reportStrays(directory, titles);

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (Snippet snippet : snippets) futures.add(pool.submit(() -> {
                slots.acquire();
                try {
                    check(snippet);
                } finally {
                    slots.release();
                }
                return null;
            }));
            for (Future<?> future : futures) future.get();
        }

        problems.forEach((where, list) -> list.forEach(p -> System.out.println(where + ": " + p + "\n")));
        int count = problems.values().stream().mapToInt(List::size).sum();
        System.out.printf("%d lessons, %d code checks, %d problems, %.1f s%n", lessons, snippets.size(),
                count, (System.nanoTime() - started) / 1e9);
        return count == 0;
    }

    private synchronized void problem(String where, String text) {
        problems.computeIfAbsent(where, key -> new ArrayList<>()).add(text);
    }

    // ── index.json ──────────────────────────────────────────────────────────

    /** Lessons of the Markdown course, read without a JSON library from the format we write. */
    private static Map<String, Map<String, String>> lessonTitles(String index) {
        int course = index.indexOf("\"id\": \"java\"");
        if (course < 0) throw new IllegalStateException("index.json has no course 'java'");
        int next = index.indexOf("\"id\": \"bytecode\"", course);
        String part = next < 0 ? index.substring(course) : index.substring(course, next);
        Matcher matcher = Pattern.compile("\"id\": \"([\\w.-]+)\",\\s*\"title\": \\{\\s*"
                + "\"uk\": \"((?:\\\\.|[^\"\\\\])*)\",\\s*\"en\": \"((?:\\\\.|[^\"\\\\])*)\"").matcher(part);
        Map<String, Map<String, String>> result = new java.util.LinkedHashMap<>();
        while (matcher.find()) {
            if (matcher.group(1).equals("java")) continue;
            if (result.put(matcher.group(1), Map.of("uk", unescape(matcher.group(2)),
                    "en", unescape(matcher.group(3)))) != null) {
                throw new IllegalStateException("duplicate lesson id " + matcher.group(1));
            }
        }
        return result;
    }

    private static String unescape(String json) {
        return json.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private void reportStrays(Path directory, Map<String, ?> titles) throws IOException {
        if (!Files.isDirectory(directory)) return;
        try (Stream<Path> files = Files.list(directory)) {
            files.forEach(file -> {
                String name = file.getFileName().toString();
                String id = name.replaceFirst("\\.(uk|en)\\.md$", "");
                if (!titles.containsKey(id)) problem(name, "is not listed in index.json");
            });
        }
    }

    // ── Structure ───────────────────────────────────────────────────────────

    private void inspect(String name, List<LessonBlock> blocks, List<Snippet> snippets) {
        int quizzes = 0;
        int number = 0;
        for (LessonBlock block : blocks) {
            if (block.type == LessonBlock.QUIZ) quizzes++;
            if (block.type == LessonBlock.CODE) {
                number++;
                String where = name + " code #" + number + " '" + firstLine(block.text) + "'";
                width(where, block.text);
                if (block.isRunnable()) {
                    if (block.output == null) problem(name, where + " is runnable but shows no output");
                    snippets.add(new Snippet(where, block.text, block, block.output, block.outputExact,
                            block.expectation, block.engine));
                } else if (block.expectation == LessonBlock.EXPECT_COMPILE_FAIL) {
                    snippets.add(new Snippet(where, block.text, block, null, false,
                            block.expectation, block.engine));
                }
            }
            if (block.type == LessonBlock.EXERCISE) {
                LessonExercise exercise = block.exercise;
                String where = name + " exercise '" + exercise.title + "'";
                width(where, exercise.solution);
                snippets.add(new Snippet(where + " solution", exercise.solution, block,
                        exercise.expectedOutput, true, LessonBlock.EXPECT_NORMAL, exercise.engine));
                if (exercise.accepts("")) problem(name, where + " expects no output, so nothing is checked");
                if (exercise.starter.equals(exercise.solution)) problem(name, where + ": starter is the solution");
            }
        }
        if (quizzes < 2) problem(name, "has " + quizzes + " quizzes, at least 2 are expected");
    }

    private void width(String where, String code) {
        for (String line : code.split("\n")) {
            if (line.length() > MAX_CODE_WIDTH) problem(where, "code line longer than " + MAX_CODE_WIDTH + ": " + line.trim());
            if (line.indexOf('\t') >= 0) problem(where, "tab in code: " + line.trim());
        }
    }

    private void compare(String id, List<LessonBlock> uk, List<LessonBlock> en) {
        if (uk.size() != en.size()) {
            int i = 0;
            while (i < Math.min(uk.size(), en.size()) && uk.get(i).type == en.get(i).type) i++;
            problem(id, "uk has " + uk.size() + " blocks, en has " + en.size() + "; they diverge at block "
                    + (i + 1) + (i < uk.size() ? " (uk: " + firstLine(uk.get(i).text) + ")" : ""));
            return;
        }
        for (int i = 0; i < uk.size(); i++) {
            LessonBlock a = uk.get(i);
            LessonBlock b = en.get(i);
            String where = "block " + (i + 1) + " (uk: " + firstLine(a.text) + ")";
            if (a.type != b.type) problem(id, where + " has a different type in en");
            else if (a.runMode != b.runMode || a.engine != b.engine || a.expectation != b.expectation
                    || a.outputExact != b.outputExact || (a.output == null) != (b.output == null)) {
                problem(id, where + " has different run flags in en");
            } else if (a.type == LessonBlock.QUIZ && !correct(a).equals(correct(b))) {
                problem(id, where + " has different correct answers in en");
            } else if (a.type == LessonBlock.EXERCISE
                    && a.exercise.hints.size() != b.exercise.hints.size()) {
                problem(id, where + " has a different number of hints in en");
            } else if ((a.type == LessonBlock.LIST || a.type == LessonBlock.NUMBERED
                    || a.type == LessonBlock.TABLE)
                    && a.text.split("\n").length != b.text.split("\n").length) {
                problem(id, where + " has a different number of rows in en");
            }
        }
    }

    private static String correct(LessonBlock quiz) {
        StringBuilder result = new StringBuilder();
        for (LessonQuiz.Option option : quiz.quiz.options) result.append(option.correct ? 'x' : '.');
        return result.toString();
    }

    private static String firstLine(String text) {
        String line = text.split("\n", 2)[0].trim();
        return line.length() > 60 ? line.substring(0, 60) + "…" : line;
    }

    // ── Code ────────────────────────────────────────────────────────────────

    private void check(Snippet snippet) throws Exception {
        String source = snippet.code;
        // The app wraps whatever has no main; a broken example may also be a bare type.
        boolean complete = LessonMarkdown.hasMain(source)
                || snippet.expectation == LessonBlock.EXPECT_COMPILE_FAIL
                && TOP_LEVEL_TYPE.matcher(source).find();
        if (!complete) source = LessonSnippetSource.wrapStatements(source);
        String mainClass = "SnippetRunner";
        if (complete) {
            Matcher matcher = PUBLIC_TYPE.matcher(source);
            List<String> publicTypes = new ArrayList<>();
            while (matcher.find()) publicTypes.add(matcher.group(1));
            if (snippet.expectation != LessonBlock.EXPECT_COMPILE_FAIL && publicTypes.size() != 1) {
                problem(snippet.where, "a complete program needs exactly one public class, the one with main; found "
                        + publicTypes);
                return;
            }
            mainClass = publicTypes.isEmpty() ? "Main" : publicTypes.get(0);
        }
        Path directory = Files.createDirectories(work.resolve("s" + counter.incrementAndGet()));
        Path file = directory.resolve(mainClass + ".java");
        Files.writeString(file, source);
        Path classes = Files.createDirectories(directory.resolve("classes"));

        StringWriter diagnostics = new StringWriter();
        boolean compiled = ecj != null ? compileWithEcj(file, classes, diagnostics)
                : compileWithJavac(file, classes, diagnostics);
        if (snippet.expectation == LessonBlock.EXPECT_COMPILE_FAIL) {
            if (compiled) problem(snippet.where, "is marked compile-fail but compiles");
            return;
        }
        if (!compiled) {
            problem(snippet.where, "does not compile\n" + diagnostics.toString()
                    .replace(directory + "/", "").stripTrailing());
            return;
        }
        if (snippet.engine == LessonBlock.ENGINE_ART) {
            Matcher risky = NEEDS_JVM.matcher(snippet.code);
            if (risky.find()) problem(snippet.where, "uses '" + risky.group() + "', so it must be marked jvm");
            checkAndroid(snippet.where, classes);
        }

        run(snippet, directory, classes, mainClass, "en", "US", "UTC");
        if (LOCALE_SENSITIVE.matcher(snippet.code).find()) {
            run(snippet, directory, classes, mainClass, "uk", "UA", "Asia/Tokyo");
        }
    }

    private static boolean compileWithJavac(Path file, Path classes, StringWriter diagnostics) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        try (var manager = compiler.getStandardFileManager(null, null, null)) {
            return compiler.getTask(diagnostics, manager, null,
                    List.of("--release", "21", "-d", classes.toString(), "-proc:none", "-nowarn",
                            "-Xlint:-options", "-encoding", "UTF-8"),
                    null, manager.getJavaFileObjects(file)).call();
        }
    }

    /** The compiler the app itself uses; it disagrees with javac now and then. */
    private boolean compileWithEcj(Path file, Path classes, StringWriter diagnostics) throws Exception {
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin/java").toString(),
                "-XX:TieredStopAtLevel=1", "-jar", ecj, "--release", "21", "-proc:none", "-nowarn",
                "-encoding", "UTF-8", "-d", classes.toString(), file.toString())
                .redirectErrorStream(true).start();
        diagnostics.write(new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        return process.waitFor() == 0;
    }

    private void run(Snippet snippet, Path directory, Path classes, String mainClass,
                     String language, String country, String zone) throws Exception {
        Path log = directory.resolve("out-" + language + ".txt");
        List<String> command = new ArrayList<>(List.of(javaBinary.toString(), "-Xms32m", "-Xmx256m",
                "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-Dfile.encoding=UTF-8",
                "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Duser.language=" + language,
                "-Duser.country=" + country, "-Duser.timezone=" + zone, "-Djava.awt.headless=true"));
        // Costs the JVM its shared archive and a third of a second, so only where it can matter.
        if (MODULE_SENSITIVE.matcher(snippet.code).find()) {
            command.addAll(List.of("--limit-modules", EMBEDDED_MODULES));
        }
        command.addAll(List.of("-cp", classes.toString(), mainClass));
        Process process = new ProcessBuilder(command)
                .directory(directory.toFile()).redirectErrorStream(true)
                .redirectOutput(log.toFile()).start();
        process.getOutputStream().close();
        String locale = language.equals("en") ? "" : " under locale uk_UA, zone Asia/Tokyo"
                + " (readers' devices differ: pass Locale.ROOT or a fixed zone)";
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly().waitFor();
            if (snippet.expected == null || snippet.exact) {
                problem(snippet.where, "did not finish in " + TIMEOUT_SECONDS + " s");
            }
            return;
        }
        String output = Files.readString(log);
        int exit = process.exitValue();
        if (snippet.expectation == LessonBlock.EXPECT_THROWS) {
            if (exit == 0) problem(snippet.where, "is marked throws but finished normally");
            Matcher thrown = Pattern.compile("(?:[\\w$]+\\.)*([\\w$]+(?:Exception|Error|Throwable))").matcher(output);
            if (snippet.expected != null && thrown.find() && !snippet.expected.contains(thrown.group(1))) {
                problem(snippet.where, "throws " + thrown.group() + ", but the shown output never mentions it");
            }
            return;
        }
        if (exit != 0 && !snippet.code.contains("System.exit") && !snippet.code.contains(".halt(")) {
            problem(snippet.where, "ended with exit code " + exit + locale + "\n" + clip(output));
        }
        if (snippet.expected != null && snippet.exact
                && !LessonExercise.normalize(snippet.expected).equals(LessonExercise.normalize(output))) {
            problem(snippet.where, "prints something else" + locale + "\n--- lesson says\n"
                    + clip(snippet.expected) + "\n--- program prints\n" + clip(output));
        }
    }

    private static String clip(String text) {
        String clean = LessonExercise.normalize(text);
        return clean.length() > 1500 ? clean.substring(0, 1500) + "\n…" : clean;
    }

    // ── ART ─────────────────────────────────────────────────────────────────

    /** Every library member an ART example touches has to exist in android.jar. */
    private void checkAndroid(String where, Path classes) throws IOException {
        if (androidJar == null) return;
        try (Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                for (PoolEntry entry : ClassFile.of().parse(file).constantPool()) {
                    if (!(entry instanceof MemberRefEntry member)) continue;
                    String owner = member.owner().asInternalName();
                    if (!owner.startsWith("java")) continue;
                    if (!exists(owner, member.name().stringValue(), member.type().stringValue())) {
                        problem(where, "uses " + owner.replace('/', '.') + "." + member.name()
                                + ", which Android does not have: mark the example jvm");
                    }
                }
            }
        }
    }

    private boolean exists(String owner, String name, String type) throws IOException {
        // Lowered by D8 itself, so the library does not need to carry them.
        if (owner.equals("java/lang/invoke/StringConcatFactory") || owner.startsWith("java/lang/runtime/")
                || owner.equals("java/lang/invoke/LambdaMetafactory")
                || owner.equals("java/lang/MatchException")) return true;
        ClassModel model = android(owner);
        if (model == null) return false;
        boolean here = model.methods().stream().anyMatch(m -> m.methodName().equalsString(name)
                && m.methodType().equalsString(type))
                || model.fields().stream().anyMatch(f -> f.fieldName().equalsString(name));
        if (here) return true;
        if (model.superclass().isPresent() && exists(model.superclass().get().asInternalName(), name, type)) return true;
        for (var parent : model.interfaces()) if (exists(parent.asInternalName(), name, type)) return true;
        return false;
    }

    private ClassModel android(String owner) throws IOException {
        ClassModel cached = androidClasses.get(owner);
        if (cached != null) return cached;
        Path path = androidJar.getPath("/" + owner + ".class");
        if (!Files.exists(path)) return null;
        ClassModel model = ClassFile.of().parse(Files.readAllBytes(path));
        androidClasses.put(owner, model);
        return model;
    }
}
