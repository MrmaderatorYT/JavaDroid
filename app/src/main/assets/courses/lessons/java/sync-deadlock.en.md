# Deadlock: four conditions and cures

Olia transfers a hundred hryvnias to Petro. At the same instant Petro transfers fifty to Olia. The programmer has read everything about races and conscientiously protected the transfer: first a lock on the account we take from, then on the one we put into. Both locks are needed, because both balances change.

```java
void transfer(Account from, Account to, int sum) {
    synchronized (from) {
        synchronized (to) {
            from.balance -= sum;
            to.balance += sum;
        }
    }
}
```

The code passes its tests flawlessly, works for half a year, and then one day the bank freezes. No exceptions, no load on the processor, just silence. Two threads have taken one lock each and are waiting for the other, which their neighbour holds. Each is ready to give way *as soon as it gets its own*. This is a **deadlock**:

```text
              holds                       waits
 thread Olia ──────▶ [Olia's account]  ◀────── thread Petro
     │                                              │
     │ waits                                  holds │
     └─────────────▶ [Petro's account] ◀────────────┘
```

A race corrupts data; a deadlock corrupts nothing, it simply brings life to a halt. In a sense it is more honest: you can see it. Today we will catch one alive, take it apart into four ingredients, and learn to remove at least one of them.

## A deadlock under the microscope

For the hang to be certain, the threads must meet between the two locks: each has already taken its first and has not yet asked for its second. For this we take a `CountDownLatch(2)`, a latch with a counter: `await()` lets nobody past until `countDown()` has been called twice (more about it in the next chapter). We make the threads daemons, otherwise the program would never end. And we ask the JVM itself to watch for trouble: it knows how to look for cycles among locks.

```java run jvm
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;

public class Main {
    static class Account {
        int balance = 1000;
    }

    static final CountDownLatch bothInside = new CountDownLatch(2);

    static void meet() {
        bothInside.countDown();
        try {
            bothInside.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void transfer(Account from, Account to, int sum) {
        synchronized (from) {
            meet();                        // to be sure they collide
            synchronized (to) {
                from.balance -= sum;
                to.balance += sum;
            }
        }
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static String describe(ThreadInfo info) {
        return "  " + info.getThreadName() + ": " + info.getThreadState()
                + ", the lock is held by " + info.getLockOwnerName();
    }

    static void launch(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }

    public static void main(String[] args) {
        Account olya = new Account();
        Account petro = new Account();
        launch("Olia", () -> transfer(olya, petro, 100));
        launch("Petro", () -> transfer(petro, olya, 50));

        ThreadMXBean jvm = ManagementFactory.getThreadMXBean();
        long[] stuck = null;
        for (int i = 0; i < 500 && stuck == null; i++) {
            pause(10);
            stuck = jvm.findDeadlockedThreads();
        }
        if (stuck == null) {
            System.out.println("no deadlock");
            return;
        }
        System.out.println("threads trapped: " + stuck.length);
        Arrays.stream(jvm.getThreadInfo(stuck))
                .map(Main::describe).sorted()
                .forEach(System.out::println);
        System.out.println("balances: " + olya.balance
                + " and " + petro.balance);
    }
}
```
```output
threads trapped: 2
  Olia: BLOCKED, the lock is held by Petro
  Petro: BLOCKED, the lock is held by Olia
balances: 1000 and 1000
```

`findDeadlockedThreads` walks along the chain "thread → the lock it is waiting for → the owner of the lock → …" and looks for a ring in it. If it finds one, it returns the ids of the participants, and if there is no deadlock, `null`. Beyond that the JVM *does nothing*. In such a situation databases pick a victim and roll back its transaction, but Java cannot: we already know that there is no safe way to stop a thread by force. What remains is restarting the program.

A thread dump (`jstack` or `jcmd`) will tell you even more; it has a separate section at the end:

```text
Found one Java-level deadlock:
=============================
"Olia":
  waiting to lock monitor 0x...
  (object 0x..., a Main$Account),
  which is held by "Petro"

"Petro":
  waiting to lock monitor 0x...
  (object 0x..., a Main$Account),
  which is held by "Olia"
```

> [!NOTE]
> From outside, slow loading and a deadlock look alike. Telling them apart is easy: a deadlock uses no processor and will not pass by itself. Two dumps a few seconds apart will be identical. Bear in mind too that `findDeadlockedThreads` sees only platform threads; there are no virtual ones in its report.

:::quiz
If you remove `meet()` from `transfer`, what will happen to the deadlock?
- [ ] It will disappear: the threads will manage to take both locks together
- [x] It will become rare but remain possible
- [ ] It will turn into a race, and the balances will be corrupted
- [ ] The JVM will rearrange the locks into a safe order
! The meeting only guarantees that both threads find themselves between the two locks. Without it that interval is narrow, yet the scheduler can still wedge itself in there. The result is the worst kind of bug: absent in tests, present for users. The balances are not corrupted, because the locks do their job.
:::

## Four conditions

In 1971 Edward Coffman and his colleagues showed that a deadlock is possible only when four conditions hold *at the same time*:

1. **Mutual exclusion.** The resource cannot be shared: a lock is held by one thread only.
2. **Hold and wait.** A thread holds one thing and waits for another.
3. **No preemption.** A resource cannot be taken away from its owner; the owner gives it up itself.
4. **Circular wait.** There is a ring of threads in which each waits for the next.

The words "at the same time" are the key. It is enough to break *one* condition, and deadlock becomes impossible. Not unlikely: impossible. So there is no need to invent cures, there are exactly four kinds of them. Let us go through them, starting with the most useful.

## The first cure: lock ordering

We break the circular wait. If all threads take locks in *one and the same* order, a ring cannot form. The proof is short: number the locks. Everyone waits for a lock with a larger number than those they already have. Going round the ring, the numbers would have to keep growing and at the same time return to the beginning, and that cannot happen.

In the transfer the order was set by the arguments, so in the two calls it was opposite. Let us use something constant, the account number for instance:

```java run jvm
public class Main {
    static class Account {
        final int id;
        int balance = 100_000;
        Account(int id) { this.id = id; }
    }

    static void transfer(Account from, Account to, int sum) {
        if (from == to) return;
        Account first = from.id < to.id ? from : to;
        Account second = from.id < to.id ? to : from;
        synchronized (first) {               // always the smaller number
            synchronized (second) {
                from.balance -= sum;
                to.balance += sum;
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Account olya = new Account(1);
        Account petro = new Account(2);
        Thread there = new Thread(() -> {
            for (int i = 0; i < 50_000; i++) transfer(olya, petro, 3);
        });
        Thread back = new Thread(() -> {
            for (int i = 0; i < 50_000; i++) transfer(petro, olya, 2);
        });
        there.start();
        back.start();
        there.join();
        back.join();
        System.out.println("Olia: " + olya.balance);
        System.out.println("Petro: " + petro.balance);
    }
}
```
```output
Olia: 50000
Petro: 150000
```

A hundred thousand opposing transfers and not a single hang. The direction of the money and the order of the locks are different things, and it pays not to confuse them.

Ordering is the most common cure, because it costs nothing at run time. But once again it is an agreement that the compiler will not check. Write it down in a comment: "first `accountsLock`, then `journalLock`".

> [!DEEP]
> And what if the objects have no natural number? You can order them by `System.identityHashCode`, which does not change during an object's life. Now and then, though, it coincides for two different objects. For that case people keep a third, shared "tie-breaker" lock: when the hashes are equal, it is taken first, and then the order of the other two no longer matters. The technique is described in Brian Goetz's book *Java Concurrency in Practice*.

## The second cure: do not wait for ever

We break the second and third conditions: if you are not given the second lock, *give back the first*, take a breather and try again. `synchronized` cannot do that, it waits until the end of time. But the class `ReentrantLock` can: a lock object with the methods `lock()` and `unlock()`. A detailed talk about it comes in the next chapter; what interests us is the method `tryLock(time)`, which returns `false` if the lock did not become free in time.

```java run jvm
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static class Account {
        final ReentrantLock lock = new ReentrantLock();
        int balance = 1000;
    }

    static void transfer(Account from, Account to, int sum)
            throws InterruptedException {
        while (true) {
            if (from.lock.tryLock(10, TimeUnit.MILLISECONDS)) {
                try {
                    if (to.lock.tryLock(10, TimeUnit.MILLISECONDS)) {
                        try {
                            from.balance -= sum;
                            to.balance += sum;
                            return;
                        } finally {
                            to.lock.unlock();
                        }
                    }
                } finally {
                    from.lock.unlock();      // no luck, give it back
                }
            }
            Thread.sleep(ThreadLocalRandom.current().nextInt(1, 5));
        }
    }

    static Thread start(Account from, Account to, int sum) {
        Thread thread = new Thread(() -> {
            try {
                for (int i = 0; i < 100; i++) transfer(from, to, sum);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.start();
        return thread;
    }

    public static void main(String[] args) throws InterruptedException {
        Account olya = new Account();
        Account petro = new Account();
        Thread there = start(olya, petro, 3);
        Thread back = start(petro, olya, 2);
        there.join();
        back.join();
        System.out.println(olya.balance + " and " + petro.balance);
    }
}
```
```output
900 and 1100
```

The lock order here is deliberately "wrong", and the program is alive. The price is noticeable: three times as much code, and there are retries. And notice the *random* pause. If it were always the same, the two could keep retreating and advancing in step for ever, like passers-by in a narrow corridor. That is a different illness, livelock, and the next lesson is about it.

Use this method when an order cannot be established: the locks come from different libraries, or it is better to show the user "try again later" than to stay silent.

:::quiz
A team introduced a rule: every thread always takes all the locks it needs in alphabetical order of their names. Which of Coffman's conditions does this break?
- [ ] Mutual exclusion
- [ ] Hold and wait
- [ ] No preemption
- [x] Circular wait
! The locks still belong to one thread each, nobody takes them away, and a thread can still hold "A" while waiting for "B". But a ring is impossible: in it someone would have to hold "B" and wait for "A", and the rule forbids that.
:::

## The third cure: one lock or none

We break the second condition directly: do not hold one thing while waiting for another. The simplest way is to take *one* lock for the whole bank. Transfers will line up in a queue, but there is no second lock, so there is no deadlock either. For an app where a transfer happens once a minute this is an excellent solution. You add complexity when measurements have shown that you must.

And the first condition disappears if you get rid of locks altogether: immutable data, confinement to one thread, atomic classes. The familiar cures from the lesson on races, and here too they are the best.

## A treacherous case: foreign code under a lock

Transfers are easy to check, because both locks are visible side by side. More often a deadlock hides behind a method call:

```java
class Player {
    synchronized void nextTrack() {
        current++;
        listener.onTrackChanged(current);   // and what is in there?
    }
    synchronized int position() { return current; }
}

class Screen implements TrackListener {
    synchronized void onTrackChanged(int track) { redraw(track); }
    synchronized void refresh() { redraw(player.position()); }
}
```

Neither class takes two locks. Yet `nextTrack` holds the lock of `Player` and, through the listener, asks for the lock of `Screen`. And `refresh` holds `Screen` and asks for `Player`. The ring has closed, although you cannot see it in any one file.

Hence a rule: **do not call foreign code while holding a lock**. Foreign means listeners, lambdas that were passed to you, methods of other synchronized objects. A call made without a lock is called an *open call*. Change the state under the lock, make a copy of what you need, leave, and only then call:

```java
void nextTrack() {
    int now;
    synchronized (this) {
        now = ++current;             // only our own business
    }
    listener.onTrackChanged(now);    // no lock any more
}
```

> [!TIP]
> In a code review, look for nesting: `synchronized` inside `synchronized`, and calls to unfamiliar methods between the braces of a lock. If you cannot answer within ten seconds in what order the locks are taken, nobody can.

## Philosophers at dinner

The best-known parable about deadlock belongs to Edsger Dijkstra. Five philosophers sit at a round table. Between neighbours lies one fork, so there are five of those too. To eat, you need *two*: the left and the right. A philosopher thinks, then takes the left fork, then the right one, eats, and puts both down.

```text
              P0
        f0          f1
     P4                P1
        f4          f2
          P3     P2
              f3
```

One day all five got hungry at the same time. Each took the left fork. There are no right ones left on the table: each is in a neighbour's hand. Everyone waits politely. This is the same transfer, only the ring has five threads instead of two.

You know the cures. Number the forks and agree to take the one with the *smaller* number first. The first four will not even notice, for them the left one is smaller anyway. But the last, who sits between forks 4 and 0, will begin with the right one. The ring has been broken by a single stubborn philosopher. In the exercise you will do it yourself.

:::exercise Feed the philosophers
At the moment every philosopher takes the left fork first, then the right one, and the program hangs (the watchman in `main` notices this after two seconds). Change the method `dine` so that a philosopher first takes the fork with the *smaller* number and then the one with the larger. Leave everything else.

The fork to the left of philosopher `id` has the number `id`, the one to the right has `(id + 1) % 5`. The program should print `everyone has eaten: 15`.

@hint Compute `int low = Math.min(left, right);` and `int high = Math.max(left, right);`.
@hint The locks are then taken like this: `synchronized (forks[low])`, and inside it `synchronized (forks[high])`.

```java starter jvm
public class Main {
    static final Object[] forks = new Object[5];
    static final Object counterLock = new Object();
    static int meals = 0;

    static void dine(int id) {
        int left = id;
        int right = (id + 1) % 5;
        synchronized (forks[left]) {          // TODO: change the order
            pause(10);
            synchronized (forks[right]) {
                synchronized (counterLock) { meals++; }
            }
        }
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        for (int i = 0; i < 5; i++) forks[i] = new Object();
        Thread[] philosophers = new Thread[5];
        for (int i = 0; i < 5; i++) {
            int id = i;
            philosophers[i] = new Thread(() -> {
                for (int k = 0; k < 3; k++) dine(id);
            });
            philosophers[i].setDaemon(true);
            philosophers[i].start();
        }
        long deadline = System.nanoTime() + 2_000_000_000L;
        for (Thread philosopher : philosophers) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            philosopher.join(Math.max(1, left));
            if (philosopher.isAlive()) {
                System.out.println("stuck with forks in their hands");
                return;
            }
        }
        System.out.println("everyone has eaten: " + meals);
    }
}
```
```java solution jvm
public class Main {
    static final Object[] forks = new Object[5];
    static final Object counterLock = new Object();
    static int meals = 0;

    static void dine(int id) {
        int left = id;
        int right = (id + 1) % 5;
        int low = Math.min(left, right);
        int high = Math.max(left, right);
        synchronized (forks[low]) {
            pause(10);
            synchronized (forks[high]) {
                synchronized (counterLock) { meals++; }
            }
        }
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        for (int i = 0; i < 5; i++) forks[i] = new Object();
        Thread[] philosophers = new Thread[5];
        for (int i = 0; i < 5; i++) {
            int id = i;
            philosophers[i] = new Thread(() -> {
                for (int k = 0; k < 3; k++) dine(id);
            });
            philosophers[i].setDaemon(true);
            philosophers[i].start();
        }
        long deadline = System.nanoTime() + 2_000_000_000L;
        for (Thread philosopher : philosophers) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            philosopher.join(Math.max(1, left));
            if (philosopher.isAlive()) {
                System.out.println("stuck with forks in their hands");
                return;
            }
        }
        System.out.println("everyone has eaten: " + meals);
    }
}
```
```output
everyone has eaten: 15
```
:::

## Summary

- A deadlock is a ring of threads where each holds what the next is waiting for. It will not pass by itself, and the JVM will not break it.
- Four conditions are needed at once: mutual exclusion, hold and wait, no preemption, circular wait. Break any one.
- The best cure is one lock order for everybody. The fallback is `tryLock` with a limit and a random pause.
- Do not call foreign code under a lock: the ring may close through a listener.
- `jstack`, `jcmd` and `ThreadMXBean.findDeadlockedThreads()` will help you find a deadlock.

In a deadlock the threads sleep. But it is possible not to sleep for a minute, to work diligently, and still not move an inch. The last lesson of the chapter is about these stranger illnesses.
