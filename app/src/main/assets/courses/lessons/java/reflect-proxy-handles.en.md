# Dynamic proxies and MethodHandle

There is an interface `Shop` with twenty methods. Your manager asks: "Log every call, its arguments and its result." From the chapter on composition you know the right technique, a decorator:

```java
class LoggingShop implements Shop {
    private final Shop target;

    public int price(String item) {
        System.out.println("price(" + item + ")");
        int result = target.price(item);
        System.out.println("  = " + result);
        return result;
    }
    // …and nineteen more just like it
}
```

The same pattern nineteen times over. And tomorrow they will ask for the same for the interfaces `Users`, `Orders` and `Mail`. You want to say: "*Whatever* method is called, do this." The language has no such syntax, but reflection does.

## An object nobody wrote

`Proxy.newProxyInstance` creates an object that implements the interfaces you specify. No class for it existed; the JVM manufactures one right now. Every call to any method ends up in one place, an **`InvocationHandler`**:

```text
 shop.price("tea")
        │
        ▼
 ┌─ $Proxy0 ───────────┐    ┌─ InvocationHandler ─────┐
 │ price(...)  ────────┼───▶│ invoke(proxy, method,   │
 │ add(...)    ────────┼───▶│        args)            │
 │ any other   ────────┼───▶│  before ▸ real ▸ after  │
 └─────────────────────┘    └───────────┬─────────────┘
                                        ▼
                                 the real Shop
```

Let us write a logger that suits *any* interface:

```java run
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;

public class Main {
    interface Shop {
        int price(String item);
        void order(String item, int count);
    }

    static class RealShop implements Shop {
        public int price(String item) { return item.length() * 10; }
        public void order(String item, int count) {
            if (count <= 0) throw new IllegalArgumentException("how many?");
        }
    }

    @SuppressWarnings("unchecked")
    static <T> T logged(Class<T> type, T target) {
        InvocationHandler handler = (proxy, method, args) -> {
            System.out.println("-> " + method.getName()
                    + Arrays.toString(args));
            try {
                Object result = method.invoke(target, args);
                System.out.println("<- " + result);
                return result;
            } catch (InvocationTargetException e) {
                System.out.println("!! " + e.getCause().getMessage());
                throw e.getCause();
            }
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(),
                new Class<?>[]{type}, handler);
    }

    public static void main(String[] args) {
        Shop shop = logged(Shop.class, new RealShop());
        int total = shop.price("tea") + shop.price("milk");
        System.out.println("total " + total);
        shop.order("tea", 2);
        try {
            shop.order("tea", 0);
        } catch (IllegalArgumentException e) {
            System.out.println("caught " + e.getMessage());
        }
    }
}
```
```output
-> price[tea]
<- 30
-> price[milk]
<- 40
total 70
-> order[tea, 2]
<- null
-> order[tea, 0]
!! how many?
caught how many?
```

Let us go over the most important points.

**The three arguments of `newProxyInstance`**: the loader in which the new class will appear, the list of interfaces, and the handler. Remember the first lesson of the chapter on the JVM: a class always belongs to somebody.

**`method.invoke(target, args)`** passes the call on to the real object. If you slip and write `method.invoke(proxy, args)`, the proxy calls itself, that calls the handler again, and so on until `StackOverflowError`.

**Unwrapping `InvocationTargetException`.** Without this the caller would receive not the `IllegalArgumentException` it expects but somebody else's wrapper. If the handler throws a checked exception that the interface method did not declare, the proxy wraps it in an `UndeclaredThrowableException`. If you see that name in a log, look for a handler that forgot to unwrap the cause.

> [!WARNING]
> For a method without parameters `args` is `null`, not an empty array. `Arrays.toString(null)` prints `null`, but `args.length` fails. Besides, `toString()`, `equals()` and `hashCode()` go through the handler as well. If you write `println(proxy)` in the handler, it calls `toString()` on the proxy, that is, itself.

:::quiz
Somebody added the line `System.out.println("proxy: " + proxy);` to the logging handler. What happens on the very first call to `shop.price("tea")`?
- [ ] `proxy: $Proxy0@…` is printed
- [ ] `proxy: null` is printed
- [ ] The compiler refuses: `proxy` is not of type `Shop`
- [x] `StackOverflowError`: `toString()` ends up in the same handler again
! The concatenation calls `proxy.toString()`, and the proxy passes that method to the handler too, which prints `proxy` again. The result is infinite recursion. Print `target` or the name of the method instead.
:::

## A cache by annotation

Now let us combine two lessons. An annotation marks the methods whose result may be remembered, and a proxy keeps the promise:

```java run
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Cached { }

    interface Weather {
        @Cached int forecast(String city);
        int now(String city);
    }

    static class Station implements Weather {
        public int forecast(String city) {
            System.out.println("  computing the forecast: " + city);
            return city.length() * 3;
        }
        public int now(String city) {
            System.out.println("  looking at the thermometer: " + city);
            return city.length();
        }
    }

    static Weather cached(Weather target) {
        Map<List<Object>, Object> cache = new HashMap<>();
        return (Weather) Proxy.newProxyInstance(
                Weather.class.getClassLoader(),
                new Class<?>[]{Weather.class},
                (proxy, method, args) -> {
                    boolean keep = method.isAnnotationPresent(Cached.class);
                    List<Object> key =
                            List.of(method, Arrays.asList(
                                    args == null ? new Object[0] : args));
                    if (keep && cache.containsKey(key)) {
                        return cache.get(key);
                    }
                    try {
                        Object result = method.invoke(target, args);
                        if (keep) cache.put(key, result);
                        return result;
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    public static void main(String[] args) {
        Weather weather = cached(new Station());
        System.out.println(weather.forecast("Lutsk"));
        System.out.println(weather.forecast("Lutsk"));
        System.out.println(weather.now("Lutsk"));
        System.out.println(weather.now("Lutsk"));
    }
}
```
```output
  computing the forecast: Lutsk
15
15
  looking at the thermometer: Lutsk
5
  looking at the thermometer: Lutsk
5
```

There is no second "computing the forecast", while the thermometer is read every time. The key of the cache is the pair "method and list of arguments". The name alone would not be enough: overloaded methods are all called the same. The annotation is on the *interface* method, because that is the one the handler receives.

## Transactions and the self-invocation trap

The best-known use of a proxy is `@Transactional` in Spring. Open a transaction before the method, commit it after, roll it back if there is an exception. And there is a mistake connected with it that almost everybody who uses Spring runs into sooner or later. Let us reproduce it in miniature:

```java run
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Transactional { }

    interface Bank {
        @Transactional void transfer(int sum);
        void payday();
    }

    static class SimpleBank implements Bank {
        public void transfer(int sum) {
            System.out.println("  transfer " + sum);
            if (sum > 1000) throw new IllegalStateException("limit");
        }
        public void payday() {
            transfer(500);             // that is, this.transfer(500)
        }
    }

    static Bank transactional(Bank target) {
        return (Bank) Proxy.newProxyInstance(
                Bank.class.getClassLoader(), new Class<?>[]{Bank.class},
                (proxy, method, args) -> {
                    boolean tx =
                            method.isAnnotationPresent(Transactional.class);
                    if (tx) System.out.println("BEGIN");
                    try {
                        Object result = method.invoke(target, args);
                        if (tx) System.out.println("COMMIT");
                        return result;
                    } catch (InvocationTargetException e) {
                        if (tx) System.out.println("ROLLBACK");
                        throw e.getCause();
                    }
                });
    }

    public static void main(String[] args) {
        Bank bank = transactional(new SimpleBank());
        bank.transfer(100);
        try {
            bank.transfer(5000);
        } catch (IllegalStateException e) {
            System.out.println("error: " + e.getMessage());
        }
        bank.payday();
    }
}
```
```output
BEGIN
  transfer 100
COMMIT
BEGIN
  transfer 5000
ROLLBACK
error: limit
  transfer 500
```

The last transfer was carried out **without a transaction**, although the method is honestly marked. Why? The proxy is a separate object that stands *in front of* the real one. The call to `payday()` passed through it, but then `SimpleBank` turned to `this`, that is, to itself, bypassing the door:

```text
 main ──▶ [ proxy ] ───▶ payday() ─┐
                        transfer()◀┘   this: past the proxy
```

Now you understand this not as an odd quirk of Spring but as an inevitable consequence of the design. The cures follow from it too: move `transfer` into another object, or call it through the proxy.

> [!NOTE]
> The standard `Proxy` can implement only *interfaces*. For an ordinary class, libraries (Byte Buddy, CGLIB) generate a *subclass* on the fly and override its methods. That is why `final` classes and `final` methods are beyond them: they cannot be overridden. Spring Boot goes this way by default too, but the self-invocation trap does not go away: the generated subclass likewise passes the call to a separate real object.

:::quiz
The methods `a()` and `b()` of one class are marked `@Cached`, and the cache is implemented with a proxy. Outside code calls `service.a()`, which calls `b()` internally. For which method does the cache work?
- [ ] For both
- [x] Only for `a()`
- [ ] Only for `b()`
- [ ] For neither: nested calls cancel caching
! The call to `a()` came from outside, through the proxy. But `b()` was called through `this`, on the real object, and the handler never found out about it.
:::

## MethodHandle: a pointer to a method

Reflection was created for *looking at* classes, and calling a method is a side skill. The arguments are wrapped in an array, primitives are boxed, access is checked on each call. Java 7 added a tool made precisely for calls: **`MethodHandle`**. It is a typed pointer to a method, a constructor or a field, which the JIT can inline.

```java run jvm
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class Main {
    static int add(int a, int b) { return a + b; }

    public static void main(String[] args) throws Throwable {
        MethodHandles.Lookup lookup = MethodHandles.lookup();

        MethodHandle length = lookup.findVirtual(String.class,
                "length", MethodType.methodType(int.class));
        MethodHandle add = lookup.findStatic(Main.class, "add",
                MethodType.methodType(int.class, int.class, int.class));

        System.out.println((int) length.invokeExact("blossom"));
        System.out.println((int) add.invokeExact(2, 3));
        System.out.println(length.type() + " " + add.type());
    }
}
```
```output
7
5
(String)int (int,int)int
```

Three new concepts:

- A **`Lookup`** is an identity card. It remembers *who* created it and sees exactly what that class sees, private methods included. Access is checked once, at lookup. When you hand your `Lookup` to somebody, you hand over your rights as well.
- A **`MethodType`** describes the signature: first the result type, then the parameters.
- **The receiver object becomes the first parameter.** That is why `length` has the type `(String)int`, although the method has no parameters.

### Exact down to the type

`invokeExact` demands that the types in the call *match precisely*, the result type included. The compiler does not help here, but the JVM will check:

```java run jvm
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.WrongMethodTypeException;

public class Main {
    public static void main(String[] args) throws Throwable {
        MethodHandle max = MethodHandles.lookup().findStatic(Math.class,
                "max", MethodType.methodType(
                        long.class, long.class, long.class));

        System.out.println((long) max.invokeExact(3L, 8L));
        try {
            System.out.println((long) max.invokeExact(3, 8));
        } catch (WrongMethodTypeException e) {
            System.out.println("an int is not a long");
        }
        System.out.println((long) max.invoke(3, 8));   // adapts
    }
}
```
```output
8
an int is not a long
8
```

The gentler `invoke` converts the types by Java's usual rules. It is this strictness that makes `invokeExact` fast: there is nothing to convert, only the bare call remains.

### Building from parts

Handles can be combined without writing a single class: bind an argument, change the order, attach processing before or after.

```java run jvm
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class Main {
    static String shout(String s) { return s + "!"; }

    public static void main(String[] args) throws Throwable {
        var lookup = MethodHandles.lookup();
        var text = MethodType.methodType(String.class, String.class);

        MethodHandle concat =
                lookup.findVirtual(String.class, "concat", text);
        MethodHandle hello = concat.bindTo("Hello, ");
        MethodHandle shout = lookup.findStatic(Main.class, "shout", text);
        MethodHandle greeting =
                MethodHandles.filterReturnValue(hello, shout);

        System.out.println((String) greeting.invokeExact("Marko"));
        System.out.println(greeting.type());
    }
}
```
```output
Hello, Marko!
(String)String
```

We have obtained a new "function" without a lambda and without a class. For application code lambdas are more convenient, but authors of programming languages and libraries build everything else out of such parts.

| | `Method` | `MethodHandle` |
|---|---|---|
| What for | to look at and call | only to call |
| Access check | on the call | at lookup |
| Arguments | an `Object[]` array | the real types |
| An error in the method | wrapped in `InvocationTargetException` | flies as it is |
| Annotations, parameter names | yes | no |
| Speed | good | like a direct call, if the handle is in a `static final` |

Interestingly, since Java 18 `Method.invoke` itself has been built on `MethodHandle` inside.

## invokedynamic: a call decided later

Until now all the calls in bytecode were fixed: the class file records which method of which class to call. That was enough for Java, but not for the dynamic languages on the JVM (JRuby, Groovy). There, what `a + b` means is known only at run time. For their sake a fifth call instruction was added, **`invokedynamic`**:

```text
 first time:   invokedynamic ─▶ bootstrap: "what do we do here?"
                                     │
                                     ▼
                              CallSite with a MethodHandle
 ever after:   invokedynamic ─────────▶ that MethodHandle
```

When the instruction runs for the first time, the JVM calls the **bootstrap method** specified in the class. That method decides once where the call should lead and returns a `CallSite` with a handle. From then on the JVM goes straight there, and the JIT can inline everything.

Later it turned out that this mechanism is useful to Java itself. You use it every day:

- **Lambdas.** `list.forEach(x -> …)` does not create a separate `.class` file at compile time. The bytecode contains `invokedynamic`, and the JVM makes the class for the lambda on first execution.
- **Concatenation.** `"price: " + price` has been `invokedynamic` too since Java 9. The compiler says "join this", and *how exactly* to join it is decided by the library. Old programs get faster on a new JVM without being recompiled.
- **`switch` on types** and the methods of a `record` (`equals`, `hashCode`, `toString`).

You can get your hands on a `CallSite` too. Let us take the mutable variety, whose handle may be swapped on the fly:

```java run jvm
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;

public class Main {
    static String slow(int x) { return "slowly " + x * x; }
    static String fast(int x) { return "quickly " + x * x; }

    public static void main(String[] args) throws Throwable {
        var lookup = MethodHandles.lookup();
        var type = MethodType.methodType(String.class, int.class);

        MutableCallSite site = new MutableCallSite(
                lookup.findStatic(Main.class, "slow", type));
        MethodHandle call = site.dynamicInvoker();

        System.out.println((String) call.invokeExact(7));
        site.setTarget(lookup.findStatic(Main.class, "fast", type));
        System.out.println((String) call.invokeExact(7));
    }
}
```
```output
slowly 49
quickly 49
```

The same line made the call, yet something different ran. This is exactly how a dynamic language starts with a general slow path and, once it has learnt the real types, switches to a fast one.

> [!DEEP]
> A relative of `MethodHandle` is `VarHandle`, which we met in the chapter on multithreading. The first points to a method, the second to a variable, and adds modes of memory access: volatile, acquire/release, compareAndSet. Both are obtained through the same `Lookup`.

On Android `MethodHandle` is available since version 8, D8 mostly turns lambdas into ordinary classes at build time, and dynamic proxies have worked from the very beginning. Retrofit, for instance, is built on them there: you describe a network service as an interface with annotations, and `Proxy` creates the implementation.

:::quiz
Why was the bytecode of the concatenation `"a" + b` moved to `invokedynamic`, although the old way with `StringBuilder` worked?
- [ ] `StringBuilder` was marked as deprecated
- [x] The JVM now chooses the way of joining at run time, and it can be improved without recompiling programs
- [ ] `invokedynamic` is always faster than an ordinary method call
- [ ] There is no other way to join a string with a number
! Previously the compiler wrote one particular recipe into the class file for good. Now only the intention is there, and the recipe comes from the library of whichever JVM the program runs on. The instruction itself gives no magical speed, and `StringBuilder` is alive and well.
:::

:::exercise Try again if it fails
Write a method `retrying` that wraps a service in a proxy. The annotation `@Retry(times = N)` on an interface method means: if the method threw an exception, try again, but make no more than `N` attempts in total. Methods without the annotation are called once.

- After each failure print `attempt K: ` and the message of the *real* exception, where `K` starts from 1.
- If all the attempts are used up, throw the real exception of the last one.

@hint The number of attempts: `retry == null ? 1 : retry.times()`, where `retry = method.getAnnotation(Retry.class)`.
@hint Catch `InvocationTargetException` and take `getCause()`.
@hint A convenient loop: `for (int k = 1; ; k++)`, where the `catch`, after printing, has `if (k >= times) throw e.getCause();`.

```java starter
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Proxy;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry { int times(); }

    interface Net {
        @Retry(times = 3) String load(String page);
        String ping();
    }

    static class FlakyNet implements Net {
        private int calls;
        public String load(String page) {
            if (++calls % 3 != 0) throw new IllegalStateException("dropped");
            return "page " + page;
        }
        public String ping() { throw new IllegalStateException("silence"); }
    }

    static Net retrying(Net target) {
        return (Net) Proxy.newProxyInstance(Net.class.getClassLoader(),
                new Class<?>[]{Net.class},
                (proxy, method, args) -> "TODO");
    }

    public static void main(String[] args) {
        Net net = retrying(new FlakyNet());
        System.out.println(net.load("home"));
        try {
            net.ping();
        } catch (IllegalStateException e) {
            System.out.println("giving up: " + e.getMessage());
        }
    }
}
```
```java solution
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry { int times(); }

    interface Net {
        @Retry(times = 3) String load(String page);
        String ping();
    }

    static class FlakyNet implements Net {
        private int calls;
        public String load(String page) {
            if (++calls % 3 != 0) throw new IllegalStateException("dropped");
            return "page " + page;
        }
        public String ping() { throw new IllegalStateException("silence"); }
    }

    static Net retrying(Net target) {
        return (Net) Proxy.newProxyInstance(Net.class.getClassLoader(),
                new Class<?>[]{Net.class},
                (proxy, method, args) -> {
                    Retry retry = method.getAnnotation(Retry.class);
                    int times = retry == null ? 1 : retry.times();
                    for (int k = 1; ; k++) {
                        try {
                            return method.invoke(target, args);
                        } catch (InvocationTargetException e) {
                            Throwable cause = e.getCause();
                            System.out.println("attempt " + k + ": "
                                    + cause.getMessage());
                            if (k >= times) throw cause;
                        }
                    }
                });
    }

    public static void main(String[] args) {
        Net net = retrying(new FlakyNet());
        System.out.println(net.load("home"));
        try {
            net.ping();
        } catch (IllegalStateException e) {
            System.out.println("giving up: " + e.getMessage());
        }
    }
}
```
```output
attempt 1: dropped
attempt 2: dropped
page home
attempt 1: silence
giving up: silence
```
:::

## Summary

- A dynamic proxy implements an interface on the fly and directs every call to one `InvocationHandler`. Logging, caching, retries and transactions are written once for everybody.
- In the handler, unwrap `InvocationTargetException`, remember that `args` may be `null`, and leave `proxy` itself alone.
- A call through `this` bypasses the proxy. Hence the `@Transactional` trap.
- `MethodHandle` is a typed pointer to a method: access is checked at lookup, and the JIT can inline the call.
- `invokedynamic` postpones the decision about the target of a call until its first execution. Lambdas and string concatenation rest on it.

Now we have reflection, annotations and proxies, all the parts from which the big frameworks are made. It remains to assemble one of our own.
