# JIT: how code gets fast

How long does it take to compute five million square roots? Let us get out a stopwatch. The left column simply calls the method, the right one also adds up the results:

```java run jvm
public class Main {
    static double distance(double x, double y) {
        return Math.sqrt(x * x + y * y);
    }

    static double sink;

    static long careless(int n) {
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            distance(i, i + 1);          // nobody needs the result
        }
        return (System.nanoTime() - start) / 1000;
    }

    static long careful(int n) {
        long start = System.nanoTime();
        double sum = 0;
        for (int i = 0; i < n; i++) sum += distance(i, i + 1);
        sink = sum;
        return (System.nanoTime() - start) / 1000;
    }

    public static void main(String[] args) {
        for (int round = 1; round <= 5; round++) {
            System.out.println("round " + round + ": "
                    + careless(5_000_000) + " µs | "
                    + careful(5_000_000) + " µs");
        }
    }
}
```
```output any
round 1: 2071 µs | 7920 µs
round 2: 561 µs | 6572 µs
round 3: 0 µs | 5097 µs
round 4: 0 µs | 5161 µs
round 5: 0 µs | 5127 µs
```

The right column behaves decently: the first round is slower, then it levels out. The left one has got down to zero. Five million roots in zero microseconds. The processor did not become faster than light. The JIT compiler simply worked out that nobody needs the result, and threw away the whole loop.

This program contains both themes of today's lesson. The first: the JIT does far more with your code than translate it literally. The second: because of that, measuring the speed of Java with a stopwatch is almost useless unless you know what goes on behind the scenes.

## Five tiers of acceleration

At the very start of the course we found out that the JVM first interprets bytecode, counts calls and compiles only the hot spots. Now let us look inside the gearbox. HotSpot has two compilers, and they divide the work into tiers:

| Tier | Who executes | Character |
|---|---|---|
| 0 | the interpreter | starts instantly, tens of times slower |
| 1–2 | C1, without full statistics | compiles quickly, optimises moderately |
| 3 | C1 collecting statistics | the same, but counts branches and types |
| 4 | C2 | takes long to compile, produces the fastest code |

The usual route of a method is 0 → 3 → 4. After roughly 200 calls C1 takes an interest in it, after several thousand, C2. Loop iterations count too: if a method was called *once* but has a million iterations inside, waiting for a second call is pointless. Then the JVM swaps the code right in the middle of the loop. This is **OSR**, on-stack replacement.

What is the third tier for, when it is slower than the second? For the sake of **statistics** (the profile). Tier 3 code takes notes: this branch was taken 0 times out of 5000; what arrived here was always a `Square`. C2 looks at these notes and optimises for what *actually happens*, not for what is possible in theory. This is where the JIT gains an advantage over a compiler that works ahead of time and has seen nothing.

The option `-XX:+PrintCompilation` shows it all live. The `%` sign marks OSR:

```text
ms  number  tier    method
20   22 %     3     Main::sum @ 11 (42 bytes)
20   23       3     Main::sum (42 bytes)
20   24 %     4     Main::sum @ 11 (42 bytes)
23   25       4     Main::sum (42 bytes)
25   23       3     Main::sum (42 bytes)  made not entrant
```

The last line says that the tier 3 version has been retired: a better one has appeared.

## C2's arsenal

### Inlining, the mother of all optimisations

**Inlining** puts the body of a method in place of the call. The saving on the call itself is small. What matters is that afterwards the compiler sees *both* pieces together and can simplify them as one whole:

```java
class Point {
    private final int x;
    int getX() { return x; }
}

int sum = a.getX() + b.getX();   // what you wrote
int sum = a.x + b.x;             // what really runs
```

This is why getters in Java are free. HotSpot almost always inlines small methods (up to 35 bytes of bytecode), and hot ones up to 325 bytes. Hence a useful piece of advice: small methods are quicker not only for the reader but for the compiler too. An 800-line method will not be inlined anywhere, and a method larger than 8000 bytes of bytecode will by default not be compiled at all.

### Devirtualisation

But how do you inline `shape.area()` when the implementation is chosen at run time? C2 looks at the statistics. If this place has always seen a `Square`, it puts in a cheap check and inlines the right body:

```text
if class(shape) == Square           ← one comparison
     total += shape.a * shape.a     ← inlined
else
     fallback: return to the interpreter
```

If two types have turned up, it puts in two checks. And if there are three or more and none of them dominates, it gives up: the call goes through the method table, nothing can be inlined, and the other optimisations fall away too. Such a place is called **megamorphic**. The difference is visible to the naked eye:

```java run jvm
public class Main {
    interface Shape { double area(); }
    record Square(double a) implements Shape {
        public double area() { return a * a; }
    }
    record Circle(double r) implements Shape {
        public double area() { return 3.14 * r * r; }
    }
    record Rect(double a, double b) implements Shape {
        public double area() { return a * b; }
    }
    record Triangle(double a, double h) implements Shape {
        public double area() { return a * h / 2; }
    }

    static double sum(Shape[] shapes) {
        double total = 0;
        for (Shape shape : shapes) total += shape.area();
        return total;
    }

    static long time(Shape[] shapes) {
        double sink = 0;
        for (int i = 0; i < 2000; i++) sink += sum(shapes);
        long start = System.nanoTime();
        for (int i = 0; i < 2000; i++) sink += sum(shapes);
        long micros = (System.nanoTime() - start) / 1000;
        if (sink == 0) System.out.println("never happens");
        return micros;
    }

    public static void main(String[] args) {
        Shape[] squares = new Shape[2000];
        Shape[] mixed = new Shape[2000];
        for (int i = 0; i < 2000; i++) {
            squares[i] = new Square(i);
            mixed[i] = switch (i % 4) {
                case 0 -> new Square(i);
                case 1 -> new Circle(i);
                case 2 -> new Rect(i, 2);
                default -> new Triangle(i, 2);
            };
        }
        System.out.println("squares:       " + time(squares));
        System.out.println("all mixed up:  " + time(mixed));
        System.out.println("squares again: " + time(squares));
    }
}
```
```output any
squares:       3729
all mixed up:  14010
squares again: 13728
```

Look at the third line. The same method and the same array as in the first, yet it took almost four times as long! The code has not changed. What changed is the *history*: the JVM now knows that different shapes arrive in `sum` and will no longer make a trusting version.

Should you avoid polymorphism because of this? No. We are talking about nanoseconds per call, and they matter only in the hottest loops. For measurements, though, the consequence is serious, and we shall come to that.

:::quiz
Why can the JIT inline a call to `list.size()` even though `list` is of type `List` and that interface has countless implementations?
- [ ] The `javac` compiler determined the real type and wrote it into the bytecode
- [ ] All implementations of `size()` have the same machine code
- [x] The statistics show which classes really turn up at this place, and a guard check protects against surprises
- [ ] Interface methods cannot be overridden, so there is nothing to choose
! `javac` records only a call through the interface. At run time the JVM sees that at this point in the program it is almost always, say, an `ArrayList`, and bets on it. Checking the type costs one comparison.
:::

### The other tools

- **Dead code elimination.** You have seen it: the result is not needed, there are no side effects, so there is nothing to compute.
- **Escape analysis.** If an object does not leave the method, it need not be created, and its fields can be kept in registers. We saw this in the lesson on the stack and the heap. Locks on such objects disappear as well, since no other thread will ever see them.
- **Loop unrolling.** Four iterations are written one after another: fewer checks and jumps. And if the processor can handle several numbers with one instruction (on a phone that is NEON), the loop is vectorised too.
- **Bounds check elimination.** In the loop `for (int i = 0; i < a.length; i++)` the index is always within bounds, so checking it at every step is superfluous.

All of this works best when the code is simple. Clever manual "optimisations" often hide a pattern the compiler knows and make the program slower.

## Deoptimisation: permission to be wrong

C2 is constantly placing bets: "this branch will never run", "there is never a `null` here", "this class has no subclasses". What if a bet is lost? Beside every bet stands a guard. It notices the violation, and the JVM restores an interpreter frame at exactly the same point and carries on by the slow road. The old machine code is retired, the statistics are updated, and after a while a new, more cautious version is compiled.

```text
 interpreter ────▶ C1 ──▶ C2, bet: "never null"
      ▲                            │
      │        null arrived        │
      └────── deoptimisation ◀─────┘
```

This never affects the result, only the speed. Let us check: we accustom the JVM to the idea that the string is always there, and then trick it.

```java run jvm
public class Main {
    static int length(String s) {
        if (s == null) return -1;       // does not happen for ages
        return s.length();
    }

    static int twice(int[] data, int index) {
        return data[index] * 2;
    }

    public static void main(String[] args) {
        int[] data = {1, 2, 3};
        long sum = 0;
        for (int i = 0; i < 100_000; i++) {
            sum += length("abc") + twice(data, i % 3);
        }
        System.out.println(sum);

        System.out.println(length(null));
        try {
            twice(data, 3);
        } catch (ArrayIndexOutOfBoundsException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
699998
-1
Index 3 out of bounds for length 3
```

A hundred thousand times the `null` branch lay asleep, but when it was needed it worked flawlessly.

> [!DEEP]
> C2 mostly does not even generate a check for `null` before reading a field. It reads the memory straight away. If the reference is empty, the processor tries to read an address near zero, the operating system sends the process a signal, and the JVM intercepts it and turns it into a `NullPointerException`. In the ordinary case the check costs zero instructions.

:::quiz
C2 compiled the method `parse` on the assumption that the error branch is never taken. A malformed string arrives. What happens?
- [ ] The program crashes with an internal JVM error
- [x] The JVM goes back to the interpreter at the same point, executes the branch, and compiles the method afresh later
- [ ] The branch is skipped, because no machine code exists for it
- [ ] The method starts over from the beginning, this time in the interpreter
! The guard notices that the assumption has failed and hands control to the interpreter with the state preserved. Starting over is not an option: the method may already have changed something. All the program sees is a brief slowdown.
:::

## Why microbenchmarks lie

Suppose you want to find out which is faster, method A or method B. You write a loop, two calls to `nanoTime`, and compare. Let us count how many mistakes you have already made.

1. **There was no warm-up.** The first thousands of iterations were run by the interpreter. That is what you measured.
2. **The result was thrown away.** C2 noticed, and you measured a void, as in the first example.
3. **Constant data.** If the arguments are known in advance, the compiler works out the answer once.
4. **The order matters.** B was measured after A, when the JVM already had a different history of calls. Remember "squares again".
5. **The collector and the neighbours.** A garbage collection may have happened in the middle of the measurement, and the phone may have lowered the processor's frequency because it was overheating.

That is why such measurements are made with **JMH** (Java Microbenchmark Harness), a tool from the developers of the JVM itself. It runs each variant in a separate process, warms up, repeats, computes the margin of error and hides the results from an overly shrewd compiler:

```java
@State(Scope.Benchmark)
@Warmup(iterations = 5) @Measurement(iterations = 10) @Fork(3)
public class TextBench {
    @Param({"10", "1000"}) int size;     // a parameter, not a constant

    @Benchmark
    public String builder() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < size; i++) sb.append(i);
        return sb.toString();            // returned = used
    }
}
```

Yet even an honest microbenchmark answers a narrow question. Making a method twice as fast when it takes half a per cent of the program's time gains you nothing. First you find out where the time really goes, and that is what the next lesson is about.

:::quiz
A colleague measures a sort: `for (…) { long t = nanoTime(); sort(copy); … }`. The first number is 900 µs, the tenth 80 µs. The report says "average 160 µs". What is wrong?
- [ ] `nanoTime` must not be called in a loop
- [ ] The first number is right and the others are distorted by the cache
- [ ] Everything is right, that is what an average is for
- [x] The average mixes warm-up with steady running and describes neither of the two modes
! The first rounds were run by the interpreter and C1, the last ones by optimised code. For a long-running job the steady speed is what matters; for a short utility it is precisely the start. These are two different questions, and they need separate answers.
:::

## Compiling in advance

Warm-up has a price. A server is slow for its first few seconds, and a command-line utility finishes before the JIT has woken up. So there is an opposite approach as well: **AOT**, ahead-of-time compilation.

- **GraalVM Native Image** turns a program into an ordinary executable file. It starts in milliseconds and takes little memory. In return it loses run-time statistics, and it has to be warned in advance about reflection and dynamic class loading.
- The **AOT cache** in HotSpot (since Java 24, project Leyden) saves the already loaded classes after a trial run, and since Java 25 the collected statistics too. The code is still compiled by the JIT, but it does not start from scratch.

**Android** combines both approaches. After installation ART begins with the interpreter and the JIT, noting which methods are hot. At night, while the phone is charging, exactly those methods are compiled ahead of time. That is why after a few days an application often starts noticeably faster than right after installation. To spare the user the wait, a developer can add a ready-made list of hot methods, a **Baseline Profile**, and they will be compiled almost at once. JavaDroid ships such a profile too.

:::exercise The memory of a call site
Model how the JIT remembers the types at one call site. The class `CallSite` receives class names through `see(String type)` and returns the state:

- it has seen one type → `monomorphic`;
- two different ones → `bimorphic`;
- three or more → `megamorphic`.

The method also remembers the state: it never goes back, even if the same type keeps coming from then on. The ready-made `main` prints the state after every call in the form `type: state`.

@hint Keep a `Set<String>` of all the types seen in a field. It will reject repeats by itself.
@hint The state depends only on `types.size()`, so it is convenient to begin with `types.add(type)`.

```java starter
import java.util.HashSet;
import java.util.Set;

public class Main {
    static class CallSite {
        private final Set<String> types = new HashSet<>();

        String see(String type) {
            return "?";     // TODO
        }
    }

    public static void main(String[] args) {
        CallSite site = new CallSite();
        String[] calls = {"Square", "Square", "Circle", "Square",
                "Rect", "Square"};
        for (String type : calls) {
            System.out.println(type + ": " + site.see(type));
        }
    }
}
```
```java solution
import java.util.HashSet;
import java.util.Set;

public class Main {
    static class CallSite {
        private final Set<String> types = new HashSet<>();

        String see(String type) {
            types.add(type);
            return switch (types.size()) {
                case 1 -> "monomorphic";
                case 2 -> "bimorphic";
                default -> "megamorphic";
            };
        }
    }

    public static void main(String[] args) {
        CallSite site = new CallSite();
        String[] calls = {"Square", "Square", "Circle", "Square",
                "Rect", "Square"};
        for (String type : calls) {
            System.out.println(type + ": " + site.see(type));
        }
    }
}
```
```output
Square: monomorphic
Square: monomorphic
Circle: bimorphic
Square: bimorphic
Rect: megamorphic
Square: megamorphic
```
:::

## Summary

- Code travels from the interpreter through C1 to C2, and the statistics from tier 3 tell C2 what to bet on.
- The main optimisation is inlining. Small methods and predictable types give it room.
- Lost bets are undone by deoptimisation. It changes the speed but never the result.
- Home-made microbenchmarks measure the warm-up, a void, or somebody else's call history. For honest measurements there is JMH.
- AOT sacrifices statistics for an instant start, and Android combines both ways with the help of profiles.

Now you know how the JVM allocates, tidies up and speeds things up. What remains is learning to look inside a real program when it has suddenly started to drag.
