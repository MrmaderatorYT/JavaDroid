# StringBuilder and the cost of concatenation

This program puts together a string of thirty thousand asterisks in two ways. Run it and compare the times:

```java run jvm
int n = 30_000;

long start = System.nanoTime();
String s = "";
for (int i = 0; i < n; i++) {
    s += "*";
}
long middle = System.nanoTime();

StringBuilder sb = new StringBuilder();
for (int i = 0; i < n; i++) {
    sb.append("*");
}
String t = sb.toString();
long end = System.nanoTime();

System.out.println("+=            : " + (middle - start) / 1000 + " µs");
System.out.println("StringBuilder : " + (end - middle) / 1000 + " µs");
System.out.println("same: " + s.equals(t));
```
```output any
+=            : 34107 µs
StringBuilder : 1359 µs
same: true
```

The strings are identical, and the times differ by a factor of tens. Worst of all, the gap is not constant: make `n` ten times larger, and the first part slows down by a factor of roughly a *hundred*. A program that worked beautifully on a test file of twenty lines hangs on a real one. Let us find out where this behaviour comes from.

## Counting copied characters

A string is immutable, as we already know. So `s += "*"` cannot append an asterisk to `s`. It has to create a new string, copy all the old characters into it, and only then put the new asterisk at the end. The old object goes to the rubbish heap, and at the next step it all happens again:

```text
step 1:  *              1 copied
step 2:  **             2 copied
step 3:  ***            3 copied
step 4:  ****           4 copied
 ...
step n:  ****...*       n copied
```

The sum 1 + 2 + … + n equals n(n + 1)/2. This is the same *O(n²)* we saw in bubble sort, only disguised as an innocent `+=`. Let us count exactly, and at the same time compare it with another strategy: take memory **with room to spare** and double it when the space runs out.

```java run
for (int n : new int[]{100, 1_000, 10_000, 100_000}) {
    long byPlus = 0;
    for (int length = 1; length <= n; length++) {
        byPlus += length;                   // a new string every time
    }

    long byBuilder = 0;
    int capacity = 16;
    for (int length = 0; length < n; length++) {
        if (length == capacity) {
            byBuilder += length;            // moving to a larger array
            capacity = capacity * 2 + 2;
        }
        byBuilder++;                        // the new character itself
    }
    System.out.println(n + ": " + byPlus + " vs " + byBuilder);
}
```
```output
100: 5050 vs 220
1000: 500500 vs 2122
10000: 50005000 vs 28394
100000: 5000050000 vs 247412
```

For a hundred thousand characters it is five billion copies against a quarter of a million. The second strategy sometimes copies everything too, but it does so more and more rarely: for the space to run out again, you have to append as much as is already there. If you spread the cost of the moves over all the characters, each gets no more than two or three copies, however large `n` is. This is called an **amortised** cost of *O(1)* per append.

That is exactly how `StringBuilder` works.

## StringBuilder: a string you are allowed to change

A `StringBuilder` keeps inside it an array with spare room and a count of the places taken. The length (`length`) is how many characters there are, the **capacity** (`capacity`) is how many will fit without moving:

```java run
StringBuilder sb = new StringBuilder();
System.out.println(sb.length() + " / " + sb.capacity());

sb.append("0123456789abcdef");              // exactly 16
System.out.println(sb.length() + " / " + sb.capacity());

sb.append('!');                             // the seventeenth
System.out.println(sb.length() + " / " + sb.capacity());

StringBuilder big = new StringBuilder(1000);
System.out.println(big.length() + " / " + big.capacity());
```
```output
0 / 16
16 / 16
17 / 34
0 / 1000
```

```text
StringBuilder after append('!')
┌────────────┐     ┌─┬─┬─┬───┬─┬─┬─┬─┬─┬───┬─┐
│ value  ●───┼────▶│0│1│2│...│e│f│!│ │ │...│ │
│ count = 17 │     └─┴─┴─┴───┴─┴─┴─┴─┴─┴───┴─┘
└────────────┘      used 17          free 17
```

If you know the future size roughly, pass it to the constructor, and there will be no moves at all. When everything is ready, `toString()` makes an ordinary immutable string.

The main method is `append`. It accepts anything: strings, numbers, characters, `boolean`, objects. And it returns the same `StringBuilder`, so calls can be chained. Besides, unlike a string, the contents can be edited in place:

```java run
StringBuilder sb = new StringBuilder();
sb.append("Cost: ").append(42).append(' ').append("UAH");
System.out.println(sb);

sb.insert(6, "only ");
System.out.println(sb);

sb.deleteCharAt(sb.length() - 1);
sb.setCharAt(0, 'c');
System.out.println(sb);

sb.replace(0, 6, "").reverse();
System.out.println(sb);

sb.setLength(0);
System.out.println("empty: " + sb.length());
```
```output
Cost: 42 UAH
Cost: only 42 UAH
cost: only 42 UA
AU 24 ylno
empty: 0
```

Appending at the end is cheap, but `insert` and deletion shift the whole tail, like insertion into an array. If you insert at the beginning in a loop, you are back to O(n²). It is better then to append at the end and call `reverse()` once. And `setLength(0)` clears the contents but leaves the capacity, so one object can be used many times.

> [!WARNING]
> The constructor `new StringBuilder('a')` does not create the string `a`. There is no constructor for `char`; the character is silently widened to the `int` 97, and you get an **empty** object with a capacity of 97. In the same way `sb.append('a' + 'b')` appends the number 195, because adding two `char` values gives an `int`.

:::quiz
Roughly how much work does the loop `for (int i = 0; i < n; i++) sb.insert(0, 'x');` do?
- [ ] O(n), because a `StringBuilder` changes in place
- [x] O(n²), because every insertion at the beginning shifts all the characters already there
- [ ] O(n log n), because the capacity doubles every time
- [ ] O(1), because only the pointer to the start moves
! `StringBuilder` saves you from creating new strings but not from shifting the tail: an insertion at the beginning moves everything written so far. The sum of the shifts is again 1 + 2 + … + n. Only appending at the end is economical.
:::

## How plus is really compiled

So should we forget the `+` operator? No. Let us see what the compiler turns it into. The expression

```java
String line = "x = " + x + ", y = " + y;
```

up to and including Java 8 became this code:

```java
String line = new StringBuilder()
        .append("x = ").append(x)
        .append(", y = ").append(y)
        .toString();
```

In other words, for a single expression the compiler set up a `StringBuilder` by itself, and nothing was copied needlessly. Since Java 9 (JEP 280) `javac` is cleverer still: it leaves a single `invokedynamic` instruction in the bytecode, which says "a string has to be glued together here following this template", and the JVM chooses the method when the instruction first runs. The class `StringConcatFactory` takes care of this. It can work out the exact length of the result in advance and allocate memory just once. The main benefit is that an old program does not have to be recompiled: a new JVM will glue its strings better on its own.

Then why is the loop slow? Because the compiler optimises **one expression**, not the loop. Each iteration of `s += "*"` is a separate expression and has to produce a finished string, since `s` may be read at the next step. The old code for the loop would look like this: at every step a new `StringBuilder`, a copy of all of `s`, an asterisk, and a `toString()` with yet another copy.

Hence a simple rule:

- A few terms in one expression: write `+`, it reads better.
- Accumulating in a loop: a `StringBuilder` created *before* the loop.

And do not mix the two: `sb.append("x" + i + ";")` first builds an intermediate string and then copies it. The chain `sb.append("x").append(i).append(';')` manages without it.

> [!DEEP]
> If all the parts are known at compile time, there is no concatenation at all. `"ja" + "va"` is the literal `"java"`, and a long SQL query split over several lines of code with pluses costs nothing. And on Android the `invokedynamic` instructions for strings are turned back into a `StringBuilder` when the app is built.

One more detail about `+`: if one of the operands is `null`, there is no exception; the word `null` ends up in the text. And evaluation goes from left to right, so `1 + 2 + "3"` gives `33`, while `"1" + 2 + 3` gives `123`.

:::quiz
Which of these fragments is worth rewriting with a `StringBuilder`?
- [ ] `String key = userId + ":" + date + ":" + type;`
- [ ] `String sql = "SELECT id " + "FROM users " + "WHERE age > 18";`
- [x] `for (String w : words) text = text + w + " ";`
- [ ] `System.out.println("Total: " + total);`
! Only in the loop does the string accumulate, and with every step everything added earlier is copied. The first and fourth fragments are single expressions of a few parts, which the compiler handles well. The second consists entirely of constants and is glued together at compile time.
:::

## StringBuffer: the elder brother

In old code you will come across `StringBuffer`. The methods are the same, but they are `synchronized`: before doing its work a method takes a lock, so that two threads cannot corrupt the contents. It dates back to the very first Java, and `StringBuilder`, without locks, was added in Java 5, when it became clear that a string is nearly always put together by one thread and there is nothing to pay for protection against.

And the protection is weak anyway. Each single `append` is safe, but between two calls in one chain another thread can slip in, and the parts get mixed up. So the rule is simple: in new code use `StringBuilder`, and if there really are several threads, let each put together a string of its own.

Both classes share a surprise: their `equals` compares references, not contents.

```java run
StringBuilder a = new StringBuilder("cat");
StringBuilder b = new StringBuilder("cat");
System.out.println(a.equals(b));
System.out.println(a.toString().equals(b.toString()));
System.out.println("cat".contentEquals(a));
```
```output
false
true
true
```

The reason goes deeper than forgetfulness. Equality by contents makes sense for values that do not change. An object that "equals" another today and does not tomorrow cannot safely be a key in a dictionary. We will come back to this in the lesson on `equals` and `hashCode`.

## Commas between elements

The eternal problem: print a list separated by commas, but without a comma at the end. Naive code grows a condition, "if this is not the last one". The library has a ready-made tool, `StringJoiner`, which knows the separator, the beginning and the end:

```java run
String[] fruits = {"apple", "pear", "plum"};

StringBuilder manual = new StringBuilder();
for (int i = 0; i < fruits.length; i++) {
    if (i > 0) manual.append(", ");
    manual.append(fruits[i]);
}
System.out.println(manual);

StringJoiner joiner = new StringJoiner(", ", "{", "}");
joiner.setEmptyValue("nothing");
System.out.println(joiner);
for (String fruit : fruits) joiner.add(fruit);
System.out.println(joiner);

System.out.println(String.join(" + ", fruits));
```
```output
apple, pear, plum
nothing
{apple, pear, plum}
apple + pear + plum
```

When the elements have already been collected, `String.join` is enough. `StringJoiner` is the right choice when they arrive one by one or when you need brackets. In the manual version, note the technique: the separator goes *before* every element except the first. That is easier than guessing which one is last.

:::exercise Squeezing repeats
Write a method `compress` that replaces every run of identical consecutive characters with the character and the count. If a character stands alone, do not write a number. Use a `StringBuilder`.

Example: `aaabccdddd` turns into `a3bc2d4`. For an empty string the result is empty.

The `main` method prints the compressed text in square brackets.

@hint Move along the string with an index `i`, and in a nested loop count while the characters stay the same.
@hint After a run of length `count`, jump straight to `i + count`.
@hint Always append the character; append the number only if `count > 1`.

```java starter
public class Main {
    static String compress(String s) {
        StringBuilder out = new StringBuilder();
        // TODO
        return out.toString();
    }

    public static void main(String[] args) {
        System.out.println("[" + compress("aaabccdddd") + "]");
        System.out.println("[" + compress("java") + "]");
        System.out.println("[" + compress("ooooo, yes!!!") + "]");
        System.out.println("[" + compress("") + "]");
    }
}
```
```java solution
public class Main {
    static String compress(String s) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            int count = 1;
            while (i + count < s.length() && s.charAt(i + count) == c) {
                count++;
            }
            out.append(c);
            if (count > 1) out.append(count);
            i += count;
        }
        return out.toString();
    }

    public static void main(String[] args) {
        System.out.println("[" + compress("aaabccdddd") + "]");
        System.out.println("[" + compress("java") + "]");
        System.out.println("[" + compress("ooooo, yes!!!") + "]");
        System.out.println("[" + compress("") + "]");
    }
}
```
```output
[a3bc2d4]
[java]
[o5, yes!3]
[]
```
:::

## Summary

- Every `s += x` copies the whole accumulated string, so in a loop the work grows as n².
- A `StringBuilder` keeps an array with room to spare and doubles it, so appending at the end costs O(1) on average.
- The compiler puts together a single expression with pluses efficiently by itself. Only accumulation in a loop needs optimising.
- `insert` and deletion in the middle of the text shift the tail, and `equals` compares references.
- `StringBuffer` is an old version with locks that new code does not need; `String.join` and `StringJoiner` place the separators for you.

Now we can put strings together fast. It remains to learn to put them together beautifully: with even columns, two digits after the point and no surprises from one country to another.
