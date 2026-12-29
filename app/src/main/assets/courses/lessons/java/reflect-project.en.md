# Project: a tiny DI container and test framework

Open any large Java project and you will see code that nobody calls. The class `OrderService` has a constructor with three parameters, yet `new OrderService(…)` is not written anywhere. The method `addsTwoNumbers()` is marked `@Test`, yet there is not a single call to it in the whole project. And everything works.

Beginners are told: "It is Spring magic" or "JUnit finds it by itself". We need no magic, because we already have all its parts: classes as objects, annotations, calls through reflection. In this lesson we will build both frameworks in miniature. Every step will be a working program, and at the end the two will meet.

## Part one: the dependency container

### What it is for

Here is a shop assembled by hand:

```java
Clock clock = new Clock();
Storage storage = new Storage(clock);
Mailer mailer = new Mailer();
OrderService orders = new OrderService(storage, mailer, clock);
```

Each class receives what it needs through its constructor instead of creating it itself. This is **dependency injection**, and it is a wonderful thing: in a test you can pass a fake instead of the real `Mailer`. It takes nothing but ordinary constructors.

The inconvenience comes later. With two hundred classes the assembly code grows to hundreds of lines, and every change to a constructor forces you to rewrite it. But look closely: there is not a single *decision* in that code. The constructor already says what it needs. The order of creation follows from the parameters. A machine can do such work.

```text
OrderService ──▶ Storage ──▶ Clock
     │  │                      ▲
     │  └──────────────────────┘
     └─────────▶ Mailer
```

This is a graph, and it has to be traversed depth-first: to create an object, first create everything that stands in its constructor.

### Step 1: recursion that assembles objects

```java run
import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;

public class Main {
    static class Container {
        private final Map<Class<?>, Object> ready = new HashMap<>();

        <T> T get(Class<T> type) throws ReflectiveOperationException {
            Object instance = ready.get(type);
            if (instance == null) {
                instance = create(type);
                ready.put(type, instance);
            }
            return type.cast(instance);
        }

        private Object create(Class<?> type)
                throws ReflectiveOperationException {
            Constructor<?> maker = type.getDeclaredConstructors()[0];
            Class<?>[] needs = maker.getParameterTypes();
            Object[] args = new Object[needs.length];
            for (int i = 0; i < needs.length; i++) {
                args[i] = get(needs[i]);         // recursion
            }
            System.out.println("creating " + type.getSimpleName());
            maker.setAccessible(true);
            return maker.newInstance(args);
        }
    }

    static class Clock { }
    static class Mailer { }
    static class Storage {
        final Clock clock;
        Storage(Clock clock) { this.clock = clock; }
    }
    static class OrderService {
        final Storage storage;
        final Mailer mailer;
        final Clock clock;
        OrderService(Storage storage, Mailer mailer, Clock clock) {
            this.storage = storage;
            this.mailer = mailer;
            this.clock = clock;
        }
    }

    public static void main(String[] args) throws Exception {
        OrderService orders = new Container().get(OrderService.class);
        System.out.println("one clock for everybody: "
                + (orders.clock == orders.storage.clock));
    }
}
```
```output
creating Clock
creating Storage
creating Mailer
creating OrderService
one clock for everybody: true
```

Two dozen lines, and the order worked itself out: `Clock` first, because `Storage` needs it. The map `ready` makes sure that each class has one instance per container. In Spring this is called singleton scope, and that is how its objects behave by default.

> [!WARNING]
> It is tempting to replace the five lines in `get` with one: `ready.computeIfAbsent(type, this::create)`. Do not! `create` calls `get` recursively, and that changes the same map in the middle of its own operation. `HashMap` notices and throws a `ConcurrentModificationException`.

:::quiz
The container creates `OrderService(Storage, Mailer, Clock)`, and `Storage` needs a `Clock` too. Why is `Clock` created only once?
- [ ] The constructor of `Clock` allows only one call
- [x] When its turn came a second time, `get` found the finished object in the map
- [ ] Reflection caches the results of `newInstance`
- [ ] A graph traversal never passes through the same vertex twice
! The traversal does come to `Clock` twice: through `Storage` and directly. But the second time the recursion stops at the check of the map. `newInstance` would create a new object every time.
:::

### Step 2: interfaces, choosing a constructor, and cycles

Our container is still naive. Here are three things that will break it:

1. **An interface.** Ask for `Mailer` when it is an interface: there are no constructors, and you get an `ArrayIndexOutOfBoundsException`. The container has to be told which implementation to take: `bind(Mailer.class, SmtpMailer.class)`.
2. **Several constructors.** You cannot take whichever comes first, because reflection does not guarantee the order. Let the author of the class mark the right one with the annotation `@Inject`.
3. **A cycle.** `Chicken` needs an `Egg`, `Egg` needs a `Chicken`. The recursion goes round in circles until `StackOverflowError`.

The last case is the most interesting. Creating such objects through constructors is *impossible in principle*: each needs the other to be ready already. So the container's task is not to solve the cycle but to report it clearly. We will keep a list of the classes being created right now. If we come across a class that is already on the list, the circle has closed, and we have the whole path in our hands:

```java run
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Inject { }

    static class WiringException extends RuntimeException {
        WiringException(String message) { super(message); }
        WiringException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static class Container {
        private final Map<Class<?>, Class<?>> bindings = new HashMap<>();
        private final Map<Class<?>, Object> ready = new HashMap<>();
        private final List<Class<?>> path = new ArrayList<>();

        <T> Container bind(Class<T> what, Class<? extends T> with) {
            bindings.put(what, with);
            return this;
        }

        <T> T get(Class<T> asked) {
            Class<?> type = bindings.getOrDefault(asked, asked);
            Object instance = ready.get(type);
            if (instance == null) {
                if (path.contains(type)) {
                    throw new WiringException("cycle: " + route(type));
                }
                path.add(type);
                try {
                    instance = create(type);
                } finally {
                    path.remove(path.size() - 1);
                }
                ready.put(type, instance);
            }
            return asked.cast(instance);
        }

        private Object create(Class<?> type) {
            if (type.isInterface()) {
                throw new WiringException("no implementation: " + route(null));
            }
            Constructor<?> maker = choose(type);
            Class<?>[] needs = maker.getParameterTypes();
            Object[] args = new Object[needs.length];
            for (int i = 0; i < needs.length; i++) args[i] = get(needs[i]);
            try {
                maker.setAccessible(true);
                return maker.newInstance(args);
            } catch (ReflectiveOperationException e) {
                throw new WiringException("cannot create: "
                        + route(null), e);
            }
        }

        private Constructor<?> choose(Class<?> type) {
            Constructor<?>[] all = type.getDeclaredConstructors();
            if (all.length == 1) return all[0];
            for (Constructor<?> c : all) {
                if (c.isAnnotationPresent(Inject.class)) return c;
            }
            throw new WiringException("which constructor? " + route(null));
        }

        private String route(Class<?> last) {
            var names = new ArrayList<String>();
            for (Class<?> type : path) names.add(type.getSimpleName());
            if (last != null) names.add(last.getSimpleName());
            return String.join(" -> ", names);
        }
    }

    interface Mailer { String send(String text); }
    static class SmtpMailer implements Mailer {
        public String send(String text) { return "SMTP: " + text; }
    }
    static class Shop {
        final Mailer mailer;
        final int limit;
        Shop(Mailer mailer, int limit) {
            this.mailer = mailer;
            this.limit = limit;
        }
        @Inject Shop(Mailer mailer) { this(mailer, 10); }
    }

    static class Chicken { Chicken(Egg egg) { } }
    static class Egg { Egg(Farm farm) { } }
    static class Farm { Farm(Chicken chicken) { } }

    static void attempt(Container container, Class<?> type) {
        try {
            container.get(type);
            System.out.println("ready: " + type.getSimpleName());
        } catch (WiringException e) {
            System.out.println(e.getMessage());
        }
    }

    public static void main(String[] args) {
        attempt(new Container(), Shop.class);
        attempt(new Container(), Farm.class);

        Container container = new Container()
                .bind(Mailer.class, SmtpMailer.class);
        attempt(container, Shop.class);
        System.out.println(container.get(Shop.class).mailer.send("receipt"));
    }
}
```
```output
no implementation: Shop -> Mailer
cycle: Farm -> Chicken -> Egg -> Farm
ready: Shop
SMTP: receipt
```

Look at the first two lines. The difference between a good framework and a bad one often lies precisely in them. "`Shop -> Mailer`" says not only *what* is missing but also *who* asked for it. We got the path almost for free, since it mirrors the recursion stack.

If the constructor itself fails, `newInstance` throws an `InvocationTargetException`. We keep it as the cause: without it nobody would find out what really broke.

The `finally` block is no ornament here. If creation fails halfway, the list `path` has to be returned to its previous state, otherwise the next request would get a message about a cycle that does not exist.

> [!DEEP]
> Spring can break some cycles if the dependency is written into a field rather than passed through the constructor. Then both objects can be created empty and connected afterwards. The price is objects that exist half-finished for a while. Since Spring Boot 2.6 this behaviour has been off by default: a cycle mostly means that a third class is hiding in the two and ought to be extracted.

:::quiz
Why does the container detect a cycle by the list `path` instead of checking whether the class has ever turned up during the traversal at all?
- [ ] Because the set of all visited classes would take too much memory
- [ ] Because the map `ready` does not store interfaces
- [ ] There is no difference, a list is simply more convenient to print
- [x] Because several other classes may legitimately need the same class, and that is not a cycle
! Both the storage and the order service need the clock, so the traversal comes to it twice, and that is fine. A cycle is when a class arrives back at itself, that is, turns up on the *current* path from the root.
:::

## Part two: the test framework

### Step 3: find and run

A test is a method that either finishes quietly or throws an exception. The framework does the rest: it finds the methods marked `@Test`, calls each one and sums up. There is one subtlety: a **failure** and an **error** are different things. If a check did not hold, an `AssertionError` is thrown, and the code under test is to blame. If anything else came out, the test never even reached the check.

```java run jvm
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface Test { }

    static void assertEquals(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected
                    + ", got " + actual);
        }
    }

    static List<Method> testsOf(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(Test.class))
                .sorted(Comparator.comparing(Method::getName))
                .toList();
    }

    static void run(Class<?> type) throws ReflectiveOperationException {
        int passed = 0, failed = 0, broken = 0;
        for (Method test : testsOf(type)) {
            var maker = type.getDeclaredConstructor();
            maker.setAccessible(true);
            test.setAccessible(true);
            Object suite = maker.newInstance();      // a new one each time
            try {
                test.invoke(suite);
                passed++;
                System.out.println("[ok]     " + test.getName());
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                boolean failure = cause instanceof AssertionError;
                if (failure) failed++; else broken++;
                System.out.println((failure ? "[fail]   " : "[error]  ")
                        + test.getName() + ": " + cause.getMessage());
            }
        }
        System.out.println("passed " + passed + ", failed " + failed
                + ", errors " + broken);
    }

    static class MathTest {
        private int counter;

        @Test void adds() { assertEquals(5, 2 + 3); }
        @Test void dividesRoundingUp() { assertEquals(4, 7 / 2); }
        @Test void survivesZero() { assertEquals(0, 1 / counter); }
        @Test void countsFromZero() { assertEquals(1, ++counter); }
        @Test void countsFromZeroAgain() { assertEquals(1, ++counter); }
        void helper() { throw new IllegalStateException("I am not a test"); }
    }

    public static void main(String[] args) throws Exception {
        run(MathTest.class);
    }
}
```
```output
[ok]     adds
[ok]     countsFromZero
[ok]     countsFromZeroAgain
[fail]   dividesRoundingUp: expected 4, got 3
[error]  survivesZero: / by zero
passed 3, failed 1, errors 1
```

Notice the pair of `countsFromZero` tests. Both increase the field `counter` and both see a one. That is because **a new object is created for each test**. If the object were shared, the second test would get a two, and the result would depend on the order. Tests that affect one another are a special kind of misery: they pass alone and fail together. JUnit does the same, and now you know why.

:::quiz
Why does the test runner catch `InvocationTargetException` rather than simply `AssertionError`?
- [ ] `AssertionError` cannot be caught, because it is an `Error`
- [x] The method is called through `invoke`, so any exception from it arrives wrapped
- [ ] So as not to stop the program after the first error
- [ ] The annotation `@Test` requires it
! An `Error` can be caught, but it never reaches us in its pure form: reflection wraps everything that escapes from the called method. A `catch (AssertionError e)` block would simply never fire, and the very first failure would stop the whole run.
:::

### Step 4: preparation, and the two frameworks meet

Two wishes remain. First, a `@Before` method that runs before each test. Second, a test has dependencies as well, and it is a shame to assemble them by hand when there is a ready container right there. Let us join the two: let the *container* create the test class. In the test we will bind a fake mailer, and `Shop` will be none the wiser.

We will take a simplified container without the cycle checks: you have already seen the full one.

```java run
import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class Main {
    // ── container ──────────────────────────────────────────
    static class Container {
        private final Map<Class<?>, Class<?>> bindings = new HashMap<>();
        private final Map<Class<?>, Object> ready = new HashMap<>();

        <T> Container bind(Class<T> what, Class<? extends T> with) {
            bindings.put(what, with);
            return this;
        }

        <T> T get(Class<T> asked) throws ReflectiveOperationException {
            Class<?> type = bindings.getOrDefault(asked, asked);
            Object instance = ready.get(type);
            if (instance == null) {
                var maker = type.getDeclaredConstructors()[0];
                Class<?>[] needs = maker.getParameterTypes();
                Object[] args = new Object[needs.length];
                for (int i = 0; i < needs.length; i++) {
                    args[i] = get(needs[i]);
                }
                maker.setAccessible(true);
                instance = maker.newInstance(args);
                ready.put(type, instance);
            }
            return asked.cast(instance);
        }
    }

    // ── tests ──────────────────────────────────────────────
    @Retention(RetentionPolicy.RUNTIME) @interface Test { }
    @Retention(RetentionPolicy.RUNTIME) @interface Before { }

    static List<Method> marked(Class<?> type,
                               Class<? extends Annotation> mark) {
        List<Method> found = new ArrayList<>(Arrays.asList(
                type.getDeclaredMethods()));
        found.removeIf(m -> !m.isAnnotationPresent(mark));
        found.sort(Comparator.comparing(Method::getName));
        for (Method method : found) method.setAccessible(true);
        return found;
    }

    static boolean run(Class<?> type, Supplier<Container> setup)
            throws ReflectiveOperationException {
        int passed = 0;
        List<Method> tests = marked(type, Test.class);
        for (Method test : tests) {
            Object suite = setup.get().get(type);  // a fresh container
            try {
                for (Method m : marked(type, Before.class)) m.invoke(suite);
                test.invoke(suite);
                passed++;
                System.out.println("[ok]   " + test.getName());
            } catch (InvocationTargetException e) {
                System.out.println("[fail] " + test.getName()
                        + ": " + e.getCause().getMessage());
            }
        }
        System.out.println(passed + " of " + tests.size());
        return passed == tests.size();
    }

    static void assertEquals(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected
                    + ", got " + actual);
        }
    }

    // ── program ────────────────────────────────────────────
    interface Mailer { void send(String text); }

    static class Shop {
        private final Mailer mailer;
        private final List<String> cart = new ArrayList<>();
        Shop(Mailer mailer) { this.mailer = mailer; }
        void add(String item) { cart.add(item); }
        void checkout() {
            if (cart.isEmpty()) return;
            mailer.send("ordered: " + String.join(", ", cart));
            cart.clear();
        }
    }

    // ── program tests ──────────────────────────────────────
    static class FakeMailer implements Mailer {
        final List<String> sent = new ArrayList<>();
        public void send(String text) { sent.add(text); }
    }

    static class ShopTest {
        private final Shop shop;
        private final FakeMailer mail;
        ShopTest(Shop shop, FakeMailer mail) {
            this.shop = shop;
            this.mail = mail;
        }

        @Before void fillCart() { shop.add("tea"); }

        @Test void sendsOneLetter() {
            shop.add("coffee");
            shop.checkout();
            assertEquals(List.of("ordered: tea, coffee"), mail.sent);
        }
        @Test void secondCheckoutIsSilent() {
            shop.checkout();
            shop.checkout();
            assertEquals(1, mail.sent.size());
        }
        @Test void nothingBeforeCheckout() {
            assertEquals(List.of(), mail.sent);
        }
    }

    public static void main(String[] args) throws Exception {
        boolean green = run(ShopTest.class, () -> new Container()
                .bind(Mailer.class, FakeMailer.class));
        System.out.println(green ? "ready to release" : "let us wait");
    }
}
```
```output
[ok]   nothingBeforeCheckout
[ok]   secondCheckoutIsSilent
[ok]   sendsOneLetter
3 of 3
ready to release
```

Let us trace what happened in the single line `setup.get().get(type)`. The container looked at the constructor of `ShopTest` and saw `Shop` and `FakeMailer`. `Shop` needed a `Mailer`, and the binding pointed to `FakeMailer`. When the turn of the second parameter came, that same object was already in the map. So the shop writes its letters to the very list that the test then reads. Not one letter was really sent.

## What we did not do

Real frameworks are incomparably larger than ours. Where did their lines go?

- **Finding classes.** We passed `ShopTest.class` explicitly. Reflection *cannot* answer the question "which classes are there in this package?", because the JVM learns about a class only when it loads it. So Spring and JUnit walk through the directories and archives of the classpath and read the `.class` files.
- **Lifetimes.** One object per program, per request, a new one every time; closing resources in reverse order.
- **Interception.** Before handing over an object, the container can wrap it in a proxy. That is how `@Transactional` from the previous lesson comes about.
- **Concurrency.** Our container is not thread-safe, because both maps are ordinary ones.
- **Early errors.** Our container finds a cycle only when it runs. Dagger does the same job with an annotation processor and will not even let you compile the program, and needs no reflection into the bargain. That is why it is the usual choice on Android.

> [!TIP]
> Dependency injection and a container are different things. The first is always useful: pass dependencies to the constructor. The second is needed when assembling by hand has really become a burden. For a program of twenty classes, two dozen lines with `new` are better than any framework.

:::quiz
A team has replaced a reflection-based container with Dagger, which generates the assembly code at compile time. What does this change?
- [ ] Dependencies can no longer be replaced in tests
- [ ] Cycles between classes become permitted
- [x] Assembly errors are shown by the compiler, and the program starts faster
- [ ] Classes can no longer receive dependencies through the constructor
! The graph is still governed by the same constructors, but it is traversed in advance. So a missing implementation or a cycle is visible before launch, and at run time ordinary code with `new` is executed. That does not make cycles possible, and replacement in tests remains.
:::

:::exercise An expected error
You also need to test that code *fails correctly*. Add an element `expected` to the `@Test` annotation: the class of the exception the test expects. The default value `None.class` means "there should be no exception".

The rules for the result line:

- there is no exception and none was expected → `[ok] name`;
- one was expected, and an exception of that class or its subclass was thrown → `[ok] name`;
- one was expected but did not come → `[fail] name: missing ` and the simple name of the expected class;
- a different exception was thrown (or none was expected) → `[fail] name: ` and the simple name of the class that was thrown.

The element `expected` and a stub of the method `verdict` have already been added. The method receives the expected class and what was thrown (`null` if nothing), and returns `null` for success or the text after the colon.

@hint Whether an object is an instance of a class known only as a `Class` is checked by `expected.isInstance(thrown)`.
@hint Start with the case `thrown == null`: there are two variants, depending on whether `expected` equals the class `None.class`.

```java starter
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;

public class Main {
    static class None extends Throwable { }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Test {
        Class<? extends Throwable> expected() default None.class;
    }

    static String verdict(Class<? extends Throwable> expected,
                          Throwable thrown) {
        return null;      // TODO
    }

    static class ParserTest {
        @Test void a_simple() { Integer.parseInt("42"); }
        @Test(expected = NumberFormatException.class)
        void b_letters() { Integer.parseInt("forty"); }
        @Test(expected = IllegalArgumentException.class)
        void c_parentClass() { Integer.parseInt(""); }
        @Test(expected = NumberFormatException.class)
        void d_missing() { Integer.parseInt("7"); }
        @Test void e_surprise() { Object o = null; o.hashCode(); }
        @Test(expected = NullPointerException.class)
        void f_another() { Integer.parseInt("x"); }
    }

    public static void main(String[] args) throws Exception {
        Method[] methods = ParserTest.class.getDeclaredMethods();
        Arrays.sort(methods, Comparator.comparing(Method::getName));
        for (Method method : methods) {
            Test test = method.getAnnotation(Test.class);
            if (test == null) continue;
            method.setAccessible(true);
            Throwable thrown = null;
            try {
                method.invoke(new ParserTest());
            } catch (InvocationTargetException e) {
                thrown = e.getCause();
            }
            String problem = verdict(test.expected(), thrown);
            System.out.println(problem == null
                    ? "[ok] " + method.getName()
                    : "[fail] " + method.getName() + ": " + problem);
        }
    }
}
```
```java solution
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;

public class Main {
    static class None extends Throwable { }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Test {
        Class<? extends Throwable> expected() default None.class;
    }

    static String verdict(Class<? extends Throwable> expected,
                          Throwable thrown) {
        if (thrown == null) {
            return expected == None.class
                    ? null : "missing " + expected.getSimpleName();
        }
        if (expected.isInstance(thrown)) return null;
        return thrown.getClass().getSimpleName();
    }

    static class ParserTest {
        @Test void a_simple() { Integer.parseInt("42"); }
        @Test(expected = NumberFormatException.class)
        void b_letters() { Integer.parseInt("forty"); }
        @Test(expected = IllegalArgumentException.class)
        void c_parentClass() { Integer.parseInt(""); }
        @Test(expected = NumberFormatException.class)
        void d_missing() { Integer.parseInt("7"); }
        @Test void e_surprise() { Object o = null; o.hashCode(); }
        @Test(expected = NullPointerException.class)
        void f_another() { Integer.parseInt("x"); }
    }

    public static void main(String[] args) throws Exception {
        Method[] methods = ParserTest.class.getDeclaredMethods();
        Arrays.sort(methods, Comparator.comparing(Method::getName));
        for (Method method : methods) {
            Test test = method.getAnnotation(Test.class);
            if (test == null) continue;
            method.setAccessible(true);
            Throwable thrown = null;
            try {
                method.invoke(new ParserTest());
            } catch (InvocationTargetException e) {
                thrown = e.getCause();
            }
            String problem = verdict(test.expected(), thrown);
            System.out.println(problem == null
                    ? "[ok] " + method.getName()
                    : "[fail] " + method.getName() + ": " + problem);
        }
    }
}
```
```output
[ok] a_simple
[ok] b_letters
[ok] c_parentClass
[fail] d_missing: missing NumberFormatException
[fail] e_surprise: NullPointerException
[fail] f_another: NumberFormatException
```
:::

:::exercise A new one every time
Not every object should be one per program. Add support for the annotation `@Fresh` to the container: a class that has it is created *anew* on every request and does not get into the map `ready`. The other classes behave as before.

The program takes a cart twice and the storage twice and compares the instances. The class `Cart` is marked `@Fresh`, `Storage` is not. The correct output: the storage is shared, the carts are different, and the storage inside both carts is the same.

@hint The check: `type.isAnnotationPresent(Fresh.class)`.
@hint It is enough not to put such an object into the map. A lookup there will then always give `null`, and the object will be created again.

```java starter
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.HashMap;
import java.util.Map;

public class Main {
    @Retention(RetentionPolicy.RUNTIME) @interface Fresh { }

    static class Container {
        private final Map<Class<?>, Object> ready = new HashMap<>();

        <T> T get(Class<T> type) throws ReflectiveOperationException {
            Object instance = ready.get(type);
            if (instance == null) {
                var maker = type.getDeclaredConstructors()[0];
                Class<?>[] needs = maker.getParameterTypes();
                Object[] args = new Object[needs.length];
                for (int i = 0; i < needs.length; i++) {
                    args[i] = get(needs[i]);
                }
                maker.setAccessible(true);
                instance = maker.newInstance(args);
                ready.put(type, instance);     // TODO: not always
            }
            return type.cast(instance);
        }
    }

    static class Storage { }

    @Fresh static class Cart {
        final Storage storage;
        Cart(Storage storage) { this.storage = storage; }
    }

    public static void main(String[] args) throws Exception {
        Container box = new Container();
        Cart a = box.get(Cart.class);
        Cart b = box.get(Cart.class);
        System.out.println("storage is shared: "
                + (box.get(Storage.class) == box.get(Storage.class)));
        System.out.println("carts are different: " + (a != b));
        System.out.println("same storage in both carts: "
                + (a.storage == b.storage));
    }
}
```
```java solution
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.HashMap;
import java.util.Map;

public class Main {
    @Retention(RetentionPolicy.RUNTIME) @interface Fresh { }

    static class Container {
        private final Map<Class<?>, Object> ready = new HashMap<>();

        <T> T get(Class<T> type) throws ReflectiveOperationException {
            Object instance = ready.get(type);
            if (instance == null) {
                var maker = type.getDeclaredConstructors()[0];
                Class<?>[] needs = maker.getParameterTypes();
                Object[] args = new Object[needs.length];
                for (int i = 0; i < needs.length; i++) {
                    args[i] = get(needs[i]);
                }
                maker.setAccessible(true);
                instance = maker.newInstance(args);
                if (!type.isAnnotationPresent(Fresh.class)) {
                    ready.put(type, instance);
                }
            }
            return type.cast(instance);
        }
    }

    static class Storage { }

    @Fresh static class Cart {
        final Storage storage;
        Cart(Storage storage) { this.storage = storage; }
    }

    public static void main(String[] args) throws Exception {
        Container box = new Container();
        Cart a = box.get(Cart.class);
        Cart b = box.get(Cart.class);
        System.out.println("storage is shared: "
                + (box.get(Storage.class) == box.get(Storage.class)));
        System.out.println("carts are different: " + (a != b));
        System.out.println("same storage in both carts: "
                + (a.storage == b.storage));
    }
}
```
```output
storage is shared: true
carts are different: true
same storage in both carts: true
```
:::

## Summary

- A dependency container is a depth-first traversal of a graph whose edges are set by constructor parameters, with a map holding the finished objects.
- A cycle shows up on the current path of the traversal. A good error message shows the whole path, not just the last class.
- A test framework is a search for methods by annotation, a new object for each test, and a distinction between failures and errors.
- Together they let you replace a class's neighbours and test the class on its own. All the "magic" fits into about a hundred lines of reflection.
- Dependency injection through the constructor is always worthwhile; reach for a framework only when assembly has become a burden.

You have just looked behind the scenes of Java's most popular frameworks. In the next chapter we step out into the ecosystem around the language: how code is packaged, built, tested and logged in real projects.
