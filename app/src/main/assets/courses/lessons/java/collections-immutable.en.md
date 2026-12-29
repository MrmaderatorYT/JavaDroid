# Immutable collections, views and Collections

The class `Team` takes care of its data. The field is private, there is no setter, there is only a method that lets you look at the line-up:

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class Team {
        private final List<String> players = new ArrayList<>();

        void join(String name) {
            if (players.size() == 3) {
                throw new IllegalStateException("the team is full");
            }
            players.add(name);
        }

        List<String> players() { return players; }
    }

    public static void main(String[] args) {
        Team team = new Team();
        team.join("Iryna");
        team.join("Marko");

        List<String> list = team.players();
        list.add("Extra 1");
        list.add("Extra 2");
        list.remove("Iryna");
        System.out.println(team.players());
    }
}
```
```output
[Marko, Extra 1, Extra 2]
```

The "no more than three" rule has been bypassed and the captain thrown out, yet nobody broke anything in the class `Team`. The method gave away not a list but the *keys to it*. The word `final` did not help: it forbids replacing the reference, not the contents.

There are several ways out, each with a flavour of its own: a copy, a view and an immutable collection. People confuse them all the time, so let us sort everything out.

## A view: a window with bars

`Collections.unmodifiableList(list)` returns a wrapper. It reads from the original and answers any attempt to change something with an `UnsupportedOperationException`:

```java run
List<String> original = new ArrayList<>(List.of("a", "b"));
List<String> view = Collections.unmodifiableList(original);
List<String> copy = List.copyOf(original);

try {
    view.add("c");
} catch (UnsupportedOperationException e) {
    System.out.println("not through the window");
}

original.add("c");            // but the owner can
System.out.println("view: " + view);
System.out.println("copy: " + copy);
```
```output
not through the window
view: [a, b, c]
copy: [a, b]
```

That is the whole difference between a **view** and a **copy**. A view is a window: there are no elements in it, and you see what is going on in the room *now*. A copy is a photograph: the room lives on, the picture does not change.

For `Team` either of the two will do. A view is cheap, O(1), and always fresh. A copy costs O(n), but the reader can keep it in peace, with no fear of changes behind their back. The word *unmodifiable* means "you cannot change it", not "nobody will change it".

:::quiz
A method returns `Collections.unmodifiableList(items)`. The caller received a list of 5 elements and kept it. A minute later there were 6 in the list. Why?
- [ ] Somebody managed to call `add` on the wrapper
- [x] The class added an element to its `items`, and the wrapper shows the current contents
- [ ] `unmodifiableList` blocks only removal
- [ ] That is impossible, the list is immutable
! The wrapper does not store elements, it redirects reading to the original. The owner changes the list directly, and that is visible through the window. To give away a snapshot you need `List.copyOf(items)`.
:::

## True immutability: List.of

The methods `List.of`, `Set.of` and `Map.of` create collections that have no owner. Nobody can change them, because there is neither a method for it nor a hidden original. `List.copyOf` and the other `copyOf` methods make the same kind of collection from an existing one, and if that one is *already* immutable, they simply return it without copying.

This family has a strict character:

```java run
List<String> colors = List.of("blue", "yellow");
try {
    colors.set(0, "red");
} catch (UnsupportedOperationException e) {
    System.out.println("set: you cannot even replace");
}
try {
    List.of("a", null);
} catch (NullPointerException e) {
    System.out.println("I do not accept null");
}
try {
    System.out.println(colors.contains(null));
} catch (NullPointerException e) {
    System.out.println("nor even questions about null");
}
try {
    Set.of("a", "b", "a");
} catch (IllegalArgumentException e) {
    System.out.println("Set.of: " + e.getMessage());
}
```
```output
set: you cannot even replace
I do not accept null
nor even questions about null
Set.of: duplicate element: a
```

The last case is surprising: should a set not silently skip a repeat? But `Set.of` is meant for a list of things *written in the code*. If the same thing stands there twice, it is almost certainly a slip, and it is better to say so at once.

> [!WARNING]
> The collection is immutable, but its elements are not. `List.of(new StringBuilder("a"))` will not let you replace the builder with another one, yet anybody can append letters to it. Immutability "all the way down" is possible only if the elements are immutable too.

### A map written in the code

`Map.of` takes keys and values alternately: key, value, key, value. The overloads go up to ten pairs. When there are more pairs, or when you want to see where one ends and the next begins, use `Map.ofEntries`:

```java run
Map<String, Integer> small = Map.of("January", 31, "February", 28);
Map<String, Integer> clear = Map.ofEntries(
        Map.entry("January", 31),
        Map.entry("February", 28));

System.out.println(small.equals(clear));
System.out.println(small.get("February"));
System.out.println(new TreeMap<>(small));
```
```output
true
28
{February=28, January=31}
```

The map is wrapped in a `TreeMap` just for printing. The reason will become clear right now.

### An order that changes on purpose

Run this example several times:

```java run jvm
Set<String> letters = Set.of("a", "b", "c", "d", "e", "f");
System.out.println(letters);
```
```output any
[e, f, a, b, c, d]
```

The order is different time after time, although the data is the same. `HashSet` does not promise an order either, but in practice it is stable, and people start relying on it. The authors of `Set.of` decided not to let that happen: at start-up the JVM picks a random number, the **salt**, and it affects the order of traversal. A hidden dependency will break on your own desk, not after a Java update at the client's.

> [!DEEP]
> Immutability also saves memory. `List.of(…)` with one or two elements is an object with two fields and no array at all. And `Set.of` and `Map.of` keep their elements simply in an array with open addressing: if a cell is taken, look in the next one. There are no nodes at all, unlike in `HashMap`.

## Arrays.asList: neither one thing nor the other

There is another old acquaintance. It looks like `List.of` but behaves quite differently:

```java run
String[] array = {"a", "b", "c"};
List<String> list = Arrays.asList(array);

list.set(0, "X");
System.out.println(Arrays.toString(array));
array[1] = "Y";
System.out.println(list);

try {
    list.add("d");
} catch (UnsupportedOperationException e) {
    System.out.println("adding is not allowed");
}
```
```output
[X, b, c]
[X, Y, c]
adding is not allowed
```

`Arrays.asList` is a *view of an array*. You can replace elements, and the changes are visible on both sides. You cannot change the length, because an array does not grow. So if you want an ordinary list from an array, wrap it: `new ArrayList<>(Arrays.asList(array))`.

Let us bring it all together:

| | `set` | `add` | `null` | Others' changes visible |
|---|---|---|---|---|
| `new ArrayList<>(x)` | yes | yes | yes | no |
| `Collections.unmodifiableList(x)` | no | no | as in `x` | **yes** |
| `Arrays.asList(array)` | **yes** | no | yes | **yes** |
| `list.subList(a, b)` | yes | yes | as in `list` | replacements only |
| `List.copyOf(x)`, `List.of(…)` | no | no | **no** | no |

Java is full of windows in general: `map.keySet()`, `map.values()`, `treeMap.headMap(…)`, `list.reversed()`. They all work on the same principle. `map.values().removeIf(v -> v == 0)` really does remove entries from the map, and that is a handy technique, not an accident.

## Immutable by default

Why is the advice to reach for immutable collections first? The reasons are the same as for immutable classes:

- there is no need to copy them "just in case" when passing them to somebody else's method;
- they are safe to read from many threads;
- they are fit to be map keys and set elements: if the elements themselves are immutable too, the hash will not change;
- the reader of the code does not have to hunt for the place where the list is changed.

A typical path for data is this: collected in an `ArrayList`, given away as `List.copyOf`. In records and constructors it is done at the entrance, and then both sides are protected:

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    record Order(String client, List<String> items) {
        Order {
            items = List.copyOf(items);
        }
    }

    public static void main(String[] args) {
        List<String> cart = new ArrayList<>(List.of("tea", "honey"));
        Order order = new Order("Solomiia", cart);
        cart.clear();                   // the basket is empty now
        System.out.println(order);
        try {
            order.items().add("television");
        } catch (UnsupportedOperationException e) {
            System.out.println("the order has already been placed");
        }
    }
}
```
```output
Order[client=Solomiia, items=[tea, honey]]
the order has already been placed
```

:::quiz
What does this code print?
`Integer[] a = {3, 1, 2}; List<Integer> l = Arrays.asList(a); Collections.sort(l); System.out.println(a[0]);`
- [ ] 3: the list was sorted, the array stayed as it was
- [x] 1: the list is a view of the array, so the array itself was sorted
- [ ] Nothing: `sort` throws an `UnsupportedOperationException`
- [ ] A compilation error
! Sorting only *replaces* elements, which `Arrays.asList` allows, and the changes are written straight into the array. There would be an exception for `List.of(3, 1, 2)`: there even replacing is forbidden.
:::

## A toolbox: Collections

The class `Collections` (with an "s" at the end, not to be confused with the interface `Collection`) gathers static methods for everyday needs:

```java run
List<Integer> n = new ArrayList<>(List.of(5, 2, 8, 2, 9));

Collections.sort(n);
System.out.println(n + " max=" + Collections.max(n));
Collections.reverse(n);
System.out.println(n);
Collections.swap(n, 0, 4);
System.out.println(n);
Collections.rotate(n, 2);               // a circular shift
System.out.println(n);
System.out.println("twos: " + Collections.frequency(n, 2));
System.out.println(Collections.nCopies(3, "la"));

List<Integer> one = new ArrayList<>(List.of(1, 2, 3, 4, 5));
List<Integer> two = new ArrayList<>(one);
Collections.shuffle(one, new Random(42));
Collections.shuffle(two, new Random(42));
System.out.println("same shuffle: " + one.equals(two));
```
```output
[2, 2, 5, 8, 9] max=9
[9, 8, 5, 2, 2]
[2, 8, 5, 2, 9]
[2, 9, 2, 8, 5]
twos: 2
[la, la, la]
same shuffle: true
```

A shuffle with a given seed is repeatable: the same `Random(42)` gives the same order. In tests, and in games where a round has to be replayed, this is a godsend. Without the second argument the order is new every time.

> [!NOTE]
> `nCopies(1000, "la")` does not take up a thousand cells: inside there is one reference and a number. This is a view too, only of something that does not exist.

### Synchronised wrappers

One more family of wrappers, `Collections.synchronizedList`, `synchronizedMap` and so on, takes a lock around *every* call. Is that enough to work from several threads? Alas, no. Each separate method is safe, but a *sequence* of them is not:

```java
List<String> list = Collections.synchronizedList(new ArrayList<>());

if (!list.isEmpty()) {          // the lock was taken and released
    // here another thread could take the last element
    list.remove(0);             // and we get an exception
}
```

The same goes for traversal: the documentation requires you to hold the lock yourself for the whole duration of a for-each, `synchronized (list) { … }`. That is why today people more often take `ConcurrentHashMap` and other collections designed for threads. A separate lesson is devoted to them.

:::exercise An immutable timetable
The class `Schedule` stores a map "day → list of lessons". At present it gives everything away. Make it immutable:

1. the constructor copies the map *together with the lists*, so that later changes from outside have no effect;
2. the method `lessons(day)` returns a list that cannot be changed, and for an unknown day an empty immutable list.

@hint Build a new `HashMap` in the constructor: go through `entrySet()` and put in `List.copyOf(entry.getValue())`.
@hint `Map.copyOf(source)` alone is not enough: it copies the map, but the lists inside remain somebody else's.
@hint For an unknown day: `getOrDefault(day, List.of())`.

```java starter
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Main {
    static class Schedule {
        private final Map<String, List<String>> days;

        Schedule(Map<String, List<String>> source) {
            days = source;                       // TODO
        }

        List<String> lessons(String day) {
            return days.get(day);                // TODO
        }
    }

    public static void main(String[] args) {
        Map<String, List<String>> draft = new HashMap<>();
        draft.put("Mon", new ArrayList<>(List.of("algebra", "chemistry")));
        Schedule schedule = new Schedule(draft);

        draft.get("Mon").add("singing");
        draft.put("Tue", new ArrayList<>(List.of("dancing")));

        System.out.println(schedule.lessons("Mon"));
        System.out.println(schedule.lessons("Tue"));
        try {
            schedule.lessons("Mon").clear();
            System.out.println("wiped!");
        } catch (UnsupportedOperationException e) {
            System.out.println("protected");
        }
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Main {
    static class Schedule {
        private final Map<String, List<String>> days;

        Schedule(Map<String, List<String>> source) {
            days = new HashMap<>();
            for (Map.Entry<String, List<String>> e : source.entrySet()) {
                days.put(e.getKey(), List.copyOf(e.getValue()));
            }
        }

        List<String> lessons(String day) {
            return days.getOrDefault(day, List.of());
        }
    }

    public static void main(String[] args) {
        Map<String, List<String>> draft = new HashMap<>();
        draft.put("Mon", new ArrayList<>(List.of("algebra", "chemistry")));
        Schedule schedule = new Schedule(draft);

        draft.get("Mon").add("singing");
        draft.put("Tue", new ArrayList<>(List.of("dancing")));

        System.out.println(schedule.lessons("Mon"));
        System.out.println(schedule.lessons("Tue"));
        try {
            schedule.lessons("Mon").clear();
            System.out.println("wiped!");
        } catch (UnsupportedOperationException e) {
            System.out.println("protected");
        }
    }
}
```
```output
[algebra, chemistry]
[]
protected
```
:::

## Summary

- `Collections.unmodifiableX` is a view: you cannot change anything through it, but changes to the original are visible.
- `List.of` and `List.copyOf` give truly immutable collections; they do not tolerate `null`, and `Set.of` does not tolerate repeats either.
- `Arrays.asList` is a view of an array: replacing is allowed, adding is not.
- The traversal order of `Set.of` and `Map.of` deliberately changes from launch to launch.
- Give immutable things to the outside and copy at the entrance: that way both sides are protected.
- `Collections` has ready-made `sort`, `shuffle`, `reverse`, `frequency` and other small conveniences.

We have looked at all the main collections one by one. What remains is to put them into a single picture and learn to choose without hesitation.
