# record: дані без церемоній

Порахуймо, скільки коштує сказати Java «точка — це два числа». Поля, конструктор, два методи доступу, `equals`, `hashCode`, `toString`: рядків сорок, з яких змістовні два. Решту ви пишете за шаблоном, а отже, рано чи пізно помилитеся. Додасте третє поле й забудете згадати його в `equals`, і компілятор промовчить.

З Java 16 те саме записують так:

```java run
public class Main {
    record Point(int x, int y) {}

    public static void main(String[] args) {
        Point a = new Point(3, 5);
        Point b = new Point(3, 5);

        System.out.println(a);
        System.out.println(a.x() + a.y());
        System.out.println(a.equals(b));
        System.out.println(a.hashCode() == b.hashCode());
    }
}
```
```output
Point[x=3, y=5]
8
true
true
```

Один рядок, і все на місці. Але **запис** (record) — це не спосіб менше друкувати. Це заява про зміст: *цей тип є просто набором названих значень, і нічого прихованого в ньому немає*. Усе, що компілятор робить далі, випливає з цієї заяви.

## Що саме ви отримали

У дужках після імені перелічено **компоненти** запису. За ними компілятор створює:

- по одному полю `private final` на кожен компонент;
- **канонічний конструктор** з тими самими параметрами в тому самому порядку;
- метод доступу для кожного компонента: `x()`, а не `getX()`;
- `equals`, який вважає рівними записи того самого типу з рівними компонентами;
- узгоджений з ним `hashCode`;
- `toString` у форматі `Ім'я[компонент=значення, …]`.

Сам клас неявно `final` і успадковується від `java.lang.Record`. Пригадайте урок про `equals`: клас-значення варто робити фінальним, поля незмінними, а хеш рахувати за тими самими полями. Запис робить усе це за замовчуванням. Тому записи — готові ключі для `HashMap`.

Будь-який зі створених методів можна написати самому, і тоді компілятор візьме ваш. Наприклад, перевизначити `toString`, щоб сховати пароль. А от додати нового стану не вийде:

```java compile-fail
record Point(int x, int y) {
    private String label;          // поля екземпляра заборонені

    void moveRight() {
        this.x = this.x + 1;       // поле x — final
    }
}
```

На перше порушення компілятор відповідає `field declaration must be static`: усі дані об'єкта мають бути в заголовку, щоб `equals` і `toString` нічого не приховували. Приберіть поле, і побачите друге: `cannot assign a value to final variable x`.

:::quiz
Чому запис не може успадковуватися від іншого класу (`record A(int x) extends B`)?
- [ ] Бо згенеровані `equals` і `hashCode` працювали б удвічі повільніше
- [ ] Бо записи не є класами
- [x] Предок міг би мати власний стан, не видимий у заголовку, і опис «запис дорівнює своїм компонентам» перестав би бути правдою
- [ ] Бо записи створюються в стеку, а не в купі
! Технічно місце єдиного предка вже зайняв `Record`, але це наслідок задуму: заголовок має повністю описувати об'єкт. Швидкодія тут ні до чого. Реалізовувати інтерфейси записам можна, адже інтерфейс стану не несе. Записи — звичайні класи, і об'єкти їхні живуть у купі.
:::

## Конструктор, який перевіряє

Автоматичний конструктор приймає все підряд. Проміжок із 10 до 3 він створить без жодних вагань. Канонічний конструктор можна написати повністю:

```java
record Range(int from, int to) {
    Range(int from, int to) {
        if (from > to) throw new IllegalArgumentException("...");
        this.from = from;
        this.to = to;
    }
}
```

Знову повторення. Тому для записів є **компактний конструктор**: без списку параметрів і без присвоєнь. Ви пишете лише перевірки, а присвоєння полів компілятор додає в кінці сам.

```java run
public class Main {
    record Range(int from, int to) {
        Range {
            if (from > to) {
                throw new IllegalArgumentException(
                        "початок " + from + " більший за кінець " + to);
            }
        }

        int length() { return to - from; }

        boolean contains(int value) {
            return from <= value && value < to;
        }
    }

    record Tag(String name) {
        Tag {
            name = name.strip().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public static void main(String[] args) {
        Range workday = new Range(9, 18);
        System.out.println(workday.length() + " " + workday.contains(18));
        System.out.println(new Tag("  Java ").equals(new Tag("JAVA")));

        try {
            new Range(10, 3);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
9 false
true
початок 10 більший за кінець 3
```

Погляньте на `Tag`. У компактному конструкторі `name` — це *параметр*, а не поле. Йому можна присвоїти нормалізоване значення, і саме воно потрапить у поле. Писати `this.name = …` тут заборонено.

Канонічний конструктор — єдині двері. Якщо ви оголосите ще один, скажімо `Range(int to)`, він мусить починатися з виклику іншого конструктора через `this(...)`, тож дорога однаково приведе до канонічного. Обійти перевірку неможливо, навіть під час десеріалізації: для записів вона теж іде через цей конструктор.

```java
Range(int to) {
    this(0, to);
}
```

## Незмінний, але неглибоко

Поля запису `final`. Чи означає це, що запис незмінний? Не поспішайте.

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    record Leaky(String name, List<String> players) {}

    record Team(String name, List<String> players) {
        Team {
            players = List.copyOf(players);
        }
    }

    public static void main(String[] args) {
        List<String> list = new ArrayList<>();
        list.add("Оля");
        Leaky leaky = new Leaky("А", list);
        Team team = new Team("Б", list);

        list.add("чужинець");
        leaky.players().add("ще один");

        System.out.println(leaky);
        System.out.println(team);
        try {
            team.players().add("ще один");
        } catch (UnsupportedOperationException e) {
            System.out.println("склад команди Б змінити не можна");
        }
    }
}
```
```output
Leaky[name=А, players=[Оля, чужинець, ще один]]
Team[name=Б, players=[Оля]]
склад команди Б змінити не можна
```

`final` захищає посилання, а не те, на що воно вказує. `Leaky` зіпсували двічі: через список, який лишився в того, хто створював, і через список, який віддав метод `players()`. `List.copyOf` закриває обидві діри, бо робить незмінну копію (і заодно не пускає в неї `null`). Це та сама **захисна копія** з уроку про незмінні об'єкти.

> [!WARNING]
> Масиви в записах — подвійна пастка. Вони змінні, а згенерований `equals` порівнює їх за посиланням, тож два `record Data(int[] values)` з однаковими числами в різних масивах не будуть рівні. Користуйтеся `List<Integer>` або перевизначайте `equals`, `hashCode` і метод доступу вручну.

## Запис — теж клас

Нічого не заважає додати методи, статичні поля, фабрики, реалізувати інтерфейс. Змінювати запис не можна, тому «зміна» повертає новий об'єкт:

```java run
import java.util.Arrays;

public class Main {
    record Money(long kopecks) implements Comparable<Money> {
        static final Money ZERO = new Money(0);

        Money {
            if (kopecks < 0) {
                throw new IllegalArgumentException("від'ємна сума");
            }
        }

        static Money of(long hryvnias, int kopecks) {
            return new Money(hryvnias * 100 + kopecks);
        }

        Money plus(Money other) {
            return new Money(Math.addExact(kopecks, other.kopecks));
        }

        @Override
        public int compareTo(Money other) {
            return Long.compare(kopecks, other.kopecks);
        }

        @Override
        public String toString() {
            long rest = kopecks % 100;
            return kopecks / 100 + (rest < 10 ? ",0" : ",") + rest + " грн";
        }
    }

    public static void main(String[] args) {
        Money[] prices = {
            Money.of(120, 50), Money.of(9, 5), Money.of(40, 0)
        };
        Money total = Money.ZERO;
        for (Money price : prices) total = total.plus(price);
        Arrays.sort(prices);

        System.out.println(Arrays.toString(prices));
        System.out.println(total);
    }
}
```
```output
[9,05 грн, 40,00 грн, 120,50 грн]
169,55 грн
```

Такий тип на одне поле — чудова звичка. Метод `pay(Money amount, UserId who)` неможливо викликати, переплутавши аргументи, на відміну від `pay(long, long)`.

## Локальні записи

Запис можна оголосити просто всередині методу. Це зручно, коли для проміжного кроку треба тимчасово зв'язати кілька значень. Відсортуймо слова за кількістю голосних, порахувавши її лише раз для кожного слова:

```java run
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class Main {
    static int vowels(String word) {
        int count = 0;
        for (char c : word.toCharArray()) {
            if ("аеєиіїоуюя".indexOf(c) >= 0) count++;
        }
        return count;
    }

    public static void main(String[] args) {
        record Scored(String word, int vowels) {}

        List<Scored> table = new ArrayList<>();
        for (String word : "калина борщ яєчня мрія".split(" ")) {
            table.add(new Scored(word, vowels(word)));
        }
        table.sort(Comparator.comparingInt(Scored::vowels).reversed());

        for (Scored row : table) {
            System.out.println(row.vowels() + " " + row.word());
        }
    }
}
```
```output
3 калина
3 яєчня
2 мрія
1 борщ
```

На відміну від локального класу, локальний запис неявно `static`: він не захоплює змінних методу й не тримає посилання на зовнішній об'єкт. Прихованого стану немає й тут.

Так само запис розв'язує давню проблему «як повернути два значення з методу». Замість масиву, де `result[0]` чомусь мінімум, пишіть `record MinMax(int min, int max) {}` і повертайте його.

> [!DEEP]
> Чи означає автоматика, що в байткоді лежать довгі згенеровані `equals`, `hashCode` і `toString`? Ні. Компілятор кладе в кожен із них одну інструкцію `invokedynamic` з посиланням на `java.lang.runtime.ObjectMethods.bootstrap`. Під час першого виклику цей метод дістає список компонентів і будує потрібну реалізацію. Файл класу лишається маленьким, а поліпшення в новій JDK дістаються старим записам без перекомпіляції. Старі версії Android цього механізму не мають, тому компілятор D8 розгортає записи в звичайний код ще на етапі збирання.

## Коли потрібен звичайний клас

Запис нічого не приховує: заголовок одночасно є і станом, і конструктором, і публічним інтерфейсом. Якщо це вам заважає, запис не підходить. Беріть клас, коли:

- об'єкт змінює стан: рахунок у банку, гравець, з'єднання;
- внутрішнє представлення відрізняється від зовнішнього або має лишитися таємницею;
- рівність визначається не всіма полями, наприклад лише `id`;
- потрібне успадкування;
- є похідне значення, яке хочеться обчислити один раз і зберегти в полі.

Добрий тест: чи назвали б ви цей тип словом «дані»? Координати, ціна, відповідь сервера, рядок звіту — запис. «Кошик покупок» із методом `add` — клас.

:::quiz
Маємо `record User(int id, String name, List<String> roles) {}`. Які твердження правильні?
- [x] Два `User` з однаковими `id`, але різними `name` не рівні
- [ ] `roles` не можна змінити, бо поле `final`
- [x] До запису можна додати статичний метод `guest()`
- [ ] Запис не може реалізувати `Comparable`
! Згенерований `equals` враховує *всі* компоненти, тож різні імена роблять записи різними. Поле `roles` не можна переприсвоїти, але сам список змінити можна, якщо він змінний. Статичні методи й інтерфейси дозволені.
:::

:::exercise Температура
Опишіть запис `Temperature` з компонентом `double celsius` так, щоб:

- компактний конструктор відхиляв температури, нижчі за −273.15, винятком `IllegalArgumentException` з повідомленням `холодніше не буває`;
- статична фабрика `fahrenheit(double f)` переводила за формулою `(f - 32) * 5 / 9`;
- метод `warmer(double degrees)` повертав *нову* температуру, вищу на `degrees`;
- метод `isFrost()` повертав `true` для значень, менших за нуль.

Метод `main` уже готовий, його не змінюйте.

@hint У компактному конструкторі немає дужок із параметрами: `Temperature { if (...) throw ...; }`.
@hint Фабрика — це звичайний `static Temperature fahrenheit(double f)`, який повертає `new Temperature(...)`.

```java starter
public class Main {
    record Temperature(double celsius) {
        // TODO: компактний конструктор

        static Temperature fahrenheit(double f) {
            return new Temperature(f);      // TODO
        }

        Temperature warmer(double degrees) {
            return this;                    // TODO
        }

        boolean isFrost() {
            return false;                   // TODO
        }
    }

    public static void main(String[] args) {
        Temperature night = Temperature.fahrenheit(14);
        System.out.println(night + " " + night.isFrost());
        System.out.println(night.warmer(12.5));
        System.out.println(night.equals(new Temperature(-10)));
        try {
            new Temperature(-300);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution
public class Main {
    record Temperature(double celsius) {
        Temperature {
            if (celsius < -273.15) {
                throw new IllegalArgumentException("холодніше не буває");
            }
        }

        static Temperature fahrenheit(double f) {
            return new Temperature((f - 32) * 5 / 9);
        }

        Temperature warmer(double degrees) {
            return new Temperature(celsius + degrees);
        }

        boolean isFrost() {
            return celsius < 0;
        }
    }

    public static void main(String[] args) {
        Temperature night = Temperature.fahrenheit(14);
        System.out.println(night + " " + night.isFrost());
        System.out.println(night.warmer(12.5));
        System.out.println(night.equals(new Temperature(-10)));
        try {
            new Temperature(-300);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
Temperature[celsius=-10.0] true
Temperature[celsius=2.5]
true
холодніше не буває
```
:::

## Підсумок

- Запис — це клас, який чесно каже: я складаюся з цих значень, і крапка. Звідси `final`, незмінні поля та готові `equals`, `hashCode`, `toString`.
- Перевірки й нормалізацію пишіть у компактному конструкторі. Оминути його неможливо.
- Незмінність поверхнева: для колекцій робіть `List.copyOf`, масивів у записах уникайте.
- Записи можуть мати методи, статичні фабрики, інтерфейси, але не мають прихованих полів і нащадків.
- Локальні записи зручні для проміжних даних і для повернення кількох значень.

Записів можна створити скільки завгодно, а інколи потрібне протилежне: тип, у якого *рівно сім* можливих значень і жодного більше. Для цього існує enum, і йому присвячено весь наступний розділ.
