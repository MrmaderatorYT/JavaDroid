# LinkedHashMap, TreeMap and an LRU cache

Trains leave at 8:15, 9:40, 12:05 and 17:30. The clock says 10:20. Which is the next one?

`HashMap` knows the exact answer to "is there a train at 9:40?" and is utterly helpless with ours. The hash of 10:20 has nothing in common with the hash of 12:05, and "nearest" does not exist for it. We paid for speed with order. It is time to find out how much it costs to get the order back, and what kinds of order there are.

There are two: the order of **history** (who came when) and the order of **value** (who is greater). `LinkedHashMap` is in charge of the first, `TreeMap` of the second.

## LinkedHashMap: a memory of history

This is an ordinary `HashMap` in which the entries are also linked to one another in a chain, as in a `LinkedList`:

```text
buckets             the chain in insertion order
┌───┐
│ 0 │──► B
├───┤                head ─► A ⇄ B ⇄ C ◄─ tail
│ 1 │
├───┤               (the same entry objects,
│ 2 │──► C ─► A      just with two more references)
└───┘
```

It searches the same way, through the buckets. But it traverses along the chain, so the order is always the same, the order of insertion:

```java run
Map<String, String> menu = new LinkedHashMap<>();
menu.put("starter", "borscht");
menu.put("main", "varenyky");
menu.put("drink", "uzvar");

menu.put("starter", "broth");      // an update keeps its place
System.out.println(menu);

menu.remove("main");
menu.put("main", "deruny");        // but this is a new entry
System.out.println(menu);
```
```output
{starter=broth, main=varenyky, drink=uzvar}
{starter=broth, drink=uzvar, main=deruny}
```

The price is two extra references per entry. For most programs it is imperceptible, so `LinkedHashMap` is a good choice whenever a map is *shown* to a person or compared in tests. Traversing it is even slightly faster: there is no need to look into empty buckets.

## Access order and the LRU cache

The constructor has an unusual third parameter:

```java
new LinkedHashMap<>(16, 0.75f, true);   // accessOrder = true
```

With it the chain shows not "who came when" but "who was last *used* when". Every `get` or `put` moves the entry to the end. So the one at the beginning is always the one that has gone unmentioned for the longest. Is that not just what a cache needs?

A cache keeps the results of expensive work so as not to do it a second time. But memory is finite, and in the chapter on `OutOfMemoryError` we agreed that a cache without a limit is a leak. When the room runs out, somebody has to be thrown out. The **LRU** strategy (least recently used) says: throw out the one that has not been used for the longest time. The guess is simple: what was needed just now will be needed again soon.

`LinkedHashMap` has foreseen this too. After every addition it calls the protected method `removeEldestEntry` and asks: "Here is the eldest entry, shall I throw it out?" The default answer is `false`. Let us override it:

```java run
import java.util.LinkedHashMap;
import java.util.Map;

public class Main {
    static class LruCache<K, V> extends LinkedHashMap<K, V> {
        private final int limit;

        LruCache(int limit) {
            super(16, 0.75f, true);
            this.limit = limit;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
            return size() > limit;
        }
    }

    public static void main(String[] args) {
        LruCache<String, String> cache = new LruCache<>(3);
        cache.put("Kyiv", "+21");
        cache.put("Lviv", "+17");
        cache.put("Odesa", "+25");
        System.out.println(cache.keySet());

        cache.get("Kyiv");                  // somebody asked for Kyiv
        System.out.println(cache.keySet());

        cache.put("Sumy", "+19");           // somebody has to go
        System.out.println(cache.keySet());
    }
}
```
```output
[Kyiv, Lviv, Odesa]
[Lviv, Odesa, Kyiv]
[Odesa, Kyiv, Sumy]
```

Kyiv was added first, but the access saved it, and Lviv was thrown out. Ten lines, and every operation is O(1). This is a case where extending a library class is appropriate: the class itself invites you to override this particular method.

> [!WARNING]
> In access mode `get` *changes* the map, although it looks like reading. So calling `cache.get(key)` while traversing `cache.keySet()` throws a `ConcurrentModificationException`, and two threads that are "only reading" can break the chain. Traverse with `entrySet()`: reading a value from an entry does not touch the order.

:::quiz
An LRU cache for 2 entries (the class `LruCache` from the lesson). These calls are made: `put(a)`, `put(b)`, `get(a)`, `put(c)`, `get(b)`, `put(d)`. What is left?
- [ ] `b` and `d`
- [x] `c` and `d`
- [ ] `a` and `d`
- [ ] `a` and `c`
! After `get(a)` the eldest is `b`, so `put(c)` throws it out: `a` and `c` remain. The call `get(b)` finds nothing and does not change the order. Then `put(d)` throws out the eldest, that is, `a`. What remains is `c` and `d`.
:::

## TreeMap: always in ascending order

`TreeMap` has neither buckets nor hashes. Its entries are arranged in a **binary search tree**. There is one rule: everything to the left of a node is smaller than it, everything to the right is larger.

```text
                 12:05
               /       \
           8:15         17:30
               \
               9:40

search 9:40:  < 12:05 → left
              > 8:15  → right
              = 9:40  → found in three steps
```

Every comparison discards a whole subtree, roughly half of the remaining entries. For a million entries about twenty steps are enough. This is **O(log n)**: when n doubles, only one step is added.

There is a subtlety. If you add keys that are already sorted, each new one will go to the right of the previous one, and the tree will stretch into a chain. That is why `TreeMap` is not a plain tree but a **red-black** one. Every node is painted one of two colours, and two main rules apply: a red node never has red children, and every path from the root down has the same number of black ones. It follows that the longest path is at most twice as long as the shortest. When an addition breaks the rules, the tree makes a few **rotations** and repaints:

```text
before: 1                 after:     2
         \                          / \
          2      rotation          1   3
           \      ─────►
            3
```

The order of traversal does not change, and the height stays logarithmic, however hard you try to spoil it.

> [!NOTE]
> The same tree works inside overcrowded `HashMap` buckets. Two structures, one idea.

## Questions only a tree can answer

Back to the train. `TreeMap` implements the interface `NavigableMap`, with methods about neighbours. We will keep the departure time in a `LocalTime`: an immutable class for the time of day that knows how to compare itself.

```java run
TreeMap<LocalTime, String> trains = new TreeMap<>();
trains.put(LocalTime.of(12, 5), "Poltava");
trains.put(LocalTime.of(8, 15), "Lviv");
trains.put(LocalTime.of(17, 30), "Odesa");
trains.put(LocalTime.of(9, 40), "Kharkiv");

LocalTime now = LocalTime.of(10, 20);
System.out.println("next:        " + trains.ceilingEntry(now));
System.out.println("just left:   " + trains.floorEntry(now));
System.out.println("first:       " + trains.firstKey());
System.out.println("before noon: "
        + trains.headMap(LocalTime.of(12, 0)));
System.out.println("after 23:    "
        + trains.ceilingEntry(LocalTime.of(23, 0)));
```
```output
next:        12:05=Poltava
just left:   09:40=Kharkiv
first:       08:15
before noon: {08:15=Lviv, 09:40=Kharkiv}
after 23:    null
```

The names are easy to remember with the help of a room. You are holding a balloon at the height `key`:

| Method | Looks for | If there is an exact match |
|---|---|---|
| `floorKey` | the largest ≤ key | returns it |
| `ceilingKey` | the smallest ≥ key | returns it |
| `lowerKey` | the largest < key | skips it |
| `higherKey` | the smallest > key | skips it |

There are also `headMap`, `tailMap` and `subMap` for ranges. All of them return a *view*: nothing is copied, and `trains.headMap(noon).clear()` really does remove the morning trains from the timetable. By default the lower bound is included and the upper one is not, but there are variants with explicit flags.

### A table of ranges

An unexpectedly frequent use of `floorEntry` is scales. What discount does a given purchase earn? Instead of a ladder of `if`s we write down the *beginning* of each range:

```java run
TreeMap<Integer, Integer> discounts = new TreeMap<>();
discounts.put(0, 0);
discounts.put(500, 5);
discounts.put(2000, 10);
discounts.put(10_000, 15);

for (int sum : new int[]{120, 500, 1999, 45_000}) {
    int percent = discounts.floorEntry(sum).getValue();
    System.out.println(sum + " UAH → " + percent + "%");
}
```
```output
120 UAH → 0%
500 UAH → 5%
1999 UAH → 5%
45000 UAH → 15%
```

When the rules change, a line of data changes, not the code.

:::quiz
A `TreeMap<Integer, String>` contains the keys 10, 20 and 30. Which call returns 20?
- [ ] `lowerKey(20)`
- [ ] `ceilingKey(21)`
- [x] `floorKey(29)`
- [ ] `higherKey(20)`
! `floorKey(29)` looks for the largest key not greater than 29, which is 20. `lowerKey(20)` is strictly less, so 10. `ceilingKey(21)` and `higherKey(20)` look upwards and give 30.
:::

## An order of your own and its trap

Keys are compared either by their own `compareTo` or by a comparator passed to the constructor. Here is a phone book that does not care about letter case:

```java run
Map<String, String> phones =
        new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
phones.put("Taras", "11-22");
phones.put("anna", "33-44");
phones.put("TARAS", "55-66");
System.out.println(phones);
System.out.println(phones.get("tArAs"));

Map<String, Integer> byLength =
        new TreeMap<>(Comparator.comparing(String::length));
byLength.put("cat", 1);
byLength.put("dog", 2);
byLength.put("seal", 3);
System.out.println(byLength);
```
```output
{anna=33-44, Taras=55-66}
55-66
{cat=2, seal=3}
```

The first map did what we wanted: to it "TARAS" and "Taras" are the same subscriber. The value was updated, and the old key stayed. But in the second one the dog has vanished! More precisely, the cat got its value. The comparator compares only the length, so to it "cat" and "dog" are *equal*, and equal keys cannot live twice.

Remember: when it looks for a key, `TreeMap` **never calls `equals`**. Equality for it means `compare(a, b) == 0`. So a comparator has to distinguish everything you consider different. Here `.thenComparing(Comparator.naturalOrder())` would have helped: when the lengths are equal, compare the words themselves.

> [!TIP]
> For the same reason a `TreeMap` with natural ordering does not accept a `null` key: there is nothing to compare it with, and `put(null, …)` ends in a `NullPointerException`.

:::quiz
Why is it dangerous to rank products by price with a `new TreeMap<Integer, String>()` (price → name)?
- [ ] `TreeMap` cannot compare numbers without a comparator
- [ ] Traversing such a map does not guarantee any order
- [x] Two products with the same price have equal keys, and the second will push out the first
- [ ] A lookup by price will cost O(n)
! Keys in any map are unique, but prices repeat. The solution is to store a *list* of names under each price (`computeIfAbsent`), or to take a `TreeSet` of products with a comparator that also compares the name when prices are equal. Numbers have a natural order, so a comparator is not required, and traversal and lookup are both fine here.
:::

## Which map to take

- The order does not matter: `HashMap`, O(1), the least memory of the three.
- You need the order of appearance or a cache: `LinkedHashMap`, O(1), slightly more memory.
- You need sorting, neighbours or ranges: `TreeMap`, O(log n).
- The keys are `enum` constants: `EnumMap`, which we discussed earlier.

Do not take a `TreeMap` merely to print the keys alphabetically once. It is cheaper to collect everything in a `HashMap` and sort at the end. The tree pays off when the order is needed *all the time* while the data keeps changing.

:::exercise Who was on duty
People on duty change over at certain hours. The map `shifts` stores the start time of each shift (in minutes from midnight) and a name. Write a method `onDuty(shifts, minute)` that returns the name of the person on duty at that minute. If the minute is earlier than the first shift of the day, the person on duty is the one who started *last* the day before, that is, the last one in the map.

@hint The shift that began latest but no later than `minute` is `floorEntry(minute)`.
@hint If `floorEntry` returned `null`, take `lastEntry()`.

```java starter
import java.util.TreeMap;

public class Main {
    static String onDuty(TreeMap<Integer, String> shifts, int minute) {
        return shifts.get(minute);   // TODO
    }

    public static void main(String[] args) {
        TreeMap<Integer, String> shifts = new TreeMap<>();
        shifts.put(8 * 60, "Hanna");
        shifts.put(14 * 60, "Petro");
        shifts.put(20 * 60 + 30, "Lesia");

        System.out.println(onDuty(shifts, 8 * 60));
        System.out.println(onDuty(shifts, 13 * 60 + 59));
        System.out.println(onDuty(shifts, 23 * 60));
        System.out.println(onDuty(shifts, 3 * 60));
    }
}
```
```java solution
import java.util.Map;
import java.util.TreeMap;

public class Main {
    static String onDuty(TreeMap<Integer, String> shifts, int minute) {
        Map.Entry<Integer, String> shift = shifts.floorEntry(minute);
        if (shift == null) shift = shifts.lastEntry();
        return shift.getValue();
    }

    public static void main(String[] args) {
        TreeMap<Integer, String> shifts = new TreeMap<>();
        shifts.put(8 * 60, "Hanna");
        shifts.put(14 * 60, "Petro");
        shifts.put(20 * 60 + 30, "Lesia");

        System.out.println(onDuty(shifts, 8 * 60));
        System.out.println(onDuty(shifts, 13 * 60 + 59));
        System.out.println(onDuty(shifts, 23 * 60));
        System.out.println(onDuty(shifts, 3 * 60));
    }
}
```
```output
Hanna
Hanna
Lesia
Lesia
```
:::

## Summary

- `LinkedHashMap` remembers the order of insertion and, with `accessOrder = true`, the order of use.
- An LRU cache is a `LinkedHashMap` in access mode plus an overridden `removeEldestEntry`.
- `TreeMap` keeps its keys sorted in a red-black tree: O(log n) per operation.
- `floorEntry`, `ceilingEntry`, `headMap` and `subMap` answer questions about neighbours and ranges.
- Equality in a `TreeMap` is defined by the comparator: `compare == 0` means the same key.

Leave a map with nothing but its keys, and you get a set. The next lesson is about those, and it will be easier than it seems: you already know how they work.
