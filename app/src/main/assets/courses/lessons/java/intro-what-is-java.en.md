# What Java is and why learn it

Let us start with a program rather than with history. Press "Run":

```java run
System.out.println("Hello! I am running right here on your phone.");
System.out.println("2 + 2 * 2 = " + (2 + 2 * 2));
```
```output
Hello! I am running right here on your phone.
2 + 2 * 2 = 6
```

In the second you spent waiting, the phone read your text, checked it, translated it into another language, then into yet another, loaded the result into memory and executed it. Exactly the same text, without a single change, would run on a bank's server, on a Windows laptop and on a Linux computer. Today that seems natural. Thirty years ago it was a marvel, and that marvel is what Java grew out of.

In this lesson you will find out which problem Java solved, why it is still alive, what all those "Java 8", "Java 21" and "Java EE" mean, and how to study with this course.

## The problem: a program chained to its hardware

A processor does not know Java, C or Python. It understands only **machine code**: a sequence of numbers, each standing for a simple action such as "add two registers". The trouble is that different processors use different numbers. Code for a laptop with an Intel processor means as much to an ARM phone as sheet music does to a cook.

Until the mid-90s the dominant languages were C and C++. A C program is translated straight into machine code:

```text
                 ┌─► compiler for Windows ─► prog.exe
 prog.c ─────────┼─► compiler for Linux ───► prog
                 └─► compiler for Mac ─────► prog.app
```

Three platforms, three builds. If only building were the whole story! In C even the ordinary type `int` has no fixed size: the standard promises only "at least 16 bits", and the compiler decides how many exactly. A program that had calculated correctly for years on one machine could quietly produce nonsense on another.

### The oak that became coffee

In 1991 a small team at Sun Microsystems took on a project code-named Green. They were writing software for consumer electronics: set-top boxes, remote controls, smart gadgets. Every such device had its own processor, cheap and different each year. Nobody wanted to translate and test everything again for each new model.

James Gosling, one of the team, began writing a new language for the project. He called it **Oak**, after a tree that grew outside his office. Later it turned out that somebody else had already registered that trademark, and the language was renamed in honour of coffee. The set-top boxes never took off at the time, but the internet did, and there the problem was even more acute: anyone can open a page, on any machine at all. Java was shown to the world in May 1995, and version 1.0 came out in early 1996.

### The idea: an imaginary processor

The solution is surprisingly simple. If real processors differ, let us invent one more, an **imaginary** one, and agree that all programs are written for it. Then on every real machine we install a program that pretends to be that imaginary processor. It was named the **Java Virtual Machine**, or JVM.

```text
                              ┌─► JVM for Windows
 Prog.java ─► Prog.class ─────┼─► JVM for Linux
              (one file       └─► JVM for Mac
               for all)
```

The compiler translates your text not into machine code but into **bytecode**, the instructions of the imaginary processor. From then on the bytecode can be copied anywhere. Sun's slogan was *write once, run anywhere*.

A virtual machine alone is not enough for that. The language itself must leave no gaps to the manufacturer's discretion. So the Java specification spells out in detail what C left to the compiler: `int` always has 32 bits, operands are evaluated from left to right, overflow behaves the same everywhere.

```java run
System.out.println("Size of int:  " + Integer.SIZE + " bits");
System.out.println("Size of long: " + Long.SIZE + " bits");
System.out.println(Integer.MAX_VALUE + 1);
```
```output
Size of int:  32 bits
Size of long: 64 bits
-2147483648
```

The last line looks outrageous: we added one to the largest number and got a negative one. We will see why in the lesson on integers. What matters now is something else: *every* Java on *every* device will give exactly this answer.

> [!NOTE]
> Programmers used to joke: write once, debug anywhere. There is some truth in it: bytecode is portable, but file paths, fonts and disk speed differ from system to system. Java removed the biggest part of the problem, not all of it.

:::quiz
Why does the same `.class` file work on both Windows and Linux?
- [ ] It contains machine code for all popular processors at once
- [ ] Operating systems agreed on a common program format
- [x] It holds instructions for an imaginary processor, and on each system that system's own JVM plays its part
- [ ] Before each run the file is translated back into `.java` text
! The portable thing is the bytecode. The JVM itself is not portable: it is written separately for each system. Packing code for every processor into one file is hopeless, because a new one will appear tomorrow. And the JVM does not need the program's text at all; you may not even have it.
:::

## The second idea: a language that catches mistakes

Portability made Java famous, but something else brought it into business: it is harder to shoot yourself in the foot with. Mistakes are filtered out at three lines of defence.

**The first line is the compiler.** Every variable has a type that is known before the program starts. An attempt to put text where a number is expected will not even get as far as the first line of the program:

```java compile-fail
int count = "five";
System.out.println(count + 1);
```

The standard compiler replies `incompatible types: String cannot be converted to int`, that is, "text cannot be turned into an integer". (In JavaDroid the wording is slightly different but the meaning is the same; we will compare the two "dialects" three lessons from now.) In languages without such a check this mistake would lie in wait for you while the program was running, possibly on a Friday evening and at a customer's site.

**The second line is the JVM itself.** Not everything can be foreseen. Take an access to the sixth element of an array of three. In C such a program could read somebody else's memory and carry on with random garbage. Quite a few famous break-ins rest on mistakes like that. Java checks every access and stops:

```java run jvm throws
int[] prices = {120, 80, 45};
System.out.println("First price: " + prices[0]);
System.out.println("Sixth price: " + prices[5]);
```
```output
First price: 120
Exception in thread "main" java.lang.ArrayIndexOutOfBoundsException:
    Index 5 out of bounds for length 3
    at SnippetRunner.main(SnippetRunner.java:19)
```

The program crashed, and that is *good*: it named the cause and the line number instead of silently corrupting data.

**The third line is automatic memory management.** In C the programmer asks for memory and gives it back by hand. Forget to give it back and memory leaks; give it back twice and the program breaks in some unpredictable place. In Java the **garbage collector** clears away objects that are no longer needed. It is not free, and we will talk about its price later, but a whole class of the most treacherous mistakes simply disappears.

## Where Java lives today

A language over thirty years old is either dead or everywhere. Here is where you meet Java most often:

- **Servers and large companies.** Banks, payment systems, airline tickets, online shops. Predictability and compatibility are valued here: code written twenty years ago mostly still works.
- **Android.** Its apps have been written in Java from day one. Since 2019 Google has recommended Kotlin for new projects, but Kotlin uses the same libraries and compiles to the same bytecode. If you know Java, you can already read half of Kotlin. JavaDroid, in which you are reading this, is mostly Java too.
- **Data infrastructure.** Kafka, Elasticsearch, Cassandra, Hadoop: systems that move and search enormous amounts of information are written in Java or in other JVM languages.
- **Tools and games.** The development environments IntelliJ IDEA and Eclipse, the original Minecraft.

There are also places where Java is a rare choice. For a small ten-line script Python is handier. For a driver or microcontroller firmware people take C or Rust, because the JVM will not fit there. Web pages are brought to life by JavaScript. Java and JavaScript, by the way, are related about as closely as a car and a carpet: the similar name was picked in 1995 mostly for marketing reasons.

> [!TIP]
> Even if you end up writing in another language, what you learn here will not go to waste. Types, objects, threads, memory, networking and exceptions work in similar ways in C#, Kotlin, Go and Swift. The first language teaches you to program; the next ones only teach you new words.

## Decoding the names: SE, EE, ME

The word "Java" means several things at once: a language, a virtual machine and a huge library of ready-made code. What exactly is included is fixed by **editions**:

| Edition | What it is for | Where it is now |
|---|---|---|
| Java SE (Standard Edition) | the language, the JVM and the core library | this is what you will be learning |
| Java EE (Enterprise Edition) | an add-on for servers: web requests, transactions | handed over to the Eclipse Foundation, now called Jakarta EE |
| Java ME (Micro Edition) | a cut-down version for feature phones and set-top boxes | almost extinct |

Android stands apart. The language there is the same, while the library repeats a large part of Java SE and adds its own: screens, the camera, notifications. Programs are not run by an ordinary JVM either, but by Android's own machine called **ART** (Android Runtime).

JavaDroid can do both. Most examples in the course are run by ART inside the app, because that is faster. Examples that need a real server-grade machine are run by the embedded HotSpot 21, the most widely used JVM in the world. Let us ask each of them who it is:

```java run
System.out.println(System.getProperty("java.vm.name"));
System.out.println(System.getProperty("java.vendor"));
```
```output any
Dalvik
The Android Project
```

```java run jvm
System.out.println(System.getProperty("java.vm.name"));
System.out.println(System.getProperty("java.specification.version"));
```
```output any
OpenJDK 64-Bit Server VM
21
```

Dalvik is the name of ART's predecessor; the new machine still introduces itself that way so as not to break old programs that check for it. There you have compatibility in action.

## Versions: what LTS means

New versions of Java used to come out once every few years, and at one point the world waited almost five years for Java 7. Since 2018 things have been different: a new version ships **every six months**, in March and September, with whatever is ready by then. A feature that is not ready catches the next train.

Nobody is going to upgrade a bank twice a year, so some versions get **long-term support** (LTS): fixes for them keep coming out for years.

| Version | Year | Notable additions |
|---|---|---|
| 8 LTS | 2014 | lambdas and streams |
| 11 LTS | 2018 | `var`, a new HTTP client |
| 17 LTS | 2021 | records, sealed classes, text blocks |
| 21 LTS | 2023 | virtual threads, pattern matching in `switch` |
| 25 LTS | 2025 | a shorter way to write `main`, scoped values |

The right-hand column lists what had accumulated since the previous LTS version, so some of it appeared earlier, in the releases in between. Do not let unfamiliar words scare you: almost everything in this table gets a lesson of its own.

We are learning **Java 21**. It is modern, already proven, and built into JavaDroid. Where newer versions changed something, I will say so. And do not worry about "learning something outdated": new Java versions almost always *add* things rather than break them.

:::quiz
A team is choosing a Java version for a server that will run for five or six years without major rework. Which approach is wiser?
- [ ] Take the very latest version, whatever it is, because it has the fewest bugs
- [x] Take one of the recent LTS versions
- [ ] Take Java 8, because code written for it will not run on newer JVMs
- [ ] Take Java EE, because SE is not meant for servers
! An LTS version receives security fixes for years, an ordinary one only for six months, until the next release. Code for Java 8 does in fact mostly work on newer machines, so there is no need to fear for it. And Java EE (Jakarta EE) does not replace SE, it runs on top of it.
:::

## How to use this course

This is a textbook, not a reference: the lessons build on one another, so the first time through it is best to read them in order. Here is what you will meet along the way.

- **Examples with a run button.** Run them even if the answer is printed below. Best of all, first predict the output aloud, then check yourself.
- **Broken examples.** Some programs deliberately do not compile, or crash. Mistakes teach no less than correct code.
- **The sandbox.** An editor right inside the lesson. Copy an example there, spoil it, mend it. You cannot break your phone with code from this course, but you can certainly come to understand something.
- **Questions.** They test understanding, not memory. If you got one wrong, read the explanation: it was written precisely for that.
- **Exercises.** The app runs your code and compares what it printed with what was expected, character by character. If it does not work out, open a hint, and only then the solution.

> [!WARNING]
> Reading about programming and programming are different skills, like watching football and playing it. If a lesson seemed easy but the exercise will not yield, everything is going to plan: that is exactly where the learning happens.

Try it right now. You do not need to know the rules of the language yet; it is enough to look closely at the examples above and do likewise.

:::exercise Business card
Change the program so that it prints exactly three lines:

1. `Language: Java`
2. `Born: 1995`
3. `Age in 2025: 30`

Do not type the number 30 yourself: let the computer work it out by subtracting 1995 from 2025.

@hint Each line is printed by its own `System.out.println(...)` statement, followed by a semicolon.
@hint Text goes in double quotes, and a number is attached to it with `+`.
@hint Put the subtraction in parentheses: `"text" + (2025 - 1995)`. Afterwards try it without them and see what the compiler says.

```java starter
public class Main {
    public static void main(String[] args) {
        System.out.println("Language: ?");
        // TODO: two more lines
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        System.out.println("Language: Java");
        System.out.println("Born: 1995");
        System.out.println("Age in 2025: " + (2025 - 1995));
    }
}
```
```output
Language: Java
Born: 1995
Age in 2025: 30
```
:::

## Summary

- Java was born of the need to write one program for many different devices. The way out was an imaginary processor, a virtual machine.
- The compiler produces bytecode, and the JVM on each system executes it in the same way.
- The language catches mistakes at compile time, checks dangerous actions at run time and cleans up memory by itself.
- Java SE is the foundation, Jakarta EE is an add-on for servers, and Android has its own machine, ART, with a related library.
- Versions come out every six months; for a long life you choose an LTS: 8, 11, 17, 21, 25. We work with 21.

So far the words "compiler", "bytecode" and "JVM" have been black boxes to us. In the next lesson we open each of them and follow a program's journey from your text to the processor.
