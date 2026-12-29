# try-with-resources and suppressed exceptions

An application runs for a day, two days, and on the third it starts spewing strange messages, "Too many open files", and in places where nobody has opened anything new. There is plenty of memory, and the code has not been changed. A restart helps, for another three days.

This is a **resource leak**. The garbage collector cleans up unneeded objects, but memory is all it knows about. An open file, a network connection, a database cursor belong to the operating system, and it hands out a limited number of them to each process. Things like that have to be given back explicitly, with the method `close()`. Say a process is allowed 1024 open files. Forget to close fifteen an hour, and on the third day the limit is used up.

Why are they not given back? Mostly not through forgetfulness but because of exceptions.

## How close gets lost

To see everything with our own eyes, let us make a toy resource that talks about itself:

```java run
public class Main {
    static class Door {
        final String name;
        Door(String name) {
            this.name = name;
            System.out.println("opened: " + name);
        }
        void close() { System.out.println("closed: " + name); }
    }

    static void work(int divisor) {
        Door door = new Door("store");
        System.out.println("result " + 10 / divisor);
        door.close();
    }

    public static void main(String[] args) {
        work(5);
        try {
            work(0);
        } catch (ArithmeticException e) {
            System.out.println("an error, moving on");
        }
    }
}
```
```output
opened: store
result 2
closed: store
opened: store
an error, moving on
```

There is no second "closed". The `close()` is there in the code, the reviewer sees it, the tests pass. But the exception jumped over it. That is what makes leaks so treacherous: they happen only when something has gone wrong.

From the previous lessons you know the cure: `finally`. Let us close the door there:

```java
Door door = new Door("store");
try {
    System.out.println("result " + 10 / divisor);
} finally {
    door.close();
}
```

For a single well-behaved resource that is enough. Now imagine real conditions: there are two resources, the second may fail to open, and `close()` itself throws an `IOException`. The correct version swells to two nested `try`/`finally` blocks, and if both the work and the closing end in exceptions, the second, as we have seen, displaces the first, and the real cause disappears. For long years this code was written by hand, and for long years people got it wrong, textbook authors included.

## try-with-resources

Java 7 handed this job to the compiler. The resource is declared in parentheses after `try`, and it closes itself however the block ends:

```java run
public class Main {
    static class Door implements AutoCloseable {
        final String name;
        Door(String name) {
            this.name = name;
            System.out.println("opened: " + name);
        }
        @Override
        public void close() {
            System.out.println("closed: " + name);
        }
    }

    static void work(int divisor) {
        try (Door gate = new Door("gate");
             Door store = new Door("store")) {
            System.out.println("result " + 10 / divisor);
        } catch (ArithmeticException e) {
            System.out.println("catch: division by zero");
        } finally {
            System.out.println("finally");
        }
    }

    public static void main(String[] args) {
        work(5);
        System.out.println("---");
        work(0);
    }
}
```
```output
opened: gate
opened: store
result 2
closed: store
closed: gate
finally
---
opened: gate
opened: store
closed: store
closed: gate
catch: division by zero
finally
```

The only requirement for a resource is to implement the interface **`AutoCloseable`** with its single method `close()`. It is implemented by all input/output streams, sockets, database connections and, since Java 19, even thread pools. Two things in this output deserve attention.

**The closing order is reversed.** The last one opened is the first one closed, as in a stack. That is no accident: a later resource often depends on an earlier one. You cannot shut the gate while someone is still walking about the store.

```text
open A ───▶ open B ───▶ work ───▶ close B ───▶ close A
   └───────────┴─── in reverse order ─┴───────────┘
```

**`catch` and `finally` run after the closing.** By the time you find yourself in a handler, the resources are already closed, and the variables `gate` and `store` are not available there. So if handling the error requires the resource itself, the handler must be inside the block.

If the second resource failed to open, the first is still closed. If a resource variable is `null`, `close()` is simply not called for it, with no `NullPointerException`.

:::quiz
In `try (A a = new A(); B b = new B()) { … }` the constructor of `B` threw an exception. What happens?
- [ ] Nothing is closed, because the block never started
- [ ] Both are closed, `b` first
- [x] Only `a` is closed, and the exception flies on
- [ ] The body of the block runs, but without `b`
! Every resource is protected from the moment it is opened. `a` already exists, so it has to be closed; `b` never came into being, so there is nothing to close. The body of the block is entered only once all of them have opened.
:::

## Suppressed exceptions

Now for the worst coincidence: the work failed, *and* the closing failed too. There are two exceptions, but only one can fly upwards. Which one?

The more important one is the first, of course: it explains what really happened. The second is often just a consequence. Still, it would be a pity to throw the second away. try-with-resources does the sensible thing: it throws the first and **attaches the second to it** as **suppressed**:

```java run
public class Main {
    static class Disk implements AutoCloseable {
        void write() {
            throw new IllegalStateException("out of space");
        }
        @Override
        public void close() {
            throw new IllegalStateException("could not flush the buffer");
        }
    }

    public static void main(String[] args) {
        try (Disk disk = new Disk()) {
            disk.write();
        } catch (IllegalStateException e) {
            System.out.println("main: " + e.getMessage());
            for (Throwable t : e.getSuppressed()) {
                System.out.println("suppressed: " + t.getMessage());
            }
        }
    }
}
```
```output
main: out of space
suppressed: could not flush the buffer
```

Compare this with `finally`, where only the second one, about the buffer, would have survived. You can get at suppressed exceptions with the method `getSuppressed()`, and in a trace they appear by themselves, indented and with the word `Suppressed`:

```java run jvm throws
public class Main {
    static class Disk implements AutoCloseable {
        void write() {
            throw new IllegalStateException("out of space");
        }
        @Override
        public void close() {
            throw new IllegalStateException("could not flush the buffer");
        }
    }

    public static void main(String[] args) {
        try (Disk disk = new Disk()) {
            disk.write();
        }
    }
}
```
```output
Exception in thread "main" java.lang.IllegalStateException: out of space
	at Main$Disk.write(Main.java:4)
	at Main.main(Main.java:14)
	Suppressed: java.lang.IllegalStateException: could not flush the buffer
		at Main$Disk.close(Main.java:8)
		at Main.main(Main.java:13)
```

And if the work went well and only the closing failed, its exception flies as an ordinary, main one. That is right, too. When a file is written through a buffer, the last data reach the disk precisely during `close()`. An error there means that the file is incomplete.

## What it turns into

No new ability of the JVM was needed for this. The compiler expands the block into roughly this code:

```java
Disk disk = new Disk();
Throwable main = null;
try {
    disk.write();
} catch (Throwable t) {
    main = t;                      // remember the main one
    throw t;
} finally {
    if (disk != null) {
        if (main != null) {
            try {
                disk.close();
            } catch (Throwable extra) {
                main.addSuppressed(extra);
            }
        } else {
            disk.close();          // the closing error is the main one
        }
    }
}
```

A modern `javac` generates a somewhat more compact version, but the meaning is the same. Read it carefully: this is how much you would have to write *for every resource* to get everything right. The method `addSuppressed` is public, and you can use it on your own as well, for instance when you process a list and want to gather all the errors together.

## Small things worth knowing

### A resource declared earlier

Since Java 9 you can put an already existing variable in the parentheses, provided it is `final` or **effectively final**, that is, nothing else is ever assigned to it:

```java run
import java.io.*;

public class Main {
    static int countLines(BufferedReader reader) throws IOException {
        try (reader) {
            int count = 0;
            while (reader.readLine() != null) count++;
            return count;
        }
    }

    public static void main(String[] args) throws IOException {
        String poem = "a line\nanother line\nthe last one";
        BufferedReader source = new BufferedReader(new StringReader(poem));
        System.out.println(countLines(source));
        try {
            source.read();
        } catch (IOException e) {
            System.out.println("the source is already closed");
        }
    }
}
```
```output
3
the source is already closed
```

The demand for finality is logical: if the variable were switched to another object, which one should be closed? The example also raises a question of etiquette: the method closed something it had not opened, and the caller may be surprised. The general rule is **whoever opened it closes it**, and departures from the rule should be described in the documentation.

### Wrappers

Streams are often nested: `new BufferedReader(new FileReader(name))`. Closing the outer one closes the inner one too, so a single variable is enough. There is a gap, however: if the inner one has opened and the constructor of the outer one threw an exception, there is nobody to close the inner one, because it has no variable. For `BufferedReader` that is next to impossible, but for wrappers that read data straight away (`GZIPInputStream` checks the archive header right in its constructor) it is quite real. The safe way is simple: declare the two separately.

```java
try (InputStream file = new FileInputStream("log.gz");
     InputStream unzipped = new GZIPInputStream(file)) {
    // ...
}
```

`file` will be closed twice: first through `unzipped`, then directly. For the standard streams that is safe.

### AutoCloseable or Closeable

There are two similar interfaces. `Closeable` is older and lives in `java.io`; its `close()` throws `IOException` and is obliged to put up calmly with a repeated call. `AutoCloseable` is more general: its `close()` declares nothing less than `throws Exception`, and making a repeated call safe is only *recommended*. In a class of your own, do not copy `throws Exception`: narrow it to what is really possible, or drop it altogether, as in our `Door`. Otherwise every user has to catch a generic `Exception`.

> [!WARNING]
> Some methods return an open resource, and nothing in the name hints at it. `Files.lines(path)` gives you a stream of lines tied to an open file, and `Files.list(path)` one tied to an open directory. These need a `try (…)` as well. The Java documentation mentions it, while `javac` keeps silent.

> [!DEEP]
> Could the garbage collector not close files by itself? There used to be a method for that, `finalize()`, called before an object was destroyed. The idea failed: nobody guarantees *when* that will happen, or whether it will happen at all. `finalize()` was declared deprecated back in Java 9, and since Java 18 all finalisation has been marked for removal. Some classes have a safeguard based on `Cleaner`, but that is a safety net, not a way of closing resources.

:::quiz
The work in the block threw exception A, and the resource's `close()` threw exception B. What does the caller get with try-with-resources?
- [x] A, with B in the array `A.getSuppressed()`
- [ ] B, with A in the array `B.getSuppressed()`
- [ ] First A and, once it has been handled, B
- [ ] A new exception that contains both
! Only one can fly, and it is the first, because it is closer to the cause. The second is attached by a call to `addSuppressed`. The case where only B survives is the behaviour of a hand-written `finally`.
:::

## Not only files

`AutoCloseable` describes any "begin and end" pair whose second half must not be forgotten. There need not be any files involved. Here is a stopwatch that prints its own result:

```java run
public class Main {
    static class Timer implements AutoCloseable {
        private final String label;
        private final long started = System.nanoTime();

        Timer(String label) { this.label = label; }

        @Override
        public void close() {
            long micros = (System.nanoTime() - started) / 1000;
            System.out.println(label + ": " + micros + " µs");
        }
    }

    public static void main(String[] args) {
        long sum = 0;
        try (Timer all = new Timer("total")) {
            try (Timer part = new Timer("  loop")) {
                for (int i = 0; i < 1_000_000; i++) sum += i % 7;
            }
            System.out.println("  sum " + sum);
        }
    }
}
```
```output any
  loop: 9316 µs
  sum 2999997
total: 9731 µs
```

We start in the constructor and take stock in `close()`. Forgetting the second half is impossible, and an exception in the middle spoils nothing. Locks, transactions and temporary changes of settings are arranged in the same way. Other languages have their own names for this technique: RAII in C++, `defer` in Go, `with` in Python.

:::exercise A transaction
A bank transfer must either happen completely or not happen at all. Write a class `Transaction implements AutoCloseable`:

- the constructor takes an `Account` and remembers its current balance;
- `commit()` marks that everything succeeded;
- `close()` prints `committed` if `commit()` was called. If not, it restores the old balance of the account and prints `rolled back`.

The method `transfer` is already written. The program must print:

`committed`, `balance 70`, `rolled back`, `failure: connection lost`, `balance 70`, each on a new line.

@hint You need three fields: the account, the old balance and `boolean committed`.
@hint `close()` must not declare `throws Exception`, or `transfer` will not compile.
@hint Work out why "rolled back" comes before "failure": the handler runs after the resource has been closed.

```java starter
public class Main {
    static class Account {
        int balance = 100;
    }

    static class Transaction implements AutoCloseable {
        Transaction(Account account) { }   // TODO
        void commit() { }                  // TODO

        @Override
        public void close() { }            // TODO
    }

    static void transfer(Account account, int amount, boolean failure) {
        try (Transaction tx = new Transaction(account)) {
            account.balance -= amount;
            if (failure) throw new IllegalStateException("connection lost");
            tx.commit();
        } catch (IllegalStateException e) {
            System.out.println("failure: " + e.getMessage());
        }
        System.out.println("balance " + account.balance);
    }

    public static void main(String[] args) {
        Account account = new Account();
        transfer(account, 30, false);
        transfer(account, 50, true);
    }
}
```
```java solution
public class Main {
    static class Account {
        int balance = 100;
    }

    static class Transaction implements AutoCloseable {
        private final Account account;
        private final int before;
        private boolean committed;

        Transaction(Account account) {
            this.account = account;
            this.before = account.balance;
        }

        void commit() { committed = true; }

        @Override
        public void close() {
            if (committed) {
                System.out.println("committed");
            } else {
                account.balance = before;
                System.out.println("rolled back");
            }
        }
    }

    static void transfer(Account account, int amount, boolean failure) {
        try (Transaction tx = new Transaction(account)) {
            account.balance -= amount;
            if (failure) throw new IllegalStateException("connection lost");
            tx.commit();
        } catch (IllegalStateException e) {
            System.out.println("failure: " + e.getMessage());
        }
        System.out.println("balance " + account.balance);
    }

    public static void main(String[] args) {
        Account account = new Account();
        transfer(account, 30, false);
        transfer(account, 50, true);
    }
}
```
```output
committed
balance 70
rolled back
failure: connection lost
balance 70
```
:::

## Summary

- The garbage collector frees memory, while files, sockets and connections have to be closed explicitly, and exceptions are what most often gets in the way.
- `try (resource)` closes everything that implements `AutoCloseable`, in reverse order, before `catch` and `finally` run.
- If both the work and the closing fail, the exception from the work flies, and the other waits in `getSuppressed()`.
- Several resources, nested wrappers included, are more reliably declared separately.
- The technique suits any "begin and end" pair: timers, transactions, locks.

A suppressed exception means "this happened as well". There is also a stronger bond: "this happened *because* that happened". Chains of causes and long traces are the subject of the next lesson.
