# OutOfMemoryError: kinds and causes

Two developers are comparing their crashes. Both have an `OutOfMemoryError`. The first increased the heap with `-Xmx`, and everything started working. The second did the same, and the program began to crash *more often*. Both acted logically and got opposite results, because it was a different memory that ran out.

`OutOfMemoryError` is not one error but a whole family under one class name. The JVM uses several kinds of memory, and each can be exhausted separately. The message tells you which one, so the first rule of this lesson is: **read what is written after the colon**.

## How much memory do we have

Before we run out of memory, let us see how much there is. The `Runtime` class answers three questions:

```java run jvm
Runtime runtime = Runtime.getRuntime();
long mb = 1024 * 1024;

long max = runtime.maxMemory() / mb;
long total = runtime.totalMemory() / mb;
long free = runtime.freeMemory() / mb;

System.out.println("heap growth limit:    " + max + " MB");
System.out.println("taken from the OS:    " + total + " MB");
System.out.println("free part of that:    " + free + " MB");
System.out.println("occupied by objects:  " + (total - free) + " MB");
System.out.println("still available:      " + (max - total + free) + " MB");
```
```output any
heap growth limit:    247 MB
taken from the OS:    30 MB
free part of that:    28 MB
occupied by objects:  2 MB
still available:      245 MB
```

The heap is like a workshop rented out in sections:

```text
0         used        total                      max
├──────────┼───────────┼──────────────────────────┤
│ objects  │ free      │  not taken from OS yet   │
└──────────┴───────────┴──────────────────────────┘
            freeMemory    max - total
```

The JVM takes a little memory from the operating system at once (`-Xms`) and takes more as needed, but it never crosses the `-Xmx` limit. If `-Xmx` is not set, HotSpot on an ordinary computer chooses a quarter of the physical memory.

> [!WARNING]
> `freeMemory()` is the free space in the part *already taken*, not everything available to you. A check like `if (freeMemory() < needed)` will panic too early. The right estimate is the last line of the example: `max - total + free`. And even that does not account for garbage that has not been collected yet.

## What the JVM does before it gives up

An `OutOfMemoryError` never appears at the first sign of a shortage. First the JVM tries everything it knows. When `new` finds no room, roughly the following happens (the exact order depends on the collector):

1. The collector cleans the **young generation**, where recently created objects live. Most of the time that is enough.
2. If there is still not enough room, the heap is expanded until it hits `-Xmx`.
3. A **full collection** of the entire heap starts, with compaction, so that the free scraps merge into one piece.
4. The last collection is merciless: it also clears **soft references** (`SoftReference`), that is, the caches somebody agreed to sacrifice.
5. Only if there is still no piece of the required size does an `OutOfMemoryError` fly.

An important conclusion follows. When you see `Java heap space`, it does not mean "the collector did not clean up in time". It means "there is nothing to clean up": all the objects in the heap are *needed* by somebody, that is, something refers to them. Calling `System.gc()` before a large allocation changes nothing, because the JVM would do the same by itself.

:::quiz
A program crashes with `Java heap space`. A colleague suggests adding `System.gc()` before the line where it crashes. Will it help?
- [ ] Yes, the garbage collector will have time to free some memory
- [x] No: before throwing the error, the JVM has already done a full collection
- [ ] Yes, but only if you call it twice
- [ ] No, because `System.gc()` works only with Metaspace
! An `OutOfMemoryError` is thrown after the last and most thorough collection. If that did not help, the objects are reachable, and one more collection will not touch them. You have to find out who is holding the references.
:::

## Java heap space

The most common kind. The heap is full of live objects, and the new one does not fit. Let us provoke it honestly by filling a list with 8 MB arrays:

```java run jvm
List<byte[]> hoard = new ArrayList<>();
try {
    while (true) {
        hoard.add(new byte[8 * 1024 * 1024]);
    }
} catch (OutOfMemoryError e) {
    int blocks = hoard.size();
    hoard.clear();                       // let everything go
    System.out.println(e.getMessage());
    System.out.println("blocks that fitted: " + blocks);
}
byte[] again = new byte[8 * 1024 * 1024];
System.out.println("after clearing there is room again");
```
```output any
Java heap space
blocks that fitted: 29
after clearing there is room again
```

With a limit of 256 MB we fitted 29 blocks, or 232 MB. The rest is housekeeping objects and the space the collector keeps empty so as to have somewhere to move the live ones.

Is a leak always to blame? No. Here are three different stories with the same message:

- **An honest shortage.** The data really is large. The cure: a bigger `-Xmx` or smaller portions.
- **One unwise allocation.** Somebody read a whole 2 GB file into an array, or created a buffer of the length an attacker sent. The cure: process the data as a stream, check sizes.
- **A leak.** A static collection, a cache with no limit, a forgotten listener. The objects are not needed, but something refers to them. A bigger `-Xmx` only postpones the crash by a few hours.

What tells the third from the first is a graph of memory used *right after garbage collection*. If that "floor" stays put, there is simply not enough memory. If it creeps up day after day, it is a leak.

## Requested array size exceeds VM limit

And here is a message where the heap is not to blame at all:

```java run jvm
int[] sizes = {Integer.MAX_VALUE, Integer.MAX_VALUE - 8};
for (int size : sizes) {
    try {
        int[] array = new int[size];
        System.out.println(array.length);
    } catch (OutOfMemoryError e) {
        System.out.println(size + ": " + e.getMessage());
    }
}
```
```output
2147483647: Requested array size exceeds VM limit
2147483639: Java heap space
```

The length of an array has type `int`, so the theoretical limit is `Integer.MAX_VALUE`. In reality HotSpot stops a few elements short of it: the object, together with its header, has to fit into internal limits. An array of 2,147,483,647 elements is *impossible in principle*, however much memory you provide, and the JVM says so without even looking into the heap. An array eight elements shorter is possible in principle; we just do not have 8 GB.

In practice this message almost always gives away an **arithmetic mistake**: the length was calculated wrongly, it overflowed, or it came from a damaged file. That is exactly why the collections in the standard library grow carefully and try not to cross the `Integer.MAX_VALUE - 8` line.

> [!NOTE]
> If the overflow produces a *negative* length, you get not an `Error` but a `NegativeArraySizeException`. Both symptoms come from one illness: nobody checked the number before `new`.

## GC overhead limit exceeded

Picture a cleaner who mops the floor all day long and gets one tile clean. Formally there is work going on, but it does no good. When the garbage collector falls into this mode, the program seems to be alive but is frozen: all the time goes on collecting.

To avoid hours of agony, HotSpot has a safety fuse. If more than **98%** of the time goes on collection and less than **2%** of the heap is freed, several times in a row, `GC overhead limit exceeded` is thrown. In Java 21 only the parallel collector (`-XX:+UseParallelGC`) makes this check, so with the others you will not see it.

The causes are the same as for `Java heap space`: the heap is all but full of live objects. The program just dies not of a sudden jump but of slow suffocation by small objects. The fuse can be switched off (`-XX:-UseGCOverheadLimit`), but that is like taking the battery out of a smoke alarm.

## Metaspace

Not all of the JVM's memory is in the heap. Descriptions of classes, their methods and constant pools are kept in a separate area, **Metaspace**, which takes memory straight from the operating system. By default it is unlimited, but it is often capped with `-XX:MaxMetaspaceSize`.

An ordinary program loads a few thousand classes and stops there. Metaspace grows without end when classes are *created on the fly*: proxies are generated, scripts are compiled, a web application is redeployed on a live server. A class can disappear only together with its loader, and the loader stays as long as there is the slightest reference to any object of any of its classes. One forgotten thread or static field, and the whole old version of the application stays in memory for ever.

> [!NOTE]
> There is no Metaspace on Android: ART stores class descriptions differently. What it does have is a hard heap limit per application, set by the device manufacturer. So on a phone you will most often meet an `OutOfMemoryError` caused by the heap, and ART kindly says in the message how many bytes were requested and how many were left.

## unable to create native thread

The full text is long: `unable to create native thread: possibly out of memory or process/resource limits reached`. The heap may be almost empty. It was the *operating system* that refused: each platform thread needs a stack, the system needs an entry in its tables, and the number of threads is limited.

This is where the answer to the riddle from the beginning of the lesson is hiding. The second developer had exactly this error. A bigger `-Xmx` let the JVM claim more of the process's memory, and even less was left for thread stacks. The opposite would have helped: a smaller heap or, better, fewer threads. The proper cure is a **thread pool**, which gives hundreds of tasks to a small team of workers. Or virtual threads, whose stacks live in the heap. We will get to both.

## Direct buffer memory

For fast input and output Java can allocate buffers *outside the heap*, so that the operating system reads and writes them directly. Such buffers have a limit of their own, `-XX:MaxDirectMemorySize`. If it is not set, it equals the size of the heap.

```java run jvm
import java.nio.ByteBuffer;

public class Main {
    public static void main(String[] args) {
        try {
            ByteBuffer.allocateDirect(1_500_000_000);
            System.out.println("there was enough");
        } catch (OutOfMemoryError e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output any
Cannot reserve 1500000000 bytes of direct buffer memory (allocated: 0, limit: 259522560)
```

In older versions the text was shorter: `Direct buffer memory`. The treachery here is that a small `ByteBuffer` object in the heap holds on to a large piece of memory outside. The collector sees a tiny object and is in no hurry to remove it, while the outside memory melts away.

## Everything in one table

| Message | What ran out | What to do |
|---|---|---|
| `Java heap space` | the heap is full of live objects | look for a leak, split the data, a bigger `-Xmx` |
| `GC overhead limit exceeded` | the heap is almost full, the collector toils in vain | the same |
| `Requested array size exceeds VM limit` | nothing: such an array is impossible | look for a mistake in the length calculation |
| `Metaspace` | room for class descriptions | look for a loader leak, raise the limit |
| `unable to create native thread` | the thread limit or the OS memory | a thread pool, a smaller `-Xss` or `-Xmx` |
| `Direct buffer memory`, `Cannot reserve …` | the limit on memory outside the heap | reuse buffers, raise the limit |

There is one more case, with no message at all: the process simply disappears. The operating system killed it, because *the whole computer* ran short of memory. On servers this is the work of the OOM killer in Linux; on Android, of the system that manages applications. From Java's point of view nothing happened: no exception, no `finally`. Look for the cause in the system log.

:::quiz
A server creates one platform thread per client. At 8,000 clients it crashes with `unable to create native thread`, while the heap is 15% full. What should be done?
- [ ] Double `-Xmx`
- [ ] Call `System.gc()` after every client
- [ ] Move to a newer JVM where this error has been removed
- [x] Limit the number of threads with a pool or move to virtual threads
! The heap is almost empty, so neither a bigger `-Xmx` nor garbage collection will help, and a bigger heap would even take memory away from the stacks. What ran out is operating system threads. They have to be spent sparingly: serve many clients with a small number of threads, or use virtual ones.
:::

:::exercise The diagnostician
Complete the method `diagnose`. It receives the message of an `OutOfMemoryError` (which may be `null`) and returns one of these pieces of advice:

- contains `heap space` or `GC overhead` → `heap: look for a leak`
- contains `array size` → `array: check the length`
- contains `Metaspace` → `classes: look for loaders`
- contains `native thread` → `threads: use a pool`
- contains `direct buffer`, *regardless of letter case* → `buffers: reuse them`
- anything else, including `null` → `unknown`

@hint Start with a check for `null`, or the very first method call will throw a `NullPointerException`.
@hint For a case-insensitive check convert the string to lower case: `message.toLowerCase(Locale.ROOT)`. Then your patterns must be in lower case too.

```java starter
import java.util.Locale;

public class Main {
    static String diagnose(String message) {
        return "unknown";   // TODO
    }

    public static void main(String[] args) {
        String[] messages = {
            "Java heap space",
            "GC overhead limit exceeded",
            "Requested array size exceeds VM limit",
            "Metaspace",
            "unable to create native thread: possibly out of memory",
            "Cannot reserve 100 bytes of direct buffer memory",
            "Direct buffer memory",
            null,
        };
        for (String message : messages) {
            System.out.println(diagnose(message));
        }
    }
}
```
```java solution
import java.util.Locale;

public class Main {
    static String diagnose(String message) {
        if (message == null) return "unknown";
        String text = message.toLowerCase(Locale.ROOT);
        if (text.contains("heap space") || text.contains("gc overhead")) {
            return "heap: look for a leak";
        }
        if (text.contains("array size")) return "array: check the length";
        if (text.contains("metaspace")) {
            return "classes: look for loaders";
        }
        if (text.contains("native thread")) return "threads: use a pool";
        if (text.contains("direct buffer")) {
            return "buffers: reuse them";
        }
        return "unknown";
    }

    public static void main(String[] args) {
        String[] messages = {
            "Java heap space",
            "GC overhead limit exceeded",
            "Requested array size exceeds VM limit",
            "Metaspace",
            "unable to create native thread: possibly out of memory",
            "Cannot reserve 100 bytes of direct buffer memory",
            "Direct buffer memory",
            null,
        };
        for (String message : messages) {
            System.out.println(diagnose(message));
        }
    }
}
```
```output
heap: look for a leak
heap: look for a leak
array: check the length
classes: look for loaders
threads: use a pool
buffers: reuse them
buffers: reuse them
unknown
```
:::

## Summary

- `OutOfMemoryError` comes in several kinds, and the cure depends on the text after the colon.
- Before `Java heap space` the JVM has already done a full collection and cleared the soft references: the remaining objects are needed by somebody.
- `maxMemory`, `totalMemory` and `freeMemory` describe the heap; the available space is `max - total + free`.
- An array of length `Integer.MAX_VALUE` is impossible with any amount of memory.
- Thread stacks, class descriptions and direct buffers live outside the heap. A bigger `-Xmx` gives them no extra memory and may even take some away; it only raises the default limit for direct buffers.

Now you can make a diagnosis. In the next lesson we decide whether an `OutOfMemoryError` is worth catching and how to write programs that never get that far.
