# Nested, inner, local and anonymous classes

Let us write the simplest possible stack: we put things on top and take them from the top. Each element stores a value and a reference to whatever is beneath it. The element needs a class `Node`, and here a question arises: where should it be declared?

If we put it alongside, as an ordinary class, the whole package will see `Node`. Somebody will want to use it for purposes of their own, somebody else will give the name `Node` to a node of a tree, and a conflict begins. Yet only the stack needs it, nobody else. So the logical thing is to put it inside:

```java run
public class Main {
    public static void main(String[] args) {
        TextStack stack = new TextStack();
        stack.push("first");
        stack.push("second");
        stack.push("third");
        while (!stack.isEmpty()) {
            System.out.println(stack.pop());
        }
    }
}

class TextStack {
    private static class Node {
        final String value;
        final Node below;

        Node(String value, Node below) {
            this.value = value;
            this.below = below;
        }
    }

    private Node top;

    void push(String value) {
        top = new Node(value, top);
    }

    String pop() {
        String value = top.value;
        top = top.below;
        return value;
    }

    boolean isEmpty() {
        return top == null;
    }
}
```
```output
third
second
first
```

`private static class Node` is invisible to the rest of the world. Tomorrow we could replace the chain of nodes with an array, and nobody would notice. The real `LinkedList` is built the same way inside.

A class declared in the body of another is called **nested**. Java has four kinds, and the differences between them matter more than the syntax suggests:

| Kind | Where it is declared | Is it linked to an outer object? |
|---|---|---|
| static nested | in a class, with `static` | no |
| inner | in a class, without `static` | yes, always |
| local | in the body of a method | yes, if the method is not static |
| anonymous | right in an expression, without a name | yes, if the method is not static |

Formally, Java calls all classes without `static` inner, and that includes local and anonymous ones. But in conversation "inner" usually means precisely the second row of the table. As for nested interfaces, enums and records, they are always static, even if the word `static` is not written.

## Static nested: just a flatmate

The word `static` reads here as it always does: "belongs to the class, not to an object". A `Node` object knows nothing about any particular `TextStack`. In essence it is an ordinary class that has been given two privileges: the full name `TextStack.Node` and mutual access to private members. The stack could read `top.value` even if the field were private, and the other way round.

This is the default option. It is used when a small class makes sense only next to a bigger one: `Node` for a list, `Builder` for the pizza from the lesson on constructors, `Map.Entry` for a map. From outside, if access allows it, an object is created through the full name: `new Pizza.Builder(30)`.

## Inner: an object with a host

Let us remove the word `static`, and the very nature of the class changes. An **inner** object does not exist on its own; it is always tied to a particular object of the outer class and reads its fields freely:

```java run
public class Main {
    public static void main(String[] args) {
        Playlist rock = new Playlist("Rock", "Ocean", "Wall");
        Playlist jazz = new Playlist("Jazz", "Blue", "Night");

        Playlist.Player a = rock.new Player();
        Playlist.Player b = jazz.new Player();
        System.out.println(a.next());
        System.out.println(b.next());
        System.out.println(a.next());
        System.out.println(a.next());
    }
}

class Playlist {
    private final String name;
    private final String[] songs;

    Playlist(String name, String... songs) {
        this.name = name;
        this.songs = songs;
    }

    class Player {
        private final String name = "player";
        private int position = 0;

        String next() {
            String song = songs[position++ % songs.length];
            return Playlist.this.name + "/" + this.name + ": " + song;
        }
    }
}
```
```output
Rock/player: Ocean
Jazz/player: Blue
Rock/player: Wall
Rock/player: Ocean
```

There are two unusual constructs here at once.

**`rock.new Player()`** creates a player tied to the playlist `rock`. The host has to be named, because without it the player will not know what to play. Inside the methods of `Playlist` itself `new Player()` is enough: `this` becomes the host.

**`Playlist.this`** is a reference to the host. The compiler understands a plain `songs` anyway, since the player has no such field. But both classes have a `name`, and the inner one shadows the outer one, so we refer to the outer one explicitly.

When is the link really needed? When the object is by its meaning a *view* of its host: a player on a playlist, an iterator over a collection. Two players of one playlist have different positions and shared songs.

## The hidden reference

How does the player know its host? There is no magic: the compiler added to the inner class a hidden field, usually called `this$0`, and a constructor parameter that fills it in. The expression `rock.new Player()` secretly passes `rock`, and in effect we have:

```java
class Player {
    final Playlist this$0;      // added by the compiler
    Player(Playlist outer) { this$0 = outer; }
}
```

The consequence is a very practical one. As long as the inner object lives, the garbage collector will not clear away the outer one either, because there is a reference to it:

```text
 static field             heap
 ┌──────────┐    ┌────────────┐    ┌──────────────────┐
 │ listener ●───►│ Player     │    │ Playlist         │
 └──────────┘    │  this$0 ●──┼───►│  songs (50 MB)   │
                 │  position  │    │  ...             │
                 └────────────┘    └──────────────────┘
```

Nobody is showing the playlist any more, but the player is registered somewhere as an event listener, and everything is kept in memory along with it. This is one of the most common memory leaks in Java.

> [!WARNING]
> On Android it happens all the time. An `Activity` contains an inner class that performs a long task or a delayed message. The user has closed the screen, the task is still running, and through `this$0` it holds the entire `Activity` with its pictures. The remedy is `static` and passing explicitly only the data that is really needed.

Hence a rule worth making automatic: **give nested classes `static` until you need the host**. An IDE will even tell you that a class could be static.

> [!DEEP]
> Since Java 18 `javac` does not create the field `this$0` if the inner class makes no use of the outer object (and is not serialisable). Some accidental leaks have disappeared because of that, but such an optimisation is not to be relied on: refer to one field of the host later on, and the reference is back. As for mutual access to private members, since Java 11 it has been supported by the JVM itself (JEP 181, *nest-based access control*). Before that the compiler had to add hidden methods `access$000` for the purpose.

:::quiz
The nested class `Node` of a tree stores a value and two children and never refers to the fields of the tree itself. Which option is better?
- [ ] Inner (without `static`), so that `Node` can see the private fields of the tree
- [x] Static nested, so that a node does not hold a superfluous reference
- [ ] Anonymous, because nobody needs the name `Node`
- [ ] Local, in the method `add`
! Without `static` every node would depend on a host it does not need. A static nested class can see private fields too, if you give it a reference. Anonymous and local will not do, because the type `Node` is needed in a field of the tree and in several methods.
:::

## A local class

A class can even be declared inside a method. Then it is visible only until the end of the block, like a local variable. That is handy when a helper type is needed in one single place:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(summary(new int[] {4, -2, 9, 0, 7}, "°C"));
    }

    static String summary(int[] values, String unit) {
        class Range {
            int min = values[0];
            int max = values[0];

            void add(int v) {
                min = Math.min(min, v);
                max = Math.max(max, v);
            }

            String text() {
                return min + ".." + max + " " + unit;
            }
        }

        Range range = new Range();
        for (int v : values) range.add(v);
        return range.text();
    }
}
```
```output
-2..9 °C
```

The most interesting part here is the line in `text()`: the class uses the variable `unit`, a parameter of the method. This is called **capture**. Not everything can be captured:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        int count = 0;
        Runnable task = new Runnable() {
            @Override
            public void run() {
                count++;
            }
        };
        task.run();
    }
}
```

`local variables referenced from an inner class must be final or effectively final`. The variable must be `final` or **effectively final**, that is, assigned only once, even if the word `final` is not there.

Why such a restriction? Remember where local variables live: in a stack frame that disappears when the method finishes. The object, though, lies on the heap and may live much longer. So capture means *copying*: when the object is created, the value of the variable is written into a hidden field of it. If the variable were allowed to change, the copy and the original would drift apart, and `count++` inside would not affect the `count` outside. The designers of the language decided that it was better to forbid this than to explain it to everyone. The same restriction for lambdas, and ways to live with it, are covered in the chapter on lambdas.

## An anonymous class

Often you need exactly one object, right here, and inventing a class name seems a waste. Suppose there is an **interface**, that is, a list of methods without an implementation (more about them in the next chapter). An **anonymous class** declares an implementation and creates its only instance at the same time:

```java run
import java.util.Arrays;
import java.util.Comparator;

public class Main {
    public static void main(String[] args) {
        String[] words = {"constructor", "field", "class", "object"};

        Arrays.sort(words, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return a.length() - b.length();
            }
        });
        System.out.println(Arrays.toString(words));

        Arrays.sort(words, (a, b) -> b.length() - a.length());
        System.out.println(Arrays.toString(words));
    }
}
```
```output
[field, class, object, constructor]
[constructor, object, field, class]
```

The expression `new Comparator<String>() { ... }` does not create an instance of an interface, that is impossible. It describes a nameless class that implements the interface, and gives you an object straight away. A file `Main$1.class` appears on the disk: the class gets a name after all, but from the compiler.

The second call sorts in the opposite order with the help of a **lambda**: to the left of the arrow are the parameters of `compare`, to the right is the expression the method returns. Before Java 8 people wrote anonymous classes everywhere; now lambdas have almost driven them out in such cases. But they cannot always be replaced.

### Anonymous class and lambda: what this means

```java run
public class Main {
    final String name = "outer";

    public static void main(String[] args) {
        new Main().demo();
    }

    void demo() {
        Runnable anonymous = new Runnable() {
            final String name = "anonymous";

            @Override
            public void run() {
                System.out.println("class:  " + this.name);
            }
        };
        Runnable lambda = () -> System.out.println("lambda: " + this.name);

        anonymous.run();
        lambda.run();
    }
}
```
```output
class:  anonymous
lambda: outer
```

An anonymous class is a fully fledged class: it has a `this` of its own and may have fields and several methods. A lambda is a piece of behaviour with no identity of its own, and `this` in it is the same as in the surrounding code. So an anonymous class is still needed when you have to:

- implement an interface with several abstract methods;
- inherit from a class rather than from an interface;
- keep state in fields between calls.

In all other cases a lambda is shorter and lighter. Besides, it holds a reference to the outer object only if it really uses it.

:::quiz
In the non-static method `Screen.load()` an anonymous class is passed to a long background task. The anonymous class reads the screen's field `title`. What does the task hold in memory?
- [ ] Only the string `title`
- [ ] Nothing, since an anonymous class has no name
- [x] The whole `Screen` object
- [ ] Only the class `Screen`, but not the object
! The field is read through the hidden reference `Screen.this`, so the whole screen is held. If you copy the value into a local variable, `String t = title;`, and read only that in the handler, a lambda will hold nothing but the string.
:::

## Which to choose

1. One action is needed for an interface with one method: a **lambda**.
2. One object with several methods or with state of its own: an **anonymous class**.
3. A helper type in one method: a **local class**, or more often a local record.
4. A helper type for the whole class: **static nested**.
5. The same, but the object really is a view of its host: **inner**.

If a nested class has grown to a hundred lines, or somebody else has come to need it, give it a file of its own. Nesting is an expression of closeness, not a way to save on files.

:::exercise Browser history
Complete the class `History`: pages are stored as a chain of nodes, with the newest on top.

- `Node` is a private **static** nested class with the fields `page` and `older`. It is already declared.
- `visit(String page)` puts a new page on top.
- `Cursor` is an **inner** class that starts from the newest page. `hasNext()` tells whether there is another page, `next()` returns it and moves on to the older one.
- In `main` create two cursors with the syntax `history.new Cursor()` where the TODO is. The loop prints all the pages, and the second cursor shows that the positions are independent.

@hint A field of the cursor can take its initial value straight from a field of the host: `Node current = newest;`.
@hint In `next()` first remember the page, then move `current`, then return what you remembered.

```java starter
public class Main {
    public static void main(String[] args) {
        History history = new History();
        history.visit("home");
        history.visit("news");
        history.visit("weather");

        History.Cursor a = null; // TODO
        History.Cursor b = null; // TODO
        while (a != null && a.hasNext()) {
            System.out.println(a.next());
        }
        if (b != null) System.out.println("second: " + b.next());
    }
}

class History {
    private static class Node {
        final String page;
        final Node older;

        Node(String page, Node older) {
            this.page = page;
            this.older = older;
        }
    }

    private Node newest;

    void visit(String page) {
        // TODO
    }

    class Cursor {
        boolean hasNext() {
            return false; // TODO
        }

        String next() {
            return ""; // TODO
        }
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        History history = new History();
        history.visit("home");
        history.visit("news");
        history.visit("weather");

        History.Cursor a = history.new Cursor();
        History.Cursor b = history.new Cursor();
        while (a.hasNext()) {
            System.out.println(a.next());
        }
        System.out.println("second: " + b.next());
    }
}

class History {
    private static class Node {
        final String page;
        final Node older;

        Node(String page, Node older) {
            this.page = page;
            this.older = older;
        }
    }

    private Node newest;

    void visit(String page) {
        newest = new Node(page, newest);
    }

    class Cursor {
        private Node current = newest;

        boolean hasNext() {
            return current != null;
        }

        String next() {
            String page = current.page;
            current = current.older;
            return page;
        }
    }
}
```
```output
weather
news
home
second: weather
```
:::

## Summary

- A static nested class is an ordinary class "registered" at another one's address. It is the default choice.
- An inner class keeps a hidden reference to the outer object. That gives access to its fields through `Outer.this` and can cause a memory leak.
- Local and anonymous classes capture copies of local variables, so those must be effectively final.
- An anonymous class has its own `this` and state. A lambda does not, but it is shorter.

We can build individual classes. In the next chapter we learn to build them on top of one another, starting with inheritance.
