# try, catch, finally

Try to guess what this program prints. Take your time, there are not many options: 1, 2 or an error.

```java run
public class Main {
    @SuppressWarnings("finally")
    static int riddle() {
        try {
            throw new IllegalStateException("all is lost");
        } catch (IllegalStateException e) {
            return 1;
        } finally {
            return 2;
        }
    }

    public static void main(String[] args) {
        System.out.println(riddle());
    }
}
```
```output
2
```

The method had already said `return 1`, and 2 came back. If that strikes you as unfair, you are on the right track: one should not write like this, and by the end of the lesson it will be clear why. But first let us walk through the construct from the beginning, so that every part of it becomes predictable.

## One attempt, several handlers

The `try` block encloses actions that may fail. It is followed by one or more `catch` clauses, each naming the type of exception it agrees to take. The JVM goes through them **from top to bottom** and enters the *first* one that fits. The rest are skipped, even if they would have fitted too.

```java run
public class Main {
    static String describe(String[] args, int index) {
        try {
            String text = args[index];
            int divisor = Integer.parseInt(text);
            return "100 / " + divisor + " = " + 100 / divisor;
        } catch (NumberFormatException e) {
            return "not a number";
        } catch (ArithmeticException e) {
            return "we do not divide by zero";
        } catch (RuntimeException e) {
            return "other: " + e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) {
        String[] data = {"4", "zero", "0"};
        for (int i = 0; i < 4; i++) {
            System.out.println(describe(data, i));
        }
    }
}
```
```output
100 / 4 = 25
not a number
we do not divide by zero
other: ArrayIndexOutOfBoundsException
```

"Fits" means "is of this type or a descendant of it", as in `instanceof`. The last clause, `catch (RuntimeException e)`, would have accepted all three errors, but it got only the one the previous clauses had declined. That is why handlers are written **from narrow to broad**. And if you mix up the order?

```java compile-fail
import java.io.*;

class Demo {
    static int read(InputStream in) {
        try {
            return in.read();
        } catch (IOException e) {
            return -1;
        } catch (FileNotFoundException e) {
            return -2;
        }
    }
}
```

```text
error: exception FileNotFoundException has already been caught
```

`FileNotFoundException` is a descendant of `IOException`, so the second handler would never get its turn. The compiler notices dead code and does not let you leave it there.

### When the reaction is the same

Sometimes different exceptions call for the same response. There is no need to copy the body: the types are joined with a bar, `|`. This is **multi-catch**, and it appeared in Java 7:

```java run
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

public class Main {
    static int daysInYear(String text) {
        try {
            int dash = text.indexOf('-');
            if (dash < 0) return LocalDate.of(
                    Integer.parseInt(text), 1, 1).lengthOfYear();
            return LocalDate.parse(text).lengthOfYear();
        } catch (NumberFormatException | DateTimeParseException e) {
            System.out.println("  did not understand: " + text);
            return 0;
        }
    }

    public static void main(String[] args) {
        System.out.println(daysInYear("2024"));
        System.out.println(daysInYear("2026-12-22"));
        System.out.println(daysInYear("last year"));
        System.out.println(daysInYear("22-12-2026"));
    }
}
```
```output
366
365
  did not understand: last year
0
  did not understand: 22-12-2026
0
```

The types in a multi-catch must be *unrelated*: `IOException | FileNotFoundException` does not compile, because the second is already part of the first. And the variable `e` itself is implicitly `final` here, so you cannot assign anything else to it. Its type is the closest common ancestor of the listed classes, so only that ancestor's methods are available, not the methods specific to each of them.

:::quiz
A `try` is followed by `catch (IllegalArgumentException e)` and `catch (NumberFormatException e)`, in exactly that order. What happens?
- [ ] `NumberFormatException` goes to the second handler, because it is more precise
- [ ] Both handlers run, one after the other
- [ ] The program compiles, but the second handler never fires
- [x] The program does not compile
! The JVM takes the first handler that fits, not the most precise one, and `NumberFormatException` is a descendant of `IllegalArgumentException`. So the second would be unreachable, and the compiler treats that as an error, not merely as a warning.
:::

## What is visible inside

The curly braces of `try` are an ordinary scope. A variable declared inside does not exist outside, and that includes `catch` and `finally`:

```java
try {
    int count = Integer.parseInt(text);
} catch (NumberFormatException e) {
    System.out.println(count);   // error: count is unknown
}
```

This is not a whim. If the exception arose on the very first line, `count` may never have come into being. If you need a variable after the block, declare it before the block.

Another misunderstanding concerns the handlers themselves. A `catch` protects only its own `try`, not the neighbouring `catch` clauses. If a new exception arises *in a handler*, the neighbour below will not catch it: it flies out, to whoever called the method. This is often used on purpose: catch it, write it to the log, throw it on with a simple `throw e;`.

> [!NOTE]
> Do not make a `try` half a page long. The fewer lines there are inside, the clearer it is *what exactly* can fail. A large block with a dozen actions and a single `catch` gives you no way of telling how far things got.

## finally: come what may

Sometimes an action has to be performed *whatever* happens: hide the loading indicator, release a lock, put a counter back in place. Simply writing a line after the `try` is not enough: if the exception flies on, that line is never reached. That is what the `finally` block is for.

Let us trace all three possible paths:

```java run
public class Main {
    static void step(String text) {
        System.out.println("start " + text);
        try {
            int n = Integer.parseInt(text);
            System.out.println("  try: " + 10 / n);
        } catch (NumberFormatException e) {
            System.out.println("  catch");
        } finally {
            System.out.println("  finally");
        }
        System.out.println("  after");
    }

    public static void main(String[] args) {
        step("5");       // no exception
        step("five");    // the exception is caught
        try {
            step("0");   // the exception is not caught inside
        } catch (ArithmeticException e) {
            System.out.println("main: division by zero");
        }
    }
}
```
```output
start 5
  try: 2
  finally
  after
start five
  catch
  finally
  after
start 0
  finally
main: division by zero
```

The third case is the most interesting. There is no suitable `catch`, the exception is flying outwards, but *before* throwing off the frame of `step` the JVM executes its `finally`. The line "after" was not printed. So `finally` is the one place in a method that nothing gets past: neither normal completion, nor an exception, nor `return`, nor `break`.

```text
          try ─────── no exception ───────┐
           │                              │
       exception                          ▼
           │                           finally ──▶ onwards
     ┌─────┴──────┐                       ▲
     ▼            ▼                       │
 catch fits ──────┼───────────────────────┘
             no catch fits ──▶ finally ──▶ exception
                                           flies higher
```

### Is it really always?

Almost. `finally` is not executed if the JVM itself disappears: `System.exit` was called, the system was switched off, the process was killed from outside.

```java run jvm
try {
    System.out.println("working");
    System.exit(0);
} finally {
    System.out.println("nobody will see this");
}
```
```output
working
```

An infinite loop or a deadlock inside `try` will also keep you from ever reaching `finally`. On Android this matters for one more reason: the system may remove an app's process to free memory without any warning to your code. So do not rely on `finally` to save data you cannot afford to lose. Save it straight away.

:::quiz
A `try` contains `return compute();`, and the `finally` contains `System.out.println("end");`. The method `compute` prints `counting` and completes normally. What does the program print?
- [ ] Only `counting`: after `return` the method is finished
- [x] `counting`, then `end`
- [ ] `end`, then `counting`
- [ ] `counting`, and `end` only if `compute` throws an exception
! First the expression after `return` is evaluated and its result is remembered. Then, before the method is actually left, `finally` runs. Only after that is the value handed to the caller.
:::

## Two traps of finally

### The return that swallows

Now the riddle from the beginning of the lesson makes sense. `return 1` in the `catch` remembered the value 1 and went off to execute `finally`. And there stands *its own* `return 2`. It starts a new completion of the method and cancels the previous one, whatever it was. Had the previous completion been an exception, that would have vanished too:

```java run
public class Main {
    @SuppressWarnings("finally")
    static boolean save(String data) {
        boolean ok = false;
        try {
            if (data == null) {
                throw new IllegalArgumentException("nothing to save");
            }
            ok = true;
        } finally {
            return ok;      // the exception has just vanished
        }
    }

    static int counter() {
        int n = 1;
        try {
            return n;
        } finally {
            n = 100;        // too late
        }
    }

    public static void main(String[] args) {
        System.out.println(save(null));
        System.out.println(counter());
    }
}
```
```output
false
1
```

The method `save` had no `catch` at all, and yet the `IllegalArgumentException` dissolved without a trace. That is why `return`, `break`, `continue` and `throw` in `finally` are considered a mistake. The compiler warns about it with the option `-Xlint:finally`: "finally clause cannot complete normally".

The method `counter` shows the opposite. A plain assignment could no longer change the result: the value of `n` had been copied back at `return n`. But if `n` were a reference to a list and `finally` added an element to that list, the change would be visible: the reference was copied, while the object is the same.

### The exception that hides another

If an exception arises in `finally` itself, it displaces the one that was already in flight:

```java run
try {
    try {
        throw new IllegalStateException("disk is full");
    } finally {
        String name = null;
        System.out.println("cleaning up...");
        name.length();     // a mistake in the clean-up
    }
} catch (RuntimeException e) {
    System.out.println("we learnt of: " + e.getClass().getSimpleName());
}
```
```output
cleaning up...
we learnt of: NullPointerException
```

The real cause, a full disk, is lost. You will be looking for the reason why `name` is empty, while the trouble lies somewhere else entirely. So `finally` should contain only the simplest actions, ones that cannot fail. For closing resources, where anything can fail, there is a better tool, try-with-resources, and we will get to it in the lesson after next.

> [!DEEP]
> There is no "finally" instruction in bytecode. The compiler simply **copies** the body of the block to every place you can leave from: after `try`, after each `catch`, before every `return`, and it also adds a handler for "any other exception" that executes a copy and throws the exception on. Early versions of Java had an internal subroutine instead of copies (the instructions `jsr` and `ret`), but it complicated bytecode verification and was abandoned.

## The empty catch

One of the most expensive fragments you can write in Java:

```java
try {
    saveDocument();
} catch (Exception e) {
}
```

The document was not saved, and the program behaves as if all were well. The user will find out tomorrow, and you never will, because no traces are left. If you have truly decided to do nothing, write down *why*, and narrow the type:

```java
try {
    cacheFile.close();
} catch (IOException e) {
    // the cache is temporary: if it did not close, the system deletes it
}
```

The comment forces you to put the reason into words. Often that is precisely when it turns out there is none.

`InterruptedException` is a special case. It signals not a failure but a request: "thread, please finish". An empty `catch` loses that request. The right reaction is to declare `throws InterruptedException`, and where that is impossible, to put the flag back:

```java
try {
    Thread.sleep(500);
} catch (InterruptedException e) {
    Thread.currentThread().interrupt();   // do not lose the request
    return;
}
```

Why exactly this way, we will see in the chapter on threads.

:::quiz
Why is `return` inside `finally` considered a mistake?
- [ ] The compiler forbids it
- [ ] It makes the method slower
- [x] It cancels the method's previous completion, so it can silently destroy an exception
- [ ] It makes the `finally` block run twice
! The code compiles, although `-Xlint:finally` gives a warning. The real harm is that the caller will never learn about the exception that was already on its way, and will receive a normal-looking value.
:::

:::exercise A division calculator
Complete the method `calculate(String text)`. The input is a string of the form `a/b`. The method returns:

- the quotient, for example `5` for `10/2`;
- `not a number` if one of the parts is not an integer;
- `division by zero` if `b` is zero;
- the text of the exception if there is no `/` in the string. For this case the method `split` in the starter throws an `IllegalArgumentException` with a ready message.

However the calculation ends, the counter `attempts` must grow by 1, and there must be exactly one place in the program that increases it.

@hint `NumberFormatException` is a descendant of `IllegalArgumentException`. Think about the order of the handlers.
@hint Increase the counter in `finally`. There is no need to return anything from there.
@hint The message of an exception is given by `e.getMessage()`.

```java starter
public class Main {
    static int attempts = 0;

    static String[] split(String text) {
        int slash = text.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException("no slash: " + text);
        }
        return new String[] {
                text.substring(0, slash), text.substring(slash + 1)};
    }

    static String calculate(String text) {
        String[] parts = split(text);
        int a = Integer.parseInt(parts[0]);
        int b = Integer.parseInt(parts[1]);
        return String.valueOf(a / b);    // TODO: try, catch, finally
    }

    public static void main(String[] args) {
        String[] inputs = {"10/2", "7/0", "seven/1", "42"};
        for (String input : inputs) {
            System.out.println(calculate(input));
        }
        System.out.println("attempts: " + attempts);
    }
}
```
```java solution
public class Main {
    static int attempts = 0;

    static String[] split(String text) {
        int slash = text.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException("no slash: " + text);
        }
        return new String[] {
                text.substring(0, slash), text.substring(slash + 1)};
    }

    static String calculate(String text) {
        try {
            String[] parts = split(text);
            int a = Integer.parseInt(parts[0]);
            int b = Integer.parseInt(parts[1]);
            return String.valueOf(a / b);
        } catch (NumberFormatException e) {
            return "not a number";
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        } catch (ArithmeticException e) {
            return "division by zero";
        } finally {
            attempts++;
        }
    }

    public static void main(String[] args) {
        String[] inputs = {"10/2", "7/0", "seven/1", "42"};
        for (String input : inputs) {
            System.out.println(calculate(input));
        }
        System.out.println("attempts: " + attempts);
    }
}
```
```output
5
division by zero
not a number
no slash: 42
attempts: 4
```
:::

## Summary

- Handlers are examined from top to bottom, and the first one that fits is used. Write them from the narrow type to the broad one.
- A multi-catch `A | B` combines unrelated types that share the same reaction.
- `finally` runs on any exit from the block: a normal one, through `return` or through an exception. It does not run only if the JVM itself disappears or the `try` never ends.
- `return` and `throw` in `finally` destroy an exception that was already in flight. Do not do it.
- An empty `catch` is an error you have decided not to notice.

We have learnt to catch. Next comes the other half of the job: how to throw exceptions so that whoever catches them has something to work with.
