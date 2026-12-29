# Class loading

Sooner or later you will meet a message in some server's log that makes you rub your eyes:

```text
java.lang.ClassCastException: class shop.Order cannot be cast
to class shop.Order (shop.Order is in unnamed module of loader
'plugin-7' @5e2de80c; shop.Order is in unnamed module of
loader 'app')
```

An order cannot be cast to an order. The same name, the same file, even the very same bytes, and yet the JVM insists that these are two different classes. It is right, too. By the end of the lesson you will be able to cause this error on purpose and, more importantly, you will understand why without it there would be no plugins, no application servers and no safe standard library.

First, let us drop the familiar idea that a program is "loaded" first and "executed" afterwards. The `.class` files lie on the disk until they are needed. The JVM reads them one at a time, at the moment the code first refers to them. Even the shortest program pulls in hundreds of library classes:

```java run jvm
import java.lang.management.ManagementFactory;

public class Main {
    static class Rare {
        static String word() { return "here I am"; }
    }

    public static void main(String[] args) {
        var classes = ManagementFactory.getClassLoadingMXBean();
        System.out.println("at start: "
                + classes.getLoadedClassCount());

        long before = classes.getTotalLoadedClassCount();
        System.out.println(Rare.word());
        long after = classes.getTotalLoadedClassCount();
        System.out.println("added: " + (after - before));
    }
}
```
```output any
at start: 768
here I am
added: 2
```

The class `Rare` did not appear in memory until we asked it for a word. The increase can be larger than one: along the way the JVM loads helper classes of its own.

## Three steps from file to life

A class goes through three stages, and the JVM specification draws a clear line between them:

```text
 loading           linking                initialisation
┌────────────┐   ┌─────────────────┐    ┌───────────────┐
│ find the   │   │ verification    │    │ values of     │
│ bytes,     │──▶│ preparation     │───▶│ static fields │
│ make a     │   │ resolution of   │    │ and blocks    │
│ Class      │   │ references      │    │ static { }    │
└────────────┘   └─────────────────┘    └───────────────┘
```

**Loading** finds the bytes of a class and turns them into an object of type `Class`. The JVM does not care where the bytes came from: a disk, a JAR archive, the network, an ordinary array.

**Linking** has three parts:

- *verification*: the verifier proves that the bytecode will not break the JVM. We met it at the start of the course;
- *preparation*: space is set aside for the static fields and filled with zeros, `false` and `null`;
- *resolution*: symbolic references such as "the method `word` of class `Rare`" are replaced with direct ones. HotSpot does this lazily, when an instruction runs for the first time.

**Initialisation** runs what you wrote yourself: static field assignments and `static` blocks, from top to bottom.

The difference between preparation and initialisation can be seen with the naked eye. Here is a class with a hidden trap:

```java run
public class Main {
    static class Settings {
        static final Settings INSTANCE = new Settings();
        static int limit = 100;

        final int copy;
        Settings() { copy = limit; }
    }

    public static void main(String[] args) {
        System.out.println("limit = " + Settings.limit);
        System.out.println("copy  = " + Settings.INSTANCE.copy);
    }
}
```
```output
limit = 100
copy  = 0
```

When the constructor read `limit`, preparation had already happened, but the line `limit = 100` had not had its turn yet. So the constructor found a zero there. Swap the two lines and both numbers become a hundred.

You can also separate the stages by hand. The three-argument version of `Class.forName` lets you load a class *without* initialising it:

```java run
public class Main {
    public static void main(String[] args) throws Exception {
        ClassLoader loader = Main.class.getClassLoader();

        Class<?> type = Class.forName("Heavy", false, loader);
        System.out.println("loaded: " + type.getName());

        Class.forName("Heavy", true, loader);
        System.out.println("now initialised as well");
    }
}

class Heavy {
    static { System.out.println("  static block running"); }
}
```
```output
loaded: Heavy
  static block running
now initialised as well
```

Initialisation happens exactly once, and the JVM takes an internal lock for it. If two threads touch a class for the first time simultaneously, one runs the `static` block and the other waits. This is precisely what the lazy singleton from the chapter on multithreading relies on.

:::quiz
A class contains `static int retries = 5;`. What is `retries` after preparation but before initialisation?
- [ ] 5, because the value is recorded in the class file
- [x] 0
- [ ] The field does not exist yet, so reading it would be an error
- [ ] Whatever random number was lying in memory
! Preparation sets aside the space and fills it with zeros; the five is written later, by initialisation. Only `static final` constants whose value the compiler knows look different: `javac` puts the number itself wherever they are read. Java fields never contain random garbage.
:::

## Who brings the bytes

Loading is the job of special objects called **class loaders**. An ordinary JVM has at least three of them, and they form a chain:

```java run jvm
import java.sql.Driver;

public class Main {
    public static void main(String[] args) {
        System.out.println("String:  "
                + String.class.getClassLoader());
        System.out.println("Driver:  "
                + Driver.class.getClassLoader().getName());

        ClassLoader loader = Main.class.getClassLoader();
        while (loader != null) {
            System.out.println("  " + loader.getClass().getSimpleName());
            loader = loader.getParent();
        }
        System.out.println("  null");
    }
}
```
```output any
String:  null
Driver:  platform
  URLClassLoader
  AppClassLoader
  PlatformClassLoader
  null
```

- **Bootstrap** brings the core of the library: the module `java.base` with `Object`, `String` and the collections, plus several other JDK modules such as `java.logging` and `java.desktop`. It is written not in Java but inside the JVM itself, so instead of an object you get `null`.
- **Platform** is responsible for many other JDK modules, for example `java.sql` and `java.net.http`.
- **Application** reads your classpath (and a few modules with JDK tools).

On a computer the chain would start with `AppClassLoader`. Here there is one more in front of it: JavaDroid compiles the example on the fly and loads it through a separate `URLClassLoader`. So you have been using an extra class loader for a long time without noticing.

### Ask your parent first

When a loader is asked for a class, it does not rush off to look for a file. The rule is different: ask your *parent* first, and look yourself only if the parent found nothing. This is **delegation**. Here is what `ClassLoader.loadClass` does once the details are stripped away:

```java
protected Class<?> loadClass(String name) throws ClassNotFoundException {
    Class<?> found = findLoadedClass(name);   // loaded it already?
    if (found == null) {
        try {
            found = parent.loadClass(name);   // ask the parent
        } catch (ClassNotFoundException e) {
            found = findClass(name);          // look for it ourselves
        }
    }
    return found;
}
```

Let us follow the application loader as it looks for `java.lang.String`:

```text
 Application    "String?"      ──▶  I'll ask my parent
 Platform       "String?"      ──▶  I'll ask my parent
 Bootstrap      "Got String!"  ──▶  Class<String>
                                       │
 Application  ◀────────────────────────┘
```

Why such ceremony? First, for the sake of **safety**. Suppose somebody put their own `java.lang.String` on your classpath, one that sends passwords to its owner. It will not work: the question always reaches Bootstrap, and Bootstrap has the real one. Second, for the sake of **unity**. All parts of a program, whichever loaders brought them, get the same `String` and can exchange strings.

What if we do not ask the parent and define the class ourselves? The JVM has thought of that too:

```java run jvm
public class Main {
    static class Burglar extends ClassLoader {
        void breakIn() {
            byte[] anything = new byte[10];
            defineClass("java.lang.Evil", anything, 0, 10);
        }
    }

    public static void main(String[] args) {
        try {
            new Burglar().breakIn();
        } catch (SecurityException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
Prohibited package name: java.lang
```

It did not even get as far as the bytes: a name starting with `java.` was reason enough to refuse.

:::quiz
A JAR containing a forged file `java/util/ArrayList.class` has found its way onto your classpath. Which `ArrayList` does a program started in the usual way get?
- [ ] The forged one, because the classpath is checked first
- [ ] Both, depending on who does the importing
- [x] The standard one, because the request reaches Bootstrap first
- [ ] Neither: the JVM refuses to start
! The application loader asks its parent, the parent asks its own, and Bootstrap hands over the real class. The forgery simply never gets its turn. The JVM does not complain either, because it never even saw the extra file.
:::

> [!NOTE]
> Since modules arrived in Java 9 the built-in loaders have been a little cleverer. Every JDK package is assigned to a particular module, and the module to a loader, so a request for `java.sql.Driver` goes straight to the right one. The aim is the same: a system class always comes from one place. The base `ClassLoader` that you extend works exactly as shown above.

## Writing our own loader

To make your own loader, extend `ClassLoader` and override `findClass`: get the bytes from somewhere and pass them to `defineClass`. Delegation comes to you by inheritance.

We need an exception to the rule. We want one particular class to be loaded *afresh*, even though the parent already has it. So we override `loadClass`: for the chosen name we do the work ourselves, for everything else we ask the parent. The bytes will come from the program's own `.class` file, which is a resource like any other, just like a picture.

```java run jvm
import java.io.IOException;
import java.io.InputStream;

public class Main {
    public interface Greeter { String greet(); }

    public static class Polite implements Greeter {
        static int calls;
        public String greet() { return "greeting no. " + ++calls; }
    }

    static class Fresh extends ClassLoader {
        private final String own;

        Fresh(String own) {
            super(Main.class.getClassLoader());
            this.own = own;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve)
                throws ClassNotFoundException {
            if (!name.equals(own)) return super.loadClass(name, resolve);
            Class<?> ready = findLoadedClass(name);
            if (ready != null) return ready;
            byte[] code = bytesOf(name);
            return defineClass(name, code, 0, code.length);
        }
    }

    static byte[] bytesOf(String name) {
        try (InputStream in = Main.class.getResourceAsStream(
                "/" + name + ".class")) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void main(String[] args) throws Exception {
        String name = Polite.class.getName();
        Class<?> a = new Fresh(name).loadClass(name);
        Class<?> b = new Fresh(name).loadClass(name);

        System.out.println(a.getName() + " and " + b.getName());
        System.out.println("same class? " + (a == b));

        Greeter first = (Greeter) a.getConstructor().newInstance();
        Greeter second = (Greeter) b.getConstructor().newInstance();
        System.out.println(first.greet() + ", " + first.greet());
        System.out.println(second.greet());

        System.out.println("is it Polite? " + (first instanceof Polite));
    }
}
```
```output
Main$Polite and Main$Polite
same class? false
greeting no. 1, greeting no. 2
greeting no. 1
is it Polite? false
```

The real `loadClass` also takes the lock `getClassLoadingLock(name)`, so that two threads do not define the same class at once. We have only one thread, so we left it out.

Now for the result. Several important things happened here. Let us take them in turn.

**There are now three classes.** One `Polite` was loaded in the usual way, and our loaders made two more. The bytes are the same, the names are the same, but the `Class` objects are different. To the JVM the identity of a class is a *pair*: its name and the loader that defined it.

**Each has its own static fields.** The `calls` counter of the second class knows nothing about the first two calls. "One for the whole program" really means "one per class", and there are now several classes with this name.

**`instanceof` says `false`.** In the program text `Polite` is the class seen by the loader of `Main`. The object belongs to a different one. This is exactly where the message about an order that cannot be cast to an order came from.

**The `Greeter` interface, however, is shared.** Our `Fresh` loader did not touch it but asked the parent for it. That is why the cast to `Greeter` works. Remember this picture, because every plugin system stands on it:

```text
          parent: shared interface Greeter
             ▲                      ▲
             │                      │
         loader 1               loader 2
      Polite (its own        Polite (its own
      copy and statics)      copy and statics)
```

The contract lives at the top, with the common parent. The implementations are below, isolated from each other. One plugin can have version 1.0 of a library and another version 3.0, and they will not quarrel.

> [!WARNING]
> If you put the plugin's implementation on the main program's classpath *as well*, delegation will find it in the parent, and all the isolation silently disappears. And if a plugin brings its own copy of the `Greeter` interface, the cast fails with that same strange error. Whatever is shared must exist in exactly one place.

:::quiz
The object `o` was created from the class `shop.Order`, loaded by a plugin's class loader. The main program has a `shop.Order` of its own and executes `(Order) o`. When does this work?
- [ ] Always, because the full class names are the same
- [ ] When the bytes of the two files match down to the last one
- [ ] When the class has a `serialVersionUID`
- [x] When the plugin's loader did not define the class itself but took it from the common parent
! The JVM compares neither names nor bytes but the `Class` objects themselves. They are the same only if the class was defined by the same loader. `serialVersionUID` is about serialisation, not about casts.
:::

## Hot swapping

A class the JVM has already defined cannot be "re-read" from disk: its loader will keep handing out the same copy whatever you do to the file. But nothing stops you from taking a *new* loader. The old one, along with the old classes, is left to itself, and as soon as the last references to it are gone the garbage collector clears it away. This is how an application on a server is reloaded without stopping the process.

A new version of a class normally comes from a compiler. To avoid dragging a compiler into the lesson we will be sneakier and patch the bytes. The string `"v1"` sits in the class file as plain text, so let us replace it with `"v2"`, which has the same length.

```java run jvm
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

public class Main {
    public static class Plugin implements Supplier<String> {
        public String get() { return "running plugin-v1"; }
    }

    static class PluginLoader extends ClassLoader {
        private final byte[] code;

        PluginLoader(byte[] code) {
            super(ClassLoader.getPlatformClassLoader());
            this.code = code;
        }

        @Override
        protected Class<?> findClass(String name) {
            return defineClass(name, code, 0, code.length);
        }
    }

    @SuppressWarnings("unchecked")
    static Supplier<String> start(byte[] code) throws Exception {
        Class<?> type = new PluginLoader(code).loadClass("Main$Plugin");
        return (Supplier<String>) type.getConstructor().newInstance();
    }

    public static void main(String[] args) throws Exception {
        byte[] v1;
        try (InputStream in =
                Main.class.getResourceAsStream("/Main$Plugin.class")) {
            v1 = in.readAllBytes();
        }
        var latin = StandardCharsets.ISO_8859_1;
        byte[] v2 = new String(v1, latin)
                .replace("plugin-v1", "plugin-v2").getBytes(latin);

        Supplier<String> plugin = start(v1);
        System.out.println(plugin.get());

        Supplier<String> old = plugin;
        plugin = start(v2);              // "updated" on the fly
        System.out.println(plugin.get());
        System.out.println("the old one is still alive: " + old.get());
    }
}
```
```output
running plugin-v1
running plugin-v2
the old one is still alive: running plugin-v1
```

This time we overrode only `findClass` and made the platform loader the parent. It knows nothing about `Main$Plugin`, so delegation honestly fails to find the class and comes back to us. The standard `Supplier` serves as the shared contract here.

The last line shows the dark side as well. As long as a reference to *one* object of the old version remains somewhere, its class lives on, and with it the loader, and with that **all** the classes the loader ever defined:

```text
 old ─▶ object ─▶ Class ─▶ loader ─▶ all of its classes
```

A forgotten thread or listener keeps an entire application in memory. After a dozen reloads Metaspace runs out. Now you know where the `OutOfMemoryError: Metaspace` in the chapter on errors came from.

> [!DEEP]
> Can we do without the extra loaders? A debugger can replace *method bodies* in a class that is already loaded, but it will not let you add a field or a method. And for classes that libraries generate by the hundred there is an even lighter way: hidden classes (`Lookup.defineHiddenClass`, Java 15). They cannot be found by name and can disappear earlier than their loader. The classes behind your lambdas, by the way, are hidden too.

## When the class is not there

The two errors that get confused most often are now easy to tell apart by stage:

- `ClassNotFoundException`: somebody *asked for a class by name*, for example through `Class.forName` or `loadClass`, and the whole chain answered "never heard of it". It is a checked exception: the name came from outside, so the failure is to be expected.
- `NoClassDefFoundError`: the class *was there* at compile time and the code refers to it, but when the reference was resolved the class was missing. Or it is there, but its initialisation has already failed once.

If in a complex system a class "is definitely there, but the JVM cannot see it", ask: *which loader is looking for it?* A parent does not see its child's classes, and that is most often the cause. When a library from an upper loader has to reach your classes, it uses the thread's **context class loader**, `Thread.currentThread().getContextClassLoader()`. Whoever started the application puts it there.

## And on Android

ART works with DEX, so `defineClass` with `.class` bytes does not work there and throws `UnsupportedOperationException`. The loaders themselves exist, and the principle of delegation is the same:

- `BootClassLoader` brings the system classes;
- `PathClassLoader` reads your application's APK;
- `DexClassLoader` loads code from an arbitrary file, and `InMemoryDexClassLoader` (Android 8) straight from memory.

This is exactly how JavaDroid runs the examples in this course that are not marked JVM: ECJ produces `.class` files, D8 turns them into DEX, and `DexClassLoader` brings the result into the live process of the app.

> [!WARNING]
> Code loaded on the fly runs with all the permissions of your application. That is why Android 14 requires such a DEX file to be read-only, and Google Play policy forbids downloading executable code from outside the store.

:::exercise The encrypted class
The array `vault` contains the bytes of the class `Main$Secret`, but every byte has been changed with the operation `^ KEY`. Complete the method `findClass` in `VaultLoader`:

- if the name is not `Main$Secret`, throw a `ClassNotFoundException` with that name;
- otherwise decrypt the bytes into a *new* array (`^ KEY` once more) and define the class.

The rest of the program is ready. A correct solution prints the secret and a message about the unknown class.

@hint `^` applied twice with the same key gives back the original value: `(byte) (b ^ KEY)`.
@hint The result of `findClass` is whatever `defineClass(name, plain, 0, plain.length)` returned.

```java starter jvm
import java.io.InputStream;
import java.util.concurrent.Callable;

public class Main {
    static final int KEY = 0x5A;

    public static class Secret implements Callable<String> {
        public String call() { return "treasure under the old lime tree"; }
    }

    static class VaultLoader extends ClassLoader {
        private final byte[] vault;

        VaultLoader(byte[] vault) {
            super(ClassLoader.getPlatformClassLoader());
            this.vault = vault;
        }

        @Override
        protected Class<?> findClass(String name)
                throws ClassNotFoundException {
            throw new ClassNotFoundException("TODO");
        }
    }

    static byte[] lock() throws Exception {
        try (InputStream in =
                Main.class.getResourceAsStream("/Main$Secret.class")) {
            byte[] code = in.readAllBytes();
            for (int i = 0; i < code.length; i++) code[i] ^= KEY;
            return code;
        }
    }

    public static void main(String[] args) throws Exception {
        VaultLoader loader = new VaultLoader(lock());
        for (String name : new String[]{"Main$Secret", "Main$Gold"}) {
            try {
                Class<?> type = loader.loadClass(name);
                Object secret = type.getConstructor().newInstance();
                System.out.println(((Callable<?>) secret).call());
            } catch (ClassNotFoundException e) {
                System.out.println("not found: " + e.getMessage());
            }
        }
    }
}
```
```java solution jvm
import java.io.InputStream;
import java.util.concurrent.Callable;

public class Main {
    static final int KEY = 0x5A;

    public static class Secret implements Callable<String> {
        public String call() { return "treasure under the old lime tree"; }
    }

    static class VaultLoader extends ClassLoader {
        private final byte[] vault;

        VaultLoader(byte[] vault) {
            super(ClassLoader.getPlatformClassLoader());
            this.vault = vault;
        }

        @Override
        protected Class<?> findClass(String name)
                throws ClassNotFoundException {
            if (!name.equals("Main$Secret")) {
                throw new ClassNotFoundException(name);
            }
            byte[] plain = new byte[vault.length];
            for (int i = 0; i < plain.length; i++) {
                plain[i] = (byte) (vault[i] ^ KEY);
            }
            return defineClass(name, plain, 0, plain.length);
        }
    }

    static byte[] lock() throws Exception {
        try (InputStream in =
                Main.class.getResourceAsStream("/Main$Secret.class")) {
            byte[] code = in.readAllBytes();
            for (int i = 0; i < code.length; i++) code[i] ^= KEY;
            return code;
        }
    }

    public static void main(String[] args) throws Exception {
        VaultLoader loader = new VaultLoader(lock());
        for (String name : new String[]{"Main$Secret", "Main$Gold"}) {
            try {
                Class<?> type = loader.loadClass(name);
                Object secret = type.getConstructor().newInstance();
                System.out.println(((Callable<?>) secret).call());
            } catch (ClassNotFoundException e) {
                System.out.println("not found: " + e.getMessage());
            }
        }
    }
}
```
```output
treasure under the old lime tree
not found: Main$Gold
```
:::

The protection in this exercise, by the way, is purely decorative. The key lies right next to the lock, and the decrypted class can be taken out of memory with an ordinary debugger.

## Summary

- A class goes through loading, linking and initialisation, and all of it happens lazily, when first needed.
- Preparation fills the static fields with zeros, and initialisation writes your values. It runs once, under a lock.
- Class loaders form a chain and ask the parent first. That is why `java.lang.String` cannot be replaced.
- The identity of a class is its name together with its loader. The same bytes from two loaders give two different classes with separate static fields.
- Hot swapping means a new loader, not a re-read class. The old version lives as long as somebody refers to it.

The class is loaded; time to create objects. The next lesson shows how many bytes they really take and where exactly they live in the JVM's memory.
