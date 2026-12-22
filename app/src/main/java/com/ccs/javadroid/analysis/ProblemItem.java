package com.ccs.javadroid.analysis;

import java.io.File;

public class ProblemItem {

    /**
     * SECURITY is deliberately its own level rather than a WARNING with a
     * differently worded message. A leaked API key and an unused import are not
     * the same kind of finding, and a user scanning a list of eighty warnings
     * will not spot the one that matters. It is listed last so that no existing
     * {@code ordinal()} shifts.
     *
     * <p>INFO is advice about style and habits. The panel and the editor leave
     * it out until the user asks for it.</p>
     */
    public enum Severity { ERROR, WARNING, INFO, SECURITY }

    public final Severity severity;
    public final String message;
    public final File file;
    public final int line;
    /** The string resource the rule that found this speaks with; 0 when it came from elsewhere. */
    public final int rule;

    public ProblemItem(Severity severity, String message, File file, int line) {
        this(severity, message, file, line, 0);
    }

    public ProblemItem(Severity severity, String message, File file, int line, int rule) {
        this.severity = severity;
        this.message = message;
        this.file = file;
        this.line = line;
        this.rule = rule;
    }
}
