# Composition over inheritance

We need a set of strings that counts how many times somebody tried to add something to it. The library already has a set, `HashSet`. It looks like the perfect occasion for inheritance: take the ready-made class, override two methods for adding, and that is that.

```java run
import java.util.Collection;
import java.util.HashSet;
import java.util.List;

public class Main {
    public static void main(String[] args) {
        CountingSet set = new CountingSet();
        set.addAll(List.of("a", "b", "c"));
        System.out.println("attempts: " + set.attempts());
    }
}

class CountingSet extends HashSet<String> {
    private int attempts = 0;

    @Override
    public boolean add(String s) {
        attempts++;
        return super.add(s);
    }

    @Override
    public boolean addAll(Collection<? extends String> all) {
        attempts += all.size();
        return super.addAll(all);
    }

    int attempts() {
        return attempts;
    }
}
```
```output
attempts: 6
```

(The notation `Collection<? extends String>` means "a collection of strings"; it has exactly this form because that is how the parent's method is declared. The details await in the chapter on generics.)

We added three elements, and the counter shows six. Each of our methods is correct on its own. The answer is hidden in somebody else's code: `addAll`, which `HashSet` inherits, adds elements one at a time by calling `add`. And we overrode `add`. Dynamic dispatch faithfully finds our version, and every element is counted twice.

```text
set.addAll([a, b, c])
 └─ CountingSet.addAll     attempts += 3   → 3
     └─ super.addAll
         ├─ this.add(a) → CountingSet.add  → 4
         ├─ this.add(b) → CountingSet.add  → 5
         └─ this.add(c) → CountingSet.add  → 6
```

## The fragile base class

We could remove the overriding of `addAll`, and then everything would add up. But what would the correctness rest on? On the fact that `addAll` calls `add` inside. The `Set` contract promises nothing of the kind. It is a detail of the implementation inherited from `AbstractCollection`, and `HashSet` has the right to replace it with its own at any time. If its authors add elements in some faster way in the next version, our counter will show zero, without a single line of *our* code having changed.

This state of affairs is called the **fragile base class** problem. Inheritance breaches encapsulation: the subclass depends not only on *what* the parent does but also on *how*. There are other manifestations, too:

- The parent has gained one more method for adding. The counter knows nothing about it, and some elements slip through unnoticed.
- The parent has gained a method with the same name and parameters as yours but with a different return type. Your class stops compiling.
- The subclass has inherited *everything*, even what is not wanted. The classic example comes from Java itself: `java.util.Stack`, which extends `Vector`. So you can pull an element out of the middle of a "stack" with `remove(3)`. It can no longer be fixed, because other people's code would break.

## Not to be, but to have

Let us think differently. We do not need to *be* a `HashSet`. We need to *have* a set and count the calls to it. Let us put it in a private field:

```java run
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class Main {
    public static void main(String[] args) {
        CountingSet set = new CountingSet(new HashSet<>());
        set.addAll(List.of("a", "b", "c"));
        set.add("a");
        System.out.println("attempts: " + set.attempts());
        System.out.println("distinct: " + set.size());
    }
}

class CountingSet {
    private final Set<String> items;        // has, not is
    private int attempts = 0;

    CountingSet(Set<String> items) {
        this.items = items;
    }

    boolean add(String s) {
        attempts++;
        return items.add(s);
    }

    boolean addAll(List<String> all) {
        attempts += all.size();
        return items.addAll(all);
    }

    int size() {
        return items.size();
    }

    int attempts() {
        return attempts;
    }
}
```
```output
attempts: 4
distinct: 3
```

This is **composition**: an object is put together from other objects. Handing work over to the inner object, as in `size()`, is called **delegation**. Now it does not matter how `HashSet.addAll` works inside. If it calls `add`, it calls *its own*, not ours, for it has no idea that `CountingSet` exists.

There are bonuses as well. You can count for any set: pass a `TreeSet`, and the counter works with a sorted one. Only what we have decided to show is visible from outside.

The price is a few lines of delegation. If the wrapper has to be a real `Set`, there will be a couple of dozen. It is boring, but you write it only once, and an IDE generates the lot in a second.

:::quiz
Why does `items.addAll(all)` not increase the counter a second time in the new version?
- [x] Because `HashSet` calls `add` on itself, and our `add` belongs to another object
- [ ] Because the field `items` is declared `final`
- [ ] Because `List` does not call methods of `Set`
- [ ] Because private fields switch off dynamic dispatch
! Dynamic dispatch works as before, but `this` inside `HashSet` is the set itself, of type `HashSet`, not the wrapper. There are two objects now, and somebody else's code cannot wander into ours by accident.
:::

## Decorator: layer upon layer

Let the wrapper implement *the same interface* as the object inside it. Then it can be used in that object's place, and later wrapped once more. Let us take `Notifier` from the last lesson:

```java run
public class Main {
    public static void main(String[] args) {
        Notifier console = new ConsoleNotifier();
        Notifier fancy = new Numbered(new Loud(console));
        fancy.send("delivered");
        fancy.send("paid");

        Notifier other = new Loud(new Numbered(console));
        other.send("returned");
    }
}

interface Notifier {
    void send(String text);
}

class ConsoleNotifier implements Notifier {
    @Override
    public void send(String text) {
        System.out.println(text);
    }
}

class Loud implements Notifier {
    private final Notifier inner;

    Loud(Notifier inner) { this.inner = inner; }

    @Override
    public void send(String text) {
        inner.send(text + "!!!");
    }
}

class Numbered implements Notifier {
    private final Notifier inner;
    private int count = 0;

    Numbered(Notifier inner) { this.inner = inner; }

    @Override
    public void send(String text) {
        count++;
        inner.send(count + ") " + text);
    }
}
```
```output
1) delivered!!!
2) paid!!!
1) returned!!!
```

This is the **Decorator** pattern. Each layer does one small thing and passes the work on:

```text
fancy.send("delivered")
┌─ Numbered ───────────────────────────┐
│ "1) delivered"                       │
│ ┌─ Loud ───────────────────────────┐ │
│ │ "1) delivered!!!"                │ │
│ │ ┌─ ConsoleNotifier ────────────┐ │ │
│ │ │ println                      │ │ │
│ │ └──────────────────────────────┘ │ │
│ └──────────────────────────────────┘ │
└──────────────────────────────────────┘
```

Let us count how many classes inheritance would have needed. Loud, numbered, loud and numbered, and all of that separately for the console, for the post and for the test stub. Three channels, each in four forms (plain, loud, numbered, loud and numbered), make twelve classes, even if we disregard the order of the decorations. With composition five classes are enough, and the set of decorations can be changed while the program is running.

You will see this pattern in the library at every turn. `new BufferedReader(new InputStreamReader(stream))` is a decorator over a converter over a stream of bytes.

## A square is not a rectangle

Sometimes inheritance lets you down even when "is a kind of" sounds impeccable. Every schoolchild knows that a square is a rectangle. Let us write that down:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(stretch(new Rect()));
        System.out.println(stretch(new Square()));
    }

    // Rect promises: the sides are independent
    static int stretch(Rect r) {
        r.setWidth(5);
        r.setHeight(4);
        return r.area();
    }
}

class Rect {
    protected int width;
    protected int height;

    void setWidth(int w) { width = w; }
    void setHeight(int h) { height = h; }
    int area() { return width * height; }
}

class Square extends Rect {
    @Override
    void setWidth(int w) { width = w; height = w; }

    @Override
    void setHeight(int h) { width = h; height = h; }
}
```
```output
20
16
```

The method `stretch` is written correctly: if a rectangle has width 5 and height 4, its area is 20. With a square that is not so, because it secretly changes the other side. The compiler is satisfied, and the program lies.

The mistake is that we compared *definitions*, whereas what counts is *behaviour*. A rectangle with setters promises that its sides change independently, and a square is unable to keep that promise. The **Liskov substitution principle** (LSP) demands that an object of a subclass be suitable wherever the parent is expected, without the program behaving incorrectly as a result. Barbara Liskov formulated this idea in the late 1980s.

Interestingly, an immutable rectangle and square have no such troubles: no setters, no promise of independent change. It was mutability that created the problem.

Signs that the LSP is being violated are easy to recognise in code: the subclass throws an `UnsupportedOperationException` where the parent worked, overrides a method with an empty body, or forces code to ask `instanceof` in order to get around its peculiarity.

:::quiz
There is a class `ReadOnlyFile extends File` whose `write()` throws a "not allowed" exception, though the parent promised writing. Which solution is best?
- [ ] Leave it: the exception honestly reports the problem
- [ ] Make the body of `write()` empty so that nothing crashes
- [ ] Check `instanceof ReadOnlyFile` before every write
- [x] Extract an interface for reading only, and give writing only to those who really can do it
! The first three options leave a class that lies about its abilities, and an empty body also loses data silently. If the contracts are separated, an attempt to write to a read-only file will not even compile.
:::

## When inheritance is appropriate

Do not conclude that `extends` should be forgotten. It serves well when:

- the subclass really keeps *all* the promises of the parent;
- the parent is **designed** for inheritance: the documentation says which methods call which, and the rest is closed off with `final`. `AbstractList` and the templates from the lesson on abstract classes are like that;
- both classes are written by one team in one package, and they change together.

When you inherit from an ordinary class in somebody else's library, you rely on something nobody has promised you. The corresponding rule for your own classes is: either think the class through for subclasses, or make it `final`.

> [!TIP]
> A test question: "do I want to expose *all* the parent's methods, now and in the future?" If not, you need a field, not `extends`.

## SOLID in brief

There are five pieces of advice that are often mentioned together, and we have already met almost all of them in practice:

| Letter | Principle | In simple words |
|---|---|---|
| S | single responsibility | a class has one reason to change |
| O | open/closed | new things are added as a new class, not by editing old ones |
| L | Liskov substitution | a subclass keeps the parent's promises |
| I | interface segregation | several small contracts are better than one large one |
| D | dependency inversion | depend on interfaces, not on concrete classes |

Our decorator demonstrates several at once: each wrapper does one job (S), a new decoration is added without touching the existing ones (O), and everybody knows only `Notifier` (D). Treat them as questions worth putting to your code, not as a law. A hundred-line program is not made better by twenty interfaces.

:::exercise Cache and log
There is an interface `Source` with a method `int load(int id)` and a slow source, `SlowSource`, which counts the real calls in the field `calls`. Write two decorators.

- `Cached` remembers the results for `id` from 0 to 99. A repeated request returns the stored value and does not bother the inner source.
- `Logged` prints `request N` before every request, where N is the `id`, and then passes the request on.

`main` checks two different orders of wrapping. Think about why the number of log lines differs.

@hint Two arrays of 100 elements are handy for the cache: `int[] values` and `boolean[] known`.
@hint Both classes take a `Source` in the constructor, keep it in a private field and implement `Source` themselves.

```java starter
public class Main {
    public static void main(String[] args) {
        SlowSource slow = new SlowSource();
        Source a = new Logged(new Cached(slow));
        System.out.println(a.load(7) + a.load(7));
        System.out.println("real calls: " + slow.calls);

        SlowSource slow2 = new SlowSource();
        Source b = new Cached(new Logged(slow2));
        System.out.println(b.load(5) + b.load(5) + b.load(6));
        System.out.println("real calls: " + slow2.calls);
    }
}

interface Source {
    int load(int id);
}

class SlowSource implements Source {
    int calls = 0;

    @Override
    public int load(int id) {
        calls++;
        return id * id;
    }
}

class Cached implements Source {
    Cached(Source inner) {
        // TODO
    }

    @Override
    public int load(int id) {
        return 0; // TODO
    }
}

class Logged implements Source {
    Logged(Source inner) {
        // TODO
    }

    @Override
    public int load(int id) {
        return 0; // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        SlowSource slow = new SlowSource();
        Source a = new Logged(new Cached(slow));
        System.out.println(a.load(7) + a.load(7));
        System.out.println("real calls: " + slow.calls);

        SlowSource slow2 = new SlowSource();
        Source b = new Cached(new Logged(slow2));
        System.out.println(b.load(5) + b.load(5) + b.load(6));
        System.out.println("real calls: " + slow2.calls);
    }
}

interface Source {
    int load(int id);
}

class SlowSource implements Source {
    int calls = 0;

    @Override
    public int load(int id) {
        calls++;
        return id * id;
    }
}

class Cached implements Source {
    private final Source inner;
    private final int[] values = new int[100];
    private final boolean[] known = new boolean[100];

    Cached(Source inner) {
        this.inner = inner;
    }

    @Override
    public int load(int id) {
        if (!known[id]) {
            values[id] = inner.load(id);
            known[id] = true;
        }
        return values[id];
    }
}

class Logged implements Source {
    private final Source inner;

    Logged(Source inner) {
        this.inner = inner;
    }

    @Override
    public int load(int id) {
        System.out.println("request " + id);
        return inner.load(id);
    }
}
```
```output
request 7
request 7
98
real calls: 1
request 5
request 6
86
real calls: 2
```
:::

## Summary

- Inheritance ties the subclass to how the parent works inside. A change in the parent can break the subclass silently.
- Composition keeps another object in a private field and delegates work to it. The only dependency left is on the public contract.
- A decorator implements the same interface as the object it wraps, so the layers can be combined.
- LSP: a subclass must keep the parent's promises. Look at behaviour, not at the definitions in a geometry textbook.
- Inherit from classes designed for it. Make the rest of your classes `final`.

Between "anyone may inherit" and `final` there is an intermediate option: to allow exactly those subclasses you have listed. Sealed hierarchies provide it.
