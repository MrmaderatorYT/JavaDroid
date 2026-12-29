# The Arrays class: sorting, searching, comparing

You have to find one person in a phone book of a million entries. If the entries are in no particular order, you will look through half a million on average. If they are ordered by surname, twenty checks are enough: open the middle each time and discard half. Order in the data turns "slow" into "instant", which is why sorting is perhaps the most studied problem in computer science.

In Java, ready-made sorting, searching and other array operations live in the class `java.util.Arrays`. First we will write three sorts ourselves, to get a feel for what we are paying for, and then see what the library offers and where its traps are.

## Bubble sort: the first thing that comes to mind

The idea: walk through the array, compare neighbours and swap them if they are in the wrong order. In one pass the largest number "bubbles up" to the end. Repeat while there is something to swap.

```java run
int[] a = {5, 1, 4, 2, 8, 3};

for (int end = a.length - 1; end > 0; end--) {
    boolean swapped = false;
    for (int i = 0; i < end; i++) {
        if (a[i] > a[i + 1]) {
            int tmp = a[i];
            a[i] = a[i + 1];
            a[i + 1] = tmp;
            swapped = true;
        }
    }
    System.out.println(Arrays.toString(a));
    if (!swapped) break;        // no swaps: already sorted
}
```
```output
[1, 4, 2, 5, 3, 8]
[1, 2, 4, 3, 5, 8]
[1, 2, 3, 4, 5, 8]
[1, 2, 3, 4, 5, 8]
```

Let us count the work. The first pass makes `n - 1` comparisons, the second `n - 2`, and so on. The sum is n(n − 1)/2, roughly half of n². We say that the algorithm has *O(n²)* complexity: ten times the data means a hundred times the work. For a thousand elements that is half a million comparisons, for a million it is five hundred billion.

## Insertion sort: how you hold your cards

A card player holds sorted cards, takes the next one and puts it in its place, moving the larger ones to the right. **Insertion sort** does the same:

```java run
int[] a = {5, 1, 4, 2, 8, 3};

for (int i = 1; i < a.length; i++) {
    int card = a[i];
    int j = i - 1;
    while (j >= 0 && a[j] > card) {
        a[j + 1] = a[j];        // move the larger card right
        j--;
    }
    a[j + 1] = card;
    System.out.println("took " + card + ": " + Arrays.toString(a));
}
```
```output
took 1: [1, 5, 4, 2, 8, 3]
took 4: [1, 4, 5, 2, 8, 3]
took 2: [1, 2, 4, 5, 8, 3]
took 8: [1, 2, 4, 5, 8, 3]
took 3: [1, 2, 3, 4, 5, 8]
```

In the worst case, when the data is in reverse order, this too is O(n²). But look at the step with the eight: the card is already in place, and a single comparison was enough. On almost sorted data insertion sort takes O(n), and on short arrays it beats "smarter" algorithms because it is so simple. Remember this; the library will make use of it.

## Merging: divide and conquer

Can we do better than n²? Notice one thing: two rows that are **already sorted** are very easy to join. Look at the first elements of both, take the smaller, repeat. Each element is taken once, so this is O(n).

And where do we get sorted rows? A single element is always sorted! We merge ones into pairs, pairs into fours, fours into eights:

```text
[5] [1] [4] [2] [8] [3] [7] [6]
   ↘↙      ↘↙      ↘↙      ↘↙
[ 1  5] [ 2  4] [ 3  8] [ 6  7]
       ↘↙              ↘↙
[ 1  2  4  5]   [ 3  6  7  8]
             ↘↙
[ 1  2  3  4  5  6  7  8]
```

On each level we work with all `n` elements, and there are as many levels as the number of times you can double one before reaching `n`, that is, log₂n. Together that is *O(n log n)*. Let us write both algorithms so that they return the number of comparisons, and hold a contest:

```java run
import java.util.Arrays;

public class Main {
    static long insertionSort(int[] a) {
        long comparisons = 0;
        for (int i = 1; i < a.length; i++) {
            int card = a[i];
            int j = i - 1;
            while (j >= 0) {
                comparisons++;
                if (a[j] <= card) break;
                a[j + 1] = a[j];
                j--;
            }
            a[j + 1] = card;
        }
        return comparisons;
    }

    static long mergeSort(int[] a) {
        long comparisons = 0;
        int[] buffer = new int[a.length];
        for (int size = 1; size < a.length; size *= 2) {
            for (int left = 0; left < a.length; left += 2 * size) {
                int middle = Math.min(left + size, a.length);
                int right = Math.min(left + 2 * size, a.length);
                int i = left;
                int j = middle;
                for (int k = left; k < right; k++) {
                    boolean takeLeft;
                    if (i == middle) takeLeft = false;
                    else if (j == right) takeLeft = true;
                    else {
                        comparisons++;
                        takeLeft = a[i] <= a[j];
                    }
                    buffer[k] = takeLeft ? a[i++] : a[j++];
                }
            }
            System.arraycopy(buffer, 0, a, 0, a.length);
        }
        return comparisons;
    }

    public static void main(String[] args) {
        for (int n : new int[]{16, 128, 1024, 8192}) {
            int[] data = new int[n];
            for (int i = 0; i < n; i++) data[i] = n - i;   // the worst case
            int[] copy = data.clone();
            long slow = insertionSort(data);
            long fast = mergeSort(copy);
            System.out.println(n + ": insertion " + slow + ", merge " + fast
                    + ", same: " + Arrays.equals(data, copy));
        }
    }
}
```
```output
16: insertion 120, merge 32, same: true
128: insertion 8128, merge 448, same: true
1024: insertion 523776, merge 5120, same: true
8192: insertion 33550336, merge 53248, same: true
```

On 16 elements the difference is laughable. On eight thousand it is already a factor of 630, and it only grows from there. The price of speed is a buffer the size of the whole array.

| Algorithm | Best | Worst | Extra memory |
|---|---|---|---|
| Bubble | O(n) | O(n²) | O(1) |
| Insertion | O(n) | O(n²) | O(1) |
| Merge | O(n log n) | O(n log n) | O(n) |

> [!DEEP]
> With comparisons alone you cannot sort faster than O(n log n). The elements can be arranged in n! ways, and each comparison answers "yes" or "no", so in the worst case it rules out no more than half of them. To be left with one, you need at least log₂(n!) answers, a quantity of the order of n log n.

## What Arrays.sort does

In a real program you write a single line: `Arrays.sort(a)`. Inside there are **two different algorithms**:

- For primitives (`int[]`, `double[]`…) it is dual-pivot quicksort. It splits the array into three parts: smaller than both pivots, between them, and larger than both. It usually needs no copy of the array. It finishes short pieces with insertion sort, and if the data is nasty, it switches to another algorithm so as not to slide into O(n²).
- For objects (`String[]` and others) it is TimSort, a blend of merging and insertion. It looks for runs that are already sorted and merges them. The longer such runs are, the less work there is: an array that is already sorted takes it O(n). In practice this pays off, because real data is rarely completely shuffled.

Why not just one? It is about **stability**. A stable sort does not reorder elements that are considered equal. For numbers it does not matter: you cannot tell one five from another. For objects it does:

```java run
String[] words = {"lion", "cat", "bee", "fox", "wolf", "duck"};

Arrays.sort(words);
System.out.println(Arrays.toString(words));

Arrays.sort(words, Comparator.comparingInt(String::length));
System.out.println(Arrays.toString(words));

Integer[] numbers = {3, 1, 2};
Arrays.sort(numbers, Comparator.reverseOrder());
System.out.println(Arrays.toString(numbers));
```
```output
[bee, cat, duck, fox, lion, wolf]
[bee, cat, fox, duck, lion, wolf]
[3, 2, 1]
```

The second argument is a **comparator**, a rule for comparing. Here it says "compare by length"; we will learn to write our own in the chapters on objects and lambdas. Look at the second line: words of the same length kept their alphabetical order from the first sort. Thanks to stability you can sort by several criteria in turn, starting with the least important. TimSort and merge sort are stable, quicksort is not.

A comparator works only with objects, so an `int[]` cannot be put into reverse order this way. Either use an `Integer[]`, or sort in ascending order and reverse.

> [!WARNING]
> Strings are compared by character codes, not alphabetically. In Unicode a capital `Z` comes before a small `a`, and the Ukrainian `І` comes before `А`, although in the alphabet it stands much later. So `Arrays.sort` puts "Zoe" before "anna" and "Іван" before "Андрій". For true alphabetical order there is the class `java.text.Collator`; for Ukrainian names it is `Arrays.sort(names, Collator.getInstance(Locale.forLanguageTag("uk")))`.

:::quiz
A results table has to be ordered by score, and players with equal scores by name. All you have is a stable sort by one criterion. In what order do you call it?
- [ ] First by score, then by name
- [x] First by name, then by score
- [ ] It makes no difference: a stable sort gives the same result
- [ ] It cannot be done with two calls
! The last sort determines the main order, and players with equal scores stay in the order they were in, that is, by name. Do it the other way round, and the name becomes the main criterion while scores only order namesakes.
:::

## Binary search and the negative answer

Searching by halving is called **binary search** and takes O(log n): `Arrays.binarySearch`. There is one condition: the array must be **already sorted**. The answer for a missing element is surprising at first:

```java run
int[] a = {10, 20, 30, 40, 50};

System.out.println(Arrays.binarySearch(a, 40));
System.out.println(Arrays.binarySearch(a, 35));
System.out.println(Arrays.binarySearch(a, 5));

int result = Arrays.binarySearch(a, 35);
if (result < 0) {
    int place = -result - 1;
    System.out.println("35 is missing, its place: " + place);
}
```
```output
3
-4
-1
35 is missing, its place: 3
```

The method could simply return −1, but while searching it has already learned something useful: **where to insert** the element so as not to break the order. It would be a shame to throw that away, so the answer is encoded as `-(place) - 1`. Why the extra minus one? Because the place may be zero, and in integers `-0` cannot be told from `0`, that is, from "found at index 0". The shift guarantees that any failure is negative.

If the array is not sorted, there is no exception. There is a meaningless answer: the search may discard the half in which the element actually lies.

> [!DEEP]
> The natural way to compute the middle of a range is `(low + high) / 2`. That is how it was written in `java.util.Arrays` too, and the bug lived there for about nine years, until 2006. On arrays of more than a billion elements the sum `low + high` overflows an `int` and becomes negative. Now it says `(low + high) >>> 1`: the unsigned shift treats the result as a positive number. `low + (high - low) / 2` gives the same protection.

## Fill, copy, compare

The rest of the class is small, useful methods:

```java run jvm
int[] a = new int[5];
Arrays.fill(a, 7);
System.out.println(Arrays.toString(a));

int[] longer = Arrays.copyOf(a, 7);
int[] middle = Arrays.copyOfRange(new int[]{1, 2, 3, 4, 5}, 1, 4);
System.out.println(Arrays.toString(longer) + " " + Arrays.toString(middle));

int[] x = {1, 2, 3, 4};
int[] y = {1, 2, 9, 4};
System.out.println(x.equals(y) + " " + x.equals(x.clone()));
System.out.println(Arrays.equals(x, x.clone()));
System.out.println("first difference: " + Arrays.mismatch(x, y));
System.out.println("identical: " + Arrays.mismatch(x, x.clone()));
System.out.println("order: " + Arrays.compare(x, y));
```
```output
[7, 7, 7, 7, 7]
[7, 7, 7, 7, 7, 0, 0] [2, 3, 4]
false false
true
first difference: 2
identical: -1
order: -1
```

(The methods `mismatch` and `compare` appeared in Java 9, so older versions of Android do not have them, and this example is run by HotSpot.)

`copyOf` can both cut off and pad with zeros, so it is the convenient way to "enlarge" an array. In `copyOfRange`, as everywhere in Java, the start is included in the range and the end is not.

Pay attention to `x.equals(x.clone())`. Arrays do have an `equals` method, but it compares references, just like `==`. Only `Arrays.equals` compares contents, and for nested arrays `Arrays.deepEquals`.

## The asList trap

The method `Arrays.asList` wraps an array in a list. Lists get a chapter of their own; for now it is enough to know that `size()` returns the number of elements. Let us try it:

```java run
Integer[] boxed = {1, 2, 3};
int[] primitive = {1, 2, 3};

System.out.println(Arrays.asList(boxed).size());
System.out.println(Arrays.asList(primitive).size());

List<Integer> view = Arrays.asList(boxed);
view.set(0, 100);
System.out.println(boxed[0]);
```
```output
3
1
100
```

The one on the second line is not a misprint. A list in Java can hold only objects. An `Integer[]` is an array of objects, and its elements become the elements of the list. An `int` is not an object, but the `int[]` **array** itself is. So we get a list of one element, and that element is the entire array. Because of this `Arrays.asList(primitive).contains(2)` always says `false`, and the compiler does not warn you.

The last line shows the second peculiarity: the list does not copy the data, it looks into the same array. Changes are visible from both sides, but adding or removing an element will not work, because an array does not grow: `add` throws `UnsupportedOperationException`.

:::quiz
`Arrays.binarySearch(a, key)` returned −1. What does that mean for a sorted array `a`?
- [ ] The element is missing, and nothing more can be said
- [ ] The array is empty
- [x] The element is missing, and it should be inserted at the beginning
- [ ] The element is the last one, counting from the end
! −1 = −(0) − 1, so the insertion point is 0. An empty array gives −1 too, but so does any array whose elements are all greater than `key`. Java has no counting from the end as in Python.
:::

:::exercise First among equals
If an array contains equal elements, `Arrays.binarySearch` does not promise which of them it will find. Write a method `lowerBound(a, key)` that, for a sorted array, returns the index of the **first** element not less than `key`. If all elements are smaller, it returns `a.length`. Work by halving, not with an ordinary loop.

The program prints four answers and then the number of twos in the array: it is easy to find as the difference of two such bounds.

@hint Keep the bounds `low = 0` and `high = a.length` (exactly so, without minus one): the answer always lies between `low` and `high` inclusive.
@hint If `a[mid] < key`, the answer is further right: `low = mid + 1`. Otherwise `mid` may still be the answer: `high = mid`.
@hint The loop ends when `low == high`.

```java starter
public class Main {
    static int lowerBound(int[] a, int key) {
        int low = 0;
        int high = a.length;
        // TODO: halve the range while low < high
        return low;
    }

    public static void main(String[] args) {
        int[] a = {1, 2, 2, 2, 5, 8, 8, 9};
        System.out.println(lowerBound(a, 2));
        System.out.println(lowerBound(a, 6));
        System.out.println(lowerBound(a, 0));
        System.out.println(lowerBound(a, 100));
        System.out.println("twos: " + (lowerBound(a, 3) - lowerBound(a, 2)));
    }
}
```
```java solution
public class Main {
    static int lowerBound(int[] a, int key) {
        int low = 0;
        int high = a.length;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (a[mid] < key) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    public static void main(String[] args) {
        int[] a = {1, 2, 2, 2, 5, 8, 8, 9};
        System.out.println(lowerBound(a, 2));
        System.out.println(lowerBound(a, 6));
        System.out.println(lowerBound(a, 0));
        System.out.println(lowerBound(a, 100));
        System.out.println("twos: " + (lowerBound(a, 3) - lowerBound(a, 2)));
    }
}
```
```output
1
5
0
8
twos: 3
```
:::

## Summary

- Bubble and insertion sort cost O(n²), merge sort O(n log n). On small and almost sorted data insertion sort is still good, which is why it lives inside the library sorts.
- `Arrays.sort` uses quicksort for primitives and the stable TimSort for objects.
- `binarySearch` needs a sorted array, and a negative answer `r` tells you the insertion point: `-r - 1`.
- Contents are compared by `Arrays.equals`, `deepEquals`, `mismatch` and `compare`; the array's own `equals` method compares only references.
- `Arrays.asList(int[])` gives a list of one element, and `asList` of an array of objects looks into that same array.

There is one more sequence you work with every day, even if you do not think of it as an array: text. Next we look at how `String` is built and why it cannot be changed.
