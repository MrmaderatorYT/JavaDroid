# Collectors and groupingBy

We have a bookshop's sales: city, genre, amount. The manager asks: "How much did we earn in each city?" With a loop that is a dozen lines: set up a map, for each sale check whether the city is already there, if not put in a zero, take out, add, put back. There is plenty of room for a mistake.

With a stream it is one expression:

```java run
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, String genre, int amount) { }

    static final List<Sale> SALES = List.of(
            new Sale("Kyiv", "fiction", 300),
            new Sale("Lviv", "poetry", 150),
            new Sale("Kyiv", "poetry", 200),
            new Sale("Odesa", "fiction", 400),
            new Sale("Lviv", "fiction", 250));

    public static void main(String[] args) {
        Map<String, Integer> byCity = SALES.stream()
                .collect(Collectors.groupingBy(
                        Sale::city,
                        TreeMap::new,
                        Collectors.summingInt(Sale::amount)));
        System.out.println(byCity);
    }
}
```
```output
{Kyiv=500, Lviv=400, Odesa=400}
```

"Group by city, sum the amounts." The operation `collect` takes one argument, a **collector**, that is, a recipe for accumulating. Ready-made recipes live in the class `Collectors`, and this lesson is about them. The bookshop will stay with us to the end.

## What a collector is

In the lesson on `reduce` we saw that building a list or a string by an "immutable" fold is expensive. A collector does it differently. It knows four things:

1. how to create an empty container (`supplier`);
2. how to add one element to it (`accumulator`);
3. how to combine two containers if several threads were working (`combiner`);
4. how to turn the container into the result at the end (`finisher`).

```text
             supplier        accumulator         finisher
joining():   StringBuilder ─► append, append… ─► toString()
toList():    ArrayList     ─► add, add, add…  ─► (itself)
```

You will rarely have to write these functions yourself. But keeping them in mind makes it easier to understand how collectors nest inside one another.

You have already met the simplest ones:

```java run
List<String> words = List.of("rain", "fog", "rain", "sun");

String joined = words.stream()
        .collect(Collectors.joining(", ", "<", ">"));
TreeSet<String> unique = words.stream()
        .collect(Collectors.toCollection(TreeSet::new));
double average = words.stream()
        .collect(Collectors.averagingInt(String::length));

System.out.println(joined);
System.out.println(unique);
System.out.println(average);
```
```output
<rain, fog, rain, sun>
[fog, rain, sun]
3.5
```

`joining` can take a separator, and also a beginning and an end. It never leaves the extra comma at the end that everyone forgets about in a loop. `toCollection` takes a supplier and collects into any collection you name. (There is also `toSet()`, but the order in an ordinary set is unpredictable, so for demonstration we use `TreeSet`.)

> [!TIP]
> Put the result of `collect` into a variable first and print it afterwards. If you stuff a complicated collector straight into `println(…)`, the compiler has to guess at the same time both the type of the result and which of the ten `println` methods you meant. Often it gives up and produces a page of text about `inference variable R has incompatible bounds`, even though the collector itself is correct.

## toMap: a key, a value and the inevitable duplicate

`toMap` asks for two functions: what to use as the key and what as the value. And sooner or later you will see this:

```java run jvm throws
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, int amount) { }

    public static void main(String[] args) {
        Map<String, Integer> map = Stream.of(
                        new Sale("Kyiv", 300),
                        new Sale("Lviv", 150),
                        new Sale("Kyiv", 200))
                .collect(Collectors.toMap(Sale::city, Sale::amount));
        System.out.println(map);
    }
}
```
```output
Exception in thread "main" java.lang.IllegalStateException: Duplicate key Kyiv (attempted merging values 300 and 200)
	…
	at Main.main(Main.java:12)
```

Two sales in Kyiv, but only one such key in the map. What should be done: keep the first, keep the last, add them up? The library does not guess, it stops. Compare that with `map.put`, which would silently overwrite the old value: an exception is better here, because losing data without warning is worse than crashing.

If you expect duplicates, say how to combine them. That is the third argument, the **merge function**. And with the fourth you can name the map:

```java run
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, int amount) { }

    public static void main(String[] args) {
        List<Sale> sales = List.of(
                new Sale("Odesa", 400),
                new Sale("Kyiv", 300),
                new Sale("Kyiv", 200));

        Map<String, Integer> total = sales.stream()
                .collect(Collectors.toMap(Sale::city, Sale::amount,
                        Integer::sum, TreeMap::new));
        Map<String, Integer> latest = sales.stream()
                .collect(Collectors.toMap(Sale::city, Sale::amount,
                        (old, now) -> now, LinkedHashMap::new));
        System.out.println(total);
        System.out.println(latest);
    }
}
```
```output
{Kyiv=500, Odesa=400}
{Odesa=400, Kyiv=200}
```

`Integer::sum` added them up, `(old, now) -> now` kept the last. `TreeMap` put the keys in order, `LinkedHashMap` preserved the order of appearance. Without the fourth argument you get a `HashMap`, whose order, as you know from the chapter on collections, promises nothing.

> [!WARNING]
> `toMap` does not tolerate `null` among the *values*: it throws a `NullPointerException`, although `HashMap` itself allows such values. The reason is inside: the collector adds entries through methods for which `null` means "there is nothing". Filter the empty values out beforehand.

## groupingBy: sorting into drawers

When *many* elements belong to one key, you need `groupingBy`. In its simplest form it takes only a **classifier**, a function that says which drawer to put an element into:

```java
Map<String, List<Sale>> byGenre =
        SALES.stream().collect(Collectors.groupingBy(Sale::genre));
```

```text
Sale(Kyiv, fiction, 300)──┐      ┌─────────────────────────┐
Sale(Lviv, poetry, 150) ──┤      │ fiction ─► [Kyiv 300,   │
Sale(Kyiv, poetry, 200) ──┼─────►│             Odesa 400,  │
Sale(Odesa, fiction, 400)─┤      │             Lviv 250]   │
Sale(Lviv, fiction, 250)──┘      │ poetry  ─► [Lviv 150,   │
                                 │             Kyiv 200]   │
                                 └─────────────────────────┘
```

But the list of elements is rarely what you need. More often you want something *about* the group: how many there are, what the sum is, what the names are. The naive wish is to go through the map afterwards and process each list. There is no need: `groupingBy` takes a second collector, which processes the contents of each drawer. It is called the **downstream** collector:

```java run
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, String genre, int amount) { }

    public static void main(String[] args) {
        List<Sale> sales = List.of(
                new Sale("Kyiv", "fiction", 300),
                new Sale("Lviv", "poetry", 150),
                new Sale("Kyiv", "poetry", 200),
                new Sale("Odesa", "fiction", 400),
                new Sale("Lviv", "fiction", 250));

        Map<String, Long> count = sales.stream()
                .collect(Collectors.groupingBy(Sale::genre,
                        TreeMap::new, Collectors.counting()));

        Map<String, List<String>> cities = sales.stream()
                .collect(Collectors.groupingBy(Sale::genre,
                        TreeMap::new, Collectors.mapping(
                                Sale::city, Collectors.toList())));

        Map<String, Map<String, Integer>> nested = sales.stream()
                .collect(Collectors.groupingBy(Sale::city,
                        TreeMap::new, Collectors.groupingBy(Sale::genre,
                                TreeMap::new,
                                Collectors.summingInt(Sale::amount))));

        System.out.println(count);
        System.out.println(cities);
        System.out.println(nested);
    }
}
```
```output
{fiction=3, poetry=2}
{fiction=[Kyiv, Odesa, Lviv], poetry=[Lviv, Kyiv]}
{Kyiv={fiction=300, poetry=200}, Lviv={fiction=250, poetry=150}, Odesa={fiction=400}}
```

This is where the beauty of the design shows: collectors **nest**, like building blocks. `counting()` counts the elements of a group. `mapping(f, c)` first transforms each element and then hands it to the inner collector. And since `groupingBy` is itself a collector, you can put it inside another `groupingBy` and get a pivot table.

Read such an expression from the outside in: "group by city; inside a group, group by genre; inside that, sum".

The most used downstream collectors:

| Collector | What it does with the group |
|---|---|
| `counting()` | counts, the result is a `Long` |
| `summingInt(f)`, `averagingInt(f)` | sum, average |
| `mapping(f, c)` | transforms the elements, then `c` |
| `filtering(p, c)` | selects elements, then `c` (Java 9) |
| `flatMapping(f, c)` | unfolds the elements, then `c` (Java 9) |
| `minBy(cmp)`, `maxBy(cmp)` | the extreme one, as an `Optional` |
| `reducing(id, op)` | a fold inside the group |

> [!NOTE]
> Why have `filtering` if there is `filter`? Because of empty groups. A `filter` *before* grouping throws elements out, and a city without a single large sale disappears from the map altogether. `filtering` inside the group leaves the city with an empty list or a zero. A report saying "0 sales" and a missing row are different things.

:::quiz
What will `Stream.of("a", "bb", "cc", "d").collect(groupingBy(String::length, counting()))` return?
- [ ] `{a=1, bb=2, cc=2, d=1}`
- [x] `{1=2, 2=2}`
- [ ] `{1=[a, d], 2=[bb, cc]}`
- [ ] `4`
! The key is the length, because that is what the classifier gives. The downstream collector `counting` replaces the group's list with the count. Without it you would get the third option.
:::

## partitioningBy: exactly two piles

If the question is answered with "yes" or "no", `partitioningBy` is more convenient:

```java run
Map<Boolean, List<Integer>> parts = Stream.of(5, 12, 7, 20)
        .collect(Collectors.partitioningBy(n -> n >= 10));
System.out.println(parts);

Map<Boolean, Long> none = Stream.<Integer>empty()
        .collect(Collectors.partitioningBy(n -> n >= 10,
                Collectors.counting()));
System.out.println(none);
```
```output
{false=[5, 7], true=[12, 20]}
{false=0, true=0}
```

How is it better than `groupingBy(n -> n >= 10)`? Both keys are **always** there, even if a group is empty. `parts.get(true)` will never return `null`.

## Finishing the result off

Sometimes the answer is one last step away. `maxBy` gives an `Optional`, but we know for certain that there are no empty groups. `collectingAndThen(c, f)` collects with the collector `c` and then applies a function once:

```java run jvm
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, int amount) { }

    public static void main(String[] args) {
        List<Sale> sales = List.of(
                new Sale("Kyiv", 300), new Sale("Kyiv", 200),
                new Sale("Lviv", 150), new Sale("Lviv", 250));

        Map<String, Integer> best = sales.stream()
                .collect(Collectors.groupingBy(Sale::city, TreeMap::new,
                        Collectors.collectingAndThen(
                                Collectors.maxBy(Comparator
                                        .comparingInt(Sale::amount)),
                                top -> top.orElseThrow().amount())));
        System.out.println(best);

        String summary = sales.stream().collect(Collectors.teeing(
                Collectors.counting(),
                Collectors.summingInt(Sale::amount),
                (n, sum) -> n + " sales worth " + sum + " UAH"));
        System.out.println(summary);
    }
}
```
```output
{Kyiv=300, Lviv=250}
4 sales worth 900 UAH
```

The second part shows `teeing` (Java 12), named after the T-shaped pipe fitting. Every element goes **into both** collectors at once, and at the end a function combines their results. A stream can be used only once, you cannot go through it twice, so `teeing` comes to the rescue when you need two answers from one pass.

```text
                ┌─► counting()   ─► 4   ─┐
elements ──► T ─┤                        ├─► (n, sum) -> …
                └─► summingInt() ─► 900 ─┘
```

## A collector of your own

The ready-made ones are almost always enough. But it is useful to write your own once, so that the magic goes away. `Collector.of` takes the same four functions we started with. Let us make a collector that finds the longest run of equal elements in a row:

```java run
import java.util.stream.*;

public class Main {
    static class Series {
        Object last;
        int current;
        int best;

        void add(Object item) {
            current = item.equals(last) ? current + 1 : 1;
            last = item;
            best = Math.max(best, current);
        }
    }

    static <T> Collector<T, ?, Integer> longestRun() {
        return Collector.of(
                Series::new,
                Series::add,
                (a, b) -> {
                    throw new UnsupportedOperationException(
                            "sequential only");
                },
                series -> series.best);
    }

    public static void main(String[] args) {
        System.out.println(Stream.of("h", "t", "t", "h", "h", "h", "t")
                .collect(longestRun()));
        System.out.println(Stream.empty().collect(longestRun()));
    }
}
```
```output
3
0
```

`Series` is the mutable container. A new one is created for every `collect`, so no state is left over between runs. The third function, the combiner, we honestly left as "cannot do it": a run may cross the boundary between parts, and joining them correctly is harder. A sequential stream does not need it, and in a parallel one an exception is better than a wrong answer.

> [!DEEP]
> The question mark in the type `Collector<T, ?, Integer>` is the type of the container. It is the collector's private business, so it is hidden from the outside with a wildcard. That is why compiler messages about a failed `collect` contain the scary `CAP#1`: it is the name the compiler gave to the unknown type.

:::quiz
You need a map "author's name → *number* of books", and authors without a single book after 2000 have to stay in it with a zero. What should you choose?
- [ ] `filter(after 2000)`, then `groupingBy(author, counting())`
- [ ] `partitioningBy(after 2000, counting())`
- [x] `groupingBy(author, filtering(after 2000, counting()))`
- [ ] `toMap(author, b -> 1)`
! A `filter` before the grouping would throw out all of such an author's books, and the key would never appear. `partitioningBy` gives only two keys, `true` and `false`. `toMap` without a merge function will fail on the second book by the same author.
:::

## When to stop

You can nest collectors without limit, and that is a temptation. An expression with three levels of `groupingBy` is still clear when it has just been written and no longer clear a week later. Two techniques help: move the inner collector into a variable with a name, or split the pipeline in two, first grouping and then processing the `entrySet()` with a separate stream. A second pass over a small map costs nothing.

:::exercise Word frequency
Write a program that analyses a text and prints three lines.

1. A map "word → how many times it occurs", sorted by word (`TreeMap`). The words are separated by a single space; convert them to lower case (`Locale.ROOT`).
2. A map "length → words of that length". The keys in ascending order, the words in a group without repeats and in order (`TreeSet`).
3. The most frequent word in the format `word xN`. If there are several, take the one that comes earlier in the `TreeMap`.

The ordering is the ordinary one everywhere, `String.compareTo`, that is, by character codes. For lower-case English words it agrees with the dictionary, but with other alphabets it can surprise you: in Ukrainian `долю` comes before `долі`, because the code of the letter `і` is greater than that of `ю`.

@hint The first map: `groupingBy(w -> w, TreeMap::new, counting())`. Instead of `w -> w` people write `Function.identity()`.
@hint The second: `groupingBy(String::length, TreeMap::new, toCollection(TreeSet::new))`.
@hint The third line: a stream from `counts.entrySet()`, compared with `Map.Entry.comparingByValue()`. The documentation does not say which of several equally large elements `max` returns, so it is safer to sort in descending order and take `findFirst()`: the sort is stable, and the `TreeMap` is already ordered by word.

```java starter
import java.util.*;
import java.util.stream.*;

public class Main {
    public static void main(String[] args) {
        String text = "Water flows into the blue sea but never flows out "
                + "a cossack seeks his luck but finds no luck in the sea";
        List<String> words = Stream.of(text.split(" "))
                .map(w -> w.toLowerCase(Locale.ROOT))
                .toList();

        Map<String, Long> counts = new TreeMap<>();              // TODO
        System.out.println(counts);

        Map<Integer, TreeSet<String>> byLength = new TreeMap<>(); // TODO
        System.out.println(byLength);

        System.out.println("? x?");                              // TODO
    }
}
```
```java solution
import java.util.*;
import java.util.stream.*;

public class Main {
    public static void main(String[] args) {
        String text = "Water flows into the blue sea but never flows out "
                + "a cossack seeks his luck but finds no luck in the sea";
        List<String> words = Stream.of(text.split(" "))
                .map(w -> w.toLowerCase(Locale.ROOT))
                .toList();

        Map<String, Long> counts = words.stream()
                .collect(Collectors.groupingBy(w -> w,
                        TreeMap::new, Collectors.counting()));
        System.out.println(counts);

        Map<Integer, TreeSet<String>> byLength = words.stream()
                .collect(Collectors.groupingBy(String::length,
                        TreeMap::new,
                        Collectors.toCollection(TreeSet::new)));
        System.out.println(byLength);

        Comparator<Map.Entry<String, Long>> byCount =
                Map.Entry.comparingByValue();
        System.out.println(counts.entrySet().stream()
                .sorted(byCount.reversed())
                .findFirst()
                .map(e -> e.getKey() + " x" + e.getValue())
                .orElse("no words"));
    }
}
```
```output
{a=1, blue=1, but=2, cossack=1, finds=1, flows=2, his=1, in=1, into=1, luck=2, never=1, no=1, out=1, sea=2, seeks=1, the=2, water=1}
{1=[a], 2=[in, no], 3=[but, his, out, sea, the], 4=[blue, into, luck], 5=[finds, flows, never, seeks, water], 7=[cossack]}
but x2
```
:::

## Summary

- A collector is a recipe: create a container, add an element, combine containers, finish. `collect` carries the recipe out.
- `toMap` fails on duplicate keys until you give it a merge function.
- `groupingBy` sorts elements by key, and the downstream collector decides what to do with each group. Collectors nest inside one another.
- `partitioningBy` always has both keys, `teeing` gives two answers in one pass, `collectingAndThen` finishes the result off.
- Name the map explicitly (`TreeMap::new`, `LinkedHashMap::new`) if the order matters.

In this lesson you have seen `summingInt` and `averagingInt`, with that ever-present `Int` in the name. It is time to find out why streams of primitives are a story of their own, and how much an ordinary `Integer` really costs.
