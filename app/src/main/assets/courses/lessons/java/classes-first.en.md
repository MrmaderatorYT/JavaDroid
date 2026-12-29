# Your first class: fields, methods, this

Imagine you keep the register of a student group. For each person you need a name, the year they enrolled and an average grade. We already know arrays, so the first thing that comes to mind is three arrays in which the same index means the same person:

```java run
String[] names  = {"Marko", "Olena", "Ihor"};
int[]    years  = {2024, 2023, 2025};
double[] grades = {71.5, 94.0, 88.2};

// Sort by name: Ihor should come first.
String t = names[0];
names[0] = names[2];
names[2] = t;

for (int i = 0; i < names.length; i++) {
    System.out.println(names[i] + ", " + years[i] + ", " + grades[i]);
}
```
```output
Ihor, 2024, 71.5
Olena, 2023, 94.0
Marko, 2025, 88.2
```

Ihor has just been given Marko's grades. We moved the names and forgot to move the other two arrays. The compiler says nothing, because from where it stands all is well: three arrays, and not a hint that they are connected. That connection exists only in our heads, and heads get distracted.

This approach is called *parallel arrays*, and the trouble with it goes beyond a single mistake. Add a new field, a phone number for instance, and you have to visit every place where the arrays are sorted, copied or passed to methods. We would like to tell the language plainly: "the name, the year and the grade travel together, they are one thing". That is exactly what classes are for.

## A class describes, an object exists

A **class** is a description of a new type: what data it consists of and what it can do. An **object**, or *instance* of a class, is a particular thing created from that description. There is one class and any number of objects, just as a whole street of houses can be built from one blueprint.

```java run
public class Main {
    public static void main(String[] args) {
        Student marko = new Student();
        marko.name = "Marko";
        marko.year = 2024;
        marko.grade = 71.5;

        Student olena = new Student();
        olena.name = "Olena";
        olena.year = 2023;
        olena.grade = 94.0;

        Student[] group = {olena, marko};
        for (Student s : group) {
            System.out.println(s.name + ", " + s.year + ", " + s.grade);
        }
    }
}

class Student {
    String name;
    int year;
    double grade;
}
```
```output
Olena, 2023, 94.0
Marko, 2024, 71.5
```

Variables declared directly in a class are called **fields**. Every object has its own set of fields: Marko's grade has nothing to do with Olena's. You reach a field through a dot. Now there is only one array, and mixing up the data is physically impossible: however you rearrange the elements, everything that belongs to a student moves along with that student.

`Student` has become a fully fledged type. You can pass it to methods, return it from them, put it into arrays, make it a field of another class. To the language it is a reference type just like the library's `String`, except that it has no literals in quotes of its own.

## What happens during new

The line `Student marko = new Student();` is short, but there is a lot of work in it. The JVM carries it out step by step:

1. It finds the class `Student`. If the program is using it for the first time, the class is loaded and initialised.
2. It allocates memory for the object on the heap: a header for internal use and room for all the fields.
3. It fills the fields with zeros.
4. It calls the **constructor**, special code that gets the object into shape. We did not write one, so an empty one added by the compiler runs. The whole next lesson is about constructors.
5. It returns a **reference** to the object, and the assignment puts it into the variable.

So the variable `marko` holds not a student but a reference to one, something like an address. The objects themselves live on the heap:

```text
   stack (main frame)            heap
 ┌────────────────┐       ┌────────────────────┐
 │ marko  ●───────┼──────►│ Student            │
 │                │       │  name  ●──► "Marko"│
 │                │       │  year  2024        │
 │                │       │  grade 71.5        │
 │                │       └────────────────────┘
 │                │       ┌────────────────────┐
 │ olena  ●───────┼──────►│ Student            │
 │                │       │  name  ●──► "Olena"│
 └────────────────┘       │  year  2023  ...   │
                          └────────────────────┘
```

This has a consequence that every beginner trips over. Assignment copies the *reference*, not the object:

```java run
public class Main {
    public static void main(String[] args) {
        Student first = new Student();
        first.name = "Marko";

        Student second = first;       // the same person, a second reference
        second.name = "Marko Tkach";
        System.out.println(first.name);
        System.out.println(first == second);

        Student twin = new Student(); // another person with the same name
        twin.name = "Marko Tkach";
        System.out.println(first == twin);
    }
}

class Student {
    String name;
}
```
```output
Marko Tkach
true
false
```

`second = first` did not create a new student. Now two variables point to one object, and a change made through one is visible through the other. As for `==`, on references it asks "is this the same object?", and for two different objects with identical contents it honestly answers `false`. How to teach objects to compare by content is covered in the lesson on `equals`.

> [!DEEP]
> In bytecode the expression `new Student()` is as many as three instructions: `new` allocates zeroed memory, `dup` duplicates the reference on top of the operand stack, and `invokespecial` calls the constructor and consumes one of the two copies. The other copy remains as the result of the expression. Between `new` and `invokespecial` the object already takes up space but is still "raw", and the bytecode verifier will not let anyone use it.

## Fields have values from the start

Why zero the memory at all? Because somebody else's object may have been lying in that very spot of the heap a moment ago, and without a clean-up you would see its remains. In C that is what happens, and it is an inexhaustible source of vulnerabilities. Java guarantees that a new field always has a predictable value:

| Field type | Default value |
|---|---|
| `byte`, `short`, `int`, `long` | `0` |
| `float`, `double` | `0.0` |
| `char` | the character with code 0, `'\u0000'` |
| `boolean` | `false` |
| any reference (`String`, an array, your own class) | `null` |

You can also give an initial value of your own right in the declaration: `int year = 2026;`.

Local variables are another matter. Java does not zero them; it demands that you assign a value yourself:

```java compile-fail
int count;
System.out.println(count);
```

`javac` answers: `variable count might not have been initialized`. (Here and later we quote the messages of `javac`. ECJ, the compiler built into JavaDroid, says the same in slightly different words.) The difference is no accident. The life of a local variable is in full view, all of it inside one method, so the compiler can prove that you forgot about it. A field may be filled in by various methods in an unknown order; that cannot be checked in advance, so the language settles for a safe zero.

:::quiz
A field is declared as `String name;` and the object has just been created with `new`. What does `System.out.println(s.name);` print?
- [ ] An empty string
- [ ] Nothing: the code does not compile, because the field is not initialised
- [ ] Random characters left over in memory
- [x] `null`
! `String` is a reference type, so a field of that type starts out as `null`, and `println` prints that word literally. The empty string `""` is a real object, and somebody would have to assign it. A compilation error would await a local variable, not a field.
:::

## Methods: data and behaviour side by side

So far our class is just a box with three compartments. Suppose we need to know whether a student gets a scholarship. We could write a static method somewhere in `Main` and pass the student to it. But then knowledge about students would be scattered all over the program. It is better to put the method where the data lives:

```java run
public class Main {
    public static void main(String[] args) {
        Student olena = new Student();
        olena.name = "Olena";
        olena.addGrade(90);
        olena.addGrade(98);

        Student marko = new Student();
        marko.name = "Marko";
        marko.addGrade(70);

        System.out.println(olena.describe());
        System.out.println(marko.describe());
    }
}

class Student {
    String name;
    int sum;
    int count;

    void addGrade(int grade) {
        sum += grade;
        count++;
    }

    double average() {
        return count == 0 ? 0 : (double) sum / count;
    }

    String describe() {
        String note = average() >= 90 ? "scholarship" : "no scholarship";
        return name + ": " + average() + ", " + note;
    }
}
```
```output
Olena: 94.0, scholarship
Marko: 70.0, no scholarship
```

These methods do not have the word `static` in front of them that you are used to. They are **instance methods**: they are called *on an object*. Inside `addGrade` the word `sum` means "my sum", that is, the field of the very object that stands before the dot. In the call `olena.addGrade(90)` it is Olena's sum, in `marko.addGrade(70)` it is Marko's. The code of the method is the same, the data is different every time.

Notice how the class itself has changed, too. Instead of a ready-made average it stores a sum and a count, and works the average out. Those who call `average()` do not know that and do not have to. Tomorrow we could store all the grades in an array, and the code outside would not change.

## this: who exactly

How does the method know whose fields to work with? In the call `olena.addGrade(90)` the JVM passes not one argument but two: a reference to Olena and the number 90. The first parameter is hidden, and its name is **this**. The compiler reads `sum += grade` as `this.sum += grade`.

Usually you can leave `this` out. It becomes mandatory when a method parameter has the same name as a field. The parameter then *shadows* the field, and the plain name means the parameter:

```java run
public class Main {
    public static void main(String[] args) {
        Student s = new Student();
        s.renameWrong("Iryna");
        System.out.println(s.name);
        s.rename("Iryna");
        System.out.println(s.name);
    }
}

class Student {
    String name = "no name";

    void renameWrong(String name) {
        name = name;            // the parameter is assigned to itself
    }

    void rename(String name) {
        this.name = name;       // field = parameter
    }
}
```
```output
no name
Iryna
```

The method `renameWrong` is perfectly legal and does nothing. An IDE usually highlights such a line, and that warning is worth reading.

Another use of `this` is to pass *yourself* to somebody else. For example, a student signs up for a course: `course.enroll(this)`. And if a method ends with `return this;`, calls can be joined into a chain, as you have already done with `StringBuilder`: `sb.append("a").append("b")`.

:::quiz
What does `this` mean inside the method `average()` during the call `group[1].average()`?
- [ ] The class `Student` in general
- [x] The same object that `group[1]` points to
- [ ] A fresh copy of the object `group[1]`, made for the call
- [ ] The array `group`
! `this` is a reference to the object standing before the dot. Only the reference is copied, so changes made to the fields through `this` stay in the object after the call as well.
:::

## null: a reference to nowhere

A reference variable may point to nothing at all. There is a special value for that, `null`. You may store it, compare it and print it, but you may not ask "nobody" for anything:

```java run jvm throws
public class Main {
    public static void main(String[] args) {
        Course java = new Course();
        java.title = "Java Core";
        System.out.println(java.title);
        System.out.println(java.teacher.name.length());
    }
}

class Course {
    String title;
    Teacher teacher;
}

class Teacher {
    String name;
}
```
```output
Java Core
Exception in thread "main" java.lang.NullPointerException: Cannot read field "name" because "<local1>.teacher" is null
	at Main.main(Main.java:6)
```

The program died of a `NullPointerException`, NPE for short. It is the most common exception in the Java world, so learn to read it calmly. The message says everything you need: the field `name` could not be read because `teacher` is `null`. Indeed, we never appointed a teacher for the course, and `new Course()` put the default value there.

It was not always this detailed. The JVM used to report only the line number, and in an expression like `a.b.c.d()` you had to guess what exactly was empty: `a`, `a.b` or `a.b.c`. Precise messages appeared in Java 14 (JEP 358), and since Java 15 they have been on without any extra flags. The JVM does not watch your variables all the time: it puts the explanation together after the crash, by analysing the bytecode around the point of failure.

> [!NOTE]
> `<local1>` in place of `java` means the class was compiled without the names of local variables: in bytecode they only have numbers. With the flag `javac -g` the name would have been kept. On Android the program is run by ART, which has wording of its own: `Attempt to read from field ... on a null object reference`. Different words, same meaning.

What should you do about `null`? The worst idea is to put `if (x != null)` next to every dot. It is better to ask why the reference is empty in the first place. If a course without a teacher makes no sense, such a course should not be created at all, and in the next lesson we will learn to forbid it. If the emptiness is legitimate (the teacher has not been chosen yet), check it once, in a method of the course itself:

```java
String teacherName() {
    return teacher == null ? "not appointed yet" : teacher.name;
}
```

> [!WARNING]
> An array of objects is an array of references. `new Student[30]` does not create a single student, only thirty `null` values. The line `group[0].name = "Marko";` fails with an NPE straight away. First you need `group[0] = new Student();`.

:::quiz
How many `Student` objects does this code create?

`Student[] g = new Student[3]; g[0] = new Student(); g[1] = g[0]; Student x = g[1];`
- [x] One
- [ ] Two
- [ ] Three
- [ ] Four
! Only `new Student()` creates an object of the class, and it is executed once here. `new Student[3]` creates an array of three `null`s. The other assignments copy a reference to the same object, and `g[2]` simply stays `null`.
:::

:::exercise Step counter
Write a class `Tracker` with the fields `name` (a string) and `steps` (an integer) and three methods:

- `walk(int steps)` adds steps to those already counted. The parameter has the same name as the field on purpose.
- `isAheadOf(Tracker other)` returns `true` if this object has more steps than `other`.
- `describe()` returns a string like `Olia: 1500`.

The method `main` is ready, you do not need to change it.

@hint In `walk` the plain name `steps` means the parameter. Reach the field through `this`.
@hint `isAheadOf` can see the fields of both objects: its own `steps` and `other.steps`.

```java starter
public class Main {
    public static void main(String[] args) {
        Tracker olia = new Tracker();
        olia.name = "Olia";
        Tracker petro = new Tracker();
        petro.name = "Petro";

        olia.walk(1000);
        olia.walk(500);
        petro.walk(1200);

        System.out.println(olia.describe());
        System.out.println(petro.describe());
        System.out.println(olia.isAheadOf(petro));
        System.out.println(petro.isAheadOf(petro));
    }
}

class Tracker {
    String name;
    int steps;

    void walk(int steps) {
        // TODO
    }

    boolean isAheadOf(Tracker other) {
        return false; // TODO
    }

    String describe() {
        return ""; // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Tracker olia = new Tracker();
        olia.name = "Olia";
        Tracker petro = new Tracker();
        petro.name = "Petro";

        olia.walk(1000);
        olia.walk(500);
        petro.walk(1200);

        System.out.println(olia.describe());
        System.out.println(petro.describe());
        System.out.println(olia.isAheadOf(petro));
        System.out.println(petro.isAheadOf(petro));
    }
}

class Tracker {
    String name;
    int steps;

    void walk(int steps) {
        this.steps += steps;
    }

    boolean isAheadOf(Tracker other) {
        return steps > other.steps;
    }

    String describe() {
        return name + ": " + steps;
    }
}
```
```output
Olia: 1500
Petro: 1200
true
false
```
:::

## Summary

- A class describes a type: fields hold data, methods work with it. An object is a particular instance on the heap.
- `new` allocates memory, zeroes the fields, calls the constructor and returns a reference.
- A variable holds a reference. Assignment copies it, and `==` checks whether it is the same object.
- `this` is a hidden parameter, a reference to the object the method was called on.
- An attempt to go through `null` gives a `NullPointerException`, and the message shows exactly which reference is empty.

After `new` our student is still nameless, and nothing forces the programmer to fill in the fields. Let us fix that with constructors.
