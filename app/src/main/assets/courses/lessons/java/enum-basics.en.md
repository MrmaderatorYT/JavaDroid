# What an enum is and why not int

Imagine a program for a coffee shop. A drink comes in small, medium and large. How do we store that in a variable? The easiest thing is to agree on numbers: 0, 1, 2. That is how it was done for decades, including in Java itself up to version 5. Let us see how it ends.

```java run
public class Main {
    static final int SIZE_SMALL = 0;
    static final int SIZE_MEDIUM = 1;
    static final int SIZE_LARGE = 2;

    static final int MILK_NONE = 0;
    static final int MILK_COW = 1;
    static final int MILK_OAT = 2;

    static void order(int size, int milk) {
        System.out.println("size=" + size + " milk=" + milk);
    }

    public static void main(String[] args) {
        order(SIZE_LARGE, MILK_NONE);
        order(MILK_NONE, SIZE_LARGE);   // swapped by mistake
        order(17, -5);                  // and what on earth is this?
    }
}
```
```output
size=2 milk=0
size=0 milk=2
size=17 milk=-5
```

The customer asked for a large black coffee and got a small one with oat milk. The compiler is content: an `int` is an `int`. Let us list what is wrong here:

- **No type checking.** To the compiler, size, milk, age and year are all the same.
- **No bounds.** The parameter accepts four billion values, of which three make sense. Every method has to check for the rest itself.
- **No names at run time.** The log will say `size=2`, and good luck remembering what that meant.
- **No list.** To show a menu of all sizes you will have to keep a separate array and remember to update it.
- **The constants grow into other people's code.** The compiler substitutes the value of a `static final int` wherever it is used. Change the number in a library, and the programs that use it will go on living with the old one until they are recompiled.

We need a type with *exactly three* values, with names, and one that the compiler knows about.

## A type with an exhaustive list of values

That is precisely what an `enum` (short for *enumeration*) does:

```java run
public class Main {
    enum Size { SMALL, MEDIUM, LARGE }
    enum Milk { NONE, COW, OAT }

    static void order(Size size, Milk milk) {
        System.out.println("size=" + size + " milk=" + milk);
    }

    public static void main(String[] args) {
        order(Size.LARGE, Milk.NONE);

        for (Size size : Size.values()) {
            System.out.println(size.ordinal() + " " + size.name());
        }
        System.out.println(Size.SMALL.compareTo(Size.LARGE) < 0);
    }
}
```
```output
size=LARGE milk=NONE
0 SMALL
1 MEDIUM
2 LARGE
true
```

`Size` is a type in its own right, and `SMALL`, `MEDIUM` and `LARGE` are its only objects. They were created once, when the `Size` class was initialised, and no new ones will ever appear. Let us try to fool the compiler:

```java compile-fail
enum Size { SMALL, MEDIUM, LARGE }
enum Milk { NONE, COW, OAT }

Size a = Milk.OAT;      // someone else's enum
Size b = 2;             // a number
Size c = new Size();    // a new instance
```

All three lines are rejected. To the last one the compiler says `enum classes may not be instantiated`. A mistake that the coffee shop's customer would once have been the first to notice now gets no further than the editor.

By convention the names of the constants are written in UPPER_CASE, like other constants.

## What every enum can do

Enums get their methods in two ways. The compiler generates `values()` and `valueOf(String)` in each of them, and the rest they all inherit from the class `java.lang.Enum`:

| Method | What it gives |
|---|---|
| `values()` | an array of all the constants in declaration order |
| `valueOf("LARGE")` | the constant with exactly that name |
| `name()` | the name as in the code; cannot be changed |
| `toString()` | initially the same, but can be overridden |
| `ordinal()` | the position, counting from zero |
| `compareTo(other)` | comparison by declaration order |

About `name()` and `toString()`: the first is for programs, the second for people. If you save values to a file, use `name()`, because one day somebody will override `toString` to make it look nice.

### At last, == is safe

In the previous chapter we spent so long learning not to compare objects with `==` that this is worth stressing: for enums it is the *right* way. Each constant exists as a single instance, so "the same object" and "the same value" are one and the same thing. What is more, `==` has two advantages over `equals`:

```java run
enum Size { SMALL, MEDIUM, LARGE }

Size chosen = null;
System.out.println(chosen == Size.LARGE);
System.out.println(Size.LARGE.equals(chosen));
System.out.println(Size.valueOf("LARGE") == Size.LARGE);
```
```output
false
false
true
```

The first line did not crash even though `chosen` is `null`; calling `chosen.equals(Size.LARGE)` would have given a `NullPointerException`. The second advantage is invisible: the comparison `size == Milk.OAT` will not even compile, because the types differ, whereas `size.equals(Milk.OAT)` silently returns `false`.

:::quiz
Why is comparison with `==` unreliable for `String` but reliable for enums?
- [ ] For enums the compiler quietly replaces `==` with `equals`
- [ ] Enum values are stored as numbers, not as objects
- [x] There can be many strings with the same contents, while each enum constant is a single object
- [ ] The `==` operator compares the constants' ordinals
! `==` does the same thing everywhere: it compares references. The difference lies in how many objects can stand for the same value. For strings it is any number, for an enum constant it is exactly one for the whole run of the program.
:::

## Enum and switch

Enums and `switch` were made for each other. The compiler knows the full list of options, so it can check whether you have forgotten anything:

```java run
public class Main {
    enum Size { SMALL, MEDIUM, LARGE }

    static int price(Size size) {
        return switch (size) {
            case SMALL -> 45;
            case MEDIUM -> 60;
            case LARGE -> 75;
        };
    }

    public static void main(String[] args) {
        for (Size size : Size.values()) {
            System.out.println(size + ": " + price(size) + " UAH");
        }
    }
}
```
```output
SMALL: 45 UAH
MEDIUM: 60 UAH
LARGE: 75 UAH
```

In the labels we write just `SMALL`, without `Size.`: the type is known anyway. (The full name `Size.SMALL` has been allowed here only since Java 21.) Notice that there is no `default` branch, and that is deliberate. If `EXTRA_LARGE` appears on the menu tomorrow, the `switch` expression will stop compiling, with the message `the switch expression does not cover all possible input values`. The compiler itself will walk you through every place that has to be updated. A `default -> 0`, on the other hand, would hide the problem, and the largest coffee would be free.

> [!TIP]
> Do not add a `default` to a `switch` expression over an enum "just in case". Without it you get a compile-time error where you would otherwise get an error in logic. An ordinary `switch` statement, which returns no value, performs no such check for enums, and that is one more reason to prefer the expression.

## From a string to an enum and back

Data arrives from outside as text: from a form, a file, the network. The way back, `valueOf`, is strict to the point of pedantry:

```java run jvm throws
public class Main {
    enum Size { SMALL, MEDIUM, LARGE }

    public static void main(String[] args) {
        System.out.println(Size.valueOf("SMALL"));
        System.out.println(Size.valueOf("small"));
    }
}
```
```output
SMALL
Exception in thread "main" java.lang.IllegalArgumentException: No enum constant Main.Size.small
	at java.base/java.lang.Enum.valueOf(Enum.java:293)
	at Main$Size.valueOf(Main.java:2)
	at Main.main(Main.java:6)
```

For internal data such strictness is a good thing: an unknown name means a corrupted file. Input typed by a person needs more lenient parsing. Let us write a method that ignores case and spaces, and answers an unfamiliar word with a default value:

```java run
import java.util.Locale;

public class Main {
    enum Size {
        SMALL, MEDIUM, LARGE;

        static Size parse(String text, Size fallback) {
            if (text == null) return fallback;
            String wanted = text.strip().toUpperCase(Locale.ROOT);
            for (Size size : values()) {
                if (size.name().equals(wanted)) return size;
            }
            return fallback;
        }
    }

    public static void main(String[] args) {
        System.out.println(Size.parse(" large ", Size.MEDIUM));
        System.out.println(Size.parse("gigantic", Size.MEDIUM));
        System.out.println(Size.parse(null, Size.SMALL));
    }
}
```
```output
LARGE
MEDIUM
SMALL
```

As you can see, an enum can have methods inside. As soon as anything follows the constants, their list must end with a semicolon. And remember the Turkish `i` from the lesson on formatting: without `Locale.ROOT`, on a phone set to Turkish the word `medium` would become `MEDİUM`, with a dot above the letter, and the parsing would break.

## Why you must not store the ordinal

`ordinal()` returns a neat little number. Your hand reaches out to write it to the database all by itself: it is more compact than a string, after all. Hold it back. Here is what happens six months later, when a new constant is inserted between the old ones:

```java run
public class Main {
    enum OldStatus { NEW, PAID, SHIPPED }

    // a newer version of the program
    enum Status { NEW, CONFIRMED, PAID, SHIPPED }

    public static void main(String[] args) {
        int savedNumber = OldStatus.PAID.ordinal();
        String savedName = OldStatus.PAID.name();

        System.out.println("by number: " + Status.values()[savedNumber]);
        System.out.println("by name:   " + Status.valueOf(savedName));
    }
}
```
```output
by number: CONFIRMED
by name:   PAID
```

All the paid orders have turned into "merely confirmed" ones. No exception, no warning, only angry customers. The ordinal depends on *the position in the program text*, and anybody can change that simply by sorting the constants alphabetically.

> [!WARNING]
> An `ordinal()` must not leave a single run of the program: not into a file, not into a database, not onto the network. The documentation says outright that most programmers will have no use for this method; it exists for collections such as `EnumMap`. Store `name()`, or a code of your own, which we will talk about in the next lesson.

A name is not eternal either: rename a constant, and old files will no longer be readable. But then `valueOf` will at least fail loudly rather than lie.

:::quiz
A database stores the `name()` of a status. Which change to the enum is safe for the data already stored?
- [x] Rearranging the constants
- [ ] Renaming `SHIPPED` to `SENT`
- [ ] Removing `NEW`, if no new orders are being made at the moment
- [ ] Writing all the constants in lower case
! `name()` does not depend on the order, so you are free to rearrange constants and insert new ones. Renaming, changing the case or removing would mean that `valueOf` cannot find the constant for old entries.
:::

> [!NOTE]
> Sometimes people use string constants instead of an enum: `"small"`, `"large"`. They are at least readable in a log, but the other flaws are all still there: any string can be passed, and the typo `"lagre"` will only come to light at run time.

:::exercise Rock, paper, scissors
There is an enum `Move` with the constants `ROCK`, `SCISSORS`, `PAPER`. Complete:

- the method `beats(Move other)`: rock beats scissors, scissors beat paper, paper beats rock;
- the method `play(String first, String second)`, which returns `draw`, `first` or `second`, or `unknown move` if at least one move was not recognised.

Moves are passed in any letter case. The `parse` method is ready: for an unfamiliar word it returns `null`.

@hint `beats` is convenient to write with `switch (this)`: each branch returns the result of a comparison such as `other == SCISSORS`.
@hint In `play`, first check both values for `null`, then equality with `==`, and only then `beats`.

```java starter
import java.util.Locale;

public class Main {
    enum Move {
        ROCK, SCISSORS, PAPER;

        boolean beats(Move other) {
            return false;   // TODO
        }

        static Move parse(String text) {
            for (Move move : values()) {
                if (move.name().equals(text.toUpperCase(Locale.ROOT))) {
                    return move;
                }
            }
            return null;
        }
    }

    static String play(String first, String second) {
        return "?";         // TODO
    }

    public static void main(String[] args) {
        System.out.println(play("rock", "SCISSORS"));
        System.out.println(play("Rock", "paper"));
        System.out.println(play("paper", "PAPER"));
        System.out.println(play("scissors", "lizard"));
    }
}
```
```java solution
import java.util.Locale;

public class Main {
    enum Move {
        ROCK, SCISSORS, PAPER;

        boolean beats(Move other) {
            return switch (this) {
                case ROCK -> other == SCISSORS;
                case SCISSORS -> other == PAPER;
                case PAPER -> other == ROCK;
            };
        }

        static Move parse(String text) {
            for (Move move : values()) {
                if (move.name().equals(text.toUpperCase(Locale.ROOT))) {
                    return move;
                }
            }
            return null;
        }
    }

    static String play(String first, String second) {
        Move a = Move.parse(first);
        Move b = Move.parse(second);
        if (a == null || b == null) return "unknown move";
        if (a == b) return "draw";
        return a.beats(b) ? "first" : "second";
    }

    public static void main(String[] args) {
        System.out.println(play("rock", "SCISSORS"));
        System.out.println(play("Rock", "paper"));
        System.out.println(play("paper", "PAPER"));
        System.out.println(play("scissors", "lizard"));
    }
}
```
```output
first
second
draw
unknown move
```
:::

## Summary

- An `enum` describes a type with an exhaustive list of values. The compiler will let through neither a number nor a constant from another enum.
- Each constant is a single object, so compare them with `==`: it is safe even with `null`.
- A `switch` expression without `default` will force you to update the code when the list grows.
- `valueOf` demands the exact name and throws an `IllegalArgumentException`; for user input write your own parsing.
- `ordinal()` depends on the order in the program text. Do not store it anywhere.

So far our constants can only be themselves. But they are objects, and objects can have fields. Next time we will give planets a mass, and HTTP codes an explanation.
