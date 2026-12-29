# break, continue, labels and return

In Java's list of reserved words there is one you will not see in any program: `goto`. Try to give a variable that name, and the compiler will not allow it. Try to use it for its intended purpose, and it will not allow that either. The word is taken but does not work, like a seat on the bus with a bag on it. (`const` has met the same fate.)

`goto` earned its bad reputation long ago. The command let you jump to any place in a program, and the programs of the 60s resembled a plate of spaghetti. In 1968 Edsger Dijkstra published the letter "Go To Statement Considered Harmful", and Java, born a quarter of a century later, decided to lock the word away. Yet the need that gave rise to it has not gone anywhere: sometimes you have to leave a loop *now*. For that Java has several restrained jumps, each of which leads only to a clearly defined place.

## break: no need to go on

We are looking for the first vowel in a text. Once it is found, there is no need to look at the rest:

```java run
String word = "program";
int position = -1;
for (int i = 0; i < word.length(); i++) {
    char c = word.charAt(i);
    if ("aeiou".indexOf(c) >= 0) {
        position = i;
        break;
    }
}
System.out.println(position);
```
```output
2
```

`break` ends the nearest loop instantly, and the program continues from the line after it. The step `i++` is no longer performed. Without `break` the loop would have run to the end, and `position` would have held the *last* vowel, so here the jump affects not only the speed but the answer too.

The value `-1` means "not found" here, because there is no such index. The standard `indexOf`, which we have just used ourselves, does the same.

### A loop with its exit in the middle

There are loops where the natural place to check the condition is neither the beginning nor the end but the middle: read, check, process. Then you write `while (true)` with a `break`:

```java run
Scanner input = new Scanner("12 7 30 0 99");
int sum = 0;
while (true) {
    int value = input.nextInt();
    if (value == 0) {
        break;
    }
    sum += value;
}
System.out.println("sum up to the zero: " + sum);
```
```output
sum up to the zero: 49
```

`Scanner` breaks text into numbers; usually it reads from the keyboard, but here we gave it a ready-made string. The reading has to happen before the check, and the addition after it. With an ordinary `while` you would have to repeat the reading line, once before the loop and again at the end of its body.

### break in a switch inside a loop

The word `break` has two masters, the loop and the `switch`, and it obeys the **nearest** one. Hence a classic surprise:

```java run
int step = 0;
while (step < 5) {
    step++;
    switch (step) {
        case 2:
            System.out.println("leaving?");
            break;
        default:
            System.out.println("step " + step);
    }
}
```
```output
step 1
leaving?
step 3
step 4
step 5
```

Someone wanted to stop the loop at the second step but stopped only the `switch`. The arrow form reduces the confusion, because `break` is not needed there, but if you write one in the block after an arrow, it too will leave only the `switch`. To leave the loop you need a label, and we are about to get to those.

## continue: skip this step

`continue` abandons only the current pass and moves on to the next. In a `for` the step `i++` runs first; in a `while` the condition is checked straight away.

```java run
String[] lines = {"# settings", "theme=dark", "", "font=14"};
for (String line : lines) {
    if (line.isEmpty()) {
        continue;
    }
    if (line.startsWith("#")) {
        continue;
    }
    System.out.println("processing: " + line);
}
```
```output
processing: theme=dark
processing: font=14
```

This is the same technique as guard clauses with an early `return` in a method: first we throw out what is of no interest, and the main work stays at the first level, with no pyramid.

The difference between `for` and `while` mentioned above hides a trap. Let us convert a `for` loop to a `while` mechanically:

```java
int i = 0;
while (i < 5) {
    if (i == 2) {
        continue;            // i++ below will not run now!
    }
    System.out.println(i);
    i++;
}
```

At two, `continue` jumps over `i++`, so `i` stays two forever. The program will print 0 and 1 and hang. In a `for` the step lives in the header, and `continue` does not bypass it. One more argument in favour of `for` when you are counting.

```text
for (…; i < 5; i++)            while (i < 5)
  continue ─► i++ ─► condition   continue ─► condition
                                 i++ in the body skipped
```

:::quiz
What does `for (int i = 0; i < 6; i++) { if (i % 2 == 0) continue; if (i == 5) break; System.out.print(i); }` print?
- [ ] `135`
- [x] `13`
- [ ] `024`
- [ ] `01234`
! `continue` skips the even numbers. That leaves 1, 3 and 5, but at 5 `break` ends the loop before anything is printed.
:::

## Labels: leaving several loops

We are searching a table of numbers for the first one equal to seven. There are two loops, and `break` leaves only the inner one. The outer one will march on regardless. The naive solution is a `found` flag that has to be checked in both conditions. Java offers something simpler: give the outer loop a name.

```java run
int[][] table = {
    {4, 8, 1},
    {3, 7, 2},
    {7, 5, 6},
};

search:
for (int row = 0; row < table.length; row++) {
    for (int column = 0; column < table[row].length; column++) {
        if (table[row][column] == 7) {
            System.out.println("row " + row + ", column " + column);
            break search;
        }
    }
}
System.out.println("search finished");
```
```output
row 1, column 1
search finished
```

`search:` is a **label**. It stands in front of a statement and names it, and `break search` ends precisely the named statement. A common misconception is that `break search` jumps *to* the label and starts the search again. It does not: it goes *past* the labelled loop, to the line after it. (The table here is an array of arrays; there will be a separate lesson on those.)

`continue` also accepts a label and moves on to the next step of the named loop. That way you can discard a number as soon as a divisor of it is found:

```java run
candidates:
for (int n = 2; n <= 30; n++) {
    for (int d = 2; d * d <= n; d++) {
        if (n % d == 0) {
            continue candidates;
        }
    }
    System.out.print(n + " ");
}
System.out.println();
```
```output
2 3 5 7 11 13 17 19 23 29 
```

Only those for which the inner loop found no divisor get as far as being printed. In other words, the prime numbers.

> [!DEEP]
> How is this better than `goto`? A labelled jump leads only *outwards*, to the end or to the next step of the statement it stands inside. You cannot burst into the middle of someone else's loop or jump back to an arbitrary place. So the program can still be read from top to bottom. In bytecode, meanwhile, the `goto` instruction is alive and well: `break`, `continue` and the return to the start of every loop all turn into it. Dijkstra objected to a tool in human hands, not to a processor instruction.

## return: the cleanest exit

Labels work, but they are rare, and for many people the first one they ever see will be the one in your code. Usually there is a better solution: move the search into a method. `return` ends the whole method along with all its loops, however many there are, and hands back a result into the bargain:

```java run
public class Main {
    static boolean isPrime(int n) {
        if (n < 2) {
            return false;
        }
        for (int d = 2; d * d <= n; d++) {
            if (n % d == 0) {
                return false;
            }
        }
        return true;
    }

    public static void main(String[] args) {
        for (int n = 90; n <= 110; n++) {
            if (isPrime(n)) {
                System.out.print(n + " ");
            }
        }
        System.out.println();
    }
}
```
```output
97 101 103 107 109 
```

Compare this with the previous example. The `candidates` label is gone, the inner loop has been given the name `isPrime`, which explains the intent, and the result can be used elsewhere and tested on its own. If you feel like adding a label, first ask yourself whether there is a method asking to be let out.

In a method that returns nothing (`void`) you can write simply `return;` to end it early.

> [!NOTE]
> People used to be taught that a method must have exactly one `return`, at the end. The rule came from languages where you had to free memory by hand before leaving. In Java the garbage collector looks after memory and `try-with-resources` closes files, so an early exit is safe and usually reads better.

:::quiz
Inside a method `find`, within nested loops, there is a `break;` in the inner loop. Someone replaced it with `return;`. How did the behaviour change?
- [ ] Not at all: both leave all the loops
- [ ] `return` goes back to the start of the inner loop
- [x] Now both loops and the whole method end, and the code after them will not run
- [ ] Both loops end, but the code after them in the method will run
! `break` left only the inner loop, and the outer one went on. `return` leaves the whole method. To leave both loops and continue the method after them, you could use a `break` with a label.
:::

## Unreachable code

After a jump there may be code left over that nobody will ever reach. Many languages stop at a warning; Java considers it an error:

```java compile-fail
for (int i = 0; i < 3; i++) {
    break;
    System.out.println("never");
}
```

`javac` says `unreachable statement`. The logic is simple: if a line cannot run, the author made a mistake in writing either that line or what is above it. The same will happen with code after `return`, `continue`, `throw`, and after an endless loop without a `break`:

```java compile-fail
while (true) {
    System.out.println("working");
}
System.out.println("done");
```

The compiler does not run your program in its head to find this out; it only applies simple rules. It knows that `true` is a constant and that there is no `break` inside. If a variable `boolean running = true;` stood there in place of `true`, it would agree, even though you and I can see that nothing will change.

The same analysis gives rise to the opposite error, `missing return statement`: the method promised a value, but there is a path on which it does not return one.

```java compile-fail
public class Main {
    static String sign(int x) {
        if (x > 0) return "plus";
        if (x < 0) return "minus";
        if (x == 0) return "zero";
    }
}
```

To us it is clear that there is no fourth possibility. The compiler does not reason about numbers; to it these are three independent `if` statements, any of which might not apply. The solution is to replace the last check with an unconditional `return "zero";`.

> [!DEEP]
> There is one deliberate exception: `if (false) { … }` compiles, even though its body is unreachable. That lets you keep debugging code behind a constant, `static final boolean DEBUG = false;`, and switch it on with a single change. The compiler simply does not write such a block into the `.class` file. `while (false)` gets no such indulgence; it is an error.

:::quiz
Which of these fragments of the body of a `void` method compiles?
- [ ] `return; System.out.println("a");`
- [x] `if (true) return; System.out.println("a");`
- [ ] `while (true) { } System.out.println("a");`
- [ ] `throw new RuntimeException(); System.out.println("a");`
! The specification makes an exception for `if`: its condition is not analysed even when it is constant, so formally the print is reachable. In the other three cases the compiler sees that execution will go no further and reports an unreachable statement.
:::

:::exercise The smallest Pythagorean triple with a given sum
We are looking for natural numbers `a < b < c` for which `a² + b² = c²` and `a + b + c = sum`. Complete the method `find`: it should go through `a` and `b` in two nested loops, compute `c = sum - a - b`, and return the first triple found as a string `a b c`. If there is no such triple, return `none`.

As soon as `c` is no longer greater than `b`, there is no point in increasing `b` further: leave the inner loop with `break`.

@hint The outer loop: `a` from 1 while `a < sum`. The inner one: `b` from `a + 1`.
@hint Once you have found a triple, `return` at once: it will end both loops.

```java starter
public class Main {
    static String find(int sum) {
        for (int a = 1; a < sum; a++) {
            // TODO: the inner loop over b
        }
        return "none";
    }

    public static void main(String[] args) {
        System.out.println(find(12));
        System.out.println(find(30));
        System.out.println(find(31));
        System.out.println(find(1000));
    }
}
```
```java solution
public class Main {
    static String find(int sum) {
        for (int a = 1; a < sum; a++) {
            for (int b = a + 1; b < sum; b++) {
                int c = sum - a - b;
                if (c <= b) {
                    break;
                }
                if (a * a + b * b == c * c) {
                    return a + " " + b + " " + c;
                }
            }
        }
        return "none";
    }

    public static void main(String[] args) {
        System.out.println(find(12));
        System.out.println(find(30));
        System.out.println(find(31));
        System.out.println(find(1000));
    }
}
```
```output
3 4 5
5 12 13
none
200 375 425
```
:::

## Summary

- `break` ends the nearest loop or `switch`; `continue` ends only the current step of a loop.
- In a `while`, take care that `continue` does not jump over the change to the counter.
- A label lets you leave several loops, or move on to the next step of an outer one.
- Often it is better to move the loops into a method and leave with `return` than to use a label.
- Java considers code that cannot be reached an error, not a trifle.

Now you have everything: computation, conditions, choice, repetition and jumps. The next lesson is practice: we will put several real programs together from these parts.
