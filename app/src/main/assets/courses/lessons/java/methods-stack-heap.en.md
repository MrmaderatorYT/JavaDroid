# Stack and heap: where data lives

Consider two methods. Both create something inside and finish:

```java run
public class Main {
    static int makeNumber() {
        int x = 42;
        return x;
    }

    static int[] makeArray() {
        int[] a = {42, 43};
        return a;
    }

    public static void main(String[] args) {
        int number = makeNumber();
        int[] array = makeArray();
        System.out.println(number + " " + array[0] + " " + array[1]);
    }
}
```
```output
42 42 43
```

The variable `x` vanished as soon as the method finished: `main` received a copy of the number. The variable `a` vanished too. But the array it pointed to is alive and well, although the method that created it is long gone. So variables and objects live in different places and by different rules. We have already named those places: the **stack** and the **heap**. Now let us take them apart properly.

## The stack: a method's desk

Every thread of execution has a stack of its own. Calling a method puts a **frame** on it, and finishing the method removes the frame. A frame holds three things:

- the **local variable table**: the parameters and the variables declared in the method, numbered 0, 1, 2…;
- the **operand stack**: a small work surface for calculations;
- service data: where to return to and which class the method belongs to.

Why does a method need yet another stack inside? The JVM is a **stack machine**: its instructions carry no addresses, they take values from the top of the operand stack and put the result back there. Here is a method and its bytecode:

```java
static int f(int a, int b) {
    int s = a + b;
    return s * 2;
}
```

Let us follow the call `f(3, 4)`. Slots 0 and 1 are taken by the parameters, slot 2 is waiting for `s`:

```text
instruction what it does        variables  operand stack
─────────────────────────────────────────────────────────
            start               3  4  _    (empty)
iload_0     push variable 0     3  4  _    3
iload_1     push variable 1     3  4  _    3 4
iadd        pop two, push sum   3  4  _    7
istore_2    pop into variable 2 3  4  7    (empty)
iload_2     push variable 2     3  4  7    7
iconst_2    push the number 2   3  4  7    7 2
imul        pop two, push prod. 3  4  7    14
ireturn     hand over the top   frame gone, 14 moves on
```

The compiler knows in advance how many variables a method has and how deep its operand stack ever gets, and it writes both numbers into the class file. So the size of a frame is known beforehand. Allocating a frame means moving the pointer to the top; freeing it means moving it back. Memory management does not come any faster.

> [!NOTE]
> That is how the *specification* of the JVM describes the work. When a method is called often, the JIT compiler turns it into machine code, and most variables end up in processor registers. Android goes further still: DEX bytecode is designed from the start around registers rather than an operand stack. But everything we are going to say about the lifetime of variables is true everywhere.

## The heap: a shared warehouse

The **heap** is a large area of memory, one for the whole program. Everything created with `new` lives there, and so do arrays and strings. A variable holds only a reference.

A popular cheat sheet says "primitives on the stack, objects on the heap". It is half true and will let you down with the very first object that has fields. The rule is a different one: **a local variable lives in a frame, while a field or an array element lives where the object itself lives**, that is, on the heap. A thousand `int` values in an array are a thousand primitives, and all of them are on the heap.

| What | Where it lives | Until |
|---|---|---|
| Parameter, local variable | the method's frame | the method finishes |
| Object, array, string | the heap | it can no longer be reached |
| Field of an object, array element | on the heap, inside the object | the object dies |
| Static field | on the heap, together with the class | the class is unloaded |

## A program in cross-section

Let us put it all together. Here is a program with primitives, objects, fields and a call:

```java run
public class Main {
    static class Point {
        int x;
        int y;
    }

    static Point shifted(Point from, int dx) {
        Point result = new Point();
        result.x = from.x + dx;
        result.y = from.y;
        from.y = 0;             // a side effect, on purpose
        return result;          // moment B
    }

    public static void main(String[] args) {
        Point p = new Point();
        p.x = 5;
        p.y = 7;                // moment A
        Point q = shifted(p, 10);
        System.out.println(p.x + " " + p.y);    // moment C
        System.out.println(q.x + " " + q.y);
    }
}
```
```output
5 0
15 7
```

(`Point` is a type of our own with two fields; we look at classes in the next chapter.) Let us stop time three times.

**Moment A.** Only `main` is running, and there is one object:

```text
 stack                        heap
┌──────────────────┐         ┌─ Point ─┐
│ main             │         │ x = 5   │
│   p = ● ─────────┼────────▶│ y = 7   │
│   q = (not yet)  │         └─────────┘
└──────────────────┘
```

**Moment B.** The last line of `shifted` is being executed. The parameter `from` is a copy of the reference, so both arrows lead to one object, and its `y` is already zero. A second object has been created:

```text
 stack                        heap
┌──────────────────┐         ┌─ Point ─┐
│ shifted          │    ┌───▶│ x = 5   │
│   from   = ● ────┼────┤    │ y = 0   │
│   dx     = 10    │    │    └─────────┘
│   result = ● ────┼────┼──┐ ┌─ Point ─┐
├──────────────────┤    │  └▶│ x = 15  │
│ main             │    │    │ y = 7   │
│   p = ● ─────────┼────┘    └─────────┘
└──────────────────┘
```

**Moment C.** The frame of `shifted` has been removed; the variables `from`, `dx` and `result` are no more. The second object survived, because the reference to it made it into `q` in time:

```text
 stack                        heap
┌──────────────────┐         ┌─ Point ─┐
│ main             │    ┌───▶│ x = 5   │
│   p = ● ─────────┼────┘    │ y = 0   │
│   q = ● ─────────┼────┐    └─────────┘
└──────────────────┘    │    ┌─ Point ─┐
                        └───▶│ x = 15  │
                             │ y = 7   │
                             └─────────┘
```

Draw such pictures yourself whenever a program's behaviour surprises you. Half of all bugs with "mysterious" changes of data are solved with a pencil: two arrows lead to the same place where you imagined two objects.

:::quiz
An array `int[] data` of a thousand elements is passed to a method. Roughly how much memory does the parameter `data` take in the method's frame?
- [ ] 4000 bytes: a thousand elements of 4 bytes each
- [ ] None: arrays are passed without parameters
- [x] A few bytes: only a reference lies there
- [ ] 4016 bytes: the elements and the array header
! What is passed is a copy of the reference, not of the array, so passing large data is as cheap as passing a single number. The elements themselves and the header stay on the heap in a single copy.
:::

## Who cleans up the heap

Frames clean up after themselves. But when should an object be deleted from the heap? In C that is the programmer's duty, and two kinds of trouble grow out of it: forget to free memory, and it leaks; free it too early, and somebody reads garbage. Java handed this job to the **garbage collector** (GC).

Its rule: an object is alive as long as it can be **reached** by a chain of references from the roots. The roots are, above all, the local variables of all frames and the static fields of loaded classes. The rest cannot be reached, so nobody will notice if their memory is used again. Let us check: we will allocate 600 MB with a heap that is smaller than that:

```java run jvm
long total = 0;
for (int i = 0; i < 120; i++) {
    byte[] block = new byte[5_000_000];
    block[0] = 1;
    total += block.length;
}
System.out.println("Allocated in total: " + total / 1_000_000 + " MB");
System.out.println("Maximum heap is smaller: "
        + (Runtime.getRuntime().maxMemory() < total));
```
```output
Allocated in total: 600 MB
Maximum heap is smaller: true
```

At each step the variable `block` gets a new reference, and the previous array becomes unreachable. The collector takes it away when space runs short. If we put the blocks into a list, the chain of references would not break, and the program would die with an `OutOfMemoryError`. The collector removes what is unreachable, not what is *unneeded*: it cannot guess that you no longer want the list. It is just such forgotten references that are called a memory leak in Java.

When exactly a collection happens is not guaranteed, and you must not rely on it to close files or connections. How collectors work inside is the subject of a separate chapter.

> [!TIP]
> There is no need to write `x = null;` at the end of a method "to help the collector": the frame will disappear by itself, and the JIT knows anyway after which line a variable is no longer used. It does make sense to clear references that live longer than the object is needed, for example in a field or in an element of a long-lived array.

## When the object is not on the heap

"Every `new` allocates memory on the heap" is correct at the level of the language. But HotSpot's JIT compiler is allowed to cheat if you cannot notice it. During **escape analysis** it checks whether a reference "escapes" from the method: whether it is returned, written into a field, or passed somewhere it might be stored. If not, the object need not be created at all, and its fields can be spread over registers as if they were ordinary local variables.

You can see this by asking the JVM how many bytes our thread has allocated:

```java run jvm
import java.lang.management.ManagementFactory;

public class Main {
    record Point(int x, int y) {}

    static Point last;

    static long local(int n) {
        long sum = 0;
        for (int i = 0; i < n; i++) {
            Point p = new Point(i, i + 1);
            sum += p.x() + p.y();
        }
        return sum;
    }

    static long escaping(int n) {
        long sum = 0;
        for (int i = 0; i < n; i++) {
            Point p = new Point(i, i + 1);
            last = p;                       // escaped into a static field
            sum += p.x() + p.y();
        }
        return sum;
    }

    public static void main(String[] args) {
        var threads = (com.sun.management.ThreadMXBean)
                ManagementFactory.getThreadMXBean();
        for (int round = 1; round <= 4; round++) {
            long start = threads.getCurrentThreadAllocatedBytes();
            local(1_000_000);
            long middle = threads.getCurrentThreadAllocatedBytes();
            escaping(1_000_000);
            long end = threads.getCurrentThreadAllocatedBytes();
            System.out.println("stays: " + (middle - start) / 1000
                    + " KB, escapes: " + (end - middle) / 1000 + " KB");
        }
    }
}
```
```output any
stays: 9167 KB, escapes: 24000 KB
stays: 6094 KB, escapes: 24000 KB
stays: 0 KB, escapes: 24000 KB
stays: 0 KB, escapes: 24000 KB
```

The method `escaping` always allocates 24 million bytes: a million objects of 24 bytes each. `local` allocated at first too, while it was running unoptimised; then the JIT got up to speed, and the allocations stopped altogether. The code did not change.

The conclusion is not that you should guess the behaviour of the JIT. Quite the opposite: small temporary objects are cheap, so write clearly rather than inventing complicated schemes to avoid an extra `new`.

> [!DEEP]
> Even when an object does get created, it costs little. Every thread has its own reserve of free space on the heap, a TLAB (thread-local allocation buffer), and `new` mostly just moves a pointer in it, almost as on the stack. What costs more is not creating but keeping: the collector has to visit and move objects that live long.

## Why local variables are thread-safe

Every thread has its own stack, but the heap is shared. A rule that matters for future chapters follows from this. Let us run the same method in two threads at once:

```java run jvm
public class Main {
    static int count(int times) {
        int counter = 0;                // every call has its own
        for (int i = 0; i < times; i++) counter++;
        return counter;
    }

    public static void main(String[] args) throws InterruptedException {
        int[] results = new int[2];
        Thread first = new Thread(() -> results[0] = count(1_000_000));
        Thread second = new Thread(() -> results[1] = count(2_000_000));
        first.start();
        second.start();
        first.join();
        second.join();
        System.out.println(results[0] + " " + results[1]);
    }
}
```
```output
1000000 2000000
```

```text
 stack, thread 1  stack, thread 2         heap
┌──────────────┐ ┌──────────────┐    ┌───────────┐
│ count        │ │ count        │    │ results   │
│  counter     │ │  counter     │    │  [0] [1]  │
│  i           │ │  i           │    └───────────┘
└──────────────┘ └──────────────┘     ▲ shared,
   private          private           │ seen by both
```

There are two `counter` variables, one in a frame of each thread, and spoiling someone else's is impossible: you cannot even obtain a reference to it. That is why the result is exact. If the counter were a field of a shared object, the threads would interrupt each other, and the sum would come out different every time. This phenomenon is called a race condition, and a whole chapter is devoted to it.

Note the boundary: it is the *variable* that is protected, not the object behind a reference. If a local variable refers to an array that another thread can also reach, there is no protection at all.

:::quiz
Two threads call a method at the same time. Which of its variables is guaranteed to be safe?
- [x] `int total = 0;`, declared in the body of the method
- [ ] `static int total`, a static field of the same class
- [ ] The elements of an array passed to both threads as a parameter
- [ ] The fields of an object `config`, the reference to which is in a local variable
! A local variable of a primitive type lives in a frame, and different threads have different frames. A static field is one for all. In the last two cases only the reference is private, while the array or the object on the heap is shared.
:::

## How much room each one has

The stack is small, typically about a megabyte per thread, and is set with the `-Xss` option. The heap is large, from hundreds of megabytes to terabytes, with the limit set by `-Xmx`. Exhausting the first gives a `StackOverflowError`, exhausting the second an `OutOfMemoryError`. Their causes are opposite: in the first case the culprit is the depth of calls, in the second the number of objects being kept, so you have to look in different places too.

:::exercise A stack machine
Write a tiny JVM. The method `run(program, locals)` executes a list of instructions and returns the result. The instructions are:

- `const N`: push the number `N` onto the operand stack;
- `load I`: push the value of variable number `I`;
- `store I`: pop the top into variable number `I`;
- `add`, `sub`, `mul`: pop two numbers and push the result; for `sub`, subtract the upper from the lower;
- `return`: return the top.

The operand stack is already set up: the array `stack` and the number of places taken, `size`.

@hint Push: `stack[size++] = value;`. Pop: `stack[--size]`.
@hint For `add`, first pop the right-hand number (it is on top), then the left-hand one.
@hint The number after the space is `Integer.parseInt(parts[1])`, where `parts = op.split(" ")`.

```java starter
public class Main {
    static int run(String[] program, int[] locals) {
        int[] stack = new int[16];
        int size = 0;
        for (String op : program) {
            String[] parts = op.split(" ");
            switch (parts[0]) {
                case "const" -> stack[size++] = Integer.parseInt(parts[1]);
                // TODO: load, store, add, sub, mul
                case "return" -> { return stack[--size]; }
            }
        }
        return 0;
    }

    public static void main(String[] args) {
        String[] f = {"load 0", "load 1", "add", "store 2",
                "load 2", "const 2", "mul", "return"};
        System.out.println(run(f, new int[]{3, 4, 0}));

        String[] g = {"const 10", "load 0", "sub", "return"};
        System.out.println(run(g, new int[]{3}));
    }
}
```
```java solution
public class Main {
    static int run(String[] program, int[] locals) {
        int[] stack = new int[16];
        int size = 0;
        for (String op : program) {
            String[] parts = op.split(" ");
            switch (parts[0]) {
                case "const" -> stack[size++] = Integer.parseInt(parts[1]);
                case "load" -> stack[size++] = locals[Integer.parseInt(parts[1])];
                case "store" -> locals[Integer.parseInt(parts[1])] = stack[--size];
                case "add", "sub", "mul" -> {
                    int right = stack[--size];
                    int left = stack[--size];
                    stack[size++] = switch (parts[0]) {
                        case "add" -> left + right;
                        case "sub" -> left - right;
                        default -> left * right;
                    };
                }
                case "return" -> { return stack[--size]; }
            }
        }
        return 0;
    }

    public static void main(String[] args) {
        String[] f = {"load 0", "load 1", "add", "store 2",
                "load 2", "const 2", "mul", "return"};
        System.out.println(run(f, new int[]{3, 4, 0}));

        String[] g = {"const 10", "load 0", "sub", "return"};
        System.out.println(run(g, new int[]{3}));
    }
}
```
```output
14
7
```
:::

## Summary

- A method's frame holds its local variables and the operand stack, and it disappears when the method finishes.
- Objects and arrays, together with their fields and elements, live on the heap as long as at least one chain of references leads to them.
- The garbage collector removes what is unreachable, not what is unneeded. A forgotten reference keeps an object alive.
- Escape analysis lets HotSpot avoid creating objects that never leave a method.
- Every thread has its own stack, so local variables are safe. Objects on the heap are shared, and you have to take care of them.

Now we have strings, arrays, methods and recursion, and we know how they lie in memory. It is time to make something real out of it all: a program that understands the expression `2 * (3 + 4) - 5`.
