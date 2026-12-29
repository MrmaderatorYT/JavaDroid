# Serialization and its dangers

A game has to save its state: a player, the player's items, friends, and the friends' items as well. Laying all of that out in bytes by hand takes a while. Java, meanwhile, offers a single command:

```java run
import java.io.*;
import java.util.*;

public class Main {
    static class Player implements Serializable {
        String name;
        List<String> items = new ArrayList<>();
        Player friend;
        Player(String name) { this.name = name; }
    }

    static byte[] save(Object o) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(o);
        }
        return bytes.toByteArray();
    }

    static Object load(byte[] data) throws Exception {
        try (var in = new ObjectInputStream(
                new ByteArrayInputStream(data))) {
            return in.readObject();
        }
    }

    public static void main(String[] args) throws Exception {
        Player ira = new Player("Ira");
        Player max = new Player("Max");
        ira.items.add("lantern");
        ira.friend = max;
        max.friend = ira;                  // a cycle!

        Player copy = (Player) load(save(ira));
        System.out.println(copy.name + " " + copy.items);
        System.out.println(copy.friend.name);
        System.out.println(copy.friend.friend == copy);
        System.out.println(copy == ira);
    }
}
```
```output
Ira [lantern]
Max
true
false
```

This is **serialization**: turning an object into bytes, and the way back is **deserialization**. It looks like magic. Even the cycle "Ira is friends with Max, and Max with Ira" was reproduced. And yet Joshua Bloch advises in Effective Java never to use it in new code, and the architects of Java themselves have called it a mistake. In this lesson you will learn to use it (because there is a lot of old code) and understand why you usually should not.

## How it works

`Serializable` is an empty interface without a single method. It is merely a mark: "this class may be turned into bytes". The rest is done by `ObjectOutputStream` with the help of reflection: it writes the name of the class, the names and types of the fields, then the values, and descends recursively into every reference.

To avoid going round in circles, it numbers the objects it has already written. When it meets a familiar one, it writes not the object but a reference to its number:

```text
#0 Player  name="Ira"  friend ──► #1
#1 Player  name="Max"  friend ──► "see #0"
```

This numbering also preserves identity: if two fields pointed at *one* object, they will still point at one after reading. The whole **graph** of reachable objects is written, so a small object with a reference to a big one will drag the big one along.

If a class without the mark turns up anywhere in the graph, writing breaks off:

```java run jvm throws
import java.io.*;

public class Main {
    static class Engine { int power = 90; }
    static class Car implements Serializable {
        Engine engine = new Engine();
    }

    public static void main(String[] args) throws IOException {
        var out = new ObjectOutputStream(new ByteArrayOutputStream());
        out.writeObject(new Car());
    }
}
```
```output
Exception in thread "main" java.io.NotSerializableException: Main$Engine
	at java.base/java.io.ObjectOutputStream.writeObject0(ObjectOutputStream.java:1200)
	...
	at Main.main(Main.java:11)
```

The compiler will not help here, the error appears only at run time.

### transient: do not save this

Not everything in an object is worth saving. A password should not be saved, an open file cannot be, and saving a cache is pointless. Such fields are marked with the word `transient`. After reading they will contain zero, `false` or `null`, no matter what the initialiser says. You can restore them in a special *private* method, `readObject`:

```java run
import java.io.*;

public class Main {
    static class Circle implements Serializable {
        private static final long serialVersionUID = 1L;
        final double radius;
        transient double area;
        transient String note = "default note";

        Circle(double radius) {
            System.out.println("constructor");
            this.radius = radius;
            this.area = Math.PI * radius * radius;
        }

        private void readObject(ObjectInputStream in)
                throws IOException, ClassNotFoundException {
            in.defaultReadObject();
            area = Math.PI * radius * radius;
        }
    }

    public static void main(String[] args) throws Exception {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(new Circle(2));
        var in = new ObjectInputStream(
                new ByteArrayInputStream(bytes.toByteArray()));
        Circle c = (Circle) in.readObject();
        System.out.println(c.radius + " " + (c.area > 12.5) + " " + c.note);
    }
}
```
```output
constructor
2.0 true null
```

Think about what is *missing* from this output. The word "constructor" was printed once, although two `Circle` objects were created. Deserialization **does not call the constructor** of a serializable class. (The only one that runs is the no-argument constructor of the nearest ancestor *without* the `Serializable` mark, here `Object`. If the ancestor has no such constructor, you get an `InvalidClassException`.) The object appears straight from the bytes, bypassing all your checks. Even the `final` field `radius` was filled in around the usual rules of the language. This is where the trouble begins.

:::quiz
A field is declared as `transient int retries = 3;`. What will it contain after deserialization without a `readObject` of its own?
- [x] 0
- [ ] 3, because the field initialiser runs when the object is created
- [ ] The value it had at the moment of writing
- [ ] There will be an exception, because the value was not found in the stream
! Field initialisers run as part of a constructor, and nobody called one. The field is not in the stream either. What remains is the value with which the JVM allocates memory: zero.
:::

## serialVersionUID: is this the same class

A month has passed, and you have added a field to the class. Your users, meanwhile, have saves from the old version. Will they still load?

Along with the name of the class, a number goes into the stream: its version. If the class doing the reading has a different number, you get an `InvalidClassException`. The version is set by the field `serialVersionUID`. If you do not set it, it is *computed* from the names, fields and methods of the class. Then any trifle, such as a new public method, changes the number, and old files stop loading.

Let us forge the number in the stream and see what happens:

```java run
import java.io.*;

public class Main {
    static class Note implements Serializable {
        private static final long serialVersionUID = 7L;
        String text = "buy honey";
    }

    public static void main(String[] args) throws Exception {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(new Note());
        byte[] data = bytes.toByteArray();

        // the version follows right after the class name, 8 bytes
        String raw = new String(data, "ISO-8859-1");
        int at = raw.indexOf("Main$Note") + "Main$Note".length() + 7;
        System.out.println("version in the stream: " + data[at]);
        data[at] = 8;
        try {
            new ObjectInputStream(new ByteArrayInputStream(data))
                    .readObject();
        } catch (InvalidClassException e) {
            System.out.println("InvalidClassException, " + e.classname);
        }
    }
}
```
```output
version in the stream: 7
InvalidClassException, Main$Note
```

If the number is the same, Java tries to come to terms: fields missing from the stream get zeros, and extra ones in the stream are skipped. A changed field *type* cannot be cured this way. So write `serialVersionUID` explicitly in every `Serializable` class. And be aware of the consequence: private fields have become part of a **public format**. Rename a private field, and old files will quietly lose its value.

## Why this is dangerous

The first problem hides in the fact that the constructor is not called. A class that guards its rules religiously can be deceived by doctoring the bytes. The account below does not allow a negative balance anywhere, except in one place its author did not think of:

```java run jvm
import java.io.*;

public class Main {
    static class Account implements Serializable {
        private static final long serialVersionUID = 1L;
        private final byte balance;
        Account(int balance) {
            if (balance < 0) throw new IllegalArgumentException();
            this.balance = (byte) balance;
        }
    }

    record SafeAccount(byte balance) implements Serializable {
        SafeAccount {
            if (balance < 0)
                throw new IllegalArgumentException("balance < 0");
        }
    }

    static Object tamper(Object o) throws Exception {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(o);
        byte[] data = bytes.toByteArray();
        data[data.length - 1] = -100;       // the last byte is the balance
        return new ObjectInputStream(
                new ByteArrayInputStream(data)).readObject();
    }

    public static void main(String[] args) throws Exception {
        Account a = (Account) tamper(new Account(50));
        System.out.println("ordinary class: " + a.balance);
        try {
            tamper(new SafeAccount((byte) 50));
        } catch (InvalidObjectException e) {
            System.out.println("record: " + e.getMessage());
        }
    }
}
```
```output
ordinary class: -100
record: balance < 0
```

The record stood firm. Records have different rules of deserialization: the JVM reads the values of the components and calls the **canonical constructor**, so all the checks work. For an ordinary class you would have to repeat them in `readObject`. (Old versions of Android have no records as a separate kind of class, the compiler turns them into ordinary classes, so do not count on this protection there.)

The second problem is more serious. Look at the line `(Account) in.readObject()`. When does the cast happen? *After* the object has been created. And what creates it is the class named in the stream, that is, chosen by whoever sent the bytes:

```java run
import java.io.*;

public class Main {
    static class Innocent implements Serializable { }

    static class Trap implements Serializable {
        private void readObject(ObjectInputStream in) {
            System.out.println("foreign code is already running!");
        }
    }

    public static void main(String[] args) throws Exception {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(new Trap());
        try {
            Innocent x = (Innocent) new ObjectInputStream(
                    new ByteArrayInputStream(bytes.toByteArray()))
                    .readObject();
        } catch (ClassCastException e) {
            System.out.println("ClassCastException, too late");
        }
    }
}
```
```output
foreign code is already running!
ClassCastException, too late
```

An attacker cannot send a *new* class, only the name of one that is already in the program. But a large program has hundreds of libraries and tens of thousands of classes, and among them there are some whose `readObject`, `hashCode` or `compareTo` do something useful to an attacker. Link them into a chain (a **gadget chain**), and you can get as far as running an arbitrary command. In 2015 such a chain was demonstrated for the Apache Commons Collections library, and several well-known application servers turned out to be vulnerable at once. Their code had no bugs in the usual sense. It was enough that they called `readObject` on data from the network.

> [!WARNING]
> Never call `ObjectInputStream.readObject()` on data that a stranger could have touched: from the network, from a file sent by a user, from a cookie, from a shared directory. Encrypting the channel does not help, because the attacker may be the very party you are talking to.

### ObjectInputFilter

If you cannot get rid of serialization in old code, there has been a filter since Java 9. It sees every class *before* an object is created. The right strategy is an allowlist: permit what you need, forbid the rest.

```java run jvm
import java.io.*;

public class Main {
    record Point(int x, int y) implements Serializable { }

    static Object read(byte[] data) throws Exception {
        var in = new ObjectInputStream(new ByteArrayInputStream(data));
        in.setObjectInputFilter(ObjectInputFilter.Config.createFilter(
                "maxdepth=5;maxbytes=1000;Main$Point;!*"));
        return in.readObject();
    }

    static byte[] save(Object o) throws IOException {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(o);
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        System.out.println(read(save(new Point(3, 4))));
        try {
            read(save(new java.util.ArrayList<String>()));
        } catch (InvalidClassException e) {
            System.out.println("rejected: " + e.getMessage());
        }
    }
}
```
```output
Point[x=3, y=4]
rejected: filter status: REJECTED
```

Limits on depth and size are not superfluous either: a tiny stream of cunningly nested sets can make `hashCode` compute for years without starting a single forbidden class.

:::quiz
A server receives a serialized object and says `if (in.readObject() instanceof Order o) process(o);`. Does `instanceof` protect against the attack?
- [ ] Yes, objects of other classes will be discarded
- [ ] Yes, if the class `Order` is marked `final`
- [x] No, by the time of the check the foreign graph of objects has already been created and its code has run
- [ ] No, because `instanceof` does not work with deserialized objects
! The check concerns the finished result. Dangerous code runs earlier, inside `readObject`. Only an `ObjectInputFilter` can weed out a class in good time, and a format that does not name classes at all is better still.
:::

## What to use instead

The root of the problem is that the stream says *which classes to create*. Safe formats carry only **data**, and what to build from it is decided by your code.

- **JSON** is text that any language can read, and so can a person. The usual choice for the network and settings. In libraries such as Gson or Jackson, do not turn on "polymorphic" deserialization by a class name taken from the text, it brings the old hole back.
- **Protocol Buffers** (with a schema), **CBOR** (without one) and other binary formats are for when size matters.
- **Your own format** on top of `DataOutputStream` is for when there is little data and only you read it.

Android also has `Parcelable` for passing data between screens, but it must not be stored on disk: the format changes from version to version.

Writing JSON is not hard, all the code fits on a screen or two. A `switch` with patterns will help:

```java run
import java.util.*;

public class Main {
    static String quote(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                default -> {
                    if (c < 32) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }

    static String json(Object value) {
        return switch (value) {
            case null -> "null";
            case String s -> quote(s);
            case Number n -> n.toString();
            case Boolean b -> b.toString();
            case List<?> list -> {
                var parts = new StringJoiner(",", "[", "]");
                for (Object x : list) parts.add(json(x));
                yield parts.toString();
            }
            case Map<?, ?> map -> {
                var parts = new StringJoiner(",", "{", "}");
                map.forEach((k, v) -> parts.add(
                        quote(k.toString()) + ":" + json(v)));
                yield parts.toString();
            }
            default -> throw new IllegalArgumentException(
                    "cannot write " + value.getClass());
        };
    }

    public static void main(String[] args) {
        Map<String, Object> player = new LinkedHashMap<>();
        player.put("name", "Ira \"Lantern\"");
        player.put("level", 12);
        player.put("items", List.of("lantern", "map"));
        player.put("guild", null);
        System.out.println(json(player));
    }
}
```
```output
{"name":"Ira \"Lantern\"","level":12,"items":["lantern","map"],"guild":null}
```

The escaping in `quote` is the most important part here. Without it a name with a quotation mark would break the structure, and a craftier name would add extra fields to the JSON. Reading is harder, it takes a parser, and real projects use a ready-made library for that. (Our method does not yet know about `NaN` and the infinities, which JSON does not have. Real libraries throw an exception for them.)

A binary format, for its part, forces you to think about one thing in advance: the **version**. Let the first number in the file always say by which rules it should be read.

:::exercise A format that grows up
The first version of the program wrote a player like this: `int 1` (the version), `UTF name`, `int level`. The second one added a city: `int 2`, `UTF name`, `int level`, `UTF city`. Complete `write` (always version 2) and `read`, which understands both. For old files the city must be `unknown`. For an unfamiliar version throw an `IOException` with the message `unknown version N`, where N is the number.

@hint First `int version = in.readInt()`, then the check, then the fields they share.
@hint The order of the fields in `read` must be the same as in `write`.

```java starter
import java.io.*;

public class Main {
    record Player(String name, int level, String city) { }

    static byte[] write(Player p) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        // TODO: version 2
        return bytes.toByteArray();
    }

    static Player read(byte[] data) throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(data));
        // TODO: versions 1 and 2
        return null;
    }

    static byte[] old(int version, String name, int level)
            throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(version);
        out.writeUTF(name);
        out.writeInt(level);
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        System.out.println(read(write(new Player("Ira", 12, "Lviv"))));
        System.out.println(read(old(1, "Max", 7)));
        try {
            System.out.println(read(old(9, "Guest", 1)));
        } catch (IOException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution
import java.io.*;

public class Main {
    record Player(String name, int level, String city) { }

    static byte[] write(Player p) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(2);
        out.writeUTF(p.name());
        out.writeInt(p.level());
        out.writeUTF(p.city());
        return bytes.toByteArray();
    }

    static Player read(byte[] data) throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(data));
        int version = in.readInt();
        if (version != 1 && version != 2)
            throw new IOException("unknown version " + version);
        String name = in.readUTF();
        int level = in.readInt();
        String city = version >= 2 ? in.readUTF() : "unknown";
        return new Player(name, level, city);
    }

    static byte[] old(int version, String name, int level)
            throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(version);
        out.writeUTF(name);
        out.writeInt(level);
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        System.out.println(read(write(new Player("Ira", 12, "Lviv"))));
        System.out.println(read(old(1, "Max", 7)));
        try {
            System.out.println(read(old(9, "Guest", 1)));
        } catch (IOException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
Player[name=Ira, level=12, city=Lviv]
Player[name=Max, level=7, city=unknown]
unknown version 9
```
:::

## Summary

- `ObjectOutputStream` writes the whole graph of reachable objects together with their class names and preserves the identity of references.
- Deserialization does not call the constructor of the class, so the checks in it do not protect you. Records are the exception: their canonical constructor is called.
- The stream itself decides which classes to create. On foreign data that is an open door; the minimum protection is an allowlist in `ObjectInputFilter`.
- In old code state `serialVersionUID` explicitly, and mark fields that make no sense outside the program as `transient`.
- In new code pass data, not objects: JSON, a schema, or your own format with a version number.

Bytes have learnt to settle on a disk. It is time to send them to another computer, and for that we need to understand how the network works.
