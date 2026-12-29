# Inside HashMap

A phone book has a million subscribers. Finding a number by surname in an ordinary list takes half a million comparisons on average. If the list is sorted, binary search manages in twenty. A `HashMap` finds it in about **one**.

One comparison for a million entries, and one for a billion too. It sounds like a con: to find out where an entry lies, do you not have to look somewhere? The trick is that the place of an entry is *computed* from the key itself. In this lesson we take the trick apart to the last bit, and then perform one of our own.

## The idea: the key itself says where it is

Imagine a cloakroom with 16 hooks. If tags are handed out in order, Olena's coat cannot be found without the tag. But if we agree that the hook is computed from the surname (say, the sum of the letter codes modulo 16), no tags are needed. Olena comes along, we do the sum, get 7 and go straight to the seventh hook.

The number comes from the key by way of a method you already know, `hashCode()`. In a `HashMap` the array of hooks is called the **table**, and each hook a **bucket**.

The problem is obvious: two people can get the same hook. This is a **collision**, and it is inevitable, because there are infinitely many keys and only 16 buckets. So a bucket holds a *chain* of entries, and the right one among them is found with `equals`.

```text
table
 ┌────┐
0│    │
 ├────┤   ┌──────────┐   ┌──────────┐
1│  ──┼──►│ Olia → 5 ├──►│ Ihor → 2 │
 ├────┤   └──────────┘   └──────────┘
2│    │
 ├────┤   ┌──────────┐
3│  ──┼──►│ Zoia → 9 │
 ├────┤   └──────────┘
 ⋮
```

This is where the contract between `equals` and `hashCode` comes from: the hash chooses the bucket, `equals` chooses the entry in the bucket. Equal objects with different hashes would end up in different buckets and never meet.

## Your own hash table in forty lines

```java run
public class Main {
    static class SimpleMap<K, V> {
        private static class Node<K, V> {
            final K key;
            V value;
            Node<K, V> next;
            Node(K key, V value, Node<K, V> next) {
                this.key = key;
                this.value = value;
                this.next = next;
            }
        }

        @SuppressWarnings("unchecked")
        private final Node<K, V>[] table = new Node[16];
        private int size;

        private int bucket(Object key) {
            return key.hashCode() & (table.length - 1);
        }

        void put(K key, V value) {
            int i = bucket(key);
            for (Node<K, V> n = table[i]; n != null; n = n.next) {
                if (n.key.equals(key)) {
                    n.value = value;            // the key is already here
                    return;
                }
            }
            table[i] = new Node<>(key, value, table[i]);
            size++;
        }

        V get(Object key) {
            Node<K, V> n = table[bucket(key)];
            while (n != null && !n.key.equals(key)) n = n.next;
            return n == null ? null : n.value;
        }
    }

    public static void main(String[] args) {
        SimpleMap<String, Integer> ages = new SimpleMap<>();
        ages.put("Olena", 34);
        ages.put("Taras", 41);
        ages.put("Olena", 35);
        System.out.println(ages.get("Olena"));
        System.out.println(ages.get("Taras"));
        System.out.println(ages.get("Ghost"));
        System.out.println("entries: " + ages.size);
    }
}
```
```output
35
41
null
entries: 2
```

This is a genuine hash table. It lacks two things that turn a teaching model into an industrial one: it cannot grow, and it trusts the quality of somebody else's `hashCode`. Let us see how `HashMap` copes with these.

## How a bucket is chosen

The first thought is the remainder of a division: `hash % table.length`. But a remainder in Java can be negative, and division is slow anyway. So `HashMap` always keeps the length of the table at a **power of two** and computes the bucket with a single bitwise operation:

```text
index = (n - 1) & hash
```

Recall the lesson on bit tricks. If n = 16, then n − 1 = 15 = `1111` in binary. The mask keeps the four low bits, that is, a number from 0 to 15. The same as a remainder, only faster and with no negatives.

There is a flaw in this: the *high* bits of the hash are not taken into account at all. If the keys differ only in those, they all gather in one bucket. So before applying the mask `HashMap` mixes the high half into the low one:

```java run
int[] keys = {65536, 131072, 196608, 262144, 327680};

for (int key : keys) {
    int h = Integer.hashCode(key);
    int plain = h & 15;
    int spread = (h ^ (h >>> 16)) & 15;
    System.out.println(key + ": unmixed " + plain
            + ", mixed " + spread);
}
```
```output
65536: unmixed 0, mixed 1
131072: unmixed 0, mixed 2
196608: unmixed 0, mixed 3
262144: unmixed 0, mixed 4
327680: unmixed 0, mixed 5
```

Five keys that were heading for one bucket went off to five. The operation `h ^ (h >>> 16)` costs two processor instructions and saves you from a whole class of poor hashes.

:::quiz
Why is the length of a `HashMap` table always a power of two, even if you ask for `new HashMap<>(100)`?
- [ ] The garbage collector requires it
- [ ] So that the entries are kept sorted
- [x] So that the mask `(n - 1) & hash` can replace the remainder of a division
- [ ] Because arrays in Java can only have such lengths
! In binary the number n − 1 consists entirely of ones only for a power of two, and then the mask produces all the indices from 0 to n − 1. For a request of 100 the table gets 128 buckets. Arrays in Java can be of any length.
:::

## How the table grows

Put a thousand entries into 16 buckets, and each will hold a chain of about sixty, and the speed is gone. So `HashMap` watches the **load factor**, 0.75 by default. As soon as there are more entries than 0.75 of the number of buckets, the table **doubles**: 16 → 32 after the thirteenth entry, then 64, 128 and so on.

While doubling, every entry has to be rehoused, because the mask has become one bit longer. And here the power of two bestows some beauty. With one new bit in the mask there are only two options: if that bit of the hash is 0, the entry stays where it is; if it is 1, the entry moves to the right by exactly the old length.

```text
hash = …0 0101   16 buckets: 5   32 buckets: 5
hash = …1 0101   16 buckets: 5   32 buckets: 21 (5 + 16)
```

Rehousing is an expensive operation, O(n), but a rare one. The reasoning is the same as with `ArrayList`: doubling makes `put` cheap *on average*.

Why 0.75? A smaller value would waste memory on empty buckets, a larger one would waste time on long chains. At 0.75 and with a decent hash most buckets are empty or hold a single entry.

> [!TIP]
> If the number of entries is known, set the capacity at once. But remember the 0.75: for a thousand entries `new HashMap<>(1000)` gives 1024 buckets and a threshold of 768, which means one more doubling. Since Java 19 there is a convenient `HashMap.newHashMap(1000)`, which does the sum itself.

## When the hash is bad

And what if `hashCode` always returns the same thing? That does not break the contract! But all the entries fall into one bucket, and the map degenerates into a list. Let us measure how many times `equals` is called per lookup:

```java run
import java.util.HashMap;
import java.util.Map;

public class Main {
    static long equalsCalls;

    static class Key {
        final int id;
        final boolean good;

        Key(int id, boolean good) {
            this.id = id;
            this.good = good;
        }

        @Override
        public int hashCode() { return good ? id : 42; }

        @Override
        public boolean equals(Object other) {
            equalsCalls++;
            return other instanceof Key key && key.id == id;
        }
    }

    static class SmartKey extends Key implements Comparable<SmartKey> {
        SmartKey(int id) { super(id, false); }

        @Override
        public int compareTo(SmartKey o) {
            return Integer.compare(id, o.id);
        }
    }

    static Key make(int kind, int id) {
        return kind == 2 ? new SmartKey(id) : new Key(id, kind == 0);
    }

    public static void main(String[] args) {
        String[] names = {"good hash", "constant hash",
                          "constant hash + Comparable"};
        int n = 2000;
        for (int kind = 0; kind < 3; kind++) {
            Map<Key, Integer> map = new HashMap<>();
            for (int i = 0; i < n; i++) map.put(make(kind, i), i);
            equalsCalls = 0;
            for (int i = 0; i < n; i++) map.get(make(kind, i));
            System.out.println(names[kind] + ": "
                    + equalsCalls / n + " per lookup");
        }
    }
}
```
```output any
good hash: 1 per lookup
constant hash: 1001 per lookup
constant hash + Comparable: 11 per lookup
```

The first line is the "one comparison" we promised. The second is a catastrophe, going through half of the entries. And the third is unexpected: the hash is just as dreadful, yet there are only eleven comparisons.

### The bucket that became a tree

Eleven is roughly the binary logarithm of 2000. So somebody is searching by *halving*. Indeed: since Java 8 a long chain in a bucket turns into a **red-black tree**. There are two conditions:

1. the bucket already holds eight entries and one more is being added;
2. the table has at least **64** buckets. If it has fewer, `HashMap` first tries doubling the table: perhaps it is crowded simply because it is small.

The tree is ordered by hash. When the hashes are equal and the keys implement `Comparable`, the keys themselves are compared, and the search becomes a binary one. If there is nothing to compare the keys by, the tree has to look into both branches, and nothing is gained. And when a bucket is left with six entries or fewer after a doubling, the tree is turned back into a chain.

> [!DEEP]
> The trees were added not for the sake of lazy programmers but for security. In 2011 researchers demonstrated an attack called **hash flooding**: the hash of a string in Java is easy to predict, so an attacker sends a server a request with thousands of parameters whose names all have the same hash. The map degenerates, and a single request keeps the processor busy for minutes. Strings implement `Comparable`, so with trees such an attack yields only a logarithm.

:::quiz
Your key class has a `hashCode` that returns the constant 1, and `equals` is correct. What can be said about a `HashMap` with such keys?
- [ ] Entries will get lost, `get` will return `null`
- [x] The answers will be correct, but a lookup will turn into a scan
- [ ] The second `put` will always replace the first
- [ ] The map will throw an exception about a broken contract
! The contract requires equal hashes for equal objects, but does not forbid different ones to share a hash. So everything is correct, just slow. Only an `equals` that returns `true` would replace the first entry.
:::

## There is no order

When you traverse a `HashMap`, you go bucket by bucket. The order depends on the hashes and on the length of the table, and it may change after any addition:

```java run
Map<String, Integer> prices = new HashMap<>();
prices.put("bread", 32);
prices.put("milk", 45);
prices.put("apples", 28);
prices.put("cheese", 210);
for (Map.Entry<String, Integer> e : prices.entrySet()) {
    System.out.println(e.getKey() + " " + e.getValue());
}
```
```output any
bread 32
milk 45
apples 28
cheese 210
```

The worst of it is that the order often *looks* constant: you run it ten times, and it is always the same. Then you add a thirteenth product, the table doubles, and a test that relied on the order fails. If you need an order, take a map that promises one. Those are the subject of the next lesson.

Two more peculiarities. A `null` key is allowed, and its hash is taken to be zero. And `null` is allowed as a value, so `get(key) == null` does not mean that the key is absent: for that there is `containsKey`.

> [!WARNING]
> Do not change an object while it is a key. Its hash will change, the entry will stay in the old bucket, and it will be looked for in a new one. It has not gone anywhere, it takes up memory, but it cannot be found. Keys should be immutable things: strings, numbers, an `enum`, records with immutable fields.

## Methods that save lines

A lot of work with maps has the same shape: "if the key is not there yet, do one thing, and if it is, do another". `Map` has ready-made methods with lambdas for this:

```java run
String[] words = {"cat", "seal", "dog", "cow", "swan", "rat"};

// how many words of each length
Map<Integer, Integer> count = new TreeMap<>();
for (String w : words) count.merge(w.length(), 1, Integer::sum);
System.out.println(count);

// the words themselves, grouped by first letter
Map<Character, List<String>> groups = new TreeMap<>();
for (String w : words) {
    groups.computeIfAbsent(w.charAt(0), k -> new ArrayList<>())
          .add(w);
}
System.out.println(groups);

// a fallback value and conditional adding
System.out.println(count.getOrDefault(9, 0));
System.out.println(count.putIfAbsent(3, 100));
System.out.println(count);
```
```output
{3=4, 4=2}
{c=[cat, cow], d=[dog], r=[rat], s=[seal, swan]}
0
4
{3=4, 4=2}
```

- `merge(key, 1, Integer::sum)`: if the key is not there, store 1; if it is, add 1 to the old value. The notation `Integer::sum` is a method reference, the same as `(a, b) -> a + b`.
- `computeIfAbsent(key, k -> …)`: if the key is not there, create a value with the lambda and store it. It returns the value in any case, so you can attach `.add` to it straight away.
- `putIfAbsent` returns the *old* value, or `null` if there was none.

The example uses a `TreeMap` so that the output is ordered. The methods are the same in all maps.

> [!NOTE]
> `HashMap` is not designed for several threads. Two simultaneous `put`s can lose an entry, and a doubling during somebody else's read can show incomplete data. For threads there is `ConcurrentHashMap`, and we will get to it.

:::exercise Anagrams
The words "now" and "won" are made of the same letters, that is, they are anagrams. Group an array of words by anagram and print only the groups that have more than one word, each on a line of its own in the format `[now, won]`. The groups go in the order in which their first word appears, the words inside in the order of appearance.

@hint Anagrams have the same key: the letters of the word sorted alphabetically. Explain it to the computer like this: `char[] letters = w.toCharArray(); Arrays.sort(letters); String key = new String(letters);`.
@hint To have the groups in order of appearance, take a `LinkedHashMap`: the interface is the same, and the order is stable.
@hint Why not `char[]` as a key? Because arrays are compared by reference, not by contents.

```java starter
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class Main {
    public static void main(String[] args) {
        String[] words = {"now", "listen", "night", "won",
                          "silent", "winter", "thing"};
        Map<String, List<String>> groups = new LinkedHashMap<>();
        // TODO: fill groups

        for (List<String> group : groups.values()) {
            if (group.size() > 1) System.out.println(group);
        }
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class Main {
    public static void main(String[] args) {
        String[] words = {"now", "listen", "night", "won",
                          "silent", "winter", "thing"};
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String word : words) {
            char[] letters = word.toCharArray();
            Arrays.sort(letters);
            String key = new String(letters);
            groups.computeIfAbsent(key, k -> new ArrayList<>())
                  .add(word);
        }

        for (List<String> group : groups.values()) {
            if (group.size() > 1) System.out.println(group);
        }
    }
}
```
```output
[now, won]
[listen, silent]
[night, thing]
```
:::

## Summary

- `HashMap` computes the bucket from the hash of the key, `(n - 1) & (h ^ (h >>> 16))`, and then searches inside it with `equals`.
- When there are more entries than 75% of the number of buckets, the table doubles, so operations cost O(1) on average.
- Long chains (more than eight entries, from 64 buckets up) become trees, which protects against bad hashes and attacks.
- The order of traversal is not guaranteed, keys must not be changed, `null` is allowed.
- `merge`, `computeIfAbsent` and `getOrDefault` replace most of the "is this key already there" checks.

We gained speed at the price of order. The next two maps bring the order back, each in its own way, and with one of them we will build a real cache in ten lines.
