# ReadWriteLock and StampedLock

Imagine a table of exchange rates. It is read a thousand times a second and updated once a minute. Guard it with an ordinary lock and the readers will queue up one behind another, although none of them does any harm. Two people can happily read the same noticeboard. Trouble starts only when somebody walks up with a marker.

So the lock forbids more than it needs to. A data race is impossible without a *write*, which means readers can be allowed to work together. The package has two tools for that: the straightforward `ReentrantReadWriteLock` and the crafty `StampedLock`. And at the end of the lesson comes an honest talk about why you often need neither.

## One lock, two doors

A `ReadWriteLock` is a pair of locks that know about each other. The rule fits in a table:

| Who is inside | A reader arrives | A writer arrives |
|---|---|---|
| nobody | goes in | goes in |
| readers | goes in | waits |
| a writer | waits | waits |

The read lock is said to be **shared**, and the write lock **exclusive**. Let us make sure that readers really do go in together. The first reader holds its lock while others try to join it:

```java run jvm
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class Main {
    static final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    static void visitor() {
        boolean read = lock.readLock().tryLock();
        System.out.println("  read:   " + (read ? "allowed" : "busy"));
        if (read) lock.readLock().unlock();

        boolean write = lock.writeLock().tryLock();
        System.out.println("  write:  " + (write ? "allowed" : "busy"));
        if (write) lock.writeLock().unlock();
    }

    static void inOtherThread() throws InterruptedException {
        Thread thread = new Thread(() -> visitor());
        thread.start();
        thread.join();
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("nobody there");
        inOtherThread();

        lock.readLock().lock();
        System.out.println("a reader inside");
        inOtherThread();
        lock.readLock().unlock();

        lock.writeLock().lock();
        System.out.println("a writer inside");
        inOtherThread();
        lock.writeLock().unlock();
    }
}
```
```output
nobody there
  read:   allowed
  write:  allowed
a reader inside
  read:   allowed
  write:  busy
a writer inside
  read:   busy
  write:  busy
```

The output repeats the table word for word.

> [!NOTE]
> The rule "readers may join readers" has an exception. Picture a stream of readers that never dries up: a writer's turn would never come. So if a writer is already first in the queue, a new `readLock().lock()` lines up *behind it*, even though only readers are inside. `tryLock()` without a time, as in our experiment, pays no attention to the queue.

And here is what it looks like in typical code, our table of rates:

```java run
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class Main {
    static class Rates {
        private final Map<String, Integer> kopiykas = new TreeMap<>();
        private final ReadWriteLock lock = new ReentrantReadWriteLock();

        int get(String currency) {
            lock.readLock().lock();
            try {
                return kopiykas.getOrDefault(currency, 0);
            } finally {
                lock.readLock().unlock();
            }
        }

        void replaceAll(Map<String, Integer> fresh) {
            lock.writeLock().lock();
            try {
                kopiykas.clear();           // readers never see this
                kopiykas.putAll(fresh);
            } finally {
                lock.writeLock().unlock();
            }
        }
    }

    public static void main(String[] args) {
        Rates rates = new Rates();
        rates.replaceAll(Map.of("USD", 4150, "EUR", 4820));
        System.out.println("USD: " + rates.get("USD"));
        System.out.println("EUR: " + rates.get("EUR"));
    }
}
```
```output
USD: 4150
EUR: 4820
```

Between `clear()` and `putAll()` the table is empty, but no reader ever catches it like that: while the writer is inside, everyone waits. The lock protects not a single operation but the **interval** during which the data is inconsistent.

> [!NOTE]
> Reads need protection too. The temptation to skip the lock in `get()` ("I am not changing anything, am I?") brings back all the troubles of missing synchronisation: you may see a half-built structure, or not notice the new data at all.

## Why you cannot "upgrade"

A common scenario: a reader finds that the data is missing and wants to add it. The hand reaches out by itself to take the write lock without letting go of the read lock. Let us try, cautiously, through `tryLock`:

```java run
var lock = new java.util.concurrent.locks.ReentrantReadWriteLock();

lock.readLock().lock();
System.out.println("read → write: " + lock.writeLock().tryLock());
lock.readLock().unlock();

lock.writeLock().lock();
System.out.println("write → read: " + lock.readLock().tryLock());
lock.writeLock().unlock();
System.out.println("readers left: " + lock.getReadLockCount());
System.out.println("writer present: " + lock.isWriteLocked());
```
```output
read → write: false
write → read: true
readers left: 1
writer present: false
```

With `lock()` instead of `tryLock()` the first line would hang for ever. The thread would wait for all readers to leave, and one of those readers is the thread itself. Even if the library's authors had made an exception for a lone reader, two would still be in trouble: both hold the read lock, both want to write, each waits for the other. A classic deadlock. That is why an **upgrade** is forbidden altogether.

The right sequence is this: release the read lock, take the write lock and **check again**. While we were without a lock, somebody else may have added the data.

```java
String load(String key) {
    lock.readLock().lock();
    try {
        String cached = cache.get(key);
        if (cached != null) return cached;
    } finally {
        lock.readLock().unlock();
    }
    lock.writeLock().lock();        // someone may have been here
    try {
        String cached = cache.get(key);
        if (cached == null) {
            cached = readFromDisk(key);
            cache.put(key, cached);
        }
        return cached;
    } finally {
        lock.writeLock().unlock();
    }
}
```

The other direction is fine, and it is useful. A **downgrade**: the writer takes the read lock and then releases the write lock. It becomes a reader without letting anyone squeeze in between the changes and the reading that follows. This is done when a short update is followed by a long report built from precisely *that* data.

```java
lock.writeLock().lock();
try {
    prices.putAll(fresh);
    lock.readLock().lock();         // take read while still writing
} finally {
    lock.writeLock().unlock();      // now we are an ordinary reader
}
try {
    printReport(prices);            // other readers are here already
} finally {
    lock.readLock().unlock();
}
```

:::quiz
Two threads hold the read lock of a `ReentrantReadWriteLock` at the same time, and both call `writeLock().lock()`. What happens?
- [ ] The first gets the write lock, the second waits
- [ ] Both get an `IllegalMonitorStateException`
- [ ] Both start writing, and a race occurs
- [x] Both fall asleep for ever
! The write lock is granted only when not a single reader is left. Each of the threads is a reader itself and will not release its lock until it gets to write. The lock throws no exception, so the deadlock is a silent one.
:::

## The price of bookkeeping

You would think that readers no longer get in each other's way at all. Alas, they do. For a writer to know whether it may go in, the lock has to *count* the readers. Every `readLock().lock()` changes a shared counter, and so does every `unlock()`.

> [!DEEP]
> Inside is the same old AQS with one `int state`. The upper 16 bits hold the number of read holds, the lower 16 the depth of the write hold. Hence the odd limit in the documentation: at most 65,535 recursive write locks and as many read locks. When ten cores each make two atomic writes to one field, the cache line with that field travels between the cores, and they no longer wait for the lock but for memory.

If what you do under the read lock is short, such as a `map.get`, the bookkeeping costs more than the reading itself. The gain appears when reads are **long** (walking a big structure, building a report), readers are **many** and writes are **few**. If even one of these does not hold, an ordinary lock will do no worse, and may well be faster.

## StampedLock: read, then check

Java 8 brought a more radical approach. What if a reader left no traces at all? It reads the data at its own risk and *afterwards* checks whether anyone was writing at the time. If nobody was, the result is good. If somebody was, it throws away what it read and tries again the honest way.

That is how an **optimistic read** works in `StampedLock`. Every operation here returns a *stamp*, a number of type `long` that resembles a version number. A write changes the version, and `validate(stamp)` says whether it is still the same.

```java run
import java.util.concurrent.locks.StampedLock;

public class Main {
    static class Point {
        private final StampedLock lock = new StampedLock();
        private double x, y;

        void move(double dx, double dy) {
            long stamp = lock.writeLock();
            try {
                x += dx;
                y += dy;
            } finally {
                lock.unlockWrite(stamp);
            }
        }

        double distance() {
            long stamp = lock.tryOptimisticRead();
            double cx = x;                  // 1. copy into locals
            double cy = y;
            if (!lock.validate(stamp)) {    // 2. did anyone write?
                stamp = lock.readLock();    // 3. yes: read honestly
                try {
                    cx = x;
                    cy = y;
                } finally {
                    lock.unlockRead(stamp);
                }
            }
            return Math.sqrt(cx * cx + cy * cy);   // 4. compute
        }
    }

    public static void main(String[] args) {
        Point point = new Point();
        point.move(3, 4);
        System.out.println(point.distance());
        point.move(3, 4);
        System.out.println(point.distance());
    }
}
```
```output
5.0
10.0
```

The order of the steps is everything here. First the stamp, then copying the fields into local variables, then the check, and only *after* it the calculation. Until `validate` has said `true`, the `cx` and `cy` you read may come from different eras: x already new, y still old.

```text
reader:     stamp=7  x      y      validate(7)? no
              │      │      │         │
writer:       ·   x=6 ── y=8 ·   version 7 → 8
```

A failed check is easy to see even in a single thread: take a stamp and do the writing ourselves.

```java run
var lock = new java.util.concurrent.locks.StampedLock();

long before = lock.tryOptimisticRead();
System.out.println("all quiet: " + lock.validate(before));

long write = lock.writeLock();
System.out.println("during a write: " + (lock.tryOptimisticRead() == 0));
lock.unlockWrite(write);

System.out.println("old stamp: " + lock.validate(before));
System.out.println("new stamp: " + lock.validate(lock.tryOptimisticRead()));
```
```output
all quiet: true
during a write: true
old stamp: false
new stamp: true
```

Zero as a stamp means "someone is writing right now", and `validate(0)` always gives `false`.

> [!WARNING]
> In optimistic mode you cannot follow references and indices as if all were well. Read `size` from the new array while `array` is the old one, and you have an `ArrayIndexOutOfBoundsException` *before* you even get to the check. Copy a few primitive fields, check, and only then use them. If the logic is more complex, take a real read lock.

### What you pay

The speed is bought with convenience and safety.

- `StampedLock` is **not reentrant**. A thread that holds the write lock and calls another method guarded by the same lock will sleep for ever, waiting for itself.
- The lock has no notion of an owner. A stamp is just a number, and another thread can unlock with it. The lock checks the stamp itself, not who brought it. That is handy for asynchronous code, but if a stranger's thread unlocks your lock, nobody will notice.
- It does not support `Condition`: `asWriteLock().newCondition()` throws an `UnsupportedOperationException`.
- There is no fair mode.

On the plus side, there is an upgrade: `tryConvertToWriteLock(stamp)` tries to turn your stamp into a write stamp and returns 0 if it cannot. As the method does not wait but honestly refuses, the deadlock we have just examined does not arise here.

:::quiz
A programmer wrote this: `long s = lock.tryOptimisticRead(); if (lock.validate(s)) return x + y;`. What is wrong with it?
- [x] The fields are read after the check, so it guarantees nothing about what was read
- [ ] `unlockRead(s)` was not called
- [ ] `validate` may be called only while holding the write lock
- [ ] Nothing, this is the correct pattern
! Between `validate` and the reading of `x` and `y` a writer may have time to change one of the fields. First we copy, then we validate the copies. There is nothing to release: an optimistic read does not acquire the lock, and `validate` is available to anyone.
:::

## When to do without all this

Think back to the table of rates. It is updated *as a whole*, and rarely. So why have locks at all, when we have immutable objects and `volatile`?

```java run
import java.util.Map;

public class Main {
    static class Rates {
        private volatile Map<String, Integer> current = Map.of();

        int get(String currency) {
            return current.getOrDefault(currency, 0);
        }

        void replaceAll(Map<String, Integer> fresh) {
            current = Map.copyOf(fresh);    // one write of a reference
        }
    }

    public static void main(String[] args) {
        Rates rates = new Rates();
        rates.replaceAll(Map.of("USD", 4150, "EUR", 4820));
        System.out.println("USD: " + rates.get("USD"));
    }
}
```
```output
USD: 4150
```

The writer prepares a new map off to one side and shows it to the world with a single write to a `volatile` field. A reader takes the reference and calmly finishes reading *the* snapshot it took, even if a newer one appears a moment later. Nobody waits for anybody, there are no readers to count, and there is hardly anywhere to go wrong.

| Situation | What to use |
|---|---|
| Data rarely changes, and as a whole | an immutable snapshot + `volatile` |
| A map accessed by key | `ConcurrentHashMap` |
| Long reads of complex state, rare writes | `ReentrantReadWriteLock` |
| A few numbers, a hot spot, measured | `StampedLock` |
| You are not sure | `synchronized` or `ReentrantLock` |

> [!TIP]
> `StampedLock` is a tool for library authors. Use it when a profiler has shown that this particular lock is slowing the program down, not because the name promises speed.

:::exercise A cache with a double check
Complete the method `get` of a cache of squares. The algorithm:

1. Under the read lock, look the key up in `cache`. If it is there, return it.
2. Release the read lock, take the write lock and look it up **once more**.
3. If it is still missing, call `compute(key)`, put the result into `cache` and return it.

The method `compute` prints `computing N`, so the output shows how many times the work was done: exactly once per key.

@hint Close each `lock()` with its own `try` … `finally`.
@hint You must not take the write lock inside the block that holds the read lock: wait for its `finally`.

```java starter
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class Main {
    static final Map<Integer, Integer> cache = new HashMap<>();
    static final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    static int compute(int key) {
        System.out.println("computing " + key);
        return key * key;
    }

    static int get(int key) {
        // TODO: read, then write with a second check
        return compute(key);
    }

    public static void main(String[] args) {
        System.out.println(get(7));
        System.out.println(get(7));
        System.out.println(get(9));
        System.out.println(get(7));
        System.out.println(lock.getReadLockCount() + " " + lock.isWriteLocked());
    }
}
```
```java solution
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class Main {
    static final Map<Integer, Integer> cache = new HashMap<>();
    static final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    static int compute(int key) {
        System.out.println("computing " + key);
        return key * key;
    }

    static int get(int key) {
        lock.readLock().lock();
        try {
            Integer found = cache.get(key);
            if (found != null) return found;
        } finally {
            lock.readLock().unlock();
        }
        lock.writeLock().lock();
        try {
            Integer found = cache.get(key);
            if (found == null) {
                found = compute(key);
                cache.put(key, found);
            }
            return found;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public static void main(String[] args) {
        System.out.println(get(7));
        System.out.println(get(7));
        System.out.println(get(9));
        System.out.println(get(7));
        System.out.println(lock.getReadLockCount() + " " + lock.isWriteLocked());
    }
}
```
```output
computing 7
49
49
computing 9
81
49
0 false
```
:::

## Summary

- `ReadWriteLock` lets in many readers or one writer. It pays off when reads are long and frequent and writes are rare.
- You cannot go from reading to writing, that is a deadlock. Release, take the write lock and check the condition again. The other way, from writing to reading, is allowed.
- `StampedLock` can read without acquiring anything: stamp, copy, `validate`. It is not reentrant and has no conditions.
- An immutable snapshot in a `volatile` field is often simpler and faster than either lock.

The last example hints at something more interesting: you can do without locks altogether even when the data *does change*. Atomic classes will show how.
