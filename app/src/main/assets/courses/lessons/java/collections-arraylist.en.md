# Inside ArrayList

An array in Java has a fixed length: create it for 10 elements, and an eleventh will not fit. An `ArrayList` takes as many as you like. Yet inside it there is... an ordinary array. How do you make a stretchy list out of a material that does not stretch?

The answer is simple, but an interesting question about cost hides behind it. If the array is stretched by copying, adding a million elements ought to be terribly expensive. In fact it costs almost nothing. Let us find out why.

## Two fields

Leaving the details aside, the whole of `ArrayList` rests on two fields:

```java
Object[] elementData;   // an array larger than necessary
int size;               // how many cells are really occupied
```

The length of the array is called the **capacity**, and `size` is what the method `size()` returns. While the capacity is larger than the size, `add` simply writes into the next free cell:

```text
size = 5, capacity = 10

  0   1   2   3   4   5   6   7   8   9
┌───┬───┬───┬───┬───┬───┬───┬───┬───┬───┐
│ • │ • │ • │ • │ • │   │   │   │   │   │
└─┼─┴─┼─┴─┼─┴─┼─┴─┼─┴───┴───┴───┴───┴───┘
  ▼   ▼   ▼   ▼   ▼   ▲
 objects in the heap  the next one goes here
```

The cells hold *references*, not the objects themselves. Hence the type `Object[]`: because of generic erasure the list does not know at run time whether it holds strings or dates.

The method `get(i)` takes `elementData[i]`. That is one action whether the list has ten elements or ten million. We say that access by index costs **O(1)**, meaning the same for any size.

## Let us write our own

The best way to understand a structure is to build it with your own hands. Here is a simplified but working list:

```java run
import java.util.Arrays;

public class Main {
    static class SimpleList<E> {
        private Object[] data = new Object[2];
        private int size;

        void add(E value) {
            if (size == data.length) {
                int bigger = data.length + (data.length >> 1);
                data = Arrays.copyOf(data, bigger);
                System.out.println("  grew to " + bigger);
            }
            data[size++] = value;
        }

        @SuppressWarnings("unchecked")
        E get(int index) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException(
                        "index " + index + ", size " + size);
            }
            return (E) data[index];
        }

        E remove(int index) {
            E old = get(index);
            int tail = size - index - 1;
            System.arraycopy(data, index + 1, data, index, tail);
            data[--size] = null;            // hold nothing extra
            return old;
        }

        int size() { return size; }
    }

    public static void main(String[] args) {
        SimpleList<String> list = new SimpleList<>();
        for (String s : new String[]{"a", "b", "c", "d", "e"}) {
            System.out.println("add " + s);
            list.add(s);
        }
        System.out.println("removed " + list.remove(1));
        for (int i = 0; i < list.size(); i++) {
            System.out.print(list.get(i) + " ");
        }
        System.out.println();
        try {
            list.get(4);
        } catch (IndexOutOfBoundsException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
add a
add b
add c
  grew to 3
add d
  grew to 4
add e
  grew to 6
removed b
a c d e 
index 4, size 4
```

Two lines here are easy to forget. The first is the index check in `get`. Without it `get(4)` would return `null` from an empty cell instead of an error: the array really does have six places. The second is `data[--size] = null` on removal. If we only decreased `size`, the array would go on holding a reference to the removed object, and the garbage collector could not take it away. That is a small memory leak, and the real `ArrayList` guards against it in the same way.

## One and a half times

When there is no room, `ArrayList` creates a new array roughly **1.5 times** as large and copies everything there. An empty `new ArrayList<>()` allocates no cells at first and gets ten with the first `add`. After that the capacity grows like this: 10, 15, 22, 33, 49, 73, 109…

Why *multiply* rather than add, say, 10 cells each time? Let us count how many elements have to be copied to collect a million:

```java run
int n = 1_000_000;

long copiedPlus = 0;
for (int capacity = 10; capacity < n; capacity += 10) {
    copiedPlus += capacity;
}

long copiedTimes = 0;
int growths = 0;
for (int capacity = 10; capacity < n; capacity += capacity >> 1) {
    copiedTimes += capacity;
    growths++;
}

System.out.println("+10 each time: " + copiedPlus);
System.out.println("times 1.5:     " + copiedTimes
        + ", growths " + growths);
```
```output
+10 each time: 49999500000
times 1.5:     2430972, growths 29
```

Fifty billion copies against two and a half million. By adding a constant amount we grow a hundred thousand times, dragging an ever longer tail along each time, O(n²) in total. By multiplying we grow 29 times, and the sum of all the copying is only a few times larger than `n` itself.

So *most* calls to `add` cost one action, and once in a while there is an expensive one. If you spread its price over all the cheap ones, each `add` accounts for a constant amount of work: in our case fewer than three copies per element. This is called an **amortised** cost of O(1). It is like a yearly travel pass: you pay a lot at once, but it comes to pennies a day.

> [!DEEP]
> Why 1.5 and not 2? A larger factor means less copying but more empty space: right after doubling, half the array stands idle. One and a half is a compromise in which no more than about a third is wasted. The formula `old + (old >> 1)` does not even need multiplication by a fraction: a right shift divides by two.

:::quiz
A single call to `add` on a list of a million elements may copy the whole million. Why, then, do we say that `add` at the end costs O(1)?
- [ ] Because `System.arraycopy` copies instantly, whatever the length
- [ ] Because Java reserves room for a million elements in advance
- [x] Because such calls happen less and less often, and on average each `add` accounts for a constant amount of work
- [ ] That is a mistake: in fact `add` costs O(n)
! The O(1) here is amortised. After growing to a million and a half, the next half a million additions need no copying and "pay back" what was spent. `arraycopy` really is fast, but its time grows with the length.
:::

### When the size is known in advance

If you know there will be a hundred thousand elements, say so at once: `new ArrayList<>(100_000)`. Not a single growth will happen. For a list that already exists there is `ensureCapacity(n)`, and if a list has grown and will not change any more, `trimToSize()` cuts off the empty tail. Both methods belong to the class `ArrayList` itself and are not in the `List` interface, so the variable has to be declared as `ArrayList`.

> [!WARNING]
> Capacity is not size. After `new ArrayList<>(100)` the list is *empty*, and `list.set(0, x)` throws an `IndexOutOfBoundsException`. The room has been prepared, but there are no elements in it.

## Inserting and removing in the middle

An array has no holes. To insert an element at the beginning, you have to move *all* the others by one cell. Inserting closer to the end moves fewer of them:

```text
add(1, X)
before:  A   B   C   D   _
              ╲   ╲   ╲
after:   A   X   B   C   D
```

So `add(0, x)` and `remove(0)` cost **O(n)**. To feel the difference, let us count the shifts for two ways of emptying a list:

```java run
int n = 100_000;

long shiftsFromStart = 0;
for (int size = n; size > 0; size--) shiftsFromStart += size - 1;

long shiftsFromEnd = 0;     // remove(size - 1) shifts nothing

System.out.println("from the start: " + shiftsFromStart);
System.out.println("from the end:   " + shiftsFromEnd);

List<Integer> list = new ArrayList<>();
for (int i = 0; i < 5; i++) list.add(i);
while (!list.isEmpty()) {
    System.out.print(list.remove(list.size() - 1) + " ");
}
System.out.println();
```
```output
from the start: 4999950000
from the end:   0
4 3 2 1 0 
```

Five billion against zero. So if you need a queue, where things are taken from the front, `ArrayList` is a poor choice, and the right one appears in the next lesson. As a *stack*, though, where only the end is in use, it is excellent.

And if you need to remove many elements by a condition, remember `removeIf`: it compacts the array in one pass, O(n) for the whole job.

## A trap: remove(int) or remove(Object)

One of the best-known traps in Java lives in lists of numbers. The method `remove` is overloaded: it takes either an *index* or an *element*.

```java run
List<Integer> numbers = new ArrayList<>(List.of(10, 20, 30, 2));

numbers.remove(2);                      // index 2
System.out.println(numbers);

numbers.remove(Integer.valueOf(2));     // element 2
System.out.println(numbers);

System.out.println(numbers.remove(Integer.valueOf(99)));
```
```output
[10, 20, 2]
[10, 20]
false
```

The literal `2` has type `int`, so the compiler chooses `remove(int index)`: an exact match always beats autoboxing. To remove the number itself, you have to pass an object. With strings there is no such ambiguity, and that is why the trap always waits where it has been forgotten.

There is a difference in cost too. Removal by object first *searches* for it from the beginning, calling `equals`, and only then shifts the tail. That is O(n) in any case. `contains` and `indexOf` search in the same way.

:::quiz
The list `ids` has type `List<Integer>` and contains `[5, 6, 7]`. What happens after `ids.remove(5)`?
- [ ] The list becomes `[6, 7]`
- [ ] Nothing, `false` is returned
- [x] An `IndexOutOfBoundsException`: there is no element with index 5
- [ ] A compilation error because of the ambiguity
! `5` is an `int`, so `remove(int index)` is called, and the list has only indices 0–2. There is no ambiguity: an overload without boxing takes priority. To remove the number five, write `ids.remove(Integer.valueOf(5))`.
:::

## subList: a window, not a copy

`list.subList(from, to)` returns the part of the list from `from` inclusive to `to` *exclusive*. The important thing is that no new cells appear. It is a **view**: a small object that remembers an offset and a length and turns to the original.

```java run
List<String> days = new ArrayList<>(List.of(
        "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"));

List<String> weekend = days.subList(5, 7);
weekend.set(0, "SATURDAY");
System.out.println(days);

days.subList(1, 4).clear();             // cut out the middle
System.out.println(days);

try {
    System.out.println(weekend.size());
} catch (ConcurrentModificationException e) {
    System.out.println("the old window is no longer valid");
}
```
```output
[Mon, Tue, Wed, Thu, Fri, SATURDAY, Sun]
[Mon, Fri, SATURDAY, Sun]
the old window is no longer valid
```

Changes pass through the window in both directions. The second example is a useful idiom: `subList(a, b).clear()` cuts out a range with a single shift. And the third is a reminder of the limit: if the original is structurally changed *behind the window's back*, the window becomes invalid.

> [!TIP]
> There is a subtler trap as well. A small window holds a reference to the whole big list, so keeping `huge.subList(0, 10)` for a long time means not letting a million elements go. If you need an independent part, copy it: `new ArrayList<>(huge.subList(0, 10))`.

## How much it weighs

For a list of a million `Integer`s the array of references takes about 4 MB (references in HotSpot are usually 4 bytes, compressed), and every `Integer` object another 16 bytes. Together that is about 20 MB against 4 MB for an `int[]`. For most programs this is a trifle. For processing images or sound it is a reason to go back to primitive arrays.

Here is an overview:

| Operation | Cost | Why |
|---|---|---|
| `get(i)`, `set(i, x)` | O(1) | one cell |
| `add(x)` at the end | O(1) amortised | an occasional growth |
| `remove(size - 1)` | O(1) | nothing to shift |
| `add(0, x)`, `remove(0)` | O(n) | everything shifts |
| `contains`, `indexOf`, `remove(Object)` | O(n) | a search from the beginning |

:::exercise Inserting into SimpleList
Add the method `add(int index, E value)` to the simplified list: it inserts an element before the one at position `index`. The allowed indices are from 0 to `size` *inclusive* (inserting at the very end). For other indices throw an `IndexOutOfBoundsException` with the text `index I`, where I is the index passed in. Do not forget to grow the array if it is full.

@hint Check the index before making any changes, or the list will be left half changed.
@hint The shift to the right: `System.arraycopy(data, index, data, index + 1, size - index)`. The method works correctly even when the regions overlap.

```java starter
import java.util.Arrays;

public class Main {
    static class SimpleList<E> {
        private Object[] data = new Object[2];
        private int size;

        void add(int index, E value) {
            // TODO: check, grow, shift
            data[size++] = value;
        }

        @Override
        public String toString() {
            return Arrays.toString(Arrays.copyOf(data, size));
        }
    }

    public static void main(String[] args) {
        SimpleList<String> list = new SimpleList<>();
        list.add(0, "c");
        list.add(0, "a");
        list.add(1, "b");
        list.add(3, "d");
        System.out.println(list);
        try {
            list.add(9, "?");
        } catch (IndexOutOfBoundsException e) {
            System.out.println(e.getMessage());
        }
        System.out.println(list);
    }
}
```
```java solution
import java.util.Arrays;

public class Main {
    static class SimpleList<E> {
        private Object[] data = new Object[2];
        private int size;

        void add(int index, E value) {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("index " + index);
            }
            if (size == data.length) {
                data = Arrays.copyOf(data, size + (size >> 1));
            }
            System.arraycopy(data, index, data, index + 1, size - index);
            data[index] = value;
            size++;
        }

        @Override
        public String toString() {
            return Arrays.toString(Arrays.copyOf(data, size));
        }
    }

    public static void main(String[] args) {
        SimpleList<String> list = new SimpleList<>();
        list.add(0, "c");
        list.add(0, "a");
        list.add(1, "b");
        list.add(3, "d");
        System.out.println(list);
        try {
            list.add(9, "?");
        } catch (IndexOutOfBoundsException e) {
            System.out.println(e.getMessage());
        }
        System.out.println(list);
    }
}
```
```output
[a, b, c, d]
index 9
[a, b, c, d]
```
:::

## Summary

- An `ArrayList` is an array with room to spare and a counter of occupied cells.
- Growing 1.5 times makes `add` at the end cheap: O(1) amortised.
- Access by index is instant, while inserting and removing at the front shift the whole tail.
- `remove(2)` removes by index, `remove(Integer.valueOf(2))` by value.
- `subList` is a window onto the original, not a copy.

We have found that the beginning of an array is an awkward place. Next we look at structures that love working with both ends, and at one that everybody studies but few people need.
