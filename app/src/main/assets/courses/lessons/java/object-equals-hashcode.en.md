# equals and hashCode

You are writing a game on a square grid and want to remember where the treasure is buried. You make a `Point` class, put the treasure into a dictionary under its coordinates, and later look it up by *the same* coordinates:

```java run
import java.util.HashMap;
import java.util.Map;

public class Main {
    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }
    }

    public static void main(String[] args) {
        Map<Point, String> treasures = new HashMap<>();
        treasures.put(new Point(3, 5), "chest");

        System.out.println(treasures.get(new Point(3, 5)));
        System.out.println(new Point(3, 5).equals(new Point(3, 5)));
    }
}
```
```output
null
false
```

`HashMap` is a dictionary of key → value pairs; we will take it apart properly in the chapter on collections. The treasure has not gone anywhere. Java simply does not consider two `Point(3, 5)` objects to be the same, and formally it is right: we never said what "the same" means for points. In this lesson we will say it, and find out along the way why it has to be said twice.

## Two different kinds of equality

For references, the `==` operator answers the question "is this *the very same* object?". It compares the references themselves, not the contents. The `equals` method is meant for another question: "are these objects *equivalent*?". Two 100-hryvnia notes are equivalent, even though they are different pieces of paper.

But `equals` cannot read minds. `Point` inherited it from `Object`, where the implementation is the most cautious one possible:

```java
public boolean equals(Object obj) {
    return this == obj;
}
```

Until a class says otherwise, every object equals only itself. For many classes that is the right answer: two threads or two windows are not "the same" even if all their fields happen to match. A point, a sum of money or a date, on the other hand, needs equality by value.

## First attempt and a quiet trap

It looks easy enough:

```java run
import java.util.HashSet;
import java.util.Set;

public class Main {
    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }

        public boolean equals(Point other) {
            return x == other.x && y == other.y;
        }
    }

    public static void main(String[] args) {
        Point a = new Point(3, 5);
        Point b = new Point(3, 5);
        Object c = b;

        System.out.println(a.equals(b));
        System.out.println(a.equals(c));

        Set<Point> visited = new HashSet<>();
        visited.add(a);
        System.out.println(visited.contains(b));
    }
}
```
```output
true
false
false
```

`b` and `c` point to the same object, yet the answers differ! It comes down to the parameter type. We wrote `equals(Point)`, while `Object` declares `equals(Object)`. That is not an override but an **overload**: the class now has two methods with the same name. The compiler decides which one to call from the type of the variable, and for `Object c` it picks the old one. Collections always call `equals(Object)` too, so they simply never see our method.

> [!TIP]
> Always write `@Override` above `equals`. With that annotation the compiler would have refused `equals(Point)` straight away, because `Object` has no such method.

## The five promises of equals

Before writing the correct version, let us read the contract. The documentation of `Object.equals` requires that, for non-null references, equality be:

- **reflexive**: `x.equals(x)` is always `true`;
- **symmetric**: if `x.equals(y)`, then `y.equals(x)`;
- **transitive**: if `x` equals `y` and `y` equals `z`, then `x` equals `z`;
- **consistent**: as long as the objects do not change, neither does the answer;
- **null-safe**: `x.equals(null)` is `false`, not an exception.

Nothing exotic: any sensible equality behaves this way. What matters is that *other people's code relies* on these properties. `HashMap`, `HashSet` and `ArrayList.contains` are written on the assumption that the contract holds. Break it and they will not report an error, they will quietly start lying.

Here is the canonical form, which honours all five points:

```java
@Override
public boolean equals(Object obj) {
    if (this == obj) return true;               // fast path
    if (!(obj instanceof Point)) return false;  // foreign type or null
    Point other = (Point) obj;
    return x == other.x && y == other.y;
}
```

There is no separate check for `null`, and that is deliberate: `null instanceof Point` is always `false`. As for the fields, compare them according to their type:

| Field type | How to compare |
|---|---|
| `int`, `long`, `char`, `boolean`, enum | `==` |
| `double`, `float` | `Double.compare(a, b) == 0` |
| a reference that is never `null` | `a.equals(b)` |
| a reference that may be `null` | `Objects.equals(a, b)` |
| an array | `Arrays.equals(a, b)` |

Plain `==` will not do for `double` because of `NaN`: it does not equal itself, so a point with such a coordinate would break reflexivity. `Double.compare` treats `NaN` as equal to `NaN`, but it does tell `0.0` from `-0.0`. `Double.hashCode` behaves the same way, so the two methods stay in agreement.

## The key that disappeared

Let us add a correct `equals` and return to the treasure.

```java run
import java.util.HashMap;
import java.util.Map;

public class Main {
    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Point)) return false;
            Point other = (Point) obj;
            return x == other.x && y == other.y;
        }
    }

    public static void main(String[] args) {
        Map<Point, String> treasures = new HashMap<>();
        treasures.put(new Point(3, 5), "chest");

        System.out.println(new Point(3, 5).equals(new Point(3, 5)));
        System.out.println(treasures.get(new Point(3, 5)));
    }
}
```
```output
true
null
```

The points are now equal, and still there is no treasure. To see why, let us peek inside `HashMap`. If the dictionary compared the key you want with every key in turn, a search among a million entries would take a million comparisons. Instead it asks the key for a number, `hashCode()`, and uses it to work out the number of a **bucket**. The entry is looked for in that bucket only:

```text
put(Point(3,5))            get(another Point(3,5))
hashCode = 837382728       hashCode = 876036180
             │                 │
             ▼                 ▼
┌────────┬────────┬────────┬────────┬─ ─ ─
│ bucket │ bucket │ bucket │ bucket │
│   0    │   1    │   2    │   3    │  … 15
│        │ chest  │        │ empty  │
└────────┴────────┴────────┴────────┴─ ─ ─
             ▲                 ▲
         we put it          we look
           here              here
```

The `hashCode` inherited from `Object` also works on the principle that every object is unique: two separate points will almost certainly get different numbers. The dictionary looked into the wrong bucket, found it empty and honestly returned `null`. It never even got as far as our `equals`. Landing in the same bucket by chance would not have saved us either: `HashMap` keeps the hash next to the key and calls `equals` only if the hashes are the same.

Hence the other half of the contract:

- if `a.equals(b)`, then `a.hashCode() == b.hashCode()`, **without exception**;
- if the objects are not equal, their hashes *may* coincide. That is called a **collision**; it is not an error, it only slows the search down;
- as long as an object does not change, neither does its hash.

The rule is simple: if you override `equals`, override `hashCode` as well, using the same fields.

> [!DEEP]
> Many people believe that the default `hashCode` is the object's address in memory. In HotSpot that has not been so for a long time: the garbage collector moves objects around, so the address changes, while the hash has to stay constant. Instead, on the first call the virtual machine generates a pseudo-random number and writes it into the object's header.

:::quiz
A class overrides `hashCode` but not `equals`. Two objects with identical fields are added to a `HashSet`. How many elements will it hold?
- [ ] One: the hashes are the same, so it is a duplicate
- [x] Two: the hashes match, but the inherited `equals` says the objects are different
- [ ] The program will not compile
- [ ] It cannot be known in advance, it depends on random hashes
! The hash only leads to the right bucket. The final decision, "same key or not", belongs to `equals`, and here it compares references. The same hash for different objects is an ordinary collision, so both are stored.
:::

## How to compute a hash

The shortest correct `hashCode` is `return 1;`. It does not break the contract! But every key will land in one bucket, and the dictionary will turn into a slow list. A good hash *scatters* different objects over different numbers.

Would the sum of the fields, `x + y`, do? The points (1, 4), (4, 1), (2, 3) and (3, 2) would all get the same number, 5. To make the order of the fields matter, the intermediate result is multiplied by 31 before each addition:

```java run
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public class Main {
    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Point)) return false;
            Point other = (Point) obj;
            return x == other.x && y == other.y;
        }

        @Override
        public int hashCode() {
            return 31 * x + y;
        }
    }

    public static void main(String[] args) {
        System.out.println(new Point(1, 4).hashCode());
        System.out.println(new Point(4, 1).hashCode());
        System.out.println(Objects.hash(1, 4));

        Map<Point, String> treasures = new HashMap<>();
        treasures.put(new Point(3, 5), "chest");
        System.out.println(treasures.get(new Point(3, 5)));
    }
}
```
```output
35
125
996
chest
```

Treasure found. `Objects.hash(...)` does the same multiplication by 31 but starts from one: `31 * (31 * 1 + 1) + 4 = 996`. It takes any number of fields and is not afraid of `null`, so in everyday code people usually just write `return Objects.hash(x, y);`. The price of convenience is a temporary array and numbers boxed into objects. For a class that gets hashed millions of times, it is better to do the arithmetic by hand.

### Why 31 of all numbers

There is no magic here, only a few practical considerations. The number should be **odd**: multiplying by an even one shifts bits to the left, the high bits fall off the end of the `int`, and part of the information is lost for good. The number should be **small**, but not too small. Finally, the processor can compute `31 * h` as `(h << 5) - h`, with no multiplication. That 31 is prime is more of a tradition. `String` does it this way too: the hash of `"Hi"` is `31 * 'H' + 'i'`, and that formula is written into the documentation.

31 is not perfect. With strings a collision is easy to find:

```java run
System.out.println("Aa".hashCode() + " " + "BB".hashCode());
System.out.println("AaAa".hashCode() == "BBBB".hashCode());
System.out.println("Aa".equals("BB"));
```
```output
2112 2112
true
false
```

So never conclude "the hashes are the same, therefore the objects are equal". The reverse is fine: different hashes guarantee that the objects are not equal.

## The key that changed

The point in our examples is immutable, and that is no accident. Let us see what happens if we drop `final`:

```java run
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public class Main {
    static final class Tag {
        String name;
        Tag(String name) { this.name = name; }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof Tag && name.equals(((Tag) obj).name);
        }

        @Override
        public int hashCode() { return Objects.hash(name); }

        @Override
        public String toString() { return name; }
    }

    public static void main(String[] args) {
        Set<Tag> tags = new HashSet<>();
        Tag tag = new Tag("cat");
        tags.add(tag);
        tag.name = "dog";

        System.out.println(tags);
        System.out.println(tags.contains(tag));
        System.out.println(tags.contains(new Tag("cat")));
        System.out.println(tags.remove(tag));
        System.out.println(tags.size());
    }
}
```
```output
[dog]
false
false
false
1
```

A ghost element: you can see it when you iterate, but you can neither find it nor remove it. It lies in the bucket for "cat", while we are now asking about the bucket for "dog". Looking for "cat" is no use either: the bucket is right, but `equals` does not match.

> [!WARNING]
> The fields that `hashCode` is computed from must not change while the object serves as a key in a `HashMap` or an element of a `HashSet`. The easiest way to ensure that is to make them `final`.

:::quiz
A `User` class has the fields `id` (never changes) and `lastLogin` (changes daily). Equality is defined by `id` alone. Which `hashCode` breaks the contract?
- [ ] `return Integer.hashCode(id);`
- [ ] `return 42;`
- [x] `return Objects.hash(id, lastLogin);`
- [ ] `return id % 1000;`
! Two objects with the same `id` are equal, but if their `lastLogin` differs, the hashes diverge. A hash may use *fewer* fields than `equals`, but never more. The constant 42 and the remainder produce plenty of collisions, yet they do not break the contract.
:::

## equals and inheritance

This is the most treacherous part of the topic. Suppose `ColorPoint`, which has a colour, extends `Point`, and each class compares "its own" fields through `instanceof`:

```java run
public class Main {
    static class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof Point)) return false;
            Point other = (Point) obj;
            return x == other.x && y == other.y;
        }

        @Override
        public int hashCode() { return 31 * x + y; }
    }

    static class ColorPoint extends Point {
        final String color;
        ColorPoint(int x, int y, String color) {
            super(x, y);
            this.color = color;
        }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof ColorPoint)) return false;
            return super.equals(obj)
                    && color.equals(((ColorPoint) obj).color);
        }
    }

    public static void main(String[] args) {
        Point plain = new Point(1, 2);
        Point red = new ColorPoint(1, 2, "red");

        System.out.println(plain.equals(red));
        System.out.println(red.equals(plain));
    }
}
```
```output
true
false
```

There is no symmetry: the point considers the red point equal to itself, and the red point disagrees. The result of `list.contains(...)` now depends on who is asking whom.

Let us try to patch it: when talking to a plain point, let `ColorPoint` forget about colour. Symmetry comes back, but transitivity breaks. Red (1, 2) equals plain (1, 2), plain equals blue, yet red does not equal blue.

The other way is to compare not through `instanceof` but by the exact class:

```java
if (obj == null || getClass() != obj.getClass()) return false;
```

Now a `Point` never equals a `ColorPoint`, and all five promises are kept. But there is a side effect: *no* subclass equals the base class any more, even one that added no fields and only changed, say, `toString`. An object of the subclass can no longer fully stand in for an object of the base class, although that is the very reason inheritance exists.

This is a dead end, not carelessness on our part: you cannot extend a class with a new field that affects equality and keep both the `equals` contract and substitutability. The practical conclusions are these:

- Best of all, make a value class `final`. Then there are no subclasses, and `instanceof` is flawless.
- Instead of `extends Point`, keep the point *inside*: a `ColorPoint` with the fields `Point point` and `String color`. This is the composition we talked about in the previous chapter.
- If subclasses are unavoidable and have significant fields of their own, use `getClass()`.

> [!NOTE]
> The standard library has its own casualty of this problem. `java.sql.Timestamp` extends `java.util.Date` and adds nanoseconds, so `date.equals(timestamp)` can be `true` while `timestamp.equals(date)` is `false`. The documentation merely warns you not to mix them.

:::exercise An email address as a key
For our service the addresses `Olha@Mail.ua` and `olha@mail.ua` belong to one and the same person. At the moment the program prints `2` and `false`. Override `equals` and `hashCode` in the `Email` class so that letter case does not matter, but do not change the `address` field itself: users want to see the address the way they typed it.

Once fixed, the program must print `1`, `true` and `Olha@Mail.ua`.

@hint For the comparison there is `equalsIgnoreCase`. But can you use `address.hashCode()` for the hash?
@hint Equal objects must have equal hashes, so compute the hash from the address converted to lower case: `address.toLowerCase(Locale.ROOT)`.
@hint To make sure the two methods never drift apart, convert the address to lower case in one helper method and use it in both.

```java starter
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class Main {
    static final class Email {
        final String address;
        Email(String address) { this.address = address; }

        // TODO: equals and hashCode
    }

    public static void main(String[] args) {
        Set<Email> subscribers = new HashSet<>();
        Email first = new Email("Olha@Mail.ua");
        subscribers.add(first);
        subscribers.add(new Email("olha@mail.ua"));

        System.out.println(subscribers.size());
        System.out.println(subscribers.contains(new Email("OLHA@MAIL.UA")));
        System.out.println(first.address);
    }
}
```
```java solution
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class Main {
    static final class Email {
        final String address;
        Email(String address) { this.address = address; }

        private String key() {
            return address.toLowerCase(Locale.ROOT);
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Email)) return false;
            return key().equals(((Email) obj).key());
        }

        @Override
        public int hashCode() { return key().hashCode(); }
    }

    public static void main(String[] args) {
        Set<Email> subscribers = new HashSet<>();
        Email first = new Email("Olha@Mail.ua");
        subscribers.add(first);
        subscribers.add(new Email("olha@mail.ua"));

        System.out.println(subscribers.size());
        System.out.println(subscribers.contains(new Email("OLHA@MAIL.UA")));
        System.out.println(first.address);
    }
}
```
```output
1
true
Olha@Mail.ua
```
:::

## Summary

- `==` compares references; `equals` compares values, but only if the class has overridden it. The parameter is always `Object`, and the `@Override` annotation is an essential habit.
- `equals` promises reflexivity, symmetry, transitivity, consistency and `false` for `null`.
- Equal objects must have equal hashes. Without `hashCode`, hash-based collections lose their keys.
- Equal hashes do not prove equality: collisions are legal.
- Fields that take part in the hash must stay unchanged while the object lives in a `HashMap` or `HashSet`.
- Equality by value gets on badly with inheritance: make such classes `final`.

We have taught objects to recognise one another. The next lesson is about how they describe themselves in words, and how to copy them properly.
