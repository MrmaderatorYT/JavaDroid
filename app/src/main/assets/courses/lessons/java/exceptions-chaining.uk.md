# Ланцюги причин і читання stack trace

О третій ночі приходить сповіщення: сервіс упав. У журналі одне повідомлення:

```java run jvm throws
public class Main {
    static int readPort(String line) {
        return Integer.parseInt(line.substring(5));
    }

    static void start() {
        try {
            int port = readPort("port=80O0");
            System.out.println("слухаю порт " + port);
        } catch (RuntimeException e) {
            throw new IllegalStateException("сервіс не запустився");
        }
    }

    public static void main(String[] args) {
        start();
    }
}
```
```output
Exception in thread "main" java.lang.IllegalStateException: сервіс не запустився
	at Main.start(Main.java:11)
	at Main.main(Main.java:16)
```

Не запустився. А чому? Порт зайнятий? Файл не знайшли? Мережі немає? Відповідь *була*: виняток, який упіймали на рядку 10, знав усе аж до зайвої літери `O` у числі. Але обробник створив новий виняток, а старий викинув. Це одна з найдорожчих помилок у роботі з винятками, хоча виглядає вона цілком охайно.

## Зберегти причину

Виправлення займає три символи. Більшість винятків загального призначення має конструктор із другим параметром, **причиною** (cause):

```java run jvm throws
public class Main {
    static int readPort(String line) {
        return Integer.parseInt(line.substring(5));
    }

    static void start() {
        try {
            int port = readPort("port=80O0");
            System.out.println("слухаю порт " + port);
        } catch (RuntimeException e) {
            throw new IllegalStateException("сервіс не запустився", e);
        }
    }

    public static void main(String[] args) {
        start();
    }
}
```
```output
Exception in thread "main" java.lang.IllegalStateException: сервіс не запустився
	at Main.start(Main.java:11)
	at Main.main(Main.java:16)
Caused by: java.lang.NumberFormatException: For input string: "80O0"
	at java.base/java.lang.NumberFormatException.forInputString(NumberFormatException.java:67)
	at java.base/java.lang.Integer.parseInt(Integer.java:662)
	at java.base/java.lang.Integer.parseInt(Integer.java:778)
	at Main.readPort(Main.java:3)
	at Main.start(Main.java:8)
	... 1 more
```

Тепер звіт складається з двох частин. Верхня розповідає, *що це означає* для програми, нижня, після слів `Caused by`, — *чому так сталося*. Літеру `O` замість нуля видно неозброєним оком. (Номери рядків усередині бібліотеки у вас можуть бути іншими, вони залежать від версії Java.)

Виняток із причиною — це вузол зв'язаного списку, який ми щойно будували в розділі про generics. Кожен зберігає посилання на попередній:

```text
IllegalStateException           NumberFormatException
┌──────────────────────┐        ┌───────────────────────┐
│ сервіс не запустився │  cause │ For input string:     │
│ трасування з start() │ ─────▶ │ "80O0"                │
└──────────────────────┘        │ трасування з readPort │
                                └───────────────────────┘
```

Ланка може мати свою причину, та ще одну, і ланцюжок із чотирьох-п'яти винятків у великій програмі — звична річ.

## Навіщо взагалі обгортати

Чому б не дати `NumberFormatException` спокійно полетіти вгору? Іноді саме так і варто. Але подивіться на це очима того, хто викликає метод. Екран профілю просить у сховища дані користувача, і раптом йому прилітає `FileNotFoundException`. Звідки екранові знати про якісь файли? А якщо завтра профілі переїдуть у базу даних, прилітатиме `SQLException`, і доведеться переписувати всі екрани.

Кожен шар програми говорить своєю мовою. Тому на **межі шарів** виняток *перекладають*: ловлять подробицю нижнього рівня й кидають виняток мовою верхнього, зберігаючи першу причиною.

```java run
import java.io.*;

public class Main {
    static class ProfileException extends RuntimeException {
        ProfileException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    // нижній шар: знає про файли
    static String readFile(String name) throws IOException {
        throw new FileNotFoundException(name);
    }

    // середній шар: знає про профілі
    static String loadProfile(int id) {
        try {
            return readFile("user-" + id + ".json");
        } catch (IOException e) {
            throw new ProfileException("профіль " + id + " недоступний", e);
        }
    }

    // верхній шар: знає про користувача
    public static void main(String[] args) {
        try {
            System.out.println(loadProfile(7));
        } catch (ProfileException e) {
            System.out.println("На екрані: спробуйте пізніше");
            for (Throwable t = e; t != null; t = t.getCause()) {
                System.out.println("  у журнал: " + t);
            }
        }
    }
}
```
```output
На екрані: спробуйте пізніше
  у журнал: Main$ProfileException: профіль 7 недоступний
  у журнал: java.io.FileNotFoundException: user-7.json
```

Екран знає лише про `ProfileException`, а розробник бачить увесь ланцюжок. Заразом ми додали те, чого нижній шар знати не міг: *чий* профіль завантажували. Це і є корисне обгортання: нова ланка має приносити **нові відомості**. Якщо вона каже тільки `new RuntimeException(e)`, то краще б її не було. Єдине виправдання для такого запису — перетворити перевірюваний виняток на неперевірюваний, і для `IOException` на це є окремий клас `UncheckedIOException`.

> [!NOTE]
> Обгортайте на межах, а не на кожному методі. Якщо кожен із десяти рівнів додасть своє «не вдалося», вийде трасування на три екрани, у якому корисний тільки перший і останній рядок.

:::quiz
Який із записів у `catch (IOException e)` збереже найбільше користі для того, хто читатиме журнал?
- [ ] `throw new ReportException(e.getMessage());`
- [ ] `throw new RuntimeException(e);`
- [x] `throw new ReportException("звіт за " + month, e);`
- [ ] `e.printStackTrace(); throw new ReportException("звіт");`
! Третій додає контекст (який місяць) і зберігає причину з її трасуванням. Перший узяв лише текст, а тип і місце загубив. Другий зберіг причину, але нічого не додав. Четвертий надрукував першопричину окремо від нового винятку: у журналі, де пишуть десятки потоків, зв'язати їх між собою буде важко.
:::

## Трасування з кількох частин

Навчімося читати довгий звіт. Ось типовий, з двома `Caused by`:

```text
IllegalStateException: екран не відкрився
    at app.Screen.open(Screen.java:31)          ┐
    at app.Main.main(Main.java:12)              │ наслідок
Caused by: ProfileException: профіль 7
    at app.Store.load(Store.java:58)            ┐
    at app.Screen.open(Screen.java:27)          │ пояснення
    ... 1 more
Caused by: FileNotFoundException: user-7.json
    at app.Disk.read(Disk.java:19)              ┐
    at app.Store.load(Store.java:55)            │ корінь
    ... 2 more
```

**Першопричина внизу.** Читати починайте з *останнього* `Caused by`: його клас, повідомлення й перший кадр вашого коду найчастіше дають відповідь. Потім підніміться вище, щоб зрозуміти, до чого це призвело.

**Рядок `... 2 more` нічого не приховує.** Нижні кадри причини збігаються з нижніми кадрами наслідку, адже `main` і `open` у них спільні. JVM не повторює їх, а лише рахує. Потрібен повний шлях — допишіть подумки останні два рядки попередньої частини.

У `Screen.open` номери різні: 27 і 31. Помилки тут немає. На рядку 27 стоїть виклик `load`, а на рядку 31, у `catch`, створено новий виняток.

> [!TIP]
> Трапляється назва методу на кшталт `lambda$main$0` або клас `Main$1`. Перше — тіло лямбди в методі `main`, друге — перший анонімний клас усередині `Main`. А якщо в трасуванні з телефона стоять класи `a.b.c`, застосунок зібрано з обфускацією, і назви відновлюють за файлом відповідностей (mapping), який створюється під час збирання. Зберігайте його для кожного випуску.

### Дістати першопричину програмно

Іноді корінь потрібен і самій програмі: скажімо, показати «немає мережі», хоч скільки разів той `ConnectException` обгорнули. Проходимо ланцюжок до кінця:

```java run
import java.io.IOException;

public class Main {
    static Throwable rootCause(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t;
    }

    public static void main(String[] args) {
        Exception disk = new IOException("диск від'єднано");
        Exception store = new IllegalStateException("сховище", disk);
        Exception screen = new RuntimeException(store);

        System.out.println(screen.getMessage());
        System.out.println(rootCause(screen).getMessage());
        System.out.println(rootCause(disk) == disk);
    }
}
```
```output
java.lang.IllegalStateException: сховище
диск від'єднано
true
```

Перший рядок цікавий: для `new RuntimeException(cause)` без тексту повідомленням стає `cause.toString()`. Звідси й відомі «матрьошки» в журналах, де назви класів повторюються по кілька разів.

Чи може ланцюжок замкнутися в кільце? Причиною самого себе виняток зробити не дадуть. А от скласти кільце з двох за допомогою `initCause` можна, і тоді наш цикл не закінчиться. У бібліотечному коді це враховують. У вашій програмі такого майже напевно не трапиться.

### initCause: коли конструктора немає

Деякі старі класи створили ще до появи причин (вона прийшла в Java 1.4), і конструктора з `cause` у них нема, наприклад у `NumberFormatException`. Для них лишили метод `initCause`:

```java
var failure = new NumberFormatException("рядок 12: '80O0'");
failure.initCause(e);
throw failure;
```

Викликати його можна один раз. Якщо причину вже встановлено, він кине `IllegalStateException`: історію не переписують.

## Куди подіти трасування

У тисячах прикладів з інтернету `catch` закінчується рядком `e.printStackTrace()`. Він друкує звіт у `System.err` і ніби виконує свою роботу. Для навчальної програми цього досить, а для справжньої є три заперечення: на сервері `System.err` може ніхто не читати, рядки з різних потоків перемішуються, і вимкнути або відфільтрувати таке повідомлення не можна.

У робочих програмах винятки віддають **журналу** (logger): `log.error("звіт за " + month, e)` на сервері або `Log.e("Report", "звіт за " + month, e)` на Android. Виняток передають окремим останнім аргументом, а не приклеюють до тексту. Порівняйте, що збереже кожен спосіб:

```java run
import java.io.*;

public class Main {
    static void risky() {
        throw new IllegalStateException("черга зупинена");
    }

    public static void main(String[] args) {
        try {
            risky();
        } catch (IllegalStateException e) {
            System.out.println("1) " + e.getMessage());
            System.out.println("2) " + e);

            StringWriter text = new StringWriter();
            e.printStackTrace(new PrintWriter(text));
            boolean full = text.toString().contains("risky");
            System.out.println("3) повне трасування: " + full);
        }
        System.out.println("4) " + new NullPointerException().getMessage());
    }
}
```
```output
1) черга зупинена
2) java.lang.IllegalStateException: черга зупинена
3) повне трасування: true
4) null
```

Найгірший тут `getMessage()`: він губить і тип, і місце, а для винятків без повідомлення видає просто `null`. Рядок `помилка: null` у журналі вартий рівно нічого.

І ще одне правило: **або записуйте в журнал, або кидайте далі, але не обидва разом**. Якщо кожен рівень і записує, і кидає, та сама помилка з'явиться в журналі п'ять разів, і ви шукатимете п'ять різних проблем. Записує той, хто виняток *остаточно* обробив.

:::quiz
У звіті є `Caused by: java.net.ConnectException: Connection refused`, а в кінці цієї частини `... 14 more`. Що означає останній рядок?
- [ ] Сталося ще 14 винятків, яких не показано
- [x] Ще 14 кадрів збігаються з кінцем трасування, надрукованого вище
- [ ] З'єднання намагалися встановити ще 14 разів
- [ ] JVM обрізала трасування, бо воно завелике
! Причина й наслідок виникли в одному потоці, тож нижня частина стеку в них спільна. Щоб не друкувати ті самі рядки двічі, їх лише рахують. Нічого не втрачено: вони є в попередній частині звіту.
:::

## Подивитися на стек без винятку

Іноді стек цікавий і тоді, коли нічого не зламалося: журнал хоче знати, з якого методу його викликали. Колись для цього створювали виняток і читали `getStackTrace()`. Це марнотратно, бо записується *весь* стек, навіть якщо потрібен один кадр. У Java 9 з'явився `StackWalker`, який показує кадри по одному, починаючи з поточного:

```java run jvm
public class Main {
    static void checkout() { pay(); }
    static void pay() { audit(); }

    static void audit() {
        StackWalker.getInstance().forEach(frame ->
                System.out.println(frame.getMethodName()
                        + ", рядок " + frame.getLineNumber()));
    }

    public static void main(String[] args) {
        checkout();
    }
}
```
```output any
audit, рядок 6
pay, рядок 3
checkout, рядок 2
main, рядок 12
```

Код `frame -> …` — знову лямбда: дія, яку виконають для кожного кадру. Перед вами той самий стек, який ми малювали в уроці про розкручування, тільки цього разу програма малює його сама. У JavaDroid під вашим `main` видно ще два кадри, `runMain` і `main`: це код застосунку, який запустив програму. На Android `StackWalker` доступний починаючи з Android 14, тому там частіше трапляється старий спосіб: `Thread.currentThread().getStackTrace()`.

> [!DEEP]
> Буває, що сервер під навантаженням пише в журнал `NullPointerException` зовсім **без** трасування. Це не пошкоджений журнал. Коли та сама вбудована перевірка в гарячому коді кидає виняток дуже багато разів, HotSpot починає віддавати заздалегідь створений об'єкт без кадрів, щоб не марнувати час. Повний звіт був серед *перших* таких записів, тож гортайте журнал назад. Вимикає цю поведінку прапорець `-XX:-OmitStackTraceInFastThrow`.

:::exercise Знайти винного в ланцюжку
Екран хоче показати особливе повідомлення, якщо десь у ланцюжку причин є `SocketTimeoutException`, хоч як глибоко її сховали. Напишіть узагальнений метод `findCause(t, type)`, який повертає **перший** виняток заданого типу в ланцюжку, починаючи із самого `t`, або `null`, якщо такого немає. Нащадки типу теж підходять.

Програма має надрукувати `15 секунд без відповіді`, потім `немає`, потім `сховище`.

@hint Тип передають токеном: `static <T extends Throwable> T findCause(Throwable t, Class<T> type)`.
@hint Обходьте ланцюжок циклом `for (Throwable c = t; c != null; c = c.getCause())`.
@hint Замість `instanceof` — `type.isInstance(c)`, а повертати `type.cast(c)`.

```java starter
import java.io.*;
import java.net.SocketTimeoutException;

public class Main {
    static <T extends Throwable> T findCause(Throwable t, Class<T> type) {
        return null;   // TODO
    }

    public static void main(String[] args) {
        Exception timeout =
                new SocketTimeoutException("15 секунд без відповіді");
        Exception store = new IllegalStateException("сховище", timeout);
        Exception screen = new RuntimeException("екран", store);

        IOException network = findCause(screen, IOException.class);
        System.out.println(network == null ? "немає" : network.getMessage());

        var number = findCause(screen, NumberFormatException.class);
        System.out.println(number == null ? "немає" : number.getMessage());

        var state = findCause(screen, IllegalStateException.class);
        System.out.println(state == null ? "немає" : state.getMessage());
    }
}
```
```java solution
import java.io.*;
import java.net.SocketTimeoutException;

public class Main {
    static <T extends Throwable> T findCause(Throwable t, Class<T> type) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (type.isInstance(c)) return type.cast(c);
        }
        return null;
    }

    public static void main(String[] args) {
        Exception timeout =
                new SocketTimeoutException("15 секунд без відповіді");
        Exception store = new IllegalStateException("сховище", timeout);
        Exception screen = new RuntimeException("екран", store);

        IOException network = findCause(screen, IOException.class);
        System.out.println(network == null ? "немає" : network.getMessage());

        var number = findCause(screen, NumberFormatException.class);
        System.out.println(number == null ? "немає" : number.getMessage());

        var state = findCause(screen, IllegalStateException.class);
        System.out.println(state == null ? "немає" : state.getMessage());
    }
}
```
```output
15 секунд без відповіді
немає
сховище
```
:::

## Підсумок

- Кидаєте новий виняток у `catch` — передавайте старий причиною: `new X("контекст", e)`. Без цього першопричина зникає назавжди.
- Обгортають на межах шарів, щоб перекласти подробиці мовою верхнього рівня, і щоразу додають щось нове.
- У довгому звіті спершу дивіться на останній `Caused by`. Рядок `... n more` лише скорочує повтори.
- У журнал передають сам виняток, а не `getMessage()`. Записує той, хто обробив остаточно.
- `StackWalker` показує стек без створення винятку.

Тепер ми вміємо кидати, ловити й не губити подробиць. Лишилося велике запитання: *де* в програмі мають стояти обробники? І що станеться з винятком, якого не спіймав ніхто?
