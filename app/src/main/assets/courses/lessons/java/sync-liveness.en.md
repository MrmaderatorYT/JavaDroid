# Livelock, starvation and other troubles

Two polite people met in a narrow corridor. The first courteously steps to the left to make way. The second does the same, to the same side. Both smile and step to the right. Together again. Nobody is asleep, nobody is holding anybody, everyone is actively doing something, and nobody gets through.

A program can do the same, and this is no longer a deadlock. A dump will show a sprightly `RUNNABLE`, `findDeadlockedThreads` will return `null`, the processor is busy. And the work is not done.

A program's ability to *move forward* is called **liveness**. Deadlock is only one way of losing it. In this lesson we look at the others and close the chapter with a list of questions worth putting to any multithreaded code.

## Livelock: threads that are too polite

Let us model the corridor. So that everything can be seen step by step, we do without real threads: on every tick both pedestrians see *at the same time* that they are standing face to face, and decide what to do.

```java run
public class Main {
    static boolean[] step(boolean left, boolean right) {
        return new boolean[]{!left, !right};     // both politely move over
    }

    public static void main(String[] args) {
        boolean olya = true;       // true: by the window, false: by the wall
        boolean petro = true;
        for (int turn = 1; turn <= 5; turn++) {
            if (olya != petro) {
                System.out.println(turn + ": they got past");
                return;
            }
            String side = olya ? "window" : "wall";
            System.out.println(turn + ": both by the " + side + ", sorry!");
            boolean[] next = step(olya, petro);
            olya = next[0];
            petro = next[1];
        }
        System.out.println("still standing there");
    }
}
```
```output
1: both by the window, sorry!
2: both by the wall, sorry!
3: both by the window, sorry!
4: both by the wall, sorry!
5: both by the window, sorry!
still standing there
```

This is a **livelock**: threads constantly react to each other and because of that get nowhere. *Symmetry* is to blame. Both execute the same algorithm at the same moment, so they for ever do the same thing.

In real code this is how the "optimistic" transfer from the last lesson behaves if you take the pause out of it: took the first lock, was refused the second, gave back the first, *immediately* took it again. The neighbour does the same in the same rhythm. Another common variant is a message queue: processing a "poison" message fails, it is put back at the head of the queue, taken again, fails again, and so on without end.

Network engineers have long known the cure. When two computers on early Ethernet began to talk at the same time, both fell silent for a *random* time. Randomness breaks the symmetry:

```java run
Random random = new Random(45);
boolean olya = true;
boolean petro = true;
int turn = 1;
while (olya == petro) {
    boolean olyaMoves = random.nextBoolean();
    boolean petroMoves = random.nextBoolean();
    System.out.println(turn++ + ": Olia " + (olyaMoves ? "moves" : "waits")
            + ", Petro " + (petroMoves ? "moves" : "waits"));
    if (olyaMoves) olya = !olya;
    if (petroMoves) petro = !petro;
}
System.out.println("they got past");
```
```output
1: Olia moves, Petro moves
2: Olia moves, Petro moves
3: Olia waits, Petro waits
4: Olia moves, Petro moves
5: Olia waits, Petro moves
they got past
```

The seed 45 was picked on purpose to make the scene longer; usually it is all over in a tick or two. On every tick there is a 1/2 chance that they act differently. The probability of standing there for ten ticks is less than one in a thousand.

Usually *growth* is added to randomness: after every failure the upper limit of the pause doubles. This is **exponential backoff**. If there are two rivals, they will part quickly. If there are a thousand, the pauses will grow by themselves until everybody fits in. Apps repeat failed requests to a server in the same way.

:::quiz
After a failure two threads wait exactly 10 ms and try again. Why is this worse than a random pause of 1 to 10 ms, even though the second is shorter on average?
- [x] An identical pause preserves the synchrony: if they collided once, they will collide again in 10 ms
- [ ] 10 ms is too little, the scheduler will not have time to switch contexts
- [ ] A random pause is longer, so there is less contention
- [ ] A fixed pause holds the monitor, a random one does not
! The problem is not the length but the symmetry. Identical pauses move the collision in time but do not remove it. `sleep` does not release monitors in either variant, so by then you have to have given them up yourself.
:::

## Starvation: everyone eats except one

**Starvation** is when the program as a whole moves forward but some thread never manages to get the resource. A lock in Java, unlike a queue at the doctor's, *does not promise* any order. When a monitor is released, it may be snatched by a thread that has just come running rather than by the one that has waited longest. What is more, whoever gave up the lock has the best chance of taking it again: it is already on a core, while the others still have to be woken.

`ReentrantLock` lets us compare. Its constructor accepts a fairness flag: with `true` the lock goes to whoever has waited longest. Let four greedy threads compete for a lock for 200 ms, holding it for a fraction of a millisecond:

```java run jvm
import java.util.Arrays;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static volatile boolean running;

    static int[] compete(ReentrantLock lock) throws InterruptedException {
        int[] turns = new int[4];
        Thread[] threads = new Thread[4];
        running = true;
        for (int i = 0; i < 4; i++) {
            int id = i;
            threads[i] = new Thread(() -> {
                while (running) {
                    lock.lock();
                    try {
                        turns[id]++;
                        LockSupport.parkNanos(200_000);   // 0.2 ms
                    } finally {
                        lock.unlock();
                    }
                }
            });
            threads[i].start();
        }
        Thread.sleep(200);
        running = false;
        for (Thread thread : threads) thread.join();
        return turns;
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("ordinary: "
                + Arrays.toString(compete(new ReentrantLock())));
        System.out.println("fair:     "
                + Arrays.toString(compete(new ReentrantLock(true))));
    }
}
```
```output any
ordinary: [682, 1, 1, 1]
fair:     [161, 160, 160, 160]
```

One thread owns the ordinary lock almost all the time, while the other three got a single turn each, and only at the very end. So why is fairness not switched on always? Because it is expensive. Every handover of the lock means waking a sleeping thread and waiting until it gets onto a core. All that time the lock *stands idle*. An unfair lock is given to whoever is already running, and the total amount of work done may be several times greater. In most programs short-lived unfairness goes unnoticed, because threads do not ask for the lock incessantly.

Starvation has other sources too. A thread with a low priority, on a device where priorities have an effect, may wait for a core for a very long time. A lock that someone holds for minutes dooms the rest. And in a pool of four threads, four long tasks prevent a fifth from starting, however short it may be.

> [!TIP]
> The best protection from starvation is not a fair lock but a *short critical section*. When a lock is held for microseconds, a queue simply has no time to form.

## A deadlock without a single lock

Recall the pool: a few threads that take tasks from a queue. Let a task, while it is running, give the pool *one more* and wait for its result. The pool has one thread:

```java run jvm
public class Main {
    public static void main(String[] args) throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(1);
        var outer = pool.submit(() -> {
            var inner = pool.submit(() -> "the chapter is ready");
            try {
                return inner.get(200,
                        java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                return "nobody ever started writing the chapter";
            }
        });
        System.out.println(outer.get());
        pool.shutdown();
    }
}
```
```output
nobody ever started writing the chapter
```

The only thread is waiting for a task that is queuing *for that very thread*. Without the time limit it would wait for ever. This is a **thread pool deadlock**. All four of Coffman's conditions hold, only here the resource is not a lock but the thread itself.

A pool of ten threads changes nothing, it only postpones things: it is enough for ten outer tasks to begin at the same time. On a developer's computer there are two of them, on a server on Black Friday there are ten. The rule: *a pool's task must not block waiting for another task of the same pool*. Give the inner tasks a different pool, or build a chain without waiting, as in `CompletableFuture`. With virtual threads this trouble disappears, because there is no limited number of workers there.

:::quiz
An app has hung. The dump: all 8 threads of a pool are in the state `WAITING` in `FutureTask.get`, there are no `BLOCKED` lines, and `jstack` reports no deadlock. What is most likely?
- [ ] A livelock: the threads are working, but without a result
- [ ] Starvation because of priorities
- [x] A deadlock in the pool: all the workers are waiting for tasks that nobody is there to run
- [ ] A data race in the task queue
! In a livelock the threads would be `RUNNABLE` or asleep briefly. Here all eight stand waiting for the results of tasks, and those are lying in the queue of the same pool. `jstack` looks for rings among locks that have an owner, while `get` waits for an event, so the tool stays silent.
:::

## The crush: a lock but no speed-up

The program is correct, its liveness is fine, and yet eight threads work no faster than one. The likely reason is **lock contention**: everyone spends most of the time queuing at the same door. Let us count a million ones in two ways:

```java run jvm
public class Main {
    static final Object lock = new Object();
    static long total;

    static void crowded() {                      // a lock on every step
        for (int i = 0; i < 250_000; i++) {
            synchronized (lock) { total++; }
        }
    }

    static void calm() {                         // a lock just once
        long mine = 0;
        for (int i = 0; i < 250_000; i++) mine++;
        synchronized (lock) { total += mine; }
    }

    static void measure(String name, Runnable task)
            throws InterruptedException {
        total = 0;
        long start = System.nanoTime();
        Thread[] threads = new Thread[4];
        for (int i = 0; i < 4; i++) {
            threads[i] = new Thread(task);
            threads[i].start();
        }
        for (Thread thread : threads) thread.join();
        long micros = (System.nanoTime() - start) / 1000;
        System.out.println(name + ": " + total + " in " + micros + " µs");
    }

    public static void main(String[] args) throws InterruptedException {
        measure("crowded", Main::crowded);
        measure("calm   ", Main::calm);
    }
}
```
```output any
crowded: 1000000 in 46790 µs
calm   : 1000000 in 3233 µs
```

The answer is the same, the time differs by an order of magnitude or more. There are three ways to fight contention:

- take the lock *less often*: accumulate on your own, as here;
- hold it for *less time*: move slow work outside;
- *split* it: instead of one lock for a whole table, have one for each bucket, as `ConcurrentHashMap` does.

Always begin with measurements. A lock that nobody fights over is almost free, and it would be a pity to waste ingenuity on it.

## Priority inversion, or a failure on Mars

On 4 July 1997 the Mars Pathfinder spacecraft landed on Mars and began sending pictures, and a few days later it took to rebooting itself. Each time part of the data was lost. Engineers on Earth reproduced the failure on a copy of the craft and found a surprisingly earthly cause.

On board there was one core, and tasks of three levels of importance. The *low* one collected weather data and occasionally took a lock on a shared bus. The *high* one managed that bus and needed the same lock. The *middle* one was responsible for communications; it did not need the lock, but it computed for a long time. Then this happened: the low one took the lock. The high one woke up and began to wait. The middle one woke up and, being more important than the low one, *preempted* it. The low one cannot finish and give back the lock, the high one waits for the low one, which in effect means for the middle one. The most important task stands still because of an unimportant one. A watchdog timer noticed that the main task was silent and restarted the system.

This is **priority inversion**. Let us model it on a single core, along with its cure, **priority inheritance**: while someone important is waiting for a lock, its owner temporarily works with the priority of the one who is waiting.

```java run
public class Main {
    static String simulate(boolean inherit) {
        int low = 3, middle = 5, high = 1;    // ticks of work to do
        StringBuilder timeline = new StringBuilder();
        for (int tick = 0; low + middle + high > 0; tick++) {
            boolean awake = tick >= 1;        // the rest wake up later
            boolean lockHeld = low > 0;       // the low one has the lock
            boolean highWaits = awake && high > 0 && lockHeld;

            if (awake && high > 0 && !lockHeld) {
                high--;
                timeline.append('H');
            } else if (highWaits && inherit) {
                low--;                        // low works "for high"
                timeline.append('l');
            } else if (awake && middle > 0) {
                middle--;
                timeline.append('m');
            } else {
                low--;
                timeline.append('l');
            }
        }
        return timeline.toString();
    }

    public static void main(String[] args) {
        System.out.println("without inheritance: " + simulate(false));
        System.out.println("with inheritance:    " + simulate(true));
    }
}
```
```output
without inheritance: lmmmmmllH
with inheritance:    lllHmmmmm
```

In the first line the high one (`H`) waits until the middle one finishes all its work. In the second it gets the lock as soon as the low one releases it. The cure was already on board: the mutex of the VxWorks operating system had the necessary option, it was simply switched off. The engineers sent a fix to Mars, and the reboots stopped.

> [!NOTE]
> In Java on an ordinary computer such a picture is unlikely: there are many cores, and priorities have hardly any effect. Yet the lesson is general: every lock ties together the fates of all who take it. If Android's main thread is waiting for a lock held by a background task with a low priority, the screen will freeze for exactly the same reason as Pathfinder did.

## How to recognise the illness

| Illness | Processor | States in the dump | Cure |
|---|---|---|---|
| deadlock | idle | `BLOCKED` in a ring | lock ordering, `tryLock` |
| pool deadlock | idle | all workers `WAITING` | separate pools, no `get()` inside |
| lost wakeup | idle | `WAITING` in `wait` | a condition in `while`, `notifyAll` |
| livelock | busy | `RUNNABLE`, the same stacks | random backoff |
| starvation | busy | the same one is always waiting | shorter sections, a fair lock |
| contention | partly busy | many `BLOCKED` on one lock | less often, shorter, split |
| race | any | nothing suspicious | immutability, confinement, a lock |

## A list of questions for your code

Before you release multithreaded code, go through this list. It is shorter than a night of debugging:

1. Which data is shared and mutable? Can it be made immutable or handed to a single thread?
2. Which lock protects each shared field? Is it taken everywhere, including for reading?
3. Which fields are tied by a rule? Do they change in one critical section?
4. Does anyone hold two locks at the same time? In what order, and where is that written down?
5. Is foreign code, the network, a disk or sleep invoked under a lock?
6. Does every wait stand in a `while`, have a time limit and react to interruption?
7. Who will stop each thread you started, and when?
8. What happens if a thread dies from an exception? Who will find out?

:::exercise Exponential backoff
Write a method `limit(int attempt)` that returns the upper limit of the pause in milliseconds for the attempt numbered `attempt` (from zero): 10 for the zeroth, then twice as much each time, but never more than 500.

The method must work correctly for *any* non-negative attempt, even the sixty-fourth. A trap from the chapter on bitwise operations lurks here: the naive `10L << attempt` gives nonsense for large shifts. `main` prints six limits; you do not need to change it.

@hint `10L << attempt` is 10 · 2ᵃ, and up to attempt 6 all is well: 640 is already more than 500.
@hint A shift of a `long` is taken modulo 64: `10L << 64` equals 10. And `10L << 62` becomes negative.
@hint So for `attempt >= 6` return 500 straight away, and shift only for smaller ones.

```java starter
public class Main {
    static final long BASE = 10;
    static final long CAP = 500;

    static long limit(int attempt) {
        return Math.min(CAP, BASE << attempt);   // TODO: not for all!
    }

    public static void main(String[] args) {
        for (int attempt : new int[]{0, 1, 5, 6, 62, 64}) {
            System.out.println(attempt + ": " + limit(attempt));
        }
    }
}
```
```java solution
public class Main {
    static final long BASE = 10;
    static final long CAP = 500;

    static long limit(int attempt) {
        if (attempt >= 6) return CAP;        // 10 · 2^6 = 640 > 500
        return Math.min(CAP, BASE << attempt);
    }

    public static void main(String[] args) {
        for (int attempt : new int[]{0, 1, 5, 6, 62, 64}) {
            System.out.println(attempt + ": " + limit(attempt));
        }
    }
}
```
```output
0: 10
1: 20
5: 320
6: 500
62: 500
64: 500
```
:::

## Summary

- Liveness is the ability to move forward. A deadlock loses it by falling asleep, a livelock by working without a break.
- Livelock feeds on symmetry, so it is cured by a random and ever longer backoff.
- Starvation arises when a lock or a core goes to others every time. Short sections help, and as a last resort a fair lock.
- A pool's task that waits for another task of the same pool can hang without a single `synchronized`.
- A lock under heavy contention makes a program sequential: take it less often, hold it for less time, split it.

You have been through the hardest part of multithreading: you know what can go wrong and why. It gets more pleasant from here. In the next chapter we unpack `java.util.concurrent`, a chest of ready-made locks, atomic numbers, latches and queues, in which most of these traps have already been disarmed.
