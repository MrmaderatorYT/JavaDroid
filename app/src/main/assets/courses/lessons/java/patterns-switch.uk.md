# switch зі зразками

Довгі роки `switch` у Java вмів порівнювати лише з константами: числами, рядками, enum. Запитати «якого ти *типу*?» він не міг, і в програмах росли сходи `if … else if … instanceof`. У них три вади, і всі ми бачили в попередньому уроці: загальніша гілка може непомітно закрити конкретнішу, забутий випадок компілятор не помічає, а ще кожен рядок повторює ім'я змінної.

Java 21 навчила `switch` зразкам, і всі три вади зникли. Подивімося, як саме.

## Вибір за типом

```java run
public class Main {
    static String describe(Object value) {
        return switch (value) {
            case Integer i -> "ціле " + i;
            case Double d -> "дробове " + d;
            case String s -> "рядок із " + s.length() + " символів";
            case int[] array -> "масив із " + array.length + " чисел";
            default -> "щось типу " + value.getClass().getSimpleName();
        };
    }

    public static void main(String[] args) {
        System.out.println(describe(42));
        System.out.println(describe("кава"));
        System.out.println(describe(new int[] {1, 2, 3}));
        System.out.println(describe('x'));
    }
}
```
```output
ціле 42
рядок із 4 символів
масив із 3 чисел
щось типу Character
```

Після `case` стоїть той самий зразок типу, що й після `instanceof`. Віртуальна машина перебирає гілки згори вниз, на першому збігу присвоює змінну й виконує гілку. Змінна `s` живе тільки у своїй гілці, тож у сусідній її ім'я вільне.

У дужках після `switch` тепер може бути вираз будь-якого посилального типу, а не лише `int`, `String` чи enum.

## Додаткова умова: when

Самого типу часто замало. Уточнити гілку допомагає слово `when`, після якого йде будь-яка логічна умова. Таку умову називають **сторожем** (guard).

```java run
public class Main {
    static String water(Object temperature) {
        return switch (temperature) {
            case Integer t when t <= 0 -> "лід";
            case Integer t when t >= 100 -> "пара";
            case Integer t -> "рідина, " + t + "°";
            case String s when s.isBlank() -> "датчик мовчить";
            case String s -> "датчик каже: " + s;
            default -> "незрозумілі дані";
        };
    }

    public static void main(String[] args) {
        Object[] samples = {-5, 100, 36, "  ", "ремонт", 3.5};
        for (Object sample : samples) System.out.println(water(sample));
    }
}
```
```output
лід
пара
рідина, 36°
датчик мовчить
датчик каже: ремонт
незрозумілі дані
```

Гілка підходить, якщо збігся і тип, і сторож. Якщо сторож каже «ні», перевірка йде далі. Чому б не написати звичайний `if` усередині гілки? Бо, потрапивши в гілку, вийти з неї назад до вибору вже не можна. А зі сторожем усі випадки лишаються на одному рівні, як рядки таблиці.

## Порядок, за яким стежить компілятор

Переставмо гілки: загальний `Integer t` поставимо першим.

```java compile-fail
public class Main {
    static String water(Object temperature) {
        return switch (temperature) {
            case Integer t -> "рідина";
            case Integer t when t <= 0 -> "лід";
            default -> "незрозуміло";
        };
    }

    public static void main(String[] args) {
        System.out.println(water(-5));
    }
}
```

`this case label is dominated by a preceding case label`: цю гілку закриває попередня. У ланцюжку `if` така помилка давала б неправильну відповідь, а тут програма не збереться. Правило **домінування** просте:

- зразок без сторожа домінує над усіма наступними зразками того самого типу або його підтипів: після `case Number n` не можна писати `case Integer i`;
- зразок зі сторожем не домінує ні над чим, навіть якщо сторож завжди істинний. Компілятор умов не обчислює (хіба що це константа `true`);
- гілку без сторожа ставте останньою серед гілок свого типу.

Чи не суперечать одна одній умови сторожів, стежити й далі вам. Якби в прикладі з водою стояло `t <= 100` перед `t <= 0`, льоду ми б не побачили ніколи, і компілятор промовчав би.

:::quiz
Який порядок гілок скомпілюється?
- [ ] `case CharSequence c`, `case String s`, `default`
- [x] `case String s when s.isEmpty()`, `case CharSequence c`, `default`
- [ ] `case Object o`, `case String s`
- [ ] `case Number n`, `case Integer i when i > 0`, `default`
! `String` є підтипом `CharSequence` і `Object`, а `Integer` — підтипом `Number`. Якщо загальніший зразок без сторожа стоїть вище, він домінує, і сторож у нижчої гілки вже не рятує. Правильний порядок — від конкретного до загального.
:::

## Що робити з null

Традиційно `switch` на `null` кидає `NullPointerException`. Зі зразками можна обробити `null` окремою гілкою:

```java run
public class Main {
    static String greet(Object name) {
        return switch (name) {
            case null -> "а де ім'я?";
            case String s -> "вітаю, " + s;
            default -> "дивне ім'я";
        };
    }

    static String old(String name) {
        return switch (name) {
            case "Оля" -> "привіт";
            default -> "вітаю";
        };
    }

    public static void main(String[] args) {
        System.out.println(greet(null));
        System.out.println(greet("Іване"));
        try {
            System.out.println(old(null));
        } catch (NullPointerException e) {
            System.out.println("default не ловить null");
        }
    }
}
```
```output
а де ім'я?
вітаю, Іване
default не ловить null
```

Запам'ятайте останній рядок: `default` означає «будь-яке інше *значення*», а `null` значенням не вважається. Так зроблено заради сумісності зі старим кодом. Якщо вам справді байдуже, чи прийшов `null`, чи щось незнайоме, об'єднайте їх: `case null, default -> …`.

## Вичерпність і кінець гілки default

Гілка `default` у прикладах вище неминуча: `Object` може бути чим завгодно. А тепер згадаймо `sealed`-ієрархії, де список нащадків закритий. Якщо перелічити їх усіх, то `default` не потрібен:

```java run
public class Main {
    sealed interface Payment permits Cash, Card, Voucher {}
    record Cash(int hryvnias) implements Payment {}
    record Card(String number, int hryvnias) implements Payment {}
    record Voucher(String code) implements Payment {}

    static int fee(Payment payment) {
        return switch (payment) {
            case Cash c -> 0;
            case Card c when c.hryvnias() > 1000 -> 5;
            case Card c -> 10;
            case Voucher v -> 0;
        };
    }

    public static void main(String[] args) {
        System.out.println(fee(new Cash(500)));
        System.out.println(fee(new Card("4000", 200)));
        System.out.println(fee(new Card("4000", 5000)));
        System.out.println(fee(new Voucher("NEW-YEAR")));
    }
}
```
```output
0
10
5
0
```

Компілятор довів, що `Payment` буває лише готівкою, карткою або сертифікатом, і кожен випадок накрито. `case Card c` без сторожа тут потрібен: якби лишилася тільки гілка з `when`, картки з малими сумами випали б, і компілятор це помітив би.

А тепер додаймо криптогаманець і забудьмо про комісію:

```java compile-fail
public class Main {
    sealed interface Payment permits Cash, Card, Wallet {}
    record Cash(int hryvnias) implements Payment {}
    record Card(String number, int hryvnias) implements Payment {}
    record Wallet(String address) implements Payment {}

    static int fee(Payment payment) {
        return switch (payment) {
            case Cash c -> 0;
            case Card c -> 10;
        };
    }

    public static void main(String[] args) {
        System.out.println(fee(new Cash(500)));
    }
}
```

`the switch expression does not cover all possible input values`. Те саме, що ми бачили з enum, але тепер кожен варіант має власні поля. У великій програмі ви додаєте один запис у `permits`, і компілятор складає для вас список усіх місць, які треба дописати.

> [!TIP]
> Перевірка вичерпності діє й для `switch`-оператора, якщо в ньому є зразки або `case null`. Лише старі оператори з константами лишилися поблажливими, щоб не зламати мільйони рядків давно написаного коду.

:::quiz
Навіщо *не* писати `default` у `switch` за `sealed`-типом, коли всі варіанти вже перелічено?
- [ ] `default` сповільнює вибір гілки
- [ ] З `default` код узагалі не скомпілюється
- [ ] `default` перехоплював би `null`
- [x] З ним новий варіант ієрархії тихо потрапив би в `default`, і компілятор про нього не нагадав би
! `default` дозволений, але він робить `switch` вичерпним назавжди, тож перевірка втрачає сенс. Без нього кожне розширення `permits` перетворюється на список конкретних помилок компіляції. `null` гілка `default` не ловить.
:::

### Якщо список усе ж застарів

Компілятор бачить лише те, що збирає. Уявіть, що `Payment` живе в бібліотеці, ви оновили її файл, де з'явився `Wallet`, а свою програму не перекомпілювали. Старий вичерпний `switch` раптом отримує невідомий об'єкт. Що йому робити?

Компілятор передбачив це й додав приховану гілку, яка кидає `MatchException`. Програма зупиниться з чітким повідомленням, а не піде далі з випадковим результатом. На практиці ви побачите цей виняток хіба що після неакуратного оновлення залежностей.

## Прощавай, Visitor

Якщо ви читатимете старий код, то зустрінете громіздкий патерн «відвідувач» (Visitor). Він розв'язував ту саму задачу: виконати різні дії для різних типів закритої ієрархії й нічого не забути. Ось мінімальна версія для двох фігур:

```java
interface Visitor<R> {
    R visitCircle(Circle c);
    R visitSquare(Square s);
}
interface Shape {
    <R> R accept(Visitor<R> visitor);
}
class Circle implements Shape {
    public <R> R accept(Visitor<R> v) { return v.visitCircle(this); }
}
class Square implements Shape {
    public <R> R accept(Visitor<R> v) { return v.visitSquare(this); }
}
class AreaVisitor implements Visitor<Double> { /* два методи */ }
```

Кожна фігура викликає у відвідувача «свій» метод, і завдяки цьому тип визначається без `instanceof`. Дотепно, але щоб прочитати одну формулу площі, треба стрибати між чотирма файлами. Той самий результат сьогодні:

```java run
import java.util.Locale;

public class Main {
    sealed interface Shape permits Circle, Square {}
    record Circle(double radius) implements Shape {}
    record Square(double side) implements Shape {}

    static double area(Shape shape) {
        return switch (shape) {
            case Circle c -> Math.PI * c.radius() * c.radius();
            case Square s -> s.side() * s.side();
        };
    }

    public static void main(String[] args) {
        Shape[] shapes = {new Circle(1), new Square(3)};
        for (Shape shape : shapes) {
            System.out.println(String.format(Locale.ROOT,
                    "%.2f", area(shape)));
        }
    }
}
```
```output
3.14
9.00
```

Дія цілком лежить в одному місці, повнота гарантована, фігури нічого не знають про площу.

> [!DEEP]
> Гілок за типом не можна зробити таблицею переходів, як для чисел. Компілятор ставить інструкцію `invokedynamic`, пов'язану з методом `SwitchBootstraps.typeSwitch`. Вона отримує об'єкт і номер гілки, *з якої продовжити*, а повертає номер першої гілки, що підійшла. Якщо далі відмовив сторож, виклик повторюється з наступного номера. Тож порядок гілок — це справді порядок перевірок.

## Константи поруч зі зразками

Зразки не замінюють константи, вони добре живуть разом. Особливі значення обробляють константами, решту — зразком:

```java run
public class Main {
    static String answer(String text) {
        return switch (text) {
            case "так", "ага" -> "згода";
            case "ні" -> "відмова";
            case String s when s.endsWith("?") -> "зустрічне запитання";
            case String s -> "незрозуміло: " + s;
        };
    }

    public static void main(String[] args) {
        System.out.println(answer("ага"));
        System.out.println(answer("а навіщо?"));
        System.out.println(answer("можливо"));
    }
}
```
```output
згода
зустрічне запитання
незрозуміло: можливо
```

Остання гілка `case String s` накриває всі рядки, тому `default` не потрібен. Писати обидві одразу компілятор і не дозволить.

:::exercise Поштовий тариф
Опишіть у методі `price` вартість відправлення в гривнях:

- `Letter` — 20, а якщо вага понад 100 грамів — 35;
- `Parcel` — 60 плюс 10 за кожен повний кілограм;
- `Parcel` вагою понад 30 кг не приймаємо: поверніть −1;
- `Postcard` — 12;
- якщо замість відправлення прийшов `null` — 0.

Ієрархія `Mail` закрита, тож обійдіться без `default`.

@hint Для кожного особливого випадку — окрема гілка з `when`, що стоїть перед загальною.
@hint `case null -> 0;` можна поставити першим.
@hint Для записів значення дають методи доступу: `l.grams()`, `p.kilograms()`.

```java starter
public class Main {
    sealed interface Mail permits Letter, Parcel, Postcard {}
    record Letter(int grams) implements Mail {}
    record Parcel(int kilograms) implements Mail {}
    record Postcard(String text) implements Mail {}

    static int price(Mail mail) {
        return switch (mail) {
            case Letter l -> 20;        // TODO
            case Parcel p -> 60;        // TODO
            case Postcard p -> 12;
        };
    }

    public static void main(String[] args) {
        Mail[] bag = {
            new Letter(20), new Letter(250), new Parcel(4),
            new Parcel(31), new Postcard("Вітання з Одеси"), null
        };
        for (Mail mail : bag) System.out.println(price(mail));
    }
}
```
```java solution
public class Main {
    sealed interface Mail permits Letter, Parcel, Postcard {}
    record Letter(int grams) implements Mail {}
    record Parcel(int kilograms) implements Mail {}
    record Postcard(String text) implements Mail {}

    static int price(Mail mail) {
        return switch (mail) {
            case null -> 0;
            case Letter l when l.grams() > 100 -> 35;
            case Letter l -> 20;
            case Parcel p when p.kilograms() > 30 -> -1;
            case Parcel p -> 60 + 10 * p.kilograms();
            case Postcard p -> 12;
        };
    }

    public static void main(String[] args) {
        Mail[] bag = {
            new Letter(20), new Letter(250), new Parcel(4),
            new Parcel(31), new Postcard("Вітання з Одеси"), null
        };
        for (Mail mail : bag) System.out.println(price(mail));
    }
}
```
```output
20
35
100
-1
12
0
```
:::

## Підсумок

- З Java 21 після `case` може стояти зразок типу. Гілки перевіряються згори вниз, перша придатна перемагає.
- `when` додає до зразка умову. Гілку без умови ставте після гілок з умовами.
- Компілятор відкидає гілки, які закриті попередніми, і вимагає вичерпності.
- `default` не ловить `null`; для нього є `case null`.
- `sealed` + `switch` без `default` — сучасна заміна патерну Visitor: нова поведінка додається одним методом, а новий тип — під наглядом компілятора.

Поки що ми впізнаємо запис, а потім окремо дістаємо поля через `c.radius()`. Але ж форма запису відома наперед. Чи не можна розібрати його просто в `case`? Можна, і це тема наступного уроку.
