# Virtual threads in practice

The clearest server code looks like this: a request arrives, there is a thread for it, and that thread does everything from beginning to end. It queries the database and waits. It asks a neighbouring service and waits. It answers. This style is called **thread-per-request**, and people love it because the code reads from top to bottom, `try`/`catch` works, and a stack trace shows the whole path.

The style had one flaw: there were not enough threads. A platform thread is heavy, and a few thousand are already a problem. So pools were limited, requests queued up, and those who wanted more rewrote everything with callbacks and `CompletableFuture`. We have just walked that road and seen what it costs.

Virtual threads remove the cause, not the symptom. How they are built you already know from the chapter on threads: the JVM takes a virtual thread off its carrier while it waits. Now let us learn to work with them every day.

## An executor that hoards nothing

```java run jvm
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static long serve(ExecutorService executor, int requests) {
        AtomicInteger done = new AtomicInteger();
        long start = System.nanoTime();
        try (executor) {
            for (int i = 0; i < requests; i++) {
                executor.submit(() -> {
                    Thread.sleep(Duration.ofMillis(50));    // the "database"
                    return done.incrementAndGet();
                });
            }
        }
        System.out.print(done + " requests in ");
        return (System.nanoTime() - start) / 1_000_000;
    }

    public static void main(String[] args) {
        System.out.println(serve(Executors.newFixedThreadPool(50), 1000)
                + " ms (pool of 50)");
        System.out.println(serve(Executors.newVirtualThreadPerTaskExecutor(), 1000)
                + " ms (virtual)");
    }
}
```
```output any
1000 requests in 1089 ms (pool of 50)
1000 requests in 79 ms (virtual)
```

`newVirtualThreadPerTaskExecutor()` returns the same `ExecutorService` interface, so the rest of the code did not change. But it is *not a pool*. A new thread is created for each task and disappears when the task is done. There is no queue, no limit, and no reuse either.

The arithmetic is simple. Fifty threads serve a thousand requests in twenty waves of 50 ms, which is about a second. A thousand virtual ones wait out their 50 ms *simultaneously*. Remember Little's law: throughput equals the number of concurrent tasks divided by their duration. Virtual threads do not make a request faster, they only allow you to have more of them at the same time.

> [!WARNING]
> Do not put virtual threads in a pool: no `newFixedThreadPool(200, Thread.ofVirtual().factory())`, nor anything like it. A pool exists to economise on expensive threads. A virtual thread costs about as much as an object on the heap, so there is nothing to save. If you need a limit, limit the *resource*, not the threads.

## The same task done two ways

Let us compare fairly. We need to find a user, then ask for the user's orders and bonus points *at the same time*, build a string, and if the points are unavailable, count them as zero.

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static String user(int id) {
        return "Olia";
    }

    static int orders(String user) {
        return 3;
    }

    static int bonus(String user) {
        throw new IllegalStateException("bonus service is down");
    }

    // Way 1: a chain, no thread waits
    static CompletableFuture<String> chained(int id, ExecutorService io) {
        return CompletableFuture.supplyAsync(() -> user(id), io)
                .thenCompose(name -> {
                    var orders = CompletableFuture
                            .supplyAsync(() -> orders(name), io);
                    var bonus = CompletableFuture
                            .supplyAsync(() -> bonus(name), io)
                            .exceptionally(e -> 0);
                    return orders.thenCombine(bonus,
                            (o, b) -> name + ": " + o + " orders, " + b + " points");
                });
    }

    // Way 2: ordinary code, the thread waits, and that is cheap
    static String direct(int id, ExecutorService io) throws Exception {
        String name = user(id);
        Future<Integer> orders = io.submit(() -> orders(name));
        Future<Integer> bonus = io.submit(() -> bonus(name));
        int points;
        try {
            points = bonus.get();
        } catch (ExecutionException e) {
            points = 0;
        }
        return name + ": " + orders.get() + " orders, " + points + " points";
    }

    public static void main(String[] args) throws Exception {
        try (ExecutorService io = Executors.newVirtualThreadPerTaskExecutor()) {
            System.out.println(chained(7, io).join());
            System.out.println(io.submit(() -> direct(7, io)).get());
        }
    }
}
```
```output
Olia: 3 orders, 0 points
Olia: 3 orders, 0 points
```

The answer is the same. The difference lies in what would come next. Add a retry loop to `direct`, a condition, a `finally`, a breakpoint in the debugger, and it will all work, because this is ordinary Java. In `chained` each of these wishes means looking for a special method or writing recursion. And when something fails, the stack trace will show the line in `direct` where we were waiting, and the cause in `bonus`. With the chain, most lines of the trace are the innards of `CompletableFuture`.

Does this mean that the last two lessons were in vain? No. `CompletableFuture` is still the right choice where a result comes *from a callback* (libraries with an asynchronous API, `HttpClient.sendAsync`, UI events), where you need "the first of several", and wherever there are no virtual threads. But as a way of *not waiting in order to save threads* it has played its part.

:::quiz
A team switched from a pool of 100 threads to virtual ones. The service computes password hashes, and each request loads a core at 100% for 200 ms. What will change?
- [ ] Throughput will grow tens of times
- [x] Almost nothing: the bottleneck is the processor, and there are no more cores than before
- [ ] Each request will take less time
- [ ] Virtual threads will vanish in the middle of a computation
! Virtual threads win on *waiting*. Computation occupies the carrier completely, and there are as many carriers as cores. There is less fairness, too: a virtual thread that computes without pauses does not give up its carrier voluntarily.
:::

## Limit the resource, not the threads

The pool of 50 threads did an extra service that nobody noticed: there were never more than 50 requests to the database. By removing the pool we removed the fuse as well. Ten thousand virtual threads will politely knock at a database designed for twenty connections and bring it down.

The fuse has to be put in explicitly. We know its name:

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final Semaphore connections = new Semaphore(20);
    static final AtomicInteger active = new AtomicInteger();
    static final AtomicInteger peak = new AtomicInteger();

    static int query(int id) throws InterruptedException {
        connections.acquire();
        try {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            Thread.sleep(5);
            active.decrementAndGet();
            return id;
        } finally {
            connections.release();
        }
    }

    public static void main(String[] args) {
        AtomicInteger answered = new AtomicInteger();
        try (ExecutorService io = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 500; i++) {
                int id = i;
                io.submit(() -> {
                    query(id);
                    return answered.incrementAndGet();
                });
            }
        }
        System.out.println("answers: " + answered);
        System.out.println("at most 20 to the database: " + (peak.get() <= 20));
    }
}
```
```output
answers: 500
at most 20 to the database: true
```

The other 480 threads wait in the semaphore's queue, and that bothers nobody: a waiting thread is just a small piece of stack on the heap. Compared with a pool there is also the advantage of precision. One semaphore for the database, another for a slow service, and the rest of the code is not limited by anything.

> [!TIP]
> A semaphore limits simultaneous *accesses*, but not the number of requests that are waiting. If requests arrive faster than the database can cope, the queue in front of the semaphore grows without end. For external load use `tryAcquire` with a timeout and honestly answer "overloaded".

## One for each thread? Not any more

`ThreadLocal` has long been used as a cache: "creating a heavy object is expensive, so let each thread have its own". That works when there are twenty threads and they live for years. Now let us count how many buffers are created for a thousand tasks:

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static int buffersFor(ExecutorService executor) {
        AtomicInteger created = new AtomicInteger();
        ThreadLocal<byte[]> buffer = ThreadLocal.withInitial(() -> {
            created.incrementAndGet();
            return new byte[1024];
        });
        try (executor) {
            for (int i = 0; i < 1000; i++) {
                executor.execute(() -> buffer.get()[0] = 1);
            }
        }
        return created.get();
    }

    public static void main(String[] args) {
        int pooled = buffersFor(Executors.newFixedThreadPool(4));
        System.out.println("pool: at most 4 → " + (pooled <= 4));
        System.out.println("virtual: "
                + buffersFor(Executors.newVirtualThreadPerTaskExecutor()));
    }
}
```
```output
pool: at most 4 → true
virtual: 1000
```

A virtual thread runs one task and disappears, so a "cache per thread" is created anew every time and helps nobody. Technically `ThreadLocal` works, but for caching heavy objects it is harmful here. Shared immutable objects (a `DateTimeFormatter`, for example) are best simply kept in a `static final`. And for passing the context of a request there is a new mechanism, `ScopedValue`, which awaits us in the next lesson.

:::quiz
After switching to virtual threads a service began to get "too many connections" from its database. Which fix is best?
- [ ] Bring back `newFixedThreadPool`, since virtual threads are unreliable
- [ ] Limit the number of carriers with a JVM option
- [ ] Add a `Thread.sleep` before each query
- [x] Put a semaphore or a connection pool right in front of the database
! The limited resource here is connections, so that is what must be guarded. Limiting the carriers will not help: a virtual thread frees its carrier while it waits for the database, so there will be just as many simultaneous queries. A thread pool would work, but it would also limit everything that has nothing to do with the database.
:::

## Pinned threads: diagnosis on Java 21

When a virtual thread waits, the JVM takes it off its carrier. But in Java 21 there are circumstances in which it cannot be taken off, and the thread is **pinned**: it is waiting inside `synchronized`, or there is a native method on its stack. The carrier sleeps along with it. Carriers are few, as many as there are cores. A few pinned threads, and *all* the virtual threads of the program stand still.

```java
synchronized (lock) {
    return socket.getInputStream().read();   // the carrier sleeps too
}
```

A short `synchronized` with no waiting inside is perfectly safe. What you need to look for is only the combination "monitor + long wait". The fix is mechanical: replace it with a `ReentrantLock`.

```java
lock.lock();
try {
    return socket.getInputStream().read();   // the carrier is free
} finally {
    lock.unlock();
}
```

How do you find such places when they are in somebody else's library? On Java 21 there are two ways:

```text
$ java -Djdk.tracePinnedThreads=short Main
VirtualThread[#20]/runnable@ForkJoinPool-1-worker-1 reason:MONITOR
    Main.slow(Main.java:12) <== monitors:1

$ jfr print --events jdk.VirtualThreadPinned recording.jfr
```

The first prints the line of code that pinned the carrier. The second reads a Java Flight Recorder recording: the event is written if the pinning lasted longer than 20 ms.

> [!NOTE]
> Since Java 24 (JEP 491) monitors no longer pin: the JVM has learned to take a thread off its carrier inside `synchronized` as well. The property `jdk.tracePinnedThreads` has been removed there, while the JFR event remains for the rare cases with native code. If you work on 25, there is no need for a mass replacement of `synchronized` with `ReentrantLock`.

An ordinary `jstack` dump does not show virtual threads: there could be millions of them. For those there is a separate command, which can produce JSON too:

```text
$ jcmd <pid> Thread.dump_to_file -format=json threads.json
```

> [!DEEP]
> By default virtual threads have no names, and in a log there will be an empty space instead of a name. You can name them through a factory: `Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("request-", 0).factory())`. Two more properties are worth remembering: virtual threads are always daemons, and their priority is always normal, and neither can be changed.

## A short guide

| Work | What to use |
|---|---|
| A lot of waiting: network, database, files | a virtual thread per task |
| Computation | a pool the size of the number of cores, `ForkJoinPool` |
| A limited resource | a `Semaphore` in front of it |
| An API with callbacks | `CompletableFuture` |
| On a schedule | a `ScheduledExecutorService` that starts virtual ones |

And on Android? The Android SDK has no `newVirtualThreadPerTaskExecutor()` method. Ordinary pools or Kotlin coroutines are still used there. The examples in this lesson are run by the JVM built into JavaDroid.

:::exercise A parallel map with a limit
Write the method `mapLimited(items, limit, work)`. It applies `work` to each element in a virtual thread of its own, but no more than `limit` threads work at the same time. It returns the results as a list in the *original* order.

The program checks the order and the largest number working at once.

@hint Inside: a `Semaphore`, a list of `Future`s and `try (var io = Executors.newVirtualThreadPerTaskExecutor())`.
@hint The task: `acquire()`, and then `try { return work.apply(item); } finally { release(); }`.
@hint First submit them all, then collect with `get()` in a second loop: the order is preserved by itself.

```java starter jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

public class Main {
    static <T, R> List<R> mapLimited(List<T> items, int limit,
                                     Function<T, R> work) throws Exception {
        // TODO: a virtual thread per element, a semaphore of limit
        return new ArrayList<>();
    }

    static final AtomicInteger active = new AtomicInteger();
    static final AtomicInteger peak = new AtomicInteger();

    static String load(int id) {
        peak.accumulateAndGet(active.incrementAndGet(), Math::max);
        try {
            Thread.sleep(20 + (id * 7) % 30);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        active.decrementAndGet();
        return "#" + id;
    }

    public static void main(String[] args) throws Exception {
        List<Integer> ids = List.of(1, 2, 3, 4, 5, 6, 7, 8);
        System.out.println(mapLimited(ids, 3, id -> load(id)));
        System.out.println("limit respected: "
                + (peak.get() >= 1 && peak.get() <= 3));
    }
}
```
```java solution jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

public class Main {
    static <T, R> List<R> mapLimited(List<T> items, int limit,
                                     Function<T, R> work) throws Exception {
        Semaphore slots = new Semaphore(limit);
        List<Future<R>> futures = new ArrayList<>();
        try (var io = Executors.newVirtualThreadPerTaskExecutor()) {
            for (T item : items) {
                futures.add(io.submit(() -> {
                    slots.acquire();
                    try {
                        return work.apply(item);
                    } finally {
                        slots.release();
                    }
                }));
            }
            List<R> results = new ArrayList<>();
            for (Future<R> future : futures) results.add(future.get());
            return results;
        }
    }

    static final AtomicInteger active = new AtomicInteger();
    static final AtomicInteger peak = new AtomicInteger();

    static String load(int id) {
        peak.accumulateAndGet(active.incrementAndGet(), Math::max);
        try {
            Thread.sleep(20 + (id * 7) % 30);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        active.decrementAndGet();
        return "#" + id;
    }

    public static void main(String[] args) throws Exception {
        List<Integer> ids = List.of(1, 2, 3, 4, 5, 6, 7, 8);
        System.out.println(mapLimited(ids, 3, id -> load(id)));
        System.out.println("limit respected: "
                + (peak.get() >= 1 && peak.get() <= 3));
    }
}
```
```output
[#1, #2, #3, #4, #5, #6, #7, #8]
limit respected: true
```
:::

## Summary

- `newVirtualThreadPerTaskExecutor()` gives each task a thread of its own. Simple "thread per request" code scales again.
- The gain is where there is waiting. It will not speed up computation.
- Virtual threads are not pooled, and limits are placed on the resource: a `Semaphore`, a connection pool.
- `ThreadLocal` as a cache loses its point, because a thread lives for one task.
- On Java 21 a long wait inside `synchronized` pins the carrier. Look for such places through `jdk.tracePinnedThreads` or JFR; from Java 24 on, this limitation is gone.

Threads have become cheap, and we boldly start them in heaps. One question remains: who will see to it that none gets lost when its neighbour has failed? The answer is structured concurrency.
