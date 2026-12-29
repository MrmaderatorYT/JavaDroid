# Sealed hierarchies

A shop accepts cash and cards. The fee depends on the method of payment and is calculated by a separate accounting module:

```java run
public class Main {
    public static void main(String[] args) {
        Payment[] all = {new Cash(), new Card("Oshchad"), new Voucher()};
        for (Payment p : all) {
            System.out.println(fee(p, 1000));
        }
    }

    static int fee(Payment p, int amount) {
        if (p instanceof Cash) return 0;
        if (p instanceof Card) return amount * 2 / 100;
        return 0;       // "there are no others"
    }
}

interface Payment { }

class Cash implements Payment { }

class Card implements Payment {
    final String bank;
    Card(String bank) { this.bank = bank; }
}

class Voucher implements Payment { }    // added six months later
```
```output
0
20
0
```

When `fee` was written, there really were no others. Six months later somebody added vouchers with a 5% fee, and the program treats them as free. Nobody gave a warning, because from the compiler's point of view all is well: anybody can implement `Payment`, so the last line is always needed.

A polymorphic method `fee()` in the payments themselves would solve this problem. But does accounting belong in the class `Cash`? What about taxes, and printing a receipt, and the picture on the screen? Sometimes the kinds are known in advance and there are few of them, whereas the operations on them are many and turn up in different parts of the program. Such cases call for something else: telling the language that the list of kinds is **closed**.

## sealed: the list of the admitted

Since Java 17 (JEP 409) an interface or a class can be *sealed*:

```java run
public class Main {
    public static void main(String[] args) {
        Payment[] all = {new Cash(), new Card("Oshchad"), new Voucher(300)};
        for (Payment p : all) {
            System.out.println(fee(p, 1000));
        }
    }

    static int fee(Payment p, int amount) {
        return switch (p) {
            case Cash c -> 0;
            case Card c -> amount * 2 / 100;
            case Voucher v -> Math.min(amount, v.limit) * 5 / 100;
        };
    }
}

sealed interface Payment permits Cash, Card, Voucher { }

final class Cash implements Payment { }

final class Card implements Payment {
    final String bank;
    Card(String bank) { this.bank = bank; }
}

final class Voucher implements Payment {
    final int limit;
    Voucher(int limit) { this.limit = limit; }
}
```
```output
0
20
15
```

`sealed` says that the hierarchy is sealed, and `permits` lists everyone who is allowed to be a direct subtype. The compiler will not let an outside class in:

```java compile-fail
sealed interface Payment permits Cash, Card { }

final class Cash implements Payment { }

final class Card implements Payment { }

final class Crypto implements Payment { }
```

`class is not allowed to extend sealed class: Payment (as it is not listed in its 'permits' clause)`.

An unusual `switch` has appeared in the example: it branches not by value but by *type*. Read the line `case Voucher v ->` as "if this is a voucher, call it `v` and calculate". It is `instanceof`, a cast and a variable declaration in one. This kind of `switch` became part of the language in Java 21 and has a lesson of its own; what matters here is one thing: it has **no `default`**.

## Exhaustiveness: the compiler counts for you

A `switch` that returns a value must have an answer for every case. For a sealed hierarchy the compiler knows all the cases and sees that the three branches cover them. Look what happens when there are more kinds and the branch has been forgotten:

```java compile-fail
public class Main {
    static int fee(Payment p) {
        return switch (p) {
            case Cash c -> 0;
            case Card c -> 20;
        };
    }

    public static void main(String[] args) {
        System.out.println(fee(new Voucher()));
    }
}

sealed interface Payment permits Cash, Card, Voucher { }

final class Cash implements Payment { }

final class Card implements Payment { }

final class Voucher implements Payment { }
```

`the switch expression does not cover all possible input values`. Compare that with the beginning of the lesson. There a new kind of payment slipped through quietly; here it will not let you build the program until you have visited *all* the places where a decision is needed. The compiler has drawn up a to-do list for you.

> [!WARNING]
> Do not add a `default` branch to such a `switch` "just in case". It turns the old mode on again: a new kind will once more end up quietly in the general branch. The whole benefit of `sealed` lies in its absence.

The guarantee applies both to a `switch` expression and to a `switch` statement, provided its branches contain types: it must be exhaustive too.

:::quiz
A program has five exhaustive `switch`es over the sealed `Payment`, with no `default`. You have added a fourth kind of payment to `permits`. What happens?
- [ ] Nothing, until a new payment turns up at run time
- [x] Five compilation errors, one for each `switch`
- [ ] One compilation error next to `permits`
- [ ] The program builds, and the new payments go into the first branch
! Each of these `switch`es is no longer exhaustive, and the compiler will show them all. With a `default` you would get the first option: the program would build, and the error would lie in wait for a customer.
:::

## The rules of the game

Every class listed in `permits` must say what happens *further* down the hierarchy. There are three options:

- `final`: nobody further;
- `sealed`: once again only those listed;
- `non-sealed`: the seal is taken off here, anybody may inherit.

You cannot write nothing, the compiler demands an answer: `sealed, non-sealed or final modifiers expected`. Records are implicitly final, and enums keep outside subclasses away by themselves, so neither needs an extra word.

```text
 sealed Payment
 ├── final Cash
 ├── sealed Card
 │    ├── final Debit
 │    └── final Credit
 └── non-sealed Custom      ← here the door is open
      ├── anything
      └── ...
```

Exhaustiveness does not suffer from `non-sealed`: the branch `case Custom c` will catch all of its subclasses, even unknown ones. The word `non-sealed` is used rarely, when one of the known kinds is deliberately left open for extension.

Two more restrictions:

- The subclasses must be nearby: in the same module as the parent, or, if there are no modules, in the same package. A seal makes sense only when one team writes them all.
- If all the subclasses are declared in the same file, `permits` can be omitted, and the compiler will draw up the list itself. That is what people do for small hierarchies.

You can seal a class as well, an abstract one included: `abstract sealed class Shape permits Circle, Rect`. The rules are the same.

## Why sealed when there is enum

An enum, to which we will soon devote a whole chapter, also defines a closed set of options. The difference is in *what* is closed:

| | `enum` | `sealed` |
|---|---|---|
| What is closed is a set of | values (objects) | types |
| How many objects | exactly one per option | as many as you like |
| The options' data | the same fields for all | each has its own |
| Example | day of the week, suit of a card | kind of payment, result of a request |

There is one Friday for the whole program, and it holds no more data than the other days do. That is an `enum`. There are millions of bank cards, each with its own bank, while cash has no bank. That is `sealed`.

## States that cannot be mixed up

The most interesting use of sealed types is describing state. Here is a file download written "the usual way":

```java
class Download {
    boolean started;
    boolean finished;
    int percent;            // if downloading
    String path;            // if finished
    String error;           // if it failed
}
```

How many states are there really? Four: waiting, running, done, failed. And how many can be written into these fields? Any number: `finished`, but `path` is empty; there is both a `path` and an `error`; finished but never started. Every such combination is a potential bug, and all the code around has to be ready for absurdity.

Let every state be a separate type with exactly the data that makes sense for it:

```java run
public class Main {
    public static void main(String[] args) {
        State[] history = {
            new Waiting(), new Running(40), new Running(95),
            new Done("report.pdf"), new Failed("no network")
        };
        for (State s : history) {
            System.out.println(describe(s));
        }
    }

    static String describe(State s) {
        return switch (s) {
            case Waiting w -> "queued";
            case Running r when r.percent > 90 -> "almost done";
            case Running r -> r.percent + "%";
            case Done d -> "saved: " + d.path;
            case Failed f -> "error: " + f.reason;
        };
    }
}

sealed interface State { }

final class Waiting implements State { }

final class Running implements State {
    final int percent;
    Running(int percent) { this.percent = percent; }
}

final class Done implements State {
    final String path;
    Done(String path) { this.path = path; }
}

final class Failed implements State {
    final String reason;
    Failed(String reason) { this.reason = reason; }
}
```
```output
queued
40%
almost done
saved: report.pdf
error: no network
```

You can no longer ask a download in progress for its path: `Running` simply has no such field. The compiler guards what you used to have to keep in your head. The idea is formulated like this: **make invalid states impossible to write down**.

The word `when` adds a condition to the type, and the branches are checked from top to bottom. The branch `case Running r` without a condition is needed all the same: the compiler does not guess whether the conditions cover all the percentages.

:::quiz
Why is `sealed` better for the states of a download than an `enum` with the values `WAITING, RUNNING, DONE, FAILED`?
- [ ] An `enum` cannot be used in a `switch`
- [ ] An `enum` does not guarantee exhaustiveness
- [ ] `sealed` uses less memory
- [x] Different states have different data: a percentage, a path, a reason
! A `switch` over an `enum` works and can be exhaustive too, so for the mere name of the state it would have been enough. But the percentage and the path would have to be kept somewhere nearby, in fields that do not always make sense, and we would be back where we started.
:::

## Two ways to add something new

It is time to compare this approach with polymorphism. They are not competitors but answers to different questions:

- **An open hierarchy with methods.** It is easy to add a new *kind*: you write a class, and nothing else changes. It is hard to add a new *operation*: you have to go into every class.
- **A sealed hierarchy with `switch`.** It is easy to add a new *operation*: you write one method with a `switch`. It is hard to add a new *kind*: you have to update every `switch`, but the compiler will show you each one.

Ask yourself what will change more often. Ways of delivery, filters, visual themes that others will add to: an open interface. States, results of requests, nodes of a formula, kinds of events: a sealed one.

> [!DEEP]
> What happens when a `switch` was compiled against the old list and a class with a new kind was added later, without recompilation? The compiler foresaw this and secretly added a branch that throws a `MatchException`. So even then the program does not silently take a wrong turn. The list of the admitted itself is stored in the `.class` file as a separate attribute, `PermittedSubclasses`, and HotSpot checks it when a class is loaded: slipping in an extra subclass behind the compiler's back will not work either.

:::exercise Account operations
An account event is a deposit, a withdrawal or a freeze. Complete the sealed hierarchy `Event` and the method `apply`.

- `Deposit` has a field `int amount`, `Withdraw` has `int amount`, `Freeze` has `String reason`. The classes are `final`, and the constructors take that value.
- `apply(int balance, Event e)` returns the new balance. A deposit adds the amount; a withdrawal subtracts it, but if there is not enough money the balance does not change; a freeze does not change the balance.
- `describe(Event e)` returns `+amount`, `-amount` or `frozen: reason`.

Write both methods with a `switch` **without** `default`. For every event the program prints the description and the balance after it.

@hint `sealed interface Event { }` without `permits` will do, because all the classes are in one file.
@hint Insufficient funds are conveniently described by a condition: `case Withdraw w when w.amount > balance -> balance;`, with the ordinary branch `case Withdraw w` below it.

```java starter
public class Main {
    public static void main(String[] args) {
        Event[] events = {
            new Deposit(500), new Withdraw(200), new Withdraw(900),
            new Freeze("suspicion")
        };
        int balance = 0;
        for (Event e : events) {
            balance = apply(balance, e);
            System.out.println(describe(e) + " => " + balance);
        }
    }

    static int apply(int balance, Event e) {
        return balance; // TODO
    }

    static String describe(Event e) {
        return "?"; // TODO
    }
}

interface Event { } // TODO: seal it

class Deposit implements Event {
    Deposit(int amount) { } // TODO
}

class Withdraw implements Event {
    Withdraw(int amount) { } // TODO
}

class Freeze implements Event {
    Freeze(String reason) { } // TODO
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Event[] events = {
            new Deposit(500), new Withdraw(200), new Withdraw(900),
            new Freeze("suspicion")
        };
        int balance = 0;
        for (Event e : events) {
            balance = apply(balance, e);
            System.out.println(describe(e) + " => " + balance);
        }
    }

    static int apply(int balance, Event e) {
        return switch (e) {
            case Deposit d -> balance + d.amount;
            case Withdraw w when w.amount > balance -> balance;
            case Withdraw w -> balance - w.amount;
            case Freeze f -> balance;
        };
    }

    static String describe(Event e) {
        return switch (e) {
            case Deposit d -> "+" + d.amount;
            case Withdraw w -> "-" + w.amount;
            case Freeze f -> "frozen: " + f.reason;
        };
    }
}

sealed interface Event { }

final class Deposit implements Event {
    final int amount;
    Deposit(int amount) { this.amount = amount; }
}

final class Withdraw implements Event {
    final int amount;
    Withdraw(int amount) { this.amount = amount; }
}

final class Freeze implements Event {
    final String reason;
    Freeze(String reason) { this.reason = reason; }
}
```
```output
+500 => 500
-200 => 300
-900 => 300
frozen: suspicion => 300
```
:::

## Summary

- `sealed` closes the list of direct subtypes and `permits` names them; within a single file the list is put together automatically.
- Every subclass declares itself `final`, `sealed` or `non-sealed`.
- A `switch` over a sealed type is exhaustive without `default`, and a new kind turns forgetfulness into a compilation error.
- An `enum` closes a set of values, `sealed` a set of types with different data.
- Sealed types are a convenient way to describe states so that nonsense cannot even be written down.

We have learned to build our own types and whole families of them. Next we return to the root of all classes, `Object`, and teach objects to compare, print and order themselves properly.
