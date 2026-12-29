# Modules (JPMS) and ServiceLoader

The word `public` says too much. Suppose you are writing a library with two packages: `ua.clinic.text` for people and `ua.clinic.text.internal` for your own needs. For the first to use the second, the classes in `internal` have to be `public`. But then the whole world can use them too. And it will: someone is bound to find a handy method in your kitchen, build a program on it, and be furious when you take the method away.

That is exactly what went on for years with the JDK itself. The `sun.*` packages were for internal use, the documentation said "do not touch", and everybody touched them. Every change inside the JDK broke somebody's programs. So in Java 9 the platform was split into **modules**, which were given what `public` lacked: the ability to say "visible to everyone *of mine*, but not to strangers". The system is called JPMS, the *Java Platform Module System*.

Let us try to walk into the kitchen of the class `String`:

```java run jvm
import java.lang.reflect.*;

public class Main {
    public static void main(String[] args) throws Exception {
        Field value = String.class.getDeclaredField("value");
        System.out.println(value.getType().getSimpleName());
        try {
            value.setAccessible(true);
            System.out.println("opened");
        } catch (InaccessibleObjectException e) {
            System.out.println(e.getMessage().split(" @")[0]);
        }
    }
}
```
```output
byte[]
Unable to make field private final byte[] java.lang.String.value accessible: module java.base does not "opens java.lang" to unnamed module
```

Before Java 9 the reflection would have worked: `setAccessible(true)` overcame any `private`. For several releases in a row the JVM only warned about such intrusions, and since Java 17 the door has been locked for good. The field can be seen but not opened, and the message says directly which permission is missing. Read the end of that line again: "module `java.base` does not open `java.lang` to the *unnamed module*". The unnamed module is you and me. We will get to it.

## What a module is

A module is a set of packages that has a name and describes itself. The description lives in the file `module-info.java` at the root of the source code:

```java
// src/ua.clinic.text/module-info.java
module ua.clinic.text {
    exports ua.clinic.text;       // this is for everyone
}                                 // not a word about internal

// src/ua.clinic.app/module-info.java
module ua.clinic.app {
    requires ua.clinic.text;      // I do not work without it
}
```

The two main words:

- `requires` says which module this one needs;
- `exports` says which *package* is available outside. A package that is not named stays internal, no matter how many `public` words its classes contain.

Now a class is available to foreign code only if three conditions hold: the reader's module requires the owner's module, the package is exported, and the class itself is `public`.

```text
   ua.clinic.app                    ua.clinic.text
┌──────────────────┐  requires  ┌──────────────────────────┐
│ ua.clinic.app    │──────────▶ │ ua.clinic.text  (exports)│
│   Main           │            │   Text                   │
│                  │     ✗      │ ua.clinic.text.internal  │
│                  │─ ─ ─ ─ ─ ─ │   Pad                    │
└──────────────────┘            └──────────────────────────┘
          │    requires java.base (implicit)   │
          └───────────────┬────────────────────┘
                          ▼
                      java.base
```

`java.base` contains `java.lang`, `java.util`, `java.io` and the rest of the foundation. Every module requires it, and there is no need to write that down.

We build and run. Instead of the classpath there is a **module path**, the `-p` option, and `-m` takes the module and the main class separated by a slash:

```text
$ javac -d mods --module-source-path src \
        --module ua.clinic.app
$ java -p mods -m ua.clinic.app/ua.clinic.app.Main
Welcome, Oksana
```

If `Main` tries to import `Pad`, the compiler will not allow it:

```text
error: package ua.clinic.text.internal is not visible
  (package ua.clinic.text.internal is declared in module
   ua.clinic.text, which does not export it)
```

Now recall the main trouble with the classpath: you find out about a missing library when execution reaches the line that needs it, possibly a week later. Let us remove the module `ua.clinic.text` from the `mods` folder:

```text
$ java -p mods -m ua.clinic.app/ua.clinic.app.Main
Error occurred during initialization of boot layer
java.lang.module.FindException: Module ua.clinic.text
        not found, required by ua.clinic.app
```

It never even got to `main`. The JVM first builds the whole graph of modules, checks that nothing is missing, that there are no circular dependencies and that every package belongs to exactly one of the modules, and only then starts. This is called **reliable configuration**. Two archives with the same package can no longer live quietly side by side: the quarrel begins at startup.

:::quiz
The module `ua.shop` has `requires ua.pay;`. The module `ua.pay` contains `public class Card` in the package `ua.pay.core`, but its description says only `exports ua.pay.api;`. What happens if `ua.shop` mentions `Card`?
- [ ] Everything works: the class is `public` and the module is connected
- [x] A compilation error: the package `ua.pay.core` is not exported
- [ ] It works, but only through the full name without an `import`
- [ ] It compiles, and a `ClassNotFoundException` is thrown at run time
! `requires` gives the right to read a module, but only its exported packages are visible. The full name changes nothing, because an `import` is just an abbreviation of it. The compiler itself reports the error, and that is the main benefit: internal really does become internal.
:::

### The rest of the vocabulary

| Directive | What it means |
|---|---|
| `requires transitive m` | whoever requires me also reads `m` |
| `requires static m` | needed for compilation, may be absent at run time |
| `exports p to m1, m2` | the package is visible only to the named modules |
| `opens p` | allow deep reflection, but only at run time |
| `uses S` | I look for implementations of the interface `S` |
| `provides S with C` | I have an implementation of `S`, the class `C` |

`transitive` is needed when someone else's type shows through in your API. A method of the module `java.sql` returns a `java.util.logging.Logger`, so its users will need `java.logging` as well. To spare everyone from adding it themselves, `java.sql` says `requires transitive java.logging`.

`opens` is for libraries that fill in private fields by reflection: JSON converters, dependency containers. `exports` will not help them, since it opens up only what is public.

## The JDK from the inside

You already have the largest modular application there is. The JDK itself is made of modules, and the graph your program started with can be walked right from the code. It is held by the object `ModuleLayer.boot()`:

```java run jvm
import java.lang.module.ModuleDescriptor;
import java.util.TreeSet;

public class Main {
    public static void main(String[] args) {
        System.out.println("String: " + String.class.getModule());
        System.out.println("Main:   " + (Main.class.getModule()
                .isNamed() ? "named" : "unnamed"));

        ModuleDescriptor sql = ModuleLayer.boot()
                .findModule("java.sql").orElseThrow()
                .getDescriptor();
        for (var r : new TreeSet<>(sql.requires())) {
            System.out.println("requires " + r.name() + " "
                    + (r.modifiers().contains(ModuleDescriptor
                    .Requires.Modifier.TRANSITIVE) ? "(passed on)" : ""));
        }
        for (var e : new TreeSet<>(sql.exports())) {
            System.out.println("exports  " + e.source());
        }

        Module base = Object.class.getModule();
        System.out.println(base.isExported("java.util"));
        System.out.println(base.isExported("sun.util.calendar"));
    }
}
```
```output
String: module java.base
Main:   unnamed
requires java.base 
requires java.logging (passed on)
requires java.transaction.xa (passed on)
requires java.xml (passed on)
exports  java.sql
exports  javax.sql
true
false
```

And how many are there altogether in the built-in machine this example runs on?

```java run jvm
var names = ModuleLayer.boot().modules().stream()
        .map(Module::getName).sorted().toList();
System.out.println("total " + names.size());
names.stream().limit(6).forEach(System.out::println);
```
```output any
total 45
java.base
java.compiler
java.datatransfer
java.desktop
java.instrument
java.logging
```

## The unnamed module: a bridge to the old world

Millions of libraries were written before Java 9, and not one of them had a `module-info`. Had the JVM demanded it from everyone, nobody would have used modules. So the old way lives on, only under a new name. Everything on the classpath goes into a single **unnamed module**. It reads all other modules and exports everything it has, so inside it the familiar rules apply, JAR hell included.

There is no way in the opposite direction: a named module cannot write `requires` for something that has no name. For the transition an intermediate step was invented. Put an ordinary JAR on the module path instead of the classpath and it becomes an **automatic module**: it takes its name from the manifest (`Automatic-Module-Name`) or derives it from the file name, and it exports everything.

The boundaries around the JDK apply to everyone, though, the unnamed module included. An old library that reaches into the internals fails with the same `InaccessibleObjectException`. The right cure is to update it. The temporary one is to open the door from the command line:

```text
java --add-opens java.base/java.lang=ALL-UNNAMED -jar app.jar
```

> [!WARNING]
> `--add-opens` and `--add-exports` get around the protection, and each such option means "this program depends on something it was never promised". In the next version of the JDK the field may simply not be there. Write down next to the option which library needs it, and remove it once that library is updated.

> [!DEEP]
> Why can the check not be fooled with a class loader of your own? The module is recorded not in the class name but in the JVM itself: during linking, when a reference to another class is resolved, it checks whether the module of the first class reads the module of the second and whether the package is exported. So even if the compiler let a forbidden access through, at run time you would get an `IllegalAccessError`. Access to modules is a rule of the language and a rule of the machine at the same time.

:::quiz
A program sits on the classpath, without any `module-info`. What did the arrival of modules change for it?
- [ ] Nothing: without a `module-info` the module system is switched off
- [ ] It cannot use `java.sql` until it writes `requires`
- [ ] Its packages became invisible to one another
- [x] It reads all modules, but has no access to the JDK packages that are not exported
! Code from the classpath lives in the unnamed module, which reads everything, so it needs no `requires`. But exporting is decided by the owner of a package, and `java.base` does not give `sun.util.calendar` to anyone at large. That is why the example with `String.value` failed even though we had not written a single module.
:::

## ServiceLoader: dependency the other way round

`requires` creates a rigid link: the application knows the name of the library. What if we want it to accept something it knows nothing about? Say a program prints receipts, and the receipt formats are supplied by different people, each in a JAR of their own.

The naive way is a list: `new TextReceipt()`, `new HtmlReceipt()`. Every time a new format appears, the program has to be edited and rebuilt. We would like something else: drop an archive alongside, and the format is found by itself.

`ServiceLoader` can do that, and it is older than modules: it dates from Java 6. The agreement is this. There is a **service**, an ordinary interface. There are **providers**, classes that implement it. A provider puts a text file `META-INF/services/full.name.of.the.interface` into its JAR, with one line for each implementation. `ServiceLoader` gathers such files from the whole classpath and creates the objects.

Let us play both roles. The program will create the folder with the "plugin archive" on the fly:

```java run jvm
import java.net.*;
import java.nio.file.*;
import java.util.ServiceLoader;

public class Main {
    public interface Receipt { String print(int kopecks); }

    public static class Plain implements Receipt {
        public String print(int k) {
            return "%d.%02d UAH".formatted(k / 100, k % 100);
        }
    }
    public static class Html implements Receipt {
        public String print(int k) {
            return "<b>" + new Plain().print(k) + "</b>";
        }
    }

    public static void main(String[] args) throws Exception {
        Path plugin = Files.createTempDirectory("plugin");
        Path services = Files.createDirectories(
                plugin.resolve("META-INF/services"));
        Path list = services.resolve(Receipt.class.getName());
        Files.writeString(list, """
                # receipt formats
                Main$Plain
                Main$Html
                """);

        URL[] urls = { plugin.toUri().toURL() };
        try (var loader = new URLClassLoader(urls,
                Main.class.getClassLoader())) {
            var found = ServiceLoader.load(Receipt.class, loader);
            for (Receipt receipt : found) {
                System.out.println(receipt.getClass().getSimpleName()
                        + ": " + receipt.print(12_350));
            }
        }
        Files.delete(list);
        Files.delete(services);
        Files.delete(plugin.resolve("META-INF"));
        Files.delete(plugin);
    }
}
```
```output
Plain: 123.50 UAH
Html: <b>123.50 UAH</b>
```

The loop that prints receipts knows neither of the names `Plain` and `Html`; it works only with the interface. The standard library lives the same way: this is how it finds database drivers, file systems and character sets.

In the modular world the text file is replaced by lines in the description, and the compiler checks them:

```java
module ua.clinic.receipts.html {
    requires ua.clinic.receipts;
    provides ua.clinic.receipts.Receipt
            with ua.clinic.html.Html;
}
module ua.clinic.app {
    requires ua.clinic.receipts;
    uses ua.clinic.receipts.Receipt;
}
```

The package `ua.clinic.html` is not even exported. Nobody can write `new Html()`, yet you can get the object through the service. The encapsulation is complete.

Two details that save you from surprises. `ServiceLoader` is *lazy*: objects are created during iteration, so an error in someone else's plugin (a `ServiceConfigurationError`) will fly out in the middle of your loop. And it remembers what it has created: iterating over the same `ServiceLoader` object a second time returns the same objects.

## jlink: a JVM of your own

Why else split the JDK into parts? So as not to carry extra weight. A program that reads files and does sums needs neither Swing nor XML. The `jlink` tool assembles a trimmed JVM from just the modules you name and their dependencies:

```text
$ jdeps --print-module-deps clinic.jar
java.base
$ jlink --add-modules java.base --strip-debug \
        --no-man-pages --no-header-files --output mini
$ mini/bin/java --list-modules
java.base@25.0.4.1
```

`jdeps` told us that one module is enough for our program from the previous lesson. On the computer this lesson was written on, the whole JDK 25 takes up 371 MB and the `mini` folder 42 MB. With that folder the program runs where Java has never been installed, provided the operating system and the processor architecture match: the machine code inside is for those only. This is how desktop programs are distributed and small server images are made.

> [!NOTE]
> Android has none of this: the class `java.lang.Module` is absent from the platform API, and `module-info` and `jlink` have no meaning there. The part of boundaries is played by *Gradle* modules (which are simply separate projects in one build), and the part of `jlink` by the removal of unused classes at build time. `ServiceLoader` with files in `META-INF/services` does exist on Android and works. So the modular examples here are run by the built-in HotSpot.

## Do you need modules

An honest answer: most programs never acquired a `module-info`. An application built by one team and run on one server gains little from it, and gets extra trouble with libraries that rely on reflection. A library author is another matter: for them `exports` is the chance to change the internals one day. And the JDK, without question, wins.

Still, everyone should understand modules. You will meet an `InaccessibleObjectException` after a Java update, `--add-opens` in someone else's script, `jlink` in a server image. And now you will know what is going on there.

:::quiz
An application iterates over `ServiceLoader.load(Receipt.class)` and finds no implementations, although a JAR with the class `Html implements Receipt` is on the classpath. What is the most likely reason?
- [ ] `ServiceLoader` works only with named modules
- [ ] You had to call `new Html()` first so that the class would load
- [x] The archive has no file in `META-INF/services` named after the interface
- [ ] The class `Html` is not `final`
! `ServiceLoader` does not go through all classes in search of implementations; that would take far too long. It reads only the list in the agreed place. No file, no provider, and there will be no error about it either. You already know a frequent reason for such a file to vanish: a badly merged fat jar.
:::

:::exercise Who pulls in whom
Write a method `closure(String root)` that returns all the modules that the module `root` needs, directly or through other modules. `root` itself is not part of the set. The program prints one module per line in alphabetical order.

We test it on `java.sql` and `java.desktop`.

@hint `ModuleLayer.boot().findModule(name).orElseThrow().getDescriptor().requires()` gives the direct dependencies, and each of them has a `name()`.
@hint This is a graph traversal: a queue of those not yet examined and a set of those already found.
@hint `Set.add` returns `false` if the element was already there. Add only new ones to the queue.

```java starter jvm
import java.util.*;

public class Main {
    static Set<String> closure(String root) {
        Set<String> found = new TreeSet<>();
        // TODO
        return found;
    }

    public static void main(String[] args) {
        for (String root : List.of("java.sql", "java.desktop")) {
            System.out.println(root);
            for (String name : closure(root)) {
                System.out.println("  " + name);
            }
        }
    }
}
```
```java solution jvm
import java.util.*;

public class Main {
    static Set<String> closure(String root) {
        Set<String> found = new TreeSet<>();
        Deque<String> queue = new ArrayDeque<>(List.of(root));
        while (!queue.isEmpty()) {
            var descriptor = ModuleLayer.boot()
                    .findModule(queue.remove()).orElseThrow()
                    .getDescriptor();
            for (var r : descriptor.requires()) {
                if (found.add(r.name())) queue.add(r.name());
            }
        }
        return found;
    }

    public static void main(String[] args) {
        for (String root : List.of("java.sql", "java.desktop")) {
            System.out.println(root);
            for (String name : closure(root)) {
                System.out.println("  " + name);
            }
        }
    }
}
```
```output
java.sql
  java.base
  java.logging
  java.transaction.xa
  java.xml
java.desktop
  java.base
  java.datatransfer
  java.prefs
  java.xml
```
:::

## Summary

- A module is a named set of packages with a description, `module-info.java`: what it requires and what it gives away.
- A class is available to another module only if its module is read, the package is exported and the class is `public`. Deep reflection also needs `opens`.
- The graph is checked at startup, so you learn about a missing module at once, not a week later.
- Code from the classpath lives in the unnamed module and reads everything, but the boundaries around the JDK apply to it too.
- `ServiceLoader` finds implementations of an interface from the list in `META-INF/services` or from a `provides` line, and the application does not know their names.

Modules say *what* is needed, but not where to get it or in which version. That is the job of build tools, and today no serious project manages without them.
