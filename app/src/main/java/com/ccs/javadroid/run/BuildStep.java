package com.ccs.javadroid.run;

/** One thing the builder on the device knows how to do. */
public final class BuildStep {

    public enum Action {
        CLEAN("clean"), VALIDATE("validate"), COMPILE("compile"), TEST_COMPILE("test-compile"), TEST("test"),
        PACKAGE("jar"), INSTALL("install"), DEPENDENCIES("dependencies"), TASKS("tasks"), RUN("run");

        final String word;

        Action(String word) { this.word = word; }
    }

    public final Action action;
    /** For {@link Action#RUN} alone. */
    public final Program program;

    public BuildStep(Action action) { this(action, null); }

    public BuildStep(Action action, Program program) {
        this.action = action;
        this.program = program;
    }

    @Override public String toString() {
        return program == null || program.mainClass == null ? action.word : action.word + " " + program.mainClass;
    }
}
