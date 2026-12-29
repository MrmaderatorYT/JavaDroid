# Behaviour in enums: constant bodies and interfaces

Let us write the heart of a calculator. There are a handful of operations, each with its own symbol and its own calculation. From the previous lesson we know how to add a symbol. What about the calculation? The first thought is a `switch` again:

```java run
public class Main {
    enum Operation {
        PLUS("+"), MINUS("-"), TIMES("*");

        final String symbol;
        Operation(String symbol) { this.symbol = symbol; }

        double apply(double a, double b) {
            switch (this) {
                case PLUS: return a + b;
                case MINUS: return a - b;
                default: return 0;
            }
        }
    }

    public static void main(String[] args) {
        for (Operation op : Operation.values()) {
            System.out.println("6 " + op.symbol + " 3 = " + op.apply(6, 3));
        }
    }
}
```
```output
6 + 3 = 9.0
6 - 3 = 3.0
6 * 3 = 0.0
```

Multiplication was added to the list but forgotten in the `switch`, and `default` silently returned zero. We could write a `switch` expression without `default`, and the compiler would cover our backs. But even then a single operation is described in two places: the symbol at the top, the calculation at the bottom. The more methods an operation has, the more it is torn apart. We would like every constant to know *for itself* what to do.

## A body for each constant

After a constant you can open curly braces and write methods for that constant alone. In the enum itself, declare those methods abstract:

```java run
public class Main {
    enum Operation {
        PLUS("+") {
            @Override double apply(double a, double b) { return a + b; }
        },
        MINUS("-") {
            @Override double apply(double a, double b) { return a - b; }
        },
        TIMES("*") {
            @Override double apply(double a, double b) { return a * b; }
        },
        DIVIDE("/") {
            @Override double apply(double a, double b) { return a / b; }
        };

        final String symbol;
        Operation(String symbol) { this.symbol = symbol; }

        abstract double apply(double a, double b);
    }

    public static void main(String[] args) {
        for (Operation op : Operation.values()) {
            System.out.println("6 " + op.symbol + " 3 = " + op.apply(6, 3));
        }
    }
}
```
```output
6 + 3 = 9.0
6 - 3 = 3.0
6 * 3 = 18.0
6 / 3 = 2.0
```

This is called a **constant-specific class body**. The call `op.apply(6, 3)` is ordinary polymorphism from the chapter on inheritance: the virtual machine looks at *whose* object it is and runs that object's version of the method. The `switch` is gone, because the choice is now made by dynamic dispatch.

Best of all, it is no longer possible to forget a new operation. Let us add a constant without a body:

```java compile-fail
enum Operation {
    PLUS {
        @Override double apply(double a, double b) { return a + b; }
    },
    POWER;          // but we did not say how to compute it

    abstract double apply(double a, double b);
}
```

The compiler will answer `Operation is abstract; cannot be instantiated`: `POWER` was left with an unimplemented `apply`, so such a constant cannot be created. The abstract method has turned a verbal agreement, "do not forget about the new constant", into a rule checked by a machine.

The method does not have to be abstract. If most constants behave in the same way, provide a common implementation and override it only for the exceptions.

> [!DEEP]
> A constant with a body is an instance of an *anonymous subclass* of the enum. The compiler will create the files `Main$Operation$1.class`, `Main$Operation$2.class` and so on. That is why `Operation.PLUS.getClass()` returns not `Operation` but this nameless class! If you need the type of the enum itself, call `getDeclaringClass()`. This is the only case in which an enum has subclasses; the language does not let you declare them yourself.

## Shorter: a lambda as a parameter

Four bodies with `@Override` look rather heavy for four short formulas. If the behaviour fits into one expression, it can be passed to the constructor like an ordinary value:

```java run
import java.util.function.DoubleBinaryOperator;

public class Main {
    enum Operation {
        PLUS("+", (a, b) -> a + b),
        MINUS("-", (a, b) -> a - b),
        TIMES("*", (a, b) -> a * b),
        DIVIDE("/", (a, b) -> a / b),
        MAX("max", Math::max);

        private final String symbol;
        private final DoubleBinaryOperator formula;

        Operation(String symbol, DoubleBinaryOperator formula) {
            this.symbol = symbol;
            this.formula = formula;
        }

        double apply(double a, double b) {
            return formula.applyAsDouble(a, b);
        }

        @Override
        public String toString() { return symbol; }
    }

    public static void main(String[] args) {
        System.out.println(Operation.TIMES.apply(6, 7));
        System.out.println(Operation.MAX + " " + Operation.MAX.apply(6, 7));
    }
}
```
```output
42.0
max 7.0
```

`DoubleBinaryOperator` is a ready-made interface from the standard library with one method: two `double`s in, one out. The lambda `(a, b) -> a + b` becomes its implementation, and `Math::max` is a reference to an existing method. The chapter on lambdas is still ahead; for now it is enough to see them as "a piece of behaviour that can be put into a field".

How do you choose between the two ways?

| | Constant body | Lambda in a field |
|---|---|---|
| A short expression | cumbersome | ideal |
| Several different methods | natural | one field for each |
| A long algorithm | good | hard to read |
| Access to the constant's own fields | yes | no |

The last row matters: the lambda is created *before* the object, while it is still a constructor argument, so `this` is not available there.

:::quiz
Why does the compiler require a body for every constant in an enum with an abstract method, even though the enum itself is not marked `abstract`?
- [ ] Because all the methods of an enum must be overridden
- [x] A constant is a finished object, and an object cannot have a method without an implementation
- [ ] Because otherwise a `switch` over this enum would not be exhaustive
- [ ] The compiler does not require it, the error appears when the method is called
! The constant objects are created straight away, during class initialisation. A constant without a body would be an instance of the enum itself, in which `apply` is not implemented, and you cannot create instances of an abstract class.
:::

## An enum implements an interface

An enum cannot extend anything: it already has a parent, `java.lang.Enum`. But it can implement as many interfaces as you like. Why you would want that is best seen in an example of extension.

Suppose you publish a calculator as a library. Users want to add operations of their own, but it is impossible to add a constant to somebody else's enum. The solution: let all the code depend not on the enum but on an interface.

```java run
public class Main {
    interface Operation {
        double apply(double a, double b);
        String symbol();
    }

    enum BasicOperation implements Operation {
        PLUS("+") {
            public double apply(double a, double b) { return a + b; }
        },
        MINUS("-") {
            public double apply(double a, double b) { return a - b; }
        };

        private final String symbol;
        BasicOperation(String symbol) { this.symbol = symbol; }
        public String symbol() { return symbol; }
    }

    // someone else's code, unknown to the library's authors
    enum ScienceOperation implements Operation {
        POWER {
            public double apply(double a, double b) { return Math.pow(a, b); }
            public String symbol() { return "^"; }
        },
        REMAINDER {
            public double apply(double a, double b) { return a % b; }
            public String symbol() { return "%"; }
        }
    }

    static void show(Operation[] operations, double a, double b) {
        for (Operation op : operations) {
            System.out.println(a + " " + op.symbol() + " " + b
                    + " = " + op.apply(a, b));
        }
    }

    public static void main(String[] args) {
        show(BasicOperation.values(), 2, 5);
        show(ScienceOperation.values(), 2, 5);
    }
}
```
```output
2.0 + 5.0 = 7.0
2.0 - 5.0 = -3.0
2.0 ^ 5.0 = 32.0
2.0 % 5.0 = 2.0
```

The method `show` knows neither of the two enums. Each enum remains a closed list, while the set of all operations is open. Some parts of the standard library are arranged this way too: `StandardOpenOption` implements the `OpenOption` interface, and the methods for working with files accept the interface.

Note the trade-off: with the type `Operation` you lose the exhaustive `switch` and the convenient `valueOf`. Do not create an interface just in case, only when extension is really needed.

## Strategy: when groups share behaviour

Sometimes it is more complicated: there are many constants but few kinds of behaviour. Take a shop with made-up rules: books are sold without tax, food with a small one, everything else with the usual one, and very expensive luxuries with double tax. There may be twenty categories of goods, and there are four rules.

A body for each category would mean twenty bodies, most of them identical. A common default implementation is dangerous: add a category, forget to override, and it will silently get the usual tax. It is better to make the author of each constant *choose* a rule. To do that, the rules themselves become an enum:

```java run
public class Main {
    enum TaxRule {
        FREE {
            long tax(long kopecks) { return 0; }
        },
        REDUCED {
            long tax(long kopecks) { return kopecks * 5 / 100; }
        },
        STANDARD {
            long tax(long kopecks) { return kopecks * 20 / 100; }
        },
        LUXURY {
            long tax(long kopecks) {
                long base = STANDARD.tax(kopecks);
                return kopecks > 1_000_000 ? base * 2 : base;
            }
        };

        abstract long tax(long kopecks);
    }

    enum Category {
        BOOK(TaxRule.FREE),
        BREAD(TaxRule.REDUCED),
        MILK(TaxRule.REDUCED),
        PHONE(TaxRule.STANDARD),
        YACHT(TaxRule.LUXURY);

        private final TaxRule rule;
        Category(TaxRule rule) { this.rule = rule; }

        long priceWithTax(long kopecks) {
            return kopecks + rule.tax(kopecks);
        }
    }

    public static void main(String[] args) {
        System.out.println(Category.BOOK.priceWithTax(30_000));
        System.out.println(Category.MILK.priceWithTax(6_000));
        System.out.println(Category.PHONE.priceWithTax(500_000));
        System.out.println(Category.YACHT.priceWithTax(5_000_000));
    }
}
```
```output
30000
6300
600000
7000000
```

The amounts here are in kopecks: a phone priced at 5000 UAH costs 6000 UAH with tax. This is the **strategy** pattern: the part of the algorithm that varies is moved into a separate object, which is passed as a parameter. A new category will not compile without a rule, a new rule does not touch the categories, and each formula is written once.

> [!WARNING]
> Do not move into an enum anything that changes without a new release of the program. Real tax rates are set by law and have effective dates. Numbers that somebody other than a programmer may change should live in the settings or in a database; at most, an enum is the right place for the *method* of calculation.

## When a switch is better after all

After all this it may seem that a `switch` over an enum is always bad. It is not. Behaviour is worth putting into an enum if it belongs to the very essence of the constant: how an operation computes, what a rank is called. What colour to paint a status on the screen, however, is the screen's business, and an enum from the business logic should know nothing about colours. An exhaustive `switch` in the user interface code is a better fit here. A `switch` is also the only way when the enum is not yours.

:::quiz
A game has `enum Terrain { GRASS, SWAMP, ROAD }`. Where should the speed of movement over the terrain go, and where the choice of footstep sound in the audio module?
- [ ] Both into abstract methods of `Terrain`
- [ ] Both into a `switch` wherever they are needed
- [x] The speed into a field of `Terrain`, the sound into a `switch` in the audio module
- [ ] The speed into a `switch`, the sound into a field of `Terrain`
! Speed is a rule of the game and a property of the terrain. Sound is a detail of one particular module. If `Terrain` referred to sound files, you could not test or run the game without sound, and every new module would add its own fields to the enum.
:::

:::exercise A reverse Polish notation calculator
In reverse Polish notation the sign comes *after* the numbers: `3 4 +` is 7, and `3 4 + 2 *` is 14. It is evaluated with a stack: a number is put on top, and an operation takes the two top numbers and puts back the result.

Complete the enum `Op` with the operations `+`, `-`, `*`, `/` (integer ones, of type `long`) and the method `find`, which returns the operation for a symbol, or `null`. The code that manages the stack is ready. `10 4 -` should give 6, not −6: the top number is the second operand.

@hint The field `formula` can have the type `LongBinaryOperator` from the package `java.util.function`; its method is `applyAsLong`.
@hint Write the constants as `PLUS("+", (a, b) -> a + b)`.
@hint `find` is a static method with a loop over `values()` and `symbol.equals(text)`.

```java starter
public class Main {
    enum Op {
        PLUS("+");      // TODO: the other operations

        private final String symbol;
        Op(String symbol) { this.symbol = symbol; }

        long apply(long a, long b) {
            return 0;       // TODO
        }

        static Op find(String text) {
            return null;    // TODO
        }
    }

    static long evaluate(String expression) {
        String[] tokens = expression.split(" ");
        long[] stack = new long[tokens.length];
        int size = 0;
        for (String token : tokens) {
            Op op = Op.find(token);
            if (op == null) {
                try {
                    stack[size++] = Long.parseLong(token);
                } catch (NumberFormatException e) {
                    return -1;      // neither a number nor an operation
                }
            } else {
                long b = stack[--size];
                long a = stack[--size];
                stack[size++] = op.apply(a, b);
            }
        }
        return stack[0];
    }

    public static void main(String[] args) {
        System.out.println(evaluate("3 4 + 2 *"));
        System.out.println(evaluate("10 4 -"));
        System.out.println(evaluate("100 7 / 2 3 * -"));
    }
}
```
```java solution
import java.util.function.LongBinaryOperator;

public class Main {
    enum Op {
        PLUS("+", (a, b) -> a + b),
        MINUS("-", (a, b) -> a - b),
        TIMES("*", (a, b) -> a * b),
        DIVIDE("/", (a, b) -> a / b);

        private final String symbol;
        private final LongBinaryOperator formula;

        Op(String symbol, LongBinaryOperator formula) {
            this.symbol = symbol;
            this.formula = formula;
        }

        long apply(long a, long b) {
            return formula.applyAsLong(a, b);
        }

        static Op find(String text) {
            for (Op op : values()) {
                if (op.symbol.equals(text)) return op;
            }
            return null;
        }
    }

    static long evaluate(String expression) {
        String[] tokens = expression.split(" ");
        long[] stack = new long[tokens.length];
        int size = 0;
        for (String token : tokens) {
            Op op = Op.find(token);
            if (op == null) {
                try {
                    stack[size++] = Long.parseLong(token);
                } catch (NumberFormatException e) {
                    return -1;      // neither a number nor an operation
                }
            } else {
                long b = stack[--size];
                long a = stack[--size];
                stack[size++] = op.apply(a, b);
            }
        }
        return stack[0];
    }

    public static void main(String[] args) {
        System.out.println(evaluate("3 4 + 2 *"));
        System.out.println(evaluate("10 4 -"));
        System.out.println(evaluate("100 7 / 2 3 * -"));
    }
}
```
```output
14
6
8
```
:::

## Summary

- Each constant can have a body of its own with overridden methods. An abstract method in an enum guarantees that a new constant will not be forgotten.
- Short behaviour is convenient to pass to the constructor as a lambda and keep in a field.
- An enum cannot be extended, but it implements interfaces. Through an interface, a closed enum can be complemented by a second one.
- When there are fewer groups of behaviour than constants, move the behaviour into a separate strategy enum.
- Put the properties of the constant itself into the enum, and leave the details of an individual module in a `switch`.

The constants now have data and character. It is time to look under the bonnet: what the compiler turns an enum into, and why special, remarkably fast collections exist for them.
