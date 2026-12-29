# Your first program, down to the last character

The classic first program in Python is a single line: `print("Hello")`. In Java you need this much:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println("Hello, world!");
    }
}
```
```output
Hello, world!
```

Five lines, of which one does the work. Most textbooks say at this point: "Just copy the rest, you will understand it later." I suggest something else: throwing out the words one by one and watching what breaks. That way you will see that no word is here by accident; each one answers somebody's question.

## The overall structure

A program is like a set of nested boxes. The largest is the class, inside it is a method, and inside the method are statements:

```text
┌ public class Main ─────────────────────────┐
│ ┌ public static void main(String[] args) ┐ │
│ │                                        │ │
│ │  System.out.println("Hello, world!");  │ │
│ │                                        │ │
│ └────────────────────────────────────────┘ │
└────────────────────────────────────────────┘
```

- A **statement** is one complete action: print, calculate, remember. A simple statement like this one ends with a semicolon.
- A **method** is a named set of statements. When a method is *called*, they are executed from top to bottom.
- A **class** is a container for methods and data. In Java code cannot hang in mid-air; everything lives inside some class.

The braces `{` and `}` mark the walls of a box. Every one that is opened must be closed, and they close in reverse order: first the inner one, then the outer one.

Now let us go word by word.

## `public class Main`

`class` says that a class follows. `Main` is its name, and you choose it. `public`, on the other hand, means that the class can be seen from everywhere, from any part of a large program. And here is a rule that everyone trips over: **a public class must live in a file of the same name**. `public class Main` lives in `Main.java` and nowhere else. Name the file `Hello.java`, and the compiler replies:

```text
Hello.java:1: error: class Main is public, should be
declared in a file named Main.java
```

Why so strict? The compiler, and a human too, needs to be able to find classes. If `Main` is mentioned somewhere in the code, it is enough to open `Main.java` instead of rereading a thousand files. With a plain `class Main`, without `public`, the program works too, and then the rule about the file name does not apply.

Letter case matters. `Main`, `main` and `MAIN` are three different words to Java.

## `main`: the door the JVM comes in by

The JVM has loaded the class. It may contain a hundred methods; which one should it start with? The agreement is: with the method named `main`. It is called the **entry point**, and the compiler knows nothing special about it. To the compiler it is a method like any other, so a mistake in its header comes to light only *at launch*. Let us check by leaving out the square brackets.

```java
public class Main {
    public static void main(String args) {
        System.out.println("Hello, world!");
    }
}
```

The compiler says nothing, the class is created, and the JVM throws up its hands:

```text
Error: Main method not found in class Main, please define
the main method as:
   public static void main(String[] args)
```

This is one of the most important distinctions in the profession: *the program is correct as far as the language is concerned* and *the program does what it should* are different things. Now let us take each word of the header.

### `public`

The method will be called by someone from outside: the JVM itself. Public access says that it is allowed in. Without this word Java 21 will not see the method and will complain just as above.

### `static`

A class by itself is only a blueprint; the work is usually done by *objects* built from that blueprint. To call an ordinary method you first need an object. But the program has not started yet, so there are no objects! The word `static` breaks this circle: the method belongs to the class itself and can be called straight away. Without it the program compiles, and at launch Java 21 replies: `Main method is not static in class Main`.

You will feel the consequence quickly. If you write another method next to `main` and forget `static`, the compiler will not let you call it:

```java compile-fail
public class Main {
    void greet() {
        System.out.println("Hello!");
    }

    public static void main(String[] args) {
        greet();
    }
}
```

`javac` says: `non-static method greet() cannot be referenced from a static context`, that is, "`greet` needs an object, and there is none in `main`". Until we reach the chapter on classes, write `static` in front of each of your methods.

### `void`

A method may give back an answer: a method that adds, say, returns a sum. The type of that answer stands before the method's name. `void` ("emptiness") means there is no answer. For `main` it is obligatory: the JVM expects no answer from it and will refuse to start a `main` that returns, for example, an `int`.

You cannot just drop the word altogether; that is already a compilation error: `invalid method declaration; return type required`.

### `String[] args`

The parentheses after a method's name list its **parameters**, what the method receives as input. `String` is text, the empty square brackets mean "array", a numbered list, and `args` is the name you gave that list. You could call it `borshch` and everything would work.

This is where the words added to the launch command end up. In a terminal it looks like this:

```text
$ java Main apples pears
```

Then `args[0]` is `"apples"` and `args[1]` is `"pears"`. Numbering starts from zero, which takes some getting used to. In the lessons there are no arguments, so the list is empty:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println("Arguments: " + args.length);
        for (String word : args) {
            System.out.println("- " + word);
        }
    }
}
```
```output
Arguments: 0
```

In an ordinary JavaDroid project you can set arguments in the run settings, and this code will print them.

:::quiz
A method header reads `public static void mian(String[] args)`. What happens?
- [ ] The compiler guesses and corrects the typo
- [ ] The compiler refuses to create a `.class`
- [x] The program compiles, but at launch the JVM does not find an entry point
- [ ] The program starts, because the class has only one `static` method
! As far as the language is concerned, `mian` is a perfectly decent name for a method, so the compiler has nothing to complain about. Only the JVM looks for `main`, at launch, and it looks for that exact name: neither similar names nor the number of methods interest it.
:::

## `System.out.println`

A dot in Java reads as "inside" or "belonging to". Let us untangle the chain from left to right:

1. `System` is a class from the standard library, home to all sorts of system things. The capital letter tells you it is a class.
2. `out` is a variable inside it. It holds an object connected to the console.
3. `println` is a method of that object: "print a line".
4. `("Hello, world!")` is the argument, the thing to print.

The double quotes mark where the text begins and ends. Without them the compiler would decide that `Hello` is the name of some variable and start looking for it. Text in quotes is called a **string literal**, and Java changes nothing in it apart from special pairs with a backslash. You need two of them right away: `\n` means a move to a new line, and `\"` is a quote inside quotes.

### Three ways to print

```java run
System.out.print("One, ");
System.out.print("two, ");
System.out.println("three!");
System.out.println();
System.out.println("A \" sign inside, and here\na new line");
System.out.printf(Locale.ROOT, "%s costs %.2f UAH%n", "Coffee", 65.5);
```
```output
One, two, three!

A " sign inside, and here
a new line
Coffee costs 65.50 UAH
```

- `print` prints and stays on the same line.
- `println` prints and moves to a new one. Without an argument it simply makes an empty line.
- `printf` (print formatted) takes a template and fills in values one after another. `%s` is a place for text, `%d` for an integer, `%.2f` for a fraction with two digits after the point, `%n` for a new line.

`Locale.ROOT` asks for the number to be formatted neutrally, with a point. Without it `printf` adapts to the phone's language, and in the Ukrainian or German locale, for instance, you get `65,50`. We look at formatting in detail in the chapter on strings.

> [!WARNING]
> Unlike `println`, `printf` does not move to a new line by itself. Forget `%n`, and the next piece of text will stick to the previous one.

### The two-faced plus

`println` takes at most one argument, so several pieces are glued together with a plus. Between numbers a plus adds, but if there is text on even one side, it *joins*. Evaluation goes from left to right, and that produces an amusing effect:

```java run
System.out.println("Total: " + 2 + 3);
System.out.println("Total: " + (2 + 3));
System.out.println(2 + 3 + " UAH");
```
```output
Total: 23
Total: 5
5 UAH
```

In the first line `"Total: " + 2` was done first. The result was text, and the three was then stuck onto it. Parentheses change the order. In the third line the two numbers met first, so they were honestly added.

## The semicolon and spaces

Why `;` at the end, when anyone can see that the line is over? The thing is that for Java lines *do not exist*. The compiler sees a continuous stream of words, and spaces, indents and line breaks merely separate one word from another. It is the semicolon that marks the end of a statement. Thanks to that, you can freely split a long statement over several lines, or write a whole program on one:

```java run
public class Main{public static void main(String[]args){System
    .out
        .println("This works too")
            ;}}
```
```output
This works too
```

Of course, you should not write like that. The computer does not care, but it hurts a human. An indent of four spaces for each level of nesting shows the structure of a program better than any explanation.

And if you forget a `;`, the compiler runs the two statements together and stops:

```java compile-fail
System.out.println("First line")
System.out.println("Second line");
```

The message is `';' expected`, and it points at the end of the *first* line, after the closing parenthesis. That is exactly where the semicolon belongs.

:::quiz
What does this code print: `System.out.print("A"); System.out.println("B"); System.out.print("C");`?
- [x] `AB`, and `C` on the next line
- [ ] `ABC` on one line
- [ ] `A`, `B` and `C` on three separate lines
- [ ] `A`, and `BC` on the next line
! `println` moves to a new line *after* it has printed its own text. So `B` lands next to `A`, and `C` starts a new line. The fact that everything is written on one line in the code has no effect on the output.
:::

## Is there not too much ceremony?

There is, and the creators of the language agree. In a large program classes, access and `static` make sense, but in a three-line exercise they are noise. So Java 25 brought a short form (JEP 512): a file may have no class at all, and `main` may go without the words `public static` and without parameters.

```java compile-fail
void main() {
    IO.println("Hello, world!");
}
```

Under Java 21, which we use, this code does not compile. But notice: the short form *abolishes* nothing. The compiler itself writes a class around it, and the JVM itself creates the object. All the machinery you have just taken apart stays in place; you simply do not see it.

Most examples in this course, by the way, are shortened in the same manner. When you see bare statements without a class, JavaDroid wraps them in a class with a `main` method before running them and adds the most common imports. In exercises and in your own projects you need the real framework.

> [!TIP]
> Do not learn the `main` header by heart like a spell. Say it aloud: "public, belongs to the class, returns nothing, is called main, receives a list of strings". In a week your hand will write it by itself.

:::exercise Till receipt
Print a receipt of exactly five lines:

1. the word `RECEIPT`;
2. `Tea x 2 = 90`
3. `Bun x 3 = 84`
4. an empty line;
5. `Total: 174 UAH`

Tea costs 45 and a bun 28. The ready-made numbers 90, 84 and 174 must not appear in the program: let Java work them out. Multiplication is written with an asterisk: `45 * 2`.

@hint An empty line is printed by `System.out.println();` without an argument.
@hint Multiplication is done before the plus, so `"Tea x 2 = " + 45 * 2` works even without parentheses.
@hint But a sum after text does need them: `"Total: " + (45 * 2 + 28 * 3) + " UAH"`.

```java starter
public class Main {
    public static void main(String[] args) {
        System.out.println("RECEIPT");
        System.out.println("Tea x 2 = " + 0); // TODO
        // TODO: three more lines
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        System.out.println("RECEIPT");
        System.out.println("Tea x 2 = " + 45 * 2);
        System.out.println("Bun x 3 = " + 28 * 3);
        System.out.println();
        System.out.println("Total: " + (45 * 2 + 28 * 3) + " UAH");
    }
}
```
```output
RECEIPT
Tea x 2 = 90
Bun x 3 = 84

Total: 174 UAH
```
:::

## Summary

- A program is a class, with methods in the class and statements in the methods. A simple statement ends with a semicolon, while braces mark the limits of classes and methods.
- The JVM starts from the method `public static void main(String[] args)`. The compiler will not notice a typo in its name; it is the JVM that will tell you.
- `static` lets a method be called without an object, `void` means "I return nothing", `String[] args` receives the launch arguments.
- `print` stays on the line, `println` moves to a new one, `printf` puts values into a template.
- A plus next to text joins rather than adds; parentheses change the order.

You have already seen a few error messages. In the next lesson we learn to read them calmly and quickly, and along the way sort out comments, names and style.
