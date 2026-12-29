# Diagnostics: jcmd, JFR, dumps

Three in the morning. Your phone buzzes: "The site is slow." The process is alive, there are no errors in the log, the processor is at 4 per cent. On your machine everything flies. What do you do?

The worst thing you can do is start guessing. Restart (the problem vanishes along with all the evidence), add memory, rewrite a suspicious method. A doctor does not prescribe medicine before looking at the test results. The JVM gladly takes tests: it was built so that you can examine it *while it is running*, without stopping it and without changing the code. In this lesson we learn to read the results.

## The toolkit

A JDK on a computer comes with a set of commands. Each addresses a process that is already running by its number (pid):

| Question | Command |
|---|---|
| Which Java processes are on the machine? | `jps -l` |
| What are the threads doing right now? | `jcmd <pid> Thread.print` or `jstack <pid>` |
| Which objects are most numerous in the heap? | `jcmd <pid> GC.class_histogram` |
| Give me a full dump of the heap | `jcmd <pid> GC.heap_dump file.hprof` or `jmap` |
| Which options was it started with? | `jcmd <pid> VM.flags`, `VM.command_line` |
| Record everything that happens for a minute | `jcmd <pid> JFR.start duration=60s filename=a.jfr` |
| And what else can you do? | `jcmd <pid> help` |

Remember just one: **`jcmd`**. It has gradually replaced the others, and `help` will remind you of whatever you forgot. You will meet `jps`, `jstack` and `jmap` in older articles.

JavaDroid does not have these commands: the embedded JVM contains only what is needed to run programs. But almost all the same questions can be asked *from inside*, from Java code. That is what we will do, looking alongside at what you would see on a server.

## The thread dump

The site is slow, but the processor is free. So the threads are not working, they are *waiting*. For what? The answer is in a **thread dump**: a photograph of the stacks of all the threads at one instant. Here is an extract from a real one with the clutter removed:

```text
"price-updater" #25 daemon prio=5 cpu=0.06ms elapsed=1.89s
   java.lang.Thread.State: TIMED_WAITING (sleeping)
        at java.lang.Thread.sleep(java.base/Thread.java:540)
        at Shop.refresh(Shop.java:4)
        - locked <0x0000000787f178b0>

"http-1" #26 daemon prio=5 cpu=0.06ms elapsed=1.78s
   java.lang.Thread.State: BLOCKED (on object monitor)
        at Shop.price(Shop.java:5)
        - waiting to lock <0x0000000787f178b0>
```

We read it in order:

1. **The thread name.** This is why it pays to give threads meaningful names: `http-1` says everything, `Thread-37` says nothing.
2. **`cpu` and `elapsed`.** The thread has been alive for almost two seconds and has worked for 0.06 milliseconds. It is waiting.
3. **The state.** `BLOCKED` means that the thread is standing at the door of a monitor.
4. **The stack, from top to bottom.** The top line is what is happening right now. Look for the first line of *your* code.
5. **The lock addresses.** `http-1` is waiting for `0x…78b0`. Find who took it: `locked <0x…78b0>` in the thread `price-updater`, which is asleep with the lock in its hands.

The diagnosis is ready: the price updater holds the lock during a slow operation. The detective work comes down to connecting two identical addresses.

Let us do the same in code. `ThreadMXBean` knows the state, the lock and the lock's owner for every thread:

```java run jvm
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.concurrent.CountDownLatch;

public class Main {
    static final Object PRICES = new Object();
    static final CountDownLatch locked = new CountDownLatch(1);
    static final CountDownLatch answer = new CountDownLatch(1);

    static void refresh() {
        synchronized (PRICES) {
            locked.countDown();
            try {
                answer.await();        // a slow network
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    static void price() {
        synchronized (PRICES) { }
    }

    public static void main(String[] args) throws Exception {
        Thread updater = new Thread(Main::refresh, "price-updater");
        updater.start();
        locked.await();
        Thread http = new Thread(Main::price, "http-1");
        http.start();
        while (http.getState() != Thread.State.BLOCKED) Thread.sleep(5);

        var threads = ManagementFactory.getThreadMXBean();
        ThreadInfo info = threads.getThreadInfo(http.threadId(), 10);
        StackTraceElement top = info.getStackTrace()[0];
        System.out.println(info.getThreadName() + ": "
                + info.getThreadState());
        System.out.println("  standing in " + top.getMethodName() + "()");
        System.out.println("  lock held by " + info.getLockOwnerName());

        answer.countDown();                  // the network has answered
        updater.join();
        http.join();
    }
}
```
```output
http-1: BLOCKED
  standing in price()
  lock held by price-updater
```

### One photograph is not a film

One dump shows an instant. The thread may have been in that method by chance. So people take **three dumps, a few seconds apart**, and compare them. If `http-1` is on the same line in all three, it really is stuck. If it is somewhere different each time, it is working.

There are a few pictures worth recognising at a glance:

- many threads `BLOCKED` on one lock: a bottleneck, as above;
- all pool threads `WAITING` in `getConnection`: there are fewer database connections than takers;
- all pool threads `WAITING` in `queue.take`: there is no work, the server is resting, and that is fine;
- at the bottom of the dump the line `Found one Java-level deadlock`: the JVM has found a deadlock by itself and named the culprits;
- many threads `RUNNABLE` in the same method of yours: that is the one eating the processor.

> [!NOTE]
> `RUNNABLE` does not always mean "working". A thread waiting for data from the network inside a system call is also shown by the JVM as `RUNNABLE`. Look at the top line of the stack: if it is reading a socket, the thread is waiting. Virtual threads, meanwhile, do not appear in `jstack`; for them there is `jcmd <pid> Thread.dump_to_file`.

:::quiz
In three consecutive dumps 200 `http-*` threads are in the state `WAITING` inside `ConnectionPool.borrow`, and 10 threads are executing `Socket.read` in the database driver. What is going on?
- [ ] A deadlock among the 200 threads
- [ ] The processor is overloaded by two hundred threads
- [x] All 10 connections are busy with slow queries, and the others are queueing
- [ ] The garbage collector has stopped the program
! There are exactly ten connections, and all of them are waiting for an answer from the database. The others wait for one to become free. It is the queries that need treatment, not the threads: more of them would only lengthen the queue. A deadlock would be named by the JVM outright in the dump.
:::

## Who is eating the processor

The opposite case: the processor is at 100%, yet there seems to be no work. You need the processor time *per thread*. On a server `top -H -p <pid>` shows it, as does the `cpu=` field in the dump. From inside it is `getThreadCpuTime`:

```java run jvm
import java.lang.management.ManagementFactory;

public class Main {
    static volatile boolean stop;

    static void spin() {
        long x = 0;
        while (!stop) x++;           // forgot to pause
    }

    static void nap() {
        try {
            while (!stop) Thread.sleep(10);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws Exception {
        Thread[] workers = {
            new Thread(Main::nap, "mail"),
            new Thread(Main::spin, "reports"),
            new Thread(Main::nap, "cache"),
        };
        for (Thread worker : workers) worker.start();

        var threads = ManagementFactory.getThreadMXBean();
        String hottest = "";
        long most = 0;
        while (most < 100_000_000) {      // until somebody eats 100 ms
            Thread.sleep(20);
            for (Thread worker : workers) {
                long cpu = threads.getThreadCpuTime(worker.threadId());
                if (cpu > most) {
                    most = cpu;
                    hottest = worker.getName();
                }
            }
        }
        stop = true;
        for (Thread worker : workers) worker.join();
        System.out.println("hottest thread: " + hottest);
    }
}
```
```output
hottest thread: reports
```

Sleep uses no processor time, so in all that while `mail` and `cache` accumulated a mere few milliseconds. Next we take the stack of the hot thread and see the method. If, however, the hottest threads turn out to have names like `GC Thread#0`, the culprit is not your algorithm but memory: the collector is working non-stop.

## A profiler in twenty lines

You can take photographs more often. Take a hundred dumps a second, count how many times each method was on top, and you have an estimate of where the time goes. A method that turned up in 70 samples out of 100 takes about 70% of the time. This is exactly how a **sampling profiler** works. Let us make our own:

```java run jvm
import java.util.Map;
import java.util.TreeMap;

public class Main {
    static volatile boolean stop;
    static volatile long sink;

    static void heavy() {
        long steps = 0;
        for (long k = 1; k < 3000; k++) {        // Collatz conjecture
            for (long n = k; n != 1; steps++) {
                n = n % 2 == 0 ? n / 2 : 3 * n + 1;
            }
        }
        sink = steps;
    }

    static void light() {
        long steps = 0;
        for (long k = 1; k < 1000; k++) {
            for (long n = k; n != 1; steps++) {
                n = n % 2 == 0 ? n / 2 : 3 * n + 1;
            }
        }
        sink = steps;
    }

    static void work() {
        while (!stop) {
            heavy();
            light();
        }
    }

    public static void main(String[] args) throws Exception {
        Thread worker = new Thread(Main::work, "worker");
        worker.start();

        Map<String, Integer> hits = new TreeMap<>();
        for (int i = 0; i < 200; i++) {
            Thread.sleep(2);
            StackTraceElement[] stack = worker.getStackTrace();
            if (stack.length > 0) {
                hits.merge(stack[0].getMethodName(), 1, Integer::sum);
            }
        }
        stop = true;
        worker.join();
        System.out.println(hits);
    }
}
```
```output any
{heavy=155, light=45}
```

The method `heavy` does a good three times as much work, and the samples showed just that ratio, although we did not change a single line in `heavy`.

> [!DEEP]
> Our profiler has a hidden flaw. `getStackTrace` can stop a thread only at a **safepoint**: a place where the JIT has left a check, "is anyone asking me to wait?". The code between such points is invisible, and the blame falls on a neighbour. Replace the body of `heavy` with a simple `for` loop with an `int` counter, where the JIT may leave no such check, and almost all the samples will point at the innocent `work`. This is called safepoint bias. Serious tools such as JFR and async-profiler get round this limitation and know where the thread really was.

The result is usually drawn as a **flame graph**: each rectangle is a method, its width is the share of samples, and above it are the methods it called. A wide plateau at the top shows where the time goes.

```text
┌───────────────┐  ┌───────┐
│  sqrt         │  │ parse │         ← wide = guilty
├───────────────┴──┼───────┴─┐
│  heavy           │  light  │
├──────────────────┴─────────┤
│  work                      │
└────────────────────────────┘
```

## Java Flight Recorder

An aeroplane carries a "black box" that records flight parameters all the time. HotSpot has one too: **JFR** (Java Flight Recorder). It is built into the JVM and records hundreds of kinds of events: garbage collections, waits for locks, file reads, hot methods, exceptions. It costs about one per cent of the speed, so people keep it switched on right on production servers.

On a computer you start a recording with the command from the table above and view it in JDK Mission Control or in a terminal: `jfr summary a.jfr`, `jfr view hot-methods a.jfr` (since Java 21).

Best of all, you can add events *of your own*, and they take their place on the same timeline next to the system ones. Let us describe an "order" event and record a few:

```java run jvm
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;

public class Main {
    @Name("shop.Order") @Label("Order")
    static class OrderEvent extends Event {
        @Label("Items") int items;
    }

    static void handle(int items) throws InterruptedException {
        OrderEvent event = new OrderEvent();
        event.begin();
        Thread.sleep(items * 5L);           // work
        event.items = items;
        event.commit();                     // JFR knows the duration itself
    }

    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("shop", ".jfr");
        try (Recording recording = new Recording()) {
            recording.enable("shop.Order").withoutThreshold();
            recording.enable("jdk.GarbageCollection");
            recording.start();
            handle(1);
            handle(30);
            System.gc();
            handle(2);
            recording.stop();
            recording.dump(file);
        }
        var events = RecordingFile.readAllEvents(file);
        events.sort(Comparator.comparing(RecordedEvent::getStartTime));
        for (RecordedEvent e : events) {
            String name = e.getEventType().getName();
            String detail = name.equals("shop.Order")
                    ? "items " + e.getInt("items")
                    : e.getString("cause");
            System.out.println(name + ", "
                    + e.getDuration().toMillis() + " ms, " + detail);
        }
        Files.delete(file);
    }
}
```
```output any
shop.Order, 6 ms, items 1
shop.Order, 152 ms, items 30
jdk.GarbageCollection, 8 ms, System.gc()
shop.Order, 11 ms, items 2
```

Events in the file are not necessarily in time order, so we sorted them before printing. When recording is off, `commit()` is almost free, so there is no shame in leaving such events in the code for good. Unlike lines in a log, they can be sorted, grouped and overlaid on the collector's pauses.

:::quiz
Requests slow down for half a minute once every few hours, and then it all passes by itself. By the time you connect, there is nothing left to see. What will help most?
- [ ] A heap dump taken in the morning
- [ ] Running the program in a debugger with breakpoints
- [x] JFR that records continuously and keeps the last few hours
- [ ] `System.out.println` in the suspicious methods
! The problem has to be recorded at the moment it happens, not afterwards. A continuous JFR recording (`maxage=6h`) keeps the events before, during and after the incident. A heap dump shows only one instant, a breakpoint stops all the users, and `println` would have to be added blindly.
:::

## Memory: the histogram and the dump

If the heap is under suspicion, start with something cheap. `GC.class_histogram` shows which objects are most numerous:

```text
 num     #instances         #bytes  class name
-----------------------------------------------
   1:        412803       38628744  [B
   2:        409112        9818688  java.lang.String
   3:        204000        6528000  shop.Session
   4:          1697         224584  java.lang.Class
```

`[B` is `byte[]`, the filling of strings, and it almost always leads. Pay it no attention; look for *the highest class from your own code*. Two hundred thousand sessions on a site that has forty visitors at the moment: there is your trail.

Next we take a heap dump and open it in Eclipse MAT. Two quantities have to be told apart there:

- **shallow size**: the object's own size, the very one we worked out with a pencil;
- **retained size**: how much memory would be freed if this object disappeared, along with everything that *it alone* holds.

A `HashMap` has 48 bytes of its own and retains, say, 300 MB. Sort by the second number. Then the command "Path to GC Roots" shows the chain to a root, and from the previous lessons you already know how to read it.

> [!WARNING]
> A heap dump stops the program for as long as it is being written. For a 10 GB heap that is tens of seconds. On a production server, take the machine out of the load first. And remember that the file contains all of your users' data.

## The scenario: a slow server

Let us gather everything into a plan that can be carried out at three in the morning.

1. **Pin the symptom down in numbers.** "Slow" cannot be measured. "Every twentieth request takes longer than 3 seconds" can, and later you will see whether you helped.
2. **Evidence first, restart second.** Three thread dumps, a histogram, the GC log, a JFR recording. That takes two minutes.
3. **Look at the processor.** From here the road forks:

```text
processor
├─ high ──── whose threads are hot?
│            ├─ GC Thread  → memory: GC log, histogram
│            └─ mine       → profiler, hot method
└─ low ───── what are threads waiting for?
             ├─ BLOCKED    → who holds the lock
             ├─ in a pool  → scarce resource or long queries
             └─ on socket  → slow neighbour: database, service
```

4. **Put forward a hypothesis and test it.** One. Change one thing and look at the number from the first step.
5. **Write it down.** What it was, why it happened, how to notice it sooner.

The most important step here is the second. A restart treats the symptom and destroys the evidence, so the same night will repeat itself in a week.

:::quiz
After an update the service answers twice as slowly. The processor is at 95%, and in `top -H` the four hottest threads are called `GC Thread#0…3`. Where do you look next?
- [x] At the GC log and the class histogram
- [ ] At the lock addresses in the thread dump
- [ ] At the speed of the network to the database
- [ ] At the size of the HTTP thread pool
! The collector is eating the processor, so the heap is cramped or fills up quickly. The log tells you how much is left after a collection, the histogram whose objects those are. Locks and the network would give a *low* processor load: those who wait do not use it.
:::

## The profiler in JavaDroid

On the phone you need no separate tool: the bottom panel of the editor has a tab called **"Profile"**. Run the open file from there, and JavaDroid inserts calls into the bytecode of your methods: "entered" at the start and "left" on the way out, whether by `return` or by an exception. When the program finishes you see the methods as rectangles, and tapping one of them shows the number of calls and the total, average and longest time. The time shown is **total** time: the methods it called, and any waiting, are included. That is why `main` is usually the widest rectangle, and that alone does not make it the culprit. Compare a method with the ones it calls: if `main` took 900 ms and the `parse` it calls took 850, look inside `parse`. For the same reason the times of different methods must not be added up. In recursion every call is counted, but the total time includes only the outermost one.

This approach is called **instrumentation**, and it is the opposite of sampling. Calls are counted rather than estimated from samples, but the measurement itself takes time. A tiny method called a million times will look slower than it is: you are mostly measuring the stopwatch. So compare methods with one another instead of trusting the absolute numbers.

:::exercise A flame graph in numbers
A profiler has taken stack samples. Each is written as a line in which methods are separated by semicolons, from the outermost call `main` to the one running now: `main;load;parse`.

For each method work out two numbers: `total`, in how many samples it is *present*, and `self`, in how many it is the *last*. Print lines of the form `method total self` in alphabetical order of the method names.

Careful: a recursive method may occur several times in one sample, but that sample adds only one to `total`.

@hint `sample.split(";")` gives an array of methods. The last element increases `self`.
@hint To get rid of repeats, iterate over `new HashSet<>(Arrays.asList(parts))`.
@hint `TreeMap` gives you alphabetical order, and `merge(name, 1, Integer::sum)` is convenient for adding.

```java starter
import java.util.Map;
import java.util.TreeMap;

public class Main {
    static void report(String[] samples) {
        Map<String, Integer> total = new TreeMap<>();
        Map<String, Integer> self = new TreeMap<>();
        // TODO: fill in both maps
        for (String name : total.keySet()) {
            System.out.println(name + " " + total.get(name)
                    + " " + self.getOrDefault(name, 0));
        }
    }

    public static void main(String[] args) {
        report(new String[]{
            "main;load;parse",
            "main;load;parse",
            "main;load;read",
            "main;walk;walk;walk",
            "main;walk;walk;parse",
            "main",
        });
    }
}
```
```java solution
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.TreeMap;

public class Main {
    static void report(String[] samples) {
        Map<String, Integer> total = new TreeMap<>();
        Map<String, Integer> self = new TreeMap<>();
        for (String sample : samples) {
            String[] parts = sample.split(";");
            for (String name : new HashSet<>(Arrays.asList(parts))) {
                total.merge(name, 1, Integer::sum);
            }
            self.merge(parts[parts.length - 1], 1, Integer::sum);
        }
        for (String name : total.keySet()) {
            System.out.println(name + " " + total.get(name)
                    + " " + self.getOrDefault(name, 0));
        }
    }

    public static void main(String[] args) {
        report(new String[]{
            "main;load;parse",
            "main;load;parse",
            "main;load;read",
            "main;walk;walk;walk",
            "main;walk;walk;parse",
            "main",
        });
    }
}
```
```output
load 3 0
main 6 1
parse 3 3
read 1 1
walk 2 1
```
:::

The method `load` is present in half of the samples, but was never once running itself: all the time went to the methods it called. And `parse` is that very plateau at the top of the flame where it makes sense to start.

## Summary

- Evidence first, then a hypothesis, and only then changes. A restart destroys the evidence.
- A thread dump answers what the threads are waiting for. Take three in a row and connect the lock addresses.
- A high processor load leads to the profiler or the GC log, a low one to locks, pools and neighbouring services.
- JFR is the JVM's black box: cheap, always on, and open to events of your own.
- In a histogram and a heap dump look for the highest class from your own code, and watch the retained size.
- Sampling barely disturbs the program, instrumentation counts calls exactly. Both show *where* to look, not *why*.

We have just questioned the JVM twice about other people's methods and their names. It turns out that a program can question any class in the same way, its own included, and then even call what it found. That is the subject of the next chapter, on reflection.
