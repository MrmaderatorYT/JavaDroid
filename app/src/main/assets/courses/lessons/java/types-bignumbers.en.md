# BigInteger and BigDecimal: when precision matters

In how many ways can twenty-one people line up in a queue? The answer is a factorial: 1 · 2 · 3 · … · 21. Let us calculate it with the largest integer type:

```java run
long result = 1;
for (int i = 2; i <= 21; i++) {
    result = result * i;
}
System.out.println(result);
```
```output
-4249290049419214848
```

A negative number of ways. The factorial of twenty still squeezed into a `long`, but it could not take that of twenty-one. And here is another failure, smaller by the look of it. We buy something for 1.03 and return something for 0.42:

```java run
System.out.println(1.03 - 0.42);
```
```output
0.6100000000000001
```

The first is overflow, the second is binary fractions. We have studied both diseases; now it is time to cure them. The cause is the same: a primitive type has a fixed size. The processor likes 64 bits, and problems pay no attention to that. The standard library offers numbers that grow as needed: `BigInteger` for integers and `BigDecimal` for decimal fractions. Both live in the package `java.math`.

## BigInteger: an integer without a ceiling

Let us repeat the factorial, this time with `BigInteger`:

```java run
BigInteger result = BigInteger.ONE;
for (int i = 2; i <= 50; i++) {
    result = result.multiply(BigInteger.valueOf(i));
}
System.out.println(result);
System.out.println("Digits: " + result.toString().length());
System.out.println("Bits: " + result.bitLength());
```
```output
30414093201713378043612608166064768844377641568960512000000000000
Digits: 65
Bits: 215
```

This is the exact answer, down to the last digit. The factorial of a thousand is just as easy to calculate.

The syntax catches the eye. The `*` operator works only with primitives, while a `BigInteger` is an object, so arithmetic is done with methods: `add`, `subtract`, `multiply`, `divide`, `mod`, `pow`. Java does not let you overload operators for your own classes. Comparison is done with methods too, more about that shortly.

There are two ways to create a number. `BigInteger.valueOf(42)` takes a `long`. If the number does not fit into a `long`, pass it as a string: `new BigInteger("123456789012345678901234567890")`.

### What is inside

Remember how you do long multiplication on paper. A schoolchild knows the multiplication table only for single digits, yet multiplies numbers of any length: digit by digit, with a carry. `BigInteger` does the same, except that its "digit" has not ten values but 2³²: each takes up one `int` word.

```text
 sign: +1
 magnitude: an array of int
 ┌────────────┬────────────┬────────────┬────────────┐
 │ highest    │            │            │ lowest     │
 │ "digit"    │            │            │ "digit"    │
 └────────────┴────────────┴────────────┴────────────┘
   × 2^96        × 2^64       × 2^32        × 1
```

The sign is stored separately; there is no two's complement here. When a number runs out of room, the result gets a longer array. In practice the limit is memory. A formal ceiling exists as well, over two billion bits; beyond that the library throws an `ArithmeticException`.

Long multiplication of two n-digit numbers takes n² operations. For really long numbers `BigInteger` switches to craftier algorithms, Karatsuba's for example: it splits the numbers in half and gets by with three multiplications of the halves instead of four.

> [!NOTE]
> Where is this needed, apart from queues? In cryptography. An RSA key is a number of at least 2048 bits, and all the mathematics of the encryption is done with giants like that. It is no accident that the methods of `BigInteger` include `modPow` and `isProbablePrime`.

### Objects do not change

Here is a mistake everyone makes exactly once:

```java run
BigInteger balance = BigInteger.valueOf(100);
balance.add(BigInteger.valueOf(50));
System.out.println(balance);

balance = balance.add(BigInteger.valueOf(50));
System.out.println(balance);
```
```output
100
150
```

`BigInteger` and `BigDecimal` objects are **immutable**. The method `add` does not touch the old number, it returns a *new* one. If you do not put the answer into a variable, it is simply thrown away. The compiler says nothing: ignoring a method's result is legal.

## BigDecimal: a fraction as a human sees it

A `double` goes wrong not because it is short but because it is binary. Give it a thousand more bits, and one tenth will still be an infinite fraction. The solution: store a *decimal* number.

A `BigDecimal` consists of two parts:

```text
 12.34  =  1234 × 10^(-2)
           ────        ─
      unscaledValue  scale
      (BigInteger)   (int)
```

**unscaledValue** is all the digits as one integer, and **scale** is how many of them come after the point. The idea is familiar from part one on IEEE 754: significant digits separately, exponent separately. Only here the base is 10 and the number of digits is unlimited.

```java run
BigDecimal price = new BigDecimal("1.03");
BigDecimal refund = new BigDecimal("0.42");
BigDecimal rest = price.subtract(refund);

System.out.println(rest);
System.out.println(rest.unscaledValue() + ", scale " + rest.scale());
System.out.println(price.multiply(refund));
```
```output
0.61
61, scale 2
0.4326
```

Addition, subtraction and multiplication are always exact. Multiplication simply adds the scales, which is why there are now four digits after the point.

### How to create one correctly

Three similar lines give different numbers:

```java run
System.out.println(new BigDecimal(0.1));
System.out.println(new BigDecimal("0.1"));
System.out.println(BigDecimal.valueOf(0.1));
```
```output
0.1000000000000000055511151231257827021181583404541015625
0.1
0.1
```

The first constructor is not mistaken: it was given a `double`, and it honestly showed what is really in there. The error happened earlier, when `0.1` became binary. `BigDecimal` does not cure a spoiled number; it only stores the spoiled one exactly.

The string bypasses `double` altogether. And `valueOf` first turns the `double` into text with `Double.toString`, that is, takes the shortest notation. The rule: **create from a string**, and if what you have in hand is already a `double`, use `valueOf`.

:::quiz
Why does `new BigDecimal(0.1 + 0.2)` not give exactly 0.3?
- [ ] `BigDecimal` does not have enough digits for such a sum
- [x] The addition was still done in `double`, and an already inexact result reached the constructor
- [ ] The constructor rounds to 17 digits
- [ ] It does, since `BigDecimal` is exact
! Arguments are evaluated before the call, and that is ordinary `double` arithmetic. For all the work to be decimal, each operand must become a `BigDecimal` before the addition: `new BigDecimal("0.1").add(new BigDecimal("0.2"))`.
:::

### A trap: `equals` and `compareTo`

```java run
BigDecimal a = new BigDecimal("2.0");
BigDecimal b = new BigDecimal("2.00");

System.out.println(a.equals(b));
System.out.println(a.compareTo(b));
System.out.println(a.compareTo(b) == 0);

System.out.println(b.stripTrailingZeros());
System.out.println(new BigDecimal("1000").stripTrailingZeros());
```
```output
false
0
true
2
1E+3
```

`equals` compares both parts: 20 with scale 1 against 200 with scale 2. As notations they differ, though as numbers they are the same. This is not a caprice: in physics 2.0 and 2.00 mean different precision of measurement. To compare *values*, write `a.compareTo(b) == 0`. The method returns a negative number, zero or a positive one when `a` is less than, equal to or greater than `b`. So `a < b` turns into `a.compareTo(b) < 0`: the sign between the call and the zero is the very one you wanted to put between the numbers.

The last two lines show `stripTrailingZeros`, which removes superfluous zeros. It turned a thousand into `1E+3`: unscaledValue is now 1, and the scale is negative, −3, that is, 1 × 10³. On a receipt that would look strange. `toPlainString()` gives back the ordinary notation.

## Division: you will have to decide

You can always add and multiply exactly. But division:

```java run jvm throws
BigDecimal ten = new BigDecimal("10");
System.out.println(ten.divide(new BigDecimal("4")));
System.out.println(ten.divide(new BigDecimal("3")));
```
```output
2.5
Exception in thread "main" java.lang.ArithmeticException:
    Non-terminating decimal expansion;
    no exact representable decimal result.
    at java.base/java.math.BigDecimal.divide(BigDecimal.java)
    at SnippetRunner.main(SnippetRunner.java:19)
```

10/3 = 3.333… There is no exact decimal answer, and `BigDecimal` promised exactness. It does not want to lie, nor to guess, so it throws an exception and waits for you to say *how many digits* to keep and *how to round*. The treacherous part is that dividing by four works beautifully, so the tests will pass, and with three customers the program will crash.

```java run
BigDecimal ten = new BigDecimal("10");
BigDecimal three = new BigDecimal("3");

System.out.println(ten.divide(three, 2, RoundingMode.HALF_UP));
System.out.println(ten.divide(three, new MathContext(5)));

BigDecimal tax = new BigDecimal("9.995");
System.out.println(tax.setScale(2, RoundingMode.HALF_UP));
```
```output
3.33
3.3333
10.00
```

- The first variant sets the number of digits *after the point*, which is what money wants.
- `MathContext` sets the total number of *significant* digits, which is what science wants.
- `setScale` rounds a finished number.

### Rounding modes

| Mode | 2.5 | −2.5 | 3.5 | Rule |
|---|---|---|---|---|
| `HALF_UP` | 3 | −3 | 4 | the school rule: a half goes away from zero |
| `HALF_DOWN` | 2 | −2 | 3 | a half goes towards zero |
| `HALF_EVEN` | 2 | −2 | 4 | a half goes to the even one |
| `DOWN` | 2 | −2 | 3 | always towards zero |
| `UP` | 3 | −3 | 4 | always away from zero |
| `FLOOR` | 2 | −3 | 3 | always down |
| `CEILING` | 3 | −2 | 4 | always up |

You already know `HALF_EVEN` from IEEE 754: over millions of operations it does not push the sum to one side, which is why it is also called *banker's rounding*. Which mode is right for your program is decided not by the programmer but by the law or the accountants. Your job is to ask, not to guess.

:::quiz
Why does `BigDecimal` throw an exception for 10/3, while `double` calmly gives `3.3333333333333335`?
- [x] `double` always rounds to its format, while `BigDecimal` without instructions is obliged to give an exact answer, and there is none
- [ ] `double` has more digits than `BigDecimal`
- [ ] `BigDecimal` cannot divide by odd numbers
- [ ] `BigDecimal` keeps adding digits until memory runs out
! The promise of `double` is "the nearest that fits", so it has an answer ready for everything. `BigDecimal` promises exactness and does not want to round in secret. It does divide by odd numbers: 10/5 gives 2. And it never gets as far as memory, because it recognises an infinite fraction and stops with an exception.
:::

## So how should money be stored

There are two workable ways.

**Kopiykas in a `long`.** The sum 12.34 UAH is stored as the integer 1234, in hundredths, just as you would store cents. Addition is exact and instantaneous, it takes eight bytes of memory, and no budget in the world will break through the ceiling of `long`, over ninety quadrillion hryvnias. The point is added only when printing. The drawback: all the code has to remember the scale, while percentages and exchange rates still need fractions and explicit rounding.

**`BigDecimal`.** The scale is inside the number itself, the rounding is named in words, and you can have four digits for a rate and two for a price. This is what accounting systems usually do. The drawbacks are speed and verbosity.

And never use `double`. One kopiyka per million operations is a discrepancy in a report, and you will be the one looking for it.

### What exactness costs

Adding two doubles is one processor command. Adding two `BigDecimal`s is a method call, an alignment of scales and a new object on the heap. A rough comparison:

```java run jvm
import java.math.BigDecimal;

public class Speed {
    public static void main(String[] args) {
        BigDecimal step = new BigDecimal("0.01");
        for (int round = 1; round <= 3; round++) {
            long t0 = System.nanoTime();
            double d = 0;
            for (int i = 0; i < 300_000; i++) d += 0.01;
            long t1 = System.nanoTime();
            BigDecimal b = BigDecimal.ZERO;
            for (int i = 0; i < 300_000; i++) b = b.add(step);
            long t2 = System.nanoTime();
            System.out.println("double " + (t1 - t0) / 1000 + " us: " + d);
            System.out.println("BigDecimal " + (t2 - t1) / 1000 + " us: " + b);
        }
    }
}
```
```output any
double 2310 us: 3000.0000000190626
BigDecimal 9875 us: 3000.00
double 301 us: 3000.0000000190626
BigDecimal 3120 us: 3000.00
double 290 us: 3000.0000000190626
BigDecimal 1544 us: 3000.00
```

The difference is several-fold, sometimes tens of times. For the physics of a game it is deadly, and for an online shop it is unnoticeable: one database query takes longer than thousands of such additions. Choose by what is dearer to you, microseconds or kopiykas.

> [!TIP]
> A short crib. Counters and indices: `int`. Large integers, time, kopiykas: `long`. Integers without limits: `BigInteger`. Measurements, graphics: `double`. Money with interest and taxes: `BigDecimal` from a string.

:::exercise Splitting the bill
Friends are splitting a bill equally, but 100 UAH does not divide by three without a remainder. They agreed as follows: everyone pays a share rounded *down* to a kopiyka (two digits after the point), and the first person adds whatever is missing.

Complete the method `split(total, people)`, which prints one line: `first: X, others: Y`. For example, for 100.00 between three it is `first: 33.34, others: 33.33`. Both numbers always have two digits after the point.

@hint The share: `total.divide(count, 2, RoundingMode.DOWN)`, where the count is a `BigDecimal` too.
@hint `BigDecimal.valueOf(people)` converts the number of people.
@hint The first person pays a share plus the difference between `total` and the share multiplied by the number of people.

```java starter
import java.math.BigDecimal;
import java.math.RoundingMode;

public class Main {
    static void split(BigDecimal total, int people) {
        BigDecimal share = total; // TODO: a share rounded down
        BigDecimal first = share; // TODO: a share plus what is missing
        System.out.println("first: " + first + ", others: " + share);
    }

    public static void main(String[] args) {
        split(new BigDecimal("100.00"), 3);
        split(new BigDecimal("100.00"), 4);
        split(new BigDecimal("0.05"), 3);
        split(new BigDecimal("999.99"), 7);
    }
}
```
```java solution
import java.math.BigDecimal;
import java.math.RoundingMode;

public class Main {
    static void split(BigDecimal total, int people) {
        BigDecimal count = BigDecimal.valueOf(people);
        BigDecimal share = total.divide(count, 2, RoundingMode.DOWN);
        BigDecimal missing = total.subtract(share.multiply(count));
        BigDecimal first = share.add(missing);
        System.out.println("first: " + first + ", others: " + share);
    }

    public static void main(String[] args) {
        split(new BigDecimal("100.00"), 3);
        split(new BigDecimal("100.00"), 4);
        split(new BigDecimal("0.05"), 3);
        split(new BigDecimal("999.99"), 7);
    }
}
```
```output
first: 33.34, others: 33.33
first: 25.00, others: 25.00
first: 0.03, others: 0.01
first: 142.89, others: 142.85
```
:::

## Summary

- `BigInteger` stores an integer as an array of 32-bit "digits" and grows as needed. `BigDecimal` is such an integer plus the position of the decimal point.
- Both are immutable: every operation returns a new object, and you have to keep it.
- Create a `BigDecimal` from a string or with `valueOf`, not from a `double` directly.
- `equals` distinguishes 2.0 from 2.00; values are compared with `compareTo`.
- Division needs a precision and a rounding mode, otherwise an infinite fraction ends in an exception.
- Money is a `long` in kopiykas or a `BigDecimal`, and never a `double`.

Now you know what Java builds its values from. In the next chapter we learn to do everything with them that operators allow, from the precedence of operations to playing with individual bits.
