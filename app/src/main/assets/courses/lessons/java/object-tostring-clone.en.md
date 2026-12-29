# toString, copying and clone

It is three in the morning, your server is going down, and the log offers a single clue:

```text
Could not process order: Order@5e91993f
```

Which order? Whose? For how much? The object knew everything and said nothing. In this lesson we will teach objects to introduce themselves, and then tackle a trickier question: how to get *another object just like this one*, and why the most obvious tool for it, `clone`, is best avoided.

## What the at sign means

When an object has to be turned into text, Java calls its `toString()` method. `println` does it, and so do concatenation with `+`, `String.format` with the `%s` specifier, the debugger and logging libraries. The implementation in `Object` looks like this:

```java
public String toString() {
    return getClass().getName() + "@" + Integer.toHexString(hashCode());
}
```

So what follows the `@` is the hash in hexadecimal. It is not a memory address, although people often say so. Let us check by supplying our own `hashCode`:

```java run
public class Main {
    static class Order {
        final int number;
        Order(int number) { this.number = number; }

        @Override
        public int hashCode() { return number; }
    }

    public static void main(String[] args) {
        Order order = new Order(255);
        System.out.println(order);
        System.out.println(new int[0].toString().startsWith("[I@"));
    }
}
```
```output
Main$Order@ff
true
```

255 in hexadecimal is `ff`. And `Main$Order` is the real name of the nested class: the dollar sign separates it from the outer one. The second line explains where the mysterious `[I@…` comes from when you print an array: `[I` is the internal name of the type `int[]`. Arrays do not override `toString`, which is why `Arrays.toString` exists.

## A good toString

Overriding the method is not hard. Deciding *what* to put in it is harder. A useful rule: `toString` is written for the programmer who will be reading a log or looking at a debugger. They want to see the type of the object and the values that set this object apart from the others.

```java run
public class Main {
    static class Order {
        private final int number;
        private final String customer;
        private final long totalKopecks;
        private final String cardNumber;

        Order(int number, String customer, long total, String card) {
            this.number = number;
            this.customer = customer;
            this.totalKopecks = total;
            this.cardNumber = card;
        }

        @Override
        public String toString() {
            String tail = cardNumber.substring(cardNumber.length() - 4);
            return "Order[number=" + number
                    + ", customer=" + customer
                    + ", total=" + totalKopecks / 100 + " UAH"
                    + ", card=****" + tail + "]";
        }
    }

    public static void main(String[] args) {
        Order order = new Order(17, "Lesia", 45_000, "4000123412349876");
        System.out.println("Could not process: " + order);
    }
}
```
```output
Could not process: Order[number=17, customer=Lesia, total=450 UAH, card=****9876]
```

A few pieces of advice, learned the hard way:

- **Do not print secrets.** Passwords, card numbers and tokens end up in logs precisely through `toString`. Many people read logs, and logs are kept for years.
- **Do no work in it.** No network requests, no changing of fields. The debugger calls `toString` by itself when you merely hover over a variable.
- **Do not parse it in code.** If someone needs the order number, provide a `number()` method. Otherwise the format of the string becomes part of the contract, and you will never be able to change it.
- **Beware of cycles.** An order prints its customer, the customer prints their orders, those print the customer again… It ends in a stack overflow.

> [!TIP]
> If an object is `null`, `"" + obj` gives the string `null`, whereas `obj.toString()` throws a `NullPointerException`. To turn a possible `null` into text there are `String.valueOf(obj)` and `Objects.toString(obj, "fallback text")`.

:::quiz
An `Account` class has a `toString` that prints the name and the balance. A colleague gets the balance like this: take `account.toString()` and cut out the number after the `=`. What is the worst thing here?
- [ ] The `toString` method is slow
- [x] The code depends on a format that the author of the class feels free to change
- [ ] `toString` may return a stale value of the field
- [ ] `toString` cannot be called directly, only through `println`
! The string is meant for people. As soon as the author adds a currency or one more field to the output, the other person's parsing breaks, and the compiler will give no warning. Data should be obtained through methods with a definite return type.
:::

## A copy that is not a copy

Now a different problem. There is a competition schedule, and the coach wants a draft: to copy it and play with the times without touching the original. A beginner writes `Schedule draft = original;`. But that copied only the *reference*: both variables point to the same object. We need a new object with the same data.

```java run
import java.util.Arrays;

public class Main {
    static class Schedule {
        String title;
        int[] hours;

        Schedule(String title, int[] hours) {
            this.title = title;
            this.hours = hours;
        }
    }

    public static void main(String[] args) {
        Schedule original = new Schedule("Final", new int[] {9, 12, 15});
        Schedule draft = new Schedule(original.title, original.hours);

        draft.title = "Draft";
        draft.hours[0] = 7;

        System.out.println(original.title);
        System.out.println(Arrays.toString(original.hours));
    }
}
```
```output
Final
[7, 12, 15]
```

The original's title survived, but its hours changed! What we got is a **shallow copy**: the object is new, but its fields were copied as they are. The `hours` field holds a reference to an array, so the reference was copied, and there is still one array shared by both:

```text
Shallow copy                 Deep copy

original     draft           original     draft
┌───────┐  ┌───────┐         ┌───────┐  ┌───────┐
│ title │  │ title │         │ title │  │ title │
│ hours │  │ hours │         │ hours │  │ hours │
└───┬───┘  └───┬───┘         └───┬───┘  └───┬───┘
    │          │                 │          │
    └────┬─────┘                 ▼          ▼
         ▼                   ┌───────┐  ┌───────┐
    ┌─────────┐              │9 12 15│  │7 12 15│
    │ 7 12 15 │              └───────┘  └───────┘
    └─────────┘
```

A **deep copy** duplicates the nested objects as well. How many layers to copy depends on mutability. There is no point in duplicating the `title` string: a `String` is immutable, so nobody can spoil it through a shared reference. The array is mutable, so it needs a copy of its own.

Hence a handy rule: *deep-copy what is mutable, share what is immutable*. The more immutable classes your program has, the less often you need to think about copying at all.

## The promise of clone

Every object has a `clone()` method, inherited from `Object`. That sounds like a ready-made answer. Let us try it:

```java run jvm throws
public class Main {
    static class Schedule {
        String title = "Final";

        Schedule copy() throws CloneNotSupportedException {
            return (Schedule) super.clone();
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println(new Schedule().copy().title);
    }
}
```
```output
Exception in thread "main" java.lang.CloneNotSupportedException: Main$Schedule
	at java.base/java.lang.Object.clone(Native Method)
	at Main$Schedule.copy(Main.java:6)
	at Main.main(Main.java:11)
```

The compiler kept quiet, and the program crashed. (`throws` in the header warns that the method may end with an exception; there will be a whole chapter on that.) It turns out that the class must declare `implements Cloneable`. Let us look inside that interface:

```java
public interface Cloneable {
}
```

It is empty! There is no `clone` method in it. An interface that ought to describe an ability describes nothing, and instead secretly changes the behaviour of a protected method in an entirely different class. Nothing else in Java works that way, and this is only the start of the list of problems:

1. `Cloneable` does not provide a `clone` method, so given a variable of type `Cloneable` you cannot clone it.
2. In `Object` the method is declared `protected`, with a checked exception. Every class has to override it and wrestle with a `CloneNotSupportedException` that cannot happen.
3. `Object.clone()` creates the object **bypassing the constructor**, simply by copying all the fields. The checks in the constructor are not performed.
4. The copy is shallow. The deep layers have to be copied by hand afterwards, and a `final` field can no longer be reassigned at that point.
5. The contract rests on an agreement: all ancestors must call `super.clone()`. If one ancestor writes `new Parent()`, the descendant gets an object of the wrong class.

For comparison, here is what a *correct* `clone` for our schedule looks like:

```java run
import java.util.Arrays;

public class Main {
    static class Schedule implements Cloneable {
        String title = "Final";
        int[] hours = {9, 12, 15};      // cannot be final

        @Override
        public Schedule clone() {
            try {
                Schedule copy = (Schedule) super.clone();
                copy.hours = hours.clone();
                return copy;
            } catch (CloneNotSupportedException e) {
                throw new AssertionError(e);   // impossible
            }
        }
    }

    public static void main(String[] args) {
        Schedule original = new Schedule();
        Schedule draft = original.clone();
        draft.hours[0] = 7;
        System.out.println(Arrays.toString(original.hours));
        System.out.println(Arrays.toString(draft.hours));
    }
}
```
```output
[9, 12, 15]
[7, 12, 15]
```

It works, but we had to know far too much for the sake of one array. Forget the line `copy.hours = …` and you have a silent shallow copy.

> [!NOTE]
> For arrays `clone()` was done sensibly: it is public, returns the right type and throws no exceptions. `hours.clone()` is a normal way to copy an array. But here, too, the copy is shallow: after `clone()` an `int[][]` has a new outer array holding the old rows.

:::quiz
We have `int[][] a = {{1, 2}, {3, 4}};`, followed by `int[][] b = a.clone(); b[0][0] = 9; b[1] = new int[] {5, 6};`. What are `a[0][0]` and `a[1][0]`?
- [ ] 1 and 3
- [ ] 9 and 5
- [x] 9 and 3
- [ ] 1 and 5
! `clone` created a new outer array but filled it with references to *the same* inner ones. Writing to `b[0][0]` changes a shared row, so it is visible in `a`. `b[1] = …`, however, changes a cell only in the outer array of `b`, and `a[1]` still points to the old row.
:::

## The copy constructor

The same thing without magic: a constructor that takes an object of its own class.

```java run
import java.util.Arrays;

public class Main {
    static final class Schedule {
        private final String title;
        private final int[] hours;

        Schedule(String title, int... hours) {
            if (hours.length == 0) {
                throw new IllegalArgumentException("empty schedule");
            }
            this.title = title;
            this.hours = hours.clone();
        }

        Schedule(Schedule other) {              // copy constructor
            this(other.title, other.hours);
        }

        void move(int index, int hour) { hours[index] = hour; }

        @Override
        public String toString() {
            return title + " " + Arrays.toString(hours);
        }
    }

    public static void main(String[] args) {
        Schedule original = new Schedule("Final", 9, 12, 15);
        Schedule draft = new Schedule(original);
        draft.move(0, 7);
        System.out.println(original);
        System.out.println(draft);
    }
}
```
```output
Final [9, 12, 15]
Final [7, 12, 15]
```

Everything is out in the open: the fields are still `final`, the check in the constructor works for copies too, and there are no casts or strange exceptions. Instead of a constructor you can write a static factory, `Schedule.copyOf(other)`; that is a matter of taste.

The standard library takes the same road: `new ArrayList<>(other)`, `new HashMap<>(other)`, `List.copyOf(other)`. These copies are shallow as well: the list is new, the elements in it are shared. (If the list is already immutable, `List.copyOf` may return that very list: there is no need to copy what cannot change.)

The copy constructor has a limitation too. It creates an object of exactly the class you name. If a variable has the type `Shape` and may hold either a circle or a square, `new Shape(other)` will not help. This is where polymorphism comes in handy: an abstract method `Shape copy()` that every subclass implements through *its own* copy constructor.

> [!DEEP]
> Then why did `clone` appear at all? It has existed since Java 1.0, and for arrays it really is convenient: the virtual machine copies the memory in one block. Joshua Bloch, who wrote a large part of the collections library, devoted a separate item in his book "Effective Java" to the flaws of `Cloneable`, and advises against using it in new code.

## One more legacy: finalize

`Object` also has a `finalize()` method. The idea was that the garbage collector would call it before destroying an object, giving it time to close a file or a connection. In practice nobody promises *when* that will happen, or whether it will happen at all, objects with `finalize` live longer, and an exception inside it is silently lost.

The method has been deprecated since Java 9, and since Java 18 (JEP 421) it has been officially marked for removal from the platform. If you come across `finalize` in old code, know what replaces it: the `try-with-resources` statement, which we will meet in the chapter on exceptions, and, as a safety net, the `java.lang.ref.Cleaner` class. Never override `finalize` in classes of your own.

:::exercise A furnished room
The `Room` class stores a name and an array of furniture. An `Item` is mutable: its colour can be changed. Add copy constructors to both classes so that the copy of a room is *deep*: repainting furniture in the copy must not affect the original. Write `toString` in `Room` as well.

Format: `Room[living room: sofa/grey, table/white]`. Pieces of furniture are separated by a comma and a space, the name and the colour by a slash. The program must print the original first, then the copy with the repainted sofa.

@hint Start with `Item(Item other)`: copy both strings, they are immutable.
@hint In `Room(Room other)` create a new array of the same length and fill it in a loop with `new Item(...)` objects. `items.clone()` alone is not enough.
@hint For `toString`, turn the array into a string in a loop, or recall `StringJoiner(", ", "Room[" + name + ": ", "]")`.

```java starter
public class Main {
    static class Item {
        final String name;
        String color;
        Item(String name, String color) {
            this.name = name;
            this.color = color;
        }
        // TODO: copy constructor
    }

    static class Room {
        final String name;
        final Item[] items;
        Room(String name, Item... items) {
            this.name = name;
            this.items = items;
        }

        Room(Room other) {
            this(other.name, other.items);   // TODO: make it deep
        }
        // TODO: toString
    }

    public static void main(String[] args) {
        Room room = new Room("living room",
                new Item("sofa", "grey"), new Item("table", "white"));
        Room copy = new Room(room);
        copy.items[0].color = "blue";
        System.out.println(room);
        System.out.println(copy);
    }
}
```
```java solution
import java.util.StringJoiner;

public class Main {
    static class Item {
        final String name;
        String color;
        Item(String name, String color) {
            this.name = name;
            this.color = color;
        }

        Item(Item other) {
            this(other.name, other.color);
        }
    }

    static class Room {
        final String name;
        final Item[] items;
        Room(String name, Item... items) {
            this.name = name;
            this.items = items;
        }

        Room(Room other) {
            this.name = other.name;
            this.items = new Item[other.items.length];
            for (int i = 0; i < items.length; i++) {
                items[i] = new Item(other.items[i]);
            }
        }

        @Override
        public String toString() {
            StringJoiner text = new StringJoiner(", ", "Room[" + name + ": ", "]");
            for (Item item : items) text.add(item.name + "/" + item.color);
            return text.toString();
        }
    }

    public static void main(String[] args) {
        Room room = new Room("living room",
                new Item("sofa", "grey"), new Item("table", "white"));
        Room copy = new Room(room);
        copy.items[0].color = "blue";
        System.out.println(room);
        System.out.println(copy);
    }
}
```
```output
Room[living room: sofa/grey, table/white]
Room[living room: sofa/blue, table/white]
```
:::

## Summary

- The default `toString` prints the class name and the hash. Override it for everything that may turn up in a log, and do not reveal secrets there.
- `toString` is for people; a program should get data through methods.
- A shallow copy shares nested objects with the original, a deep one does not. Only what is mutable needs to be copied deeply.
- `Cloneable` is badly designed: it bypasses the constructor, does not get on with `final` and easily yields a shallow copy. The exception is `clone()` on arrays.
- Write a copy constructor or a static `copyOf` factory.
- `finalize` is deprecated, do not use it.

Objects can now compare themselves on a yes-or-no basis and tell us about themselves. Next we will teach them to answer the question "which of us comes first?", without which no list can be sorted.
