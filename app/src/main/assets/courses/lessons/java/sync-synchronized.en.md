# synchronized and monitors

In the last lesson we wrapped `counter++` in `synchronized` and the counter became exact. Let us try to repeat the success. The programmer did everything "by the book": the keyword is in place, the code is inside the block.

```java run jvm
public class Main {
    static int counter = 0;

    static void sell() {
        Object lock = new Object();
        for (int i = 0; i < 100_000; i++) {
            synchronized (lock) {
                counter++;
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread first = new Thread(Main::sell);
        Thread second = new Thread(Main::sell);
        first.start();
        second.start();
        first.join();
        second.join();
        System.out.println(counter);
    }
}
```
```output any
158803
```

Wrong again. There is a lock but no protection. To see why, we have to answer a question that beginners often skip: *what exactly* does `synchronized` lock?

## The lock hangs on an object

`synchronized` does not lock code. It locks the **object** named in the parentheses. Every Java object has an invisible built-in lock, a **monitor**, and only one thread at a time can hold it.

```text
 synchronized (lock) {     1. take the monitor of lock;
                              taken? wait (BLOCKED)
     counter++;            2. work
 }                         3. give the monitor back
```

Imagine a room whose key hangs on a hook. The hook is the object. Whoever takes the key goes in. In the broken program `new Object()` is created inside the method, so each thread brought *its own hook with its own key*. Both politely unlock, walk in, and meet in the same room.

Hence the main rule: **everyone who works with the shared data must take one and the same lock**. A lock does not protect data physically, it does so by agreement. If somewhere in the program someone changes `counter` without `synchronized`, the JVM will not stop them or even warn them.

:::quiz
Thread A is inside `synchronized (account) { ... }`. Thread B executes `account.balance = 0;` without any `synchronized`. What happens?
- [ ] B waits until A leaves the block
- [x] B changes the field at once
- [ ] There is an `IllegalMonitorStateException`
- [ ] The compiler does not allow access to a field of a locked object
! A monitor stops only those who themselves try to take it. Ordinary access to fields does not check the lock. So everyone who touches the data needs discipline, and the field is best hidden behind `private`.
:::

## A synchronized method

It is convenient to keep a lock and the data it protects in one object. There is a short form for this, the word `synchronized` in the method header:

```java run jvm
public class Main {
    static class Account {
        private long balance;

        synchronized void deposit(long sum) {
            balance += sum;
        }

        synchronized boolean withdraw(long sum) {
            if (balance < sum) return false;     // checked
            balance -= sum;                      // and acted, indivisibly
            return true;
        }

        synchronized long balance() {
            return balance;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Account account = new Account();
        account.deposit(1000);
        int[] served = new int[2];
        Thread[] clients = new Thread[2];
        for (int c = 0; c < 2; c++) {
            int id = c;
            clients[c] = new Thread(() -> {
                for (int i = 0; i < 900; i++) {
                    if (account.withdraw(1)) served[id]++;
                }
            });
            clients[c].start();
        }
        for (Thread client : clients) client.join();
        System.out.println("paid out: " + (served[0] + served[1]));
        System.out.println("left: " + account.balance());
    }
}
```
```output
paid out: 1000
left: 0
```

Together the clients asked for 1800 and received exactly 1000. How much each of them got depends on the scheduler, but the total is always exact.

Whose monitor does such a method take? For an ordinary method it is `this`, the account itself. A `static` method has no `this`, so the class object is taken, `Main.class`. Let us check with `Thread.holdsLock`, which says whether the current thread holds the monitor of a given object:

```java run
public class Main {
    synchronized void instance() {
        System.out.println("instance method: this=" + Thread.holdsLock(this)
                + ", class=" + Thread.holdsLock(Main.class));
    }

    static synchronized void common() {
        System.out.println("static method:   class="
                + Thread.holdsLock(Main.class));
    }

    public static void main(String[] args) {
        new Main().instance();
        common();
        System.out.println("outside methods: "
                + Thread.holdsLock(Main.class));
    }
}
```
```output
instance method: this=true, class=false
static method:   class=true
outside methods: false
```

Several consequences follow, and they often surprise people:

- two threads can execute a synchronized method of *different* objects at the same time, because the locks are different;
- two *different* synchronized methods of one object do not run at the same time, because the lock is shared;
- `static synchronized` and plain `synchronized` do not get in each other's way. If both touch a static field, you have a race.

> [!WARNING]
> Reading has to be synchronised too. The method `balance()` merely returns a number, and it is tempting to take the lock off "for speed". Do not. Without the lock a reader may see an intermediate state, or even a hopelessly stale value. Why stale, the next lesson will explain.

## The same key twice

A synchronized method calls another synchronized method of the same object. The first already holds the lock. Will the thread not block itself?

```java run
public class Main {
    private int level;

    synchronized void outer() {
        level++;
        System.out.println("outer, level " + level);
        inner();
        System.out.println("still holding: " + Thread.holdsLock(this));
    }

    synchronized void inner() {
        level++;
        System.out.println("inner, level " + level);
    }

    public static void main(String[] args) {
        new Main().outer();
    }
}
```
```output
outer, level 1
inner, level 2
still holding: true
```

No. Monitors in Java are **reentrant**: they remember their owner and a count of entries. The owner goes in as many times as it likes, the count grows, and the lock is released when it returns to zero. Without this you could not even call `super.method()` from a synchronized method.

And what if an exception happens inside? The lock will be released. However many ways lead out of the block (the end, `return`, `break`, an exception), the monitor is released on every one of them. You cannot leave with the key in your pocket:

```java run jvm
Object room = new Object();
try {
    synchronized (room) {
        throw new IllegalStateException("fire");
    }
} catch (IllegalStateException e) {
    System.out.println(e.getMessage() + ", I have the key: "
            + Thread.holdsLock(room));
}
Thread next = new Thread(() -> {
    synchronized (room) {
        System.out.println("the next one came in");
    }
});
next.start();
next.join();
```
```output
fire, I have the key: false
the next one came in
```

Convenient, but remember the story of `stop()`. The lock has been released, and what about the data? If the exception happened in the middle of a change, the next one will walk in and see a mess. So inside a critical section check and compute first, and change the fields at the end, when there is nothing left to fail.

## What the compiler generated

The two forms look different in bytecode. A block turns into a pair of instructions, while a method only gets a flag that the JVM takes note of when the method is called:

```text
synchronized (lock) { ... }        synchronized void run()

  aload      lock                    flags: ACC_SYNCHRONIZED
  monitorenter                       (no monitorenter,
  ...                                 JVM takes the lock)
  monitorexit      ← normal exit
  goto  next
  monitorexit      ← exit by exception
  athrow
```

There are two `monitorexit` instructions. The compiler added the second to the exception table, like an invisible `finally`. That is where the guarantee "the key will always be returned" comes from.

> [!DEEP]
> Where exactly does an object keep its lock? The header of every object has a service field, the **mark word**. A few of its bits describe the state of the lock. As long as nobody is fighting over the object, locking takes a single atomic change of those bits, without any call to the operating system. Only when a rival appears (or someone calls `wait`) does the JVM "inflate" the lock: it creates a separate monitor object with a queue, where threads really sleep. So `synchronized` without contention costs very little, and the old advice "avoid it, it is slow" is out of date. What is expensive is not the pair of braces but the queue in front of them.

## Locks better not taken

Any object can be a lock, but not every one is suitable.

**A wrapper number.** The code below tries to lock the counter itself:

```java
Integer count = 0;
synchronized (count) {
    count++;            // count now refers to a DIFFERENT object
}
```

`Integer` is immutable, so `count++` creates a new number and puts a reference to it in the variable. After every increment the hook with the key moves, and the threads grab different locks. On top of that, small `Integer` values come from a cache shared by the whole program. The compiler warns about this: `attempt to synchronize on an instance of a value-based class`.

**A string literal.** Two classes that have never met both wrote `synchronized ("lock")`. Literals are interned, remember? So it is the same object:

```java run
public class Main {
    static class Printer {
        private final String lock = "lock";
        void print(Runnable inside) {
            synchronized (lock) { inside.run(); }
        }
    }

    static class Network {
        private final String lock = "lock";
        boolean blocked() { return Thread.holdsLock(lock); }
    }

    public static void main(String[] args) {
        Network network = new Network();
        new Printer().print(() -> System.out.println(
                "the printer locked the network: " + network.blocked()));
    }
}
```
```output
the printer locked the network: true
```

**A public object, `this` included.** When the lock is the object itself, any outsider can take it: `synchronized (account) { Thread.sleep(60_000); }`. The account goes silent for a minute, although there is not a single mistake in your class. That is why library code customarily uses a **private lock**:

```java
class Account {
    private final Object lock = new Object();   // the hook is inside
    private long balance;

    void deposit(long sum) {
        synchronized (lock) {
            balance += sum;
        }
    }
}
```

The word `final` matters here. If the field could be reassigned, one day someone would change the hook while others were still holding the old key. And `null` cannot be a lock: `synchronized (null)` ends in a `NullPointerException`.

:::quiz
A class has two independent fields, `errors` and `downloads`. Different threads increment them, and both methods are `synchronized`. The code is correct. What will switching to two private locks, a separate one for each field, give?
- [ ] Nothing: there is only one lock in the program anyway
- [ ] A race will appear, because one object needs one lock
- [x] Threads that change different fields will stop waiting for each other
- [ ] The program will stop compiling: `synchronized` accepts only `this`
! A lock protects data, not an object. If the fields are not tied to each other by any rule, they can be given different locks. If they were tied (say, `total` always equals the sum of the two), the lock would have to be shared.
:::

## How much to lock

A lock protects an **invariant**, a rule that must always be true: "the balance is not negative", "the start of the range is no greater than the end". All the fields tied by a rule must change in one critical section and under one lock. If you cut it in half, somebody will see the broken rule in the gap.

On the other hand, you should not keep anything superfluous inside. While one thread in the room sleeps, downloads a file or prints a report, the rest stand idle. Let us compare:

```java run jvm
public class Main {
    static final Object lock = new Object();
    static int total = 0;

    static int slowDownload() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return 1;
    }

    static void wide() {
        synchronized (lock) {
            total += slowDownload();       // all wait for the download
        }
    }

    static void narrow() {
        int piece = slowDownload();        // all at once, no lock
        synchronized (lock) {
            total += piece;                // an instant
        }
    }

    static long measure(Runnable task) throws InterruptedException {
        Thread[] threads = new Thread[5];
        long start = System.nanoTime();
        for (int i = 0; i < 5; i++) {
            threads[i] = new Thread(task);
            threads[i].start();
        }
        for (Thread thread : threads) thread.join();
        return (System.nanoTime() - start) / 1_000_000;
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("wide section:   " + measure(Main::wide) + " ms");
        System.out.println("narrow section: " + measure(Main::narrow) + " ms");
        System.out.println("total: " + total);
    }
}
```
```output any
wide section:   264 ms
narrow section: 54 ms
total: 10
```

Both variants are correct, but the first turned five threads into one. This is Amdahl's law in action: everything under the lock is the sequential part. The guideline is: *everything the invariant needs goes inside, everything slow goes outside*. And never wait for the network, a disk or the user while holding a lock.

> [!TIP]
> Write the agreement down. The line `// guarded by lock` next to a field costs five seconds and will save a week for whoever adds a new method in six months. There is even an annotation, `@GuardedBy("lock")`, from static analysis libraries, which tools can check.

:::exercise A wallet that does not lose money
A wallet has two pockets, `cash` and `card`, together always 1000. Two threads move money back and forth, and an auditor constantly checks the sum. At the moment the auditor sees violations, because the methods are not protected.

Make the class `Wallet` thread-safe with a *private* lock. The method `move` transfers `sum` from cash to the card (a negative number goes the other way). If one of the pockets would become negative as a result, it changes nothing. The method `total` returns the sum of the pockets. The printing in `main` is ready.

@hint Declare `private final Object lock = new Object();`.
@hint The check and both changes must be in one block.
@hint The auditor needs the lock too: `total()` reads two fields, and `move` can step in between the reads.

```java starter jvm
public class Main {
    static class Wallet {
        private int cash = 500;
        private int card = 500;

        void move(int sum) {              // TODO: protect
            if (cash - sum < 0 || card + sum < 0) return;
            cash -= sum;
            card += sum;
        }

        int total() {                     // TODO: protect
            return cash + card;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Wallet wallet = new Wallet();
        Thread there = new Thread(() -> {
            for (int i = 0; i < 200_000; i++) wallet.move(3);
        });
        Thread back = new Thread(() -> {
            for (int i = 0; i < 200_000; i++) wallet.move(-2);
        });
        there.start();
        back.start();
        int broken = 0;
        while (there.isAlive() || back.isAlive()) {
            if (wallet.total() != 1000) broken++;
        }
        there.join();
        back.join();
        System.out.println("violations: " + broken);
        System.out.println("total: " + wallet.total());
    }
}
```
```java solution jvm
public class Main {
    static class Wallet {
        private final Object lock = new Object();
        private int cash = 500;           // guarded by lock
        private int card = 500;           // guarded by lock

        void move(int sum) {
            synchronized (lock) {
                if (cash - sum < 0 || card + sum < 0) return;
                cash -= sum;
                card += sum;
            }
        }

        int total() {
            synchronized (lock) {
                return cash + card;
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Wallet wallet = new Wallet();
        Thread there = new Thread(() -> {
            for (int i = 0; i < 200_000; i++) wallet.move(3);
        });
        Thread back = new Thread(() -> {
            for (int i = 0; i < 200_000; i++) wallet.move(-2);
        });
        there.start();
        back.start();
        int broken = 0;
        while (there.isAlive() || back.isAlive()) {
            if (wallet.total() != 1000) broken++;
        }
        there.join();
        back.join();
        System.out.println("violations: " + broken);
        System.out.println("total: " + wallet.total());
    }
}
```
```output
violations: 0
total: 1000
```
:::

## Summary

- `synchronized` locks neither code nor data but the monitor of a particular object. It works only when everyone takes the same monitor.
- An ordinary method takes `this`, a static one takes the class object. These are different locks.
- A monitor is reentrant and is released on any exit from the block, including by exception.
- A lock should be a private, unchanging `Object`, not an `Integer`, a string or anything visible from outside.
- Keep the whole invariant under the lock, but nothing slow.

We have hinted twice that reading without a lock may return a "stale" value. Where would that come from, if there is only one variable in memory? The answer will change the way you picture a computer executing a program.
