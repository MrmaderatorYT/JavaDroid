# Wildcards ? extends and ? super (PECS)

`Integer` extends `Number`, so wherever a `Number` is expected you can pass an `Integer`. That much we know for certain. Which is why the following code looks flawless, and yet the compiler rejects it:

```java compile-fail
import java.util.*;

class Demo {
    static double sum(List<Number> numbers) {
        double total = 0;
        for (Number n : numbers) total += n.doubleValue();
        return total;
    }

    static void test() {
        List<Integer> marks = new ArrayList<>();
        marks.add(12);
        sum(marks);
    }
}
```

```text
error: incompatible types:
    List<Integer> cannot be converted to List<Number>
        sum(marks);
            ^
```

Surely a list of integers is a list of numbers? In life, yes. In Java, no, and we are about to see that Java is right.

## Why List<Integer> is not a List<Number>

Suppose for a minute that the compiler agreed. Then we could write this:

```java
List<Integer> marks = new ArrayList<>();
List<Number> numbers = marks;    // let us pretend this is allowed
numbers.add(3.14);               // a Double is a Number, fair enough
int first = marks.get(0);        // but there is a Double in there!
```

Every line is logical on its own. `numbers` is a list of numbers, and adding 3.14 to it is perfectly legal. But `numbers` and `marks` are *the same* object, two arrows pointing at one list. Through one of them we put in a `Double`, and through the other we take out an `Integer`. A program without a single cast would crash with a `ClassCastException`, and generics would be good for nothing.

So the trouble is not with reading but with **writing**. You really can *read* a list of integers as a list of numbers. You cannot *put* an arbitrary number into it.

That is why Java chose to be strict: `List<Integer>` and `List<Number>` are unrelated types, however closely related `Integer` and `Number` may be. This is called **invariance**.

```text
   Number                     Object
     ▲                          ▲
     │                          │
  Integer            List<Number>   List<Integer>
                      no link between the two
```

### Arrays, however, allow it

Arrays are older than generics, and they were treated differently. `Integer[]` is a subtype of `Number[]`, so the compiler lets the very same story through:

```java run jvm throws
Integer[] marks = {12, 10};
Number[] numbers = marks;     // arrays may do this
System.out.println("all is well so far");
numbers[0] = 3.14;
```
```output
all is well so far
Exception in thread "main" java.lang.ArrayStoreException: java.lang.Double
	at SnippetRunner.main(SnippetRunner.java:20)
```

An array remembers its own type and checks every write at run time. The mistake is caught, but late, and what is more, you pay for the check even when there are no mistakes. Why was it done this way? Java 1.0 had no generics, but a method like "sort any array of objects" was needed. Without this concession it would have had to be written separately for every type. The need has gone since, but it is too late to change arrays.

## The extends wildcard: reading only

Back to `sum`. It does not need to *add* anything to the list, only to read! We have to tell the compiler so: "give me a list of numbers of *some* kind, and I promise not to put anything into it". For this there is the **wildcard**, a question mark:

```java run
import java.util.*;

public class Main {
    static double sum(List<? extends Number> numbers) {
        double total = 0;
        for (Number n : numbers) total += n.doubleValue();
        return total;
    }

    public static void main(String[] args) {
        List<Integer> marks = new ArrayList<>(List.of(12, 10, 11));
        List<Double> prices = new ArrayList<>(List.of(0.5, 2.25));
        System.out.println(sum(marks));
        System.out.println(sum(prices));
        System.out.println(sum(new ArrayList<Number>()));
    }
}
```
```output
33.0
2.75
0.0
```

`List<? extends Number>` reads like this: "a list of elements of *some unknown type*, about which I know only that it is a subtype of `Number`". It could be a `List<Integer>`, a `List<Double>`, a `List<BigDecimal>` or `List<Number>` itself. Taking things out is safe, because whatever is in there, it is a number. Now let us try to put something in:

```java compile-fail
import java.util.*;

class Demo {
    static void addOne(List<? extends Number> numbers) {
        Number first = numbers.get(0);   // allowed
        numbers.add(1);                  // not allowed
    }
}
```

```text
error: incompatible types: int cannot be converted to CAP#1
        numbers.add(1);
                    ^
  where CAP#1 is a fresh type-variable:
    CAP#1 extends Number from capture of ? extends Number
```

`CAP#1` is the name the compiler gave to that unknown type. It reasons like this: "I do not know the real type of the elements. What if it is a `List<Double>`? Then a `1` must not go in. I cannot guarantee it, so I will not let it pass." It took the promise "not to put anything in" from us, and now it makes sure we keep it.

The only thing you may put in is `null`, because it fits every reference type. That is of little use.

> [!WARNING]
> `List<? extends Number>` is often described as "a list you can put any numbers into". It is the other way round! For that, `List<Number>` is the one you want. The wildcard means "*one* specific type, only I do not know which".

:::quiz
Which line compiles for a parameter `List<? extends Number> list`?
- [ ] `list.add(Integer.valueOf(5))`
- [ ] `list.add(list.get(0))`
- [x] `Number n = list.get(0)`
- [ ] `Integer i = list.get(0)`
! Reading an element as a `Number` is always safe. As an `Integer` it is not, because this may be a list of `Double`. Nothing can be added, not even an element of the same list: `get` returns it as merely "some number", and the link to the unknown type is lost.
:::

## The super wildcard: writing only

Now the mirror-image problem. A method fills a list with integers:

```java
static void fill(List<Integer> target, int count) {
    for (int i = 1; i <= count; i++) target.add(i);
}
```

Can integers be stored in a `List<Number>`? Certainly: every `Integer` is a number. And in a `List<Object>`? Yes, too. Yet invariance bars the way again: a `List<Integer>` is expected, exactly. The `? extends` wildcard is no help here, since it forbids writing. We need a bound from the other side: "some type that is an *ancestor* of `Integer`, or `Integer` itself".

```java run
import java.util.*;

public class Main {
    static void fill(List<? super Integer> target, int count) {
        for (int i = 1; i <= count; i++) target.add(i);
    }

    public static void main(String[] args) {
        List<Number> numbers = new ArrayList<>();
        numbers.add(0.5);
        fill(numbers, 3);
        System.out.println(numbers);

        List<Object> anything = new ArrayList<>();
        anything.add("start");
        fill(anything, 2);
        System.out.println(anything);
    }
}
```
```output
[0.5, 1, 2, 3]
[start, 1, 2]
```

Now writing is safe: whatever the real type of the elements is, an `Integer` fits it. Reading is worse off, though. What can a `List<? super Integer>` contain? Perhaps numbers, perhaps strings as well, as in the second case. The only type certain to suit everything is `Object`. So `Object o = target.get(0)` compiles and `Integer i = target.get(0)` does not.

## PECS

Let us put the two wildcards side by side:

| Parameter type | Read as | Put in |
|---|---|---|
| `List<Number>` | `Number` | any numbers |
| `List<? extends Number>` | `Number` | nothing (except `null`) |
| `List<? super Integer>` | `Object` | `Integer` |
| `List<?>` | `Object` | nothing (except `null`) |

Joshua Bloch, in his book Effective Java, boiled this down to the mnemonic **PECS: producer extends, consumer super**. Look at the collection from your method's point of view. If it *produces* elements for you (you take from it), it is a producer: write `extends`. If it *consumes* your elements (you put into it), it is a consumer: write `super`. If it does both, a wildcard will not do; keep the exact type.

PECS is easiest to see in a copying method, where both roles are present:

```java run
import java.util.*;

public class Main {
    static <T> void copy(List<? super T> to, List<? extends T> from) {
        for (T item : from) to.add(item);
    }

    public static void main(String[] args) {
        List<Integer> ints = List.of(1, 2);
        List<Double> doubles = List.of(3.5);
        List<Number> all = new ArrayList<>();
        copy(all, ints);
        copy(all, doubles);
        System.out.println(all);

        List<Object> log = new ArrayList<>(List.of("numbers:"));
        copy(log, all);
        System.out.println(log);
    }
}
```
```output
[1, 2, 3.5]
[numbers:, 1, 2, 3.5]
```

We take from `from`, hence `extends`. We put into `to`, hence `super`. The parameter `T` between them is a bridge that guarantees one thing: whatever came out of one list fits the other. The standard `Collections.copy` is declared the same way. (It behaves differently: it does not add but *overwrites* existing elements, so the destination must be at least as long as the source, and an empty one gives you an `IndexOutOfBoundsException`.) If both parameters were simply `List<T>`, none of the three calls above would compile, although all of them are safe.

### Comparing is consuming too

In the previous lesson we wrote `<T extends Comparable<T>>`. In the standard library you will see a slightly longer version: `<T extends Comparable<? super T>>`. Where does the `super` come from? `Comparable` *consumes* `T`: the method `compareTo` takes an element and gives back only a number. By PECS, `super` is what suits it.

The difference is not academic. Take `LocalDate`: it implements `Comparable<ChronoLocalDate>`, meaning that it can be compared with *its ancestor*, a date in general. Formally it does not meet the requirement "comparable with `LocalDate` exactly":

```java run
import java.time.LocalDate;
import java.util.*;

public class Main {
    // with <T extends Comparable<T>> the call with dates does not compile
    static <T extends Comparable<? super T>> T max(List<? extends T> list) {
        T best = list.get(0);
        for (T item : list) {
            if (item.compareTo(best) > 0) best = item;
        }
        return best;
    }

    public static void main(String[] args) {
        List<LocalDate> releases = List.of(
                LocalDate.of(2023, 9, 19),
                LocalDate.of(2025, 9, 16),
                LocalDate.of(2021, 9, 14));
        LocalDate latest = max(releases);
        System.out.println(latest);
        System.out.println(max(List.of(4, 8, 6)));
    }
}
```
```output
2025-09-16
8
```

The same goes for `Comparator`: the parameter is declared as `Comparator<? super T>`. If you have a comparator that orders any devices by price, it can sort a list of phones as well. Demanding a separate one would be odd.

:::quiz
The method `void archive(List<Order> source, List<Order> target)` moves orders from `source` to `target`. How do you make its signature as flexible as possible?
- [ ] `source: List<? super Order>`, `target: List<? extends Order>`
- [x] `source: List<? extends Order>`, `target: List<? super Order>`
- [ ] `source: List<?>`, `target: List<?>`
- [ ] `source: List<? extends Order>`, `target: List<? extends Order>`
! We take from `source`: it is a producer and gets `extends`. We put into `target`: it is a consumer and gets `super`. Swap the wildcards and you can neither read an `Order` nor write one. And nothing at all can be put into a `List<?>` or a list with `? extends`.
:::

## Just a question mark

A wildcard without bounds, `List<?>`, means "a list of who knows what". It is the right choice when the method does not care about the elements and needs only the size or `toString`. For example, `static boolean isLong(List<?> list) { return list.size() > 100; }`.

Do not confuse three similar notations:

- `List<Object>` is a list into which anything can be put. You cannot pass a `List<String>` here.
- `List` (the raw type) means "switch the checks off". You can pass anything, and ruin anything too.
- `List<?>` lets you pass anything and does not let you ruin it.

## Wildcard capture

Let us write a method that swaps two elements. The type does not matter, so `List<?>`:

```java compile-fail
import java.util.*;

class Demo {
    static void swap(List<?> list, int i, int j) {
        Object saved = list.get(i);
        list.set(i, list.get(j));
        list.set(j, saved);
    }
}
```

```text
error: incompatible types: Object cannot be converted to CAP#1
```

Vexing: we know that an element taken from a list can be put back into the same list, and the compiler does not. To it, every `?` is an unknown without a name. Take an element out and the link to the unknown is lost; only `Object` remains. The way out is to give the unknown a *name*, that is, to turn the wildcard into a type parameter:

```java run
import java.util.*;

public class Main {
    static void swap(List<?> list, int i, int j) {
        swapNamed(list, i, j);
    }

    private static <T> void swapNamed(List<T> list, int i, int j) {
        T saved = list.get(i);
        list.set(i, list.get(j));
        list.set(j, saved);
    }

    public static void main(String[] args) {
        List<String> queue = new ArrayList<>(List.of("Olia", "Yurko", "Ira"));
        swap(queue, 0, 2);
        System.out.println(queue);
    }
}
```
```output
[Ira, Yurko, Olia]
```

At the moment `swapNamed` is called, the compiler "captures" the wildcard. It tells itself: "there is one specific type in there, I will call it `T`". This is known as **wildcard capture**, hence the `CAP#1` in the messages. A private method that exists for this purpose alone is called a capture helper. What stays on the outside is a simple signature with a `?`, while the name for the unknown type is a detail inside the class.

## Wildcard or parameter?

The method `sum` can be written in two ways: `sum(List<? extends Number> list)` and `<T extends Number> double sum(List<T> list)`. Both work. How do you choose?

- The type is mentioned in the signature **once**: take a wildcard. A name that is not connected to anything only clutters the header.
- The type has to be **connected** with something, be it another parameter, the result or a local variable: you need a parameter `T`.
- In the **result type** a wildcard is almost always a mistake. A method `List<? extends Number> load()` forces everyone who calls it to live with a list nothing can be put into. Wildcards make *inputs* flexible; outputs should be exact.

> [!TIP]
> A good sign of a successful signature is that the user of the method has no idea there are wildcards in it. They pass their lists and everything simply works.

:::exercise A device warehouse
There is a class `Device` and its descendant `Phone`. Complete the signatures of the two methods so that `main` compiles, and implement them:

- `cheapest(items, order)` returns the smallest element of the list according to the comparator; the list may be a list of phones while the comparator is for any devices;
- `moveAll(from, to)` transfers all elements from `from` to `to`, after which `from` is empty.

In the starter the exact types `List<T>` and `Comparator<T>` get in the way, so three lines in `main` are commented out. Uncomment them. The program must print `Phone Nokia 900`, then `0 2`.

@hint In `cheapest` the list supplies elements and the comparator consumes them.
@hint `static <T> T cheapest(List<? extends T> items, Comparator<? super T> order)`.
@hint In `moveAll`, `to.addAll(from)` and `from.clear()` are enough: clearing a list with an `extends` wildcard is allowed, because it is not adding.

```java starter
import java.util.*;

public class Main {
    static class Device {
        final String name;
        final int price;
        Device(String name, int price) { this.name = name; this.price = price; }
        public String toString() {
            return getClass().getSimpleName() + " " + name + " " + price;
        }
    }

    static class Phone extends Device {
        Phone(String name, int price) { super(name, price); }
    }

    static class ByPrice implements Comparator<Device> {
        public int compare(Device a, Device b) {
            return Integer.compare(a.price, b.price);
        }
    }

    static <T> T cheapest(List<T> items, Comparator<T> order) {
        return items.get(0);   // TODO
    }

    static <T> void moveAll(List<T> from, List<T> to) {
        // TODO
    }

    public static void main(String[] args) {
        List<Phone> phones = new ArrayList<>();
        phones.add(new Phone("Pixel", 25000));
        phones.add(new Phone("Nokia", 900));
        List<Device> storage = new ArrayList<>();

        // Phone best = cheapest(phones, new ByPrice());
        // System.out.println(best);
        // moveAll(phones, storage);
        System.out.println(phones.size() + " " + storage.size());
    }
}
```
```java solution
import java.util.*;

public class Main {
    static class Device {
        final String name;
        final int price;
        Device(String name, int price) { this.name = name; this.price = price; }
        public String toString() {
            return getClass().getSimpleName() + " " + name + " " + price;
        }
    }

    static class Phone extends Device {
        Phone(String name, int price) { super(name, price); }
    }

    static class ByPrice implements Comparator<Device> {
        public int compare(Device a, Device b) {
            return Integer.compare(a.price, b.price);
        }
    }

    static <T> T cheapest(List<? extends T> items, Comparator<? super T> order) {
        T best = items.get(0);
        for (T item : items) {
            if (order.compare(item, best) < 0) best = item;
        }
        return best;
    }

    static <T> void moveAll(List<? extends T> from, List<? super T> to) {
        to.addAll(from);
        from.clear();
    }

    public static void main(String[] args) {
        List<Phone> phones = new ArrayList<>();
        phones.add(new Phone("Pixel", 25000));
        phones.add(new Phone("Nokia", 900));
        List<Device> storage = new ArrayList<>();

        Phone best = cheapest(phones, new ByPrice());
        System.out.println(best);
        moveAll(phones, storage);
        System.out.println(phones.size() + " " + storage.size());
    }
}
```
```output
Phone Nokia 900
0 2
```
:::

## Summary

- Generic types are invariant: `List<Integer>` is not a `List<Number>`, or else a fraction could be put into a list of integers through the second type.
- Arrays allow it and pay with an `ArrayStoreException` at run time.
- `? extends T` is a source you read from; `? super T` is a destination you write to. In short, PECS.
- `Comparable` and `Comparator` consume elements, so the library has `? super T` everywhere.
- Wildcards are for method parameters. In a result type they only get in the way.

We have said several times now that "the list itself does not know it holds strings". It is time to find out where the `<String>` goes after compilation.
