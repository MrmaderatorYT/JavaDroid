# CompletableFuture: помилки, таймаути, скасування

Погляньте на програму, у якій помилка є, а повідомлення про неї немає:

```java run jvm
import java.util.concurrent.CompletableFuture;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        CompletableFuture
                .supplyAsync(() -> Integer.parseInt("сорок"))
                .thenAccept(age -> System.out.println("вік " + age));
        Thread.sleep(200);
        System.out.println("усе спокійно");
    }
}
```
```output
усе спокійно
```

Число не розібралося, вік не надрукувався, жодного трасування. Виняток лежить усередині квитанції, про яку всі забули. У звичайному коді непійманий виняток хоча б гучно падає, а в асинхронному тиша — типова поведінка. Тож обробка помилок тут не прикраса, а обов'язкова частина ланцюга.

## Дві колії

Уявіть ланцюг як залізницю з двома паралельними коліями: успіх і збій. Поїзд рушає верхньою. Якщо якийсь крок кинув виняток, поїзд переходить на нижню й *проминає* всі `thenApply`, `thenCompose`, `thenAccept`. Повернути його нагору можуть лише спеціальні стрілки.

```text
успіх ─ supplyAsync ─ thenApply ──────────→ значення
             ╲            ╲            ↗
збій  ────────┴────────────┴─ exceptionally ─→ виняток
```

Стрілок три:

| Метод | Отримує | Повертає |
|---|---|---|
| `exceptionally(f)` | виняток | запасне значення |
| `handle(f)` | значення *або* виняток | нове значення |
| `whenComplete(f)` | значення *або* виняток | нічого: лише підглядає |

```java run jvm
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<Integer> parse(String text) {
        return CompletableFuture.supplyAsync(() -> Integer.parseInt(text));
    }

    public static void main(String[] args) {
        System.out.println(parse("сорок")
                .thenApply(n -> n * 2)              // пропущено
                .exceptionally(e -> -1)             // назад на успіх
                .thenApply(n -> "результат " + n)   // виконано
                .join());

        for (String text : new String[] {"21", "ой"}) {
            System.out.println(parse(text)
                    .handle((n, e) -> e == null ? "число " + n : "не число")
                    .join());
        }

        CompletableFuture<Integer> watched = parse("ой")
                .whenComplete((n, e) -> System.out.println(
                        "у журнал: " + (e == null ? n : "збій")));
        System.out.println(watched.handle((n, e) -> e != null).join());
    }
}
```
```output
результат -1
число 21
не число
у журнал: збій
true
```

Останній рядок підтверджує: після `whenComplete` помилка лишилася помилкою. Це аналог `finally`, місце для журналу, зупинки індикатора, прибирання. `exceptionally` — аналог `catch`, а `handle` — обидва одразу.

:::quiz
Ланцюг: `load().exceptionally(e -> кеш).thenApply(render)`. Під час `render` стався виняток. Що отримає `join()`?
- [ ] Значення з кешу
- [x] Виняток із `render`: стрілка стоїть раніше й про цей збій не знає
- [ ] `null`
- [ ] `exceptionally` викличеться вдруге
! `exceptionally` ловить тільки те, що сталося *до* нього, так само як `catch` не ловить винятків, кинутих після блоку `try`. Щоб захистити й `render`, поставте ще одну стрілку в самому кінці.
:::

## Навіщо CompletionException

Надрукуймо виняток, який прийшов у `exceptionally`:

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

public class Main {
    static Throwable unwrap(Throwable e) {
        while ((e instanceof CompletionException
                || e instanceof ExecutionException) && e.getCause() != null) {
            e = e.getCause();
        }
        return e;
    }

    static String name(Throwable e) {
        return e.getClass().getSimpleName();
    }

    public static void main(String[] args) {
        CompletableFuture<String> manual = new CompletableFuture<>();
        manual.completeExceptionally(new IllegalStateException("стоп"));

        manual.exceptionally(e -> {
            System.out.println("на місці:    " + name(e));
            return "";
        });
        manual.thenApply(s -> s + "!").exceptionally(e -> {
            System.out.println("крок далі:   " + name(e));
            System.out.println("розгорнули:  " + name(unwrap(e)));
            return "";
        });
        try {
            manual.join();
        } catch (CompletionException e) {
            System.out.println("join кинув:  " + name(e)
                    + " ← " + name(e.getCause()));
        }
    }
}
```
```output
на місці:    IllegalStateException
крок далі:   CompletionException
розгорнули:  IllegalStateException
join кинув:  CompletionException ← IllegalStateException
```

Один і той самий збій виглядає по-різному залежно від того, де його спіймали. Пройшовши хоча б один крок, виняток загортається в `CompletionException`. `supplyAsync` загортає одразу. Тому перевірка `if (e instanceof TimeoutException)` просто у `exceptionally` то працює, то ні. Заведіть метод на зразок `unwrap` і перевіряйте вже розгорнуте.

## Таймаути

Найгірша відповідь сервера — це не помилка, а мовчання. Помилка принаймні закінчується. Java 9 додала два методи:

- `orTimeout(час, одиниця)` завершує квитанцію винятком `TimeoutException`;
- `completeOnTimeout(значення, час, одиниця)` підставляє запасне значення.

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class Main {
    static final CountDownLatch answer = new CountDownLatch(1);
    static final CountDownLatch finished = new CountDownLatch(2);

    static CompletableFuture<String> slowServer() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                answer.await();         // сервер мовчить
            } catch (InterruptedException e) {
                System.out.println("перервали");
            }
            finished.countDown();
            return "свіжі дані";
        }, task -> new Thread(task).start());   // окремий потік на справу
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println(slowServer()
                .completeOnTimeout("дані з кешу", 50, TimeUnit.MILLISECONDS)
                .join());

        System.out.println(slowServer()
                .orTimeout(50, TimeUnit.MILLISECONDS)
                .handle((s, e) -> e == null ? s : e.getClass().getSimpleName())
                .join());

        System.out.println("завдань ще працює: " + finished.getCount());
        answer.countDown();             // сервер нарешті відповів
        finished.await();
        System.out.println("а тепер: " + finished.getCount());
    }
}
```
```output
дані з кешу
TimeoutException
завдань ще працює: 2
а тепер: 0
```

Зверніть увагу на третій рядок. Відповідь ми віддали вчасно, але обидва завдання **працюють далі**. Таймаут завершує *квитанцію*, а не роботу. Потік сервера, з'єднання й пам'ять зайняті, доки завдання не закінчиться саме.

> [!WARNING]
> Це справжній витік. Сервер почав відповідати за хвилину замість секунди. Користувачі отримують швидкий «таймаут» і тиснуть «ще раз». Кожна спроба лишає по собі потік, що чекає. За кілька хвилин пул вичерпано. Тому таймаут потрібен *і* в ланцюгу, *і* в самій операції: таймаут читання сокета, `HttpRequest.timeout`, межа запиту в базі. Перший береже користувача, другий береже ресурси.

## Скасування, яке не скасовує

Від `Future.cancel(true)` ми звикли, що потік отримає переривання. У `CompletableFuture` той самий метод поводиться інакше:

```java run jvm
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static void work(String who, CountDownLatch started) {
        started.countDown();
        try {
            Thread.sleep(300);
            System.out.println(who + ": доробив до кінця");
        } catch (InterruptedException e) {
            System.out.println(who + ": перервали");
        }
    }

    public static void main(String[] args) throws InterruptedException {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            CountDownLatch first = new CountDownLatch(1);
            Future<?> plain = pool.submit(() -> work("Future", first));
            first.await();
            plain.cancel(true);
        }
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            CountDownLatch second = new CountDownLatch(1);
            CompletableFuture<Void> promise = CompletableFuture
                    .runAsync(() -> work("CompletableFuture", second), pool);
            second.await();
            promise.cancel(true);
            try {
                promise.join();
            } catch (CancellationException e) {
                System.out.println("квитанцію скасовано");
            }
        }
    }
}
```
```output
Future: перервали
квитанцію скасовано
CompletableFuture: доробив до кінця
```

Логіка в цьому є. `CompletableFuture` може завершити будь-хто: потік, мережева бібліотека, кнопка на екрані. Квитанція не знає, чи є за нею якийсь потік і який саме, тож переривати їй нікого. Аргумент `mayInterruptIfRunning` вона чесно ігнорує, про що сказано в документації. `cancel` для неї — те саме, що `completeExceptionally(new CancellationException())`.

Скасування йде лише вперед ланцюгом: кроки *після* скасованого не виконаються, а кроки *до* нього нічого не помітять. Якщо роботу треба справді зупиняти, доведеться подбати про це самим: зберегти `Future` від `submit` і скасувати його в `whenComplete` або періодично перевіряти в завданні прапорець.

:::quiz
До ланцюга `CompletableFuture`, що завантажує великий файл, додали `.orTimeout(5, SECONDS)`. Що станеться з потоком завантаження на шостій секунді?
- [ ] Його буде перервано, і він звільнить з'єднання
- [ ] Він отримає `TimeoutException` на найближчому читанні
- [x] Нічого: він вантажитиме далі, а результат нікому вже не потрібен
- [ ] Його зупинить `ForkJoinPool`
! `orTimeout` завершує лише квитанцію. Ні пул, ні потік про це не дізнаються. Щоб зупинити завантаження, потрібен таймаут на самому з'єднанні або власний механізм скасування.
:::

## Повторити спробу, не сплячи

Мережеві збої часто тимчасові, тож друга спроба нерідко вдається. Написати цикл зі `sleep` — отже, зайняти потік. Асинхронний повтор — це рекурсія: не вийшло, то поверни *нову* квитанцію. Метод `exceptionallyCompose` (Java 12) — рівно про це, а `delayedExecutor` дає паузу без сплячого потоку:

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

public class Main {
    static <T> CompletableFuture<T> retry(Supplier<T> work, int attempts,
                                          long pauseMs) {
        return CompletableFuture.supplyAsync(work).exceptionallyCompose(e -> {
            if (attempts <= 1) return CompletableFuture.failedFuture(e);
            Executor later = CompletableFuture.delayedExecutor(
                    pauseMs, TimeUnit.MILLISECONDS);
            return CompletableFuture
                    .supplyAsync(() -> null, later)         // пауза
                    .thenCompose(nothing ->
                            retry(work, attempts - 1, pauseMs * 2));
        });
    }

    public static void main(String[] args) {
        AtomicInteger calls = new AtomicInteger();
        Supplier<String> flaky = () -> {
            int n = calls.incrementAndGet();
            if (n < 3) throw new IllegalStateException("збій " + n);
            return "вдалося з " + n + "-ї спроби";
        };
        System.out.println(retry(flaky, 5, 10).join());

        calls.set(-100);                    // тепер не вдасться ніколи
        System.out.println(retry(flaky, 3, 10)
                .handle((v, e) -> e == null ? v : "здаємося")
                .join() + ", викликів " + (calls.get() + 100));
    }
}
```
```output
вдалося з 3-ї спроби
здаємося, викликів 3
```

> [!TIP]
> Повторювати можна не все. Запит «покажи» безпечний, а «спиши 100 гривень» після таймауту міг уже виконатися, і повтор спише вдруге. Повторюйте лише **ідемпотентні** операції або додавайте унікальний ключ, за яким сервер упізнає повтор. І не повторюйте помилок, які не минуть самі: неправильний пароль від другої спроби не виправиться.

## Fan-out, fan-in: розіслати й зібрати

Типова сторінка збирається з кількох джерел: товар, відгуки, реклама. Запити розсилають одночасно (fan-out), відповіді збирають докупи (fan-in). Що робити, якщо впала реклама? Явно не ховати весь товар.

`allOf` сам собою тут не помічник. Він завершується збоєм, якщо збійнув хоч один, причому лише тоді, коли закінчили *всі*. Рішення — **знешкодити кожну гілку окремо**, ще до зливання:

```java run jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class Main {
    static String fetch(String part) {
        try {
            if (part.equals("відгуки")) Thread.sleep(600);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (part.equals("реклама")) throw new IllegalStateException("500");
        return part + " ✓";
    }

    static CompletableFuture<String> safe(String part, ExecutorService pool) {
        return CompletableFuture.supplyAsync(() -> fetch(part), pool)
                .orTimeout(300, TimeUnit.MILLISECONDS)
                .exceptionally(e -> part + " —");
    }

    public static void main(String[] args) {
        try (ExecutorService pool = Executors.newCachedThreadPool()) {
            List<CompletableFuture<String>> parts =
                    List.of("товар", "відгуки", "реклама").stream()
                            .map(part -> safe(part, pool))
                            .toList();
            CompletableFuture.allOf(parts.toArray(new CompletableFuture[0]))
                    .join();
            for (CompletableFuture<String> part : parts) {
                System.out.println(part.join());
            }
        }
    }
}
```
```output
товар ✓
відгуки —
реклама —
```

Товар є, повільні відгуки відтято таймаутом, зламану рекламу замінено прочерком. Кожна гілка завершується успіхом завжди, тож `allOf` не має від чого падати. Це і є *часткова деградація*: сторінка гіршає, але не зникає.

Якщо ж потрібне протилежне, «впав один — скасувати всіх», `CompletableFuture` вимагає чималої ручної роботи. Там краще працює структурована конкурентність, до якої лишилося два уроки.

> [!NOTE]
> Ще один різновид витоку: квитанція, яку *ніхто ніколи не завершить*. Якщо ви створюєте `new CompletableFuture<>()` і завершуєте її зі зворотного виклику, пройдіться всіма шляхами: успіх, помилка, порожня відповідь, виняток у самому виклику. Один забутий шлях — і хтось чекатиме вічно. `orTimeout` на такій квитанції — дешева страховка.

:::exercise Два дзеркала
Напишіть метод `fetch(primary, backup)`: спершу запитати основне дзеркало з таймаутом 300 мс. Якщо воно не встигло або впало, запитати запасне, також із таймаутом 300 мс. Якщо не вийшло й воно, повернути рядок `недоступно`.

Метод `ask(name)` уже є: `швидке` відповідає одразу, `повільне` — за 600 мс, `зламане` кидає виняток.

@hint Таймаут на одну спробу: `ask(name).orTimeout(300, TimeUnit.MILLISECONDS)`.
@hint Замінити невдачу *новим запитом* вміє `exceptionallyCompose`, а звичайним значенням — `exceptionally`.

```java starter jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static CompletableFuture<String> ask(String name) {
        return CompletableFuture.supplyAsync(() -> {
            if (name.equals("зламане")) throw new IllegalStateException(name);
            try {
                if (name.equals("повільне")) Thread.sleep(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "відповідь: " + name;
        }, task -> new Thread(task).start());
    }

    static CompletableFuture<String> fetch(String primary, String backup) {
        return ask(primary);    // TODO: таймаут, запасне, «недоступно»
    }

    public static void main(String[] args) {
        String[][] pairs = {
            {"швидке", "зламане"}, {"зламане", "швидке"},
            {"повільне", "швидке"}, {"повільне", "зламане"}
        };
        for (String[] pair : pairs) {
            String answer = fetch(pair[0], pair[1])
                    .handle((s, e) -> e == null ? s : "виняток!").join();
            System.out.println(pair[0] + " + " + pair[1] + " → " + answer);
        }
    }
}
```
```java solution jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class Main {
    static CompletableFuture<String> ask(String name) {
        return CompletableFuture.supplyAsync(() -> {
            if (name.equals("зламане")) throw new IllegalStateException(name);
            try {
                if (name.equals("повільне")) Thread.sleep(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "відповідь: " + name;
        }, task -> new Thread(task).start());
    }

    static CompletableFuture<String> fetch(String primary, String backup) {
        return ask(primary)
                .orTimeout(300, TimeUnit.MILLISECONDS)
                .exceptionallyCompose(e -> ask(backup)
                        .orTimeout(300, TimeUnit.MILLISECONDS))
                .exceptionally(e -> "недоступно");
    }

    public static void main(String[] args) {
        String[][] pairs = {
            {"швидке", "зламане"}, {"зламане", "швидке"},
            {"повільне", "швидке"}, {"повільне", "зламане"}
        };
        for (String[] pair : pairs) {
            String answer = fetch(pair[0], pair[1])
                    .handle((s, e) -> e == null ? s : "виняток!").join();
            System.out.println(pair[0] + " + " + pair[1] + " → " + answer);
        }
    }
}
```
```output
швидке + зламане → відповідь: швидке
зламане + швидке → відповідь: швидке
повільне + швидке → відповідь: швидке
повільне + зламане → недоступно
```
:::

## Підсумок

- Виняток в асинхронному ланцюгу мовчить, доки його не спитають. Кожен ланцюг закінчуйте обробкою помилки або `join()`.
- `exceptionally` — це `catch`, `whenComplete` — `finally`, `handle` — обидва. Ловлять вони лише те, що було раніше.
- Перед перевіркою типу розгорніть `CompletionException`.
- Таймаут і `cancel` завершують квитанцію, а не роботу. Саму операцію обмежуйте окремо.
- Повтор — це нова квитанція через `exceptionallyCompose`, з паузою і лише для ідемпотентних дій.
- Щоб одна гілка не поклала всіх, знешкоджуйте кожну до зливання.

Помітили, скільки зусиль пішло на те, щоб потік *не чекав*? А що, як чекати стане безкоштовно? Повернімося до віртуальних потоків, тепер уже з усім досвідом цього розділу.
