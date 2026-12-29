# The Java memory model and happens-before

Here is a program without a single `++` and without any "check, then act". One thread waits until a flag becomes `true`. Another raises it after 200 ms. What could possibly go wrong?

```java run jvm
public class Main {
    static boolean ready = false;

    public static void main(String[] args) throws InterruptedException {
        Thread reader = new Thread(() -> {
            long spins = 0;
            while (!ready) spins++;
            System.out.println("I see it!");
        });
        reader.setDaemon(true);
        reader.start();

        Thread.sleep(200);
        ready = true;
        reader.join(500);
        System.out.println("reader still waiting: " + reader.isAlive());
    }
}
```
```output any
reader still waiting: true
```

The flag was raised, half a second passed, the processor executed a billion instructions in that time, and the reader still noticed nothing. And it never will, however long we wait.

There is no bug in the JVM here. What is wrong is our idea of memory. We think of it as a blackboard: one person writes, and everybody sees it immediately. In reality it is quite different, and in this lesson we build the right picture. The lesson is the hardest in the chapter, but after it the rest falls into place by itself.

## Who rewrites your program

Between the text of a program and the electrons stand several workers, and each is entitled to change something to make things faster. They all make a single promise: **within one thread the result will be as if everything had been executed in order**. About other threads there are no promises.

**The compiler.** Looking at the loop `while (!ready) spins++`, the JIT sees that nobody in the body changes `ready`. Why read the same variable a billion times? Let us read it once in advance:

```java
if (!ready) {
    while (true) spins++;      // this is what was actually running
}
```

For a single thread the transformation is flawless. It is what trapped our reader. Besides that, the compiler keeps variables in registers, throws away superfluous writes and reorders independent instructions.

**The processor.** It executes instructions not in order but as they become ready. If one read is waiting for slow memory while the next already has its data, why not do the next one first?

**The store buffer.** Writing to memory is slow, so a core puts the write in a queue of its own and runs on. It sees its own write at once, while the neighbouring core sees it a little later:

```text
   core 1                    core 2
┌────────────┐           ┌────────────┐
│ registers  │           │ registers  │
├────────────┤           ├────────────┤
│ x = 1  ◀── │ store     │ y = 1  ◀── │ store
│ (still     │ buffer    │ (still     │ buffer
│  here)     │           │  here)     │
├────────────┤           ├────────────┤
│ cache      │           │ cache      │
└─────┬──────┘           └─────┬──────┘
      └──────────┬─────────────┘
           ┌─────┴──────┐
           │   memory   │   x = 0, y = 0
           └────────────┘
```

> [!NOTE]
> People often say: "each core has its own copy of a variable in its cache, and the copy goes stale". That is a simplification. The caches of modern processors are kept coherent by the hardware: as soon as a write reaches a cache, the old copies in the neighbours are invalidated. The culprits are mostly the other two: the compiler, which does not go to memory at all, and reordering, through the store buffer among other things. The cure for the bug is the same, but the wrong model makes it hard to see why "flushing the cache" does not help.

:::quiz
Why did the thread `reader` in the first example not leave the loop even in half a second?
- [ ] The write `ready = true` got lost in the core's store buffer
- [ ] Both threads took the monitor at the same time
- [x] The JIT read `ready` once before the loop, because nobody changes it in the body
- [ ] A daemon thread gets too little processor time
! The store buffer drains in nanoseconds; for it, half a second is an eternity. The compiled loop, however, no longer goes to memory at all, so waiting is useless. If such a loop were executed only by the interpreter, it would most likely end, and that is precisely why the bug does not always show up.
:::

## The impossible result

Let us look at reordering up close. There are two variables, zeros at first. Thread A writes `x` and reads `y`, thread B does the reverse:

```text
   thread A             thread B
   x = 1;               y = 1;
   seenByA = y;         seenByB = x;
```

Can *both* see zero? Let us reason: one of the threads did its write first. Say A. Then B reads `x` later than that write, so it will see 1. To be sure, let us go through all the interleavings of the four steps:

```java run
import java.util.Set;
import java.util.TreeSet;

public class Main {
    static void explore(String done, int a, int b,
                        Set<String> results) {
        if (a == 2 && b == 2) {
            int x = 0, y = 0, seenByA = -1, seenByB = -1;
            for (String step : done.trim().split(" ")) {
                switch (step) {
                    case "A0" -> x = 1;
                    case "A1" -> seenByA = y;
                    case "B0" -> y = 1;
                    case "B1" -> seenByB = x;
                }
            }
            results.add("A=" + seenByA + " B=" + seenByB);
            return;
        }
        if (a < 2) explore(done + " A" + a, a + 1, b, results);
        if (b < 2) explore(done + " B" + b, a, b + 1, results);
    }

    public static void main(String[] args) {
        Set<String> results = new TreeSet<>();
        explore("", 0, 0, results);
        System.out.println(results);
    }
}
```
```output
[A=0 B=1, A=1 B=0, A=1 B=1]
```

Logic and enumeration agree: `A=0 B=0` is impossible. And now let us ask a real processor. The program below lines two threads up at the start as many as 100,000 times and counts the results (the details of the starting mechanism do not matter, the important thing is the two lines in each thread):

```java run jvm
public class Main {
    static final int ROUNDS = 100_000;
    static int x, y, seenByA, seenByB;
    static volatile int round, finished;
    static final Object lock = new Object();

    static void waitFor(int r) {
        while (round < r) Thread.onSpinWait();
    }

    static void finish() {
        synchronized (lock) { finished++; }
    }

    public static void main(String[] args) {
        Thread a = new Thread(() -> {
            for (int r = 1; ; r++) {
                waitFor(r);
                x = 1;
                seenByA = y;
                finish();
            }
        });
        Thread b = new Thread(() -> {
            for (int r = 1; ; r++) {
                waitFor(r);
                y = 1;
                seenByB = x;
                finish();
            }
        });
        a.setDaemon(true);          // they vanish with the program
        b.setDaemon(true);
        a.start();
        b.start();

        int[] counts = new int[4];
        long deadline = System.nanoTime() + 1_000_000_000L;
        for (int r = 1; r <= ROUNDS
                && System.nanoTime() < deadline; r++) {
            x = 0;
            y = 0;
            finished = 0;
            round = r;                                  // go!
            while (finished < 2) Thread.onSpinWait();   // finish line
            counts[seenByA * 2 + seenByB]++;
        }
        System.out.println("A=0 B=1: " + counts[1]);
        System.out.println("A=1 B=0: " + counts[2]);
        System.out.println("A=1 B=1: " + counts[3]);
        System.out.println("A=0 B=0: " + counts[0] + "  (impossible?)");
    }
}
```
```output any
A=0 B=1: 32024
A=1 B=0: 29605
A=1 B=1: 3
A=0 B=0: 38368  (impossible?)
```

The "impossible" result does happen, and how: on the machine with an ARM processor where this lesson was written it is the *most frequent* one. On your device the proportions will differ. For the first tens of thousands of rounds a slower, not yet optimised version of the code is running, in which the lines `x = 1` and `seenByA = y` are far apart in time, so the wonders begin only after the JIT has done its work. Each core put its own write aside and meanwhile read the other's variable, which still held zero. No ordering of the lines that you can draw will explain this. So the model "threads execute lines in turn" is wrong.

## Why "it works on my machine"

The liberties taken vary. x86 processors (desktop computers) are fairly strict: other cores see the writes in the order in which they were made, and only one kind of reordering is allowed: a read may overtake an earlier write. ARM, which sits in your phone and in new Macs, is far freer: without special instructions it may swap any independent reads and writes.

Hence a classic story. A race lives for years in code tested on x86. Then the program is run on ARM, and it falls apart. The processor is no worse, it has merely stopped covering up an old bug. Testing on one machine says nothing about another, and a new version of the JIT may break what worked yesterday.

What is needed is a contract that does not depend on the hardware. It exists, and it is the **Java Memory Model**, section 17.4 of the language specification. It took its present form in Java 5, after serious flaws were found in the original version.

## Happens-before: the contract

The model does not describe caches and buffers. It introduces a single relation between actions: **happens-before**. Its meaning is this:

> [!TIP]
> If action P *happens-before* action Q, then Q is guaranteed to see everything that P did. If there is no such link, Q may see anything among what is allowed: the old value, the new one, or the new one for one variable and the old one for another.

Do not let the name deceive you. It is not about time on the clock. A write may have happened half a second earlier, as in the first example, but without a happens-before link its "earlier" is worth nothing. And conversely: if the link exists, the JVM must both restrain the compiler from reordering and add the necessary barrier instructions for the processor.

Where does the link come from? Here is the complete list of the specification's rules:

1. **Program order.** Every action of a thread happens-before every later action of *the same* thread.
2. **Monitor.** Releasing a monitor happens-before every later acquisition of *the same* monitor.
3. **Volatile.** A write to a `volatile` variable happens-before every later read of *that same* variable.
4. **Start.** The call `t.start()` happens-before the first action of thread `t`.
5. **Termination.** The last action of thread `t` happens-before the return from `t.join()`, or the moment when `t.isAlive()` returned `false`.
6. **Interruption.** The call `t.interrupt()` happens-before the moment when `t` noticed the interruption.
7. **Default values.** The writing of zeros, `false` and `null` to fields happens-before the first action of any thread. Nobody will ever see garbage from memory.
8. **Finalizer.** The end of a constructor happens-before the start of that object's `finalize()`.
9. **Transitivity.** If P happens-before Q, and Q happens-before R, then P happens-before R.

The classes of `java.util.concurrent` add promises of their own, built on these: what was put into a `BlockingQueue` is visible to whoever took it; what was done before `countDown()` is visible after `await()`; what was done in a task is visible after `Future.get()`.

The last rule in the list is the most powerful. It joins links into a chain:

```text
 thread A                        thread B
 data = 42;
   │ (1) program order
   ▼
 release lock ─────(2)────────▶ acquire lock
                                   │ (1)
                                   ▼
                                 print(data)   → 42
```

Nobody protected `data` separately, but it "hitched a ride" with the lock. Releasing a monitor publishes, as it were, *everything* the thread has done so far. That is why `synchronized` gives not only mutual exclusion but **visibility** too, and why the reader needs the lock just as much as the writer: without acquiring the monitor, arrow (2) will not appear.

Now an earlier example can be explained as well. Why did we read an array of results without locks and always get the right sum? The write to a cell happens-before the end of the thread (1), the end of the thread happens-before the return from `join` (5), and the return happens-before the read (1). The chain is unbroken, and there is no need to test it on various processors.

:::quiz
Thread A executes `synchronized (m) { data = 1; }`. Thread B later executes `synchronized (k) { print(data); }`, where `m` and `k` are different objects. Is B guaranteed to see 1?
- [ ] Yes, because `synchronized` flushes all writes to memory
- [x] No, because the monitor rule applies only to the same monitor
- [ ] Yes, if enough time passed between the events
- [ ] No, because `data` is not `final`
! Rule 2 links the release and the acquisition of *one* monitor. Between different locks there is no link, however much time has passed. The idea of `synchronized` as "flushing the cache" lets you down here: the specification promises nothing of the kind.
:::

## The main theorem

Will we really have to draw arrows for every variable? Fortunately not. Two accesses to one variable, at least one of them a write, that are *not ordered* by happens-before make up a **data race**. And the model gives a wonderful guarantee:

**If a program has no data races at all, it behaves as if all the threads really were executing line by line, interleaved.**

In other words, the naive picture from the start of the lesson becomes true as soon as you remove the races. All the wonders with reordering are visible only to those who broke the contract. So the working rule is simple: every variable shared by several threads must be either immutable, or `volatile`, or *always* under the same lock, or handed over through `start`, `join` or a queue.

## Safe publication

The most treacherous consequence concerns objects. `new` seems to be an indivisible action. In fact it is several steps:

```text
config = new Config("en", 8080);

  1. allocate memory, fields = null, 0
  2. run the constructor: lang = "en", port = 8080
  3. write the reference to config
```

Without synchronisation another thread may see step 3 *earlier* than step 2. It will get a non-null reference to an object in which `lang` is still `null` and `port` is 0. An object that "cannot exist": the constructor always fills in the fields, after all!

Handing over an object in such a way that it is seen whole is called **safe publication**. The ways to do it are:

- assign it in a static initialiser (the JVM itself takes a lock while a class is being initialised);
- write it to a `volatile` field or an atomic reference;
- write and read it under one lock;
- pass it through a thread-safe collection or queue;
- make the object's fields `final`.

The last item is special. For `final` fields the specification (section 17.5) gives a separate guarantee: whoever obtains a reference to the object, and however, even through a race, will see the `final` fields as they were at the end of the constructor. That is why the immutable classes we talked about in the chapter on OOP are safe in a multithreaded program without any lock. So are records, because their fields are always `final`.

> [!WARNING]
> The guarantee holds only if `this` did not escape from the constructor earlier. If inside the constructor you wrote `registry.add(this)`, or started a thread that uses the object, someone will see it half-built, and `final` will not save you. Do not start threads or register listeners in a constructor.

> [!DEEP]
> Where are the barriers hiding in your code? On ARM the release of a monitor and a write to a `volatile` use instructions such as `stlr` (store-release), and a read uses `ldar` (load-acquire). The first does not let earlier actions "crawl" below it, the second does not let later ones above it. On x86 ordinary instructions are almost enough; only a heavy barrier after a `volatile` write is needed. The JVM picks them itself, and that is why the same race-free program is correct everywhere.

:::quiz
The class `Point` has two fields, filled in by the constructor. An object gets to another thread through an ordinary static field, without synchronisation. Which option guarantees that a reader who obtains a non-null reference will see the fields filled in?
- [ ] The fields are `private`, with no setters
- [ ] The constructor is marked `synchronized`
- [x] The fields are declared `final`
- [ ] The reading method is called after `Thread.sleep(100)`
! The special guarantee applies precisely to `final` fields. The absence of setters makes the object immutable in substance but gives no contract with the JVM. A constructor cannot be `synchronized` at all, that is a compilation error. And `sleep` creates no happens-before link.
:::

:::exercise A race detector
Real tools for finding races (ThreadSanitizer, for example) build a happens-before graph and check whether two accesses are linked. Let us make a small version.

The graph is given as a `Map<String, List<String>>`: arrows lead from an event to those it directly precedes. Complete the method `before(graph, from, to)`, which returns `true` if there is a path of *any* length from `from` to `to`. That is the transitivity rule. There are no cycles in the graph.

The method `verdict` is ready: if there is no path in either direction, it is a race.

@hint Recursion: `to` is reachable if it is among the direct neighbours of `from` or reachable from one of them.
@hint For an event with no arrows, `graph.getOrDefault(from, List.of())` gives an empty list.

```java starter
import java.util.List;
import java.util.Map;

public class Main {
    static boolean before(Map<String, List<String>> graph,
                          String from, String to) {
        return false;   // TODO
    }

    static String verdict(Map<String, List<String>> graph,
                          String a, String b) {
        boolean ordered = before(graph, a, b) || before(graph, b, a);
        return a + " / " + b + ": " + (ordered ? "ordered" : "RACE");
    }

    public static void main(String[] args) {
        Map<String, List<String>> graph = Map.of(
                "A: data=42", List.of("A: unlock m"),
                "A: unlock m", List.of("B: lock m", "A: log=1"),
                "B: lock m", List.of("B: read data"),
                "B: read data", List.of("B: read log"));
        System.out.println(verdict(graph, "A: data=42", "B: read data"));
        System.out.println(verdict(graph, "A: log=1", "B: read log"));
        System.out.println(verdict(graph, "B: read log", "A: data=42"));
    }
}
```
```java solution
import java.util.List;
import java.util.Map;

public class Main {
    static boolean before(Map<String, List<String>> graph,
                          String from, String to) {
        for (String next : graph.getOrDefault(from, List.of())) {
            if (next.equals(to) || before(graph, next, to)) return true;
        }
        return false;
    }

    static String verdict(Map<String, List<String>> graph,
                          String a, String b) {
        boolean ordered = before(graph, a, b) || before(graph, b, a);
        return a + " / " + b + ": " + (ordered ? "ordered" : "RACE");
    }

    public static void main(String[] args) {
        Map<String, List<String>> graph = Map.of(
                "A: data=42", List.of("A: unlock m"),
                "A: unlock m", List.of("B: lock m", "A: log=1"),
                "B: lock m", List.of("B: read data"),
                "B: read data", List.of("B: read log"));
        System.out.println(verdict(graph, "A: data=42", "B: read data"));
        System.out.println(verdict(graph, "A: log=1", "B: read log"));
        System.out.println(verdict(graph, "B: read log", "A: data=42"));
    }
}
```
```output
A: data=42 / B: read data: ordered
A: log=1 / B: read log: RACE
B: read log / A: data=42: ordered
```
:::

## Summary

- The compiler and the processor reorder and drop actions. One thread by itself does not see this; others do.
- Without a happens-before link another thread may never see a write, or may see writes in the wrong order.
- Links are created by a monitor, `volatile`, `start`, `join`, interruption and program order, and transitivity joins them into chains.
- A program without data races behaves as if the threads simply took turns. That is exactly what we are aiming for.
- Publish objects safely: the easiest ways are `final` fields or static initialisation.
- The ARM in your phone is freer than x86, so "it worked on the computer" is no argument.

Of the nine rules, we have only named the third, the one about `volatile`. It repairs our stuck reader with a single word, but it can do far less than people often expect of it. More on that next.
