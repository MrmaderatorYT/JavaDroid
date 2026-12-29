# Constructors

In the last lesson an object was born empty and we filled in its fields afterwards, line by line. Let us see what happens when something gets lost between "created" and "filled in":

```java run
public class Main {
    public static void main(String[] args) {
        Account account = new Account();
        account.balance = 100;
        // owner was forgotten, nobody checked the balance
        System.out.println(account.owner + ": " + account.balance);
    }
}

class Account {
    String owner;
    int balance;
}
```
```output
null: 100
```

The account belongs to nobody, yet it has a hundred hryvnias in it. The worst part is that the program did not crash. It will carry on, and the `null` will surface later: in a letter to a customer, in a report, in the database. To find out who created such an account, you will have to follow the trail backwards.

The cause is that the object *is able to exist* in a state that makes no sense. A constructor closes that possibility: it makes sure there is never an unfinished account, not for a moment.

## Code without which there is no object

A **constructor** is a block of code that runs on every `new`. It has the name of the class and no return type, not even `void`:

```java run
public class Main {
    public static void main(String[] args) {
        Account account = new Account("Olena", 100);
        System.out.println(account.owner + ": " + account.balance);
    }
}

class Account {
    final String owner;
    int balance;

    Account(String owner, int balance) {
        this.owner = owner;
        this.balance = balance;
    }
}
```
```output
Olena: 100
```

Now, to get an account, you have to name its owner. You cannot forget, because the code will not compile. The word `final` on the field `owner` is one more promise: the value is assigned exactly once, in the constructor, and never changed afterwards. If some constructor forgets to fill in a `final` field, that is a compilation error too.

> [!WARNING]
> Put `void` in front of the name and you get not a constructor but an ordinary method that happens to be called the same as the class: `void Account(String owner) { ... }`. The language allows it, `new` does not call it, and the fields stay empty. If you see strange `null`s after `new`, check whether a stray word has crept in.

## The constructor you did not write

Then where did `new Student()` come from in the last lesson, when we had not declared any constructor? The compiler added it. If a class has *no* constructors at all, it gets a **default constructor**: no parameters, an empty body and the same access level as the class.

The important words here are "at all". As soon as you write even one of your own, the gift disappears:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        Account account = new Account();
    }
}

class Account {
    final String owner;

    Account(String owner) {
        this.owner = owner;
    }
}
```

The compiler says: `constructor Account in class Account cannot be applied to given types`. That is logical. You have just declared that an account without an owner is impossible, and it would be odd if the language quietly left a back door open. For the same reason, adding the first constructor to a class already in use breaks all the code that says `new Account()`.

## Check at the door

A mandatory parameter is not yet a sensible one. Nothing prevents a call like `new Account(null, -500)`. The constructor is the best place to turn it away:

```java run jvm throws
public class Main {
    public static void main(String[] args) {
        System.out.println(new Account("Olena", 100).owner);
        Account broken = new Account("Marko", -500);
        System.out.println("we never get here: " + broken.owner);
    }
}

class Account {
    final String owner;
    int balance;

    Account(String owner, int balance) {
        if (owner == null || owner.isBlank()) {
            throw new IllegalArgumentException("the owner's name is required");
        }
        if (balance < 0) {
            throw new IllegalArgumentException("negative balance: " + balance);
        }
        this.owner = owner;
        this.balance = balance;
    }
}
```
```output
Olena
Exception in thread "main" java.lang.IllegalArgumentException: negative balance: -500
	at Account.<init>(Main.java:18)
	at Main.main(Main.java:4)
```

The `throw` statement interrupts the work and reports the problem with an exception. Exceptions get a chapter of their own; for now two facts are enough. First, the assignment `Account broken = ...` did not take place, so the variable never received a half-made object. Second, the program stopped *where the mistake was made*, not an hour later at the other end of the code. This principle is called "fail fast".

There is a strange name in the error text, `Account.<init>`. Remember it, we will come back to it.

After such checks the other methods of the class can rely on a fact: there is an owner, and the balance is not negative. There is no need to check it again in every method. A condition that stays true for the whole life of an object is called an **invariant**. The constructor establishes it, and the methods are obliged not to break it.

:::quiz
A class has a single constructor, `Point(int x, int y)`. What happens with the expression `new Point()`?
- [x] The code does not compile
- [ ] A point with zeros is created, because fields have default values
- [ ] The program crashes at run time for lack of arguments
- [ ] The compiler puts in two zeros for the arguments
! A default constructor appears only in a class that has no constructors. Here there already is one, so nothing matches an empty argument list, and that comes to light before the program is even started.
:::

## Several ways to be born: this(...)

Constructors, like methods, can be overloaded. An account with a zero balance is common, so let us make a shorter variant for it. The naive approach is to copy the body. But then the checks have to be maintained in two places, and sooner or later one of them falls behind. A constructor can hand the work over to another constructor of the same class:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(new Account("Olena", 100).describe());
        System.out.println(new Account("Marko").describe());
    }
}

class Account {
    final String owner;
    int balance;

    Account(String owner, int balance) {
        if (balance < 0) {
            throw new IllegalArgumentException("negative balance");
        }
        this.owner = owner;
        this.balance = balance;
    }

    Account(String owner) {
        this(owner, 0);         // the main constructor does everything
        System.out.println("(new empty account)");
    }

    String describe() {
        return owner + ": " + balance;
    }
}
```
```output
Olena: 100
(new empty account)
Marko: 0
```

A good rule: one "main" constructor accepts everything and checks everything, and the others only supply defaults and call it through `this(...)`.

The call `this(...)` must be the **first statement** of the constructor. Java has demanded this from the very beginning, so that nobody touches the object before it has been taken care of.

## The invisible super()

Every class in Java except `Object` itself has a parent. If you did not name one, it is `java.lang.Object`. And every constructor that does not begin with `this(...)` first calls a constructor of the parent. When you do not write that, the compiler inserts `super();` itself. So in reality our main constructor looks like this:

```java
Account(String owner, int balance) {
    super();                    // added by the compiler: Object()
    if (balance < 0) ...
```

For a class without an explicit parent this is a formality: the constructor of `Object` is empty. `super(...)` will play its real part in the chapter on inheritance, where the parent will have fields and requirements of its own.

> [!NOTE]
> In Java 25 the "first statement" rule was relaxed (JEP 513, *flexible constructor bodies*). You may now check arguments and do calculations before `super(...)` or `this(...)`, as long as you do not read the object that has not been created yet. In Java 21 such code does not compile, so checks needed before the parent is called are moved into a static method: `super(checkAge(age))`.

## Under the bonnet: a method called <init>

Now for the strange name from the message. In bytecode a constructor is a special method, `<init>`. The angle brackets were chosen on purpose: they are forbidden in a Java identifier, so you cannot give a method of your own that name by accident. Here is what `javap -c` shows for the expression `new Account("Marko")`:

```text
new           #7   // class Account  ← memory, fields = 0
dup                // a second copy of the reference
ldc           #9   // String Marko
invokespecial #11  // Account."<init>":(Ljava/lang/String;)V
```

The letter `V` at the end means `void`. A constructor really does return nothing: the object was created by the `new` instruction, and `<init>` only fills in memory that is already there. The reference is returned by the whole `new` expression, not by the constructor. That also explains why there is no return type in the declaration.

> [!DEEP]
> The JVM allows the `final` fields of an object to be written only inside an `<init>` of the same class. They also give a guarantee to multithreaded programs: if the constructor did not hand `this` out too early, other threads will see the `final` fields already filled in. We will return to this in the chapter on the memory model.

## When a constructor is not enough: static factories

A constructor has one and only one name, and that is inconvenient. Take a class for temperature. Is `new Temperature(300)` in degrees Celsius or in kelvins? You cannot declare two constructors with a single `double`, because their signatures are the same. The way out is to make the constructor **private** and give names to static methods:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(Temperature.ofCelsius(20).celsius());
        System.out.println(Temperature.ofKelvin(273.15).celsius());
        System.out.println(Temperature.ofCelsius(0) == Temperature.ZERO);
    }
}

class Temperature {
    static final Temperature ZERO = new Temperature(0);

    private final double celsius;

    private Temperature(double celsius) {   // insiders only
        this.celsius = celsius;
    }

    static Temperature ofCelsius(double value) {
        return value == 0 ? ZERO : new Temperature(value);
    }

    static Temperature ofKelvin(double value) {
        return new Temperature(value - 273.15);
    }

    double celsius() {
        return celsius;
    }
}
```
```output
20.0
0.0
true
```

The word `private` means "visible only inside this class". From outside, `new Temperature(...)` does not compile, and the only road leads through the factories. What do they offer compared with a constructor?

- **A name.** `ofKelvin` can be read in only one way.
- **The right not to create a new object.** For zero the same ready-made instance is returned. A constructor cannot do that: `new` always creates a new object.
- **Freedom of type.** A factory can return a subtype that the caller has no idea about.

You have already met factories in the library: `Integer.valueOf(5)`, `List.of(1, 2)`, `LocalDate.of(2026, 12, 22)`. The names are well established: `of` assembles an object from parts, `from` converts from another type, `valueOf` and `parse` interpret a value, `getInstance` hints that the instance may be shared.

## Many parameters: Builder

Another trouble is a constructor with seven parameters, five of them optional. The call `new Pizza(30, true, false, true, false, null, 2)` is impossible to read, and mixing up two `boolean`s is very easy, with the compiler none the wiser. For such classes there is the **Builder** pattern: a helper object collects the settings one at a time and hands over the finished result at the end.

```java run
public class Main {
    public static void main(String[] args) {
        Pizza pizza = new Pizza.Builder(30)
                .cheese()
                .topping("mushrooms")
                .topping("olives")
                .build();
        System.out.println(pizza.describe());
    }
}

class Pizza {
    private final int size;
    private final boolean cheese;
    private final String toppings;

    private Pizza(Builder b) {
        this.size = b.size;
        this.cheese = b.cheese;
        this.toppings = b.toppings;
    }

    String describe() {
        return size + " cm, cheese: " + (cheese ? "yes" : "no")
                + ", toppings:" + toppings;
    }

    static class Builder {
        private final int size;             // a required parameter
        private boolean cheese;             // the rest have defaults
        private String toppings = "";

        Builder(int size) {
            this.size = size;
        }

        Builder cheese() {
            cheese = true;
            return this;                    // this is why chaining works
        }

        Builder topping(String name) {
            toppings += " " + name;
            return this;
        }

        Pizza build() {
            if (size < 10) throw new IllegalStateException("too small");
            return new Pizza(this);
        }
    }
}
```
```output
30 cm, cheese: yes, toppings: mushrooms olives
```

For now, think of a `static class` inside a class as an ordinary class that is "staying as a guest"; nested classes come at the end of the chapter. The point here is another: the `Builder` is mutable and temporary, while the `Pizza` itself is immutable and comes into the world complete, after the check in `build()`. For two or three parameters a builder is overkill. Reach for it when there are many and most of them are optional.

:::quiz
Why make the constructor private in a class with the factories `ofCelsius` and `ofKelvin`?
- [ ] A private constructor runs faster
- [ ] Otherwise the static methods could not call it
- [x] So that nobody can create an object bypassing the factories and mix up the units
- [ ] The compiler requires it if the class has static methods
! Static methods can see the constructor whatever its access level, and the compiler requires nothing of the kind. Privacy leaves only the entrances where the units are named explicitly.
:::

## What not to do in a constructor

Until the constructor has finished, the object is under construction. Therefore:

- Do not hand `this` out: do not add yourself to shared lists, do not register as an event listener. Somebody may use the object while its fields are empty.
- Do not call methods that can be **overridden** in a subclass. The subclass's code would run before its fields are filled in. You will see this trap live in the next lesson.
- Do not do heavy work: reading files, networking, long calculations. Nobody expects that of `new`. A factory with an honest name is better, `Config.load(path)` for example.

:::exercise A normalised fraction
Write a class `Fraction` for ordinary fractions. An object must *always* store the fraction in normal form: reduced, with a positive denominator.

- The constructor `Fraction(int num, int den)` throws an `IllegalArgumentException` if `den` is 0; otherwise it moves the sign to the numerator and divides both numbers by their greatest common divisor. The method `gcd` is already written.
- The constructor `Fraction(int whole)` creates a whole number (denominator 1) and calls the first one.
- `plus(Fraction other)` returns a *new* fraction, the sum of the two.
- `text()` returns `numerator/denominator`, or just the numerator if the denominator is 1.

@hint If `den < 0`, flip the sign of both numbers before reducing. You may assign new values to constructor parameters.
@hint `a/b + c/d = (a*d + c*b) / (b*d)`. There is no need to reduce in `plus`, the constructor does it.

```java starter
public class Main {
    public static void main(String[] args) {
        System.out.println(new Fraction(6, 8).text());
        System.out.println(new Fraction(1, -2).text());
        System.out.println(new Fraction(5).text());
        Fraction half = new Fraction(1, 2);
        System.out.println(half.plus(new Fraction(1, 3)).text());
        System.out.println(half.plus(half).text());
    }
}

class Fraction {
    final int num;
    final int den;

    Fraction(int num, int den) {
        // TODO: check, sign, reduction
        this.num = num;
        this.den = den;
    }

    Fraction(int whole) {
        this(0, 1); // TODO
    }

    Fraction plus(Fraction other) {
        return this; // TODO
    }

    String text() {
        return ""; // TODO
    }

    static int gcd(int a, int b) {
        return b == 0 ? Math.abs(a) : gcd(b, a % b);
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        System.out.println(new Fraction(6, 8).text());
        System.out.println(new Fraction(1, -2).text());
        System.out.println(new Fraction(5).text());
        Fraction half = new Fraction(1, 2);
        System.out.println(half.plus(new Fraction(1, 3)).text());
        System.out.println(half.plus(half).text());
    }
}

class Fraction {
    final int num;
    final int den;

    Fraction(int num, int den) {
        if (den == 0) {
            throw new IllegalArgumentException("zero denominator");
        }
        if (den < 0) {
            num = -num;
            den = -den;
        }
        int divisor = gcd(num, den);
        this.num = num / divisor;
        this.den = den / divisor;
    }

    Fraction(int whole) {
        this(whole, 1);
    }

    Fraction plus(Fraction other) {
        return new Fraction(num * other.den + other.num * den,
                den * other.den);
    }

    String text() {
        return den == 1 ? "" + num : num + "/" + den;
    }

    static int gcd(int a, int b) {
        return b == 0 ? Math.abs(a) : gcd(b, a % b);
    }
}
```
```output
3/4
-1/2
5
5/6
1
```
:::

## Summary

- A constructor guarantees that an object is in a meaningful state from its first moment. This is the place to check arguments.
- The default constructor exists only as long as you have not written any of your own.
- `this(...)` routes all the ways of creating an object to one main constructor; where it is absent, the compiler adds `super()`.
- A private constructor with static factories gives you names, shared instances and control. A Builder saves you from long parameter lists.
- In bytecode a constructor is called `<init>` and only fills in memory allocated by the `new` instruction.

The constructor is not the only code that runs while an object is being created. There are also field initialisers, blocks and the static part of the class, and the order in which it all happens can be surprising. That is what we sort out next.
