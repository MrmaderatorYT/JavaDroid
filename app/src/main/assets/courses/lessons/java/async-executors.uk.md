# ExecutorService, Callable і Future

Весь розділ про потоки ми писали `new Thread(…)`, `start()`, `join()`. Для навчання годиться. Тепер уявіть сервер, який так обробляє кожен запит. Прийшло десять тисяч запитів, створено десять тисяч платформних потоків, кожен із власним стеком, і процес гине від `OutOfMemoryError: unable to create native thread`. І навіть якщо не гине: створення потоку коштує десятки мікросекунд, а сама робота могла тривати п'ять.

До того ж `Runnable` нічого не повертає. Щоб дізнатися результат, ми клали його в масив чи поле. А виняток усередині потоку просто друкувався в консоль, і той, хто потік запустив, нічого про біду не знав.

Корінь усіх цих незручностей один: ми змішали **що зробити** і **хто це зробить**. Розділімо їх.

## Завдання окремо, працівники окремо

`ExecutorService` — це бюро, куди здають завдання. Усередині кілька потоків-працівників і черга, рівно той взірець «виробник-споживач», який ми щойно вивчали. Потік закінчив одне завдання й бере наступне, а не вмирає.

```text
 submit(завдання)
      │        черга              працівники
      ▼   ┌───┬───┬───┬───┐     ┌──────────┐
      ──→ │ 7 │ 6 │ 5 │ 4 │ ──→ │ потік 1  │ робить 1
          └───┴───┴───┴───┘     │ потік 2  │ робить 2
                                │ потік 3  │ робить 3
                                └──────────┘
```

Найпростіше бюро відкриває фабричний клас `Executors`:

```java run jvm
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    public static void main(String[] args) {
        AtomicInteger done = new AtomicInteger();
        Set<String> workers = ConcurrentHashMap.newKeySet();

        try (ExecutorService pool = Executors.newFixedThreadPool(3)) {
            for (int i = 0; i < 100; i++) {
                pool.execute(() -> {
                    workers.add(Thread.currentThread().getName());
                    done.incrementAndGet();
                });
            }
        }   // тут чекаємо, доки все виконають

        System.out.println("виконано завдань: " + done);
        System.out.println("потоків не більше 3: " + (workers.size() <= 3));
    }
}
```
```output
виконано завдань: 100
потоків не більше 3: true
```

Сто завдань, три потоки. Зверніть увагу на `try (…)`: починаючи з Java 19 `ExecutorService` реалізує `AutoCloseable`, і `close()` чекає, доки всі завдання завершаться. Що саме він робить і що робити на давніших версіях, побачимо наприкінці.

## Callable: завдання з результатом

`Runnable` — це `void run()`, без результату й без перевірюваних винятків. Поруч із ним є `Callable<V>` з методом `V call() throws Exception`. Таке завдання вміє і повернути значення, і чесно зламатися.

Але результат з'явиться *колись*, а метод `submit` повертається одразу. Що він може віддати? Квитанцію. У хімчистці вам не дають чисте пальто відразу, а дають номерок, за яким його потім заберуть. Такий номерок зветься `Future<V>`.

```java run jvm
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static long sumOfSquares(int from, int to) {
        long sum = 0;
        for (long i = from; i <= to; i++) sum += i * i;
        return sum;
    }

    public static void main(String[] args) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Long> left = pool.submit(() -> sumOfSquares(1, 500));
            Future<Long> right = pool.submit(() -> sumOfSquares(501, 1000));

            // тут можна робити щось своє, доки пул рахує
            long total = left.get() + right.get();
            System.out.println("сума квадратів: " + total);
            System.out.println("готово: " + left.isDone());
        }
    }
}
```
```output
сума квадратів: 333833500
готово: true
```

`get()` чекає на результат, якщо його ще немає, або повертає одразу, якщо є. Усе, що зробило завдання, happens-before повернення з `get()`, тож додаткової синхронізації для результату не потрібно.

> [!WARNING]
> Найпоширеніша помилка новачка — `pool.submit(task).get()` в одному рядку всередині циклу. Ви здаєте завдання й одразу чекаєте, потім здаєте наступне. Працює все строго по черзі, лише повільніше, ніж без пулу. Спершу здайте **всі** завдання й зберіть `Future` у список, а тоді забирайте результати.

:::quiz
Три незалежні завдання тривають 1, 2 і 3 секунди, у пулі 3 потоки. Код здає всі три, а потім по черзі викликає `get()`. Скільки це займе?
- [ ] 6 секунд, бо `get()` викликають послідовно
- [x] Близько 3 секунд
- [ ] Близько 1 секунди
- [ ] 2 секунди, у середньому
! Завдання почалися одночасно. Перший `get()` чекає секунду, другий ще одну, третій ще одну, разом три: стільки, скільки триває найдовше. Послідовність `get()` не заважає, бо робота вже йде.
:::

## Куди дівся виняток

Завдання виконується в чужому потоці, тож `throw` звідти не може прилетіти прямо до нас. `Future` запам'ятовує виняток і видає його, коли ми прийдемо по результат, загорнутий в `ExecutionException`. Справжня причина — у `getCause()`:

```java run jvm
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Integer> age = pool.submit(() -> Integer.parseInt("сорок"));
            try {
                System.out.println(age.get());
            } catch (ExecutionException e) {
                System.out.println("завдання впало: " + e.getCause());
            }

            Future<Integer> next = pool.submit(() -> 6 * 7);
            try {
                System.out.println("пул живий, відповідь " + next.get());
            } catch (ExecutionException e) {
                System.out.println("сюди не дійдемо");
            }
        }
    }
}
```
```output
завдання впало: java.lang.NumberFormatException: For input string: "сорок"
пул живий, відповідь 42
```

Потік-працівник пережив чужу помилку й узявся до наступного завдання. Виняток нікого не зачепив, він просто чекав у своїй квитанції. А `ExecutionException` перевірюваний, тож компілятор нагадає про нього в кожному місці, де ви забираєте результат. Це слушне нагадування: чужа робота може не вдатися.

### submit проти execute

Обидва методи здають завдання, але з помилками поводяться зовсім по-різному.

- `execute(runnable)` — виняток долітає до верху потоку-працівника, спрацьовує обробник непійманих винятків, і трасування видно в консолі. Потік гине, пул створює новий.
- `submit(…)` — виняток ховається у `Future`. Якщо `get()` ніхто не викличе, **про помилку не дізнається ніхто**.

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        CountDownLatch noticed = new CountDownLatch(1);
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            System.out.println("обробник бачить: " + e.getMessage());
            noticed.countDown();
        });

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            pool.submit(() -> {
                throw new IllegalStateException("тихо зникло");
            });
            pool.execute(() -> {
                throw new IllegalStateException("гучно впало");
            });
        }
        noticed.await();
        System.out.println("кінець");
    }
}
```
```output
обробник бачить: гучно впало
кінець
```

> [!TIP]
> Правило просте: якщо результат `submit` ви не зберегли, замініть його на `execute` або загорніть тіло завдання у власний `try`/`catch` із записом у журнал. «Воно чомусь не працює, а помилок немає» майже завжди означає забутий `Future`.

## Скасування і таймаут

Чекати вічно не обов'язково. `get(час, одиниця)` кидає `TimeoutException`, якщо не встигли. Але таймаут означає лише, що *ми* перестали чекати. Завдання й далі працює й займає потік. Щоб спинити його, потрібен `cancel(true)`, який перериває потік-працівника:

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class Main {
    public static void main(String[] args) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch cleaned = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<String> slow = pool.submit(() -> {
                started.countDown();
                try {
                    Thread.sleep(10_000);
                    return "дочекалися";
                } finally {
                    cleaned.countDown();        // нас перервали
                }
            });
            started.await();                    // уже виконується
            try {
                slow.get(50, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                System.out.println("задовго, скасовуємо");
                slow.cancel(true);
            }
            cleaned.await();
            System.out.println("скасовано: " + slow.isCancelled());
        }
        System.out.println("пул закрито без чекання");
    }
}
```
```output
задовго, скасовуємо
скасовано: true
пул закрито без чекання
```

Скасування ввічливе, як і будь-яке переривання: завдання, що крутить обчислення й не перевіряє `Thread.interrupted()`, його не помітить. Якщо ж завдання ще в черзі, `cancel` просто не дасть йому початися. А `get()` на скасованому `Future` кидає `CancellationException`.

## Гурт завдань: invokeAll та invokeAny

`invokeAll` приймає колекцію завдань, чекає на **всі** й повертає список `Future` у *тому самому порядку*, в якому були завдання. `invokeAny` повертає результат **першого успішного**, а решту скасовує.

```java run jvm
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static Callable<String> mirror(String name, int millis, boolean works) {
        return () -> {
            Thread.sleep(millis);
            if (!works) throw new IllegalStateException(name + " лежить");
            return name;
        };
    }

    public static void main(String[] args) throws Exception {
        List<Callable<String>> mirrors = List.of(
                mirror("Київ", 10, false),
                mirror("Львів", 250, true),
                mirror("Одеса", 60, true));

        try (ExecutorService pool = Executors.newFixedThreadPool(3)) {
            System.out.println("найшвидше дзеркало: " + pool.invokeAny(mirrors));

            for (Future<String> f : pool.invokeAll(mirrors)) {
                System.out.println(f.state() + " " + (f.state()
                        == Future.State.SUCCESS ? f.resultNow()
                        : f.exceptionNow().getMessage()));
            }
        }
    }
}
```
```output
найшвидше дзеркало: Одеса
FAILED Київ лежить
SUCCESS Львів
SUCCESS Одеса
```

«Київ» відповів найшвидше, але помилкою, тому `invokeAny` його не зарахував. Виняток він кине, лише якщо не впорався жоден. А після `invokeAll` усі `Future` гарантовано завершені, тож тут зручні методи з Java 19: `state()` каже, чим скінчилося, а `resultNow()` і `exceptionNow()` віддають результат або причину без перевірюваних винятків. На незавершеному завданні вони кинуть `IllegalStateException`.

:::quiz
Треба завантажити 20 картинок і показати їх у початковому порядку. Одна може не завантажитися, решту все одно показуємо. Що взяти?
- [x] `invokeAll`, а потім перевірити кожен `Future` окремо
- [ ] `invokeAny`, бо він терпить помилки
- [ ] `execute` для кожної картинки
- [ ] `submit(…).get()` у циклі
! `invokeAll` зберігає порядок і не кидає винятку через окреме завдання: помилка сидить у своєму `Future`. `invokeAny` поверне лише одну картинку. `execute` не дасть результатів, а `get()` одразу після `submit` завантажуватиме по одній.
:::

## Закрити бюро

Потоки пулу звичайні, не daemon. Якщо пул не закрити, `main` закінчиться, а програма висітиме: працівники чекають нових завдань. Способів закрити кілька:

| Метод | Нові завдання | Черга | Ті, що виконуються |
|---|---|---|---|
| `shutdown()` | відхиляє | доробить | доробить |
| `shutdownNow()` | відхиляє | повертає списком | перериває |
| `close()` (Java 19) | відхиляє | доробить | чекає на всі |

`shutdown()` не чекає, він лише зачиняє двері. Чекає `awaitTermination(час, одиниця)` і повертає `false`, якщо час минув. До появи `close()` усі писали такий взірець, і він досі потрібен там, де чекати вічно не можна:

```java
pool.shutdown();                                   // нових не беремо
try {
    if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
        pool.shutdownNow();                        // досить чемності
    }
} catch (InterruptedException e) {
    pool.shutdownNow();
    Thread.currentThread().interrupt();
}
```

`close()` — це `shutdown()` і очікування без обмеження часу. Якщо якесь завдання зависло, зависне й `close()` (хіба що перервуть потік, який у ньому чекає: тоді він викличе `shutdownNow()`). Тож `try (…)` чудовий для короткої роботи з відомим кінцем, а пул, який живе разом із застосунком, закривають взірцем вище. На Android метод `close()` з'явився лише у версії 16 (API 36), тому там також користуються `shutdown()`.

> [!NOTE]
> Пул — річ довговічна. Створювати його в кожному методі й одразу закривати означає знову платити за народження потоків. Зазвичай пул один на вид роботи, живе в полі застосунку й закривається разом із ним. Виняток — пул віртуальних потоків, про який скоро поговоримо: він дешевий, і його створюють на кожну справу.

:::exercise Паралельний підрахунок простих
Порахуйте, скільки простих чисел від 1 до `limit` включно, розділивши діапазон на `parts` рівних частин і віддавши їх пулу.

Допишіть `count`: здайте `parts` завдань, кожне рахує `primes(from, to)` для свого відрізка, а **потім** зберіть суму. Для `limit = 20000` і `parts = 4` відрізки такі: 1–5000, 5001–10000 і так далі.

@hint Довжина відрізка — `limit / parts`; частина `p` починається з `p * size + 1` і закінчується на `(p + 1) * size`.
@hint Два цикли: у першому `futures.add(pool.submit(…))`, у другому `total += f.get()`.
@hint Лямбда не бачить змінної циклу, поки ви не скопіюєте її в нову `int from = …`.

```java starter jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static int primes(int from, int to) {
        int count = 0;
        for (int n = Math.max(2, from); n <= to; n++) {
            boolean prime = true;
            for (int d = 2; d * d <= n && prime; d++) prime = n % d != 0;
            if (prime) count++;
        }
        return count;
    }

    static int count(ExecutorService pool, int limit, int parts)
            throws Exception {
        List<Future<Integer>> futures = new ArrayList<>();
        // TODO: здати частини, потім скласти результати
        return 0;
    }

    public static void main(String[] args) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            System.out.println(count(pool, 100, 4));
            System.out.println(count(pool, 20_000, 4));
        }
    }
}
```
```java solution jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static int primes(int from, int to) {
        int count = 0;
        for (int n = Math.max(2, from); n <= to; n++) {
            boolean prime = true;
            for (int d = 2; d * d <= n && prime; d++) prime = n % d != 0;
            if (prime) count++;
        }
        return count;
    }

    static int count(ExecutorService pool, int limit, int parts)
            throws Exception {
        List<Future<Integer>> futures = new ArrayList<>();
        int size = limit / parts;
        for (int p = 0; p < parts; p++) {
            int from = p * size + 1;
            int to = (p + 1) * size;
            futures.add(pool.submit(() -> primes(from, to)));
        }
        int total = 0;
        for (Future<Integer> f : futures) total += f.get();
        return total;
    }

    public static void main(String[] args) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            System.out.println(count(pool, 100, 4));
            System.out.println(count(pool, 20_000, 4));
        }
    }
}
```
```output
25
2262
```
:::

## Підсумок

- `ExecutorService` відділяє завдання від потоків: ви здаєте роботу, пул вирішує, хто її виконає.
- `Callable` повертає значення й кидає винятки, `Future` — квитанція на майбутній результат. Спершу здайте все, тоді забирайте.
- Виняток завдання чекає в `Future` і приходить як `ExecutionException`. Без `get()` він зникає мовчки.
- Таймаут на `get` не зупиняє завдання; це робить `cancel(true)`, і то лише для коду, який поважає переривання.
- Пул треба закривати: `close()` для короткої роботи, `shutdown` разом з `awaitTermination` для довгої.

Ми брали `newFixedThreadPool(3)` навмання. Чому три? Що робиться, коли черга росте? Наступний урок відкриває кришку пулу.
