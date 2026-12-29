# IEEE 754, part 2: rounding, NaN and infinities

How many times will this loop run? It goes from zero to one in steps of 0.1.

```java run
int steps = 0;
for (double x = 0; x != 1.0 && steps < 1000; x += 0.1) {
    steps++;
}
System.out.println(steps);
```
```output
1000
```

Without the safety catch `steps < 1000` it would never have ended. At the tenth step `x` equals `0.9999999999999999`, at the eleventh it is already about 1.1, and it never once hits exactly one.

From part one you know that 0.1 is stored inexactly. Now let us see what happens when inexact numbers start to interact: how each operation is rounded, how errors grow, why `NaN` is not equal to itself, and what to do about it all in a real program.

## The promise of the standard

IEEE 754 promises a great deal: the result of every `+ - * /` operation and of a square root will be **as if it had been calculated with infinite precision and then rounded once** to the nearest `double`. Not "approximately right" but the best possible. That makes floating-point arithmetic entirely predictable: on a phone and on a server the answer is the same down to the last bit.

One question remains: what does "nearest" mean if the exact answer falls precisely halfway between two neighbours?

### Rounding to even

At school a half is always rounded up: 2.5 becomes 3. Under that rule a long sum slowly creeps upwards, because all the halves err in the same direction. The standard is cleverer: of two equally near numbers it picks the one whose last bit is 0, that is, the **even** one. Half of the ties go up, half go down, and the errors mostly cancel out. The mode is called *roundTiesToEven*.

`Math.rint` shows this rule in decimal, and `Math.round` shows the school one:

```java run
double[] halves = {0.5, 1.5, 2.5, 3.5};
for (double h : halves) {
    System.out.println(h + ": rint " + Math.rint(h) + ", round " + Math.round(h));
}
```
```output
0.5: rint 0.0, round 1
1.5: rint 2.0, round 2
2.5: rint 2.0, round 3
3.5: rint 4.0, round 4
```

The `rint` values add up to 8, just like the numbers themselves: 0.5 + 1.5 + 2.5 + 3.5. The `round` ones have run up to 10. Note that `Math.round` always takes a half *up*, so `Math.round(-2.5)` is −2, not −3.

### At last, 0.1 + 0.2

Now we can follow the most famous addition in programming to the very end. The two stored significands end in `9A` in hexadecimal. The exact sum takes up 55 bits and there is room for 53, so two extra ones have to be cut off. Here is the end of that sum:

```text
exact sum         ...0011 0011 | 10
                               └── two extra bits
neighbour below   ...0011 0011      (odd)
neighbour above   ...0011 0100      (even)
```

The extra bits `10` are exactly one half. A tie! The rule says to take the even neighbour, which is the upper one, while the literal `0.3` is stored as the lower one. A single ulp separates them, and that is what sticks out as `0.30000000000000004`.

## Parentheses matter

Rounding happens after *every* operation, so the order of operations affects the result. The school rule `(a + b) + c = a + (b + c)` no longer holds:

```java run
System.out.println((0.1 + 0.2) + 0.3);
System.out.println(0.1 + (0.2 + 0.3));

double big = 1e16;
System.out.println((big + 1) + 1);
System.out.println(big + (1 + 1));
```
```output
0.6000000000000001
0.6
1.0E16
1.0000000000000002E16
```

In the second pair, the one was lost twice when added on its own, because around 10¹⁶ neighbouring numbers are 2 apart. Together the ones crossed the threshold. Hence the advice: if you are adding numbers of different magnitude, start with the smallest and give them time to accumulate.

For the same reason the JVM has no right to rearrange the operands by itself in order to calculate faster. The answer would change.

### The 2⁵³ limit

A `double` has 53 bits of precision, so all integers up to 2⁵³ = 9,007,199,254,740,992 are stored without error. Beyond that, odd numbers disappear:

```java run
long limit = 1L << 53;
System.out.println(limit);
System.out.println((long) (double) (limit + 1));
System.out.println((long) (double) (limit + 2));
```
```output
9007199254740992
9007199254740992
9007199254740994
```

Nine quadrillion seems out of reach, but identifiers in large services are often 64-bit. Pass one through a `double` and its last digits will change: you are now holding somebody else's record. JavaScript, where all ordinary numbers are doubles, suffers from this constantly, which is why large identifiers are sent as strings.

## How errors grow

The error of a single operation is tiny: at most half an ulp, about one ten-quadrillionth of the result. Two scenarios are dangerous.

### Slow accumulation

Let us add 0.1 a million times. We should get 100,000.

```java run
double plain = 0;
double sum = 0;
double lost = 0;                    // what went missing last time

for (int i = 0; i < 1_000_000; i++) {
    plain += 0.1;

    double y = 0.1 - lost;          // give back what was lost
    double t = sum + y;             // the low digits of y vanish here
    lost = (t - sum) - y;           // find out how much vanished
    sum = t;
}
System.out.println("Plain:  " + plain);
System.out.println("Kahan:  " + sum);
```
```output
Plain:  100000.00000133288
Kahan:  100000.0
```

The second sum is the **Kahan algorithm**, by that same author of the standard. The idea is a very human one: when a cashier rounds your change, write down how much you were short and take it into account next time. In algebra the expression `(t - sum) - y` is always zero. Under IEEE 754 it equals exactly what went missing, only with the opposite sign, which is why next time `lost` is *subtracted*. Now it is clear why formulas here must not be "optimised" by school rules.

### Sudden catastrophe

Far more treacherous is the **subtraction of close numbers**. Let us calculate √(x+1) − √x for a large x in two ways. The second comes from school algebra, by multiplying by the conjugate, and mathematically they are equal:

```java run
double x = 1e15;
double direct = Math.sqrt(x + 1) - Math.sqrt(x);
double smart = 1 / (Math.sqrt(x + 1) + Math.sqrt(x));
System.out.println(direct);
System.out.println(smart);
```
```output
1.862645149230957E-8
1.5811388300841893E-8
```

The right answer is 1.58113883… · 10⁻⁸. The second way gave it almost to the last digit, while the first went wrong as early as the second digit, by about 18%. Both roots are close to 31,622,776.6, where neighbouring doubles are 3.7 · 10⁻⁹ apart. The true difference is a little over four such steps, but there can only be a *whole* number of steps between two rounded roots, and it came out as five.

This is called **catastrophic cancellation**. The subtraction itself is not to blame; it was carried out exactly. It merely laid bare the errors made earlier, when the roots were rounded: the digits they shared cancelled out, and what was left of the answer was almost pure noise. For an even larger x, such as `1e16`, the first way gives a plain zero.

The recipe: if a formula subtracts nearly equal numbers, transform it so that the subtraction disappears.

:::quiz
Why can rearranging the operands change the sum of three doubles?
- [ ] Because Java evaluates the operands in random order
- [ ] Because `+` on fractions works approximately, with a random error
- [x] Because the intermediate result is rounded after each addition, and the intermediate results differ
- [ ] It cannot, addition in Java is always associative
! Each separate operation is as exact as the format allows, and always the same. But the intermediate sum is different each time, so the rounding strikes in a different place. The order of evaluation itself is strictly fixed by Java: left to right.
:::

## Beyond numbers

With integers `1 / 0` throws an exception. Fractions are gentler: an operation always returns *something*, and the calculation goes on. That is what the special values are for.

### Infinity

`Infinity` means "larger than anything I can write down". It arises from overflow and from division by zero, and it behaves like a limit in a calculus course:

```java run
System.out.println(1 / 0.0);
System.out.println(Double.MAX_VALUE * 2);
System.out.println(1 / Double.POSITIVE_INFINITY);
System.out.println(Double.POSITIVE_INFINITY + 1000);
System.out.println(Double.POSITIVE_INFINITY > Double.MAX_VALUE);
```
```output
Infinity
Infinity
0.0
Infinity
true
```

### Two zeros

Zero has a sign bit too, so there are two zeros: `0.0` and `-0.0`. The second appears when a negative number has become so small that it vanished. The `==` operator considers them equal, but traces remain: `1 / -0.0` is `-Infinity`. The sign remembers from which side we approached zero.

### NaN: an honest "I don't know"

What is 0/0? Or ∞ − ∞? Or the square root of −1? There is no meaningful answer, and the standard returns **NaN** (not a number). From then on it behaves like ink in water: almost every operation involving `NaN` gives `NaN`. So you can carry a calculation through to the end and check once, at the finish.

| Operation | Result |
|---|---|
| `1 / 0.0` | `Infinity` |
| `-1 / 0.0` | `-Infinity` |
| `0.0 / 0.0` | `NaN` |
| `∞ - ∞`, `∞ * 0`, `∞ / ∞` | `NaN` |
| `Math.sqrt(-1)` | `NaN` |
| `x % 0.0` | `NaN` |
| `5 / ∞` | `0.0` |

The strangest property of `NaN` is that it is **not equal to anything, not even itself**:

```java run
double nan = 0.0 / 0.0;
System.out.println(nan == nan);
System.out.println(nan != nan);
System.out.println(nan < 1 || nan >= 1);
System.out.println(Double.isNaN(nan));
```
```output
false
true
false
true
```

This is not a whim. `NaN` says only "there is no answer", and two "don't knows" do not make the same answer. If `NaN == NaN` were true, the check `sqrt(-1) == 0.0/0.0` would declare two completely unrelated mishaps equal. There was a practical consideration too: the check `x != x` made it possible to detect a `NaN` in any language before functions like `isNaN` came along.

> [!WARNING]
> All comparisons with `NaN` except `!=` are false. Because of this the check `if (price < 0) error();` silently lets `NaN` through. Write the condition so that it lists what is *allowed*: `if (!(price >= 0)) error();`.

### When you need an order

To sort an array you must be able to compare any two elements, `NaN` included. So Java has a second kind of comparison: `Double.compare` and the `equals` method of `Double` objects. They follow a different agreement: `NaN` equals itself and is larger than everything, even infinity, and `-0.0` is less than `0.0`.

```java run
System.out.println(0.0 == -0.0);
System.out.println(Double.compare(0.0, -0.0));
System.out.println(Double.compare(Double.NaN, Double.NaN));

double[] data = {2.5, Double.NaN, -0.0, 0.0, -1};
Arrays.sort(data);
System.out.println(Arrays.toString(data));
```
```output
true
1
0
[-1.0, -0.0, 0.0, 2.5, NaN]
```

:::quiz
One element in an array of measurements is `NaN`. The program looks for the maximum: `double max = data[0]; for (double d : data) if (d > max) max = d;`. What happens if the `NaN` comes *first*?
- [ ] The program dies with an exception
- [x] `max` stays `NaN`, whatever numbers follow
- [ ] The `NaN` is skipped and the maximum is correct
- [ ] The loop becomes infinite
! Every check `d > NaN` is false, so `max` never changes. If the `NaN` stood anywhere else, it really would be skipped, because `NaN > max` is false too. So the answer depends on the order of the data, which is worse than an obvious error. `Math.max` is more honest: if there is a `NaN`, it always returns `NaN`.
:::

## How to compare fractions

`==` on calculated fractions is almost always a mistake. Instead of "equal" ask "close enough". The simplest way is to compare the difference with a small number, an epsilon:

```java run
double sum = 0.1 + 0.2;
System.out.println(Math.abs(sum - 0.3) < 1e-9);

double a = 1e20;
double b = Math.nextUp(a);
System.out.println(b - a);
System.out.println(Math.abs(a - b) < 1e-9);
```
```output
true
16384.0
false
```

The second part shows the limit of this approach. `a` and `b` are *neighbouring* numbers, there are none closer, yet the difference between them is 16,384. A constant epsilon knows nothing of scale. So for numbers of arbitrary magnitude people use a **relative** error: the difference is compared with a fraction of the larger of the two numbers.

```java
static boolean close(double a, double b) {
    double scale = Math.max(Math.abs(a), Math.abs(b));
    return Math.abs(a - b) <= scale * 1e-9;
}
```

Near zero the relative approach in turn becomes too fussy, so libraries combine the two. There is no universal epsilon: it comes from the problem. For coordinates on a map a centimetre is already precision; for a microchip drawing it is a chasm.

## About strictfp and fma

In old code you may come across the word `strictfp`. In the 90s Intel processors calculated fractions in 80-bit registers, and forcing them down to exactly 64 bits was expensive. So Java 1.2 allowed intermediate results to have a wider range, and `strictfp` demanded a return to the strict rules. Modern processors calculate strictly at no cost at all, so since Java 17 (JEP 306) all arithmetic is strict and the word is out of a job. Nobody writes new code with it.

Processors have learned something else too: to calculate `a * b + c` with *one* rounding instead of two. In Java this is `Math.fma` (fused multiply-add):

```java run jvm
System.out.println(0.1 * 10 - 1);
System.out.println(Math.fma(0.1, 10, -1));
```
```output
0.0
5.551115123125783E-17
```

The first line says there is no error, but it has simply hidden in the rounding of the product. `fma` rounds only once, at the end, so the error is visible: the stored 0.1 is slightly larger than one tenth, and multiplying by 10 made that excess ten times larger. This is how errors are measured in serious libraries.

> [!TIP]
> What to use day to day? `double` for measurements, geometry, statistics. `float` when there are millions of numbers and memory matters more than precision: graphics, sound, neural networks. For money, neither of them; that is the subject of the last lesson of the chapter.

:::exercise Careful comparison
Complete the method `close(a, b)`, which returns `true` if the numbers are the same or almost the same:

1. if `a == b`, the answer is `true` (this covers equal infinities as well);
2. if at least one of them is `NaN` or an infinity, the answer is `false`;
3. otherwise `true` when the absolute difference does not exceed `1e-9` times the larger of the absolute values. If that product is less than `1e-12`, compare with `1e-12`.

@hint The rules go in order, and each can be written as a separate `if` with a `return`.
@hint `Double.isNaN(x)` and `Double.isInfinite(x)` answer the second question; the conditions are joined with `||`, "or".
@hint The tolerance: `Math.max(1e-12, 1e-9 * Math.max(Math.abs(a), Math.abs(b)))`.

```java starter
public class Main {
    static boolean close(double a, double b) {
        return a == b; // TODO
    }

    public static void main(String[] args) {
        System.out.println(close(0.1 + 0.2, 0.3));
        System.out.println(close(1e20, Math.nextUp(1e20)));
        System.out.println(close(100, 101));
        System.out.println(close(0, 1e-15));
        System.out.println(close(1 / 0.0, 2 / 0.0));
        System.out.println(close(1 / 0.0, 5));
        System.out.println(close(0.0 / 0.0, 0.0 / 0.0));
    }
}
```
```java solution
public class Main {
    static boolean close(double a, double b) {
        if (a == b) return true;
        if (Double.isNaN(a) || Double.isNaN(b)) return false;
        if (Double.isInfinite(a) || Double.isInfinite(b)) return false;
        double scale = Math.max(Math.abs(a), Math.abs(b));
        return Math.abs(a - b) <= Math.max(1e-12, 1e-9 * scale);
    }

    public static void main(String[] args) {
        System.out.println(close(0.1 + 0.2, 0.3));
        System.out.println(close(1e20, Math.nextUp(1e20)));
        System.out.println(close(100, 101));
        System.out.println(close(0, 1e-15));
        System.out.println(close(1 / 0.0, 2 / 0.0));
        System.out.println(close(1 / 0.0, 5));
        System.out.println(close(0.0 / 0.0, 0.0 / 0.0));
    }
}
```
```output
true
true
false
true
true
false
false
```
:::

## Summary

- Every operation is calculated exactly and rounded once to the nearest `double`, with ties going to the even one.
- Because of intermediate rounding the order of operations matters. Subtracting close numbers lays bare the accumulated error.
- Fractional arithmetic throws no exceptions: instead there are `Infinity`, `-0.0` and `NaN`.
- `NaN` is not equal to itself. Check for it with `Double.isNaN` and order it with `Double.compare`.
- Calculated fractions are compared with a tolerance, and the tolerance depends on the problem. Integers are exact only up to 2⁵³.

That is enough about numbers for a while. The next type pretends to be a character, although inside it is a number too: meet `char`, Unicode and emoji.
