# PriorityQueue and the heap

People come into a hospital's emergency department: one has a scratch, another has a cold, a third has been brought in with a heart attack. An ordinary queue would serve them in order of arrival. A hospital does it differently and each time chooses the *most serious* case among those waiting.

How do we program that? A list would need a look through all the patients every time: O(n). A sorted list finds the right one instantly, but inserting a new one shifts the elements: O(n) again. `TreeSet` gives O(log n) for everything, but it does not tolerate two of the same and keeps *everyone* in strict order, although we only need one. Why sort people whose turn will come in three hours?

The structure that does exactly as much as necessary is called a **heap**. In Java it lives in the class `PriorityQueue`.

> [!NOTE]
> The heap as a data structure and the heap as an area of JVM memory are mere namesakes. They have nothing in common.

## First acquaintance

```java run
PriorityQueue<Integer> queue = new PriorityQueue<>();
for (int n : new int[]{7, 3, 9, 1, 5}) queue.offer(n);

System.out.println("smallest: " + queue.peek());
System.out.println("printed:  " + queue);

System.out.print("taken:    ");
while (!queue.isEmpty()) System.out.print(queue.poll() + " ");
System.out.println();
```
```output
smallest: 1
printed:  [1, 3, 9, 7, 5]
taken:    1 3 5 7 9 
```

Take the elements out, and the order is perfect. Print them, and you get some kind of jumble: 9 before 7, and 7 before 5. This is not a bug. A priority queue promises only one thing: **`poll` returns the smallest**. It says nothing about the order of the rest, and a for-each loop will show the jumble too. To see the elements in order, you have to take them out.

In fact the jumble has a strict structure. Let us look at it.

## A tree packed into an array

A heap is a binary tree with a single rule: **a parent is not greater than its children**. Siblings may stand in any order.

```text
              1                index 0
           /     \
          3       9            indices 1, 2
        /   \
       7     5                 indices 3, 4

array:  [ 1 | 3 | 9 | 7 | 5 ]
          0   1   2   3   4
```

The rule is weaker than that of a search tree, and it is enough. If every parent is not greater than its children, the root is not greater than anyone. The minimum is always at the top, and looking at it is O(1).

Best of all, the tree needs no nodes and no references. The levels are filled tightly, from left to right, so relatives are found by arithmetic:

```text
parent(i)        = (i - 1) / 2
left child(i)    = 2 * i + 1
right child(i)   = 2 * i + 2
```

Check it against the picture: the element 7 has index 3, and its parent is at (3 − 1) / 2 = 1, that is, 3. It matches. The tree lies in one contiguous array, so there are no separate nodes as in a `LinkedList`, and no memory is spent on references between them.

## Floating up and sinking down

What remains is to learn to change the heap so that the rule is not broken. There are two actions.

**Adding.** We put the new element at the end of the array. It may be smaller than its parent. Then we swap them and look higher. The element *floats up* until it finds its place. This is `siftUp`. Let us add 2:

```text
      1                 1                 1
    /   \             /   \             /   \
   3     9    ──►    3     2    ──►    3     2
  / \   /           / \   /           / \   /
 7   5 2           7   5 9           7   5 9

 2 < 9: swap       2 > 1: stop       done
```

**Taking.** We give away the root and put the *last* element of the array in its place: that way the tree stays tightly packed. It is probably too big for the top. We swap it with the smaller of its two children and look lower. The element *sinks*: `siftDown`.

Neither path is longer than the height of the tree, and the height of a tightly packed binary tree of n elements is about log₂ n. For a million patients that is at most twenty swaps.

Now let us write it with our own hands:

```java run
import java.util.Arrays;

public class Main {
    static class MinHeap {
        private int[] data = new int[4];
        private int size;

        void add(int value) {
            if (size == data.length) {
                data = Arrays.copyOf(data, size * 2);
            }
            data[size] = value;
            siftUp(size++);
        }

        int poll() {
            if (size == 0) throw new IllegalStateException("empty");
            int top = data[0];
            data[0] = data[--size];
            siftDown(0);
            return top;
        }

        private void siftUp(int i) {
            while (i > 0) {
                int parent = (i - 1) / 2;
                if (data[parent] <= data[i]) return;
                swap(i, parent);
                i = parent;
            }
        }

        private void siftDown(int i) {
            while (2 * i + 1 < size) {
                int child = 2 * i + 1;
                if (child + 1 < size && data[child + 1] < data[child]) {
                    child++;                    // the smaller child
                }
                if (data[i] <= data[child]) return;
                swap(i, child);
                i = child;
            }
        }

        private void swap(int a, int b) {
            int t = data[a];
            data[a] = data[b];
            data[b] = t;
        }

        @Override
        public String toString() {
            return Arrays.toString(Arrays.copyOf(data, size));
        }
    }

    public static void main(String[] args) {
        MinHeap heap = new MinHeap();
        for (int n : new int[]{7, 3, 9, 1, 5}) heap.add(n);
        System.out.println(heap);
        heap.add(2);
        System.out.println(heap);
        System.out.println(heap.poll() + " " + heap);
        System.out.println(heap.poll() + " " + heap);
    }
}
```
```output
[1, 3, 9, 7, 5]
[1, 3, 2, 7, 5, 9]
1 [2, 3, 9, 7, 5]
2 [3, 5, 9, 7]
```

The first line matches what the real `PriorityQueue` showed. The algorithm is the same, only without needless swaps: the library class keeps the element "in hand" and writes it once, when it finds the place.

> [!DEEP]
> Why must an element sink with the *smaller* child? After the swap that child becomes the parent of its sibling. If the larger one rose, the rule would be broken at once. Also, a heap can be built from a ready array in O(n) rather than O(n log n): sink all the parents in turn, starting from the last one. Most of them stand near the bottom, so there is hardly anywhere for them to sink. This is exactly how the constructor `new PriorityQueue<>(collection)` works.

:::quiz
The array of a heap holds `[2, 5, 3, 9, 6, 4]`. Is this a valid heap?
- [ ] No, because the array is not sorted
- [ ] No, because 5 stands before 3
- [x] Yes: every parent is not greater than its children
- [ ] Yes, because the smallest element is first, and nothing more is needed
! Check the parents: 2 ≤ 5 and 2 ≤ 3; 5 ≤ 9 and 5 ≤ 6; 3 ≤ 4. Siblings (5 and 3) may stand in any order. The last option looks true, but a minimum at the root is not enough: the rule applies to *every* parent, or else after the first `poll` the wrong element will end up at the top.
:::

## A priority of your own

For your own objects the queue uses `Comparable` or a comparator from the constructor. A task scheduler:

```java run
import java.util.Comparator;
import java.util.PriorityQueue;

public class Main {
    record Task(String name, int priority, int order) { }

    public static void main(String[] args) {
        PriorityQueue<Task> tasks = new PriorityQueue<>(
                Comparator.comparingInt(Task::priority).reversed()
                        .thenComparingInt(Task::order));

        int order = 0;
        tasks.add(new Task("water the plants", 1, order++));
        tasks.add(new Task("put out the fire", 10, order++));
        tasks.add(new Task("answer the letter", 3, order++));
        tasks.add(new Task("call mum", 3, order++));

        while (!tasks.isEmpty()) {
            Task task = tasks.poll();
            System.out.println(task.priority() + " " + task.name());
        }
    }
}
```
```output
10 put out the fire
3 answer the letter
3 call mum
1 water the plants
```

What is the field `order` for? A heap guarantees nothing about *equal* elements: two tasks with priority 3 could come out in any order. A sequence number makes the queue fair: when the importance is equal, first come, first served.

> [!WARNING]
> Do not change the priority of an object that is already in the queue. The queue will not find out, and the heap rule will quietly break. If you need to change it, remove the object, change it and add it again. Bear in mind that `remove(object)` searches one by one, in O(n).

## Top K: when a minimum looks for the largest

A problem from any job interview: find the three highest among a million scores. Sorting everything is O(n log n), and you have to keep a million in memory as well. There is a better and slightly paradoxical way: keep a heap with the *smallest* on top, but no larger than K elements.

```java run
int[] scores = {71, 95, 60, 88, 99, 42, 91, 77};
int k = 3;

PriorityQueue<Integer> best = new PriorityQueue<>();
for (int score : scores) {
    best.offer(score);
    if (best.size() > k) {
        System.out.print("out goes " + best.poll() + "; ");
    }
}
System.out.println();
while (!best.isEmpty()) System.out.print(best.poll() + " ");
System.out.println();
```
```output
out goes 60; out goes 71; out goes 42; out goes 88; out goes 77; 
91 95 99 
```

Think of a "top three" award with a list of winners. When a new contender appears, they are compared with the *weakest* of the winners. That is the one to keep at hand, at the top of the heap. The total is O(n log k), with only K elements in memory, however many flow past.

:::quiz
You need to find the 10 *cheapest* products out of a million without keeping them all in memory. Which heap do you need?
- [ ] For 10 elements, the cheapest on top
- [x] For 10 elements, the most expensive of the chosen ones on top
- [ ] For a million elements, the cheapest on top
- [ ] For a million elements, the most expensive on top
! A new product competes with the worst of the ten, and the worst here is the most expensive. That is the one you must be able to find and throw out instantly: `new PriorityQueue<>(Comparator.reverseOrder())`. A heap of a million would give the right answer but break the memory condition.
:::

## The shortest path

Finally, an algorithm that plots routes in satnavs. There are towns and roads with distances, and we need the shortest path. **Dijkstra's algorithm** says: each time take the *nearest* town among those not yet processed, and check whether going through it is a shorter way to its neighbours. "Each time take the nearest" is a job for a priority queue.

```text
        4          5
   A ───────► B ───────► D
   │          ▲          ▲
   │ 1        │ 2        │
   └────────► C ─────────┘
                   8
```

```java run
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

public class Main {
    record Road(String to, int length) { }
    record Step(String city, int distance) { }

    static int shortest(Map<String, List<Road>> map,
                        String from, String to) {
        Map<String, Integer> best = new HashMap<>();
        PriorityQueue<Step> queue = new PriorityQueue<>(
                Comparator.comparingInt(Step::distance));
        best.put(from, 0);
        queue.add(new Step(from, 0));

        while (!queue.isEmpty()) {
            Step step = queue.poll();
            if (step.city().equals(to)) return step.distance();
            if (step.distance() > best.get(step.city())) continue;

            for (Road road : map.getOrDefault(step.city(), List.of())) {
                int total = step.distance() + road.length();
                Integer known = best.get(road.to());
                if (known == null || total < known) {
                    best.put(road.to(), total);
                    queue.add(new Step(road.to(), total));
                }
            }
        }
        return -1;
    }

    public static void main(String[] args) {
        Map<String, List<Road>> map = Map.of(
                "A", List.of(new Road("B", 4), new Road("C", 1)),
                "B", List.of(new Road("D", 5)),
                "C", List.of(new Road("B", 2), new Road("D", 8)));
        System.out.println("A → B: " + shortest(map, "A", "B"));
        System.out.println("A → D: " + shortest(map, "A", "D"));
        System.out.println("D → A: " + shortest(map, "D", "A"));
    }
}
```
```output
A → B: 3
A → D: 8
D → A: -1
```

The direct road to B has length 4, but through C it is only 1 + 2 = 3. And the shortest way to D is 1 + 2 + 5 = 8.

Why can we stop as soon as the town we want comes out of the queue? Because the queue hands out distances in ascending order. Everyone still waiting is no nearer, and there are no roads of negative length, so no shorter detour can turn up any more. If the "lengths" could be negative (say, a profit on a stretch of road), this reasoning would fall apart, and Dijkstra's algorithm would get it wrong.

Notice the line with `continue`. When we find a shorter path, we do not search the queue for the old entry in order to correct it: that would be O(n). We simply add a new one, and when the outdated one comes up, we recognise it and skip it. A common trick that gets round the weak spot of the heap.

:::quiz
Why is an ordinary `ArrayDeque` queue not enough for Dijkstra's algorithm?
- [ ] It does not accept `Step` records
- [ ] It is slower than `PriorityQueue`
- [ ] It cannot hold two entries about the same town
- [x] It hands out the town added first, not the nearest one, so the first answer found may not be the shortest
! In the example, town B would enter the queue with distance 4 and come out before C, although through C the distance to it is 3. `ArrayDeque` is in fact faster than a heap, but its order is different. It would be enough if all the roads had the same length: then "added earlier" and "nearer" coincide.
:::

:::exercise Merging queues
There are several sorted arrays. Gather them into one sorted list using a `PriorityQueue` that holds *no more than one element from each array* at a time. This is how logs from different servers are merged when they do not fit into memory.

@hint Keep in the queue not the numbers themselves but a record `Cursor(int[] source, int index)`. Compare by `source[index]`.
@hint First put in one cursor with index 0 for every non-empty array.
@hint Having taken a cursor, append its number to the result. If that array has a next element, put in `new Cursor(source, index + 1)`.

```java starter
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

public class Main {
    record Cursor(int[] source, int index) {
        int value() { return source[index]; }
    }

    static List<Integer> merge(int[]... sources) {
        List<Integer> result = new ArrayList<>();
        PriorityQueue<Cursor> queue = new PriorityQueue<>(
                Comparator.comparingInt(Cursor::value));
        // TODO
        return result;
    }

    public static void main(String[] args) {
        System.out.println(merge(
                new int[]{1, 4, 9},
                new int[]{},
                new int[]{2, 3, 10, 11},
                new int[]{5}));
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

public class Main {
    record Cursor(int[] source, int index) {
        int value() { return source[index]; }
    }

    static List<Integer> merge(int[]... sources) {
        List<Integer> result = new ArrayList<>();
        PriorityQueue<Cursor> queue = new PriorityQueue<>(
                Comparator.comparingInt(Cursor::value));
        for (int[] source : sources) {
            if (source.length > 0) queue.add(new Cursor(source, 0));
        }
        while (!queue.isEmpty()) {
            Cursor cursor = queue.poll();
            result.add(cursor.value());
            int next = cursor.index() + 1;
            if (next < cursor.source().length) {
                queue.add(new Cursor(cursor.source(), next));
            }
        }
        return result;
    }

    public static void main(String[] args) {
        System.out.println(merge(
                new int[]{1, 4, 9},
                new int[]{},
                new int[]{2, 3, 10, 11},
                new int[]{5}));
    }
}
```
```output
[1, 2, 3, 4, 5, 9, 10, 11]
```
:::

## Summary

- `PriorityQueue` hands out the smallest element: `peek` in O(1), `offer` and `poll` in O(log n).
- Inside is a binary tree in an array where a parent is not greater than its children. The rest of the order is not guaranteed, so `toString` and for-each show a jumble.
- A new element floats up (`siftUp`), and after a `poll` the last one sinks (`siftDown`).
- For the K largest, keep a heap of K elements with the *smallest* of them on top.
- Equal priorities come out in arbitrary order unless you add a sequence number.

All the collections we have looked at can be changed. Sometimes that is exactly what you want to avoid, and Java has several quite different ways of doing so.
