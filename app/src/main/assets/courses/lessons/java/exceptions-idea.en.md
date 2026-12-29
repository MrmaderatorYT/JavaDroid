# What an exception is: unwinding the stack

A method promises to turn a string into an age. And it is given `"forty"`. There is nothing to return, yet something must be returned: the result type is `int`, and some number has to come out of the method. Which one?

For many decades the answer was this: let us agree on a special number that means "it did not work". Say, −1.

```java run
public class Main {
    // returns -1 if the string is not a number
    static int parseAge(String text) {
        if (text.isEmpty()) return -1;
        int result = 0;
        for (char c : text.toCharArray()) {
            if (c < '0' || c > '9') return -1;
            result = result * 10 + (c - '0');
        }
        return result;
    }

    public static void main(String[] args) {
        String[] answers = {"30", "forty", "50"};
        int sum = 0;
        for (String answer : answers) sum += parseAge(answer);
        System.out.println("average age: " + sum / answers.length);
    }
}
```
```output
average age: 26
```

The program did not crash, did not complain and produced a perfectly plausible number. The number is wrong: 30 + (−1) + 50 was divided by three. Somebody will read it in a report and believe it.

## Why return codes are not enough

The trick with a special value is called a **return code**. The C language is built on it, and here and there it is alive in Java itself: `"abc".indexOf("z")` returns −1. It has four problems.

- **It is easy to forget to check.** The compiler will not remind you, and the bogus value sails on, as in our example.
- **It takes the place of real values.** −1 is impossible as an age, but quite possible as a temperature. For `Integer.parseInt` there is no spare number at all: any `int` may be a correct answer.
- **It says nothing about the cause.** It did not work, but why? An empty string? A letter? Too large a number?
- **It clutters the code.** Every call has to be wrapped in an `if`, and when methods call one another, checking the error and handing it upwards is repeated at every level. The useful lines get lost among the checks.

We want a different mechanism: one where an error is *impossible to miss*, where it carries an explanation and finds its own way to whoever knows what to do about it.

## throw: a method refuses to return

Java has such a mechanism, and it is called an **exception**. Instead of returning a made-up number, a method can say: "I cannot keep my promise". To do that you create an object that describes the problem and **throw** it with the word `throw`:

```java run jvm throws
public class Main {
    static int parseAge(String text) {
        for (char c : text.toCharArray()) {
            if (c < '0' || c > '9') {
                throw new IllegalArgumentException(
                        "age must be a number, not '" + text + "'");
            }
        }
        return Integer.parseInt(text);
    }

    static int sumOfAges(String[] answers) {
        int sum = 0;
        for (String answer : answers) {
            sum += parseAge(answer);
        }
        return sum;
    }

    public static void main(String[] args) {
        String[] answers = {"30", "forty", "50"};
        System.out.println("calculating...");
        int sum = sumOfAges(answers);
        System.out.println("average age: " + sum / answers.length);
    }
}
```
```output
calculating...
Exception in thread "main" java.lang.IllegalArgumentException: age must be a number, not 'forty'
	at Main.parseAge(Main.java:5)
	at Main.sumOfAges(Main.java:15)
	at Main.main(Main.java:23)
```

The program died. Is that really better? Much better. Nobody received a wrong answer, and we have an exact description: what happened, with which value, on which line and through which calls we got there.

Look at what did *not* happen. The line `average age` was not printed. The loop never reached `"50"`. The method `sumOfAges` received no number at all from `parseAge`, so there was nothing to add.

`IllegalArgumentException` is an ordinary class from the standard library, and `new IllegalArgumentException("…")` is an ordinary creation of an object. The only special thing here is the word `throw`. The method does not continue after it, and the compiler knows that:

```java compile-fail
class Demo {
    static void check(int age) {
        throw new IllegalArgumentException("age: " + age);
        System.out.println("checked");
    }
}
```

```text
error: unreachable statement
        System.out.println("checked");
        ^
```

For the same reason a method that ends with `throw` does not need a `return`: it could never be reached anyway.

## Unwinding the stack, step by step

So where did the object fly to? Recall from the chapter on methods: every call puts a **frame** on the stack, with the local variables and the place to return to. At the moment `parseAge` ran into the letter `f`, the stack looked like this:

```text
┌───────────────────────────┐
│ parseAge   text = "forty" │  ← throw was executed here
├───────────────────────────┤
│ sumOfAges  sum = 30       │
├───────────────────────────┤
│ main       answers = …    │
└───────────────────────────┘
```

From there the JVM follows a simple algorithm:

1. It looks at the top frame: is there a handler here, around the place of the error, for this kind of exception?
2. If there is, execution continues in the handler. End of search.
3. If not, the frame is **thrown off** the stack together with all its local variables, and the same question is put to the next frame, at the place the call came from.
4. If the frames have run out, the exception is "uncaught" and the thread ends.

```text
 step 1          step 2          step 3        step 4
┌──────────┐
│ parseAge │ ✗
├──────────┤   ┌───────────┐
│ sumOfAges│   │ sumOfAges │ ✗
├──────────┤   ├───────────┤   ┌──────┐
│ main     │   │ main      │   │ main │ ✗     thread
└──────────┘   └───────────┘   └──────┘       ended
```

This is what is called **stack unwinding**. An ordinary `return` takes off one frame, while an exception can take off as many as it likes, until it finds someone prepared to accept it.

A handler is written with the `try`/`catch` construct. It has a lesson of its own, but let us look at it now, to see the unwinding with our own eyes:

```java run
public class Main {
    static void deep(int level) {
        System.out.println("entered level " + level);
        if (level == 3) {
            throw new IllegalStateException("no further");
        }
        deep(level + 1);
        System.out.println("left level " + level);
    }

    public static void main(String[] args) {
        try {
            deep(1);
            System.out.println("everything went well");
        } catch (IllegalStateException e) {
            System.out.println("caught: " + e.getMessage());
        }
        System.out.println("the program lives on");
    }
}
```
```output
entered level 1
entered level 2
entered level 3
caught: no further
the program lives on
```

Not a single "left level"! Three `deep` frames vanished without finishing their work. Then the exception got to `main`, where the call stood inside a `try`, and the `catch` accepted it. The rest of the `try` block was not executed either, but the lines after the whole construct were.

Notice how the roles are divided. Whoever *detected* the problem (`deep`) knows nothing about who will *solve* it. The levels in between contain not a word about the error, and that is their right. This is exactly what we were missing with return codes.

:::quiz
Method `a` calls `b`, `b` calls `c`, and `c` throws an exception. The only handler is in `a`, around the call to `b`. What happens to the lines of `b` that come after the call to `c`?
- [ ] They run after `a` has handled the exception
- [ ] They run before `a` receives the exception
- [x] They do not run at all
- [ ] They run if the method `b` returns nothing
! The frame of `b` was thrown off the stack together with "the place where we stopped". There is no going back there: a handler does not resume the interrupted method but carries on from its own place in `a`. The result type of `b` changes nothing.
:::

## Reading a stack trace

Let us return to what the program printed as it died. This is a **stack trace**, and being able to read it will save you more time than any other skill in this chapter.

```text
Exception in thread "main"            ← which thread died
  java.lang.IllegalArgumentException  ← the exception class
  : age must be a number, not 'forty' ← the message
    at Main.parseAge(Main.java:5)     ← thrown here
    at Main.sumOfAges(Main.java:15)   ← called from here
    at Main.main(Main.java:23)        ← and it began here
```

The `at` lines are the frames of the stack at the moment the exception was created. **From bottom to top** they tell a story: `main` on line 23 called `sumOfAges`, which on line 15 called `parseAge`, and there, on line 5, disaster struck. **From top to bottom** is how you read them when looking for the cause: first where it broke, then who led there.

In practice you do this:

1. Read the whole first line: the class and the message. Half of all errors are clear at this point.
2. Go down and find the **first line with your own code**. The top frames often belong to a library, `Integer.parseInt` for example, and the bug is almost never there.
3. Open that line and ask yourself where the bad value came from. If there is no answer, go one frame lower.

> [!TIP]
> A long trace of a hundred lines is no scarier than a short one. The surplus in it is library frames. Scan it for the name of your own package.

### An exception remembers its birthplace

Do you know when exactly the trace is recorded? One would think, when `throw` is executed. Let us check:

```java run
public class Main {
    static RuntimeException prepare() {
        return new RuntimeException("made in advance");
    }

    static void launch(RuntimeException e) {
        throw e;
    }

    public static void main(String[] args) {
        RuntimeException ready = prepare();
        try {
            launch(ready);
        } catch (RuntimeException e) {
            System.out.println(e == ready);
            System.out.println(e.getStackTrace()[0].getMethodName());
        }
    }
}
```
```output
true
prepare
```

It was thrown in `launch`, but the report says `prepare`. The trace is taken **in the constructor**, at the moment of `new`. Hence the advice: create an exception where you throw it, in a single line `throw new …`. We can also see that the object we caught is the very one that was thrown. No magic, just an ordinary reference that reached us by an unusual road.

:::quiz
A program crashed. The top line of the trace is `java.base/java.lang.Integer.parseInt(Integer.java:652)`, below it is `shop.Cart.load(Cart.java:40)`, and below that `shop.App.main(App.java:9)`. Where do you look first?
- [ ] At line 652 in `Integer.java`: the error is where it was thrown
- [x] At line 40 in `Cart.java`: it is the topmost frame of your code
- [ ] At line 9 in `App.java`: that is where it all began
- [ ] At the compiler's messages
! `parseInt` merely reported honestly that it had received something that is not a number. Who passed it the bad string can be seen in the frame of your code nearest to the top. If it turns out that `load` itself received bad data, then go down to `App`. The compiler has nothing to do with it; the program was already running.
:::

## When the program dies

If an exception has passed through every frame and nobody accepted it, the **thread** in which it happened ends. So far our programs have a single thread, `main`, so the process ends along with it. The JVM prints `Exception in thread "main" …` to the error stream `System.err` and returns code 1 to the operating system, which means "finished unsuccessfully". When there are several threads, the death of one does not stop the others, and the program may limp on. The lesson on handlers is about that.

On Android the rules are stricter: an uncaught exception in any thread of an app closes the whole app. That is when the user sees the message that the app has stopped, while the trace goes to the logcat journal.

> [!DEEP]
> How much does a `try` cost if *no* exception occurs? Practically nothing. The compiler inserts no checks. Next to the bytecode of a method there is a separate **exception table**, and for a method with `try { return a / b; } catch (ArithmeticException e) { return 0; }` it is shown by `javap -c`:
>
> `from 0, to 3, target 4, Class java/lang/ArithmeticException`
>
> It reads like this: if this exception occurs in the instructions from 0 to 3 (exclusive), jump to instruction 4. The JVM looks into the table only once an exception has been thrown. The normal path of execution does not even know about it. The exception itself, on the other hand, costs a noticeable amount when it does occur, and we will see why at the end of the chapter.

## Who else throws exceptions

Not only your code. Some operations of the language itself throw exceptions when they cannot be carried out: dividing an integer by zero, reaching outside an array, calling a method on `null`, a wrong cast. The rest are thrown by libraries. The mechanism is the same for all, so they can all be caught in the same way:

```java run
public class Main {
    static void attempt(int number) {
        int[] data = {1, 2, 3};
        Object text = "a string";
        String missing = null;
        try {
            switch (number) {
                case 1 -> System.out.println(data[0] / (data[0] - 1));
                case 2 -> System.out.println(data[3]);
                case 3 -> System.out.println(missing.length());
                case 4 -> System.out.println((Integer) text);
                case 5 -> System.out.println(Integer.parseInt("forty"));
                default -> System.out.println("got away with it");
            }
        } catch (RuntimeException e) {
            System.out.println(number + ": " + e.getClass().getSimpleName());
        }
    }

    public static void main(String[] args) {
        for (int i = 1; i <= 6; i++) attempt(i);
    }
}
```
```output
1: ArithmeticException
2: ArrayIndexOutOfBoundsException
3: NullPointerException
4: ClassCastException
5: NumberFormatException
got away with it
```

Why did one `catch (RuntimeException e)` catch five different classes? Because they are all its descendants. How this family is arranged is the story of the next lesson.

:::exercise Find the corrupted line
There is an array of strings, each of which must contain an integer. Complete the method `sum` so that it returns the sum, and when it comes across something that is not a number, **throws** an `IllegalArgumentException` with the message `line N: 'text'`, where N is the line number, counting from 1.

`main` can already catch this exception. The program must print `60` and then `line 2: '2O'` (there is a letter O instead of a zero).

@hint The method `isNumber` is already in the starter. All you need to write is a loop with an index.
@hint Do not print anything inside `sum`. Its job is to detect the error and tell others about it.
@hint `throw new IllegalArgumentException("line " + (i + 1) + ": '" + lines[i] + "'");`

```java starter
public class Main {
    static boolean isNumber(String text) {
        if (text.isEmpty()) return false;
        for (char c : text.toCharArray()) {
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static int sum(String[] lines) {
        int total = 0;
        // TODO
        return total;
    }

    public static void main(String[] args) {
        String[][] files = {{"10", "20", "30"}, {"10", "2O", "3x"}};
        for (String[] file : files) {
            try {
                System.out.println(sum(file));
            } catch (IllegalArgumentException e) {
                System.out.println(e.getMessage());
            }
        }
    }
}
```
```java solution
public class Main {
    static boolean isNumber(String text) {
        if (text.isEmpty()) return false;
        for (char c : text.toCharArray()) {
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static int sum(String[] lines) {
        int total = 0;
        for (int i = 0; i < lines.length; i++) {
            if (!isNumber(lines[i])) {
                throw new IllegalArgumentException(
                        "line " + (i + 1) + ": '" + lines[i] + "'");
            }
            total += Integer.parseInt(lines[i]);
        }
        return total;
    }

    public static void main(String[] args) {
        String[][] files = {{"10", "20", "30"}, {"10", "2O", "3x"}};
        for (String[] file : files) {
            try {
                System.out.println(sum(file));
            } catch (IllegalArgumentException e) {
                System.out.println(e.getMessage());
            }
        }
    }
}
```
```output
60
line 2: '2O'
```
:::

## Summary

- A return code is easy to ignore, gets confused with real values and explains nothing. An exception does not get lost by itself: to make it disappear, you have to swallow it on purpose.
- `throw` interrupts a method. The JVM takes frames off the stack one after another until it finds a handler; the unfinished methods never resume.
- Read a trace like this: the first line (what happened), then the first frame of your own code (where), then downwards (who led there).
- The trace is recorded by the exception's constructor, not by `throw`.
- An uncaught exception ends its thread. For a program with a single thread that is the end, with exit code 1.

There are dozens of exceptions, and they are not all equal: some the compiler forces you to handle, others it does not. Time to meet the family tree.
