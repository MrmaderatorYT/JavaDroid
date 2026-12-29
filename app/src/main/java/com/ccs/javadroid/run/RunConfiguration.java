package com.ccs.javadroid.run;

import com.ccs.javadroid.tools.compilers.RunConfig;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;

/** One way of running a project, as set up by the user. */
public final class RunConfiguration {

    public enum Kind {
        /** Whatever is open: the project, or a file on its own, or a test. */
        CURRENT,
        /** A class of the project. */
        PROGRAM,
        /** A command for the project's build tool. */
        COMMAND
    }

    public Kind kind;
    public String name = "";
    public String command = "";
    /** Build commands to run before a program. */
    public String before = "";
    public String mainClass = "";
    public String arguments = "";
    public String vmOptions = "";
    public String environment = "";
    /** For the debugger. */
    public boolean pauseAtStart;
    public boolean pauseOnExceptions = true;

    public RunConfiguration(Kind kind, String name) {
        this.kind = kind;
        this.name = name;
    }

    public RunConfiguration copy() { return read(write()); }

    /** The program it starts; for a command, what is added to those it starts. */
    public Program program() {
        Program program = new Program();
        program.mainClass = mainClass.trim().isEmpty() || kind != Kind.PROGRAM ? null : mainClass.trim();
        if (kind != Kind.COMMAND) Collections.addAll(program.arguments, RunConfig.parseArgs(arguments));
        Collections.addAll(program.vmOptions, RunConfig.parseArgs(vmOptions));
        program.environment.putAll(RunConfig.parseEnv(environment));
        return program;
    }

    // ── Storage ─────────────────────────────────────────────────────────────

    JSONObject write() {
        try {
            JSONObject json = new JSONObject().put("kind", kind.name()).put("name", name);
            put(json, "command", command);
            put(json, "before", before);
            put(json, "mainClass", mainClass);
            put(json, "arguments", arguments);
            put(json, "vmOptions", vmOptions);
            put(json, "environment", environment);
            return json.put("pauseAtStart", pauseAtStart).put("pauseOnExceptions", pauseOnExceptions);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void put(JSONObject json, String key, String value) throws JSONException {
        if (!value.isEmpty()) json.put(key, value);
    }

    static RunConfiguration read(JSONObject json) {
        Kind kind;
        try {
            kind = Kind.valueOf(json.optString("kind"));
        } catch (IllegalArgumentException unknown) {
            kind = Kind.CURRENT;
        }
        RunConfiguration out = new RunConfiguration(kind, json.optString("name"));
        out.command = json.optString("command");
        out.before = json.optString("before");
        out.mainClass = json.optString("mainClass");
        out.arguments = json.optString("arguments");
        out.vmOptions = json.optString("vmOptions");
        out.environment = json.optString("environment");
        out.pauseAtStart = json.optBoolean("pauseAtStart");
        out.pauseOnExceptions = json.optBoolean("pauseOnExceptions", true);
        return out;
    }
}
