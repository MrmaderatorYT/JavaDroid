# The hierarchy: Throwable, Error, checked and unchecked

Here is a method with two calls. Both can end in an exception: the first if the string is not a number, the second if the sleep is interrupted.

```java compile-fail
class Demo {
    static void pause(String text) {
        int millis = Integer.parseInt(text);
        Thread.sleep(millis);
    }
}
```

```text
error: unreported exception InterruptedException;
       must be caught or declared to be thrown
        Thread.sleep(millis);
                    ^
```

The compiler is indifferent to `parseInt`, which fails every day in thousands of programs. Yet because of `Thread.sleep`, which hardly ever throws, it refuses to build the program. Why the double standard?

The answer is hidden in the family tree of exceptions. Whose descendant your exception is determines both whether the compiler steps in and whether it is worth catching.

## The tree

You cannot `throw` just anything, only an object of the class `Throwable` or one of its descendants. These are the main branches:

```text
Object
└── Throwable
    ├── Error                             trouble with the
    │   ├── OutOfMemoryError              environment
    │   └── StackOverflowError …
    └── Exception
        ├── IOException                   ┐
        ├── InterruptedException          │ checked
        ├── …                             ┘
        └── RuntimeException              ┐
            ├── NullPointerException      │ unchecked
            ├── IllegalArgumentException  │
            └── …                         ┘
```

In reality `OutOfMemoryError` and `StackOverflowError` sit one floor lower, under `VirtualMachineError`, but for the big picture that does not matter.

`Throwable` gathers everything they have in common: the message (`getMessage()`), the trace (`getStackTrace()`), and the cause (`getCause()`), which gets a lesson of its own. The descendants add almost nothing. Their main value is the *type* itself: by the type a handler decides whether this is its business.

Let us look at the pedigrees of a few acquaintances:

```java run
import java.io.FileNotFoundException;

public class Main {
    static void lineage(Throwable t) {
        StringBuilder line = new StringBuilder();
        Class<?> type = t.getClass();
        while (type != Object.class) {
            line.append(type.getSimpleName());
            type = type.getSuperclass();
            if (type != Object.class) line.append(" → ");
        }
        System.out.println(line);
    }

    public static void main(String[] args) {
        lineage(new NumberFormatException());
        lineage(new FileNotFoundException());
        lineage(new ArrayIndexOutOfBoundsException());
        lineage(new AssertionError());
    }
}
```
```output
NumberFormatException → IllegalArgumentException → RuntimeException → Exception → Throwable
FileNotFoundException → IOException → Exception → Throwable
ArrayIndexOutOfBoundsException → IndexOutOfBoundsException → RuntimeException → Exception → Throwable
AssertionError → Error → Throwable
```

There is a logic to these chains. "The string is not a number" is a special case of "a bad argument". "File not found" is a special case of "trouble with input/output". The closer to the root, the more general the statement. This gives a handler a choice: react to the exact problem or to a whole family.

The last line shows that the `Error` branch is not only about an ailing JVM. `AssertionError` is thrown by code that has discovered that its own basic assumption is broken. What all `Error`s share is something else: an ordinary program should not count on recovering from them.

## Two worlds: checked and unchecked

Now for the double standard. All exceptions fall into two groups, and the border runs right through the tree:

- **Unchecked**: `RuntimeException`, `Error` and all their descendants.
- **Checked**: *everything else*, that is, `Exception` with the rest of its descendants, and even `Throwable` itself.

Checked exceptions are subject to the rule **"catch or declare"**. If such an exception can arise in a method, the method must either catch it or honestly state it in its header with the word `throws`. The compiler allows no third option.

In our example we will be helped by `Reader`, a source of text from the standard library. It can be a file, a network connection or, as here, a plain string (`StringReader`). Reading from it declares the checked `IOException`:

```java run
import java.io.*;

public class Main {
    // option 1: declare it and let the caller decide
    static String firstLine(Reader source) throws IOException {
        BufferedReader reader = new BufferedReader(source);
        return reader.readLine();
    }

    // option 2: handle it here
    static String titleOrDefault(Reader source) {
        try {
            return firstLine(source);
        } catch (IOException e) {
            return "(untitled)";
        }
    }

    public static void main(String[] args) {
        System.out.println(titleOrDefault(new StringReader("Dracula\n…")));

        Reader broken = new StringReader("Emma");
        try {
            broken.close();
        } catch (IOException e) {
            System.out.println("could not close it");
        }
        System.out.println(titleOrDefault(broken));   // already closed
    }
}
```
```output
Dracula
(untitled)
```

Unchecked exceptions can be thrown without a mention anywhere. That is why `parseInt` does not bother the compiler: `NumberFormatException` is a descendant of `RuntimeException`.

All of this is checked by the **compiler** alone. In the JVM there is no difference between the groups: in bytecode both fly in the same way.

### Why they were divided

The idea was this. Errors come in two kinds.

The first kind is **external circumstances**: the file was deleted, the network disappeared, the server replied with nonsense. The program may be written flawlessly and they will happen all the same. The author of a method knows about them in advance and wants to make sure the caller *cannot* forget them. Hence the compulsory handling.

The second kind is **programmer mistakes**: going outside an array, calling a method on `null`, passing a negative age. You do not "recover" from these, you *fix* them in the code. If every array access required a `try`, a program would become impossible to read.

> [!NOTE]
> The division is important but not perfect, and `NumberFormatException` is a good example. If the number was typed in by a user, it is an external circumstance, although the exception is unchecked. The compiler will not remind you about it, so you have to remember it yourself.

:::quiz
A class is declared as `class PaymentException extends Exception`. A method throws it and does not mention it in the header. What happens?
- [ ] All is well: the compiler does not check custom exceptions
- [ ] The program compiles, but the exception turns into a `RuntimeException`
- [x] A compile error: the exception is checked, it must be handled or declared
- [ ] The compiler issues a warning and the program works
! Whether an exception is checked depends on its place in the tree, not on whose class it is. `PaymentException` extends `Exception` bypassing `RuntimeException`, so it is checked. The JVM performs no conversions.
:::

## A thirty-year argument

Checked exceptions are one of the most controversial ideas in Java. Of the well-known languages that came later, almost none repeated it: C#, Kotlin and Scala manage without them. Why?

Supporters say: the signature becomes honest. The header `readLine() throws IOException` shows what can go wrong, and there is no need to look for it in the documentation.

Critics reply that in practice people get tired and do something worse. The worst of all looks like this:

```java
try {
    config.load();
} catch (IOException e) {
    // cannot happen
}
```

The compiler has gone quiet, and the error has vanished without a trace. Another trouble is scale: if a method at the bottom of a large system starts throwing a new checked exception, headers have to be edited along the entire chain of calls. And when lambdas arrived in Java 8, it turned out that the standard functional interfaces such as `Function` declare no checked exceptions, so a method with `throws IOException` cannot simply be used in them.

Modern practice is somewhere in the middle. Many libraries, Spring among them, deliberately moved to unchecked exceptions. Still, checked ones remain a sensible choice when the caller *really can* do something: try again, show a message, fall back on a spare copy. How to choose for your own classes is something we will discuss in the lesson after next.

### The compiler watches catch as well

The rule works in the opposite direction too. Catching a checked exception that cannot possibly arise is forbidden:

```java compile-fail
import java.io.IOException;

class Demo {
    static int add(int a, int b) {
        try {
            return a + b;
        } catch (IOException e) {
            return 0;
        }
    }
}
```

```text
error: exception IOException is never thrown
       in body of corresponding try statement
```

This is useful: if a method stops throwing `IOException`, the compiler will point out all the handlers that have become superfluous. For `Exception` and `Throwable` there is an exception to the rule (pardon the pun): they may always be caught, because there are unchecked ones among their descendants, and those can arise anywhere.

## The most common acquaintances

These are the exceptions you will meet first. Behind almost every one stands a typical cause, and knowing it is half the diagnosis.

| Exception | When it arises | What usually happened |
|---|---|---|
| `NullPointerException` | calling a method or using a field on `null` | a field was not initialised, or the result of `map.get(…)` was not checked |
| `ArrayIndexOutOfBoundsException` | an index outside the array | `<=` instead of `<` in a loop |
| `StringIndexOutOfBoundsException` | the same for a string | `substring` on a shorter string than expected |
| `ClassCastException` | a wrong cast | a raw type or a forgotten `instanceof` check |
| `NumberFormatException` | `Integer.parseInt("12 ")` | an extra space, an empty string, a fraction instead of an integer |
| `ArithmeticException` | integer division by zero | an empty data set when computing an average |
| `IllegalArgumentException` | the method does not accept the value | conditions described in the documentation were violated |
| `IllegalStateException` | the action comes at the wrong time | say, the object is already closed or not started yet |
| `UnsupportedOperationException` | the action is not supported | changing an immutable collection, for example `List.of(1).add(2)` |
| `ConcurrentModificationException` | a collection was changed while being traversed | removing elements right inside a `for` loop |
| `IOException` | an input/output failure | the file vanished, the connection was broken |
| `InterruptedException` | a thread was asked to stop | see the chapter on threads |

Two rows of the table surprise beginners the most, so let us reproduce them:

```java run
public class Main {
    public static void main(String[] args) {
        java.util.List<Integer> fixed = java.util.List.of(1, 2, 3);
        try {
            fixed.add(4);
        } catch (UnsupportedOperationException e) {
            System.out.println("this list is immutable");
        }

        var numbers = new java.util.ArrayList<>(fixed);
        try {
            for (Integer n : numbers) {
                if (n == 1) numbers.remove(n);
            }
        } catch (java.util.ConcurrentModificationException e) {
            System.out.println("changed during traversal: " + numbers);
        }

        numbers.removeIf(n -> n == 2);     // while this is fine
        System.out.println(numbers);
    }
}
```
```output
this list is immutable
changed during traversal: [2, 3]
[3]
```

In the second case the word *concurrent* is misleading: there is only one thread here. The loop's "bookmark" (the iterator) simply noticed that the book had been rewritten behind its back and refused to read on. Note that the removal itself *did happen*; the exception appeared at the next step.

> [!TIP]
> In the message of a `NullPointerException` a modern JVM names *what exactly* was `null` (the feature appeared in Java 14 and has been on by default since 15): for example, `Cannot invoke "String.length()" because "this.name" is null`. When there are several dots in a row on one line, this saves a lot of time. On Android the text is different (`Attempt to invoke virtual method … on a null object reference`), but it too names the method that was being called. Read the message, not only the class name.

## What to catch and what not to

Simple rules follow from the tree.

**Error is usually not caught.** Memory ran out, the stack overflowed, a class was not found: these are troubles with the environment itself, and most programs have no sensible reaction to them. There are exceptions to this rule, and the whole next chapter is about them.

**RuntimeException is a sign of a mistake in the code.** Catching a `NullPointerException` so that the program "does not crash" is like taping over the "check engine" light. Fix the cause. The exception to the rule is unchecked exceptions that really describe external data, such as `NumberFormatException` on user input.

**Catch the narrowest type you know what to do with.** The handler `catch (Exception e)` grabs everything, including things you never thought of:

```java run
public class Main {
    static String userName = null;    // forgot to fill it in

    static int port(String text) {
        try {
            System.out.println("read by " + userName.trim());
            return Integer.parseInt(text);
        } catch (Exception e) {
            return 8080;              // "probably not a number"
        }
    }

    public static void main(String[] args) {
        System.out.println(port("9000"));
    }
}
```
```output
8080
```

The string `"9000"` is impeccable, and yet the port is 8080. The real error, a `NullPointerException` on `userName`, was swallowed by a handler meant for something else. With `catch (NumberFormatException e)` the program would have crashed at once and shown the exact line. No need to spend hours finding out why "the settings are not being applied".

Catching `Exception` wholesale is still necessary sometimes, but in special places: at the boundaries of an application, where it matters that the failure of one action does not bring down the whole program. The lesson "Handlers" is about those.

:::quiz
A program reads an age from a text field and calls `Integer.parseInt`. What is the right way to deal with `NumberFormatException`?
- [x] Catch exactly that and ask for the number again
- [ ] Do not catch it: it is a `RuntimeException`, hence a programmer's mistake
- [ ] Catch `Exception` so as not to miss anything
- [ ] Declare `throws NumberFormatException` and do nothing else
! Bad input is an ordinary circumstance, not a bug, and there is a sensible reaction to it. The rule "do not catch RuntimeException" is about mistakes in the code. `catch (Exception e)` would hide real bugs too, and `throws` for an unchecked exception changes nothing: the program would crash.
:::

:::exercise An exception sorter
Write a method `kind` that returns one of three words for any `Throwable`:

- `error` for `Error` and its descendants;
- `unchecked` for `RuntimeException` and its descendants;
- `checked` for everything else.

For each object the program prints the class name, a colon and the result. The last object in the list, a `Throwable`, is deliberately tricky: recall the exact wording of the rule.

@hint Check with `instanceof`, starting with `Error` and `RuntimeException`.
@hint Do not compare class names: `NumberFormatException` has to be recognised by its ancestor, not by its name.

```java starter
import java.io.*;

public class Main {
    static String kind(Throwable t) {
        return "?";   // TODO
    }

    public static void main(String[] args) {
        Throwable[] all = {
                new NumberFormatException(),
                new EOFException(),
                new AssertionError(),
                new InterruptedException(),
                new UncheckedIOException(new IOException()),
                new Throwable()
        };
        for (Throwable t : all) {
            System.out.println(t.getClass().getSimpleName() + ": " + kind(t));
        }
    }
}
```
```java solution
import java.io.*;

public class Main {
    static String kind(Throwable t) {
        if (t instanceof Error) return "error";
        if (t instanceof RuntimeException) return "unchecked";
        return "checked";
    }

    public static void main(String[] args) {
        Throwable[] all = {
                new NumberFormatException(),
                new EOFException(),
                new AssertionError(),
                new InterruptedException(),
                new UncheckedIOException(new IOException()),
                new Throwable()
        };
        for (Throwable t : all) {
            System.out.println(t.getClass().getSimpleName() + ": " + kind(t));
        }
    }
}
```
```output
NumberFormatException: unchecked
EOFException: checked
AssertionError: error
InterruptedException: checked
UncheckedIOException: unchecked
Throwable: checked
```
:::

## Summary

- Only `Throwable` and its descendants can be thrown. The two big branches are `Error` (trouble with the environment) and `Exception` (the rest).
- Unchecked exceptions are `RuntimeException`, `Error` and their descendants. Everything else, even `Throwable` itself, is checked.
- The compiler demands that a checked exception be handled or declared with `throws`. The JVM knows nothing of this division.
- The idea: checked ones are for circumstances you can react to, unchecked ones for mistakes in the code. In practice the border is blurred.
- Catch the narrowest type. A `catch` that is too broad hides real errors.

Several times now we have written `try` and `catch` as if in passing. Next we take this construct apart in detail, together with `finally`, which knows how to give you a nasty surprise.
