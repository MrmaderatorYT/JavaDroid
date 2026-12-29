# Bitwise operators and shifts

Imagine a panel with 32 switches in a row. Each is either on or off. Someone flicks a few of them and says, "This is the number 42." That is exactly what an `int` looks like to a processor: a row of bits, and "forty-two" is just one way of reading them.

Ordinary arithmetic works on the whole row at once. Bitwise operators let you reach the individual switches. What is that good for in a language that has collections and strings? It is how the colours on your phone's screen are packed, and file permissions, and the headers of network packets. It is how `HashMap` picks where to put a key. In the previous chapter we already took a `double` apart into its fields using `>>>` and `&`, taking it on trust that this works. Now it is time to understand it.

## How to see the bits

The method `Integer.toBinaryString` shows a number in binary but swallows the leading zeros. For positive numbers that is confusing, because you do not see all 32 positions. Literals with the `0b` prefix let you write bits straight into the code, and underscores split them into groups.

```java run
System.out.println(Integer.toBinaryString(42));
System.out.println(0b0010_1010);
System.out.println(Integer.toBinaryString(-1));
System.out.println(Integer.toBinaryString(-42));
System.out.println(Integer.toHexString(-42));
```
```output
101010
42
11111111111111111111111111111111
11111111111111111111111111010110
ffffffd6
```

Negative numbers, as a reminder, are stored in two's complement: all the bits are flipped, plus one. Their highest bit, number thirty-one, is always 1. Hexadecimal notation is handy because one of its digits is exactly four bits: `d` is `1101` and `6` is `0110`. Experienced people read the bits straight from it.

## Four logical operators

You know the operators `&`, `|` and `^` from logic. Applied to numbers, they carry out the same logic **for each pair of bits separately**, treating 1 as true and 0 as false. Thirty-two independent operations in one processor instruction.

```text
   1100  (12)       1100  (12)       1100  (12)
 & 1010  (10)     | 1010  (10)     ^ 1010  (10)
   ────             ────             ────
   1000  (8)        1110  (14)       0110  (6)

 1 if             1 if at          1 if the bits
 both are 1       least one is 1   differ
```

```java run
int a = 0b1100;
int b = 0b1010;
System.out.println(Integer.toBinaryString(a & b));
System.out.println(Integer.toBinaryString(a | b));
System.out.println(Integer.toBinaryString(a ^ b));
System.out.println(~a);
System.out.println(Integer.toBinaryString(~a));
```
```output
1000
1110
110
-13
11111111111111111111111111110011
```

In the third line the leading zero has disappeared: `110` is `0110`. The fourth operator, `~` (the tilde), has one operand and flips every bit. Why is `~12` equal to −13? Recall how a negative number is formed: `-x` is `~x + 1`. It follows that `~x` equals `-x - 1`. The rule works for any integer.

It helps to think of each operator as an action performed by its *second* operand, which is called a **mask**:

| Action | Where the mask has 1 | Where the mask has 0 |
|---|---|---|
| `x & mask` | the bit stays | the bit becomes 0 |
| `x \| mask` | the bit becomes 1 | the bit stays |
| `x ^ mask` | the bit is flipped | the bit stays |

So `&` cuts out, `|` switches on and `^` toggles. All the craft of the next lesson grows out of this table.

> [!WARNING]
> `&`, `|` and `^` have lower precedence than `==`. This is a legacy of C, and even its author, Dennis Ritchie, admitted it was a poor choice. The expression `x & 4 == 0` reads as `x & (4 == 0)` and does not compile in Java, because an `int` and a `boolean` do not mix. Write `(x & 4) == 0`.

### The wonders of XOR

Exclusive or has properties that make it a favourite of cryptographers and puzzle setters:

- `x ^ 0` equals `x`: a zero mask flips nothing;
- `x ^ x` equals 0: identical bits cancel out;
- the order does not matter: you can rearrange `a ^ b ^ c` however you like;
- and from this follows the main one: `x ^ k ^ k` equals `x`. Applying it twice puts everything back.

```java run
int secret = 2024;
int key = 777;
int hidden = secret ^ key;
System.out.println(hidden);
System.out.println(hidden ^ key);

// Every number has a pair except one. Which one?
System.out.println(17 ^ 4 ^ 9 ^ 4 ^ 17);
```
```output
1249
2024
9
```

In the last line the pairs of 4 and 17 cancelled each other out, even though they were not side by side, and only the lonely 9 survived. No extra memory and no searching.

> [!NOTE]
> You may have come across "swapping two variables without a third": `a ^= b; b ^= a; a ^= b;`. It works, but there is nothing to gain: the processor swaps through registers anyway, and your reader will be stuck for a minute. Leave it for quizzes.

:::quiz
What is the value of `~(-1)`?
- [ ] 1
- [x] 0
- [ ] -2
- [ ] `Integer.MAX_VALUE`
! The number −1 consists entirely of ones, so after flipping only zeros are left. The formula `-x - 1` says the same: 1 − 1 = 0.
:::

## Shifts: pushing the whole row

A shift moves all the bits by a given number of positions. Those that fall off the edge disappear, and the vacated places have to be filled with something. With what is precisely the difference between the three shift operators.

### Left: `<<`

Zeros come in from the right. Each step to the left doubles the weight of every bit, so `x << n` multiplies by 2ⁿ. In decimal we do the same when we add a zero at the end to multiply by 10.

```text
  5        0000 0101
  5 << 1   0000 1010   = 10
  5 << 3   0010 1000   = 40
```

The multiplication can overflow, and then the high bits are silently lost: `1 << 31` is already the negative `Integer.MIN_VALUE`.

### Right: `>>` and `>>>`

This is where it gets interesting. Shifting right vacates places *on the left*, and that is where the sign lives. Fill them with zeros and a negative number suddenly becomes a huge positive one. That is why there are two operators:

- `>>` is the **arithmetic** shift: copies of the sign bit come in from the left. The sign is kept, and the result resembles division by 2ⁿ.
- `>>>` is the **logical** shift: always zeros from the left. The number is treated as a bare set of bits.

```text
 -20          1111 … 1110 1100
 -20 >> 2     1111 … 1111 1011    ones on the left: -5
 -20 >>> 2    0011 … 1111 1011    zeros: 1073741819
```

```java run
System.out.println(5 << 3);
System.out.println(-20 >> 2);
System.out.println(-20 >>> 2);
System.out.println(20 >> 2);
System.out.println(20 >>> 2);
System.out.println(-1 >>> 28);
```
```output
40
-5
1073741819
5
5
15
```

For non-negative numbers the two shifts are identical, since the sign bit is zero anyway. The last line deserves a closer look: −1 is 32 ones. We pushed 28 of them out, zeros came in from the left, and four ones remained, `1111`, which is 15. A handy way to get a mask with as many ones as you need.

C, by the way, has only one operator, and leaves it to the compiler whether it is arithmetic for negative numbers. Java introduced a separate `>>>` because it has no unsigned `int`, and without a second operator a logical shift would have to be simulated.

> [!DEEP]
> `>>` is not quite the same as division. For odd negative numbers they part ways: `-7 / 2` gives −3, because division drops the fraction towards zero, while `-7 >> 1` gives −4, because a shift rounds down. In other words, `x >> n` is `Math.floorDiv(x, 1 << n)` (for `n` up to 30). And do not replace division with shifts for the sake of speed: the JIT compiler does that itself, and adds the correction needed for negative numbers too.

### Shifting by 32 does nothing

What is `1 << 32`? Logic suggests zero: the one has fallen off the edge. Let us check.

```java run
System.out.println(1 << 31);
System.out.println(1 << 32);
System.out.println(1 << 33);
System.out.println(1L << 32);
System.out.println(1 << -1);
```
```output
-2147483648
1
2
4294967296
-2147483648
```

Java takes the shift distance **modulo the width of the type**. For an `int` only the five lowest bits of the distance count (values from 0 to 31), for a `long` six (from 0 to 63). So 32 turns into 0, 33 into 1, and −1, whose bits are all ones, into 31. The shift instructions of many processors behave this way, and the specification fixed that behaviour so that the result would be the same everywhere.

Hence a classic mistake: `1 << 40` in an expression meant for a `long`. Both operands are `int`, so first you get `1 << 8`, that is 256, and only then is that 256 widened to `long`. You have to start from a long one: `1L << 40`.

:::quiz
Why does `long mask = 1 << 35;` give 8?
- [ ] The high bits of the `long` were lost in the assignment
- [ ] `<<` for a `long` takes the distance modulo 32
- [x] The one is an `int`, so the distance 35 is taken modulo 32, and the result is `1 << 3`
- [ ] The result overflowed and became random
! The type of the variable on the left has no influence on the computation. An `int` is being shifted, 35 % 32 = 3, 2³ = 8, and only then is the result widened to `long`. With `1L << 35` you would get 34,359,738,368.
:::

## Bytes with a sign: where the extra ones come from

Read bytes from a file or from the network, and sooner or later you will run into this. A byte with the value 200 (`1100 1000`) looks like −56 in Java, because `byte` is signed. Worse, before any bitwise operation a `byte` is widened to `int`, and widening preserves the sign, meaning that the upper 24 bits are filled with copies of the sign bit:

```text
byte   (byte) 200                          1100 1000
int    after widening    1111…1111 1111…   1100 1000   = -56
mask   0xFF              0000…0000 0000…   1111 1111
&      result            0000…0000 0000…   1100 1000   = 200
```

The cure has become an idiom: `b & 0xFF`. A mask of eight ones keeps only the lowest byte and wipes out the uninvited ones. See what happens when you glue a number together from two bytes and forget about it:

```java run
byte high = 0x12;
byte low = (byte) 0xC8;             // 200, as a byte it is -56

int wrong = high << 8 | low;
int right = high << 8 | (low & 0xFF);

System.out.println(low + " " + (low & 0xFF));
System.out.println(Integer.toHexString(wrong));
System.out.println(Integer.toHexString(right));
```
```output
-56 200
ffffffc8
12c8
```

In `wrong`, twenty-four extra ones wiped out the high byte. The treachery is that with `low` below 128 everything would have worked, so on plain English text the program would pass its tests. Cyrillic in UTF-8 consists of bytes above 127, as do accented letters and emoji, and those are where such a bug crawls out.

The second wave of the same trouble is the `>>>` shift on a byte. You would think it fills with zeros, but the byte has already managed to become an `int` with ones in front:

```java run
byte b = (byte) 0b1000_0000;
System.out.println(Integer.toBinaryString(b >>> 4));
System.out.println(Integer.toBinaryString((b & 0xFF) >>> 4));

byte c = (byte) 0x80;
c >>>= 4;
System.out.println(c);
```
```output
1111111111111111111111111000
1000
-8
```

The last example is especially sly: `>>>=` widened the byte to `int`, shifted it, and silently cut it back down. What got cut off were precisely the zeros that had come in from the left, so the result is the same as from `>>`. Mask before shifting, and there is no problem.

> [!TIP]
> The method `Byte.toUnsignedInt(b)` does the same as `b & 0xFF` but calls things by their names. In new code it reads better; in other people's code you will see the mask more often. Both are worth knowing.

:::quiz
An array of bytes has arrived from the network. Which expression extracts the upper four bits of the byte `b` as a number from 0 to 15, whatever the value of `b`?
- [ ] `b >> 4`
- [ ] `b >>> 4`
- [x] `(b >> 4) & 0xF`
- [ ] `b & 0xF0`
! After the shift the high bits may be ones left by sign extension, but the mask `0xF` keeps only the four we need, so the kind of shift no longer matters. The first two options are wrong for negative `b`. The last keeps the right bits but does not move them: you get 0 to 240.
:::

:::exercise Binary form in all 8 bits
`Integer.toBinaryString(5)` prints `101`, but when working with bytes you want to see `00000101`. Write a method `bits` that returns a string of exactly 8 digits for any `byte`.

Without loops it goes like this: take the unsigned value of the byte, switch on a ninth bit in it (so that the leading zeros do not disappear), convert to a string, and drop the first character with the method `substring(1)`.

@hint The unsigned value is `b & 0xFF`.
@hint The ninth bit is number 8, counting from zero: that is `1 << 8`, or `0x100`.
@hint `"100000101".substring(1)` gives `"00000101"`.

```java starter
public class Main {
    static String bits(byte b) {
        return Integer.toBinaryString(b);   // TODO
    }

    public static void main(String[] args) {
        System.out.println(bits((byte) 5));
        System.out.println(bits((byte) 0));
        System.out.println(bits((byte) -1));
        System.out.println(bits((byte) 200));
    }
}
```
```java solution
public class Main {
    static String bits(byte b) {
        int marked = (b & 0xFF) | (1 << 8);
        return Integer.toBinaryString(marked).substring(1);
    }

    public static void main(String[] args) {
        System.out.println(bits((byte) 5));
        System.out.println(bits((byte) 0));
        System.out.println(bits((byte) -1));
        System.out.println(bits((byte) 200));
    }
}
```
```output
00000101
00000000
11111111
11001000
```
:::

## Summary

- `&` cuts bits out by a mask, `|` switches them on, `^` toggles them, `~` flips them all, and `~x == -x - 1`.
- `<<` multiplies by a power of two; `>>` keeps the sign; `>>>` always fills with zeros.
- The shift distance is taken modulo 32 for `int` and 64 for `long`, so large shifts need `1L`.
- Before an operation a `byte` is widened to `int` together with its sign: write `b & 0xFF`.
- Bitwise operators have lower precedence than comparisons, so `(x & mask) != 0` always gets parentheses.

The tools are assembled. In the next lesson we will build useful things out of them: flags, colours, and tricks used by the authors of the standard library itself.
