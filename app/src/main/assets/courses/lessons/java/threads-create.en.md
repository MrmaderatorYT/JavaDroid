# Thread, Runnable and start()

Here is a program that everyone who is getting to know threads writes at least once. The author wanted a cook to make coffee in a thread of its own while `main` got on with something else:

```java run jvm
public class Main {
    static void brew() {
        System.out.println("coffee made by " + Thread.currentThread().getName());
    }

    public static void main(String[] args) {
        Thread cook = new Thread(Main::brew, "cook");
        cook.run();
        System.out.println("carrying on: " + Thread.currentThread().getName());
    }
}
```
```output
coffee made by main
carrying on: main
```

The program compiles, nothing crashes, the result is right. Only the "cook" thread never existed: `main` did everything. One wrong call, `run()` instead of `start()`, and a parallel program quietly became a sequential one. To stay out of this trap you need to understand how a `Thread` *object* differs from a *thread*.

## A Thread object is not yet a thread

A thread of execution is created by the operating system: it allocates a stack and makes an entry in the scheduler. `Thread` is an ordinary Java object on the heap, a remote control for a future thread. The line `new Thread(...)` makes only the remote control. The button is pressed by the method `start()`:

1. it asks the system to create a real thread;
2. the new thread gets an empty stack of its own;
3. at the bottom of that stack, our object's `run()` is called;
4. and `start()` itself returns to its caller without waiting for `run()` to finish, or even to begin.

The method `run()` is an ordinary method holding the instructions for "what to do". You can call it directly, and it will obediently execute like any other method: on the stack of whoever called it.

```text
cook.run()                    cook.start()

main's stack                  main's stack   cook's stack
┌──────────┐                  ┌──────────┐   ┌──────────┐
│ brew     │                  │ main     │   │ brew     │
│ run      │                  │ (carries │   │ run      │
│ main     │                  │  on)     │   │          │
└──────────┘                  └──────────┘   └──────────┘
```

Let us fix the program and make sure:

```java run jvm
public class Main {
    static void brew() {
        System.out.println("coffee made by " + Thread.currentThread().getName());
    }

    public static void main(String[] args) throws InterruptedException {
        Thread cook = new Thread(Main::brew, "cook");
        cook.start();
        cook.join();                      // wait until the cook finishes
        System.out.println("carrying on: " + Thread.currentThread().getName());
    }
}
```
```output
coffee made by cook
carrying on: main
```

The method `Thread.currentThread()` returns the object of the thread that is *executing this very line*. It is your best friend in an investigation: do not guess who called a method, ask.

:::quiz
What will this code do?
`Thread t = new Thread(() -> System.out.print("A")); t.run(); System.out.print("B");`
- [ ] It may print either `AB` or `BA`
- [x] It always prints `AB`
- [ ] It prints only `B`, because the thread was not started
- [ ] It throws an exception, because `run()` must not be called by hand
! Here `run()` is an ordinary method call. It executes the lambda in the current thread and returns, and only then is `B` printed. A non-deterministic order would appear with `start()`.
:::

## Three ways to describe the work

There are several ways to hand a task to a thread. The first and oldest: extend `Thread` and override `run()`. The second: implement the interface `Runnable`, with its single method `void run()`, and give the object to the constructor. The third: the same, but with a lambda, since `Runnable` is a functional interface.

```java run jvm
public class Main {
    static class Greeter extends Thread {
        @Override public void run() {
            System.out.println("1: inheritance");
        }
    }

    static class Task implements Runnable {
        @Override public void run() {
            System.out.println("2: a separate Runnable class");
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread first = new Greeter();
        Thread second = new Thread(new Task());
        Thread third = new Thread(() -> System.out.println("3: a lambda"));

        for (Thread thread : new Thread[]{first, second, third}) {
            thread.start();
            thread.join();
        }
    }
}
```
```output
1: inheritance
2: a separate Runnable class
3: a lambda
```

All three work, but the first way is almost always worse. Remember the talk about composition and inheritance. `Greeter extends Thread` claims that "a greeter *is* a thread", when in fact a greeter is a *task* that someone will carry out. The consequences are quite practical:

- the class can no longer extend anything else;
- the task is tied to a dedicated thread for ever, and handing it to a thread pool or running it on the spot is awkward;
- along with `run()` you inherit several dozen methods you did not ask for.

`Runnable` separates two concerns: **what** to do and **who** does it. One and the same task can be started in a new thread, in a pool (more on that in the chapter on asynchrony), or you can simply call `run()` in a test. So the habit is this: describe work as a `Runnable`, and do not extend `Thread`.

## The order is not guaranteed

Let us start two counters, and this time not wait between the starts:

```java run jvm
public class Main {
    static void count(String name) {
        for (int i = 1; i <= 3; i++) {
            System.out.println(name + " " + i);
        }
    }

    public static void main(String[] args) {
        new Thread(() -> count("Left")).start();
        new Thread(() -> count("   Right")).start();
        System.out.println("main is done");
    }
}
```
```output any
main is done
   Right 1
Left 1
   Right 2
Left 2
Left 3
   Right 3
```

Press Run several times. Most likely you will see different variants. It may also happen that all ten runs give the same order, and that is the most treacherous case: the order looks as if it followed a rule. Only one thing is guaranteed: *within a single thread* the lines come in sequence, 1, 2, 3. Between threads the order is up to the scheduler, and the scheduler owes nobody anything.

Notice `main is done` as well. The `main` method has ended, yet the program is alive. The JVM runs as long as there is at least one ordinary thread (daemon threads are the exception; we will get to them in a few lessons).

> [!WARNING]
> Do not fix the order with `Thread.sleep`. "I'll wait 100 ms, it is bound to be ready by then" is not synchronisation, it is hope. On a busy phone it will not be ready. You should wait for an *event*, not for a time, and the simplest tool for that is `join`.

## join: waiting for the result

The call `t.join()` pauses the current thread until `t` finishes. The classic pattern of working with threads is called fork-join: start everyone, then wait for everyone, then put the results together.

The method `run` returns nothing, so the result has to be left somewhere. Let us give each thread its own array cell, so that nobody gets in anybody's way:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        int parts = 4;
        int limit = 1_000_000;
        long[] sums = new long[parts];
        Thread[] workers = new Thread[parts];

        for (int i = 0; i < parts; i++) {
            int part = i;                         // a copy for the lambda
            workers[i] = new Thread(() -> {
                int from = limit / parts * part + 1;
                int to = limit / parts * (part + 1);
                long sum = 0;
                for (int n = from; n <= to; n++) sum += n;
                sums[part] = sum;
            });
            workers[i].start();
        }
        for (Thread worker : workers) worker.join();

        long total = 0;
        for (long sum : sums) total += sum;
        System.out.println(total);
    }
}
```
```output
500000500000
```

The result is exact whatever the order of execution, because the threads share nothing that changes: each counts in a local variable and writes to its own cell once. And `join` makes an important promise as well: everything the thread wrote is, after `join`, *guaranteed to be visible* to whoever was waiting. Why that needs a guarantee at all, we will find out in the lesson on the memory model.

There are two typical mistakes. The first hides in the loop. If you write `start(); join();` side by side, each thread will wait for the previous one, and the parallelism is gone. That is just what we did in the example with the three ways, but there it was deliberate, for the sake of the order of the lines. The second mistake is to use the loop variable in the lambda directly:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        for (int i = 0; i < 3; i++) {
            new Thread(() -> System.out.println(i)).start();
        }
    }
}
```

The compiler refuses: `local variables referenced from a lambda expression must be final or effectively final`. Now you can see the reason for this rule with your own eyes. The variable `i` lives on the stack of `main`, while the lambda will run on a *different* stack, possibly at a time when `main` has already increased `i` or finished altogether. So the lambda takes a copy, and only what will not change may be copied. The line `int part = i;` does precisely that: it creates a new, unchanging variable on every step.

:::quiz
A program creates four threads, each works for one second, and there are enough cores. The loop says `threads[i].start(); threads[i].join();`. How long will the loop take?
- [ ] About a second, because the threads are parallel
- [ ] Almost nothing, because `start()` returns at once
- [x] About four seconds
- [ ] It cannot be predicted
! `start()` does return at once, but `join()` immediately stops `main` until that thread finishes. The second thread starts only after the first. To get one second, start everyone first and call `join` in a separate loop.
:::

## A thread is single-use

The cook has made coffee. We would like another one, so we press the button a second time:

```java run jvm throws
public class Main {
    public static void main(String[] args) throws InterruptedException {
        Thread cook = new Thread(() -> System.out.println("coffee is ready"));
        cook.start();
        cook.join();
        cook.start();
    }
}
```
```output
coffee is ready
Exception in thread "main" java.lang.IllegalThreadStateException
	at java.base/java.lang.Thread.start(Thread.java:1525)
	at Main.main(Main.java:6)
```

A finished thread cannot be restarted: its stack has already been freed and there is nothing to go back to. `start()` may be called exactly once in the life of the object, whether or not the thread is still running. A `Runnable`, by contrast, is under no such restriction: you can pass it to another `new Thread(task)`. Once again we see the benefit of separating "what" from "who".

## Names: be kind to your future self

A thread without a name gets something like `Thread-0`, `Thread-1`. While there are two of them, that is bearable. When a crash report says that `Thread-47` has died, you will regret it. The name is set in the constructor, with the method `setName`, or the modern way: with the builder that arrived in Java 21.

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        Runnable hello = () -> System.out.println(
                "working: " + Thread.currentThread().getName());

        Thread plain = new Thread(hello);
        System.out.println("default name: " + plain.getName());

        Thread.Builder builder = Thread.ofPlatform().name("loader-", 1);
        for (int i = 0; i < 3; i++) {
            Thread loader = builder.start(hello);
            loader.join();
        }

        Thread later = Thread.ofPlatform().name("report").unstarted(hello);
        later.start();
        later.join();
    }
}
```
```output
default name: Thread-0
working: loader-1
working: loader-2
working: loader-3
working: report
```

`name("loader-", 1)` numbers the threads by itself. The method `start(task)` creates a thread and starts it straight away, while `unstarted(task)` only creates it. The word `ofPlatform` hints that there is another variety. Indeed, there are also virtual threads, and a separate lesson of this chapter is devoted to them.

## When you need a result: Callable

An array of cells works but is inconvenient. Besides, `Runnable.run()` cannot throw a checked exception, because there is no `throws` in its signature. For tasks with an answer there is the interface `Callable<V>` with the method `V call() throws Exception`. The `Thread` constructor does not accept it, but there is an adapter, `FutureTask`: it is both a `Runnable` and an envelope for the future result.

```java run jvm
public class Main {
    public static void main(String[] args) throws Exception {
        java.util.concurrent.Callable<Integer> question = () -> {
            Thread.sleep(50);                     // think long and hard
            return 6 * 7;
        };
        var task = new java.util.concurrent.FutureTask<>(question);
        new Thread(task, "thinker").start();

        System.out.println("the question has been asked");
        System.out.println("the answer: " + task.get());  // we wait here
    }
}
```
```output
the question has been asked
the answer: 42
```

`get()` waits for completion and returns the value, and if `call()` threw an exception, rethrows it wrapped in an `ExecutionException`. This idea underlies `ExecutorService` and `CompletableFuture`, which we will reach in due course. In practice you will not often have to create threads by hand, but now you will know what those mechanisms have under the bonnet.

> [!DEEP]
> Why can an exception from `run()` not be caught in `main` by wrapping `start()` in a `try`? Because an exception unwinds *its own thread's stack*, and `main` is not on that stack. When the exception reaches the bottom, the uncaught exception handler you know from the chapter on exceptions goes off, and only that one thread ends. The rest carry on as if nothing had happened.

:::exercise The coldest day, in parts
The array holds the temperatures of 12 days. Divide it among three threads: the first looks for the minimum in days 0–3, the second in 4–7, the third in 8–11. When all have finished, `main` prints the minimum of each part in the format `part 0: -3` (one line each, from 0 to 2), and then the line `overall: ` followed by the smallest of the three values.

Start all the threads before the first `join`, so that they really work at the same time. Only `main` prints.

@hint Create an array `int[] mins = new int[3]` and give each thread its own cell.
@hint A lambda will not take the loop variable `i`. Copy it: `int part = i;`.
@hint You need two separate loops: one with `start()`, the other with `join()` and the printing.

```java starter jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        int[] days = {4, 1, -3, 2, 0, -7, 5, 3, 6, -1, -2, 8};
        int[] mins = new int[3];
        Thread[] threads = new Thread[3];

        // TODO: create and start three threads

        // TODO: wait for all of them and print the results
    }
}
```
```java solution jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        int[] days = {4, 1, -3, 2, 0, -7, 5, 3, 6, -1, -2, 8};
        int[] mins = new int[3];
        Thread[] threads = new Thread[3];

        for (int i = 0; i < 3; i++) {
            int part = i;
            threads[i] = new Thread(() -> {
                int min = days[part * 4];
                for (int d = part * 4; d < part * 4 + 4; d++) {
                    min = Math.min(min, days[d]);
                }
                mins[part] = min;
            });
            threads[i].start();
        }

        int total = Integer.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            threads[i].join();
            System.out.println("part " + i + ": " + mins[i]);
            total = Math.min(total, mins[i]);
        }
        System.out.println("overall: " + total);
    }
}
```
```output
part 0: -3
part 1: -7
part 2: -2
overall: -7
```
:::

## Summary

- `new Thread(...)` creates only the remote-control object. The real thread, with its own stack, appears in `start()`.
- Calling `run()` directly does the work in the current thread, with no parallelism at all.
- Describe work as a `Runnable` (or a `Callable` if you need an answer) instead of extending `Thread`.
- The order between threads is not guaranteed. Wait for completion with `join`, not with `sleep`.
- A `Thread` object is single-use: a second `start()` throws `IllegalThreadStateException`.
- Give your threads names.

We have already seen a thread "before the start", "at work" and "after death". In the next lesson we follow its whole path, including three different ways of doing nothing.
