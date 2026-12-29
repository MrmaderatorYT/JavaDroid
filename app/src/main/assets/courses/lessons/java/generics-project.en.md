# Project: your own Stack, LinkedList and Pair

The standard library already has stacks, linked lists and caches. Why write our own? For the same reason a future mechanic takes an engine apart: to stop seeing it as a black box. Besides, a collection is the best training ground for generics. It needs parameters, wildcards and even a way around the ban on `new T[]`.

Here is the plan. First we build a linked list and teach it to work in a `for` loop. Then we add a transformation of elements, a stack on top of an array and pairs, and finally assemble a small cache from the finished parts. At every step we will have a program that runs.

## Step 1. A chain of nodes

An array stores its elements side by side, so adding something at the front is expensive: everything else has to move over. A linked list gives up on being neighbours. Each element lives in a separate object, a **node**, and the node remembers who comes next:

```text
 head                                      tail
  │                                         │
  ▼                                         ▼
┌─────┬───┐     ┌─────┬───┐     ┌─────┬──────┐
│ "a" │ ●─┼────▶│ "b" │ ●─┼────▶│ "c" │ null │
└─────┴───┘     └─────┴───┘     └─────┴──────┘
```

To add an element at the front, it is enough to create a node and point it at the old `head`. To add one at the back, we also keep a reference called `tail`. Neither operation depends on the length of the list.

Let us call the class `Chain`, so as not to confuse it with the standard `LinkedList`:

```java run
public class Main {
    static class Chain<T> {
        private static class Node<E> {
            final E value;
            Node<E> next;
            Node(E value) { this.value = value; }
        }

        private Node<T> head;
        private Node<T> tail;
        private int size;

        void addLast(T value) {
            Node<T> node = new Node<>(value);
            if (head == null) head = node;
            else tail.next = node;
            tail = node;
            size++;
        }

        void addFirst(T value) {
            Node<T> node = new Node<>(value);
            node.next = head;
            head = node;
            if (tail == null) tail = node;
            size++;
        }

        int size() { return size; }
        T first() { return head.value; }
        T last() { return tail.value; }
    }

    public static void main(String[] args) {
        Chain<String> stops = new Chain<>();
        stops.addLast("Stryi");
        stops.addLast("Skole");
        stops.addFirst("Lviv");
        System.out.println(stops.size() + ": "
                + stops.first() + " … " + stops.last());
    }
}
```
```output
3: Lviv … Skole
```

Let us pause at one word: `static` on the class `Node`. A node does not need access to the list; it only holds a value and a neighbour. Without `static`, every node would secretly keep a reference to its `Chain`, and that is wasted memory on every element. We talked about this in the lesson on nested classes.

And here is the consequence for generics: a static nested class **does not see** the parameter `T` of the outer class, so it has one of its own. I deliberately called it `E`, to make it visible that this is a different unknown. The link between them appears where we write `Node<T>`: "a node whose `E` equals my `T`".

> [!TIP]
> When you write `addFirst` or `addLast`, always check the empty list separately. Most bugs in linked structures sit right at the edges: the first element, the last one, the only one.

## Step 2. Making for work

A list you cannot walk through is no use to anyone. The simplest idea is a method `get(int index)` that counts nodes from the beginning. But then a loop over all elements starts from `head` every time: for a thousand elements that is about half a million steps instead of a thousand.

The right thing is to keep a "bookmark" that remembers where we stopped. In Java such a bookmark is described by the interface `Iterator<T>` with two methods: `hasNext()`, is there anything left, and `next()`, give me the next one and move on. A type that can hand out fresh bookmarks implements `Iterable<T>`. That is the interface the `for (T x : …)` loop requires. The compiler turns the loop into roughly this:

```java
Iterator<String> it = stops.iterator();
while (it.hasNext()) {
    String stop = it.next();
    System.out.println(stop);
}
```

Let us implement it:

```java run
import java.util.*;

public class Main {
    static class Chain<T> implements Iterable<T> {
        private static class Node<E> {
            final E value;
            Node<E> next;
            Node(E value) { this.value = value; }
        }

        private Node<T> head;
        private Node<T> tail;

        void addLast(T value) {
            Node<T> node = new Node<>(value);
            if (head == null) head = node;
            else tail.next = node;
            tail = node;
        }

        @Override
        public Iterator<T> iterator() {
            return new Walker();
        }

        private class Walker implements Iterator<T> {
            private Node<T> current = head;

            public boolean hasNext() { return current != null; }

            public T next() {
                if (current == null) throw new NoSuchElementException();
                T value = current.value;
                current = current.next;
                return value;
            }
        }
    }

    public static void main(String[] args) {
        Chain<Integer> sides = new Chain<>();
        for (int i = 1; i <= 3; i++) sides.addLast(i);

        for (int a : sides) {
            for (int b : sides) System.out.print(a * b + " ");
            System.out.println();
        }
    }
}
```
```output
1 2 3 
2 4 6 
3 6 9 
```

Nested loops over *the same* list work correctly, because every call to `iterator()` creates a new bookmark. Had we kept the current position in the list itself, the inner loop would have ruined the outer one. That is why there are two different interfaces: `Iterable` is the book, `Iterator` is a bookmark in it.

`Walker`, unlike `Node`, is *not* static. It needs the `head` of a particular list, so here the hidden link to the outer object is welcome. Along with it, it sees the class's `T` and therefore needs no parameter of its own.

The contract of `next()` demands that you throw `NoSuchElementException` when the elements have run out. Returning `null` would be a lie, because `null` could have been a genuine element.

:::quiz
Why is `Node` declared with its own parameter `E`, while `Walker` uses the `T` of the list?
- [ ] `Walker` implements an interface, and such classes cannot have parameters
- [ ] `Node` is private and `Walker` is not
- [x] `Node` is static and not attached to a `Chain` object, so it does not see its `T`
- [ ] Otherwise the names of the parameters would clash
! The class parameter belongs to an object, and a static nested class exists without an outer object. The inner class `Walker` always lives in a particular list and inherits its `T`. Both classes are private here, and a class that implements an interface may have parameters too.
:::

## Step 3. map with wildcards

We often need to get one list from another: lengths from names, prices with tax from prices. Writing a loop each time is dull. We would like to hand the list an *action* and get the result.

The action is described by the interface `Function<T, R>` from the package `java.util.function`. It has one method, `R apply(T value)`, meaning "take a `T`, return an `R`". The first version of the signature looks like this:

```java
<R> Chain<R> map(Function<T, R> action)
```

It works, but it is fussier than it needs to be. Suppose we have a `Chain<Integer>` and an action `Function<Object, String>` that can turn *anything* into a string. It would cope with numbers too, yet the compiler will not accept it, because `Function<Object, String>` is not `Function<Integer, String>`. Invariance.

Let us recall PECS. The action *consumes* elements of the list, so its first parameter is `? super T`. The action *produces* results, so the second is `? extends R`:

```java run
import java.util.*;
import java.util.function.Function;

public class Main {
    static class Chain<T> implements Iterable<T> {
        private final List<T> cells = new ArrayList<>();   // for now

        void addLast(T value) { cells.add(value); }
        public Iterator<T> iterator() { return cells.iterator(); }

        <R> Chain<R> map(Function<? super T, ? extends R> action) {
            Chain<R> result = new Chain<>();
            for (T value : this) result.addLast(action.apply(value));
            return result;
        }

        void addAll(Iterable<? extends T> source) {
            for (T value : source) addLast(value);
        }
    }

    static class Describe implements Function<Object, String> {
        public String apply(Object value) { return "<" + value + ">"; }
    }

    public static void main(String[] args) {
        Chain<Integer> numbers = new Chain<>();
        numbers.addAll(List.of(5, 10));

        Chain<String> described = numbers.map(new Describe());
        for (String s : described) System.out.print(s + " ");
        System.out.println();

        Chain<Number> halves = numbers.map(n -> n / 4.0);
        halves.addAll(numbers);
        for (Number n : halves) System.out.print(n + " ");
        System.out.println();
    }
}
```
```output
<5> <10> 
1.25 2.5 5 10 
```

To avoid repeating the nodes, `Chain` in this example keeps its elements in an `ArrayList`. From the outside there is no difference: `map` and `addAll` use only `iterator()` and `addLast`. One more proof that encapsulation pays.

The expression `n -> n / 4.0` is a **lambda**, a short way of writing a class with a single method. Read it as "take `n`, return `n / 4.0`". A whole chapter ahead is devoted to lambdas; for now it is enough to know that it does the same kind of thing as `Describe`, only in one line.

The wildcards came into play three times here. A `Function<Object, String>` suited a list of integers thanks to `? super T`. A `Double` result went into a `Chain<Number>`: there `R` became `Number`. And finally, `halves.addAll(numbers)` accepted a list of *integers* into a list of *numbers* thanks to `? extends T`.

## Step 4. A stack on top of an array

A **stack** is a collection where the last element added comes out first, like a pile of plates. There are three operations: `push` puts one on, `pop` takes one off, `peek` looks at the top one. A stack is easy to make out of `Chain` and `addFirst`, but we will take an array, because we want to see how generics and arrays get along.

We cannot write `new T[capacity]`; that was the previous lesson. So we keep an `Object[]` and hide the cast in one place:

```java run
import java.util.*;

public class Main {
    static class Stack<T> {
        private Object[] items = new Object[2];
        private int size;

        void push(T value) {
            if (size == items.length) {
                items = Arrays.copyOf(items, size * 2);
            }
            items[size++] = value;
        }

        T pop() {
            T top = peek();
            items[--size] = null;      // do not hold on to it
            return top;
        }

        @SuppressWarnings("unchecked")  // only push(T) puts things in
        T peek() {
            if (size == 0) throw new NoSuchElementException("stack is empty");
            return (T) items[size - 1];
        }

        boolean isEmpty() { return size == 0; }
    }

    static boolean balanced(String text) {
        Stack<Character> open = new Stack<>();
        for (char c : text.toCharArray()) {
            switch (c) {
                case '(' -> open.push(')');
                case '[' -> open.push(']');
                case '{' -> open.push('}');
                case ')', ']', '}' -> {
                    if (open.isEmpty() || open.pop() != c) return false;
                }
                default -> { }
            }
        }
        return open.isEmpty();
    }

    public static void main(String[] args) {
        System.out.println(balanced("int[] a = {f(1), g(2)};"));
        System.out.println(balanced("f(a[1)]"));
        System.out.println(balanced("((("));
    }
}
```
```output
true
false
false
```

The method `balanced` checks brackets the way the highlighting does in the editor where you are writing code right now. On an opening bracket we push the one that must close it. On a closing bracket, it has to match the top one. At the end the stack must be empty.

Two subtleties here separate a careful collection from a classroom one.

**The warning is suppressed for a reason.** `@SuppressWarnings` stands on a single method, not on the class, and next to it is written why the cast is safe: only `push(T)` writes to `items`, and the array itself is private. Without that proof the annotation would be no more than a piece of tape over a warning light on the dashboard.

**A removed element is wiped.** If `pop` only decreased `size`, a reference to the object would remain in the array. The program can no longer reach it, but the garbage collector will see the reference and will not be able to clean the object up. It will waste memory until the cell is overwritten. That is exactly how memory leaks arise in Java: not from a forgotten release but from a forgotten reference.

> [!NOTE]
> `open.pop() != c` compares a `Character` with a `char`. When at least one side is primitive, the other is unboxed, so the values are compared. If both were `Character`, the `!=` operator would compare references, and the program would go wrong for characters outside the cache.

:::quiz
What happens if we remove the line with `= null` from `pop()` and only decrease `size`?
- [x] The stack works correctly but keeps removed objects in memory
- [ ] The next `peek()` returns an element that was already removed
- [ ] `push` starts skipping cells
- [ ] The compiler warns about heap pollution
! Correctness is ensured by `size`: anything above it does not exist as far as the methods are concerned. To the garbage collector, though, an array is still an array, and a reference in it keeps the object alive. Heap pollution is about mismatched types, and the types here are fine.
:::

## Step 5. Pair and the cache

What remains is to put the parts together. A **cache** stores the results of expensive computations: if we have calculated it already, hand over the ready answer; otherwise calculate and remember it. To stop the cache growing for ever, we limit its size: when there is no room, we throw out the oldest entry.

We will store a key and a value as a `Pair<K, V>`, and the way of computing is supplied by the user. By PECS, the computing function consumes a key and produces a value:

```java run
import java.util.*;
import java.util.function.Function;

public class Main {
    record Pair<A, B>(A first, B second) {
        static <A, B> Pair<A, B> of(A first, B second) {
            return new Pair<>(first, second);
        }
    }

    static class Cache<K, V> {
        private final Deque<Pair<K, V>> entries = new ArrayDeque<>();
        private final int limit;
        private final Function<? super K, ? extends V> loader;

        Cache(int limit, Function<? super K, ? extends V> loader) {
            this.limit = limit;
            this.loader = loader;
        }

        V get(K key) {
            for (Pair<K, V> entry : entries) {
                if (entry.first().equals(key)) return entry.second();
            }
            V value = loader.apply(key);
            if (entries.size() == limit) entries.removeFirst();
            entries.addLast(Pair.of(key, value));
            return value;
        }
    }

    static class SlowSquare implements Function<Integer, Long> {
        public Long apply(Integer n) {
            System.out.println("  computing " + n);
            return (long) n * n;
        }
    }

    public static void main(String[] args) {
        Cache<Integer, Long> squares = new Cache<>(2, new SlowSquare());
        System.out.println(squares.get(9));
        System.out.println(squares.get(9));
        System.out.println(squares.get(100_000));
        System.out.println(squares.get(3));      // 9 is pushed out
        System.out.println(squares.get(9));
    }
}
```
```output
  computing 9
81
81
  computing 100000
10000000000
  computing 3
9
  computing 9
81
```

`Deque` is the standard double-ended queue; our `Chain` would do as well if it had `removeFirst`. You can add it right now, in the exercise below.

Look at `Pair.of`. The static factory infers both types from its arguments, and not a single angle bracket is left at the call. Here that is a trifle, but before the diamond came along it was the only way to avoid writing long types twice.

Our cache searches for a key by trying them one by one, so it is good for a few dozen entries. For thousands you need a `HashMap`, which finds a key almost instantly. How it manages that is told in the chapter on collections. Also, our cache throws out the entry that was *added* longest ago, even if it was used a moment earlier. It is wiser to throw out the one that was *used* longest ago. We will see that strategy, LRU (least recently used), there as well.

:::exercise A queue from a chain
Add two methods to `Chain`:

- `removeFirst()` takes off the first node and returns its value; if the list is empty, it throws `NoSuchElementException`;
- `drainTo(target)` moves all the elements of this list to the end of another until this one is empty. `target` may be a list of a wider type: a `Chain<Integer>` can be drained into a `Chain<Number>`.

Expected output: `1`, then `true`, then `0.5 2 3 4` on one line (each element is printed with a space after it).

@hint In `removeFirst`: remember `head.value`, then move on with `head = head.next`.
@hint If `head == null` after that, the list has become empty, and `tail` has to be reset to null as well. Otherwise the next `addLast` will hook a node onto one that has already been removed.
@hint The elements are consumed by `target`, so the parameter is `Chain<? super T> target`.

```java starter
import java.util.*;

public class Main {
    static class Chain<T> {
        private static class Node<E> {
            final E value;
            Node<E> next;
            Node(E value) { this.value = value; }
        }

        private Node<T> head;
        private Node<T> tail;

        boolean isEmpty() { return head == null; }

        void addLast(T value) {
            Node<T> node = new Node<>(value);
            if (head == null) head = node;
            else tail.next = node;
            tail = node;
        }

        T removeFirst() {
            return null;    // TODO
        }

        // TODO: drainTo
    }

    public static void main(String[] args) {
        Chain<Integer> queue = new Chain<>();
        for (int i = 1; i <= 3; i++) queue.addLast(i);
        System.out.println(queue.removeFirst());

        Chain<Number> all = new Chain<>();
        all.addLast(0.5);
        // queue.drainTo(all);
        System.out.println(queue.isEmpty());

        queue.addLast(4);
        // queue.drainTo(all);
        // while (!all.isEmpty()) System.out.print(all.removeFirst() + " ");
        System.out.println();
    }
}
```
```java solution
import java.util.*;

public class Main {
    static class Chain<T> {
        private static class Node<E> {
            final E value;
            Node<E> next;
            Node(E value) { this.value = value; }
        }

        private Node<T> head;
        private Node<T> tail;

        boolean isEmpty() { return head == null; }

        void addLast(T value) {
            Node<T> node = new Node<>(value);
            if (head == null) head = node;
            else tail.next = node;
            tail = node;
        }

        T removeFirst() {
            if (head == null) throw new NoSuchElementException();
            T value = head.value;
            head = head.next;
            if (head == null) tail = null;
            return value;
        }

        void drainTo(Chain<? super T> target) {
            while (!isEmpty()) target.addLast(removeFirst());
        }
    }

    public static void main(String[] args) {
        Chain<Integer> queue = new Chain<>();
        for (int i = 1; i <= 3; i++) queue.addLast(i);
        System.out.println(queue.removeFirst());

        Chain<Number> all = new Chain<>();
        all.addLast(0.5);
        queue.drainTo(all);
        System.out.println(queue.isEmpty());

        queue.addLast(4);
        queue.drainTo(all);
        while (!all.isEmpty()) System.out.print(all.removeFirst() + " ");
        System.out.println();
    }
}
```
```output
1
true
0.5 2 3 4 
```
:::

## Summary

- A list node is a static nested class with a parameter of its own; an iterator is an inner class that uses the list's parameter.
- `Iterable` hands out bookmarks, `Iterator` is a bookmark itself. Implement the former and the `for` loop will work with your class.
- `map(Function<? super T, ? extends R>)`: the function consumes elements and produces results. This is PECS in its most frequent use.
- A generic array is hidden in a private `Object[]`, and the unchecked cast is done in one place, with an explanation.
- A removed element has to be wiped, or the array will keep the object in memory.

Several times in this project we wrote `throw new NoSuchElementException()` and moved on. What really happens after the word `throw`, where does that object fly to, and who catches it? That is where the next chapter begins.
