# Comparison and logic

Here is a line from a program that checks whether a user is an adult. Some people do not give their age, and then the variable holds `null`:

```java
if (age != null && age >= 18) { ... }
```

Swap the two checks, `age >= 18 && age != null`, and the program starts crashing. A mathematician would shrug: "and" does not change when you reorder it. In Java it does, and that is not a flaw but a tool that half the defensive code in the world rests on. To use it consciously, let us start with something simpler: how to ask data a question at all.

## Six questions

Comparison operators give an answer of type `boolean`: `true` or `false`.

| Operator | Question | Applies to |
|---|---|---|
| `==` | equal? | numbers, `boolean`, references |
| `!=` | different? | numbers, `boolean`, references |
| `<` `<=` | less? at most? | numbers only (and `char`) |
| `>` `>=` | greater? at least? | numbers only (and `char`) |

The result of a comparison is an ordinary value. You can print it, keep it in a variable, pass it on. Beginners often think a comparison "lives" only inside an `if`, but it is an expression just like `2 + 2`.

```java run
int temperature = 38;
boolean fever = temperature > 37;
System.out.println(fever);
System.out.println(5 == 5.0);
System.out.println('a' < 'b');
System.out.println((0.1 + 0.2 == 0.3) + " for fractions");
```
```output
true
true
true
false for fractions
```

In `5 == 5.0` the operands have different types, so the `int` is first promoted to `double`, just as in arithmetic. And you already know everything about the last line: fractional results are not tested for exact equality.

One habit from maths lessons will not work in Java. The notation `0 < x < 10` does not compile:

```java compile-fail
int x = 5;
boolean digit = 0 < x < 10;
```

The `javac` message explains why: `bad operand types for binary operator '<'`, the first type is `boolean`, the second `int`. Comparisons go left to right, `0 < x` has already produced `true`, and asking whether `true` is less than ten makes no sense. In C this does compile, because logical values there are the numbers 0 and 1, and the program quietly computes nonsense. Java deliberately made `boolean` a separate type, to catch this before the program ever runs.

So the condition "between" has to be built out of two. That is what the logical operators are for.

## Truth tables

There are four logical operations you will need every day:

| `a` | `b` | `a && b` (and) | `a \|\| b` (or) | `a ^ b` (either-or) | `!a` (not) |
|---|---|---|---|---|---|
| `false` | `false` | `false` | `false` | `false` | `true` |
| `false` | `true` | `false` | `true` | `true` | `true` |
| `true` | `false` | `false` | `true` | `true` | `false` |
| `true` | `true` | `true` | `true` | `false` | `false` |

Take note of `||`. In everyday life "tea or coffee" hints that you will not be given both. Logical "or" is less stingy: one is enough, but two will do as well. If what you need is "one of the two but not both", there is `^`, exclusive or (XOR). For two `boolean` values it coincides with `!=`.

```java run
int x = 5;
System.out.println(0 < x && x < 10);
System.out.println(x < 0 || x > 3);

boolean email = true;
boolean phone = true;
System.out.println("at least one contact: " + (email || phone));
System.out.println("exactly one contact: " + (email ^ phone));
```
```output
true
true
at least one contact: true
exactly one contact: false
```

The precedence table from the previous lesson gives us two conveniences. Comparisons are stronger than logic, so `0 < x && x < 10` needs no parentheses. And `&&` is stronger than `||`, in the same way that multiplication is stronger than addition. The second one is better not tested on your colleagues' patience: in `a || b && c`, parentheses around `b && c` save the reader an unnecessary stop.

## Short-circuiting

Imagine a guard checking two conditions: "has a ticket" *and* "has a passport". If there is no ticket, the guard will not bother asking for the passport, because the answer is already known. The operators `&&` and `||` behave the same way. If the left operand has settled the answer, **the right one is not evaluated at all**. This is called **short-circuit evaluation**.

- `false && …` is always `false`, so the right side is skipped;
- `true || …` is always `true`, so the right side is skipped.

Java also has the "honest" versions, `&` and `|`. Applied to `boolean`, they give the same truth tables but always evaluate both sides. You see the difference only when there is a **side effect** on the right, that is, an action visible from outside: printing, changing a variable, throwing an exception.

```java run
public class Main {
    static boolean ask(String question, boolean answer) {
        System.out.println("  checking: " + question);
        return answer;
    }

    public static void main(String[] args) {
        System.out.println("&&");
        boolean a = ask("ticket", false) && ask("passport", true);
        System.out.println("&");
        boolean b = ask("ticket", false) & ask("passport", true);
        System.out.println("||");
        boolean c = ask("ticket", true) || ask("passport", true);
        System.out.println(a + " " + b + " " + c);
    }
}
```
```output
&&
  checking: ticket
&
  checking: ticket
  checking: passport
||
  checking: ticket
false false true
```

### Guard conditions

Now it is clear why the order matters. The check on the left can be a **guard** that bars the way to the one on the right when that one is dangerous:

```java run
Integer age = null;
System.out.println(age != null && age >= 18);

String name = "";
System.out.println(!name.isEmpty() && name.charAt(0) == 'A');

int people = 0;
System.out.println(people != 0 && 100 / people > 20);
```
```output
false
false
false
```

All three right-hand sides here are poisonous. Unboxing a `null` to compare it with a number, taking the first character of an empty string, dividing by zero: each would have ended the program with an exception. The left side says `false`, and it never comes to that. With `&` instead of `&&`, or with the operands swapped, everything blows up:

```java run jvm throws
int people = 0;
boolean generous = people != 0 & 100 / people > 20;
System.out.println(generous);
```
```output
Exception in thread "main" java.lang.ArithmeticException: / by zero
```

For `||` the guard is written the other way round: `age == null || age < 18`. If there is no age, the answer is already `true`, and the right side can put its feet up.

> [!DEEP]
> There is no "logical and" instruction in bytecode. For `a && b` the compiler generates conditional jumps: `ifeq` tests `a` and, if it finds zero, jumps straight to the end. In other words, `&&` is an `if` in disguise. `&`, by contrast, becomes a single `iand` instruction, the same one used for numbers: at JVM level a `boolean` on the stack is stored as the `int` 0 or 1.

:::quiz
The variable `count` is 0. What will it be after `boolean r = 3 > 5 && count++ == 0 || count++ == 0;`?
- [ ] 0
- [x] 1
- [ ] 2
- [ ] The code will not compile
! `&&` is stronger, so we have `(3 > 5 && count++ == 0) || count++ == 0`. `3 > 5` is false, so the first `count++` is skipped. The left side of `||` is false, so the right one has to be evaluated: the second `count++` runs. One increment in total.
:::

This example also yields a piece of advice: do not hide actions that must always happen to the right of `&&`. The line `if (isReady() && save())` saves the data only sometimes, and that is hard to spot at first glance. If you need to run every check and collect an overall result, compound assignment comes in handy: `ok &= checkName(); ok &= checkEmail();`. The `&=` operator always evaluates its right-hand side.

## De Morgan's laws

It is easy to negate a compound condition incorrectly. "Not (warm and sunny)": what is that? Many people will answer "not warm and not sunny", yet rain alone is enough to call off the walk. The correct answer is "not warm **or** not sunny". The rule is named after Augustus De Morgan, a nineteenth-century logician:

```text
!(a && b)   is the same as   !a || !b
!(a || b)   is the same as   !a && !b
```

The negation goes inside the parentheses, flips each operand and the operator along with them: "and" becomes "or", "or" becomes "and". There are only four combinations, so you need not take the law on trust; you can check it completely. The `row` method prints one line of the table:

```java run
public class Main {
    static void row(boolean a, boolean b) {
        boolean left = !(a && b);
        boolean right = !a || !b;
        System.out.println(a + " " + b + " -> " + left + " " + right);
    }

    public static void main(String[] args) {
        row(false, false);
        row(false, true);
        row(true, false);
        row(true, true);
    }
}
```
```output
false false -> true true
false true -> true true
true false -> true true
true true -> false false
```

In practice you need the law to simplify a negation. The condition `!(x < 0 || x > 100)` makes the brain do an extra turn. Move the `!` inside: `!(x < 0) && !(x > 100)`, and then `x >= 0 && x <= 100`. Now it reads like ordinary speech: from zero to a hundred.

> [!WARNING]
> Replacing `!(x < 0)` with `x >= 0` is fair for integers but not for fractions. If `x` is `NaN`, every one of these comparisons gives `false`, so `!(x < 0)` is `true` while `x >= 0` is `false`. A check of the form "reject if `x < 0`" will let `NaN` through, and "accept only if `x >= 0`" will not.

:::quiz
Which condition is equivalent to `!(loggedIn && !banned)`?
- [ ] `!loggedIn && banned`
- [ ] `!loggedIn || !banned`
- [ ] `loggedIn || banned`
- [x] `!loggedIn || banned`
! By De Morgan `&&` becomes `||` and each operand is negated: `!loggedIn` and `!!banned`, which is `banned`. The first option forgot to change the operator, and the second did not notice that `banned` was negated already.
:::

## Equality traps

### A single one instead of a double

In C the mistake `if (x = 5)` is the stuff of legend: instead of comparing, it assigns, and 5 counts as true. In Java this will not compile, because an `int` does not become a `boolean`. But a loophole remains if the variable itself is logical:

```java run
boolean admin = false;
if (admin = true) {
    System.out.println("Welcome, administrator!");
}
System.out.println(admin);
```
```output
Welcome, administrator!
true
```

The assignment returned `true`, and the condition held. The cure is simple: never compare with `true` and `false`. Write `if (admin)` and `if (!admin)`, and the typo will have nowhere to appear.

### `==` and objects

For primitives `==` compares values. For references it also compares values, but the value of a reference is an *address*, "where the arrow points". So the question `a == b` means "is this the same object?", not "are the contents the same?".

```java run
String a = "coffee";
String b = new String("coffee");
System.out.println(a == b);
System.out.println(a.equals(b));

Integer small1 = 100, small2 = 100;
Integer big1 = 1000, big2 = 1000;
System.out.println(small1 == small2);
System.out.println(big1 == big2);
System.out.println(big1.equals(big2));
```
```output
false
true
true
false
true
```

```text
a ──► ┌──────────┐      b ──► ┌──────────┐
      │ "coffee" │            │ "coffee" │
      └──────────┘            └──────────┘
a == b       the arrows lead to different places: false
a.equals(b)  the contents are the same: true
```

`Integer` is even more treacherous: the hundreds are "equal" and the thousands are not. When an `int` is boxed into an `Integer`, Java hands everyone the same ready-made objects for numbers from −128 to 127, and usually creates new ones for the rest. A test with small numbers will pass, and the program will break for the customer with order number one thousand. A rule you will hear more than once: **compare the contents of objects with `equals`**. The chapters on strings and on objects explain where these caches come from and how `equals` works.

> [!TIP]
> If a string may be `null` and you are comparing it with a constant, call the method on the constant: `"yes".equals(answer)`. When `answer` is `null`, you get an honest `false` instead of a `NullPointerException`. If `null` is possible on both sides, there is `Objects.equals(a, b)`.

:::quiz
A program receives the user's reply in `String answer`, which may be `null`. Which conditions check safely and correctly that "yes" was entered?
- [x] `"yes".equals(answer)`
- [ ] `answer.equals("yes") && answer != null`
- [x] `answer != null && answer.equals("yes")`
- [ ] `answer == "yes"`
! The first calls the method on a literal, which is certainly not `null`. In the third the guard stands in front. The second has the same check, but too late: `answer.equals` has already crashed. The fourth will not crash, but it compares addresses, and a string typed in by the user is a separate object.
:::

:::exercise Leap year
A year is a leap year if it is divisible by 4 but not by 100. The exception to the exception: years divisible by 400 are leap years after all. So 2000 was a leap year, and 1900 was not.

Complete the `isLeap` method as a single logical expression, without `if`. The program will print the result for four years.

@hint "Divisible by 4" is written as `year % 4 == 0`.
@hint The structure is: (divisible by 4 and not divisible by 100) or divisible by 400.

```java starter
public class Main {
    static boolean isLeap(int year) {
        return year % 4 == 0;   // TODO: take 100 and 400 into account
    }

    public static void main(String[] args) {
        System.out.println(2024 + " " + isLeap(2024));
        System.out.println(2023 + " " + isLeap(2023));
        System.out.println(1900 + " " + isLeap(1900));
        System.out.println(2000 + " " + isLeap(2000));
    }
}
```
```java solution
public class Main {
    static boolean isLeap(int year) {
        return (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
    }

    public static void main(String[] args) {
        System.out.println(2024 + " " + isLeap(2024));
        System.out.println(2023 + " " + isLeap(2023));
        System.out.println(1900 + " " + isLeap(1900));
        System.out.println(2000 + " " + isLeap(2000));
    }
}
```
```output
2024 true
2023 false
1900 false
2000 true
```
:::

## Summary

- A comparison is an expression of type `boolean`; the chain `0 < x < 10` has to be built from two with `&&`.
- `&&` and `||` do not evaluate the right-hand side if the answer is already known. That is why a check for `null` or zero belongs on the left.
- `&`, `|` and `^` on `boolean` always evaluate both sides.
- When negating a compound condition, flip both the operands and the operator: those are De Morgan's laws.
- For objects, `==` asks "the same one?", and `equals` asks "one just like it?".

A logical value can do more than steer a program: it can also choose between two values right in the middle of an expression. That is the job of the ternary operator, and it is hiding a few surprises.
