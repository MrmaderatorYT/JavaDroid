# Byte streams

Let us start with a program that is supposed to count every byte in a source. There are four of them, and one happens to be 255:

```java run
byte[] data = {10, 20, (byte) 0xFF, 30};
InputStream in = new ByteArrayInputStream(data);

byte b;
int count = 0;
while ((b = (byte) in.read()) != -1) {
    count++;
}
System.out.println("bytes read: " + count);
```
```output
bytes read: 2
```

Two instead of four, and no exception. On text files this code can work for years, and the very first photo you feed it will lose half its data. To understand what happened, we need to look at the simplest and at the same time the most important type in the `java.io` package.

## Everything that leaves a program is bytes

Inside a program live objects, strings and lists. A file, a network cable, a memory stick and a printer know nothing about them. All they have is a sequence of bytes, so at the edge of the program any data has to be broken down into bytes and later put back together.

Java describes this edge with two abstract classes:

- `InputStream` is where bytes come from;
- `OutputStream` is where they go.

Take the word "stream" literally, as in a brook. Bytes flow past one after another, a byte you have read will not come back, and most of the time you cannot jump ahead or find out the total length. That is a limitation, but it is also the reason the same code can read a file, a server response, an archive and an array in memory: a brook promises nothing beyond the flow.

> [!NOTE]
> Java uses the word "stream" for two different things: the byte streams of `java.io` and the data pipelines of `java.util.stream`. Apart from the name they have nothing in common, and neither has anything to do with threads. This chapter is about the first kind.

## Why read() returns an int

The `read()` method hands over one byte. You would think it ought to return a `byte`. But the method also needs a way to say one more thing: "there are no more bytes". A byte has 256 possible values, and every one of them is legitimate, because a file may contain anything. No value is left over to serve as a signal.

So `read()` returns an `int`: 0 to 255 for real data and −1 for the end. That makes 257 different answers, and they do not fit into a `byte`.

The mistake from the start of the lesson is now obvious. The method returned the byte 0xFF as the number 255. The cast to `byte` cut it down to eight one bits, which in a `byte` means −1. A genuine byte passed itself off as the end of the stream. A correct loop compares first and narrows the type afterwards:

```java run
byte[] data = {10, 20, (byte) 0xFF, 30};
InputStream in = new ByteArrayInputStream(data);

int value;
while ((value = in.read()) != -1) {
    byte b = (byte) value;
    System.out.println(value + " as a byte: " + b);
}
System.out.println("and once more: " + in.read());
```
```output
10 as a byte: 10
20 as a byte: 20
255 as a byte: -1
30 as a byte: 30
and once more: -1
```

The end of a stream is not an error. The method will calmly return −1 as many times as you care to ask.

The mirror-image rule applies in the other direction: `OutputStream.write(int)` accepts an `int` but writes only its eight lowest bits. `out.write(256)` writes a zero and says nothing about it.

And what does `read()` do when there is no data *yet*, say because the server is still thinking about its answer? It waits. The thread stops until a byte arrives, the stream ends or an error occurs. This is called **blocking** input, and in the chapter on networking it will give us plenty to do.

## Reading in bulk, but taking nothing on trust

Asking for one byte at a time is slow (how slow, we will measure two lessons from now). That is why there is a version with an array: `read(byte[] buffer)`. It puts bytes into the array and returns **how many** there were, or −1. And here sits the second classic trap:

```java
byte[] buffer = new byte[1000];
in.read(buffer);          // "we have read 1000 bytes"
```

In fact the contract promises far less: *at least one* byte was read and *no more* than the size of the array. How many exactly is up to the source. A file usually fills the array to the end, while the network hands over whatever has arrived so far. Let us build a source that gives out at most three bytes at a time and watch a naive copy at work:

```java run
import java.io.*;

public class Main {
    /** Behaves like a slow network: at most 3 bytes at a time. */
    static class Trickle extends ByteArrayInputStream {
        Trickle(String text) { super(text.getBytes()); }
        @Override
        public synchronized int read(byte[] b, int off, int len) {
            return super.read(b, off, Math.min(len, 3));
        }
    }

    public static void main(String[] args) throws IOException {
        byte[] buffer = new byte[5];

        var bad = new ByteArrayOutputStream();
        var in = new Trickle("HELLOWORLD");
        while (in.read(buffer) != -1) {
            bad.write(buffer);              // writes the whole array
        }
        System.out.println(bad.toString().replace('\0', '.'));

        var good = new ByteArrayOutputStream();
        in = new Trickle("HELLOWORLD");
        int n;
        while ((n = in.read(buffer)) != -1) {
            System.out.print(n + " ");
            good.write(buffer, 0, n);       // only what has arrived
        }
        System.out.println("-> " + good);
    }
}
```
```output
HEL..LOW..ORL..DRL..
3 3 3 1 -> HELLOWORLD
```

The bad version has two problems at once: the cells that were never filled hold zeros (shown here as dots), and the last read delivered just one byte, `D`, so it dragged along the leftover `RL` from the time before. Always take `n` into account.

When you need an exact number of bytes, do not write the loop yourself. `InputStream` has ready-made methods for that:

- `readNBytes(int len)` reads until it has collected `len` bytes or reached the end;
- `readAllBytes()` takes everything up to the end. Handy for small data and dangerous for unknown data: a gigabyte file will not fit in the heap;
- `transferTo(OutputStream out)` pours everything from one stream into another in portions, so the size of the heap does not matter.

:::quiz
A file has 100 bytes. How many will the first call to `in.read(new byte[64])` return?
- [ ] Exactly 64, as that is how much room the array has, and there is enough data
- [x] From 1 to 64; the contract says nothing more precise
- [ ] 100, but only 64 will land in the array
- [ ] 0 or 64, depending on whether the data is ready
! `read(byte[])` promises at least one byte and at most `length`. For an ordinary file you will nearly always get 64, which is exactly why the bug goes unnoticed until the first network connection. Zero is possible only for an array of length zero: if there is no data yet, the method waits.
:::

## A stream in memory

`ByteArrayInputStream` reads from an array, and `ByteArrayOutputStream` writes to an array that grows by itself. They turn "something that writes to a stream" into a plain `byte[]` and the other way round. Thanks to them every example in this lesson manages without files, and your tests can check I/O code without a disk or a network.

That only works, though, when a method accepts the *abstraction*. Compare two signatures:

```java
static Config load(String fileName)      // can handle files only
static Config load(InputStream in)       // can handle anything
```

The second one will read a file, a server response, an entry in a ZIP archive and an array from a test.

## Russian dolls: decorators

`FileInputStream` can read bytes from a file. What if we want a buffer? Gzip decompression? A checksum? With a separate class for every combination there would be dozens of them. The authors of `java.io` chose composition instead: each capability is a stream of its own that **wraps another stream**.

```text
your code
   │ readInt()
   ▼
┌ DataInputStream ─────────────────┐  bytes → numbers
│ ┌ GZIPInputStream ─────────────┐ │  compressed → plain
│ │ ┌ BufferedInputStream ─────┐ │ │  small → in bulk
│ │ │ ┌ FileInputStream ─────┐ │ │ │  file → bytes
│ │ │ └──────────────────────┘ │ │ │
│ │ └──────────────────────────┘ │ │
│ └──────────────────────────────┘ │
└──────────────────────────────────┘
```

From the outside every layer is an `InputStream` again, so you can stack them in any order that makes sense. This is the decorator pattern, and you have already met its foundation in the lesson on composition over inheritance.

Writing a layer of your own is not hard: the base class `FilterInputStream` forwards every call to the inner stream, and you override what you need. Here is a toy cipher that flips selected bits. Applied twice, it gives back the original data:

```java run jvm
import java.io.*;

public class Main {
    static class XorInput extends FilterInputStream {
        private final int key;
        XorInput(InputStream in, int key) { super(in); this.key = key; }

        @Override public int read() throws IOException {
            int value = super.read();
            return value == -1 ? -1 : (value ^ key) & 0xFF;
        }
        @Override public int read(byte[] b, int off, int len)
                throws IOException {
            int n = super.read(b, off, len);
            for (int i = 0; i < n; i++) b[off + i] ^= (byte) key;
            return n;
        }
    }

    public static void main(String[] args) throws IOException {
        InputStream plain = new ByteArrayInputStream("JAVA".getBytes());
        byte[] secret = new XorInput(plain, 0x20).readAllBytes();
        System.out.println(new String(secret));

        InputStream twice = new XorInput(
                new ByteArrayInputStream(secret), 0x20);
        System.out.println(new String(twice.readAllBytes()));
    }
}
```
```output
java
JAVA
```

Two details deserve attention. First, −1 must not be "encrypted": the end signal has to pass through the layer untouched. Second, we had to override *both* reading methods. Forget the second one, and bulk reads will go around your layer without leaving a single trace in the error log.

(Calling this a cipher is generous, of course. What it does show nicely is that upper and lower case Latin letters differ in ASCII by a single bit, 0x20.)

It is enough to close the outer layer: its `close()` closes the inner one, that one closes the next, and so on down to the file. The outer one is what belongs in `try (...)`.

## Numbers in bytes and byte order

An `int` takes four bytes. You can take it apart with shifts, but doing that by hand every time gets tedious, so there is a pair of classes, `DataOutputStream` and `DataInputStream`:

```java run
var bytes = new ByteArrayOutputStream();
try (var out = new DataOutputStream(bytes)) {
    out.writeInt(1000);
    out.writeDouble(0.5);
    out.writeUTF("Її");
}
byte[] raw = bytes.toByteArray();
for (byte b : raw) {
    System.out.print(String.format(Locale.ROOT, "%02x ", b));
}
System.out.println();

var in = new DataInputStream(new ByteArrayInputStream(raw));
System.out.println(in.readInt());
System.out.println(in.readDouble());
System.out.println(in.readUTF());
```
```output
00 00 03 e8 3f e0 00 00 00 00 00 00 00 04 d0 87 d1 97 
1000
0.5
Її
```

Let us read through the dump. `00 00 03 e8` is 1000 (3 · 256 + 232). Then come the eight bytes of the `double`: the sign, exponent and significand familiar from the IEEE 754 lesson. After that `00 04`, the length of the string in bytes, and four bytes for its two letters (Її are the capital and the small form of one Ukrainian letter). There are no names and no types anywhere. The stream does not know that the first number is an integer. You have to know it, and you have to read **in the same order** in which you wrote. Mix it up, and instead of an error you get nonsense.

Why does the highest byte go first? It could just as well be the other way round: `e8 03 00 00`. The first way is called **big-endian** (big end first), the second **little-endian** (little end first). The names come from "Gulliver's Travels", where two empires fought a war over which end of an egg to crack. The technical substance of the dispute is about the same: both ways work as long as the two sides agree. The `Data` streams and nearly all network protocols chose big-endian, while the processors in phones and desktop computers and quite a few file formats (BMP, WAV, ZIP) live in little-endian.

Let us read four bytes both ways to see the difference:

```java run
byte[] raw = {(byte) 0xE8, 0x03, 0, 0};       // as little-endian writes it

int big = new DataInputStream(new ByteArrayInputStream(raw)).readInt();
System.out.println(big);
System.out.println(Integer.reverseBytes(big));

int byHand = (raw[0] & 0xFF)
        | (raw[1] & 0xFF) << 8
        | (raw[2] & 0xFF) << 16
        | (raw[3] & 0xFF) << 24;
System.out.println(byHand);
```
```output
-402456576
1000
1000
```

If a file suddenly gives you a huge or negative number where you expected a small one, byte order should be your first suspect.

> [!WARNING]
> The `& 0xFF` mask is mandatory when you assemble a number by hand. A byte in Java is signed, and without the mask `(byte) 0xE8` turns into −24, that is `0xFFFFFFE8`, before the `|` operation, and all the higher bits of the result become ones.

> [!DEEP]
> What `writeUTF` writes is not quite UTF-8 but "modified UTF-8": the character with code 0 takes two bytes, emoji are encoded as the two halves of a surrogate pair, and the length is limited to 65,535 bytes. Strings in `.class` files are stored in the same format. If your file will be read by a program not written in Java, write the length and `getBytes(StandardCharsets.UTF_8)` yourself.

And what if there is not enough data? `DataInputStream` cannot return −1 from `readInt()`, because −1 is a perfectly legitimate number. So it throws an `EOFException`:

```java run
var in = new DataInputStream(
        new ByteArrayInputStream(new byte[] {0, 0, 1}));
try {
    in.readInt();
} catch (EOFException e) {
    System.out.println("the data ran out in the middle of a number");
}
```
```output
the data ran out in the middle of a number
```

:::quiz
You wrote `out.writeInt(1); out.writeInt(2);` and read it back with `in.readLong()`. What do you get?
- [ ] An `EOFException`, because an `int` was written, not a `long`
- [ ] 1, because reading stops at the boundary of the first number
- [x] 4294967298, that is, 2³² + 2
- [ ] A `ClassCastException`
! The stream holds eight bytes, `00 00 00 01 00 00 00 02`, with no type marks of any kind. `readLong` honestly put them together into one number: 1 · 2³² + 2. There were enough bytes, so there is nothing to complain about.
:::

## A hex dump

When a file or a server response "cannot be read", a programmer's best friend is a dump: an offset, the bytes in hexadecimal and the same bytes as characters. It shows what is there, not what you hope to see. Besides, many formats give themselves away in their first bytes: PNG starts with `89 50 4e 47`, ZIP (and therefore APK and JAR too) with `50 4b`, and Java class files with `ca fe ba be`. Write such a tool yourself, and it will come in handy more than once.

:::exercise Dump
Complete the `dump` method. It reads the stream to the end in portions of 8 bytes and prints one line per portion:

- the offset of the portion's first byte as four hexadecimal digits, then a colon;
- a space before each byte, the byte itself as two lower-case hexadecimal digits; in the last line, three spaces in place of each missing byte;
- two spaces, a vertical bar, the characters of the portion, a vertical bar. Show bytes outside the range 32–126 as a dot.

@hint `in.readNBytes(8)` returns an array of 0 to 8 bytes. An empty array means the end.
@hint `String.format("%04x:", offset)` does for the offset, `String.format(" %02x", b)` for a byte.
@hint A character: `b >= 32 && b < 127 ? (char) b : '.'`. Negative bytes are filtered out by themselves.

```java starter jvm
import java.io.*;

public class Main {
    static void dump(InputStream in) throws IOException {
        int offset = 0;
        // TODO: read portions of 8 bytes and print the lines
    }

    public static void main(String[] args) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(0xCAFEBABE);
        out.writeBytes("Hello, bytes");
        out.writeByte(0);
        dump(new ByteArrayInputStream(bytes.toByteArray()));
    }
}
```
```java solution jvm
import java.io.*;

public class Main {
    static void dump(InputStream in) throws IOException {
        int offset = 0;
        while (true) {
            byte[] part = in.readNBytes(8);
            if (part.length == 0) return;
            StringBuilder line = new StringBuilder();
            StringBuilder text = new StringBuilder();
            line.append(String.format("%04x:", offset));
            for (int i = 0; i < 8; i++) {
                if (i >= part.length) {
                    line.append("   ");
                    continue;
                }
                byte b = part[i];
                line.append(String.format(" %02x", b));
                text.append(b >= 32 && b < 127 ? (char) b : '.');
            }
            System.out.println(line + "  |" + text + "|");
            offset += part.length;
        }
    }

    public static void main(String[] args) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(0xCAFEBABE);
        out.writeBytes("Hello, bytes");
        out.writeByte(0);
        dump(new ByteArrayInputStream(bytes.toByteArray()));
    }
}
```
```output
0000: ca fe ba be 48 65 6c 6c  |....Hell|
0008: 6f 2c 20 62 79 74 65 73  |o, bytes|
0010: 00                       |.|
```
:::

## Summary

- To the outside world a program sends and receives nothing but bytes; `InputStream` and `OutputStream` describe that edge in the same way for files, the network and memory.
- `read()` returns 0–255 or −1, so compare the result as an `int` and only then cast it to `byte`.
- `read(byte[])` may read less than you asked for. Use the number it returned, or the methods `readNBytes`, `readAllBytes` and `transferTo`.
- Capabilities are added with wrappers, and the outer one is the one you close.
- A multi-byte number has a byte order. `DataOutputStream` writes the highest byte first, and there are no types in a stream at all.

In our dump the letters "Її" turned out to be four numbers, `d0 87 d1 97`. Who decided that the letter Ї is `d0 87`, and what happens when the other side thinks otherwise? That is the next lesson.
