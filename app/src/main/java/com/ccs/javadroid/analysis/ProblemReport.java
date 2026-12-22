package com.ccs.javadroid.analysis;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Findings as text for the assistant: what matters first, since a long list has to end somewhere. */
public final class ProblemReport {

    private ProblemReport() {}

    /** How much a finding matters; the smallest goes first. */
    private static int rank(ProblemItem.Severity severity) {
        switch (severity) {
            case ERROR: return 0;
            case SECURITY: return 1;
            case WARNING: return 2;
            default: return 3;
        }
    }

    /** One finding a line, no more than {@code limit}, and then how many were left out. */
    public static String of(List<ProblemItem> findings, int limit) {
        List<ProblemItem> sorted = new ArrayList<>(findings);
        Collections.sort(sorted, (a, b) -> Integer.compare(rank(a.severity), rank(b.severity)));
        int shown = Math.min(limit, sorted.size());
        StringBuilder out = new StringBuilder();
        for (ProblemItem p : sorted.subList(0, shown)) {
            out.append(p.severity == ProblemItem.Severity.INFO ? "TIP" : p.severity.name())
                    .append(" line ").append(p.line).append(": ").append(p.message).append('\n');
        }
        int serious = 0;
        for (ProblemItem p : sorted.subList(shown, sorted.size())) {
            if (p.severity != ProblemItem.Severity.INFO) serious++;
        }
        int tips = sorted.size() - shown - serious;
        if (serious > 0) out.append("... ").append(serious).append(" more problems not listed\n");
        if (tips > 0) out.append("... ").append(tips).append(" more tips not listed\n");
        return out.toString();
    }
}
