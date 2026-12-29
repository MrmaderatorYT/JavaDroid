# Interfaces: contracts, default, static, private

A program has to be able to notify people: of a new order, of an error, of a birthday. Today it writes to the console, tomorrow it will send letters, and during tests it should simply remember what it wanted to say. E-mail, the console and a test stub have nothing in common: no fields, no parent, no algorithm. They share just one thing: you can give each of them a text, and it will deliver it to somebody.

An abstract class is superfluous here, since there is nothing to write in it. What we need is a pure agreement:

```java run
public class Main {
    public static void main(String[] args) {
        Shop real = new Shop(new ConsoleNotifier());
        real.order("kettle");

        MemoryNotifier memory = new MemoryNotifier();
        Shop tested = new Shop(memory);
        tested.order("torch");
        tested.order("tent");
        System.out.println("remembered: " + memory.log);
    }
}

interface Notifier {
    void send(String text);
}

class ConsoleNotifier implements Notifier {
    @Override
    public void send(String text) {
        System.out.println(">> " + text);
    }
}

class MemoryNotifier implements Notifier {
    String log = "";

    @Override
    public void send(String text) {
        log += "[" + text + "]";
    }
}

class Shop {
    private final Notifier notifier;

    Shop(Notifier notifier) {
        this.notifier = notifier;
    }

    void order(String item) {
        notifier.send("ordered " + item);
    }
}
```
```output
>> ordered kettle
remembered: [ordered torch][ordered tent]
```

An **interface** is a contract: a list of what an object can do, without a single word about how. A class that signs the contract with the word `implements` undertakes to implement all the methods. The compiler watches over this just as it does with abstract classes.

Look at `Shop`. It knows nothing about the console, or the post, or tests. It knows only `Notifier`, and that is precisely why we could replace the real channel with a stub without changing a line in the shop. The principle goes like this: **depend on abstractions, not on concrete classes**. The object the shop depends on was passed in from outside through the constructor; this is called *dependency injection*, and you do not need a big framework for it.

## The small print of the contract

A few rules apply silently:

- Interface methods without a body are implicitly `public abstract`. You need not write these words.
- So the implementation must be `public`. Forget the word, and the compiler complains about `weaker access privileges`, as it did with `toString`.
- Interface fields are implicitly `public static final`, that is, constants. An interface has no state of its own.
- There is no constructor, and `new Notifier()` does not compile.
- An interface is a type too: variables, parameters, arrays and `instanceof` work as usual.

> [!NOTE]
> It was once fashionable to put constants into an interface and "implement" it so as to write them in short form. Do not do that: the constants become part of the class's public contract for ever. That is what a utility class and `import static` are for.

## Several contracts at once

A class has one parent, but it can have as many interfaces as you like. A duck swims and flies, a penguin only swims, an aeroplane only flies. You cannot build an inheritance tree for that, but with contracts it is easy to write down:

```java run
public class Main {
    public static void main(String[] args) {
        Object[] all = {new Duck(), new Penguin(), new Plane()};
        for (Object o : all) {
            String line = o.getClass().getSimpleName() + ":";
            if (o instanceof Swimmer) line += " " + ((Swimmer) o).swim();
            if (o instanceof Flyer) line += " " + ((Flyer) o).fly();
            System.out.println(line);
        }
    }
}

interface Swimmer { String swim(); }
interface Flyer { String fly(); }

class Bird { }

class Duck extends Bird implements Swimmer, Flyer {
    @Override
    public String swim() { return "swims"; }

    @Override
    public String fly() { return "flies"; }
}

class Penguin extends Bird implements Swimmer {
    @Override
    public String swim() { return "dives"; }
}

class Plane implements Flyer {
    @Override
    public String fly() { return "roars"; }
}
```
```output
Duck: swims flies
Penguin: dives
Plane: roars
```

Then why not allow several parent classes as well? The whole difficulty of multiple inheritance is in *state*. If two parents have a field `name`, how many of them does the subclass have, and whose constructor fills it in? Interfaces have no instance fields, so the question does not arise.

An interface can extend other interfaces, and several of them at once: `interface Amphibian extends Swimmer, Walker { }`.

:::quiz
The class `Report` has a method `String print()` but does not write `implements Printable`, where exactly that method is declared. Can a `Report` be passed where a `Printable` is expected?
- [ ] Yes, because the method matches by name and type
- [ ] Yes, but first you need the cast `(Printable) report`
- [ ] No, because `Printable` is abstract and `Report` is an ordinary class
- [x] No: in Java a contract has to be signed explicitly
! A match between methods means nothing by itself, only `implements` counts (so-called nominal typing). A cast does not help, it ends in a `ClassCastException`. Languages such as Go have different rules, and there a match is enough.
:::

## default: how to change a contract that millions have signed

Java 8 is approaching. The authors of the library want every collection to be able to do `forEach` and `stream`. The methods have to be added to the interfaces `Iterable` and `Collection`. But as soon as a new abstract method appears there, every class in the world that implemented `Collection` on its own will stop compiling. A contract signed by millions of people cannot be changed.

The way out is to add a method together with a default implementation. Whoever knows nothing about the novelty simply gets the standard version:

```java run
public class Main {
    public static void main(String[] args) {
        Notifier plain = new PlainNotifier();
        plain.send("ordinary");
        plain.urgent("fire");

        Notifier loud = new LoudNotifier();
        loud.urgent("fire");
    }
}

interface Notifier {
    void send(String text);

    default void urgent(String text) {      // added a year later
        send("ATTENTION! " + text);
    }
}

class PlainNotifier implements Notifier {   // an old class, untouched
    @Override
    public void send(String text) {
        System.out.println(text);
    }
}

class LoudNotifier implements Notifier {
    @Override
    public void send(String text) {
        System.out.println(text);
    }

    @Override
    public void urgent(String text) {
        send("!!! " + text + " !!!");
    }
}
```
```output
ordinary
ATTENTION! fire
!!! fire !!!
```

A **default method** has a body but no access to the object's fields, because an interface does not declare any and knows nothing about the fields of the implementation. It can rely only on the other methods of the contract. This is how `Iterable.forEach`, `Collection.stream`, `Map.getOrDefault` and `Comparator.reversed` appeared in Java 8.

An implementer can override such a method if it knows a better way. `ArrayList`, for example, has its own, faster `forEach`.

## The diamond: who outweighs whom

Implementations in interfaces bring back an old problem in new clothes: what do you do when two contracts offer the same method with different bodies? A hierarchy of this shape is called a diamond. Java resolves it with three rules:

1. **The class wins.** A method inherited from a parent class matters more than any `default`.
2. **The more specific interface wins.** If `B extends A` and both have `m()`, the version from `B` applies.
3. **Otherwise decide for yourself.** The compiler does not guess, it demands that you override the method.

The first two rules in action:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(new Robot().hello());
        System.out.println(new Parrot().hello());
    }
}

interface Polite {
    default String hello() { return "Good afternoon"; }
}

interface VeryPolite extends Polite {
    @Override
    default String hello() { return "My compliments"; }
}

class Machine {
    public String hello() { return "BEEP"; }
}

class Robot extends Machine implements Polite { }

class Parrot implements Polite, VeryPolite { }
```
```output
BEEP
My compliments
```

Why does "the class win"? So that a new `default` in a library cannot quietly change the behaviour of your class, which already had such a method.

And now a real conflict:

```java compile-fail
interface Camera {
    default String status() { return "camera ready"; }
}

interface Phone {
    default String status() { return "network available"; }
}

class Smartphone implements Camera, Phone {
}
```

`types Camera and Phone are incompatible`, explains the compiler: the class inherits unrelated defaults for `status()`. To reconcile them, write a version of your own. In it you can refer to either of the inherited ones with the special notation `Interface.super.method()`:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(new Smartphone().status());
    }
}

interface Camera {
    default String status() { return "camera ready"; }
}

interface Phone {
    default String status() { return "network available"; }
}

class Smartphone implements Camera, Phone {
    @Override
    public String status() {
        return Camera.super.status() + ", " + Phone.super.status();
    }
}
```
```output
camera ready, network available
```

:::quiz
The class is `C extends Base implements I`. Both `Base` and `I` have a method `void log()`: in `Base` it is an ordinary public one, in `I` it is `default`. `C` itself does not declare `log`. What does `new C().log()` run?
- [x] The version from `Base`
- [ ] The version from `I`, because the interface is written last
- [ ] Nothing: class `C` does not compile because of the conflict
- [ ] Both, first `Base`, then `I`
! A method from a class is always stronger than a `default`, and the order in which they are written affects nothing. A conflict that has to be resolved by hand arises only between two interfaces neither of which extends the other.
:::

## static and private in an interface

An interface can have **static** methods too. Usually these are factories or helper functions that naturally live next to the contract: `List.of(...)`, `Comparator.naturalOrder()`, `Path.of(...)`. They are called only through the name of the interface; implementing classes do not inherit them.

And if two `default` methods share a piece of code, it is moved into a **private** method (since Java 9), which does not become part of the contract:

```java run
public class Main {
    public static void main(String[] args) {
        Discount sale = Discount.percent(20);
        System.out.println(sale.apply(500));
        System.out.println(sale.receipt(500));
        System.out.println(sale.receipt(499));
    }
}

interface Discount {
    int apply(int price);

    static Discount percent(int percent) {      // a factory
        return price -> price - price * percent / 100;
    }

    default String receipt(int price) {
        return line("price", price) + line("discounted", apply(price));
    }

    private String line(String label, int value) {
        return "[" + label + ": " + value + "]";
    }
}
```
```output
400
[price: 500][discounted: 400]
[price: 499][discounted: 400]
```

(499 · 20 / 100 gives 99 in integers, so 499 − 99 = 400.)

The method `percent` returns a lambda: `price` to the left of the arrow is the parameter of the method `apply`, the expression to the right is its result. This is possible because `Discount` has exactly **one abstract method**. Such interfaces are called **functional**: the lambda becomes the implementation of that single method, while `default`, `static` and `private` methods do not count. A whole style of programming grows out of functional interfaces, and we will get to it in the chapter on lambdas.

> [!DEEP]
> A call through an interface is a separate bytecode instruction, `invokeinterface`. In the virtual method table every method of a family has a fixed number, but with interfaces that does not work: `Duck` and `Plane` implement `Flyer` independently, and `fly` will end up in different places in them. So a class keeps a separate little table for every interface (an itable), and the JVM first looks for the right one. In practice the difference is almost never visible, because the JIT remembers the class that turned up in this place last time.

## How to design a good interface

- **Small.** Three interfaces with two methods each are better than one with twelve. Do not make someone who needs only reading implement writing.
- **Named after a role.** `Comparable`, `Runnable`, `Notifier` say what the object can do. The prefix `I` or the suffix `Impl` says nothing.
- **With its promises described.** The compiler checks signatures, but not meaning. Can `find` return `null`? May `send` be called from several threads? Write it in a comment.
- **When it is needed.** An interface with a single implementation "just in case" only adds a file. It is appropriate when there really are several implementations, even if one of them is only in the tests.

And a habit for everyday code: declare variables and parameters with the interface type, `List<String> names = new ArrayList<>();`. The concrete class is mentioned once, and it is easy to replace.

:::exercise Message filters
A chat checks messages with filters. Every filter implements the interface `Filter`.

- The abstract method is `boolean allows(String text)`.
- `default Filter and(Filter other)` returns a new filter that allows a text only if both agree.
- `default Filter not()` returns the opposite filter.
- `static Filter maxLength(int n)` is a factory: it allows texts no longer than `n` characters.
- The class `NoWord` implements `Filter` and forbids texts that contain a given word.

@hint In a `default` method `this` is the current filter. In the lambda `text -> allows(text) && other.allows(text)` it is its `allows` that gets called.
@hint A factory can return a lambda: `return text -> text.length() <= n;`.

```java starter
public class Main {
    public static void main(String[] args) {
        Filter clean = new NoWord("spam");
        Filter shortText = Filter.maxLength(12);
        Filter both = clean.and(shortText);

        String[] texts = {"hello", "it is spam", "a very long message"};
        for (String t : texts) {
            System.out.println(t + ": " + clean.allows(t) + " "
                    + shortText.allows(t) + " " + both.allows(t)
                    + " " + both.not().allows(t));
        }
    }
}

interface Filter {
    boolean allows(String text);

    default Filter and(Filter other) {
        return this; // TODO
    }

    default Filter not() {
        return this; // TODO
    }

    static Filter maxLength(int n) {
        return text -> true; // TODO
    }
}

class NoWord implements Filter {
    private final String word;

    NoWord(String word) {
        this.word = word;
    }

    @Override
    public boolean allows(String text) {
        return true; // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Filter clean = new NoWord("spam");
        Filter shortText = Filter.maxLength(12);
        Filter both = clean.and(shortText);

        String[] texts = {"hello", "it is spam", "a very long message"};
        for (String t : texts) {
            System.out.println(t + ": " + clean.allows(t) + " "
                    + shortText.allows(t) + " " + both.allows(t)
                    + " " + both.not().allows(t));
        }
    }
}

interface Filter {
    boolean allows(String text);

    default Filter and(Filter other) {
        return text -> allows(text) && other.allows(text);
    }

    default Filter not() {
        return text -> !allows(text);
    }

    static Filter maxLength(int n) {
        return text -> text.length() <= n;
    }
}

class NoWord implements Filter {
    private final String word;

    NoWord(String word) {
        this.word = word;
    }

    @Override
    public boolean allows(String text) {
        return !text.contains(word);
    }
}
```
```output
hello: true true true false
it is spam: false true false true
a very long message: true false false true
```
:::

## Summary

- An interface describes what an object can do. A class signs the contract explicitly, with `implements`, and there can be several contracts.
- Code that depends on an interface is easy to switch to another implementation, a test one included.
- `default` methods appeared in Java 8 so that contracts could be extended without breaking old implementations.
- When methods coincide, the class wins, then the more specific interface, and an unresolvable conflict is settled by the programmer with `A.super.m()`.
- Static interface methods are a convenient place for factories, private ones for the shared code of `default` methods.
- An interface with one abstract method can be implemented by a lambda.

Now we have two ways of building something new on the basis of what exists: inherit from a class, or keep it inside, behind an interface. Which is better we will find out from an example where inheritance lets us down.
