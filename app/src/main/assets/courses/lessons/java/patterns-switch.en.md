# Pattern matching for switch

For many years `switch` in Java could only compare with constants: numbers, strings, enums. It could not ask "what *type* are you?", and programs sprouted staircases of `if … else if … instanceof`. These have three flaws, all of which we saw in the previous lesson: a more general branch can quietly block a more specific one, the compiler does not notice a forgotten case, and on top of that every line repeats the name of the variable.

Java 21 taught `switch` about patterns, and all three flaws disappeared. Let us see how exactly.

## Choosing by type

```java run
public class Main {
    static String describe(Object value) {
        return switch (value) {
            case Integer i -> "integer " + i;
            case Double d -> "fraction " + d;
            case String s -> "a string of " + s.length() + " characters";
            case int[] array -> "an array of " + array.length + " numbers";
            default -> "something of type " + value.getClass().getSimpleName();
        };
    }

    public static void main(String[] args) {
        System.out.println(describe(42));
        System.out.println(describe("coffee"));
        System.out.println(describe(new int[] {1, 2, 3}));
        System.out.println(describe('x'));
    }
}
```
```output
integer 42
a string of 6 characters
an array of 3 numbers
something of type Character
```

After `case` comes the same type pattern as after `instanceof`. The virtual machine goes through the branches from top to bottom, and on the first match assigns the variable and executes the branch. The variable `s` lives only in its own branch, so its name is free in the next one.

The parentheses after `switch` may now hold an expression of any reference type, not only `int`, `String` or an enum.

## An additional condition: when

The type alone is often not enough. A branch can be narrowed down with the word `when`, followed by any logical condition. Such a condition is called a **guard**.

```java run
public class Main {
    static String water(Object temperature) {
        return switch (temperature) {
            case Integer t when t <= 0 -> "ice";
            case Integer t when t >= 100 -> "steam";
            case Integer t -> "liquid, " + t + "°";
            case String s when s.isBlank() -> "the sensor is silent";
            case String s -> "the sensor says: " + s;
            default -> "unclear data";
        };
    }

    public static void main(String[] args) {
        Object[] samples = {-5, 100, 36, "  ", "under repair", 3.5};
        for (Object sample : samples) System.out.println(water(sample));
    }
}
```
```output
ice
steam
liquid, 36°
the sensor is silent
the sensor says: under repair
unclear data
```

A branch is chosen if both the type and the guard match. If the guard says no, the search moves on. Why not write an ordinary `if` inside the branch? Because once you are in a branch, there is no going back to the choice. With a guard all the cases stay on one level, like rows in a table.

## An order watched over by the compiler

Let us rearrange the branches and put the general `Integer t` first.

```java compile-fail
public class Main {
    static String water(Object temperature) {
        return switch (temperature) {
            case Integer t -> "liquid";
            case Integer t when t <= 0 -> "ice";
            default -> "unclear";
        };
    }

    public static void main(String[] args) {
        System.out.println(water(-5));
    }
}
```

`this case label is dominated by a preceding case label`: this branch is blocked by the one before it. In an `if` chain such a mistake would give a wrong answer; here the program will not build. The rule of **dominance** is simple:

- a pattern without a guard dominates all later patterns of the same type or its subtypes: after `case Number n` you cannot write `case Integer i`;
- a pattern with a guard dominates nothing, even if the guard is always true. The compiler does not evaluate conditions (unless it is the constant `true`);
- put the branch without a guard last among the branches of its type.

Whether the conditions of the guards contradict one another is still for you to watch. If the water example had `t <= 100` before `t <= 0`, we would never see any ice, and the compiler would say nothing.

:::quiz
Which order of branches will compile?
- [ ] `case CharSequence c`, `case String s`, `default`
- [x] `case String s when s.isEmpty()`, `case CharSequence c`, `default`
- [ ] `case Object o`, `case String s`
- [ ] `case Number n`, `case Integer i when i > 0`, `default`
! `String` is a subtype of `CharSequence` and `Object`, and `Integer` is a subtype of `Number`. If a more general pattern without a guard stands higher, it dominates, and a guard on the lower branch does not help any more. The right order is from the specific to the general.
:::

## What to do about null

Traditionally `switch` throws a `NullPointerException` on `null`. With patterns you can handle `null` in a branch of its own:

```java run
public class Main {
    static String greet(Object name) {
        return switch (name) {
            case null -> "where is the name?";
            case String s -> "hello, " + s;
            default -> "a strange name";
        };
    }

    static String old(String name) {
        return switch (name) {
            case "Olia" -> "hi";
            default -> "hello";
        };
    }

    public static void main(String[] args) {
        System.out.println(greet(null));
        System.out.println(greet("Ivan"));
        try {
            System.out.println(old(null));
        } catch (NullPointerException e) {
            System.out.println("default does not catch null");
        }
    }
}
```
```output
where is the name?
hello, Ivan
default does not catch null
```

Remember the last line: `default` means "any other *value*", and `null` does not count as a value. This was done for compatibility with old code. If you really do not care whether it was `null` or something unfamiliar that arrived, combine them: `case null, default -> …`.

## Exhaustiveness and the end of the default branch

The `default` branch in the examples above is unavoidable: an `Object` can be anything. Now recall `sealed` hierarchies, where the list of descendants is closed. If you enumerate them all, `default` is not needed:

```java run
public class Main {
    sealed interface Payment permits Cash, Card, Voucher {}
    record Cash(int hryvnias) implements Payment {}
    record Card(String number, int hryvnias) implements Payment {}
    record Voucher(String code) implements Payment {}

    static int fee(Payment payment) {
        return switch (payment) {
            case Cash c -> 0;
            case Card c when c.hryvnias() > 1000 -> 5;
            case Card c -> 10;
            case Voucher v -> 0;
        };
    }

    public static void main(String[] args) {
        System.out.println(fee(new Cash(500)));
        System.out.println(fee(new Card("4000", 200)));
        System.out.println(fee(new Card("4000", 5000)));
        System.out.println(fee(new Voucher("NEW-YEAR")));
    }
}
```
```output
0
10
5
0
```

The compiler has proved that a `Payment` can only be cash, a card or a voucher, and that every case is covered. The unguarded `case Card c` is needed here: if only the branch with `when` were left, cards with small amounts would fall through the cracks, and the compiler would notice.

Now let us add a crypto wallet and forget about its fee:

```java compile-fail
public class Main {
    sealed interface Payment permits Cash, Card, Wallet {}
    record Cash(int hryvnias) implements Payment {}
    record Card(String number, int hryvnias) implements Payment {}
    record Wallet(String address) implements Payment {}

    static int fee(Payment payment) {
        return switch (payment) {
            case Cash c -> 0;
            case Card c -> 10;
        };
    }

    public static void main(String[] args) {
        System.out.println(fee(new Cash(500)));
    }
}
```

`the switch expression does not cover all possible input values`. It is the same thing we saw with enums, but now each option has fields of its own. In a large program you add one record to `permits`, and the compiler draws up a list of all the places that need completing.

> [!TIP]
> The exhaustiveness check also applies to a `switch` statement if it contains patterns or `case null`. Only old-style statements with constants remain lenient, so as not to break millions of lines of code written long ago.

:::quiz
Why should you *not* write a `default` in a `switch` over a `sealed` type when all the options are already listed?
- [ ] `default` slows down the choice of branch
- [ ] With `default` the code will not compile at all
- [ ] `default` would intercept `null`
- [x] With it, a new option in the hierarchy would quietly fall into `default`, and the compiler would not remind you of it
! A `default` is allowed, but it makes the `switch` exhaustive for ever, so the check loses its point. Without it, every extension of `permits` turns into a list of specific compile-time errors. The `default` branch does not catch `null`.
:::

### If the list does go out of date

The compiler sees only what it is building. Imagine that `Payment` lives in a library, you have updated its file, in which `Wallet` has appeared, but you have not recompiled your own program. The old exhaustive `switch` suddenly receives an unknown object. What should it do?

The compiler foresaw this and added a hidden branch that throws a `MatchException`. The program will stop with a clear message instead of carrying on with a random result. In practice you will hardly ever see this exception, except after a careless update of dependencies.

## Farewell, Visitor

If you read old code, you will come across the cumbersome Visitor pattern. It solved the same problem: to perform different actions for different types of a closed hierarchy and forget nothing. Here is a minimal version for two shapes:

```java
interface Visitor<R> {
    R visitCircle(Circle c);
    R visitSquare(Square s);
}
interface Shape {
    <R> R accept(Visitor<R> visitor);
}
class Circle implements Shape {
    public <R> R accept(Visitor<R> v) { return v.visitCircle(this); }
}
class Square implements Shape {
    public <R> R accept(Visitor<R> v) { return v.visitSquare(this); }
}
class AreaVisitor implements Visitor<Double> { /* two methods */ }
```

Each shape calls "its own" method on the visitor, and that is how the type is determined without `instanceof`. It is clever, but to read a single area formula you have to jump between four files. The same result today:

```java run
import java.util.Locale;

public class Main {
    sealed interface Shape permits Circle, Square {}
    record Circle(double radius) implements Shape {}
    record Square(double side) implements Shape {}

    static double area(Shape shape) {
        return switch (shape) {
            case Circle c -> Math.PI * c.radius() * c.radius();
            case Square s -> s.side() * s.side();
        };
    }

    public static void main(String[] args) {
        Shape[] shapes = {new Circle(1), new Square(3)};
        for (Shape shape : shapes) {
            System.out.println(String.format(Locale.ROOT,
                    "%.2f", area(shape)));
        }
    }
}
```
```output
3.14
9.00
```

The action lies entirely in one place, completeness is guaranteed, and the shapes know nothing about area.

> [!DEEP]
> Branches by type cannot be turned into a jump table, as is done for numbers. The compiler puts in an `invokedynamic` instruction linked to the method `SwitchBootstraps.typeSwitch`. It receives the object and the number of the branch *to continue from*, and returns the number of the first branch that fits. If the guard then refuses, the call is repeated from the next number. So the order of the branches really is the order of the checks.

## Constants next to patterns

Patterns do not replace constants, the two live together happily. Special values are handled by constants, the rest by a pattern:

```java run
public class Main {
    static String answer(String text) {
        return switch (text) {
            case "yes", "yeah" -> "agreement";
            case "no" -> "refusal";
            case String s when s.endsWith("?") -> "a question in return";
            case String s -> "unclear: " + s;
        };
    }

    public static void main(String[] args) {
        System.out.println(answer("yeah"));
        System.out.println(answer("but why?"));
        System.out.println(answer("maybe"));
    }
}
```
```output
agreement
a question in return
unclear: maybe
```

The last branch, `case String s`, covers all strings, so `default` is not needed. In fact the compiler will not even let you write both at once.

:::exercise Postage rates
In the method `price`, describe the cost of sending an item, in hryvnias:

- a `Letter` is 20, or 35 if it weighs more than 100 grams;
- a `Parcel` is 60 plus 10 for every full kilogram;
- a `Parcel` heavier than 30 kg is not accepted: return −1;
- a `Postcard` is 12;
- if `null` arrives instead of an item, 0.

The `Mail` hierarchy is closed, so do without a `default`.

@hint Each special case gets a separate branch with `when`, placed before the general one.
@hint `case null -> 0;` can go first.
@hint For records, the accessors give you the values: `l.grams()`, `p.kilograms()`.

```java starter
public class Main {
    sealed interface Mail permits Letter, Parcel, Postcard {}
    record Letter(int grams) implements Mail {}
    record Parcel(int kilograms) implements Mail {}
    record Postcard(String text) implements Mail {}

    static int price(Mail mail) {
        return switch (mail) {
            case Letter l -> 20;        // TODO
            case Parcel p -> 60;        // TODO
            case Postcard p -> 12;
        };
    }

    public static void main(String[] args) {
        Mail[] bag = {
            new Letter(20), new Letter(250), new Parcel(4),
            new Parcel(31), new Postcard("Greetings from Odesa"), null
        };
        for (Mail mail : bag) System.out.println(price(mail));
    }
}
```
```java solution
public class Main {
    sealed interface Mail permits Letter, Parcel, Postcard {}
    record Letter(int grams) implements Mail {}
    record Parcel(int kilograms) implements Mail {}
    record Postcard(String text) implements Mail {}

    static int price(Mail mail) {
        return switch (mail) {
            case null -> 0;
            case Letter l when l.grams() > 100 -> 35;
            case Letter l -> 20;
            case Parcel p when p.kilograms() > 30 -> -1;
            case Parcel p -> 60 + 10 * p.kilograms();
            case Postcard p -> 12;
        };
    }

    public static void main(String[] args) {
        Mail[] bag = {
            new Letter(20), new Letter(250), new Parcel(4),
            new Parcel(31), new Postcard("Greetings from Odesa"), null
        };
        for (Mail mail : bag) System.out.println(price(mail));
    }
}
```
```output
20
35
100
-1
12
0
```
:::

## Summary

- Since Java 21 a type pattern may follow `case`. The branches are checked from top to bottom, and the first one that fits wins.
- `when` adds a condition to a pattern. Put a branch without a condition after the branches with conditions.
- The compiler rejects branches that are blocked by earlier ones, and demands exhaustiveness.
- `default` does not catch `null`; there is `case null` for that.
- `sealed` + `switch` without `default` is the modern replacement for the Visitor pattern: new behaviour is added with a single method, and a new type under the compiler's supervision.

So far we recognise a record and then fetch its fields separately with `c.radius()`. But the shape of a record is known in advance. Could we not take it apart right in the `case`? We could, and that is the subject of the next lesson.
