# Wrapper classes and autoboxing

Can there be two numbers for which all of this is true at once: the first is not greater than the second, the first is not less than the second, and they are not equal? A mathematician will say no. Java begs to differ:

```java run jvm
Integer a = 1000;
Integer b = 1000;
System.out.println(a <= b);
System.out.println(a >= b);
System.out.println(a != b);
```
```output
true
true
true
```

Replace 1000 with 100, and the third line becomes `false`. To work out how the trick is done, we need to meet the type `Integer`, which looks so much like `int` and is so different from it.

## Two worlds

Java has lived in two worlds since birth. **Primitives** (`int`, `double`, `boolean` and five more) are bare values. They have no methods, they are never `null`, and they lie directly in the variable. **Objects** live on the heap and have a class and methods, while the variable holds only a reference.

The split was made for speed: in 1995, creating an object for every number would have been wasteful. But it came at a price. Lists, sets and dictionaries are written to store *anything*, and in Java "anything" means `Object`. An `int` is not an object, so it cannot be put into a list.

The bridge between the worlds is the eight **wrapper classes**. Each contains exactly one field with a primitive inside:

| Primitive | Wrapper | Primitive | Wrapper |
|---|---|---|---|
| `byte` | `Byte` | `float` | `Float` |
| `short` | `Short` | `double` | `Double` |
| `int` | `Integer` | `char` | `Character` |
| `long` | `Long` | `boolean` | `Boolean` |

Remember the two exceptions to the rule "just capitalise it": `Integer` and `Character`. All the wrappers are `final` and immutable, like `String`. You cannot "increase" an `Integer`, you can only get a different one.

## The compiler does the boxing for you

Before Java 5 crossing between the worlds was done by hand: `new Integer(5)` one way, `x.intValue()` the other. Now the compiler writes it in for you: `Integer.valueOf(5)` one way, the same old `intValue()` the other. Turning a primitive into a wrapper is called **boxing**, the reverse is **unboxing**, and when it happens by itself, **autoboxing**.

```java
List<Integer> ages = new ArrayList<>();
ages.add(18);              // ages.add(Integer.valueOf(18));
int first = ages.get(0);   // int first = ages.get(0).intValue();
Integer next = ages.get(0) + 1;
// Integer next = Integer.valueOf(ages.get(0).intValue() + 1);
```

The last line has two conversions for a single addition. There is no arithmetic for `Integer`: the numbers are unboxed, added as `int`s, and the result is boxed again.

This rule explains half of our trick. The operators `<=` and `>=` make sense only for numbers, so both operands are unboxed, and 1000 is compared with 1000. But `==` and `!=` already have a meaning for two *references*: "is this the same object". Nothing needs unboxing, and Java compares addresses. Two boxings gave two objects, hence `a != b`.

```text
 stack             heap
┌─────┐          ┌───────────────┐
│ a ──┼─────────►│ Integer  1000 │
├─────┤          └───────────────┘
│ b ──┼─────────►┌───────────────┐
└─────┘          │ Integer  1000 │
                 └───────────────┘
```

If at least one operand is a primitive, unboxing does take place: `a == 1000` gives `true`.

## The cache that hides mistakes

That leaves the other half: why does everything "work" with 100?

```java run jvm
Integer a = 127, b = 127;
Integer c = 128, d = 128;
System.out.println(a == b);
System.out.println(c == d);
System.out.println(c.equals(d));

Long big = 127L;
System.out.println(big.equals(127));
System.out.println(big.equals(127L));
```
```output
true
false
true
false
true
```

Small numbers turn up everywhere in programs: counters, indices, ages. To avoid creating a million identical fives, `Integer.valueOf` keeps a ready-made array of objects for the values **from −128 to 127** and returns a shared one. That is allowed precisely because wrappers are immutable. For 128 a new object is duly created.

`Byte`, `Short` and `Long` have the same kind of cache, while `Character` caches characters with codes 0–127. `Boolean` has exactly two ready-made objects. `Float` and `Double` have no cache.

The consequence is nasty: code with `==` passes every test on small numbers and breaks when customer number 128 appears in the database. Hence a rule without exceptions: *compare wrappers with* `equals`.

The last two lines of the example show another subtlety. In wrappers, `equals` demands *the same class*. The literal `127` is boxed into an `Integer`, and to a `Long` an `Integer` is a stranger, whatever number it holds. If a dictionary has `Long` keys and you look up `map.get(5)`, you will find nothing.

> [!DEEP]
> In HotSpot the upper limit of the `Integer` cache can be raised with the `-XX:AutoBoxCacheMax` option; the lower one is always −128. The language specification guarantees shared objects only for constants in the range −128…127 and does not forbid caching more. So outside the cache `==` is unreliable in both directions: nobody promised you `false` either.

:::quiz
What does `Integer x = 200; int y = 200; Integer z = 200; System.out.println((x == y) + " " + (x == z));` print?
- [ ] `true true`
- [x] `true false`
- [ ] `false false`
- [ ] `false true`
! The first comparison involves the primitive `y`, so `x` is unboxed and numbers are compared. In the second both operands are references, 200 lies outside the cache, and so these are two different objects.
:::

## Unboxing nothing

A wrapper is a reference, and a reference can be `null`. A primitive cannot. What happens on the way across?

```java run jvm throws
import java.util.HashMap;
import java.util.Map;

public class Main {
    public static void main(String[] args) {
        Map<String, Integer> stock = new HashMap<>();
        stock.put("tea", 12);

        int coffee = stock.get("coffee");
        System.out.println(coffee);
    }
}
```
```output
Exception in thread "main" java.lang.NullPointerException: Cannot invoke "java.lang.Integer.intValue()" because the return value of "java.util.Map.get(Object)" is null
	at Main.main(Main.java:9)
```

A strange exception: there is no `intValue()` anywhere on line nine. The compiler wrote it in. There is no coffee in the dictionary, `get` returned `null`, and nothing cannot be unboxed. When you see a `NullPointerException` on a line where "nothing could possibly be null", look for hidden unboxing.

The cure is an explicit decision about what to do when there is no value. For a dictionary the handiest is `stock.getOrDefault("coffee", 0)`.

> [!WARNING]
> The ternary operator can unbox where you least expect it. In the expression `Integer r = found ? 1 : value;`, where `value` is of type `Integer` and is `null`, the "primitive" and "wrapper" branches are reduced to `int`. So when `found` is false, `value` gets unboxed and the program crashes, even though the result is assigned to a wrapper.

On the other hand, a `null` in a wrapper can be useful: it can say "unknown". A field `Integer age` distinguishes "age not given" from "newborn baby", and `int age` does not.

## The price of a capital letter

Boxing is convenient precisely because you do not notice it. That is also what makes it dangerous for speed. Let us compare two loops that differ by a single word:

```java run
int n = 5_000_000;

long start = System.nanoTime();
long fast = 0;
for (int i = 0; i < n; i++) fast += i;
long primitiveTime = System.nanoTime() - start;

start = System.nanoTime();
Long slow = 0L;
for (int i = 0; i < n; i++) slow += i;
long boxedTime = System.nanoTime() - start;

System.out.println(fast + " " + slow);
System.out.println("long: " + primitiveTime / 1_000_000 + " ms");
System.out.println("Long: " + boxedTime / 1_000_000 + " ms");
```
```output any
12499997500000 12499997500000
long: 4 ms
Long: 27 ms
```

The line `slow += i` expands into `slow = Long.valueOf(slow.longValue() + i)`. We throw away the old object and create a new one, nearly five million times over. The optimiser can sometimes remove part of this work, but do not count on it: changing one letter is cheaper.

The difference in memory is even more striking. Let us do the sums for a thousand different numbers greater than 127 (that is, outside the cache) on 64-bit HotSpot with the usual settings: a reference takes 4 bytes, an `Integer` object takes 16 (a 12-byte header and 4 bytes for the number itself).

```text
int[1000]
┌────────┬────┬────┬────┬────┬ ─ ─
│ header │ 700│ 300│ 900│ 400│      16 + 4000 ≈ 4 KB
└────────┴────┴────┴────┴────┴ ─ ─

Integer[1000]
┌────────┬────┬────┬────┬────┬ ─ ─
│ header │  ● │  ● │  ● │  ● │      16 + 4000
└────────┴──┼─┴──┼─┴──┼─┴──┼─┴ ─ ─
            ▼    ▼    ▼    ▼
          ┌───┐┌───┐┌───┐┌───┐
          │700││300││900││400│     + 16,000 ≈ 20 KB
          └───┘└───┘└───┘└───┘
```

Five times as much, and the numbers are scattered over the heap as well. When walking through an `int[]`, the processor reads neighbouring cells from its cache, whereas for an `Integer[]` it has to jump after every reference. We have already seen this effect in the lesson on multidimensional arrays.

The conclusion is not "never use wrappers". For a list of a hundred elements nobody will notice the difference. But for large arrays of numbers and hot loops use primitives, and always declare accumulator variables as primitives.

:::quiz
A method is declared as `static long total(List<Integer> prices)`, and inside it says `Integer sum = 0; for (Integer p : prices) sum += p; return sum;`. Which change is the most useful?
- [ ] Replace `Integer p` with `var p`
- [ ] Return `Long` instead of `long`
- [x] Declare `long sum = 0`
- [ ] Add with `Integer.sum(sum, p)`
! `long sum` removes the boxing at every step and also saves you from `int` overflow on large sums. Returning `Long` would only add boxing, and `Integer.sum` returns an `int` that would have to be boxed again anyway.
:::

## A treasury of useful methods

Wrappers are not only for collections. They are also a home for static methods that have nowhere else to live, since primitives have no methods.

```java run
System.out.println(Integer.parseInt("-42") + 1);
System.out.println(Integer.parseInt("ff", 16));
System.out.println(Integer.toString(255, 2));
System.out.println(Integer.MAX_VALUE);
System.out.println(Character.isLetter('é') + " " + Character.isDigit('7'));
System.out.println(Boolean.parseBoolean("yes"));

try {
    Integer.parseInt("12 UAH");
} catch (NumberFormatException e) {
    System.out.println(e.getMessage());
}
```
```output
-41
255
11111111
2147483647
true true
false
For input string: "12 UAH"
```

There is a pair of similar methods that people constantly confuse. `Integer.parseInt(text)` returns an `int`, while `Integer.valueOf(text)` returns an `Integer`. If the result is going into a primitive variable, use `parseInt`, so as not to box for nothing.

Parsing is strict: an extra space, an empty string or a comma gives a `NumberFormatException`. `Boolean.parseBoolean`, by contrast, checks nothing: `"true"` in any letter case is true, and everything else, even `"yes"` or `"1"`, is a silent `false`.

> [!NOTE]
> In old books you will come across `new Integer(5)`. The wrapper constructors have been deprecated since Java 9 and marked for removal since Java 16. They *always* create a new object, bypassing the cache, and nothing is gained by it.

### Could we do without two worlds?

Project Valhalla is working on it. Its idea is **value classes**: objects without an identity of their own, for which `==` compares the contents, and which the virtual machine may store flat, like primitives, without references and headers. Then `Integer` could become such a class too, and the trick with 1000 would disappear. Java 25, the latest long-term support release, does not have this yet, so for now we live with two worlds and remember to use `equals`.

:::exercise Stocktaking
The warehouse and the accounts department keep separate lists of quantities. `null` means that an item was not counted. The `matches` method has to return how many positions agree. Two `null`s in the same position count as a match too, and `null` against a number is a mismatch.

At the moment the method gives the wrong answer. Fix it so that the program prints `Matched: 4`, and also complete `total`: the sum of the warehouse's non-null quantities as a `long`, without exceptions. The second line must be `Total: 2000003140`.

@hint Positions 0 and 1 look alike, but one is inside the cache and the other is not.
@hint `Objects.equals(a, b)` compares safely even when one or both arguments are `null`.
@hint In `total`, keep an accumulator of type `long` and skip `null` before Java tries to unbox it.

```java starter
public class Main {
    static int matches(Integer[] store, Integer[] books) {
        int count = 0;
        for (int i = 0; i < store.length; i++) {
            if (store[i] == books[i]) count++;
        }
        return count;
    }

    static long total(Integer[] store) {
        return 0;   // TODO
    }

    public static void main(String[] args) {
        Integer[] store = {40, 1500, null, 100, 1500, 2_000_000_000};
        Integer[] books = {40, 1500, null, null, 1499, 2_000_000_000};
        System.out.println("Matched: " + matches(store, books));
        System.out.println("Total: " + total(store));
    }
}
```
```java solution
import java.util.Objects;

public class Main {
    static int matches(Integer[] store, Integer[] books) {
        int count = 0;
        for (int i = 0; i < store.length; i++) {
            if (Objects.equals(store[i], books[i])) count++;
        }
        return count;
    }

    static long total(Integer[] store) {
        long sum = 0;
        for (Integer amount : store) {
            if (amount != null) sum += amount;
        }
        return sum;
    }

    public static void main(String[] args) {
        Integer[] store = {40, 1500, null, 100, 1500, 2_000_000_000};
        Integer[] books = {40, 1500, null, null, 1499, 2_000_000_000};
        System.out.println("Matched: " + matches(store, books));
        System.out.println("Total: " + total(store));
    }
}
```
```output
Matched: 4
Total: 2000003140
```
:::

## Summary

- A wrapper is an immutable object with one primitive inside. You need it where only objects are accepted: in collections and generic classes.
- The compiler writes in `valueOf` and `intValue` by itself; arithmetic, `<` and `>` unbox, while `==` between two wrappers compares references.
- The −128…127 cache masks the mistake with `==`. Compare with `equals` or `Objects.equals`.
- Unboxing `null` gives a `NullPointerException` on a line where no method call is visible.
- An `Integer` takes several times more memory than an `int`. Accumulators in loops should be primitives.

For several lessons in a row we have been writing a constructor, `equals`, `hashCode` and `toString` for every little class. Is it not time to hand that over to the compiler? The next lesson is about records.
