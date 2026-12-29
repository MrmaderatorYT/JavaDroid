# The collections map and iterators

So far we have managed with two ways of keeping many things: an array when the number is known, and an `ArrayList` when it is not. Let us take a task where that is not enough. There is a log of visits to a website, a million lines with names. The questions are simple:

- how many *different* visitors were there?
- who came most often?
- who came first of all, and who came last?

With a list, the first question means looking through all the previous names for every name: a million times a million comparisons. We need a structure that keeps repeats out *by itself*. For the second, a structure that gives a number for a name instantly. All of this has already been written, lives in the package `java.util` and is called the **Collections Framework**.

Before we take each structure apart, let us look at the map.

## The tree of interfaces

The library separates two things: *what* a collection can do (an interface) and *how* it does it (a class).

```text
Iterable                   can be traversed with for-each
└── Collection             add, remove, contains, size
    ├── List               has an order and indices
    │     ArrayList, LinkedList
    ├── Set                no repeats
    │     HashSet, LinkedHashSet, TreeSet
    └── Queue              a queue: take the next one
        │     PriorityQueue
        └── Deque          a queue with two ends
              ArrayDeque, LinkedList

Map                        key → value (a separate tree!)
      HashMap, LinkedHashMap, TreeMap
```

`Map` stands apart, and that is no oversight. A collection stores *elements*, a map stores *pairs*. What should `add(x)` do in a map, if an entry takes two? So `Map` does not extend `Collection`, but it can show itself as a collection in three ways: `keySet()`, `values()` and `entrySet()`.

Let us answer the questions from the beginning of the lesson:

```java run
String[] log = {"Olia", "Ivan", "Olia", "Zoia", "Ivan", "Olia"};

Set<String> unique = new LinkedHashSet<>();
Map<String, Integer> visits = new LinkedHashMap<>();
for (String name : log) {
    unique.add(name);
    visits.put(name, visits.getOrDefault(name, 0) + 1);
}

System.out.println("different: " + unique.size() + " " + unique);
System.out.println("visits: " + visits);

for (Map.Entry<String, Integer> entry : visits.entrySet()) {
    if (entry.getValue() > 1) {
        System.out.println(entry.getKey() + " keeps coming back");
    }
}
```
```output
different: 3 [Olia, Ivan, Zoia]
visits: {Olia=3, Ivan=2, Zoia=1}
Olia keeps coming back
Ivan keeps coming back
```

The set silently dropped the repeats. The map counted the visits: `getOrDefault` returns the value for a key, or a fallback if the key is not there yet.

### A common language

Everything under `Collection` understands the same set of words: `add`, `remove`, `contains`, `size`, `isEmpty`, `clear`. There are also "bulk" operations on whole collections: `addAll`, `removeAll`, `retainAll`, `containsAll`. On top of that, almost every class has a constructor that accepts any other collection. So moving data from one structure into another takes one line:

```java run
List<Integer> raw = List.of(30, 10, 20, 10, 30);

Set<Integer> sorted = new TreeSet<>(raw);      // no repeats
Deque<Integer> line = new ArrayDeque<>(sorted); // now a queue
line.removeFirst();
List<Integer> result = new ArrayList<>(line);
result.addAll(raw);
System.out.println(sorted + " " + line);
System.out.println(result);

Integer[] array = result.toArray(new Integer[0]);
System.out.println(array.length);
```
```output
[10, 20, 30] [20, 30]
[20, 30, 30, 10, 20, 10, 30]
7
```

Only the *references* are copied; the elements themselves are shared. The last lines show the way back to an array: `toArray` needs a sample from which to learn the type, because erasure means the collection does not remember it.

> [!NOTE]
> Not every collection allows everything in the interface. The documentation calls the methods that change the contents **optional**: `List.of(1, 2).add(3)` compiles and throws an `UnsupportedOperationException` at run time. Java has no separate interface for "read-only collections".

## Program to an interface

In the example there is `Set<String>` on the left and `new LinkedHashSet<>()` on the right. Why are they not the same? The type of a variable is a promise about *which properties we use*. We need the absence of repeats, and the type `Set` says exactly that. `LinkedHashSet` is a technical decision that can be changed tomorrow in one place.

This is most noticeable in method parameters:

```java
int countLong(ArrayList<String> words) { … }   // only ArrayList
int countLong(List<String> words) { … }        // any list
int countLong(Collection<String> words) { … }  // a set as well
int countLong(Iterable<String> words) { … }    // anything iterable
```

Accept the most general type that is *enough* for the job. If a method only goes through the elements, a `Collection` will do. If it uses an index, it needs a `List`.

> [!NOTE]
> The rule does not mean hiding everything behind `Collection`. When you return a result, being specific is actually useful: `List` says that the order matters, and `Set` that there are no repeats. An interface tells the reader about meaning.

## How for-each works

The loop `for (String name : unique)` goes through a set that has no indices at all. How does it know where the next element is? It does not. It asks an **iterator**.

The interface `Iterable` has one required method: `iterator()`. It returns an `Iterator` object with two main methods: `hasNext()` ("is there any more?") and `next()` ("give me the next one"). The compiler turns a for-each into an ordinary `while`:

```java run
List<String> days = List.of("Mon", "Tue", "Wed");

for (String day : days) System.out.print(day + " ");
System.out.println();

Iterator<String> it = days.iterator();
while (it.hasNext()) {
    String day = it.next();
    System.out.print(day + " ");
}
System.out.println();
```
```output
Mon Tue Wed 
Mon Tue Wed 
```

An iterator is a bookmark. There is one book (the collection), but there can be as many bookmarks as you like, and each remembers its own place. That is why two nested loops over the same list do not get in each other's way.

:::quiz
Why is the state of the traversal ("where are we now") kept in a separate `Iterator` object rather than in the collection itself?
- [ ] So that the collection takes less memory
- [ ] Because interfaces cannot have fields
- [x] So that several loops can traverse one collection at the same time, each from its own place
- [ ] So that a collection can be traversed only once
! If the position lived in the collection, an inner loop would throw the outer one off. Every call to `iterator()` gives a new independent bookmark, so you can traverse as many times as you like.
:::

## A collection of your own for for-each

The interface is open to everyone. Implement `Iterable`, and your class will work in for-each on a par with the standard ones. Let us make a range of numbers. It stores no elements at all; it computes them as it goes:

```java run
import java.util.Iterator;
import java.util.NoSuchElementException;

public class Main {
    static class Range implements Iterable<Integer> {
        private final int from, to, step;

        Range(int from, int to, int step) {
            this.from = from;
            this.to = to;
            this.step = step;
        }

        @Override
        public Iterator<Integer> iterator() {
            return new Iterator<>() {
                private int next = from;        // the bookmark

                @Override
                public boolean hasNext() { return next < to; }

                @Override
                public Integer next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    int result = next;
                    next += step;
                    return result;
                }
            };
        }
    }

    public static void main(String[] args) {
        Range tens = new Range(10, 40, 10);
        for (int n : tens) System.out.print(n + " ");
        System.out.println();
        for (int a : tens) {
            for (int b : tens) System.out.print(a + b + " ");
        }
        System.out.println();
    }
}
```
```output
10 20 30 
20 30 40 30 40 50 40 50 60 
```

The iterator's contract is worth following to the letter. `hasNext()` only *asks* and changes nothing: it may be called twice in a row. And `next()` without a next element must throw a `NoSuchElementException`, not return `null` or zero.

## When a collection changes during a traversal

In the lesson on loops we saw that you must not remove from a list inside a for-each. Now let us work out why.

```java run
List<String> tasks = new ArrayList<>(
        List.of("code", "spam", "test", "spam", "release"));
try {
    for (String task : tasks) {
        if (task.equals("spam")) tasks.remove(task);
    }
} catch (ConcurrentModificationException e) {
    System.out.println("traversal aborted: " + tasks);
}
```
```output
traversal aborted: [code, test, spam, release]
```

After the removal all the elements to the right moved one step over, and the bookmark knows nothing about it. The iterator would either skip an element or run off the edge. `ArrayList` prefers a loud error to a quiet one.

The mechanism is simple. The list has a counter, `modCount`, which grows with every change of structure, that is, with every addition or removal. Replacing an element with `set` does not change the structure. The iterator remembers the counter when it is created and compares it on every `next()`. No match means a `ConcurrentModificationException`. This behaviour is called **fail-fast**. Despite the word *concurrent* in the name, no second thread is needed: we managed it all by ourselves.

> [!WARNING]
> Fail-fast is a best effort, not a guarantee. If you remove the *last but one* element, `hasNext()` sees that the position equals the new size, and the loop quietly ends without looking at the last one. Do not build logic on catching this exception: all it does is report a bug in the code.

There are two right ways. Either remove *through the iterator*, which then updates its own bookmark, or hand the whole job to the method `removeIf`:

```java run
List<String> first = new ArrayList<>(
        List.of("code", "spam", "test", "spam", "release"));
Iterator<String> it = first.iterator();
while (it.hasNext()) {
    if (it.next().equals("spam")) it.remove();
}
System.out.println(first);

List<String> second = new ArrayList<>(
        List.of("code", "spam", "test", "spam", "release"));
boolean changed = second.removeIf(task -> task.equals("spam"));
System.out.println(second + " " + changed);
```
```output
[code, test, release]
[code, test, release] true
```

`removeIf` takes a lambda with a condition: "remove everyone for whom this is true". It is not only shorter but also faster. The iterator shifts the tail of the array after every removal, while `removeIf` first marks the unwanted elements and then compacts the array in a single pass.

:::quiz
`for (String s : list) { if (s.isEmpty()) list.remove(s); }` passed all the tests, but crashed at a user's end with a `ConcurrentModificationException`. How is that possible?
- [ ] The user has a different version of Java where this code is forbidden
- [x] In the tests there was no empty string, or it was the last but one
- [ ] The exception arises only when there is a second thread
- [ ] `remove` sometimes does not change `modCount` on large lists
! If there is nothing to remove, everything works. If the last but one element is removed, the loop ends before the iterator compares the counter. Anywhere else, the following `next()` detects the change. No second thread is needed for that.
:::

### ListIterator: walking both ways

Lists have a more powerful bookmark. A `ListIterator` can move backwards (`hasPrevious`, `previous`), knows the index and lets you replace and insert elements as you go:

```java run
List<String> words = new ArrayList<>(List.of("I", "love", "java"));
ListIterator<String> it = words.listIterator();
while (it.hasNext()) {
    int index = it.nextIndex();
    String word = it.next();
    if (word.equals("java")) it.set("Java");
    if (index == 0) it.add("really");
}
System.out.println(words);

while (it.hasPrevious()) System.out.print(it.previous() + " ");
System.out.println();
```
```output
[I, really, love, Java]
Java love really I 
```

## Sequenced collections: the first and the last

The third question remains: who was first and who was last. For a long time the answer in Java depended on the class: `list.get(list.size() - 1)`, `deque.getLast()`, and for a `LinkedHashSet` you had to go through the whole set. Java 21 added a common interface, **`SequencedCollection`**, for everything that has a defined order. Lists, deques, `LinkedHashSet` and `TreeSet` implement it, and maps have a relative of it, `SequencedMap`:

```java run jvm
List<String> list = new ArrayList<>(List.of("a", "b", "c"));
System.out.println(list.getFirst() + " " + list.getLast());
System.out.println(list.reversed());

LinkedHashSet<String> set = new LinkedHashSet<>(list);
System.out.println(set.getLast() + " " + set.reversed());

LinkedHashMap<String, Integer> map = new LinkedHashMap<>();
map.put("one", 1);
map.put("two", 2);
System.out.println(map.lastEntry() + " " + map.reversed());
```
```output
a c
[c, b, a]
c [c, b, a]
two=2 {two=2, one=1}
```

The method `reversed()` copies nothing. It returns a *view* of the same collection in reverse order: change the list, and the view changes. Views will get a conversation of their own.

> [!TIP]
> In Android projects these methods are available only on systems whose library already has them. On an older phone `list.getFirst()` ends in the `NoSuchMethodError` from the previous chapter. For compatibility write `list.get(0)`.

:::exercise Every other one
Write a class `EveryOther` that wraps a `List<String>` and lets a for-each loop visit only the elements with indices 0, 2, 4 and so on. Do not create new lists: the iterator has to take the elements straight from the wrapped list. `next()` without a next element must throw a `NoSuchElementException`.

@hint One field is enough for the iterator: the index of the next element.
@hint `hasNext()` is `index < source.size()`, and `next()` increases the index by 2.

```java starter
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

public class Main {
    static class EveryOther implements Iterable<String> {
        private final List<String> source;

        EveryOther(List<String> source) { this.source = source; }

        @Override
        public Iterator<String> iterator() {
            return source.iterator();   // TODO
        }
    }

    public static void main(String[] args) {
        List<String> days = new ArrayList<>(
                List.of("Mon", "Tue", "Wed", "Thu", "Fri"));
        EveryOther odd = new EveryOther(days);
        for (String day : odd) System.out.println(day);
        days.clear();
        try {
            odd.iterator().next();
        } catch (NoSuchElementException e) {
            System.out.println("empty");
        }
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

public class Main {
    static class EveryOther implements Iterable<String> {
        private final List<String> source;

        EveryOther(List<String> source) { this.source = source; }

        @Override
        public Iterator<String> iterator() {
            return new Iterator<>() {
                private int index;

                @Override
                public boolean hasNext() {
                    return index < source.size();
                }

                @Override
                public String next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    String result = source.get(index);
                    index += 2;
                    return result;
                }
            };
        }
    }

    public static void main(String[] args) {
        List<String> days = new ArrayList<>(
                List.of("Mon", "Tue", "Wed", "Thu", "Fri"));
        EveryOther odd = new EveryOther(days);
        for (String day : odd) System.out.println(day);
        days.clear();
        try {
            odd.iterator().next();
        } catch (NoSuchElementException e) {
            System.out.println("empty");
        }
    }
}
```
```output
Mon
Wed
Fri
empty
```
:::

## Summary

- An interface says what a collection can do: `List` keeps an order, `Set` lets no repeats in, `Queue` and `Deque` hand out the next one, `Map` leads from a key to a value.
- Variables and parameters are declared by interface; the concrete class appears only next to `new`.
- For-each works with everything that implements `Iterable`; the position is kept by a separate iterator object.
- Changing a collection during a traversal usually gives a `ConcurrentModificationException`. Remove with `removeIf` or `Iterator.remove`.
- Java 21 gave ordered collections the common methods `getFirst`, `getLast` and `reversed`.

We have the map. Now let us take apart, screw by screw, the most used class on it, `ArrayList`.
