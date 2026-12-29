# Variables: declaration, scope, final and var

Let us try to swap the contents of two variables. Two lines should be enough, it seems:

```java run
int a = 10;
int b = 20;
a = b;
b = a;
System.out.println(a + " " + b);
```
```output
20 20
```

The ten has vanished. If `=` were the equality you know from maths lessons, `a = b` and `b = a` would mean the same thing, and the code would make no sense at all. But in Java `=` is an **action**: evaluate the right-hand side and put the result into the cell on the left. Whatever was in the cell before is overwritten. After the third line both variables hold 20, and there is nowhere left to get the ten from.

It all comes down to what a variable really is. That is where we begin, and we will rescue the lost ten at the end of the lesson.

## A box with a label

A **variable** is a place in memory that has a name, a type and a current value.

```java
int age = 25;
```

Two events happened here, just written together. The **declaration** `int age` sets aside a place and gives it a name. The **initialisation** `= 25` puts the first value there. They can be separated:

```java run
int age;
age = 25;
age = age + 1;
System.out.println(age);
```
```output
26
```

The line `age = age + 1` says a final goodbye to mathematics. Read it from right to left: take what is in `age` now, add one, put it back.

The type `int` in front of the name is a promise to the compiler: only integers will live here. It gives us two things. First, it is known how much memory to set aside: an `int` takes 32 bits. Second, it is known how to read those bits. Bits by themselves mean nothing. The same combination of zeros and ones may be an integer, a fraction or a character, and only the type says which. The type is attached to the variable for good: `age = "twenty-five"` will never compile, anywhere.

### Eight primitive types

Java's simplest types are called **primitive**. There are exactly eight, and you cannot add your own:

| Type | Bits | What it stores | Example |
|---|---|---|---|
| `byte` | 8 | a small integer | `(byte) 100` |
| `short` | 16 | an integer up to 32,767 | `(short) 1000` |
| `int` | 32 | an integer, the usual choice | `42` |
| `long` | 64 | a large integer | `42L` |
| `float` | 32 | a fraction, low precision | `1.5f` |
| `double` | 64 | a fraction, the usual choice | `1.5` |
| `char` | 16 | a unit of UTF-16 text | `'A'` |
| `boolean` | not specified | `true` or `false` | `true` |

The lessons of this chapter cover them all in detail. For now remember the four workhorses: `int`, `double`, `boolean` and the non-primitive `String` for text.

## A cell without a value

What is in a variable if you have put nothing there? In C the answer is: whatever the previous owner left in that place in memory. Random garbage, different every time. Java does not allow this:

```java compile-fail
int score;
System.out.println(score);
```

The message: `variable score might not have been initialized`. Note the word *might*. The compiler does not run the program. It traces every path the program could take and demands that on *every* path the variable receives a value before it is read. This rule is called **definite assignment**.

```java run
int temperature = -3;
String advice;

if (temperature < 0) {
    advice = "Wear a hat";
} else {
    advice = "No hat needed";
}
System.out.println(advice);
```
```output
Wear a hat
```

There are two paths, and `advice` is filled in on both. Remove the `else` branch and the compiler protests: in warm weather the variable would stay empty. The fact that the temperature here is negative will not persuade it, because it does not keep track of the values of variables.

> [!TIP]
> When the compiler complains about an uninitialised variable, it is tempting to write `= 0` or `= null` just to make it go away. Stop for a moment. Often it has found a real hole, a case you forgot about. A zero will not patch it, only hide it.

## Where a variable is visible

A variable lives from the point of its declaration to the closing brace of the `{ }` block in which it was declared. That stretch is called its **scope**.

```text
{
    int total = 0;                   ┐
    for (int i = 1; i <= 3; i++) {   │ ┐
        int square = i * i;          │ │ ┐
        total = total + square;      │ │ │
    }                                │ ┘ ┘
    System.out.println(total);       │
}                                    ┘
                                     1 2 3
 1 = total,  2 = i,  3 = square
```

The outer block does not see the inner variables, while the inner block sees the outer ones. An attempt to step outside ends in an error:

```java compile-fail
for (int i = 1; i <= 3; i++) {
    int square = i * i;
}
System.out.println(square);
```

The compiler says `cannot find symbol`, as if the variable had never existed. For this part of the program that is exactly the case.

The restriction seems inconvenient while a program is small. In a large one it is a lifesaver. If a variable is visible in five lines, then only those five lines could have spoiled it. So declare variables **as late as possible and in the narrowest block possible**, not all in a bunch at the start of the method.

There is one more rule: inside a method you cannot give a variable the same name as a local variable that is already visible. In many languages the inner one would simply shadow the outer; Java considers this a trap and forbids it: `variable x is already defined`. In two neighbouring blocks, however, identical names are allowed, because they never meet.

:::quiz
Does the code `int n = 1; { int m = n + 1; } { int m = n + 2; } System.out.println(n);` compile?
- [ ] No, because `m` is declared twice
- [ ] No, because the inner blocks do not see `n`
- [x] Yes, and it prints 1
- [ ] Yes, and it prints 3
! The two variables `m` live in different blocks, and by the time the second begins the first is already gone. The inner blocks see `n` but only read it, so it stays one.
:::

## final: a cell with a one-time lock

The word `final` means that a value can be put in only once.

```java compile-fail
final int daysInWeek = 7;
daysInWeek = 8;
```

`cannot assign a value to final variable daysInWeek`. Why restrict yourself voluntarily? Because code with `final` is easier to read. When you see such a variable, you know its value until the end of the method and need not look for who changed it and where. The first value does not have to be given immediately: `final String advice;` from our hat example, filled in on both branches of the `if`, compiles as well.

### Constants

If a value is shared by the whole program, it is moved to class level with the words `static final` and written in capitals:

```java run
public class Main {
    static final int SECONDS_IN_HOUR = 60 * 60;
    static final double VAT_RATE = 0.2;

    public static void main(String[] args) {
        double price = 150;
        System.out.println("VAT: " + price * VAT_RATE);
        System.out.println("Day: " + 24 * SECONDS_IN_HOUR + " s");
    }
}
```
```output
VAT: 30.0
Day: 86400 s
```

A `0.2` in the middle of the code makes you guess what it is: a tax, a discount or the thickness of a line. Such numbers are jokingly called *magic numbers*. The name `VAT_RATE` answers the question, and when the rate changes, only one line has to be edited. Writing `60 * 60` instead of 3600 is deliberate too: it shows where the number came from and costs nothing, because the compiler does the multiplying.

> [!DEEP]
> A constant of a primitive type, or a string, that is known at compile time is written by `javac` straight into the bytecode of every class that uses it. The consequence is not obvious: if you change such a constant in a library and recompile *only the library*, the old classes will go on using the previous value. You have to recompile them all.

## Primitives and references

So far we have been saying that the value lies in the variable. For primitives that is true. For everything else, that is, for strings, arrays and objects, the truth is more subtle. Look:

```java run
int x = 5;
int y = x;
y = 99;
System.out.println("x = " + x);

int[] first = {1, 2, 3};
int[] second = first;
second[0] = 99;
System.out.println("first[0] = " + first[0]);
```
```output
x = 5
first[0] = 99
```

We changed `y`, and `x` came to no harm. We changed `second`, and `first` was spoiled! The explanation becomes visible if you draw the memory:

```text
      STACK (method variables)        HEAP (objects)
    ┌────────┬───────────┐
    │ x      │     5     │
    │ y      │    99     │
    │ first  │     ●─────┼────────►┌────┬────┬────┐
    │ second │     ●─────┼────────►│ 99 │ 2  │ 3  │
    └────────┴───────────┘         └────┴────┴────┘
                                     one array
```

A primitive variable holds the number itself. The assignment `y = x` copies it, and from then on there are two independent fives. An array, however, is too big to live in a variable, so it is put into a separate area of memory, the **heap**. The variable holds a **reference**: information about where to find that array. The assignment `second = first` copies the reference, not the array. Two arrows, one target.

A comparison from everyday life: an `int` is cash in your pocket, and a reference is a bank account number on a slip of paper. Copy the number onto a second slip and there will be no more money, but now two people can spend it.

### A reference to nowhere

A reference variable has a special value, `null`: the arrow leads nowhere. You cannot follow it to any data, and the JVM will answer with a `NullPointerException`. This never happens with a primitive; an `int` always holds some number.

### What exactly final freezes

Now we can answer a tricky question. Can an array declared `final` change?

```java run
final int[] scores = {10, 20, 30};
scores[0] = 77;
System.out.println(scores[0]);
```
```output
77
```

It can. `final` protects *the contents of the variable*, and all that is there is an arrow. You cannot point it at another array: the line `scores = new int[5];` does not compile. The array itself knows nothing about any `final`. How to make truly immutable objects is shown in the chapter on classes.

:::quiz
After `int[] a = {1}; int[] b = a; b = new int[] {2};` what is `a[0]`?
- [x] 1
- [ ] 2
- [ ] 0
- [ ] `null`
! The last assignment moved the arrow `b` to a *new* array, while `a` still looks at the old one. Compare with `b[0] = 2`: there we would have followed the shared arrow and changed the shared array. Moving an arrow and changing what it points at are different actions.
:::

## var: a type the compiler infers

Sometimes a type is repeated until your eyes glaze over: `StringBuilder builder = new StringBuilder();`. Since Java 10 you can write it more briefly:

```java run
var city = "Lviv";
var population = 717_000;
var ratio = 0.25;
var builder = new StringBuilder("City: ");

builder.append(city);
System.out.println(builder);
System.out.println(population * ratio);
```
```output
City: Lviv
179250.0
```

The compiler looks at the right-hand side and fills in the type itself: `String`, `int`, `double`, `StringBuilder`. Not a trace of `var` remains in the `.class` file. This is not dynamic typing as in Python or JavaScript, where a variable is a number today and text tomorrow. The type is fixed once and for all; it just was not you who wrote it:

```java compile-fail
var count = 5;
count = "five";
```

`incompatible types: String cannot be converted to int`. Now it is clear when `var` is impossible: wherever the compiler has nothing to take the type from.

- `var x;` has no right-hand side.
- `var x = null;` does not work because `null` suits any reference type, and there is no way to choose.
- `var x = {1, 2};` fails because the list in braces does not by itself say what type of array it is.
- A class field, a method parameter, a return type: `var` is allowed only for local variables. Fields and methods are seen by other classes, so their type is part of an agreement and must be written out.

In a loop header, though, `var` is allowed: `for (var i = 0; i < 3; i++)`, because `i` is a local variable too.

When should you use it? When the type is obvious from the right-hand side anyway. `var users = new ArrayList<String>();` reads beautifully. But `var r = process(data);` forces you to dig into another file to find out what `r` is, so there it is better to write the type.

> [!WARNING]
> `var` faithfully takes the type of what it sees. `var price = 100;` is an `int`, and assigning `price = 99.5;` later will not work. If you wanted a fraction, write `100.0` or `double price = 100;`.

## Back to the swap

How to save the lost ten is now obvious: before overwriting a cell, move its contents to another one. The third variable is traditionally called `temp`. You do the same when swapping tea and coffee between two cups: you need a third cup.

:::exercise Carousel
Three variables `a`, `b`, `c` hold 1, 2 and 3. Turn them in a circle: the value of `a` moves to `b`, the value of `b` to `c`, and the value of `c` to `a`. The program prints the variables separated by spaces twice: after one turn and after a second.

The numbers 1, 2, 3 must not appear in your assignments; move the variables themselves.

@hint The very first assignment will overwrite something. What exactly? That is what to hide in `temp`.
@hint Hide `c`, then work from the end: `c = b`, then `b = a`.
@hint The second turn is exactly the same four lines, but `temp` is not declared again: leave out the word `int`.

```java starter
public class Main {
    public static void main(String[] args) {
        int a = 1;
        int b = 2;
        int c = 3;

        // TODO: first turn
        System.out.println(a + " " + b + " " + c);

        // TODO: second turn
        System.out.println(a + " " + b + " " + c);
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        int a = 1;
        int b = 2;
        int c = 3;

        int temp = c;
        c = b;
        b = a;
        a = temp;
        System.out.println(a + " " + b + " " + c);

        temp = c;
        c = b;
        b = a;
        a = temp;
        System.out.println(a + " " + b + " " + c);
    }
}
```
```output
3 1 2
2 3 1
```
:::

## Summary

- A variable is a cell with a name and a type, and `=` is the action "put", not equality.
- A local variable cannot be read until it has received a value on every path through the program. The compiler checks this.
- A variable is visible from its declaration to the end of its block. The narrower the block, the fewer places there are to go wrong.
- `final` forbids a second assignment but does not freeze the object behind a reference.
- A primitive variable holds the value itself, a reference variable holds an arrow to an object on the heap. Assignment copies whatever is in the variable.
- `var` asks the compiler to infer the type. The type itself does not go anywhere.

Next we look inside a cell of type `int` and find out how 32 bits accommodate negative numbers, and why adding two billion to two billion comes out negative.
