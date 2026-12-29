# The craft of error handling

Here is a loop that works beautifully. It really does walk the whole array and print every element:

```java run
int[] data = {3, 1, 4};
try {
    int i = 0;
    while (true) System.out.println(data[i++]);
} catch (ArrayIndexOutOfBoundsException e) {
    // the array has ended
}
```
```output
3
1
4
```

The result is right, and the code is bad. Try to say why before you read on. "That is just not done" is not an answer.

There are actually two answers. The first is about **meaning**: an exception means "something happened that should not have", and the end of an array always happens. The reader sees a `catch` and looks for a problem that is not there. Worse still, if there were a real mistake in the body of the loop, with an index into *another* array, it would be taken for the end of the work. The second answer is about the **price**.

## How much an exception costs

We said that a `try` without an exception costs nothing. What about the exception itself? It is an object like any other, except that the constructor of `Throwable` calls the method `fillInStackTrace`, which walks the thread's **stack** frame by frame and records each one (by default HotSpot stops at the top 1024). The deeper you are at the moment, the more it costs. Let us take a rough measurement:

```java run jvm
public class Main {
    static class Light extends RuntimeException {
        Light() { super("light", null, false, false); }
    }

    static int atDepth(int depth, int mode) {
        if (depth > 0) return atDepth(depth - 1, mode) + 1;
        try {
            if (mode == 1) throw new RuntimeException("ordinary");
            if (mode == 2) throw new Light();
            return 0;
        } catch (RuntimeException e) {
            return 1;
        }
    }

    static void measure(String label, int mode) {
        int times = 4_000;
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            long start = System.nanoTime();
            for (int i = 0; i < times; i++) atDepth(200, mode);
            best = Math.min(best, System.nanoTime() - start);
        }
        System.out.println(label + best / times + " ns");
    }

    public static void main(String[] args) {
        measure("no exception:       ", 0);
        measure("ordinary exception: ", 1);
        measure("without a trace:    ", 2);
    }
}
```
```output any
no exception:       693 ns
ordinary exception: 10036 ns
without a trace:    733 ns
```

The numbers on your device will be different, and this is a very crude measurement, but the ratio is telling. It is not "throwing" that is expensive, it is **recording the trace**. At a depth of 200 frames, usual for server libraries, that is thousands or even tens of thousands of nanoseconds.

Is that a lot? If the exception arises once an hour, or even a hundred times a second, do not give it a thought. But if you throw one for each of a million lines in a file, that already means seconds of work for nothing.

> [!DEEP]
> The class `Light` switches off the recording of the stack: the fourth argument of the protected constructor `Throwable(message, cause, enableSuppression, writableStackTrace)` is `false`. Some libraries do this for internal signals that are certain to be caught nearby. The price is clear: when such an exception does fly out after all, you will not find out where from. Do not use it in ordinary code.

:::quiz
Why should exceptions not be used to control the normal course of a program?
- [ ] `try` slows down every line inside the block
- [x] It hides the intention, may confuse a real error with an expected event, and costs a lot
- [ ] The JVM limits the number of exceptions per second
- [ ] The caught object stays in memory for ever
! `try` itself is almost free, there are no limits on exceptions, and once handled the object is cleaned up by the garbage collector. The cost lies in recording the stack, but the main thing is clarity: a `for` says what the loop does, while an empty `catch` leaves you guessing.
:::

## When absence is normal

We look up a user by name. Not found. Is that an error? More likely not, just one of the ordinary answers. Throwing an exception is too heavy, returning `null` is dangerous: it will be forgotten. For cases like this Java 8 introduced `Optional<T>`, a box that either has a value in it or does not:

```java run
import java.util.*;

public class Main {
    static final Map<String, Integer> AGES = Map.of("Olia", 31, "Yan", 12);

    static Optional<Integer> findAge(String name) {
        return Optional.ofNullable(AGES.get(name));
    }

    public static void main(String[] args) {
        System.out.println(findAge("Olia").orElse(0));
        System.out.println(findAge("Zoia").isPresent());
        System.out.println(findAge("Zoia").orElse(0));
    }
}
```
```output
31
false
0
```

The result type itself is a reminder: there may be no value, so decide what happens then. We will look at `Optional` in detail in the chapter on lambdas. What matters here is *when* it is appropriate: absence is expected, and there is no need to explain the reason for it.

## An error as a value: Result

But what if the reason matters and the failure is commonplace all the same? Consider importing a file of a thousand lines where every tenth has a mistake. We need both the good lines and a list of the bad ones with explanations. Exceptions are clumsy here: each one interrupts the work, whereas we want to *collect* them.

Other languages, Rust among them, provide a separate type for this: a method returns **either** a result **or** a description of the error. In Java it is easy to put together from a sealed interface and records, both of which you already know:

```java run
import java.util.*;

public class Main {
    sealed interface Result<T> {
        record Ok<T>(T value) implements Result<T> { }
        record Err<T>(String reason) implements Result<T> { }
    }

    static Result<Integer> parseAge(String text) {
        try {
            int age = Integer.parseInt(text);
            return age >= 0 && age <= 150
                    ? new Result.Ok<>(age)
                    : new Result.Err<>("age out of range: " + age);
        } catch (NumberFormatException e) {
            return new Result.Err<>("not a number: '" + text + "'");
        }
    }

    public static void main(String[] args) {
        for (String text : List.of("30", "hundred", "-4")) {
            String line = switch (parseAge(text)) {
                case Result.Ok<Integer> ok -> "good, " + ok.value();
                case Result.Err<Integer> err -> "bad, " + err.reason();
            };
            System.out.println(line);
        }
    }
}
```
```output
good, 30
bad, not a number: 'hundred'
bad, age out of range: -4
```

The error is hard to miss: to get at `value()` you have to take the result apart, and a `switch` that lacks one of the variants does not compile. The `NumberFormatException` was caught where it was born and turned into an ordinary value.

Does this mean exceptions should be replaced with `Result` everywhere? No. The standard library throws exceptions, other developers expect them, and a chain of methods, each taking a `Result` apart and passing it on, is once again the return codes we fled from in the first lesson of the chapter. Choose like this:

| Situation | What to return |
|---|---|
| There may be no value and the reason is obvious | `Optional<T>` |
| The failure is commonplace and the caller deals with it at once | `Result<T>` |
| The failure is rare or is handled far above | an exception |
| A mistake in the code itself | an unchecked exception, not to be caught |

:::quiz
A method validates a form with ten fields and has to show the user **all** the errors at once. Which approach is the most convenient?
- [ ] Throw an exception at the first bad field
- [ ] Return an `Optional` with the first error
- [ ] Throw an `Error`
- [x] Return a value with a list of errors
! An exception interrupts the method at the very first problem, so nobody would check the remaining fields. An `Optional` says only "there is one" or "there is none". `Error` is meant for failures of the environment. Input errors are ordinary data, and it makes sense to return them as data.
:::

## Leaving the world intact

An exception can break a method off anywhere. In what state will the object be left? Look at this transfer:

```java
void transfer(Account from, Account to, int amount) {
    from.balance -= amount;
    to.deposit(amount);       // and what if there is an exception here?
}
```

The money has vanished from one account and has not appeared in the other. The caller will catch the exception, the program will live on, and the data is already wrong. A good rule: **a method that fails should leave the object as it was**. There are three ways to achieve this: do all the checks first and the changes afterwards; work on a copy and swap it for the original at the end; restore the old state on failure, as our `Transaction` did. Immutable objects get this for free: they cannot be corrupted.

### Retrying without paying twice

An unsolved problem was left over from the previous lesson. A phone sent "pay 100", the server charged the money, but the reply was lost. The phone sees a failure and tries again. The server charges once more.

Only **idempotent** actions can be safely repeated: those that, performed twice, give the same result as performed once. "Set the brightness to 70" is idempotent, "raise the brightness by 10" is not. A non-idempotent action is saved by a unique key that the phone makes up once and sends with every attempt:

```java run
import java.util.*;

public class Main {
    static class Bank {
        int balance = 500;
        private final Map<String, String> done = new HashMap<>();

        String pay(String key, int amount) {
            String earlier = done.get(key);
            if (earlier != null) return earlier + " (already done)";
            balance -= amount;
            String receipt = "receipt for " + amount;
            done.put(key, receipt);
            return receipt;
        }
    }

    public static void main(String[] args) {
        Bank bank = new Bank();
        System.out.println(bank.pay("order-42", 100));
        System.out.println(bank.pay("order-42", 100));  // a retry
        System.out.println(bank.pay("order-43", 100));
        System.out.println("balance " + bank.balance);
    }
}
```
```output
receipt for 100
receipt for 100 (already done)
receipt for 100
balance 300
```

The third payment has a different purpose and a different key, so it is not a retry, although the amount is the same. Real payment systems work this way too, only they store the charge and the key in a single transaction, so that a failure between the two actions cannot leave one without the other.

## A museum of bad handlers

Let us gather the antipatterns we have met in this chapter, together with their fixes. If you recognise your own code, do not be upset: everyone has been through these exhibits.

**Silence.** `catch (Exception e) { }`. The fix: do not catch. If it really can be ignored, narrow the type and explain in a comment.

**Too big a net.** `catch (Exception e)` where one specific failure is expected. Along with it you catch the `NullPointerException` from your own typo. The fix: the exact type. A broad one only at the boundaries.

**Amnesia.** `throw new AppException("it failed")` without the cause. The fix: a second argument, `e`.

**The echo.** Write it to the log and throw it on. Five levels make five entries about the same thing. The fix: one or the other.

**Fortune-telling by text.** `if (e.getMessage().contains("timeout"))`. Messages change between versions of libraries. The fix: the type of the exception, or a field.

**The false value.** `catch (IOException e) { return null; }` or an empty list. The caller will decide that there is no data, when in fact it could not be read. "You have 0 messages" and "no connection" are different pieces of news. The fix: an exception or a `Result`.

**Excessive care.** Checking everything for `null` everywhere, even what can never be null. The code gets fatter, and the mistake runs further away. The fix: a single check at the entrance, `Objects.requireNonNull`.

> [!TIP]
> Test a handler the way you test the rest of the code: cause a failure on purpose. Switch off the network, slip in a corrupted file. Code in a `catch` runs rarely, so mistakes in it live for years and come to light at the worst possible moment.

:::quiz
A method loads messages and has `catch (IOException e) { return List.of(); }`. What is the harm in that?
- [x] The caller cannot tell "there are no messages" from "loading failed"
- [ ] `List.of()` is immutable, so the program will crash
- [ ] `IOException` is checked and must not be caught
- [ ] An empty list takes up unnecessary memory
! The user will see an empty inbox and believe it. Nobody will learn the real cause, because it did not even reach the log. Immutability has nothing to do with it, and catching checked exceptions is not only allowed but customary.
:::

## A checklist

Before closing a file with new code, go through this list:

1. Arguments are checked at the entrance, and messages contain the values received.
2. Every `catch` answers the question "what am I deciding here?".
3. The types in `catch` are the narrowest possible; broad ones stand only at the boundaries.
4. A new exception carries the old one as its cause.
5. Everything that is opened stands in a `try (…)`.
6. After a failure the object is left in a valid state.
7. Only temporary failures and idempotent actions are retried.
8. Work in other threads has someone who will read its exception.

:::exercise Importing a price list
Lines have the form `product;price`. Write a method `parse` that returns a `Result<Item>`:

- there is no `;`: an `Err` with the reason `no price`;
- the price is not an integer: an `Err` with the reason `price 'text'`;
- the price is less than zero: an `Err` with the reason `negative price`;
- otherwise: an `Ok` with the product.

Then complete the handling of the result in `main`. For an error print `line N: reason` right away (N counts from 1), and add the prices of successful lines to the total. The last line already prints the summary.

Expected output: `line 2: price 'lots'`, `line 3: no price`, `line 5: negative price`, `2 products worth 75`.

@hint The position of the semicolon is found by `line.indexOf(';')`; if there is none, it returns −1.
@hint Catch the exception from `Integer.parseInt` inside `parse` and turn it into an `Err`.
@hint `switch (parse(lines[i])) { case Result.Ok<Item> ok -> {…} case Result.Err<Item> err -> … }`.

```java starter
public class Main {
    sealed interface Result<T> {
        record Ok<T>(T value) implements Result<T> { }
        record Err<T>(String reason) implements Result<T> { }
    }

    record Item(String name, int price) { }

    static Result<Item> parse(String line) {
        return new Result.Err<>("not implemented");   // TODO
    }

    public static void main(String[] args) {
        String[] lines = {
                "notebook;45", "globe;lots", "chalk", "pencil;30", "eraser;-5"
        };
        int count = 0;
        int total = 0;
        for (int i = 0; i < lines.length; i++) {
            Result<Item> result = parse(lines[i]);
            // TODO
        }
        System.out.println(count + " products worth " + total);
    }
}
```
```java solution
public class Main {
    sealed interface Result<T> {
        record Ok<T>(T value) implements Result<T> { }
        record Err<T>(String reason) implements Result<T> { }
    }

    record Item(String name, int price) { }

    static Result<Item> parse(String line) {
        int split = line.indexOf(';');
        if (split < 0) return new Result.Err<>("no price");
        String text = line.substring(split + 1);
        try {
            int price = Integer.parseInt(text);
            if (price < 0) return new Result.Err<>("negative price");
            return new Result.Ok<>(new Item(line.substring(0, split), price));
        } catch (NumberFormatException e) {
            return new Result.Err<>("price '" + text + "'");
        }
    }

    public static void main(String[] args) {
        String[] lines = {
                "notebook;45", "globe;lots", "chalk", "pencil;30", "eraser;-5"
        };
        int count = 0;
        int total = 0;
        for (int i = 0; i < lines.length; i++) {
            Result<Item> result = parse(lines[i]);
            switch (result) {
                case Result.Ok<Item> ok -> {
                    count++;
                    total += ok.value().price();
                }
                case Result.Err<Item> err ->
                    System.out.println("line " + (i + 1) + ": " + err.reason());
            }
        }
        System.out.println(count + " products worth " + total);
    }
}
```
```output
line 2: price 'lots'
line 3: no price
line 5: negative price
2 products worth 75
```
:::

## Summary

- An exception is for what should not have happened. For ordinary branching there are `if`, loops, `Optional` and `Result`.
- What makes an exception expensive is recording the trace. For rare events that price does not matter.
- `Optional` says "there is none", `Result` says "there is none, because…", an exception says "I cannot go on".
- A method that fails should not leave half-changed data behind. Only idempotent actions may be retried.
- A handler that decides nothing is worse than no handler at all.

Throughout the chapter we have carefully walked around one branch of the tree, `Error`. What do you do when memory has run out or the stack has overflowed, and can anything be done about it at all? That is the next chapter.
