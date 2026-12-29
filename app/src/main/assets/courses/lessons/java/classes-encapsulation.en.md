# Encapsulation, packages and access modifiers

The account's constructor checks that the balance is not negative. We were proud of that check for two whole lessons. And now somebody writes one line:

```java run
public class Main {
    public static void main(String[] args) {
        Account account = new Account(100);
        account.withdraw(500);
        System.out.println(account.balance);

        account.balance -= 500;     // or like this
        System.out.println(account.balance);
    }
}

class Account {
    int balance;

    Account(int balance) {
        if (balance < 0) throw new IllegalArgumentException("debt");
        this.balance = balance;
    }

    void withdraw(int amount) {
        if (amount <= 0 || amount > balance) {
            System.out.println("refused");
            return;
        }
        balance -= amount;
    }
}
```
```output
refused
100
-400
```

The method `withdraw` guards the door vigilantly, but there is no wall next to it. The field is open, and a single `-=` gets around all the checks. If that is possible in one place, the balance can no longer be assumed non-negative *anywhere*, and every method has to check everything again.

## A wall around the data

The fix consists of one word:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        Account account = new Account();
        account.balance -= 500;
    }
}

class Account {
    private int balance = 100;
}
```

`balance has private access in Account`. Now only the methods of the class itself change the balance. There are a few of them, they sit next to each other, and all of them can be read in a minute. If each one leaves the balance non-negative, and the constructor starts with a non-negative one, then the balance is *always* non-negative. That is a real proof, not a hope. We have already called a condition that holds between all method calls an **invariant**, and it is closed fields that make it possible to guarantee one.

This technique is called **encapsulation**. The class is split into two parts:

- the **interface**: what is promised to others, the constructors and methods visible from outside;
- the **implementation**: how it is done, the fields and helper methods.

The second advantage shows later, as the program grows. What nobody sees can be changed freely. If you decide to store the money in kopiykas in a `long`, you rewrite a few methods of one class. With an open field you would have to hunt down every place that read it.

> [!NOTE]
> `private` protects against programmers' mistakes, not against an attacker. Reflection, which we will meet towards the end of the course, can read private fields as well. An access modifier does not protect passwords.

### Private to the class, not to the object

A subtlety that surprises people: two accounts can see each other's private fields.

```java run
public class Main {
    public static void main(String[] args) {
        Account olena = new Account(300);
        Account marko = new Account(50);
        System.out.println(olena.transfer(marko, 120));
        System.out.println(olena.transfer(marko, 1000));
        System.out.println(olena.balance() + " " + marko.balance());
    }
}

class Account {
    private int balance;

    Account(int balance) {
        this.balance = balance;
    }

    boolean transfer(Account to, int amount) {
        if (amount <= 0 || amount > balance) return false;
        balance -= amount;
        to.balance += amount;       // someone else's private field!
        return true;
    }

    int balance() {
        return balance;
    }
}
```
```output
true
false
180 170
```

This is by design. The boundary runs around the *code* of the class: whoever writes `Account` knows its rules and will not break them in another instance. Without this you could write neither a transfer nor a comparison of two objects without opening the field to everyone.

## Packages: surnames for classes

Before we talk about the other access levels, we need the notion of a **package**. The standard library contains thousands of classes, your program has its own, third-party libraries have theirs. Sooner or later two classes will be given the same name. A package adds a "surname": the full name of `String` is `java.lang.String`.

A package is declared at the very beginning of the file (only comments may stand above it), and the folder must match it:

```java
// file ua/clinic/billing/Invoice.java
package ua.clinic.billing;

import java.time.LocalDate;     // one class
import java.util.*;             // all the classes of java.util

public class Invoice {
    private LocalDate issued;
}
```

To keep names from clashing across the whole world, a package starts with a domain you own, written backwards: `com.google.gson`, `org.junit`.

There is a popular myth about `import`, that it loads something or slows the program down. In fact it is purely an abbreviation for the compiler: permission to write `LocalDate` instead of `java.time.LocalDate`. Bytecode always contains full names, and there are no `import` lines in it at all. Classes from `java.lang` and from your own package are available without an import.

If asterisks bring the same name from two packages, the compiler will not guess:

```java compile-fail
import java.sql.*;
import java.util.*;

public class Main {
    public static void main(String[] args) {
        Date today = null;
    }
}
```

`reference to Date is ambiguous`: there is a class `Date` both in `java.sql` and in `java.util`. The cure is an exact import of the one you need (`import java.util.Date;` beats an asterisk) or the full name on the spot.

The names look like a tree, but the language does not see one. To it `java.util` and `java.util.concurrent` are two independent packages, and `import java.util.*` does not cover the second.

> [!WARNING]
> A file without a `package` line ends up in the *default package*. For the exercises in this course that is convenient, for real programs it is bad: a class cannot be imported from the unnamed package, so code in other packages simply will not see it.

:::quiz
A program contains `import java.util.*;`. What can you expect?
- [ ] All the classes of `java.util` will be loaded at start-up
- [ ] Classes from `java.util.concurrent` can be written in short form too
- [x] It will have no effect on execution speed
- [ ] The resulting `.class` file will be noticeably larger
! An import exists only for the compiler. The JVM loads a class when it is first needed, no matter how many imports the file has. And `java.util.concurrent` is a separate package that the asterisk does not reach.
:::

## Four access levels

Now the picture is complete. Every field, method or constructor has one of four levels:

| Modifier | Same class | Same package | Subclass in another package | Anyone |
|---|---|---|---|---|
| `private` | yes | no | no | no |
| (nothing) | yes | yes | no | no |
| `protected` | yes | yes | yes | no |
| `public` | yes | yes | yes | yes |

If you write nothing, you get **package-private** access. There is no keyword for it. Top-level classes have only two options: `public` or package-private.

Package-private access is underrated. Imagine a package `ua.clinic.billing` with a dozen classes that work closely together. Only `Invoice` is needed outside, so only `Invoice` is `public`. The rest is an internal kitchen that can be rebuilt on a Friday evening without anyone outside the package noticing.

The general rule: **start with the narrowest access** and widen it when there is a need. Opening something closed is easy. Closing something open means breaking the code of everyone who has already come to use it.

### What is tricky about protected

`protected` was conceived for subclasses, but in Java it is more lenient than it seems, and stricter at the same time. More lenient, because it also opens access to the whole package. Stricter in this way: a subclass from *another* package may access a protected member only through a reference of its own type.

This is easy to check on the method `clone()`, which the class `Object` (package `java.lang`) declares as `protected`. Any class is a subclass of `Object`, and yet:

```java compile-fail
public class Main {
    public static void main(String[] args) throws Exception {
        Object something = new Object();
        something.clone();
    }
}
```

The compiler: `clone() has protected access in Object`. `Main` is a subclass of `Object`, but the variable `something` may point to anything at all, and `Main` has no right to rummage in the insides of another family. The call `this.clone()` inside `Main` would be allowed. The point of this protection is that a subclass answers for *its own* part, not for all its relatives.

Remember, too, that `protected` is a promise. Somebody out in the world whom you do not know may write a subclass, so a protected field is no easier to change than a public one.

:::quiz
A method is declared as `void recalculate()`, with no modifier, in the class `ua.shop.Cart`. Who can call it?
- [ ] Only the class `Cart` itself
- [ ] Any class, since no restrictions are given
- [ ] Classes in `ua.shop` and subclasses of `Cart` from any package
- [x] Classes in the package `ua.shop`
! The absence of a modifier means package-private access. It is closed to subclasses from other packages; `protected` exists for them. The subpackage `ua.shop.reports` is an outsider as well: to the language it is a completely different package.
:::

## Getters and setters without fanaticism

Many textbooks reduce encapsulation to a recipe: a `private` field with a `getX()` and a `setX()` next to it. An IDE generates them at the press of a button. Let us see what such "encapsulation" has given us:

```java
class Account {
    private int balance;
    public int getBalance() { return balance; }
    public void setBalance(int balance) { this.balance = balance; }
}
```

`account.setBalance(-400)` works just as well as `account.balance = -400`. The field is formally closed, and there is no invariant. A thoughtless setter is a public field that takes longer to type.

The question should be not "what fields are there" but "what is *done* with this object". An account is topped up, withdrawn from, transferred from. None of these actions is called "set the balance". So a good account has `deposit` and `withdraw`, it has a method that shows the balance, and it has no setter.

There is nothing wrong with a reading method as such, when somebody really needs the value. (The name `getBalance()` is customary in many libraries and on Android; in newer code and in records people write simply `balance()`.) A setter can be appropriate too, if the property really may be changed freely, such as the colour of a brush. Just write them because they are needed, not out of habit.

### Tell, don't ask

A similar trap lies in wait on the side of whoever uses the object. Compare two styles:

```java
// Ask, then decide on its behalf
if (thermostat.getTemperature() < thermostat.getTarget()) {
    thermostat.setHeating(true);
}

// Say what we want
thermostat.update(currentTemperature);
```

In the first version the rule "when to heat" lives outside the thermostat. It will be copied to three places and corrected in two. The second style is called **tell, don't ask**: keep a decision next to the data it is based on. Here is a complete class that shows the outside world nothing but actions:

```java run
public class Main {
    public static void main(String[] args) {
        Thermostat t = new Thermostat(20);
        int[] readings = {18, 19, 20, 21, 20, 19, 18};
        StringBuilder log = new StringBuilder();
        for (int r : readings) {
            t.update(r);
            log.append(r).append(t.isHeating() ? "+ " : "- ");
        }
        System.out.println(log.toString().trim());
    }
}

class Thermostat {
    private static final int GAP = 1;
    private final int target;
    private boolean heating;

    Thermostat(int target) {
        if (target < 5 || target > 30) {
            throw new IllegalArgumentException("target out of range");
        }
        this.target = target;
    }

    void update(int temperature) {
        if (temperature < target - GAP) heating = true;
        if (temperature >= target) heating = false;
    }

    boolean isHeating() {
        return heating;
    }
}
```
```output
18+ 19+ 20- 21- 20- 19- 18+
```

At 19 degrees the thermostat sometimes heats and sometimes does not, depending on where we came from. That is deliberate, so that the boiler does not click every minute. Had the rule been left to outside code, it would almost certainly have missed this detail.

> [!TIP]
> A private field does not help if a method gives away the array itself or another mutable object: `return scores;` hands a stranger the key to your data. The next lesson explains how to deal with that.

:::exercise Warehouse
Write a class `Warehouse` in which the quantity of goods always stays between 0 and the capacity.

- The constructor `Warehouse(int capacity)`: the warehouse is empty at first.
- `int put(int amount)` puts goods in and returns how many units *did not fit*. It ignores a negative amount and returns 0.
- `boolean take(int amount)` takes goods out and returns `true`; if there are not that many or the number is negative, it changes nothing and returns `false`.
- `String status()` returns a string like `80 of 100`.

All the fields must be private.

@hint How much will fit: `Math.min(amount, capacity - count)`.
@hint Put the checks at the beginning of the method, before any changes to the fields.

```java starter
public class Main {
    public static void main(String[] args) {
        Warehouse w = new Warehouse(100);
        System.out.println(w.put(80));
        System.out.println(w.put(50));
        System.out.println(w.status());
        System.out.println(w.take(30));
        System.out.println(w.take(500));
        System.out.println(w.take(-5));
        System.out.println(w.put(-20));
        System.out.println(w.status());
    }
}

class Warehouse {
    // TODO: fields

    Warehouse(int capacity) {
        // TODO
    }

    int put(int amount) {
        return 0; // TODO
    }

    boolean take(int amount) {
        return false; // TODO
    }

    String status() {
        return ""; // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Warehouse w = new Warehouse(100);
        System.out.println(w.put(80));
        System.out.println(w.put(50));
        System.out.println(w.status());
        System.out.println(w.take(30));
        System.out.println(w.take(500));
        System.out.println(w.take(-5));
        System.out.println(w.put(-20));
        System.out.println(w.status());
    }
}

class Warehouse {
    private final int capacity;
    private int count;

    Warehouse(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("negative capacity");
        }
        this.capacity = capacity;
    }

    int put(int amount) {
        if (amount < 0) return 0;
        int accepted = Math.min(amount, capacity - count);
        count += accepted;
        return amount - accepted;
    }

    boolean take(int amount) {
        if (amount < 0 || amount > count) return false;
        count -= amount;
        return true;
    }

    String status() {
        return count + " of " + capacity;
    }
}
```
```output
0
30
100 of 100
true
false
false
0
70 of 100
```
:::

## Summary

- Private fields make it possible to prove an invariant: checking the methods of one class is enough.
- `private` works at class level, so objects of the same class can see each other's insides.
- A package gives a class its full name, and `import` only the right to write it in short form. Subpackages are independent.
- Access levels from the narrowest: `private`, package-private, `protected`, `public`. Start with the narrowest.
- `protected` opens access to the whole package too, and to subclasses from other packages only through a reference of their own type.
- Instead of a getter-setter pair, give the object meaningful actions.

Closed doors are no use if the data is carried out through the window. Next we talk about objects that do not change at all, and how many worries that takes away.
