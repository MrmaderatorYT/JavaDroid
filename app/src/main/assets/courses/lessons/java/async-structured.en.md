# Structured concurrency and ScopedValue

Here is a method that assembles a page from two sources. It looks impeccable, and we have been writing like this ourselves all through the chapter:

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static final ExecutorService pool =
            Executors.newVirtualThreadPerTaskExecutor();
    static final CountDownLatch orphanDone = new CountDownLatch(1);

    static String findUser() {
        throw new IllegalStateException("no such user");
    }

    static int countOrders() throws InterruptedException {
        Thread.sleep(300);
        System.out.println("  …counted the orders. Anyone interested?");
        orphanDone.countDown();
        return 3;
    }

    static String page() throws ExecutionException, InterruptedException {
        Future<String> user = pool.submit(() -> findUser());
        Future<Integer> orders = pool.submit(() -> countOrders());
        return user.get() + ": " + orders.get();
    }

    public static void main(String[] args) throws Exception {
        try {
            System.out.println(page());
        } catch (ExecutionException e) {
            System.out.println("page failed: " + e.getCause().getMessage());
        }
        orphanDone.await();
        pool.close();
    }
}
```
```output
page failed: no such user
  …counted the orders. Anyone interested?
```

The method `page()` ended with an exception long ago, but the task it started carries on working. It is an **orphan**: the parent method is gone, nobody is waiting for the result, and yet the database connection is occupied. And that is not the worst of it. If it is the other way round, with `findUser` slow and `countOrders` failing at once, we learn of the failure only after waiting for the slow one. And if `page()` itself is interrupted, neither task will hear about it.

All this can be fixed with chains and `Future`s, but by hand every time. Structured concurrency offers to make such mistakes impossible by construction.

## What goto taught us

Programs were once written with `goto`: you could jump from anywhere to anywhere. The code worked, but reading it was hopeless. **Structured programming** replaced the jumps with blocks: `if`, a loop, a method call. The main virtue of a block is this: it has one entrance and one exit, and once we have left it, everything that began inside *has ended*.

`pool.submit()` is the `goto` of the world of threads. Execution has forked, and one branch has gone off who knows where and for who knows how long. **Structured concurrency** restores the rule of the block: *if a task has started subtasks, it does not end before they do*.

```text
unstructured
page() ─┬─ findUser ✗ ──→ exception
        └─ countOrders ────────────────→ …? an orphan

structured
page() ─┬─ findUser ✗ ────┐
        └─ countOrders ✂ ─┴─→ exception, everyone has left
```

Everything we need follows from this rule: there are no orphans, one task's failure cancels its neighbours, the parent's cancellation reaches the children, and a thread dump shows the tree of who started whom.

## StructuredTaskScope: where Java is heading

The JDK has a class `StructuredTaskScope`, but let us be honest: it is a **preview** API. It appeared with that status in Java 21, changed substantially in Java 25 and is still a preview in version 27. To use it, you compile and run a program with the flag `--enable-preview`, and the code may stop compiling on the next version. That is why the examples below have no run button. We are getting to know the idea, not the final names.

In Java 21 it looked like this:

```java
// Java 21, --enable-preview
try (var scope = new StructuredTaskScope.ShutdownOnFailure()) {
    Subtask<String> user = scope.fork(() -> findUser());
    Subtask<Integer> orders = scope.fork(() -> countOrders());

    scope.join()                // wait for everyone
         .throwIfFailed();      // if one failed, throw

    return user.get() + ": " + orders.get();
}
```

In Java 25 the policy became a separate object, a `Joiner`, the scope is opened with the method `open`, and `join()` throws the exception itself:

```java
// Java 25, --enable-preview
try (var scope = StructuredTaskScope.open()) {
    Subtask<String> user = scope.fork(() -> findUser());
    Subtask<Integer> orders = scope.fork(() -> countOrders());

    scope.join();               // FailedException if one failed

    return user.get() + ": " + orders.get();
}
```

Let us read what happens here.

1. `fork` starts a subtask in a *new virtual thread*. There is no pool, and none is needed.
2. `join` waits until all have finished or until one fails. In the latter case the scope is cancelled: it interrupts the remaining threads.
3. `Subtask.get()` may be called only after `join`, and it never waits.
4. Closing the scope will not let us go any further until every thread has finished.

For the scenario "the first answer will do" a different policy is passed:

```java
// Java 25, --enable-preview: first come, first served
try (var scope = StructuredTaskScope.open(
        Joiner.<String>anySuccessfulResultOrThrow())) {
    scope.fork(() -> askMirror("Kyiv"));
    scope.fork(() -> askMirror("Lviv"));
    return scope.join();        // the rest are already cancelled
}
```

> [!WARNING]
> Cancellation is polite here as well, through `interrupt()`. A subtask that churns through calculations and does not check for interruption will keep the scope open until it is done. The structure guarantees that nobody gets lost, not that everybody stops instantly.

:::quiz
Why must a `StructuredTaskScope` be closed through `try`-with-resources?
- [ ] Otherwise a file descriptor will leak
- [x] It is leaving the block that guarantees no subtask outlives the one that started it
- [ ] To return the virtual threads to the pool
- [ ] `close()` computes the results of the subtasks
! The whole idea is in the boundary: enter the block, split up, come together, leave. `close()` waits for everyone, even if an exception is flying out of the block. There is no pool of virtual threads, and the results come from `Subtask` after `join`.
:::

## The same today, on Java 21 without preview

The rule of the block can be followed with the tools we have. Half the work is already done: in Java 21 an `ExecutorService` can be closed, and `close()` waits for everyone. It is enough to keep the executor *local*, within a single method rather than in a field of the class.

The other half is missing: noticing the first failure and cancelling the rest. For that there is the underrated `ExecutorCompletionService`. It wraps an executor and hands out `Future`s in the order of *completion*, not of launch:

```java run jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    /** All results in the original order, or an exception and no orphans. */
    static <T> List<T> allOrNothing(List<Callable<T>> tasks)
            throws ExecutionException, InterruptedException {
        try (var scope = Executors.newVirtualThreadPerTaskExecutor()) {
            var finished = new ExecutorCompletionService<T>(scope);
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) futures.add(finished.submit(task));
            try {
                for (int i = 0; i < tasks.size(); i++) {
                    finished.take().get();      // who finished next?
                }
            } catch (ExecutionException | InterruptedException e) {
                scope.shutdownNow();            // interrupt the rest
                throw e;
            }
            return futures.stream().map(f -> f.resultNow()).toList();
        }                                       // wait for everyone here
    }

    static String slow(String name) throws InterruptedException {
        try {
            Thread.sleep(300);
            return name;
        } catch (InterruptedException e) {
            System.out.println("  " + name + ": cancelled, cleaning up");
            throw e;
        }
    }

    static String broken() throws InterruptedException {
        Thread.sleep(20);
        throw new IllegalStateException("no such user");
    }

    public static void main(String[] args) throws Exception {
        System.out.println(allOrNothing(List.of(
                () -> slow("product"), () -> slow("reviews"))));
        try {
            allOrNothing(List.of(() -> slow("orders"), () -> broken()));
        } catch (ExecutionException e) {
            System.out.println("failure: " + e.getCause().getMessage());
        }
    }
}
```
```output
[product, reviews]
  orders: cancelled, cleaning up
failure: no such user
```

Look at the order of the last two lines. The slow task was *first* in the list, yet we learned of the second one's failure at once. The neighbour was cancelled, it cleaned up after itself, and only *then* did the exception leave the method. No orphan was left behind.

If the very thread that called `allOrNothing` is interrupted, the same branch kicks in: `take()` throws an `InterruptedException`, and the cancellation travels down. In this way an interruption passes through the entire tree of calls.

> [!TIP]
> Even without this helper method, keep to three habits: create the executor for subtasks in a `try (…)` where they are needed; do not hand out `Future`s of unfinished tasks; respect interruption in your tasks. That is already nine tenths of being structured.

:::quiz
In `allOrNothing` the call `finished.take().get()` was replaced with the loop `for (Future<T> f : futures) f.get();`. What will get worse?
- [ ] The results will arrive in random order
- [ ] The method will stop waiting for the tasks to finish
- [x] The failure of a fast task will be noticed only after a slow one earlier in the list has finished
- [ ] The exceptions of tasks will get lost
! An ordinary loop waits in launch order: until the first task answers, nobody looks at the rest. `ExecutorCompletionService` hands tasks out in the order of completion, so the first failure is visible at once. The order of the results is the same in both versions, because they are taken from the list `futures`.
:::

## ScopedValue: context without ThreadLocal

The second half of the story is data. Who is the current user? Which request number should go into the log? Dragging these parameters through twenty methods is tiresome, so they were put into a `ThreadLocal`. It has three troubles.

- **Anyone can change it.** `set` is available everywhere, and it is hard to trace where a value came from.
- **It lives as long as the thread.** Forget a `remove()` in a pool, and the next request will see somebody else's user.
- **Inheritance is expensive.** `InheritableThreadLocal` copies everything into every child thread, and now we have thousands of them.

A `ScopedValue` ties a value not to a thread but to a **stretch of execution**. The class is final as of Java 25 (JEP 506), while in 21 it was a preview, so once again we only read:

```java
static final ScopedValue<String> USER = ScopedValue.newInstance();

void handle(Request request) {
    ScopedValue.where(USER, request.user())
               .run(() -> process());       // valid only in here
    // here USER is no longer bound
}

void process() {
    audit("views the page");
}

void audit(String action) {
    log(USER.get() + " " + action);         // got it without passing it
}
```

There is no `set` method at all. The value is immutable and valid exactly for the duration of `run`, and it is impossible to forget to remove it. Deeper down you can bind a different value; it will apply to the nested stretch, and then the previous one returns. Threads started through a `StructuredTaskScope` see the parent's value *without copying*: as they are guaranteed not to outlive the stretch, a reference is enough. That is why the two ideas were developed together.

| | `ThreadLocal` | `ScopedValue` |
|---|---|---|
| Tied to | a thread | a stretch of code |
| Changing it | `set` from anywhere | impossible, only a nested binding |
| Clean-up | by hand, `remove()` | automatic, on leaving |
| For child threads | no; a copy in `InheritableThreadLocal` | a shared reference in `StructuredTaskScope` |
| Available | always | Java 25 |

### And on Java 21?

The most honest option is to pass the context as a parameter: a record `Context(user, requestId, deadline)` instead of three separate ones. When there is no avoiding a `ThreadLocal`, wrap it so that the boundaries of the stretch are visible too:

```java run
import java.util.function.Supplier;

public class Main {
    static final class Scoped<T> {
        private final ThreadLocal<T> cell = new ThreadLocal<>();

        <R> R where(T value, Supplier<R> body) {
            T previous = cell.get();
            cell.set(value);
            try {
                return body.get();
            } finally {
                if (previous == null) cell.remove();
                else cell.set(previous);
            }
        }

        T get() {
            T value = cell.get();
            if (value == null) throw new IllegalStateException("out of scope");
            return value;
        }
    }

    static final Scoped<String> USER = new Scoped<>();

    static String who() {
        return "now " + USER.get();
    }

    public static void main(String[] args) {
        System.out.println(USER.where("Olia", () -> who()));
        System.out.println(USER.where("Olia", () ->
                USER.where("Admin", () -> who()) + ", then " + who()));
        try {
            who();
        } catch (IllegalStateException e) {
            System.out.println("outside: " + e.getMessage());
        }
    }
}
```
```output
now Olia
now Admin, then now Olia
outside: out of scope
```

There is no public `set`, and the clean-up lives in `finally`. Such a value will not pass to child threads by itself; it has to be bound again at the beginning of the task.

> [!DEEP]
> Why can a child thread in a `StructuredTaskScope` simply *borrow* its parent's bindings? A binding is an immutable node of a linked list: "key, value, previous". The parent is standing in `join()` and will not leave the stretch while the child is alive, so the node is not going anywhere. A guarantee about lifetime has turned the copying of a table into the passing of a single reference.

:::exercise First past the post
Write the method `firstSuccess(tasks)`: it starts all the tasks in parallel, returns the result of the *first successful* one and cancels the rest. It skips the failures. If all have failed, it throws `IllegalStateException("all failed")`. No task may outlive the method.

Do not use `invokeAny` here: the aim is to build it yourself on `ExecutorCompletionService`.

@hint The starter already launches the tasks. What remains is to call `finished.take()` `tasks.size()` times.
@hint If `get()` succeeded, `scope.shutdownNow()` and `return`. If it threw an `ExecutionException`, simply go on to the next one.
@hint Throw the "all failed" exception after the loop.

```java starter jvm
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;

public class Main {
    static <T> T firstSuccess(List<Callable<T>> tasks)
            throws InterruptedException {
        try (var scope = Executors.newVirtualThreadPerTaskExecutor()) {
            var finished = new ExecutorCompletionService<T>(scope);
            for (Callable<T> task : tasks) finished.submit(task);
            // TODO: return the first successful result, cancel the rest
            throw new IllegalStateException("all failed");
        }
    }

    static Callable<String> mirror(String name, int millis, boolean works) {
        return () -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                System.out.println("  " + name + " cancelled");
                throw e;
            }
            if (!works) throw new IllegalStateException(name);
            return name;
        };
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println(firstSuccess(List.of(
                mirror("Kyiv", 10, false),
                mirror("Lviv", 300, true),
                mirror("Odesa", 60, true))));
        try {
            firstSuccess(List.of(mirror("Sumy", 10, false),
                    mirror("Lutsk", 20, false)));
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution jvm
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;

public class Main {
    static <T> T firstSuccess(List<Callable<T>> tasks)
            throws InterruptedException {
        try (var scope = Executors.newVirtualThreadPerTaskExecutor()) {
            var finished = new ExecutorCompletionService<T>(scope);
            for (Callable<T> task : tasks) finished.submit(task);
            for (int i = 0; i < tasks.size(); i++) {
                try {
                    T winner = finished.take().get();
                    scope.shutdownNow();
                    return winner;
                } catch (ExecutionException e) {
                    // this one could not, wait for the next
                }
            }
            throw new IllegalStateException("all failed");
        }
    }

    static Callable<String> mirror(String name, int millis, boolean works) {
        return () -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                System.out.println("  " + name + " cancelled");
                throw e;
            }
            if (!works) throw new IllegalStateException(name);
            return name;
        };
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println(firstSuccess(List.of(
                mirror("Kyiv", 10, false),
                mirror("Lviv", 300, true),
                mirror("Odesa", 60, true))));
        try {
            firstSuccess(List.of(mirror("Sumy", 10, false),
                    mirror("Lutsk", 20, false)));
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
  Lviv cancelled
Odesa
all failed
```
:::

## Summary

- A task left unattended becomes an orphan: it goes on working when nobody needs the result any more.
- Structured concurrency restores the rule of the block: if you have left the scope, all the subtasks are finished.
- `StructuredTaskScope` is still a preview, and its API changed between 21 and 25. Study the idea, but do not put it into production code yet.
- Today the same is achieved with a local `newVirtualThreadPerTaskExecutor` in a `try (…)`, an `ExecutorCompletionService` and `shutdownNow` at the first failure.
- `ScopedValue` (Java 25) is an immutable context with boundaries, a replacement for `ThreadLocal` for request data.

We have all the tools: pools, queues, atomics, concurrent collections, cancellation. In the last lesson of the chapter we put a real program together from them.
