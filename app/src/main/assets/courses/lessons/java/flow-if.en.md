# if, else and clean conditions

In February 2014 Apple rushed out an update for iPhones and Macs. Because of one extra line in the code that verified secure connections, millions of devices could have accepted a forged site as the real one. The mistake looked roughly like this:

```text
if (signature check failed)
    goto fail;
    goto fail;
```

The second line looks like part of the `if`, because it sits below it with the same indentation. In reality it ran *always* and jumped past the remaining checks. C, the language this was written in, does not see indentation. Neither does Java. So even something as simple as "if" deserves a careful look: you learn the syntax in a minute, but writing conditions that cannot be misread takes years to learn.

## Anatomy of a decision

So far our programs have run from top to bottom, line by line. `if` introduces a fork: run a block only if a condition is true.

```java run
int battery = 12;

if (battery < 15) {
    System.out.println("Time to charge");
}

if (battery >= 80) {
    System.out.println("Charged");
} else {
    System.out.println(battery + "% left");
}
```
```output
Time to charge
12% left
```

The condition in parentheses has to be of type `boolean`. You cannot put a number, a string or a reference there, unlike in C, JavaScript or Python, where zero, and in places an empty string, counts as false. If you want to check that a number is not zero, say so: `n != 0`.

The `else` branch is optional. A block in braces forms its own scope, so variables declared in it disappear as soon as the block ends.

### The else if chain

When there are several options, another `if` is added after the `else`:

```java run
int score = 81;

if (score >= 90) {
    System.out.println("excellent");
} else if (score >= 75) {
    System.out.println("good");
} else if (score >= 60) {
    System.out.println("satisfactory");
} else {
    System.out.println("unsatisfactory");
}
```
```output
good
```

Curiously, Java has no `else if` construct. It is an ordinary `else` containing one single `if`, just written without braces and on the same line. The indentation ought to creep to the right like a staircase, but everyone has agreed to write it in a column.

This explains how the chain works: the conditions are checked in turn, the **first true one** wins, and the rest are skipped. A score of 81 satisfies both `>= 75` and `>= 60`, yet only "good" was printed. That is why the second condition does not need to be `score >= 75 && score < 90`: had the score been 90 or more, we would never have got here.

So the order matters. Put `score >= 60` first, and the program will have no more excellent students: any score from 60 up will stop at "satisfactory". The compiler will not warn you, because formally everything is correct. From the narrowest condition to the widest: that is the safe direction.

:::quiz
A program should print "A" for `n > 100`, "B" for `n > 10`, and otherwise "C". Someone wrote three separate `if` statements without `else`: `if (n > 100) A`, `if (n > 10) B`, `if (n <= 10) C`. What happens for `n = 500`?
- [ ] Only A is printed
- [x] A and B are printed
- [ ] A, B and C are printed
- [ ] The code will not compile
! Without `else` each `if` is independent and always checked. 500 is greater than both 100 and 10. The word `else` means precisely "only if the previous ones did not apply".
:::

## Two traps without braces

If a branch contains only one statement, the braces may be omitted. The language allows it; experience advises against it. Here are two reasons.

### The semicolon that ate the condition

```java run
int balance = 500;

if (balance < 0);
{
    System.out.println("Account blocked!");
}
```
```output
Account blocked!
```

The balance is positive, and the account is blocked. A lone semicolon in Java is a fully fledged **empty statement**: "do nothing". That is what became the body of the `if`. The block in braces below is just a block, with no connection to the condition, and it always runs.

If there is an `else` further down, the compiler will at least complain, though rather cryptically:

```java compile-fail
int balance = 500;
if (balance < 0);
{
    System.out.println("in debt");
} else {
    System.out.println("all is well");
}
```

`javac` will say `'else' without 'if'`. At first glance that is nonsense, the `if` is right there. But that `if` already ended at the semicolon. When you see this message, look for a stray `;` above.

### Whose else is it?

```java run
int age = 30;
boolean student = false;

if (age < 18)
    if (student)
        System.out.println("pupil's ticket");
else
    System.out.println("adult ticket");

System.out.println("end");
```
```output
end
```

This person is thirty and was given no ticket. The indentation claims that the `else` belongs to the outer `if`. The compiler does not read indentation; it has its own rule: **an `else` always belongs to the nearest free `if`**. So what is really written there is this:

```java
if (age < 18) {
    if (student) {
        System.out.println("pupil's ticket");
    } else {
        System.out.println("adult ticket");
    }
}
```

This ambiguity has a name of its own, the *dangling else*, and has been known since the language ALGOL 60. The cure is the same as before: braces, always, even around a single line. They might have saved Apple a very unpleasant week.

> [!TIP]
> Automatic formatting helps you catch such mistakes. In JavaDroid it indents according to the braces, not according to your intentions. If after formatting the line under an `if` ends up at the same level as the `if` itself, there are no braces there. Add them and check that the branch contains exactly what you meant.

## The pyramid and the early exit

More checks appear, and the nesting grows. Here is a method that decides whether money can be withdrawn. The word `return` ends the method at once and hands back the result:

```java
static String withdraw(boolean active, int balance, int amount) {
    if (active) {
        if (amount > 0) {
            if (amount <= balance) {
                return "paid out " + amount;
            } else {
                return "insufficient funds";
            }
        } else {
            return "invalid amount";
        }
    } else {
        return "card blocked";
    }
}
```

It works, but read it again and trace which condition "invalid amount" belongs to. The reason for each refusal stands as far as possible from its check, and the main thing, paying out the money, is buried in the depths. Such code is called a pyramid, or an arrow.

Let us turn the conditions round. First we weed out everything that stands in the way, leaving at once each time. Such checks are called **guard clauses**:

```java run
public class Main {
    static String withdraw(boolean active, int balance, int amount) {
        if (!active) {
            return "card blocked";
        }
        if (amount <= 0) {
            return "invalid amount";
        }
        if (amount > balance) {
            return "insufficient funds";
        }
        return "paid out " + amount;
    }

    public static void main(String[] args) {
        System.out.println(withdraw(false, 1000, 200));
        System.out.println(withdraw(true, 1000, -5));
        System.out.println(withdraw(true, 1000, 5000));
        System.out.println(withdraw(true, 1000, 200));
    }
}
```
```output
card blocked
invalid amount
insufficient funds
paid out 200
```

The behaviour is the same, the reading is completely different. Each check stands next to its consequence. Once you have read it, you can put it out of your mind: below it the card is certainly active, and further down the amount is certainly positive. The main action is at the first level, at the end, which is where people look for it. And `else` was never needed, because after a `return` only those who passed go on.

:::quiz
In a method with guard clauses, the second condition `if (amount > balance)` comes *after* `if (amount <= 0) return …`. What do we know about `amount` at the moment of the second check?
- [ ] Nothing, since each `if` is independent
- [x] That it is greater than zero
- [ ] That it does not exceed `balance`
- [ ] That it is not zero but may be negative
! Had `amount` been zero or negative, the method would already have ended. An early exit works like an `else`: everything below runs only under the opposite condition. We learn about `balance` only after this check.
:::

## Conditions that speak

Look at this line and say what it checks:

```java
if (h >= 9 && h < 18 && d != 6 && d != 7 && !v) { ... }
```

The computer does not care. A human first has to decode it, then remember that `d` is the day of the week, and only then grasp the intent. A comment would help, but comments go stale. It is better to give the parts of the condition names:

```java run
int hour = 14;
int day = 3;                 // 1 is Monday, 7 is Sunday
boolean vacation = false;

boolean workingHours = hour >= 9 && hour < 18;
boolean weekend = day == 6 || day == 7;
boolean open = workingHours && !weekend && !vacation;

if (open) {
    System.out.println("Open");
} else {
    System.out.println("Come back later");
}
```
```output
Open
```

Boolean variables cost nothing, and now the condition can be read aloud. Name them *positively*: `open`, `valid`, `hasMoney`. A variable called `notReady` will sooner or later lead to `if (!notReady)`, and the reader will start counting negations.

> [!WARNING]
> When you move parts of a condition into variables, remember short-circuiting. In `if (name != null && name.length() > 3)` the second part is protected by the first. A separate line `boolean longName = name.length() > 3;` will always be evaluated and will crash on `null`. In such cases move the whole condition out together with its guard.

## Checking ranges

Programs are full of "between" checks, and nearly every mistake in them sits on a boundary. Is 18 included in "from 18"? Is the shop open at 18:00? The code has to answer these questions unambiguously, so before writing the condition it is worth putting the boundaries into words.

Two tricks that come to the rescue:

- Write the smaller on the left and the larger on the right: `min <= x && x <= max`. The eye sees a number line with `x` in the middle.
- For adjacent intervals use **half-open** boundaries: the left one is included, the right one is not. The intervals `[9, 12)`, `[12, 18)`, `[18, 22)` join up without gaps or overlaps, and the length of each is simply the difference between its ends.

```java run
public class Main {
    static String part(int hour) {
        if (hour < 0 || hour >= 24) {
            return "no such hour";
        }
        if (hour < 6) {
            return "night";
        }
        if (hour < 12) {
            return "morning";
        }
        if (hour < 18) {
            return "afternoon";
        }
        return "evening";
    }

    public static void main(String[] args) {
        System.out.println(part(-1));
        System.out.println(part(0));
        System.out.println(part(6));
        System.out.println(part(17));
        System.out.println(part(18));
        System.out.println(part(24));
    }
}
```
```output
no such hour
night
morning
afternoon
evening
no such hour
```

We tested precisely the boundaries: 0, 6, 17, 18, 24 and −1. A value from the middle of an interval, 14 for example, will almost never reveal a mistake, while a mixed-up `<` and `<=` shows only at the edge.

> [!NOTE]
> When you choose among many options by *one exact value* (a day of the week, a menu command, a response code), an `else if` chain becomes monotonous. For that there is `switch`, the subject of the next lesson.

:::quiz
A discount applies from the age of 60 inclusive, and the child fare up to 12, not including 12. Which condition describes everyone who pays the full price?
- [ ] `age > 12 && age < 60`
- [ ] `age >= 12 || age < 60`
- [ ] `age > 12 && age <= 60`
- [x] `age >= 12 && age < 60`
! Twelve-year-olds are no longer children, so 12 is in; sixty-year-olds already get the discount, so 60 is out. The option with `||` is true for any age: every number is either at least 12 or less than 60.
:::

:::exercise What kind of triangle
The method `kind` receives three sides and returns one of these:

- `impossible` if any side is not positive, or if one side is not less than the sum of the other two;
- `equilateral` if all the sides are equal;
- `isosceles` if any two are equal;
- `scalene` in all other cases.

The last call has sides of two billion each. Remember what happens to the sum of two such `int` values, and do not let it break the answer.

@hint Start with guard clauses: they weed out the impossible triangles, and only real ones will be left below.
@hint The sum of two `int` values can overflow. Convert to `long` before adding: `(long) a + b <= c`.
@hint Test for equilateral before isosceles, because it satisfies both conditions.

```java starter
public class Main {
    static String kind(int a, int b, int c) {
        // TODO: check whether the triangle exists
        if (a == b || b == c || a == c) {
            return "isosceles";
        }
        return "scalene";
    }

    public static void main(String[] args) {
        System.out.println(kind(3, 4, 5));
        System.out.println(kind(5, 5, 8));
        System.out.println(kind(1, 2, 3));
        System.out.println(kind(0, 4, 4));
        System.out.println(kind(7, 7, 7));
        System.out.println(kind(2_000_000_000, 2_000_000_000, 2_000_000_000));
    }
}
```
```java solution
public class Main {
    static String kind(int a, int b, int c) {
        if (a <= 0 || b <= 0 || c <= 0) {
            return "impossible";
        }
        boolean impossible = (long) a + b <= c
                || (long) a + c <= b
                || (long) b + c <= a;
        if (impossible) {
            return "impossible";
        }
        if (a == b && b == c) {
            return "equilateral";
        }
        if (a == b || b == c || a == c) {
            return "isosceles";
        }
        return "scalene";
    }

    public static void main(String[] args) {
        System.out.println(kind(3, 4, 5));
        System.out.println(kind(5, 5, 8));
        System.out.println(kind(1, 2, 3));
        System.out.println(kind(0, 4, 4));
        System.out.println(kind(7, 7, 7));
        System.out.println(kind(2_000_000_000, 2_000_000_000, 2_000_000_000));
    }
}
```
```output
scalene
isosceles
impossible
impossible
equilateral
equilateral
```
:::

## Summary

- The condition of an `if` is always a `boolean`; in an `else if` chain the first true one wins, so the order matters.
- Always use braces: they protect you from a stray semicolon, from a dangling `else` and from a line added later.
- An `else` belongs to the nearest `if`, whatever the indentation says.
- Guard clauses with an early `return` unfold a pyramid into a flat list.
- Split complex conditions into variables with telling names, and test the boundaries of ranges right at the boundaries.

When there are many branches and all of them depend on one value, `switch` takes over from `if`. In thirty years it has gone from a trap to one of the best tools in the language.
