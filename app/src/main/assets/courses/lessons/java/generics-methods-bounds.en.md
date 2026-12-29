# Generic methods and bounds

We need a method that returns the last element of an array. For strings it takes a minute to write: `static String last(String[] items)`. The next day we need the same for `Integer[]`, then for `LocalDate[]`. The body is identical every time, `items[items.length - 1]`, and only the headers differ.

From the previous lesson you know what to do with an unknown type: declare a parameter. But is it worth creating a generic *class* for the sake of one method? There is no object with a state of its own here, nothing to store. The unknown lives exactly as long as a single call lasts. So the parameter, too, should belong to the method.

## A type parameter on a method

```java run
public class Main {
    static <T> T last(T[] items) {
        return items[items.length - 1];
    }

    static <T> void swap(T[] items, int i, int j) {
        T saved = items[i];
        items[i] = items[j];
        items[j] = saved;
    }

    public static void main(String[] args) {
        String[] days = {"Mon", "Tue", "Wed"};
        Integer[] primes = {2, 3, 5, 7};

        String day = last(days);
        int prime = last(primes);
        System.out.println(day + " " + prime);

        swap(days, 0, 2);
        System.out.println(String.join(",", days));
    }
}
```
```output
Wed 7
Wed,Tue,Mon
```

`<T>` goes **before the result type**. In `static <T> T last(T[] items)` the first `<T>` is a declaration ("this method has an unknown type, let us call it T"), and after that `T` is simply used. Leave the declaration out and the compiler will look for a class named `T` and say `cannot find symbol`. That is the most common mistake in people's first generic methods.

A generic method can live in an ordinary class, as here. It can also live in a generic one, and then there are two kinds of parameters: the class's and its own. That is how `withSecond` in our `Pair` worked: `A` and `B` came from the object, while `C` appeared anew with every call.

## Who chooses T

We never wrote down what `T` is. The compiler worked it out by itself, and this mechanism is called **type inference**. It looks at the arguments: `days` has type `String[]`, the parameter is `T[]`, so `T` is `String`. If the arguments are not enough, the place the result goes to comes into play:

```java run
import java.util.*;

public class Main {
    static <T> List<T> listOf(T a, T b) {
        List<T> result = new ArrayList<>();
        result.add(a);
        result.add(b);
        return result;
    }

    public static void main(String[] args) {
        List<String> words = listOf("yes", "no");         // from the arguments
        List<String> nothing = Collections.emptyList();   // from the left side
        List<Number> numbers = listOf(1, 2.5);            // from both
        System.out.println(words + " " + nothing + " " + numbers);

        // naming it explicitly, known as a "type witness"
        System.out.println(Main.<Object>listOf("year", 2004).size());
    }
}
```
```output
[yes, no] [] [1, 2.5]
2
```

The third line is interesting. The arguments are an `Integer` and a `Double`, yet `T` became `Number`, because that is the only option that suits everyone: both arguments are numbers, and the result has to be a `List<Number>`. The compiler gathers **constraints** from all sides and looks for a type that satisfies them together.

The last line shows how to name the type yourself. The argument goes before the method name, and then the dot is mandatory: `Main.<Object>listOf(…)`, `this.<String>parse(…)`. In practice you rarely need it, only when the compiler lacks information or has inferred the wrong thing.

And if there is no common type? Take `pick`, which returns one of its two arguments:

```java compile-fail
class Demo {
    static <T> T pick(T a, T b, boolean first) {
        return first ? a : b;
    }

    static void test() {
        Object any = pick("yes", 1, true);   // fine
        String s = pick("yes", 1, true);     // error
    }
}
```

The first call compiles. Different arguments did not "break" `T`; the compiler simply climbed up to a common ancestor. The second does not: for the result to be a string, `T` would have to be `String`, and a one is not a string. The error message here is as long as your arm, with "inferred type does not conform to upper bound(s)" and some mysterious `INT#1`. Do not be alarmed: the compiler is describing that very common ancestor, "something that is `Serializable`, `Comparable` and a few other things at once". The meaning is always the same: the demands on `T` contradict each other.

> [!NOTE]
> A useful conclusion follows: the signature `<T> void check(T a, T b)` **does not force** the arguments to have the same type. `T` can always become `Object`. The restriction is felt only when `T` is tied to something else: the result type, the element of an array or of a list.

:::quiz
Why does the letter `T` appear twice in a row in `static <T> T last(T[] items)`?
- [ ] The first describes the array, the second its element
- [ ] It is an outdated notation, one would be enough
- [x] `<T>` declares the parameter, and the `T` after it is the result type
- [ ] That is how a method is marked as static
! Declaring and using are different things, like `int x` and `x`. Without `<T>` the compiler would take `T` for a class name and fail to find it. It has nothing to do with `static`: non-static generic methods are written the same way.
:::

## When any type is too many

Let us write a harder method: the largest element of an array.

```java compile-fail
class Demo {
    static <T> T max(T[] items) {
        T best = items[0];
        for (T item : items) {
            if (item.compareTo(best) > 0) best = item;
        }
        return best;
    }
}
```

```text
error: cannot find symbol
            if (item.compareTo(best) > 0) best = item;
                    ^
  symbol:   method compareTo(T)
  location: variable item of type T
  where T is a type-variable:
    T extends Object declared in method <T>max(T[])
```

Read the last line of the message: `T extends Object`. That is what the compiler knows about `T`: it is some object. So you may call only what every object has: `toString`, `equals`, `hashCode`. And the compiler is right! Our header promises to work with *any* type, including an array of cats that nobody ever taught to compare themselves.

So the promise has to be narrowed: "any type will do *that knows how to compare itself*". This is a **bound**, and it is written with the word `extends`:

```java run
public class Main {
    static <T extends Comparable<T>> T max(T[] items) {
        T best = items[0];
        for (T item : items) {
            if (item.compareTo(best) > 0) best = item;
        }
        return best;
    }

    static <T extends Number> double sum(T[] items) {
        double total = 0;
        for (T item : items) total += item.doubleValue();
        return total;
    }

    public static void main(String[] args) {
        System.out.println(max(new Integer[] {3, 41, 7}));
        System.out.println(max(new String[] {"oak", "yew", "elm"}));
        System.out.println(sum(new Integer[] {3, 41, 7}));
        System.out.println(sum(new Double[] {0.5, 0.25}));
    }
}
```
```output
41
yew
51.0
0.75
```

A bound works in both directions. Inside the method it **grants rights**: if `T extends Number`, then `doubleValue()` is certainly there. Outside it **imposes duties**: `sum(new String[] {"a"})` does not compile, because a string is not a number. It is the same contract as the types of ordinary parameters, only one level up. Mind you, a bound says nothing about the contents of the array: given an empty one, `max` will crash on `items[0]`, and a requirement like that you can only describe in the documentation or check yourself.

The word `extends` here means "is a subtype of", so it is written for classes and interfaces alike. `T implements Comparable` is a syntax error.

### Why Comparable<T> and not just Comparable

At first sight the bound `<T extends Comparable<T>>` looks like a snake biting its own tail: `T` is defined in terms of `T`. Let us read it aloud: "any type `T` that can be compared *with others of its own kind*". `Integer` implements `Comparable<Integer>`, so it qualifies. `String` implements `Comparable<String>`, so it qualifies. But a record `Cat` that implements nothing is turned away before the program even starts, and in the message you will see both halves of the contradiction:

```text
reason: inference variable T has incompatible bounds
    upper bounds: Comparable<T>
    lower bounds: Cat
```

The upper bound is what the method demands, the lower one is what you passed. Bounds like this are called **recursive**. Had we written the raw `Comparable`, the method would accept an array with strings and numbers mixed together and crash during the comparison. The recursive bound rules out exactly that.

> [!DEEP]
> The same trick sits at the very heart of the language: every enum implicitly extends the class `Enum<E extends Enum<E>>`. Thanks to it, `compareTo` in `Day` accepts only a `Day`, and the compiler will not let you compare a day of the week with a colour. The trick even has a name of its own, *F-bounded polymorphism*.

:::quiz
Why can `max` with the bound `<T extends Comparable<T>>` not be called for an `Object[]`?
- [x] `Object` does not implement `Comparable<Object>`, so it fails the condition
- [ ] Arrays of type `Object[]` cannot be passed to generic methods
- [ ] It can, but the call to `compareTo` throws an exception at run time
- [ ] `Object` is not `final`
! A bound is a requirement on the type argument, and the compiler checks it. It never gets as far as running. `Object[]` arrays as such do not bother generic methods: `last(new Object[] {1, "a"})` works, because there are no bounds there.
:::

## Several bounds

Sometimes one requirement is not enough. Say we are looking for the longest text and, among equally long ones, the first in alphabetical order. We need both a length and a comparison. Bounds are joined with `&`:

```java run
public class Main {
    static <T extends CharSequence & Comparable<T>> T longest(T[] items) {
        T best = items[0];
        for (T item : items) {
            int byLength = Integer.compare(item.length(), best.length());
            if (byLength > 0
                    || byLength == 0 && item.compareTo(best) < 0) {
                best = item;
            }
        }
        return best;
    }

    public static void main(String[] args) {
        String[] rivers = {"Dnipro", "Tysa", "Desna", "Dnister", "Danube"};
        System.out.println(longest(rivers));
        System.out.println(longest(new String[] {"pine", "lime", "palm"}));
    }
}
```
```output
Dnister
lime
```

`CharSequence` is the interface of everything that is a sequence of characters; `length()` came from there. `compareTo` came from `Comparable<T>`. The compiler sees `T` as a type that has the methods of both.

The rules are simple. There can be at most one class among the bounds (Java has no multiple inheritance of classes), and it must come **first**. Interfaces can be as many as you like. The separator is `&`, not a comma: a comma separates different parameters, as in `<K, V>`.

## Bounds on a class

All of this applies to the parameters of a class too. A range makes sense only for something that can be compared, and the declaration is the right place for that knowledge:

```java run
public class Main {
    record Range<T extends Comparable<T>>(T from, T to) {
        Range {
            if (from.compareTo(to) > 0) {
                throw new IllegalArgumentException("start is after end");
            }
        }

        static <T extends Comparable<T>> Range<T> single(T point) {
            return new Range<>(point, point);
        }

        boolean contains(T value) {
            return value.compareTo(from) >= 0 && value.compareTo(to) <= 0;
        }
    }

    public static void main(String[] args) {
        Range<Integer> adult = new Range<>(18, 120);
        System.out.println(adult.contains(17) + " " + adult.contains(18));

        Range<String> shelf = new Range<>("A", "H");
        System.out.println(shelf.contains("Byron"));
        System.out.println(Range.single(5).contains(5));
    }
}
```
```output
false true
true
true
```

We described the rule once and got a range of numbers, strings, versions. (For `LocalDate` this bound turns out to be slightly too strict; the next lesson shows why and how to relax it.) Compare that with `Object`, where every method would begin with a check and a cast.

### Why single has a <T> of its own

Look at `static <T extends Comparable<T>> Range<T> single(T point)`. Why declare the parameter a second time when the record already has one? Let us try without it:

```java compile-fail
class Box<T> {
    static T lastValue;

    static Box<T> empty() {
        return new Box<>();
    }
}
```

```text
error: non-static type variable T cannot be referenced from a static context
```

The class parameter `T` becomes known when an *object* appears: in a `Box<String>` it is one thing, in a `Box<Integer>` another. Static members, though, exist without objects, one per class. What would `T` be in the shared field `lastValue` if a box with a string and a box with a number existed at the same time? There is no answer, so the compiler forbids it.

None of this stops a static method from having a parameter *of its own*, determined anew with every call. It may be called `T` as well, but it is a different variable that merely shares the name. That is how static factories are written, and you see them every day: `List.of(…)` is declared as `static <E> List<E> of(E e1, …)`.

> [!WARNING]
> In a *non-static* method a stray `<T>` is a treacherous mistake. If you write `<T> void put(T value)` inside the class `Box<T>`, the method declares a new `T` that shadows the class's one. Then the line `this.value = value` fails to compile with the astonishing explanation `T#1 cannot be converted to T#2`. When you see that, look for a superfluous declaration.

:::quiz
Which declaration is correct if `T` must be a subclass of the class `Shape` and also be comparable?
- [ ] `<T extends Comparable<T> & Shape>`
- [ ] `<T extends Shape, Comparable<T>>`
- [ ] `<T extends Shape implements Comparable<T>>`
- [x] `<T extends Shape & Comparable<T>>`
! Bounds are joined with `&`, and a class among them has to come first. A comma would begin the declaration of a second parameter, and the word `implements` does not exist in bounds.
:::

:::exercise Clamp and check
Write two generic methods for types that can be compared with their own kind:

- `clamp(value, low, high)` returns `value` if it lies between `low` and `high`, and the nearer limit otherwise;
- `isSorted(items)` returns `true` if every element of the array is not less than the one before it.

Both have to work for numbers and for strings. The method `main` is ready, there is no need to change it.

@hint The declaration begins like this: `static <T extends Comparable<T>> T clamp(T value, T low, T high)`.
@hint `a.compareTo(b) < 0` means "a is less than b".
@hint In `isSorted`, start the loop at index 1 and compare `items[i - 1]` with `items[i]`. Found a violation? `return false` at once.

```java starter
public class Main {
    // TODO: add the bounds and the bodies
    static <T> T clamp(T value, T low, T high) {
        return value;
    }

    static <T> boolean isSorted(T[] items) {
        return true;
    }

    public static void main(String[] args) {
        System.out.println(clamp(150, 0, 100));
        System.out.println(clamp(-3, 0, 100));
        System.out.println(clamp("pear", "cherry", "plum"));
        System.out.println(isSorted(new Integer[] {1, 2, 2, 9}));
        System.out.println(isSorted(new String[] {"b", "a"}));
    }
}
```
```java solution
public class Main {
    static <T extends Comparable<T>> T clamp(T value, T low, T high) {
        if (value.compareTo(low) < 0) return low;
        if (value.compareTo(high) > 0) return high;
        return value;
    }

    static <T extends Comparable<T>> boolean isSorted(T[] items) {
        for (int i = 1; i < items.length; i++) {
            if (items[i - 1].compareTo(items[i]) > 0) return false;
        }
        return true;
    }

    public static void main(String[] args) {
        System.out.println(clamp(150, 0, 100));
        System.out.println(clamp(-3, 0, 100));
        System.out.println(clamp("pear", "cherry", "plum"));
        System.out.println(isSorted(new Integer[] {1, 2, 2, 9}));
        System.out.println(isSorted(new String[] {"b", "a"}));
    }
}
```
```output
100
0
pear
true
false
```
:::

## Summary

- A method's parameter is declared before the result type: `static <T> T last(T[] items)`. It lives for one call.
- The compiler infers the type argument from the arguments and from where the result goes. When necessary, you name it explicitly: `Main.<Object>listOf(…)`.
- An unbounded `T` knows only the methods of `Object`. A bound `T extends …` gives the method new abilities and makes the caller meet the condition.
- `<T extends Comparable<T>>` reads "comparable with others of its own kind".
- There can be several bounds, joined with `&`, the class first. Static members have no access to the class parameter; they need their own.

Now try passing a `List<Integer>` where a `List<Number>` is expected. It does not work, and in the next lesson we will find out why that is right and what to do about it.
