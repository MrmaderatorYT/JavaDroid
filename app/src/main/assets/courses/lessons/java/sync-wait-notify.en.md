# wait, notify and condition waiting

A baker bakes pies, and customers take them away. There is one shelf, and a small one: when it is empty, the customer waits; when it is full, the baker waits. How should the customer wait?

You have already seen the first attempt: look at the shelf in a loop until something appears. This is **busy waiting**, and it burns a core and the battery only to make sure, a thousand times a millisecond, that nothing has changed. The second attempt is to sleep between looks. Then you have to guess the pause. A short one wastes the processor, a long one delays the customer.

Both attempts have the same flaw: the customer keeps *asking*, when they could have asked to be *called*. The `synchronized` lock will not help here. It can wait until the room is free, but it cannot wait until *something in the room changes*.

## The waiting room

Besides its key, every monitor has a **wait set**: a little room where threads sleep until they are called. Three methods of the class `Object` control it:

- `wait()`: give up the monitor, fall asleep in the little room, and after waking up *take the monitor again* and return;
- `notify()`: wake one thread, which one is not specified;
- `notifyAll()`: wake them all.

```text
                      the object's monitor
 new threads     ┌───────────────────────┐
 ──────────────▶ │ one thread in the room│
 queue (BLOCKED) └──────┬─────────▲──────┘
        ▲               │ wait()  │ took the key again
        │               ▼         │
        │        ┌────────────────┴──────┐
        │        │ wait set              │
        └────────│ (WAITING)             │
        notify() └───────────────────────┘
```

The most important words here are "give up". `Thread.sleep` falls asleep with the key in its pocket, while `wait` returns the key. If it did not, the baker could never come in and put down a pie. What is more, it gives up the monitor and falls asleep in *one indivisible action*, and we will see in a moment why that matters so much.

You can call these methods only while holding the monitor of that same object. Otherwise there is an exception:

```java run jvm throws
public class Main {
    public static void main(String[] args) {
        Object shelf = new Object();
        shelf.notify();
    }
}
```
```output
Exception in thread "main" java.lang.IllegalMonitorStateException: current thread is not owner
	at java.base/java.lang.Object.notify(Native Method)
	at Main.main(Main.java:4)
```

Why so strict? Imagine that `wait` could be called without a lock. The customer looks: the shelf is empty. The customer decides to fall asleep but *has not fallen asleep yet*. At this very moment the baker puts down a pie and calls: "Ready!". Nobody is asleep, and the call flies past. The customer falls asleep, now for ever. This is a **lost wakeup**. The lock closes the gap: checking the shelf and falling asleep become one section, and the baker cannot wedge in between them.

## A signal is not stored

You can lose a signal with a lock too, if you think of `notify` in the wrong way. It leaves no note. If the little room is empty, the call vanishes without a trace:

```java run jvm
public class Main {
    static final Object bell = new Object();
    static boolean ready = false;

    public static void main(String[] args) throws InterruptedException {
        synchronized (bell) {
            ready = true;
            bell.notifyAll();              // nobody is waiting yet
        }

        long start = System.nanoTime();
        synchronized (bell) {
            bell.wait(150);                // waiting for nothing
        }
        long waited = (System.nanoTime() - start) / 1_000_000;
        System.out.println("no condition: slept the whole time: "
                + (waited >= 140));

        synchronized (bell) {
            while (!ready) bell.wait();    // waiting for a CONDITION
            System.out.println("with a condition: no need to wait");
        }
    }
}
```
```output
no condition: slept the whole time: true
with a condition: no need to wait
```

Hence the main rule of the lesson. **You wait not for a signal but for a condition.** A condition is ordinary data under a lock: `ready`, the size of a queue, the number of pies. Data does not go anywhere, however many times you check it. And `notify` merely says: "something has changed, check again".

## Why while and not if

So the form of waiting is always the same:

```java
synchronized (lock) {
    while (!condition) {
        lock.wait();
    }
    // here the condition is true and we hold the lock
}
```

Beginners often write `if`: I was woken up, so the condition must hold. Let us check. Two customers are waiting at an empty shelf, and the baker brings *one* pie and calls everybody:

```java run jvm
public class Main {
    static final Object shelf = new Object();
    static int pies = 0;

    static void buyWithIf(String who) {
        synchronized (shelf) {
            try {
                if (pies == 0) shelf.wait();        // the mistake: if
                pies--;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread olya = new Thread(() -> buyWithIf("Olia"));
        Thread petro = new Thread(() -> buyWithIf("Petro"));
        olya.start();
        petro.start();
        while (olya.getState() != Thread.State.WAITING
                || petro.getState() != Thread.State.WAITING) {
            Thread.sleep(1);
        }
        synchronized (shelf) {
            pies = 1;
            shelf.notifyAll();
        }
        olya.join();
        petro.join();
        System.out.println("pies on the shelf: " + pies);
    }
}
```
```output
pies on the shelf: -1
```

Both woke up, but there is only one key, so they go in one after the other. The first took the pie. The second went in, confident of having been called for a reason, and took what was not there. Between the call and the return from `wait` time passes, and the world manages to change. So the condition has to be checked *again*, now with the key in hand. That is exactly what `while` does.

There are three reasons to use a loop:

1. between waking up and acquiring the monitor, another thread may have spoiled the condition, as here;
2. you may have been woken because of a completely different event on the same object;
3. the specification allows **spurious wakeups**, when `wait` returns for no reason at all. It happens rarely, but it is permitted, and reliable code allows for it.

:::quiz
What state is a thread in right after `notify()` has woken it, while the thread that called has not yet left its `synchronized`?
- [ ] `RUNNABLE`: it is already executing the line after `wait()`
- [ ] `WAITING`, until the time slice runs out
- [x] `BLOCKED`: it has woken up but must wait for the monitor
- [ ] `TIMED_WAITING`, because it waits for a limited time
! `notify` does not hand over the key. The caller calmly finishes its section. The woken thread joins the ordinary queue for the monitor, that is, `BLOCKED`, on equal terms with everybody else. It has no advantage over newcomers.
:::

## A shelf of our own making

Now let us put together the whole thing, a **bounded buffer**. This is the classic producer–consumer scheme:

```java run jvm
public class Main {
    static class Shelf {
        private final Object[] places = new Object[3];
        private int head, size;              // guarded by this

        synchronized void put(Object pie) throws InterruptedException {
            while (size == places.length) wait();     // full
            places[(head + size) % places.length] = pie;
            size++;
            notifyAll();                     // someone may want food
        }

        synchronized Object take() throws InterruptedException {
            while (size == 0) wait();                 // empty
            Object pie = places[head];
            places[head] = null;
            head = (head + 1) % places.length;
            size--;
            notifyAll();                     // someone may want space
            return pie;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Shelf shelf = new Shelf();
        int[] sums = new int[2];
        Thread[] buyers = new Thread[2];
        for (int b = 0; b < 2; b++) {
            int id = b;
            buyers[b] = new Thread(() -> {
                try {
                    for (int i = 0; i < 500; i++) {
                        sums[id] += (Integer) shelf.take();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            buyers[b].start();
        }
        for (int n = 1; n <= 1000; n++) shelf.put(n);     // the baker
        for (Thread buyer : buyers) buyer.join();
        System.out.println("sum of the numbers: " + (sums[0] + sums[1]));
    }
}
```
```output
sum of the numbers: 500500
```

A thousand pies passed through three places, and not one was lost or doubled (1 + 2 + … + 1000 = 500500). The position in the array goes round in a circle, a trick you have seen in `ArrayDeque`.

Notice a side benefit. A full shelf *slows the baker down*. If there were unlimited space, a fast producer would fill all the memory while slow consumers were digging their way through. This phenomenon is called **backpressure**, and here the bound on the buffer is a virtue, not a flaw.

## notify or notifyAll?

`notifyAll` wakes everybody, although there is only one pie. The rest will wake up, check the condition and fall asleep again. Would `notify` not be better? It is, while all goes well. But here is how it lets us down with our shelf, where customers and bakers sleep in the same little room:

```text
 a shelf with 1 place
 asleep in the little room: customer C1, baker B1

 1. customer C2 took the last pie, the shelf is empty
 2. C2 calls notify()  → the system wakes... C1
 3. C1 looks: empty. Falls asleep again
 4. the signal is spent. B1, the one to wake, sleeps on
 5. C1 waits for a baker, the baker for a signal. The end
```

Everyone is asleep and there is nobody to wake them. (How did a customer and a baker end up in the little room together? C1 and C2 were sleeping by the empty shelf. Another baker put down a pie and woke only C2. While C2 was waiting for the key, B1 saw the shelf full and fell asleep too.) `notify` is safe only when two conditions hold at once: everyone waiting is waiting *for the same thing*, and one change is of use to *exactly one* of them. In all other cases use `notifyAll`. Superfluous wakeups cost microseconds, a lost one costs a hang. A more precise tool, separate little rooms for bakers and customers, will appear in the next chapter under the name `Condition`.

:::quiz
Why does `take()` in our shelf call `notifyAll()`, although it has added nothing?
- [ ] To wake the other customers: perhaps there will be some for them too
- [x] A place has been freed, and a baker may have been waiting for it
- [ ] Without this call the monitor will not be released on leaving the method
- [ ] To protect against spurious wakeups
! The rule is simple: if you changed data on which *somebody's* condition depends, call them. The size went down, so the condition "the shelf is full" may have become false. The monitor is released by itself on leaving the method, and against spurious wakeups `while` is the protection.
:::

## Waiting, but not for ever

`wait(ms)` limits the waiting. But, like `join(ms)`, it does not say why it returned: a call, a timeout or a spurious wakeup. So correct waiting with a limit computes the time left until a deadline, exactly like `joinAll` from the previous chapter:

```java
synchronized boolean awaitReady(long millis)
        throws InterruptedException {
    long deadline = System.nanoTime() + millis * 1_000_000;
    while (!ready) {
        long left = (deadline - System.nanoTime()) / 1_000_000;
        if (left <= 0) return false;       // time is up
        wait(left);
    }
    return true;
}
```

Interruption works too: `interrupt()` wakes a thread in `wait`, and the thread first *takes the monitor again* and only then throws `InterruptedException`. So even in a `catch` block inside `synchronized` the data remains protected.

> [!WARNING]
> `wait` gives up only the monitor of the object it was called on. If the thread holds one more lock, that one stays locked for the whole of the sleep. If someone has to pass through the second lock in order to call us, we have a hang. Do not call `wait` with two locks in your hands.

## And now forget it (almost)

How many traps there were in two short methods: the lock, the loop, the order of checks, `notify` versus `notifyAll`, the remaining time. As long ago as 2008, in the second edition of *Effective Java*, Joshua Bloch advised using ready-made higher-level tools in new code. Our shelf has long been in the library, it is called `ArrayBlockingQueue`, and bakers and customers wait there in separate little rooms:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        var shelf = new java.util.concurrent.ArrayBlockingQueue<Integer>(3);
        int stop = -1;                       // an agreed sign for "closed"

        Thread baker = new Thread(() -> {
            try {
                for (int n = 1; n <= 5; n++) shelf.put(n * 10);
                shelf.put(stop);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        baker.start();

        for (int pie = shelf.take(); pie != stop; pie = shelf.take()) {
            System.out.println("bought " + pie);
        }
        System.out.println("the bakery is closed");
    }
}
```
```output
bought 10
bought 20
bought 30
bought 40
bought 50
the bakery is closed
```

So why did we spend a whole lesson on `wait`? First, it turns up in existing code, and you need to be able to read and repair it. Second, the idea "wait for a condition in a loop under a lock" never changes. It is the same in `Condition`, in POSIX, in Go and in Rust. Third, when you see `WAITING (on object monitor)` in a thread dump, you will know what to look for: who was supposed to call, and why they did not.

> [!DEEP]
> Why do `wait` and `notify` live in the class `Object` and not in a separate lock class? Because in 1995 it was decided to build a monitor into *every* object. The idea comes from the work of Brinch Hansen and Tony Hoare in the 1970s. The solution is simple but wasteful: the vast majority of objects never become a lock, yet even strings get the methods `wait` and `notify`. In the package `java.util.concurrent` locks are already separate classes.

:::exercise One, two, three
Three threads must print in turn: the first `one`, the second `two`, the third `three`, and so twice over. The order must be exact whatever sequence the system starts them in (`main` deliberately starts them backwards).

Complete the method `play(int id, String word)` of the class `Turns`. The field `turn` says whose turn it is (0, 1 or 2). The method waits for its turn, prints the word, passes the turn to the next one and calls the others.

@hint Wait for the condition in a loop: `while (turn != id) wait();`
@hint After two comes zero: `turn = (turn + 1) % 3;`
@hint You need `notifyAll()` here: two are asleep, and `notify()` could wake the wrong one.

```java starter jvm
public class Main {
    static class Turns {
        private int turn = 0;

        synchronized void play(int id, String word)
                throws InterruptedException {
            System.out.println(word);   // TODO: wait for your turn
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Turns turns = new Turns();
        String[] words = {"one", "two", "three"};
        Thread[] threads = new Thread[3];
        for (int i = 2; i >= 0; i--) {
            int id = i;
            threads[i] = new Thread(() -> {
                try {
                    for (int k = 0; k < 2; k++) turns.play(id, words[id]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[i].start();
            Thread.sleep(20);
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```java solution jvm
public class Main {
    static class Turns {
        private int turn = 0;

        synchronized void play(int id, String word)
                throws InterruptedException {
            while (turn != id) wait();
            System.out.println(word);
            turn = (turn + 1) % 3;
            notifyAll();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Turns turns = new Turns();
        String[] words = {"one", "two", "three"};
        Thread[] threads = new Thread[3];
        for (int i = 2; i >= 0; i--) {
            int id = i;
            threads[i] = new Thread(() -> {
                try {
                    for (int k = 0; k < 2; k++) turns.play(id, words[id]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[i].start();
            Thread.sleep(20);
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```output
one
two
three
one
two
three
```
:::

## Summary

- `wait` gives up the monitor, falls asleep, and takes the monitor again before returning. `sleep` does not give up the monitor.
- You can call `wait` and `notify` only while holding the monitor of that same object.
- Wait for a condition in a `while` loop: signals are not stored, a wakeup may be spurious, and someone else may spoil the condition.
- `notifyAll` is the safe choice; `notify` is appropriate only when everyone is waiting for the same thing.
- A bounded buffer not only passes data along but also holds back a producer that is too fast.
- In new code use `BlockingQueue` and other ready-made tools.

We have just seen all the threads fall asleep waiting for each other. That was because of a lost signal. But for eternal sleep two ordinary locks, taken in a different order, are quite enough. It is time for deadlock.
