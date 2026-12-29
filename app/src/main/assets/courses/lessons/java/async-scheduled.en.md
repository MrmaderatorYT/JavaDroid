# Scheduling: ScheduledExecutorService

Save the draft every thirty seconds. Ask the server again in two seconds if it did not answer. Clear stale entries out of the cache once an hour. All these are tasks for "not now, later", and the first attempt usually looks like this:

```java
new Thread(() -> {
    while (true) {
        saveDraft();
        try {
            Thread.sleep(30_000);
        } catch (InterruptedException e) {
            return;
        }
    }
}).start();
```

It works, but each such job takes a whole thread that sleeps almost all the time. Ten jobs, ten threads. Cancelling one of them or finding out whether it has failed is not easy. And if `saveDraft()` takes five seconds, the interval is really thirty-five.

`ScheduledExecutorService` solves this with a single pool. One or two threads serve hundreds of scheduled jobs, because at any given moment most of them are simply waiting in a queue.

## Once, but later

```java run jvm
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    public static void main(String[] args) throws Exception {
        try (ScheduledExecutorService clock =
                     Executors.newScheduledThreadPool(1)) {
            clock.schedule(() -> System.out.println("third"),
                    200, TimeUnit.MILLISECONDS);
            clock.schedule(() -> System.out.println("second"),
                    100, TimeUnit.MILLISECONDS);
            System.out.println("first: scheduled");

            ScheduledFuture<Integer> answer =
                    clock.schedule(() -> 6 * 7, 300, TimeUnit.MILLISECONDS);
            System.out.println("the answer is " + answer.get());
        }
    }
}
```
```output
first: scheduled
second
third
the answer is 42
```

The order of execution was determined by time, not by the sequence of calls. Inside is a queue ordered by start time: the same idea as in `DelayQueue` from the lesson on queues. A thread takes the nearest job and sleeps exactly until its time comes.

`schedule` returns a `ScheduledFuture`, an ordinary `Future` that can also tell you, through `getDelay`, how much time is left.

> [!NOTE]
> A delay means "no earlier than", not "exactly at". The thread may have been busy with an earlier job, or the system scheduler may have given it the processor late. An ordinary JVM is no good for playing music or controlling an engine.

## Again and again: two different kinds of "every 10 seconds"

There are two periodic methods, and the difference between them deserves a picture of its own. Let the period be 10 seconds and the work take 4.

```text
scheduleAtFixedRate(…, 0, 10): step from start to start
0         10        20        30
████──────████──────████──────████

scheduleWithFixedDelay(…, 0, 10): pause from end to start
0             14            28
████──────────████──────────████
    └── 10 ──┘    └── 10 ──┘
```

**`scheduleAtFixedRate`** keeps the rhythm: runs fall at 0, 10, 20, 30, however long the work takes. This suits a clock, a measurement every second, the frames of an animation.

**`scheduleWithFixedDelay`** keeps the pause: exactly 10 seconds pass after the work is finished. This suits polling a server and cleaning a cache, where it matters to give the system a breather.

Let us measure the distance between runs on a real pool. The period is 60 ms, the work takes 30 ms:

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class Main {
    static long averageStep(boolean fixedRate) throws InterruptedException {
        CountDownLatch runs = new CountDownLatch(5);
        long[] started = new long[2];           // first and last run
        Runnable job = () -> {
            if (runs.getCount() == 0) return;
            if (runs.getCount() == 5) started[0] = System.nanoTime();
            started[1] = System.nanoTime();
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                return;
            }
            runs.countDown();
        };
        ScheduledExecutorService clock = Executors.newScheduledThreadPool(1);
        if (fixedRate) {
            clock.scheduleAtFixedRate(job, 0, 60, TimeUnit.MILLISECONDS);
        } else {
            clock.scheduleWithFixedDelay(job, 0, 60, TimeUnit.MILLISECONDS);
        }
        runs.await();
        clock.shutdownNow();
        return (started[1] - started[0]) / 4 / 1_000_000;
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("fixedRate:  " + averageStep(true) + " ms");
        System.out.println("fixedDelay: " + averageStep(false) + " ms");
    }
}
```
```output any
fixedRate:  60 ms
fixedDelay: 92 ms
```

### And if the work is longer than the period?

Suppose `scheduleAtFixedRate` has a step of 10 seconds, but the work unexpectedly took 25. There will not be two simultaneous runs of one job: that is guaranteed. Instead, the missed runs will follow **one after another without a pause** until the pool has caught up with the schedule.

```text
schedule: 0     10    20    30    40
work:     ███████████████▌▌ ▌     ▌
          0              ↑ runs "10" and "20" back to back
```

This can be unpleasant. A process was suspended for an hour (by a debugger, or by a system that "freezes" background applications) and then released, and a once-a-minute job runs sixty times in a row. (Android has softened this: in apps targeting Android 16 or later, at most one missed run is made up after such a freeze.) If you do not need to catch up on missed runs, use `scheduleWithFixedDelay`.

:::quiz
Every 5 seconds you need to ask a server whether there is any news. The server sometimes takes 20 seconds to answer. Which method do you choose?
- [ ] `scheduleAtFixedRate`: its period is more precise
- [x] `scheduleWithFixedDelay`: after a slow answer the server will still get a pause
- [ ] `schedule` in a loop with `sleep`
- [ ] It does not matter, requests never overlap anyway
! Requests indeed do not overlap in either case. But after a 20-second answer `scheduleAtFixedRate` will at once send several requests in a row to catch up with the schedule, that is, it will finish off a server that is already unwell.
:::

## The silent death of a periodic job

Here is a trap that almost everybody falls into. The job worked for a week and then stopped. No messages of any kind.

```java run jvm
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static int tick = 0;

    public static void main(String[] args) throws InterruptedException {
        ScheduledExecutorService clock = Executors.newScheduledThreadPool(1);
        ScheduledFuture<?> job = clock.scheduleAtFixedRate(() -> {
            tick++;
            System.out.println("run " + tick);
            if (tick == 3) throw new IllegalStateException("disk full");
        }, 0, 10, TimeUnit.MILLISECONDS);

        Thread.sleep(200);                  // time for many more runs
        try {
            job.get();
        } catch (ExecutionException e) {
            System.out.println("cause: " + e.getCause().getMessage());
        }
        System.out.println("runs in total: " + tick);
        clock.shutdown();
    }
}
```
```output
run 1
run 2
run 3
cause: disk full
runs in total: 3
```

The documentation says so plainly: if a run ends with an exception, the following ones are suppressed. The exception meanwhile sits in the `ScheduledFuture`, on which nobody usually calls `get()`, because a periodic job normally never finishes.

> [!WARNING]
> Always wrap the body of a periodic job in `try { … } catch (RuntimeException e) { log(e); }`. This is precisely the kind of boundary where catching broadly is right: one failed run must not cancel all the following ones.

## Cancelling and closing

`cancel(false)` on a `ScheduledFuture` takes the job off the schedule, letting the current run finish. `cancel(true)` interrupts that run as well.

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        AtomicInteger beats = new AtomicInteger();
        CountDownLatch three = new CountDownLatch(3);
        try (ScheduledExecutorService clock =
                     Executors.newScheduledThreadPool(1)) {
            ScheduledFuture<?> heartbeat = clock.scheduleAtFixedRate(() -> {
                beats.incrementAndGet();
                three.countDown();
            }, 0, 10, TimeUnit.MILLISECONDS);

            three.await();
            heartbeat.cancel(false);
            System.out.println("at least 3 beats: " + (beats.get() >= 3));
            System.out.println("cancelled: " + heartbeat.isCancelled());

            clock.schedule(() -> System.out.println("the last letter"),
                    50, TimeUnit.MILLISECONDS);
        }
        System.out.println("closed");
    }
}
```
```output
at least 3 beats: true
cancelled: true
the last letter
closed
```

"The last letter" was printed after the closing had already begun. By default `shutdown()` (and `close()` calls it) cancels *periodic* jobs but **waits for delayed one-off ones**. If somebody has scheduled a job for an hour from now, `close()` will wait an hour. You can change this behaviour with the method `setExecuteExistingDelayedTasksAfterShutdownPolicy(false)` of the class `ScheduledThreadPoolExecutor`, or close everything with `shutdownNow()`.

## Not only even intervals

A job can schedule its own next run. That opens the way to any schedule, for example **exponential backoff**: a failure, a pause, another try, with the pause doubling each time so as not to finish off a server that is trying to get back on its feet.

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class Main {
    static final ScheduledExecutorService clock =
            Executors.newScheduledThreadPool(1);
    static final CompletableFuture<String> result = new CompletableFuture<>();

    static String askServer(int attempt) {
        if (attempt < 4) throw new IllegalStateException("no answer");
        return "hello";
    }

    static void attempt(int number, long pause) {
        try {
            result.complete(askServer(number));
        } catch (IllegalStateException e) {
            System.out.println("attempt " + number + ": " + e.getMessage()
                    + ", pause " + pause + " ms");
            clock.schedule(() -> attempt(number + 1, pause * 2),
                    pause, TimeUnit.MILLISECONDS);
        }
    }

    public static void main(String[] args) throws Exception {
        clock.execute(() -> attempt(1, 10));
        System.out.println("reply: " + result.get());
        clock.shutdown();
    }
}
```
```output
attempt 1: no answer, pause 10 ms
attempt 2: no answer, pause 20 ms
attempt 3: no answer, pause 40 ms
reply: hello
```

`CompletableFuture` serves here as a blank receipt that is filled in by hand; more about it in the lesson after next. Something else is worth noticing: between the attempts **no thread is asleep**. During the pause there is only an entry in a queue. "Every day at 9:00" is scheduled in the same way: compute the interval to the next nine o'clock with `ZonedDateTime`, schedule a single run, and compute again after it. A plain "every 24 hours" will go wrong twice a year because of the switch to and from daylight saving time.

> [!DEEP]
> The implementation is called `ScheduledThreadPoolExecutor` and inherits from the `ThreadPoolExecutor` we already know. Its queue is unbounded, so the rule from the last lesson applies: only core threads work, as many as were specified, and the maximum affects nothing. If the pool has one thread and the first job ponders for a minute, the rest will wait. Time is measured with `System.nanoTime()`, so changing the clock does not affect the schedule. Cancelled jobs stay in the queue until their time comes; if you have many of them, switch on `setRemoveOnCancelPolicy(true)`.

### Why not Timer

In old code you come across `java.util.Timer`. It was replaced for three reasons: it has exactly one thread; an unhandled exception in one job kills the *whole* timer along with all the other jobs; and it relies on the system clock, which can be changed. There is no place for it in new code.

> [!NOTE]
> On Android in-process schedulers live only as long as the process does. When the screen goes dark, the system puts the device to sleep, the clock behind `System.nanoTime()` stops for the duration of deep sleep, and "every 5 minutes" turns into "some time later". For work that absolutely must happen there are `WorkManager` and `AlarmManager`.

:::quiz
Two jobs are scheduled in `newScheduledThreadPool(1)` with `scheduleAtFixedRate`: one updates a clock every second, the other spends 10 seconds computing statistics once a minute. What will the user see?
- [ ] The clock runs evenly, because the pool will grow to two threads
- [ ] The second job will never start
- [x] Once a minute the clock freezes for 10 seconds, and then several updates run in a row
- [ ] A `RejectedExecutionException` once a minute
! There is one thread, and while it computes statistics, there is nobody to update the clock. The pool does not grow, because its queue is unbounded. And `scheduleAtFixedRate` then catches up on what was missed. The cure is two threads in the pool, or handing the heavy work to another pool and leaving only the launching to the scheduler.
:::

## Debounce: wait until things calm down

A user types "ja", "jav", "java" into a search box. Searching after every letter is wasteful. We would like to wait for a pause: if nothing has changed for 300 ms, only then search. This technique is called **debounce**, after the protection of push buttons against contact bounce.

```text
keystrokes:  j a v a             j d k
             │ │ │ │             │ │ │
timer:       ┴─┴─┴─┴───✓ search  ┴─┴─┴───✓ search
                    "java"              "jdk"
```

The recipe consists of two actions: cancel what was scheduled before, schedule again. Implement it yourself.

:::exercise Do not rush to search
Complete the method `call` of the class `Debouncer`. Each call cancels the previously scheduled action, if it has not run yet, and schedules a new one in `delayMs` milliseconds. The method may be called from different threads.

The program imitates fast typing three times and prints only what was actually "searched for".

@hint `pending` is `null` at first: check it before `cancel(false)`.
@hint Store the new receipt in `pending`, or the next call will have nothing to cancel.
@hint The two steps "cancel and schedule" have to be indivisible, which is why the method is `synchronized`.

```java starter jvm
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static class Debouncer {
        private final ScheduledExecutorService clock;
        private final long delayMs;
        private ScheduledFuture<?> pending;

        Debouncer(ScheduledExecutorService clock, long delayMs) {
            this.clock = clock;
            this.delayMs = delayMs;
        }

        synchronized void call(Runnable action) {
            action.run();   // TODO: cancel the old one, schedule a new one
        }
    }

    public static void main(String[] args) throws InterruptedException {
        ScheduledExecutorService clock = Executors.newScheduledThreadPool(1);
        Debouncer search = new Debouncer(clock, 200);
        for (String word : new String[] {"java", "jdk", "jvm"}) {
            for (int end = 1; end <= word.length(); end++) {
                String typed = word.substring(0, end);
                search.call(() -> System.out.println("searching " + typed));
            }
            Thread.sleep(450);          // the user stops to think
        }
        clock.shutdown();
    }
}
```
```java solution jvm
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static class Debouncer {
        private final ScheduledExecutorService clock;
        private final long delayMs;
        private ScheduledFuture<?> pending;

        Debouncer(ScheduledExecutorService clock, long delayMs) {
            this.clock = clock;
            this.delayMs = delayMs;
        }

        synchronized void call(Runnable action) {
            if (pending != null) pending.cancel(false);
            pending = clock.schedule(action, delayMs, TimeUnit.MILLISECONDS);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        ScheduledExecutorService clock = Executors.newScheduledThreadPool(1);
        Debouncer search = new Debouncer(clock, 200);
        for (String word : new String[] {"java", "jdk", "jvm"}) {
            for (int end = 1; end <= word.length(); end++) {
                String typed = word.substring(0, end);
                search.call(() -> System.out.println("searching " + typed));
            }
            Thread.sleep(450);          // the user stops to think
        }
        clock.shutdown();
    }
}
```
```output
searching java
searching jdk
searching jvm
```
:::

## Summary

- `ScheduledExecutorService` keeps hundreds of jobs on a few threads: those that are waiting simply lie in an ordered queue.
- `scheduleAtFixedRate` keeps the rhythm and catches up on missed runs, `scheduleWithFixedDelay` guarantees a pause after the work.
- An exception silently cancels all the following runs. The body of a periodic job always goes in a `try`/`catch`.
- Closing cancels periodic jobs but waits for delayed one-off ones.
- "Cancel and schedule again" gives debounce, and a job that schedules itself gives an arbitrary schedule.

Both pools we have seen have one shared queue. When tasks spawn new tasks themselves, that is not enough, and in the next lesson each thread gets a queue of its own, one that others can steal from as well.
