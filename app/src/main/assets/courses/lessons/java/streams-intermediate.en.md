# Intermediate operations

Some classmates have made lists of their favourite films. Each sent their own, and now we have a list of lists. We need a single list without repeats, sorted, the first five titles. Let us try `map`:

```java run
List<List<String>> lists = List.of(
        List.of("Pamfir", "Atlantis"),
        List.of("Earth", "Pamfir"),
        List.of());

System.out.println(lists.stream().map(l -> l.stream()).count());
System.out.println(lists.stream()
        .flatMap(l -> l.stream())
        .distinct()
        .sorted()
        .limit(5)
        .toList());
```
```output
3
[Atlantis, Earth, Pamfir]
```

With `map` we got *three* elements, each of them a stream itself. With `flatMap` we got films. In this lesson we will go through the whole set of intermediate operations. But learning them as a list is dull, and there is no need to. It is more useful to sort them by a single question: **what does the operation have to remember** in order to do its job?

## Those that remember nothing

`filter`, `map`, `flatMap`, `mapMulti` and `peek` look at one element and decide its fate at once. They do not remember previous elements and do not wait for the next ones. Such operations are called **stateless**.

You already know `filter` and `map`: the first selects, the second transforms one into one. Now for unfolding.

### flatMap: one into many

`flatMap` takes a function that returns a *whole stream* for every element, and pours all those streams into one:

```text
map       [a b] ─► ⟨a b⟩
          [c]   ─► ⟨c⟩        three streams
          [ ]   ─► ⟨ ⟩

flatMap   [a b] ─► a b ┐
          [c]   ─► c   ├─► a b c    one stream
          [ ]   ─►     ┘
```

For an empty list there is simply no result, it quietly disappears. So `flatMap` is good for selecting and unfolding at the same time. Remember `Optional.flatMap`? The idea is the same: the function returns a wrapper, and we do not want an outer wrapper on top of it.

A common use is splitting lines into words:

```java run
List<String> poem = List.of(
        "the river moans", "wide and wild", "");

System.out.println(poem.stream()
        .flatMap(line -> Stream.of(line.split(" ")))
        .filter(word -> !word.isEmpty())
        .map(word -> word.length())
        .toList());
```
```output
[3, 5, 5, 4, 3, 4]
```

And what is the `filter` for? Because `"".split(" ")` returns not an empty array but an array with one empty string. A trifle that trips everyone up.

### mapMulti: when a stream is too much

Creating a new stream for every element is a luxury if it holds no elements or just one. Then `mapMulti`, from Java 16, is more convenient. It gives you a "hatch" into which you can throw as many results as you like:

```java run
List<Object> mixed = List.of(1, "two", 3, 4.5, "five");

List<Integer> numbers = mixed.stream()
        .<Integer>mapMulti((item, out) -> {
            if (item instanceof Integer n) {
                out.accept(n);
                out.accept(-n);
            }
        })
        .toList();
System.out.println(numbers);
```
```output
[1, -1, 3, -3]
```

Here we have selection, a type conversion and multiplication in one step, with no intermediate streams. The hint `<Integer>` before the name is needed because the compiler cannot infer the result type from the body of the lambda. For ordinary cases `flatMap` is clearer, so keep `mapMulti` in reserve.

> [!NOTE]
> The `Optional` box can also become a stream of zero or one element: since Java 9 it has a `stream()` method. So `ids.stream().map(this::find).flatMap(Optional::stream)` keeps only what was found, without a single `isPresent`. And if the standard operations are not enough, since Java 24 you can write an intermediate one of your own: that is `gather` with a `Gatherer` (JEP 485). Java 21 does not have them yet.

## Those that count or remember a little

`limit(n)` keeps only the first n elements and stops the pipeline. `skip(n)` throws away the first n. A counter is enough for them:

```java run
List<Integer> data = List.of(10, 20, 30, 40, 50, 60, 70);

int page = 1;
int size = 3;
System.out.println(data.stream()
        .skip((long) page * size)
        .limit(size)
        .toList());
```
```output
[40, 50, 60]
```

The second page (numbered from zero), three entries. The order matters: `limit(3).skip(3)` would give nothing.

Their relatives `takeWhile` and `dropWhile` (since Java 9) do not count items but wait for a condition to break. And here a misunderstanding lies in wait: `takeWhile` is **not** `filter`.

```java run
List<Integer> temps = List.of(-5, -2, 0, 3, -1, 7);

System.out.println(temps.stream().filter(t -> t < 1).toList());
System.out.println(temps.stream().takeWhile(t -> t < 1).toList());
System.out.println(temps.stream().dropWhile(t -> t < 1).toList());
```
```output
[-5, -2, 0, -1]
[-5, -2, 0]
[3, -1, 7]
```

`filter` checked everyone and found the −1 after the thaw. `takeWhile` stopped for good at the 3. `dropWhile` did the opposite: it threw elements away while it was cold, and after the first "warm" one let everything through without checking, which is why −1 stayed. On sorted data `takeWhile` is an excellent replacement for `filter`: there is no point in looking further, and it does not look.

:::quiz
What does `Stream.of(2, 4, 5, 6, 8).takeWhile(n -> n % 2 == 0).toList()` give?
- [x] `[2, 4]`
- [ ] `[2, 4, 6, 8]`
- [ ] `[5, 6, 8]`
- [ ] `[]`
! At the 5 the condition failed for the first time, and the pipeline stopped, even though there are more even numbers further on. `filter` would give all the even ones, and `dropWhile` would give `[5, 6, 8]`.
:::

## Those that remember everything

`distinct` has to remember what it has already seen, otherwise it would not recognise a repeat. It has a set inside, so the same rules apply as in `HashSet`: the elements need correct `equals` and `hashCode`. At least it lets first occurrences through straight away.

`sorted` is more demanding still. Think about it: when can it hand over its first element? Only after it has seen the **last** one, because that may turn out to be the smallest. It is a real dam in the middle of the stream:

```java run
List<String> result = Stream.of("c", "a", "b")
        .peek(s -> System.out.println("before sorted: " + s))
        .sorted()
        .peek(s -> System.out.println("after sorted:  " + s))
        .limit(2)
        .toList();
System.out.println(result);
```
```output
before sorted: c
before sorted: a
before sorted: b
after sorted:  a
after sorted:  b
[a, b]
```

The elements no longer travel one by one from start to finish: `sorted` gathered them all, put them in order and only then let them go on. Incidentally, `limit(2)` saved us from a third "after", but not from a single "before".

Operations with a memory are called **stateful**:

| Operation | What it remembers | Can pass on at once |
|---|---|---|
| `filter`, `map`, `flatMap`, `mapMulti`, `peek` | nothing | yes |
| `limit`, `skip`, `takeWhile`, `dropWhile` | a counter or a flag | yes |
| `distinct` | the set of those seen | yes |
| `sorted` | all the elements | no |

`sorted()` without arguments requires the elements to implement `Comparable`, otherwise you get a `ClassCastException` at run time. With an argument it takes any `Comparator`, and everything you know from the lesson on comparison applies here: `sorted(Comparator.comparing(Book::year).reversed())`.

## Infinite sources

A stream is not obliged to have an end. `Stream.iterate` starts from a first value and keeps applying a function to the previous one. `Stream.generate` simply calls a `Supplier` over and over again:

```java run
System.out.println(Stream.iterate(1, x -> x * 2)
        .limit(10)
        .toList());

System.out.println(Stream.iterate(27, n -> n != 1,
                n -> n % 2 == 0 ? n / 2 : 3 * n + 1)
        .count());

System.out.println(Stream.generate(() -> "la")
        .limit(3)
        .collect(Collectors.joining("-")));
```
```output
[1, 2, 4, 8, 16, 32, 64, 128, 256, 512]
111
la-la-la
```

The first line shows powers of two. Infinity is perfectly safe here, because thanks to laziness only the ten values `limit` asked for are computed.

The second example uses `iterate` with three arguments (Java 9), which really is a `for` written differently: the start, the condition for continuing, the step. The sequence is known from the Collatz conjecture: divide an even number by two, multiply an odd one by three and add one. For 27 it takes as many as 111 steps to get down to one. Whether all numbers get there, mathematicians have not proved to this day.

> [!WARNING]
> An infinite source combined with an operation that waits for the end will never finish. `Stream.iterate(1, x -> x + 1).sorted().limit(5)` will pile numbers up in memory until an `OutOfMemoryError` strikes. And `Stream.iterate(1, x -> (x + 1) % 5).distinct().limit(10)` will simply spin forever: there are only five different values, and `limit` will never see a tenth. Put `limit` *before* the dam.

:::quiz
Which of these pipelines will finish?
- [ ] `Stream.iterate(1, x -> x + 1).sorted().findFirst()`
- [ ] `Stream.iterate(1, x -> x + 1).filter(x -> x < 5).toList()`
- [ ] `Stream.generate(() -> 7).distinct().limit(2).toList()`
- [x] `Stream.iterate(1, x -> x + 1).takeWhile(x -> x < 5).toList()`
! `takeWhile` itself stops the source at 5. `sorted` waits for an end that does not exist. After 4, `filter` will go on through the numbers endlessly: it only selects and cannot stop the source. `distinct` will let one 7 through, and a second different value will never appear.
:::

## The order of operations is performance

Let us count how much work the same pipeline does if we rearrange its lines:

```java run
import java.util.*;
import java.util.stream.*;

public class Main {
    static int calls = 0;

    static String heavy(String s) {
        calls++;
        return s.toUpperCase(Locale.ROOT);
    }

    public static void main(String[] args) {
        List<String> words = IntStream.range(0, 1000)
                .mapToObj(i -> "word" + i)
                .toList();

        List<String> a = words.stream()
                .map(Main::heavy)
                .filter(s -> s.endsWith("7"))
                .limit(5)
                .toList();
        System.out.println(a.size() + " results, calls: " + calls);

        calls = 0;
        List<String> b = words.stream()
                .filter(s -> s.endsWith("7"))
                .limit(5)
                .map(Main::heavy)
                .toList();
        System.out.println(b.size() + " results, calls: " + calls);
        System.out.println(a.equals(b));
    }
}
```
```output
5 results, calls: 48
5 results, calls: 5
true
```

The result is the same, and there is almost ten times less work. (Why 48 and not 1000? Laziness: the fifth word ending in seven is number 47, and the pipeline went no further.)

The general rule is **reduce first, work later**. Cheap filters at the beginning, expensive transformations closer to the end. The same with `sorted`: sorting a hundred selected elements is easier than sorting a million of which a hundred will be left.

But not everything can be rearranged. `filter(…).limit(5)` is "the first five suitable ones", while `limit(5).filter(…)` is "the suitable ones among the first five". These are different questions with different answers. The library never rearranges anything by itself: it does not know whether the meaning would survive. That is your job.

> [!TIP]
> If `sorted` stands right before `findFirst`, what you need is not sorting but `min` or `max`. They go through the data once and remember only the current leader. They are covered in the next lesson.

> [!DEEP]
> A stream carries flags along with it: whether the size is known, whether the elements are sorted, whether they are all distinct, whether the order matters. A stream from a `TreeSet` with natural ordering is already "sorted", so `sorted()` after it does nothing. `HashSet.stream()` is already "without repeats", and `distinct()` becomes free. `map`, on the other hand, clears these two flags, because after a transformation nothing can be guaranteed.

:::exercise A tag cloud
Blog posts have tags written as one comma-separated string, sometimes with spaces and empty places. In one pipeline, get a list of the first **four** distinct tags:

1. split each string at the commas and pour everything into one stream;
2. remove the spaces at both ends and convert to lower case (`Locale.ROOT`);
3. drop the empty ones;
4. remove the repeats;
5. sort by length first and, for equal lengths, alphabetically;
6. keep four and print the list with a single `println`.

@hint `flatMap(line -> Stream.of(line.split(",")))`
@hint The comparison: `Comparator.comparingInt(String::length).thenComparing(Comparator.naturalOrder())`.
@hint Convert to lower case *before* `distinct`, otherwise `Java` and `java` will count as different.

```java starter
import java.util.*;
import java.util.stream.*;

public class Main {
    public static void main(String[] args) {
        List<String> posts = List.of(
                "Java, android , code",
                "java,,Kotlin",
                " Code, UI, Android");

        List<String> tags = posts.stream()
                .limit(4)          // TODO
                .toList();
        System.out.println(tags);
    }
}
```
```java solution
import java.util.*;
import java.util.stream.*;

public class Main {
    public static void main(String[] args) {
        List<String> posts = List.of(
                "Java, android , code",
                "java,,Kotlin",
                " Code, UI, Android");

        List<String> tags = posts.stream()
                .flatMap(line -> Stream.of(line.split(",")))
                .map(tag -> tag.strip().toLowerCase(Locale.ROOT))
                .filter(tag -> !tag.isEmpty())
                .distinct()
                .sorted(Comparator.comparingInt(String::length)
                        .thenComparing(Comparator.naturalOrder()))
                .limit(4)
                .toList();
        System.out.println(tags);
    }
}
```
```output
[ui, code, java, kotlin]
```
:::

## Summary

- Stateless operations (`filter`, `map`, `flatMap`, `mapMulti`) let elements through one by one. Stateful ones have to remember something, and `sorted` has to remember everything.
- `flatMap` turns one element into zero, one or many and pours the results into one stream.
- `takeWhile` and `dropWhile` react to the first time the condition fails, `filter` checks everyone.
- `iterate` and `generate` may be infinite if something further on stops the pipeline: `limit`, `takeWhile`, `findFirst`.
- Select first, transform later. The order of operations changes the amount of work, and sometimes the meaning too.

We can now build any pipeline we like. Next let us look at its end: how to get one element out of a thousand, and what associativity from school has to do with it.
