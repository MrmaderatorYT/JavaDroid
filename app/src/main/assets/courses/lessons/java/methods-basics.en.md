# Methods: signature, parameters, return

This program works out the delivery cost for three orders. Look at it and try to find the mistake:

```java run
double w1 = 2.0;
double cost1 = 50 + w1 * 12;
if (cost1 > 200) cost1 = 200;
System.out.println("Order 1: " + cost1);

double w2 = 20.0;
double cost2 = 50 + w2 * 12;
if (cost2 > 200) cost2 = 200;
System.out.println("Order 2: " + cost2);

double w3 = 9.0;
double cost3 = 50 + w3 * 21;
if (cost3 > 200) cost3 = 200;
System.out.println("Order 3: " + cost3);
```
```output
Order 1: 74.0
Order 2: 200.0
Order 3: 200.0
```

Found it? In the third block it says 21 instead of 12. The right answer is 158, but the upper limit hid the typo, and everything looks fine. That is what copying code is like: first it saves you a minute, then it steals your evening. And when the rate changes, you will have to edit every copy and not forget a single one.

We need to write the rule down **once**, give it a name, and from then on just mention that name. A named piece of code that can be called is known in Java as a **method**.

```java run
public class Main {
    static double deliveryCost(double weight) {
        double cost = 50 + weight * 12;
        if (cost > 200) cost = 200;
        return cost;
    }

    public static void main(String[] args) {
        System.out.println("Order 1: " + deliveryCost(2.0));
        System.out.println("Order 2: " + deliveryCost(20.0));
        System.out.println("Order 3: " + deliveryCost(9.0));
    }
}
```
```output
Order 1: 74.0
Order 2: 200.0
Order 3: 158.0
```

Now the number 12 is written in one place. You can still get it wrong, but the mistake will be the same everywhere, and therefore visible. And a bonus: `main` reads like ordinary language, because `deliveryCost(9.0)` says *what* we want and does not go into *how*.

## What a method is made of

```text
static double deliveryCost(double weight) {  ← header
│      │      │            │
│      │      │            └─ parameter: type and name
│      │      └─ name of the method
│      └─ type of the result
└─ belongs to the class, not to a particular object

    double cost = 50 + weight * 12;          ← body
    ...
    return cost;                             ← result
}
```

A **parameter** is a variable declared in the parentheses; here it is `weight`. An **argument** is the actual value in a call: `2.0`. On every call the JVM creates a new variable `weight`, puts the argument into it and executes the body. There can be several parameters, separated by commas, or none at all, and each has its own type:

```java
static double volume(double width, double height, double depth)
```

The word `static` means that the method is called without an object. Until we get to classes, all our methods will be like this; what it really is, the chapter on classes and objects will explain.

The order of methods in a class does not matter. Unlike in C, a method may be called from code that stands above its declaration: the compiler reads the whole class first.

### The signature

The **signature** is the name of a method together with the types of its parameters, in order: `deliveryCost(double)`. It is what the compiler uses to tell methods apart. The result type and the names of the parameters are **not** part of the signature, so this code will not pass:

```java compile-fail
public class Main {
    static int parse(String text) {
        return Integer.parseInt(text);
    }

    static double parse(String value) {
        return Double.parseDouble(value);
    }
}
```

The compiler says `method parse(String) is already defined in class Main`. Think about why: if it allowed both, what would the line `parse("5");` mean, where nobody uses the result? Methods with the same name and *different* parameters, on the other hand, are allowed, and that is such an interesting topic that it has a lesson of its own.

## return: an answer and an exit

`return` does two things at once: it gives a value to the caller, and it **ends the method immediately**. Nothing after it is executed. The compiler watches over both:

```java compile-fail
public class Main {
    static String sign(int x) {
        if (x > 0) return "positive";
        if (x < 0) return "negative";
    }

    public static void main(String[] args) {
        System.out.println(sign(0));
    }
}
```

The error reads `missing return statement`: you promised to return a `String`, but for zero the path ends in nothing. A language like JavaScript would return a silent `undefined`, and you would then hunt for it all over the program. Java demands an answer on *every* path before the program even starts. Code that can never be reached (a line right after `return`) is an error too: `unreachable statement`.

If a method has nothing to return, its type is `void`, "emptiness". Such a method *does* something: prints, writes, changes. It does not need a `return`, but you can use `return;` without a value to leave early.

:::quiz
What happens with the code `static int half(int x) { if (x % 2 == 0) { return x / 2; } }`?
- [ ] For odd numbers the method returns 0
- [ ] For odd numbers there is an exception at run time
- [x] The code does not compile
- [ ] All is well as long as the method is called only for even numbers
! The compiler checks all paths of execution, not just the ones you plan to take. For an odd `x` the body ends without a `return`, so you get `missing return statement`. Java has no default values for the result of a method.
:::

### Early exit versus the pyramid

Checking conditions often turns code into a "pyramid", with the important part hidden at the fourth level of nesting. Here is the same logic in two ways:

```java run
public class Main {
    static String nested(String name, int age, boolean ticket) {
        String result;
        if (name != null) {
            if (age >= 12) {
                if (ticket) {
                    result = "Welcome, " + name;
                } else {
                    result = "No ticket";
                }
            } else {
                result = "Too young";
            }
        } else {
            result = "Who are you?";
        }
        return result;
    }

    static String flat(String name, int age, boolean ticket) {
        if (name == null) return "Who are you?";
        if (age < 12) return "Too young";
        if (!ticket) return "No ticket";
        return "Welcome, " + name;
    }

    public static void main(String[] args) {
        System.out.println(nested("Marta", 20, true)
                + " / " + flat("Marta", 20, true));
        System.out.println(nested("Les", 9, true)
                + " / " + flat("Les", 9, true));
        System.out.println(nested(null, 30, false)
                + " / " + flat(null, 30, false));
    }
}
```
```output
Welcome, Marta / Welcome, Marta
Too young / Too young
Who are you? / Who are you?
```

The second version sifts out the bad cases at the entrance, like a security guard, which is why such checks are called **guard clauses**. After them only the main path is left, with no indentation. What is more, each reason for refusal stands next to its condition, whereas in the pyramid the `else` of the first `if` ended up at the very bottom.

## Pure methods and side effects

Compare two ways to find a **median**, that is, the number that stands in the middle after sorting (for simplicity, let the count of numbers be odd):

```java run
import java.util.Arrays;

public class Main {
    static int median(int[] data) {
        Arrays.sort(data);
        return data[data.length / 2];
    }

    static int pureMedian(int[] data) {
        int[] copy = data.clone();
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }

    public static void main(String[] args) {
        int[] lapTimes = {61, 58, 75};
        System.out.println(pureMedian(lapTimes) + " " + Arrays.toString(lapTimes));
        System.out.println(median(lapTimes) + " " + Arrays.toString(lapTimes));
    }
}
```
```output
61 [61, 58, 75]
61 [58, 61, 75]
```

Both give the right answer. But `median` silently rearranged somebody else's data: there is no longer any way to tell what the first lap was. Everything a method does besides returning a result is called a **side effect**: printing, writing to a file, changing an array that was passed in.

A method without side effects whose result depends *only* on its arguments is called **pure**. The liking for pure methods is not a matter of taste:

- they are easy to test: give the arguments, compare the answer;
- they can be called twice or, if the answer is not needed, not at all, and nothing breaks;
- they are safe to run in several threads at once.

Without side effects a program would do nothing at all, since printing is an effect too. The advice is a different one: keep calculations and actions apart. A method that *calculates* a discount should not print it. Then the same calculation will serve the screen, a file and a test.

> [!TIP]
> A name should give away the intention. Name a method that returns a value with a noun or a question: `totalPrice`, `isEmpty`. Name a method that does something with a verb: `sendReport`, `sortByName`. If a method called `getUser` also deletes something, your colleagues will never forgive you.

:::quiz
Which of these methods is pure?
- [ ] `static void greet(String n) { System.out.println("Hello, " + n); }`
- [ ] `static double roll() { return Math.random(); }`
- [ ] `static int first(int[] a) { int x = a[0]; a[0] = 0; return x; }`
- [x] `static int area(int w, int h) { return w * h; }`
! `area` depends only on its arguments and changes nothing around it. `greet` prints, which is a side effect. `roll` gives a different result each time without any arguments. `first` spoils the array passed to it.
:::

## One method, one job

How many lines should a method have? Counting lines is pointless. Try instead to say in one sentence what the method does. If the words "and also" appear in the sentence, there are at least two methods here. See what it looks like when everything has been sorted out:

```java run
public class Main {
    static boolean isVowel(char c) {
        return "aeiou".indexOf(Character.toLowerCase(c)) >= 0;
    }

    static int countVowels(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (isVowel(text.charAt(i))) count++;
        }
        return count;
    }

    static String describe(String word) {
        return word + ": vowels " + countVowels(word) + " of " + word.length();
    }

    public static void main(String[] args) {
        for (String word : new String[]{"Ukraine", "world", "aeroplane"}) {
            System.out.println(describe(word));
        }
    }
}
```
```output
Ukraine: vowels 4 of 7
world: vowels 1 of 5
aeroplane: vowels 5 of 9
```

Each method fits into your head whole. If it turns out that we missed a letter, it is clear where to go. And `isVowel` will come in useful elsewhere.

Do not worry that small methods will slow the program down. HotSpot's JIT compiler constantly **inlines** short methods: it puts their body in place of the call, as if you had written it there yourself. And it inlines short ones more readily than long ones.

## Documentation: Javadoc

To use `Math.sqrt` you do not have to read its code. It is enough to know what it accepts and what it promises. For your own methods such a promise is written in a comment of a special form that starts with `/**`:

```java
/**
 * Works out the delivery cost from the weight of a parcel.
 *
 * <p>Rate: 50 UAH plus 12 UAH per kilogram, but no more than 200 UAH.
 *
 * @param weight weight in kilograms, not negative
 * @return cost in hryvnias
 * @throws IllegalArgumentException if the weight is negative
 */
static double deliveryCost(double weight) {
    if (weight < 0) throw new IllegalArgumentException("weight: " + weight);
    return Math.min(200, 50 + weight * 12);
}
```

This is **Javadoc**. The editor shows it in a tooltip, and the `javadoc` tool builds a website out of such comments; the official documentation of the Java library is made exactly this way. Describe what the header does not show: units of measurement, permitted limits, what happens with empty data. The comment "returns the cost" above a method named `cost` adds nothing.

The line with `throw` stops the method if it was given nonsense. There will be a whole chapter on exceptions; for now remember the idea: better to refuse at once and loudly than to calculate a negative delivery.

:::exercise Leap year
Write two methods.

`isLeap(year)` returns `true` if the year is a leap year: divisible by 4 but not by 100, unless it is divisible by 400.

`daysIn(month, year)` returns the number of days in a month (from 1 to 12). For February it should use the first method.

The printing is already in `main`.

@hint The condition fits into a single expression: `year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)`.
@hint Sift out the special cases with an early `return`: first February, then months 4, 6, 9 and 11. The rest have 31 days.

```java starter
public class Main {
    static boolean isLeap(int year) {
        return false;   // TODO
    }

    static int daysIn(int month, int year) {
        return 0;       // TODO
    }

    public static void main(String[] args) {
        System.out.println(isLeap(2024) + " " + isLeap(1900) + " " + isLeap(2000));
        System.out.println(daysIn(2, 2024) + " " + daysIn(2, 2026));
        int total = 0;
        for (int month = 1; month <= 12; month++) total += daysIn(month, 2026);
        System.out.println(total + " " + daysIn(4, 2026) + " " + daysIn(8, 2026));
    }
}
```
```java solution
public class Main {
    static boolean isLeap(int year) {
        return year % 4 == 0 && (year % 100 != 0 || year % 400 == 0);
    }

    static int daysIn(int month, int year) {
        if (month == 2) return isLeap(year) ? 29 : 28;
        if (month == 4 || month == 6 || month == 9 || month == 11) return 30;
        return 31;
    }

    public static void main(String[] args) {
        System.out.println(isLeap(2024) + " " + isLeap(1900) + " " + isLeap(2000));
        System.out.println(daysIn(2, 2024) + " " + daysIn(2, 2026));
        int total = 0;
        for (int month = 1; month <= 12; month++) total += daysIn(month, 2026);
        System.out.println(total + " " + daysIn(4, 2026) + " " + daysIn(8, 2026));
    }
}
```
```output
true false true
29 28
365 30 31
```
:::

## Summary

- A method gives a piece of code a name. A rule is written once, and corrected in one place too.
- The signature is the name and the parameter types. The result type is not part of it.
- `return` gives back a value and ends the method at once; the compiler demands an answer on every path.
- An early exit with guard clauses reads more easily than nested `if` statements.
- A pure method depends only on its arguments and changes nothing around it. Keep calculations separate from actions.

Our `median` method managed to spoil an array that belonged to `main`. But if it had received an ordinary number and changed it, `main` would have noticed nothing. Why is that, and what is really passed to a method? Around this question has grown what may be the most stubborn myth about Java.
