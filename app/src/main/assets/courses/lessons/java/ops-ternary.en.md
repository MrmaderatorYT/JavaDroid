# The ternary operator, all the way down

These two expressions differ only in the last operand, whose turn never comes. Yet they print different things:

```java run
Object a = true ? 1 : "two";
Object b = true ? 1 : 2.0;
System.out.println(a);
System.out.println(b);
```
```output
1
1.0
```

In both cases the condition is true, and in both the one is chosen. But in the second line the one somehow found out that somewhere nearby, in the branch that was *not* chosen, there was a fraction, and became a fraction itself. The ternary operator is considered a trifle you cover in five minutes. The syntax really is that simple. The rules for its type, however, are among the craftiest corners of the language, and they cause real crashes in real programs. Let us go all the way down.

## An expression, not a statement

Java has two different breeds of construct. A **statement** *does* something: an `if`, a loop, a variable declaration. An **expression** *means* something: it has a value and a type, so you can put it to the right of `=`, pass it to a method, glue it onto a string.

`if` is a statement. To choose one of two values with it, you have to take the long way round:

```java
String status;
if (score >= 60) {
    status = "passed";
} else {
    status = "resit";
}
```

Six lines that mention the word `status` three times, and the point is a single one: *the status is one thing or the other*. The conditional operator `? :` says exactly that. It is the only operator in Java with three operands, hence its nickname "ternary" (from the Latin for "threefold"):

```java run
int score = 73;
String status = score >= 60 ? "passed" : "resit";
System.out.println(status);

int files = 1;
System.out.println("Deleted " + files + (files == 1 ? " file" : " files"));
```
```output
passed
Deleted 1 file
```

It reads like a question: "is the score at least 60? then this, otherwise that". The first operand has to be a `boolean`. After that **exactly one** of the branches is evaluated and the other does not run at all, so `people != 0 ? total / people : 0` is safe: it never gets as far as dividing by zero.

Being an expression, it must have a value. The `println` method returns nothing, so you cannot choose between two calls to it:

```java compile-fail
int x = 5;
x > 0 ? System.out.println("plus") : System.out.println("minus");
```

`javac` will say `not a statement`: a ternary expression cannot stand on a line all by itself. The right way is to move the common part outside: `System.out.println(x > 0 ? "plus" : "minus")`.

### Parentheses around strings

`? :` has almost the lowest precedence of all; only assignments are weaker. That is convenient for the condition, since `score >= 60 ? …` needs no parentheses. Next to concatenation, though, it is a trap:

```java compile-fail
int files = 1;
System.out.println("Deleted: " + files == 1 ? "one" : "many");
```

Plus is stronger than `==`, so the compiler sees the string `"Deleted: 1"` being compared with the number 1 and refuses. Always put a ternary expression inside a concatenation in parentheses.

:::quiz
Why is `final int max = a > b ? a : b;` often better than the version with `if`/`else`?
- [ ] The ternary operator runs noticeably faster
- [ ] A `final` variable cannot be initialised through `if`/`else`
- [x] The value is computed by one expression on the spot, so the variable has it from the start and never changes again
- [ ] Both branches are evaluated in advance, and the processor picks the finished one
! The bytecode of both versions is practically the same: a conditional jump. You can initialise a `final` variable through `if`/`else` too, and the compiler will make sure each branch assigns it exactly once. The gain is that the reader sees one assignment instead of hunting for it through the branches. Only one branch is ever evaluated.
:::

## Chains and right associativity

What if there are more than two options? You can put another ternary expression in the "otherwise" branch. The operator is grouped **right to left**, so no parentheses are needed: `a ? x : b ? y : z` means `a ? x : (b ? y : z)`. That is exactly what you want from an "if, else if, else" chain.

```java run
int score = 81;
String grade = score >= 90 ? "excellent"
             : score >= 75 ? "good"
             : score >= 60 ? "satisfactory"
             :               "unsatisfactory";
System.out.println(grade);
```
```output
good
```

Laid out in columns, such a chain reads like a table: the condition on the left, the result on the right. The checks go from top to bottom, and the first true one wins.

And now the same level of nesting, but in the middle branch and on one line:

```java
String s = a > 0 ? b > 0 ? "both" : "only a" : b > 0 ? "only b" : "neither";
```

The compiler will understand it. A human has to count question marks with a finger. The rule most teams follow: nest only in the `:` branch, and only laid out in columns. Unfold everything else into an `if`.

## The type of the result: where the wonders begin

A variable has one type, known at compile time. So does a ternary expression. But the branches may have *different* types, and which one is chosen becomes clear only at run time. So the compiler has to find, in advance, one type that suits both. There are several rules, and they depend on what the branches contain.

### Rule one: numbers are promoted

If the branches have the same type, there is nothing to think about: that is the type of the expression. If both branches are numeric but different, the same numeric promotion applies as in `1 + 2.0`: both operands are brought to the wider type. For `int` and `double` that is `double`. The conversion is applied to the result whichever branch runs. So `true ? 1 : 2.0` has type `double`, and the chosen one becomes `1.0`. Half of the opening puzzle is solved.

In print it looks like a trifle. See what happens with large numbers:

```java run
long id = 9_007_199_254_740_993L;
boolean known = true;
System.out.println(known ? id : 0.0);
System.out.println(known ? id : 0L);
```
```output
9.007199254740992E15
9007199254740993
```

The order number lost its last unit only because someone wrote `0.0` in the other branch. The number 2⁵³ + 1 does not fit in a `double`, as you know from the lesson on IEEE 754.

### Rule two: char and constants

There is an exception for the narrow types. If one branch is a `char` (or `byte`, or `short`) and the other is an `int` **constant** that fits in that type, the result stays narrow. If it is a variable rather than a constant, the usual promotion to `int` applies:

```java run
char letter = 'Ж';
int zero = 0;
System.out.println(true ? letter : 0);
System.out.println(true ? letter : zero);
```
```output
Ж
1046
```

It is a zero in both places. But the compiler sees straight through a `0` in the code and knows it will fit in a `char`. `zero` is a variable that could in theory hold anything, so both branches become `int`, and instead of the letter you get its code. Had `zero` been declared as `final int zero = 0`, it would have been a constant, and the letter would have been printed again.

### Rule three: objects look for a common ancestor

When at least one branch cannot be reduced to a number, the compiler thinks in references. In `true ? 1 : "two"` the number is boxed into an `Integer` object, and the type of the expression becomes something that `Integer` and `String` have in common. The number keeps its nature, and `1` is printed. That is the other half of the puzzle.

Let us put everything in a table:

| Branches | Type of the expression |
|---|---|
| `int` and `int` | `int` |
| `int` and `double` | `double` |
| `char` and the constant `0` | `char` |
| `char` and an `int` variable | `int` |
| `Integer` and `Integer` | `Integer` |
| `Integer` and `int` | `int` |
| `int` and `String` | a common ancestor, branches as objects |

Take a good look at the last row but one. There is a crash hidden in it.

:::quiz
What does `System.out.println(false ? 'a' : 98);` print?
- [ ] `98`
- [ ] `a`
- [x] `b`
- [ ] The code will not compile: the branches have different types
! 98 is an `int` constant that fits in a `char`, so the exception applies and the whole expression is a `char`. The second branch is chosen, and the number 98 became the character with code 98, which is `b`.
:::

## A NullPointerException without a single dot

Here is some code that looks exemplary. There is a limit that may not have been set; if asked to, we take it, otherwise the default:

```java run jvm throws
public class Main {
    static Integer customLimit = null;

    public static void main(String[] args) {
        boolean custom = true;
        Integer limit = custom ? customLimit : 100;
        System.out.println(limit);
    }
}
```
```output
Exception in thread "main" java.lang.NullPointerException: Cannot invoke "java.lang.Integer.intValue()" because "Main.customLimit" is null
```

There is not one method call on that line. On the left is an `Integer`, which can be `null`; on the right the chosen value is an `Integer` that is `null`. Why not simply copy the reference?

Because one branch is an `Integer` and the other is the primitive `100`. By the rules, the type of the expression is `int`. The compiler adds **unboxing**, a call to `intValue()`, to the chosen branch, and then boxes the result back into an `Integer` for the variable:

```text
we write:    custom ? customLimit : 100
what runs:   Integer.valueOf(
                 custom ? customLimit.intValue() : 100)
                                     ▲
                          null.intValue() → exception
```

The `100` branch spoilt everything without even being chosen. The equivalent `if`/`else` would have worked perfectly, because there each assignment lives a life of its own. That is why mechanically replacing an `if` with a ternary operator sometimes breaks a program.

The cure depends on what you wanted. If `null` is meant to pass through, make both branches objects. If `null` means "take the default", test for exactly that:

```java run
Integer customLimit = null;
boolean custom = true;

Integer limit = custom ? customLimit : Integer.valueOf(100);
System.out.println(limit);

int effective = customLimit != null ? customLimit : 100;
System.out.println(effective);
```
```output
null
100
```

There is unboxing in the second case too, but the guard `!= null` stands in front, and the `customLimit` branch is chosen only when it holds a real number.

> [!WARNING]
> Wrapper types (`Integer`, `Double`, `Boolean`…) next to primitives in one ternary expression are a reason to stop and think. The same goes for the condition: if it is a `Boolean` and equals `null`, the exception will fly before a branch is even chosen.

## Initialising final variables

The most natural home for the ternary operator is a variable that gets its value once and for all. By declaring it `final` you promise the reader that nothing will change further down:

```java run
int hour = 21;
final boolean night = hour >= 21 || hour < 7;
final int brightness = night ? 20 : 80;
final String theme = night ? "dark" : "light";
System.out.println(theme + ", brightness " + brightness);
```
```output
dark, brightness 20
```

Notice that the condition has been moved into a variable with a name. When it occurs twice, or is more complex than a single comparison, a name explains more than any comment.

## The younger relative: the switch expression

Java 14 brought one more expression for choosing, `switch`. We will get to it in the next chapter; for now it is enough to be able to read one branch: `case 1 -> …` means "if `kind` is 1, the value is this", and `default` means "in all other cases". Let us put it side by side with the ternary:

```java run
int kind = 1;
Object a = kind == 1 ? 1 : 2.0;
Object b = switch (kind) {
    case 1 -> 1;
    default -> 2.0;
};
System.out.println(a);
System.out.println(b);
```
```output
1.0
1
```

The branches are the same, and the answers are different! When a `switch` expression is assigned to a variable, it does not bring its branches to one numeric type. Each branch is converted separately to the type of the variable on the left, here `Object`, so a one stays a one. The ternary operator's rules are older. They go back to the days before boxing existed, and changing them would have broken old programs.

Which one to use, and when? If you are comparing *one* variable with several exact values, `switch` reads better than a `? :` chain and can check that you have not forgotten anything. A chain is still the right choice where the conditions are of different kinds or involve ranges, as with the grades above.

## When not to

The ternary operator is good where there is one question and two short *values*. Everything else works against you:

- **The branches do something.** `ok ? count++ : errors++` hides a change of state inside an expression. Actions belong in an `if`.
- **The result is already a `boolean`.** `x > 5 ? true : false` is a long way of writing `x > 5`, and `x > 5 ? false : true` is `x <= 5` or `!(x > 5)`.
- **The expression does not fit on the screen.** If you had to scroll the line, the benefit of brevity is gone.
- **Nesting in the middle branch**, or more than two or three levels deep.

And do not hope for speed. The compiler turns both versions into the same conditional jumps, so choose by readability.

:::quiz
The variable `Double discount` is `null` and `boolean vip` is `true`. Which line ends in a `NullPointerException`?
- [ ] `Double d = vip ? discount : null;`
- [ ] `Object d = vip ? discount : "none";`
- [ ] `double d = discount != null ? discount : 0.0;`
- [x] `Double d = vip ? discount : 0.0;`
! In the last line the branches are `Double` and `double`, so the type becomes `double` and the chosen `null` has to be unboxed. In the first and second no branch is a primitive number paired with a `Double`, so the `null` is simply copied. In the third the guard keeps us away from the unboxing.
:::

:::exercise Endings for ordinals
English insists on 1st, 2nd, 3rd, 4th, but also 11th, 12th, 13th, and then 21st and 22nd again. The rule for a non-negative `n`:

- if the last digit is 1 and the last two are not 11, the ending is "st";
- likewise "nd" for a last digit of 2 unless the last two are 12, and "rd" for a last digit of 3 unless they are 13;
- otherwise it is "th".

Complete the `suffix` method so that it returns the right ending using one chain of ternary operators. The rest of the program is ready.

@hint The last digit is `n % 10`, the last two are `n % 100`. Keep them in variables with names.
@hint The second condition is `last == 2 && lastTwo != 12`, and the third is built the same way.

```java starter
public class Main {
    static String suffix(int n) {
        int last = n % 10;
        int lastTwo = n % 100;
        return last == 1 ? "st" : "th";   // TODO
    }

    public static void main(String[] args) {
        System.out.println(1 + suffix(1));
        System.out.println(3 + suffix(3));
        System.out.println(11 + suffix(11));
        System.out.println(13 + suffix(13));
        System.out.println(20 + suffix(20));
        System.out.println(101 + suffix(101));
        System.out.println(122 + suffix(122));
    }
}
```
```java solution
public class Main {
    static String suffix(int n) {
        int last = n % 10;
        int lastTwo = n % 100;
        return last == 1 && lastTwo != 11 ? "st"
             : last == 2 && lastTwo != 12 ? "nd"
             : last == 3 && lastTwo != 13 ? "rd"
             : "th";
    }

    public static void main(String[] args) {
        System.out.println(1 + suffix(1));
        System.out.println(3 + suffix(3));
        System.out.println(11 + suffix(11));
        System.out.println(13 + suffix(13));
        System.out.println(20 + suffix(20));
        System.out.println(101 + suffix(101));
        System.out.println(122 + suffix(122));
    }
}
```
```output
1st
3rd
11th
13th
20th
101st
122nd
```
:::

## Summary

- `condition ? yes : no` is an expression: it has a value and a type, and it evaluates exactly one branch.
- The operator is grouped from the right, so chains in the `:` branch work without parentheses. Lay them out in columns.
- Both branches together determine the type: numbers are promoted to the wider type, and an `Integer` next to an `int` is unboxed.
- Unboxing a chosen `null` gives a `NullPointerException`, even though an `if`/`else` in the same place would have worked.
- Use `? :` to choose a value, and `if` to choose an action.

So far we have looked at numbers as numbers. Next we go down one floor and work with individual bits.
