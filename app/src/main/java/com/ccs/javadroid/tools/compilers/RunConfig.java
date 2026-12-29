package com.ccs.javadroid.tools.compilers;

import android.content.Context;
import android.system.Os;
import android.util.Log;

import com.ccs.javadroid.debug.DebugSession;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a run is started with, turned into something a {@code main(String[])}
 * can actually receive.
 *
 * <p>Both halves are parsed the way a shell would be expected to parse them,
 * because that is what the hint text in the dialog promises.</p>
 */
public final class RunConfig {

    private static final String[] NO_ARGS = new String[0];

    /** What the run in progress was started with, or null. */
    private static volatile RunConfig inUse;
    /** The run it belongs to: work left over from a stopped one has no claim to it. */
    private static volatile long inUseBy;

    public final String[] args;
    public final Map<String, String> env;
    /** For the Java virtual machine; ART takes none. */
    public final List<String> vmOptions;
    /** Null to let the project decide. */
    public final String mainClass;
    /** Null when the program is only being run. */
    public final DebugSession debugger;
    /** Which test classes to run, as build tools have them named; null for all. */
    public final String tests;

    public RunConfig(String[] args, Map<String, String> env, List<String> vmOptions, String mainClass,
                     String tests, DebugSession debugger) {
        this.args = args;
        this.env = env;
        this.vmOptions = vmOptions;
        this.mainClass = mainClass == null || mainClass.trim().isEmpty() ? null : mainClass.trim();
        this.tests = tests;
        this.debugger = debugger;
    }

    /**
     * Makes this the configuration of the run about to start.
     *
     * <p>There is one run at a time, and it passes through a compiler, a
     * converter and a runner that have nothing else to tell each other.</p>
     */
    public static void use(RunConfig config) {
        inUseBy = RunCancellation.current();
        inUse = config;
    }

    private static RunConfig current() {
        RunConfig config = inUse;
        return config != null && RunCancellation.isCurrent(inUseBy) ? config : null;
    }

    public static RunConfig from(Context context) {
        RunConfig current = current();
        return current != null ? current : none();
    }

    /** For callers that only need the arguments, with no preferences involved. */
    public static RunConfig none() {
        return new RunConfig(NO_ARGS, new LinkedHashMap<>(), Collections.emptyList(), null, null, null);
    }

    // ── Debugging ───────────────────────────────────────────────────────────

    /** Whether compilers should record the names of local variables. */
    public static boolean debugging() {
        RunConfig current = current();
        return current != null && current.debugger != null;
    }

    /**
     * The class files to convert for ART: those given, or copies that can be
     * stopped in when this run is being debugged.
     */
    public static List<File> prepareClasses(Context context, List<File> classes, File androidJar,
                                            List<File> libraries) throws IOException {
        RunConfig current = current();
        if (current == null || current.debugger == null) return classes;
        List<File> known = new ArrayList<>(libraries);
        known.add(androidJar);
        File work = new File(context.getCacheDir(), "debug_classes");
        EcjCompiler.deleteRecursive(work);
        return current.debugger.prepareClasses(classes, known, work);
    }

    /** Tells the debugger that a file was compiled from a copy under another name. */
    public static void compiledAs(File original, String packageName, String fileName) {
        RunConfig current = current();
        if (current == null || current.debugger == null || original == null) return;
        current.debugger.compiledAs(original, com.ccs.javadroid.debug.SourceKey.of(packageName, fileName));
    }

    // ── Tests ───────────────────────────────────────────────────────────────

    /**
     * Whether a test class is among those asked for: by its simple or its full
     * name, with stars for any part of it. A method may follow, after {@code #}
     * or, as Gradle has it, a dot; its whole class is run.
     */
    public static boolean isWanted(String className, String tests) {
        if (tests == null || tests.trim().isEmpty()) return true;
        String simple = className.substring(className.lastIndexOf('.') + 1);
        for (String one : tests.split(",")) {
            String wanted = one.trim().replaceFirst("#.*", "").replace('/', '.').replaceFirst("\\.(java|class)$", "");
            int dot = wanted.lastIndexOf('.');
            for (String name : dot > 0 ? new String[]{wanted, wanted.substring(0, dot)} : new String[]{wanted}) {
                String pattern = "\\Q" + name.replace("*", "\\E.*\\Q") + "\\E";
                if (className.matches(pattern) || simple.matches(pattern)) return true;
            }
        }
        return false;
    }

    // ── Arguments ───────────────────────────────────────────────────────────

    /**
     * Splits on whitespace, keeping quoted runs together, so that
     * {@code arg1 "hello world"} arrives as two arguments rather than three.
     *
     * <p>Inside double quotes a backslash escapes the next character; inside
     * single quotes it does not, matching POSIX shells. An unterminated quote
     * closes at the end of the line instead of being reported — the user is
     * typing into a one-line field, not writing a script.</p>
     */
    public static String[] parseArgs(String raw) {
        if (raw == null) return NO_ARGS;
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean started = false;
        char quote = 0;

        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (quote != 0) {
                if (c == '\\' && quote == '"' && i + 1 < raw.length()) {
                    current.append(raw.charAt(++i));
                } else if (c == quote) {
                    quote = 0;
                } else {
                    current.append(c);
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
                started = true;                       // "" is a real, empty argument
            } else if (Character.isWhitespace(c)) {
                if (started) {
                    out.add(current.toString());
                    current.setLength(0);
                    started = false;
                }
            } else if (c == '\\' && i + 1 < raw.length()) {
                current.append(raw.charAt(++i));
                started = true;
            } else {
                current.append(c);
                started = true;
            }
        }
        if (started) out.add(current.toString());
        return out.toArray(new String[0]);
    }

    // ── Environment ─────────────────────────────────────────────────────────

    /**
     * Reads {@code KEY=VALUE} pairs separated by newlines or commas.
     *
     * <p>A comma only separates when what follows looks like the start of the
     * next assignment, so a value may itself contain commas — {@code PATHS=a,b}
     * is one variable, not a variable and a broken fragment.</p>
     */
    public static Map<String, String> parseEnv(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String line : raw.split("\\R")) {
            for (String entry : line.split(",(?=\\s*[A-Za-z_][A-Za-z0-9_]*\\s*=)")) {
                int eq = entry.indexOf('=');
                if (eq <= 0) continue;
                String key = entry.substring(0, eq).trim();
                String value = entry.substring(eq + 1).trim();
                if (value.length() >= 2 && value.charAt(0) == value.charAt(value.length() - 1)
                        && (value.charAt(0) == '"' || value.charAt(0) == '\'')) {
                    value = value.substring(1, value.length() - 1);
                }
                if (!key.isEmpty()) out.put(key, value);
            }
        }
        return out;
    }

    /**
     * Publishes the variables to the process so {@code System.getenv} sees them,
     * and hands back the undo.
     *
     * <p>The program runs inside the IDE's own process, so there is one
     * environment shared with the editor — the values are therefore removed
     * again when the run ends rather than left behind to affect the next one.
     * Anything that cannot be set is skipped: a rejected variable is worth a log
     * line, not a failed run.</p>
     */
    public Runnable applyEnv() {
        if (env.isEmpty()) return () -> { };
        Map<String, String> previous = new LinkedHashMap<>();
        List<String> added = new ArrayList<>();
        for (Map.Entry<String, String> e : env.entrySet()) {
            try {
                String old = System.getenv(e.getKey());
                Os.setenv(e.getKey(), e.getValue(), true);
                if (old != null) previous.put(e.getKey(), old);
                else added.add(e.getKey());
            } catch (Throwable t) {
                Log.w("JavaDroidRun", "Could not set " + e.getKey(), t);
            }
        }
        return () -> {
            for (Map.Entry<String, String> e : previous.entrySet()) {
                try {
                    Os.setenv(e.getKey(), e.getValue(), true);
                } catch (Throwable ignored) {
                }
            }
            for (String key : added) {
                try {
                    Os.unsetenv(key);
                } catch (Throwable ignored) {
                }
            }
        };
    }

    /** One-line summary for the console banner, or empty when nothing is configured. */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        if (args.length > 0) {
            sb.append("args: ");
            for (int i = 0; i < args.length; i++) {
                if (i > 0) sb.append(' ');
                sb.append(args[i].contains(" ") ? '"' + args[i] + '"' : args[i]);
            }
        }
        if (!env.isEmpty()) {
            if (sb.length() > 0) sb.append("   ");
            sb.append("env: ").append(String.join(", ", env.keySet()));
        }
        if (!vmOptions.isEmpty()) {
            if (sb.length() > 0) sb.append("   ");
            sb.append("vm: ").append(String.join(" ", vmOptions));
        }
        return sb.toString();
    }
}
