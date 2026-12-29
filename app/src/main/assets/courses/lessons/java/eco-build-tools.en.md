# Maven and Gradle

Let us count how much manual work we have piled up by now. Find the library you need on the internet. Download its JAR. Discover that it needs three more itself. Download those too. Compile your classes with the right classpath. Copy the resources. Compile and run the tests, but with a different classpath this time. Put together a JAR with a manifest. And then explain all of this to a new colleague, who should preferably end up with *the same* file.

You could write a shell script, and that is what people once did. Every project had its own, and each broke in its own way. A **build tool** replaces them with two agreements: a project is described in a file, and anyone can build it with one command. In the Java world the two most widespread systems of this kind are Maven and Gradle. Their languages differ but the ideas are shared, so we start with the ideas.

## The address of a library

To ask for a library, you have to name it precisely. The name consists of three parts, called its **coordinates**:

```text
com.google.code.gson : gson : 2.11.0
      group          artifact  version
 (who released it)    (what)   (which one)
```

Coordinates are an address again, like the class name in the previous lessons. The store (a **repository**) is laid out as a tree of folders, and the path in it is put together mechanically:

```java run
import java.util.*;

public class Main {
    record Coordinates(String group, String artifact, String version) {
        static Coordinates parse(String text) {
            String[] p = text.split(":");
            if (p.length != 3) {
                throw new IllegalArgumentException(text);
            }
            return new Coordinates(p[0], p[1], p[2]);
        }

        String path() {
            return group.replace('.', '/') + "/" + artifact + "/"
                    + version + "/" + artifact + "-" + version + ".jar";
        }
    }

    public static void main(String[] args) {
        var gson = Coordinates.parse(
                "com.google.code.gson:gson:2.11.0");
        System.out.println(gson.path());
    }
}
```
```output
com/google/code/gson/gson/2.11.0/gson-2.11.0.jar
```

Put `https://repo1.maven.org/maven2/` in front, and a browser will download exactly that file. This is the address of **Maven Central**, the main public repository, used by both Maven and Gradle. What has been downloaded settles in a local cache (for Maven it is `~/.m2/repository`), so the second time no network is needed.

A published version never changes: `gson-2.11.0.jar` will be the same tomorrow as it is today. The exception is versions with the tail `-SNAPSHOT`, which marks "work in progress" and can change every day. They have no place in a finished product.

## One project, two descriptions

Here is a project through the eyes of Maven, the file `pom.xml`:

```text
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>

  <!-- who we are: coordinates too -->
  <groupId>ua.clinic</groupId>
  <artifactId>registry</artifactId>
  <version>1.0.0</version>

  <properties>
    <maven.compiler.release>21</maven.compiler.release>
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
  </properties>

  <dependencies>
    <dependency>
      <groupId>com.google.code.gson</groupId>
      <artifactId>gson</artifactId>
      <version>2.11.0</version>
    </dependency>
    <dependency>
      <groupId>org.junit.jupiter</groupId>
      <artifactId>junit-jupiter</artifactId>
      <version>5.11.4</version>
      <scope>test</scope>
    </dependency>
  </dependencies>
</project>
```

And here is the same project through the eyes of Gradle, the file `build.gradle`:

```text
plugins {
    id 'java'                // teaches it to build a Java project
    id 'application'         // and to run it
}

group = 'ua.clinic'
version = '1.0.0'

repositories {
    mavenCentral()           // where to look for libraries
}

dependencies {
    implementation 'com.google.code.gson:gson:2.11.0'
    testImplementation 'org.junit.jupiter:junit-jupiter:5.11.4'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(21) }
}

application { mainClass = 'ua.clinic.Main' }

test { useJUnitPlatform() }
```

The difference is visible at first glance. `pom.xml` is *data*: it describes what the project is, and Maven itself knows how to build it. `build.gradle` is a *program* in the Groovy language (or Kotlin, in which case the file is called `build.gradle.kts`): it is executed, and you can write conditions and loops in it. The first is harder to break, the second is easier to adapt to unusual needs. Android apps are built with Gradle precisely because they need that flexibility.

Why are both descriptions so short, and why does neither say where the source code is? Because of a convention that Maven introduced and Gradle adopted:

```text
src/main/java        your code
src/main/resources   files that will go into the JAR
src/test/java        tests
src/test/resources   files for the tests
target/  or build/   everything generated; delete at will
```

Put your files where everyone does, and there is nothing to configure. The principle is called just that: *convention over configuration*.

## From text to archive

Maven leads a project through a fixed chain of **phases**. Ask for one and you get all the preceding ones too. Here are the main ones:

| Phase | What happens |
|---|---|
| `validate` | is the description itself correct |
| `compile` | compiling `src/main/java` |
| `test` | compiling and running the tests |
| `package` | putting the JAR together in `target/` |
| `verify` | extra checks, such as integration tests |
| `install` | a copy in the local repository for your other projects to see |
| `deploy` | publishing to a shared repository |

That is why `mvn package` will not produce an archive while the tests are red: they come earlier in the chain. (You can get round them only on purpose, with the flag `-DskipTests`.) And `mvn clean` belongs to a separate lifecycle and simply deletes `target/`.

Instead of a chain, Gradle has a **graph of tasks**. `gradle build` depends on `test` and `jar`, `test` on `compileTestJava`, and so on. Before running a task, Gradle compares its inputs and outputs with last time, and if nothing has changed, it skips the task and marks it `UP-TO-DATE`. The idea fits into half a page of code:

```java run
import java.util.*;
import java.util.function.*;

public class Main {
    static final Map<String, Integer> lastInput = new HashMap<>();
    static final Map<String, String> files = new HashMap<>();

    static void task(String name, List<String> inputs,
                     String output, UnaryOperator<String> work) {
        StringBuilder in = new StringBuilder();
        for (String file : inputs) in.append(files.get(file));
        int hash = in.toString().hashCode();
        if (Objects.equals(lastInput.put(name, hash), hash)) {
            System.out.println("  " + name + " UP-TO-DATE");
            return;
        }
        files.put(output, work.apply(in.toString()));
        System.out.println("  " + name);
    }

    static void build(String why) {
        System.out.println(why);
        task("compile", List.of("Main.java"), "Main.class",
                s -> "bytecode(" + s.strip() + ")");
        task("jar", List.of("Main.class", "logo.png"), "app.jar",
                s -> "archive(" + s + ")");
    }

    public static void main(String[] args) {
        files.put("Main.java", "code");
        files.put("logo.png", "picture");
        build("first build");
        build("nothing changed");
        files.put("logo.png", "new picture");
        build("new picture");
        files.put("Main.java", "code   ");
        build("extra spaces in the code");
    }
}
```
```output
first build
  compile
  jar
nothing changed
  compile UP-TO-DATE
  jar UP-TO-DATE
new picture
  compile UP-TO-DATE
  jar
extra spaces in the code
  compile
  jar UP-TO-DATE
```

The last case is the most interesting. The compilation had to be repeated, but its *result* did not change, so for `jar` nothing new had happened. The real Gradle, of course, takes not a 32-bit `hashCode` but a much longer hash of the file contents, yet it thinks the same way.

## Dependencies of dependencies

You ask for one library, and it needs three more. Next to the JAR in the repository lies its POM, which lists *its* dependencies. The tool reads it, moves on, and so on to the end. Such dependencies are called **transitive**. A tree of five entries in your file easily grows to a hundred archives.

And here JAR hell returns. The same library occurs in the tree twice, with different versions, while only one may get onto the classpath:

```text
registry
├── reports 1.0
│   └── text-utils 1.4
├── mail 3.2
│   └── smtp 2.0
│       └── text-utils 2.1
└── gson 2.11.0
```

Maven and Gradle solve this *differently*. Maven takes the version **nearer the root** of the tree, and at equal depth the one that comes first. Gradle takes the **newest**. Let us write both:

```java run
import java.util.*;

public class Main {
    record Dep(String name, String version) { }

    static final Map<String, List<Dep>> REPO = Map.of(
        "registry:1.0", List.of(new Dep("reports", "1.0"),
                                new Dep("mail", "3.2")),
        "reports:1.0", List.of(new Dep("text", "1.4")),
        "mail:3.2", List.of(new Dep("smtp", "2.0")),
        "smtp:2.0", List.of(new Dep("text", "2.1")));

    static List<Dep> needs(Dep d) {
        return REPO.getOrDefault(d.name() + ":" + d.version(),
                List.of());
    }

    /** Breadth-first: whoever turns up earlier is nearer. */
    static Map<String, String> maven(Dep root) {
        Map<String, String> chosen = new TreeMap<>();
        Queue<Dep> queue = new ArrayDeque<>(needs(root));
        while (!queue.isEmpty()) {
            Dep d = queue.remove();
            if (chosen.putIfAbsent(d.name(), d.version()) == null) {
                queue.addAll(needs(d));
            }
        }
        return chosen;
    }

    /** A newer version pushes out an older one. */
    static Map<String, String> gradle(Dep root) {
        Map<String, String> chosen = new TreeMap<>();
        Queue<Dep> queue = new ArrayDeque<>(needs(root));
        while (!queue.isEmpty()) {
            Dep d = queue.remove();
            String old = chosen.get(d.name());
            if (old == null || d.version().compareTo(old) > 0) {
                chosen.put(d.name(), d.version());
                queue.addAll(needs(d));
            }
        }
        return chosen;
    }

    public static void main(String[] args) {
        Dep root = new Dep("registry", "1.0");
        System.out.println("Maven:  " + maven(root));
        System.out.println("Gradle: " + gradle(root));
    }
}
```
```output
Maven:  {mail=3.2, reports=1.0, smtp=2.0, text=1.4}
Gradle: {mail=3.2, reports=1.0, smtp=2.0, text=2.1}
```

These are simplified models. The real Gradle, for instance, will also remove the dependencies that the rejected version had pulled in. But they show the choice of version correctly.

Both rules are sometimes wrong. Maven gave us `text` 1.4, although `smtp` was built for 2.1 and may fail with a `NoSuchMethodError`. Gradle gave us 2.1, while `reports` may have been using something that was removed in version two. No algorithm knows whether versions are really compatible; only people and tests can tell.

To find out who pulled in what, use `mvn dependency:tree` and `gradle dependencies`. Once you have decided which version is right, say so directly:

- list the library among your own dependencies: your own description is nearest the root, and Maven will obey it;
- cut the unwanted part out of someone else's tree: `<exclusion>` in Maven, `exclude` in Gradle;
- pin the versions in one place: `<dependencyManagement>` or `constraints`.

### BOM: a set whose parts fit together

Large libraries consist of a dozen archives that must all have the same version. To spare you from keeping track of a dozen numbers, their authors publish a **BOM** (*bill of materials*), a file with nothing but versions in it. You include it once and then write the dependencies without versions:

```text
dependencies {
    testImplementation platform('org.junit:junit-bom:5.11.4')
    testImplementation 'org.junit.jupiter:junit-jupiter'
    testImplementation 'org.junit.jupiter:junit-jupiter-params'
}
```

:::quiz
`pom.xml` directly lists `text-utils:1.4`. The library `mail` pulls in `text-utils:2.1`. What ends up on the classpath?
- [ ] Both versions, each for its own consumer
- [ ] 2.1, because it is newer
- [x] 1.4
- [ ] The build fails because of a version conflict
! Maven looks at the distance from the root, and nothing is nearer than the project itself. Two versions of one class cannot coexist on the classpath, and Maven will not fail over a conflict of its own accord. This, by the way, is how you can accidentally *lower* a version that a library needs and get an error at run time.
:::

## Who needs this dependency

JUnit is needed by the tests and not at all by the finished program. A database driver is needed at run time, yet you never mention its classes in your code. To tell these apart, every dependency is given a **scope**, which Gradle calls a configuration:

| When it is needed | Maven | Gradle |
|---|---|---|
| always | `compile` | `implementation` or `api` |
| only for compilation | `provided` | `compileOnly` |
| only at run time | `runtime` | `runtimeOnly` |
| only in tests | `test` | `testImplementation` |

`provided` means "the environment will supply it": this is how you include the API of a server your program will live inside.

In Gradle the difference between `implementation` and `api` is whether *your* users can see the library. `implementation` hides it: if Gson is an internal matter of your module, whoever depends on you cannot accidentally lean on it. `api` passes it on. A familiar thought: these are `requires` and `requires transitive` from the lesson on modules.

## Numbers that promise something

Most libraries follow **semantic versioning** (SemVer): `MAJOR.MINOR.PATCH`. The last number grows when a bug is fixed, the middle one when something is added without breaking the old, the first when compatibility is broken. So going from 2.3.1 to 2.4.0 should be uneventful, while going from 2.x to 3.0 requires reading the release notes. This is a human promise, not a guarantee, but a useful one.

Also, versions are neither strings nor fractions. In the Gradle example above I cheated and compared them as strings. Here is how that ends:

```java run
System.out.println("2.10.0".compareTo("2.9.0") > 0);

List<String> versions = new ArrayList<>(
        List.of("2.9.0", "2.10.0", "2.1.0"));
Collections.sort(versions);
System.out.println(versions);
```
```output
false
[2.1.0, 2.10.0, 2.9.0]
```

Strings are compared character by character, and `'1'` is less than `'9'`. In reality 2.10 came out after 2.9. You can fix this yourself in the exercise.

## The same for everyone

"It builds on my machine" is a diagnosis, not an argument. For the same source to give everyone the same result, pin down everything that can differ.

**The tool itself.** Gradle 7 and Gradle 9 do not understand quite the same scripts. So a **wrapper** is put into the project: a small script `gradlew` (in Maven, `mvnw`), a tiny downloader JAR and a file that records the version:

```text
# gradle/wrapper/gradle-wrapper.properties
distributionUrl=https\://services.gradle.org/\
                distributions/gradle-8.14-bin.zip
```

A person runs `./gradlew build` with only Java installed and no Gradle at all, and the script downloads the right one by itself. The wrapper must be kept in Git together with the code. `target/`, `build/` and `.gradle/`, on the other hand, must not.

**Library versions.** Entries like `2.+` or `latest.release` mean "whatever turns up today", and last week's build can never be repeated. Write exact numbers.

**Time and order.** Even with identical classes, two archives can differ. Let us prove it:

```java run
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.*;

public class Main {
    static byte[] pack(long time, String... names) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes)) {
            for (String name : names) {
                JarEntry entry = new JarEntry(name);
                entry.setTime(time);
                jar.putNextEntry(entry);
                jar.write(("contents of " + name).getBytes("UTF-8"));
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    static boolean same(byte[] a, byte[] b) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        return Arrays.equals(sha.digest(a), sha.digest(b));
    }

    public static void main(String[] args) throws Exception {
        long monday = 1_699_900_000_000L;
        long tuesday = monday + 86_400_000;
        byte[] first = pack(monday, "A.class", "B.class");

        System.out.println("different day:   "
                + same(first, pack(tuesday, "A.class", "B.class")));
        System.out.println("different order: "
                + same(first, pack(monday, "B.class", "A.class")));
        System.out.println("all the same:    "
                + same(first, pack(monday, "A.class", "B.class")));
    }
}
```
```output
different day:   false
different order: false
all the same:    true
```

Every entry in an archive has a modification time, and that is enough for the hash to come out different. A build that gives the same file down to the last bit is called a **reproducible build**. To get one, the time of the entries is fixed (Maven has the property `project.build.outputTimestamp`) and the files are sorted. Why be so fussy? Because only then can an outsider build your program themselves, compare the hash and make sure that nothing was slipped into the published archive.

> [!WARNING]
> Every dependency is someone else's code that runs with the rights of your program, and someone else's plugin also runs during the build. Check the name letter by letter: attackers publish similar names in the hope of a typo. Update in good time: the lists of known vulnerabilities are public, and defenders are not the only ones reading them. And ask yourself whether one five-line method is worth a whole library.

## And in JavaDroid

Neither Maven nor Gradle runs in full on a phone, so JavaDroid reads their descriptions itself. When you create a Java project you choose one of the two formats. The app then parses `pom.xml` or `build.gradle`, builds the dependency tree by Maven's rule ("the nearest wins"), downloads the archives from Maven Central, checks their SHA-1 hashes and hands everything to the compiler. The phases `compile`, `test`, `package`, `install` and `clean` work.

The limit is where a Gradle script becomes a real program. JavaDroid understands dependencies, variables and the version catalogue `libs.versions.toml`, but it does not run arbitrary plugins or custom tasks, and it has no use for the wrapper. A project with an ordinary description can be started on a phone and continued on a computer without changing a single file.

:::quiz
A team declared a dependency as `ua.lib:charts:1.+`. On Monday the build worked, on Wednesday it failed, although nothing had changed in Git. What happened?
- [ ] The local cache got corrupted, `~/.gradle` has to be deleted
- [x] A new 1.x version came out, and the build picked it up
- [ ] Gradle compared the versions as strings and took an older one
- [ ] A transitive dependency turned out to be nearer the root
! `1.+` means "the newest of the first line", and the answer to that question depends on the day. SemVer's promise of compatibility is made by people, and people make mistakes. An exact version, `1.4.2`, would have made the update a deliberate change, visible in the Git history.
:::

:::exercise Versions for grown-ups
Write a method `compare(String a, String b)` that compares versions and returns a negative number, zero or a positive one.

The rules: a version is numbers separated by dots, which may be followed by a tail after a hyphen, for example `2.1.0-rc1`. The numbers are compared *as numbers* from left to right, and a missing number counts as zero (`1.2` equals `1.2.0`). If all the numbers are equal, a version with a tail is smaller than one without, and two tails are compared as strings.

The program sorts a list and prints it, then prints the result of comparing `1.2` and `1.2.0`.

@hint `a.split("-", 2)` separates the numbers from the tail. The length of the array tells you whether there is a tail.
@hint In a regular expression a dot means "any character", so split on `"\\."`.
@hint Go up to the larger of the two lengths: `int x = i < p.length ? Integer.parseInt(p[i]) : 0;`

```java starter
import java.util.*;

public class Main {
    static int compare(String a, String b) {
        return a.compareTo(b);   // TODO
    }

    public static void main(String[] args) {
        List<String> versions = new ArrayList<>(List.of(
                "2.10.0", "2.9.0", "3.0.0", "2.9",
                "3.0.0-rc2", "3.0.0-beta", "2.9.1", "10.0"));
        versions.sort(Main::compare);
        versions.forEach(System.out::println);
        System.out.println(compare("1.2", "1.2.0"));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static int compare(String a, String b) {
        String[] left = a.split("-", 2);
        String[] right = b.split("-", 2);
        String[] p = left[0].split("\\.");
        String[] q = right[0].split("\\.");
        for (int i = 0; i < Math.max(p.length, q.length); i++) {
            int x = i < p.length ? Integer.parseInt(p[i]) : 0;
            int y = i < q.length ? Integer.parseInt(q[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        if (left.length == 1 || right.length == 1) {
            return Integer.compare(right.length, left.length);
        }
        return left[1].compareTo(right[1]);
    }

    public static void main(String[] args) {
        List<String> versions = new ArrayList<>(List.of(
                "2.10.0", "2.9.0", "3.0.0", "2.9",
                "3.0.0-rc2", "3.0.0-beta", "2.9.1", "10.0"));
        versions.sort(Main::compare);
        versions.forEach(System.out::println);
        System.out.println(compare("1.2", "1.2.0"));
    }
}
```
```output
2.9.0
2.9
2.9.1
2.10.0
3.0.0-beta
3.0.0-rc2
3.0.0
10.0
0
```
:::

## Summary

- A library is identified by the coordinates `group:artifact:version`, and its path in the repository is built from them.
- Maven describes a project with data and leads it through fixed phases. Gradle describes it with a program and runs a graph of tasks, skipping whatever has not changed.
- Transitive dependencies arrive by themselves. Of two versions Maven takes the one nearer the root, Gradle the newer one, and neither guarantees compatibility.
- The scope (`test`, `runtime`, `provided`) says which classpath a dependency goes onto.
- Exact versions, a wrapper and a fixed entry time make a build reproducible.

In the chain of phases, `test` stands between `compile` and `package`, and we have yet to ask where those tests come from. It is time to learn to write them.
