# Terminal operations and reduce

We have a list of marks. How many are there? Which is the best? Did anyone fail? What is the total? A thousand elements go in, and one answer comes out each time. Intermediate operations cannot do that, because each of them returns yet another stream. The last word always belongs to a **terminal** operation: it starts the pipeline and turns the stream into a result.

Most terminal operations are simple, and we will go through them quickly. Then we will stop at `reduce`. Almost all the others can be expressed through it, and it will put an unexpectedly mathematical question to us.

## Quick answers

```java run
List<Integer> marks = List.of(9, 11, 4, 11, 7);

System.out.println(marks.stream().count());
System.out.println(marks.stream().max(Comparator.naturalOrder()));
System.out.println(marks.stream().min(Comparator.naturalOrder()));

System.out.println(marks.stream().anyMatch(m -> m < 4));
System.out.println(marks.stream().allMatch(m -> m >= 4));
System.out.println(marks.stream().noneMatch(m -> m == 12));

System.out.println(marks.stream().filter(m -> m > 9).findFirst());
```
```output
5
Optional[11]
Optional[4]
false
true
true
Optional[11]
```

The operations fall into two groups.

**Those that have to see everyone:** `count`, `min`, `max`, `forEach`, `toList`, `collect`, `reduce`. On an infinite stream they will not finish.

**Those that stop as soon as they know the answer:** `anyMatch`, `allMatch`, `noneMatch`, `findFirst`, `findAny`. One failing mark is enough for `anyMatch` to say "yes", and the rest of the papers can stay unopened.

How does `findAny` differ from `findFirst`? `findFirst` promises precisely the first element in the order of the source. `findAny` says "I do not mind which one", and that gives a parallel stream the freedom to hand over whichever was found soonest. In a sequential stream you usually get the first one too, but you cannot rely on it.

> [!TIP]
> Instead of `filter(…).count() > 0` write `anyMatch(…)`. First, it reads like a question. Second, `count` goes through all the elements, while `anyMatch` stops at the first match.

## The empty stream

Why does `max` return an `Optional`, and `count` just a number? Put the question to an empty list. "How many elements do you have?" Zero, an honest answer. "Which is the largest?" Well, there is none. Returning zero would be a lie: zero could be a real mark. So `min`, `max`, `findFirst` and `findAny` hand over a box that is able to be empty.

And now a little philosophy:

```java run
List<Integer> nothing = List.of();

System.out.println(nothing.stream().count());
System.out.println(nothing.stream().max(Integer::compare));
System.out.println(nothing.stream().anyMatch(m -> m > 0));
System.out.println(nothing.stream().allMatch(m -> m > 0));
```
```output
0
Optional.empty
false
true
```

The last line surprises many people: *all* the elements of an empty list are positive? Yes. Think about the negation: "not all are positive" means there is at least one that is not. Show it! You cannot, so the statement is true. In logic this is called vacuous truth.

It is not just a mathematicians' joke. The check `users.stream().allMatch(User::isVerified)` gives `true` for an empty list, and if the code then switches on a "safe mode for verified users", it will switch it on for nobody at all. Where emptiness has a special meaning, check for it separately.

:::quiz
The basket is empty. What will `items.stream().allMatch(Item::isPaid)` and `items.stream().noneMatch(Item::isPaid)` return?
- [ ] `true` and `false`
- [ ] `false` and `true`
- [x] `true` and `true`
- [ ] `false` and `false`
! There is nothing to refute either statement with: no unpaid item for the first, no paid item for the second. They do not contradict each other precisely because there are no items at all.
:::

## Two similar roads to a list

There are two ways to collect elements into a list, and they are easy to confuse:

```java run
List<Integer> a = Stream.of(3, 1, 2).collect(Collectors.toList());
List<Integer> b = Stream.of(3, 1, 2).toList();

a.add(4);
System.out.println(a);
try {
    b.add(4);
} catch (UnsupportedOperationException e) {
    System.out.println("b cannot be changed");
}
```
```output
[3, 1, 2, 4]
b cannot be changed
```

`Stream.toList()` appeared in Java 16 and returns an **unmodifiable** list. The older `collect(Collectors.toList())` currently gives an ordinary `ArrayList`, but the documentation *does not promise* that: neither the type nor that the list can be changed.

Hence a simple rule. By default use `toList()`: it is shorter and safer. If you need to add to the list later, say so outright: `collect(Collectors.toCollection(ArrayList::new))`. There is also `Collectors.toUnmodifiableList()`, which is similar to `toList()` but rejects `null` with an exception, whereas `toList()` allows it.

## reduce: folding a stream into one value

Now for the main topic. How do you compute the product of some numbers? You have written it with a loop more than once:

```java
int result = 1;
for (int n : numbers) {
    result = result * n;
}
```

Look closely at how it is built. There is an **initial value** (1), and there is a **rule** that combines what has been accumulated with the next element (`result * n`). Replace the one with zero and the multiplication with addition, and you get a sum. Replace them with an empty string and concatenation, and you get a joined text. The loop is the same every time. The operation `reduce` takes just these two parts and keeps the loop to itself:

```java run
List<Integer> numbers = List.of(2, 3, 4);

int product = numbers.stream().reduce(1, (acc, n) -> acc * n);
int sum = numbers.stream().reduce(0, Integer::sum);
Optional<Integer> biggest = numbers.stream().reduce(Integer::max);

System.out.println(product + " " + sum + " " + biggest);
System.out.println(Stream.<Integer>empty().reduce(1, (x, y) -> x * y));
System.out.println(Stream.<Integer>empty().reduce(Integer::max));
```
```output
24 9 Optional[4]
1
Optional.empty
```

```text
reduce(1, *)  over  2, 3, 4

  1 ──► 1·2 ──► 2·3 ──► 6·4 ──► 24
        ▲       ▲       ▲
        2       3       4
```

The operation **folds** the stream: at each step two become one, until only one is left. There are two variants. With an initial value there is always a result: for an empty stream it is that very value. Without an initial value the result is an `Optional`, because for an empty stream there is nothing to start from.

Many familiar operations are `reduce` in different clothes. `count` is a fold that adds one each time. `max` is a fold that keeps the larger. `anyMatch` is a fold with `||`.

## Two requirements for the rule

So far it has seemed that you can pass any function to `reduce`. The documentation sets two requirements, and the compiler **does not check** them.

**First: the initial value must be neutral**, an **identity**. Combining with it must change nothing: 0 + x = x, 1 · x = x, "" + s = s. If you write `reduce(10, Integer::sum)` in order to "start from ten", a sequential stream will give what you expect. But that is already against the rules, and we are about to see where it leads.

**Second: the operation must be associative.** This is a word from school: you can place the parentheses any way you like, (a ∘ b) ∘ c = a ∘ (b ∘ c). Addition is associative, so is multiplication, so is the maximum. Subtraction is not: (10 − 5) − 3 = 2, but 10 − (5 − 3) = 8.

Why do streams need this? Because `reduce` does not promise to move from left to right. A stream may cut the data in half, give the halves to two threads and then combine the results with the same rule:

```text
sequential:   ((((1+2)+3)+4)+5)+6
parallel:     ((1+2)+3)  +  ((4+5)+6)
```

If the operation is associative, the parentheses do not matter and the answer is the same. If not, you get something else. Let us check:

```java run jvm
import java.util.stream.IntStream;

public class Main {
    static void compare(String name, int start,
                        java.util.function.IntBinaryOperator op) {
        int one = IntStream.rangeClosed(1, 1000).reduce(start, op);
        int many = IntStream.rangeClosed(1, 1000).parallel()
                .reduce(start, op);
        System.out.println(name + ": " + one + " and " + many);
    }

    public static void main(String[] args) {
        compare("sum", 0, (a, b) -> a + b);
        compare("sum from 10", 10, (a, b) -> a + b);
        compare("difference", 0, (a, b) -> a - b);
    }
}
```
```output any
sum: 500500 and 500500
sum from 10: 500510 and 500820
difference: -500500 and 0
```

The first pair is always equal. In the second the parallel stream cut the data into parts, and **each one** started from ten, so the "extra" ten was added as many times as there were parts. On your phone there may be a different number of them, and the figure will be different. The third pair has nothing in common at all.

Not one error, not one warning, just a wrong number. So make it a habit: before you write a function of your own for `reduce`, ask yourself about parentheses and the neutral element. Even if the stream is sequential. A correct function is always correct, and somebody may add `.parallel()` a year from now.

:::quiz
Which operation is suitable for `reduce(identity, op)`?
- [ ] `reduce(0, (a, b) -> (a + b) / 2)`, the average
- [x] `reduce("", (a, b) -> a + b)`, joining strings
- [ ] `reduce(1, (a, b) -> a + b)`, the sum
- [ ] `reduce(0, (a, b) -> a * a + b)`, the sum of squares
! Joining is associative, and the empty string is neutral. An average of averages depends on where the parentheses go. For a sum the neutral value is 0, not 1. And `a * a + b` squares what has been accumulated, not the element; a sum of squares is done like this: `map(x -> x * x).reduce(0, Integer::sum)`.
:::

## The third variant: combiner

What if the type of the result differs from the type of the elements? For example, we want the total length of some strings. The rule `(int, String) -> int` is clear. But if the data has been cut into parts, the parts have to be combined somehow, and that is an operation `(int, int) -> int`. Hence the third parameter, the **combiner**:

```java run
List<String> words = List.of("do", "not", "delay", "friend");

int letters = words.stream().reduce(
        0,                             // neutral
        (total, w) -> total + w.length(),   // int + String
        (left, right) -> left + right);     // int + int
System.out.println(letters);

System.out.println(words.stream().mapToInt(String::length).sum());
```
```output
16
16
```

In a sequential stream the third function will never be called, but the compiler demands it all the same, because it does not know whether the stream might become parallel.

The second statement does the same far more clearly: first a `map` to the right type, then a simple fold. That is almost always the way to write it, leaving the three-argument `reduce` for rare cases.

## When reduce is the wrong choice

Let us join words into a sentence with `reduce("", (a, b) -> a + b)`. The rules are observed, the answer is correct. Now recall the lesson on the immutability of strings: every `+` creates a **new** string and copies everything accumulated into it. For a thousand words that is about half a million unnecessary word copies; the work grows quadratically.

The point is that `reduce` is meant for *immutable* values: take two, get a third. If it is natural to *accumulate* the result in something mutable, such as a `StringBuilder`, an `ArrayList` or a `HashMap`, there is another operation, `collect`. It creates the container once and adds to it:

```java run
List<String> words = List.of("The", "cherry", "orchard", "blooms");

System.out.println(words.stream().reduce("", (a, b) -> a + b));
System.out.println(words.stream().collect(Collectors.joining(" ")));
```
```output
Thecherryorchardblooms
The cherry orchard blooms
```

> [!WARNING]
> Never modify an object inside `reduce`, as in `reduce(new ArrayList<>(), (list, x) -> { list.add(x); return list; }, …)`. In a sequential stream it seems to work. In a parallel one all the parts will get *the same* list as their initial value and start corrupting it simultaneously. For mutable containers there is `collect`.

> [!NOTE]
> `forEach` is a terminal operation too. In a parallel stream it does not guarantee the order, while `forEachOrdered` does. If you simply have a collection and need to do something with each element, you do not need a stream at all: `list.forEach(…)` or an ordinary loop will do.

:::exercise A list's passport
You are given a list of race results in seconds. Without using loops, print five lines:

1. `total: N`, the number of results;
2. `best: N`, the shortest time, or `best: -1` if the list is empty;
3. `all under 60: true` or `false`, whether all of them are less than 60;
4. `first over 50: N`, the first result in the list greater than 50, or `-1`;
5. `sum of squares: N`, using `map` and `reduce`.

The method `report` is called twice, the second time for an empty list. Check that your program can cope with that.

@hint `min(Comparator.naturalOrder()).orElse(-1)`
@hint The fourth line: `filter(t -> t > 50).findFirst().orElse(-1)`.
@hint The sum of squares: `map(t -> t * t).reduce(0, Integer::sum)`.

```java starter
import java.util.*;

public class Main {
    static void report(List<Integer> times) {
        System.out.println("total: " + times.stream().count());
        // TODO: four more lines
    }

    public static void main(String[] args) {
        report(List.of(48, 55, 43, 61));
        report(List.of());
    }
}
```
```java solution
import java.util.*;

public class Main {
    static void report(List<Integer> times) {
        System.out.println("total: " + times.stream().count());
        System.out.println("best: " + times.stream()
                .min(Comparator.naturalOrder()).orElse(-1));
        System.out.println("all under 60: " + times.stream()
                .allMatch(t -> t < 60));
        System.out.println("first over 50: " + times.stream()
                .filter(t -> t > 50).findFirst().orElse(-1));
        System.out.println("sum of squares: " + times.stream()
                .map(t -> t * t).reduce(0, Integer::sum));
    }

    public static void main(String[] args) {
        report(List.of(48, 55, 43, 61));
        report(List.of());
    }
}
```
```output
total: 4
best: 43
all under 60: false
first over 50: 55
sum of squares: 10899
total: 0
best: -1
all under 60: true
first over 50: -1
sum of squares: 0
```
:::

## Summary

- A terminal operation starts the pipeline and gives the result. Some of them (`anyMatch`, `findFirst`) can stop early.
- Where an empty stream has no honest answer, the result is an `Optional`. `allMatch`, though, gives `true` for emptiness.
- `toList()` returns an unmodifiable list; if you need one you can change, ask for it explicitly with `toCollection`.
- `reduce` folds a stream by the rule "two become one". The operation has to be associative and the initial value neutral, and it is up to you to see to that.
- To accumulate into a mutable container use `collect`, not `reduce`.

We have only touched on `collect` by showing `joining`. In fact it is the most powerful terminal operation: in a single call it can sort data into groups, and count and sum up each of them. The next lesson is devoted to it.
