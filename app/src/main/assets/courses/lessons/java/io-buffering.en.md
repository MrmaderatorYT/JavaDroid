# Buffering and the cost of a system call

Two programs write the same 100,000 bytes to a file. They differ in a single word:

```java run
Path file = Files.createTempFile("cost", ".bin");
try {
    long t0 = System.nanoTime();
    try (OutputStream out = new FileOutputStream(file.toFile())) {
        for (int i = 0; i < 100_000; i++) out.write(i);
    }
    long t1 = System.nanoTime();
    try (OutputStream out = new BufferedOutputStream(
            new FileOutputStream(file.toFile()))) {
        for (int i = 0; i < 100_000; i++) out.write(i);
    }
    long t2 = System.nanoTime();
    System.out.println("no buffer:   " + (t1 - t0) / 1000 + " µs");
    System.out.println("with buffer: " + (t2 - t1) / 1000 + " µs");
} finally {
    Files.delete(file);
}
```
```output any
no buffer:   187412 µs
with buffer: 2893 µs
```

The difference is dozens of times over, although the loop is the same, the disk is the same and so is the result on it. Where did the time go? Not into the work, but into trips to ask for permission.

## A program cannot write to a disk

Your code has no access to the disk, the network or the screen. The processor runs it in a restricted mode in which talking to devices is forbidden. Only the **kernel** of the operating system has that authority. Otherwise any game could read your messages straight from the sectors of the drive.

When a program needs to write a byte, it asks the kernel. That request is a **system call**. The processor switches to privileged mode, the kernel checks whether the file is open and whether you have the right to write to it, copies the data to its own memory and hands control back. Copying one byte costs next to nothing, but the whole ceremony around it takes from hundreds of nanoseconds to microseconds. Next to adding two numbers, which takes less than a nanosecond, that is an eternity.

The key observation: **the price of the ceremony hardly depends on the amount of data**. Writing 1 byte costs about the same as writing 8000. Imagine that the shop is a twenty-minute walk away and you need 30 eggs. You can fetch them in thirty trips, or you can take a tray.

## Counting the trips

The time depends on the device, the number of calls does not. Let us write a decorator that pretends to be a file and counts how many times it was approached:

```java run
import java.io.*;

public class Main {
    static class CallCounter extends OutputStream {
        int calls;
        long bytes;
        @Override public void write(int b) {
            calls++;
            bytes++;
        }
        @Override public void write(byte[] b, int off, int len) {
            calls++;
            bytes += len;
        }
    }

    static void fill(OutputStream out) throws IOException {
        for (int i = 0; i < 100_000; i++) out.write(i);
        out.flush();
    }

    public static void main(String[] args) throws IOException {
        CallCounter direct = new CallCounter();
        fill(direct);
        System.out.println(direct.calls + " calls, "
                + direct.bytes + " bytes");

        CallCounter target = new CallCounter();
        fill(new BufferedOutputStream(target, 8192));
        System.out.println(target.calls + " calls, "
                + target.bytes + " bytes");
    }
}
```
```output
100000 calls, 100000 bytes
13 calls, 100000 bytes
```

A hundred thousand against thirteen: twelve full portions of 8192 and the remainder. Each call at the level of `FileOutputStream` turns into roughly one system call, so this is exactly what saved the second program.

## What is inside a buffer

`BufferedOutputStream` does nothing magical. Inside it there is an array and a counter of occupied cells:

```text
write(b) ──► [ x x x x x x · · · · ]     count = 6
                          ▲
             array full or flush()?
                          │
                          ▼
             out.write(buf, 0, count)    one call
             count = 0
```

A byte is put into the array, which is an ordinary write to memory. When there is no room left, the whole array goes to the inner stream in one go. And if you happen to be writing a big chunk anyway, no smaller than the buffer, `BufferedOutputStream` empties its own array and passes yours along directly, with no extra copying.

Reading is the mirror image. `BufferedInputStream` asks the file for 8192 bytes at once and then deals them out one by one from its array. The program sees `read()` byte by byte, the kernel sees rare large requests.

Hence a simple rule for when a buffer is needed:

- you read or write in **small pieces** (a byte, `readInt`, a line): wrap it;
- you read or write in **large arrays** yourself: a wrapper adds nothing, you already are the buffer.

A size of 8 KB suits almost every case. Going from 1 byte to 8 KB cuts the number of calls 8192 times, going from 8 to 64 KB only 8 times, and by then the ceremony is no longer the main expense. A megabyte buffer mostly wastes memory.

:::quiz
A program copies a file in a loop with `byte[] chunk = new byte[65536]` and `in.read(chunk)`. A colleague advises wrapping both streams in `Buffered…`. What will change?
- [ ] It will run about 8 times faster, because the standard buffer is 8 KB
- [x] Almost nothing, because the portions are larger than the buffer as it is
- [ ] It will run half as fast because every byte is copied twice
- [ ] The copy will be more reliable, because a buffer checks for errors
! A buffer helps only when the accesses are small. For a request no smaller than their own array, the `Buffered` streams pass the work straight to the inner stream, so there will be neither a speed-up nor double copying. A buffer does not check for errors.
:::

## Peek and go back

A buffer gives you one more ability that a raw file stream lacks: going back a little. `mark(n)` remembers the position and promises that you will not move more than `n` bytes away from it, and `reset()` takes you back there. That is how a file format is determined from its first bytes without spoiling the stream for whoever will read it in earnest:

```java run jvm
import java.io.*;

public class Main {
    static String detect(InputStream in) throws IOException {
        in.mark(4);
        byte[] head = in.readNBytes(4);
        in.reset();
        if (head.length >= 2 && head[0] == 'P' && head[1] == 'K')
            return "a ZIP archive";
        if (head.length == 4 && head[1] == 'P' && head[2] == 'N')
            return "a PNG image";
        return "something else";
    }

    public static void main(String[] args) throws IOException {
        byte[] file = {'P', 'K', 3, 4, 20, 0};
        InputStream in = new BufferedInputStream(
                new ByteArrayInputStream(file));
        System.out.println(detect(in));
        System.out.println("bytes left: "
                + in.readAllBytes().length);
    }
}
```
```output
a ZIP archive
bytes left: 6
```

Not every stream can do this. You can ask with the method `markSupported()`: `FileInputStream` answers `false`, `BufferedInputStream` answers `true`. Read more after `mark` than you promised, and `reset()` has the right to throw an `IOException`.

## When data disappears

Everything has a price. While the bytes sit in the array, they are **not** on the disk. A program that forgot to close the stream leaves them there forever:

```java run jvm
Path file = Files.createTempFile("lost", ".txt");
try {
    Writer writer = new BufferedWriter(new FileWriter(file.toFile()));
    writer.write("important entry");
    System.out.println("after write: " + Files.size(file));
    writer.flush();
    System.out.println("after flush: " + Files.size(file));
    writer.write(", and one more");
    // close() was forgotten
    System.out.println(Files.readString(file));
    writer.close();
    System.out.println(Files.readString(file));
} finally {
    Files.delete(file);
}
```
```output
after write: 0
after flush: 15
important entry
important entry, and one more
```

The `flush()` method pushes what has accumulated further along, and `close()` first does a `flush()` and then closes. The garbage collector will not do this for you: it will clear the array away together with your bytes.

The bug has a recognisable signature. The file is either empty (there was less data than the buffer holds) or cut off in the middle of a word, with a size divisible by 8192. If you see that, look for an unclosed stream. You already know the cure: `try-with-resources`, and the *outer* layer is the one to close. If you close just the `FileOutputStream`, the bytes in the `BufferedOutputStream` above it stay where they are.

When do you need an explicit `flush()`? When somebody is waiting for your data right now: the peer at the other end of the network, a person in front of the screen, a log you want to have intact even after a crash. Calling it after every line of an ordinary file, on the other hand, means throwing the buffer in the bin and going back to thousands of trips.

> [!DEEP]
> `flush()` does not yet guarantee that the data is on the *disk*. It gives the data to the kernel, and the kernel puts it into its cache in memory and writes it to the device later. Such data survives a crash of the program but not a sudden loss of power. That is not good enough for a database, so it asks for `FileChannel.force(true)` or `FileDescriptor.sync()`: the call returns only when the device has confirmed the write. It costs milliseconds, so it is done once per transaction, not once per byte.

```text
your array ──flush()──► kernel cache ──force()──► drive
   │                        │                       │
   dies with                dies with               survives
   the program              the power               both
```

## PrintStream, an old acquaintance

`System.out`, which you have been using since the first lesson, is also a stream built with decorators. Its type is `PrintStream`, and it has two peculiarities.

The first: it **never throws** an `IOException`. If the connection breaks or the space runs out, `println` keeps quiet and merely raises an internal flag. You can find out about it with the method `checkError()`:

```java run
OutputStream broken = new OutputStream() {
    @Override public void write(int b) throws IOException {
        throw new IOException("disk full");
    }
};
PrintStream out = new PrintStream(broken);
out.println("important data");
System.out.println("no exception, error: " + out.checkError());
```
```output
no exception, error: true
```

For a console that is sensible: nobody wants a `try` around every `println`. For a file with a report it is a trap, so a `BufferedWriter` is the better choice there.

The second peculiarity: a `PrintStream` can flush its buffer on every `println` (the `autoFlush` parameter). That makes printing thousands of lines in a loop slow. If you have a lot to print, collect the text in a `StringBuilder` and output it in one go:

```java
// 10,000 trips to the console
for (int i = 0; i < 10_000; i++) System.out.println(i);

// one big trip
StringBuilder text = new StringBuilder();
for (int i = 0; i < 10_000; i++) text.append(i).append('\n');
System.out.print(text);
```

:::quiz
A program writes a log through `new PrintWriter(new BufferedWriter(new FileWriter("log.txt")))` and ends abruptly with a call to `Runtime.halt`. The last lines are missing from the file. Where were they?
- [ ] In the kernel cache, which had no time to write them to disk
- [x] In the array of the `BufferedWriter`, in the heap of the program itself
- [ ] On the disk, but without an end-of-file mark
- [ ] On the stack of the method that called `println`
! Without `flush` or `close` the lines never even reached the kernel. Had they got there, they would have survived the end of the process: the kernel cache does not depend on it. That is why logs turn on automatic flushing or call `flush` for important entries.
:::

:::exercise Your own buffer
Write `MiniBuffer`, a simplified `BufferedOutputStream` with a buffer of 4 bytes. The inner stream `Tap` prints every portion it receives in square brackets.

The rules: put each byte into the array; once the array has become full, pass it *immediately* to the inner stream in a single call. `flush()` passes on what has accumulated, but an empty portion must not be passed on. `close()` calls `flush()`.

@hint You need the fields `byte[] buf = new byte[4]` and `int count`.
@hint Move "pass on what has accumulated" into a private method `drain()`. Both `write`, when `count == buf.length`, and `flush()` call it.
@hint In `drain()`, first check `count > 0`, and reset the counter after writing.

```java starter
import java.io.*;

public class Main {
    static class Tap extends OutputStream {
        @Override public void write(int b) {
            System.out.println("[" + (char) b + "]");
        }
        @Override public void write(byte[] b, int off, int len) {
            System.out.println("[" + new String(b, off, len) + "]");
        }
    }

    static class MiniBuffer extends OutputStream {
        private final OutputStream out;
        MiniBuffer(OutputStream out) { this.out = out; }

        @Override public void write(int b) throws IOException {
            out.write(b);   // TODO: collect 4 bytes at a time
        }
    }

    public static void main(String[] args) throws IOException {
        try (var out = new MiniBuffer(new Tap())) {
            for (char c : "HELLO".toCharArray()) out.write(c);
            out.flush();
            out.flush();
            for (char c : "BUFFERS".toCharArray()) out.write(c);
        }
    }
}
```
```java solution
import java.io.*;

public class Main {
    static class Tap extends OutputStream {
        @Override public void write(int b) {
            System.out.println("[" + (char) b + "]");
        }
        @Override public void write(byte[] b, int off, int len) {
            System.out.println("[" + new String(b, off, len) + "]");
        }
    }

    static class MiniBuffer extends OutputStream {
        private final OutputStream out;
        private final byte[] buf = new byte[4];
        private int count;
        MiniBuffer(OutputStream out) { this.out = out; }

        @Override public void write(int b) throws IOException {
            buf[count++] = (byte) b;
            if (count == buf.length) drain();
        }
        private void drain() throws IOException {
            if (count > 0) {
                out.write(buf, 0, count);
                count = 0;
            }
        }
        @Override public void flush() throws IOException {
            drain();
            out.flush();
        }
        @Override public void close() throws IOException {
            flush();
            out.close();
        }
    }

    public static void main(String[] args) throws IOException {
        try (var out = new MiniBuffer(new Tap())) {
            for (char c : "HELLO".toCharArray()) out.write(c);
            out.flush();
            out.flush();
            for (char c : "BUFFERS".toCharArray()) out.write(c);
        }
    }
}
```
```output
[HELL]
[O]
[BUFF]
[ERS]
```
:::

## Summary

- Every direct access to a file or the network is a system call, and its price hardly depends on the number of bytes.
- A buffer gathers small accesses into large ones: 100,000 calls became thirteen.
- While data is in the buffer, it does not exist outside. `close()` on the outer stream is mandatory, and `flush()` is needed when somebody is waiting.
- `flush()` gives the data to the kernel, `force()` makes it write the data to the device.
- `PrintStream` hides errors. For important files take streams that throw exceptions.

All this time we have been writing to temporary files of some sort without explaining where they come from. The next lesson is about the file system: paths, directories and everything you do with them.
