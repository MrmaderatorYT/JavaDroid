package com.ccs.javadroid.maven;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

/** Which libraries a project ends up with, given the POMs a repository would answer with. */
public class DependencyGraphTest {

    private final Map<String, String> repository = new HashMap<>();

    private static String dep(String coordinates, String... more) {
        String[] c = coordinates.split(":");
        return "<dependency><groupId>" + c[0] + "</groupId><artifactId>" + c[1] + "</artifactId>"
                + (c.length > 2 ? "<version>" + c[2] + "</version>" : "") + String.join("", more) + "</dependency>";
    }

    private static String deps(String... all) {
        return "<dependencies>" + String.join("", all) + "</dependencies>";
    }

    private static String managed(String... all) {
        return "<dependencyManagement>" + deps(all) + "</dependencyManagement>";
    }

    private static String parent(String coordinates) {
        return dep(coordinates).replace("dependency>", "parent>");
    }

    private void publish(String coordinates, String... content) {
        String[] c = coordinates.split(":");
        repository.put(coordinates, "<project><groupId>" + c[0] + "</groupId><artifactId>" + c[1]
                + "</artifactId><version>" + c[2] + "</version>" + String.join("", content) + "</project>");
    }

    private String resolve(String... project) throws Exception {
        return resolve(false, project);
    }

    private String resolve(boolean tests, String... project) throws Exception {
        PomModel pom = PomParser.parse(new StringReader("<project>" + String.join("", project) + "</project>"));
        return DependencyGraph.resolve(pom, tests, (g, a, v) -> {
            String xml = repository.get(g + ":" + a + ":" + v);
            try {
                return xml == null ? null : PomParser.read(new StringReader(xml));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }, null).toString();
    }

    @Test
    public void aVersionManagedByTheParent() throws Exception {
        publish("sq:http:3", parent("sq:parent:3"), deps(dep("sq:okio"), dep("sq:jsr", "<scope>provided</scope>")));
        publish("sq:parent:3", "<properties><okio.version>1.17</okio.version></properties>",
                managed(dep("sq:okio:${okio.version}")));
        assertEquals("[sq:http:3, sq:okio:1.17]", resolve(deps(dep("sq:http:3"))));
    }

    @Test
    public void aVersionFromABom() throws Exception {
        publish("j:jupiter:5", managed(dep("j:bom:5", "<type>pom</type><scope>import</scope>")), deps(dep("j:api")));
        publish("j:bom:5", managed(dep("j:api:${project.version}")));
        assertEquals("[j:jupiter:5, j:api:5]", resolve(deps(dep("j:jupiter:5"))));
        assertEquals("the project's own", "[j:api:5]",
                resolve(managed(dep("j:bom:5", "<type>pom</type><scope>import</scope>")), deps(dep("j:api"))));
    }

    @Test
    public void whatIsNotForItsUsers() throws Exception {
        publish("a:lib:1", deps(dep("a:used:1"), dep("a:optional:1", "<optional>true</optional>"),
                dep("a:test:1", "<scope>test</scope>")),
                "<build><plugins><plugin><groupId>m</groupId><artifactId>p</artifactId>"
                + deps(dep("a:plugin:1")) + "</plugin></plugins></build>",
                "<reporting><plugins/></reporting>");
        assertEquals("[a:lib:1, a:used:1]", resolve(deps(dep("a:lib:1"))));
    }

    @Test
    public void theNearestVersionWins() throws Exception {
        publish("a:one:1", deps(dep("a:two:1")));
        publish("a:two:1", deps(dep("a:deep:1")));
        assertEquals("[a:one:1, a:two:2]", resolve(deps(dep("a:one:1"), dep("a:two:2"))));
        assertEquals("[a:one:1, a:two:3]", resolve(managed(dep("a:two:3")), deps(dep("a:one:1"))));
    }

    @Test
    public void exclusionsReachAllTheWayDown() throws Exception {
        publish("a:one:1", deps(dep("a:two:1")));
        publish("a:two:1", deps(dep("a:deep:1"), dep("b:other:1")));
        assertEquals("[a:one:1, a:two:1, b:other:1]", resolve(deps(dep("a:one:1",
                "<exclusions><exclusion><groupId>a</groupId><artifactId>deep</artifactId></exclusion></exclusions>"))));
    }

    @Test
    public void testLibrariesApart() throws Exception {
        publish("j:unit:4", deps(dep("h:core:1")));
        String all = deps(dep("a:lib:1"), dep("j:unit:4", "<scope>test</scope>"));
        assertEquals("[a:lib:1]", resolve(all));
        assertEquals("[j:unit:4, h:core:1]", resolve(true, all));
    }

    @Test
    public void rangesClassifiersAndCircles() throws Exception {
        publish("a:one:1.2", deps(dep("a:two:[2.0,3.0)", "<classifier>jvm</classifier>")));
        publish("a:two:2.0", deps(dep("a:one:1.2")));
        assertEquals("[a:one:1.2, a:two:2.0:jvm]", resolve(deps(dep("a:one:[1.2]"))));
        assertEquals("nothing to download without a version", "[]", resolve(deps(dep("a:none"), dep("a:x:${no}"))));
    }

    @Test
    public void aGroupTakenFromTheParent() throws Exception {
        repository.put("g:lib:7", "<project>" + parent("g:up:7") + "<artifactId>lib</artifactId>"
                + deps(dep("${project.groupId}:core:${project.version}")) + "</project>");
        assertEquals("[g:lib:7, g:core:7]", resolve(deps(dep("g:lib:7"))));
    }
}
