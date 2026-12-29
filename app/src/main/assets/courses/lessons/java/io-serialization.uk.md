# Серіалізація та її небезпеки

Гра має зберегти свій стан: гравець, його речі, друзі, у друзів свої речі. Розкладати все це на байти вручну довго. А Java пропонує одну команду:

```java run
import java.io.*;
import java.util.*;

public class Main {
    static class Player implements Serializable {
        String name;
        List<String> items = new ArrayList<>();
        Player friend;
        Player(String name) { this.name = name; }
    }

    static byte[] save(Object o) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(o);
        }
        return bytes.toByteArray();
    }

    static Object load(byte[] data) throws Exception {
        try (var in = new ObjectInputStream(
                new ByteArrayInputStream(data))) {
            return in.readObject();
        }
    }

    public static void main(String[] args) throws Exception {
        Player ira = new Player("Іра");
        Player max = new Player("Макс");
        ira.items.add("ліхтар");
        ira.friend = max;
        max.friend = ira;                  // коло!

        Player copy = (Player) load(save(ira));
        System.out.println(copy.name + " " + copy.items);
        System.out.println(copy.friend.name);
        System.out.println(copy.friend.friend == copy);
        System.out.println(copy == ira);
    }
}
```
```output
Іра [ліхтар]
Макс
true
false
```

Це **серіалізація**: перетворення об'єкта на байти, і назад, **десеріалізація**. Виглядає як диво. Навіть коло «Іра дружить із Максом, а Макс з Ірою» відтворилося. Проте Джошуа Блох в Effective Java радить не користуватися нею ніколи в новому коді, а архітектори самої Java називали її помилкою. У цьому уроці ви навчитеся нею користуватися (бо старого коду багато) і зрозумієте, чому зазвичай не варто.

## Як це працює

`Serializable` — порожній інтерфейс, без жодного методу. Він лише позначає: «цей клас дозволено перетворювати на байти». Решту робить `ObjectOutputStream` за допомогою рефлексії: записує назву класу, назви й типи полів, а потім значення, і рекурсивно спускається в кожне посилання.

Щоб не блукати по колу, він нумерує вже записані об'єкти. Натрапивши на знайомий, пише не об'єкт, а посилання на номер:

```text
#0 Player  name="Іра"   friend ──► #1
#1 Player  name="Макс"  friend ──► «див. #0»
```

Через цю нумерацію зберігається й тотожність: якщо два поля вказували на *один* об'єкт, після читання вони теж указуватимуть на один. Записується весь **граф** досяжних об'єктів, тож маленький об'єкт із посиланням на великий потягне за собою великий.

Якщо десь у графі трапиться клас без позначки, запис перерветься:

```java run jvm throws
import java.io.*;

public class Main {
    static class Engine { int power = 90; }
    static class Car implements Serializable {
        Engine engine = new Engine();
    }

    public static void main(String[] args) throws IOException {
        var out = new ObjectOutputStream(new ByteArrayOutputStream());
        out.writeObject(new Car());
    }
}
```
```output
Exception in thread "main" java.io.NotSerializableException: Main$Engine
	at java.base/java.io.ObjectOutputStream.writeObject0(ObjectOutputStream.java:1200)
	...
	at Main.main(Main.java:11)
```

Компілятор тут не допоможе, помилка з'являється лише під час роботи.

### transient: це не зберігати

Не все в об'єкті варто зберігати. Пароль не треба, відкритий файл неможливо, кеш безглуздо. Такі поля позначають словом `transient`. Після читання в них буде нуль, `false` або `null`, незалежно від того, що написано в ініціалізаторі. Відновити їх можна в спеціальному *приватному* методі `readObject`:

```java run
import java.io.*;

public class Main {
    static class Circle implements Serializable {
        private static final long serialVersionUID = 1L;
        final double radius;
        transient double area;
        transient String note = "типова нотатка";

        Circle(double radius) {
            System.out.println("конструктор");
            this.radius = radius;
            this.area = Math.PI * radius * radius;
        }

        private void readObject(ObjectInputStream in)
                throws IOException, ClassNotFoundException {
            in.defaultReadObject();
            area = Math.PI * radius * radius;
        }
    }

    public static void main(String[] args) throws Exception {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(new Circle(2));
        var in = new ObjectInputStream(
                new ByteArrayInputStream(bytes.toByteArray()));
        Circle c = (Circle) in.readObject();
        System.out.println(c.radius + " " + (c.area > 12.5) + " " + c.note);
    }
}
```
```output
конструктор
2.0 true null
```

Поміркуйте над тим, чого в цьому виводі *немає*. Слово «конструктор» надруковане один раз, хоча об'єктів `Circle` створено два. Десеріалізація **не викликає конструктор** серіалізованого класу. (Виконається хіба що конструктор без параметрів найближчого предка *без* позначки `Serializable`, тут це `Object`. Якщо такого конструктора в предка немає, буде `InvalidClassException`.) Об'єкт з'являється просто з байтів, оминаючи всі ваші перевірки. Навіть `final` поле `radius` заповнено в обхід звичайних правил мови. Тут і починаються неприємності.

:::quiz
Поле оголошено як `transient int retries = 3;`. Скільки буде в ньому після десеріалізації без власного `readObject`?
- [x] 0
- [ ] 3, бо ініціалізатор поля виконується при створенні об'єкта
- [ ] Те значення, яке було на момент запису
- [ ] Буде виняток, бо значення не знайдено в потоці
! Ініціалізатори полів виконуються в складі конструктора, а його ніхто не викликав. У потоці поля теж немає. Лишається значення, з яким JVM виділяє пам'ять: нуль.
:::

## serialVersionUID: чи той самий це клас

Минув місяць, ви додали в клас поле. А в користувачів лежать збереження від старої версії. Чи прочитаються вони?

Разом із назвою класу в потік пишеться число, його версія. Якщо в класі, який читає, число інше, буде `InvalidClassException`. Версію задає поле `serialVersionUID`. Не задали, і її *обчислять* із назв, полів та методів класу. Тоді будь-яка дрібниця на зразок нового публічного методу змінить число, і старі файли перестануть читатися.

Підробімо число в потоці й подивимося, що буде:

```java run
import java.io.*;

public class Main {
    static class Note implements Serializable {
        private static final long serialVersionUID = 7L;
        String text = "купити мед";
    }

    public static void main(String[] args) throws Exception {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(new Note());
        byte[] data = bytes.toByteArray();

        // версія лежить одразу за назвою класу, 8 байтів
        String raw = new String(data, "ISO-8859-1");
        int at = raw.indexOf("Main$Note") + "Main$Note".length() + 7;
        System.out.println("версія в потоці: " + data[at]);
        data[at] = 8;
        try {
            new ObjectInputStream(new ByteArrayInputStream(data))
                    .readObject();
        } catch (InvalidClassException e) {
            System.out.println("InvalidClassException, " + e.classname);
        }
    }
}
```
```output
версія в потоці: 7
InvalidClassException, Main$Note
```

Якщо ж число однакове, Java намагається домовитися: поля, яких бракує в потоці, отримають нулі, а зайві в потоці буде пропущено. Змінений *тип* поля так не вилікувати. Тому в кожному класі з `Serializable` пишіть `serialVersionUID` явно. А ще усвідомте наслідок: приватні поля стали частиною **публічного формату**. Перейменуєте приватне поле, і старі файли тихо втратять його значення.

## Чому це небезпечно

Перша біда ховається в тому, що конструктор не викликають. Клас, який свято береже свої правила, можна обдурити, підправивши байти. Рахунок нижче не дозволяє від'ємного балансу ніде, крім одного місця, про яке автор не подумав:

```java run jvm
import java.io.*;

public class Main {
    static class Account implements Serializable {
        private static final long serialVersionUID = 1L;
        private final byte balance;
        Account(int balance) {
            if (balance < 0) throw new IllegalArgumentException();
            this.balance = (byte) balance;
        }
    }

    record SafeAccount(byte balance) implements Serializable {
        SafeAccount {
            if (balance < 0)
                throw new IllegalArgumentException("баланс < 0");
        }
    }

    static Object tamper(Object o) throws Exception {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(o);
        byte[] data = bytes.toByteArray();
        data[data.length - 1] = -100;       // останній байт — баланс
        return new ObjectInputStream(
                new ByteArrayInputStream(data)).readObject();
    }

    public static void main(String[] args) throws Exception {
        Account a = (Account) tamper(new Account(50));
        System.out.println("звичайний клас: " + a.balance);
        try {
            tamper(new SafeAccount((byte) 50));
        } catch (InvalidObjectException e) {
            System.out.println("запис: " + e.getMessage());
        }
    }
}
```
```output
звичайний клас: -100
запис: баланс < 0
```

Запис (`record`) устояв. Для записів правила десеріалізації інші: JVM читає значення компонентів і викликає **канонічний конструктор**, тож усі перевірки працюють. Для звичайного класу довелося б повторити їх у `readObject`. (На старих версіях Android записів як окремого виду класів немає, компілятор перетворює їх на звичайні, тож там на цей захист не покладайтеся.)

Друга біда серйозніша. Подивіться на рядок `(Account) in.readObject()`. Коли відбувається приведення типу? *Після* того, як об'єкт створено. А створює його клас, названий у потоці, тобто обраний тим, хто надіслав байти:

```java run
import java.io.*;

public class Main {
    static class Innocent implements Serializable { }

    static class Trap implements Serializable {
        private void readObject(ObjectInputStream in) {
            System.out.println("чужий код уже працює!");
        }
    }

    public static void main(String[] args) throws Exception {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(new Trap());
        try {
            Innocent x = (Innocent) new ObjectInputStream(
                    new ByteArrayInputStream(bytes.toByteArray()))
                    .readObject();
        } catch (ClassCastException e) {
            System.out.println("ClassCastException, запізно");
        }
    }
}
```
```output
чужий код уже працює!
ClassCastException, запізно
```

Надіслати *новий* клас нападник не може, лише назву класу, який уже є в програмі. Але у великій програмі сотні бібліотек і десятки тисяч класів, і серед них знаходяться такі, чиї `readObject`, `hashCode` чи `compareTo` роблять щось корисне для нападника. З'єднавши їх у ланцюжок (**gadget chain**), можна дійти аж до запуску довільної команди. У 2015 році такий ланцюжок показали для бібліотеки Apache Commons Collections, і вразливими виявилися одразу кілька відомих серверів застосунків. Їхній код не мав помилок у звичному сенсі. Вистачало того, що вони викликали `readObject` на даних із мережі.

> [!WARNING]
> Ніколи не викликайте `ObjectInputStream.readObject()` на даних, які могла торкнутися чужа людина: з мережі, з файлу, що його надіслав користувач, з кукі, зі спільної теки. Шифрування каналу не рятує, адже нападником може бути сам співрозмовник.

### ObjectInputFilter

Якщо позбутися серіалізації в старому коді не можна, з Java 9 є фільтр. Він бачить кожен клас *до* створення об'єкта. Правильна стратегія — білий список: дозволити потрібне, заборонити решту.

```java run jvm
import java.io.*;

public class Main {
    record Point(int x, int y) implements Serializable { }

    static Object read(byte[] data) throws Exception {
        var in = new ObjectInputStream(new ByteArrayInputStream(data));
        in.setObjectInputFilter(ObjectInputFilter.Config.createFilter(
                "maxdepth=5;maxbytes=1000;Main$Point;!*"));
        return in.readObject();
    }

    static byte[] save(Object o) throws IOException {
        var bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(o);
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        System.out.println(read(save(new Point(3, 4))));
        try {
            read(save(new java.util.ArrayList<String>()));
        } catch (InvalidClassException e) {
            System.out.println("відхилено: " + e.getMessage());
        }
    }
}
```
```output
Point[x=3, y=4]
відхилено: filter status: REJECTED
```

Обмеження глибини й розміру теж не зайві: крихітний потік із хитро вкладених множин здатен змусити `hashCode` рахувати роками, не запустивши жодного забороненого класу.

:::quiz
Сервер приймає серіалізований об'єкт і пише `if (in.readObject() instanceof Order o) process(o);`. Чи захищає `instanceof` від атаки?
- [ ] Так, об'єкти інших класів буде відкинуто
- [ ] Так, якщо клас `Order` позначено як `final`
- [x] Ні, на момент перевірки чужий граф об'єктів уже створено, а його код виконано
- [ ] Ні, бо `instanceof` не працює з десеріалізованими об'єктами
! Перевірка стосується готового результату. Небезпечний код виконується раніше, всередині `readObject`. Відсіяти клас завчасно може лише `ObjectInputFilter`, а ще краще формат, який узагалі не називає класів.
:::

## Чим замінити

Корінь проблеми в тому, що потік каже, *які класи створити*. Безпечні формати передають лише **дані**, а що з них будувати, вирішує ваш код.

- **JSON** — текст, який прочитає будь-яка мова, і людина теж. Типовий вибір для мережі й налаштувань. У бібліотеках на зразок Gson чи Jackson не вмикайте «поліморфну» десеріалізацію за назвою класу з тексту, вона повертає стару діру.
- **Protocol Buffers** (зі схемою), **CBOR** (без неї) та інші двійкові формати — коли важить обсяг.
- **Власний формат** на `DataOutputStream` — коли даних небагато й читаєте їх тільки ви.

На Android для передавання даних між екранами є ще `Parcelable`, але зберігати його на диск не можна: формат змінюється від версії до версії.

Записати JSON нескладно, увесь код уміщується на один-два екрани. Допоможе `switch` із патернами:

```java run
import java.util.*;

public class Main {
    static String quote(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                default -> {
                    if (c < 32) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }

    static String json(Object value) {
        return switch (value) {
            case null -> "null";
            case String s -> quote(s);
            case Number n -> n.toString();
            case Boolean b -> b.toString();
            case List<?> list -> {
                var parts = new StringJoiner(",", "[", "]");
                for (Object x : list) parts.add(json(x));
                yield parts.toString();
            }
            case Map<?, ?> map -> {
                var parts = new StringJoiner(",", "{", "}");
                map.forEach((k, v) -> parts.add(
                        quote(k.toString()) + ":" + json(v)));
                yield parts.toString();
            }
            default -> throw new IllegalArgumentException(
                    "не вмію " + value.getClass());
        };
    }

    public static void main(String[] args) {
        Map<String, Object> player = new LinkedHashMap<>();
        player.put("name", "Іра \"Ліхтар\"");
        player.put("level", 12);
        player.put("items", List.of("ліхтар", "мапа"));
        player.put("guild", null);
        System.out.println(json(player));
    }
}
```
```output
{"name":"Іра \"Ліхтар\"","level":12,"items":["ліхтар","мапа"],"guild":null}
```

Екранування в `quote` тут найважливіше. Без нього ім'я з лапкою зламало б структуру, а хитріше ім'я дописало б у JSON зайві поля. Читання складніше, потрібен розбирач, і для справжніх проєктів беруть готову бібліотеку. (Метод ще не знає про `NaN` і нескінченність, яких у JSON немає. Справжні бібліотеки кидають на них виняток.)

А двійковий формат вимагає думати про одну річ наперед: про **версію**. Перше число у файлі нехай завжди каже, за якими правилами його читати.

:::exercise Формат, що дорослішає
Перша версія програми писала гравця так: `int 1` (версія), `UTF name`, `int level`. У другій додалося місто: `int 2`, `UTF name`, `int level`, `UTF city`. Допишіть `write` (завжди версія 2) і `read`, що розуміє обидві. Для старих файлів місто має бути `невідомо`. На незнайому версію кидайте `IOException` з повідомленням `невідома версія N`, де N це номер.

@hint Спершу `int version = in.readInt()`, далі перевірка, далі спільні поля.
@hint Порядок полів у `read` має бути таким самим, як у `write`.

```java starter
import java.io.*;

public class Main {
    record Player(String name, int level, String city) { }

    static byte[] write(Player p) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        // TODO: версія 2
        return bytes.toByteArray();
    }

    static Player read(byte[] data) throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(data));
        // TODO: версії 1 і 2
        return null;
    }

    static byte[] old(int version, String name, int level)
            throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(version);
        out.writeUTF(name);
        out.writeInt(level);
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        System.out.println(read(write(new Player("Іра", 12, "Львів"))));
        System.out.println(read(old(1, "Макс", 7)));
        try {
            System.out.println(read(old(9, "Гість", 1)));
        } catch (IOException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution
import java.io.*;

public class Main {
    record Player(String name, int level, String city) { }

    static byte[] write(Player p) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(2);
        out.writeUTF(p.name());
        out.writeInt(p.level());
        out.writeUTF(p.city());
        return bytes.toByteArray();
    }

    static Player read(byte[] data) throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(data));
        int version = in.readInt();
        if (version != 1 && version != 2)
            throw new IOException("невідома версія " + version);
        String name = in.readUTF();
        int level = in.readInt();
        String city = version >= 2 ? in.readUTF() : "невідомо";
        return new Player(name, level, city);
    }

    static byte[] old(int version, String name, int level)
            throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(version);
        out.writeUTF(name);
        out.writeInt(level);
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        System.out.println(read(write(new Player("Іра", 12, "Львів"))));
        System.out.println(read(old(1, "Макс", 7)));
        try {
            System.out.println(read(old(9, "Гість", 1)));
        } catch (IOException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
Player[name=Іра, level=12, city=Львів]
Player[name=Макс, level=7, city=невідомо]
невідома версія 9
```
:::

## Підсумок

- `ObjectOutputStream` записує весь граф досяжних об'єктів разом із назвами класів і зберігає тотожність посилань.
- Десеріалізація не викликає конструктор класу, тож перевірки в ньому не захищають. Винятком є записи: для них викликають канонічний конструктор.
- Потік сам вирішує, які класи створити. На чужих даних це відкриті двері; найменший захист дає білий список в `ObjectInputFilter`.
- У старому коді вказуйте `serialVersionUID` явно, а поля, що не мають сенсу поза програмою, позначайте `transient`.
- У новому коді передавайте дані, а не об'єкти: JSON, схема або власний формат із номером версії.

Байти вже вміють лягати на диск. Час відправити їх на інший комп'ютер, а для цього треба зрозуміти, як влаштована мережа.
