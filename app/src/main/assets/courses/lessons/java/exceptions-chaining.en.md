# Cause chains and reading stack traces

At three in the morning an alert arrives: the service is down. There is a single message in the log:

```java run jvm throws
public class Main {
    static int readPort(String line) {
        return Integer.parseInt(line.substring(5));
    }

    static void start() {
        try {
            int port = readPort("port=80O0");
            System.out.println("listening on port " + port);
        } catch (RuntimeException e) {
            throw new IllegalStateException("service did not start");
        }
    }

    public static void main(String[] args) {
        start();
    }
}
```
```output
Exception in thread "main" java.lang.IllegalStateException: service did not start
	at Main.start(Main.java:11)
	at Main.main(Main.java:16)
```

It did not start. But why? Is the port taken? Was a file not found? Is there no network? The answer *was there*: the exception caught on line 10 knew everything, right down to the stray letter `O` in the number. But the handler created a new exception and threw the old one away. This is one of the most expensive mistakes in working with exceptions, although it looks perfectly tidy.

## Keeping the cause

The fix takes three characters. Most general-purpose exceptions have a constructor with a second parameter, the **cause**:

```java run jvm throws
public class Main {
    static int readPort(String line) {
        return Integer.parseInt(line.substring(5));
    }

    static void start() {
        try {
            int port = readPort("port=80O0");
            System.out.println("listening on port " + port);
        } catch (RuntimeException e) {
            throw new IllegalStateException("service did not start", e);
        }
    }

    public static void main(String[] args) {
        start();
    }
}
```
```output
Exception in thread "main" java.lang.IllegalStateException: service did not start
	at Main.start(Main.java:11)
	at Main.main(Main.java:16)
Caused by: java.lang.NumberFormatException: For input string: "80O0"
	at java.base/java.lang.NumberFormatException.forInputString(NumberFormatException.java:67)
	at java.base/java.lang.Integer.parseInt(Integer.java:662)
	at java.base/java.lang.Integer.parseInt(Integer.java:778)
	at Main.readPort(Main.java:3)
	at Main.start(Main.java:8)
	... 1 more
```

Now the report has two parts. The upper one tells you *what this means* for the program, the lower one, after the words `Caused by`, *why it happened*. The letter `O` instead of a zero is visible to the naked eye. (The line numbers inside the library may differ on your device; they depend on the Java version.)

An exception with a cause is a node of a linked list like the one we have just built in the chapter on generics. Each one keeps a reference to the previous one:

```text
IllegalStateException            NumberFormatException
┌───────────────────────┐        ┌─────────────────────┐
│ service did not start │  cause │ For input string:   │
│ trace from start()    │ ─────▶ │ "80O0"              │
└───────────────────────┘        │ trace from readPort │
                                 └─────────────────────┘
```

A link may have a cause of its own, that one another, and in a large program a chain of four or five exceptions is nothing unusual.

## Why wrap at all

Why not let the `NumberFormatException` fly up undisturbed? Sometimes that is just what you should do. But look at it through the eyes of whoever calls the method. A profile screen asks the storage for a user's data, and suddenly a `FileNotFoundException` comes flying at it. How should a screen know about any files? And if tomorrow the profiles move to a database, it will be a `SQLException`, and every screen will have to be rewritten.

Each layer of a program speaks its own language. So at the **boundary between layers** an exception is *translated*: you catch the lower level's detail and throw an exception in the language of the upper level, keeping the first one as the cause.

```java run
import java.io.*;

public class Main {
    static class ProfileException extends RuntimeException {
        ProfileException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    // lower layer: knows about files
    static String readFile(String name) throws IOException {
        throw new FileNotFoundException(name);
    }

    // middle layer: knows about profiles
    static String loadProfile(int id) {
        try {
            return readFile("user-" + id + ".json");
        } catch (IOException e) {
            throw new ProfileException("profile " + id + " unavailable", e);
        }
    }

    // upper layer: knows about the user
    public static void main(String[] args) {
        try {
            System.out.println(loadProfile(7));
        } catch (ProfileException e) {
            System.out.println("On screen: please try again later");
            for (Throwable t = e; t != null; t = t.getCause()) {
                System.out.println("  to the log: " + t);
            }
        }
    }
}
```
```output
On screen: please try again later
  to the log: Main$ProfileException: profile 7 unavailable
  to the log: java.io.FileNotFoundException: user-7.json
```

The screen knows only about `ProfileException`, while the developer sees the whole chain. Along the way we added something the lower layer could not know: *whose* profile was being loaded. That is useful wrapping: a new link should bring **new information**. If all it says is `new RuntimeException(e)`, it would be better not there at all. The only excuse for such a line is turning a checked exception into an unchecked one, and for `IOException` there is a separate class for that, `UncheckedIOException`.

> [!NOTE]
> Wrap at the boundaries, not in every method. If each of ten levels adds its own "it failed", you will get a trace three screens long in which only the first and the last lines are of any use.

:::quiz
Which of these lines in `catch (IOException e)` preserves the most for whoever reads the log?
- [ ] `throw new ReportException(e.getMessage());`
- [ ] `throw new RuntimeException(e);`
- [x] `throw new ReportException("report for " + month, e);`
- [ ] `e.printStackTrace(); throw new ReportException("report");`
! The third adds context (which month) and keeps the cause along with its trace. The first took only the text and lost the type and the place. The second kept the cause but added nothing. The fourth printed the original cause separately from the new exception: in a log written to by dozens of threads it will be hard to connect the two.
:::

## A trace in several parts

Let us learn to read a long report. Here is a typical one, with two `Caused by`s:

```text
IllegalStateException: screen did not open
    at app.Screen.open(Screen.java:31)          ┐
    at app.Main.main(Main.java:12)              │ effect
Caused by: ProfileException: profile 7
    at app.Store.load(Store.java:58)            ┐
    at app.Screen.open(Screen.java:27)          │ meaning
    ... 1 more
Caused by: FileNotFoundException: user-7.json
    at app.Disk.read(Disk.java:19)              ┐
    at app.Store.load(Store.java:55)            │ root
    ... 2 more
```

**The root cause is at the bottom.** Start reading from the *last* `Caused by`: its class, its message and the first frame of your own code give the answer more often than not. Then go up to understand what it led to.

**The line `... 2 more` hides nothing.** The bottom frames of the cause are the same as the bottom frames of the effect, since they share `main` and `open`. The JVM does not repeat them, it only counts them. If you need the full path, mentally append the last two lines of the preceding part.

The numbers in `Screen.open` differ: 27 and 31. That is not a mistake. Line 27 holds the call to `load`, and on line 31, in the `catch`, the new exception was created.

> [!TIP]
> You may come across a method name like `lambda$main$0` or a class `Main$1`. The first is the body of a lambda in the method `main`, the second is the first anonymous class inside `Main`. And if a trace from a phone contains classes called `a.b.c`, the app was built with obfuscation, and the names are restored from the mapping file created during the build. Keep that file for every release.

### Getting the root cause in code

Sometimes the program itself needs the root: say, to show "no network" no matter how many times that `ConnectException` was wrapped. We walk the chain to its end:

```java run
import java.io.IOException;

public class Main {
    static Throwable rootCause(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t;
    }

    public static void main(String[] args) {
        Exception disk = new IOException("disk unplugged");
        Exception store = new IllegalStateException("storage", disk);
        Exception screen = new RuntimeException(store);

        System.out.println(screen.getMessage());
        System.out.println(rootCause(screen).getMessage());
        System.out.println(rootCause(disk) == disk);
    }
}
```
```output
java.lang.IllegalStateException: storage
disk unplugged
true
```

The first line is interesting: for `new RuntimeException(cause)` without a text, the message becomes `cause.toString()`. That is where the famous "matryoshka dolls" in logs come from, with class names repeated several times over.

Can a chain close into a ring? You will not be allowed to make an exception its own cause. But it is possible to form a ring of two with the help of `initCause`, and then our loop would never end. Library code takes this into account. In your program it will almost certainly never happen.

### initCause: when there is no constructor

Some old classes were created before causes existed (they arrived in Java 1.4) and have no constructor with a `cause`; `NumberFormatException` is one of them. For these there is the method `initCause`:

```java
var failure = new NumberFormatException("line 12: '80O0'");
failure.initCause(e);
throw failure;
```

It can be called only once. If the cause has already been set, it throws an `IllegalStateException`: history is not rewritten.

## Where to put the trace

In thousands of examples on the internet a `catch` ends with the line `e.printStackTrace()`. It prints the report to `System.err` and seems to do its job. For a study program that is enough, but for a real one there are three objections: on a server nobody may be reading `System.err`, lines from different threads get mixed up, and such a message can be neither switched off nor filtered.

In production programs exceptions are given to a **logger**: `log.error("report for " + month, e)` on a server or `Log.e("Report", "report for " + month, e)` on Android. The exception is passed as a separate last argument and not glued onto the text. Compare what each way preserves:

```java run
import java.io.*;

public class Main {
    static void risky() {
        throw new IllegalStateException("queue stopped");
    }

    public static void main(String[] args) {
        try {
            risky();
        } catch (IllegalStateException e) {
            System.out.println("1) " + e.getMessage());
            System.out.println("2) " + e);

            StringWriter text = new StringWriter();
            e.printStackTrace(new PrintWriter(text));
            boolean full = text.toString().contains("risky");
            System.out.println("3) full trace: " + full);
        }
        System.out.println("4) " + new NullPointerException().getMessage());
    }
}
```
```output
1) queue stopped
2) java.lang.IllegalStateException: queue stopped
3) full trace: true
4) null
```

The worst one here is `getMessage()`: it loses both the type and the place, and for exceptions without a message it gives you just `null`. A line `error: null` in a log is worth precisely nothing.

One more rule: **either log it or throw it on, but not both**. If every level both logs and throws, the same error will appear in the log five times, and you will be hunting for five different problems. The one who logs is the one who has handled the exception *for good*.

:::quiz
A report contains `Caused by: java.net.ConnectException: Connection refused`, and at the end of that part there is `... 14 more`. What does the last line mean?
- [ ] Another 14 exceptions occurred that are not shown
- [x] Another 14 frames coincide with the end of the trace printed above
- [ ] There were 14 more attempts to connect
- [ ] The JVM cut the trace off because it was too long
! The cause and the effect arose in the same thread, so the lower part of their stacks is shared. To avoid printing the same lines twice, they are merely counted. Nothing is lost: they are in the preceding part of the report.
:::

## Looking at the stack without an exception

Sometimes the stack is interesting even when nothing has broken: a logger wants to know which method called it. People used to create an exception for that and read `getStackTrace()`. That is wasteful, because the *entire* stack is recorded even if you need a single frame. Java 9 brought `StackWalker`, which shows the frames one at a time, starting with the current one:

```java run jvm
public class Main {
    static void checkout() { pay(); }
    static void pay() { audit(); }

    static void audit() {
        StackWalker.getInstance().forEach(frame ->
                System.out.println(frame.getMethodName()
                        + ", line " + frame.getLineNumber()));
    }

    public static void main(String[] args) {
        checkout();
    }
}
```
```output any
audit, line 6
pay, line 3
checkout, line 2
main, line 12
```

The code `frame -> …` is a lambda again: an action to be performed for each frame. Before you is the same stack we drew in the lesson on unwinding, only this time the program draws it itself. In JavaDroid two more frames show below your `main`, `runMain` and `main`: that is the app's own code, which started the program. On Android `StackWalker` is available from Android 14 on, so the old way is more common there: `Thread.currentThread().getStackTrace()`.

> [!DEEP]
> It happens that a server under load writes a `NullPointerException` to the log with **no** trace at all. The log is not corrupted. When the same built-in check in hot code throws an exception a great many times, HotSpot starts handing out a pre-made object without frames, so as not to waste time. The full report was among the *first* such entries, so scroll the log back. The flag `-XX:-OmitStackTraceInFastThrow` switches this behaviour off.

:::exercise Find the culprit in the chain
A screen wants to show a special message if there is a `SocketTimeoutException` anywhere in the chain of causes, however deeply it was hidden. Write a generic method `findCause(t, type)` that returns the **first** exception of the given type in the chain, starting with `t` itself, or `null` if there is none. Descendants of the type count too.

The program must print `15 seconds without a reply`, then `none`, then `storage`.

@hint The type is passed as a token: `static <T extends Throwable> T findCause(Throwable t, Class<T> type)`.
@hint Walk the chain with the loop `for (Throwable c = t; c != null; c = c.getCause())`.
@hint Instead of `instanceof` use `type.isInstance(c)`, and return `type.cast(c)`.

```java starter
import java.io.*;
import java.net.SocketTimeoutException;

public class Main {
    static <T extends Throwable> T findCause(Throwable t, Class<T> type) {
        return null;   // TODO
    }

    public static void main(String[] args) {
        Exception timeout =
                new SocketTimeoutException("15 seconds without a reply");
        Exception store = new IllegalStateException("storage", timeout);
        Exception screen = new RuntimeException("screen", store);

        IOException network = findCause(screen, IOException.class);
        System.out.println(network == null ? "none" : network.getMessage());

        var number = findCause(screen, NumberFormatException.class);
        System.out.println(number == null ? "none" : number.getMessage());

        var state = findCause(screen, IllegalStateException.class);
        System.out.println(state == null ? "none" : state.getMessage());
    }
}
```
```java solution
import java.io.*;
import java.net.SocketTimeoutException;

public class Main {
    static <T extends Throwable> T findCause(Throwable t, Class<T> type) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (type.isInstance(c)) return type.cast(c);
        }
        return null;
    }

    public static void main(String[] args) {
        Exception timeout =
                new SocketTimeoutException("15 seconds without a reply");
        Exception store = new IllegalStateException("storage", timeout);
        Exception screen = new RuntimeException("screen", store);

        IOException network = findCause(screen, IOException.class);
        System.out.println(network == null ? "none" : network.getMessage());

        var number = findCause(screen, NumberFormatException.class);
        System.out.println(number == null ? "none" : number.getMessage());

        var state = findCause(screen, IllegalStateException.class);
        System.out.println(state == null ? "none" : state.getMessage());
    }
}
```
```output
15 seconds without a reply
none
storage
```
:::

## Summary

- When you throw a new exception in a `catch`, pass the old one as the cause: `new X("context", e)`. Without that the root cause vanishes for ever.
- Wrap at the boundaries between layers, to translate details into the language of the upper level, and add something new each time.
- In a long report look at the last `Caused by` first. The line `... n more` only abbreviates repetitions.
- A log is given the exception itself, not `getMessage()`. The one who logs is the one who handled it for good.
- `StackWalker` shows the stack without creating an exception.

Now we know how to throw, to catch and not to lose the details. One big question remains: *where* in a program should the handlers stand? And what happens to an exception that nobody caught?
