# ForkJoinPool and work stealing

We need to add up a million numbers. We divide the array into four parts, submit them to a pool, wait, add up. With equal pieces and equal cores all is well. Now take an uneven problem: compute the size of all the files in a folder. One subfolder has three files, another a million. You cannot divide it fairly in advance, because the sizes only come to light along the way.

The natural solution is recursive: when you meet a subfolder, hand it over as a separate task. But the task has to wait for its subtasks, and we have already seen how that ends in an ordinary pool. All the threads are waiting for work that nobody is left to do: a pool deadlock.

`ForkJoinPool` was created for exactly such problems. It solves both troubles with two ideas: whoever waits *works*, and whoever has nothing to do *steals*.

## Divide and conquer

The scheme is always the same. If the problem is small, solve it directly. If it is large, split it in half, solve the halves and combine the answers.

```java run jvm
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    static class Sum extends RecursiveTask<Long> {
        private static final int THRESHOLD = 10_000;
        private final int[] data;
        private final int from, to;

        Sum(int[] data, int from, int to) {
            this.data = data;
            this.from = from;
            this.to = to;
        }

        @Override
        protected Long compute() {
            if (to - from <= THRESHOLD) {           // small: compute
                long sum = 0;
                for (int i = from; i < to; i++) sum += data[i];
                return sum;
            }
            int middle = (from + to) >>> 1;
            Sum left = new Sum(data, from, middle);
            Sum right = new Sum(data, middle, to);
            left.fork();                            // left: queue it
            long rightSum = right.compute();        // right: ourselves
            return left.join() + rightSum;          // collect the left
        }
    }

    public static void main(String[] args) {
        int[] data = new int[1_000_000];
        for (int i = 0; i < data.length; i++) data[i] = i % 100;
        try (ForkJoinPool pool = new ForkJoinPool(4)) {
            System.out.println(pool.invoke(new Sum(data, 0, data.length)));
        }
    }
}
```
```output
49500000
```

`RecursiveTask<V>` is a task with a result, `RecursiveAction` is one without. Three methods deserve attention:

- `fork()` puts the task into the current thread's queue and returns at once;
- `compute()` is an ordinary call, it executes here and now;
- `join()` waits for the result, but waits while *working*.

## Whose queue, whose work

An ordinary pool has one queue, and all the threads jostle around it. Here each thread has its own, a double-ended one: a **deque**. A thread pushes and pops its own tasks at the *top*, as with a stack. When it runs out, it goes to a neighbour and takes from the *opposite* end. That is **work stealing**.

```text
     thread 1                 thread 2 (empty)
  top     ┌──────────┐
  own →   │ 1/16     │        "nothing to do…"
          │ 1/8      │              │
          │ 1/4      │              │
          │ 1/2      │ ←────────────┘ steals from here:
  bottom  └──────────┘               the oldest, the largest
```

Why from different ends? There are two reasons, and both are elegant.

**Fewer clashes.** The owner works at the top, the thief at the bottom. They meet only when a single task is left in the deque.

**It steals the largest.** At the bottom lies the oldest task, and in a recursion that is also the largest: a half, then a quarter, then an eighth. Having stolen a half, the thief has secured work for a long time and will split it up in its *own* deque. Few thefts are needed.

And the owner, working at the top, takes what it has just put aside, whose data is still warm in the cache. So on a single core it all looks like ordinary depth-first recursion.

Hence the trick with `join()`. A thread that needs the result of the left half first checks whether that half is still in its deque. If so, it takes it and computes it itself. If it was stolen, the thread looks for other work so as to help. And only when nothing at all is left does it fall asleep. That is why recursive waiting does not lead to deadlock here even with a single thread:

```java run jvm
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    static class Fib extends RecursiveTask<Integer> {
        private final int n;

        Fib(int n) {
            this.n = n;
        }

        @Override
        protected Integer compute() {
            if (n < 2) return n;
            Fib a = new Fib(n - 1);
            a.fork();
            return new Fib(n - 2).compute() + a.join();
        }
    }

    public static void main(String[] args) {
        try (ForkJoinPool lonely = new ForkJoinPool(1)) {
            System.out.println("one thread: " + lonely.invoke(new Fib(15)));
        }
    }
}
```
```output
one thread: 610
```

Compare this with the lesson on `ThreadPoolExecutor`: there `newFixedThreadPool(1)` hung on the very first nested task.

:::quiz
Why does a thief take a task from the bottom of the deque and not from the top?
- [ ] The bottom holds the tasks that run fastest
- [x] The oldest and hence usually the largest pieces are there, and there it clashes with the owner less often
- [ ] The top is protected by a lock that only the owner has
- [ ] This ensures the order in which tasks run
! The recursion first puts aside a half, then a quarter, then an eighth, so the largest lies at the bottom. One theft gives the thief work for a long time. The pool promises no order at all, and the small, fast tasks are precisely the ones at the top.
:::

## The order of the lines matters

Look once more at the three lines from `Sum`: `left.fork()`, `right.compute()`, `left.join()`. Rearrange them, and the program will stay correct, but the parallelism will vanish:

```java
// bad: nothing is parallel
left.fork();
long a = left.join();        // put aside and waited for at once
long b = right.compute();    // only now the second half
```

It is the same mistake as `submit(…).get()` on one line. Another variant, `left.fork(); right.fork(); left.join(); right.join();`, works, but the current thread only hands out work instead of getting on with one half itself right away. And it is better to collect from the end, `right.join()` first: the top of the deque holds what was put aside last. To avoid mistakes there is a ready-made method that does everything properly:

```java run jvm
import java.util.Arrays;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveAction;

public class Main {
    static class MergeSort extends RecursiveAction {
        private final int[] a;
        private final int from, to;

        MergeSort(int[] a, int from, int to) {
            this.a = a;
            this.from = from;
            this.to = to;
        }

        @Override
        protected void compute() {
            if (to - from <= 1_000) {
                Arrays.sort(a, from, to);
                return;
            }
            int middle = (from + to) >>> 1;
            invokeAll(new MergeSort(a, from, middle),   // fork + compute + join
                    new MergeSort(a, middle, to));
            merge(middle);
        }

        private void merge(int middle) {
            int[] left = Arrays.copyOfRange(a, from, middle);
            int i = 0, j = middle, k = from;
            while (i < left.length) {
                a[k++] = j < to && a[j] < left[i] ? a[j++] : left[i++];
            }
        }
    }

    public static void main(String[] args) {
        int[] data = new java.util.Random(7).ints(200_000).toArray();
        int[] expected = data.clone();
        Arrays.sort(expected);

        ForkJoinPool.commonPool().invoke(new MergeSort(data, 0, data.length));
        System.out.println("sorted: " + Arrays.equals(data, expected));
    }
}
```
```output
sorted: true
```

The two halves are sorted in parallel without a single lock, because they work on different parts of the array. Merging begins once `invokeAll` has waited for both. The ready-made method `Arrays.parallelSort` is built on the same idea.

## The threshold: when to stop dividing

Why not divide down to a single element? Because every task is an object, an entry in a deque, a `join`. Adding two numbers costs a nanosecond, while handling a task costs tens of them. Let us count how many tasks each threshold creates for a million elements:

```java run
import java.util.Locale;

public class Main {
    static int tasks(int size, int threshold) {
        if (size <= threshold) return 1;
        int half = size / 2;
        return 1 + tasks(half, threshold) + tasks(size - half, threshold);
    }

    public static void main(String[] args) {
        for (int threshold : new int[] {1, 100, 10_000, 1_000_000}) {
            System.out.println(String.format(Locale.ROOT,
                    "threshold %7d → tasks %7d",
                    threshold, tasks(1_000_000, threshold)));
        }
    }
}
```
```output
threshold       1 → tasks 1999999
threshold     100 → tasks   32767
threshold   10000 → tasks     255
threshold 1000000 → tasks       1
```

The first line is two million objects for the sake of a million additions. The last is no parallelism at all. The truth is in between: there should be several times more pieces than cores (so that there is something to steal when somebody falls behind), and each should take appreciably longer than the overhead. The documentation of `ForkJoinTask` suggests a guideline of 100 to 10,000 basic steps per task. From there on, measurements decide.

> [!TIP]
> If the sequential version runs in a fraction of a millisecond, a parallel one will not catch up with it. What is worth parallelising is long, independent and easy to divide.

## One common pool for the whole application

`ForkJoinPool.commonPool()` is a single pool for the entire program. It is used by parallel streams, `Arrays.parallelSort` and, as we shall see, `CompletableFuture`. By default it has one thread fewer than there are cores: the last worker is whoever called `invoke` and is waiting for the result.

Common means shared by everyone, so one has to behave politely in it.

> [!WARNING]
> Do not block in the common pool: not on the network, not in `sleep`, not in a long wait for a lock. Work stealing helps only when a thread waits through `join()`. A thread asleep in a socket read cannot steal. A few such tasks, and parallel streams in an entirely different part of the program come to a halt. For blocking work, set up a separate pool or use virtual threads.

The common pool cannot be closed: `shutdown()` and `close()` do nothing on it. Its threads are daemons, so they do not keep the program from ending. And that means an unfinished task will be cut off along with `main` if nobody is waiting for it.

Exceptions are simpler here than with an ordinary `Future`: `join()` and `invoke()` throw the task's unchecked exception *directly*, without an `ExecutionException` wrapper.

```java run jvm
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    static class Risky extends RecursiveTask<Integer> {
        private final int depth;

        Risky(int depth) {
            this.depth = depth;
        }

        @Override
        protected Integer compute() {
            if (depth == 0) throw new IllegalStateException("bottom");
            Risky deeper = new Risky(depth - 1);
            deeper.fork();
            return deeper.join() + 1;
        }
    }

    public static void main(String[] args) {
        try {
            ForkJoinPool.commonPool().invoke(new Risky(5));
        } catch (IllegalStateException e) {
            Throwable root = e;
            while (root.getCause() != null) root = root.getCause();
            System.out.println("caught " + e.getClass().getSimpleName());
            System.out.println("root cause: " + root.getMessage());
        }
    }
}
```
```output
caught IllegalStateException
root cause: bottom
```

Why the loop over `getCause()`? If the task failed in *another* thread, the pool tries to create a new exception of the same type and puts the real one into it as the cause (if the class has no suitable constructor, the original itself arrives). That way both sides show in the stack trace: where it failed, and who was waiting for it. How many such layers there are depends on who stole from whom, so look for the root cause deep down, not in the first message.

> [!DEEP]
> The same `ForkJoinPool` is hidden beneath virtual threads: their scheduler is a separate pool that assigns runnable virtual threads to carriers. There, however, it works in queue mode (`asyncMode`): each thread takes the oldest task from its deque, not the newest. Recursion benefits from depth, a stream of independent requests from fairness.

:::quiz
A parallel stream downloads 50 pages from the network. What is wrong with that?
- [ ] Streams cannot work with the network
- [ ] The results will arrive in random order even after `toList()`
- [x] The threads of the common pool will fall asleep in reads, and parallel work in the rest of the program will stall
- [ ] Nothing: the pool will create extra threads itself
! The common pool is designed for computation and has roughly as many threads as there are cores. It does not know about your blocking and adds no new threads for an ordinary read. `toList()` preserves the order. For the network use virtual threads or a separate pool.
:::

## When to use ForkJoinPool

Use it if the problem is computational, divides recursively and the pieces may be uneven: walking trees, sorting, image processing, searching through variants. For independent tasks that just arrive one after another an ordinary pool is enough. And for most computations over collections you will not have to write the recursion: `parallelStream()` does the same for you.

:::exercise The weight of a folder
There is a tree of folders: each has its own size of files, `own`, and a list of subfolders. The branches are very uneven. Complete `compute()` of the task `Weigh`, which returns the size of a folder together with everything nested in it: for each subfolder create and start a separate task with `fork()`, and then add up the results with `join()`.

@hint First one loop of `fork()` over all the subfolders, storing the tasks in a list.
@hint Then a second loop with `join()`, preferably from the end of the list. If you merge the two loops into one, there will be no parallelism.

```java starter jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    record Folder(String name, long own, List<Folder> children) {}

    static class Weigh extends RecursiveTask<Long> {
        private final Folder folder;

        Weigh(Folder folder) {
            this.folder = folder;
        }

        @Override
        protected Long compute() {
            return folder.own();    // TODO: add all the subfolders
        }
    }

    static Folder chain(int depth) {        // a long narrow branch
        return depth == 0 ? new Folder("leaf", 1, List.of())
                : new Folder("level", 1, List.of(chain(depth - 1)));
    }

    public static void main(String[] args) {
        Folder photos = new Folder("photos", 500, List.of(chain(99)));
        Folder code = new Folder("code", 20, List.of(
                new Folder("src", 70, List.of()),
                new Folder("test", 10, List.of())));
        Folder root = new Folder("/", 5, List.of(photos, code));

        System.out.println("code: " + ForkJoinPool.commonPool()
                .invoke(new Weigh(code)));
        System.out.println("all:  " + ForkJoinPool.commonPool()
                .invoke(new Weigh(root)));
    }
}
```
```java solution jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    record Folder(String name, long own, List<Folder> children) {}

    static class Weigh extends RecursiveTask<Long> {
        private final Folder folder;

        Weigh(Folder folder) {
            this.folder = folder;
        }

        @Override
        protected Long compute() {
            List<Weigh> tasks = new ArrayList<>();
            for (Folder child : folder.children()) {
                Weigh task = new Weigh(child);
                task.fork();
                tasks.add(task);
            }
            long total = folder.own();
            for (int i = tasks.size() - 1; i >= 0; i--) {
                total += tasks.get(i).join();   // the last is on top
            }
            return total;
        }
    }

    static Folder chain(int depth) {        // a long narrow branch
        return depth == 0 ? new Folder("leaf", 1, List.of())
                : new Folder("level", 1, List.of(chain(depth - 1)));
    }

    public static void main(String[] args) {
        Folder photos = new Folder("photos", 500, List.of(chain(99)));
        Folder code = new Folder("code", 20, List.of(
                new Folder("src", 70, List.of()),
                new Folder("test", 10, List.of())));
        Folder root = new Folder("/", 5, List.of(photos, code));

        System.out.println("code: " + ForkJoinPool.commonPool()
                .invoke(new Weigh(code)));
        System.out.println("all:  " + ForkJoinPool.commonPool()
                .invoke(new Weigh(root)));
    }
}
```
```output
code: 100
all:  705
```
:::

## Summary

- A recursive task divides until it is smaller than the threshold, and then assembles the answer.
- Each thread has its own deque: it takes its own work from the top and steals from the bottom of another's, where the largest pieces lie.
- `join()` helps instead of sleeping, so a task can wait for its subtasks without a deadlock.
- The order: `fork` one half, `compute` the other, `join` the first. Or simply `invokeAll`.
- The common pool is for computation. Blocking work does not belong there.

`join()` still *waits*, even if usefully. Could we not wait at all, and say instead: "when it is ready, do this"? That is exactly what `CompletableFuture` is for.
