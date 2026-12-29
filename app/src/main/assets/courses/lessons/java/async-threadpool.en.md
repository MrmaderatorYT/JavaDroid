# ThreadPoolExecutor: size, queue, rejection

Ask a few programmers how a pool with 2 core threads, a maximum of 4 and a queue of 2 works. Most will say: "First it grows to four threads, then it starts queueing." Let us check. We submit tasks one at a time, none of which finishes until we allow it, and look at the state of the pool after each:

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class Main {
    public static void main(String[] args) {
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2, 4,                           // core, maximum
                10, TimeUnit.SECONDS,           // life of a spare one
                new ArrayBlockingQueue<>(2));   // the queue

        for (int i = 1; i <= 7; i++) {
            try {
                pool.execute(() -> {
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                System.out.println(i + ": threads " + pool.getPoolSize()
                        + ", queued " + pool.getQueue().size());
            } catch (RejectedExecutionException e) {
                System.out.println(i + ": rejected");
            }
        }
        release.countDown();
        pool.close();
        System.out.println("completed " + pool.getCompletedTaskCount());
    }
}
```
```output
1: threads 1, queued 0
2: threads 2, queued 0
3: threads 2, queued 1
4: threads 2, queued 2
5: threads 3, queued 2
6: threads 4, queued 2
7: rejected
completed 6
```

The third and fourth tasks went into the queue although the pool could have grown. New threads appeared only once the queue **was full**. This is the most important and the least obvious trait of `ThreadPoolExecutor`, and almost everything in this lesson follows from it.

## The order of decisions

When a task arrives, the pool goes through four steps:

```text
 task
    │
    ▼
 threads < core?  ──yes──→ new thread
    │ no
    ▼
 queue accepts?   ──yes──→ into the queue
    │ no
    ▼
 threads < max?   ──yes──→ new temporary thread
    │ no
    ▼
 rejection (RejectedExecutionHandler)
```

Why this way? The authors reasoned that `core` is the size at which the machine works best. As long as the queue accepts work, the pool is coping, and there is no point in spawning threads beyond the optimum. Temporary threads are an emergency mode. When the load subsides, a thread that has been idle for `keepAliveTime` disappears, and the pool returns to `core`.

> [!WARNING]
> The second row of the diagram has a harsh consequence. If the queue is **unbounded**, it always "accepts", and things will *never* get as far as `max`. The code `new ThreadPoolExecutor(2, 100, …, new LinkedBlockingQueue<>())` looks as though the pool will grow to a hundred threads under load, yet it will have two for ever.

:::quiz
A pool was created with core = 5, max = 50 and `new LinkedBlockingQueue<>(1000)`. 300 long tasks arrive at once. How many threads are working?
- [ ] 50, because there are more tasks than the maximum
- [ ] 300
- [x] 5
- [ ] About 30, the pool picks the size by itself
! Five tasks got the core threads, and 295 fitted into the queue. A sixth thread will appear only when the queue of a thousand places is full to the brim. To make the pool grow earlier, you shrink the queue or raise `core`.
:::

## What the ready-made factories hide

The methods of `Executors` are just convenient combinations of the same parameters:

| Factory | core / max | Queue | What you risk |
|---|---|---|---|
| `newFixedThreadPool(n)` | n / n | unbounded | memory: tasks pile up |
| `newSingleThreadExecutor()` | 1 / 1 | unbounded | the same |
| `newCachedThreadPool()` | 0 / ∞ | `SynchronousQueue` | threads: there may be thousands |

Look at the last row. A queue of zero capacity accepts a task only if some thread is waiting for work *right now*. If none is, the pool creates a new one, with no limit whatsoever. For hundreds of short jobs that is excellent. Under a flood of requests it is a straight road to `unable to create native thread`.

`newFixedThreadPool` fails differently: there are as many threads as you asked for, but the queue grows until it has eaten the heap. Both factories are fine for small programs. For a server, or an application under pressure from outside, put a `ThreadPoolExecutor` together yourself, with a bounded queue and a deliberately chosen rejection policy.

## When there is no room

Rejection is not an accident but a plan. The pool says "I will take no more", and someone has to decide what to do. There are four ready-made options, all nested in `ThreadPoolExecutor`:

- **`AbortPolicy`** (the default) throws a `RejectedExecutionException` at the submitter.
- **`CallerRunsPolicy`** runs the task in the submitter's thread.
- **`DiscardPolicy`** silently throws the task away.
- **`DiscardOldestPolicy`** throws away the oldest one in the queue and tries again.

The second is the most interesting. The thread that submits work sets about it itself, and so for a while it submits nothing new. This is the backpressure we already know, obtained with a single line:

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    public static void main(String[] args) {
        CountDownLatch busy = new CountDownLatch(1);
        AtomicInteger byPool = new AtomicInteger();
        AtomicInteger byMain = new AtomicInteger();
        Thread main = Thread.currentThread();

        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 1, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(1),
                new ThreadPoolExecutor.CallerRunsPolicy());

        for (int i = 0; i < 10; i++) {
            pool.execute(() -> {
                if (Thread.currentThread() == main) {
                    byMain.incrementAndGet();
                    return;
                }
                try {
                    busy.await();               // the pool is busy for long
                    byPool.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        busy.countDown();
        pool.close();
        System.out.println("done by pool: " + byPool);
        System.out.println("done by main: " + byMain);
    }
}
```
```output
done by pool: 2
done by main: 8
```

The first task took the only thread, the second went into the queue, and the remaining eight had to be done by `main` itself. If each took a second, `main` would submit nothing new for eight seconds, and the pool would have time to catch up.

> [!WARNING]
> On Android, `CallerRunsPolicy` in the UI thread means that a heavy task will suddenly run right there, and the screen will freeze. The same goes for a thread that accepts network connections. When you choose a policy, know *who* submits the work.

`DiscardPolicy` is appropriate, if at all, for optional things such as telemetry snapshots. If you choose it, count what you throw away: a policy of your own is written as a lambda, `(task, executor) -> dropped.incrementAndGet()`.

## Give your threads names

In a thread dump `pool-3-thread-7` says nothing. You can pass a thread factory of your own as the last argument:

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

public class Main {
    public static void main(String[] args) throws Exception {
        ThreadFactory factory = Thread.ofPlatform()
                .name("downloader-", 1)         // counter from 1
                .daemon(true)
                .factory();

        try (ExecutorService pool = Executors.newFixedThreadPool(2, factory)) {
            for (int i = 0; i < 2; i++) {
                String name = pool.submit(
                        () -> Thread.currentThread().getName()).get();
                System.out.println(name);
            }
        }
    }
}
```
```output
downloader-1
downloader-2
```

One more small detail shows here. The first task had already finished and thread 1 was free, and yet the second one got a *new* thread. While there are fewer workers than `core`, the pool creates new ones and does not look for idle ones.

A factory is also a convenient place to set the daemon flag, the priority and the uncaught exception handler.

## How many threads do you need

A question from job interviews and from life. The answer depends on *what the thread is doing* while the task is running.

**Computing (CPU).** The thread keeps the processor hot all the time. More threads than cores will only add switching. So the number of threads equals the number of cores, sometimes plus one to spare.

**Waiting (IO).** The thread has sent a request and sleeps for 95% of the time. The core is free meanwhile, so there can be far more threads. Brian Goetz gave a simple estimate in the book *Java Concurrency in Practice*:

```text
threads = cores × (1 + waiting time / computing time)
```

```java run
int cores = 8;      // availableProcessors() will tell you yours
IntBinaryOperator threads = (wait, compute) ->
        cores * (compute + wait) / compute;

System.out.println("computing:             " + threads.applyAsInt(0, 10));
System.out.println("request 90 ms + 10 ms: " + threads.applyAsInt(90, 10));
System.out.println("request 495 + 5 ms:    " + threads.applyAsInt(495, 5));
```
```output
computing:             8
request 90 ms + 10 ms: 80
request 495 + 5 ms:    800
```

The third line is a hint: as soon as the work becomes nothing but waiting, the formula asks for hundreds of threads, and platform threads are too heavy for that. There the territory of virtual ones begins.

> [!NOTE]
> The formula is a starting point for measurements, not the truth. It knows nothing of the database connection pool with 20 places, of the limit on somebody else's API or of memory. The bottleneck will be the tightest of the resources.

### Little's law: a check on a napkin

There is another formula, remarkably simple and at the same time a proven theorem: **L = λ × W**. The average number of tasks in a system equals the arrival rate multiplied by the time spent in it.

200 requests arrive per second, each takes 0.25 s. So on average 200 × 0.25 = 50 requests are being handled *at the same time*. A pool of 20 threads will not cope with that, whatever its queue. And if the database suddenly starts answering in a second, there will be 200 at a time. Nothing but the database has changed, yet a pool that had capacity to spare is bursting at the seams. That is why services go down "out of the blue".

:::quiz
A pool receives 100 tasks per second, each of which is 40 ms of pure waiting. How many threads are needed at the very least?
- [ ] 100
- [x] 4, and a little more to allow for bursts
- [ ] 40
- [ ] As many as there are cores
! By Little's law, 100 × 0.04 = 4 tasks at a time. Exactly four threads would be 100% busy, and at the slightest burst the queue would start growing, so you take some to spare. The number of cores matters for computation, whereas here the threads only wait.
:::

## A pool that waits for itself

The most insidious mistake with pools needs no lock at all. A task submits a subtask *to the same pool* and waits for the result:

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class Main {
    public static void main(String[] args) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1);

        Future<String> report = pool.submit(() -> {
            Future<String> part = pool.submit(() -> "table");
            return "report with part: " + part.get();   // waiting for… whom?
        });

        try {
            System.out.println(report.get(150, TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            System.out.println("stuck: the report waits for its part,");
            System.out.println("and the queued part waits for the report");
        }
        pool.shutdownNow();
        System.out.println("closed: "
                + pool.awaitTermination(1, TimeUnit.SECONDS));
    }
}
```
```output
stuck: the report waits for its part,
and the queued part waits for the report
closed: true
```

This is a **thread pool deadlock**, also known as a starvation deadlock. The deadlock detection in `jstack` will not notice it: there is no cycle of locks, all the threads are simply "waiting". With a pool of ten threads the same will happen, only less often: when ten reports arrive at once. That is, not in testing but on a Friday evening.

The cures:

1. Do not wait inside a pool for a task of the same pool. Different levels of work get different pools.
2. Build a chain without waiting, through `CompletableFuture`.
3. For problems that naturally split into subproblems use `ForkJoinPool`: its `join` can work instead of sleeping.

> [!DEEP]
> `ThreadPoolExecutor` has hooks for subclasses: `beforeExecute`, `afterExecute`, `terminated`. They are used to time tasks, set and clear `ThreadLocal`s and count errors. The pool keeps its state and its number of workers in a single `AtomicInteger` named `ctl`: the top three bits are the state, the rest is the count. One number can be changed with one CAS, so the state never gets out of step with the count.

:::exercise An honest pool
Build a pool for jobs that must not be lost silently: 2 threads (core and maximum alike), a queue for 3 tasks, and beyond that a rejection, counted by `rejected`.

Complete `createPool`. The program submits 10 tasks that wait on a latch, so exactly 5 should fit into the pool and 5 should be rejected. The printing is already done in `main`.

@hint The constructor: `new ThreadPoolExecutor(core, max, 0, TimeUnit.SECONDS, queue, handler)`.
@hint The rejection handler is a lambda with two parameters: `(task, executor) -> …`.

```java starter jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final AtomicInteger rejected = new AtomicInteger();

    static ThreadPoolExecutor createPool() {
        // TODO: a bounded queue for 3 and a handler counting rejections
        return new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>());
    }

    public static void main(String[] args) {
        ThreadPoolExecutor pool = createPool();
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger done = new AtomicInteger();
        for (int i = 0; i < 10; i++) {
            pool.execute(() -> {
                try {
                    gate.await();
                    done.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        System.out.println("threads " + pool.getPoolSize()
                + ", queued " + pool.getQueue().size());
        gate.countDown();
        pool.close();
        System.out.println("completed " + done + ", rejected " + rejected);
    }
}
```
```java solution jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final AtomicInteger rejected = new AtomicInteger();

    static ThreadPoolExecutor createPool() {
        return new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(3),
                (task, executor) -> rejected.incrementAndGet());
    }

    public static void main(String[] args) {
        ThreadPoolExecutor pool = createPool();
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger done = new AtomicInteger();
        for (int i = 0; i < 10; i++) {
            pool.execute(() -> {
                try {
                    gate.await();
                    done.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        System.out.println("threads " + pool.getPoolSize()
                + ", queued " + pool.getQueue().size());
        gate.countDown();
        pool.close();
        System.out.println("completed " + done + ", rejected " + rejected);
    }
}
```
```output
threads 2, queued 3
completed 5, rejected 5
```
:::

## Summary

- The order is: core threads, then the **queue**, then extra threads, then rejection. With an unbounded queue `max` means nothing.
- `newFixedThreadPool` risks memory, `newCachedThreadPool` risks the number of threads. Under external load, assemble the pool yourself.
- Rejection is part of the design. `CallerRunsPolicy` gives backpressure, provided the submitting thread may be slowed down.
- Computing: as many threads as cores. Waiting: more, by the formula, or better still by measurement. Little's law suggests the lower bound.
- Do not wait in a pool for a task of the same pool.

So far tasks have run "as soon as possible". What if you need "in five seconds" or "every minute"? There is a special kind of pool for that.
