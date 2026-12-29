package com.ccs.javadroid.run;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.ccs.javadroid.R;
import com.ccs.javadroid.project.BuildSystem;
import com.ccs.javadroid.tools.compilers.RunConfig;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

public class BuildPlanTest {

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private BuildScript script(String file, String text) throws Exception {
        File project = folder.newFolder();
        Files.write(new File(project, file).toPath(), text.getBytes(StandardCharsets.UTF_8));
        return BuildScript.of(project, BuildSystem.model(project).pom);
    }

    private BuildScript maven(String build) throws Exception {
        return script("pom.xml", "<project><modelVersion>4.0.0</modelVersion><groupId>a</groupId>"
                + "<artifactId>b</artifactId><version>1</version><properties><main>a.Main</main></properties>"
                + "<build>" + build + "</build></project>");
    }

    private BuildScript gradle(String text) throws Exception {
        return script("build.gradle", "plugins { id 'application' }\napplication { mainClass = 'a.Main' }\n" + text);
    }

    private static String steps(BuildScript script, String command) { return steps(script, command, false); }

    private static String steps(BuildScript script, String command, boolean javaSe) {
        BuildPlan plan = BuildPlan.of(script, command, javaSe);
        assertNull(plan.error == null ? null : plan.error.about, plan.error);
        return plan.steps.toString();
    }

    private static int error(BuildScript script, String command) {
        BuildPlan plan = BuildPlan.of(script, command, false);
        assertNotNull(command, plan.error);
        return plan.error.text;
    }

    // ── Maven ───────────────────────────────────────────────────────────────

    @Test public void mavenPhasesBringTheOnesBefore() throws Exception {
        BuildScript pom = maven("");
        assertEquals("[clean, validate, compile, test, jar]", steps(pom, "mvn clean package"));
        assertEquals("[validate, compile, test, jar, install]", steps(pom, "./mvnw -B install"));
        assertEquals("[validate, compile, jar]", steps(pom, "package -Dmaven.test.skip=true"));
        assertEquals("[validate, compile, test-compile, jar]", steps(pom, "mvn package -DskipTests"));
        assertEquals("[validate, compile, test, jar, clean, validate, compile]",
                steps(pom, "mvn package clean compile"));
    }

    @Test public void onJavaSeTestsStayOutOfTheJar() throws Exception {
        assertEquals("[validate, test, compile, jar]", steps(maven(""), "mvn package", true));
        assertEquals("[test, compile, jar]", steps(gradle(""), "gradle test jar", true));
    }

    @Test public void mavenGoalsAndProperties() throws Exception {
        BuildScript pom = maven("<plugins><plugin><artifactId>exec-maven-plugin</artifactId><configuration>"
                + "<mainClass>${main}</mainClass><arguments><argument>one</argument></arguments></configuration>"
                + "<executions><execution><id>gen</id><phase>compile</phase><goals><goal>java</goal></goals>"
                + "<configuration><mainClass>a.Gen</mainClass></configuration></execution>"
                + "<execution><id>sh</id><goals><goal>exec</goal></goals></execution></executions></plugin></plugins>");
        BuildPlan plan = BuildPlan.of(pom, "mvn exec:java -Dexec.args=\"x 'y z'\"", false);
        assertEquals("[run a.Main]", plan.steps.toString());
        assertEquals(Arrays.asList("x", "y z"), plan.steps.get(0).program.arguments);
        assertEquals(Collections.singletonList("one"), pom.run.arguments);
        assertEquals("[run b.Other]", steps(pom, "mvn exec:java -Dexec.mainClass=b.Other"));
        assertEquals("[run a.Gen]", steps(pom, "mvn org.codehaus.mojo:exec-maven-plugin:3.1.0:java@gen"));
        assertEquals("[validate, run a.Gen]", steps(pom, "mvn compile"));
        assertEquals(R.string.run_plan_unsupported, error(pom, "mvn exec:exec@sh"));
        assertEquals(R.string.run_plan_unsupported, error(pom, "mvn spring-boot:run"));
        assertEquals(R.string.maven_phase_no_deploy, error(pom, "mvn deploy"));
        assertEquals(R.string.run_plan_unknown, error(pom, "mvn pakage"));
        assertEquals(R.string.run_plan_other_tool, error(pom, "./gradlew build"));
        assertEquals("Foo#bar", BuildPlan.of(pom, "mvn test -Dtest=Foo#bar", false).tests);
    }

    @Test public void theDefaultGoalIsUsedWhenNoneIsNamed() throws Exception {
        assertEquals("[clean, validate, compile]", steps(maven("<defaultGoal>clean compile</defaultGoal>"), "mvn"));
        assertEquals(R.string.run_plan_nothing, error(maven(""), "mvn -q"));
    }

    // ── Gradle ──────────────────────────────────────────────────────────────

    @Test public void gradleTasksBringWhatTheyNeed() throws Exception {
        BuildScript build = gradle("");
        assertEquals("[clean, compile, jar, test]", steps(build, "./gradlew clean build"));
        assertEquals("[clean, compile, jar]", steps(build, "gradle clean build -x test"));
        assertEquals("[compile, jar, install]", steps(build, "publishToMavenLocal --info"));
        assertEquals("[run a.Main]", steps(build, "gradle classes run"));
        BuildPlan plan = BuildPlan.of(build, ":app:run --args='a \"b c\"' --watch", false);
        assertEquals(Arrays.asList("a", "b c"), plan.steps.get(0).program.arguments);
        assertEquals(2, plan.notes.size());
        assertEquals("a.FooTest", BuildPlan.of(build, "gradle test --tests a.FooTest", false).tests);
        assertEquals(R.string.run_plan_unknown, error(build, "gradle nothing"));
    }

    @Test public void gradleScriptsDefineTasks() throws Exception {
        BuildScript build = gradle("ext.who = 'world'\ndefaultTasks 'hello', 'jar'\n"
                + "run {\n    args 'in.txt',\n        'out.txt'\n    jvmArgs = ['-Xmx64m']\n    environment 'K', 'v'\n}\n"
                + "tasks.register('hello', JavaExec) {\n    dependsOn classes, 'prepare'\n"
                + "    classpath = sourceSets.main.runtimeClasspath\n    mainClass = 'a.Hello'\n"
                + "    args \"$who\"\n    systemProperty 'p', 'q'\n}\n"
                + "task prepare(dependsOn: 'clean')\n"
                + "task own { doLast { println 'main' ; args 'not mine' } }\n"
                + "// task gone\n");
        assertEquals(Arrays.asList("in.txt", "out.txt"), build.run.arguments);
        assertEquals(Collections.singletonList("-Xmx64m"), build.run.vmOptions);
        assertEquals("v", build.run.environment.get("K"));
        assertFalse(build.tasks.containsKey("gone"));
        BuildPlan plan = BuildPlan.of(build, "gradle", false);
        assertEquals("[clean, run a.Hello, jar]", plan.steps.toString());
        Program hello = plan.steps.get(1).program;
        assertEquals(Collections.singletonList("world"), hello.arguments);
        assertEquals(Collections.singletonList("-Dp=q"), hello.vmOptions);
        assertEquals(R.string.run_plan_unsupported, error(build, "gradle own"));
    }

    @Test public void gradleKotlinScripts() throws Exception {
        BuildScript build = script("build.gradle.kts", "plugins { application }\n"
                + "application {\n    mainClass.set(\"a.MainKt\")\n    applicationDefaultJvmArgs = listOf(\"-Xms8m\", \"-Dx=y\")\n}\n"
                + "tasks.register<JavaExec>(\"tool\") {\n    dependsOn(tasks.named(\"classes\"))\n"
                + "    mainClass.set(\"a.Tool\")\n    args(\"-v\", \"file\")\n}\n"
                + "val both by tasks.registering { dependsOn(\"tool\", tasks.jar) }\n"
                + "tasks.named<JavaExec>(\"run\") { args = listOf(\"1\") }\n");
        assertEquals(Arrays.asList("-Xms8m", "-Dx=y"), build.run.vmOptions);
        assertEquals(Collections.singletonList("1"), build.run.arguments);
        assertEquals("[run a.MainKt]", steps(build, "gradle run"));
        BuildPlan plan = BuildPlan.of(build, "both", false);
        assertEquals("[run a.Tool, jar]", plan.steps.toString());
        assertEquals(Arrays.asList("-v", "file"), plan.steps.get(0).program.arguments);
    }

    @Test public void circlesAreReported() throws Exception {
        assertEquals(R.string.run_plan_circle, error(gradle("task a(dependsOn: 'b')\ntask b(dependsOn: 'a')\n"), "a"));
        assertEquals(R.string.run_plan_circle, error(ant("<target name='a' depends='b'/><target name='b' depends='a'/>"), "ant a"));
    }

    // ── Ant ─────────────────────────────────────────────────────────────────

    private BuildScript ant(String targets) throws Exception {
        return script("build.xml", "<project name='p' default='all'><property name='cls' value='a.Main'/>"
                + targets + "</project>");
    }

    @Test public void antTargets() throws Exception {
        BuildScript build = ant("<target name='clean'><delete dir='build'/></target>"
                + "<target name='compile' depends='clean'><mkdir dir='build'/><javac srcdir='src' destdir='build'/></target>"
                + "<target name='run' depends='compile'><java classname='${cls}' fork='true'><arg line='a b'/>"
                + "<jvmarg value='-Xmx9m'/><env key='E' value='1'/></java></target>"
                + "<target name='all' depends='clean,compile,run'><copy todir='x'/></target>");
        BuildPlan plan = BuildPlan.of(build, "ant", false);
        assertEquals("[clean, run a.Main]", plan.steps.toString());
        assertEquals(R.string.run_plan_part_skipped, plan.notes.get(0).text);
        Program program = plan.steps.get(1).program;
        assertEquals(Arrays.asList("a", "b"), program.arguments);
        assertEquals(Collections.singletonList("-Xmx9m"), program.vmOptions);
        assertEquals("1", program.environment.get("E"));
        assertEquals("[validate, compile, test, jar]", steps(build, "ant jar"));
    }

    // ── The rest ────────────────────────────────────────────────────────────

    @Test public void aProgramAfterItsCommands() throws Exception {
        Program program = new Program();
        program.mainClass = "a.B";
        BuildPlan plan = BuildPlan.of(gradle(""), "clean classes", program, false);
        assertEquals("[clean, run a.B]", plan.steps.toString());
        assertEquals(1, plan.debugged());
        assertEquals(-1, BuildPlan.of(gradle(""), "jar", false).debugged());
        assertEquals("[compile, test]", BuildPlan.tests(gradle(""), "a.T", false).steps.toString());
        assertEquals("[test]", BuildPlan.tests(gradle(""), "a.T", true).steps.toString());
    }

    @Test public void testsAreNamedAsBuildToolsNameThem() {
        assertTrue(RunConfig.isWanted("a.b.FooTest", null));
        assertTrue(RunConfig.isWanted("a.b.FooTest", "FooTest"));
        assertTrue(RunConfig.isWanted("a.b.FooTest", "a.b.FooTest.method"));
        assertTrue(RunConfig.isWanted("a.b.FooTest", "FooTest#method"));
        assertTrue(RunConfig.isWanted("a.b.FooTest", "Bar,*oTest"));
        assertTrue(RunConfig.isWanted("a.b.FooTest", "a.b.*"));
        assertFalse(RunConfig.isWanted("a.b.FooTest", "Foo"));
        assertFalse(RunConfig.isWanted("a.b.FooTest", "c.FooTest"));
    }

    @Test public void configurationsAreKept() throws Exception {
        File file = new File(folder.newFolder(), ".javadroid/run.json");
        RunConfigurations all = new RunConfigurations(file);
        RunConfiguration current = new RunConfiguration(RunConfiguration.Kind.CURRENT, "");
        current.arguments = "old";
        all.read(current);
        RunConfiguration build = new RunConfiguration(RunConfiguration.Kind.COMMAND, "Збірка");
        build.command = "mvn clean package";
        build.pauseOnExceptions = false;
        all.all.add(build);
        all.select(build);
        all.save();

        RunConfigurations again = new RunConfigurations(file);
        again.read(new RunConfiguration(RunConfiguration.Kind.CURRENT, ""));
        assertEquals(2, again.all.size());
        assertEquals("old", again.all.get(0).arguments);
        assertEquals("Збірка", again.selected().name);
        assertEquals("mvn clean package", again.selected().command);
        assertFalse(again.selected().pauseOnExceptions);
        again.remove(again.selected());
        assertEquals(RunConfiguration.Kind.CURRENT, again.selected().kind);

        Files.write(file.toPath(), "{broken".getBytes(StandardCharsets.UTF_8));
        RunConfigurations broken = new RunConfigurations(file);
        broken.read(current);
        assertEquals("old", broken.selected().arguments);
    }
}
