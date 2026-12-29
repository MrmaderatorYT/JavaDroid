# Regular expressions

Check whether a string looks like the date `2026-12-31`. A simple task, isn't it?

```java run
String s = "2026-12-31";

boolean ok = s.length() == 10 && s.charAt(4) == '-' && s.charAt(7) == '-';
for (int i = 0; i < s.length() && ok; i++) {
    if (i != 4 && i != 7 && !Character.isDigit(s.charAt(i))) ok = false;
}
System.out.println(ok);
System.out.println(s.matches("\\d{4}-\\d{2}-\\d{2}"));
```
```output
true
true
```

The first way honestly goes through the characters. It works, but to understand *what exactly* it checks, you have to run the code in your head. The second way goes through nothing. It **describes** what the string looks like: four digits, a hyphen, two digits, a hyphen, two digits. The going through is done by the library.

Such a description is called a **regular expression**, or regex for short. It is a small language with a syntax of its own. Java, Python, text editors and the command line all understand it. The dialects differ a little, but the core is the same everywhere, so you only need to learn it once.

## The alphabet

Most characters in an expression stand for themselves: `cat` finds "cat". The rest have a special meaning:

| Notation | What it matches |
|---|---|
| `.` | any single character except a line ending |
| `\d`, `\D` | a digit; anything but a digit |
| `\s`, `\S` | a space, a tab, a new line; everything else |
| `\w` | a "word character": a Latin letter, a digit or `_` |
| `[aeiou]` | one character from the list |
| `[a-z_-]` | one character from a range or a list |
| `[^,;]` | one character that is **not** in the list |
| `x?` | zero times or once |
| `x*` | zero or more times |
| `x+` | one or more times |
| `x{2,4}` | from two to four times |
| `a\|b` | either `a` or `b` |
| `( … )` | a group: part of the expression as a whole |
| `^`, `$` | the start and the end of the text (`$` also matches before a final `\n`) |

The marks for quantity are called **quantifiers**, and they apply to whatever stands immediately before them. In the expression `ha+` only the letter `a` repeats; for the whole thing to repeat you need a group: `(ha)+`.

### Why there are two backslashes

In the text of an expression we write `\d`, but in code `"\\d"`. The thing is that the string has two readers. First `javac` parses the literal, and for it `\` starts a sequence of its own, as in `\n`. Writing `\\` tells the compiler: there is just one backslash here. And it is this string, with one backslash, that reaches the regular expressions:

```text
in code          in memory        meaning
"\\d"       →    \d          →    a digit
"\\."       →    \.          →    precisely a dot
"\\\\"      →    \\          →    precisely a backslash
```

The last case looks comical but is logical: to find one backslash, you have to escape it for the expression (`\\`), and then each of the two for the compiler. When the text comes from a user and has to be searched for literally, do not escape it by hand; there is `Pattern.quote(text)` for that.

## Pattern and Matcher

The method `String.matches` is convenient, but it parses the expression anew each time. For real work there are two classes in the package `java.util.regex`:

- `Pattern` is a parsed expression. It is immutable; you create it once and use it as often as you like.
- `Matcher` is a search with that expression in one particular text. It remembers where it stopped.

```java run jvm
Pattern number = Pattern.compile("\\d+");
Matcher m = number.matcher("Train 91, coach 7, berth 24");

while (m.find()) {
    System.out.println(m.group() + " at position " + m.start());
}

System.out.println(number.matcher("91").matches());
System.out.println(number.matcher("Train 91").matches());
System.out.println(number.matcher("Train 91").find());
```
```output
91 at position 6
7 at position 16
24 at position 25
true
false
true
```

The most common confusion is hiding here:

- `matches()` asks: does the **whole** text, from start to end, fit the expression?
- `find()` asks: is there a fitting piece **somewhere** in the text? Each further call searches on from there.

To validate an entered value you need `matches`; to search in a text, `find`. Mix them up, and a PIN check with the expression `\d{4}` through `find` will approve `abc1234xyz` too.

:::quiz
The expression `[0-9]{4}` is applied to the text `Year 20265`. What do `matches()` and `find()` return on two new `Matcher` objects?
- [x] `matches()` gives `false`, `find()` gives `true`
- [ ] Both `false`, because there are five digits, not four
- [ ] Both `true`
- [ ] `matches()` gives `true`, `find()` gives `false`
! `matches` demands that the whole text consist of exactly four digits. `find` is content with four digits anywhere and finds `2026`: the expression says nothing about what may stand next to them. If a fifth digit is unacceptable, you have to describe that.
:::

## Groups: getting the parts out

Finding a date is not enough; we want the year, the month and the day separately. Parentheses not only unite, they also **remember** what fell into them. Groups are numbered by their opening parentheses, starting from one, and group 0 is the whole match.

```java run
Pattern date = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
Matcher m = date.matcher("Release 2026-12-31, fallback 2027-01-15");

while (m.find()) {
    int year = Integer.parseInt(m.group(1));
    System.out.println(m.group(0) + ": year " + year + ", day " + m.group(3));
}

String text = "Release 2026-12-31";
System.out.println(text.replaceAll("(\\d+)-(\\d+)-(\\d+)", "$3.$2.$1"));
```
```output
2026-12-31: year 2026, day 31
2027-01-15: year 2027, day 15
Release 31.12.2026
```

In the replacement string `$1` means "the contents of the first group", so a single line of code turned the date format around.

When there are many groups, numbers become a riddle, and a parenthesis added in the middle shifts everything. Then groups are given **names**: `(?<year>\d{4})`. And if the parentheses are needed only for uniting, you write `(?: … )`, and such a group is not remembered.

Let us apply all of this and parse a server log:

```java run
String[] log = {
    "12:04:31 INFO  [http] GET /index.html 200",
    "12:04:32 ERROR [db] Connection lost: timeout after 3000 ms",
    "who knows what",
    "12:04:35 WARN  [http] Slow response",
};

Pattern line = Pattern.compile(
        "(?<time>\\d{2}:\\d{2}:\\d{2}) "
        + "(?<level>[A-Z]+) +"
        + "\\[(?<module>[a-z]+)\\] "
        + "(?<message>.*)");

for (String entry : log) {
    Matcher m = line.matcher(entry);
    if (!m.matches()) {
        System.out.println("?? " + entry);
    } else if (!m.group("level").equals("INFO")) {
        System.out.println(m.group("module") + " at " + m.group("time")
                + ": " + m.group("message"));
    }
}
```
```output
db at 12:04:32: Connection lost: timeout after 3000 ms
?? who knows what
http at 12:04:35: Slow response
```

Notice two habits. First, the expression is split over several lines, one part each, so it can be read. Second, we *showed* the line that did not fit instead of swallowing it. Real logs always contain something unexpected.

> [!WARNING]
> The method `group()` may be called only after a successful `find()` or `matches()`. Otherwise you get an `IllegalStateException`. Besides, an optional group that took no part in the match returns `null`, not an empty string.

## Greed and laziness

Let us pull the tags out of a text, that is, everything from `<` to `>`:

```java run
String html = "<b>coffee</b> and <i>tea</i>";

for (String regex : new String[]{"<.+>", "<.+?>", "<[^>]+>"}) {
    Matcher m = Pattern.compile(regex).matcher(html);
    StringBuilder found = new StringBuilder();
    while (m.find()) found.append(m.group()).append("  ");
    System.out.println(regex + "   " + found);
}
```
```output
<.+>   <b>coffee</b> and <i>tea</i>  
<.+?>   <b>  </b>  <i>  </i>  
<[^>]+>   <b>  </b>  <i>  </i>  
```

The first expression grabbed the whole string in one piece. Quantifiers are **greedy** by default: `.+` first takes everything up to the end and then backs off one character at a time until the rest of the expression matches. The first `>` it meets while backing off is the last one in the string.

A question mark after a quantifier makes it **lazy**: `.+?` takes as little as possible and adds a character at a time until it works out. The third version leaves no room for doubt at all: `[^>]+` says "everything except `>`", so jumping over a bracket is impossible. It is more precise and faster, so choose it wherever you can.

This mechanism of backing off is called **backtracking**. Remember it: in a minute it will show its teeth.

:::quiz
Which expression extracts from the string `name="Ada" city="London"` first `"Ada"` and then `"London"` through successive calls to `find()`?
- [ ] `".*"`
- [ ] `"."`
- [x] `"[^"]*"`
- [ ] `[^"]*`
! The class `[^"]` does not let the match leave the quotes, so each match ends at the nearest one. The greedy `".*"` grabs everything from the first quote to the last, `"."` fits only a single character between quotes, and the fourth version does not require quotes and would find text outside them as well as empty pieces.
:::

## Replacing with a computation

`replaceAll` with `$1` only rearranges pieces. If the new value has to be *computed*, you pass a function instead of a string. This is how to raise every price in a text by ten per cent:

```java run jvm
Pattern price = Pattern.compile("(\\d+) UAH");
String menu = "Borshch 120 UAH, varenyky 90 UAH, uzvar 40 UAH";

String updated = price.matcher(menu).replaceAll(m -> {
    int old = Integer.parseInt(m.group(1));
    return (old + old / 10) + " UAH";
});
System.out.println(updated);

System.out.println("a;  b ;c".split("\\s*;\\s*").length);
String snake = "camelCaseName".replaceAll("([A-Z])", "_$1");
System.out.println(snake.toLowerCase(Locale.ROOT));
```
```output
Borshch 132 UAH, varenyky 99 UAH, uzvar 44 UAH
3
camel_case_name
```

The notation `m -> { … }` is a lambda, a function without a name; there is a separate chapter about them. For now read it as "for each match `m`, run this code and insert the result". This version of the method has existed since Java 9.

The second line shows how `split` cleans up the spaces around a separator at the same time: they become part of the separator itself.

## Cyrillic and \w

There is a trap for everyone whose texts go beyond the English alphabet. Take the Ukrainian word for "hello":

```java run jvm
String word = "привіт";
System.out.println(word.matches("\\w+"));
System.out.println(word.matches("[а-я]+"));
System.out.println(word.matches("\\p{L}+"));
System.out.println(Pattern.compile("(?U)\\w+").matcher(word).matches());
System.out.println("ПРИВІТ".matches("(?iu)привіт"));
```
```output
false
false
true
true
true
```

By default `\w` in Java means only `[a-zA-Z_0-9]`, and to it a Ukrainian word is not a word. The range `[а-я]`, the Cyrillic counterpart of `[a-z]`, does not help either: the letters `і`, `ї`, `є`, `ґ` lie outside it in Unicode. The reliable choice is `\p{L}`, "any letter of any language". Or the flag `(?U)` at the start of the expression, which switches `\w`, `\d`, `\s` and `\b` to the rules of Unicode. For case-insensitive comparison outside the Latin alphabet you need two flags together, `i` and `u`.

> [!NOTE]
> On Android regular expressions are run by another library, ICU, and there `\w` and `\d` always follow the rules of Unicode, while the `U` flag is not supported. The same expression may give different answers on a phone and on a server. `\p{L}` means the same in both. One more difference: on Android a closing brace `}` that should be an ordinary character has to be escaped: `\}`.

## The expression that hangs

Back to backtracking. Usually you do not notice it. But if the text can be divided between the parts of an expression in *many ways*, and in the end there is no match, the mechanism dutifully goes through all of them.

Suppose we need to check a phrase that may be enclosed in quotes. Somebody wrote `(['"]?)(\w+\s?)+\1`: an optional quote, words with spaces, and at the end `\1`, that is, the same thing as in the first group. Let us feed it a string of nothing but letters with an exclamation mark at the end, which the expression does not allow:

```java run jvm
Pattern bad = Pattern.compile("(['\"]?)(\\w+\\s?)+\\1");
Pattern good = Pattern.compile("(['\"]?)\\w+(\\s\\w+)*\\1");

for (int n = 10; n <= 22; n += 4) {
    String text = "a".repeat(n) + "!";
    long start = System.nanoTime();
    boolean first = bad.matcher(text).matches();
    long middle = System.nanoTime();
    boolean second = good.matcher(text).matches();
    long end = System.nanoTime();
    System.out.println(n + " letters: " + (middle - start) / 1000 + " µs vs "
            + (end - middle) / 1000 + " µs, " + first + " " + second);
}
```
```output any
10 letters: 937 µs vs 11 µs, false false
14 letters: 1410 µs vs 4 µs, false false
18 letters: 14191 µs vs 4 µs, false false
22 letters: 99183 µs vs 41 µs, false false
```

Every added letter *doubles* the work, so four letters mean sixteen times as many checks. (In the first lines the pattern is blurred: the JVM is still warming up and compiling the code.) Continue it yourself: at 40 letters it is hours already, at 60 it is centuries. The cause is the nested quantifiers, `(\w+…)+`. The string `aaaa` can be read as one word, as `a` and `aaa`, as `aa` and `aa`, and so on. Between every two letters there is a choice, "cut or not", so there are 2ⁿ⁻¹ variants. The exclamation mark spoils each of them, but all have to be checked.

The corrected expression leaves no choice: words must be separated by a space, so `aaaa` can be divided in only one way.

This is more than a curiosity. If a server uses such an expression to check what a user has sent, a single request of fifty characters occupies a processor core for months. This attack is called **ReDoS** (regular expression denial of service). Sometimes no attacker is needed: on 2 July 2019 one unfortunate expression in a set of firewall rules used up the processors of Cloudflare's servers all over the world, and a great many sites would not open for 27 minutes.

> [!DEEP]
> Since Java 9 the library remembers the positions from which a loop has already failed, and many classic examples, such as `(a+)+b`, no longer blow up. But this optimisation is switched off when the expression contains a back-reference such as `\1`, and on Android you should not count on it at all. There are engines that do no backtracking whatsoever and guarantee linear time, but in return they do not support `\1`: one of them is the RE2/J library.

How to stay out of the trap:

- avoid a quantifier inside a group that is itself repeated, unless the pieces are separated by something mandatory;
- instead of `.*` write a precise class: `[^"]*`, `[^>]+`;
- limit the length of text from outside *before* checking it.

:::exercise How long we worked
Write a method `totalMinutes` that finds all entries of the form `2h` or `45m` in a text (a number immediately followed by a letter) and returns the sum in minutes. An hour has 60 minutes. Ignore numbers without these letters.

The program prints the result for three strings.

@hint The expression `(\d+)([hm])` gives two groups: the number and the unit.
@hint In a `while (m.find())` loop, check whether `m.group(2).equals("h")`.

```java starter
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Main {
    static int totalMinutes(String text) {
        Pattern entry = Pattern.compile("TODO");
        Matcher m = entry.matcher(text);
        int total = 0;
        // TODO: go through all the matches
        return total;
    }

    public static void main(String[] args) {
        System.out.println(totalMinutes("code 2h 15m, review 45m"));
        System.out.println(totalMinutes("meeting: 1h, 3 people"));
        System.out.println(totalMinutes("day off"));
    }
}
```
```java solution
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Main {
    static int totalMinutes(String text) {
        Pattern entry = Pattern.compile("(\\d+)([hm])");
        Matcher m = entry.matcher(text);
        int total = 0;
        while (m.find()) {
            int value = Integer.parseInt(m.group(1));
            total += m.group(2).equals("h") ? value * 60 : value;
        }
        return total;
    }

    public static void main(String[] args) {
        System.out.println(totalMinutes("code 2h 15m, review 45m"));
        System.out.println(totalMinutes("meeting: 1h, 3 people"));
        System.out.println(totalMinutes("day off"));
    }
}
```
```output
180
60
0
```
:::

## When you do not need a regex

Regular expressions tempt you to solve everything with them. Resist. Checking the beginning of a string is faster and clearer with `startsWith`. For JSON, XML or Java code you need a real parser: those have nesting, and classic regular expressions cannot count brackets of arbitrary depth. At the end of the next chapter we will write such a parser ourselves.

## Summary

- A regular expression describes the shape of a text. In Java a backslash is written twice: the compiler takes one of them.
- `matches()` checks the whole text, `find()` looks for a piece. Create a `Pattern` once.
- Groups extract parts of a match, by number or by name, and can be used in a replacement.
- Quantifiers are greedy; `?` gives the lazy version, but a precise class such as `[^>]+` is better still.
- By default `\w` does not know Cyrillic, and nested quantifiers can hang on a short string.

In the examples and exercises we have been writing methods of our own more and more often without explaining all the rules. Time to put that right: the next chapter is about methods, memory and what really happens during a call.
