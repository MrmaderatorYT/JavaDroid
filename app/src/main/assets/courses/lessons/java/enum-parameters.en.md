# Enums with parameters: fields and a constructor

How much would you weigh on Mars? To answer, you need to know the planet's mass and radius. There are eight planets, and the list will not change tomorrow, so this is a textbook case for an enum. But where do we put the numbers?

The first attempt is a `switch`:

```java
static double mass(Planet planet) {
    return switch (planet) {
        case MERCURY -> 3.301e23;
        case VENUS -> 4.867e24;
        // ... six more
    };
}

static double radius(Planet planet) {
    return switch (planet) { /* eight branches all over again */ };
}
```

It works, but the data about Venus is smeared over two methods, and if you add the rotation period there will be a third. We would like to keep everything we know about a planet *next to the planet itself*. And we can, because an enum constant is an ordinary object.

## Constants with fields

```java run
import java.util.Locale;

public class Main {
    enum Planet {
        MERCURY(3.301e23, 2.4397e6),
        EARTH(5.972e24, 6.371e6),
        MARS(6.417e23, 3.3895e6),
        JUPITER(1.898e27, 6.9911e7);

        private static final double G = 6.6743e-11;

        private final double mass;     // kg
        private final double radius;   // m

        Planet(double mass, double radius) {
            this.mass = mass;
            this.radius = radius;
        }

        double gravity() {
            return G * mass / (radius * radius);
        }

        double weight(double bodyMass) {
            return bodyMass * gravity() / EARTH.gravity();
        }
    }

    public static void main(String[] args) {
        for (Planet planet : Planet.values()) {
            System.out.println(String.format(Locale.ROOT,
                    "%-8s g = %5.2f  weight: %6.1f",
                    planet, planet.gravity(), planet.weight(70)));
        }
    }
}
```
```output
MERCURY  g =  3.70  weight:   26.4
EARTH    g =  9.82  weight:   70.0
MARS     g =  3.73  weight:   26.6
JUPITER  g = 25.92  weight:  184.8
```

Let us read it from top to bottom. `EARTH(5.972e24, 6.371e6)` is a constructor call, only without the word `new`. After the last constant there is a semicolon, followed by an ordinary class body: a static constant, fields, a constructor, methods. No tables on the side: the planet knows its own mass and can work out its own gravity.

The number 70 here is the weight that scales show on Earth. On Jupiter the same scales would show 185, and on Mars you would weigh about as much as a large dog.

> [!NOTE]
> The size and mass of a planet are its *properties*, which is why they live in the enum's fields. "Which planet did the player visit last", on the other hand, is the state of the program, and it has no place here. Make the fields of constants `private final`.

## A constructor you cannot call

An enum's constructor is always private. You do not have to write the word `private`, and the compiler will reject `public` or `protected`: `modifier public not allowed here`. Otherwise somebody could create a ninth planet, and the whole idea of an exhaustive list would fall apart.

So when does it run? Let us put a print statement into the constructor and see:

```java run
public class Main {
    enum Level {
        LOW(1), MIDDLE(5), HIGH(10);

        static {
            System.out.println("static block");
        }

        final int power;

        Level(int power) {
            this.power = power;
            System.out.println("constructor " + name() + " " + power);
        }
    }

    public static void main(String[] args) {
        System.out.println("start of main");
        Level level = Level.HIGH;
        System.out.println("power " + level.power);
        System.out.println("power " + Level.LOW.power);
    }
}
```
```output
start of main
constructor LOW 1
constructor MIDDLE 5
constructor HIGH 10
static block
power 10
power 1
```

This shows three things. The constants are created lazily, on the first access to the enum, just like any class initialisation. They are *all* created at once, even though we asked only for `HIGH`. And they are created *before* the rest of the static code, because they come first in the text. That last fact is about to cause an interesting problem.

:::quiz
How many times will the `Level` constructor run if the program accesses `Level.LOW` ten times and `Level.HIGH` five times?
- [ ] 15
- [ ] 2
- [x] 3
- [ ] 1
! The constructor runs once for each constant during class initialisation, no matter how many of them are used or how often. There are three constants.
:::

## From a code to a constant

A web server answers with a number: 200, 404, 503. Let us describe the codes with an enum:

```java
enum HttpStatus {
    OK(200, "All is well"),
    NOT_FOUND(404, "Not found"),
    TEAPOT(418, "I am a teapot"),
    UNAVAILABLE(503, "Service unavailable");
    // the fields code and text, a constructor
}
```

The road from the constant to the number is easy: `status.code()`. And back? A 404 came in from the network, and we need to find `NOT_FOUND`. `valueOf` will not help, it searches by name. `values()[404]` even less so. We can loop over `values()`, and for four constants that is enough. But if there are a hundred codes and thousands of requests per second, we would like a dictionary: code → constant.

An idea suggests itself: let every constant add itself to the dictionary right in the constructor.

```java compile-fail
import java.util.HashMap;
import java.util.Map;

public class Main {
    enum HttpStatus {
        OK(200), NOT_FOUND(404);

        private static final Map<Integer, HttpStatus> BY_CODE =
                new HashMap<>();

        final int code;

        HttpStatus(int code) {
            this.code = code;
            BY_CODE.put(code, this);
        }
    }

    public static void main(String[] args) {
        System.out.println(HttpStatus.OK.code);
    }
}
```

The compiler refuses: `illegal reference to static field from initializer`. Think back to the previous output: constructors run *earlier* than the rest of the static initialisation. When `OK` is being created, the line `new HashMap<>()` has not been executed yet, and `BY_CODE` is `null`:

```text
initialising the class HttpStatus
│
├─ 1. OK        = new HttpStatus(200)   ← BY_CODE still null!
├─ 2. NOT_FOUND = new HttpStatus(404)   ← and null here too
├─ 3. BY_CODE   = new HashMap<>()       ← only now
└─ 4. static blocks
```

In an ordinary class such a mistake would show up as a `NullPointerException` at run time. For enums it is so typical that the language forbids it outright: a constructor may not refer to the static fields of its own enum. The exception is compile-time constants, like `G` in `Planet`: their value is known before the program even starts.

The solution follows from the diagram. The dictionary has to be filled at step 4, when both the constants and the dictionary itself are ready:

```java run
import java.util.HashMap;
import java.util.Map;

public class Main {
    enum HttpStatus {
        OK(200, "All is well"),
        NOT_FOUND(404, "Not found"),
        TEAPOT(418, "I am a teapot"),
        UNAVAILABLE(503, "Service unavailable");

        private static final Map<Integer, HttpStatus> BY_CODE =
                new HashMap<>();

        static {
            for (HttpStatus status : values()) {
                HttpStatus old = BY_CODE.put(status.code, status);
                if (old != null) {
                    throw new IllegalStateException(
                            "same code: " + old + " and " + status);
                }
            }
        }

        private final int code;
        private final String text;

        HttpStatus(int code, String text) {
            this.code = code;
            this.text = text;
        }

        static HttpStatus of(int code) {
            HttpStatus status = BY_CODE.get(code);
            if (status == null) {
                throw new IllegalArgumentException("unknown code " + code);
            }
            return status;
        }

        boolean isError() { return code >= 400; }

        @Override
        public String toString() { return code + " " + text; }
    }

    public static void main(String[] args) {
        HttpStatus status = HttpStatus.of(404);
        System.out.println(status + ", error: " + status.isError());
        System.out.println(status.name());
        System.out.println(HttpStatus.of(200) == HttpStatus.OK);
        try {
            HttpStatus.of(999);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
404 Not found, error: true
NOT_FOUND
true
unknown code 999
```

The `put` method returns the previous value for that key. We used this to catch copy-and-paste with the number left unchanged: two constants with the code 404 will not let the program even start working with this enum. An error in the data that is found at once is cheaper than one lying dormant.

> [!DEEP]
> If static initialisation ends with an exception, as in our check, the first access to the enum gives an `ExceptionInInitializerError`, and all later ones a `NoClassDefFoundError`, because the class is marked as unusable for good. There is more about these errors in the chapter on `Error`.

Now it is clear what to use in stored data instead of the forbidden `ordinal()`. Give the constant a stable code *of its own*, as we did with 404. It is written explicitly in the program, does not depend on the order of the lines, and nobody will change it by accident.

## Behaviour that follows from data

Fields and methods turn an enum into a small knowledge base. Instead of writing `if (status == NOT_FOUND || status == TEAPOT || …)` in ten places, the code asks `status.isError()`. One more example: days of the week that know their own name and whether they fall on the weekend, and can also count forwards and backwards:

```java run
public class Main {
    enum Day {
        MONDAY("Monday", false),
        TUESDAY("Tuesday", false),
        WEDNESDAY("Wednesday", false),
        THURSDAY("Thursday", false),
        FRIDAY("Friday", false),
        SATURDAY("Saturday", true),
        SUNDAY("Sunday", true);

        private final String title;
        private final boolean weekend;

        Day(String title, boolean weekend) {
            this.title = title;
            this.weekend = weekend;
        }

        String title() { return title; }
        boolean isWeekend() { return weekend; }

        Day plus(int days) {
            Day[] all = values();
            return all[Math.floorMod(ordinal() + days, all.length)];
        }
    }

    public static void main(String[] args) {
        Day today = Day.FRIDAY;
        Day deadline = today.plus(10);
        System.out.println(deadline.title() + " " + deadline.isWeekend());
        System.out.println(Day.MONDAY.plus(-1).title());
    }
}
```
```output
Monday false
Sunday
```

Here `ordinal()` is used appropriately: days of the week really do go round in a circle, their order is what they are about, and the number never leaves the method. `Math.floorMod` instead of `%` is needed so that a step back from Monday gives 6, not −1.

> [!TIP]
> Two `boolean` parameters in a row are hard to read: `SATURDAY("Saturday", true, false)`. Which `true` is that? For a single rare property, make a second constructor without the flag: `MONDAY("Monday")` will call `this(title, false)`. Enum constructors are overloaded just like ordinary ones.

There is no need to write your own `Day` in a real program: the standard library already has `java.time.DayOfWeek` with a `plus` method. Have a look at its source code some time: `plus` there also takes the remainder of division by 7 and fetches a constant from an array.

:::quiz
An enum has a field `private int clicks;` (not `final`) and a method `click()` that increments it. Two parts of the program work with `Button.SAVE`. What happens?
- [ ] Each part will have a counter of its own
- [x] The counter will be shared: `Button.SAVE` is one object for the whole program
- [ ] A compile-time error: enum fields must be `final`
- [ ] The counter will be reset after every call to `values()`
! The language allows mutable fields, but there is one constant for the entire process, so this is ordinary global mutable state with all its flaws: hidden links between parts of the program and races between threads.
:::

:::exercise Player ranks
A game has ranks with a minimum number of points and a title: `NOVICE` is 0, "novice"; `FIGHTER` is 100, "fighter"; `MASTER` is 500, "master"; `LEGEND` is 2000, "legend".

Complete the enum `Rank`:

- the method `of(int points)` returns the *highest* rank for which there are enough points;
- the method `next()` returns the next rank, and for the last one, that rank itself;
- the method `describe(int points)` returns a string such as `fighter, master in 380` (380 points still to go), and for the highest rank just `legend`.

@hint In `of`, go through `values()` from first to last, remembering the rank each time if `points >= rank.minPoints`.
@hint In `next`, compute `ordinal() + 1` and check that you have not gone beyond the end of the `values()` array.
@hint `describe` is an instance method. The number of points remaining is `next().minPoints - points`.

```java starter
public class Main {
    enum Rank {
        NOVICE(0, "novice"),
        FIGHTER(100, "fighter"),
        MASTER(500, "master"),
        LEGEND(2000, "legend");

        private final int minPoints;
        private final String title;

        Rank(int minPoints, String title) {
            this.minPoints = minPoints;
            this.title = title;
        }

        static Rank of(int points) {
            return NOVICE;      // TODO
        }

        Rank next() {
            return this;        // TODO
        }

        String describe(int points) {
            return title;       // TODO
        }
    }

    public static void main(String[] args) {
        int[] samples = {0, 120, 500, 9000};
        for (int points : samples) {
            System.out.println(Rank.of(points).describe(points));
        }
    }
}
```
```java solution
public class Main {
    enum Rank {
        NOVICE(0, "novice"),
        FIGHTER(100, "fighter"),
        MASTER(500, "master"),
        LEGEND(2000, "legend");

        private final int minPoints;
        private final String title;

        Rank(int minPoints, String title) {
            this.minPoints = minPoints;
            this.title = title;
        }

        static Rank of(int points) {
            Rank best = NOVICE;
            for (Rank rank : values()) {
                if (points >= rank.minPoints) best = rank;
            }
            return best;
        }

        Rank next() {
            Rank[] all = values();
            int index = ordinal() + 1;
            return index < all.length ? all[index] : this;
        }

        String describe(int points) {
            Rank next = next();
            if (next == this) return title;
            return title + ", " + next.title
                    + " in " + (next.minPoints - points);
        }
    }

    public static void main(String[] args) {
        int[] samples = {0, 120, 500, 9000};
        for (int points : samples) {
            System.out.println(Rank.of(points).describe(points));
        }
    }
}
```
```output
novice, fighter in 100
fighter, master in 380
master, legend in 1500
legend
```
:::

## Summary

- An enum constant is an object, so it can have fields, a constructor and methods. The data about an option lives in the option itself, not in scattered `switch`es.
- The constructor is always private and runs once per constant during class initialisation.
- Constants are created before the other static fields, so the constructor is not allowed to refer to those.
- To search by code, fill a static dictionary in a static block, and check the codes for duplicates while you are at it.
- Make the fields `final`: a mutable constant is a global variable in a smart suit.

All our planets work out gravity by the same formula. What if each constant has to do something *of its own*? Next we will teach the options to differ not only in data but in behaviour too.
