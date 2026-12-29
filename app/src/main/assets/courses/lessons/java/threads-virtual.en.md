# Platform and virtual threads

A chat server holds ten thousand people in conversation. Each is silent most of the time and sends a line once a minute. The simplest code for such a server fits in one sentence: "for every client a thread of its own, which reads from the socket and replies". It is easy to read and easy to debug. There is one problem: ten thousand operating system threads are expensive, and on a phone simply impossible.

For twenty years the industry worked around this obstacle with intricate asynchronous code. And then Java changed the threads themselves. Starting with version 21 you can have them by the thousand, and the code stays just as simple. Let us work out what the trick is and where it will not work.

## Why an ordinary thread is expensive

All the threads we have created so far are called **platform threads**. Each is a wrapper around one operating system thread, the "one to one" (1:1) model. The price has several components:

- the system reserves a contiguous range of addresses for the stack in advance, usually 1–2 MB, because it does not know how deep the calls will go. Physical memory is taken up gradually, but even that is tens of kilobytes per thread;
- creating and destroying a thread means calling into the system's kernel, tens of microseconds;
- every switch goes through the kernel too;
- the number of threads is limited, and on a phone this limit is much lower than on a server.

Now let us see what this wealth is spent on. A chat thread reads from a socket. 99.99% of the time it *waits*. We keep a megabyte of addresses and an entry in the kernel for the sake of someone who is asleep. What is expensive is not the thread as an idea but the fact that every wait occupies a system thread.

## The idea: a taxi instead of a car of your own

A few thousand city dwellers do not need a few thousand cars. A taxi fleet will do: a passenger gets in, arrives, gets out, and the car picks up the next one. While you sit in a restaurant, the taxi does not wait at the door.

A **virtual thread** is the passenger. To your code it is an ordinary `Thread`, but it has no system thread. It rides on a **carrier thread**, a platform thread from a small pool. By default there are as many carriers as cores. Many virtual threads on a few system threads: that is the M:N model.

```text
 virtual      v1   v2   v3   v4  ...  v10000
 (on heap)     │         │
               │ mount   │ mount
               ▼         ▼
 carriers   ┌──────┐  ┌──────┐
            │  c1  │  │  c2  │        as many as cores
            └──┬───┘  └──┬───┘
 ─ ─ ─ ─ ─ ─ ─ │ ─ ─ ─ ─ │ ─ ─ ─ ─ ─ operating system
 cores      [core 1]  [core 2]
```

All the magic is in the moment of waiting. When a virtual thread calls `Thread.sleep`, `socket.read()` or `queue.take()`, the Java library does *not* hand that call to the system. Instead it:

1. takes the thread off its carrier (**unmounts** it): copies its stack frames to the heap, into ordinary objects;
2. asks the system to report when the data arrives or the time is up;
3. gives the carrier to another virtual thread;
4. when the event has happened, seats the thread on any free carrier (**mounts** it), puts the frames back, and the code continues from the very same place.

Your code notices nothing: as far as it is concerned, `sleep` simply returned. And a waiting thread costs exactly as much as its frames on the heap weigh, often less than a kilobyte.

:::quiz
A virtual thread executes `Thread.sleep(1000)`. What does its carrier thread do during that second?
- [ ] Sleeps along with it
- [ ] Ends, to free memory
- [x] Runs other virtual threads, if any are ready
- [ ] Checks in a loop whether the time is up
! While it waits, a virtual thread is taken off its carrier, and the carrier is free. When it wakes up, the thread may find itself on a different carrier. That is why a few carriers can cope with thousands of sleeping threads.
:::

## Ten thousand sleepers

You can create a virtual thread with `Thread.startVirtualThread(task)` or with the familiar builder, `Thread.ofVirtual()`. Let us start 10,000 threads, each sleeping for 100 ms:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        int count = 10_000;
        boolean[] done = new boolean[count];
        Thread[] threads = new Thread[count];

        long start = System.nanoTime();
        for (int i = 0; i < count; i++) {
            int id = i;
            threads[i] = Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(100);
                    done[id] = true;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        for (Thread thread : threads) thread.join();
        long millis = (System.nanoTime() - start) / 1_000_000;

        int finished = 0;
        for (boolean ok : done) if (ok) finished++;
        System.out.println("finished: " + finished);
        System.out.println("elapsed: " + millis + " ms");
    }
}
```
```output any
finished: 10000
elapsed: 198 ms
```

One after another this would take almost 17 minutes. It came to about 0.2 seconds, and on a handful of system threads at that. An attempt to do the same with `Thread.ofPlatform()` may still succeed on a server, but on a phone it will almost certainly end in `OutOfMemoryError: unable to create native thread`.

> [!NOTE]
> On a computer this test is often shown with a million threads, and it works. We took ten thousand so as not to torment the phone: the frames lie on the heap, and the heap of the examples in this course is limited to 256 MB.

## What changes in behaviour

A virtual thread is a real `Thread`: `join`, `interrupt`, `ThreadLocal`, states and stack traces in exceptions all work. But there are a few differences:

```java run jvm
Thread virtual = Thread.ofVirtual().unstarted(() -> { });
System.out.println("virtual:  " + virtual.isVirtual());
System.out.println("daemon:   " + virtual.isDaemon());
System.out.println("name:     '" + virtual.getName() + "'");

virtual.setPriority(Thread.MAX_PRIORITY);
System.out.println("priority: " + virtual.getPriority());

Thread named = Thread.ofVirtual().name("client-7").start(() ->
        System.out.println("working: " + Thread.currentThread().getName()));
named.join();
```
```output
virtual:  true
daemon:   true
name:     ''
priority: 5
working: client-7
```

There is no name until you give one. The priority is always 5, and attempts to change it are quietly ignored. Most important of all, a virtual thread is **always a daemon**, and it cannot be made a user thread. If `main` ends without a `join`, all the virtual threads vanish in mid-sentence. This is why a beginner's first program with virtual threads usually prints nothing.

You can also see a carrier with your own eyes if you print the thread as a whole:

```java run jvm
Runnable traveller = () -> {
    try {
        for (int stop = 1; stop <= 3; stop++) {
            System.out.println(stop + ": " + Thread.currentThread());
            Thread.sleep(20);
        }
    } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
    }
};
Thread first = Thread.startVirtualThread(traveller);
Thread second = Thread.startVirtualThread(traveller);
first.join();
second.join();
```
```output any
1: VirtualThread[#21]/runnable@ForkJoinPool-1-worker-1
1: VirtualThread[#23]/runnable@ForkJoinPool-1-worker-2
2: VirtualThread[#21]/runnable@ForkJoinPool-1-worker-2
2: VirtualThread[#23]/runnable@ForkJoinPool-1-worker-1
3: VirtualThread[#23]/runnable@ForkJoinPool-1-worker-1
3: VirtualThread[#21]/runnable@ForkJoinPool-1-worker-2
```

The part after `@` is the carrier. In this sample thread #21 changed from one carrier to another between its first and second stops. It does not know this itself: `Thread.currentThread()` always returns the virtual thread, not the taxi.

> [!DEEP]
> Inside a virtual thread lives a **continuation**: a computation that the JVM can suspend in the middle and later resume from the same place (it is an internal mechanism, nobody uses it directly). The frames are stored in special heap objects, stack chunks. On mounting, the JVM does not copy the whole stack: it returns the top few frames first and the rest lazily, when their turn comes. All this is scheduled by a `ForkJoinPool`, and unlike the system scheduler it works *without time slices*: a virtual thread gives up its carrier only when it waits.

## Do not put them in a pool

Thread pools were invented because threads are expensive: we create a dozen and reuse them. A virtual thread is as cheap as an ordinary object. Keeping a pool of virtual threads is like washing disposable plates. The rule: **one task, one new virtual thread**, and after the task the thread disappears. For this there is `Executors.newVirtualThreadPerTaskExecutor()`; we will come back to it in the chapter on asynchrony.

But a pool had another, inconspicuous role. A pool of 10 threads *limited*: no more than ten at a time accessed the database. Now the limit is gone, and ten thousand threads will cheerfully bring down a database that can take twenty connections. What needs limiting is not the threads but the resource itself. The simplest tool is a **semaphore** (`Semaphore`), a counter of permits. `acquire()` takes a permit or waits until one is free, `release()` returns it:

```java run jvm
public class Main {
    static final Object lock = new Object();
    static int inside, peak, served;

    static void change(int delta) {
        synchronized (lock) {              // one at a time, no jostling
            inside += delta;
            peak = Math.max(peak, inside);
            if (delta > 0) served++;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        var permits = new java.util.concurrent.Semaphore(3);
        Thread[] clients = new Thread[60];
        for (int i = 0; i < clients.length; i++) {
            clients[i] = Thread.startVirtualThread(() -> {
                try {
                    permits.acquire();     // wait for a permit
                    try {
                        change(+1);
                        Thread.sleep(5);   // a database query
                    } finally {
                        change(-1);
                        permits.release();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        for (Thread client : clients) client.join();
        System.out.println("served: " + served);
        System.out.println("no more than three at once: " + (peak <= 3));
    }
}
```
```output
served: 60
no more than three at once: true
```

Sixty threads are waiting, and it costs next to nothing, while the database sees three at most.

:::quiz
A team moved from a pool of 50 platform threads to virtual threads without limits. The server began to accept more requests, but the database started going down. What should they do?
- [ ] Create a pool of 50 virtual threads
- [ ] Lower the priority of the virtual threads
- [x] Limit access to the database with a semaphore
- [ ] Go back to platform threads: virtual ones are incompatible with databases
! The pool used to act as a limiter by accident. Now the limit has to be expressed explicitly, around the database itself. A pool of virtual threads would limit too, but along with the database it would slow down all the other work. And the priority of virtual threads does not change at all.
:::

## Where virtual threads will not help

A taxi pays off as long as passengers get out. What if someone gets in and rides around without stopping?

**Computation.** A thread that calculates hashes or compresses video waits for nothing, so it will not give up its carrier. There are eight cores, so eight threads will compute at the same time even if you create a million. What is more, since there are no time slices, eight long computations will occupy all the carriers, and the remaining virtual threads will *stand still*, even if they need a single microsecond. For computation, keep an ordinary pool of roughly as many threads as there are cores.

Virtual threads do not make code *faster*. They let *more* jobs wait at the same time. Remember Amdahl's law: here we gain throughput, not the speed of a single task.

**Pinning.** Sometimes a thread would like to get out of the taxi, but the doors are locked. In Java 21 this happens when it falls asleep inside `synchronized`: the monitor was registered to the carrier, so the thread cannot be unmounted. It sleeps, and with it sleeps the carrier, an expensive system thread. Let us compare 32 threads sleeping for 50 ms, each with a lock *of its own*, so without any fight between them:

```java run jvm
public class Main {
    static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static long measure(Runnable task) throws InterruptedException {
        Thread[] threads = new Thread[32];
        long start = System.nanoTime();
        for (int i = 0; i < threads.length; i++) {
            threads[i] = Thread.startVirtualThread(task);
        }
        for (Thread thread : threads) thread.join();
        return (System.nanoTime() - start) / 1_000_000;
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("just sleeping:   " + measure(Main::pause) + " ms");
        System.out.println("in synchronized: " + measure(() -> {
            synchronized (new Object()) {
                pause();
            }
        }) + " ms");
    }
}
```
```output any
just sleeping:   80 ms
in synchronized: 242 ms
```

Numbers like these come from Java 21 on eight cores: 32 threads ride in eight taxis in four trips, 4 × 50 = 200 ms plus the time to get going. Java 24 fixed this flaw (JEP 491): the monitor now belongs to the virtual thread, and the second line has almost caught up with the first. If you stay on 21, replace `synchronized` around a *long wait* with a `ReentrantLock`. Short blocks in which nothing is waited for are not affected, leave them be.

Even in newer versions pinning remains when there is native code on the stack: a call from Java into C and back cannot be saved to the heap. There is a more modest limitation too: reading ordinary *files* mostly occupies the carrier, because systems cannot wait for a disk the way they wait for a network. The JVM may temporarily add a carrier for that time, so the code works, but the gain is smaller than with sockets.

**Android.** Virtual threads are a feature of HotSpot, and the examples in this lesson run on it. In an Android app on ART you should not count on them: there Kotlin coroutines have long played the same role, and in Java, pools and asynchronous calls.

> [!NOTE]
> The circle has closed. The first versions of Java had *green threads*: they all rode on one single system thread, the M:1 model. That scheme gave no parallelism, and one blocking call stopped everybody. From Java 1.3 on they were abandoned in favour of 1:1. Project Loom, which started at the end of 2017, brought the old idea back in the right form: many carriers, and a library that can wait without blocking them. In Java 19 and 20 the threads were a preview, and in 21 they became a full part of the platform (JEP 444).

## How to choose

| Task | What to use |
|---|---|
| A lot of waiting: network, database, files | a virtual thread for every task |
| Computation | a pool of platform threads, roughly as many as cores |
| One long-running background service | one platform thread with a name |
| An Android app | a thread pool or coroutines |

:::exercise Poll a thousand sensors
A sensor answers in 50 ms; the method `read(id)` is already written. Complete `pollAll(count)`: it creates one *virtual* thread for each sensor, numbered from 0 to `count - 1`, collects the readings and returns their sum.

Polling a thousand sensors one after another would take 50 seconds. `main` will check the sum, the time, and that all the reads came from virtual threads.

@hint Give each thread a cell of its own: `int[] values = new int[count]`.
@hint First start everyone in one loop, then `join` everyone in a second one, and then add up.
@hint Copy the sensor number for the lambda: `int id = i;`.

```java starter jvm
public class Main {
    static volatile boolean onlyVirtual = true;

    static int read(int id) {
        if (!Thread.currentThread().isVirtual()) onlyVirtual = false;
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return id % 7;
    }

    static long pollAll(int count) throws InterruptedException {
        return 0;   // TODO
    }

    public static void main(String[] args) throws InterruptedException {
        long start = System.nanoTime();
        System.out.println("sum: " + pollAll(1000));
        long millis = (System.nanoTime() - start) / 1_000_000;
        System.out.println("faster than 5 s: " + (millis < 5000));
        System.out.println("virtual only: " + onlyVirtual);
    }
}
```
```java solution jvm
public class Main {
    static volatile boolean onlyVirtual = true;

    static int read(int id) {
        if (!Thread.currentThread().isVirtual()) onlyVirtual = false;
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return id % 7;
    }

    static long pollAll(int count) throws InterruptedException {
        int[] values = new int[count];
        Thread[] threads = new Thread[count];
        for (int i = 0; i < count; i++) {
            int id = i;
            threads[i] = Thread.startVirtualThread(
                    () -> values[id] = read(id));
        }
        long sum = 0;
        for (int i = 0; i < count; i++) {
            threads[i].join();
            sum += values[i];
        }
        return sum;
    }

    public static void main(String[] args) throws InterruptedException {
        long start = System.nanoTime();
        System.out.println("sum: " + pollAll(1000));
        long millis = (System.nanoTime() - start) / 1_000_000;
        System.out.println("faster than 5 s: " + (millis < 5000));
        System.out.println("virtual only: " + onlyVirtual);
    }
}
```
```output
sum: 2997
faster than 5 s: true
virtual only: true
```
:::

## Summary

- A platform thread is a wrapper around a system thread (1:1), and it pays the full price for every wait.
- A virtual thread rides on carriers (M:N): while it waits, its frames lie on the heap and the carrier works for others.
- Create a new virtual thread for every task, do not collect them in pools, and regulate access to limited resources with a semaphore.
- Virtual threads are always daemons, without a priority and by default without a name.
- They will not speed up computation, and in Java 21 sleeping inside `synchronized` pins the thread to its carrier. Since Java 24 that is gone.

Now we can start as many threads as we like. It is time to find out what happens when two of them want to change the same variable at the same time. We begin the chapter on synchronisation, and we begin with a disaster.
