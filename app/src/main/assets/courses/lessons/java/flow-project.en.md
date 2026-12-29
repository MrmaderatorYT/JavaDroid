# Practice: FizzBuzz, primes and Guess the Number

Reading about loops and writing loops are different skills, like listening to music and playing it. There will be almost no new theory in this lesson. We will build three programs, from a warm-up to a small game, and take the same route each time: first the simplest version that works, then the question "what is wrong with it?", and only then improvements.

I suggest that you not only run the examples but also break them: change the limits, reorder the conditions, guess the output before running. That is what a sandbox is for.

## Part 1. FizzBuzz

It is a game played by English schoolchildren. They take turns calling out numbers, but instead of multiples of three they say "Fizz", instead of multiples of five "Buzz", and instead of multiples of both three and five "FizzBuzz". The task became famous as an opening interview question: it is tiny, yet it shows at once whether a person can combine conditions with loops.

### Step 1. First attempt

We translate the rules into Java word for word:

```java run
for (int i = 13; i <= 16; i++) {
    if (i % 3 == 0) {
        System.out.println("Fizz");
    } else if (i % 5 == 0) {
        System.out.println("Buzz");
    } else if (i % 3 == 0 && i % 5 == 0) {
        System.out.println("FizzBuzz");
    } else {
        System.out.println(i);
    }
}
```
```output
13
14
Fizz
16
```

For 15 we should have got "FizzBuzz". You already know the reason: in a chain the first true condition wins, and 15 is divisible by 3, so the third check is *never* reached. Notice too how we spotted it: we took a small range around the trickiest case, not a hundred lines in which the mistake would have got lost.

### Step 2. The right order

The narrowest condition goes first. A number that is a multiple of both 3 and 5 is a multiple of 15:

```java run
for (int i = 1; i <= 15; i++) {
    if (i % 15 == 0) {
        System.out.print("FizzBuzz");
    } else if (i % 3 == 0) {
        System.out.print("Fizz");
    } else if (i % 5 == 0) {
        System.out.print("Buzz");
    } else {
        System.out.print(i);
    }
    System.out.print(i < 15 ? " " : "\n");
}
```
```output
1 2 Fizz 4 Buzz Fizz 7 8 Fizz Buzz 11 Fizz 13 14 FizzBuzz
```

The ternary operator in the last line of the loop puts a space between words and a line break after the last one. There is one fewer gap than there are words: the same old fence and its posts.

### Step 3. What if there are more rules?

The customer comes along with a new idea: say "Bang" for multiples of 7. How many branches do we need now? Separately 3, 5 and 7, then 15, 21, 35 and 105: seven branches instead of three. A fourth rule would make fifteen. The chain lists *combinations*, and their number doubles with every rule.

Notice that the word "FizzBuzz" is just "Fizz" and "Buzz" side by side. So let us not list combinations but **assemble** the answer from pieces:

```java run
for (int i = 1; i <= 105; i++) {
    String word = "";
    if (i % 3 == 0) word += "Fizz";
    if (i % 5 == 0) word += "Buzz";
    if (i % 7 == 0) word += "Bang";

    if (i > 13 && i < 104) {
        continue;                 // print only the two ends
    }
    System.out.println(word.isEmpty() ? "" + i : word);
}
```
```output
1
2
Fizz
4
Buzz
Fizz
Bang
8
Fizz
Buzz
11
Fizz
13
104
FizzBuzzBang
```

There are three `if` statements without `else` here, because the rules are *independent*: one number may satisfy several. A new rule costs one line. This is why it was worth not stopping at the first version that worked: the second one is correct, and the third is also ready for change.

:::quiz
Why does step 3 use separate `if` statements and not `else if`?
- [ ] Separate `if` statements run faster
- [ ] Because `else if` cannot be used together with `+=`
- [x] Because several rules may apply to one number, and each of them has to add its word
- [ ] Because the order of the words in the answer does not matter
! `else if` would have stopped at the first rule, and 15 would have given only "Fizz". The order does in fact matter: if the check for 5 came first, the result would be "BuzzFizz".
:::

## Part 2. Prime numbers

A prime number is divisible only by 1 and by itself. The cryptography that protects your messages rests on prime numbers, so being able to find them is useful for more than a school test.

### Step 1. Honest trial division

The definition suggests the algorithm directly: try every divisor from 2 to `n - 1`. While we are at it, let us count how many divisions that takes and compare it with a smarter version:

```java run
public class Main {
    static int naive(int n) {
        int divisions = 0;
        for (int d = 2; d < n; d++) {
            divisions++;
            if (n % d == 0) break;
        }
        return divisions;
    }

    static int upToRoot(int n) {
        int divisions = 0;
        for (int d = 2; d <= n / d; d++) {
            divisions++;
            if (n % d == 0) break;
        }
        return divisions;
    }

    public static void main(String[] args) {
        int prime = 1_000_003;
        System.out.println("up to n:        " + naive(prime));
        System.out.println("up to the root: " + upToRoot(prime));
    }
}
```
```output
up to n:        1000001
up to the root: 999
```

A thousandfold difference, and all that changed was the loop's condition. Why is it enough to go as far as the square root? Divisors come in pairs: if `n = a · b`, then `n = b · a`. Both factors cannot be greater than the root, otherwise their product would exceed `n`. So if there is a divisor, at least one of the pair will turn up before the root. If it has not, there is nothing to look for further on.

One more detail. The condition "up to the root" is often written as `d * d <= n`. For `n` close to two billion, the product `d * d` may overflow and become negative, and the loop will go further than it should. The form `d <= n / d` means the same but cannot overflow.

### Step 2. The sieve of Eratosthenes

If you need to check one number, that is enough. But what if you need *all* the primes up to a million? Checking each one separately means starting from scratch every time. In the third century BC the Greek scholar Eratosthenes had the idea of turning the problem round. Instead of asking every number "are you prime?", take a prime and cross out everything divisible by it.

```text
     2  3  4  5  6  7  8  9 10 11 12 13 14 15 16
 2   ●     ✕     ✕     ✕     ✕     ✕     ✕     ✕
 3      ●        ·        ✕        ·        ✕
 left: 2  3  5  7  11  13
 · already crossed out earlier
 the next prime is 5, but 5 * 5 is over 16: done
```

We need a sheet of paper on which to make the marks. We will take a `boolean[]` array: a row of cells numbered from 0, all `false` at first. The cell `crossed[n]` says whether the number `n` has been crossed out. Arrays are waiting for you in the very next chapter; for the sieve two actions are enough, writing to a cell and reading from it.

```java run
int limit = 60;
boolean[] crossed = new boolean[limit + 1];

for (int p = 2; p <= limit / p; p++) {
    if (crossed[p]) {
        continue;                          // p is composite
    }
    for (int multiple = p * p; multiple <= limit; multiple += p) {
        crossed[multiple] = true;
    }
}

for (int n = 2; n <= limit; n++) {
    if (!crossed[n]) {
        System.out.print(n + " ");
    }
}
System.out.println();
```
```output
2 3 5 7 11 13 17 19 23 29 31 37 41 43 47 53 59 
```

Let us follow each decision, because that is where all the beauty is.

- **`new boolean[limit + 1]`**: indices start at zero, and we need a cell with the number `limit`. Without the `+ 1` the program would crash on the last number.
- **`multiple = p * p`**, not `2 * p`. Everything smaller has already been crossed out: 2 · 5 by the two, 3 · 5 by the three. The first number nobody has reached yet is 5 · 5.
- **The outer loop goes only to the root**, for the same reason: for larger `p` the square is already off the sheet.
- **`multiple += p`**: there is not one division in the inner loop. Nothing but additions, and those are the cheapest.

### Step 3. How many are there

Let us try the sieve on a million. The `boolean` array will take about a megabyte, a trifle for a phone.

```java run
int limit = 1_000_000;
boolean[] crossed = new boolean[limit + 1];
int count = 0;
int marks = 0;

for (int n = 2; n <= limit; n++) {
    if (crossed[n]) continue;
    count++;
    for (long m = (long) n * n; m <= limit; m += n) {
        crossed[(int) m] = true;
        marks++;
    }
}
System.out.println("primes: " + count);
System.out.println("marks: " + marks);
```
```output
primes: 78498
marks: 2122048
```

A little over two million marks for a million numbers, about two per number on average. For comparison, checking each number by dividing up to its root would take tens of millions of divisions.

This time one loop does both jobs, crossing out and counting. So the outer one has to go all the way to `limit` and not just to the root, since the large primes have to be counted too. But then `n * n` for `n` near a million does not fit in an `int`, and we had to use `long`. Remove the cast, and you will get a negative index and an exception. Try it!

:::quiz
In the sieve, someone started crossing out from `multiple = p` instead of `p * p`. What will happen?
- [ ] Nothing, it will just be a little slower
- [x] The primes up to the root will cross themselves out and disappear from the answer
- [ ] The loop will become endless
- [ ] Composite numbers will be left uncrossed
! The very first "multiple" is `p` itself, so 2, 3, 5 and 7 will end up among the crossed out. Starting from `2 * p`, on the other hand, would be correct and only a little slower.
:::

:::exercise Twin primes
Prime numbers that differ by 2 are called twins: 3 and 5, 5 and 7, 11 and 13. Print all the pairs of twins in which neither number is greater than 75, one pair per line in the format `3 5`. On the last line print `pairs: ` and their number.

The sieve is ready; all that is left is to walk through the result.

@hint A pair is `n` and `n + 2`, neither of them crossed out.
@hint Beware of running off the end of the array: `n + 2` must not be greater than `limit`.

```java starter
public class Main {
    public static void main(String[] args) {
        int limit = 75;
        boolean[] crossed = new boolean[limit + 1];
        for (int p = 2; p <= limit / p; p++) {
            if (crossed[p]) continue;
            for (int m = p * p; m <= limit; m += p) {
                crossed[m] = true;
            }
        }

        int pairs = 0;
        // TODO: find the pairs and print them
        System.out.println("pairs: " + pairs);
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        int limit = 75;
        boolean[] crossed = new boolean[limit + 1];
        for (int p = 2; p <= limit / p; p++) {
            if (crossed[p]) continue;
            for (int m = p * p; m <= limit; m += p) {
                crossed[m] = true;
            }
        }

        int pairs = 0;
        for (int n = 2; n + 2 <= limit; n++) {
            if (!crossed[n] && !crossed[n + 2]) {
                System.out.println(n + " " + (n + 2));
                pairs++;
            }
        }
        System.out.println("pairs: " + pairs);
    }
}
```
```output
3 5
5 7
11 13
17 19
29 31
41 43
59 61
71 73
pairs: 8
```
:::

## Part 3. Guess the Number

The computer thinks of a number from 1 to 100, the player calls out guesses and hears "higher" or "lower". We will build the game in three steps: think of a number, ask, and then teach the computer to play by itself.

### Step 1. Random but predictable

Random numbers come from the class `Random`. Inside, though, it is not random at all: it is a formula that computes the next number from the previous one. The starting value is called the **seed**. The same seed gives the same sequence, every time and on every device:

```java run
Random first = new Random(2024);
Random second = new Random(2024);
for (int i = 0; i < 4; i++) {
    int a = first.nextInt(100) + 1;
    int b = second.nextInt(100) + 1;
    System.out.println(a + " " + b);
}
```
```output
51 51
27 27
87 87
11 11
```

`nextInt(100)` returns a number from 0 to 99 inclusive, a half-open interval once again. To get 1 to 100 we add one.

What use is a game in which the secret is always the same? For debugging. A bug that appears "sometimes" is impossible to catch, while with a fixed seed it will repeat every time. Once the game is ready, just write `new Random()` without a seed, and every run will be different.

### Step 2. Playing with a person

The player types in numbers and a `Scanner` reads them. There is no input console in the lesson, so instead of the keyboard we will give it a string of prepared answers. In a real program one place will change: `new Scanner(System.in)`.

People type things other than numbers. If you call `nextInt()` and the input holds a word, the program will crash. So first we ask `hasNextInt()`: does the next word look like a number?

```java run
Scanner input = new Scanner("50 ten 25 200 12 18");
int secret = 18;
int attempts = 0;

while (input.hasNext()) {
    if (!input.hasNextInt()) {
        System.out.println("'" + input.next() + "' is not a number");
        continue;
    }
    int guess = input.nextInt();
    if (guess < 1 || guess > 100) {
        System.out.println(guess + " is outside 1 to 100");
        continue;
    }

    attempts++;
    if (guess == secret) {
        System.out.println(guess + ": correct! Attempts: " + attempts);
        break;
    }
    System.out.println(guess + (guess < secret ? ": higher" : ": lower"));
}
```
```output
50: lower
'ten' is not a number
25: lower
200 is outside 1 to 100
12: higher
18: correct! Attempts: 4
```

Almost the whole chapter is gathered in this loop. The `while` condition protects against the end of the input. Two guard checks with `continue` weed out invalid answers without counting them as attempts. `break` ends the game after a win. And in the branch for the word "ten" an important detail is hiding: we *take away* the bad word with the method `next()`. Without that the `Scanner` would be left standing in front of the same "ten", `continue` would bring us back to it again and again, and we would have an endless loop.

### Step 3. The computer plays by itself

What is the best way to play? You could call out 1, 2, 3… and in the worst case need a hundred attempts. But every "higher" or "lower" carries far more information if you ask about the *middle*. You say 50, you hear "lower", and half the numbers are gone at a stroke.

We keep two bounds, `low` and `high`. The invariant: the secret number always lies between them, inclusive.

```java run
public class Main {
    static int play(int secret, boolean verbose) {
        int low = 1;
        int high = 100;
        int attempts = 0;
        while (low <= high) {
            int guess = low + (high - low) / 2;
            attempts++;
            if (verbose) {
                System.out.println("[" + low + ".." + high + "] -> " + guess);
            }
            if (guess == secret) {
                return attempts;
            }
            if (guess < secret) {
                low = guess + 1;
            } else {
                high = guess - 1;
            }
        }
        return -1;
    }

    public static void main(String[] args) {
        System.out.println("attempts: " + play(18, true));

        int worst = 0;
        int total = 0;
        for (int secret = 1; secret <= 100; secret++) {
            int attempts = play(secret, false);
            total += attempts;
            worst = Math.max(worst, attempts);
        }
        System.out.println("worst case: " + worst);
        System.out.println("on average: " + total / 100.0);
    }
}
```
```output
[1..100] -> 50
[1..49] -> 25
[1..24] -> 12
[13..24] -> 18
attempts: 4
worst case: 7
on average: 5.8
```

We made the computer play all hundred possible games and learnt that seven attempts are always enough. The reason is simple: after every miss no more than half the numbers remain, 100 → 50 → 25 → 12 → 6 → 3 → 1. For a million numbers twenty attempts would be enough. This is **binary search**, one of the most important algorithms, and you have just written it yourself.

Two places where people traditionally break it:

- The bounds must exclude the number just tested: `guess + 1` and `guess - 1`. If you write `low = guess`, then on an interval of two numbers, say `[99..100]`, the middle is 99 again, the bound does not move, and the loop is endless.
- We compute the middle as `low + (high - low) / 2`. For a hundred, `(low + high) / 2` gives the same, but for large bounds the sum overflows an `int`. This is the very bug you read about in the lesson on integers, the one that lived in Java's standard library for years.

> [!NOTE]
> And the `return -1` after the loop, can it ever be reached? If the secret number really is from 1 to 100, no. But call `play(500, true)`, and the bounds will eventually pass each other: `low` will become greater than `high`. An empty interval means that no number satisfies all the answers.

:::quiz
Why are 10 attempts enough for the "ask about the middle" strategy with numbers from 1 to 1000?
- [ ] Because 1000 / 100 = 10
- [ ] Because on average you get lucky at the tenth
- [x] Because each attempt leaves no more than half of the interval, and 2¹⁰ = 1024 is greater than 1000
- [ ] Because the square root of 1000 is about three times greater than 10
! Ten halvings reduce a thousand numbers to an empty interval. Luck has nothing to do with it: this is the limit for the worst case. Double the range, and you will need only one more attempt.
:::

:::exercise Catching a cheat
Now you are the one who thought of a number from 1 to 100, and the program is guessing. Your answers are recorded in a string: `>` means "my number is greater", `<` means "less", `=` means "you got it". Complete the method `guess`, which reads the answers one character at a time and each time names the middle of the interval.

- If the answer is `=`, return `it is ` and the number.
- If after some answer the interval is empty (`low > high`), return `you are cheating`.
- If the answers have run out and the number has not been guessed, return `I give up`.

@hint A `for` loop over the string: `char answer = answers.charAt(i);`.
@hint Compute the middle at the start of each step, and check for an empty interval at the end, after the bounds have changed.
@hint A `switch` on the character with arrows is quite appropriate here, but remember: a `return` inside it ends the method.

```java starter
public class Main {
    static String guess(String answers) {
        int low = 1;
        int high = 100;
        for (int i = 0; i < answers.length(); i++) {
            int middle = low + (high - low) / 2;
            char answer = answers.charAt(i);
            // TODO: handle '=', '>' and '<'
        }
        return "I give up";
    }

    public static void main(String[] args) {
        System.out.println(guess("="));
        System.out.println(guess("<<>="));
        System.out.println(guess(">>>>>>="));
        System.out.println(guess("<<<<<<<"));
        System.out.println(guess(">"));
    }
}
```
```java solution
public class Main {
    static String guess(String answers) {
        int low = 1;
        int high = 100;
        for (int i = 0; i < answers.length(); i++) {
            int middle = low + (high - low) / 2;
            char answer = answers.charAt(i);
            if (answer == '=') {
                return "it is " + middle;
            }
            if (answer == '>') {
                low = middle + 1;
            } else {
                high = middle - 1;
            }
            if (low > high) {
                return "you are cheating";
            }
        }
        return "I give up";
    }

    public static void main(String[] args) {
        System.out.println(guess("="));
        System.out.println(guess("<<>="));
        System.out.println(guess(">>>>>>="));
        System.out.println(guess("<<<<<<<"));
        System.out.println(guess(">"));
    }
}
```
```output
it is 50
it is 18
it is 100
you are cheating
I give up
```
:::

## Summary

- Start with the simplest working version and check it on the trickiest small case, like 15 in FizzBuzz.
- When rules are independent, assemble the answer from pieces instead of listing combinations.
- Changing a loop's condition or the approach itself gives more than any fine-tuning: look for divisors only up to the root, and find all the primes at once with a sieve.
- Binary search throws away half of the options at each step; keep the invariant of the bounds and move them past the number you have tested.
- A fixed `Random` seed makes a "random" program repeatable, and input should always be checked before it is trusted.

In the sieve we already borrowed a tool from the future, the array. The next chapter repays the debt: we will work out how to store many values under one name.
