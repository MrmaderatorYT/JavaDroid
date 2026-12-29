# IEEE 754, part 1: how a fraction lives in 64 bits

Open a console in almost any programming language, add 0.1 and 0.2, and you get a number you did not expect:

```java run
System.out.println(0.1 + 0.2);
System.out.println(0.1 + 0.2 == 0.3);
```
```output
0.30000000000000004
false
```

A beginner's first thought is "I found a bug in Java". Python, JavaScript, Ruby and Kotlin show exactly the same, because the language is not to blame. They all store fractions according to one standard, **IEEE 754**, and behave precisely as it prescribes. In this lesson we take a fractional number apart down to the last bit and see *why* 0.1 does not fit into a computer. The next lesson covers what that means for your programs.

## The problem: infinity in finite memory

Whole numbers are easy: an `int` has 32 bits, so 2³² different values, and each stands for exactly one integer. Fractions do not work that way. There are infinitely many numbers between 0 and 1 alone, and we have a finite number of bits. Whatever we do, most fractions have to be **rounded** to the nearest one we know how to write down.

The only question is *which* numbers we can write down exactly. The simplest idea is a **fixed point**: agree that the last 16 bits, say, are the fractional part. Then neighbouring numbers are always the same step apart, 1/65536. That is decent for money and a disaster for science: the mass of an electron (about 10⁻³⁰ kg) turns into zero, and the distance to a galaxy does not fit at all.

Engineers and astronomers found the way out long ago. They do not write 0.00000000000000000000000000000091 kg, they write 9.1 · 10⁻³¹: the **significant digits** separately, the **exponent** separately. The point "floats" to wherever the exponent says, hence the name *floating point*. IEEE 754 does the same thing, only in binary.

> [!NOTE]
> Before 1985 every manufacturer did fractions its own way, and the same program gave different answers on two machines. The standard, on which the mathematician William Kahan worked, put an end to that. The work earned Kahan the Turing Award, and today practically every processor in the world follows the standard, now in its 2019 edition, including the one in your phone.

## Three fields of one number

A `double` is 64 bits split into three parts:

```text
 63  62        52 51                                 0
┌───┬────────────┬────────────────────────────────────┐
│ S │  exponent  │            significand             │
│ 1 │  11 bits   │              52 bits               │
└───┴────────────┴────────────────────────────────────┘
```

- **Sign** (S): 0 means positive, 1 means negative.
- **Exponent**: which power of two to multiply by.
- **Significand** (also called fraction or mantissa): the significant digits of the number, in binary.

Together they form this formula:

```text
value = (-1)^S × 1.significand × 2^(exponent - 1023)
```

Two things in it look odd: where the one before the point comes from, and why we subtract 1023. Let us sort out both.

### The hidden one

In decimal scientific notation there is one non-zero digit before the point: 9.1 · 10⁻³¹, not 0.91 · 10⁻³⁰. In binary there is only one non-zero digit, and it is one! So the digit before the point is *always* 1, and there is no need to store it: remembering that it is there is enough. That is how 52 stored bits give 53 bits of precision. One bit for free.

### The exponent bias

The exponent can be negative (for small numbers) and positive (for large ones). Instead of a separate sign, the standard stores it **with a bias**: 1023 is added to the real value. Exponent 0 is stored as 1023, exponent 2 as 1025, exponent −4 as 1019.

Why the trick? It lets you compare positive fractions *as if they were plain integers*: the exponent sits in the higher bits, so a larger number has a larger bit pattern. That made life much simpler for processors.

## Taking a number apart by hand

Let us take 6.5 and write it as a `double` on paper.

1. Convert to binary: 6 is `110` and 0.5 is `0.1`. Together, `110.1`.
2. Normalise, that is, move the point so that a single one is left before it: `1.101 × 2²`.
3. The sign is positive: S = 0.
4. The exponent: 2 + 1023 = 1025, which is `10000000001` in binary.
5. The significand: the digits after the point, `101`, padded with zeros to 52 bits.

Now let us check ourselves. `Double.doubleToLongBits` returns the same 64 bits as a `long`, and from a `long` the fields are easy to extract with shifts and masks:

```java run
double x = 6.5;
long bits = Double.doubleToLongBits(x);

long sign = bits >>> 63;
long exponent = (bits >>> 52) & 0x7FF;        // 11 ones
long significand = bits & 0xFFFFFFFFFFFFFL;   // 52 ones

System.out.println("sign        = " + sign);
System.out.println("exponent    = " + exponent + " - 1023 = " + (exponent - 1023));
System.out.println("significand = " + Long.toBinaryString(significand));
System.out.println("in hex      = " + Double.toHexString(x));
```
```output
sign        = 0
exponent    = 1025 - 1023 = 2
significand = 1010000000000000000000000000000000000000000000000000
in hex      = 0x1.ap2
```

It matches the paper. The last line is worth remembering too: `Double.toHexString` shows a number **with no rounding at all**. `0x1.ap2` reads as "1.a in hexadecimal, times 2²", and hexadecimal `a` is exactly `1010`.

We will cover `>>>` and `&` in detail in the chapter on operators. For now it is enough to know that the first shifts bits to the right and the second keeps only the ones we need.

## Why 0.1 does not fit

6.5 fitted perfectly. Let us try writing 0.1 the same way. To convert a fraction to binary, you multiply it by 2 and take away the whole part each time:

```text
0.1 × 2 = 0.2  → 0
0.2 × 2 = 0.4  → 0
0.4 × 2 = 0.8  → 0
0.8 × 2 = 1.6  → 1
0.6 × 2 = 1.2  → 1
0.2 × 2 = 0.4  → 0   ← we have been here before!
...
```

We are back at 0.2, and from here it goes round in circles. So in binary 0.1 is an infinite repeating fraction, `0.0(0011)`: the group `0011` repeats forever. That looks unfamiliar, yet you know the same effect from school: 1/3 = 0.3333… cannot be written to the end in decimal either.

The rule is simple. A fraction is finite only if its denominator (in lowest terms) divides some power of the base. Base 10 is 2 · 5, so halves, fifths and tenths are finite in decimal. Base 2 contains only a two, so only halves, quarters, eighths and the like are exact. And 0.1 = 1/10, where the five in the denominator spoils everything.

As there is room for only 52 bits, the tail is cut off and rounded. To see what was *really* stored, use `BigDecimal`: it shows the exact value of a `double` with no embellishment.

```java run
System.out.println(new BigDecimal(0.1));
System.out.println(new BigDecimal(0.5));
System.out.println(new BigDecimal(0.3));
System.out.println(new BigDecimal(0.1 + 0.2));
```
```output
0.1000000000000000055511151231257827021181583404541015625
0.5
0.299999999999999988897769753748434595763683319091796875
0.3000000000000000444089209850062616169452667236328125
```

There is the whole mystery. The stored 0.1 is slightly *larger* than the real one, 0.2 is slightly larger too, and 0.3 is slightly *smaller*. Add the two excesses and you land on the other side of 0.3, so `==` honestly says `false`.

> [!DEEP]
> Then why does `println(0.1)` print just `0.1`? Because Java prints not the exact value but the **shortest decimal that uniquely identifies this double** among its neighbours. For 0.1 one digit is enough. The result of 0.1 + 0.2 is a *different* double, not the one closest to 0.3, so all 17 digits are needed to tell them apart. Before Java 19 the algorithm sometimes produced extra digits; now the result really is the shortest.

:::quiz
Which of these numbers does a `double` store exactly?
- [ ] 0.2
- [x] 0.375
- [ ] 0.7
- [ ] 1.1
! 0.375 = 3/8, and 8 is a power of two, so in binary it is the finite fraction `0.011`. The others have a five in the denominator: 1/5, 7/10, 11/10.
:::

## The distance between neighbours

An integer is always one step from the next. What about `double`? The significand has a fixed number of digits, so the step depends on the exponent: the larger the number, the farther the next one. This distance is called an **ulp**, a *unit in the last place*.

```java run
System.out.println(Math.ulp(1.0));
System.out.println(Math.ulp(1000.0));
System.out.println(Math.ulp(1e16));
System.out.println(1e16 + 1);
System.out.println(Math.nextUp(1.0));
```
```output
2.220446049250313E-16
1.1368683772161603E-13
2.0
1.0E16
1.0000000000000002
```

Look at the fourth line. Around 10¹⁶ neighbouring doubles are 2 apart, so the added one simply vanished: the number 10¹⁶ + 1 does not exist in this format. Picture a ruler whose marks get sparser the farther you go:

```text
0   1   2       4               8                              16
├┼┼┼┼┼┼┼┼─┼─┼─┼─┼───┼───┼───┼───┼───────┼───────┼───────┼───────┤
```

Every stretch from 2ⁿ to 2ⁿ⁺¹ has the same number of marks (2⁵² of them), and each stretch is twice as long as the one before. Relative precision stays constant, roughly 15–17 decimal digits. Absolute precision does not.

## Special exponent values

11 bits of exponent give values from 0 to 2047. Ordinary numbers got only 1 to 2046; the standard kept the two extremes for special purposes:

| Exponent | Significand | What it is |
|---|---|---|
| 1 … 2046 | anything | an ordinary (normal) number |
| 0 | 0 | zero: `0.0` or `-0.0`, depending on the sign |
| 0 | not 0 | a subnormal number, very close to zero |
| 2047 | 0 | infinity: `Infinity` or `-Infinity` |
| 2047 | not 0 | `NaN`, "not a number" |

Let us make sure the table tells the truth and build infinity from bits by hand:

```java run
long infinityBits = 0x7FFL << 52;          // exponent 2047, significand 0
System.out.println(Double.longBitsToDouble(infinityBits));
System.out.println(Double.longBitsToDouble(infinityBits | 1));
System.out.println(Double.longBitsToDouble(1L << 63));
System.out.println(Double.MAX_VALUE);
System.out.println(Double.MIN_NORMAL);
System.out.println(Double.MIN_VALUE);
```
```output
Infinity
NaN
-0.0
1.7976931348623157E308
2.2250738585072014E-308
4.9E-324
```

> [!WARNING]
> `Double.MIN_VALUE` is not the smallest number, it is the smallest *positive* one. With `int` it is different: `Integer.MIN_VALUE` is negative. When you look for the maximum in an array of fractions, start from `Double.NEGATIVE_INFINITY`, not from `Double.MIN_VALUE`, or negative data will give you a wrong answer.

### What subnormal numbers are for

Without them there would be a chasm between zero and the smallest normal number, 2.2 · 10⁻³⁰⁸. Two different small numbers could have a difference below that limit, and it would become zero. Then the check `if (a != b) c = 1 / (a - b);` would divide by zero anyway! Subnormal numbers give up the hidden one and fill the chasm with even steps of 4.9 · 10⁻³²⁴. Precision gradually drops, but `a != b` guarantees `a - b != 0`. This is called *gradual underflow*.

## And what about float

A `float` is built the same way, only smaller:

| | `float` | `double` |
|---|---|---|
| Total bits | 32 | 64 |
| Exponent | 8, bias 127 | 11, bias 1023 |
| Significand | 23 + hidden | 52 + hidden |
| Decimal digits | about 7 | about 15–17 |
| Largest value | ≈ 3.4 · 10³⁸ | ≈ 1.8 · 10³⁰⁸ |

```java run
float f = 0.1f;
double d = 0.1;
System.out.println(f == d);
System.out.println((double) f);
System.out.println(16_777_216f + 1f);
```
```output
false
0.10000000149011612
1.6777216E7
```

The first comparison is false because 0.1 was rounded twice, to a different number of digits. The third line shows the limit of `float`: past 2²⁴ = 16,777,216 it can no longer tell neighbouring integers apart. A counter of type `float` simply gets stuck at that number. So unless you have a particular reason (graphics, huge arrays, neural networks), use `double`.

:::quiz
Why is `1e16 + 1 == 1e16` equal to `true`?
- [ ] It overflowed and the result became `Infinity`
- [ ] The compiler throws away additions of small numbers
- [x] Neighbouring doubles around 10¹⁶ are 2 apart, so the sum is rounded back
- [ ] The literal `1` is an `int` and cannot be added to a `double`
! The exact sum 10¹⁶ + 1 lies precisely halfway between two neighbouring doubles, and rounding returns it to 10¹⁶. Overflow is still very far away, and an `int` is converted to `double` before the addition.
:::

:::exercise X-ray for a float
The program has to take a `float` apart. A `float` has 1 sign bit, 8 exponent bits (bias 127) and 23 significand bits. Complete `describe` so that it returns a string of the form `sign exponent significand`, where the exponent is the *real* one, without the bias, and the significand is the integer made of the 23 bits.

For `6.5f`, for example, that is `0 2 5242880`.

@hint `Float.floatToIntBits(value)` gives you the bits, and they fit into an `int`.
@hint The exponent starts at bit 23: `(bits >>> 23) & 0xFF`. Do not forget to subtract 127.
@hint A mask of 23 ones is `0x7FFFFF`.

```java starter
public class Main {
    static String describe(float value) {
        int bits = Float.floatToIntBits(value);
        int sign = 0;          // TODO
        int exponent = 0;      // TODO
        int significand = 0;   // TODO
        return sign + " " + exponent + " " + significand;
    }

    public static void main(String[] args) {
        System.out.println(describe(6.5f));
        System.out.println(describe(-1f));
        System.out.println(describe(0.1f));
    }
}
```
```java solution
public class Main {
    static String describe(float value) {
        int bits = Float.floatToIntBits(value);
        int sign = bits >>> 31;
        int exponent = ((bits >>> 23) & 0xFF) - 127;
        int significand = bits & 0x7FFFFF;
        return sign + " " + exponent + " " + significand;
    }

    public static void main(String[] args) {
        System.out.println(describe(6.5f));
        System.out.println(describe(-1f));
        System.out.println(describe(0.1f));
    }
}
```
```output
0 2 5242880
1 0 0
0 -4 5033165
```
:::

## Summary

- A `double` is a sign, an exponent with a bias of 1023 and 52 bits of significand with a hidden one.
- Only fractions whose denominator is a power of two are exact. 0.1 is not one of them.
- The step between neighbours (the ulp) grows with the number: relative precision is constant, absolute precision is not.
- The extreme exponents are taken by zeros, subnormal numbers, infinities and `NaN`.
- `new BigDecimal(x)` shows what is really stored; `println` shows the shortest unambiguous form.

Now you know how a number lies in memory. In part two we look at what happens when such numbers are added, compared and divided by zero, and learn to live with it.
