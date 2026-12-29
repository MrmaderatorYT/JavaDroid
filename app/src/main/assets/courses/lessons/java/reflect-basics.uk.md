# Рефлексія

Ви передаєте бібліотеці свій об'єкт `User`, а вона повертає `{"name":"Оля","age":30}`. Автор бібліотеки ніколи не бачив вашого класу. Він скомпілював свій код за три роки до того, як ви написали перший рядок. Звідки ж бібліотека знає, що там є поле `name`?

Спробуймо зробити таке самі. Без нових знань вийде хіба що це:

```java
static String describe(Object o) {
    if (o instanceof User u) return "name=" + u.name + ", age=" + u.age;
    if (o instanceof Book b) return "title=" + b.title;
    // …і так для кожного класу у Всесвіті
    return o.toString();
}
```

Нам бракує можливості запитати в самого об'єкта: «Які ти маєш поля?». І така можливість є. Усе, що компілятор знав про клас, лежить у файлі `.class`, а JVM тримає це в пам'яті й охоче показує. Програма може роздивлятися саму себе. Звідси й назва — **рефлексія** (reflection), відображення.

## Клас як об'єкт

Кожному завантаженому типу відповідає один об'єкт класу `Class`. Дістати його можна трьома способами:

```java run
import java.util.ArrayList;

public class Main {
    public static void main(String[] args) throws Exception {
        Class<?> a = ArrayList.class;                    // тип відомий
        Class<?> b = new ArrayList<String>().getClass(); // є об'єкт
        Class<?> c = Class.forName("java.util.ArrayList"); // є ім'я
        System.out.println(a == b && b == c);

        System.out.println(a.getSimpleName());
        System.out.println(a.getSuperclass().getName());
        System.out.println(a.isInterface() + " " + a.isArray());
        System.out.println(int.class + ", " + int[].class.getName());
    }
}
```
```output
true
ArrayList
java.util.AbstractList
false false
int, [I
```

Третій спосіб найцікавіший: ім'я класу — це звичайний рядок. Він може прийти з файла налаштувань, і програма створить об'єкт класу, про який під час компіляції не знала нічого.

## Поля: універсальний describe

Тепер задача з початку уроку розв'язується в кілька рядків. Метод `getDeclaredFields()` повертає поля, оголошені в класі, а `field.get(object)` читає значення поля з конкретного об'єкта:

```java run
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Comparator;
import java.util.StringJoiner;

public class Main {
    static String describe(Object o) throws IllegalAccessException {
        Class<?> type = o.getClass();
        Field[] fields = type.getDeclaredFields();
        Arrays.sort(fields, Comparator.comparing(Field::getName));

        var text = new StringJoiner(", ", type.getSimpleName() + "{", "}");
        for (Field field : fields) {
            field.setAccessible(true);
            text.add(field.getName() + "=" + field.get(o));
        }
        return text.toString();
    }

    public static void main(String[] args) throws Exception {
        System.out.println(describe(new User("Оля", 30)));
        System.out.println(describe(new Book("Кобзар", 1840, true)));
    }
}

class User {
    private final String name;
    private int age;
    User(String name, int age) { this.name = name; this.age = age; }
}

class Book {
    private String title;
    private int year;
    private boolean classic;
    Book(String title, int year, boolean classic) {
        this.title = title;
        this.year = year;
        this.classic = classic;
    }
}
```
```output
User{age=30, name=Оля}
Book{classic=true, title=Кобзар, year=1840}
```

Два несумісні класи, один метод, жодного `instanceof`. Два рядки коду потребують пояснень.

**Навіщо сортувати?** Документація прямо каже: порядок полів не визначено. HotSpot зазвичай повертає їх так, як оголошено, і тому багато хто на це покладається. А ART на телефоні віддає інакше: у форматі DEX поля лежать за абеткою. Код, що залежить від порядку, працює «в мене на машині», доки не потрапить до користувача.

**Навіщо `setAccessible(true)`?** Поля приватні. Приберіть цей рядок, і дізнаєтеся, що рефлексія поважає модифікатори доступу:

```java run
import java.lang.reflect.Field;

public class Main {
    public static void main(String[] args) throws Exception {
        Safe safe = new Safe();
        Field code = Safe.class.getDeclaredField("code");
        try {
            code.get(safe);
        } catch (IllegalAccessException e) {
            System.out.println("не можна: поле приватне");
        }

        code.setAccessible(true);              // «я знаю, що роблю»
        System.out.println(code.get(safe));
        code.set(safe, 9999);
        System.out.println(safe.open(9999));
    }
}

class Safe {
    private int code = 1234;
    boolean open(int attempt) { return attempt == code; }
}
```
```output
не можна: поле приватне
1234
true
```

Отже, `private` — це не замок від зловмисника, а домовленість між програмістами, яку рефлексія дозволяє свідомо порушити. Чи завжди? Скоро побачимо, що ні.

Є ще одна пара методів, яку легко сплутати. Вона однакова для полів, методів і конструкторів:

| Метод | Що повертає |
|---|---|
| `getFields()`, `getMethods()` | лише `public`, зате разом з успадкованими |
| `getDeclaredFields()`, `getDeclaredMethods()` | усе, що оголошено в самому класі, навіть `private`, але *без* успадкованого |

Щоб дістати приватні поля предків, треба самому йти вгору через `getSuperclass()`.

:::quiz
Клас `Admin extends User` не оголошує власних полів. Приватні `name` і `age` оголошено в `User`. Що поверне `Admin.class.getDeclaredFields()`?
- [x] Порожній масив
- [ ] `name` і `age`, бо вони успадковані
- [ ] Лише ті поля `User`, до яких є гетери
- [ ] Кине `NoSuchFieldException`
! `getDeclared…` дивиться тільки на сам клас. Об'єкт `Admin` ці поля в собі має, але оголошено їх у предку, тож треба перейти до `getSuperclass()`. На цьому спотикається чи не кожен, хто пише свій перший перетворювач у JSON.
:::

## Методи та конструктори

Метод шукають за іменем і *типами параметрів*, бо перевантажених може бути кілька. Потім викликають через `invoke`: перший аргумент — об'єкт (для статичних `null`), далі самі аргументи.

```java run
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

public class Main {
    public static void main(String[] args) throws Exception {
        Class<?> type = Class.forName("Account");

        Constructor<?> maker = type.getDeclaredConstructor(int.class);
        Object account = maker.newInstance(100);

        Method withdraw = type.getDeclaredMethod("withdraw", int.class);
        System.out.println(withdraw.invoke(account, 30));

        try {
            withdraw.invoke(account, 500);
        } catch (InvocationTargetException e) {
            System.out.println("обгортка: " + e.getMessage());
            System.out.println("причина:  " + e.getCause().getMessage());
        }
    }
}

class Account {
    private int balance;
    Account(int balance) { this.balance = balance; }

    int withdraw(int sum) {
        if (sum > balance) {
            throw new IllegalStateException("бракує " + (sum - balance));
        }
        return balance -= sum;
    }
}
```
```output
70
обгортка: null
причина:  бракує 430
```

Назва `Account` трапляється в `main` лише в лапках. Компілятор навіть не перевіряв, чи такий клас існує.

Зверніть увагу на **`InvocationTargetException`**. Метод кинув `IllegalStateException`, а прилетіло інше. Рефлексія мусить відрізняти дві ситуації: «не вдалося викликати» (`IllegalAccessException`, `IllegalArgumentException`) і «викликали, але метод сам упав». Другу вона загортає. Справжня помилка завжди в `getCause()`, а повідомлення обгортки — порожнє. Якщо колись побачите в журналі загадкове `InvocationTargetException: null`, гортайте до `Caused by`.

> [!WARNING]
> Рефлексія переносить помилки з компіляції у виконання. Перейменуйте `withdraw` на `take`, і компілятор мовчатиме, а програма впаде з `NoSuchMethodException` уже в користувача. Засоби перейменування в редакторі рядків у лапках теж не бачать.

:::quiz
Метод, викликаний через `method.invoke(obj)`, кинув `FileNotFoundException`. Який `catch` навколо `invoke` спрацює?
- [ ] `catch (FileNotFoundException e)`
- [ ] `catch (IllegalAccessException e)`
- [x] `catch (InvocationTargetException e)`
- [ ] Жодний: виняток буде втрачено
! `invoke` загортає все, що вилетіло з методу. `FileNotFoundException` можна отримати через `e.getCause()`. `IllegalAccessException` означав би, що до самого методу справа не дійшла.
:::

## Межа, яку не переступити

У старих посібниках є фокус: змінити вміст «незмінного» рядка, діставшись до його приватного поля. До Java 8 включно це справді працювало. Спробуймо тепер:

```java run jvm
import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;

public class Main {
    public static void main(String[] args) throws Exception {
        Field value = String.class.getDeclaredField("value");
        System.out.println("знайшли: " + value.getName());
        try {
            value.setAccessible(true);
        } catch (InaccessibleObjectException e) {
            System.out.println("не відчинилося");
            System.out.println(e.getMessage().contains(
                    "module java.base does not \"opens java.lang\""));
        }
    }
}
```
```output
знайшли: value
не відчинилося
true
```

У Java 9 бібліотеку поділили на **модулі**, і модуль сам вирішує, які пакети відкрити для глибокої рефлексії. Роздивлятися можна, а відчиняти чуже приватне — ні. Щоб бібліотеки встигли пристосуватися, від Java 9 до 15 JVM здебільшого лише попереджала, а від Java 16 відмовляє одразу. Причина проста: доки тисячі програм лазили в нутрощі JDK, розробники не могли змінити там жодного поля. Повний текст винятку підказує й обхід: параметр запуску `--add-opens java.base/java.lang=ALL-UNNAMED`. Він придатний, щоб дотягнути стару бібліотеку до оновлення, але не як постійне рішення.

Ваших власних класів, які не належать до жодного іменованого модуля, обмеження не стосується, тому `Safe` ми відчинили без перешкод.

> [!WARNING]
> Після `setAccessible(true)` рефлексія здатна змінити навіть `final`-поле звичайного об'єкта. Поля записів, а також `static final` не піддаються: `set` кине `IllegalAccessException`. Користуватися цим не варто. Компілятор міг уже підставити стале значення в код, і частина програми бачитиме старе. А Java 26 почала попереджати про такі записи (JEP 500), щоб згодом їх заборонити.

> [!NOTE]
> На Android модулів немає, зате від версії 9 є свій бар'єр: приховані методи й поля системи, не описані в документації, рефлексія не показує або забороняє. А R8, який стискає застосунок перед публікацією, перейменовує класи на `a`, `b`, `c` і викидає «непотрібне». Про виклики за рядком він не здогадається, тому класи, до яких звертаються через рефлексію, захищають правилами `-keep`.

## Generics, які не стерлися

Ми знаємо, що типи стираються і `new ArrayList<String>()` про `String` не пам'ятає. Але *оголошення* поля чи методу лишається у файлі класу разом з усіма кутовими дужками. Тому бібліотека JSON може зрозуміти, що саме класти у список:

```java run
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.List;
import java.util.Map;

public class Main {
    static class Team {
        List<String> names;
        Map<String, Integer> scores;
    }

    public static void main(String[] args) throws Exception {
        for (String name : new String[]{"names", "scores"}) {
            Field field = Team.class.getDeclaredField(name);
            var type = (ParameterizedType) field.getGenericType();
            System.out.print(field.getType().getSimpleName() + " із");
            for (var argument : type.getActualTypeArguments()) {
                Class<?> c = (Class<?>) argument;
                System.out.print(" " + c.getSimpleName());
            }
            System.out.println();
        }
    }
}
```
```output
List із String
Map із String Integer
```

`getType()` повертає стертий тип, а `getGenericType()` — повний.

Для записів є зручніший шлях. Метод `getRecordComponents()` повертає складові *в порядку оголошення*, і це вже гарантовано, бо порядок є частиною самого запису:

```java run jvm
import java.lang.reflect.RecordComponent;

public class Main {
    record Point(int x, int y, String label) {}

    public static void main(String[] args) throws Exception {
        Point point = new Point(3, 4, "дім");
        for (RecordComponent part : Point.class.getRecordComponents()) {
            Object value = part.getAccessor().invoke(point);
            System.out.println(part.getType().getSimpleName() + " "
                    + part.getName() + " = " + value);
        }
    }
}
```
```output
int x = 3
int y = 4
String label = дім
```

## Скільки це коштує

Рефлексія має репутацію повільної. Розкладімо ціну на частини:

- **Пошук** (`getDeclaredMethod`, `getDeclaredFields`) справді дорогий: щоразу порівнюються рядки, а результат *копіюється*, щоб ви не зіпсували спільного.
- **Виклик** знайденого — перевірка доступу, пакування примітивів, масив для аргументів. JIT не завжди може таке вбудувати.

Виміряймо грубо, пам'ятаючи все, що ми знаємо про мікробенчмарки:

```java run jvm
import java.lang.reflect.Method;

public class Main {
    static int next(int x) { return x + 1; }

    public static void main(String[] args) throws Exception {
        Method cached = Main.class.getDeclaredMethod("next", int.class);
        int n = 300_000;
        for (int round = 1; round <= 3; round++) {
            int x = 0;
            long a = System.nanoTime();
            for (int i = 0; i < n; i++) x = next(x);
            long b = System.nanoTime();
            for (int i = 0; i < n; i++) x = (int) cached.invoke(null, x);
            long c = System.nanoTime();
            for (int i = 0; i < n; i++) {
                x = (int) Main.class.getDeclaredMethod("next", int.class)
                        .invoke(null, x);
            }
            long d = System.nanoTime();
            System.out.println("напряму " + (b - a) / n + " нс, invoke "
                    + (c - b) / n + " нс, з пошуком "
                    + (d - c) / n + " нс (" + x + ")");
        }
    }
}
```
```output any
напряму 10 нс, invoke 87 нс, з пошуком 153 нс (900000)
напряму 5 нс, invoke 178 нс, з пошуком 178 нс (900000)
напряму 0 нс, invoke 9 нс, з пошуком 22 нс (900000)
```

Перші два кола — це прогрів, він ще й стрибає. В усталеному режимі прямий виклик не коштує нічого, бо JIT його вбудував, готовий `Method` — кілька наносекунд, а пошук щоразу — у кілька разів більше.

Висновок практичний: **шукайте один раз, зберігайте, викликайте багато**. Для завантаження налаштувань чи розбору запиту десятки наносекунд нічого не важать: сама мережа в тисячі разів повільніша. А у внутрішньому циклі обробки картинки рефлексії не місце.

## Де вона потрібна, а де ні

Рефлексія створена для коду, який **пишуть раніше за класи, з якими він працюватиме**. Серіалізатори, JUnit, що шукає ваші тестові методи, контейнери Spring, що створюють ваші об'єкти, налагоджувачі, середовища розробки. Навіть JavaDroid запускає ваш `main` через `method.invoke(null, (Object) args)`. Приведення до `Object` тут потрібне, щоб масив рядків став *одним* аргументом, а не розсипався на окремі.

У звичайній прикладній програмі бажання дістатися до приватного поля здебільшого означає, що чогось бракує в самому класі: методу, інтерфейсу, конструктора. Спершу спитайте, чи не розв'яже задачу поліморфізм.

:::exercise Налаштування з мапи
Напишіть метод `fill(Object target, Map<String, String> values)`. Для кожного поля, оголошеного в класі об'єкта, знайдіть у мапі значення за іменем поля. Якщо воно є, перетворіть рядок на потрібний тип і запишіть у поле:

- `int` → `Integer.parseInt`;
- `boolean` → `Boolean.parseBoolean`;
- `String` → без змін.

Поля, яких у мапі немає, мають зберегти початкове значення. Зайві ключі мапи пропускаються.

@hint Перебирайте `target.getClass().getDeclaredFields()`, для кожного поля беріть `values.get(field.getName())`.
@hint Тип поля порівнюйте з класом: `field.getType() == int.class`.
@hint Не забудьте `field.setAccessible(true)`. Метод `field.set` приймає `Object`, число запакується саме.

```java starter
import java.lang.reflect.Field;
import java.util.Map;

public class Main {
    static void fill(Object target, Map<String, String> values)
            throws IllegalAccessException {
        for (Field field : target.getClass().getDeclaredFields()) {
            // TODO
        }
    }

    public static void main(String[] args) throws Exception {
        Config config = new Config();
        fill(config, Map.of("port", "9090", "secure", "true",
                "color", "blue"));
        System.out.println(config);
    }
}

class Config {
    private String host = "localhost";
    private int port = 8080;
    private boolean secure;

    @Override
    public String toString() {
        return host + ":" + port + ", secure=" + secure;
    }
}
```
```java solution
import java.lang.reflect.Field;
import java.util.Map;

public class Main {
    static void fill(Object target, Map<String, String> values)
            throws IllegalAccessException {
        for (Field field : target.getClass().getDeclaredFields()) {
            String text = values.get(field.getName());
            if (text == null) continue;
            field.setAccessible(true);
            Class<?> type = field.getType();
            if (type == int.class) {
                field.set(target, Integer.parseInt(text));
            } else if (type == boolean.class) {
                field.set(target, Boolean.parseBoolean(text));
            } else if (type == String.class) {
                field.set(target, text);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Config config = new Config();
        fill(config, Map.of("port", "9090", "secure", "true",
                "color", "blue"));
        System.out.println(config);
    }
}

class Config {
    private String host = "localhost";
    private int port = 8080;
    private boolean secure;

    @Override
    public String toString() {
        return host + ":" + port + ", secure=" + secure;
    }
}
```
```output
localhost:9090, secure=true
```
:::

## Підсумок

- Об'єкт `Class` описує тип, а через нього можна дістати поля, методи й конструктори, прочитати, записати та викликати їх за іменем.
- `getDeclared…` бачить приватне, але не успадковане; `get…` навпаки. Порядок елементів не гарантовано.
- `setAccessible(true)` обходить `private` у ваших класах, але не в закритих пакетах чужих модулів.
- Виняток із викликаного методу приходить усередині `InvocationTargetException`.
- Шукати дорого, викликати знайдене дешевше: зберігайте `Method` і `Field`.
- Ціна гнучкості — помилки під час виконання замість помилок компіляції.

Наш `fill` здогадується про все з імені поля. А якщо треба сказати більше: «це поле обов'язкове», «тут число від 1 до 100»? Для таких позначок у Java є анотації.
