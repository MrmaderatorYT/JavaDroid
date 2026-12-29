# Closures and effectively final

Here is a method that returns a function. Read it and try to find something suspicious:

```java run
import java.util.function.IntUnaryOperator;

public class Main {
    static IntUnaryOperator multiplier(int factor) {
        return x -> x * factor;
    }

    public static void main(String[] args) {
        IntUnaryOperator triple = multiplier(3);
        IntUnaryOperator tenfold = multiplier(10);
        System.out.println(triple.applyAsInt(7));
        System.out.println(tenfold.applyAsInt(7));
    }
}
```
```output
21
70
```

The suspicious thing is `factor`. It is a parameter, hence a local variable, and local variables live in a stack frame. When `multiplier` returned its result, its frame vanished together with `factor`. Yet we call `triple` *after* that, and it remembers its 3 perfectly well! What is more, `tenfold` remembers 10, so these are two separate memories.

A function that has taken along variables from the place where it was born is called a **closure**. The lambda is said to have *captured* those variables. In this lesson we will find out what exactly it captures, and from that the reason for the best-known restriction on lambdas in Java will follow by itself.

## A lambda takes a copy

The answer is simple: a lambda keeps no link to the variable. At the moment of creation the value of `factor` is **copied** into a new object on the heap. It is roughly as if we had written the class ourselves:

```java
final class Multiplier implements IntUnaryOperator {
    private final int factor;                 // a copy
    Multiplier(int factor) { this.factor = factor; }

    public int applyAsInt(int x) { return x * factor; }
}
```

```text
        STACK                         HEAP
┌───────────────────┐
│ multiplier(3)     │        ┌───────────────────┐
│   factor = 3 ─────┼─copy──►│ lambda            │
└───────────────────┘   ┌───►│   factor = 3      │
  (frame will vanish)   │    └───────────────────┘
┌───────────────────┐   │    ┌───────────────────┐
│ main              │   │ ┌─►│ lambda            │
│   triple  ────────┼───┘ │  │   factor = 10     │
│   tenfold ────────┼─────┘  └───────────────────┘
└───────────────────┘
```

The frame can safely disappear, the copy no longer depends on it. Every call to `multiplier` creates a new object with its own value, so `triple` and `tenfold` do not get in each other's way.

If the variable is of a reference type, it is the *reference* that is copied, as always in Java. There is still only one object. Remember this, we will need it shortly.

## Why you cannot change the variable

And now the most famous mistake of everyone getting to know lambdas. We are counting long words:

```java compile-fail
int count = 0;
List.of("ant", "tortoise", "lion", "crocodile").forEach(w -> {
    if (w.length() > 4) count++;
});
System.out.println(count);
```

`javac` objects: `local variables referenced from a lambda expression must be final or effectively final`. The local variables a lambda touches have to be unchanging: either declared `final`, or **effectively final**, meaning that their value never changes after the first assignment. You do not have to write the word `final`, the compiler checks for itself.

It looks like a whim. In fact it is a direct consequence of copying. Imagine the compiler allowed this code. The lambda would get *its own copy* of `count` and increment that. The `count` in the method would remain zero, and the program would print 0. The code looks as though there is one variable, and there would be two. The language designers decided that it is better not to compile than to deceive quietly.

The check works in both directions. You cannot change the variable in the lambda, nor *after* it:

```java compile-fail
String name = "Marko";
Runnable hello = () -> System.out.println("Welcome, " + name);
name = "Sofiia";
hello.run();
```

What should this program print? Some will expect "Marko", because that was the name when the lambda was created. Others "Sofiia", because that is the name when it runs. Both views are reasonable. When reasonable people read the same code differently, it is better not to allow such code.

> [!DEEP]
> Could it have been done differently? Yes. In JavaScript, Python, C# and Kotlin a lambda captures the *variable* itself: the compiler moves it to the heap into a small box object, and everyone works with the shared box. That is convenient, but if another thread runs the lambda, the shared variable becomes a place for a race. Local variables in Java have a rare guarantee: *only* one thread ever has access to them, the one whose stack it is. The effectively final restriction preserves that guarantee. Lambdas were added to the language largely for the sake of parallel processing, so the designers put safety above convenience.

:::quiz
Which variable is effectively final at the point where the lambda captures it?
- [ ] `int a = 1; a++; Runnable r = () -> print(a);`
- [x] `int a; if (flag) a = 1; else a = 2; Runnable r = () -> print(a);`
- [ ] `int a = 1; Runnable r = () -> print(a); a = 2;`
- [ ] `int a = 1; Runnable r = () -> print(a++);`
! In the second option the variable gets a value exactly once, even though in different branches. In the others it is changed again: before the lambda, after it or inside it. Where the change happens does not matter, the mere fact is enough.
:::

## The for loop: one variable or many

In loops the rule gives an unexpected result. An ordinary `for` with a counter does not compile:

```java compile-fail
List<Runnable> tasks = new ArrayList<>();
for (int i = 0; i < 3; i++) {
    tasks.add(() -> System.out.println(i));
}
```

The variable `i` here is *one for the whole loop*, and `i++` changes it. A for-each loop, on the other hand, works, because its variable is **new** every time: at each step it is declared afresh and never changes after that. The same trick saves the ordinary `for` too: it is enough to copy the counter into a local variable of the body:

```java run
List<Runnable> tasks = new ArrayList<>();

for (String s : List.of("one", "two")) {
    tasks.add(() -> System.out.println(s));
}
for (int i = 0; i < 3; i++) {
    int copy = i;                 // new at every step
    tasks.add(() -> System.out.println(copy));
}
tasks.forEach(Runnable::run);
```
```output
one
two
0
1
2
```

The line `int copy = i;` looks redundant, and one day an inexperienced colleague will want to remove it. Now you can explain what it does: it gives each lambda an unchanging value of its own.

> [!NOTE]
> In old JavaScript (with `var`) such a loop runs and prints `3`, `3`, `3`, because all the functions look at the same variable. A whole generation of web developers stepped on that rake. Java refuses to compile precisely so that this cannot happen.

## The array trick

The restriction applies to the *variable*, not to the object it points to. The array variable does not change, but its cell is free to:

```java run
int[] count = {0};
List.of("ant", "tortoise", "lion", "crocodile").forEach(w -> {
    if (w.length() > 4) count[0]++;
});
System.out.println(count[0]);
```
```output
2
```

The compiler is happy. The reference to the array is copied, but there is only one array, and the lambda and the method see the same cell. We have built with our own hands the very box Java does not provide.

You will see this trick in other people's code hundreds of times. Is it worth repeating? In simple sequential code it works. But it goes round a safeguard that was not put there by accident. If several threads run the lambda, `count[0]++` turns into a race, and some of the increments are lost. The compiler will no longer warn you, because you have outwitted it.

Better options, starting with the simplest:

- an ordinary `for` loop, in which `count++` is perfectly legal;
- a stream that does the counting itself: `words.stream().filter(w -> w.length() > 4).count()`; streams are the subject of the next chapter;
- `AtomicInteger`, if the lambda really does run in several threads.

> [!WARNING]
> If you reach for a one-element array to "fool" the compiler, stop for a second. Usually it is a sign that the function is quietly doing something on the side, that is, it has a *side effect*, when it was asked to compute and return a result.

## The rule does not apply to fields

Then why can you change a field of an object inside a lambda?

```java run
public class Main {
    private int clicks = 0;

    Runnable listener() {
        return () -> {
            clicks++;
            System.out.println("clicks: " + clicks);
        };
    }

    public static void main(String[] args) {
        Main window = new Main();
        Runnable onClick = window.listener();
        onClick.run();
        onClick.run();
        System.out.println(window.clicks);
    }
}
```
```output
clicks: 1
clicks: 2
2
```

Because `clicks` is really `this.clicks`. The lambda captured not the field but `this`, a reference to the object `window`. That reference never changes, while the field lives on the heap where everyone can see it. There is nothing to copy and nothing to be deceived about.

But this has a price that is easy to forget. A lambda that has touched even one field or method of an object **holds on to the whole object**. Put it into a long-lived list of listeners, and the garbage collector will not be able to remove `window` for as long as the list is alive. On Android this is a classic cause of memory leaks: a listener holds a screen the user closed long ago. If you need only one value from a field, copy it into a local variable, and the lambda will capture just that.

:::quiz
What does the lambda `() -> title.length()` capture if `title` is a field of the current object?
- [ ] A copy of the string `title`
- [ ] A copy of the reference `title` as it was when the lambda was created
- [ ] Nothing: a lambda does not capture fields, because they are on the heap
- [x] The reference `this`, and it reads `title` on every call
! `title` is short for `this.title`. What is captured is `this`, so the lambda sees the new value of the field if it is changed later, and it prevents the object itself from being collected.
:::

## State inside a closure

A captured object can also be private, known to nobody but the lambda itself. That gives a function a memory of its own. Here is a number generator:

```java run
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

public class Main {
    static IntSupplier counterFrom(int start) {
        AtomicInteger next = new AtomicInteger(start);
        return () -> next.getAndIncrement();
    }

    public static void main(String[] args) {
        IntSupplier invoices = counterFrom(100);
        IntSupplier tickets = counterFrom(1);

        System.out.println(invoices.getAsInt());
        System.out.println(invoices.getAsInt());
        System.out.println(tickets.getAsInt());
        System.out.println(invoices.getAsInt());
    }
}
```
```output
100
101
1
102
```

Formally the variable `next` is local, but the frame of `counterFrom` is gone, and the only way to reach it is through the lambda. This is encapsulation without any class: private state that nobody outside can even name. `AtomicInteger` serves here as the same "box" as the array, only safe for threads.

Would it not be simpler to write a class `Counter`? If the state gets a second operation (reset, peek), then yes. A closure is good where there is exactly one action.

## Remembering results

Let us put everything together and write a truly useful higher-order function. When we talked about `Supplier`, we saw that a function computes its result anew every time. If the computation is expensive and the answers for equal arguments are equal, they are worth remembering. This technique is called **memoization**:

```java run
import java.util.*;
import java.util.function.Function;

public class Main {
    static <T, R> Function<T, R> memoize(Function<T, R> slow) {
        Map<T, R> cache = new HashMap<>();
        return key -> {
            if (!cache.containsKey(key)) {
                cache.put(key, slow.apply(key));
            }
            return cache.get(key);
        };
    }

    public static void main(String[] args) {
        Function<Integer, Integer> square = n -> {
            System.out.println("  computing " + n + "²");
            return n * n;
        };
        Function<Integer, Integer> fast = memoize(square);

        System.out.println(fast.apply(12));
        System.out.println(fast.apply(12));
        System.out.println(fast.apply(5));
    }
}
```
```output
  computing 12²
144
144
  computing 5²
25
```

The second call with 12 computed nothing. The method `memoize` does not know *what* `slow` computes; it took a function and returned an improved one, with a memory. The lambda captured two things, `slow` and `cache`, and every memoized function has a cache of its own.

Three cautions without which this technique is dangerous:

- The function has to be **pure**: its result depends only on the argument. To memoize "what time is it" is to stop time.
- The cache grows and never shrinks. For millions of different keys you need a limit, as in the LRU cache from the chapter on collections.
- `HashMap` is not designed for several threads at once.

> [!TIP]
> `Map` has a method `computeIfAbsent(key, slow)` that does the same in one line. We wrote the longer version not just for clarity. If `slow` is *recursive* and itself turns to the same cache, `HashMap.computeIfAbsent` notices that the map changed in the middle of the computation and throws `ConcurrentModificationException`. The version with `containsKey` and `put` copes with that.

:::exercise The limiter
Write a method `limit(int max, Runnable action)` that returns a new `Runnable`. The first `max` times it is run, it performs `action`, and every time after that it prints `limit reached` instead.

Every call to `limit` has to count independently of the others.

@hint The counter has to outlive the method, so you need an object: an `AtomicInteger` or a one-element array.
@hint Create the counter in `limit`, *outside* the lambda, or it will start from zero every time.
@hint `if (used.getAndIncrement() < max) action.run(); else …`

```java starter
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static Runnable limit(int max, Runnable action) {
        return action;   // TODO
    }

    public static void main(String[] args) {
        Runnable coffee = limit(2, () -> System.out.println("coffee"));
        Runnable tea = limit(1, () -> System.out.println("tea"));
        coffee.run();
        tea.run();
        coffee.run();
        coffee.run();
        tea.run();
    }
}
```
```java solution
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static Runnable limit(int max, Runnable action) {
        AtomicInteger used = new AtomicInteger();
        return () -> {
            if (used.getAndIncrement() < max) {
                action.run();
            } else {
                System.out.println("limit reached");
            }
        };
    }

    public static void main(String[] args) {
        Runnable coffee = limit(2, () -> System.out.println("coffee"));
        Runnable tea = limit(1, () -> System.out.println("tea"));
        coffee.run();
        tea.run();
        coffee.run();
        coffee.run();
        tea.run();
    }
}
```
```output
coffee
tea
coffee
limit reached
limit reached
```
:::

## Summary

- A closure is a function together with the values it has captured. What is captured is a *copy* of the value, so the function can outlive the method in which it was born.
- Because of the copying, a captured local variable must be effectively final: otherwise the copy and the original would drift apart unnoticed.
- In a `for` loop copy the counter into a new variable; in for-each it is new at every step anyway.
- A one-element array gets round the ban, but along with it round the protection against races.
- Fields are accessible through the captured `this`, and that means the lambda keeps the whole object alive.
- A function can return a function with hidden state of its own: counters, limiters, memoization.

You now have a whole chest full of functions. The next lesson shows a type made almost entirely of them, and uses them to solve the problem that one famous computer scientist called his billion-dollar mistake.
