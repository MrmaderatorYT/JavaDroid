package com.ccs.javadroid.debug;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the lines of a Kotlin class really come from.
 *
 * <p>Inlined code gets line numbers past the end of the file, with a table
 * (JSR 45) saying which line of which file each stands for. Without it a stop
 * inside {@code forEach} is reported on line 240 of a file that has thirty.</p>
 */
final class SourceMap {

    private static final class Range {
        final int from, count, to, step;
        final String key;

        Range(int from, int count, int to, int step, String key) {
            this.from = from;
            this.count = count;
            this.to = to;
            this.step = step;
            this.key = key;
        }
    }

    static final class Position {
        final String key;
        final int line;

        Position(String key, int line) {
            this.key = key;
            this.line = line;
        }
    }

    private final String ownKey;
    private final List<Range> ranges = new ArrayList<>();

    SourceMap(String ownKey, String debugExtension) {
        this.ownKey = ownKey;
        if (debugExtension != null) {
            try {
                parse(debugExtension);
            } catch (RuntimeException unreadable) {
                ranges.clear();
            }
        }
    }

    Position at(int line) {
        for (Range r : ranges) {
            if (line >= r.from && line < r.from + r.count * r.step) {
                return new Position(r.key, r.to + (line - r.from) / r.step);
            }
        }
        return new Position(ownKey, line);
    }

    private void parse(String smap) {
        String[] lines = smap.split("\r?\n");
        List<String> keys = new ArrayList<>();
        String section = "";
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith("*S")) {
                // The second stratum maps the same lines to the call instead.
                if (!keys.isEmpty()) return;
                section = "";
            } else if (line.equals("*F") || line.equals("*L") || line.equals("*E")) {
                section = line;
            } else if (section.equals("*F")) {
                boolean path = line.startsWith("+ ");
                String[] parts = (path ? line.substring(2) : line).split(" ", 2);
                int id = Integer.parseInt(parts[0]);
                String key = parts[1];
                // "+ 1 Main.kt" is followed by the class that file produced.
                if (path) key = SourceKey.ofClass(lines[++i], key);
                while (keys.size() <= id) keys.add(null);
                keys.set(id, key);
            } else if (section.equals("*L")) {
                // from#file,repeat:to,step — all but the two line numbers optional
                String[] sides = line.split(":");
                String[] in = sides[0].split(",");
                String[] out = sides[1].split(",");
                String[] start = in[0].split("#");
                String key = start.length > 1 ? keys.get(Integer.parseInt(start[1]))
                        : ranges.isEmpty() ? ownKey : ranges.get(ranges.size() - 1).key;
                ranges.add(new Range(Integer.parseInt(out[0]), in.length > 1 ? Integer.parseInt(in[1]) : 1,
                        Integer.parseInt(start[0]), out.length > 1 ? Integer.parseInt(out[1]) : 1, key));
            }
        }
    }
}
