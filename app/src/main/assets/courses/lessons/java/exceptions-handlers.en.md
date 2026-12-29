# Handlers: UncaughtExceptionHandler and application boundaries

Beginners who have just learnt `try`/`catch` often put it everywhere: in every method, around every call. The program no longer crashes. It just behaves oddly: a button does not respond, a total is wrong, and the log is empty. There are dozens of handlers, yet nobody *handles* the errors; they are merely hidden.

Experienced developers do the opposite: they catch almost nowhere, but in a few carefully chosen places they catch everything. In this lesson we will find those places.

## Catch where there is something to decide

Before writing a `catch`, ask: *what exactly will I do with the exception here?* There are not many meaningful answers.

- **Recover**: take a fallback value, try again.
- **Translate**: wrap it in an exception of your own level, as in the previous lesson.
- **Contain**: keep a failure in one piece of work from affecting the rest.

If none of them fits, do not catch. Let it fly to someone who knows more. The methods in the middle mostly do not know whether it is worth trying again or what to show the user.

The third case is what we call a **boundary**. Imagine a program that processes orders one after another. One is corrupted. Should the others suffer because of it?

```java run
public class Main {
    static void process(String order) {
        String[] parts = order.split(" x");
        int count = Integer.parseInt(parts[1]);
        System.out.println("shipped: " + parts[0] + ", " + count + " pcs");
    }

    public static void main(String[] args) {
        String[] orders = {"tea x2", "coffee xtwo", "cocoa x1"};
        int failed = 0;
        for (String order : orders) {
            try {
                process(order);
            } catch (RuntimeException e) {      // boundary of one order
                failed++;
                System.out.println("skipped '" + order + "': " + e);
            }
        }
        System.out.println("failures: " + failed);
    }
}
```
```output
shipped: tea, 2 pcs
skipped 'coffee xtwo': java.lang.NumberFormatException: For input string: "two"
shipped: cocoa, 1 pcs
failures: 1
```

Here a broad `catch (RuntimeException e)` is appropriate, although we warned against it earlier. The difference is that a boundary does not pretend to *know* the cause. It says: "this piece of work failed, whatever the reason; I record it and get on with the next one".

There are boundaries in almost every program: handling one HTTP request on a server, one message from a queue, one press of a button, one line of an imported file. Inside a boundary exceptions fly freely, and the code stays clean.

```text
┌─ application ──────────────── last handler ─┐
│  ┌─ request 1 ───┐ ┌─ request 2 ───┐        │
│  │ no catch here │ │ no catch here │  …     │
│  └───── boundary ┘ └───── boundary ┘        │
└─────────────────────────────────────────────┘
```

:::quiz
A server processes requests in a loop. Where should a general `catch (Exception e)` go?
- [ ] Around the whole loop, so that there is only one
- [ ] In every method that may throw an exception
- [x] Inside the loop, around the processing of one request
- [ ] Nowhere: exceptions of type `Exception` must not be caught
! Around the loop, the very first failure would put an end to all the following requests. In every method, errors would be hidden by code that decides nothing about them. At the boundary of one request, a failure costs exactly one request.
:::

## The last line of defence

And if an exception has got past every `catch`? We know: the thread ends and the JVM prints a trace. But who exactly prints it, and can we step in? We can. Before a thread dies, the JVM looks for an **uncaught exception handler** (`Thread.UncaughtExceptionHandler`) and calls it.

Threads are separate lines of execution within one program. A whole chapter ahead is devoted to them, and for now a few words will do: `new Thread(action, "name")` creates a thread, `start()` launches it, `join()` waits for it to finish. We write the action as a lambda again: `() -> crash()` means "no parameters, call `crash()`", and `(thread, e) -> …` means "take the thread and the exception and do this".

```java run jvm
public class Main {
    static void crash() {
        throw new IllegalStateException("something broke");
    }

    public static void main(String[] args) throws InterruptedException {
        Thread.setDefaultUncaughtExceptionHandler((thread, e) ->
                System.out.println("[everyone] " + thread.getName()
                        + ": " + e.getMessage()));

        Thread first = new Thread(() -> crash(), "downloader");
        first.start();
        first.join();

        Thread second = new Thread(() -> crash(), "printer");
        second.setUncaughtExceptionHandler((thread, e) ->
                System.out.println("[personal] paper jam?"));
        second.start();
        second.join();

        System.out.println("main carries on");
    }
}
```
```output
[everyone] downloader: something broke
[personal] paper jam?
main carries on
```

A handler is an object with a single method that receives the thread and the exception. The JVM looks for it in this order:

1. the thread's own handler, set with `setUncaughtExceptionHandler`;
2. the group the thread belongs to (`ThreadGroup`, a legacy of early versions; usually it simply passes things on);
3. the general handler, `Thread.setDefaultUncaughtExceptionHandler`;
4. if there is nothing, the trace is printed to `System.err`.

Note the last line of the output. Two threads died, and `main` calmly carries on. In a multithreaded program an uncaught exception **does not stop the process**. That is dangerous: the thread that was sending out emails is dead, the program is "alive", and it will be noticed in a week.

### What to do in such a handler

It is too late to save the thread: its stack has been unwound, there is nothing to resume. The handler is there to **leave a trail**: record the trace, the version of the program, the name of the thread, send a report. After that it is usually better to end the process than to go on in an unknown state.

The handler's code must be as simple as possible. It runs in the dying thread, and if it throws an exception itself, HotSpot prints only a short line with the class of that new exception, without a message or a trace, and you will learn nothing about the original problem.

## How it works on Android

On Android the last line of defence is stricter. When an app starts, the system itself installs handlers. When any thread dies of an uncaught exception, they write the familiar `FATAL EXCEPTION` with the thread's name to logcat, report the crash to the system and end the process. The system may show the user a dialog saying that the app has stopped. This is exactly the behaviour we have just called sensible: better to crash honestly.

Crash reporting services such as Crashlytics use what we have seen above. They install *their own* handler but remember the previous one:

```java
var previous = Thread.getDefaultUncaughtExceptionHandler();

Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
    saveCrashReport(thread, e);                 // our own trail
    if (previous != null) {
        previous.uncaughtException(thread, e);  // let the system finish
    }
});
```

The last call is essential. Without it the process would stay alive with a dead main thread, and the user would see a frozen screen instead of an honest message.

> [!WARNING]
> Do not try to "save" the application by swallowing everything in the general handler. After an uncaught exception nobody knows at which step everything broke off: whether the data was saved, whether a lock was released. Going on in such a state is riskier than restarting.

:::quiz
Why should a handler installed by a library call the previous handler?
- [ ] Otherwise the program will not compile
- [ ] So that the exception flies back to the method where it arose
- [ ] So that the thread resumes work from the point of failure
- [x] There is only one general handler, so installing a new one switches off the old one together with its duties
! The method `setDefaultUncaughtExceptionHandler` *replaces* the handler; it does not add another. On Android the old one is responsible for ending the process. No handler can revive a thread or send an exception back: the stack has already been unwound.
:::

## Exceptions that get lost

There are places the uncaught exception handler cannot reach, because there the exception is formally *caught*. The most treacherous of them is a thread pool, `ExecutorService`. It is a set of threads that you give tasks to; the details are in the chapter on pools.

```java run jvm
import java.util.concurrent.*;

public class Main {
    static int divide(int a, int b) { return a / b; }

    public static void main(String[] args) throws InterruptedException {
        ExecutorService pool = Executors.newSingleThreadExecutor();

        pool.submit(() -> divide(1, 0));     // and silence
        Future<Integer> result = pool.submit(() -> divide(7, 0));

        pool.shutdown();
        pool.awaitTermination(1, TimeUnit.SECONDS);
        System.out.println("the pool has finished");

        try {
            System.out.println(result.get());
        } catch (ExecutionException e) {
            System.out.println("get() says: " + e.getCause());
        }
    }
}
```
```output
the pool has finished
get() says: java.lang.ArithmeticException: / by zero
```

The first task failed and nobody found out: no trace, no message. The pool caught the exception and put it into a `Future` object, a "receipt" for a result to come. And we threw the receipt away. The only way to learn the truth is to call `get()`: it wraps the real exception in an `ExecutionException`, and you have to look at `getCause()`.

Hence the rule: if you do not need the result of `submit`, use `execute`, which does not hide exceptions, or catch them inside the task itself. The same goes for `CompletableFuture`, where a chain of steps carries the exception to the end:

```java run jvm
import java.util.concurrent.*;

public class Main {
    static int price(String item) {
        if (item.isEmpty()) {
            throw new IllegalArgumentException("the name is empty");
        }
        return item.length() * 10;
    }

    static int ask(String item) {
        return CompletableFuture
                .supplyAsync(() -> price(item))
                .thenApply(p -> p + 5)
                .exceptionally(e -> {
                    System.out.println("  " + e.getClass().getSimpleName()
                            + " ← " + e.getCause().getMessage());
                    return -1;
                })
                .join();
    }

    public static void main(String[] args) {
        System.out.println(ask("tea"));
        System.out.println(ask(""));
    }
}
```
```output
35
  CompletionException ← the name is empty
-1
```

After the failure the `thenApply` step was simply skipped, like the lines of a `try` after an exception. `exceptionally` plays the role of `catch`. Without it, or a `join`, or a `get`, the error disappears just as quietly. Asynchronous errors have a lesson of their own in the chapter on pools; for now remember the main thing: *as soon as work moves to another thread, make sure somebody reads its exception*.

## Trying again

Of the ways to recover, the most useful is a retry. The network blinked, the server is overloaded: in a second all may be well. But retrying takes some skill.

- **Not everything.** Retrying after a dropped connection makes sense. After a wrong password it does not: it will be wrong the tenth time as well.
- **Not for ever.** A few attempts, then an honest exception.
- **With a growing pause.** If a thousand phones have lost the server at the same time and each of them knocks every second, the server will never get up. The pause is doubled each time, which is called **exponential backoff**. Usually a random share is added to it too, so that they do not all arrive at the same instant.

```java run
import java.io.IOException;
import java.util.concurrent.Callable;

public class Main {
    static <T> T retry(int attempts, Callable<T> action) throws Exception {
        long pause = 20;
        for (int i = 1; ; i++) {
            try {
                return action.call();
            } catch (IOException e) {           // temporary failures only
                if (i == attempts) throw e;
                System.out.println("attempt " + i + ": " + e.getMessage()
                        + ", waiting " + pause + " ms");
                Thread.sleep(pause);
                pause *= 2;
            }
        }
    }

    static class FlakyServer {
        private int calls;

        String fetch() throws IOException {
            if (++calls < 3) throw new IOException("no connection");
            return "answered on attempt " + calls;
        }
    }

    public static void main(String[] args) throws Exception {
        FlakyServer server = new FlakyServer();
        System.out.println(retry(4, () -> server.fetch()));
        try {
            retry(2, () -> { throw new IOException("server is off"); });
        } catch (IOException e) {
            System.out.println("giving up: " + e.getMessage());
        }
    }
}
```
```output
attempt 1: no connection, waiting 20 ms
attempt 2: no connection, waiting 40 ms
answered on attempt 3
attempt 1: server is off, waiting 20 ms
giving up: server is off
```

`Callable<T>` is an interface with a single method `T call() throws Exception`, that is, "an action that returns a result and is allowed to fail". We do not swallow the last exception but throw it on: the caller has to know that nothing came of it.

There is a fourth condition too, one that is easy to forget. If the request "charge 100 UAH" arrived and it was the *reply* that got lost, a retry will charge the money twice. We will talk about this in the next lesson.

## Failing fast

Retries and fallback values are not always what you need. If a mandatory setting is missing at start-up, the best a program can do is **stop immediately** with a clear text. A server that started without a database password and began answering every request with an error is worse than a server that did not start: the latter will be noticed within a minute. Check everything you cannot work without at the very beginning, before the first request.

## A parting word: the shutdown hook

Finally, sometimes something has to be done at the end of a process's life, whatever brings it to an end. For this the JVM lets you register a thread that will be started during shutdown:

```java run jvm
public class Main {
    public static void main(String[] args) {
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
                System.out.println("hook: finishing the log")));

        System.out.println("working");
        try {
            System.exit(0);
        } finally {
            System.out.println("finally never gets here");
        }
    }
}
```
```output
working
hook: finishing the log
```

A **shutdown hook** fires after `System.exit`, after a normal end of the program, after an uncaught exception in `main` and even after Ctrl+C. But `kill -9`, a power cut or `Runtime.halt()` will not wait for it. The work in a hook should be short. On Android do not count on it: the system kills processes without warning.

> [!TIP]
> The recipe for a new program: a boundary around every unit of work, a general uncaught exception handler that writes to the log, and not a single `catch` in between without a good reason.

:::exercise Run everything, complain once
Write a method `runAll(Runnable[] tasks)`. A `Runnable` is an action without a result, started with its method `run()`.

- Run **all** the tasks in turn, even if some of them throw a `RuntimeException`.
- If there were no failures, finish normally.
- If there were, then after the last task throw an `IllegalStateException` with the message `failed 2 of 4` (the real numbers), and add every caught exception to it as a suppressed one, in the order of appearance.

`main` will print the result. Expected output: `menu`, `music`, `failed 2 of 4`, `- map`, `- mail`.

@hint Create an array or a list for the caught exceptions; the final one can be thrown only after the loop.
@hint Suppressed exceptions are added with the method `failure.addSuppressed(e)`.
@hint The boundary is a `try`/`catch` *inside* the loop.

```java starter
import java.util.*;

public class Main {
    static void runAll(Runnable[] tasks) {
        for (Runnable task : tasks) task.run();   // TODO
    }

    static void fail(String message) {
        throw new IllegalArgumentException(message);
    }

    public static void main(String[] args) {
        Runnable[] tasks = {
                () -> System.out.println("menu"),
                () -> fail("map"),
                () -> System.out.println("music"),
                () -> fail("mail")
        };
        try {
            runAll(tasks);
            System.out.println("all is well");
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
            for (Throwable t : e.getSuppressed()) {
                System.out.println("- " + t.getMessage());
            }
        } catch (RuntimeException e) {
            System.out.println("stopped at: " + e.getMessage());
        }
    }
}
```
```java solution
import java.util.*;

public class Main {
    static void runAll(Runnable[] tasks) {
        List<RuntimeException> failures = new ArrayList<>();
        for (Runnable task : tasks) {
            try {
                task.run();
            } catch (RuntimeException e) {
                failures.add(e);
            }
        }
        if (failures.isEmpty()) return;
        var failure = new IllegalStateException(
                "failed " + failures.size() + " of " + tasks.length);
        for (RuntimeException e : failures) failure.addSuppressed(e);
        throw failure;
    }

    static void fail(String message) {
        throw new IllegalArgumentException(message);
    }

    public static void main(String[] args) {
        Runnable[] tasks = {
                () -> System.out.println("menu"),
                () -> fail("map"),
                () -> System.out.println("music"),
                () -> fail("mail")
        };
        try {
            runAll(tasks);
            System.out.println("all is well");
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
            for (Throwable t : e.getSuppressed()) {
                System.out.println("- " + t.getMessage());
            }
        } catch (RuntimeException e) {
            System.out.println("stopped at: " + e.getMessage());
        }
    }
}
```
```output
menu
music
failed 2 of 4
- map
- mail
```
:::

## Summary

- Catch where you can recover, translate or contain a failure. Methods in the middle mostly need no `catch`.
- A boundary around one unit of work (a request, a line, a button press) is a legitimate place for a broad `catch`.
- An uncaught exception goes to the thread's handler, then to the general one. There you leave a trail, you do not save the program.
- `submit` and `CompletableFuture` hide the exception in the result. If the result is not read, the error disappears.
- A retry: only temporary failures, a limited number, growing pauses.

We have now covered the mechanics of exceptions completely. In the last lesson of the chapter we will talk about taste: how much exceptions cost, when it is better to do without them, and which mistakes people make most often when handling mistakes.
