# Method references

Look at these lambdas and try to find something they have in common:

```java
s -> s.length()
s -> System.out.println(s)
s -> Integer.parseInt(s)
() -> new ArrayList<>()
```

None of them does anything of its own. Each immediately passes the work to an existing method or constructor, along with everything it received. It is like hiring a go-between whose only job is to repeat things word for word. Would it not be simpler to hand over the phone number of the person you actually need to talk to?

That is exactly what Java lets you do. `String::length` means "here is a method, call it directly". This is a **method reference**:

```java run
List<String> words = List.of("cat", "lizard", "fox");

words.forEach(w -> System.out.println(w));   // via a go-between
words.forEach(System.out::println);          // directly
```
```output
cat
lizard
fox
cat
lizard
fox
```

The result is the same, and so is the type: `Consumer<String>`. The double colon does not call anything, which is why there are no parentheses with arguments. It only *names* the method; whoever receives the reference will call it.

## Four kinds

The notation looks the same, `something::name`, but different things may stand on the left, and that decides where the arguments go. There are exactly four kinds:

| Kind | Example | Equivalent lambda |
|---|---|---|
| static method | `Integer::parseInt` | `s -> Integer.parseInt(s)` |
| method of a particular object | `System.out::println` | `x -> System.out.println(x)` |
| method of *some* object of a type | `String::length` | `s -> s.length()` |
| constructor | `ArrayList::new` | `() -> new ArrayList<>()` |

The first and the second are simple: all the arguments go into the parentheses. The third kind needs attention.

### The first argument becomes the receiver

`String::length` looks as if `length` were static. But it is not static, it needs a string whose length is being asked for! Where will that come from? From the **first argument** of the function.

When there are two arguments, the first becomes the object before the dot and the second goes into the parentheses:

```java run
Function<String, Integer> length = String::length;
BiFunction<String, String, Boolean> starts = String::startsWith;
Comparator<String> order = String::compareToIgnoreCase;

System.out.println(length.apply("sourdough"));
System.out.println(starts.apply("sourdough", "sour"));
System.out.println(starts.apply("sour", "sourdough"));

List<String> names = new ArrayList<>(List.of("bob", "Eve", "Alice"));
names.sort(order);
System.out.println(names);
```
```output
9
true
false
[Alice, bob, Eve]
```

```text
BiFunction<String, String, Boolean>  starts

starts.apply( "sourdough" ,  "sour" )
                  │             │
                  ▼             ▼
             "sourdough".startsWith("sour")
```

This works especially nicely with comparators. `Comparator<String>` expects a function of two strings that returns an `int`, while `compareToIgnoreCase` has a single parameter. Together with the receiver, though, there are exactly two of them.

### Bound and unbound

The second and third kinds are easy to confuse, so let us compare them side by side:

```java run
String greeting = "Hello";

Function<String, String> bound = greeting::concat;
BiFunction<String, String, String> unbound = String::concat;

System.out.println(bound.apply(", Odesa"));
System.out.println(unbound.apply("Good", " evening"));
```
```output
Hello, Odesa
Good evening
```

`greeting::concat` is a **bound** reference: the object is already known, and all that is left is to say what to append. `String::concat` is **unbound**: the object will come later, as the first argument. There is a simple way to tell them apart: look at what is to the left of `::`. If it is a variable or an expression, the object is bound. If it is a class name and the method is not static, the object is expected among the arguments.

:::quiz
The method `isBefore(LocalDate other)` of the class `LocalDate` is not static. Which type suits `LocalDate::isBefore`?
- [ ] `Predicate<LocalDate>`
- [ ] `Supplier<Boolean>`
- [x] `BiPredicate<LocalDate, LocalDate>`
- [ ] None: for a non-static method there has to be an object on the left
! On the left is a class name, so the object comes as the first argument and `other` as the second. Together that is two dates in and a `boolean` out. `Predicate<LocalDate>` would suit the bound `someDate::isBefore`.
:::

## Constructors and arrays

A constructor is also a way to get a result from arguments, so you can refer to it too. Instead of a method name you write `new`. Which of several constructors to take is decided by the target type:

```java run
public class Main {
    record City(String name, int people) {
        City(String name) { this(name, 0); }
    }

    public static void main(String[] args) {
        java.util.function.Function<String, City> byName = City::new;
        java.util.function.BiFunction<String, Integer, City> full = City::new;

        System.out.println(byName.apply("Khust"));
        System.out.println(full.apply("Odesa", 1_010_000));
    }
}
```
```output
City[name=Khust, people=0]
City[name=Odesa, people=1010000]
```

Two identical expressions `City::new`, yet different constructors: for `Function` the compiler took the one with one parameter, for `BiFunction` the one with two.

Arrays have no constructors, but the language makes an exception for them: `int[]::new` is a function that takes a length and creates an array. Where would you need that? Generics do not let you write `new T[n]`, because the type `T` has been erased. So methods that must return an array of the right type ask for a *function* that knows how to create it:

```java run
IntFunction<int[]> maker = int[]::new;
System.out.println(maker.apply(3).length);

List<String> list = List.of("a", "b", "c");
String[] array = list.toArray(String[]::new);
System.out.println(array.length + " " + array[2]);
```
```output
3
3 c
```

The collection knows how many elements it has, and `String[]::new` knows what type of array to make. Each answers for its own part.

## When the compiler cannot choose

A reference gives only the name of a method, and there may be several methods with that name. Usually the compiler chooses by the target type: `System.out::println` has ten variants, and for `Consumer<String>` it takes `println(String)`. Sometimes, though, two fit at once:

```java compile-fail
Function<Integer, String> f = Integer::toString;
System.out.println(f.apply(42));
```

`incompatible types: invalid method reference`, followed by `reference to toString is ambiguous`. The class `Integer` has an ordinary method `toString()` with no parameters and a static `toString(int)`. The first fits as an unbound one: `i -> i.toString()`. The second fits as a static one: `i -> Integer.toString(i)`. Both would give the same result, but the compiler does not know that and refuses to pick at random.

The cure is `i -> Integer.toString(i)`, `Object::toString` or `String::valueOf`. Going back to a lambda is always the easiest, because it spells the call out in full.

:::quiz
Why is `Integer::toString` ambiguous for `Function<Integer, String>`, while `Integer::parseInt` for `Function<String, Integer>` is not?
- [ ] `parseInt` throws an exception, so the compiler checks it first
- [ ] `toString` is inherited from `Object`, and you cannot refer to inherited methods
- [x] `toString` exists both as a static method with an `int` and as an ordinary one without parameters, so both readings fit
- [ ] There is only one `parseInt`, it has no overloads
! For a single `Integer` argument the reference can be read in two ways. `parseInt` does have overloads, such as `parseInt(String, int)`, but only `parseInt(String)` will do for a single string. There is no second reading either: to call the method on the argument itself, the argument would have to be an `Integer`, and here it is a `String`.
:::

## The trap: the receiver is evaluated straight away

So far we have said that a reference is equivalent to a lambda. Almost. For bound references there is a difference, and it is easy to trip over:

```java run
import java.util.function.Supplier;

public class Main {
    static class Sensor {
        private final int value;
        Sensor(int value) { this.value = value; }
        int read() { return value; }
    }

    static Sensor current = new Sensor(10);

    public static void main(String[] args) {
        Supplier<Integer> lambda = () -> current.read();
        Supplier<Integer> reference = current::read;

        current = new Sensor(99);

        System.out.println("lambda:    " + lambda.get());
        System.out.println("reference: " + reference.get());
    }
}
```
```output
lambda:    99
reference: 10
```

The rule is this: the expression to the left of `::` is evaluated **once, at the moment the reference is created**, and the resulting object is remembered. The body of a lambda runs **on every call**, so it reads the field `current` afresh each time.

The second difference follows from this. If the left side is `null`, the reference fails at once, before anyone has called it:

```java run
String text = null;

Supplier<Integer> lambda = () -> text.length();
System.out.println("lambda created");

try {
    Supplier<Integer> reference = text::length;
    System.out.println("reference created");
} catch (NullPointerException e) {
    System.out.println("reference: NPE on creation");
}
try {
    lambda.get();
} catch (NullPointerException e) {
    System.out.println("lambda: NPE on call");
}
```
```output
lambda created
reference: NPE on creation
lambda: NPE on call
```

The difference is neither good nor bad in itself. An early error is even more useful: the stack trace shows the place where the `null` came from, not the place where it blew up an hour later. But you have to know about it, especially when your IDE offers to "replace lambda with method reference" at a single tap. The replacement is safe if the left side is a variable that will not change any more and is not `null`. If it is a field or a call like `getConnection()::send`, think about *when* it is supposed to run.

> [!DEEP]
> Why is it done this way? A reference is an expression, `object::method`, and its left part is an ordinary subexpression. In Java, subexpressions are evaluated when the whole expression's turn comes. The body of a lambda, on the other hand, is deferred code, and nobody touches it before the call. Under the hood `current::read` compiles roughly to "take `current`, check it for `null`, pass the value to `invokedynamic`". Most references need no extra hidden method: the factory connects the required method directly.

## this and super

`this` can stand on the left too: `this::validate` is an ordinary reference to a method of the current object. Even `super::describe` is allowed, that is, the implementation from the parent class, bypassing your own override:

```java run
public class Main {
    static class Animal {
        String describe() { return "animal"; }
    }

    static class Cat extends Animal {
        @Override
        String describe() { return "cat"; }

        void show() {
            java.util.function.Supplier<String> own = this::describe;
            java.util.function.Supplier<String> parent = super::describe;
            System.out.println(own.get() + ", also an " + parent.get());
        }
    }

    public static void main(String[] args) {
        new Cat().show();
    }
}
```
```output
cat, also an animal
```

## Which is more readable

A reference is shorter, but shorter does not always mean clearer. A few guidelines:

- **Use a reference** when the name of the method explains everything: `String::strip`, `User::name`, `this::isValid`, `ArrayList::new`.
- **Keep the lambda** when the meaning gets lost in the names. Compare `ShippingCostCalculatorFactory::create` with `() -> create()`.
- **Keep the lambda** when the argument needs even a small change: `s -> s.length() + 1` cannot be turned into a reference.
- **Keep the lambda** when the order of the arguments is not obvious. With `BiFunction<String, String, Boolean>` and `String::contains` you have to recall who contains whom, while `(text, word) -> text.contains(word)` says it outright.

> [!TIP]
> A long lambda is often worth moving into a method with a good name, which you then refer to. `orders.removeIf(this::isExpired)` reads like a sentence, and the method `isExpired` can be tested on its own.

There is one more habit worth picking up right away. The method `Comparator.comparing` takes a function that extracts the comparison key, and with references it reads almost like plain English:

```java run
import java.util.*;

public class Main {
    record Book(String title, int year) { }

    public static void main(String[] args) {
        List<Book> books = new ArrayList<>(List.of(
                new Book("Tiger Trappers", 1944),
                new Book("The City", 1928),
                new Book("Myna Mazailo", 1928)));

        books.sort(Comparator.comparingInt(Book::year)
                .thenComparing(Book::title));
        books.forEach(System.out::println);
    }
}
```
```output
Book[title=Myna Mazailo, year=1928]
Book[title=The City, year=1928]
Book[title=Tiger Trappers, year=1944]
```

"Compare by year, then by title." Three references and not a single arrow.

:::exercise A shape factory
The program creates shapes by name. Instead of a chain of `if`s there is a map in which each name corresponds to a function "side → shape".

1. Fill the map `makers`: under the key `"square"` put the constructor of `Square`, under the key `"circle"` the constructor of `Circle`. Both entries have to be constructor references.
2. Sort the list `shapes` by area with `Comparator.comparingInt` and a reference to the method `area`.
3. Print every shape with `forEach` and a reference to `println`.

The area of the circle is deliberately simplified here: `3 * r * r`.

@hint `makers.put("square", Square::new);`
@hint The method `area` is declared in the interface, so the reference looks like `Shape::area`.
@hint `println` will call `toString`, and records already have one.

```java starter
import java.util.*;
import java.util.function.*;

public class Main {
    interface Shape { int area(); }

    record Square(int side) implements Shape {
        public int area() { return side * side; }
    }

    record Circle(int r) implements Shape {
        public int area() { return 3 * r * r; }
    }

    public static void main(String[] args) {
        Map<String, IntFunction<Shape>> makers = new HashMap<>();
        // TODO: fill makers

        List<Shape> shapes = new ArrayList<>();
        String[] names = {"square", "circle", "square"};
        int[] sizes = {5, 2, 1};
        for (int i = 0; i < names.length; i++) {
            IntFunction<Shape> maker = makers.get(names[i]);
            if (maker != null) shapes.add(maker.apply(sizes[i]));
        }
        // TODO: sort by area and print
    }
}
```
```java solution
import java.util.*;
import java.util.function.*;

public class Main {
    interface Shape { int area(); }

    record Square(int side) implements Shape {
        public int area() { return side * side; }
    }

    record Circle(int r) implements Shape {
        public int area() { return 3 * r * r; }
    }

    public static void main(String[] args) {
        Map<String, IntFunction<Shape>> makers = new HashMap<>();
        makers.put("square", Square::new);
        makers.put("circle", Circle::new);

        List<Shape> shapes = new ArrayList<>();
        String[] names = {"square", "circle", "square"};
        int[] sizes = {5, 2, 1};
        for (int i = 0; i < names.length; i++) {
            IntFunction<Shape> maker = makers.get(names[i]);
            if (maker != null) shapes.add(maker.apply(sizes[i]));
        }
        shapes.sort(Comparator.comparingInt(Shape::area));
        shapes.forEach(System.out::println);
    }
}
```
```output
Square[side=1]
Circle[r=2]
Square[side=5]
```
:::

## Summary

- A method reference replaces a lambda that merely passes its arguments on.
- There are four kinds: a static method, a method of a particular object, a method of the object given as the first argument, and a constructor (including `int[]::new`).
- An overloaded method is chosen by the target type. If several fit, the compiler refuses, and then a lambda comes to the rescue.
- The expression to the left of `::` is evaluated straight away and once. A lambda reads everything afresh on every call.
- The goal is readability. If a reference makes you stop and think, keep the lambda.

We have just seen that a reference "remembers" an object. Lambdas can also remember the variables around them, but with one strict limitation. Why it is just that one, and what the stack has to do with it, is the subject of the lesson on closures.
