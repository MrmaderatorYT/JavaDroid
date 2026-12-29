# Path and Files

The old class `java.io.File` has a method `delete()` that returns a `boolean`. Your program got `false`. Why? Is there no such file? No permission? Is it a directory that is not empty? Is another program holding it? Nobody knows, and there is no way to find out. That is roughly what working with files looked like before Java 7, when the package `java.nio.file` arrived with its two leading characters:

- `Path` is an *address* in the file system, just a value;
- `Files` is a class of static methods that *do* something with that address and honestly throw exceptions giving the reason.

You will still come across the old `File` in other people's code and in the Android API, so remember the bridge: `file.toPath()` and `path.toFile()`. Write new code with `Path`.

## Path: an address, not a file

You can create a `Path` object for a file that does not exist and never will. It is an immutable object, similar to a string but aware of structure: it knows which part is the directory and which is the name.

```java run
Path p = Path.of("/home/olena/photos/lviv.jpg");
System.out.println(p.getFileName());
System.out.println(p.getParent());
System.out.println(p.getNameCount() + " " + p.getName(1));
System.out.println(p.startsWith("/home/ol") + " "
        + p.startsWith("/home/olena"));
```
```output
lviv.jpg
/home/olena/photos
4 olena
false true
```

The last line shows why a path should not be kept in a `String`. The string `/home/olena` starts with `/home/ol`, but the path does not, because `Path` compares whole names.

Paths are joined with the method `resolve`, not with a `+` sign. It inserts the separator itself, and exactly the one the system uses (`/` or `\`):

```java run
Path base = Path.of("/srv/data");
System.out.println(base.resolve("users/7.txt"));
System.out.println(base.resolve("/etc/passwd"));
System.out.println(base.resolveSibling("backup"));

Path messy = Path.of("/srv/data/../logs/./today.txt");
System.out.println(messy.normalize());

Path from = Path.of("/srv/data");
System.out.println(from.relativize(Path.of("/srv/logs/a.txt")));
```
```output
/srv/data/users/7.txt
/etc/passwd
/srv/backup
/srv/logs/today.txt
../logs/a.txt
```

- `resolve` appends a path. The second line of the output is unexpected but logical: append an *absolute* path, and it wins outright. Remember this, you will need it shortly.
- `normalize` removes `.` and `..`. It does so purely on paper, without looking at the disk.
- `relativize` answers the question "how do I get there from here".

A relative path such as `Path.of("notes.txt")` is counted from the working directory of the process. On a phone that directory is usually not writable, so Android apps get a base directory from the system (`context.getFilesDir()`), and the examples in this lesson work in a temporary one.

## Reading and writing

For small files everything fits into one call:

```java run jvm
Path dir = Files.createTempDirectory("lesson");
Path file = dir.resolve("shopping.txt");

Files.writeString(file, "bread\ncheese\n");
Files.writeString(file, "honey\n", StandardOpenOption.APPEND);

System.out.print(Files.readString(file));
System.out.println(Files.readAllLines(file).size() + " lines");
System.out.println("in bytes: " + Files.size(file));

Files.delete(file);
Files.delete(dir);
System.out.println("directory exists: " + Files.exists(dir));
```
```output
bread
cheese
honey
3 lines
in bytes: 19
directory exists: false
```

The encoding is UTF-8 everywhere unless you say otherwise; for text the `Files` methods did it this way from the start, long before Java 18.

Without `APPEND` the file is created, or **emptied** if it already exists. The behaviour is set by the constants of `StandardOpenOption`. The most useful of the lesser known ones is `CREATE_NEW`: create the file, and fail with a `FileAlreadyExistsException` if it exists. The check and the creation happen as one indivisible action, so two programs cannot both decide that they were the first to create the file. The pair `if (!Files.exists(f)) Files.write(f, …)` gives no such guarantee: somebody may squeeze in between the two steps.

Large files are not dragged into memory. For those there are streams (`Files.newInputStream`, `Files.newBufferedReader`) and the stream of lines `Files.lines`:

```java run jvm
Path log = Files.createTempFile("server", ".log");
try {
    Files.write(log, List.of("INFO start", "ERROR disk full",
            "INFO request", "ERROR no network"));
    try (Stream<String> lines = Files.lines(log)) {
        lines.filter(l -> l.startsWith("ERROR"))
             .map(l -> l.substring(6))
             .forEach(System.out::println);
    }
} finally {
    Files.delete(log);
}
```
```output
disk full
no network
```

> [!WARNING]
> The streams from `Files.lines`, `Files.list` and `Files.walk` hold an open file or directory. This is the rare case of a stream that **has to be closed**, which is why they live in `try (...)`. Forget it, and the program will slowly use up its limit of open files.

:::quiz
What does `Path.of("/app/files").resolve("/etc/hosts")` give?
- [ ] `/app/files/etc/hosts`
- [ ] `/app/files//etc/hosts`
- [x] `/etc/hosts`
- [ ] An `InvalidPathException`
! An absolute argument displaces the base completely. That is convenient when users may specify a full path of their own, and dangerous when you assumed the result would always stay inside the base directory.
:::

## Directories and walking the tree

`Files.list` shows the contents of one directory, `Files.walk` goes down into all the nested ones. The order in which the file system hands over entries is not defined, so sort them if you want stable output:

```java run jvm
Path root = Files.createTempDirectory("tree");
Files.createDirectories(root.resolve("src/util"));
Files.writeString(root.resolve("src/Main.java"), "class Main {}");
Files.writeString(root.resolve("src/util/Text.java"), "class Text {}");
Files.writeString(root.resolve("README"), "hello");

try (Stream<Path> all = Files.walk(root)) {
    all.filter(Files::isRegularFile)
       .map(p -> root.relativize(p).toString())
       .sorted()
       .forEach(System.out::println);
}

try (Stream<Path> all = Files.walk(root)) {
    for (Path p : all.sorted(Comparator.reverseOrder()).toList())
        Files.delete(p);
}
System.out.println("still there: " + Files.exists(root));
```
```output
README
src/Main.java
src/util/Text.java
still there: false
```

The second half of the example is useful in its own right. `Files.delete` removes only an *empty* directory, otherwise it throws a `DirectoryNotEmptyException`. Reverse sorting puts longer paths before shorter ones with the same beginning, so the contents of a directory are always deleted before the directory itself.

### Copying and moving

`Files.copy(from, to)` and `Files.move(from, to)` refuse by default to overwrite an existing file. If you want to overwrite it, say so: `StandardCopyOption.REPLACE_EXISTING`. There is also the option `ATOMIC_MOVE`, and one of the most important techniques in working with files rests on it.

Imagine a program saving its settings: it opened the file (which emptied it), wrote half, and then the battery died. The old settings are already gone, the new ones are not there yet. What saves you is this order of steps: write to a *neighbouring temporary* file, then rename it over the old one. A rename within one file system is indivisible: another reader will see either all of the old contents or all of the new, and never a mixture.

```java run jvm
import java.io.*;
import java.nio.file.*;

public class Main {
    static void saveSafely(Path target, String text) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), "save", ".tmp");
        try {
            Files.writeString(temp, text);
            Files.move(temp, target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("settings");
        Path file = dir.resolve("app.conf");
        saveSafely(file, "theme=light");
        saveSafely(file, "theme=dark");
        System.out.println(Files.readString(file));
        try (var list = Files.list(dir)) {
            System.out.println("files in directory: " + list.count());
        }
        Files.delete(file);
        Files.delete(dir);
    }
}
```
```output
theme=dark
files in directory: 1
```

The temporary file is created in the same directory on purpose. A file cannot be renamed indivisibly "across the border", from one file system to another, and in that case `ATOMIC_MOVE` throws an `AtomicMoveNotSupportedException`. And to survive a loss of power as well, the data also has to be pushed out to the device before the rename, using the `force` we discussed in the previous lesson.

> [!DEEP]
> The flags `ATOMIC_MOVE` and `REPLACE_EXISTING` look redundant together: according to the documentation, with `ATOMIC_MOVE` all other options are ignored, and whether an existing file is replaced depends on the system. On Linux, Android and macOS this is the system call `rename`, and it does replace. The second flag is here mainly to tell the reader of the code what you intend. One more detail: on Unix systems `createTempFile` gives access to the file only to its owner, and after the rename `target` inherits those permissions. If others have to read the file too, you will need to set the permissions separately.

## Exceptions that explain something

Let us compare the two worlds by deleting a file that does not exist:

```java run
File old = new File("/missing/nothing.txt");
System.out.println("File:  " + old.delete());
try {
    Files.delete(Path.of("/missing/nothing.txt"));
} catch (NoSuchFileException e) {
    System.out.println("Files: no such file " + e.getFile());
} catch (AccessDeniedException e) {
    System.out.println("Files: no permission");
}
```
```output
File:  false
Files: no such file /missing/nothing.txt
```

`NoSuchFileException`, `AccessDeniedException`, `FileAlreadyExistsException` and `DirectoryNotEmptyException` extend `FileSystemException`, which in turn extends `IOException`. You can catch them precisely or in general.

## Attributes: what is known about a file

Besides the contents, the file system stores **attributes** of a file: its size, its kind (file, directory, link), the time of the last change. The methods `Files.size`, `isDirectory` and `getLastModifiedTime` give them out one at a time. If you need several at once, `Files.readAttributes` reads them all in a single access, and all the answers refer to the same moment:

```java run jvm
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.Instant;

public class Main {
    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("report", ".txt");
        try {
            Files.writeString(file, "report");
            Files.setLastModifiedTime(file, FileTime.from(
                    Instant.parse("2026-03-01T10:00:00Z")));

            BasicFileAttributes a = Files.readAttributes(
                    file, BasicFileAttributes.class);
            System.out.println("size:      " + a.size());
            System.out.println("directory: " + a.isDirectory());
            System.out.println("modified:  " + a.lastModifiedTime());
        } finally {
            Files.delete(file);
        }
    }
}
```
```output
size:      6
directory: false
modified:  2026-03-01T10:00:00Z
```

Programs use the modification time to decide whether to reread the settings or rebuild a project. But do not trust it blindly: as you can see, it can be set to anything.

And remember that any answer from the file system is out of date the moment you receive it. `Files.exists` returned `true`, and by the next line the file may be gone. So do not ask for permission: do it and handle the exception.

## Path traversal: when a stranger supplies the address

A server hands out files from the directory `/srv/data` and takes the name from the request. One line of code, `base.resolve(name)`, and a security hole the size of the whole disk:

```java run
import java.nio.file.Path;

public class Main {
    static final Path BASE = Path.of("/srv/data");

    static Path naive(String name) {
        return BASE.resolve(name).normalize();
    }

    static Path safe(String name) {
        Path result = BASE.resolve(name).normalize();
        if (!result.startsWith(BASE)) {
            throw new SecurityException("outside the directory: " + name);
        }
        return result;
    }

    public static void main(String[] args) {
        System.out.println(naive("../../etc/passwd"));
        System.out.println(safe("reports/2026.txt"));
        for (String evil : new String[] {
                "../../etc/passwd", "/etc/passwd", "../data-secret/x"}) {
            try {
                System.out.println(safe(evil));
            } catch (SecurityException e) {
                System.out.println(e.getMessage());
            }
        }
    }
}
```
```output
/etc/passwd
/srv/data/reports/2026.txt
outside the directory: ../../etc/passwd
outside the directory: /etc/passwd
outside the directory: ../data-secret/x
```

The attack is called **path traversal**. The defence has three steps, and their order matters: append, *normalise*, and only then check that the result is still inside the base. Checking the name for `..` is not enough, because an absolute path gets through without any dots. The third case shows why the check is done on a `Path`: as a string, `/srv/data-secret/x` does start with `/srv/data`.

The same mistake occurs when unpacking archives: the file names inside a ZIP are also written by a stranger, and an entry `../../.bashrc` is entirely possible there. It even has a name of its own, Zip Slip.

> [!NOTE]
> `normalize` works on paper and knows nothing about symbolic links. If attackers can create files in the directory itself, they will put a link there that points outside. Then you need `toRealPath()`, which goes to the disk and resolves the links but requires the file to exist.

:::quiz
A developer chose this protection: `if (name.contains("..")) reject();`, followed by `base.resolve(name)`. Is that enough?
- [ ] Yes, without `..` there is no way out of the directory
- [x] No, an absolute path such as `/etc/passwd` passes the check and replaces the base
- [ ] No, because `resolve` cannot work with strings supplied by users
- [ ] Yes, but only if `base` is absolute
! `resolve` with an absolute argument returns the argument itself. Besides, such a check would reject the innocent name `report..txt`. It is safer to check the *result*: normalise it and ask `startsWith(base)`.
:::

:::exercise Sorting out by extension
Complete the method `sizeByExtension(Path root)`. It walks a directory together with the nested ones and returns a `Map` in which the key is a file extension (the part of the name after the last dot) and the value is the total size of such files in bytes. Count files without a dot in the name under the key `-`. The keys must come in alphabetical order.

@hint The stream from `Files.walk` has to be closed with `try (...)`.
@hint A `TreeMap` keeps its keys ordered, and `map.merge(key, size, Long::sum)` adds up.
@hint If you iterate with `for (Path p : (Iterable<Path>) stream::iterator)`, `Files.size` will not need a `try` inside a lambda.

```java starter jvm
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

public class Main {
    static Map<String, Long> sizeByExtension(Path root)
            throws IOException {
        Map<String, Long> result = new TreeMap<>();
        // TODO
        return result;
    }

    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory("sizes");
        Files.createDirectories(root.resolve("a/b.d"));
        Files.write(root.resolve("one.txt"), new byte[10]);
        Files.write(root.resolve("a/two.txt"), new byte[5]);
        Files.write(root.resolve("a/b.d/pic.old.png"), new byte[300]);
        Files.write(root.resolve("a/Makefile"), new byte[7]);
        sizeByExtension(root).forEach((ext, size) ->
                System.out.println(ext + " " + size));
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList())
                Files.delete(p);
        }
    }
}
```
```java solution jvm
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

public class Main {
    static Map<String, Long> sizeByExtension(Path root)
            throws IOException {
        Map<String, Long> result = new TreeMap<>();
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : (Iterable<Path>) all::iterator) {
                if (!Files.isRegularFile(p)) continue;
                String name = p.getFileName().toString();
                int dot = name.lastIndexOf('.');
                String ext = dot < 0 ? "-" : name.substring(dot + 1);
                result.merge(ext, Files.size(p), Long::sum);
            }
        }
        return result;
    }

    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory("sizes");
        Files.createDirectories(root.resolve("a/b.d"));
        Files.write(root.resolve("one.txt"), new byte[10]);
        Files.write(root.resolve("a/two.txt"), new byte[5]);
        Files.write(root.resolve("a/b.d/pic.old.png"), new byte[300]);
        Files.write(root.resolve("a/Makefile"), new byte[7]);
        sizeByExtension(root).forEach((ext, size) ->
                System.out.println(ext + " " + size));
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList())
                Files.delete(p);
        }
    }
}
```
```output
- 7
png 300
txt 15
```
:::

## Summary

- `Path` describes an address and does not touch the disk; `Files` performs actions and explains failures with exceptions.
- Paths are put together with `resolve`; an absolute argument replaces the base entirely.
- The streams `lines`, `list` and `walk` hold a resource, so they have to be closed.
- Safe saving: a temporary file next to the target, then `move` with `ATOMIC_MOVE`.
- When a path comes from a stranger, append it, normalise it and check it with `startsWith`, on the `Path` itself.

Streams read a file from beginning to end, while a database needs to jump straight into the middle and change four bytes. That is what channels and buffers are for.
