# Recursion and the call stack

Let us work out how much a folder on a disk weighs. It contains files, and also folders, which again contain files and folders, and so on. How many nested loops should we write? Three? Five? Nobody knows the depth in advance, and a loop within a loop is no help here.

What does help is an honest definition: **the size of a folder is the sum of the sizes of its files and the sizes of its subfolders**. It refers to itself, and there is no trickery in that, because a subfolder is smaller than the folder. A method that follows such a definition calls itself. This is **recursion**.

Instead of a disk we take an array that contains numbers and other arrays:

```java run
public class Main {
    static int total(Object[] folder) {
        int sum = 0;
        for (Object item : folder) {
            if (item instanceof Object[]) {
                sum += total((Object[]) item);      // a subfolder
            } else {
                sum += (Integer) item;              // a file
            }
        }
        return sum;
    }

    public static void main(String[] args) {
        Object[] photos = {40, 60};
        Object[] music = {100, new Object[]{5, 7}, 20};
        Object[] root = {1, photos, music, 2};
        System.out.println(total(root));
    }
}
```
```output
235
```

(`item instanceof Object[]` checks whether the element is an array.) A dozen lines cope with any nesting. Now let us find out why this works at all and what it costs.

## The two halves of recursion

The classic example is the factorial: 5! = 5 · 4 · 3 · 2 · 1. Notice that 5! = 5 · 4!, and 4! = 4 · 3!. Each step reduces the problem to the same one, only smaller. We have to stop somewhere: 0! = 1 by convention.

```java run
public class Main {
    static long factorial(int n) {
        if (n == 0) return 1;               // the base case
        return n * factorial(n - 1);        // a step to a simpler problem
    }

    static long traced(int n, String indent) {
        System.out.println(indent + "→ factorial(" + n + ")");
        long result = n == 0 ? 1 : n * traced(n - 1, indent + "  ");
        System.out.println(indent + "← " + result);
        return result;
    }

    public static void main(String[] args) {
        System.out.println(factorial(5));
        traced(3, "");
    }
}
```
```output
120
→ factorial(3)
  → factorial(2)
    → factorial(1)
      → factorial(0)
      ← 1
    ← 1
  ← 2
← 6
```

Every correct recursion has two parts:

- the **base case**, a problem so simple that the answer is known at once;
- a **step** that reduces the problem to a smaller one and necessarily *brings it closer* to the base case.

(The type `long` holds factorials only up to 20!; beyond that comes silent overflow.)

To write a recursive method, do not try to follow all the calls in your head. Trust that the method already works for the smaller problem, and think about just two questions: how to get the answer for `n` from the answer for `n - 1`, and when to stop. Mathematicians call this kind of reasoning *induction*.

## Where unfinished calls wait

Look closely at the trace. `factorial(3)` cannot return its result until it learns `factorial(2)`. So the JVM has to remember somewhere: we stopped in the middle of a multiplication, `n` is 3, and we must return to this very spot.

That somewhere is the **call stack**. Every method call puts its own **frame** on the stack: the frame holds the parameters, the local variables and the return address. When the method finishes, its frame is removed, and control goes to the one lying beneath it. Here is the stack at its deepest point:

```text
┌────────────────────────┐
│ factorial  n = 0       │ ← top: running now
├────────────────────────┤
│ factorial  n = 1       │   waiting, then 1 × result
├────────────────────────┤
│ factorial  n = 2       │   waiting, then 2 × result
├────────────────────────┤
│ factorial  n = 3       │   waiting, then 3 × result
├────────────────────────┤
│ main                   │
└────────────────────────┘
```

The variable `n` exists here in four copies at once, and they do not get in each other's way, because each lives in its own frame. Without a separate frame for each call recursion would be impossible. In early Fortran, by the way, that was exactly the case.

The stack is not infinite. Let us take away the base case and see:

```java run jvm throws
public class Main {
    static int countDown(int n) {
        return countDown(n - 1) + 1;    // and stopping?
    }

    public static void main(String[] args) {
        System.out.println(countDown(10));
    }
}
```
```output
Exception in thread "main" java.lang.StackOverflowError
	at Main.countDown(Main.java:3)
	at Main.countDown(Main.java:3)
	at Main.countDown(Main.java:3)
	...
```

`StackOverflowError` means that the frames have filled all the memory set aside for them. Usually that takes several thousand to tens of thousands of calls, depending on the size of a frame, the device and the settings of the thread. One and the same line repeated over and over in a stack trace is a sure sign of recursion that never stops. We will look at this error in detail in the chapter on JVM errors.

> [!WARNING]
> There is a base case, and the program still crashes? Check whether the step really leads to it. `factorial(-1)` passes zero by and heads for minus infinity. Protect yourself with the condition `n <= 0`, or refuse negative numbers on entry.

:::quiz
The method is `static int f(int n) { if (n == 0) return 0; return 1 + f(n - 2); }`. What happens on the call `f(5)`?
- [ ] It returns 2
- [ ] It returns 3
- [ ] It does not compile, because not every path has a `return`
- [x] `StackOverflowError`
! The argument goes 5, 3, 1, −1, −3… It jumps over zero, so the base case is never reached. The compiler does not see this: syntactically both paths have a `return`. For even numbers the method would work, so the bug hides rather well too.
:::

## Recursion that explodes: Fibonacci

Fibonacci numbers are defined like this: the first two are 0 and 1, and each next one is the sum of the previous two. The definition is simply begging to become recursive code. Let us also count how many calls it makes:

```java run
public class Main {
    static long calls = 0;      // one counter shared by all calls

    static long naive(int n) {
        calls++;
        if (n < 2) return n;
        return naive(n - 1) + naive(n - 2);
    }

    static long memo(int n, long[] cache) {
        calls++;
        if (n < 2) return n;
        if (cache[n] == 0) {
            cache[n] = memo(n - 1, cache) + memo(n - 2, cache);
        }
        return cache[n];
    }

    public static void main(String[] args) {
        for (int n : new int[]{10, 20, 30}) {
            calls = 0;
            long slow = naive(n);
            long slowCalls = calls;
            calls = 0;
            long fast = memo(n, new long[n + 1]);
            System.out.println("fib(" + n + ") = " + slow + " " + (slow == fast)
                    + ", calls " + slowCalls + " vs " + calls);
        }
        System.out.println("fib(90) = " + memo(90, new long[91]));
    }
}
```
```output
fib(10) = 55 true, calls 177 vs 19
fib(20) = 6765 true, calls 21891 vs 39
fib(30) = 832040 true, calls 2692537 vs 59
fib(90) = 2880067194370816120
```

We added ten to `n`, and the work grew 123 times. The picture shows the reason: the same values are computed again and again.

```text
                 fib(5)
              ↙          ↘
         fib(4)          fib(3)
        ↙      ↘         ↙    ↘
    fib(3)   fib(2)   fib(2)  fib(1)
    ↙   ↘    ↙   ↘    ↙   ↘
 fib(2) fib(1) ...   ...
```

`fib(3)` is computed twice, `fib(2)` three times. With each level the tree nearly doubles, and that is **exponential** growth. For `n = 90` the naive method would make more than nine quintillion calls. If the JVM managed a billion a second, that would take about three hundred years.

The cure is **memoisation**: once you have computed something, write it down, and next time take the ready answer. The method `memo` stores results in an array, and each value is computed once. The exponential became a straight line: 2n − 1 calls.

The lesson is wider than Fibonacci. When you see two recursive calls in one method, ask whether their subproblems overlap. If they do, you need memory.

## When recursion shines: the Tower of Hanoi

There are three pegs and a stack of disks, from the largest at the bottom to the smallest at the top. The stack has to be moved to another peg, taking one disk at a time and never putting a larger one on a smaller one. Try to draw up a plan for seven disks, and you will get tangled. Now recursively: to move `n` disks from A to C, you have to

1. move the top `n − 1` disks to B (a problem we "already know how to solve");
2. move the largest disk to C;
3. move `n − 1` disks from B to C.

```java run
public class Main {
    static int hanoi(int n, char from, char to, char spare, boolean show) {
        if (n == 0) return 0;
        int moves = hanoi(n - 1, from, spare, to, show);
        if (show) System.out.println("disk " + n + ": " + from + " → " + to);
        moves++;
        return moves + hanoi(n - 1, spare, to, from, show);
    }

    public static void main(String[] args) {
        System.out.println("moves: " + hanoi(3, 'A', 'C', 'B', true));
        System.out.println("for 20 disks: " + hanoi(20, 'A', 'C', 'B', false));
    }
}
```
```output
disk 1: A → C
disk 2: A → B
disk 1: C → B
disk 3: A → C
disk 1: B → A
disk 2: B → C
disk 1: A → C
moves: 7
for 20 disks: 1048575
```

The plan is written in code almost word for word. The number of moves is always 2ⁿ − 1, and fewer is impossible, so this exponential, unlike Fibonacci's, is an honest one: there really is that much work. Memoisation will not help. But the depth of the stack is only `n`: not all the calls are alive at the same time, just the chain from the top to the current one.

:::quiz
The naive `fib(40)` makes hundreds of millions of calls, yet there is no `StackOverflowError`. Why?
- [x] The stack never gets deeper than 40: the first branch finishes and removes its frames before the second begins
- [ ] The JVM notices repeated calls and creates no frames for them
- [ ] The frames of methods that return `long` lie in the heap, not on the stack
- [ ] For recursion the JVM enlarges the stack automatically
! The number of calls affects the time; the depth of nesting affects the stack. The expression `naive(n - 1) + naive(n - 2)` is evaluated from left to right, so the second call starts after the first has finished. The JVM does not notice repetitions, which is precisely why the naive method is slow.
:::

## Tail recursion, or why Java plays no tricks

Look at two ways to compute the sum from 1 to `n`:

```java
static long sum(int n) {
    if (n == 0) return 0;
    return n + sum(n - 1);          // still have to add after returning
}

static long sumTail(int n, long done) {
    if (n == 0) return done;
    return sumTail(n - 1, done + n); // nothing left to do after returning
}
```

In the second method the recursive call is the last action. The frame is no longer needed: after the return it will only pass the result on. Such recursion is called **tail recursion**, and some languages (Scheme, and in simple cases Scala, and Kotlin with `tailrec`) turn it into a loop that uses no stack.

Java **does not do this**: neither `javac` nor HotSpot. One of the main reasons is that in Java the call stack is visible to the program. Exception traces, debuggers and loggers expect to see every call. By quietly throwing frames away the JVM would be showing something untrue. So `sumTail(1_000_000, 0)` duly overflows the stack, and we do the conversion ourselves. It is mechanical: the parameters become variables, and the recursive call becomes an update of them.

```java run
long done = 0;
int n = 1_000_000;
while (n != 0) {
    done += n;          // what used to be the argument done + n
    n--;                // what used to be the argument n - 1
}
System.out.println(done);
```
```output
500000500000
```

## Recursion without recursion: a stack of our own

And if the recursion is not a tail one, as in walking through folders? Then a memory of unfinished work really is needed. But it need not be kept on the call stack. We can set up **a stack of our own** in the heap, where there is incomparably more room:

```java run jvm
public class Main {
    static Object[] nest(int depth) {
        Object[] folder = {1};
        for (int i = 0; i < depth; i++) folder = new Object[]{1, folder};
        return folder;
    }

    static int total(Object[] root) {
        java.util.ArrayDeque<Object[]> todo = new java.util.ArrayDeque<>();
        todo.push(root);
        int sum = 0;
        while (!todo.isEmpty()) {
            for (Object item : todo.pop()) {
                if (item instanceof Object[]) {
                    todo.push((Object[]) item);     // deal with it later
                } else {
                    sum += (Integer) item;
                }
            }
        }
        return sum;
    }

    public static void main(String[] args) {
        System.out.println(total(nest(3)));
        System.out.println(total(nest(200_000)));
    }
}
```
```output
4
200001
```

`ArrayDeque` is a queue that can also work as a stack: `push` puts an item on top, `pop` takes it from there. Instead of "call yourself for the subfolder" we say "put the subfolder on the to-do list". The recursive `total` could not have managed two hundred thousand levels of nesting, and this one did not even notice them.

Which to choose? If the depth is naturally small (a tree of folders, parsing an expression, merge sort, where the depth is log n), recursion is excellent: it is short and clear. If the depth depends on the size of the data, and all the more so on data from outside, use a loop or a stack of your own.

> [!DEEP]
> Is recursion slower than a loop? A little: each call creates a frame. HotSpot's JIT compiler can inline a recursive method into itself, but by default only one level deep. In problems where each step does some real work you will not feel the difference. Choose by clarity, and measure when it is actually slow.

:::exercise All permutations
Print all permutations of the letters of a string, each on a new line. The order is this: first all those that begin with the first letter of the string, then those with the second, and likewise for the remaining letters. For `abc` the first is `abc` and the last `cba`.

The method `permute(prefix, rest)` receives the part already built and the letters that are left.

@hint The base case: no letters are left, so `prefix` is a finished permutation. Print it.
@hint The step: for each letter of `rest`, append it to `prefix` and call yourself with the rest without that letter.
@hint The rest without letter `i` is `rest.substring(0, i) + rest.substring(i + 1)`.

```java starter
public class Main {
    static void permute(String prefix, String rest) {
        // TODO: the base case
        // TODO: a loop over the letters of rest
    }

    public static void main(String[] args) {
        permute("", "abc");
        permute("", "go");
    }
}
```
```java solution
public class Main {
    static void permute(String prefix, String rest) {
        if (rest.isEmpty()) {
            System.out.println(prefix);
            return;
        }
        for (int i = 0; i < rest.length(); i++) {
            String others = rest.substring(0, i) + rest.substring(i + 1);
            permute(prefix + rest.charAt(i), others);
        }
    }

    public static void main(String[] args) {
        permute("", "abc");
        permute("", "go");
    }
}
```
```output
abc
acb
bac
bca
cab
cba
go
og
```
:::

## Summary

- A recursive method reduces a problem to a smaller one of the same kind. It needs a base case and a step that leads to it.
- Every call has a frame of its own on the stack, with its own variables. The stack is finite, and too great a depth gives a `StackOverflowError`.
- If subproblems repeat, memoisation turns exponential work into linear.
- The JVM does not remove tail calls, so convert them into a loop yourself.
- Any recursion can be rewritten as a loop with a stack of your own in the heap.

We have talked a lot about the stack and the heap but drawn them only schematically. In the next lesson we will follow a program instruction by instruction and see where each value lives and when it dies.
