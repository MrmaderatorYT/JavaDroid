# Sets

A lottery promises six *different* numbers from 1 to 49. The program draws random numbers and puts them into a list. You check it, and it works. A month later a customer sends in a ticket on which the number 23 appears twice.

Of course, you could write `if (!list.contains(n))` before every addition. You would have to remember it in every place where the list is changed. And pay for it by looking through the whole list. A **set** solves both problems: it *cannot* store repeats, and it checks in O(1).

```java run
Random random = new Random(2024);
Set<Integer> ticket = new TreeSet<>();
int attempts = 0;
while (ticket.size() < 6) {
    ticket.add(random.nextInt(49) + 1);
    attempts++;
}
System.out.println("different numbers: " + ticket.size());
System.out.println("at least six attempts: " + (attempts >= 6));

Set<String> guests = new HashSet<>();
System.out.println(guests.add("Olia"));
System.out.println(guests.add("Olia"));
System.out.println(guests.size());
```
```output
different numbers: 6
at least six attempts: true
true
false
1
```

Note that `add` returns a `boolean`. It answers the question "did the set change?", and this small detail will come in very handy soon.

## There is a map inside

The design of `HashSet` fits into one line: it is a `HashMap` whose keys are your elements and whose values are the same empty placeholder for all.

```java
// abridged code from the standard library
public class HashSet<E> {
    private transient HashMap<E, Object> map;
    static final Object PRESENT = new Object();

    public boolean add(E e) {
        return map.put(e, PRESENT) == null;
    }
}
```

So everything you have learned about `HashMap` applies here as well: buckets, hashes, doubling, trees, the absence of order. There are other pairs too:

| Set | Inside | Order | `add`, `contains` |
|---|---|---|---|
| `HashSet` | `HashMap` | none | O(1) |
| `LinkedHashSet` | `LinkedHashMap` | insertion | O(1) |
| `TreeSet` | `TreeMap` | ascending | O(log n) |
| `EnumSet` | bits in a `long` | as in the `enum` | O(1), a single bitwise operation |

## Uniqueness is equals

A set does not admit *equal* elements. Who is equal is decided by your class. Forget `equals` and `hashCode`, and the set will honestly store duplicates:

```java run
import java.util.HashSet;
import java.util.Set;

public class Main {
    static class PlainPoint {
        final int x, y;
        PlainPoint(int x, int y) { this.x = x; this.y = y; }
    }

    record Point(int x, int y) { }

    public static void main(String[] args) {
        Set<PlainPoint> plain = new HashSet<>();
        plain.add(new PlainPoint(1, 2));
        plain.add(new PlainPoint(1, 2));
        System.out.println("class without equals: " + plain.size());

        Set<Point> points = new HashSet<>();
        points.add(new Point(1, 2));
        points.add(new Point(1, 2));
        System.out.println("record: " + points.size());
        System.out.println(points.contains(new Point(1, 2)));
    }
}
```
```output
class without equals: 2
record: 1
true
```

Two `PlainPoint`s with the same coordinates are different objects, and the `equals` inherited from `Object` compares them by reference. A record compares contents, so it behaves the way you expect a point to behave.

`TreeSet`, like `TreeMap`, does not ask `equals` at all: to it elements are equal when `compare` returns zero. This can diverge from `HashSet` even with library classes:

```java run
BigDecimal a = new BigDecimal("1.0");
BigDecimal b = new BigDecimal("1.00");

Set<BigDecimal> hash = new HashSet<>(List.of(a, b));
Set<BigDecimal> tree = new TreeSet<>(List.of(a, b));
System.out.println("HashSet: " + hash.size());
System.out.println("TreeSet: " + tree);
```
```output
HashSet: 2
TreeSet: [1.0]
```

For `equals` in `BigDecimal` the number of digits after the point matters, while for `compareTo` only the value does. Neither is wrong; they just answer different questions. By choosing a set you also choose a definition of equality.

:::quiz
The object `user` was put into a `HashSet`, and then its field `email`, which takes part in `hashCode`, was changed. What does `set.contains(user)` return?
- [ ] Always `true`: it is the very same object
- [x] Almost certainly `false`: the search goes to the bucket for the new hash, while the object lies in the old one
- [ ] It throws a `ConcurrentModificationException`
- [ ] `true`, because `HashSet` recomputes the hashes during a lookup
! The hash was saved in the entry at the moment of adding. After the change the search goes to a different bucket. Even if the bucket happens to be the same, the saved hash will not match the new one, and it will never get as far as `equals`. The elements of a set should be immutable objects.
:::

## Operations on sets

You remember union, intersection and difference from school. In Java these are three methods that change the set *they are called on*:

```text
  A = {coffee, tea, juice}      B = {tea, water}

  A ∪ B   addAll      {coffee, tea, juice, water}
  A ∩ B   retainAll   {tea}
  A \ B   removeAll   {coffee, juice}
  B ⊆ A   containsAll  yes or no
```

As the original is usually still needed, make a copy first:

```java run
Set<String> anna = new TreeSet<>(
        List.of("cinema", "mountains", "jazz"));
Set<String> boris = new TreeSet<>(
        List.of("mountains", "chess", "jazz"));

Set<String> common = new TreeSet<>(anna);
common.retainAll(boris);
System.out.println("in common: " + common);

Set<String> onlyAnna = new TreeSet<>(anna);
onlyAnna.removeAll(boris);
System.out.println("only Anna: " + onlyAnna);

Set<String> all = new TreeSet<>(anna);
all.addAll(boris);
System.out.println("everything: " + all);

System.out.println(anna.containsAll(common));
System.out.println(Collections.disjoint(onlyAnna, boris));
```
```output
in common: [jazz, mountains]
only Anna: [cinema]
everything: [chess, cinema, jazz, mountains]
true
true
```

The methods `retainAll` and `removeAll` return a `boolean` too: whether anything changed. And `Collections.disjoint` checks that there are *no* common elements, and does so without making copies.

> [!TIP]
> `retainAll`, and often `removeAll` too, checks every element with the `contains` of the other collection. If that is a list with thousands of elements, every check means looking through the list. Pour it into a set: `anna.removeAll(new HashSet<>(list))`.

## Finding duplicates

This is where the `boolean` returned by `add` pays off. The task: find all the values in a list that occur more than once, but show each of them once.

```java run
List<String> emails = List.of("a@x.ua", "b@x.ua", "a@x.ua",
        "c@x.ua", "b@x.ua", "a@x.ua");

Set<String> seen = new HashSet<>();
Set<String> repeated = new LinkedHashSet<>();
for (String email : emails) {
    if (!seen.add(email)) repeated.add(email);
}
System.out.println("repeated: " + repeated);

List<String> clean = new ArrayList<>(new LinkedHashSet<>(emails));
System.out.println("no repeats: " + clean);
```
```output
repeated: [a@x.ua, b@x.ua]
no repeats: [a@x.ua, b@x.ua, c@x.ua]
```

One pass, O(n). The naive version with two nested loops would take minutes on hundreds of thousands of addresses; this one is done in a moment.

The last two lines are an idiom worth remembering: run a list through a `LinkedHashSet` to remove the repeats and keep the order. With a `HashSet` the order would be lost.

:::quiz
We are checking for a million words whether each is in a dictionary of 100,000 words. The dictionary has been read into a `List<String>`. What changes if we move it into a `HashSet`?
- [ ] Nothing, `contains` is the same everywhere
- [ ] It gets slower: computing hashes is expensive
- [ ] The answers become different because of hash collisions
- [x] Instead of looking through up to 100,000 words per check there will be roughly one comparison
! `contains` in a list is O(n), up to 10¹¹ comparisons in total. In a `HashSet` it is O(1) on average, about a million in total. Collisions do not affect correctness: inside a bucket `equals` has the last word.
:::

## A set as a memory of where we have been

Recall the couple from the lesson on `StackOverflowError`: the objects referred to each other, and the traversal had no end. The same awaits anyone who walks through a network of links. Pages of a site link to one another, friendship is mutual, a folder may contain a link to its own ancestor.

The remedy is simple: remember where you have already been. A set is made for this, and `add` both asks and records in a single move:

```java run
Map<String, List<String>> links = Map.of(
        "home", List.of("blog", "about us"),
        "blog", List.of("article", "home"),
        "article", List.of("blog", "about us"),
        "about us", List.of("home"));

Set<String> visited = new LinkedHashSet<>();
Deque<String> todo = new ArrayDeque<>();
todo.add("home");
int skipped = 0;
while (!todo.isEmpty()) {
    String page = todo.poll();
    if (!visited.add(page)) {        // already been here
        skipped++;
        continue;
    }
    todo.addAll(links.get(page));
}
System.out.println(visited);
System.out.println("needless visits avoided: " + skipped);
```
```output
[home, blog, about us, article]
needless visits avoided: 4
```

Without `visited` the loop would never end: "home" leads to "blog", and "blog" leads back. With the set every page is visited exactly once. The `todo` queue, meanwhile, sets the order: first everything one step from the start, then everything two steps away. Such a traversal is called **breadth-first search**. Replace `poll()` with `pollLast()`, that is, the queue with a stack, and you get depth-first search.

## TreeSet and its neighbours

`TreeSet` implements `NavigableSet`, so it has the same questions about neighbours as `TreeMap`: `floor`, `ceiling`, `lower`, `higher`. To these it adds `first`, `last`, `pollFirst` (take the smallest) and `descendingSet` (a view in reverse order):

```java run
TreeSet<Integer> free = new TreeSet<>(
        List.of(3, 7, 8, 15, 21, 22));      // free seats

System.out.println("nearest from 10 upwards: " + free.ceiling(10));
System.out.println("nearest up to 10: " + free.floor(10));
System.out.println("first row (1–9): " + free.headSet(10));
System.out.println("from the end: " + free.descendingSet());

System.out.println("sold " + free.pollFirst());
System.out.println(free);
```
```output
nearest from 10 upwards: 15
nearest up to 10: 8
first row (1–9): [3, 7, 8]
from the end: [22, 21, 15, 8, 7, 3]
sold 3
[7, 8, 15, 21, 22]
```

A list sorted after every change would give the same answers, but at a higher price. The tree keeps the order at all times, and every change costs O(log n).

> [!NOTE]
> Sets are compared by contents, regardless of order and class: `new HashSet<>(List.of(1, 2)).equals(new TreeSet<>(List.of(2, 1)))` gives `true`. A set, however, is never equal to a list, even with the same elements: for a list the order is part of the content.

:::exercise Friends in common
The map `friends` leads from a name to a set of friends. Write a method `suggest(friends, name)`: it returns the people worth suggesting to the user `name`. These are friends of the user's friends, except the user and anyone who is already a friend. Return a `TreeSet` so that the names go in alphabetical order.

@hint Collect the friend sets of all the friends into `result` with `addAll`.
@hint At the end remove the extras: `result.removeAll(friends.get(name))` and `result.remove(name)`.
@hint The original sets must not be changed, or a second call will give a different answer.

```java starter
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public class Main {
    static Set<String> suggest(Map<String, Set<String>> friends,
                               String name) {
        return new TreeSet<>();   // TODO
    }

    public static void main(String[] args) {
        Map<String, Set<String>> friends = new HashMap<>();
        friends.put("Ada", Set.of("Ben", "Vira"));
        friends.put("Ben", Set.of("Ada", "Hanna"));
        friends.put("Vira", Set.of("Ada", "Ben", "Hanna", "Dan"));
        friends.put("Hanna", Set.of("Ben", "Vira"));
        friends.put("Dan", Set.of("Vira"));

        System.out.println(suggest(friends, "Ada"));
        System.out.println(suggest(friends, "Dan"));
        System.out.println(suggest(friends, "Vira"));
    }
}
```
```java solution
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public class Main {
    static Set<String> suggest(Map<String, Set<String>> friends,
                               String name) {
        Set<String> result = new TreeSet<>();
        for (String friend : friends.get(name)) {
            result.addAll(friends.get(friend));
        }
        result.removeAll(friends.get(name));
        result.remove(name);
        return result;
    }

    public static void main(String[] args) {
        Map<String, Set<String>> friends = new HashMap<>();
        friends.put("Ada", Set.of("Ben", "Vira"));
        friends.put("Ben", Set.of("Ada", "Hanna"));
        friends.put("Vira", Set.of("Ada", "Ben", "Hanna", "Dan"));
        friends.put("Hanna", Set.of("Ben", "Vira"));
        friends.put("Dan", Set.of("Vira"));

        System.out.println(suggest(friends, "Ada"));
        System.out.println(suggest(friends, "Dan"));
        System.out.println(suggest(friends, "Vira"));
    }
}
```
```output
[Dan, Hanna]
[Ada, Ben, Hanna]
[]
```
:::

## Summary

- A set does not store equal elements; `add` returns `false` if there is one already.
- `HashSet`, `LinkedHashSet` and `TreeSet` are the corresponding maps without values, with the same cost and order.
- Equality is defined by `equals` together with `hashCode`, and in a `TreeSet` by the comparator.
- `addAll`, `retainAll` and `removeAll` give union, intersection and difference, and change the set in place.
- `if (!seen.add(x))` is the shortest way to notice a repeat.

`TreeSet` keeps everything in order. And what if each time you need only the *smallest*? There is a cheaper structure for that, and it fits into an ordinary array.
