# static: what belongs to the class

A clinic prints numbered tickets: the first patient gets 1, the second 2 and so on. A counter field seems to be enough:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(new Ticket().number);
        System.out.println(new Ticket().number);
        System.out.println(new Ticket().number);
    }
}

class Ticket {
    int counter = 0;
    int number;

    Ticket() {
        counter++;
        number = counter;
    }
}
```
```output
1
1
1
```

Everybody is first. Each ticket is born with a counter *of its own*, equal to zero, increments it to one and stops there. We need one counter for all of them, and it should belong not to a particular ticket but to the very notion of a ticket.

## One field for everybody

That is what the word `static` does: the field becomes the property of the class and exists in a single copy, however many objects you create.

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println("issued: " + Ticket.issued);
        Ticket a = new Ticket();
        Ticket b = new Ticket();
        Ticket c = new Ticket();
        System.out.println(a.number + " " + b.number + " " + c.number);
        System.out.println("issued: " + Ticket.issued);
    }
}

class Ticket {
    static int issued = 0;      // one per class
    final int number;           // every ticket has its own

    Ticket() {
        issued++;
        number = issued;
    }
}
```
```output
issued: 0
1 2 3
issued: 3
```

The first line is especially telling: there is not a single ticket yet, but the counter already exists. A static field is accessed through the name of the class, `Ticket.issued`, because it needs no object.

```text
        class Ticket                     objects on the heap
 ┌─────────────────────┐        ┌──────────┐ ┌──────────┐
 │ static issued = 3   │        │ number=1 │ │ number=2 │
 │ code of the methods │        └──────────┘ └──────────┘
 └─────────────────────┘        ┌──────────┐
   one per program              │ number=3 │
                                └──────────┘
```

The word *static* was inherited from C and does not explain much. In your head, read it as "at class level".

## Static methods: when there is no "me"

It is the same with methods. An ordinary method receives a hidden argument, `this`. A static one has none: it is called not on an object but simply on the class. So it cannot get at instance fields, for it is unclear *whose* they would be:

```java compile-fail
public class Main {
    int score = 10;

    public static void main(String[] args) {
        System.out.println(score);
    }
}
```

The compiler says: `non-static variable score cannot be referenced from a static context`. This is probably the best-known error of everyone starting out in Java. The natural urge is to add `static` to `score`, and the error does go away. But that treats the symptom: bit by bit the whole program becomes static. The right question is a different one: whose score is it? If it is a player's, create a player and keep the score there.

In the opposite direction there are no restrictions. An object always knows its class, so an ordinary method freely uses both static and non-static members:

| From where | Instance fields and methods | Static fields and methods |
|---|---|---|
| an instance method | yes, through `this` | yes |
| a static method | only through an explicit object: `player.score` | yes |

Now it is clear why `main` is static. The JVM starts the program when there are no objects yet. If `main` were an ordinary method, the JVM would first have to create an instance, and it does not know how. (Java 25 relaxed this: the entry point may also be an instance method, provided the class has a non-private constructor without parameters. The JVM then creates the object itself.)

### A strange call that works

Java lets you write a static call through a variable. Do not do that, and here is why:

```java run
public class Main {
    public static void main(String[] args) {
        Greeter nobody = null;
        nobody.hello();
    }
}

class Greeter {
    static void hello() {
        System.out.println("Hello from the class!");
    }
}
```
```output
Hello from the class!
```

The variable is `null`, and yet there is no exception. The compiler took only the *type* from `nobody` and turned the call into `Greeter.hello()`. The code says one thing and does another, which is why IDEs underline it.

> [!DEEP]
> The difference is visible in bytecode. An instance method is called with the instruction `invokevirtual`: it takes a reference to the object off the stack, checks it for `null` and uses the object's real class to choose which method to run. A static call is `invokestatic`: no object, no check, no choice. The method is known at compile time already, so it cannot be overridden in a subclass.

:::quiz
The class `Cat` has the fields `String name` and `static int total`. 1000 cats have been created. How many `name` fields and how many `total` fields are there in memory?
- [ ] 1000 and 1000
- [x] 1000 and 1
- [ ] 1 and 1
- [ ] 1000 and 0, until somebody accesses `Cat.total`
! There is an instance field in every object and a single static one per class. It came into being even before the first cat, because room for static fields is prepared together with the class itself, before any objects are created.
:::

## Utility classes

Some methods by their very nature do not need an object. A square root depends only on the number, and there is no such thing as a "root object" with fields of its own. That is why `Math.sqrt`, `Math.max`, `Arrays.sort` and `Integer.parseInt` are static. A class that has only such methods is called a **utility class**. It serves as a shelf of tools.

Creating an instance of a shelf is pointless, so it is forbidden with a private constructor:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(Texts.repeatWord("ha", 3));
        System.out.println(Texts.isPalindrome("level"));
        System.out.println(Texts.isPalindrome("lever"));
    }
}

final class Texts {
    private Texts() {}          // no instances needed

    static String repeatWord(String word, int times) {
        return (word + "-").repeat(times - 1) + word;
    }

    static boolean isPalindrome(String s) {
        return new StringBuilder(s).reverse().toString().equals(s);
    }
}
```
```output
ha-ha-ha
true
false
```

Without `private Texts() {}` the compiler would add a default constructor, available to everyone who can see the class, and sooner or later somebody would write `new Texts()`. And `final` forbids inheriting from the class. The real `java.lang.Math` is built the same way.

A good static method resembles a mathematical function: the result depends only on the arguments, and nothing around it changes. Such methods are the easiest to understand and to test. Take care, though, that the shelf does not turn into a rubbish heap. If almost all the methods of a class `StudentUtils` begin with the parameter `Student s`, their place is in `Student` itself.

### Static import

When the methods and constants of one class turn up at every step, the class name can be dropped thanks to `import static`:

```java run
import static java.lang.Math.PI;
import static java.lang.Math.max;

public class Main {
    public static void main(String[] args) {
        double radius = max(1.5, 2);
        System.out.println(radius * 2 > PI);
        System.out.println(max(3, 7));
    }
}
```
```output
true
7
```

Use it sparingly, where the origin of the name is obvious: mathematics, assertions in tests. An `of(...)` or `parse(...)` lost in the middle of the code will send the reader looking for where it came from.

## Global mutable state

A static field is visible from everywhere, and no references need to be passed around. How convenient! So convenient that there is a temptation to put everything there: the current user, the basket, the settings. Let us see how that ends.

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println("receipt 1: " + Shop.total(100));
        Shop.startSale();
        System.out.println("receipt 2: " + Shop.total(100));
        // ...another thousand lines of code...
        System.out.println("receipt 3: " + Shop.total(100));
    }
}

class Shop {
    static int discount = 0;

    static void startSale() {
        discount = 30;
    }

    static int total(int price) {
        return price - price * discount / 100;
    }
}
```
```output
receipt 1: 100
receipt 2: 70
receipt 3: 70
```

`total(100)` gives different answers to the same question. To understand the third receipt you have to know the history of the *whole* program: who touched the discount, when, and whether that was the last time. Such state brings a whole bouquet of troubles:

- **A hidden dependency.** The signature `total(int price)` does not show that the result depends on the discount.
- **Only one copy.** There will be no second shop with a different discount, because there is one field.
- **Tests get in each other's way.** The first one changed `discount` and forgot to restore it, the second one failed, though there is nothing wrong with it. Run it on its own and it passes.
- **Threads.** Two threads doing `issued++` at the same time can get the same number. The lesson on race conditions explains why.
- **Memory.** A static field lives as long as the class does, which usually means until the program ends. The garbage collector will not clear away anything it refers to.

> [!WARNING]
> On Android the last point is especially painful. A reference to an `Activity` kept in a static field holds the whole closed screen in memory, pictures and all. And if it is a static *list* of listeners, every rotation of the phone creates a new `Activity` and adds one more dead screen to the list, until the program runs out of memory.

The cure is the same as ever: make the state a field of an object, and pass the object to where it is needed. `new Shop(30)` and `new Shop(0)` live happily side by side, and the discount of each is visible in the code. Only rare roles are left for static variables: a number counter, a cache, an event log.

:::quiz
Test A passes, test B passes, but when they are run one after the other, B fails. Both use the class `Cart`. Where is the likeliest cause?
- [ ] `Cart` has too many constructors
- [ ] `Cart` has private fields
- [x] `Cart` has a mutable static field that A changed
- [ ] The static methods of `Cart` cannot be called twice
! Each test has objects of its own, but a static field is shared by the whole program, so the second test sees the traces of the first. Making the field private does not help: the methods of the class itself can change it too.
:::

## Constants

All these warnings concern *mutable* state. If a value never changes, sharing it is safe, and here `static final` is exactly what you want:

```java
class Clinic {
    static final int MAX_PATIENTS = 40;
    static final String CITY = "Lviv";
}
```

Constants are written in capital letters with underscores. They rid the code of "magic numbers": `if (queue > MAX_PATIENTS)` explains itself, whereas `if (queue > 40)` makes you guess.

Do not forget that `final` protects the *variable*, not the object behind it:

```java run
public class Main {
    static final int[] LIMITS = {10, 20, 30};

    public static void main(String[] args) {
        LIMITS[0] = 999;                    // allowed!
        System.out.println(LIMITS[0]);
    }
}
```
```output
999
```

The compiler will not let you redirect `LIMITS` to another array, but the contents remain open to everyone. A public "constant" array is in fact global mutable state. Offer an immutable list instead, `List.of(10, 20, 30)`, or keep the array private. We will return to this in the lesson on immutability.

> [!NOTE]
> Remember that compile-time constants are substituted straight into the bytecode? That has a side effect. Suppose a library contains `MAX = 40` and your class was compiled against it; then the number in the library was changed to 50 and only the library file was replaced. Your code will go on believing it is 40 until it is recompiled. So make public constants only of things that really will not change, such as the number of days in a week, and not of the program's version.

:::exercise Two queues
The clinic has opened a second consulting room. The starter code numbers tickets with *one* static counter, so each room's queue ends up with gaps. Make it so that:

- every room (`Desk`) numbers its tickets from 1, independently of the others;
- a ticket is a string of the form `name-number`, for example `Surgeon-1`;
- the shared counter `Desk.total` counts all the tickets issued by all the rooms;
- the static method `Desk.report()` returns the string `total: N`.

@hint Ask of each counter: whose is it? The room's or the whole clinic's?
@hint You need both: an instance field `issued` and a static field `total`. The method `take()` increments the two of them.

```java starter
public class Main {
    public static void main(String[] args) {
        Desk surgeon = new Desk("Surgeon");
        Desk dentist = new Desk("Dentist");
        System.out.println(surgeon.take());
        System.out.println(dentist.take());
        System.out.println(surgeon.take());
        System.out.println(surgeon.take());
        System.out.println(dentist.take());
        System.out.println(Desk.report());
    }
}

class Desk {
    static int total = 0;
    final String name;

    Desk(String name) {
        this.name = name;
    }

    String take() {
        total++;
        return name + "-" + total; // TODO: the number must be its own
    }

    static String report() {
        return ""; // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Desk surgeon = new Desk("Surgeon");
        Desk dentist = new Desk("Dentist");
        System.out.println(surgeon.take());
        System.out.println(dentist.take());
        System.out.println(surgeon.take());
        System.out.println(surgeon.take());
        System.out.println(dentist.take());
        System.out.println(Desk.report());
    }
}

class Desk {
    static int total = 0;
    final String name;
    int issued = 0;

    Desk(String name) {
        this.name = name;
    }

    String take() {
        total++;
        issued++;
        return name + "-" + issued;
    }

    static String report() {
        return "total: " + total;
    }
}
```
```output
Surgeon-1
Dentist-1
Surgeon-2
Surgeon-3
Dentist-2
total: 5
```
:::

## Summary

- Every object has its own instance field; a static field is one per class, and it exists even before the first object.
- A static method has no `this`, so it can reach instance fields only through an object passed explicitly.
- A utility class contains nothing but static methods and is closed off with a private constructor.
- Mutable static state is a global variable: a hidden dependency, one copy for everybody, a long life in memory.
- `static final` suits constants well, but `final` does not protect the contents of an array or another mutable object.

So far anyone at all can reach the fields of our objects. Next we learn to close the doors: private fields, packages and access levels.
