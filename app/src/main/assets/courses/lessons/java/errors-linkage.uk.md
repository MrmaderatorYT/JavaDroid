# Помилки завантаження та зв'язування класів

Програма скомпілювалася без жодного попередження. Пройшла тести. Ви віддали її товаришеві, він запустив і надіслав знімок екрана:

```text
Exception in thread "main" java.lang.NoSuchMethodError:
    'java.lang.String com.example.Report.title()'
```

Як це «немає методу»? Компілятор перевіряє такі речі найпершими! Перевіряє, але на *вашому* комп'ютері та з *вашою* версією бібліотеки. А в товариша лежить інша.

У Java програма не склеюється в один файл назавжди. Класи живуть нарізно, посилаються один на одного **за іменами**, і JVM з'єднує їх у мить першого використання. Це дає величезну гнучкість: можна оновити одну бібліотеку, не чіпаючи решти. І є ціна: частини можуть не зійтися. Коли таке стається, ви бачите `LinkageError` або когось із його родичів.

## Що відбувається до першого виклику

Шлях класу від файла до роботи має три етапи:

```text
завантаження ─► зв'язування ─────────► ініціалізація
знайти байти    перевірити байткод,    виконати static-поля
і прочитати     знайти за іменами      і static-блоки
                інші класи й методи
     │                │                      │
ClassNotFound…   VerifyError            ExceptionInInit…
NoClassDef…      NoSuchMethodError
Unsupported…
```

Усе це робиться **ліниво**. JVM не шукає клас, доки він справді не знадобиться. Тому програма з відсутньою частиною може бадьоро працювати пів дня, аж поки хтось не натисне кнопку «Друк». Докладно цей механізм розберемо в розділі про JVM, а тут навчимося читати його скарги.

## ClassNotFoundException: просили за іменем

Почнімо з пари, яку плутають найчастіше. Перша — `ClassNotFoundException`. Це перевірюваний *виняток*, не `Error`. Він виникає, коли програма сама просить знайти клас за назвою, записаною в рядку:

```java run
String[] names = {"java.util.ArrayList", "com.example.Ghost"};
for (String name : names) {
    try {
        Class<?> type = Class.forName(name);
        System.out.println("є: " + type.getSimpleName());
    } catch (ClassNotFoundException e) {
        System.out.println("немає: " + name);
    }
}
```
```output
є: ArrayList
немає: com.example.Ghost
```

Назва в рядку — це дані: з конфігурації, від користувача, із списку плагінів. Її могли написати з помилкою. Компілятор перевірити рядок не може, отже, ситуація передбачувана, і вас змушують її обробити.

## NoClassDefFoundError: обіцяли, а немає

Друга з пари — `NoClassDefFoundError`. Тут ніхто нічого не шукав за рядком. У коді стояло звичайне `new Printer()`, компілятор цей клас *бачив*, а під час виконання він зник.

Влаштуймо таку пропажу навмисно. Для цього напишемо маленький завантажувач класів, який удає, ніби класу `Printer` на диску немає. Деталі завантажувача зараз неважливі, дивіться на метод `main` і на вивід.

```java run jvm
import java.io.IOException;
import java.io.InputStream;

public class Main {
    public static class Printer {
        public void print(String text) { System.out.println(text); }
    }

    public static class Office implements Runnable {
        public void run() {
            System.out.println("офіс відчинено");
            new Printer().print("звіт");
        }
    }

    /** Сам завантажує Office, а про Printer каже "немає". */
    static class Forgetful extends ClassLoader {
        Forgetful() { super(Main.class.getClassLoader()); }

        @Override
        protected Class<?> loadClass(String name, boolean resolve)
                throws ClassNotFoundException {
            if (name.endsWith("$Printer")) {
                throw new ClassNotFoundException(name);
            }
            if (!name.endsWith("$Office")) {
                return super.loadClass(name, resolve);
            }
            String file = name.replace('.', '/') + ".class";
            try (InputStream in = getResourceAsStream(file)) {
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Class<?> type = new Forgetful().loadClass("Main$Office");
        Runnable office =
                (Runnable) type.getDeclaredConstructor().newInstance();
        try {
            office.run();
        } catch (NoClassDefFoundError e) {
            System.out.println(e);
            System.out.println("причина: " + e.getCause());
        }
    }
}
```
```output
офіс відчинено
java.lang.NoClassDefFoundError: Main$Printer
причина: java.lang.ClassNotFoundException: Main$Printer
```

Офіс відчинився! Клас `Office` завантажено, метод `run` почав працювати, і лише коли дійшло до принтера, усе впало. Ось вона, лінивість у дії. А в причині видно, що JVM усередині робила той самий пошук, і він закінчився `ClassNotFoundException`.

| | `ClassNotFoundException` | `NoClassDefFoundError` |
|---|---|---|
| Рід | перевірюваний виняток | `Error`, нащадок `LinkageError` |
| Хто шукав | ваш код, за рядком | JVM, за посиланням у байткоді |
| Під час компіляції | клас міг і не існувати | клас був |
| Типова причина | хибна назва, немає драйвера | забули покласти `.jar` поруч із програмою |

У повідомленнях `NoClassDefFoundError` часто бачать імена зі скісними рисками: `com/example/Printer`. Так класи звуться всередині байткоду.

:::quiz
Програму скомпілювали з бібліотекою `charts.jar`, а запустили без неї. Коли виникне помилка?
- [ ] Одразу під час запуску, ще до `main`
- [x] Коли виконання вперше дійде до коду, якому потрібен клас із `charts.jar`
- [ ] Ніколи: компілятор вбудував потрібні класи в програму
- [ ] Під час наступної компіляції
! Класи шукають ліниво, тому програма без діаграм може працювати, доки ніхто не відкриє сторінку з діаграмою. Точна мить залежить від JVM: вона має право зв'язати клас трохи раніше, але не зобов'язана. Компілятор чужі класи в програму не вбудовує, він записує лише їхні імена.
:::

## Помилка, що змінює обличчя

Наступна історія варта того, щоб її запам'ятати: на ній губили цілі дні. Клас читає налаштування у статичному полі, а налаштування зіпсовані.

```java run jvm
public class Main {
    static class Config {
        static final int PORT = Integer.parseInt("80a80");

        static int port() { return PORT; }
    }

    public static void main(String[] args) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                System.out.println(Config.port());
            } catch (LinkageError e) {
                System.out.println(attempt + ": " + e);
                System.out.println("   причина: " + e.getCause());
            }
        }
    }
}
```
```output
1: java.lang.ExceptionInInitializerError
   причина: java.lang.NumberFormatException: For input string: "80a80"
2: java.lang.NoClassDefFoundError: Could not initialize class Main$Config
   причина: java.lang.ExceptionInInitializerError: Exception java.lang.NumberFormatException: For input string: "80a80" [in thread "main"]
```

Перше звернення запускає ініціалізацію класу. Вона падає з винятком, і JVM загортає його в `ExceptionInInitializerError`. Загортає тому, що звернутися до класу можна звідки завгодно, і той код поняття не має ні про які числа.

Після цього клас позначено **назавжди зіпсованим**. Ініціалізація за специфікацією відбувається один раз, другої спроби не буде. Кожне наступне звернення дає вже інший клас помилки: `NoClassDefFoundError: Could not initialize class`. Хоча файл класу на місці!

А тепер уявіть журнал сервера. Перша помилка сталася вночі й загубилася серед тисяч рядків, або її хтось проковтнув. Уранці ви бачите сотні `NoClassDefFoundError` і шукаєте загублений `.jar`, якого ніхто не губив.

> [!TIP]
> Побачили слова `Could not initialize class` — не шукайте файл. Гортайте журнал назад до *першого* `ExceptionInInitializerError`. З Java 18 (а також у свіжих оновленнях Java 17) HotSpot допомагає: перша причина збережена й показана в `getCause()`, як у нашому виводі.

Мораль для автора класу: у статичних полях не варто робити того, що може не вдатися. Читати файли, розбирати чужі дані, відкривати з'єднання краще у звичайному методі, де можна кинути зрозумілий виняток і спробувати ще раз.

## NoSuchMethodError: конфлікт версій

Повернімося до знімка екрана з початку уроку. Компілятор, побачивши `report.title()`, записує у байткод повну прикмету методу: клас `Report`, назва `title`, без параметрів, повертає `String`. Це текст, а не адреса. Під час виконання JVM бере `Report`, який *є*, і шукає в ньому рівно такий метод.

Його може не бути з кількох причин:

- запущено старішу версію бібліотеки, де методу ще немає;
- у новішій версії його перейменували або прибрали;
- **змінили тип результату** чи параметра: був `int size()`, став `long size()`.

Остання причина дивує найбільше. У вихідному коді `long total = list.size();` працює з обома варіантами. Але в байткоді тип результату входить до прикмети методу, тож стара програма шукає `size()` з `int` і не знаходить. Досить перекомпілювати, і все запрацює без жодної правки. Кажуть, що така зміна **сумісна за вихідним кодом, але несумісна за двійковим**.

У великих проєктах конфлікт виникає сам собою. Ваш застосунок потребує бібліотек А і Б, обидві користуються В, але А розраховує на В 1.0, а Б — на В 2.0. На шляху до класів буде лише одна версія, і комусь не пощастить:

```text
застосунок ─┬─► А ──► В 1.0  ┐
            │                 ├─ лишиться одна
            └─► Б ──► В 2.0  ┘
```

Інструменти збирання на кшталт Gradle вміють показати це дерево й обрати версію. Поруч із `NoSuchMethodError` у родині є `NoSuchFieldError`, `AbstractMethodError` (клас не реалізує методу, який з'явився в новій версії інтерфейсу) та `IncompatibleClassChangeError` (був клас, став інтерфейс). Діагноз у всіх однаковий: *скомпільовано з одним, запущено з іншим*.

:::quiz
Після оновлення бібліотеки до версії 3.0 програма падає з `NoSuchMethodError: 'int com.lib.Box.size()'`. У документації 3.0 метод `size()` є. Яке пояснення найімовірніше?
- [ ] Метод став приватним, і програма забула викликати `setAccessible`
- [ ] Документація бреше
- [ ] JVM пошкодила кеш класів, треба її перевстановити
- [x] У 3.0 метод повертає інший тип, а програму не перекомпілювали
! Повідомлення шукає саме `int size()`. Якщо тепер метод повертає `long`, то для байткоду це *інший* метод. Перекомпіляція з новою бібліотекою оновить посилання. Приватний метод дав би іншу помилку, `IllegalAccessError`.
:::

## UnsupportedClassVersionError: JVM відстала

Кожен файл `.class` починається з магічного числа `CA FE BA BE` (читається «cafe babe», жарт творців Java), а за ним стоїть версія формату. Старший номер версії росте на одиницю з кожним випуском Java. JVM читає всі старіші формати, а новіші чемно відхиляє:

```text
UnsupportedClassVersionError: Main has been compiled by a more
recent version of the Java Runtime (class file version 65.0),
this version of the Java Runtime only recognizes class file
versions up to 61.0
```

Перекласти це легко, знаючи одну формулу: **версія Java = номер − 44**. Тут клас зібрано для Java 21, а запускають його на Java 17.

| Номер | Java | Номер | Java |
|---|---|---|---|
| 52 | 8 | 65 | 21 |
| 55 | 11 | 69 | 25 |
| 61 | 17 | 70 | 26 |

Подивімося на власний клас. Він лежить поруч, і його можна прочитати, як звичайні байти:

```java run jvm
import java.io.DataInputStream;
import java.io.IOException;

public class Main {
    public static void main(String[] args) throws IOException {
        try (DataInputStream in = new DataInputStream(
                Main.class.getResourceAsStream("Main.class"))) {
            int magic = in.readInt();
            int minor = in.readUnsignedShort();
            int major = in.readUnsignedShort();
            System.out.println(Integer.toHexString(magic));
            System.out.println("формат " + major + "." + minor
                    + " → Java " + (major - 44));
        }
    }
}
```
```output any
cafebabe
формат 65.0 → Java 21
```

Виправити можна з двох боків: оновити JVM на машині, де програму запускають, або зібрати її для старішої версії прапорцем `javac --release 17`. Прапорець робить більше, ніж `-target`: він ще й не дасть скористатися методами бібліотеки, яких у Java 17 не було.

> [!NOTE]
> На Android файли `.class` до пристрою не потрапляють: інструмент D8 перетворює їх на власний формат DEX. Тому `UnsupportedClassVersionError` ви там не зустрінете. Його роль грає `NoSuchMethodError`, коли застосунок викликає метод, доданий у новішій версії системи, ніж та, що на телефоні.

## Рідкісні гості

**`VerifyError`.** Перед використанням JVM перевіряє байткод: чи не береться зі стеку операндів більше, ніж туди поклали, чи не підсовують число замість посилання. Справний компілятор Java такого не видає. Якщо ви бачите `VerifyError`, байткод найчастіше хтось *переробив* після компілятора: обфускатор, генератор проксі, інструмент збирання. Зрідка винен знайомий нам конфлікт версій: бібліотека змінила предків класу, і старий байткод перестав сходитися за типами. Шукайте там, а не у своєму коді.

**`UnsatisfiedLinkError`.** Методи зі словом `native` написані іншою мовою, зазвичай C чи C++, і лежать в окремій бібліотеці (`.so` на Android і Linux, `.dll` на Windows). Якщо бібліотеки немає або в ній немає потрібної функції, виклик не має куди потрапити:

```java run jvm
public class Main {
    static native int fastAdd(int a, int b);

    public static void main(String[] args) {
        try {
            System.out.println(fastAdd(2, 2));
        } catch (UnsatisfiedLinkError e) {
            System.out.println("немає реалізації: " + e.getMessage());
            System.out.println("запасний варіант: " + (2 + 2));
        }
    }
}
```
```output
немає реалізації: 'int Main.fastAdd(int, int)'
запасний варіант: 4
```

Найчастіша причина на телефоні — бібліотеку зібрали не для того процесора: для `x86_64` емулятора, а не для `arm64-v8a` справжнього пристрою.

Приклад показує й один із небагатьох випадків, коли ловити `LinkageError` доречно: частина програми *необов'язкова*, і запасний варіант є. Так роблять бібліотеки, які пробують швидку реалізацію, а якщо не вийшло, беруть повільну.

:::exercise Яка це Java
Допишіть метод `describe`, що приймає перші вісім байтів файла й повертає:

- `не клас`, якщо перші чотири байти — не `CA FE BA BE`;
- інакше рядок `Java N`, де N обчислено з номера версії. Старший номер — це два останні байти, старший байт іде першим;
- якщо номер менший за 49, замість `Java N` поверніть `дуже стара Java`.

@hint Байт у Java знаковий: `(byte) 0xCA` — від'ємне число. Щоб порівняти, зробіть `data[0] & 0xFF`.
@hint Двобайтове число: `((data[6] & 0xFF) << 8) | (data[7] & 0xFF)`.
@hint Версія Java — це номер мінус 44.

```java starter
public class Main {
    static String describe(byte[] data) {
        return "?";   // TODO
    }

    static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }
        return result;
    }

    public static void main(String[] args) {
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 65)));
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 52)));
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 3, 0, 45)));
        System.out.println(describe(
                bytes(0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 65)));
    }
}
```
```java solution
public class Main {
    static final int[] MAGIC = {0xCA, 0xFE, 0xBA, 0xBE};

    static String describe(byte[] data) {
        for (int i = 0; i < MAGIC.length; i++) {
            if ((data[i] & 0xFF) != MAGIC[i]) return "не клас";
        }
        int major = ((data[6] & 0xFF) << 8) | (data[7] & 0xFF);
        if (major < 49) return "дуже стара Java";
        return "Java " + (major - 44);
    }

    static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }
        return result;
    }

    public static void main(String[] args) {
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 65)));
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 52)));
        System.out.println(describe(
                bytes(0xCA, 0xFE, 0xBA, 0xBE, 0, 3, 0, 45)));
        System.out.println(describe(
                bytes(0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 65)));
    }
}
```
```output
Java 21
Java 8
дуже стара Java
не клас
```
:::

## Підсумок

- Класи з'єднуються за іменами під час виконання й ліниво, тому невідповідність може виявитися через години роботи.
- `ClassNotFoundException` — клас шукав ваш код за рядком; `NoClassDefFoundError` — клас був під час компіляції, а тепер його немає.
- Виняток у статичній ініціалізації спершу дає `ExceptionInInitializerError`, а потім завжди `NoClassDefFoundError: Could not initialize class`. Причину шукайте в першому.
- `NoSuchMethodError` і родичі означають, що скомпілювали з однією версією бібліотеки, а запустили з іншою.
- Номер формату класу мінус 44 — це версія Java.

Досі `Error` кидала JVM. В останньому уроці розділу кидатимемо його самі: навмисно, рано і з користю.
