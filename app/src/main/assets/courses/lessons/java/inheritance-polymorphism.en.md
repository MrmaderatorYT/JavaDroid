# Polymorphism and dynamic dispatch

A delivery service works out prices. There is a courier, the post and pickup in person. Without inheritance the code would look like this:

```java
static int price(String kind, int km) {
    if (kind.equals("courier")) return 60 + km * 12;
    if (kind.equals("post")) return 85;
    if (kind.equals("pickup")) return 0;
    throw new IllegalArgumentException(kind);
}
```

Next to it live identical chains for the delivery time, for the description, for the maximum weight. To add a drone you have to find them all. Miss one, and you will hear about it from a customer.

We would like every way of delivery to know its own price, and the code that adds things up not to care who exactly is in front of it. We saw the parts of this mechanism in the last lesson. Let us put them together:

```java run
public class Main {
    public static void main(String[] args) {
        Delivery[] options = {new Courier(), new Post(), new Pickup()};
        for (Delivery d : options) {
            System.out.println(d.name() + ": " + d.price(10) + " UAH");
        }
    }
}

class Delivery {
    String name() { return "unknown"; }
    int price(int km) { return 0; }
}

class Courier extends Delivery {
    @Override
    String name() { return "courier"; }

    @Override
    int price(int km) { return 60 + km * 12; }
}

class Post extends Delivery {
    @Override
    String name() { return "post"; }

    @Override
    int price(int km) { return 85; }
}

class Pickup extends Delivery {
    @Override
    String name() { return "pickup"; }
}
```
```output
courier: 180 UAH
post: 85 UAH
pickup: 0 UAH
```

The loop contains one and the same line, `d.price(10)`, and each time different code runs. To add a drone it is enough to write a class `Drone`; the loop does not have to be touched. This is **polymorphism** ("many forms"): one request, different behaviour depending on who answers.

## Two types of one variable

Two types take part in the line `Delivery d = new Courier();`, and confusing them gives rise to most misunderstandings:

- the **static type** is the declared one: `Delivery`. The compiler knows it, and it does not change.
- the **dynamic type** is the class of the actual object: `Courier`. It is known only at run time and may change after the next assignment.

They divide the work. By the static type the compiler decides *whether* the method may be called and *what its signature is*. By the dynamic type the JVM chooses *whose version* runs. This is called **dynamic dispatch**, or late binding.

## How the JVM finds the right method

Does the machine look the method up by name every time, from the subclass upwards to the parent? That would be correct but slow. In fact HotSpot, like most virtual machines, prepares a table in advance. When a class is loaded, a **virtual method table** (vtable) is built for it: a list of code addresses. First the parent's table is copied, then the rows of overridden methods are replaced, and new methods are added at the end.

```text
 Delivery vtable      Courier vtable       Pickup vtable
┌─────────────────┐ ┌─────────────────┐ ┌──────────────────┐
│ ... of Object   │ │ ... of Object   │ │ ... of Object    │
│ 5 Delivery.name │ │ 5 Courier.name  │ │ 5 Pickup.name    │
│ 6 Delivery.price│ │ 6 Courier.price │ │ 6 Delivery.price │
└─────────────────┘ └─────────────────┘ └──────────────────┘
        price has the same number in all of them: 6
```

(The numbers here are made up.) What matters is that `price` has the same number throughout the family. So the bytecode instruction `invokevirtual`, which stands behind the call `d.price(10)`, comes down to three steps:

1. take the reference to the object's class from its header;
2. read row number 6 in the table of that class;
3. jump to the address.

No searching at all, however many storeys the hierarchy has. `Pickup` did not override the price, so its table simply contains the address of the parent's version.

> [!DEEP]
> In hot code even these steps are often absent. The JIT compiler keeps track of which classes really turn up at a given place. If it is the same one all the time, the JIT inlines the body of the method right into the loop, leaving a cheap check, "is this still a `Courier`?". So small methods and overriding usually cost nothing, and there is no need to give them up for the sake of speed. The JIT has a lesson of its own.

:::quiz
`Delivery d = new Pickup(); d.price(10);` Who decides what to run, and at which stage?
- [ ] The compiler puts in the address of `Pickup.price` right away
- [ ] The compiler puts in `Delivery.price`, because that is the type of the variable
- [x] The compiler checks that `Delivery` has `price(int)`, and the JVM chooses the version by the real class
- [ ] The JVM looks for the method by name among all loaded classes every time
! The duties are divided: permission and signature go by the static type, the choice of version by the dynamic one. `Pickup` did not override the price, so its table holds the parent's version and the result is 0, but we find that out only at run time.
:::

## @Override: insurance against typos

The annotation `@Override` does not affect how the program works. It asks the compiler: "check that I really am overriding something". Here is what it is for:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        System.out.println(new Ticket());
    }
}

class Ticket {
    @Override
    public String tostring() {
        return "ticket";
    }
}
```

`method does not override or implement a method from a supertype`. The letter `s` should have been a capital. Without the annotation the code would have compiled happily, `println` would have called the real `toString()` from `Object`, and you would have stared at `Ticket@5ca881b5` for a long time. Always write `@Override`.

The second typical slip is more insidious. Here the name is right, but the parameters are different:

```java run
public class Main {
    public static void main(String[] args) {
        Point a = new Point(1, 2);
        Point b = new Point(1, 2);
        Object c = b;
        System.out.println(a.equals(b));
        System.out.println(a.equals(c));
    }
}

class Point {
    final int x;
    final int y;

    Point(int x, int y) {
        this.x = x;
        this.y = y;
    }

    // Looks like overriding, but this is overloading!
    boolean equals(Point other) {
        return x == other.x && y == other.y;
    }
}
```
```output
true
false
```

The object is the same, the answers differ. In `Object` the method has the signature `equals(Object)`, and we added another one *next to it*, `equals(Point)`. Now the class has two of them, and the compiler chooses between them by the static type of the argument. Collections, by the way, call `equals(Object)`, so they will ignore our version.

## Overloading and overriding

The words are similar, the mechanisms are opposites:

| | Overloading | Overriding |
|---|---|---|
| What it is | several methods with one name and different parameters | a new version of the parent's method with the same parameters |
| Who chooses | the compiler | the JVM |
| By what | the static types of the arguments | the dynamic type of the object before the dot |

Both can meet in one call, and then it is important not to get lost:

```java run
public class Main {
    public static void main(String[] args) {
        Animal animal = new Cat();
        Vet vet = new Vet();
        vet.treat(animal);
        vet.treat(new Cat());
        animal.speak();
    }
}

class Vet {
    void treat(Animal a) { System.out.println("examining an animal"); }
    void treat(Cat c) { System.out.println("examining a cat"); }
}

class Animal {
    void speak() { System.out.println("..."); }
}

class Cat extends Animal {
    @Override
    void speak() { System.out.println("miaow"); }
}
```
```output
examining an animal
examining a cat
miaow
```

In the first call the argument is a cat, but the compiler sees a variable of type `Animal` and writes `treat(Animal)` into the bytecode once and for all. Arguments take no part in dynamic dispatch, only the object before the dot does. That is why behaviour that depends on the kind of animal is put into the animal itself.

:::quiz
There are `Object[] items = {"text", 42};` and the methods `show(Object o)`, `show(String s)`, `show(Integer i)` in one class. What does `for (Object o : items) show(o);` call?
- [x] `show(Object)` twice
- [ ] `show(String)`, then `show(Integer)`
- [ ] Nothing: the call is ambiguous and does not compile
- [ ] `show(String)`, then `show(Object)`
! The loop variable has the static type `Object`, so the compiler chooses `show(Object)` once and for all iterations. Overloading is not reconsidered at run time.
:::

## What is not polymorphic

Dynamic choice applies only to ordinary instance methods. Everything else is tied to the static type:

```java run
public class Main {
    public static void main(String[] args) {
        Parent p = new Child();
        System.out.println(p.field);
        p.run();
        Parent.hello();
        Child.hello();
    }
}

class Parent {
    String field = "field of Parent";

    static void hello() { System.out.println("hello from Parent"); }

    private void step() { System.out.println("step of Parent"); }

    void run() { step(); }
}

class Child extends Parent {
    String field = "field of Child";

    static void hello() { System.out.println("hello from Child"); }

    void step() { System.out.println("step of Child"); }
}
```
```output
field of Parent
step of Parent
hello from Parent
hello from Child
```

- **Fields** are hidden. The compiler works out which field to read from the type of the variable.
- **Private methods** are invisible to a subclass, so it cannot override them. `Child.step()` is a new, independent method with the same name. And that is a good thing: the parent's internal kitchen is protected from accidental coincidences.
- **Static methods** belong to the class, there is no object in front of them, so there is nothing to choose by. Identical static methods also *hide* one another.
- **Constructors** are called by the exact name of the class.

## The rules of overriding

A subclass may be used wherever the parent is expected. So its version of a method must keep the promises the parent has made. All the rules follow from this principle, not from a whim:

- **Parameters** are the same. Otherwise it is overloading.
- **Access** is no narrower. If the parent promised `public`, you cannot make the method `private`, because somebody calls it through the parent's type.
- **The result** is of the same type or a subtype of it. This is a **covariant return type**: whoever was expecting an `Animal` will be happy with a cat as well.
- **Checked exceptions** are no broader than those declared by the parent. The caller has prepared only for those. (What kind of exceptions these are is explained in the chapter on them.)
- The method is not `final`, not `static` and not `private`.

The access rule is most often broken when overriding `toString`:

```java compile-fail
class Ticket {
    @Override
    String toString() {
        return "ticket";
    }
}
```

`attempting to assign weaker access privileges; was public`. The parent's method is public, and we forgot `public`, so we got narrower, package-private access.

And here is a covariant result in action. The subclass makes its return type more precise, and an unnecessary cast disappears:

```java run
public class Main {
    public static void main(String[] args) {
        CatShelter shelter = new CatShelter();
        shelter.adopt().purr();             // no cast to Cat

        Shelter general = shelter;
        System.out.println(general.adopt().getClass().getSimpleName());
    }
}

class Animal {}

class Cat extends Animal {
    void purr() { System.out.println("purr"); }
}

class Shelter {
    Animal adopt() { return new Animal(); }
}

class CatShelter extends Shelter {
    @Override
    Cat adopt() { return new Cat(); }
}
```
```output
purr
Cat
```

> [!DEEP]
> To the JVM the return type is part of the method's descriptor, so `Animal adopt()` and `Cat adopt()` are different to it. To make overriding work, `javac` secretly adds to `CatShelter` a **bridge method**, `Animal adopt()`, which simply calls `Cat adopt()`. You can see it with `javap -v` by the mark `ACC_BRIDGE`. We will meet bridges again in the lesson on type erasure.

## What it is all for

Polymorphism turns dependencies around. In the first version the code that worked out the price knew every kind of delivery. In the second it knows only the word `Delivery`, and kinds of delivery can appear after it has been written and compiled, even be written by other people. `println` was written in the nineties, and it prints the class you wrote today, because all it agreed on was `toString()`.

Conditional statements have not become bad because of this. If there are always two kinds and a single action, `if` is simpler. Polymorphism wins when the same branching by kind is repeated in different places.

:::exercise Payroll
There is a class `Employee` with a name and a base salary. Complete the subclasses so that the method `payroll` calculates the total **without using `instanceof`**.

- `Employee.pay()` returns the base salary.
- `Seller` receives the base salary plus 10% of sales (integer division: `sales / 10`).
- `Intern` receives half the base salary (integer division).
- `Manager` receives the base salary plus 500 for every subordinate.
- `payroll` prints a line `name: amount` for each person, and then `total: amount`.

@hint The fields `name` and `base` are available to the subclasses because they have package-private access.
@hint In `Seller` and `Manager` you can call `super.pay()` and add your own part.

```java starter
public class Main {
    public static void main(String[] args) {
        payroll(new Employee[] {
            new Employee("Hanna", 20000),
            new Seller("Bohdan", 12000, 95000),
            new Intern("Vira", 15001),
            new Manager("Danylo", 30000, 4)
        });
    }

    static void payroll(Employee[] staff) {
        // TODO
    }
}

class Employee {
    final String name;
    final int base;

    Employee(String name, int base) {
        this.name = name;
        this.base = base;
    }

    int pay() {
        return base;
    }
}

class Seller extends Employee {
    final int sales;

    Seller(String name, int base, int sales) {
        super(name, base);
        this.sales = sales;
    }
    // TODO
}

class Intern extends Employee {
    Intern(String name, int base) {
        super(name, base);
    }
    // TODO
}

class Manager extends Employee {
    final int reports;

    Manager(String name, int base, int reports) {
        super(name, base);
        this.reports = reports;
    }
    // TODO
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        payroll(new Employee[] {
            new Employee("Hanna", 20000),
            new Seller("Bohdan", 12000, 95000),
            new Intern("Vira", 15001),
            new Manager("Danylo", 30000, 4)
        });
    }

    static void payroll(Employee[] staff) {
        int total = 0;
        for (Employee e : staff) {
            int pay = e.pay();
            System.out.println(e.name + ": " + pay);
            total += pay;
        }
        System.out.println("total: " + total);
    }
}

class Employee {
    final String name;
    final int base;

    Employee(String name, int base) {
        this.name = name;
        this.base = base;
    }

    int pay() {
        return base;
    }
}

class Seller extends Employee {
    final int sales;

    Seller(String name, int base, int sales) {
        super(name, base);
        this.sales = sales;
    }

    @Override
    int pay() {
        return super.pay() + sales / 10;
    }
}

class Intern extends Employee {
    Intern(String name, int base) {
        super(name, base);
    }

    @Override
    int pay() {
        return super.pay() / 2;
    }
}

class Manager extends Employee {
    final int reports;

    Manager(String name, int base, int reports) {
        super(name, base);
        this.reports = reports;
    }

    @Override
    int pay() {
        return super.pay() + 500 * reports;
    }
}
```
```output
Hanna: 20000
Bohdan: 21500
Vira: 7500
Danylo: 32000
total: 81000
```
:::

## Summary

- The static type determines what may be called, the dynamic type whose version of the method runs.
- `invokevirtual` takes the address from the method table of the class; a method has the same number throughout the family, so there is no searching.
- Overloading is resolved by the compiler from the types of the arguments, overriding by the JVM from the object before the dot.
- Fields, static methods and private methods are not polymorphic.
- An overriding method may not promise less than the parent: neither narrower access nor a broader result.
- Always write `@Override`, it catches typos.

One inconvenience remains: in `Delivery` we had to invent a meaningless "unknown" and a zero price. Why have a version that nobody is supposed to call? Abstract classes give the answer.
