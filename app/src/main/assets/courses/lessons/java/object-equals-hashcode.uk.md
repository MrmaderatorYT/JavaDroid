# equals і hashCode

Ви пишете гру на клітчастому полі й хочете запам'ятати, де лежить скарб. Робите клас `Point`, кладете скарб у словник за координатами, а потім шукаєте його за *такими самими* координатами:

```java run
import java.util.HashMap;
import java.util.Map;

public class Main {
    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }
    }

    public static void main(String[] args) {
        Map<Point, String> treasures = new HashMap<>();
        treasures.put(new Point(3, 5), "скриня");

        System.out.println(treasures.get(new Point(3, 5)));
        System.out.println(new Point(3, 5).equals(new Point(3, 5)));
    }
}
```
```output
null
false
```

`HashMap` — це словник «ключ → значення»; докладно ми розберемо його в розділі про колекції. Скарб нікуди не подівся, просто Java не вважає два об'єкти `Point(3, 5)` однаковими. І формально має рацію: ми ніде не сказали, що для точок означає «однакові». У цьому уроці ми це скажемо, а заразом з'ясуємо, чому сказати треба двічі.

## Дві різні рівності

Оператор `==` для посилань відповідає на запитання «це *той самий* об'єкт?». Він порівнює самі посилання, а не вміст. Метод `equals` задуманий для іншого запитання: «чи *рівнозначні* ці об'єкти?». Дві купюри по 100 гривень рівнозначні, хоча це різні папірці.

Але `equals` не вміє читати думки. Клас `Point` успадкував його від `Object`, а там реалізація найобережніша з можливих:

```java
public boolean equals(Object obj) {
    return this == obj;
}
```

Поки клас не скаже іншого, кожен об'єкт дорівнює лише самому собі. Для багатьох класів це правильна відповідь: два потоки або два вікна не «однакові», навіть якщо всі поля збіглися. А для точки, грошової суми чи дати потрібна рівність за значенням.

## Перша спроба і тиха пастка

Здається, усе просто:

```java run
import java.util.HashSet;
import java.util.Set;

public class Main {
    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }

        public boolean equals(Point other) {
            return x == other.x && y == other.y;
        }
    }

    public static void main(String[] args) {
        Point a = new Point(3, 5);
        Point b = new Point(3, 5);
        Object c = b;

        System.out.println(a.equals(b));
        System.out.println(a.equals(c));

        Set<Point> visited = new HashSet<>();
        visited.add(a);
        System.out.println(visited.contains(b));
    }
}
```
```output
true
false
false
```

`b` і `c` вказують на той самий об'єкт, а відповіді різні! Річ у типі параметра. Ми написали `equals(Point)`, а в `Object` оголошено `equals(Object)`. Це не перевизначення, а **перевантаження**: у класі тепер два методи з однаковою назвою. Який із них викликати, компілятор вирішує за типом змінної, і для `Object c` обирає старий. Колекції теж завжди викликають `equals(Object)`, тож нашого методу вони просто не бачать.

> [!TIP]
> Завжди пишіть `@Override` над `equals`. Із цією анотацією компілятор одразу відмовився б приймати `equals(Point)`, бо такого методу в `Object` немає.

## П'ять обіцянок equals

Перш ніж писати правильний варіант, прочитаймо договір. Документація `Object.equals` вимагає, щоб для ненульових посилань рівність була:

- **рефлексивною**: `x.equals(x)` — завжди `true`;
- **симетричною**: якщо `x.equals(y)`, то й `y.equals(x)`;
- **транзитивною**: якщо `x` дорівнює `y`, а `y` дорівнює `z`, то `x` дорівнює `z`;
- **послідовною**: поки об'єкти не змінюються, відповідь та сама;
- **безпечною щодо null**: `x.equals(null)` — це `false`, а не виняток.

Нічого екзотичного, так поводиться будь-яка розумна рівність. Важливо, що на ці властивості *спирається чужий код*. `HashMap`, `HashSet`, `ArrayList.contains` написані з припущенням, що договір виконано. Порушите його — вони не повідомлять про помилку, а мовчки почнуть брехати.

Ось канонічна форма, яка дотримується всіх п'яти пунктів:

```java
@Override
public boolean equals(Object obj) {
    if (this == obj) return true;               // швидкий шлях
    if (!(obj instanceof Point)) return false;  // чужий тип або null
    Point other = (Point) obj;
    return x == other.x && y == other.y;
}
```

Окремої перевірки на `null` немає навмисно: `null instanceof Point` завжди дає `false`. А поля порівнюйте залежно від їхнього типу:

| Тип поля | Як порівнювати |
|---|---|
| `int`, `long`, `char`, `boolean`, enum | `==` |
| `double`, `float` | `Double.compare(a, b) == 0` |
| посилання, яке не буває `null` | `a.equals(b)` |
| посилання, яке буває `null` | `Objects.equals(a, b)` |
| масив | `Arrays.equals(a, b)` |

Для `double` звичайне `==` не годиться через `NaN`: він не дорівнює сам собі, і точка з такою координатою порушила б рефлексивність. `Double.compare` вважає `NaN` рівним `NaN`, зате розрізняє `0.0` і `-0.0`. Так само поводиться `Double.hashCode`, тож обидва методи залишаються узгодженими.

## Ключ, що зник

Додамо правильний `equals` і повернімося до скарбу.

```java run
import java.util.HashMap;
import java.util.Map;

public class Main {
    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Point)) return false;
            Point other = (Point) obj;
            return x == other.x && y == other.y;
        }
    }

    public static void main(String[] args) {
        Map<Point, String> treasures = new HashMap<>();
        treasures.put(new Point(3, 5), "скриня");

        System.out.println(new Point(3, 5).equals(new Point(3, 5)));
        System.out.println(treasures.get(new Point(3, 5)));
    }
}
```
```output
true
null
```

Точки вже рівні, а скарбу досі немає. Щоб зрозуміти чому, зазирнімо всередину `HashMap`. Якби словник порівнював шуканий ключ з усіма по черзі, пошук серед мільйона записів вимагав би мільйона порівнянь. Натомість він питає в ключа число, `hashCode()`, і за ним обчислює номер **кошика** (bucket). Запис шукають лише в цьому кошику:

```text
put(Point(3,5))            get(інший Point(3,5))
hashCode = 837382728       hashCode = 876036180
             │                 │
             ▼                 ▼
┌────────┬────────┬────────┬────────┬─ ─ ─
│ кошик  │ кошик  │ кошик  │ кошик  │
│   0    │   1    │   2    │   3    │  … 15
│        │ скриня │        │ пусто  │
└────────┴────────┴────────┴────────┴─ ─ ─
             ▲                 ▲
       поклали сюди       шукаємо тут
```

Метод `hashCode`, успадкований від `Object`, теж працює за принципом «кожен об'єкт унікальний»: дві окремі точки майже напевно отримають різні числа. Словник зазирнув не в той кошик, побачив порожнечу й чесно повернув `null`. До нашого `equals` справа навіть не дійшла. Не врятував би й випадковий збіг кошиків: `HashMap` зберігає хеш поруч із ключем і викликає `equals`, лише якщо хеші однакові.

Звідси друга половина договору:

- якщо `a.equals(b)`, то `a.hashCode() == b.hashCode()` — **обов'язково**;
- якщо об'єкти не рівні, хеші *можуть* збігтися. Це називають **колізією**; вона не помилка, лише сповільнює пошук;
- поки об'єкт не змінюється, його хеш не змінюється.

Правило просте: перевизначили `equals` — перевизначте й `hashCode`, за тими самими полями.

> [!DEEP]
> Поширена думка, що типовий `hashCode` — це адреса об'єкта в пам'яті. У HotSpot це давно не так: збирач сміття переносить об'єкти, і адреса змінюється, а хеш мусить лишатися сталим. Тому віртуальна машина під час першого виклику генерує псевдовипадкове число й записує його в заголовок об'єкта.

:::quiz
У класі перевизначено `hashCode`, але не `equals`. Два об'єкти з однаковими полями додають у `HashSet`. Скільки елементів у ньому буде?
- [ ] Один: хеші однакові, отже це дублікат
- [x] Два: хеші збіглися, але успадкований `equals` каже, що об'єкти різні
- [ ] Програма не скомпілюється
- [ ] Заздалегідь невідомо, залежить від випадкових хешів
! Хеш лише приводить у потрібний кошик. Остаточне рішення «той самий ключ чи ні» приймає `equals`, а він тут порівнює посилання. Однаковий хеш у різних об'єктів — звичайна колізія, тож зберігаються обидва.
:::

## Як порахувати хеш

Найкоротший коректний `hashCode` — `return 1;`. Договору він не порушує! Але всі ключі потраплять в один кошик, і словник перетвориться на повільний список. Хороший хеш *розкидає* різні об'єкти по різних числах.

Чи годиться сума полів `x + y`? Точки (1, 4), (4, 1), (2, 3) і (3, 2) отримають однакове число 5. Щоб порядок полів мав значення, проміжний результат перед кожним додаванням множать на 31:

```java run
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public class Main {
    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Point)) return false;
            Point other = (Point) obj;
            return x == other.x && y == other.y;
        }

        @Override
        public int hashCode() {
            return 31 * x + y;
        }
    }

    public static void main(String[] args) {
        System.out.println(new Point(1, 4).hashCode());
        System.out.println(new Point(4, 1).hashCode());
        System.out.println(Objects.hash(1, 4));

        Map<Point, String> treasures = new HashMap<>();
        treasures.put(new Point(3, 5), "скриня");
        System.out.println(treasures.get(new Point(3, 5)));
    }
}
```
```output
35
125
996
скриня
```

Скарб знайдено. `Objects.hash(...)` робить те саме множення на 31, але починає з одиниці: `31 * (31 * 1 + 1) + 4 = 996`. Він приймає будь-яку кількість полів і не боїться `null`, тому в повсякденному коді зазвичай пишуть саме `return Objects.hash(x, y);`. Ціна зручності — тимчасовий масив і пакування чисел в об'єкти. Для класу, який хешують мільйони разів, краще порахувати вручну.

### Чому саме 31

Магії тут немає, є кілька практичних міркувань. Число має бути **непарним**: множення на парне зсуває біти ліворуч, старші біти випадають за межі `int`, і частина інформації губиться назавжди. Число має бути **невеликим**, але не надто. Нарешті, `31 * h` процесор може порахувати як `(h << 5) - h`, без множення. Те, що 31 просте, радше традиція. Так рахує й `String`: хеш `"Hi"` — це `31 * 'H' + 'i'`, і ця формула записана в документації.

Ідеальним 31 не є. Для рядків легко знайти колізію:

```java run
System.out.println("Aa".hashCode() + " " + "BB".hashCode());
System.out.println("AaAa".hashCode() == "BBBB".hashCode());
System.out.println("Aa".equals("BB"));
```
```output
2112 2112
true
false
```

Тому ніколи не робіть висновку «хеші однакові, отже об'єкти рівні». Навпаки можна: різні хеші гарантують, що об'єкти не рівні.

## Ключ, який змінився

Точка в наших прикладах незмінна, і це не випадково. Подивімося, що станеться, якщо прибрати `final`:

```java run
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public class Main {
    static final class Tag {
        String name;
        Tag(String name) { this.name = name; }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof Tag && name.equals(((Tag) obj).name);
        }

        @Override
        public int hashCode() { return Objects.hash(name); }

        @Override
        public String toString() { return name; }
    }

    public static void main(String[] args) {
        Set<Tag> tags = new HashSet<>();
        Tag tag = new Tag("кіт");
        tags.add(tag);
        tag.name = "пес";

        System.out.println(tags);
        System.out.println(tags.contains(tag));
        System.out.println(tags.contains(new Tag("кіт")));
        System.out.println(tags.remove(tag));
        System.out.println(tags.size());
    }
}
```
```output
[пес]
false
false
false
1
```

Елемент-привид: його видно під час обходу, але не можна ні знайти, ні вилучити. Він лежить у кошику для «кота», а питають уже кошик для «пса». Шукати «кота» теж марно: кошик правильний, та `equals` не збігається.

> [!WARNING]
> Поля, з яких рахується `hashCode`, не повинні змінюватися, поки об'єкт служить ключем `HashMap` або елементом `HashSet`. Найпростіше досягти цього, зробивши їх `final`.

:::quiz
Клас `User` має поля `id` (незмінне) і `lastLogin` (змінюється щодня). Рівність визначено лише за `id`. Який `hashCode` порушить договір?
- [ ] `return Integer.hashCode(id);`
- [ ] `return 42;`
- [x] `return Objects.hash(id, lastLogin);`
- [ ] `return id % 1000;`
! Два об'єкти з однаковим `id` рівні, але якщо `lastLogin` у них різний, хеші розійдуться. У хеш можна брати *менше* полів, ніж в `equals`, але ніколи не більше. Стала 42 і остача від ділення дають багато колізій, проте договору не порушують.
:::

## equals та успадкування

Найпідступніша частина теми. Нехай від `Point` успадковується `ColorPoint` із кольором, і кожен клас порівнює «свої» поля через `instanceof`:

```java run
public class Main {
    static class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof Point)) return false;
            Point other = (Point) obj;
            return x == other.x && y == other.y;
        }

        @Override
        public int hashCode() { return 31 * x + y; }
    }

    static class ColorPoint extends Point {
        final String color;
        ColorPoint(int x, int y, String color) {
            super(x, y);
            this.color = color;
        }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof ColorPoint)) return false;
            return super.equals(obj)
                    && color.equals(((ColorPoint) obj).color);
        }
    }

    public static void main(String[] args) {
        Point plain = new Point(1, 2);
        Point red = new ColorPoint(1, 2, "червоний");

        System.out.println(plain.equals(red));
        System.out.println(red.equals(plain));
    }
}
```
```output
true
false
```

Симетрії немає: точка вважає червону точку рівною собі, а та не погоджується. Результат `list.contains(...)` тепер залежить від того, хто в кого запитує.

Спробуємо залатати: нехай `ColorPoint` у розмові зі звичайною точкою забуває про колір. Симетрія повернеться, зате зламається транзитивність. Червона (1, 2) дорівнює звичайній (1, 2), звичайна дорівнює синій, але червона синій не дорівнює.

Інший шлях — порівнювати не через `instanceof`, а через точний клас:

```java
if (obj == null || getClass() != obj.getClass()) return false;
```

Тоді `Point` ніколи не дорівнює `ColorPoint`, і всі п'ять обіцянок виконано. Але є побічний ефект: *жоден* підклас більше не дорівнює базовому, навіть якщо він не додав полів, а лише змінив, скажімо, `toString`. Об'єкт підкласу вже не може повністю замінити об'єкт базового класу, хоча саме заради цього успадкування існує.

Це глухий кут, а не наша недбалість: неможливо розширити клас новим полем, яке впливає на рівність, і зберегти водночас договір `equals` та взаємозамінність. Практичні висновки такі:

- Найкраще зробити клас-значення `final`. Тоді підкласів немає, і `instanceof` бездоганний.
- Замість `extends Point` тримайте точку *всередині*: `ColorPoint` із полями `Point point` і `String color`. Це композиція, про яку йшлося в попередньому розділі.
- Якщо підкласи неминучі й мають власні значущі поля, беріть `getClass()`.

> [!NOTE]
> У стандартній бібліотеці є своя жертва цієї проблеми. `java.sql.Timestamp` успадковується від `java.util.Date` і додає наносекунди, тож `date.equals(timestamp)` може бути `true`, а `timestamp.equals(date)` — `false`. Документація просто застерігає не змішувати їх.

:::exercise Електронна адреса як ключ
Для нашого сервісу адреси `Olha@Mail.ua` і `olha@mail.ua` — одна й та сама людина. Зараз програма друкує `2` і `false`. Перевизначте в класі `Email` методи `equals` та `hashCode` так, щоб регістр літер не мав значення, але саме поле `address` не змінюйте: користувач хоче бачити адресу такою, як увів.

Після виправлення програма має надрукувати `1`, `true` і `Olha@Mail.ua`.

@hint Для порівняння є `equalsIgnoreCase`. А от чи можна для хешу взяти `address.hashCode()`?
@hint Рівні об'єкти мусять мати рівні хеші, тож хеш рахуйте з адреси, зведеної до нижнього регістру: `address.toLowerCase(Locale.ROOT)`.
@hint Щоб обидва методи гарантовано не розійшлися, зведіть адресу до нижнього регістру в одному допоміжному методі й користуйтеся ним в обох.

```java starter
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class Main {
    static final class Email {
        final String address;
        Email(String address) { this.address = address; }

        // TODO: equals і hashCode
    }

    public static void main(String[] args) {
        Set<Email> subscribers = new HashSet<>();
        Email first = new Email("Olha@Mail.ua");
        subscribers.add(first);
        subscribers.add(new Email("olha@mail.ua"));

        System.out.println(subscribers.size());
        System.out.println(subscribers.contains(new Email("OLHA@MAIL.UA")));
        System.out.println(first.address);
    }
}
```
```java solution
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class Main {
    static final class Email {
        final String address;
        Email(String address) { this.address = address; }

        private String key() {
            return address.toLowerCase(Locale.ROOT);
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Email)) return false;
            return key().equals(((Email) obj).key());
        }

        @Override
        public int hashCode() { return key().hashCode(); }
    }

    public static void main(String[] args) {
        Set<Email> subscribers = new HashSet<>();
        Email first = new Email("Olha@Mail.ua");
        subscribers.add(first);
        subscribers.add(new Email("olha@mail.ua"));

        System.out.println(subscribers.size());
        System.out.println(subscribers.contains(new Email("OLHA@MAIL.UA")));
        System.out.println(first.address);
    }
}
```
```output
1
true
Olha@Mail.ua
```
:::

## Підсумок

- `==` порівнює посилання; `equals` порівнює значення, але тільки якщо клас його перевизначив. Параметр — завжди `Object`, анотація `@Override` — обов'язкова звичка.
- `equals` обіцяє рефлексивність, симетрію, транзитивність, послідовність і `false` для `null`.
- Рівні об'єкти повинні мати рівні хеші. Без `hashCode` колекції на хешах гублять ключі.
- Однакові хеші не доводять рівності: колізії законні.
- Поля, що беруть участь у хеші, мають бути незмінними, поки об'єкт лежить у `HashMap` чи `HashSet`.
- Рівність за значенням погано дружить з успадкуванням: робіть такі класи `final`.

Ми навчили об'єкти впізнавати одне одного. Наступний урок — про те, як вони описують себе словами і як їх правильно копіювати.
