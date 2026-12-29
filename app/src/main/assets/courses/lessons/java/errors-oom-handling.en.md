# Surviving OutOfMemoryError

A photo editor opens a 108-megapixel picture. On an expensive phone all is well; on a cheap one there is not enough memory. What should the program do? "Crash" is an honest answer but a sad one: the user has three more pictures open with unsaved edits. It would be better to say "the picture is too big, shall I open a reduced copy?" and live on.

And now a different program: a server that has been running for more than two weeks, and suddenly every new request to it ends in an `OutOfMemoryError`. There is no point in living on here; this is not a life any more.

Both times an error of the same class with the same text was thrown. The difference is *what exactly* did not fit and *what was left afterwards*. In this lesson we learn to tell these cases apart and, more importantly, to write code in which they do not arise.

## When catching is appropriate

Catching makes sense if three conditions hold:

1. **The allocation is large and single.** It is the one that fails, not some random `new String` next door.
2. **There is a fallback plan** that needs far less memory.
3. **Nothing is spoiled halfway**: before the failing line we had not touched any shared data yet.

The photo editor passes on all three counts:

```java run jvm
public class Main {
    /** Bytes needed for a picture: 4 bytes per pixel. */
    static byte[] loadPixels(int width, int height, int shrink) {
        long size = 4L * (width / shrink) * (height / shrink);
        if (size > Integer.MAX_VALUE - 8) {
            throw new OutOfMemoryError("will not fit into an array");
        }
        return new byte[(int) size];
    }

    static byte[] open(int width, int height) {
        for (int shrink = 1; shrink <= 16; shrink *= 2) {
            try {
                byte[] pixels = loadPixels(width, height, shrink);
                System.out.println("opened, reduced by " + shrink);
                return pixels;
            } catch (OutOfMemoryError e) {
                System.out.println("did not fit, reduced by " + shrink);
            }
        }
        throw new IllegalStateException("the picture is too big");
    }

    public static void main(String[] args) {
        open(400, 300);
        open(12_000, 9_000);
    }
}
```
```output
opened, reduced by 1
did not fit, reduced by 1
opened, reduced by 2
```

The full picture needs 432 MB; halved along each side it needs 108 MB, and that does fit. When `new byte[…]` fails, the array simply does not appear. The heap is the same as a moment ago, with plenty of room left for small objects.

> [!TIP]
> Better still, do the sums in advance. The dimensions of a picture are written at the beginning of the file, so the program can choose the scale *before* the first attempt by comparing the need with the available space. Let the catch remain a safety net, not the main means of control.

## When the catch crashes too

The opposite case: the heap has been filled by thousands of small objects, and all of them are still alive. The error will be thrown on some random line, and a surprise awaits us in the `catch`:

```java run jvm
List<byte[]> hoard = new ArrayList<>();
try {
    while (true) hoard.add(new byte[1_000_000]);
} catch (OutOfMemoryError e) {
    System.out.println("to the rescue: preparing a report");
    try {
        byte[] report = new byte[2_000_000];
        System.out.println("report ready: " + report.length);
    } catch (OutOfMemoryError again) {
        System.out.println("no memory for the report either");
    }
}
hoard.clear();
byte[] report = new byte[2_000_000];
System.out.println("released first, and now it worked");
```
```output
to the rescue: preparing a report
no memory for the report either
released first, and now it worked
```

The list `hoard` is declared *before* the `try`, so in the `catch` block it is still reachable and all the memory is still occupied. Even a modest `"error: " + e` creates new objects and may fail a second time. Then the first error is lost, and the second one flies out of the `catch`.

Hence the order of actions: **release first, talk later**. Set the references to large data to null, clear the collection, leave the method where it lived, and only then write to the log.

> [!DEEP]
> Is there enough memory for the `OutOfMemoryError` object itself? HotSpot has taken care of that: a few instances of the error are created in advance, at start-up. If a new one cannot be allocated, a ready-made one is thrown. That is why logs sometimes contain an `OutOfMemoryError` without a single line of stack trace: the spares with a stack trace have run out, and only the simplest one was left.

### A reserve buffer

An old trick lets you say goodbye with dignity. From the very beginning the program keeps an "emergency ration", and at the critical moment it burns it:

```java run jvm
import java.util.ArrayList;
import java.util.List;

public class Main {
    static byte[] reserve = new byte[8_000_000];
    static final List<byte[]> cache = new ArrayList<>();

    public static void main(String[] args) {
        try {
            while (true) cache.add(new byte[1_000_000]);
        } catch (OutOfMemoryError e) {
            reserve = null;                    // use up the reserve
            byte[] draft = new byte[2_000_000];
            System.out.println("draft saved, bytes: "
                    + draft.length);
        }
    }
}
```
```output
draft saved, bytes: 2000000
```

Now the `catch` has a few megabytes to write the open document to disk and finish. Note that the goal here is to *save and leave*, not to go on working as if nothing had happened.

:::quiz
Why could the report not be created in the first `hoard` example, even though the loop that was filling the memory had already been cut short?
- [ ] The garbage collector does not work inside a `catch` block
- [x] `hoard` is still referenced, so not a single array has become garbage
- [ ] After an `OutOfMemoryError` the JVM forbids new allocations
- [ ] A 2 MB array exceeds an internal limit of the JVM
! The collector removes what cannot be reached from live variables. The list is declared before the `try` and used after it, so it is alive together with everything in it. As soon as `clear()` was called, the same 2 MB were allocated without trouble.
:::

## One thread died, the others live on

An `OutOfMemoryError` flies up the stack of the thread that had the bad luck to ask for memory. The other threads never hear about it:

```java run jvm
import java.util.ArrayList;
import java.util.List;

public class Main {
    static void greedy() {
        List<byte[]> hoard = new ArrayList<>();
        while (true) hoard.add(new byte[1_000_000]);
    }

    public static void main(String[] args) throws Exception {
        Thread worker = new Thread(Main::greedy, "glutton");
        worker.setUncaughtExceptionHandler((thread, error) ->
                System.out.println(thread.getName() + ": " + error));
        worker.start();
        worker.join();

        System.out.println("thread alive? " + worker.isAlive());
        byte[] mine = new byte[50_000_000];
        System.out.println("main thread is working: " + mine.length);
    }
}
```
```output
glutton: java.lang.OutOfMemoryError: Java heap space
thread alive? false
main thread is working: 50000000
```

When the "glutton" thread ended, its local variable `hoard` disappeared along with its stack, and all the memory was free again. A wonderful result, it seems. But look at it through the eyes of a server. The thread that died was the one *sending out emails*. The site opens, orders are accepted, the monitoring is green, and no email has gone out for two days. A half-alive program is often worse than a dead one, because a dead one gets noticed and restarted.

It can be worse than that. The heap is shared, so the error goes not to the one who ate it but to whoever asked *next*. The glutton may occupy 99% and work in peace, while its innocent neighbours crash.

## Let it crash loudly

So the usual advice for servers is this: allow the process to die, but make its death useful. HotSpot has launch options for that:

```text
-XX:+ExitOnOutOfMemoryError
      end the process right after the first such error
-XX:+CrashOnOutOfMemoryError
      the same, but with a crash report
-XX:+HeapDumpOnOutOfMemoryError
      save a snapshot of the heap to an .hprof file first
-XX:HeapDumpPath=/path
      where to put it
```

The first option, paired with a supervisor that restarts the process (systemd, Docker, Kubernetes), gives a simple and reliable scheme: it fell, it got up, it works with clean memory. Mind one subtlety: the option fires at the moment the JVM throws the error, even if your code was going to catch it. So the photo trick from the first example does not work together with `ExitOnOutOfMemoryError`, and you have to choose one or the other.

`HeapDumpOnOutOfMemoryError`, on the other hand, is worth having on a server at all times: in everyday life it costs nothing, and on the day of the crash it provides the only real evidence.

> [!WARNING]
> A heap dump contains *everything* that was in memory: passwords, tokens, users' correspondence. Treat an `.hprof` file like a database backup and do not post it in a group chat.

## How not to reach the edge

The best way to survive an `OutOfMemoryError` is not to cause one. Almost all the techniques come down to one question: **does this number have an upper bound?**

### Process as a stream, not as a whole

The difference between "read the file in" and "keep reading the file" is the difference between O(n) and O(1) memory. Let us add up five million numbers, each on a line of its own. If we put all those lines into a list, they would not fit into our 256 MB heap:

```java run jvm
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;

public class Main {
    /** A pretend file: yields the line "7\n" a given number of times. */
    static class Endless extends Reader {
        private long left;
        Endless(long lines) { left = lines * 2; }

        @Override
        public int read(char[] buffer, int off, int len) {
            if (left == 0) return -1;
            int n = (int) Math.min(len, left);
            for (int i = 0; i < n; i++) {
                buffer[off + i] = (left-- % 2 == 0) ? '7' : '\n';
            }
            return n;
        }

        @Override
        public void close() { }
    }

    public static void main(String[] args) throws IOException {
        long sum = 0;
        long lines = 0;
        try (BufferedReader in = new BufferedReader(new Endless(5_000_000))) {
            String line;
            while ((line = in.readLine()) != null) {
                sum += Integer.parseInt(line);
                lines++;
            }
        }
        System.out.println(lines + " lines, sum " + sum);
    }
}
```
```output
5000000 lines, sum 35000000
```

At any moment one line lives in memory, not five million. Had we collected them in a `List<String>`, the objects alone would have taken about 240 MB (each `String` together with its byte array is 48 bytes), and another 20 MB would have gone on references. The program would work on a test file and crash on the real one.

### Set limits

- **A queue** between whoever creates the work and whoever does it must have a maximum size. An unbounded queue is a leak waiting for a slow day.
- **A cache** must throw old things out. How to make a cache of 100 entries in ten lines is something we will see in the chapter on collections.
- **A size that came from outside** is checked before `new byte[size]`. Otherwise somebody will write "length 2,000,000,000" in a header and floor you with four bytes.

### Soft references

Sometimes you would like to tell the collector: "Keep this while there is room, and when things get tight, throw it away." That is exactly what `SoftReference` does. The specification guarantees that all softly reachable objects will be cleared *before* an `OutOfMemoryError` is thrown.

```java run jvm
import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.List;

public class Main {
    public static void main(String[] args) {
        SoftReference<byte[]> preview =
                new SoftReference<>(new byte[20_000_000]);
        System.out.println("in the cache: " + (preview.get() != null));

        List<byte[]> pressure = new ArrayList<>();
        try {
            while (true) pressure.add(new byte[5_000_000]);
        } catch (OutOfMemoryError e) {
            pressure.clear();
        }
        System.out.println("after pressure: " + (preview.get() != null));
    }
}
```
```output
in the cache: true
after pressure: false
```

Every time you take something from such a cache, you must be ready for `null` and able to create the object anew. Soft references are handy for small things but no substitute for a real cache: you do not control what disappears and when, and the collector gets extra work. A bounded size is more predictable. More about the kinds of references in the chapter on the JVM.

## Hunting for a leak

Suppose the memory really is melting away. We work like detectives, step by step:

1. **Confirm it.** Look at the memory used after full collections. If it keeps growing, there is a leak.
2. **Take a heap dump.** On a live process that is the command `jcmd <pid> GC.heap_dump file.hprof`; after a crash, the file from `HeapDumpOnOutOfMemoryError`.
3. **Open it in an analyser.** Eclipse MAT, VisualVM or Android Studio will show which class's objects take up the most.
4. **Find who is holding on.** The main question is not "what is there a lot of?" but "*why* is it alive?" The analyser builds the chain of references from a **root** (a static field, a thread's stack) to the object.
5. **Compare two dumps** taken some time apart. The class whose numbers only grow is your suspect.

The chain usually looks like this:

```text
static Map SESSIONS            ← the root: lives for ever
  └─ HashMap$Node
       └─ Session              ← should have gone after logout
            └─ User
                 └─ byte[] avatar   (2 MB)
```

The 2 MB avatars are the victims here, and the culprit is a static map from which somebody forgot to remove the session. Note that you have to search *from the bottom up*, from the large object to whoever is clinging to it.

:::quiz
The analyser shows that 80% of the heap is taken by `byte[]`. What is the next step?
- [ ] Replace the byte arrays with `ArrayList<Byte>`
- [ ] Increase `-Xmx`, because arrays are always large
- [x] Follow the chain of references from these arrays to the root
- [ ] Wrap every `new byte[]` in `try … catch`
! `byte[]` sits inside strings, buffers and pictures, so by itself this fact says almost nothing. What matters is why the arrays are still reachable. `ArrayList<Byte>` would use several times more memory, and the other options treat the symptom.
:::

:::exercise A cache with a conscience
Complete the class `PreviewCache`, which stores pictures (byte arrays) by name, but no more than `limit` bytes **in total**. The rules for `put(name, data)`:

- if the array itself is larger than `limit`, it is not accepted and `false` is returned;
- otherwise the entries added earliest are thrown out until the new one fits, then it is added and `true` is returned.

The method `names()` returns the list of names in the order they were added, `used()` the number of occupied bytes. Names do not repeat.

@hint Keep two lists, `names` and `blobs`, with matching positions. The oldest entry has index 0.
@hint Make the "larger than limit" check first, or the loop will throw everything out and still not help.
@hint The loop: `while (used + data.length > limit)`, remove element zero from both lists and reduce `used` by the length of the removed array.

```java starter
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class PreviewCache {
        private final long limit;
        private long used;
        private final List<String> names = new ArrayList<>();
        private final List<byte[]> blobs = new ArrayList<>();

        PreviewCache(long limit) { this.limit = limit; }

        boolean put(String name, byte[] data) {
            names.add(name);          // TODO: what about the limit?
            blobs.add(data);
            used += data.length;
            return true;
        }

        List<String> names() { return names; }
        long used() { return used; }
    }

    public static void main(String[] args) {
        PreviewCache cache = new PreviewCache(1000);
        System.out.println(cache.put("cat", new byte[400]));
        System.out.println(cache.put("dog", new byte[500]));
        System.out.println(cache.put("whale", new byte[300]));
        System.out.println(cache.names() + " " + cache.used());
        System.out.println(cache.put("elephant", new byte[5000]));
        System.out.println(cache.put("beetle", new byte[900]));
        System.out.println(cache.names() + " " + cache.used());
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class PreviewCache {
        private final long limit;
        private long used;
        private final List<String> names = new ArrayList<>();
        private final List<byte[]> blobs = new ArrayList<>();

        PreviewCache(long limit) { this.limit = limit; }

        boolean put(String name, byte[] data) {
            if (data.length > limit) return false;
            while (used + data.length > limit) {
                names.remove(0);
                used -= blobs.remove(0).length;
            }
            names.add(name);
            blobs.add(data);
            used += data.length;
            return true;
        }

        List<String> names() { return names; }
        long used() { return used; }
    }

    public static void main(String[] args) {
        PreviewCache cache = new PreviewCache(1000);
        System.out.println(cache.put("cat", new byte[400]));
        System.out.println(cache.put("dog", new byte[500]));
        System.out.println(cache.put("whale", new byte[300]));
        System.out.println(cache.names() + " " + cache.used());
        System.out.println(cache.put("elephant", new byte[5000]));
        System.out.println(cache.put("beetle", new byte[900]));
        System.out.println(cache.names() + " " + cache.used());
    }
}
```
```output
true
true
true
[dog, whale] 800
false
true
[beetle] 900
```
:::

## Summary

- Catching an `OutOfMemoryError` is appropriate around one large allocation, when there is a cheaper plan and nothing has been left half done.
- In the `catch`, release memory first and write the report afterwards: otherwise the handler itself will crash.
- The error kills one thread and the rest live on. For a server that is often worse than a complete stop, which is where `ExitOnOutOfMemoryError` and a heap dump help.
- Queues, caches and sizes that come from outside must have a limit, and large data is processed in portions.
- A leak is found by following the chain of references from the object to the root.

Anyone can run out of memory. The next errors, however, appear when a program was built with one set of classes and launched with another.
