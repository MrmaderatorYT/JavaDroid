# Syntax, style and reading compiler errors

A beginner writes a program, runs it and sees red. The heart sinks: "it didn't work again". An experienced developer sees the same red dozens of times a day and does not even sigh. The difference is not in the number of errors. The second one *reads* the message, and the first one turns away from it.

A compiler error is the cheapest help in programming. It is free, instant, and shows you the place. In this lesson we learn to use it. Before that we agree on the rules by which a text counts as a Java program at all, and on the habits that make it pleasant to read.

## What a program's text is made of

The compiler reads a file the way we read a sentence: first it splits it into words. Words come in several kinds. Take one line:

```text
 int   total   =   price   *   2   ;
  │      │     │     │     │   │   │
  │      │     │     │     │   │   └ separator
  │      │     │     │     │   └──── literal
  │      │     │     │     └──────── operator
  │      │     │     └────────────── identifier
  │      │     └──────────────────── operator
  │      └────────────────────────── identifier
  └───────────────────────────────── keyword
```

**Literals** are values written right in the code: `2`, `3.14`, `"text"`, `true`. **Operators** do something, **separators** mark things off. Keywords and identifiers deserve a closer look.

### Keywords

Java has claimed about fifty words for itself: `class`, `public`, `static`, `int`, `if`, `for`, `return` and others. You cannot name a variable after them. Two of them are even unemployed: `goto` and `const` do nothing; they were simply reserved so that programmers coming from C would get a clear error right away.

The language grows and needs new words. But if Java 10 had declared `var` a keyword, every program in the world with a variable called `var` would have stopped compiling. So new words are made **contextual**: they mean something only in a certain place and remain ordinary names everywhere else. `var`, `record`, `yield`, `sealed`, `permits` and `when` are like that.

```java run
int record = 9;
int when = 58;
var var = record + when / 100.0;
System.out.println("Record: " + var);
```
```output
Record: 9.58
```

The compiler coped even with `var var`. It is harder for a human, so do not do this yourself.

### Identifiers

An **identifier** is a name that you made up: for a variable, a method, a class. There are few rules:

- it consists of letters, digits and the characters `_` and `$`;
- it does not begin with a digit;
- it does not match a keyword, nor the words `true`, `false`, `null`;
- it cannot be a lone underscore `_`.

A letter here means a letter of any alphabet, so `int ціна = 5;` (*ціна* is Ukrainian for "price") is perfectly valid code. Even so, teams do not write like that: switching between two keyboard layouts is a nuisance, and, worse, the Ukrainian `і` and the Latin `i` look identical. One day you will spend an evening hunting for a variable that "is right there, but the compiler can't see it". Leave the `$` sign to the compiler as well; it uses it in the names it generates.

## Naming conventions

The compiler does not care whether you call a variable `customerAge` or `x7`. Yet the Java world keeps to shared conventions so consistently that the very look of a word tells you what it is:

| What | How it is written | Example |
|---|---|---|
| Class | every word capitalised | `BankAccount` |
| Method | starts lower-case, then "humps" | `calculateTotal` |
| Variable | the same | `itemCount` |
| Constant | capitals joined by `_` | `MAX_SPEED` |
| Package | lower case only | `com.ccs.shop` |

The style with humps is called just that, *camelCase*. Try it on something familiar: in `System.out.println` the capital `S` says "class", the small `o` says "variable", and the parentheses after `println` give away a method.

Conventions settle half the matter; the other half is meaning. Compare:

```java run
int d = 7;
int x = d * 24 * 60;
System.out.println(x);

int daysInWeek = 7;
int minutesInWeek = daysInWeek * 24 * 60;
System.out.println(minutesInWeek);
```
```output
10080
10080
```

To the machine both pieces are the same. To you, six months from now, the first will be a riddle. We write code once and read it dozens of times.

## Comments

A comment is text for people; the compiler skips it. There are three kinds:

```java run
public class Main {
    /**
     * Converts a temperature from Celsius to Fahrenheit.
     *
     * @param celsius the temperature in degrees Celsius
     * @return the same temperature in Fahrenheit
     */
    static double toFahrenheit(double celsius) {
        // 1.8 is 9/5: a Fahrenheit degree is smaller
        return celsius * 1.8 + 32;
    }

    public static void main(String[] args) {
        /* A multi-line comment:
           from one marker to the other. */
        System.out.println(toFahrenheit(100));
    }
}
```
```output
212.0
```

- `//` lasts until the end of the line.
- `/* ... */` lasts from marker to marker. They cannot be nested: the very first `*/` closes everything.
- `/** ... */` is **Javadoc**, documentation. The `javadoc` tool collects such comments into a reference, and an editor shows them when you point at a method. The descriptions of the whole Java standard library are made exactly this way. Lines with `@param` describe parameters, `@return` says what the method returns.

What should you write in comments? Not *what* the code does, which can be seen anyway, but *why* it is the way it is. The line `// add 1 to i` next to `i = i + 1` is mere clutter. But `// the bank counts days from one, we count from zero` will save somebody an hour of their life.

> [!DEEP]
> A comment is not skipped entirely. In Java the pair `\u` together with four hexadecimal digits means a Unicode character, and it is replaced *before* the text is split into words, that is, even inside a comment. So an innocent comment with a Windows path such as `C:\users` breaks compilation: `illegal unicode escape`. The compiler saw `\u`, expected digits, and got `sers`.

## Anatomy of an error message

Now for the most valuable part. Let us make a mistake on purpose, two swapped letters in a variable's name:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        int price = 100;
        System.out.println(prcie);
    }
}
```

The standard compiler, `javac`, answers like this:

```text
Main.java:4: error: cannot find symbol
        System.out.println(prcie);
                           ^
  symbol:   variable prcie
  location: class Main
1 error
```

Let us take it piece by piece:

1. `Main.java:4` is the file and the line number. Start here.
2. `cannot find symbol` is the point: "I do not know that name".
3. The line itself, with a caret `^` under the place where the compiler stumbled.
4. `symbol` and `location` are the details: it was looking for a variable `prcie` in the class `Main`.

JavaDroid on Android uses a different compiler, ECJ. It says the same thing in its own words: `prcie cannot be resolved to a variable`. Here is a small dictionary of the most frequent encounters:

| `javac` | ECJ | What happened |
|---|---|---|
| `cannot find symbol` | `… cannot be resolved` (for a method, `The method … is undefined`) | a typo in a name or a missing `import` |
| `';' expected` | `Syntax error, insert ";" to complete …` | a forgotten semicolon |
| `incompatible types` | `Type mismatch: cannot convert from … to …` | a value of the wrong type |
| `reached end of file while parsing` | `Syntax error, insert "}" to complete …` | a brace was not closed |
| `might not have been initialized` | `may not have been initialized` | a variable was never given a value |
| `unreachable statement` | `Unreachable code` | code after a `return` will never run |

The vocabulary may look dry and legalistic, and it will stay with you for your whole career. The comforting part is that there are only a few dozen of these messages, and they keep repeating.

### The mistake is not always where the caret is

The compiler shows not the place of the mistake but the place where it *gave up*. Often that is a little further on:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        for (int i = 0; i < 3; i++) {
            System.out.println(i);
    }
}
```

The brace that closes the loop is missing: it should have come right after line 4. Yet `javac` points at the last line: `Main.java:6: error: reached end of file while parsing`. From its point of view this is entirely logical. It gave the brace on line five to the loop and the brace on line six to the method, and there was none left for the class. The file has ended and the box is open. If the indentation is even, you can spot such a loss by eye: the brace is not standing under its own `for`.

Hence the rule: **if you cannot find the mistake on the line indicated, look above it**.

### One mistake, many complaints

The opposite happens too: one slip gives rise to a whole downpour.

```java compile-fail
int class = 5;
System.out.println("Class: " + class);
```

The first line alone gives three messages in `javac`: `not a statement`, `';' expected`, `<identifier> expected`. In fact there is one mistake: the word `class` is taken. The compiler lost its footing and understands nothing from there on. So **fix the first error and compile again**, without reading the rest. Very often it takes all the others away with it.

:::quiz
The compiler reported 14 errors. The first is on line 12: `';' expected`, the rest are below. Where do you start?
- [ ] With the last one, because it is the freshest
- [ ] Write down all 14 and fix them in one go
- [x] Fix line 12, or, if it is healthy, glance at the lines before it, and compile again
- [ ] Reinstall the compiler, there cannot be that many errors at once
! A syntax error throws the parsing off, and the later complaints are often just its echo. Compiling takes a second, so checking is cheaper than guessing. And looking above is worthwhile because the compiler shows where it stumbled, not where you went wrong.
:::

## Three kinds of errors

Errors differ in *who* notices them and *when*.

**A compilation error.** The text breaks the rules of the language. The compiler notices, and the program does not even start. The most pleasant kind: both found and pointed out.

**A runtime error.** The text is correct, but the action is impossible:

```java run jvm throws
int apples = 10;
int friends = 0;
System.out.println("Sharing out the apples...");
System.out.println(apples / friends);
```
```output
Sharing out the apples...
Exception in thread "main" java.lang.ArithmeticException: / by zero
    at SnippetRunner.main(SnippetRunner.java:20)
```

The compiler does not run the program, so it does not know that the variable will hold zero. The JVM notices, already at work: it throws an **exception** and prints what happened and where. The first line had time to print, the second did not. The line number here is larger than in the example because JavaDroid added imports at the top. A whole chapter is devoted to exceptions.

**A logic error.** The program compiles, runs, does not crash and gives a wrong answer:

```java run
int first = 4;
int second = 7;
double average = first + second / 2;
System.out.println("Average: " + average);
```
```output
Average: 7.0
```

The average of 4 and 7 is 5.5. There are as many as two mistakes here: the division was done before the addition, because parentheses are missing, and 7 / 2 gave 3 instead of 3.5, because these are integers. No compiler will tell you about it, since it does not know what you *wanted* to calculate. This is the most treacherous kind, and it is why programmers write tests and check results on examples whose answer they know in advance.

```text
             who notices    when            price
compilation  the compiler   before launch   seconds
runtime      the JVM        while running   minutes, hours
logic        a human        with luck       can be millions
```

This table explains why Java is so finicky. Its whole type system is a way to move errors from the lower rows to the top one.

:::quiz
A program was meant to print the area of a 3 by 5 rectangle, but it prints `8`. What kind of error is this?
- [ ] A compilation error
- [ ] A runtime error
- [x] A logic error
- [ ] There is no error, integers just behave like that
! The program compiled and reached the end without an exception, so the first two options are out. It looks as though the sides were added instead of multiplied: to Java both operations are equally legitimate. Only someone who knows the right answer can notice this.
:::

## What to do when nothing makes sense

There is a routine that almost always saves the day.

1. Read the first message *in full*, caret included.
2. Look at the line indicated, then at the one before it.
3. Check the usual suspects: semicolon, brackets, quotes, upper or lower case, a typo in a name.
4. Go back to the last version that worked and add your changes one at a time.
5. Explain the code aloud, line by line. It does not matter to whom, a rubber duck will do. The technique really is called *rubber duck debugging*, and it works because it makes you say what the code actually does, not what you meant.

> [!TIP]
> The best medicine is small steps. Write three lines, run them. If something broke, those three are to blame. Whoever writes a hundred lines blind will be looking for the mistake among a hundred.

:::exercise Doctor on duty
The starter program has three compilation errors and one logic error. Fix all four. The program must work out the perimeter and area of a rectangle with sides 6 and 4 and print exactly two lines: first `Perimeter: ` and the number, then `Area: ` and the number.

So that the starter compiles, the broken lines are hidden in comments. Uncomment them one at a time, run, and read the messages.

@hint The first line: what is missing at the end?
@hint The second: compare the variable's name with its declaration, letter by letter. The third: a capital letter in the class name.
@hint The perimeter of a rectangle is twice the *sum* of its sides. Put the addition in parentheses.

```java starter
public class Main {
    public static void main(String[] args) {
        int width = 6;
        int height = 4;
        // int area = width * height
        // int perimeter = 2 * width + heigth;
        // system.out.println("Perimeter: " + perimeter);
        // System.out.println("Area: " + area);
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        int width = 6;
        int height = 4;
        int area = width * height;
        int perimeter = 2 * (width + height);
        System.out.println("Perimeter: " + perimeter);
        System.out.println("Area: " + area);
    }
}
```
```output
Perimeter: 20
Area: 24
```
:::

## Summary

- A program consists of keywords, identifiers, literals, operators and separators. New words in the language are made contextual so as not to break old code.
- Classes are written like `BankAccount`, methods and variables like `itemCount`, constants like `MAX_SPEED`. A name should explain the meaning.
- A comment answers the question "why", not "what".
- In a compiler message look for the line number, the point and the caret. The real cause may be a line above. Fix the first error and compile again.
- Errors are of three kinds: compilation, runtime and logic. The later an error is noticed, the more it costs.

The introductions are over: you know how a program lives, what it is made of and what it complains about. Time to give it a memory. The next chapter begins with variables.
