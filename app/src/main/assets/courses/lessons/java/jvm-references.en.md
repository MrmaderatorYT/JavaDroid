# Weak references, Cleaner and memory leaks

An application shows images, and we want to remember who uploaded which. The class `Image` is not ours and has no "author" field, so we keep a map on the side:

```java
static final Map<Image, String> AUTHORS = new HashMap<>();
```

For a week everything is fine. Then a complaint arrives: the application has eaten all the memory. The images have not been shown for ages, yet not one of them has gone. Each is a key in the map, the map lives in a static field, and a static field is a root. We wanted to *attach* an author to an image and gave it immortality instead.

We need a reference that tells the collector: "I know about this object, but do not keep it on my account." Java has them, and in three varieties at that.

## Four strengths of attachment

The ordinary reference you have worked with until now is called **strong**. The others are wrapper objects from the package `java.lang.ref`:

| Reference | Class | When the object is cleared away | What for |
|---|---|---|---|
| strong | an ordinary variable | never, while the reference is reachable | everything |
| soft | `SoftReference` | when memory is short | a cache "while it is not in the way" |
| weak | `WeakReference` | at the next collection | extra data, detecting leaks |
| phantom | `PhantomReference` | notifies after death | cleaning up resources |

The strongest one wins: as long as at least one chain of strong references leads to an object, the weak ones make no difference. Let us see:

```java run jvm
import java.lang.ref.WeakReference;

public class Main {
    static class Image {
        final byte[] pixels = new byte[1_000_000];
    }

    public static void main(String[] args) {
        Image image = new Image();
        WeakReference<Image> weak = new WeakReference<>(image);

        System.gc();
        System.out.println("strong present: " + (weak.get() != null));

        image = null;
        System.gc();
        System.out.println("only weak: " + (weak.get() != null));
    }
}
```
```output
strong present: true
only weak: false
```

`get()` returns the object, or `null` if it is no longer there. While you are *using* the result, keep it in an ordinary variable, otherwise it can vanish between two lines:

```java
if (weak.get() != null) {
    weak.get().draw();        // risky: a GC may have happened
}

Image alive = weak.get();     // right: now we hold a strong one
if (alive != null) alive.draw();
```

It is the familiar "check, then act" mistake, only here your rival is not another thread but the collector.

> [!NOTE]
> In the examples of this lesson we call `System.gc()` and see the effect at once. HotSpot really does collect immediately, but the specification does not guarantee it. In production code *never* count on a weak reference being cleared by a particular moment.

## WeakHashMap

Now let us cure the map of authors. `WeakHashMap` holds its keys by weak references: once a key has died, its entry disappears by itself.

```java run jvm
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

public class Main {
    static class Image { }

    static int survivors(Map<Image, String> authors, int expected)
            throws InterruptedException {
        Image cover = new Image();
        authors.put(cover, "Lesia");
        for (int i = 0; i < 100; i++) {
            authors.put(new Image(), "author " + i);
        }
        System.gc();
        for (int i = 0; i < 300 && authors.size() > expected; i++) {
            Thread.sleep(10);       // notices do not arrive at once
        }
        System.out.println("the cover was drawn by " + authors.get(cover));
        return authors.size();
    }

    public static void main(String[] args) throws Exception {
        System.out.println(survivors(new HashMap<>(), 101));
        System.out.println(survivors(new WeakHashMap<>(), 1));
    }
}
```
```output
the cover was drawn by Lesia
101
the cover was drawn by Lesia
1
```

In the ordinary map everybody stayed; in the weak one, only the cover, because the variable `cover` is still alive. The waiting loop (three seconds at most) is there because the map is told about the death of its keys by a separate JVM thread; we will see how in a minute. It looks like a magic cache, but it has two traps, and somebody falls into each of them every day.

**The value refers to the key.** The keys are weak, but the values are strong. If you do `map.put(image, new Info(image))`, the map holds the `Info`, the `Info` holds the `image`, and the key is immortal. The weak map has quietly become an ordinary one.

**The key has a life of its own.** String literals and small `Integer` values do not disappear, because the JVM itself holds them: a literal for as long as its class is loaded, small `Integer` values always. In practice a `WeakHashMap<String, …>` with literals will never be cleared. And if the string was created on the fly, the opposite happens: the entry may vanish at once, although you were counting on a cache.

:::quiz
A `WeakHashMap<User, Profile>`, where `Profile` has a field `final User owner`. The program no longer refers to the user. What happens to the entry?
- [ ] It disappears at the next garbage collection
- [ ] It disappears when memory runs short
- [x] It stays: the value holds the key by a strong reference
- [ ] The program fails with a `ConcurrentModificationException`
! The chain map → `Profile` → `owner` consists of strong references, so the user is reachable. For the map to work, `Profile` must not refer to its key, or must do so weakly too.
:::

## A queue of death notices

How does `WeakHashMap` find out which entries to throw away? Checking all the keys every time would take long. The collector itself leaves a message: when you create a reference you can specify a **`ReferenceQueue`**, and when the object dies, *the reference itself* (now empty) is placed in the queue.

```java run jvm
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

public class Main {
    static class Tag extends WeakReference<Object> {
        final String name;
        Tag(Object target, String name, ReferenceQueue<Object> queue) {
            super(target, queue);
            this.name = name;
        }
    }

    public static void main(String[] args) throws Exception {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        Object kept = new Object();
        Tag a = new Tag(kept, "needed", queue);
        Tag b = new Tag(new Object(), "forgotten", queue);

        System.gc();
        Tag dead = (Tag) queue.remove(3000);   // wait up to 3 s
        System.out.println("died: " + dead.name);
        System.out.println("its object: " + dead.get());
        System.out.println("is it our b? " + (dead == b));
        System.out.println("anyone else? " + queue.poll());
        System.out.println("is the needed one alive? " + (a.get() == kept));
    }
}
```
```output
died: forgotten
its object: null
is it our b? true
anyone else? null
is the needed one alive? true
```

The object itself can no longer be retrieved, so everything needed for the clean-up (here, the name) is stored *in the reference*. That is just how `WeakHashMap` is built: its node extends `WeakReference` to the key, and before almost every operation it empties the queue and throws out the entries of the deceased.

There is a subtlety: the reference is itself an ordinary object. If nobody holds the `Tag`, it is cleared away along with its target and no notice reaches the queue. So references with a queue are always kept somewhere: in a node of a map, in a list or, as here, in the variable `b`, which we still read after the collection.

## Soft and phantom

You have already seen **`SoftReference`** in the lesson on `OutOfMemoryError`: the object lives as long as there is enough memory, and is guaranteed to be gone before the error is thrown. HotSpot takes into account when the object was last accessed and keeps it longer the more free heap there is. A cache built on soft references sounds tempting, but it cannot be controlled. It spreads over the whole heap, makes the collector work more often and vanishes all at once, just when the system is struggling anyway. The Android documentation directly recommends `LruCache`, with a clear size limit, instead.

**`PhantomReference`** is the strangest one: its `get()` *always* returns `null`. What use is a reference that shows nothing? It exists only for the sake of the queue. You find out that the object has died and are guaranteed not to be able to resurrect it. Hardly anyone uses it directly, because there is a convenient wrapper: `Cleaner`.

## Cleaner: insurance, not a plan

An object in the heap may represent something outside it: an open file, a connection, a piece of native memory. The collector clears away the object and knows nothing about the file. You know the right answer: `AutoCloseable` and try-with-resources. But a user of your library may forget to call `close()`. `Cleaner` (Java 9) lets you put a safety net underneath:

```java run jvm
import java.lang.ref.Cleaner;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class Main {
    static final Cleaner CLEANER = Cleaner.create();
    static final CountDownLatch cleaned = new CountDownLatch(2);

    static class Buffer implements AutoCloseable {
        /** All there is to clean up. Does not refer to Buffer! */
        private record State(String name) implements Runnable {
            public void run() {
                System.out.println("released " + name);
                cleaned.countDown();
            }
        }

        private final Cleaner.Cleanable cleanable;

        Buffer(String name) {
            cleanable = CLEANER.register(this, new State(name));
        }

        @Override
        public void close() { cleanable.clean(); }
    }

    public static void main(String[] args) throws Exception {
        try (Buffer good = new Buffer("politely closed")) {
            System.out.println("working");
        }

        new Buffer("forgotten");          // nobody will call close()
        System.gc();
        System.out.println(cleaned.await(5, TimeUnit.SECONDS));
    }
}
```
```output
working
released politely closed
released forgotten
true
```

The clean-up happens at most once: it is triggered either by `close()` or by the `Cleaner`'s own thread when the object becomes unreachable. A repeated `close()` does nothing.

> [!WARNING]
> The cleaning action **must not refer to the object itself**. Write `CLEANER.register(this, () -> free(this.handle))` and the lambda captures `this`, the `Cleaner` holds the lambda, and the object lives for ever. That is why the state is moved into a separate `record` or a *static* nested class.

You cannot rely on this insurance. A collection may happen in an hour, or not at all before the program ends, and meanwhile you run out of open files. The plan is `close()`; `Cleaner` merely softens the fall.

### Why not finalize

In old code you will come across the method `finalize()`, which the JVM called before an object's death. The idea was the same, but the execution turned out so badly that the method was marked for removal (JEP 421, Java 18). Here is why:

- there is no knowing when it will be called, or whether it will be called at all;
- exceptions thrown from it disappear silently;
- inside it an object can write `this` into a static field and *rise from the dead*, although the collector has already buried it;
- because of that, an object with `finalize` takes at least two collections to free instead of one.

If you see `finalize`, replace it with `AutoCloseable`.

:::quiz
Why must the action passed to `Cleaner.register` not capture the object itself?
- [x] Because `Cleaner` holds the action strongly, and through it the object would stay reachable for ever
- [ ] Because by then the collector has already zeroed the object's fields
- [ ] Because `Cleaner` accepts only a `record`
- [ ] Because capturing lambdas run in a different thread
! `Cleaner` waits for the object to become unreachable, and an action with a reference to the object keeps it reachable. It is a vicious circle, and the clean-up never comes. A `record` is simply convenient here: it has no hidden reference to an outer object.
:::

## A gallery of leaks

A leak in Java is always the same story: somebody long-lived holds a reference to somebody who should have left. Only *who* is holding varies. Meet the permanent residents of the gallery.

**1. A static collection.** A map of sessions, a list of "recent requests", a home-made cache with no limit. The cure: a size limit, an expiry time, removal.

**2. Listeners.** A window subscribed to events and closed, but forgot to unsubscribe. Whoever sends out the events holds a list of listeners, and therefore the window with all its contents. Let us catch such a leak red-handed, now that we have the right tool:

```java run jvm
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

public class Main {
    static final List<Runnable> LISTENERS = new ArrayList<>();

    static class Window {
        final byte[] content = new byte[5_000_000];
        final Runnable onChange = () ->
                System.out.println("refresh " + content.length);

        void open() { LISTENERS.add(onChange); }
        void close() { LISTENERS.remove(onChange); }
    }

    static boolean leaks(boolean polite) {
        Window window = new Window();
        window.open();
        if (polite) window.close();

        WeakReference<Window> probe = new WeakReference<>(window);
        window = null;
        System.gc();
        return probe.get() != null;
    }

    public static void main(String[] args) {
        System.out.println("unsubscribed, leak: " + leaks(true));
        System.out.println("still subscribed, leak: " + leaks(false));
    }
}
```
```output
unsubscribed, leak: false
still subscribed, leak: true
```

Notice that it is not the window that sits in the list but a lambda. The lambda, however, reads the field `content`, so it has captured `this`.

**3. An inner class.** A non-static nested class or an anonymous class has a hidden reference to the outer object. (Since Java 18 `javac` does not add it if the code of the class makes no use of the outer object, but it is better not to rely on that.) Hand such an object to a long queue or a timer and you have handed over the outer one too. The cure: `static`, or a lambda that does not touch `this`.

**4. `ThreadLocal` in a thread pool.** The value is tied to the thread, and a pool thread often lives as long as the server does. Put a user's data there without calling `remove()`, and it stays until the thread dies or somebody overwrites the value. The cure: `remove()` in a `finally` block.

**5. A changed key.** You put an object into a `HashSet` and then changed a field that affects `hashCode`. Now `remove` looks for it in a different bucket and does not find it. The entry is there, but it cannot be deleted.

**6. Unclosed resources.** Input streams, connections, an `ExecutorService` without `shutdown()`. A live thread is a root, and everything its tasks touch lives along with it.

### The Activity leak on Android

On the phone the best-known version of this story is about `Activity`. It holds the whole screen: buttons, images, styles, often tens of megabytes. The system destroys it and creates it anew every time the phone is rotated. If somebody hangs on to the old one each time, after ten rotations there are ten superfluous screens in memory.

```java
public class MainActivity extends Activity {
    static View lastTouched;              // a View knows its Activity

    private final Handler handler =       // anonymous class
            new Handler(Looper.getMainLooper()) {
        @Override public void handleMessage(Message m) { refresh(); }
    };

    void start() {
        handler.sendEmptyMessageDelayed(0, 600_000);  // 10 minutes
    }
}
```

There are two leaks here at once: a static field with a `View`, and a delayed message that holds the `Handler` for ten minutes, which in turn holds the `MainActivity`. The cures are the same: do not keep a `View` or an `Activity` in static fields, cancel whatever is pending in `onDestroy`, and give long-lived objects `getApplicationContext()`.

The LeakCanary library finds such mistakes by itself, and you already know how. After `onDestroy` it takes hold of the `Activity` with a `WeakReference` that has a queue, waits a little, asks for a garbage collection and checks whether a death notice has arrived. If not, it takes a heap dump and looks for the shortest chain to a root.

> [!TIP]
> Do not treat leaks by wrapping everything in sight in a `WeakReference`. A listener that is held only weakly can vanish while it is still needed, and events will start going missing at random. First work out who is responsible for whose lifetime, and unsubscribe explicitly.

:::quiz
Choose all the cases where a `Report` object stays in memory after the method that created it has finished.
- [x] The method put `() -> report.print()` into a static list of tasks
- [ ] The method kept `report` in a local variable and forgot to assign `null` to it
- [x] The method called `CACHE.set(report)` on a `ThreadLocal` in a pool thread
- [ ] Two `Report` objects refer to each other, and nobody else refers to them
! The lambda captures `report`, and the static list is a root. The `ThreadLocal` holds the value together with the pool thread. A local variable disappears with its frame by itself, and a cycle without outside references is unreachable.
:::

:::exercise A polite subscriber
The event bus `Bus` holds listeners. A screen subscribes in its constructor, but `close()` does nothing, so screens leak. Fix it:

1. let the method `subscribe` return a `Runnable` that removes this particular listener when called;
2. let `Screen` keep it in a field, and let `close()` call it.

The program opens and closes five screens and counts how many are left in memory. After the fix both numbers should be zero.

@hint The result of `subscribe` is a lambda: `() -> listeners.remove(listener)`.
@hint Add a field `private final Runnable unsubscribe` to `Screen` and assign it in the constructor.

```java starter jvm
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class Bus {
        final List<Runnable> listeners = new ArrayList<>();

        void subscribe(Runnable listener) {
            listeners.add(listener);
        }
    }

    static class Screen implements AutoCloseable {
        private int refreshes;

        Screen(Bus bus) {
            bus.subscribe(() -> refreshes++);
        }

        @Override
        public void close() { }      // TODO
    }

    public static void main(String[] args) {
        Bus bus = new Bus();
        List<WeakReference<Screen>> probes = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            try (Screen screen = new Screen(bus)) {
                probes.add(new WeakReference<>(screen));
            }
        }
        System.gc();
        long alive = probes.stream().filter(p -> p.get() != null).count();
        System.out.println("listeners: " + bus.listeners.size());
        System.out.println("screens in memory: " + alive);
    }
}
```
```java solution jvm
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class Bus {
        final List<Runnable> listeners = new ArrayList<>();

        Runnable subscribe(Runnable listener) {
            listeners.add(listener);
            return () -> listeners.remove(listener);
        }
    }

    static class Screen implements AutoCloseable {
        private final Runnable unsubscribe;
        private int refreshes;

        Screen(Bus bus) {
            unsubscribe = bus.subscribe(() -> refreshes++);
        }

        @Override
        public void close() { unsubscribe.run(); }
    }

    public static void main(String[] args) {
        Bus bus = new Bus();
        List<WeakReference<Screen>> probes = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            try (Screen screen = new Screen(bus)) {
                probes.add(new WeakReference<>(screen));
            }
        }
        System.gc();
        long alive = probes.stream().filter(p -> p.get() != null).count();
        System.out.println("listeners: " + bus.listeners.size());
        System.out.println("screens in memory: " + alive);
    }
}
```
```output
listeners: 0
screens in memory: 0
```
:::

## Summary

- A weak reference does not get in the collector's way, a soft one gives in only under pressure, a phantom one merely notifies. The strongest one present decides.
- Put the result of `get()` into a variable first, and only then check and use it.
- `WeakHashMap` suits extra data about other people's objects, provided the value does not refer to the key.
- `Cleaner` is insurance against a forgotten `close()`, and `finalize` belongs to the past.
- A leak always has somebody who lives longer: a static field, a listener, a `ThreadLocal`, an inner class, a live thread. `WeakReference` together with `System.gc()` lets you write a test for it.

We have tamed the memory. That leaves the other half of the JVM, the craftiest one: the part that turns slow bytecode into fast machine code while the program is running.
