# while, do-while, for and for-each loops

The story goes that a teacher told young Gauss to add up all the numbers from 1 to 100, hoping for an hour of silence. The boy noticed a pattern and answered within a minute. A computer does not look for patterns. It will simply add a hundred numbers, or a hundred million if need be, and do it faster than you can blink. All its power lies in tireless repetition, and a loop is how you summon it.

The syntax of loops takes an evening to learn. The harder part is making sure that a loop will *end*, that it will take exactly as many steps as needed, and that the result is right. That is what we will talk about.

## while: as long as it is true

`while` checks a condition and, if it is true, runs the body and goes back to the check. When the condition becomes false, the program moves on.

```java run
int sum = 0;
int n = 1;
while (n <= 100) {
    sum += n;
    n++;
}
System.out.println(sum);
System.out.println(100 * 101 / 2);
```
```output
5050
5050
```

The second line is Gauss's formula, and the answers agree. It is easy to see in this loop the three parts without which it does not work: the **start** (`n = 1`), the **condition** (`n <= 100`) and the **step** (`n++`). Take away the step, and `n` stays one forever, the condition is always true, and the program hangs.

If the condition is false from the very beginning, the body does not run even once. That is not a flaw but a useful property: an empty list, zero repetitions or a file that has ended take care of themselves, without a separate `if`.

`while` is natural where the number of repetitions is not known in advance. Here is the famous Collatz problem: halve an even number, multiply an odd one by 3 and add 1. How many steps to reach one?

```java run
long n = 27;
int steps = 0;
while (n != 1) {
    n = n % 2 == 0 ? n / 2 : 3 * n + 1;
    steps++;
}
System.out.println(steps);
```
```output
111
```

Nobody has yet proved that this loop finishes for *every* starting number. An astronomical quantity has been checked and there is no counterexample, but no proof either. A few lines of code, and all of modern mathematics is powerless before them.

## do-while: action first

Sometimes the body has to run at least once, and only then do you ask whether to repeat. Typical cases: show a menu and wait for a choice, or try to connect and repeat on failure. For that the condition goes at the end:

```java run
int number = 0;
int digits = 0;
int rest = number;
do {
    digits++;
    rest /= 10;
} while (rest != 0);
System.out.println("digits in the number " + number + ": " + digits);
```
```output
digits in the number 0: 1
```

The number 0 has one digit. An ordinary `while (rest != 0)` would not have taken a single step and would have answered "zero digits". Do not forget the semicolon after the condition: in `do-while` it is required, unlike in `while`, where it would create an empty body and, most likely, an endless loop.

## for: everything on one line

The start, the condition and the step are written together so often that they were given a form of their own:

```text
for ( start ; condition ; step ) { body }

   start ──► condition? ──no──► onwards
             ▲      │
             │     yes
             │      ▼
            step ◄─ body
```

```java run
for (int i = 1; i <= 3; i++) {
    System.out.println("step " + i);
}

for (int i = 10; i > 0; i -= 3) {
    System.out.print(i + " ");
}
System.out.println("lift-off");

for (int left = 0, right = 4; left < right; left++, right--) {
    System.out.println(left + " and " + right);
}
```
```output
step 1
step 2
step 3
10 7 4 1 lift-off
0 and 4
1 and 3
```

The step runs *after* the body, so `i++` and `++i` are equivalent here: nobody needs the value of the expression. A variable declared in a `for` lives only inside the loop, and that is good: two neighbouring loops can each have their own `i`. Any of the three parts can be left out. An empty condition counts as true, so `for (;;)` is an endless loop.

Which one to use, and when? `for` when you are counting or moving by a known step, `while` when you are waiting for an event. The compiler makes the same bytecode out of both: a check, the body, a jump back.

:::quiz
How many times will the body of the loop `for (int i = 3; i < 15; i += 4)` run?
- [ ] 2
- [ ] 12
- [ ] 4
- [x] 3
! `i` takes the values 3, 7, 11, and 15 is no longer less than 15. A useful habit: write down the first value, the last one that passes the condition, and the first one that does not.
:::

## The off-by-one error

How many posts do you need for a fence 30 metres long if they stand 3 metres apart? Ten, most people will say. In fact it is eleven: there are ten gaps, and one more post than that. A mistake of this kind is called an **off-by-one** error, and it sits at the boundaries of loops.

The characters of a string are numbered from zero, so in a four-letter word the last index is 3:

```java run jvm throws
String word = "Kyiv";
for (int i = 0; i <= word.length(); i++) {
    System.out.println(i + " " + word.charAt(i));
}
```
```output
0 K
1 y
2 i
3 v
Exception in thread "main" java.lang.StringIndexOutOfBoundsException: Index 4 out of bounds for length 4
```

The culprit is `<=`. Java stopped the program rather than reading someone else's memory, as C would have done, and it deserves our thanks for that.

To slip up less often, stick to one pattern: `for (int i = 0; i < n; i++)`. It runs exactly `n` times, its boundaries are half-open, `[0, n)`, and that is precisely how the indices of strings, arrays and lists work. Every departure from the pattern, such as `<=` or `i = 1`, should be a conscious one.

## Endless loops

An endless loop can be deliberate: a server waits for connections forever, a game draws frames forever. Then you write `while (true)` and leave from the inside, which the next lesson will explain. The accidental ones almost always belong to one of three kinds.

**The forgotten step.** Most often in a `while`, because there it hides in the body.

**The unreachable limit.** The variable cannot grow to the value it needs. The loop `for (byte b = 0; b < 200; b++)` is endless: after 127 a `byte` jumps to −128. The same goes for an `int` with the condition `i <= Integer.MAX_VALUE`, which is always true.

**The fractional counter.** The most treacherous kind, and by now you know the reason for it:

```java run
int count = 0;
for (double x = 0; x < 1; x += 0.1) {
    count++;
}
System.out.println(count + " steps instead of 10");

double x = 0;
for (int i = 0; i < 10; i++) {
    x += 0.1;
}
System.out.println(x + ", x == 1: " + (x == 1));
```
```output
11 steps instead of 10
0.9999999999999999, x == 1: false
```

After ten additions the result was slightly less than one, so the loop took an extra step. With the condition `x != 1` it would have shot past and never stopped. Count in integers and compute the fraction from the counter: `double x = i / 10.0;`. Then the error does not build up.

## for-each: when you do not need the index

Often the counter is only a means of getting to the next element. Then it is superfluous. We will study the **array**, a row of numbered cells of one type, and the **list**, `List`, in later chapters, but you can walk through them right now:

```java run
int[] steps = {4200, 11300, 7800};
int total = 0;
for (int day : steps) {
    total += day;
}
System.out.println(total);

List<String> names = List.of("Olia", "Taras", "Ivan");
for (String name : names) {
    System.out.println("Hello, " + name);
}
```
```output
23300
Hello, Olia
Hello, Taras
Hello, Ivan
```

The colon reads as "in": for each `day` *in* `steps`. There is no index, so there is nowhere to be off by one.

There is no magic inside. The compiler unfolds a for-each into an ordinary loop, and does it differently for an array and for a collection:

```java
// for an array: an ordinary index
for (int i = 0; i < steps.length; i++) {
    int day = steps[i];
    total += day;
}

// for a list: an iterator, an object that hands out elements one by one
Iterator<String> it = names.iterator();
while (it.hasNext()) {
    String name = it.next();
    System.out.println("Hello, " + name);
}
```

The first version shows that `day` is a *copy* of the element. The assignment `day = 0` will change only the copy; the array will stay untouched. If you need to change the cells or know the index, use an ordinary `for`.

### Do not saw off the branch you are sitting on

The second version gives rise to another trap. The iterator is walking along the list while you are throwing elements out of it:

```java run jvm throws
List<Integer> marks = new ArrayList<>(List.of(2, 9, 2, 11, 2));
for (Integer mark : marks) {
    if (mark == 2) {
        marks.remove(mark);
    }
}
System.out.println(marks);
```
```output any
Exception in thread "main" java.util.ConcurrentModificationException
    at java.base/java.util.ArrayList$Itr.checkForComodification(ArrayList.java:1013)
    at java.base/java.util.ArrayList$Itr.next(ArrayList.java:967)
    at Main.main(Main.java:4)
```

After the removal the elements moved along, the index in the iterator points to the wrong place, and it would rather crash than silently skip someone. However, the check is in `next()` and not in `hasNext()`, so sometimes the exception is not thrown, and then things are even worse:

```java run jvm
List<String> guests = new ArrayList<>(List.of("Ania", "Bohdan", "Vira"));
for (String guest : guests) {
    System.out.println("checking: " + guest);
    if (guest.equals("Bohdan")) {
        guests.remove(guest);
    }
}
System.out.println(guests);

List<Integer> marks = new ArrayList<>(List.of(2, 9, 2, 11, 2));
marks.removeIf(mark -> mark == 2);
System.out.println(marks);
```
```output
checking: Ania
checking: Bohdan
[Ania, Vira]
[9, 11]
```

Nobody checked Vira! After the removal the list had two elements, two had already been visited, and the iterator decided that the work was done. The right way is shown underneath: the method `removeIf` does everything itself. The notation with an arrow is a lambda, and there will be a chapter on those; here it means "for an element `mark`, check whether it equals 2".

:::quiz
What will happen to the array after `for (int x : numbers) { x = x * 2; }`?
- [x] Nothing, the array will not change
- [ ] Every element will be doubled
- [ ] Only the last element will be doubled
- [ ] A `ConcurrentModificationException` will be thrown
! At each step the variable `x` receives a copy of the cell's value. The copy is multiplied, and the cell never finds out. The exception concerns collections whose number of elements is changed.
:::

## A loop within a loop and the price of steps

The body of a loop can contain another loop. The inner one goes through all its steps for *each* step of the outer one:

```java run
for (int row = 1; row <= 3; row++) {
    for (int column = 1; column <= 5; column++) {
        System.out.print(row * column + " ");
    }
    System.out.println();
}
```
```output
1 2 3 4 5
2 4 6 8 10
3 6 9 12 15
```

Three rows of five numbers, fifteen multiplications. Steps *multiply*, and it is worth feeling that for yourself. Compare everyone with everyone among `n` people: for 100 it is 10 thousand comparisons, for 100 thousand it is already 10 billion. One loop grows along with the data, two nested ones grow as the square, three as the cube.

| n | one loop, n | two nested, n² | halving, log₂ n |
|---|---|---|---|
| 1,000 | 1,000 | 1,000,000 | ≈ 10 |
| 1,000,000 | 1,000,000 | 10¹² | ≈ 20 |

The last column is for loops that halve the problem at every step. Twenty steps instead of a million! In the practice lesson at the end of the chapter, such a loop plays "Guess the Number". Programmers write this as O(n), O(n²), O(log n), and ask about complexity before they ask about the speed of the processor.

## Invariants: how to prove that a loop is right

Running it and seeing what happens is good, but it checks only the data you tried. There is a way to reason about a loop as a whole: find an **invariant**, a statement that is true before every check of the condition.

Take Euclid's algorithm, which is over two thousand years old. It finds the greatest common divisor (GCD) of two numbers:

```java run
int a = 48, b = 36;
while (b != 0) {
    System.out.println("a=" + a + " b=" + b);
    int rest = a % b;
    a = b;
    b = rest;
}
System.out.println("GCD = " + a);
```
```output
a=48 b=36
a=36 b=12
GCD = 12
```

Why does it give the right answer? The invariant: *the GCD of the current `a` and `b` is the same as that of the original ones*. We check three things.

1. **At the start** it is true: the numbers are still the same.
2. **A step preserves it**: if something divides both `a` and `b`, it also divides the remainder `a % b`, and if it divides `b` and the remainder, it also divides `a`. So the pair `(b, a % b)` has the same common divisors.
3. **At the end** `b` equals 0, and GCD(a, 0) is `a`. So `a` is the answer.

And will the loop stop? A remainder is always less than the divisor, so `b` gets smaller at every step while staying non-negative. It cannot go on shrinking forever. It pays to look for such a quantity, one that moves relentlessly towards a limit, in every loop. If you cannot find it, perhaps there is none.

> [!TIP]
> You do not have to write a proof on paper. It is enough to put one line into a comment: "here `sum` is the sum of the first `i` elements". After that an off-by-one error usually jumps out at you.

:::quiz
A loop looks for the largest number in a non-empty array: `int max = a[0]; for (int i = 1; i < a.length; i++) { if (a[i] > max) max = a[i]; }`. Which invariant is true before every check of `i < a.length`?
- [ ] `max` is the largest of all the elements of the array
- [x] `max` is the largest among the elements with indices from 0 to `i - 1`
- [ ] `max` is the largest among the elements with indices from 0 to `i`
- [ ] `max` equals `a[i]`
! At the start `i = 1`, and `max` really is the largest among the single element `a[0]`. The element `a[i]` has not been looked at yet, so the third option gets ahead of itself. The first becomes true only at the end, when `i` equals the length: the invariant and the exit condition together give the answer.
:::

:::exercise Fast exponentiation
You can compute 3¹³ with twelve multiplications, or with just a few. Read the exponent bit by bit: 13 is `1101`, so 3¹³ = 3⁸ · 3⁴ · 3¹.

Write a method `power(long base, int exponent)` that works in a loop while `exponent > 0`:

- if the lowest bit of `exponent` is 1, multiply the result by `base`;
- square `base`;
- shift `exponent` right by one bit.

Count the steps of the loop and print them before returning the result, in the format `steps: 4`.

@hint The result starts at 1, because any number to the power of zero gives 1.
@hint The lowest bit: `(exponent & 1) == 1`.
@hint The invariant: at every step `result * base^exponent` equals the answer we are looking for.

```java starter
public class Main {
    static long power(long base, int exponent) {
        long result = 1;
        int steps = 0;
        // TODO: loop while exponent > 0
        System.out.println("steps: " + steps);
        return result;
    }

    public static void main(String[] args) {
        System.out.println(power(3, 13));
        System.out.println(power(2, 62));
        System.out.println(power(7, 0));
    }
}
```
```java solution
public class Main {
    static long power(long base, int exponent) {
        long result = 1;
        int steps = 0;
        while (exponent > 0) {
            if ((exponent & 1) == 1) {
                result *= base;
            }
            base *= base;
            exponent >>= 1;
            steps++;
        }
        System.out.println("steps: " + steps);
        return result;
    }

    public static void main(String[] args) {
        System.out.println(power(3, 13));
        System.out.println(power(2, 62));
        System.out.println(power(7, 0));
    }
}
```
```output
steps: 4
1594323
steps: 6
4611686018427387904
steps: 0
1
```
:::

## Summary

- `while` checks its condition before the body, `do-while` after it, and `for` gathers the start, condition and step on one line.
- The pattern `for (int i = 0; i < n; i++)` runs exactly `n` times; most off-by-one errors are departures from it.
- Do not count in fractions: the error adds steps or steals them.
- A for-each unfolds into an index for an array and an iterator for a collection; do not modify a collection while walking through it, use `removeIf` to remove elements.
- The steps of nested loops multiply, and an invariant helps you make sure that a loop does what it promised.

So far our loops have ended politely, by their condition. Next we will learn to leave them in the middle and to skip steps, and find out why Java has the word `goto` but does not let you use it.
