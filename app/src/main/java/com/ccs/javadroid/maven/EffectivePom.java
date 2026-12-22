package com.ccs.javadroid.maven;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A POM together with everything it takes from its parents and from the BOMs it
 * imports.
 *
 * <p>A published POM is rarely complete on its own. OkHttp, for one, names okio
 * without a version, and the version is in {@code dependencyManagement} of its
 * parent. Read alone, such a POM loses the dependency.</p>
 */
final class EffectivePom {

    /** Chains are short; this only stops a cycle from spinning. */
    private static final int MAX_PARENTS = 10;
    private static final int MAX_IMPORTS = 5;

    /** Where the POMs of parents, BOMs and libraries come from. */
    interface Source {
        /** The POM as written, nothing substituted; null when it cannot be had. */
        PomModel find(String groupId, String artifactId, String version);
    }

    final String packaging;
    /** Everything the library uses, with version and scope filled in from what is managed. */
    final List<PomModel.MavenDependency> dependencies = new ArrayList<>();
    /** What {@code dependencyManagement} says, by {@link #key}; the nearest POM's word first. */
    final Map<String, PomModel.MavenDependency> managed = new LinkedHashMap<>();

    static EffectivePom of(PomModel pom, Source source) {
        return new EffectivePom(pom, source, 0, new HashSet<>());
    }

    private EffectivePom(PomModel pom, Source source, int imports, Set<String> importing) {
        packaging = pom.packaging;
        List<PomModel> chain = withParents(pom, source);
        PomModel names = new PomModel();
        names.groupId = null;
        names.version = null;
        names.artifactId = pom.artifactId;
        names.parentGroupId = pom.parentGroupId;
        names.parentArtifactId = pom.parentArtifactId;
        names.parentVersion = pom.parentVersion;
        for (PomModel m : chain) {
            // One it leaves out is that of its parent, which it has to name in full.
            if (names.groupId == null) names.groupId = m.groupId != null ? m.groupId : m.parentGroupId;
            if (names.version == null) names.version = m.version != null ? m.version : m.parentVersion;
            Map<String, String> own = new HashMap<>(m.properties);
            for (PomModel.MavenProfile profile : m.activeProfiles()) own.putAll(profile.properties);
            for (Map.Entry<String, String> e : own.entrySet()) names.properties.putIfAbsent(e.getKey(), e.getValue());
        }

        List<PomModel.MavenDependency> boms = new ArrayList<>();
        for (PomModel m : chain) {
            for (PomModel.MavenDependency d : m.dependencyManagement) {
                PomModel.MavenDependency r = resolved(d, names);
                if ("import".equalsIgnoreCase(r.scope)) boms.add(r);
                else managed.putIfAbsent(key(r), r);
            }
        }
        for (PomModel.MavenDependency bom : boms) {
            String id = bom.key() + ":" + bom.version;
            if (bom.version == null || imports >= MAX_IMPORTS || !importing.add(id)) continue;
            PomModel found = source.find(bom.groupId, bom.artifactId, bom.version);
            if (found != null) {
                EffectivePom effective = new EffectivePom(found, source, imports + 1, importing);
                for (Map.Entry<String, PomModel.MavenDependency> e : effective.managed.entrySet()) {
                    managed.putIfAbsent(e.getKey(), e.getValue());
                }
            }
            importing.remove(id);
        }

        Set<String> seen = new HashSet<>();
        for (PomModel m : chain) {
            List<PomModel.MavenDependency> own = new ArrayList<>(m.dependencies);
            for (PomModel.MavenProfile profile : m.activeProfiles()) own.addAll(profile.dependencies);
            for (PomModel.MavenDependency d : own) {
                PomModel.MavenDependency r = resolved(d, names);
                if (!seen.add(key(r))) continue;
                PomModel.MavenDependency says = managed.get(key(r));
                if (says != null) {
                    if (r.version == null || r.version.isEmpty()) r.version = says.version;
                    if (r.scope == null || r.scope.isEmpty()) r.scope = says.scope;
                    r.exclusions.addAll(says.exclusions);
                }
                dependencies.add(r);
            }
        }
    }

    private static List<PomModel> withParents(PomModel pom, Source source) {
        List<PomModel> chain = new ArrayList<>();
        PomModel at = pom;
        while (at != null && chain.size() < MAX_PARENTS) {
            chain.add(at);
            at = at.parentGroupId == null || at.parentArtifactId == null || at.parentVersion == null ? null
                    : source.find(at.parentGroupId, at.parentArtifactId, at.parentVersion);
        }
        return chain;
    }

    /** A copy with the placeholders replaced: the original may belong to the project. */
    private static PomModel.MavenDependency resolved(PomModel.MavenDependency d, PomModel names) {
        PomModel.MavenDependency r = new PomModel.MavenDependency();
        r.groupId = names.resolveProperty(d.groupId);
        r.artifactId = names.resolveProperty(d.artifactId);
        r.version = pinned(names.resolveProperty(d.version));
        r.scope = names.resolveProperty(d.scope);
        r.classifier = names.resolveProperty(d.classifier);
        r.type = names.resolveProperty(d.type);
        r.optional = d.optional;
        r.exclusions.addAll(d.exclusions);
        return r;
    }

    /** {@code [1.2]} and {@code [1.2,2.0)} are ranges; the version they name first is one that fits. */
    static String pinned(String version) {
        if (version == null || version.isEmpty() || "[(".indexOf(version.charAt(0)) < 0) return version;
        for (String bound : version.split("[\\[\\](),]")) {
            if (!bound.trim().isEmpty()) return bound.trim();
        }
        return version;
    }

    static String key(PomModel.MavenDependency d) {
        return d.classifier == null || d.classifier.isEmpty() ? d.key() : d.key() + ":" + d.classifier;
    }
}
