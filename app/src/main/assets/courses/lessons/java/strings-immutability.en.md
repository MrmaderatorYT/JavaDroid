# String: immutability and the string pool

Almost everyone who learns Java writes something like this one day and spends an hour looking for the mistake:

```java run
String name = "  ada lovelace  ";
name.trim();
name.replace("ada", "Ada");
System.out.println("[" + name + "]");
```
```output
[  ada lovelace  ]
```

We told the string to change twice, and it stayed exactly as it was. The methods are not broken. A string in Java simply **never changes**: the `String` class has not a single method that could rewrite its contents. Every operation creates and returns a **new** string, and we threw that result away. The right way is this:

```java run
String name = "  ada lovelace  ";
name = name.trim();
name = name.replace("ada", "Ada");
System.out.println("[" + name + "]");

String shout = "attention";
String copy = shout;
shout = shout + "!";
System.out.println(shout + " " + copy);
```
```output
[Ada lovelace]
attention! attention
```

The second example shows how a string differs from an array. The variable `copy` first referred to the same object as `shout`. But `shout + "!"` built a new string, while `copy` still holds the old one. With arrays, aliases were dangerous because a change through one name showed up through the other. With strings there is nothing to fear: nobody can change them.

## Why make strings immutable

At first sight it looks wasteful. Yet the designers of Java had at least four serious reasons.

**Security.** A program receives a path to a file, checks that it is allowed to read it, and opens it. If a string could be changed, somebody else holding a reference to the same object could swap the path *between the check and the opening*. An immutable string stays exactly what was checked.

**Sharing.** If nobody can change an object, a single instance can safely be handed out to everyone. The string pool, which we are about to reach, rests on this.

**Hash.** Strings are often keys in dictionaries such as `HashMap`, and those look up a key by its *hash*, a number computed from the contents. If the key changed after insertion, the dictionary would look for it in the wrong place. Besides, since the contents are constant, the hash can be computed once and remembered right inside the object, which is what `String` does.

**Threads.** When several threads read and change shared data at the same time, locks are needed. If there are no changes, no locks are needed either.

> [!NOTE]
> `String` is also declared `final`: you cannot inherit from it. Otherwise somebody would write a "string" that looks ordinary but behaves like a mutable one, and every guarantee would collapse.

## The string pool, or why == sometimes works

The same pieces of text occur hundreds of times in a program: `"OK"`, `"id"`, the empty string. There is no sense in storing each one separately, since immutable objects can be shared. So the JVM keeps a **string pool**: a table in which every text exists in a single copy. All the literals in your code go there by themselves.

```java run
String a = "java";
String b = "java";
String c = new String("java");
String part = "ja";
String d = part + "va";
String e = "ja" + "va";

System.out.println(a == b);
System.out.println(a == c);
System.out.println(a == d);
System.out.println(a == e);
System.out.println(a == d.intern());
System.out.println(a.equals(c) && a.equals(d));
```
```output
true
false
false
true
true
true
```

Let us go line by line.

- `a == b`: two identical literals, one object from the pool.
- `a == c`: the word `new` always creates a new object, even if such text already exists.
- `a == d`: `part` is an ordinary variable, so the string was put together while the program was running, and it does not get into the pool by itself.
- `a == e`: both parts are known at compile time, so `javac` itself glued them into the literal `"java"`.
- `intern()` looks for the same text in the pool and returns the copy from there (or adds it if there is none yet).

```text
variables          heap
┌───┐        ┌─── string pool ──┐
│ a │───────▶│                  │
│ b │───────▶│     "java"       │
│ e │───────▶│                  │
└───┘        └──────────────────┘
┌───┐
│ c │───────▶ "java"   a separate object
│ d │───────▶ "java"   and another one
└───┘
```

The main idea is simple: `==` asks "is it the same object?", while `equals` asks "is it the same text?". You are nearly always interested in the second. Code with `==` is treacherous because with the literals in your tests it *works*, and then a string arrives from a file or the network, and the comparison silently becomes false.

> [!TIP]
> If a variable may be `null`, put the literal first: `"admin".equals(role)`. Then for `null` you get `false` rather than a `NullPointerException`. Two strings, either of which may be `null`, are compared by `Objects.equals(a, b)`.

:::quiz
Which of these expressions is guaranteed to compare the **contents** of the strings `x` and `y` (neither is `null`)?
- [ ] `x == y`
- [ ] `x == y.trim()`
- [ ] `new String(x) == new String(y)`
- [x] `x.equals(y)`
! The `==` operator compares references. It may give `true` for identical literals thanks to the pool, but you cannot rely on that. Two expressions with `new` create two different objects, so the third option is always false.
:::

## Everyday tools

A string is a sequence of `char` values numbered from zero, as in an array. Only here the length is a **method**, `length()`, with parentheses. Some fifteen methods cover most of the daily work:

```java run
String s = "Kyiv — Odesa — Lviv";

System.out.println(s.length() + " " + s.charAt(0));
System.out.println(s.indexOf("Odesa") + " " + s.indexOf("Kharkiv"));
System.out.println(s.indexOf("—") + " " + s.lastIndexOf("—"));
System.out.println(s.substring(7, 12) + "|" + s.substring(15));
System.out.println(s.contains("Lviv") + " " + s.startsWith("Kyiv"));
System.out.println(s.replace("—", "->"));
System.out.println(String.join(", ", "one", "two", "three"));
System.out.println("abc".compareTo("abd") + " " + "Java".equalsIgnoreCase("JAVA"));
```
```output
19 K
7 -1
5 13
Odesa|Lviv
true true
Kyiv -> Odesa -> Lviv
one, two, three
-1 true
```

A few explanations. The method `indexOf` returns −1 if it finds nothing; check for that before passing the number to `substring`. In `substring(7, 12)` the end is not included, so the length of the piece equals the difference, 12 − 7 = 5. And `compareTo` says who comes first: a negative number means the left string, zero means they are equal, a positive number means the right one. What is compared is character codes, so, as we saw with `Arrays.sort`, this is not always alphabetical order.

Java 11 added a few more handy methods:

```java run jvm
String input = "\u2003  hello  \n";
System.out.println("[" + input.strip() + "]");
System.out.println("  ".isBlank() + " " + "  ".isEmpty());
System.out.println("=".repeat(20));
System.out.println("line 1\nline 2\n".lines().count());
```
```output
[hello]
true false
====================
2
```

`strip` does the same as the old `trim`, but by the rules of Unicode. `trim` discards only characters with codes up to 32, and the wide space `\u2003` at the beginning of our string would stop it. In new code use `strip`.

### split: a regular expression lies in wait

The `split` method cuts a string at a separator. As long as the separator is a comma, all is well. Now take an IP address:

```java run
String[] parts = "apple,pear,plum".split(",");
System.out.println(parts.length + " " + Arrays.toString(parts));

System.out.println("192.168.0.1".split(".").length);
System.out.println("192.168.0.1".split("\\.").length);

System.out.println(Arrays.toString("a,,b,,".split(",")));
System.out.println(Arrays.toString("a,,b,,".split(",", -1)));
```
```output
3 [apple, pear, plum]
0
4
[a, , b]
[a, , b, , ]
```

Why zero parts? The argument of `split` is not text but a **regular expression**, in which a dot means "any character". Every character of the address became a separator, only empty parts were left, and `split` drops trailing empty parts by default. For a dot to be a dot, you escape it: `"\\."`. The characters `|`, `*`, `+`, `?`, `(` and a few others behave the same way.

The last two lines show the tail being dropped. For tables in CSV format this is harmful: an empty last column simply disappears. A negative second argument says to keep everything.

> [!WARNING]
> There is a pair of methods with a similar trap. `replace` replaces **all** occurrences of plain text, while `replaceAll` also replaces all of them, but by a regular expression. So `"1.5".replaceAll(".", "0")` gives `000`. We will discuss these expressions in detail in the last lesson of this chapter.

:::quiz
What does `System.out.println("a|b|c".split("|").length);` print, given that `|` means "or" in regular expressions?
- [ ] 3, because the string has two bars
- [ ] 0, as with the dot
- [x] 5, because an empty expression matches between every two characters
- [ ] The program does not compile
! The expression `|` reads as "nothing or nothing", and there is an empty match between any neighbouring characters. The string falls apart into `a`, `|`, `b`, `|`, `c`. To get three parts, write `split("\\|")`.
:::

## What is inside

Up to and including Java 8 a string stored a `char[]` array, two bytes per character. The OpenJDK engineers looked at the memory of real programs and saw two things: strings take up a noticeable part of the heap, and most of them consist of Latin letters, digits and punctuation, for which one byte would do. Half of that memory was storing zeros.

So Java 9 brought **compact strings** (JEP 254). Now there is a `byte[]` inside and a marker for the encoding. Compare a Latin text with a Cyrillic one, the name of Kyiv in Ukrainian:

```text
String "Java"                 String "Київ"
┌──────────────────┐          ┌──────────────────┐
│ coder = LATIN1   │          │ coder = UTF16    │
│ hash  = ...      │          │ hash  = ...      │
│ value = ●        │          │ value = ●        │
└─────────┼────────┘          └─────────┼────────┘
          ▼                             ▼
 [ J ][ a ][ v ][ a ]          [ К  ][ и  ][ ї  ][ в  ]
   4 bytes                       8 bytes
```

If all characters fit into the Latin-1 set (codes up to 255), the string takes one byte per character. If even one does not fit, the whole string switches to two bytes. Cyrillic is not part of Latin-1, so Ukrainian texts gain nothing from this optimisation. Nothing changed on the outside: `charAt` and `length` still count `char` values. Strings on Android have a similar one-byte form, but only for ASCII characters.

> [!DEEP]
> Since every string is two objects, the `String` itself and the array of bytes, even an empty text is not free. On 64-bit HotSpot a `String` object takes 24 bytes, and the array takes a 16-byte header plus the data, rounded up to a multiple of eight. So `"Java"` costs 24 + 24 = 48 bytes for the sake of four letters. A million short strings is tens of megabytes, which is one of the reasons the pool exists.

One more consequence of immutability: `substring` copies the characters it needs into a new array. Once, before Java 7u6, it shared the array with the old string instead. That was fast, but a ten-character snippet could keep an entire megabyte file in memory, and programs "leaked" mysteriously. Copying turned out to be the lesser evil.

:::exercise Initials
Complete the method `initials`, which turns a full name into a signature: the first letters of all words except the last, in upper case with a dot after each, then a space and the last word capitalised. Extra spaces at the beginning, at the end and between words must be ignored. Make the remaining letters of the last word lower case.

For example, `"  taras   hryhorovych SHEVCHENKO "` becomes `T.H. Shevchenko`. If there is only one word, there are no dots: `"lesia"` becomes `Lesia`.

@hint First `trim()`, then `split(" +")`: the expression ` +` means "one or more spaces".
@hint `word.substring(0, 1)` gives the first letter of a word, `word.substring(1)` the rest.
@hint `toUpperCase()` and `toLowerCase()` change the case. Do not forget that they return a new string.

```java starter
public class Main {
    static String initials(String fullName) {
        String[] words = fullName.trim().split(" +");
        // TODO
        return words[0];
    }

    public static void main(String[] args) {
        System.out.println(initials("  taras   hryhorovych SHEVCHENKO "));
        System.out.println(initials("ivan franko"));
        System.out.println(initials("lesia"));
    }
}
```
```java solution
public class Main {
    static String capitalize(String word) {
        return word.substring(0, 1).toUpperCase() + word.substring(1).toLowerCase();
    }

    static String initials(String fullName) {
        String[] words = fullName.trim().split(" +");
        String result = "";
        for (int i = 0; i < words.length - 1; i++) {
            result += words[i].substring(0, 1).toUpperCase() + ".";
        }
        if (!result.isEmpty()) result += " ";
        return result + capitalize(words[words.length - 1]);
    }

    public static void main(String[] args) {
        System.out.println(initials("  taras   hryhorovych SHEVCHENKO "));
        System.out.println(initials("ivan franko"));
        System.out.println(initials("lesia"));
    }
}
```
```output
T.H. Shevchenko
I. Franko
Lesia
```
:::

## Summary

- A string is immutable: methods return a new object, and you have to keep that result.
- Immutability gives you security, sharing, a constant hash and peace of mind in multithreaded programs.
- Literals live in the pool, which is why `==` sometimes matches on them. Compare text only with `equals`.
- `split` and `replaceAll` take a regular expression, `replace` takes plain text.
- Since Java 9 Latin strings take one byte per character, Cyrillic ones two.

In the solution to the exercise we glued a string together in a loop with `+=`. For three words that is nothing, but for a hundred thousand the program suddenly stops to think for a long time. In the next lesson we work out exactly why.
