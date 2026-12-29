# Bit masks, flags and packing

A file in storage may be readable, writable, executable, hidden and pinned. Five yes-or-no questions. The first thing that comes to mind is five `boolean` variables. That works, but try passing them to a method: `open(path, true, false, false, true, false)`. Which of those `false` values forbids writing? And what if there are a million files?

In the previous lesson we learnt that an `int` is 32 independent switches. So let one switch answer one yes-or-no question, and the whole set of permissions will fit into a single number. The idea is over half a century old, and you use it every day without noticing: the permissions in your phone's file system work this way.

## Flags

Let us agree on which bit means what. Each permission gets a constant with exactly one bit switched on. Such numbers are called **flags**, and the best way to write them is as a shifted one, so that the bit number is visible:

```java run
public class Main {
    static final int READ    = 1 << 0;   // 0001
    static final int WRITE   = 1 << 1;   // 0010
    static final int EXECUTE = 1 << 2;   // 0100
    static final int HIDDEN  = 1 << 3;   // 1000

    static void show(String action, int flags) {
        System.out.println(action + ": " + Integer.toBinaryString(flags));
    }

    public static void main(String[] args) {
        int flags = READ | WRITE;
        show("created", flags);

        flags |= HIDDEN;
        show("hidden", flags);

        flags &= ~WRITE;
        show("writing forbidden", flags);

        flags ^= HIDDEN;
        show("hidden toggled", flags);

        boolean canRead = (flags & READ) != 0;
        boolean canWrite = (flags & WRITE) != 0;
        System.out.println(canRead + " " + canWrite);
    }
}
```
```output
created: 11
hidden: 1011
writing forbidden: 1001
hidden toggled: 1
true false
```

All four operations you will ever need for flags are gathered here:

| What to do | How to write it |
|---|---|
| switch on | `flags \|= F` |
| switch off | `flags &= ~F` |
| toggle | `flags ^= F` |
| test | `(flags & F) != 0` |

The least obvious one is switching off. `~WRITE` turns the flag inside out: every bit is 1 except one. Lay such a mask on top with `&`, and all the bits pass through unchanged while the one you want goes out:

```text
 flags     1011
 ~WRITE    1101      (… 1111 1101)
 &         ────
           1001      only WRITE went out
```

You may be tempted simply to subtract: `flags -= WRITE`. If the flag was on, the result is the same. If it was not, the subtraction borrows from the higher bits and corrupts other permissions. The mask is always safe, however many times you apply it. For the same reason, flags are switched on with `|=` and not with `+=`.

### Several flags at once

A mask can contain more than one bit, and then the question "do we have the permissions?" splits in two. `(flags & mask) != 0` means "**at least one** is there", and `(flags & mask) == mask` means "**all** of them are there".

```java run
int READ = 1, WRITE = 2, EXECUTE = 4;
int flags = READ | EXECUTE;
int editor = READ | WRITE;

System.out.println((flags & editor) != 0);
System.out.println((flags & editor) == editor);
```
```output
true
false
```

:::quiz
An action on the flag `F` in `flags`, which was off to begin with, was accidentally performed twice. After which pair of operations will the result differ from that of a single one?
- [ ] `flags |= F; flags |= F;`
- [x] `flags ^= F; flags ^= F;`
- [ ] `flags &= ~F; flags &= ~F;`
! Toggling twice brings back the initial state, because `x ^ F ^ F == x`. Switching on what is on, or off what is off, changes nothing: such operations can safely be repeated, and are called idempotent.
:::

## Where this lives in reality

**File permissions in Linux** (and in Android) are nine bits: three each (`r`, `w`, `x`) for the owner, the group and everyone else. One octal digit is exactly three bits, which is why administrators write `chmod 750`:

```text
         owner    group    others
         r w x    r - x    - - -
         1 1 1    1 0 1    0 0 0
           7        5        0
```

**The TCP header** has a field of flags: `SYN` is 0x02, `ACK` is 0x10. When your phone opens a connection, the server replies with a packet that has both switched on, that is, 0x12.

**A `.class` file** stores modifiers the same way: `public` is 0x0001, `static` is 0x0008, `final` is 0x0010. The modifiers `public static final` in front of a field become a single number, 0x0019.

## Packing: several numbers in one

A flag takes one bit. But you can also put several small numbers side by side in an `int`, as long as you agree on the boundaries. The best-known example is colour. On Android each pixel is described by four numbers from 0 to 255: opacity (alpha), red, green and blue. 8 bits for each, exactly 32 in total:

```text
 31      24 23      16 15       8 7        0
┌──────────┬──────────┬──────────┬──────────┐
│  alpha   │   red    │  green   │   blue   │
└──────────┴──────────┴──────────┴──────────┘
     FF         33         66         CC
```

To **pack**, shift each component to its place and combine them with `|`. To **unpack**, shift back and cut out with the mask `0xFF`.

```java run
int alpha = 255, red = 51, green = 102, blue = 204;

int color = alpha << 24 | red << 16 | green << 8 | blue;
System.out.println(Integer.toHexString(color));
System.out.println(color);

System.out.println(color >>> 24);
System.out.println(color >> 16 & 0xFF);
System.out.println(color >> 8 & 0xFF);
System.out.println(color & 0xFF);
```
```output
ff3366cc
-13408564
255
51
102
204
```

The number came out negative because the highest bit of an opaque colour is 1. We do not mind: we see it as four drawers, not as a quantity. We do have to extract alpha with `>>>`, though, otherwise we would get −1 instead of 255. For the others the kind of shift does not matter, because the mask shaves off the extra bits.

Why not create an object with four fields? A phone screen has over two million pixels. Packed, they take about 10 MB in one continuous piece of memory. An object per pixel would need several times more, and the garbage collector would have two million new things to worry about.

> [!WARNING]
> When packing with `|`, make sure each number really fits into its bits. `red = 300` will stick out past eight bits and corrupt alpha, and a negative value will flood everything to the left with ones. If the data came from outside, apply a mask before the shift: `(red & 0xFF) << 16`.

:::quiz
You need to make a colour fully opaque without changing its hue. Which expression is correct for any `color`?
- [ ] `color + (255 << 24)`
- [ ] `color & 0xFF000000`
- [x] `color | 0xFF000000`
- [ ] `color ^ 0xFF000000`
! `|` switches on the eight bits of alpha and leaves the rest alone. Addition is right only for a colour with zero alpha, `&` keeps alpha alone and erases the hue, and `^` flips: an opaque colour would become transparent.
:::

## Tricks with the lowest bit

See what subtracting one does to the binary form. All the zeros on the right become ones, and the lowest one goes out. The upper part does not change:

```text
 x            1011 0100
 x - 1        1011 0011
              ─────────
 x & (x - 1)  1011 0000    the lowest one is gone
 x & -x       0000 0100    only the lowest one is left
```

This gives two expressions that quite a few algorithms rest on. `x & (x - 1)` **removes** the lowest one, and `x & -x` **keeps** nothing but it. The second works because `-x` equals `~x + 1`: everything above the lowest one is flipped, and the one itself coincides.

### A power of two?

Powers of two have exactly one 1 in binary. Remove it, and zero is left. That is the whole check:

```java run
public class Main {
    static boolean isPowerOfTwo(int x) {
        return x > 0 && (x & (x - 1)) == 0;
    }

    public static void main(String[] args) {
        System.out.println(isPowerOfTwo(64));
        System.out.println(isPowerOfTwo(96));
        System.out.println(isPowerOfTwo(1));
        System.out.println(isPowerOfTwo(0));
        System.out.println(isPowerOfTwo(Integer.MIN_VALUE));
    }
}
```
```output
true
false
true
false
false
```

The condition `x > 0` is there for the last two cases. Zero has no ones at all, and `MIN_VALUE` has a single one, in the sign bit, but the number is negative.

### How many ones?

You can count the bits that are on by going through all 32 positions. It is cleverer to remove the lowest one each time and count how many times that worked. For a number with three ones, three steps are enough. This is known as Brian Kernighan's method, because the book "The C Programming Language" made it famous, although it had been published earlier, back in 1960.

The code below contains a `while` loop: it repeats its body for as long as the condition in parentheses is true. Loops await us in the next chapter; here that one sentence will do.

```java run
int x = 0b1011_0100;
int count = 0;
int rest = x;
while (rest != 0) {
    rest &= rest - 1;
    count++;
    System.out.println(Integer.toBinaryString(rest));
}
System.out.println("ones: " + count);
System.out.println("library: " + Integer.bitCount(x));
```
```output
10110000
10100000
10000000
0
ones: 4
library: 4
```

### Ready-made tools

You rarely need to write any of this yourself. The classes `Integer` and `Long` have a set of bit methods, and on many processors the JIT compiler replaces them with a single machine instruction.

```java run
int x = 0b0101_1000;                                  // 88
System.out.println(Integer.bitCount(x));
System.out.println(Integer.highestOneBit(x));
System.out.println(Integer.lowestOneBit(x));
System.out.println(Integer.numberOfTrailingZeros(x));
System.out.println(Integer.numberOfLeadingZeros(x));
System.out.println(Integer.toHexString(
        Integer.rotateLeft(0x12345678, 8)));
```
```output
3
64
8
3
25
34567812
```

`rotateLeft` is a circular shift: the bits that fall off on the left come back in on the right. No information is lost, which is why hash functions and ciphers love such rotations. And `31 - numberOfLeadingZeros(x)` for a positive `x` gives the whole part of its binary logarithm.

## How HashMap picks a bucket

`HashMap` keeps its data in an array of "buckets" and has to choose one of them by the key's hash. The natural idea is the remainder of dividing the hash by the number of buckets. But a hash can be negative, and then `%` gives a negative index. The library's authors made the size of the array always a power of two. Then `size - 1` is a mask of nothing but ones, and a single `&` replaces the division:

```java run
int size = 16;
int mask = size - 1;            // 1111
int hash = 1_000_003;
System.out.println((hash % size) + " " + (hash & mask));

int negative = -17;
System.out.println((negative % size) + " " + (negative & mask));
```
```output
3 3
-1 15
```

There is a downside: only the low bits of the hash affect the choice. If the keys differ only in the high ones, they will all land in the same bucket. So `HashMap` first mixes the upper half into the lower one with the expression `h ^ (h >>> 16)`. Now you can read that line in the library's source code and understand what it is doing there. We will come back to `HashMap` in the chapter on collections.

## The XOR cipher and why it does not protect

Since `x ^ k ^ k == x`, encryption suggests itself: mix in the key, send, and the recipient mixes in the same key and reads. It even works:

```java run
int message = 1991;
int key = 0x5EC2E7;

int cipher = message ^ key;
System.out.println("intercepted: " + cipher);
System.out.println("decrypted: " + (cipher ^ key));

// Now through the eyes of an attacker who knows one message
int stolenKey = cipher ^ message;
System.out.println("key stolen: " + (stolenKey == key));

// And even without the key: two letters under the same key
int second = 2024 ^ key;
System.out.println((cipher ^ second) == (1991 ^ 2024));
```
```output
intercepted: 6210848
decrypted: 1991
key stolen: true
true
```

Knowing or guessing one fragment of the plain text is enough, and the key drops out of the formula by itself. Guessing is easy: files of a given format start with the same bytes, and letters start with "Good afternoon". If two messages are locked with the same key, it cancels out altogether, and the attacker is left with the XOR of two texts, from which both can often be recovered.

XOR becomes absolutely secure only when the key is truly random, no shorter than the message, and used once. That is the Vernam cipher, or one-time pad. Delivering such a key is no easier than delivering the message itself, so in practice people use modern ciphers such as AES. There is XOR inside those too, but with a great deal of other work around it.

> [!WARNING]
> Do not protect passwords, tokens or correspondence with a home-made XOR cipher. It is good for keeping data from catching the eye, and nothing more. For real protection Java has ready, proven tools, covered in the chapter on the ecosystem.

## Should you write flags today?

Bit flags have a flaw: to the compiler they are ordinary `int` values. Nothing stops you from passing the sum of two random numbers, or from confusing a permission flag with a colour flag. Java has two safer replacements.

`BitSet` is an array of bits of any length, for when the 64 switches of a `long` are not enough. `EnumSet` is a set of named values. Below, `enum` declares a type with four possible values; it has a chapter of its own, and for now just notice how the result reads:

```java run
import java.util.BitSet;
import java.util.EnumSet;

public class Main {
    enum Access { READ, WRITE, EXECUTE, HIDDEN }

    public static void main(String[] args) {
        BitSet seats = new BitSet();
        seats.set(3);
        seats.set(100);
        seats.set(7);
        seats.clear(7);
        System.out.println(seats + ", taken: " + seats.cardinality());

        EnumSet<Access> access = EnumSet.of(Access.READ, Access.WRITE);
        access.add(Access.HIDDEN);
        access.remove(Access.WRITE);
        System.out.println(access);
        System.out.println(access.contains(Access.READ));
    }
}
```
```output
{3, 100}, taken: 2
[READ, HIDDEN]
true
```

> [!DEEP]
> For types with up to 64 values, `EnumSet` stores a single `long` field inside and performs the very same `|=` and `&=` you have just learnt. So you get convenience almost for free: names, type checking, and the speed of bits under the bonnet.

So in your own code use `EnumSet`. Keep `int` flags for places where the format is not up to you, such as files, network protocols, pixels and operating system APIs, or where there are millions of such sets.

:::exercise Permissions in the style of ls
The command `ls -l` shows permissions as a string like `rwxr-x---`. The method `triple` receives three bits (a number from 0 to 7) and has to return three characters: `r` if the bit worth 4 is on, `w` for 2, `x` for 1, and `-` in place of those that are off. The method `describe` receives all nine bits and joins three triples: the owner (highest), the group, and the others (lowest).

The literal `0750` starts with a zero, which makes it octal.

@hint One character: `(bits & 4) != 0 ? "r" : "-"`. Do not forget the parentheses when you concatenate.
@hint The owner's triple is `mode >> 6 & 7`, the group's is `mode >> 3 & 7`, the others' is `mode & 7`.

```java starter
public class Main {
    static String triple(int bits) {
        return "---";   // TODO
    }

    static String describe(int mode) {
        return triple(mode);   // TODO: three triples are needed
    }

    public static void main(String[] args) {
        System.out.println(describe(0750));
        System.out.println(describe(0644));
        System.out.println(describe(0777));
        System.out.println(describe(0001));
    }
}
```
```java solution
public class Main {
    static String triple(int bits) {
        return ((bits & 4) != 0 ? "r" : "-")
             + ((bits & 2) != 0 ? "w" : "-")
             + ((bits & 1) != 0 ? "x" : "-");
    }

    static String describe(int mode) {
        return triple(mode >> 6 & 7)
             + triple(mode >> 3 & 7)
             + triple(mode & 7);
    }

    public static void main(String[] args) {
        System.out.println(describe(0750));
        System.out.println(describe(0644));
        System.out.println(describe(0777));
        System.out.println(describe(0001));
    }
}
```
```output
rwxr-x---
rw-r--r--
rwxrwxrwx
--------x
```
:::

:::exercise Swapping red and blue
Some image formats store the channels in the order alpha, blue, green, red. Write a method `swap` that exchanges red (bits 16–23) and blue (bits 0–7) in an ARGB colour and leaves alpha and green in place. The program will print the results in hexadecimal.

@hint You can cut out alpha and green with one mask: `0xFF00FF00`.
@hint Extract red and put it at the bottom; extract blue and shift it left by 16.

```java starter
public class Main {
    static int swap(int color) {
        return color;   // TODO
    }

    public static void main(String[] args) {
        System.out.println(Integer.toHexString(swap(0xFF3366CC)));
        System.out.println(Integer.toHexString(swap(0x80FF0000)));
        System.out.println(swap(swap(0xFF102030)) == 0xFF102030);
    }
}
```
```java solution
public class Main {
    static int swap(int color) {
        int red = color >> 16 & 0xFF;
        int blue = color & 0xFF;
        return color & 0xFF00FF00 | blue << 16 | red;
    }

    public static void main(String[] args) {
        System.out.println(Integer.toHexString(swap(0xFF3366CC)));
        System.out.println(Integer.toHexString(swap(0x80FF0000)));
        System.out.println(swap(swap(0xFF102030)) == 0xFF102030);
    }
}
```
```output
ffcc6633
800000ff
true
```
:::

## Summary

- A flag is a constant with a single bit: `|=` switches it on, `&= ~F` switches it off, `^=` toggles it, `(x & F) != 0` tests it.
- Several small numbers are packed into one with shifts and `|`, and extracted with a shift and a mask. That is how colours are stored.
- `x & (x - 1)` removes the lowest one, `x & -x` keeps nothing but it; `bitCount`, `highestOneBit` and their neighbours do the rest.
- For a size that is a power of two, `hash & (size - 1)` replaces the remainder and is not afraid of negative hashes.
- In your own code use `EnumSet` instead of `int` flags: it is fast and does not let you get the type wrong.

We can compute, compare and take data apart down to the bit. It is time to teach the program to make decisions: the next chapter starts with `if`.
