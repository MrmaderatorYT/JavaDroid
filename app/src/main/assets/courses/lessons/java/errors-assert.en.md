# assert and defensive programming

The binary search in the Java standard library contained a bug for nine years. The middle of the segment was computed as `(low + high) / 2`, and on arrays of more than a billion elements the sum overflowed and became negative. Thousands of people read that code, and all of them were *convinced* that the middle lies between the ends.

A conviction is the most dangerous thing in code: it is not written down anywhere, and nothing checks it. In this lesson we learn to write convictions down so that the program itself checks them. Java has the `assert` statement for this, and it has a very unexpected temperament.

## A check that is not there

```java run
int balance = 100;
balance -= 250;
assert balance >= 0 : "negative balance: " + balance;
System.out.println("balance = " + balance);
```
```output
balance = -150
```

The condition is false, yet the program went on as if nothing had happened. This is not a bug: **by default all `assert`s are switched off**. The JVM skips them without even evaluating the condition.

To make the checks work, launch the program with the flag `-ea` (enable assertions):

```text
$ java -ea Main
Exception in thread "main" java.lang.AssertionError:
        negative balance: -150
```

The syntax has two forms:

```java
assert condition;
assert condition : expression;    // it becomes the message
```

If the checks are enabled and the condition is false, an `AssertionError` is thrown, and we have already met that one. The expression after the colon is evaluated only when the condition has failed.

## Why have a check you can switch off

It might seem to be of little use. The whole point is *what* it checks.

There are checks for **other people's** mistakes: the user typed a negative amount, the file is damaged, the method was called with `null`. These can happen in a released program, so they have to work at all times. For them there are `if` and exceptions.

And there are checks of **your own convictions**: "after sorting, the array is sorted", "only a positive number gets here, because I have just taken the absolute value". If something like that does not hold, the bug is in the program itself, and its place is on the developer's desk, not in the user's pocket. During development and testing you want to check everything, even at a high price. In a finished program these checks would only slow things down.

`assert` was invented for the second group: enabled in development, costing nothing at the user's end.

> [!DEEP]
> How can something "cost nothing"? The compiler adds a hidden field `static final boolean $assertionsDisabled` to the class and turns the statement into `if (!$assertionsDisabled && !(condition)) throw new AssertionError(…)`. The field is filled in once, when the class is initialised. It is `final`, so the JIT compiler knows that the value will not change and throws the whole branch out of the machine code.

## Switching it on from the program

We cannot launch this lesson with `-ea`, but there is a way to do it from code. The class loader decides whether to enable the checks for each class *at the moment it is initialised*. So we have to be quicker than that:

```java run jvm
public class Main {
    static class Account {
        private int balance = 100;

        void withdraw(int amount) {
            balance -= amount;
            assert balance >= 0 : "balance " + balance;
        }
    }

    public static void main(String[] args) {
        ClassLoader loader = Main.class.getClassLoader();
        loader.setDefaultAssertionStatus(true);

        Account account = new Account();     // initialised here
        account.withdraw(30);
        System.out.println("the first withdrawal went through");
        try {
            account.withdraw(500);
        } catch (AssertionError e) {
            System.out.println("it fired: " + e.getMessage());
        }
        assert false : "nobody will ever see this";
        System.out.println("but in Main itself they are off");
    }
}
```
```output
the first withdrawal went through
it fired: balance -430
but in Main itself they are off
```

The class `Account` was initialised after `setDefaultAssertionStatus(true)`, so its `assert` works. `Main`, however, was initialised before the first line of `main`, and the setting did not affect it. We will use the same trick in the other examples of this lesson.

On the command line the choice is more flexible: `-ea:com.example...` enables the checks for a package and its subpackages, `-da:com.example.Slow` disables them for one class. Tools for running tests mostly switch `-ea` on themselves.

> [!WARNING]
> On Android do not rely on `assert` at all. There is no `-ea` flag for an application there. Whether the checks make it into the build is decided by the build tool, and in a released application they are usually silent. If a conviction matters, write `if (!condition) throw new AssertionError(…)`: that works everywhere.

:::quiz
The method `setAge(int age)` is called from other modules and from a form on the screen. How should it check that the age is not negative?
- [ ] `assert age >= 0;`, because it is the shortest
- [ ] Do not check, but mention it in a comment
- [x] `if (age < 0) throw new IllegalArgumentException(…)`
- [ ] `assert age >= 0 : "age";`, because it is more reliable with a message
! The value comes from outside and may be wrong in a finished program, where `assert` is switched off. Checking the arguments of a public method is part of its contract and has to work at all times. A message in the `assert` does not change that.
:::

## Three kinds of conviction

To know what to write down, it helps to have a vocabulary. Programming owes it to Bertrand Meyer, the author of the idea of **design by contract**. A method is an agreement between the caller and the one who does the work:

- **Precondition**: what must be true *before* the call. The caller is responsible.
- **Postcondition**: what will be true *after* it. The method is responsible.
- **Invariant**: what is always true while no method is at work. The class is responsible.

For a bank account, the precondition of a withdrawal is that the amount is positive and does not exceed the balance. The postcondition is that the balance has gone down by exactly that amount. The invariant is that the balance is never negative.

Now let us write a contract in code, this time for a bag of numbers. Note that the precondition of the public method is checked with an exception, and the rest with `assert`:

```java run jvm
import java.util.Arrays;

public class Main {
    /** A bag of numbers that are always in ascending order. */
    static class SortedBag {
        private int[] data = new int[4];
        private int size;

        void add(Integer value) {
            if (value == null) {                    // precondition
                throw new IllegalArgumentException("no nulls here");
            }
            int before = size;
            if (size == data.length) {
                data = Arrays.copyOf(data, size * 2);
            }
            int i = size;
            while (i > 0 && data[i - 1] > value) {
                data[i] = data[i - 1];
                i--;
            }
            data[i] = value;
            size++;
            assert size == before + 1;              // postcondition
            assert isSorted() : "order is broken";  // invariant
        }

        private boolean isSorted() {
            for (int i = 1; i < size; i++) {
                if (data[i - 1] > data[i]) return false;
            }
            return true;
        }

        @Override
        public String toString() {
            return Arrays.toString(Arrays.copyOf(data, size));
        }
    }

    public static void main(String[] args) {
        Main.class.getClassLoader().setDefaultAssertionStatus(true);
        SortedBag bag = new SortedBag();
        for (int n : new int[]{5, 1, 4, 1, 9, 2}) bag.add(n);
        System.out.println(bag);
        try {
            bag.add(null);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
[1, 1, 2, 4, 5, 9]
no nulls here
```

The method `isSorted` walks through the whole array, so adding a single element gets noticeably more expensive. For a finished program that is a waste; for tests it is an excellent deal. Try spoiling the code: replace `>` in the loop with `<` and run it. The error will show up at once, in the guilty method, not a hundred lines later.

A special kind of invariant is the **loop invariant**. This is a statement that is true at every step. For binary search it goes like this: "if the value we want is in the array, it lies between `low` and `high`". Whoever can name the invariant of a loop rarely makes off-by-one mistakes.

This statement can be written as two checks: everything left of `low` is smaller than the value we want, and everything right of `high` is larger.

```java run jvm
public class Main {
    static class Search {
        static int find(int[] a, int key) {
            int low = 0;
            int high = a.length - 1;
            while (low <= high) {
                assert low == 0 || a[low - 1] < key;
                assert high == a.length - 1 || a[high + 1] > key;

                int mid = (low + high) >>> 1;
                if (a[mid] < key) low = mid + 1;
                else if (a[mid] > key) high = mid - 1;
                else return mid;
            }
            return -1;
        }
    }

    public static void main(String[] args) {
        Main.class.getClassLoader().setDefaultAssertionStatus(true);
        int[] primes = {2, 3, 5, 7, 11, 13};
        System.out.println(Search.find(primes, 7));
        System.out.println(Search.find(primes, 4));
    }
}
```
```output
3
-1
```

Replace `mid + 1` with `mid + 2` and run it. The search will jump over the seven, and without the checks you would get a quiet and wrong -1. With them the program stops at the step where the statement ceased to be true. By the way, `(low + high) >>> 1` is exactly the fix that was made in the library: the sum still overflows, but the unsigned shift reads it as positive.

:::quiz
A private method `merge(left, right)` expects two sorted arrays. Only our own class calls it. Why is `assert isSorted(left)` appropriate here?
- [x] An unsorted array would mean a defect in our class, and the check itself is expensive
- [ ] Private methods cannot throw exceptions
- [ ] `assert` is faster than `if`, even when it is enabled
- [ ] Without `assert` the compiler will not allow the method to be called
! Only a mistake of our own can break the condition; foreign data does not get here. The check walks through the whole array, so it is good to have in tests and good not to have in a finished program. An enabled `assert` costs as much as an ordinary `if`.
:::

## The sneakiest trap: side effects

A disabled `assert` does not evaluate its condition. *At all*. Now find the trouble:

```java run
List<String> queue = new ArrayList<>(List.of("letter", "bill"));
assert queue.remove("letter") : "there was no letter";
System.out.println(queue);
```
```output
[letter, bill]
```

The letter is still in the queue! The removal was *part of the check*, and the check was skipped. On the developer's computer, where `-ea` is on, everything works. In the tests it works. And for the user the letter will be sent for ever. It is hard to invent a worse bug: it vanishes exactly when somebody starts looking for it.

The rule: **the condition in an `assert` changes nothing**. Perform the action separately and check its result:

```java
boolean removed = queue.remove("letter");
assert removed : "there was no letter";
```

## assert or an exception

| Situation | What to check with |
|---|---|
| arguments of a public method | `IllegalArgumentException`, `Objects.requireNonNull` |
| a method called at the wrong time | `IllegalStateException` |
| data from a user, a file, the network | exceptions, often checked ones |
| a conviction inside your own code | `assert` |
| a branch that cannot be reached | `throw new AssertionError(…)` |

The last row differs from the one before it. If the "impossible" branch had to return something, `assert false` would not save you: when disabled, it lets execution go on. A `throw` always works, and the compiler also understands that nothing needs to be returned after it.

The first row has a handy tool too. `Objects.requireNonNull` checks its argument and returns it straight away, so it fits constructors nicely:

```java run
import java.util.Objects;

public class Main {
    static class Letter {
        private final String to;

        Letter(String to) {
            this.to = Objects.requireNonNull(to, "to: who is it for?");
        }

        int addressLength() { return to.length(); }
    }

    public static void main(String[] args) {
        System.out.println(new Letter("Maria").addressLength());
        try {
            new Letter(null);
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
5
to: who is it for?
```

Without this check the `null` would have settled quietly in the field, and the program would have crashed later, in `addressLength`. There you see only the consequence of the `null`. The stack trace can no longer tell you who passed it in.

## Fail early

Everything we have talked about is a manifestation of one idea, known as **fail fast**. A mistake costs more the farther from its source it shows itself. A wrong number noticed at the entrance to a method is fixed in a minute. The same number, having passed through five modules and settled in a database, takes weeks to track down.

But defence has its limits. If *every* method checks everything that has already been checked before it, the useful code disappears behind the checks. This division works well:

```text
  the outside world      your code
┌───────────────┐   ┌─────────────────────────┐
│ users         │   │                         │
│ files         ├──►│ boundary   │ inside     │
│ network       │   │ exceptions,│ assert and │
│ foreign code  │   │ always     │ trust      │
└───────────────┘   └─────────────────────────┘
```

At the boundary, trust nobody. Inside, agree on the rules and write them down as types (an `enum` instead of a string, a record with a check in its constructor), and only what types cannot express as `assert`.

> [!TIP]
> A good `assert` is a comment that cannot lie. If you feel like writing `// index is always less than size here`, write `assert index < size;`. The reader will understand the same thing, and the tests will check it as well.

:::exercise A middle without overflow
The program contains part of a binary search with the famous bug. You do not need an array of a billion elements to see it: calling `middle` with large numbers is enough.

1. Add a postcondition check to `middle`: the result lies from `low` to `high` inclusive. If it does not, the method throws an `AssertionError` with the message `middle = R`, where R is the result. Use `if` and `throw`, so that the check works regardless of `-ea`.
2. Fix the formula so that the check never fires.

The program has to print three correct middles.

@hint First add only the check and run the program: you will see the third call fail.
@hint Add half the distance between the ends to `low`: `low + (high - low) / 2`.

```java starter
public class Main {
    static int middle(int low, int high) {
        int result = (low + high) / 2;
        // TODO: the check and the fix
        return result;
    }

    public static void main(String[] args) {
        System.out.println(middle(0, 10));
        System.out.println(middle(7, 8));
        System.out.println(middle(1_500_000_000, 2_000_000_000));
    }
}
```
```java solution
public class Main {
    static int middle(int low, int high) {
        int result = low + (high - low) / 2;
        if (result < low || result > high) {
            throw new AssertionError("middle = " + result);
        }
        return result;
    }

    public static void main(String[] args) {
        System.out.println(middle(0, 10));
        System.out.println(middle(7, 8));
        System.out.println(middle(1_500_000_000, 2_000_000_000));
    }
}
```
```output
5
7
1750000000
```
:::

## Summary

- `assert` checks the author's convictions; it is off by default and is enabled with the `-ea` flag or through the class loader before the class is initialised.
- Other people's mistakes (arguments, data, files) are checked with exceptions, which always work.
- The condition in an `assert` must not change anything, or the program will behave differently with `-ea` and without it.
- Preconditions, postconditions and invariants help you decide what exactly to write down.
- Fail early: the closer a mistake is to its source, the cheaper it is to fix.

The chapter on disasters is over. Ahead lies peaceful and very useful territory: collections, the ready-made data structures no Java program can do without.
