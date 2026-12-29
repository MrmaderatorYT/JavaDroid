# Packages, classpath and JAR

You have written a program, it works, and a friend asks: "Send it to me too." But what exactly do you send? The project folder holds forty `.class` files spread over nested folders. Rename a single folder and the program stops starting, even though you have not changed one byte in the classes.

To answer, we need to understand two things: what rule the JVM follows to find the class it needs, and how to pack this whole heap of files into one. The first is called the *classpath*, the second a *JAR*. Each idea is simple on its own, but where they meet live the mistakes that cost people entire days. We will take those apart too.

## A class name is an address

You remember from the chapter on encapsulation that a package gives a class its surname: `ua.clinic.util.Text`. For the JVM that surname is also a route. The class loader takes the full name, replaces the dots with slashes, appends `.class` and goes looking for that file:

```text
ua.clinic.util.Text
        │  dots → slashes, plus .class
        ▼
ua/clinic/util/Text.class
```

It does not search the whole disk, only a few places you named in advance. The list of those places is the **classpath**. Each of its entries is a root from which the route is measured: either a folder or a JAR archive.

Let us test the rule. We will ask the class loader for a file by a route we put together by hand, and see what lies at its start:

```java run jvm
import java.io.*;

public class Main {
    static class Pharmacy { }

    static void find(String className) throws IOException {
        String path = className.replace('.', '/') + ".class";
        ClassLoader loader = Main.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(path)) {
            if (in == null) {
                System.out.println(path + " -> not found");
                return;
            }
            int magic = new DataInputStream(in).readInt();
            System.out.println(path + " -> "
                    + Integer.toHexString(magic));
        }
    }

    public static void main(String[] args) throws IOException {
        find(Pharmacy.class.getName());
        find("java.util.ArrayList");
        find("ua.clinic.util.Text");
    }
}
```
```output
Main$Pharmacy.class -> cafebabe
java/util/ArrayList.class -> cafebabe
ua/clinic/util/Text.class -> not found
```

The familiar signature `cafebabe` stands at the start of every class file. And the third line is a future `ClassNotFoundException`: the route is correct, there is simply no such file under any of the roots.

## A project with two packages

Here is a small program laid out properly: source code in one place, the results of compilation in another.

```text
project/
├── src/
│   ├── ua/clinic/Main.java
│   └── ua/clinic/util/Text.java
└── out/                          ← javac writes here
    ├── ua/clinic/Main.class
    └── ua/clinic/util/Text.class
```

We build and run it from the `project` folder:

```text
$ javac -d out src/ua/clinic/Main.java \
               src/ua/clinic/util/Text.java
$ java -cp out ua.clinic.Main
Welcome, Oksana
```

The `-d` option says from which root to lay the classes out into package folders. The `-cp` option (also known as `-classpath`) names the root to search from. Look at the last word: `ua.clinic.Main` is a *class name*, not a path to a file. That is why it has dots and no `.class`.

Now let us step "closer" to the class, right into its folder, and try to run it from there:

```text
$ cd out/ua/clinic
$ java Main
Error: Could not find or load main class Main
Caused by: java.lang.NoClassDefFoundError: Main
        (wrong name: ua/clinic/Main)
$ java Main.class
Error: Could not find or load main class Main.class
Caused by: java.lang.ClassNotFoundException: Main.class
```

These are the two most common beginner mistakes in a terminal, and now they are easy to read. In the first case the JVM found the file `Main.class` starting from the current folder, opened it, and the name written inside was a different one: `ua/clinic/Main`. Not the class it had called for. In the second case the dot in `Main.class` turned into a slash, and the JVM went looking for the file `Main/class.class`.

If you leave out `-cp`, the JVM takes the environment variable `CLASSPATH`, and if that is missing too, the current folder. The variable is best left alone altogether: it affects every program at once, and one forgotten value in it breaks things you never touched.

:::quiz
A file is at `/home/olia/app/out/ua/shop/Cart.class`, and the class is declared in the package `ua.shop`. Which command will run it?
- [ ] `java -cp /home/olia/app/out/ua/shop Cart`
- [ ] `java /home/olia/app/out/ua/shop/Cart.class`
- [x] `java -cp /home/olia/app/out ua.shop.Cart`
- [ ] `java -cp /home/olia/app ua.shop.Cart`
! The root has to be exactly where the package folders begin, that is, `out`. In the first option the root is too deep: the file will be found, but the JVM will see a different name inside it. In the last one it is too shallow: the JVM will look for `app/ua/shop/Cart.class`, and there is no such file.
:::

## Several roots, and first come, first served

A real program rarely lives alone. There are libraries next to it, and each has to be added to the classpath:

```text
java -cp out:lib/gson.jar:lib/slf4j.jar ua.clinic.Main
```

On Linux, macOS and Android the roots are separated by a colon, on Windows by a semicolon, because there the colon is already taken by drive letters. The entry `lib/*` means "every JAR in the `lib` folder": archives only, and only on one level. It is put in quotes so that the shell does not expand the asterisk itself.

Order matters. The class loader checks the roots from left to right and takes the *first* file it finds. Whether there is another one further along it neither checks nor tells anyone. Let us stage this ourselves. Two folders contain a resource with the same path, and a `URLClassLoader` receives them as its classpath:

```java run jvm
import java.net.*;
import java.nio.file.*;
import java.util.*;

public class Main {
    static Path root(String version) throws Exception {
        Path dir = Files.createTempDirectory("lib");
        Files.writeString(dir.resolve("version.txt"), version);
        return dir;
    }

    static void show(Path... roots) throws Exception {
        URL[] urls = new URL[roots.length];
        for (int i = 0; i < urls.length; i++) {
            urls[i] = roots[i].toUri().toURL();
        }
        try (var loader = new URLClassLoader(urls)) {
            URL found = loader.getResource("version.txt");
            int all = Collections.list(
                    loader.getResources("version.txt")).size();
            System.out.println("took " + Files.readString(
                    Path.of(found.toURI())) + ", total found: " + all);
        }
    }

    public static void main(String[] args) throws Exception {
        Path old = root("1.2");
        Path fresh = root("2.0");
        show(old, fresh);
        show(fresh, old);
        for (Path dir : List.of(old, fresh)) {
            Files.delete(dir.resolve("version.txt"));
            Files.delete(dir);
        }
    }
}
```
```output
took 1.2, total found: 2
took 2.0, total found: 2
```

The same set of files, a different order, different behaviour. Remember this picture: it will come back under a scarier name.

## JAR: an ordinary ZIP with a note inside

Carrying a tree of folders around is awkward, so Java 1.1 added the **JAR** (Java ARchive). Nobody invented a new format; they took ZIP. Inside are the same routes from the root, plus a note, the file `META-INF/MANIFEST.MF`, called the **manifest**:

```text
$ jar --create --file clinic.jar \
      --main-class ua.clinic.Main -C out .
$ jar --list --file clinic.jar
META-INF/
META-INF/MANIFEST.MF
ua/
ua/clinic/
ua/clinic/Main.class
ua/clinic/util/
ua/clinic/util/Text.class
$ java -jar clinic.jar
Welcome, Oksana
```

And there is the answer for your friend: we send one file, `clinic.jar`. There is no need to type the name of the main class, because it is written in the manifest, in the `Main-Class` line. If that line is missing, the JVM says `no main manifest attribute, in clinic.jar`.

To convince ourselves there is no magic, we will put a JAR together on our own, right in memory, and then read it back:

```java run
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.jar.*;

public class Main {
    static byte[] build() throws IOException {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.put(Attributes.Name.MAIN_CLASS, "ua.clinic.Main");

        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes, manifest)) {
            jar.putNextEntry(new JarEntry("ua/clinic/rooms.txt"));
            jar.write("12, 14, 15".getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        byte[] file = build();
        System.out.println("first letters: "
                + (char) file[0] + (char) file[1]);

        try (var jar = new JarInputStream(
                new ByteArrayInputStream(file))) {
            System.out.println("Main-Class: " + jar.getManifest()
                    .getMainAttributes().getValue("Main-Class"));
            JarEntry entry;
            while ((entry = jar.getNextJarEntry()) != null) {
                String text = new String(jar.readAllBytes(),
                        StandardCharsets.UTF_8);
                System.out.println(entry.getName() + ": " + text);
            }
        }
    }
}
```
```output
first letters: PK
Main-Class: ua.clinic.Main
ua/clinic/rooms.txt: 12, 14, 15
```

`PK` are the initials of Phil Katz, the author of the ZIP format. Every `.zip`, `.jar`, `.docx` and even the `.apk` of the app you are reading this in starts with them.

The manifest has a temperament of its own. See what happens if you forget one line:

```java run
import java.io.*;
import java.util.jar.*;

public class Main {
    static void print(Manifest m) throws IOException {
        var out = new ByteArrayOutputStream();
        m.write(out);
        String text = out.toString("UTF-8").strip();
        System.out.println(text.isEmpty() ? "(empty)" : text);
        System.out.println("--");
    }

    public static void main(String[] args) throws IOException {
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MAIN_CLASS,
                "ua.clinic.Main");
        print(m);
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION,
                "1.0");
        print(m);
    }
}
```
```output
(empty)
--
Manifest-Version: 1.0
Main-Class: ua.clinic.Main
--
```

Without a version the manifest silently writes nothing at all. There are other quirks: a line cannot be longer than 72 bytes, a longer one is continued on the next line, which starts with a space, and the last line must end with a line break or it may be ignored. That is why nobody writes manifests by hand; the job is left to a tool.

> [!WARNING]
> Running `java -jar app.jar` **ignores** `-cp` and the `CLASSPATH` variable. The whole classpath consists of the archive itself and whatever its manifest names in the `Class-Path` attribute. The command `java -cp lib.jar -jar app.jar` looks sensible, yet it will fail with a `NoClassDefFoundError`.

> [!DEEP]
> The table of contents of a ZIP archive sits at the *end* of the file. This lets the class loader read it once and then jump straight to the class it needs without going through the rest. It also makes a funny trick possible: you can put anything you like in front of the archive, a shell script for instance, and the file will be both a script and a valid JAR. And if the manifest contains `Multi-Release: true`, classes from `META-INF/versions/17/` replace the ordinary ones on Java 17 and later, so one library can use recent features without abandoning its older users.

:::quiz
You renamed `clinic.jar` to `clinic.zip` and ran `java -cp clinic.zip ua.clinic.Main`. What happens?
- [ ] The JVM refuses: the extension must be `.jar`
- [ ] The program starts, but without a manifest
- [x] The program starts as usual
- [ ] `java` first unpacks the archive into a temporary folder
! A JAR is a ZIP, and any archive in that format is allowed on the classpath. The manifest has not gone anywhere, you just named the main class yourself this time. Nothing has to be unpacked either: the class loader reads classes straight from the archive. The `lib/*` wildcard, on the other hand, does look for the `.jar` extension.
:::

## Fat jar: everything in one

With libraries the story repeats itself: your friend again needs several files and a long `-cp` line. Putting `gson.jar` *inside* `clinic.jar` will not help, because the standard class loader does not look into archives nested in archives.

So people make a **fat jar** (or uber jar): they unpack all the libraries and put their classes together with their own into a single archive. In Maven the Shade plugin does this, in Gradle it is Shadow. Spring Boot took a different path: it keeps the archives whole and adds its own class loader that knows how to read nested ones.

Gluing things together has its delicate spots.

- **Identical paths.** Two libraries have a file `META-INF/services/…` with the same name, but there is only one place for it in the archive. One of them wins, and some of the features quietly disappear. Such files have to be merged, and the plugins have a separate setting for that.
- **Signatures.** If a library was signed, its `META-INF/*.SF` files end up in the fat jar, but the rest of the contents no longer matches them. The JVM will refuse to load it: `SecurityException: Invalid signature file digest for Manifest main attributes`. Signatures are thrown out when merging.
- **Two versions of one class.** More on that next.

## JAR hell

Imagine that your project uses a library for reports and a library for mail. The first was built with `text-utils` version 1, the second with version 2. Both end up on the classpath:

```text
classpath:  reports.jar : text-1.jar : mail.jar : text-2.jar
                              │                       │
               Text.class (has trim)    Text.class (has trim, wrap)
                              ▲                       ▲
                       this one is used      nobody reads this one
```

The compiler is happy, the program starts, reports are printed. A week later someone sends a letter for the first time, and the mail library calls the method `wrap`, which did not exist yet in version 1. It is the `NoSuchMethodError` we talked about in the chapter on linkage errors. Swap the archives and the letter goes out, but now the report may break. This is what people call **JAR hell**, and you have already seen the root of the trouble in the `version.txt` example: the first one found wins, and nobody warns you about the second.

When you suspect this, do not guess; ask the class itself where it comes from. We will build a real JAR with one class, load the class from it and ask:

```java run jvm
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.jar.*;

public class Main {
    public static class Text {
        public String toString() { return "I am from the archive"; }
    }

    static String origin(Class<?> type) {
        var source = type.getProtectionDomain().getCodeSource();
        if (source == null) return "the JVM itself";
        String path = source.getLocation().getPath();
        return path.endsWith(".jar") ? "a JAR archive" : "something else";
    }

    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("text", ".jar");
        String entry = Text.class.getName() + ".class";
        try (var jar = new JarOutputStream(
                     Files.newOutputStream(file));
             InputStream in = Main.class.getClassLoader()
                     .getResourceAsStream(entry)) {
            jar.putNextEntry(new JarEntry(entry));
            in.transferTo(jar);
        }

        URL[] urls = { file.toUri().toURL() };
        ClassLoader jdkOnly = ClassLoader.getPlatformClassLoader();
        try (var loader = new URLClassLoader(urls, jdkOnly)) {
            Class<?> type = loader.loadClass("Main$Text");
            System.out.println(
                    type.getDeclaredConstructor().newInstance());
            System.out.println("Text:   " + origin(type));
            System.out.println("String: " + origin(String.class));
        }
        Files.delete(file);
    }
}
```
```output
I am from the archive
Text:   a JAR archive
String: the JVM itself
```

We made the platform class loader the parent of the new one, because it does not know our classes. Otherwise, following the delegation rule, it would have returned `Text` from the folder, and the archive would never have been consulted.

In your own program one line is enough: `System.out.println(Text.class.getProtectionDomain().getCodeSource().getLocation());`. It prints the exact path, and the culprit is visible at once. And the option `-Xlog:class+load` makes the JVM report every class it loads and where it came from.

JAR hell is mostly not cured by hand. A build tool is asked to make sure that each library is present in one version only, which is covered in the lesson on Maven and Gradle. The last resort, when versions really are incompatible, is *shading*: while building the fat jar, someone else's package is renamed, for example to `ua.clinic.shaded.text`, and the copies never meet again.

> [!NOTE]
> On Android a finished app contains no `.class` files. The build takes all the classes and libraries, D8 turns them into `classes.dex`, and that goes into the APK together with the resources. A class with the same name cannot be written there twice, so JAR hell is caught at build time, with the error `Duplicate class`. Inconvenient but honest. JavaDroid does the same for an ordinary run, while in Java SE mode it passes a real classpath to HotSpot.

:::quiz
The classpath lists `log-1.0.jar` first, then `log-2.0.jar`. Both contain the class `ua.log.Log`, while the class `ua.log.Json` exists only in version 2.0. The program uses both. What does it get?
- [ ] Both classes from 2.0, because the JVM picks the newer version
- [ ] An error at startup because of the duplicate `ua.log.Log`
- [x] `Log` from archive 1.0 and `Json` from archive 2.0
- [ ] Both classes from 1.0, hence a `NoClassDefFoundError` for `Json`
! The search is done separately for every class. `Log` was found in the first archive; `Json` is not there, so it is taken from the second. The program runs on a mixture of two versions that nobody has ever tested. The JVM does not understand version numbers: to it they are just part of the file name.
:::

:::exercise Hell detector
Write a method `duplicates` that receives an ordered map "archive name → its contents" and prints the classes that occur in more than one archive. For each such class print its full name with dots, a colon with a space, and the names of the archives joined with ` > ` in classpath order. Sort the classes alphabetically. Skip entries that do not end in `.class`.

@hint `JarInputStream` and `getNextJarEntry()` will help you read the entry names.
@hint Collect into a `TreeMap<String, List<String>>`: the key is the class, the value the archives. `computeIfAbsent` will create the list.
@hint A class name is the path without its last six characters, with `/` replaced by `.`.

```java starter
import java.io.*;
import java.util.*;
import java.util.jar.*;

public class Main {
    static void duplicates(Map<String, byte[]> classpath)
            throws IOException {
        // TODO
    }

    static byte[] jar(String... names) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes)) {
            for (String name : names) {
                jar.putNextEntry(new JarEntry(name));
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        Map<String, byte[]> classpath = new LinkedHashMap<>();
        classpath.put("text-1.jar", jar("ua/text/Text.class",
                "ua/text/Pad.class", "LICENSE"));
        classpath.put("mail.jar", jar("ua/mail/Mail.class",
                "LICENSE"));
        classpath.put("text-2.jar", jar("ua/text/Wrap.class",
                "ua/text/Text.class", "ua/text/Pad.class"));
        duplicates(classpath);
    }
}
```
```java solution
import java.io.*;
import java.util.*;
import java.util.jar.*;

public class Main {
    static void duplicates(Map<String, byte[]> classpath)
            throws IOException {
        Map<String, List<String>> owners = new TreeMap<>();
        for (var archive : classpath.entrySet()) {
            try (var in = new JarInputStream(
                    new ByteArrayInputStream(archive.getValue()))) {
                JarEntry entry;
                while ((entry = in.getNextJarEntry()) != null) {
                    String name = entry.getName();
                    if (!name.endsWith(".class")) continue;
                    String type = name.substring(0, name.length() - 6)
                            .replace('/', '.');
                    owners.computeIfAbsent(type, k -> new ArrayList<>())
                            .add(archive.getKey());
                }
            }
        }
        owners.forEach((type, jars) -> {
            if (jars.size() > 1) {
                System.out.println(type + ": "
                        + String.join(" > ", jars));
            }
        });
    }

    static byte[] jar(String... names) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes)) {
            for (String name : names) {
                jar.putNextEntry(new JarEntry(name));
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        Map<String, byte[]> classpath = new LinkedHashMap<>();
        classpath.put("text-1.jar", jar("ua/text/Text.class",
                "ua/text/Pad.class", "LICENSE"));
        classpath.put("mail.jar", jar("ua/mail/Mail.class",
                "LICENSE"));
        classpath.put("text-2.jar", jar("ua/text/Wrap.class",
                "ua/text/Text.class", "ua/text/Pad.class"));
        duplicates(classpath);
    }
}
```
```output
ua.text.Pad: text-1.jar > text-2.jar
ua.text.Text: text-1.jar > text-2.jar
```
:::

## Summary

- The full name of a class turns into a file path, and the classpath is the list of roots that path is measured from.
- Roots are searched in order, and the first class found wins. About the others the JVM stays silent.
- A JAR is a ZIP with classes and a manifest. `Main-Class` lets you run it with `java -jar`, and `-cp` has no effect then.
- A fat jar is convenient to ship, but identical files have to be merged with care and signatures thrown out.
- JAR hell is two versions of one class on the classpath. `getCodeSource()` shows where the one in use came from.

The classpath knows nothing of versions, boundaries or dependencies; to it everything is one heap of classes. Java 9 brought a mechanism that tries to restore order here, and that is where we are going next.
