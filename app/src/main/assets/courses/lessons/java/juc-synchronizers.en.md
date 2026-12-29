# Semaphore, CountDownLatch, CyclicBarrier, Phaser

A lock answers the question "who is inside right now?" But threads often need to agree on something else. No more than three downloads at a time. Start when everybody is ready. Go no further until the last one arrives. All this can be put together from `wait` and `notifyAll`, as we did with the buffer, risking a lost signal every time. Or you can take something ready-made: the package has five small classes known as **synchronizers**. Each models one situation from life, and the hardest part is recognising yours.

## Semaphore: a car park with N spaces

A semaphore keeps a count of **permits**. `acquire()` takes one, and waits if there are none. `release()` gives it back. Exactly like the display outside an underground car park.

Let us check that the limit really works. Ten threads want to "download", and there are three permits. Each signs in at the entrance and out at the exit, and we remember the largest number present at once:

```java run jvm
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final Semaphore slots = new Semaphore(3);
    static final AtomicInteger inside = new AtomicInteger();
    static final AtomicInteger peak = new AtomicInteger();
    static final AtomicInteger done = new AtomicInteger();

    static void download() throws InterruptedException {
        slots.acquire();
        try {
            int now = inside.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            Thread.sleep(20);               // pretend to work
            inside.decrementAndGet();
            done.incrementAndGet();
        } finally {
            slots.release();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = new Thread[10];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                try {
                    download();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("downloaded: " + done);
        System.out.println("at most three at once: " + (peak.get() <= 3));
        System.out.println("free permits: " + slots.availablePermits());
    }
}
```
```output
downloaded: 10
at most three at once: true
free permits: 3
```

Like a lock, a semaphore demands a `finally`. A permit that was never returned is a space occupied by a ghost: after three such exceptions the car park closes for good.

The waiting methods are familiar: `tryAcquire()` does not wait, `tryAcquire(time, unit)` waits for a limited time, `acquire(5)` takes five at once, and a second constructor argument switches on fairness.

> [!WARNING]
> A semaphore does not remember who took a permit. Another thread may return it, and a superfluous `release()` simply *increases* the total: a car park for three becomes a car park for four, and nobody complains. For the same reason `new Semaphore(1)` resembles a lock but is not reentrant: a second `acquire()` by the same thread hangs.

Where is this needed in practice? Wherever a resource outside the program is limited: database connections, simultaneous requests to somebody else's server, heavy disk operations. A semaphore is especially useful with virtual threads: you can spawn thousands of them, but the database will still cope with only twenty.

## CountDownLatch: counting down

A latch is created with a number. `countDown()` decreases it, `await()` waits until it reaches zero. After zero the door is open for ever.

The classic use is two latches together, as at a race. The starting pistol holds everyone back until the last runner is ready, and the finish latch lets the referee wait for them all:

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        int runners = 5;
        CountDownLatch ready = new CountDownLatch(runners);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(runners);
        AtomicInteger falseStarts = new AtomicInteger();
        boolean[] fired = new boolean[1];

        for (int i = 0; i < runners; i++) {
            new Thread(() -> {
                try {
                    ready.countDown();          // I am on the line
                    start.await();              // waiting for the shot
                    if (!fired[0]) falseStarts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    finish.countDown();
                }
            }).start();
        }

        ready.await();
        System.out.println("everyone on the line");
        fired[0] = true;
        start.countDown();
        finish.await();
        System.out.println("everyone finished, false starts: " + falseStarts);
    }
}
```
```output
everyone on the line
everyone finished, false starts: 0
```

Why have a starting latch if you can just call `start()` in a loop? Because creating a thread takes noticeable time, and the first could finish before the fifth was even born. With the latch all five threads already exist and are waiting, so they take off almost simultaneously. This is exactly how tests for race conditions are written.

Note that `fired` is an ordinary array, yet the runners reliably see `true`. Actions before `countDown()` happen-before the return from `await()` in another thread. All synchronizers give such a guarantee: they do not merely "wait", they pass visibility on.

> [!TIP]
> Put `countDown()` in a `finally`. If a thread dies of an exception without decreasing the count, whoever is waiting will wait for ever. And `await(5, TimeUnit.SECONDS)` is almost always better: it returns `false` if the time runs out.

A latch is for one use only. The count cannot be reset. For repetition there is the barrier.

## CyclicBarrier: meeting at the tent

A group of hikers walks from camp to camp. Those who arrive early wait for the rest, and then they all set off together. And so on every day. A **barrier** counts those who have arrived: when the required number is there, it releases everybody and *winds itself up again*, hence the word "cyclic".

The second constructor argument is an action carried out by the last to arrive, *while the others are still standing there*. It is the ideal place to put the parts of the work together:

```java run jvm
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        int workers = 3;
        int[] partial = new int[workers];
        int[] day = {1};

        CyclicBarrier camp = new CyclicBarrier(workers, () -> {
            int total = 0;
            for (int km : partial) total += km;
            System.out.println("day " + day[0]++ + ": " + total + " km in total");
        });

        Thread[] threads = new Thread[workers];
        for (int t = 0; t < workers; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                try {
                    for (int d = 1; d <= 3; d++) {
                        partial[id] = (id + 1) * d;     // our own part
                        camp.await();                   // wait for the rest
                    }
                } catch (InterruptedException | BrokenBarrierException e) {
                    System.out.println("trip ruined: " + e);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```output
day 1: 6 km in total
day 2: 12 km in total
day 3: 18 km in total
```

Three threads worked in parallel, and still the output is strictly ordered: a barrier stands between the days. Many step-by-step computations are organised like this: a physics simulation, image processing in several passes, the Game of Life.

```text
thread 1 ██░░░│██████│███░░│
thread 2 █████│██░░░░│█████│     ██ working
thread 3 ███░░│████░░│██░░░│     ░░ waiting
              ↑      ↑     ↑      barriers
```

### When somebody does not turn up

What should the others do if one hiker breaks a leg? They cannot wait for ever. A barrier works on the principle of "all or none": as soon as one participant is interrupted, times out, or the shared action throws an exception, the barrier **breaks**, and everyone who was waiting gets a `BrokenBarrierException`.

```java run jvm
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(3);   // the third won't come
        String[] fate = new String[1];

        Thread patient = new Thread(() -> {
            try {
                barrier.await();
                fate[0] = "got through";
            } catch (BrokenBarrierException e) {
                fate[0] = "barrier broken";
            } catch (InterruptedException e) {
                fate[0] = "interrupted";
            }
        });
        patient.start();
        while (barrier.getNumberWaiting() == 0) Thread.sleep(5);

        try {
            barrier.await(50, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | BrokenBarrierException e) {
            System.out.println("main:    " + e.getClass().getSimpleName());
        }
        patient.join();
        System.out.println("patient: " + fate[0]);
        System.out.println("broken:  " + barrier.isBroken());
        barrier.reset();
        System.out.println("after reset: " + barrier.isBroken());
    }
}
```
```output
main:    TimeoutException
patient: barrier broken
broken:  true
after reset: false
```

The patient thread did nothing wrong and set no timeout, yet it too learned of the failure at once. That is by design: working step by step makes no sense with a participant missing.

:::quiz
What is the fundamental difference between `CyclicBarrier` and `CountDownLatch`?
- [ ] A barrier is faster because it does not use a queue
- [ ] A latch supports a timeout and a barrier does not
- [x] At a barrier the participants themselves wait for one another, while a latch can be counted down by some threads and awaited by others
- [ ] A barrier works only with an even number of threads
! A barrier's `await()` does two things: it announces "I am here" and waits for the rest. A latch splits this into `countDown()` and `await()`, so it suits "the main thread waits for the workers". Besides, a barrier can be reused. Both have timeouts.
:::

## Phaser: participants come and go

A barrier's number of participants is fixed once and for all. But what if one of the hikers is going for only two days? A `Phaser` (from the word "phase") lets you register and leave on the move:

- `register()`: I am joining the trip;
- `arriveAndAwaitAdvance()`: I have arrived and am waiting for the rest;
- `arriveAndDeregister()`: I have arrived and am going no further.

By overriding `onAdvance` you can act on the boundary between phases. If the method returns `true`, the phaser is terminated.

```java run jvm
import java.util.concurrent.Phaser;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        Phaser trip = new Phaser(3) {
            @Override
            protected boolean onAdvance(int phase, int stillHere) {
                System.out.println("day " + (phase + 1)
                        + " done, going on: " + stillHere);
                return stillHere == 0;
            }
        };

        int[] days = {1, 2, 4};             // who goes for how long
        Thread[] threads = new Thread[days.length];
        for (int t = 0; t < days.length; t++) {
            int mine = days[t];
            threads[t] = new Thread(() -> {
                for (int d = 1; d < mine; d++) trip.arriveAndAwaitAdvance();
                trip.arriveAndDeregister();
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("trip over: " + trip.isTerminated());
    }
}
```
```output
day 1 done, going on: 2
day 2 done, going on: 1
day 3 done, going on: 1
day 4 done, going on: 0
trip over: true
```

A `Phaser` can do everything a latch and a barrier can, and a little more, but it is harder to read. Use it when the number of participants really does vary.

> [!NOTE]
> `arriveAndAwaitAdvance()` does not throw `InterruptedException`: it ignores interruption. If the waiting has to be interruptible, there is `awaitAdvanceInterruptibly(phase)`, which also comes with a timeout.

## Exchanger: a swap on the bridge

The least known of the five, but a neat one. Two threads meet at an exchange point, each gives away its own item and receives the other's. Whoever comes first waits for a partner.

```java run jvm
import java.util.concurrent.Exchanger;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        Exchanger<String> bridge = new Exchanger<>();
        String[] got = new String[1];

        Thread baker = new Thread(() -> {
            try {
                got[0] = bridge.exchange("bread");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        baker.start();
        String mine = bridge.exchange("cheese");
        baker.join();
        System.out.println("the baker got " + got[0]);
        System.out.println("the cheesemaker got " + mine);
    }
}
```
```output
the baker got cheese
the cheesemaker got bread
```

A practical case is a pair of buffers. One thread fills its own, the other empties its own, and when both are ready they swap. No copying, and no new arrays created.

## How to choose

| Situation | Tool |
|---|---|
| No more than N at a time | `Semaphore` |
| One waits until N jobs are finished | `CountDownLatch` |
| N threads wait for a common start | `CountDownLatch(1)` |
| Equal participants, repeating steps | `CyclicBarrier` |
| The same, but the group changes | `Phaser` |
| Two swap data | `Exchanger` |
| Passing tasks rather than signals | a queue, coming up soon |

To remember the difference, ask *who* waits and *how many times*. If one thread or some outsiders wait, once, it is a latch. If everyone waits for everyone, every time, it is a barrier.

:::quiz
At start-up an application loads its settings, fonts and database in parallel, and the main thread shows the screen when everything is ready. What fits best?
- [ ] `Semaphore(3)`, because there are three jobs
- [x] `CountDownLatch(3)`
- [ ] `CyclicBarrier(3)` for the three loaders
- [ ] `Exchanger`
! The main thread waits for three one-off jobs to finish: that is precisely a latch. A semaphore would limit the number of simultaneous loads but say nothing about their completion. A barrier for three would hold the loaders themselves up beside one another, and the main thread would never hear of it.
:::

:::exercise A cellular automaton on a barrier
A row of 15 cells lives by this rule: a new cell is alive if **exactly one** of its two neighbours is alive (beyond the edge everyone is dead). Three threads compute 5 cells each. At each step they fill `next`, and the barrier action copies `next` into `now` and prints the row: `#` for a living cell, `.` for a dead one.

The initial row and the barrier action are already there. Complete the thread's loop: 6 generations, in each of which it computes its own cells with the method `rule(i)` and waits for the others at the barrier.

@hint Thread `id` is responsible for the cells from `id * 5` to `id * 5 + 4` inclusive.
@hint After computing its own part, `barrier.await()`, inside the loop over generations.

```java starter jvm
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;

public class Main {
    static final int SIZE = 15;
    static final boolean[] now = new boolean[SIZE];
    static final boolean[] next = new boolean[SIZE];
    static final CyclicBarrier barrier = new CyclicBarrier(3, () -> step());

    static void step() {
        System.arraycopy(next, 0, now, 0, SIZE);
        show();
    }

    static void show() {
        StringBuilder row = new StringBuilder();
        for (boolean alive : now) row.append(alive ? '#' : '.');
        System.out.println(row);
    }

    static boolean rule(int i) {
        boolean left = i > 0 && now[i - 1];
        boolean right = i < SIZE - 1 && now[i + 1];
        return left ^ right;
    }

    static void live(int id) throws InterruptedException, BrokenBarrierException {
        // TODO: 6 generations: compute our 5 cells, wait at the barrier
    }

    public static void main(String[] args) throws InterruptedException {
        now[7] = true;
        show();
        Thread[] threads = new Thread[3];
        for (int t = 0; t < 3; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                try {
                    live(id);
                } catch (InterruptedException | BrokenBarrierException e) {
                    System.out.println("failed: " + e);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```java solution jvm
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;

public class Main {
    static final int SIZE = 15;
    static final boolean[] now = new boolean[SIZE];
    static final boolean[] next = new boolean[SIZE];
    static final CyclicBarrier barrier = new CyclicBarrier(3, () -> step());

    static void step() {
        System.arraycopy(next, 0, now, 0, SIZE);
        show();
    }

    static void show() {
        StringBuilder row = new StringBuilder();
        for (boolean alive : now) row.append(alive ? '#' : '.');
        System.out.println(row);
    }

    static boolean rule(int i) {
        boolean left = i > 0 && now[i - 1];
        boolean right = i < SIZE - 1 && now[i + 1];
        return left ^ right;
    }

    static void live(int id) throws InterruptedException, BrokenBarrierException {
        for (int generation = 0; generation < 6; generation++) {
            for (int i = id * 5; i < id * 5 + 5; i++) next[i] = rule(i);
            barrier.await();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        now[7] = true;
        show();
        Thread[] threads = new Thread[3];
        for (int t = 0; t < 3; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                try {
                    live(id);
                } catch (InterruptedException | BrokenBarrierException e) {
                    System.out.println("failed: " + e);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```output
.......#.......
......#.#......
.....#...#.....
....#.#.#.#....
...#.......#...
..#.#.....#.#..
.#...#...#...#.
```
:::

## Summary

- A `Semaphore` hands out a limited number of permits. It knows no owners, so a superfluous `release()` is a silent bug.
- A `CountDownLatch` is for one use: N events, after which the door is open for ever.
- A `CyclicBarrier` gathers equal participants step by step and has a shared action between the steps. One failure breaks the barrier for all.
- A `Phaser` is a barrier with a changing group, an `Exchanger` is a swap between two.
- All of them not only hold threads back but also give happens-before between those who signalled and those who waited.

We have mastered signals. It is time to look at collections that several threads can work with at once, without any external lock.
