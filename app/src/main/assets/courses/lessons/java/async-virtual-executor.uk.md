# Віртуальні потоки на практиці

Найзрозуміліший серверний код виглядає так: прийшов запит, для нього є потік, і цей потік робить усе від початку до кінця. Запитав базу — почекав. Запитав сусідній сервіс — почекав. Відповів. Цей стиль зветься **thread-per-request**, «потік на запит», і його люблять за те, що код читається згори вниз, `try`/`catch` працює, а в трасуванні видно весь шлях.

Стиль мав одну ваду: потоків не вистачало. Платформний потік важкий, кілька тисяч — уже проблема. Тож пули обмежували, запити шикувалися в чергу, а ті, хто хотів більшого, переписували все на зворотні виклики й `CompletableFuture`. Ми щойно пройшли цим шляхом і бачили, чого він коштує.

Віртуальні потоки прибирають причину, а не наслідок. Як вони влаштовані, ви вже знаєте з розділу про потоки: JVM знімає віртуальний потік із носія, коли він чекає. Тепер навчимося ними працювати щодня.

## Executor, який нічого не береже

```java run jvm
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static long serve(ExecutorService executor, int requests) {
        AtomicInteger done = new AtomicInteger();
        long start = System.nanoTime();
        try (executor) {
            for (int i = 0; i < requests; i++) {
                executor.submit(() -> {
                    Thread.sleep(Duration.ofMillis(50));    // «база»
                    return done.incrementAndGet();
                });
            }
        }
        System.out.print(done + " запитів за ");
        return (System.nanoTime() - start) / 1_000_000;
    }

    public static void main(String[] args) {
        System.out.println(serve(Executors.newFixedThreadPool(50), 1000)
                + " мс (пул на 50)");
        System.out.println(serve(Executors.newVirtualThreadPerTaskExecutor(), 1000)
                + " мс (віртуальні)");
    }
}
```
```output any
1000 запитів за 1089 мс (пул на 50)
1000 запитів за 79 мс (віртуальні)
```

`newVirtualThreadPerTaskExecutor()` — той самий інтерфейс `ExecutorService`, тож решта коду не змінилася. Але це *не пул*. На кожне завдання створюється новий потік, який після завершення зникає. Черги немає, межі немає, повторного використання теж.

Рахунок простий. П'ятдесят потоків обслуговують тисячу запитів двадцятьма хвилями по 50 мс, тобто близько секунди. Тисяча віртуальних чекає всі свої 50 мс *одночасно*. Згадайте закон Літтла: пропускна здатність дорівнює кількості одночасних завдань, поділеній на тривалість. Віртуальні потоки не роблять запит швидшим, вони лише дозволяють тримати більше одночасних.

> [!WARNING]
> Не кладіть віртуальні потоки в пул: ні `newFixedThreadPool(200, Thread.ofVirtual().factory())`, ні щось подібне. Пул існує, щоб заощаджувати дорогі потоки. Віртуальний потік коштує приблизно як об'єкт у купі, заощаджувати нічого. Потрібне обмеження — обмежуйте *ресурс*, а не потоки.

## Та сама задача двома способами

Порівняймо чесно. Треба знайти користувача, потім *одночасно* запитати його замовлення й бонуси, скласти рядок, а якщо бонуси недоступні, вважати їх нулем.

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static String user(int id) {
        return "Оля";
    }

    static int orders(String user) {
        return 3;
    }

    static int bonus(String user) {
        throw new IllegalStateException("сервіс бонусів лежить");
    }

    // Спосіб 1: ланцюг, жоден потік не чекає
    static CompletableFuture<String> chained(int id, ExecutorService io) {
        return CompletableFuture.supplyAsync(() -> user(id), io)
                .thenCompose(name -> {
                    var orders = CompletableFuture
                            .supplyAsync(() -> orders(name), io);
                    var bonus = CompletableFuture
                            .supplyAsync(() -> bonus(name), io)
                            .exceptionally(e -> 0);
                    return orders.thenCombine(bonus,
                            (o, b) -> name + ": " + o + " зам., " + b + " бон.");
                });
    }

    // Спосіб 2: звичайний код, потік чекає, і це дешево
    static String direct(int id, ExecutorService io) throws Exception {
        String name = user(id);
        Future<Integer> orders = io.submit(() -> orders(name));
        Future<Integer> bonus = io.submit(() -> bonus(name));
        int points;
        try {
            points = bonus.get();
        } catch (ExecutionException e) {
            points = 0;
        }
        return name + ": " + orders.get() + " зам., " + points + " бон.";
    }

    public static void main(String[] args) throws Exception {
        try (ExecutorService io = Executors.newVirtualThreadPerTaskExecutor()) {
            System.out.println(chained(7, io).join());
            System.out.println(io.submit(() -> direct(7, io)).get());
        }
    }
}
```
```output
Оля: 3 зам., 0 бон.
Оля: 3 зам., 0 бон.
```

Відповідь однакова. Різниця в тому, що було б далі. Додайте в `direct` цикл повторів, умову, `finally`, крапку зупину в налагоджувачі, і все запрацює, бо це звичайна Java. У `chained` для кожного з цих бажань доведеться шукати окремий метод або писати рекурсію. А коли щось упаде, трасування покаже рядок у `direct`, де ми чекали, і причину в `bonus`. У ланцюга ж більшість рядків трасування — це нутрощі `CompletableFuture`.

Чи означає це, що минулі два уроки були марні? Ні. `CompletableFuture` лишається доречним там, де результат приходить *зі зворотного виклику* (бібліотеки з асинхронним API, `HttpClient.sendAsync`, події інтерфейсу), де потрібно «перший із кількох», і всюди, де віртуальних потоків немає. Але як спосіб *не чекати заради економії потоків* він свою роль відіграв.

:::quiz
Команда перейшла з пулу на 100 потоків на віртуальні. Сервіс рахує хеші паролів, і кожен запит на 100 % завантажує ядро на 200 мс. Що зміниться?
- [ ] Пропускна здатність зросте в десятки разів
- [x] Майже нічого: вузьке місце — процесор, а ядер не побільшало
- [ ] Кожен запит триватиме менше
- [ ] Віртуальні потоки зникнуть посеред обчислень
! Віртуальні потоки виграють на *очікуванні*. Обчислення займають носія повністю, а носіїв стільки, скільки ядер. Ще й справедливості менше: віртуальний потік, який рахує без пауз, носія добровільно не звільняє.
:::

## Обмежуйте ресурс, а не потоки

Пул на 50 потоків виконував непомітну додаткову службу: до бази ніколи не йшло більше ніж 50 запитів. Прибравши пул, ми прибрали й запобіжник. Десять тисяч віртуальних потоків чемно постукають у базу, розраховану на двадцять з'єднань, і покладуть її.

Запобіжник потрібно поставити явно. Ми знаємо його ім'я:

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final Semaphore connections = new Semaphore(20);
    static final AtomicInteger active = new AtomicInteger();
    static final AtomicInteger peak = new AtomicInteger();

    static int query(int id) throws InterruptedException {
        connections.acquire();
        try {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            Thread.sleep(5);
            active.decrementAndGet();
            return id;
        } finally {
            connections.release();
        }
    }

    public static void main(String[] args) {
        AtomicInteger answered = new AtomicInteger();
        try (ExecutorService io = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 500; i++) {
                int id = i;
                io.submit(() -> {
                    query(id);
                    return answered.incrementAndGet();
                });
            }
        }
        System.out.println("відповідей " + answered);
        System.out.println("до бази не більше 20: " + (peak.get() <= 20));
    }
}
```
```output
відповідей 500
до бази не більше 20: true
```

Решта 480 потоків чекають у черзі семафора, і це нікого не турбує: потік, що чекає, — лише невеликий шматок стеку в купі. Перевага проти пулу ще й у точності. Для бази один семафор, для повільного сервісу інший, а решта коду не обмежена нічим.

> [!TIP]
> Семафор обмежує одночасні *звертання*, але не кількість запитів, які чекають. Якщо запити надходять швидше, ніж база встигає, черга перед семафором росте без кінця. Для зовнішнього навантаження беріть `tryAcquire` з таймаутом і чесно відповідайте «перевантажено».

## Кожному потоку своє? Уже ні

`ThreadLocal` здавна використовували як кеш: «створити важкий об'єкт дорого, тож хай у кожного потоку буде свій». Це працює, коли потоків двадцять і вони живуть роками. А тепер порахуймо, скільки буферів створиться на тисячу завдань:

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static int buffersFor(ExecutorService executor) {
        AtomicInteger created = new AtomicInteger();
        ThreadLocal<byte[]> buffer = ThreadLocal.withInitial(() -> {
            created.incrementAndGet();
            return new byte[1024];
        });
        try (executor) {
            for (int i = 0; i < 1000; i++) {
                executor.execute(() -> buffer.get()[0] = 1);
            }
        }
        return created.get();
    }

    public static void main(String[] args) {
        int pooled = buffersFor(Executors.newFixedThreadPool(4));
        System.out.println("пул: не більше 4 → " + (pooled <= 4));
        System.out.println("віртуальні: "
                + buffersFor(Executors.newVirtualThreadPerTaskExecutor()));
    }
}
```
```output
пул: не більше 4 → true
віртуальні: 1000
```

Віртуальний потік виконує одне завдання й зникає, тож «кеш на потік» створюється щоразу наново й не допомагає нікому. Технічно `ThreadLocal` працює, але для кешування важких об'єктів він тут шкідливий. Спільні незмінні об'єкти (наприклад, `DateTimeFormatter`) просто тримайте в `static final`. А щоб передавати контекст запиту, є новий механізм, `ScopedValue`, і він чекає в наступному уроці.

:::quiz
Після переходу на віртуальні потоки сервіс почав отримувати від бази «too many connections». Яке виправлення найкраще?
- [ ] Повернути `newFixedThreadPool`, адже віртуальні потоки ненадійні
- [ ] Обмежити кількість носіїв параметром JVM
- [ ] Додати `Thread.sleep` перед кожним запитом
- [x] Поставити семафор або пул з'єднань саме перед базою
! Обмежений ресурс тут — з'єднання, його й треба стерегти. Обмеження носіїв не допоможе: віртуальний потік звільняє носія, доки чекає на базу, тож одночасних запитів лишиться стільки ж. Пул потоків спрацює, але водночас обмежить усе, що бази не стосується.
:::

## Приковані потоки: діагностика на Java 21

Коли віртуальний потік чекає, JVM знімає його з носія. Але в Java 21 є обставини, за яких зняти не можна, і потік **прикований** (pinned): він чекає всередині `synchronized` або в стеку є нативний метод. Носій спить разом із ним. Носіїв мало, стільки ж, скільки ядер. Кілька прикутих потоків — і стоять *усі* віртуальні потоки програми.

```java
synchronized (lock) {
    return socket.getInputStream().read();   // носій спить разом із нами
}
```

Коротке `synchronized` без очікування всередині цілком безпечне. Шукати треба лише поєднання «монітор + довге очікування». Виправлення механічне: замінити на `ReentrantLock`.

```java
lock.lock();
try {
    return socket.getInputStream().read();   // носій вільний
} finally {
    lock.unlock();
}
```

Як знайти такі місця, коли вони в чужій бібліотеці? На Java 21 є два способи:

```text
$ java -Djdk.tracePinnedThreads=short Main
VirtualThread[#20]/runnable@ForkJoinPool-1-worker-1 reason:MONITOR
    Main.slow(Main.java:12) <== monitors:1

$ jfr print --events jdk.VirtualThreadPinned запис.jfr
```

Перший друкує рядок коду, який прикував носія. Другий читає запис Java Flight Recorder: подію пишуть, якщо приковування тривало довше за 20 мс.

> [!NOTE]
> Починаючи з Java 24 (JEP 491) монітори більше не приковують: JVM навчилася знімати з носія й потік у `synchronized`. Властивість `jdk.tracePinnedThreads` там прибрано, а подія JFR лишилася для рідких випадків із нативним кодом. Якщо працюєте на 25, масово міняти `synchronized` на `ReentrantLock` не потрібно.

Звичайний дамп `jstack` віртуальних потоків не показує: їх могли б бути мільйони. Для них є окрема команда, яка вміє й JSON:

```text
$ jcmd <pid> Thread.dump_to_file -format=json потоки.json
```

> [!DEEP]
> Імен віртуальні потоки типово не мають, і в журналі замість імені буде порожнє місце. Дати ім'я можна фабрикою: `Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("запит-", 0).factory())`. Ще дві властивості варто пам'ятати: віртуальні потоки завжди daemon, а їхній пріоритет завжди звичайний, і змінити це не можна.

## Короткий порадник

| Робота | Що взяти |
|---|---|
| Багато очікування: мережа, база, файли | віртуальний потік на завдання |
| Обчислення | пул за кількістю ядер, `ForkJoinPool` |
| Обмежений ресурс | `Semaphore` перед ним |
| API зі зворотними викликами | `CompletableFuture` |
| За розкладом | `ScheduledExecutorService`, що запускає віртуальні |

А на Android? Методу `newVirtualThreadPerTaskExecutor()` в Android SDK немає. Там і далі користуються звичайними пулами або корутинами Kotlin. Приклади цього уроку виконує вбудована в JavaDroid JVM.

:::exercise Паралельна мапа з лімітом
Напишіть метод `mapLimited(items, limit, work)`. Він застосовує `work` до кожного елемента у власному віртуальному потоці, але одночасно працює не більше ніж `limit` потоків. Результати повертає списком у *початковому* порядку.

Програма перевіряє порядок і найбільшу кількість одночасних.

@hint Усередині: `Semaphore`, список `Future` і `try (var io = Executors.newVirtualThreadPerTaskExecutor())`.
@hint Завдання: `acquire()`, а далі `try { return work.apply(item); } finally { release(); }`.
@hint Спершу здайте всі, потім у другому циклі збирайте `get()`: порядок збережеться сам.

```java starter jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

public class Main {
    static <T, R> List<R> mapLimited(List<T> items, int limit,
                                     Function<T, R> work) throws Exception {
        // TODO: віртуальний потік на елемент, семафор на limit
        return new ArrayList<>();
    }

    static final AtomicInteger active = new AtomicInteger();
    static final AtomicInteger peak = new AtomicInteger();

    static String load(int id) {
        peak.accumulateAndGet(active.incrementAndGet(), Math::max);
        try {
            Thread.sleep(20 + (id * 7) % 30);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        active.decrementAndGet();
        return "№" + id;
    }

    public static void main(String[] args) throws Exception {
        List<Integer> ids = List.of(1, 2, 3, 4, 5, 6, 7, 8);
        System.out.println(mapLimited(ids, 3, id -> load(id)));
        System.out.println("ліміт дотримано: "
                + (peak.get() >= 1 && peak.get() <= 3));
    }
}
```
```java solution jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

public class Main {
    static <T, R> List<R> mapLimited(List<T> items, int limit,
                                     Function<T, R> work) throws Exception {
        Semaphore slots = new Semaphore(limit);
        List<Future<R>> futures = new ArrayList<>();
        try (var io = Executors.newVirtualThreadPerTaskExecutor()) {
            for (T item : items) {
                futures.add(io.submit(() -> {
                    slots.acquire();
                    try {
                        return work.apply(item);
                    } finally {
                        slots.release();
                    }
                }));
            }
            List<R> results = new ArrayList<>();
            for (Future<R> future : futures) results.add(future.get());
            return results;
        }
    }

    static final AtomicInteger active = new AtomicInteger();
    static final AtomicInteger peak = new AtomicInteger();

    static String load(int id) {
        peak.accumulateAndGet(active.incrementAndGet(), Math::max);
        try {
            Thread.sleep(20 + (id * 7) % 30);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        active.decrementAndGet();
        return "№" + id;
    }

    public static void main(String[] args) throws Exception {
        List<Integer> ids = List.of(1, 2, 3, 4, 5, 6, 7, 8);
        System.out.println(mapLimited(ids, 3, id -> load(id)));
        System.out.println("ліміт дотримано: "
                + (peak.get() >= 1 && peak.get() <= 3));
    }
}
```
```output
[№1, №2, №3, №4, №5, №6, №7, №8]
ліміт дотримано: true
```
:::

## Підсумок

- `newVirtualThreadPerTaskExecutor()` дає кожному завданню власний потік. Простий код «потік на запит» знову масштабується.
- Виграш є там, де чекають. Обчислення він не пришвидшить.
- Віртуальні потоки не кладуть у пул, а межі ставлять на ресурс: `Semaphore`, пул з'єднань.
- `ThreadLocal` як кеш утрачає сенс, бо потік живе одне завдання.
- На Java 21 довге очікування в `synchronized` приковує носія. Шукайте такі місця через `jdk.tracePinnedThreads` або JFR; з Java 24 цього обмеження немає.

Потоки стали дешевими, і ми сміливо запускаємо їх купами. Лишилося питання: хто простежить, щоб жоден не загубився, коли сусід упав? Відповідь — структурована конкурентність.
