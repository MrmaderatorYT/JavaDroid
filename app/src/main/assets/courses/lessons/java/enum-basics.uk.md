# Що таке enum і чому не int

Уявіть програму для кав'ярні. Розмір напою буває малим, середнім і великим. Як зберегти його в змінній? Найпростіше домовитися про числа: 0, 1, 2. Так робили десятиліттями, зокрема і в самій Java до версії 5. Подивімося, чим це закінчується.

```java run
public class Main {
    static final int SIZE_SMALL = 0;
    static final int SIZE_MEDIUM = 1;
    static final int SIZE_LARGE = 2;

    static final int MILK_NONE = 0;
    static final int MILK_COW = 1;
    static final int MILK_OAT = 2;

    static void order(int size, int milk) {
        System.out.println("розмір=" + size + " молоко=" + milk);
    }

    public static void main(String[] args) {
        order(SIZE_LARGE, MILK_NONE);
        order(MILK_NONE, SIZE_LARGE);   // переплутали місцями
        order(17, -5);                  // а це взагалі що?
    }
}
```
```output
розмір=2 молоко=0
розмір=0 молоко=2
розмір=17 молоко=-5
```

Гість просив велику чорну каву, а отримав малу з вівсяним молоком. Компілятор задоволений: `int` і є `int`. Перелічимо, що тут погано:

- **Немає перевірки типів.** Розмір, молоко, вік і рік для компілятора однакові.
- **Немає меж.** Параметр приймає чотири мільярди значень, з яких змістовні три. Кожен метод мусить перевіряти решту сам.
- **Немає імен під час виконання.** У журналі буде `розмір=2`, і згадуйте, що це означало.
- **Немає списку.** Щоб показати меню всіх розмірів, доведеться вести окремий масив і не забувати його оновлювати.
- **Константи вростають у чужий код.** Значення `static final int` компілятор підставляє в місця використання. Змінили число в бібліотеці — програми, які її вживають, далі живуть зі старим, доки їх не перекомпілюють.

Нам потрібен тип, у якого *рівно три* значення, з іменами, і щоб компілятор про них знав.

## Тип із вичерпним списком значень

Саме це й робить `enum` (від *enumeration*, перелік):

```java run
public class Main {
    enum Size { SMALL, MEDIUM, LARGE }
    enum Milk { NONE, COW, OAT }

    static void order(Size size, Milk milk) {
        System.out.println("розмір=" + size + " молоко=" + milk);
    }

    public static void main(String[] args) {
        order(Size.LARGE, Milk.NONE);

        for (Size size : Size.values()) {
            System.out.println(size.ordinal() + " " + size.name());
        }
        System.out.println(Size.SMALL.compareTo(Size.LARGE) < 0);
    }
}
```
```output
розмір=LARGE молоко=NONE
0 SMALL
1 MEDIUM
2 LARGE
true
```

`Size` — повноцінний тип, а `SMALL`, `MEDIUM`, `LARGE` — його єдині об'єкти. Їх створено один раз, коли клас `Size` ініціалізувався, і нових не з'явиться ніколи. Спробуємо обдурити компілятор:

```java compile-fail
enum Size { SMALL, MEDIUM, LARGE }
enum Milk { NONE, COW, OAT }

Size a = Milk.OAT;      // чужий перелік
Size b = 2;             // число
Size c = new Size();    // новий екземпляр
```

Усі три рядки відхилено. На останній компілятор каже `enum classes may not be instantiated`. Помилка, яку раніше помітив би гість кав'ярні, тепер не проходить далі редактора.

Імена констант за домовленістю пишуть ВЕЛИКИМИ_ЛІТЕРАМИ, як і інші константи.

## Що вміє кожен enum

Методи перелікам дістаються двома шляхами. `values()` і `valueOf(String)` компілятор генерує в кожному з них, а решту всі вони успадковують від класу `java.lang.Enum`:

| Метод | Що дає |
|---|---|
| `values()` | масив усіх констант у порядку оголошення |
| `valueOf("LARGE")` | константу за точним ім'ям |
| `name()` | ім'я, як у коді; змінити не можна |
| `toString()` | спершу те саме, але можна перевизначити |
| `ordinal()` | порядковий номер від нуля |
| `compareTo(other)` | порівняння за порядком оголошення |

Щодо `name()` і `toString()`: перший для програм, другий для людей. Якщо зберігаєте значення у файл, беріть `name()`, бо `toString` хтось колись перевизначить заради красивого вигляду.

### Оператор == нарешті безпечний

У попередньому розділі ми так довго вчилися не порівнювати об'єкти через `==`, що тут варто наголосити: для enum це *правильний* спосіб. Кожна константа існує в одному екземплярі, тож «той самий об'єкт» і «те саме значення» — одне й те саме. До того ж `==` має дві переваги перед `equals`:

```java run
enum Size { SMALL, MEDIUM, LARGE }

Size chosen = null;
System.out.println(chosen == Size.LARGE);
System.out.println(Size.LARGE.equals(chosen));
System.out.println(Size.valueOf("LARGE") == Size.LARGE);
```
```output
false
false
true
```

Перший рядок не впав, хоча `chosen` дорівнює `null`; виклик `chosen.equals(Size.LARGE)` дав би `NullPointerException`. Друга перевага невидима: порівняння `size == Milk.OAT` навіть не скомпілюється, бо типи різні, а `size.equals(Milk.OAT)` мовчки поверне `false`.

:::quiz
Чому для `String` порівняння `==` ненадійне, а для enum надійне?
- [ ] Для enum компілятор непомітно замінює `==` на `equals`
- [ ] Значення enum зберігаються як числа, а не як об'єкти
- [x] Рядків з однаковим вмістом може бути багато, а кожна константа enum — єдиний об'єкт
- [ ] Оператор `==` порівнює порядкові номери констант
! `==` усюди робить одне й те саме: порівнює посилання. Різниця в тому, скільки об'єктів можуть позначати те саме значення. Для рядків — скільки завгодно, для константи enum — рівно один на весь час роботи програми.
:::

## Enum і switch

Перелік і `switch` створені одне для одного. Компілятор знає повний список варіантів, тому може перевірити, чи ви нічого не забули:

```java run
public class Main {
    enum Size { SMALL, MEDIUM, LARGE }

    static int price(Size size) {
        return switch (size) {
            case SMALL -> 45;
            case MEDIUM -> 60;
            case LARGE -> 75;
        };
    }

    public static void main(String[] args) {
        for (Size size : Size.values()) {
            System.out.println(size + ": " + price(size) + " грн");
        }
    }
}
```
```output
SMALL: 45 грн
MEDIUM: 60 грн
LARGE: 75 грн
```

У мітках пишемо просто `SMALL`, без `Size.`: тип і так відомий. (Повне ім'я `Size.SMALL` тут дозволено лише з Java 21.) Зверніть увагу, що гілки `default` немає, і це навмисно. Якщо завтра в меню з'явиться `EXTRA_LARGE`, то `switch`-вираз перестане компілюватися з повідомленням `the switch expression does not cover all possible input values`. Компілятор сам проведе вас по всіх місцях, які треба оновити. А `default -> 0` приховав би проблему, і найбільша кава стала б безплатною.

> [!TIP]
> Не додавайте `default` до `switch`-виразу за enum «про всяк випадок». Без нього ви отримуєте помилку компіляції там, де інакше отримали б помилку в логіці. Звичайний `switch`-оператор, який не повертає значення, такої перевірки для enum не робить, і це ще одна причина віддати перевагу виразу.

## З рядка в enum і назад

Дані приходять ззовні текстом: з форми, файлу, мережі. Зворотний шлях, `valueOf`, суворий до педантичності:

```java run jvm throws
public class Main {
    enum Size { SMALL, MEDIUM, LARGE }

    public static void main(String[] args) {
        System.out.println(Size.valueOf("SMALL"));
        System.out.println(Size.valueOf("small"));
    }
}
```
```output
SMALL
Exception in thread "main" java.lang.IllegalArgumentException: No enum constant Main.Size.small
	at java.base/java.lang.Enum.valueOf(Enum.java:293)
	at Main$Size.valueOf(Main.java:2)
	at Main.main(Main.java:6)
```

Для внутрішніх даних така суворість на користь: невідоме ім'я означає зіпсований файл. А для введеного людиною потрібен м'якший розбір. Напишемо метод, який не зважає на регістр і пробіли, а на незнайоме слово відповідає значенням за замовчуванням:

```java run
import java.util.Locale;

public class Main {
    enum Size {
        SMALL, MEDIUM, LARGE;

        static Size parse(String text, Size fallback) {
            if (text == null) return fallback;
            String wanted = text.strip().toUpperCase(Locale.ROOT);
            for (Size size : values()) {
                if (size.name().equals(wanted)) return size;
            }
            return fallback;
        }
    }

    public static void main(String[] args) {
        System.out.println(Size.parse(" large ", Size.MEDIUM));
        System.out.println(Size.parse("гігантська", Size.MEDIUM));
        System.out.println(Size.parse(null, Size.SMALL));
    }
}
```
```output
LARGE
MEDIUM
SMALL
```

Як бачите, всередині enum можуть бути методи. Щойно після констант іде ще щось, їхній список треба завершити крапкою з комою. І згадайте турецьку `i` з уроку про форматування: без `Locale.ROOT` слово `medium` на телефоні з турецькою мовою стало б `MEDİUM`, з крапкою над літерою, і розбір зламався б.

## Чому не можна зберігати ordinal

`ordinal()` повертає акуратне маленьке число. Рука так і тягнеться записати його в базу даних: компактніше ж, ніж рядок. Стримайте її. Ось що буде через пів року, коли між старими константами вставлять нову:

```java run
public class Main {
    enum OldStatus { NEW, PAID, SHIPPED }

    // нова версія програми
    enum Status { NEW, CONFIRMED, PAID, SHIPPED }

    public static void main(String[] args) {
        int savedNumber = OldStatus.PAID.ordinal();
        String savedName = OldStatus.PAID.name();

        System.out.println("за номером: " + Status.values()[savedNumber]);
        System.out.println("за іменем:  " + Status.valueOf(savedName));
    }
}
```
```output
за номером: CONFIRMED
за іменем:  PAID
```

Усі оплачені замовлення перетворилися на «лише підтверджені». Жодного винятку, жодного попередження, самі розгнівані клієнти. Порядковий номер залежить від *місця в тексті програми*, і будь-хто може його змінити, просто відсортувавши константи за абеткою.

> [!WARNING]
> `ordinal()` не виходить за межі одного запуску програми: ні у файл, ні в базу, ні в мережу. Документація прямо каже, що більшості програмістів цей метод не знадобиться; він існує для колекцій на зразок `EnumMap`. Зберігайте `name()` або власний код, про який поговоримо в наступному уроці.

Ім'я теж не вічне: перейменуєте константу — старі файли перестануть читатися. Але тоді `valueOf` хоча б голосно впаде, а не збреше.

:::quiz
У базі зберігається `name()` статусу. Яка зміна в enum безпечна для вже збережених даних?
- [x] Переставити константи місцями
- [ ] Перейменувати `SHIPPED` на `SENT`
- [ ] Видалити `NEW`, якщо нових замовлень зараз не роблять
- [ ] Записати всі константи малими літерами
! `name()` не залежить від порядку, тож переставляти й вставляти константи можна вільно. Перейменування, зміна регістру чи видалення призведуть до того, що `valueOf` не знайде константу для старих записів.
:::

> [!NOTE]
> Інколи замість enum беруть рядкові константи: `"small"`, `"large"`. Вони хоча б читаються в журналі, але решта вад на місці: можна передати будь-який рядок, а одруківка `"lagre"` виявиться лише під час виконання.

:::exercise Камінь, ножиці, папір
Є перелік `Move` з константами `ROCK`, `SCISSORS`, `PAPER`. Допишіть:

- метод `beats(Move other)`: камінь б'є ножиці, ножиці б'ють папір, папір б'є камінь;
- метод `play(String first, String second)`, який повертає `нічия`, `перший` або `другий`, а якщо хоча б один хід не розпізнано — `невідомий хід`.

Ходи передають будь-яким регістром. Метод `parse` уже готовий: на незнайоме слово він повертає `null`.

@hint `beats` зручно написати через `switch (this)`: кожна гілка повертає результат порівняння на зразок `other == SCISSORS`.
@hint У `play` спершу перевірте обидва значення на `null`, потім рівність через `==`, а вже потім `beats`.

```java starter
import java.util.Locale;

public class Main {
    enum Move {
        ROCK, SCISSORS, PAPER;

        boolean beats(Move other) {
            return false;   // TODO
        }

        static Move parse(String text) {
            for (Move move : values()) {
                if (move.name().equals(text.toUpperCase(Locale.ROOT))) {
                    return move;
                }
            }
            return null;
        }
    }

    static String play(String first, String second) {
        return "?";         // TODO
    }

    public static void main(String[] args) {
        System.out.println(play("rock", "SCISSORS"));
        System.out.println(play("Rock", "paper"));
        System.out.println(play("paper", "PAPER"));
        System.out.println(play("scissors", "lizard"));
    }
}
```
```java solution
import java.util.Locale;

public class Main {
    enum Move {
        ROCK, SCISSORS, PAPER;

        boolean beats(Move other) {
            return switch (this) {
                case ROCK -> other == SCISSORS;
                case SCISSORS -> other == PAPER;
                case PAPER -> other == ROCK;
            };
        }

        static Move parse(String text) {
            for (Move move : values()) {
                if (move.name().equals(text.toUpperCase(Locale.ROOT))) {
                    return move;
                }
            }
            return null;
        }
    }

    static String play(String first, String second) {
        Move a = Move.parse(first);
        Move b = Move.parse(second);
        if (a == null || b == null) return "невідомий хід";
        if (a == b) return "нічия";
        return a.beats(b) ? "перший" : "другий";
    }

    public static void main(String[] args) {
        System.out.println(play("rock", "SCISSORS"));
        System.out.println(play("Rock", "paper"));
        System.out.println(play("paper", "PAPER"));
        System.out.println(play("scissors", "lizard"));
    }
}
```
```output
перший
другий
нічия
невідомий хід
```
:::

## Підсумок

- `enum` описує тип із вичерпним списком значень. Компілятор не пропустить ні числа, ні константи з чужого переліку.
- Кожна константа — єдиний об'єкт, тому порівнюйте їх через `==`: це безпечно навіть із `null`.
- `switch`-вираз без `default` змусить оновити код, коли список зросте.
- `valueOf` вимагає точного імені й кидає `IllegalArgumentException`; для введення користувача пишіть власний розбір.
- `ordinal()` залежить від порядку в тексті програми. Не зберігайте його ніде.

Поки що наші константи вміють лише бути собою. Але ж вони об'єкти, а в об'єктів бувають поля. Наступного разу дамо планетам масу, а кодам HTTP — пояснення.
