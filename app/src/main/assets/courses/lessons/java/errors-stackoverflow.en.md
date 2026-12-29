# Inside StackOverflowError

The `Person` class below looks innocent. There is a wife, there is a husband, and each has a nice `toString`. No recursion anywhere, or so it seems.

```java run jvm throws
public class Main {
    static class Person {
        final String name;
        Person spouse;

        Person(String name) { this.name = name; }

        @Override
        public String toString() {
            return name + " (married to: " + spouse + ")";
        }
    }

    public static void main(String[] args) {
        Person olena = new Person("Olena");
        Person maksym = new Person("Maksym");
        olena.spouse = maksym;
        maksym.spouse = olena;
        System.out.println(olena);
    }
}
```
```output
Exception in thread "main" java.lang.StackOverflowError
	at java.base/java.lang.String.valueOf(String.java:4465)
	at Main$Person.toString(Main.java:10)
	at java.base/java.lang.String.valueOf(String.java:4465)
	at Main$Person.toString(Main.java:10)
	at java.base/java.lang.String.valueOf(String.java:4465)
	at Main$Person.toString(Main.java:10)
	...
```

To describe Olena, we have to describe Maksym. To describe Maksym, we have to describe Olena. Concatenation with `spouse` quietly calls `spouse.toString()`, and the two objects call each other without end. This is **mutual recursion**, the sneakiest kind: neither method contains a call to itself.

From the chapter on methods you remember that every call puts a frame on the stack. Now let us find out how many of them fit, who notices the overflow and what to do about it.

## How much fits on the stack

Every thread has its own stack of a fixed size. The size is chosen when the thread is created, and the stack cannot grow beyond it. On 64-bit desktop systems the usual HotSpot default is 1 MB on x86 processors and 2 MB on ARM. You can change it with a launch option:

```text
java -Xss4m Main        a 4 MB stack for new threads
java -Xss512k Main      the economy version
```

And how many calls is that? Let us count on the spot. One method is almost empty, the other drags six `long` parameters along:

```java run jvm
public class Main {
    static int depth;

    static void narrow() {
        depth++;
        narrow();
    }

    static long wide(long a, long b, long c, long d, long e, long f) {
        depth++;
        return a + wide(b, c, d, e, f, a) + f;
    }

    public static void main(String[] args) {
        try {
            narrow();
        } catch (StackOverflowError e) {
            System.out.println("narrow frame:  " + depth);
        }
        depth = 0;
        try {
            wide(1, 2, 3, 4, 5, 6);
        } catch (StackOverflowError e) {
            System.out.println("wide frame:    " + depth);
        }
    }
}
```
```output any
narrow frame:  43028
wide frame:    11746
```

Run it a few times: the numbers differ every time, but the narrow method goes noticeably deeper. The depth is roughly *the size of the stack divided by the size of a frame*. A frame holds the parameters, the local variables, intermediate results and housekeeping data such as the return address.

Why does the result wander? Because a method can run in two forms. At first the interpreter walks through the bytecode step by step and builds roomy frames. Then the JIT compiler notices a hot method and translates it into machine code, and the new frames usually become much smaller. Exactly when that happens depends on the processor and on the mood of the scheduler.

> [!WARNING]
> So there is no such number as "Java can take N nested calls". Recursion 9,000 levels deep may work on your computer and crash on a phone, or in a thread with a smaller stack. If the depth depends on the *input data*, recursion without a limit is a bug waiting for its day.

## Who notices the overflow

One could check on entry to every method: "is there any room left?" There are billions of calls, and even a short check would cost a noticeable amount. HotSpot is cleverer and makes the processor itself guard the stack.

The memory of a process is divided into pages, and reading and writing can be forbidden for each page. The JVM marks a few pages at the end of the stack this way. They are called **guard pages**:

```text
 bottom of the stack (higher addresses)
┌──────────────────────────────┐
│ main                         │
│ parse                        │
│ parse                        │  the stack grows down
│ ...                          │        │
│ free space                   │        ▼
├──────────────────────────────┤
│ yellow zone (protected)      │ → StackOverflowError
├──────────────────────────────┤
│ red zone (protected)         │ → the JVM crashes
└──────────────────────────────┘
```

On entry to a method one cheap action takes place: an attempt to write something a little beyond the top of the stack. As long as there is ordinary memory there, nothing happens. If the write lands in a protected page, the processor traps, the operating system passes a signal to the JVM, and the JVM looks at the address and understands: the stack is finished.

Now comes the most beautiful part. Creating the error object and calling its handlers needs stack too! So the JVM temporarily *removes* the protection from the yellow zone and gets a little spare room. Once the stack unwinds, the protection comes back. Ordinary code should never reach the red zone.

> [!DEEP]
> Since Java 9 there is a third, **reserved** zone. Imagine the stack running out in the middle of a lock's `unlock()` method: the lock stays shut for ever, and everything waiting for it hangs. The critical methods of `ReentrantLock` carry an internal annotation, and the JVM lends them the reserved page so that they can finish what they started. The error is thrown after that. ART on Android works in a similar way: it too has a protected area at the end of the stack.

## Reading the stack trace

An overflow has a distinctive handwriting. The stack trace is enormously long, its top makes no sense, and the lines repeat. The top line may point at an innocent `String.valueOf`: that is where the stack *ran out*, but it is not the culprit. (Depending on the compiler, another internal concatenation method may be in its place.)

Read it like this: find the **repeating pattern**. In the example with the couple it is the pair `valueOf` and `toString`. All the methods in the pattern form a circle, and you have to break it in one of them.

What started the recursion is visible at the very bottom of the trace, but the bottom may be missing: HotSpot keeps no more than 1024 frames in a stack trace. The option `-XX:MaxJavaStackTraceDepth=1000000` lifts the limit if you really need it.

Here are the usual suspects:

- recursion with no base case or an unreachable one (`n == 0`, and somebody passed -1);
- `toString`, `equals` or `hashCode` in objects that refer to each other;
- a method that should have called `super.close()` but calls `close()`;
- a `getName()` that returns `getName()` instead of the field `name`;
- a data structure with a cycle: a folder containing a link to its own ancestor.

:::quiz
The top line of a `StackOverflowError` trace is `HashMap.hash`, followed by `Order.hashCode` and `Customer.hashCode` alternating hundreds of times. Where do you look for the cause?
- [ ] In `HashMap`: it copes badly with large tables
- [x] In the pair `Order` and `Customer`: each computes its hash through the other
- [ ] In the stack size: `-Xss` has to be increased
- [ ] In the `main` method, because everything starts there
! The top line only shows where the stack *ran short*. The repeating pattern gives the cause away: the order computes the hash of the customer, and the customer computes the hash of their orders. A bigger stack would only postpone the crash, because the circle is endless.
:::

## Fix one: break the circle

For circles between objects there is one recipe: somebody has to stop. Let `toString` print not the whole neighbour but only the neighbour's name.

```java run
public class Main {
    static class Person {
        final String name;
        Person spouse;

        Person(String name) { this.name = name; }

        @Override
        public String toString() {
            String other = spouse == null ? "nobody" : spouse.name;
            return name + " (married to: " + other + ")";
        }
    }

    public static void main(String[] args) {
        Person olena = new Person("Olena");
        Person maksym = new Person("Maksym");
        olena.spouse = maksym;
        maksym.spouse = olena;
        System.out.println(olena);
        System.out.println(new Person("Ostap"));
    }
}
```
```output
Olena (married to: Maksym)
Ostap (married to: nobody)
```

> [!TIP]
> Records generate `toString`, `equals` and `hashCode` from *all* their components. It is hard to close two records into a circle directly, because they are immutable. But if a component of a record is a mutable list that contains the same record, the circle appears without a single line of your own.

## Fix two: iteration with a stack of your own

Sometimes the depth is legitimate. Suppose there is a chain of a million nested boxes and you need to know how many there are. The two-line recursive solution will almost certainly crash, while a loop makes do with a single frame.

When the traversal branches, though, a loop alone is not enough: you have to remember where to go back to. Recursion kept that on the thread's stack. We will keep the same thing in an ordinary collection, which lives in the heap, and the heap is hundreds of times larger.

```java run jvm
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class Folder {
        final List<Folder> children = new ArrayList<>();
    }

    static int countRecursive(Folder folder) {
        int total = 1;
        for (Folder child : folder.children) {
            total += countRecursive(child);
        }
        return total;
    }

    static int countIterative(Folder root) {
        List<Folder> todo = new ArrayList<>();
        todo.add(root);
        int total = 0;
        while (!todo.isEmpty()) {
            Folder folder = todo.remove(todo.size() - 1);
            total++;
            todo.addAll(folder.children);
        }
        return total;
    }

    public static void main(String[] args) {
        Folder root = new Folder();
        Folder current = root;
        for (int i = 1; i < 300_000; i++) {
            Folder next = new Folder();
            current.children.add(next);
            current = next;
        }
        try {
            System.out.println(countRecursive(root));
        } catch (StackOverflowError e) {
            System.out.println("recursion did not cope");
        }
        System.out.println("loop: " + countIterative(root));
    }
}
```
```output
recursion did not cope
loop: 300000
```

The `todo` list works as a stack: we put things at the end and take them from the end. It is the same algorithm, only a "frame" now takes up a single reference.

Why does the compiler not make this transformation itself? Some languages do replace *tail* recursion (where the call to itself is the last action) with a loop. Java does not promise this and does not do it. One of the reasons is stack traces: if frames disappeared, a trace would no longer show who called whom.

## Fix three: a depth limit

With some data, great depth means a mistake or an attack. The JSON format allows arrays to be nested in one another: `[[[[…]]]]`. Parsers are usually recursive, so a hundred thousand opening brackets sent to a server is a cheap way to bring it down.

The defence is to count the levels and refuse with an *ordinary exception* long before the edge:

```java run
public class Main {
    static final int MAX_DEPTH = 100;

    /** Returns the deepest nesting of brackets. */
    static int depth(String text) {
        int[] position = {0};
        return parse(text, position, 0);
    }

    static int parse(String text, int[] position, int level) {
        if (level > MAX_DEPTH) {
            throw new IllegalArgumentException(
                    "nesting deeper than " + MAX_DEPTH);
        }
        int deepest = level;
        while (position[0] < text.length()) {
            char c = text.charAt(position[0]++);
            if (c == ']') return deepest;
            if (c == '[') {
                int inner = parse(text, position, level + 1);
                deepest = Math.max(deepest, inner);
            }
        }
        return deepest;
    }

    public static void main(String[] args) {
        System.out.println(depth("[1,[2,3],[4,[5]]]"));
        try {
            System.out.println(depth("[".repeat(100_000)));
        } catch (IllegalArgumentException e) {
            System.out.println("refused: " + e.getMessage());
        }
    }
}
```
```output
3
refused: nesting deeper than 100
```

An error of the environment has become an understandable error in the *data*. You can calmly handle it, show it to the user, write it to the log. Real libraries do the same: the popular Jackson parser, for example, limits nesting to a thousand levels by default since version 2.15.

### And if the parser is not yours

Then all that remains is to catch the `StackOverflowError` at the boundary, as in the previous lesson. Of all the `Error`s this one is the safest to catch: as soon as the stack has unwound, there is room again, and the heap has not suffered. The important thing is to throw away everything the parser managed to create and to stop using the parser itself: its internal state may have been frozen halfway.

:::quiz
Why is catching a `StackOverflowError` usually safer than catching an `OutOfMemoryError`?
- [ ] Because the JVM automatically rolls back all changes to objects
- [ ] Because `StackOverflowError` is a checked exception
- [x] Because once the stack unwinds the space frees itself, while a full heap may stay full
- [ ] Because the stack automatically doubles after the first overflow
! The stack is freed by the very fact that the error flies upwards. The heap is freed only by the garbage collector, and only if nobody refers to the objects. The JVM cannot roll back changes in either case, so half-built objects have to be thrown away regardless.
:::

## Fix four: a bigger stack for one thread

Sometimes recursion is just too convenient, the depth is legitimate and bounded, and rewriting the code with loops would take a long time. Instead of `-Xss`, which changes *all* threads, you can create a single thread with a large stack. Its size is the fourth parameter of the `Thread` constructor:

```java run jvm
public class Main {
    static int sum(int n) {
        return n == 0 ? 0 : 1 + sum(n - 1);
    }

    public static void main(String[] args) throws Exception {
        Runnable task = () -> System.out.println(sum(200_000));

        long stackSize = 256L * 1024 * 1024;       // 256 MB
        Thread deep = new Thread(null, task, "deep", stackSize);
        deep.start();
        deep.join();                       // wait for it to finish
    }
}
```
```output
200000
```

Threads come later in the course. For now it is enough to know that `start` runs the task separately and `join` waits until it is finished. Those 256 MB are only reserved addresses. The operating system hands out real memory as the stack goes deeper.

> [!NOTE]
> The documentation warns that the stack size in the constructor is a *hint*, and the JVM is entitled to ignore it. HotSpot and ART take it into account, but be careful when porting a program that relies on it. None of this applies to virtual threads: their stacks are kept in the heap and grow as needed, although they have an upper limit too.

:::exercise Flattening a nesting doll
A nesting doll is an object with a name and an inner doll (or `null`). The method `names` recursively collects the names from the outermost to the innermost, separated by commas, but it crashes on deep dolls. Rewrite it without recursion and keep the format: the names joined with `", "`, with no extra comma at the end.

The program prints the result for a small doll, and then the length of the result for a doll with 100,000 levels.

@hint Each doll has at most one inner doll, so you need no auxiliary stack: a variable `current` and a loop will do.
@hint Build the string in a `StringBuilder`, or you will end up with O(n²).
@hint Add `", "` before every name except the first: check `result.length() > 0`.

```java starter jvm
public class Main {
    static class Doll {
        final String name;
        final Doll inner;

        Doll(String name, Doll inner) {
            this.name = name;
            this.inner = inner;
        }
    }

    static String names(Doll doll) {
        if (doll.inner == null) return doll.name;
        return doll.name + ", " + names(doll.inner);   // TODO
    }

    public static void main(String[] args) {
        Doll small = new Doll("A", new Doll("B", new Doll("C", null)));
        System.out.println(names(small));

        Doll huge = null;
        for (int i = 0; i < 100_000; i++) huge = new Doll("D", huge);
        System.out.println(names(huge).length());
    }
}
```
```java solution jvm
public class Main {
    static class Doll {
        final String name;
        final Doll inner;

        Doll(String name, Doll inner) {
            this.name = name;
            this.inner = inner;
        }
    }

    static String names(Doll doll) {
        StringBuilder result = new StringBuilder();
        Doll current = doll;
        while (current != null) {
            if (result.length() > 0) result.append(", ");
            result.append(current.name);
            current = current.inner;
        }
        return result.toString();
    }

    public static void main(String[] args) {
        Doll small = new Doll("A", new Doll("B", new Doll("C", null)));
        System.out.println(names(small));

        Doll huge = null;
        for (int i = 0; i < 100_000; i++) huge = new Doll("D", huge);
        System.out.println(names(huge).length());
    }
}
```
```output
A, B, C
299998
```
:::

## Summary

- A thread's stack has a fixed size, and the depth of calls depends on the size of the frames, so there is no constant number.
- Overflows are caught by guard pages; the yellow zone gives the JVM room to create and throw the error.
- Look for the cause in the repeating pattern of the stack trace, not in its top line.
- Endless recursion gets fixed, deep legitimate recursion is replaced with a loop and your own stack in the heap, and the depth of foreign data gets a limit.
- A single thread can be given a bigger stack through the `Thread` constructor.

The stack is limited and small, but it frees itself. Next we look at the heap: it is large, and its troubles are far more tangled.
