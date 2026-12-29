# From source to CPU: JDK, JVM, bytecode

Here is a program that works out the cost of an order: price times quantity, plus 50 hryvnias for delivery.

```java run
public class Price {
    static int total(int price, int count) {
        int sum = price * count;
        return sum + 50;
    }

    public static void main(String[] args) {
        System.out.println(total(120, 3));
    }
}
```
```output
410
```

You see a multiplication and an addition. The phone's processor sees nothing of the kind: to it this is a couple of hundred bytes of text in which the word `return` is no better than the word "borscht". Between your text and the electrical signal that actually multiplies 120 by 3 lies a whole chain of translators. Let us walk it from beginning to end, holding this very program in our hands. The goal is not to memorise names. When something goes wrong, you will know *who* in the chain is complaining, and why.

## Compile or interpret

There are two long-established ways to translate text for a machine.

A **compiler** translates the whole program in advance, the way a book is translated. It takes a while, but only once, and reading is quick afterwards. C and Rust do it this way. We already know the drawback: the translation suits only one kind of processor.

An **interpreter** works like a simultaneous interpreter at a conference: it takes an instruction, executes it at once, takes the next. Nothing has to be prepared, and the program works wherever there is an interpreter. But the translating has to be done every time. If a line is executed a million times, it is picked apart a million times.

Java took something from both. First a compiler translates the text into an intermediate form, bytecode. Then the JVM interprets it, and translates the hottest spots into machine code on the fly:

```text
 Price.java      the text you write
     │  javac    type checking, translation
     ▼
 Price.class     bytecode: the same for all systems
     │  JVM      loading and verification
     ▼
 interpreter     executes instruction by instruction
     │  JIT      if a method is called often
     ▼
 machine code    executed by the processor itself
```

## Step one: javac

The program `javac` reads a `.java` file and does two different jobs. First it **checks**: whether all brackets are closed, whether the methods you call exist, whether the types match. If something is wrong, it prints an error and no file appears. Then it **translates** and writes `Price.class`.

In a real terminal on a computer it looks like this:

```text
$ javac Price.java
$ ls
Price.class  Price.java
$ java Price
410
```

The first command compiles; the last one starts the JVM and tells it which class to begin with. Notice: `java Price`, without `.class`. We pass the name of a *class*, not the name of a file.

> [!NOTE]
> `javac` optimises almost nothing. It translates literally and leaves the speeding-up to the virtual machine, because at run time the JVM knows far more about the program: which methods are really called, which branches are never taken, and exactly which processor it has in front of it.

## Bytecode under the microscope

A `.class` file is binary; in a text editor it is gibberish. But Java comes with a tool called `javap` that turns bytecode into something readable. For the method `total`, the command `javap -c Price` shows this:

```text
static int total(int, int);
  Code:
     0: iload_0            push price onto the stack
     1: iload_1            push count onto the stack
     2: imul               pop two, push the product
     3: istore_2           pop the top, store it as sum
     4: iload_2            push sum onto the stack
     5: bipush        50   push the number 50
     7: iadd               pop two, push the sum
     8: ireturn            pop the top and return it
```

The explanations on the right are mine; the rest is real output. Each line is one instruction, and the number on the left is the position of its first byte. That is where the name "bytecode" comes from: an operation code takes exactly one byte. The `bipush` instruction has one more byte with the operand 50, which is why 5 is followed straight away by 7.

The letter `i` at the start means `int`. There is a separate `ladd` for `long` and `dadd` for `double`. The type is written right into the instruction, so the JVM does not have to guess what exactly it is adding.

### A stack machine

The word "stack" came up again and again. A **stack** is a pile: we put things only on top and take them only from the top, like plates. Let us trace how `total(120, 3)` is computed:

```text
 instruction │ stack (top at right) │ sum
─────────────┼──────────────────────┼─────
 iload_0     │ 120                  │
 iload_1     │ 120  3               │
 imul        │ 360                  │
 istore_2    │                      │ 360
 iload_2     │ 360                  │ 360
 bipush 50   │ 360  50              │ 360
 iadd        │ 410                  │ 360
 ireturn     │        → 410         │
```

Real processors are built differently. They have **registers**, a few dozen numbered cells, and a command says "multiply the third register by the fifth and put the result in the first". So why did the creators of the JVM not do the same?

Because they did not know *how many* registers a device would have. Some processors of the day had eight, others thirty-two. Choose eight, and a powerful machine sits idle; choose thirty-two, and a weak one has to wriggle. A stack has no numbers, so it assumes nothing about the hardware. The commands also come out very short: `imul` need not be told where to take its numbers, since they are always on top. For a TV remote with a pittance of memory that mattered a good deal.

The best way to understand a stack machine is to build one. Here is a tiny interpreter that understands a few commands. Do not try to work out every word yet; look at the loop: take a command, execute it, show the stack.

```java run
String[] program = {"push 120", "push 3", "mul", "push 50", "add"};
Deque<Integer> stack = new ArrayDeque<>();

for (String line : program) {
    String[] parts = line.split(" ");
    switch (parts[0]) {
        case "push": stack.addLast(Integer.parseInt(parts[1])); break;
        case "add":  stack.addLast(stack.removeLast() + stack.removeLast()); break;
        case "mul":  stack.addLast(stack.removeLast() * stack.removeLast()); break;
    }
    System.out.println(line + " -> " + stack);
}
```
```output
push 120 -> [120]
push 3 -> [120, 3]
mul -> [360]
push 50 -> [360, 50]
add -> [410]
```

The real JVM interpreter does the same thing, except that it has about two hundred commands and is written far more cunningly.

:::quiz
The stack is empty. These instructions are executed: `bipush 10`, `bipush 4`, `imul`, `bipush 2`, `iadd`. What is left on the stack?
- [ ] 60
- [ ] 10, 4 and 2
- [x] 42
- [ ] 2 and 40
! `imul` pops 10 and 4 and pushes 40. Then 2 lands on top, and `iadd` pops both numbers and leaves one: 42. The answer 60 would come out if 4 and 2 were added first, but a stack machine executes commands in the order in which they are written.
:::

### The first bytes of every class

Every `.class` file begins with the same four bytes. Written in hexadecimal they spell `CAFEBABE`, a coffee joke by the authors that has outlived three decades. After it comes the number of the format version. Let us check on the class `Object` from the standard library that ships with the JVM:

```java run jvm
try (InputStream in = Object.class.getResourceAsStream("Object.class")) {
    DataInputStream data = new DataInputStream(in);
    System.out.println(Integer.toHexString(data.readInt()));
    data.readUnsignedShort();
    System.out.println("Format version: " + data.readUnsignedShort());
}
```
```output any
cafebabe
Format version: 65
```

Version 65 corresponds to Java 21, 52 to Java 8, and in general it is the Java number plus 44. A JVM can read all older formats but not newer ones. Compile a program with Java 21, run it on Java 17, and you will see the message every Java developer has tripped over:

```text
java.lang.UnsupportedClassVersionError: Price has been
compiled by a more recent version of the Java Runtime
(class file version 65.0), this version of the Java Runtime
only recognizes class file versions up to 61.0
```

Now you know how to cure it: either upgrade the JVM or compile for an older version.

## Step two: the JVM

Having received a `.class`, the JVM does not rush to execute it. The file might have been damaged on the way, or even forged on purpose. So the **verifier** goes first: it walks through the bytecode and proves that it will not take more from the stack than was put there, will not confuse a number with a reference and will not jump into nowhere. If the proof fails, the class is rejected. That is why the JVM can safely run somebody else's code where a C program could have overwritten neighbouring memory.

Then the interpreter gets to work. It starts instantly but it is slow: a single addition costs it several real processor commands, sometimes a dozen or more. To make up for that, the JVM counts how many times each method has been called and how many turns each loop has made. When the counter reaches a threshold, the method is considered **hot**, and the **JIT compiler** (just-in-time) steps in. It translates the method's bytecode into machine code, and from then on that code is what runs.

You can see this with the naked eye. The program does the same work six times and measures the time in microseconds:

```java run jvm
public class Warmup {
    static long work(int n) {
        long s = 0;
        for (int i = 0; i < n; i++) {
            s = s * 31 + i;
        }
        return s;
    }

    public static void main(String[] args) {
        long check = 0;
        for (int round = 1; round <= 6; round++) {
            long start = System.nanoTime();
            check += work(200_000);
            long micros = (System.nanoTime() - start) / 1000;
            System.out.println("Round " + round + ": " + micros + " us");
        }
        System.out.println("Check: " + check);
    }
}
```
```output any
Round 1: 3841 us
Round 2: 1175 us
Round 3: 1168 us
Round 4: 1170 us
Round 5: 402 us
Round 6: 398 us
Check: -1192742644146919488
```

Your numbers will differ, but the first round is almost certainly the slowest, because the interpreter starts it. The program "warms up", which is normal behaviour for Java. Hence a practical conclusion: do not measure the speed of code with a single run, or you will be measuring the warm-up and not the code.

> [!DEEP]
> HotSpot has two JIT compilers. **C1** translates quickly but without much optimisation. **C2** thinks for a long time and produces code that is often a match for compiled C++. A method usually goes through both. Sometimes C2 takes a gamble: it sees that a certain branch has never been taken and throws it out, leaving a guard check in its place. If the guard trips, the JVM discards the optimised code and goes back to the interpreter. This is called deoptimisation. A compiler that works ahead of time, as in C, has no such luxury: it has nowhere to retreat to.

:::quiz
Why does the JVM not translate all methods into machine code right at startup?
- [ ] Machine code is forbidden by the Java specification
- [x] Translation costs time and memory, and most methods run only once or a few times
- [ ] A processor can execute only a limited amount of machine code
- [ ] The JIT compiler needs the program's source text, and that is not available
! Startup would drag on for the sake of methods that may never be needed. Besides, after watching the program run, the JIT optimises better. It does not need the source text; it works with bytecode.
:::

## JVM, JRE, JDK: one inside another

These three abbreviations are constantly confused, although each is nested in the next:

```text
┌ JDK ─ for those who write ──────────────────┐
│  javac, javap, jar, jshell, debugger…       │
│  ┌ JRE ─ for those who run ──────────────┐  │
│  │  library: String, List, System…       │  │
│  │  ┌ JVM ────────────────────────────┐  │  │
│  │  │ verifier, interpreter, JIT,     │  │  │
│  │  │ garbage collector               │  │  │
│  │  └─────────────────────────────────┘  │  │
│  └───────────────────────────────────────┘  │
└─────────────────────────────────────────────┘
```

- The **JVM** (Java Virtual Machine) executes bytecode. On its own it does not even know what `System.out` is.
- The **JRE** (Java Runtime Environment) is the JVM together with the core library. That is enough to run finished programs.
- The **JDK** (Java Development Kit) is the JRE together with the developer's tools: `javac`, `javap` and others.

Since Java 11 Oracle has not released a separate JRE, so on a computer you usually install a JDK straight away. There are several builds too: Oracle JDK, Eclipse Temurin, Amazon Corretto. Almost all of them are made from the same open code, **OpenJDK**, whose virtual machine is called **HotSpot**, after the "hot spots" it looks for.

## And what about the phone

Android went its own way, and if you are going to write for it, this scheme is worth knowing. The bytecode there is different.

1. **The compiler** produces ordinary `.class` files. Since `javac` is part of the JDK, and there is no JDK on the phone, JavaDroid uses **ECJ**, the compiler from the Eclipse environment. The rules of the language are the same in both, but the error messages sound a little different.
2. **D8** turns `.class` files into **DEX** (Dalvik Executable). All classes are packed into one compact file with a shared table of strings.
3. **ART** (Android Runtime) executes the DEX. It has an interpreter and a JIT too, and on top of that it can compile the frequently used parts of an app ahead of time, while the phone is charging.

```text
 Main.java ─ECJ─► Main.class ─┬─D8─► classes.dex ─► ART
                              │
                              └────────► HotSpot 21
```

Unlike JVM bytecode, DEX is **register-based**. The method `total` looks roughly like this in it:

```text
mul-int      v0, p0, p1     v0 = price * count
add-int/lit8 v0, v0, 50     v0 = v0 + 50
return       v0
```

Three instructions instead of eight. Each is longer, because it has to name its registers, but the interpreter has to reach for the next one less often. The authors of Android knew in advance that they would be working on phones with ARM processors, which have plenty of registers, so they had no need for the universality of a stack. The same question, different circumstances, a different right answer.

The examples in this course take one of two routes. Most go along the upper branch, through D8 to ART, right inside the app. Those that start threads or exhaust memory go along the lower one: they are run by the embedded HotSpot 21 in a separate process, which may crash without touching JavaDroid. You will hardly notice the difference, except that HotSpot takes a little longer to start.

> [!TIP]
> The "Bytecode" course in this same app covers JVM instructions in detail. You do not need it to learn Java, but if you liked the table with the stack, there are many more like it there.

:::exercise Program a stack machine
The interpreter is ready. Replace the contents of the array `program` so that the machine computes `(7 + 5) * (10 - 4)`. It has four commands:

- `push N` pushes a number onto the stack;
- `add`, `mul` pop the two top numbers and push their sum or product;
- `sub` pops the two top numbers and subtracts the *upper* one from the *lower* one.

The program prints the final stack by itself. It should come out as `[72]`.

@hint First compute the first pair of parentheses completely: the result will lie on the stack and wait.
@hint For the second pair push 10, then 4, and only then `sub`.
@hint When both results are on the stack, only one command is left: `mul`.

```java starter
import java.util.ArrayDeque;
import java.util.Deque;

public class Main {
    public static void main(String[] args) {
        String[] program = {
            "push 7"
            // TODO: the other commands, each in quotes, comma-separated
        };

        Deque<Integer> stack = new ArrayDeque<>();
        for (String line : program) {
            String[] parts = line.split(" ");
            if (parts[0].equals("push")) {
                stack.addLast(Integer.parseInt(parts[1]));
                continue;
            }
            int upper = stack.removeLast();
            int lower = stack.removeLast();
            switch (parts[0]) {
                case "add": stack.addLast(lower + upper); break;
                case "sub": stack.addLast(lower - upper); break;
                case "mul": stack.addLast(lower * upper); break;
            }
        }
        System.out.println(stack);
    }
}
```
```java solution
import java.util.ArrayDeque;
import java.util.Deque;

public class Main {
    public static void main(String[] args) {
        String[] program = {
            "push 7", "push 5", "add",
            "push 10", "push 4", "sub",
            "mul"
        };

        Deque<Integer> stack = new ArrayDeque<>();
        for (String line : program) {
            String[] parts = line.split(" ");
            if (parts[0].equals("push")) {
                stack.addLast(Integer.parseInt(parts[1]));
                continue;
            }
            int upper = stack.removeLast();
            int lower = stack.removeLast();
            switch (parts[0]) {
                case "add": stack.addLast(lower + upper); break;
                case "sub": stack.addLast(lower - upper); break;
                case "mul": stack.addLast(lower * upper); break;
            }
        }
        System.out.println(stack);
    }
}
```
```output
[72]
```
:::

## Summary

- `javac` checks the text and translates it into bytecode that is the same for all systems.
- JVM bytecode is stack-based: instructions take numbers from the top of the stack and put the result there. That way it assumes nothing about the processor.
- The JVM verifies bytecode and interprets it, and the JIT translates hot methods into machine code. That is why a Java program does not reach full speed at once.
- The JVM executes, the JRE adds the library, the JDK adds the developer's tools.
- On Android the route is different: ECJ → D8 → DEX → ART, and the code there is register-based.

The chain is clear, so it is time to examine its first link, the text itself. In the next lesson we take the simplest program apart, down to the last character.
