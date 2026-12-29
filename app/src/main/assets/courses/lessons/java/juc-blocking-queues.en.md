# BlockingQueue and producer-consumer

A restaurant's kitchen and dining room work at different speeds. If the cook carried out every dish in person and waited until the guest had finished eating, the restaurant would go bankrupt within a week. So a serving counter stands between them. The cook puts dishes on it, the waiter takes them off, and neither needs to know the other's face. If the counter is empty, the waiter waits. If it is full, the cook does.

This pattern is called **producer-consumer**, and in Java the part of the counter is played by `BlockingQueue`. We have already written one ourselves twice: with `wait`/`notifyAll` and with two `Condition`s. It is time to take a ready-made one and learn to build programs from it.

## A counter in a few lines

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<String> counter = new ArrayBlockingQueue<>(2);

        Thread cook = new Thread(() -> {
            try {
                for (String dish : new String[] {"borscht", "deruny", "uzvar"}) {
                    counter.put(dish);          // if full, we wait
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        cook.start();

        for (int i = 0; i < 3; i++) {
            System.out.println("served: " + counter.take());
        }
        cook.join();
    }
}
```
```output
served: borscht
served: deruny
served: uzvar
```

Not a single lock, no `while` around an `await`, no `finally`. All the synchronisation is inside the queue. Passing something through a queue also gives happens-before: whatever the cook did to a dish before `put`, the waiter will see after `take`. So an object that has been handed over and is no longer touched needs no protection of its own at all.

## Four ways to hear "no"

What should a queue do when there is no room? There are four sensible answers, and each has a method name of its own:

| Action | Exception | Value | Wait | Wait with a limit |
|---|---|---|---|---|
| Put | `add(e)` | `offer(e)` → `false` | `put(e)` | `offer(e, time, unit)` |
| Take | `remove()` | `poll()` → `null` | `take()` | `poll(time, unit)` |
| Look | `element()` | `peek()` → `null` | — | — |

```java run
BlockingQueue<Integer> queue = new ArrayBlockingQueue<>(1);

System.out.println("offer: " + queue.offer(1));
System.out.println("offer: " + queue.offer(2));
try {
    queue.add(2);
} catch (IllegalStateException e) {
    System.out.println("add:   " + e.getMessage());
}
System.out.println("timed: " + queue.offer(2, 30, TimeUnit.MILLISECONDS));
System.out.println("poll:  " + queue.poll());
System.out.println("poll:  " + queue.poll());
System.out.println("timed: " + queue.poll(30, TimeUnit.MILLISECONDS));
```
```output
offer: true
offer: false
add:   Queue full
timed: false
poll:  1
poll:  null
timed: null
```

This makes it clear why you cannot put `null` into such a queue: `poll()` returns it as a sign of "empty".

The methods with a timeout are underrated. A consumer that waits in `poll(1, SECONDS)` rather than `take()` wakes up once a second and can check whether it is time to finish, or note in the log that there has been no work for a while.

## A queue must be bounded

Imagine that the counter is endless and the cook is twice as fast as the waiter. For the first hour everything is wonderful. Then there are a hundred dishes on the counter, then a thousand, the food is getting cold and the counter fills the whole room. In a program this ends in an `OutOfMemoryError`, and the line that fails will not be the one to blame at all.

A bounded queue passes slowness *backwards*: the counter is full, the cook waits and so takes no new orders. This is called **backpressure**. The system slows itself down to the speed of its slowest link, and memory stays under control.

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<Integer> queue = new ArrayBlockingQueue<>(3);
        Thread fast = new Thread(() -> {
            try {
                for (int i = 1; i <= 12; i++) queue.put(i);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        fast.start();

        int peak = 0;
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            Thread.sleep(10);                   // a slow consumer
            peak = Math.max(peak, queue.size());
            sum += queue.take();
        }
        fast.join();
        System.out.println("sum " + sum);
        System.out.println("queue never exceeded 3: " + (peak <= 3));
    }
}
```
```output
sum 78
queue never exceeded 3: true
```

> [!WARNING]
> `new LinkedBlockingQueue<>()` with no argument creates a queue for 2,147,483,647 elements, which is effectively unbounded. `put` never waits on it, and there is no backpressure whatsoever. Always state the capacity, and choose it deliberately: how much work are you prepared to keep in memory?

:::quiz
A service accepts tasks faster than it processes them, *all the time*. The queue was enlarged from 100 to 100,000 elements. How will that help?
- [ ] Processing will speed up, because the consumer is never idle
- [x] Not at all: the queue will fill up anyway, only later, and each task will wait longer
- [ ] Backpressure will no longer be needed
- [ ] Tasks will never be lost again
! A buffer smooths out *temporary* bursts. If on average more comes in than goes out, any finite queue will fill up. You have to speed up the processing, add consumers or turn some clients away.
:::

## How to finish: the poison pill

The consumer goes round and round in a `take()` loop. The producer has finished. How does the consumer find out? A flag will not help: the thread is asleep in `take()` and does not look at the flag. Neither will `isEmpty()`: empty now does not mean empty for ever.

The simplest solution is to put an agreed object into the same queue, one that means "the end". It is called a **poison pill**: whoever swallows it terminates. The queue is ordered, so the pill arrives after all the useful work.

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final Integer PILL = Integer.MIN_VALUE;

    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<Integer> queue = new ArrayBlockingQueue<>(5);
        AtomicInteger sum = new AtomicInteger();
        int consumers = 3;

        Thread[] threads = new Thread[consumers];
        for (int t = 0; t < consumers; t++) {
            threads[t] = new Thread(() -> {
                try {
                    while (true) {
                        Integer item = queue.take();
                        if (item.equals(PILL)) break;
                        sum.addAndGet(item);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[t].start();
        }

        for (int i = 1; i <= 100; i++) queue.put(i);
        for (int t = 0; t < consumers; t++) queue.put(PILL);  // one each
        for (Thread thread : threads) thread.join();
        System.out.println("sum " + sum + ", left in queue " + queue.size());
    }
}
```
```output
sum 5050, left in queue 0
```

You need exactly as many pills as there are consumers. If there is only one, somebody swallows it and the rest wait for ever. If the number of consumers is unknown, a consumer puts the pill back before leaving, for the next one. When there are several producers, on the other hand, the pills must be added by whoever has waited for *all* the producers to finish, not by the first producer to be done.

:::quiz
Two producers, one consumer. Each producer adds one pill at the end, and the consumer leaves on the first. What happens?
- [ ] All is well, the extra pill just stays in the queue
- [x] The consumer may leave without processing the rest of the second producer's work, and that producer will hang in `put` once the queue fills up
- [ ] `take()` throws a `NoSuchElementException`
- [ ] The second producer gets an `InterruptedException`
! The first pill means only "one of the producers has finished". The consumer has to count them and leave on the second. There will be no exceptions here: the program will hang or silently lose data, which is worse.
:::

## The queue family

The interface is the same, the characters differ.

- **`ArrayBlockingQueue`** is a fixed-size circular array with a single lock. Predictable, with no extra garbage. A good default.
- **`LinkedBlockingQueue`** is a linked list with *two* locks, one for the head and one for the tail. Producers and consumers get in each other's way less. State the capacity yourself.
- **`PriorityBlockingQueue`** hands out not the oldest element but the smallest by comparison. Unbounded.
- **`DelayQueue`** releases an element only when its delay has expired. Unbounded.
- **`SynchronousQueue`** is a queue of capacity zero. `put` waits until somebody comes along with a `take`. It is a hand-to-hand transfer.

Let us see the last three in action:

```java run jvm
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;

public class Main {
    record Patient(String name, int urgency) implements Comparable<Patient> {
        public int compareTo(Patient other) {
            return Integer.compare(other.urgency, urgency);  // larger first
        }
    }

    record Reminder(String text, long readyAt) implements Delayed {
        static Reminder in(int millis, String text) {
            return new Reminder(text, System.nanoTime() + millis * 1_000_000L);
        }

        public long getDelay(TimeUnit unit) {
            return unit.convert(readyAt - System.nanoTime(), TimeUnit.NANOSECONDS);
        }

        public int compareTo(Delayed other) {
            // subtract: nanoTime() values are not compared directly
            return Long.signum(readyAt - ((Reminder) other).readyAt);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        var hospital = new PriorityBlockingQueue<Patient>();
        hospital.put(new Patient("runny nose", 1));
        hospital.put(new Patient("heart", 9));
        hospital.put(new Patient("fracture", 5));
        for (int i = 0; i < 3; i++) System.out.print(hospital.take().name() + " ");
        System.out.println();

        var reminders = new DelayQueue<Reminder>();
        reminders.put(Reminder.in(300, "turn off the oven"));
        reminders.put(Reminder.in(150, "stir"));
        System.out.println("at once: " + reminders.poll());
        System.out.println("1: " + reminders.take().text());
        System.out.println("2: " + reminders.take().text());

        var hand = new SynchronousQueue<String>();
        System.out.println("no partner: " + hand.offer("baton"));
    }
}
```
```output
heart fracture runny nose 
at once: null
1: stir
2: turn off the oven
no partner: false
```

`DelayQueue` is a ready-made heart for "try again in 5 seconds" retries, caches with an expiry date and reminders. And `SynchronousQueue` seems odd until you learn that one of the most popular thread pools rests on it. We will get to that one two lessons from now.

> [!DEEP]
> In a `PriorityBlockingQueue` elements with *equal* priority come out in arbitrary order, because a heap is not stable. If the order among equals matters, add a sequence number to the element (`AtomicLong` is excellent at handing them out) and compare by priority first, then by number.

## A log pipeline

Let us put it all together. We have a server log. We need to read its lines, parse them and count the errors per module. Each stage is a separate thread, with bounded queues in between:

```text
 reader ─→ [lines: 4] ─→ parser ─→ [entries: 4] ─→ counter
 disk                    processor                 totals
```

```java run jvm
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

public class Main {
    record Entry(String level, String module) {}

    static final String END_LINE = new String("end");
    static final Entry END_ENTRY = new Entry("", "");

    interface Step {
        void run() throws InterruptedException;
    }

    static Thread stage(String name, Step step) {
        Thread thread = new Thread(() -> {
            try {
                step.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, name);
        thread.start();
        return thread;
    }

    static Entry parse(String line) {
        String[] parts = line.split(" ");
        return new Entry(parts[0], parts[1]);
    }

    public static void main(String[] args) throws InterruptedException {
        List<String> file = List.of(
                "INFO network connected", "ERROR database timeout",
                "ERROR network dropped", "INFO database ready",
                "ERROR database duplicate", "broken_line",
                "ERROR disk full");
        BlockingQueue<String> lines = new ArrayBlockingQueue<>(4);
        BlockingQueue<Entry> entries = new ArrayBlockingQueue<>(4);
        Map<String, Integer> errors = new TreeMap<>();
        int[] broken = new int[1];

        Thread reader = stage("reader", () -> {
            for (String line : file) lines.put(line);
            lines.put(END_LINE);
        });
        Thread parser = stage("parser", () -> {
            for (String line = lines.take(); line != END_LINE; line = lines.take()) {
                try {
                    entries.put(parse(line));
                } catch (ArrayIndexOutOfBoundsException e) {
                    broken[0]++;                // one bad line is not fatal
                }
            }
            entries.put(END_ENTRY);
        });
        Thread counter = stage("counter", () -> {
            for (Entry e = entries.take(); e != END_ENTRY; e = entries.take()) {
                if (e.level().equals("ERROR")) {
                    errors.merge(e.module(), 1, Integer::sum);
                }
            }
        });

        reader.join();
        parser.join();
        counter.join();
        System.out.println("errors: " + errors);
        System.out.println("lines not parsed: " + broken[0]);
    }
}
```
```output
errors: {database=2, disk=1, network=1}
lines not parsed: 1
```

Let us take a closer look at three decisions.

**`errors` is an ordinary `TreeMap`.** Only the counter thread changes it, and `main` reads it after `join()`. There is no shared mutation, hence nothing to protect. Queues let you *isolate* state instead of synchronising it.

**The pill is compared with `==`.** `new String("end")` guarantees a separate object: if the same word turns up in the log, it will not become a pill.

**The exception is caught inside the loop.** If the parser died on the broken line, the pill would never reach the counter, `main` would hang for ever in `counter.join()`, and with a longer log the reader would get stuck in front of a full queue as well. In a pipeline the death of one stage stops them all, so each stage must either survive bad data or pass the pill on regardless.

> [!TIP]
> If a stage is slow, run several copies of it on the same queues: the consumers will share the work out by themselves. The order of the entries will be scrambled, though, and you will need more pills.

:::exercise A universal stage
Write the method `stage`, which in a loop takes a string from `in`, transforms it with the function `work` and puts the result into `out`. On receiving `PILL` (compared with `==`) it passes the pill to `out` and finishes.

The program connects three such stages and prints everything that comes out of the last queue. The strings must come out in their original order.

@hint An infinite loop: `take()`, a check for the pill, `put(work.apply(...))`.
@hint The pill really has to be *passed on*, or the next stage will never finish.

```java starter jvm
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.function.UnaryOperator;

public class Main {
    static final String PILL = new String("end");

    static void stage(BlockingQueue<String> in, BlockingQueue<String> out,
                      UnaryOperator<String> work) throws InterruptedException {
        // TODO: at the moment the stage processes nothing
        out.put(PILL);
    }

    static BlockingQueue<String> launch(BlockingQueue<String> in,
                                        UnaryOperator<String> work) {
        BlockingQueue<String> out = new ArrayBlockingQueue<>(2);
        Thread thread = new Thread(() -> {
            try {
                stage(in, out, work);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        return out;
    }

    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<String> source = new ArrayBlockingQueue<>(10);
        for (String s : new String[] {"  coffee ", " tea", "cocoa  "}) source.put(s);
        source.put(PILL);

        BlockingQueue<String> trimmed = launch(source, s -> s.trim());
        BlockingQueue<String> upper =
                launch(trimmed, s -> s.toUpperCase(Locale.ROOT));
        BlockingQueue<String> ready = launch(upper, s -> s + "!");

        for (String s = ready.take(); s != PILL; s = ready.take()) {
            System.out.println(s);
        }
        System.out.println("done");
    }
}
```
```java solution jvm
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.function.UnaryOperator;

public class Main {
    static final String PILL = new String("end");

    static void stage(BlockingQueue<String> in, BlockingQueue<String> out,
                      UnaryOperator<String> work) throws InterruptedException {
        while (true) {
            String item = in.take();
            if (item == PILL) {
                out.put(PILL);
                return;
            }
            out.put(work.apply(item));
        }
    }

    static BlockingQueue<String> launch(BlockingQueue<String> in,
                                        UnaryOperator<String> work) {
        BlockingQueue<String> out = new ArrayBlockingQueue<>(2);
        Thread thread = new Thread(() -> {
            try {
                stage(in, out, work);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        return out;
    }

    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<String> source = new ArrayBlockingQueue<>(10);
        for (String s : new String[] {"  coffee ", " tea", "cocoa  "}) source.put(s);
        source.put(PILL);

        BlockingQueue<String> trimmed = launch(source, s -> s.trim());
        BlockingQueue<String> upper =
                launch(trimmed, s -> s.toUpperCase(Locale.ROOT));
        BlockingQueue<String> ready = launch(upper, s -> s + "!");

        for (String s = ready.take(); s != PILL; s = ready.take()) {
            System.out.println(s);
        }
        System.out.println("done");
    }
}
```
```output
COFFEE!
TEA!
COCOA!
done
```
:::

## Summary

- `BlockingQueue` makes threads wait, wakes them and passes on visibility, all by itself. Once you have it, you hardly ever need to write `wait` and `notify`.
- There are four reactions to "you cannot": an exception, `false`/`null`, waiting, waiting with a limit.
- A bounded queue gives backpressure. An unbounded one only postpones the disaster.
- There are as many pills as consumers, and they are added by whoever knows that everyone has finished.
- A pipeline isolates state: each stage owns its data, and only the queues are shared.

Cooks, waiters and a queue of orders between them: that is almost a thread pool already. In the next chapter we take one from the standard library and stop creating threads by hand.
