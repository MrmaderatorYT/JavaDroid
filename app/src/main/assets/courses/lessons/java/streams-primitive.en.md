# Primitive streams and statistics

Let us count how many letters there are in a list of words altogether. The first attempt is a natural one:

```java compile-fail
List<String> words = List.of("sea", "river", "hill");
int total = words.stream().map(String::length).sum();
System.out.println(total);
```

`javac`: `cannot find symbol: method sum()`, and it was looking in `Stream<Integer>`. How come a stream of numbers has no sum? But how would it know that it is a stream of *numbers*? There is one `Stream<T>` for all types: it has to work equally well with words, dates and cats. Nobody can say what a sum of cats is, so the general `Stream` has no such method.

That is why three specialised relatives live alongside `Stream<T>`: `IntStream`, `LongStream` and `DoubleStream`. They know there are numbers inside, and can do what numbers should be able to do:

```java run
List<String> words = List.of("sea", "river", "hill");

System.out.println(words.stream().mapToInt(String::length).sum());
System.out.println(words.stream().mapToInt(String::length).max());
System.out.println(words.stream().mapToInt(String::length).average());
```
```output
12
OptionalInt[5]
OptionalDouble[4.0]
```

The crossing is made by `mapToInt`: the same `map`, except that its function returns an `int` and the result is an `IntStream`. The sum of an empty stream is zero, while for the maximum and the average emptiness has no answer, hence `OptionalInt` and `OptionalDouble`.

## Not just convenience: the price of boxing

The methods `sum` and `average` could somehow have been bolted onto the general stream. The main reason for separate classes is different. Remember that a type argument can only be a reference type, so in a `Stream<Integer>` every number is wrapped in an object.

```text
int[] {1, 2, 3}          Integer[] {1, 2, 3}

┌───┬───┬───┐            ┌───┬───┬───┐
│ 1 │ 2 │ 3 │            │ ● │ ● │ ● │
└───┴───┴───┘            └─┼─┴─┼─┴─┼─┘
 4 bytes each              ▼   ▼   ▼
                         ┌───┐┌───┐┌───┐
                         │ 1 ││ 2 ││ 3 │  objects,
                         └───┘└───┘└───┘  16 bytes each
```

On 64-bit HotSpot an `Integer` object takes 16 bytes, plus 4 more for the reference to it. Five times more than a bare `int`. The road to the number can be more expensive still: a processor loves data that lies side by side, and for objects it has to jump around memory.

Let us compare in practice. Both pipelines add up the same numbers from the same source, but the first boxes each one into a `Long` along the way; that is what the method `boxed()` does:

```java run
import java.util.stream.*;

public class Main {
    static final int N = 1_000_000;

    static long boxed() {
        return LongStream.rangeClosed(1, N)
                .boxed()
                .reduce(0L, Long::sum);
    }

    static long primitive() {
        return LongStream.rangeClosed(1, N).sum();
    }

    public static void main(String[] args) {
        for (int round = 1; round <= 3; round++) {
            long t0 = System.nanoTime();
            long a = boxed();
            long t1 = System.nanoTime();
            long b = primitive();
            long t2 = System.nanoTime();
            System.out.println("round " + round
                    + ": objects " + (t1 - t0) / 1_000 + " µs"
                    + ", primitives " + (t2 - t1) / 1_000 + " µs"
                    + ", equal: " + (a == b));
        }
    }
}
```
```output any
round 1: objects 14093 µs, primitives 5412 µs, equal: true
round 2: objects 20299 µs, primitives 381 µs, equal: true
round 3: objects 7099 µs, primitives 406 µs, equal: true
```

Your figures will be different, and you should not trust them too much: an honest measurement needs a separate tool, which we will talk about in the chapter on the JIT. But the order of magnitude is telling. For a list of twenty elements nobody will notice, while for the pixels of a photo or the samples of a sound the difference decides everything.

## Ranges instead of a counter

`IntStream.range(a, b)` gives the numbers from `a` to `b - 1`, and `rangeClosed(a, b)` includes `b`. It is the same `for`, only as the source of a pipeline:

```java run
System.out.println(IntStream.range(0, 5).sum());
System.out.println(IntStream.rangeClosed(1, 5)
        .map(n -> n * n)
        .filter(n -> n % 2 == 1)
        .sum());

List<String> names = List.of("Ania", "Bohdan", "Vira");
IntStream.range(0, names.size())
        .mapToObj(i -> (i + 1) + ". " + names.get(i))
        .forEach(System.out::println);
```
```output
10
35
1. Ania
2. Bohdan
3. Vira
```

The last example answers a common question, "how do I get the index in a stream?". You cannot: an element does not know its number. But you can make a stream of *numbers* and fetch the element by number. For an `ArrayList` and arrays that is cheap. For a `LinkedList` every `get(i)` walks from one end, and the work becomes quadratic.

## Bridges between the worlds

The names tell you where each bridge leads:

| From | Method | To |
|---|---|---|
| `Stream<T>` | `mapToInt`, `mapToLong`, `mapToDouble` | primitive |
| `IntStream` | `mapToObj(f)` | `Stream<U>` |
| `IntStream` | `boxed()` | `Stream<Integer>` |
| `IntStream` | `asLongStream()`, `asDoubleStream()` | a wider type |
| `IntStream` | `toArray()` | `int[]` |

Why go back to the boxed world? Because primitive streams are poorer. They have no `collect` that takes a collector, and `sorted()` does not accept a comparator. Try it:

```java compile-fail
List<Integer> list = IntStream.range(0, 3).collect(Collectors.toList());
```

`javac` complains that the `collect` method of `IntStream` expects three arguments: `Collectors` are designed for objects. The right way is `IntStream.range(0, 3).boxed().toList()`.

It is the same with sorting in descending order: `boxed().sorted(Comparator.reverseOrder())`. A comparator compares objects, and for bare `int`s there simply is none.

> [!WARNING]
> In an `IntStream` the method `map` returns an `int`, and only an `int`. The line `IntStream.range(1, 4).map(n -> "#" + n)` does not compile, and the fix, `mapToObj`, is easy to forget. If the compiler says `bad return type in lambda expression` about a perfectly sensible lambda, look for the cause here.

:::quiz
You have `int[] scores`. How do you get a `List<Integer>` of the scores sorted in descending order?
- [ ] `Arrays.stream(scores).sorted(Comparator.reverseOrder()).toList()`
- [x] `Arrays.stream(scores).boxed().sorted(Comparator.reverseOrder()).toList()`
- [ ] `Arrays.stream(scores).sorted().boxed().toList()`
- [ ] `List.of(scores).stream().sorted(Comparator.reverseOrder()).toList()`
! `Arrays.stream(int[])` gives an `IntStream`, whose `sorted` does not accept a comparator, so `boxed()` comes first. The third option compiles, but the order will be ascending. And `List.of(scores)` is a list with one element, the array itself.
:::

## All the statistics in one pass

Count, sum, minimum, maximum and average are five questions, and a stream can be used only once. Instead of five passes there is `summaryStatistics`:

```java run
int[] steps = {8200, 4100, 12050, 9700, 6300};
IntSummaryStatistics stats = Arrays.stream(steps).summaryStatistics();

System.out.println("days:    " + stats.getCount());
System.out.println("total:   " + stats.getSum());
System.out.println("minimum: " + stats.getMin());
System.out.println("maximum: " + stats.getMax());
System.out.println("average: " + stats.getAverage());

IntSummaryStatistics empty = IntStream.empty().summaryStatistics();
System.out.println(empty.getMin() == Integer.MAX_VALUE);
System.out.println(empty.getAverage());
```
```output
days:    5
total:   40350
minimum: 4100
maximum: 12050
average: 8070.0
true
0.0
```

Look at the last lines. There is *no* `Optional` here: the minimum of an empty set is `Integer.MAX_VALUE`, the initial value with which nothing was ever compared. Before showing such statistics to a person, check that `getCount() > 0`. Otherwise a user without a single walk will see a record minimum of 2,147,483,647 steps.

For lists of objects there are matching collectors: `Collectors.summarizingInt(Sale::amount)`. You can put them inside `groupingBy` and get full statistics for each group.

## Where a sum lies

### Integers: silent overflow

`IntStream.sum()` returns an `int`. You already know how that can end:

```java run
System.out.println(IntStream.of(2_000_000_000, 2_000_000_000).sum());
System.out.println(IntStream.of(2_000_000_000, 2_000_000_000)
        .asLongStream().sum());
System.out.println(IntStream.of(2_000_000_000, 2_000_000_000)
        .average().getAsDouble());
```
```output
-294967296
4000000000
2.0E9
```

The overflow is silent, just as with an ordinary `+`. Switch to `long` **before** adding: `asLongStream()` or `mapToLong`. Interestingly, `average()` and `summaryStatistics()` do not go wrong, because they accumulate the sum in a `long`.

### Fractions: better than a loop

With `double` it is the other way round. Recall the lesson on IEEE 754: ten times 0.1 does not give exactly one.

```java run
double[] tenths = new double[10];
Arrays.fill(tenths, 0.1);

double loop = 0;
for (double d : tenths) loop += d;

System.out.println(loop);
System.out.println(Arrays.stream(tenths).sum());
System.out.println(Arrays.stream(tenths).reduce(0, Double::sum));
```
```output
0.9999999999999999
1.0
0.9999999999999999
```

The loop and `reduce` accumulated an error, and `sum()` did not! It does not simply add. Inside is **compensated summation**: next to the sum it keeps a second variable that remembers how much the last rounding lost or added, and the next term is immediately corrected by that amount. A similar algorithm was described in 1965 by William Kahan, the same person who stands behind IEEE 754.

```text
plain sum:      s = s + x          the tail is lost

compensated:    y = x - c          correct the term
(c = 0 first)   t = s + y          rounded here again
                c = (t - s) - y    here it is, the new tail
                s = t
```

In the line for `c`, algebra would say that `(t - s) - y` equals zero. For `double` it does not, and that very difference is the error of the addition.

This adds a lot of precision but works no miracles: each separate 0.1 is still inexact. For money you still need `BigDecimal` or whole cents.

> [!DEEP]
> The documentation of `DoubleStream.sum()` warns honestly: the exact algorithm is not specified, and the result may depend on the order of the terms, because adding `double`s is not associative. In practice this means that a sequential and a parallel stream are allowed to differ in the last digits. If you need bit-for-bit reproducibility, compute in a loop or in `BigDecimal`.

:::quiz
Why is `mapToInt(Order::cents).sum()` dangerous for the yearly report of a large shop?
- [ ] `sum` returns an `OptionalInt`, and an empty year will break the program
- [ ] There will not be enough memory, because every number is boxed
- [x] The sum in cents may exceed 2,147,483,647 and silently become negative
- [ ] The result will be inexact, because it is computed in `double` inside
! 2,147,483,647 cents is only about 21.5 million dollars. `mapToLong` will help. `sum` returns an ordinary `int`, there is no boxing in an `IntStream`, and integers are added as integers.
:::

## The characters of a string

A string has a method `chars()`, and it returns… an `IntStream`. The library has no separate stream for `char`: three primitive ones were considered enough. Hence the classic surprise:

```java run
"Hey".chars().forEach(System.out::println);

System.out.println("Hey".chars()
        .mapToObj(c -> (char) c)
        .toList());

System.out.println("banana".chars().filter(c -> c == 'n').count());
System.out.println("7 pairs of 2".chars()
        .filter(Character::isDigit)
        .map(c -> c - '0')
        .sum());
```
```output
72
101
121
[H, e, y]
2
9
```

Codes are printed, because `println(int)` has no idea that this is a letter. To get characters, convert them explicitly: `mapToObj(c -> (char) c)`. For counting, codes are even convenient, and you can compare them with `'n'` directly.

> [!NOTE]
> `chars()` gives UTF-16 code units, so a smiley that takes up two of them falls apart into halves. If such characters are possible in the text, use `codePoints()` and assemble the string back with `Character.toString(codePoint)`.

:::exercise Heart rate
A fitness band has sent pulse readings. Zero means the sensor did not work, and such readings have to be discarded. Write a method `report(int[] pulse)` that prints:

1. `readings: N`, how many good ones there are;
2. `from A to B`, the smallest and the largest;
3. `average: X`, the average *with the fractional part dropped*;
4. `peaks: [...]`, a list of the positions (indices in the original array) where the pulse is greater than 100.

If there are no good readings, only `no data` is printed.

@hint `Arrays.stream(pulse).filter(p -> p > 0).summaryStatistics()` gives the first three answers.
@hint `(int) stats.getAverage()` drops the fractional part.
@hint The indices: `IntStream.range(0, pulse.length).filter(i -> pulse[i] > 100).boxed().toList()`.

```java starter
import java.util.*;
import java.util.stream.*;

public class Main {
    static void report(int[] pulse) {
        System.out.println("no data");   // TODO
    }

    public static void main(String[] args) {
        report(new int[] {72, 0, 110, 97, 0, 131});
        report(new int[] {0, 0});
    }
}
```
```java solution
import java.util.*;
import java.util.stream.*;

public class Main {
    static void report(int[] pulse) {
        IntSummaryStatistics stats = Arrays.stream(pulse)
                .filter(p -> p > 0)
                .summaryStatistics();
        if (stats.getCount() == 0) {
            System.out.println("no data");
            return;
        }
        System.out.println("readings: " + stats.getCount());
        System.out.println("from " + stats.getMin()
                + " to " + stats.getMax());
        System.out.println("average: " + (int) stats.getAverage());
        System.out.println("peaks: " + IntStream.range(0, pulse.length)
                .filter(i -> pulse[i] > 100)
                .boxed()
                .toList());
    }

    public static void main(String[] args) {
        report(new int[] {72, 0, 110, 97, 0, 131});
        report(new int[] {0, 0});
    }
}
```
```output
readings: 4
from 72 to 131
average: 102
peaks: [2, 5]
no data
```
:::

## Summary

- `IntStream`, `LongStream` and `DoubleStream` hold bare numbers without boxing and have `sum`, `average` and `summaryStatistics`.
- `mapToInt` leads to primitives, `boxed` and `mapToObj` lead back to objects.
- `range` replaces a loop counter and lets you work with indices.
- `IntStream.sum()` overflows silently: for large sums switch to `long` in advance.
- `DoubleStream.sum()` compensates for rounding errors, so it can be more precise than a loop.
- `chars()` returns codes, not letters.

Several times now we have said "but in a parallel stream…". It is time to keep that promise: add a single word, put all the processor's cores to work, and find out why that often only makes things worse.
