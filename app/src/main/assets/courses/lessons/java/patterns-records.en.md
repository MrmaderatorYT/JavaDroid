# Record patterns and destructuring

We have a segment whose start and end are points. We need to find out whether it is horizontal and, if so, compute its length. With type patterns this is what we get:

```java
if (shape instanceof Segment s) {
    Point a = s.start();
    Point b = s.end();
    int x1 = a.x();
    int y1 = a.y();
    int x2 = b.x();
    int y2 = b.y();
    if (y1 == y2) {
        System.out.println(Math.abs(x2 - x1));
    }
}
```

Only two lines do any real work here, the comparison and the printing. The rest is unpacking boxes: points taken out of the segment, coordinates taken out of the points. Now recall that a record publicly declares its shape: a `Segment` consists of two `Point`s, and each `Point` of two `int`s. If the shape is known, you can simply *draw* it:

```java run
public class Main {
    record Point(int x, int y) {}
    record Segment(Point start, Point end) {}

    static String inspect(Object shape) {
        if (shape instanceof Segment(Point(int x1, int y1),
                                     Point(int x2, int y2)) && y1 == y2) {
            return "horizontal, length " + Math.abs(x2 - x1);
        }
        return "something else";
    }

    public static void main(String[] args) {
        System.out.println(inspect(
                new Segment(new Point(2, 7), new Point(9, 7))));
        System.out.println(inspect(
                new Segment(new Point(0, 0), new Point(3, 4))));
        System.out.println(inspect(new Point(1, 1)));
    }
}
```
```output
horizontal, length 7
something else
something else
```

## A constructor in reverse

`Point(int x1, int y1)` after `instanceof` is a **record pattern**. It looks just like a constructor call, and that is by design. A constructor *puts* an object *together* from parts, a pattern *takes* an object *apart* into the same parts. That is why the technique is called **destructuring**.

```text
assembly:     x=2, y=7   ──► new Point(2, 7) ──► object
disassembly:  x=2, y=7   ◄── Point(int x, int y) ◄── object
```

The pattern checks that the value is not `null` and that it is this record, then takes each component and matches it against the corresponding inner pattern. If everything matched, you get a set of ready variables. If anything at all did not, you get nothing.

The components are listed in the order of the record's header, every single one of them: `Point(int x)` will not compile. The names, however, are yours to choose. In the previous example `x1` and `x2` are the same component `x` of two different points.

### var instead of a type

The compiler knows the types of the components anyway, so you do not have to repeat them:

```java run
record Point(int x, int y) {}
record Circle(Point center, double radius) {}

Object shape = new Circle(new Point(3, 4), 2.5);

if (shape instanceof Circle(Point(var x, var y), var r)) {
    System.out.println("centre " + x + ";" + y + ", radius " + r);
}
if (shape instanceof Circle(var center, var r)) {
    System.out.println("whole centre: " + center);
}
```
```output
centre 3;4, radius 2.5
whole centre: Point[x=3, y=4]
```

The second pattern shows that you do not have to take things apart all the way to the bottom. Go exactly as deep as you need.

> [!TIP]
> Write the type when it makes the code clearer or when you really are *checking* it, and `var` when the type is obvious. If a component is declared as `Object`, the difference is significant: `Box(String s)` matches only with a string inside, while `Box(var s)` matches with anything.

## Together with switch

Record patterns are at their most expressive in a `switch`. Let us write a small discount engine. Each branch reads almost like a sentence from the requirements:

```java run
public class Main {
    enum Level { BASIC, GOLD }
    record Client(String name, Level level) {}
    record Product(String title, int price) {}
    record Purchase(Client client, Product product, int count) {}

    static int total(Purchase purchase) {
        return switch (purchase) {
            case Purchase(var client, var product, int count)
                    when count <= 0 -> 0;
            case Purchase(Client(var name, Level level),
                          Product(var title, int price), int count)
                    when level == Level.GOLD && count >= 10
                    -> price * count * 80 / 100;
            case Purchase(Client(var name, Level level),
                          Product(var title, int price), int count)
                    when level == Level.GOLD
                    -> price * count * 90 / 100;
            case Purchase(var client, Product(var title, int price),
                          int count)
                    -> price * count;
        };
    }

    public static void main(String[] args) {
        Client olha = new Client("Olha", Level.GOLD);
        Client petro = new Client("Petro", Level.BASIC);
        Product tea = new Product("tea", 100);

        System.out.println(total(new Purchase(olha, tea, 1)));
        System.out.println(total(new Purchase(olha, tea, 10)));
        System.out.println(total(new Purchase(petro, tea, 10)));
        System.out.println(total(new Purchase(petro, tea, -3)));
    }
}
```
```output
90
800
1000
0
```

Notice `when level == Level.GOLD`. Java does not yet let you write a constant right inside a pattern, along the lines of `Client(var name, GOLD)`: the inner positions may hold only type patterns, record patterns and `var`. Specific values are checked by the guard.

:::quiz
A record is declared as `record Box(Object content) {}`. Which of these objects does the pattern `Box(String s)` match?
- [ ] `new Box(42)`
- [x] `new Box("42")`
- [ ] `new Box(null)`
- [ ] `"42"`
! The pattern requires the value to be a `Box` and its component to be a string. A number is not a string, and a bare string is not a `Box`. `null` is subtler: since the component's type is `Object`, the pattern `String s` really does check something here, and `null` does not pass a type check.
:::

## null on the inside

The quiz touched on a delicate spot, so let us get to the bottom of it. A `null` in place of the record itself never matches a record pattern: there is nothing to take apart. A component that is `null` is another matter:

```java run
public class Main {
    record Person(String name, Object pet) {}

    static String about(Person person) {
        return switch (person) {
            case null -> "there is no person";
            case Person(String name, String pet) -> name + " and " + pet;
            case Person(String name, Object pet) -> name + ", pet: " + pet;
        };
    }

    public static void main(String[] args) {
        System.out.println(about(new Person("Lina", "Whiskers")));
        System.out.println(about(new Person("Lina", null)));
        System.out.println(about(new Person(null, "Rex")));
        System.out.println(about(null));
    }
}
```
```output
Lina and Whiskers
Lina, pet: null
null and Rex
there is no person
```

The rule is this: if the type in the pattern *covers the whole* type of the component, there is nothing to check, and the pattern accepts everything, `null` included. `String name` for a `String` component is just such a case, which is why `new Person(null, "Rex")` went into the second branch. But if the pattern is narrower, like `String pet` for an `Object` component, it performs a real type check, and `null` does not pass that.

> [!WARNING]
> A variable from a record pattern *can* be `null`, unlike a variable from a top-level `instanceof String text`. The most reliable protection is not to let `null` into the record at all: `Objects.requireNonNull(name)` in the compact constructor.

## Exhaustive combinations

The compiler can check completeness in depth as well. Suppose doors can be open or closed, and we are describing a spaceship's airlock with two doors:

```java run
public class Main {
    sealed interface Door permits Open, Closed {}
    record Open() implements Door {}
    record Closed(boolean locked) implements Door {}

    record Airlock(Door inner, Door outer) {}

    static String status(Airlock lock) {
        return switch (lock) {
            case Airlock(Open i, Open o) -> "ALARM: open to the vacuum";
            case Airlock(Open i, Closed o) -> "you may enter";
            case Airlock(Closed i, Open o) -> "you may exit";
            case Airlock(Closed(boolean a), Closed(boolean b))
                    when a && b -> "locked";
            case Airlock(Closed i, Closed o) -> "waiting";
        };
    }

    public static void main(String[] args) {
        System.out.println(status(new Airlock(new Open(), new Closed(true))));
        System.out.println(status(new Airlock(new Open(), new Open())));
        System.out.println(status(
                new Airlock(new Closed(true), new Closed(true))));
        System.out.println(status(
                new Airlock(new Closed(true), new Closed(false))));
    }
}
```
```output
you may enter
ALARM: open to the vacuum
locked
waiting
```

Two doors with two states each make four combinations, and not a single `default`. Remove any branch except the one with the guard, and the program will not compile. Try to imagine the same code with nested `if`s: would you be sure that all four cases had been considered?

:::quiz
The last branch, `case Airlock(Closed i, Closed o)`, was removed from the previous `switch`. What happens?
- [ ] For two closed but unlocked doors the program will throw a `MatchException`
- [ ] Nothing, since the branch with `when a && b` already covers the pair `Closed`, `Closed`
- [x] The program will not compile: a branch with a guard does not provide completeness
- [ ] The branch `Airlock(Closed i, Open o)` will start accepting both cases
! The compiler does not evaluate the conditions in `when`, so it leaves guarded branches out when it works out completeness. The pair "closed, closed" remains uncovered, and you will learn about it before the program ever runs.
:::

## Generic records

A record can have a type parameter, and a pattern will infer it by itself. Let us write a pair in which both elements are of the same type:

```java run
public class Main {
    record Pair<T>(T first, T second) {}

    static int totalLength(Pair<String> pair) {
        if (pair instanceof Pair(var a, var b)) {
            return a.length() + b.length();   // a and b are String
        }
        return 0;
    }

    static String compare(Pair<Integer> pair) {
        return switch (pair) {
            case Pair(var a, var b) when a > b -> a + " is greater";
            case Pair(var a, var b) when a < b -> b + " is greater";
            case Pair(var a, var b) -> "equal";
        };
    }

    public static void main(String[] args) {
        System.out.println(totalLength(new Pair<>("soup", "cake")));
        System.out.println(compare(new Pair<>(3, 8)));
        System.out.println(compare(new Pair<>(5, 5)));
    }
}
```
```output
8
8 is greater
equal
```

We wrote `Pair(var a, var b)` without angle brackets, and from the type of the variable `pair` the compiler understood that this was a `Pair<String>` and allowed us to call `length()`. You can also state the parameter explicitly: `Pair<String>(var a, var b)`.

## The parts you do not care about

In the discount engine we had to invent the variables `name` and `title`, although we never once used them. The reader spends attention looking for where they are needed. Since **Java 22** you can put an underscore in such places, an **unnamed pattern**:

```java
// Java 22 and newer
case Purchase(Client(_, var level), Product(_, int price), int count)
        when level == Level.GOLD -> price * count * 90 / 100;
```

`_` means "there is something here, but I do not care". The examples in this course are compiled as Java 21, which does not have it yet, so we give the spare variables honest names. If your project is built with a newer version, use `_` freely: it does not take up a name, so it can occur in a pattern as many times as you like. You can likewise put it in `case Cash _ ->` and even in `catch (Exception _)`.

> [!DEEP]
> A pattern gets the components through the *accessor methods* rather than reading the fields directly. If you have overridden `x()` and it returns, say, a rounded value, then that value is what will end up in the variable. And if an accessor throws an exception, Java wraps it in a `MatchException`. Hence the advice: accessors should be simple and return what the constructor was given.

:::exercise A robot on a grid
A robot is controlled by commands. Commands can be nested:

- `Move(int dx, int dy)`: shift by the given number of cells;
- `Repeat(int times, Command body)`: execute a command several times;
- `Both(Command first, Command second)`: execute two commands one after the other;
- `Home()`: return to the point (0, 0).

Complete the method `walk(Point from, Command command)`, which returns the point where the robot will end up. Use record patterns, without a `default`.

@hint Records are immutable, so for `Move` create a new point: add `dx` to `from.x()` and `dy` to `from.y()`.
@hint `Both` is two nested calls: `walk(walk(from, first), second)`.
@hint `Repeat` needs a loop. A `switch` branch can be a block in curly braces that ends with the word `yield`.

```java starter
public class Main {
    record Point(int x, int y) {}

    sealed interface Command permits Move, Repeat, Both, Home {}
    record Move(int dx, int dy) implements Command {}
    record Repeat(int times, Command body) implements Command {}
    record Both(Command first, Command second) implements Command {}
    record Home() implements Command {}

    static Point walk(Point from, Command command) {
        return switch (command) {
            case Move(int dx, int dy) -> from;                       // TODO
            case Repeat(int times, Command body) -> from;            // TODO
            case Both(Command first, Command second) -> from;        // TODO
            case Home() -> new Point(0, 0);
        };
    }

    public static void main(String[] args) {
        Point start = new Point(1, 1);
        Command step = new Move(2, 0);
        Command stairs = new Both(step, new Move(0, -1));

        System.out.println(walk(start, step));
        System.out.println(walk(start, new Repeat(3, stairs)));
        System.out.println(walk(start, new Both(new Home(),
                new Repeat(2, new Repeat(5, step)))));
    }
}
```
```java solution
public class Main {
    record Point(int x, int y) {}

    sealed interface Command permits Move, Repeat, Both, Home {}
    record Move(int dx, int dy) implements Command {}
    record Repeat(int times, Command body) implements Command {}
    record Both(Command first, Command second) implements Command {}
    record Home() implements Command {}

    static Point walk(Point from, Command command) {
        return switch (command) {
            case Move(int dx, int dy) ->
                    new Point(from.x() + dx, from.y() + dy);
            case Repeat(int times, Command body) -> {
                Point at = from;
                for (int i = 0; i < times; i++) at = walk(at, body);
                yield at;
            }
            case Both(Command first, Command second) ->
                    walk(walk(from, first), second);
            case Home() -> new Point(0, 0);
        };
    }

    public static void main(String[] args) {
        Point start = new Point(1, 1);
        Command step = new Move(2, 0);
        Command stairs = new Both(step, new Move(0, -1));

        System.out.println(walk(start, step));
        System.out.println(walk(start, new Repeat(3, stairs)));
        System.out.println(walk(start, new Both(new Home(),
                new Repeat(2, new Repeat(5, step)))));
    }
}
```
```output
Point[x=3, y=1]
Point[x=7, y=-2]
Point[x=20, y=0]
```
:::

## Summary

- A record pattern mirrors the constructor: `Point(int x, int y)` checks the type and immediately gives you variables for the components.
- Patterns nest inside one another. `var` lets you avoid repeating types, and `when` checks specific values.
- A record that is `null` does not match; a component that is `null` gets through if the pattern covers the whole type of the component.
- The compiler checks completeness even for combinations of nested `sealed` types.
- Since Java 22 the unneeded parts are marked with `_`.

The robot's commands in the last exercise were a tree: a command contained commands. The next lesson is a project in which a tree like this learns to evaluate, simplify and even differentiate mathematical expressions.
