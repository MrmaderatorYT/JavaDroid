# Formatting, text blocks and locales

A program works out the bill in a coffee shop. The arithmetic is correct, but you would be ashamed to show this to a customer:

```java run
String[] items = {"Espresso", "Caramel latte", "Tea"};
int[] counts = {2, 1, 10};
double[] prices = {45.0, 82.5, 30.333333};

for (int i = 0; i < items.length; i++) {
    System.out.println(items[i] + " " + counts[i] + " " + prices[i] * counts[i]);
}
```
```output
Espresso 2 90.0
Caramel latte 1 82.5
Tea 10 303.33333
```

The columns jump about, and the cents have now one digit, now five. You could count lengths and paint in the spaces by hand, but somebody did this job long ago. Since the days of C with its `printf`, programmers have used a simple idea: describe a **template** of the string with places for values, and the library fills them in properly. In Java this is the work of `String.format`.

```java run
String[] items = {"Espresso", "Caramel latte", "Tea"};
int[] counts = {2, 1, 10};
double[] prices = {45.0, 82.5, 30.333333};

for (int i = 0; i < items.length; i++) {
    System.out.println(String.format(Locale.ROOT, "%-18s|%3d |%8.2f",
            items[i], counts[i], prices[i] * counts[i]));
}
```
```output
Espresso          |  2 |   90.00
Caramel latte     |  1 |   82.50
Tea               | 10 |  303.33
```

What `Locale.ROOT` is, we will discuss a little later. First let us learn to read those mysterious percent signs.

## Anatomy of a specifier

Every **specifier** begins with `%` and ends with a letter that says *what* to insert. Between them stand optional refinements:

```text
%  -   18        s
│  │   │         └─ conversion: a string
│  │   └─────────── width: at least 18 characters
│  └─────────────── flag: align left
└────────────────── start

%  8  .2  f
│  │  │   └─ a fractional number
│  │  └───── precision: two digits after the point
│  └──────── width: at least 8 characters
└─────────── start
```

Width is a **minimum**. A shorter value is padded with spaces, and a longer one is not cut, it simply sticks out of the column. For strings it is precision that can cut: `%.5s` takes no more than five characters.

For everyday work you need only a few conversions:

| Specifier | Meaning | Example |
|---|---|---|
| `%s` | anything as text | `cat` |
| `%d` | an integer | `42` |
| `%f` | a fraction, 6 digits by default | `3.141593` |
| `%e` | scientific notation | `1.234560e+04` |
| `%x`, `%X` | a hexadecimal integer | `ff`, `FF` |
| `%c` | a character | `Z` |
| `%b` | a logical value | `true` |
| `%n` | the line ending of this system | |
| `%%` | the percent sign itself | `%` |

Flags stand right after the `%`:

```java run
System.out.println(String.format(Locale.ROOT, "[%5d] [%-5d] [%05d]", 42, 42, 42));
System.out.println(String.format(Locale.ROOT, "[%+d] [%+d] [%(d]", 7, -7, -7));
System.out.println(String.format(Locale.ROOT, "[%,d] [%,.1f]", 1234567, 9876.54));
System.out.println(String.format(Locale.ROOT, "[%08.3f] [%.0f]", 3.14159, 2.7));
System.out.println(String.format(Locale.ROOT, "[%#x] [%08X]", 255, 48879));
System.out.println(String.format(Locale.ROOT, "%2$s, %1$s! Again %2$s.",
        "world", "hello"));
System.out.println(String.format(Locale.ROOT, "Discount %d%%", 15));
```
```output
[   42] [42   ] [00042]
[+7] [-7] [(7)]
[1,234,567] [9,876.5]
[0003.142] [3]
[0xff] [0000BEEF]
hello, world! Again hello.
Discount 15%
```

The last but one example shows argument numbers: `%2$s` means "the second argument as a string". This is a lifesaver in translations, because word order differs between languages while the arguments in the code stay where they are.

The method has two more forms. `System.out.printf(...)` formats and prints at once, but it does **not** end the line itself, so people write `%n` at the end. And `"...".formatted(...)`, since Java 15, is the same as `String.format`, only called on the template itself.

### The compiler will not help here

A template is an ordinary string, and `javac` does not look inside. If a type does not match its specifier, you will only find out at run time:

```java run jvm throws
double total = 100;
System.out.println(String.format("Total: %d UAH", total));
```
```output
Exception in thread "main" java.util.IllegalFormatConversionException: d != java.lang.Double
	at java.base/java.util.Formatter$FormatSpecifier.failConversion
	...
	at SnippetRunner.main(SnippetRunner.java:18)
```

The message reads as "`%d` does not suit a `Double`": `total` is a fraction, and `%d` is only for integers. Too few arguments give a `MissingFormatArgumentException`, while superfluous arguments are silently ignored.

:::quiz
What does `System.out.println(String.format(Locale.ROOT, "[%4d][%.3s]", 123456, "Ukraine"));` print?
- [ ] `[1234][Ukr]`
- [x] `[123456][Ukr]`
- [ ] `[123456][Ukraine]`
- [ ] An exception, because the number does not fit the width
! Width sets a minimum, so a number is never cut: losing digits would be much worse than breaking a column. Precision for `%s`, on the other hand, is a maximum, so three characters of the string remain.
:::

## Locale: when a point becomes a comma

It is time to explain that first argument. Let us run one and the same template with different **locales**. A locale is the set of habits of a particular language and country: how fractions and dates are written, which capital letters correspond to which small ones.

```java run
double pi = 3.14159;
Locale ukrainian = Locale.forLanguageTag("uk-UA");

System.out.println(String.format(Locale.US, "%.2f", pi));
System.out.println(String.format(ukrainian, "%.2f", pi));
System.out.println(String.format(Locale.US, "%,d", 1234567));
System.out.println(String.format(Locale.GERMANY, "%,d", 1234567));
System.out.println(pi);
```
```output
3.14
3,14
1,234,567
1.234.567
3.14159
```

In Ukraine the fractional part is separated by a comma, and Java knows it. Wonderful for a person and ruinous for a machine. Imagine that your program writes coordinates to a file with `String.format("%.4f", x)` *without* a locale. Then the locale of the device is used. On your laptop with English settings everything works, but on the phone of a user in Lviv the file gets `50,4501`. Later something reads it with `Double.parseDouble`, which understands only a point, and the program dies with a `NumberFormatException`. A bug that can be reproduced only "for some users" very often turns out to be the locale.

So ask yourself who is going to read the result:

- **A person**: use that person's locale, `String.format("%.2f", x)` or an explicit `Locale.getDefault()`.
- **A program** (a file, JSON, a request to a server, SQL): always `Locale.ROOT`, a neutral locale in which fractions are written with a point and groups of digits are separated by a comma.

The last line of the example is a reminder that `println` and gluing with `+` pay no attention to the locale: `Double.toString` always writes a point.

> [!NOTE]
> The examples in this textbook have `Locale.ROOT` everywhere, because their output has to be the same on every phone. In a program that shows a customer the total, the user's locale would be the better choice.

## The Turkish letter i

The locale affects more than numbers. Here is a classic trap that quite a few well-known programs have stumbled into:

```java run
Locale turkish = Locale.forLanguageTag("tr");
String command = "QUIT";

System.out.println(command.toLowerCase(Locale.ROOT));
System.out.println(command.toLowerCase(turkish));
System.out.println(command.toLowerCase(turkish).equals("quit"));
System.out.println("title".toUpperCase(turkish));
System.out.println("straße".toUpperCase(Locale.ROOT));
```
```output
quit
quıt
false
TİTLE
STRASSE
```

Look closely at the second line: there is a dotless `ı` in it. In Turkish these are two different letters: `I` is paired with `ı`, and `İ` is paired with `i`. So on a Turkish phone `toLowerCase()` without an argument turns `QUIT` into `quıt`, the comparison fails, and the command "disappears". The last line is instructive too: a change of case can change the **length** of a string.

The rule is the same. For commands, keys, file extensions and everything technical write `toLowerCase(Locale.ROOT)`. For case-insensitive comparison there is `equalsIgnoreCase`, which ignores the locale altogether.

:::quiz
An app saves a temperature to a file with `String.format("%.1f", t)` and reads it with `Double.parseDouble`. What happens on a phone with the Ukrainian locale?
- [ ] Everything works, because `parseDouble` takes the locale into account too
- [ ] The fractional part is silently lost
- [ ] The file is written with a point, because the format `%.1f` does not depend on the locale
- [x] Writing produces a comma, and reading fails with a `NumberFormatException`
! `String.format` without a locale takes the locale of the device and writes `21,5`. `Double.parseDouble` knows nothing of locales and expects only a point. The cure is `String.format(Locale.ROOT, …)` when writing.
:::

## Text blocks

Another nuisance is long texts in code: JSON, SQL, HTML. In an ordinary literal every quotation mark has to be escaped and every line glued to the next:

```java
String json = "{\n" +
        "  \"name\": \"Ada\",\n" +
        "  \"year\": 1815\n" +
        "}\n";
```

This is hard to read and even harder to edit. Since Java 15 there are **text blocks**: a literal between triple quotes, written the way it is going to look.

```java run
String json = """
    {
      "name": "Ada",
      "year": 1815
    }
    """;
System.out.print(json);

String quote = """
    First line
        second, indented""";
System.out.println(quote);
System.out.println(quote.length());
```
```output
{
  "name": "Ada",
  "year": 1815
}
First line
    second, indented
31
```

Where did the four spaces at the beginning of each line go? The compiler distinguishes two kinds of indentation. Some of it is there to make the code look tidy, and it is **incidental**. The rest belongs to the text itself. The rule is this: find the line with the smallest indentation, take away that many spaces from every line, and keep what is left. Blank lines are not taken into account, but the line with the closing quotes does take part:

```text
String s = """
····{              ← indent 4
······"year": 1815 ← indent 6, 2 will remain
····}              ← indent 4
····""";           ← indent 4: the smallest

····  incidental spaces, the compiler removes them
```

If you move the closing quotes to the left, indentation appears in the text. And if you put them right after the last word, as in `quote`, the string will not end with a `\n`. After the opening quotes there must be a line break; you cannot write text straight after them.

There are two special sequences that are useful precisely here:

```java run jvm
String sql = """
    SELECT name, year \
    FROM people \
    WHERE year < %d""".formatted(1900);
System.out.println(sql);

String table = """
    Ada    \s|
    Grace  \s|
    """;
System.out.print(table);
```
```output
SELECT name, year FROM people WHERE year < 1900
Ada     |
Grace   |
```

A backslash at the end of a line says "do not start a new line", so a long query takes three lines in the code and one in memory. And `\s` is an ordinary space that protects itself and the spaces before it: normally the compiler **discards** spaces at the end of every line of a block, because they are invisible in an editor. The ordinary `\n` and `\t` work inside a block too, and quotes need no escaping, except when there are three in a row.

> [!DEEP]
> A text block exists only for the compiler. What gets into the class file is an ordinary string; it lives in the same pool, and `==` between a block and a literal with the same contents gives `true`. What is more, line endings always become `\n`, even if the file was saved on Windows with `\r\n`: otherwise the same program would produce different strings on different computers.

## Building a table

Let us put it all together. You need not guess the width of a column: a template is a string, so it can be built to fit the data.

```java run jvm
String[] cities = {"Kyiv", "Kropyvnytskyi", "Lviv"};
double[] temps = {21.46, 24.0, -3.158};

int width = 0;
for (String city : cities) width = Math.max(width, city.length());

String row = "| %-" + width + "s | %7.1f |%n";
String line = "+" + "-".repeat(width + 2) + "+" + "-".repeat(9) + "+";

System.out.println(line);
for (int i = 0; i < cities.length; i++) {
    System.out.printf(Locale.ROOT, row, cities[i], temps[i]);
}
System.out.println(line);
```
```output
+---------------+---------+
| Kyiv          |    21.5 |
| Kropyvnytskyi |    24.0 |
| Lviv          |    -3.2 |
+---------------+---------+
```

Text is aligned left and numbers right, so that the digits line up under one another. `%.1f` rounds fractions rather than cutting them: 21.46 became 21.5.

> [!TIP]
> `String.format` parses the template anew every time, so it is noticeably slower than a `StringBuilder`. For a screen or a report you will not notice. But if you have hundreds of thousands of lines, put them together with `append`.

:::exercise A till receipt
Complete the method `line`, which returns one line of a receipt by these rules:

- the name of the item: a column 12 characters wide, aligned left, with longer names cut to 12 characters;
- the quantity: an integer 4 characters wide, aligned right;
- the amount (the price times the quantity): 10 characters wide, two digits after the point.

Add nothing between the columns. The decimal separator is a point on any device. `main` prints everything else.

@hint Width and precision can be combined for a string: `%-12.12s`.
@hint `%10.2f` will do for the amount.
@hint Do not forget `Locale.ROOT` as the first argument.

```java starter
import java.util.Locale;

public class Main {
    static String line(String name, int count, double price) {
        // TODO: use String.format
        return name + count + price;
    }

    public static void main(String[] args) {
        System.out.println(line("Bread", 2, 28.5));
        System.out.println(line("Goat cheese (aged)", 1, 310));
        System.out.println(line("Apples", 12, 9.999));
        System.out.println("==========================");
        System.out.printf(Locale.ROOT, "%26.2f%n", 2 * 28.5 + 310 + 12 * 9.999);
    }
}
```
```java solution
import java.util.Locale;

public class Main {
    static String line(String name, int count, double price) {
        return String.format(Locale.ROOT, "%-12.12s%4d%10.2f",
                name, count, count * price);
    }

    public static void main(String[] args) {
        System.out.println(line("Bread", 2, 28.5));
        System.out.println(line("Goat cheese (aged)", 1, 310));
        System.out.println(line("Apples", 12, 9.999));
        System.out.println("==========================");
        System.out.printf(Locale.ROOT, "%26.2f%n", 2 * 28.5 + 310 + 12 * 9.999);
    }
}
```
```output
Bread          2     57.00
Goat cheese    1    310.00
Apples        12    119.99
==========================
                    486.99
```
:::

## Summary

- A specifier is `%`, flags, width, precision and a conversion letter. Width sets a minimum; precision, for strings, a maximum.
- The compiler does not see a mistake in a template; it becomes an exception at run time.
- Format data for people in their locale and data for programs in `Locale.ROOT`. The same goes for `toUpperCase` and `toLowerCase`.
- A text block keeps lines and quotes as they are and removes the common indentation. The position of the closing quotes counts too.

So far we have been putting texts together. Now we will learn to take other people's apart: to find dates, addresses and error codes in them by description rather than by exact match. There is a separate little language for that, regular expressions.
