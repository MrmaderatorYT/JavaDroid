# From anonymous class to lambda

We have a list of cities to put in order by the length of their names. The `sort` method knows how to sort, but it does not know *by what*. We have to supply the rule. And that raises a question: how do you hand a method not a number or a string, but a **piece of code**?

For a long time Java's answer was: wrap the code in an object. Anything you can pass as an argument is either a primitive value or a reference to an object, so the comparison rule becomes an object with a `compare` method.

```java run
import java.util.*;

public class Main {
    static class ByLength implements Comparator<String> {
        @Override
        public int compare(String a, String b) {
            return Integer.compare(a.length(), b.length());
        }
    }

    public static void main(String[] args) {
        List<String> cities = new ArrayList<>(
                List.of("Chernivtsi", "Kyiv", "Poltava", "Odesa"));
        cities.sort(new ByLength());
        System.out.println(cities);
    }
}
```
```output
[Kyiv, Odesa, Poltava, Chernivtsi]
```

It works. But count how much of this is actually *our* idea. One thing: "compare the lengths". The rest is ceremony: a class name, `implements`, `@Override`, a signature, braces. For a rule needed in a single place, that is a steep price.

In this lesson we will peel the ceremony off layer by layer until only the idea is left. Then we will look under the hood and find that the JVM does something quite different from what it seems.

## Peeling off the layers

You already know how to remove the first layer. If a class is needed only once, it has no use for a name, and you write it right where it is used. That is an **anonymous class**:

```java
cities.sort(new Comparator<String>() {
    @Override
    public int compare(String a, String b) {
        return Integer.compare(a.length(), b.length());
    }
});
```

Now look at this text through the compiler's eyes. It knows that `cities` is a `List<String>`. It knows that its `sort` method expects a `Comparator<? super String>`. It opens `Comparator` and sees exactly one method without an implementation: `int compare(T, T)`. So the name of the interface, the name of the method, the parameter types and the result type are **known without us**. Only two things are unknown: what we will call the parameters and what we will do with them.

So let us keep just those:

```java
cities.sort((String a, String b) -> {
    return Integer.compare(a.length(), b.length());
});
```

This is already a **lambda expression**, or simply a lambda: parameters, an arrow, a body. The compiler can work out the parameter types by itself too, and if the body is a single expression, the braces and the `return` become unnecessary:

```java run
List<String> cities = new ArrayList<>(
        List.of("Chernivtsi", "Kyiv", "Poltava", "Odesa"));

cities.sort((a, b) -> Integer.compare(a.length(), b.length()));
System.out.println(cities);

cities.sort((a, b) -> Integer.compare(b.length(), a.length()));
System.out.println(cities);
```
```output
[Kyiv, Odesa, Poltava, Chernivtsi]
[Chernivtsi, Poltava, Odesa, Kyiv]
```

Six lines have turned into one, and it reads almost like a sentence: "take `a` and `b`, compare their lengths". That is exactly why lambdas appeared in Java 8, in 2014. The name is much older: in the 1930s the mathematician Alonzo Church created the *lambda calculus*, where a function was denoted by the Greek letter λ.

## Every way to write one

There are not many rules, and it is worth seeing them all together once:

| Form | When you can use it |
|---|---|
| `() -> 42` | no parameters, the parentheses are required |
| `x -> x * 2` | exactly one parameter with no type |
| `(x) -> x * 2` | the same, parentheses are always allowed |
| `(a, b) -> a + b` | several parameters, the compiler infers the types |
| `(int a, int b) -> a + b` | types given, and then for *all* of them |
| `(var a, var b) -> a + b` | since Java 11; useful mainly for annotations |
| `x -> { …; return y; }` | a block body, we write `return` ourselves |

There are two kinds of body. An **expression** is evaluated, and its value becomes the result. A **block** in braces is ordinary statements, just as in a method, and if a result is needed, so is a `return`. You cannot mix the two: `x -> return x * 2` does not compile, because `return` is a statement, not an expression.

> [!TIP]
> A block of two or three lines still reads well. If a lambda body has grown to ten, give it a name: move it into an ordinary method and call that from the lambda. Your stack traces will thank you too: they will show a meaningful name instead of `lambda$main$3`.

## What type does a lambda have

Let us try to store a lambda in a variable and leave the type to the compiler:

```java compile-fail
var twice = x -> x * 2;
System.out.println(twice);
```

`javac` answers `cannot infer type for local variable twice`, and goes on to explain: `lambda expression needs an explicit target-type`.

Here is the main idea of the lesson. **A lambda has no type of its own.** The expression `5` has type `int`, the expression `"oops"` has type `String`, but nothing definite can be said about `x -> x * 2`. What is `x`? An `int`? A `double`? What is the method that will run all this called? Only the place where you put the lambda has the answers. The type of that place is called the **target type**.

That is why the same text becomes different things:

```java run
IntUnaryOperator a = x -> x * 2;
DoubleUnaryOperator b = x -> x * 2;
Function<Integer, Integer> c = x -> x * 2;

System.out.println(a.applyAsInt(21));
System.out.println(b.applyAsDouble(21));
System.out.println(c.apply(21));
```
```output
42
42.0
42
```

Three identical lambdas, three different types, and the methods have different names: `applyAsInt`, `applyAsDouble`, `apply`. (These are ready-made interfaces from the standard library; the next lesson is about them.) Notice also that you do not "call" the lambda itself: `a(21)` does not compile. Java has no separate function type, so you always call a method of an interface.

A lambda can get its target type from several places: from the variable it is assigned to; from the parameter of the method it is passed to; from the return type, if it stands after `return`; or from an explicit cast.

## Functional interfaces

So where can you put a lambda? Wherever a **functional interface** is expected: an interface with exactly one abstract method. The lambda becomes the implementation of that method. If there were two abstract methods, the compiler would not know which of them you had written.

Only abstract methods count. There can be as many `default` and `static` ones as you like, because they already have a body. Let us write our own:

```java run
public class Main {
    @FunctionalInterface
    interface Rule {
        boolean check(String password);

        default Rule and(Rule other) {
            return p -> this.check(p) && other.check(p);
        }

        static Rule minLength(int n) {
            return p -> p.length() >= n;
        }
    }

    public static void main(String[] args) {
        Rule hasDigit = p -> {
            for (char c : p.toCharArray()) {
                if (Character.isDigit(c)) return true;
            }
            return false;
        };
        Rule strong = Rule.minLength(8).and(hasDigit);

        System.out.println(strong.check("kitty"));
        System.out.println(strong.check("kitty2026"));
        System.out.println(strong.check("averylongkitty"));
    }
}
```
```output
false
true
false
```

`Rule` has three methods but only one abstract one, `check`. The lambda `p -> p.length() >= n` gives it a body.

The `@FunctionalInterface` annotation is optional: a lambda fits any interface with a single abstract method. But it protects you from your colleagues (and from yourself six months from now). If someone adds a second abstract method, the error appears in the interface itself, not in the hundred places where lambdas were used:

```java compile-fail
@FunctionalInterface
interface Rule {
    boolean check(String password);
    String describe();
}
```

`javac` says `Unexpected @FunctionalInterface annotation` and gives the reason: `multiple non-overriding abstract methods found in interface Rule`.

> [!NOTE]
> If you open the source of `Comparator`, you will find *two* abstract methods: `compare` and `equals`. So why is it functional? Because `equals(Object)` exists in the class `Object`, and every object already has an implementation of it. The specification does not count methods that repeat the public methods of `Object` as abstract.

:::quiz
Which of these can be implemented with a lambda?
- [ ] `interface A { void open(); void close(); }`
- [ ] `interface B { default void run() { } }`
- [x] `interface C { int f(int x); boolean equals(Object o); }`
- [ ] `abstract class D { abstract int f(int x); }`
! In `C` only `f` counts as abstract, because `equals` is in `Object`. `A` has two abstract methods and `B` has none, so a lambda would have nothing to implement. And `D` is a class, even if an abstract one; lambdas work only with interfaces.
:::

## When the compiler is lost

What happens when there are several target types? Suppose we have two overloaded methods:

```java compile-fail
public class Main {
    interface IntRule { boolean test(int x); }
    interface TextRule { boolean test(String x); }

    static void check(IntRule r) { }
    static void check(TextRule r) { }

    public static void main(String[] args) {
        check(x -> true);
    }
}
```

`reference to check is ambiguous`. The lambda `x -> true` suits both equally well. The cure is simple: give a hint about the type. You can name the parameter type, `check((int x) -> true)`, or cast the whole lambda, `check((IntRule) x -> true)`. And if you are the author of those methods, better give them different names. Overloading methods by different functional interfaces is a bad idea, and now you know why.

For the same reason you cannot write `Object o = () -> {};`. The class `Object` is not a functional interface, and the compiler has nothing to tell it what exactly you are creating. But `Object o = (Runnable) () -> {};` does work.

## A lambda is not an anonymous class

So far we have acted as if a lambda were shorthand for an anonymous class. In simple cases you will see no difference. But there is one, and it shows most clearly in the word `this`.

An anonymous class is a class: it creates a new object with its own `this` and its own fields. A lambda **does not create** a new scope for `this`. Inside it, `this` means the same as it does one line above:

```java run
import java.util.function.Supplier;

public class Main {
    @Override
    public String toString() { return "I am Main"; }

    void demo() {
        Supplier<String> old = new Supplier<>() {
            @Override
            public String get() { return this.toString(); }
            @Override
            public String toString() { return "I am anonymous"; }
        };
        Supplier<String> lambda = () -> this.toString();

        System.out.println(old.get());
        System.out.println(lambda.get());
    }

    public static void main(String[] args) {
        new Main().demo();
    }
}
```
```output
I am anonymous
I am Main
```

The same goes for variable names. A lambda lives in the same scope as the code around it, so its parameter cannot have a name already taken by a local variable:

```java compile-fail
String name = "Olia";
Consumer<String> greet = name -> System.out.println("Hello, " + name);
greet.accept("Ihor");
```

`variable name is already defined`. An anonymous class would have allowed this shadowing. A lambda considers itself part of the method, and a method cannot have two variables called `name`. This was a deliberate choice by the language designers: you can read a lambda as ordinary code, without wondering whether familiar words have changed their meaning inside the braces.

:::quiz
A method of the object `window` contains `button.onClick(() -> this.close());`. Whose `close` method is called?
- [x] The one belonging to `window`
- [ ] The one belonging to `button`, because the lambda was passed to it
- [ ] The one belonging to the object the compiler created for the lambda
- [ ] Nobody's: `this` is forbidden in a lambda
! `this` in a lambda means the same as it does next to the lambda, that is, `window`. Whoever calls the lambda later has no effect on that. An anonymous class would have had its own `this`.
:::

## What happens under the hood

After compilation an anonymous class becomes a separate file: `Main$1.class`, `Main$2.class` and so on. Each has to be found, read, verified and loaded. If lambdas did the same, a program with a thousand lambdas would drag a thousand files behind it. The authors of Java 8 chose another way.

The compiler moves the lambda's body into an ordinary private method of the same class. You can even see it if you ask the class about its methods (this is reflection, which has a chapter of its own):

```java run jvm
import java.lang.reflect.Method;
import java.util.function.IntUnaryOperator;

public class Main {
    public static void main(String[] args) {
        IntUnaryOperator square = x -> x * x;
        System.out.println(square.applyAsInt(9));

        for (Method m : Main.class.getDeclaredMethods()) {
            System.out.println(m.getName()
                    + ", hidden: " + m.isSynthetic());
        }
        System.out.println(square.getClass().getSimpleName());
    }
}
```
```output any
81
main, hidden: false
lambda$main$0, hidden: true
Main$$Lambda/0x00007f1c01000a00
```

There is our `x * x`: a method with a strange name that we never wrote. Your name may differ slightly, because the compiler picks it.

Where the lambda itself stood, the bytecode has an `invokedynamic` instruction. It translates roughly as "I do not yet know how to make an `IntUnaryOperator` object; when you get here for the first time, ask a specialist". The specialist is `LambdaMetafactory` from the standard library. The sequence goes like this:

```text
first time the line runs          every time after
────────────────────────          ────────────────
invokedynamic
   │
   ▼
LambdaMetafactory
   │ creates a class in memory:
   │ applyAsInt(x) calls
   │ lambda$main$0(x)
   ▼
the line "remembers" how ───────► uses what is ready,
to make the object                skips the factory
```

A class does appear after all, that very `Main$$Lambda/0x…`, but **at run time**, only if execution gets as far as the lambda, and without a single file on disk. What is more, the method can change in a new version of the JVM without your program being recompiled: the bytecode says "make a lambda", not "how exactly".

> [!DEEP]
> If a lambda takes nothing from outside (like `x -> x * x`), HotSpot creates one object and returns it every time. If it does, each execution of the line produces a new object with the captured values. The language specification promises neither: it says only that the object may be new or may be shared. So never compare lambdas with `==`, and do not use them as a monitor in `synchronized`.

On Android the route is different. ART has no `LambdaMetafactory` of the kind HotSpot has, so D8, the tool that prepares code for the phone, turns every lambda into a small hidden class itself, before the program ever starts. For your program it makes no difference: the language promises the behaviour, not the method.

## When you still need an anonymous class

Lambdas have not replaced it entirely. The anonymous class stays if:

- you have to implement an interface with several methods or extend a class;
- the object needs a field of its own, that is, state between calls;
- the code inside needs the `this` of that very object, for instance so that a listener can unsubscribe itself.

In all other cases write a lambda.

:::exercise A pipeline of edits
Imagine a simple text editor: it has a list of edits and applies them one after another. Each edit takes a string and returns a new one.

Declare a functional interface `Edit` with a single method, `String apply(String text)`. Write a method `applyAll` that runs a text through all the edits in order. In `main`, replace the three stubs with lambdas:

1. remove the spaces at both ends (`strip`);
2. replace every space with `_`;
3. append `!` as many times as there are characters in the text, but no more than three.

The program has to print the result for `"  good day  "` and for `"I"`.

@hint The first two lambdas are one expression each: `t -> t.strip()` and `t -> t.replace(' ', '_')`.
@hint For the third, `"!".repeat(Math.min(3, t.length()))` is handy.
@hint `applyAll` is a loop that keeps reassigning `text = edit.apply(text)`.

```java starter
import java.util.List;

public class Main {
    @FunctionalInterface
    interface Edit {
        String apply(String text);
    }

    static String applyAll(String text, List<Edit> edits) {
        return text;            // TODO: apply all the edits
    }

    public static void main(String[] args) {
        Edit trim = t -> t;     // TODO
        Edit join = t -> t;     // TODO
        Edit shout = t -> t;    // TODO
        List<Edit> edits = List.of(trim, join, shout);
        System.out.println(applyAll("  good day  ", edits));
        System.out.println(applyAll("I", edits));
    }
}
```
```java solution
import java.util.List;

public class Main {
    @FunctionalInterface
    interface Edit {
        String apply(String text);
    }

    static String applyAll(String text, List<Edit> edits) {
        for (Edit edit : edits) {
            text = edit.apply(text);
        }
        return text;
    }

    public static void main(String[] args) {
        Edit trim = t -> t.strip();
        Edit join = t -> t.replace(' ', '_');
        Edit shout = t -> t + "!".repeat(Math.min(3, t.length()));
        List<Edit> edits = List.of(trim, join, shout);
        System.out.println(applyAll("  good day  ", edits));
        System.out.println(applyAll("I", edits));
    }
}
```
```output
good_day!!!
I!
```
:::

## Summary

- A lambda is a way to pass behaviour as a value: parameters, an arrow, and a body that is an expression or a block.
- A lambda has no type of its own. The place where you put it provides one, and a functional interface has to be expected there, that is, an interface with one abstract method.
- `@FunctionalInterface` asks the compiler to make sure the method stays the only one.
- `this` and variable names mean the same in a lambda as in the code around it. An anonymous class has its own `this`.
- The compiler hides the lambda's body in a private method, and the object is created at run time through `invokedynamic`.

We have just written `Rule` and `Edit`, and before that we caught a glimpse of `Function` and `Supplier`. Do you have to invent an interface of your own every time? Mostly not: the standard library has a ready-made set for this, and it is worth knowing your way around it with your eyes closed.
