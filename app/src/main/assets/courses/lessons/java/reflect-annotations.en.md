# Annotations

A sign-up form: the name must not be empty, the age must be from 14 to 120, the password at least 8 characters long. The classic check looks like this:

```java
static List<String> check(SignUp form) {
    List<String> errors = new ArrayList<>();
    if (form.name == null || form.name.isBlank())
        errors.add("name: blank");
    if (form.age < 14 || form.age > 120)
        errors.add("age: must be from 14 to 120");
    // … eight more fields, and then twenty more forms
    return errors;
}
```

The rule about the age lives a hundred lines away from the age itself. Add a field and you will forget the check. It would be nice to write the requirement where it makes sense, right above the field:

```java
@NotBlank String name;
@Range(min = 14, max = 120) int age;
```

By the end of the lesson these two lines will work. But first we have to get rid of the most common misconception: that an annotation *does* something.

## A label on a box

An **annotation** is a label. The box says "fragile". The label does not catch the box when it falls. It makes sense only because a porter *reads* it and is more careful. Take the porter away and the inscription becomes decoration.

In Java there are three kinds of reader:

```text
 @Annotation in the source
      │
      ├─▶ compiler             @Override, @FunctionalInterface
      ├─▶ code generator       Dagger, Room, Lombok
      │   (at compile time)
      └─▶ program              JUnit, Spring, our validator
          (reflection)
```

The built-in annotations you have already met are read by the compiler:

| Annotation | What it says |
|---|---|
| `@Override` | "I am overriding an ancestor's method", otherwise an error |
| `@FunctionalInterface` | "there is exactly one abstract method here" |
| `@Deprecated` | "do not use this"; `since` says since when, `forRemoval = true` promises removal |
| `@SuppressWarnings("unchecked")` | "I know about the warning, do not show it" |
| `@SafeVarargs` | "I handle the generic varargs safely" |

```java compile-fail
class Report {
    @Override
    public String tostring() { return "report"; }
}
```

Here the compiler refuses to build the program: `method does not override or implement a method from a supertype`. Without the label it would have said nothing, and you would have spent a long time wondering why `Report@1b6d3586` is printed.

## An annotation of our own

The declaration resembles an interface, only with an `@` sign. Methods without parameters describe the **elements**, that is, the data on the label:

```java
@interface Range {
    int min() default 0;       // has a default value
    int max();                 // required
}
```

The type of an element can only be something that can be written directly into the class file: a primitive, `String`, `Class`, an enum, another annotation, or an array of these. The value must be a constant known at compile time, and never `null`:

```java compile-fail
@interface Range { int max(); }

class Form {
    static int limit = readLimit();
    static int readLimit() { return 120; }

    @Range(max = limit)        // not a constant!
    int age;
}
```

The compiler answers `element value must be a constant expression`. That is logical: the label is stuck on at the factory, and `limit` becomes known only in the shop.

There is a pleasant shortcut. If an element is called `value` and it is the only one you set, the name can be omitted: `@Column("user_name")` instead of `@Column(value = "user_name")`. And an array with a single element can be written without braces.

### Why my annotation does not work

Let us decorate a class and try to read the label by reflection:

```java run
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

public class Main {
    @interface Silent { String value(); }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Loud { String value(); }

    @Silent("shhh")
    @Loud("hey")
    static class Box { }

    public static void main(String[] args) {
        System.out.println(Box.class.getAnnotation(Silent.class));
        System.out.println(Box.class.getAnnotation(Loud.class).value());
        System.out.println(Box.class.getAnnotations().length);
    }
}
```
```output
null
hey
1
```

The first annotation vanished without trace. The point is *how long* a label lives, and that is determined by **`@Retention`**:

| Policy | Where the annotation exists | Who needs it |
|---|---|---|
| `SOURCE` | only in the source text | the compiler and code generators |
| `CLASS` | in the `.class` file as well | tools that read bytecode |
| `RUNTIME` | available to reflection | the program itself |

If you specify nothing, `CLASS` applies. That is why `getAnnotation` returned `null`, although the label was there in the class file. A forgotten `@Retention(RUNTIME)` is mistake number one for everybody writing their first annotation: everything compiles, nothing fails, and nothing happens.

The second useful mark is **`@Target`**. It restricts where the label may be stuck: `TYPE`, `FIELD`, `METHOD`, `PARAMETER`, `CONSTRUCTOR` and so on. With it, a senseless use is stopped by the compiler:

```java compile-fail
import java.lang.annotation.ElementType;
import java.lang.annotation.Target;

@Target(ElementType.FIELD)
@interface NotBlank { }

@NotBlank                      // a class is not a field
class Form { }
```

Annotations that describe annotations are called **meta-annotations**. There are only a few of them, and you already know the two most important.

:::quiz
You wrote `@interface Audit { }` and marked a method with it, but `method.isAnnotationPresent(Audit.class)` returns `false`. What is the most likely reason?
- [ ] An annotation without elements counts as empty and is not stored
- [ ] The method is private, so `setAccessible(true)` is needed first
- [x] `@Retention(RetentionPolicy.RUNTIME)` is missing
- [ ] `@Target(ElementType.METHOD)` is missing
! Without an explicit policy the annotation stays in the class file, but reflection does not see it. Without `@Target` you can in fact stick it almost anywhere. Empty marker annotations are perfectly normal, and reading annotations does not require opening up access.
:::

## The validator

We have everything we need. Let us write two annotations and the "porter" who reads them:

```java run
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Field;
import java.util.List;
import java.util.TreeSet;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    @interface NotBlank { }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    @interface Range {
        int min() default 0;
        int max();
    }

    static class SignUp {
        @NotBlank String name;
        @Range(min = 14, max = 120) int age;
        String about;                       // no requirements

        SignUp(String name, int age) {
            this.name = name;
            this.age = age;
        }
    }

    static List<String> validate(Object form)
            throws IllegalAccessException {
        var errors = new TreeSet<String>();  // stable order
        for (Field field : form.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            Object value = field.get(form);

            if (field.isAnnotationPresent(NotBlank.class)
                    && (value == null || value.toString().isBlank())) {
                errors.add(field.getName() + ": blank");
            }
            Range range = field.getAnnotation(Range.class);
            if (range != null) {
                int number = (int) value;
                if (number < range.min() || number > range.max()) {
                    errors.add(field.getName() + ": " + number
                            + " not in range " + range.min()
                            + "–" + range.max());
                }
            }
        }
        return List.copyOf(errors);
    }

    public static void main(String[] args) throws Exception {
        System.out.println(validate(new SignUp("Olia", 30)));
        System.out.println(validate(new SignUp("  ", 7)));
    }
}
```
```output
[]
[age: 7 not in range 14–120, name: blank]
```

The validator knows nothing about `SignUp`. Add twenty forms, and you will not have to write a single line of checks. The rule stands above the field, visible at first glance and harder to forget. This is roughly how Jakarta Validation works in large web applications, only with several dozen rules.

> [!DEEP]
> What is `range`, on which we call `min()`? You never wrote a class that implements `Range`. The class file holds only "name–value" pairs, and when the annotation is read the reflection library creates an intermediary object on the fly, which answers the call to `min()` with a value from a map. This is a dynamic proxy, and the next lesson teaches you to make your own.

### Where checks belong

Annotations are easily turned into a second programming language. When you see `@If(field = "country", is = "UA", then = @Required)`, it is time to stop: logic that can be neither debugged nor tested separately should live in ordinary code. A label is good for short statements about *one* thing: "required", "from 1 to 100", "the column is called this".

:::quiz
What changes in the way a program works if you delete the validator but leave the annotations `@NotBlank` and `@Range` above the fields?
- [x] Nothing will be checked, but the program will build and run
- [ ] The compiler will warn that nobody reads the annotations
- [ ] The JVM will check the values itself when they are assigned
- [ ] The program will fail with an error while the class is loading
! An annotation is data. Without code that reads it, it has no effect at all. The JVM does not know the meaning of your annotations and does nothing on their behalf.
:::

## Inheritance and repetition

Two more meta-annotations are less common, but without knowing them you may be surprised by the behaviour.

**`@Inherited`**: by default a subclass does not receive its ancestor's label. This meta-annotation changes the rule, but it works *only for classes and only through `extends`*. It has no effect on interfaces or overridden methods.

**`@Repeatable`** lets you stick the same annotation on several times. For this you also declare a container annotation, into which the compiler puts all the instances:

```java run
import java.lang.annotation.Inherited;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

public class Main {
    @Inherited
    @Retention(RetentionPolicy.RUNTIME)
    @interface Audited { }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Table { String value(); }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Schedules { Schedule[] value(); }

    @Repeatable(Schedules.class)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Schedule { String day(); int hour() default 9; }

    @Audited @Table("base")
    static class Job { }

    @Schedule(day = "Mon")
    @Schedule(day = "Fri", hour = 18)
    static class Backup extends Job { }

    public static void main(String[] args) {
        Class<?> type = Backup.class;
        System.out.println(type.isAnnotationPresent(Audited.class));
        System.out.println(type.isAnnotationPresent(Table.class));

        for (Schedule s : type.getAnnotationsByType(Schedule.class)) {
            System.out.println(s.day() + " at " + s.hour());
        }
        System.out.println(type.getAnnotation(Schedule.class));
    }
}
```
```output
true
false
Mon at 9
Fri at 18
null
```

The last line is a trap of the same family. When there are several instances, it is the container `Schedules` that hangs on the class, and formally there is no separate `Schedule`. Use `getAnnotationsByType`: it looks inside the container too.

## Generating code at compile time

Reflection has two drawbacks: it costs time at run time and finds errors too late. The second group of annotation readers works differently. An **annotation processor** is an add-on to the compiler. The compiler shows it the marked elements, and it can either complain or *write a new file*:

```text
 round 1:  your files ─▶ processor ─▶ UserDao_Impl.java
 round 2:  UserDao_Impl.java ─▶ processor ─▶ nothing new
           everything compiled together ─▶ .class
```

The rounds are repeated as long as new files appear, since generated code may contain annotations as well. The processor itself looks roughly like this:

```java
@SupportedAnnotationTypes("app.Entity")
public class EntityProcessor extends AbstractProcessor {
    @Override
    public boolean process(Set<? extends TypeElement> annotations,
                           RoundEnvironment round) {
        for (Element e : round.getElementsAnnotatedWith(Entity.class)) {
            if (e.getKind() != ElementKind.CLASS) {
                processingEnv.getMessager().printMessage(
                        Diagnostic.Kind.ERROR, "classes only", e);
            }
            // processingEnv.getFiler().createSourceFile(...)
        }
        return true;
    }
}
```

Notice that there is no `Class` or `Field` here, there is `Element` instead. The classes have not been compiled yet and cannot be loaded; the processor sees only the structure of the source text.

| | Reflection | Annotation processor |
|---|---|---|
| When it works | at run time | at compile time |
| Where an error shows up | on the user's device | on your screen |
| Speed | there is overhead | ordinary code, no overhead |
| Complexity | a few lines | a separate module and build |
| Who does it this way | JUnit, Spring, Gson | Room, Dagger, MapStruct |

On Android the second way is especially popular: reflection slows down start-up there and does not get on well with code shrinking. Lombok stands somewhat apart: it does not create new files but changes the compiler's internal tree, using non-public facilities.

:::quiz
A library checks the SQL query inside `@Query("SELECT * FROM usr")` and refuses to build the project because there is no table `usr`. How does it do that?
- [ ] By reflection in a static block
- [ ] Thanks to `@Retention(RUNTIME)` the JVM checks the string when the class is loaded
- [x] It is an annotation processor working inside the compiler
- [ ] The Java compiler knows the syntax of SQL
! The error appeared *during the build*, so the program's code has not run yet. Only an annotation processor can do that. This is how Room works on Android. Reflection would have found the error only after launch.
:::

:::exercise A table from a class
Write a method `ddl(Class<?> type)` that builds a table creation command from annotations. The class is marked with `@Table("name")`, the fields with `@Column(order, name, type, key)`.

- Skip fields without `@Column`.
- The columns go in ascending `order`, because reflection does not guarantee the order of fields.
- If `name` is an empty string, take the name of the field itself.
- For `key = true` add ` PRIMARY KEY` after the type.
- If the class has no `@Table`, throw an `IllegalArgumentException` with the text `no @Table: ` followed by the simple name of the class.

The format: `CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT)`.

@hint Collect the fields with `@Column` into a list and sort it: `Comparator.comparingInt(f -> f.getAnnotation(Column.class).order())`.
@hint For the commas a `StringJoiner(", ", "CREATE TABLE … (", ")")` comes in handy.

```java starter
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Table { String value(); }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Column {
        int order();
        String name() default "";
        String type() default "TEXT";
        boolean key() default false;
    }

    @Table("users")
    static class User {
        @Column(order = 2) String email;
        @Column(order = 3, name = "birth_year", type = "INTEGER") int year;
        @Column(order = 1, type = "INTEGER", key = true) long id;
        boolean selected;
    }

    static class Plain { }

    static String ddl(Class<?> type) {
        return "TODO";
    }

    public static void main(String[] args) {
        System.out.println(ddl(User.class));
        try {
            System.out.println(ddl(Plain.class));
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.StringJoiner;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Table { String value(); }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Column {
        int order();
        String name() default "";
        String type() default "TEXT";
        boolean key() default false;
    }

    @Table("users")
    static class User {
        @Column(order = 2) String email;
        @Column(order = 3, name = "birth_year", type = "INTEGER") int year;
        @Column(order = 1, type = "INTEGER", key = true) long id;
        boolean selected;
    }

    static class Plain { }

    static String ddl(Class<?> type) {
        Table table = type.getAnnotation(Table.class);
        if (table == null) {
            throw new IllegalArgumentException(
                    "no @Table: " + type.getSimpleName());
        }
        List<Field> fields = new ArrayList<>();
        for (Field field : type.getDeclaredFields()) {
            if (field.isAnnotationPresent(Column.class)) fields.add(field);
        }
        fields.sort(Comparator.comparingInt(
                f -> f.getAnnotation(Column.class).order()));

        var sql = new StringJoiner(", ",
                "CREATE TABLE " + table.value() + " (", ")");
        for (Field field : fields) {
            Column column = field.getAnnotation(Column.class);
            String name = column.name().isEmpty()
                    ? field.getName() : column.name();
            sql.add(name + " " + column.type()
                    + (column.key() ? " PRIMARY KEY" : ""));
        }
        return sql.toString();
    }

    public static void main(String[] args) {
        System.out.println(ddl(User.class));
        try {
            System.out.println(ddl(Plain.class));
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT, birth_year INTEGER)
no @Table: Plain
```
:::

You have just written the heart of an ORM, a library that links classes to database tables. The remaining thousands of its lines deal with edge cases.

## Summary

- An annotation is data next to an element of a program. It does not act; whoever reads it does: the compiler, a code generator or your program.
- Reading by reflection requires the `RUNTIME` policy. Without it the annotation is silently invisible.
- `@Target` keeps an annotation from being stuck where it does not belong, `@Inherited` passes it on to subclasses, `@Repeatable` allows several instances.
- Element values are compile-time constants only, and never `null`.
- An annotation processor moves the work from run time to compile time: faster, with early errors, but more complex.

One riddle remains: where did the object that answered `range.min()` come from? In the next lesson we create such objects ourselves and intercept any call.
