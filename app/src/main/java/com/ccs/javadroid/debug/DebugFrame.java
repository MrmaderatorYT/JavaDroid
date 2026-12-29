package com.ccs.javadroid.debug;

/** One line of the call stack. */
public final class DebugFrame {
    /** Dotted, as in a stack trace. */
    public final String className;
    public final String method;
    /** See {@link SourceKey}; may be null for code without debug information. */
    public final String sourceKey;
    public final int line;

    public DebugFrame(String className, String method, String sourceKey, int line) {
        this.className = className;
        this.method = method;
        this.sourceKey = sourceKey;
        this.line = line;
    }

    public String shortClass() { return className.substring(className.lastIndexOf('.') + 1); }

    @Override public String toString() { return shortClass() + "." + method + ":" + line; }
}
