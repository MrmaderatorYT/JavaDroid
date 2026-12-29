# Pattern matching for instanceof

A method receives an `Object`, and we have to work out what is inside. It happens more often than one would like: a value from JSON, a message from a queue, the argument of `equals`. Before Java 16 this always took three steps:

```java
if (value instanceof String) {
    String text = (String) value;
    System.out.println(text.length());
}
```

Read it aloud: "if the value is a string, take it *as a string* and put it into a variable *of type string*". The same thing is said three times. That is tedious, but the real trouble is not the tedium: the three mentions can drift apart.

```java run jvm throws
public class Main {
    static String describe(Object value) {
        if (value instanceof Integer) {
            Integer number = (Integer) value;
            return "number " + number;
        }
        if (value instanceof Long) {
            Integer number = (Integer) value;   // copied and forgot
            return "long number " + number;
        }
        return "something else";
    }

    public static void main(String[] args) {
        System.out.println(describe(5));
        System.out.println(describe(5L));
    }
}
```
```output
number 5
Exception in thread "main" java.lang.ClassCastException: class java.lang.Long cannot be cast to class java.lang.Integer (java.lang.Long and java.lang.Integer are in module java.base of loader 'bootstrap')
	at Main.describe(Main.java:8)
	at Main.main(Main.java:16)
```

To the compiler, the cast `(Integer) value` is your word of honour, and it does not compare it with the check one line above. We would like the check and the cast to be a single action that cannot be done by halves.

## A check that gives a name

```java run
Object value = "textbook";

if (value instanceof String text) {
    System.out.println(text.length() + " letters, first " + text.charAt(0));
}

Object nothing = null;
System.out.println(nothing instanceof String text2);
```
```output
8 letters, first t
false
```

What stands to the right of `instanceof` now is not a type but a **pattern**: `String text`. It reads like this: "does this look like a string? if so, call it `text`". The variable `text` is called a **pattern variable**. It is assigned a value only if the check succeeded, and the cast has already been done. There is nothing left to drift apart.

`null` matches no such pattern, just as with the old `instanceof`. So inside the `if` the variable is guaranteed not to be null.

Type patterns are the first building block of a big idea, **pattern matching**. Instead of taking data apart with step-by-step commands, you describe the *shape* you expect, and the language extracts the parts from it. In the following lessons this idea will grow into `switch` and the destructuring of records.

## Where a pattern variable lives

An ordinary local variable is visible from its declaration to the end of the block. That will not do for a pattern variable: if the check failed, there is no value in it. So Java applies a different rule: the variable is visible wherever the compiler can *prove* that the pattern matched. This is called **flow scoping**.

### After && it is allowed

```java run
Object value = "Java";
if (value instanceof String text && text.length() > 3) {
    System.out.println("a long string: " + text);
}
```
```output
a long string: Java
```

The right-hand side of `&&` is evaluated only if the left-hand side is true. So `text` already exists there. With `||` it is the other way round:

```java compile-fail
Object value = "Java";
if (value instanceof String text || text.length() > 3) {
    System.out.println("string");
}
```

The right-hand side of `||` runs if the left-hand side is *false*, that is, exactly when there is no string. The compiler says `cannot find symbol`: as far as it is concerned, the variable `text` simply does not exist at this point.

### Negation and early exit

The most interesting thing happens when you turn the check around. If the pattern did *not* match, we leave the method; so in all the code below, it did match:

```java run
public class Main {
    static String shout(Object value) {
        if (!(value instanceof String text)) {
            return "not a string";
        }
        // we only get here with a string, and text is visible
        String loud = text.strip();
        return loud + "!".repeat(loud.length());
    }

    public static void main(String[] args) {
        System.out.println(shout(" hey "));
        System.out.println(shout(42));
    }
}
```
```output
hey!!!
not a string
```

The variable is declared inside the condition of the `if`, yet it lives after it. At first that is surprising, but the logic is watertight: there is no way to get here other than through a successful check. This style, "weed out what does not fit at the start, then work without nesting", makes long methods far more readable.

```text
value instanceof String text
            │
     ┌──────┴───────┐
   true           false
     │              │
 text exists    no text
     │              │
 if body,       else, right side of ||,
 right side     code inside if (!(...))
 of &&
```

The parentheses around `value instanceof String text` after the `!` sign are mandatory: negation has a higher precedence than `instanceof`.

:::quiz
In which of these lines is the variable `s` available at the place marked `/* here */`?
- [ ] `if (o instanceof String s || /* here */)`
- [ ] `if (!(o instanceof String s)) { /* here */ }`
- [x] `while (!(o instanceof String s)) { o = next(); } /* here */`
- [ ] `if (o instanceof String s) { } else { /* here */ }`
! The loop ends only when its condition has become false, that is, when the pattern matched, and as long as there is no `break` inside, the compiler understands this. In the other three places we end up precisely when the pattern did not match.
:::

> [!WARNING]
> A pattern variable can shadow a field with the same name, but only where the variable is visible. In a class with a field `name`, the condition `if (o instanceof String name) { … } else { … }` will make `name` mean the variable in the `if` branch and the field in the `else` branch. The program will compile, and the reader will be confused. Choose different names.

## equals in a single expression

Recall the canonical `equals` from the lesson on the object contract: a type check, a cast, a comparison of the fields. With a pattern it shrinks to a single expression:

```java run
import java.util.Objects;

public class Main {
    static final class City {
        private final String name;
        private final int founded;

        City(String name, int founded) {
            this.name = name;
            this.founded = founded;
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof City other
                    && founded == other.founded
                    && name.equals(other.name);
        }

        @Override
        public int hashCode() { return Objects.hash(name, founded); }
    }

    public static void main(String[] args) {
        City a = new City("Lviv", 1256);
        System.out.println(a.equals(new City("Lviv", 1256)));
        System.out.println(a.equals("Lviv"));
        System.out.println(a.equals(null));
    }
}
```
```output
true
false
false
```

Everything is in place: the pattern weeds out foreign types and `null`, and then `&&` does its work. If the class has subclasses with fields of their own, the warnings from that lesson about `getClass()` still apply. A pattern shortens the notation, it does not solve the problem of symmetry.

## What the compiler will not allow

If a check makes no sense, it is better to find out at once. A number will never become a string:

```java compile-fail
Integer number = 5;
if (number instanceof String text) {
    System.out.println(text);
}
```

`incompatible types: Integer cannot be converted to String`. Neither of these classes is an ancestor of the other, and a class in Java has only one parent class, so there can be no object that is both.

A more interesting case is lists. The parameter in angle brackets is needed by the compiler, and at run time it is no longer there: the virtual machine sees just a `List`. This is called **type erasure**, and there is a lesson on it in the chapter on generics. That is why you cannot ask "is this a list *of strings*?":

```java compile-fail
Object value = new ArrayList<String>();
if (value instanceof List<String> names) {
    System.out.println(names.size());
}
```

The compiler replies that `Object` cannot be safely cast to `List<String>`. You may ask about what the machine is really able to check: `List<?>`, that is, "a list of who knows what". And if the type parameter is already known from the variable, there is no need to check it, and everything is allowed:

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    static String inspect(Object value) {
        if (value instanceof List<?> list && !list.isEmpty()) {
            return "a list, first: " + list.get(0);
        }
        return "not a list, or empty";
    }

    static void trim(List<String> names) {
        if (names instanceof ArrayList<String> array) {
            array.trimToSize();        // only ArrayList has it
            System.out.println("memory released");
        }
    }

    public static void main(String[] args) {
        System.out.println(inspect(List.of(7, 8)));
        System.out.println(inspect("text"));
        trim(new ArrayList<>(List.of("a", "b")));
    }
}
```
```output
a list, first: 7
not a list, or empty
memory released
```

## The order of the checks

Often there are several checks in a row. Then you have to start with the most specific. Look at a mistake about which the compiler says nothing:

```java run
public class Main {
    static String kind(Object value) {
        if (value instanceof Number n) {
            return "number " + n;
        } else if (value instanceof Integer i) {
            return "integer " + i;            // nobody will get here
        } else if (value instanceof String s && s.isBlank()) {
            return "blank string";
        } else if (value instanceof String s) {
            return "string " + s;
        }
        return "no idea what";
    }

    public static void main(String[] args) {
        System.out.println(kind(5));
        System.out.println(kind("  "));
        System.out.println(kind("ok"));
    }
}
```
```output
number 5
blank string
string ok
```

Every `Integer` is also a `Number`, so the first branch takes it for itself. The pattern `Number n` is said to **dominate** `Integer i`. With strings it was done right: first the case with an additional condition, then the general one. In an `if` chain it is up to you to watch this. In the `switch` that we will see next, the compiler will do it.

> [!DEEP]
> Such a check costs next to nothing in speed. For a final class it is enough to compare the class pointer in the object's header. For an ordinary class HotSpot keeps a small table of ancestors in every class, so `instanceof` is one or two memory reads. Only checks against an interface are more expensive, and even for those there is a cache of the last result. The cast after a successful check is usually thrown out altogether by the JIT compiler.

## When instanceof is a bad sign

A handy tool is a temptation. If you see something like this, stop:

```java
double area(Shape shape) {
    if (shape instanceof Circle c) return Math.PI * c.r() * c.r();
    if (shape instanceof Square s) return s.side() * s.side();
    return 0;    // a triangle? what triangle?
}
```

This problem is solved by polymorphism: an abstract method `area()` in every shape, and it becomes impossible to forget the triangle. `instanceof` is appropriate when the classes are not yours, when the type really is unknown (an `Object` from outside), or inside `equals`. There is also a third way: a closed `sealed` hierarchy with an exhaustive `switch`. That is just what we are coming to.

:::quiz
What does `Object o = "7"; if (o instanceof Integer n && n > 5) System.out.println("A"); else if (o instanceof String s && s.length() > 5) System.out.println("B"); else System.out.println("C");` print?
- [ ] `A`
- [ ] `B`
- [x] `C`
- [ ] The program will crash with a `ClassCastException`
! The string `"7"` is not an `Integer`, even though it contains a digit, so the first condition is already false at the type check. The second pattern matches, but the length of the string is 1. That leaves `C`. Pattern matching never throws a `ClassCastException`: it either matches or it does not.
:::

:::exercise The sum of scattered numbers
The method `sum` receives an `Object` that may contain anything at all, and returns a `long` according to these rules:

- an `Integer` or a `Long`: the number itself;
- a `String` that consists of digits only and is not empty: the number written in it;
- an `Object[]`: the sum over all its elements, which may be arrays too;
- everything else, including `null`: zero.

Check the string with `text.matches("\\d+")`.

@hint The rules map onto a chain of `if (value instanceof … name) return …;`.
@hint For the string add a condition after `&&`: the pattern variable is already visible there.
@hint For the array, go through the elements and call `sum` recursively.

```java starter
public class Main {
    static long sum(Object value) {
        return 0;   // TODO
    }

    public static void main(String[] args) {
        System.out.println(sum(5));
        System.out.println(sum("120"));
        System.out.println(sum("12 monkeys"));
        Object[] box = {
            1, 2L, "30", null, 'x',
            new Object[] {400, "5000", new Object[] {60_000L}}
        };
        System.out.println(sum(box));
    }
}
```
```java solution
public class Main {
    static long sum(Object value) {
        if (value instanceof Integer number) return number;
        if (value instanceof Long number) return number;
        if (value instanceof String text && text.matches("\\d+")) {
            return Long.parseLong(text);
        }
        if (value instanceof Object[] items) {
            long total = 0;
            for (Object item : items) total += sum(item);
            return total;
        }
        return 0;
    }

    public static void main(String[] args) {
        System.out.println(sum(5));
        System.out.println(sum("120"));
        System.out.println(sum("12 monkeys"));
        Object[] box = {
            1, 2L, "30", null, 'x',
            new Object[] {400, "5000", new Object[] {60_000L}}
        };
        System.out.println(sum(box));
    }
}
```
```output
5
120
0
65433
```
:::

## Summary

- `value instanceof String text` checks the type, casts and names the result in a single action. It becomes impossible to get the cast wrong.
- A pattern variable is visible where it is proven that the pattern matched: to the right of `&&`, in the body of the `if`, and after `if (!(…)) return;` in all the code that follows.
- `null` does not match a type pattern.
- The parameter of a generic type cannot be checked at run time; write `List<?>`.
- In a chain of checks, the more specific must come before the more general.

An `if … else if` chain of five patterns works, but it looks like an old staircase. The next lesson replaces it with a lift: a `switch` that understands types.
