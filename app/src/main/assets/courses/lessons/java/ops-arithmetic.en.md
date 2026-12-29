# Arithmetic, precedence and evaluation order

What is `i` after these two lines? Answer for yourself first, then run them.

```java run
int i = 5;
i = i++;
System.out.println(i);
```
```output
5
```

Not six. It is as if the increment never happened, even though `++` is right there in black and white. This is a favourite interview question, and people usually memorise the answer like a magic trick. We will take it apart so that nothing needs memorising. For that you have to know *what* is grouped with what, *when* each piece of an expression is evaluated, and *what* each operator returns. Those are three separate questions, and most confusion about arithmetic comes from mixing them up.

## Five operators and one sly remainder

There are five arithmetic operators: `+`, `-`, `*`, `/` and `%` (the remainder of a division). The first three behave the way school taught you, as long as you remember about overflow. But `/` changes its character with the types of its operands: between two integers it throws the fractional part away, while a single `double` among them is enough to make the division fractional.

```java run
System.out.println(7 / 2);
System.out.println(7 / 2.0);
System.out.println(1 / 2 * 10.0);
System.out.println(10.0 * 1 / 2);
System.out.println(7 % 2);
System.out.println(7.5 % 2);
```
```output
3
3.5
0.0
5.0
1
1.5
```

Mathematically the third and fourth lines are the same, yet the results differ. In the third, two `int` values were divided first, giving zero, and there was nothing left to multiply. In the fourth, `10.0 * 1` ran first, its result became a `double`, and everything after that was fractional. The important point is that the type is decided for *each operation separately*: Java does not look ahead and think "this will end up as a fraction, so I had better divide more precisely".

As for the remainder, here is why it is sly: it takes its sign from the *dividend*, so `-7 % 2` is −1, not 1. We covered that, along with `Math.floorMod`, in the lesson on integers. `%` works with fractions too: 7.5 is three whole twos with 1.5 left over.

Together, `/` and `%` make a very useful pair: the quotient says how many full portions fitted, and the remainder says how much did not. That is how seconds turn into hours and minutes:

```java run
int total = 10_000;                 // seconds
int hours = total / 3600;
int minutes = total % 3600 / 60;
int seconds = total % 60;
System.out.println(hours + " h " + minutes + " min " + seconds + " s");

int items = 41;
int perPage = 10;
System.out.println(items / perPage);                  // too few
System.out.println((items + perPage - 1) / perPage);  // pages needed
```
```output
2 h 46 min 40 s
4
5
```

The last line shows a trick you will meet again and again. Integer division always drops the tail, but 41 items need 5 pages, not 4. By adding `perPage - 1` to the dividend we lift any incomplete portion up to a full one and leave a full one alone. For positive numbers this is division that rounds up.

## Division by zero: two philosophies

Mathematics says you cannot divide by zero. Java has to do something when it happens anyway, and it does different things for different types.

```java run
System.out.println(5.0 / 0);
System.out.println(-5.0 / 0);
System.out.println(0.0 / 0);
System.out.println(5.0 % 0);
```
```output
Infinity
-Infinity
NaN
NaN
```

Fractions follow IEEE 754, which has special values for exactly these cases. The program moves on, carrying an infinity or a `NaN` in its result. Integers have no such luxury: all 2³² bit patterns of an `int` are already taken by ordinary numbers, and there is simply nothing left to mean "something is wrong here". All that remains is to stop:

```java run jvm throws
int apples = 5;
int people = 0;
System.out.println("Sharing out the apples...");
System.out.println(apples / people);
```
```output
Sharing out the apples...
Exception in thread "main" java.lang.ArithmeticException: / by zero
```

The `ArithmeticException` is thrown at run time, and `5 % 0` behaves the same way. Even for a literal `5 / 0` the compiler will at most warn you: the expression is allowed, it is just guaranteed to end in an exception. You will learn how to catch exceptions in a chapter of their own. For now, remember the trap: if at least one operand *of the division itself* is a `double`, dividing by zero will not stop the program but quietly spoil the result. `10.0 + 5 / 0`, on the other hand, will crash, because there it was two `int` values being divided.

## Precedence: what is grouped with what

In the expression `2 + 3 * 4` multiplication is "stronger" than addition. This is **precedence**. Here is the whole ladder of operators, from the strongest to the weakest:

| Operators | Associativity |
|---|---|
| `x++` `x--` (postfix) | none |
| `++x` `--x` `+x` `-x` `~` `!` `(type) x` | right to left |
| `*` `/` `%` | left to right |
| `+` `-` | left to right |
| `<<` `>>` `>>>` | left to right |
| `<` `<=` `>` `>=` `instanceof` | left to right |
| `==` `!=` | left to right |
| `&` | left to right |
| `^` | left to right |
| `\|` | left to right |
| `&&` | left to right |
| `\|\|` | left to right |
| `? :` | right to left |
| `=` `+=` `-=` `*=` and the rest | right to left |

We will go through half of these operators in the coming lessons, and there is no need to learn the table by heart. What is worth remembering is its skeleton: unary operators first, then multiplication, addition, comparison and logic, with assignment last. Thanks to that, everyday code such as `inRange = a + 1 < b * 2` reads fine without parentheses.

**Associativity** settles the argument between operators of *equal* strength. `100 / 10 / 2` is `(100 / 10) / 2`, that is 5, not 20. Assignment is grouped from the right, so the chain `a = b = 7` means `a = (b = 7)`: in Java an assignment is an expression too, and its value is whatever was stored.

```java run
System.out.println(100 / 10 / 2);
System.out.println(20 - 5 - 3);

int a, b;
a = b = 7;
System.out.println(a + " " + b);

System.out.println((int) 3.7 * 2);
System.out.println((int) (3.7 * 2));
```
```output
5
12
7 7
6
7
```

The last two lines are a common reason for pennies going missing. A cast is one of the unary operators, so it is stronger than multiplication and grabs only the nearest operand. If you want to cast the result, add parentheses.

> [!TIP]
> Parentheses cost nothing: they do not exist in bytecode at all. If you paused for a second to wonder whether they are needed, the next reader will pause too. Put them in.

:::quiz
What is the value of `1 + 2 / 4 * 4.0`?
- [ ] 3.0
- [x] 1.0
- [ ] 1
- [ ] 1.5
! Division and multiplication have equal precedence and go left to right. First comes `2 / 4`, both operands are `int`, so 0. Then `0 * 4.0` gives `0.0`, and the sum becomes `1.0`. You would get 3.0 if `2 / 4` were a fractional division.
:::

## Evaluation order: when it happens

Now for a subtlety that trips up even experienced people. Precedence says how to *group* an expression, in other words where the invisible parentheses go. It says nothing about the *order* in which the operands' values are found out. In `a() + b() * c()` the multiplication is performed before the addition, yet `a()` is still the first to be called.

Let us check. The `show` method below prints its argument and hands it back. Methods are still ahead of us, so for now think of it as a labelled piece of code that runs wherever its name is written.

```java run
public class Main {
    static int show(int value) {
        System.out.println("taking " + value);
        return value;
    }

    public static void main(String[] args) {
        int result = show(1) + show(2) * show(3);
        System.out.println("total " + result);
    }
}
```
```output
taking 1
taking 2
taking 3
total 7
```

Java guarantees that **operands are evaluated left to right**, and that the left operand is fully evaluated before the right one starts. (The operators `&&`, `||` and `? :` sometimes skip some of their operands altogether, but they too move from left to right. The next two lessons are about them.) An expression tree lets you see both rules at once:

```text
          +                 precedence shapes the tree
        /   \
  show(1)    *              the walk goes left to right:
           /   \            show(1), show(2), show(3),
     show(2)    show(3)     then *, then +
```

Why guarantee such a thing? In C and C++ the order in which the terms of a sum are evaluated is deliberately left unspecified, to give the compiler more room to optimise. Anyone who has moved a C program between compilers knows the consequence: `f() + g()` may call the functions in either order, and in C the expression `i = i++` is outright **undefined behaviour**, where formally any result is allowed. Java's creators promised that a program would work the same everywhere, so they gave that freedom up.

The value of an operand is fixed at the moment its turn comes. A later change to the variable no longer affects it:

```java run
int x = 2;
int sum = x + (x = 10) * x;
System.out.println(sum);

int n = 9;
n += (n = 3);
System.out.println(n);
```
```output
102
12
```

In the first example the left `x` is read while it still holds 2. Then `(x = 10)` stores 10 and returns 10, and the last `x` is already read as 10: 2 + 10 · 10. In the second, `n += …` first remembers the 9, then evaluates the right-hand side and adds 9 + 3. You should not write real code like this, but you should be able to read it: the logic is exactly the same as in the puzzle at the start of the lesson.

## Increment: a value and a side effect

The operators `++` and `--` do two things at once: they change a variable and they have a value. The two forms differ in that value:

- `++i` (prefix) increments and returns the **new** value;
- `i++` (postfix) increments and returns the **old** one.

```java run
int i = 5;
System.out.println(i++);
System.out.println(i);
System.out.println(++i);

int k = 1;
int r = k++ + ++k;
System.out.println(r + " " + k);
```
```output
5
6
7
4 3
```

In the last expression the left side is 1 (and `k` becomes 2); on the right `k` first becomes 3 and then returns 3. Together that makes 4.

Now back to `i = i++`. Recall that the JVM is a stack machine: to compute something, it puts values on the **operand stack**. Here is the bytecode of those two lines, obtained with `javap -c`:

```text
bytecode         stack    i      what happened
────────────────────────────────────────────────────
iconst_5         [5]      ?      literal 5 on the stack
istore_1         []       5      i = 5
iload_1          [5]      5      value of i++: the old i
iinc 1, 1        [5]      6      i incremented in place
istore_1         []       5      assignment from stack
```

The increment did happen! For a moment the variable really was six. But what stands to the right of `=` is the *value of the expression* `i++`, and that is the old one, the five waiting patiently on the stack. The assignment ran last and wiped out the six. Had we written `i = ++i`, the `iload` and `iinc` instructions would have swapped places and the result would be 6. The right way, of course, is simply `i++;` on a line of its own.

> [!DEEP]
> The `iinc` instruction changes a local variable directly, bypassing the stack. It exists only for local `int` variables. For an object's field or an array element, `count++` unfolds into three separate actions: read, add, write. In the chapter on multithreading you will see two threads wedge themselves between those actions, and the counter lose increments.

:::quiz
What does this code print: `int a = 3; int b = a++ * 2 + a; System.out.println(b);`?
- [ ] 9
- [ ] 11
- [x] 10
- [ ] 12
! On the left `a++` gives the old value 3, and `a` itself becomes 4. So 3 · 2 + 4 = 10. The answer 9 ignores the increment, which has already happened by the time the second `a` is read, and 12 confuses `a++` with `++a`.
:::

## Compound assignment and its secret cast

People read `x += 5` as shorthand for `x = x + 5`. Almost. The language specification is more precise: `E1 op= E2` means `E1 = (T) ((E1) op (E2))`, where `T` is the type of the variable on the left and `E1` is evaluated only once. Both pairs of parentheses matter here.

```java run
byte level = 100;
level += 100;                    // level = level + 100 won't compile
System.out.println(level);

int price = 10;
price *= 1.55;
System.out.println(price);

int stock = 20;
stock -= 5 - 3;                  // 20 - (5 - 3)
System.out.println(stock);
```
```output
-56
15
18
```

The cast `(T)` explains the first two results. The sum of 200 does not fit in a `byte` and turns into −56, and 15.5 loses its fractional part. The compiler would have stopped `level = level + 100` with the words `possible lossy conversion from int to byte`, while `+=` silently agrees. The right-hand side is always taken as if in parentheses, so `stock -= 5 - 3` subtracts 2.

## The plus that glues

`+` has a second job: if at least one operand is a string, the operator converts the other one to text and glues them together. Precedence and the left-to-right order stay the same, so the mode switches on in the middle of an expression, as soon as the first string turns up:

```java run
System.out.println(1 + 2 + " UAH");
System.out.println("Total: " + 1 + 2);
System.out.println("Total: " + (1 + 2));
System.out.println('a' + 'b' + "!");
System.out.println("" + 'a' + 'b' + "!");
String name = null;
System.out.println("Hello, " + name);
```
```output
3 UAH
Total: 12
Total: 3
195!
ab!
Hello, null
```

The second line reads as `("Total: " + 1) + 2`: first came the string `"Total: 1"`, and the two was glued onto it as a digit. In the fourth line two `char` values were added, and those are the numbers 97 and 98. And look at the last one: when concatenated, `null` causes no error but becomes the word `null`. That is where letters beginning "Dear null" come from.

> [!WARNING]
> Subtraction has no such mode: `"Total: " + 5 - 2` will not compile, because you cannot subtract a number from a string. Always put arithmetic inside a concatenation in parentheses.

:::quiz
What is the result of `2 + 3 + "=" + 2 + 3`?
- [x] `5=23`
- [ ] `23=23`
- [ ] `5=5`
- [ ] `23=5`
! Until a string turns up, `2 + 3` is ordinary addition, 5. After that there is always a string on the left, so the 2 and the 3 are glued on one at a time. To get `5=5`, put the second sum in parentheses.
:::

:::exercise Change in coins
A till holds coins of 10, 5, 2 and 1 hryvnia. Give out `change` in the smallest number of coins: first as many tens as possible, then from what is left as many fives as possible, and so on.

Print four lines in the format `denomination: count`, and a fifth, `total: number of coins`. For 48 hryvnias the first line must be `10: 4`. You need no conditions or loops, `/` and `%` are enough.

@hint The number of tens is `change / 10`, and what is not yet covered is `change % 10`.
@hint It is handy to shrink the rest in place: `change %= 10;`, and then carry on with the new `change`.

```java starter
public class Main {
    public static void main(String[] args) {
        int change = 48;
        int tens = 0;    // TODO
        int fives = 0;   // TODO
        int twos = 0;    // TODO
        int ones = 0;    // TODO

        System.out.println("10: " + tens);
        System.out.println("5: " + fives);
        System.out.println("2: " + twos);
        System.out.println("1: " + ones);
        System.out.println("total: " + tens + fives + twos + ones);
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        int change = 48;
        int tens = change / 10;
        change %= 10;
        int fives = change / 5;
        change %= 5;
        int twos = change / 2;
        int ones = change % 2;

        System.out.println("10: " + tens);
        System.out.println("5: " + fives);
        System.out.println("2: " + twos);
        System.out.println("1: " + ones);
        System.out.println("total: " + (tens + fives + twos + ones));
    }
}
```
```output
10: 4
5: 1
2: 1
1: 1
total: 7
```
:::

If your last line came out as `4111`, you have found the trap that was planted in the starter code on purpose.

## Summary

- The type of each operation is decided by its own two operands alone: `1 / 2 * 10.0` is zero.
- Integer division by zero throws an `ArithmeticException`; fractional division gives `Infinity` or `NaN` and moves on.
- Precedence and associativity place the invisible parentheses, while operands are always evaluated left to right.
- `i++` returns the old value, `++i` the new one; `i = i++` wipes out its own increment.
- `x op= y` contains a hidden cast to the type of `x`, and `+` next to a string glues instead of adding.

We have learnt to compute numbers, and now we will learn to ask them questions: next come comparison and logic, where the left-to-right order matters even more.
