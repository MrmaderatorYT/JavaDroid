# LongAdder, VarHandle and memory modes

Let us run an experiment. Four threads increment a counter together, a few million times in all. First the `AtomicLong` from the last lesson, then a `LongAdder`, which we have not met yet.

```java run jvm
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

public class Main {
    static long measure(Runnable increment) throws InterruptedException {
        Thread[] threads = new Thread[4];
        long start = System.nanoTime();
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 1_000_000; i++) increment.run();
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        return (System.nanoTime() - start) / 1_000_000;
    }

    public static void main(String[] args) throws InterruptedException {
        AtomicLong atomic = new AtomicLong();
        LongAdder adder = new LongAdder();
        System.out.println("AtomicLong: "
                + measure(() -> atomic.incrementAndGet()) + " ms");
        System.out.println("LongAdder:  "
                + measure(() -> adder.increment()) + " ms");
        System.out.println(atomic.get() + " " + adder.sum());
    }
}
```
```output any
AtomicLong: 71 ms
LongAdder:  14 ms
4000000 4000000
```

The answer is the same but the time is not, and the more cores there are, the bigger the gap. This is an illustration, not a benchmark: your device will show numbers of its own. The cause, however, is the same everywhere, and it lies not in Java but in the way cores share memory.

## A hot cell

A processor does not work with main memory directly. Each core has a cache of its own and keeps copies of **cache lines** there, chunks that are usually 64 bytes long. On some ARM processors a line is twice that. To *change* a line, a core has to become its sole owner and invalidate the copies in all the others.

Now picture four cores performing an atomic add on one number. The line with that number flies between them like a single pen between four people who all have to sign:

```text
core 1 ▓▓──────────▓▓──────────▓▓
core 2 ───▓▓──────────▓▓──────────
core 3 ──────▓▓──────────▓▓───────
core 4 ─────────▓▓──────────▓▓────
        ▓▓ owns the line    ── waits for it
```

There is no lock, yet there is a queue, only a hardware one. This is called **contention**. Add as many cores as you like, the counter will not speed up: it still changes one step at a time.

## Split it up and stop quarrelling

What does a supermarket do when a queue builds up at the only till? It opens another one. And in the evening the takings from all the tills are added together.

`LongAdder` does just that. While there is no contention, it adds to a single field, `base`. As soon as a CAS fails, it sets up an array of **cells**, and each thread adds to "its own". The method `sum()` adds up `base` and all the cells.

```text
AtomicLong          LongAdder
┌───────┐           base    ┌────┐
│ 4000  │ ← everyone        │ 12 │
└───────┘           cells   ├────┤
                   thread A │ 990│
                   thread B │1004│
                   thread C │ 996│
                   thread D │ 998│
                            └────┘   sum() = 4000
```

The array grows as needed, but not without limit: once its length has reached the number of cores, there is no point in making it larger. No more threads than that could run at the same time anyway.

We pay for the speed of writing when we read. `sum()` walks over all the cells and **is not a snapshot**: if other threads are adding at that moment, the result may not equal any value the counter ever had. For statistics that is a trifle. For "sell if there is a seat left" it is a disaster, and there is no `compareAndSet` here anyway.

| You need to | Class |
|---|---|
| Count events and read the total now and then | `LongAdder` |
| Know the exact new value (handing out numbers) | `AtomicLong` |
| Check a condition and change | `AtomicLong` |

:::quiz
A service gives every order a unique, increasing number. Why is `LongAdder` unsuitable?
- [ ] It is slower than `AtomicLong` under load
- [ ] It may lose some of the increments
- [x] `increment()` returns nothing, and a separate `sum()` may give two threads the same number
- [ ] It does not guarantee visibility between threads
! No increment is lost, and the speed is excellent. But "increment and find out the result" has to be one action, and with `LongAdder` it is two. `AtomicLong.incrementAndGet()` does it indivisibly.
:::

### LongAccumulator: not only addition

`LongAdder` is a special case of a broader idea. `LongAccumulator` takes any operation together with its identity element:

```java run jvm
import java.util.concurrent.atomic.LongAccumulator;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        LongAccumulator max = new LongAccumulator(Long::max, Long.MIN_VALUE);
        LongAccumulator min = new LongAccumulator(Long::min, Long.MAX_VALUE);

        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            int shift = t;
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 1000; i++) {
                    long value = (i * 37L + shift * 1000) % 4000;
                    max.accumulate(value);
                    min.accumulate(value);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("smallest " + min.get() + ", largest " + max.get());
    }
}
```
```output
smallest 0, largest 3999
```

The operation must not depend on order, because nobody knows who will land in which cell. Addition, maximum, minimum and bitwise "or" are fine. Subtraction is not.

## Neighbours that get in the way: false sharing

Cache lines have a treacherous consequence. Two *different* counters that lie side by side end up in one line. Thread A touches only the first, thread B only the second, and logically they are independent. Yet the cores still snatch the line from each other, because only a whole line can be owned. This is called **false sharing**.

```java run jvm
import java.util.concurrent.atomic.AtomicLongArray;

public class Main {
    static long race(int first, int second) throws InterruptedException {
        AtomicLongArray cells = new AtomicLongArray(64);
        Thread a = new Thread(() -> spin(cells, first));
        Thread b = new Thread(() -> spin(cells, second));
        long start = System.nanoTime();
        a.start();
        b.start();
        a.join();
        b.join();
        return (System.nanoTime() - start) / 1_000_000;
    }

    static void spin(AtomicLongArray cells, int index) {
        for (int i = 0; i < 3_000_000; i++) cells.incrementAndGet(index);
    }

    public static void main(String[] args) throws InterruptedException {
        race(16, 48);                        // warm-up
        System.out.println("near:  " + race(16, 17) + " ms");
        System.out.println("far:   " + race(16, 48) + " ms");
    }
}
```
```output any
near:  62 ms
far:   13 ms
```

The same operations, the same array, only the distance between the cells is different. The cure is to move hot data apart so that each piece has a line of its own. That is exactly why the cells of `LongAdder` inside the JDK carry the annotation `@Contended`: the JVM surrounds them with empty space. Ordinary code has no access to that annotation, and false sharing is worth thinking about only when a profiler has pointed it out.

## VarHandle: atomicity without an extra object

An `AtomicInteger` is a separate object with a header, plus a reference to it. If a program has a million nodes with a "taken" flag in each, a million wrappers waste a noticeable amount of memory. Can we do a CAS directly on a field of our own?

For years the JDK authors used an internal class, `sun.misc.Unsafe`, for this. The name is no joke: a wrong offset corrupted memory or crashed the JVM. Java 9 brought a safe replacement, `VarHandle`, a "handle" on a variable: a field, an array element or a region of a buffer. The memory-access methods of `Unsafe` are now deprecated and are being removed step by step.

```java run jvm
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

public class Main {
    static class Job {
        private static final VarHandle TAKEN;
        static {
            try {
                TAKEN = MethodHandles.lookup()
                        .findVarHandle(Job.class, "taken", boolean.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private volatile boolean taken;

        boolean claim() {
            return TAKEN.compareAndSet(this, false, true);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Job job = new Job();
        int[] winners = new int[1];
        Thread[] threads = new Thread[8];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                if (job.claim()) winners[0]++;
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("winners: " + winners[0]);
    }
}
```
```output
winners: 1
```

There is one handle for the whole class, which is why it is `static final`: that lets the JIT replace the call with a single processor instruction. The field name is checked once, at creation, and access rights are taken care of by `lookup()`. An ordinary `lookup()` will not reach somebody else's `private` field.

> [!WARNING]
> The compiler does not check the arguments of a `VarHandle`. The methods are declared with `Object...`, so `TAKEN.compareAndSet(this, 0, 1)` compiles and fails only at run time, with a `WrongMethodTypeException`. So keep the handle private and expose ordinary typed methods, such as `claim()`.

On Android the class `VarHandle` is available from version 13 (API 33), so for older devices use the ordinary atomic classes.

:::quiz
Why is it safe to do `winners[0]++` in this example, although the array is not `volatile` and there is no lock?
- [ ] Arrays in Java are atomic
- [x] At most one thread executes the line, and `main` reads after `join()`
- [ ] `claim()` acquires the lock of the object `job`
- [ ] The `++` operation on an array element is indivisible
! The CAS picks a single winner, so `winners[0]` is never written concurrently. And the end of a thread happens-before the return from `join()`, so `main` sees its write. There is no lock, and `++` is still three separate actions.
:::

## The strength of guarantees: four modes

So far we have known two kinds of access: plain and `volatile`. The first is cheap and promises nothing, the second promises everything. `VarHandle` opens up the scale between them. The same variable can be read in four ways:

| Mode | Methods | What it promises |
|---|---|---|
| plain | `get`, `set` | nothing to other threads |
| opaque | `getOpaque`, `setOpaque` | the write will be seen eventually; order for *this* variable |
| acquire / release | `getAcquire`, `setRelease` | everything written before the release is visible after the acquire |
| volatile | `getVolatile`, `setVolatile` | the same + a single common order of such operations |

Each row includes the guarantees of the one above. The most used pair is **acquire/release**, "handing over a parcel". The sender packs the data and then sticks on a "ready" label (release). The recipient sees the label (acquire) and can be sure the contents are already in place.

```java run jvm
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

public class Main {
    static int data;            // an ordinary field, not volatile
    static boolean ready;
    static final VarHandle READY;
    static {
        try {
            READY = MethodHandles.lookup()
                    .findStaticVarHandle(Main.class, "ready", boolean.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread reader = new Thread(() -> {
            while (!(boolean) READY.getAcquire()) Thread.onSpinWait();
            System.out.println("received: " + data);
        });
        reader.start();

        data = 42;                  // 1. the contents
        READY.setRelease(true);     // 2. the label
        reader.join();
    }
}
```
```output
received: 42
```

`setRelease` forbids earlier writes to "seep" below it. `getAcquire` forbids later reads to rise above it. That is enough for `data` to be visible.

```text
 writer                        reader
 data = 42      ┐ not below    while (!getAcquire(ready))
 setRelease ────┘──────────→   ┌ not above
                               └ print(data)
```

### What acquire/release lacks

In what way, then, is `volatile` stronger? The classic example has each thread first raise *its own* flag and then look at *the other's*:

```text
        x = 0, y = 0
 thread 1           thread 2
 x = 1              y = 1
 r1 = y             r2 = x
```

Common sense says that one of them must have been second, so at least one thread will see a one. With `volatile` that is indeed so. But with release/acquire two zeros are allowed: a write may sit in the core's buffer for a while as the core already reads another variable. A release only holds back what came *before* the write, not a read after it. That is why algorithms that rely on "I raised my flag and looked at my neighbour's" need `volatile` itself.

> [!DEEP]
> On x86 ordinary writes and reads are already ordered almost like release/acquire, so the only gain there is more freedom for the compiler. ARM orders things more weakly, and the difference is real: `setRelease` becomes the instruction `stlr`, `getAcquire` becomes `ldar` or `ldapr`, and plain access becomes the ordinary `str` and `ldr`. A mistake with modes can stay hidden for years on an x86 server and surface on a phone.

> [!TIP]
> In application code you need the two outer rows of the table: plain access and `volatile`. The modes in between were made for library authors who have measured that it is the memory barrier that slows them down. They are worth knowing about if you read the JDK sources, where they turn up at every step.

:::exercise Statistics without locks
Collect statistics on a server's responses from several threads. The class `Stats` has to accumulate the number of measurements, the sum, and the smallest and largest values. Use two `LongAdder`s and two `LongAccumulator`s.

`toString()` has to return a string of the form `n=…, sum=…, min=…, max=…` (with the data in place of the dots).

@hint The identity element for a minimum is `Long.MAX_VALUE`, for a maximum it is `Long.MIN_VALUE`.
@hint `record` has four short lines: `count.increment()`, `sum.add(ms)` and two calls of `accumulate(ms)`.

```java starter jvm
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

public class Main {
    static class Stats {
        private final LongAdder count = new LongAdder();
        // TODO: three more fields

        void record(long ms) {
            count.increment();
            // TODO
        }

        @Override
        public String toString() {
            return "n=" + count.sum();   // TODO
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Stats stats = new Stats();
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                for (int i = 1; i <= 500; i++) stats.record(id * 500 + i);
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(stats);
    }
}
```
```java solution jvm
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

public class Main {
    static class Stats {
        private final LongAdder count = new LongAdder();
        private final LongAdder sum = new LongAdder();
        private final LongAccumulator min =
                new LongAccumulator(Long::min, Long.MAX_VALUE);
        private final LongAccumulator max =
                new LongAccumulator(Long::max, Long.MIN_VALUE);

        void record(long ms) {
            count.increment();
            sum.add(ms);
            min.accumulate(ms);
            max.accumulate(ms);
        }

        @Override
        public String toString() {
            return "n=" + count.sum() + ", sum=" + sum.sum()
                    + ", min=" + min.get() + ", max=" + max.get();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Stats stats = new Stats();
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                for (int i = 1; i <= 500; i++) stats.record(id * 500 + i);
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(stats);
    }
}
```
```output
n=2000, sum=2001000, min=1, max=2000
```
:::

## Summary

- A single atomic cell becomes a bottleneck under load: only one core at a time can change a cache line.
- `LongAdder` spreads additions over cells. Writing is fast, and `sum()` is approximate while work is going on.
- Independent variables in one cache line get in each other's way too: that is false sharing.
- `VarHandle` gives CAS and precise access modes for an ordinary field, with no wrapper object and no `Unsafe`.
- The modes from weak to strong: plain, opaque, acquire/release, volatile. If in doubt, use `volatile`.

So far threads have competed for data. Next we teach them to cooperate: to gather in a group, to wait for one another and to let through no more than a few at a time.
