# char, Unicode and emoji

Let us count the letters in three words. The second is Ukrainian for "hedgehog", and the last consists of a single smiling face.

```java run
System.out.println("Java".length());
System.out.println("Їжак".length());
System.out.println("😀".length());
```
```output
4
4
2
```

There is one character, and `length()` says "two". If you cut a user's name to ten characters and an emoji happens to stand in tenth place, it will be sliced in half and a question mark will appear on the screen. This is not a bug in the library. It is the consequence of a decision taken in the early 90s, when it seemed that 65 thousand characters would be enough for humanity forever.

## There are no letters in a computer

Memory stores numbers. To store text, we have to agree which number means which letter. Such an agreement is called an **encoding**.

In the 1960s the Americans drew up the **ASCII** table: 128 positions, seven bits. It took in Latin letters, digits, punctuation marks and a few control commands. Splendid for English, nothing at all for the rest of the world. A byte has an eighth bit, which means 128 more free places, and every country filled them in its own way. Several tables appeared for Cyrillic alone, and the same letter had different numbers in them. Open a letter written in one encoding using the table of another, and you read "рТЙЧ¦Ф" instead of "Привіт" ("hello").

At the end of the 80s work began on one table shared by all writing systems, **Unicode**. It gives each character a number, a **code point**, written as `U+` and a hexadecimal number:

| Character | Code point | Decimal |
|---|---|---|
| `A` | U+0041 | 65 |
| `ї` | U+0457 | 1111 |
| `€` | U+20AC | 8364 |
| `😀` | U+1F600 | 128512 |

The first 128 numbers match ASCII, so old texts remained valid.

## `char` is a number

When Java was being designed, Unicode promised to fit into 16 bits. So the type `char` was given exactly 16 bits without a sign: from 0 to 65,535. The literal is written in *single* quotes, with one character inside. Double quotes create a `String`, even if there is only one letter in it.

And since a `char` is a number inside, you can calculate with it. The loop below walks through Cyrillic letters:

```java run
char letter = 'A';
System.out.println(letter);
System.out.println((int) letter);
System.out.println(letter + 1);
System.out.println((char) (letter + 1));

for (char c = 'а'; c <= 'е'; c++) {
    System.out.print(c + " ");
}
System.out.println();
```
```output
A
65
66
B
а б в г д е 
```

The third line surprises everyone: a letter plus one gave the number 66. For arithmetic a `char` is converted to `int`, and the result is an `int` too. To see a letter you have to ask for `(char)` explicitly. The loop works because `c++` leaves the type unchanged.

Now look at what is missing from the loop. In the Ukrainian alphabet `ґ` stands between `г` and `д`, and `є` comes after `е`, yet neither is here. The letters `ґ`, `є`, `і`, `ї` lie separately in the table, after the main block. The conclusion is practical: the order in the table **is not** alphabetical order. Ukrainian words sorted by code will come out wrong (so will French or German ones with accents), and for real sorting there is the class `Collator`.

Character arithmetic is useful where the order is guaranteed. The digits from `'0'` to `'9'` go in a row, so the value of a digit is its distance from zero:

```java run
char digit = '7';
System.out.println(digit - '0');
System.out.println(digit + 0);
System.out.println("" + 'O' + 'K');
System.out.println('O' + 'K');
```
```output
7
55
OK
154
```

Compare the first two lines: the character `'7'` has number 55, and we get the number 7 by subtracting. The last two recall the two-faced plus. As long as there is no string on the left, `char` and `char` are added as numbers.

:::quiz
What does `System.out.println((char) ('a' + 2) + "!");` print?
- [ ] `99!`
- [x] `c!`
- [ ] `a2!`
- [ ] The code does not compile
! `'a' + 2` gives the `int` 99, the cast to `char` turns it into the letter `c`, and then the string `"!"` is attached to the character. Without the cast it would be `99!`, because a number would be joined to the string.
:::

## Characters that are not on the keyboard

Some characters are impossible or awkward to write directly in quotes. For them there are **escape sequences**, which begin with a backslash:

| Notation | What it means |
|---|---|
| `\n` | new line |
| `\t` | tab |
| `\"` and `\'` | a quote inside quotes |
| `\\` | the backslash itself |
| `\u0457` | a character by number, four hexadecimal digits |

```java run
System.out.println("C:\\temp\\new");
System.out.println("Look at that: \"\u0407жак\"");
System.out.println('\u20AC');
```
```output
C:\temp\new
Look at that: "Їжак"
€
```

Forget to double the backslash in `"C:\temp\new"`, and the compiler will not object: `\t` and `\n` are perfectly legal. Instead of a path you get text with a tab and a line break. A classic mistake on Windows.

> [!WARNING]
> The compiler replaces `\uXXXX` before it splits the text into words. So `"\u000A"` is not a string with a line break in it but a real break in the middle of a literal, and the code does not compile. For control characters use `\n` and `\"`.

## When 65 thousand ran out

In 1996 Unicode outgrew 16 bits: ancient scripts, rare Chinese characters, later emoji. Space is now set aside up to U+10FFFF, more than a million numbers. But `char` was already everywhere, and widening it would have meant breaking everything ever written. The way out was found in the table itself.

The range from U+D800 to U+DFFF was never assigned to any characters. It was split in half, and an agreement was made: a character that does not fit is written with **two** `char`s, the first from one half, the second from the other. Such a pair is called a **surrogate pair**, and the notation itself is **UTF-16**.

Let us take 😀, U+1F600, and encode it by hand:

```text
0x1F600 - 0x10000 = 0xF600       20 bits remain
0xF600  = 0000111101 1000000000  split them 10 and 10

high 10 bits:  0xD800 + 0x03D = 0xD83D
low 10 bits:   0xDC00 + 0x200 = 0xDE00
```

Ten bits for each half, together 2²⁰ additional characters. The two halves lie in different ranges, so if you pick any `char` at random, you can always tell whether it is an ordinary character, a first half or a second one. Let us check the calculation:

```java run
String smile = "😀";
for (int i = 0; i < smile.length(); i++) {
    char c = smile.charAt(i);
    String hex = Integer.toHexString(c);
    System.out.println(hex + " surrogate: " + Character.isSurrogate(c));
}
int codePoint = smile.codePointAt(0);
System.out.println("U+" + Integer.toHexString(codePoint).toUpperCase(Locale.ROOT));
System.out.println("Characters: " + smile.codePointCount(0, smile.length()));
```
```output
d83d surrogate: true
de00 surrogate: true
U+1F600
Characters: 1
```

So `length()` counts not characters but **`char` units**. For Latin, Cyrillic, Greek and hundreds of other scripts that is the same thing. For emoji it is not. Code points are kept in an `int`, because they no longer fit into a `char`.

### The right way to walk through a string

An ordinary loop with `charAt` cuts pairs in two. If the text may contain emoji, walk by code points:

```java run
String text = "Я♥😀!";
System.out.println("char: " + text.length());

int i = 0;
while (i < text.length()) {
    int cp = text.codePointAt(i);
    System.out.println(i + ": " + new String(Character.toChars(cp)));
    i += Character.charCount(cp);
}
System.out.println(new StringBuilder(text).reverse());
```
```output
char: 5
0: Я
1: ♥
2: 😀
4: !
!😀♥Я
```

The index jumped from 2 to 4 because the emoji takes two places. `Character.charCount` says how far to advance, one or two. And `StringBuilder.reverse` knows about surrogate pairs and does not turn them round. A naive reversal, `char` by `char`, would have broken them.

:::quiz
Names longer than ten `char`s are cut like this: `name.substring(0, 10)`. Why can that spoil the text?
- [ ] `substring` works with bytes, not characters
- [ ] A Cyrillic letter takes two `char`s, so only five letters would be left
- [x] The boundary may fall between the two halves of a surrogate pair
- [ ] `substring` cannot work with code points and throws an exception at the first emoji
! `substring` counts `char`s and cuts a pair without hesitation, leaving a lonely half that means nothing. A Cyrillic letter fits entirely into one `char`, bytes have nothing to do with it, and there is no exception, which is exactly why the bug goes unnoticed for so long.
:::

## UTF-8: another way to write the same numbers

Unicode says *which number* a character has. *How to write* that number in bytes is up to the encoding. UTF-16 spends two bytes on an ordinary letter, even if it is an English `A`. For files and the internet that is wasteful, and there is also confusion about which of the two bytes goes first.

**UTF-8** spends from one to four bytes:

| Code point | Bytes | Example |
|---|---|---|
| up to U+007F | 1 | Latin letters, digits |
| up to U+07FF | 2 | Cyrillic, Greek |
| up to U+FFFF | 3 | `€`, most Chinese characters |
| up to U+10FFFF | 4 | emoji |

```java run
String[] samples = {"A", "ї", "€", "😀"};
for (String s : samples) {
    byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
    byte[] utf16 = s.getBytes(StandardCharsets.UTF_16BE);
    System.out.println(s + " UTF-8: " + utf8.length + ", UTF-16: " + utf16.length);
}
byte[] bytes = "їжак".getBytes(StandardCharsets.UTF_8);
System.out.println(new String(bytes, StandardCharsets.UTF_8));
System.out.println(new String(bytes, StandardCharsets.ISO_8859_1).length());
```
```output
A UTF-8: 1, UTF-16: 2
ї UTF-8: 2, UTF-16: 2
€ UTF-8: 3, UTF-16: 2
😀 UTF-8: 4, UTF-16: 4
їжак
8
```

Any old ASCII file is already valid UTF-8, and that settled the fate of the internet. In the last line we deliberately read the bytes with the wrong encoding and got eight characters of gibberish instead of four letters. The same bytes, a different agreement.

Hence the main rule: **when converting bytes to text or back, always name the encoding**. Without it, versions before Java 18 used the operating system's encoding, and a program that worked for its author would mangle accented letters or Cyrillic at the customer's. Now UTF-8 is the default everywhere, but saying it explicitly does no harm.

> [!DEEP]
> Purely Latin text in UTF-16 is half zeros. Since Java 9 HotSpot has stored strings more cleverly (JEP 254, compact strings): if every character fits into one byte, it uses half as many bytes, and one additional field remembers which variant was chosen. Cyrillic is not covered by the one-byte variant. None of this affects how `length()` or `charAt` behave. ART has done something similar since Android 8, for ASCII only.

## When even a code point is not yet a character

Unfortunately, the story does not end with code points. The letter `ї` can be written with one point, U+0457, or with two: `і` and a separate mark, "two dots above the preceding letter", U+0308. On screen there is no difference:

```java run
String one = "\u0457";
String two = "\u0456\u0308";
System.out.println(one + " " + two);
System.out.println(one.equals(two));
System.out.println(two.length());

String fixed = java.text.Normalizer.normalize(two, java.text.Normalizer.Form.NFC);
System.out.println(one.equals(fixed));
```
```output
ї ї
false
2
true
```

Two passwords that look alike did not match, a search did not find a word. This happens with the names of files created on macOS. **Normalisation** reduces the different notations to one: the form `NFC` glues a letter to its marks, `NFD` takes them apart. When comparing text from different sources, normalise it first.

Emoji went further still. The family 👨‍👩‍👧 is three separate faces joined by the invisible character U+200D, and a skin tone is added with one more code point. What a person sees as a single sign is called a **grapheme**, and it may consist of many code points. Counting graphemes in the general case is hard; there are `java.text.BreakIterator` and special libraries for it. For now it is enough to know that there are three levels:

```text
grapheme (what the eye sees)      👨‍👩‍👧          1
  code points (Unicode numbers)   👨 + 👩 + 👧   5
    char (UTF-16 units)                         8
```

The five code points are three faces and two invisible joiners. The eight `char`s are three pairs and those same two joiners.

:::exercise Caesar cipher
Julius Caesar shifted every letter of a message by a few positions. Complete the method `shift`, which shifts *capital Latin* letters `key` positions forward in a circle: after `Z` comes `A` again. All other characters stay as they are.

The program prints the encrypted text and then decrypts it with a negative key.

@hint A letter's number in the alphabet is `c - 'A'`, from 0 to 25. That is what to work with.
@hint Movement in a circle, for a negative shift too: `Math.floorMod(number + key, 26)`.
@hint To get back to a letter, add `'A'` and cast the result: `(char) ('A' + ...)`.

```java starter
public class Main {
    static char shift(char c, int key) {
        if (c < 'A' || c > 'Z') {
            return c;
        }
        return c; // TODO
    }

    static String apply(String text, int key) {
        StringBuilder result = new StringBuilder();
        for (char c : text.toCharArray()) {
            result.append(shift(c, key));
        }
        return result.toString();
    }

    public static void main(String[] args) {
        String secret = apply("VENI, VIDI, VICI! XYZ", 3);
        System.out.println(secret);
        System.out.println(apply(secret, -3));
    }
}
```
```java solution
public class Main {
    static char shift(char c, int key) {
        if (c < 'A' || c > 'Z') {
            return c;
        }
        return (char) ('A' + Math.floorMod(c - 'A' + key, 26));
    }

    static String apply(String text, int key) {
        StringBuilder result = new StringBuilder();
        for (char c : text.toCharArray()) {
            result.append(shift(c, key));
        }
        return result.toString();
    }

    public static void main(String[] args) {
        String secret = apply("VENI, VIDI, VICI! XYZ", 3);
        System.out.println(secret);
        System.out.println(apply(secret, -3));
    }
}
```
```output
YHQL, YLGL, YLFL! ABC
VENI, VIDI, VICI! XYZ
```
:::

## Summary

- A `char` is a 16-bit number without a sign, the number of a UTF-16 unit. In arithmetic it becomes an `int`.
- Characters above U+FFFF, emoji among them, take two `char`s. The full number of a character is kept in an `int`.
- `length()` counts `char`s, `codePointCount` counts code points. What the eye sees may consist of several code points.
- UTF-8 and UTF-16 are different ways to write the same numbers. When converting bytes to text, name the encoding.
- Text that looks the same may be written differently; normalisation comes to the rescue.

We have already seen several times how types flow into one another: `char` into `int`, `int` into `long`. In the next lesson we gather all the rules of these conversions together and meet `boolean`, which does not convert into anything.
