# Records: data without ceremony

Let us count what it costs to tell Java "a point is two numbers". The fields, a constructor, two accessors, `equals`, `hashCode`, `toString`: some forty lines, of which two carry meaning. The rest you write from a template, which means that sooner or later you will make a mistake. Add a third field and forget to mention it in `equals`, and the compiler will say nothing.

Since Java 16 the same thing is written like this:

```java run
public class Main {
    record Point(int x, int y) {}

    public static void main(String[] args) {
        Point a = new Point(3, 5);
        Point b = new Point(3, 5);

        System.out.println(a);
        System.out.println(a.x() + a.y());
        System.out.println(a.equals(b));
        System.out.println(a.hashCode() == b.hashCode());
    }
}
```
```output
Point[x=3, y=5]
8
true
true
```

One line, and everything is in place. But a **record** is not a way of typing less. It is a statement about meaning: *this type is simply a set of named values, and there is nothing hidden in it*. Everything the compiler does next follows from that statement.

## What exactly you got

The parentheses after the name list the record's **components**. From them the compiler creates:

- one `private final` field per component;
- a **canonical constructor** with the same parameters in the same order;
- an accessor for each component: `x()`, not `getX()`;
- an `equals` that considers records of the same type with equal components equal;
- a `hashCode` that agrees with it;
- a `toString` in the format `Name[component=value, …]`.

The class itself is implicitly `final` and extends `java.lang.Record`. Recall the lesson on `equals`: a value class is best made final, its fields immutable, and its hash computed from the same fields. A record does all of this by default. That is why records make ready-to-use keys for a `HashMap`.

You can write any of the generated methods yourself, and then the compiler will use yours. You might override `toString` to hide a password, for example. What you cannot do is add new state:

```java compile-fail
record Point(int x, int y) {
    private String label;          // instance fields are forbidden

    void moveRight() {
        this.x = this.x + 1;       // the field x is final
    }
}
```

To the first violation the compiler replies `field declaration must be static`: all of the object's data must be in the header, so that `equals` and `toString` conceal nothing. Remove the field and you will see the second: `cannot assign a value to final variable x`.

:::quiz
Why can a record not extend another class (`record A(int x) extends B`)?
- [ ] Because the generated `equals` and `hashCode` would be twice as slow
- [ ] Because records are not classes
- [x] The parent could have state of its own that is not visible in the header, and "a record equals its components" would no longer be true
- [ ] Because records are created on the stack, not on the heap
! Technically the place of the only parent is already taken by `Record`, but that is a consequence of the design: the header must describe the object completely. Speed has nothing to do with it. Records may implement interfaces, since an interface carries no state. Records are ordinary classes, and their objects live on the heap.
:::

## A constructor that checks

The automatic constructor accepts anything. It will create a range from 10 to 3 without the slightest hesitation. You can write out the canonical constructor in full:

```java
record Range(int from, int to) {
    Range(int from, int to) {
        if (from > to) throw new IllegalArgumentException("...");
        this.from = from;
        this.to = to;
    }
}
```

Repetition again. So records have a **compact constructor**: no parameter list and no assignments. You write only the checks, and the compiler adds the field assignments at the end by itself.

```java run
public class Main {
    record Range(int from, int to) {
        Range {
            if (from > to) {
                throw new IllegalArgumentException(
                        "start " + from + " is greater than end " + to);
            }
        }

        int length() { return to - from; }

        boolean contains(int value) {
            return from <= value && value < to;
        }
    }

    record Tag(String name) {
        Tag {
            name = name.strip().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public static void main(String[] args) {
        Range workday = new Range(9, 18);
        System.out.println(workday.length() + " " + workday.contains(18));
        System.out.println(new Tag("  Java ").equals(new Tag("JAVA")));

        try {
            new Range(10, 3);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
9 false
true
start 10 is greater than end 3
```

Take a look at `Tag`. In a compact constructor `name` is a *parameter*, not the field. You can assign a normalised value to it, and that is what will end up in the field. Writing `this.name = …` here is forbidden.

The canonical constructor is the only door. If you declare another one, say `Range(int to)`, it must begin by calling another constructor through `this(...)`, so the road leads to the canonical one all the same. The check cannot be bypassed, not even by deserialisation: for records, that goes through this constructor too.

```java
Range(int to) {
    this(0, to);
}
```

## Immutable, but not deeply

A record's fields are `final`. Does that make the record immutable? Not so fast.

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    record Leaky(String name, List<String> players) {}

    record Team(String name, List<String> players) {
        Team {
            players = List.copyOf(players);
        }
    }

    public static void main(String[] args) {
        List<String> list = new ArrayList<>();
        list.add("Olia");
        Leaky leaky = new Leaky("A", list);
        Team team = new Team("B", list);

        list.add("stranger");
        leaky.players().add("one more");

        System.out.println(leaky);
        System.out.println(team);
        try {
            team.players().add("one more");
        } catch (UnsupportedOperationException e) {
            System.out.println("team B cannot be changed");
        }
    }
}
```
```output
Leaky[name=A, players=[Olia, stranger, one more]]
Team[name=B, players=[Olia]]
team B cannot be changed
```

`final` protects the reference, not what it points to. `Leaky` was corrupted twice: through the list that whoever created it still held, and through the list handed out by the `players()` method. `List.copyOf` closes both holes, because it makes an immutable copy (and keeps `null` out of it into the bargain). This is the same **defensive copy** as in the lesson on immutable objects.

> [!WARNING]
> Arrays in records are a double trap. They are mutable, and the generated `equals` compares them by reference, so two instances of `record Data(int[] values)` with the same numbers in different arrays will not be equal. Use a `List<Integer>`, or override `equals`, `hashCode` and the accessor by hand.

## A record is a class too

Nothing stops you from adding methods, static fields and factories, or implementing an interface. A record cannot be modified, so a "change" returns a new object:

```java run
import java.util.Arrays;

public class Main {
    record Money(long kopecks) implements Comparable<Money> {
        static final Money ZERO = new Money(0);

        Money {
            if (kopecks < 0) {
                throw new IllegalArgumentException("negative amount");
            }
        }

        static Money of(long hryvnias, int kopecks) {
            return new Money(hryvnias * 100 + kopecks);
        }

        Money plus(Money other) {
            return new Money(Math.addExact(kopecks, other.kopecks));
        }

        @Override
        public int compareTo(Money other) {
            return Long.compare(kopecks, other.kopecks);
        }

        @Override
        public String toString() {
            long rest = kopecks % 100;
            return kopecks / 100 + (rest < 10 ? ".0" : ".") + rest + " UAH";
        }
    }

    public static void main(String[] args) {
        Money[] prices = {
            Money.of(120, 50), Money.of(9, 5), Money.of(40, 0)
        };
        Money total = Money.ZERO;
        for (Money price : prices) total = total.plus(price);
        Arrays.sort(prices);

        System.out.println(Arrays.toString(prices));
        System.out.println(total);
    }
}
```
```output
[9.05 UAH, 40.00 UAH, 120.50 UAH]
169.55 UAH
```

A type like this around a single field is an excellent habit. You cannot call a method `pay(Money amount, UserId who)` with the arguments swapped, unlike `pay(long, long)`.

## Local records

You can declare a record right inside a method. This is handy when an intermediate step needs to tie a few values together for a moment. Let us sort words by the number of vowels, counting it only once per word:

```java run
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class Main {
    static int vowels(String word) {
        int count = 0;
        for (char c : word.toCharArray()) {
            if ("aeiou".indexOf(c) >= 0) count++;
        }
        return count;
    }

    public static void main(String[] args) {
        record Scored(String word, int vowels) {}

        List<Scored> table = new ArrayList<>();
        for (String word : "potato plum banana melon".split(" ")) {
            table.add(new Scored(word, vowels(word)));
        }
        table.sort(Comparator.comparingInt(Scored::vowels).reversed());

        for (Scored row : table) {
            System.out.println(row.vowels() + " " + row.word());
        }
    }
}
```
```output
3 potato
3 banana
2 melon
1 plum
```

Unlike a local class, a local record is implicitly `static`: it does not capture the method's variables and holds no reference to the enclosing object. There is no hidden state here either.

A record also solves the old problem of returning two values from a method. Instead of an array in which `result[0]` is for some reason the minimum, write `record MinMax(int min, int max) {}` and return that.

> [!DEEP]
> Does all this automation mean that the bytecode contains long generated `equals`, `hashCode` and `toString` methods? No. The compiler puts a single `invokedynamic` instruction into each of them, referring to `java.lang.runtime.ObjectMethods.bootstrap`. On the first call that method receives the list of components and builds the implementation needed. The class file stays small, and improvements in a new JDK reach old records without recompilation. Older versions of Android do not have this mechanism, so the D8 compiler expands records into ordinary code at build time.

## When you need an ordinary class

A record hides nothing: its header is at once the state, the constructor and the public interface. If that gets in your way, a record is not the right choice. Use a class when:

- the object changes state: a bank account, a player, a connection;
- the internal representation differs from the external one or has to remain secret;
- equality is determined by only some of the fields, `id` alone for instance;
- you need inheritance;
- there is a derived value that you want to compute once and keep in a field.

A good test: would you use the word "data" for this type? Coordinates, a price, a server's response, a line in a report are records. A "shopping cart" with an `add` method is a class.

:::quiz
We have `record User(int id, String name, List<String> roles) {}`. Which statements are true?
- [x] Two `User`s with the same `id` but different `name`s are not equal
- [ ] `roles` cannot be changed, because the field is `final`
- [x] You can add a static method `guest()` to the record
- [ ] A record cannot implement `Comparable`
! The generated `equals` takes *all* components into account, so different names make the records different. The `roles` field cannot be reassigned, but the list itself can be modified if it is mutable. Static methods and interfaces are allowed.
:::

:::exercise Temperature
Write a record `Temperature` with the component `double celsius` such that:

- the compact constructor rejects temperatures below −273.15 with an `IllegalArgumentException` whose message is `it cannot be colder than that`;
- the static factory `fahrenheit(double f)` converts by the formula `(f - 32) * 5 / 9`;
- the method `warmer(double degrees)` returns a *new* temperature, higher by `degrees`;
- the method `isFrost()` returns `true` for values below zero.

The `main` method is ready, do not change it.

@hint A compact constructor has no parentheses with parameters: `Temperature { if (...) throw ...; }`.
@hint A factory is an ordinary `static Temperature fahrenheit(double f)` that returns `new Temperature(...)`.

```java starter
public class Main {
    record Temperature(double celsius) {
        // TODO: compact constructor

        static Temperature fahrenheit(double f) {
            return new Temperature(f);      // TODO
        }

        Temperature warmer(double degrees) {
            return this;                    // TODO
        }

        boolean isFrost() {
            return false;                   // TODO
        }
    }

    public static void main(String[] args) {
        Temperature night = Temperature.fahrenheit(14);
        System.out.println(night + " " + night.isFrost());
        System.out.println(night.warmer(12.5));
        System.out.println(night.equals(new Temperature(-10)));
        try {
            new Temperature(-300);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution
public class Main {
    record Temperature(double celsius) {
        Temperature {
            if (celsius < -273.15) {
                throw new IllegalArgumentException("it cannot be colder than that");
            }
        }

        static Temperature fahrenheit(double f) {
            return new Temperature((f - 32) * 5 / 9);
        }

        Temperature warmer(double degrees) {
            return new Temperature(celsius + degrees);
        }

        boolean isFrost() {
            return celsius < 0;
        }
    }

    public static void main(String[] args) {
        Temperature night = Temperature.fahrenheit(14);
        System.out.println(night + " " + night.isFrost());
        System.out.println(night.warmer(12.5));
        System.out.println(night.equals(new Temperature(-10)));
        try {
            new Temperature(-300);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
Temperature[celsius=-10.0] true
Temperature[celsius=2.5]
true
it cannot be colder than that
```
:::

## Summary

- A record is a class that says honestly: I consist of these values, full stop. Hence `final`, immutable fields and ready-made `equals`, `hashCode` and `toString`.
- Write checks and normalisation in the compact constructor. There is no way around it.
- Immutability is shallow: use `List.copyOf` for collections and avoid arrays in records.
- Records can have methods, static factories and interfaces, but no hidden fields and no descendants.
- Local records are handy for intermediate data and for returning several values.

You can create as many records as you like, and sometimes you need the opposite: a type with *exactly seven* possible values and not one more. That is what an enum is for, and the whole next chapter is devoted to it.
