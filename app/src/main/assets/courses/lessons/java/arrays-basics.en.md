# Arrays: one contiguous piece of memory

You record the temperature every day for a week and want the average. With nothing but variables, you have to write this:

```java
double mon = 12.5, tue = 14.0, wed = 13.5, thu = 9.0;
double fri = 8.5, sat = 11.0, sun = 15.5;
double average = (mon + tue + wed + thu + fri + sat + sun) / 7;
```

For a week that is still bearable. For a year? 365 variables, 365 terms, and no way to walk through them with a loop, because a loop cannot say "take the next variable". The computer can process millions of numbers for us, yet we would have to invent a name for each one.

What we need is to give **one name to many values** and refer to them by number. That is exactly what an **array** is for.

```java run
double[] temps = {12.5, 14.0, 13.5, 9.0, 8.5, 11.0, 15.5};

double sum = 0;
for (int i = 0; i < temps.length; i++) {
    sum += temps[i];
}
System.out.println("Days: " + temps.length);
System.out.println("Average: " + sum / temps.length);
```
```output
Days: 7
Average: 12.0
```

The type `double[]` reads "array of `double`". The square brackets after the name, `temps[i]`, mean "element number `i`". That number is called the **index**. And `temps.length` is the length of the array, with no parentheses at the end, because it is a field and not a method. If there are 365 days tomorrow, the loop stays the same.

## Two ways to create an array

When you know the values in advance, list them in curly braces, as above. When you know only how many there will be, write `new` and the size:

```java run
int[] counters = new int[4];
double[] prices = new double[2];
boolean[] flags = new boolean[3];
String[] names = new String[2];

System.out.println(Arrays.toString(counters));
System.out.println(Arrays.toString(prices));
System.out.println(Arrays.toString(flags));
System.out.println(Arrays.toString(names));

counters[2] = 50;
counters[2]++;
System.out.println(Arrays.toString(counters));
```
```output
[0, 0, 0, 0]
[0.0, 0.0]
[false, false, false]
[null, null]
[0, 0, 51, 0]
```

`Arrays.toString` turns the contents of an array into a string; the other talents of the `Arrays` class get a lesson of their own.

Notice that we have not written anything yet, and the array is already full. Java will not let you read a local variable until you have given it a value. With an array the compiler cannot check that: it does not know which indices you will fill while the program runs. So the JVM guarantees something else. The memory of a new array is always filled with **zeros**, and zero bits mean `0` for numbers, `false` for `boolean`, the character with code 0 for `char` and `null` ("a reference to nowhere") for all other types.

> [!NOTE]
> In C a freshly allocated array may contain "garbage": whatever was in that memory before. It could be a piece of somebody else's password. Java deliberately spends a little time on zeroing so that this never happens.

## Why we count from zero

The first element has index 0 and the last has `length - 1`. Beginners find it irritating, but the reason is entirely down to earth: in memory the elements of an array sit **right next to one another**. If you know where the array starts, you can compute the address of any element:

```text
int[] a = {10, 20, 30, 40};      an int takes 4 bytes

 index          0      1      2      3
┌───────────┬──────┬──────┬──────┬──────┐
│  header   │  10  │  20  │  30  │  40  │
└───────────┴──────┴──────┴──────┴──────┘
            ↑      ↑      ↑      ↑
offset:     +0     +4     +8     +12

address of a[i] = start + i × 4
```

An index is a **distance from the start**. The first element is at the start, so its distance is zero. If we counted from one, the formula would have to subtract a needless one every time.

The same formula gives arrays their main advantage. To reach element number 5 takes one multiplication and one addition. To reach element number 5,000,000 takes exactly as much. We say that access by index costs *O(1)*: the time does not depend on the size of the array.

There is a flip side. For the formula to work, all elements have to take the same amount of space, so **an array has a single element type**. And because something unrelated lives in memory right after the last element, **the length of an array cannot be changed**. What you ordered in `new` is what you get.

## When the index does not exist

What happens if you ask for an element that is not there?

```java run jvm throws
int[] days = new int[7];
for (int i = 0; i <= days.length; i++) {
    days[i] = i + 1;
}
System.out.println("We never get here");
```
```output
Exception in thread "main" java.lang.ArrayIndexOutOfBoundsException: Index 7 out of bounds for length 7
	at SnippetRunner.main(SnippetRunner.java:19)
```

This is the most common mistake with arrays: `<=` instead of `<`. It even has a name of its own, the *off-by-one error*. The message tells you everything you need: index 7, length 7, so the largest valid index is 6.

The exception looks menacing, but it is on your side. The JVM checks **every** access by index. C has no such check, and a write past the end of an array silently corrupts the data next to it. For decades this was a favourite way to break into programs: the attacker supplies a string that is too long and overwrites whatever lies nearby. Java code cannot be broken like that: going out of bounds always ends in an exception, never in corrupted memory.

> [!DEEP]
> The bounds check is almost free. In a typical loop, `for (int i = 0; i < a.length; i++)`, HotSpot's JIT compiler proves that `i` is always within bounds and removes the check from the loop body. So there is no point in "optimising" such a loop with tricks: the plain form is the one the compiler recognises best.

:::quiz
Why does finding `a[4000000]` in memory take as many steps as finding `a[0]`?
- [ ] The JVM keeps the address of every element in a separate table
- [x] The address is computed as "start + index × element size"
- [ ] The processor loads the whole array into the cache in advance
- [ ] Bounds are checked only for the first few elements
! Elements of equal size lie one after another, so one multiplication and one addition are enough for any index. A table of addresses would take more room than the data itself, four million `int` values do not fit into the nearest cache, and bounds are always checked.
:::

## The for-each loop and its limit

When you do not need the index, there is a shorter form of the loop, one that leaves no room for an off-by-one error:

```java run
int[] scores = {7, 3, 10, 5};

int max = scores[0];
for (int score : scores) {
    if (score > max) max = score;
}
System.out.println("Best: " + max);

for (int score : scores) {
    score = score * 2;          // doubling... what exactly?
}
System.out.println(Arrays.toString(scores));

for (int i = 0; i < scores.length; i++) {
    scores[i] = scores[i] * 2;
}
System.out.println(Arrays.toString(scores));
```
```output
Best: 10
[7, 3, 10, 5]
[14, 6, 20, 10]
```

Read it as "for each `score` in `scores`". The second loop changed nothing, because `score` is a separate variable into which the next element is **copied** every time. We doubled the copy, and the copy vanished. To change the array itself, you need the index.

One more detail: we started `max` from `scores[0]` and not from zero. If all the scores were negative, zero would win even though it is not in the array.

## An array is an object, a variable is an address

Predict what this program prints:

```java run
int[] a = {1, 2, 3};
int[] b = a;
b[0] = 99;
System.out.println(a[0]);

int[] c = {99, 2, 3};
System.out.println(a == b);
System.out.println(a == c);

int[] copy = a.clone();
copy[0] = -1;
System.out.println(a[0]);
```
```output
99
true
false
99
```

We changed `b`, and `a` got spoiled! The thing is that a variable of type `int[]` contains no numbers. It contains a **reference**, something like the address of the array in memory. The line `int[] b = a` copies the address, not the contents:

```text
 variables            heap
┌───┬────┐        ┌────┬────┬────┐
│ a │  ●─┼───────▶│ 99 │ 2  │ 3  │
├───┼────┤   ┌───▶└────┴────┴────┘
│ b │  ●─┼───┘
├───┼────┤        ┌────┬────┬────┐
│ c │  ●─┼───────▶│ 99 │ 2  │ 3  │
└───┴────┘        └────┴────┴────┘
```

`a` and `b` are two names for one array, *aliases*. The `==` operator compares precisely the addresses, so `a == c` gives `false` although the contents are the same. To compare contents there is `Arrays.equals(a, c)`. And if you need a genuinely independent copy, `clone()` makes one.

This also explains what `null` in an array variable is: a reference that leads nowhere. An attempt to read `length` through it ends in a `NullPointerException`. An empty array, `new int[0]`, is another matter entirely: it is a real object of length 0, and a loop over it simply makes no steps. If you were looking for something and found nothing, return an empty array rather than `null`.

> [!DEEP]
> In front of the elements lies the **object header**. On 64-bit HotSpot in a typical configuration that is 8 bytes of service bits (hash, lock state, age for the garbage collector), a 4-byte compressed class pointer and 4 bytes of length, 16 in all. Object sizes are rounded up to a multiple of 8 bytes, so `new int[1]` takes 24 bytes, not 4. On Android the header is smaller: 8 bytes plus 4 bytes of length.

:::quiz
What does this code print?
`int[] x = {5, 6}; int[] y = x; x = new int[]{7, 8}; y[0]++; System.out.println(x[0] + " " + y[0]);`
- [ ] `8 8`
- [ ] `7 5`
- [x] `7 6`
- [ ] `8 6`
! The line `x = new int[]{7, 8}` points `x` at another array, while `y` still looks at the old one. So `y[0]++` changes 5 to 6 in the old array, and the new one stays `{7, 8}`. The answer `8 8` would be right if both variables still referred to one array.
:::

## Outgrowing an array: copying

The length is fixed, but now there are more records. What do we do? Create a larger array and move the contents over. A loop would do, but there is `System.arraycopy`, which copies a contiguous block of memory in one go:

```java run
int[] log = {10, 20, 30};

int[] bigger = new int[6];
System.arraycopy(log, 0, bigger, 0, log.length);
log = bigger;
log[3] = 40;
System.out.println(Arrays.toString(log));

// insert 15 between 10 and 20: shift the tail right
System.arraycopy(log, 1, log, 2, 3);
log[1] = 15;
System.out.println(Arrays.toString(log));
```
```output
[10, 20, 30, 40, 0, 0]
[10, 15, 20, 30, 40, 0]
```

The five arguments read like this: *from where*, starting at which index, *to where*, starting at which index, *how many*. In the second call the source and the destination are the same array, and the regions overlap. If we copied naively with a loop from left to right, `log[1]` would overwrite `log[2]`, that would overwrite `log[3]`, and there would be 20 everywhere. `System.arraycopy` guarantees a result as if the data had first gone into a temporary buffer.

Note the price: to insert one element at the beginning, you have to move all the others. Later, in the chapter on collections, you will see that `ArrayList` does exactly this inside: an array with some room to spare, a copy into a larger one, and `arraycopy` on insertion. There is no magic in it.

## A hole in the type system

Finally, a place where Java made a compromise it is still paying for. `String` is a kind of `Object`: everything an `Object` can do, a string can do too. Is `String[]` then a kind of `Object[]`? Java says yes. This property of arrays is called **covariance**. Now watch closely:

```java run jvm throws
String[] names = {"Olha", "Ivan"};
Object[] things = names;        // allowed: String[] is an Object[]
things[0] = "Marko";            // a string into an array of strings, fine
System.out.println(names[0]);
things[1] = 42;                 // the compiler says nothing...
System.out.println(names[1]);
```
```output
Marko
Exception in thread "main" java.lang.ArrayStoreException: java.lang.Integer
	at SnippetRunner.main(SnippetRunner.java:21)
```

From the compiler's point of view everything is legal: `things` has type `Object[]`, and the number 42 can be treated as an object. But what is really there is an array of strings, and if the write went through, `names[1]`, of type `String`, would suddenly contain a number. To prevent that, an array remembers the true type of its elements, and the JVM checks against it **on every write** of a reference.

Why was this allowed at all? In 1995 Java had no generics, and people wanted a single method that could sort or print *any* array of objects. Covariance made that possible, but a mistake the compiler could have caught turned into an exception at run time. When generics arrived in Java 5, the error was not repeated: a `List<String>` is not a `List<Object>`. The chapter on generics explains exactly why.

> [!TIP]
> Covariance applies only to arrays of references. An `int[]` is neither a `long[]` nor an `Object[]`: its cells hold the numbers themselves, not references, and they cannot be read as anything else. Such code does not compile.

:::quiz
What happens with the code `Object[] box = new Integer[2]; box[0] = "x";`?
- [ ] It does not compile: an `Integer[]` cannot be assigned to a variable of type `Object[]`
- [ ] It does not compile: a string cannot be written into `box[0]`
- [x] It compiles, but the write throws `ArrayStoreException`
- [ ] It works: an `Object[]` array can hold any object
! To the compiler both lines are legal: arrays are covariant, and a string is an `Object`. But the actual array remembers that it was created for `Integer`, and the JVM refuses the write. The last option would be right for `new Object[2]`: what decides is the type of the array created, not the type of the variable.
:::

:::exercise Carousel
Complete the method `rotate` so that it returns a **new** array in which all elements are shifted `k` positions to the right in a circle: those that fall off the end reappear at the beginning. The original array must not change. The number `k` is not negative, but it may be larger than the length of the array.

For example, `{1, 2, 3, 4, 5}` rotated by 2 becomes `{4, 5, 1, 2, 3}`. The `main` method already prints everything required; you do not need to change it.

@hint The element with index `i` has to land at position `i + k`. And if that number is out of bounds?
@hint The remainder `(i + k) % a.length` brings the index back to the start of the circle.
@hint Or two calls to `System.arraycopy`: the tail of length `k % a.length` goes to the beginning, the rest after it.

```java starter
import java.util.Arrays;

public class Main {
    static int[] rotate(int[] a, int k) {
        int[] result = new int[a.length];
        // TODO: fill result
        return result;
    }

    public static void main(String[] args) {
        int[] data = {1, 2, 3, 4, 5};
        System.out.println(Arrays.toString(rotate(data, 2)));
        System.out.println(Arrays.toString(rotate(data, 0)));
        System.out.println(Arrays.toString(rotate(data, 13)));
        System.out.println(Arrays.toString(data));
    }
}
```
```java solution
import java.util.Arrays;

public class Main {
    static int[] rotate(int[] a, int k) {
        int[] result = new int[a.length];
        for (int i = 0; i < a.length; i++) {
            result[(i + k) % a.length] = a[i];
        }
        return result;
    }

    public static void main(String[] args) {
        int[] data = {1, 2, 3, 4, 5};
        System.out.println(Arrays.toString(rotate(data, 2)));
        System.out.println(Arrays.toString(rotate(data, 0)));
        System.out.println(Arrays.toString(rotate(data, 13)));
        System.out.println(Arrays.toString(data));
    }
}
```
```output
[4, 5, 1, 2, 3]
[1, 2, 3, 4, 5]
[3, 4, 5, 1, 2]
[1, 2, 3, 4, 5]
```
:::

## Summary

- An array is a run of equal-sized elements lying one after another in memory. Hence O(1) access, a single element type and a fixed length.
- An index is a distance from the start, so the first is 0 and the last is `length - 1`. The JVM always catches an index out of bounds.
- A new array is filled with zeros, `false` or `null`.
- An array variable holds a reference. Assignment copies the reference; `clone()` and `System.arraycopy` copy the contents. Elements that are references themselves still point to shared objects.
- Arrays of objects are covariant, so a type error is sometimes caught not by the compiler but by an `ArrayStoreException`.

An element of an array can be anything, including another array. Where that leads, and why the speed of a program can depend on nothing but the order of traversal, is the subject of the next lesson.
