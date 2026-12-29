# Class loading and linkage errors

The program compiled without a single warning. It passed the tests. You gave it to a friend, who launched it and sent you a screenshot:

```text
Exception in thread "main" java.lang.NoSuchMethodError:
    'java.lang.String com.example.Report.title()'
```

What do you mean, "no such method"? The compiler checks that sort of thing first of all! It does, but on *your* computer and with *your* version of the library. Your friend has a different one.

A Java program is not glued into one file for ever. Classes live apart, refer to each other **by name**, and the JVM connects them at the moment of first use. This gives enormous flexibility: you can update one library without touching the rest. It also has a price: the parts may fail to match. When that happens, you see a `LinkageError` or one of its relatives.

## What happens before the first call

A class goes through three stages on its way from file to work:

```text
loading ──────► linking ─────────────► initialisation
find the        verify the bytecode,   run static fields
bytes and       find other classes     and static blocks
read them       and methods by name
     │                │                      │
ClassNotFound…   VerifyError            ExceptionInInit…
NoClassDef…      NoSuchMethodError
Unsupported…
```

All of it is done **lazily**. The JVM does not look for a class until it is really needed. That is why a program with a missing part can work cheerfully for half a day, until somebody presses the "Print" button. We will study this mechanism in detail in the chapter on the JVM; here we learn to read its complaints.

## ClassNotFoundException: asked for by name

Let us start with the pair that is confused most often. The first is `ClassNotFoundException`. It is a checked *exception*, not an `Error`. It arises when the program itself asks to find a class by a name written in a string:

```java run
String[] names = {"java.util.ArrayList", "com.example.Ghost"};
for (String name : names) {
    try {
        Class<?> type = Class.forName(name);
        System.out.println("found: " + type.getSimpleName());
    } catch (ClassNotFoundException e) {
        System.out.println("missing: " + name);
    }
}
```
```output
found: ArrayList
missing: com.example.Ghost
```

A name in a string is data: from a configuration, from the user, from a list of plugins. Somebody may have misspelt it. The compiler cannot check a string, so the situation is foreseeable, and you are made to handle it.

## NoClassDefFoundError: promised but absent

The second of the pair is `NoClassDefFoundError`. Here nobody was looking anything up by a string. The code contained an ordinary `new Printer()`, the compiler *saw* that class, and at run time it was gone.

Let us arrange such a disappearance on purpose. We will write a small class loader that pretends the class `Printer` is not on the disk. The details of the loader do not matter now; look at the `main` method and at the output.

```java run jvm
import java.io.IOException;
import java.io.InputStream;

public class Main {
    public static class Printer {
        public void print(String text) { System.out.println(text); }
    }

    public static class Office implements Runnable {
        public void run() {
            System.out.println("the office is open");
            new Printer().print("report");
        }
    }

    /** Loads Office itself, but says "missing" about Printer. */
    static class Forgetful extends ClassLoader {
        Forgetful() { super(Main.class.getClassLoader()); }

        @Override
        protected Class<?> loadClass(String name, boolean resolve)
                throws ClassNotFoundException {
            if (name.endsWith("$Printer")) {
                throw new ClassNotFoundException(name);
            }
            if (!name.endsWith("$Office")) {
                return super.loadClass(name, resolve);
            }
            String file = name.replace('.', '/') + ".class";
            try (InputStream in = getResourceAsStream(file)) {
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Class<?> type = new Forgetful().loadClass("Main$Office");
        Runnable office =
                (Runnable) type.getDeclaredConstructor().newInstance();
        try {
            office.run();
        } catch (NoClassDefFoundError e) {
            System.out.println(e);
            System.out.println("cause: " + e.getCause());
        }
    }
}
```
```output
the office is open
java.lang.NoClassDefFoundError: Main$Printer
cause: java.lang.ClassNotFoundException: Main$Printer
```

The office opened! The class `Office` was loaded, the method `run` started working, and only when it came to the printer did everything fall over. There it is, laziness in action. And the cause shows that inside the JVM the same search took place and ended in a `ClassNotFoundException`.

| | `ClassNotFoundException` | `NoClassDefFoundError` |
|---|---|---|
| Kind | a checked exception | an `Error`, a descendant of `LinkageError` |
| Who was looking | your code, by a string | the JVM, by a reference in the bytecode |
| At compile time | the class may not have existed | the class was there |
| Typical cause | a wrong name, a missing driver | somebody forgot to put a `.jar` next to the program |

In `NoClassDefFoundError` messages you often see names with slashes: `com/example/Printer`. That is how classes are called inside bytecode.

:::quiz
A program was compiled with the library `charts.jar` but launched without it. When does the error appear?
- [ ] Right at launch, before `main`
- [x] When execution first reaches code that needs a class from `charts.jar`
- [ ] Never: the compiler built the necessary classes into the program
- [ ] During the next compilation
! Classes are looked up lazily, so a program can work without the charts until somebody opens the page with a chart. The exact moment depends on the JVM: it is allowed to link a class a little earlier, but not obliged to. The compiler does not build other people's classes into the program; it only records their names.
:::

## An error that changes its face

The next story is worth remembering: whole days have been lost to it. A class reads its settings in a static field, and the settings are damaged.

```java run jvm
public class Main {
    static class Config {
        static final int PORT = Integer.parseInt("80a80");

        static int port() { return PORT; }
    }

    public static void main(String[] args) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                System.out.println(Config.port());
            } catch (LinkageError e) {
                System.out.println(attempt + ": " + e);
                System.out.println("   cause: " + e.getCause());
            }
        }
    }
}
```
```output
1: java.lang.ExceptionInInitializerError
   cause: java.lang.NumberFormatException: For input string: "80a80"
2: java.lang.NoClassDefFoundError: Could not initialize class Main$Config
   cause: java.lang.ExceptionInInitializerError: Exception java.lang.NumberFormatException: For input string: "80a80" [in thread "main"]
```

The first access starts the initialisation of the class. It fails with an exception, and the JVM wraps that in an `ExceptionInInitializerError`. It wraps it because the class can be accessed from anywhere, and that code has no idea about any numbers.

After that the class is marked as **broken for good**. By the specification, initialisation happens once, and there is no second attempt. Every later access gives a different error class: `NoClassDefFoundError: Could not initialize class`. Even though the class file is right there!

Now picture a server log. The first error happened at night and got lost among thousands of lines, or somebody swallowed it. In the morning you see hundreds of `NoClassDefFoundError` and look for a lost `.jar` that nobody lost.

> [!TIP]
> When you see the words `Could not initialize class`, do not look for a file. Scroll the log back to the *first* `ExceptionInInitializerError`. Since Java 18 (and in recent updates of Java 17) HotSpot helps: the original cause is kept and shown in `getCause()`, as in our output.

The moral for the author of a class: do not do things that may fail in static fields. Reading files, parsing other people's data and opening connections belong in an ordinary method, where you can throw an understandable exception and try again.

## NoSuchMethodError: a version conflict

Back to the screenshot from the beginning of the lesson. When the compiler sees `report.title()`, it writes the full description of the method into the bytecode: class `Report`, name `title`, no parameters, returns `String`. This is text, not an address. At run time the JVM takes the `Report` that *is there* and looks for exactly that method in it.

There are several reasons why it may be missing:

- an older version of the library is running, and the method is not in it yet;
- a newer version renamed or removed it;
- **the return type** or a parameter type **was changed**: it used to be `int size()` and became `long size()`.

The last reason surprises people most. In source code `long total = list.size();` works with both versions. But in bytecode the return type is part of the method's description, so the old program looks for a `size()` with `int` and does not find it. Recompile, and everything works without a single edit. Such a change is said to be **source compatible but binary incompatible**.

In large projects the conflict arises all by itself. Your application needs libraries A and B, both use C, but A counts on C 1.0 and B on C 2.0. Only one version will be on the classpath, and somebody will be out of luck:

```text
application ─┬─► A ──► C 1.0  ┐
             │                ├─ only one will remain
             └─► B ──► C 2.0  ┘
```

Build tools such as Gradle can show this tree and choose a version. Next to `NoSuchMethodError` the family has `NoSuchFieldError`, `AbstractMethodError` (a class does not implement a method that appeared in a new version of an interface) and `IncompatibleClassChangeError` (what used to be a class became an interface). The diagnosis is the same for all of them: *compiled against one thing, launched with another*.

:::quiz
After a library is updated to version 3.0, the program crashes with `NoSuchMethodError: 'int com.lib.Box.size()'`. The 3.0 documentation does list a `size()` method. Which explanation is the most likely?
- [ ] The method became private, and the program forgot to call `setAccessible`
- [ ] The documentation is lying
- [ ] The JVM damaged its class cache and has to be reinstalled
- [x] In 3.0 the method returns a different type, and the program was not recompiled
! The message is looking for precisely `int size()`. If the method now returns `long`, then to the bytecode it is a *different* method. Recompiling with the new library will update the reference. A private method would give a different error, `IllegalAccessError`.
:::

## UnsupportedClassVersionError: the JVM has fallen behind

Every `.class` file begins with the magic number `CA FE BA BE` (it reads "cafe babe", a joke by the creators of Java), followed by the version of the format. The major version number grows by one with every release of Java. The JVM reads all older formats and politely declines the newer ones:

```text
UnsupportedClassVersionError: Main has been compiled by a more
recent version of the Java Runtime (class file version 65.0),
this version of the Java Runtime only recognizes class file
versions up to 61.0
```

Translating this is easy once you know one formula: **Java version = number − 44**. Here the class was built for Java 21 and is being launched on Java 17.

| Number | Java | Number | Java |
|---|---|---|---|
| 52 | 8 | 65 | 21 |
| 55 | 11 | 69 | 25 |
| 61 | 17 | 70 | 26 |

Let us look at a class of our own. It lies close by, and you can read it like any other bytes:

```java run jvm
import java.io.DataInputStream;
import java.io.IOException;

public class Main {
    public static void main(String[] args) throws IOException {
        try (DataInputStream in = new DataInputStream(
                Main.class.getResourceAsStream("Main.class"))) {
            int magic = in.readInt();
            int minor = in.readUnsignedShort();
            int major = in.readUnsignedShort();
            System.out.println(Integer.toHexString(magic));
            System.out.println("format " + major + "." + minor
                    + " → Java " + (major - 44));
        }
    }
}
```
```output any
cafebabe
format 65.0 → Java 21
```

It can be fixed from either side: update the JVM on the machine where the program runs, or build the program for an older version with the flag `javac --release 17`. This flag does more than `-target`: it also stops you from using library methods that Java 17 did not have.

> [!NOTE]
> On Android `.class` files never reach the device: a tool called D8 turns them into a format of its own, DEX. So you will not meet `UnsupportedClassVersionError` there. Its role is played by `NoSuchMethodError`, when an application calls a method added in a newer version of the system than the one on the phone.

## Rare guests

**`VerifyError`.** Before using bytecode the JVM checks it: does it take more from the operand stack than was put there, does it slip in a number in place of a reference? A sound Java compiler does not produce anything like that. If you see a `VerifyError`, somebody has most likely *reworked* the bytecode after the compiler: an obfuscator, a proxy generator, a build tool. Occasionally the culprit is our old friend the version conflict: a library changed the ancestors of a class, and the types in the old bytecode no longer add up. Look there, not in your own code.

**`UnsatisfiedLinkError`.** Methods with the word `native` are written in another language, usually C or C++, and live in a separate library (`.so` on Android and Linux, `.dll` on Windows). If the library is missing or does not contain the function needed, the call has nowhere to go:

```java run jvm
public class Main {
    static native int fastAdd(int a, int b);

    public static void main(String[] args) {
        try {
            System.out.println(fastAdd(2, 2));
        } catch (UnsatisfiedLinkError e) {
            System.out.println("no implementation: " + e.getMessage());
            System.out.println("fallback: " + (2 + 2));
        }
    }
}
```
```output
no implementation: 'int Main.fastAdd(int, int)'
fallback: 4
```

The most frequent cause on a phone is a library built for the wrong processor: for the `x86_64` of an emulator rather than the `arm64-v8a` of a real device.

The example also shows one of the few cases where catching a `LinkageError` is appropriate: that part of the program is *optional*, and there is a fallback. This is what libraries do when they try a fast implementation and, if it does not work out, take the slow one.

:::exercise Which Java is it
Complete the method `describe`, which takes the first eight bytes of a file and returns:

- `not a class` if the first four bytes are not `CA FE BA BE`;
- otherwise a string `Java N`, where N is computed from the version number. The major number is the last two bytes, the high byte first;
- if the number is less than 49, return `very old Java` instead of `Java N`.

@hint A byte in Java is signed: `(byte) 0xCA` is a negative number. To compare, use `data[0] & 0xFF`.
@hint A two-byte number: `((data[6] & 0xFF) << 8) | (data[7] & 0xFF)`.
@hint The Java version is the number minus 44.

```java starter
public class Main {
    static String describe(byte[] data) {
        return "?";   // TODO
    }

    static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }
        return result;
    }

    public static void main(String[] args) {
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 65)));
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 52)));
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 3, 0, 45)));
        System.out.println(describe(
                bytes(0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 65)));
    }
}
```
```java solution
public class Main {
    static final int[] MAGIC = {0xCA, 0xFE, 0xBA, 0xBE};

    static String describe(byte[] data) {
        for (int i = 0; i < MAGIC.length; i++) {
            if ((data[i] & 0xFF) != MAGIC[i]) return "not a class";
        }
        int major = ((data[6] & 0xFF) << 8) | (data[7] & 0xFF);
        if (major < 49) return "very old Java";
        return "Java " + (major - 44);
    }

    static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }
        return result;
    }

    public static void main(String[] args) {
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 65)));
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 52)));
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 3, 0, 45)));
        System.out.println(describe(
                bytes(0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 65)));
    }
}
```
```output
Java 21
Java 8
very old Java
not a class
```
:::

## Summary

- Classes are connected by name, at run time and lazily, so a mismatch may surface after hours of work.
- `ClassNotFoundException`: your code was looking for a class by a string. `NoClassDefFoundError`: the class was there at compile time, and now it is not.
- An exception in static initialisation first gives an `ExceptionInInitializerError` and then always `NoClassDefFoundError: Could not initialize class`. Look for the cause in the first one.
- `NoSuchMethodError` and its relatives mean that the code was compiled against one version of a library and launched with another.
- The class format number minus 44 is the Java version.

So far it was the JVM that threw `Error`s. In the last lesson of the chapter we will throw them ourselves: on purpose, early and to good effect.
