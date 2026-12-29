# Why generics exist

Imagine you are writing a box class: something is put into it, and later taken out. What exactly, nobody knows in advance: today a string, tomorrow a number, the day after an object of a class that has not been written yet. What type should the field have?

You already know a type that fits everything: `Object`. That is exactly how Java was written for the first eight years of its life. Let us try it too:

```java run jvm throws
public class Main {
    static class Box {
        private Object value;

        void put(Object value) { this.value = value; }
        Object take() { return value; }
    }

    static void fill(Box box) {
        box.put(42);                         // somebody put in a number
    }

    static void printLabel(Box box) {
        String label = (String) box.take();  // and here we expect a string
        System.out.println(label.toUpperCase());
    }

    public static void main(String[] args) {
        Box box = new Box();
        fill(box);
        printLabel(box);
    }
}
```
```output
Exception in thread "main" java.lang.ClassCastException: class java.lang.Integer cannot be cast to class java.lang.String (java.lang.Integer and java.lang.String are in module java.base of loader 'bootstrap')
	at Main.printLabel(Main.java:14)
	at Main.main(Main.java:21)
```

The program compiled without a single complaint and then crashed at run time. Yet even that is not the most annoying part. Look at *where* it crashed: in the method `printLabel`, on line 14. But `printLabel` has done nothing wrong! The mistake was made by `fill`, which put the wrong thing into the box, and the message does not mention it at all.

In a toy program there are four lines between the cause and the effect. In a real one there may be an hour of work, three screens and somebody else's library. The box was filled in the morning and opened in the evening, and now you are hunting for the one call to `put`, out of two hundred, that got it wrong.

## Why Object is not good enough

Let us spell out what we are missing. The author of the code *knows* that this box is meant for strings. The knowledge sits in the author's head, perhaps in a comment or a variable name. But the compiler was never told, because there was no way to tell it. So the compiler can check neither `put` nor `take`, and instead of checking it demands a cast from us, `(String)`. And a cast is a promise: "trust me, there is a string in there". It is only verified at run time.

We could go the other way and write a separate class for every kind of content:

```java
class StringBox {
    private String value;
    void put(String value) { this.value = value; }
    String take() { return value; }
}

class IntegerBox {
    private Integer value;
    void put(Integer value) { this.value = value; }
    Integer take() { return value; }
}
```

Now the compiler checks everything and there are no casts. What we have instead is two copies of the same class that differ in one word. Find a bug in one and you have to fix it in all of them. And if you are the author of a library, you have never even seen your user's `Invoice` class and cannot write a box for it.

So the choice is this: either one class without checks, or checks at the price of copying. We want a third option: to write the class **once**, leaving the type of its content unknown, and to let whoever uses the class name that type.

## A parameter, but for a type

We already know how to do this with values. The method `square(int n)` is written once for an unknown `n`, and the caller supplies the actual number. Generics do the same, except that the unknown is a *type*:

```java run
public class Main {
    static class Box<T> {
        private T value;

        void put(T value) { this.value = value; }
        T take() { return value; }
    }

    public static void main(String[] args) {
        Box<String> label = new Box<String>();
        label.put("handle with care");
        String text = label.take();          // no cast needed
        System.out.println(text.toUpperCase());

        Box<Integer> weight = new Box<Integer>();
        weight.put(42);
        System.out.println(weight.take() + 1);
    }
}
```
```output
HANDLE WITH CARE
43
```

The `<T>` after the class name declares a **type parameter**. Inside the class, `T` behaves like an ordinary type: it can be the type of a field, of a method parameter, of a result. When we write `Box<String>`, we pass a **type argument**, and for that variable the compiler reads the class as if `String` stood in place of every `T`.

`Box` itself is called a *generic class*, and `Box<String>` a *parameterised type*. One class, as many types as you like.

Now let us repeat the mistake we started with:

```java compile-fail
class Box<T> {
    private T value;
    void put(T value) { this.value = value; }
    T take() { return value; }
}

class Demo {
    static void fill(Box<String> box) {
        box.put(42);
    }
}
```

The compiler answers:

```text
error: incompatible types: int cannot be converted to String
        box.put(42);
                ^
```

That is the whole point of generics. Mistakes have not gone anywhere; people make them just as before. But now you hear about them **earlier** (before the program starts) and **in the place where they were made** (in `fill`, not in `printLabel`). On top of that, the signature `fill(Box<String> box)` has become documentation that cannot go stale: what used to live in the author's head is now written down in code and checked.

> [!NOTE]
> Generics arrived in Java 5, in 2004. Their predecessor was a research language called GJ (Generic Java), whose authors included Martin Odersky, later the creator of Scala, and Philip Wadler, one of the creators of Haskell. Parametric types came to Java straight from the world of functional languages.

:::quiz
What is the most important thing we gain by replacing a `Box` with an `Object` field by `Box<T>`?
- [ ] The program runs faster because the objects are gone
- [ ] More different types can now be put into the box
- [x] A type mismatch is caught at compile time, right where the wrong thing was put in
- [ ] The JVM never throws `ClassCastException` again
! The objects are the same, and an `Object` field accepted anything at all, so we are allowed less than before, not more. `ClassCastException` has not vanished for good either: it remains for explicit casts and for raw types, which we discuss below. What changed is when and where you learn about the mistake.
:::

## The diamond: do not repeat the obvious

In the line `Box<String> label = new Box<String>()` the word `String` is written twice. With one short type that is bearable, but with something like `Map<String, List<Integer>>` it gets on your nerves. Since Java 7 an empty pair of angle brackets is enough on the right; because of its shape it was nicknamed the **diamond**:

```java run
Map<String, List<Integer>> marks = new HashMap<>();
marks.put("Olena", new ArrayList<>());
marks.get("Olena").add(12);
marks.get("Olena").add(10);
System.out.println(marks);

var names = new ArrayList<>();      // and here there is no clue
names.add("Ivan");
names.add(7);
System.out.println(names);
```
```output
{Olena=[12, 10]}
[Ivan, 7]
```

`List` is a list that grows as needed, and `Map` is a dictionary from keys to values. Both are generic, and it was mainly for the sake of collections that generics were added in the first place; we will study them properly in the chapter on collections.

The diamond tells the compiler: "infer the type argument from the context". The context is the type of the variable on the left, the type of the parameter the object is passed to, and the arguments of the constructor itself. Now look at `names`: `var` on the left names no type, the constructor is called without arguments, there is nobody to give a clue, and the compiler took the most general option, `ArrayList<Object>`. That is why a seven slipped in unhindered. A simple rule for empty collections: use `var` or the diamond, but not both at once. Write either `var names = new ArrayList<String>()` or `List<String> names = new ArrayList<>()`.

> [!WARNING]
> `new Box<>()` and `new Box()` are different things. The first means "infer the type"; the second creates a *raw type* and switches the checks off. The difference is two characters, and we will see the consequences in a few minutes.

## Naming parameters

Instead of `T` you may write any identifier, even `Contents`. But a convention has settled: a single capital letter. It helps you tell a type parameter from a real class at a glance.

| Letter | Stands for | Where you meet it |
|---|---|---|
| `T` | type | just some type |
| `E` | element | an element of a collection: `List<E>` |
| `K`, `V` | key, value | a dictionary: `Map<K, V>` |
| `R` | result | the type of a result: `Function<T, R>` |
| `N` | number | a numeric type |
| `S`, `U` | the neighbours of `T` | a second and a third type |

People break the convention when there are many parameters and the letters start to blur together. The compiler does not mind either way, but do not call a parameter `String` or `Integer`: `class Box<String>` compiles, yet inside it the word `String` no longer means a string, it means your parameter, and the error messages will be hard to make sense of.

## Several parameters

There can be as many parameters as you like. The typical case is a pair of values of different types. Records, which we met in the chapter on the object contract, can be generic too:

```java run
public class Main {
    record Pair<A, B>(A first, B second) {
        Pair<B, A> swap() {
            return new Pair<>(second, first);
        }

        <C> Pair<A, C> withSecond(C other) {
            return new Pair<>(first, other);
        }
    }

    public static void main(String[] args) {
        Pair<String, Integer> city = new Pair<>("Lviv", 1256);
        int year = city.second();
        System.out.println(city.first() + " was first mentioned in " + year);

        Pair<Integer, String> swapped = city.swap();
        System.out.println(swapped);

        Pair<String, Pair<Double, Double>> onMap =
                city.withSecond(new Pair<>(49.84, 24.03));
        System.out.println(onMap.second().first());
    }
}
```
```output
Lviv was first mentioned in 1256
Pair[first=1256, second=Lviv]
49.84
```

Look closely at `swap`: the parameters have traded places in the result type, and the compiler keeps track of that. Write `Pair<String, Integer> swapped = city.swap()` and it will not let you through. The method `withSecond` even has a parameter *of its own*, `<C>`; such methods are the subject of the next lesson.

A type argument can itself be a parameterised type, as in `onMap`. The deeper the nesting, the harder it is to read, and somewhere around the third level it is worth asking whether a record with a proper name would be better: `record Coordinates(double latitude, double longitude)` says more than `Pair<Double, Double>`.

Interfaces can be generic as well. You have already worked with one: `Comparable<T>`. When a class says `implements Comparable<Person>`, it puts `Person` in place of `T`, and the method `compareTo(T other)` turns into `compareTo(Person other)`, with no casts at all.

### What about primitives?

`Box<int>` does not compile: only a reference type can be a type argument. So we write `Box<Integer>`, and autoboxing takes care of converting between `int` and `Integer`. It was at work in `weight.put(42)` and in `int year = city.second()`. Remember its trap, too: if there is a `null` in the box, unboxing it into an `int` ends in a `NullPointerException`. Why primitives are not allowed will become clear in the lesson on type erasure.

:::quiz
What is the type of `x` in `var x = new Pair<>("a", 1).swap();`, with the same `Pair` as above?
- [ ] `Pair<Object, Object>`
- [x] `Pair<Integer, String>`
- [ ] `Pair<String, Integer>`
- [ ] `Pair<int, String>`
! The diamond has something to infer from: the constructor arguments give `Pair<String, Integer>`. The method `swap` returns `Pair<B, A>`, that is, `Pair<Integer, String>`. `int` cannot be a type argument, so the literal `1` was boxed into an `Integer`.
:::

## Raw types: a door into the past

By the time generics appeared, the world already had millions of lines of code that said simply `List` and `Box`, with no angle brackets. Breaking that code would have buried the new version of the language. So Java lets you use a generic class without arguments. Such a type is called **raw**, and it behaves as in the old days: `Object` everywhere instead of `T`, checks switched off.

Let us see how it ends when an old method meets new code:

```java run jvm throws
public class Main {
    static void legacyAdd(java.util.List list) {   // a raw type
        list.add(2004);
    }

    public static void main(String[] args) {
        java.util.List<String> names = new java.util.ArrayList<>();
        names.add("Marta");
        legacyAdd(names);
        System.out.println("elements in the list: " + names.size());

        for (String name : names) {
            System.out.println(name);
        }
    }
}
```
```output
elements in the list: 2
Marta
Exception in thread "main" java.lang.ClassCastException: class java.lang.Integer cannot be cast to class java.lang.String (java.lang.Integer and java.lang.String are in module java.base of loader 'bootstrap')
	at Main.main(Main.java:12)
```

We are back exactly where we started. A list declared as `List<String>` contains a number, and the exception went off not in `legacyAdd` but in a loop with no visible cast in it. (In fact there is one: the compiler inserted it for us. More on that in the lesson on erasure.)

The compiler did not keep quiet, mind you. It issued a warning that people often overlook:

```text
Note: Main.java uses unchecked or unsafe operations.
Note: Recompile with -Xlint:unchecked for details.
```

*Unchecked* here means "I cannot verify this operation, the responsibility is yours". If your project has no such warnings at all, a `ClassCastException` can only come from a cast you wrote with your own hands. That makes a warning-free project a practical goal, not a cosmetic one.

Do not confuse the raw `List` with `List<Object>`. The latter is a perfectly legitimate type: "a list into which anything is put on purpose". The compiler checks it and will not let you pass a `List<String>` there, whereas to a raw `List` it will. About the only place where you have to write a raw type is a class literal: `List.class` exists, `List<String>.class` does not.

> [!TIP]
> When you spot a raw type in someone's code, add the argument. If it truly does not matter what is inside, write `List<?>`: this *wildcard* keeps the checks on. Wildcards get a lesson of their own.

:::quiz
A method takes a parameter of the raw type `List`. What happens if it adds a number to a `List<String>` passed to it?
- [ ] The method does not compile
- [ ] The call to `add` throws `ClassCastException` at once
- [ ] The number is silently converted to a string
- [x] The number gets into the list, and the program crashes later, when the element is read as a `String`
! For a raw type the compiler limits itself to a warning, and at run time the list does not know it was supposed to hold strings. Java does no conversions here either. The explosion is postponed until the first place where the element is used as a string.
:::

:::exercise A cell with a memory
Write a generic class `Undo<T>` that keeps the current value and one previous value:

- the constructor takes the initial value; the previous one is `null` at first;
- `get()` returns the current value;
- `set(T next)` remembers the current value as the previous one and stores `next`;
- `undo()` swaps the current and the previous value.

The program must print three lines: `draft`, `fair copy`, `11`. Change nothing in `main` except the raw types: add the arguments so that both casts can go.

@hint The class is declared as `static class Undo<T>`, and its fields have type `T`.
@hint `undo` needs a helper variable: `T old = previous;`.
@hint `Undo<Integer> counter = new Undo<>(10);`, and after that `counter.get() + 1` works without a cast.

```java starter
public class Main {
    static class Undo {
        private Object current;

        Undo(Object initial) { current = initial; }
        Object get() { return current; }
        void set(Object next) { current = next; }
        void undo() { /* TODO */ }
    }

    public static void main(String[] args) {
        Undo text = new Undo("draft");
        text.set("fair copy");
        text.undo();
        String restored = (String) text.get();
        System.out.println(restored);
        text.undo();
        System.out.println(text.get());

        Undo counter = new Undo(10);
        counter.set(99);
        counter.undo();
        System.out.println((Integer) counter.get() + 1);
    }
}
```
```java solution
public class Main {
    static class Undo<T> {
        private T current;
        private T previous;

        Undo(T initial) { current = initial; }
        T get() { return current; }

        void set(T next) {
            previous = current;
            current = next;
        }

        void undo() {
            T old = previous;
            previous = current;
            current = old;
        }
    }

    public static void main(String[] args) {
        Undo<String> text = new Undo<>("draft");
        text.set("fair copy");
        text.undo();
        String restored = text.get();
        System.out.println(restored);
        text.undo();
        System.out.println(text.get());

        Undo<Integer> counter = new Undo<>(10);
        counter.set(99);
        counter.undo();
        System.out.println(counter.get() + 1);
    }
}
```
```output
draft
fair copy
11
```
:::

## Summary

- A field of type `Object` accepts anything, but the check is put off until the cast, and `ClassCastException` goes off far from the real mistake.
- A type parameter `T` is an unknown filled in by whoever uses the class: `Box<String>`. The compiler checks every call and handles the casts itself.
- The diamond `<>` infers the arguments from the context. Together with `var`, only constructor arguments can suggest the type; without them you get `Object`.
- Only reference types can be arguments; for numbers, autoboxing does the work.
- Raw types were kept for the sake of old code. They switch the checks off, so they have no place in new code.

So far the parameter belonged to a class. Next we will give parameters to individual methods and find out how to tell the compiler "any type will do, as long as it can be compared".
