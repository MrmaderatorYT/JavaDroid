# Choosing a collection: Big O in practice

Two programmers wrote the same function: remove from one list everything that is in another. On ten elements both work instantly. On a hundred thousand the first finishes in a moment, while the second gives you time to make tea. The number of lines is the same, and the difference is a single word: `HashSet` instead of `ArrayList`.

Over the past lessons we have written O(1), O(n) and O(log n) time and again. Now let us agree on precisely what these marks mean, gather all the collections into one table and learn to choose quickly. At the end we will find out why a home-made speed measurement almost always tells lies.

## What O() really means

"O of something" does not say *how much* time the work will take. It says *how that time grows* as the data gets bigger. We doubled n; what happened to the number of actions?

| Mark | After doubling n | Example |
|---|---|---|
| O(1) | nothing changed | `get` in an array and in a `HashMap` |
| O(log n) | one more action | a lookup in a `TreeMap`, `poll` from a heap |
| O(n) | twice as many | `contains` in a list |
| O(n log n) | slightly more than twice as many | sorting |
| O(n²) | four times as many | a loop within a loop |

Constants are dropped: 3n and 100n are both O(n). So are the lower terms: in n² + 1000n the square dominates for large n. This may seem too crude. But look at the numbers:

```java run
System.out.println("         n   log n       n log n             n*n");
for (long n : new long[]{10, 1_000, 100_000, 1_000_000}) {
    long log = 64 - Long.numberOfLeadingZeros(n - 1);
    System.out.println(String.format(Locale.ROOT,
            "%10d %7d %13d %15d", n, log, n * log, n * n));
}
```
```output
         n   log n       n log n             n*n
        10       4            40             100
      1000      10         10000         1000000
    100000      17       1700000     10000000000
   1000000      20      20000000   1000000000000
```

If a processor does a billion simple actions a second, then for a million elements n log n is two hundredths of a second, and n² is more than a quarter of an hour. No constant will make up for that.

There is a flip side too. For *small* n the constants decide everything: going through a list of eight elements is faster than a lookup in a hash table, because there is no hash to compute. That is precisely why `HashMap` keeps short chains and is in no hurry to build trees.

> [!NOTE]
> We have already met two refinements. **Amortised** O(1) means on average over a long series of calls (`add` in an `ArrayList`). **Expected** O(1) means given a decent hash (`get` in a `HashMap`). In the worst case a single call may cost considerably more.

## A square hiding in a single line

Nested loops are visible at once. More dangerous is a square disguised as an innocent call:

```java run
int n = 3000;
List<Integer> a = new ArrayList<>();
List<Integer> b = new ArrayList<>();
for (int i = 0; i < n; i++) {
    a.add(i);
    b.add(i + n);          // no elements in common
}

long comparisons = 0;
for (Integer x : a) {
    for (Integer y : b) {  // b.contains(x) does the same
        comparisons++;
        if (x.equals(y)) break;
    }
}
System.out.println("with a list: " + comparisons);
System.out.println("with a set:  about " + n);

Set<Integer> fast = new HashSet<>(b);
a.removeIf(fast::contains);
System.out.println("left: " + a.size());
```
```output
with a list: 9000000
with a set:  about 3000
left: 3000
```

Suspicious lines have a feature in common: **a linear operation inside a loop**. Remember this list: `list.contains`, `list.indexOf`, `list.remove(Object)`, `list.remove(0)`, `linkedList.get(i)`, `text += part`. Each of them is fine once and poisonous in a loop.

:::quiz
A loop executes `if (!list.contains(x)) list.add(x);` n times. What is the worst-case complexity, and how can it be improved?
- [ ] O(n), there is nothing to improve
- [ ] O(n log n), `Collections.sort` before the loop will help
- [ ] O(n²), `LinkedList` will help
- [x] O(n²), `LinkedHashSet` will help if the order of appearance matters
! `contains` in a list looks through everything gathered so far, and does so n times: about n²/2 in total. A set checks in O(1), and `LinkedHashSet` also keeps the order. `LinkedList` searches just as linearly, only more slowly.
:::

## The big table

Here is everything we have talked about in one place:

| Collection | Add | Find by value or key | By index | Take the first | Order |
|---|---|---|---|---|---|
| `ArrayList` | O(1)* at the end | O(n) | O(1) | O(n) | insertion |
| `LinkedList` | O(1) at the ends | O(n) | O(n) | O(1) | insertion |
| `ArrayDeque` | O(1)* at the ends | O(n) | none | O(1) | insertion |
| `PriorityQueue` | O(log n) | O(n) | none | O(log n) | the minimum only |
| `HashSet`, `HashMap` | O(1)* | O(1) | none | none | none |
| `LinkedHashSet`, `LinkedHashMap` | O(1)* | O(1) | none | O(1) | insertion |
| `TreeSet`, `TreeMap` | O(log n) | O(log n) | none | O(log n) | ascending |

The asterisk means "amortised".

### And memory?

Speed is only half the story, especially on a phone. Here is the approximate overhead per element on 64-bit HotSpot, *on top of* the element objects themselves:

| Structure | Bytes per element | Where they come from |
|---|---|---|
| `int[]` | 4 | the number itself, no objects |
| `ArrayList`, `ArrayDeque`, `PriorityQueue` | 4–8 | a reference and spare room in the array |
| `LinkedList` | 24 | a node |
| `HashMap`, `HashSet` | about 40 | an entry and a share of the table |
| `TreeMap`, `TreeSet` | 40 | a tree node |
| `LinkedHashMap` | about 48 | an entry with two extra references |

A million numbers in an `int[]` take 4 MB. The same million in a `HashSet<Integer>` takes more than 50 MB, counting the `Integer` objects. Sometimes a sorted array with `Arrays.binarySearch` is the best "set" there is.

## A decision tree

When choosing, ask yourself questions in this order:

```text
Do you need "key → value" pairs?
├─ yes → keys from an enum?         → EnumMap
│        neighbours or ranges?      → TreeMap
│        does insertion order count?→ LinkedHashMap
│        otherwise                  → HashMap
└─ no → are repeats forbidden?
        ├─ yes → (the same questions) EnumSet,
        │        TreeSet, LinkedHashSet, HashSet
        └─ no → only from the ends?   → ArrayDeque
                always the smallest?  → PriorityQueue
                otherwise             → ArrayList
```

Notice who stands at the end of each branch. `ArrayList`, `HashMap`, `HashSet` and `ArrayDeque` cover nine cases out of ten. If you do not know what to take, start with these, declare the variable by interface, and you will be able to change the choice later in one place.

Let us walk the tree with a few problems:

- **Chat messages on the screen.** No pairs, repeats are possible, all the elements are needed by row number: `ArrayList`.
- **A queue of print jobs.** They are taken from the front and added at the back: `ArrayDeque`. If urgent ones must go first, `PriorityQueue`.
- **Notes by date, show last week.** There is a key, and a range is needed: `TreeMap` and `subMap`.
- **Articles already read.** The only question is "have I seen it?": `HashSet`. And to show them in the order they were read, `LinkedHashSet`.

Notice that the name of the subject area did not help anywhere. What decides is the *questions* that will be asked of the data, and how often.

> [!TIP]
> If no single collection fits, try *two*. Need a list that can also be searched quickly? Keep an `ArrayList` and a `HashSet` side by side. The LRU cache from the earlier lessons is just that, a hash table and a chain in one harness.

:::quiz
A game shows a leaderboard: players are constantly being added, their scores change, and the screen always shows the top 10 by score. Finding a player by name must be fast too. What do you choose?
- [ ] An `ArrayList` and sorting after every change
- [ ] Just a `HashMap` with the name as the key
- [x] A `HashMap` by name together with a `TreeSet` ordered by score
- [ ] A `PriorityQueue`, because it is always sorted
! There are two different kinds of question, so there are two structures: the map finds a player instantly, the tree keeps the order. To change a score, take the player out of the tree, update and insert again, in O(log n). When scores are equal the comparator must compare names as well, or one of the players will vanish. A `PriorityQueue` is not sorted, it only knows who is first.
:::

## Measuring, and why measurements lie

The most honest thing, it seems, is simply to time it. Let us try to compare lookups in three structures:

```java run
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;

public class Main {
    static long measure(Collection<Integer> where, int n) {
        long start = System.nanoTime();
        int found = 0;
        for (int i = 0; i < 1000; i++) {
            if (where.contains(i * 7 % n)) found++;
        }
        long nanos = System.nanoTime() - start;
        if (found != 1000) throw new AssertionError(found);
        return nanos / 1000;
    }

    public static void main(String[] args) {
        int n = 20_000;
        List<Integer> list = new ArrayList<>();
        for (int i = 0; i < n; i++) list.add(i);

        for (int round = 1; round <= 3; round++) {
            System.out.println("round " + round + ", ns per lookup: "
                    + "list " + measure(list, n)
                    + ", tree " + measure(new TreeSet<>(list), n)
                    + ", hash " + measure(new HashSet<>(list), n));
        }
    }
}
```
```output any
round 1, ns per lookup: list 13506, tree 541, hash 51
round 2, ns per lookup: list 2970, tree 150, hash 56
round 3, ns per lookup: list 1519, tree 108, hash 59
```

The winner is clear. But notice that the same work costs *something different* each time: in the third round the list searches almost nine times faster than in the first. Had we measured only once, which numbers would we have written down? Here is why naive measurements are deceptive:

1. **Warm-up.** At first the code is run by the interpreter, and the JIT compiler translates hot methods into machine code later. The first timings measure the interpreter.
2. **Vanishing code.** If nobody uses the result, the compiler is entitled to throw the calculation out altogether. Then you are measuring nothingness. That is exactly why the example counts `found` and checks it.
3. **Garbage collection** may step in during one of the measurements, and an innocent structure will look guilty.
4. **A phone** also changes the processor's frequency when it heats up or saves power.

> [!WARNING]
> A difference of some tens of per cent obtained with `System.nanoTime()` is not to be trusted. A difference of a hundred times is. For serious measurements on the JVM there is JMH, a tool from the developers of OpenJDK that fights all these effects. On Android its role is played by Jetpack Microbenchmark.

That is why in these lessons we *counted operations* more often than we measured time: copies, comparisons, shifts. A counter does not depend on the temperature of the processor and always gives the same result.

And one last thing. Optimise what is really slow. Replacing a `LinkedList` with an `ArrayDeque` in code that runs once an hour over five elements is wasted effort. Start with clear code, fix the obvious squares, and after that ask not your intuition but a profiler.

:::exercise A frequency dictionary
Count how many times each word of the text occurs, and print the **three** most frequent in the format `word: count`, each on a new line. The word with the larger count goes first; when the counts are equal, go alphabetically. A word is whatever remains after converting to lower case and splitting by spaces and punctuation (the array of words is already prepared in the starter code).

@hint For counting, a `HashMap` and `counts.merge(word, 1, Integer::sum)` will do.
@hint To put them in order, move `counts.entrySet()` into `new ArrayList<>(…)` and call `sort` with a comparator.
@hint The comparator: first `Integer.compare(b.getValue(), a.getValue())` (reversed, because the order is descending), and if that gives zero, `a.getKey().compareTo(b.getKey())`.

```java starter
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class Main {
    public static void main(String[] args) {
        String text = "Rain falls, rain hums. Cat sleeps, dog sleeps, "
                + "but rain still comes and hums.";
        String[] words = text.toLowerCase(Locale.ROOT)
                .split("[ ,.]+");
        Map<String, Integer> counts = new HashMap<>();
        // TODO
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class Main {
    public static void main(String[] args) {
        String text = "Rain falls, rain hums. Cat sleeps, dog sleeps, "
                + "but rain still comes and hums.";
        String[] words = text.toLowerCase(Locale.ROOT)
                .split("[ ,.]+");
        Map<String, Integer> counts = new HashMap<>();
        for (String word : words) counts.merge(word, 1, Integer::sum);

        List<Map.Entry<String, Integer>> entries =
                new ArrayList<>(counts.entrySet());
        entries.sort((a, b) -> {
            int byCount = Integer.compare(b.getValue(), a.getValue());
            return byCount != 0
                    ? byCount : a.getKey().compareTo(b.getKey());
        });
        for (int i = 0; i < 3 && i < entries.size(); i++) {
            Map.Entry<String, Integer> e = entries.get(i);
            System.out.println(e.getKey() + ": " + e.getValue());
        }
    }
}
```
```output
rain: 3
hums: 2
sleeps: 2
```
:::

## Summary

- O() describes growth: what happens to the number of actions when there is more data.
- A linear operation inside a loop gives a square; the most frequent culprit is `list.contains`.
- The usual choice is `ArrayList`, `HashMap`, `HashSet` and `ArrayDeque`; trees and the heap are taken when you need an order or a minimum.
- Convenience has a price in memory: an element in a `HashMap` costs about 40 bytes, in an array 4.
- Trust naive timings only when the difference is huge; for precise ones there is JMH.

You have finished one of the most important chapters. Collections answer the question "where does the data live", and in the next chapter we learn to pass *actions* around: the lambdas that have been flickering through the examples will at last get a full explanation.
