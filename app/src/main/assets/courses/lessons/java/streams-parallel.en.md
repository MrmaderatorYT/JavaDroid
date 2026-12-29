# Parallel streams

Your phone most likely has eight cores. An ordinary stream keeps one busy while the other seven rest. And the Stream API makes a tempting promise: add one word, and all of them will work.

```java run jvm
import java.util.stream.LongStream;

public class Main {
    static boolean isPrime(long n) {
        if (n < 2) return false;
        for (long d = 2; d * d <= n; d++) {
            if (n % d == 0) return false;
        }
        return true;
    }

    public static void main(String[] args) {
        long one = LongStream.rangeClosed(1, 50_000)
                .filter(Main::isPrime).count();
        long many = LongStream.rangeClosed(1, 50_000)
                .parallel()
                .filter(Main::isPrime).count();
        System.out.println(one + " " + many);
    }
}
```
```output
5133 5133
```

The same result, with the work divided between the cores. Not a single thread created, not a single lock. (For a collection, instead of `stream().parallel()` you can simply write `parallelStream()`.)

Then why do people not add this word to every stream? Because often it gives nothing, not infrequently it slows things down, and sometimes it quietly spoils the result. In this lesson we will find out how it works, and then it will be clear when to use it.

We will need one more word. A **thread** is a separate worker that goes through the code independently of the others; do not mix it up with a stream, which is a flow of data. Several of the coming chapters are devoted to threads; for now imagine workers in one room: together they get more done, but they get in each other's way if they write on the same sheet of paper.

## Cut, compute, combine

A parallel stream works by the ancient recipe of "divide and conquer". The data is cut in half, the halves in half again, until the pieces are small enough. Different threads process the pieces, and the results are combined in pairs:

```text
                [1 … 8]                   cut
              ╱         ╲
         [1 … 4]       [5 … 8]
         ╱    ╲        ╱    ╲
      [1 2]  [3 4]  [5 6]  [7 8]          compute
         3      7     11     15           (different cores)
         ╲    ╱        ╲    ╱
           10            26               combine
              ╲         ╱
                  36
```

The cutting is done by a special object, a **`Spliterator`** (from *split* and *iterator*). Every source has one, and it has a method `trySplit`: "give half of your elements to somebody else". Let us look at it without any parallelism:

```java run
import java.util.*;

public class Main {
    static void split(String name, Collection<Integer> data) {
        Spliterator<Integer> right = data.spliterator();
        Spliterator<Integer> left = right.trySplit();
        System.out.println(name + ": " + left.estimateSize()
                + " + " + right.estimateSize());
    }

    public static void main(String[] args) {
        List<Integer> numbers = new ArrayList<>();
        for (int i = 0; i < 1000; i++) numbers.add(i);

        split("ArrayList ", numbers);
        split("LinkedList", new LinkedList<>(numbers));
    }
}
```
```output
ArrayList : 500 + 500
LinkedList: 1000 + 0
```

Here lies half of the answer to the question "will it be faster". An `ArrayList` splits perfectly and instantly: all it takes is to calculate the middle index. A `LinkedList` does not know its middle, you have to walk to it node by node. So it cuts off pieces of 1024 elements and copies them into an array, and here all the elements fitted into the very first piece. There is nothing to run in parallel.

By how well they split, sources can be ranked like this:

| Source | Splitting |
|---|---|
| `ArrayList`, arrays, `IntStream.range` | excellent |
| `HashSet`, `HashMap`, `TreeMap` | acceptable |
| `LinkedList`, `Stream.iterate`, `BufferedReader.lines()` | poor |

## Who does the work

A stream does not create new threads of its own. There is one pool shared by the whole program, `ForkJoinPool.commonPool()`, which usually has one worker fewer than there are cores. The last worker is the thread that called the terminal operation: it does not sit waiting with folded arms but takes pieces on an equal footing with the others.

```java run jvm
import java.util.Set;
import java.util.concurrent.*;
import java.util.stream.IntStream;

public class Main {
    public static void main(String[] args) {
        System.out.println("cores: "
                + Runtime.getRuntime().availableProcessors());
        System.out.println("in the pool: "
                + ForkJoinPool.commonPool().getParallelism());

        Set<String> workers = ConcurrentHashMap.newKeySet();
        IntStream.range(0, 10_000).parallel()
                .forEach(i -> workers.add(
                        Thread.currentThread().getName()));
        workers.forEach(System.out::println);
    }
}
```
```output any
cores: 8
in the pool: 7
main
ForkJoinPool.commonPool-worker-1
ForkJoinPool.commonPool-worker-2
ForkJoinPool.commonPool-worker-3
```

The key word here is *shared*. If one stream occupies all the workers with something long, such as waiting for a network response, the program's other parallel streams will stand in a queue even though the processor is free. Hence a firm rule: in parallel streams you **compute, you do not wait**. For the network and files there are other tools, which we will reach in the chapter on asynchrony. How the pool itself is built we will see in the lesson on fork/join.

## When it speeds things up

Splitting, handing the pieces over, combining: all of that takes time. Parallelism pays off only if there is considerably more actual work than that. There is a handy estimate: multiply **N**, the number of elements, by **Q**, the cost of processing one. The architects of the library named a product of the order of ten thousand simple operations as a guideline; with less than that it is not worth starting.

- Q is small (adding a number): you need at least tens of thousands of elements, better hundreds of thousands.
- Q is large (decoding a picture): ten or so are enough.

Let us look at both cases:

```java run jvm
import java.util.function.LongSupplier;
import java.util.stream.LongStream;

public class Main {
    static long heavy(long n) {
        long x = n;
        for (int i = 0; i < 2_000; i++) x = x * 31 + i;
        return x;
    }

    static void time(String name, LongSupplier work) {
        for (int i = 0; i < 5; i++) work.getAsLong();   // warm-up
        long start = System.nanoTime();
        long result = work.getAsLong();
        long micros = (System.nanoTime() - start) / 1_000;
        System.out.println(name + micros + " µs (" + result + ")");
    }

    public static void main(String[] args) {
        time("100 additions, sequential: ",
                () -> LongStream.range(0, 100).sum());
        time("100 additions, parallel:   ",
                () -> LongStream.range(0, 100).parallel().sum());
        time("20000 heavy, sequential:   ",
                () -> LongStream.range(0, 20_000)
                        .map(Main::heavy).sum());
        time("20000 heavy, parallel:     ",
                () -> LongStream.range(0, 20_000).parallel()
                        .map(Main::heavy).sum());
    }
}
```
```output any
100 additions, sequential: 5 µs (4950)
100 additions, parallel:   62 µs (4950)
20000 heavy, sequential:   27120 µs (3058955542283053040)
20000 heavy, parallel:     4480 µs (3058955542283053040)
```

On a hundred additions the parallel version lost many times over: organising the work cost more than the work itself. On heavy computations it won several times over. Not eight times, though: some of the time went into splitting and combining, and the cores in a phone are not all alike, some of them are usually slower and more economical.

> [!NOTE]
> Even an ideally written program has a part that cannot be divided: reading the data, putting the answer together. If that takes a tenth of the time, then even on a thousand cores the program will speed up at most tenfold. This is *Amdahl's law*, and it will spoil our mood more than once.

:::quiz
Where does `.parallel()` have the best chance of helping?
- [ ] A list of 100,000 addresses, for each we download a page from the network
- [ ] A `LinkedList` of 5000 numbers, we look for the maximum
- [ ] An array of 200 numbers, we compute the sum of squares
- [x] An array of 100,000 numbers, for each we check by trial division whether it is prime
! The source splits perfectly, there is a lot of work, and all of it is computation. Network requests will wait and block the shared pool. A `LinkedList` splits poorly, and finding a maximum is light work. Two hundred numbers are too few for anything.
:::

## Order

What happens to the order of the elements? It depends on what you ask for:

```java run jvm
import java.util.*;

public class Main {
    public static void main(String[] args) {
        List<Integer> data = List.of(1, 2, 3, 4, 5, 6, 7, 8);

        data.parallelStream().forEach(n -> System.out.print(n + " "));
        System.out.println(" <- forEach");

        data.parallelStream()
                .forEachOrdered(n -> System.out.print(n + " "));
        System.out.println(" <- forEachOrdered");

        System.out.println(data.parallelStream()
                .map(n -> n * 10).toList() + " <- toList");
    }
}
```
```output any
6 5 8 7 3 2 1 4  <- forEach
1 2 3 4 5 6 7 8  <- forEachOrdered
[10, 20, 30, 40, 50, 60, 70, 80] <- toList
```

`forEach` prints as it comes, differently every time. `toList`, on the other hand, always **preserves** the order of the source: the workers compute the pieces at arbitrary times but combine them by position. `joining`, `Collectors.toList` and the lists inside `groupingBy` behave the same way. The intermediate `map` and `filter` do not disturb the order either, and `findFirst` finds precisely the first one. (Of course, the source itself has to have an order: in a `HashSet` there is nothing to preserve.)

Preserving the order is not free. `limit(1000)` in a parallel stream has to work out which elements exactly make up the first thousand, and the threads wait for each other. If the order does not matter, say so: `unordered()` before `limit`, or `findAny` instead of `findFirst`.

## Where it breaks

In the lesson on the pipeline we asked you not to change outside variables from a lambda. Now we will see the price. We count even numbers "the old way", through a one-element array:

```java run jvm
import java.util.stream.IntStream;

public class Main {
    public static void main(String[] args) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            int[] count = {0};
            IntStream.range(0, 200_000).parallel()
                    .filter(n -> n % 2 == 0)
                    .forEach(n -> count[0]++);
            System.out.println("attempt " + attempt + ": " + count[0]);
        }
        System.out.println("correct: " + IntStream.range(0, 200_000)
                .parallel().filter(n -> n % 2 == 0).count());
    }
}
```
```output any
attempt 1: 37514
attempt 2: 41870
attempt 3: 29903
correct: 100000
```

Where did the greater part go? The operator `count[0]++` really consists of three steps: read, add one, write. If two threads have read the same 500, both will write 501, and one increment disappears. This is a **race condition**, to which a whole chapter is devoted later. Notice that the program did not crash. It simply lies, and differently every time.

With `ArrayList::add` it can be even more fun: lost elements, a `null` in the middle of the list, or an `ArrayIndexOutOfBoundsException` from the depths of the library.

The cure is the same as before: change nothing outside, ask the terminal operation for the result. `count()`, `toList()` and `collect(groupingBy(…))` give each thread a container of its own and then combine them honestly. That is exactly what a collector's third function, the `combiner`, is for.

The second trap is familiar too: `reduce` with an operation that is not associative or with an initial value that is not neutral. Remember how "sum from 10" gave extra tens. In a parallel stream these rules stop being theory.

:::quiz
Which of these parallel pipelines always gives the correct result?
- [ ] `words.parallelStream().forEach(w -> list.add(w))`, where `list` is an `ArrayList`
- [x] `words.parallelStream().map(String::length).reduce(0, Integer::sum)`
- [ ] `nums.parallelStream().reduce(0, (a, b) -> a - b)`
- [ ] `nums.parallelStream().reduce(100, Integer::sum)`
! Addition is associative and zero is neutral, so any way of splitting gives the same. The first corrupts a shared list, in the third the result depends on the parentheses, and in the fourth a hundred is added as many times as there are pieces.
:::

## A checklist before you add parallel

1. Is this really the bottleneck? Measure, do not guess.
2. Does the source split well: an array, an `ArrayList`, a range?
3. Is the product N × Q large? Is it computation rather than waiting?
4. Are there no side effects, and is the operation associative?
5. Did it get faster **after** the change? Measure again, on a real device.

If you hesitated over even one item, stay with a sequential stream. On Android the battery joins this list: eight cores at full power heat the phone up. And on a server that handles hundreds of requests at once there are no spare cores anyway.

> [!DEEP]
> `parallel()` and `sequential()` are not steps of the pipeline. They set a flag on the *whole* stream, and the last one wins. The chain `s.parallel().map(f).sequential().filter(g)` will run entirely sequentially, including `map`. You cannot make only the middle parallel.

:::exercise The longest Collatz chain
The Collatz conjecture: halve an even number, multiply an odd one by 3 and add 1, until you reach 1. For which number from 1 to `limit` is the chain the longest?

The method `steps` is already written. Complete `best(int limit)`: it has to compute the steps for every number in parallel and return the string `number (steps: N)`. If several chains are the longest, take the **smallest** number. The result has to be the same however the data is split, so no outside variables.

@hint Turn the stream of numbers into a stream of records: `mapToObj(n -> new Result(n, steps(n)))`.
@hint The maximum by steps, and for equal steps the smaller number: `Comparator.comparingInt(Result::steps).thenComparing(Result::number, Comparator.reverseOrder())`.
@hint `IntStream.rangeClosed(1, limit).parallel().mapToObj(…).max(…).orElseThrow()`

```java starter jvm
import java.util.*;
import java.util.stream.*;

public class Main {
    record Result(int number, int steps) { }

    static int steps(long n) {
        int count = 0;
        while (n != 1) {
            n = n % 2 == 0 ? n / 2 : 3 * n + 1;
            count++;
        }
        return count;
    }

    static String best(int limit) {
        return "1 (steps: 0)";   // TODO
    }

    public static void main(String[] args) {
        System.out.println(best(13));
        System.out.println(best(1_000));
        System.out.println(best(100_000));
    }
}
```
```java solution jvm
import java.util.*;
import java.util.stream.*;

public class Main {
    record Result(int number, int steps) { }

    static int steps(long n) {
        int count = 0;
        while (n != 1) {
            n = n % 2 == 0 ? n / 2 : 3 * n + 1;
            count++;
        }
        return count;
    }

    static String best(int limit) {
        Comparator<Result> order = Comparator
                .comparingInt(Result::steps)
                .thenComparing(Result::number,
                        Comparator.reverseOrder());
        Result top = IntStream.rangeClosed(1, limit)
                .parallel()
                .mapToObj(n -> new Result(n, steps(n)))
                .max(order)
                .orElseThrow();
        return top.number() + " (steps: " + top.steps() + ")";
    }

    public static void main(String[] args) {
        System.out.println(best(13));
        System.out.println(best(1_000));
        System.out.println(best(100_000));
    }
}
```
```output
9 (steps: 19)
871 (steps: 178)
77031 (steps: 350)
```
:::

## Summary

- A parallel stream cuts the data with a `Spliterator`, processes the pieces in the shared `commonPool` and combines the results.
- There is a gain when the source splits well, there is a lot of work (N × Q) and it is computation. Otherwise it will be slower.
- `forEach` does not preserve the order, while `toList` and `joining` do.
- Side effects in lambdas turn into a race, and a non-associative `reduce` into a random number. There will be no error.
- Do not block the shared pool with waiting, and always measure.

That concludes the chapter on streams, and you can now process almost any data in memory. Next we will take on data in which even a simple plus one hides a trick: dates and times.
