# Garbage collection

The heap in our examples is 256 MB. Let us allocate a gigabyte in it:

```java run jvm
import java.lang.management.ManagementFactory;

public class Main {
    public static void main(String[] args) {
        long total = 0;
        for (int i = 0; i < 1000; i++) {
            byte[] block = new byte[1_000_000];
            total += block.length;
        }
        System.out.println("allocated: " + total / 1_000_000 + " MB");

        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            System.out.println(gc.getName() + ": collections "
                    + gc.getCollectionCount() + ", total "
                    + gc.getCollectionTime() + " ms");
        }
    }
}
```
```output any
allocated: 1000 MB
Copy: collections 125, total 4 ms
MarkSweepCompact: collections 0, total 0 ms
```

The memory was used several times over. Somebody stopped the program more than a hundred times, decided what was needed and what was not, and freed the space. The whole thing took a few milliseconds. We did not even notice.

C leaves this job to you, and decades of broken programs have shown that people are not very good at it. Java handed it to the **garbage collector** (GC). It looks like a minor convenience until you try to answer two questions. How can you tell that nobody needs an object any more? And how do you clear it away when there are millions like it and the program does not want to wait?

## What garbage is

A first idea: count how many references lead to an object. A reference appears, plus one; it disappears, minus one; the count reaches zero, off to the bin. The method is called **reference counting**, and it really is used, for example in Swift and Python (in the latter a separate mechanism looks for cycles). It has one fatal flaw:

```text
 main has forgotten both      A      B
                           ┌─────┐ ┌─────┐
        ✗                  │  ●──┼▶│     │
                           │     │◀┼──●  │
                           └─────┘ └─────┘
                           count 1 count 1
```

Two friends refer to each other. Nobody else knows about them and the program has no way to reach them, yet each has a count of one. They keep each other in memory for ever. And such cycles turn up at every step: a parent element and its children, a doubly linked list, an inner class and its outer one.

So the JVM asks a different question. Not "how many references lead to the object?" but "**can it be reached?**". The starting points are called **GC roots**:

- local variables and parameters in the frames of all live threads;
- static fields of loaded classes;
- running threads themselves and monitors that are held;
- references held by native code (JNI).

Everything that can be reached from the roots along a chain of references is alive. The rest is garbage, however tightly its pieces cling to one another.

Let us check on a real JVM. Each pair weighs 10 MB and forms a closed cycle. Fifty pairs make 500 MB, twice our whole heap:

```java run jvm
public class Main {
    static class Friend {
        final byte[] luggage = new byte[5_000_000];
        Friend other;
    }

    public static void main(String[] args) {
        int pairs = 0;
        for (int i = 0; i < 50; i++) {
            Friend a = new Friend();
            Friend b = new Friend();
            a.other = b;
            b.other = a;
            pairs++;
        }
        System.out.println("pairs created: " + pairs);
        System.out.println("there was enough memory");
    }
}
```
```output
pairs created: 50
there was enough memory
```

The cycles were cleared away without any tricks.

:::quiz
Which of these objects does the collector *not* have the right to clear away?
- [ ] A node of a doubly linked list that both neighbours refer to, when nobody refers to the list itself
- [ ] An object on which no method has been called for a long time, but whose reference was in a method that has finished
- [x] An element of a `static` list that the program will never touch again
- [ ] An array whose reference was replaced with `null`, if there are no other references
! A static field is a root, and a chain leads from it to the element. The collector cannot know that the program "will never touch it again". It removes what is unreachable, not what is unneeded, and every memory leak in Java rests on precisely that difference.
:::

## Writing our own collector

The classic algorithm has two phases, and John McCarthy came up with it back in 1960 for the language Lisp. **Mark**: walk from the roots and put a mark on every object found. **Sweep**: walk the whole heap and throw out the unmarked ones. Let us build a toy heap and see it in action:

```java run
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

public class Main {
    static class Node {
        final String name;
        final List<Node> refs = new ArrayList<>();
        boolean marked;
        Node(String name) { this.name = name; }
    }

    static final List<Node> heap = new ArrayList<>();
    static final List<Node> roots = new ArrayList<>();

    static Node allocate(String name) {
        Node node = new Node(name);
        heap.add(node);
        return node;
    }

    static void mark() {
        Deque<Node> todo = new ArrayDeque<>(roots);
        while (!todo.isEmpty()) {
            Node node = todo.pop();
            if (node.marked) continue;      // been here already
            node.marked = true;
            todo.addAll(node.refs);
        }
    }

    static void sweep() {
        heap.removeIf(node -> {
            if (!node.marked) System.out.println("garbage: " + node.name);
            return !node.marked;
        });
        for (Node node : heap) node.marked = false;
    }

    public static void main(String[] args) {
        Node user = allocate("user");
        Node cart = allocate("cart");
        Node a = allocate("a");
        Node b = allocate("b");
        user.refs.add(cart);
        cart.refs.add(user);        // a cycle, but reachable
        a.refs.add(b);
        b.refs.add(a);              // a cycle nobody holds
        roots.add(user);

        mark();
        sweep();
        for (Node node : heap) System.out.println("alive: " + node.name);
    }
}
```
```output
garbage: a
garbage: b
alive: user
alive: cart
```

The check `if (node.marked) continue` does two jobs: it saves us from wandering round a cycle for ever, and it guarantees that each object is visited once. Real collectors do the same. The mark goes into the object header (Serial) or into a separate bitmap (G1), and the graph is often walked by several threads.

## After the clean-up: holes

The garbage has been swept out, and the heap now looks like an old blanket:

```text
before   │A│B│C│D│E│F│G│H│
after    │A│ │C│ │E│ │ │H│     4 cells free,
                               but only 2 in a row
```

Half the space is free, yet there is nowhere to put an array of three cells. This is **fragmentation**. The way out is to slide the live objects to one end after marking and correct all the references to them. That is **compaction**:

```text
         │A│C│E│H│ │ │ │ │
                  ▲
                  top: allocate from here on
```

Now the free space is in one piece, and `new` can once again simply move the top. The price is copying objects and updating references. While everything is on the move, the program had better not interfere. So the collector stops all of its threads: this is a **pause**, or stop-the-world.

There is a third way: keep two areas and *copy* the live objects from one to the other, after which the first counts as completely empty. In this case the garbage is not touched at all. The cost depends only on the number of *live* objects, and there can be a million dead ones for all it matters. The drawback is obvious: one area always stands empty.

## Most die young

When engineers began to measure how long objects live, the picture turned out to be strikingly similar in almost every program. The vast majority become garbage almost at once: an intermediate string, a loop iterator, a number's wrapper. And those that have survived a few collections will most likely live long: a cache, the settings, an open window. This observation was named the **weak generational hypothesis**.

If that is so, it makes no sense to walk the whole heap every time. Let us divide it:

```text
┌──────── young generation ────────┐ ┌── old ──────────┐
│ Eden              │ S0  │ S1     │ │ Tenured / Old   │
│ objects are born  │     │        │ │ the long-lived  │
│ here              │     │        │ │                 │
└───────────────────┴─────┴────────┘ └─────────────────┘
```

1. New objects appear in **Eden**. It fills up in moments.
2. Eden is full, and a **minor GC** begins. The live objects are copied to an empty **Survivor** area, say S0. They are usually a few per cent. Eden is declared empty.
3. Next time the live objects from Eden *and* from S0 are copied to S1. The areas swap roles, and the **age** in the objects' headers goes up.
4. Whoever reaches a certain age (15 at most) moves to the **old** generation.
5. When the old one fills up as well, the simple collectors perform a **full GC**, which is considerably more expensive. The more sophisticated ones try not to let it come to that and clean the old generation piece by piece.

A minor GC uses copying, because few objects here are alive, and it usually takes milliseconds. The old generation is cleaned by marking and compacting, because almost everything there is alive.

> [!DEEP]
> Here is a tricky question. A minor GC does not look into the old generation. What if an old object refers to a young one? The young one would be missed and cleared away alive! So the JVM watches every write of a reference. Next to `field = value` the JIT inserts a few instructions, a **write barrier**, which mark that area of old memory as "dirty" in a special card table. The minor GC adds the dirty areas to the roots. It follows that every assignment to a reference field costs a little more than it seems.

### The live are expensive, not the dead

Copying leads to a thought that runs against intuition: what matters is not how many objects *died* but how many *survived*. Let us check. We measure a full GC in an empty heap and in a heap with a million live nodes:

```java run jvm
public class Main {
    static class Node {
        Node next;
        Node(Node next) { this.next = next; }
    }

    static Node last;      // so the JIT keeps the allocation

    static long fullGcMillis() {
        long start = System.nanoTime();
        System.gc();
        return (System.nanoTime() - start) / 1_000_000;
    }

    public static void main(String[] args) {
        fullGcMillis();                         // warm-up
        System.out.println("empty heap: " + fullGcMillis() + " ms");

        for (int i = 0; i < 1_000_000; i++) last = new Node(null);
        System.out.println("a million dead: " + fullGcMillis() + " ms");

        Node head = null;
        for (int i = 0; i < 1_000_000; i++) head = new Node(head);
        System.out.println("a million alive: " + fullGcMillis() + " ms");
        System.out.println(head.next != null);
    }
}
```
```output any
empty heap: 1 ms
a million dead: 1 ms
a million alive: 9 ms
true
```

The dead cost almost nothing. So the advice "do not create temporary objects" is mostly harmful, and the once popular **object pools** often make things worse: they turn cheap garbage into expensive long-lived residents. A pool is appropriate for things that really are expensive to create: connections, threads, large buffers.

:::quiz
Why does a minor GC copy the living rather than strike out the dead?
- [ ] Because the processor can copy memory faster than it reads it
- [x] Because few objects in the young generation are alive, and the cost of copying depends only on them
- [ ] Because dead objects cannot be found
- [ ] Because objects in the young generation have no references
! Copying does not touch the garbage at all: Eden is simply considered empty afterwards. By the generational hypothesis only a few per cent there are alive, so there is little work to do. In the old generation, where almost everything is alive, this method would lose.
:::

## Meet the collectors

A collector is always balancing three wishes: give the program as much of the time as possible (**throughput**), do not stop it for long (**latency**), and spend less memory. You cannot have all three at once, which is why HotSpot has several collectors:

| Collector | Option | What it is about |
|---|---|---|
| Serial | `-XX:+UseSerialGC` | one thread, little overhead; small heaps and phones |
| Parallel | `-XX:+UseParallelGC` | many threads, long pauses, the highest throughput; overnight calculations |
| G1 | `-XX:+UseG1GC` | a heap made of regions, aims at pauses of up to 200 ms; the default choice since Java 9 |
| ZGC | `-XX:+UseZGC` | does almost everything while the program runs, pauses under a millisecond |
| Shenandoah | `-XX:+UseShenandoahGC` | very short pauses too; not included in every JDK build |

**G1** (Garbage First) cuts the heap into many regions of equal size and each time picks the ones with the most garbage. Hence the name. It tries to stay within a given pause: `-XX:MaxGCPauseMillis=200`. If it cannot keep up, it takes fewer regions.

**ZGC** goes further: it moves objects *while the program is running*. To keep a thread from stumbling on an old address, the JVM checks every reference that is read and corrects it on the fly if necessary (a **read barrier**). The program runs a little slower, but it does not freeze even with a heap of terabytes. In Java 21 ZGC learnt to divide the heap into generations, at first behind a separate option, `-XX:+ZGenerational`, and in newer versions it no longer works any other way.

In JavaDroid the examples run with Serial: when the heap is small and other programs need the cores, a simple design wins.

> [!NOTE]
> If no collector is specified, older HotSpot versions (21 among them) look at the machine: fewer than two processors or less than roughly 1792 MB of memory, and Serial is chosen instead of G1. This surprises people who run a server in a small container. In Java 27 G1 became the default everywhere (JEP 523).

### Reading the log

The option `-Xlog:gc` makes the JVM report every collection:

```text
[0.412s][info][gc] GC(3) Pause Young (Allocation Failure)
                         68M->4M(247M) 3.120ms
[1.907s][info][gc] GC(9) Pause Full (System.gc())
                         41M->12M(247M) 18.544ms
```

The first number is the time since start-up, followed by the sequence number, the type and the cause. The words `Allocation Failure` do not mean trouble: Eden has simply filled up. The most interesting part is `68M->4M(247M)`: 68 MB were in use, 4 remain, and the heap has 247. It is the second number you should look at. If after *full* collections it is larger every time, the program has a leak.

## Should you call the collector?

`System.gc()` is a request, not an order. The documentation promises only that the JVM will make its "best effort". In practice HotSpot performs a full GC, the most expensive kind there is, and almost always at the wrong moment. The collector itself knows when Eden is full, and you do not. For this reason administrators often switch on `-XX:+DisableExplicitGC`, and the call does nothing.

About the only places for it are measurements, as above, and tests for leaks. That is what we will use it for in the next lesson.

So what do you do when the collector really is taking too much time? Start with what matters most:

1. **Measure.** The log shows whether GC is really to blame. If pauses take one per cent of the time, look elsewhere.
2. **Retain less.** Put limits on caches, do not read a file in one go, let go of large data in good time. The living cost the most.
3. **Check the heap size.** In a cramped heap collections never stop. It is healthy when after a full GC the heap is no more than a third or a half full.
4. **Choose another collector** if the pauses themselves are the problem.
5. **Allocate less** in *hot* code, and only there.

On that last point: the most frequent culprits are autoboxing, gluing strings together in a loop, and log lines nobody will ever read. Let us compare two ways of assembling a text from two thousand numbers:

```java run jvm
import java.lang.management.ManagementFactory;

public class Main {
    static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean)
                    ManagementFactory.getThreadMXBean();

    static String glue(int n) {
        String s = "";
        for (int i = 0; i < n; i++) s += i;
        return s;
    }

    static String build(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(i);
        return sb.toString();
    }

    public static void main(String[] args) {
        glue(10);
        build(10);
        long a = THREADS.getCurrentThreadAllocatedBytes();
        String x = glue(2000);
        long b = THREADS.getCurrentThreadAllocatedBytes();
        String y = build(2000);
        long c = THREADS.getCurrentThreadAllocatedBytes();

        System.out.println("same text: " + x.equals(y));
        System.out.println("gluing:        " + (b - a) / 1024 + " KB");
        System.out.println("StringBuilder: " + (c - b) / 1024 + " KB");
    }
}
```
```output any
same text: true
gluing:        6700 KB
StringBuilder: 25 KB
```

Several megabytes of garbage for the sake of seven kilobytes of text.

:::quiz
The GC log shows that after each full GC 180 MB are in use, then 190, 201, 215… The load is steady. What do you conclude?
- [ ] The collector is faulty, a different one should be chosen
- [ ] `System.gc()` should be called more often
- [ ] All is well: a heap is supposed to fill up gradually
- [x] The number of reachable objects is growing, so there is a leak somewhere
! After a full GC only reachable objects remain. If there are more and more of them under a steady load, somebody is accumulating references. Another collector or extra calls will not help, because there is nothing to clear away. Growth *between* collections really would be normal.
:::

## The collector in your phone

Smooth animation on Android means a new frame every 16 milliseconds, and on 120 Hz screens every 8. A pause of 50 ms turns into a visible stutter. The old Dalvik machine was famous for exactly that. ART has come a long way: since Android 8 its collector has moved objects while the program runs, and since Android 10 it has known about generations. Pauses are now usually shorter than a millisecond.

Still, the old rule of Android developers remains in force: **do not create objects in `onDraw`**. This method is called for every frame. New `Paint` objects and strings there are multiplied by 60 or 120 every second, and the collector has to work just when the cores are needed for drawing.

:::exercise Compaction
We have a heap of blocks sorted by address. Write a method `compact` that slides the *live* blocks to the start of the heap (to address 0), tightly packed and in the same order. For each live block print a line `name: old -> new`, and at the end `top: N`, where `N` is the first free address.

@hint Introduce a variable `top = 0`: this is the address where the next live block will go.
@hint Simply skip the dead blocks, and after a live one increase `top` by its size.

```java starter
import java.util.List;

public class Main {
    record Block(String name, int address, int size, boolean live) {}

    static void compact(List<Block> heap) {
        // TODO
        System.out.println("top: ?");
    }

    public static void main(String[] args) {
        compact(List.of(
                new Block("user", 0, 24, true),
                new Block("temp", 24, 40, false),
                new Block("cart", 64, 32, true),
                new Block("text", 96, 56, false),
                new Block("cache", 152, 48, true)));
    }
}
```
```java solution
import java.util.List;

public class Main {
    record Block(String name, int address, int size, boolean live) {}

    static void compact(List<Block> heap) {
        int top = 0;
        for (Block block : heap) {
            if (!block.live()) continue;
            System.out.println(block.name() + ": "
                    + block.address() + " -> " + top);
            top += block.size();
        }
        System.out.println("top: " + top);
    }

    public static void main(String[] args) {
        compact(List.of(
                new Block("user", 0, 24, true),
                new Block("temp", 24, 40, false),
                new Block("cart", 64, 32, true),
                new Block("text", 96, 56, false),
                new Block("cache", 152, 48, true)));
    }
}
```
```output
user: 0 -> 0
cart: 64 -> 24
cache: 152 -> 56
top: 104
```
:::

In a real collector the "old → new" column is called a forwarding table. In a second pass it is used to correct every reference in the program.

## Summary

- Alive means reachable from the roots. Cycles of references do not bother the collector, but a forgotten reference in a static field will keep anything at all.
- Marking finds the living; then the garbage is swept out, or the living are compacted or copied.
- Most objects die young, so the heap is divided into generations and usually only the young one is cleaned.
- The cost of a collection is set by the live objects, not the dead ones. Temporary objects are cheap.
- Collectors differ in how they balance throughput, pauses and memory. The default is G1; for the shortest pauses there is ZGC.
- Leave `System.gc()` to tests, and when reading the `-Xlog:gc` log look at the number *after* the arrow.

Until now a reference was either there or not. It turns out that Java has three more kinds of reference, weaker than the ordinary one, and they help both to build caches and to catch leaks.
