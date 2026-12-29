# Characters and encodings

You wrote a letter that began with "Привіт", the Ukrainian for "Hi", and this is what your friend received:

```java run
byte[] sent = "Привіт".getBytes(StandardCharsets.UTF_8);
String received = new String(sent, Charset.forName("windows-1251"));
System.out.println(received);
System.out.println(received.length());
```
```output
РџСЂРёРІС–С‚
12
```

Not a single byte was lost or changed on the way. Something subtler went wrong: the *agreement* on what those bytes mean. Such text even has a name, the Japanese word **mojibake** ("character transformation"), because countries with several incompatible encodings saw it every day. Ukraine saw it too, and still does in old subtitles and CSV files.

## Character, code, bytes

In the chapter on types we already established that Unicode gives every character a number, a *code point*. The letter "ї" has the number U+0457, and there Unicode considers its job done. How to write that number down in bytes is decided by a **character encoding**, represented in Java by the class `Charset`.

```java run
String text = "Aї€";
for (String name : List.of("UTF-8", "UTF-16BE", "windows-1251",
        "US-ASCII")) {
    StringBuilder line = new StringBuilder(name + ":");
    for (byte b : text.getBytes(Charset.forName(name))) {
        line.append(String.format(Locale.ROOT, " %02x", b));
    }
    System.out.println(line);
}
```
```output
UTF-8: 41 d1 97 e2 82 ac
UTF-16BE: 00 41 04 57 20 ac
windows-1251: 41 bf 88
US-ASCII: 41 3f 3f
```

The same string of three characters gave four different sets of bytes.

- **UTF-8** spends 1 to 4 bytes per character. Latin letters and digits take one byte and coincide with ASCII, Cyrillic takes two, the euro sign three, emoji four.
- **UTF-16** spends two or four bytes. Those bytes also have to be put in some order, hence the BE and LE variants.
- **windows-1251** and the whole old family of single-byte encodings give exactly one byte per character. Such an encoding has at most 256 characters, so Cyrillic fitted in, while Greek or Chinese did not.
- **US-ASCII** knows 128 characters. It has no way at all to write our "ї" and "€", and Java put `3f`, a question mark, in their place.

Look at the last line once more, because it describes a loss rather than a misunderstanding. The mojibake from the start of the lesson can be cured: turn the string back into windows-1251 bytes and read them as UTF-8. Question marks, on the other hand, will never tell anyone what they used to be. `getBytes` replaces unknown characters silently, without an exception.

> [!NOTE]
> UTF-8 has won: today the overwhelming majority of web pages are served in it, and it is the default for JSON, Android and modern editors. If the choice is yours, take UTF-8 and think no further. You will need other encodings only for old data and other people's systems.

### Why UTF-8 is easy to recognise

In UTF-8 the first byte of a character says how many bytes follow it, and continuation bytes always begin with the bits `10`:

```text
U+0000…U+007F     0xxxxxxx
U+0080…U+07FF     110xxxxx 10xxxxxx
U+0800…U+FFFF     1110xxxx 10xxxxxx 10xxxxxx
U+10000…U+10FFFF  11110xxx 10xxxxxx 10xxxxxx 10xxxxxx
```

Let us check it on "ї": 0x457 in binary is `100 0101 0111`, which is 11 bits. The first five (`10001`) go into the first byte, `110 10001`, and the remaining six (`010111`) into the second, `10 010111`. We get `d1 97`, as in the output above. Random text in another encoding almost never falls into this pattern, so UTF-8 can be recognised with high confidence. Telling windows-1251 from KOI8-U by the bytes, however, cannot be done reliably: nearly every byte is legal in both.

:::quiz
The string "Привіт" was converted to bytes with `US-ASCII` and then back to a string. Can the original be restored?
- [ ] Yes, if you read the bytes as UTF-8
- [ ] Yes, the bytes are the same, only their interpretation is wrong
- [x] No, all six letters became the same byte `3f`
- [ ] No, because `getBytes` threw an exception
! ASCII has no Cyrillic, so every letter was replaced with `?`. The information disappeared while *writing*. Compare that with mojibake, where the bytes are right and the mistake happened while *reading*: that one can be fixed.
:::

## Reader and Writer

`InputStream` hands over bytes. For text we need someone who knows the encoding and hands over characters. That is the second pair of abstract classes:

| | Bytes | Characters |
|---|---|---|
| Read | `InputStream` | `Reader` |
| Write | `OutputStream` | `Writer` |
| In memory | `ByteArrayInputStream` | `StringReader` |
| | `ByteArrayOutputStream` | `StringWriter` |
| Buffered | `BufferedInputStream` | `BufferedReader` |

The methods are nearly the same: `read()` in `Reader` returns an `int` as well, only the range is wider, 0–65,535, and the end is the same −1.

A bridge connects the two worlds: `InputStreamReader` takes bytes and hands over characters, `OutputStreamWriter` does the opposite. Both accept the encoding in the constructor:

```text
file ──bytes──► InputStreamReader ──chars──► BufferedReader
                (UTF-8 lives here)           (lines are here)
```

Why have a separate class if you can read a portion of bytes and call `new String(...)`? Because portions have no respect for character boundaries. "Мрія" ("dream") has four letters of two bytes each:

```java run jvm
byte[] data = "Мрія".getBytes(StandardCharsets.UTF_8);
System.out.println(data.length + " bytes");

var in = new ByteArrayInputStream(data);
StringBuilder naive = new StringBuilder();
byte[] part;
while ((part = in.readNBytes(3)).length > 0) {
    naive.append(new String(part, StandardCharsets.UTF_8));
}
System.out.println("naive:   " + naive);

Reader reader = new InputStreamReader(
        new ByteArrayInputStream(data), StandardCharsets.UTF_8);
StringBuilder right = new StringBuilder();
int c;
while ((c = reader.read()) != -1) right.append((char) c);
System.out.println("Reader:  " + right);
```
```output
8 bytes
naive:   М��ія
Reader:  Мрія
```

The letter "р" was cut in half: one of its bytes ended up at the end of the first portion, the other at the start of the second. On their own they mean nothing, and the decoder replaced each with the character `�` (U+FFFD, the replacement character). `InputStreamReader`, by contrast, holds on to the unfinished start of a character until the next portion. Bugs like this are especially treacherous because test data in Latin letters never shows them.

And what does a reader do with bytes that are not valid UTF-8 at all? `InputStreamReader` silently puts in the same `�`. The methods of the `Files` class (`readString`, `newBufferedReader`, `lines`) are stricter: they throw a `MalformedInputException` (the stream from `lines` wraps it in an `UncheckedIOException`), and a damaged file does not go unnoticed.

### The default encoding

For many years `new FileReader("a.txt")` and `text.getBytes()` without an argument used the encoding of the operating system: UTF-8 on Linux, windows-1251 on a Ukrainian Windows. A program that worked for its developer broke for the customer. Since Java 18 (JEP 400) the default is UTF-8 everywhere, and on Android it always was.

Still, the code may end up on an older version, and whoever reads it is not obliged to remember the history. So stating the encoding explicitly remains a good habit. The only thing worse than a missing argument is the string `"UTF8 "` with a stray space: constants from `StandardCharsets` are checked by the compiler, while `Charset.forName` throws an `UnsupportedCharsetException` or an `IllegalCharsetNameException` only at run time.

## Reading line by line

Text is convenient to process in lines. `BufferedReader` is there for that: `readLine()` returns a line *without* its line terminator, and `null` at the end of the stream. It understands `\n`, `\r\n` and `\r` alike, so files from Windows cause no trouble. The `lines()` method gives you the same thing as a stream:

```java run
String csv = "city;people\r\nLviv;717\nOdesa;1010\nLutsk;215";

try (var reader = new BufferedReader(new StringReader(csv))) {
    String header = reader.readLine();
    System.out.println("columns: " + header);
    int total = reader.lines()
            .map(line -> line.split(";"))
            .mapToInt(cells -> Integer.parseInt(cells[1]))
            .sum();
    System.out.println("total: " + total + " thousand");
}
```
```output
columns: city;people
total: 1942 thousand
```

`lines()` is lazy, like every stream: lines are read one at a time, and a gigabyte file will pass through a small heap. That works only while the `reader` is open, though. Return such a stream from a method whose `try` has already closed the reader, and you get an `UncheckedIOException` saying `Stream closed`.

> [!WARNING]
> `readLine()` has no length limit. If the data comes from a stranger over the network, a "line" may turn out to be a gigabyte long without a single `\n`. For the network we will later write a read with a limit.

### Scanner or BufferedReader

You know `Scanner` from the chapter on loops. It reads lines too, so why two classes? They solve different problems.

- `Scanner` splits text into tokens and converts them to numbers, relying on regular expressions and the locale. Convenient for small input, but noticeably slower.
- `BufferedReader` can only hand over lines, but it does so quickly. The parsing is left to you.

And two traps of `Scanner`. After `nextInt()` the end of the line stays unread, so the next `nextLine()` returns an empty string. It also **swallows** `IOException`: if reading broke off, `hasNextLine()` simply says `false`, as though the data had run out. The real cause is available only from the `ioException()` method, which everyone forgets about.

```java run
Scanner in = new Scanner("30\nOlena\n").useLocale(Locale.ROOT);
int age = in.nextInt();
String name = in.nextLine();
System.out.println(age + " [" + name + "]");
System.out.println("[" + in.nextLine() + "]");
```
```output
30 []
[Olena]
```

:::quiz
A program reads a file in parts of 4096 bytes and converts each part with `new String(part, 0, n, UTF_8)`. On English files all is well. What will happen on Ukrainian ones?
- [ ] Nothing bad, provided both sides use UTF-8
- [x] Some letters where two parts meet will turn into `�`
- [ ] There will be twice as many letters
- [ ] The method will throw a `CharacterCodingException`
! A Cyrillic letter takes two bytes, and the border between parts sometimes cuts one in two. And that with the encoding specified correctly! English letters are single-byte, so there is nothing to cut. The `String` constructor does not throw exceptions for bad bytes, it replaces them; you would get a `CharacterCodingException` from a strict `CharsetDecoder` or from `Files.readString`.
:::

## An invisible guest: the BOM

Sometimes a text file starts with three extra bytes, `ef bb bf`. This is the character U+FEFF, the **BOM** (byte order mark). It made sense for UTF-16, where it was used to tell LE from BE. UTF-8 has only one order, so the mark is pointless there, yet some Windows programs, Excel among them, write it all the same.

Java does not remove it from UTF-8. The character is invisible, so the symptoms are mystical:

```java run
byte[] file = "\uFEFFid;name".getBytes(StandardCharsets.UTF_8);
String header = new String(file, StandardCharsets.UTF_8);

String first = header.split(";")[0];
System.out.println(first.equals("id") + " " + first.length());

if (header.startsWith("\uFEFF")) header = header.substring(1);
System.out.println(header.split(";")[0].equals("id"));
```
```output
false 3
true
```

On the screen the column is called `id`, yet the comparison says it is not, and the length is 3 for some reason. If "identical" strings are not equal, print their length or the dump from the previous lesson: it does not know how to lie.

## Curing mojibake

Back to the damaged letter. The bytes were right, they were merely read with the wrong table. So we need to retrace our steps: write the damaged string in *the same wrong* encoding, get the original bytes, and read them correctly.

> [!DEEP]
> Does it always work? Only if the wrong encoding had a character for every byte. In windows-1251, for example, the byte `98` is undefined; it becomes `�` in the wrong reading and turns into `?` on the way back. The letter "И" has the bytes `d0 98` in UTF-8, so it is often the very one that cannot be saved. ISO-8859-1 has no such flaw: all 256 bytes mean something in it, so bytes pass through it there and back without loss.

:::exercise The encoding doctor
Complete the method `repair(String broken)`. The string was damaged like this: UTF-8 bytes were read as windows-1251. The method must return the corrected string, but only if the cure is really needed and possible. If the character `\uFFFD` appears in the string after the repair, it was not damaged in the first place and must be returned unchanged.

@hint Two steps: `broken.getBytes(wrong)` and `new String(bytes, right)`.
@hint Normal Ukrainian text in windows-1251 gives bytes that do not form UTF-8, and the decoder will put in `\uFFFD`.
@hint The check: `fixed.contains("\uFFFD") ? broken : fixed`.

```java starter
import java.nio.charset.*;

public class Main {
    static final Charset WRONG = Charset.forName("windows-1251");

    static String repair(String broken) {
        return broken;   // TODO
    }

    public static void main(String[] args) {
        System.out.println(repair("РџСЂРёРІС–С‚"));
        System.out.println(repair("Привіт"));
        System.out.println(repair("Hello"));
        System.out.println(repair("РљРёС—РІ"));
    }
}
```
```java solution
import java.nio.charset.*;

public class Main {
    static final Charset WRONG = Charset.forName("windows-1251");

    static String repair(String broken) {
        byte[] bytes = broken.getBytes(WRONG);
        String fixed = new String(bytes, StandardCharsets.UTF_8);
        return fixed.contains("\uFFFD") ? broken : fixed;
    }

    public static void main(String[] args) {
        System.out.println(repair("РџСЂРёРІС–С‚"));
        System.out.println(repair("Привіт"));
        System.out.println(repair("Hello"));
        System.out.println(repair("РљРёС—РІ"));
    }
}
```
```output
Привіт
Привіт
Hello
Київ
```
:::

## Summary

- An encoding determines which bytes a character is written with. The bytes themselves do not say which encoding produced them.
- A wrong encoding while reading gives mojibake, which can often be repaired; while writing, characters are lost for good.
- `InputStreamReader` and `OutputStreamWriter` connect bytes and characters. Do not cut bytes into portions by hand: the border may run through the middle of a character.
- `BufferedReader` hands over lines quickly; `Scanner` is slower, parses tokens and hides input errors.
- State `StandardCharsets.UTF_8` explicitly, and remember that files from elsewhere may start with a BOM.

The word "buffer" has flashed by several times now as though it explained itself. It is time to find out what it saves us from, and to put a number on it.
