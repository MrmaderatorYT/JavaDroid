# Reflection

You hand a library your `User` object, and it returns `{"name":"Olia","age":30}`. The library's author has never seen your class. The code was compiled three years before you wrote your first line. So how does the library know that there is a field `name`?

Let us try to do the same ourselves. Without new knowledge, about the best we can manage is this:

```java
static String describe(Object o) {
    if (o instanceof User u) return "name=" + u.name + ", age=" + u.age;
    if (o instanceof Book b) return "title=" + b.title;
    // …and so on for every class in the Universe
    return o.toString();
}
```

What we lack is a way to ask the object itself: "What fields do you have?" And there is one. Everything the compiler knew about a class is stored in the `.class` file, and the JVM keeps it in memory and gladly shows it. A program can look at itself, as in a mirror. Hence the name, **reflection**.

## A class as an object

Every loaded type has one corresponding object of the class `Class`. You can get hold of it in three ways:

```java run
import java.util.ArrayList;

public class Main {
    public static void main(String[] args) throws Exception {
        Class<?> a = ArrayList.class;                    // type is known
        Class<?> b = new ArrayList<String>().getClass(); // have an object
        Class<?> c = Class.forName("java.util.ArrayList"); // have a name
        System.out.println(a == b && b == c);

        System.out.println(a.getSimpleName());
        System.out.println(a.getSuperclass().getName());
        System.out.println(a.isInterface() + " " + a.isArray());
        System.out.println(int.class + ", " + int[].class.getName());
    }
}
```
```output
true
ArrayList
java.util.AbstractList
false false
int, [I
```

The third way is the most interesting: a class name is an ordinary string. It may come from a settings file, and the program will create an object of a class it knew nothing about at compile time.

## Fields: a universal describe

Now the problem from the start of the lesson can be solved in a few lines. The method `getDeclaredFields()` returns the fields declared in a class, and `field.get(object)` reads the value of a field from a particular object:

```java run
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Comparator;
import java.util.StringJoiner;

public class Main {
    static String describe(Object o) throws IllegalAccessException {
        Class<?> type = o.getClass();
        Field[] fields = type.getDeclaredFields();
        Arrays.sort(fields, Comparator.comparing(Field::getName));

        var text = new StringJoiner(", ", type.getSimpleName() + "{", "}");
        for (Field field : fields) {
            field.setAccessible(true);
            text.add(field.getName() + "=" + field.get(o));
        }
        return text.toString();
    }

    public static void main(String[] args) throws Exception {
        System.out.println(describe(new User("Olia", 30)));
        System.out.println(describe(new Book("Kobzar", 1840, true)));
    }
}

class User {
    private final String name;
    private int age;
    User(String name, int age) { this.name = name; this.age = age; }
}

class Book {
    private String title;
    private int year;
    private boolean classic;
    Book(String title, int year, boolean classic) {
        this.title = title;
        this.year = year;
        this.classic = classic;
    }
}
```
```output
User{age=30, name=Olia}
Book{classic=true, title=Kobzar, year=1840}
```

Two incompatible classes, one method, not a single `instanceof`. Two lines of the code need explaining.

**Why sort?** The documentation says it outright: the order of the fields is not specified. HotSpot usually returns them as declared, and so many people rely on that. ART on a phone returns them differently: in the DEX format the fields are stored alphabetically. Code that depends on the order works "on my machine" until it reaches a user.

**Why `setAccessible(true)`?** The fields are private. Remove that line and you will discover that reflection respects access modifiers:

```java run
import java.lang.reflect.Field;

public class Main {
    public static void main(String[] args) throws Exception {
        Safe safe = new Safe();
        Field code = Safe.class.getDeclaredField("code");
        try {
            code.get(safe);
        } catch (IllegalAccessException e) {
            System.out.println("not allowed: the field is private");
        }

        code.setAccessible(true);              // "I know what I am doing"
        System.out.println(code.get(safe));
        code.set(safe, 9999);
        System.out.println(safe.open(9999));
    }
}

class Safe {
    private int code = 1234;
    boolean open(int attempt) { return attempt == code; }
}
```
```output
not allowed: the field is private
1234
true
```

So `private` is not a lock against an intruder but an agreement between programmers, which reflection lets you break deliberately. Always? We shall soon see that it does not.

There is one more pair of methods that is easy to mix up. It is the same for fields, methods and constructors:

| Method | What it returns |
|---|---|
| `getFields()`, `getMethods()` | only `public` ones, but including the inherited |
| `getDeclaredFields()`, `getDeclaredMethods()` | everything declared in the class itself, even `private`, but *without* the inherited |

To get at the private fields of ancestors you have to walk up through `getSuperclass()` yourself.

:::quiz
The class `Admin extends User` declares no fields of its own. The private fields `name` and `age` are declared in `User`. What does `Admin.class.getDeclaredFields()` return?
- [x] An empty array
- [ ] `name` and `age`, because they are inherited
- [ ] Only those fields of `User` that have getters
- [ ] It throws `NoSuchFieldException`
! `getDeclared…` looks only at the class itself. An `Admin` object does contain these fields, but they are declared in its ancestor, so you have to go to `getSuperclass()`. Almost everybody who writes their first JSON converter trips over this.
:::

## Methods and constructors

A method is looked up by its name and its *parameter types*, because there may be several overloads. Then it is called through `invoke`: the first argument is the object (`null` for static methods), followed by the arguments themselves.

```java run
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

public class Main {
    public static void main(String[] args) throws Exception {
        Class<?> type = Class.forName("Account");

        Constructor<?> maker = type.getDeclaredConstructor(int.class);
        Object account = maker.newInstance(100);

        Method withdraw = type.getDeclaredMethod("withdraw", int.class);
        System.out.println(withdraw.invoke(account, 30));

        try {
            withdraw.invoke(account, 500);
        } catch (InvocationTargetException e) {
            System.out.println("wrapper: " + e.getMessage());
            System.out.println("cause:   " + e.getCause().getMessage());
        }
    }
}

class Account {
    private int balance;
    Account(int balance) { this.balance = balance; }

    int withdraw(int sum) {
        if (sum > balance) {
            throw new IllegalStateException("short by " + (sum - balance));
        }
        return balance -= sum;
    }
}
```
```output
70
wrapper: null
cause:   short by 430
```

The name `Account` appears in `main` only in quotation marks. The compiler did not even check whether such a class exists.

Notice the **`InvocationTargetException`**. The method threw an `IllegalStateException`, yet something else arrived. Reflection has to tell two situations apart: "the call could not be made" (`IllegalAccessException`, `IllegalArgumentException`) and "the call was made, but the method itself failed". It wraps the second. The real error is always in `getCause()`, and the wrapper's own message is empty. If you ever see a mysterious `InvocationTargetException: null` in a log, scroll down to `Caused by`.

> [!WARNING]
> Reflection moves errors from compile time to run time. Rename `withdraw` to `take`, and the compiler stays silent while the program fails with `NoSuchMethodException`, by then in the user's hands. The renaming tools in your editor do not see strings in quotation marks either.

:::quiz
A method called through `method.invoke(obj)` threw a `FileNotFoundException`. Which `catch` around `invoke` will fire?
- [ ] `catch (FileNotFoundException e)`
- [ ] `catch (IllegalAccessException e)`
- [x] `catch (InvocationTargetException e)`
- [ ] None of them: the exception is lost
! `invoke` wraps everything that escapes from the method. The `FileNotFoundException` can be obtained through `e.getCause()`. An `IllegalAccessException` would mean that the method was never reached at all.
:::

## A line you cannot cross

Old tutorials contain a trick: change the contents of an "immutable" string by getting at its private field. Up to and including Java 8 it really worked. Let us try it now:

```java run jvm
import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;

public class Main {
    public static void main(String[] args) throws Exception {
        Field value = String.class.getDeclaredField("value");
        System.out.println("found: " + value.getName());
        try {
            value.setAccessible(true);
        } catch (InaccessibleObjectException e) {
            System.out.println("it did not open");
            System.out.println(e.getMessage().contains(
                    "module java.base does not \"opens java.lang\""));
        }
    }
}
```
```output
found: value
it did not open
true
```

In Java 9 the library was divided into **modules**, and a module decides for itself which packages to open to deep reflection. You may look, but you may not open up somebody else's private parts. To give libraries time to adapt, from Java 9 to 15 the JVM mostly just issued warnings; since Java 16 it refuses straight away. The reason is simple: while thousands of programs were poking about in the insides of the JDK, its developers could not change a single field there. The full text of the exception also hints at a workaround: the launch option `--add-opens java.base/java.lang=ALL-UNNAMED`. It will do to nurse an old library along until an upgrade, but not as a permanent solution.

The restriction does not apply to your own classes, which do not belong to any named module, so we opened `Safe` without hindrance.

> [!WARNING]
> After `setAccessible(true)` reflection can change even a `final` field of an ordinary object. Fields of records and `static final` fields do not yield: `set` throws `IllegalAccessException`. You should not make use of this. The compiler may already have put a constant value into the code, and part of the program will go on seeing the old one. And Java 26 has begun to warn about such writes (JEP 500), so as to forbid them later.

> [!NOTE]
> Android has no modules, but since version 9 it has had a barrier of its own: hidden system methods and fields that are not in the documentation are either not shown to reflection or forbidden. And R8, which shrinks an application before publication, renames classes to `a`, `b`, `c` and throws out whatever is "unused". It will not guess at calls made through a string, so classes accessed by reflection are protected with `-keep` rules.

## Generics that were not erased

We know that types are erased and `new ArrayList<String>()` does not remember the `String`. But the *declaration* of a field or a method stays in the class file, angle brackets and all. That is how a JSON library can work out what exactly to put into a list:

```java run
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.List;
import java.util.Map;

public class Main {
    static class Team {
        List<String> names;
        Map<String, Integer> scores;
    }

    public static void main(String[] args) throws Exception {
        for (String name : new String[]{"names", "scores"}) {
            Field field = Team.class.getDeclaredField(name);
            var type = (ParameterizedType) field.getGenericType();
            System.out.print(field.getType().getSimpleName() + " of");
            for (var argument : type.getActualTypeArguments()) {
                Class<?> c = (Class<?>) argument;
                System.out.print(" " + c.getSimpleName());
            }
            System.out.println();
        }
    }
}
```
```output
List of String
Map of String Integer
```

`getType()` returns the erased type, and `getGenericType()` the full one.

For records there is a more convenient way. The method `getRecordComponents()` returns the components *in declaration order*, and this time that is guaranteed, because the order is part of the record itself:

```java run jvm
import java.lang.reflect.RecordComponent;

public class Main {
    record Point(int x, int y, String label) {}

    public static void main(String[] args) throws Exception {
        Point point = new Point(3, 4, "home");
        for (RecordComponent part : Point.class.getRecordComponents()) {
            Object value = part.getAccessor().invoke(point);
            System.out.println(part.getType().getSimpleName() + " "
                    + part.getName() + " = " + value);
        }
    }
}
```
```output
int x = 3
int y = 4
String label = home
```

## What it costs

Reflection has a reputation for being slow. Let us break the price down:

- **Lookup** (`getDeclaredMethod`, `getDeclaredFields`) really is expensive: strings are compared every time, and the result is *copied* so that you cannot spoil the shared one.
- **Calling** what you found means an access check, boxing of primitives and an array for the arguments. The JIT cannot always inline this.

Let us take a rough measurement, bearing in mind everything we know about microbenchmarks:

```java run jvm
import java.lang.reflect.Method;

public class Main {
    static int next(int x) { return x + 1; }

    public static void main(String[] args) throws Exception {
        Method cached = Main.class.getDeclaredMethod("next", int.class);
        int n = 300_000;
        for (int round = 1; round <= 3; round++) {
            int x = 0;
            long a = System.nanoTime();
            for (int i = 0; i < n; i++) x = next(x);
            long b = System.nanoTime();
            for (int i = 0; i < n; i++) x = (int) cached.invoke(null, x);
            long c = System.nanoTime();
            for (int i = 0; i < n; i++) {
                x = (int) Main.class.getDeclaredMethod("next", int.class)
                        .invoke(null, x);
            }
            long d = System.nanoTime();
            System.out.println("direct " + (b - a) / n + " ns, invoke "
                    + (c - b) / n + " ns, with lookup "
                    + (d - c) / n + " ns (" + x + ")");
        }
    }
}
```
```output any
direct 10 ns, invoke 87 ns, with lookup 153 ns (900000)
direct 5 ns, invoke 178 ns, with lookup 178 ns (900000)
direct 0 ns, invoke 9 ns, with lookup 22 ns (900000)
```

The first two rounds are warm-up, and an erratic one at that. In the steady state a direct call costs nothing, because the JIT inlined it; a `Method` you already have costs a few nanoseconds, and looking it up every time several times more.

The practical conclusion: **look up once, store, call many times**. When loading settings or parsing a request, tens of nanoseconds weigh nothing: the network alone is thousands of times slower. But the inner loop of image processing is no place for reflection.

## Where it is needed and where it is not

Reflection was made for code that is **written before the classes it will work with**. Serialisers, JUnit looking for your test methods, Spring containers creating your objects, debuggers, development environments. Even JavaDroid runs your `main` through `method.invoke(null, (Object) args)`. The cast to `Object` is needed here so that the array of strings becomes *one* argument instead of being scattered into separate ones.

In an ordinary application the wish to get at a private field mostly means that something is missing in the class itself: a method, an interface, a constructor. Ask first whether polymorphism would not solve the problem.

:::exercise Settings from a map
Write a method `fill(Object target, Map<String, String> values)`. For each field declared in the object's class, find the value in the map by the field's name. If there is one, convert the string to the right type and write it into the field:

- `int` → `Integer.parseInt`;
- `boolean` → `Boolean.parseBoolean`;
- `String` → unchanged.

Fields that are not in the map must keep their initial values. Superfluous keys in the map are skipped.

@hint Go through `target.getClass().getDeclaredFields()` and for each field take `values.get(field.getName())`.
@hint Compare the type of the field with a class: `field.getType() == int.class`.
@hint Do not forget `field.setAccessible(true)`. The method `field.set` accepts an `Object`, and the number will box itself.

```java starter
import java.lang.reflect.Field;
import java.util.Map;

public class Main {
    static void fill(Object target, Map<String, String> values)
            throws IllegalAccessException {
        for (Field field : target.getClass().getDeclaredFields()) {
            // TODO
        }
    }

    public static void main(String[] args) throws Exception {
        Config config = new Config();
        fill(config, Map.of("port", "9090", "secure", "true",
                "color", "blue"));
        System.out.println(config);
    }
}

class Config {
    private String host = "localhost";
    private int port = 8080;
    private boolean secure;

    @Override
    public String toString() {
        return host + ":" + port + ", secure=" + secure;
    }
}
```
```java solution
import java.lang.reflect.Field;
import java.util.Map;

public class Main {
    static void fill(Object target, Map<String, String> values)
            throws IllegalAccessException {
        for (Field field : target.getClass().getDeclaredFields()) {
            String text = values.get(field.getName());
            if (text == null) continue;
            field.setAccessible(true);
            Class<?> type = field.getType();
            if (type == int.class) {
                field.set(target, Integer.parseInt(text));
            } else if (type == boolean.class) {
                field.set(target, Boolean.parseBoolean(text));
            } else if (type == String.class) {
                field.set(target, text);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Config config = new Config();
        fill(config, Map.of("port", "9090", "secure", "true",
                "color", "blue"));
        System.out.println(config);
    }
}

class Config {
    private String host = "localhost";
    private int port = 8080;
    private boolean secure;

    @Override
    public String toString() {
        return host + ":" + port + ", secure=" + secure;
    }
}
```
```output
localhost:9090, secure=true
```
:::

## Summary

- A `Class` object describes a type, and through it you can get at the fields, methods and constructors and read, write and call them by name.
- `getDeclared…` sees the private but not the inherited; `get…` is the other way round. The order of the elements is not guaranteed.
- `setAccessible(true)` gets round `private` in your own classes, but not in the closed packages of other modules.
- An exception from the called method arrives inside an `InvocationTargetException`.
- Looking up is expensive, calling what you found is cheaper: store your `Method` and `Field` objects.
- The price of flexibility is run-time errors instead of compile-time ones.

Our `fill` guesses everything from the name of the field. What if more needs to be said: "this field is required", "the number here is from 1 to 100"? For such marks Java has annotations.
