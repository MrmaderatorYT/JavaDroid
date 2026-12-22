package com.ccs.javadroid.analysis;

import android.content.Context;

import java.io.File;
import java.util.List;

/**
 * Where the rules put what they find in one file.
 *
 * <p>A rule chooses between two words. A <b>warning</b> is code that is likely
 * wrong, and the rule must be right about it nearly every time. A <b>tip</b> is
 * a matter of taste or habit: it is only listed for those who ask for it, since
 * a thousand of them hide the three warnings that matter.</p>
 */
final class Findings {

    private final Context ctx;
    private final File file;
    private final List<ProblemItem> out;

    Findings(Context ctx, File file, List<ProblemItem> out) {
        this.ctx = ctx;
        this.file = file;
        this.out = out;
    }

    /** @param line index of the line, from zero */
    void warn(int line, int message, Object... args) {
        out.add(new ProblemItem(ProblemItem.Severity.WARNING, text(message, args), file, line + 1, message));
    }

    /** @param line index of the line, from zero */
    void tip(int line, int message, Object... args) {
        out.add(new ProblemItem(ProblemItem.Severity.INFO, text(message, args), file, line + 1, message));
    }

    private String text(int message, Object... args) {
        if (ctx != null) return args.length == 0 ? ctx.getString(message) : ctx.getString(message, args);
        // Without resources, as in unit tests: which message it is and what goes into it.
        StringBuilder sb = new StringBuilder("#").append(message);
        for (Object arg : args) sb.append(' ').append(arg);
        return sb.toString();
    }
}
