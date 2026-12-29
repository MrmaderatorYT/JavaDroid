# volatile and double-checked locking

Let us add one word to the program that hung in the last lesson:

```java run jvm
public class Main {
    static volatile boolean ready = false;

    public static void main(String[] args) throws InterruptedException {
        Thread reader = new Thread(() -> {
            while (!ready) Thread.onSpinWait();
            System.out.println("I see it!");
        });
        reader.setDaemon(true);
        reader.start();

        Thread.sleep(200);
        ready = true;
        reader.join(5000);
        System.out.println("reader still waiting: " + reader.isAlive());
    }
}
```
```output
I see it!
reader still waiting: false
```

Without `volatile` the thread spun for ever; with it, the thread notices instantly. It is tempting to conclude that `volatile` is a kind of lightweight `synchronized` and to scatter it everywhere. Many people do just that, and then wonder what went wrong. Let us work out what exactly this word promises, what it does not promise, and how a whole generation of programmers tripped over the difference.

## Two promises

The modifier `volatile` can be put only on a *field* (local variables are visible to nobody else anyway). It gives two guarantees.

**Visibility.** Every read returns the most recently written value. The compiler has no right to remember it in a register or move the read out of a loop.

**Ordering.** This is the third rule from the last lesson: a write to a `volatile` happens-before every later read of the same variable. And thanks to transitivity, everything written before the flag "arrives" along with it:

```java run jvm
public class Main {
    static int[] data;                  // an ordinary field!
    static int checksum;                // and so is this
    static volatile boolean ready;

    public static void main(String[] args) throws InterruptedException {
        Thread reader = new Thread(() -> {
            while (!ready) Thread.onSpinWait();
            System.out.println("elements: " + data.length
                    + ", sum: " + checksum);
        });
        reader.start();

        data = new int[]{10, 20, 12};
        checksum = 42;
        ready = true;                   // we write this LAST
        reader.join();
    }
}
```
```output
elements: 3, sum: 42
```

`data` and `checksum` are not marked with anything, yet the reader is guaranteed to see them ready. The chain is this: write to `data` → write to `ready` → read of `ready` → read of `data`. The order of the lines matters here. If `ready = true` stood higher up, the guarantee would be gone.

```text
 writer                     reader
 data = ...    ─┐
 checksum = 42  │ not below the flag
 ready = true ──┴─────────▶ ready == true
   (volatile)               checksum   → 42
                            data       → ready
```

> [!NOTE]
> What does it cost? Reading a `volatile` on modern processors is almost as cheap as an ordinary read. Writing is more expensive, because the processor has to take care of the ordering. The main loss is indirect: the compiler is deprived of many optimisations around such a variable.

## What volatile cannot do

And now the counter from the first lesson of the chapter. Let us mark it `volatile`:

```java run jvm
public class Main {
    static volatile int counter = 0;

    public static void main(String[] args) throws InterruptedException {
        Runnable sell = () -> {
            for (int i = 0; i < 100_000; i++) counter++;
        };
        Thread first = new Thread(sell);
        Thread second = new Thread(sell);
        first.start();
        second.start();
        first.join();
        second.join();
        System.out.println("expected 200000, got " + counter);
    }
}
```
```output any
expected 200000, got 131758
```

Now every read really is fresh, and the result is still wrong. Because `counter++` has remained *three* steps. Both threads read a fresh five, both add, both write a six. `volatile` makes individual reads and writes visible, but it does not glue them together. In other words, it does not give a compound action **atomicity**.

So when is it enough? When the new value *does not depend* on the old one, or when only one thread writes:

| Situation | Is `volatile` enough? |
|---|---|
| a "stop" or "ready" flag | yes |
| one thread publishes a new configuration, the rest read it | yes |
| a counter incremented by several threads | no, you need a lock or an `AtomicInteger` |
| "if empty, then create" | no |
| two fields tied by a rule | no: someone will read between the two writes |

:::quiz
The field `volatile int max` holds the highest temperature seen. Several threads execute `if (t > max) max = t;`. Is there a bug?
- [ ] No: `volatile` guarantees a fresh value during the comparison
- [x] Yes: between the comparison and the write another thread may write a larger value, and it will be overwritten with a smaller one
- [ ] No: assigning an `int` is indivisible
- [ ] Yes, but only for the type `double`
! This is "check, then act". Thread A sees max = 10 and wants to write 20, thread B manages to write 30, and then A puts in its 20. Each action on its own is visible and indivisible, but together they give a wrong maximum. What is needed here is a lock or `AtomicInteger.accumulateAndGet`.
:::

## Lazy creation

Now for a famous story. There is an object that is expensive to create, say a megabyte dictionary. We want to create it *only when it is needed* and *only once*. Without threads this is trivial:

```java
static Dictionary instance;

static Dictionary get() {
    if (instance == null) instance = new Dictionary();
    return instance;
}
```

With threads we have "check, then act": two of them see `null`, and there will be two dictionaries. We add `synchronized` to the method, and everything is correct:

```java
static synchronized Dictionary get() {
    if (instance == null) instance = new Dictionary();
    return instance;
}
```

But the lock is needed only the first time, and we pay for it always, even when the dictionary has long been ready. Someone ingenious had an idea: check first *without the lock*, and only if there is a `null` there, take the lock and check again. That is how **double-checked locking** was born:

```java
static Dictionary instance;               // BROKEN

static Dictionary get() {
    if (instance == null) {               // 1: without the lock
        synchronized (Main.class) {
            if (instance == null) {       // 2: under the lock
                instance = new Dictionary();
            }
        }
    }
    return instance;
}
```

The second check is needed because, while we were waiting for the lock, someone else may have created everything. It looks flawless. For years books reprinted this trick, until experts on the memory model showed that it was broken.

Remember the three steps of `new` from the last lesson: allocate memory, run the constructor, write the reference. Steps 2 and 3 may be swapped. Then:

```text
 thread A (under the lock)       thread B (check 1)
 allocated memory
 instance = address
                                 instance != null!
                                 return instance
                                 instance.find("cat")
                                   → an empty dictionary
 the constructor fills it in
```

Thread B did not take the lock, so no happens-before link protects it. It gets a reference to a half-built object. Worst of all, on x86 the bug showed up very rarely, so sceptics went on demanding proof for years.

The cure is a single word. If `instance` is declared `volatile`, the write of the reference happens-before the read in thread B, and the constructor comes before the write, so B will see everything filled in. The full correct version:

```java run jvm
public class Main {
    static class Dictionary {
        static int created = 0;
        int words;

        Dictionary() {
            created++;                    // only under the lock
            words = 42;
        }
    }

    static volatile Dictionary instance;

    static Dictionary get() {
        Dictionary local = instance;      // one volatile read
        if (local == null) {
            synchronized (Main.class) {
                local = instance;
                if (local == null) {
                    local = new Dictionary();
                    instance = local;
                }
            }
        }
        return local;
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = new Thread[20];
        boolean[] complete = new boolean[20];
        for (int i = 0; i < 20; i++) {
            int id = i;
            threads[i] = new Thread(() -> complete[id] = get().words == 42);
            threads[i].start();
        }
        int good = 0;
        for (int i = 0; i < 20; i++) {
            threads[i].join();
            if (complete[i]) good++;
        }
        System.out.println("created: " + Dictionary.created);
        System.out.println("saw it whole: " + good);
    }
}
```
```output
created: 1
saw it whole: 20
```

The local variable `local` reduces the number of `volatile` reads on the usual path from two to one. A small thing, but this is exactly the form you will see in library code.

:::quiz
What is the *second* condition `instance == null` for in double-checked locking, the one already under the lock?
- [ ] To read a fresh value: the first check could have returned garbage from memory
- [ ] Without it the code will not compile
- [x] While the thread was waiting for the lock, another may already have created the object
- [ ] To protect against an exception in the constructor
! Two threads could have passed the first check together. One took the lock and created the object, the other came in right behind. Without the second condition it would create one more. As for garbage, the memory model does not allow it at all: you may see `null` or a reference, but not a random number.
:::

## Simpler and better

Double-checked locking is a splendid lesson but rarely the best solution. There is one thing the JVM itself can create lazily and safely: *classes*. A class is initialised on first access, exactly once, and the JVM holds an internal lock while it does so. The **holder idiom** rests on this:

```java run
public class Main {
    static class Dictionary {
        Dictionary() { System.out.println("creating the dictionary"); }

        private static class Holder {
            static final Dictionary INSTANCE = new Dictionary();
        }

        static Dictionary get() {
            return Holder.INSTANCE;      // Holder is initialised here
        }
    }

    public static void main(String[] args) {
        System.out.println("the program has started");
        Dictionary first = Dictionary.get();
        Dictionary second = Dictionary.get();
        System.out.println("the same one: " + (first == second));
    }
}
```
```output
the program has started
creating the dictionary
the same one: true
```

There is no `volatile`, no `synchronized`, not a single condition, and it works lazily, safely and fast. And if you do not need laziness, it is simpler still: `static final Dictionary INSTANCE = new Dictionary();`. For a true singleton an `enum` with one constant will do, which, on top of that, cannot be duplicated through reflection or serialisation:

```java
enum Dictionary {
    INSTANCE;
    String find(String word) { ... }
}
```

Double-checked locking is left for *instance* fields, where you cannot make a class holder, and only when the lock has really become a bottleneck.

## The small print

**Arrays.** `volatile int[] cells` makes the *reference* volatile, not the cells. The write `cells[0] = 5` is an ordinary one, without any guarantees. It is the same with objects: `volatile Config config` does not make its fields `volatile`. For cells there are `AtomicIntegerArray` and `VarHandle`, from the next chapter.

The right technique with a reference is to replace the contents *as a whole*. We prepare a new immutable object to one side and publish it with a single write:

```java run jvm
public class Main {
    record Config(String host, int port) {}

    static volatile Config config = new Config("old", 1);

    public static void main(String[] args) throws InterruptedException {
        int[] mixed = new int[1];
        Thread reader = new Thread(() -> {
            for (int i = 0; i < 100_000; i++) {
                Config now = config;           // one snapshot
                boolean old = now.host().equals("old");
                if (old != (now.port() == 1)) mixed[0]++;
            }
        });
        reader.start();
        for (int i = 0; i < 1000; i++) {
            config = new Config("new", 2);     // both fields together
            config = new Config("old", 1);
        }
        reader.join();
        System.out.println("mixtures seen: " + mixed[0]);
    }
}
```
```output
mixtures seen: 0
```

Two related fields change together, and without a lock! The whole trick is in the line `Config now = config`: the reader takes one snapshot and works with it from then on. If it accessed `config` twice, it could get the host from one version and the port from another.

**`long` and `double`.** The specification (section 17.7) allows a JVM to write an ordinary 64-bit value as two separate halves of 32 bits. A reader may then see a hybrid: the upper half from the new number, the lower from the old one. This is **tearing**. In practice it does not happen on 64-bit JVMs, but a 32-bit device is entitled to do it. For `volatile long` and `volatile double` indivisibility is always guaranteed. References and the other primitives never tear.

> [!DEEP]
> C and C++ have a `volatile` too, but there it means something else: "do not throw away accesses to this address, there is hardware behind it". It gives neither ordering between threads nor protection from tearing. A programmer who brings the habit from C gets more in Java than they expected, and in the opposite direction, dangerously less. The closest relative of the Java version in C++ is `std::atomic` with its default settings.

> [!WARNING]
> `volatile` is attractive because it is short. Before you put it in, say aloud: "the new value does not depend on the old one, and this variable is not tied to anything by a rule". If you cannot say it, take a lock or an atomic class.

:::exercise Hot-swapping an exchange rate
A service keeps a buying and a selling rate. The rule: `sell` is always exactly 1 greater than `buy`. One thread constantly updates the rate, another reads it. At the moment the fields are separate, and the reader sees a mixture.

Rewrite the class `Rates` *without locks*: make an immutable `record Pair(int buy, int sell)` and one `volatile` field of type `Pair`. The method `update(int buy)` publishes a new pair, and the method `spread()` returns the difference `sell - buy`.

@hint `private volatile Pair pair = new Pair(0, 1);`
@hint In `spread()` read the field once into a local variable, and then compute the difference from that.

```java starter jvm
public class Main {
    static class Rates {
        private int buy = 0;
        private int sell = 1;

        void update(int value) {        // TODO
            buy = value;
            sell = value + 1;
        }

        int spread() {                  // TODO
            return sell - buy;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Rates rates = new Rates();
        Thread writer = new Thread(() -> {
            for (int i = 1; i <= 300_000; i++) rates.update(i);
        });
        writer.start();
        int wrong = 0;
        while (writer.isAlive()) {
            if (rates.spread() != 1) wrong++;
        }
        writer.join();
        System.out.println("wrong differences: " + wrong);
        System.out.println("last difference: " + rates.spread());
    }
}
```
```java solution jvm
public class Main {
    record Pair(int buy, int sell) {}

    static class Rates {
        private volatile Pair pair = new Pair(0, 1);

        void update(int value) {
            pair = new Pair(value, value + 1);
        }

        int spread() {
            Pair now = pair;
            return now.sell() - now.buy();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Rates rates = new Rates();
        Thread writer = new Thread(() -> {
            for (int i = 1; i <= 300_000; i++) rates.update(i);
        });
        writer.start();
        int wrong = 0;
        while (writer.isAlive()) {
            if (rates.spread() != 1) wrong++;
        }
        writer.join();
        System.out.println("wrong differences: " + wrong);
        System.out.println("last difference: " + rates.spread());
    }
}
```
```output
wrong differences: 0
last difference: 1
```
:::

## Summary

- `volatile` guarantees fresh reads and ordering: everything written before the flag is visible after the flag has been read.
- It does not make compound actions atomic. `counter++` and "check, then act" remain a race.
- Double-checked locking is correct only with a `volatile` field; otherwise a reader may get a half-built object.
- For a lazy singleton the holder idiom or an `enum` is simpler.
- Related fields can be changed without a lock if you publish them as one immutable object.
- A `volatile` array protects the reference, not the cells.

Our reader got its flag, but at what price: it was spinning in a loop and burning a core at full power. A decent thread should fall asleep, and wake up when it is called. For that every Java object has two venerable methods.
