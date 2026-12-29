# Interruption: stopping a thread politely

A user started a search through all their files, glanced at the results and pressed Cancel. The search runs in a separate thread. We know how to start it, and how to wait for it too. But how do we stop it?

You might hope to find a method `stop()` in `Thread`, and it really is there, ever since the first version of Java. Here is what it does today:

```java run jvm throws
public class Main {
    @SuppressWarnings("removal")
    public static void main(String[] args) {
        Thread search = new Thread(() -> {
            while (true) Thread.onSpinWait();
        });
        search.setDaemon(true);
        search.start();
        search.stop();
    }
}
```
```output
Exception in thread "main" java.lang.UnsupportedOperationException
	at java.base/java.lang.Thread.stop(Thread.java:1667)
	at Main.main(Main.java:9)
```

Since Java 20 the method does nothing but throw an exception, and in the newest versions (from 26 on) it has been removed altogether. A language that has clung to compatibility for decades deliberately broke a method of its own. There must have been a weighty reason.

## Why you cannot kill a thread

Imagine a thread transferring money: it has taken a hundred from one account and is just about to add it to another. At that moment someone calls `stop()`. It used to throw a `ThreadDeath` error into the thread at *any* instruction. The stack unwound, the `synchronized` locks were released, and the rest of the program calmly walked into the "room" where the hundred had already disappeared but had not yet turned up.

Locks exist precisely so that nobody sees data halfway through a change. `stop()` flung the door open in the middle of the operation. There was no way to catch this properly, because the exception could arrive even inside a `finally`. For similar reasons `suspend()` and `resume()` were disarmed: a suspended thread went to sleep together with its locks, and everything around it hung.

The conclusion: **only the thread itself can stop safely**, because only it knows when its data is in order. From outside you can at most *ask*. What is needed is an agreement about a signal, and code that respects the signal.

## A naive attempt: a flag of our own

The simplest option is a variable `running`, checked on every step.

```java run jvm
public class Main {
    static volatile boolean running = true;

    public static void main(String[] args) throws InterruptedException {
        Thread search = new Thread(() -> {
            long checked = 0;
            while (running) checked++;    // check file after file
            System.out.println("noticed the flag, finishing");
        });
        search.start();
        Thread.sleep(50);
        running = false;
        search.join();
        System.out.println("main has waited it out");
    }
}
```
```output
noticed the flag, finishing
main has waited it out
```

The word `volatile` is essential here: without it the thread is entitled never to notice the change. We will find out why in the lesson on `volatile`; for now, take it on trust.

The approach works, but it has a hole. Suppose the thread sleeps between checks:

```java
while (running) {
    checkMail();
    Thread.sleep(600_000);    // ten minutes
}
```

You set `running = false`, and the thread learns about it ten minutes later. A sleeper does not read flags. We need a signal that also *wakes*. Exactly such a signal is built into every thread from birth.

## interrupt(): a flag that can wake you

Every thread has an **interrupt status**, or interrupt flag: a boolean value, `false` at first. Around it there are three methods with annoyingly similar names:

| Method | What it does |
|---|---|
| `t.interrupt()` | raises the flag of thread `t` and wakes it if it is sleeping or waiting |
| `t.isInterrupted()` | reads the flag, changes nothing |
| `Thread.interrupted()` | reads the flag of the *current* thread and immediately **clears** it |

If the thread is computing, `interrupt()` does not disturb it at all, it only raises the flag. The thread itself has to glance at it at convenient points:

```java run jvm
Thread counter = new Thread(() -> {
    long steps = 0;
    while (!Thread.currentThread().isInterrupted()) {
        steps++;                       // a small piece of useful work
    }
    System.out.println("asked to stop, tidying up after myself");
});
counter.start();
Thread.sleep(50);
counter.interrupt();
counter.join();
System.out.println("done");
```
```output
asked to stop, tidying up after myself
done
```

Take the check out of the loop condition and `interrupt()` will achieve nothing: the thread will work for ever. Interruption is a request, not an order.

When a thread is asleep, though, it cannot read the flag itself. That is why `sleep`, `join`, `wait` and most of the waiting methods in `java.util.concurrent` react differently. They wake up immediately and throw the checked **`InterruptedException`**. Now it is clear why the compiler has been making us write `throws InterruptedException` all this time: every such method warns that its waiting may be cut short.

```java run jvm
Thread sleeper = new Thread(() -> {
    try {
        Thread.sleep(60_000);
        System.out.println("had a good sleep");
    } catch (InterruptedException e) {
        System.out.println("woken up: " + e.getMessage());
        System.out.println("flag: "
                + Thread.currentThread().isInterrupted());
    }
});
sleeper.start();
Thread.sleep(50);
sleeper.interrupt();
sleeper.join();
```
```output
woken up: sleep interrupted
flag: false
```

The minute of sleep ended after 50 ms. But look at the second line: the flag has **already been cleared**. A method that throws `InterruptedException` first lowers the flag. The logic is that the signal now travels as an exception, and there is no need to keep it in two places. Out of this detail grows the most common mistake in the whole topic.

:::quiz
A thread fell asleep in `sleep`, was interrupted, and entered `catch (InterruptedException e)`. What will `Thread.currentThread().isInterrupted()` return there?
- [ ] `true`, since the thread has just been interrupted
- [ ] It depends on whether the thread had time to fall asleep
- [x] `false`, because the flag was cleared before the exception was thrown
- [ ] `true`, but only on the first call
! All the standard methods that throw `InterruptedException` clear the flag first. "Only on the first call" resembles the static `Thread.interrupted()`, which does clear the flag while reading it.
:::

## A swallowed request

How many times have you seen this? The compiler demands that the exception be handled, and the programmer wants it to go away:

```java run jvm
Thread worker = new Thread(() -> {
    int round = 0;
    while (!Thread.currentThread().isInterrupted() && round < 3) {
        round++;
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            // do nothing (this is where the bug hides)
        }
    }
    System.out.println("rounds done: " + round);
});
worker.start();
while (worker.getState() != Thread.State.TIMED_WAITING) {
    Thread.sleep(1);                 // wait until it falls asleep
}
worker.interrupt();
worker.join();
```
```output
rounds done: 3
```

We interrupted the thread in its very first round, the loop condition honestly checks the flag, and still the thread worked through all three rounds (without the limit `round < 3` it would not have stopped at all). The signal came during sleep, `sleep` cleared the flag and threw the exception, and the empty `catch` swallowed it. The request vanished without a trace.

There are two correct reactions, and choosing between them is simple.

**1. Pass it on.** If your method itself does something lengthy, let its signature say so. This is the best option, because the decision will be made by someone who knows more:

```java
void waitForMail() throws InterruptedException {
    while (mailbox.isEmpty()) Thread.sleep(100);
}
```

**2. Restore the flag.** Inside `Runnable.run()` you cannot let a checked exception through. Then raise the flag again, so that the code further up finds out too:

```java
try {
    Thread.sleep(40);
} catch (InterruptedException e) {
    Thread.currentThread().interrupt();   // the signal is restored
    return;                               // and we finish the work
}
```

Why restore it if a `return` follows? Because your `run()` may have been called from someone else's loop, in a thread pool for instance, and that loop also wants to know that it was asked to stop. You may swallow the exception silently in one case only: when you own the thread yourself and know for certain that it will end after this `catch`.

> [!WARNING]
> A restored flag takes effect at once. If you do *not leave* the loop after `Thread.currentThread().interrupt()`, the next `sleep` will see the raised flag and throw the exception instantly, without sleeping for even a millisecond, and the loop will spin at the full power of the processor. So restoring and leaving go together.

## A model worker thread

Let us put it all together. The thread processes jobs with pauses, reacts to interruption both at work and asleep, and always tidies up after itself:

```java run jvm
public class Main {
    static class Backup implements Runnable {
        @Override public void run() {
            System.out.println("archive opened");
            int saved = 0;
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    saved++;                  // saved one more file
                    Thread.sleep(20);         // a breather for the disk
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                System.out.println("saved at least one: " + (saved > 0));
                System.out.println("archive closed");
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread backup = new Thread(new Backup(), "backup");
        backup.start();
        while (backup.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(1);                  // let it save at least one
        }
        backup.interrupt();
        backup.join(2000);
        System.out.println("alive: " + backup.isAlive());
    }
}
```
```output
archive opened
saved at least one: true
archive closed
alive: false
```

The `try` block covers the *whole* loop, not just `sleep`, so the exception itself takes us outside. The tidying up is in `finally` and happens in every scenario. And after `interrupt()`, `main` calls `join` with a limit: asking someone to stop and waiting until they have stopped are two different actions.

How often should you check the flag in long computations? The check itself is cheap, but in the hottest loop you can do it once every few thousand steps. Take the human being as your yardstick: a reaction within a tenth of a second feels instant.

:::quiz
A library method catches `InterruptedException` and cannot add it to `throws`. What should it do so as not to cause harm?
- [x] Call `Thread.currentThread().interrupt()` and finish its work as soon as possible
- [ ] Call `Thread.interrupted()`, so that the flag becomes correct
- [ ] Repeat the `sleep`, to wait out the planned time
- [ ] Log the exception: that is enough, since the event has been recorded
! The flag has already been cleared, so it has to be raised, and then the code further up will see the request. `Thread.interrupted()` does the opposite: it clears. A log is useful to a human being, but the program above will still learn nothing and will not stop.
:::

## When an interruption is not heard

Not every kind of waiting reacts to `interrupt()`. There are three important exceptions.

**The queue for `synchronized`.** A thread in the state `BLOCKED` will have its flag raised but will not stop standing there. If you need to wait for a lock with the possibility of cancelling, take `ReentrantLock` and its `lockInterruptibly()`; we will get to it in the chapter on `java.util.concurrent`.

**Classic input and output.** A platform thread stuck in `InputStream.read()` on a socket or in `ServerSocket.accept()` will not wake up either. It has gone into native code (remember the mysterious `RUNNABLE`?), and nobody reads the flag there. The tried and tested trick is to *close the socket itself* from another thread. Then the hung call fails with a `SocketException`.

```java run jvm
public class Main {
    public static void main(String[] args) throws Exception {
        var loopback = java.net.InetAddress.getLoopbackAddress();
        var server = new java.net.ServerSocket(0, 1, loopback);

        Thread acceptor = new Thread(() -> {
            try {
                server.accept();
            } catch (java.net.SocketException e) {
                System.out.println("woke up: the socket is closed");
            } catch (java.io.IOException e) {
                System.out.println("some other trouble: " + e);
            }
        });
        acceptor.start();
        Thread.sleep(50);

        acceptor.interrupt();
        acceptor.join(150);
        System.out.println("interrupt helped: " + !acceptor.isAlive());

        server.close();
        acceptor.join();
        System.out.println("close helped: " + !acceptor.isAlive());
    }
}
```
```output
interrupt helped: false
woke up: the socket is closed
close helped: true
```

**NIO channels.** Here it is the other way round: the reaction is harsher than you would like. Channels that implement `InterruptibleChannel` (`SocketChannel`, `FileChannel`) do not just wake up on interruption, they *close*, with a `ClosedByInterruptException`. If a file is shared by several threads, the interrupted one will shut it for everybody.

> [!DEEP]
> Why not simply keep the `volatile` flag and forget about `interrupt`? A flag is fine when the thread never falls asleep, or when what has to be stopped is an object rather than a thread. But the standard classes know nothing about your `running`, while everyone understands the language of interruption: `BlockingQueue.take()`, `Future.get()`, `CountDownLatch.await()`. `ExecutorService.shutdownNow()`, for example, stops tasks precisely by means of `interrupt()`. A task that ignores interruption is one it cannot stop. Often both are combined: `running = false` marks the intention, and `interrupt()` does the waking.

:::exercise A cancelled search
A thread is looking for a number in a "slow" store: checking one element takes 20 ms. Complete `run()` of the class `Search`:

- go through `index` from 0 until interrupted, and on every step call `Thread.sleep(20)`;
- when the thread is interrupted, print `cancelled`, restore the flag and finish;
- however it ends, print `store closed` last.

`main` interrupts the search, waits for it and prints whether the flag was still raised at the moment of leaving (the wrapper around your `run` records it).

@hint The `try` should cover the whole loop: `try { for (...) Thread.sleep(20); } catch (...) { } finally { }`.
@hint Restoring: `Thread.currentThread().interrupt();` in the `catch` block.

```java starter jvm
public class Main {
    static class Search implements Runnable {
        @Override public void run() {
            // TODO: an endless search that reacts politely to interruption
        }
    }

    public static void main(String[] args) throws InterruptedException {
        boolean[] flag = new boolean[1];
        Thread thread = new Thread(() -> {
            new Search().run();
            flag[0] = Thread.currentThread().isInterrupted();
        });
        thread.setDaemon(true);
        thread.start();
        Thread.sleep(100);
        thread.interrupt();
        thread.join(1000);
        System.out.println("finished: " + !thread.isAlive());
        System.out.println("flag preserved: " + flag[0]);
    }
}
```
```java solution jvm
public class Main {
    static class Search implements Runnable {
        @Override public void run() {
            try {
                for (int index = 0; ; index++) {
                    Thread.sleep(20);       // checking element index
                }
            } catch (InterruptedException e) {
                System.out.println("cancelled");
                Thread.currentThread().interrupt();
            } finally {
                System.out.println("store closed");
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        boolean[] flag = new boolean[1];
        Thread thread = new Thread(() -> {
            new Search().run();
            flag[0] = Thread.currentThread().isInterrupted();
        });
        thread.setDaemon(true);
        thread.start();
        Thread.sleep(100);
        thread.interrupt();
        thread.join(1000);
        System.out.println("finished: " + !thread.isAlive());
        System.out.println("flag preserved: " + flag[0]);
    }
}
```
```output
cancelled
store closed
finished: true
flag preserved: true
```
:::

## Summary

- A thread cannot be stopped safely by force: `stop()` left data half-finished, which is why it was disarmed.
- `interrupt()` raises a flag and wakes the thread if it is sleeping or waiting. The rest is up to the thread itself.
- `InterruptedException` arrives with the flag already cleared. Pass the exception on, or restore the flag and leave.
- An empty `catch (InterruptedException e)` makes a thread unstoppable.
- `synchronized` locks and classic sockets do not react to interruption. For a socket, closing it is the cure.

We know how to stop. But do we always have to? Some threads are entitled simply to vanish along with the program, others carry "pockets" of data of their own. The next lesson is about kinds of threads.
