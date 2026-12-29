# Atomic classes and CAS

We have rescued the visit counter, `visits++`, three times by now: with `synchronized`, with `ReentrantLock` and even with our own lock built on AQS. Each time, for the sake of adding a single one, a thread had to come in, lock the door, take a step and unlock it. If somebody was inside, the thread was put to sleep and later woken. That is rather like calling security whenever you want to tick a box on a sheet of paper.

There is another way. Do not forbid others to interfere; *notice* the interference and try again. We have met this idea once already, in the optimistic read. Here it grows into a full replacement for locks.

## A counter without a lock

```java run jvm
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static int plain = 0;
    static final AtomicInteger atomic = new AtomicInteger();

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 25_000; i++) {
                    plain++;
                    atomic.incrementAndGet();
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("plain:  " + plain);
        System.out.println("atomic: " + atomic.get());
    }
}
```
```output any
plain:  71508
atomic: 100000
```

The first line differs every time, the second is always exact. **Atomic** means "indivisible": nobody will ever see the operation half done. The package `java.util.concurrent.atomic` has four main classes: `AtomicInteger`, `AtomicLong`, `AtomicBoolean` and `AtomicReference<V>`. Each contains a single `volatile` field, so visibility is guaranteed too.

The methods are named consistently, and the order of the words matters:

| Method | Returns | Equivalent |
|---|---|---|
| `incrementAndGet()` | the new value | `++i` |
| `getAndIncrement()` | the old value | `i++` |
| `addAndGet(5)` | the new one | `i += 5` |
| `getAndSet(0)` | the old one, leaves 0 behind | a swap |

But how can this work without a lock? Reading, adding and writing are still three actions.

## The one instruction everything rests on

The answer comes from the processor. It has an instruction that carries out a whole condition indivisibly: "if this address holds *exactly* what I expect, put the new value there; and tell me whether it worked". This is **compare-and-set** (or compare-and-swap), **CAS** for short. In Java it looks like a method:

```java run
AtomicInteger seats = new AtomicInteger(10);

System.out.println(seats.compareAndSet(10, 9) + " → " + seats.get());
System.out.println(seats.compareAndSet(10, 9) + " → " + seats.get());
System.out.println(seats.compareAndSet(9, 8) + " → " + seats.get());
```
```output
true → 9
false → 9
true → 8
```

The second call relied on stale information ("ten seats") and was honestly refused. Nothing has been spoilt; just read a fresh value and try again. Hence the pattern on which the whole lock-free world stands, the **CAS loop**:

```java run
AtomicInteger price = new AtomicInteger(200);

int old, next;
do {
    old = price.get();                  // 1. read
    next = old - old / 10;              // 2. compute off to one side
} while (!price.compareAndSet(old, next));  // 3. store or retry

System.out.println(price.get());
```
```output
180
```

Read, compute, try to store. If that fails, someone got there first, so start over with fresh data. On a timeline of two threads it looks like this:

```text
thread A: get=5 ─ computes 6 ─ CAS(5,6) ✓
thread B: get=5 ─ computes 6 ─────── CAS(5,6) ✗
          get=6 ─ computes 7 ─ CAS(6,7) ✓        total 7
```

Compare this with the race in `counter++`: there thread B would silently have written 6 and lost A's work. Here it *found out* that it was late.

This approach is called **lock-free**. Its main property is this: if somebody's CAS failed, it is only because somebody else's succeeded. Someone is always moving forward. And a thread that the operating system put to sleep halfway through its calculation holds nobody up, because it has no lock. Deadlock is impossible in such code.

> [!DEEP]
> On x86 this is a single instruction, `cmpxchg` with the `lock` prefix. ARM processors, the one in your phone included, historically did it differently: the pair `ldxr`/`stxr` (load-linked / store-conditional) reads a cell and marks it, and the write goes through only if the mark has survived. ARMv8.1 introduced the LSE extension with ready-made instructions `cas` and `ldadd`. The JVM looks at what it is running on and picks the best. So on many processors `incrementAndGet()` has no loop at all, just one atomic-add instruction.

## Any function instead of a loop

You do not have to write the loop every time. `updateAndGet` takes a function and repeats it as often as necessary:

```java run
AtomicInteger price = new AtomicInteger(200);
System.out.println(price.updateAndGet(p -> p - p / 10));
System.out.println(price.getAndUpdate(p -> p + 5));
System.out.println(price.get());

AtomicInteger record = new AtomicInteger(120);
record.accumulateAndGet(95, Math::max);
System.out.println("record: " + record.get());
record.accumulateAndGet(140, Math::max);
System.out.println("record: " + record.get());
```
```output
180
180
185
record: 120
record: 140
```

> [!WARNING]
> The function in `updateAndGet` may run several times for a single change. Do not print in it, send emails or modify other objects: a retry would do it a second time. The result must depend purely on the argument.

:::quiz
A box office has `AtomicInteger seats`. The selling code is `if (seats.get() > 0) seats.decrementAndGet();`. Can more seats be sold than there are?
- [ ] No, both operations are atomic
- [ ] No, because the field inside is `volatile`
- [x] Yes: between the check and the decrement another thread may take the last seat
- [ ] Yes, because `decrementAndGet` is not atomic
! Two atomic operations in a row do not make one atomic operation. This is the check-then-act mistake we already know. The check and the change have to be merged into a single CAS, for example `seats.getAndUpdate(s -> s > 0 ? s - 1 : 0) > 0`.
:::

## AtomicReference: a lock-free stack

One number is all very well, but real structures are more complicated. The trick is to hide the entire state behind **a single reference**, which can then be swapped by a single CAS. The most beautiful example was proposed in 1986 by R. Kent Treiber: a stack as a singly linked list in which only the top moves.

```java run jvm
import java.util.concurrent.atomic.AtomicReference;

public class Main {
    static class TreiberStack<T> {
        private record Node<T>(T value, Node<T> next) {}

        private final AtomicReference<Node<T>> top = new AtomicReference<>();

        void push(T value) {
            Node<T> old;
            Node<T> fresh;
            do {
                old = top.get();
                fresh = new Node<>(value, old);
            } while (!top.compareAndSet(old, fresh));
        }

        T pop() {
            Node<T> old;
            do {
                old = top.get();
                if (old == null) return null;
            } while (!top.compareAndSet(old, old.next()));
            return old.value();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        TreiberStack<Integer> stack = new TreiberStack<>();
        Thread[] writers = new Thread[4];
        for (int t = 0; t < writers.length; t++) {
            writers[t] = new Thread(() -> {
                for (int i = 1; i <= 1000; i++) stack.push(i);
            });
            writers[t].start();
        }
        for (Thread writer : writers) writer.join();

        int count = 0;
        long sum = 0;
        for (Integer v = stack.pop(); v != null; v = stack.pop()) {
            count++;
            sum += v;
        }
        System.out.println("elements: " + count + ", sum: " + sum);
    }
}
```
```output
elements: 4000, sum: 2002000
```

Four threads, not one lock, nothing lost. The new node is prepared off to one side, where nobody sees it, and then the top is switched in a single move. The nodes are immutable (they are records), so a reader never catches one half-built.

```text
 before CAS:  top ──→ [B] ──→ [A] ──→ null
                        ↑
              new:     [C]        only we can see it

 after CAS:   top ──→ [C] ──→ [B] ──→ [A] ──→ null
```

The same technique changes *several* fields atomically at once: pack them into an immutable record and put the record into an `AtomicReference`.

```java run
record Range(int low, int high) {}

AtomicReference<Range> range = new AtomicReference<>(new Range(0, 10));
range.updateAndGet(r -> new Range(r.low() + 5, r.high() + 5));
System.out.println(range.get());

Range mine = new Range(5, 15);
System.out.println(mine.equals(range.get()));
System.out.println(range.compareAndSet(mine, new Range(0, 0)));
```
```output
Range[low=5, high=15]
true
false
```

The last line is a trap better sprung here than at work. `compareAndSet` compares references with `==`, not with `equals`. A record with equal contents that was created separately is a stranger to it. For the same reason `AtomicReference<Integer>` behaves oddly as soon as the numbers leave the wrapper cache (−128…127). For numbers there is `AtomicInteger`.

:::quiz
How many times can the CAS in the method `push` fail for one thread?
- [ ] Once at most: on the second attempt it has priority
- [x] Any number of times, but each failure means another thread has moved forward
- [ ] As many times as the system has cores
- [ ] Never, if the field `top` is `volatile`
! Lock-freedom promises progress for the system as a whole, not for each thread. An unlucky one could in theory retry for a long time, though in practice the contention clears quickly. CAS has no queue and no priority, and `volatile` gives visibility, not victory in a race.
:::

## The ABA problem

CAS asks: "is the same value still there?" But "the same" and "nobody touched it" are different things. The value may have been A, become B and gone back to A. CAS will not notice.

An example from life: you left a full glass on the table and turned away, and somebody drank it and filled it again. The glass is the same, its history is not. A counter does not care, 5 is 5. For a structure made of nodes it can be fatal: in languages with manual memory management a node is freed, a new one appears at the same address, and CAS gladly takes a stranger for an old friend.

In Java the garbage collector mostly protects Treiber's stack from this: as long as we hold the reference `old`, the object is alive, and no other will appear in its place. The problem returns if nodes are **reused**. Then the reference is accompanied by a version number that only ever grows:

```java run
String a = "A";
String b = "B";
var cell = new AtomicStampedReference<>(a, 0);

int[] holder = new int[1];
String seen = cell.get(holder);         // reference and version together
int version = holder[0];

cell.compareAndSet(a, b, 0, 1);         // someone changed A → B
cell.compareAndSet(b, a, 1, 2);         // and put B → A back

System.out.println("same reference: " + (cell.getReference() == seen));
System.out.println("version: was " + version + ", now " + cell.getStamp());
System.out.println("CAS: " + cell.compareAndSet(seen, b, version, 3));
```
```output
same reference: true
version: was 0, now 2
CAS: false
```

`AtomicStampedReference` compares the pair "reference + number", and the substitution is exposed. Its younger brother `AtomicMarkableReference` stores a single flag instead of a number, for example "this node is logically deleted".

## Arrays of counters

Declaring a `volatile int[]` makes the *reference* to the array `volatile`, not its elements. When you need atomic elements, use `AtomicIntegerArray`, `AtomicLongArray` or `AtomicReferenceArray`:

```java run jvm
import java.util.concurrent.atomic.AtomicIntegerArray;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        String text = "a cat sat on a mat";
        String letters = "atcsonm";
        AtomicIntegerArray counts = new AtomicIntegerArray(letters.length());

        Thread[] threads = new Thread[3];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (char c : text.toCharArray()) {
                    int index = letters.indexOf(c);
                    if (index >= 0) counts.incrementAndGet(index);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(letters + " " + counts);
    }
}
```
```output
atcsonm [15, 9, 3, 3, 3, 3, 3]
```

This is lighter than an array of separate `AtomicInteger` objects: instead of a million small objects with headers there is one solid array of numbers.

## When a lock is still better

Atomics do not make locks obsolete. A CAS covers **one** cell. To change two independent ones consistently you have to either hide them behind one reference or take a lock. To *wait* for an event you need to put the thread to sleep, whereas a CAS loop can only spin and heat up the processor. And one more thing: if the calculation inside the loop is long and there are many contenders, most of the work will be thrown away on retries. Then standing in a queue is cheaper than running in circles.

A practical rule: a counter, an "already started" flag, a reference to the current immutable state call for an atomic. Anything more complex calls for a lock or a ready-made collection. Leave lock-free structures of your own to the researchers: proving them correct is surprisingly hard, and even in published papers mistakes have been found years later.

:::exercise A box office with a limit
There is a box office with a certain number of seats. Complete `sell(int count)`: if there are **at least** `count` free seats, atomically subtract them and return `true`; if there are fewer, change nothing and return `false`. Do not use locks, and `seats` must never become negative, not even for a moment.

@hint Read the value into a local variable. Too few seats means `return false` at once.
@hint Then `compareAndSet(old, old - count)`. If it worked, `return true`; if not, go round the loop again.
@hint A convenient shape is `while (true) { … }` with two `return` statements inside.

```java starter jvm
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final AtomicInteger seats = new AtomicInteger(100);
    static final AtomicInteger sold = new AtomicInteger();

    static boolean sell(int count) {
        // TODO: a CAS loop
        return false;
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] cashiers = new Thread[4];
        for (int t = 0; t < cashiers.length; t++) {
            cashiers[t] = new Thread(() -> {
                for (int i = 0; i < 20; i++) {
                    if (sell(3)) sold.addAndGet(3);
                }
            });
            cashiers[t].start();
        }
        for (Thread cashier : cashiers) cashier.join();
        System.out.println("sold " + sold + ", left " + seats);
        System.out.println("one seat: " + sell(1) + ", another one: " + sell(1));
    }
}
```
```java solution jvm
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final AtomicInteger seats = new AtomicInteger(100);
    static final AtomicInteger sold = new AtomicInteger();

    static boolean sell(int count) {
        while (true) {
            int old = seats.get();
            if (old < count) return false;
            if (seats.compareAndSet(old, old - count)) return true;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] cashiers = new Thread[4];
        for (int t = 0; t < cashiers.length; t++) {
            cashiers[t] = new Thread(() -> {
                for (int i = 0; i < 20; i++) {
                    if (sell(3)) sold.addAndGet(3);
                }
            });
            cashiers[t].start();
        }
        for (Thread cashier : cashiers) cashier.join();
        System.out.println("sold " + sold + ", left " + seats);
        System.out.println("one seat: " + sell(1) + ", another one: " + sell(1));
    }
}
```
```output
sold 99, left 1
one seat: true, another one: false
```
:::

## Summary

- CAS is an indivisible "if it is still the way I thought, replace it". It is a processor instruction, not a trick of the library.
- A CAS loop reads, computes off to one side and stores the result; a failure means a retry with fresh data.
- `updateAndGet` and `accumulateAndGet` write the loop for you, but the function has to be pure.
- An `AtomicReference` plus an immutable object gives an atomic change of several fields. The comparison is by `==`.
- "The same value" does not mean "nothing happened": a version number protects against ABA.

An atomic is an excellent counter until dozens of threads hit it at the same time. What happens then, and what a cache line has to do with it, is the subject of the next lesson.
