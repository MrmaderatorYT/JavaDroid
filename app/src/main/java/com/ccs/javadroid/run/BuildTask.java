package com.ccs.javadroid.run;

import java.util.ArrayList;
import java.util.List;

/** Something the project's own build script defines: a Gradle task, an Ant target, a Maven execution. */
public final class BuildTask {
    public final String name;
    /** Run before this one, by name. */
    public final List<String> dependsOn = new ArrayList<>();
    public final List<BuildStep> steps = new ArrayList<>();
    /** The Maven phase it is a part of, or null. */
    public String phase;
    /** Parts of it that only the real build tool can do. */
    public final List<String> beyond = new ArrayList<>();

    public BuildTask(String name) { this.name = name; }

    /** Whether nothing would come of running it here. */
    public boolean isBeyondUs() { return steps.isEmpty() && !beyond.isEmpty(); }
}
