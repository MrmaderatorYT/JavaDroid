# Integers: two's complement and overflow

Every university has a trick question: find the average of two numbers. Here is some code in which there is nothing to find fault with:

```java run
int low = 2_000_000_000;
int high = 2_100_000_000;
int middle = (low + high) / 2;
System.out.println(middle);
```
```output
-97483648
```

The average of two positive numbers came out negative. The program did not crash and did not warn us; it just quietly lied. The line `(low + high) / 2` was not invented for a textbook: in exactly this form it sat for about nine years in the binary search of the Java standard library, until in 2006 it broke somebody's program that was searching a very large array.

To understand where the minus comes from, we need to look at how a number lies in its bits.

## Binary in a minute

In ordinary notation, each position in 305 is worth ten times as much as its neighbour on the right: 3·100 + 0·10 + 5·1. In binary a position is worth *twice* as much, and there are only two digits, 0 and 1. Each such digit is a **bit**.

```text
position  128  64  32  16   8   4   2   1
bit         0   0   1   0   1   1   0   1
              32 + 8 + 4 + 1 = 45
```

Eight bits form a **byte** and give 2⁸ = 256 different combinations. Every additional bit doubles their number.

## Four sizes

There are four integer types, and they differ only in the number of bits:

| Type | Bits | From | To |
|---|---|---|---|
| `byte` | 8 | −128 | 127 |
| `short` | 16 | −32,768 | 32,767 |
| `int` | 32 | −2,147,483,648 | 2,147,483,647 |
| `long` | 64 | ≈ −9.2 · 10¹⁸ | ≈ 9.2 · 10¹⁸ |

There is no need to memorise the limits; they are in the constants `Integer.MAX_VALUE`, `Long.MIN_VALUE` and so on. It is better to remember the magnitude: an `int` goes to about two billion, fewer than there are people on Earth. A `long` is enough to count milliseconds for almost three hundred million years.

Take `int` by default, and `long` for money in pennies, time, file sizes and identifiers. `byte` and `short` are needed mostly in large arrays, where every byte counts.

There is something odd in the table: there is one more negative number than there are positive ones. −128 exists and +128 does not. The reason lies in how a minus is written down.

## How to write a minus

Memory holds only zeros and ones; there is no separate "−" sign. Let us try to invent a notation ourselves, using four bits so that everything fits in the palm of a hand.

### A naive attempt: one bit for the sign

Let the first bit be the sign: 0 is plus, 1 is minus. The other three are the number itself. Then `0011` is 3 and `1011` is −3. Clear enough, but two problems crawl out. There are now two zeros, `0000` and `1000`, "plus zero" and "minus zero", and a separate check is needed to treat them as equal. Worse, ordinary column addition breaks: `0011 + 1011` should give zero but gives `1110`, that is, −6. The processor would need a separate circuit for subtraction and a heap of conditions.

### The odometer

Think of the mileage counter in an old car. It shows 0000, you wind it back by one, and up comes 9999. For the counter that *is* "minus one": add one and you have 0000 again. And 9998 behaves like minus two.

Let us do the same with bits. One step back from `0000` gives `1111`, so let `1111` mean −1. Check by adding: `1111 + 0001 = 10000`. The fifth bit does not fit and disappears, leaving `0000`. Minus one plus one equals zero, and the processor knew nothing about signs!

```text
 bits   0000 0001 0010 ... 0111 │ 1000 1001 ... 1110 1111
 number   0    1    2  ...   7  │  -8   -7  ...  -2   -1
                                ▲
                    the gap between 7 and -8

 step right = add 1
 after 1111 comes 0000 again: the tape closes into a loop
```

This scheme is called **two's complement**, and all modern processors use it. The half of the tape where the highest bit is 0 went to zero and the positive numbers, the other half to the negative ones. Zero took a place in the "positive" half, so there is one positive number fewer. That is the whole mystery of −128.

### Two useful formulas

There are two ways to read a negative number without drawing the tape.

**The highest bit is worth a minus.** In a `byte` the positions are worth −128, 64, 32, 16, 8, 4, 2, 1. So `11111011` = −128 + 64 + 32 + 16 + 8 + 2 + 1 = −5.

**To change the sign, flip all the bits and add 1.** Five is `00000101`. Flip: `11111010`. Add one: `11111011`. The same answer.

Why does the second one work? A number plus its flipped twin always gives all ones, and that is −1. So `x + ~x = -1`, hence `-x = ~x + 1`. In Java the `~` sign is precisely what flips the bits.

```java run
public class Main {
    static String bits(int value) {
        String all = Integer.toBinaryString(value & 0xFF);
        return "00000000".substring(all.length()) + all;
    }

    public static void main(String[] args) {
        System.out.println(" 5 = " + bits(5));
        System.out.println("~5 = " + bits(~5));
        System.out.println("-5 = " + bits(-5));
        System.out.println("~5 + 1 = " + (~5 + 1));
        System.out.println("-1 = " + bits(-1));
    }
}
```
```output
 5 = 00000101
~5 = 11111010
-5 = 11111011
~5 + 1 = -5
-1 = 11111111
```

The method `bits` keeps the lower eight bits of a number and adds zeros in front. How it is built does not matter now; we will get to `&` and `~` in the chapter on operators.

:::quiz
Which `byte` value is written with the bits `10000001`?
- [ ] −1
- [ ] 129
- [ ] −126
- [x] −127
! The highest bit is worth −128, the lowest +1, together −127. The answer −1 would come out of the "separate sign bit" scheme, but Java does not use it: minus one here is `11111111`. And the same bits would give 129 if read without a sign, but a `byte` in Java is always signed.
:::

## Overflow

The tape explains the negative average too. We go up from zero: 5, 6, 7... and the next step from `0111` leads to `1000`, which is −8. The number has "jumped" to the opposite edge. The same happens to an `int` around two billion:

```java run
int max = Integer.MAX_VALUE;
System.out.println(max);
System.out.println(max + 1);
System.out.println(max + 1 == Integer.MIN_VALUE);

long day = 24 * 60 * 60 * 1000;
long month = 30 * 24 * 60 * 60 * 1000;
System.out.println("Day:   " + day + " ms");
System.out.println("Month: " + month + " ms");
```
```output
2147483647
-2147483648
true
Day:   86400000 ms
Month: -1702967296 ms
```

The last line catches almost everyone. The variable is a `long`, there is plenty of room! But Java first evaluates the right-hand side, and everything there is an `int`. They are multiplied as `int`, overflow, and the already spoiled result is widened to `long`. The type of the variable on the left has no influence on the calculation. One letter cures it: `30L * 24 * 60 * 60 * 1000`. The first multiplication becomes a long one, and so do all the rest.

Why does Java keep quiet? Integer arithmetic is performed billions of times a second, and checking every addition would cost speed. Besides, sometimes the jump is wanted: hash functions and random number generators are built on it. So the language chose defined behaviour (always "round the loop") and left the check to you:

```java run jvm throws
int subscribers = Integer.MAX_VALUE;
System.out.println("Before: " + subscribers);
subscribers = Math.addExact(subscribers, 1);
System.out.println("After: " + subscribers);
```
```output
Before: 2147483647
Exception in thread "main" java.lang.ArithmeticException: integer overflow
    at java.base/java.lang.Math.addExact(Math.java)
    at SnippetRunner.main(SnippetRunner.java:19)
```

`Math.addExact`, `subtractExact` and `multiplyExact` do the same as the operators, but on overflow they throw an exception. For money and counters, where a mistake is expensive, use them. An honest crash is better than a quiet morning discovery that "the customer has minus two billion in the account".

### Let us mend the average

The sum `low + high` does not fit, although the average itself always will. So we should not calculate the sum. When both limits are non-negative, the distance between them always fits into an `int`, so we take half of it and add it to the lower one:

```java run
int low = 2_000_000_000;
int high = 2_100_000_000;
System.out.println(low + (high - low) / 2);
System.out.println((low + high) >>> 1);
```
```output
2050000000
2050000000
```

The second way is craftier, and it is how the library was fixed. The sum does overflow there, but not a single bit is lost: two non-negative `int`s always add up to something that fits into 32 bits *without a sign*. And `>>>` divides by two while treating the number as unsigned. Both ways are meant for non-negative numbers.

> [!WARNING]
> `Math.abs` has a hole too. `Math.abs(Integer.MIN_VALUE)` returns `-2147483648`, a negative number: it has no positive twin. Because of this, `Math.abs(hash) % size` can give a negative array index for one single value of `hash` out of four billion. The safe replacement is `Math.floorMod(hash, size)`, more on which below. For the same reason `Integer.MIN_VALUE / -1` overflows, the only case in which division manages to.

:::quiz
`int a = 100_000; long b = a * a;` What ends up in `b`?
- [ ] 10,000,000,000
- [x] Another number: the product was calculated as an `int`, and it overflowed
- [ ] Nothing, the compiler refuses
- [ ] Nothing, the program dies with an `ArithmeticException`
! Both factors are `int`, so the multiplication is an `int` one too, and 10¹⁰ does not fit: the result is 1,410,065,408. Widening to `long` comes one step too late. The compiler does not object, because assigning an `int` to a `long` is legal, and the ordinary `*` throws no exceptions for integers. The right way: `(long) a * a`.
:::

## How to write numbers in code

A number written in code is called a **literal**. The same value can be presented in different ways:

```java run
int million = 1_000_000;
int hex = 0xFF;
int binary = 0b1010_0101;
int octal = 010;
long big = 3_000_000_000L;

System.out.println(million + " " + hex + " " + binary);
System.out.println(octal);
System.out.println(big);
```
```output
1000000 255 165
8
3000000000
```

- The compiler ignores underscores between digits; they are for the eyes.
- `0x` is hexadecimal: after 9 come the letters A–F. One such digit corresponds to exactly four bits, which makes it handy for writing colours and masks.
- `0b` is binary.
- `L` makes the literal a `long`. Without it `3_000_000_000` does not compile: `integer number too large`. A small `l` is allowed too, but you cannot tell it from a one.

> [!NOTE]
> A leading zero switches on *octal*: `010` is 8. It is a legacy of C that does more harm than good. Do not align numbers with zeros by writing `007` next to `042`: the second equals 34.

## Division and remainder

Integer division drops the fractional part: `7 / 2` is 3. And which way is `-7 / 2` rounded? Towards zero, so −3, not −4. The remainder is tied to division by the identity `a == (a / b) * b + a % b`, and it follows that the remainder takes the sign of the *dividend*:

```java run
System.out.println(7 / 2 + "  " + 7 % 2);
System.out.println(-7 / 2 + " " + -7 % 2);
System.out.println(Math.floorDiv(-7, 2) + " " + Math.floorMod(-7, 2));

int hour = 2;
System.out.println("5 hours ago: " + (hour - 5) % 24);
System.out.println("5 hours ago: " + Math.floorMod(hour - 5, 24));
```
```output
3  1
-3 -1
-4 1
5 hours ago: -3
5 hours ago: 21
```

Five hours before two in the morning is 21:00, not "minus three o'clock". When you move in a circle (hours, days of the week, array cells), `floorMod` is what you need: for a positive divisor it always gives a non-negative result. For the same reason the oddness check `n % 2 == 1` fails for negative numbers; write `n % 2 != 0`.

Dividing an integer by zero throws an `ArithmeticException`. Fractions behave differently, as the next lessons show.

## When you do not need a minus

Colours, checksums and network addresses take up all 32 bits and are never negative. Java has no separate unsigned `int` (the only unsigned numeric type is `char`, more about it later). However, thanks to two's complement, addition, subtraction and multiplication are *identical to the bit* under both interpretations. Only printing, comparison and division differ, and there are special methods for them: `toUnsignedString`, `compareUnsigned`, `divideUnsigned`, `remainderUnsigned`.

```java run
int color = 0xFFEE8800;
System.out.println(color);
System.out.println(Integer.toUnsignedString(color));
System.out.println(Integer.toHexString(color));
System.out.println(Integer.compareUnsigned(color, 1) > 0);

byte raw = (byte) 200;
System.out.println(raw + " -> " + (raw & 0xFF));
```
```output
-1144832
4293822464
ffee8800
true
-56 -> 200
```

The last line will come in handy as soon as you start reading files or the network: bytes there are unsigned, while a `byte` in Java has a sign. The expression `raw & 0xFF` gives back a number from 0 to 255.

:::exercise A counter with a safety catch
A video had `views` views, and `added` new ones are being added. Complete the method `add`, which returns a string:

- if the sum fits into an `int`, the sum itself, for example `150`;
- if not, the text `Needs long: ` and the correct sum.

No exceptions are needed. Both numbers are non-negative.

@hint Calculate the sum as a `long`: at least one operand has to become long *before* the addition.
@hint `(long) views + added` converts the first operand, and the second will follow by itself.
@hint All that is left is to compare with `Integer.MAX_VALUE`.

```java starter
public class Main {
    static String add(int views, int added) {
        int sum = views + added; // TODO: this may overflow
        return "" + sum;
    }

    public static void main(String[] args) {
        System.out.println(add(100, 50));
        System.out.println(add(2_147_483_647, 0));
        System.out.println(add(2_147_483_647, 1));
        System.out.println(add(2_000_000_000, 2_000_000_000));
    }
}
```
```java solution
public class Main {
    static String add(int views, int added) {
        long sum = (long) views + added;
        if (sum > Integer.MAX_VALUE) {
            return "Needs long: " + sum;
        }
        return "" + sum;
    }

    public static void main(String[] args) {
        System.out.println(add(100, 50));
        System.out.println(add(2_147_483_647, 0));
        System.out.println(add(2_147_483_647, 1));
        System.out.println(add(2_000_000_000, 2_000_000_000));
    }
}
```
```output
150
2147483647
Needs long: 2147483648
Needs long: 4000000000
```
:::

## Summary

- N bits give 2ᴺ combinations. In two's complement the highest position is worth a minus, so the range is from −2ᴺ⁻¹ to 2ᴺ⁻¹ − 1.
- Two's complement was chosen because it has a single zero, and adding negative numbers is no different from ordinary addition.
- Overflow is silent and goes round the loop. The type of the variable on the left will not prevent it: `long` has to appear in the expression itself.
- `Math.addExact` and its relatives turn a quiet mistake into a loud one.
- `/` rounds towards zero, `%` takes the sign of the dividend. For moving in a circle there is `Math.floorMod`.

Integers are exact as long as they fit. Fractional numbers are not always exact even when they do fit, and the next lesson shows why, bit by bit.
