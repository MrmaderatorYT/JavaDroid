# toString, копіювання та clone

О третій ночі у вас падає сервер, і в журналі єдина підказка:

```text
Не вдалося обробити замовлення: Order@5e91993f
```

Яке замовлення? Чиє? На яку суму? Об'єкт знав усе, але не сказав нічого. У цьому уроці ми навчимо об'єкти представлятися, а потім візьмемося за підступніше питання: як отримати *ще один такий самий* об'єкт і чому найочевидніший інструмент для цього, `clone`, краще оминати.

## Що означає ця собачка

Коли об'єкт треба перетворити на текст, Java викликає його метод `toString()`. Це роблять `println`, конкатенація через `+`, `String.format` зі специфікатором `%s`, налагоджувач і бібліотеки журналювання. Реалізація в `Object` виглядає так:

```java
public String toString() {
    return getClass().getName() + "@" + Integer.toHexString(hashCode());
}
```

Отже, після `@` стоїть хеш у шістнадцятковому записі. Це не адреса в пам'яті, хоч так часто кажуть. Перевіримо, підставивши власний `hashCode`:

```java run
public class Main {
    static class Order {
        final int number;
        Order(int number) { this.number = number; }

        @Override
        public int hashCode() { return number; }
    }

    public static void main(String[] args) {
        Order order = new Order(255);
        System.out.println(order);
        System.out.println(new int[0].toString().startsWith("[I@"));
    }
}
```
```output
Main$Order@ff
true
```

255 у шістнадцятковій — це `ff`. А `Main$Order` — справжнє ім'я вкладеного класу: долар відокремлює його від зовнішнього. Другий рядок пояснює, звідки береться загадкове `[I@…` під час друку масиву: `[I` — це внутрішнє ім'я типу `int[]`. Масиви `toString` не перевизначають, тому для них є `Arrays.toString`.

## Хороший toString

Перевизначити метод нескладно. Складніше вирішити, *що* в нього покласти. Корисне правило: `toString` пишуть для програміста, який читатиме журнал або дивитиметься в налагоджувач. Він хоче побачити тип об'єкта і значення, які відрізняють цей об'єкт від інших.

```java run
public class Main {
    static class Order {
        private final int number;
        private final String customer;
        private final long totalKopecks;
        private final String cardNumber;

        Order(int number, String customer, long total, String card) {
            this.number = number;
            this.customer = customer;
            this.totalKopecks = total;
            this.cardNumber = card;
        }

        @Override
        public String toString() {
            String tail = cardNumber.substring(cardNumber.length() - 4);
            return "Order[number=" + number
                    + ", customer=" + customer
                    + ", total=" + totalKopecks / 100 + " грн"
                    + ", card=****" + tail + "]";
        }
    }

    public static void main(String[] args) {
        Order order = new Order(17, "Леся", 45_000, "4000123412349876");
        System.out.println("Не вдалося обробити: " + order);
    }
}
```
```output
Не вдалося обробити: Order[number=17, customer=Леся, total=450 грн, card=****9876]
```

Кілька порад, вистражданих на практиці:

- **Не друкуйте секретів.** Паролі, номери карток, токени потрапляють у журнали саме через `toString`. Журнали читає багато людей, і зберігаються вони роками.
- **Не робіть у ньому роботи.** Жодних запитів у мережу, жодної зміни полів. Налагоджувач викликає `toString` сам, коли ви просто наводите курсор на змінну.
- **Не розбирайте його програмно.** Якщо комусь потрібен номер замовлення, дайте метод `number()`. Інакше формат рядка стане частиною договору, і змінити його ви вже не зможете.
- **Остерігайтеся циклів.** Замовлення друкує клієнта, клієнт друкує свої замовлення, ті знову друкують клієнта… Закінчиться це переповненням стека.

> [!TIP]
> Якщо об'єкт — `null`, то `"" + obj` дасть рядок `null`, а от `obj.toString()` кине `NullPointerException`. Для перетворення можливого `null` на текст є `String.valueOf(obj)` та `Objects.toString(obj, "запасний текст")`.

:::quiz
У класі `Account` є `toString`, який друкує ім'я й залишок. Колега дістає залишок так: бере `account.toString()` і вирізає число після `=`. Що тут найгірше?
- [ ] Метод `toString` працює повільно
- [x] Код залежить від формату, який автор класу вважає вільним змінювати
- [ ] `toString` може повернути застаріле значення поля
- [ ] Викликати `toString` напряму не можна, лише через `println`
! Рядок призначено людям. Щойно автор додасть у вивід валюту чи ще одне поле, чужий розбір зламається, і компілятор про це не попередить. Дані мають діставатися через методи з чітким типом результату.
:::

## Копія, яка не копія

Тепер інша задача. Є розклад змагань, і тренер хоче зробити чернетку: скопіювати його й погратися з часом, не чіпаючи оригіналу. Новачок пише `Schedule draft = original;`. Але це скопіювало лише *посилання*: обидві змінні вказують на той самий об'єкт. Потрібен новий об'єкт із тими самими даними.

```java run
import java.util.Arrays;

public class Main {
    static class Schedule {
        String title;
        int[] hours;

        Schedule(String title, int[] hours) {
            this.title = title;
            this.hours = hours;
        }
    }

    public static void main(String[] args) {
        Schedule original = new Schedule("Фінал", new int[] {9, 12, 15});
        Schedule draft = new Schedule(original.title, original.hours);

        draft.title = "Чернетка";
        draft.hours[0] = 7;

        System.out.println(original.title);
        System.out.println(Arrays.toString(original.hours));
    }
}
```
```output
Фінал
[7, 12, 15]
```

Назва оригіналу вціліла, а години змінилися! Ми отримали **поверхневу копію** (shallow copy): об'єкт новий, але поля скопійовано як є. У полі `hours` лежить посилання на масив, тож скопіювалося посилання, а масив лишився один на двох:

```text
Поверхнева копія             Глибока копія

original     draft           original     draft
┌───────┐  ┌───────┐         ┌───────┐  ┌───────┐
│ title │  │ title │         │ title │  │ title │
│ hours │  │ hours │         │ hours │  │ hours │
└───┬───┘  └───┬───┘         └───┬───┘  └───┬───┘
    │          │                 │          │
    └────┬─────┘                 ▼          ▼
         ▼                   ┌───────┐  ┌───────┐
    ┌─────────┐              │9 12 15│  │7 12 15│
    │ 7 12 15 │              └───────┘  └───────┘
    └─────────┘
```

**Глибока копія** (deep copy) дублює і вкладені об'єкти. Скільки шарів копіювати, залежить від змінності. Рядок `title` дублювати немає сенсу: `String` незмінний, ніхто крізь спільне посилання його не зіпсує. Масив змінний, отже потребує власної копії.

Звідси зручне правило: *глибоко копіюйте змінне, спільно використовуйте незмінне*. Що більше у вашій програмі незмінних класів, то рідше взагалі доводиться думати про копіювання.

## Обіцянка clone

У кожного об'єкта є метод `clone()`, успадкований від `Object`. Звучить як готова відповідь. Спробуймо:

```java run jvm throws
public class Main {
    static class Schedule {
        String title = "Фінал";

        Schedule copy() throws CloneNotSupportedException {
            return (Schedule) super.clone();
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println(new Schedule().copy().title);
    }
}
```
```output
Exception in thread "main" java.lang.CloneNotSupportedException: Main$Schedule
	at java.base/java.lang.Object.clone(Native Method)
	at Main$Schedule.copy(Main.java:6)
	at Main.main(Main.java:11)
```

Компілятор мовчав, а програма впала. (`throws` у заголовку попереджає, що метод може завершитися винятком; про це буде цілий розділ.) Виявляється, клас мусить оголосити `implements Cloneable`. Заглянемо в цей інтерфейс:

```java
public interface Cloneable {
}
```

Він порожній! Методу `clone` у ньому немає. Інтерфейс, який мав би описувати вміння, нічого не описує, зате таємно змінює поведінку захищеного методу в зовсім іншому класі. Так у Java більше ніхто не робить, і це лише початок списку проблем:

1. `Cloneable` не дає методу `clone`, тому, маючи змінну типу `Cloneable`, ви не можете її клонувати.
2. У `Object` метод оголошено `protected` і з перевірюваним винятком. Кожен клас мусить перевизначати його й боротися з `CloneNotSupportedException`, який не може статися.
3. `Object.clone()` створює об'єкт **в обхід конструктора**, просто копіюючи всі поля. Перевірки з конструктора не виконуються.
4. Копія поверхнева. Глибокі шари треба докопіювати вручну, а поле `final` після цього вже не переприсвоїш.
5. Договір тримається на домовленості: усі предки мають викликати `super.clone()`. Один предок напише `new Parent()`, і нащадок отримає об'єкт не того класу.

Для порівняння, ось як виглядає *правильний* `clone` нашого розкладу:

```java run
import java.util.Arrays;

public class Main {
    static class Schedule implements Cloneable {
        String title = "Фінал";
        int[] hours = {9, 12, 15};      // final зробити не можна

        @Override
        public Schedule clone() {
            try {
                Schedule copy = (Schedule) super.clone();
                copy.hours = hours.clone();
                return copy;
            } catch (CloneNotSupportedException e) {
                throw new AssertionError(e);   // неможливо
            }
        }
    }

    public static void main(String[] args) {
        Schedule original = new Schedule();
        Schedule draft = original.clone();
        draft.hours[0] = 7;
        System.out.println(Arrays.toString(original.hours));
        System.out.println(Arrays.toString(draft.hours));
    }
}
```
```output
[9, 12, 15]
[7, 12, 15]
```

Працює, але заради одного масиву довелося знати забагато. Забудете рядок `copy.hours = …` — і матимете тиху поверхневу копію.

> [!NOTE]
> Для масивів `clone()` зроблено по-людськи: він публічний, повертає правильний тип і не кидає винятків. `hours.clone()` — звичайний спосіб скопіювати масив. Але й тут копія поверхнева: `int[][]` після `clone()` матиме новий зовнішній масив зі старими рядками.

:::quiz
Маємо `int[][] a = {{1, 2}, {3, 4}};`, далі `int[][] b = a.clone(); b[0][0] = 9; b[1] = new int[] {5, 6};`. Чому дорівнюють `a[0][0]` і `a[1][0]`?
- [ ] 1 і 3
- [ ] 9 і 5
- [x] 9 і 3
- [ ] 1 і 5
! `clone` створив новий зовнішній масив, але поклав у нього посилання на *ті самі* внутрішні. Запис у `b[0][0]` змінює спільний рядок, тож його видно в `a`. А `b[1] = …` міняє комірку лише в зовнішньому масиві `b`, і `a[1]` досі вказує на старий рядок.
:::

## Конструктор копіювання

Те саме без магії: конструктор, який приймає об'єкт власного класу.

```java run
import java.util.Arrays;

public class Main {
    static final class Schedule {
        private final String title;
        private final int[] hours;

        Schedule(String title, int... hours) {
            if (hours.length == 0) {
                throw new IllegalArgumentException("порожній розклад");
            }
            this.title = title;
            this.hours = hours.clone();
        }

        Schedule(Schedule other) {              // конструктор копіювання
            this(other.title, other.hours);
        }

        void move(int index, int hour) { hours[index] = hour; }

        @Override
        public String toString() {
            return title + " " + Arrays.toString(hours);
        }
    }

    public static void main(String[] args) {
        Schedule original = new Schedule("Фінал", 9, 12, 15);
        Schedule draft = new Schedule(original);
        draft.move(0, 7);
        System.out.println(original);
        System.out.println(draft);
    }
}
```
```output
Фінал [9, 12, 15]
Фінал [7, 12, 15]
```

Усе прозоро: поля лишилися `final`, перевірка в конструкторі працює і для копій, жодних приведень типу й дивних винятків. Замість конструктора можна зробити статичну фабрику `Schedule.copyOf(other)`, це справа смаку.

Стандартна бібліотека йде тим самим шляхом: `new ArrayList<>(інша)`, `new HashMap<>(інша)`, `List.copyOf(інша)`. Ці копії теж поверхневі: список новий, елементи в ньому спільні. (Якщо список уже незмінний, `List.copyOf` може повернути його самого: копіювати незмінне немає потреби.)

Є в конструктора копіювання й обмеження. Він створює об'єкт точно вказаного класу. Якщо змінна має тип `Shape`, а всередині може бути й коло, і квадрат, `new Shape(other)` не допоможе. Тут стане в пригоді поліморфізм: абстрактний метод `Shape copy()`, який кожен підклас реалізує через *свій* конструктор копіювання.

> [!DEEP]
> Навіщо ж тоді `clone` узагалі з'явився? Він існує з Java 1.0, і для масивів справді зручний: віртуальна машина копіює пам'ять цілим блоком. Джошуа Блох, автор значної частини бібліотеки колекцій, присвятив вадам `Cloneable` окрему пораду в книжці «Effective Java» і радить у новому коді ним не користуватися.

## Ще один спадок: finalize

У `Object` є також метод `finalize()`. Задум був такий: збирач сміття викличе його перед знищенням об'єкта, і той встигне закрити файл чи з'єднання. На практиці виявилося, що ніхто не обіцяє, *коли* це станеться і чи станеться взагалі, об'єкти з `finalize` живуть довше, а виняток усередині нього мовчки губиться.

З Java 9 метод позначено застарілим, а з Java 18 (JEP 421) його офіційно призначено на вилучення з платформи. Якщо зустрінете `finalize` у старому коді, знайте: замінює його конструкція `try-with-resources`, з якою ми познайомимося в розділі про винятки, а як запасний захист — клас `java.lang.ref.Cleaner`. У власних класах `finalize` не перевизначайте ніколи.

:::exercise Кімната з меблями
Клас `Room` зберігає назву й масив меблів. Елемент `Item` змінний: у нього можна змінити колір. Додайте до обох класів конструктори копіювання так, щоб копія кімнати була *глибокою*: перефарбовування меблів у копії не повинно зачіпати оригінал. Допишіть також `toString` у `Room`.

Формат: `Room[вітальня: диван/сірий, стіл/білий]`. Меблі розділено комою з пробілом, назва й колір — скісною рискою. Програма має надрукувати спершу оригінал, потім копію з перефарбованим диваном.

@hint Почніть з `Item(Item other)`: скопіюйте обидва рядки, вони незмінні.
@hint У `Room(Room other)` створіть новий масив такої самої довжини й заповніть його в циклі об'єктами `new Item(...)`. Одного `items.clone()` замало.
@hint Для `toString` перетворіть масив на рядок у циклі або згадайте `StringJoiner(", ", "Room[" + name + ": ", "]")`.

```java starter
public class Main {
    static class Item {
        final String name;
        String color;
        Item(String name, String color) {
            this.name = name;
            this.color = color;
        }
        // TODO: конструктор копіювання
    }

    static class Room {
        final String name;
        final Item[] items;
        Room(String name, Item... items) {
            this.name = name;
            this.items = items;
        }

        Room(Room other) {
            this(other.name, other.items);   // TODO: зробити глибоким
        }
        // TODO: toString
    }

    public static void main(String[] args) {
        Room room = new Room("вітальня",
                new Item("диван", "сірий"), new Item("стіл", "білий"));
        Room copy = new Room(room);
        copy.items[0].color = "синій";
        System.out.println(room);
        System.out.println(copy);
    }
}
```
```java solution
import java.util.StringJoiner;

public class Main {
    static class Item {
        final String name;
        String color;
        Item(String name, String color) {
            this.name = name;
            this.color = color;
        }

        Item(Item other) {
            this(other.name, other.color);
        }
    }

    static class Room {
        final String name;
        final Item[] items;
        Room(String name, Item... items) {
            this.name = name;
            this.items = items;
        }

        Room(Room other) {
            this.name = other.name;
            this.items = new Item[other.items.length];
            for (int i = 0; i < items.length; i++) {
                items[i] = new Item(other.items[i]);
            }
        }

        @Override
        public String toString() {
            StringJoiner text = new StringJoiner(", ", "Room[" + name + ": ", "]");
            for (Item item : items) text.add(item.name + "/" + item.color);
            return text.toString();
        }
    }

    public static void main(String[] args) {
        Room room = new Room("вітальня",
                new Item("диван", "сірий"), new Item("стіл", "білий"));
        Room copy = new Room(room);
        copy.items[0].color = "синій";
        System.out.println(room);
        System.out.println(copy);
    }
}
```
```output
Room[вітальня: диван/сірий, стіл/білий]
Room[вітальня: диван/синій, стіл/білий]
```
:::

## Підсумок

- Типовий `toString` друкує ім'я класу й хеш. Перевизначайте його для всього, що може з'явитися в журналі, і не показуйте там секретів.
- `toString` призначений людям; дані програма має брати через методи.
- Поверхнева копія ділить вкладені об'єкти з оригіналом, глибока — ні. Копіювати глибоко потрібно лише змінне.
- `Cloneable` спроєктовано невдало: він оминає конструктор, не дружить з `final` і легко дає поверхневу копію. Виняток — `clone()` для масивів.
- Пишіть конструктор копіювання або статичну фабрику `copyOf`.
- `finalize` застарів, не користуйтеся ним.

Об'єкти вже вміють порівнюватися «так чи ні» й розповідати про себе. Далі навчимо їх відповідати на питання «хто з нас перший?», без якого не відсортувати жодного списку.
