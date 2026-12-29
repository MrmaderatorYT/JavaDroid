# Діагностика: jcmd, JFR, дампи

Третя ночі. Телефон вібрує: «Сайт гальмує». Процес живий, помилок у журналі немає, процесор завантажений на 4 відсотки. На вашій машині все літає. Що робити?

Найгірше, що можна зробити, — почати вгадувати. Перезапустити (проблема зникне разом з усіма доказами), збільшити пам'ять, переписати підозрілий метод. Лікар не призначає ліків, доки не подивиться на аналізи. JVM здає аналізи охоче: вона створена так, щоб її можна було роздивитися *під час роботи*, без зупинки й без зміни коду. У цьому уроці навчимося їх читати.

## Набір інструментів

Разом із JDK на комп'ютері встановлено набір команд. Кожна звертається до вже запущеного процесу за його номером (pid):

| Запитання | Команда |
|---|---|
| Які Java-процеси є на машині? | `jps -l` |
| Що зараз роблять потоки? | `jcmd <pid> Thread.print` або `jstack <pid>` |
| Яких об'єктів у купі найбільше? | `jcmd <pid> GC.class_histogram` |
| Дай повний знімок купи | `jcmd <pid> GC.heap_dump файл.hprof` або `jmap` |
| З якими параметрами запущено? | `jcmd <pid> VM.flags`, `VM.command_line` |
| Запиши все, що відбувається, за хвилину | `jcmd <pid> JFR.start duration=60s filename=a.jfr` |
| А що ще ти вмієш? | `jcmd <pid> help` |

Запам'ятайте одну: **`jcmd`**. Вона поступово замінила решту, а `help` нагадає забуте. `jps`, `jstack` і `jmap` ви зустрічатимете в старіших статтях.

У JavaDroid цих команд немає: вбудована JVM містить лише те, що потрібно для виконання програм. Зате майже все те саме можна спитати *зсередини*, з Java-коду. Так ми й робитимемо, а поруч розглядатимемо, що ви побачите на сервері.

## Дамп потоків

Сайт гальмує, а процесор вільний. Отже, потоки не працюють, а *чекають*. Чого? На це відповідає **дамп потоків** (thread dump): фотографія стеків усіх потоків в одну мить. Ось уривок справжнього, з якого прибрано зайве:

```text
"price-updater" #25 daemon prio=5 cpu=0.06ms elapsed=1.89s
   java.lang.Thread.State: TIMED_WAITING (sleeping)
        at java.lang.Thread.sleep(java.base/Thread.java:540)
        at Shop.refresh(Shop.java:4)
        - locked <0x0000000787f178b0>

"http-1" #26 daemon prio=5 cpu=0.06ms elapsed=1.78s
   java.lang.Thread.State: BLOCKED (on object monitor)
        at Shop.price(Shop.java:5)
        - waiting to lock <0x0000000787f178b0>
```

Читаємо по черзі:

1. **Ім'я потоку.** Ось чому потокам варто давати змістовні імена: `http-1` каже все, `Thread-37` не каже нічого.
2. **`cpu` і `elapsed`.** Потік живе майже дві секунди, а працював 0,06 мілісекунди. Він чекає.
3. **Стан.** `BLOCKED` означає, що потік стоїть під дверима монітора.
4. **Стек, згори вниз.** Верхній рядок — те, що відбувається просто зараз. Шукайте перший рядок *вашого* коду.
5. **Адреси замків.** `http-1` чекає на `0x…78b0`. Знайдіть, хто його взяв: `locked <0x…78b0>` у потоці `price-updater`, який із замком у руках спить.

Діагноз готовий: оновлювач цін тримає замок під час повільної операції. Детективна робота зводиться до того, щоб поєднати дві однакові адреси.

Те саме зробимо програмно. `ThreadMXBean` знає про кожен потік стан, замок і його власника:

```java run jvm
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.concurrent.CountDownLatch;

public class Main {
    static final Object PRICES = new Object();
    static final CountDownLatch locked = new CountDownLatch(1);
    static final CountDownLatch answer = new CountDownLatch(1);

    static void refresh() {
        synchronized (PRICES) {
            locked.countDown();
            try {
                answer.await();        // повільна мережа
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    static void price() {
        synchronized (PRICES) { }
    }

    public static void main(String[] args) throws Exception {
        Thread updater = new Thread(Main::refresh, "price-updater");
        updater.start();
        locked.await();
        Thread http = new Thread(Main::price, "http-1");
        http.start();
        while (http.getState() != Thread.State.BLOCKED) Thread.sleep(5);

        var threads = ManagementFactory.getThreadMXBean();
        ThreadInfo info = threads.getThreadInfo(http.threadId(), 10);
        StackTraceElement top = info.getStackTrace()[0];
        System.out.println(info.getThreadName() + ": "
                + info.getThreadState());
        System.out.println("  стоїть у " + top.getMethodName() + "()");
        System.out.println("  замок має " + info.getLockOwnerName());

        answer.countDown();                  // мережа відповіла
        updater.join();
        http.join();
    }
}
```
```output
http-1: BLOCKED
  стоїть у price()
  замок має price-updater
```

### Одна фотографія — ще не кіно

Один дамп показує мить. Можливо, потік опинився в цьому методі випадково. Тому дампів роблять **три, з проміжком у кілька секунд**, і порівнюють. Якщо `http-1` в усіх трьох стоїть на тому самому рядку, він справді застряг. Якщо щоразу в іншому місці, то працює.

Є кілька картин, які варто впізнавати одразу:

- багато потоків `BLOCKED` на одному замку: вузьке місце, як вище;
- усі потоки пулу `WAITING` у `getConnection`: з'єднань із базою менше, ніж охочих;
- усі потоки пулу `WAITING` у `queue.take`: роботи немає, сервер відпочиває, і це нормально;
- внизу дампа рядок `Found one Java-level deadlock`: JVM сама знайшла взаємне блокування й назвала винних;
- багато потоків `RUNNABLE` в тому самому вашому методі: він і з'їдає процесор.

> [!NOTE]
> `RUNNABLE` не завжди означає «працює». Потік, який чекає на дані з мережі всередині системного виклику, JVM теж показує як `RUNNABLE`. Дивіться на верхній рядок стека: якщо там читання сокета, потік чекає. А віртуальні потоки в `jstack` не потрапляють, для них є `jcmd <pid> Thread.dump_to_file`.

:::quiz
У трьох дампах поспіль 200 потоків `http-*` стоять у стані `WAITING` усередині `ConnectionPool.borrow`, а 10 потоків виконують `Socket.read` у драйвері бази даних. Що відбувається?
- [ ] Взаємне блокування між 200 потоками
- [ ] Процесор перевантажено двомастами потоками
- [x] Усі 10 з'єднань зайняті повільними запитами, решта стоїть у черзі
- [ ] Збирач сміття зупинив програму
! З'єднань рівно десять, і всі чекають на відповідь бази. Решта чекає, доки якесь звільниться. Лікувати треба запити, а не потоки: збільшення їх кількості лише подовжить чергу. Дедлок JVM назвала б у дампі прямо.
:::

## Хто їсть процесор

Протилежний випадок: процесор завантажено на 100 %, а роботи наче немає. Потрібен час процесора *за потоками*. На сервері його покаже `top -H -p <pid>`, а в дампі поле `cpu=`. Зсередини — `getThreadCpuTime`:

```java run jvm
import java.lang.management.ManagementFactory;

public class Main {
    static volatile boolean stop;

    static void spin() {
        long x = 0;
        while (!stop) x++;           // забули про паузу
    }

    static void nap() {
        try {
            while (!stop) Thread.sleep(10);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws Exception {
        Thread[] workers = {
            new Thread(Main::nap, "пошта"),
            new Thread(Main::spin, "звіти"),
            new Thread(Main::nap, "кеш"),
        };
        for (Thread worker : workers) worker.start();

        var threads = ManagementFactory.getThreadMXBean();
        String hottest = "";
        long most = 0;
        while (most < 100_000_000) {      // доки хтось не з'їсть 100 мс
            Thread.sleep(20);
            for (Thread worker : workers) {
                long cpu = threads.getThreadCpuTime(worker.threadId());
                if (cpu > most) {
                    most = cpu;
                    hottest = worker.getName();
                }
            }
        }
        stop = true;
        for (Thread worker : workers) worker.join();
        System.out.println("найгарячіший потік: " + hottest);
    }
}
```
```output
найгарячіший потік: звіти
```

Сон часу процесора не витрачає, тому `пошта` і `кеш` за весь цей час набрали лічені мілісекунди. Далі беремо стек гарячого потоку й бачимо метод. Якщо ж найгарячішими виявилися потоки з іменами на кшталт `GC Thread#0`, то винен не ваш алгоритм, а пам'ять: збирач працює без упину.

## Профайлер за двадцять рядків

Фотографії можна робити частіше. Якщо зняти сто дампів за секунду й порахувати, скільки разів зверху був кожен метод, вийде оцінка того, куди йде час. Метод, який трапився на 70 знімках зі 100, забирає близько 70 % часу. Саме так працює **профайлер вибірки** (sampling profiler). Зробімо власний:

```java run jvm
import java.util.Map;
import java.util.TreeMap;

public class Main {
    static volatile boolean stop;
    static volatile long sink;

    static void heavy() {
        long steps = 0;
        for (long k = 1; k < 3000; k++) {        // гіпотеза Коллатца
            for (long n = k; n != 1; steps++) {
                n = n % 2 == 0 ? n / 2 : 3 * n + 1;
            }
        }
        sink = steps;
    }

    static void light() {
        long steps = 0;
        for (long k = 1; k < 1000; k++) {
            for (long n = k; n != 1; steps++) {
                n = n % 2 == 0 ? n / 2 : 3 * n + 1;
            }
        }
        sink = steps;
    }

    static void work() {
        while (!stop) {
            heavy();
            light();
        }
    }

    public static void main(String[] args) throws Exception {
        Thread worker = new Thread(Main::work, "worker");
        worker.start();

        Map<String, Integer> hits = new TreeMap<>();
        for (int i = 0; i < 200; i++) {
            Thread.sleep(2);
            StackTraceElement[] stack = worker.getStackTrace();
            if (stack.length > 0) {
                hits.merge(stack[0].getMethodName(), 1, Integer::sum);
            }
        }
        stop = true;
        worker.join();
        System.out.println(hits);
    }
}
```
```output any
{heavy=155, light=45}
```

Метод `heavy` робить утричі з гаком більше роботи, і знімки показали саме таке співвідношення, хоча ми не змінили в `heavy` жодного рядка.

> [!DEEP]
> У нашого профайлера є прихована вада. `getStackTrace` може зупинити потік лише в **точці безпеки** (safepoint): у місці, де JIT залишив перевірку «чи не просять мене зачекати». Код між такими точками невидимий, і вина падає на сусіда. Замініть тіло `heavy` простим циклом `for` з лічильником `int`, у якому JIT такої перевірки може не лишити, і майже всі знімки покажуть на безневинний `work`. Це зветься зміщенням точок безпеки (safepoint bias). Серйозні інструменти, такі як JFR та async-profiler, обходять це обмеження й знають, де потік був насправді.

Результат зазвичай малюють як **полум'яний графік** (flame graph): кожен прямокутник — метод, ширина — частка знімків, над ним ті, кого він викликав. Широке плато вгорі й показує, де зникає час.

```text
┌───────────────┐  ┌───────┐
│  sqrt         │  │ parse │         ← широке = винне
├───────────────┴──┼───────┴─┐
│  heavy           │  light  │
├──────────────────┴─────────┤
│  work                      │
└────────────────────────────┘
```

## Java Flight Recorder

На літаку стоїть «чорна скринька», яка пише параметри польоту весь час. У HotSpot теж є така: **JFR** (Java Flight Recorder). Вона вбудована в JVM, записує сотні видів подій: збирання сміття, очікування замків, читання файлів, гарячі методи, винятки. А коштує близько відсотка швидкості, тому її тримають увімкненою просто на робочих серверах.

На комп'ютері запис починають командою з таблиці вище, а дивляться в програмі JDK Mission Control або в терміналі: `jfr summary a.jfr`, `jfr view hot-methods a.jfr` (з Java 21).

Найкраще те, що можна додати *власні* події, і вони стануть на ту саму часову шкалу поруч із системними. Опишімо подію «замовлення» й запишімо кілька:

```java run jvm
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;

public class Main {
    @Name("shop.Order") @Label("Замовлення")
    static class OrderEvent extends Event {
        @Label("Товарів") int items;
    }

    static void handle(int items) throws InterruptedException {
        OrderEvent event = new OrderEvent();
        event.begin();
        Thread.sleep(items * 5L);           // робота
        event.items = items;
        event.commit();                     // тривалість JFR знає сам
    }

    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("shop", ".jfr");
        try (Recording recording = new Recording()) {
            recording.enable("shop.Order").withoutThreshold();
            recording.enable("jdk.GarbageCollection");
            recording.start();
            handle(1);
            handle(30);
            System.gc();
            handle(2);
            recording.stop();
            recording.dump(file);
        }
        var events = RecordingFile.readAllEvents(file);
        events.sort(Comparator.comparing(RecordedEvent::getStartTime));
        for (RecordedEvent e : events) {
            String name = e.getEventType().getName();
            String detail = name.equals("shop.Order")
                    ? "товарів " + e.getInt("items")
                    : e.getString("cause");
            System.out.println(name + ", "
                    + e.getDuration().toMillis() + " мс, " + detail);
        }
        Files.delete(file);
    }
}
```
```output any
shop.Order, 6 мс, товарів 1
shop.Order, 152 мс, товарів 30
jdk.GarbageCollection, 8 мс, System.gc()
shop.Order, 11 мс, товарів 2
```

У файлі події не конче лежать за часом, тому перед друком ми їх відсортували. Коли запис вимкнено, `commit()` майже безплатний, тому такі події не соромно лишати в коді назавжди. На відміну від рядків у журналі, їх можна сортувати, групувати й накладати на паузи збирача.

:::quiz
Запити сповільнюються раз на кілька годин на пів хвилини, потім усе минає саме. Коли ви під'єднуєтеся, дивитися вже нема на що. Що допоможе найбільше?
- [ ] Знімок купи, зроблений уранці
- [ ] Запуск програми в налагоджувачі з точками зупинки
- [x] JFR, який пише постійно й тримає останні години
- [ ] `System.out.println` у підозрілих методах
! Проблему треба записувати в мить, коли вона стається, а не після. Постійний запис JFR (`maxage=6h`) збереже події до, під час і після збою. Знімок купи показує лише одну мить, точка зупинки зупинить усіх користувачів, а `println` доведеться додавати навмання.
:::

## Пам'ять: гістограма і знімок

Якщо підозра падає на купу, починайте з дешевого. `GC.class_histogram` покаже, яких об'єктів найбільше:

```text
 num     #instances         #bytes  class name
-----------------------------------------------
   1:        412803       38628744  [B
   2:        409112        9818688  java.lang.String
   3:        204000        6528000  shop.Session
   4:          1697         224584  java.lang.Class
```

`[B` — це `byte[]`, начинка рядків, і він лідирує майже завжди. Не зважайте на нього, шукайте *найвищий клас із вашого коду*. Двісті тисяч сесій на сайті, де зараз сорок відвідувачів, — ось слід.

Далі робимо знімок купи й відкриваємо його в Eclipse MAT. Дві величини, які там треба розрізняти:

- **shallow size** — власний розмір об'єкта, той самий, що ми рахували олівцем;
- **retained size** — скільки пам'яті звільниться, якщо цей об'єкт зникне, разом з усім, що тримає *лише він*.

`HashMap` має власних 48 байтів, а утримує, скажімо, 300 МБ. Сортуйте за другим числом. Потім команда «Path to GC Roots» покаже ланцюжок до кореня, і з попередніх уроків ви вже знаєте, як його читати.

> [!WARNING]
> Знімок купи зупиняє програму на весь час запису. На купі в 10 ГБ це десятки секунд. На робочому сервері спершу виведіть машину з-під навантаження. І пам'ятайте, що у файлі лежать усі дані користувачів.

## Сценарій: сервер гальмує

Зберімо все у план, який можна виконати о третій ночі.

1. **Зафіксуйте симптом у числах.** «Гальмує» не міряється. «Кожен двадцятий запит довший за 3 секунди» міряється, і потім буде видно, чи допомогло.
2. **Спершу докази, потім перезапуск.** Три дампи потоків, гістограма, журнал GC, запис JFR. Це дві хвилини.
3. **Подивіться на процесор.** Далі дорога розходиться:

```text
процесор
├─ високий ─ чиї потоки гарячі?
│            ├─ GC Thread  → пам'ять: журнал GC, гістограма
│            └─ мої        → профайлер, гарячий метод
└─ низький ─ чого чекають потоки?
             ├─ BLOCKED    → хто тримає замок
             ├─ у пулі     → замало ресурсу або довгі запити
             └─ у сокеті   → гальмує сусід: база, чужий сервіс
```

4. **Висуньте гіпотезу й перевірте її.** Одну. Змініть одну річ і подивіться на число з першого кроку.
5. **Запишіть.** Що було, чому сталося, як помітити раніше.

Найважливіший тут другий крок. Перезапуск лікує симптом і знищує докази, тож та сама ніч повториться за тиждень.

:::quiz
Після оновлення сервіс відповідає вдвічі повільніше. Процесор на 95 %, у `top -H` чотири найгарячіші потоки звуться `GC Thread#0…3`. Куди дивитися далі?
- [x] На журнал GC і гістограму класів
- [ ] На адреси замків у дампі потоків
- [ ] На швидкість мережі до бази даних
- [ ] На розмір пулу потоків HTTP
! Процесор з'їдає збирач, отже, купа тісна або швидко наповнюється. Журнал скаже, скільки лишається після збирання, гістограма — чиї це об'єкти. Замки та мережа дали б *низьке* завантаження процесора: ті, хто чекає, його не витрачають.
:::

## Профайлер у JavaDroid

На телефоні вам не потрібен окремий інструмент: у нижній панелі редактора є вкладка **«Профайл»**. Запустіть звідти відкритий файл, і JavaDroid вставить у байткод ваших методів виклики «зайшов» на початку й «вийшов» на виході, байдуже, через `return` чи через виняток. Після завершення ви побачите прямокутники методів, а торкнувшись одного з них, — кількість викликів, загальний, середній і найбільший час. Час тут **повний**: до нього входять і методи, які цей метод викликав, і будь-яке очікування. Тому `main` зазвичай має найширший прямокутник, і саме по собі це не робить його винуватцем. Порівнюйте метод із тими, кого він викликає: якщо `main` працював 900 мс, а викликаний з нього `parse` — 850, шукайте всередині `parse`. З тієї ж причини час різних методів не можна додавати. У рекурсії враховано кожен виклик, але до загального часу входить лише найзовнішній.

Такий підхід зветься **інструментуванням**, і він протилежний вибірці. Виклики рахують, а не оцінюють за знімками, зате сам вимір коштує часу. Крихітний метод, який викликали мільйон разів, виглядатиме повільнішим, ніж є: ви міряєте здебільшого секундомір. Тому порівнюйте методи між собою, а не довіряйте абсолютним числам.

:::exercise Полум'яний графік у числах
Профайлер зробив знімки стеку. Кожен записано рядком, де методи розділено крапкою з комою, від найглибшого виклику `main` до того, що працює зараз: `main;load;parse`.

Для кожного методу порахуйте два числа: `total` — у скількох знімках він *присутній*, і `self` — у скількох він *останній*. Надрукуйте рядки `метод total self` за абеткою імен методів.

Увага: рекурсивний метод може трапитися в одному знімку кілька разів, але до `total` цей знімок додає лише одиницю.

@hint `sample.split(";")` дасть масив методів. Останній елемент збільшує `self`.
@hint Щоб прибрати повтори, пройдіть по `new HashSet<>(Arrays.asList(parts))`.
@hint Абетковий порядок дасть `TreeMap`, а додавати зручно через `merge(name, 1, Integer::sum)`.

```java starter
import java.util.Map;
import java.util.TreeMap;

public class Main {
    static void report(String[] samples) {
        Map<String, Integer> total = new TreeMap<>();
        Map<String, Integer> self = new TreeMap<>();
        // TODO: заповнити обидві мапи
        for (String name : total.keySet()) {
            System.out.println(name + " " + total.get(name)
                    + " " + self.getOrDefault(name, 0));
        }
    }

    public static void main(String[] args) {
        report(new String[]{
            "main;load;parse",
            "main;load;parse",
            "main;load;read",
            "main;walk;walk;walk",
            "main;walk;walk;parse",
            "main",
        });
    }
}
```
```java solution
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.TreeMap;

public class Main {
    static void report(String[] samples) {
        Map<String, Integer> total = new TreeMap<>();
        Map<String, Integer> self = new TreeMap<>();
        for (String sample : samples) {
            String[] parts = sample.split(";");
            for (String name : new HashSet<>(Arrays.asList(parts))) {
                total.merge(name, 1, Integer::sum);
            }
            self.merge(parts[parts.length - 1], 1, Integer::sum);
        }
        for (String name : total.keySet()) {
            System.out.println(name + " " + total.get(name)
                    + " " + self.getOrDefault(name, 0));
        }
    }

    public static void main(String[] args) {
        report(new String[]{
            "main;load;parse",
            "main;load;parse",
            "main;load;read",
            "main;walk;walk;walk",
            "main;walk;walk;parse",
            "main",
        });
    }
}
```
```output
load 3 0
main 6 1
parse 3 3
read 1 1
walk 2 1
```
:::

Метод `load` присутній у половині знімків, але сам не працював жодного разу: увесь час пішов на тих, кого він викликав. А `parse` і є тим плато на вершині полум'я, з якого варто почати.

## Підсумок

- Спершу докази, потім гіпотеза, і лише потім зміни. Перезапуск докази знищує.
- Дамп потоків відповідає, чого чекають потоки. Знімайте три поспіль і з'єднуйте адреси замків.
- Високе завантаження процесора веде до профайлера або журналу GC, низьке — до замків, пулів і сусідніх сервісів.
- JFR — чорна скринька JVM: дешева, завжди ввімкнена, приймає ваші власні події.
- У гістограмі та знімку купи шукайте найвищий клас зі свого коду й дивіться на retained size.
- Вибірка мало заважає програмі, інструментування точно рахує виклики. Обидва способи показують, *де* шукати, а не *чому*.

Щойно ми двічі розпитували JVM про чужі методи та їхні імена. Виявляється, програма може так само розпитати будь-який клас, зокрема й власний, а потім ще й викликати знайдене. Цьому присвячено наступний розділ про рефлексію.
