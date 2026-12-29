# ExecutorService, Callable and Future

All through the chapter on threads we wrote `new Thread(…)`, `start()`, `join()`. That is fine for learning. Now picture a server that handles every request this way. Ten thousand requests arrive, ten thousand platform threads are created, each with a stack of its own, and the process dies of `OutOfMemoryError: unable to create native thread`. And even if it does not die: creating a thread costs tens of microseconds, while the work itself might have taken five.

Besides, a `Runnable` returns nothing. To learn the result, we put it into an array or a field. And an exception inside a thread was simply printed to the console, so whoever had started the thread knew nothing of the trouble.

All these inconveniences share one root: we have mixed up **what to do** and **who does it**. Let us separate them.

## Tasks on one side, workers on the other

An `ExecutorService` is an office where you hand in tasks. Inside are a few worker threads and a queue, precisely the producer-consumer pattern we have just studied. A thread that has finished one task takes the next instead of dying.

```text
 submit(task)
      │        queue              workers
      ▼   ┌───┬───┬───┬───┐     ┌──────────┐
      ──→ │ 7 │ 6 │ 5 │ 4 │ ──→ │ thread 1 │ doing 1
          └───┴───┴───┴───┘     │ thread 2 │ doing 2
                                │ thread 3 │ doing 3
                                └──────────┘
```

The simplest office is opened by the factory class `Executors`:

```java run jvm
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    public static void main(String[] args) {
        AtomicInteger done = new AtomicInteger();
        Set<String> workers = ConcurrentHashMap.newKeySet();

        try (ExecutorService pool = Executors.newFixedThreadPool(3)) {
            for (int i = 0; i < 100; i++) {
                pool.execute(() -> {
                    workers.add(Thread.currentThread().getName());
                    done.incrementAndGet();
                });
            }
        }   // here we wait until everything is done

        System.out.println("tasks done: " + done);
        System.out.println("no more than 3 threads: " + (workers.size() <= 3));
    }
}
```
```output
tasks done: 100
no more than 3 threads: true
```

A hundred tasks, three threads. Note the `try (…)`: since Java 19 `ExecutorService` implements `AutoCloseable`, and `close()` waits for all the tasks to finish. What exactly it does, and what to do on earlier versions, we will see at the end.

## Callable: a task with a result

A `Runnable` is a `void run()`, with no result and no checked exceptions. Beside it stands `Callable<V>` with the method `V call() throws Exception`. Such a task can both return a value and fail honestly.

But the result will appear *some day*, whereas the method `submit` returns at once. What can it give you? A receipt. A dry cleaner does not hand you a clean coat straight away but gives you a ticket with which you collect it later. Such a ticket is called a `Future<V>`.

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static long sumOfSquares(int from, int to) {
        long sum = 0;
        for (long i = from; i <= to; i++) sum += i * i;
        return sum;
    }

    public static void main(String[] args) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Long> left = pool.submit(() -> sumOfSquares(1, 500));
            Future<Long> right = pool.submit(() -> sumOfSquares(501, 1000));

            // here we can do something else while the pool computes
            long total = left.get() + right.get();
            System.out.println("sum of squares: " + total);
            System.out.println("done: " + left.isDone());
        }
    }
}
```
```output
sum of squares: 333833500
done: true
```

`get()` waits for the result if it is not there yet, or returns at once if it is. Everything the task did happens-before the return from `get()`, so the result needs no further synchronisation.

> [!WARNING]
> The commonest beginner's mistake is `pool.submit(task).get()` on one line inside a loop. You hand in a task and wait for it at once, then hand in the next. Everything runs strictly one after another, only slower than without a pool. First hand in **all** the tasks and store the `Future`s in a list, and only then collect the results.

:::quiz
Three independent tasks take 1, 2 and 3 seconds, and the pool has 3 threads. The code submits all three and then calls `get()` on each in turn. How long does it take?
- [ ] 6 seconds, because the `get()` calls are sequential
- [x] About 3 seconds
- [ ] About 1 second
- [ ] 2 seconds, on average
! The tasks started at the same time. The first `get()` waits one second, the second one more, the third one more, three in total: as long as the longest task. The sequential `get()` calls do no harm, because the work is already under way.
:::

## Where did the exception go

The task runs in somebody else's thread, so a `throw` from there cannot fly straight to us. The `Future` remembers the exception and hands it over when we come for the result, wrapped in an `ExecutionException`. The real cause is in `getCause()`:

```java run jvm
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Integer> age = pool.submit(() -> Integer.parseInt("forty"));
            try {
                System.out.println(age.get());
            } catch (ExecutionException e) {
                System.out.println("task failed: " + e.getCause());
            }

            Future<Integer> next = pool.submit(() -> 6 * 7);
            try {
                System.out.println("pool alive, the answer is " + next.get());
            } catch (ExecutionException e) {
                System.out.println("we never get here");
            }
        }
    }
}
```
```output
task failed: java.lang.NumberFormatException: For input string: "forty"
pool alive, the answer is 42
```

The worker thread survived somebody else's error and went on to the next task. The exception hurt nobody, it just waited on its own receipt. And `ExecutionException` is checked, so the compiler will remind you of it wherever you collect a result. The reminder is a fair one: other people's work may fail.

### submit versus execute

Both methods hand in a task, but they treat errors quite differently.

- `execute(runnable)`: the exception flies all the way up the worker thread, the uncaught exception handler fires, and a stack trace appears in the console. The thread dies and the pool creates a new one.
- `submit(…)`: the exception hides in the `Future`. If nobody calls `get()`, **nobody will ever know about the error**.

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        CountDownLatch noticed = new CountDownLatch(1);
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            System.out.println("handler sees: " + e.getMessage());
            noticed.countDown();
        });

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            pool.submit(() -> {
                throw new IllegalStateException("vanished quietly");
            });
            pool.execute(() -> {
                throw new IllegalStateException("crashed loudly");
            });
        }
        noticed.await();
        System.out.println("end");
    }
}
```
```output
handler sees: crashed loudly
end
```

> [!TIP]
> The rule is simple: if you did not keep the result of `submit`, replace it with `execute` or wrap the body of the task in a `try`/`catch` of its own that writes to the log. "It does not work for some reason, and there are no errors" almost always means a forgotten `Future`.

## Cancellation and timeouts

You do not have to wait for ever. `get(time, unit)` throws a `TimeoutException` if the task is not done in time. But a timeout only means that *we* have stopped waiting. The task goes on working and occupying its thread. To stop it you need `cancel(true)`, which interrupts the worker thread:

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class Main {
    public static void main(String[] args) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch cleaned = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<String> slow = pool.submit(() -> {
                started.countDown();
                try {
                    Thread.sleep(10_000);
                    return "got it";
                } finally {
                    cleaned.countDown();        // we were interrupted
                }
            });
            started.await();                    // already running
            try {
                slow.get(50, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                System.out.println("too long, cancelling");
                slow.cancel(true);
            }
            cleaned.await();
            System.out.println("cancelled: " + slow.isCancelled());
        }
        System.out.println("pool closed without waiting");
    }
}
```
```output
too long, cancelling
cancelled: true
pool closed without waiting
```

Cancellation is polite, like any interruption: a task that churns through calculations and never checks `Thread.interrupted()` will not notice it. If the task is still in the queue, `cancel` simply keeps it from starting. And `get()` on a cancelled `Future` throws a `CancellationException`.

## A group of tasks: invokeAll and invokeAny

`invokeAll` takes a collection of tasks, waits for **all** of them and returns a list of `Future`s in *the same order* as the tasks. `invokeAny` returns the result of the **first successful** one and cancels the rest.

```java run jvm
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static Callable<String> mirror(String name, int millis, boolean works) {
        return () -> {
            Thread.sleep(millis);
            if (!works) throw new IllegalStateException(name + " is down");
            return name;
        };
    }

    public static void main(String[] args) throws Exception {
        List<Callable<String>> mirrors = List.of(
                mirror("Kyiv", 10, false),
                mirror("Lviv", 250, true),
                mirror("Odesa", 60, true));

        try (ExecutorService pool = Executors.newFixedThreadPool(3)) {
            System.out.println("fastest mirror: " + pool.invokeAny(mirrors));

            for (Future<String> f : pool.invokeAll(mirrors)) {
                System.out.println(f.state() + " " + (f.state()
                        == Future.State.SUCCESS ? f.resultNow()
                        : f.exceptionNow().getMessage()));
            }
        }
    }
}
```
```output
fastest mirror: Odesa
FAILED Kyiv is down
SUCCESS Lviv
SUCCESS Odesa
```

"Kyiv" answered fastest, but with an error, so `invokeAny` did not count it. It throws an exception only if none of them manages. After `invokeAll` all the `Future`s are guaranteed to be finished, so the methods from Java 19 come in handy: `state()` says how it ended, while `resultNow()` and `exceptionNow()` give the result or the cause without checked exceptions. On an unfinished task they throw an `IllegalStateException`.

:::quiz
You need to download 20 pictures and show them in their original order. One may fail to load; the rest are to be shown regardless. What do you use?
- [x] `invokeAll`, and then check each `Future` separately
- [ ] `invokeAny`, because it tolerates errors
- [ ] `execute` for each picture
- [ ] `submit(…).get()` in a loop
! `invokeAll` preserves the order and does not throw because of a single task: the error sits in its own `Future`. `invokeAny` returns only one picture. `execute` gives no results, and `get()` right after `submit` would load them one at a time.
:::

## Closing the office

The threads of a pool are ordinary ones, not daemons. If you do not close the pool, `main` will end but the program will hang: the workers are waiting for new tasks. There are several ways to close it:

| Method | New tasks | The queue | Those running |
|---|---|---|---|
| `shutdown()` | rejects | will be finished | will be finished |
| `shutdownNow()` | rejects | returned as a list | interrupted |
| `close()` (Java 19) | rejects | will be finished | waits for all |

`shutdown()` does not wait, it only locks the door. The waiting is done by `awaitTermination(time, unit)`, which returns `false` if the time ran out. Before `close()` appeared, everybody wrote the following pattern, and it is still needed where you cannot afford to wait for ever:

```java
pool.shutdown();                                   // no new tasks
try {
    if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
        pool.shutdownNow();                        // enough politeness
    }
} catch (InterruptedException e) {
    pool.shutdownNow();
    Thread.currentThread().interrupt();
}
```

`close()` is `shutdown()` plus waiting without a time limit. If some task hangs, `close()` hangs too (unless the thread waiting in it is interrupted, in which case it calls `shutdownNow()`). So `try (…)` is excellent for short work with a known end, while a pool that lives as long as the application is closed with the pattern above. On Android the method `close()` appeared only in version 16 (API 36), so there too `shutdown()` is used.

> [!NOTE]
> A pool is a long-lived thing. Creating one in every method and closing it straight away means paying for the birth of threads all over again. Usually there is one pool per kind of work; it lives in a field of the application and is closed along with it. The exception is a pool of virtual threads, which we will discuss soon: it is cheap and is created for each job.

:::exercise Counting primes in parallel
Count the prime numbers from 1 to `limit` inclusive by dividing the range into `parts` equal parts and giving them to a pool.

Complete `count`: submit `parts` tasks, each of which computes `primes(from, to)` for its own segment, and **then** add up the sum. For `limit = 20000` and `parts = 4` the segments are 1–5000, 5001–10000 and so on.

@hint The length of a segment is `limit / parts`; part `p` starts at `p * size + 1` and ends at `(p + 1) * size`.
@hint Two loops: `futures.add(pool.submit(…))` in the first, `total += f.get()` in the second.
@hint A lambda cannot see the loop variable until you copy it into a new `int from = …`.

```java starter jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static int primes(int from, int to) {
        int count = 0;
        for (int n = Math.max(2, from); n <= to; n++) {
            boolean prime = true;
            for (int d = 2; d * d <= n && prime; d++) prime = n % d != 0;
            if (prime) count++;
        }
        return count;
    }

    static int count(ExecutorService pool, int limit, int parts)
            throws Exception {
        List<Future<Integer>> futures = new ArrayList<>();
        // TODO: submit the parts, then add up the results
        return 0;
    }

    public static void main(String[] args) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            System.out.println(count(pool, 100, 4));
            System.out.println(count(pool, 20_000, 4));
        }
    }
}
```
```java solution jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static int primes(int from, int to) {
        int count = 0;
        for (int n = Math.max(2, from); n <= to; n++) {
            boolean prime = true;
            for (int d = 2; d * d <= n && prime; d++) prime = n % d != 0;
            if (prime) count++;
        }
        return count;
    }

    static int count(ExecutorService pool, int limit, int parts)
            throws Exception {
        List<Future<Integer>> futures = new ArrayList<>();
        int size = limit / parts;
        for (int p = 0; p < parts; p++) {
            int from = p * size + 1;
            int to = (p + 1) * size;
            futures.add(pool.submit(() -> primes(from, to)));
        }
        int total = 0;
        for (Future<Integer> f : futures) total += f.get();
        return total;
    }

    public static void main(String[] args) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            System.out.println(count(pool, 100, 4));
            System.out.println(count(pool, 20_000, 4));
        }
    }
}
```
```output
25
2262
```
:::

## Summary

- An `ExecutorService` separates tasks from threads: you hand in the work, the pool decides who does it.
- A `Callable` returns a value and throws exceptions, a `Future` is a receipt for a result to come. Hand everything in first, then collect.
- A task's exception waits in the `Future` and arrives as an `ExecutionException`. Without `get()` it disappears silently.
- A timeout on `get` does not stop the task; `cancel(true)` does, and only for code that respects interruption.
- A pool has to be closed: `close()` for short work, `shutdown` together with `awaitTermination` for long-lived pools.

We picked `newFixedThreadPool(3)` at random. Why three? What happens when the queue grows? The next lesson takes the lid off the pool.
