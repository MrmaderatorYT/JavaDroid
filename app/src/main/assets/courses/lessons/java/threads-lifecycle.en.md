# The thread life cycle

An app has hung. The processor is idle, the battery is cool, there are no errors, and the screen says "Loading…" for ever. Where do you look? For a sequential program the answer is obvious: see which line it is stuck on. But now we have forty threads, and each is "stuck" in its own way. One is asleep of its own free will, another is waiting for a friend, a third is hammering on a locked door.

Java can tell you honestly what every thread is up to. For that there are six states in the enum `Thread.State`. Once you learn to read them, you will solve such riddles in a minute rather than an evening.

## A map of the states

```text
            ┌───────┐
            │  NEW  │   the object exists, no thread yet
            └───┬───┘
                │ start()
                ▼
          ┌──────────┐       run() ends     ┌────────────┐
          │ RUNNABLE │─────────────────────▶│ TERMINATED │
          └──────────┘                      └────────────┘
           ▲ │  ▲ │  ▲ │
           │ │  │ │  │ └─ sleep(ms), join(ms), wait(ms)
           │ │  │ │  └──────────────────▶ TIMED_WAITING
           │ │  │ └─ join(), wait(), park()
           │ │  └─────────────────────▶ WAITING
           │ └─ a synchronized lock is taken
           └────────────────────────▶ BLOCKED
```

| State | What is going on |
|---|---|
| `NEW` | `start()` has not been called yet |
| `RUNNABLE` | working, or ready to work as soon as it gets a core |
| `BLOCKED` | standing before a `synchronized` block taken by another thread |
| `WAITING` | waiting for another thread to act, with no time limit |
| `TIMED_WAITING` | the same, but with an alarm clock |
| `TERMINATED` | `run()` has ended, normally or with an exception |

There is no way back from `TERMINATED`, just as there is none to `NEW`. But between `RUNNABLE` and the three waiting states a thread may travel millions of times.

The outermost states are easy to see:

```java run jvm
Thread thread = new Thread(() -> {
    Thread self = Thread.currentThread();
    System.out.println("inside run:   " + self.getState());
});
System.out.println("before start: " + thread.getState());
thread.start();
thread.join();
System.out.println("after join:   " + thread.getState());
System.out.println("alive? " + thread.isAlive());
```
```output
before start: NEW
inside run:   RUNNABLE
after join:   TERMINATED
alive? false
```

When a thread asks about its own state, the answer is always `RUNNABLE`. A sleeper asks no questions. The method `isAlive()` returns `true` in every state except `NEW` and `TERMINATED`.

## Three ways of not working

To see the waiting states you need an outside observer. Let us write a helper, `await`, that looks at a thread once a millisecond until it reaches the state we want. Then the result will not depend on how fast the phone is.

```java run jvm
public class Main {
    static final Object door = new Object();

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void await(Thread thread, Thread.State state) {
        while (thread.getState() != state) sleep(1);
        System.out.println(thread.getName() + ": " + thread.getState());
    }

    public static void main(String[] args) throws InterruptedException {
        Thread sleeper = new Thread(() -> sleep(60_000), "sleepyhead");

        Thread waiter = new Thread(() -> {
            try {
                sleeper.join();              // waits with no time limit
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "friend");

        Thread visitor = new Thread(() -> {
            synchronized (door) { }          // wants to enter the room
        }, "guest");

        sleeper.setDaemon(true);             // these two will not keep
        waiter.setDaemon(true);              // the program from ending
        synchronized (door) {                // main locked itself in
            sleeper.start();
            waiter.start();
            visitor.start();
            await(sleeper, Thread.State.TIMED_WAITING);
            await(waiter, Thread.State.WAITING);
            await(visitor, Thread.State.BLOCKED);
        }                                    // main left, the door is free
        visitor.join();
        System.out.println("the guest came in and went out");
    }
}
```
```output
sleepyhead: TIMED_WAITING
friend: WAITING
guest: BLOCKED
the guest came in and went out
```

We will look at the `synchronized (door)` block closely in the next chapter. For now, picture a room with a single key: while `main` is inside, the guest stands at the door. The sleepyhead and the friend are daemon threads, which the JVM does not wait for: the program ends even though the sleepyhead could sleep for another minute. Daemons will get a lesson of their own.

Why as many as three waiting states, when the thread does nothing either way? Because the *reason* differs, and so does the diagnosis:

- `TIMED_WAITING` will wake up by itself, it is too early to worry;
- `WAITING` will wake up only when another thread does something. If it never does, that is a hang;
- `BLOCKED` means competition for a lock. One such thread is a trifle, twenty are the bottleneck of your program.

> [!NOTE]
> `BLOCKED` applies only to `synchronized` locks. A thread waiting for a `ReentrantLock` or another tool from `java.util.concurrent` will be in `WAITING` or `TIMED_WAITING`, because those tools use the method `LockSupport.park()` inside. So searching for fights over locks by the word `BLOCKED` alone is not enough.

:::quiz
A thread executes `Thread.sleep(5000)` while inside `synchronized (door)`. Another thread tries to enter `synchronized (door)`. What states are they in?
- [ ] Both `TIMED_WAITING`
- [ ] The first `TIMED_WAITING`, the second `RUNNABLE`: sleeping releases the lock
- [x] The first `TIMED_WAITING`, the second `BLOCKED`
- [ ] The first `BLOCKED`, the second `WAITING`
! `sleep` does not release locks: the thread falls asleep with the key in its pocket. The second one will stand at the door for five seconds in the state `BLOCKED`. That is exactly why sleeping inside `synchronized` is a bad idea.
:::

## RUNNABLE does not tell the whole truth

The name `RUNNABLE` does not mean "on a core right now". The JVM does not distinguish "running" from "queuing for a core", because only the operating system's scheduler knows that. What is more, a thread stuck in a system call is `RUNNABLE` too. Here is a server that nobody will ever connect to:

```java run jvm
public class Main {
    public static void main(String[] args) throws Exception {
        var loopback = java.net.InetAddress.getLoopbackAddress();
        try (var server = new java.net.ServerSocket(0, 1, loopback)) {
            Thread acceptor = new Thread(() -> {
                try {
                    server.accept();             // waits for a client
                } catch (java.io.IOException e) {
                    System.out.println("socket closed");
                }
            });
            acceptor.start();
            Thread.sleep(200);
            System.out.println("waiting for a client: " + acceptor.getState());
            server.close();
            acceptor.join();
        }
    }
}
```
```output
waiting for a client: RUNNABLE
socket closed
```

The thread does nothing and uses no processor time, and Java says "ready to work". As far as the JVM is concerned, it has gone off into native code, and what goes on there is unknown. Remember this for later: in a thread dump, `RUNNABLE` with `accept` or `read` on the top line means waiting for the network, not hard work.

## sleep, yield, join: who waits for what

**`Thread.sleep(ms)`** puts the *current* thread to sleep. The method is static, and that is the source of a comical mistake: the call `worker.sleep(1000)` compiles, but the one who sleeps is not `worker`, it is whoever executes that line. The time is a lower bound: the thread wakes up *no earlier*, and how much later depends on the system timer and on a free core.

```java run jvm
for (int millis : new int[]{1, 10, 50}) {
    long start = System.nanoTime();
    Thread.sleep(millis);
    double real = (System.nanoTime() - start) / 1e6;
    System.out.printf(Locale.ROOT, "asked for %d, slept %.2f ms%n",
            millis, real);
}
```
```output any
asked for 1, slept 1.27 ms
asked for 10, slept 11.41 ms
asked for 50, slept 51.06 ms
```

**`Thread.yield()`** is a polite hint to the scheduler: "I don't mind giving up my core". The scheduler is entitled to ignore it, so you cannot rely on `yield` in the logic of a program. In application code it hardly ever appears.

**`t.join(ms)`** waits for completion, but no longer than the time given. There is a trap here too: the method returns nothing. Did it end because the thread finished or because the time ran out? You have to ask separately, with `isAlive()`. Java 19 brought a handier variant: `join(Duration)` returns a `boolean`.

```java run jvm
Thread slow = new Thread(() -> {
    try {
        Thread.sleep(60_000);
    } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
    }
});
slow.setDaemon(true);
slow.start();

slow.join(20);                       // finished or not? no idea
System.out.println("still alive: " + slow.isAlive());

boolean finished = slow.join(Duration.ofMillis(20));
System.out.println("the slow one finished: " + finished);

Thread quick = new Thread(() -> { });
quick.start();
finished = quick.join(Duration.ofSeconds(5));
System.out.println("the quick one finished: " + finished);
```
```output
still alive: true
the slow one finished: false
the quick one finished: true
```

> [!WARNING]
> `join(0)` does not mean "do not wait", it means "wait for ever". If you compute the remaining time by subtraction and it happens to come out as zero, the program may hang. Check that the remainder is greater than zero. The variant with `Duration` does not have this trap: with a zero duration it returns at once.

:::quiz
`main` calls `worker.sleep(1000)`, where `worker` is a started thread that is busy computing. What happens?
- [ ] `worker` pauses for a second
- [x] `main` falls asleep for a second
- [ ] There will be an `IllegalThreadStateException`, because you cannot put another thread to sleep
- [ ] It will not compile, because the method is static
! A static method can be called through a variable (at most the compiler will warn you), but the object is ignored. `sleep` always acts on the current thread. It is true that you cannot put another thread to sleep in Java: there is no method for it.
:::

## A thread dump: an X-ray of a hung program

Now back to the app that hung. A **thread dump** is a snapshot: all the threads of the JVM, their states and their call stacks at this moment. On a computer you take one with JDK tools, knowing the process number:

```text
jps                       list of Java processes
jstack 12345              thread dump of process 12345
jcmd 12345 Thread.print   the same, the more modern way
```

In a Linux or macOS terminal `Ctrl+\` works too, and on Windows `Ctrl+Break`: the JVM prints a dump and carries on. One entry in it looks roughly like this:

```text
"guest" #24 prio=5 os_prio=31 tid=0x... nid=0x...
        waiting for monitor entry
   java.lang.Thread.State: BLOCKED (on object monitor)
    at Main.lambda$main$2(Main.java:29)
    - waiting to lock <0x70fe1a2b8> (a java.lang.Object)
    at java.lang.Thread.run(Thread.java:1583)
```

You read it from the bottom up, like any stack trace. The thread `guest` got as far as line 29 and is waiting for the lock at address `0x...a2b8`. Next, look in the dump for the line `- locked <0x...a2b8>`: whoever it belongs to is holding the key. Here it becomes very clear why we gave our threads names.

A program can also take a dump of itself. That is how built-in watchdogs work, the ones that notice a hang and write the stacks to a log:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        Thread stuck = new Thread(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "suspect");
        stuck.setDaemon(true);
        stuck.start();
        while (stuck.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(1);
        }

        Thread.getAllStackTraces().forEach((thread, frames) -> {
            System.out.println(thread.getName() + " " + thread.getState());
            for (int i = 0; i < Math.min(2, frames.length); i++) {
                System.out.println("    " + frames[i]);
            }
        });
    }
}
```
```output any
Signal Dispatcher RUNNABLE
Reference Handler RUNNABLE
    java.base@21.0.1/java.lang.ref.Reference.waitForReferencePendingList(Native Method)
    java.base@21.0.1/java.lang.ref.Reference.processPendingReferences(Reference.java:246)
suspect TIMED_WAITING
    java.base@21.0.1/java.lang.Thread.sleep0(Native Method)
    java.base@21.0.1/java.lang.Thread.sleep(Thread.java:509)
Finalizer WAITING
    java.base@21.0.1/java.lang.Object.wait0(Native Method)
    java.base@21.0.1/java.lang.Object.wait(Object.java:366)
main RUNNABLE
    java.base@21.0.1/java.lang.Thread.dumpThreads(Native Method)
    java.base@21.0.1/java.lang.Thread.getAllStackTraces(Thread.java:2521)
```

We created one thread, yet there are noticeably more in the list. The JVM started the rest for its own needs, and we will meet them in the lesson on kinds of threads.

> [!TIP]
> One dump is a photograph, while a hang is a film. Take two or three dumps a few seconds apart. If a thread is on the same line every time, it is stuck. If the stacks differ, the program is alive, only slow.

> [!DEEP]
> The state that `getState()` returns goes out of date the very moment you receive it: the thread may already have woken up. That is why the Javadoc says plainly that the method is meant for monitoring the system, not for synchronising threads. Code along the lines of "if the state is `WAITING`, wake it up" almost certainly contains a bug. In our example `await` is safe only because the state we want lasts a long time: the sleepyhead sleeps for a whole minute, the friend waits for the sleepyhead, and the guest is kept out by `main` itself.

:::exercise A shared time limit
There is an array of threads, and *all of them together* are allowed `limit` milliseconds. Complete the method `joinAll`: it waits for the threads one after another, but no longer than the limit in total, and returns the number of those that finished.

The naive solution `for (Thread t : threads) t.join(limit)` is bad: if three threads are hung, it will wait three times the limit. You need to set one shared *deadline* and each time wait only for what is left. `main` will check both the number and the total time; you do not need to change it.

@hint The deadline: `long deadline = System.nanoTime() + limit * 1_000_000;`
@hint What is left, in milliseconds: `(deadline - System.nanoTime()) / 1_000_000`. Call `join(left)` only when `left > 0`, because `join(0)` waits for ever.
@hint Whether a thread has finished is shown by `!thread.isAlive()`.

```java starter jvm
public class Main {
    static int joinAll(Thread[] threads, long limit)
            throws InterruptedException {
        return 0;   // TODO
    }

    static Thread sleeper(long millis) {
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);      // will not keep the program running
        thread.start();
        return thread;
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = {sleeper(9000), sleeper(20), sleeper(9000),
                sleeper(40), sleeper(9000)};
        long start = System.nanoTime();
        int finished = joinAll(threads, 400);
        long spent = (System.nanoTime() - start) / 1_000_000;

        System.out.println("finished: " + finished);
        System.out.println("waited: " + (spent >= 390));
        System.out.println("within the limit: " + (spent < 1100));
    }
}
```
```java solution jvm
public class Main {
    static int joinAll(Thread[] threads, long limit)
            throws InterruptedException {
        long deadline = System.nanoTime() + limit * 1_000_000;
        int finished = 0;
        for (Thread thread : threads) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left > 0) thread.join(left);
            if (!thread.isAlive()) finished++;
        }
        return finished;
    }

    static Thread sleeper(long millis) {
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);      // will not keep the program running
        thread.start();
        return thread;
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = {sleeper(9000), sleeper(20), sleeper(9000),
                sleeper(40), sleeper(9000)};
        long start = System.nanoTime();
        int finished = joinAll(threads, 400);
        long spent = (System.nanoTime() - start) / 1_000_000;

        System.out.println("finished: " + finished);
        System.out.println("waited: " + (spent >= 390));
        System.out.println("within the limit: " + (spent < 1100));
    }
}
```
```output
finished: 2
waited: true
within the limit: true
```
:::

## Summary

- A thread goes `NEW` → `RUNNABLE` → `TERMINATED`, and may call at `BLOCKED`, `WAITING` and `TIMED_WAITING` on the way.
- `BLOCKED` is the queue for a `synchronized` lock, `WAITING` is waiting for someone else, `TIMED_WAITING` is waiting with an alarm clock.
- `RUNNABLE` means "ready" and covers even a blocking read from the network.
- `sleep` puts only the current thread to sleep, guarantees only the lower bound of the time and releases no locks.
- `join(ms)` does not say whether it succeeded: check `isAlive()` or use `join(Duration)`.
- A thread dump shows who is standing where and what they are waiting for.

One transition is missing from our map. What do you do when a thread is asleep and nobody needs its work any more? You may nudge it, but politely, and that is the next lesson.
