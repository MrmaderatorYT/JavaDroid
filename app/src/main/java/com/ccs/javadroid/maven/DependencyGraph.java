package com.ccs.javadroid.maven;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds every library a project needs, those its libraries need included.
 *
 * <p>The tree is read level by level, so where two versions of a library are
 * asked for the one closer to the project wins, as in Maven. What the project
 * itself names is on the first level and always wins.</p>
 */
final class DependencyGraph {

    private static final int MAX_DEPTH = 12;

    /** One library to put on the class path. */
    static final class Library {
        final String groupId;
        final String artifactId;
        final String version;
        final String classifier;
        /** False for one that only lists others and has no jar. */
        final boolean hasJar;

        Library(PomModel.MavenDependency d, boolean hasJar) {
            groupId = d.groupId;
            artifactId = d.artifactId;
            version = d.version;
            classifier = d.classifier == null || d.classifier.isEmpty() ? null : d.classifier;
            this.hasJar = hasJar;
        }

        @Override
        public String toString() {
            return groupId + ":" + artifactId + ":" + version + (classifier == null ? "" : ":" + classifier);
        }
    }

    private static final class Node {
        final PomModel.MavenDependency dependency;
        /** Its own exclusions and those of everything it was reached through. */
        final List<PomModel.MavenDependency> exclusions;

        Node(PomModel.MavenDependency dependency, List<PomModel.MavenDependency> inherited) {
            this.dependency = dependency;
            exclusions = new ArrayList<>(inherited);
            exclusions.addAll(dependency.exclusions);
        }
    }

    private DependencyGraph() {}

    /** @param testOnly what the project uses in tests alone, instead of what it is built with */
    static List<Library> resolve(PomModel project, boolean testOnly, EffectivePom.Source source,
                                 MavenDependencyResolver.Log log) {
        EffectivePom root = EffectivePom.of(project, source);
        List<Node> level = new ArrayList<>();
        for (PomModel.MavenDependency d : root.dependencies) {
            boolean test = d.scope != null && "test".equalsIgnoreCase(d.scope.trim());
            if (testOnly ? test : d.isForCompile()) level.add(new Node(d, new ArrayList<>()));
        }

        List<Library> found = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        for (int depth = 0; depth < MAX_DEPTH && !level.isEmpty(); depth++) {
            List<Node> next = new ArrayList<>();
            for (Node node : level) {
                PomModel.MavenDependency d = node.dependency;
                PomModel.MavenDependency says = depth == 0 ? null : root.managed.get(EffectivePom.key(d));
                if (says != null && says.version != null) d.version = says.version;
                if (!visited.add(EffectivePom.key(d))) continue;
                if (d.version == null || d.version.isEmpty() || d.version.contains("${")) {
                    log(log, "Skip (no version): " + d.key() + (d.version == null ? "" : ":" + d.version));
                    continue;
                }
                log(log, "Resolving: " + d.key() + ":" + d.version);
                PomModel pom = source.find(d.groupId, d.artifactId, d.version);
                EffectivePom effective = pom == null ? null : EffectivePom.of(pom, source);
                boolean listOnly = "pom".equalsIgnoreCase(d.type)
                        || effective != null && "pom".equalsIgnoreCase(effective.packaging);
                found.add(new Library(d, !listOnly));
                if (effective == null) continue;
                for (PomModel.MavenDependency t : effective.dependencies) {
                    // An optional one is for the library's own use; whoever needs it asks for it.
                    if (t.isForCompile() && !t.optional && !excluded(t, node.exclusions)) {
                        next.add(new Node(t, node.exclusions));
                    }
                }
            }
            level = next;
        }
        return found;
    }

    private static boolean excluded(PomModel.MavenDependency d, List<PomModel.MavenDependency> exclusions) {
        for (PomModel.MavenDependency ex : exclusions) {
            if (matches(ex.groupId, d.groupId) && matches(ex.artifactId, d.artifactId)) return true;
        }
        return false;
    }

    private static boolean matches(String pattern, String value) {
        return pattern == null || "*".equals(pattern) || pattern.equals(value);
    }

    private static void log(MavenDependencyResolver.Log log, String line) {
        if (log != null) log.onLine(line);
    }
}
