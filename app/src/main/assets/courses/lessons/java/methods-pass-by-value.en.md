# Pass by value: Java's biggest myth

Ask programmers you know how Java passes arguments to methods, and many will answer "primitives by value, objects by reference". It is the classic wrong answer in job interviews. It sounds convincing, because it seems to explain code like this:

```java run
public class Main {
    static void change(int x) {
        x = 100;
    }

    static void change(int[] a) {
        a[0] = 100;
    }

    public static void main(String[] args) {
        int number = 1;
        change(number);
        System.out.println(number);

        int[] array = {1, 2, 3};
        change(array);
        System.out.println(array[0]);
    }
}
```
```output
1
100
```

The number did not change, and the array did. It looks as if there really were two rules. But there is one rule, and no other in the language: **Java always passes a copy of the value**. The whole trick is in *what* the value of a variable is.

## What a variable contains

Recall the lesson on arrays. A variable of type `int` contains the number itself. A variable of type `int[]` or `String` contains not an object but a **reference** to it, something like an address. When a method is called, the JVM copies the contents of the variable into the parameter. For a number that is a copy of the number. For an array it is a copy of the address.

Imagine a friend asks you for the key to your country cottage. You have a **duplicate** made and hand it over. Your friend may throw that key away, and nothing will happen to yours. But if they open the door with the duplicate and repaint the walls, you will see new walls, because there is only one cottage.

It is the same here. Let us look at memory at the moment when `change(array)` has just begun to run. The variables of each method lie in an area of their own, a **stack frame**, and the array lies in the shared **heap**:

```text
 stack                                heap
┌───────────────────┐
│ change            │
│   a      = ● ─────┼──────────┐
├───────────────────┤          ▼
│ main              │      ┌───┬───┬───┐
│   array  = ● ─────┼─────▶│ 1 │ 2 │ 3 │
│   number = 1      │      └───┴───┴───┘
└───────────────────┘
```

Two arrows, one array. The statement `a[0] = 100` says "follow the arrow and change the first number there". When the method finishes, its frame disappears together with the variable `a`, but the changed number stays.

## The decisive experiment

If objects were passed by reference, the parameter would be *another name for the same variable*. Then assigning a new object to the parameter would change the variable in `main` as well. Let us check:

```java run
import java.util.Arrays;

public class Main {
    static void replace(int[] a) {
        a = new int[]{7, 8, 9};
        a[0] = 100;
        System.out.println("inside:  " + Arrays.toString(a));
    }

    public static void main(String[] args) {
        int[] array = {1, 2, 3};
        replace(array);
        System.out.println("outside: " + Arrays.toString(array));
    }
}
```
```output
inside:  [100, 8, 9]
outside: [1, 2, 3]
```

Nothing changed outside. The line `a = new int[]{…}` pointed only the local copy of the reference at the new array. The arrow in `main` still points where it always did:

```text
 stack                                heap
┌───────────────────┐
│ replace           │      ┌─────┬───┬───┐
│   a      = ● ─────┼─────▶│ 100 │ 8 │ 9 │
├───────────────────┤      └─────┴───┴───┘
│ main              │      ┌───┬───┬───┐
│   array  = ● ─────┼─────▶│ 1 │ 2 │ 3 │
└───────────────────┘      └───┴───┴───┘
```

Remember this pair; the whole point is in it:

- `a[0] = …` or `user.name = …` goes **through** the reference and changes the shared object. It is visible outside.
- `a = …` changes **the variable itself**, that is, the copy. It is never visible outside.

> [!NOTE]
> C++ does have true pass by reference: a parameter is declared as `int& x`, and the assignment `x = 100` changes the caller's variable. Java has no such mechanism for any type. The confusion comes from a word: Java uses *reference* for the value stored in a variable, while "pass by reference" is the name of an entirely different way of passing arguments.

:::quiz
What does the program print if the method is `static void f(StringBuilder sb) { sb.append("B"); sb = new StringBuilder("C"); sb.append("D"); }` and `main` contains `StringBuilder s = new StringBuilder("A"); f(s); System.out.println(s);`?
- [ ] `A`
- [x] `AB`
- [ ] `CD`
- [ ] `ABD`
! The first `append` followed the reference and changed the shared object. Then `sb` was pointed at a new object that `main` knows nothing about, so `D` was appended there. We would see `CD` only with true pass by reference.
:::

## Why swap does not work

Hence a well-known puzzle: write a method that swaps two variables. The naive attempt is doomed, but with the elements of an array everything works out:

```java run
public class Main {
    static void swap(int x, int y) {
        int tmp = x;
        x = y;
        y = tmp;
    }

    static void swap(int[] a, int i, int j) {
        int tmp = a[i];
        a[i] = a[j];
        a[j] = tmp;
    }

    public static void main(String[] args) {
        int p = 1;
        int q = 2;
        swap(p, q);
        System.out.println(p + " " + q);

        int[] pair = {1, 2};
        swap(pair, 0, 1);
        System.out.println(pair[0] + " " + pair[1]);
    }
}
```
```output
1 2
2 1
```

The first method dutifully swapped *its own* `x` and `y`, which vanished together with the frame. It would be the same with strings or other objects: copies of references would be swapped. A method in Java has no way to reach the local variables of its caller. That is even rather pleasant: having read `swap(p, q)`, you know for certain that `p` and `q` have survived.

### And what about strings?

A string is an object, yet a change to a string is never visible outside. Not because of some special rule of passing, but because a string is immutable: the only thing a method can do is point its copy at a new object.

```java run
public class Main {
    static void addMark(String s) {
        s = s + "!";
    }

    static void addMark(StringBuilder sb) {
        sb.append("!");
    }

    public static void main(String[] args) {
        String text = "hello";
        addMark(text);
        System.out.println(text);

        StringBuilder builder = new StringBuilder("hello");
        addMark(builder);
        System.out.println(builder);
    }
}
```
```output
hello
hello!
```

The `=` operator against a method call that changes the object: the same pair again. Wrappers such as `Integer` are immutable too and behave like strings.

## The danger of a shared object

When you pass an array, you pass the right to change it. The bug below is invisible in `main` alone and in the method alone; you only see it when you put them together:

```java run
import java.util.Arrays;

public class Main {
    static int[] topThree(int[] scores) {
        Arrays.sort(scores);
        int n = scores.length;
        return new int[]{scores[n - 1], scores[n - 2], scores[n - 3]};
    }

    public static void main(String[] args) {
        String[] names = {"Ada", "Les", "Marko", "Nina"};
        int[] scores = {70, 95, 60, 88};
        System.out.println("Best: " + Arrays.toString(topThree(scores)));
        for (int i = 0; i < names.length; i++) {
            System.out.println(names[i] + ": " + scores[i]);
        }
    }
}
```
```output
Best: [95, 88, 70]
Ada: 60
Les: 70
Marko: 88
Nina: 95
```

The three best scores are correct, but after the sorting the scores no longer match the names. Ada, who had 70, suddenly got 60. The method should have sorted a copy: `int[] sorted = scores.clone()`. This technique is called a **defensive copy**, and it is needed in both directions: copy what you are going to change, and do not hand out an array that you depend on yourself.

> [!WARNING]
> The keyword `final` before a parameter does not save you from this. `static void f(final int[] a)` only forbids the assignment `a = …`, and the compiler will happily let `a[0] = 100` through. `final` makes the variable unchangeable, not the object it refers to.

:::quiz
A method is declared as `static void reset(final int[] data)`. Which line in its body does **not** compile?
- [ ] `data[0] = 0;`
- [ ] `Arrays.fill(data, 0);`
- [ ] `int[] other = data; other[0] = 0;`
- [x] `data = new int[data.length];`
! `final` fixes the contents of the variable itself, that is, the reference, so only assignment to `data` is forbidden. All the other lines change the object through the reference, and `final` has no effect on them.
:::

## How to return several values

In languages with pass by reference a method sometimes "returns" a second value through a parameter. In Java that will not work, and `return` gives back exactly one. So what do you do when you need both the minimum and the maximum?

The simplest thing is to return an array. But look at how it reads:

```java
int[] r = minMax(data);
System.out.println(r[1] - r[0]);   // what was at index 0 again?
```

The compiler will not help if you mix up the indices, and all the values must have the same type. It is better to give the parts **names**. Since Java 16 there is the **record** for this: a tiny type described in a single line.

```java run
public class Main {
    record Stats(int min, int max, double average) {}

    static Stats analyse(int[] data) {
        int min = data[0];
        int max = data[0];
        long sum = 0;
        for (int x : data) {
            if (x < min) min = x;
            if (x > max) max = x;
            sum += x;
        }
        return new Stats(min, max, (double) sum / data.length);
    }

    public static void main(String[] args) {
        Stats s = analyse(new int[]{4, 9, 2, 7});
        System.out.println("from " + s.min() + " to " + s.max());
        System.out.println("average " + s.average());
        System.out.println(s);
    }
}
```
```output
from 2 to 9
average 5.5
Stats[min=2, max=9, average=5.5]
```

The line `record Stats(int min, int max, double average) {}` declares a new type with three fields. An object is created with `new`, and the fields are read by methods of the same names. Printing with readable text comes for free. Records will get a lesson of their own, but you can start using them right now.

The method `analyse` still returns one value: a reference to one object. It is just that this object holds everything you need.

> [!DEEP]
> Isn't it wasteful to create an object for the sake of one call? Usually not. HotSpot's JIT compiler first inlines the short method at the point of the call. If it then sees that the object does not go anywhere else, it may allocate no memory at all and spread the fields over processor registers. This is called escape analysis, and we will talk about it in the lesson on the stack and the heap.

:::exercise Division with a remainder
The record `Division` is already declared; it has two fields, `quotient` and `remainder`. Complete the method `divide(a, b)`, which returns both values at once.

Then complete the method `normalize(data)`: it returns a **new** array in which the minimum of the array has been subtracted from every element. The original array must remain unchanged; `main` will check that.

@hint `a / b` gives the quotient, `a % b` the remainder, and `new Division(…, …)` both together.
@hint In `normalize`, first find the minimum and then fill a `new int[data.length]`.

```java starter
import java.util.Arrays;

public class Main {
    record Division(int quotient, int remainder) {}

    static Division divide(int a, int b) {
        return new Division(0, 0);      // TODO
    }

    static int[] normalize(int[] data) {
        return data;                    // TODO
    }

    public static void main(String[] args) {
        Division d = divide(47, 6);
        System.out.println(d.quotient() + " and " + d.remainder());
        System.out.println(divide(9, 3));

        int[] heights = {182, 175, 190};
        System.out.println(Arrays.toString(normalize(heights)));
        System.out.println(Arrays.toString(heights));
    }
}
```
```java solution
import java.util.Arrays;

public class Main {
    record Division(int quotient, int remainder) {}

    static Division divide(int a, int b) {
        return new Division(a / b, a % b);
    }

    static int[] normalize(int[] data) {
        int min = data[0];
        for (int x : data) min = Math.min(min, x);
        int[] result = new int[data.length];
        for (int i = 0; i < data.length; i++) result[i] = data[i] - min;
        return result;
    }

    public static void main(String[] args) {
        Division d = divide(47, 6);
        System.out.println(d.quotient() + " and " + d.remainder());
        System.out.println(divide(9, 3));

        int[] heights = {182, 175, 190};
        System.out.println(Arrays.toString(normalize(heights)));
        System.out.println(Arrays.toString(heights));
    }
}
```
```output
7 and 5
Division[quotient=3, remainder=0]
[7, 0, 15]
[182, 175, 190]
```
:::

## Summary

- Java always passes a copy of a variable's value. For objects that value is a reference, so it is the reference that is copied, not the object.
- A change to an object through a reference is visible outside; assignment to a parameter is not. That is why `swap(p, q)` cannot be written.
- An array or another mutable object that you pass becomes shared. If a method needs to change something in it for its own purposes, take a copy.
- `final` protects the variable, not the object.
- Return several values as a record with telling names.

You have probably noticed that two `swap` methods and two `addMark` methods with different parameters lived side by side in the examples. How the compiler picks the right one, and when its choice will surprise you, is what we find out next.
