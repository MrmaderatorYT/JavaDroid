# CompletableFuture: errors, timeouts, cancellation

Look at a program that contains an error but gives no message about it:

```java run jvm
import java.util.concurrent.CompletableFuture;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        CompletableFuture
                .supplyAsync(() -> Integer.parseInt("forty"))
                .thenAccept(age -> System.out.println("age " + age));
        Thread.sleep(200);
        System.out.println("all quiet");
    }
}
```
```output
all quiet
```

The number was not parsed, the age was not printed, and there is no stack trace. The exception lies inside a receipt that everyone has forgotten. In ordinary code an uncaught exception at least crashes loudly, but in asynchronous code silence is the default behaviour. So error handling here is no ornament but an essential part of the chain.

## Two tracks

Picture the chain as a railway with two parallel tracks: success and failure. The train sets off on the upper one. If some step throws an exception, the train switches to the lower one and *passes by* every `thenApply`, `thenCompose` and `thenAccept`. Only special switches can bring it back up.

```text
success ─ supplyAsync ─ thenApply ──────────→ value
               ╲            ╲            ↗
failure ────────┴────────────┴─ exceptionally ─→ exception
```

There are three switches:

| Method | Receives | Returns |
|---|---|---|
| `exceptionally(f)` | the exception | a fallback value |
| `handle(f)` | the value *or* the exception | a new value |
| `whenComplete(f)` | the value *or* the exception | nothing: it only peeks |

```java run jvm
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<Integer> parse(String text) {
        return CompletableFuture.supplyAsync(() -> Integer.parseInt(text));
    }

    public static void main(String[] args) {
        System.out.println(parse("forty")
                .thenApply(n -> n * 2)              // skipped
                .exceptionally(e -> -1)             // back to success
                .thenApply(n -> "result " + n)      // executed
                .join());

        for (String text : new String[] {"21", "oops"}) {
            System.out.println(parse(text)
                    .handle((n, e) -> e == null ? "number " + n : "not a number")
                    .join());
        }

        CompletableFuture<Integer> watched = parse("oops")
                .whenComplete((n, e) -> System.out.println(
                        "to the log: " + (e == null ? n : "failure")));
        System.out.println(watched.handle((n, e) -> e != null).join());
    }
}
```
```output
result -1
number 21
not a number
to the log: failure
true
```

The last line confirms it: after `whenComplete` an error is still an error. It is the counterpart of `finally`, a place for logging, stopping a progress indicator, cleaning up. `exceptionally` is the counterpart of `catch`, and `handle` is both at once.

:::quiz
The chain is `load().exceptionally(e -> cache).thenApply(render)`. An exception occurred during `render`. What does `join()` get?
- [ ] The value from the cache
- [x] The exception from `render`: the switch comes earlier and knows nothing of this failure
- [ ] `null`
- [ ] `exceptionally` will be called a second time
! `exceptionally` catches only what happened *before* it, just as a `catch` does not catch exceptions thrown after the `try` block. To protect `render` as well, put another switch at the very end.
:::

## Why there is a CompletionException

Let us print the exception that arrives in `exceptionally`:

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

public class Main {
    static Throwable unwrap(Throwable e) {
        while ((e instanceof CompletionException
                || e instanceof ExecutionException) && e.getCause() != null) {
            e = e.getCause();
        }
        return e;
    }

    static String name(Throwable e) {
        return e.getClass().getSimpleName();
    }

    public static void main(String[] args) {
        CompletableFuture<String> manual = new CompletableFuture<>();
        manual.completeExceptionally(new IllegalStateException("stop"));

        manual.exceptionally(e -> {
            System.out.println("on the spot:   " + name(e));
            return "";
        });
        manual.thenApply(s -> s + "!").exceptionally(e -> {
            System.out.println("one step on:   " + name(e));
            System.out.println("unwrapped:     " + name(unwrap(e)));
            return "";
        });
        try {
            manual.join();
        } catch (CompletionException e) {
            System.out.println("join threw:    " + name(e)
                    + " ← " + name(e.getCause()));
        }
    }
}
```
```output
on the spot:   IllegalStateException
one step on:   CompletionException
unwrapped:     IllegalStateException
join threw:    CompletionException ← IllegalStateException
```

One and the same failure looks different depending on where it was caught. Having passed at least one step, an exception is wrapped in a `CompletionException`. `supplyAsync` wraps it straight away. That is why a check such as `if (e instanceof TimeoutException)` directly in `exceptionally` works on some days and not on others. Set up a method like `unwrap` and check what has been unwrapped.

## Timeouts

The worst answer from a server is not an error but silence. An error at least comes to an end. Java 9 added two methods:

- `orTimeout(time, unit)` completes the receipt with a `TimeoutException`;
- `completeOnTimeout(value, time, unit)` supplies a fallback value.

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class Main {
    static final CountDownLatch answer = new CountDownLatch(1);
    static final CountDownLatch finished = new CountDownLatch(2);

    static CompletableFuture<String> slowServer() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                answer.await();         // the server is silent
            } catch (InterruptedException e) {
                System.out.println("interrupted");
            }
            finished.countDown();
            return "fresh data";
        }, task -> new Thread(task).start());   // one thread per job
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println(slowServer()
                .completeOnTimeout("cached data", 50, TimeUnit.MILLISECONDS)
                .join());

        System.out.println(slowServer()
                .orTimeout(50, TimeUnit.MILLISECONDS)
                .handle((s, e) -> e == null ? s : e.getClass().getSimpleName())
                .join());

        System.out.println("tasks still running: " + finished.getCount());
        answer.countDown();             // the server answers at last
        finished.await();
        System.out.println("and now: " + finished.getCount());
    }
}
```
```output
cached data
TimeoutException
tasks still running: 2
and now: 0
```

Note the third line. We gave our answer in time, but both tasks **are still running**. A timeout completes the *receipt*, not the work. The server thread, the connection and the memory are occupied until the task finishes by itself.

> [!WARNING]
> This is a real leak. A server has started answering in a minute instead of a second. Users get a quick "timeout" and press "try again". Every attempt leaves behind a thread that waits. Within a few minutes the pool is exhausted. So a timeout is needed *both* in the chain *and* in the operation itself: a socket read timeout, `HttpRequest.timeout`, a query limit in the database. The first looks after the user, the second after the resources.

## A cancellation that does not cancel

From `Future.cancel(true)` we are used to the thread being interrupted. In `CompletableFuture` the same method behaves differently:

```java run jvm
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static void work(String who, CountDownLatch started) {
        started.countDown();
        try {
            Thread.sleep(300);
            System.out.println(who + ": worked to the end");
        } catch (InterruptedException e) {
            System.out.println(who + ": interrupted");
        }
    }

    public static void main(String[] args) throws InterruptedException {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            CountDownLatch first = new CountDownLatch(1);
            Future<?> plain = pool.submit(() -> work("Future", first));
            first.await();
            plain.cancel(true);
        }
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            CountDownLatch second = new CountDownLatch(1);
            CompletableFuture<Void> promise = CompletableFuture
                    .runAsync(() -> work("CompletableFuture", second), pool);
            second.await();
            promise.cancel(true);
            try {
                promise.join();
            } catch (CancellationException e) {
                System.out.println("receipt cancelled");
            }
        }
    }
}
```
```output
Future: interrupted
receipt cancelled
CompletableFuture: worked to the end
```

There is logic in this. A `CompletableFuture` may be completed by anyone: a thread, a network library, a button on the screen. The receipt does not know whether there is a thread behind it, or which one, so it has nobody to interrupt. It frankly ignores the argument `mayInterruptIfRunning`, as the documentation says. For it, `cancel` is the same as `completeExceptionally(new CancellationException())`.

Cancellation travels only forwards along the chain: the steps *after* the cancelled one will not run, and the steps *before* it will notice nothing. If the work really has to be stopped, you must see to it yourself: keep the `Future` from `submit` and cancel it in `whenComplete`, or check a flag periodically inside the task.

:::quiz
`.orTimeout(5, SECONDS)` was added to a `CompletableFuture` chain that downloads a large file. What happens to the downloading thread at the sixth second?
- [ ] It is interrupted and releases the connection
- [ ] It gets a `TimeoutException` at the next read
- [x] Nothing: it goes on downloading, though nobody needs the result any more
- [ ] `ForkJoinPool` stops it
! `orTimeout` completes only the receipt. Neither the pool nor the thread hears about it. To stop the download you need a timeout on the connection itself, or a cancellation mechanism of your own.
:::

## Trying again without sleeping

Network failures are often temporary, so a second attempt quite often succeeds. To write a loop with `sleep` is to occupy a thread. An asynchronous retry is recursion: if it failed, return a *new* receipt. The method `exceptionallyCompose` (Java 12) is exactly about that, and `delayedExecutor` gives a pause without a sleeping thread:

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

public class Main {
    static <T> CompletableFuture<T> retry(Supplier<T> work, int attempts,
                                          long pauseMs) {
        return CompletableFuture.supplyAsync(work).exceptionallyCompose(e -> {
            if (attempts <= 1) return CompletableFuture.failedFuture(e);
            Executor later = CompletableFuture.delayedExecutor(
                    pauseMs, TimeUnit.MILLISECONDS);
            return CompletableFuture
                    .supplyAsync(() -> null, later)         // pause
                    .thenCompose(nothing ->
                            retry(work, attempts - 1, pauseMs * 2));
        });
    }

    public static void main(String[] args) {
        AtomicInteger calls = new AtomicInteger();
        Supplier<String> flaky = () -> {
            int n = calls.incrementAndGet();
            if (n < 3) throw new IllegalStateException("failure " + n);
            return "succeeded on attempt " + n;
        };
        System.out.println(retry(flaky, 5, 10).join());

        calls.set(-100);                    // now it will never succeed
        System.out.println(retry(flaky, 3, 10)
                .handle((v, e) -> e == null ? v : "giving up")
                .join() + ", calls: " + (calls.get() + 100));
    }
}
```
```output
succeeded on attempt 3
giving up, calls: 3
```

> [!TIP]
> Not everything may be repeated. The request "show me" is safe, but "charge 100 hryvnias" may already have been carried out after a timeout, and a retry will charge a second time. Repeat only **idempotent** operations, or add a unique key by which the server recognises a retry. And do not retry errors that will not go away by themselves: a wrong password does not become right on the second attempt.

## Fan-out, fan-in: send out and gather

A typical page is assembled from several sources: the product, the reviews, the advertising. The requests are sent out simultaneously (fan-out), the answers are gathered together (fan-in). What do you do if the advertising is down? Certainly not hide the whole product.

`allOf` by itself is no help here. It ends in failure if even one has failed, and only when *all* have finished. The solution is to **defuse each branch separately**, before they are merged:

```java run jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class Main {
    static String fetch(String part) {
        try {
            if (part.equals("reviews")) Thread.sleep(600);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (part.equals("ads")) throw new IllegalStateException("500");
        return part + " ✓";
    }

    static CompletableFuture<String> safe(String part, ExecutorService pool) {
        return CompletableFuture.supplyAsync(() -> fetch(part), pool)
                .orTimeout(300, TimeUnit.MILLISECONDS)
                .exceptionally(e -> part + " —");
    }

    public static void main(String[] args) {
        try (ExecutorService pool = Executors.newCachedThreadPool()) {
            List<CompletableFuture<String>> parts =
                    List.of("product", "reviews", "ads").stream()
                            .map(part -> safe(part, pool))
                            .toList();
            CompletableFuture.allOf(parts.toArray(new CompletableFuture[0]))
                    .join();
            for (CompletableFuture<String> part : parts) {
                System.out.println(part.join());
            }
        }
    }
}
```
```output
product ✓
reviews —
ads —
```

The product is there, the slow reviews were cut off by the timeout, the broken advertising was replaced with a dash. Each branch always ends in success, so `allOf` has no reason to fail. This is *graceful degradation*: the page gets worse but does not disappear.

If you need the opposite, "one failed, cancel them all", `CompletableFuture` demands a good deal of manual work. Structured concurrency does better there, and it is only two lessons away.

> [!NOTE]
> One more kind of leak is a receipt that *nobody will ever complete*. If you create a `new CompletableFuture<>()` and complete it from a callback, walk through every path: success, error, an empty answer, an exception in the call itself. One forgotten path, and somebody will wait for ever. An `orTimeout` on such a receipt is cheap insurance.

:::exercise Two mirrors
Write the method `fetch(primary, backup)`: first ask the primary mirror with a timeout of 300 ms. If it is too slow or fails, ask the backup, also with a timeout of 300 ms. If that does not work either, return the string `unavailable`.

The method `ask(name)` is already there: `fast` answers at once, `slow` takes 600 ms, `broken` throws an exception.

@hint The timeout for one attempt: `ask(name).orTimeout(300, TimeUnit.MILLISECONDS)`.
@hint `exceptionallyCompose` can replace a failure with a *new request*, `exceptionally` with an ordinary value.

```java starter jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static CompletableFuture<String> ask(String name) {
        return CompletableFuture.supplyAsync(() -> {
            if (name.equals("broken")) throw new IllegalStateException(name);
            try {
                if (name.equals("slow")) Thread.sleep(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "answer: " + name;
        }, task -> new Thread(task).start());
    }

    static CompletableFuture<String> fetch(String primary, String backup) {
        return ask(primary);    // TODO: timeout, backup, "unavailable"
    }

    public static void main(String[] args) {
        String[][] pairs = {
            {"fast", "broken"}, {"broken", "fast"},
            {"slow", "fast"}, {"slow", "broken"}
        };
        for (String[] pair : pairs) {
            String answer = fetch(pair[0], pair[1])
                    .handle((s, e) -> e == null ? s : "exception!").join();
            System.out.println(pair[0] + " + " + pair[1] + " → " + answer);
        }
    }
}
```
```java solution jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static CompletableFuture<String> ask(String name) {
        return CompletableFuture.supplyAsync(() -> {
            if (name.equals("broken")) throw new IllegalStateException(name);
            try {
                if (name.equals("slow")) Thread.sleep(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "answer: " + name;
        }, task -> new Thread(task).start());
    }

    static CompletableFuture<String> fetch(String primary, String backup) {
        return ask(primary)
                .orTimeout(300, TimeUnit.MILLISECONDS)
                .exceptionallyCompose(e -> ask(backup)
                        .orTimeout(300, TimeUnit.MILLISECONDS))
                .exceptionally(e -> "unavailable");
    }

    public static void main(String[] args) {
        String[][] pairs = {
            {"fast", "broken"}, {"broken", "fast"},
            {"slow", "fast"}, {"slow", "broken"}
        };
        for (String[] pair : pairs) {
            String answer = fetch(pair[0], pair[1])
                    .handle((s, e) -> e == null ? s : "exception!").join();
            System.out.println(pair[0] + " + " + pair[1] + " → " + answer);
        }
    }
}
```
```output
fast + broken → answer: fast
broken + fast → answer: fast
slow + fast → answer: fast
slow + broken → unavailable
```
:::

## Summary

- An exception in an asynchronous chain stays silent until it is asked. End every chain with error handling or a `join()`.
- `exceptionally` is `catch`, `whenComplete` is `finally`, `handle` is both. They catch only what came before them.
- Unwrap the `CompletionException` before checking the type.
- A timeout and `cancel` complete the receipt, not the work. Limit the operation itself separately.
- A retry is a new receipt through `exceptionallyCompose`, with a pause and only for idempotent actions.
- To keep one branch from bringing down all the others, defuse each before merging.

Have you noticed how much effort went into making a thread *not wait*? What if waiting became free? Let us return to virtual threads, this time with all the experience of this chapter.
