# Enum з параметрами: поля й конструктор

Скільки ви важили б на Марсі? Щоб відповісти, треба знати масу й радіус планети. Планет вісім, їхній список не зміниться завтра, тож це чистий випадок для enum. А куди подіти числа?

Перша спроба — `switch`:

```java
static double mass(Planet planet) {
    return switch (planet) {
        case MERCURY -> 3.301e23;
        case VENUS -> 4.867e24;
        // ... ще шість
    };
}

static double radius(Planet planet) {
    return switch (planet) { /* і знову вісім гілок */ };
}
```

Працює, але дані про Венеру розмазано по двох методах, а додасте період обертання — буде третій. Усе, що ми знаємо про планету, хотілося б тримати *біля самої планети*. І це можливо, бо константа enum — звичайний об'єкт.

## Константи з полями

```java run
import java.util.Locale;

public class Main {
    enum Planet {
        MERCURY(3.301e23, 2.4397e6),
        EARTH(5.972e24, 6.371e6),
        MARS(6.417e23, 3.3895e6),
        JUPITER(1.898e27, 6.9911e7);

        private static final double G = 6.6743e-11;

        private final double mass;     // кг
        private final double radius;   // м

        Planet(double mass, double radius) {
            this.mass = mass;
            this.radius = radius;
        }

        double gravity() {
            return G * mass / (radius * radius);
        }

        double weight(double bodyMass) {
            return bodyMass * gravity() / EARTH.gravity();
        }
    }

    public static void main(String[] args) {
        for (Planet planet : Planet.values()) {
            System.out.println(String.format(Locale.ROOT,
                    "%-8s g = %5.2f  вага: %6.1f",
                    planet, planet.gravity(), planet.weight(70)));
        }
    }
}
```
```output
MERCURY  g =  3.70  вага:   26.4
EARTH    g =  9.82  вага:   70.0
MARS     g =  3.73  вага:   26.6
JUPITER  g = 25.92  вага:  184.8
```

Прочитаймо згори донизу. Запис `EARTH(5.972e24, 6.371e6)` — це виклик конструктора, тільки без слова `new`. Після останньої константи стоїть крапка з комою, а далі йде звичайне тіло класу: статична стала, поля, конструктор, методи. Жодних таблиць збоку: планета сама знає свою масу й сама вміє порахувати тяжіння.

Число 70 тут — вага, яку показують ваги на Землі. На Юпітері ті самі ваги показали б 185, а на Марсі ви важили б, як великий собака.

> [!NOTE]
> Розмір і маса планети — її *властивості*, тому вони й лежать у полях enum. А от «яку планету гравець відвідав востаннє» — уже стан програми, і йому тут не місце. Поля констант робіть `private final`.

## Конструктор, який ви не можете викликати

Конструктор enum завжди приватний. Слово `private` писати не обов'язково, а `public` чи `protected` компілятор відхилить: `modifier public not allowed here`. Інакше хтось міг би створити дев'яту планету, і вся ідея вичерпного списку розсипалася б.

Коли ж він спрацьовує? Поставмо в конструктор друк і подивімося:

```java run
public class Main {
    enum Level {
        LOW(1), MIDDLE(5), HIGH(10);

        static {
            System.out.println("статичний блок");
        }

        final int power;

        Level(int power) {
            this.power = power;
            System.out.println("конструктор " + name() + " " + power);
        }
    }

    public static void main(String[] args) {
        System.out.println("початок main");
        Level level = Level.HIGH;
        System.out.println("сила " + level.power);
        System.out.println("сила " + Level.LOW.power);
    }
}
```
```output
початок main
конструктор LOW 1
конструктор MIDDLE 5
конструктор HIGH 10
статичний блок
сила 10
сила 1
```

З цього видно три речі. Константи створюються ліниво, під час першого звертання до enum, як і будь-яка ініціалізація класу. Створюються *всі* одразу, хоч попросили лише `HIGH`. І створюються *перед* рештою статичного коду, бо в тексті стоять першими. Останній факт зараз спричинить цікаву проблему.

:::quiz
Скільки разів виконається конструктор `Level`, якщо програма десять разів звернеться до `Level.LOW` і п'ять разів до `Level.HIGH`?
- [ ] 15
- [ ] 2
- [x] 3
- [ ] 1
! Конструктор спрацьовує по одному разу на кожну константу під час ініціалізації класу, незалежно від того, скільки з них і як часто використовують. Констант три.
:::

## Від коду до константи

Веб-сервер відповідає числом: 200, 404, 503. Опишімо коди переліком:

```java
enum HttpStatus {
    OK(200, "Усе гаразд"),
    NOT_FOUND(404, "Не знайдено"),
    TEAPOT(418, "Я чайник"),
    UNAVAILABLE(503, "Сервіс недоступний");
    // поля code та text, конструктор
}
```

Від константи до числа дорога проста: `status.code()`. А назад? З мережі прийшло 404, і треба знайти `NOT_FOUND`. `valueOf` не допоможе, він шукає за іменем. `values()[404]` — тим паче. Можна пройтися циклом по `values()`, і для чотирьох констант цього вистачить. Але якщо кодів сотня, а запитів тисячі за секунду, хочеться словника: код → константа.

Напрошується ідея: хай кожна константа додає себе до словника просто в конструкторі.

```java compile-fail
import java.util.HashMap;
import java.util.Map;

public class Main {
    enum HttpStatus {
        OK(200), NOT_FOUND(404);

        private static final Map<Integer, HttpStatus> BY_CODE =
                new HashMap<>();

        final int code;

        HttpStatus(int code) {
            this.code = code;
            BY_CODE.put(code, this);
        }
    }

    public static void main(String[] args) {
        System.out.println(HttpStatus.OK.code);
    }
}
```

Компілятор відмовляє: `illegal reference to static field from initializer`. Згадайте попередній вивід: конструктори працюють *раніше* за решту статичної ініціалізації. Коли створюється `OK`, рядок `new HashMap<>()` ще не виконувався, і `BY_CODE` дорівнює `null`:

```text
ініціалізація класу HttpStatus
│
├─ 1. OK        = new HttpStatus(200)   ← BY_CODE ще null!
├─ 2. NOT_FOUND = new HttpStatus(404)   ← і досі null
├─ 3. BY_CODE   = new HashMap<>()       ← аж тепер
└─ 4. статичні блоки
```

У звичайному класі така помилка проявилася б `NullPointerException` під час виконання. Для enum вона настільки типова, що мова забороняє її синтаксично: з конструктора не можна звертатися до статичних полів власного enum. Виняток — константи часу компіляції, як `G` у `Planet`: їхнє значення відоме ще до запуску.

Розв'язання випливає з діаграми. Треба заповнити словник на кроці 4, коли готові й константи, і сам словник:

```java run
import java.util.HashMap;
import java.util.Map;

public class Main {
    enum HttpStatus {
        OK(200, "Усе гаразд"),
        NOT_FOUND(404, "Не знайдено"),
        TEAPOT(418, "Я чайник"),
        UNAVAILABLE(503, "Сервіс недоступний");

        private static final Map<Integer, HttpStatus> BY_CODE =
                new HashMap<>();

        static {
            for (HttpStatus status : values()) {
                HttpStatus old = BY_CODE.put(status.code, status);
                if (old != null) {
                    throw new IllegalStateException(
                            "однаковий код: " + old + " і " + status);
                }
            }
        }

        private final int code;
        private final String text;

        HttpStatus(int code, String text) {
            this.code = code;
            this.text = text;
        }

        static HttpStatus of(int code) {
            HttpStatus status = BY_CODE.get(code);
            if (status == null) {
                throw new IllegalArgumentException("невідомий код " + code);
            }
            return status;
        }

        boolean isError() { return code >= 400; }

        @Override
        public String toString() { return code + " " + text; }
    }

    public static void main(String[] args) {
        HttpStatus status = HttpStatus.of(404);
        System.out.println(status + ", помилка: " + status.isError());
        System.out.println(status.name());
        System.out.println(HttpStatus.of(200) == HttpStatus.OK);
        try {
            HttpStatus.of(999);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
404 Не знайдено, помилка: true
NOT_FOUND
true
невідомий код 999
```

Метод `put` повертає попереднє значення за цим ключем. Ми скористалися цим, щоб упіймати копіювання з незміненим числом: дві константи з кодом 404 не дадуть програмі навіть почати роботу з цим enum. Помилка в даних, знайдена одразу, коштує дешевше, ніж та, що дрімає.

> [!DEEP]
> Якщо статична ініціалізація завершується винятком, як у нашій перевірці, перше звертання до enum дасть `ExceptionInInitializerError`, а всі наступні — `NoClassDefFoundError`, бо клас назавжди позначено непридатним. Докладніше про ці помилки — у розділі про `Error`.

Тепер зрозуміло, чим замінити заборонений `ordinal()` зі збережених даних. Дайте константі *власний* стабільний код, як це зроблено з 404. Він записаний у програмі явно, не залежить від порядку рядків, і ніхто не змінить його ненароком.

## Поведінка, що випливає з даних

Поля й методи роблять з enum маленьку базу знань. Замість того щоб у десяти місцях писати `if (status == NOT_FOUND || status == TEAPOT || …)`, код запитує `status.isError()`. Ще один приклад — дні тижня, які самі знають свою назву і чи вони вихідні, та ще й уміють рахувати вперед і назад:

```java run
public class Main {
    enum Day {
        MONDAY("понеділок", false),
        TUESDAY("вівторок", false),
        WEDNESDAY("середа", false),
        THURSDAY("четвер", false),
        FRIDAY("п'ятниця", false),
        SATURDAY("субота", true),
        SUNDAY("неділя", true);

        private final String title;
        private final boolean weekend;

        Day(String title, boolean weekend) {
            this.title = title;
            this.weekend = weekend;
        }

        String title() { return title; }
        boolean isWeekend() { return weekend; }

        Day plus(int days) {
            Day[] all = values();
            return all[Math.floorMod(ordinal() + days, all.length)];
        }
    }

    public static void main(String[] args) {
        Day today = Day.FRIDAY;
        Day deadline = today.plus(10);
        System.out.println(deadline.title() + " " + deadline.isWeekend());
        System.out.println(Day.MONDAY.plus(-1).title());
    }
}
```
```output
понеділок false
неділя
```

Тут `ordinal()` ужито доречно: дні тижня справді йдуть по колу, порядок є їхнім змістом, і число не виходить за межі методу. `Math.floorMod` замість `%` потрібен, щоб крок назад від понеділка дав 6, а не −1.

> [!TIP]
> Два параметри типу `boolean` поспіль читаються погано: `SATURDAY("субота", true, false)`. Що тут `true`? Для єдиної рідкісної властивості зробіть другий конструктор без прапорця: `MONDAY("понеділок")` викличе `this(title, false)`. Конструктори enum перевантажуються, як звичайні.

Писати власний `Day` у справжній програмі не треба: у стандартній бібліотеці вже є `java.time.DayOfWeek` з методом `plus`. Зазирніть якось у його джерельний код: `plus` там теж бере остачу від ділення на 7 і дістає константу з масиву.

:::quiz
У enum є поле `private int clicks;` (не `final`) і метод `click()`, який його збільшує. Дві частини програми працюють з `Button.SAVE`. Що станеться?
- [ ] Кожна частина матиме власний лічильник
- [x] Лічильник буде спільний: `Button.SAVE` — один об'єкт на всю програму
- [ ] Помилка компіляції: поля enum мусять бути `final`
- [ ] Лічильник скидатиметься після кожного виклику `values()`
! Мова дозволяє змінні поля, але константа одна на весь процес, тож це звичайний глобальний змінний стан з усіма його вадами: приховані зв'язки між частинами програми й гонитви між потоками.
:::

:::exercise Ранги гравців
У грі є ранги з мінімальною кількістю очок і назвою: `NOVICE` — 0, «новачок»; `FIGHTER` — 100, «боєць»; `MASTER` — 500, «майстер»; `LEGEND` — 2000, «легенда».

Допишіть enum `Rank`:

- метод `of(int points)` повертає *найвищий* ранг, для якого очок вистачає;
- метод `next()` повертає наступний ранг, а для останнього — його самого;
- метод `describe(int points)` повертає рядок `боєць, до майстер ще 380`, а для найвищого рангу — лише `легенда`.

@hint У `of` пройдіться по `values()` від першого до останнього, щоразу запам'ятовуючи ранг, якщо `points >= rank.minPoints`.
@hint У `next` обчисліть `ordinal() + 1` і перевірте, чи не вийшли за межі масиву `values()`.
@hint `describe` — метод екземпляра. Скільки лишилося очок: `next().minPoints - points`.

```java starter
public class Main {
    enum Rank {
        NOVICE(0, "новачок"),
        FIGHTER(100, "боєць"),
        MASTER(500, "майстер"),
        LEGEND(2000, "легенда");

        private final int minPoints;
        private final String title;

        Rank(int minPoints, String title) {
            this.minPoints = minPoints;
            this.title = title;
        }

        static Rank of(int points) {
            return NOVICE;      // TODO
        }

        Rank next() {
            return this;        // TODO
        }

        String describe(int points) {
            return title;       // TODO
        }
    }

    public static void main(String[] args) {
        int[] samples = {0, 120, 500, 9000};
        for (int points : samples) {
            System.out.println(Rank.of(points).describe(points));
        }
    }
}
```
```java solution
public class Main {
    enum Rank {
        NOVICE(0, "новачок"),
        FIGHTER(100, "боєць"),
        MASTER(500, "майстер"),
        LEGEND(2000, "легенда");

        private final int minPoints;
        private final String title;

        Rank(int minPoints, String title) {
            this.minPoints = minPoints;
            this.title = title;
        }

        static Rank of(int points) {
            Rank best = NOVICE;
            for (Rank rank : values()) {
                if (points >= rank.minPoints) best = rank;
            }
            return best;
        }

        Rank next() {
            Rank[] all = values();
            int index = ordinal() + 1;
            return index < all.length ? all[index] : this;
        }

        String describe(int points) {
            Rank next = next();
            if (next == this) return title;
            return title + ", до " + next.title
                    + " ще " + (next.minPoints - points);
        }
    }

    public static void main(String[] args) {
        int[] samples = {0, 120, 500, 9000};
        for (int points : samples) {
            System.out.println(Rank.of(points).describe(points));
        }
    }
}
```
```output
новачок, до боєць ще 100
боєць, до майстер ще 380
майстер, до легенда ще 1500
легенда
```
:::

## Підсумок

- Константа enum — об'єкт, тож може мати поля, конструктор і методи. Дані про варіант живуть у самому варіанті, а не в розкиданих `switch`.
- Конструктор завжди приватний і виконується раз на константу під час ініціалізації класу.
- Константи створюються раніше за інші статичні поля, тому конструктор не має права до них звертатися.
- Для пошуку за кодом заповніть статичний словник у статичному блоці й заодно перевірте коди на повтори.
- Поля робіть `final`: змінна константа — це глобальна змінна в красивому костюмі.

Усі наші планети рахують тяжіння за однією формулою. А якщо кожна константа мусить робити щось *своє*? Далі навчимо варіанти відрізнятися не лише даними, а й поведінкою.
