package com.ccs.javadroid.maven;

import com.ccs.javadroid.run.BuildScript;
import com.ccs.javadroid.run.BuildStep;
import com.ccs.javadroid.run.BuildTask;
import com.ccs.javadroid.run.Program;
import com.ccs.javadroid.tools.compilers.RunConfig;
import com.ccs.javadroid.util.XmlFiles;

import org.w3c.dom.Element;

import java.io.File;
import java.io.IOException;
import java.util.Collections;

/** The programs a pom starts through the exec plugin, and its default goal. */
public final class MavenExecutions {

    private MavenExecutions() {}

    public static void read(File project, PomModel pom, BuildScript into) throws IOException {
        Element build = XmlFiles.child(XmlFiles.read(MavenPaths.pomFile(project)).getDocumentElement(), "build");
        String defaults = XmlFiles.text(build, "defaultGoal");
        if (defaults != null) Collections.addAll(into.defaults, defaults.split("\\s+"));
        for (Element plugin : XmlFiles.children(XmlFiles.child(build, "plugins"))) {
            if (!"exec-maven-plugin".equals(XmlFiles.text(plugin, "artifactId"))) continue;
            configure(into.run, XmlFiles.child(plugin, "configuration"), pom);
            for (Element execution : XmlFiles.children(XmlFiles.child(plugin, "executions"))) {
                for (Element goal : XmlFiles.children(XmlFiles.child(execution, "goals"))) {
                    String name = goal.getTextContent().trim();
                    String id = XmlFiles.text(execution, "id");
                    BuildTask task = new BuildTask("exec:" + name + "@" + (id == null ? "default" : id));
                    task.phase = XmlFiles.text(execution, "phase");
                    if ("java".equals(name)) {
                        Program program = into.run.copy();
                        configure(program, XmlFiles.child(execution, "configuration"), pom);
                        task.steps.add(new BuildStep(BuildStep.Action.RUN, program));
                    } else {
                        task.beyond.add("exec:" + name);
                    }
                    into.add(task);
                }
            }
        }
    }

    private static void configure(Program program, Element configuration, PomModel pom) {
        String main = XmlFiles.text(configuration, "mainClass");
        if (main != null) program.mainClass = pom.resolveProperty(main);
        Element arguments = XmlFiles.child(configuration, "arguments");
        if (arguments != null) {
            program.arguments.clear();
            for (Element a : XmlFiles.children(arguments)) {
                program.arguments.add(pom.resolveProperty(a.getTextContent().trim()));
            }
        }
        String line = XmlFiles.text(configuration, "commandlineArgs");
        if (line != null) {
            program.arguments.clear();
            Collections.addAll(program.arguments, RunConfig.parseArgs(pom.resolveProperty(line)));
        }
        for (Element property : XmlFiles.children(XmlFiles.child(configuration, "systemProperties"))) {
            String key = XmlFiles.text(property, "key");
            String value = XmlFiles.text(property, "value");
            if (key != null) program.vmOptions.add("-D" + key + "=" + (value == null ? "" : pom.resolveProperty(value)));
        }
        for (Element variable : XmlFiles.children(XmlFiles.child(configuration, "environmentVariables"))) {
            program.environment.put(variable.getTagName(), pom.resolveProperty(variable.getTextContent().trim()));
        }
    }
}
