# What an Error is and why you rarely catch it

In the previous chapter we learned to catch exceptions. Let us take the skill to its limit and protect a program from everything at once:

```java
try {
    processOrder(order);
} catch (Throwable t) {
    System.out.println("Something is wrong, but we carry on");
}
```

It looks solid: `Throwable` is the very root of the tree, so nothing can fly past a `catch` like that. Now suppose that what it caught was an `OutOfMemoryError`. Memory ran out right in the middle of `processOrder`, somewhere between "take the money" and "create the order". The program cheerfully reports that it is carrying on. Carrying on with what, exactly?

This chapter is about cases like that. We will look at the second big branch under `Throwable`, the `Error` class, and see why the familiar advice from the chapter on exceptions often does not work here.

## Whose trouble is it

An `Exception` reports that something went wrong **in the program's task**: the file is missing, a number was typed in as letters, the server does not answer. The author of the code could have foreseen it, and there is usually a sensible response: ask again, retry, fall back on another option.

An `Error` reports that **the environment itself**, the one the program lives in, has broken. Memory ran out. The stack ran out. A class the code was compiled against has vanished. A check that is "always true" turned out to be false. Mostly there is no sensible response inside the program, because the program is the very thing that broke.

Think of a car journey. "The bridge is closed for repairs" is an exception, and the driver will take another route. "A wheel has come off the car" is an error, and being good at planning routes will not help.

Here is the tree with its most important branches:

```text
Throwable
├── Exception …
└── Error
    ├── VirtualMachineError        the JVM cannot work
    │   ├── OutOfMemoryError       no memory
    │   ├── StackOverflowError     no stack
    │   └── InternalError          a defect in the JVM itself
    ├── LinkageError               classes do not fit together
    │   ├── NoClassDefFoundError
    │   ├── ExceptionInInitializerError
    │   ├── UnsupportedClassVersionError
    │   └── … and a few more
    └── AssertionError             the author's belief was broken
```

Three branches, three different stories. `VirtualMachineError` says that the virtual machine ran out of resources or is faulty. `LinkageError` says that the program was put together from incompatible parts. `AssertionError` is thrown not by the JVM but by programmers themselves, when they discover the impossible. Each of them gets lessons of its own below.

> [!NOTE]
> Every `Error` is unchecked: the compiler does not ask you to catch it or to mention it in `throws`. The reason is simple. Memory or stack can run out on almost any line, so you would have to add `throws OutOfMemoryError` to every method in the world.

## You can catch it

A common myth says that an `Error` cannot be caught. It can, and with the same old `catch`. To the JVM it is just another object flying up the stack.

```java run jvm
try {
    long[] everything = new long[Integer.MAX_VALUE - 8];
    System.out.println("allocated " + everything.length);
} catch (OutOfMemoryError e) {
    System.out.println("caught: " + e);
}
System.out.println("the program is alive");

try {
    Object text = "42";
    Integer number = (Integer) text;
} catch (Exception e) {
    System.out.println("and this is an ordinary exception");
}
```
```output
caught: java.lang.OutOfMemoryError: Java heap space
the program is alive
and this is an ordinary exception
```

We asked for almost 16 gigabytes in one piece. The JVM saw that it is not allowed that much, threw an error and calmly went on. Nothing was damaged, because the array *never came into being*: memory was fine before this line, and it is fine after it.

`catch (Exception e)`, on the other hand, would not have helped here. `Error` is not a descendant of `Exception` but its neighbour in the tree, and that is no accident. The language designers separated the branches on purpose, so that the habitual "I catch all exceptions" would not swallow a breakdown of the environment.

:::quiz
The method `load()` throws a `StackOverflowError` somewhere deep inside. The call sits in `try { load(); } catch (Exception e) { … } finally { … }`. What happens?
- [ ] The `catch` runs, then the `finally`
- [ ] Neither `catch` nor `finally` runs: the JVM stops at once
- [x] The `catch` lets the error through, the `finally` runs, and the error flies on
- [ ] The compiler demands a `catch (Error e)`
! `StackOverflowError` descends from `Error`, not from `Exception`, so the `catch` block does not match. But `finally` runs on any exit from `try`, whatever is flying out of it. The compiler stays silent, because every `Error` is unchecked.
:::

## So why not catch it

Technically, then, it is all simple. The problem lies elsewhere: *what state is the program in afterwards?*

An ordinary exception comes from a known place. You can see the `throw` in the code, or you know from the documentation that `parseInt` may fail. So you write the code in such a way that nothing is left half done at that point. An `OutOfMemoryError` can jump out where you never thought of danger: in `list.add(x)`, in string concatenation, in autoboxing. The method is cut off in the middle of its work, and the object stays half changed.

Let us watch this happen in a storage class that maintains two related fields: the number of records and the records themselves.

```java run jvm
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class Archive {
        private final List<long[]> pages = new ArrayList<>();
        private int count;

        void add(int size) {
            count++;                       // already counted
            pages.add(new long[size]);     // but this may not fit
        }

        String state() {
            return "count = " + count + ", pages = " + pages.size();
        }
    }

    public static void main(String[] args) {
        Archive archive = new Archive();
        archive.add(100);
        archive.add(200);
        System.out.println(archive.state());
        try {
            archive.add(Integer.MAX_VALUE - 8);
        } catch (OutOfMemoryError e) {
            System.out.println("never mind, carry on");
        }
        System.out.println(archive.state());
    }
}
```
```output
count = 2, pages = 2
never mind, carry on
count = 3, pages = 2
```

The counter says three, yet there are two pages. The program did not crash, but now it *lies*. Whoever asks for the third page will get an `IndexOutOfBoundsException` in a completely different place, an hour or a day later, and will look for the cause where there is none.

Here it would be enough to swap the lines: first do the thing that may fail, and only then change the counter. That is a good habit. But foreseeing *every* memory allocation in a program, standard library included, is impossible. So after an `Error` a strict presumption applies: **the state of the program is suspect until proven otherwise**.

Hence the well-known advice to let the process die. A restarted process begins from a clean, known state. A process that has "survived" a breakdown drags who knows what along with it.

> [!WARNING]
> The worst thing you can do with an `Error` is catch it and say nothing. An empty `catch (Throwable t) {}` turns a loud breakdown with a precise stack trace into a quiet illness with no symptoms in the log at all.

## When Throwable is caught after all

Open the source of a web server, a test framework or an IDE, and you will find a `catch (Throwable t)` there. Did the authors never read the advice?

They did. It is just that these programs stand on the **boundary** between themselves and somebody else's code. A test framework runs a thousand tests, and if the seventh dies of a `StackOverflowError`, the other 993 still have to run. A server handles requests independently, and one failure must not stop the rest. JavaDroid, in which you are reading this lesson, also runs your program and shows how it ended.

The rules of a good boundary are these:

1. **A separate portion of work.** Whatever broke is thrown away whole: nobody uses the objects of that request or test any more. The half-changed state goes into the bin together with the portion.
2. **A loud report.** The error goes into the log with its full stack trace.
3. **Discernment.** After a `StackOverflowError` in one request, life goes on: the stack has unwound and the space is free again. After an `OutOfMemoryError` or an `InternalError` it is wiser to log the error and end the process.

Let us write a small job runner by these rules:

```java run jvm
import java.util.List;

public class Main {
    interface Job {
        void run();
    }

    static class DivideJob implements Job {
        public void run() { System.out.println(10 / 0); }
    }

    static class EndlessJob implements Job {
        public void run() { run(); }
    }

    static class HelloJob implements Job {
        public void run() { System.out.println("  hello!"); }
    }

    static void runAll(List<Job> jobs) {
        for (Job job : jobs) {
            String name = job.getClass().getSimpleName();
            System.out.println(name);
            try {
                job.run();
                System.out.println("  success");
            } catch (OutOfMemoryError | InternalError e) {
                System.out.println("  the environment is broken");
                throw e;                       // take no more risks
            } catch (Throwable t) {            // boundary: foreign code
                System.out.println("  failure: " + t);
            }
        }
    }

    public static void main(String[] args) {
        runAll(List.of(new DivideJob(), new EndlessJob(),
                new HelloJob()));
    }
}
```
```output
DivideJob
  failure: java.lang.ArithmeticException: / by zero
EndlessJob
  failure: java.lang.StackOverflowError
HelloJob
  hello!
  success
```

Notice the order of the `catch` clauses: the narrower types come first. Notice `throw e` too: we tidied up after ourselves and passed the error on instead of pretending it never happened.

> [!TIP]
> In ordinary application code catch `Exception` or, better still, a specific type. If your hand reaches for `Throwable`, ask yourself: "Am I writing a boundary with somebody else's code living behind it?" If not, `Throwable` does not belong there.

:::quiz
A web server catches `Throwable` around the handling of every request. Why is that acceptable, while the same `catch` inside a `transferMoney` method is not?
- [ ] The server was written by more experienced programmers
- [ ] The server has more memory, so errors are rarer there
- [x] The server throws away the whole failed request together with its state, while the transfer method would go on working with something half done
- [ ] `Throwable` may only be caught in the `main` method
! What matters is what happens after the catch. At a boundary the spoiled work is thrown away whole. Inside a method the program returns to data that may or may not be intact: the money could have left one account without reaching the other.
:::

## An Error of your own

Should you create your own subclasses of `Error`? Almost never. The language specification describes `Error` as situations from which ordinary programs are not expected to recover. The business rule "insufficient funds" does not qualify: that is an exception.

Throwing the ready-made `AssertionError` yourself, however, is perfectly fine. It says: "it is impossible to get here, and if we did, the program has a defect".

```java run jvm throws
public class Main {
    static int weekendDaysLeft(String day) {
        switch (day) {
            case "Saturday": return 2;
            case "Sunday": return 1;
            default:
                throw new AssertionError("not a weekend: " + day);
        }
    }

    public static void main(String[] args) {
        System.out.println(weekendDaysLeft("Saturday"));
        System.out.println(weekendDaysLeft("Tuesday"));
    }
}
```
```output
2
Exception in thread "main" java.lang.AssertionError: not a weekend: Tuesday
	at Main.weekendDaysLeft(Main.java:7)
	at Main.main(Main.java:13)
```

Why is this better than `return -1`? The number -1 would slip quietly into further calculations. An `AssertionError` stops everything at the point where the author's belief parted ways with reality. And somebody's `catch (Exception e)` is unlikely to swallow it by accident.

## The story of one strange Error

The family has one truly unusual member, `ThreadDeath`. Old versions of Java had a method `Thread.stop()` that killed another thread. It worked in a horrifying way: it threw a `ThreadDeath` into that thread in the middle of whatever line it was on. The error unwound the stack, the `finally` blocks ran, the thread disappeared.

You already know from the archive example why this is bad: an interruption at an arbitrary point leaves half-changed data behind. Only now *other* threads can see that data. The method was declared deprecated back in 1998, in Java 1.2. Since Java 20 it has done nothing but throw an `UnsupportedOperationException`, and in Java 26 it was removed altogether. The `ThreadDeath` class itself is still there, but it has no job and is marked for removal. How to stop threads politely is a story for the chapter on multithreading.

> [!DEEP]
> The language specification also divides exceptions into synchronous and **asynchronous** ones. A synchronous exception arises at a specific place in the code: a division, an array access, a `throw`. An asynchronous one can happen anywhere, no matter which line is running. `Thread.stop()` was one source of asynchronous exceptions. The other is still with us: an internal fault in the JVM or a shortage of its resources. Then one of the descendants of `VirtualMachineError` comes flying out. They are the reason you cannot prove that a method "will definitely not be cut off on this line".

:::exercise A boundary for plugins
The program launches four plugins. Complete the method `runSafely` so that it:

- launches the plugin and returns `"ok"` if it finished normally;
- returns `"exception"` if the plugin threw any `Exception`;
- returns `"linkage"` if a `LinkageError` or a descendant of it came out (the plugin is incompatible with the program);
- leaves all other errors alone and lets them fly on.

@hint One `try` can have several `catch` clauses. The `Exception` and `LinkageError` branches do not overlap, so their order does not matter here.
@hint `NoClassDefFoundError` is a descendant of `LinkageError`, so there is no need to catch it separately.
@hint To let the remaining errors fly on you do not have to do anything: just do not write `catch (Throwable t)`.

```java starter
public class Main {
    interface Plugin {
        void launch();
    }

    static class Good implements Plugin {
        public void launch() { }
    }

    static class Careless implements Plugin {
        public void launch() { "abc".charAt(10); }
    }

    static class Outdated implements Plugin {
        public void launch() {
            throw new NoClassDefFoundError("com/example/OldApi");
        }
    }

    static class Impossible implements Plugin {
        public void launch() { throw new AssertionError("defect"); }
    }

    static String runSafely(Plugin plugin) {
        plugin.launch();   // TODO
        return "ok";
    }

    public static void main(String[] args) {
        System.out.println(runSafely(new Good()));
        System.out.println(runSafely(new Careless()));
        System.out.println(runSafely(new Outdated()));
        try {
            System.out.println(runSafely(new Impossible()));
        } catch (AssertionError e) {
            System.out.println("flew past: " + e.getMessage());
        }
    }
}
```
```java solution
public class Main {
    interface Plugin {
        void launch();
    }

    static class Good implements Plugin {
        public void launch() { }
    }

    static class Careless implements Plugin {
        public void launch() { "abc".charAt(10); }
    }

    static class Outdated implements Plugin {
        public void launch() {
            throw new NoClassDefFoundError("com/example/OldApi");
        }
    }

    static class Impossible implements Plugin {
        public void launch() { throw new AssertionError("defect"); }
    }

    static String runSafely(Plugin plugin) {
        try {
            plugin.launch();
            return "ok";
        } catch (Exception e) {
            return "exception";
        } catch (LinkageError e) {
            return "linkage";
        }
    }

    public static void main(String[] args) {
        System.out.println(runSafely(new Good()));
        System.out.println(runSafely(new Careless()));
        System.out.println(runSafely(new Outdated()));
        try {
            System.out.println(runSafely(new Impossible()));
        } catch (AssertionError e) {
            System.out.println("flew past: " + e.getMessage());
        }
    }
}
```
```output
ok
exception
linkage
flew past: defect
```
:::

## Summary

- An `Exception` is trouble in the program's task; an `Error` is trouble in the environment it runs in, or a proven defect.
- The main branches are `VirtualMachineError` (JVM resources), `LinkageError` (incompatible classes) and `AssertionError` (a broken belief of the author).
- Technically an `Error` can be caught, but `catch (Exception e)` does not see it.
- After an `Error` the state of the program is suspect: a method may have been cut off where nobody expected it.
- `Throwable` is caught at the boundary with somebody else's code, where the spoiled portion of work is thrown away whole and the error is logged.

We begin with the most predictable member of the family. `StackOverflowError` is easy to cause, easy to explain and almost always possible to fix.
