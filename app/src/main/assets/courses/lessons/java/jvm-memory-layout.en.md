# JVM memory and object layout

A million `int` numbers is four million bytes. Let us check whether the JVM agrees. It can tell us how much memory our thread has allocated, so we simply compare two ways of storing the same million:

```java run jvm
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

public class Main {
    static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean)
                    ManagementFactory.getThreadMXBean();

    public static void main(String[] args) {
        int n = 1_000_000;

        long a = THREADS.getCurrentThreadAllocatedBytes();
        int[] array = new int[n];
        long b = THREADS.getCurrentThreadAllocatedBytes();
        List<Integer> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) list.add(i);
        long c = THREADS.getCurrentThreadAllocatedBytes();

        System.out.println("int[]:         " + (b - a) + " bytes");
        System.out.println("List<Integer>: " + (c - b) + " bytes");
        System.out.println(array.length + list.size());
    }
}
```
```output any
int[]:         4000016 bytes
List<Integer>: 19997992 bytes
2000000
```

The array took its four million, plus sixteen more bytes for reasons unknown. The list took five times as much. The numbers are the same, the price is not. Where did the rest go?

In this lesson we learn to work out the size of any object with a pencil on paper. But first let us look round the whole house in which these objects live.

## A map of the process

The option `-Xmx256m` is often read as "the program will take no more than 256 MB". Then people look at the task manager, see 380 and start hunting for a leak. There is no leak: `-Xmx` limits only the **heap**, and a JVM process has quite a few other rooms.

```text
┌──────────────── JVM process ────────────────┐
│ shared by all threads                       │
│ ┌─────────────────────────────┐ ┌─────────┐ │
│ │ HEAP             -Xmx       │ │Metaspace│ │
│ │ all objects and arrays      │ │class    │ │
│ └─────────────────────────────┘ │metadata │ │
│ ┌──────────┐ ┌────────────────┐ └─────────┘ │
│ │code cache│ │direct buffers  │ ┌─────────┐ │
│ │(JIT)     │ │ByteBuffer      │ │GC data  │ │
│ └──────────┘ └────────────────┘ └─────────┘ │
│ separate for each thread                    │
│ ┌──────────────┐ ┌──────────────┐           │
│ │ stack, PC    │ │ stack, PC    │   ...     │
│ └──────────────┘ └──────────────┘           │
└─────────────────────────────────────────────┘
```

- The **heap** holds all objects and arrays.
- **Metaspace** stores the descriptions of classes: methods, bytecode, constant pools. It takes memory directly from the operating system.
- The **code cache** is the machine code produced by the JIT compiler.
- A thread's **stack** consists of method frames. Alongside it there is the **program counter** (PC): the address of the instruction the thread is executing now. It is thanks to its own PC that each thread resumes from its own place after a break.
- **Direct buffers**, the garbage collector's internal tables and the memory of native libraries also live outside the heap.

The JVM will gladly show these areas by name:

```java run jvm
import java.lang.management.ManagementFactory;

public class Main {
    public static void main(String[] args) {
        for (var pool : ManagementFactory.getMemoryPoolMXBeans()) {
            long kb = pool.getUsage().getUsed() / 1024;
            System.out.println(pool.getType() + " | "
                    + pool.getName() + ": " + kb + " KB");
        }
    }
}
```
```output any
Non-heap memory | CodeHeap 'non-nmethods': 1174 KB
Non-heap memory | Metaspace: 1303 KB
Non-heap memory | CodeHeap 'profiled nmethods': 268 KB
Non-heap memory | Compressed Class Space: 129 KB
Heap memory | Eden Space: 1622 KB
Heap memory | Tenured Gen: 0 KB
Heap memory | Survivor Space: 0 KB
Non-heap memory | CodeHeap 'non-profiled nmethods': 55 KB
```

The heap is divided into parts too: Eden, Survivor, Tenured. Why, you will find out in the next lesson, on garbage collection.

> [!TIP]
> A practical rule for servers in containers: do not give the heap all of the container's memory. If the container has 1 GB and `-Xmx` is 1 GB as well, then the stacks, Metaspace and the code cache spill over the limit, and the system kills the process without a single Java exception. For the exact breakdown, use `jcmd <pid> VM.native_memory` after starting the program with `-XX:NativeMemoryTracking=summary`.

:::quiz
A server was started with `-Xmx512m`. It has 400 threads, each with a stack of up to 1 MB. The process has taken 900 MB while the heap is one third full. What does this suggest?
- [ ] There is a memory leak in the heap
- [ ] The `-Xmx` option had no effect
- [x] The memory went outside the heap, and the prime suspect is the thread stacks
- [ ] The garbage collector has not run for a long time
! `-Xmx` limits only the heap, and the heap is not even full. Four hundred stacks can take up to 400 MB, and then there are Metaspace, the code cache and direct buffers. What needs reducing is the number of threads, not the heap.
:::

## The anatomy of an object

Let us create the simplest object there is: `new Object()`. It has no fields, and no methods either: those belong to the class. How much does it take? The correct answer is **16 bytes**, and not one of them is yours.

Every object starts with a **header**. Without it the JVM would not know what lies at that address. In 64-bit HotSpot the header has two parts:

```text
 bytes 0 ─ 7           8 ─ 11         12 ─ ...
┌─────────────────────┬──────────────┬──────────────┐
│ mark word           │ class        │ fields of    │
│ hash, age, lock     │ pointer      │ the object   │
└─────────────────────┴──────────────┴──────────────┘
         8 bytes          4 bytes
```

The **class pointer** leads to the description of the class in Metaspace. It is what makes `getClass()`, `instanceof` and the choice of an overridden method work.

The **mark word** is 64 bits for housekeeping, and they are used very sparingly:

```text
┌──────────┬───────────────┬────────┬─────────┐
│ unused   │ identity hash │ age    │ lock    │
│          │ 31 bits       │ 4 bits │ 2 bits  │
└──────────┴───────────────┴────────┴─────────┘
```

These few bits explain three things at once that we previously had to take on trust.

- **`System.identityHashCode` does not change**, even though the garbage collector moves the object to a new address. On the first call the number is computed and written into the header; after that it is only read. It is not an address at all.
- **Any object can be a lock**, because the state of the monitor is written right into it. When two threads compete, a reference to a full-blown monitor appears in the mark word.
- **An object survives no more than 15 collections in the young generation**, because the age has four bits, and 15 is the largest number that fits into them.

So the header takes 12 bytes. Where does 16 come from, then? HotSpot places objects only at addresses divisible by 8, so the size is always rounded up. The last four bytes are empty: this is **padding**.

### Doing the sums

The formula is simple:

```text
size = round_up_to_8(12 + sum of field sizes)
```

You know the sizes of the fields: `boolean` and `byte` are 1, `short` and `char` 2, `int` and `float` 4, `long` and `double` 8. A reference usually takes 4 bytes. (Why 4, if the processor is 64-bit? A fair question; we will come back to it.)

```text
Integer  = 12 + 4 (value)            = 16
Long     = 12 + 8 (value)     = 20  → 24
Point    = 12 + 4 + 4 (x, y)  = 20  → 24
Person   = 12 + 4 (name) + 4 (age) + 1 (active) = 21 → 24
```

An `Integer` holds 4 useful bytes in 16 bytes of memory. That solves the riddle of our list: each number costs 4 bytes for a reference in the array and 16 bytes for the object itself, 20 altogether. Exactly what we measured.

The JVM does not lay out fields in the order you declared them. What matters to it is that a `long` sits at an address divisible by 8, an `int` at one divisible by 4, and that no holes are left between them:

```java
class Sensor {
    boolean active;   // 1
    long time;        // 8
    byte level;       // 1
    int id;           // 4
}
```

```text
In declaration order it would be   In reality
 12 active, hole of 3 bytes         12 id     (4)
 16 time                            16 time   (8)
 24 level,  hole of 3 bytes         24 active (1)
 28 id                              25 level  (1)
 32 end                             26 → 32 end
```

Here both variants came to 32, but in larger classes the reordering saves a good deal. Something else matters more: you do not have to think about it, and can write the fields in whatever order suits the reader.

### Arrays

An array has one more piece of housekeeping, its length, 4 bytes. So an array header takes exactly 16. There they are, the mysterious 16 bytes from the first example.

```text
new int[3]     = 16 + 3·4 = 28  → 32
new byte[10]   = 16 + 10  = 26  → 32
new byte[0]    = 16
new Point[100] = 16 + 100·4 = 416, the Points are separate!
```

And a string is actually two objects: the `String` itself and the array of bytes inside it.

```text
String: 12 + value 4 + hash 4
           + coder 1 + hashIsZero 1 = 22  → 24
"Hello!" in Latin letters:     24 + (16 + 6)  → 24 + 24 = 48
"Привіт" in Cyrillic letters:  24 + (16 + 12) → 24 + 32 = 56
```

Six characters cost 48 to 56 bytes. For one string that is a trifle, for ten million it is half a gigabyte.

## Checking on the scales

A pencil is good, scales are better. Let us allocate one object at a time and ask how much the counter has grown:

```java run jvm
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.function.Supplier;

public class Main {
    static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean)
                    ManagementFactory.getThreadMXBean();
    static Object keep;     // so the JIT keeps the allocation

    static class Sensor {
        boolean active;
        long time;
        byte level;
        int id;
    }

    static void weigh(String label, Supplier<Object> factory) {
        long size = 0;
        for (int i = 0; i < 3; i++) {    // the first time is a warm-up
            long before = THREADS.getCurrentThreadAllocatedBytes();
            keep = factory.get();
            size = THREADS.getCurrentThreadAllocatedBytes() - before;
        }
        System.out.println(label + ": " + size);
    }

    public static void main(String[] args) {
        weigh("Object", Object::new);
        weigh("Long", () -> Long.valueOf(1_000_000));
        weigh("Sensor", Sensor::new);
        weigh("int[3]", () -> new int[3]);
        weigh("byte[0]", () -> new byte[0]);
        weigh("empty ArrayList", ArrayList::new);
        weigh("int[100][2]", () -> new int[100][2]);
        weigh("int[200]", () -> new int[200]);
    }
}
```
```output any
Object: 16
Long: 24
Sensor: 32
int[3]: 32
byte[0]: 16
empty ArrayList: 24
int[100][2]: 2816
int[200]: 816
```

The scales agree with the pencil. Look at the last two lines: two hundred numbers in a 100 by 2 "table" cost almost three and a half times as much as in a flat array. Every row of the table is a separate object with a header of its own, and there is a reference to it on top.

> [!NOTE]
> For serious measurements there is the library JOL (Java Object Layout), written by OpenJDK developers. It shows the offset of every field and every hole, and can also compute the size of a whole graph of objects.

:::quiz
A class has the fields `int a`, `int b` and `int c`. One more field, `boolean d`, is added to it. How does the size of an object change (the header is 12 bytes)?
- [ ] It grows by 1 byte
- [x] It grows by 8 bytes, from 24 to 32
- [ ] It does not change, because the `boolean` fits into the padding
- [ ] It grows by 4 bytes, from 24 to 28
! Without `d` we have 12 + 12 = 24, exactly and with nothing to spare. With it we have 25, and rounding up to 8 gives 32. If there were two `int` fields, the object would have 20 bytes and four empty ones, and then the `boolean` really would cost nothing.
:::

## Compressed references

Back to the question I promised to answer. An address in a 64-bit system has 8 bytes. Why, then, does a reference take 4?

Four bytes can number 2³² cells. If a cell is a byte, that makes 4 GB. But objects lie only at addresses divisible by 8! The last three bits of every address are always zero, so there is no point in storing them. HotSpot numbers not bytes but groups of eight bytes:

```text
real address = base + (reference << 3)

2³² groups × 8 bytes = 32 GB
```

The trick is called **compressed references** (compressed oops), and it is on by default as long as the heap is smaller than 32 GB. (The exception is the ZGC collector: it needs bits in the reference itself, so there a reference is always eight bytes.) The gain is twofold: less memory, and more objects in the processor's cache.

This has a consequence that looks comical and is entirely real. A 40 GB heap can hold *fewer* objects than a 31 GB one. As soon as you cross the line, every reference doubles, and that is what eats the extra gigabytes. So server administrators either stay a little under 32 GB or jump well above it.

## How new really works

The heap is shared by all threads, so allocating memory ought to need a lock. Millions of objects a second, and a lock for each? That would be terribly slow. So HotSpot hands out memory wholesale: each thread gets a plot of its own in Eden, a **TLAB** (thread-local allocation buffer).

```text
Eden
┌───────────────────┬──────────────────┬───────────┐
│ TLAB, thread 1    │ TLAB, thread 2   │ free      │
│ ███████▲          │ ████▲            │           │
└────────┼──────────┴─────┼────────────┴───────────┘
         top              top
```

Inside its own plot `new` does almost the same as a method call does on the stack: it moves the top by the size of the object, writes the header and zeroes the fields. A few processor instructions, no locks. When the plot runs out the thread asks for another, and only that step needs coordination with the others.

So `new` in Java is cheaper than `malloc` in C, which has to look for a free chunk of the right size. We pay later, when the collector comes.

> [!DEEP]
> Since Java 25 there have been **compact headers** (JEP 519), switched on with `-XX:+UseCompactObjectHeaders`. The class pointer is squeezed to 22 bits and tucked inside the mark word, so the whole header takes 8 bytes instead of 12. `Object` slims down from 16 to 8, and in Java 27 this option became the default (JEP 534). If your measurements on a new JVM do not match the formula, this is why. The embedded Java 21 has the classic 12-byte header.

## Location matters more than size

A processor does not read memory byte by byte. It takes it in **cache lines**, usually of 64 bytes, and the following numbers from the same line come almost for free. A trip to main memory is tens of times more expensive than a read from the cache. Compare what the processor sees in the two cases:

```text
int[]            one cache line, 16 numbers
┌──┬──┬──┬──┬──┬──┬──┬──┬──┬──┬──┬──┬──┬──┬──┬──┐
│ 1│ 2│ 3│ 4│ 5│ 6│ 7│ 8│ 9│10│11│12│13│14│15│16│
└──┴──┴──┴──┴──┴──┴──┴──┴──┴──┴──┴──┴──┴──┴──┴──┘

List<Integer>    an array of references, numbers anywhere
┌──┬──┬──┬──┐
│● │● │● │● │
└┼─┴┼─┴┼─┴┼─┘
 │  │  │  └──────────────▶ [Integer 4]
 │  └──┼────▶ [Integer 2]
 ▼     └───────────────────────▶ [Integer 3]
[Integer 1]
```

In the second case every number may need a trip of its own. That is why large volumes of numbers are kept in arrays of primitives, and why `LinkedList` loses to `ArrayList` even where in theory it ought to win.

Does this mean you should give up objects? No. A hundred `Order` objects can be twice as fat and nobody will notice. You start counting bytes where there are millions of objects. Then the simple measures work best: `int[]` instead of `List<Integer>`, fewer layers of wrappers, collections given their capacity in good time.

> [!NOTE]
> On Android the numbers are different. In ART the header takes 8 bytes: 4 for the class and 4 for the lock and the hash. References are always four bytes. The principles are the same: header, fields, rounding up to 8.

:::exercise Paper scales
Write a method `sizeOf` that works out the size of an object by the formula from the lesson. It receives the header size and the types of the fields, and returns the size rounded up to a multiple of 8. The types: `boolean`, `byte` are 1; `short`, `char` are 2; `int`, `float` are 4; `long`, `double` are 8; any other name is a reference, 4 bytes.

The program prints the size with the classic header (12) and with the compact one (8).

@hint For the types a `switch` with arrows is convenient, where `default` means a reference.
@hint You can round up to a multiple of 8 like this: `(size + 7) / 8 * 8`.

```java starter
public class Main {
    static int sizeOf(int header, String... fields) {
        return header;    // TODO: fields and rounding
    }

    static void report(String name, String... fields) {
        System.out.println(name + ": " + sizeOf(12, fields)
                + " -> " + sizeOf(8, fields));
    }

    public static void main(String[] args) {
        report("Object");
        report("Integer", "int");
        report("Long", "long");
        report("String", "byte[]", "int", "byte", "boolean");
        report("Node", "int", "Object", "Object", "Node");
        report("Sensor", "boolean", "long", "byte", "int");
    }
}
```
```java solution
public class Main {
    static int sizeOf(int header, String... fields) {
        int size = header;
        for (String type : fields) {
            size += switch (type) {
                case "boolean", "byte" -> 1;
                case "short", "char" -> 2;
                case "long", "double" -> 8;
                default -> 4;      // int, float and references
            };
        }
        return (size + 7) / 8 * 8;
    }

    static void report(String name, String... fields) {
        System.out.println(name + ": " + sizeOf(12, fields)
                + " -> " + sizeOf(8, fields));
    }

    public static void main(String[] args) {
        report("Object");
        report("Integer", "int");
        report("Long", "long");
        report("String", "byte[]", "int", "byte", "boolean");
        report("Node", "int", "Object", "Object", "Node");
        report("Sensor", "boolean", "long", "byte", "int");
    }
}
```
```output
Object: 16 -> 8
Integer: 16 -> 16
Long: 24 -> 16
String: 24 -> 24
Node: 32 -> 24
Sensor: 32 -> 24
```
:::

The result of the exercise shows why compact headers do not help everybody. `Integer` and `String` stayed as they were: padding took the bytes that were saved.

## Summary

- The memory of a process is more than the heap. `-Xmx` does not limit Metaspace, the code cache, thread stacks or direct buffers.
- An object consists of a header (12 bytes in HotSpot 21), fields and padding up to a multiple of 8. An array has 4 more bytes for its length.
- The mark word is home to the identity hash, the age and the state of the lock.
- Compressed references take 4 bytes as long as the heap is smaller than 32 GB.
- `new` mostly just moves the top of a TLAB, so creating objects is cheap.
- With large volumes, primitive arrays win twice: they take less room and their elements lie side by side.

Creating is cheap, but the heap is finite. Somebody has to tidy up, and the next lesson tells how they tell rubbish from treasure.
