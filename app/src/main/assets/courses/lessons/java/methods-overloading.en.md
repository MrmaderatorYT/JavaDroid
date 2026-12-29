# Overloading and varargs

A list holds the numbers 5, 6, 7. Let us remove from it the number 1, which is not there, and the number 5, which is:

```java run
List<Integer> numbers = new ArrayList<>(Arrays.asList(5, 6, 7));
numbers.remove(1);
System.out.println(numbers);

numbers.remove(Integer.valueOf(5));
System.out.println(numbers);
```
```output
[5, 7]
[7]
```

The first call should have done nothing, and instead it threw out the six. The point is that a list has **two** `remove` methods: `remove(int index)` deletes an element by its position, and `remove(Object o)` by its value. For the argument `1` the compiler chose the first, although we had the second in mind.

Several methods with the same name and different parameters are called **overloaded**. It is convenient: `println` prints numbers, strings and characters, and we do not have to remember `printlnInt` and `printlnString`. But the price of the convenience is that the compiler makes the choice. Let us learn to predict its decisions.

## When overloading is allowed

The methods must differ in **signature**: in the number of parameters, their types or the order of the types. A different result type or different parameter names are not enough, as we have already seen.

```java run
public class Main {
    static String area(double side) {
        return "square " + side * side;
    }

    static String area(double width, double height) {
        return "rectangle " + width * height;
    }

    static String area(String name) {
        return "square " + name;
    }

    public static void main(String[] args) {
        System.out.println(area(3));
        System.out.println(area(3, 4));
        System.out.println(area("Rynok"));
    }
}
```
```output
square 9.0
rectangle 12.0
square Rynok
```

The third method compiled, but it is poor style: a geometric square and a city square have nothing in common except the word. Overload methods that do **the same thing** with different data. If the jobs are different, give them different names.

## Three rounds of searching

The first call, `area(3)`, passed an `int` to a `double` parameter, and the compiler agreed. It can adapt types, but it does so in a strict order. The language specification describes three phases; the compiler moves on to the next only if **nothing was found** in the previous one:

1. An exact match or **widening**: `int` to `long`, `int` to `double`, `String` to `Object`.
2. The same plus **boxing** or unboxing: `int` to `Integer`, and then, if necessary, to `Object`.
3. The same plus methods with a **variable number of arguments** (varargs), which we will come to shortly.

Let us see all three with one method, gradually taking away the better candidates:

```java run
public class Main {
    static void a(long x)    { System.out.println("long"); }
    static void a(Integer x) { System.out.println("Integer"); }
    static void a(Object x)  { System.out.println("Object"); }
    static void a(int... x)  { System.out.println("int..."); }

    static void b(Object x)  { System.out.println("Object"); }
    static void b(int... x)  { System.out.println("int..."); }

    static void c(int x)     { System.out.println("int"); }
    static void c(double x)  { System.out.println("double"); }

    public static void main(String[] args) {
        a(1);
        a(1, 2);
        b(1);
        c('A');
        c(5L);
    }
}
```
```output
long
int...
Object
int
double
```

Line by line:

- `a(1)`: the argument is of type `int`, and there is no exact match. The first round allows widening it to `long`, and the search is over. `Integer` looks closer, but it belongs to the second round, and its turn never came.
- `a(1, 2)`: nobody has two parameters except varargs.
- `b(1)`: nothing is found in the first round; in the second `1` is boxed into an `Integer`, which is an `Object`.
- `c('A')`: a `char` can be widened both to `int` and to `double`. Of two suitable methods the **most specific** is chosen, the one whose parameter can itself be widened to the other's: an `int` becomes a `double`, not the reverse.
- `c(5L)`: a `long` cannot be silently narrowed to an `int`, so `double` remains.

Why this order? It is historical and very well thought out. Boxing and varargs appeared only in Java 5. If the new rules had competed with the old ones on equal terms, code written in the preceding years would have started calling different methods after an upgrade. So the old conversions always have priority.

Now the riddle of the list is clear as well. `remove(int)` fits in the first round without any conversions, while `remove(Object)` needs boxing. By writing `Integer.valueOf(5)` we supplied an object ourselves, and then it was the second method that fitted in the first round.

:::quiz
There are methods `f(double x)`, `f(Integer x)` and `f(Object x)`. Which one does `f(7)` call?
- [ ] `f(Integer x)`, because `int` and `Integer` are practically the same thing
- [ ] `f(Object x)`, because it accepts everything
- [x] `f(double x)`, because widening a primitive is tried before boxing
- [ ] None: the call is ambiguous and does not compile
! In the first round only widening is allowed, and an `int` widens to a `double`. A candidate has been found, so it never comes to boxing, however natural `Integer` may seem.
:::

## When the compiler gives up

Sometimes two methods fit, and neither is more specific than the other. Then the call is **ambiguous**, and that is a compile-time error:

```java compile-fail
public class Main {
    static void send(String text)    { System.out.println("text"); }
    static void send(Integer number) { System.out.println("number"); }

    public static void main(String[] args) {
        send(null);
    }
}
```

`null` fits any reference, and `String` and `Integer` are not kinds of one another. The compiler reports `reference to send is ambiguous` and waits for clarification: `send((String) null)`.

If there were a `send(Object)` instead of `send(Integer)`, there would be no problem: `String` is a kind of `Object`, so it is more specific, and the method for a string would be called. A familiar example from real life: `System.out.println(null)` does not compile, because the candidates include `char[]` and `String`, and neither wins.

The same happens with several arguments when each method is better in some way of its own: given `g(int, long)` and `g(long, int)`, the compiler rejects the call `g(1, 2)` too.

## The compiler chooses, not the JVM

Here is a property worth absorbing before the chapter on inheritance. The method is chosen **at compile time**, by the declared type of the variable and not by what it actually holds:

```java run
public class Main {
    static void print(Object o) { System.out.println("object"); }
    static void print(String s) { System.out.println("string"); }

    public static void main(String[] args) {
        String text = "hello";
        Object same = text;

        print(text);
        print(same);
        print((String) same);
    }
}
```
```output
string
object
string
```

There is one object, yet different methods were called. For the compiler the variable `same` has type `Object`, and it wrote a call to precisely `print(Object)` into the bytecode. At run time the JVM does not reconsider anything.

This is easy to confuse with **overriding**, where a subclass replaces a method of its parent: there, on the contrary, the JVM decides, by the actual type of the object. The names are similar, the mechanisms are opposite. We will come back to this in the lesson on polymorphism.

> [!WARNING]
> This makes it especially treacherous to overload methods for related types. There is an example in the library itself: `println(char[])` prints the contents of the array, while `println(Object)` prints an object marker. The line `println("password: " + chars)` produces something like `password: [C@4517d9a3`: concatenation turned the array into text before the call, and nobody even considered the version for `char[]`.

## Varargs: as many arguments as you like

Let us write a method that finds a sum. Of two numbers? Of three? We could overload it five times, or accept an array, but then we would have to call it like this: `sum(new int[]{1, 2, 3})`. Since Java 5 there is a better way: three dots after the type.

```java run
public class Main {
    static int sum(int... numbers) {
        int total = 0;
        for (int n : numbers) total += n;
        return total;
    }

    static String tag(String name, String... classes) {
        String css = String.join(" ", classes);
        return "<" + name + " class='" + css + "'> " + classes.length;
    }

    public static void main(String[] args) {
        System.out.println(sum(1, 2, 3));
        System.out.println(sum());
        System.out.println(sum(new int[]{10, 20}));
        System.out.println(tag("div", "big", "red"));
        System.out.println(tag("p"));
    }
}
```
```output
6
0
30
<div class='big red'> 2
<p class=''> 0
```

Inside the method `numbers` is an ordinary `int[]` array. No magic: on seeing `sum(1, 2, 3)`, the compiler itself writes `sum(new int[]{1, 2, 3})`. All the properties follow from that:

- it can be called with no arguments; then an empty array arrives, not `null`;
- you can pass a ready-made array, and there will be no copy: the method gets your array and can change it;
- a method can have only one varargs parameter, and it must come **last**, otherwise the compiler would not know where it ends.

This is exactly how `String.format(Locale l, String format, Object... args)` is declared, the method we worked with in the lesson on formatting.

### Where varargs bites

The first trap is primitive arrays in `Object...`:

```java run
public class Main {
    static int count(Object... items) {
        return items.length;
    }

    public static void main(String[] args) {
        System.out.println(count("a", "b", "c"));
        System.out.println(count(new String[]{"a", "b", "c"}));
        System.out.println(count(new int[]{1, 2, 3}));
        System.out.println(count((Object) new String[]{"a", "b"}));
    }
}
```
```output
3
3
1
1
```

`String[]` is a kind of `Object[]` (remember covariance?), so it is used as the ready-made array of arguments. An `int[]` is not a kind of `Object[]`, but it is itself an object, so it becomes *one* argument. This also explains the surprise of `Arrays.asList(new int[]{…})`: it has the same sort of varargs parameter. The last line shows how to make the compiler treat an array as a single argument: cast it to `Object`.

The second trap is the requirement of "at least one". A method `max()` with no arguments makes no sense, but `max(int... values)` allows such a call, and the mistake surfaces at run time. There is a neat trick: make the first value an ordinary parameter.

```java
static int max(int first, int... rest)
```

Now `max()` does not compile. A mistake found by the compiler is always cheaper than one found by a user.

> [!DEEP]
> Every varargs call creates a new array. For methods that are called millions of times this is noticeable, so in the library you often see overloads with one, two and three ordinary parameters, and only then a version with three dots. `List.of` is one example. The rule of three rounds guarantees that the shorter versions always have priority.

:::quiz
There are two methods: `log(String text)` and `log(String... parts)`. What does `log("hello")` call, and what does `log()` call?
- [ ] Both calls go to `log(String...)`
- [x] The first calls `log(String)`, the second `log(String...)`
- [ ] The first does not compile, because both methods fit
- [ ] The second does not compile, because there is no method without parameters
! Varargs are considered only in the third round, so for a single string the ordinary method wins without any ambiguity. A call with no arguments fits only varargs, and the method receives an array of length 0.
:::

## Advice for your own methods

Overloading is useful as long as the reader need not think about which method is being called. A few rules help you keep it that way:

- Overloaded methods should do the same thing. It is ideal when the short one simply calls the full one with a typical value: `connect(host)` does `connect(host, 443)`. In Java this replaces default parameters, which the language does not have.
- Avoid two methods with the same number of parameters if the types convert easily into one another. `remove(int)` and `remove(Object)` are a mistake the library has been living with for more than twenty years.
- When in doubt, give different names. `ofSeconds` and `ofMinutes` are clearer than two versions of `of`.

:::exercise The largest and the joined
Complete three methods.

`max(int first, int... rest)` returns the largest of all the numbers passed.

`join(String separator, String... parts)` glues the parts together with a separator. Empty strings among the parts must be skipped. Do not use `String.join`.

`joinWithDash(String... parts)` does the same, but the separator is always `"-"`. Let it simply call `join`.

Think about why it would have been a bad idea to call the third method `join` as well.

@hint In `max`, start with `int best = first` and go through `rest`.
@hint In `join`, add the separator before a part only if the result is no longer empty.
@hint The array `parts` in `joinWithDash` can be passed on as it is: `join("-", parts)`.

```java starter
public class Main {
    static int max(int first, int... rest) {
        return first;       // TODO
    }

    static String join(String separator, String... parts) {
        return separator;   // TODO
    }

    static String joinWithDash(String... parts) {
        return "";          // TODO
    }

    public static void main(String[] args) {
        System.out.println(max(4) + " " + max(3, 9, 5) + " " + max(-7, -2));
        System.out.println(join(", ", "bread", "", "salt"));
        System.out.println("[" + join(", ") + "]");
        System.out.println(joinWithDash("2026", "12", "31"));
    }
}
```
```java solution
public class Main {
    static int max(int first, int... rest) {
        int best = first;
        for (int x : rest) best = Math.max(best, x);
        return best;
    }

    static String join(String separator, String... parts) {
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (out.length() > 0) out.append(separator);
            out.append(part);
        }
        return out.toString();
    }

    static String joinWithDash(String... parts) {
        return join("-", parts);
    }

    public static void main(String[] args) {
        System.out.println(max(4) + " " + max(3, 9, 5) + " " + max(-7, -2));
        System.out.println(join(", ", "bread", "", "salt"));
        System.out.println("[" + join(", ") + "]");
        System.out.println(joinWithDash("2026", "12", "31"));
    }
}
```
```output
4 9 -2
bread, salt
[]
2026-12-31
```
:::

The answer to the question in the exercise: the signatures `join(String, String...)` and `join(String...)` are different, so both can be declared. But the call `join("a", "b")` would fit both, and neither is more specific than the other. The compiler would refuse to choose, and a reader of your code would be even less likely to guess whether the first string is a separator.

## Summary

- Overloaded methods have one name and different parameter types. The result type plays no part.
- The compiler searches in three rounds: widening, then boxing, then varargs. Among the suitable methods the most specific wins, and if there is none, you get an error.
- The choice is made by the declared type at compile time and never changes afterwards.
- `int... xs` is an array that the compiler creates. An `int[]` goes into an `Object...` parameter as a single element.
- If you need at least one argument, write `max(int first, int... rest)`.

Methods can call other methods; we have done it more than once. But can a method call *itself*? It can, and that opens up a remarkably elegant way of solving problems.
