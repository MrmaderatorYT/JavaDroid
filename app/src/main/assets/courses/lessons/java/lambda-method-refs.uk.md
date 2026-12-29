# Посилання на методи

Погляньте на ці лямбди й спробуйте знайти в них щось спільне:

```java
s -> s.length()
s -> System.out.println(s)
s -> Integer.parseInt(s)
() -> new ArrayList<>()
```

Жодна не робить нічого власного. Кожна одразу передає роботу готовому методу чи конструктору разом з усім, що отримала. Це все одно що найняти посередника, єдина робота якого — переказувати слово в слово. Чи не простіше дати номер телефону тієї людини, з якою треба поговорити?

Java дозволяє саме це. Запис `String::length` означає «ось метод, викликайте його напряму». Це **посилання на метод** (method reference):

```java run
List<String> words = List.of("кіт", "ящірка", "лис");

words.forEach(w -> System.out.println(w));   // через посередника
words.forEach(System.out::println);          // напряму
```
```output
кіт
ящірка
лис
кіт
ящірка
лис
```

Результат той самий, тип теж той самий: `Consumer<String>`. Подвійна двокрапка нічого не викликає, тому й дужок із аргументами немає. Вона лише *називає* метод, а викличе його той, хто отримає посилання.

## Чотири види

Запис виглядає однаково, `щось::ім'я`, але ліворуч може стояти різне, і від цього залежить, куди потраплять аргументи. Видів рівно чотири:

| Вид | Приклад | Рівноцінна лямбда |
|---|---|---|
| статичний метод | `Integer::parseInt` | `s -> Integer.parseInt(s)` |
| метод конкретного об'єкта | `System.out::println` | `x -> System.out.println(x)` |
| метод *якогось* об'єкта типу | `String::length` | `s -> s.length()` |
| конструктор | `ArrayList::new` | `() -> new ArrayList<>()` |

Перший і другий прості: усі аргументи йдуть у дужки. Третій вид потребує уваги.

### Перший аргумент стає отримувачем

`String::length` виглядає так, ніби `length` статичний. Але ж він не статичний, йому потрібен рядок, у якого питатимуть довжину! Звідки він візьметься? З **першого аргументу** функції.

Коли аргументів два, перший стає об'єктом перед крапкою, а другий іде в дужки:

```java run
Function<String, Integer> length = String::length;
BiFunction<String, String, Boolean> starts = String::startsWith;
Comparator<String> order = String::compareToIgnoreCase;

System.out.println(length.apply("паляниця"));
System.out.println(starts.apply("паляниця", "пал"));
System.out.println(starts.apply("пал", "паляниця"));

List<String> names = new ArrayList<>(List.of("bob", "Eve", "Alice"));
names.sort(order);
System.out.println(names);
```
```output
8
true
false
[Alice, bob, Eve]
```

```text
BiFunction<String, String, Boolean>  starts

starts.apply( "паляниця" ,  "пал" )
                  │            │
                  ▼            ▼
             "паляниця".startsWith("пал")
```

Особливо гарно це працює з компараторами. `Comparator<String>` чекає функцію двох рядків, яка повертає `int`, а `compareToIgnoreCase` має один параметр. Але разом з отримувачем їх якраз два.

### Прив'язане й неприв'язане

Другий і третій види легко сплутати, тож порівняймо їх поруч:

```java run
String greeting = "Привіт";

Function<String, String> bound = greeting::concat;
BiFunction<String, String, String> unbound = String::concat;

System.out.println(bound.apply(", Одесо"));
System.out.println(unbound.apply("Добрий", " вечір"));
```
```output
Привіт, Одесо
Добрий вечір
```

`greeting::concat` — **прив'язане** (bound) посилання: об'єкт уже відомий, лишається сказати, що дописати. `String::concat` — **неприв'язане** (unbound): об'єкт прийде пізніше, першим аргументом. Простий спосіб розрізнити: подивіться, що ліворуч від `::`. Якщо змінна чи вираз — об'єкт прив'язано. Якщо ім'я класу, а метод не статичний, — об'єкт чекають серед аргументів.

:::quiz
Метод `isBefore(LocalDate other)` класу `LocalDate` не статичний. Який тип підходить для `LocalDate::isBefore`?
- [ ] `Predicate<LocalDate>`
- [ ] `Supplier<Boolean>`
- [x] `BiPredicate<LocalDate, LocalDate>`
- [ ] Жоден: для нестатичного методу ліворуч має стояти об'єкт
! Ліворуч ім'я класу, тож об'єкт прийде першим аргументом, а `other` — другим. Разом дві дати на вході й `boolean` на виході. `Predicate<LocalDate>` підійшов би для прив'язаного `someDate::isBefore`.
:::

## Конструктори й масиви

Конструктор — теж спосіб отримати результат з аргументів, тож і на нього можна посилатися. Замість імені методу пишуть `new`. Який саме з кількох конструкторів узяти, вирішує цільовий тип:

```java run
public class Main {
    record City(String name, int people) {
        City(String name) { this(name, 0); }
    }

    public static void main(String[] args) {
        java.util.function.Function<String, City> byName = City::new;
        java.util.function.BiFunction<String, Integer, City> full = City::new;

        System.out.println(byName.apply("Хуст"));
        System.out.println(full.apply("Одеса", 1_010_000));
    }
}
```
```output
City[name=Хуст, people=0]
City[name=Одеса, people=1010000]
```

Два однакові записи `City::new`, а конструктори різні: для `Function` компілятор узяв той, що з одним параметром, для `BiFunction` — з двома.

У масивів конструкторів немає, але мова робить для них виняток: `int[]::new` — це функція, яка бере довжину й створює масив. Де таке знадобиться? Generics не дають написати `new T[n]`, бо тип `T` стерто. Тому методи, які повинні повернути масив потрібного типу, просять *функцію*, що вміє його створити:

```java run
IntFunction<int[]> maker = int[]::new;
System.out.println(maker.apply(3).length);

List<String> list = List.of("а", "б", "в");
String[] array = list.toArray(String[]::new);
System.out.println(array.length + " " + array[2]);
```
```output
3
3 в
```

Колекція знає, скільки в ній елементів, а `String[]::new` знає, якого типу масив робити. Кожен відповідає за своє.

## Коли компілятор не може вибрати

Посилання називає лише ім'я методу, а методів із таким ім'ям буває кілька. Зазвичай компілятор обирає за цільовим типом: `System.out::println` має десять варіантів, і для `Consumer<String>` береться `println(String)`. Проте інколи підходять одразу два:

```java compile-fail
Function<Integer, String> f = Integer::toString;
System.out.println(f.apply(42));
```

`incompatible types: invalid method reference`, а далі `reference to toString is ambiguous`. У класі `Integer` є звичайний метод `toString()` без параметрів і статичний `toString(int)`. Перший підходить як неприв'язаний: `i -> i.toString()`. Другий підходить як статичний: `i -> Integer.toString(i)`. Обидва дадуть те саме, але компілятор цього не знає й вибирати навмання відмовляється.

Лікується так: `i -> Integer.toString(i)`, `Object::toString` або `String::valueOf`. Найпростіше завжди повернутися до лямбди, бо в ній виклик записано повністю.

:::quiz
Чому `Integer::toString` неоднозначне для `Function<Integer, String>`, а `Integer::parseInt` для `Function<String, Integer>` — ні?
- [ ] `parseInt` кидає виняток, тому компілятор перевіряє його першим
- [ ] `toString` успадковано з `Object`, а на успадковані методи посилатися не можна
- [x] `toString` є і статичний з `int`, і звичайний без параметрів, тож підходять обидва прочитання
- [ ] `parseInt` лише один, перевантажень у нього немає
! Для одного аргументу `Integer` запис можна прочитати двома способами. У `parseInt` перевантаження є, наприклад `parseInt(String, int)`, але для одного рядка годиться лише `parseInt(String)`. Другого прочитання теж немає: щоб викликати метод на самому аргументі, той мав би бути `Integer`, а тут він `String`.
:::

## Пастка: отримувача обчислюють одразу

Досі ми казали, що посилання рівноцінне лямбді. Майже. Для прив'язаних посилань є різниця, і на ній легко спіткнутися:

```java run
import java.util.function.Supplier;

public class Main {
    static class Sensor {
        private final int value;
        Sensor(int value) { this.value = value; }
        int read() { return value; }
    }

    static Sensor current = new Sensor(10);

    public static void main(String[] args) {
        Supplier<Integer> lambda = () -> current.read();
        Supplier<Integer> reference = current::read;

        current = new Sensor(99);

        System.out.println("лямбда:    " + lambda.get());
        System.out.println("посилання: " + reference.get());
    }
}
```
```output
лямбда:    99
посилання: 10
```

Правило таке: вираз ліворуч від `::` обчислюється **один раз, у момент створення посилання**, і отриманий об'єкт запам'ятовується. А тіло лямбди виконується **щоразу під час виклику**, тож вона щоразу заново читає поле `current`.

Звідси випливає й друга відмінність. Якщо ліворуч `null`, посилання впаде одразу, ще до того, як його хтось викличе:

```java run
String text = null;

Supplier<Integer> lambda = () -> text.length();
System.out.println("лямбду створено");

try {
    Supplier<Integer> reference = text::length;
    System.out.println("посилання створено");
} catch (NullPointerException e) {
    System.out.println("посилання: NPE під час створення");
}
try {
    lambda.get();
} catch (NullPointerException e) {
    System.out.println("лямбда: NPE під час виклику");
}
```
```output
лямбду створено
посилання: NPE під час створення
лямбда: NPE під час виклику
```

Сама різниця не добра й не погана. Рання помилка навіть корисніша: стек покаже місце, де взявся `null`, а не місце, де він через годину вибухнув. Але знати про неї треба, особливо коли IDE пропонує «замінити лямбду на посилання» одним дотиком. Заміна безпечна, якщо ліворуч стоїть змінна, яка вже не зміниться й не дорівнює `null`. Якщо ж там поле або виклик на кшталт `getConnection()::send`, подумайте, *коли* він має виконатися.

> [!DEEP]
> Чому так зроблено? Посилання — це вираз `об'єкт::метод`, і його ліва частина є звичайним підвиразом. У Java підвирази обчислюються, коли черга доходить до всього виразу. Тіло ж лямбди — це відкладений код, його ніхто не чіпає до виклику. Під капотом `current::read` компілюється приблизно як «візьми `current`, перевір на `null`, передай значення в `invokedynamic`». А додаткового прихованого методу для більшості посилань не потрібно: фабрика під'єднує потрібний метод напряму.

## this і super

Ліворуч може стояти й `this`: `this::validate` — звичне посилання на метод поточного об'єкта. Дозволено навіть `super::describe`, тобто реалізація з батьківського класу, повз власне перевизначення:

```java run
public class Main {
    static class Animal {
        String describe() { return "тварина"; }
    }

    static class Cat extends Animal {
        @Override
        String describe() { return "кіт"; }

        void show() {
            java.util.function.Supplier<String> own = this::describe;
            java.util.function.Supplier<String> parent = super::describe;
            System.out.println(own.get() + ", він же " + parent.get());
        }
    }

    public static void main(String[] args) {
        new Cat().show();
    }
}
```
```output
кіт, він же тварина
```

## Що читабельніше

Посилання коротше, але коротше не завжди означає зрозуміліше. Кілька орієнтирів:

- **Беріть посилання**, коли ім'я методу все пояснює: `String::strip`, `User::name`, `this::isValid`, `ArrayList::new`.
- **Лишайте лямбду**, коли в назвах губиться зміст. Порівняйте `ShippingCostCalculatorFactory::create` та `() -> create()`.
- **Лишайте лямбду**, коли аргумент треба хоч трохи змінити: `s -> s.length() + 1` на посилання не перетвориш.
- **Лишайте лямбду**, коли порядок аргументів неочевидний. З `BiFunction<String, String, Boolean>` і `String::contains` доведеться згадувати, хто кого містить, а `(text, word) -> text.contains(word)` каже це прямо.

> [!TIP]
> Довгу лямбду часто варто винести в метод із доброю назвою, а потім послатися на нього. `orders.removeIf(this::isExpired)` читається як речення, і метод `isExpired` можна окремо перевірити тестом.

Є ще одна звичка, яку варто засвоїти одразу. Метод `Comparator.comparing` бере функцію, що дістає ключ порівняння, і з посиланнями він читається майже як англійський текст:

```java run
import java.util.*;

public class Main {
    record Book(String title, int year) { }

    public static void main(String[] args) {
        List<Book> books = new ArrayList<>(List.of(
                new Book("Тигролови", 1944),
                new Book("Місто", 1928),
                new Book("Мина Мазайло", 1928)));

        books.sort(Comparator.comparingInt(Book::year)
                .thenComparing(Book::title));
        books.forEach(System.out::println);
    }
}
```
```output
Book[title=Мина Мазайло, year=1928]
Book[title=Місто, year=1928]
Book[title=Тигролови, year=1944]
```

«Порівняй за роком, потім за назвою». Три посилання і жодної стрілки.

:::exercise Фабрика фігур
Програма створює фігури за назвою. Замість ланцюжка `if` є мапа, у якій назві відповідає функція «сторона → фігура».

1. Наповніть мапу `makers`: під ключем `"квадрат"` — конструктор `Square`, під ключем `"коло"` — конструктор `Circle`. Обидва записи мають бути посиланнями на конструктори.
2. Відсортуйте список `shapes` за площею через `Comparator.comparingInt` і посилання на метод `area`.
3. Надрукуйте кожну фігуру через `forEach` і посилання на `println`.

Площа круга тут навмисно спрощена: `3 * r * r`.

@hint `makers.put("квадрат", Square::new);`
@hint Метод `area` оголошено в інтерфейсі, тож посилання має вигляд `Shape::area`.
@hint `println` викличе `toString`, а записи вже мають готовий.

```java starter
import java.util.*;
import java.util.function.*;

public class Main {
    interface Shape { int area(); }

    record Square(int side) implements Shape {
        public int area() { return side * side; }
    }

    record Circle(int r) implements Shape {
        public int area() { return 3 * r * r; }
    }

    public static void main(String[] args) {
        Map<String, IntFunction<Shape>> makers = new HashMap<>();
        // TODO: наповніть makers

        List<Shape> shapes = new ArrayList<>();
        String[] names = {"квадрат", "коло", "квадрат"};
        int[] sizes = {5, 2, 1};
        for (int i = 0; i < names.length; i++) {
            IntFunction<Shape> maker = makers.get(names[i]);
            if (maker != null) shapes.add(maker.apply(sizes[i]));
        }
        // TODO: відсортуйте за площею й надрукуйте
    }
}
```
```java solution
import java.util.*;
import java.util.function.*;

public class Main {
    interface Shape { int area(); }

    record Square(int side) implements Shape {
        public int area() { return side * side; }
    }

    record Circle(int r) implements Shape {
        public int area() { return 3 * r * r; }
    }

    public static void main(String[] args) {
        Map<String, IntFunction<Shape>> makers = new HashMap<>();
        makers.put("квадрат", Square::new);
        makers.put("коло", Circle::new);

        List<Shape> shapes = new ArrayList<>();
        String[] names = {"квадрат", "коло", "квадрат"};
        int[] sizes = {5, 2, 1};
        for (int i = 0; i < names.length; i++) {
            IntFunction<Shape> maker = makers.get(names[i]);
            if (maker != null) shapes.add(maker.apply(sizes[i]));
        }
        shapes.sort(Comparator.comparingInt(Shape::area));
        shapes.forEach(System.out::println);
    }
}
```
```output
Square[side=1]
Circle[r=2]
Square[side=5]
```
:::

## Підсумок

- Посилання на метод замінює лямбду, яка лише передає аргументи далі.
- Видів чотири: статичний метод, метод конкретного об'єкта, метод об'єкта з першого аргументу, конструктор (зокрема `int[]::new`).
- Перевантажений метод обирають за цільовим типом. Якщо підходять кілька, компілятор відмовиться, і тоді виручить лямбда.
- Вираз ліворуч від `::` обчислюється одразу й один раз. Лямбда читає все наново під час кожного виклику.
- Мета — читабельність. Якщо посилання змушує замислитися, лишіть лямбду.

Ми щойно побачили, що посилання «запам'ятовує» об'єкт. Лямбди теж уміють запам'ятовувати змінні довкола себе, але з одним суворим обмеженням. Чому воно саме таке й до чого тут стек, розберемо в уроці про замикання.
