# NIO: buffers and channels

In a file of a million records, one has to be changed. Every record is 16 bytes, so the right place is known down to the byte: number × 16. An `InputStream` is helpless here: it flows from beginning to end, and to write anything you would have to rewrite the whole file. What we want is to jump into the middle, fix four bytes and leave.

That is exactly how databases work, and for this purpose Java 1.4 introduced the package `java.nio` (new I/O, which has long since stopped being new). It follows a different model:

- a **channel** is a two-way connection to a file or the network;
- a **buffer** is a region of memory that the channel writes from and reads into.

A stream puts bytes into your hands. A channel always works through a buffer, and until you make friends with the buffer, NIO will seem temperamental.

## ByteBuffer: an array with three marks

A `ByteBuffer` is an array of bytes and three numbers that describe where you are:

- **capacity**: how much it holds, a constant;
- **position**: the index of the next byte to be read or written;
- **limit**: the boundary up to which you may go.

It always holds that `0 ≤ position ≤ limit ≤ capacity`. Let us see how the marks move:

```java run jvm
import java.nio.ByteBuffer;

public class Main {
    static void show(String step, ByteBuffer b) {
        System.out.println(step + ": pos=" + b.position()
                + " lim=" + b.limit() + " cap=" + b.capacity());
    }

    public static void main(String[] args) {
        ByteBuffer buf = ByteBuffer.allocate(8);
        show("new      ", buf);
        buf.put((byte) 'J').put((byte) 'V').put((byte) 'M');
        show("after put", buf);
        buf.flip();
        show("flip     ", buf);
        System.out.println((char) buf.get());
        show("after get", buf);
        buf.compact();
        show("compact  ", buf);
        buf.clear();
        show("clear    ", buf);
    }
}
```
```output
new      : pos=0 lim=8 cap=8
after put: pos=3 lim=8 cap=8
flip     : pos=0 lim=3 cap=8
J
after get: pos=1 lim=3 cap=8
compact  : pos=2 lim=8 cap=8
clear    : pos=0 lim=8 cap=8
```

The same thing in pictures:

```text
after put()    [J][V][M][ ][ ][ ][ ][ ]
                         ▲pos           ▲limit

flip()         [J][V][M][ ][ ][ ][ ][ ]
                ▲pos     ▲limit

after get()    [J][V][M][ ][ ][ ][ ][ ]
                   ▲pos  ▲limit

compact()      [V][M][M][ ][ ][ ][ ][ ]
                      ▲pos              ▲limit
```

A buffer lives in two modes, although no flag tells you so. While you are *filling* it, the position points at the first free cell. While you are *draining* it, the position points at the first unread byte. The switch between the modes is made by `flip()`: it sets the limit to where the filling stopped and the position to the start.

From there, two roads lead back to filling:

- `clear()` forgets everything. Despite the name it does not erase the bytes, it only moves the marks;
- `compact()` shifts the unread remainder to the start and puts the position right after it. You need it when not everything was taken out of the buffer and the channel is ready to give more.

A forgotten `flip()` is mistake number one in NIO. The program asks the channel to write the buffer, and it writes the *empty space* from the position to the limit:

```java run jvm
import java.nio.ByteBuffer;

public class Main {
    public static void main(String[] args) {
        ByteBuffer buf = ByteBuffer.allocate(6);
        buf.put("abc".getBytes());
        // flip() was forgotten
        byte[] wrong = new byte[buf.remaining()];
        buf.get(wrong);
        System.out.println(java.util.Arrays.toString(wrong));

        buf.clear();
        buf.put("abc".getBytes()).flip();
        byte[] right = new byte[buf.remaining()];
        buf.get(right);
        System.out.println(java.util.Arrays.toString(right));
    }
}
```
```output
[0, 0, 0]
[97, 98, 99]
```

`remaining()` is the difference limit − position, that is, "how much further you may go". Trying to step over the boundary gives a `BufferUnderflowException` when reading and a `BufferOverflowException` when writing.

:::quiz
A buffer with a capacity of 100 was filled with 40 bytes, then `flip()` was called and 10 bytes were read. What does `remaining()` give after `compact()`?
- [ ] 30, because that is how many bytes are left to read
- [ ] 90, because the space of the bytes already read was freed
- [x] 70, because after `compact` the buffer is in filling mode again
- [ ] 100, because `compact` prepares the buffer for a new use
! After `compact` the 30 unread bytes lie at the start, position = 30, limit = 100. `remaining()` now says how much more you can *put in*: 70. The answer "30" would have been right before `compact`.
:::

## Numbers in a buffer

`ByteBuffer` can do the same as `DataOutputStream`, and a little more. You can choose the byte order, and you can write and read at an **absolute** index without moving the position:

```java run
import java.nio.*;

public class Main {
    static String hex(ByteBuffer b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b.array()) s.append(String.format("%02x ", x));
        return s.toString().trim();
    }

    public static void main(String[] args) {
        ByteBuffer buf = ByteBuffer.allocate(8);
        System.out.println(buf.order());
        buf.putInt(1000);
        buf.order(ByteOrder.LITTLE_ENDIAN).putInt(1000);
        System.out.println(hex(buf));

        buf.putInt(0, 7);            // absolute index
        System.out.println(hex(buf) + "  pos=" + buf.position());
    }
}
```
```output
BIG_ENDIAN
00 00 03 e8 e8 03 00 00
07 00 00 00 e8 03 00 00  pos=8
```

## FileChannel: a jump into the middle

Now we have the means to solve the problem from the start of the lesson. `FileChannel` reads and writes at a given position in the file. A record will consist of `int id`, `int balance` and `long updated`, 16 bytes in all:

```java run jvm
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static final int SIZE = 16;

    static void write(FileChannel ch, int n, int id, int balance)
            throws IOException {
        ByteBuffer b = ByteBuffer.allocate(SIZE);
        b.putInt(id).putInt(balance).putLong(0L).flip();
        long at = (long) n * SIZE;
        while (b.hasRemaining()) at += ch.write(b, at);
    }

    static int balance(FileChannel ch, int n) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4);
        long at = (long) n * SIZE + 4;
        while (b.hasRemaining()) {
            int got = ch.read(b, at);
            if (got < 0) throw new java.io.EOFException();
            at += got;
        }
        return b.flip().getInt();
    }

    public static void main(String[] args) throws IOException {
        Path file = Files.createTempFile("bank", ".dat");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            for (int i = 0; i < 1000; i++) write(ch, i, i, 100);
            write(ch, 777, 777, 5000);          // just 16 bytes
            System.out.println(balance(ch, 776));
            System.out.println(balance(ch, 777));
            System.out.println("size " + ch.size());
        } finally {
            Files.delete(file);
        }
    }
}
```
```output
100
5000
size 16000
```

The two `while` loops are not there for decoration. A channel, like a stream, does not promise to process the whole buffer at once. For ordinary files it nearly always will, for the network it will not, so it is better to get into the habit straight away. And the multiplication `(long) n * SIZE` is done in `long` because a file may well exceed 2 GB, where an `int` would overflow.

A channel has one more pleasant ability: it accepts *several* buffers at once. `channel.write(new ByteBuffer[] {header, body})` writes them one after another in a single call (a **gathering write**), and reading into an array of buffers distributes the data among them in turn (a **scattering read**). The header and the body of a network message are often prepared by different parts of a program, and there is no longer any need to copy them into one array:

```java run jvm
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("message", ".bin");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            ByteBuffer body = ByteBuffer.wrap("hello".getBytes());
            ByteBuffer header = ByteBuffer.allocate(4)
                    .putInt(body.remaining()).flip();
            ByteBuffer[] message = {header, body};
            while (body.hasRemaining()) ch.write(message);
            System.out.println("in file " + ch.size());

            ch.position(0);
            ByteBuffer head = ByteBuffer.allocate(4);
            ByteBuffer rest = ByteBuffer.allocate(100);
            ByteBuffer[] parts = {head, rest};
            while (ch.read(parts) != -1) { }
            System.out.println("length  " + head.flip().getInt());
            rest.flip();
            System.out.println("body    " + new String(
                    rest.array(), 0, rest.remaining()));
        } finally {
            Files.delete(file);
        }
    }
}
```
```output
in file 9
length  5
body    hello
```

The first four bytes of the file filled `head` to the brim, and reading moved on to the next buffer by itself. Note that here `write` and `read` are called without a position: in that case the channel uses its own, which it moves itself, and we bring it back with `ch.position(0)`.

## Two kinds of memory: heap and direct

`ByteBuffer.allocate(n)` creates an ordinary array in the Java heap. `ByteBuffer.allocateDirect(n)` takes memory *outside* the heap. What for?

The kernel has to be given an address that will not change while the system call lasts, whereas the garbage collector has the right to move an array at any moment. So when writing from an array, the JVM first copies the bytes into an intermediate direct buffer and gives that one to the kernel. A direct buffer stays put from the beginning, and the extra copy disappears.

| | `allocate` | `allocateDirect` |
|---|---|---|
| Where it lies | in the heap | outside the heap |
| Creation | cheap | noticeably more expensive |
| I/O | through an intermediate copy | directly |
| `array()` | works | `UnsupportedOperationException` |
| Release | together with the object | when the collector clears the wrapper |

The last row explains the rule of use: a direct buffer is created once and kept for a long time. Memory outside the heap has a limit too (by default it equals the maximum heap size). Hit it, and the JVM itself starts a garbage collection in the hope of freeing abandoned buffers, which is a long pause. And if somebody still refers to the buffers, there is nothing to free, and it all ends in `OutOfMemoryError: Cannot reserve … bytes of direct buffer memory`, although the heap itself is almost empty.

## A file that pretends to be memory

We can go even further and ask the operating system to **map** a file into memory (memory mapping). The method `map` returns a buffer; reading from it reads the file, and writing to it changes the file. There is no separate system call for each access: the kernel loads the pages of the file when you touch them.

```java run
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("map", ".dat");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            MappedByteBuffer map = ch.map(
                    FileChannel.MapMode.READ_WRITE, 0, 1024);
            map.putInt(512, 42);
            map.force();
        }
        byte[] all = Files.readAllBytes(file);
        System.out.println(all.length + " " + all[515]);
        Files.delete(file);
    }
}
```
```output
1024 42
```

The number landed in bytes 512–515, highest byte first, so 42 ended up in the last one. The file itself grew to 1024 bytes, because we mapped more than it contained.

Mapping is excellent for large files with random access: search indexes, dictionaries, databases. It has a price too. A disk error will arrive not as an `IOException` but out of the blue, during an ordinary `get`. The size of one mapping is limited to 2 GB, because buffer indexes are of type `int`. And a `MappedByteBuffer` cannot be unmapped by hand, it lives until the collector clears the object away. (The new memory API, `MemorySegment`, final since Java 22, has got rid of both these limitations.)

## Copying without copying

To send a file over the network in the usual loop, the bytes travel like this: disk → kernel cache → your array → socket buffer in the kernel → network card. Your array changes nothing in this chain, it only forces the data to cross the kernel boundary twice. `transferTo` tells the kernel to forward the data on its own:

```text
read/write loop              transferTo

kernel ► your array          kernel: file cache
          │                         │
kernel ◄──┘                         ▼
                             kernel: socket
```

The technique is called **zero-copy**, and the serving of files in many web servers and message brokers rests on it. Copying between two files looks like this:

```java run
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static void copy(Path from, Path to) throws Exception {
        try (FileChannel in = FileChannel.open(from, READ);
             FileChannel out = FileChannel.open(to, WRITE)) {
            long done = 0, size = in.size();
            while (done < size) {
                done += in.transferTo(done, size - done, out);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path a = Files.createTempFile("a", ".bin");
        Path b = Files.createTempFile("b", ".bin");
        Files.write(a, new byte[300_000]);
        copy(a, b);
        System.out.println(Files.size(b));
        Files.delete(a);
        Files.delete(b);
    }
}
```
```output
300000
```

And a loop again, for the same reason: `transferTo` returns how much was *actually* transferred. For everyday copying of files there is `Files.copy`, which picks the best way by itself.

> [!TIP]
> Should everything be written with channels now? No. Reading a configuration or a log is simpler, and no slower, with ordinary streams and `Files`. NIO pays off when you need random access, very large files, or a non-blocking network, which will get a lesson of its own.

:::quiz
Why is it a bad idea to create a direct buffer for every request?
- [ ] They take up twice as much room as ordinary ones
- [ ] They can be used only once
- [x] They are expensive to create, and their release depends on the garbage collector, which does not see the pressure on memory outside the heap
- [ ] The garbage collector moves them, and the address becomes wrong
! The wrapper object is tiny, so the heap is almost empty and the collector is in no hurry, while outside the heap a gigabyte is already taken. That is why direct buffers are reused. Nobody will move them, though: that is the very reason they exist.
:::

:::exercise A table of high scores
A file stores the results of a game: `int count` at the start, followed by `count` values of type `int`. Complete the methods, working only through `FileChannel` with absolute positions:

- `add(ch, score)` appends a value at the end and increases `count`;
- `raise(ch, index, bonus)` adds `bonus` to the value number `index` (counting from zero) without touching the rest.

The helpers `getInt` and `putInt` are ready.

@hint The value number `i` lies at the address `4 + 4L * i`.
@hint In `add`, write the value first and only then the new `count`: if the program crashes halfway, the file stays intact.

```java starter jvm
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static int getInt(FileChannel ch, long at) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4);
        while (b.hasRemaining()) {
            int n = ch.read(b, at + b.position());
            if (n < 0) throw new java.io.EOFException();
        }
        return b.flip().getInt();
    }

    static void putInt(FileChannel ch, long at, int v)
            throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4).putInt(v).flip();
        while (b.hasRemaining()) ch.write(b, at + b.position());
    }

    static void add(FileChannel ch, int score) throws IOException {
        // TODO
    }

    static void raise(FileChannel ch, int index, int bonus)
            throws IOException {
        // TODO
    }

    public static void main(String[] args) throws IOException {
        Path file = Files.createTempFile("scores", ".dat");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            putInt(ch, 0, 0);
            add(ch, 120);
            add(ch, 95);
            add(ch, 300);
            raise(ch, 1, 1000);
            int count = getInt(ch, 0);
            System.out.println("total " + count);
            for (int i = 0; i < count; i++)
                System.out.println(getInt(ch, 4 + 4L * i));
            System.out.println("bytes " + ch.size());
        } finally {
            Files.delete(file);
        }
    }
}
```
```java solution jvm
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static int getInt(FileChannel ch, long at) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4);
        while (b.hasRemaining()) {
            int n = ch.read(b, at + b.position());
            if (n < 0) throw new java.io.EOFException();
        }
        return b.flip().getInt();
    }

    static void putInt(FileChannel ch, long at, int v)
            throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4).putInt(v).flip();
        while (b.hasRemaining()) ch.write(b, at + b.position());
    }

    static void add(FileChannel ch, int score) throws IOException {
        int count = getInt(ch, 0);
        putInt(ch, 4 + 4L * count, score);
        putInt(ch, 0, count + 1);
    }

    static void raise(FileChannel ch, int index, int bonus)
            throws IOException {
        long at = 4 + 4L * index;
        putInt(ch, at, getInt(ch, at) + bonus);
    }

    public static void main(String[] args) throws IOException {
        Path file = Files.createTempFile("scores", ".dat");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            putInt(ch, 0, 0);
            add(ch, 120);
            add(ch, 95);
            add(ch, 300);
            raise(ch, 1, 1000);
            int count = getInt(ch, 0);
            System.out.println("total " + count);
            for (int i = 0; i < count; i++)
                System.out.println(getInt(ch, 4 + 4L * i));
            System.out.println("bytes " + ch.size());
        } finally {
            Files.delete(file);
        }
    }
}
```
```output
total 3
120
1095
300
bytes 16
```
:::

## Summary

- A channel connects you to a file or the network, and the data always goes through a buffer.
- A buffer has a position, a limit and a capacity. `flip` switches from filling to draining, `clear` and `compact` switch back.
- `FileChannel` reads and writes at a position, so changing a record in the middle of a file costs as much as one at the start.
- Direct buffers remove an extra copy but are expensive to create. Memory mapping is convenient for large files, `transferTo` for forwarding.
- Channels do not promise to process everything at once, so there is always a loop next to them.

We have been laying out the fields of an object in bytes by hand. Java can do that by itself, for whole graphs of objects, with a single command. Why experienced developers are afraid of that command is the subject of the next lesson.
