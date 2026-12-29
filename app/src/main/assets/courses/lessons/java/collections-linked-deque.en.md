# LinkedList, ArrayDeque and the stack

In an `ArrayList`, inserting at the beginning shifts all the elements. Simple reasoning suggests a way out: let us not store the elements in a row, let each one know its neighbour instead. Then an insertion means redirecting two references. This is how the **linked list** is born, the pride of every textbook on data structures.

In 2015 Joshua Bloch, the author of `LinkedList` in Java, asked on Twitter whether anybody actually uses it: he wrote the class himself, and he never does. A strange recommendation from a parent. In this lesson we find out what is wrong with a beautiful idea, and we find a better structure for queues and stacks.

## A chain of nodes

Every element of a `LinkedList` lives in a separate object, a **node**, which holds the value and references to both neighbours:

```text
first                                         last
  │                                             │
  ▼                                             ▼
┌──────┐  next   ┌──────┐  next   ┌──────┐
│ "A"  ├────────►│ "B"  ├────────►│ "C"  │──► null
│      │◄────────┤      │◄────────┤      │
└──────┘  prev   └──────┘  prev   └──────┘
```

Let us build a small version to see how the references change:

```java run
public class Main {
    static class Chain<E> {
        private static class Node<E> {
            final E value;
            Node<E> prev, next;
            Node(E value) { this.value = value; }
        }

        private Node<E> first, last;

        void addFirst(E value) {
            Node<E> node = new Node<>(value);
            node.next = first;
            if (first == null) last = node;
            else first.prev = node;
            first = node;
        }

        void addLast(E value) {
            Node<E> node = new Node<>(value);
            node.prev = last;
            if (last == null) first = node;
            else last.next = node;
            last = node;
        }

        E get(int index) {
            Node<E> node = first;
            for (int i = 0; i < index; i++) node = node.next;
            return node.value;
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder();
            for (Node<E> n = first; n != null; n = n.next) {
                if (n != first) text.append(" ⇄ ");
                text.append(n.value);
            }
            return text.toString();
        }
    }

    public static void main(String[] args) {
        Chain<String> chain = new Chain<>();
        chain.addLast("B");
        chain.addLast("C");
        chain.addFirst("A");
        System.out.println(chain);
        System.out.println(chain.get(2));
    }
}
```
```output
A ⇄ B ⇄ C
C
```

Adding at either end takes a few assignments, with no copying and no shifting. Here `LinkedList` really does have O(1). But look at `get`: there are no indices, so you have to *walk* along the chain. The real class starts from the nearer end, but that is still O(n).

> [!WARNING]
> The loop `for (int i = 0; i < list.size(); i++) list.get(i)` on a `LinkedList` turns into O(n²): every `get` starts its journey from the edge. For a list of 100,000 elements that is billions of steps. A for-each loop walks the chain once, because the iterator remembers its node.

## Why it loses even where it should win

"All right," the reader will say, "but inserting *in the middle* is cheap!" Only the insertion itself is cheap, once you are standing on the right node. First you have to get there, and that is O(n). So in big O notation both lists are equal. In practice, though, the array wins by a wide margin, for two reasons.

**Memory.** Every element needs a separate node: an object header and three references. On 64-bit HotSpot that is 24 bytes against the 4 bytes of a cell in an array.

**The processor cache.** Recall the lesson on multidimensional arrays: the processor reads memory in whole lines of 64 bytes. The cells of an array lie side by side, so the next dozen and a half references are already loaded. Nodes, on the other hand, are scattered over the heap. Every `node.next` may mean a trip to main memory, and that is roughly a hundred nanoseconds against one. What is more, the processor cannot fetch the next node in advance: it learns the address only after reading the previous one.

And the array shift we were so afraid of? `System.arraycopy` moves one solid block, and a modern processor does that at gigabytes per second. Let us look at insertion in the middle:

```java run
int n = 20_000;
List<List<Integer>> lists = List.of(
        new ArrayList<Integer>(), new LinkedList<Integer>());
for (List<Integer> list : lists) {
    long start = System.nanoTime();
    for (int i = 0; i < n; i++) {
        list.add(list.size() / 2, i);
    }
    long ms = (System.nanoTime() - start) / 1_000_000;
    System.out.println(list.getClass().getSimpleName()
            + ": " + ms + " ms");
}
```
```output any
ArrayList: 10 ms
LinkedList: 167 ms
```

The exact numbers depend on the device, but the winner is almost always the same. "The structure for insertions in the middle" lost precisely on insertions in the middle.

So when is `LinkedList` appropriate? When you walk along the list with a `ListIterator` and insert and remove a lot *next to the bookmark* at the same time. That is rare. For everything else there are better options.

:::quiz
A program often calls `list.add(list.size() / 2, x)` on a list of tens of thousands of elements. Why is `LinkedList` slower here than `ArrayList`?
- [ ] Because `LinkedList` copies all the nodes into a new chain every time
- [x] Because to reach the middle you have to walk from node to node, and they are scattered over memory
- [ ] Because `LinkedList` checks the elements with the `equals` method
- [ ] Because in an `ArrayList` inserting in the middle costs O(1)
! Both do O(n) work. But an array shifts as one solid block, while a chain makes the processor jump around memory and wait for every node. The references themselves change instantly; it is the journey that is expensive.
:::

## The circular buffer

Now let us make a proper queue. We need an array that can cheaply give away elements *from the front*. The idea is surprisingly simple: do not shift the elements, shift the **beginning**.

We keep two indices: `head`, the first element, and `tail`, the place for the next one. The first one is taken, and `head` moves on by one. When we reach the edge of the array, we jump to zero. It is as if the array were rolled into a ring:

```text
order of the elements: C D E F G

  0   1   2   3   4   5   6   7
┌───┬───┬───┬───┬───┬───┬───┬───┐
│ F │ G │   │   │   │ C │ D │ E │
└───┴───┴───┴───┴───┴───┴───┴───┘
          ▲           ▲
         tail        head
```

This is how **`ArrayDeque`** works. The word *deque* (pronounced "deck") is short for double-ended queue. Adding or taking at either end is O(1), the memory is contiguous, there are no nodes. When the ring fills up, it moves into a larger array, and the cost is once again amortised.

Let us write the heart of this structure to see the jump:

```java run
import java.util.Arrays;

public class Main {
    static class Ring {
        private final String[] data = new String[4];
        private int head;
        private int size;

        void offer(String value) {
            if (size == data.length) {
                throw new IllegalStateException("full");
            }
            data[(head + size) % data.length] = value;
            size++;
        }

        String poll() {
            if (size == 0) return null;
            String value = data[head];
            data[head] = null;
            head = (head + 1) % data.length;
            size--;
            return value;
        }

        @Override
        public String toString() {
            return Arrays.toString(data) + " head=" + head;
        }
    }

    public static void main(String[] args) {
        Ring ring = new Ring();
        for (String s : new String[]{"A", "B", "C", "D"}) ring.offer(s);
        System.out.println(ring);
        System.out.println(ring.poll() + ring.poll());
        ring.offer("E");
        System.out.println(ring);
        System.out.println(ring.poll() + ring.poll() + ring.poll());
        System.out.println(ring.poll());
    }
}
```
```output
[A, B, C, D] head=0
AB
[E, null, C, D] head=2
CDE
null
```

Physically the element `E` lies in cell 0, *before* `C`, but in the queue it is last. The operation `% data.length` is that very jump.

> [!NOTE]
> `ArrayDeque` does not accept `null`: `add(null)` throws a `NullPointerException`. Our code shows why: `poll()` returns `null` when the queue is empty, and it would be impossible to tell "empty" from "there was a null in there".

## Two families of methods

Queues have a feature that looks annoying at first: every action can be done with two methods. They differ in what happens on failure.

| Action | Throws an exception | Returns a special value |
|---|---|---|
| add at the end | `add(x)` | `offer(x)` → `false` |
| take the first | `remove()` | `poll()` → `null` |
| look at the first | `element()` | `peek()` → `null` |

Choose by meaning. If an empty queue is a normal thing (there is no work yet), `poll` fits. If it *cannot* be empty, take `remove`: the mistake will show up on the spot instead of crawling out later through a `null`. For `offer` the difference is noticeable only in queues of limited size.

To this a deque adds the pairs `addFirst`/`addLast`, `pollFirst`/`pollLast`, `peekFirst`/`peekLast`. With them you can always see which end is being used.

```java run
Deque<String> queue = new ArrayDeque<>();
queue.offer("the first");
queue.offer("the second");
queue.offerFirst("a parent with a baby");   // let them go ahead

while (!queue.isEmpty()) System.out.println(queue.poll());

System.out.println(queue.poll());
try {
    queue.remove();
} catch (NoSuchElementException e) {
    System.out.println("remove() on an empty queue is no joke");
}
```
```output
a parent with a baby
the first
the second
null
remove() on an empty queue is no joke
```

## The stack

A queue works by the rule "first in, first out" (FIFO). A **stack** is the other way round: "last in, first out" (LIFO), like a pile of plates. Undoing an action, the Back button, traversing folders without recursion: all of these are stacks.

Java has a class with that very name, `java.util.Stack`. Do not use it. It appeared in Java 1.0 and extends `Vector`, which means that it can insert an element into the middle of the pile and remove one from the bottom. This is a case where inheritance destroyed the very idea. On top of that, its methods take a lock every time, although there is usually only one thread. The class's own documentation advises using a `Deque`:

```java run
Deque<String> undo = new ArrayDeque<>();
undo.push("typed \"Hello\"");
undo.push("typed \"world\"");
undo.push("inserted a picture");

System.out.println("undone: " + undo.pop());
System.out.println("next:   " + undo.peek());
System.out.println(undo);
```
```output
undone: inserted a picture
next:   typed "world"
[typed "world", typed "Hello"]
```

`push` puts an element at the *beginning* of the deque, and `pop` takes it from there. That is why the output goes from the top to the bottom. In the old `Stack` it was the other way round, which is worth remembering when you rewrite old code.

### A classic problem: brackets

Are the brackets in the expression `{[()]}` placed correctly? A counter is not enough: in `(]` the numbers match, but the order is wrong. A closing bracket has to match the *last* one opened, and "last" is a word that hints at a stack.

```java run
import java.util.ArrayDeque;
import java.util.Deque;

public class Main {
    static boolean balanced(String text) {
        Deque<Character> expected = new ArrayDeque<>();
        for (char c : text.toCharArray()) {
            switch (c) {
                case '(' -> expected.push(')');
                case '[' -> expected.push(']');
                case '{' -> expected.push('}');
                case ')', ']', '}' -> {
                    if (expected.isEmpty() || expected.pop() != c) {
                        return false;
                    }
                }
                default -> { }
            }
        }
        return expected.isEmpty();
    }

    public static void main(String[] args) {
        System.out.println(balanced("int[] a = {f(1), b[2]};"));
        System.out.println(balanced("(]"));
        System.out.println(balanced("((1 + 2)"));
        System.out.println(balanced(")("));
    }
}
```
```output
true
false
false
false
```

The trick is that we push not the opened bracket but the one we *expect* to see. Then the check comes down to a single comparison. Three ways to go wrong give three checks: the wrong bracket, a closing one with no opening one (the stack is empty) and an unclosed one (the stack is not empty at the end). This is exactly how your editor highlights matching brackets.

:::quiz
What does this code print?
`Deque<Integer> d = new ArrayDeque<>(); d.push(1); d.addLast(2); d.push(3); System.out.println(d);`
- [ ] `[1, 2, 3]`
- [ ] `[3, 2, 1]`
- [x] `[3, 1, 2]`
- [ ] `[2, 1, 3]`
! `push` adds at the beginning, `addLast` at the end. After the first step it is `[1]`, after the second `[1, 2]`, after the third `[3, 1, 2]`. You would get `[1, 2, 3]` if all three methods added at the end.
:::

:::exercise Browser history
Implement the class `Browser` with "Back" and "Forward" buttons on two stacks.

- `open(page)` opens a new page; the previous one goes into the "back" history, and the "forward" history is cleared;
- `back()` returns to the previous page, and the current one goes onto the "forward" stack. If there is nowhere to go back to, nothing changes;
- `forward()` does the same in the other direction.

Each method returns the current page. We start from the page `home`.

@hint In `back()` first check `behind.isEmpty()`.
@hint The order of actions in `back()`: put the current page into `ahead`, take the new one from `behind`.

```java starter
import java.util.ArrayDeque;
import java.util.Deque;

public class Main {
    static class Browser {
        private final Deque<String> behind = new ArrayDeque<>();
        private final Deque<String> ahead = new ArrayDeque<>();
        private String current = "home";

        String open(String page) {
            current = page;      // TODO
            return current;
        }

        String back() {
            return current;      // TODO
        }

        String forward() {
            return current;      // TODO
        }
    }

    public static void main(String[] args) {
        Browser b = new Browser();
        System.out.println(b.open("news"));
        System.out.println(b.open("weather"));
        System.out.println(b.back());
        System.out.println(b.back());
        System.out.println(b.back());
        System.out.println(b.forward());
        System.out.println(b.open("music"));
        System.out.println(b.forward());
        System.out.println(b.back());
    }
}
```
```java solution
import java.util.ArrayDeque;
import java.util.Deque;

public class Main {
    static class Browser {
        private final Deque<String> behind = new ArrayDeque<>();
        private final Deque<String> ahead = new ArrayDeque<>();
        private String current = "home";

        String open(String page) {
            behind.push(current);
            ahead.clear();
            current = page;
            return current;
        }

        String back() {
            if (!behind.isEmpty()) {
                ahead.push(current);
                current = behind.pop();
            }
            return current;
        }

        String forward() {
            if (!ahead.isEmpty()) {
                behind.push(current);
                current = ahead.pop();
            }
            return current;
        }
    }

    public static void main(String[] args) {
        Browser b = new Browser();
        System.out.println(b.open("news"));
        System.out.println(b.open("weather"));
        System.out.println(b.back());
        System.out.println(b.back());
        System.out.println(b.back());
        System.out.println(b.forward());
        System.out.println(b.open("music"));
        System.out.println(b.forward());
        System.out.println(b.back());
    }
}
```
```output
news
weather
news
home
home
news
music
music
news
```
:::

## Summary

- A `LinkedList` keeps its elements in separate nodes: the ends are cheap, but access by index is O(n).
- Even at inserting in the middle it usually loses to `ArrayList`, because of scattered nodes and cache misses.
- An `ArrayDeque` is a ring in an array: adding and taking at both ends costs O(1).
- For a stack take a `Deque` with `push`, `pop` and `peek`, and leave the class `Stack` to old code.
- `add`/`remove`/`element` throw exceptions, `offer`/`poll`/`peek` return `false` or `null`.

All these structures look for an element by going through them one by one. It is time to meet the one that finds it almost instantly, and to understand the trick.
