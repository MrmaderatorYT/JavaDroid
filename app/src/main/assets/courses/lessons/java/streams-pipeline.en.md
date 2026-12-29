# The pipeline: source, intermediate, terminal

There is a list of books. We need the titles of those published after 1950, in alphabetical order. With a loop it is written like this:

```java run
import java.util.*;

public class Main {
    record Book(String title, int year) { }

    public static void main(String[] args) {
        List<Book> books = List.of(
                new Book("The City", 1928),
                new Book("Marusia Churai", 1979),
                new Book("Tiger Trappers", 1944),
                new Book("The Cathedral", 1968));

        List<String> titles = new ArrayList<>();
        for (Book book : books) {
            if (book.year() > 1950) {
                titles.add(book.title());
            }
        }
        Collections.sort(titles);
        System.out.println(titles);
    }
}
```
```output
[Marusia Churai, The Cathedral]
```

Decent code. But two things are mixed up in it: *what* we want (newer than 1950, titles, alphabetically) and *how* to do it (set up a list, go through the elements, add). The reader has to run the loop in their head to see the intention. And now the same thing another way:

```java run
import java.util.*;

public class Main {
    record Book(String title, int year) { }

    public static void main(String[] args) {
        List<Book> books = List.of(
                new Book("The City", 1928),
                new Book("Marusia Churai", 1979),
                new Book("Tiger Trappers", 1944),
                new Book("The Cathedral", 1968));

        List<String> titles = books.stream()
                .filter(book -> book.year() > 1950)
                .map(Book::title)
                .sorted()
                .toList();
        System.out.println(titles);
    }
}
```
```output
[Marusia Churai, The Cathedral]
```

Select, transform, sort, put into a list. Each line is one thought, and no loop is to be seen at all. This style is called **declarative**: you describe the result, not the steps. The tool is called the **Stream API**, and a `Stream` is simply a stream of data. Do not confuse it with threads of execution, which are still ahead of us.

## Three parts

Every pipeline consists of three parts, and their order never changes:

```text
┌──────────┐   ┌────────┐   ┌─────┐   ┌────────┐   ┌────────┐
│ books    ├──►│ filter ├──►│ map ├──►│ sorted ├──►│ toList │
│ .stream()│   └────────┘   └─────┘   └────────┘   └────────┘
└──────────┘
   source           intermediate operations          terminal
```

- **The source** provides elements: a collection, an array, the lines of a file, a generator.
- **Intermediate operations** describe what to do with the elements. Each returns a new stream, so they can be chained. There can be as many as you like, even none.
- **The terminal operation** is a single one, at the end. It sets everything in motion and gives the result: a list, a number, an `Optional` or just an action.

A stream is not a collection. It does not *store* anything, it only carries elements from the source to the result. Compare a warehouse with a conveyor belt: from a warehouse you can take the third box on the left, from a belt only what is passing by. That is why a stream has neither `get(i)` nor `size()`.

There are many sources, and in most of them the method is called `stream` or `of`:

```java run
int[] numbers = {4, 8, 15};
System.out.println(Arrays.stream(numbers).sum());
System.out.println(Stream.of("a", "b", "c").count());
System.out.println(IntStream.rangeClosed(1, 5).sum());
System.out.println("first\nsecond\nthird".lines().count());

Map<String, Integer> stock = new TreeMap<>(Map.of("tea", 3, "coffee", 0));
stock.entrySet().stream()
        .filter(e -> e.getValue() == 0)
        .forEach(e -> System.out.println(e.getKey() + " has run out"));
```
```output
27
3
15
3
coffee has run out
```

`Map` has no `stream()` method of its own, because it is not clear what should count as an element. You choose for yourself: `keySet()`, `values()` or `entrySet()`.

## Laziness: nobody works without an order

Now the main property, without which streams cannot be understood. Let us see in which order the steps run. The method `peek` lets us spy on them: it passes an element on unchanged and performs our action along the way.

```java run
Stream<String> pipeline = Stream.of("cat", "giraffe", "fox")
        .peek(s -> System.out.println("taking    " + s))
        .filter(s -> s.length() == 3)
        .peek(s -> System.out.println("passed    " + s))
        .map(s -> s + "!");

System.out.println("--- pipeline ready ---");
List<String> result = pipeline.toList();
System.out.println(result);
```
```output
--- pipeline ready ---
taking    cat
passed    cat
taking    giraffe
taking    fox
passed    fox
[cat!, fox!]
```

There are two surprises here.

**The first.** The line "pipeline ready" was printed before everything else. While we were putting `filter` and `map` together, *nothing* happened. Intermediate operations are **lazy**: they only write down what is to be done. The work is started by the terminal operation, `toList`. Forget it, and the stream will do nothing, without any error.

**The second.** You might have expected all three words to go through `filter` first, and then the remaining ones through `map`. In fact each element rides through the whole pipeline *separately*: the cat reached the end before the giraffe was even taken.

```text
cat     peek filter peek map
giraffe                      peek filter ✗
fox                                       peek filter peek map
──────────────────────── time ──────────────────────────►
```

The consequence is practical: nobody creates intermediate lists. Five operations on a million elements do not produce five lists of a million each.

### Stopping in time

Together these two properties give a third. If the answer is already known, the remaining elements will not even be touched:

```java run
Optional<Integer> first = Stream.of(3, 8, 5, 12, 7)
        .peek(n -> System.out.println("looking at " + n))
        .filter(n -> n % 2 == 0)
        .map(n -> n * 100)
        .findFirst();
System.out.println(first);
```
```output
looking at 3
looking at 8
Optional[800]
```

`findFirst` received the first even number and "switched the belt off". 5, 12 and 7 never had their turn. Operations that can stop a pipeline early are called **short-circuiting**. Thanks to them the source can even be infinite, and we will make use of that in the next lesson.

> [!WARNING]
> `peek` was invented for debugging, not for real work. The library has the right not to run it if the result does not change because of that. For example, since Java 9 `List.of(1, 2, 3).stream().peek(…).count()` may print nothing at all: the size of the list is known, `peek` does not change the number, so why go through the elements?

:::quiz
What will `Stream.of(1, 2, 3).map(n -> { System.out.println(n); return n * 2; });` print?
- [ ] 1, 2, 3
- [ ] 2, 4, 6
- [x] Nothing
- [ ] The program will crash, because the result is not stored anywhere
! There is no terminal operation, so nobody asked for the elements. `map` merely returned the description of a pipeline, which was thrown away at once. There will be no error either, and that is exactly why such a bug is hard to notice.
:::

## Single use

Once the belt has gone by, that is it. You cannot use a stream a second time:

```java run jvm throws
public class Main {
    public static void main(String[] args) {
        var words = java.util.List.of("one", "two", "three").stream();
        System.out.println(words.count());
        System.out.println(words.count());
    }
}
```
```output
3
Exception in thread "main" java.lang.IllegalStateException: stream has already been operated upon or closed
	…
	at Main.main(Main.java:5)
```

Why not allow "rewinding"? Because not every source can do it. A list can be read twice, but lines arriving over a network cannot. Instead of allowing it sometimes and forbidding it at other times, the rule was made the same for everyone.

Hence the advice: do not store a stream in a field and do not keep it in a variable for long. Store the source and create the stream anew, it is cheap. If you need the same pipeline in several places, write a method that returns a *new* `Stream`, or use a `Supplier<Stream<T>>`.

## No side effects

The old habit of loops most often comes back like this:

```java
List<String> titles = new ArrayList<>();
books.stream()
        .filter(b -> b.year() > 1950)
        .forEach(b -> titles.add(b.title()));   // do not do this
```

This is a loop dressed up as a stream. The lambda changes an outside list, that is, it has a **side effect**. What is wrong with that? The reader sees `forEach` and does not guess that a result is actually being collected here. And if somebody later adds `.parallel()`, several threads will start pushing elements into an `ArrayList` at the same time, which it is not built for, and data will be lost. The right way is to ask the stream itself for the result: `.map(Book::title).toList()`.

There is a stricter rule as well. The functions in a pipeline must not **change the source** while it is running. For an `ArrayList` that ends in a `ConcurrentModificationException`, just as in a for-each loop. The documentation calls this requirement *non-interference*.

Where, then, are side effects legitimate? In `forEach` at the end, if the action itself is the goal: print, send, write.

:::quiz
Which of these pipelines is written the way the authors of the Stream API intended?
- [ ] `names.stream().forEach(n -> result.add(n.strip()));`
- [ ] `names.stream().map(n -> { names.remove(n); return n; }).toList();`
- [x] `names.stream().map(String::strip).toList();`
- [ ] `names.stream().peek(n -> total[0] += n.length()).count();`
! Only the third changes nothing around itself: data goes in, a result comes out. The first collects a list on the side, the second spoils its own source, and the fourth relies on `peek`, which may not run at all.
:::

## When a loop is better

After the first acquaintance you feel like rewriting everything with streams. Resist. A loop wins if:

- you need `break`, `continue`, a `return` from the middle or a checked exception: in a lambda all of that is awkward or impossible;
- a single pass has to change several variables: for example, to find the minimum, its position and the second smallest value at once;
- you need neighbouring elements, the indices `i` and `i - 1`;
- the algorithm itself is the main thing, as in sorting or matrix processing.

A stream wins when data is selected, transformed, grouped and summed up step by step. In an ordinary program most places are like that.

About speed. On small lists a stream is slightly slower than a loop, because a few helper objects have to be created. On large ones the difference usually melts away. For a screen with twenty rows we are talking about microseconds, so choose by readability, not by rumour.

> [!DEEP]
> Inside, each intermediate operation adds a node to a doubly linked list: "I am `filter`, and before me is the source". When the terminal operation appears, the library walks this list from the end and nests the handlers one inside another like matryoshka dolls: `filter` calls `map`, which calls the collector. The result is a single receiver object, a `Sink`, and the elements from the source are pushed through it. That is why there is only one pass, however many operations the chain has.

:::exercise A server log
There are log lines in the format `LEVEL text`. In one pipeline, without loops and without outside variables:

1. keep the lines that start with `ERROR`;
2. drop the prefix `ERROR ` (six characters including the space);
3. append to each message a space and its length in parentheses: `disk full (9)`;
4. print each one on a separate line.

Then, with a second pipeline, find the **first** line of level `WARN` and print it in full, or `no warnings` if there is none.

@hint `line.substring(6)` or `line.substring("ERROR ".length())`.
@hint You can call `map` twice: first cut off the prefix, then append the length.
@hint The second pipeline: `filter(…).findFirst().orElse("no warnings")`.

```java starter
import java.util.*;

public class Main {
    public static void main(String[] args) {
        List<String> log = List.of(
                "INFO starting",
                "ERROR disk full",
                "WARN low memory",
                "ERROR no network",
                "WARN running hot");

        log.stream()
                .forEach(System.out::println);   // TODO
        // TODO: the first warning
    }
}
```
```java solution
import java.util.*;

public class Main {
    public static void main(String[] args) {
        List<String> log = List.of(
                "INFO starting",
                "ERROR disk full",
                "WARN low memory",
                "ERROR no network",
                "WARN running hot");

        log.stream()
                .filter(line -> line.startsWith("ERROR"))
                .map(line -> line.substring(6))
                .map(text -> text + " (" + text.length() + ")")
                .forEach(System.out::println);

        System.out.println(log.stream()
                .filter(line -> line.startsWith("WARN"))
                .findFirst()
                .orElse("no warnings"));
    }
}
```
```output
disk full (9)
no network (10)
WARN low memory
```
:::

## Summary

- A pipeline is a source, any number of intermediate operations and one terminal operation.
- Intermediate operations are lazy: until there is a terminal one, nothing happens.
- Elements go through the pipeline one at a time, without intermediate collections, and it can stop as soon as the answer is found.
- A stream can be used once. Store the source, not the stream.
- The functions in a pipeline must change neither the source nor outside variables. The result comes from the terminal operation.
- A loop remains better when you need indices, early exits or several state variables.

We have used `filter`, `map` and `sorted`, but these are only some of the tools. Next we will go through all the intermediate operations and find out why one of them can "eat" all the memory, while another can unfold a list of lists.
