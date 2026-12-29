# Optional: honest absence

In 1965 Tony Hoare was designing the type system for the language ALGOL W and added a null reference to it. He did so, as he himself recalled in 2009, simply because it was so easy to implement. On the same occasion he called it his **billion-dollar mistake**: that is what he reckoned failures caused by `null` had cost the world.

The trouble is not that a value may be absent. Not every user has a phone, not every search finds something. The trouble is that `null` **keeps quiet** about it:

```java
String findEmail(String login)
```

Can this method return `null`? The signature will not tell you. Perhaps there is a line about it in the documentation, perhaps not. The compiler will not warn you, and the program will crash later, when somebody in a completely different file calls `email.length()`.

## A type that hides nothing

The idea of `Optional<T>`, which appeared in Java 8, is very modest: it is a box that either holds one value or holds nothing. What is new is not the box but the fact that it is **visible in the type**:

```java
Optional<String> findEmail(String login)
```

Now the signature tells the truth: "there may be no email". And you cannot forget about it, because `Optional<String>` is not `String`. The compiler will not let you call `length()` on it; first you have to open the box.

There are three ways to create one:

```java run
Optional<String> full = Optional.of("here");
Optional<String> empty = Optional.empty();

String fromOldCode = null;
Optional<String> maybe = Optional.ofNullable(fromOldCode);

System.out.println(full);
System.out.println(empty);
System.out.println(maybe);
System.out.println(full.isPresent() + " " + maybe.isEmpty());
```
```output
Optional[here]
Optional.empty
Optional.empty
true true
```

`ofNullable` is a bridge from the old world: `null` turns into an empty box. `Optional.of(null)`, on the other hand, throws a `NullPointerException` straight away. That is not a flaw but a check: by saying `of` you assert that there definitely is a value. If you were wrong, better to find out here.

## The naive way and why it gains you nothing

The first thing that comes to mind is to check and take out:

```java
Optional<String> email = findEmail("olena");
if (email.isPresent()) {
    System.out.println(email.get());
}
```

It works. But compare it with `if (email != null)`. Nothing has changed, there are just more letters. Besides, `get()` on an empty box throws `NoSuchElementException`, so we have swapped one exception for another.

The strength of `Optional` lies elsewhere: instead of asking "is there something or not?" and opening the box, you can tell it *what to do with the contents*. If there are none, it simply does nothing. This is where lambdas come in handy.

## map, filter, flatMap

The method `map` takes a function and applies it to the value inside. The result is in a box too:

```java run
import java.util.*;

public class Main {
    static final Map<String, String> EMAILS = Map.of(
            "olena", "Olena@Example.com",
            "ihor", "ihor(at)example.com");

    static Optional<String> findEmail(String login) {
        return Optional.ofNullable(EMAILS.get(login));
    }

    static Optional<String> domain(String login) {
        return findEmail(login)
                .filter(e -> e.contains("@"))
                .map(e -> e.substring(e.indexOf('@') + 1))
                .map(d -> d.toLowerCase(Locale.ROOT));
    }

    public static void main(String[] args) {
        System.out.println(domain("olena"));
        System.out.println(domain("ihor"));
        System.out.println(domain("nobody"));
    }
}
```
```output
Optional[example.com]
Optional.empty
Optional.empty
```

Read the method `domain` once more: there is not a single `if` in it, yet both "no such user" and "an address without an at sign" are covered. The box travels along a conveyor, and as soon as it becomes empty, the remaining steps are skipped:

```text
        filter(has "@") after "@"       lower case
olena  ─► [Olena@…] ───► [Example.com] ─► [example.com]
ihor   ─► [       ] ─ ─► [           ] ─► [           ]
nobody ─► [       ] ─ ─► [           ] ─► [           ]
```

`filter` keeps the value only if it has passed the check. `map` transforms it. And if the function in `map` returns `null`, you get an empty box, not a box with `null` inside: there is no such thing.

### What flatMap is for

What if the function itself returns an `Optional`? Suppose a user may have a boss, and the boss may have a phone:

```java run
import java.util.Optional;

public class Main {
    record User(String name, Optional<String> phone, User boss) {
        Optional<User> findBoss() { return Optional.ofNullable(boss); }
    }

    public static void main(String[] args) {
        User director = new User("Hanna", Optional.of("044-100"), null);
        User clerk = new User("Petro", Optional.empty(), director);

        Optional<Optional<String>> nested =
                clerk.findBoss().map(b -> b.phone());
        Optional<String> flat =
                clerk.findBoss().flatMap(b -> b.phone());

        System.out.println(nested);
        System.out.println(flat);
        System.out.println(director.findBoss().flatMap(User::phone));
    }
}
```
```output
Optional[Optional[044-100]]
Optional[044-100]
Optional.empty
```

`map` honestly put the result into a box, and we got a box in a box. `flatMap` expects the function to return a *ready-made* box and does not make a second one. The rule is simple: if the function returns a value, use `map`; if it returns an `Optional`, use `flatMap`. You will meet this same pair in streams and in `CompletableFuture`; having understood it here, you will only nod there.

(The record `User` has a field of type `Optional` to keep the example short. Why you should not do that, we will discuss below.)

## Getting out of the box

Sooner or later you have to take the value out and decide what to do when there is none. Choose the exit to suit the situation:

| Method | If empty |
|---|---|
| `orElse(value)` | returns a ready fallback value |
| `orElseGet(supplier)` | computes the fallback |
| `orElseThrow(supplier)` | throws your exception |
| `orElseThrow()` | throws `NoSuchElementException` |
| `ifPresent(action)` | does nothing |
| `ifPresentOrElse(a, b)` | performs the second action |
| `or(supplier)` | tries another `Optional` |

### orElse is always evaluated

Between `orElse` and `orElseGet` there is a difference that ruins somebody's evening every year:

```java run
import java.util.Optional;

public class Main {
    static String createGuest() {
        System.out.println("  creating a guest in the database");
        return "guest";
    }

    public static void main(String[] args) {
        Optional<String> user = Optional.of("Olena");

        System.out.println("orElse:");
        System.out.println(user.orElse(createGuest()));

        System.out.println("orElseGet:");
        System.out.println(user.orElseGet(() -> createGuest()));
    }
}
```
```output
orElse:
  creating a guest in the database
Olena
orElseGet:
Olena
```

The user exists, no fallback is needed, and yet a guest was created in the database! The culprit is not `Optional` but an ordinary Java rule: arguments are evaluated before a method is called. `orElse` receives a finished value. `orElseGet` receives a *function* and calls it only if necessary. It is the same `Supplier` and the same laziness we met earlier.

So `orElse` is for constants and values you already have: `orElse("")`, `orElse(0)`. As soon as a method call appears in the parentheses, think of `orElseGet`.

:::quiz
What happens with `Optional.of(5).orElse(Integer.parseInt("five"))`?
- [ ] It returns 5, because the box is not empty
- [x] It throws a `NumberFormatException`
- [ ] It returns 0
- [ ] It does not compile
! The argument of `orElse` is evaluated before the call, and `parseInt` fails before `Optional` gets a chance to decide anything. With `orElseGet(() -> Integer.parseInt("five"))` the result would be 5: the lambda would never have its turn.
:::

### An exception or an action

If the absence of a value is an error, say so in your own words. If it is an ordinary situation with two outcomes, use `ifPresentOrElse`:

```java run
import java.util.*;

public class Main {
    static final Map<Integer, String> BOOKS =
            Map.of(1, "Kobzar", 2, "Eneida");

    static Optional<String> find(int id) {
        return Optional.ofNullable(BOOKS.get(id));
    }

    public static void main(String[] args) {
        find(1).ifPresentOrElse(
                b -> System.out.println("found: " + b),
                () -> System.out.println("no such book"));
        find(7).ifPresentOrElse(
                b -> System.out.println("found: " + b),
                () -> System.out.println("no such book"));

        System.out.println(find(7).or(() -> find(2)).orElse("—"));

        try {
            find(7).orElseThrow(() ->
                    new IllegalArgumentException("there is no book 7"));
        } catch (IllegalArgumentException e) {
            System.out.println("exception: " + e.getMessage());
        }
    }
}
```
```output
found: Kobzar
no such book
Eneida
exception: there is no book 7
```

The method `or` appeared in Java 9 and lets you look elsewhere: first in a cache, then in a database, then on a server. Each further source is in a lambda, so it will be consulted only if needed.

The method `orElseThrow()` without arguments does the same as `get()`. Why are there two? The name `get` sounds harmless, like an ordinary getter, and people called it without checking. Java 10 added a twin with an honest name, and the documentation now recommends using that one.

## Where Optional does not belong

`Optional` was designed for one role: **the return type of a method** when having no result is normal. Attempts to use it elsewhere usually do harm.

**Do not make an `Optional` a field.** That is one more object on the heap for every field. Besides, it does not implement `Serializable`, and that is deliberate. Keep an ordinary reference in the field, which may be `null`, and return an `Optional` from the accessor method, like `findBoss` above.

**Do not make an `Optional` a parameter.** A method `search(String text, Optional<Integer> limit)` forces everyone who calls it to wrap the argument, and on top of that leaves *three* states instead of two: present, empty, and `null` in place of the `Optional` itself. Write two overloaded methods.

**Do not wrap collections.** A list already has a natural "nothing", the empty list. `Optional<List<X>>` only makes the reader wonder how an empty box differs from a box with an empty list.

**Never return `null` from a method that promised an `Optional`.** That is betrayal of the highest order: someone trusted the type and got a `NullPointerException` in the very place where it supposedly could not happen.

**Do not create an `Optional` for the sake of a single `if`.** The line `Optional.ofNullable(x).ifPresent(v -> print(v))` is slower and longer than `if (x != null) print(x);`, and brings no benefit at all.

> [!NOTE]
> For primitives there are separate `OptionalInt`, `OptionalLong` and `OptionalDouble`: they do not box the value. They are poorer in return, with no `map` or `filter`. You will meet them as the result of `max()` or `average()` in primitive streams.

> [!DEEP]
> `Optional` is an ordinary class with one field, `value`, and today the empty box is one for the whole program. But you cannot rely on `==`: the documentation calls `Optional` a *value-based* class and asks you not to compare references or synchronize on it. Compare with `equals`: `Optional.of("a").equals(Optional.of("a"))` gives `true`.

:::quiz
A method finds all the orders of a customer. What is it best to return if there are none?
- [ ] `null`
- [ ] An `Optional<List<Order>>` with an empty box
- [x] An empty list
- [ ] Throw a `NoSuchElementException`
! An empty list is the correct answer to the question "which orders?". A loop over it simply does nothing, no extra checks needed. `Optional` is for cases where there is a single result that has no "empty" value of its own.
:::

## Has Optional defeated null

No, and it was not trying to. `null` is still in the language, old libraries go on returning it, and a variable of type `Optional` can itself be `null`. There are languages where the problem is solved in the type system: in Kotlin `String` and `String?` are different types, and the compiler demands a check. Java cannot do that yet.

`Optional` gives you less: a way to say honestly in the signature "there may be nothing", and convenient tools for dealing with that absence. Together with the habit of checking incoming data with `Objects.requireNonNull` at the boundary of your code, it is enough to turn `NullPointerException` from a daily visitor into a rarity.

:::exercise A promo code discount
A shop checks a promo code. Complete the method `discount(String code)`, which returns an `Optional<Integer>`:

1. `code` may be `null`: then the result is empty;
2. remove the spaces at both ends and convert the code to upper case (`Locale.ROOT`);
3. look the percentage up in the map `CODES`; an unknown code gives an empty result;
4. percentages above 50 are considered a mistake in the database: empty as well.

Then complete `message`: if there is a discount, it returns `-N%`, otherwise `no discount`. Write each of the two methods as a single chain, without `if`.

@hint Start with `Optional.ofNullable(code)`.
@hint Step 3: `.map(c -> CODES.get(c))`. If `get` returns `null`, `map` makes the box empty by itself.
@hint `message`: `discount(code).map(p -> "-" + p + "%").orElse("no discount")`.

```java starter
import java.util.*;

public class Main {
    static final Map<String, Integer> CODES =
            Map.of("SPRING", 15, "WINTER", 30, "OOPS", 500);

    static Optional<Integer> discount(String code) {
        return Optional.empty();   // TODO
    }

    static String message(String code) {
        return "";                 // TODO
    }

    public static void main(String[] args) {
        System.out.println(message(" spring "));
        System.out.println(message("WINTER"));
        System.out.println(message("oops"));
        System.out.println(message("SUMMER"));
        System.out.println(message(null));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static final Map<String, Integer> CODES =
            Map.of("SPRING", 15, "WINTER", 30, "OOPS", 500);

    static Optional<Integer> discount(String code) {
        return Optional.ofNullable(code)
                .map(c -> c.strip().toUpperCase(Locale.ROOT))
                .map(c -> CODES.get(c))
                .filter(p -> p <= 50);
    }

    static String message(String code) {
        return discount(code)
                .map(p -> "-" + p + "%")
                .orElse("no discount");
    }

    public static void main(String[] args) {
        System.out.println(message(" spring "));
        System.out.println(message("WINTER"));
        System.out.println(message("oops"));
        System.out.println(message("SUMMER"));
        System.out.println(message(null));
    }
}
```
```output
-15%
-30%
no discount
no discount
no discount
```
:::

## Summary

- `Optional<T>` makes the absence of a result visible in the signature, and the compiler will not let you forget about it.
- `map` transforms the contents, `flatMap` does so when the function itself returns an `Optional`, `filter` discards what is unsuitable. An empty box passes through every step unchanged.
- The argument of `orElse` is always evaluated. For expensive fallbacks use `orElseGet`.
- When absence is an error, write `orElseThrow` with a meaningful exception. Avoid the bare `get`.
- The place for `Optional` is the return type. Not a field, not a parameter and not a wrapper for a collection.

`Optional` is a conveyor that carries at most one value. What if there are a thousand values? That is precisely the question with which the Stream API, our next chapter, begins.
