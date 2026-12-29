# Зразки записів і деструктуризація

Є відрізок, у якого початок і кінець — точки. Треба дізнатися, чи він горизонтальний, і якщо так, порахувати довжину. Зі зразками типу виходить ось що:

```java
if (shape instanceof Segment s) {
    Point a = s.start();
    Point b = s.end();
    int x1 = a.x();
    int y1 = a.y();
    int x2 = b.x();
    int y2 = b.y();
    if (y1 == y2) {
        System.out.println(Math.abs(x2 - x1));
    }
}
```

По суті працюють лише два рядки, порівняння й друк. Решта розпаковує коробки: з відрізка дістали точки, з точок — координати. А тепер згадаймо, що запис публічно оголошує свою форму: `Segment` складається з двох `Point`, кожен `Point` — із двох `int`. Якщо форма відома, її можна просто *намалювати*:

```java run
public class Main {
    record Point(int x, int y) {}
    record Segment(Point start, Point end) {}

    static String inspect(Object shape) {
        if (shape instanceof Segment(Point(int x1, int y1),
                                     Point(int x2, int y2)) && y1 == y2) {
            return "горизонтальний, довжина " + Math.abs(x2 - x1);
        }
        return "щось інше";
    }

    public static void main(String[] args) {
        System.out.println(inspect(
                new Segment(new Point(2, 7), new Point(9, 7))));
        System.out.println(inspect(
                new Segment(new Point(0, 0), new Point(3, 4))));
        System.out.println(inspect(new Point(1, 1)));
    }
}
```
```output
горизонтальний, довжина 7
щось інше
щось інше
```

## Конструктор навпаки

`Point(int x1, int y1)` після `instanceof` — це **зразок запису** (record pattern). Він має такий самий вигляд, як виклик конструктора, і це свідомий задум. Конструктор *збирає* об'єкт із частин, зразок *розбирає* об'єкт на ті самі частини. Тому прийом називають **деструктуризацією**.

```text
збирання:     x=2, y=7   ──► new Point(2, 7) ──► об'єкт
розбирання:   x=2, y=7   ◄── Point(int x, int y) ◄── об'єкт
```

Зразок перевіряє, чи значення не `null` і чи є воно цим записом, далі бере кожен компонент і зіставляє його з відповідним внутрішнім зразком. Збіглося все — отримуєте набір готових змінних. Не збіглося хоч щось — не отримуєте нічого.

Компоненти перелічують у порядку заголовка запису, усі до одного: `Point(int x)` не скомпілюється. А от імена обираєте ви. У попередньому прикладі `x1` і `x2` — це той самий компонент `x` двох різних точок.

### var замість типу

Компілятор і так знає типи компонентів, тож повторювати їх не обов'язково:

```java run
record Point(int x, int y) {}
record Circle(Point center, double radius) {}

Object shape = new Circle(new Point(3, 4), 2.5);

if (shape instanceof Circle(Point(var x, var y), var r)) {
    System.out.println("центр " + x + ";" + y + ", радіус " + r);
}
if (shape instanceof Circle(var center, var r)) {
    System.out.println("центр цілком: " + center);
}
```
```output
центр 3;4, радіус 2.5
центр цілком: Point[x=3, y=4]
```

Другий зразок показує, що розбирати до самого дна не потрібно. Заглиблюйтеся рівно настільки, наскільки вам треба.

> [!TIP]
> Пишіть тип, коли він робить код зрозумілішим або коли ви справді *перевіряєте* його, а `var` — коли тип очевидний. Якщо компонент оголошено як `Object`, різниця суттєва: `Box(String s)` збігається лише з рядком усередині, а `Box(var s)` — з будь-чим.

## Разом зі switch

Найвиразнішими зразки записів стають у `switch`. Напишемо невеликий рушій знижок. Кожна гілка читається майже як речення з технічного завдання:

```java run
public class Main {
    enum Level { BASIC, GOLD }
    record Client(String name, Level level) {}
    record Product(String title, int price) {}
    record Purchase(Client client, Product product, int count) {}

    static int total(Purchase purchase) {
        return switch (purchase) {
            case Purchase(var client, var product, int count)
                    when count <= 0 -> 0;
            case Purchase(Client(var name, Level level),
                          Product(var title, int price), int count)
                    when level == Level.GOLD && count >= 10
                    -> price * count * 80 / 100;
            case Purchase(Client(var name, Level level),
                          Product(var title, int price), int count)
                    when level == Level.GOLD
                    -> price * count * 90 / 100;
            case Purchase(var client, Product(var title, int price),
                          int count)
                    -> price * count;
        };
    }

    public static void main(String[] args) {
        Client olha = new Client("Ольга", Level.GOLD);
        Client petro = new Client("Петро", Level.BASIC);
        Product tea = new Product("чай", 100);

        System.out.println(total(new Purchase(olha, tea, 1)));
        System.out.println(total(new Purchase(olha, tea, 10)));
        System.out.println(total(new Purchase(petro, tea, 10)));
        System.out.println(total(new Purchase(petro, tea, -3)));
    }
}
```
```output
90
800
1000
0
```

Зверніть увагу на `when level == Level.GOLD`. Записати сталу просто всередині зразка, на кшталт `Client(var name, GOLD)`, Java поки не дозволяє: на внутрішніх місцях можуть стояти лише зразки типу, зразки записів і `var`. Конкретні значення перевіряє сторож.

:::quiz
Запис оголошено як `record Box(Object content) {}`. З яким із об'єктів збігається зразок `Box(String s)`?
- [ ] `new Box(42)`
- [x] `new Box("42")`
- [ ] `new Box(null)`
- [ ] `"42"`
! Зразок вимагає, щоб значення було `Box`, а компонент — рядком. Число не рядок, а голий рядок не `Box`. Із `null` тонше: оскільки тип компонента `Object`, зразок `String s` тут справді щось перевіряє, а `null` перевірку типу не проходить.
:::

## null усередині

Квіз торкнувся делікатного місця, тож розберімо його до кінця. Сам запис-`null` зі зразком запису не збігається ніколи: розбирати нічого. А от компонент, що дорівнює `null`, — інша річ:

```java run
public class Main {
    record Person(String name, Object pet) {}

    static String about(Person person) {
        return switch (person) {
            case null -> "людини немає";
            case Person(String name, String pet) -> name + " і " + pet;
            case Person(String name, Object pet) -> name + ", пет: " + pet;
        };
    }

    public static void main(String[] args) {
        System.out.println(about(new Person("Ліна", "Мурчик")));
        System.out.println(about(new Person("Ліна", null)));
        System.out.println(about(new Person(null, "Рекс")));
        System.out.println(about(null));
    }
}
```
```output
Ліна і Мурчик
Ліна, пет: null
null і Рекс
людини немає
```

Правило таке: якщо тип у зразку *накриває весь* тип компонента, перевіряти нічого, і зразок приймає все, зокрема й `null`. `String name` для компонента `String` саме такий, тому `new Person(null, "Рекс")` пройшов у другу гілку. Якщо ж зразок вужчий, як `String pet` для компонента `Object`, він робить справжню перевірку типу, а її `null` не проходить.

> [!WARNING]
> Змінна зі зразка запису *може* бути `null`, на відміну від змінної з `instanceof String text` на верхньому рівні. Найнадійніший захист — не пускати `null` у запис зовсім: `Objects.requireNonNull(name)` у компактному конструкторі.

## Вичерпність комбінацій

Компілятор уміє перевіряти повноту і вглиб. Нехай двері бувають відчинені або зачинені, а ми описуємо шлюз космічного корабля з двома дверима:

```java run
public class Main {
    sealed interface Door permits Open, Closed {}
    record Open() implements Door {}
    record Closed(boolean locked) implements Door {}

    record Airlock(Door inner, Door outer) {}

    static String status(Airlock lock) {
        return switch (lock) {
            case Airlock(Open i, Open o) -> "ТРИВОГА: протяг у вакуум";
            case Airlock(Open i, Closed o) -> "можна заходити";
            case Airlock(Closed i, Open o) -> "можна виходити";
            case Airlock(Closed(boolean a), Closed(boolean b))
                    when a && b -> "замкнено";
            case Airlock(Closed i, Closed o) -> "очікування";
        };
    }

    public static void main(String[] args) {
        System.out.println(status(new Airlock(new Open(), new Closed(true))));
        System.out.println(status(new Airlock(new Open(), new Open())));
        System.out.println(status(
                new Airlock(new Closed(true), new Closed(true))));
        System.out.println(status(
                new Airlock(new Closed(true), new Closed(false))));
    }
}
```
```output
можна заходити
ТРИВОГА: протяг у вакуум
замкнено
очікування
```

Дві двері по два стани — чотири комбінації, і жодного `default`. Приберіть будь-яку гілку, крім гілки зі сторожем, і програма не скомпілюється. Спробуйте уявити той самий код на вкладених `if`: чи впевнені ви були б, що всі чотири випадки розглянуто?

:::quiz
З попереднього `switch` прибрали останню гілку, `case Airlock(Closed i, Closed o)`. Що станеться?
- [ ] Для двох зачинених дверей без замка програма кине `MatchException`
- [ ] Нічого, адже гілка з `when a && b` уже накриває пару `Closed`, `Closed`
- [x] Програма не скомпілюється: гілка зі сторожем повноти не забезпечує
- [ ] Гілка `Airlock(Closed i, Open o)` почне приймати обидва випадки
! Компілятор не обчислює умови в `when`, тому гілки зі сторожем у підрахунку повноти не враховує. Пара «зачинено, зачинено» лишається ненакритою, і про це ви дізнаєтеся ще до запуску.
:::

## Узагальнені записи

Запис може мати параметр типу, і зразок виведе його сам. Напишемо пару, у якій обидва елементи одного типу:

```java run
public class Main {
    record Pair<T>(T first, T second) {}

    static int totalLength(Pair<String> pair) {
        if (pair instanceof Pair(var a, var b)) {
            return a.length() + b.length();   // a і b — String
        }
        return 0;
    }

    static String compare(Pair<Integer> pair) {
        return switch (pair) {
            case Pair(var a, var b) when a > b -> a + " більше";
            case Pair(var a, var b) when a < b -> b + " більше";
            case Pair(var a, var b) -> "порівну";
        };
    }

    public static void main(String[] args) {
        System.out.println(totalLength(new Pair<>("борщ", "сало")));
        System.out.println(compare(new Pair<>(3, 8)));
        System.out.println(compare(new Pair<>(5, 5)));
    }
}
```
```output
8
8 більше
порівну
```

Ми написали `Pair(var a, var b)` без кутових дужок, а компілятор за типом змінної `pair` зрозумів, що йдеться про `Pair<String>`, і дозволив викликати `length()`. Можна вказати параметр і явно: `Pair<String>(var a, var b)`.

## Те, що не цікавить

У рушії знижок ми мусили вигадати змінні `name` і `title`, хоч жодного разу ними не скористалися. Читач витрачає увагу, шукаючи, де вони потрібні. З **Java 22** на таких місцях можна поставити підкреслення, **безіменний зразок**:

```java
// Java 22 і новіші
case Purchase(Client(_, var level), Product(_, int price), int count)
        when level == Level.GOLD -> price * count * 90 / 100;
```

`_` означає «тут щось є, але мені байдуже». Приклади цього курсу компілюються як Java 21, де такого ще немає, тому ми даємо зайвим змінним чесні імена. Якщо ваш проєкт збирається новішою версією, користуйтеся `_` сміливо: він не займає імені, тож може траплятися в зразку скільки завгодно разів. Так само його можна ставити в `case Cash _ ->` і навіть у `catch (Exception _)`.

> [!DEEP]
> Зразок дістає компоненти через *методи доступу*, а не читає поля напряму. Якщо ви перевизначили `x()` і повертаєте в ньому, скажімо, округлене значення, то саме воно й потрапить у змінну. А якщо метод доступу кине виняток, Java загорне його в `MatchException`. Звідси порада: методи доступу мають бути простими й повертати те, що дали конструктору.

:::exercise Робот на полі
Роботом керують командами. Команди бувають вкладеними:

- `Move(int dx, int dy)` — зсув на вказану кількість клітинок;
- `Repeat(int times, Command body)` — виконати команду кілька разів;
- `Both(Command first, Command second)` — виконати дві команди по черзі;
- `Home()` — повернутися в точку (0, 0).

Допишіть метод `walk(Point from, Command command)`, який повертає точку, де робот опиниться. Користуйтеся зразками записів, без `default`.

@hint Записи незмінні, тож для `Move` створіть нову точку: до `from.x()` додайте `dx`, до `from.y()` — `dy`.
@hint `Both` — це два вкладені виклики: `walk(walk(from, first), second)`.
@hint Для `Repeat` потрібен цикл. Гілка `switch` може бути блоком у фігурних дужках, який завершується словом `yield`.

```java starter
public class Main {
    record Point(int x, int y) {}

    sealed interface Command permits Move, Repeat, Both, Home {}
    record Move(int dx, int dy) implements Command {}
    record Repeat(int times, Command body) implements Command {}
    record Both(Command first, Command second) implements Command {}
    record Home() implements Command {}

    static Point walk(Point from, Command command) {
        return switch (command) {
            case Move(int dx, int dy) -> from;                       // TODO
            case Repeat(int times, Command body) -> from;            // TODO
            case Both(Command first, Command second) -> from;        // TODO
            case Home() -> new Point(0, 0);
        };
    }

    public static void main(String[] args) {
        Point start = new Point(1, 1);
        Command step = new Move(2, 0);
        Command stairs = new Both(step, new Move(0, -1));

        System.out.println(walk(start, step));
        System.out.println(walk(start, new Repeat(3, stairs)));
        System.out.println(walk(start, new Both(new Home(),
                new Repeat(2, new Repeat(5, step)))));
    }
}
```
```java solution
public class Main {
    record Point(int x, int y) {}

    sealed interface Command permits Move, Repeat, Both, Home {}
    record Move(int dx, int dy) implements Command {}
    record Repeat(int times, Command body) implements Command {}
    record Both(Command first, Command second) implements Command {}
    record Home() implements Command {}

    static Point walk(Point from, Command command) {
        return switch (command) {
            case Move(int dx, int dy) ->
                    new Point(from.x() + dx, from.y() + dy);
            case Repeat(int times, Command body) -> {
                Point at = from;
                for (int i = 0; i < times; i++) at = walk(at, body);
                yield at;
            }
            case Both(Command first, Command second) ->
                    walk(walk(from, first), second);
            case Home() -> new Point(0, 0);
        };
    }

    public static void main(String[] args) {
        Point start = new Point(1, 1);
        Command step = new Move(2, 0);
        Command stairs = new Both(step, new Move(0, -1));

        System.out.println(walk(start, step));
        System.out.println(walk(start, new Repeat(3, stairs)));
        System.out.println(walk(start, new Both(new Home(),
                new Repeat(2, new Repeat(5, step)))));
    }
}
```
```output
Point[x=3, y=1]
Point[x=7, y=-2]
Point[x=20, y=0]
```
:::

## Підсумок

- Зразок запису дзеркалить конструктор: `Point(int x, int y)` перевіряє тип і одразу дає змінні для компонентів.
- Зразки вкладаються один в одного. `var` дозволяє не повторювати типи, а конкретні значення перевіряє `when`.
- Запис, що дорівнює `null`, не збігається; компонент-`null` проходить, якщо зразок накриває весь тип компонента.
- Компілятор перевіряє повноту навіть для комбінацій вкладених `sealed`-типів.
- З Java 22 непотрібні частини позначають `_`.

Команди робота з останньої вправи були деревом: команда містила команди. Наступний урок — проєкт, у якому таке дерево навчиться рахувати, спрощувати й навіть диференціювати математичні вирази.
