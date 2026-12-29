package com.ccs.javadroid.run;

import com.ccs.javadroid.ant.AntTargets;
import com.ccs.javadroid.gradle.GradleTasks;
import com.ccs.javadroid.maven.MavenExecutions;
import com.ccs.javadroid.maven.PomModel;
import com.ccs.javadroid.project.BuildSystem;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What a project's build script says about running things. */
public final class BuildScript {
    public final BuildSystem.Kind kind;
    public final Map<String, BuildTask> tasks = new LinkedHashMap<>();
    /** Run when a command names nothing. */
    public final List<String> defaults = new ArrayList<>();
    /** What {@code gradle run} and {@code mvn exec:java} start. */
    public Program run = new Program();

    public BuildScript(BuildSystem.Kind kind) { this.kind = kind; }

    public void add(BuildTask task) { tasks.put(task.name, task); }

    /** @param pom the same project's model, for the properties in it */
    public static BuildScript of(File project, PomModel pom) {
        BuildScript script = new BuildScript(BuildSystem.detect(project));
        try {
            switch (script.kind) {
                case MAVEN: MavenExecutions.read(project, pom, script); break;
                case GRADLE: GradleTasks.read(project, pom, script); break;
                case ANT: AntTargets.read(project, pom, script); break;
                default: break;
            }
        } catch (Exception unreadable) {
            // Reading the model has already failed over the same file, and said so.
            android.util.Log.w("BuildScript", "No tasks read from " + project, unreadable);
        }
        return script;
    }
}
