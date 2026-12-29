# Конструктори

У минулому уроці об'єкт народжувався порожнім, а поля ми заповнювали потім, рядок за рядком. Подивімося, що буває, коли між «створили» і «заповнили» щось загубилося:

```java run
public class Main {
    public static void main(String[] args) {
        Account account = new Account();
        account.balance = 100;
        // owner забули, балансу ніхто не перевіряв
        System.out.println(account.owner + ": " + account.balance);
    }
}

class Account {
    String owner;
    int balance;
}
```
```output
null: 100
```

Рахунок нічийний, але зі ста гривнями. Найгірше, що програма не впала. Вона працюватиме далі, і `null` спливе згодом: у листі клієнтові, у звіті, у базі. Шукати, хто створив такий рахунок, доведеться назад по слідах.

Причина в тому, що об'єкт *може існувати* в стані, який не має сенсу. Конструктор закриває цю можливість: він робить так, щоб незавершеного рахунка не було жодної миті.

## Код, без якого об'єкта не буде

**Конструктор** (constructor) — це блок коду, який виконується під час кожного `new`. Він має ім'я класу й не має типу результату, навіть `void`:

```java run
public class Main {
    public static void main(String[] args) {
        Account account = new Account("Олена", 100);
        System.out.println(account.owner + ": " + account.balance);
    }
}

class Account {
    final String owner;
    int balance;

    Account(String owner, int balance) {
        this.owner = owner;
        this.balance = balance;
    }
}
```
```output
Олена: 100
```

Тепер, щоб отримати рахунок, треба назвати власника. Забути його не вийде, бо код не скомпілюється. Слово `final` біля поля `owner` — ще одна обіцянка: значення присвоять рівно один раз, у конструкторі, і потім не змінюватимуть. Якщо якийсь конструктор забуде заповнити `final`-поле, це теж помилка компіляції.

> [!WARNING]
> Якщо написати перед ім'ям `void`, вийде не конструктор, а звичайний метод, який випадково зветься як клас: `void Account(String owner) { ... }`. Мова таке дозволяє, `new` його не викликає, а поля лишаються порожніми. Помітили дивні `null` після `new` — перевірте, чи не закралося зайве слово.

## Конструктор, якого ви не писали

Звідки ж у минулому уроці брався `new Student()`, коли жодного конструктора ми не оголошували? Компілятор додав його сам. Якщо в класі немає *жодного* конструктора, з'являється **конструктор за замовчуванням** (default constructor): без параметрів, з порожнім тілом і тим самим рівнем доступу, що й у класу.

Важливе слово тут — «жодного». Щойно ви напишете хоча б один власний, подарунок зникає:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        Account account = new Account();
    }
}

class Account {
    final String owner;

    Account(String owner) {
        this.owner = owner;
    }
}
```

Компілятор скаже: `constructor Account in class Account cannot be applied to given types`. Це логічно. Ви щойно оголосили, що рахунок без власника неможливий, і було б дивно, якби мова потай лишала чорний хід. З цієї ж причини додавання першого конструктора до вже вживаного класу ламає весь код, де було написано `new Account()`.

## Перевіряйте на вході

Обов'язковий параметр ще не означає розумний. Ніщо не заважає викликати `new Account(null, -500)`. Конструктор — найкраще місце, щоб таке відхилити:

```java run jvm throws
public class Main {
    public static void main(String[] args) {
        System.out.println(new Account("Олена", 100).owner);
        Account broken = new Account("Марко", -500);
        System.out.println("сюди не дійдемо: " + broken.owner);
    }
}

class Account {
    final String owner;
    int balance;

    Account(String owner, int balance) {
        if (owner == null || owner.isBlank()) {
            throw new IllegalArgumentException("потрібне ім'я власника");
        }
        if (balance < 0) {
            throw new IllegalArgumentException("баланс від'ємний: " + balance);
        }
        this.owner = owner;
        this.balance = balance;
    }
}
```
```output
Олена
Exception in thread "main" java.lang.IllegalArgumentException: баланс від'ємний: -500
	at Account.<init>(Main.java:18)
	at Main.main(Main.java:4)
```

Команда `throw` перериває роботу і повідомляє про проблему винятком. Докладно про них буде окремий розділ, а поки досить знати два факти. Перший: присвоювання `Account broken = ...` не відбулося, тож змінна не отримала недоробленого об'єкта. Другий: програма зупинилася *там, де помилилися*, а не за годину в іншому кінці коду. Цей принцип називають «падай рано» (fail fast).

У тексті помилки є дивне ім'я `Account.<init>`. Запам'ятайте його, ми до нього ще повернемося.

Після таких перевірок решта методів класу може спиратися на факт: власник є, баланс не від'ємний. Не треба перевіряти це знову в кожному методі. Умову, істинну протягом усього життя об'єкта, називають **інваріантом** (invariant). Конструктор його встановлює, методи зобов'язані не порушити.

:::quiz
У класі є єдиний конструктор `Point(int x, int y)`. Що станеться з виразом `new Point()`?
- [x] Код не скомпілюється
- [ ] Створиться точка з нулями, бо поля мають значення за замовчуванням
- [ ] Програма впаде під час виконання через брак аргументів
- [ ] Компілятор підставить два нулі замість аргументів
! Конструктор за замовчуванням з'являється лише в класі без жодного конструктора. Тут один уже є, тож підходящого для порожнього списку аргументів не існує, і це з'ясовується ще до запуску.
:::

## Кілька способів народитися: this(...)

Конструктори, як і методи, можна перевантажувати. Рахунок із нульовим балансом трапляється часто, тож зробімо для нього скорочений варіант. Наївний підхід — скопіювати тіло. Але тоді перевірки доведеться підтримувати у двох місцях, і рано чи пізно одне з них відстане. Конструктор уміє передати роботу іншому конструктору того самого класу:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(new Account("Олена", 100).describe());
        System.out.println(new Account("Марко").describe());
    }
}

class Account {
    final String owner;
    int balance;

    Account(String owner, int balance) {
        if (balance < 0) {
            throw new IllegalArgumentException("від'ємний баланс");
        }
        this.owner = owner;
        this.balance = balance;
    }

    Account(String owner) {
        this(owner, 0);         // робить усе головний конструктор
        System.out.println("(новий порожній рахунок)");
    }

    String describe() {
        return owner + ": " + balance;
    }
}
```
```output
Олена: 100
(новий порожній рахунок)
Марко: 0
```

Гарне правило: один «головний» конструктор приймає все й перевіряє все, а решта лише підставляють значення за замовчуванням і викликають його через `this(...)`.

Виклик `this(...)` має бути **першою інструкцією** конструктора. Так вимагала Java від самого початку, щоб ніхто не чіпав об'єкт до того, як про нього подбають.

## Невидимий super()

Кожен клас у Java, крім самого `Object`, має предка. Якщо ви його не назвали, це `java.lang.Object`. І кожен конструктор, який не починається з `this(...)`, спершу викликає конструктор предка. Коли ви цього не пишете, компілятор вставляє `super();` сам. Тобто насправді наш головний конструктор виглядає так:

```java
Account(String owner, int balance) {
    super();                    // додав компілятор: Object()
    if (balance < 0) ...
```

Для класу без явного предка це формальність: конструктор `Object` порожній. Справжню роль `super(...)` зіграє в розділі про успадкування, де предок матиме власні поля та власні вимоги.

> [!NOTE]
> У Java 25 правило «перша інструкція» пом'якшили (JEP 513, *flexible constructor bodies*). Тепер перед `super(...)` чи `this(...)` можна перевіряти аргументи й робити обчислення, аби тільки не читати ще не створений об'єкт. У Java 21 такий код не компілюється, тому перевірки, потрібні до виклику предка, виносять у статичний метод: `super(checkAge(age))`.

## Що всередині: метод на ім'я <init>

Тепер про дивне ім'я з повідомлення. У байткоді конструктор — це спеціальний метод `<init>`. Кутові дужки обрано навмисно: в ідентифікаторі Java вони заборонені, тож випадково так назвати власний метод неможливо. Ось що покаже `javap -c` для виразу `new Account("Марко")`:

```text
new           #7   // class Account  ← пам'ять, поля = 0
dup                // друга копія посилання
ldc           #9   // String Марко
invokespecial #11  // Account."<init>":(Ljava/lang/String;)V
```

Літера `V` наприкінці означає `void`. Конструктор справді нічого не повертає: об'єкт створила інструкція `new`, а `<init>` лише наповнює готову пам'ять. Посилання повертає весь вираз `new`, а не конструктор. Звідси й пояснення, чому в оголошенні немає типу результату.

> [!DEEP]
> `final`-поля об'єкта JVM дозволяє записувати тільки всередині `<init>` того самого класу. А ще вони дають гарантію для багатопотокових програм: якщо конструктор не роздав `this` назовні завчасно, інші потоки побачать `final`-поля вже заповненими. До цього повернемося в розділі про модель пам'яті.

## Коли конструктора замало: статичні фабрики

У конструктора одне-єдине ім'я, і це незручно. Нехай є клас «температура». `new Temperature(300)` — це градуси чи кельвіни? Два конструктори з одним `double` оголосити не можна, бо їхні сигнатури однакові. Вихід — зробити конструктор **приватним** і дати назви статичним методам:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(Temperature.ofCelsius(20).celsius());
        System.out.println(Temperature.ofKelvin(273.15).celsius());
        System.out.println(Temperature.ofCelsius(0) == Temperature.ZERO);
    }
}

class Temperature {
    static final Temperature ZERO = new Temperature(0);

    private final double celsius;

    private Temperature(double celsius) {   // лише для своїх
        this.celsius = celsius;
    }

    static Temperature ofCelsius(double value) {
        return value == 0 ? ZERO : new Temperature(value);
    }

    static Temperature ofKelvin(double value) {
        return new Temperature(value - 273.15);
    }

    double celsius() {
        return celsius;
    }
}
```
```output
20.0
0.0
true
```

Слово `private` означає «видно лише всередині цього класу». Ззовні `new Temperature(...)` не скомпілюється, і єдина дорога веде через фабрики. Що вони дають порівняно з конструктором:

- **Ім'я.** `ofKelvin` читається однозначно.
- **Право не створювати новий об'єкт.** Для нуля повертається той самий готовий екземпляр. Конструктор так не вміє: `new` завжди створює новий об'єкт.
- **Свободу типу.** Фабрика може повернути підтип, про який той, хто викликає, й не здогадується.

Ви вже зустрічали фабрики в бібліотеці: `Integer.valueOf(5)`, `List.of(1, 2)`, `LocalDate.of(2026, 12, 22)`. Назви усталені: `of` складає об'єкт із частин, `from` перетворює з іншого типу, `valueOf` і `parse` розбирають значення, `getInstance` натякає, що екземпляр може бути спільним.

## Багато параметрів: Builder

Інша біда — конструктор із сімома параметрами, п'ять із яких необов'язкові. Виклик `new Pizza(30, true, false, true, false, null, 2)` прочитати неможливо, а переплутати два `boolean` дуже легко, і компілятор цього не помітить. Для таких класів є патерн **Builder** (будівельник): допоміжний об'єкт збирає налаштування по одному, а наприкінці віддає готовий результат.

```java run
public class Main {
    public static void main(String[] args) {
        Pizza pizza = new Pizza.Builder(30)
                .cheese()
                .topping("гриби")
                .topping("оливки")
                .build();
        System.out.println(pizza.describe());
    }
}

class Pizza {
    private final int size;
    private final boolean cheese;
    private final String toppings;

    private Pizza(Builder b) {
        this.size = b.size;
        this.cheese = b.cheese;
        this.toppings = b.toppings;
    }

    String describe() {
        return size + " см, сир: " + (cheese ? "так" : "ні")
                + ", начинка:" + toppings;
    }

    static class Builder {
        private final int size;             // обов'язковий параметр
        private boolean cheese;             // решта має типові значення
        private String toppings = "";

        Builder(int size) {
            this.size = size;
        }

        Builder cheese() {
            cheese = true;
            return this;                    // тому працює ланцюжок
        }

        Builder topping(String name) {
            toppings += " " + name;
            return this;
        }

        Pizza build() {
            if (size < 10) throw new IllegalStateException("замала");
            return new Pizza(this);
        }
    }
}
```
```output
30 см, сир: так, начинка: гриби оливки
```

`static class` усередині класу поки сприймайте як звичайний клас, що живе «в гостях»; про вкладені класи буде наприкінці розділу. Головне тут інше: `Builder` змінюваний і тимчасовий, а сама `Pizza` незмінна й з'являється на світ одразу готовою, після перевірки в `build()`. Для двох-трьох параметрів будівельник зайвий. Беріть його, коли їх багато і більшість необов'язкові.

:::quiz
Навіщо в класі з фабриками `ofCelsius` і `ofKelvin` робити конструктор приватним?
- [ ] Приватний конструктор виконується швидше
- [ ] Інакше статичні методи не зможуть його викликати
- [x] Щоб об'єкт не можна було створити в обхід фабрик, плутаючи одиниці
- [ ] Цього вимагає компілятор, якщо в класі є статичні методи
! Статичні методи бачать конструктор за будь-якого доступу, і компілятор нічого не вимагає. Приватність лишає тільки ті входи, у яких одиниці названо явно.
:::

## Чого не робити в конструкторі

Поки конструктор не завершився, об'єкт недобудований. Тому:

- Не передавайте `this` назовні: не додавайте себе до спільних списків, не реєструйтеся слухачем подій. Хтось може скористатися об'єктом із порожніми полями.
- Не викликайте методів, які можна **перевизначити** в нащадку. Його код запуститься раніше, ніж заповняться його поля. У наступному уроці ви побачите цю пастку наживо.
- Не робіть важкої роботи: читання файлів, мережі, довгих обчислень. Від `new` цього не чекають. Краще фабрика з чесною назвою, наприклад `Config.load(path)`.

:::exercise Нормалізований дріб
Напишіть клас `Fraction` для звичайних дробів. Об'єкт має *завжди* зберігати дріб у нормальному вигляді: скорочений, з додатним знаменником.

- Конструктор `Fraction(int num, int den)`: якщо `den` дорівнює 0, кидає `IllegalArgumentException`; інакше переносить знак до чисельника і ділить обидва числа на найбільший спільний дільник. Метод `gcd` уже написано.
- Конструктор `Fraction(int whole)` створює ціле число (знаменник 1) і викликає перший.
- `plus(Fraction other)` повертає *новий* дріб, суму двох.
- `text()` повертає `чисельник/знаменник`, а якщо знаменник 1 — лише чисельник.

@hint Якщо `den < 0`, змініть знак обох чисел до скорочення. Параметрам конструктора можна присвоювати нові значення.
@hint `a/b + c/d = (a*d + c*b) / (b*d)`. Скорочувати в `plus` не треба, це зробить конструктор.

```java starter
public class Main {
    public static void main(String[] args) {
        System.out.println(new Fraction(6, 8).text());
        System.out.println(new Fraction(1, -2).text());
        System.out.println(new Fraction(5).text());
        Fraction half = new Fraction(1, 2);
        System.out.println(half.plus(new Fraction(1, 3)).text());
        System.out.println(half.plus(half).text());
    }
}

class Fraction {
    final int num;
    final int den;

    Fraction(int num, int den) {
        // TODO: перевірка, знак, скорочення
        this.num = num;
        this.den = den;
    }

    Fraction(int whole) {
        this(0, 1); // TODO
    }

    Fraction plus(Fraction other) {
        return this; // TODO
    }

    String text() {
        return ""; // TODO
    }

    static int gcd(int a, int b) {
        return b == 0 ? Math.abs(a) : gcd(b, a % b);
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        System.out.println(new Fraction(6, 8).text());
        System.out.println(new Fraction(1, -2).text());
        System.out.println(new Fraction(5).text());
        Fraction half = new Fraction(1, 2);
        System.out.println(half.plus(new Fraction(1, 3)).text());
        System.out.println(half.plus(half).text());
    }
}

class Fraction {
    final int num;
    final int den;

    Fraction(int num, int den) {
        if (den == 0) {
            throw new IllegalArgumentException("нульовий знаменник");
        }
        if (den < 0) {
            num = -num;
            den = -den;
        }
        int divisor = gcd(num, den);
        this.num = num / divisor;
        this.den = den / divisor;
    }

    Fraction(int whole) {
        this(whole, 1);
    }

    Fraction plus(Fraction other) {
        return new Fraction(num * other.den + other.num * den,
                den * other.den);
    }

    String text() {
        return den == 1 ? "" + num : num + "/" + den;
    }

    static int gcd(int a, int b) {
        return b == 0 ? Math.abs(a) : gcd(b, a % b);
    }
}
```
```output
3/4
-1/2
5
5/6
1
```
:::

## Підсумок

- Конструктор гарантує, що об'єкт від першої миті перебуває в осмисленому стані. Перевіряйте аргументи саме тут.
- Конструктор за замовчуванням існує, лише поки ви не написали жодного власного.
- `this(...)` спрямовує всі варіанти створення до одного головного конструктора; якщо його немає, компілятор додає `super()`.
- Приватний конструктор зі статичними фабриками дає назви, спільні екземпляри й контроль. Builder рятує від довгих списків параметрів.
- У байткоді конструктор зветься `<init>` і лише заповнює пам'ять, яку виділила інструкція `new`.

Конструктор — не єдиний код, що виконується під час створення об'єкта. Є ще ініціалізатори полів, блоки й статична частина класу, і порядок, у якому все це відбувається, буває несподіваним. З ним розберемося далі.
