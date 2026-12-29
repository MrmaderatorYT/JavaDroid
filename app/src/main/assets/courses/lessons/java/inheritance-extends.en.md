# extends and super

A library lends books and magazines. The classes for them are almost identical: both have a title, a year and a method that describes them. The difference is a trifle: a book has an author, a magazine has an issue number. We could copy the class and change two lines. Then add a charge for late returns, to the book first, and forget about the magazine. Later maps, sheet music and discs would appear, and each would carry its own copy of the same mistakes.

What is common deserves to be written once. For that Java has **inheritance**: a new class takes an existing one as its base and adds something of its own.

```java run
public class Main {
    public static void main(String[] args) {
        Book book = new Book();
        book.title = "Kobzar";                // a field from Item
        book.year = 1840;                     // also from Item
        book.author = "Taras Shevchenko";     // a field of its own
        System.out.println(book.label() + ", " + book.author);
        System.out.println(book.age(2026));
    }
}

class Item {
    String title;
    int year;

    String label() {
        return title + " (" + year + ")";
    }

    int age(int currentYear) {
        return currentYear - year;
    }
}

class Book extends Item {
    String author;
}
```
```output
Kobzar (1840), Taras Shevchenko
186
```

There is one line in the body of `Book`, while the object has three fields and two methods. `Item` is called the **superclass**, or parent, and `Book` the **subclass**, or child.

## One object, not two

It is easy to imagine that a separate `Item` object lies inside the book. It does not. There is one object, its fields are simply laid out in layers: first the parent's layer, then the child's.

```text
      a Book object on the heap
 ┌─────────────────────────┐
 │ header: class Book      │
 ├─────────────────────────┤
 │ title  ●──► "Kobzar"    │  Item layer
 │ year   1840             │
 ├─────────────────────────┤
 │ author ●──► "Taras Sh…" │  Book layer
 └─────────────────────────┘
```

Thanks to this the method `label()`, compiled for `Item` once upon a time, works with a book unchanged: a book's `Item` layer is in the same place as in an ordinary `Item`.

What exactly is inherited?

- **Fields**: all of them. Private ones are *present* in the object too, but the subclass's code cannot access them.
- **Methods**: all except private ones. A subclass from another package does not get the package-private methods either.
- **Constructors**: no. Each class writes its own.

You can inherit from only one class. This is how Java avoids the question of whose method to take if two parents have the same one. Behaviour can be shared between several sources by means of interfaces, which have a lesson of their own.

## When it is appropriate: "is a kind of"

Inheritance promises more than a saving of lines. It states that **every book is a library item** (is-a). Wherever an `Item` is expected, a `Book` must do. Test yourself aloud. "A cat is an animal": good. "A car is an engine": nonsense. A car *has* an engine, so the engine should be a field. Inheriting merely for the sake of convenient methods is a common mistake, and we will talk about it in the lesson on composition.

## The parent's constructor: super(...)

So far our fields have been open and filled in by hand. Let us restore order, a constructor with mandatory parameters:

```java compile-fail
class Item {
    private final String title;

    Item(String title) {
        this.title = title;
    }
}

class Book extends Item {
    private final String author;

    Book(String title, String author) {
        this.author = author;
    }
}
```

The compiler: `constructor Item in class Item cannot be applied to given types`. Why, when we did not call anything? We did, only invisibly. Every constructor first turns to a constructor of the parent, and if you do not say which, `super()` is substituted. And `Item` has no constructor without parameters.

Only the parent itself can build the parent's layer: its fields are private, and its checks are known to it alone. So let us give it what it asks for:

```java run
public class Main {
    public static void main(String[] args) {
        Book book = new Book("Kobzar", 1840, "Taras Shevchenko");
        System.out.println(book.label());
        Magazine magazine = new Magazine("Science", 2026, 7);
        System.out.println(magazine.label());
    }
}

class Item {
    private final String title;
    private final int year;

    Item(String title, int year) {
        if (title.isBlank()) throw new IllegalArgumentException("title?");
        this.title = title;
        this.year = year;
    }

    String label() {
        return title + " (" + year + ")";
    }
}

class Book extends Item {
    private final String author;

    Book(String title, int year, String author) {
        super(title, year);             // the Item layer first
        this.author = author;           // then our own
    }

    @Override
    String label() {
        return author + ", " + super.label();
    }
}

class Magazine extends Item {
    private final int issue;

    Magazine(String title, int year, int issue) {
        super(title, year);
        this.issue = issue;
    }

    @Override
    String label() {
        return super.label() + ", no. " + issue;
    }
}
```
```output
Taras Shevchenko, Kobzar (1840)
Science (2026), no. 7
```

`super(title, year)` must come first (Java 25 relaxed this, as we mentioned in the lesson on constructors). From there the chain goes up: the `Book` constructor calls `Item`'s, which calls its own invisible `super()`, that is, `Object`'s. The bodies run in the opposite order, from the root to the leaves.

## super.method(): add to it, do not rewrite it

In the same example the subclasses **overrode** the method `label()`, that is, provided versions of their own with the same signature. The `@Override` mark asks the compiler to check that the parent really does have such a method.

If the old version is still needed, it is called through `super.label()`. Notice that `Book` cannot see the private fields `title` and `year`, and does not need to. It asks for the finished description and adds its own part. If `Item` starts printing the year differently tomorrow, both subclasses will pick that up by themselves.

Why not simply write `label()`? Because that is a call to our own method, which would call itself again, and so on without end, right up to a `StackOverflowError`. As for `super.super.label()`, the language has no such thing: jumping over the parent would mean getting around its rules.

:::quiz
Class `A` has a single constructor, `A(int x)`. Class `B extends A` declares no constructors. What happens?
- [x] Class `B` does not compile
- [ ] `B` inherits the constructor, and `new B(5)` works
- [ ] `new B()` works, and the field in `A` is zero
- [ ] An error occurs at run time, on the first `new B()`
! Constructors are not inherited. The compiler adds to `B` a default constructor containing `super()`, but there is no constructor `A()`. You have to write your own and call `super(...)` with an argument.
:::

## Object: the common root

If a class has no `extends`, its parent is `java.lang.Object`. So any class, directly or through its parents, is a descendant of `Object`, and every object already has a few methods:

| Method | What it does by default |
|---|---|
| `toString()` | text like `Book@1b6d3586` |
| `equals(other)` | compares references, like `==` |
| `hashCode()` | a number consistent with `equals` |
| `getClass()` | the object's real class |

This is exactly why `println` can print anything you like: it calls `toString()`, and everybody has one. How to override these methods properly is covered in the next chapter of the course.

## Up and down the hierarchy

A book is an item, so a reference to one can be put into a variable of type `Item`. That is an **upcast**. It happens by itself and is always safe:

```java run
public class Main {
    public static void main(String[] args) {
        Item[] shelf = {
            new Book("The Forest Song", "Lesia Ukrainka"),
            new Item("Map of the Carpathians"),
            new Book("The Stone Cross", "Stefanyk")
        };
        for (Item item : shelf) {
            System.out.print(item.title);
            if (item instanceof Book) {
                Book book = (Book) item;        // safe now
                System.out.print(" / " + book.author);
            }
            System.out.println();
        }
        System.out.println(null instanceof Item);
    }
}

class Item {
    final String title;
    Item(String title) { this.title = title; }
}

class Book extends Item {
    final String author;
    Book(String title, String author) {
        super(title);
        this.author = author;
    }
}
```
```output
The Forest Song / Lesia Ukrainka
Map of the Carpathians
The Stone Cross / Stefanyk
false
```

An array of items accepts books and everything else. But through a variable of type `Item` you can see only what is in `Item`: the compiler will not let you write `item.author`. The object itself has not changed, and the author is still in it. What has changed is the "opening" we look through.

To get to the author you need a **downcast**, `(Book) item`. Here the compiler takes your word for it, and the JVM checks at run time. Not every item is a book, so first we ask with the operator `instanceof`. It returns `true` if the object belongs to that class or to a subclass of it, and for `null` it is always `false`.

And if you do not ask?

```java run jvm throws
public class Main {
    public static void main(String[] args) {
        Item item = new Magazine();
        Book book = (Book) item;
        System.out.println(book);
    }
}

class Item {}
class Book extends Item {}
class Magazine extends Item {}
```
```output
Exception in thread "main" java.lang.ClassCastException: class Magazine cannot be cast to class Book (Magazine and Book are in unnamed module of loader 'app')
	at Main.main(Main.java:4)
```

`ClassCastException` means: "you promised a book, and this is a magazine". A reference cast never *converts* the object. It is not `(int) 3.7`, where a new number is born. It only changes the view of the same object, and if that view is impossible, the program stops.

> [!TIP]
> Since Java 16 the check and the cast are written in one go: `if (item instanceof Book book) { ... book.author ... }`. This is the beginning of the large topic of pattern matching, which has a chapter of its own. And frequent `instanceof` altogether hints that the behaviour had better move into the classes themselves, which is what the very next lesson is about.

:::quiz
`Item x = new Book("The Forest Song", "Lesia Ukrainka");` Why does `x.author` not compile?
- [ ] The field `author` disappeared when the object was assigned to a variable of type `Item`
- [x] The compiler goes by the type of the variable, and `Item` has no field `author`
- [ ] Fields of subclasses are always private
- [ ] You have to call `super.author` first
! The object is intact, and the author is in it. But the compiler checks code against the declared type of the variable, because in general it does not know what the variable holds. The cast `((Book) x).author` gives the access back.
:::

## Fields are not overridden

A subclass can replace methods. What happens if you declare a field with the same name? Nothing good:

```java run
public class Main {
    public static void main(String[] args) {
        Book book = new Book();
        Item sameBook = book;
        System.out.println(book.type);
        System.out.println(sameBook.type);
        System.out.println(book.describe());
    }
}

class Item {
    String type = "item";

    String describe() {
        return "This is: " + type;
    }
}

class Book extends Item {
    String type = "book";
}
```
```output
book
item
This is: item
```

There are now *two* fields `type` in one object, one in each layer. The lower one **hides** the upper one rather than replacing it. Which of them you read is decided by the type of the variable, as early as compile time. The method `describe()` is written in `Item`, so it sees the field of `Item`. There is no benefit in this, only confusion, so do not reuse the names of the parent's fields. Private fields make this problem almost invisible, which is one more argument for them.

## final: a full stop in the hierarchy

Sometimes no continuation is wanted. A `final class` cannot have subclasses, and a `final` method cannot be overridden:

```java compile-fail
class Fake extends String {
}
```

`cannot inherit from final String`. Imagine it were otherwise. Somebody creates a string that says "the path is safe" when first checked, and returns different text the second time. All the protection that relies on strings being immutable would crumble. That is why `String`, `Integer` and `LocalDate` are final.

Inheritance makes the subclass dependent on the insides of the parent, and writing a class fit for that is hard. A sensible habit is this: if a class was not conceived as a base for others, make it `final`. You can lift that restriction some time later without hurting anyone, but you cannot add it later.

:::exercise Animals in a shelter
There is a class `Animal` with a name and an age. Write two subclasses.

- `Dog` has an additional field `int walks` (walks per day). Its `card()` returns the parent's card and adds `, walks: 2`.
- `Parrot` has a field `String phrase`. Its `card()` adds `, says: "Ahoy"`.
- The method `talkative(Animal[] all)` in `Main` counts how many parrots there are in the array.

Both constructors take the name, the age and the additional value, in exactly that order.

@hint The first line of the constructor is `super(name, age);`.
@hint Do not repeat the format of the card, call `super.card()` instead.
@hint Quotation marks inside a string are written as `\"`.

```java starter
public class Main {
    public static void main(String[] args) {
        Animal[] all = {
            new Dog("Rex", 4, 2),
            new Parrot("Jaco", 11, "Ahoy"),
            new Animal("Purrcy", 3),
            new Parrot("Kesha", 2, "Hello")
        };
        for (Animal a : all) {
            System.out.println(a.card());
        }
        System.out.println("parrots: " + talkative(all));
    }

    static int talkative(Animal[] all) {
        return 0; // TODO
    }
}

class Animal {
    private final String name;
    private final int age;

    Animal(String name, int age) {
        this.name = name;
        this.age = age;
    }

    String card() {
        return name + ", age: " + age;
    }
}

class Dog extends Animal {
    Dog(String name, int age, int walks) {
        super(name, age);
        // TODO
    }
}

class Parrot extends Animal {
    Parrot(String name, int age, String phrase) {
        super(name, age);
        // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Animal[] all = {
            new Dog("Rex", 4, 2),
            new Parrot("Jaco", 11, "Ahoy"),
            new Animal("Purrcy", 3),
            new Parrot("Kesha", 2, "Hello")
        };
        for (Animal a : all) {
            System.out.println(a.card());
        }
        System.out.println("parrots: " + talkative(all));
    }

    static int talkative(Animal[] all) {
        int count = 0;
        for (Animal a : all) {
            if (a instanceof Parrot) count++;
        }
        return count;
    }
}

class Animal {
    private final String name;
    private final int age;

    Animal(String name, int age) {
        this.name = name;
        this.age = age;
    }

    String card() {
        return name + ", age: " + age;
    }
}

class Dog extends Animal {
    private final int walks;

    Dog(String name, int age, int walks) {
        super(name, age);
        this.walks = walks;
    }

    @Override
    String card() {
        return super.card() + ", walks: " + walks;
    }
}

class Parrot extends Animal {
    private final String phrase;

    Parrot(String name, int age, String phrase) {
        super(name, age);
        this.phrase = phrase;
    }

    @Override
    String card() {
        return super.card() + ", says: \"" + phrase + "\"";
    }
}
```
```output
Rex, age: 4, walks: 2
Jaco, age: 11, says: "Ahoy"
Purrcy, age: 3
Kesha, age: 2, says: "Hello"
parrots: 2
```
:::

## Summary

- `extends` adds a layer of the class's own fields and methods to the parent's layer. There is still one object.
- Inherit only when "is a kind of" holds true, not to save lines.
- Constructors are not inherited: the subclass calls `super(...)` so that the parent builds its own part.
- `super.method()` lets you add to the parent's behaviour instead of copying it.
- Casting up is safe, casting down is safe after an `instanceof` check; otherwise expect a `ClassCastException`.
- Fields are not overridden, they are hidden. Avoid identical names.

In the exercise the line `a.card()` called a different version of the method each time, although the variable had the type `Animal`. How the JVM chooses the right one we find out in the lesson on polymorphism.
