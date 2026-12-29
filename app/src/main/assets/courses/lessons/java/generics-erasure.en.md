# Type erasure and its consequences

We have two lists: one for strings, the other for numbers. The compiler tells them apart perfectly well and will not let us mix them up. Let us ask the JVM the same question:

```java run
List<String> words = new ArrayList<>();
List<Integer> numbers = new ArrayList<>();
System.out.println(words.getClass() == numbers.getClass());
System.out.println(words.getClass().getName());
System.out.println(words.equals(numbers));
```
```output
true
java.util.ArrayList
true
```

To the JVM it is the same class. At run time there is no `ArrayList<String>`, just `ArrayList`. And the third line goes as far as to say that an empty list of strings equals an empty list of numbers.

Where did the things we wrote in angle brackets go? They were **erased** (type erasure). Generics in Java live mostly in the compiler: it checks everything we promised, then removes the type arguments and leaves ordinary code. A whole string of strange prohibitions follows from this single decision, and in this lesson we will not memorise them, we will derive them.

## What the compiler does

Let us take our familiar box. This is what we write:

```java
class Box<T> {
    private T value;
    void put(T value) { this.value = value; }
    T take() { return value; }
}

Box<String> box = new Box<>();
box.put("glass");
String s = box.take();
```

And this is, in essence, what ends up in the bytecode:

```java
class Box {
    private Object value;
    void put(Object value) { this.value = value; }
    Object take() { return value; }
}

Box box = new Box();
box.put("glass");
String s = (String) box.take();   // the compiler inserted the cast
```

There are only three rules:

1. Every type parameter is replaced by its **first bound**. No bound means `Object`. For `<T extends Comparable<T>>` the field will have type `Comparable`, for `<T extends Number>` it will be `Number`.
2. Every parameterised type is replaced by the raw one: `List<String>` becomes `List`.
3. Wherever the result is used as a specific type, a **cast** is inserted.

You can see it for yourself in the bytecode. For the last line, the `javap -c` tool shows:

```text
invokevirtual Box.take:()Ljava/lang/Object;
checkcast     java/lang/String
astore_2
```

There it is, `checkcast`. The very check that programmers wrote by hand before Java 5. Now it is clear why the program in the first lesson of this chapter crashed in a `for` loop with no cast in sight: the compiler had added one.

So after compilation, a box with generics and a box with `Object` are almost identical. The difference is that the compiler has *proved* these casts correct. If there were no *unchecked* warnings, none of them will fail.

:::quiz
What does the field `T value` of the class `class Range<T extends Comparable<T>>` turn into after erasure?
- [ ] `Object value`
- [x] `Comparable value`
- [ ] A field of whatever type the user named: `Integer value`, `String value`…
- [ ] `Comparable<T> value`
! The parameter is replaced by its first bound, and the bound's own arguments are erased as well. There is no separate version of the class for each argument: one class serves everybody, so the user's type cannot be in it.
:::

## Why this way

Other languages chose differently. C# 2.0 added generics with full support in the runtime: there, `List<string>` and `List<int>` are different types while the program runs, too. Why did Java not do the same?

The reason lies in 2004. By then Java had an enormous number of compiled libraries, and many of them accepted and returned a `List`. Had the new `ArrayList<String>` been a *different* class from the old `ArrayList`, an old library and new code could not have exchanged lists. Everyone would have had to wait until the whole world rewrote its libraries, and did so simultaneously. (C# got separate new collections alongside the old ones. The language was younger, and it hurt less.)

Erasure made it possible to add parameters to `ArrayList`, `Map` and `Comparable` in such a way that old compiled code noticed nothing at all. Libraries moved to generics each at its own pace. The price is everything we discuss from here on.

> [!NOTE]
> This is also where the ban on `Box<int>` comes from. If the field has type `Object` after erasure, an `int` simply cannot be put there: it is not a reference. It has to be boxed into an `Integer`.

## The bridge you did not write

Erasure creates one technical problem, and the solution is very elegant. Take a look at a record that can be compared:

```java run
import java.lang.reflect.Method;
import java.util.*;

public class Main {
    record Version(int major, int minor) implements Comparable<Version> {
        public int compareTo(Version other) {
            int byMajor = Integer.compare(major, other.major);
            return byMajor != 0 ? byMajor : Integer.compare(minor, other.minor);
        }
    }

    public static void main(String[] args) {
        List<String> found = new ArrayList<>();
        for (Method m : Version.class.getDeclaredMethods()) {
            if (!m.getName().equals("compareTo")) continue;
            found.add(m.getParameterTypes()[0].getSimpleName()
                    + ", bridge: " + m.isBridge());
        }
        Collections.sort(found);
        for (String line : found) System.out.println(line);
    }
}
```
```output
Object, bridge: true
Version, bridge: false
```

(Here we are asking a class about its own methods. This is *reflection*, and it has a chapter of its own.) We wrote one `compareTo`, and the class has two! Where did the second come from?

After erasure, the interface `Comparable<T>` requires a method `compareTo(Object)`. We wrote `compareTo(Version)`. To the JVM these are methods with *different* signatures, so ours would override nothing, and sorting would never find it. That is why the compiler adds a **bridge method**:

```java
public int compareTo(Object other) {
    return compareTo((Version) other);   // calls our method
}
```

Polymorphism is saved. One more detail: there is a cast in the bridge. If somebody uses a raw type to pass the wrong thing there, that cast is what blows up:

```java run jvm throws
public class Main {
    record Version(int major) implements Comparable<Version> {
        public int compareTo(Version other) {
            return Integer.compare(major, other.major);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void main(String[] args) {
        Comparable raw = new Version(21);
        System.out.println(raw.compareTo("17"));
    }
}
```
```output
Exception in thread "main" java.lang.ClassCastException: class java.lang.String cannot be cast to class Main$Version (java.lang.String is in module java.base of loader 'bootstrap'; Main$Version is in unnamed module of loader 'app')
	at Main$Version.compareTo(Main.java:2)
	at Main.main(Main.java:11)
```

The trace points at line 2, where the record itself is declared. When you see a `ClassCastException` on the line with the class name, now you know: it is the bridge.

## What is forbidden, and why

Now let us put together the list of prohibitions. For each of them ask a single question: *will the JVM know at run time what T is?*

```java compile-fail
import java.util.*;

class Pool<T> {
    T fresh = new T();              // create an object of what class?
    T[] slots = new T[10];          // an array of what?

    boolean owns(Object o) {
        return o instanceof T;      // compare with what?
    }
}

class Printer {
    void print(List<String> list) {}
    void print(List<Integer> list) {}   // the same print(List)
}

class Failure<T> extends Exception {}   // catch cannot tell them apart
```

| Forbidden | Reason |
|---|---|
| `new T()` | the class is unknown; creating an `Object` would be pointless |
| `new T[10]`, `new List<String>[10]` | an array has to remember the exact element type, and it was erased |
| `o instanceof T`, `o instanceof List<String>` | there is nothing to check, the JVM sees only `List` |
| `T.class`, `List<String>.class` | no such class exists |
| `print(List<String>)` next to `print(List<Integer>)` | after erasure these are two identical methods |
| `class Failure<T> extends Exception` | `catch (Failure<String> e)` cannot be told from `catch (Failure<Integer> e)` |
| `static T value` | there is one field for all `Box<…>`, as we saw in the lesson on bounds |

To check "is this a list at all", write `o instanceof List<?>`: the wildcard honestly admits that nothing is known about the elements.

> [!DEEP]
> Sometimes `instanceof` with a type argument is allowed after all. Since Java 16, for a variable `Collection<String> c` you can write `c instanceof List<String>`. The compiler proves it by itself: if this is a collection of strings and also a list, then it is a list of strings. The JVM checks only for `List`. For an `Object o`, however, nothing can be proved, and you will see "Object cannot be safely cast to List<String>".

### An array of T: the usual workaround

A generic stack still needs an array. The most common workaround is to create an `Object[]` and cast it:

```java run jvm throws
public class Main {
    static class Pool<T> {
        @SuppressWarnings("unchecked")
        final T[] slots = (T[]) new Object[2];

        T first() { return slots[0]; }
    }

    public static void main(String[] args) {
        Pool<String> pool = new Pool<>();
        pool.slots[0] = "a";
        System.out.println(pool.first());
        String[] all = pool.slots;
        System.out.println(all.length);
    }
}
```
```output
Exception in thread "main" java.lang.ClassCastException: class [Ljava.lang.Object; cannot be cast to class [Ljava.lang.String; ([Ljava.lang.Object; and [Ljava.lang.String; are in module java.base of loader 'bootstrap')
	at Main.main(Main.java:11)
```

The cast `(T[])` checks nothing by itself: after erasure it is a cast to `Object[]`. Inside the class everything works, because there `slots` really is an `Object[]`. But on the outside the compiler believes it is a `String[]` and inserts a check that the array fails, as early as line 11, where we only wanted to store an element. (The notation `[Ljava.lang.String;` is the internal name of the type "array of strings".)

The conclusion: such an array must be `private` and never get out. That is exactly how `ArrayList` does it: it holds an `Object[]`, and the cast is hidden in one internal method. In the next lesson we will do the same.

:::quiz
Why does the cast `(T) object` inside a generic class compile with nothing more than a warning, instead of being checked?
- [ ] The compiler has proved that it is always correct
- [ ] The check was switched off for speed
- [x] After erasure there is nothing to check against: `T` has turned into `Object` or its bound
- [ ] The check will take place in the constructor of the class
! The JVM performs `checkcast` only against a real class. The actual value of `T` is not in the bytecode, so a wrong object travels on and blows up where it is used as a specific type. That is precisely what the *unchecked* warning is about.
:::

## Heap pollution

When a variable of type `List<String>` points at a list that actually contains something other than strings, we speak of **heap pollution**. It cannot happen without a warning from the compiler. There are three ways to get there: raw types, unchecked casts and methods with a variable number of arguments.

The third is the least obvious. A method `T... items` receives its arguments as an *array*, and arrays of generic types do not exist. So for `List<String>... lists` the compiler simply creates a `List[]` and warns: "Possible heap pollution from parameterized vararg type".

Whether that is really dangerous depends on the method. If it only *reads* the elements of the array, all is well. If it writes something into the array or hands it out, it is not. Here is a method that hands the array out:

```java run jvm throws
public class Main {
    static <T> T[] toArray(T... items) {
        return items;                 // the array gets out
    }

    static <T> T[] pair(T first, T second) {
        return toArray(first, second);
    }

    public static void main(String[] args) {
        String[] direct = toArray("a", "b");
        System.out.println(direct.length);
        String[] nested = pair("a", "b");
        System.out.println(nested.length);
    }
}
```
```output
2
Exception in thread "main" java.lang.ClassCastException: class [Ljava.lang.Object; cannot be cast to class [Ljava.lang.String; ([Ljava.lang.Object; and [Ljava.lang.String; are in module java.base of loader 'bootstrap')
	at Main.main(Main.java:13)
```

The array for `T...` is created by whoever *calls* the method. In the first call the compiler knows that `T` is `String` and creates a `String[]`. Inside `pair`, though, the real type has already been erased, so an `Object[]` appears there. It gets out disguised as a `String[]`, and the inserted check exposes it.

Our `toArray` deserved its warning. But the compiler does not analyse what a method does with the array, and it warns about perfectly safe methods just the same. For such a method the author can vouch with the annotation `@SafeVarargs`:

```java run
import java.util.*;

public class Main {
    @SafeVarargs
    static <T> List<T> concat(List<? extends T>... parts) {
        List<T> result = new ArrayList<>();
        for (List<? extends T> part : parts) result.addAll(part);
        return result;
    }

    public static void main(String[] args) {
        List<Number> all = concat(List.of(1, 2), List.of(0.5), List.of(7L));
        System.out.println(all);
    }
}
```
```output
[1, 2, 0.5, 7]
```

The annotation fixes nothing; it only removes the warning for you and for everyone who calls the method. Add it once you have really checked. It is allowed where a method cannot be overridden: on `static`, `final` and `private` methods and on constructors. Otherwise a descendant could break your promise.

## Getting the type back: the Class<T> token

If the JVM does not know `T`, we can *tell* it. To do so we pass a `Class` object: the literal `String.class` has the type `Class<String>`, so the value and the type are tied together. A parameter like this is called a **type token**.

```java run
import java.util.*;

public class Main {
    static class Registry {
        private final Map<Class<?>, Object> services = new HashMap<>();

        <T> void put(Class<T> type, T service) {
            services.put(type, service);
        }

        <T> T get(Class<T> type) {
            return type.cast(services.get(type));
        }
    }

    public static void main(String[] args) {
        Registry registry = new Registry();
        registry.put(String.class, "en");
        registry.put(Integer.class, 30);

        String language = registry.get(String.class);
        int timeout = registry.get(Integer.class);
        System.out.println(language + " " + timeout);
        System.out.println(registry.get(Double.class));
    }
}
```
```output
en 30
null
```

One map stores values of different types, and there are no casts in the user's code. The method `type.cast(…)` is a real check: unlike `(T)`, it knows what to compare with. In the same way, `type.isInstance(o)` replaces the forbidden `o instanceof T`. You will meet this technique everywhere: in Android it is `getSystemService(LocationManager.class)`, in JSON libraries `fromJson(text, User.class)`.

## Erased, but not entirely

The token has a limit: `List<String>.class` does not exist. How, then, does a JSON library find out that it needs a list of *users* and nothing else?

It turns out that types are erased **in code and in objects**, but in **declarations** they remain. A class file has a `Signature` attribute recording that a field had the type `List<String>` or that a class extends `Base<Integer>`. The JVM ignores it, but reflection can read it. A neat trick is built on this:

```java run
import java.lang.reflect.*;
import java.util.*;

public class Main {
    abstract static class TypeRef<T> {
        final Type type;

        TypeRef() {
            ParameterizedType parent =
                    (ParameterizedType) getClass().getGenericSuperclass();
            type = parent.getActualTypeArguments()[0];
        }
    }

    public static void main(String[] args) {
        TypeRef<?> ref = new TypeRef<Map<String, List<Integer>>>() {};
        System.out.println(ref.type);
    }
}
```
```output
java.util.Map<java.lang.String, java.util.List<java.lang.Integer>>
```

The secret is in the curly braces `{}` at the end. They create an **anonymous subclass**, and its declaration says: "extends `TypeRef<Map<String, List<Integer>>>`". Declarations are not erased! The constructor asks the class who its parent is and pulls out the argument. Under the names `TypeToken` (Gson) and `TypeReference` (Jackson) this trick is at work in millions of applications.

:::quiz
Why does `new TypeRef<List<String>>() {}` keep the type argument while `new ArrayList<String>()` does not?
- [ ] `TypeRef` is abstract, and abstract classes are not erased
- [ ] `ArrayList` deletes the information in its constructor
- [ ] The JVM runs anonymous classes in a special mode
- [x] In the first case a new class is declared, and the type is recorded in its declaration
! An object never stores type arguments. But the declaration of a class, "I extend `TypeRef<List<String>>`", stays in the class file. `new ArrayList<String>()` declares no new class, so there is nowhere to record the type.
:::

:::exercise Filter by type
Write a method `only(items, type)` that picks the elements of a given class out of an arbitrary list and returns them as a list **of exactly that type**. The order is preserved, and `null` never gets in.

`main` is ready: it sums the numbers and joins the strings without a single cast. The program must print `15` and `Kyiv-Odesa`. Do not use the cast `(T)` or `@SuppressWarnings`.

@hint The signature: `static <T> List<T> only(List<?> items, Class<T> type)`.
@hint Instead of `item instanceof T` write `type.isInstance(item)`. For `null` it returns `false`.
@hint `type.cast(item)` can turn an `Object` into a `T` without a warning.

```java starter
import java.util.*;

public class Main {
    static <T> List<T> only(List<?> items, Class<T> type) {
        List<T> result = new ArrayList<>();
        // TODO
        return result;
    }

    public static void main(String[] args) {
        List<Object> mixed = new ArrayList<>();
        Collections.addAll(mixed, "Kyiv", 7, null, 2.5, "Odesa", 8);

        int sum = 0;
        for (int n : only(mixed, Integer.class)) sum += n;
        System.out.println(sum);
        System.out.println(String.join("-", only(mixed, String.class)));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static <T> List<T> only(List<?> items, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Object item : items) {
            if (type.isInstance(item)) result.add(type.cast(item));
        }
        return result;
    }

    public static void main(String[] args) {
        List<Object> mixed = new ArrayList<>();
        Collections.addAll(mixed, "Kyiv", 7, null, 2.5, "Odesa", 8);

        int sum = 0;
        for (int n : only(mixed, Integer.class)) sum += n;
        System.out.println(sum);
        System.out.println(String.join("-", only(mixed, String.class)));
    }
}
```
```output
15
Kyiv-Odesa
```
:::

## Summary

- After compilation `T` turns into its first bound or `Object`, and the compiler inserts the casts that are needed. One class serves all arguments.
- It was done for compatibility: old compiled code and new code exchange the same collections.
- Bridge methods reconcile your `compareTo(Version)` with the erased `compareTo(Object)`.
- Everything that requires knowing `T` at run time (`new T()`, `new T[]`, `instanceof T`) is forbidden.
- A type can be passed explicitly with a `Class<T>` token or preserved in the declaration of a subclass, as `TypeReference` does.

Enough theory. In the next lesson we will write our own stack, linked list and cache, and everything we have learnt about parameters, bounds, wildcards and erasure will come in handy at once.
