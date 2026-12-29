# Структурована конкурентність і ScopedValue

Ось метод, який збирає сторінку з двох джерел. Він виглядає бездоганно, та й ми самі писали так увесь розділ:

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    static final ExecutorService pool =
            Executors.newVirtualThreadPerTaskExecutor();
    static final CountDownLatch orphanDone = new CountDownLatch(1);

    static String findUser() {
        throw new IllegalStateException("немає такого");
    }

    static int countOrders() throws InterruptedException {
        Thread.sleep(300);
        System.out.println("  …порахував замовлення. Комусь треба?");
        orphanDone.countDown();
        return 3;
    }

    static String page() throws ExecutionException, InterruptedException {
        Future<String> user = pool.submit(() -> findUser());
        Future<Integer> orders = pool.submit(() -> countOrders());
        return user.get() + ": " + orders.get();
    }

    public static void main(String[] args) throws Exception {
        try {
            System.out.println(page());
        } catch (ExecutionException e) {
            System.out.println("сторінка не вдалася: " + e.getCause().getMessage());
        }
        orphanDone.await();
        pool.close();
    }
}
```
```output
сторінка не вдалася: немає такого
  …порахував замовлення. Комусь треба?
```

Метод `page()` давно завершився винятком, а завдання, яке він запустив, працює собі далі. Це **сирота**: батьківський метод зник, результату ніхто не чекає, а з'єднання з базою зайняте. І це ще не найгірше. Якщо навпаки, `findUser` повільний, а `countOrders` упав одразу, ми довідаємося про збій, лише дочекавшись повільного. А якщо переривають сам `page()`, обидва завдання про це не дізнаються.

Ланцюгами й `Future` усе це можна виправити, але щоразу руками. Структурована конкурентність пропонує зробити такі помилки неможливими за побудовою.

## Чого нас навчив goto

Колись програми писали з `goto`: звідусіль можна було стрибнути куди завгодно. Код працював, але прочитати його було годі. **Структурне програмування** замінило стрибки блоками: `if`, цикл, виклик методу. Головна цінність блока така: у нього один вхід і один вихід, і коли ми вийшли, усе, що починалося всередині, *закінчилося*.

`pool.submit()` — це `goto` у світі потоків. Виконання роздвоїлося, і одна гілка пішла невідомо куди й невідомо на скільки. **Структурована конкурентність** повертає правило блока: *якщо завдання запустило підзавдання, воно не закінчиться раніше за них*.

```text
неструктуровано
page() ─┬─ findUser ✗ ──→ виняток
        └─ countOrders ────────────────→ …? сирота

структуровано
page() ─┬─ findUser ✗ ────┐
        └─ countOrders ✂ ─┴─→ виняток, усі вже вийшли
```

Із цього правила випливає все потрібне: сиріт не буває, збій одного скасовує сусідів, скасування батька доходить до дітей, а в дампі потоків видно дерево «хто кого запустив».

## StructuredTaskScope: куди рухається Java

У JDK є клас `StructuredTaskScope`, але скажемо чесно: це **preview** API. Він з'явився в такому статусі в Java 21, суттєво змінився в Java 25 і лишається preview у версії 27. Щоб ним скористатися, програму компілюють і запускають із прапорцем `--enable-preview`, а код може перестати компілюватися на наступній версії. Тому приклади нижче без кнопки запуску. Знайомимося з ідеєю, а не з остаточними назвами.

У Java 21 це мало такий вигляд:

```java
// Java 21, --enable-preview
try (var scope = new StructuredTaskScope.ShutdownOnFailure()) {
    Subtask<String> user = scope.fork(() -> findUser());
    Subtask<Integer> orders = scope.fork(() -> countOrders());

    scope.join()                // чекаємо на всіх
         .throwIfFailed();      // хтось упав: кидаємо виняток

    return user.get() + ": " + orders.get();
}
```

А в Java 25 політика стала окремим об'єктом, `Joiner`, область відкривають методом `open`, а `join()` сам кидає виняток:

```java
// Java 25, --enable-preview
try (var scope = StructuredTaskScope.open()) {
    Subtask<String> user = scope.fork(() -> findUser());
    Subtask<Integer> orders = scope.fork(() -> countOrders());

    scope.join();               // FailedException, якщо хтось упав

    return user.get() + ": " + orders.get();
}
```

Прочитаймо, що тут відбувається.

1. `fork` запускає підзавдання у *новому віртуальному потоці*. Пулу немає й не треба.
2. `join` чекає, доки закінчать усі, або доки хтось упаде. В останньому випадку область скасовується: решту потоків перериває.
3. `Subtask.get()` можна кликати лише після `join`, і він ніколи не чекає.
4. Закриття області не відпустить нас далі, доки не завершиться кожен потік.

Для сценарію «вистачить першої відповіді» передають іншу політику:

```java
// Java 25, --enable-preview: хто перший, той і переміг
try (var scope = StructuredTaskScope.open(
        Joiner.<String>anySuccessfulResultOrThrow())) {
    scope.fork(() -> askMirror("Київ"));
    scope.fork(() -> askMirror("Львів"));
    return scope.join();        // решту вже скасовано
}
```

> [!WARNING]
> Скасування й тут ввічливе, через `interrupt()`. Підзавдання, яке крутить обчислення й не перевіряє переривання, триматиме область відкритою, доки не закінчить. Структура гарантує, що ніхто не загубиться, а не що всі зупиняться миттєво.

:::quiz
Чому `StructuredTaskScope` потрібно закривати через `try`-with-resources?
- [ ] Інакше витече файловий дескриптор
- [x] Саме вихід із блока й гарантує, що жодне підзавдання не переживе того, хто його запустив
- [ ] Щоб повернути віртуальні потоки до пулу
- [ ] `close()` обчислює результат підзавдань
! Уся ідея в межі: зайшли в блок, розійшлися, зійшлися, вийшли. `close()` чекає на всіх, навіть якщо з блока вилітає виняток. Пулу віртуальних потоків немає, а результати віддає `Subtask` після `join`.
:::

## Те саме сьогодні, на Java 21 без preview

Правило блока можна дотримати й наявними засобами. Половину роботи вже зроблено: `ExecutorService` у Java 21 закривається, а `close()` чекає на всіх. Досить тримати executor *локально*, у межах одного методу, а не в полі класу.

Бракує другої половини: помітити перший збій і скасувати решту. Для цього є недооцінений `ExecutorCompletionService`. Він обгортає executor і віддає `Future` у порядку *завершення*, а не запуску:

```java run jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Main {
    /** Усі результати в початковому порядку, або виняток і жодного сироти. */
    static <T> List<T> allOrNothing(List<Callable<T>> tasks)
            throws ExecutionException, InterruptedException {
        try (var scope = Executors.newVirtualThreadPerTaskExecutor()) {
            var finished = new ExecutorCompletionService<T>(scope);
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) futures.add(finished.submit(task));
            try {
                for (int i = 0; i < tasks.size(); i++) {
                    finished.take().get();      // хто закінчив наступним?
                }
            } catch (ExecutionException | InterruptedException e) {
                scope.shutdownNow();            // перериваємо решту
                throw e;
            }
            return futures.stream().map(f -> f.resultNow()).toList();
        }                                       // тут чекаємо на всіх
    }

    static String slow(String name) throws InterruptedException {
        try {
            Thread.sleep(300);
            return name;
        } catch (InterruptedException e) {
            System.out.println("  " + name + ": скасували, прибираю");
            throw e;
        }
    }

    static String broken() throws InterruptedException {
        Thread.sleep(20);
        throw new IllegalStateException("немає такого");
    }

    public static void main(String[] args) throws Exception {
        System.out.println(allOrNothing(List.of(
                () -> slow("товар"), () -> slow("відгуки"))));
        try {
            allOrNothing(List.of(() -> slow("замовлення"), () -> broken()));
        } catch (ExecutionException e) {
            System.out.println("збій: " + e.getCause().getMessage());
        }
    }
}
```
```output
[товар, відгуки]
  замовлення: скасували, прибираю
збій: немає такого
```

Подивіться на порядок двох останніх рядків. Повільне завдання стояло в списку *першим*, але про збій другого ми довідалися одразу. Сусіда скасували, він прибрав за собою, і лише *потім* виняток вийшов із методу. Сироти не лишилося.

Якщо перервуть сам потік, що викликав `allOrNothing`, спрацює та сама гілка: `take()` кине `InterruptedException`, і скасування піде вниз. Так переривання проходить крізь усе дерево викликів.

> [!TIP]
> Навіть без цього допоміжного методу дотримуйтеся трьох звичок: executor для підзавдань створюйте в `try (…)` там, де вони потрібні; не віддавайте назовні `Future` незавершених завдань; у завданнях поважайте переривання. Це вже дев'ять десятих структурованості.

:::quiz
У `allOrNothing` замінили `finished.take().get()` на цикл `for (Future<T> f : futures) f.get();`. Що погіршиться?
- [ ] Результати прийдуть у випадковому порядку
- [ ] Метод перестане чекати на завершення завдань
- [x] Збій швидкого завдання помітять лише після того, як закінчить повільне, що стоїть у списку раніше
- [ ] Винятки завдань губитимуться
! Звичайний цикл чекає в порядку запуску: доки перше завдання не відповість, на решту ніхто не дивиться. `ExecutorCompletionService` віддає завершені в порядку завершення, тож перший збій видно відразу. Порядок результатів в обох варіантах однаковий, бо їх беруть зі списку `futures`.
:::

## ScopedValue: контекст без ThreadLocal

Друга половина історії — дані. Хто поточний користувач? Який номер запиту писати в журнал? Тягнути ці параметри крізь двадцять методів утомливо, тому їх клали в `ThreadLocal`. Із ним три біди.

- **Його може змінити будь-хто.** `set` доступний усюди, і відстежити, звідки взялося значення, важко.
- **Він живе, доки живий потік.** Забули `remove()` у пулі — наступний запит побачить чужого користувача.
- **Успадкування дороге.** `InheritableThreadLocal` копіює все в кожен дочірній потік, а їх у нас тепер тисячі.

`ScopedValue` прив'язує значення не до потоку, а до **ділянки виконання**. Клас остаточний починаючи з Java 25 (JEP 506), а в 21 був у preview, тож знову лише читаємо:

```java
static final ScopedValue<String> USER = ScopedValue.newInstance();

void handle(Request request) {
    ScopedValue.where(USER, request.user())
               .run(() -> process());       // діє лише тут
    // тут USER уже не прив'язаний
}

void process() {
    audit("дивиться сторінку");
}

void audit(String action) {
    log(USER.get() + " " + action);         // дістали, не передаючи
}
```

Методу `set` немає взагалі. Значення незмінне, діє рівно протягом `run`, і забути його прибрати неможливо. Глибше можна прив'язати інше значення, і воно діятиме для вкладеної ділянки, а потім повернеться попереднє. Потоки, запущені через `StructuredTaskScope`, бачать значення батька *без копіювання*: оскільки вони гарантовано не переживуть ділянки, досить посилання. Ось чому обидві ідеї розробляли разом.

| | `ThreadLocal` | `ScopedValue` |
|---|---|---|
| Прив'язано до | потоку | ділянки коду |
| Змінити | `set` звідки завгодно | не можна, лише вкладена прив'язка |
| Прибирання | вручну, `remove()` | саме, на виході |
| Дочірнім потокам | ні; копія в `InheritableThreadLocal` | спільне посилання в `StructuredTaskScope` |
| Доступний | завжди | Java 25 |

### А на Java 21?

Найчесніший варіант — передавати контекст параметром: запис `Context(user, requestId, deadline)` замість трьох окремих. Коли без `ThreadLocal` не обійтися, загорніть його так, щоб межі ділянки теж були видні:

```java run
import java.util.function.Supplier;

public class Main {
    static final class Scoped<T> {
        private final ThreadLocal<T> cell = new ThreadLocal<>();

        <R> R where(T value, Supplier<R> body) {
            T previous = cell.get();
            cell.set(value);
            try {
                return body.get();
            } finally {
                if (previous == null) cell.remove();
                else cell.set(previous);
            }
        }

        T get() {
            T value = cell.get();
            if (value == null) throw new IllegalStateException("поза межами");
            return value;
        }
    }

    static final Scoped<String> USER = new Scoped<>();

    static String who() {
        return "зараз " + USER.get();
    }

    public static void main(String[] args) {
        System.out.println(USER.where("Оля", () -> who()));
        System.out.println(USER.where("Оля", () ->
                USER.where("Адмін", () -> who()) + ", потім " + who()));
        try {
            who();
        } catch (IllegalStateException e) {
            System.out.println("зовні: " + e.getMessage());
        }
    }
}
```
```output
зараз Оля
зараз Адмін, потім зараз Оля
зовні: поза межами
```

Відкритого `set` немає, а прибирання живе у `finally`. Дочірнім потокам таке значення саме не перейде, його доведеться прив'язати заново на початку завдання.

> [!DEEP]
> Чому дочірній потік у `StructuredTaskScope` може просто *позичити* прив'язки батька? Прив'язка — це незмінний вузол зв'язаного списку «ключ, значення, попередній». Батько стоїть у `join()` і не вийде з ділянки, доки дитина жива, отже, вузол нікуди не дінеться. Гарантія часу життя перетворила копіювання таблиці на передачу одного посилання.

:::exercise Хто перший, той і переміг
Напишіть метод `firstSuccess(tasks)`: запускає всі завдання паралельно, повертає результат *першого успішного* й скасовує решту. Невдалі пропускає. Якщо впали всі, кидає `IllegalStateException("усі впали")`. Жодне завдання не повинно пережити метод.

`invokeAny` тут не використовуйте: мета — побудувати це самим на `ExecutorCompletionService`.

@hint Заготовка вже запускає завдання. Лишилося `tasks.size()` разів брати `finished.take()`.
@hint `get()` вдався — `scope.shutdownNow()` і `return`. Кинув `ExecutionException` — просто йдемо до наступного.
@hint Виняток «усі впали» кидаємо після циклу.

```java starter jvm
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;

public class Main {
    static <T> T firstSuccess(List<Callable<T>> tasks)
            throws InterruptedException {
        try (var scope = Executors.newVirtualThreadPerTaskExecutor()) {
            var finished = new ExecutorCompletionService<T>(scope);
            for (Callable<T> task : tasks) finished.submit(task);
            // TODO: повернути перший успішний результат, решту скасувати
            throw new IllegalStateException("усі впали");
        }
    }

    static Callable<String> mirror(String name, int millis, boolean works) {
        return () -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                System.out.println("  " + name + " скасовано");
                throw e;
            }
            if (!works) throw new IllegalStateException(name);
            return name;
        };
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println(firstSuccess(List.of(
                mirror("Київ", 10, false),
                mirror("Львів", 300, true),
                mirror("Одеса", 60, true))));
        try {
            firstSuccess(List.of(mirror("Суми", 10, false),
                    mirror("Луцьк", 20, false)));
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution jvm
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;

public class Main {
    static <T> T firstSuccess(List<Callable<T>> tasks)
            throws InterruptedException {
        try (var scope = Executors.newVirtualThreadPerTaskExecutor()) {
            var finished = new ExecutorCompletionService<T>(scope);
            for (Callable<T> task : tasks) finished.submit(task);
            for (int i = 0; i < tasks.size(); i++) {
                try {
                    T winner = finished.take().get();
                    scope.shutdownNow();
                    return winner;
                } catch (ExecutionException e) {
                    // цей не зміг, чекаємо на наступного
                }
            }
            throw new IllegalStateException("усі впали");
        }
    }

    static Callable<String> mirror(String name, int millis, boolean works) {
        return () -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                System.out.println("  " + name + " скасовано");
                throw e;
            }
            if (!works) throw new IllegalStateException(name);
            return name;
        };
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println(firstSuccess(List.of(
                mirror("Київ", 10, false),
                mirror("Львів", 300, true),
                mirror("Одеса", 60, true))));
        try {
            firstSuccess(List.of(mirror("Суми", 10, false),
                    mirror("Луцьк", 20, false)));
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
  Львів скасовано
Одеса
усі впали
```
:::

## Підсумок

- Завдання без нагляду стає сиротою: працює, коли результат уже нікому не потрібен.
- Структурована конкурентність повертає правило блока: вийшли з області — отже, усі підзавдання завершені.
- `StructuredTaskScope` досі preview, і його API змінився між 21 і 25. Вивчайте ідею, у робочий код поки не кладіть.
- Сьогодні те саме дає локальний `newVirtualThreadPerTaskExecutor` у `try (…)`, `ExecutorCompletionService` і `shutdownNow` при першому збої.
- `ScopedValue` (Java 25) — незмінний контекст із межами, заміна `ThreadLocal` для даних запиту.

У нас є всі інструменти: пули, черги, атоми, конкурентні колекції, скасування. В останньому уроці розділу зберемо з них справжню програму.
