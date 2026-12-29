package com.ccs.javadroid.ant;

import com.ccs.javadroid.maven.PomModel;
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
import java.util.Locale;

/** The targets of a {@code build.xml}, as far as the builder on the device can carry them out. */
public final class AntTargets {

    private AntTargets() {}

    public static void read(File project, PomModel pom, BuildScript into) throws IOException {
        Element root = XmlFiles.read(AntPaths.buildFile(project)).getDocumentElement();
        if (!root.getAttribute("default").isEmpty()) into.defaults.add(root.getAttribute("default").trim());
        for (Element target : XmlFiles.children(root)) {
            if (!"target".equals(target.getTagName()) || target.getAttribute("name").isEmpty()) continue;
            BuildTask task = new BuildTask(target.getAttribute("name").trim());
            for (String name : target.getAttribute("depends").split(",")) {
                if (!name.trim().isEmpty()) task.dependsOn.add(name.trim());
            }
            for (Element work : XmlFiles.children(target)) read(work, pom, task);
            into.add(task);
        }
    }

    private static void read(Element work, PomModel pom, BuildTask task) {
        switch (work.getTagName()) {
            case "javac":
                boolean tests = (work.getAttribute("srcdir") + work.getAttribute("destdir"))
                        .toLowerCase(Locale.ROOT).contains("test");
                task.steps.add(new BuildStep(tests ? BuildStep.Action.TEST_COMPILE : BuildStep.Action.COMPILE));
                break;
            case "jar":
                task.steps.add(new BuildStep(BuildStep.Action.PACKAGE));
                break;
            case "junit":
            case "junitlauncher":
                task.steps.add(new BuildStep(BuildStep.Action.TEST));
                break;
            case "java":
                task.steps.add(new BuildStep(BuildStep.Action.RUN, program(work, pom)));
                break;
            case "delete":
                // Only what is built can be cleaned here, and that is all of it.
                if (!work.getAttribute("dir").isEmpty()) {
                    if (task.steps.isEmpty()) task.steps.add(new BuildStep(BuildStep.Action.CLEAN));
                } else {
                    task.beyond.add("<delete>");
                }
                break;
            case "mkdir":
            case "echo":
            case "property":
            case "path":
            case "tstamp":
            case "description":
                break;
            default:
                task.beyond.add("<" + work.getTagName() + ">");
        }
    }

    private static Program program(Element java, PomModel pom) {
        Program program = new Program();
        String main = value(java, "classname", pom);
        program.mainClass = main.isEmpty() ? null : main;
        for (Element e : XmlFiles.children(java)) {
            switch (e.getTagName()) {
                case "arg":
                case "jvmarg":
                    java.util.List<String> to = "arg".equals(e.getTagName()) ? program.arguments : program.vmOptions;
                    if (e.hasAttribute("line")) Collections.addAll(to, RunConfig.parseArgs(value(e, "line", pom)));
                    else to.add(value(e, "value", pom));
                    break;
                case "sysproperty":
                    program.vmOptions.add("-D" + value(e, "key", pom) + "=" + value(e, "value", pom));
                    break;
                case "env":
                    program.environment.put(value(e, "key", pom), value(e, "value", pom));
                    break;
                default:
                    break;
            }
        }
        return program;
    }

    private static String value(Element e, String attribute, PomModel pom) {
        return AntBuildParser.expand(e.getAttribute(attribute).trim(), pom.properties);
    }
}
