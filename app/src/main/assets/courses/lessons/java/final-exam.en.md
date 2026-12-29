# Final exam

More than a hundred and sixty lessons are behind you. Here are thirty-four questions and four problems from every part of the course. There is no hurry, and peeking at your notes is allowed, but I advise you to run the code from the questions only *after* answering: what counts is what you can predict yourself.

A wrong answer costs nothing; it shows which lesson is worth rereading. There is an explanation everywhere, and it is worth reading even when you guessed right.

## The language and numbers

```java
int views = Integer.MAX_VALUE;
long next = views + 1;
System.out.println(next);
```

:::quiz
What will this fragment print?
- [ ] 2147483648
- [x] -2147483648
- [ ] Nothing, there will be an `ArithmeticException`
- [ ] Nothing, the compiler will notice the overflow
! Both operands have the type `int`, so the addition is done in `int` and wraps around. The conversion to `long` happens afterwards, with a number that is already spoilt. `views + 1L` will help, and `Math.addExact` will make the trouble loud.
:::

:::quiz
Which of these expressions give `true`? Mark them all.
- [ ] `0.1 + 0.2 == 0.3`
- [x] `0.0 == -0.0`
- [ ] `Double.NaN == Double.NaN`
- [x] `Double.valueOf(Double.NaN).equals(Double.NaN)`
! Under IEEE 754 the two zeros are equal, while `NaN` equals nothing, not even itself. The method `equals` behaves differently on purpose: it compares bit representations, so that `NaN` can be found in a `HashSet`. And 0.1 and 0.2 are already rounded, so their sum lands on a neighbour of the number 0.3.
:::

:::quiz
What does `(1 << 33) + (-1 >>> 28)` equal?
- [ ] 8589934592 + 15
- [ ] −1, because shifting a negative number keeps the sign
- [ ] 0 + 15 = 15, because the one was pushed out
- [x] 2 + 15 = 17
! For an `int` the shift distance is taken modulo 32, so `1 << 33` is `1 << 1`. And `>>>` fills with zeros: of 32 ones four are left, that is, 15. It is `>>` that would have kept the sign.
:::

```java
Object o = true ? 1 : 2.0;
System.out.println(o);
```

:::quiz
What will this print?
- [ ] 1
- [x] 1.0
- [ ] true
- [ ] A compilation error: the branches have different types
! The ternary operator is an expression with a single type. If the branches are numeric and different, numeric promotion applies, and `1` becomes `1.0` before it is boxed into an `Object`. With `if`/`else` you would get plain `1`.
:::

```java
String full = "java";
final String a = "ja";
String b = "ja";
System.out.println((full == a + "va") + " " + (full == b + "va"));
```

:::quiz
What will this code print?
- [ ] true true
- [ ] false false
- [x] true false
- [ ] false true
! `a` is a compile-time constant, so the compiler glued `a + "va"` together itself, and the string comes from the pool. `b` is not `final`, so the concatenation happens at run time and creates a new object. The conclusion is not to write `final` everywhere but to compare strings with `equals`.
:::

```java
static void change(List<String> list) {
    list.add("x");
    list = new ArrayList<>();
    list.add("y");
}
```

:::quiz
The method was called with an empty list. What is in that list after the call?
- [ ] Nothing
- [ ] `[y]`
- [ ] `[x, y]`
- [x] `[x]`
! Java passes a copy of the reference. As long as the copy points to the same list, changes are visible to everyone, so `x` was added. The assignment `list = …` redirected only the local copy, and `y` went into a list nobody outside knows about.
:::

## Objects and types

```java
class Parent {
    Parent() { hello(); }
    void hello() { System.out.println("parent"); }
}
class Child extends Parent {
    private String name = "Olenka";
    @Override void hello() { System.out.println(name); }
}
```

:::quiz
What will `new Child()` print?
- [ ] parent
- [ ] Olenka
- [x] null
- [ ] Nothing, there will be a `NullPointerException`
! The parent's constructor runs first, and the call to `hello` is dynamic and lands in `Child`. The field `name` has not been initialised yet and holds the default value. Hence the rule: do not call methods that can be overridden from a constructor.
:::

:::quiz
An object was put into a `HashSet`, and then a field that takes part in `hashCode` was changed. What happens to `contains` for that very object?
- [ ] It returns `true`: it is the same object, after all
- [x] Most likely `false`, although `size()` still counts it
- [ ] The set itself moves it to the right bucket
- [ ] A `ConcurrentModificationException` is thrown
! The bucket was chosen by the old hash, while the search goes by the new one. The object lies in the set, but it cannot be found, nor removed. Keys have to be immutable, and the simplest way is to make them a `record` of immutable fields.
:::

:::quiz
`record Route(int[] points) { }`. Why does `new Route(new int[]{1}).equals(new Route(new int[]{1}))` give `false`?
- [ ] Records are always compared by address
- [ ] `hashCode` should have been declared
- [ ] The arrays have different element types
- [x] The generated `equals` compares fields with their own `equals`, and for an array that compares addresses
! The record compared its components honestly, but an array does not override `equals`. Either take a `List<Integer>`, which is compared by content, or write an `equals` with `Arrays.equals`. The other flaw of such a record is that the array can be changed from outside.
:::

:::quiz
Why is a `switch` over a `sealed` interface written *without* `default`?
- [ ] With `default` it runs slower
- [x] When a new subtype is added, the compiler will show every place where it was forgotten
- [ ] `default` is forbidden together with record patterns
- [ ] To allow the value `null`
! Without `default` the compiler itself checks exhaustiveness. A branch "for everything else" switches this check off, and a new subtype will quietly end up in the wrong place. The value `null` is accepted only by an explicit `case null`.
:::

:::quiz
The state of an order is stored in a file as `status.ordinal()`. A new state `RESERVED` was inserted into the `enum` between `NEW` and `PAID`. What happens to the old files?
- [ ] Nothing: a number is fixed to its constant forever
- [ ] The program will not compile until the files are updated
- [ ] Reading will fail with an `IllegalArgumentException`
- [x] Paid orders will quietly become reserved
! `ordinal` is just a place in the list. `PAID` had the number 1, now `RESERVED` has it, and nobody warned the old files. Store `name()` or a code of your own, declared as a parameter of the constant. An `IllegalArgumentException` is thrown by `valueOf` when there is no such name, which is actually better than a silent substitution.
:::

:::quiz
A method moves elements from one list to another. Which signature is the most flexible and safe?
- [ ] `<T> void copy(List<T> from, List<T> to)`
- [x] `<T> void copy(List<? extends T> from, List<? super T> to)`
- [ ] `<T> void copy(List<? super T> from, List<? extends T> to)`
- [ ] `void copy(List<Object> from, List<Object> to)`
! PECS: you take from a source (`extends`) and put into a destination (`super`). The first signature will not let you move a `List<Integer>` into a `List<Number>`. The third has the roles mixed up: from a list of `? super T` you get only `Object`, and you cannot put anything into `? extends T`. The last one accepts nothing but exactly `List<Object>`.
:::

:::quiz
Why is `100 == 100` for two variables of type `Integer` often `true`, while `1000 == 1000` for the same variables is usually `false`?
- [x] Autoboxing takes objects from a cache for −128…127 and creates new ones outside it
- [ ] Numbers above 127 are stored differently
- [ ] The compiler compares small numbers by value and large ones by address
- [ ] 1000 does not fit into an `Integer`
! In both cases addresses are compared. For small numbers `Integer.valueOf` returns the same object from the cache. Compare wrappers with `equals`, and you can forget about the cache.
:::

## Exceptions, errors, memory

```java
static int answer() {
    try {
        throw new IllegalStateException("trouble");
    } finally {
        return 7;
    }
}
```

:::quiz
What happens when `answer()` is called?
- [ ] An `IllegalStateException` is thrown
- [ ] It does not compile: `return` in `finally` is forbidden
- [x] The method returns 7, and the exception vanishes without a trace
- [ ] It returns 7, and the exception becomes suppressed
! `finally` finished with a `return` of its own, and that cancelled the exception already in flight. Suppressed exceptions are created only by try-with-resources. At most the compiler will give a warning. Never `return` from `finally`.
:::

:::quiz
In `try (var a = open("A"); var b = open("B"))` the body threw an exception X, and `close()` of resource B also threw an exception Y. What does the caller get?
- [ ] Y, because it is the last one. Resource A is not closed
- [ ] X, and Y disappears
- [ ] Both, one after the other
- [x] X, with Y in its list of suppressed exceptions. Resource A is closed too
! Closing goes in reverse order and does not stop because of an error. The first exception stays the main one, and the rest are available through `getSuppressed()`. The old `finally` with a manual `close` would indeed have lost X.
:::

:::quiz
In which situation does catching an `OutOfMemoryError` really make sense?
- [ ] When the heap was slowly filled by a map that only grows
- [ ] Always: it is enough to call `System.gc()` and try again
- [x] When one large array, whose size was set by the user, could not be allocated
- [ ] Never: an `Error` cannot be caught
! A refusal of one large allocation leaves the heap almost free: you can say "the file is too large" and live on. But if the memory was eaten up crumb by crumb, any thread may fall at any place, and after that the state is unreliable. The garbage collector had already run before you, otherwise there would have been no error.
:::

:::quiz
Two objects refer to each other, and nobody else refers to them. What will become of them?
- [ ] They will stay forever, and that is what a memory leak is
- [x] The garbage collector will remove both
- [ ] They will be removed only after `a.other = null`
- [ ] They will be removed, but only if they have a `finalize`
! HotSpot and ART do not count references; they look for what is reachable from the roots: stacks, static fields. A ring to which no road leads is garbage. A real leak in Java looks different: there *is* a road, from a static map for example, but the object is no longer of any use.
:::

## Collections, streams, time

:::quiz
You need a cache for 100 elements that throws out the one that has not been accessed for the longest time. What will do the job straight away?
- [ ] A `TreeMap` with time as the key
- [ ] A `HashMap` from which a random element is removed
- [x] A `LinkedHashMap` with `accessOrder = true` and `removeEldestEntry`
- [ ] A `PriorityQueue` of size 100
! In this mode a `LinkedHashMap` moves an element to the end of the list on every access, so the oldest one is always first. A `TreeMap` is ordered by its key, while we need to search by the entry's address. In a priority queue the search is linear.
:::

```java
Stream.of(5, 8, 3, 10)
        .filter(x -> { System.out.print("f" + x + " "); return x % 2 == 0; })
        .map(x -> { System.out.print("m" + x + " "); return x * 10; })
        .findFirst();
```

:::quiz
What will this pipeline print?
- [ ] `f5 f8 f3 f10 m8 m10`
- [ ] `f5 f8 f3 f10 m8`
- [x] `f5 f8 m8`
- [ ] Nothing, because `findFirst` does not print
! Elements go down the pipeline one at a time, not operation by operation. The first even number made it to the end, and `findFirst` stopped the work. It never got as far as 3 and 10.
:::

:::quiz
What is wrong with `config.orElse(loadFromNetwork())`, where `config` is a non-empty `Optional`?
- [ ] It returns the value from the network instead of the one it has
- [x] The network request is carried out although its result is not needed
- [ ] It does not compile, because a `Supplier` is required
- [ ] Nothing, the request will be postponed
! Arguments are evaluated before the method is called, always. The one that can postpone the work is `orElseGet(() -> loadFromNetwork())`, which takes the recipe and not the dish. It is the same thought as with lazy log messages.
:::

:::quiz
Why does a `HashMap` stay fast even if a heap of keys has landed in one bucket?
- [ ] It immediately recalculates `hashCode` in a different way
- [ ] The extra keys are discarded
- [ ] Searching a list takes constant time anyway
- [x] A long bucket turns into a balanced tree, and the search becomes logarithmic
! When a bucket holds more than eight elements and the table is already large enough, the list becomes a red-black tree. It works best if the keys are also `Comparable`. This is insurance against poor hashes and deliberately crafted ones, not a replacement for a good `hashCode`.
:::

:::quiz
A server stores when a user *last logged in*. The users live all over the world. Which type should you choose?
- [ ] `LocalDateTime`
- [x] `Instant`
- [ ] A `String` in the format `22.12.2026 09:15`
- [ ] `LocalDate`
! The event happened at one particular moment, common to everyone, and that is an `Instant`. `atZone` will help you show it to each person in their own zone. A `LocalDateTime` does not know the zone, so 09:15 in Kyiv and 09:15 in Tokyo cannot be told apart. It is the right choice for plans like "a meeting at 9:00 local time".
:::

```java
int total = 0;
for (int price : prices) total += price;
prices.forEach(price -> total += price);
```

:::quiz
What will the compiler say about this fragment?
- [ ] All is well, `total` will double
- [ ] An error in the second line: `total` has to be declared inside the loop
- [x] An error in the third line: a lambda cannot change a local variable
- [ ] It will warn about a race condition but compile
! A lambda receives a copy of a local variable's value, so the variable has to be effectively final. A lambda may outlive the method, whose frame will vanish from the stack together with its variables. An ordinary loop runs in the method itself, and it is allowed to change `total`. In streams there are `sum()` and `reduce` for this.
:::

## Input, output and the network

:::quiz
A client called `out.write` twice, with 100 bytes each time. The server called `in.read(buffer)` once with a buffer of 1000. How many bytes may it receive?
- [ ] Exactly 100, the first message
- [ ] Exactly 200
- [x] Anything from 1 to 200
- [ ] 1000, the rest filled with zeros
! TCP is a stream of bytes without any boundaries. The data may have been glued together, or it may have been split. So the protocol itself defines where a message ends: a length up front or a separator. And `readFully` or `readNBytes` keep reading until they have as much as is needed.
:::

:::quiz
The Ukrainian word "Їжак" (hedgehog) was written to a file in UTF-8 and read back as ISO-8859-1. How many characters will the string have?
- [ ] 4
- [x] 8
- [ ] 2
- [ ] An exception because of the wrong encoding
! Every Ukrainian letter takes two bytes in UTF-8, and ISO-8859-1 turns each byte into a separate character. You get eight strange characters and not a single error. Always state the encoding explicitly, on both sides.
:::

## Multithreading

:::quiz
The field `volatile int hits` is incremented by ten threads with `hits++`. What is missing?
- [ ] Nothing: `volatile` makes the action atomic
- [ ] Visibility: the threads may not see the changes
- [ ] The field should also be made `static`
- [x] Atomicity: `hits++` is a read, an addition and a write
! `volatile` guarantees that everyone sees the fresh value, but another thread has time to step in between the read and the write, and one increment is lost. You need an `AtomicInteger`, a `LongAdder` or a lock.
:::

:::quiz
Why is `wait()` called in a loop `while (!condition)` and not in an `if (!condition)`? Mark all the correct reasons.
- [x] A thread may wake up without any `notify`
- [x] While it was getting the monitor back, another thread could have changed the condition
- [ ] `if` is not allowed inside `synchronized`
- [ ] `while` gives up the monitor faster
! Waking up means only "check again". The specification allows spurious wake-ups, and after `notifyAll` everyone wakes up, but only the first will get anything. The same goes for `Condition.await`.
:::

:::quiz
A transfer takes the locks of two accounts, and opposite transfers sometimes hang. What really saves you from deadlock? Mark all the correct answers.
- [ ] Replacing `synchronized` with a `ReentrantLock` and `lock()`
- [x] Having all threads take the locks in the same order, by account number for example
- [ ] Declaring the balances `volatile`
- [x] Taking the second lock with `tryLock` and a time limit, and if that fails, releasing the first and trying again
! A deadlock needs a ring in which everyone holds their own and waits for someone else's. A single order does not let the ring close, and `tryLock` does away with waiting forever (the pause before a retry is made random, so that the threads do not get in each other's way again and again). `ReentrantLock.lock()` waits just as eternally as `synchronized`, and `volatile` is about visibility, not about locks.
:::

:::quiz
A pool was created as `new ThreadPoolExecutor(2, 10, 60, SECONDS, new LinkedBlockingQueue<>())`. 1000 long tasks arrived. How many threads will be working?
- [ ] 10
- [ ] 1000
- [x] 2
- [ ] At first 2, and 10 a minute later
! Beyond `corePoolSize` a pool grows only when the queue is *full*, and this queue is unbounded. The other 998 tasks will wait in memory. For the maximum to make sense, the queue is bounded, and you decide what to do with rejections.
:::

:::quiz
`findUser(id)` and `loadOrders(user)` both return a `CompletableFuture`. How do you get a `CompletableFuture<List<Order>>`?
- [ ] `findUser(id).thenApply(this::loadOrders)`
- [x] `findUser(id).thenCompose(this::loadOrders)`
- [ ] `findUser(id).join().thenCompose(this::loadOrders)`
- [ ] `findUser(id).thenAccept(this::loadOrders)`
! `thenCompose` unfolds the nesting, like `flatMap` in streams. With `thenApply` you get a `CompletableFuture<CompletableFuture<List<Order>>>`. `thenAccept` returns no result at all. And `join` would block the thread, and what it returns is a user, which has no `thenCompose`.
:::

:::quiz
A server creates a virtual thread for every request, while the database can stand 20 connections. What is the right way to limit the load on the database?
- [ ] Make a pool of 20 virtual threads for all requests
- [ ] Do nothing: virtual threads are light
- [ ] Lower the priority of the virtual threads
- [x] Put a `Semaphore` with 20 permits around the calls to the database
! It is the scarce resource that has to be limited, not the threads. A pool of 20 threads would also slow down the requests that do not need the database. Light threads do not make the database light: a thousand simultaneous requests will bring it down. The priority of virtual threads cannot be changed.
:::

## Tools and security

:::quiz
You declared an annotation of your own, `@Command`, without `@Retention`. Why is `method.isAnnotationPresent(Command.class)` always `false`?
- [x] By default an annotation gets into the class file but is not available at run time
- [ ] Reflection sees only the standard annotations
- [ ] The compiler removes it, that is the `SOURCE` level
- [ ] The method has to be `public`
! The default level is `CLASS`. For reflection to see an annotation, it needs `@Retention(RetentionPolicy.RUNTIME)`. The `SOURCE` level has to be stated separately, as is done in `@Override`.
:::

:::quiz
How should users' passwords be stored?
- [ ] Encrypted with AES, with the key placed in the code
- [ ] `SHA-256(password)`: it cannot be unrolled back
- [x] As a slow hash (Argon2, bcrypt, PBKDF2) with a random salt for each user
- [ ] In Base64, so that the text cannot be seen in the database
! A fast hash can be tried billions of times a second, and without a salt identical passwords are visible at once. Encryption is reversible: whoever stole the key has everything. Base64 is no protection at all, only a different notation.
:::

:::quiz
A `NoSuchMethodError` has appeared on a server, although the project compiles without a single error. What should you check first?
- [ ] Whether an `import` was forgotten
- [x] Whether another version of the same library is on the classpath
- [ ] Whether there is enough memory
- [ ] Whether the method is private
! The compiler saw one version of the library, and the JVM loaded another that does not have the method. `mvn dependency:tree` or `gradle dependencies` will help, and so will `getCodeSource()` in the program itself. A forgotten import would not have got through compilation, and a private method would have given an `IllegalAccessError`.
:::

## Four problems

:::exercise The most frequent words
The method `top(String text, int n)` returns the `n` most frequent words as strings of the form `word count`. A word is a sequence of letters (accented ones included) and apostrophes. Case does not matter; print everything in lower case. The more frequent come first, and words with the same count go in ascending order as `compareTo` compares them (so `é`, whose code is larger, ends up after `z`).

@hint `split("[^\\p{L}']+")` will help you divide the text, but empty pieces have to be discarded.
@hint `Collectors.groupingBy(w -> w, Collectors.counting())` will do the counting.
@hint The order: `Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())`.

```java starter
import java.util.*;
import java.util.stream.*;

public class Main {
    static List<String> top(String text, int n) {
        return List.of();       // TODO
    }

    public static void main(String[] args) {
        String text = """
                Cat sleeps. Cat eats, dog watches.
                Dog dreams of éclair, but cat isn't sharing:
                éclair isn't for dogs!""";
        top(text, 4).forEach(System.out::println);
    }
}
```
```java solution
import java.util.*;
import java.util.stream.*;

public class Main {
    static List<String> top(String text, int n) {
        Map<String, Long> counts = Arrays
                .stream(text.toLowerCase(Locale.ROOT)
                        .split("[^\\p{L}']+"))
                .filter(w -> !w.isEmpty())
                .collect(Collectors.groupingBy(
                        w -> w, Collectors.counting()));
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue()
                        .reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(n)
                .map(e -> e.getKey() + " " + e.getValue())
                .toList();
    }

    public static void main(String[] args) {
        String text = """
                Cat sleeps. Cat eats, dog watches.
                Dog dreams of éclair, but cat isn't sharing:
                éclair isn't for dogs!""";
        top(text, 4).forEach(System.out::println);
    }
}
```
```output
cat 3
dog 2
isn't 2
éclair 2
```
:::

:::exercise Free time
You are given the busy intervals of a day in minutes since midnight, in any order, and they may overlap. The method `free(List<Slot> busy, int from, int to)` returns the free intervals between `from` and `to` in order. Do not return empty intervals. The printing is ready.

@hint Sort the busy ones by their start and go from left to right.
@hint Keep a variable `cursor`, the moment up to which everything has been accounted for. At first it is `from`.
@hint If an interval begins after `cursor`, the time between them is free. Then `cursor` becomes the larger of itself and the end of the interval. Do not forget the tail up to `to`, and do not go beyond it.

```java starter
import java.util.*;

public class Main {
    record Slot(int begin, int end) {
        @Override
        public String toString() {
            return time(begin) + "-" + time(end);
        }
        private static String time(int m) {
            return m / 60 + (m % 60 < 10 ? ":0" : ":") + m % 60;
        }
    }

    static List<Slot> free(List<Slot> busy, int from, int to) {
        return List.of();       // TODO
    }

    public static void main(String[] args) {
        List<Slot> busy = List.of(
                new Slot(780, 840), new Slot(540, 600),
                new Slot(570, 660), new Slot(1070, 1200),
                new Slot(660, 675), new Slot(580, 590));
        System.out.println(free(busy, 540, 1080));
        System.out.println(free(busy, 480, 560));
        System.out.println(free(List.of(), 0, 60));
        System.out.println(free(List.of(new Slot(0, 99)), 10, 60));
    }
}
```
```java solution
import java.util.*;

public class Main {
    record Slot(int begin, int end) {
        @Override
        public String toString() {
            return time(begin) + "-" + time(end);
        }
        private static String time(int m) {
            return m / 60 + (m % 60 < 10 ? ":0" : ":") + m % 60;
        }
    }

    static List<Slot> free(List<Slot> busy, int from, int to) {
        List<Slot> sorted = new ArrayList<>(busy);
        sorted.sort(Comparator.comparingInt(Slot::begin));
        List<Slot> result = new ArrayList<>();
        int cursor = from;
        for (Slot slot : sorted) {
            if (slot.begin() >= to) break;
            if (slot.begin() > cursor) {
                result.add(new Slot(cursor, slot.begin()));
            }
            cursor = Math.max(cursor, slot.end());
        }
        if (cursor < to) result.add(new Slot(cursor, to));
        return result;
    }

    public static void main(String[] args) {
        List<Slot> busy = List.of(
                new Slot(780, 840), new Slot(540, 600),
                new Slot(570, 660), new Slot(1070, 1200),
                new Slot(660, 675), new Slot(580, 590));
        System.out.println(free(busy, 540, 1080));
        System.out.println(free(busy, 480, 560));
        System.out.println(free(List.of(), 0, 60));
        System.out.println(free(List.of(new Slot(0, 99)), 10, 60));
    }
}
```
```output
[11:15-13:00, 14:00-17:50]
[8:00-9:00]
[0:00-1:00]
[]
```
:::

:::exercise Compute exactly once
A computation is expensive, and many threads ask for it at the same time. Write a class `Memo<K, V>` with a method `get(K key)` that calls the function exactly once for each key, even if the first requests arrived together: the others have to wait and receive the finished result.

Eight threads ask a hundred times each for the squares of the numbers 0…9. The program prints the sum of all the answers and the number of real computations.

@hint `if (!map.containsKey(k)) map.put(…)` will not do: another thread has time to slip in between the two actions.
@hint Look at what `computeIfAbsent` promises in `ConcurrentHashMap`.

```java starter jvm
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;

public class Main {
    static class Memo<K, V> {
        private final Function<K, V> function;
        Memo(Function<K, V> function) { this.function = function; }

        V get(K key) {
            return function.apply(key);     // TODO
        }
    }

    public static void main(String[] args) throws Exception {
        var computed = new AtomicInteger();
        var memo = new Memo<Integer, Integer>(x -> {
            computed.incrementAndGet();
            return x * x;
        });
        var sum = new LongAdder();
        var pool = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) {
            pool.submit(() -> {
                for (int i = 0; i < 100; i++) sum.add(memo.get(i % 10));
            });
        }
        pool.shutdown();
        pool.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println("sum " + sum.sum());
        System.out.println("computations " + computed.get());
    }
}
```
```java solution jvm
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;

public class Main {
    static class Memo<K, V> {
        private final Function<K, V> function;
        private final Map<K, V> ready = new ConcurrentHashMap<>();
        Memo(Function<K, V> function) { this.function = function; }

        V get(K key) {
            return ready.computeIfAbsent(key, function);
        }
    }

    public static void main(String[] args) throws Exception {
        var computed = new AtomicInteger();
        var memo = new Memo<Integer, Integer>(x -> {
            computed.incrementAndGet();
            return x * x;
        });
        var sum = new LongAdder();
        var pool = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) {
            pool.submit(() -> {
                for (int i = 0; i < 100; i++) sum.add(memo.get(i % 10));
            });
        }
        pool.shutdown();
        pool.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println("sum " + sum.sum());
        System.out.println("computations " + computed.get());
    }
}
```
```output
sum 22800
computations 10
```
:::

:::exercise No more often than
A service allows each user at most `limit` requests in any `window` seconds. Write the method `allow(String user, long now)`: it returns `true` and remembers the request if in the last `window` seconds this user has made fewer than `limit` permitted ones. Otherwise it returns `false`, and the rejected request does not count.

A request made exactly `window` seconds ago no longer counts. The time is passed as an argument, so the test does not have to wait.

@hint For each user keep a `Deque<Long>` with the times of the permitted requests.
@hint First throw out of the front of the queue everything that has expired: `now - queue.peekFirst() >= window`.
@hint `computeIfAbsent` will create a queue for a new user.

```java starter
import java.util.*;

public class Main {
    static class Limiter {
        private final int limit;
        private final long window;
        Limiter(int limit, long window) {
            this.limit = limit;
            this.window = window;
        }

        boolean allow(String user, long now) {
            return true;        // TODO
        }
    }

    public static void main(String[] args) {
        Limiter limiter = new Limiter(2, 10);
        long[] times = {0, 4, 5, 9, 10, 11, 14, 30};
        for (long now : times) {
            System.out.println(now + " " + limiter.allow("olia", now));
        }
        System.out.println("ivan " + limiter.allow("ivan", 30));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static class Limiter {
        private final int limit;
        private final long window;
        private final Map<String, Deque<Long>> recent = new HashMap<>();
        Limiter(int limit, long window) {
            this.limit = limit;
            this.window = window;
        }

        synchronized boolean allow(String user, long now) {
            Deque<Long> queue = recent.computeIfAbsent(
                    user, u -> new ArrayDeque<>());
            while (!queue.isEmpty()
                    && now - queue.peekFirst() >= window) {
                queue.removeFirst();
            }
            if (queue.size() >= limit) return false;
            queue.addLast(now);
            return true;
        }
    }

    public static void main(String[] args) {
        Limiter limiter = new Limiter(2, 10);
        long[] times = {0, 4, 5, 9, 10, 11, 14, 30};
        for (long now : times) {
            System.out.println(now + " " + limiter.allow("olia", now));
        }
        System.out.println("ivan " + limiter.allow("ivan", 30));
    }
}
```
```output
0 true
4 true
5 false
9 false
10 true
11 false
14 true
30 true
ivan true
```
:::

## How to read your result

- **29 or more correct.** You understand Java, you do not merely write in it. Take on a project of your own.
- **From 20 to 28.** A good level. Write down the topics you got wrong and reread those lessons, running the examples with changes.
- **Fewer.** This is not a verdict but a timetable. What is missing most often is not memory but practice: go through the exercises and projects once more, this time without looking at the solutions.

## What next

The course has given you the language and its machine. Where to go with them depends on what you enjoy building.

| Direction | What to learn | First step |
|---|---|---|
| Servers | Spring Boot, SQL, Docker | rewrite our notes server in Spring |
| Android | Kotlin, Jetpack Compose, the screen lifecycle | an app with three screens |
| Data | SQL, JDBC, indexes, transactions | put the bank's journal into SQLite |
| Tools | ASM, annotation processors, Gradle plugins | the bytecode course in this very app |
| Performance | JFR, JMH, algorithms | measure and speed up a project of your own |

You will need a database almost everywhere, so learn SQL whichever direction you take.

Books worth returning to for years:

- *Effective Java*, Joshua Bloch: ninety pieces of advice, each with an explanation. Read this one first.
- *Java Concurrency in Practice*, Brian Goetz and co-authors: published in 2006, it knows nothing of virtual threads, but explains better than anything else how to *think* about shared state.
- *Designing Data-Intensive Applications*, Martin Kleppmann: how databases, logs and distributed systems are built. After our store it will read like a sequel.
- *The Java Language Specification* and *The Java Virtual Machine Specification*: not for reading from cover to cover, but for settling arguments. Both are free on Oracle's website.

Keep an eye on the language itself too. A new version of Java comes out every six months, and one with long-term support every two years. The descriptions of the changes (JEPs) are written clearly and have a Motivation section that says what it is all for. You already know how to read them.

> [!TIP]
> The best way to consolidate what you have learnt is to explain it to someone. The second best is to read good code written by others. Open the source of `ArrayList`, `HashMap` or `CompletableFuture`: after this course you will be surprised how much of it is familiar.

## Summary

- The exam tested not memory but the ability to predict what a program will do. That is precisely what sets a programmer apart from someone who copies examples.
- Every mistake here points to a specific lesson. Go back to it and change the example so that it breaks.
- From here on, projects do the teaching. Choose a small one, finish it and show it to people.

In the first lesson you ran a single line that printed a greeting. Now you know what stands behind it: bytecode, a class loader, the `main` thread, an output buffer, a system call. Thank you for making it to the end. From here on, write something of your own.
