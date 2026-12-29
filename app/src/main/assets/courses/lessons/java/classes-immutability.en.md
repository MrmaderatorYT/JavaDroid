# Immutable objects

Two friends order food to the same address. Then one of them moves house and corrects the address in one of the orders:

```java run
public class Main {
    public static void main(String[] args) {
        Address home = new Address("Franko Street", 12);
        Order pizza = new Order("Olena", home);
        Order sushi = new Order("Marko", home);

        sushi.address.street = "Green Street";
        System.out.println(pizza.describe());
        System.out.println(sushi.describe());
    }
}

class Address {
    String street;
    int house;

    Address(String street, int house) {
        this.street = street;
        this.house = house;
    }
}

class Order {
    final String client;
    final Address address;

    Order(String client, Address address) {
        this.client = client;
        this.address = address;
    }

    String describe() {
        return client + ": " + address.street + ", " + address.house;
    }
}
```
```output
Olena: Green Street, 12
Marko: Green Street, 12
```

Olena's pizza has gone to Green Street. Both orders hold a reference to *one* address object, and a change made for one caught up with the other. This is called the **aliasing** problem: the same thing is available under different names. In a real program these lines would be separated by several files and a month of time, and connecting them is far from easy.

Note that the field `address` is declared `final`, and that did not help. `final` forbids redirecting the reference to another object, but says nothing about the contents of that object.

We could copy the address every time we pass it on. Or we could make sure that nobody can change it. Then sharing it is safe: it does not matter how many aliases it has if it is always the same. That is how `String`, `Integer`, `BigDecimal` and `LocalDate` behave, and you have relied on this property many times without even thinking about it.

## The recipe for an immutable class

An **immutable** object never changes its visible state after it has been created. Getting such a class takes five steps:

1. The class is declared `final`, so that nobody creates an "almost immutable" subclass with a mutable field.
2. All fields are `private final`.
3. There are no methods that change the fields.
4. Mutable data received in the constructor is *copied*.
5. Mutable data is also given out only as copies.

An address made of a string and a number needs only the first three, because `String` and `int` are themselves immutable:

```java run
public class Main {
    public static void main(String[] args) {
        Address home = new Address("Franko Street", 12);
        Address moved = home.withStreet("Green Street").withHouse(7);
        System.out.println(home.text());
        System.out.println(moved.text());
    }
}

final class Address {
    private final String street;
    private final int house;

    Address(String street, int house) {
        if (house <= 0) throw new IllegalArgumentException("house?");
        this.street = street;
        this.house = house;
    }

    Address withStreet(String newStreet) {
        return new Address(newStreet, house);
    }

    Address withHouse(int newHouse) {
        return new Address(street, newHouse);
    }

    String text() {
        return street + ", " + house;
    }
}
```
```output
Franko Street, 12
Green Street, 7
```

The place of setters has been taken by **with-methods**. They leave `this` alone and return a new object in which one value is different. In the same way `LocalDate.plusDays` returns a new date and `String.toUpperCase` a new string. The new order gets the new address, the old one keeps the old, and the pizza arrives where it should. What is more, every changed copy goes through the constructor, so the checks apply to it too.

> [!WARNING]
> The classic mistake with immutable objects is to forget about the result. The line `home.withStreet("Green Street");` does nothing useful by itself: a new object is created and thrown away at once. `name.trim();` is just as futile. The result has to be assigned.

## An array inside: two holes

Everything gets more complicated when one of the fields is something mutable. Take the timetable of a club whose days are stored in an array. The field is private and `final`, there are no setters, so steps 1–3 have been carried out flawlessly:

```java run
public class Main {
    public static void main(String[] args) {
        int[] days = {1, 3, 5};
        Schedule schedule = new Schedule(days);

        days[0] = 99;                       // the hole on the way in
        System.out.println(schedule.text());

        schedule.days()[1] = -7;            // the hole on the way out
        System.out.println(schedule.text());
    }
}

final class Schedule {
    private final int[] days;

    Schedule(int[] days) {
        this.days = days;
    }

    int[] days() {
        return days;
    }

    String text() {
        return java.util.Arrays.toString(days);
    }
}
```
```output
[99, 3, 5]
[99, -7, 5]
```

An array is an object, and we stored and gave out a *reference* to it. The insides of the timetable turned out to be accessible both to whoever created it and to whoever just wanted to have a look:

```text
 days (in main) ●────┐
                     ▼
 schedule.days ●──► [1, 3, 5]  ◄── result of days()
                     ▲
           one array, three references
```

We close both holes with **defensive copies**:

```java run
public class Main {
    public static void main(String[] args) {
        int[] days = {1, 3, 5};
        Schedule schedule = new Schedule(days);

        days[0] = 99;
        schedule.days()[1] = -7;
        System.out.println(schedule.text());
    }
}

final class Schedule {
    private final int[] days;

    Schedule(int[] days) {
        this.days = days.clone();           // a copy of our own
        for (int day : this.days) {
            if (day < 1 || day > 7) {
                throw new IllegalArgumentException("day " + day);
            }
        }
    }

    int[] days() {
        return days.clone();                // a copy to take away
    }

    String text() {
        return java.util.Arrays.toString(days);
    }
}
```
```output
[1, 3, 5]
```

Notice the order in the constructor: first the copy, then the check of the *copy*. If you check the original and copy it afterwards, another thread may manage to swap an element at that very moment, and the wrong value will get inside as if it had been checked. Attacks of this kind have a name of their own, *time-of-check to time-of-use*.

The old class `java.util.Date` suffers from the same disease. It looks like a simple value, yet it is mutable, because it has a method `setTime`. A field of type `Date` needs copies just as an array does. Its successor `LocalDate` is immutable and needs no copying. That is one of the reasons why the package `java.time` appeared in Java 8.

For lists there are ready-made tools. `List.copyOf(list)` makes an immutable copy, so you can both store it and give it out without any further copying. `Collections.unmodifiableList(list)`, on the other hand, is only a *window* onto somebody else's list: you cannot change anything through it, but if somebody changes the original, what you see in the window changes too. There is more on this in the chapter on collections.

> [!NOTE]
> A copy of an array is shallow. For an array of objects `clone()` copies the references, not the objects themselves. For a `String[]` that is enough, because strings are immutable. For a `StringBuilder[]` you would have to copy every element.

:::quiz
A class is `final`, all its fields are `private final`, there are no methods that change it. One field has the type `StringBuilder`, and the method `text()` returns it. Is the class immutable?
- [ ] Yes, because the field is `final`
- [ ] Yes, because the `StringBuilder` can only be changed inside the class
- [ ] No, because an immutable class cannot have fields of reference types
- [x] No: whoever receives the `StringBuilder` can call `append` and change the state of the object
! `final` applies to the reference, not to the contents. Reference fields are allowed, but they should either point to immutable objects (`String`) or never be let out without a copy. Here it would be better to return a `String`.
:::

## What we get for it

**Safe sharing.** One object can be handed to anyone you like, and nobody needs to be asked whether they are going to spoil it. The string pool and the cache of small `Integer`s exist only because of this.

**Easy reasoning.** The value was checked once in the constructor, and it is correct for ever. If you see a strange address in the debugger, you only have to find where it was *created*. There is no need to look for whoever changed it later.

**Thread safety.** A race condition arises when somebody writes while somebody else is reading. If nobody writes, there is no problem, and no locks are needed.

**Reliable keys.** A hash table looks for a key by a number calculated from its contents. Change the contents, and the key is no longer "on its own shelf":

```java run
Set<List<String>> teams = new HashSet<>();
List<String> team = new ArrayList<>();
team.add("Olena");
teams.add(team);
System.out.println(teams.contains(team));

team.add("Marko");                      // the key has changed
System.out.println(teams.contains(team));
System.out.println(teams.size());
```
```output
true
false
1
```

The set claims that the team is not in it, although the size is one and the object is the very same. It lies in the bucket chosen by the old contents, and is looked for by the new ones. With an immutable key this cannot happen. How exactly a hash table works we will see in the chapter on collections.

## And what does it cost

Every change creates a new object, and that is the first objection that comes to mind. Mostly it is exaggerated. Allocating a small object on the JVM heap is a matter of a few instructions, and the garbage collector clears away short-lived objects cheaply. Besides, immutability *saves* copies: an address shared by a hundred orders does not have to be copied.

The real price appears when a large object is changed many times in a row. You know the example: adding strings in a loop copies all the accumulated text each time. You know the answer as well: `StringBuilder`, a mutable helper that puts the result together and at the end hands over an immutable `String`. This is a general pattern: *the mutable is local and temporary, the immutable is shared and long-lived*. The Builder from the lesson on constructors works the same way.

> [!DEEP]
> `final` fields have a special status in the Java memory model. If you pass an ordinary object to another thread without synchronisation, that thread may see the reference before the filled-in fields, that is, catch the zeros. For `final` fields the specification (JLS 17.5) guarantees that every thread which obtained the reference after the constructor finished will see them correctly filled in. This is called *safe publication*. The guarantee disappears if the constructor itself lets `this` out before it has finished. Why threads can see such wonders in the first place is explained in the chapter on the memory model.

### Immutable on the outside

The definition speaks of *visible* state. Inside, an object may remember things as long as this is not noticeable from outside. `String` does so: it calculates the string's hash on the first request and keeps it in a private non-`final` field. Every call to `hashCode()` gives the same answer, only the second one is faster.

## A shorter way

Classes like `Address` are so common that Java 16 gained a separate construct for them, the **record**: `record Address(String street, int house) {}`. The compiler itself makes the fields `private final` and adds the constructor, the reading methods and the comparison. Records have a lesson of their own. But the compiler will not make defensive copies for you, so an array inside a record has the same two holes. You need to know the recipe either way.

Should you make everything immutable? No. A player in a game who moves every frame, a network connection or a shopping basket change by their very nature. A sensible habit is this: *make a class immutable first, and mutable when there is a reason for it*. Values (money, a date, a coordinate, an address) almost always gain from immutability.

:::quiz
The constructor is `Team(List<String> names) { this.names = Collections.unmodifiableList(names); }`. Why is `Team` not immutable?
- [ ] The method `unmodifiableList` returns `null` for an empty list
- [x] Whoever created the team still has the original list and can change it
- [ ] Elements can be added to the result of `unmodifiableList` with `add`
- [ ] The field `names` cannot be declared `final`
! `unmodifiableList` does not copy, it wraps. Nothing can be changed through the wrapper, `add` will throw an exception, but changes to the original show through it. `List.copyOf(names)` would break that link.
:::

:::exercise An immutable route
Complete the class `Route`, a route made of stops in an array of strings. The class must be truly immutable.

- The constructor takes an array of names and stores a copy.
- `stops()` returns a copy of the array.
- `with(String stop)` returns a *new* route with a stop added at the end.
- `reversed()` returns a *new* route in the opposite direction.
- `text()` joins the names with ` - `.

@hint `Arrays.copyOf(array, array.length + 1)` creates a longer array with an empty place at the end.
@hint For `reversed` create a new array of the same length and fill it in a loop: element `i` is taken from `length - 1 - i`.
@hint `String.join(" - ", array)` can join an array of strings.

```java starter
import java.util.Arrays;

public class Main {
    public static void main(String[] args) {
        String[] raw = {"Kyiv", "Zhytomyr"};
        Route route = new Route(raw);
        raw[0] = "Odesa";
        route.stops()[1] = "Odesa";

        Route longer = route.with("Rivne").with("Lviv");
        System.out.println(route.text());
        System.out.println(longer.text());
        System.out.println(longer.reversed().text());
        System.out.println(longer.text());
    }
}

final class Route {
    private final String[] stops;

    Route(String[] stops) {
        this.stops = stops; // TODO
    }

    String[] stops() {
        return stops; // TODO
    }

    Route with(String stop) {
        return this; // TODO
    }

    Route reversed() {
        return this; // TODO
    }

    String text() {
        return Arrays.toString(stops); // TODO
    }
}
```
```java solution
import java.util.Arrays;

public class Main {
    public static void main(String[] args) {
        String[] raw = {"Kyiv", "Zhytomyr"};
        Route route = new Route(raw);
        raw[0] = "Odesa";
        route.stops()[1] = "Odesa";

        Route longer = route.with("Rivne").with("Lviv");
        System.out.println(route.text());
        System.out.println(longer.text());
        System.out.println(longer.reversed().text());
        System.out.println(longer.text());
    }
}

final class Route {
    private final String[] stops;

    Route(String[] stops) {
        this.stops = stops.clone();
    }

    String[] stops() {
        return stops.clone();
    }

    Route with(String stop) {
        String[] longer = Arrays.copyOf(stops, stops.length + 1);
        longer[stops.length] = stop;
        return new Route(longer);
    }

    Route reversed() {
        String[] result = new String[stops.length];
        for (int i = 0; i < result.length; i++) {
            result[i] = stops[stops.length - 1 - i];
        }
        return new Route(result);
    }

    String text() {
        return String.join(" - ", stops);
    }
}
```
```output
Kyiv - Zhytomyr
Kyiv - Zhytomyr - Rivne - Lviv
Lviv - Rivne - Zhytomyr - Kyiv
Kyiv - Zhytomyr - Rivne - Lviv
```
:::

## Summary

- A mutable object referred to from several places produces surprising changes at a distance.
- The recipe: a `final` class, `private final` fields, no methods that change anything, defensive copies on the way in and on the way out.
- `final` protects the reference, not the contents of the array or other object behind it.
- Instead of setters, use with-methods that return new objects. Do not forget to assign the result.
- Immutable objects can be shared safely between parts of a program, between threads and in the role of keys.

Several times now we have come across a class declared inside another class. It is time to sort out what kinds there are, and why one of them quietly holds on to memory.
