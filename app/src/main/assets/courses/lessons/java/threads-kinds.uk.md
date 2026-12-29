# Види потоків: daemon, пріоритети, ThreadLocal

Ви написали програму з трьох рядків, `main` давно закінчився, а процес усе ще висить у пам'яті. Або навпаки: фоновий потік сумлінно дописував файл, програма завершилася, і файл обірвався посередині рядка. Обидві історії про одне: не всі потоки рівні. Одні тримають програму живою, інші зникають разом із нею.

У цьому уроці розберемо, чим потоки бувають різні: роллю в житті JVM, пріоритетом, власними даними й долею після винятку. Наприкінці познайомимося з потоком, від якого залежить кожен Android-застосунок.

## Хто тримає JVM живою

Правило завершення просте. JVM працює, доки живий хоча б один **звичайний** потік (user thread). Потік `main` — лише один із них, нічого особливого в ньому немає. Другий різновид — **потоки-демони** (daemon). Демони рахунку не псують: коли останній звичайний потік закінчив, JVM вимикається, і байдуже, чим зайняті демони.

Назва не має стосунку до пекла. Вона прийшла з UNIX, де так називали фонові служби, які непомітно роблять чорну роботу. Збирач сміття — типовий приклад: немає сенсу тримати програму живою лише заради прибирання.

Демоном потік робить `setDaemon(true)`, викликаний *до* старту. А тепер обіцяна історія з обірваним файлом:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        Thread writer = new Thread(() -> {
            try {
                System.out.println("демон: почав писати файл");
                Thread.sleep(5000);
                System.out.println("демон: дописав");
            } catch (InterruptedException e) {
                System.out.println("демон: мене попередили");
            } finally {
                System.out.println("демон: закрив файл");
            }
        });
        writer.setDaemon(true);
        writer.start();
        while (writer.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(1);              // чекаємо, доки засне
        }
        System.out.println("main завершився");
    }
}
```
```output
демон: почав писати файл
main завершився
```

Прочитайте вивід ще раз. Немає ані «дописав», ані «мене попередили», ані навіть «закрив файл». **Блок `finally` не виконався.** Демона не переривають і не просять: разом із процесом зникає його стек, на якому той `finally` чекав своєї черги. Приберіть рядок із `setDaemon`, і JVM терпляче чекатиме всі п'ять секунд.

Звідси поділ обов'язків:

- демонові можна доручити те, що не шкода втратити будь-якої миті: оновлення кешу, збір статистики, спостереження;
- запис файлів, транзакції, надсилання повідомлень — лише звичайним потокам, і їх треба дочекатися.

> [!NOTE]
> Прапорець успадковується. Потік, створений демоном, теж стане демоном, а створений у `main` — звичайним. Спроба викликати `setDaemon` після `start()` закінчиться `IllegalThreadStateException`: вирішувати треба заздалегідь.

:::quiz
`main` запустив потік A (звичайний), той запустив потік B, не чіпаючи прапорця, а потім `main` запустив демона C. Усі працюють по 10 секунд, `main` завершився одразу. Коли завершиться JVM?
- [ ] Одразу після `main`
- [x] Коли закінчать і A, і B
- [ ] Коли закінчить A, бо його запустив `main`, а B стане демоном
- [ ] Коли закінчать усі троє
! B успадкував статус від свого творця A, тож він теж звичайний. JVM чекає всіх звичайних потоків, хоч би хто їх запустив. Демона C ніхто не чекатиме, його обірвуть.
:::

## Пріоритет: побажання, а не наказ

Кожен потік має пріоритет від 1 до 10. Є три константи: `MIN_PRIORITY` (1), `NORM_PRIORITY` (5) і `MAX_PRIORITY` (10). Новий потік успадковує пріоритет творця.

```java run jvm
Thread parent = new Thread(() -> {
    Thread child = new Thread(() -> { });
    System.out.println("дитина:  " + child.getPriority());
});
System.out.println("типовий: " + parent.getPriority());
parent.setPriority(Thread.MAX_PRIORITY);
System.out.println("піднятий: " + parent.getPriority());
parent.start();
parent.join();
```
```output
типовий: 5
піднятий: 10
дитина:  10
```

Число змінюється слухняно. А чи змінюється поведінка? Хай двоє рахують 200 мс, один із найнижчим пріоритетом, другий із найвищим:

```java run jvm
public class Main {
    static volatile boolean running = true;

    static Thread racer(long[] result, int index, int priority) {
        Thread thread = new Thread(() -> {
            long steps = 0;
            while (running) steps++;
            result[index] = steps;
        });
        thread.setPriority(priority);
        return thread;
    }

    public static void main(String[] args) throws InterruptedException {
        long[] result = new long[2];
        Thread low = racer(result, 0, Thread.MIN_PRIORITY);
        Thread high = racer(result, 1, Thread.MAX_PRIORITY);
        low.start();
        high.start();
        Thread.sleep(200);
        running = false;
        low.join();
        high.join();
        System.out.println("низький: " + result[0] / 1_000_000 + " млн");
        System.out.println("високий: " + result[1] / 1_000_000 + " млн");
    }
}
```
```output any
низький: 146 млн
високий: 149 млн
```

Найімовірніше, різниці майже немає. По-перше, ядер вистачило обом, ділити нічого. По-друге, пріоритет — це *підказка*, яку JVM передає системі, а система вільна її не чути. HotSpot на Linux за типових налаштувань пріоритети Java взагалі ігнорує. На Windows вони діють, на Android теж: там ART перетворює їх на nice-значення ядра, і фонові потоки справді отримують менше часу.

Правило: програма має бути *правильною* за будь-яких пріоритетів. Якщо вона працює, лише коли один потік «важливіший» за інший, у ній помилка. Пріоритет може хіба що зробити правильну програму приємнішою, наприклад відсунути фонову індексацію, щоб не заважала прокручуванню.

## ThreadLocal: кишеня в кожного потоку

Поля об'єктів у купі спільні для всіх потоків. Локальні змінні належать одному потокові, але живуть лише до кінця методу. Інколи потрібне щось посередині: змінна, доступна з будь-якого методу, проте *своя в кожного потоку*.

Класичний приклад — номер запиту в журналі сервера. Обробка проходить через двадцять методів, і кожен щось пише в журнал. Передавати номер двадцятьма параметрами не хочеться, а у статичному полі його затиратимуть сусідні потоки. `ThreadLocal` розв'язує саме це:

```java run jvm
public class Main {
    static final ThreadLocal<Integer> VISITS =
            ThreadLocal.withInitial(() -> 0);

    static void visit() {
        VISITS.set(VISITS.get() + 1);
    }

    public static void main(String[] args) throws InterruptedException {
        visit();
        visit();

        Thread other = new Thread(() -> {
            visit();
            System.out.println("інший потік: " + VISITS.get());
        });
        other.start();
        other.join();

        System.out.println("main:        " + VISITS.get());
    }
}
```
```output
інший потік: 1
main:        2
```

Змінна `VISITS` одна, статична, а значень двоє. Як це можливо? Хочеться уявити всередині `ThreadLocal` таблицю «потік → значення», але влаштовано навпаки. Кожен об'єкт `Thread` носить власну таблицю, а `ThreadLocal` слугує в ній *ключем* (`USER` на схемі — ще одна така змінна, про всяк випадок):

```text
 Thread «main»                 Thread «інший»
┌──────────────────────┐      ┌──────────────────────┐
│ threadLocals:        │      │ threadLocals:        │
│   VISITS → 2         │      │   VISITS → 1         │
│   USER   → "Оля"     │      │                      │
└──────────────────────┘      └──────────────────────┘
```

Це елегантно: потік звертається лише до своєї таблиці, тому замків не потрібно, а коли потік помирає, гине й уся його кишеня. Залишається одне запитання. А якщо потік *не помирає*?

:::quiz
Чому `ThreadLocal` не потребує синхронізації між потоками?
- [ ] Усередині він захищає кожен `get` і `set` замком
- [ ] Значення зберігаються як `volatile`
- [x] Кожен потік читає й пише лише таблицю, що належить йому самому
- [ ] JVM копіює значення назад у спільну пам'ять під час `join`
! Спільного стану просто немає. Таблиця лежить у самому об'єкті `Thread`, і звертається до неї тільки власник. Але будьте уважні: якщо покласти в `ThreadLocal` двох потоків посилання на *той самий* змінний об'єкт, він лишиться спільним з усіма наслідками.
:::

### Витік у пулі

У серверах і застосунках потоки зазвичай не створюють щоразу, а беруть із **пулу**: набору живих потоків, які виконують завдання одне за одним. Пулам присвячено окремий розділ, зараз досить знати, що потік там переживає сотні завдань. І його кишеня теж.

```java run jvm
public class Main {
    static final ThreadLocal<String> USER = new ThreadLocal<>();

    static void handle(String user) {
        if (user != null) USER.set(user);
        System.out.println("працюю для: " + USER.get());
    }

    public static void main(String[] args) {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(1);
        pool.execute(() -> handle("Оля"));
        pool.execute(() -> handle(null));     // анонімний відвідувач
        pool.shutdown();
    }
}
```
```output
працюю для: Оля
працюю для: Оля
```

Другий відвідувач не входив у систему, а програма вважає його Олею. Це вже не дрібниця, а діра в безпеці. Така помилка ще й примхлива: проявляється, лише коли анонімові дістався саме Олин потік. А якщо в кишені лежить щось велике, скажімо буфер на мегабайт, він житиме стільки, скільки живе пул. Це витік пам'яті.

Ліки прості: хто поклав, той і прибирає, обов'язково у `finally`:

```java
USER.set(user);
try {
    process();
} finally {
    USER.remove();      // саме remove, а не set(null)
}
```

> [!DEEP]
> Ключі в таблиці потоку зберігаються як *слабкі посилання* (weak references, про них — у розділі про JVM): якщо на сам `ThreadLocal` ніхто більше не посилається, збирач його прибере. А от *значення* утримується сильним посиланням, доки таблиця випадково не натрапить на осиротілий запис під час іншої операції. Коли значення посилається на свій клас, клас — на завантажувач, а той — на весь застосунок, у пам'яті застрягає все разом. Через це свого часу сервери падали після кількох перезавантажень застосунку, і саме тому `remove()` вважають обов'язковим.

### Спадкова кишеня

Дочірній потік звичайного `ThreadLocal` не бачить: у нього порожня таблиця. Якщо контекст потрібно передати, є `InheritableThreadLocal`. Його значення копіюються в нового потоку *в мить створення*:

```java run jvm
public class Main {
    static final ThreadLocal<String> OWN = new ThreadLocal<>();
    static final ThreadLocal<String> FAMILY =
            new InheritableThreadLocal<>();

    public static void main(String[] args) throws InterruptedException {
        OWN.set("моє");
        FAMILY.set("родинне");
        Thread child = new Thread(() ->
                System.out.println(OWN.get() + ", " + FAMILY.get()));
        FAMILY.set("змінене");           // запізно, копію вже зроблено
        child.start();
        child.join();
    }
}
```
```output
null, родинне
```

З пулами цей механізм не дружить. Потоки пулу створено колись давно, тож вони успадкували контекст того, хто першим дав їм роботу, а не вашого завдання. Для передавання контексту в Java 25 з'явилися **scoped values**: незмінні значення, які діють у межах одного виклику й зникають самі.

## Коли потік падає

Ви вже знаєте з розділу про винятки: непійманий виняток завершує *один* потік, а останнім його бачить `UncaughtExceptionHandler`. Додаймо практичний штрих. Обробник виконується в потоці, що помирає, ще до того, як `join` поверне керування. Тому «сторож» може помітити падіння й запустити заміну:

```java run jvm
public class Main {
    static void work(int attempt) {
        if (attempt < 3) {
            throw new IllegalStateException("збій " + attempt);
        }
        System.out.println("спроба " + attempt + ": вийшло");
    }

    public static void main(String[] args) throws InterruptedException {
        boolean[] crashed = {true};
        for (int i = 1; crashed[0]; i++) {
            int attempt = i;
            crashed[0] = false;
            Thread worker = new Thread(() -> work(attempt));
            worker.setUncaughtExceptionHandler((thread, error) -> {
                System.out.println("сторож: " + error.getMessage());
                crashed[0] = true;
            });
            worker.start();
            worker.join();
        }
    }
}
```
```output
сторож: збій 1
сторож: збій 2
спроба 3: вийшло
```

Якщо власного обробника немає, виняток передадуть **групі потоків** (`ThreadGroup`). Колись групи задумували як спосіб керувати потоками гуртом і навіть захищати їх один від одного, але задум не справдився: більшість можливостей визнано застарілими. Про групу досить знати, що вона є в кожного потоку і що саме вона друкує звичне `Exception in thread...`. Для керування гуртом сьогодні беруть пули.

## Мешканці JVM, яких ви не кликали

Програма, що друкує «Привіт», теж багатопотокова. Перепишімо всіх присутніх:

```java run jvm
Thread.getAllStackTraces().keySet().stream()
        .sorted(Comparator.comparing(Thread::getName))
        .forEach(t -> System.out.println(
                (t.isDaemon() ? "демон     " : "звичайний ")
                + t.getPriority() + "  " + t.getName()));
```
```output any
демон     8  Common-Cleaner
демон     8  Finalizer
демон     9  Notification Thread
демон     10  Reference Handler
демон     9  Signal Dispatcher
звичайний 5  main
```

Єдиний звичайний потік тут `main`. `Reference Handler`, `Finalizer` і `Common-Cleaner` прибирають після об'єктів, які забрав збирач сміття, а `Signal Dispatcher` приймає сигнали операційної системи на кшталт `Ctrl+C`. І це ще не всі: потоки JIT-компілятора і збирача сміття написані на C++, Java-код їх не бачить, але в дампі `jstack` вони є.

## Головний потік Android

У настільній Java `main` — звичайний роботяга. В Android-застосунку головний потік має особливий статус. Система запускає в ньому нескінченний цикл повідомлень (`Looper`), і через нього проходить усе: дотики, малювання, виклики `onCreate` та `onClick`. Звідси два закони:

1. **Не блокуйте головний потік.** Мережа, база даних, розпакування архіву — у фон.
2. **Чіпайте елементи екрана лише з нього.** Спроба змінити `TextView` із чужого потоку закінчується винятком `CalledFromWrongThreadException`.

Другий закон здається незручним, проте він розумний. Якби кнопку могли змінювати всі, кожна її властивість потребувала б замка, а малювання 60 разів на секунду брало б тисячі замків. Простіше домовитися, що господар один. Решта потоків надсилає йому записки через `Handler.post` або `runOnUiThread`:

```java
new Thread(() -> {
    String text = downloadNews();              // довго, у фоні
    runOnUiThread(() -> newsView.setText(text));   // мить, на екрані
}).start();
```

Так само влаштовані Swing, JavaFX і майже всі графічні бібліотеки світу. Ця ідея називається *ізоляцією в потоці* (thread confinement), і ми зустрінемо її знову як один із трьох способів уникнути гонитви.

:::exercise Діяти від чужого імені
Напишіть метод `runAs(String user, Runnable action)`. Він виконує `action` так, щоб усередині `USER.get()` повертав `user`, а після завершення повертає *попереднє* значення, яке було до виклику. Виклики можуть бути вкладеними, а `action` може кинути виняток, і відновлення має спрацювати однаково.

Початкове значення `USER` — `гість`. Змінювати `main` не треба.

@hint Запам'ятайте `String previous = USER.get();` до того, як ставити нове значення.
@hint Відновлення має статися за будь-якого завершення, отже місце йому у `finally`.

```java starter jvm
public class Main {
    static final ThreadLocal<String> USER =
            ThreadLocal.withInitial(() -> "гість");

    static void runAs(String user, Runnable action) {
        action.run();   // TODO
    }

    static void log(String text) {
        System.out.println("[" + USER.get() + "] " + text);
    }

    public static void main(String[] args) throws InterruptedException {
        runAs("Оля", () -> {
            log("відкрила документ");
            runAs("адмін", () -> log("змінив права"));
            log("закрила документ");
        });
        try {
            runAs("Петро", () -> { throw new RuntimeException("ой"); });
        } catch (RuntimeException e) {
            log("після збою: " + e.getMessage());
        }
        Thread other = new Thread(() -> log("інший потік"));
        runAs("Оля", other::start);
        other.join();
    }
}
```
```java solution jvm
public class Main {
    static final ThreadLocal<String> USER =
            ThreadLocal.withInitial(() -> "гість");

    static void runAs(String user, Runnable action) {
        String previous = USER.get();
        USER.set(user);
        try {
            action.run();
        } finally {
            USER.set(previous);
        }
    }

    static void log(String text) {
        System.out.println("[" + USER.get() + "] " + text);
    }

    public static void main(String[] args) throws InterruptedException {
        runAs("Оля", () -> {
            log("відкрила документ");
            runAs("адмін", () -> log("змінив права"));
            log("закрила документ");
        });
        try {
            runAs("Петро", () -> { throw new RuntimeException("ой"); });
        } catch (RuntimeException e) {
            log("після збою: " + e.getMessage());
        }
        Thread other = new Thread(() -> log("інший потік"));
        runAs("Оля", other::start);
        other.join();
    }
}
```
```output
[Оля] відкрила документ
[адмін] змінив права
[Оля] закрила документ
[гість] після збою: ой
[гість] інший потік
```
:::

## Підсумок

- JVM живе, доки працює хоч один звичайний потік. Демонів обривають без попередження й без `finally`.
- Пріоритет — підказка планувальникові. Правильність програми від нього залежати не може.
- `ThreadLocal` дає кожному потокові власне значення. У пулах обов'язково прибирайте його через `remove()` у `finally`.
- Виняток убиває один потік, і дізнатися про це допоможе `UncaughtExceptionHandler`.
- В Android екран належить головному потокові: не блокуйте його й не чіпайте віджети з інших.

Усі потоки цього уроку мали спільну рису: за кожним стояв справжній потік операційної системи, а він дорогий. Чи можна завести їх десять тисяч? Тепер можна, і в останньому уроці розділу побачимо як.
