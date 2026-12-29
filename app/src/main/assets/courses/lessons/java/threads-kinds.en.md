# Kinds of threads: daemon, priorities, ThreadLocal

You wrote a program of three lines, `main` finished long ago, and the process is still hanging around in memory. Or the other way round: a background thread was diligently writing a file, the program ended, and the file broke off in the middle of a line. Both stories are about the same thing: not all threads are equal. Some keep the program alive, others vanish along with it.

In this lesson we sort out how threads can differ: in their role in the life of the JVM, in priority, in data of their own, and in their fate after an exception. At the end we meet the thread that every Android app depends on.

## Who keeps the JVM alive

The rule for shutting down is simple. The JVM runs as long as at least one ordinary thread, a **user thread**, is alive. The `main` thread is just one of them, there is nothing special about it. The other variety is **daemon threads**. Daemons do not count: when the last user thread has finished, the JVM shuts down, no matter what the daemons are busy with.

The name has nothing to do with hell. It comes from UNIX, where it meant background services that inconspicuously do the donkey work. A garbage collector is a typical example: there is no sense in keeping a program alive just for the sake of the cleaning.

A thread is made a daemon by `setDaemon(true)`, called *before* the start. And now the promised story of the broken-off file:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        Thread writer = new Thread(() -> {
            try {
                System.out.println("daemon: started writing the file");
                Thread.sleep(5000);
                System.out.println("daemon: finished writing");
            } catch (InterruptedException e) {
                System.out.println("daemon: I was warned");
            } finally {
                System.out.println("daemon: closed the file");
            }
        });
        writer.setDaemon(true);
        writer.start();
        while (writer.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(1);              // wait until it falls asleep
        }
        System.out.println("main has finished");
    }
}
```
```output
daemon: started writing the file
main has finished
```

Read the output again. There is no "finished writing", no "I was warned", not even "closed the file". **The `finally` block did not run.** A daemon is not interrupted and not asked: its stack, on which that `finally` was waiting its turn, disappears together with the process. Remove the line with `setDaemon` and the JVM will patiently wait the full five seconds.

Hence a division of duties:

- a daemon can be trusted with things you would not mind losing at any moment: refreshing a cache, collecting statistics, monitoring;
- writing files, transactions, sending messages are for user threads only, and you have to wait for them.

> [!NOTE]
> The flag is inherited. A thread created by a daemon also becomes a daemon, and one created in `main` becomes a user thread. An attempt to call `setDaemon` after `start()` ends in an `IllegalThreadStateException`: you have to decide in advance.

:::quiz
`main` started thread A (a user thread), A started thread B without touching the flag, and then `main` started a daemon C. Each works for 10 seconds, and `main` finished at once. When will the JVM shut down?
- [ ] Immediately after `main`
- [x] When both A and B have finished
- [ ] When A has finished, because `main` started it, while B becomes a daemon
- [ ] When all three have finished
! B inherited its status from its creator, A, so it is a user thread too. The JVM waits for all user threads, whoever started them. Nobody will wait for the daemon C, it will be cut off.
:::

## Priority: a wish, not an order

Every thread has a priority from 1 to 10. There are three constants: `MIN_PRIORITY` (1), `NORM_PRIORITY` (5) and `MAX_PRIORITY` (10). A new thread inherits the priority of its creator.

```java run jvm
Thread parent = new Thread(() -> {
    Thread child = new Thread(() -> { });
    System.out.println("child:   " + child.getPriority());
});
System.out.println("default: " + parent.getPriority());
parent.setPriority(Thread.MAX_PRIORITY);
System.out.println("raised:  " + parent.getPriority());
parent.start();
parent.join();
```
```output
default: 5
raised:  10
child:   10
```

The number changes obediently. But does the behaviour change? Let two threads count for 200 ms, one with the lowest priority, the other with the highest:

```java run jvm
public class Main {
    static volatile boolean running = true;

    static Thread racer(long[] result, int index, int priority) {
        Thread thread = new Thread(() -> {
            long steps = 0;
            while (running) steps++;
            result[index] = steps;
        });
        thread.setPriority(priority);
        return thread;
    }

    public static void main(String[] args) throws InterruptedException {
        long[] result = new long[2];
        Thread low = racer(result, 0, Thread.MIN_PRIORITY);
        Thread high = racer(result, 1, Thread.MAX_PRIORITY);
        low.start();
        high.start();
        Thread.sleep(200);
        running = false;
        low.join();
        high.join();
        System.out.println("low:  " + result[0] / 1_000_000 + " million");
        System.out.println("high: " + result[1] / 1_000_000 + " million");
    }
}
```
```output any
low:  146 million
high: 149 million
```

Most likely there is hardly any difference. First, there were enough cores for both, so there was nothing to share out. Second, a priority is a *hint* that the JVM passes on to the system, and the system is free not to listen. With default settings HotSpot on Linux ignores Java priorities altogether. On Windows they have an effect, and on Android too: there ART turns them into the kernel's nice values, and background threads really do get less time.

The rule: a program must be *correct* whatever the priorities. If it works only when one thread is "more important" than another, it has a bug. At best a priority can make a correct program more pleasant, for example by moving background indexing out of the way of scrolling.

## ThreadLocal: a pocket for every thread

Fields of objects on the heap are shared by all threads. Local variables belong to one thread but live only until the end of the method. Sometimes you need something in between: a variable that is accessible from any method yet *belongs to each thread separately*.

The classic example is the request number in a server's log. Handling a request goes through twenty methods, and each writes something to the log. You do not want to pass the number along as twenty parameters, and in a static field the neighbouring threads would overwrite it. This is exactly what `ThreadLocal` solves:

```java run jvm
public class Main {
    static final ThreadLocal<Integer> VISITS =
            ThreadLocal.withInitial(() -> 0);

    static void visit() {
        VISITS.set(VISITS.get() + 1);
    }

    public static void main(String[] args) throws InterruptedException {
        visit();
        visit();

        Thread other = new Thread(() -> {
            visit();
            System.out.println("other thread: " + VISITS.get());
        });
        other.start();
        other.join();

        System.out.println("main:         " + VISITS.get());
    }
}
```
```output
other thread: 1
main:         2
```

There is one variable `VISITS`, a static one, and two values. How is that possible? You are tempted to picture a "thread → value" table inside the `ThreadLocal`, but it is built the other way round. Every `Thread` object carries a table of its own, and the `ThreadLocal` serves as a *key* in it (`USER` in the diagram is another such variable, for illustration):

```text
 Thread "main"                 Thread "other"
┌──────────────────────┐      ┌──────────────────────┐
│ threadLocals:        │      │ threadLocals:        │
│   VISITS → 2         │      │   VISITS → 1         │
│   USER   → "Olia"    │      │                      │
└──────────────────────┘      └──────────────────────┘
```

It is elegant: a thread accesses only its own table, so no locks are needed, and when the thread dies, its whole pocket goes with it. One question remains. What if the thread *does not die*?

:::quiz
Why does `ThreadLocal` need no synchronisation between threads?
- [ ] Inside, it protects every `get` and `set` with a lock
- [ ] The values are stored as `volatile`
- [x] Each thread reads and writes only the table that belongs to it
- [ ] The JVM copies the values back into shared memory during `join`
! There simply is no shared state. The table lies in the `Thread` object itself, and only its owner accesses it. But be careful: if you put a reference to the *same* mutable object into the `ThreadLocal` of two threads, the object remains shared, with all the consequences.
:::

### The leak in the pool

In servers and apps, threads are usually not created every time but taken from a **pool**: a set of live threads that carry out tasks one after another. Pools have a chapter of their own; for now it is enough to know that a thread there outlives hundreds of tasks. And so does its pocket.

```java run jvm
public class Main {
    static final ThreadLocal<String> USER = new ThreadLocal<>();

    static void handle(String user) {
        if (user != null) USER.set(user);
        System.out.println("working for: " + USER.get());
    }

    public static void main(String[] args) {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(1);
        pool.execute(() -> handle("Olia"));
        pool.execute(() -> handle(null));     // an anonymous visitor
        pool.shutdown();
    }
}
```
```output
working for: Olia
working for: Olia
```

The second visitor never logged in, and the program takes them for Olia. This is no longer a trifle, it is a security hole. The bug is capricious as well: it shows up only when the anonymous visitor happens to get Olia's thread. And if there is something big in the pocket, a megabyte buffer for instance, it will live as long as the pool does. That is a memory leak.

The cure is simple: whoever put it there clears it away, and always in a `finally`:

```java
USER.set(user);
try {
    process();
} finally {
    USER.remove();      // remove, not set(null)
}
```

> [!DEEP]
> The keys in a thread's table are stored as *weak references* (more on them in the chapter on the JVM): if nobody refers to the `ThreadLocal` itself any more, the collector will remove it. The *value*, however, is held by a strong reference until the table happens to stumble on the orphaned entry during some other operation. When the value refers to its class, the class to its loader, and the loader to the whole application, all of it gets stuck in memory together. Servers used to crash after a few redeployments of an application because of this, and that is why `remove()` is considered obligatory.

### An inherited pocket

A child thread does not see an ordinary `ThreadLocal`: its table is empty. If the context needs to be passed on, there is `InheritableThreadLocal`. Its values are copied to the new thread *at the moment of creation*:

```java run jvm
public class Main {
    static final ThreadLocal<String> OWN = new ThreadLocal<>();
    static final ThreadLocal<String> FAMILY =
            new InheritableThreadLocal<>();

    public static void main(String[] args) throws InterruptedException {
        OWN.set("mine");
        FAMILY.set("family");
        Thread child = new Thread(() ->
                System.out.println(OWN.get() + ", " + FAMILY.get()));
        FAMILY.set("changed");           // too late, the copy is made
        child.start();
        child.join();
    }
}
```
```output
null, family
```

This mechanism does not get on with pools. A pool's threads were created some time long ago, so they inherited the context of whoever first gave them work, not that of your task. For passing context along, Java 25 introduced **scoped values**: immutable values that apply within a single call and disappear by themselves.

## When a thread crashes

You already know this from the chapter on exceptions: an uncaught exception ends *one* thread, and the last to see it is the `UncaughtExceptionHandler`. Let us add a practical touch. The handler runs in the dying thread, before `join` returns. So a "watchman" can notice the crash and start a replacement:

```java run jvm
public class Main {
    static void work(int attempt) {
        if (attempt < 3) {
            throw new IllegalStateException("failure " + attempt);
        }
        System.out.println("attempt " + attempt + ": success");
    }

    public static void main(String[] args) throws InterruptedException {
        boolean[] crashed = {true};
        for (int i = 1; crashed[0]; i++) {
            int attempt = i;
            crashed[0] = false;
            Thread worker = new Thread(() -> work(attempt));
            worker.setUncaughtExceptionHandler((thread, error) -> {
                System.out.println("watchman: " + error.getMessage());
                crashed[0] = true;
            });
            worker.start();
            worker.join();
        }
    }
}
```
```output
watchman: failure 1
watchman: failure 2
attempt 3: success
```

If there is no handler of its own, the exception is handed to the **thread group** (`ThreadGroup`). Groups were once conceived as a way of managing threads collectively and even of protecting them from one another, but the idea did not work out: most of their features have been deprecated. All you need to know about a group is that every thread has one and that it is what prints the familiar `Exception in thread...`. To manage threads collectively, people use pools today.

## Residents of the JVM you never invited

A program that prints "Hello" is multithreaded too. Let us take a census of everyone present:

```java run jvm
Thread.getAllStackTraces().keySet().stream()
        .sorted(Comparator.comparing(Thread::getName))
        .forEach(t -> System.out.println(
                (t.isDaemon() ? "daemon " : "user   ")
                + t.getPriority() + "  " + t.getName()));
```
```output any
daemon 8  Common-Cleaner
daemon 8  Finalizer
daemon 9  Notification Thread
daemon 10  Reference Handler
daemon 9  Signal Dispatcher
user   5  main
```

The only user thread here is `main`. `Reference Handler`, `Finalizer` and `Common-Cleaner` clear up after objects taken by the garbage collector, and `Signal Dispatcher` receives signals from the operating system such as `Ctrl+C`. And that is not everyone: the threads of the JIT compiler and the garbage collector are written in C++, Java code does not see them, but they are there in a `jstack` dump.

## Android's main thread

In desktop Java, `main` is an ordinary workhorse. In an Android app the main thread has a special status. The system runs an endless message loop (`Looper`) in it, and everything goes through it: touches, drawing, calls to `onCreate` and `onClick`. Hence two laws:

1. **Do not block the main thread.** The network, a database, unpacking an archive: into the background.
2. **Touch screen elements only from it.** An attempt to change a `TextView` from another thread ends in a `CalledFromWrongThreadException`.

The second law seems inconvenient, yet it is wise. If everyone could change a button, every property of it would need a lock, and drawing 60 times a second would take thousands of locks. It is simpler to agree that there is one owner. The other threads send it notes through `Handler.post` or `runOnUiThread`:

```java
new Thread(() -> {
    String text = downloadNews();              // long, in the background
    runOnUiThread(() -> newsView.setText(text));   // an instant, on screen
}).start();
```

Swing, JavaFX and almost all the graphics libraries in the world are built the same way. The idea is called *thread confinement*, and we will meet it again as one of the three ways to avoid a race.

:::exercise Acting on someone's behalf
Write a method `runAs(String user, Runnable action)`. It executes `action` so that inside it `USER.get()` returns `user`, and afterwards puts back the *previous* value, the one that was there before the call. Calls may be nested, and `action` may throw an exception; the restoring must work all the same.

The initial value of `USER` is `guest`. You do not need to change `main`.

@hint Remember `String previous = USER.get();` before you set the new value.
@hint The restoring must happen however the call ends, so its place is in `finally`.

```java starter jvm
public class Main {
    static final ThreadLocal<String> USER =
            ThreadLocal.withInitial(() -> "guest");

    static void runAs(String user, Runnable action) {
        action.run();   // TODO
    }

    static void log(String text) {
        System.out.println("[" + USER.get() + "] " + text);
    }

    public static void main(String[] args) throws InterruptedException {
        runAs("Olia", () -> {
            log("opened the document");
            runAs("admin", () -> log("changed permissions"));
            log("closed the document");
        });
        try {
            runAs("Petro", () -> { throw new RuntimeException("oops"); });
        } catch (RuntimeException e) {
            log("after the failure: " + e.getMessage());
        }
        Thread other = new Thread(() -> log("another thread"));
        runAs("Olia", other::start);
        other.join();
    }
}
```
```java solution jvm
public class Main {
    static final ThreadLocal<String> USER =
            ThreadLocal.withInitial(() -> "guest");

    static void runAs(String user, Runnable action) {
        String previous = USER.get();
        USER.set(user);
        try {
            action.run();
        } finally {
            USER.set(previous);
        }
    }

    static void log(String text) {
        System.out.println("[" + USER.get() + "] " + text);
    }

    public static void main(String[] args) throws InterruptedException {
        runAs("Olia", () -> {
            log("opened the document");
            runAs("admin", () -> log("changed permissions"));
            log("closed the document");
        });
        try {
            runAs("Petro", () -> { throw new RuntimeException("oops"); });
        } catch (RuntimeException e) {
            log("after the failure: " + e.getMessage());
        }
        Thread other = new Thread(() -> log("another thread"));
        runAs("Olia", other::start);
        other.join();
    }
}
```
```output
[Olia] opened the document
[admin] changed permissions
[Olia] closed the document
[guest] after the failure: oops
[guest] another thread
```
:::

## Summary

- The JVM lives while at least one user thread is running. Daemons are cut off without warning and without `finally`.
- A priority is a hint to the scheduler. The correctness of a program must not depend on it.
- `ThreadLocal` gives each thread a value of its own. In pools, always clear it with `remove()` in a `finally`.
- An exception kills one thread, and `UncaughtExceptionHandler` helps you find out about it.
- On Android the screen belongs to the main thread: do not block it, and do not touch widgets from other threads.

All the threads in this lesson had one thing in common: behind each stood a real operating system thread, and that is expensive. Can we have ten thousand of them? Now we can, and in the last lesson of the chapter we will see how.
