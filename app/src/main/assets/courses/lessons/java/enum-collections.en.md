# EnumSet, EnumMap and enum internals

A file on disk can be read, written and executed. In the chapter on bitwise operations we packed such permissions into bits: `READ | WRITE`, with the check `flags & READ`. Fast and compact, but again it is an `int` into which you can write anything at all. An enum gives type safety, but a single variable holds only *one* constant. Do we really have to choose between safety and speed?

We do not. In this lesson we will take the enum apart down to the last screw, and the solution will turn up by itself.

## What the compiler really writes

Take the simplest possible enum:

```java
enum Size { SMALL, LARGE }
```

The virtual machine has no notion of an "enum" as some special piece of memory. To the machine it is a class. If you disassemble the compiled file with the command `javap -p -c Size`, you will see roughly this, once translated back into Java:

```java
final class Size extends Enum<Size> {
    public static final Size SMALL = new Size("SMALL", 0);
    public static final Size LARGE = new Size("LARGE", 1);

    private static final Size[] $VALUES = {SMALL, LARGE};

    private Size(String name, int ordinal) {
        super(name, ordinal);
    }

    public static Size[] values() {
        return $VALUES.clone();
    }

    public static Size valueOf(String name) {
        return Enum.valueOf(Size.class, name);
    }
}
```

This is pseudocode: the compiler will not let you write `extends Enum` by hand. But now everything that we previously took on trust makes sense:

- **Why `==` is reliable.** The constants are static fields, and exactly one object was created for each.
- **Why the constructor does not see static fields.** The constants come first in the list of static fields.
- **Why you cannot extend anything.** The parent's place is taken by the class `Enum`.
- **Where `name` and `ordinal` come from.** The compiler quietly adds these two parameters to every constructor and passes them on to `Enum`.

### values() makes a copy every time

Did you notice the `clone()` in `values()`? An array in Java is always mutable. If the method handed out the original, anybody could rearrange the constants for the whole program.

```java run
enum Size { SMALL, MEDIUM, LARGE }

Size[] mine = Size.values();
mine[0] = Size.LARGE;
System.out.println(Arrays.toString(mine));
System.out.println(Arrays.toString(Size.values()));
System.out.println(Size.values() == Size.values());
```
```output
[LARGE, MEDIUM, LARGE]
[SMALL, MEDIUM, LARGE]
false
```

This is the defensive copy we already know. The price is small, but if you call `values()` millions of times in a hot loop, the garbage will pile up. In that case save the array once, `private static final Size[] ALL = values();`, and do not give it to anyone.

:::quiz
In a game, `Terrain.values()[index]` is executed for a thousand cells on every frame. What happens if you replace it with an array saved in a static field?
- [ ] Nothing: the compiler evaluates `values()` once anyway
- [x] A thousand array copies per frame will no longer be created
- [ ] The constants will be created less often
- [ ] The program will break, because the saved array will go stale
! Every call to `values()` copies the array. The constants themselves are not created in the process, there is one set for the whole program, so the array has no way of going stale: the list of constants does not change while the process is alive.
:::

## A set in a single number

Every constant has an ordinal: 0, 1, 2… Small consecutive numbers are ready-made bit numbers! A set of constants can be stored in a single `long`: if a constant is in the set, its bit is 1.

```text
enum Permission { READ, WRITE, EXECUTE, SHARE }
ordinal:            0     1       2       3

bit      63  …   3   2   1   0
       ┌────┬───┬───┬───┬───┬───┐
long   │ 0  │ … │ 0 │ 1 │ 0 │ 1 │  = {READ, EXECUTE}
       └────┴───┴───┴───┴───┴───┘
                 S   E   W   R
```

That is exactly how `EnumSet` is built. On the outside it is an ordinary set with the methods `add`, `contains` and `remove`; on the inside it is those same flags, only hidden behind a type. The union of two sets is a single `|` operation, the intersection is `&`, the size is `Long.bitCount`.

```java run
import java.util.EnumSet;
import java.util.Set;

public class Main {
    enum Permission { READ, WRITE, EXECUTE, SHARE }

    static String open(Set<Permission> granted) {
        if (!granted.contains(Permission.READ)) return "access denied";
        return granted.contains(Permission.WRITE)
                ? "open for editing" : "view only";
    }

    public static void main(String[] args) {
        Set<Permission> guest = EnumSet.of(Permission.READ);
        Set<Permission> author = EnumSet.allOf(Permission.class);
        Set<Permission> nobody = EnumSet.noneOf(Permission.class);

        System.out.println(open(guest));
        System.out.println(open(author));
        System.out.println(open(nobody));

        author.remove(Permission.EXECUTE);
        author.removeAll(guest);
        System.out.println(author);
        System.out.println(EnumSet.range(Permission.WRITE, Permission.SHARE));
        System.out.println(EnumSet.complementOf(EnumSet.of(Permission.READ)));
    }
}
```
```output
view only
open for editing
access denied
[WRITE, SHARE]
[WRITE, EXECUTE, SHARE]
[WRITE, EXECUTE, SHARE]
```

An `EnumSet` cannot be created with `new`, only through factories: `of`, `noneOf`, `allOf`, `range`, `copyOf`, `complementOf`. An empty set has to be given `Permission.class`, otherwise it will not know which enum it is about and how many constants that enum has.

One more nicety: the elements are always visited in declaration order. With a `HashSet` it would be different, and here is why. `hashCode` is not overridden in enums, it is still the one from `Object`, that is, random for every run. So a `HashSet<Permission>` may print its constants in a different order each time. An automated test that compares such output with a sample will pass one moment and fail the next.

> [!DEEP]
> And what if there are more than 64 constants? The `EnumSet` factories return one of two hidden classes: `RegularEnumSet` with a single `long` field, or `JumboEnumSet` with a `long[]` array. You do not have to know about it: that is just what makes a static factory convenient, it chooses the implementation itself. And that is why it is not a constructor.

## A dictionary without hashing

If a constant's number is a ready-made index, then a dictionary with enum keys can be a plain array. That is `EnumMap`:

```text
EnumMap<Size, Integer>

ordinal:      0        1        2
          ┌────────┬────────┬────────┐
Object[]  │   45   │ (none) │   75   │
          └────────┴────────┴────────┘
             SMALL   MEDIUM    LARGE

get(LARGE)  →  array[2]
```

No hash, no buckets, no collisions: take the `ordinal`, read the cell. There is nothing to compute, no extra objects are created for the entries, and the iteration order is predictable once again.

```java run
import java.util.EnumMap;
import java.util.Map;

public class Main {
    enum Size { SMALL, MEDIUM, LARGE }

    public static void main(String[] args) {
        Size[] orders = {
            Size.LARGE, Size.SMALL, Size.LARGE, Size.LARGE, Size.SMALL
        };

        Map<Size, Integer> sold = new EnumMap<>(Size.class);
        for (Size size : orders) {
            sold.put(size, sold.getOrDefault(size, 0) + 1);
        }

        System.out.println(sold);
        System.out.println(sold.containsKey(Size.MEDIUM));
        for (Size size : Size.values()) {
            int count = sold.getOrDefault(size, 0);
            System.out.println("#".repeat(count) + " " + size);
        }
    }
}
```
```output
{SMALL=2, LARGE=3}
false
## SMALL
 MEDIUM
### LARGE
```

Let us compare them with the general-purpose collections:

| | `HashMap` / `HashSet` | `EnumMap` / `EnumSet` |
|---|---|---|
| Keys | anything | constants of one enum |
| `null` key | allowed | `NullPointerException` on `put` or `add` |
| Iteration order | not defined | declaration order |
| Lookup | hash, bucket, comparison | index or bit |
| Memory | an object per entry | one array or one `long` |

With a handful of keys you will not feel the difference in time. But these collections also express your intent more precisely and print in a sensible order, so the rule is simple: *if the keys are an enum, use an enum collection*.

> [!TIP]
> Declare the variable with the interface type: `Map<Size, Integer> sold = new EnumMap<>(Size.class)`. This is the same dependence on abstractions that we discussed in the chapter on interfaces: the rest of the code does not care what is inside.

And do not build an array indexed by `ordinal()` by hand: `int[] sold = new int[3]; sold[size.ordinal()]++`. The compiler will not notice if you take the `ordinal` of a different enum, and once a fourth constant is added you will run off the end of the array. `EnumMap` does the same thing, but safely.

:::quiz
You need to store a list of things to do for each day of the week. Which option is best?
- [ ] `String[][] tasks`, where the first index is `day.ordinal()`
- [ ] `Map<String, List<String>>` with the key `day.name()`
- [ ] `HashMap<Day, List<String>>`
- [x] `EnumMap<Day, List<String>>`
! All the options will work, but an array does not check the type of its index, string keys let typos through, and a `HashMap` visits the days in an unpredictable order. `EnumMap` combines the speed of an array with type safety and an order from Monday to Sunday.
:::

## A single instance that cannot be forged

Sometimes an object has to exist as a single instance: the program's log, a registry of settings. Such a class is called a **singleton**. The classic recipe is a private constructor and a static field. It seems that nobody can create a second instance. There is, however, reflection, a mechanism that lets a program work with its own classes as data. It will get a chapter of its own; here let us just watch it open a private door:

```java run jvm
import java.lang.reflect.Constructor;

public class Main {
    static final class ClassicLog {
        static final ClassicLog INSTANCE = new ClassicLog();
        private ClassicLog() {}
    }

    enum EnumLog {
        INSTANCE;

        private int lines;

        void write(String text) {
            lines++;
            System.out.println(lines + ": " + text);
        }
    }

    public static void main(String[] args) throws Exception {
        Constructor<?> door = ClassicLog.class.getDeclaredConstructors()[0];
        door.setAccessible(true);
        Object second = door.newInstance();
        System.out.println(second == ClassicLog.INSTANCE);

        Constructor<?> wall = EnumLog.class.getDeclaredConstructors()[0];
        wall.setAccessible(true);
        try {
            wall.newInstance("SECOND", 1);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }

        EnumLog.INSTANCE.write("the singleton is alive");
        EnumLog.INSTANCE.write("and still the only one");
    }
}
```
```output
false
Cannot reflectively create enum objects
1: the singleton is alive
2: and still the only one
```

The classic singleton was cloned in three lines. With the enum it did not work: the prohibition is written into the implementation of `newInstance` itself. The other ways round are guarded just as well:

- **Serialisation** (turning an object into bytes and back) normally creates a new object. For an enum only the constant's name is written, and on reading, the existing constant is looked up.
- **Cloning** is impossible: `clone()` in `Enum` is final and always throws an exception.

In "Effective Java", Joshua Bloch calls an enum with a single constant the best way to make a singleton. That said, the question "do you need a singleton at all" ought to be asked first. It is global mutable state, and all the warnings from the lesson on `static` remain in force.

> [!NOTE]
> Finally, how a `switch` over an enum works inside. The compiler prepares a small array that turns an `ordinal()` into a branch number, and performs a jump by table. The array is filled on first execution using the *names* of the constants, so rearranging the constants in a separately recompiled enum does not break old `switch`es.

:::exercise An EnumSet of your own
Write a set of colours, `ColorSet`, on top of a single field `long bits`. The methods needed are:

- `add(Color c)` turns on the bit numbered `c.ordinal()`;
- `remove(Color c)` turns it off;
- `contains(Color c)`;
- `size()` is the number of elements;
- `union(ColorSet other)` is a *new* set with the elements of both.

The `toString` method is ready and relies on your `contains`.

@hint The mask for a constant is `1L << c.ordinal()`. The letter `L` matters: shifting an `int` will not reach the high bits.
@hint Turn on: `bits |= mask`. Turn off: `bits &= ~mask`. Check: `(bits & mask) != 0`.
@hint `Long.bitCount(bits)` gives the size, and the union is the `|` of two numbers.

```java starter
public class Main {
    enum Color { RED, ORANGE, YELLOW, GREEN, BLUE }

    static final class ColorSet {
        private long bits;

        void add(Color c) { }                           // TODO
        void remove(Color c) { }                        // TODO
        boolean contains(Color c) { return false; }     // TODO
        int size() { return 0; }                        // TODO

        ColorSet union(ColorSet other) {
            return new ColorSet();                      // TODO
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder("{");
            for (Color c : Color.values()) {
                if (!contains(c)) continue;
                if (text.length() > 1) text.append(", ");
                text.append(c);
            }
            return text.append("}").toString();
        }
    }

    public static void main(String[] args) {
        ColorSet warm = new ColorSet();
        warm.add(Color.YELLOW);
        warm.add(Color.RED);
        warm.add(Color.RED);
        ColorSet flag = new ColorSet();
        flag.add(Color.BLUE);
        flag.add(Color.YELLOW);

        System.out.println(warm + " " + warm.size());
        System.out.println(warm.union(flag));
        warm.remove(Color.RED);
        warm.remove(Color.GREEN);
        System.out.println(warm + " " + warm.contains(Color.RED));
    }
}
```
```java solution
public class Main {
    enum Color { RED, ORANGE, YELLOW, GREEN, BLUE }

    static final class ColorSet {
        private long bits;

        private static long mask(Color c) { return 1L << c.ordinal(); }

        void add(Color c) { bits |= mask(c); }
        void remove(Color c) { bits &= ~mask(c); }
        boolean contains(Color c) { return (bits & mask(c)) != 0; }
        int size() { return Long.bitCount(bits); }

        ColorSet union(ColorSet other) {
            ColorSet result = new ColorSet();
            result.bits = bits | other.bits;
            return result;
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder("{");
            for (Color c : Color.values()) {
                if (!contains(c)) continue;
                if (text.length() > 1) text.append(", ");
                text.append(c);
            }
            return text.append("}").toString();
        }
    }

    public static void main(String[] args) {
        ColorSet warm = new ColorSet();
        warm.add(Color.YELLOW);
        warm.add(Color.RED);
        warm.add(Color.RED);
        ColorSet flag = new ColorSet();
        flag.add(Color.BLUE);
        flag.add(Color.YELLOW);

        System.out.println(warm + " " + warm.size());
        System.out.println(warm.union(flag));
        warm.remove(Color.RED);
        warm.remove(Color.GREEN);
        System.out.println(warm + " " + warm.contains(Color.RED));
    }
}
```
```output
{RED, YELLOW} 2
{RED, YELLOW, BLUE}
{YELLOW} false
```
:::

## Summary

- An enum is a class that extends `java.lang.Enum`; its constants are its static fields, each created once.
- `values()` returns a copy of the array. In hot code, save it once.
- `EnumSet` is flags made safe: a set of up to 64 constants fits into a single `long`.
- `EnumMap` is an array indexed by the ordinal. Both collections visit their elements in declaration order.
- An enum with a single constant is a singleton that neither reflection nor serialisation can break.

All the parts are on the table: constants with data, behaviour and collections of their own. Let us assemble a real mechanism from them, a state machine that takes an order from the basket to the customer's door.
