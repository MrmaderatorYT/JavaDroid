package com.ccs.javadroid.debug;

/**
 * One name and its value, already turned into text.
 *
 * <p>Nothing here calls into the program being debugged: that happens once, on
 * the thread allowed to do it, when this is made.</p>
 */
public final class DebugVariable {

    public enum Kind { NULL, STRING, NUMBER, BOOLEAN, CHAR, ARRAY, OBJECT, NOTE }

    public final String name;
    public final String type;
    public final String display;
    public final Kind kind;
    public final boolean expandable;
    /** What {@link DebugSession#children} is asked about. */
    final Object value;

    public DebugVariable(String name, String type, String display, Kind kind, boolean expandable,
                         Object value) {
        this.name = name;
        this.type = type;
        this.display = display;
        this.kind = kind;
        this.expandable = expandable;
        this.value = value;
    }

    /** A remark in the place of a variable. */
    public static DebugVariable note(String text) {
        return new DebugVariable("", "", text, Kind.NOTE, false, null);
    }

    /** What is behind this row, for the session that made it. */
    public Object handle() { return value; }

    @Override public String toString() { return name + ": " + type + " = " + display; }
}
