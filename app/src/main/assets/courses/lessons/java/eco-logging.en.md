# Logging

Saturday, three in the morning. The clinic's server has stopped booking patients. You open its output and see this:

```text
here
here2
null
!!!!
error
here
```

Every one of these lines helped somebody once. But when did it happen? In which class? For which patient? Is this one problem or three? `System.out.println` is wonderful for learning and for a quick check, but for a program that lives unattended it falls short. Such a program has to keep a **log**: records from which a stranger can reconstruct a month later what was going on.

What exactly does `println` lack? Time. The source. A degree of importance, to tell "started work" from "we are losing data". A way to switch the chatter off without recompiling the program. And a way to write not only to the console but also to a file or over the network. A logging library gives you all of this.

## What the JDK already has

The package `java.util.logging`, JUL for short, is part of the standard library, so there is nothing to add:

```java run jvm
import java.util.logging.*;

public class Main {
    private static final Logger LOG =
            Logger.getLogger(Main.class.getName());

    public static void main(String[] args) {
        LOG.info("The front desk is open");
        LOG.warning("The queue is longer than 20 people");
        LOG.fine("Checked the doctors' schedule");
    }
}
```
```output any
Dec 22, 2026 9:15:04 AM Main main
INFO: The front desk is open
Dec 22, 2026 9:15:04 AM Main main
WARNING: The queue is longer than 20 people
```

The time, class, method and importance appeared by themselves. But there is no third message, and that is not a mistake. It has the level `FINE`, "details", and those are off by default. Let us see who decided that.

## Levels: how important it is

Every record has a **level**. The names vary a little from library to library, but the meaning is shared:

| JUL | SLF4J and others | When |
|---|---|---|
| `SEVERE` | `ERROR` | something was not done, a person is needed |
| `WARNING` | `WARN` | odd, but we coped: retried, used a fallback |
| `INFO` | `INFO` | main events: start, stop, order accepted |
| `CONFIG` | — | the settings we started with |
| `FINE` | `DEBUG` | details for whoever is looking for a bug |
| `FINER`, `FINEST` | `TRACE` | every step |

Ask yourself not "how bad is this" but "who has to react to it". If `ERROR` pours out by the hundred and nobody stirs, it is not an `ERROR`. A user got the password wrong three times: for the program that is an ordinary day, `INFO`. The database is not responding: `ERROR`.

A system in production usually has `INFO` and everything more important switched on. `DEBUG` is switched on for an hour while something is being investigated, which is exactly why it is worth putting in beforehand.

## The path of one record

A message passes through several pairs of hands, and each of them can be replaced:

```text
 LOG.info(…)
     │
     ▼
 Logger ── level? ──▶ below the threshold: discard
     │
     ▼ LogRecord (time, level, text, exception, thread)
     │
 Handler ── level? ──▶ below the threshold: discard
     │                 ConsoleHandler, FileHandler, …
     ▼
 Formatter ──▶ a line of text
```

The **Logger** accepts a record and decides whether it is interesting. The **Handler** knows where to write. The **Formatter** knows in what form. Let us put together a chain of our own: a short format and output to the ordinary `System.out`. (The standard `ConsoleHandler` writes to `System.err`.)

```java run jvm
import java.util.logging.*;

public class Main {
    static class Short extends Formatter {
        @Override
        public String format(LogRecord r) {
            return "%-7s %s: %s%n".formatted(r.getLevel().getName(),
                    r.getLoggerName(), formatMessage(r));
        }
    }

    static Handler console() {
        Handler handler = new StreamHandler(System.out, new Short());
        handler.setLevel(Level.ALL);
        return handler;
    }

    public static void main(String[] args) {
        Logger log = Logger.getLogger("ua.clinic");
        log.setUseParentHandlers(false);
        Handler handler = console();
        log.addHandler(handler);

        log.setLevel(Level.INFO);
        log.fine("this is not visible");
        log.info("appointments have started");

        log.setLevel(Level.FINE);
        log.fine("and now it is visible");
        handler.flush();
    }
}
```
```output
INFO    ua.clinic: appointments have started
FINE    ua.clinic: and now it is visible
```

Note that both the logger and the handler have a threshold. Hence the most common complaint about JUL: "I set the logger to `FINE` and nothing appeared". The standard `ConsoleHandler` has a threshold of its own, `INFO`, and a record let through by the first is discarded by the second.

### The tree of names

A logger is looked up by name, and the names form a tree along the dots: `ua.clinic.billing` is a child of `ua.clinic`, which is ultimately a child of the root with an empty name. If a logger has not been given a level, it asks its parent. And a record that a logger has accepted also rises to the handlers of all its ancestors.

```java run jvm
import java.util.logging.*;

public class Main {
    static final Logger CLINIC = Logger.getLogger("ua.clinic");
    static final Logger BILLING =
            Logger.getLogger("ua.clinic.billing");

    static void check(String name) {
        Logger log = Logger.getLogger(name);
        System.out.println(name + ": " + log.getLevel() + ", FINE "
                + (log.isLoggable(Level.FINE) ? "visible" : "hidden"));
    }

    public static void main(String[] args) {
        CLINIC.setLevel(Level.WARNING);
        BILLING.setLevel(Level.FINE);

        check("ua.clinic");
        check("ua.clinic.queue");
        check("ua.clinic.billing");
        check("ua.clinic.billing.cards");
    }
}
```
```output
ua.clinic: WARNING, FINE hidden
ua.clinic.queue: null, FINE hidden
ua.clinic.billing: FINE, FINE visible
ua.clinic.billing.cards: null, FINE visible
```

That is why a logger is named after the full name of its class, `Main.class.getName()`. Packages already form a tree, so you can loosen the tongue of just one part of the program and leave the rest silent. There is another side to the coin: add a handler to both the child and the parent, and every line will appear twice. You have seen the cure: `setUseParentHandlers(false)`.

> [!DEEP]
> `LogManager` holds loggers by weak references. Write `Logger.getLogger("ua.clinic").setLevel(Level.FINE);` without storing the result anywhere, and one day the garbage collector will take the logger away together with your setting. The next `getLogger` will create a new one with the default level. That is why a logger is always kept in a static field, like `CLINIC` and `BILLING` in the example.

:::quiz
`ua.clinic` has the level `WARNING`, and `ua.clinic.lab` has no level set. What happens to `Logger.getLogger("ua.clinic.lab").info("test results ready")`?
- [ ] The record appears, because `ua.clinic.lab` has no restrictions
- [x] The record is discarded: the level is inherited from `ua.clinic`
- [ ] The parent's handler discards the record, while the logger itself accepts it
- [ ] The record appears as a `WARNING`
! A logger without a level of its own takes the level of the nearest ancestor that has one. `INFO` is lower than `WARNING`, so the record is discarded straight away, before it reaches any handlers. Nobody ever raises the level of the message itself.
:::

## A message nobody will read

Look at this innocent line:

```java
log.fine("Queue state: " + queue.describe());
```

`FINE` is off, there is nothing on the screen. But arguments are evaluated *before* the method is called. So every time `describe()` dutifully walks through the queue, the string is glued together and goes in the bin. If this sits in a hot loop, you are paying for a log you do not keep.

You know the solution from the chapter on lambdas: pass not a string but a *recipe* for a string.

```java run jvm
import java.util.logging.*;

public class Main {
    static int calls;

    static String describe() {
        calls++;
        return "18 people";
    }

    public static void main(String[] args) {
        Logger log = Logger.getLogger("ua.clinic");
        log.setLevel(Level.INFO);

        for (int i = 0; i < 1000; i++) log.fine("queue " + describe());
        System.out.println("as a string: " + calls);

        calls = 0;
        for (int i = 0; i < 1000; i++) log.fine(() -> "queue " + describe());
        System.out.println("as a lambda: " + calls);
    }
}
```
```output
as a string: 1000
as a lambda: 0
```

JUL accepts a `Supplier<String>` and calls it only when the record is really needed.

There is a second form too, with placeholders: `log.log(Level.INFO, "room {0}", room)`. It also postpones building the string, but it has a trap that English, with all its *can't* and *isn't*, falls into very easily:

```java run jvm
import java.util.logging.*;

public class Main {
    static String text(String pattern, Object argument) {
        LogRecord record = new LogRecord(Level.INFO, pattern);
        record.setParameters(new Object[] { argument });
        return new SimpleFormatter().formatMessage(record);
    }

    public static void main(String[] args) {
        System.out.println(text("Room {0} is free", "12"));
        System.out.println(text("Can't reach room {0}", "12"));
        System.out.println(text("Can''t reach room {0}", "12"));
    }
}
```
```output
Room 12 is free
Cant reach room {0}
Can't reach room 12
```

Under the hood is `MessageFormat`, to which an apostrophe starts a quotation: everything after it counts as literal text. Either double the apostrophe or use a lambda, and the problem goes away. The second surprise comes from the same place: `MessageFormat` decorates numbers according to the language of the device, and order `5821` becomes `5 821` or `5,821` in the log. A search for the number will not find it, so pass identifiers as strings: `String.valueOf(id)`.

## Hand the exception over whole

Here is a line after which an investigation runs into a dead end:

```java
catch (IOException e) {
    log.severe("error: " + e.getMessage());
}
```

The log will say `error: null` or `error: 12`. The type of the exception, the place, the cause: all gone. Pass the exception as a separate argument, and the log will get the full stack trace with every `Caused by`:

```java
log.log(Level.SEVERE, "Visit not saved: " + visitId, e);
```

And here recall the rule from the chapter on exceptions: either handle it or throw it on. Whoever does both (`log` and `throw`) gets the same exception in the log five times, once per floor, and the reader looks for five bugs instead of one.

## What to write, and what never to

A useful record answers the question "what, with what, how did it end". `Payment rejected` makes you keep digging, while `Payment rejected: order 5821, bank answered INSUFFICIENT_FUNDS, 340 ms` is already almost an answer. Write identifiers, not whole objects.

Now the other side. Logs are copied, forwarded, kept for years and shown to people who have no access to the database. So they must **never** contain:

- passwords, even wrong ones: the person was one letter off, or typed the password for their email;
- tokens, keys, cookies, full database connection strings;
- card numbers, medical data, identity documents.

Most often a secret gets there by accident: someone logged a whole object, and a `record` politely printed all its fields. Protect yourself where the data is born:

```java run jvm
import java.util.logging.*;

public class Main {
    record Login(String user, String password) { }

    record SafeLogin(String user, String password) {
        @Override
        public String toString() {
            return "SafeLogin[user=" + user + ", password=***]";
        }
    }

    static String oneLine(String s) {
        return s.replace("\r", "\\r").replace("\n", "\\n");
    }

    public static void main(String[] args) {
        System.out.println(new Login("olia", "april26"));
        System.out.println(new SafeLogin("olia", "april26"));

        String name = "x\nINFO    administrator logged in";
        System.out.println("WARNING failed login: " + name);
        System.out.println("WARNING failed login: " + oneLine(name));
    }
}
```
```output
Login[user=olia, password=april26]
SafeLogin[user=olia, password=***]
WARNING failed login: x
INFO    administrator logged in
WARNING failed login: x\nINFO    administrator logged in
```

The second half of the example is about a different misfortune. The user name contained a line break, and the attacker *added a record to your log* for something that never happened. This is called **log injection**. Everything that came from outside is stripped of line breaks before it is logged.

:::quiz
Which record is the most useful at three in the morning?
- [ ] `log.severe("Exception in method process()")`
- [ ] `log.log(Level.SEVERE, "Error for " + user, e)`, where `user` is a record with a password
- [ ] `log.severe(e.getMessage())`
- [x] `log.log(Level.SEVERE, "Payment not accepted: " + orderId, e)`
! The last one says what failed and with what exactly, and it keeps the full trace of the exception. The first names neither the cause nor the object. The second would keep the trace, but the password along with it. And the third may print just `null`, because a message in an exception is optional.
:::

## A log for machines

One server is read with your eyes. A hundred servers are read with a search system, and picking an order number out of a sentence does not suit it. So large systems keep a **structured log**: every record is a separate line of JSON with named fields.

```java run jvm
import java.time.Instant;
import java.util.logging.*;

public class Main {
    static class Json extends Formatter {
        static String quote(String s) {
            return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\n", "\\n").replace("\r", "\\r") + '"';
        }

        @Override
        public String format(LogRecord r) {
            return "{\"time\":" + quote(r.getInstant().toString())
                    + ",\"level\":" + quote(r.getLevel().getName())
                    + ",\"message\":" + quote(formatMessage(r))
                    + "}\n";
        }
    }

    public static void main(String[] args) {
        LogRecord record = new LogRecord(Level.WARNING,
                "Dr \"Crabbe\"\nis running late");
        record.setInstant(Instant.parse("2026-12-22T07:15:00Z"));
        System.out.print(new Json().format(record));
    }
}
```
```output
{"time":"2026-12-22T07:15:00Z","level":"WARNING","message":"Dr \"Crabbe\"\nis running late"}
```

The injection has vanished along the way: a line break inside JSON is escaped. (In production code escaping is left to a library: our method knows only four characters, while JSON requires all control characters to be escaped.) A **request identifier** is added to such records: a random string that is born at the entrance and accompanies the request through all the services. Then a single search pulls the whole story of one patient out of a million lines. Technically it is put into a `ThreadLocal`; in the SLF4J world there is a ready-made `MDC` for this.

## SLF4J: the language everyone speaks

You will not see JUL often. Most libraries log through **SLF4J**. It is not a logger but only a *facade*, a set of interfaces. Who really does the writing is decided by the application, which puts one of the implementations on the classpath, most often Logback or Log4j 2. This way all hundred dependencies write to one log, although their authors never agreed on anything. The next fragment needs the library, so it does not run here:

```java
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class Payments {
    private static final Logger log =
            LoggerFactory.getLogger(Payments.class);

    void pay(long orderId, int kopecks) {
        log.info("Payment: order {}, amount {}", orderId, kopecks);
        try {
            bank.charge(orderId, kopecks);
        } catch (BankException e) {
            log.error("Bank refused: order {}", orderId, e);
        }
    }
}
```

The placeholders here are empty, `{}`, and apostrophes get in nobody's way. The string is put together only if the level is on. And the last extra argument, if it is an exception, is printed with its full trace.

JDK 9 itself acquired a facade of its own, `System.Logger`. It is for library authors who do not want any dependencies. Without extra settings it writes through JUL, and an application can direct it anywhere through `ServiceLoader`:

```java run jvm
System.Logger log = System.getLogger("ua.clinic");
System.out.println(log.getName());
System.out.println(log.isLoggable(System.Logger.Level.INFO));
System.out.println(log.isLoggable(System.Logger.Level.DEBUG));
```
```output
ua.clinic
true
false
```

> [!WARNING]
> At the end of 2021 the Log4Shell vulnerability was found in Log4j 2. The library looked for `${…}` expressions in the text of a message and executed them, going as far as loading code from an address. It was enough to send such a string as a user name, and a server that merely *logged* it ended up in someone else's hands. Even passing the text as a separate argument did not help. Two lessons follow: someone else's text must not be *executed* in any form, and you have to be able to update your dependencies within hours.

## So that the disk does not run out

A log grows forever, a disk does not. A program that crashed because its own log took up all the space is a classic of the genre. So files are **rotated**: write up to a limit, start a new one, delete the oldest. In JUL `FileHandler` can do this:

```java
new FileHandler("clinic-%g.log", 1_000_000, 5, true);
// name pattern, limit in bytes, how many files, append
```

Five files of roughly a million bytes each, and the log will take no more. On servers in containers people often do not do even that: the program writes to standard output, and collecting and rotating is left to the environment.

> [!NOTE]
> Android has a log of its own, `android.util.Log`, and Logcat reads it. The levels are much the same: `Log.e`, `Log.w`, `Log.i`, `Log.d`. JUL exists there too and writes to the same place. The rules about passwords apply on a phone as well.

:::exercise The black box
Details are needed when disaster has struck, and the rest of the time they get in the way. Aircraft solved this with a black box; make one like it for a log.

Write a handler `BlackBox` that remembers the last `size` records. While all is well it stays silent. When a record of level `SEVERE` arrives, it prints the line `--- what happened before the failure ---`, then all the stored records starting from the oldest, and then that record itself. After this the memory is cleared. Every record is printed as the level, a space, the message.

@hint An `ArrayDeque` suits the memory: add new ones at the end, and when there are more than `size`, remove from the front.
@hint `record.getLevel().intValue() >= Level.SEVERE.intValue()` tells you whether this is trouble.
@hint The `SEVERE` record itself does not take a place among the `size` stored ones: check the level first and only then add.

```java starter jvm
import java.util.*;
import java.util.logging.*;

public class Main {
    static class BlackBox extends Handler {
        private final int size;
        BlackBox(int size) { this.size = size; }

        @Override
        public void publish(LogRecord record) {
            // TODO
        }

        @Override public void flush() { }
        @Override public void close() { }
    }

    public static void main(String[] args) {
        Logger log = Logger.getLogger("ua.clinic.box");
        log.setUseParentHandlers(false);
        log.setLevel(Level.ALL);
        log.addHandler(new BlackBox(3));

        log.info("start");
        log.fine("reading the schedule");
        log.fine("found 14 doctors");
        log.fine("opening the database");
        log.severe("the database is not responding");
        log.fine("trying the backup");
        log.severe("the backup is silent too");
    }
}
```
```java solution jvm
import java.util.*;
import java.util.logging.*;

public class Main {
    static class BlackBox extends Handler {
        private final int size;
        private final Deque<LogRecord> last = new ArrayDeque<>();
        BlackBox(int size) { this.size = size; }

        private static void print(LogRecord r) {
            System.out.println(r.getLevel() + " " + r.getMessage());
        }

        @Override
        public synchronized void publish(LogRecord record) {
            if (record.getLevel().intValue()
                    >= Level.SEVERE.intValue()) {
                System.out.println("--- what happened before the failure ---");
                last.forEach(BlackBox::print);
                last.clear();
                print(record);
                return;
            }
            last.addLast(record);
            if (last.size() > size) last.removeFirst();
        }

        @Override public void flush() { }
        @Override public void close() { }
    }

    public static void main(String[] args) {
        Logger log = Logger.getLogger("ua.clinic.box");
        log.setUseParentHandlers(false);
        log.setLevel(Level.ALL);
        log.addHandler(new BlackBox(3));

        log.info("start");
        log.fine("reading the schedule");
        log.fine("found 14 doctors");
        log.fine("opening the database");
        log.severe("the database is not responding");
        log.fine("trying the backup");
        log.severe("the backup is silent too");
    }
}
```
```output
--- what happened before the failure ---
FINE reading the schedule
FINE found 14 doctors
FINE opening the database
SEVERE the database is not responding
--- what happened before the failure ---
FINE trying the backup
SEVERE the backup is silent too
```
:::

## Summary

- A log is written for a person who was not there: when, where, what happened and to what.
- The level determines who has to react. Both the logger and the handler have a threshold, and one that is not set is inherited along the tree of names.
- Pass expensive messages as a lambda or with placeholders, and an exception as a separate argument, whole.
- Passwords, tokens and personal data do not belong in a log. Strip line breaks from other people's text.
- Projects usually log through SLF4J, and the application chooses the implementation.

We have mentioned secrets several times: passwords, tokens, hashes. It is time to talk about where they come from and why `Random` is no good for them.
