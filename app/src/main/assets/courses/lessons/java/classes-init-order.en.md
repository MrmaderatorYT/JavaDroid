# Initialisation order

Before reading on, take a sheet of paper and write down what you think this program prints. Every line is marked with a letter, so a sequence of letters will do.

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println("start of main");
        new Robot();
        new Robot();
    }
}

class Robot {
    int arms = log("A: field arms", 2);

    Robot() {
        log("B: constructor body", 0);
    }

    static int built = log("C: static field", 0);

    { log("D: instance block", 0); }

    static { log("E: static block", 0); }

    int legs = log("F: field legs", 4);

    static int log(String text, int value) {
        System.out.println("  " + text);
        return value;
    }
}
```
```output
start of main
  C: static field
  E: static block
  A: field arms
  D: instance block
  F: field legs
  B: constructor body
  A: field arms
  D: instance block
  F: field legs
  B: constructor body
```

The order in the text of the class is A, B, C, D, E, F, while the order of execution is C, E, A, D, F, B, and C and E fired only once. If you guessed it, congratulations. If not, in a few minutes it will seem obvious, because there are two simple rules behind it all.

The example contains two constructs that are new to us. An **instance block** is a pair of braces directly in the class; its code runs each time an object is created. A **static block**, `static { ... }`, runs once for the whole class. You write them when an initial value does not fit into a single expression, for instance when a table has to be filled in by a loop.

## Two rules

**The class rule.** When a class is needed for the first time, everything static runs, once and once only: the initialisers of static fields and the static blocks, from top to bottom, as in the text.

**The object rule.** On every `new`:

1. memory is allocated, and all fields are zero, `false` or `null`;
2. the parent's constructor runs (for `Robot` that is the empty `Object()`);
3. field initialisers and instance blocks run, from top to bottom;
4. the rest of the constructor body runs.

The third step is the most surprising: initialisers get ahead of the constructor body even when they are written below it. The reason becomes clear once you look at what this compiles to. The JVM has no separate mechanism for "initialising fields". The compiler simply *inserts* that code into the constructor, right after the call to the parent:

```java
Robot() {
    super();                            // step 2
    arms = log("A: field arms", 2);     // step 3
    log("D: instance block", 0);
    legs = log("F: field legs", 4);
    log("B: constructor body", 0);      // step 4
}
```

If there are several constructors, a copy is inserted into each one, except those that begin with `this(...)`. They hand the work over to a neighbour, which already has a copy. Otherwise the fields would be initialised twice.

:::quiz
A class has `int x = 5;` and the constructor `Point() { x = 7; }`. What is the value of `x` after `new Point()`, and how many times was something written to the field, counting the initial zeroing of the memory?
- [ ] 5; twice
- [ ] 7; once
- [x] 7; three times
- [ ] 5; three times
! First the memory was zeroed (0), then the initialiser wrote 5, then the constructor body wrote 7. The constructor body always has the last word. This makes an initialiser pointless for a field that every constructor fills in anyway.
:::

## Forward references

The top-to-bottom order has a consequence: a field cannot rely on a neighbour declared below it. The simplest cases are caught by the compiler:

```java compile-fail
class Box {
    int area = side * side;
    int side = 5;
}
```

The answer is `illegal forward reference`. But the protection is skin-deep. Hide the read inside a method, and the compiler notices nothing while you get a zero:

```java run
public class Main {
    public static void main(String[] args) {
        Box box = new Box();
        System.out.println(box.area + " " + box.side);
    }
}

class Box {
    int area = square();
    int side = 5;

    int square() {
        return side * side;
    }
}
```
```output
0 5
```

At the time `square()` is called, the field `side` still holds zeroed memory. The cure is simple: swap the lines, or compute dependent values in the constructor, where the order is plain to see.

## When there is a parent

Soon we will learn to build classes on top of others with `extends`. For now it is enough to know that in `class Cat extends Animal` every cat contains everything an animal has. So the animal part has to be built first, and the cat part after it. The same goes for the classes themselves: the parent is initialised earlier.

```java run
public class Main {
    public static void main(String[] args) {
        new Cat();
        System.out.println("---");
        new Cat();
    }
}

class Animal {
    static { System.out.println("1. Animal: static"); }

    { System.out.println("3. Animal: fields and blocks"); }

    Animal() { System.out.println("4. Animal: constructor"); }
}

class Cat extends Animal {
    static { System.out.println("2. Cat: static"); }

    { System.out.println("5. Cat: fields and blocks"); }

    Cat() { System.out.println("6. Cat: constructor"); }
}
```
```output
1. Animal: static
2. Cat: static
3. Animal: fields and blocks
4. Animal: constructor
5. Cat: fields and blocks
6. Cat: constructor
---
3. Animal: fields and blocks
4. Animal: constructor
5. Cat: fields and blocks
6. Cat: constructor
```

There is no separate rule to memorise. The `Cat` constructor begins with an invisible `super()`, which executes the `Animal` constructor in full, its fields and blocks included, and only then does control return to the cat's fields. On a timeline it is a nesting doll:

```text
Cat() ┬─ super() ── Animal() ┬─ super() ── Object()
      │                      ├─ fields and blocks of Animal
      │                      └─ body of Animal()
      ├─ fields and blocks of Cat
      └─ body of Cat()
```

## The trap: a method that came too early

Now let us put the two pieces of knowledge together and get one of the most insidious bugs in Java. A parent calls a method in its constructor, and the subclass has *overridden* that method, that is, written its own version:

```java run
public class Main {
    public static void main(String[] args) {
        Report r = new SalesReport();
        System.out.println("later: " + r.title());
    }
}

class Report {
    Report() {
        System.out.println("in the constructor: " + title());
    }

    String title() {
        return "Report";
    }
}

class SalesReport extends Report {
    private String month = "December";

    @Override
    String title() {
        return "Sales for " + month;
    }
}
```
```output
in the constructor: Sales for null
later: Sales for December
```

The field `month` has an initialiser, we did not even write a constructor, and still the method saw `null`. Follow the nesting doll. The `Report` constructor runs *before* the fields of `SalesReport` are initialised. It calls `title()`, the JVM faithfully picks the version belonging to the object's real class, that is `SalesReport`, and that version reads a field whose turn has not come yet.

Here it is only a funny line. If `title()` called `month.length()`, the object could not be created at all, and the error message would mention a `null` in a field that is supposedly "always filled in". So the rule goes like this: **from a constructor, call only what cannot be overridden**, that is, `private`, `static` or `final` methods.

> [!DEEP]
> Try making the field `private final String month = "December";`, and the program suddenly prints the right result. Nobody sped up the initialisation. A `final` field with a constant string is a *compile-time constant*, so the compiler put the word "December" straight into the method `title()`, and nobody reads the field there any more. The bug is hiding, but it is waiting: replacing the literal with a method call is enough to bring it back.

:::quiz
The class is `B extends A`. `B` has the field `int[] data = new int[10];`, and the constructor of `A` calls the method `reset()`, which `B` overrides as `data[0] = 1;`. What happens on `new B()`?
- [x] A `NullPointerException`, because `data` is still `null`
- [ ] All is well: the fields of `B` are initialised before any constructors
- [ ] The empty `reset()` from class `A` is executed
- [ ] The compiler forbids calling `reset()` from the constructor
! The constructor of `A` runs before the field initialisers of `B`, and the version that gets called is always the one from the object's real class. The compiler does not forbid this; at best the IDE will warn you.
:::

## A class wakes up lazily

Back to the class rule. When exactly is a class "needed for the first time"? In the first example the static part of `Robot` fired after the line "start of main". The JVM does not initialise classes in advance, it waits for one of these events:

- an instance is created with `new`;
- a static method of the class is called;
- a static field of the class that is not a compile-time constant is read or written;
- a subclass of this class is initialised;
- the class contains the `main` that the program starts from, or it was accessed through reflection, for example `Class.forName("...")`.

And here is what does *not* wake a class: declaring a variable of that type, creating an array and reading a constant.

```java run
public class Main {
    public static void main(String[] args) {
        Heavy variable = null;
        System.out.println("1. the variable is there");
        Heavy[] array = new Heavy[100];
        System.out.println("2. the array is there");
        System.out.println("3. constant: " + Heavy.LIMIT);
        System.out.println("4. field: " + Heavy.started);
        System.out.println("5. once more: " + Heavy.started);
    }
}

class Heavy {
    static final int LIMIT = 100;
    static boolean started = true;

    static { System.out.println("   >>> Heavy initialised"); }
}
```
```output
1. the variable is there
2. the array is there
3. constant: 100
   >>> Heavy initialised
4. field: true
5. once more: true
```

The third line managed without initialisation because `LIMIT` is a **compile-time constant**: a `static final` field of a primitive type or `String` whose value the compiler can work out by itself. It writes `100` straight into the bytecode of `Main`, and at run time nobody even turns to the class `Heavy`. Had it been `static final Integer LIMIT = 100;`, the class would have woken up: an `Integer` is an object, not a constant.

In bytecode all the static code is gathered into one method named `<clinit>` (class initialiser), a full sibling of `<init>`. The JVM guarantees that it runs at most once, even if several threads need the class at the same moment: one does the work and the rest wait.

> [!TIP]
> This guarantee supports the simplest way to postpone creating a heavy object until it is first needed: put it into a static field of a separate nested class. The holder class does not wake up until somebody turns to it.
>
> `static class Holder { static final Heavy INSTANCE = new Heavy(); }`

### If a static block fails

An exception in static code is more dangerous than an ordinary one. The JVM wraps it in an `ExceptionInInitializerError` and marks the class as broken for good. Every later attempt to use it gives something else: `NoClassDefFoundError: Could not initialize class ...`. When you see that in a log, look further up for the *first* error, because that is where the cause is. There is more on this in the chapter on JVM errors.

## Static order bites too

Finally, a trap that catches experienced people as well. Look at a class that keeps its own single instance:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(Settings.INSTANCE.timeout);
        System.out.println(Settings.defaultTimeout);
    }
}

class Settings {
    static final Settings INSTANCE = new Settings();
    static int defaultTimeout = 30;

    final int timeout;

    private Settings() {
        timeout = defaultTimeout;
    }
}
```
```output
0
30
```

The object is created *in the middle* of static initialisation. `INSTANCE` comes first, so at that point `defaultTimeout` is still zero. The constructor ran before the class had finished waking up. Swap the two lines and everything is fixed. General advice: put a static field that holds an instance of the class itself *after* all the static fields its constructor depends on.

:::exercise Set the clock right
The program was supposed to print three lines:

`kyiv: +2` · `tokyo: +9` · `zones in total: 2`

But because of the initialisation order it prints something else. Run the starter code, explain each wrong line to yourself and fix **only the classes `Zone` and `CityZone`**, leaving `main` alone. Every zone must be counted, and the description must be built correctly.

@hint The constructors increment the counter `count` first, and then its own initialiser writes a zero into it.
@hint The `Zone` constructor calls `describe()` before the subclass has filled in the field `city`. Why compute the description in advance at all?
@hint The description can be built when it is asked for: the method `label()` simply returns `describe()`.

```java starter
public class Main {
    public static void main(String[] args) {
        System.out.println(Zone.KYIV.label());
        System.out.println(Zone.TOKYO.label());
        System.out.println("zones in total: " + Zone.count);
    }
}

class Zone {
    static final Zone KYIV = new CityZone("kyiv", 2);
    static final Zone TOKYO = new CityZone("tokyo", 9);
    static int count = 0;

    final int offset;
    final String label;

    Zone(int offset) {
        this.offset = offset;
        count++;
        label = describe();
    }

    String describe() {
        return "+" + offset;
    }

    String label() {
        return label;
    }
}

class CityZone extends Zone {
    final String city;

    CityZone(String city, int offset) {
        super(offset);
        this.city = city;
    }

    @Override
    String describe() {
        return city + ": +" + offset;
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        System.out.println(Zone.KYIV.label());
        System.out.println(Zone.TOKYO.label());
        System.out.println("zones in total: " + Zone.count);
    }
}

class Zone {
    static int count = 0;
    static final Zone KYIV = new CityZone("kyiv", 2);
    static final Zone TOKYO = new CityZone("tokyo", 9);

    final int offset;

    Zone(int offset) {
        this.offset = offset;
        count++;
    }

    String describe() {
        return "+" + offset;
    }

    String label() {
        return describe();
    }
}

class CityZone extends Zone {
    final String city;

    CityZone(String city, int offset) {
        super(offset);
        this.city = city;
    }

    @Override
    String describe() {
        return city + ": +" + offset;
    }
}
```
```output
kyiv: +2
tokyo: +9
zones in total: 2
```
:::

## Summary

- Static fields and blocks run once, on the first real use of the class, from top to bottom.
- On every `new`: zeros, the parent's constructor, fields and blocks from top to bottom, the constructor body.
- The compiler inserts field initialisers into the constructor after `super()`, so they get ahead of its body.
- Do not call overridable methods from a constructor: the subclass will see its own fields empty.
- A compile-time constant is substituted into the bytecode and does not wake the class.
- Put a static field holding an instance of the class itself after the fields its constructor needs.

The word `static` flashed by in every example. It is time to work out what it means to belong to a class rather than to an object, and when that is appropriate.
