# EnumSet, EnumMap і будова enum зсередини

Файл на диску можна читати, записувати й виконувати. У розділі про побітові операції ми пакували такі дозволи в біти: `READ | WRITE`, перевірка `flags & READ`. Швидко, компактно, але це знову `int`, у який можна записати що завгодно. Enum дає безпеку типів, проте одна змінна тримає лише *одну* константу. Невже доведеться обирати між безпекою і швидкістю?

Не доведеться. У цьому уроці ми розберемо enum до гвинтиків, і рішення з'явиться само.

## Що насправді пише компілятор

Візьмемо найпростіший перелік:

```java
enum Size { SMALL, LARGE }
```

Віртуальна машина не має поняття «enum» у вигляді якогось особливого шматка пам'яті. Для неї це клас. Якщо розібрати скомпільований файл командою `javap -p -c Size`, побачимо приблизно таке, коли перекласти назад на Java:

```java
final class Size extends Enum<Size> {
    public static final Size SMALL = new Size("SMALL", 0);
    public static final Size LARGE = new Size("LARGE", 1);

    private static final Size[] $VALUES = {SMALL, LARGE};

    private Size(String name, int ordinal) {
        super(name, ordinal);
    }

    public static Size[] values() {
        return $VALUES.clone();
    }

    public static Size valueOf(String name) {
        return Enum.valueOf(Size.class, name);
    }
}
```

Це псевдокод: написати `extends Enum` власноруч компілятор не дозволить. Зате тепер зрозуміло все, що ми раніше приймали на віру:

- **Чому `==` надійне.** Константи — статичні поля, об'єкти створено рівно по одному.
- **Чому конструктор не бачить статичних полів.** Константи стоять у списку статичних полів першими.
- **Чому не можна успадковуватися.** Місце предка зайнято класом `Enum`.
- **Звідки `name` і `ordinal`.** Компілятор непомітно додає ці два параметри до кожного конструктора й передає в `Enum`.

### values() щоразу робить копію

Помітили `clone()` у `values()`? Масив в Java завжди змінний. Якби метод віддавав оригінал, будь-хто міг би переставити константи для всієї програми.

```java run
enum Size { SMALL, MEDIUM, LARGE }

Size[] mine = Size.values();
mine[0] = Size.LARGE;
System.out.println(Arrays.toString(mine));
System.out.println(Arrays.toString(Size.values()));
System.out.println(Size.values() == Size.values());
```
```output
[LARGE, MEDIUM, LARGE]
[SMALL, MEDIUM, LARGE]
false
```

Це знайома нам захисна копія. Ціна невелика, але якщо ви викликаєте `values()` у гарячому циклі мільйони разів, сміття назбирається. Тоді збережіть масив один раз: `private static final Size[] ALL = values();` — і нікому його не віддавайте.

:::quiz
У грі на кожному кадрі для тисячі клітинок виконується `Terrain.values()[index]`. Що станеться, якщо замінити це на збережений у статичному полі масив?
- [ ] Нічого: компілятор і так обчислює `values()` один раз
- [x] Зникне створення тисячі копій масиву на кадр
- [ ] Константи створюватимуться рідше
- [ ] Програма зламається, бо збережений масив застаріє
! Кожен виклик `values()` копіює масив. Самі константи при цьому не створюються, вони одні на всю програму, тож і застаріти масиву ніяк: список констант незмінний, доки процес живий.
:::

## Множина в одному числі

Кожна константа має порядковий номер: 0, 1, 2… Маленькі послідовні числа — це ж готові номери бітів! Множину констант можна зберегти в одному `long`: якщо константа є в множині, її біт дорівнює 1.

```text
enum Permission { READ, WRITE, EXECUTE, SHARE }
ordinal:            0     1       2       3

біт      63  …   3   2   1   0
       ┌────┬───┬───┬───┬───┬───┐
long   │ 0  │ … │ 0 │ 1 │ 0 │ 1 │  = {READ, EXECUTE}
       └────┴───┴───┴───┴───┴───┘
                 S   E   W   R
```

Саме так улаштовано `EnumSet`. Зовні це звичайна множина з методами `add`, `contains`, `remove`, усередині — ті самі прапорці, тільки сховані за типом. Об'єднання множин — це одна операція `|`, перетин — `&`, розмір — `Long.bitCount`.

```java run
import java.util.EnumSet;
import java.util.Set;

public class Main {
    enum Permission { READ, WRITE, EXECUTE, SHARE }

    static String open(Set<Permission> granted) {
        if (!granted.contains(Permission.READ)) return "доступ заборонено";
        return granted.contains(Permission.WRITE)
                ? "відкрито для редагування" : "лише перегляд";
    }

    public static void main(String[] args) {
        Set<Permission> guest = EnumSet.of(Permission.READ);
        Set<Permission> author = EnumSet.allOf(Permission.class);
        Set<Permission> nobody = EnumSet.noneOf(Permission.class);

        System.out.println(open(guest));
        System.out.println(open(author));
        System.out.println(open(nobody));

        author.remove(Permission.EXECUTE);
        author.removeAll(guest);
        System.out.println(author);
        System.out.println(EnumSet.range(Permission.WRITE, Permission.SHARE));
        System.out.println(EnumSet.complementOf(EnumSet.of(Permission.READ)));
    }
}
```
```output
лише перегляд
відкрито для редагування
доступ заборонено
[WRITE, SHARE]
[WRITE, EXECUTE, SHARE]
[WRITE, EXECUTE, SHARE]
```

Створити `EnumSet` через `new` не можна, лише через фабрики: `of`, `noneOf`, `allOf`, `range`, `copyOf`, `complementOf`. Порожній множині треба передати `Permission.class`, інакше вона не знатиме, про який перелік ідеться і скільки в ньому констант.

Ще одна приємність: елементи завжди обходяться в порядку оголошення. З `HashSet` було б інакше, і ось чому. `hashCode` в enum не перевизначено, він лишився від `Object`, тобто випадковий для кожного запуску. Тому `HashSet<Permission>` може друкувати константи щоразу в іншому порядку. Автоматичний тест, який порівнює такий вивід із зразком, то проходить, то падає.

> [!DEEP]
> А якщо констант більше ніж 64? Фабрики `EnumSet` повертають один із двох прихованих класів: `RegularEnumSet` з одним полем `long` або `JumboEnumSet` з масивом `long[]`. Вам про це знати не обов'язково: статична фабрика тим і зручна, що сама обирає реалізацію. Саме тому тут не конструктор.

## Словник без хешування

Якщо номер константи — готовий індекс, то й словник із ключами-enum можна зробити простим масивом. Це `EnumMap`:

```text
EnumMap<Size, Integer>

ordinal:      0        1        2
          ┌────────┬────────┬────────┐
Object[]  │   45   │ (нема) │   75   │
          └────────┴────────┴────────┘
             SMALL   MEDIUM    LARGE

get(LARGE)  →  масив[2]
```

Жодного хешу, кошиків чи колізій: взяли `ordinal`, прочитали комірку. Обчислювати нічого не треба, зайвих об'єктів для записів не створюється, а порядок обходу знову передбачуваний.

```java run
import java.util.EnumMap;
import java.util.Map;

public class Main {
    enum Size { SMALL, MEDIUM, LARGE }

    public static void main(String[] args) {
        Size[] orders = {
            Size.LARGE, Size.SMALL, Size.LARGE, Size.LARGE, Size.SMALL
        };

        Map<Size, Integer> sold = new EnumMap<>(Size.class);
        for (Size size : orders) {
            sold.put(size, sold.getOrDefault(size, 0) + 1);
        }

        System.out.println(sold);
        System.out.println(sold.containsKey(Size.MEDIUM));
        for (Size size : Size.values()) {
            int count = sold.getOrDefault(size, 0);
            System.out.println("#".repeat(count) + " " + size);
        }
    }
}
```
```output
{SMALL=2, LARGE=3}
false
## SMALL
 MEDIUM
### LARGE
```

Порівняймо з універсальними колекціями:

| | `HashMap` / `HashSet` | `EnumMap` / `EnumSet` |
|---|---|---|
| Ключі | будь-які | константи одного enum |
| Ключ `null` | дозволено | `NullPointerException` на `put` чи `add` |
| Порядок обходу | не визначений | порядок оголошення |
| Пошук | хеш, кошик, порівняння | індекс або біт |
| Пам'ять | об'єкт на кожен запис | один масив або один `long` |

Для кількох ключів різницю в часі ви не відчуєте. Але ці колекції ще й точніше виражають намір і друкуються в розумному порядку, тож правило просте: *якщо ключі — enum, беріть enum-колекцію*.

> [!TIP]
> Змінну оголошуйте типом інтерфейсу: `Map<Size, Integer> sold = new EnumMap<>(Size.class)`. Це та сама залежність від абстракцій, про яку йшлося в розділі про інтерфейси: решті коду байдуже, що всередині.

І не робіть масив, індексований через `ordinal()`, власноруч: `int[] sold = new int[3]; sold[size.ordinal()]++`. Компілятор не помітить, якщо ви візьмете `ordinal` від чужого enum, а після додавання четвертої константи отримаєте вихід за межі масиву. `EnumMap` робить те саме, але безпечно.

:::quiz
Потрібно зберігати для кожного дня тижня список справ. Який варіант найкращий?
- [ ] `String[][] tasks`, перший індекс — `day.ordinal()`
- [ ] `Map<String, List<String>>` з ключем `day.name()`
- [ ] `HashMap<Day, List<String>>`
- [x] `EnumMap<Day, List<String>>`
! Усі варіанти працюватимуть, але масив не перевіряє типу індексу, рядкові ключі пропускають одруківки, а `HashMap` обходить дні в непередбачуваному порядку. `EnumMap` поєднує швидкість масиву з безпекою типів і порядком від понеділка до неділі.
:::

## Єдиний екземпляр, який не підробити

Інколи об'єкт має існувати в одному екземплярі: журнал програми, реєстр налаштувань. Такий клас називають **одинаком** (singleton). Класичний рецепт: приватний конструктор і статичне поле. Здається, другого екземпляра не створити. Проте є рефлексія — механізм, що дозволяє програмі працювати з власними класами як із даними. Про неї буде окремий розділ, а тут подивімося, як вона відчиняє приватні двері:

```java run jvm
import java.lang.reflect.Constructor;

public class Main {
    static final class ClassicLog {
        static final ClassicLog INSTANCE = new ClassicLog();
        private ClassicLog() {}
    }

    enum EnumLog {
        INSTANCE;

        private int lines;

        void write(String text) {
            lines++;
            System.out.println(lines + ": " + text);
        }
    }

    public static void main(String[] args) throws Exception {
        Constructor<?> door = ClassicLog.class.getDeclaredConstructors()[0];
        door.setAccessible(true);
        Object second = door.newInstance();
        System.out.println(second == ClassicLog.INSTANCE);

        Constructor<?> wall = EnumLog.class.getDeclaredConstructors()[0];
        wall.setAccessible(true);
        try {
            wall.newInstance("SECOND", 1);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }

        EnumLog.INSTANCE.write("одинак живий");
        EnumLog.INSTANCE.write("і досі один");
    }
}
```
```output
false
Cannot reflectively create enum objects
1: одинак живий
2: і досі один
```

Класичного одинака розмножили трьома рядками. З enum не вийшло: заборону записано в саму реалізацію `newInstance`. Так само захищено інші обхідні шляхи:

- **Серіалізація** (перетворення об'єкта на байти й назад) зазвичай створює новий об'єкт. Для enum записується лише ім'я константи, а під час читання шукається вже наявна.
- **Клонування** неможливе: `clone()` в `Enum` фінальний і завжди кидає виняток.

Джошуа Блох в «Effective Java» називає enum з однією константою найкращим способом зробити одинака. Щоправда, питання «чи потрібен вам одинак узагалі» варто ставити раніше. Це глобальний змінний стан, і всі застереження з уроку про `static` залишаються в силі.

> [!NOTE]
> Насамкінець — як працює всередині `switch` за enum. Компілятор готує маленький масив, що перетворює `ordinal()` на номер гілки, і виконує перехід за таблицею. Масив заповнюється під час першого виконання за *іменами* констант, тож перестановка констант в окремо перекомпільованому enum не ламає старих `switch`.

:::exercise EnumSet власноруч
Напишіть множину кольорів `ColorSet` на одному полі `long bits`. Потрібні методи:

- `add(Color c)` — вмикає біт з номером `c.ordinal()`;
- `remove(Color c)` — вимикає його;
- `contains(Color c)`;
- `size()` — кількість елементів;
- `union(ColorSet other)` — *нова* множина з елементами обох.

Метод `toString` уже готовий і спирається на ваш `contains`.

@hint Маска для константи — `1L << c.ordinal()`. Літера `L` важлива: зсув `int` не дістане до старших бітів.
@hint Увімкнути: `bits |= mask`. Вимкнути: `bits &= ~mask`. Перевірити: `(bits & mask) != 0`.
@hint Розмір дає `Long.bitCount(bits)`, а об'єднання — `|` двох чисел.

```java starter
public class Main {
    enum Color { RED, ORANGE, YELLOW, GREEN, BLUE }

    static final class ColorSet {
        private long bits;

        void add(Color c) { }                           // TODO
        void remove(Color c) { }                        // TODO
        boolean contains(Color c) { return false; }     // TODO
        int size() { return 0; }                        // TODO

        ColorSet union(ColorSet other) {
            return new ColorSet();                      // TODO
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder("{");
            for (Color c : Color.values()) {
                if (!contains(c)) continue;
                if (text.length() > 1) text.append(", ");
                text.append(c);
            }
            return text.append("}").toString();
        }
    }

    public static void main(String[] args) {
        ColorSet warm = new ColorSet();
        warm.add(Color.YELLOW);
        warm.add(Color.RED);
        warm.add(Color.RED);
        ColorSet flag = new ColorSet();
        flag.add(Color.BLUE);
        flag.add(Color.YELLOW);

        System.out.println(warm + " " + warm.size());
        System.out.println(warm.union(flag));
        warm.remove(Color.RED);
        warm.remove(Color.GREEN);
        System.out.println(warm + " " + warm.contains(Color.RED));
    }
}
```
```java solution
public class Main {
    enum Color { RED, ORANGE, YELLOW, GREEN, BLUE }

    static final class ColorSet {
        private long bits;

        private static long mask(Color c) { return 1L << c.ordinal(); }

        void add(Color c) { bits |= mask(c); }
        void remove(Color c) { bits &= ~mask(c); }
        boolean contains(Color c) { return (bits & mask(c)) != 0; }
        int size() { return Long.bitCount(bits); }

        ColorSet union(ColorSet other) {
            ColorSet result = new ColorSet();
            result.bits = bits | other.bits;
            return result;
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder("{");
            for (Color c : Color.values()) {
                if (!contains(c)) continue;
                if (text.length() > 1) text.append(", ");
                text.append(c);
            }
            return text.append("}").toString();
        }
    }

    public static void main(String[] args) {
        ColorSet warm = new ColorSet();
        warm.add(Color.YELLOW);
        warm.add(Color.RED);
        warm.add(Color.RED);
        ColorSet flag = new ColorSet();
        flag.add(Color.BLUE);
        flag.add(Color.YELLOW);

        System.out.println(warm + " " + warm.size());
        System.out.println(warm.union(flag));
        warm.remove(Color.RED);
        warm.remove(Color.GREEN);
        System.out.println(warm + " " + warm.contains(Color.RED));
    }
}
```
```output
{RED, YELLOW} 2
{RED, YELLOW, BLUE}
{YELLOW} false
```
:::

## Підсумок

- Enum — клас, що успадковується від `java.lang.Enum`; константи — його статичні поля, створені по одному разу.
- `values()` повертає копію масиву. У гарячому коді збережіть її раз.
- `EnumSet` — безпечні прапорці: множина до 64 констант уміщується в один `long`.
- `EnumMap` — масив, індексований порядковим номером. Обидві колекції обходять елементи в порядку оголошення.
- Enum з однією константою — одинак, якого не зламати ні рефлексією, ні серіалізацією.

Усі деталі на столі: константи з даними, поведінкою і власними колекціями. Складімо з них справжній механізм — автомат, що веде замовлення від кошика до дверей клієнта.
