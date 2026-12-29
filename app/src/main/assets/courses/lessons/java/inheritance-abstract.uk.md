# Абстрактні класи та шаблонний метод

Скільки коштує доставка «взагалі»? Не кур'єром і не поштою, а просто доставка? Запитання не має відповіді, але в минулому уроці мова змусила нас щось написати, і ми написали нуль. Подивімося, чим це закінчиться, коли хтось додасть новий спосіб і забуде про ціну:

```java run
public class Main {
    public static void main(String[] args) {
        Delivery drone = new Drone();
        System.out.println(drone.name() + ": " + drone.price(10));
    }
}

class Delivery {
    String name() { return "невідомо"; }
    int price(int km) { return 0; }
}

class Drone extends Delivery {
    @Override
    String name() { return "дрон"; }
    // про ціну забули
}
```
```output
дрон: 0
```

Дрони літають безкоштовно, і програма вважає, що так і треба. Заглушка перетворила забудькуватість на тиху помилку. Можна кидати з `Delivery.price` виняток, але тоді про пропуск дізнаємося аж під час виконання. Найкраще було б сказати компілятору: «цей метод зобов'язаний написати нащадок, сам я його не знаю».

## abstract: обіцянка без реалізації

Для цього є слово `abstract`. **Абстрактний метод** має сигнатуру, але не має тіла, а клас із такими методами мусить теж бути абстрактним:

```java compile-fail
abstract class Delivery {
    abstract String name();
    abstract int price(int km);
}

class Drone extends Delivery {
    @Override
    String name() { return "дрон"; }
}
```

Тепер компілятор на варті: `Drone is not abstract and does not override abstract method price(int) in Delivery`. Нащадок має дві можливості: реалізувати *всі* успадковані абстрактні методи або самому стати абстрактним і передати борг далі.

Створити екземпляр абстрактного класу не можна, і це теж перевіряє компілятор. `new Delivery()` відповість `Delivery is abstract; cannot be instantiated`. Інакше що мав би зробити виклик `price` на такому об'єкті? Коду ж немає.

При цьому змінна типу `Delivery`, масив `Delivery[]`, параметр методу такого типу — цілком звичні речі. Усередині лежатиме якийсь конкретний нащадок.

Важливо, що абстрактний клас — усе ще клас. Крім обіцянок, він може містити цілком звичайні поля, методи й конструктори. У цьому поєднанні його сила: спільне написано раз і назавжди, а відмінне лише позначено.

## Конструктор класу, який не можна створити

Навіщо абстрактному класові конструктор, якщо `new` заборонено? Згадайте матрьошку з уроку про ініціалізацію: об'єкт нащадка містить шар предка, і будує його саме конструктор предка. Викликають його через `super(...)`.

```java run
public class Main {
    public static void main(String[] args) {
        Shape[] shapes = {new Circle("коло", 1), new Rect("вікно", 3, 2)};
        for (Shape s : shapes) {
            System.out.println(s.info());
        }
    }
}

abstract class Shape {
    private final String name;

    protected Shape(String name) {
        this.name = name;
    }

    abstract double area();             // знає лише нащадок

    String info() {                     // спільне для всіх
        return name + ", площа " + Math.round(area() * 100) / 100.0;
    }
}

class Circle extends Shape {
    private final double r;

    Circle(String name, double r) {
        super(name);
        this.r = r;
    }

    @Override
    double area() { return Math.PI * r * r; }
}

class Rect extends Shape {
    private final double w;
    private final double h;

    Rect(String name, double w, double h) {
        super(name);
        this.w = w;
        this.h = h;
    }

    @Override
    double area() { return w * h; }
}
```
```output
коло, площа 3.14
вікно, площа 6.0
```

Придивіться до `info()`. Звичайний метод абстрактного класу викликає `area()`, якого в цьому класі *не існує*. Це законно: коли `info()` запустять, перед ним буде справжній об'єкт зі справжньою площею, і динамічний виклик її знайде. Предок написав код, який спирається на майбутнє.

Конструктор абстрактного класу прийнято робити `protected`: він потрібен тільки нащадкам.

:::quiz
Абстрактний клас `Shape` має конструктор, що викликає `area()` і зберігає результат у полі. Чому це погана ідея?
- [ ] Абстрактні методи не можна викликати зі свого ж класу
- [x] Поля нащадка на той момент ще нульові, тож площа вийде неправильною
- [ ] Конструктор абстрактного класу ніколи не виконується
- [ ] Компілятор заборонить виклик `area()` в конструкторі
! Конструктор предка працює до ініціалізації полів нащадка, і `Circle.area()` побачить `r`, що дорівнює нулю. Викликати абстрактний метод зі звичайного методу, як `info()`, цілком безпечно: тоді об'єкт уже добудовано.
:::

## Шаблонний метод

Прийом із `info()` має ім'я й ширше застосування. Уявіть звіти: текстовий, для таблиці, для сайту. Порядок дій у всіх той самий — заголовок, рядки, підсумок. Різниться лише оформлення. Наївний шлях, три окремі методи `printText`, `printCsv`, `printHtml`, повторить обхід даних і підрахунок суми тричі, і одного дня в CSV забудуть виправити округлення.

Зробімо навпаки. Послідовність запишемо один раз у предку, а кроки, які відрізняються, лишимо абстрактними:

```java run
public class Main {
    public static void main(String[] args) {
        String[] names = {"Хліб", "Сир"};
        int[] prices = {32, 118};
        System.out.println(new TextReport().render(names, prices));
        System.out.println(new CsvReport().render(names, prices));
    }
}

abstract class Report {
    final String render(String[] names, int[] prices) {
        StringBuilder out = new StringBuilder();
        out.append(header());
        int total = 0;
        for (int i = 0; i < names.length; i++) {
            out.append(row(names[i], prices[i]));
            total += prices[i];
        }
        out.append(footer(total));
        return out.toString();
    }

    protected abstract String row(String name, int price);

    protected String header() { return ""; }            // гачок
    protected String footer(int total) { return ""; }   // гачок
}

class TextReport extends Report {
    @Override
    protected String header() { return "== Чек ==\n"; }

    @Override
    protected String row(String name, int price) {
        return name + " ... " + price + "\n";
    }

    @Override
    protected String footer(int total) {
        return "Разом: " + total + "\n";
    }
}

class CsvReport extends Report {
    @Override
    protected String row(String name, int price) {
        return name + "," + price + "\n";
    }
}
```
```output
== Чек ==
Хліб ... 32
Сир ... 118
Разом: 150

Хліб,32
Сир,118
```

Це патерн **шаблонний метод** (Template Method). У ньому три дійові особи:

- **шаблон** — метод `render`. Він оголошений `final`, щоб нащадок не міг зламати послідовність;
- **обов'язкові кроки** — `abstract` методи, без яких звіт неможливий;
- **гачки** (hooks) — методи з розумною типовою поведінкою. Кому треба, той перевизначить. `CsvReport` обійшовся без заголовка й підсумку.

Керування при цьому перевернуте. Зазвичай ваш код викликає бібліотеку, а тут готовий алгоритм викликає *ваш* код, коли настане його черга. Жартома це називають голлівудським принципом: «не телефонуйте нам, ми самі зателефонуємо». На ньому стоять фреймворки. Коли ви на Android перевизначаєте `onCreate` в `Activity`, ви заповнюєте крок шаблону, написаного в Google.

### Обираючи, що зробити абстрактним

Обов'язковим кроком має бути лише те, для чого немає розумної відповіді за замовчуванням. Що більше абстрактних методів, то важче написати нащадка. А гачків не повинно бути надто багато, бо зрозуміти шаблон із двадцятьма точками втручання годі.

:::quiz
Чому `render` у прикладі оголошено `final`?
- [ ] Щоб він виконувався швидше
- [ ] Бо метод, що викликає абстрактні методи, інакше не скомпілюється
- [ ] Щоб його не можна було викликати ззовні
- [x] Щоб нащадки змінювали окремі кроки, але не порядок дій
! `final` забороняє перевизначення, а не виклик. Без нього код теж компілювався б, проте будь-який нащадок міг би переписати весь алгоритм, і гарантія «заголовок, рядки, підсумок» зникла б.
:::

## Приклад зі стандартної бібліотеки

Інтерфейс `List` вимагає понад двадцять методів. Чи доведеться писати їх усі, щоб зробити власний список? Ні, бо автори бібліотеки підготували `AbstractList`. Абстрактних методів у нього лише два, `get` та `size`, а все інше побудовано на них:

```java run
import java.util.AbstractList;
import java.util.List;

public class Main {
    public static void main(String[] args) {
        List<Integer> squares = new Squares(6);
        System.out.println(squares);
        System.out.println(squares.contains(16));
        System.out.println(squares.indexOf(9));
        System.out.println(squares.subList(1, 4));
    }
}

class Squares extends AbstractList<Integer> {
    private final int size;

    Squares(int size) { this.size = size; }

    @Override
    public Integer get(int index) { return index * index; }

    @Override
    public int size() { return size; }
}
```
```output
[0, 1, 4, 9, 16, 25]
true
3
[1, 4, 9]
```

Ми написали два однорядкові методи, а отримали друк, пошук, зрізи, цикл `for` і ще добрих два десятки операцій. Жодного квадрата при цьому ніде не збережено: список рахує елементи на льоту. Усередині `contains` перебирає індекси від нуля до `size()` і питає в нас `get(i)`. Чистий шаблонний метод.

А спроба `squares.add(36)` закінчиться винятком `UnsupportedOperationException`. Це гачок: типова версія чесно каже «не вмію», і змінюваний список мусить її перевизначити.

## Анонімний нащадок

Якщо нащадок потрібен один раз, його можна оголосити на місці. Синтаксис вам знайомий з уроку про вкладені класи:

```java run
public class Main {
    public static void main(String[] args) {
        Countdown launch = new Countdown(3) {
            @Override
            protected void tick(int left) {
                System.out.println("лишилося " + left);
            }

            @Override
            protected void done() {
                System.out.println("старт!");
            }
        };
        launch.run();
    }
}

abstract class Countdown {
    private final int from;

    protected Countdown(int from) {
        this.from = from;
    }

    protected abstract void tick(int left);

    protected void done() {}

    final void run() {
        for (int i = from; i > 0; i--) tick(i);
        done();
    }
}
```
```output
лишилося 3
лишилося 2
лишилося 1
старт!
```

Запис `new Countdown(3) { ... }` не порушує заборони. Створюється екземпляр безіменного *підкласу*, у якого всі методи вже мають тіло, а число 3 іде до конструктора предка. Лямбда тут не допоможе: вона вміє реалізувати тільки інтерфейс, а не абстрактний клас.

## Абстрактний клас чи інтерфейс?

У наступному уроці ми докладно розберемо інтерфейси, які теж описують методи без реалізації. Ось головні відмінності, щоб було з чим порівнювати:

| | Абстрактний клас | Інтерфейс |
|---|---|---|
| Поля екземпляра | будь-які | немає, лише константи |
| Конструктор | є | немає |
| Скільки можна взяти | один | скільки завгодно |
| Методи з тілом | будь-які, зокрема `final` | `default`, `static`, `private` |
| Доступ методів | будь-який | `public` або `private` |
| Про що каже | «ким ти є» | «що ти вмієш» |

Практичне правило коротке. Якщо треба лише домовитися про набір методів, беріть інтерфейс: він не займає єдиного місця після `extends`. Якщо нащадки мають спільний *стан* або спільний алгоритм із незмінним порядком, потрібен абстрактний клас. У бібліотеці часто є обидва: `List` описує, що вміє список, а `AbstractList` допомагає його написати.

> [!WARNING]
> Шаблонний метод міцно прив'язує нащадка до предка. Не можна змінити формат звіту під час роботи програми або поєднати заголовок з одного нащадка з рядками з іншого. Якщо таке потрібне, крок краще передавати окремим об'єктом. Цим займемося в уроці про композицію.

:::exercise Кавовий автомат
Усі гарячі напої готують за однією схемою, різняться лише деталі. Напишіть шаблон у класі `Drink`:

- `final String prepare()` повертає рядок із кроків, з'єднаних через ` > `: `вода 96°`, далі результат `brew()`, далі добавка, *якщо вона не порожня*, і наприкінці `у чашку`.
- `temperature()` — гачок, типово повертає 96.
- `brew()` — обов'язковий крок.
- `extra()` — гачок, типово повертає порожній рядок.

Нащадки: `Espresso` (`brew` дає `пресуємо каву`), `GreenTea` (температура 80, `заварюємо чай`, добавка `лимон`), `Latte` (`пресуємо каву`, добавка `молоко`).

@hint Зберіть рядок по частинах: `"вода " + temperature() + "° > " + brew()`, а добавку допишіть в `if`.
@hint `Latte` може успадкувати від `Espresso` або від `Drink`. Подумайте, яке твердження правдивіше: «лате є еспресо» чи «лате є напоєм»?

```java starter
public class Main {
    public static void main(String[] args) {
        Drink[] menu = {new Espresso(), new GreenTea(), new Latte()};
        for (Drink d : menu) {
            System.out.println(d.prepare());
        }
    }
}

abstract class Drink {
    final String prepare() {
        return ""; // TODO
    }

    // TODO: temperature, brew, extra
}

class Espresso extends Drink {
}

class GreenTea extends Drink {
}

class Latte extends Drink {
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Drink[] menu = {new Espresso(), new GreenTea(), new Latte()};
        for (Drink d : menu) {
            System.out.println(d.prepare());
        }
    }
}

abstract class Drink {
    final String prepare() {
        String steps = "вода " + temperature() + "° > " + brew();
        if (!extra().isEmpty()) {
            steps += " > " + extra();
        }
        return steps + " > у чашку";
    }

    protected int temperature() { return 96; }

    protected abstract String brew();

    protected String extra() { return ""; }
}

class Espresso extends Drink {
    @Override
    protected String brew() { return "пресуємо каву"; }
}

class GreenTea extends Drink {
    @Override
    protected int temperature() { return 80; }

    @Override
    protected String brew() { return "заварюємо чай"; }

    @Override
    protected String extra() { return "лимон"; }
}

class Latte extends Drink {
    @Override
    protected String brew() { return "пресуємо каву"; }

    @Override
    protected String extra() { return "молоко"; }
}
```
```output
вода 96° > пресуємо каву > у чашку
вода 80° > заварюємо чай > лимон > у чашку
вода 96° > пресуємо каву > молоко > у чашку
```
:::

## Підсумок

- `abstract` метод каже: «нащадок зобов'язаний це написати», і за виконанням стежить компілятор.
- Екземпляр абстрактного класу створити не можна, але конструктор у нього є: він будує шар предка в об'єкті нащадка.
- Звичайний метод абстрактного класу може викликати абстрактний, адже перед ним завжди буде конкретний об'єкт.
- Шаблонний метод закріплює порядок дій, а кроки віддає нащадкам: обов'язкові — `abstract`, необов'язкові — гачки.
- Абстрактний клас доречний, коли в нащадків спільні стан або алгоритм.

Місце після `extends` лише одне, а вміти об'єкт може багато чого. Цю тісноту знімають інтерфейси.
