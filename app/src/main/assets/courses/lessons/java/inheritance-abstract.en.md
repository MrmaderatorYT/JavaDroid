# Abstract classes and the template method

How much does delivery cost "in general"? Not by courier, not by post, just delivery? The question has no answer, but in the last lesson the language forced us to write something, and we wrote zero. Let us see how that ends when somebody adds a new way and forgets about the price:

```java run
public class Main {
    public static void main(String[] args) {
        Delivery drone = new Drone();
        System.out.println(drone.name() + ": " + drone.price(10));
    }
}

class Delivery {
    String name() { return "unknown"; }
    int price(int km) { return 0; }
}

class Drone extends Delivery {
    @Override
    String name() { return "drone"; }
    // the price was forgotten
}
```
```output
drone: 0
```

Drones fly for free, and the program thinks that is how it should be. The stub has turned forgetfulness into a silent error. We could throw an exception from `Delivery.price`, but then we would learn of the omission only at run time. It would be best to tell the compiler: "the subclass is obliged to write this method, I do not know it myself".

## abstract: a promise without an implementation

There is a word for this, `abstract`. An **abstract method** has a signature but no body, and a class with such methods must be abstract too:

```java compile-fail
abstract class Delivery {
    abstract String name();
    abstract int price(int km);
}

class Drone extends Delivery {
    @Override
    String name() { return "drone"; }
}
```

Now the compiler is on guard: `Drone is not abstract and does not override abstract method price(int) in Delivery`. The subclass has two options: implement *all* the abstract methods it has inherited, or become abstract itself and pass the debt on.

You cannot create an instance of an abstract class, and the compiler checks that as well. `new Delivery()` is answered with `Delivery is abstract; cannot be instantiated`. Otherwise, what would a call to `price` on such an object do? There is no code.

At the same time a variable of type `Delivery`, an array `Delivery[]` or a method parameter of that type are perfectly ordinary things. Some concrete subclass will be inside.

It is important that an abstract class is still a class. Besides promises it can contain quite ordinary fields, methods and constructors. Its strength is in this combination: what is common is written once and for all, and what differs is merely marked.

## The constructor of a class that cannot be created

Why does an abstract class need a constructor if `new` is forbidden? Remember the nesting doll from the lesson on initialisation: an object of the subclass contains the parent's layer, and it is the parent's constructor that builds it. It is called through `super(...)`.

```java run
public class Main {
    public static void main(String[] args) {
        Shape[] shapes = {new Circle("circle", 1), new Rect("window", 3, 2)};
        for (Shape s : shapes) {
            System.out.println(s.info());
        }
    }
}

abstract class Shape {
    private final String name;

    protected Shape(String name) {
        this.name = name;
    }

    abstract double area();             // only the subclass knows

    String info() {                     // common to all
        return name + ", area " + Math.round(area() * 100) / 100.0;
    }
}

class Circle extends Shape {
    private final double r;

    Circle(String name, double r) {
        super(name);
        this.r = r;
    }

    @Override
    double area() { return Math.PI * r * r; }
}

class Rect extends Shape {
    private final double w;
    private final double h;

    Rect(String name, double w, double h) {
        super(name);
        this.w = w;
        this.h = h;
    }

    @Override
    double area() { return w * h; }
}
```
```output
circle, area 3.14
window, area 6.0
```

Take a closer look at `info()`. An ordinary method of an abstract class calls `area()`, which *does not exist* in that class. This is legal: by the time `info()` is run, there will be a real object in front of it with a real area, and dynamic dispatch will find it. The parent has written code that relies on the future.

It is customary to make the constructor of an abstract class `protected`: only subclasses need it.

:::quiz
The abstract class `Shape` has a constructor that calls `area()` and stores the result in a field. Why is this a bad idea?
- [ ] Abstract methods cannot be called from their own class
- [x] The subclass's fields are still zero at that point, so the area will be wrong
- [ ] The constructor of an abstract class never runs
- [ ] The compiler forbids calling `area()` in the constructor
! The parent's constructor runs before the subclass's fields are initialised, and `Circle.area()` will see an `r` equal to zero. Calling an abstract method from an ordinary method, as `info()` does, is perfectly safe: by then the object has been completed.
:::

## The template method

The technique used in `info()` has a name and a wider use. Imagine reports: a plain-text one, one for a spreadsheet, one for a website. The order of actions is the same in all of them: a header, rows, a footer. Only the presentation differs. The naive way, three separate methods `printText`, `printCsv` and `printHtml`, repeats the walk over the data and the calculation of the total three times, and one day somebody will forget to correct the rounding in the CSV.

Let us do it the other way round. We write the sequence once, in the parent, and leave the steps that differ abstract:

```java run
public class Main {
    public static void main(String[] args) {
        String[] names = {"Bread", "Cheese"};
        int[] prices = {32, 118};
        System.out.println(new TextReport().render(names, prices));
        System.out.println(new CsvReport().render(names, prices));
    }
}

abstract class Report {
    final String render(String[] names, int[] prices) {
        StringBuilder out = new StringBuilder();
        out.append(header());
        int total = 0;
        for (int i = 0; i < names.length; i++) {
            out.append(row(names[i], prices[i]));
            total += prices[i];
        }
        out.append(footer(total));
        return out.toString();
    }

    protected abstract String row(String name, int price);

    protected String header() { return ""; }            // hook
    protected String footer(int total) { return ""; }   // hook
}

class TextReport extends Report {
    @Override
    protected String header() { return "== Receipt ==\n"; }

    @Override
    protected String row(String name, int price) {
        return name + " ... " + price + "\n";
    }

    @Override
    protected String footer(int total) {
        return "Total: " + total + "\n";
    }
}

class CsvReport extends Report {
    @Override
    protected String row(String name, int price) {
        return name + "," + price + "\n";
    }
}
```
```output
== Receipt ==
Bread ... 32
Cheese ... 118
Total: 150

Bread,32
Cheese,118
```

This is the **Template Method** pattern. It has three characters:

- the **template**, the method `render`. It is declared `final` so that a subclass cannot break the sequence;
- the **mandatory steps**, `abstract` methods without which a report is impossible;
- the **hooks**, methods with sensible default behaviour. Whoever needs to will override them. `CsvReport` managed without a header and a footer.

Control is turned upside down here. Usually your code calls a library, but here a ready-made algorithm calls *your* code when its turn comes. This is jokingly known as the Hollywood principle: "don't call us, we'll call you". Frameworks are built on it. When you override `onCreate` in an `Activity` on Android, you are filling in a step of a template written at Google.

### Choosing what to make abstract

Only something that has no sensible default answer should be a mandatory step. The more abstract methods there are, the harder it is to write a subclass. And there should not be too many hooks either, because a template with twenty points of intervention is beyond understanding.

:::quiz
Why is `render` declared `final` in the example?
- [ ] To make it run faster
- [ ] Because a method that calls abstract methods does not compile otherwise
- [ ] So that it cannot be called from outside
- [x] So that subclasses change individual steps but not the order of actions
! `final` forbids overriding, not calling. The code would compile without it too, but then any subclass could rewrite the whole algorithm, and the guarantee of "header, rows, footer" would be gone.
:::

## An example from the standard library

The interface `List` demands more than twenty methods. Do you have to write them all to make a list of your own? No, because the authors of the library have prepared `AbstractList`. It has only two abstract methods, `get` and `size`, and everything else is built on them:

```java run
import java.util.AbstractList;
import java.util.List;

public class Main {
    public static void main(String[] args) {
        List<Integer> squares = new Squares(6);
        System.out.println(squares);
        System.out.println(squares.contains(16));
        System.out.println(squares.indexOf(9));
        System.out.println(squares.subList(1, 4));
    }
}

class Squares extends AbstractList<Integer> {
    private final int size;

    Squares(int size) { this.size = size; }

    @Override
    public Integer get(int index) { return index * index; }

    @Override
    public int size() { return size; }
}
```
```output
[0, 1, 4, 9, 16, 25]
true
3
[1, 4, 9]
```

We wrote two one-line methods and got printing, searching, slices, the `for` loop and a good couple of dozen more operations. And not a single square is stored anywhere: the list works its elements out on the fly. Inside, `contains` goes through the indices from zero to `size()` and asks us for `get(i)`. A template method, pure and simple.

An attempt at `squares.add(36)`, on the other hand, ends with an `UnsupportedOperationException`. That is a hook: the default version honestly says "I can't", and a mutable list has to override it.

## An anonymous subclass

If a subclass is needed only once, it can be declared on the spot. You know the syntax from the lesson on nested classes:

```java run
public class Main {
    public static void main(String[] args) {
        Countdown launch = new Countdown(3) {
            @Override
            protected void tick(int left) {
                System.out.println("remaining: " + left);
            }

            @Override
            protected void done() {
                System.out.println("lift-off!");
            }
        };
        launch.run();
    }
}

abstract class Countdown {
    private final int from;

    protected Countdown(int from) {
        this.from = from;
    }

    protected abstract void tick(int left);

    protected void done() {}

    final void run() {
        for (int i = from; i > 0; i--) tick(i);
        done();
    }
}
```
```output
remaining: 3
remaining: 2
remaining: 1
lift-off!
```

Writing `new Countdown(3) { ... }` does not violate the ban. What is created is an instance of a nameless *subclass* in which all the methods already have bodies, and the number 3 goes to the parent's constructor. A lambda is no help here: it can implement only an interface, not an abstract class.

## Abstract class or interface?

In the next lesson we look closely at interfaces, which also describe methods without an implementation. Here are the main differences, so that you have something to compare with:

| | Abstract class | Interface |
|---|---|---|
| Instance fields | any | none, only constants |
| Constructor | yes | no |
| How many you can take | one | as many as you like |
| Methods with a body | any, including `final` | `default`, `static`, `private` |
| Access of methods | any | `public` or `private` |
| What it says | "who you are" | "what you can do" |

The practical rule is short. If all you need is to agree on a set of methods, take an interface: it does not occupy the only place after `extends`. If the subclasses have common *state* or a common algorithm with a fixed order, you need an abstract class. The library often has both: `List` describes what a list can do, and `AbstractList` helps you write one.

> [!WARNING]
> The template method ties the subclass firmly to the parent. You cannot change the format of a report while the program is running, or combine the header from one subclass with the rows from another. If you need that, it is better to pass a step as a separate object. We will do this in the lesson on composition.

:::exercise Coffee machine
All hot drinks are made by the same scheme, only the details differ. Write a template in the class `Drink`:

- `final String prepare()` returns a string of steps joined with ` > `: `water 96°`, then the result of `brew()`, then the extra *if it is not empty*, and finally `into the cup`.
- `temperature()` is a hook that returns 96 by default.
- `brew()` is a mandatory step.
- `extra()` is a hook that returns an empty string by default.

The subclasses are `Espresso` (`brew` gives `press the coffee`), `GreenTea` (temperature 80, `brew the tea`, extra `lemon`) and `Latte` (`press the coffee`, extra `milk`).

@hint Put the string together in parts: `"water " + temperature() + "° > " + brew()`, and append the extra in an `if`.
@hint `Latte` can inherit from `Espresso` or from `Drink`. Which statement is truer: "a latte is an espresso" or "a latte is a drink"?

```java starter
public class Main {
    public static void main(String[] args) {
        Drink[] menu = {new Espresso(), new GreenTea(), new Latte()};
        for (Drink d : menu) {
            System.out.println(d.prepare());
        }
    }
}

abstract class Drink {
    final String prepare() {
        return ""; // TODO
    }

    // TODO: temperature, brew, extra
}

class Espresso extends Drink {
}

class GreenTea extends Drink {
}

class Latte extends Drink {
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Drink[] menu = {new Espresso(), new GreenTea(), new Latte()};
        for (Drink d : menu) {
            System.out.println(d.prepare());
        }
    }
}

abstract class Drink {
    final String prepare() {
        String steps = "water " + temperature() + "° > " + brew();
        if (!extra().isEmpty()) {
            steps += " > " + extra();
        }
        return steps + " > into the cup";
    }

    protected int temperature() { return 96; }

    protected abstract String brew();

    protected String extra() { return ""; }
}

class Espresso extends Drink {
    @Override
    protected String brew() { return "press the coffee"; }
}

class GreenTea extends Drink {
    @Override
    protected int temperature() { return 80; }

    @Override
    protected String brew() { return "brew the tea"; }

    @Override
    protected String extra() { return "lemon"; }
}

class Latte extends Drink {
    @Override
    protected String brew() { return "press the coffee"; }

    @Override
    protected String extra() { return "milk"; }
}
```
```output
water 96° > press the coffee > into the cup
water 80° > brew the tea > lemon > into the cup
water 96° > press the coffee > milk > into the cup
```
:::

## Summary

- An `abstract` method says "the subclass is obliged to write this", and the compiler sees to it that it does.
- You cannot create an instance of an abstract class, but it has a constructor: it builds the parent's layer in an object of the subclass.
- An ordinary method of an abstract class may call an abstract one, because there will always be a concrete object in front of it.
- A template method fixes the order of actions and leaves the steps to the subclasses: mandatory ones are `abstract`, optional ones are hooks.
- An abstract class is appropriate when the subclasses share state or an algorithm.

There is only one place after `extends`, but an object may be able to do many things. Interfaces relieve this shortage of room.
