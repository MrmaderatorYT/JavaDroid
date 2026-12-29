# switch: from fall-through to expressions

A coffee machine has received drink code 1 and is supposed to make an espresso:

```java run
int code = 1;
switch (code) {
    case 1:
        System.out.println("espresso");
    case 2:
        System.out.println("cappuccino");
    case 3:
        System.out.println("cocoa");
}
```
```output
espresso
cappuccino
cocoa
```

The customer ordered one drink and got three in the same cup. The compiler is silent, because the program does exactly what is written. Java inherited this design flaw from C in 1995, and millions of programmers have paid for it with evenings in front of a monitor. In Java 14 `switch` finally got a second life. We will go through both eras: you will meet the old form in every other project, and you will write the new one yourself.

## The classic form

`switch` evaluates the value in parentheses once and **jumps** to the `case` label that equals it. The key word here is "jumps". A `case` is not a branch with a beginning and an end, only a mark showing where to enter. From there execution simply rolls downhill, taking no notice of the labels that follow. This is called **fall-through**.

To stop you need `break`: it takes you out of the `switch`. The label `default` catches everything for which no `case` was found.

```java run
int code = 2;
switch (code) {
    case 1:
        System.out.println("espresso");
        break;
    case 2:
        System.out.println("cappuccino");
        break;
    case 3:
        System.out.println("cocoa");
        break;
    default:
        System.out.println("no such drink");
}
```
```output
cappuccino
```

So why was fall-through invented at all? Sometimes it is useful: several labels in a row lead to the same code.

```java run
int month = 4;
int days;
switch (month) {
    case 4:
    case 6:
    case 9:
    case 11:
        days = 30;
        break;
    case 2:
        days = 28;
        break;
    default:
        days = 31;
}
System.out.println(days);
```
```output
30
```

Empty labels in a row read well and raise no questions. But when there is code between labels and no `break`, every reader will wonder whether it was intended or forgotten. If it really is intended, people leave a comment: `// falls through on purpose`.

One more quirk of the old form: the whole `switch` is a single scope. If you declare `int total` in `case 1`, you cannot declare another `total` in `case 2`; the compiler will say that the variable already exists. Extra braces around the code of a branch solve the problem.

:::quiz
`switch (n) { case 1: x += 1; case 2: x += 10; break; default: x += 100; }`. By how much will `x` increase for `n = 1`?
- [ ] By 1
- [x] By 11
- [ ] By 111
- [ ] By 101
! We enter at `case 1` and add 1; there is no `break`, so we fall through into `case 2` and add 10. There the `break` stops us, and `default` is never reached.
:::

## Arrows: one branch, no surprises

Since Java 14 you can put an arrow after the label. Then only what is to the right of it runs: one expression, one block in braces, or a `throw`. There is nowhere to fall through to, `break` is not needed, and several values are separated by commas:

```java run
int day = 6;
switch (day) {
    case 1, 2, 3, 4, 5 -> System.out.println("working day");
    case 6, 7 -> {
        System.out.println("weekend");
        System.out.println("turn off the alarm");
    }
    default -> System.out.println("there is no such day");
}
```
```output
weekend
turn off the alarm
```

Each block has its own scope, so the problem with shared names is gone too. You cannot mix the two forms in one `switch`; `javac` will say `different case kinds used in the switch`.

## A switch that has a value

Remember the lesson on the ternary operator and the difference between a statement and an expression. The example with the days of the month suffers from the same illness: the variable `days` is declared empty and assigned in three places. Let the `switch` itself *be* the value:

```java run
int year = 2024;
int month = 2;
boolean leap = (year % 4 == 0 && year % 100 != 0)
        || year % 400 == 0;

int days = switch (month) {
    case 4, 6, 9, 11 -> 30;
    case 2 -> leap ? 29 : 28;
    case 1, 3, 5, 7, 8, 10, 12 -> 31;
    default -> 0;
};
System.out.println(days);
```
```output
29
```

Notice the semicolon after the last brace: it ends the assignment statement, not the `switch` itself.

If a branch needs several steps to work out its value, use a block, and hand the result over with the word `yield`. Why not `return`? Because `return` ends the whole *method*, and confusing the two would be dangerous.

```java run
String command = "square";
int input = 7;

int result = switch (command) {
    case "double" -> input * 2;
    case "square" -> {
        int square = input * input;
        System.out.println("computing " + input + " by " + input);
        yield square;
    }
    default -> input;
};
System.out.println(result);
```
```output
computing 7 by 7
49
```

> [!NOTE]
> `yield` works in the old form with colons as well: `case 1: yield 10;`. It is rare, but if you see it, you will know that this is a `switch` expression written the old way.

### Exhaustiveness

An expression must always have a value. What if no `case` matched? For a statement that is no disaster, simply nothing happens. For an expression it is a hole, so the compiler demands that **all** possible values be covered:

```java compile-fail
int stars = 3;
String text = switch (stars) {
    case 1 -> "bad";
    case 2 -> "so-so";
    case 3 -> "wonderful";
};
```

`the switch expression does not cover all possible input values`. You cannot list all four billion values of an `int`, so a `default` is needed. But there are types with a finite set of values, and that is where exhaustiveness blossoms. An **enum** is a type whose values are all listed by name. The chapter on enums is still ahead; here it is enough to see the idea:

```java run
public class Main {
    enum Light { RED, YELLOW, GREEN }

    static String advice(Light light) {
        return switch (light) {
            case RED -> "stop";
            case YELLOW -> "get ready";
            case GREEN -> "go";
        };
    }

    public static void main(String[] args) {
        System.out.println(advice(Light.RED));
        System.out.println(advice(Light.GREEN));
    }
}
```
```output
stop
go
```

There is no `default` here, and that is a deliberate decision. Imagine that a year from now someone adds a fourth signal. Without `default`, every such `switch` expression in the project will stop compiling and will itself show where a branch has to be added. With `default -> "go"` the program would silently drive off at an unknown signal. When you can list all the values, do not hide behind `default`: the compiler will become your assistant.

And what if the enum was changed and recompiled, while the code with the `switch` expression stayed an old `.class` file? Then an unknown value really can turn up at run time. For that case the compiler itself adds a hidden branch that throws an exception.

:::quiz
Why is it better to do without `default` in a `switch` expression over an enum when all the constants are listed?
- [ ] With `default` the code will not compile
- [ ] `default` slows down the choice of branch
- [x] When a new constant appears, the compiler will point at every incomplete `switch` expression
- [ ] Without `default` the expression returns `null` for unknown values
! `default` is allowed and does no harm to speed, but it silently accepts any future constant. Without it, the mistake comes to light at compile time and not in front of a user. `null` is never returned of its own accord.
:::

## What you can put in the parentheses

For a long time the list was short: `byte`, `short`, `char`, `int`, their wrappers and enums. Java 7 added `String`. What is missing is `long`, `double` and `boolean`: exact comparison of fractions is a bad idea, as you remember, and for a `boolean` an `if` is enough.

A `case` label must be a **constant known at compile time**: a literal, a `static final` or `final` variable with a constant value, or a name from an enum. Two identical labels are forbidden: `duplicate case label`.

### Strings on the inside

A processor cannot jump by a string. So the compiler does it in two steps: it computes the string's `hashCode()`, a fingerprint in the form of a number, jumps by that, and then checks `equals`. The second step is unavoidable, because different strings may have the same hash:

```java run
System.out.println("Aa".hashCode() + " " + "BB".hashCode());

String key = "BB";
switch (key) {
    case "Aa" -> System.out.println("first");
    case "BB" -> System.out.println("second");
    default -> System.out.println("neither");
}
```
```output
2112 2112
second
```

It is the contents that are compared, not the address, so `switch` works correctly with strings typed in by the user. Letter case does matter, though: `"bb"` will go to `default`.

### What about null?

You cannot compute the `hashCode()` of `null`, so a `switch` over `null` throws a `NullPointerException`, even when there is a `default`:

```java run jvm throws
String command = null;
switch (command) {
    case "start" -> System.out.println("off we go");
    default -> System.out.println("unknown command");
}
```
```output any
Exception in thread "main" java.lang.NullPointerException: Cannot invoke "String.hashCode()" because "<local2>" is null
```

Since Java 21 you can name `null` explicitly, and then there is no exception:

```java run jvm
String command = null;
String reply = switch (command) {
    case "start" -> "off we go";
    case null -> "there was no command";
    default -> "unknown command";
};
System.out.println(reply);
```
```output
there was no command
```

An old `switch` without `case null` behaves as before, so as not to break old programs. Java 21 went further and taught `switch` to recognise *types* and take records apart, but that is a big topic with a chapter of its own, on pattern matching.

> [!WARNING]
> Old code with colons is easy to break by inserting a new branch in the middle and forgetting the `break`. If you have to edit such a `switch`, convert it to the arrow form first. Many desktop IDEs do that automatically. After that there will be nowhere to fall through to.

## How the JVM picks a branch

A chain of a hundred `else if` checks its conditions one after another: to reach the last, it has to make a hundred comparisons. `switch` can do better, and bytecode has no fewer than two special instructions for it.

If the labels are close together, for example 1, 2, 3 and 5, the compiler chooses `tableswitch`. It is a table of addresses in which the row number is found by subtraction, so the choice costs the same for three branches as for three hundred:

```text
tableswitch 1..5             lookupswitch
┌─────┬──────────┐           ┌────────┬──────────┐
│  1  │ branch A │           │      1 │ branch A │
│  2  │ branch B │           │   1000 │ branch B │
│  3  │ branch C │           │ 100000 │ branch C │
│  4  │ default  │           └────────┴──────────┘
│  5  │ branch D │           the labels are sorted,
└─────┴──────────┘           we search among them
address = table[n - 1]
```

The hole at position 4 is filled with the address of `default`. But if the labels were 1, 1000 and 100,000, the table would have a hundred thousand rows for the sake of three branches. In that case `lookupswitch` is chosen: only the labels that exist, sorted in ascending order so that they can be searched with a binary search. The compiler decides which instruction to use, weighing the size of the table against the number of comparisons.

> [!DEEP]
> Both instructions are only a statement of intent. When the JIT compiler translates bytecode into machine code, it may turn them into a tree of comparisons, and test the most frequent branches first if it has seen execution statistics. On Android the same role is played by the `packed-switch` and `sparse-switch` instructions of the DEX format. So do not choose label numbers "to make it faster"; choose them to make it clear.

## if or switch

The rule is simple. `switch` answers the question "*which* value from a known set is this?". `if` answers any question: ranges, several variables, method calls. If you are writing `else if (x == …)` for the third time in a row with the same variable, it is time for a `switch`. If you want to check a range inside a `case`, it is time to go back to `if`.

:::quiz
For which task is a `switch` on a code (without pattern matching) the worst fit?
- [ ] Choosing a text by the number of the month
- [ ] Performing an action by the name of a command
- [ ] Determining a colour by an enum constant
- [x] Determining a tariff by the weight of a parcel: up to 1 kg, up to 5 kg, up to 30 kg
! Weight means ranges, and fractional ones at that: you cannot list all the values as labels, and `double` is not allowed in a `switch`. The others choose from a small set of exact values, which is what `switch` was made for.
:::

:::exercise A calculator in one expression
The method `calculate` receives two integers and an operator sign and returns a string with the answer. Write it as a single `switch` expression with arrows:

- `+`, `-` and `*` return the result as a string;
- `/` returns the quotient, or, if `b` is 0, the text `cannot divide by zero`;
- both `x` and `*` mean multiplication;
- for any other sign return `unknown operation` and the sign itself, separated by a space.

@hint A number becomes a string if you glue an empty string onto it: `"" + (a + b)`. The parentheses are essential here.
@hint Two labels are separated by a comma: `case '*', 'x' -> …`.
@hint For division, a ternary operator or a block with `yield` is convenient.

```java starter
public class Main {
    static String calculate(int a, char operation, int b) {
        return switch (operation) {
            case '+' -> "" + (a + b);
            // TODO: the other operations
            default -> "?";
        };
    }

    public static void main(String[] args) {
        System.out.println(calculate(12, '+', 30));
        System.out.println(calculate(12, '-', 30));
        System.out.println(calculate(12, 'x', 3));
        System.out.println(calculate(12, '*', 4));
        System.out.println(calculate(12, '/', 5));
        System.out.println(calculate(12, '/', 0));
        System.out.println(calculate(12, '^', 2));
    }
}
```
```java solution
public class Main {
    static String calculate(int a, char operation, int b) {
        return switch (operation) {
            case '+' -> "" + (a + b);
            case '-' -> "" + (a - b);
            case '*', 'x' -> "" + (a * b);
            case '/' -> {
                if (b == 0) {
                    yield "cannot divide by zero";
                }
                yield "" + a / b;
            }
            default -> "unknown operation " + operation;
        };
    }

    public static void main(String[] args) {
        System.out.println(calculate(12, '+', 30));
        System.out.println(calculate(12, '-', 30));
        System.out.println(calculate(12, 'x', 3));
        System.out.println(calculate(12, '*', 4));
        System.out.println(calculate(12, '/', 5));
        System.out.println(calculate(12, '/', 0));
        System.out.println(calculate(12, '^', 2));
    }
}
```
```output
42
-18
36
48
2
cannot divide by zero
unknown operation ^
```
:::

## Summary

- In the classic form `case` is only an entry point; without `break`, execution falls through into the following branches.
- The arrow form runs exactly one branch, allows several labels separated by commas and needs no `break`.
- A `switch` can be an expression: a branch's value stands after the arrow or is handed over with `yield`, and all cases must be covered.
- For enums, do not write `default` if you have listed everything: a new constant will then show up at compile time.
- `null` in a `switch` gives a `NullPointerException` unless there is a `case null` (Java 21).

The program can now choose. What remains is to teach it to repeat itself without getting tired: loops are next.
