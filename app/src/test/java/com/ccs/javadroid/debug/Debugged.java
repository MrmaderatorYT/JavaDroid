package com.ccs.javadroid.debug;

import org.eclipse.jdt.internal.compiler.batch.Main;
import org.jetbrains.kotlin.cli.common.ExitCode;
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Compiles sources for the debugger tests and listens to a session for them. */
final class Debugged implements DebugSession.Host {

    static final class Pause {
        final String thread;
        final List<DebugFrame> frames;
        final String reason;

        Pause(String thread, List<DebugFrame> frames, String reason) {
            this.thread = thread;
            this.frames = frames;
            this.reason = reason;
        }

        DebugFrame top() { return frames.get(0); }
        int line() { return top().line; }
    }

    private static final Pause ENDED = new Pause(null, null, null);

    private final LinkedBlockingQueue<Pause> pauses = new LinkedBlockingQueue<>();
    final List<String> messages = Collections.synchronizedList(new ArrayList<>());

    @Override public void paused(String thread, List<DebugFrame> frames, String reason) {
        pauses.add(new Pause(thread, frames, reason));
    }
    @Override public void resumed() { }
    @Override public void message(String text) { messages.add(text); }
    @Override public void compiledAs(File original, String key) {}
    @Override public void ended() { pauses.add(ENDED); }

    Pause pause() throws Exception {
        Pause p = pauses.poll(20, TimeUnit.SECONDS);
        if (p == null) throw new AssertionError("Nothing stopped; messages: " + messages);
        if (p == ENDED) throw new AssertionError("The program ended instead; messages: " + messages);
        return p;
    }

    void end() throws Exception {
        Pause p = pauses.poll(20, TimeUnit.SECONDS);
        if (p != ENDED) throw new AssertionError(p == null ? "Still running" : "Stopped at " + p.frames);
    }

    // ── Sources ─────────────────────────────────────────────────────────────

    static File jar() { return new File("build/generated/assets/patched-android-jar/android.jar").getAbsoluteFile(); }

    /** @param sources path and text, alternating */
    static Path java(Path dir, String... sources) throws Exception {
        Path out = Files.createDirectories(dir.resolve("classes"));
        List<String> args = new ArrayList<>(List.of("-source", "17", "-target", "17", "-g", "-preserveAllLocals", "-nowarn",
                "-proc:none", "-encoding", "UTF-8", "-d", out.toString()));
        args.addAll(write(dir, sources));
        StringWriter log = new StringWriter();
        PrintWriter to = new PrintWriter(log);
        if (!new Main(to, to, false, null, null).compile(args.toArray(new String[0]))) {
            throw new AssertionError(log.toString());
        }
        return out;
    }

    static Path kotlin(Path dir, String... sources) throws Exception {
        Path out = Files.createDirectories(dir.resolve("classes"));
        List<String> args = new ArrayList<>(List.of("-no-reflect", "-no-stdlib", "-jvm-target", "17", "-classpath",
                stdlib().getPath(), "-d", out.toString()));
        args.addAll(write(dir, sources));
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        ExitCode code = new K2JVMCompiler().exec(new PrintStream(log, true), args.toArray(new String[0]));
        if (code != ExitCode.OK) throw new AssertionError(log.toString());
        return out;
    }

    static File stdlib() throws Exception {
        return new File(kotlin.Unit.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static List<String> write(Path dir, String[] sources) throws Exception {
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < sources.length; i += 2) {
            Path file = dir.resolve("src").resolve(sources[i]);
            Files.createDirectories(file.getParent());
            Files.write(file, sources[i + 1].getBytes(StandardCharsets.UTF_8));
            paths.add(file.toString());
        }
        return paths;
    }

    static List<File> classes(Path root) throws Exception {
        try (Stream<Path> s = Files.walk(root)) {
            return s.filter(p -> p.toString().endsWith(".class")).map(Path::toFile).collect(Collectors.toList());
        }
    }

    /** The line, counted from one, that ends with the comment {@code //name}. */
    static int line(String source, String name) {
        String[] lines = source.split("\n");
        for (int i = 0; i < lines.length; i++) if (lines[i].endsWith("//" + name)) return i + 1;
        throw new AssertionError("No line marked " + name);
    }

    static Map<String, Map<Integer, String>> at(String key, Object... linesAndConditions) {
        Map<Integer, String> lines = new HashMap<>();
        for (int i = 0; i < linesAndConditions.length; i += 2) {
            lines.put((Integer) linesAndConditions[i], (String) linesAndConditions[i + 1]);
        }
        Map<String, Map<Integer, String>> out = new HashMap<>();
        out.put(key, lines);
        return out;
    }

    static String shown(List<DebugVariable> variables) {
        return variables.stream().map(v -> v.name.isEmpty() ? v.display : v.name + "=" + v.display)
                .collect(Collectors.joining(", "));
    }

    static DebugVariable named(List<DebugVariable> variables, String name) {
        for (DebugVariable v : variables) if (v.name.equals(name)) return v;
        throw new AssertionError("No " + name + " in " + shown(variables));
    }
}
