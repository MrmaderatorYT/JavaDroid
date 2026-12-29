# Comparable і Comparator

Спробуймо впорядкувати номери версій застосунку, для яких ми написали власний клас. Масив чисел чи рядків `Arrays.sort` упорядковує без запитань, тож і тут надія є:

```java run jvm throws
import java.util.Arrays;

public class Main {
    static class Version {
        final int major, minor;
        Version(int major, int minor) {
            this.major = major;
            this.minor = minor;
        }
    }

    public static void main(String[] args) {
        Version[] releases = {
            new Version(1, 10), new Version(1, 9), new Version(2, 0)
        };
        Arrays.sort(releases);
    }
}
```
```output
Exception in thread "main" java.lang.ClassCastException: class Main$Version cannot be cast to class java.lang.Comparable (Main$Version is in unnamed module of loader 'app'; java.lang.Comparable is in module java.base of loader 'bootstrap')
	at java.base/java.util.ComparableTimSort.countRunAndMakeAscending(ComparableTimSort.java:320)
	at java.base/java.util.ComparableTimSort.sort(ComparableTimSort.java:188)
	at java.base/java.util.Arrays.sort(Arrays.java:1041)
	at Main.main(Main.java:16)
```

Сортування вміє переставляти елементи, але не знає, яка версія «менша». Текст винятку підказує, чого бракує: інтерфейсу `Comparable`.

## Природний порядок

`Comparable` містить один метод, `int compareTo(T other)`. Він порівнює *цей* об'єкт з іншим і повертає число, у якому важить лише **знак**:

- від'ємне: я йду перед `other`;
- нуль: однаково, хто з нас перший;
- додатне: я йду після `other`.

Літера `T` у кутових дужках — це тип, з яким порівнюємо. Пишемо `Comparable<Version>` і отримуємо `compareTo(Version)`. Механізм таких параметрів ми розберемо в розділі про узагальнення.

```java run
import java.util.Arrays;

public class Main {
    static final class Version implements Comparable<Version> {
        final int major, minor;
        Version(int major, int minor) {
            this.major = major;
            this.minor = minor;
        }

        @Override
        public int compareTo(Version other) {
            int byMajor = Integer.compare(major, other.major);
            if (byMajor != 0) return byMajor;
            return Integer.compare(minor, other.minor);
        }

        @Override
        public String toString() { return major + "." + minor; }
    }

    public static void main(String[] args) {
        Version[] releases = {
            new Version(1, 10), new Version(1, 9), new Version(2, 0)
        };
        Arrays.sort(releases);
        System.out.println(Arrays.toString(releases));

        String[] asText = {"1.10", "1.9", "2.0"};
        Arrays.sort(asText);
        System.out.println(Arrays.toString(asText));
    }
}
```
```output
[1.9, 1.10, 2.0]
[1.10, 1.9, 2.0]
```

Порівняйте рядки виводу. Текст сортується посимвольно, і `1.10` опиняється перед `1.9`, бо символ `1` менший за `9`. А наш клас знає, що 10 більше за 9. Порядок — це частина змісту типу, і кому його визначати, як не самому типу.

Порядок, вбудований у клас через `Comparable`, називають **природним** (natural ordering). Його мають числа (за величиною), рядки (за кодами символів), дати (за часом), `Boolean` (`false` перед `true`). Реалізувавши інтерфейс, ви одразу отримуєте все, що на ньому побудовано: `Arrays.sort`, `Collections.max`, `TreeMap`, двійковий пошук.

## Договір і зламане віднімання

Як і `equals`, `compareTo` має зобов'язання:

- **антисиметрія**: знак `a.compareTo(b)` протилежний до знака `b.compareTo(a)`;
- **транзитивність**: якщо `a > b` і `b > c`, то `a > c`;
- **узгодженість нулів**: якщо `a` і `b` «однакові», то вони однаково порівнюються з будь-яким `c`.

У старому коді часто трапляється елегантне скорочення: замість `Integer.compare(a, b)` пишуть `a - b`. Справді, різниця від'ємна, коли `a` менше. Майже завжди.

```java run
int warm = 2_000_000_000;
int cold = -2_000_000_000;

System.out.println(warm - cold);
System.out.println(Integer.compare(warm, cold));
System.out.println(Integer.compare(5, 3) + " " + Integer.compare(3, 5));
```
```output
-294967296
1
1 -1
```

Різниця дорівнює чотирьом мільярдам, в `int` вона не вміщується, і знак перевертається. За версією віднімання два мільярди *менші* за мінус два мільярди. На тестових даних від 1 до 100 такий код працює бездоганно, а зламається в клієнта. Користуйтеся `Integer.compare`, `Long.compare`, `Double.compare`: вони не віднімають, а порівнюють.

Що буде, коли договір порушено? Сортування перевіряє його лише мимохідь, тому наслідки бувають різні. Найчастіше ви просто отримаєте неправильний порядок без жодного повідомлення. А інколи алгоритм `TimSort` під час злиття шматків помічає суперечність і кидає виняток зі знаменитим текстом. Ось обидва випадки поспіль:

```java run
import java.util.Arrays;
import java.util.Random;

public class Main {
    public static void main(String[] args) {
        Integer[] three = {2_000_000_000, -2_000_000_000, 0};
        Arrays.sort(three, (a, b) -> a - b);
        System.out.println(Arrays.toString(three));

        Random random = new Random(2);
        Integer[] many = new Integer[5000];
        for (int i = 0; i < many.length; i++) many[i] = random.nextInt();
        try {
            Arrays.sort(many, (a, b) -> a - b);
            System.out.println("суперечності не помічено");
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
[2000000000, -2000000000, 0]
Comparison method violates its general contract!
```

Три числа «відсортовано» так, що найбільше стоїть першим, і ніхто не поскаржився. На п'яти тисячах випадкових чисел суперечність виплила. Але й тут нема гарантії: змініть зерно генератора з 2 на 1, і програма мовчки віддасть неправильний масив.

Запис `(a, b) -> a - b` — це **лямбда**, коротка форма анонімного класу з одним методом: параметри ліворуч від стрілки, результат праворуч. Конструкція `try … catch` перехоплює виняток, аби програма дожила до кінця. Обидві теми попереду, тут досить розуміти загальний зміст.

> [!WARNING]
> Якщо ви побачили «Comparison method violates its general contract!», винне не сортування. Шукайте у своєму порівнянні віднімання, забуту гілку з нулем, `NaN` або випадковість на зразок `Math.random() - 0.5`.

:::quiz
Метод порівняння повертає `a.priority > b.priority ? 1 : -1`. Що з ним не так?
- [ ] Нічого, повертати дозволено будь-які числа
- [x] Для однакових пріоритетів обидва напрямки дають −1, тож антисиметрію порушено
- [ ] Порядок вийде спадним замість зростаючого
- [ ] Тернарний оператор не можна вживати в `compareTo`
! Якщо пріоритети рівні, то `a` «менше» за `b`, і водночас `b` «менше» за `a`. Сортування отримує суперечливі свідчення. Потрібна третя відповідь, нуль, і саме її дає `Integer.compare`.
:::

## Коли порядків багато

Природний порядок один, а життя вимагає різних. Список учнів сортують то за прізвищем, то за балом, то за датою народження. Крім того, буває, що клас чужий і додати в нього `Comparable` неможливо.

Для цього є окремий об'єкт-суддя, **компаратор**. Інтерфейс `Comparator<T>` має метод `int compare(T a, T b)` з тим самим договором про знак. Компаратор стоїть *поза* класом і передається в сортування другим аргументом:

```java run
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class Main {
    static final class Student {
        private final String name;
        private final int score;
        private final String city;    // може бути null

        Student(String name, int score, String city) {
            this.name = name;
            this.score = score;
            this.city = city;
        }

        String name() { return name; }
        int score() { return score; }
        String city() { return city; }

        @Override
        public String toString() { return name + ":" + score; }
    }

    public static void main(String[] args) {
        List<Student> group = new ArrayList<>();
        group.add(new Student("Тарас", 91, "Львів"));
        group.add(new Student("Ірина", 78, null));
        group.add(new Student("Богдан", 91, "Харків"));
        group.add(new Student("Марія", 85, "Львів"));

        group.sort(Comparator.comparing(Student::name));
        System.out.println(group);

        group.sort(Comparator.comparingInt(Student::score)
                .reversed()
                .thenComparing(Student::name));
        System.out.println(group);

        Comparator<String> nullsLast =
                Comparator.nullsLast(Comparator.naturalOrder());
        group.sort(Comparator.comparing(Student::city, nullsLast)
                .thenComparing(Student::name));
        System.out.println(group);
    }
}
```
```output
[Ірина:78, Богдан:91, Марія:85, Тарас:91]
[Богдан:91, Тарас:91, Марія:85, Ірина:78]
[Марія:85, Тарас:91, Богдан:91, Ірина:78]
```

Розберімо, як це складено. `Student::name` — **посилання на метод**, скорочення для «візьми студента й виклич `name()`». `Comparator.comparing` приймає такий спосіб дістати ключ і будує з нього готовий компаратор. Далі компаратори складаються, як цеглинки:

| Метод | Що робить |
|---|---|
| `comparing(ключ)` | порівняти за ключем у його природному порядку |
| `comparingInt(ключ)` | те саме для `int` без пакування в об'єкти |
| `reversed()` | перевернути порядок *усього*, що зібрано досі |
| `thenComparing(ключ)` | якщо досі нуль, порівняти ще й за цим |
| `nullsFirst(c)`, `nullsLast(c)` | поставити `null` на початок або в кінець |

Одна пастка вже підсвічена в таблиці: `reversed()` перевертає весь ланцюжок перед собою. Якби ми написали `comparingInt(score).thenComparing(name).reversed()`, то й імена пішли б від Я до А. Щоб перевернути лише один ключ, передайте для нього окремий порядок: `thenComparing(Student::name, Comparator.reverseOrder())`.

А тепер придивіться до першого рядка виводу. Чому Ірина стоїть перед Богданом? Рядки порівнюються за кодами символів Unicode, а великі `І`, `Ї`, `Є` мають там менші коди, ніж `А`. `Ґ`, навпаки, опиняється після `я`. Для службових ідентифікаторів це байдуже, а список прізвищ на екрані вийде безглуздим.

На такий випадок є `java.text.Collator`, компаратор, який знає абетку конкретної мови:

```java run
import java.text.Collator;
import java.util.Arrays;
import java.util.Locale;

public class Main {
    public static void main(String[] args) {
        String[] names = {"Яна", "Іван", "Ганна", "Єва", "Анна"};
        Arrays.sort(names);
        System.out.println(Arrays.toString(names));

        Collator ukrainian = Collator.getInstance(new Locale("uk"));
        Arrays.sort(names, ukrainian);
        System.out.println(Arrays.toString(names));
    }
}
```
```output
[Єва, Іван, Анна, Ганна, Яна]
[Анна, Ганна, Єва, Іван, Яна]
```

## Стабільність: навіщо пам'ятати старий порядок

Коли компаратор повертає нуль, у якому порядку стануть елементи? Для об'єктів Java гарантує: у тому самому, в якому стояли до сортування. Таке сортування називають **стабільним**.

Завдяки цьому можна сортувати в кілька заходів. Клацніть у таблиці на стовпець «ім'я», потім на стовпець «бал»: учні з однаковим балом лишаться впорядкованими за іменем.

```java run
String[] words = {"слон", "кит", "жук", "рись", "їжак", "як"};
Arrays.sort(words, Comparator.comparingInt(String::length));
System.out.println(Arrays.toString(words));
```
```output
[як, кит, жук, слон, рись, їжак]
```

Слова однакової довжини зберегли взаємний порядок: `кит` перед `жук`, бо так було на вході. Для масивів примітивів, до речі, використовується інший, нестабільний алгоритм, і це нікому не шкодить: два однакові `int` не відрізнити.

## Коли compareTo не згоден з equals

Документація наполегливо радить: `a.compareTo(b) == 0` тоді й тільки тоді, коли `a.equals(b)`. Це називають *узгодженістю з equals*. Рекомендація, а не вимога, і в самій стандартній бібліотеці є знаменитий порушник:

```java run
BigDecimal a = new BigDecimal("1.0");
BigDecimal b = new BigDecimal("1.00");
System.out.println(a.equals(b) + " " + a.compareTo(b));

Set<BigDecimal> hashed = new HashSet<>();
hashed.add(a);
hashed.add(b);
Set<BigDecimal> sorted = new TreeSet<>();
sorted.add(a);
sorted.add(b);
System.out.println(hashed.size() + " " + sorted.size());
System.out.println(sorted);
```
```output
false 0
2 1
[1.0]
```

`BigDecimal` вважає `1.0` і `1.00` рівними за величиною, але різними як об'єкти, бо в них різний масштаб. Дві множини зробили з цього протилежні висновки. `HashSet` питає `equals` і бачить два елементи. `TreeSet` тримає елементи впорядкованими й користується *лише* порівнянням: нуль для нього означає «такий уже є», і другий елемент відкинуто.

Та сама пастка чекає і на ваші компаратори. Множина `new TreeSet<>(Comparator.comparingInt(Student::score))` збереже тільки одного учня на кожен бал. Решта зникне без жодного повідомлення.

> [!TIP]
> Для `TreeSet` і `TreeMap` завжди доводьте порівняння до кінця: останньою ланкою додавайте `thenComparing` за полем, яке унікальне, наприклад за номером. Тоді нуль означатиме справді той самий об'єкт.

:::quiz
У `TreeSet` з компаратором `Comparator.comparingInt(String::length)` додали "дім", "кит", "річка", "дім". Скільки елементів у множині?
- [ ] 4
- [ ] 3
- [x] 2
- [ ] 1
! Для цієї множини рядки однакової довжини нерозрізненні. "дім" і "кит" мають по 3 символи, тож "кит" відкинуто як дублікат. Лишаються "дім" і "річка". Метод `equals` тут ніхто не питає.
:::

## Comparable чи Comparator?

- **Comparable** — коли для типу є один очевидний порядок: версії, дати, суми в одній валюті.
- **Comparator** — коли порядків кілька, коли порядок потрібен лише в одному місці або коли клас не ваш.

У сумнівному випадку обирайте компаратор. Для людини природного порядку немає: за прізвищем, віком чи зростом? Клас `Student`, що раптом виявляється `Comparable`, лише змусить читача гадати, за чим саме.

> [!DEEP]
> Інтерфейс компаратора оголошує `compare`, але в ньому є й `reversed`, `thenComparing` та інші методи з тілом. Це `default`-методи, з'явилися вони в Java 8. Кожен повертає *новий* компаратор, а старий лишає незмінним, тому рядок `comparator.reversed();` без присвоєння нічого не робить, так само як `text.trim();` для рядка.

:::exercise Черга в лікарні
Пацієнтів приймають за такими правилами. Спершу за терміновістю: більше число — раніше. За однакової терміновості спершу старші за віком. Якщо збігся й вік, то за іменем у звичайному порядку рядків.

Допишіть компаратор `ORDER`. Програма має надрукувати імена через кому з пробілом у порядку прийому.

@hint Почніть із `Comparator.comparingInt(Patient::urgency)`. Який метод розверне його за спаданням?
@hint Якщо написати `.thenComparingInt(Patient::age).reversed()`, перевернеться і терміновість. Передайте для віку окремий порядок: `thenComparing(Patient::age, Comparator.reverseOrder())`.
@hint Останньою ланкою додайте `.thenComparing(Patient::name)`.

```java starter
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class Main {
    static final class Patient {
        private final String name;
        private final int urgency;
        private final int age;
        Patient(String name, int urgency, int age) {
            this.name = name;
            this.urgency = urgency;
            this.age = age;
        }
        String name() { return name; }
        int urgency() { return urgency; }
        int age() { return age; }
    }

    // TODO: терміновість ↓, вік ↓, ім'я ↑
    static final Comparator<Patient> ORDER =
            Comparator.comparing(Patient::name);

    public static void main(String[] args) {
        List<Patient> queue = new ArrayList<>();
        queue.add(new Patient("Назар", 2, 30));
        queue.add(new Patient("Дарина", 5, 41));
        queue.add(new Patient("Борис", 2, 67));
        queue.add(new Patient("Галина", 5, 41));
        queue.add(new Patient("Лев", 5, 8));

        queue.sort(ORDER);
        StringBuilder line = new StringBuilder();
        for (Patient p : queue) {
            if (line.length() > 0) line.append(", ");
            line.append(p.name());
        }
        System.out.println(line);
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class Main {
    static final class Patient {
        private final String name;
        private final int urgency;
        private final int age;
        Patient(String name, int urgency, int age) {
            this.name = name;
            this.urgency = urgency;
            this.age = age;
        }
        String name() { return name; }
        int urgency() { return urgency; }
        int age() { return age; }
    }

    static final Comparator<Patient> ORDER =
            Comparator.comparingInt(Patient::urgency).reversed()
                    .thenComparing(Patient::age, Comparator.reverseOrder())
                    .thenComparing(Patient::name);

    public static void main(String[] args) {
        List<Patient> queue = new ArrayList<>();
        queue.add(new Patient("Назар", 2, 30));
        queue.add(new Patient("Дарина", 5, 41));
        queue.add(new Patient("Борис", 2, 67));
        queue.add(new Patient("Галина", 5, 41));
        queue.add(new Patient("Лев", 5, 8));

        queue.sort(ORDER);
        StringBuilder line = new StringBuilder();
        for (Patient p : queue) {
            if (line.length() > 0) line.append(", ");
            line.append(p.name());
        }
        System.out.println(line);
    }
}
```
```output
Галина, Дарина, Лев, Борис, Назар
```
:::

## Підсумок

- `compareTo` і `compare` повертають від'ємне число, нуль або додатне; важить лише знак.
- Порівнюйте через `Integer.compare` та подібні методи. Віднімання ламається від переповнення.
- `Comparable` вбудовує в клас один природний порядок, `Comparator` описує будь-який інший іззовні й збирається з `comparing`, `thenComparing`, `reversed`, `nullsLast`.
- Сортування об'єктів стабільне: рівні елементи зберігають взаємний порядок.
- `TreeSet` і `TreeMap` вважають дублікатом усе, для чого порівняння дало нуль, і не питають `equals`.
- Для абеткового порядку, призначеного людям, беріть `Collator`.

У наших прикладах кілька разів промайнув `Integer` там, де ми звикли до `int`. Настав час розібратися, хто це такий і скільки він коштує.
