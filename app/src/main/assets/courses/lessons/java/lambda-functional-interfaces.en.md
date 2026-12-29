# Function, Predicate, Supplier, Consumer

In the previous lesson we wrote two interfaces of our own, `Rule` and `Edit`. Imagine every author of every library doing that. One calls a string check `Rule` with a method `check`, another calls it `Filter` with a method `accept`, a third `Condition` with a method `isTrue`. In meaning they are one and the same: take a string, return a `boolean`. But to the compiler they are three incompatible types, and a rule from the first library cannot be passed to the second.

That is why, along with lambdas, Java 8 brought the package `java.util.function`: a shared vocabulary for "pieces of behaviour". It contains 43 interfaces. That sounds frightening, but there are only four real ideas in there; the rest are variations on them.

## Four questions

Any function can be described by two questions: does it **take** anything, and does it **return** anything. The whole classification follows from that:

| Interface | Method | Takes | Returns | Role |
|---|---|---|---|---|
| `Supplier<T>` | `get()` | nothing | `T` | supplies |
| `Consumer<T>` | `accept(t)` | `T` | nothing | consumes |
| `Function<T, R>` | `apply(t)` | `T` | `R` | transforms |
| `Predicate<T>` | `test(t)` | `T` | `boolean` | checks |

Strictly speaking, a predicate is a special case of a function. But checks are so common that they have earned a name of their own and, more importantly, a primitive `boolean` instead of a boxed `Boolean`.

Let us see all four at work. Here is a small method that processes an order while knowing nothing about orders or about processing:

```java run
import java.util.function.*;

public class Main {
    static <T, R> void process(Supplier<T> source,
                               Predicate<T> accepted,
                               Function<T, R> convert,
                               Consumer<R> target) {
        T item = source.get();
        if (accepted.test(item)) {
            target.accept(convert.apply(item));
        } else {
            System.out.println("skipped: " + item);
        }
    }

    public static void main(String[] args) {
        process(() -> "  coffee  ",
                s -> !s.isBlank(),
                s -> s.strip().length(),
                n -> System.out.println("letters: " + n));

        process(() -> -15,
                n -> n >= 0,
                n -> Math.sqrt(n),
                r -> System.out.println("root: " + r));
    }
}
```
```output
letters: 6
skipped: -15
```

The `process` method is a skeleton: what to do in which order. The filling comes from outside. Methods that take or return functions are called **higher-order functions**, and the whole Stream API, which we will reach in the next chapter, rests on them.

## The family grows

Almost all of the other 43 interfaces come from these four by three rules. Once you understand the rules, you do not have to learn the names, you can guess them.

**Rule one: two arguments, prefix `Bi`.** `BiFunction<T, U, R>` takes two values and returns a third, `BiPredicate<T, U>` checks a pair, `BiConsumer<T, U>` consumes a pair. It is a `BiConsumer` that the `forEach` method of `Map` takes: a key and a value. There is no `TriFunction`, though: for three arguments you write the interface yourself.

**Rule two: same types, `Operator`.** If a function takes and returns the same type, `Function<String, String>` is shortened to `UnaryOperator<String>`, and `BiFunction<T, T, T>` to `BinaryOperator<T>`. This is real inheritance: `UnaryOperator<T>` extends `Function<T, T>`, so you can pass it wherever a function is expected.

**Rule three: primitives go into the name.** The prefix `Int`, `Long` or `Double` says that the function *takes* a primitive: `IntPredicate`, `DoubleConsumer`, `IntFunction<R>`. The words `ToInt`, `ToLong` and `ToDouble` say that it *returns* one: `ToIntFunction<T>`. Sometimes you get both: `IntToDoubleFunction`. A supplier takes nothing, so its prefix can only mean the result: `IntSupplier` returns an `int`, and `BooleanSupplier` a `boolean`. And one more hybrid: `ObjIntConsumer<T>` consumes an object together with an `int`.

```java run
BiFunction<Integer, Integer, String> range = (a, b) -> a + "…" + b;
UnaryOperator<String> twice = s -> s + s;
BinaryOperator<Integer> larger = (a, b) -> a > b ? a : b;
ToIntFunction<String> length = s -> s.length();
IntPredicate even = n -> n % 2 == 0;
IntToDoubleFunction half = n -> n / 2.0;

System.out.println(range.apply(1, 10));
System.out.println(twice.apply("tick"));
System.out.println(larger.apply(7, 3));
System.out.println(length.applyAsInt("hello"));
System.out.println(even.test(5));
System.out.println(half.applyAsDouble(5));
```
```output
1…10
ticktick
7
5
false
2.5
```

Look at the method names: if the result is primitive, the method is called `applyAsInt` or `applyAsDouble`, not just `apply`. It is annoying until you get used to it, but the call itself tells you there will be no boxing.

### Why have separate primitive versions

You know from the chapter on generics that `Function<int, int>` is impossible: a type argument can only be a reference type. You would have to write `Function<Integer, Integer>`, and that means unboxing the argument, computing, and boxing the result into a new object. Once, it is a trifle. A million times in a loop, it is a million unnecessary objects and work for the garbage collector. `IntUnaryOperator` deals with a bare `int` from start to finish.

> [!TIP]
> Your IDE will tell you too, but the rule is simple: if you see `Integer`, `Long` or `Double` among the type arguments, look for a primitive relative. `Function<T, Boolean>` should almost always be `Predicate<T>`.

:::quiz
You need a function that takes a `String` and returns a `double` (a price read from text, for example). Which interface fits best?
- [ ] `DoubleFunction<String>`
- [x] `ToDoubleFunction<String>`
- [ ] `DoubleSupplier`
- [ ] `Function<String, Double>`
! `ToDouble…` means "returns a double". `DoubleFunction<String>` does the opposite: it takes a `double` and returns a `String`. `DoubleSupplier` takes nothing. `Function<String, Double>` will work too, but it boxes every result into an object.
:::

## Functions can be combined

This is where it gets really interesting. A function is now an object, and an object can have methods. Those methods know how to join small functions into bigger ones.

### andThen and compose

```java run
Function<Integer, Integer> addOne = x -> x + 1;
Function<Integer, Integer> triple = x -> x * 3;

System.out.println(addOne.andThen(triple).apply(5));
System.out.println(addOne.compose(triple).apply(5));
```
```output
18
16
```

`f.andThen(g)` reads from left to right: first `f`, *then* `g`. That is, (5 + 1) · 3 = 18. `f.compose(g)` is the other way round, as in mathematics with f(g(x)): first `g`, then `f`, so 5 · 3 + 1 = 16.

```text
andThen:   5 ──► [addOne] ──► 6 ──► [triple] ──► 18
compose:   5 ──► [triple] ──► 15 ─► [addOne] ──► 16
```

In code `andThen` is used more often, because the reading order matches the order of execution. It is important to understand that the calls to `andThen` and `compose` themselves **compute nothing**. They return a new function, and the work begins with `apply`. The entire implementation in the library is one line: `return (T t) -> after.apply(apply(t));`.

`Consumer` and `BiConsumer` have `andThen` too (perform two actions on the same values), and so does `BiFunction` (process the result). `Supplier` does not.

### and, or, negate

Predicates are combined with logical operations. Suppose we have to pick words for a crossword:

```java run
Predicate<String> longEnough = s -> s.length() >= 4;
Predicate<String> hasSpace = s -> s.contains(" ");
Predicate<String> fits = longEnough.and(hasSpace.negate());

for (String s : List.of("cat", "giraffe", "snow leopard")) {
    System.out.println(s + ": " + fits.test(s));
}

List<String> words = new ArrayList<>(List.of("a", "", "be", " "));
Predicate<String> filled = s -> !s.isBlank();
words.removeIf(filled.negate());
System.out.println(words);
```
```output
cat: false
giraffe: true
snow leopard: false
[a, be]
```

`and` and `or` are as thrifty as `&&` and `||`: if the first part already settles the answer, the second is not called. So `notNull.and(notEmpty)` is safe: with `null` the second check is never reached.

> [!WARNING]
> A chain is read strictly from left to right, with no precedence. `a.or(b).and(c)` means `(a || b) && c`, whereas in the ordinary expression `a || b && c` the `&&` would go first. Methods know nothing about operator precedence.

The last lines of the example show the dark side too. `filled` already contains a negation, and we negate it once more to remove the blank words. The two negations cancel out, and `words.removeIf(s -> s.isBlank())` would have been enough. Combining functions easily turns into a puzzle. If you had to read it twice, name the parts or write a single clear lambda.

## Currying: a function that returns a function

`Function` takes one argument. But what if its second type, the result, is also a function?

```java run
Function<Integer, Function<Integer, Integer>> discount =
        percent -> price -> price - price * percent / 100;

Function<Integer, Integer> student = discount.apply(20);
Function<Integer, Integer> blackFriday = discount.apply(50);

System.out.println(student.apply(300));
System.out.println(blackFriday.apply(300));
System.out.println(discount.apply(10).apply(1000));
```
```output
240
150
900
```

Read `percent -> price -> …` as "take `percent` and return a function that takes `price`…". Instead of one function of two arguments we have two functions of one. This technique is called **currying**, after the logician Haskell Curry.

The practical benefit is *partial application*: we set the percentage once and got a ready-made "student discount" that can be passed wherever a plain `Function<Integer, Integer>` is expected. The function `student` remembers its 20, even though the `apply` method that received it finished long ago. How it manages that we will find out in the lesson on closures.

Two levels are quite enough for Java. At the third, the type of the variable gets longer than the code itself.

## Supplier: compute it when asked

`Supplier` looks like the dullest of the four: takes nothing, returns something. Why pass a function if you can pass the value itself? Because a value is computed **straight away**, and a function **when it is called**. And if it is not called, then never.

```java run
public class Main {
    static String expensiveReport() {
        System.out.println("  …building the report");
        return "a 300-page report";
    }

    static void logEager(boolean enabled, String message) {
        if (enabled) System.out.println(message);
    }

    static void logLazy(boolean enabled,
            java.util.function.Supplier<String> message) {
        if (enabled) System.out.println(message.get());
    }

    public static void main(String[] args) {
        System.out.println("value:");
        logEager(false, expensiveReport());
        System.out.println("supplier:");
        logLazy(false, () -> expensiveReport());
        System.out.println("enabled:");
        logLazy(true, () -> expensiveReport());
    }
}
```
```output
value:
  …building the report
supplier:
enabled:
  …building the report
a 300-page report
```

In the first case logging was off, yet the report was built all the same: Java evaluates arguments before the method is called. In the second we passed only a *promise* to build it, and it was never needed. This is called **lazy evaluation**. The logging methods in `java.util.logging`, `Optional.orElseGet` and `Objects.requireNonNull(x, supplier)` all work this way.

:::quiz
How many times will `load()` run with the line `Supplier<Config> s = () -> load();` if the program then calls `s.get()` twice?
- [ ] Once, during the assignment
- [ ] Once, at the first `get()`; after that the result comes from memory
- [x] Twice, once for each `get()`
- [ ] Three times: during the assignment and on each `get()`
! A lambda is code, not a result. Every `get()` runs its body again. `Supplier` itself remembers nothing; if you need the value remembered, you write that separately, and we will do so in the lesson on closures.
:::

## Checked exceptions do not get through

Sooner or later you will try to write something like this:

```java compile-fail
Function<Path, String> read = path -> Files.readString(path);
```

`javac` refuses: `unreported exception IOException; must be caught or declared to be thrown`. And you cannot add `throws` to a lambda. The reason is that the lambda implements `Function.apply`, whose signature promises no checked exceptions. You remember from the chapter on exceptions that an implementation has no right to throw more than its interface allows. The code that calls `apply` is simply not prepared for an `IOException`.

There are three honest ways out. The first is to catch the exception inside the lambda and wrap it in an unchecked one. For I/O the library even has a ready-made wrapper, `UncheckedIOException`:

```java
Function<Path, String> read = path -> {
    try {
        return Files.readString(path);
    } catch (IOException e) {
        throw new UncheckedIOException(e);
    }
};
```

The second is to declare your own functional interface whose method has `throws`. Nobody forces you to use only the standard ones. The third combines the first two: your own interface plus one translator method that wraps the exception for you. The wrapper is written once, and the lambdas stay short:

```java run
import java.util.function.Function;

public class Main {
    @FunctionalInterface
    interface Risky<T, R> {
        R apply(T value) throws Exception;
    }

    static <T, R> Function<T, R> unchecked(Risky<T, R> risky) {
        return value -> {
            try {
                return risky.apply(value);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        };
    }

    static String fetch(String name) throws Exception {
        if (name.isEmpty()) throw new Exception("empty name");
        return "profile of " + name;
    }

    public static void main(String[] args) {
        Function<String, String> load = unchecked(n -> fetch(n));
        System.out.println(load.apply("olena"));
        try {
            load.apply("");
        } catch (IllegalStateException e) {
            System.out.println("error: " + e.getMessage());
            System.out.println("cause: "
                    + e.getCause().getClass().getSimpleName());
        }
    }
}
```
```output
profile of olena
error: empty name
cause: Exception
```

We let unchecked exceptions through unchanged and wrap checked ones, keeping the cause. Swallowing the exception with an empty `catch` just to make the lambda compile is the worst solution of all: the error disappears, and with it any chance of finding it.

> [!NOTE]
> Among the standard interfaces there is one that allows any exception: `Callable<V>` from the package `java.util.concurrent`. Its method `V call() throws Exception` resembles `Supplier`, but it is allowed to fail. It is used when a task is handed over to another thread, and we will meet it again in the chapter on executors.

## Standard or your own

A ready-made interface is better when the function is general: transform, select, create. Everyone knows it, it can be combined, and libraries accept it.

One of your own is justified when:

- the name carries meaning: `PricingRule` in a signature says more than `BiFunction<Order, Customer, Double>`;
- you need checked exceptions, three arguments or `default` methods of your own;
- the interface has rules worth describing in the documentation. That is why `Comparator` is not just a `ToIntBiFunction`: it has a contract.

:::exercise A validator made of parts
A sign-up form checks the user name. Instead of one big `if`, assemble the check from small predicates.

Complete three predicates: `longEnough` (at least 3 characters), `noSpaces` (contains no space), `reserved` (equals `admin` or `root`). Then build `valid` out of them: the name is long enough, has no spaces and is **not** reserved. Use `and` and `negate`, not `&&`.

Also write a function `normalize` that removes the spaces at both ends and *then* converts to lower case; put it together from two functions with `andThen`. Change the case by calling `toLowerCase(Locale.ROOT)`.

The loop in `main` is ready: it normalises a name, checks it and prints.

@hint `reserved` is handy to write with a set: `s -> Set.of("admin", "root").contains(s)`.
@hint `valid` is `longEnough.and(noSpaces).and(reserved.negate())`.
@hint `UnaryOperator<String> strip = s -> s.strip();`, and then `strip.andThen(…)` gives a `Function<String, String>`.

```java starter
import java.util.*;
import java.util.function.*;

public class Main {
    public static void main(String[] args) {
        Predicate<String> longEnough = s -> true;   // TODO
        Predicate<String> noSpaces = s -> true;     // TODO
        Predicate<String> reserved = s -> false;    // TODO
        Predicate<String> valid = longEnough;       // TODO

        Function<String, String> normalize = s -> s; // TODO

        for (String raw : List.of(" Olena ", "Admin", "ab", "big cat")) {
            String name = normalize.apply(raw);
            System.out.println(name + " -> " + valid.test(name));
        }
    }
}
```
```java solution
import java.util.*;
import java.util.function.*;

public class Main {
    public static void main(String[] args) {
        Predicate<String> longEnough = s -> s.length() >= 3;
        Predicate<String> noSpaces = s -> !s.contains(" ");
        Predicate<String> reserved =
                s -> Set.of("admin", "root").contains(s);
        Predicate<String> valid = longEnough
                .and(noSpaces)
                .and(reserved.negate());

        UnaryOperator<String> strip = s -> s.strip();
        Function<String, String> normalize =
                strip.andThen(s -> s.toLowerCase(Locale.ROOT));

        for (String raw : List.of(" Olena ", "Admin", "ab", "big cat")) {
            String name = normalize.apply(raw);
            System.out.println(name + " -> " + valid.test(name));
        }
    }
}
```
```output
olena -> true
admin -> false
ab -> false
big cat -> false
```
:::

## Summary

- Four basic roles: `Supplier` supplies, `Consumer` consumes, `Function` transforms, `Predicate` checks. The rest are variations with `Bi`, `Operator` and primitives in the name.
- Primitive versions save you from boxing: `IntFunction` takes an `int`, `ToIntFunction` returns an `int`, and `IntSupplier` can only return one.
- Functions combine: `andThen`, `compose`, `and`, `or` and `negate` return a new function and compute nothing.
- `Supplier` puts a computation off until the result is really needed, and repeats it on every `get()`.
- A checked exception will not pass through a standard interface: wrap it, keeping the cause, or declare an interface of your own.

If you look closely, many of our lambdas merely pass their argument on: `s -> s.strip()`, `n -> fetch(n)`. There is an even shorter way to write those, and the next lesson is devoted to it.
