# Concurrent collections

`HashMap` is not meant for several threads. The documentation says so, and it is easy to let that go in one ear and out the other, because it usually "seems to work". Let us see how exactly it does not:

```java run jvm
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class Main {
    static int fill(Map<Integer, Integer> map) throws InterruptedException {
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            int from = t * 5_000;
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 5_000; i++) map.put(from + i, i);
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        return map.size();
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("HashMap:           " + fill(new HashMap<>()));
        System.out.println("ConcurrentHashMap: "
                + fill(new ConcurrentHashMap<>()));
    }
}
```
```output any
HashMap:           14327
ConcurrentHashMap: 20000
```

All the keys are different, no thread overwrites another's, and still thousands of entries have vanished. Two threads put their nodes into the same empty bucket, and the second wiped out the first. Or one was resizing the table while another was still writing to the old one. Even the size itself is counted by `HashMap` with an ordinary `++size`, which loses increments just as `visits++` does. There is no exception, there is just no data.

The first idea that comes to mind is to wrap the map in a lock. Let us see why that is not enough, and then work out how `ConcurrentHashMap` manages almost without locks.

## Why synchronizedMap is not enough

`Collections.synchronizedMap(map)` returns a wrapper in which every method runs under one monitor. The map no longer gets corrupted, but two troubles remain.

**The queue.** There is one lock for everything: a thread reading the key "Lviv" waits for one writing "Odesa", even though their buckets have nothing in common.

**Compound actions.** Each method is atomic on its own, but code usually takes several steps:

```java
Map<String, Integer> visits = Collections.synchronizedMap(new HashMap<>());

Integer old = visits.get(city);              // lock taken and released
visits.put(city, old == null ? 1 : old + 1); // taken again, too late
```

Between the two lines another thread has time to do the same, and one visit disappears. It is the familiar read-modify-write race, only now a whole map plays the part of the variable. Iteration has to be protected by hand too, with a `synchronized (visits) { … }` block around the entire loop, or you will get a `ConcurrentModificationException`.

## A lock per bucket, not per map

Recall how a `HashMap` is built: an array of buckets, each with a chain of nodes or a tree. `ConcurrentHashMap` is built the same way, but at every step it looks for the cheapest way not to get in others' way.

```text
table
 [0] ─→ null            put: CAS(null → node), no lock
 [1] ─→ (Lviv) ─→ (Odesa)
          ↑ put: synchronized on this node
 [2] ─→ null
 [3] ─→ (Kyiv)          get: just read, no lock
```

- **Reading** never takes a lock. The value and the reference to the next node are `volatile`, so `get` walks the chain and sees fresh values.
- **Writing to an empty bucket** is a single CAS. If it fails, someone got there first, and we try another way.
- **Writing to a non-empty bucket** takes `synchronized` on the *first node* of that very bucket. The rest of the table is free.
- **Resizing** is done together: a thread that comes across a table in the middle of moving house helps to carry the buckets instead of waiting.

A well-filled map has thousands of buckets, so two threads are unlikely to meet at the same one. That is why the map is said to *scale*: more cores, more work per second.

> [!NOTE]
> In Java 7 and earlier the map was divided into segments, 16 by default, each with a lock of its own. Old articles and job interviews still talk about those segments. Since Java 8 they are gone, and the constructor parameter `concurrencyLevel` remains only as a hint about the initial size.

## Compound actions in one call

A map whose every method is safe does not protect you from a race *between* methods. So `ConcurrentHashMap` offers atomic "combined" operations. The whole logic is passed in as a function and runs while the bucket belongs to us.

```java run jvm
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        String[] pages = {
            "cat naps cat purrs",
            "dog naps",
            "cat or dog naps"
        };
        ConcurrentMap<String, Integer> words = new ConcurrentHashMap<>();

        Thread[] threads = new Thread[pages.length];
        for (int t = 0; t < pages.length; t++) {
            String page = pages[t];
            threads[t] = new Thread(() -> {
                for (String word : page.split(" ")) {
                    words.merge(word, 1, Integer::sum);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(new TreeMap<>(words));
    }
}
```
```output
{cat=3, dog=2, naps=3, or=1, purrs=1}
```

`merge(key, 1, Integer::sum)` reads like this: if the key is missing, put 1; if it is there, replace the old value with the sum. Here is the whole family:

| Method | When it calls the function |
|---|---|
| `putIfAbsent(k, v)` | no function; puts if absent |
| `computeIfAbsent(k, f)` | only if the key is missing |
| `computeIfPresent(k, f)` | only if the key is present |
| `compute(k, f)` | always; the old value may be `null` |
| `merge(k, v, f)` | if the key is present, otherwise puts `v` |
| `replace(k, old, new)` | no function; replaces if `old` is still there (by `equals`) |

If the function returns `null`, the entry is removed (and `computeIfAbsent` simply does not create one). The most useful in everyday work is `computeIfAbsent`: people use it to build caches ("compute once") and maps of lists.

```java run
ConcurrentHashMap<String, String> cache = new ConcurrentHashMap<>();
Function<String, String> slow = key -> {
    System.out.println("computing for " + key);
    return key.toUpperCase(Locale.ROOT);
};
System.out.println(cache.computeIfAbsent("java", slow));
System.out.println(cache.computeIfAbsent("java", slow));
System.out.println(cache.putIfAbsent("java", "other"));
System.out.println(cache);
```
```output
computing for java
JAVA
JAVA
JAVA
{java=JAVA}
```

`ConcurrentHashMap` promises that for a missing key the function runs exactly once, even if ten threads came for it. Nine will wait for the tenth one's result.

> [!WARNING]
> The function runs while holding the bucket's lock. So it must be short and must **not touch the same map**. A long network request inside `computeIfAbsent` blocks everyone who lands in the same bucket, and a recursive update ends in `IllegalStateException: Recursive update` or a hang.

:::quiz
The code is `if (!map.containsKey(id)) map.put(id, createSession(id));`, where `map` is a `ConcurrentHashMap`. What can go wrong?
- [ ] Nothing, both methods are thread-safe
- [ ] The map will be corrupted internally
- [x] Two threads create two sessions, and one of them works with a session that is no longer in the map
- [ ] `put` throws a `ConcurrentModificationException`
! The structure of the map is intact, it is the logic that is broken: both threads saw "missing", both created one. The last `put` overwrote the previous. The cure is `map.computeIfAbsent(id, key -> createSession(key))`.
:::

## Why there is no null

`HashMap` allows `null` both as a key and as a value, while `ConcurrentHashMap` throws a `NullPointerException` at either. This is no oversight. If `get(key)` returned `null`, what would it mean: that the key is missing, or that it maps to `null`? With a `HashMap` you can ask again through `containsKey`. But a concurrent map may have been changed between the two questions, so the answer to the second no longer says anything about the first. Forbidding `null` makes `get` unambiguous: `null` means the key was not there.

## A collection that changes before your eyes

What about iteration? Promising an exact snapshot is expensive, and throwing a `ConcurrentModificationException` is pointless, since changes are normal here. So the iterators are **weakly consistent**. They:

- never throw a `ConcurrentModificationException`;
- return each element at most once;
- *may* show changes made after the iteration began, or may not.

```java run
ConcurrentMap<Integer, String> map = new ConcurrentHashMap<>();
for (int i = 1; i <= 5; i++) map.put(i, "n" + i);

for (Integer key : map.keySet()) {
    if (key % 2 == 0) map.remove(key);   // HashMap would throw here
}
System.out.println(map.size() + " " + map.containsKey(4));
```
```output
3 false
```

For the same reason `size()` is approximate too. The map counts its elements the way `LongAdder` does: in cells that are then added up. While the map is being changed, the answer means "there were about this many a moment ago". The condition `if (map.size() < 100) map.put(…)` will not enforce a limit; for limits there is the semaphore. For large maps there is `mappingCount()`, which returns a `long`.

:::quiz
While a `ConcurrentHashMap` is being iterated over, another thread adds a new key. Will the iterator see it?
- [ ] Yes, definitely
- [ ] No, the iterator walks a snapshot taken at the beginning
- [ ] There will be a `ConcurrentModificationException`
- [x] Unknown: it depends on whether it has already passed the bucket in question
! The iterator goes through the table bucket by bucket. If the key lands ahead of it, it will be seen; if behind, it will not. It is `CopyOnWriteArrayList` that takes a snapshot, and weakly consistent iterators throw no exceptions. Code that iterates over a concurrent map has to be ready for both outcomes.
:::

There is a set as well: `ConcurrentHashMap.newKeySet()`. It is the same map with only its keys showing.

## CopyOnWriteArrayList: a copy for every write

A list of event listeners: they are added once at start-up and iterated over thousands of times. For this profile there is a radical solution. `CopyOnWriteArrayList` holds an ordinary array and **never changes it**. Each `add` copies the whole array, appends the element and swaps the reference with a single write. Recognise it? It is the same immutable snapshot in a `volatile` field from the lesson on `ReadWriteLock`.

```java run
List<String> listeners = new CopyOnWriteArrayList<>(List.of("log", "sound"));

for (String listener : listeners) {
    System.out.println("event → " + listener);
    if (listener.equals("log")) listeners.add("vibration");
}
System.out.println(listeners);

Iterator<String> iterator = listeners.iterator();
iterator.next();
try {
    iterator.remove();
} catch (UnsupportedOperationException e) {
    System.out.println("a snapshot cannot be changed");
}
```
```output
event → log
event → sound
[log, sound, vibration]
a snapshot cannot be changed
```

The listener added in the middle of the iteration did not show up in it: the loop walks the old array. Reading costs nothing, but writing copies everything. A thousand `add` calls in a row to such a list mean about half a million copied references. Many elements and frequent changes are not for it.

## ConcurrentSkipListMap: order without a tree

`TreeMap` keeps its keys sorted thanks to a red-black tree. Rebalancing re-hangs nodes in several places at once, and doing that without one big lock is very hard. So the sorted concurrent map is built on a different structure, a **skip list**.

```text
level 2:  3 ─────────────────→ 21 ──────────→ ∅
level 1:  3 ───────→ 9 ──────→ 21 ──────────→ ∅
level 0:  3 → 5 → 7 → 9 → 14 → 21 → 27 → 30 → ∅
```

At the bottom is an ordinary sorted list. Above it run sparser "express lines": each node is promoted to a higher level at random. Looking for 27, we take the express to 21, go down and make one step. On average that gives O(log n), the same as a tree. And an insertion changes only a few neighbouring references, each through a CAS.

```java run
NavigableMap<Integer, String> stops = new ConcurrentSkipListMap<>();
stops.put(900, "Poltava");
stops.put(730, "Kyiv");
stops.put(1115, "Kharkiv");

System.out.println(stops);
System.out.println("after 8:00 → " + stops.ceilingEntry(800));
System.out.println("before 10:00 → " + stops.headMap(1000).values());
```
```output
{730=Kyiv, 900=Poltava, 1115=Kharkiv}
after 8:00 → 900=Poltava
before 10:00 → [Kyiv, Poltava]
```

Its twin among sets is called `ConcurrentSkipListSet`.

## Which to choose

| You need | Collection |
|---|---|
| A map for several threads | `ConcurrentHashMap` |
| The same, but sorted | `ConcurrentSkipListMap` |
| A set | `ConcurrentHashMap.newKeySet()` |
| A small list, almost only read | `CopyOnWriteArrayList` |
| A queue without waiting | `ConcurrentLinkedQueue` |
| A queue that can wait | `BlockingQueue`, the next lesson |
| Data that never changes | `List.of`, `Map.copyOf` |

> [!TIP]
> When declaring a variable, write `ConcurrentMap` or `ConcurrentHashMap` rather than just `Map`. The `Map` interface has `merge` and `compute` too, but does not promise that they are atomic. The type in the signature gives fair warning to whoever reads the code.

:::exercise An index for a book
Three threads read one page each. Build an index: for each word, the set of numbers of the pages where it occurs. Print the words in alphabetical order, one per line, in the format `word: [1, 3]`, with the pages in ascending order.

Complete the method `index`. The map and the sets have to withstand several threads working at once.

@hint `computeIfAbsent(word, w -> …)` creates the set for a new word and also returns it, so `.add(page)` can be appended straight away.
@hint `new ConcurrentSkipListSet<>()` is thread-safe and keeps the order by itself.

```java starter jvm
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;

public class Main {
    static final ConcurrentMap<String, Set<Integer>> book =
            new ConcurrentSkipListMap<>();

    static void index(int page, String text) {
        // TODO: add each word to the index
    }

    public static void main(String[] args) throws InterruptedException {
        String[] pages = {"thread lock queue", "lock atom", "queue thread atom thread"};
        Thread[] threads = new Thread[pages.length];
        for (int t = 0; t < pages.length; t++) {
            int page = t + 1;
            String text = pages[t];
            threads[t] = new Thread(() -> index(page, text));
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        book.forEach((word, where) -> System.out.println(word + ": " + where));
    }
}
```
```java solution jvm
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;

public class Main {
    static final ConcurrentMap<String, Set<Integer>> book =
            new ConcurrentSkipListMap<>();

    static void index(int page, String text) {
        for (String word : text.split(" ")) {
            book.computeIfAbsent(word, w -> new ConcurrentSkipListSet<>())
                    .add(page);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        String[] pages = {"thread lock queue", "lock atom", "queue thread atom thread"};
        Thread[] threads = new Thread[pages.length];
        for (int t = 0; t < pages.length; t++) {
            int page = t + 1;
            String text = pages[t];
            threads[t] = new Thread(() -> index(page, text));
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        book.forEach((word, where) -> System.out.println(word + ": " + where));
    }
}
```
```output
atom: [2, 3]
lock: [1, 2]
queue: [1, 3]
thread: [1, 3]
```
:::

> [!DEEP]
> The exercise uses a `ConcurrentSkipListMap`, and there is a subtlety here. Its `computeIfAbsent` does not guarantee that the function is called only once: two threads may each create a set, but only one gets into the map, and both threads receive that one. The spare empty set goes to the garbage collector. If the function opened a file, this would already be a problem, whereas `ConcurrentHashMap` does give that guarantee.

## Summary

- `ConcurrentHashMap` reads without locks, writes to an empty bucket through a CAS and to an occupied one under a lock on its first node.
- Safe methods do not make a sequence of them safe. For "check and change" use `merge`, `compute`, `computeIfAbsent`.
- `null` is forbidden because otherwise `get` would be ambiguous. `size()` is approximate, iterators are weakly consistent.
- `CopyOnWriteArrayList` is for rare changes and frequent iteration, `ConcurrentSkipListMap` for when you need order.

One last collection remains, the most important for the architecture of programs: a queue that can make both the taker and the giver wait.
