# Race conditions

Two cashiers are selling tickets and pressing one shared "+1" button. Each has pressed it a hundred thousand times. What will the counter show?

```java run jvm
public class Main {
    static int counter = 0;

    static void sell() {
        for (int i = 0; i < 100_000; i++) {
            counter++;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread first = new Thread(Main::sell);
        Thread second = new Thread(Main::sell);
        first.start();
        second.start();
        first.join();
        second.join();
        System.out.println("expected 200000, got " + counter);
    }
}
```
```output any
expected 200000, got 107647
```

Run it several times. A different number each time, almost always less than two hundred thousand, and now and then, as if to mock you, exactly two hundred thousand. Not a single exception, not a single warning. The program simply lies.

This is a **race condition**: the result depends on which thread got where first. In this lesson we catch the counter red-handed, count how often it goes wrong, and derive three cures on which the rest of the chapter rests.

## One action that is really three

To a human being `counter++` is one action. Let us look through the eyes of the JVM. If you take the class apart with the command `javap -c`, you will find four instructions in the loop body:

```text
getstatic   counter     read the field onto the stack
iconst_1                push 1
iadd                    add
putstatic   counter     write the result to the field
```

In essence, three steps: **read, add, write**. The addition happens in the thread's private space, on its own stack. The shared field is touched only at the beginning and at the end, and in between the scheduler can step in anywhere, or the second thread may simply be working on the neighbouring core:

```text
 thread A           counter          thread B
─────────────────────────────────────────────────
 reads  5  ◀────────  5
                      5  ────────▶  reads  5
 adds:  6             5
                      5             adds:  6
 writes 6  ────────▶  6
                      6  ◀────────  writes 6
```

Two increments, and the counter has grown by one. Thread B did not know that its five was already out of date, and overwrote someone else's work. This is called a **lost update**.

:::quiz
Two threads increment the same field. Why would giving each of them a local variable instead of the field solve the problem?
- [ ] The operation `++` on a local variable takes a single instruction
- [ ] Local variables are always `final`
- [x] Each thread would have its own variable on its own stack, and there would be nothing to overwrite
- [ ] The JVM automatically puts a lock around local variables
! A local variable lives in a frame, and a frame belongs to one thread. It is true that `iinc` for local variables is a single instruction, but that is not what saves us: if the variable were shared, even one bytecode instruction would not guarantee indivisibility.
:::

## Let us count all the variants

How likely is the trouble? Instead of guessing, let us go through all the ways of interleaving the three steps of thread A with the three steps of thread B. We need no threads for this, an honest model is enough. The string `ABBABA` means "a step of A, a step of B, a step of B…":

```java run
public class Main {
    static int good, bad;

    /** Performs two counter++ in the given order of steps. */
    static int play(String schedule) {
        int counter = 0;
        int[] local = new int[2];         // each one's own stack
        int[] step = new int[2];
        for (char c : schedule.toCharArray()) {
            int t = c - 'A';
            switch (step[t]++) {
                case 0 -> local[t] = counter;       // read
                case 1 -> local[t] = local[t] + 1;  // add
                case 2 -> counter = local[t];       // write
            }
        }
        return counter;
    }

    static void explore(String schedule, int a, int b) {
        if (a == 0 && b == 0) {
            if (play(schedule) == 2) {
                good++;
                System.out.println("correct only like this: " + schedule);
            } else {
                bad++;
            }
            return;
        }
        if (a > 0) explore(schedule + "A", a - 1, b);
        if (b > 0) explore(schedule + "B", a, b - 1);
    }

    public static void main(String[] args) {
        explore("", 3, 3);
        System.out.println("correct: " + good + ", wrong: " + bad);
    }
}
```
```output
correct only like this: AAABBB
correct only like this: BBBAAA
correct: 2, wrong: 18
```

Of the twenty possible interleavings only two are correct: those where one thread finished *everything* before the other began. In real life these variants are not equally likely. A thread usually manages many steps in a row, so most increments go through successfully. That is precisely what makes a race treacherous: it *mostly works*.

> [!DEEP]
> What is the smallest value that can be left in the counter after two threads with 100,000 increments each? It seems to be 100,000, but it is actually **2**. Thread A reads 0 and falls asleep. B does 99,999 increments. A wakes up and writes 1. B reads that one for its last increment and falls asleep. A does the rest of its work and finishes. B wakes up and writes 1 + 1 = 2. Seeing this in real life is almost impossible, but the Java specification allows it.

## Checked, and then acted

The lost update belongs to the family "read, modify, write". The second big family is "check, then act". There is one ticket left and two buyers:

```java run jvm
public class Main {
    static int tickets = 1;

    static void buy(String who) {
        if (tickets > 0) {                 // checked
            pause();                       // looking for a wallet
            tickets--;                     // acted
            System.out.println(who + " has a ticket");
        } else {
            System.out.println(who + ": no tickets left");
        }
    }

    static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread olya = new Thread(() -> buy("Olia"));
        Thread petro = new Thread(() -> buy("Petro"));
        olya.start();
        petro.start();
        olya.join();
        petro.join();
        System.out.println("left: " + tickets);
    }
}
```
```output any
Olia has a ticket
Petro has a ticket
left: -1
```

Both saw one ticket, both took it. `pause()` merely widens the gap so that you see the bug the first time. Without it the gap is a few nanoseconds wide, and the bug happens once in a million sales, usually on a Friday evening.

This pattern hides everywhere. Learn to recognise it:

```java
if (instance == null) instance = new Service();   // creates it twice
if (!map.containsKey(key)) map.put(key, value);   // puts it twice
if (!file.exists()) file.createNewFile();         // someone was faster
if (balance >= sum) balance -= sum;               // goes negative
```

A thread-safe class does *not save* you from this. Take the best-protected collection, where every method is flawless on its own, and there will still be a gap between `containsKey` and `put`. What has to be indivisible is the whole **sequence**, not each of its steps. That is why `ConcurrentHashMap` has a separate method, `putIfAbsent`, that performs both steps together.

:::quiz
`list` is a thread-safe list, each method of which is indivisible. Several threads execute `if (!list.isEmpty()) list.remove(0);`. Is there a race?
- [ ] No, because both methods are thread-safe
- [ ] No, if `list` is declared `final`
- [ ] Yes, but only when the list has more than one element
- [x] Yes: between the check and the removal another thread may take the last element
! The methods are indivisible one by one, not together. Two threads may see that the list is not empty, the first takes the last element, and the second gets an `IndexOutOfBoundsException`. The danger is greatest with exactly one element. `final` protects the reference, not the contents.
:::

## The price of a mistake

You might think that a few lost tickets never killed anyone. In 1985–1987 a medical accelerator called the Therac-25, which irradiated tumours, was in use in the USA and Canada. Earlier models had mechanical interlocks, while in this one safety was entrusted to software. When an experienced operator corrected the mode on the screen very quickly, one task of the program had already read the old value and another the new one. The machine turned on the beam at full strength while the parts meant to scatter it were not yet in place. Six cases of massive overdose are known in all, and several patients died. The race was not the program's only flaw, but it was what caused the best known of these accidents.

For a long time the manufacturer did not believe the complaints: *the failure could not be reproduced*. It was seen only when the operator repeated those quick keystrokes in front of a physicist. A race depends on timing, and the people in the laboratory typed slowly.

In August 2003 about fifty million people in the USA and Canada were left without electricity. There were several causes, from tree branches on the lines to human decisions, but one sat in the power company's alarm system: because of a race condition it silently hung, and for more than an hour the operators did not know that the grid was falling apart. The developers spent weeks looking for the bug, combing through about a million lines of code.

Two thoughts are worth taking from these stories. Tests do not rule out a race: a thousand successful runs prove nothing. And therefore the correctness of multithreaded code has to be *reasoned out*, not *observed*.

> [!WARNING]
> Races like to hide from surveillance. You added a `println` to see what was going on, and the bug disappeared. Printing is slow, and protected by a lock as well, so it changes the schedule. This phenomenon is jokingly called a *heisenbug*. A bug vanishing after you add printing is evidence for a race rather than against one.

## Three cures

Let us look at a race formally. For it to arise, three ingredients are needed at once: the data is **shared**, somebody at least **changes** it, and access is **not coordinated**. Take away any one and there is no race. Hence exactly three strategies.

### 1. Do not share: confinement

Each thread works with its own data, and we add up the results at the end:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        int[] results = new int[2];
        Thread[] threads = new Thread[2];
        for (int t = 0; t < 2; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                int mine = 0;                       // mine alone
                for (int i = 0; i < 100_000; i++) mine++;
                results[id] = mine;                 // one cell of its own
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(results[0] + results[1]);
    }
}
```
```output
200000
```

This is the fastest option, because the threads have nothing to wait for. `ThreadLocal` belongs here too, and so do Android's main thread, sole owner of the screen, and any scheme at all of the form "every piece of data has one owner".

### 2. Do not change: immutability

If an object does not change after creation, a thousand threads may read it: nobody will overwrite anything. Strings, `Integer`, records with immutable fields, `List.of(...)` and `LocalDate` are safe for exactly this reason. Now you see one more reason why `String` was made immutable. If you need a different value, you create a new object, and the old one stays with whoever is holding it.

### 3. Agree: synchronisation

When data has to be both shared and mutable, access must be put in order: while one thread carries out the whole sequence, the rest wait. A stretch of code that only one thread at a time may execute is called a **critical section**. In Java the simplest way to mark one is the word `synchronized`:

```java run jvm
public class Main {
    static int counter = 0;
    static final Object lock = new Object();

    static void sell() {
        for (int i = 0; i < 100_000; i++) {
            synchronized (lock) {      // they enter one at a time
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
```output
200000
```

Of the eighteen bad interleavings not one is left: the lock permits only `AAABBB` and `BBBAAA`. The price is a queue at the door. How this lock is built, the next lesson will tell.

> [!TIP]
> The strategies are listed in order of preference. First ask "can we avoid sharing?", then "can we avoid changing?", and only then reach for a lock. The most reliable synchronisation is the kind you did not need.

> [!DEEP]
> There are two similar terms. A **data race** is a strict notion from the specification: two threads access the same variable, at least one of them writes, and there is no ordering between the accesses. A **race condition** is a broader notion: the logic depends on the schedule. You can have a race condition without a data race: the example with the thread-safe list is just that. We will talk about the first notion in detail in the lesson on the memory model.

:::quiz
Which of these changes will remove the race at the ticket office with one ticket? Choose all the correct ones.
- [ ] Remove `pause()` between the check and the decrement
- [x] Put the check and the decrement into one `synchronized` block with a shared lock
- [ ] Put only `tickets--` into `synchronized`
- [x] Let only one thread sell tickets, and have the others send it requests
! Without the pause the gap gets narrower but does not disappear. If you protect only the decrement, both buyers will still pass the check and decrease the counter twice, just in turn. A shared block makes the sequence indivisible, and a single owner removes shared access altogether.
:::

:::exercise Fix the letter census
Four threads count the letter `a` in four strings, and all of them increment a shared field, `total`. The result is unpredictable. Rewrite the program following the first strategy, *without any locks*: each thread counts in a variable of its own and puts the outcome in its own array cell, and `main` adds them up after `join`.

Print four lines, `line 0: N` … `line 3: N`, and then `total: N`. The strings are repeated a thousand times, so the numbers are large.

@hint The variable `total` is no longer needed as a static field.
@hint Copy the thread number into `int id = t;`, and the lambda will be able to write to `counts[id]`.

```java starter jvm
public class Main {
    static int total = 0;

    public static void main(String[] args) throws InterruptedException {
        String[] lines = {"a mad llama", "ranch", "banana", "sky"};
        Thread[] threads = new Thread[lines.length];

        for (int t = 0; t < lines.length; t++) {
            String text = lines[t].repeat(1000);
            threads[t] = new Thread(() -> {
                for (char c : text.toCharArray()) {
                    if (c == 'a') total++;      // a race!
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("total: " + total);
    }
}
```
```java solution jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        String[] lines = {"a mad llama", "ranch", "banana", "sky"};
        Thread[] threads = new Thread[lines.length];
        int[] counts = new int[lines.length];

        for (int t = 0; t < lines.length; t++) {
            int id = t;
            String text = lines[t].repeat(1000);
            threads[t] = new Thread(() -> {
                int mine = 0;
                for (char c : text.toCharArray()) {
                    if (c == 'a') mine++;
                }
                counts[id] = mine;
            });
            threads[t].start();
        }

        int total = 0;
        for (int t = 0; t < threads.length; t++) {
            threads[t].join();
            System.out.println("line " + t + ": " + counts[t]);
            total += counts[t];
        }
        System.out.println("total: " + total);
    }
}
```
```output
line 0: 4000
line 1: 1000
line 2: 3000
line 3: 0
total: 8000
```
:::

## Summary

- `counter++` is three steps: read, add, write. Another thread can wedge itself in between them.
- The two most common forms of a race are "read, modify, write" and "check, then act".
- The whole sequence of actions must be indivisible. Thread-safe methods one by one do not give you that.
- Tests do not prove the absence of a race, and printing can hide it.
- There are three cures: do not share, do not change, coordinate access. In exactly that order.

We applied the third remedy blindly, trusting `synchronized (lock)` to sort everything out. In the next lesson we work out what kind of lock this is, where it hangs, and how easy it is to hang it on the wrong door.
