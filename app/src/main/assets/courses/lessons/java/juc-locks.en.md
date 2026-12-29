# ReentrantLock and Condition

In the last chapter we built a bounded buffer out of `synchronized`, `wait` and `notifyAll`. It works, but it has three drawbacks that cannot be fixed from inside `synchronized` itself.

- A thread that joins the queue for a monitor stands there to the bitter end. You cannot ask it to "wait half a second and give up", nor can you interrupt it.
- A monitor is acquired and released within one block or one method. Acquiring it in one method and releasing it in another is not possible.
- A monitor has a single waiting room. Producers and consumers sleep there side by side, so `notifyAll` wakes everybody even though only one of them may be able to go on.

Java 5 brought the `java.util.concurrent` package (often shortened to JUC), and with it an answer: a lock as an ordinary object with methods. This whole chapter is a tour of the package, designed by Doug Lea and his colleagues, and locks are where we begin.

## A lock you hold in your hands

`ReentrantLock` does the same job as `synchronized`: it lets threads in one at a time and guarantees that the next one sees everything the previous one wrote. Only the locking and unlocking are now up to you.

```java run jvm
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static final ReentrantLock lock = new ReentrantLock();
    static int visits = 0;

    static void visit() {
        lock.lock();
        try {
            visits++;
        } finally {
            lock.unlock();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Runnable job = () -> {
            for (int i = 0; i < 10_000; i++) visit();
        };
        Thread a = new Thread(job);
        Thread b = new Thread(job);
        a.start();
        b.start();
        a.join();
        b.join();
        System.out.println("visits: " + visits);
    }
}
```
```output
visits: 20000
```

The shape `lock()`, immediately followed by `try` … `finally { unlock(); }`, is not a matter of taste. `synchronized` releases the monitor by itself however we leave the block: the compiler sees to it by adding a `monitorexit` on the exception path as well. For a `ReentrantLock` the compiler does nothing, because to the compiler this is an ordinary method call. Let us see what happens when the `finally` is forgotten:

```java run jvm
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static final ReentrantLock lock = new ReentrantLock();

    static void parseAge(String text) {
        lock.lock();
        int age = Integer.parseInt(text);   // what if it throws?
        System.out.println("age: " + age);
        lock.unlock();
    }

    public static void main(String[] args) throws InterruptedException {
        Thread worker = new Thread(() -> {
            try {
                parseAge("forty");
            } catch (NumberFormatException e) {
                System.out.println("not a number, moving on");
            }
        });
        worker.start();
        worker.join();

        System.out.println("thread alive? " + worker.isAlive());
        System.out.println("lock held?    " + lock.isLocked());
        System.out.println("could take it? " + lock.tryLock());
    }
}
```
```output
not a number, moving on
thread alive? false
lock held?    true
could take it? false
```

The thread is long dead, yet the lock is still held by it for good. Anyone who calls `lock()` from now on will fall asleep and never wake up. Meanwhile the exception was politely caught, nothing in the log looks alarming, and the application "just froze".

> [!WARNING]
> `lock()` goes **before** the `try`, not inside it. If the acquisition failed (say, you were interrupted in `lockInterruptibly()`), the `finally` would try to unlock a lock that is not yours and throw an `IllegalMonitorStateException` on top of the real cause.

### Why "reentrant"

Reentrant means "one that can be entered again". The owning thread may call `lock()` once more, and the lock simply increments a counter. It becomes free when `unlock()` has been called the same number of times.

```java run
var lock = new java.util.concurrent.locks.ReentrantLock();
lock.lock();
lock.lock();
System.out.println("times held: " + lock.getHoldCount());
lock.unlock();
System.out.println("still held: " + lock.isLocked());
lock.unlock();
System.out.println("still held: " + lock.isLocked());
try {
    lock.unlock();
} catch (IllegalMonitorStateException e) {
    System.out.println("the third unlock is one too many");
}
```
```output
times held: 2
still held: true
still held: false
the third unlock is one too many
```

Monitors have this property too, and for the same reason: a method that holds a lock often calls another method guarded by the same lock. Without reentrancy the thread would be waiting for itself.

## Knowing when to back off

Now for what makes the extra `finally` worth writing. `ReentrantLock` has four ways to acquire it:

| Method | If the lock is held |
|---|---|
| `lock()` | waits as long as it takes, ignores interruption |
| `lockInterruptibly()` | waits, but `interrupt()` wakes it with an exception |
| `tryLock()` | does not wait, returns `false` at once |
| `tryLock(time, unit)` | waits no longer than the given time |

Let us look at the last three. The main thread holds the lock, and a second one tries to get it:

```java run jvm
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        ReentrantLock printer = new ReentrantLock();

        Thread guest = new Thread(() -> {
            System.out.println("at once: " + printer.tryLock());
            try {
                System.out.println("within 50 ms: "
                        + printer.tryLock(50, TimeUnit.MILLISECONDS));
                System.out.println("waiting until someone calls me");
                printer.lockInterruptibly();
                try {
                    System.out.println("we never get here");
                } finally {
                    printer.unlock();
                }
            } catch (InterruptedException e) {
                System.out.println("interrupted, off to print elsewhere");
            }
        });

        printer.lock();
        try {
            guest.start();
            while (guest.getState() != Thread.State.WAITING) {
                Thread.sleep(10);       // until the guest falls asleep
            }
            guest.interrupt();
            guest.join();
        } finally {
            printer.unlock();
        }
    }
}
```
```output
at once: false
within 50 ms: false
waiting until someone calls me
interrupted, off to print elsewhere
```

Notice that the main thread called `guest.join()` *without releasing* the lock. With `synchronized` that would be a guaranteed deadlock, as the guest would wait for the monitor for ever. Here it heard the interrupt and left.

`tryLock()` changes the way you think, too. "Busy" turns from a silent sleep into an ordinary branch of the program: show the user "sync in progress", skip an optional cache refresh, release the first lock and try again later. That last idea is exactly the cure for deadlock we saw in the lesson on it.

:::quiz
The "Refresh" button starts a synchronisation under a lock. If one is already running, a second press must simply do nothing. Which call fits?
- [ ] `lock()`
- [ ] `lockInterruptibly()`
- [x] `tryLock()`
- [ ] `tryLock(1, TimeUnit.HOURS)`
! `tryLock()` answers instantly whether the lock is free, so a superfluous press is over at once. The other options put the thread in the queue, and as soon as the first synchronisation ends, a second one that nobody needs any more starts.
:::

## Fairness and its price

Who gets the lock when it is released? The one who has been queueing longest, it would seem. Actually, no: a default `ReentrantLock` is **unfair**. A thread that happens to turn up at that very moment can snatch the lock ahead of the whole queue. This is called *barging*.

Why put up with it? Because waking a sleeping thread is slow: the scheduler has to notice it, switch context and warm up the cache. That takes microseconds, and the lock would sit idle all that time. A thread that is already running on a processor, on the other hand, can take the lock, do its short job and give it back before the first in the queue has finished rubbing its eyes.

```text
fair:      A ██░░░░░B ██░░░░░C ██       ░ waking up
unfair:    A ██D██░B ██D██░C ██         ██ work
```

If the order really does matter, write `new ReentrantLock(true)`. A fair lock favours the thread that has waited longest, so there is no starvation. Throughput drops noticeably, though, so fairness is switched on only when things go wrong without it.

> [!NOTE]
> Even a fair lock does not make the scheduler fair: it is still the operating system that decides who gets a processor. And `tryLock()` without a time takes a free lock at once no matter who is queueing, even if the lock is fair.

## Condition: a separate room for each reason

Back to the buffer. A producer waits for space to appear, a consumer waits for an item. Those are two *different* conditions, while a monitor has only one waiting room. That is why we had to wake everyone to be sure of waking the right one.

A `Condition` is a waiting room attached to a lock. And there can be several of them.

```java run jvm
import java.util.ArrayDeque;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static class Buffer {
        private final ArrayDeque<Integer> items = new ArrayDeque<>();
        private final int capacity;
        private final ReentrantLock lock = new ReentrantLock();
        private final Condition notFull = lock.newCondition();
        private final Condition notEmpty = lock.newCondition();

        Buffer(int capacity) {
            this.capacity = capacity;
        }

        void put(int item) throws InterruptedException {
            lock.lock();
            try {
                while (items.size() == capacity) notFull.await();
                items.addLast(item);
                notEmpty.signal();      // wake one consumer
            } finally {
                lock.unlock();
            }
        }

        int take() throws InterruptedException {
            lock.lock();
            try {
                while (items.isEmpty()) notEmpty.await();
                int item = items.removeFirst();
                notFull.signal();       // wake one producer
                return item;
            } finally {
                lock.unlock();
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Buffer buffer = new Buffer(3);
        Thread producer = new Thread(() -> {
            try {
                for (int i = 1; i <= 100; i++) buffer.put(i);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        producer.start();
        int sum = 0;
        for (int i = 0; i < 100; i++) sum += buffer.take();
        producer.join();
        System.out.println("sum: " + sum);
    }
}
```
```output
sum: 5050
```

The rules are the same as for `wait`, only the names differ: `await` instead of `wait`, `signal` instead of `notify`, `signalAll` instead of `notifyAll`. You may call them only while holding the lock. `await` releases the lock and goes to sleep in one indivisible step, and takes the lock again before it returns. The `while` around the waiting is compulsory as well: spurious wakeups have not gone anywhere, and while the woken thread was making its way to the lock, someone quicker may have taken the item.

```text
             queue for the lock
          ┌──────────────────┐
 lock() → │ P3 → C4          │ → [ lock: C1 ]
          └──────────────────┘       │
             ▲ signal moves          │ await()
             │ one thread here       ▼
      ┌──────┴───────┐      ┌────────────────┐
      │ notFull      │      │ notEmpty       │
      │ P1, P2       │      │ C2, C3         │
      └──────────────┘      └────────────────┘
```

The diagram shows an important detail. `signal` does not hand the lock to the woken thread. It only moves that thread from the waiting room to the common queue for the lock. Until the one who signalled calls `unlock()`, the woken thread gets no further.

> [!WARNING]
> Every Java object, a `Condition` included, has inherited `wait()` and `notify()` methods. It is very easy to call `notFull.wait()` instead of `notFull.await()`, and the compiler will not object. At run time you get an `IllegalMonitorStateException`, because you do not hold that object's monitor.

:::quiz
Why is it safe to call `signal()` in the buffer with two conditions, when the `synchronized` buffer had to call `notifyAll()`?
- [ ] `signal()` wakes all the threads, its name is just shorter
- [x] Only threads that this very event suits wait on each condition, so waking "the wrong one" is impossible
- [ ] `signal()` hands the lock straight to the woken thread
- [ ] A `Condition` has no spurious wakeups
! In a shared room `notify()` could wake another producer instead of a consumer, and the signal was lost. With separate queues only consumers sleep on `notEmpty`, and any of them can take the item. `signal()` does not hand over the lock, and spurious wakeups are possible here too, so the `while` stays.
:::

## What is inside: one number and a queue

`ReentrantLock` is written in ordinary Java, with no magic in the bytecode. It rests on the class `AbstractQueuedSynchronizer`, **AQS** for short. Its idea is so simple that it fits into two things:

- `state`, a single `int`. For a `ReentrantLock` it is the number of holds: 0 means free, 2 means the owner has entered twice.
- A queue of waiting threads, in the form of a doubly linked list.

To acquire the lock, then, is to change `state` from 0 to 1 indivisibly. One special processor instruction does it, compare-and-set, and a whole lesson is devoted to it a little further on. If it works, the thread goes off to do its job, and the operating system never even hears about the lock. If it does not, the thread adds itself to the queue and goes to sleep through `LockSupport.park()`. And `unlock()` returns `state` to zero and wakes the first in the queue.

To see how much work AQS takes on, let us write a lock of our own. All that is left for us is to say what the number means:

```java run jvm
import java.util.concurrent.locks.AbstractQueuedSynchronizer;

public class Main {
    static class TinyLock extends AbstractQueuedSynchronizer {
        @Override
        protected boolean tryAcquire(int ignored) {
            return compareAndSetState(0, 1);   // 0 → 1, if still 0
        }

        @Override
        protected boolean tryRelease(int ignored) {
            setState(0);
            return true;                       // the next may be woken
        }
    }

    static int counter = 0;

    public static void main(String[] args) throws InterruptedException {
        TinyLock lock = new TinyLock();
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 5_000; i++) {
                    lock.acquire(1);
                    try {
                        counter++;
                    } finally {
                        lock.release(1);
                    }
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(counter);
    }
}
```
```output
20000
```

Twelve lines of class, and we have a working lock with a queue, putting threads to sleep and waking them up. Admittedly, it is not reentrant and does not check the owner, so do not use it in real code. The same AQS underpins `Semaphore`, `CountDownLatch` and `ReentrantReadWriteLock`: each has one number, only its meaning differs.

> [!DEEP]
> Why is `counter++` safe here if `counter` is not `volatile`? The `state` field inside AQS is declared `volatile`. The write to `state` during `release` happens-before the read of that same `state` during the next `acquire`. Whatever a thread did before releasing the lock, the next owner will see. It is exactly the guarantee a monitor gives, only assembled from visible parts.

## Which to choose

| | `synchronized` | `ReentrantLock` |
|---|---|---|
| Release | automatic | by hand, in `finally` |
| Refusing to wait | no | `tryLock`, timeout, interruption |
| Fairness | no | optional |
| Wait conditions | one per object | as many as you like |
| Scope | one block | any, even different methods |
| State | visible in a thread dump | `isLocked()`, `getQueueLength()` |
| Virtual threads on Java 21 | pins the carrier | does not pin |

Speed is no argument here: on modern JVMs the two are close. So the advice is simple. Start with `synchronized`: you cannot forget to release it. Move to `ReentrantLock` once you need at least one feature from the right-hand column. The last row is about blocking for a long time under `synchronized` in virtual threads. As of Java 24 that limitation is gone, but in 21 it still applies.

:::exercise Three threads in a circle
Three threads print the letters `A`, `B`, `C` strictly in turn, four rounds. Each letter is printed with `System.out.print`, without spaces. When all the threads have finished, `main` prints a line break.

The starter has three conditions, one per thread, and a variable `turn` (0, 1 or 2) that says whose turn it is. Complete the method `print`: thread `me` waits on *its own* condition until its turn comes, prints the letter, passes the turn to the next thread and wakes exactly that one. Do not forget to release the lock.

@hint Wait in a loop: `while (turn != me) myTurn[me].await();`
@hint The number after `me` is `(me + 1) % 3`.
@hint All the work goes between `lock.lock()` and `finally { lock.unlock(); }`.

```java starter jvm
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static final ReentrantLock lock = new ReentrantLock();
    static final Condition[] myTurn = {
        lock.newCondition(), lock.newCondition(), lock.newCondition()
    };
    static int turn = 0;

    static void print(int me, String letter) throws InterruptedException {
        // TODO: lock, wait for our turn, print, pass the turn on
        System.out.print(letter);
    }

    public static void main(String[] args) throws InterruptedException {
        String[] letters = {"A", "B", "C"};
        Thread[] threads = new Thread[3];
        for (int t = 0; t < 3; t++) {
            int me = t;
            threads[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < 4; i++) print(me, letters[me]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        for (int t = 2; t >= 0; t--) threads[t].start();
        for (Thread thread : threads) thread.join();
        System.out.println();
    }
}
```
```java solution jvm
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static final ReentrantLock lock = new ReentrantLock();
    static final Condition[] myTurn = {
        lock.newCondition(), lock.newCondition(), lock.newCondition()
    };
    static int turn = 0;

    static void print(int me, String letter) throws InterruptedException {
        lock.lock();
        try {
            while (turn != me) myTurn[me].await();
            System.out.print(letter);
            turn = (me + 1) % 3;
            myTurn[turn].signal();
        } finally {
            lock.unlock();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        String[] letters = {"A", "B", "C"};
        Thread[] threads = new Thread[3];
        for (int t = 0; t < 3; t++) {
            int me = t;
            threads[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < 4; i++) print(me, letters[me]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        for (int t = 2; t >= 0; t--) threads[t].start();
        for (Thread thread : threads) thread.join();
        System.out.println();
    }
}
```
```output
ABCABCABCABC
```
:::

## Summary

- `ReentrantLock` gives the same mutual exclusion and visibility as `synchronized`, but you have to unlock it yourself, always in `finally`.
- `tryLock` and `lockInterruptibly` let you refuse to wait. That is the main reason to reach for an explicit lock.
- An unfair lock is faster, a fair one protects against starvation.
- A `Condition` is a separate waiting room for each reason. `await` goes in a `while`, and `signal` wakes exactly the one you need.
- Under the hood there is one number, `state`, a queue and `park`: that is AQS, the foundation of half the package.

Both of our locks let threads in one at a time, even if all of them only want to *read*. In the next lesson we relax that rule.
