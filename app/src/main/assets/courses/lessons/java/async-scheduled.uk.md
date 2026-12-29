# Планування: ScheduledExecutorService

Зберегти чернетку щотридцять секунд. Перепитати сервер за дві секунди, якщо той не відповів. Прибрати застарілі записи з кешу раз на годину. Усе це завдання «не зараз, а потім», і перша спроба зазвичай виглядає так:

```java
new Thread(() -> {
    while (true) {
        saveDraft();
        try {
            Thread.sleep(30_000);
        } catch (InterruptedException e) {
            return;
        }
    }
}).start();
```

Працює, але кожна така справа забирає цілий потік, який майже весь час спить. Десять справ — десять потоків. Скасувати одну з них або дізнатися, чи не впала вона, непросто. А якщо `saveDraft()` триває п'ять секунд, інтервал насправді тридцять п'ять.

`ScheduledExecutorService` розв'язує це одним пулом. Один-два потоки обслуговують сотні запланованих справ, бо більшість із них у кожну мить просто чекає в черзі.

## Одного разу, але згодом

```java run jvm
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    public static void main(String[] args) throws Exception {
        try (ScheduledExecutorService clock =
                     Executors.newScheduledThreadPool(1)) {
            clock.schedule(() -> System.out.println("третій"),
                    200, TimeUnit.MILLISECONDS);
            clock.schedule(() -> System.out.println("другий"),
                    100, TimeUnit.MILLISECONDS);
            System.out.println("перший: заплановано");

            ScheduledFuture<Integer> answer =
                    clock.schedule(() -> 6 * 7, 300, TimeUnit.MILLISECONDS);
            System.out.println("відповідь " + answer.get());
        }
    }
}
```
```output
перший: заплановано
другий
третій
відповідь 42
```

Порядок виконання визначив час, а не послідовність викликів. Усередині лежить черга, впорядкована за моментом запуску: та сама ідея, що й у `DelayQueue` з уроку про черги. Потік бере найближчу справу і спить рівно до її часу.

`schedule` повертає `ScheduledFuture` — звичайний `Future`, який ще вміє сказати через `getDelay`, скільки лишилося.

> [!NOTE]
> Затримка — це «не раніше», а не «рівно о». Потік міг бути зайнятий попередньою справою, планувальник системи міг дати йому процесор із запізненням. Для відтворення музики чи керування двигуном звичайна JVM не годиться.

## Щоразу знову: два різні «кожні 10 секунд»

Періодичних методів два, і різниця між ними варта окремого малюнка. Нехай період 10 секунд, а робота триває 4.

```text
scheduleAtFixedRate(…, 0, 10): крок від початку до початку
0         10        20        30
████──────████──────████──────████

scheduleWithFixedDelay(…, 0, 10): пауза від кінця до початку
0             14            28
████──────────████──────────████
    └── 10 ──┘    └── 10 ──┘
```

**`scheduleAtFixedRate`** тримає ритм: запуски припадають на 0, 10, 20, 30, хоч би скільки тривала робота. Так роблять годинник, вимірювання кожної секунди, кадри анімації.

**`scheduleWithFixedDelay`** тримає паузу: після завершення минає рівно 10 секунд. Так опитують сервер і прибирають кеш, бо тут важливо дати системі перепочити.

Виміряймо відстань між запусками на справжньому пулі. Період 60 мс, робота 30 мс:

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class Main {
    static long averageStep(boolean fixedRate) throws InterruptedException {
        CountDownLatch runs = new CountDownLatch(5);
        long[] started = new long[2];           // перший і останній запуск
        Runnable job = () -> {
            if (runs.getCount() == 0) return;
            if (runs.getCount() == 5) started[0] = System.nanoTime();
            started[1] = System.nanoTime();
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                return;
            }
            runs.countDown();
        };
        ScheduledExecutorService clock = Executors.newScheduledThreadPool(1);
        if (fixedRate) {
            clock.scheduleAtFixedRate(job, 0, 60, TimeUnit.MILLISECONDS);
        } else {
            clock.scheduleWithFixedDelay(job, 0, 60, TimeUnit.MILLISECONDS);
        }
        runs.await();
        clock.shutdownNow();
        return (started[1] - started[0]) / 4 / 1_000_000;
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("fixedRate:  " + averageStep(true) + " мс");
        System.out.println("fixedDelay: " + averageStep(false) + " мс");
    }
}
```
```output any
fixedRate:  60 мс
fixedDelay: 92 мс
```

### А якщо робота довша за період?

Нехай `scheduleAtFixedRate` має крок 10 секунд, а робота несподівано тривала 25. Двох одночасних запусків однієї справи не буде: це гарантовано. Натомість пропущені запуски підуть **один за одним без паузи**, доки пул не наздожене розклад.

```text
розклад: 0     10    20    30    40
робота:  ███████████████▌▌ ▌     ▌
         0              ↑ запуски «10» і «20» поспіль
```

Це буває неприємно. Процес призупинили на годину (налагоджувачем або системою, яка «заморожує» фонові застосунки), відпустили, і щохвилинна справа виконується шістдесят разів поспіль. (Android це пом'якшив: у застосунках, націлених на Android 16 або новіший, після такого заморожування надолужується щонайбільше один пропущений запуск.) Якщо пропуски наздоганяти не треба, беріть `scheduleWithFixedDelay`.

:::quiz
Раз на 5 секунд треба питати сервер, чи є новини. Сервер іноді відповідає 20 секунд. Який метод обрати?
- [ ] `scheduleAtFixedRate`: період точніший
- [x] `scheduleWithFixedDelay`: після повільної відповіді сервер усе одно матиме паузу
- [ ] `schedule` у циклі з `sleep`
- [ ] Байдуже, запити однаково не накладаються
! Запити справді не накладаються в обох варіантах. Але `scheduleAtFixedRate` після 20-секундної відповіді одразу надішле кілька запитів поспіль, наздоганяючи розклад, тобто добиватиме сервер, якому й так погано.
:::

## Мовчазна смерть періодичної справи

Ось пастка, у яку потрапляє мало не кожен. Справа працювала тиждень, а потім перестала. Ніяких повідомлень.

```java run jvm
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static int tick = 0;

    public static void main(String[] args) throws InterruptedException {
        ScheduledExecutorService clock = Executors.newScheduledThreadPool(1);
        ScheduledFuture<?> job = clock.scheduleAtFixedRate(() -> {
            tick++;
            System.out.println("запуск " + tick);
            if (tick == 3) throw new IllegalStateException("диск повний");
        }, 0, 10, TimeUnit.MILLISECONDS);

        Thread.sleep(200);                  // мало б бути ще багато запусків
        try {
            job.get();
        } catch (ExecutionException e) {
            System.out.println("причина: " + e.getCause().getMessage());
        }
        System.out.println("усього запусків: " + tick);
        clock.shutdown();
    }
}
```
```output
запуск 1
запуск 2
запуск 3
причина: диск повний
усього запусків: 3
```

Документація каже прямо: якщо запуск завершився винятком, наступні скасовуються. Виняток при цьому сидить у `ScheduledFuture`, на якому зазвичай ніхто не викликає `get()`, бо періодична справа нормально не завершується ніколи.

> [!WARNING]
> Тіло періодичної справи завжди загортайте в `try { … } catch (RuntimeException e) { log(e); }`. Це якраз та межа, на якій ловити широко правильно: один невдалий запуск не повинен скасовувати всі наступні.

## Скасувати й закрити

`cancel(false)` на `ScheduledFuture` знімає справу з розкладу, дозволивши поточному запускові завершитися. `cancel(true)` ще й перериває його.

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        AtomicInteger beats = new AtomicInteger();
        CountDownLatch three = new CountDownLatch(3);
        try (ScheduledExecutorService clock =
                     Executors.newScheduledThreadPool(1)) {
            ScheduledFuture<?> heartbeat = clock.scheduleAtFixedRate(() -> {
                beats.incrementAndGet();
                three.countDown();
            }, 0, 10, TimeUnit.MILLISECONDS);

            three.await();
            heartbeat.cancel(false);
            System.out.println("ударів щонайменше 3: " + (beats.get() >= 3));
            System.out.println("скасовано: " + heartbeat.isCancelled());

            clock.schedule(() -> System.out.println("останній лист"),
                    50, TimeUnit.MILLISECONDS);
        }
        System.out.println("закрито");
    }
}
```
```output
ударів щонайменше 3: true
скасовано: true
останній лист
закрито
```

«Останній лист» надруковано вже після початку закриття. За замовчуванням `shutdown()` (а `close()` викликає його) скасовує *періодичні* справи, але **дочікується відкладених одноразових**. Якщо хтось запланував справу за годину, `close()` чекатиме годину. Поведінку можна змінити методом `setExecuteExistingDelayedTasksAfterShutdownPolicy(false)` класу `ScheduledThreadPoolExecutor` або закрити все через `shutdownNow()`.

## Не лише рівномірні проміжки

Справа може сама запланувати свій наступний запуск. Це відкриває будь-який розклад, наприклад **експоненційну затримку**: невдача, пауза, ще раз, і щоразу пауза подвоюється, щоб не добивати сервер, який намагається встати.

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class Main {
    static final ScheduledExecutorService clock =
            Executors.newScheduledThreadPool(1);
    static final CompletableFuture<String> result = new CompletableFuture<>();

    static String askServer(int attempt) {
        if (attempt < 4) throw new IllegalStateException("не відповідає");
        return "привіт";
    }

    static void attempt(int number, long pause) {
        try {
            result.complete(askServer(number));
        } catch (IllegalStateException e) {
            System.out.println("спроба " + number + ": " + e.getMessage()
                    + ", пауза " + pause + " мс");
            clock.schedule(() -> attempt(number + 1, pause * 2),
                    pause, TimeUnit.MILLISECONDS);
        }
    }

    public static void main(String[] args) throws Exception {
        clock.execute(() -> attempt(1, 10));
        System.out.println("відповідь: " + result.get());
        clock.shutdown();
    }
}
```
```output
спроба 1: не відповідає, пауза 10 мс
спроба 2: не відповідає, пауза 20 мс
спроба 3: не відповідає, пауза 40 мс
відповідь: привіт
```

`CompletableFuture` тут править за порожню квитанцію, яку заповнюють вручну; докладно про нього за урок. А зауважити варто інше: між спробами **жоден потік не спить**. Протягом паузи існує лише запис у черзі. Так само планують «щодня о 9:00»: обчислюють через `ZonedDateTime` проміжок до наступної дев'ятої, планують один запуск, а після нього обчислюють знову. Просте «кожні 24 години» двічі на рік помилиться через перехід на літній чи зимовий час.

> [!DEEP]
> Реалізація зветься `ScheduledThreadPoolExecutor` і успадковує вже знайомий `ThreadPoolExecutor`. Черга в неї безмежна, тому діє правило з минулого уроку: працюють лише основні потоки, скільки їх задали, а максимум ні на що не впливає. Якщо в пулі один потік, а перша справа задумалася на хвилину, решта чекатиме. Час відлічують за `System.nanoTime()`, тож переведення годинника на розклад не впливає. Скасовані справи лежать у черзі до свого часу; коли їх багато, увімкніть `setRemoveOnCancelPolicy(true)`.

### Чому не Timer

У старому коді трапляється `java.util.Timer`. Його замінили з трьох причин: він має рівно один потік; необроблений виняток в одній справі вбиває *весь* таймер разом з усіма іншими справами; і він спирається на системний годинник, який можуть перевести. У новому коді для нього місця немає.

> [!NOTE]
> На Android потокові планувальники живуть, лише доки живий процес. Коли екран погас, система присипляє пристрій, годинник `System.nanoTime()` на час глибокого сну зупиняється, і «кожні 5 хвилин» перетворюється на «колись потім». Для роботи, яка має відбутися обов'язково, там є `WorkManager` та `AlarmManager`.

:::quiz
У `newScheduledThreadPool(1)` методом `scheduleAtFixedRate` заплановано дві справи: одна щосекунди оновлює годинник, друга раз на хвилину 10 секунд рахує статистику. Що побачить користувач?
- [ ] Годинник іде рівно, бо пул виросте до двох потоків
- [ ] Друга справа не запуститься ніколи
- [x] Раз на хвилину годинник завмирає на 10 секунд, а потім кілька оновлень ідуть поспіль
- [ ] `RejectedExecutionException` раз на хвилину
! Потік один, і поки він рахує статистику, оновлювати годинник нікому. Пул не росте, бо черга безмежна. А `scheduleAtFixedRate` потім наздоганяє пропущене. Ліки: два потоки в пулі або важку роботу віддавати іншому пулові, лишивши планувальнику тільки запуск.
:::

## Debounce: почекати, доки заспокояться

Користувач друкує «ja», «jav», «java» у рядку пошуку. Шукати після кожної літери марнотратно. Хочеться дочекатися паузи: якщо 300 мс нічого не змінювалося, тоді й шукати. Цей прийом зветься **debounce**, від назви захисту кнопок від брязкоту контактів.

```text
натискання:  j a v a            j d k
             │ │ │ │            │ │ │
таймер:      ┴─┴─┴─┴───✓ пошук  ┴─┴─┴───✓ пошук
                    «java»             «jdk»
```

Рецепт складається з двох дій: скасуй заплановане раніше, заплануй знову. Реалізуйте його самі.

:::exercise Не поспішай шукати
Допишіть метод `call` класу `Debouncer`. Кожен виклик скасовує попередню заплановану дію, якщо вона ще не виконалася, і планує нову через `delayMs` мілісекунд. Метод можуть викликати з різних потоків.

Програма тричі імітує швидкий набір і друкує лише те, що справді «пошукали».

@hint `pending` спершу `null`: перевірте перед `cancel(false)`.
@hint Нову квитанцію збережіть у `pending`, інакше наступний виклик не матиме чого скасувати.
@hint Два кроки «скасуй і заплануй» мають бути неподільними, тому метод `synchronized`.

```java starter jvm
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static class Debouncer {
        private final ScheduledExecutorService clock;
        private final long delayMs;
        private ScheduledFuture<?> pending;

        Debouncer(ScheduledExecutorService clock, long delayMs) {
            this.clock = clock;
            this.delayMs = delayMs;
        }

        synchronized void call(Runnable action) {
            action.run();   // TODO: скасувати попередню, запланувати нову
        }
    }

    public static void main(String[] args) throws InterruptedException {
        ScheduledExecutorService clock = Executors.newScheduledThreadPool(1);
        Debouncer search = new Debouncer(clock, 200);
        for (String word : new String[] {"java", "jdk", "jvm"}) {
            for (int end = 1; end <= word.length(); end++) {
                String typed = word.substring(0, end);
                search.call(() -> System.out.println("шукаю " + typed));
            }
            Thread.sleep(450);          // користувач замислився
        }
        clock.shutdown();
    }
}
```
```java solution jvm
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static class Debouncer {
        private final ScheduledExecutorService clock;
        private final long delayMs;
        private ScheduledFuture<?> pending;

        Debouncer(ScheduledExecutorService clock, long delayMs) {
            this.clock = clock;
            this.delayMs = delayMs;
        }

        synchronized void call(Runnable action) {
            if (pending != null) pending.cancel(false);
            pending = clock.schedule(action, delayMs, TimeUnit.MILLISECONDS);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        ScheduledExecutorService clock = Executors.newScheduledThreadPool(1);
        Debouncer search = new Debouncer(clock, 200);
        for (String word : new String[] {"java", "jdk", "jvm"}) {
            for (int end = 1; end <= word.length(); end++) {
                String typed = word.substring(0, end);
                search.call(() -> System.out.println("шукаю " + typed));
            }
            Thread.sleep(450);          // користувач замислився
        }
        clock.shutdown();
    }
}
```
```output
шукаю java
шукаю jdk
шукаю jvm
```
:::

## Підсумок

- `ScheduledExecutorService` тримає сотні справ на кількох потоках: ті, що чекають, просто лежать у впорядкованій черзі.
- `scheduleAtFixedRate` тримає ритм і наздоганяє пропуски, `scheduleWithFixedDelay` гарантує паузу після роботи.
- Виняток мовчки скасовує всі наступні запуски. Тіло періодичної справи завжди в `try`/`catch`.
- Закриття скасовує періодичні справи, але чекає на відкладені одноразові.
- «Скасуй і заплануй знову» дає debounce, а справа, що планує сама себе, — довільний розклад.

Обидва пули, які ми бачили, мають одну спільну чергу. Коли завдання самі породжують нові завдання, цього замало, і в наступному уроці кожен потік отримає власну чергу, з якої ще й можна красти.
