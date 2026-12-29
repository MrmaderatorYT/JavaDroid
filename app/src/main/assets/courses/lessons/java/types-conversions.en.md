# boolean and type conversions

On the fourth of June 1996 the European rocket Ariane 5 took off for the first time and forty seconds later broke apart in the sky. The investigation traced the cause to a single line of the navigation program: a 64-bit fraction was converted to a 16-bit integer. On the previous rocket the number had always fitted. The new one flew faster, and it did not fit.

That program was written in Ada, but you have type conversions too, on every other line. Some of them Java does by itself, silently. For others it demands confirmation. Let us find out where the border between them lies, and why precisely there.

## boolean, which is not a number

Let us begin with a type that is simple in every way. `boolean` has two values, `true` and `false`. Comparisons produce it; `if` and `while` expect it:

```java run
int age = 17;
boolean adult = age >= 18;
System.out.println(adult);
System.out.println(!adult);

boolean hasTicket = true;
System.out.println(adult && hasTicket);
System.out.println(adult || hasTicket);
```
```output
false
true
false
true
```

The `!` sign flips the value, `&&` means "and", `||` means "or". Logical operators have a lesson of their own.

In C truth is any non-zero number, and because of that you can write `if (x = 5)` there: assign instead of compare, having forgotten the second equals sign. The condition is always true, and people hunt for the mistake for hours. In Java `boolean` is walled off from the numbers: it does not convert to them either by itself or by force.

```java compile-fail
int x = 3;
if (x = 5) {
    System.out.println("Five");
}
```

`incompatible types: int cannot be converted to boolean`. One crack remains: `if (done = true)` compiles if `done` is itself a `boolean`. That is why logical variables are not compared with `true`; you write simply `if (done)`.

Need a number from a logical value? Say so in words: `adult ? 1 : 0`, that is, "if `adult`, then 1, otherwise 0".

> [!NOTE]
> The language does not say how much memory a `boolean` takes. A single bit on its own is awkward for a processor, so in an array HotSpot gives each value a whole byte, and the JVM keeps a local variable as an `int`. To really pack them bit by bit there is the class `BitSet`.

## Upwards: widening

Pour water from a glass into a jug. There is nothing to check: everything that fitted into the smaller vessel fits into the larger one. In the same way Java itself converts a smaller type to a larger one. This is a **widening conversion**:

```text
 byte ──► short ──► int ──► long ──► float ──► double
                     ▲
          char ──────┘
```

You may move along the arrows freely, any number of steps:

```java run
int people = 25;
long manyPeople = people;
double average = people;
int code = 'ї';
System.out.println(manyPeople + " " + average + " " + code);
```
```output
25 25.0 1111
```

`char` stands apart. It has 16 bits, like `short`, but without a sign, so neither of them can hold the other completely. There is one road for both, into `int`.

### The arrow that lies a little

Look at the diagram again. A `long` has 64 bits, and an arrow leads from it to the 32-bit `float`. How can the water from the jug fit into the glass? The magnitude fits, because a `float` reaches 10³⁸. The precision does not:

```java run
int exact = 123_456_789;
float rough = exact;
System.out.println((int) rough);
System.out.println((int) (double) exact);

long id = 9_007_199_254_740_993L;
double asDouble = id;
System.out.println((long) asDouble);
```
```output
123456792
123456789
9007199254740992
```

A `float` has 24 bits of significand, a `double` has 53. A number with more significant bits is rounded, *without any warning at all*. So widening guarantees only that the magnitude will not be spoiled. All the arrows are exact except three: `int → float`, `long → float`, `long → double`.

:::quiz
Which of these assignments will the compiler let through, although the value may change?
- [ ] `int i = 5L;`
- [ ] `double d = 123_456_789;`
- [x] `float f = 123_456_789;`
- [ ] `char c = -1;`
! `int` → `float` is allowed without a cast, yet 24 bits of precision are not enough for nine digits. A `double` holds every `int` exactly. The first and fourth options do not compile: a `long` does not fit into an `int`, and −1 is outside the range of `char`.
:::

## Downwards: narrowing

In the opposite direction water may spill, and Java demands a signed receipt. The receipt is a **cast**: a type in parentheses in front of the value. It means "I know I may lose something".

```java compile-fail
double price = 99.9;
int rounded = price;
```

`incompatible types: possible lossy conversion from double to int`. With `(int) price` everything compiles. But what exactly will happen? That depends on what we are narrowing from.

### An integer into a smaller integer: chopping off bits

The extra high bits are simply thrown away, whatever was in them.

```text
 300 = 00000000 00000000 00000001 00101100
       └──────── dropped ───────┘ └ byte ┘
                                  00101100 = 44
```

```java run
System.out.println((byte) 300);
System.out.println((byte) 200);
System.out.println((int) 5_000_000_000L);
System.out.println((int) (char) -1);
```
```output
44
-56
705032704
65535
```

200 fits into eight bits, but the highest bit now means a minus, so we get 200 − 256 = −56.

### A fraction into an integer: cut off and hit the wall

The fractional part is dropped, that is, rounding goes towards zero. And if the number is too large? Here Java behaves differently than it does with integers: it stops at the limit. This is called **saturation**.

```java run
System.out.println((int) 3.99);
System.out.println((int) -3.99);
System.out.println((int) 1e20);
System.out.println((int) Double.NEGATIVE_INFINITY);
System.out.println((int) Double.NaN);
System.out.println(Math.round(3.99));
```
```output
3
-3
2147483647
-2147483648
0
4
```

`NaN` becomes zero because there is no better answer. Hence a trap: after `(int)` a spoiled calculation will pass itself off as a perfectly respectable zero. Check for `NaN` *before* the cast. And if you need rounding to the nearest integer, take `Math.round`: it takes a half upwards, and for a `double` it returns a `long`.

> [!DEEP]
> A fraction is converted to `byte`, `short` or `char` in two steps: first with saturation to `int`, then by chopping off bits. So `(byte) 1e10` equals −1: the first step gives 2147483647, whose lower eight bits are all ones. The second step destroyed the saturation of the first.

> [!TIP]
> There is a cast with a check: `Math.toIntExact(someLong)` returns an `int` or throws an `ArithmeticException` if the value does not fit. But a check alone is not enough. On Ariane 5 an exception did in fact occur, but nobody handled it: both navigation computers, the main one and the backup running the same program, simply switched off. Detecting a loss is not enough; you also have to decide what to do next.

## Numeric promotion

Here is a line that surprises everyone:

```java compile-fail
byte a = 10;
byte b = 20;
byte sum = a + b;
```

Thirty fits into a `byte` perfectly well, and the compiler says `possible lossy conversion from int to byte`. Where did `int` come from? Before an arithmetic operation Java brings both operands to a common type, following the rule of **numeric promotion**:

1. if one of the operands is a `double`, the other becomes a `double`;
2. otherwise, if one is a `float`, the other becomes a `float`;
3. otherwise, if one is a `long`, the other becomes a `long`;
4. otherwise *both* become `int`.

By the fourth point `byte + byte`, `short * short` and `char + char` always give an `int`. The virtual machine itself is built that way: there is an `iadd` instruction for `int` and no separate one for `byte`. The benefit is obvious too, because the sum of two bytes very easily goes beyond 127.

Then why can you write `byte a = 10;`, when 10 is an `int` as well? For **constants** there is a concession: the compiler sees the value, checks that it fits, and allows it. `byte b = 200;` will not pass. The sum of the variables `a + b` is not a constant.

The same rule explains a familiar trap with division:

```java run
int correct = 7;
int total = 8;
System.out.println(correct / total * 100);
System.out.println((double) correct / total * 100);
System.out.println((double) (correct / total) * 100);
```
```output
0
87.5
0.0
```

In the first line both operands are `int`, so 7 / 8 gives 0. In the second the cast applies to `correct`: it binds more tightly than division, and the second operand follows suit by rule 1. In the third the fraction arrived too late: the parentheses had already calculated an integer 0.

### A hidden cast

Compare `sum = sum + 1` and `sum += 1`. They seem to be the same thing, only shorter. Not quite:

```java run
byte level = 100;
level += 100;
System.out.println(level);

int salary = 1000;
salary *= 1.5;
salary += 0.9;
System.out.println(salary);
```
```output
-56
1500
```

The compound operators `+=`, `*=` and the rest have a *built-in cast*. `level += 100` expands to `level = (byte) (level + 100)`. The compiler would have stopped `level = level + 100`, while the short form loses data silently. And the ninety kopiykas that were never added to the salary vanished just as silently.

:::quiz
After `int n = 10; n -= 0.1;` what is `n`?
- [ ] 10
- [x] 9
- [ ] 9.9
- [ ] The code does not compile
! Expand it: `n = (int) (n - 0.1)`, that is, `(int) 9.9`. A cast does not round, it drops the fraction, so the result is 9. It cannot be fractional, since the variable is an `int`, and there is no compilation error precisely because of the hidden cast.
:::

## What type a literal has

Conversions begin with the first value in an expression, so you need to know the type of the numbers in your code:

| Literal | Type |
|---|---|
| `5`, `0xFF`, `0b11` | `int` |
| `5L` | `long` |
| `5.0`, `5e3`, `5d` | `double` |
| `5.0f`, `5f` | `float` |
| `'5'` | `char` |
| `"5"` | `String` |

That is why `float f = 1.5;` does not compile: 1.5 is a `double`, and you cannot go down without a receipt. We write `1.5f`.

## Text and numbers

The string `"42"` and the number 42 are things of a different nature. Two code units numbered 52 and 50 have to be *read* as a number. The cast `(int) "42"` will not help here; this is a job for a method:

```java run
int count = Integer.parseInt("42");
double price = Double.parseDouble("3.5");
int hex = Integer.parseInt("ff", 16);
System.out.println(count * price);
System.out.println(hex);

String text = String.valueOf(count);
System.out.println(text + text);
```
```output
147.0
255
4242
```

The second parameter of `parseInt` is the base of the number system. In the opposite direction there is `String.valueOf`, as well as the familiar `"" + count`.

What if the string does not contain a number? Inventing an answer would be dishonest, so the method throws a `NumberFormatException`:

```java run jvm throws
String input = "12 UAH";
int amount = Integer.parseInt(input);
System.out.println(amount);
```
```output
Exception in thread "main" java.lang.NumberFormatException:
    For input string: "12 UAH"
    at java.base/java.lang.Integer.parseInt(Integer.java)
    at SnippetRunner.main(SnippetRunner.java:18)
```

`parseInt` is finicky: it forgives neither a space at the beginning, nor a number that does not fit into an `int`, nor an empty string. And `Double.parseDouble` expects a point whatever the phone's language, so `"3,5"` is not a number to it. Anything a person types may be wrong, so such calls are wrapped in a `try`:

```java run
String[] inputs = {"15", " 15", "3000000000", "", "-7"};
int sum = 0;
for (String s : inputs) {
    try {
        sum += Integer.parseInt(s.trim());
    } catch (NumberFormatException e) {
        System.out.println("Skipping: [" + s + "]");
    }
}
System.out.println("Sum: " + sum);
```
```output
Skipping: [3000000000]
Skipping: []
Sum: 23
```

The `try`/`catch` construct says: try this, and if such an exception happens, do that. It is covered in detail in the chapter on exceptions. The method `trim` removes spaces from the ends, and it is what saved the second element.

> [!WARNING]
> `Boolean.parseBoolean` works differently: it never throws an exception. Anything that is not the word `true` (in any letter case) it takes for `false`. `parseBoolean("yes")` returns `false`, and you will never find out about a typo in your settings.

:::exercise Test score
The method `percent` receives two strings: the number of correct answers and the total number of questions. It must return the percentage, *rounded to the nearest integer*, as text with a `%` sign.

- The strings may have spaces at the ends.
- If either string is not an integer, or the total is not positive, return `error`.

@hint It is convenient to put both `parseInt` calls and the check for zero into one `try`.
@hint The division must be fractional: `100.0 * correct / total`.
@hint `Math.round` returns a `long`, which you can join to `"%"` straight away.

```java starter
public class Main {
    static String percent(String correctText, String totalText) {
        // TODO: parse the strings, calculate, handle errors
        return "?";
    }

    public static void main(String[] args) {
        System.out.println(percent("7", "8"));
        System.out.println(percent(" 1 ", "3"));
        System.out.println(percent("10", "10"));
        System.out.println(percent("five", "10"));
        System.out.println(percent("0", "0"));
    }
}
```
```java solution
public class Main {
    static String percent(String correctText, String totalText) {
        try {
            int correct = Integer.parseInt(correctText.trim());
            int total = Integer.parseInt(totalText.trim());
            if (total <= 0) {
                return "error";
            }
            return Math.round(100.0 * correct / total) + "%";
        } catch (NumberFormatException e) {
            return "error";
        }
    }

    public static void main(String[] args) {
        System.out.println(percent("7", "8"));
        System.out.println(percent(" 1 ", "3"));
        System.out.println(percent("10", "10"));
        System.out.println(percent("five", "10"));
        System.out.println(percent("0", "0"));
    }
}
```
```output
88%
33%
100%
error
error
```
:::

## Summary

- `boolean` does not convert to numbers and does not arise from them. Thanks to that, `if (x = 5)` does not compile.
- Widening happens by itself, narrowing needs a cast. Widening to `float` and `double` can lose the precision of an integer.
- Integers are narrowed by dropping bits, fractions by dropping the fractional part and saturating; `NaN` becomes zero.
- Arithmetic on `byte`, `short` and `char` always gives an `int`. The type of the result is decided by the operands, not by the variable on the left.
- `+=` and its kin hide a cast inside.
- Text is turned into a number by the `parse` methods, and they throw a `NumberFormatException`.

One last gap remains. Neither `long` nor `double` can calculate the factorial of a hundred or a bank balance to the last kopiyka. For that Java has types without limits, and they are waiting in the next lesson.
