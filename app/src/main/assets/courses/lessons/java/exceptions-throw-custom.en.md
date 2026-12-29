# throw, throws and custom exceptions

The account was created in the morning. In the evening the program crashed while printing a statement. Where is the mistake?

```java run jvm throws
public class Main {
    static class Account {
        final String owner;
        int balance;

        Account(String owner, int balance) {
            this.owner = owner;
            this.balance = balance;
        }

        String title() {
            return owner.toUpperCase() + ": " + balance;
        }
    }

    public static void main(String[] args) {
        Account account = new Account(null, -500);
        System.out.println("account created");
        // ...half a day goes by...
        System.out.println(account.title());
    }
}
```
```output
account created
Exception in thread "main" java.lang.NullPointerException: Cannot invoke "String.toUpperCase()" because "this.owner" is null
	at Main$Account.title(Main.java:12)
	at Main.main(Main.java:20)
```

The trace points at `title()`, but that method is not to blame. To blame is whoever created an account without an owner and with a negative balance to boot, and the constructor accepted it without a word. A familiar situation: we saw it with the box of type `Object`. The mistake was born in one place and exploded in another.

The first step towards good exceptions is to throw them **early**. A method should check what it was given before doing anything, and refuse at once. This principle is called **fail fast**: crash quickly, close to the cause.

## throw: checking at the entrance

```java run
import java.util.Objects;

public class Main {
    static class Account {
        final String owner;
        int balance;

        Account(String owner, int balance) {
            this.owner = Objects.requireNonNull(owner, "owner");
            if (balance < 0) {
                throw new IllegalArgumentException(
                        "initial balance must be >= 0, got "
                        + balance);
            }
            this.balance = balance;
        }
    }

    static void open(String owner, int balance) {
        try {
            Account account = new Account(owner, balance);
            System.out.println("opened: " + account.owner);
        } catch (NullPointerException | IllegalArgumentException e) {
            System.out.println(e.getClass().getSimpleName()
                    + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        open("Lesia", 100);
        open(null, 100);
        open("Ivan", -500);
    }
}
```
```output
opened: Lesia
NullPointerException: owner
IllegalArgumentException: initial balance must be >= 0, got -500
```

`Objects.requireNonNull` checks its argument and *returns it*, so it fits neatly right into an assignment. For `null` it throws a `NullPointerException`: that is how the standard library customarily reports an uninvited `null`.

When an exception flies out of a constructor, the object never becomes available: the `new` expression returns nothing, and the variable `account` receives no value. So an account with a negative initial balance **does not and cannot exist** in the program. All other methods of the class can rely on that and need not check anything again.

Three standard classes are usually enough for such checks:

| Class | When to throw it |
|---|---|
| `NullPointerException` | an argument is `null` and should not be |
| `IllegalArgumentException` | the value of an argument is unacceptable in itself |
| `IllegalStateException` | the arguments are fine, but the object is not ready right now: closed, empty, not started |

> [!NOTE]
> For indexes there is a ready-made `Objects.checkIndex(index, length)`: it either returns the index or throws an `IndexOutOfBoundsException` with a clear text. There is no longer any need to write that check by hand.

## throw and throws

The two words differ by one letter, and everybody mixes them up. In fact they do completely different things.

| | `throw` | `throws` |
|---|---|---|
| Where it stands | in the body of a method | in the header of a method |
| What it does | throws an *object* right now | warns which *types* may fly out |
| What follows it | a single expression: `throw new X()` | a list of classes: `throws A, B` |

`throws` does not throw anything. It is part of the contract, like the type of a parameter. For checked exceptions you cannot do without it, as we saw in the lesson on the hierarchy. For unchecked ones you may write it, but the compiler pays no attention; it is better to mention them in the documentation, in a `@throws` line.

### Overriding narrows, it does not widen

The contract has a consequence for inheritance. Whoever works with an object through an interface prepares only for the exceptions declared in the interface. So an implementation has no right to add new checked ones:

```java compile-fail
import java.io.IOException;

interface Greeting {
    String text();
}

class FileGreeting implements Greeting {
    public String text() throws IOException {
        return "hello";
    }
}
```

```text
error: text() in FileGreeting cannot implement
       text() in Greeting
    public String text() throws IOException {
                  ^
  overridden method does not throw IOException
```

Promising *less*, however, is always allowed: if the interface says `throws IOException`, an implementation may declare only `FileNotFoundException`, or nothing at all. The caller has prepared for the worst, and a pleasant surprise does no harm:

```java run
import java.io.*;

public class Main {
    interface Source {
        String load() throws IOException;
    }

    static class Memory implements Source {
        public String load() { return "data from memory"; }   // no throws
    }

    static class Missing implements Source {
        public String load() throws FileNotFoundException {
            throw new FileNotFoundException("notes.txt");
        }
    }

    public static void main(String[] args) {
        Memory memory = new Memory();
        System.out.println(memory.load());       // no try needed

        Source[] sources = {memory, new Missing()};
        for (Source source : sources) {
            try {
                System.out.println("found: " + source.load());
            } catch (IOException e) {
                System.out.println("missing: " + e.getMessage());
            }
        }
    }
}
```
```output
data from memory
found: data from memory
missing: notes.txt
```

For a variable of type `Memory` the compiler knows there will be no exceptions and does not ask for a `try`. For a variable of type `Source` holding the very same object, it does. Everything is decided by the *declared type* of the variable, not by what is in it.

:::quiz
An interface declares `void run()` without `throws`. The implementation calls a method that throws the checked `IOException`. What can be done?
- [ ] Add `throws IOException` to the implementation
- [x] Catch it and throw an unchecked exception, passing the `IOException` as the cause
- [ ] Nothing: such an interface cannot be implemented
- [ ] Add `throws RuntimeException`, and the compiler will let `IOException` through
! An implementation cannot widen the contract. What remains is to handle the exception on the spot or to wrap it in an unchecked one, `UncheckedIOException` for instance. The words `throws RuntimeException` give no permission for `IOException`: these are different branches of the tree. Wrapping and causes get a separate lesson.
:::

## Your own exception class

A user transfers 300 hryvnias, and there are 120 in the account. What should we throw? `IllegalStateException` would suit the meaning. But whoever catches it will want to show "You are 180 UAH short, top up?". Where would the 180 come from? Only by parsing the text of the message, and that is a horror: somebody corrects a comma in it and the program breaks.

A message is written for a human. A program needs a **type** and **fields**:

```java run
public class Main {
    static class InsufficientFundsException extends Exception {
        private final int balance;
        private final int requested;

        InsufficientFundsException(int balance, int requested) {
            super("needed " + requested + ", available " + balance);
            this.balance = balance;
            this.requested = requested;
        }

        int missing() { return requested - balance; }
    }

    static class Account {
        private int balance;

        Account(int balance) { this.balance = balance; }

        void withdraw(int amount) throws InsufficientFundsException {
            if (amount <= 0) {
                throw new IllegalArgumentException("amount: " + amount);
            }
            if (amount > balance) {
                throw new InsufficientFundsException(balance, amount);
            }
            balance -= amount;
        }

        void deposit(int amount) { balance += amount; }
    }

    public static void main(String[] args) {
        Account account = new Account(120);
        try {
            account.withdraw(300);
        } catch (InsufficientFundsException e) {
            System.out.println("It did not work: " + e.getMessage());
            System.out.println("Top up by " + e.missing() + " UAH");
        }
    }
}
```
```output
It did not work: needed 300, available 120
Top up by 180 UAH
```

An exception class is an ordinary class. We extended the right ancestor, passed the message to `super(…)` and added fields. The fields are made `final`: an exception is a report about an event, and events do not change.

Look at how `withdraw` separates two cases. A negative amount is a mistake by whoever writes the code, hence the unchecked `IllegalArgumentException`. A shortage of money is ordinary life, which the interface must be ready for, hence a checked exception in the header. And pay attention to the order: first all the checks, and only *then* the change of `balance`. The other way round, an exception would leave the account corrupted.

> [!TIP]
> In a real project add a second constructor as well, one with a `Throwable cause` parameter that is passed to `super(message, cause)`. Without it your exception cannot preserve the original cause, and that, as we will see in two lessons, is often the most valuable part.

### When a class of your own is superfluous

Create one if somebody will catch *exactly this* case or read its fields. Otherwise the standard classes are better, because everyone knows them. A class `MyAppException` that means "something happened" adds nothing but another file in the project.

:::quiz
Why does `InsufficientFundsException` need separate fields if the message already contains both numbers?
- [ ] The fields make the exception checked
- [ ] Without fields the JVM does not record a trace
- [x] The program can take the numbers directly, without parsing text that may change at any time
- [ ] The message is lost when the exception is thrown on
! Text is meant for a human: it gets translated, refined, shortened. Code that depends on the wording breaks unnoticed. Whether an exception is checked depends only on its ancestor, and every exception has a trace and a message.
:::

## Checked or not

The most frequent question about custom exceptions. Let us reduce it to two tests.

1. Can whoever calls the method **prevent** the error? If so (by passing a correct argument, by asking `isEmpty()` first), the exception points to a bug. Make it unchecked.
2. If it cannot be prevented, can the caller **react**? Does it make sense to try again, to offer something else, to explain it to the user? Then a checked one is justified. If almost everyone will merely pass it on, an unchecked one spares them the needless trouble.

When in doubt, go for unchecked: it does not force everyone to write handling that may be of no use. But decide before people start using the method, because switching in either direction breaks other people's code. Add a checked exception, and every call without a `try` stops compiling. Remove one, and the compiler rejects handlers that have nothing left to catch.

### A family of exceptions

If a module has several related problems, give them a common ancestor. Then the caller chooses how detailed the reaction should be:

```java run
public class Main {
    static class PaymentException extends RuntimeException {
        PaymentException(String message) { super(message); }
    }

    static class CardExpiredException extends PaymentException {
        CardExpiredException(String month) {
            super("card valid until " + month);
        }
    }

    static class LimitException extends PaymentException {
        final int limit;
        LimitException(int limit) {
            super("daily limit " + limit);
            this.limit = limit;
        }
    }

    static void pay(int amount) {
        if (amount > 1000) throw new LimitException(1000);
        if (amount == 13) throw new CardExpiredException("11/2026");
        if (amount == 0) throw new PaymentException("empty payment");
    }

    public static void main(String[] args) {
        for (int amount : new int[] {5000, 13, 0, 250}) {
            try {
                pay(amount);
                System.out.println(amount + ": paid");
            } catch (LimitException e) {
                System.out.println(amount + ": try " + e.limit);
            } catch (PaymentException e) {
                System.out.println(amount + ": " + e.getMessage());
            }
        }
    }
}
```
```output
5000: try 1000
13: card valid until 11/2026
0: empty payment
250: paid
```

There is a special reaction for the limit, the other payment problems are handled alike, and a `NullPointerException` or some other bug will pass both handlers by instead of hiding in the guise of "a payment problem".

> [!DEEP]
> Can a record be an exception? No: every record already extends `java.lang.Record`, and there can be no second ancestor in Java. An exception class cannot be generic either; the reason was given in the lesson on erasure. What you can do is declare the hierarchy `sealed`, and then the compiler will check a `switch` over the type of the exception for completeness.

## Messages that help

The message will be read by a tired person, possibly you, at two in the morning, with nothing but that one line to go on. Compare:

| Bad | Good |
|---|---|
| `error` | `age must be between 0 and 150, got -7` |
| `invalid file` | `settings.txt, line 12: expected 'key=value', found 'port 80'` |
| `null` | `customer.email is not set, customer.id=4711` |

A good message answers three questions: **what** is wrong, **which value** was received, **what** was expected. Put the values in quotes, or else an empty string or an extra space will be invisible.

> [!WARNING]
> Do not put passwords, tokens or card numbers into messages. Exception texts end up in logs and error-collecting systems, and logs are read by far more people than you think.

:::exercise A warehouse without surprises
Write a class `OutOfStockException` that extends `Exception`, stores the quantity of goods in stock and has a method `available()`. The message: `asked for 10, have 4` (with the appropriate numbers).

The method `Warehouse.take(int count)`:

- for `count <= 0` throws an `IllegalArgumentException` with the text `quantity must be > 0, got 0`;
- if there are not enough goods, throws an `OutOfStockException` without changing the stock;
- otherwise reduces the stock.

The method `takeAsMuchAsPossible` in the starter takes as many as were asked for, and when there are not enough, prints the message of the exception and takes everything there is.

@hint The constructor of the exception calls `super("asked for " + requested + ", have " + available)`.
@hint `take` has to declare `throws OutOfStockException`, while `IllegalArgumentException` need not be declared.
@hint The order: first both checks, then `stock -= count`.

```java starter
public class Main {
    // TODO: static class OutOfStockException extends Exception

    static class Warehouse {
        int stock;
        Warehouse(int stock) { this.stock = stock; }

        void take(int count) {
            stock -= count;   // TODO: checks
        }
    }

    static void takeAsMuchAsPossible(Warehouse warehouse, int count) {
        warehouse.take(count);   // TODO: try/catch
    }

    public static void main(String[] args) {
        Warehouse warehouse = new Warehouse(7);
        takeAsMuchAsPossible(warehouse, 3);
        System.out.println("left " + warehouse.stock);
        takeAsMuchAsPossible(warehouse, 10);
        System.out.println("left " + warehouse.stock);
        try {
            warehouse.take(0);
        } catch (Exception e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution
public class Main {
    static class OutOfStockException extends Exception {
        private final int available;

        OutOfStockException(int requested, int available) {
            super("asked for " + requested + ", have " + available);
            this.available = available;
        }

        int available() { return available; }
    }

    static class Warehouse {
        int stock;
        Warehouse(int stock) { this.stock = stock; }

        void take(int count) throws OutOfStockException {
            if (count <= 0) {
                throw new IllegalArgumentException(
                        "quantity must be > 0, got " + count);
            }
            if (count > stock) throw new OutOfStockException(count, stock);
            stock -= count;
        }
    }

    static void takeAsMuchAsPossible(Warehouse warehouse, int count) {
        try {
            warehouse.take(count);
        } catch (OutOfStockException e) {
            System.out.println(e.getMessage());
            warehouse.stock -= e.available();
        }
    }

    public static void main(String[] args) {
        Warehouse warehouse = new Warehouse(7);
        takeAsMuchAsPossible(warehouse, 3);
        System.out.println("left " + warehouse.stock);
        takeAsMuchAsPossible(warehouse, 10);
        System.out.println("left " + warehouse.stock);
        try {
            warehouse.take(0);
        } catch (Exception e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
left 4
asked for 10, have 4
left 0
quantity must be > 0, got 0
```
:::

## Summary

- Check arguments at the entrance and throw at once. Then the trace points at the real culprit, and corrupted objects do not exist.
- `throw` throws an object, `throws` describes the contract. An overriding method may promise fewer checked exceptions, but not more.
- A class of your own is justified when it will be caught separately or its fields will be read. Data for the program goes into fields, the text is for people.
- Can be prevented: unchecked. Cannot be prevented but can be reacted to: checked.
- A good message says what is wrong, which value was received and what was expected.

So far our failing methods left nothing behind. But what if a method has already opened a file or a connection? Who will close them when an exception comes flying in?
