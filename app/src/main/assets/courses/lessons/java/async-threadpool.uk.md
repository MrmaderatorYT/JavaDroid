# ThreadPoolExecutor: розмір, черга, відмови

Спитайте кількох програмістів, як працює пул із 2 основними потоками, максимумом 4 і чергою на 2 місця. Більшість скаже: «Спершу росте до чотирьох потоків, а тоді складає в чергу». Перевірмо. Здамо завдання по одному, жодне з яких не закінчується, доки ми не дозволимо, і щоразу подивимося на стан пулу.

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class Main {
    public static void main(String[] args) {
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2, 4,                           // основних, максимум
                10, TimeUnit.SECONDS,           // скільки живе зайвий
                new ArrayBlockingQueue<>(2));   // черга

        for (int i = 1; i <= 7; i++) {
            try {
                pool.execute(() -> {
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                System.out.println(i + ": потоків " + pool.getPoolSize()
                        + ", у черзі " + pool.getQueue().size());
            } catch (RejectedExecutionException e) {
                System.out.println(i + ": відмова");
            }
        }
        release.countDown();
        pool.close();
        System.out.println("виконано " + pool.getCompletedTaskCount());
    }
}
```
```output
1: потоків 1, у черзі 0
2: потоків 2, у черзі 0
3: потоків 2, у черзі 1
4: потоків 2, у черзі 2
5: потоків 3, у черзі 2
6: потоків 4, у черзі 2
7: відмова
виконано 6
```

Третє й четверте завдання лягли в чергу, хоча пул міг вирости. Нові потоки з'явилися аж тоді, коли черга **заповнилася**. Це найважливіша й найнеочевидніша риса `ThreadPoolExecutor`, і з неї випливає мало не все в цьому уроці.

## Порядок рішень

Коли завдання надходить, пул проходить чотири кроки:

```text
 завдання
    │
    ▼
 потоків < core? ──так──→ новий потік
    │ ні
    ▼
 черга приймає?  ──так──→ у чергу
    │ ні
    ▼
 потоків < max?  ──так──→ новий тимчасовий потік
    │ ні
    ▼
 відмова (RejectedExecutionHandler)
```

Чому саме так? Автори вважали: `core` — це розмір, за якого машина працює найкраще. Доки черга приймає роботу, пул справляється, і плодити потоки понад оптимум немає сенсу. Тимчасові потоки — аварійний режим. Коли навантаження спадає, потік, що простояв `keepAliveTime` без діла, зникає, і пул повертається до `core`.

> [!WARNING]
> Другий рядок діаграми має жорсткий наслідок. Якщо черга **безмежна**, вона завжди «приймає», і до `max` справа не дійде *ніколи*. Код `new ThreadPoolExecutor(2, 100, …, new LinkedBlockingQueue<>())` виглядає так, ніби пул виросте до ста потоків під навантаженням, а працюватимуть у ньому довіку два.

:::quiz
Пул створено з параметрами core = 5, max = 50 і `new LinkedBlockingQueue<>(1000)`. Надійшло 300 довгих завдань одразу. Скільки потоків працює?
- [ ] 50, бо завдань більше за максимум
- [ ] 300
- [x] 5
- [ ] Близько 30, пул підбирає розмір сам
! П'ять завдань отримали основні потоки, а 295 вмістилися в чергу. Шостий потік з'явиться, лише коли черга на тисячу місць заповниться вщерть. Щоб пул ріс раніше, зменшують чергу або піднімають `core`.
:::

## Що ховають готові фабрики

Методи `Executors` — це лише зручні комбінації тих самих параметрів:

| Фабрика | core / max | Черга | Чим ризикуєте |
|---|---|---|---|
| `newFixedThreadPool(n)` | n / n | безмежна | пам'ять: завдання копляться |
| `newSingleThreadExecutor()` | 1 / 1 | безмежна | те саме |
| `newCachedThreadPool()` | 0 / ∞ | `SynchronousQueue` | потоки: їх може стати тисячі |

Подивіться на останній рядок. Черга з нульовою місткістю приймає завдання, тільки якщо якийсь потік *просто зараз* чекає на роботу. Не чекає — пул створює новий, без жодної межі. Для сотень коротких справ чудово. Під наплив запитів — прямий шлях до `unable to create native thread`.

А `newFixedThreadPool` падає інакше: потоків стільки, скільки просили, зате черга росте, доки не з'їсть купу. Обидві фабрики добрі для невеликих програм. Для сервера чи застосунку, на який тиснуть ззовні, збирайте `ThreadPoolExecutor` самі: з обмеженою чергою й свідомо обраною відмовою.

## Коли місця немає

Відмова — це не аварія, а план. Пул каже: «більше не візьму», і хтось має вирішити, що робити. Готових варіантів чотири, усі вкладені в `ThreadPoolExecutor`:

- **`AbortPolicy`** (типова) кидає `RejectedExecutionException` тому, хто здає.
- **`CallerRunsPolicy`** виконує завдання в потоці того, хто здає.
- **`DiscardPolicy`** мовчки викидає завдання.
- **`DiscardOldestPolicy`** викидає найстаріше з черги й пробує ще раз.

Найцікавіша друга. Потік, який здає роботу, сам береться до неї, а отже, певний час не здає нової. Це знайомий нам зворотний тиск, і дістався він одним рядком:

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    public static void main(String[] args) {
        CountDownLatch busy = new CountDownLatch(1);
        AtomicInteger byPool = new AtomicInteger();
        AtomicInteger byMain = new AtomicInteger();
        Thread main = Thread.currentThread();

        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 1, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(1),
                new ThreadPoolExecutor.CallerRunsPolicy());

        for (int i = 0; i < 10; i++) {
            pool.execute(() -> {
                if (Thread.currentThread() == main) {
                    byMain.incrementAndGet();
                    return;
                }
                try {
                    busy.await();               // пул зайнятий надовго
                    byPool.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        busy.countDown();
        pool.close();
        System.out.println("виконав пул:  " + byPool);
        System.out.println("виконав main: " + byMain);
    }
}
```
```output
виконав пул:  2
виконав main: 8
```

Перше завдання зайняло єдиний потік, друге лягло в чергу, а решту вісім `main` мусив зробити сам. Якби кожне тривало секунду, він вісім секунд не здавав би нових, і пул мав би час наздогнати.

> [!WARNING]
> На Android `CallerRunsPolicy` у потоці інтерфейсу означає, що важке завдання раптом виконається просто в ньому, і екран замерзне. Те саме стосується потоку, що приймає мережеві з'єднання. Обирайте політику, знаючи, *хто* здає роботу.

`DiscardPolicy` доречна хіба для необов'язкового, як-от знімків телеметрії. Якщо обираєте її, рахуйте викинуте: власна політика пишеться лямбдою `(task, executor) -> dropped.incrementAndGet()`.

## Дайте потокам імена

У дампі потоків `pool-3-thread-7` нічого не каже. Свою фабрику потоків можна передати останнім аргументом:

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

public class Main {
    public static void main(String[] args) throws Exception {
        ThreadFactory factory = Thread.ofPlatform()
                .name("завантажувач-", 1)       // лічильник від 1
                .daemon(true)
                .factory();

        try (ExecutorService pool = Executors.newFixedThreadPool(2, factory)) {
            for (int i = 0; i < 2; i++) {
                String name = pool.submit(
                        () -> Thread.currentThread().getName()).get();
                System.out.println(name);
            }
        }
    }
}
```
```output
завантажувач-1
завантажувач-2
```

Тут видно ще одну дрібницю. Перше завдання вже завершилося, потік 1 вільний, а друге все одно отримало *новий* потік. Доки працівників менше за `core`, пул створює нових і не шукає вільних.

Через фабрику зручно також задати daemon, пріоритет і обробник непійманих винятків.

## Скільки потоків потрібно

Запитання зі співбесід і з життя. Відповідь залежить від того, *що робить* потік, коли завдання триває.

**Обчислення (CPU).** Потік весь час гріє процесор. Більше потоків, ніж ядер, лише додасть перемикань. Отже, кількість потоків дорівнює кількості ядер, інколи плюс один про запас.

**Очікування (IO).** Потік відправив запит і 95 % часу спить. Ядро тим часом вільне, тож потоків може бути значно більше. Просту оцінку дав Браян Ґетц у книжці *Java Concurrency in Practice*:

```text
потоків = ядра × (1 + час очікування / час обчислення)
```

```java run
int cores = 8;      // своє покаже availableProcessors()
IntBinaryOperator threads = (wait, compute) ->
        cores * (compute + wait) / compute;

System.out.println("обчислення:          " + threads.applyAsInt(0, 10));
System.out.println("запит 90 мс + 10 мс: " + threads.applyAsInt(90, 10));
System.out.println("запит 495 + 5 мс:    " + threads.applyAsInt(495, 5));
```
```output
обчислення:          8
запит 90 мс + 10 мс: 80
запит 495 + 5 мс:    800
```

Третій рядок натякає: щойно робота стає суцільним очікуванням, формула просить сотні потоків, і платформні для цього заважкі. Там починається територія віртуальних.

> [!NOTE]
> Формула — це початкова точка для вимірювань, а не істина. Вона нічого не знає про пул з'єднань бази на 20 місць, про ліміт чужого API чи про пам'ять. Вузьким місцем стане найтісніший із ресурсів.

### Закон Літтла: перевірка на серветці

Є ще одна формула, напрочуд проста й водночас доведена теорема: **L = λ × W**. Середня кількість завдань у системі дорівнює швидкості надходження, помноженій на час перебування.

Приходить 200 запитів за секунду, кожен триває 0,25 с. Отже, у середньому *одночасно* виконується 200 × 0,25 = 50 запитів. Пул на 20 потоків таке не потягне, хоч би якою була черга. А якщо база раптом почала відповідати за секунду, одночасних стане 200. Нічого, крім бази, не змінилося, а пул, якого вистачало з запасом, тріщить. Ось чому сервіси падають «на рівному місці».

:::quiz
До пулу надходить 100 завдань за секунду, кожне триває 40 мс чистого очікування. Скільки потоків потрібно щонайменше?
- [ ] 100
- [x] 4, а з запасом на сплески — трохи більше
- [ ] 40
- [ ] Стільки, скільки ядер
! За законом Літтла 100 × 0,04 = 4 завдання одночасно. Рівно чотири потоки були б завантажені на 100 %, і від найменшого сплеску черга почала б рости, тому беруть із запасом. Кількість ядер важить для обчислень, а тут потоки лише чекають.
:::

## Пул, що чекає сам на себе

Найпідступніша помилка з пулами не потребує жодного замка. Завдання здає підзавдання *в той самий пул* і чекає на результат:

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class Main {
    public static void main(String[] args) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1);

        Future<String> report = pool.submit(() -> {
            Future<String> part = pool.submit(() -> "таблиця");
            return "звіт з частиною: " + part.get();    // чекаємо… на кого?
        });

        try {
            System.out.println(report.get(150, TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            System.out.println("зависло: звіт чекає на частину,");
            System.out.println("а частина в черзі чекає на потік звіту");
        }
        pool.shutdownNow();
        System.out.println("закрито: "
                + pool.awaitTermination(1, TimeUnit.SECONDS));
    }
}
```
```output
зависло: звіт чекає на частину,
а частина в черзі чекає на потік звіту
закрито: true
```

Це **дедлок пулу** (thread pool deadlock, він же starvation deadlock). Пошук дедлоків у `jstack` його не помітить: кола із замків немає, просто всі потоки «чекають». Із пулом на десять потоків станеться те саме, лише рідше: коли десять звітів прийдуть одночасно. Тобто не на тестах, а в п'ятницю ввечері.

Ліки:

1. Не чекайте всередині пулу на завдання того самого пулу. Для різних рівнів роботи — різні пули.
2. Будуйте ланцюжок без очікування, через `CompletableFuture`.
3. Для задач, які природно діляться на підзадачі, беріть `ForkJoinPool`: його `join` уміє працювати, а не спати.

> [!DEEP]
> `ThreadPoolExecutor` має гачки для спадкоємців: `beforeExecute`, `afterExecute`, `terminated`. Ними міряють тривалість завдань, встановлюють і прибирають `ThreadLocal`, рахують помилки. А стан пулу й кількість працівників пул тримає в одному `AtomicInteger` на ім'я `ctl`: старші три біти — стан, решта — лічильник. Одне число можна змінити одним CAS, і стан ніколи не розійдеться з кількістю.

:::exercise Правдивий пул
Збудуйте пул для справ, яких не можна губити мовчки: 2 потоки (основних і максимум порівну), черга на 3 завдання, а понад те — відмова, яку рахує `rejected`.

Допишіть `createPool`. Програма здає 10 завдань, що чекають на засувці, тож у пулі має вміститися рівно 5, а 5 буде відхилено. Вивід друкує вже готовий `main`.

@hint Конструктор: `new ThreadPoolExecutor(core, max, 0, TimeUnit.SECONDS, черга, обробник)`.
@hint Обробник відмови — лямбда з двома параметрами: `(task, executor) -> …`.

```java starter jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final AtomicInteger rejected = new AtomicInteger();

    static ThreadPoolExecutor createPool() {
        // TODO: обмежена черга на 3 і обробник, що рахує відмови
        return new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>());
    }

    public static void main(String[] args) {
        ThreadPoolExecutor pool = createPool();
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger done = new AtomicInteger();
        for (int i = 0; i < 10; i++) {
            pool.execute(() -> {
                try {
                    gate.await();
                    done.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        System.out.println("потоків " + pool.getPoolSize()
                + ", у черзі " + pool.getQueue().size());
        gate.countDown();
        pool.close();
        System.out.println("виконано " + done + ", відхилено " + rejected);
    }
}
```
```java solution jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final AtomicInteger rejected = new AtomicInteger();

    static ThreadPoolExecutor createPool() {
        return new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(3),
                (task, executor) -> rejected.incrementAndGet());
    }

    public static void main(String[] args) {
        ThreadPoolExecutor pool = createPool();
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger done = new AtomicInteger();
        for (int i = 0; i < 10; i++) {
            pool.execute(() -> {
                try {
                    gate.await();
                    done.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        System.out.println("потоків " + pool.getPoolSize()
                + ", у черзі " + pool.getQueue().size());
        gate.countDown();
        pool.close();
        System.out.println("виконано " + done + ", відхилено " + rejected);
    }
}
```
```output
потоків 2, у черзі 3
виконано 5, відхилено 5
```
:::

## Підсумок

- Порядок такий: основні потоки, потім **черга**, потім додаткові потоки, потім відмова. З безмежною чергою `max` нічого не важить.
- `newFixedThreadPool` ризикує пам'яттю, `newCachedThreadPool` — кількістю потоків. Під зовнішнім навантаженням збирайте пул самі.
- Відмова — частина задуму. `CallerRunsPolicy` дає зворотний тиск, якщо потік, що здає, можна сповільнити.
- Обчислення: потоків як ядер. Очікування: більше, за формулою, а точніше — за вимірами. Закон Літтла підкаже нижню межу.
- Не чекайте в пулі на завдання того самого пулу.

Поки що завдання виконувалися «якнайшвидше». А якщо треба «за п'ять секунд» або «щохвилини»? Для цього є окремий різновид пулу.
