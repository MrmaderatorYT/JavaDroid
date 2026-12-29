# Project: an expression tree with sealed and records

If you give a computer the string `x^3 + 2 * x + 5`, it will see fifteen characters, because it counts the spaces too. A person sees something else: a sum that contains a power, a product and a number. A person sees the *structure*, and can therefore not only evaluate the expression but also simplify it or take its derivative.

In the chapter on methods we wrote a calculator that evaluated an expression while reading it and forgot it at once. Today we will keep the structure in memory and then write four operations for it: evaluation, printing, the derivative and simplification. Each will fit on a single screen. This is how all compilers, mathematical packages and database query engines work.

## "Or" and "and": what types are made of

First let us describe in words what an expression is. An expression is:

- a number, **or**
- a variable, **or**
- a sum: a left expression **and** a right expression, **or**
- a product: a left expression **and** a right expression, **or**
- a power: a base expression **and** an exponent.

There are only two conjunctions in this description, and Java has a tool for each. "And" is a **record**: it holds all its components together. "Or" is a `sealed` **interface**: the value is exactly one of the listed options.

```java
sealed interface Expr permits Num, Var, Add, Mul, Pow {}
record Num(long value) implements Expr {}
record Var(String name) implements Expr {}
record Add(Expr left, Expr right) implements Expr {}
record Mul(Expr left, Expr right) implements Expr {}
record Pow(Expr base, int exponent) implements Expr {}
```

Theorists call these **algebraic data types** (ADTs). The name sounds fearsome, but the idea is school arithmetic: you count how many values a type has. A record of two `boolean`s has 2 × 2 = 4 possible values, which is why records are called a *product* of types. A `sealed` type whose options have 4 and 3 values will have 4 + 3 = 7, so it is a *sum* of types.

> [!NOTE]
> Remember the order with four flags: that is a product, 16 values, most of them meaningless. An enum is a sum of five ones, exactly 5. A well-chosen type has as many values as there are *meaningful* situations. Then a wrong situation cannot even be written down.

The definition is recursive: an `Add` contains an `Expr`, which may be another `Add`. Thanks to that, an expression becomes a tree:

```text
x^3 + 2 * x + 5

              Add
             /   \
          Add     Num 5
         /   \
     Pow       Mul
    /  \      /   \
Var x   3  Num 2  Var x
```

There are no parentheses in the tree, and no precedence either. Those are needed only in text, to restore the structure unambiguously. In the tree it is already there.

## Step 1. Evaluation

Recursive data asks for a recursive function. To evaluate a sum, we evaluate the left part and the right part and add them up. One branch for each "or":

```java run
import java.util.Map;

public class Main {
    sealed interface Expr permits Num, Var, Add, Mul, Pow {}
    record Num(long value) implements Expr {}
    record Var(String name) implements Expr {}
    record Add(Expr left, Expr right) implements Expr {}
    record Mul(Expr left, Expr right) implements Expr {}
    record Pow(Expr base, int exponent) implements Expr {}

    static long eval(Expr expr, Map<String, Long> values) {
        return switch (expr) {
            case Num(long value) -> value;
            case Var(String name) -> {
                Long value = values.get(name);
                if (value == null) {
                    throw new IllegalArgumentException("unknown " + name);
                }
                yield value;
            }
            case Add(Expr a, Expr b) -> eval(a, values) + eval(b, values);
            case Mul(Expr a, Expr b) -> eval(a, values) * eval(b, values);
            case Pow(Expr base, int n) -> {
                long factor = eval(base, values);
                long result = 1;
                for (int i = 0; i < n; i++) result *= factor;
                yield result;
            }
        };
    }

    public static void main(String[] args) {
        Expr x = new Var("x");
        Expr f = new Add(
                new Add(new Pow(x, 3), new Mul(new Num(2), x)),
                new Num(5));

        System.out.println(eval(f, Map.of("x", 2L)));
        System.out.println(eval(f, Map.of("x", 10L)));
        System.out.println(new Mul(new Num(2), x));
    }
}
```
```output
17
1025
Mul[left=Num[value=2], right=Var[name=x]]
```

Let us check on paper: 2³ + 2 · 2 + 5 = 17. It matches. The code repeats the verbal description of an expression almost word for word. And `Map.of("x", 2L)` says what the variable is equal to; the letter `L` is needed because the dictionary holds `Long`, not `Integer`.

## Step 2. Printing

The standard `toString` of records is honest, but unbearable for a human being. Let us print the expression in the usual way. The naive attempt, `show(a) + " * " + show(b)`, will spoil the meaning: the tree "(x + 1) multiplied by 2" will turn into `x + 1 * 2`.

Parentheses are needed when a child is "weaker" than its parent. Let us give each node a strength: 1 for a sum, 2 for a product, 3 for a power, 4 for numbers and variables. The method also receives the lowest strength tolerated by the place where we stand:

```java run
public class Main {
    sealed interface Expr permits Num, Var, Add, Mul, Pow {}
    record Num(long value) implements Expr {}
    record Var(String name) implements Expr {}
    record Add(Expr left, Expr right) implements Expr {}
    record Mul(Expr left, Expr right) implements Expr {}
    record Pow(Expr base, int exponent) implements Expr {}

    static int strength(Expr expr) {
        return switch (expr) {
            case Num(long value) when value < 0 -> 0;
            case Num n -> 4;
            case Var v -> 4;
            case Add a -> 1;
            case Mul m -> 2;
            case Pow p -> 3;
        };
    }

    static String show(Expr expr) { return show(expr, 0); }

    static String show(Expr expr, int needed) {
        String text = switch (expr) {
            case Num(long value) -> Long.toString(value);
            case Var(String name) -> name;
            case Add(Expr a, Expr b) -> show(a, 1) + " + " + show(b, 1);
            case Mul(Expr a, Expr b) -> show(a, 2) + " * " + show(b, 2);
            case Pow(Expr base, int n) -> show(base, 4) + "^" + n;
        };
        return strength(expr) < needed ? "(" + text + ")" : text;
    }

    public static void main(String[] args) {
        Expr x = new Var("x");
        Expr sum = new Add(x, new Num(1));

        System.out.println(show(new Add(new Mul(new Num(2), x), sum)));
        System.out.println(show(new Mul(sum, new Num(2))));
        System.out.println(show(new Pow(sum, 2)));
        System.out.println(show(new Pow(new Num(-3), 2)));
    }
}
```
```output
2 * x + x + 1
(x + 1) * 2
(x + 1)^2
(-3)^2
```

Parentheses appeared exactly where the meaning would change without them. Negative numbers were deliberately given zero strength: by the rules taught at school `-3^2` equals −9, whereas in our tree it is −3 itself that is raised to the power.

Notice that we did not touch the `Expr` types. A new operation is a new method on the side.

:::quiz
What happens to the methods `eval`, `strength` and `show` if you add a new record `Sub` (a difference) to `permits`?
- [ ] They will work, and return zero or an empty string for `Sub`
- [x] None of the three will compile until it gets a branch for `Sub`
- [ ] Only the first one, which has a branch for `Add`, will not compile
- [ ] They will compile, but throw a `MatchException` for `Sub`
! None of the methods has a `default`, so each `switch` will stop being exhaustive. The compiler will give you a full list of the places to be completed. A `MatchException` is possible only when somebody forgot to recompile the code with the `switch`.
:::

## Step 3. The derivative

A derivative shows how fast a function changes. If you have not studied it yet, or have forgotten it, do not worry: for us it is simply a set of rules for rewriting a tree. A prime means "the derivative of":

```text
number'     = 0
x'          = 1           any other variable' = 0
(a + b)'    = a' + b'
(a * b)'    = a' * b + a * b'
(a^n)'      = n * a^(n-1) * a'
```

Let us translate them into Java, line for line:

```java
static Expr derive(Expr expr, String by) {
    return switch (expr) {
        case Num n -> new Num(0);
        case Var(String name) -> new Num(name.equals(by) ? 1 : 0);
        case Add(Expr a, Expr b) ->
                new Add(derive(a, by), derive(b, by));
        case Mul(Expr a, Expr b) -> new Add(
                new Mul(derive(a, by), b),
                new Mul(a, derive(b, by)));
        case Pow(Expr base, int n) -> new Mul(
                new Mul(new Num(n), new Pow(base, n - 1)),
                derive(base, by));
    };
}
```

Five mathematical rules, five branches. The input tree does not change: records are immutable, so we build a new one, and the untouched pieces, such as `b` in the product rule, are simply shared by both trees. Here immutability saves memory rather than wasting it.

There is one snag: the result will be correct but ugly. For `x^3 + 2 * x + 5` we get `3 * x^2 * 1 + 0 * x + 2 * 1 + 0`.

## Step 4. Simplification

Let us clear away the obvious: adding zero, multiplying by zero and one, operations on two numbers. First we simplify the children, then we look at the *pair* of results. To match two values at once, we wrap them in a small record:

```java
static Expr add(Expr left, Expr right) {
    record Both(Expr a, Expr b) {}
    return switch (new Both(left, right)) {
        case Both(Num(long x), Num(long y)) -> new Num(x + y);
        case Both(Num(long x), Expr b) when x == 0 -> b;
        case Both(Expr a, Num(long y)) when y == 0 -> a;
        case Both(Expr a, Expr b) -> new Add(a, b);
    };
}
```

Read the branches aloud: "two numbers: add them; zero and something: the something; something and zero: the something; otherwise leave the sum". These are the very rules you would write on a blackboard. The product needs the same kind of pair, so in the full program the record `Both` stands outside the methods. Let us put it all together:

```java run
public class Main {
    sealed interface Expr permits Num, Var, Add, Mul, Pow {}
    record Num(long value) implements Expr {}
    record Var(String name) implements Expr {}
    record Add(Expr left, Expr right) implements Expr {}
    record Mul(Expr left, Expr right) implements Expr {}
    record Pow(Expr base, int exponent) implements Expr {}

    record Both(Expr a, Expr b) {}

    static Expr derive(Expr expr, String by) {
        return switch (expr) {
            case Num n -> new Num(0);
            case Var(String name) -> new Num(name.equals(by) ? 1 : 0);
            case Add(Expr a, Expr b) ->
                    new Add(derive(a, by), derive(b, by));
            case Mul(Expr a, Expr b) -> new Add(
                    new Mul(derive(a, by), b),
                    new Mul(a, derive(b, by)));
            case Pow(Expr base, int n) -> new Mul(
                    new Mul(new Num(n), new Pow(base, n - 1)),
                    derive(base, by));
        };
    }

    static Expr simplify(Expr expr) {
        return switch (expr) {
            case Num n -> n;
            case Var v -> v;
            case Add(Expr a, Expr b) -> add(simplify(a), simplify(b));
            case Mul(Expr a, Expr b) -> mul(simplify(a), simplify(b));
            case Pow(Expr base, int n) when n == 0 -> new Num(1);
            case Pow(Expr base, int n) when n == 1 -> simplify(base);
            case Pow(Expr base, int n) -> new Pow(simplify(base), n);
        };
    }

    static Expr add(Expr left, Expr right) {
        return switch (new Both(left, right)) {
            case Both(Num(long x), Num(long y)) -> new Num(x + y);
            case Both(Num(long x), Expr b) when x == 0 -> b;
            case Both(Expr a, Num(long y)) when y == 0 -> a;
            case Both(Expr a, Expr b) -> new Add(a, b);
        };
    }

    static Expr mul(Expr left, Expr right) {
        return switch (new Both(left, right)) {
            case Both(Num(long x), Num(long y)) -> new Num(x * y);
            case Both(Num(long x), Expr b) when x == 0 -> new Num(0);
            case Both(Num(long x), Expr b) when x == 1 -> b;
            case Both(Num(long x), Mul(Num(long y), Expr b)) ->
                    mul(new Num(x * y), b);          // 2 * (3 * b)
            case Both(Expr a, Num y) -> mul(y, a);   // number goes first
            case Both(Expr a, Expr b) -> new Mul(a, b);
        };
    }

    static int strength(Expr expr) {
        return switch (expr) {
            case Num(long value) when value < 0 -> 0;
            case Num n -> 4;
            case Var v -> 4;
            case Add a -> 1;
            case Mul m -> 2;
            case Pow p -> 3;
        };
    }

    static String show(Expr expr) { return show(expr, 0); }

    static String show(Expr expr, int needed) {
        String text = switch (expr) {
            case Num(long value) -> Long.toString(value);
            case Var(String name) -> name;
            case Add(Expr a, Expr b) -> show(a, 1) + " + " + show(b, 1);
            case Mul(Expr a, Expr b) -> show(a, 2) + " * " + show(b, 2);
            case Pow(Expr base, int n) -> show(base, 4) + "^" + n;
        };
        return strength(expr) < needed ? "(" + text + ")" : text;
    }

    public static void main(String[] args) {
        Expr x = new Var("x");
        Expr f = new Add(
                new Add(new Pow(x, 3), new Mul(new Num(2), x)),
                new Num(5));
        Expr raw = derive(f, "x");

        System.out.println("f   = " + show(f));
        System.out.println("f'  = " + show(raw));
        System.out.println("f'  = " + show(simplify(raw)));
        System.out.println("f'' = "
                + show(simplify(derive(simplify(raw), "x"))));

        Expr g = new Pow(new Add(new Mul(new Num(2), x), new Num(1)), 2);
        System.out.println("g   = " + show(g));
        System.out.println("g'  = " + show(simplify(derive(g, "x"))));
    }
}
```
```output
f   = x^3 + 2 * x + 5
f'  = 3 * x^2 * 1 + 0 * x + 2 * 1 + 0
f'  = 3 * x^2 + 2
f'' = 6 * x
g   = (2 * x + 1)^2
g'  = 4 * (2 * x + 1)
```

A little over a hundred lines, and we have a small computer algebra system. Look at the branch `Both(Num(long x), Mul(Num(long y), Expr b))`: the pattern reaches three levels deep and recognises `2 * (3 * b)`. With `instanceof` and casts it would take some ten lines, and it would be easy to make a mistake in them.

> [!TIP]
> The strength of this approach is that you can add simplification rules one at a time without fear of breaking the rest. Try teaching `add` to turn `a + a` into `2 * a`: records already know `equals`, so the guard `when a.equals(b)` is enough.

## Two ways to divide up a program

Why not do everything in an object-oriented way, with an `eval()` method in each class and a `show()` in each class? You can. Imagine a table whose rows are types and whose columns are operations:

| | `eval` | `show` | `derive` |
|---|---|---|---|
| `Num` | … | … | … |
| `Add` | … | … | … |
| `Mul` | … | … | … |

Code has to be written for every cell; the only question is how to distribute the cells among files. Polymorphism cuts the table into *rows*: the class `Add` knows everything about itself. Patterns cut it into *columns*: the method `eval` knows everything about evaluation.

| What changes | Methods in classes | `sealed` + `switch` |
|---|---|---|
| A new type | one new class | a branch in every `switch` |
| A new operation | a method in every class | one new method |

This old observation is called the **expression problem**. Choose according to what will change more often. Plugins, shapes in an editor, devices: there are more and more types while the operations are stable, so go for polymorphism. Expressions, protocol messages, order states: the set of options is stable while there are more and more actions, so go for `sealed`.

:::quiz
You are writing an editor to which third-party developers will add their own drawing tools. Every tool can do the same things: react to a touch and draw an icon. What should you choose?
- [ ] A `sealed interface Tool` with an exhaustive `switch`, because it is more modern
- [x] An ordinary interface `Tool` with methods that every tool implements
- [ ] An `enum Tool`, with a constant per tool
- [ ] A record `Tool` with a string field `kind`
! The list of types is open and is extended by other people, while the operations are few and stable. `sealed` and enums close the list on purpose, so a third-party developer could not add anything. A string field would take us back to the days without type checking.
:::

## The same technique: Result

Algebraic types are useful for more than trees. A method that may not succeed often returns `null` or −1, and that is easy to forget. Let us describe the result honestly: it is either a success with a value, **or** a failure with an explanation.

```java run
public class Main {
    sealed interface Result<T> permits Ok, Err {}
    record Ok<T>(T value) implements Result<T> {}
    record Err<T>(String message) implements Result<T> {}

    static Result<Integer> parseAge(String text) {
        if (!text.matches("\\d{1,9}")) {
            return new Err<>("'" + text + "' is not a number");
        }
        int age = Integer.parseInt(text);
        return age <= 150 ? new Ok<>(age)
                : new Err<>("nobody is " + age + " years old");
    }

    static String report(String text) {
        return switch (parseAge(text)) {
            case Ok(Integer age) when age >= 18 -> "entry allowed";
            case Ok(Integer age) -> (18 - age) + " years to go";
            case Err(String message) -> "error: " + message;
        };
    }

    public static void main(String[] args) {
        System.out.println(report("30"));
        System.out.println(report("15"));
        System.out.println(report("forty"));
        System.out.println(report("400"));
    }
}
```
```output
entry allowed
3 years to go
error: 'forty' is not a number
error: nobody is 400 years old
```

It is impossible to get at the age without considering the `Err` case: the common type simply has no value in it. The compiler makes you think about failure. The standard library has a similar type, `Optional`, only it does not explain the reason. The main mechanism for errors in Java, however, is still exceptions, and we will discuss when to choose them and when to choose `Result` in the chapter devoted to them.

> [!DEEP]
> These ideas came from functional languages, above all ML and Haskell, where sum types and pattern matching have been in service for decades. In Rust they are a foundation of the language: its `enum` is exactly `sealed` with records, and `Result` is part of the standard library. Java assembled this set gradually: records in version 16, `sealed` in 17, patterns in `switch` and record patterns in 21.

:::exercise Logical formulas and De Morgan's laws
A formula is a `Var(String name)`, a `Not(Formula inner)`, an `And(Formula a, Formula b)` or an `Or(Formula a, Formula b)`. Complete the method `push`, which pushes negation down to the variables themselves:

- `!!a` becomes `a`;
- `!(a & b)` becomes `!a | !b`;
- `!(a | b)` becomes `!a & !b`;
- all other nodes stay as they are, but their parts have to be processed as well.

The result itself must be fully processed: after `!!` or `!(a & b)`, keep pushing. The method `show` is ready; it puts parentheses around every `&` and `|`.

@hint Nested patterns recognise the shape you need at once: `case Not(And(Formula a, Formula b)) -> ...`.
@hint The right-hand side for "and": `new Or(push(new Not(a)), push(new Not(b)))`.
@hint The branch `case Not(Var v)` changes nothing. Together with `Not(Not)`, `Not(And)` and `Not(Or)` it makes the handling of `Not` exhaustive.

```java starter
public class Main {
    sealed interface Formula permits Var, Not, And, Or {}
    record Var(String name) implements Formula {}
    record Not(Formula inner) implements Formula {}
    record And(Formula a, Formula b) implements Formula {}
    record Or(Formula a, Formula b) implements Formula {}

    static Formula push(Formula formula) {
        return switch (formula) {
            case Var v -> v;
            case Not n -> n;                             // TODO
            case And(Formula a, Formula b) -> new And(push(a), push(b));
            case Or(Formula a, Formula b) -> new Or(push(a), push(b));
        };
    }

    static String show(Formula formula) {
        return switch (formula) {
            case Var(String name) -> name;
            case Not(Formula inner) -> "!" + show(inner);
            case And(Formula a, Formula b) ->
                    "(" + show(a) + " & " + show(b) + ")";
            case Or(Formula a, Formula b) ->
                    "(" + show(a) + " | " + show(b) + ")";
        };
    }

    public static void main(String[] args) {
        Formula rain = new Var("rain");
        Formula wind = new Var("wind");
        Formula snow = new Var("snow");
        Formula[] samples = {
            new Not(new Not(rain)),
            new Not(new And(rain, wind)),
            new Not(new Or(new Not(rain), new And(wind, snow))),
            new Not(new Not(new Not(new Or(rain, wind))))
        };
        for (Formula sample : samples) {
            System.out.println(show(sample) + " = " + show(push(sample)));
        }
    }
}
```
```java solution
public class Main {
    sealed interface Formula permits Var, Not, And, Or {}
    record Var(String name) implements Formula {}
    record Not(Formula inner) implements Formula {}
    record And(Formula a, Formula b) implements Formula {}
    record Or(Formula a, Formula b) implements Formula {}

    static Formula push(Formula formula) {
        return switch (formula) {
            case Var v -> v;
            case Not(Var v) -> formula;
            case Not(Not(Formula a)) -> push(a);
            case Not(And(Formula a, Formula b)) ->
                    new Or(push(new Not(a)), push(new Not(b)));
            case Not(Or(Formula a, Formula b)) ->
                    new And(push(new Not(a)), push(new Not(b)));
            case And(Formula a, Formula b) -> new And(push(a), push(b));
            case Or(Formula a, Formula b) -> new Or(push(a), push(b));
        };
    }

    static String show(Formula formula) {
        return switch (formula) {
            case Var(String name) -> name;
            case Not(Formula inner) -> "!" + show(inner);
            case And(Formula a, Formula b) ->
                    "(" + show(a) + " & " + show(b) + ")";
            case Or(Formula a, Formula b) ->
                    "(" + show(a) + " | " + show(b) + ")";
        };
    }

    public static void main(String[] args) {
        Formula rain = new Var("rain");
        Formula wind = new Var("wind");
        Formula snow = new Var("snow");
        Formula[] samples = {
            new Not(new Not(rain)),
            new Not(new And(rain, wind)),
            new Not(new Or(new Not(rain), new And(wind, snow))),
            new Not(new Not(new Not(new Or(rain, wind))))
        };
        for (Formula sample : samples) {
            System.out.println(show(sample) + " = " + show(push(sample)));
        }
    }
}
```
```output
!!rain = rain
!(rain & wind) = (!rain | !wind)
!(!rain | (wind & snow)) = (rain & (!wind | !snow))
!!!(rain | wind) = (!rain & !wind)
```
:::

## Summary

- Records give you "and" (a product of types), `sealed` gives you "or" (a sum of types). Together they are algebraic data types.
- A recursive description of data suggests recursive code: one branch for each option.
- Immutable trees can safely share common parts; a transformation builds a new tree without spoiling the old one.
- The expression problem: polymorphism makes new types easy, `sealed` with `switch` makes new operations easy. Look at what will change more often.
- `Result<T>` makes a possible failure part of the type, one that cannot be ignored.

The last example featured the angle brackets of `Result<T>`, and we took them on trust. The next chapter is devoted to them entirely: where generics came from, what troubles they save you from and what wonders they hide inside.
