# Comparable and Comparator

Let us try to sort the version numbers of an app, for which we have written a class of our own. `Arrays.sort` puts an array of numbers or strings in order without asking questions, so there is hope here too:

```java run jvm throws
import java.util.Arrays;

public class Main {
    static class Version {
        final int major, minor;
        Version(int major, int minor) {
            this.major = major;
            this.minor = minor;
        }
    }

    public static void main(String[] args) {
        Version[] releases = {
            new Version(1, 10), new Version(1, 9), new Version(2, 0)
        };
        Arrays.sort(releases);
    }
}
```
```output
Exception in thread "main" java.lang.ClassCastException: class Main$Version cannot be cast to class java.lang.Comparable (Main$Version is in unnamed module of loader 'app'; java.lang.Comparable is in module java.base of loader 'bootstrap')
	at java.base/java.util.ComparableTimSort.countRunAndMakeAscending(ComparableTimSort.java:320)
	at java.base/java.util.ComparableTimSort.sort(ComparableTimSort.java:188)
	at java.base/java.util.Arrays.sort(Arrays.java:1041)
	at Main.main(Main.java:16)
```

Sorting knows how to move elements around, but not which version is "smaller". The text of the exception tells us what is missing: the `Comparable` interface.

## Natural order

`Comparable` contains a single method, `int compareTo(T other)`. It compares *this* object with another and returns a number of which only the **sign** matters:

- negative: I go before `other`;
- zero: it makes no difference which of us is first;
- positive: I go after `other`.

The letter `T` in angle brackets is the type we compare with. We write `Comparable<Version>` and get `compareTo(Version)`. We will look at how such parameters work in the chapter on generics.

```java run
import java.util.Arrays;

public class Main {
    static final class Version implements Comparable<Version> {
        final int major, minor;
        Version(int major, int minor) {
            this.major = major;
            this.minor = minor;
        }

        @Override
        public int compareTo(Version other) {
            int byMajor = Integer.compare(major, other.major);
            if (byMajor != 0) return byMajor;
            return Integer.compare(minor, other.minor);
        }

        @Override
        public String toString() { return major + "." + minor; }
    }

    public static void main(String[] args) {
        Version[] releases = {
            new Version(1, 10), new Version(1, 9), new Version(2, 0)
        };
        Arrays.sort(releases);
        System.out.println(Arrays.toString(releases));

        String[] asText = {"1.10", "1.9", "2.0"};
        Arrays.sort(asText);
        System.out.println(Arrays.toString(asText));
    }
}
```
```output
[1.9, 1.10, 2.0]
[1.10, 1.9, 2.0]
```

Compare the lines of output. Text is sorted character by character, and `1.10` ends up before `1.9` because the character `1` is less than `9`. Our class, however, knows that 10 is greater than 9. Order is part of what a type means, and who should define it if not the type itself.

An order built into a class through `Comparable` is called its **natural ordering**. Numbers have one (by magnitude), and so do strings (by character codes), dates (by time) and `Boolean` (`false` before `true`). Once you implement the interface, you immediately get everything that is built on it: `Arrays.sort`, `Collections.max`, `TreeMap`, binary search.

## The contract and the broken subtraction

Like `equals`, `compareTo` has obligations:

- **antisymmetry**: the sign of `a.compareTo(b)` is the opposite of the sign of `b.compareTo(a)`;
- **transitivity**: if `a > b` and `b > c`, then `a > c`;
- **consistency of zeros**: if `a` and `b` are "the same", they compare the same way with any `c`.

Old code often contains an elegant shortcut: `a - b` instead of `Integer.compare(a, b)`. Indeed, the difference is negative when `a` is smaller. Almost always.

```java run
int warm = 2_000_000_000;
int cold = -2_000_000_000;

System.out.println(warm - cold);
System.out.println(Integer.compare(warm, cold));
System.out.println(Integer.compare(5, 3) + " " + Integer.compare(3, 5));
```
```output
-294967296
1
1 -1
```

The difference is four billion, which does not fit into an `int`, and the sign flips. According to subtraction, two billion is *less* than minus two billion. On test data from 1 to 100 such code works flawlessly, and it breaks at a customer's site. Use `Integer.compare`, `Long.compare` and `Double.compare`: they do not subtract, they compare.

What happens when the contract is broken? Sorting checks it only in passing, so the consequences vary. Most often you simply get the wrong order without any message. And sometimes the `TimSort` algorithm notices a contradiction while merging runs and throws an exception with a famous text. Here are both cases, one after the other:

```java run
import java.util.Arrays;
import java.util.Random;

public class Main {
    public static void main(String[] args) {
        Integer[] three = {2_000_000_000, -2_000_000_000, 0};
        Arrays.sort(three, (a, b) -> a - b);
        System.out.println(Arrays.toString(three));

        Random random = new Random(2);
        Integer[] many = new Integer[5000];
        for (int i = 0; i < many.length; i++) many[i] = random.nextInt();
        try {
            Arrays.sort(many, (a, b) -> a - b);
            System.out.println("no contradiction noticed");
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
[2000000000, -2000000000, 0]
Comparison method violates its general contract!
```

Three numbers were "sorted" with the largest one first, and nobody complained. On five thousand random numbers the contradiction surfaced. But there is no guarantee here either: change the generator's seed from 2 to 1, and the program will silently hand back a wrong array.

The notation `(a, b) -> a - b` is a **lambda**, a short form of an anonymous class with one method: parameters to the left of the arrow, the result to the right. The `try … catch` construct catches the exception so that the program lives to the end. Both topics lie ahead; the general idea is enough for now.

> [!WARNING]
> If you see "Comparison method violates its general contract!", sorting is not to blame. Search your comparison for a subtraction, a forgotten branch for zero, a `NaN`, or randomness along the lines of `Math.random() - 0.5`.

:::quiz
A comparison method returns `a.priority > b.priority ? 1 : -1`. What is wrong with it?
- [ ] Nothing, you are allowed to return any numbers
- [x] For equal priorities both directions give −1, so antisymmetry is broken
- [ ] The order will be descending instead of ascending
- [ ] The ternary operator must not be used in `compareTo`
! If the priorities are equal, `a` is "less" than `b`, and at the same time `b` is "less" than `a`. Sorting receives contradictory testimony. A third answer is needed, zero, and that is exactly what `Integer.compare` provides.
:::

## When there are many orders

There is one natural order, but life demands several. A list of students is sorted by surname one day, by score the next, then by date of birth. Besides, the class may belong to someone else, and there is no way to add `Comparable` to it.

For this there is a separate object acting as a judge, a **comparator**. The `Comparator<T>` interface has a method `int compare(T a, T b)` with the same contract about the sign. A comparator stands *outside* the class and is passed to the sort as an argument:

```java run
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class Main {
    static final class Student {
        private final String name;
        private final int score;
        private final String city;    // may be null

        Student(String name, int score, String city) {
            this.name = name;
            this.score = score;
            this.city = city;
        }

        String name() { return name; }
        int score() { return score; }
        String city() { return city; }

        @Override
        public String toString() { return name + ":" + score; }
    }

    public static void main(String[] args) {
        List<Student> group = new ArrayList<>();
        group.add(new Student("Taras", 91, "Lviv"));
        group.add(new Student("Émile", 78, null));
        group.add(new Student("Bohdan", 91, "Odesa"));
        group.add(new Student("Maria", 85, "Lviv"));

        group.sort(Comparator.comparing(Student::name));
        System.out.println(group);

        group.sort(Comparator.comparingInt(Student::score)
                .reversed()
                .thenComparing(Student::name));
        System.out.println(group);

        Comparator<String> nullsLast =
                Comparator.nullsLast(Comparator.naturalOrder());
        group.sort(Comparator.comparing(Student::city, nullsLast)
                .thenComparing(Student::name));
        System.out.println(group);
    }
}
```
```output
[Bohdan:91, Maria:85, Taras:91, Émile:78]
[Bohdan:91, Taras:91, Maria:85, Émile:78]
[Maria:85, Taras:91, Bohdan:91, Émile:78]
```

Let us see how it is put together. `Student::name` is a **method reference**, shorthand for "take a student and call `name()`". `Comparator.comparing` accepts such a way of getting a key and builds a ready-made comparator from it. After that, comparators stack like building blocks:

| Method | What it does |
|---|---|
| `comparing(key)` | compare by the key in its natural order |
| `comparingInt(key)` | the same for `int`, without boxing into objects |
| `reversed()` | reverse the order of *everything* assembled so far |
| `thenComparing(key)` | if it is zero so far, compare by this as well |
| `nullsFirst(c)`, `nullsLast(c)` | put `null` at the beginning or at the end |

One trap is already highlighted in the table: `reversed()` reverses the whole chain before it. Had we written `comparingInt(score).thenComparing(name).reversed()`, the names would run from Z to A as well. To reverse a single key, pass a separate order for it: `thenComparing(Student::name, Comparator.reverseOrder())`.

Now look closely at the first line of output. Why does Émile come after Taras? Strings are compared by Unicode character codes, and accented letters such as `É`, `Ö` and `Ł` have larger codes there than `Z`. Lower-case `a`, too, comes after capital `Z`. For internal identifiers that does not matter, but a list of surnames on the screen will come out absurd.

For such cases there is `java.text.Collator`, a comparator that knows the alphabet of a particular language:

```java run
import java.text.Collator;
import java.util.Arrays;
import java.util.Locale;

public class Main {
    public static void main(String[] args) {
        String[] names = {"Zoé", "Émile", "Bruno", "Élodie", "Anne"};
        Arrays.sort(names);
        System.out.println(Arrays.toString(names));

        Collator french = Collator.getInstance(Locale.FRENCH);
        Arrays.sort(names, french);
        System.out.println(Arrays.toString(names));
    }
}
```
```output
[Anne, Bruno, Zoé, Élodie, Émile]
[Anne, Bruno, Élodie, Émile, Zoé]
```

## Stability: why remember the old order

When a comparator returns zero, in what order will the elements end up? For objects Java guarantees: in the same order they were in before sorting. Such a sort is called **stable**.

This lets you sort in several passes. Click the "name" column in a table, then the "score" column: students with the same score will stay ordered by name.

```java run
String[] words = {"lion", "owl", "cat", "wolf", "bear", "ox"};
Arrays.sort(words, Comparator.comparingInt(String::length));
System.out.println(Arrays.toString(words));
```
```output
[ox, owl, cat, lion, wolf, bear]
```

Words of the same length kept their relative order: `owl` comes before `cat` because that is how they came in. Arrays of primitives, incidentally, are sorted by a different, unstable algorithm, and that hurts nobody: two equal `int`s cannot be told apart.

## When compareTo disagrees with equals

The documentation strongly recommends that `a.compareTo(b) == 0` if and only if `a.equals(b)`. This is called being *consistent with equals*. It is a recommendation, not a requirement, and the standard library itself has a famous offender:

```java run
BigDecimal a = new BigDecimal("1.0");
BigDecimal b = new BigDecimal("1.00");
System.out.println(a.equals(b) + " " + a.compareTo(b));

Set<BigDecimal> hashed = new HashSet<>();
hashed.add(a);
hashed.add(b);
Set<BigDecimal> sorted = new TreeSet<>();
sorted.add(a);
sorted.add(b);
System.out.println(hashed.size() + " " + sorted.size());
System.out.println(sorted);
```
```output
false 0
2 1
[1.0]
```

`BigDecimal` considers `1.0` and `1.00` equal in magnitude but different as objects, because their scales differ. Two sets drew opposite conclusions from that. `HashSet` asks `equals` and sees two elements. `TreeSet` keeps its elements in order and uses *only* comparison: to it, zero means "already have one", so the second element was rejected.

The same trap awaits your own comparators. The set `new TreeSet<>(Comparator.comparingInt(Student::score))` will keep only one student per score. The rest will vanish without any message.

> [!TIP]
> For `TreeSet` and `TreeMap`, always carry the comparison through to the end: as the last link, add a `thenComparing` on a field that is unique, an ID number for example. Then zero will really mean the same object.

:::quiz
A `TreeSet` with the comparator `Comparator.comparingInt(String::length)` was given "cat", "dog", "horse", "cat". How many elements are in the set?
- [ ] 4
- [ ] 3
- [x] 2
- [ ] 1
! To this set, strings of the same length are indistinguishable. "cat" and "dog" have 3 characters each, so "dog" was rejected as a duplicate. That leaves "cat" and "horse". Nobody asks `equals` here.
:::

## Comparable or Comparator?

- **Comparable** when the type has one obvious order: versions, dates, sums in a single currency.
- **Comparator** when there are several orders, when an order is needed in one place only, or when the class is not yours.

If in doubt, choose a comparator. A person has no natural order: by surname, by age, by height? A `Student` class that suddenly turns out to be `Comparable` only makes the reader guess what it is compared by.

> [!DEEP]
> The comparator interface declares `compare`, but it also contains `reversed`, `thenComparing` and other methods that have bodies. These are `default` methods, which appeared in Java 8. Each returns a *new* comparator and leaves the old one unchanged, so the line `comparator.reversed();` without an assignment does nothing, just like `text.trim();` for a string.

:::exercise The queue at the hospital
Patients are seen according to these rules. First by urgency: the higher the number, the sooner. With equal urgency, older patients go first. If the age is the same too, then by name in the usual string order.

Complete the `ORDER` comparator. The program must print the names, separated by a comma and a space, in the order in which the patients are seen.

@hint Start with `Comparator.comparingInt(Patient::urgency)`. Which method turns it into descending order?
@hint If you write `.thenComparingInt(Patient::age).reversed()`, the urgency will be reversed as well. Pass a separate order for the age: `thenComparing(Patient::age, Comparator.reverseOrder())`.
@hint As the last link add `.thenComparing(Patient::name)`.

```java starter
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class Main {
    static final class Patient {
        private final String name;
        private final int urgency;
        private final int age;
        Patient(String name, int urgency, int age) {
            this.name = name;
            this.urgency = urgency;
            this.age = age;
        }
        String name() { return name; }
        int urgency() { return urgency; }
        int age() { return age; }
    }

    // TODO: urgency ↓, age ↓, name ↑
    static final Comparator<Patient> ORDER =
            Comparator.comparing(Patient::name);

    public static void main(String[] args) {
        List<Patient> queue = new ArrayList<>();
        queue.add(new Patient("Nazar", 2, 30));
        queue.add(new Patient("Halyna", 5, 41));
        queue.add(new Patient("Borys", 2, 67));
        queue.add(new Patient("Daryna", 5, 41));
        queue.add(new Patient("Lev", 5, 8));

        queue.sort(ORDER);
        StringBuilder line = new StringBuilder();
        for (Patient p : queue) {
            if (line.length() > 0) line.append(", ");
            line.append(p.name());
        }
        System.out.println(line);
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class Main {
    static final class Patient {
        private final String name;
        private final int urgency;
        private final int age;
        Patient(String name, int urgency, int age) {
            this.name = name;
            this.urgency = urgency;
            this.age = age;
        }
        String name() { return name; }
        int urgency() { return urgency; }
        int age() { return age; }
    }

    static final Comparator<Patient> ORDER =
            Comparator.comparingInt(Patient::urgency).reversed()
                    .thenComparing(Patient::age, Comparator.reverseOrder())
                    .thenComparing(Patient::name);

    public static void main(String[] args) {
        List<Patient> queue = new ArrayList<>();
        queue.add(new Patient("Nazar", 2, 30));
        queue.add(new Patient("Halyna", 5, 41));
        queue.add(new Patient("Borys", 2, 67));
        queue.add(new Patient("Daryna", 5, 41));
        queue.add(new Patient("Lev", 5, 8));

        queue.sort(ORDER);
        StringBuilder line = new StringBuilder();
        for (Patient p : queue) {
            if (line.length() > 0) line.append(", ");
            line.append(p.name());
        }
        System.out.println(line);
    }
}
```
```output
Daryna, Halyna, Lev, Borys, Nazar
```
:::

## Summary

- `compareTo` and `compare` return a negative number, zero or a positive one; only the sign matters.
- Compare with `Integer.compare` and similar methods. Subtraction breaks on overflow.
- `Comparable` builds one natural order into a class, `Comparator` describes any other from the outside and is assembled from `comparing`, `thenComparing`, `reversed` and `nullsLast`.
- Sorting objects is stable: equal elements keep their relative order.
- `TreeSet` and `TreeMap` treat as a duplicate anything for which the comparison gave zero, and do not ask `equals`.
- For an alphabetical order meant for people, use `Collator`.

Several times in our examples an `Integer` flashed by where we are used to an `int`. It is time to find out who that is and what it costs.
